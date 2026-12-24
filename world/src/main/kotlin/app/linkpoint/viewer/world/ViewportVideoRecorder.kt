package app.linkpoint.viewer.world

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import androidx.annotation.StringRes
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.audio.BinauralHrtfMixer
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.scene.GopReplayRingBuffer
import app.linkpoint.core.scene.ReplayBufferSnapshot
import app.linkpoint.core.scene.VideoBudgetTier
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VideoPolicyStopTrigger
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.VideoRecordingResolutionCap
import app.linkpoint.core.scene.VideoThermalLevel
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.View
import com.google.android.filament.Viewport
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.atan
import kotlin.math.tan

/** Aspect-ratio family for Phototools viewport video presets. */
enum class VideoAspectRatio {
    LANDSCAPE_16_9,
    SQUARE_1_1,
    PORTRAIT_4_5,
    VERTICAL_9_16,
}

/**
 * Output resolution presets for HUD-free Phototools viewport video recording.
 *
 * Every social preset uses even multiple-of-16 dimensions so Android hardware AVC [MediaCodec]
 * alignment rules are satisfied across devices while pixel-budget clamping preserves the chosen
 * [aspectRatio].
 */
enum class VideoResolution(
    val key: String,
    val label: String,
    val width: Int,
    val height: Int,
    val bitrateBps: Int,
    val maxFps: Int = VideoFramePacer.DEFAULT_TARGET_FPS,
    val aspectRatio: VideoAspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
    @param:StringRes val labelRes: Int,
) {
    SD_480P(
        key = "480p",
        label = "480p",
        width = 848,
        height = 480,
        bitrateBps = 2_500_000,
        maxFps = DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_SD_480P),
    ),
    HD_720P(
        key = "720p",
        label = "720p",
        width = 1280,
        height = 720,
        bitrateBps = 6_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_HD_720P),
    ),
    FHD_1080P(
        key = "1080p",
        label = "1080p",
        width = 1920,
        height = 1080,
        bitrateBps = 12_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.LANDSCAPE_16_9,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_FHD_1080P),
    ),
    SQUARE_624(
        key = "square_624",
        label = "1:1 Square",
        width = 624,
        height = 624,
        bitrateBps = 2_500_000,
        maxFps = DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.SQUARE_1_1,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_SQUARE_1_1),
    ),
    SQUARE_960(
        key = "square_960",
        label = "1:1 Square",
        width = 960,
        height = 960,
        bitrateBps = 6_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.SQUARE_1_1,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_SQUARE_1_1),
    ),
    SQUARE_1088(
        key = "square_1088",
        label = "1:1 Square",
        width = 1088,
        height = 1088,
        bitrateBps = 8_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.SQUARE_1_1,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_SQUARE_1_1),
    ),
    PORTRAIT_4_5_512(
        key = "portrait_4_5_512",
        label = "4:5 Portrait",
        width = 512,
        height = 640,
        bitrateBps = 2_500_000,
        maxFps = DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.PORTRAIT_4_5,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_PORTRAIT_4_5),
    ),
    PORTRAIT_4_5_832(
        key = "portrait_4_5_832",
        label = "4:5 Portrait",
        width = 832,
        height = 1040,
        bitrateBps = 6_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.PORTRAIT_4_5,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_PORTRAIT_4_5),
    ),
    PORTRAIT_4_5_1088(
        key = "portrait_4_5_1088",
        label = "4:5 Portrait",
        width = 1088,
        height = 1360,
        bitrateBps = 10_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.PORTRAIT_4_5,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_PORTRAIT_4_5),
    ),
    VERTICAL_9_16_480(
        key = "vertical_9_16_480",
        label = "9:16 Reel",
        width = 480,
        height = 848,
        bitrateBps = 2_500_000,
        maxFps = DeviceTierDefaults.CONSTRAINED_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.VERTICAL_9_16,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_VERTICAL_9_16),
    ),
    VERTICAL_9_16_720(
        key = "vertical_9_16_720",
        label = "9:16 Reel",
        width = 720,
        height = 1280,
        bitrateBps = 6_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.VERTICAL_9_16,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_VERTICAL_9_16),
    ),
    VERTICAL_9_16_1008(
        key = "vertical_9_16_1008",
        label = "9:16 Reel",
        width = 1008,
        height = 1792,
        bitrateBps = 11_000_000,
        maxFps = DeviceTierDefaults.DEFAULT_VIDEO_MAX_FPS,
        aspectRatio = VideoAspectRatio.VERTICAL_9_16,
        labelRes = WorldHostBridge.stringRes(WorldStringKey.ENUM_VIDEO_RESOLUTION_VERTICAL_9_16),
    ),
    ;

    val pixelCount: Int
        get() = width * height

    companion object {
        fun byKey(key: String): VideoResolution? = entries.firstOrNull { it.key == key }

        fun maxForTier(deviceTier: DeviceTier): VideoResolution {
            val maxKey = DeviceTierDefaults.forTier(deviceTier).maxVideoPresetKey
            return byKey(maxKey) ?: if (deviceTier == DeviceTier.CONSTRAINED) SD_480P else FHD_1080P
        }

        /**
         * Returns the selectable [VideoResolution] presets for [deviceTier]: all landscape 16:9
         * tiers within the tier's pixel budget plus the highest-pixel preset within budget for
         * each social aspect ratio (`1:1 Square`, `4:5 Portrait`, `9:16 Reel`).
         */
        fun allowedForTier(deviceTier: DeviceTier): List<VideoResolution> {
            val maxPixels = maxForTier(deviceTier).pixelCount
            val landscape = entries
                .filter { it.aspectRatio == VideoAspectRatio.LANDSCAPE_16_9 && it.pixelCount <= maxPixels }
                .sortedBy { it.pixelCount }
            val social = listOf(
                VideoAspectRatio.SQUARE_1_1,
                VideoAspectRatio.PORTRAIT_4_5,
                VideoAspectRatio.VERTICAL_9_16,
            ).mapNotNull { aspect ->
                entries
                    .filter { it.aspectRatio == aspect && it.pixelCount <= maxPixels }
                    .maxByOrNull { it.pixelCount }
            }
            return landscape + social
        }

        /**
         * Clamp [resolution] to [maxPixels] while strictly preserving [resolution]'s
         * [VideoAspectRatio] whenever a lower-pixel preset exists in the same aspect family.
         */
        fun clampForPixelBudget(
            resolution: VideoResolution,
            maxPixels: Int,
        ): VideoResolution {
            if (resolution.pixelCount <= maxPixels) return resolution
            val sameAspect = entries.filter { it.aspectRatio == resolution.aspectRatio }
            return sameAspect
                .filter { it.pixelCount <= maxPixels }
                .maxByOrNull { it.pixelCount }
                ?: sameAspect.minByOrNull { it.pixelCount }
                ?: SD_480P
        }

        fun clampForTier(
            resolution: VideoResolution,
            deviceTier: DeviceTier,
        ): VideoResolution = clampForPixelBudget(resolution, maxForTier(deviceTier).pixelCount)

        fun clampForPolicyCap(
            resolution: VideoResolution,
            policyCap: VideoRecordingResolutionCap,
        ): VideoResolution = clampForPixelBudget(resolution, policyCap.width * policyCap.height)

        fun defaultForTier(deviceTier: DeviceTier): VideoResolution = clampForTier(HD_720P, deviceTier)
    }
}

/**
 * Lifecycle state of [ViewportVideoRecorder].
 */
enum class VideoRecordingState {
    IDLE,
    STARTING,
    RECORDING,
    ARMED_REPLAY,
    STOPPING,
    ERROR,
}

/**
 * Reason why an active video recording session stopped.
 */
