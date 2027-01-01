package app.linkpoint.viewer.media

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.model.MediaPlayback
import app.linkpoint.core.model.MediaState
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** Normalized backend playback state reported by [ParcelVideoPlayerBackend]. */
enum class ParcelVideoBackendState {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
}

/** Outcome of a single offscreen frame-capture poll from [ParcelVideoPlayerBackend]. */
sealed interface ParcelVideoCaptureOutcome {
    data object NoFrame : ParcelVideoCaptureOutcome

    data class Frame(
        val frame: ObjectMediaPlayback.MediaFrame,
    ) : ParcelVideoCaptureOutcome

    data class Error(
        val code: String,
    ) : ParcelVideoCaptureOutcome
}

/**
 * Abstract video decoder + RGBA8 frame-capture backend for [ParcelVideoPlaybackController].
 *
 * Production uses [Media3ParcelVideoPlayerBackend] (`ExoPlayer` bound to an offscreen EGL 1.4
 * `SurfaceTexture` OES-to-RGBA8 bridge).
 * Unit and Robolectric tests supply an in-memory fake backend for deterministic verification.
 */
interface ParcelVideoPlayerBackend {
    fun prepare(
        url: String,
        loop: Boolean,
        volume: Float,
        playWhenReady: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        onVideoSizeChanged: (Int, Int) -> Unit,
        onPlaybackStateChanged: (ParcelVideoBackendState) -> Unit,
        onError: (String) -> Unit,
    )

    fun setPlayWhenReady(play: Boolean)

    fun seekToMs(positionMs: Long)

    fun setLooping(loop: Boolean)

    fun setVolume(volume: Float)

    fun resizeSurface(width: Int, height: Int)

    fun captureFrame(): ParcelVideoCaptureOutcome

    /** Clear idle pooled RGBA buffers and scratch arrays (e.g., on MODERATE/NORMAL memory trim). */
    fun clearIdleBuffers() = Unit

    /** Release the headless capture surface and pooled buffers while playback is paused. */
    fun releaseCaptureSurface() = Unit

    fun release()
}

/**
 * Narrow wrapper over Media3 [ExoPlayer] operations so [Media3ParcelVideoPlayerBackend] can be
 * exercised directly in unit and Robolectric tests while keeping all real `ExoPlayer` calls on
 * the player's owning looper.
 */
internal interface ParcelVideoExoPlayerHandle {
    fun setVolume(volume: Float)

    fun setLooping(loop: Boolean)

    fun setVideoSurface(surface: Surface?)

    fun setMediaUrl(url: String)

    fun setPlayWhenReady(playWhenReady: Boolean)

    fun play()

    fun pause()

    fun seekTo(positionMs: Long)

    fun prepare()

    fun release()
}

@OptIn(UnstableApi::class)
private class ExoPlayerParcelVideoHandle(
    private val player: ExoPlayer,
    private val releasePlayer: (ExoPlayer) -> Unit,
) : ParcelVideoExoPlayerHandle {
    override fun setVolume(volume: Float) {
        player.volume = volume
    }

    override fun setLooping(loop: Boolean) {
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    override fun setVideoSurface(surface: Surface?) {
        player.setVideoSurface(surface)
    }

    override fun setMediaUrl(url: String) {
        player.setMediaItem(MediaItem.fromUri(url.toUri()))
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        player.playWhenReady = playWhenReady
    }

    override fun play() {
        player.play()
    }

    override fun pause() {
        player.pause()
    }

    override fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
    }

    override fun prepare() {
        player.prepare()
    }

    override fun release() {
        releasePlayer(player)
    }
}

/**
 * Production Android Media3 backend backed by `host.mediaPlayerFactory` (`MediaPlayerRole.VIDEO_OVERLAY`),
 * `host.streamingCache`, and an offscreen EGL 1.4 `SurfaceTexture` (`GL_TEXTURE_EXTERNAL_OES`) to
 * `ImageReader(PixelFormat.RGBA_8888)` bridge for headless RGBA8 frame readback into
 * `SharedTextureCacheCoordinator`.
 */
