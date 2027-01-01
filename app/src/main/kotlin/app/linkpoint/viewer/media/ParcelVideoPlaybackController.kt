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
import java.util.UUID

/** Normalized backend playback state reported by [ParcelVideoPlayerBackend]. */
enum class ParcelVideoBackendState {
    IDLE,
    BUFFERING,
    READY,
    ENDED,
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

    fun captureFrame(): ObjectMediaPlayback.MediaFrame?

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
        onErrorCallback = onError

        val bridge = bridgeFactory()
        val producerSurface = try {
            bridge.initialize(safeW, safeH)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            logWarning("Parcel video EGL bridge init failed (${safeW}x$safeH): ${err.message}", err)
            val _ = runCatching { bridge.release() }
            onErrorCallback = null
            onError("VIDEO_SURFACE_BRIDGE_INIT_FAILED")
            return
        }

        surfaceBridge = bridge
        surfaceWidth = safeW
        surfaceHeight = safeH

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
        val bridge = surfaceBridge ?: return
        if (player == null) return
        val safeW = clampParcelVideoDimension(width)
        val safeH = clampParcelVideoDimension(height)
        if (safeW == surfaceWidth && safeH == surfaceHeight) return
        val resized = bridge.resize(safeW, safeH)
        if (resized) {
            surfaceWidth = safeW
            surfaceHeight = safeH
        } else {
            logWarning("Parcel video EGL bridge failed to resize offscreen target to ${safeW}x$safeH", null)
            onErrorCallback?.invoke("VIDEO_SURFACE_RESIZE_FAILED")
        }
    }

    override fun captureFrame(): ObjectMediaPlayback.MediaFrame? {
        val bridge = surfaceBridge ?: return null
        return when (val result = bridge.captureLatestFrame()) {
            ParcelVideoFrameCaptureResult.NoNewFrame -> null

            is ParcelVideoFrameCaptureResult.Frame -> {
                consecutiveCaptureFailures = 0
                captureErrorEscalated = false
                result.frame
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
                    onErrorCallback?.invoke("VIDEO_FRAME_CAPTURE_FAILED:${result.code}")
                }
                null
            }
        }
    }

    override fun release() {
        val exo = player
        player = null
        if (exo != null) {
            val _ = runCatching { exo.setVideoSurface(null) }
            exo.release()
        }
        val bridge = surfaceBridge
        surfaceBridge = null
        onErrorCallback = null
        surfaceWidth = 0
        surfaceHeight = 0
        consecutiveCaptureFailures = 0
        captureErrorEscalated = false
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
) : ParcelVideoControlActions {
    private var backend: ParcelVideoPlayerBackend? = null
    private var activeMedia: ParcelMedia? = null
    private var lastPlaybackCommand: MediaPlayback = MediaPlayback()
    private var hasExplicitPlaybackCommand: Boolean = false
    private var audioSettings: AudioSettings = AudioSettings()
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

    fun currentFrameIntervalMs(): Long = ParcelVideoPolicy.resolveFrameIntervalMs(deviceTierProvider())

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

        val shouldAutoStart = autoPlayEnabledProvider() &&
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
                publishState(status = ParcelVideoStatus.PAUSED, errorMessage = null)
            }
        } else if (wantsPlayback && isForeground && audioSettings.mediaOn && !userPaused && !userStopped) {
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
        if (disposed || !isForeground || isPopOutOpen || !audioSettings.mediaOn) return false
        val media = activeMedia ?: return false
        val mediaId = media.mediaId ?: return false
        val activeBackend = backend ?: return false
        val currentStatus = bridgeStore.state.value.status
        if (currentStatus != ParcelVideoStatus.PLAYING && currentStatus != ParcelVideoStatus.BUFFERING) {
            return false
        }
        val intervalMs = currentFrameIntervalMs()
        if (lastCaptureAtMs > 0L && nowMs - lastCaptureAtMs < intervalMs) {
            return false
        }
        val frame = activeBackend.captureFrame() ?: return false
        lastCaptureAtMs = nowMs
        val submitted = submitFrame(mediaId, frame, needsClearFirst)
        if (submitted) {
            needsClearFirst = false
            if (bridgeStore.state.value.status == ParcelVideoStatus.BUFFERING) {
                publishState(status = ParcelVideoStatus.PLAYING, errorMessage = null)
            }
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
        return startOrResumeInternal(forceStart = true)
    }

    override fun pause() {
        if (disposed) return
        userPaused = true
        wantsPlayback = false
        backend?.setPlayWhenReady(false)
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
        if (!audioSettings.mediaOn) {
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

        val (targetW, targetH) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = media,
            naturalWidth = naturalWidth,
            naturalHeight = naturalHeight,
            maxMediaDimension = maxMediaDimensionProvider(),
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
                activeMedia?.let(::updateDimensionsAndResizeIfNeeded)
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
                            publishState(status = ParcelVideoStatus.IDLE, errorMessage = null)
                        }
                    }

                    ParcelVideoBackendState.IDLE -> Unit
                }
            },
            onError = { code ->
                if (disposed || backend !== created) return@prepare
                wantsPlayback = false
                publishState(status = ParcelVideoStatus.ERROR, errorMessage = code)
            },
        )
        return true
    }

    private fun updateDimensionsAndResizeIfNeeded(media: ParcelMedia) {
        val (targetW, targetH) = ParcelVideoPolicy.resolveCaptureDimensions(
            parcelMedia = media,
            naturalWidth = naturalWidth,
            naturalHeight = naturalHeight,
            maxMediaDimension = maxMediaDimensionProvider(),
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
}
