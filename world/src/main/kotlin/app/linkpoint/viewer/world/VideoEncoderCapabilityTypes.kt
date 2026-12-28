package app.linkpoint.viewer.world

import android.media.MediaCodecInfo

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