@OptIn(UnstableApi::class)
internal class Media3ParcelVideoPlayerBackend(
    private val playerFactory: (
        onVideoSizeChanged: (Int, Int) -> Unit,
        onPlaybackStateChanged: (ParcelVideoBackendState) -> Unit,
        onError: (String) -> Unit,
    ) -> ParcelVideoExoPlayerHandle,
    private val bridgeFactory: () -> ParcelVideoOesToRgbaBridge = { EglParcelVideoOesToRgbaBridge() },
    private val maxConsecutiveCaptureFailures: Int = DEFAULT_MAX_CONSECUTIVE_CAPTURE_FAILURES,
    private val logWarning: (String, Throwable?) -> Unit = { message, cause ->
        val _ = runCatching { Log.w(TAG, message, cause) }
    },
) : ParcelVideoPlayerBackend {
    constructor(
        context: Context,
        host: ViewerHost,
    ) : this(
        playerFactory = { onVideoSizeChanged, onPlaybackStateChanged, onError ->
            val dsFactory = host.streamingCache.buildMediaDataSourceFactory(USER_AGENT)
            val exo = host.mediaPlayerFactory.createPlayer(
                context = context,
                role = MediaPlayerRole.VIDEO_OVERLAY,
                dataSourceFactory = dsFactory,
            )
            exo.addListener(
                object : Player.Listener {
                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            onVideoSizeChanged(videoSize.width, videoSize.height)
                        }
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        val mapped = when (playbackState) {
                            Player.STATE_BUFFERING -> ParcelVideoBackendState.BUFFERING
                            Player.STATE_READY -> ParcelVideoBackendState.READY
                            Player.STATE_ENDED -> ParcelVideoBackendState.ENDED
                            else -> ParcelVideoBackendState.IDLE
                        }
                        onPlaybackStateChanged(mapped)
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        onError(error.errorCodeName)
                    }
                },
            )
            ExoPlayerParcelVideoHandle(
                player = exo,
                releasePlayer = { host.mediaPlayerFactory.releasePlayer(it) },
            )
        },
    )

    private val captureLock = Any()
    private var player: ParcelVideoExoPlayerHandle? = null
    private var surfaceBridge: ParcelVideoOesToRgbaBridge? = null
    private var onErrorCallback: ((String) -> Unit)? = null
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0
    private var consecutiveCaptureFailures: Int = 0
    private var captureErrorEscalated: Boolean = false

    override fun prepare(
        url: String,
        loop: Boolean,
        volume: Float,
        playWhenReady: Boolean,
        targetWidth: Int,
        targetHeight: Int,
        onVideoSizeChanged: (Int, Int) -> Unit,
        onPlaybackStateChanged: (ParcelVideoBackendState) -> Unit,
        onError: (String) -> Unit,
    ) {
        release()
        val safeW = clampParcelVideoDimension(targetWidth)
        val safeH = clampParcelVideoDimension(targetHeight)

        val bridge = bridgeFactory()
        val producerSurface = try {
            bridge.initialize(safeW, safeH)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            logWarning("Parcel video EGL bridge init failed (${safeW}x$safeH): ${err.message}", err)
            val _ = runCatching { bridge.release() }
            synchronized(captureLock) {
                onErrorCallback = null
            }
            onError("VIDEO_SURFACE_BRIDGE_INIT_FAILED")
            return
        }

        synchronized(captureLock) {
            onErrorCallback = onError
            surfaceBridge = bridge
            surfaceWidth = safeW
            surfaceHeight = safeH
            consecutiveCaptureFailures = 0
            captureErrorEscalated = false
        }

        val exo = try {
            playerFactory(onVideoSizeChanged, onPlaybackStateChanged, onError)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            logWarning("Parcel video ExoPlayer creation failed: ${err.message}", err)
            release()
            onError("VIDEO_PLAYER_INIT_FAILED")
            return
        }
        exo.setVolume(volume.coerceIn(0f, 1f))
        exo.setLooping(loop)
        exo.setVideoSurface(producerSurface)
        exo.setMediaUrl(url)
        exo.setPlayWhenReady(playWhenReady)
        exo.prepare()
        player = exo
    }

    override fun setPlayWhenReady(play: Boolean) {
        val exo = player ?: return
        if (play) {
            val pendingSize = synchronized(captureLock) {
                if (surfaceBridge == null && surfaceWidth > 0 && surfaceHeight > 0) {
                    surfaceWidth to surfaceHeight
                } else {
                    null
                }
            }
            if (pendingSize != null) {
                val (recreateW, recreateH) = pendingSize
                val bridge = bridgeFactory()
                val recreatedSurface = try {
                    bridge.initialize(recreateW, recreateH)
                } catch (err: Throwable) {
                    if (err is CancellationException) throw err
                    logWarning("Parcel video EGL bridge re-init failed (${recreateW}x$recreateH): ${err.message}", err)
                    val _ = runCatching { bridge.release() }
                    val errorCallback = synchronized(captureLock) { onErrorCallback }
                    errorCallback?.invoke("VIDEO_SURFACE_BRIDGE_INIT_FAILED")
                    return
                }
                synchronized(captureLock) {
                    surfaceBridge = bridge
                    consecutiveCaptureFailures = 0
                    captureErrorEscalated = false
                }
                exo.setVideoSurface(recreatedSurface)
            }
        }
        exo.setPlayWhenReady(play)
        if (play) {
            exo.play()
        } else {
            exo.pause()
        }
    }

    override fun seekToMs(positionMs: Long) {
        player?.seekTo(positionMs.coerceAtLeast(0L))
    }

    override fun setLooping(loop: Boolean) {
        player?.setLooping(loop)
    }

    override fun setVolume(volume: Float) {
        player?.setVolume(volume.coerceIn(0f, 1f))
    }

    override fun resizeSurface(width: Int, height: Int) {
        if (player == null) return
        val safeW = clampParcelVideoDimension(width)
        val safeH = clampParcelVideoDimension(height)
        val resizeErrorCallback: ((String) -> Unit)? = synchronized(captureLock) {
            val bridge = surfaceBridge
            if (bridge == null) {
                surfaceWidth = safeW
                surfaceHeight = safeH
                return
            }
            if (safeW == surfaceWidth && safeH == surfaceHeight) return
            val resized = bridge.resize(safeW, safeH)
            if (resized) {
                surfaceWidth = safeW
                surfaceHeight = safeH
                null
            } else {
                logWarning("Parcel video EGL bridge failed to resize offscreen target to ${safeW}x$safeH", null)
                onErrorCallback
            }
        }
        resizeErrorCallback?.invoke("VIDEO_SURFACE_RESIZE_FAILED")
    }

    override fun captureFrame(): ParcelVideoCaptureOutcome = synchronized(captureLock) {
        val bridge = surfaceBridge ?: return@synchronized ParcelVideoCaptureOutcome.NoFrame
        when (val result = bridge.captureLatestFrame()) {
            ParcelVideoFrameCaptureResult.NoNewFrame -> ParcelVideoCaptureOutcome.NoFrame

            is ParcelVideoFrameCaptureResult.Frame -> {
                consecutiveCaptureFailures = 0
                captureErrorEscalated = false
                ParcelVideoCaptureOutcome.Frame(result.frame)
            }

            is ParcelVideoFrameCaptureResult.Error -> {
                consecutiveCaptureFailures++
                val threshold = maxConsecutiveCaptureFailures.coerceAtLeast(1)
                logWarning(
                    "Parcel video frame capture failed ($consecutiveCaptureFailures/$threshold) " +
                        "[${result.code}]: ${result.detail}",
                    result.cause,
                )
                if (consecutiveCaptureFailures >= threshold && !captureErrorEscalated) {
                    captureErrorEscalated = true
                    ParcelVideoCaptureOutcome.Error("VIDEO_FRAME_CAPTURE_FAILED:${result.code}")
                } else {
                    ParcelVideoCaptureOutcome.NoFrame
                }
            }
        }
    }

    override fun clearIdleBuffers() {
        synchronized(captureLock) {
            surfaceBridge?.clearIdleBuffers()
        }
    }

    override fun releaseCaptureSurface() {
        player?.let { exo ->
            val _ = runCatching { exo.setVideoSurface(null) }
        }
        val bridge = synchronized(captureLock) {
            val current = surfaceBridge
            surfaceBridge = null
            consecutiveCaptureFailures = 0
            captureErrorEscalated = false
            current
        }
        if (bridge != null) {
            val _ = runCatching { bridge.release() }
        }
    }

    override fun release() {
        val exo = player
        player = null
        if (exo != null) {
            val _ = runCatching { exo.setVideoSurface(null) }
            exo.release()
        }
        val bridge = synchronized(captureLock) {
            val current = surfaceBridge
            surfaceBridge = null
            onErrorCallback = null
            surfaceWidth = 0
            surfaceHeight = 0
            consecutiveCaptureFailures = 0
            captureErrorEscalated = false
            current
        }
        if (bridge != null) {
            val _ = runCatching { bridge.release() }
        }
    }

    private companion object {
        const val TAG = "ParcelVideoBackend"
        const val USER_AGENT = "Linkpoint-Android/2.0 (SecondLife; ExoPlayer/Media3)"
        const val DEFAULT_MAX_CONSECUTIVE_CAPTURE_FAILURES = 5
    }
}

