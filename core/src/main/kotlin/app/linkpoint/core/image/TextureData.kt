package app.linkpoint.core.image

import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max

/**
 * A texture ready for the GPU: mip levels (level 0 first).
 *
 * Uncompressed [TexturePixelFormat.RGBA8] levels normally store rows bottom-up (SL `v = 0` at row 0),
 * unless [isTopDown] is `true` (pre-renormalized tangent-space normal mip chains).
 * [TexturePixelFormat.RG8] and hardware block-compressed levels ([TexturePixelFormat.ASTC_4X4],
 * [TexturePixelFormat.ASTC_6X6], [TexturePixelFormat.ASTC_8X8],
 * [TexturePixelFormat.ETC2_EAC_RGBA8], [TexturePixelFormat.ETC2_RGB8]) store top-down rows/blocks
 * matching Filament's `flipUV: true` texture sampling orientation.
 */
class TextureData(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val levels: List<ByteArray>,
    /** True when the image carries an alpha channel and every single pixel has alpha == 0 (e.g. full-body avatar alpha mask). */
    val isFullyTransparent: Boolean = false,
    /** True when this decoded texture is a lower-resolution predictive preview mipmap awaiting full-res upgrade. */
    val isPreviewMip: Boolean = false,
    /** Target max dimension constraint under which this texture was decoded (used for distance-based upgrades). */
    val targetMaxDimension: Int = max(width, height),
    /** Pixel/block storage format of [levels]. */
    val pixelFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    /** Semantic usage controlling mipmap filtering and cache isolation. */
    val usage: TextureUsage = TextureUsage.LINEAR_DATA,
    /** True when [levels] are already stored top-row-first for direct multi-level GPU upload. */
    val isTopDown: Boolean = pixelFormat.isCompressed || pixelFormat == TexturePixelFormat.RG8,
) {
    fun levelWidth(l: Int) = max(1, width shr l)
    fun levelHeight(l: Int) = max(1, height shr l)

    /** Full hardware mip-pyramid level count expected on the GPU (down to 1x1). */
    fun expectedGpuMipLevels(): Int {
        val m = max(width, height).coerceAtLeast(1)
        return (floor(log2(m.toDouble())).toInt() + 1).coerceAtLeast(1)
    }
}