enum class VideoStopReason {
    USER_STOPPED,
    BACKGROUNDED,
    SEVERE_THERMAL,
    LOW_STORAGE,
    MAX_DURATION_REACHED,
    MAX_FILE_SIZE_REACHED,
    ENCODER_ERROR,
    RENDERER_DESTROYED,
    DURATION_LIMIT,
    POWER_OR_THERMAL_POLICY,
}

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
) {
    val isRecording: Boolean
        get() = state == VideoRecordingState.RECORDING

    val isReplayArmed: Boolean
        get() = state == VideoRecordingState.ARMED_REPLAY

    val isBusy: Boolean
        get() = state == VideoRecordingState.STARTING || state == VideoRecordingState.STOPPING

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
    private val effectiveThresholdNanos: Long = (frameIntervalNanos - jitterToleranceNanos).coerceAtLeast(1L)

    var firstFrameNanos: Long = UNSET_NANOS
        private set

    var lastEncodedFrameNanos: Long = UNSET_NANOS
        private set

    var encodedFrameCount: Int = 0
        private set

    /**
     * Returns `true` if a frame arriving at [frameTimeNanos] should be rendered into the
     * encoder `SwapChain` without exceeding [targetFps].
     */
    fun shouldEncodeFrame(frameTimeNanos: Long): Boolean {
        if (frameTimeNanos <= 0L) return false
        if (lastEncodedFrameNanos == UNSET_NANOS) return true
        if (frameTimeNanos <= lastEncodedFrameNanos) return false
        return (frameTimeNanos - lastEncodedFrameNanos) >= effectiveThresholdNanos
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
 * Pure-JVM description of an AVC encoder's reported [MediaCodecInfo.VideoCapabilities].
 */
data class VideoEncoderCapabilityProfile(
    val codecName: String,
    val isHardwareAccelerated: Boolean,
    val widthAlignment: Int = 2,
    val heightAlignment: Int = 2,
    val supportsSize: (width: Int, height: Int) -> Boolean,
    val supportsSizeAndRate: (width: Int, height: Int, frameRate: Double) -> Boolean = { w, h, _ ->
        supportsSize(w, h)
    },
)

/**
 * Concrete encoder configuration attempt ordered by [VideoEncoderCapabilityNegotiator].
 */
data class VideoEncoderCandidate(
    val resolution: VideoResolution,
    val encodedWidth: Int,
    val encodedHeight: Int,
    val orientationHintDegrees: Int = 0,
    val targetFps: Int,
    val bitrateBps: Int,
    val codecName: String? = null,
    val isHardwareAccelerated: Boolean = true,
) {
    val isRotated: Boolean
        get() = orientationHintDegrees == 90 || orientationHintDegrees == 270

    val displayWidth: Int
        get() = if (isRotated) encodedHeight else encodedWidth

    val displayHeight: Int
        get() = if (isRotated) encodedWidth else encodedHeight
}

internal fun normalizeOrientationHintDegrees(degrees: Int): Int = when (((degrees % 360) + 360) % 360) {
    90 -> 90
    180 -> 180
    270 -> 270
    else -> 0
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

/**
 * Build a column-major 4x4 OpenGL/Filament perspective projection matrix for vertical [fovDegrees]
 * and [aspect] (`width / height`).
 */
internal fun buildPerspectiveProjectionMatrix(
    fovDegrees: Double,
    aspect: Double,
    near: Double,
    far: Double,
): DoubleArray {
    val safeAspect = aspect.takeIf { it.isFinite() && it > 1e-4 } ?: 1.0
    val safeNear = near.takeIf { it.isFinite() && it > 1e-5 } ?: 0.1
    val safeFar = far.takeIf { it.isFinite() && it > safeNear + 1e-4 } ?: (safeNear + 100.0)
    val f = 1.0 / tan(Math.toRadians(fovDegrees.coerceIn(1.0, 179.0)) * 0.5)
    val nf = 1.0 / (safeNear - safeFar)
    return doubleArrayOf(
        f / safeAspect,
        0.0,
        0.0,
        0.0,
        0.0,
        f,
        0.0,
        0.0,
        0.0,
        0.0,
        (safeFar + safeNear) * nf,
        -1.0,
        0.0,
        0.0,
        2.0 * safeFar * safeNear * nf,
        0.0,
    )
}

/**
 * Rotate a column-major 4x4 clip-space projection matrix 90° counter-clockwise (`x' = -y, y' = x`)
 * so a portrait frame rendered into a swapped landscape `(height, width)` buffer displays upright
 * without stretching when players apply `MediaMuxer.setOrientationHint(90)` (90° clockwise).
 */
internal fun rotateProjectionMatrix90Ccw(projection: DoubleArray): DoubleArray {
    val out = DoubleArray(16)
    for (col in 0 until 4) {
        val base = col * 4
        out[base + 0] = -projection[base + 1]
        out[base + 1] = projection[base + 0]
        out[base + 2] = projection[base + 2]
        out[base + 3] = projection[base + 3]
    }
    return out
}

/**
 * Compute the vertical FOV (in degrees) for the video swap-chain camera so recorded frames match
 * the center-crop framing shown by `computeCompositionOverlayCropRect` / `SnapshotCapture.computeCenterCropRect`.
 *
 * - When `videoAspect > displayAspect` (e.g. 16:9 or 1:1 video on a portrait viewport), the overlay
 *   crops top and bottom while keeping the full display width; reducing the vertical FOV to
 *   `2 * atan(tan(fov / 2) * (displayAspect / videoAspect))` preserves the display horizontal FOV
 *   and prevents regions hidden under the top/bottom mask scrim from entering the recording.
 * - When `videoAspect <= displayAspect`, the overlay crops left and right while keeping the full
 *   display height, which already matches `Camera.Fov.VERTICAL` with [displayFovDegrees].
 */
internal fun computeCenterCropVideoVerticalFovDegrees(
    displayFovDegrees: Double,
    displayAspect: Double,
    videoAspect: Double,
): Double {
    if (!displayFovDegrees.isFinite() ||
        !displayAspect.isFinite() ||
        !videoAspect.isFinite() ||
        displayAspect <= 0.0 ||
        videoAspect <= 0.0 ||
        videoAspect <= displayAspect
    ) {
        return displayFovDegrees
    }
    val safeFov = displayFovDegrees.coerceIn(1.0, 179.0)
    val halfFovRad = Math.toRadians(safeFov) * 0.5
    val adjustedFovRad = 2.0 * atan(tan(halfFovRad) * (displayAspect / videoAspect))
    return Math.toDegrees(adjustedFovRad)
}

/**
 * Pure-JVM frame-rendering helper used by [VideoSwapChainHandle.renderFrame] so rotated projection
 * setup and `finally`-block display viewport/camera restoration are directly unit-testable.
 */
internal inline fun renderVideoSwapChainFrame(
    fovDegrees: Float,
    displayWidth: Int,
    displayHeight: Int,
    displayAspect: Double,
    near: Float,
    far: Float,
    encodedWidth: Int,
    encodedHeight: Int,
    orientationHintDegrees: Int,
    customProjectionMatrix: DoubleArray?,
    noinline onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
    noinline onRestoreDisplayAspect: (() -> Unit)?,
    setViewport: (width: Int, height: Int) -> Unit,
    setVerticalProjection: (fovDegrees: Double, aspect: Double, near: Double, far: Double) -> Unit,
    setCustomProjection: (matrix: DoubleArray, near: Double, far: Double) -> Unit,
    beginFrame: () -> Boolean,
    render: () -> Unit,
    endFrame: () -> Unit,
): Boolean {
    val normalizedOrientation = normalizeOrientationHintDegrees(orientationHintDegrees)
    val isRotated90 = normalizedOrientation == 90
    val displayVideoWidth = if (isRotated90) encodedHeight else encodedWidth
    val displayVideoHeight = if (isRotated90) encodedWidth else encodedHeight
    val videoAspect = displayVideoWidth.toDouble() / displayVideoHeight.coerceAtLeast(1).toDouble()
    val videoFovDegrees = computeCenterCropVideoVerticalFovDegrees(
        displayFovDegrees = fovDegrees.toDouble(),
        displayAspect = displayAspect,
        videoAspect = videoAspect,
    )
    var rendered = false
    var preparedVideoAspect = false
    try {
        setViewport(encodedWidth, encodedHeight)
        if (customProjectionMatrix != null && customProjectionMatrix.size >= 16) {
            val adaptedProj = ArCoreCoordinateBridge.adaptProjectionForAspect(
                arProjection = customProjectionMatrix,
                displayAspect = displayAspect,
                targetAspect = videoAspect,
            )
            val finalProj = if (isRotated90) rotateProjectionMatrix90Ccw(adaptedProj) else adaptedProj
            setCustomProjection(finalProj, near.toDouble(), far.toDouble())
            onPrepareVideoAspect?.let { prepare ->
                prepare(videoAspect)
                preparedVideoAspect = true
            }
        } else if (isRotated90) {
            val uprightProj = buildPerspectiveProjectionMatrix(
                fovDegrees = videoFovDegrees,
                aspect = videoAspect,
                near = near.toDouble(),
                far = far.toDouble(),
            )
            setCustomProjection(rotateProjectionMatrix90Ccw(uprightProj), near.toDouble(), far.toDouble())
        } else {
            setVerticalProjection(
                videoFovDegrees,
                videoAspect,
                near.toDouble(),
                far.toDouble(),
            )
        }
        if (beginFrame()) {
            try {
                render()
                rendered = true
            } finally {
                endFrame()
            }
        }
    } finally {
        setViewport(displayWidth, displayHeight)
        if (customProjectionMatrix != null && customProjectionMatrix.size >= 16) {
            setCustomProjection(customProjectionMatrix, near.toDouble(), far.toDouble())
        } else {
            setVerticalProjection(
                fovDegrees.toDouble(),
                displayAspect,
                near.toDouble(),
                far.toDouble(),
            )
        }
        if (preparedVideoAspect) {
            onRestoreDisplayAspect?.invoke()
        }
    }
    return rendered
}

interface VideoSwapChainHandle {
    val filamentSwapChain: SwapChain?

    fun renderFrame(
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
        resolution: VideoResolution,
        customProjectionMatrix: DoubleArray? = null,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)? = null,
        onRestoreDisplayAspect: (() -> Unit)? = null,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)? = null,
    ): Boolean = renderFrameWithOrientation(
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
        encodedWidth = resolution.width,
        encodedHeight = resolution.height,
        orientationHintDegrees = 0,
        customProjectionMatrix = customProjectionMatrix,
        onPrepareVideoAspect = onPrepareVideoAspect,
        onRestoreDisplayAspect = onRestoreDisplayAspect,
        onRenderBackgroundPass = onRenderBackgroundPass,
    )

    fun renderFrame(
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
        resolution: VideoResolution,
        encodedWidth: Int,
        encodedHeight: Int,
        orientationHintDegrees: Int,
        customProjectionMatrix: DoubleArray? = null,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)? = null,
        onRestoreDisplayAspect: (() -> Unit)? = null,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)? = null,
    ): Boolean = renderFrameWithOrientation(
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
        encodedWidth = encodedWidth,
        encodedHeight = encodedHeight,
        orientationHintDegrees = orientationHintDegrees,
        customProjectionMatrix = customProjectionMatrix,
        onPrepareVideoAspect = onPrepareVideoAspect,
        onRestoreDisplayAspect = onRestoreDisplayAspect,
        onRenderBackgroundPass = onRenderBackgroundPass,
    )

    private fun renderFrameWithOrientation(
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
        encodedWidth: Int,
        encodedHeight: Int,
        orientationHintDegrees: Int,
        customProjectionMatrix: DoubleArray?,
        onPrepareVideoAspect: ((videoAspect: Double) -> Unit)?,
        onRestoreDisplayAspect: (() -> Unit)?,
        onRenderBackgroundPass: ((Renderer, Int, Int) -> Unit)?,
    ): Boolean {
        val sc = filamentSwapChain ?: return false
        val activeRenderer = renderer ?: return false
        val activeView = view ?: return false
        val activeCamera = camera ?: return false
        return renderVideoSwapChainFrame(
            fovDegrees = fovDegrees,
            displayWidth = displayWidth,
            displayHeight = displayHeight,
            displayAspect = displayAspect,
            near = near,
            far = far,
            encodedWidth = encodedWidth,
            encodedHeight = encodedHeight,
            orientationHintDegrees = orientationHintDegrees,
            customProjectionMatrix = customProjectionMatrix,
            onPrepareVideoAspect = onPrepareVideoAspect,
            onRestoreDisplayAspect = onRestoreDisplayAspect,
            setViewport = { width, height -> activeView.viewport = Viewport(0, 0, width, height) },
            setVerticalProjection = { fov, aspect, n, f ->
                activeCamera.setProjection(fov, aspect, n, f, Camera.Fov.VERTICAL)
            },
            setCustomProjection = { matrix, n, f ->
                activeCamera.setCustomProjection(matrix, n, f)
            },
            beginFrame = { activeRenderer.beginFrame(sc, frameTimeNanos) },
            render = {
                onRenderBackgroundPass?.invoke(activeRenderer, encodedWidth, encodedHeight)
                activeRenderer.render(activeView)
            },
            endFrame = { activeRenderer.endFrame() },
        )
    }

    fun destroy(flushAfter: Boolean): Boolean
}

/**
 * Bounded teardown helper for a video encoder Filament [SwapChain].
 *
 * Probes the Filament backend with [flushAndWait] before invoking [destroySwapChain], and
 * optionally again afterward when [flushAfter] is `true`. Returns `true` only when every required
 * flush and [destroySwapChain] completed without timing out or throwing; callers MUST skip
 * `Surface.release()` when this returns `false` so Filament's backend thread never dereferences a
 * freed `ANativeWindow`.
 */
