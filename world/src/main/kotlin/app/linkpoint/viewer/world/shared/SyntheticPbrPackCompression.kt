package app.linkpoint.viewer.world.shared

import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import kotlinx.coroutines.CancellationException
import kotlin.math.max

/**
 * Target block-compression configuration for the seven shared CPU synthetic glTF 2.0 PBR repack
 * caches in [SharedRenderResourcePool].
 *
 * Defaults to [UNCOMPRESSED] so OpenGL ES (`GlesWorldRenderer`) and host JVM tests without
 * `liblinkpoint_texcomp.so` receive uncompressed `RGBA8`/`RG8` mip chains unless Filament
 * explicitly configures hardware-supported `ASTC_4X4` or `ETC2_EAC_RGBA8` compression.
 */
data class SyntheticPbrPackCompressionConfig(
    /** Target pixel format for sRGB synthetic PBR maps (specular, sheen, diffuse transmission). */
    val srgbFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    /** Target pixel format for linear synthetic PBR maps (ORM, clearcoat, transmission-thickness, iridescence). */
    val linearFormat: TexturePixelFormat = TexturePixelFormat.RGBA8,
    /** Background-worker block compressor, or `null` when native compression is unavailable. */
    val blockCompressor: TextureBlockCompressor? = null,
) {
    /** Effective target format for 2-channel `RG8` linear packers (keeps `RG8` when uncompressed). */
    val linearRgFormat: TexturePixelFormat
        get() = if (isSupportedSyntheticPbrCompressedFormat(linearFormat) && blockCompressor != null) {
            linearFormat
        } else {
            TexturePixelFormat.RG8
        }

    companion object {
        val UNCOMPRESSED = SyntheticPbrPackCompressionConfig()
    }
}

/**
 * Returns `true` only for 4x4 block-compressed formats suitable for channel-packed synthetic PBR
 * data maps (`ASTC_4X4` and `ETC2_EAC_RGBA8`). Rejects `ASTC_6X6`/`ASTC_8X8` downgrades and
 * 3-channel `ETC2_RGB8` because synthetic PBR maps require 4-channel 4x4 block precision.
 */
fun isSupportedSyntheticPbrCompressedFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.ASTC_4X4 || format == TexturePixelFormat.ETC2_EAC_RGBA8

/**
 * Resolves the effective pixel format that a CPU repack cache will emit for [targetFormat] given
 * [blockCompressor] availability and its uncompressed [fallbackUncompressedFormat].
 */
internal fun resolveEffectiveSyntheticPbrTargetFormat(
    targetFormat: TexturePixelFormat,
    blockCompressor: TextureBlockCompressor?,
    fallbackUncompressedFormat: TexturePixelFormat,
): TexturePixelFormat = if (blockCompressor != null && isSupportedSyntheticPbrCompressedFormat(targetFormat)) {
    targetFormat
} else {
    fallbackUncompressedFormat
}

/**
 * Flips a bottom-up `RGBA8` level-0 pixel buffer into top-down row order so background
 * block-compression workers produce top-down compressed mip pyramids directly without
 * render-thread row flipping.
 */
fun flipBottomUpRgbaToTopDown(
    rgbaBottomUp: ByteArray,
    width: Int,
    height: Int,
): ByteArray {
    val rowBytes = width * 4
    val topDown = ByteArray(rowBytes * height)
    for (y in 0 until height) {
        val srcOffset = (height - 1 - y) * rowBytes
        val dstOffset = y * rowBytes
        System.arraycopy(rgbaBottomUp, srcOffset, topDown, dstOffset, rowBytes)
    }
    return topDown
}

/**
 * Expands a bottom-up 2-channel `RG8` level-0 pixel buffer into a top-down 4-channel `RGBA8`
 * scratch buffer (`R, G, 0, 255`) for background `ASTC_4X4` / `ETC2_EAC_RGBA8` block compression.
 */
fun expandBottomUpRg8ToTopDownRgba8(
    rgBottomUp: ByteArray,
    width: Int,
    height: Int,
): ByteArray {
    val topDownRgba = ByteArray(width * height * 4)
    val opaqueAlpha = 0xFF.toByte()
    for (y in 0 until height) {
        val srcRowStart = (height - 1 - y) * width * 2
        val dstRowStart = y * width * 4
        var srcOff = srcRowStart
        var dstOff = dstRowStart
        for (x in 0 until width) {
            topDownRgba[dstOff] = rgBottomUp[srcOff]
            topDownRgba[dstOff + 1] = rgBottomUp[srcOff + 1]
            topDownRgba[dstOff + 2] = 0
            topDownRgba[dstOff + 3] = opaqueAlpha
            srcOff += 2
            dstOff += 4
        }
    }
    return topDownRgba
}

/**
 * Attempts to compress a top-down `RGBA8` level-0 buffer into a complete mip pyramid (level 0 down
 * to 1x1) in [targetFormat] using [blockCompressor] and [usage]-appropriate mipmap filtering.
 *
 * Returns `null` if [targetFormat] is not an allowed synthetic PBR compressed format
 * (`ASTC_4X4` or `ETC2_EAC_RGBA8`), if [blockCompressor] is `null`, if compression fails, or if
 * any returned mip level does not match [TexturePixelFormat.mipLevelBytes].
 */
fun compressSyntheticPbrMipChain(
    rgbaTopDown: ByteArray,
    width: Int,
    height: Int,
    targetFormat: TexturePixelFormat,
    usage: TextureUsage,
    blockCompressor: TextureBlockCompressor?,
): List<ByteArray>? {
    if (blockCompressor == null || !isSupportedSyntheticPbrCompressedFormat(targetFormat)) return null
    if (width <= 0 || height <= 0) return null
    val expectedRgbaBytes = width.toLong() * height.toLong() * 4L
    if (rgbaTopDown.size.toLong() < expectedRgbaBytes) return null

    val levels = try {
        blockCompressor.compressMipChain(
            rgbaTopDown = rgbaTopDown,
            width = width,
            height = height,
            format = targetFormat,
            usage = usage,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) {
        null
    } ?: return null
    if (levels.isEmpty()) return null

    var lw = width
    var lh = height
    for (level in levels) {
        val expectedBytes = targetFormat.mipLevelBytes(lw, lh)
        if (level.size.toLong() != expectedBytes) return null
        lw = max(1, lw / 2)
        lh = max(1, lh / 2)
    }
    return levels
}

/** Sum of exact byte sizes across all mip levels in [levels]. */
internal fun computeMipChainBytes(levels: List<ByteArray>): Long {
    var total = 0L
    for (level in levels) {
        total += level.size.toLong()
    }
    return total
}
