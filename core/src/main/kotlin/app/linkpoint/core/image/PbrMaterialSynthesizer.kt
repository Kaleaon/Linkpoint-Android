package app.linkpoint.core.image

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Configurable parameters for on-device procedural PBR map synthesis from a square diffuse photo.
 *
 * - [seamBlendWidth]: Fraction of the half-tile width blended across wrapped seams (`0f..0.5f`).
 *   `0f` preserves the source pixels without seamless blending.
 * - [normalStrength]: Slope multiplier for tangent-space normal synthesis (`0f..8f`).
 * - [invertNormalY]: Flips the tangent-space normal green channel (DirectX vs OpenGL convention).
 * - [roughnessBias]: Base roughness level modulated by local luminance micro-detail (`0f..1f`).
 * - [metallicFactor]: Uniform metallic channel level written into the packed ORM blue channel (`0f..1f`).
 */
data class PbrSynthesisParams(
    val seamBlendWidth: Float = DEFAULT_SEAM_BLEND_WIDTH,
    val normalStrength: Float = DEFAULT_NORMAL_STRENGTH,
    val invertNormalY: Boolean = false,
    val roughnessBias: Float = DEFAULT_ROUGHNESS_BIAS,
    val metallicFactor: Float = DEFAULT_METALLIC_FACTOR,
) {
    fun clamped(): PbrSynthesisParams = copy(
        seamBlendWidth = seamBlendWidth.coerceIn(0f, MAX_SEAM_BLEND_WIDTH),
        normalStrength = normalStrength.coerceIn(0f, MAX_NORMAL_STRENGTH),
        roughnessBias = roughnessBias.coerceIn(0f, 1f),
        metallicFactor = metallicFactor.coerceIn(0f, 1f),
    )

    companion object {
        const val DEFAULT_SEAM_BLEND_WIDTH: Float = 0.25f
        const val MAX_SEAM_BLEND_WIDTH: Float = 0.5f
        const val DEFAULT_NORMAL_STRENGTH: Float = 2.0f
        const val MAX_NORMAL_STRENGTH: Float = 8.0f
        const val DEFAULT_ROUGHNESS_BIAS: Float = 0.55f
        const val DEFAULT_METALLIC_FACTOR: Float = 0.0f
    }
}

/**
 * Output of [PbrMaterialSynthesizer.synthesize]: three square power-of-two RGBA8 bottom-up maps
 * (`v = 0` at row 0) ready for GPU preview via [LocalTextureRegistry] and J2K encoding for upload.
 *
 * The packed ORM map follows glTF 2.0 channel packing:
 * - Red: Ambient Occlusion (`occlusionTexture`)
 * - Green: Roughness (`metallicRoughnessTexture.g`)
 * - Blue: Metallic (`metallicRoughnessTexture.b`)
 * - Alpha: `255`
 */
class SynthesizedPbrMaps(
    val size: Int,
    val baseColorRgbaBottomUp: ByteArray,
    val normalRgbaBottomUp: ByteArray,
    val ormRgbaBottomUp: ByteArray,
    val params: PbrSynthesisParams,
) {
    /** Approximate total uncompressed pixel memory across all three RGBA8 maps in bytes. */
    val totalPixelBytes: Long = baseColorRgbaBottomUp.size.toLong() +
        normalRgbaBottomUp.size.toLong() +
        ormRgbaBottomUp.size.toLong()
}

/**
 * Pure-Kotlin on-device procedural PBR material synthesizer.
 *
 * Converts a square power-of-two RGBA8 bottom-up diffuse image into:
 * 1. Seamless Base Color via two-pass separable half-tile offset and smoothstep cross-fading.
 * 2. Seamless tangent-space Normal map via wrapping 3x3 Sobel gradients on luminance height.
 * 3. Seamless packed ORM map (R = Ambient Occlusion, G = Roughness, B = Metallic, A = 255).
 *
 * All operations are deterministic, allocation-bounded, and safe to execute on background worker threads.
 */
object PbrMaterialSynthesizer {