inline fun destroyVideoSwapChainBounded(
    timeoutNanos: Long,
    flushAfter: Boolean,
    flushAndWait: (Long) -> Boolean,
    destroySwapChain: () -> Unit,
    onTimeout: (stage: String) -> Unit = {},
): Boolean {
    val preFlushed = runCatching { flushAndWait(timeoutNanos) }.getOrDefault(false)
    if (!preFlushed) {
        onTimeout("pre-destroy")
        return false
    }
    val destroyed = runCatching { destroySwapChain() }.isSuccess
    if (!destroyed) {
        return false
    }
    if (flushAfter) {
        val postFlushed = runCatching { flushAndWait(timeoutNanos) }.getOrDefault(false)
        if (!postFlushed) {
            onTimeout("post-destroy")
            return false
        }
    }
    return true
}

data class VideoEncoderSession(
    val codec: VideoCodecHandle,
    val surface: VideoSurfaceHandle,
    val swapChain: VideoSwapChainHandle,
    val muxer: VideoMuxerHandle? = null,
    val tempFile: File? = null,
    val audioCodec: AudioCodecHandle? = null,
    val negotiatedResolution: VideoResolution? = null,
    val encodedWidth: Int = 0,
    val encodedHeight: Int = 0,
    val orientationHintDegrees: Int = 0,
    val bitrateBps: Int = 0,
)

interface VideoRecordingBackend {
    fun buildEncoderCandidates(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int = resolution.bitrateBps,
        allowRotationFallback: Boolean = true,
    ): List<VideoEncoderCandidate> = VideoEncoderCapabilityNegotiator.buildFallbackCandidates(
        requestedResolution = resolution,
        requestedBitrateBps = bitrateBps,
        targetFps = targetFps,
        allowRotationFallback = allowRotationFallback,
    )

    fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int = resolution.bitrateBps,
    ): VideoEncoderSession

    fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int = resolution.bitrateBps,
        includeAudio: Boolean,
    ): VideoEncoderSession = createSession(resolution, targetFps, cacheDir, bitrateBps)

    fun createSession(
        candidate: VideoEncoderCandidate,
        cacheDir: File,
        includeAudio: Boolean,
    ): VideoEncoderSession = createSession(
        resolution = candidate.resolution,
        targetFps = candidate.targetFps,
        cacheDir = cacheDir,
        bitrateBps = candidate.bitrateBps,
        includeAudio = includeAudio,
    )

    /**
     * Create an in-memory replay encoder session without opening a [MediaMuxer] or touching disk.
     */
    fun createReplaySession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int = resolution.bitrateBps,
        includeAudio: Boolean = false,
    ): VideoEncoderSession = throw UnsupportedOperationException("Replay session not supported by backend")

    fun createReplaySession(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean = false,
    ): VideoEncoderSession = createReplaySession(
        resolution = candidate.resolution,
        targetFps = candidate.targetFps,
        bitrateBps = candidate.bitrateBps,
        includeAudio = includeAudio,
    )

    /**
     * Open a [VideoMuxerHandle] targeting [file] when flushing an Instant Replay snapshot to MP4.
     */
    fun createMuxerForFile(file: File): VideoMuxerHandle = throw UnsupportedOperationException("Muxer creation not supported by backend")
}