/**
 * Headless in-world parcel video playback controller.
 *
 * Bridges Media3 decoded video frames into [ViewerSession.submitParcelVideoFrame] keyed by
 * [ParcelMedia.mediaId] so both Filament and GLES renderers display live video on matching 3D prim
 * faces via `SharedTextureCacheCoordinator.updateMediaFrame`.
 *
 * Enforces `MediaFilterSource.PARCEL_MEDIA` domain filtering prior to any player preparation or
 * network request, synchronizes `ParcelMediaCommand` play/pause/stop/seek/loop/unload events,
 * respects `autoScale`/`width`/`height`/`loop`, caps dimensions to `maxMediaDimension`, throttles
 * frame readback to 15–30 fps, pauses/releases in background or on audio-only URLs, and evicts
 * dynamic media textures cleanly on stop/unload/parcel change.
 */
class ParcelVideoPlaybackController(
    private val submitFrame: (UUID, ObjectMediaPlayback.MediaFrame, Boolean) -> Boolean,
    private val requestEviction: (UUID) -> Unit,
    private val evaluateMediaDomain: (String, MediaFilterSource) -> MediaDomainEvaluation,
    private val backendFactory: () -> ParcelVideoPlayerBackend,
    private val bridgeStore: ParcelVideoBridgeStore,
    private val deviceTierProvider: () -> DeviceTier = { DeviceTier.STANDARD },
    private val maxMediaDimensionProvider: () -> Int = {
        RenderTierPolicy.forTier(deviceTierProvider()).maxMediaTextureDimension
    },
    private val autoPlayEnabledProvider: () -> Boolean = { true },
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val normalTrimThrottleMs: Long = DEFAULT_NORMAL_TRIM_THROTTLE_MS,
    private val aggressiveTrimCooldownMs: Long = DEFAULT_AGGRESSIVE_TRIM_COOLDOWN_MS,
) : ParcelVideoControlActions {
    private var backend: ParcelVideoPlayerBackend? = null
    private var activeMedia: ParcelMedia? = null
    private var lastPlaybackCommand: MediaPlayback = MediaPlayback()
    private var hasExplicitPlaybackCommand: Boolean = false
    private var audioSettings: AudioSettings = AudioSettings()
    private var powerMode: SharedMediaPowerMode = SharedMediaPowerMode.NORMAL
    private var isForeground: Boolean = true
    private var isPopOutOpen: Boolean = false
    private var isMuted: Boolean = false
    private var userPaused: Boolean = false
    private var userStopped: Boolean = false
    private var wantsPlayback: Boolean = false
    private var naturalWidth: Int = 0
    private var naturalHeight: Int = 0
    private var currentWidth: Int = 0
    private var currentHeight: Int = 0
    private var needsClearFirst: Boolean = true
    private var lastCaptureAtMs: Long = 0L
    private var normalTrimThrottleUntilMs: Long = 0L
    private var aggressiveTrimCooldownUntilMs: Long = 0L
    private var resumeOnForeground: Boolean = false
    private var disposed: Boolean = false

    constructor(
        context: Context,
        host: ViewerHost,
        session: ViewerSession = host.session,
    ) : this(
        submitFrame = { mediaId, frame, clearFirst ->
            session.submitParcelVideoFrame(mediaId = mediaId, frame = frame, clearFirst = clearFirst)
        },
        requestEviction = { mediaId ->
            session.requestParcelVideoEviction(mediaId)
        },
        evaluateMediaDomain = { url, source ->
            host.evaluateMediaDomain(url = url, source = source)
        },
        backendFactory = { Media3ParcelVideoPlayerBackend(context = context, host = host) },
        bridgeStore = host.parcelVideo,
        deviceTierProvider = { host.deviceTier },
        maxMediaDimensionProvider = { RenderTierPolicy.forTier(host.deviceTier).maxMediaTextureDimension },
        autoPlayEnabledProvider = { host.prefs.mediaAutoPlayEnable },
    )

    fun currentFrameIntervalMs(nowMs: Long = clockMs()): Long {
        val base = ParcelVideoPolicy.resolveFrameIntervalMs(deviceTierProvider())
        val throttledForTrim = if (nowMs < normalTrimThrottleUntilMs) {
            maxOf(base, NORMAL_TRIM_FRAME_INTERVAL_MS)
        } else {
            base
        }
        return if (powerMode == SharedMediaPowerMode.THROTTLED) {
            maxOf(throttledForTrim, ParcelVideoPolicy.CONSTRAINED_FRAME_INTERVAL_MS)
        } else {
            throttledForTrim
        }
    }

    /**
     * Handles an OS or host memory trim signal.
     *
     * - [MemoryTrimTier.MODERATE]: clears idle pooled RGBA buffers and scratch arrays.
     * - [MemoryTrimTier.NORMAL]: clears idle buffers, clamps active capture surfaces to at most
     *   [NORMAL_TRIM_MAX_DIMENSION] px, and applies a temporary capture throttle window.
     * - [MemoryTrimTier.AGGRESSIVE]: releases the decoder and `ImageReader`, evicts the dynamic
     *   parcel video texture, publishes [ParcelVideoStatus.PAUSED] (or `IDLE` when no media is
     *   active), and starts a cooldown window before automatic resumption.
     */
    fun trimMemory(tier: MemoryTrimTier, nowMs: Long = clockMs()) {
        if (disposed) return
        when (tier) {
            MemoryTrimTier.MODERATE -> {
                backend?.clearIdleBuffers()
            }

            MemoryTrimTier.NORMAL -> {
                backend?.clearIdleBuffers()
                if (normalTrimThrottleMs > 0L) {
                    normalTrimThrottleUntilMs = maxOf(
                        normalTrimThrottleUntilMs,
                        saturateAdd(nowMs, normalTrimThrottleMs),
                    )
                }
                activeMedia?.let { updateDimensionsAndResizeIfNeeded(it, nowMs = nowMs) }
            }

            MemoryTrimTier.AGGRESSIVE -> {
                wantsPlayback = false
                resumeOnForeground = false
                releaseBackendAndEvict(activeMedia?.mediaId)
                if (aggressiveTrimCooldownMs > 0L) {
                    aggressiveTrimCooldownUntilMs = maxOf(
                        aggressiveTrimCooldownUntilMs,
                        saturateAdd(nowMs, aggressiveTrimCooldownMs),
                    )
                }
                val nextStatus = if (activeMedia != null) ParcelVideoStatus.PAUSED else ParcelVideoStatus.IDLE
                publishState(status = nextStatus, errorMessage = null)
            }
        }
    }

    /** Alias for [trimMemory] matching Android trim callbacks. */
    fun onTrimMemory(tier: MemoryTrimTier, nowMs: Long = clockMs()) = trimMemory(tier = tier, nowMs = nowMs)

    /**
     * Re-evaluates capture dimensions whenever [DeviceTier] changes (for example after a thermal
     * downgrade from `STANDARD` to `CONSTRAINED`) so active `ImageReader` surfaces shrink promptly.
     */
    fun onDeviceTierChanged(
        tier: DeviceTier = deviceTierProvider(),
        nowMs: Long = clockMs(),
    ) {
        if (disposed) return
        activeMedia?.let { updateDimensionsAndResizeIfNeeded(it, nowMs = nowMs, tierOverride = tier) }
    }

    /**
     * Updates the current [SharedMediaPowerMode] derived from battery saver, thermal protection,
     * and cellular data saver signals.
     *
     * - [SharedMediaPowerMode.THROTTLED] suppresses automatic playback on parcel entry while
     *   continuing to allow explicit manual [play].
     * - [SharedMediaPowerMode.PAUSED] pauses playback and releases the decoder and `ImageReader`.
     */
    fun onPowerModeChanged(mode: SharedMediaPowerMode) {
        if (disposed) return
        if (powerMode == mode) return
        powerMode = mode
        if (mode == SharedMediaPowerMode.PAUSED) {
            if (backend != null || wantsPlayback) {
                wantsPlayback = false
                resumeOnForeground = false
                releaseBackendOnly()
                if (activeMedia != null) {
                    publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
                }
            }
        }
    }

    fun onParcelMediaChanged(media: ParcelMedia?) {
        if (disposed) return
        val previous = activeMedia
        val eligible = ParcelVideoPolicy.isEligibleInWorldParcelVideo(media)
        val nextMedia = if (eligible) media else null
        val previousId = previous?.mediaId
        val nextId = nextMedia?.mediaId
        val sameStream = previous != null &&
            nextMedia != null &&
            previousId == nextId &&
            previous.url == nextMedia.url

        if (sameStream) {
            activeMedia = nextMedia
            val resolvedLoop = nextMedia.loop || lastPlaybackCommand.loop
            backend?.setLooping(resolvedLoop)
            updateDimensionsAndResizeIfNeeded(nextMedia)
            publishState(
                status = bridgeStore.state.value.status,
                errorMessage = bridgeStore.state.value.errorMessage,
            )
            return
        }

        // Parcel switched, media unloaded, or switched to audio-only/non-video: release and evict old texture.
        releaseBackendAndEvict(previousId)
        activeMedia = nextMedia
        hasExplicitPlaybackCommand = false
        naturalWidth = 0
        naturalHeight = 0
        currentWidth = 0
        currentHeight = 0
        userPaused = false
        userStopped = false
        resumeOnForeground = false
        lastCaptureAtMs = 0L

        if (nextMedia == null) {
            wantsPlayback = false
            publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
            return
        }

        val nowMs = clockMs()
        val shouldAutoStart = autoPlayEnabledProvider() &&
            powerMode == SharedMediaPowerMode.NORMAL &&
            nowMs >= aggressiveTrimCooldownUntilMs &&
            (
                !hasExplicitPlaybackCommand ||
                    (lastPlaybackCommand.state != MediaState.PAUSED && lastPlaybackCommand.state != MediaState.STOPPED)
                )
        if (shouldAutoStart || (hasExplicitPlaybackCommand && lastPlaybackCommand.state == MediaState.PLAYING)) {
            val _ = startOrResumeInternal(forceStart = true)
        } else {
            wantsPlayback = false
            publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
        }
    }

    fun onMediaPlaybackCommand(playback: MediaPlayback) {
        if (disposed) return
        val previous = lastPlaybackCommand
        lastPlaybackCommand = playback
        hasExplicitPlaybackCommand = true
        val media = activeMedia ?: return

        val effectiveLoop = media.loop || playback.loop
        backend?.setLooping(effectiveLoop)

        val seekChanged = playback.timeSeconds != previous.timeSeconds && playback.timeSeconds >= 0f

        when (playback.state) {
            MediaState.STOPPED -> {
                if (previous.state != MediaState.STOPPED || backend != null) {
                    wantsPlayback = false
                    userPaused = false
                    userStopped = true
                    releaseBackendAndEvict(media.mediaId)
                    publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
                }
            }

            MediaState.PAUSED -> {
                userPaused = true
                wantsPlayback = false
                if (seekChanged) {
                    backend?.seekToMs((playback.timeSeconds * 1000f).toLong())
                }
                backend?.setPlayWhenReady(false)
                backend?.releaseCaptureSurface()
                if (backend != null) {
                    publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
                }
            }

            MediaState.PLAYING -> {
                userPaused = false
                userStopped = false
                val wasPrepared = backend != null
                val _ = startOrResumeInternal(forceStart = true)
                if (seekChanged || (!wasPrepared && playback.timeSeconds > 0f)) {
                    backend?.seekToMs((playback.timeSeconds * 1000f).toLong())
                }
            }
        }
    }

    fun onAudioSettingsChanged(settings: AudioSettings) {
        if (disposed) return
        audioSettings = settings
        if (!settings.mediaOn) {
            if (backend != null) {
                resumeOnForeground = wantsPlayback
                releaseBackendAndEvict(activeMedia?.mediaId)
                publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            }
            return
        }
        backend?.setVolume(effectiveVolume())
        if (resumeOnForeground && isForeground && !isPopOutOpen && !userPaused && !userStopped) {
            resumeOnForeground = false
            val _ = startOrResumeInternal(forceStart = false)
        }
    }

    fun onLifecycleForegroundChanged(foreground: Boolean) {
        if (disposed) return
        if (isForeground == foreground) return
        isForeground = foreground
        if (!foreground) {
            resumeOnForeground = wantsPlayback && !userPaused && !userStopped
            // Release decoder in background to protect battery and memory budgets.
            releaseBackendOnly()
            if (activeMedia != null && resumeOnForeground) {
                publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            }
        } else if (resumeOnForeground && audioSettings.mediaOn && !isPopOutOpen && !userPaused && !userStopped) {
            resumeOnForeground = false
            val _ = startOrResumeInternal(forceStart = false)
        }
    }

    fun onPopOutDialogStateChanged(open: Boolean) {
        if (disposed) return
        if (isPopOutOpen == open) return
        isPopOutOpen = open
        if (open) {
            if (wantsPlayback) {
                backend?.setPlayWhenReady(false)
                backend?.releaseCaptureSurface()
                publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            }
        } else if (wantsPlayback && isForeground && audioSettings.mediaOn && !userPaused && !userStopped && powerMode != SharedMediaPowerMode.PAUSED) {
            backend?.setPlayWhenReady(true)
            publishState(status = ParcelVideoStatus.PLAYING, errorMessage = null)
        }
    }

    fun onCacheReset() {
        if (disposed) return
        val wasRunning = wantsPlayback && !userPaused && !userStopped
        releaseBackendOnly()
        if (wasRunning && isForeground && audioSettings.mediaOn && !isPopOutOpen) {
            val _ = startOrResumeInternal(forceStart = false)
        }
    }

    /**
     * Poll and submit one RGBA8 video frame if playing in foreground and the throttled cadence
     * interval (15–30 fps) has elapsed.
     */
    fun pollAndSubmitFrame(nowMs: Long = clockMs()): Boolean {
        val candidate = prepareFrameCaptureCandidate(nowMs) ?: return false
        return when (val outcome = candidate.backend.captureFrame()) {
            ParcelVideoCaptureOutcome.NoFrame -> false

            is ParcelVideoCaptureOutcome.Frame -> submitCapturedFrame(candidate, outcome.frame, nowMs)

            is ParcelVideoCaptureOutcome.Error -> {
                handleBackendError(candidate.backend, outcome.code)
                false
            }
        }
    }

    /**
     * Poll one RGBA8 video frame on [captureDispatcher] (off the Compose Main dispatcher) while
     * keeping controller state checks and `ExoPlayer` control calls on the caller thread.
     */
    suspend fun pollAndSubmitFrameOffMain(
        captureDispatcher: CoroutineDispatcher = Dispatchers.Default,
        nowMs: Long = clockMs(),
    ): Boolean {
        val candidate = prepareFrameCaptureCandidate(nowMs) ?: return false
        val outcome = withContext(captureDispatcher) {
            candidate.backend.captureFrame()
        }
        return when (outcome) {
            ParcelVideoCaptureOutcome.NoFrame -> false

            is ParcelVideoCaptureOutcome.Frame -> {
                try {
                    submitCapturedFrame(candidate, outcome.frame, nowMs)
                } catch (ce: CancellationException) {
                    outcome.frame.release()
                    throw ce
                }
            }

            is ParcelVideoCaptureOutcome.Error -> {
                handleBackendError(candidate.backend, outcome.code)
                false
            }
        }
    }

    private data class CaptureCandidate(
        val mediaId: UUID,
        val backend: ParcelVideoPlayerBackend,
    )

    private fun prepareFrameCaptureCandidate(nowMs: Long): CaptureCandidate? {
        if (disposed || !isForeground || isPopOutOpen || !audioSettings.mediaOn) return null
        if (powerMode == SharedMediaPowerMode.PAUSED) return null
        if (nowMs < aggressiveTrimCooldownUntilMs) return null
        val media = activeMedia ?: return null
        val mediaId = media.mediaId ?: return null
        val activeBackend = backend ?: return null
        val currentStatus = bridgeStore.state.value.status
        if (currentStatus != ParcelVideoStatus.PLAYING && currentStatus != ParcelVideoStatus.BUFFERING) {
            return null
        }
        val intervalMs = currentFrameIntervalMs(nowMs)
        if (lastCaptureAtMs > 0L && nowMs - lastCaptureAtMs < intervalMs) {
            return null
        }
        return CaptureCandidate(mediaId = mediaId, backend = activeBackend)
    }

    private fun submitCapturedFrame(
        candidate: CaptureCandidate,
        frame: ObjectMediaPlayback.MediaFrame,
        nowMs: Long,
    ): Boolean {
        if (disposed ||
            !isForeground ||
            isPopOutOpen ||
            !audioSettings.mediaOn ||
            powerMode == SharedMediaPowerMode.PAUSED ||
            nowMs < aggressiveTrimCooldownUntilMs ||
            backend !== candidate.backend ||
            activeMedia?.mediaId != candidate.mediaId
        ) {
            frame.release()
            return false
        }
        lastCaptureAtMs = nowMs
        val submitted = try {
            submitFrame(candidate.mediaId, frame, needsClearFirst)
        } catch (err: Throwable) {
            frame.release()
            throw err
        }
        if (submitted) {
            needsClearFirst = false
            if (bridgeStore.state.value.status == ParcelVideoStatus.BUFFERING) {
                publishState(status = ParcelVideoStatus.PLAYING, errorMessage = null)
            }
        } else {
            frame.release()
        }
        return submitted
    }

    override fun togglePlayPause(): Boolean {
        if (disposed) return false
        val currentStatus = bridgeStore.state.value.status
        return if (currentStatus == ParcelVideoStatus.PLAYING || currentStatus == ParcelVideoStatus.BUFFERING) {
            pause()
            false
        } else {
            play()
        }
    }

    override fun play(): Boolean {
        if (disposed) return false
        userPaused = false
        userStopped = false
        aggressiveTrimCooldownUntilMs = 0L
        return startOrResumeInternal(forceStart = true)
    }

    override fun pause() {
        if (disposed) return
        userPaused = true
        wantsPlayback = false
        backend?.setPlayWhenReady(false)
        backend?.releaseCaptureSurface()
        if (activeMedia != null) {
            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
        }
    }

    override fun stop() {
        if (disposed) return
        wantsPlayback = false
        userPaused = false
        userStopped = true
        resumeOnForeground = false
        releaseBackendAndEvict(activeMedia?.mediaId)
        publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
    }

    override fun setMuted(muted: Boolean) {
        if (disposed) return
        if (isMuted == muted) return
        isMuted = muted
        backend?.setVolume(effectiveVolume())
        publishState(
            status = bridgeStore.state.value.status,
            errorMessage = bridgeStore.state.value.errorMessage,
        )
    }

    override fun toggleMute() {
        setMuted(!isMuted)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        bridgeStore.detachController(this)
        releaseBackendAndEvict(activeMedia?.mediaId)
        activeMedia = null
        bridgeStore.updateState(ParcelVideoPlaybackState())
    }

    private fun startOrResumeInternal(forceStart: Boolean): Boolean {
        val media = activeMedia ?: return false
        val mediaId = media.mediaId ?: return false
        if (!audioSettings.mediaOn || powerMode == SharedMediaPowerMode.PAUSED) {
            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            return false
        }
        if (!forceStart && clockMs() < aggressiveTrimCooldownUntilMs) {
            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            return false
        }
        if (!isForeground) {
            wantsPlayback = true
            resumeOnForeground = true
            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            return false
        }
        if (isPopOutOpen && !forceStart) {
            wantsPlayback = true
            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            return false
        }

        // Requirement 2: always enforce PARCEL_MEDIA domain filter before creating player / connecting.
        val evaluation = evaluateMediaDomain(media.url, MediaFilterSource.PARCEL_MEDIA)
        if (evaluation != MediaDomainEvaluation.ALLOWED) {
            wantsPlayback = false
            releaseBackendAndEvict(mediaId)
            publishState(status = ParcelVideoStatus.BLOCKED, errorMessage = null)
            return false
        }

        val existing = backend
        if (existing != null) {
            wantsPlayback = true
            existing.setVolume(effectiveVolume())
            existing.setLooping(media.loop || lastPlaybackCommand.loop)
            existing.setPlayWhenReady(true)
            publishState(status = ParcelVideoStatus.PLAYING, errorMessage = null)
            return true
        }

        val nowMs = clockMs()
        val (targetW, targetH) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = media,
            naturalWidth = naturalWidth,
            naturalHeight = naturalHeight,
            maxMediaDimension = effectiveMaxMediaDimension(nowMs),
        )
        currentWidth = targetW
        currentHeight = targetH
        needsClearFirst = true
        wantsPlayback = true

        val created = backendFactory()
        backend = created
        publishState(status = ParcelVideoStatus.BUFFERING, errorMessage = null)
        created.prepare(
            url = media.url,
            loop = media.loop || lastPlaybackCommand.loop,
            volume = effectiveVolume(),
            playWhenReady = !isPopOutOpen,
            targetWidth = targetW,
            targetHeight = targetH,
            onVideoSizeChanged = { width, height ->
                if (disposed || backend !== created) return@prepare
                naturalWidth = width
                naturalHeight = height
                activeMedia?.let { updateDimensionsAndResizeIfNeeded(it) }
            },
            onPlaybackStateChanged = { state ->
                if (disposed || backend !== created) return@prepare
                when (state) {
                    ParcelVideoBackendState.BUFFERING -> {
                        if (wantsPlayback && !userPaused) {
                            publishState(status = ParcelVideoStatus.BUFFERING, errorMessage = null)
                        }
                    }

                    ParcelVideoBackendState.READY -> {
                        val nextStatus = if (wantsPlayback && !userPaused && !isPopOutOpen) {
                            ParcelVideoStatus.PLAYING
                        } else {
                            ParcelVideoStatus.PAUSED
                        }
                        publishState(status = nextStatus, errorMessage = null)
                    }

                    ParcelVideoBackendState.ENDED -> {
                        val looping = (activeMedia?.loop == true) || lastPlaybackCommand.loop
                        if (!looping) {
                            wantsPlayback = false
                            releaseBackendOnly()
                            publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
                        }
                    }

                    ParcelVideoBackendState.IDLE -> {
                        val currentStatus = bridgeStore.state.value.status
                        if (wantsPlayback ||
                            currentStatus == ParcelVideoStatus.PLAYING ||
                            currentStatus == ParcelVideoStatus.BUFFERING
                        ) {
                            wantsPlayback = false
                            releaseBackendOnly()
                            publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
                        }
                    }
                }
            },
            onError = { code ->
                handleBackendError(created, code)
            },
        )
        return true
    }

    private fun handleBackendError(
        sourceBackend: ParcelVideoPlayerBackend,
        code: String,
    ) {
        if (disposed || backend !== sourceBackend) return
        wantsPlayback = false
        releaseBackendOnly()
        publishState(status = ParcelVideoStatus.ERROR, errorMessage = code)
    }

    private fun effectiveMaxMediaDimension(
        nowMs: Long = clockMs(),
        tierOverride: DeviceTier? = null,
    ): Int {
        val providerCap = maxMediaDimensionProvider()
        val tierCap = if (tierOverride != null) {
            minOf(providerCap, RenderTierPolicy.forTier(tierOverride).maxMediaTextureDimension)
        } else {
            providerCap
        }
        return if (nowMs < normalTrimThrottleUntilMs) {
            minOf(tierCap, NORMAL_TRIM_MAX_DIMENSION)
        } else {
            tierCap
        }
    }

    private fun updateDimensionsAndResizeIfNeeded(
        media: ParcelMedia,
        nowMs: Long = clockMs(),
        tierOverride: DeviceTier? = null,
    ) {
        val (targetW, targetH) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = media,
            naturalWidth = naturalWidth,
            naturalHeight = naturalHeight,
            maxMediaDimension = effectiveMaxMediaDimension(nowMs = nowMs, tierOverride = tierOverride),
        )
        if (targetW != currentWidth || targetH != currentHeight) {
            currentWidth = targetW
            currentHeight = targetH
            needsClearFirst = true
            backend?.resizeSurface(targetW, targetH)
            publishState(
                status = bridgeStore.state.value.status,
                errorMessage = bridgeStore.state.value.errorMessage,
            )
        }
    }

    private fun effectiveVolume(): Float = if (isMuted || !audioSettings.mediaOn || audioSettings.masterMuted) {
        0f
    } else {
        audioSettings.effectiveMediaVolume.coerceIn(0f, 1f)
    }

    private fun releaseBackendOnly() {
        val current = backend
        backend = null
        current?.release()
    }

    private fun releaseBackendAndEvict(mediaId: UUID?) {
        releaseBackendOnly()
        needsClearFirst = true
        if (mediaId != null) {
            requestEviction(mediaId)
        }
    }

    private fun publishState(
        status: ParcelVideoStatus,
        errorMessage: String?,
    ) {
        val media = activeMedia
        bridgeStore.updateState(
            ParcelVideoPlaybackState(
                mediaId = media?.mediaId,
                url = media?.url.orEmpty(),
                title = media?.description?.trim().orEmpty(),
                status = status,
                isMuted = isMuted,
                isLooping = (media?.loop == true) || lastPlaybackCommand.loop,
                width = currentWidth,
                height = currentHeight,
                errorMessage = errorMessage,
            ),
        )
    }

    companion object {
        /** Max capture dimension applied during a [MemoryTrimTier.NORMAL] trim window. */
        const val NORMAL_TRIM_MAX_DIMENSION: Int = 256

        /** Throttled frame capture interval (~10 fps) during a [MemoryTrimTier.NORMAL] trim window. */
        const val NORMAL_TRIM_FRAME_INTERVAL_MS: Long = 100L

        /** Default duration of the [MemoryTrimTier.NORMAL] capture throttle and downscale window. */
        const val DEFAULT_NORMAL_TRIM_THROTTLE_MS: Long = 15_000L

        /** Default cooldown window after [MemoryTrimTier.AGGRESSIVE] before automatic resumption. */
        const val DEFAULT_AGGRESSIVE_TRIM_COOLDOWN_MS: Long = 10_000L

        private fun saturateAdd(base: Long, delta: Long): Long = if (base > Long.MAX_VALUE - delta) {
            Long.MAX_VALUE
        } else {
            base + delta
        }
    }
}
