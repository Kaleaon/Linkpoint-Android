package app.linkpoint.viewer.world

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.linkpoint.core.scene.GopReplayRingBuffer
import app.linkpoint.core.scene.VideoBudgetTier
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VideoPolicyStopTrigger
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.VideoRecordingResolutionCap
import app.linkpoint.core.scene.VideoThermalLevel
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun VideoResolution.toPolicyCap(): VideoRecordingResolutionCap {
    val hd720Pixels = VideoRecordingResolutionCap.HD_720P.width * VideoRecordingResolutionCap.HD_720P.height
    return if (pixelCount <= hd720Pixels) {
        VideoRecordingResolutionCap.HD_720P
    } else {
        VideoRecordingResolutionCap.FHD_1080P
    }
}

fun VideoRecordingResolutionCap.toVideoResolution(): VideoResolution = when (this) {
    VideoRecordingResolutionCap.HD_720P -> VideoResolution.HD_720P
    VideoRecordingResolutionCap.FHD_1080P -> VideoResolution.FHD_1080P
}

fun ThermalPressure.toVideoThermalLevel(): VideoThermalLevel = when (this) {
    ThermalPressure.NONE -> VideoThermalLevel.NONE
    ThermalPressure.ELEVATED -> VideoThermalLevel.ELEVATED
    ThermalPressure.THROTTLING -> VideoThermalLevel.THROTTLING
}

fun AdaptiveFrameGovernor.BudgetTier.toVideoBudgetTier(): VideoBudgetTier = when (this) {
    AdaptiveFrameGovernor.BudgetTier.FULL -> VideoBudgetTier.FULL
    AdaptiveFrameGovernor.BudgetTier.BALANCED -> VideoBudgetTier.BALANCED
    AdaptiveFrameGovernor.BudgetTier.CONSERVE -> VideoBudgetTier.CONSERVE
}

fun VideoPolicyStopTrigger.toVideoStopReason(): VideoStopReason = when (this) {
    VideoPolicyStopTrigger.SEVERE_THERMAL -> VideoStopReason.SEVERE_THERMAL
    VideoPolicyStopTrigger.POWER_OR_THERMAL_POLICY -> VideoStopReason.POWER_OR_THERMAL_POLICY
    VideoPolicyStopTrigger.LOW_STORAGE -> VideoStopReason.LOW_STORAGE
    VideoPolicyStopTrigger.DURATION_LIMIT -> VideoStopReason.DURATION_LIMIT
}

fun VideoPolicyBlockReason.toVideoStopReason(): VideoStopReason = when (this) {
    VideoPolicyBlockReason.INSUFFICIENT_STORAGE -> VideoStopReason.LOW_STORAGE

    VideoPolicyBlockReason.CONSTRAINED_DEVICE,
    VideoPolicyBlockReason.LOW_GRAPHICS_PRESET,
    VideoPolicyBlockReason.BATTERY_SAVER,
    VideoPolicyBlockReason.THERMAL_THROTTLING,
    VideoPolicyBlockReason.CONSERVE_BUDGET,
    VideoPolicyBlockReason.GPU_OVERLOADED,
    -> VideoStopReason.POWER_OR_THERMAL_POLICY
}

/**
 * Descriptor of a finalized MP4 clip saved into `Movies/Linkpoint` via [MediaStore.Video].
 */
data class SavedVideoClip(
    val uri: Uri,
    val displayName: String,
    val durationMs: Long,
    val resolution: VideoResolution,
    val shareCaption: String?,
    val orientationHintDegrees: Int = 0,
    val displayWidth: Int = resolution.width,
    val displayHeight: Int = resolution.height,
)

/**
 * In-memory MP4 micro-video extracted from the trailing window of [GopReplayRingBuffer] for
 * Android Motion Photo packaging or Animated WebP loop export.
 */
data class ReplayMicroVideoClip(
    val mp4Bytes: ByteArray,
    val durationMs: Long,
    val presentationTimestampUs: Long,
    val width: Int,
    val height: Int,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReplayMicroVideoClip) return false
        return durationMs == other.durationMs &&
            presentationTimestampUs == other.presentationTimestampUs &&
            width == other.width &&
            height == other.height &&
            mp4Bytes.contentEquals(other.mp4Bytes)
    }

    override fun hashCode(): Int {
        var result = mp4Bytes.contentHashCode()
        result = 31 * result + durationMs.hashCode()
        result = 31 * result + presentationTimestampUs.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        return result
    }
}

