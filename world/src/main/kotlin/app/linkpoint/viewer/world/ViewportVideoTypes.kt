package app.linkpoint.viewer.world

import android.media.MediaCodec
import androidx.annotation.StringRes
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.scene.VideoRecordingResolutionCap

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
