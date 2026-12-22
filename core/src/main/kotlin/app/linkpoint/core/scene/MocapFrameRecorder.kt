package app.linkpoint.core.scene

/**
 * Bounded, strictly in-memory continuous mocap frame recorder for on-device body (BlazePose
 * `STREAM_MODE`) and face (MediaPipe `RunningMode.VIDEO`) camera streams.
 *
 * - Enforces Second Life's 60.0-second maximum animation duration
 *   ([BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC]).
 * - Caps buffered samples at [maxBufferedSamples] (default 1,800 frames = 60s @ 30 Hz) to bound
 *   heap memory without ever storing raw camera images or transmitting landmarks over the network.
 */
class MocapFrameRecorder(
    private val maxDurationSec: Float = BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC,
    private val maxBufferedSamples: Int = DEFAULT_MAX_BUFFERED_SAMPLES,
    private val minSampleIntervalMs: Long = DEFAULT_MIN_SAMPLE_INTERVAL_MS,
) {
    init {
        require(maxDurationSec.isFinite() && maxDurationSec > 0f && maxDurationSec <= BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
            "maxDurationSec must be in (0, ${BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC}] (was $maxDurationSec)"
        }
        require(maxBufferedSamples >= 2) {
            "maxBufferedSamples must be at least 2 (was $maxBufferedSamples)"
        }
        require(minSampleIntervalMs >= 0L) {
            "minSampleIntervalMs must be non-negative (was $minSampleIntervalMs)"
        }
    }

    private val lock = Any()
    private val samples = ArrayList<MocapRawSample>(256)
    private var recording = false
    private var startTimeMs = Long.MIN_VALUE
    private var lastSampleTimeMs = Long.MIN_VALUE
    private var latestPose: AvatarPoseState = AvatarPoseState.INACTIVE
    private var limitReached = false

    val isRecording: Boolean
        get() = synchronized(lock) { recording }

    val frameCount: Int
        get() = synchronized(lock) { samples.size }

    val maxDurationReached: Boolean
        get() = synchronized(lock) { limitReached }

    fun elapsedSec(nowMs: Long): Float = synchronized(lock) {
        if (!recording || startTimeMs == Long.MIN_VALUE) {
            samples.lastOrNull()?.timeSec ?: 0f
        } else {
            ((nowMs - startTimeMs).coerceAtLeast(0L) / 1000f).coerceAtMost(maxDurationSec)
        }
    }

    /** Begin a new bounded recording session seeded from [basePose]. */
    fun start(
        basePose: AvatarPoseState = AvatarPoseState.INACTIVE,
        startTimestampMs: Long,
    ) {
        synchronized(lock) {
            samples.clear()
            recording = true
            startTimeMs = startTimestampMs
            lastSampleTimeMs = Long.MIN_VALUE
            latestPose = basePose.copy(enabled = true, activePresetName = null)
            limitReached = false
        }
    }

    /**
     * Buffer a single live body landmark frame.
     *
     * @return `true` while recording may continue; `false` when the 60.0s duration limit or sample
     * buffer ceiling has been reached so the caller can auto-stop and finalize the clip.
     */
    fun recordBodyFrame(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        timestampMs: Long,
        options: PoseRetargetOptions = PoseRetargetOptions(),
    ): Boolean {
        if (landmarks.isEmpty()) return isRecording
        return synchronized(lock) {
            if (!recording) return@synchronized false
            val relSec = computeRelativeSecLocked(timestampMs)
            if (relSec >= maxDurationSec) {
                appendBodyFrameLocked(landmarks, maxDurationSec, options)
                limitReached = true
                recording = false
                return@synchronized false
            }
            if (lastSampleTimeMs != Long.MIN_VALUE && timestampMs - lastSampleTimeMs < minSampleIntervalMs) {
                return@synchronized true
            }
            appendBodyFrameLocked(landmarks, relSec, options)
            lastSampleTimeMs = timestampMs
            if (samples.size >= maxBufferedSamples) {
                limitReached = true
                recording = false
                return@synchronized false
            }
            true
        }
    }

    /**
     * Buffer a single live facial blendshape frame.
     *
     * @return `true` while recording may continue; `false` when the 60.0s duration limit or sample
     * buffer ceiling has been reached so the caller can auto-stop and finalize the clip.
     */
    fun recordFaceFrame(
        frame: FaceCaptureFrame,
        timestampMs: Long,
        options: FaceRetargetOptions = FaceRetargetOptions(),
    ): Boolean {
        if (frame.blendshapes.isEmpty()) return isRecording
        return synchronized(lock) {
            if (!recording) return@synchronized false
            val relSec = computeRelativeSecLocked(timestampMs)
            if (relSec >= maxDurationSec) {
                appendFaceFrameLocked(frame, maxDurationSec, options)
                limitReached = true
                recording = false
                return@synchronized false
            }
            if (lastSampleTimeMs != Long.MIN_VALUE && timestampMs - lastSampleTimeMs < minSampleIntervalMs) {
                return@synchronized true
            }
            appendFaceFrameLocked(frame, relSec, options)
            lastSampleTimeMs = timestampMs
            if (samples.size >= maxBufferedSamples) {
                limitReached = true
                recording = false
                return@synchronized false
            }
            true
        }
    }

    /** Stop recording and smooth/decimate all buffered samples via [MocapClipProcessor]. */
    fun stopAndProcess(
        options: MocapProcessOptions = MocapProcessOptions(),
    ): MocapProcessResult {
        val snapshot = synchronized(lock) {
            recording = false
            samples.toList()
        }
        return MocapClipProcessor.process(snapshot, options)
    }

    /** Discard all buffered samples and reset recorder state. */
    fun cancel() {
        synchronized(lock) {
            recording = false
            samples.clear()
            startTimeMs = Long.MIN_VALUE
            lastSampleTimeMs = Long.MIN_VALUE
            limitReached = false
        }
    }

    private fun computeRelativeSecLocked(timestampMs: Long): Float {
        if (startTimeMs == Long.MIN_VALUE) {
            startTimeMs = timestampMs
        }
        return ((timestampMs - startTimeMs).coerceAtLeast(0L)) / 1000f
    }

    private fun appendBodyFrameLocked(
        landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
        relSec: Float,
        options: PoseRetargetOptions,
    ) {
        val retargeted = PoseLandmarkRetargeter.retarget(
            landmarks = landmarks,
            currentRotations = latestPose.rotations,
            options = options,
        )
        if (retargeted.updatedBones.isEmpty()) return
        val nextPose = latestPose.copy(
            enabled = true,
            rotations = retargeted.rotations,
            activePresetName = null,
        )
        latestPose = nextPose
        samples += MocapRawSample(
            timeSec = relSec.coerceIn(0f, maxDurationSec),
            pose = nextPose,
        )
    }

    private fun appendFaceFrameLocked(
        frame: FaceCaptureFrame,
        relSec: Float,
        options: FaceRetargetOptions,
    ) {
        val retargeted = FaceBlendshapeRetargeter.retarget(
            frame = frame,
            currentRotations = latestPose.rotations,
            currentPositions = latestPose.positions,
            options = options,
        )
        if (retargeted.updatedBones.isEmpty()) return
        val nextPose = latestPose.copy(
            enabled = true,
            rotations = retargeted.rotations,
            positions = retargeted.positions,
            activePresetName = null,
        )
        latestPose = nextPose
        samples += MocapRawSample(
            timeSec = relSec.coerceIn(0f, maxDurationSec),
            pose = nextPose,
        )
    }

    companion object {
        const val DEFAULT_MAX_BUFFERED_SAMPLES = 1_800
        const val DEFAULT_MIN_SAMPLE_INTERVAL_MS = 33L
    }
}
