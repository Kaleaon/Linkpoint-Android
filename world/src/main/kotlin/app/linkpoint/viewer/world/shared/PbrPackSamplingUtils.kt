package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.TextureTransform
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Wraps a UV coordinate into `[0f, 1f)` matching OpenGL/Filament repeat addressing.
 */
internal fun wrapUnitCoord(coord: Float): Float {
    val wrapped = coord - floor(coord.toDouble()).toFloat()
    return if (wrapped < 0f) {
        wrapped + 1f
    } else if (wrapped >= 1f) {
        0f
    } else {
        wrapped
    }
}

/**
 * Returns `true` when [transform] is axis-aligned with finite offsets and integer scales so a
 * baked tile repeats seamlessly at unit UV intervals.
 */
internal fun isUnitPeriodicTransform(transform: TextureTransform): Boolean = transform.rotation == 0f &&
    transform.offsetU.isFinite() &&
    transform.offsetV.isFinite() &&
    transform.scaleU.isFinite() &&
    transform.scaleV.isFinite() &&
    transform.scaleU.toDouble() == floor(transform.scaleU.toDouble()) &&
    transform.scaleV.toDouble() == floor(transform.scaleV.toDouble())

/**
 * Samples a single linear channel at wrapped UV `(u, v)` using bilinear filtering.
 */
internal fun sampleSplitPackBilinearChannel(
    src: ByteArray,
    width: Int,
    height: Int,
    stride: Int,
    channelOffset: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
): Byte {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val vOriented = if (isTopDown) 1f - wv else wv
    val fx = wu * width - 0.5f
    val fy = vOriented * height - 0.5f
    val x0i = floor(fx.toDouble()).toInt()
    val y0i = floor(fy.toDouble()).toInt()
    val tx = fx - x0i
    val ty = fy - y0i
    val x0 = Math.floorMod(x0i, width)
    val x1 = Math.floorMod(x0i + 1, width)
    val y0 = Math.floorMod(y0i, height)
    val y1 = Math.floorMod(y0i + 1, height)

    val c00 = src[(y0 * width + x0) * stride + channelOffset].toInt() and 0xFF
    val c10 = src[(y0 * width + x1) * stride + channelOffset].toInt() and 0xFF
    val c01 = src[(y1 * width + x0) * stride + channelOffset].toInt() and 0xFF
    val c11 = src[(y1 * width + x1) * stride + channelOffset].toInt() and 0xFF

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    val blended = c00 * w00 + c10 * w10 + c01 * w01 + c11 * w11
    return blended.roundToInt().coerceIn(0, 255).toByte()
}

/**
 * Samples RGB channels (bytes `0..2` of 4-byte `RGBA8` pixels) at wrapped UV `(u, v)` using
 * direct linear-byte bilinear interpolation, writing 3 bytes to [dst] at [dstOffset].
 */
internal fun sampleLinearBilinearRgb(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
    dst: ByteArray,
    dstOffset: Int,
) {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val vOriented = if (isTopDown) 1f - wv else wv
    val fx = wu * width - 0.5f
    val fy = vOriented * height - 0.5f
    val x0i = floor(fx.toDouble()).toInt()
    val y0i = floor(fy.toDouble()).toInt()
    val tx = fx - x0i
    val ty = fy - y0i
    val x0 = Math.floorMod(x0i, width)
    val x1 = Math.floorMod(x0i + 1, width)
    val y0 = Math.floorMod(y0i, height)
    val y1 = Math.floorMod(y0i + 1, height)

    val i00 = (y0 * width + x0) * 4
    val i10 = (y0 * width + x1) * 4
    val i01 = (y1 * width + x0) * 4
    val i11 = (y1 * width + x1) * 4

    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    for (c in 0..2) {
        val v00 = src[i00 + c].toInt() and 0xFF
        val v10 = src[i10 + c].toInt() and 0xFF
        val v01 = src[i01 + c].toInt() and 0xFF
        val v11 = src[i11 + c].toInt() and 0xFF
        val blended = v00 * w00 + v10 * w10 + v01 * w01 + v11 * w11
        dst[dstOffset + c] = blended.roundToInt().coerceIn(0, 255).toByte()
    }
}

internal val PBR_PACK_SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
    val s = i / 255f
    if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
}

internal fun pbrPackLinearToSrgbByte(linear: Float): Int {
    val c = linear.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) {
        c * 12.92f
    } else {
        (1.055 * c.toDouble().pow(1.0 / 2.4) - 0.055).toFloat()
    }
    return (s * 255f).roundToInt().coerceIn(0, 255)
}

/**
 * Samples RGB channels (bytes `0..2` of 4-byte `RGBA8` pixels) at wrapped UV `(u, v)` using
 * sRGB-to-linear LUT conversion before bilinear interpolation and linear-to-sRGB re-encoding,
 * writing 3 bytes to [dst] at [dstOffset].
 */
internal fun sampleSrgbBilinearRgb(
    src: ByteArray,
    width: Int,
    height: Int,
    isTopDown: Boolean,
    u: Float,
    v: Float,
    dst: ByteArray,
    dstOffset: Int,
) {
    val wu = wrapUnitCoord(u)
    val wv = wrapUnitCoord(v)
    val fx = wu * width.toFloat() - 0.5f
    val fy = (if (isTopDown) 1f - wv else wv) * height.toFloat() - 0.5f
    val x0 = floor(fx.toDouble()).toInt()
    val y0 = floor(fy.toDouble()).toInt()
    val tx = fx - x0.toFloat()
    val ty = fy - y0.toFloat()
    val ix0 = Math.floorMod(x0, width)
    val ix1 = Math.floorMod(x0 + 1, width)
    val iy0 = Math.floorMod(y0, height)
    val iy1 = Math.floorMod(y0 + 1, height)

    val i00 = (iy0 * width + ix0) * 4
    val i10 = (iy0 * width + ix1) * 4
    val i01 = (iy1 * width + ix0) * 4
    val i11 = (iy1 * width + ix1) * 4

    for (ch in 0 until 3) {
        val c00 = PBR_PACK_SRGB_TO_LINEAR_LUT[src[i00 + ch].toInt() and 0xFF]
        val c10 = PBR_PACK_SRGB_TO_LINEAR_LUT[src[i10 + ch].toInt() and 0xFF]
        val c01 = PBR_PACK_SRGB_TO_LINEAR_LUT[src[i01 + ch].toInt() and 0xFF]
        val c11 = PBR_PACK_SRGB_TO_LINEAR_LUT[src[i11 + ch].toInt() and 0xFF]
        val top = c00 + (c10 - c00) * tx
        val bot = c01 + (c11 - c01) * tx
        dst[dstOffset + ch] = pbrPackLinearToSrgbByte(top + (bot - top) * ty).toByte()
    }
}