private class AndroidVideoRecordingBackend(
    private val engine: Engine,
    private val iFrameIntervalSeconds: Int,
    private val swapChainFlushTimeoutNs: Long,
    private val capabilityProfilesProvider: () -> List<VideoEncoderCapabilityProfile> =
        VideoEncoderCapabilityNegotiator::queryAvcEncoderProfiles,
) : VideoRecordingBackend {
    override fun buildEncoderCandidates(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        allowRotationFallback: Boolean,
    ): List<VideoEncoderCandidate> = VideoEncoderCapabilityNegotiator.buildCandidates(
        requestedResolution = resolution,
        requestedBitrateBps = bitrateBps,
        targetFps = targetFps,
        profiles = capabilityProfilesProvider(),
        allowRotationFallback = allowRotationFallback,
    )

    override fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int,
    ): VideoEncoderSession = createSession(
        resolution = resolution,
        targetFps = targetFps,
        cacheDir = cacheDir,
        bitrateBps = bitrateBps,
        includeAudio = false,
    )

    override fun createSession(
        resolution: VideoResolution,
        targetFps: Int,
        cacheDir: File,
        bitrateBps: Int,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSession(
        resolution = resolution,
        targetFps = targetFps,
        bitrateBps = bitrateBps,
        includeAudio = includeAudio,
        cacheDir = cacheDir,
    )

    override fun createSession(
        candidate: VideoEncoderCandidate,
        cacheDir: File,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSessionForCandidate(
        candidate = candidate,
        includeAudio = includeAudio,
        cacheDir = cacheDir,
    )

    override fun createReplaySession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSession(
        resolution = resolution,
        targetFps = targetFps,
        bitrateBps = bitrateBps,
        includeAudio = includeAudio,
        cacheDir = null,
    )

    override fun createReplaySession(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean,
    ): VideoEncoderSession = createEncoderSessionForCandidate(
        candidate = candidate,
        includeAudio = includeAudio,
        cacheDir = null,
    )

    override fun createMuxerForFile(file: File): VideoMuxerHandle = wrapMuxer(
        MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
    )

    private fun createEncoderSession(
        resolution: VideoResolution,
        targetFps: Int,
        bitrateBps: Int,
        includeAudio: Boolean,
        cacheDir: File?,
    ): VideoEncoderSession {
        val candidates = buildEncoderCandidates(
            resolution = resolution,
            targetFps = targetFps,
            bitrateBps = bitrateBps,
            allowRotationFallback = true,
        )
        var lastError: Exception? = null
        for ((index, candidate) in candidates.withIndex()) {
            try {
                return createEncoderSessionForCandidate(
                    candidate = candidate,
                    includeAudio = includeAudio,
                    cacheDir = cacheDir,
                )
            } catch (e: MediaCodec.CodecException) {
                lastError = e
                val _ = Log.w(
                    TAG,
                    "AVC encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees} codec=${candidate.codecName ?: "default"}) failed with CodecException; trying next fallback: ${e.message}",
                )
            } catch (e: IllegalArgumentException) {
                lastError = e
                val _ = Log.w(
                    TAG,
                    "AVC encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees} codec=${candidate.codecName ?: "default"}) rejected with IllegalArgumentException; trying next fallback: ${e.message}",
                )
            }
        }
        throw lastError ?: IllegalStateException("No supported AVC encoder candidate for ${resolution.key}")
    }

    private fun createEncoderSessionForCandidate(
        candidate: VideoEncoderCandidate,
        includeAudio: Boolean,
        cacheDir: File?,
    ): VideoEncoderSession {
        var codec: MediaCodec? = null
        var audioCodec: MediaCodec? = null
        var inputSurface: Surface? = null
        var swapChain: SwapChain? = null
        var muxer: MediaMuxer? = null
        var tempFile: File? = null
        try {
            val orientationHint = normalizeOrientationHintDegrees(candidate.orientationHintDegrees)
            val format = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC,
                candidate.encodedWidth,
                candidate.encodedHeight,
            ).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, candidate.bitrateBps)
                setInteger(MediaFormat.KEY_FRAME_RATE, candidate.targetFps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSeconds)
            }
            codec = if (candidate.codecName != null) {
                MediaCodec.createByCodecName(candidate.codecName)
            } else {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            if (includeAudio) {
                audioCodec = tryCreateAacAudioEncoder()
            }

            if (cacheDir != null) {
                tempFile = File.createTempFile(
                    ViewportVideoRecorder.TEMP_CLIP_PREFIX,
                    ViewportVideoRecorder.TEMP_CLIP_SUFFIX,
                    cacheDir,
                )
                ViewportVideoRecorder.registerActiveTempFile(tempFile)
                muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                    setOrientationHint(orientationHint)
                }
            }
            swapChain = engine.createSwapChain(inputSurface, SwapChainFlags.CONFIG_DEFAULT)

            val createdCodec = codec
            val createdAudioCodec = audioCodec
            val createdSurface = inputSurface
            val createdSwapChain = swapChain
            val createdMuxer = muxer
            val createdTempFile = tempFile
            return VideoEncoderSession(
                codec = object : VideoCodecHandle {
                    override fun dequeueOutputBuffer(
                        bufferInfo: MediaCodec.BufferInfo,
                        timeoutUs: Long,
                    ): Int = createdCodec.dequeueOutputBuffer(bufferInfo, timeoutUs)

                    override val outputFormat: MediaFormat
                        get() = createdCodec.outputFormat

                    override fun getOutputBuffer(index: Int): ByteBuffer? = createdCodec.getOutputBuffer(index)

                    override fun releaseOutputBuffer(
                        index: Int,
                        render: Boolean,
                    ) {
                        createdCodec.releaseOutputBuffer(index, render)
                    }

                    override fun signalEndOfInputStream() {
                        createdCodec.signalEndOfInputStream()
                    }

                    override fun stop() {
                        createdCodec.stop()
                    }

                    override fun release() {
                        createdCodec.release()
                    }
                },
                surface = object : VideoSurfaceHandle {
                    override fun release() {
                        createdSurface.release()
                    }
                },
                swapChain = object : VideoSwapChainHandle {
                    override val filamentSwapChain: SwapChain = createdSwapChain

                    override fun destroy(flushAfter: Boolean): Boolean = destroyVideoSwapChainBounded(
                        timeoutNanos = swapChainFlushTimeoutNs,
                        flushAfter = flushAfter,
                        flushAndWait = { ns -> engine.flushAndWait(ns) },
                        destroySwapChain = { engine.destroySwapChain(createdSwapChain) },
                        onTimeout = { stage ->
                            val _ = Log.w(
                                TAG,
                                "Filament engine.flushAndWait($swapChainFlushTimeoutNs ns) timed out during video SwapChain destroy ($stage); abandoning SwapChain and retaining input Surface",
                            )
                        },
                    )
                },
                muxer = createdMuxer?.let(::wrapMuxer),
                tempFile = createdTempFile,
                audioCodec = createdAudioCodec?.let { ac ->
                    object : AudioCodecHandle {
                        override fun dequeueInputBuffer(timeoutUs: Long): Int = ac.dequeueInputBuffer(timeoutUs)

                        override fun getInputBuffer(index: Int): ByteBuffer? = ac.getInputBuffer(index)

                        override fun queueInputBuffer(
                            index: Int,
                            offset: Int,
                            size: Int,
                            presentationTimeUs: Long,
                            flags: Int,
                        ) {
                            ac.queueInputBuffer(index, offset, size, presentationTimeUs, flags)
                        }

                        override fun dequeueOutputBuffer(
                            bufferInfo: MediaCodec.BufferInfo,
                            timeoutUs: Long,
                        ): Int = ac.dequeueOutputBuffer(bufferInfo, timeoutUs)

                        override val outputFormat: MediaFormat
                            get() = ac.outputFormat

                        override fun getOutputBuffer(index: Int): ByteBuffer? = ac.getOutputBuffer(index)

                        override fun releaseOutputBuffer(
                            index: Int,
                            render: Boolean,
                        ) {
                            ac.releaseOutputBuffer(index, render)
                        }

                        override fun stop() {
                            ac.stop()
                        }

                        override fun release() {
                            ac.release()
                        }
                    }
                },
                negotiatedResolution = candidate.resolution,
                encodedWidth = candidate.encodedWidth,
                encodedHeight = candidate.encodedHeight,
                orientationHintDegrees = orientationHint,
                bitrateBps = candidate.bitrateBps,
            )
        } catch (e: Exception) {
            val createdSwapChain = swapChain
            val canReleaseSurface = if (createdSwapChain != null) {
                destroyVideoSwapChainBounded(
                    timeoutNanos = swapChainFlushTimeoutNs,
                    flushAfter = true,
                    flushAndWait = { ns -> engine.flushAndWait(ns) },
                    destroySwapChain = { engine.destroySwapChain(createdSwapChain) },
                    onTimeout = { stage ->
                        val _ = Log.w(
                            TAG,
                            "Filament engine.flushAndWait($swapChainFlushTimeoutNs ns) timed out during video setup cleanup ($stage); abandoning SwapChain and retaining input Surface",
                        )
                    },
                )
            } else {
                true
            }
            codec?.let { c ->
                val _ = runCatching { c.stop() }
                val _ = runCatching { c.release() }
            }
            audioCodec?.let { ac ->
                val _ = runCatching { ac.stop() }
                val _ = runCatching { ac.release() }
            }
            if (canReleaseSurface) {
                inputSurface?.let { s -> val _ = runCatching { s.release() } }
            }
            muxer?.let { m -> val _ = runCatching { m.release() } }
            tempFile?.let { f ->
                ViewportVideoRecorder.unregisterActiveTempFile(f)
                val _ = runCatching { f.delete() }
            }
            throw e
        }
    }

    private fun wrapMuxer(muxer: MediaMuxer): VideoMuxerHandle = object : VideoMuxerHandle {
        override fun setOrientationHint(degrees: Int) {
            muxer.setOrientationHint(normalizeOrientationHintDegrees(degrees))
        }

        override fun addTrack(format: MediaFormat): Int = muxer.addTrack(format)

        override fun start() {
            muxer.start()
        }

        override fun writeSampleData(
            trackIndex: Int,
            byteBuf: ByteBuffer,
            bufferInfo: MediaCodec.BufferInfo,
        ) {
            muxer.writeSampleData(trackIndex, byteBuf, bufferInfo)
        }

        override fun stop() {
            muxer.stop()
        }

        override fun release() {
            muxer.release()
        }
    }

    private fun tryCreateAacAudioEncoder(): MediaCodec? {
        var ac: MediaCodec? = null
        return try {
            val audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                ViewportVideoRecorder.AUDIO_SAMPLE_RATE_HZ,
                ViewportVideoRecorder.AUDIO_CHANNEL_COUNT,
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, ViewportVideoRecorder.AUDIO_BITRATE_BPS)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, ViewportVideoRecorder.AUDIO_MAX_INPUT_BYTES)
            }
            ac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            ac.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            ac.start()
            ac
        } catch (e: Exception) {
            val _ = Log.w(
                TAG,
                "AAC audio encoder init failed; falling back to video-only recording: ${e.message}",
                e,
            )
            ac?.let { failed ->
                val _ = runCatching { failed.stop() }
                val _ = runCatching { failed.release() }
            }
            null
        }
    }

    companion object {
        private const val TAG = "ViewportVideoRecorder"
    }
}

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
    private val backend: VideoRecordingBackend,
    worker: ExecutorService? = null,
    private val _state: MutableStateFlow<VideoRecordingSnapshot> = MutableStateFlow(
        VideoRecordingSnapshot(resolution = VideoResolution.defaultForTier(deviceTier)),
    ),
    private val maxDurationMs: Long = DeviceTierDefaults.forTier(deviceTier).videoMaxDurationMs,
    private val maxTempFileBytes: Long = DeviceTierDefaults.forTier(deviceTier).videoMaxTempFileBytes,
    private val minFreeDiskBytes: Long = DeviceTierDefaults.forTier(deviceTier).videoMinFreeDiskMb.toLong() * BYTES_PER_MIB,
    private val freeDiskBytesProvider: (File) -> Long = { dir -> defaultAvailableDiskBytes(context.applicationContext, dir) },
    private val dispatchAutoStop: ((() -> Unit) -> Unit)? = null,
    private val audioTapProvider: VideoAudioPcmTapProvider? = null,
    private val clockNanos: () -> Long = System::nanoTime,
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

    private data class PendingMuxerSample(
        val isAudio: Boolean,
        val bytes: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int,
    )

    private class RecordingResources(
        val codec: VideoCodecHandle,
        val surface: VideoSurfaceHandle,
        val muxer: VideoMuxerHandle?,
        val tempFile: File?,
        val audioCodec: AudioCodecHandle? = null,
        val audioTap: VideoAudioPcmTap? = null,
        clockOriginNanos: Long = 0L,
        val replayBuffer: GopReplayRingBuffer? = null,
        val encodedWidth: Int = 0,
        val encodedHeight: Int = 0,
        val orientationHintDegrees: Int = 0,
    ) {
        val isReplayMode: Boolean
            get() = replayBuffer != null

        val isRotatedEncoding: Boolean
            get() = orientationHintDegrees == 90 || orientationHintDegrees == 270

        fun displayWidthFor(resolution: VideoResolution): Int = when {
            encodedWidth <= 0 || encodedHeight <= 0 -> resolution.width
            isRotatedEncoding -> encodedHeight
            else -> encodedWidth
        }

        fun displayHeightFor(resolution: VideoResolution): Int = when {
            encodedWidth <= 0 || encodedHeight <= 0 -> resolution.height
            isRotatedEncoding -> encodedWidth
            else -> encodedHeight
        }

        @Volatile var videoOutputFormat: MediaFormat? = null

        @Volatile var audioOutputFormat: MediaFormat? = null
        private val mediaLock = Any()
        private val mediaReleased = AtomicBoolean(false)
        private val tempFileDeleted = AtomicBoolean(false)
        val sessionEosSeen = AtomicBoolean(false)
        val videoEosSeen = AtomicBoolean(false)
        val audioEosSeen = AtomicBoolean(audioCodec == null)
        val audioInputEosQueued = AtomicBoolean(audioCodec == null)
        val sessionFaulted = AtomicBoolean(false)
        val videoTimestampNormalizer = VideoTimestampNormalizer(clockOriginNanos)
        val audioFramePacer = if (audioCodec != null) {
            AudioFramePacer(
                sampleRateHz = audioTap?.sampleRateHz ?: AUDIO_SAMPLE_RATE_HZ,
                channelCount = audioTap?.channelCount ?: AUDIO_CHANNEL_COUNT,
                clockOriginNanos = clockOriginNanos,
            )
        } else {
            null
        }
        val audioScratch = if (audioCodec != null) ShortArray(AUDIO_FEED_FRAMES * AUDIO_CHANNEL_COUNT) else null
        var pendingAudioFrames: Int = 0
        var pendingAudioPtsUs: Long = 0L
        val pendingSamples = ArrayList<PendingMuxerSample>()
        var lastAudioPtsUs: Long = Long.MIN_VALUE
        var writtenBytes: Long = 0L

        @Volatile var faultMessage: String? = null

        @Volatile var allowSurfaceRelease: Boolean = true

        val hasAudio: Boolean
            get() = audioCodec != null

        fun signalEndOfInputStreamIfActive() {
            synchronized(mediaLock) {
                if (mediaReleased.get()) return
                val _ = runCatching { codec.signalEndOfInputStream() }
            }
        }

        fun releaseMediaOnce(
            isMuxerStarted: () -> Boolean,
            onMuxerStateReset: () -> Unit,
            releaseSurface: Boolean = true,
        ) {
            synchronized(mediaLock) {
                if (!mediaReleased.compareAndSet(false, true)) return
                audioTap?.let { tap -> val _ = runCatching { tap.close() } }
                val _ = runCatching { codec.stop() }
                val _ = runCatching { codec.release() }
                audioCodec?.let { ac ->
                    val _ = runCatching { ac.stop() }
                    val _ = runCatching { ac.release() }
                }
                if (releaseSurface && allowSurfaceRelease) {
                    val _ = runCatching { surface.release() }
                }
                val activeMuxer = muxer
                if (activeMuxer != null) {
                    if (isMuxerStarted()) {
                        val _ = runCatching { activeMuxer.stop() }
                    }
                    val _ = runCatching { activeMuxer.release() }
                }
                pendingSamples.clear()
                replayBuffer?.clear()
                onMuxerStateReset()
            }
        }

        fun deleteTempFileOnce() {
            val file = tempFile ?: return
            if (!tempFileDeleted.compareAndSet(false, true)) return
            unregisterActiveTempFile(file)
            val _ = runCatching { file.delete() }
        }
    }

    private data class PendingFaultCleanup(
        val resources: RecordingResources,
        val muxerStarted: Boolean,
    )

    private val appContext: Context = context.applicationContext
    private val stateMachine = VideoRecorderStateMachine()
    private val effectiveTargetFps: Int = minOf(
        targetFps.coerceAtLeast(1),
        DeviceTierDefaults.forTier(deviceTier).videoMaxFps,
    )
    private val framePacer = VideoFramePacer(targetFps = effectiveTargetFps)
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
    private val savingReplay = AtomicBoolean(false)
    private val resourceLock = Any()
    val state: StateFlow<VideoRecordingSnapshot> = _state.asStateFlow()

    @Volatile private var activeSwapChain: VideoSwapChainHandle? = null

    @Volatile private var activeResources: RecordingResources? = null

    private val pendingFaultCleanups = ArrayList<PendingFaultCleanup>()
    private val hasPendingFaultCleanup = AtomicBoolean(false)
    private var swapChainDestroying: Boolean = false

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

    @Volatile private var activeMetadata: SnapshotMetadata? = null

    @Volatile private var drainFuture: Future<*>? = null

    private val drainShouldStop = AtomicBoolean(false)
    private val eosSeen = AtomicBoolean(false)
    private val workerFaulted = AtomicBoolean(false)
    private val pendingAutoStopReason = AtomicReference<VideoStopReason?>(null)

    @Volatile private var muxerStarted: Boolean = false

    @Volatile private var videoTrackIndex: Int = -1

    @Volatile private var audioTrackIndex: Int = -1

    @Volatile private var lastUiElapsedUpdateNanos: Long = 0L

    @Volatile private var lastStorageCheckNanos: Long = 0L

    @Volatile var activeMaxDurationMs: Long = VideoRecordingPolicy.FULL_MAX_DURATION_MS
        private set

    @Volatile var activeLowStorageStopFloorBytes: Long = VideoRecordingPolicy.MIN_ACTIVE_FREE_STORAGE_BYTES
        private set

    @Volatile var activeReplayBufferMaxBytes: Long = VideoRecordingPolicy.FULL_REPLAY_BUFFER_BYTES
        private set

    @Volatile var activeReplayWindowSeconds: Int = VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS
        private set

    /** Elapsed recording duration in milliseconds at [nowNanos], or `0L` before the first frame. */
    fun currentElapsedMs(nowNanos: Long): Long = framePacer.elapsedMs(nowNanos)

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
    ): Boolean {
        if (!stateMachine.beginStart()) return false
        val priorSwapChainDestroyed = destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        drainPendingFaultResources(runSynchronously = true, releaseSurface = priorSwapChainDestroyed)
        val effectiveResolution = VideoResolution.clampForTier(resolution, deviceTier)
        val effectiveBitrateBps = bitrateBps.coerceIn(MIN_BITRATE_BPS, effectiveResolution.bitrateBps)
        val effectiveFps = minOf(framePacer.targetFps, effectiveResolution.maxFps)
        val effectiveMaxDurationMs = when {
            this.maxDurationMs > 0L && maxDurationMs > 0L -> minOf(this.maxDurationMs, maxDurationMs)
            maxDurationMs > 0L -> maxDurationMs
            else -> this.maxDurationMs
        }
        val effectiveMinFreeBytes = maxOf(minFreeDiskBytes, minFreeStorageBytes)
        val requestAudio = audioMode == VideoAudioMode.WORLD_AUDIO
        framePacer.reset()
        activeResolution = effectiveResolution
        activeBitrateBps = effectiveBitrateBps
        activeEncodedWidth = effectiveResolution.width
        activeEncodedHeight = effectiveResolution.height
        activeOrientationHintDegrees = 0
        activeMetadata = metadata
        activeMaxDurationMs = effectiveMaxDurationMs.coerceAtLeast(0L)
        activeLowStorageStopFloorBytes = lowStorageStopFloorBytes.coerceAtLeast(0L)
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
            )
        }

        val cacheDir = appContext.cacheDir
        val availableBytes = runCatching { freeDiskBytesProvider(cacheDir) }.getOrDefault(0L)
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
            return false
        }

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
                    session = backend.createSession(
                        candidate = candidate,
                        cacheDir = cacheDir,
                        includeAudio = requestAudio,
                    )
                    chosenCandidate = candidate
                    break
                } catch (e: MediaCodec.CodecException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "Video start candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with CodecException; trying fallback: ${e.message}",
                    )
                } catch (e: IllegalArgumentException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "Video start candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with IllegalArgumentException; trying fallback: ${e.message}",
                    )
                }
            }
            val createdSession = session
                ?: throw (lastConfigureError ?: IllegalStateException("No supported AVC encoder candidate for ${effectiveResolution.key}"))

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

            createdSession.tempFile?.let { registerActiveTempFile(it) }
            val activeAudioCodec = createdSession.audioCodec
            if (requestAudio && activeAudioCodec == null) {
                val _ = Log.w(TAG, "World audio requested but AAC encoder unavailable; recording video-only clip")
            }
            if (activeAudioCodec != null) {
                openedAudioTap = runCatching { audioTapProvider?.openTap() }
                    .onFailure { err ->
                        val _ = Log.w(TAG, "Failed to open world audio PCM tap; pacing silence: ${err.message}")
                    }
                    .getOrNull()
            }
            val clockOriginNanos = clockNanos()
            resources = RecordingResources(
                codec = createdSession.codec,
                surface = createdSession.surface,
                muxer = createdSession.muxer,
                tempFile = createdSession.tempFile,
                audioCodec = activeAudioCodec,
                audioTap = openedAudioTap,
                clockOriginNanos = clockOriginNanos,
                encodedWidth = negotiatedEncodedWidth,
                encodedHeight = negotiatedEncodedHeight,
                orientationHintDegrees = negotiatedOrientationHint,
            )

            synchronized(resourceLock) {
                activeSwapChain = createdSession.swapChain
                activeResources = resources
            }

            val startedOk = stateMachine.markStarted()
            if (!startedOk) {
                throw IllegalStateException("Recorder state machine rejected transition to RECORDING")
            }

            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.RECORDING,
                    resolution = negotiatedResolution,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    errorMessage = null,
                    orientationHintDegrees = negotiatedOrientationHint,
                    encodedWidth = negotiatedEncodedWidth,
                    encodedHeight = negotiatedEncodedHeight,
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
                    isMuxerStarted = { muxerStarted },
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
            val message = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_INIT_FAILED)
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
        if (!stateMachine.beginArmReplay()) return false
        val priorSwapChainDestroyed = destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        drainPendingFaultResources(runSynchronously = true, releaseSurface = priorSwapChainDestroyed)
        val effectiveResolution = VideoResolution.clampForTier(resolution, deviceTier)
        val effectiveBitrateBps = bitrateBps.coerceIn(MIN_BITRATE_BPS, effectiveResolution.bitrateBps)
        val effectiveFps = minOf(framePacer.targetFps, effectiveResolution.maxFps)
        val effectiveWindowSeconds = windowSeconds.coerceIn(
            VideoRecordingPolicy.MIN_REPLAY_WINDOW_SECONDS,
            VideoRecordingPolicy.MAX_REPLAY_WINDOW_SECONDS,
        )
        val effectiveMaxBufferBytes = maxBufferBytes.coerceIn(1L, VideoRecordingPolicy.FULL_REPLAY_BUFFER_BYTES)
        val requestAudio = audioMode == VideoAudioMode.WORLD_AUDIO
        framePacer.reset()
        activeResolution = effectiveResolution
        activeBitrateBps = effectiveBitrateBps
        activeEncodedWidth = effectiveResolution.width
        activeEncodedHeight = effectiveResolution.height
        activeOrientationHintDegrees = 0
        activeMetadata = null
        activeMaxDurationMs = 0L
        activeLowStorageStopFloorBytes = lowStorageStopFloorBytes.coerceAtLeast(0L)
        activeReplayBufferMaxBytes = effectiveMaxBufferBytes
        activeReplayWindowSeconds = effectiveWindowSeconds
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
            cur.copy(
                state = VideoRecordingState.STARTING,
                resolution = effectiveResolution,
                elapsedMs = 0L,
                encodedFrames = 0,
                lastStopReason = null,
                lastBlockReason = null,
                errorMessage = null,
                replayWindowSeconds = effectiveWindowSeconds,
                replayBufferedMs = 0L,
                replayBufferedBytes = 0L,
                orientationHintDegrees = 0,
                encodedWidth = effectiveResolution.width,
                encodedHeight = effectiveResolution.height,
            )
        }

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
                    session = backend.createReplaySession(
                        candidate = candidate,
                        includeAudio = requestAudio,
                    )
                    chosenCandidate = candidate
                    break
                } catch (e: MediaCodec.CodecException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "Replay encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with CodecException; trying fallback: ${e.message}",
                    )
                } catch (e: IllegalArgumentException) {
                    lastConfigureError = e
                    val _ = Log.w(
                        TAG,
                        "Replay encoder candidate ${index + 1}/${candidates.size} (${candidate.encodedWidth}x${candidate.encodedHeight} rot=${candidate.orientationHintDegrees}) failed with IllegalArgumentException; trying fallback: ${e.message}",
                    )
                }
            }
            val createdSession = session
                ?: throw (lastConfigureError ?: IllegalStateException("No supported AVC replay encoder candidate for ${effectiveResolution.key}"))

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

            val activeAudioCodec = createdSession.audioCodec
            if (requestAudio && activeAudioCodec == null) {
                val _ = Log.w(TAG, "World audio requested for replay but AAC encoder unavailable; buffering video-only")
            }
            if (activeAudioCodec != null) {
                openedAudioTap = runCatching { audioTapProvider?.openTap() }
                    .onFailure { err ->
                        val _ = Log.w(TAG, "Failed to open world audio PCM tap for replay: ${err.message}")
                    }
                    .getOrNull()
            }
            val clockOriginNanos = clockNanos()
            val ringBuffer = GopReplayRingBuffer(
                windowSeconds = effectiveWindowSeconds,
                maxBytes = effectiveMaxBufferBytes,
            )
            resources = RecordingResources(
                codec = createdSession.codec,
                surface = createdSession.surface,
                muxer = null,
                tempFile = null,
                audioCodec = activeAudioCodec,
                audioTap = openedAudioTap,
                clockOriginNanos = clockOriginNanos,
                replayBuffer = ringBuffer,
                encodedWidth = negotiatedEncodedWidth,
                encodedHeight = negotiatedEncodedHeight,
                orientationHintDegrees = negotiatedOrientationHint,
            )

            synchronized(resourceLock) {
                activeSwapChain = createdSession.swapChain
                activeResources = resources
            }

            if (!stateMachine.markReplayArmed()) {
                throw IllegalStateException("Recorder state machine rejected transition to ARMED_REPLAY")
            }

            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ARMED_REPLAY,
                    resolution = negotiatedResolution,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    errorMessage = null,
                    replayWindowSeconds = effectiveWindowSeconds,
                    replayBufferedMs = 0L,
                    replayBufferedBytes = 0L,
                    orientationHintDegrees = negotiatedOrientationHint,
                    encodedWidth = negotiatedEncodedWidth,
                    encodedHeight = negotiatedEncodedHeight,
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
                    isMuxerStarted = { false },
                    onMuxerStateReset = ::resetMuxerTrackState,
                    releaseSurface = swapChainDestroyed,
                )
            } else {
                openedAudioTap?.let { tap -> val _ = runCatching { tap.close() } }
                if (session != null) {
                    val sessionSwapChainDestroyed = runCatching {
                        session.swapChain.destroy(flushAfter = true)
                    }.getOrDefault(false)
                    val _ = runCatching { session.codec.stop() }
                    val _ = runCatching { session.codec.release() }
                    session.audioCodec?.let { ac ->
                        val _ = runCatching { ac.stop() }
                        val _ = runCatching { ac.release() }
                    }
                    if (sessionSwapChainDestroyed) {
                        val _ = runCatching { session.surface.release() }
                    }
                }
            }
            clearActiveWorkerHandles()
            val message = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_REPLAY_ENCODER_INIT_FAILED)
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
    ): ReplayMicroVideoClip? {
        if (stateMachine.state != VideoRecordingState.ARMED_REPLAY) return null
        val resources = synchronized(resourceLock) { activeResources } ?: return null
        val ringBuffer = resources.replayBuffer ?: return null
        val videoFormat = resources.videoOutputFormat ?: return null
        val audioFormat = resources.audioOutputFormat
        val clampedDurationMs = trailingDurationMs.coerceIn(MIN_MOTION_PHOTO_DURATION_MS, MAX_MOTION_PHOTO_DURATION_MS)
        val snapshot = ringBuffer.snapshotTrailingRebased(clampedDurationMs)
        if (snapshot.isEmpty) return null

        val resolution = activeResolution
        val orientationHintDegrees = resources.orientationHintDegrees
        val displayWidth = resources.displayWidthFor(resolution)
        val displayHeight = resources.displayHeightFor(resolution)
        var tempFile: File? = null
        var muxer: VideoMuxerHandle? = null
        var localMuxerStarted = false
        return try {
            tempFile = File.createTempFile(TEMP_MOTION_PREFIX, TEMP_CLIP_SUFFIX, appContext.cacheDir)
            registerActiveTempFile(tempFile)
            muxer = backend.createMuxerForFile(tempFile)
            muxer.setOrientationHint(orientationHintDegrees)
            val vTrack = muxer.addTrack(videoFormat)
            val aTrack = if (audioFormat != null && snapshot.audioSamples.isNotEmpty()) {
                muxer.addTrack(audioFormat)
            } else {
                -1
            }
            muxer.start()
            localMuxerStarted = true

            val bufferInfo = MediaCodec.BufferInfo()
            for (sample in snapshot.videoSamples) {
                bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                muxer.writeSampleData(vTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
            }
            if (aTrack >= 0) {
                for (sample in snapshot.audioSamples) {
                    bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                    muxer.writeSampleData(aTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
                }
            }
            muxer.stop()
            localMuxerStarted = false
            muxer.release()
            muxer = null

            val mp4Bytes = tempFile.readBytes()
            if (mp4Bytes.isEmpty()) return null
            val durationMs = snapshot.durationMs.coerceAtLeast(framePacer.frameIntervalNanos / VideoFramePacer.NANOS_PER_MILLI)
            val presentationTimestampUs = snapshot.videoSamples.last().presentationTimeUs
            ReplayMicroVideoClip(
                mp4Bytes = mp4Bytes,
                durationMs = durationMs,
                presentationTimestampUs = presentationTimestampUs,
                width = displayWidth,
                height = displayHeight,
            )
        } catch (_: Exception) {
            null
        } finally {
            if (muxer != null) {
                if (localMuxerStarted) {
                    val _ = runCatching { muxer.stop() }
                }
                val _ = runCatching { muxer.release() }
            }
            tempFile?.let { file ->
                unregisterActiveTempFile(file)
                val _ = runCatching { file.delete() }
            }
        }
    }

    private fun flushReplaySnapshotOnWorker(
        snapshot: ReplayBufferSnapshot,
        videoFormat: MediaFormat,
        audioFormat: MediaFormat?,
        metadata: SnapshotMetadata?,
        resolution: VideoResolution,
        orientationHintDegrees: Int,
        displayWidth: Int,
        displayHeight: Int,
    ) {
        var tempFile: File? = null
        var muxer: VideoMuxerHandle? = null
        var localMuxerStarted = false
        var savedClip: SavedVideoClip? = null
        var errorMessage: String? = null
        try {
            tempFile = File.createTempFile(TEMP_CLIP_PREFIX, TEMP_CLIP_SUFFIX, appContext.cacheDir)
            registerActiveTempFile(tempFile)
            muxer = backend.createMuxerForFile(tempFile)
            muxer.setOrientationHint(orientationHintDegrees)
            val vTrack = muxer.addTrack(videoFormat)
            val aTrack = if (audioFormat != null && snapshot.audioSamples.isNotEmpty()) {
                muxer.addTrack(audioFormat)
            } else {
                -1
            }
            muxer.start()
            localMuxerStarted = true

            val bufferInfo = MediaCodec.BufferInfo()
            for (sample in snapshot.videoSamples) {
                bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                muxer.writeSampleData(vTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
            }
            if (aTrack >= 0) {
                for (sample in snapshot.audioSamples) {
                    bufferInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                    muxer.writeSampleData(aTrack, ByteBuffer.wrap(sample.bytes), bufferInfo)
                }
            }
            muxer.stop()
            localMuxerStarted = false
            muxer.release()
            muxer = null

            val durationMs = snapshot.durationMs.coerceAtLeast(framePacer.frameIntervalNanos / VideoFramePacer.NANOS_PER_MILLI)
            val displayName = ViewportVideoMediaStore.formatClipDisplayName(metadata)
            val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
                context = appContext,
                sourceFile = tempFile,
                displayName = displayName,
                metadata = metadata,
                durationMs = durationMs,
                resolution = resolution,
                orientationHintDegrees = orientationHintDegrees,
                displayWidth = displayWidth,
                displayHeight = displayHeight,
            )
            if (savedUri != null) {
                savedClip = SavedVideoClip(
                    uri = savedUri,
                    displayName = displayName,
                    durationMs = durationMs,
                    resolution = resolution,
                    shareCaption = SnapshotCapture.buildShareCaption(metadata),
                    orientationHintDegrees = orientationHintDegrees,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                )
            } else {
                errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED_MOVIES)
            }
        } catch (e: Exception) {
            errorMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_REPLAY_FAILED)
        } finally {
            if (muxer != null) {
                if (localMuxerStarted) {
                    val _ = runCatching { muxer.stop() }
                }
                val _ = runCatching { muxer.release() }
            }
            tempFile?.let { file ->
                unregisterActiveTempFile(file)
                val _ = runCatching { file.delete() }
            }
            savingReplay.set(false)
            _state.update { cur ->
                cur.copy(
                    isSavingReplay = false,
                    lastSavedClip = savedClip ?: cur.lastSavedClip,
                    errorMessage = errorMessage,
                )
            }
        }
    }

    private fun requestAutoStopFromWorker(reason: VideoStopReason) {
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

    private fun requestFaultCleanupFromWorker() {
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
        if (isManualRecording && activeMaxDurationMs > 0L && framePacer.encodedFrameCount > 0 && framePacer.elapsedMs(frameTimeNanos) >= activeMaxDurationMs) {
            stop(VideoStopReason.MAX_DURATION_REACHED)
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
            framePacer.recordEncodedFrame(frameTimeNanos)
            maybeUpdateUiElapsed(frameTimeNanos, force = true)
            if (isManualRecording && activeMaxDurationMs > 0L && framePacer.elapsedMs(frameTimeNanos) >= activeMaxDurationMs) {
                stop(VideoStopReason.MAX_DURATION_REACHED)
            }
        }
        return rendered
    }

    /**
     * Stop the active recording with [reason]. Must be called on the Filament engine thread.
     * Immediately detaches/destroys the encoder [SwapChain] on the engine thread and asynchronously
     * finalizes + saves the MP4 into `Movies/Linkpoint` on the background encoder worker.
     */
    fun stop(reason: VideoStopReason = VideoStopReason.USER_STOPPED) {
        stopInternal(reason = reason, abandonSwapChain = false)
    }

    private fun stopInternal(
        reason: VideoStopReason,
        abandonSwapChain: Boolean,
    ) {
        if (!stateMachine.beginStop(reason)) {
            if (stateMachine.state == VideoRecordingState.ERROR || stateMachine.state == VideoRecordingState.IDLE) {
                val releaseSurface = if (abandonSwapChain) {
                    abandonActiveSwapChainOnFilamentThread()
                    false
                } else {
                    destroyActiveSwapChainOnFilamentThread(flushAfter = true)
                }
                drainPendingFaultResources(runSynchronously = false, releaseSurface = releaseSurface)
            } else if (abandonSwapChain) {
                abandonActiveSwapChainOnFilamentThread()
            }
            return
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

        val durationMs = framePacer.recordedDurationMs()
        val encodedFrames = framePacer.encodedFrameCount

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
    }

    /**
     * Tear down any active recording and shut down the encoder worker. Call from
     * `WorldRenderer.destroy()` on the Filament engine thread.
     *
     * When [abandonSwapChain] is `true` (used when Filament's backend has already timed out on
     * `flushAndWait`), clears [activeSwapChain] without invoking native SwapChain destruction or
     * `Surface.release()` while still shutting down background encoder workers.
     */
    fun destroy(abandonSwapChain: Boolean = false) {
        stopInternal(reason = VideoStopReason.RENDERER_DESTROYED, abandonSwapChain = abandonSwapChain)
        val releaseSurface = if (abandonSwapChain) {
            abandonActiveSwapChainOnFilamentThread()
            false
        } else {
            destroyActiveSwapChainOnFilamentThread(flushAfter = true)
        }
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
    }

    fun recordEncodedFrameForTest(frameTimeNanos: Long) {
        framePacer.recordEncodedFrame(frameTimeNanos)
    }

    private fun abandonActiveSwapChainOnFilamentThread() {
        synchronized(resourceLock) {
            activeSwapChain = null
            activeResources?.allowSurfaceRelease = false
            for (item in pendingFaultCleanups) {
                item.resources.allowSurfaceRelease = false
            }
        }
    }

    private fun destroyActiveSwapChainOnFilamentThread(flushAfter: Boolean): Boolean {
        val sc = synchronized(resourceLock) {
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

    private fun maybeUpdateUiElapsed(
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

    private fun resetMuxerTrackState() {
        muxerStarted = false
        videoTrackIndex = -1
        audioTrackIndex = -1
    }

    private fun tryStartMuxerIfReady(
        resources: RecordingResources,
        sizeCapCheck: () -> Boolean,
    ): Boolean {
        val muxer = resources.muxer ?: return false
        if (muxerStarted) return true
        val videoReady = videoTrackIndex >= 0
        val audioReady = !resources.hasAudio || audioTrackIndex >= 0
        if (!videoReady || !audioReady) return false

        muxer.setOrientationHint(resources.orientationHintDegrees)
        muxer.start()
        muxerStarted = true

        if (resources.pendingSamples.isNotEmpty()) {
            val flushInfo = MediaCodec.BufferInfo()
            for (sample in resources.pendingSamples) {
                val trackIndex = if (sample.isAudio) audioTrackIndex else videoTrackIndex
                if (trackIndex < 0) continue
                flushInfo.set(0, sample.bytes.size, sample.presentationTimeUs, sample.flags)
                val buf = ByteBuffer.wrap(sample.bytes)
                muxer.writeSampleData(trackIndex, buf, flushInfo)
                resources.writtenBytes += sample.bytes.size.toLong()
            }
            resources.pendingSamples.clear()
            if (sizeCapCheck()) {
                return true
            }
        }
        return true
    }

    private fun writeOrQueueSample(
        resources: RecordingResources,
        isAudio: Boolean,
        encodedData: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo,
        presentationTimeUs: Long,
        sizeCapTriggered: Boolean,
        onBytesWritten: () -> Boolean,
    ): Boolean {
        if (sizeCapTriggered || bufferInfo.size <= 0 || (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
            return false
        }
        encodedData.position(bufferInfo.offset)
        encodedData.limit(bufferInfo.offset + bufferInfo.size)
        val ringBuffer = resources.replayBuffer
        if (ringBuffer != null) {
            val copy = ByteArray(bufferInfo.size)
            encodedData.get(copy)
            if (isAudio) {
                val _ = ringBuffer.appendAudio(
                    bytes = copy,
                    presentationTimeUs = presentationTimeUs,
                    flags = bufferInfo.flags,
                )
            } else {
                val isKeyFrame = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
                val _ = ringBuffer.appendVideo(
                    bytes = copy,
                    presentationTimeUs = presentationTimeUs,
                    flags = bufferInfo.flags,
                    isKeyFrame = isKeyFrame,
                )
            }
            val bufferedMs = ringBuffer.bufferedDurationMs
            val bufferedBytes = ringBuffer.totalBytes
            _state.update { cur ->
                if (cur.state == VideoRecordingState.ARMED_REPLAY &&
                    (cur.replayBufferedMs != bufferedMs || cur.replayBufferedBytes != bufferedBytes)
                ) {
                    cur.copy(
                        replayBufferedMs = bufferedMs,
                        replayBufferedBytes = bufferedBytes,
                    )
                } else {
                    cur
                }
            }
            return false
        }
        val muxer = resources.muxer ?: return false
        val trackIndex = if (isAudio) audioTrackIndex else videoTrackIndex
        if (muxerStarted && trackIndex >= 0) {
            val writeInfo = MediaCodec.BufferInfo().apply {
                set(bufferInfo.offset, bufferInfo.size, presentationTimeUs, bufferInfo.flags)
            }
            muxer.writeSampleData(trackIndex, encodedData, writeInfo)
            resources.writtenBytes += bufferInfo.size.toLong()
            return onBytesWritten()
        } else if (resources.hasAudio && resources.pendingSamples.size < MAX_PENDING_MUXER_SAMPLES) {
            val copy = ByteArray(bufferInfo.size)
            encodedData.get(copy)
            resources.pendingSamples.add(
                PendingMuxerSample(
                    isAudio = isAudio,
                    bytes = copy,
                    presentationTimeUs = presentationTimeUs,
                    flags = bufferInfo.flags,
                ),
            )
        }
        return false
    }

    private fun feedAudioInput(
        resources: RecordingResources,
        queueEosWhenDrained: Boolean,
    ) {
        val audioCodec = resources.audioCodec ?: return
        if (resources.audioInputEosQueued.get()) return
        val pacer = resources.audioFramePacer ?: return
        val scratch = resources.audioScratch ?: return
        val channelCount = pacer.channelCount
        val nowNanos = clockNanos()

        var iterations = 0
        while (iterations < MAX_AUDIO_FEED_PER_ITERATION) {
            iterations++
            if (resources.pendingAudioFrames == 0) {
                val ptsUs = pacer.nextPresentationTimeUs()
                val frames = pacer.nextBlock(
                    tap = resources.audioTap,
                    nowNanos = nowNanos,
                    dest = scratch,
                    maxFrames = scratch.size / channelCount,
                    flushToNow = queueEosWhenDrained,
                )
                if (frames > 0) {
                    resources.pendingAudioFrames = frames
                    resources.pendingAudioPtsUs = ptsUs
                } else if (!queueEosWhenDrained) {
                    return
                }
            }

            val inputIndex = audioCodec.dequeueInputBuffer(0L)
            if (inputIndex < 0) return
            val inputBuffer = audioCodec.getInputBuffer(inputIndex)
            if (inputBuffer == null) {
                audioCodec.queueInputBuffer(inputIndex, 0, 0, pacer.nextPresentationTimeUs(), 0)
                return
            }

            val framesToWrite = resources.pendingAudioFrames
            if (framesToWrite > 0) {
                val maxFramesForBuffer = inputBuffer.capacity() / (channelCount * BYTES_PER_SHORT)
                val countFrames = minOf(framesToWrite, maxFramesForBuffer)
                val sampleCount = countFrames * channelCount
                inputBuffer.clear()
                val _ = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                for (i in 0 until sampleCount) {
                    val _ = inputBuffer.putShort(scratch[i])
                }
                audioCodec.queueInputBuffer(
                    index = inputIndex,
                    offset = 0,
                    size = sampleCount * BYTES_PER_SHORT,
                    presentationTimeUs = resources.pendingAudioPtsUs,
                    flags = 0,
                )
                val leftoverFrames = framesToWrite - countFrames
                if (leftoverFrames > 0) {
                    scratch.copyInto(
                        scratch,
                        destinationOffset = 0,
                        startIndex = sampleCount,
                        endIndex = sampleCount + leftoverFrames * channelCount,
                    )
                    resources.pendingAudioFrames = leftoverFrames
                    resources.pendingAudioPtsUs += (countFrames.toLong() * 1_000_000L) / pacer.sampleRateHz.toLong()
                } else {
                    resources.pendingAudioFrames = 0
                }
            } else if (queueEosWhenDrained) {
                audioCodec.queueInputBuffer(
                    index = inputIndex,
                    offset = 0,
                    size = 0,
                    presentationTimeUs = pacer.nextPresentationTimeUs(),
                    flags = MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                )
                resources.audioInputEosQueued.set(true)
                return
            }
        }
    }

    private fun drainAudioOutputs(
        resources: RecordingResources,
        audioBufferInfo: MediaCodec.BufferInfo,
        sizeCapTriggered: Boolean,
        onBytesWritten: () -> Boolean,
    ): Boolean {
        val audioCodec = resources.audioCodec ?: return false
        var hitSizeCap = sizeCapTriggered
        while (!resources.audioEosSeen.get()) {
            val status = audioCodec.dequeueOutputBuffer(audioBufferInfo, 0L)
            when {
                status == MediaCodec.INFO_TRY_AGAIN_LATER -> break

                status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    resources.audioOutputFormat = audioCodec.outputFormat
                    val muxer = resources.muxer
                    if (muxer != null && audioTrackIndex < 0) {
                        audioTrackIndex = muxer.addTrack(audioCodec.outputFormat)
                        val _ = tryStartMuxerIfReady(resources) {
                            if (!hitSizeCap && onBytesWritten()) {
                                hitSizeCap = true
                            }
                            hitSizeCap
                        }
                    }
                }

                status >= 0 -> {
                    val encodedData = audioCodec.getOutputBuffer(status)
                    if (encodedData != null && audioBufferInfo.size > 0 &&
                        (audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    ) {
                        var audioPtsUs = audioBufferInfo.presentationTimeUs.coerceAtLeast(0L)
                        if (resources.lastAudioPtsUs != Long.MIN_VALUE && audioPtsUs <= resources.lastAudioPtsUs) {
                            audioPtsUs = resources.lastAudioPtsUs + 1L
                        }
                        resources.lastAudioPtsUs = audioPtsUs
                        if (writeOrQueueSample(
                                resources = resources,
                                isAudio = true,
                                encodedData = encodedData,
                                bufferInfo = audioBufferInfo,
                                presentationTimeUs = audioPtsUs,
                                sizeCapTriggered = hitSizeCap,
                                onBytesWritten = onBytesWritten,
                            )
                        ) {
                            hitSizeCap = true
                        }
                    }
                    audioCodec.releaseOutputBuffer(status, false)
                    if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        resources.audioEosSeen.set(true)
                        if (resources.videoEosSeen.get()) {
                            eosSeen.set(true)
                            resources.sessionEosSeen.set(true)
                        }
                    }
                }
            }
        }
        return hitSizeCap
    }

    private fun checkSizeCap(
        resources: RecordingResources,
        alreadyTriggered: Boolean,
    ): Boolean {
        if (resources.isReplayMode) return false
        if (alreadyTriggered || maxTempFileBytes <= 0L) return alreadyTriggered
        val fileLen = resources.tempFile?.length() ?: 0L
        if (resources.writtenBytes >= maxTempFileBytes || fileLen >= maxTempFileBytes) {
            requestAutoStopFromWorker(VideoStopReason.MAX_FILE_SIZE_REACHED)
            return true
        }
        return false
    }

    private fun drainEncoderLoop(resources: RecordingResources) {
        val videoBufferInfo = MediaCodec.BufferInfo()
        val audioBufferInfo = MediaCodec.BufferInfo()
        var sizeCapTriggered = false
        val videoDequeueTimeoutUs = if (resources.hasAudio) AUDIO_LOOP_DEQUEUE_TIMEOUT_US else DEQUEUE_TIMEOUT_US
        try {
            while (!eosSeen.get()) {
                if (resources.hasAudio) {
                    val stoppingAudio = drainShouldStop.get() || sizeCapTriggered
                    feedAudioInput(resources, queueEosWhenDrained = stoppingAudio)
                    sizeCapTriggered = drainAudioOutputs(
                        resources = resources,
                        audioBufferInfo = audioBufferInfo,
                        sizeCapTriggered = sizeCapTriggered,
                        onBytesWritten = { checkSizeCap(resources, sizeCapTriggered) },
                    )
                }

                if (resources.videoEosSeen.get()) {
                    if (resources.audioEosSeen.get()) {
                        eosSeen.set(true)
                        resources.sessionEosSeen.set(true)
                        break
                    }
                    if (drainShouldStop.get() || sizeCapTriggered) {
                        break
                    }
                    val _ = runCatching { Thread.sleep(1L) }
                    continue
                }

                val status = resources.codec.dequeueOutputBuffer(videoBufferInfo, videoDequeueTimeoutUs)
                when {
                    status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (drainShouldStop.get() || sizeCapTriggered) {
                            // Continue draining briefly until EOS arrives after signalEndOfInputStream().
                            break
                        }
                    }

                    status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        resources.videoOutputFormat = resources.codec.outputFormat
                        val muxer = resources.muxer
                        if (muxer != null && videoTrackIndex < 0) {
                            videoTrackIndex = muxer.addTrack(resources.codec.outputFormat)
                            val _ = tryStartMuxerIfReady(resources) {
                                sizeCapTriggered = checkSizeCap(resources, sizeCapTriggered)
                                sizeCapTriggered
                            }
                        }
                    }

                    status >= 0 -> {
                        val encodedData = resources.codec.getOutputBuffer(status)
                        if (encodedData != null && videoBufferInfo.size > 0 &&
                            (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            val normalizedPtsUs = if (resources.hasAudio || resources.isReplayMode) {
                                resources.videoTimestampNormalizer.normalize(
                                    rawPtsUs = videoBufferInfo.presentationTimeUs,
                                    nowNanos = clockNanos(),
                                )
                            } else {
                                videoBufferInfo.presentationTimeUs
                            }
                            if (writeOrQueueSample(
                                    resources = resources,
                                    isAudio = false,
                                    encodedData = encodedData,
                                    bufferInfo = videoBufferInfo,
                                    presentationTimeUs = normalizedPtsUs,
                                    sizeCapTriggered = sizeCapTriggered,
                                    onBytesWritten = { checkSizeCap(resources, sizeCapTriggered) },
                                )
                            ) {
                                sizeCapTriggered = true
                            }
                        }
                        resources.codec.releaseOutputBuffer(status, false)
                        if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            resources.videoEosSeen.set(true)
                            if (resources.audioEosSeen.get()) {
                                eosSeen.set(true)
                                resources.sessionEosSeen.set(true)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            handleWorkerFault(resources, e)
        }
    }

    private fun drainRemainingUntilEos(resources: RecordingResources) {
        val videoBufferInfo = MediaCodec.BufferInfo()
        val audioBufferInfo = MediaCodec.BufferInfo()
        val deadlineNs = System.nanoTime() + EOS_DRAIN_TIMEOUT_NANOS
        val videoDequeueTimeoutUs = if (resources.hasAudio) AUDIO_LOOP_DEQUEUE_TIMEOUT_US else DEQUEUE_TIMEOUT_US
        try {
            while (!eosSeen.get() && System.nanoTime() < deadlineNs) {
                if (resources.hasAudio) {
                    feedAudioInput(resources, queueEosWhenDrained = true)
                    val _ = drainAudioOutputs(
                        resources = resources,
                        audioBufferInfo = audioBufferInfo,
                        sizeCapTriggered = false,
                        onBytesWritten = { false },
                    )
                }

                if (resources.videoEosSeen.get()) {
                    if (resources.audioEosSeen.get()) {
                        eosSeen.set(true)
                        resources.sessionEosSeen.set(true)
                        break
                    }
                    val _ = runCatching { Thread.sleep(1L) }
                    continue
                }

                val status = resources.codec.dequeueOutputBuffer(videoBufferInfo, videoDequeueTimeoutUs)
                when {
                    status == MediaCodec.INFO_TRY_AGAIN_LATER -> continue

                    status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        resources.videoOutputFormat = resources.codec.outputFormat
                        val muxer = resources.muxer
                        if (muxer != null && videoTrackIndex < 0) {
                            videoTrackIndex = muxer.addTrack(resources.codec.outputFormat)
                            val _ = tryStartMuxerIfReady(resources) { false }
                        }
                    }

                    status >= 0 -> {
                        val encodedData = resources.codec.getOutputBuffer(status)
                        if (encodedData != null && videoBufferInfo.size > 0 &&
                            (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                        ) {
                            val normalizedPtsUs = if (resources.hasAudio || resources.isReplayMode) {
                                resources.videoTimestampNormalizer.normalize(
                                    rawPtsUs = videoBufferInfo.presentationTimeUs,
                                    nowNanos = clockNanos(),
                                )
                            } else {
                                videoBufferInfo.presentationTimeUs
                            }
                            val _ = writeOrQueueSample(
                                resources = resources,
                                isAudio = false,
                                encodedData = encodedData,
                                bufferInfo = videoBufferInfo,
                                presentationTimeUs = normalizedPtsUs,
                                sizeCapTriggered = false,
                                onBytesWritten = { false },
                            )
                        }
                        resources.codec.releaseOutputBuffer(status, false)
                        if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            resources.videoEosSeen.set(true)
                            if (resources.audioEosSeen.get()) {
                                eosSeen.set(true)
                                resources.sessionEosSeen.set(true)
                                break
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            workerFaulted.set(true)
            resources.sessionFaulted.set(true)
            resources.faultMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_DRAIN_FAILED)
        }
    }

    private fun handleWorkerFault(
        resources: RecordingResources,
        error: Exception,
    ) {
        val message = error.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED)
        workerFaulted.set(true)
        resources.sessionFaulted.set(true)
        resources.faultMessage = message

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

        val faultedMuxerStarted = muxerStarted
        resetMuxerTrackState()

        val shouldDeferRelease = synchronized(resourceLock) {
            if (activeResources === resources) {
                activeResources = null
                activeMetadata = null
                drainFuture = null
            }
            val swapChainInUse = activeSwapChain != null || swapChainDestroying
            if (swapChainInUse) {
                val _ = pendingFaultCleanups.add(PendingFaultCleanup(resources, faultedMuxerStarted))
                hasPendingFaultCleanup.set(true)
            }
            swapChainInUse
        }

        if (shouldDeferRelease) {
            requestFaultCleanupFromWorker()
        } else {
            resources.releaseMediaOnce(
                isMuxerStarted = { faultedMuxerStarted },
                onMuxerStateReset = {},
            )
            resources.deleteTempFileOnce()
        }
    }

    private fun finalizeRecordingOnWorker(
        previousDrain: Future<*>?,
        resources: RecordingResources?,
        metadata: SnapshotMetadata?,
        resolution: VideoResolution,
        durationMs: Long,
        encodedFrames: Int,
        reason: VideoStopReason,
        releaseSurface: Boolean = true,
    ) {
        try {
            if (previousDrain != null) {
                val _ = runCatching { previousDrain.get(EOS_DRAIN_TIMEOUT_MS, TimeUnit.MILLISECONDS) }
            }
            if (resources != null &&
                !eosSeen.get() &&
                !resources.sessionEosSeen.get() &&
                !workerFaulted.get() &&
                !resources.sessionFaulted.get()
            ) {
                drainRemainingUntilEos(resources)
            }
        } finally {
            resources?.releaseMediaOnce(
                isMuxerStarted = { muxerStarted },
                onMuxerStateReset = ::resetMuxerTrackState,
                releaseSurface = releaseSurface,
            )
        }

        if (workerFaulted.get() || resources?.sessionFaulted?.get() == true) {
            resources?.deleteTempFileOnce()
            val faultMessage = resources?.faultMessage ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_ENCODER_FAILED)
            if (stateMachine.state != VideoRecordingState.ERROR) {
                stateMachine.markFailed(faultMessage, VideoStopReason.ENCODER_ERROR)
            }
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ERROR,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    lastStopReason = VideoStopReason.ENCODER_ERROR,
                    errorMessage = faultMessage,
                )
            }
            return
        }

        var savedClip: SavedVideoClip? = null
        var errorMessage: String? = null
        val tempFile = resources?.tempFile
        try {
            if (tempFile != null && encodedFrames > 0 && tempFile.isFile && tempFile.length() > 0L) {
                val displayName = ViewportVideoMediaStore.formatClipDisplayName(metadata)
                val orientationHintDegrees = resources.orientationHintDegrees
                val displayWidth = resources.displayWidthFor(resolution)
                val displayHeight = resources.displayHeightFor(resolution)
                val savedUri = ViewportVideoMediaStore.saveVideoFileToMediaStore(
                    context = appContext,
                    sourceFile = tempFile,
                    displayName = displayName,
                    metadata = metadata,
                    durationMs = durationMs,
                    resolution = resolution,
                    orientationHintDegrees = orientationHintDegrees,
                    displayWidth = displayWidth,
                    displayHeight = displayHeight,
                )
                if (savedUri != null) {
                    savedClip = SavedVideoClip(
                        uri = savedUri,
                        displayName = displayName,
                        durationMs = durationMs,
                        resolution = resolution,
                        shareCaption = SnapshotCapture.buildShareCaption(metadata),
                        orientationHintDegrees = orientationHintDegrees,
                        displayWidth = displayWidth,
                        displayHeight = displayHeight,
                    )
                } else {
                    errorMessage = WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED_MOVIES)
                }
            }
        } catch (e: Exception) {
            errorMessage = e.message?.takeIf { it.isNotBlank() } ?: WorldHostBridge.getString(appContext, WorldStringKey.WORLD_VIDEO_ERROR_SAVE_FAILED)
        } finally {
            resources?.deleteTempFileOnce()
        }

        if (errorMessage != null) {
            stateMachine.markFailed(errorMessage, reason)
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.ERROR,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    lastStopReason = reason,
                    errorMessage = errorMessage,
                )
            }
        } else {
            val _ = stateMachine.markStopped()
            _state.update { cur ->
                cur.copy(
                    state = VideoRecordingState.IDLE,
                    elapsedMs = 0L,
                    encodedFrames = 0,
                    replayBufferedMs = 0L,
                    replayBufferedBytes = 0L,
                    lastSavedClip = savedClip ?: cur.lastSavedClip,
                    lastStopReason = reason,
                    errorMessage = null,
                )
            }
        }
    }

    private fun clearActiveWorkerHandles() {
        synchronized(resourceLock) {
            activeResources = null
            activeMetadata = null
            drainFuture = null
        }
    }

    companion object {
        private const val TAG: String = "ViewportVideoRecorder"
        const val TEMP_CLIP_PREFIX: String = "linkpoint_clip_"
        const val TEMP_CLIP_SUFFIX: String = ".mp4"
        const val AUDIO_SAMPLE_RATE_HZ: Int = BinauralHrtfMixer.SAMPLE_RATE_HZ
        const val AUDIO_CHANNEL_COUNT: Int = StereoPcmRingBuffer.STEREO_CHANNELS
        const val AUDIO_BITRATE_BPS: Int = 128_000
        const val AUDIO_MAX_INPUT_BYTES: Int = 16_384
        private const val AUDIO_FEED_FRAMES: Int = 1024
        private const val BYTES_PER_SHORT: Int = 2
        private const val MAX_AUDIO_FEED_PER_ITERATION: Int = 4
        private const val MAX_PENDING_MUXER_SAMPLES: Int = 64
        private const val AUDIO_LOOP_DEQUEUE_TIMEOUT_US: Long = 2_000L
        private const val BYTES_PER_MIB: Long = 1024L * 1024L
        private const val MIN_BITRATE_BPS: Int = 500_000
        private const val I_FRAME_INTERVAL_SECONDS: Int = 1
        private const val DEQUEUE_TIMEOUT_US: Long = 10_000L
        const val EOS_DRAIN_TIMEOUT_MS: Long = 2_000L
        private const val EOS_DRAIN_TIMEOUT_NANOS: Long = EOS_DRAIN_TIMEOUT_MS * 1_000_000L
        const val DESTROY_WAIT_TIMEOUT_MS: Long = 3_500L
        const val MIN_MOTION_PHOTO_DURATION_MS: Long = 1_000L
        const val DEFAULT_MOTION_PHOTO_DURATION_MS: Long = 3_000L
        const val MAX_MOTION_PHOTO_DURATION_MS: Long = 3_000L
        const val TEMP_MOTION_PREFIX: String = "linkpoint_clip_motion_"
        const val LEGACY_WEBP_TEMP_PREFIX: String = "linkpoint_webp_src_"
        private const val UI_TIMER_STEP_NANOS: Long = 250_000_000L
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