    /**
     * Synthesize seamless Base Color, tangent-space Normal, and packed ORM maps from [rgbaBottomUp].
     *
     * When [reuseInputBuffer] is true, the caller transfers ownership of [rgbaBottomUp] so
     * [makeSeamless] overwrites it in place during Pass 2 instead of allocating a third full-size
     * RGBA8 buffer.
     */
    fun synthesize(
        size: Int,
        rgbaBottomUp: ByteArray,
        params: PbrSynthesisParams = PbrSynthesisParams(),
        reuseInputBuffer: Boolean = false,
    ): SynthesizedPbrMaps {
        require(size in 1..LocalTextureRegistry.MAX_DIMENSION && LocalTextureRegistry.isPowerOfTwo(size)) {
            "PBR synthesis size must be a power of two in 1..${LocalTextureRegistry.MAX_DIMENSION} (got $size)"
        }
        val expectedBytes = size.toLong() * size.toLong() * 4L
        require(rgbaBottomUp.size.toLong() == expectedBytes) {
            "Expected $expectedBytes RGBA8 bytes for ${size}x$size, got ${rgbaBottomUp.size}"
        }
        val safeParams = params.clamped()
        val seamlessBase = makeSeamless(
            size = size,
            rgbaBottomUp = rgbaBottomUp,
            seamBlendWidth = safeParams.seamBlendWidth,
            reuseInputBuffer = reuseInputBuffer,
        )
        val luminance = computeLuminance(size, seamlessBase)
        val normalMap = synthesizeNormalMap(
            size = size,
            luminance = luminance,
            strength = safeParams.normalStrength,
            invertY = safeParams.invertNormalY,
        )
        val ormMap = synthesizeOrmMap(
            size = size,
            luminance = luminance,
            roughnessBias = safeParams.roughnessBias,
            metallicFactor = safeParams.metallicFactor,
        )
        return SynthesizedPbrMaps(
            size = size,
            baseColorRgbaBottomUp = seamlessBase,
            normalRgbaBottomUp = normalMap,
            ormRgbaBottomUp = ormMap,
            params = safeParams,
        )
    }

    /**
     * Two-pass separable 1D seamless tile synthesis.
     *
     * Pass 1 shifts horizontally by `size / 2` so the outer X borders become continuous and blends
     * across the center X seam using the unshifted pixels. Pass 2 applies the identical 1D wrap
     * vertically on the horizontally-seamless intermediate buffer, guaranteeing continuity across
     * both horizontal and vertical tile boundaries without corner artifacts.
     *
     * When [reuseInputBuffer] is true, Pass 2 writes directly into [rgbaBottomUp] (which is no
     * longer read after Pass 1 completes), and `horizontal` becomes eligible for GC as soon as
     * this method returns—before luminance, normal, and ORM buffers are allocated.
     */
    internal fun makeSeamless(
        size: Int,
        rgbaBottomUp: ByteArray,
        seamBlendWidth: Float,
        reuseInputBuffer: Boolean = false,
    ): ByteArray {
        val clampedBlend = seamBlendWidth.coerceIn(0f, PbrSynthesisParams.MAX_SEAM_BLEND_WIDTH)
        if (clampedBlend <= 0f || size <= 1) {
            return if (reuseInputBuffer) rgbaBottomUp else rgbaBottomUp.copyOf()
        }
        val half = size / 2
        val band = (clampedBlend * 2f).coerceIn(0.02f, 1f)
        val weights = FloatArray(size) { coord ->
            val distFromCenterSeam = abs(coord - half).toFloat() / half.toFloat()
            smoothstep(0f, band, distFromCenterSeam)
        }

        val horizontal = ByteArray(rgbaBottomUp.size)
        for (y in 0 until size) {
            val rowBase = y * size
            for (x in 0 until size) {
                val w = weights[x]
                val invW = 1f - w
                val shiftedX = (x + half) and (size - 1)
                val srcIdx = (rowBase + x) * 4
                val shiftIdx = (rowBase + shiftedX) * 4
                horizontal[srcIdx] = blendByte(rgbaBottomUp[srcIdx], rgbaBottomUp[shiftIdx], invW, w)
                horizontal[srcIdx + 1] = blendByte(rgbaBottomUp[srcIdx + 1], rgbaBottomUp[shiftIdx + 1], invW, w)
                horizontal[srcIdx + 2] = blendByte(rgbaBottomUp[srcIdx + 2], rgbaBottomUp[shiftIdx + 2], invW, w)
                horizontal[srcIdx + 3] = blendByte(rgbaBottomUp[srcIdx + 3], rgbaBottomUp[shiftIdx + 3], invW, w)
            }
        }

        val output = if (reuseInputBuffer) rgbaBottomUp else ByteArray(rgbaBottomUp.size)
        for (y in 0 until size) {
            val w = weights[y]
            val invW = 1f - w
            val shiftedY = (y + half) and (size - 1)
            val rowBase = y * size
            val shiftedRowBase = shiftedY * size
            for (x in 0 until size) {
                val srcIdx = (rowBase + x) * 4
                val shiftIdx = (shiftedRowBase + x) * 4
                output[srcIdx] = blendByte(horizontal[srcIdx], horizontal[shiftIdx], invW, w)
                output[srcIdx + 1] = blendByte(horizontal[srcIdx + 1], horizontal[shiftIdx + 1], invW, w)
                output[srcIdx + 2] = blendByte(horizontal[srcIdx + 2], horizontal[shiftIdx + 2], invW, w)
                output[srcIdx + 3] = blendByte(horizontal[srcIdx + 3], horizontal[shiftIdx + 3], invW, w)
            }
        }
        return output
    }

