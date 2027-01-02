package app.linkpoint.core.image

import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

object TextureOps {
    /**
     * Iteratively 2×2 box-filter an oversized [J2kImage] until both dimensions fit within
     * [targetMaxDimension]. Images that already fit are returned unchanged with zero allocations.
     *
     * When [usage] is [TextureUsage.TANGENT_NORMAL] and [img] has at least 3 channels, averaged RGB
     * tangent-space normals are renormalized to unit length (with linear alpha averaging when 4
     * channels are present), matching [buildNormalMipChain].
     *
     * When [usage] is [TextureUsage.SRGB_COLOR], color channels (`0..2` for 3+ channels, or
     * luminance channel `0` for 1–2 channels) are decoded via [SRGB_TO_LINEAR_LUT], averaged in
     * linear light, and re-encoded via [linearToSrgbByte], while remaining alpha channels are
     * averaged linearly.
     */
    fun downsampleToMaxDimension(
        img: J2kImage,
        targetMaxDimension: Int,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): J2kImage {
        val limit = targetMaxDimension.coerceAtLeast(1)
        val c = img.components
        if (img.width <= 0 || img.height <= 0 || c <= 0 || (img.width <= limit && img.height <= limit)) {
            return img
        }
        val renormalizeNormals = usage == TextureUsage.TANGENT_NORMAL && c >= 3
        val srgbColor = usage.isSrgbColor
        val srgbChannelCount = if (c >= 3) 3 else 1
        val srgbToLin = SRGB_TO_LINEAR_LUT
        val scaleToSigned = 2.0f / 255.0f
        var cw = img.width
        var ch = img.height
        var cur = img.data
        while (cw > limit || ch > limit) {
            val nw = max(1, cw / 2)
            val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * c)
            for (y in 0 until nh) {
                val y0 = minOf(2 * y, ch - 1)
                val y1 = minOf(2 * y + 1, ch - 1)
                for (x in 0 until nw) {
                    val x0 = minOf(2 * x, cw - 1)
                    val x1 = minOf(2 * x + 1, cw - 1)
                    val i00 = (y0 * cw + x0) * c
                    val i10 = (y0 * cw + x1) * c
                    val i01 = (y1 * cw + x0) * c
                    val i11 = (y1 * cw + x1) * c
                    val dst = (y * nw + x) * c
                    if (renormalizeNormals) {
                        val rSum = (cur[i00].toInt() and 0xFF) + (cur[i10].toInt() and 0xFF) +
                            (cur[i01].toInt() and 0xFF) + (cur[i11].toInt() and 0xFF)
                        val gSum = (cur[i00 + 1].toInt() and 0xFF) + (cur[i10 + 1].toInt() and 0xFF) +
                            (cur[i01 + 1].toInt() and 0xFF) + (cur[i11 + 1].toInt() and 0xFF)
                        val bSum = (cur[i00 + 2].toInt() and 0xFF) + (cur[i10 + 2].toInt() and 0xFF) +
                            (cur[i01 + 2].toInt() and 0xFF) + (cur[i11 + 2].toInt() and 0xFF)
                        var nx = (rSum * scaleToSigned - 4.0f) * 0.25f
                        var ny = (gSum * scaleToSigned - 4.0f) * 0.25f
                        var nz = (bSum * scaleToSigned - 4.0f) * 0.25f
                        val lenSq = nx * nx + ny * ny + nz * nz
                        if (lenSq < 1e-4f) {
                            nx = 0.0f
                            ny = 0.0f
                            nz = 1.0f
                        } else {
                            val invLen = 1.0f / sqrt(lenSq)
                            nx *= invLen
                            ny *= invLen
                            nz *= invLen
                        }
                        next[dst] = ((nx * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                        next[dst + 1] = ((ny * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                        next[dst + 2] = ((nz * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                        if (c >= 4) {
                            val aSum = (cur[i00 + 3].toInt() and 0xFF) + (cur[i10 + 3].toInt() and 0xFF) +
                                (cur[i01 + 3].toInt() and 0xFF) + (cur[i11 + 3].toInt() and 0xFF)
                            next[dst + 3] = ((aSum + 2) shr 2).coerceIn(0, 255).toByte()
                        }
                    } else if (srgbColor) {
                        if (c >= 4) {
                            val a00 = cur[i00 + 3].toInt() and 0xFF
                            val a10 = cur[i10 + 3].toInt() and 0xFF
                            val a01 = cur[i01 + 3].toInt() and 0xFF
                            val a11 = cur[i11 + 3].toInt() and 0xFF
                            val aSum = a00 + a10 + a01 + a11
                            if (aSum > 0) {
                                val invASum = 1.0f / aSum.toFloat()
                                for (k in 0..2) {
                                    val linAvg = (
                                        srgbToLin[cur[i00 + k].toInt() and 0xFF] * a00 +
                                            srgbToLin[cur[i10 + k].toInt() and 0xFF] * a10 +
                                            srgbToLin[cur[i01 + k].toInt() and 0xFF] * a01 +
                                            srgbToLin[cur[i11 + k].toInt() and 0xFF] * a11
                                        ) * invASum
                                    next[dst + k] = linearToSrgbByte(linAvg)
                                }
                            } else {
                                for (k in 0..2) {
                                    val linAvg = (
                                        srgbToLin[cur[i00 + k].toInt() and 0xFF] +
                                            srgbToLin[cur[i10 + k].toInt() and 0xFF] +
                                            srgbToLin[cur[i01 + k].toInt() and 0xFF] +
                                            srgbToLin[cur[i11 + k].toInt() and 0xFF]
                                        ) * 0.25f
                                    next[dst + k] = linearToSrgbByte(linAvg)
                                }
                            }
                            next[dst + 3] = ((aSum + 2) ushr 2).toByte()
                            for (k in 4 until c) {
                                val sum = (cur[i00 + k].toInt() and 0xFF) + (cur[i10 + k].toInt() and 0xFF) +
                                    (cur[i01 + k].toInt() and 0xFF) + (cur[i11 + k].toInt() and 0xFF)
                                next[dst + k] = ((sum + 2) ushr 2).toByte()
                            }
                        } else {
                            for (k in 0 until srgbChannelCount) {
                                val linAvg = (
                                    srgbToLin[cur[i00 + k].toInt() and 0xFF] +
                                        srgbToLin[cur[i10 + k].toInt() and 0xFF] +
                                        srgbToLin[cur[i01 + k].toInt() and 0xFF] +
                                        srgbToLin[cur[i11 + k].toInt() and 0xFF]
                                    ) * 0.25f
                                next[dst + k] = linearToSrgbByte(linAvg)
                            }
                            for (k in srgbChannelCount until c) {
                                val sum = (cur[i00 + k].toInt() and 0xFF) + (cur[i10 + k].toInt() and 0xFF) +
                                    (cur[i01 + k].toInt() and 0xFF) + (cur[i11 + k].toInt() and 0xFF)
                                next[dst + k] = ((sum + 2) ushr 2).toByte()
                            }
                        }
                    } else {
                        for (k in 0 until c) {
                            val sum = (cur[i00 + k].toInt() and 0xFF) + (cur[i10 + k].toInt() and 0xFF) +
                                (cur[i01 + k].toInt() and 0xFF) + (cur[i11 + k].toInt() and 0xFF)
                            next[dst + k] = ((sum + 2) ushr 2).toByte()
                        }
                    }
                }
            }
            cur = next
            cw = nw
            ch = nh
        }
        return J2kImage(cw, ch, c, cur)
    }

    /**
     * Expand a decoded image to RGBA, flip it so row 0 is the bottom, and optionally build
     * the CPU mip chain. Pass [generateCpuMipChain] = false when the GPU generates hardware
     * mipmaps (`glGenerateMipmap` / `Texture.generateMipmaps`), saving CPU box-filtering & RAM.
     */
    fun fromImage(
        img: J2kImage,
        isPreviewMip: Boolean = false,
        generateCpuMipChain: Boolean = true,
        targetMaxDimension: Int = max(img.width, img.height),
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): TextureData {
        val capped = downsampleToMaxDimension(img, targetMaxDimension, usage)
        val w = capped.width
        val h = capped.height
        val c = capped.components
        val rgba = ByteArray(w * h * 4)
        var hasAlpha = false
        var hasOpaque = false
        for (y in 0 until h) {
            val srcRow = h - 1 - y // flip: SL texture space has v = 0 at the bottom
            for (x in 0 until w) {
                val s = (srcRow * w + x) * c
                val d = (y * w + x) * 4
                when (c) {
                    1 -> {
                        val g = capped.data[s]
                        rgba[d] = g
                        rgba[d + 1] = g
                        rgba[d + 2] = g
                        rgba[d + 3] = -1
                    }

                    2 -> {
                        val g = capped.data[s]
                        rgba[d] = g
                        rgba[d + 1] = g
                        rgba[d + 2] = g
                        rgba[d + 3] = capped.data[s + 1]
                    }

                    3 -> {
                        rgba[d] = capped.data[s]
                        rgba[d + 1] = capped.data[s + 1]
                        rgba[d + 2] = capped.data[s + 2]
                        rgba[d + 3] = -1
                    }

                    else -> {
                        rgba[d] = capped.data[s]
                        rgba[d + 1] = capped.data[s + 1]
                        rgba[d + 2] = capped.data[s + 2]
                        rgba[d + 3] = capped.data[s + 3]
                    }
                }
                if (c == 2 || c == 4) {
                    val a = rgba[d + 3]
                    if (a != (-1).toByte()) hasAlpha = true
                    if (a != 0.toByte()) hasOpaque = true
                }
            }
        }
        val fullyTransparent = (c == 2 || c == 4) && w > 0 && h > 0 && !hasOpaque
        val levels = if (generateCpuMipChain) mipChain(rgba, w, h, usage) else listOf(rgba)
        return TextureData(w, h, hasAlpha, levels, fullyTransparent, isPreviewMip, targetMaxDimension, usage = usage)
    }

    /** Expanded top-down RGBA8 level-0 buffer ready for native ASTC/ETC2 block compression. */
    class TopDownRgba(
        val rgba: ByteArray,
        val hasAlpha: Boolean,
        val isFullyTransparent: Boolean,
    )

    /**
     * Expand a decoded [J2kImage] directly to top-row-first RGBA8 (no vertical flip) for
     * Filament-oriented block compression, computing alpha presence and full-transparency flags.
     */
    fun toTopDownRgba(img: J2kImage): TopDownRgba {
        val w = img.width
        val h = img.height
        val c = img.components
        val pixelCount = w * h
        val rgba = ByteArray(pixelCount * 4)
        var hasAlpha = false
        var hasOpaque = false
        for (i in 0 until pixelCount) {
            val s = i * c
            val d = i * 4
            when (c) {
                1 -> {
                    val g = img.data[s]
                    rgba[d] = g
                    rgba[d + 1] = g
                    rgba[d + 2] = g
                    rgba[d + 3] = -1
                }

                2 -> {
                    val g = img.data[s]
                    rgba[d] = g
                    rgba[d + 1] = g
                    rgba[d + 2] = g
                    rgba[d + 3] = img.data[s + 1]
                }

                3 -> {
                    rgba[d] = img.data[s]
                    rgba[d + 1] = img.data[s + 1]
                    rgba[d + 2] = img.data[s + 2]
                    rgba[d + 3] = -1
                }

                else -> {
                    rgba[d] = img.data[s]
                    rgba[d + 1] = img.data[s + 1]
                    rgba[d + 2] = img.data[s + 2]
                    rgba[d + 3] = img.data[s + 3]
                }
            }
            if (c == 2 || c == 4) {
                val a = rgba[d + 3]
                if (a != (-1).toByte()) hasAlpha = true
                if (a != 0.toByte()) hasOpaque = true
            }
        }
        val fullyTransparent = (c == 2 || c == 4) && w > 0 && h > 0 && !hasOpaque
        return TopDownRgba(rgba, hasAlpha, fullyTransparent)
    }

    /** Pack bottom-up RGBA8 texels into tightly-packed little-endian RGB565 (2 bytes/pixel) for opaque GLES textures. */
    fun packRgb565(rgba: ByteArray, pixelCount: Int): ByteArray {
        val count = minOf(pixelCount, rgba.size / 4).coerceAtLeast(0)
        val out = ByteArray(count * 2)
        var s = 0
        var d = 0
        for (i in 0 until count) {
            val r = (rgba[s].toInt() and 0xFF) ushr 3
            val g = (rgba[s + 1].toInt() and 0xFF) ushr 2
            val b = (rgba[s + 2].toInt() and 0xFF) ushr 3
            val packed = (r shl 11) or (g shl 5) or b
            out[d] = (packed and 0xFF).toByte()
            out[d + 1] = ((packed ushr 8) and 0xFF).toByte()
            s += 4
            d += 2
        }
        return out
    }

    /** Pack RGBA8 texels into tightly-packed native-order 16-bit RGB565 (2 bytes/pixel). */
    fun packRgb565NativeOrder(rgba: ByteArray, pixelCount: Int): ByteArray {
        val count = minOf(pixelCount, rgba.size / 4).coerceAtLeast(0)
        val out = ByteArray(count * 2)
        val bigEndian = ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN
        var s = 0
        var d = 0
        for (i in 0 until count) {
            val r = (rgba[s].toInt() and 0xFF) ushr 3
            val g = (rgba[s + 1].toInt() and 0xFF) ushr 2
            val b = (rgba[s + 2].toInt() and 0xFF) ushr 3
            val packed = (r shl 11) or (g shl 5) or b
            if (bigEndian) {
                out[d] = ((packed ushr 8) and 0xFF).toByte()
                out[d + 1] = (packed and 0xFF).toByte()
            } else {
                out[d] = (packed and 0xFF).toByte()
                out[d + 1] = ((packed ushr 8) and 0xFF).toByte()
            }
            s += 4
            d += 2
        }
        return out
    }

    /** Copy RGBA8 rows in reverse vertical order (e.g. bottom-up SL layout to top-down Filament layout). */
    fun flipRgbaVertical(rgba: ByteArray, w: Int, h: Int): ByteArray {
        if (w <= 0 || h <= 0) return ByteArray(0)
        val expectedBytesLong = w.toLong() * h.toLong() * 4L
        if (expectedBytesLong > Int.MAX_VALUE.toLong()) return ByteArray(0)
        val expectedBytes = expectedBytesLong.toInt()
        if (rgba.size < expectedBytes) return rgba.copyOf()
        if (h == 1) return rgba.copyOf(expectedBytes)
        val rowBytes = w * 4
        val out = ByteArray(expectedBytes)
        for (y in 0 until h) {
            val srcOffset = (h - 1 - y) * rowBytes
            val dstOffset = y * rowBytes
            System.arraycopy(rgba, srcOffset, out, dstOffset, rowBytes)
        }
        return out
    }

    /** Pack bottom-up RGBA8 texels into top-down native-order 16-bit RGB565 (2 bytes/pixel) in one pass. */
    fun flipAndPackRgb565NativeOrder(rgba: ByteArray, w: Int, h: Int): ByteArray {
        if (w <= 0 || h <= 0) return ByteArray(0)
        val rowBytes = w * 4
        if (rgba.size < rowBytes * h) return ByteArray(0)
        val out = ByteArray(w * h * 2)
        val bigEndian = ByteOrder.nativeOrder() == ByteOrder.BIG_ENDIAN
        var d = 0
        for (y in h - 1 downTo 0) {
            var s = y * rowBytes
            for (x in 0 until w) {
                val r = (rgba[s].toInt() and 0xFF) ushr 3
                val g = (rgba[s + 1].toInt() and 0xFF) ushr 2
                val b = (rgba[s + 2].toInt() and 0xFF) ushr 3
                val packed = (r shl 11) or (g shl 5) or b
                if (bigEndian) {
                    out[d] = ((packed ushr 8) and 0xFF).toByte()
                    out[d + 1] = (packed and 0xFF).toByte()
                } else {
                    out[d] = (packed and 0xFF).toByte()
                    out[d + 1] = ((packed ushr 8) and 0xFF).toByte()
                }
                s += 4
                d += 2
            }
        }
        return out
    }

    private const val LINEAR_TO_SRGB_LUT_STEPS = 4096

    /** Precomputed IEC 61966-2-1 sRGB byte -> linear float lookup table. */
    private val SRGB_TO_LINEAR_LUT: FloatArray = FloatArray(256) { i ->
        val s = i / 255.0
        val linear = if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        linear.toFloat()
    }

    /** Precomputed IEC 61966-2-1 linear [0, 1] -> sRGB byte lookup table (4096 steps). */
    private val LINEAR_TO_SRGB_LUT: ByteArray = ByteArray(LINEAR_TO_SRGB_LUT_STEPS + 1) { i ->
        val c = i.toDouble() / LINEAR_TO_SRGB_LUT_STEPS.toDouble()
        val s = if (c <= 0.0031308) 12.92 * c else 1.055 * c.pow(1.0 / 2.4) - 0.055
        (s * 255.0).roundToInt().coerceIn(0, 255).toByte()
    }

    private fun linearToSrgbByte(linear: Float): Byte {
        val clamped = linear.coerceIn(0f, 1f)
        val idx = (clamped * LINEAR_TO_SRGB_LUT_STEPS + 0.5f).toInt().coerceIn(0, LINEAR_TO_SRGB_LUT_STEPS)
        return LINEAR_TO_SRGB_LUT[idx]
    }

    internal const val DEFAULT_ALPHA_MASK_CUTOFF: Float = 0.5f
    private const val MAX_ALPHA_COVERAGE_SCALE: Float = 8.0f
    private const val ALPHA_COVERAGE_SEARCH_ITERATIONS: Int = 12

    /**
     * Compute the fraction of texels in [rgba] (`w * h * 4` bytes) whose alpha channel passes
     * [alphaCutoff] (`alpha >= ceil(alphaCutoff * 255)`).
     */
    internal fun computeAlphaCoverage(
        rgba: ByteArray,
        w: Int,
        h: Int,
        alphaCutoff: Float = DEFAULT_ALPHA_MASK_CUTOFF,
    ): Float {
        if (w <= 0 || h <= 0) return 0f
        val pixelCount = w * h
        if (rgba.size < pixelCount * 4) return 0f
        val cutoffByte = ceil(alphaCutoff * 255.0f).toInt().coerceIn(1, 255)
        var passing = 0
        var offset = 3
        for (i in 0 until pixelCount) {
            if ((rgba[offset].toInt() and 0xFF) >= cutoffByte) {
                passing++
            }
            offset += 4
        }
        return passing.toFloat() / pixelCount.toFloat()
    }

    /**
     * Scale the alpha channel of [rgba] in-place so the fraction of texels passing [alphaCutoff]
     * matches [targetCoverage] as closely as possible (binary search in `[0, 8]` anchored at `1.0`).
     */
    internal fun scaleAlphaForCoverage(
        rgba: ByteArray,
        w: Int,
        h: Int,
        targetCoverage: Float,
        alphaCutoff: Float = DEFAULT_ALPHA_MASK_CUTOFF,
    ) {
        if (w <= 0 || h <= 0) return
        if (targetCoverage <= 0f || targetCoverage >= 1f || alphaCutoff <= 0f || alphaCutoff >= 1f) return
        val pixelCount = w * h
        if (rgba.size < pixelCount * 4) return
        val cutoffByte = ceil(alphaCutoff * 255.0f).toInt().coerceIn(1, 255)
        val invPixels = 1.0f / pixelCount.toFloat()

        fun coverageAt(scale: Float): Float {
            var passing = 0
            var offset = 3
            for (i in 0 until pixelCount) {
                val scaled = ((rgba[offset].toInt() and 0xFF) * scale).roundToInt().coerceIn(0, 255)
                if (scaled >= cutoffByte) {
                    passing++
                }
                offset += 4
            }
            return passing.toFloat() * invPixels
        }

        var bestScale = 1.0f
        var bestErr = abs(coverageAt(1.0f) - targetCoverage)
        if (bestErr == 0f) return

        var lo = 0.0f
        var hi = MAX_ALPHA_COVERAGE_SCALE
        for (iter in 0 until ALPHA_COVERAGE_SEARCH_ITERATIONS) {
            val mid = (lo + hi) * 0.5f
            val cov = coverageAt(mid)
            val err = abs(cov - targetCoverage)
            if (err < bestErr || (err == bestErr && abs(mid - 1.0f) < abs(bestScale - 1.0f))) {
                bestErr = err
                bestScale = mid
            }
            if (cov < targetCoverage) {
                lo = mid
            } else {
                hi = mid
            }
        }

        if (bestScale == 1.0f) return
        var offset = 3
        for (i in 0 until pixelCount) {
            val scaled = ((rgba[offset].toInt() and 0xFF) * bestScale).roundToInt().coerceIn(0, 255)
            rgba[offset] = scaled.toByte()
            offset += 4
        }
    }

    /**
     * Build a full top-down sRGB-aware CPU mipmap chain down to 1x1.
     *
     * Decodes RGB bytes from sRGB to linear float via lookup tables, computes alpha-weighted 2x2
     * averages in linear space (falling back to an unweighted linear average only when all four
     * alphas are zero), re-encodes RGB back to sRGB (averaging alpha linearly), optionally scales
     * lower mip levels' alpha channel to preserve level-0 [alphaCutoff] coverage when
     * [preserveAlphaCoverage] is enabled for `MASK` cutout textures, and optionally packs every
     * top-down level to native-order 16-bit `RGB565` from the full-precision 8-bit sRGB level so
     * 5-6-5 quantization never compounds across mip levels.
     */
    fun buildSrgbMipChain(
        rgba: ByteArray,
        w: Int,
        h: Int,
        flipSourceVertically: Boolean = false,
        packRgb565: Boolean = false,
        preserveAlphaCoverage: Boolean = false,
        alphaCutoff: Float = DEFAULT_ALPHA_MASK_CUTOFF,
    ): List<ByteArray> {
        if (w <= 0 || h <= 0 || rgba.size < w * h * 4) return emptyList()
        val out = ArrayList<ByteArray>()
        var cw = w
        var ch = h
        var cur = if (flipSourceVertically) flipRgbaVertical(rgba, w, h) else rgba
        val srgbToLin = SRGB_TO_LINEAR_LUT
        val targetCoverage = if (preserveAlphaCoverage && !packRgb565 && alphaCutoff > 0f && alphaCutoff < 1f) {
            computeAlphaCoverage(cur, cw, ch, alphaCutoff)
        } else {
            0f
        }
        val applyCoverageScaling =
            preserveAlphaCoverage && !packRgb565 && targetCoverage > 0f && targetCoverage < 1f
        var level = 0
        while (true) {
            out += when {
                packRgb565 -> packRgb565NativeOrder(cur, cw * ch)

                applyCoverageScaling && level > 0 -> {
                    val scaled = cur.copyOf()
                    scaleAlphaForCoverage(scaled, cw, ch, targetCoverage, alphaCutoff)
                    scaled
                }

                else -> cur
            }
            if (cw <= 1 && ch <= 1) break
            val nw = max(1, cw / 2)
            val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * 4)
            for (y in 0 until nh) {
                val y0 = minOf(2 * y, ch - 1)
                val y1 = minOf(2 * y + 1, ch - 1)
                val row0 = y0 * cw
                val row1 = y1 * cw
                val dstRow = y * nw
                for (x in 0 until nw) {
                    val x0 = minOf(2 * x, cw - 1)
                    val x1 = minOf(2 * x + 1, cw - 1)
                    val i00 = (row0 + x0) * 4
                    val i10 = (row0 + x1) * 4
                    val i01 = (row1 + x0) * 4
                    val i11 = (row1 + x1) * 4
                    val a00 = cur[i00 + 3].toInt() and 0xFF
                    val a10 = cur[i10 + 3].toInt() and 0xFF
                    val a01 = cur[i01 + 3].toInt() and 0xFF
                    val a11 = cur[i11 + 3].toInt() and 0xFF
                    val aSum = a00 + a10 + a01 + a11
                    val rLin: Float
                    val gLin: Float
                    val bLin: Float
                    if (aSum > 0) {
                        val invASum = 1.0f / aSum.toFloat()
                        rLin = (
                            srgbToLin[cur[i00].toInt() and 0xFF] * a00 +
                                srgbToLin[cur[i10].toInt() and 0xFF] * a10 +
                                srgbToLin[cur[i01].toInt() and 0xFF] * a01 +
                                srgbToLin[cur[i11].toInt() and 0xFF] * a11
                            ) * invASum
                        gLin = (
                            srgbToLin[cur[i00 + 1].toInt() and 0xFF] * a00 +
                                srgbToLin[cur[i10 + 1].toInt() and 0xFF] * a10 +
                                srgbToLin[cur[i01 + 1].toInt() and 0xFF] * a01 +
                                srgbToLin[cur[i11 + 1].toInt() and 0xFF] * a11
                            ) * invASum
                        bLin = (
                            srgbToLin[cur[i00 + 2].toInt() and 0xFF] * a00 +
                                srgbToLin[cur[i10 + 2].toInt() and 0xFF] * a10 +
                                srgbToLin[cur[i01 + 2].toInt() and 0xFF] * a01 +
                                srgbToLin[cur[i11 + 2].toInt() and 0xFF] * a11
                            ) * invASum
                    } else {
                        rLin = (
                            srgbToLin[cur[i00].toInt() and 0xFF] +
                                srgbToLin[cur[i10].toInt() and 0xFF] +
                                srgbToLin[cur[i01].toInt() and 0xFF] +
                                srgbToLin[cur[i11].toInt() and 0xFF]
                            ) * 0.25f
                        gLin = (
                            srgbToLin[cur[i00 + 1].toInt() and 0xFF] +
                                srgbToLin[cur[i10 + 1].toInt() and 0xFF] +
                                srgbToLin[cur[i01 + 1].toInt() and 0xFF] +
                                srgbToLin[cur[i11 + 1].toInt() and 0xFF]
                            ) * 0.25f
                        bLin = (
                            srgbToLin[cur[i00 + 2].toInt() and 0xFF] +
                                srgbToLin[cur[i10 + 2].toInt() and 0xFF] +
                                srgbToLin[cur[i01 + 2].toInt() and 0xFF] +
                                srgbToLin[cur[i11 + 2].toInt() and 0xFF]
                            ) * 0.25f
                    }
                    val d = (dstRow + x) * 4
                    next[d] = linearToSrgbByte(rLin)
                    next[d + 1] = linearToSrgbByte(gLin)
                    next[d + 2] = linearToSrgbByte(bLin)
                    next[d + 3] = ((aSum + 2) ushr 2).toByte()
                }
            }
            cur = next
            cw = nw
            ch = nh
            level++
        }
        return out
    }

    /**
     * Box-filtered 4-channel RGBA8 mip chain down to 1x1, dispatching by [usage]:
     * - [TextureUsage.SRGB_COLOR] / [TextureUsage.SRGB_COLOR_ALPHA_MASK]: alpha-weighted
     *   linear-light sRGB filtering via [buildSrgbMipChain] (with coverage preservation for masks).
     * - [TextureUsage.TANGENT_NORMAL]: tangent-space normal renormalization via [buildNormalMipChain]
     *   with `hasAlpha = true` so every level stays 4-channel `RGBA8`.
     * - All other usages: linear byte averaging.
     */
    fun mipChain(
        base: ByteArray,
        w: Int,
        h: Int,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): List<ByteArray> {
        if (w <= 0 || h <= 0) return listOf(base)
        if (usage.isSrgbColor) {
            return buildSrgbMipChain(
                rgba = base,
                w = w,
                h = h,
                flipSourceVertically = false,
                packRgb565 = false,
                preserveAlphaCoverage = usage.preservesAlphaCoverage,
            )
        }
        if (usage == TextureUsage.TANGENT_NORMAL) {
            return buildNormalMipChain(base, w, h, hasAlpha = true)
        }
        val out = ArrayList<ByteArray>()
        out += base
        var cw = w
        var ch = h
        var cur = base
        while (cw > 1 || ch > 1) {
            val nw = max(1, cw / 2)
            val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * 4)
            for (y in 0 until nh) {
                for (x in 0 until nw) {
                    val x0 = minOf(2 * x, cw - 1)
                    val x1 = minOf(2 * x + 1, cw - 1)
                    val y0 = minOf(2 * y, ch - 1)
                    val y1 = minOf(2 * y + 1, ch - 1)
                    for (k in 0..3) {
                        val s = (cur[(y0 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y0 * cw + x1) * 4 + k].toInt() and 0xFF) +
                            (cur[(y1 * cw + x0) * 4 + k].toInt() and 0xFF) + (cur[(y1 * cw + x1) * 4 + k].toInt() and 0xFF)
                        next[(y * nw + x) * 4 + k] = ((s + 2) / 4).toByte()
                    }
                }
            }
            out += next
            cur = next
            cw = nw
            ch = nh
        }
        return out
    }

    /**
     * Pure-Kotlin fallback for building a pre-renormalized top-down tangent-space normal mip chain
     * down to 1x1 when the native C++ library is unavailable (e.g. host JVM unit tests).
     *
     * Opaque normal maps (`!hasAlpha`) pack into 2-channel [TexturePixelFormat.RG8] (2 B/px);
     * normal maps with alpha glossiness (`hasAlpha`) keep 4-channel [TexturePixelFormat.RGBA8]
     * with linearly averaged alpha.
     */
    fun buildNormalMipChain(
        rgbaTopDown: ByteArray,
        w: Int,
        h: Int,
        hasAlpha: Boolean,
    ): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var cw = w.coerceAtLeast(1)
        var ch = h.coerceAtLeast(1)
        var cur = rgbaTopDown
        while (true) {
            if (hasAlpha) {
                out += cur
            } else {
                val pixels = cw * ch
                val rg = ByteArray(pixels * 2)
                for (i in 0 until pixels) {
                    rg[i * 2] = cur[i * 4]
                    rg[i * 2 + 1] = cur[i * 4 + 1]
                }
                out += rg
            }
            if (cw <= 1 && ch <= 1) break
            val nw = max(1, cw / 2)
            val nh = max(1, ch / 2)
            val next = ByteArray(nw * nh * 4)
            val scaleToSigned = 2.0f / 255.0f
            for (y in 0 until nh) {
                val y0 = minOf(2 * y, ch - 1)
                val y1 = minOf(2 * y + 1, ch - 1)
                for (x in 0 until nw) {
                    val x0 = minOf(2 * x, cw - 1)
                    val x1 = minOf(2 * x + 1, cw - 1)
                    val i00 = (y0 * cw + x0) * 4
                    val i10 = (y0 * cw + x1) * 4
                    val i01 = (y1 * cw + x0) * 4
                    val i11 = (y1 * cw + x1) * 4
                    val rSum = (cur[i00].toInt() and 0xFF) + (cur[i10].toInt() and 0xFF) +
                        (cur[i01].toInt() and 0xFF) + (cur[i11].toInt() and 0xFF)
                    val gSum = (cur[i00 + 1].toInt() and 0xFF) + (cur[i10 + 1].toInt() and 0xFF) +
                        (cur[i01 + 1].toInt() and 0xFF) + (cur[i11 + 1].toInt() and 0xFF)
                    val bSum = (cur[i00 + 2].toInt() and 0xFF) + (cur[i10 + 2].toInt() and 0xFF) +
                        (cur[i01 + 2].toInt() and 0xFF) + (cur[i11 + 2].toInt() and 0xFF)
                    val aSum = (cur[i00 + 3].toInt() and 0xFF) + (cur[i10 + 3].toInt() and 0xFF) +
                        (cur[i01 + 3].toInt() and 0xFF) + (cur[i11 + 3].toInt() and 0xFF)
                    var nx = (rSum * scaleToSigned - 4.0f) * 0.25f
                    var ny = (gSum * scaleToSigned - 4.0f) * 0.25f
                    var nz = (bSum * scaleToSigned - 4.0f) * 0.25f
                    val lenSq = nx * nx + ny * ny + nz * nz
                    if (lenSq < 1e-4f) {
                        nx = 0.0f
                        ny = 0.0f
                        nz = 1.0f
                    } else {
                        val invLen = 1.0f / sqrt(lenSq)
                        nx *= invLen
                        ny *= invLen
                        nz *= invLen
                    }
                    val d = (y * nw + x) * 4
                    next[d] = ((nx * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                    next[d + 1] = ((ny * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                    next[d + 2] = ((nz * 0.5f + 0.5f) * 255.0f).roundToInt().coerceIn(0, 255).toByte()
                    next[d + 3] = ((aSum + 2) shr 2).coerceIn(0, 255).toByte()
                }
            }
            cur = next
            cw = nw
            ch = nh
        }
        return out
    }
}