/**
 * Immutable UI-observable snapshot of [ViewportVideoRecorder] state.
 */
data class VideoRecordingSnapshot(
    val state: VideoRecordingState = VideoRecordingState.IDLE,
    val resolution: VideoResolution = VideoResolution.HD_720P,
    val elapsedMs: Long = 0L,
    val encodedFrames: Int = 0,
    val lastSavedClip: SavedVideoClip? = null,
    val lastStopReason: VideoStopReason? = null,
    val lastBlockReason: VideoPolicyBlockReason? = null,
    val errorMessage: String? = null,
    val isSavingReplay: Boolean = false,
    val replayWindowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
    val replayBufferedMs: Long = 0L,
    val replayBufferedBytes: Long = 0L,
    val orientationHintDegrees: Int = 0,
    val encodedWidth: Int = resolution.width,
    val encodedHeight: Int = resolution.height,
    val captureMode: VideoCaptureMode = VideoCaptureMode.VIDEO,
    val timelapseIntervalMs: Long = 0L,
    val timelapseOutputFps: Int = VideoFramePacer.DEFAULT_TARGET_FPS,
    val timelapseTargetFrames: Int = 0,
) {
    val isRecording: Boolean
        get() = state == VideoRecordingState.RECORDING

    val isReplayArmed: Boolean
        get() = state == VideoRecordingState.ARMED_REPLAY

    val isBusy: Boolean
        get() = state == VideoRecordingState.STARTING || state == VideoRecordingState.STOPPING

    val isTimelapseMode: Boolean
        get() = captureMode == VideoCaptureMode.TIMELAPSE || captureMode == VideoCaptureMode.SKY_HYPERLAPSE

    /** Estimated output clip duration in milliseconds (uses synthetic fps in time-lapse modes). */
    val estimatedOutputDurationMs: Long
        get() = if (isTimelapseMode) {
            if (encodedFrames <= 0) 0L else (encodedFrames.toLong() * 1_000L) / timelapseOutputFps.coerceAtLeast(1).toLong()
        } else {
            elapsedMs
        }

    val isRotatedEncoding: Boolean
        get() = orientationHintDegrees == 90 || orientationHintDegrees == 270

    val displayWidth: Int
        get() = if (isRotatedEncoding) encodedHeight else encodedWidth

    val displayHeight: Int
        get() = if (isRotatedEncoding) encodedWidth else encodedHeight
}

/**
 * Pure-JVM frame pacer that caps encoded video output to [targetFps] (default 30 fps)
 * while tolerating minor display VSync jitter so 60/90/120 Hz displays hold a steady cadence.
 */
