package app.linkpoint.viewer.world

import android.content.Context
import android.media.MediaCodec
import android.media.MediaMuxer
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.scene.GopReplayRingBuffer
import app.linkpoint.core.scene.SyntheticPtsRetimer
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VideoRecordingPolicy
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Records HUD-free H.264 MP4 clips directly from Filament's 3D viewport via a dedicated
 * [SwapChain] created from [MediaCodec.createInputSurface] and muxed by [MediaMuxer].
 *
 * Filament calls ([start], [renderFrameIfDue], [stop], [destroy]) MUST run on the Filament
 * engine/UI thread. Encoder output draining, [MediaMuxer] writes, and final
 * [MediaStore.Video] publishing execute on a dedicated single-thread worker so the render
 * loop never stalls on disk I/O.
 */
class ViewportVideoRecorder constructor(
    context: Context,
    private val deviceTier: DeviceTier = DeviceTier.STANDARD,
    targetFps: Int = DeviceTierDefaults.forTier(deviceTier).videoMaxFps,
    internal val backend: VideoRecordingBackend,
    worker: ExecutorService? = null,
    internal val _state: MutableStateFlow<VideoRecordingSnapshot> = MutableStateFlow(
        VideoRecordingSnapshot(resolution = VideoResolution.defaultForTier(deviceTier)),
    ),
    private val maxDurationMs: Long = DeviceTierDefaults.forTier(deviceTier).videoMaxDurationMs,
    internal val maxTempFileBytes: Long = DeviceTierDefaults.forTier(deviceTier).videoMaxTempFileBytes,
    private val minFreeDiskBytes: Long = DeviceTierDefaults.forTier(deviceTier).videoMinFreeDiskMb.toLong() * BYTES_PER_MIB,
    private val freeDiskBytesProvider: (File) -> Long = { dir -> defaultAvailableDiskBytes(context.applicationContext, dir) },
    private val dispatchAutoStop: ((() -> Unit) -> Unit)? = null,
    private val audioTapProvider: VideoAudioPcmTapProvider? = null,
    internal val clockNanos: () -> Long = System::nanoTime,
) {
    constructor(
        context: Context,
        engine: Engine,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        targetFps: Int = DeviceTierDefaults.forTier(deviceTier).videoMaxFps,
        _state: MutableStateFlow<VideoRecordingSnapshot> = MutableStateFlow(
            VideoRecordingSnapshot(resolution = VideoResolution.defaultForTier(deviceTier)),
        ),
        audioTapProvider: VideoAudioPcmTapProvider? = null,
    ) : this(
        context = context,
        deviceTier = deviceTier,
        targetFps = targetFps,
        backend = AndroidVideoRecordingBackend(
            engine = engine,
            iFrameIntervalSeconds = I_FRAME_INTERVAL_SECONDS,
            swapChainFlushTimeoutNs = SWAP_CHAIN_FLUSH_TIMEOUT_NS,
        ),
        _state = _state,
        audioTapProvider = audioTapProvider,
    )

    internal data class PendingFaultCleanup(
        val resources: RecordingResources,
        val muxerStarted: Boolean,
    )

    internal val appContext: Context = context.applicationContext
    internal val stateMachine = VideoRecorderStateMachine()
    private val effectiveTargetFps: Int = minOf(
        targetFps.coerceAtLeast(1),
        DeviceTierDefaults.forTier(deviceTier).videoMaxFps,
    )
    internal val framePacer = VideoFramePacer(targetFps = effectiveTargetFps)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val workerDelegate: Lazy<ExecutorService> = if (worker != null) {
        lazyOf(worker)
    } else {
        lazy { defaultWorkerExecutor() }
    }
    private val worker: ExecutorService
        get() = workerDelegate.value
    private val replaySaveWorkerDelegate: Lazy<ExecutorService> = lazy { defaultReplaySaveExecutor() }
    private val replaySaveWorker: ExecutorService
        get() = replaySaveWorkerDelegate.value
    internal val savingReplay = AtomicBoolean(false)
    internal val resourceLock = Any()
    val state: StateFlow<VideoRecordingSnapshot> = _state.asStateFlow()

    @Volatile internal var activeSwapChain: VideoSwapChainHandle? = null

    @Volatile internal var activeResources: RecordingResources? = null

    internal val pendingFaultCleanups = ArrayList<PendingFaultCleanup>()
    internal val hasPendingFaultCleanup = AtomicBoolean(false)
    internal var swapChainDestroying: Boolean = false

    // A failed native video teardown invalidates subsequent native cleanup for this recorder.
    // Keep this latched even after activeSwapChain is cleared or the encoder reaches IDLE.
    private var swapChainTeardownFailed: Boolean = false

    @Volatile var activeResolution: VideoResolution = VideoResolution.defaultForTier(deviceTier)
        private set

    @Volatile var activeBitrateBps: Int = activeResolution.bitrateBps
        private set

    @Volatile var activeEncodedWidth: Int = activeResolution.width
        private set

    @Volatile var activeEncodedHeight: Int = activeResolution.height
        private set

    @Volatile var activeOrientationHintDegrees: Int = 0
        private set

    @Volatile internal var activeMetadata: SnapshotMetadata? = null

    @Volatile internal var drainFuture: Future<*>? = null

    internal val drainShouldStop = AtomicBoolean(false)
    internal val eosSeen = AtomicBoolean(false)
    internal val workerFaulted = AtomicBoolean(false)
    private val pendingAutoStopReason = AtomicReference<VideoStopReason?>(null)

    @Volatile internal var muxerStarted: Boolean = false

    @Volatile internal var videoTrackIndex: Int = -1

    @Volatile internal var audioTrackIndex: Int = -1

    @Volatile internal var lastUiElapsedUpdateNanos: Long = 0L

    @Volatile private var lastStorageCheckNanos: Long = 0L

    @Volatile var activeMaxDurationMs: Long = VideoRecordingPolicy.FULL_MAX_DURATION_MS
        private set

    @Volatile var activeLowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES
        private set

    @Volatile var activeReplayBufferMaxBytes: Long = VideoRecordingPolicy.FULL_REPLAY_BUFFER_BYTES
        private set

    @Volatile var activeReplayWindowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS
        private set

    @Volatile var activeCaptureMode: VideoCaptureMode = VideoCaptureMode.VIDEO
        private set

    @Volatile var activeTimelapseConfig: TimelapseConfig? = null
        private set

    @Volatile var activeMaxTempFileBytes: Long = maxTempFileBytes
        private set

    @Volatile private var activeOnTimelapseFrameEncoded: ((Int) -> Unit)? = null

    /** True when the active session is an interval time-lapse or sky hyperlapse. */
    val isTimelapseActive: Boolean
        get() = activeTimelapseConfig != null

    /** Elapsed recording duration in milliseconds at [nowNanos], or `0L` before the first frame. */
    fun currentElapsedMs(nowNanos: Long): Long = framePacer.elapsedMs(nowNanos)

    /** Encoded output duration in milliseconds based on captured frames and output fps. */
    fun currentEncodedOutputDurationMs(): Long = framePacer.encodedOutputDurationMs()

    /** Current temp file size in bytes (max of tracked written bytes and on-disk file length). */
    fun currentWrittenTempFileBytes(): Long {
        val res = activeResources ?: return 0L
        val fileLen = res.tempFile?.length() ?: 0L
        return maxOf(res.writtenBytes, fileLen)
    }

    /**
     * Query available free bytes in `cacheDir` at most once per [STORAGE_CHECK_INTERVAL_NANOS]
     * during active recording so per-frame checks avoid unnecessary `statvfs` syscalls.
     */
    fun sampleFreeStorageBytesIfDue(nowNanos: Long): Long? {
        if (lastStorageCheckNanos != 0L && (nowNanos - lastStorageCheckNanos) < STORAGE_CHECK_INTERVAL_NANOS) {
            return null
        }
        lastStorageCheckNanos = nowNanos
        return runCatching { freeDiskBytesProvider(appContext.cacheDir) }.getOrDefault(0L)
    }

    /**
     * Start recording at [resolution] (clamped to [deviceTier] policy ceilings and capped to the
     * tier frame rate). Must be called on the Filament engine thread. Returns `true` if recording
     * started, `false` if already busy, cache storage is below [minFreeStorageBytes], or encoder
     * setup failed.
     */
    fun start(
        resolution: VideoResolution,
        metadata: SnapshotMetadata? = null,
        bitrateBps: Int = resolution.bitrateBps,
        maxDurationMs: Long = this.maxDurationMs,
        minFreeStorageBytes: Long = minFreeDiskBytes,
        lowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES,
        audioMode: VideoAudioMode = VideoAudioMode.MUTE,
        allowRotationFallback: Boolean = true,
        captureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
        timelapseConfig: TimelapseConfig? = null,
        maxTempFileBytesOverride: Long? = null,
        onTimelapseFrameEncoded: ((Int) -> Unit)? = null,
    ): Boolean {
        val isTimelapse = timelapseConfig != null
        val effectiveCaptureMode = if (isTimelapse && captureMode == VideoCaptureMode.VIDEO) {
            VideoCaptureMode.TIMELAPSE
        } else if (!isTimelapse) {
            VideoCaptureMode.VIDEO
        } else {
            captureMode
        }
        val effectiveMaxDurationMs = if (isTimelapse) {
            // In time-lapse mode, maxDurationMs caps *encoded output* duration, not wall-clock time.
            maxDurationMs.coerceAtLeast(0L)
        } else {
            when {
                this.maxDurationMs > 0L && maxDurationMs > 0L -> minOf(this.maxDurationMs, maxDurationMs)
                maxDurationMs > 0L -> maxDurationMs
                else -> this.maxDurationMs
            }
        }
        val effectiveAudioMode = if (isTimelapse) VideoAudioMode.MUTE else audioMode
        val effectiveMaxTempBytes = maxTempFileBytesOverride ?: this.maxTempFileBytes
        val effectiveMinFreeBytes = maxOf(minFreeDiskBytes, minFreeStorageBytes)
        var cacheDir: File? = null
        return launchEncoderSession(
            resolution = resolution,
            bitrateBps = bitrateBps,
            metadata = metadata,
            maxDurationMs = effectiveMaxDurationMs,
            lowStorageStopFloorBytes = lowStorageStopFloorBytes,
            audioMode = effectiveAudioMode,
            allowRotationFallback = allowRotationFallback,
            beginTransition = stateMachine::beginStart,
            completeTransition = stateMachine::markStarted,
            activeState = VideoRecordingState.RECORDING,
            useDiskMuxer = true,
            candidateLogPrefix = "Video start candidate",
            noCandidateMessage = { resolved -> "No supported AVC encoder candidate for ${resolved.key}" },
            aacUnavailableLogMessage = "World audio requested but AAC encoder unavailable; recording video-only clip",
            fallbackErrorKey = WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_INIT_FAILED,
            timelapseConfig = timelapseConfig,
            maxTempFileBytesOverride = effectiveMaxTempBytes,
            onResetModeFields = {
                activeCaptureMode = effectiveCaptureMode
                activeTimelapseConfig = timelapseConfig
                activeMaxTempFileBytes = effectiveMaxTempBytes
                activeOnTimelapseFrameEncoded = onTimelapseFrameEncoded
                if (timelapseConfig != null) {
                    framePacer.configureInterval(
                        intervalNanos = timelapseConfig.intervalNanos,
                        outputFps = timelapseConfig.outputFps,
                    )
                } else {
                    framePacer.resetToRealtime()
                }
            },
            transformSnapshot = { snapshot ->
                snapshot.copy(
                    captureMode = effectiveCaptureMode,
                    timelapseIntervalMs = timelapseConfig?.intervalMs ?: 0L,
                    timelapseOutputFps = timelapseConfig?.outputFps ?: effectiveTargetFps,
                    timelapseTargetFrames = timelapseConfig?.targetFrameCount ?: 0,
                )
            },
            preflightCheck = {
                val resolvedCacheDir = appContext.cacheDir
                cacheDir = resolvedCacheDir
                val availableBytes = runCatching { freeDiskBytesProvider(resolvedCacheDir) }.getOrDefault(0L)
                if (effectiveMinFreeBytes > 0L && availableBytes < effectiveMinFreeBytes) {
                    val requiredMb = ((effectiveMinFreeBytes + BYTES_PER_MIB - 1L) / BYTES_PER_MIB).coerceAtLeast(1L)
                    val message = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_RECORD, requiredMb)
                    stateMachine.markFailed(message, VideoStopReason.LOW_STORAGE)
                    _state.update { cur ->
                        cur.copy(
                            state = VideoRecordingState.ERROR,
                            lastStopReason = VideoStopReason.LOW_STORAGE,
                            errorMessage = message,
                        )
                    }
                    false
                } else {
                    true
                }
            },
            createSession = { candidate, includeAudio ->
                backend.createSession(
                    candidate = candidate,
                    cacheDir = cacheDir ?: appContext.cacheDir,
                    includeAudio = includeAudio,
                )
            },
        )
    }

    /**
     * Arm the in-memory GOP Instant Replay buffer without creating any temp file or writing to disk.
     * Must be called on the Filament engine thread.
     */
    fun armReplayBuffer(
        resolution: VideoResolution,
        bitrateBps: Int = resolution.bitrateBps,
        windowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
        maxBufferBytes: Long = VideoRecordingPolicy.FULL_REPLAY_BUFFER_BYTES,
        lowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES,
        audioMode: VideoAudioMode = VideoAudioMode.WORLD_AUDIO,
        allowRotationFallback: Boolean = true,
    ): Boolean {
        val effectiveWindowSeconds = windowSeconds.coerceIn(
            VideoRecordingPolicy.MIN_REPLAY_WINDOW_SECONDS,
            VideoRecordingPolicy.MAX_REPLAY_WINDOW_SECONDS,
        )
        val effectiveMaxBufferBytes = maxBufferBytes.coerceIn(1L, VideoRecordingPolicy.FULL_REPLAY_BUFFER_BYTES)
        return launchEncoderSession(
            resolution = resolution,
            bitrateBps = bitrateBps,
            metadata = null,
            maxDurationMs = 0L,
            lowStorageStopFloorBytes = lowStorageStopFloorBytes,
            audioMode = audioMode,
            allowRotationFallback = allowRotationFallback,
            beginTransition = stateMachine::beginArmReplay,
            completeTransition = stateMachine::markReplayArmed,
            activeState = VideoRecordingState.ARMED_REPLAY,
            useDiskMuxer = false,
            candidateLogPrefix = "Replay encoder candidate",
            noCandidateMessage = { resolved -> "No supported AVC replay encoder candidate for ${resolved.key}" },
            aacUnavailableLogMessage = "World audio requested for replay but AAC encoder unavailable; buffering video-only",
            fallbackErrorKey = WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_ENCODER_INIT_FAILED,
            onResetModeFields = {
                activeCaptureMode = VideoCaptureMode.VIDEO
                activeTimelapseConfig = null
                activeMaxTempFileBytes = this.maxTempFileBytes
                activeOnTimelapseFrameEncoded = null
                framePacer.resetToRealtime()
                activeReplayBufferMaxBytes = effectiveMaxBufferBytes
                activeReplayWindowSeconds = effectiveWindowSeconds
            },
            transformSnapshot = { snapshot ->
                snapshot.copy(
                    captureMode = VideoCaptureMode.VIDEO,
                    timelapseIntervalMs = 0L,
                    timelapseOutputFps = effectiveTargetFps,
                    timelapseTargetFrames = 0,
                    replayWindowSeconds = effectiveWindowSeconds,
                    replayBufferedMs = 0L,
                    replayBufferedBytes = 0L,
                )
            },
            createSession = { candidate, includeAudio ->
                backend.createReplaySession(
                    candidate = candidate,
                    includeAudio = includeAudio,
                )
            },
            createReplayBuffer = {
                GopReplayRingBuffer(
                    windowSeconds = effectiveWindowSeconds,
                    maxBytes = effectiveMaxBufferBytes,
                )
            },
        )
    }

    private fun launchEncoderSession(
        resolution: VideoResolution,
        bitrateBps: Int,
        metadata: SnapshotMetadata?,
        maxDurationMs: Long,
        lowStorageStopFloorBytes: Long,
        audioMode: VideoAudioMode,
        allowRotationFallback: Boolean,
        beginTransition: () -> Boolean,
        completeTransition: () -> Boolean,
        activeState: VideoRecordingState,
        useDiskMuxer: Boolean,
        candidateLogPrefix: String,
        noCandidateMessage: (VideoResolution) -> String,
        aacUnavailableLogMessage: String,
        fallbackErrorKey: WorldStringKey,
        timelapseConfig: TimelapseConfig? = null,
        maxTempFileBytesOverride: Long? = null,
        onResetModeFields: () -> Unit = {},
        transformSnapshot: (VideoRecordingSnapshot) -> VideoRecordingSnapshot = { it },
        preflightCheck: () -> Boolean = { true },
        createSession: (VideoEncoderCandidate, Boolean) -> VideoEncoderSession,
        createReplayBuffer: () -> GopReplayRingBuffer? = { null },
    ): Boolean {
        if (!beginTransition()) return false
        val priorSwapChainDestroyed = destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        drainPendingFaultResources(runSynchronously = true, releaseSurface = priorSwapChainDestroyed)
        if (!priorSwapChainDestroyed) {
            val message = WorldHostBridge.getString(appContext, fallbackErrorKey)
            stateMachine.markFailed(message, VideoStopReason.ENCODER_ERROR)
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = VideoStopReason.ENCODER_ERROR,
                    errorMessage = message,
                )
            }
            return false
        }
        val effectiveResolution = VideoResolution.clampForTier(resolution, deviceTier)
        val effectiveBitrateBps = bitrateBps.coerceIn(MIN_BITRATE_BPS, effectiveResolution.bitrateBps)
        val effectiveFps = if (timelapseConfig != null) {
            minOf(timelapseConfig.outputFps, effectiveResolution.maxFps).coerceAtLeast(1)
        } else {
            minOf(framePacer.targetFps, effectiveResolution.maxFps)
        }
        val requestAudio = audioMode == VideoAudioMode.WORLD_AUDIO && timelapseConfig == null
        framePacer.reset()
        activeResolution = effectiveResolution
        activeBitrateBps = effectiveBitrateBps
        activeEncodedWidth = effectiveResolution.width
        activeEncodedHeight = effectiveResolution.height
        activeOrientationHintDegrees = 0
        activeMetadata = metadata
        activeMaxDurationMs = maxDurationMs.coerceAtLeast(0L)
        activeLowStorageStopFloorBytes = lowStorageStopFloorBytes.coerceAtLeast(0L)
        onResetModeFields()
        lastUiElapsedUpdateNanos = 0L
        lastStorageCheckNanos = 0L
        muxerStarted = false
        videoTrackIndex = -1
        audioTrackIndex = -1
        drainShouldStop.set(false)
        eosSeen.set(false)
        workerFaulted.set(false)
        pendingAutoStopReason.set(null)
        _state.update { cur ->
            transformSnapshot(
                cur.copy(
                    state = VideoRecordingState.STARTING,
                    resolution = effectiveResolution,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    lastStopReason = null,
                    lastBlockReason = null,
                    errorMessage = null,
                    orientationHintDegrees = 0,
                    encodedWidth = effectiveResolution.width,
                    encodedHeight = effectiveResolution.height,
                ),
            )
        }

        if (!preflightCheck()) return false

        var session: VideoEncoderSession? = null
        var resources: RecordingResources? = null
        var openedAudioTap: VideoAudioPcmTap? = null
        try {
            val candidates = backend.buildEncoderCandidates(
                resolution = effectiveResolution,
                targetFps = effectiveFps,
                bitrateBps = effectiveBitrateBps,
                allowRotationFallback = allowRotationFallback,
            ).ifEmpty {
                listOf(
                    VideoEncoderCandidate(
                        resolution = effectiveResolution,
                        encodedWidth = effectiveResolution.width,
                        encodedHeight = effectiveResolution.height,
                        orientationHintDegrees = 0,
                        targetFps = effectiveFps,
                        bitrateBps = effectiveBitrateBps,
                    ),
                )
            }
            var chosenCandidate = candidates.first()
            var lastConfigureError: Exception? = null
            for ((index, candidate) in candidates.withIndex()) {
                try {
                    session = createSession(candidate, requestAudio)
                    chosenCandidate = candidate
                    break
                } catch (e: MediaCodec.CodecException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "$candidateLogPrefix ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with CodecException; trying fallback: ${e.message}",
                    )
                } catch (e: IllegalArgumentException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "$candidateLogPrefix ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with IllegalArgumentException; trying fallback: ${e.message}",
                    )
                }
            }
            val createdSession = session
                ?: throw (lastConfigureError ?: IllegalStateException(noCandidateMessage(effectiveResolution)))

            val negotiatedResolution = createdSession.negotiatedResolution ?: chosenCandidate.resolution
            val negotiatedEncodedWidth = createdSession.encodedWidth.takeIf { it > 0 } ?: chosenCandidate.encodedWidth
            val negotiatedEncodedHeight = createdSession.encodedHeight.takeIf { it > 0 } ?: chosenCandidate.encodedHeight
            val negotiatedOrientationHint = normalizeOrientationHintDegrees(
                if (createdSession.negotiatedResolution != null ||
                    createdSession.encodedWidth > 0 ||
                    createdSession.orientationHintDegrees != 0
                ) {
                    createdSession.orientationHintDegrees
                } else {
                    chosenCandidate.orientationHintDegrees
                },
            )
            val negotiatedBitrateBps = createdSession.bitrateBps.takeIf { it > 0 } ?: chosenCandidate.bitrateBps
            activeResolution = negotiatedResolution
            activeBitrateBps = negotiatedBitrateBps
            activeEncodedWidth = negotiatedEncodedWidth
            activeEncodedHeight = negotiatedEncodedHeight
            activeOrientationHintDegrees = negotiatedOrientationHint

            if (useDiskMuxer) {
                createdSession.tempFile?.let { registerActiveTempFile(it) }
            }
            val activeAudioCodec = createdSession.audioCodec
            if (requestAudio && activeAudioCodec == null) {
                val _ = Log.w(TAG, aacUnavailableLogMessage)
            }
            if (activeAudioCodec != null) {
                openedAudioTap = runCatching { audioTapProvider?.openTap() }
                    .onFailure { err ->
                        val _ = Log.w(TAG, "Failed to open world audio PCM tap; pacing silence: ${err.message}")
                    }
                    .getOrNull()
            }
            val clockOriginNanos = clockNanos()
            val ringBuffer = createReplayBuffer()
            val syntheticPtsRetimer = timelapseConfig?.let { SyntheticPtsRetimer(outputFps = effectiveFps) }
            resources = RecordingResources(
                codec = createdSession.codec,
                surface = createdSession.surface,
                muxer = if (useDiskMuxer) createdSession.muxer else null,
                tempFile = if (useDiskMuxer) createdSession.tempFile else null,
                audioCodec = activeAudioCodec,
                audioTap = openedAudioTap,
                clockOriginNanos = clockOriginNanos,
                replayBuffer = ringBuffer,
                encodedWidth = negotiatedEncodedWidth,
                encodedHeight = negotiatedEncodedHeight,
                orientationHintDegrees = negotiatedOrientationHint,
                syntheticPtsRetimer = syntheticPtsRetimer,
                maxTempFileBytesOverride = maxTempFileBytesOverride,
            )

            synchronized(resourceLock) {
                activeSwapChain = createdSession.swapChain
                activeResources = resources
            }

            if (!completeTransition()) {
                throw IllegalStateException("Recorder state machine rejected transition to $activeState")
            }

            _state.update { cur ->
                transformSnapshot(
                    cur.copy(
                        state = activeState,
                        resolution = negotiatedResolution,
                        elapsedMs = 0L,
                        encodedFrames = 0,
                        errorMessage = null,
                        orientationHintDegrees = negotiatedOrientationHint,
                        encodedWidth = negotiatedEncodedWidth,
                        encodedHeight = negotiatedEncodedHeight,
                    ),
                )
            }

            val capturedResources = resources
            drainFuture = worker.submit {
                drainEncoderLoop(capturedResources)
            }
            return true
        } catch (e: Exception) {
            val swapChainDestroyed = destroyActiveSwapChainOnFilamentThread(flushAfter = true)
            if (resources != null) {
                resources.releaseMediaOnce(
                    isMuxerStarted = { useDiskMuxer && muxerStarted },
                    onMuxerStateReset = ::resetMuxerTrackState,
                    releaseSurface = swapChainDestroyed,
                )
                resources.deleteTempFileOnce()
            } else {
                openedAudioTap?.let { tap -> val _ = runCatching { tap.close() } }
                if (session != null) {
                    val sessionSwapChainDestroyed = runCatching {
                        session.swapChain.destroy(flushAfter = true)
                    }.getOrDefault(false)
                    if (!sessionSwapChainDestroyed) {
                        synchronized(resourceLock) { swapChainTeardownFailed = true }
                    }
                    val _ = runCatching { session.codec.stop() }
                    val _ = runCatching { session.codec.release() }
                    session.audioCodec?.let { ac ->
                        val _ = runCatching { ac.stop() }
                        val _ = runCatching { ac.release() }
                    }
                    if (sessionSwapChainDestroyed) {
                        val _ = runCatching { session.surface.release() }
                    }
                    session.muxer?.let { m -> val _ = runCatching { m.release() } }
                    session.tempFile?.let { f ->
                        unregisterActiveTempFile(f)
                        val _ = runCatching { f.delete() }
                    }
                }
            }
            clearActiveWorkerHandles()
            val message = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, fallbackErrorKey)
            stateMachine.markFailed(message, VideoStopReason.ENCODER_ERROR)
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ERROR,
                    lastStopReason = VideoStopReason.ENCODER_ERROR,
                    errorMessage = message,
                )
            }
            return false
        }
    }

    /** Disarm the armed replay buffer cleanly without writing any clip to disk. */
    fun disarmReplayBuffer(reason: VideoStopReason = VideoStopReason.USER_STOPPED) {
        if (stateMachine.state == VideoRecordingState.ARMED_REPLAY || stateMachine.state == VideoRecordingState.STARTING) {
            stop(reason)
        }
    }

    /**
     * Snapshot the live in-memory GOP ring buffer from its oldest retained keyframe, rebase video
     * and audio PTS to zero, and asynchronously mux + save to `Movies/Linkpoint` without stopping
     * the live armed encoder.
     */
    fun saveReplayClip(
        metadata: SnapshotMetadata? = null,
        minFreeStorageBytes: Long = minFreeDiskBytes,
    ): Boolean {
        if (stateMachine.state != VideoRecordingState.ARMED_REPLAY) return false
        val resources = synchronized(resourceLock) { activeResources } ?: return false
        val ringBuffer = resources.replayBuffer ?: return false
        val videoFormat = resources.videoOutputFormat ?: return false
        val audioFormat = resources.audioOutputFormat
        val snapshot = ringBuffer.snapshotRebased()
        if (snapshot.isEmpty) return false

        val cacheDir = appContext.cacheDir
        val availableBytes = runCatching { freeDiskBytesProvider(cacheDir) }.getOrDefault(0L)
        val effectiveMinFreeBytes = maxOf(minFreeDiskBytes, minFreeStorageBytes)
        if (effectiveMinFreeBytes > 0L && availableBytes < effectiveMinFreeBytes) {
            val requiredMb = ((effectiveMinFreeBytes + BYTES_PER_MIB - 1L) / BYTES_PER_MIB).coerceAtLeast(1L)
            _state.update { cur ->
                cur.copy(
                    lastBlockReason = VideoPolicyBlockReason.INSUFFICIENT_STORAGE,
                    errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_STORAGE_SAVE_REPLAY, requiredMb),
                )
            }
            return false
        }

        if (!savingReplay.compareAndSet(false, true)) return false
        val resolution = activeResolution
        val orientationHintDegrees = resources.orientationHintDegrees
        val displayWidth = resources.displayWidthFor(resolution)
        val displayHeight = resources.displayHeightFor(resolution)
        _state.update { cur -> cur.copy(isSavingReplay = true, errorMessage = null) }

        val submitResult = runCatching {
            replaySaveWorker.submit {
                flushReplaySnapshotOnWorker(
                    snapshot = snapshot,
                    videoFormat = videoFormat,
                    audioFormat = audioFormat,
                    metadata = metadata,
                    resolution = resolution,
                    orientationHintDegrees = orientationHintDegrees,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                )
            }
        }
        if (submitResult.isFailure) {
            savingReplay.set(false)
            _state.update { cur ->
                cur.copy(
                    isSavingReplay = false,
                    errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_SAVE_WORKER_UNAVAILABLE),
                )
            }
            return false
        }
        return true
    }

    /**
     * Extract the trailing [trailingDurationMs] (clamped to 1–3 seconds, default 3 seconds) from
     * the live [GopReplayRingBuffer] into an in-memory MP4 byte array without stopping the armed
     * encoder or disturbing [saveReplayClip]. Returns `null` when replay is not armed, no keyframe
     * has been buffered yet, or muxing fails.
     *
     * Must be called off the main thread (performs synchronous temp-file muxing and immediate cleanup).
     */
    fun extractTrailingReplayMp4(
        trailingDurationMs: Long = DEFAULT_MOTION_PHOTO_DURATION_MS,
    ): ReplayMicroVideoClip? = extractTrailingReplayMp4Internal(trailingDurationMs)

    internal fun requestAutoStopFromWorker(reason: VideoStopReason) {
        if (!pendingAutoStopReason.compareAndSet(null, reason)) return
        val stopAction = {
            if (stateMachine.state == VideoRecordingState.RECORDING ||
                stateMachine.state == VideoRecordingState.ARMED_REPLAY ||
                stateMachine.state == VideoRecordingState.STARTING
            ) {
                stop(reason)
            }
        }
        val dispatcher = dispatchAutoStop
        if (dispatcher != null) {
            dispatcher(stopAction)
        } else {
            val _ = mainHandler.post(stopAction)
        }
    }

    internal fun requestFaultCleanupFromWorker() {
        val cleanupAction = {
            cleanupPendingFaultOnFilamentThread()
        }
        val dispatcher = dispatchAutoStop
        if (dispatcher != null) {
            dispatcher(cleanupAction)
        } else {
            val _ = mainHandler.post(cleanupAction)
        }
    }

    /**
     * Detaches any lingering encoder [SwapChain] on the Filament engine thread after a background
     * encoder or muxer fault and then releases the pending [RecordingResources] and temp file.
     *
     * Must be called on the Filament engine thread. Safe to call on every frame while in
     * [VideoRecordingState.ERROR] (fast no-op once cleanup has drained).
     */
    fun cleanupPendingFaultOnFilamentThread() {
        if (activeSwapChain == null && !hasPendingFaultCleanup.get()) return
        val curState = stateMachine.state
        if (curState != VideoRecordingState.ERROR && curState != VideoRecordingState.IDLE) return
        val swapChainDestroyed = destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        drainPendingFaultResources(runSynchronously = false, releaseSurface = swapChainDestroyed)
    }

    /**
     * Render a second HUD-free Filament frame into the encoder [SwapChain] if recording is active
     * and the frame pacer allows a new frame at [frameTimeNanos].
     *
     * Automatically triggers a clean stop when [maxDurationMs] or [maxTempFileBytes] is reached so
     * the partial clip is finalized and saved to `Movies/Linkpoint`.
     */
    fun renderFrameIfDue(
        renderer: Renderer?,
        view: View?,
        camera: Camera?,
        fovDegrees: Float,
        displayWidth: Int,
        displayHeight: Int,
        displayAspect: Double,
        near: Float,
        far: Float,
        frameTimeNanos: Long,
        customProjectionMatrix: DoubleArray? = null,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)? = null,
        onRestoreDisplayAspect: (() -> Unit)? = null,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)? = null,
    ): Boolean {
        val curState = stateMachine.state
        if (curState == VideoRecordingState.ERROR) {
            cleanupPendingFaultOnFilamentThread()
            return false
        }
        if (curState != VideoRecordingState.RECORDING && curState != VideoRecordingState.ARMED_REPLAY) return false
        pendingAutoStopReason.getAndSet(null)?.let { pendingReason ->
            stop(pendingReason)
            return false
        }
        val isManualRecording = curState == VideoRecordingState.RECORDING
        val timelapseCfg = activeTimelapseConfig
        if (isManualRecording && activeMaxDurationMs > 0L && framePacer.encodedFrameCount > 0) {
            val checkedDurationMs = if (timelapseCfg != null) {
                framePacer.encodedOutputDurationMs()
            } else {
                framePacer.elapsedMs(frameTimeNanos)
            }
            if (checkedDurationMs >= activeMaxDurationMs) {
                stop(VideoStopReason.MAX_DURATION_REACHED)
                return false
            }
        }
        if (isManualRecording && timelapseCfg != null && timelapseCfg.targetFrameCount > 0 && framePacer.encodedFrameCount >= timelapseCfg.targetFrameCount) {
            stop(VideoStopReason.USER_STOPPED)
            return false
        }
        val sc = activeSwapChain ?: return false
        if (!framePacer.shouldEncodeFrame(frameTimeNanos)) {
            maybeUpdateUiElapsed(frameTimeNanos)
            return false
        }
        val encodedWidth = activeEncodedWidth
        val encodedHeight = activeEncodedHeight
        val orientationHintDegrees = activeOrientationHintDegrees
        val resolution = activeResolution
        val rendered = if (orientationHintDegrees == 0 &&
            encodedWidth == resolution.width &&
            encodedHeight == resolution.height
        ) {
            sc.renderFrame(
                renderer = renderer,
                view = view,
                camera = camera,
                fovDegrees = fovDegrees,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                displayAspect = displayAspect,
                near = near,
                far = far,
                frameTimeNanos = frameTimeNanos,
                resolution = resolution,
                customProjectionMatrix = customProjectionMatrix,
                onPrepareVideoAspect = onPrepareVideoAspect,
                onRestoreDisplayAspect = onRestoreDisplayAspect,
                onRenderBackgroundPass = onRenderBackgroundPass,
            )
        } else {
            sc.renderFrame(
                renderer = renderer,
                view = view,
                camera = camera,
                fovDegrees = fovDegrees,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
                displayAspect = displayAspect,
                near = near,
                far = far,
                frameTimeNanos = frameTimeNanos,
                resolution = resolution,
                encodedWidth = encodedWidth,
                encodedHeight = encodedHeight,
                orientationHintDegrees = orientationHintDegrees,
                customProjectionMatrix = customProjectionMatrix,
                onPrepareVideoAspect = onPrepareVideoAspect,
                onRestoreDisplayAspect = onRestoreDisplayAspect,
                onRenderBackgroundPass = onRenderBackgroundPass,
            )
        }
        if (rendered) {
            handleEncodedFrameAccounting(frameTimeNanos, isManualRecording)
        }
        return rendered
    }

    private fun handleEncodedFrameAccounting(
        frameTimeNanos: Long,
        isManualRecording: Boolean,
    ) {
        val timelapseCfg = activeTimelapseConfig
        framePacer.recordEncodedFrame(frameTimeNanos)
        maybeUpdateUiElapsed(frameTimeNanos, force = true)
        val encodedCount = framePacer.encodedFrameCount
        if (timelapseCfg != null) {
            activeOnTimelapseFrameEncoded?.invoke(encodedCount)
            if (isManualRecording && timelapseCfg.targetFrameCount > 0 && encodedCount >= timelapseCfg.targetFrameCount) {
                stop(VideoStopReason.USER_STOPPED)
                return
            }
            if (isManualRecording && activeMaxDurationMs > 0L && framePacer.encodedOutputDurationMs() >= activeMaxDurationMs) {
                stop(VideoStopReason.MAX_DURATION_REACHED)
            }
        } else if (isManualRecording && activeMaxDurationMs > 0L && framePacer.elapsedMs(frameTimeNanos) >= activeMaxDurationMs) {
            stop(VideoStopReason.MAX_DURATION_REACHED)
        }
    }

    /**
     * Stop the active recording with [reason]. Must be called on the Filament engine thread.
     * Immediately detaches/destroys the encoder [SwapChain] on the engine thread and asynchronously
     * finalizes + saves the MP4 into `Movies/Linkpoint` on the background encoder worker.
     */
    fun stop(reason: VideoStopReason = VideoStopReason.USER_STOPPED) {
        val _ = stopInternal(reason = reason, abandonSwapChain = false)
    }

    private fun stopInternal(
        reason: VideoStopReason,
        abandonSwapChain: Boolean,
    ): Boolean {
        if (!stateMachine.beginStop(reason)) {
            if (stateMachine.state == VideoRecordingState.ERROR || stateMachine.state == VideoRecordingState.IDLE) {
                val releaseSurface = if (abandonSwapChain) {
                    abandonActiveSwapChainOnFilamentThread()
                    false
                } else {
                    destroyActiveSwapChainOnFilamentThread(flushAfter = true)
                }
                drainPendingFaultResources(runSynchronously = false, releaseSurface = releaseSurface)
                return releaseSurface
            } else if (abandonSwapChain) {
                abandonActiveSwapChainOnFilamentThread()
                return false
            }
            return synchronized(resourceLock) { !swapChainTeardownFailed && !swapChainDestroying }
        }
        pendingAutoStopReason.set(null)

        val releaseSurface = if (abandonSwapChain) {
            abandonActiveSwapChainOnFilamentThread()
            false
        } else {
            destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        }

        val resources: RecordingResources?
        val metadata: SnapshotMetadata?
        val resolution: VideoResolution
        val previousDrain: Future<*>?
        synchronized(resourceLock) {
            resources = activeResources
            metadata = activeMetadata
            resolution = activeResolution
            previousDrain = drainFuture
            activeResources = null
            activeMetadata = null
            drainFuture = null
        }

        val durationMs = if (isTimelapseActive) {
            framePacer.encodedOutputDurationMs()
        } else {
            framePacer.recordedDurationMs()
        }
        val encodedFrames = framePacer.encodedFrameCount
        activeOnTimelapseFrameEncoded = null
        activeTimelapseConfig = null
        activeCaptureMode = VideoCaptureMode.VIDEO
        framePacer.resetToRealtime()

        _state.update { cur ->
            cur.copy(
                state = VideoRecordingState.STOPPING,
                elapsedMs = durationMs,
                encodedFrames = encodedFrames,
                lastStopReason = reason,
            )
        }

        resources?.signalEndOfInputStreamIfActive()
        drainShouldStop.set(true)

        val submitResult = runCatching {
            worker.submit {
                try {
                    finalizeRecordingOnWorker(
                        previousDrain = previousDrain,
                        resources = resources,
                        metadata = metadata,
                        resolution = resolution,
                        durationMs = durationMs,
                        encodedFrames = encodedFrames,
                        reason = reason,
                        releaseSurface = releaseSurface,
                    )
                } catch (t: Throwable) {
                    // Never strand the recorder in STOPPING: a finalize failure
                    // (including Errors) must surface as ERROR so callers can retry.
                    val message = t.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_FINALIZE_FAILED)
                    val _ = runCatching {
                        stateMachine.markFailed(message, VideoStopReason.ENCODER_ERROR)
                    }
                    _state.update { cur ->
                        cur.copy(
                            state = VideoRecordingState.ERROR,
                            elapsedMs = 0L,
                            encodedFrames = 0,
                            lastStopReason = VideoStopReason.ENCODER_ERROR,
                            errorMessage = message,
                        )
                    }
                }
            }
        }
        if (submitResult.isFailure) {
            resources?.releaseMediaOnce(
                isMuxerStarted = { muxerStarted },
                onMuxerStateReset = ::resetMuxerTrackState,
                releaseSurface = releaseSurface,
            )
            resources?.deleteTempFileOnce()
            val message = submitResult.exceptionOrNull()?.message?.takeIf { it.isNotBlank() }
                ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_WORKER_UNAVAILABLE)
            stateMachine.markFailed(message, VideoStopReason.ENCODER_ERROR)
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ERROR,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    lastStopReason = VideoStopReason.ENCODER_ERROR,
                    errorMessage = message,
                )
            }
        }
        return releaseSurface
    }

    /**
     * Tear down any active recording and shut down the encoder worker. Call from
     * `WorldRenderer.destroy()` on the Filament engine thread.
     *
     * When [abandonSwapChain] is `true` (used when Filament's backend has already timed out on
     * `flushAndWait`), clears [activeSwapChain] without invoking native SwapChain destruction or
     * `Surface.release()` while still shutting down background encoder workers.
     *
     * @return `true` if any active video [SwapChain] flushed and destroyed cleanly (or none was
     * active), or `false` if [abandonSwapChain] was `true` or a Filament flush timed out during
     * teardown.
     */
    fun destroy(abandonSwapChain: Boolean = false): Boolean {
        val stopFlushed = stopInternal(reason = VideoStopReason.RENDERER_DESTROYED, abandonSwapChain = abandonSwapChain)
        val fallbackFlushed = if (abandonSwapChain || !stopFlushed) {
            abandonActiveSwapChainOnFilamentThread()
            false
        } else {
            destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        }
        val releaseSurface = stopFlushed && fallbackFlushed
        drainPendingFaultResources(runSynchronously = false, releaseSurface = releaseSurface)
        if (workerDelegate.isInitialized()) {
            worker.shutdown()
            val _ = runCatching { worker.awaitTermination(DESTROY_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            if (!worker.isTerminated) {
                val _ = runCatching { worker.shutdownNow() }
            }
        }
        drainPendingFaultResources(runSynchronously = true, releaseSurface = releaseSurface)
        if (replaySaveWorkerDelegate.isInitialized()) {
            replaySaveWorker.shutdown()
            val _ = runCatching { replaySaveWorker.awaitTermination(DESTROY_WAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            if (!replaySaveWorker.isTerminated) {
                val _ = runCatching { replaySaveWorker.shutdownNow() }
            }
        }
        return releaseSurface
    }

    fun recordEncodedFrameForTest(frameTimeNanos: Long) {
        framePacer.recordEncodedFrame(frameTimeNanos)
    }

    internal fun simulateEncodedFrameForTest(frameTimeNanos: Long): Boolean {
        val curState = stateMachine.state
        if (curState != VideoRecordingState.RECORDING && curState != VideoRecordingState.ARMED_REPLAY) return false
        val isManualRecording = curState == VideoRecordingState.RECORDING
        val timelapseCfg = activeTimelapseConfig
        if (isManualRecording && activeMaxDurationMs > 0L && framePacer.encodedFrameCount > 0) {
            val checkedDurationMs = if (timelapseCfg != null) {
                framePacer.encodedOutputDurationMs()
            } else {
                framePacer.elapsedMs(frameTimeNanos)
            }
            if (checkedDurationMs >= activeMaxDurationMs) {
                stop(VideoStopReason.MAX_DURATION_REACHED)
                return false
            }
        }
        if (isManualRecording && timelapseCfg != null && timelapseCfg.targetFrameCount > 0 && framePacer.encodedFrameCount >= timelapseCfg.targetFrameCount) {
            stop(VideoStopReason.USER_STOPPED)
            return false
        }
        if (!framePacer.shouldEncodeFrame(frameTimeNanos)) {
            maybeUpdateUiElapsed(frameTimeNanos)
            return false
        }
        handleEncodedFrameAccounting(frameTimeNanos, isManualRecording)
        return true
    }

    private fun abandonActiveSwapChainOnFilamentThread() {
        synchronized(resourceLock) {
            swapChainTeardownFailed = true
            activeSwapChain = null
            activeResources?.allowSurfaceRelease = false
            for (item in pendingFaultCleanups) {
                item.resources.allowSurfaceRelease = false
            }
        }
    }

    private fun destroyActiveSwapChainOnFilamentThread(flushAfter: Boolean): Boolean {
        val sc = synchronized(resourceLock) {
            if (swapChainTeardownFailed || swapChainDestroying) return false
            val current = activeSwapChain ?: return true
            activeSwapChain = null
            swapChainDestroying = true
            current
        }
        var destroyed = false
        try {
            destroyed = runCatching { sc.destroy(flushAfter = flushAfter) }.getOrDefault(false)
            return destroyed
        } finally {
            synchronized(resourceLock) {
                if (!destroyed) {
                    swapChainTeardownFailed = true
                    activeResources?.allowSurfaceRelease = false
                    for (item in pendingFaultCleanups) {
                        item.resources.allowSurfaceRelease = false
                    }
                }
                swapChainDestroying = false
            }
        }
    }

    private fun drainPendingFaultResources(
        runSynchronously: Boolean,
        releaseSurface: Boolean = true,
    ) {
        val pending = synchronized(resourceLock) {
            if (pendingFaultCleanups.isEmpty()) {
                hasPendingFaultCleanup.set(false)
                return
            }
            val copy = ArrayList(pendingFaultCleanups)
            pendingFaultCleanups.clear()
            hasPendingFaultCleanup.set(false)
            copy
        }
        if (runSynchronously) {
            releaseFaultedResources(pending, releaseSurface = releaseSurface)
            return
        }
        val submitted = runCatching {
            val _ = worker.submit {
                releaseFaultedResources(pending, releaseSurface = releaseSurface)
            }
        }
        if (submitted.isFailure) {
            releaseFaultedResources(pending, releaseSurface = releaseSurface)
        }
    }

    private fun releaseFaultedResources(
        pending: List<PendingFaultCleanup>,
        releaseSurface: Boolean = true,
    ) {
        for (item in pending) {
            item.resources.releaseMediaOnce(
                isMuxerStarted = { item.muxerStarted },
                onMuxerStateReset = {},
                releaseSurface = releaseSurface,
            )
            item.resources.deleteTempFileOnce()
        }
    }

    internal fun maybeUpdateUiElapsed(
        frameTimeNanos: Long,
        force: Boolean = false,
    ) {
        if (!force && lastUiElapsedUpdateNanos != 0L && (frameTimeNanos - lastUiElapsedUpdateNanos) < UI_TIMER_STEP_NANOS) {
            return
        }
        lastUiElapsedUpdateNanos = frameTimeNanos
        val elapsed = framePacer.elapsedMs(frameTimeNanos)
        val count = framePacer.encodedFrameCount
        val ring = activeResources?.replayBuffer
        val bufferedMs = ring?.bufferedDurationMs ?: 0L
        val bufferedBytes = ring?.totalBytes ?: 0L
        _state.update { cur ->
            when (cur.state) {
                VideoRecordingState.RECORDING -> {
                    if (cur.elapsedMs != elapsed || cur.encodedFrames != count) {
                        cur.copy(elapsedMs = elapsed, encodedFrames = count)
                    } else {
                        cur
                    }
                }

                VideoRecordingState.ARMED_REPLAY -> {
                    if (cur.replayBufferedMs != bufferedMs || cur.replayBufferedBytes != bufferedBytes || cur.encodedFrames != count) {
                        cur.copy(
                            encodedFrames = count,
                            replayBufferedMs = bufferedMs,
                            replayBufferedBytes = bufferedBytes,
                        )
                    } else {
                        cur
                    }
                }

                else -> cur
            }
        }
    }

    companion object {
        internal const val TAG: String = "ViewportVideoRecorder"
        const val TEMP_CLIP_PREFIX: String = "linkpoint_clip_"
        const val TEMP_CLIP_SUFFIX: String = ".mp4"
        const val AUDIO_SAMPLE_RATE_HZ: Int = BinauralHrtfMixer.SAMPLE_RATE_HZ
        const val AUDIO_CHANNEL_COUNT: Int = StereoPcmRingBuffer.STEREO_CHANNELS
        const val AUDIO_BITRATE_BPS: Int = 128_000
        const val AUDIO_MAX_INPUT_BYTES: Int = 16_384
        internal const val AUDIO_FEED_FRAMES: Int = 1024
        internal const val BYTES_PER_SHORT: Int = 2
        internal const val MAX_AUDIO_FEED_PER_ITERATION: Int = 4
        internal const val MAX_PENDING_MUXER_SAMPLES: Int = 64
        internal const val AUDIO_LOOP_DEQUEUE_TIMEOUT_US: Long = 2_000L
        private const val BYTES_PER_MIB: Long = 1024L * 1024L
        private const val MIN_BITRATE_BPS: Int = 500_000
        private const val I_FRAME_INTERVAL_SECONDS: Int = 1
        internal const val DEQUEUE_TIMEOUT_US: Long = 10_000L
        const val EOS_DRAIN_TIMEOUT_MS: Long = 2_000L
        internal const val EOS_DRAIN_TIMEOUT_NANOS: Long = EOS_DRAIN_TIMEOUT_MS * 1_000_000L
        const val DESTROY_WAIT_TIMEOUT_MS: Long = 3_500L
        const val MIN_MOTION_PHOTO_DURATION_MS: Long = 1_000L
        const val DEFAULT_MOTION_PHOTO_DURATION_MS: Long = 3_000L
        const val MAX_MOTION_PHOTO_DURATION_MS: Long = 3_000L
        const val TEMP_MOTION_PREFIX: String = "linkpoint_clip_motion_"
        const val LEGACY_WEBP_TEMP_PREFIX: String = "linkpoint_webp_src_"
        internal const val UI_TIMER_STEP_NANOS: Long = 250_000_000L
        private const val STORAGE_CHECK_INTERVAL_NANOS: Long = 500_000_000L
        private const val SWAP_CHAIN_FLUSH_TIMEOUT_NS: Long = 800_000_000L

        private val activeTempFilePaths = ConcurrentHashMap.newKeySet<String>()

        private fun canonicalPathOf(file: File): String = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

        fun registerActiveTempFile(file: File) {
            val _ = activeTempFilePaths.add(canonicalPathOf(file))
        }

        fun unregisterActiveTempFile(file: File) {
            val _ = activeTempFilePaths.remove(canonicalPathOf(file))
        }

        internal fun defaultAvailableDiskBytes(
            context: Context,
            dir: File,
        ): Long {
            val storageManager = context.getSystemService(StorageManager::class.java)
            if (storageManager != null) {
                val allocatable = runCatching {
                    storageManager.getAllocatableBytes(storageManager.getUuidForPath(dir))
                }.getOrNull()
                if (allocatable != null && allocatable > 0L) {
                    return allocatable
                }
            }
            return runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
        }

        private fun isTempClipFile(file: File): Boolean {
            if (!file.isFile) return false
            val name = file.name
            val matchesKnownPrefix = name.startsWith(TEMP_CLIP_PREFIX) ||
                name.startsWith(LEGACY_WEBP_TEMP_PREFIX)
            return matchesKnownPrefix && name.endsWith(TEMP_CLIP_SUFFIX)
        }

        /**
         * Returns the total bytes currently occupied by temporary `linkpoint_clip_*.mp4` and
         * legacy `linkpoint_webp_src_*.mp4` files in [cacheDir], ignoring unrelated cache entries.
         */
        fun orphanClipBytesUsed(cacheDir: File): Long {
            if (!cacheDir.isDirectory) return 0L
            var total = 0L
            for (entry in cacheDir.listFiles().orEmpty()) {
                if (isTempClipFile(entry)) {
                    total += entry.length().coerceAtLeast(0L)
                }
            }
            return total
        }

        /**
         * Reclaims up to [bytesToFree] bytes from orphaned `linkpoint_clip_*.mp4` and legacy
         * `linkpoint_webp_src_*.mp4` files in [cacheDir] oldest-first, preserving any file tracked
         * in [activeTempFilePaths] or explicitly passed via [activeFilePath] and leaving unrelated
         * cache files untouched.
         */
        fun reclaimOrphanClipBytes(
            cacheDir: File,
            bytesToFree: Long,
            activeFilePath: String? = null,
        ): PurgeResult {
            if (bytesToFree <= 0L || !cacheDir.isDirectory) return PurgeResult()
            val explicitKeepPath = activeFilePath
                ?.takeIf { it.isNotBlank() }
                ?.let { canonicalPathOf(File(it)) }
            val candidates = cacheDir.listFiles()
                .orEmpty()
                .filter { entry ->
                    if (!isTempClipFile(entry)) return@filter false
                    val candidatePath = canonicalPathOf(entry)
                    if (explicitKeepPath != null && candidatePath == explicitKeepPath) return@filter false
                    !activeTempFilePaths.contains(candidatePath)
                }
                .sortedBy { it.lastModified() }
            var filesRemoved = 0
            var bytesFreed = 0L
            for (file in candidates) {
                if (bytesFreed >= bytesToFree) break
                val size = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    filesRemoved++
                    bytesFreed += size
                }
            }
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        /**
         * Deletes orphaned `linkpoint_clip_*.mp4` (including `linkpoint_clip_webp_*.mp4` and
         * `linkpoint_clip_motion_*.mp4`) and legacy `linkpoint_webp_src_*.mp4` files in [cacheDir]
         * left behind by a previous crash or process kill, while preserving any file currently
         * being recorded or decoded (tracked in [activeTempFilePaths] or explicitly passed via
         * [activeFilePath]) and leaving unrelated cache files untouched.
         */
        fun cleanupOrphanClips(
            cacheDir: File,
            activeFilePath: String? = null,
        ): Int {
            if (!cacheDir.isDirectory) return 0
            val explicitKeepPath = activeFilePath
                ?.takeIf { it.isNotBlank() }
                ?.let { canonicalPathOf(File(it)) }
            var deleted = 0
            for (entry in cacheDir.listFiles().orEmpty()) {
                if (!isTempClipFile(entry)) continue
                val candidatePath = canonicalPathOf(entry)
                if (explicitKeepPath != null && candidatePath == explicitKeepPath) continue
                if (activeTempFilePaths.contains(candidatePath)) continue
                if (runCatching { entry.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }

        private fun defaultWorkerExecutor(): ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LinkpointVideoEncoder").apply { isDaemon = true }
        }

        private fun defaultReplaySaveExecutor(): ExecutorService = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "LinkpointReplaySaver").apply { isDaemon = true }
        }
    }
}
