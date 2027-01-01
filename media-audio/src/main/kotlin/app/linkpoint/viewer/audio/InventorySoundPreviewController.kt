package app.linkpoint.viewer.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import androidx.annotation.VisibleForTesting
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.audio.SoundAssets
import app.linkpoint.core.audio.SoundFetcher
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Host-owned controller for local-only inventory sound previews.
 *
 * Mirrors [NotificationTonePreviewController]: enforces [AudioSettings.effectiveSoundOn],
 * foreground state, active voice/ringing suppression, asset readiness, and
 * [SystemAudioPolicyGate.allowsTonePreview]; acquires transient ducking focus via
 * [AppAudioFocusCoordinator.requestTonePreviewFocus] with monotonic generation tokens; and plays
 * decoded Ogg Vorbis audio through a dedicated non-spatial stereo player bridge decoupled from
 * [AndroidSoundBackend]. Emits zero Second Life simulator packets.
 */
class InventorySoundPreviewController internal constructor(
    private val scope: CoroutineScope,
    private val assets: SoundAssets,
    private val settings: StateFlow<AudioSettings>,
    private val policyGate: SystemAudioPolicyGate,
    private val audioFocusCoordinator: AppAudioFocusCoordinator,
    private val isAppInForeground: () -> Boolean,
    private val isVoiceOrRingingActive: () -> Boolean,
    private val bridge: SoundPreviewPlayerBridge,
    private val stagedFileProvider: (UUID) -> File? = { null },
) : InventorySoundPreviewContract {
    constructor(
        sounds: SoundFetcher,
        stagedDirProvider: () -> File,
        scope: CoroutineScope,
        settings: StateFlow<AudioSettings>,
        policyGate: SystemAudioPolicyGate,
        audioFocusCoordinator: AppAudioFocusCoordinator,
        isAppInForeground: () -> Boolean,
        isVoiceOrRingingActive: () -> Boolean,
    ) : this(
        scope = scope,
        assets = sounds,
        settings = settings,
        policyGate = policyGate,
        audioFocusCoordinator = audioFocusCoordinator,
        isAppInForeground = isAppInForeground,
        isVoiceOrRingingActive = isVoiceOrRingingActive,
        bridge = AndroidSoundPreviewPlayerBridge(
            scope = scope,
            sounds = sounds,
            stagedFileProvider = { id ->
                File(stagedDirProvider(), "$id.ogg").takeIf { it.isFile && it.length() > 0L }
            },
        ),
        stagedFileProvider = { id ->
            File(stagedDirProvider(), "$id.ogg").takeIf { it.isFile && it.length() > 0L }
        },
    )

    private val lock = Any()

    @Volatile
    private var activeBridge: SoundPreviewPlayerBridge = bridge
    private var previewGeneration: Long = 0L
    private var activeFocusOwner: Any? = null
    private var activePlaybackToken: Long? = null
    private var deferredPreviewJob: Job? = null
    private var focusAcquired: Boolean = false
    private val settingsJob: Job

    private val _playingSoundId = MutableStateFlow<UUID?>(null)
    private val _playbackFailureSoundId = MutableStateFlow<UUID?>(null)

    /** Currently auditioned local inventory sound UUID, or `null` when idle. */
    override val playingSoundId: StateFlow<UUID?> = _playingSoundId.asStateFlow()

    /**
     * Sound UUID whose most recent local preview failed asynchronously during decode or
     * [AudioTrack] playback, or `null` when no async failure is active.
     */
    override val playbackFailureSoundId: StateFlow<UUID?> = _playbackFailureSoundId.asStateFlow()

    init {
        settingsJob = scope.launch {
            settings.collect { cfg ->
                onSettingsChanged(cfg)
            }
        }
    }

    /**
     * Stops any active preview, validates [AudioSettings.effectiveSoundOn], foreground state,
     * voice/ringing suppression, asset readiness, and [SystemAudioPolicyGate.allowsTonePreview],
     * acquires transient ducking focus via [AppAudioFocusCoordinator.requestTonePreviewFocus],
     * and plays [soundId] locally through the dedicated non-spatial stereo bridge.
     */
    override fun play(soundId: UUID): Boolean = playWithResult(soundId) == InventorySoundPreviewPlayResult.STARTED

    /**
     * Same behavior as [play], returning a typed [InventorySoundPreviewPlayResult] distinguishing
     * mute, background, active voice/call, system audio policy, audio focus denial, missing asset,
     * and bridge playback failures.
     */
    override fun playWithResult(soundId: UUID): InventorySoundPreviewPlayResult {
        stop()

        if (soundId == Messages.NULL_UUID) return InventorySoundPreviewPlayResult.ASSET_UNAVAILABLE
        val cfg = settings.value
        if (!cfg.effectiveSoundOn) return InventorySoundPreviewPlayResult.MUTED
        if (!isAppInForeground()) return InventorySoundPreviewPlayResult.APP_BACKGROUNDED
        if (isVoiceOrRingingActive()) return InventorySoundPreviewPlayResult.VOICE_OR_CALL_ACTIVE
        if (!isAssetReady(soundId)) return InventorySoundPreviewPlayResult.ASSET_UNAVAILABLE
        if (!policyGate.allowsTonePreview()) {
            if (
                !policyGate.policyState.value.isCacheWarm &&
                !audioFocusCoordinator.isVoiceFocusActive &&
                !audioFocusCoordinator.isRingtoneFocusActive
            ) {
                if (deferPreviewWhilePolicyCold(soundId)) {
                    return InventorySoundPreviewPlayResult.STARTED
                }
            }
            return InventorySoundPreviewPlayResult.SYSTEM_POLICY_BLOCKED
        }
        return startPreviewNow(soundId)
    }

    private fun deferPreviewWhilePolicyCold(soundId: UUID): Boolean {
        val startFocusRev = audioFocusCoordinator.voiceOrRingtoneFocusRevision.value
        val gen = synchronized(lock) {
            ++previewGeneration
        }
        val job = scope.launch {
            val shouldReplay = withTimeoutOrNull(DEFAULT_COLD_START_REPLAY_WINDOW_MS) {
                combine(
                    policyGate.policyState,
                    audioFocusCoordinator.voiceOrRingtoneFocusRevision,
                ) { policy, focusRev ->
                    policy.isCacheWarm to focusRev
                }.first { (warm, focusRev) ->
                    focusRev != startFocusRev || warm
                }.let { (warm, focusRev) ->
                    warm && focusRev == startFocusRev
                }
            } ?: false
            if (!shouldReplay) {
                synchronized(lock) {
                    if (previewGeneration == gen) {
                        deferredPreviewJob = null
                    }
                }
                return@launch
            }
            val stillCurrent = synchronized(lock) {
                if (previewGeneration == gen) {
                    deferredPreviewJob = null
                    true
                } else {
                    false
                }
            }
            if (!stillCurrent) return@launch
            if (soundId == Messages.NULL_UUID) return@launch
            if (!settings.value.effectiveSoundOn) return@launch
            if (!isAppInForeground()) return@launch
            if (isVoiceOrRingingActive()) return@launch
            if (audioFocusCoordinator.isVoiceFocusActive || audioFocusCoordinator.isRingtoneFocusActive) return@launch
            if (!isAssetReady(soundId)) return@launch
            if (!policyGate.allowsTonePreview()) return@launch
            val _ = startPreviewNow(soundId)
        }
        val cancelImmediately = synchronized(lock) {
            if (previewGeneration != gen) {
                true
            } else {
                deferredPreviewJob = job
                false
            }
        }
        if (cancelImmediately) {
            job.cancel()
            return false
        }
        val _ = job.invokeOnCompletion {
            synchronized(lock) {
                if (deferredPreviewJob === job) {
                    deferredPreviewJob = null
                }
            }
        }
        return true
    }

    private fun startPreviewNow(soundId: UUID): InventorySoundPreviewPlayResult {
        val attemptFocusOwner = Any()
        val gen = synchronized(lock) {
            val nextGen = ++previewGeneration
            activeFocusOwner = attemptFocusOwner
            activePlaybackToken = nextGen
            focusAcquired = false
            nextGen
        }

        val focusResult = audioFocusCoordinator.requestTonePreviewFocus(
            owner = attemptFocusOwner,
            onAudioBecomingNoisy = { stopIfGeneration(gen, externalLoss = false) },
        ) { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> stopIfGeneration(gen, externalLoss = true)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> stopIfGeneration(gen, externalLoss = false, transientExternalLoss = true)
            }
        }
        if (focusResult != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            synchronized(lock) {
                if (previewGeneration == gen) {
                    activeFocusOwner = null
                    activePlaybackToken = null
                    focusAcquired = false
                    _playingSoundId.value = null
                }
            }
            return InventorySoundPreviewPlayResult.AUDIO_FOCUS_DENIED
        }

        val stillCurrentBeforePlay = synchronized(lock) {
            if (previewGeneration == gen) {
                focusAcquired = true
                true
            } else {
                false
            }
        }
        if (!stillCurrentBeforePlay) {
            audioFocusCoordinator.abandonTonePreviewFocus(attemptFocusOwner)
            return InventorySoundPreviewPlayResult.PLAYBACK_FAILED
        }

        val initialVolume = settings.value.effectiveSoundVolume.coerceIn(0f, 1f)
        val currentBridge = activeBridge
        val started = runCatching {
            currentBridge.play(
                token = gen,
                soundId = soundId,
                volume = initialVolume,
                onCompleted = {
                    stopIfGeneration(gen, externalLoss = false)
                },
                onFailed = {
                    stopIfGeneration(gen, externalLoss = false, failedSoundId = soundId)
                },
            )
        }.getOrDefault(false)
        if (!started) {
            val shouldAbandon = synchronized(lock) {
                if (previewGeneration == gen) {
                    val held = focusAcquired
                    focusAcquired = false
                    activeFocusOwner = null
                    activePlaybackToken = null
                    _playingSoundId.value = null
                    held
                } else {
                    false
                }
            }
            if (shouldAbandon) {
                audioFocusCoordinator.abandonTonePreviewFocus(attemptFocusOwner)
            }
            return InventorySoundPreviewPlayResult.PLAYBACK_FAILED
        }

        var stopOrphan = false
        synchronized(lock) {
            if (previewGeneration != gen) {
                stopOrphan = true
            } else {
                _playingSoundId.value = soundId
            }
        }
        if (stopOrphan) {
            val _ = runCatching { currentBridge.stop(gen) }
            audioFocusCoordinator.abandonTonePreviewFocus(attemptFocusOwner)
            return InventorySoundPreviewPlayResult.PLAYBACK_FAILED
        }
        return InventorySoundPreviewPlayResult.STARTED
    }

    /** Clears any recorded asynchronous playback failure state. */
    override fun clearPlaybackFailure() {
        synchronized(lock) {
            _playbackFailureSoundId.value = null
        }
    }

    /**
     * Immediately stops active inventory sound preview playback and releases tone preview focus
     * when Android OS audio policy transitions to a blocked state (Silent, Vibrate, DND, or
     * non-normal call mode).
     */
    fun onSystemAudioPolicyChanged() {
        if (!policyGate.policyState.value.isCacheWarm) {
            stopInternal(cancelDeferred = false)
            return
        }
        if (!policyGate.allowsTonePreview(refreshIfCold = false)) {
            stop()
        }
    }

    /** Stops any active preview playback and releases tone preview focus immediately. Idempotent. */
    override fun stop() {
        stopInternal(cancelDeferred = true)
    }

    private fun stopInternal(cancelDeferred: Boolean) {
        val tokenToStop: Long?
        val ownerToAbandon: Any?
        val deferredToCancel: Job?
        synchronized(lock) {
            val active = _playingSoundId.value != null || focusAcquired || activePlaybackToken != null
            tokenToStop = if (active) activePlaybackToken else null
            ownerToAbandon = if (focusAcquired) activeFocusOwner else null
            activeFocusOwner = null
            activePlaybackToken = null
            focusAcquired = false
            if (cancelDeferred) {
                deferredToCancel = deferredPreviewJob
                deferredPreviewJob = null
                previewGeneration++
            } else {
                deferredToCancel = null
                if (active) {
                    previewGeneration++
                }
            }
            _playingSoundId.value = null
            _playbackFailureSoundId.value = null
        }
        deferredToCancel?.cancel()
        if (tokenToStop != null) {
            val _ = runCatching { activeBridge.stop(tokenToStop) }
        }
        if (ownerToAbandon != null) {
            audioFocusCoordinator.abandonTonePreviewFocus(ownerToAbandon, externalLoss = false)
        }
    }

    /** Applies live [AudioSettings] changes: stops immediately when muted, or updates playback volume. */
    internal fun onSettingsChanged(cfg: AudioSettings) {
        if (!cfg.effectiveSoundOn) {
            stop()
            return
        }
        val token = synchronized(lock) {
            if (_playingSoundId.value != null) activePlaybackToken else null
        } ?: return
        val vol = cfg.effectiveSoundVolume.coerceIn(0f, 1f)
        val _ = runCatching { activeBridge.setVolume(token, vol) }
    }

    /** Stops active playback, releases focus, and cancels internal observers on host shutdown. */
    override fun release() {
        settingsJob.cancel()
        stop()
    }

    @VisibleForTesting
    fun setBridgeForTest(testBridge: SoundPreviewPlayerBridge?) {
        stop()
        activeBridge = testBridge ?: bridge
    }

    private fun isAssetReady(soundId: UUID): Boolean {
        if (assets.isReady(soundId)) return true
        val staged = stagedFileProvider(soundId)
        return staged != null && staged.isFile && staged.length() > 0L
    }

    private fun stopIfGeneration(
        gen: Long,
        externalLoss: Boolean = false,
        transientExternalLoss: Boolean = false,
        failedSoundId: UUID? = null,
    ) {
        val tokenToStop: Long?
        val ownerToAbandon: Any?
        synchronized(lock) {
            if (previewGeneration != gen) return
            val active = _playingSoundId.value != null || focusAcquired || activePlaybackToken != null
            tokenToStop = if (active) activePlaybackToken else null
            ownerToAbandon = if (focusAcquired) activeFocusOwner else null
            activeFocusOwner = null
            activePlaybackToken = null
            focusAcquired = false
            previewGeneration++
            _playingSoundId.value = null
            if (failedSoundId != null) {
                _playbackFailureSoundId.value = failedSoundId
            }
        }
        if (tokenToStop != null) {
            val _ = runCatching { activeBridge.stop(tokenToStop) }
        }
        if (ownerToAbandon != null) {
            audioFocusCoordinator.abandonTonePreviewFocus(
                owner = ownerToAbandon,
                externalLoss = externalLoss,
                transientExternalLoss = transientExternalLoss,
            )
        }
    }

    interface SoundPreviewPlayerBridge {
        fun play(
            token: Long,
            soundId: UUID,
            volume: Float,
            onCompleted: () -> Unit,
            onFailed: () -> Unit,
        ): Boolean

        fun setVolume(
            token: Long,
            volume: Float,
        )

        fun stop(token: Long)
    }

    internal interface PcmAudioTrack {
        fun setVolume(gain: Float): Int
        fun play()
        fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, writeMode: Int): Int
        fun pause()
        fun flush()
        fun stop()
        fun release()
    }

    private class RealPcmAudioTrack(
        private val delegate: AudioTrack,
    ) : PcmAudioTrack {
        override fun setVolume(gain: Float): Int = delegate.setVolume(gain)
        override fun play() = delegate.play()
        override fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, writeMode: Int): Int = delegate.write(audioData, offsetInShorts, sizeInShorts, writeMode)
        override fun pause() = delegate.pause()
        override fun flush() = delegate.flush()
        override fun stop() = delegate.stop()
        override fun release() = delegate.release()
    }

    internal class AndroidSoundPreviewPlayerBridge(
        private val scope: CoroutineScope,
        private val sounds: SoundFetcher? = null,
        private val stagedFileProvider: (UUID) -> File? = { null },
        private val ioDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
        private val pcmDecoder: (ByteArray?, File?, () -> Boolean) -> FloatArray? =
            { bytes, stagedFile, isCancelled ->
                OggVorbisPcmDecoder.decode(
                    bytes = bytes,
                    stagedFile = stagedFile,
                    isCancelled = isCancelled,
                )
            },
        internal val audioUsage: Int = AudioAttributes.USAGE_MEDIA,
        internal val maxDurationMs: Long? = null,
        private val trackFactory: (Int) -> PcmAudioTrack = { bufferBytes ->
            createPlatformAudioTrack(bufferBytes, audioUsage)
        },
        private val minBufferBytesProvider: () -> Int = ::defaultMinBufferBytes,
    ) : SoundPreviewPlayerBridge {
        private class PlaybackHandle(
            initialVolume: Float,
        ) {
            val stopped = AtomicBoolean(false)
            val volume = AtomicReference(initialVolume.coerceIn(0f, 1f))
            val trackLock = Any()
            val track = AtomicReference<PcmAudioTrack?>(null)
            var job: Job? = null
        }

        private val bridgeLock = Any()
        private val activeHandles = LinkedHashMap<Long, PlaybackHandle>()

        override fun play(
            token: Long,
            soundId: UUID,
            volume: Float,
            onCompleted: () -> Unit,
            onFailed: () -> Unit,
        ): Boolean {
            val bytes = sounds?.peek(soundId)?.bytes
            val stagedFile = stagedFileProvider(soundId)
            if (bytes == null && (stagedFile == null || !stagedFile.isFile || stagedFile.length() <= 0L)) {
                return false
            }

            val handle = PlaybackHandle(initialVolume = volume)
            synchronized(bridgeLock) {
                val _ = activeHandles.put(token, handle)
            }

            val job = scope.launch(ioDispatcher) {
                var audioTrack: PcmAudioTrack? = null
                var failed = false
                try {
                    if (handle.stopped.get() || !isActive) return@launch
                    val mono = pcmDecoder(bytes, stagedFile) { handle.stopped.get() || !isActive }
                    if (handle.stopped.get() || !isActive) {
                        return@launch
                    }
                    if (mono == null || mono.isEmpty()) {
                        failed = true
                        return@launch
                    }

                    val minBufBytes = minBufferBytesProvider()
                        .coerceAtLeast(CHUNK_MONO_FRAMES * STEREO_FRAME_BYTES)
                    val bufferBytes = maxOf(minBufBytes, CHUNK_MONO_FRAMES * STEREO_FRAME_BYTES * 2)

                    val created = trackFactory(bufferBytes)
                    audioTrack = created

                    if (handle.stopped.get() || !isActive) {
                        return@launch
                    }
                    synchronized(handle.trackLock) {
                        if (handle.stopped.get() || !isActive) {
                            return@launch
                        }
                        handle.track.set(created)
                        val _ = created.setVolume(handle.volume.get())
                        created.play()
                    }

                    val maxFrames = maxDurationMs?.let { limitMs ->
                        ((limitMs.coerceAtLeast(0L) * BinauralHrtfMixer.SAMPLE_RATE_HZ.toLong()) / 1000L)
                            .coerceAtMost(Int.MAX_VALUE.toLong())
                            .toInt()
                    }
                    val totalFrames = if (maxFrames != null) minOf(mono.size, maxFrames) else mono.size

                    val stereoChunk = ShortArray(CHUNK_MONO_FRAMES * 2)
                    var offset = 0
                    while (offset < totalFrames && !handle.stopped.get() && isActive) {
                        val frames = minOf(CHUNK_MONO_FRAMES, totalFrames - offset)
                        for (i in 0 until frames) {
                            val sample = (mono[offset + i].coerceIn(-1f, 1f) * 32767f)
                                .toInt()
                                .coerceIn(-32767, 32767)
                                .toShort()
                            stereoChunk[i * 2] = sample
                            stereoChunk[i * 2 + 1] = sample
                        }
                        val written = created.write(stereoChunk, 0, frames * 2, AudioTrack.WRITE_BLOCKING)
                        if (written < 0) {
                            failed = true
                            break
                        }
                        offset += frames
                    }

                    if (!failed && !handle.stopped.get() && isActive) {
                        val bufferDrainMs = (bufferBytes.toLong() * 1000L) /
                            (BinauralHrtfMixer.SAMPLE_RATE_HZ.toLong() * STEREO_FRAME_BYTES)
                        delay((bufferDrainMs + 40L).coerceIn(40L, 500L))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (!handle.stopped.get() && isActive) {
                        failed = true
                    }
                } finally {
                    synchronized(bridgeLock) {
                        if (activeHandles[token] === handle) {
                            val _ = activeHandles.remove(token)
                        }
                    }
                    // Detach under trackLock so no concurrent stop()/setVolume() touches the track
                    // once the writer coroutine performs the sole release() after write() has returned.
                    val trackToRelease = synchronized(handle.trackLock) {
                        handle.track.getAndSet(null) ?: audioTrack
                    }
                    if (trackToRelease != null) {
                        val _ = runCatching { trackToRelease.pause() }
                        val _ = runCatching { trackToRelease.flush() }
                        val _ = runCatching { trackToRelease.stop() }
                        val _ = runCatching { trackToRelease.release() }
                    }
                    if (!handle.stopped.get()) {
                        if (failed) {
                            onFailed()
                        } else {
                            onCompleted()
                        }
                    }
                }
            }
            synchronized(bridgeLock) {
                if (activeHandles[token] === handle && !handle.stopped.get()) {
                    handle.job = job
                } else {
                    job.cancel()
                }
            }
            return true
        }

        override fun setVolume(
            token: Long,
            volume: Float,
        ) {
            val clamped = volume.coerceIn(0f, 1f)
            val handle = synchronized(bridgeLock) { activeHandles[token] } ?: return
            handle.volume.set(clamped)
            synchronized(handle.trackLock) {
                handle.track.get()?.let { track ->
                    val _ = runCatching { track.setVolume(clamped) }
                }
            }
        }

        override fun stop(token: Long) {
            val handle = synchronized(bridgeLock) { activeHandles.remove(token) } ?: return
            handle.stopped.set(true)
            handle.job?.cancel()
            // Signal stop and unblock WRITE_BLOCKING without calling release(); the IO writer
            // coroutine owns the sole AudioTrack.release() call in its finally block.
            synchronized(handle.trackLock) {
                val track = handle.track.get()
                if (track != null) {
                    val _ = runCatching { track.pause() }
                    val _ = runCatching { track.flush() }
                    val _ = runCatching { track.stop() }
                }
            }
        }

        private companion object {
            const val CHUNK_MONO_FRAMES: Int = 2048
            const val STEREO_FRAME_BYTES: Int = 4

            fun defaultMinBufferBytes(): Int = AudioTrack.getMinBufferSize(
                BinauralHrtfMixer.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            )

            internal fun createPlatformAudioTrack(
                bufferBytes: Int,
                audioUsage: Int = AudioAttributes.USAGE_MEDIA,
            ): PcmAudioTrack {
                val attrs = AudioAttributes.Builder()
                    .setUsage(audioUsage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val format = AudioFormat.Builder()
                    .setSampleRate(BinauralHrtfMixer.SAMPLE_RATE_HZ)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
                val created = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
                return RealPcmAudioTrack(created)
            }
        }
    }

    companion object {
        internal const val DEFAULT_COLD_START_REPLAY_WINDOW_MS: Long = 350L
    }
}