class VideoFramePacer(
    val targetFps: Int = DEFAULT_TARGET_FPS,
    private val jitterToleranceNanos: Long = DEFAULT_JITTER_TOLERANCE_NANOS,
) {
    init {
        require(targetFps > 0) { "targetFps must be positive ($targetFps)" }
        require(jitterToleranceNanos >= 0L) { "jitterToleranceNanos must be non-negative ($jitterToleranceNanos)" }
    }

    val frameIntervalNanos: Long = NANOS_PER_SECOND / targetFps.toLong()
    private val defaultThresholdNanos: Long = (frameIntervalNanos - jitterToleranceNanos).coerceAtLeast(1L)

    @Volatile private var activeCaptureIntervalNanos: Long = frameIntervalNanos

    @Volatile private var activeThresholdNanos: Long = defaultThresholdNanos

    @Volatile var isIntervalMode: Boolean = false
        private set

    @Volatile var outputFps: Int = targetFps
        private set

    var firstFrameNanos: Long = UNSET_NANOS
        private set

    var lastEncodedFrameNanos: Long = UNSET_NANOS
        private set

    var encodedFrameCount: Int = 0
        private set

    /**
     * Configure interval-sampling cadence for time-lapse or sky hyperlapse capture.
     */
    fun configureInterval(
        intervalNanos: Long,
        outputFps: Int,
    ) {
        require(intervalNanos > 0L) { "intervalNanos must be positive ($intervalNanos)" }
        require(outputFps > 0) { "outputFps must be positive ($outputFps)" }
        activeCaptureIntervalNanos = intervalNanos
        activeThresholdNanos = (intervalNanos - jitterToleranceNanos).coerceAtLeast(1L)
        this.outputFps = outputFps
        isIntervalMode = true
    }

    /** Restore real-time pacing at [targetFps]. */
    fun resetToRealtime() {
        activeCaptureIntervalNanos = frameIntervalNanos
        activeThresholdNanos = defaultThresholdNanos
        outputFps = targetFps
        isIntervalMode = false
    }

    /**
     * Returns `true` if a frame arriving at [frameTimeNanos] should be rendered into the
     * encoder `SwapChain` without exceeding [targetFps] (or before the configured time-lapse
     * interval elapses).
     */
    fun shouldEncodeFrame(frameTimeNanos: Long): Boolean {
        if (frameTimeNanos <= 0L) return false
        if (lastEncodedFrameNanos == UNSET_NANOS) return true
        if (frameTimeNanos <= lastEncodedFrameNanos) return false
        return (frameTimeNanos - lastEncodedFrameNanos) >= activeThresholdNanos
    }

    /**
     * Encoded output clip duration in milliseconds based on [encodedFrameCount] and [outputFps].
     */
    fun encodedOutputDurationMs(): Long {
        if (encodedFrameCount <= 0) return 0L
        return (encodedFrameCount.toLong() * 1_000L) / outputFps.coerceAtLeast(1).toLong()
    }

    /**
     * Records that a frame at [frameTimeNanos] was submitted to the encoder `SwapChain`.
     */
    fun recordEncodedFrame(frameTimeNanos: Long) {
        if (firstFrameNanos == UNSET_NANOS) {
            firstFrameNanos = frameTimeNanos
        }
        lastEncodedFrameNanos = frameTimeNanos
        encodedFrameCount++
    }

    /**
     * Elapsed recording duration in milliseconds at [nowNanos], or `0L` before the first frame.
     */
    fun elapsedMs(nowNanos: Long): Long {
        if (firstFrameNanos == UNSET_NANOS || nowNanos <= firstFrameNanos) return 0L
        return (nowNanos - firstFrameNanos) / NANOS_PER_MILLI
    }

    /**
     * Recorded clip duration in milliseconds from first to last encoded frame (at least one
     * frame interval when at least one frame was encoded).
     */
    fun recordedDurationMs(): Long {
        if (encodedFrameCount <= 0 || firstFrameNanos == UNSET_NANOS || lastEncodedFrameNanos == UNSET_NANOS) {
            return 0L
        }
        val spanMs = ((lastEncodedFrameNanos - firstFrameNanos).coerceAtLeast(0L)) / NANOS_PER_MILLI
        val minFrameMs = frameIntervalNanos / NANOS_PER_MILLI
        return maxOf(spanMs, minFrameMs)
    }

    fun reset() {
        firstFrameNanos = UNSET_NANOS
        lastEncodedFrameNanos = UNSET_NANOS
        encodedFrameCount = 0
    }

    companion object {
        const val DEFAULT_TARGET_FPS: Int = 30
        const val NANOS_PER_SECOND: Long = 1_000_000_000L
        const val NANOS_PER_MILLI: Long = 1_000_000L
        const val DEFAULT_JITTER_TOLERANCE_NANOS: Long = 1_500_000L
        private const val UNSET_NANOS: Long = Long.MIN_VALUE
    }
}

/**
 * Pure-JVM state machine enforcing legal [ViewportVideoRecorder] lifecycle transitions.
 */
class VideoRecorderStateMachine {
    var state: VideoRecordingState = VideoRecordingState.IDLE
        private set

    var activeStopReason: VideoStopReason? = null
        private set

    var lastError: String? = null
        private set

    @Synchronized
    fun beginStart(): Boolean {
        if (state != VideoRecordingState.IDLE && state != VideoRecordingState.ERROR) {
            return false
        }
        state = VideoRecordingState.STARTING
        activeStopReason = null
        lastError = null
        return true
    }