    private fun computeLuminance(size: Int, rgba: ByteArray): FloatArray {
        val count = size * size
        val lum = FloatArray(count)
        for (i in 0 until count) {
            val base = i * 4
            val r = (rgba[base].toInt() and 0xFF) / 255f
            val g = (rgba[base + 1].toInt() and 0xFF) / 255f
            val b = (rgba[base + 2].toInt() and 0xFF) / 255f
            lum[i] = 0.2126f * r + 0.7152f * g + 0.0722f * b
        }
        return lum
    }

    private fun synthesizeNormalMap(
        size: Int,
        luminance: FloatArray,
        strength: Float,
        invertY: Boolean,
    ): ByteArray {
        val out = ByteArray(size * size * 4)
        val mask = size - 1
        val ySign = if (invertY) 1f else -1f
        for (y in 0 until size) {
            val ym1 = ((y - 1) and mask) * size
            val y0 = y * size
            val yp1 = ((y + 1) and mask) * size
            for (x in 0 until size) {
                val xm1 = (x - 1) and mask
                val xp1 = (x + 1) and mask

                val tl = luminance[yp1 + xm1]
                val t = luminance[yp1 + x]
                val tr = luminance[yp1 + xp1]
                val l = luminance[y0 + xm1]
                val r = luminance[y0 + xp1]
                val bl = luminance[ym1 + xm1]
                val b = luminance[ym1 + x]
                val br = luminance[ym1 + xp1]

                val gx = (tr + 2f * r + br) - (tl + 2f * l + bl)
                val gy = (tl + 2f * t + tr) - (bl + 2f * b + br)

                val nx = -gx * strength
                val ny = gy * strength * ySign
                val nz = 1f
                val invLen = 1f / sqrt(nx * nx + ny * ny + nz * nz)

                val outIdx = (y0 + x) * 4
                out[outIdx] = encodeNormalizedByte(nx * invLen * 0.5f + 0.5f)
                out[outIdx + 1] = encodeNormalizedByte(ny * invLen * 0.5f + 0.5f)
                out[outIdx + 2] = encodeNormalizedByte(nz * invLen * 0.5f + 0.5f)
                out[outIdx + 3] = 0xFF.toByte()
            }
        }
        return out
    }

    private fun synthesizeOrmMap(
        size: Int,
        luminance: FloatArray,
        roughnessBias: Float,
        metallicFactor: Float,
    ): ByteArray {
        val out = ByteArray(size * size * 4)
        val mask = size - 1
        val metallicByte = encodeNormalizedByte(metallicFactor)
        for (y in 0 until size) {
            val ym1 = ((y - 1) and mask) * size
            val y0 = y * size
            val yp1 = ((y + 1) and mask) * size
            for (x in 0 until size) {
                val xm1 = (x - 1) and mask
                val xp1 = (x + 1) and mask

                val center = luminance[y0 + x]
                val avg = (
                    luminance[yp1 + xm1] + luminance[yp1 + x] + luminance[yp1 + xp1] +
                        luminance[y0 + xm1] + center + luminance[y0 + xp1] +
                        luminance[ym1 + xm1] + luminance[ym1 + x] + luminance[ym1 + xp1]
                    ) / 9f

                val cavity = (avg - center).coerceAtLeast(0f)
                val occlusion = (1f - cavity * 2.2f - (1f - center) * 0.2f).coerceIn(0.35f, 1f)

                val microDetail = abs(center - avg)
                val roughness = (roughnessBias + microDetail * 0.65f - (center - 0.5f) * 0.15f)
                    .coerceIn(0.04f, 1f)

                val outIdx = (y0 + x) * 4
                out[outIdx] = encodeNormalizedByte(occlusion)
                out[outIdx + 1] = encodeNormalizedByte(roughness)
                out[outIdx + 2] = metallicByte
                out[outIdx + 3] = 0xFF.toByte()
            }
        }
        return out
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x < edge0) 0f else 1f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun blendByte(a: Byte, b: Byte, wa: Float, wb: Float): Byte {
        val va = a.toInt() and 0xFF
        val vb = b.toInt() and 0xFF
        return (va * wa + vb * wb).roundToInt().coerceIn(0, 255).toByte()
    }

    private fun encodeNormalizedByte(value: Float): Byte = (value.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
}
