package app.linkpoint.viewer.ui.poser

import android.util.Size
import app.linkpoint.core.DeviceTier

/**
 * Shared device-tier capture budget policy governing CameraX analysis resolution,
 * ML inference cadence, and picked-photo decode bounds across live face puppeteering
 * and Poser Studio capture.
 */
data class LiveCaptureBudget(
    val analysisTargetWidth: Int,
    val analysisTargetHeight: Int,
    val minFrameIntervalMs: Long,
    val maxPhotoEdgePx: Int,
    val throttleCadenceByDefault: Boolean,
) {
    /** Target CameraX `ImageAnalysis` bound size for [ResolutionStrategy]. */
    val analysisTargetSize: Size
        get() = Size(analysisTargetWidth, analysisTargetHeight)

    companion object {
        const val CONSTRAINED_ANALYSIS_WIDTH = 320
        const val CONSTRAINED_ANALYSIS_HEIGHT = 240
        const val CONSTRAINED_MIN_FRAME_INTERVAL_MS = 100L
        const val CONSTRAINED_MAX_PHOTO_EDGE_PX = 512

        const val STANDARD_ANALYSIS_WIDTH = 640
        const val STANDARD_ANALYSIS_HEIGHT = 480
        const val STANDARD_MIN_FRAME_INTERVAL_MS = 33L
        const val STANDARD_MAX_PHOTO_EDGE_PX = 1024

        val CONSTRAINED = LiveCaptureBudget(
            analysisTargetWidth = CONSTRAINED_ANALYSIS_WIDTH,
            analysisTargetHeight = CONSTRAINED_ANALYSIS_HEIGHT,
            minFrameIntervalMs = CONSTRAINED_MIN_FRAME_INTERVAL_MS,
            maxPhotoEdgePx = CONSTRAINED_MAX_PHOTO_EDGE_PX,
            throttleCadenceByDefault = true,
        )

        val STANDARD = LiveCaptureBudget(
            analysisTargetWidth = STANDARD_ANALYSIS_WIDTH,
            analysisTargetHeight = STANDARD_ANALYSIS_HEIGHT,
            minFrameIntervalMs = STANDARD_MIN_FRAME_INTERVAL_MS,
            maxPhotoEdgePx = STANDARD_MAX_PHOTO_EDGE_PX,
            throttleCadenceByDefault = false,
        )

        fun forTier(deviceTier: DeviceTier): LiveCaptureBudget = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> STANDARD
        }
    }
}