    @Synchronized
    fun markStarted(): Boolean {
        if (state != VideoRecordingState.STARTING) {
            return false
        }
        state = VideoRecordingState.RECORDING
        return true
    }

    @Synchronized
    fun beginArmReplay(): Boolean {
        if (state != VideoRecordingState.IDLE && state != VideoRecordingState.ERROR) {
            return false
        }
        state = VideoRecordingState.STARTING
        activeStopReason = null
        lastError = null
        return true
    }

    @Synchronized
    fun markReplayArmed(): Boolean {
        if (state != VideoRecordingState.STARTING) {
            return false
        }
        state = VideoRecordingState.ARMED_REPLAY
        return true
    }

    @Synchronized
    fun beginStop(reason: VideoStopReason): Boolean {
        if (state != VideoRecordingState.RECORDING &&
            state != VideoRecordingState.ARMED_REPLAY &&
            state != VideoRecordingState.STARTING
        ) {
            return false
        }
        state = VideoRecordingState.STOPPING
        activeStopReason = reason
        return true
    }

    @Synchronized
    fun markStopped(): Boolean {
        if (state != VideoRecordingState.STOPPING) {
            return false
        }
        state = VideoRecordingState.IDLE
        return true
    }

    @Synchronized
    fun markFailed(
        errorMessage: String,
        reason: VideoStopReason = VideoStopReason.ENCODER_ERROR,
    ) {
        state = VideoRecordingState.ERROR
        activeStopReason = reason
        lastError = errorMessage
    }

    @Synchronized
    fun reset() {
        state = VideoRecordingState.IDLE
        activeStopReason = null
        lastError = null
    }
}

/**
 * MediaStore metadata formatting, clip persistence (`Movies/Linkpoint`), and Android share-sheet
 * helpers for [ViewportVideoRecorder].
 */
object ViewportVideoMediaStore {
    const val MIME_VIDEO_MP4: String = "video/mp4"
    val RELATIVE_MOVIES_DIR: String = "${Environment.DIRECTORY_MOVIES}/Linkpoint"
    private const val FILE_EXTENSION: String = "mp4"
    private val clipTimestampFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    /**
     * Format a sanitized display filename (`Linkpoint_<Region>_yyyyMMdd_HHmmss.mp4` or
     * `Linkpoint_yyyyMMdd_HHmmss.mp4`) respecting [SnapshotMetadata.includeLocation].
     */
    fun formatClipDisplayName(
        metadata: SnapshotMetadata?,
        now: Instant = metadata?.capturedAt ?: Instant.now(),
    ): String {
        val ts = now.atZone(ZoneId.systemDefault()).format(clipTimestampFmt)
        val region = metadata?.effectiveRegionName()
        val rawPrefix = if (region != null) {
            "Linkpoint_${region}_$ts"
        } else {
            "Linkpoint_$ts"
        }
        val safePrefix = SnapshotCapture.sanitizeFileNamePrefix(rawPrefix)
        return "$safePrefix.$FILE_EXTENSION"
    }

