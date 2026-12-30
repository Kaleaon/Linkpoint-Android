package app.linkpoint.viewer.world.gles

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import java.nio.ByteBuffer

/** Uploaded OpenGL ES 2D texture handle and metadata. */
class GlesTexture(
    val glId: Int,
    val hasAlpha: Boolean,
    val width: Int,
    val height: Int,
    val isFullyTransparent: Boolean = false,
    val isPreviewMip: Boolean = false,
    val targetMaxDimension: Int = maxOf(width, height),
    val isTopDown: Boolean = false,
    val isSrgb: Boolean = false,
    val isAnisotropicEligible: Boolean = false,
)

/** Pure-JVM upload plan for a compressed GLES 2D texture mip chain. */
internal data class GlesCompressedUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Pure-JVM upload plan for a pre-renormalized tangent-space normal mip chain (RG8 or RGBA8). */
internal data class GlesNormalMipUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val isRg8: Boolean,
    val bytesPerPixel: Int,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Pure-JVM upload plan for an off-thread prepared top-down uncompressed GLES 2D texture (RGBA8 or RGB565). */
internal data class GlesPreparedUploadPlan(
    val startLevel: Int,
    val levelsToUpload: Int,
    val uploadWidth: Int,
    val uploadHeight: Int,
    val useRgb565: Boolean,
    val usePrebuiltMipChain: Boolean,
    val generateGpuMipmaps: Boolean,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
    val maxLevelToSet: Int?,
)

/** Pure-JVM upload plan for a raw uncompressed GLES 2D texture (RGBA8 or RGB565). */
internal data class GlesRawUploadPlan(
    val uploadWidth: Int,
    val uploadHeight: Int,
    val useRgb565: Boolean,
    val useHardwareSrgb: Boolean,
    val needsCpuSrgbMipChain: Boolean,
    val generateGpuMipmaps: Boolean,
    val wrapMode: Int,
    val useMipmapFilter: Boolean,
)

/** Uncompressed RGBA8 level-0 slice peeked from the shared texture pool for ES 3.0 terrain resampling. */
internal class GlesPooledRgba8Level0(
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
    val isTopDown: Boolean,
)

/** Result of clamping a decoded RGBA8 texture to the active `GL_MAX_TEXTURE_SIZE` ceiling. */
data class GlesClampedUpload(
    val rgba: ByteArray,
    val width: Int,
    val height: Int,
)

/**
 * Ensures RGBA8 pixel data passed to `GLES20.glTexImage2D` never exceeds [maxTextureSize] on either
 * axis. Reuses an existing lower mip level when present, or iteratively 2x2 box-downsamples level 0.
 */
fun clampTextureForUpload(
    data: TextureData,
    maxTextureSize: Int,
): GlesClampedUpload {
    val safeLimit = maxTextureSize.coerceAtLeast(1)
    if (data.width <= safeLimit && data.height <= safeLimit) {
        return GlesClampedUpload(data.levels[0], data.width, data.height)
    }
    var w = data.width
    var h = data.height
    for (levelIndex in 1 until data.levels.size) {
        w = maxOf(1, w / 2)
        h = maxOf(1, h / 2)
        if (w <= safeLimit && h <= safeLimit && data.levels[levelIndex].size == w * h * 4) {
            return GlesClampedUpload(data.levels[levelIndex], w, h)
        }
    }
    var cur = data.levels[0]
    w = data.width
    h = data.height
    while (w > safeLimit || h > safeLimit) {
        val nw = maxOf(1, w / 2)
        val nh = maxOf(1, h / 2)
        val next = ByteArray(nw * nh * 4)
        for (y in 0 until nh) {
            val sy0 = (y * 2).coerceAtMost(h - 1)
            val sy1 = (sy0 + 1).coerceAtMost(h - 1)
            for (x in 0 until nw) {
                val sx0 = (x * 2).coerceAtMost(w - 1)
                val sx1 = (sx0 + 1).coerceAtMost(w - 1)
                val p00 = (sy0 * w + sx0) * 4
                val p10 = (sy0 * w + sx1) * 4
                val p01 = (sy1 * w + sx0) * 4
                val p11 = (sy1 * w + sx1) * 4
                val dst = (y * nw + x) * 4
                for (c in 0..3) {
                    val sum = (cur[p00 + c].toInt() and 0xFF) +
                        (cur[p10 + c].toInt() and 0xFF) +
                        (cur[p01 + c].toInt() and 0xFF) +
                        (cur[p11 + c].toInt() and 0xFF)
                    next[dst + c] = (sum ushr 2).toByte()
                }
            }
        }
        cur = next
        w = nw
        h = nh
    }
    return GlesClampedUpload(cur, w, h)
}

/**
 * Validate that [frame]'s dirty rectangle fits inside a GL texture of dimensions
 * [textureWidth] x [textureHeight] (which may be clamped to `GL_MAX_TEXTURE_SIZE`) and that
 * [frame.rgba] contains at least `dirtyWidth * dirtyHeight * 4` bytes.
 */
internal fun mediaSubRectFitsTexture(
    textureWidth: Int,
    textureHeight: Int,
    frame: MediaFrame,
): Boolean = SharedTextureCacheCoordinator.mediaSubRectFitsTexture(textureWidth, textureHeight, frame)

/**
 * Populate [buf] directly with [width] x [height] RGBA8 pixels of [backgroundColorArgb] and flip
 * it for GL upload, avoiding an intermediate JVM heap `ByteArray`.
 */
internal fun fillMediaClearBuffer(
    buf: ByteBuffer,
    width: Int,
    height: Int,
    backgroundColorArgb: Int,
) = fillRgbaClearBuffer(buf, width, height, backgroundColorArgb)

/**
 * Fill [buf] directly with [width] x [height] RGBA8 pixels of [backgroundColorArgb] and flip it
 * for `glTexImage2D`, avoiding any intermediate JVM heap `ByteArray` allocation.
 */
internal fun fillRgbaClearBuffer(
    buf: ByteBuffer,
    width: Int,
    height: Int,
    backgroundColorArgb: Int,
) {
    val r = ((backgroundColorArgb shr 16) and 0xFF).toByte()
    val g = ((backgroundColorArgb shr 8) and 0xFF).toByte()
    val b = (backgroundColorArgb and 0xFF).toByte()
    val a = ((backgroundColorArgb ushr 24) and 0xFF).toByte()
    val pixelCount = width.coerceAtLeast(0) * height.coerceAtLeast(0)
    for (i in 0 until pixelCount) {
        val _ = buf.put(r)
        val _ = buf.put(g)
        val _ = buf.put(b)
        val _ = buf.put(a)
    }
    val _ = buf.flip()
}