    /**
     * Build a concise Second Life metadata description for `MediaStore.Video.Media.DESCRIPTION`
     * honoring the privacy flags in [SnapshotMetadata].
     */
    fun buildVideoDescription(metadata: SnapshotMetadata?): String? {
        if (metadata == null) return null
        val parts = mutableListOf<String>()
        metadata.effectiveDescription()?.let { parts += it }
        val parcel = metadata.effectiveParcelName()
        val region = metadata.effectiveRegionName()
        when {
            parcel != null && region != null && !parcel.equals(region, ignoreCase = true) -> parts += "$parcel — $region"
            region != null -> parts += region
            parcel != null -> parts += parcel
        }
        metadata.effectiveSlurl()?.let { parts += it }
        metadata.effectivePhotographerName()?.let { parts += "Filmed by $it" }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" | ")
    }

    /**
     * Build `ContentValues` for inserting a pending MP4 clip into `Movies/Linkpoint` via
     * [MediaStore.Video.Media.EXTERNAL_CONTENT_URI] with Second Life region/SLURL metadata.
     */
    fun buildVideoContentValues(
        displayName: String,
        metadata: SnapshotMetadata?,
        durationMs: Long,
        resolution: VideoResolution,
        sizeBytes: Long? = null,
        orientationHintDegrees: Int = 0,
        displayWidth: Int = resolution.width,
        displayHeight: Int = resolution.height,
    ): ContentValues {
        val title = displayName.removeSuffix(".$FILE_EXTENSION")
        val description = buildVideoDescription(metadata)
        val slurl = metadata?.effectiveSlurl()
        val dateTakenMs = metadata?.capturedAt?.toEpochMilli() ?: System.currentTimeMillis()
        val normalizedOrientation = normalizeOrientationHintDegrees(orientationHintDegrees)
        return ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.TITLE, title)
            put(MediaStore.Video.Media.MIME_TYPE, MIME_VIDEO_MP4)
            put(MediaStore.Video.Media.RELATIVE_PATH, RELATIVE_MOVIES_DIR)
            put(MediaStore.Video.Media.IS_PENDING, 1)
            put(MediaStore.Video.Media.WIDTH, displayWidth)
            put(MediaStore.Video.Media.HEIGHT, displayHeight)
            put(MediaStore.Video.Media.ORIENTATION, normalizedOrientation)
            put(MediaStore.Video.Media.DATE_TAKEN, dateTakenMs)
            if (durationMs > 0L) {
                put(MediaStore.Video.Media.DURATION, durationMs)
            }
            if (sizeBytes != null && sizeBytes > 0L) {
                put(MediaStore.Video.Media.SIZE, sizeBytes)
            }
            if (description != null) {
                put(MediaStore.Video.Media.DESCRIPTION, description)
            }
            if (slurl != null) {
                put(MediaStore.Video.Media.TAGS, slurl)
            }
        }
    }

    /**
     * Copy a finalized local MP4 file into `Movies/Linkpoint` via [MediaStore.Video] without
     * requiring storage permissions on Android 10+. Cleans up any pending row on error.
     */
    fun saveVideoFileToMediaStore(
        context: Context,
        sourceFile: File,
        displayName: String,
        metadata: SnapshotMetadata?,
        durationMs: Long,
        resolution: VideoResolution,
        orientationHintDegrees: Int = 0,
        displayWidth: Int = resolution.width,
        displayHeight: Int = resolution.height,
    ): Uri? {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) return null
        val resolver = context.contentResolver
        val normalizedOrientation = normalizeOrientationHintDegrees(orientationHintDegrees)
        val values = buildVideoContentValues(
            displayName = displayName,
            metadata = metadata,
            durationMs = durationMs,
            resolution = resolution,
            sizeBytes = sourceFile.length(),
            orientationHintDegrees = normalizedOrientation,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
        )
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            val outputStream = resolver.openOutputStream(uri)
            if (outputStream == null) {
                deleteMediaStoreUriQuietly(resolver, uri)
                return null
            }
            outputStream.use { out ->
                sourceFile.inputStream().use { input ->
                    val _ = input.copyTo(out)
                }
            }
            val finalizeValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
                put(MediaStore.Video.Media.SIZE, sourceFile.length())
                put(MediaStore.Video.Media.WIDTH, displayWidth)
                put(MediaStore.Video.Media.HEIGHT, displayHeight)
                put(MediaStore.Video.Media.ORIENTATION, normalizedOrientation)
                if (durationMs > 0L) {
                    put(MediaStore.Video.Media.DURATION, durationMs)
                }
            }
            val _ = resolver.update(uri, finalizeValues, null, null)
            return uri
        } catch (_: Exception) {
            deleteMediaStoreUriQuietly(resolver, uri)
            return null
        }
    }

    /**
     * Build a native Android share chooser (`Intent.ACTION_SEND`, `video/mp4`) with optional
     * SLURL caption text matching [SnapshotCapture.buildShareCaption].
     */
    fun buildVideoShareIntent(
        uri: Uri,
        metadata: SnapshotMetadata?,
        chooserTitle: CharSequence,
        addNewTaskFlag: Boolean = false,
    ): Intent = SnapshotCapture.buildShareIntent(
        uri = uri,
        mimeType = MIME_VIDEO_MP4,
        caption = SnapshotCapture.buildShareCaption(metadata),
        chooserTitle = chooserTitle,
        addNewTaskFlag = addNewTaskFlag,
    )

    /**
     * Launch the native Android share sheet for a [SavedVideoClip].
     *
     * @return `true` when the share chooser activity launched, or `false` if no compatible target
     *   could be started (e.g. [ActivityNotFoundException] or [SecurityException]).
     */
    fun launchVideoShareIntent(
        context: Context,
        clip: SavedVideoClip,
        chooserTitle: CharSequence,
    ): Boolean {
        val chooser = SnapshotCapture.buildShareIntent(
            uri = clip.uri,
            mimeType = MIME_VIDEO_MP4,
            caption = clip.shareCaption,
            chooserTitle = chooserTitle,
            addNewTaskFlag = context !is Activity,
        )
        return try {
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Format elapsed duration milliseconds as `MM:SS` without relying on `Locale.US`.
     */
    fun formatDurationLabel(durationMs: Long): String {
        val totalSeconds = (durationMs.coerceAtLeast(0L)) / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    }

    private fun deleteMediaStoreUriQuietly(
        resolver: ContentResolver,
        uri: Uri,
    ) {
        try {
            val _ = resolver.delete(uri, null, null)
        } catch (_: Exception) {
            // Best-effort cleanup so no IS_PENDING = 1 MediaStore row is orphaned.
        }
    }
}

interface VideoCodecHandle {
    fun dequeueOutputBuffer(
        bufferInfo: MediaCodec.BufferInfo,
        timeoutUs: Long,
    ): Int

    val outputFormat: MediaFormat

    fun getOutputBuffer(index: Int): ByteBuffer?

    fun releaseOutputBuffer(
        index: Int,
        render: Boolean,
    )

    fun signalEndOfInputStream()

    fun stop()

    fun release()
}

interface AudioCodecHandle {
    fun dequeueInputBuffer(timeoutUs: Long): Int

    fun getInputBuffer(index: Int): ByteBuffer?

    fun queueInputBuffer(
        index: Int,
        offset: Int,
        size: Int,
        presentationTimeUs: Long,
        flags: Int,
    )

    fun dequeueOutputBuffer(
        bufferInfo: MediaCodec.BufferInfo,
        timeoutUs: Long,
    ): Int

    val outputFormat: MediaFormat

    fun getOutputBuffer(index: Int): ByteBuffer?

    fun releaseOutputBuffer(
        index: Int,
        render: Boolean,
    )

    fun stop()

    fun release()
}

interface VideoSurfaceHandle {
    fun release()
}

interface VideoMuxerHandle {
    fun setOrientationHint(degrees: Int) = Unit

    fun addTrack(format: MediaFormat): Int

    fun start()

    fun writeSampleData(
        trackIndex: Int,
        byteBuf: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo,
    )

    fun stop()

    fun release()
}

/**
 * Queries Android AVC encoder capabilities via [MediaCodecList] and builds a prioritized,
 * bounded list of [VideoEncoderCandidate] attempts:
 * 1. Native upright `(width, height)` on hardware AVC encoders first.
 * 2. Swapped landscape `(height, width)` with a 90° orientation hint when native portrait
 *    dimensions are unsupported (e.g. hardware AVC encoders capping height at 1088 px).
 * 3. Lower presets within the same [VideoAspectRatio], aligned to encoder `widthAlignment`
 *    and `heightAlignment`, before falling back to software encoders.
 */
object VideoEncoderCapabilityNegotiator {
    const val DEFAULT_MAX_CANDIDATES: Int = 12
    private const val MIN_BITRATE_BPS: Int = 500_000

    fun alignDimension(
        value: Int,
        alignment: Int,
    ): Int {
        val safeAlignment = alignment.coerceAtLeast(2)
        val aligned = (value / safeAlignment) * safeAlignment
        return aligned.coerceAtLeast(safeAlignment)
    }

    fun queryAvcEncoderProfiles(): List<VideoEncoderCapabilityProfile> {
        val codecInfos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrNull() ?: return emptyList()
        val profiles = ArrayList<VideoEncoderCapabilityProfile>()
        for (info in codecInfos) {
            if (!info.isEncoder) continue
            if (runCatching { info.isAlias }.getOrDefault(false)) continue
            if (info.supportedTypes.none { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }) {
                continue
            }
            val caps = runCatching {
                info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }.getOrNull() ?: continue
            val videoCaps = caps.videoCapabilities ?: continue
            val isHardware = runCatching { info.isHardwareAccelerated }.getOrDefault(false)
            val widthAlign = runCatching { videoCaps.widthAlignment }.getOrDefault(2).coerceAtLeast(2)
            val heightAlign = runCatching { videoCaps.heightAlignment }.getOrDefault(2).coerceAtLeast(2)
            val _ = profiles.add(
                VideoEncoderCapabilityProfile(
                    codecName = info.name,
                    isHardwareAccelerated = isHardware,
                    widthAlignment = widthAlign,
                    heightAlignment = heightAlign,
                    supportsSize = { w, h ->
                        runCatching { videoCaps.isSizeSupported(w, h) }.getOrDefault(false)
                    },
                    supportsSizeAndRate = { w, h, fps ->
                        runCatching { videoCaps.areSizeAndRateSupported(w, h, fps) }.getOrDefault(false)
                    },
                ),
            )
        }
        return profiles
    }

    fun sameAspectStepDownPresets(requestedResolution: VideoResolution): List<VideoResolution> {
        val descending = VideoResolution.entries
            .filter { it.aspectRatio == requestedResolution.aspectRatio && it.pixelCount <= requestedResolution.pixelCount }
            .sortedByDescending { it.pixelCount }
        return if (descending.firstOrNull() == requestedResolution) {
            descending
        } else {
            listOf(requestedResolution) + descending.filter { it != requestedResolution }
        }
    }

    fun buildCandidates(
        requestedResolution: VideoResolution,
        requestedBitrateBps: Int,
        targetFps: Int,
        profiles: List<VideoEncoderCapabilityProfile>,
        allowRotationFallback: Boolean = true,
        maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
    ): List<VideoEncoderCandidate> {
        val limit = maxCandidates.coerceAtLeast(1)
        val presets = sameAspectStepDownPresets(requestedResolution)
        if (profiles.isEmpty()) {
            return buildFallbackCandidates(
                requestedResolution = requestedResolution,
                requestedBitrateBps = requestedBitrateBps,
                targetFps = targetFps,
                allowRotationFallback = allowRotationFallback,
                maxCandidates = limit,
            )
        }

        val hardwareProfiles = profiles.filter { it.isHardwareAccelerated }
        val softwareProfiles = profiles.filterNot { it.isHardwareAccelerated }
        val results = ArrayList<VideoEncoderCandidate>()
        val seen = HashSet<String>()

        fun addIfUnique(candidate: VideoEncoderCandidate) {
            if (results.size >= limit) return
            val key = "${candidate.codecName.orEmpty()}:${candidate.encodedWidth}x${candidate.encodedHeight}:${candidate.orientationHintDegrees}"
            if (seen.add(key)) {
                val _ = results.add(candidate)
            }
        }

        fun collectForProfileGroup(group: List<VideoEncoderCapabilityProfile>) {
            if (group.isEmpty() || results.size >= limit) return
            for (preset in presets) {
                if (results.size >= limit) return
                val presetBitrate = requestedBitrateBps.coerceIn(MIN_BITRATE_BPS, preset.bitrateBps)
                val presetFps = minOf(targetFps.coerceAtLeast(1), preset.maxFps)
                val canRotate = allowRotationFallback && preset.height > preset.width

                // 1. Native upright with both size and frame rate supported
                for (profile in group) {
                    val w = alignDimension(preset.width, profile.widthAlignment)
                    val h = alignDimension(preset.height, profile.heightAlignment)
                    if (profile.supportsSize(w, h) && profile.supportsSizeAndRate(w, h, presetFps.toDouble())) {
                        addIfUnique(
                            VideoEncoderCandidate(
                                resolution = preset,
                                encodedWidth = w,
                                encodedHeight = h,
                                orientationHintDegrees = 0,
                                targetFps = presetFps,
                                bitrateBps = presetBitrate,
                                codecName = profile.codecName,
                                isHardwareAccelerated = profile.isHardwareAccelerated,
                            ),
                        )
                    }
                }
                // 2. Rotated landscape (90 deg hint) with both size and frame rate supported
                if (canRotate) {
                    for (profile in group) {
                        val w = alignDimension(preset.height, profile.widthAlignment)
                        val h = alignDimension(preset.width, profile.heightAlignment)
                        if (profile.supportsSize(w, h) && profile.supportsSizeAndRate(w, h, presetFps.toDouble())) {
                            addIfUnique(
                                VideoEncoderCandidate(
                                    resolution = preset,
                                    encodedWidth = w,
                                    encodedHeight = h,
                                    orientationHintDegrees = 90,
                                    targetFps = presetFps,
                                    bitrateBps = presetBitrate,
                                    codecName = profile.codecName,
                                    isHardwareAccelerated = profile.isHardwareAccelerated,
                                ),
                            )
                        }
                    }
                }
                // 3. Native upright with size supported (conservative frame-rate metadata)
                for (profile in group) {
                    val w = alignDimension(preset.width, profile.widthAlignment)
                    val h = alignDimension(preset.height, profile.heightAlignment)
                    if (profile.supportsSize(w, h)) {
                        addIfUnique(
                            VideoEncoderCandidate(
                                resolution = preset,
                                encodedWidth = w,
                                encodedHeight = h,
                                orientationHintDegrees = 0,
                                targetFps = presetFps,
                                bitrateBps = presetBitrate,
                                codecName = profile.codecName,
                                isHardwareAccelerated = profile.isHardwareAccelerated,
                            ),
                        )
                    }
                }
                // 4. Rotated landscape with size supported
                if (canRotate) {
                    for (profile in group) {
                        val w = alignDimension(preset.height, profile.widthAlignment)
                        val h = alignDimension(preset.width, profile.heightAlignment)
                        if (profile.supportsSize(w, h)) {
                            addIfUnique(
                                VideoEncoderCandidate(
                                    resolution = preset,
                                    encodedWidth = w,
                                    encodedHeight = h,
                                    orientationHintDegrees = 90,
                                    targetFps = presetFps,
                                    bitrateBps = presetBitrate,
                                    codecName = profile.codecName,
                                    isHardwareAccelerated = profile.isHardwareAccelerated,
                                ),
                            )
                        }
                    }
                }
            }
        }

        collectForProfileGroup(hardwareProfiles)
        collectForProfileGroup(softwareProfiles)

        if (results.isEmpty()) {
            return buildFallbackCandidates(
                requestedResolution = requestedResolution,
                requestedBitrateBps = requestedBitrateBps,
                targetFps = targetFps,
                allowRotationFallback = allowRotationFallback,
                maxCandidates = limit,
            )
        }
        return results
    }

    fun buildFallbackCandidates(
        requestedResolution: VideoResolution,
        requestedBitrateBps: Int,
        targetFps: Int,
        allowRotationFallback: Boolean = true,
        maxCandidates: Int = DEFAULT_MAX_CANDIDATES,
    ): List<VideoEncoderCandidate> {
        val limit = maxCandidates.coerceAtLeast(1)
        val presets = sameAspectStepDownPresets(requestedResolution)
        val results = ArrayList<VideoEncoderCandidate>()
        for (preset in presets) {
            if (results.size >= limit) break
            val presetBitrate = requestedBitrateBps.coerceIn(MIN_BITRATE_BPS, preset.bitrateBps)
            val presetFps = minOf(targetFps.coerceAtLeast(1), preset.maxFps)
            val _ = results.add(
                VideoEncoderCandidate(
                    resolution = preset,
                    encodedWidth = preset.width,
                    encodedHeight = preset.height,
                    orientationHintDegrees = 0,
                    targetFps = presetFps,
                    bitrateBps = presetBitrate,
                    codecName = null,
                    isHardwareAccelerated = true,
                ),
            )
            if (allowRotationFallback && preset.height > preset.width && results.size < limit) {
                val _ = results.add(
                    VideoEncoderCandidate(
                        resolution = preset,
                        encodedWidth = preset.height,
                        encodedHeight = preset.width,
                        orientationHintDegrees = 90,
                        targetFps = presetFps,
                        bitrateBps = presetBitrate,
                        codecName = null,
                        isHardwareAccelerated = true,
                    ),
                )
            }
        }
        return results
    }
}
