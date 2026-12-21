package app.linkpoint.core.image

import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.DiagnosticsTrace
import app.linkpoint.core.net.AssetTelemetryCounters
import app.linkpoint.core.net.BoundedFailureCache
import app.linkpoint.core.net.DynamicConcurrencyGate
import app.linkpoint.core.net.FailureTombstone
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.NoCapabilityException
import app.linkpoint.core.net.capabilityAssetUrl
import app.linkpoint.core.net.completedFailureOrNull
import app.linkpoint.core.net.completedValueOrNull
import app.linkpoint.core.net.isCompletedSuccess
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacySurfaceMaterial
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * A texture ready for the GPU: mip levels (level 0 first).
 *
 * Uncompressed [TexturePixelFormat.RGBA8] levels normally store rows bottom-up (SL `v = 0` at row 0),
 * unless [isTopDown] is `true` (pre-renormalized tangent-space normal mip chains).
 * [TexturePixelFormat.RG8] and hardware block-compressed levels ([TexturePixelFormat.ASTC_4X4],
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

object TextureOps {
    /**
     * Iteratively 2×2 box-filter an oversized [J2kImage] until both dimensions fit within
     * [targetMaxDimension]. Images that already fit are returned unchanged with zero allocations.
     *
     * When [usage] is [TextureUsage.TANGENT_NORMAL] and [img] has at least 3 channels, averaged RGB
     * tangent-space normals are renormalized to unit length (with linear alpha averaging when 4
     * channels are present), matching [buildNormalMipChain].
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
        val levels = if (generateCpuMipChain) mipChain(rgba, w, h) else listOf(rgba)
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

    /**
     * Build a full top-down sRGB-aware CPU mipmap chain down to 1x1.
     *
     * Decodes RGB bytes from sRGB to linear float via lookup tables, averages 2x2 texels in linear
     * space, re-encodes RGB back to sRGB (averaging alpha linearly), and optionally packs every
     * top-down level to native-order 16-bit `RGB565` from the full-precision 8-bit sRGB level so
     * 5-6-5 quantization never compounds across mip levels.
     */
    fun buildSrgbMipChain(
        rgba: ByteArray,
        w: Int,
        h: Int,
        flipSourceVertically: Boolean = false,
        packRgb565: Boolean = false,
    ): List<ByteArray> {
        if (w <= 0 || h <= 0 || rgba.size < w * h * 4) return emptyList()
        val out = ArrayList<ByteArray>()
        var cw = w
        var ch = h
        var cur = if (flipSourceVertically) flipRgbaVertical(rgba, w, h) else rgba
        val srgbToLin = SRGB_TO_LINEAR_LUT
        while (true) {
            out += if (packRgb565) packRgb565NativeOrder(cur, cw * ch) else cur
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
                    val rLin = (
                        srgbToLin[cur[i00].toInt() and 0xFF] +
                            srgbToLin[cur[i10].toInt() and 0xFF] +
                            srgbToLin[cur[i01].toInt() and 0xFF] +
                            srgbToLin[cur[i11].toInt() and 0xFF]
                        ) * 0.25f
                    val gLin = (
                        srgbToLin[cur[i00 + 1].toInt() and 0xFF] +
                            srgbToLin[cur[i10 + 1].toInt() and 0xFF] +
                            srgbToLin[cur[i01 + 1].toInt() and 0xFF] +
                            srgbToLin[cur[i11 + 1].toInt() and 0xFF]
                        ) * 0.25f
                    val bLin = (
                        srgbToLin[cur[i00 + 2].toInt() and 0xFF] +
                            srgbToLin[cur[i10 + 2].toInt() and 0xFF] +
                            srgbToLin[cur[i01 + 2].toInt() and 0xFF] +
                            srgbToLin[cur[i11 + 2].toInt() and 0xFF]
                        ) * 0.25f
                    val aSum = (cur[i00 + 3].toInt() and 0xFF) +
                        (cur[i10 + 3].toInt() and 0xFF) +
                        (cur[i01 + 3].toInt() and 0xFF) +
                        (cur[i11 + 3].toInt() and 0xFF)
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
        }
        return out
    }

    /** Box-filtered mip chain down to 1x1. */
    fun mipChain(base: ByteArray, w: Int, h: Int): List<ByteArray> {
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

/**
 * Downloads textures from the region's GetTexture capability and decodes them (JPEG 2000).
 *
 * Supports two-tier progressive decoding:
 *  1. **Predictive low-res mipmaps ([requestMip] / [peekMip]):** Quickly decodes only the
 *     coarse JPEG 2000 wavelet levels (e.g., 32–128 px) for objects in the player's immediate
 *     outer frustum before they enter the viewport, keeping CPU decode and RAM tiny.
 *  2. **Full-resolution viewport textures ([request] / [peek]):** Decodes up to [maxDimension]
 *     reusing the already-downloaded/disk-cached J2K codestream with zero duplicate HTTP fetches.
 */
class TextureFetcher(
    private val http: Http,
    private val scope: CoroutineScope,
    private val capability: () -> String?,
    maxDimension: Int = DEFAULT_MAX_DIMENSION,
    maxConcurrent: Int = DEFAULT_MAX_CONCURRENT,
    private val diskCache: DiskByteCache? = null,
    maxPreloadConcurrent: Int = DEFAULT_MAX_PRELOAD_CONCURRENT,
    maxDecodedCacheBytes: Long = DEFAULT_MAX_DECODED_CACHE_BYTES,
    maxMipCacheBytes: Long = DEFAULT_MAX_MIP_CACHE_BYTES,
    maxAvatarConcurrent: Int = DEFAULT_MAX_AVATAR_CONCURRENT,
    private val generateCpuMipChain: Boolean = true,
    blockCompressor: TextureBlockCompressor? = null,
    initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
    maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
    maxHttpConcurrent: Int = DEFAULT_HTTP_CONCURRENCY,
    maxResponseBytes: Int = MAX_TEXTURE_RESPONSE_BYTES,
    maxSourcePixels: Long = J2kDecoder.DEFAULT_MAX_SOURCE_PIXELS,
    tierMaxDimension: Int = MAX_SUPPORTED_DIMENSION,
    private val localTextureResolver: ((UUID) -> TextureData?)? = null,
    maxFailureEntries: Int = DEFAULT_MAX_FAILURE_ENTRIES,
    maxRequestedTargets: Int = DEFAULT_MAX_REQUESTED_TARGETS,
    maxLocalPreparedEntries: Int = LocalTextureRegistry.DEFAULT_MAX_ENTRIES,
    maxLocalPreparedBytes: Long = LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES,
) {
    private val capLock = Any()

    @Volatile
    private var _tierMaxDimension: Int = tierMaxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    /** Active memory-tier texture dimension ceiling (clamped to 1..1024px). */
    val tierMaxDimension: Int get() = _tierMaxDimension

    @Volatile
    private var _maxDecodedCacheBytes: Long = maxDecodedCacheBytes.coerceAtLeast(0L)

    /** Active decoded full-texture RAM cache budget in bytes. */
    val maxDecodedCacheBytes: Long get() = _maxDecodedCacheBytes

    @Volatile
    private var _maxMipCacheBytes: Long = maxMipCacheBytes.coerceAtLeast(0L)

    /** Active decoded preview-mip RAM cache budget in bytes. */
    val maxMipCacheBytes: Long get() = _maxMipCacheBytes

    @Volatile
    private var _maxLocalPreparedEntries: Int = maxLocalPreparedEntries.coerceAtLeast(1)

    /** Active entry-count ceiling for prepared local textures retained across GPU release. */
    val maxLocalPreparedEntries: Int get() = _maxLocalPreparedEntries

    @Volatile
    private var _maxLocalPreparedBytes: Long = maxLocalPreparedBytes.coerceAtLeast(1L)

    /** Active JVM heap byte ceiling for prepared local textures retained across GPU release. */
    val maxLocalPreparedBytes: Long get() = _maxLocalPreparedBytes

    @Volatile
    private var _maxResponseBytes: Int = maxResponseBytes.coerceAtLeast(1)

    /** Active HTTP texture response size ceiling in bytes. */
    val maxResponseBytes: Int get() = _maxResponseBytes

    @Volatile
    private var _maxSourcePixels: Long = maxSourcePixels.coerceAtLeast(1L)

    /** Active JPEG 2000 source pixel ceiling. */
    val maxSourcePixels: Long get() = _maxSourcePixels

    @Volatile
    private var requestedMaxDimension: Int = maxDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)

    @Volatile
    private var _hardwareMaxDimension: Int = MAX_SUPPORTED_DIMENSION

    @Volatile
    private var _maxDimension: Int = computeEffectiveMaxDimensionLocked()

    /** Currently active effective texture decode dimension ceiling (clamped to tier, hardware, and 1024px limits). */
    val maxDimension: Int get() = _maxDimension

    /** Active GPU hardware texture dimension ceiling (e.g. `GL_MAX_TEXTURE_SIZE`). */
    val hardwareMaxDimension: Int get() = _hardwareMaxDimension

    private val textureCacheHits = AtomicLong(0L)
    private val textureCacheMisses = AtomicLong(0L)

    /** Total texture RAM/disk cache hits recorded by this fetcher. */
    val cacheHitCount: Long get() = textureCacheHits.get()

    /** Total texture cache misses requiring an HTTP fetch recorded by this fetcher. */
    val cacheMissCount: Long get() = textureCacheMisses.get()

    /** Ratio of texture cache hits to total lookups in `[0f, 1f]`, or `null` when unmeasured. */
    val cacheHitRate: Float?
        get() {
            val hits = textureCacheHits.get()
            val misses = textureCacheMisses.get()
            val total = hits + misses
            return if (total > 0L) (hits.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
        }

    /** Resets texture cache hit and miss telemetry counters (primarily for tests). */
    fun resetCacheTelemetry() {
        textureCacheHits.set(0L)
        textureCacheMisses.set(0L)
    }

    /**
     * Update the user/preset texture resolution cap safely across threads.
     *
     * Clamps the effective cap to `[MIN_PRELOAD_MIP_DIM, min(MAX_SUPPORTED_DIMENSION, hardwareMaxDimension)]`.
     * - When lowered, evicts in-memory `fullCache` and `mipCache` entries exceeding the new cap.
     * - When raised, clears `requestedTargets` for entries below the new cap so close surfaces
     *   re-decode from cached raw J2K bytes without extra HTTP fetches.
     */
    fun updateMaxDimension(dimension: Int) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            val clampedRequested = dimension.coerceIn(MIN_PRELOAD_MIP_DIM, MAX_SUPPORTED_DIMENSION)
            requestedMaxDimension = clampedRequested
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Apply the active GPU hardware texture size ceiling (such as `GL_MAX_TEXTURE_SIZE`).
     * Non-positive values are ignored. Effective [maxDimension] never exceeds `min(1024, hardwareMaxDimension)`.
     */
    fun updateHardwareMaxDimension(maxTextureSize: Int) {
        if (maxTextureSize <= 0) return
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _hardwareMaxDimension = maxTextureSize.coerceAtLeast(MIN_PRELOAD_MIP_DIM)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update memory-tier decode dimension, HTTP response size, J2K source pixel, and HTTP/decode
     * concurrency ceilings safely across threads after runtime device-tier reclassification
     * without cancelling in-flight requests.
     *
     * Evicts oversized in-memory `fullCache` and `mipCache` entries when the effective
     * [maxDimension] drops without clearing on-disk raw J2K caches.
     */
    fun updateTierLimits(tier: TextureMemoryTier) {
        val oldCap: Int
        val newCap: Int
        synchronized(capLock) {
            oldCap = _maxDimension
            _tierMaxDimension = tier.maxAllowedDimension.coerceIn(1, MAX_SUPPORTED_DIMENSION)
            _maxResponseBytes = tier.maxResponseBytes.coerceAtLeast(1)
            _maxSourcePixels = tier.maxSourcePixels.coerceAtLeast(1L)
            newCap = computeEffectiveMaxDimensionLocked()
            _maxDimension = newCap
        }
        val nextHttpLimit = computeHttpConcurrencyLimit(
            maxConcurrent = tier.maxConcurrent,
            maxPreloadConcurrent = tier.maxPreloadConcurrent,
            maxAvatarConcurrent = tier.maxAvatarConcurrent,
            maxHttpConcurrent = tier.maxHttpConcurrent,
        )
        httpGate.updateLimit(nextHttpLimit)
        preloadHttpGate.updateLimit(tier.maxPreloadConcurrent)
        worldDecodeGate.updateLimit(tier.maxConcurrent)
        avatarDecodeGate.updateLimit(tier.maxAvatarConcurrent)
        synchronized(localPreparedLock) {
            _maxLocalPreparedEntries = tier.maxLocalPreparedEntries.coerceAtLeast(1)
            _maxLocalPreparedBytes = tier.maxLocalPreparedBytes.coerceAtLeast(1L)
            evictLocalPreparedToLimitsLocked(protectedKey = null)
        }
        reconcileCachesForCapChange(oldCap, newCap)
    }

    /**
     * Update in-memory decoded texture, mip, and staged raw byte budgets safely across threads,
     * immediately evicting excess oldest LRU entries from `fullCache` and `mipCache` without
     * touching on-disk caches.
     */
    fun updateCacheLimits(
        maxDecodedCacheBytes: Long = this.maxDecodedCacheBytes,
        maxMipCacheBytes: Long = this.maxMipCacheBytes,
        maxStagedRawBytes: Long = this.maxStagedRawBytesLimit,
    ) {
        val evictedFull = ArrayList<UsageCacheKey>()
        val evictedMip = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            val nextDecodedCap = maxDecodedCacheBytes.coerceAtLeast(0L)
            val nextMipCap = maxMipCacheBytes.coerceAtLeast(0L)
            _maxDecodedCacheBytes = nextDecodedCap
            _maxMipCacheBytes = nextMipCap
            _maxStagedRawBytesLimit = maxStagedRawBytes.coerceAtLeast(0L)
            if (nextDecodedCap > 0L && fullDecodedBytes > nextDecodedCap) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > nextDecodedCap && it.hasNext()) {
                    val entry = it.next()
                    fullDecodedBytes -= entry.value
                    evictedFull += entry.key
                    it.remove()
                }
            }
            if (nextMipCap > 0L && mipDecodedBytes > nextMipCap) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > nextMipCap && it.hasNext()) {
                    val entry = it.next()
                    mipDecodedBytes -= entry.value
                    evictedMip += entry.key
                    it.remove()
                }
            }
            fullFailures.clear()
            mipFailures.clear()
        }
        for (victim in evictedFull) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess()) {
                val _ = fullCache.remove(victim, d)
            }
            removeRequestedTarget(victim)
        }
        for (victim in evictedMip) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) {
                val _ = mipCache.remove(victim, m)
            }
        }
        pruneRequestedTargets { key, _ -> !fullCache.containsKey(key) }
    }

    private fun computeEffectiveMaxDimensionLocked(): Int {
        val ceiling = minOf(MAX_SUPPORTED_DIMENSION, _tierMaxDimension, _hardwareMaxDimension)
        return requestedMaxDimension.coerceAtMost(ceiling).coerceAtLeast(1)
    }

    private data class UsageCacheKey(
        val id: UUID,
        val usage: TextureUsage,
    )

    private fun expectedPixelFormatFor(
        hasAlpha: Boolean,
        usage: TextureUsage,
        profile: TextureCompressionProfile,
    ): TexturePixelFormat = if (usage.isTangentNormalMap) {
        if (hasAlpha && !usage.isLuminanceBump) TexturePixelFormat.RGBA8 else TexturePixelFormat.RG8
    } else {
        profile.formatFor(hasAlpha)
    }

    private fun reconcileCachesForCapChange(oldCap: Int, newCap: Int) {
        if (newCap == oldCap) return
        evictAllLocalPrepared()
        if (newCap < oldCap) {
            for ((key, deferred) in ArrayList(fullCache.entries)) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (fullCache.remove(key, deferred)) {
                        untrackFullDecoded(key)
                        removeRequestedTarget(key)
                    }
                }
            }
            for ((key, deferred) in ArrayList(mipCache.entries)) {
                val data = deferred.completedValueOrNull() ?: continue
                if (maxOf(data.width, data.height) > newCap || data.targetMaxDimension > newCap) {
                    if (mipCache.remove(key, deferred)) {
                        untrackMipDecoded(key)
                    }
                }
            }
            pruneRequestedTargets { _, target -> target > newCap }
        } else {
            pruneRequestedTargets { _, target -> target < newCap }
        }
    }

    @Volatile
    private var _maxStagedRawBytesLimit: Long = maxStagedRawBytes.coerceAtLeast(0L)

    /** Active limit on in-flight staged raw J2K bytes held in memory. */
    val maxStagedRawBytesLimit: Long get() = _maxStagedRawBytesLimit

    /** Maximum cumulative in-flight raw J2K staging bytes retained in JVM memory. */
    val maxStagedRawBytes: Long get() = _maxStagedRawBytesLimit

    @Volatile
    private var compressionProfile: TextureCompressionProfile = initialCompressionProfile

    @Volatile
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    /** Currently active GPU block-compression target profile. */
    val activeCompressionProfile: TextureCompressionProfile get() = compressionProfile

    /**
     * Configure hardware block compression for subsequent background texture decodes.
     * Called once at Filament [GpuTextures] startup after probing `Texture.isTextureFormatSupported`.
     */
    fun configureCompression(
        profile: TextureCompressionProfile,
        compressor: TextureBlockCompressor?,
    ) {
        compressionProfile = profile
        activeBlockCompressor = compressor
        evictAllLocalPrepared()
        val effectiveProfile = if (compressor != null) profile else TextureCompressionProfile.UNCOMPRESSED
        for ((key, deferred) in ArrayList(fullCache.entries)) {
            val data = deferred.completedValueOrNull() ?: continue
            if (data.pixelFormat != expectedPixelFormatFor(data.hasAlpha, data.usage, effectiveProfile)) {
                if (fullCache.remove(key, deferred)) {
                    untrackFullDecoded(key)
                    removeRequestedTarget(key)
                }
            }
        }
        for ((key, deferred) in ArrayList(mipCache.entries)) {
            val data = deferred.completedValueOrNull() ?: continue
            if (data.pixelFormat != expectedPixelFormatFor(data.hasAlpha, data.usage, effectiveProfile)) {
                if (mipCache.remove(key, deferred)) {
                    untrackMipDecoded(key)
                }
            }
        }
    }
    private fun computeHttpConcurrencyLimit(
        maxConcurrent: Int,
        maxPreloadConcurrent: Int,
        maxAvatarConcurrent: Int,
        maxHttpConcurrent: Int,
    ): Int = (maxConcurrent + maxPreloadConcurrent + maxAvatarConcurrent)
        .coerceAtLeast(maxHttpConcurrent)
        .coerceAtLeast(1)

    private val effectiveMaxResponseBytes: Int get() = _maxResponseBytes.coerceAtLeast(1)
    private val diskGate = Semaphore(DISK_CONCURRENCY)
    private val httpGate = DynamicConcurrencyGate(
        computeHttpConcurrencyLimit(
            maxConcurrent = maxConcurrent,
            maxPreloadConcurrent = maxPreloadConcurrent,
            maxAvatarConcurrent = maxAvatarConcurrent,
            maxHttpConcurrent = maxHttpConcurrent,
        ),
    )
    private val preloadHttpGate = DynamicConcurrencyGate(maxPreloadConcurrent)
    private val worldDecodeGate = DynamicConcurrencyGate(maxConcurrent)
    private val avatarDecodeGate = DynamicConcurrencyGate(maxAvatarConcurrent)
    private val preloadDecodeGate = Semaphore(PRELOAD_DECODE_CONCURRENCY)

    val maxConcurrent: Int get() = worldDecodeGate.maxPermits
    val maxPreloadConcurrent: Int get() = preloadHttpGate.maxPermits
    val maxAvatarConcurrent: Int get() = avatarDecodeGate.maxPermits
    val httpConcurrencyLimit: Int get() = httpGate.maxPermits
    private val stagedRawBytes = AtomicLong(0L)

    internal val currentStagedRawBytes: Long get() = stagedRawBytes.get()

    private val fullCache = ConcurrentHashMap<UsageCacheKey, Deferred<Result<TextureData>>>()
    private val mipCache = ConcurrentHashMap<UsageCacheKey, Deferred<Result<TextureData>>>()
    private val fullFailures = BoundedFailureCache<UsageCacheKey>(maxFailureEntries)
    private val mipFailures = BoundedFailureCache<UsageCacheKey>(maxFailureEntries)
    private val localPreparedLock = Any()
    private val localPreparedCache = LinkedHashMap<UsageCacheKey, CachedLocalTexture>(16, 0.75f, true)
    private var localPreparedBytes: Long = 0L
    private val localPreparedEpoch = AtomicLong(0L)
    private val localPrepInFlight = ConcurrentHashMap<UsageCacheKey, InFlightLocalPrep>()
    private val requestedTargetsCeiling: Int = maxRequestedTargets.coerceAtLeast(1)
    private val requestedTargetsLock = Any()
    private val requestedTargets = object : LinkedHashMap<UsageCacheKey, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UsageCacheKey, Int>?): Boolean = size > requestedTargetsCeiling
    }

    internal val fullCacheEntryCount: Int get() = fullCache.size
    internal val mipCacheEntryCount: Int get() = mipCache.size
    internal val fullFailureEntryCount: Int get() = fullFailures.size
    internal val mipFailureEntryCount: Int get() = mipFailures.size
    internal val requestedTargetsEntryCount: Int get() = synchronized(requestedTargetsLock) { requestedTargets.size }
    internal val localPreparedEntryCount: Int get() = synchronized(localPreparedLock) { localPreparedCache.size }
    internal val localPreparedCacheBytes: Long get() = synchronized(localPreparedLock) { localPreparedBytes }
    internal val localPrepInFlightCount: Int get() = localPrepInFlight.size

    private fun getRequestedTarget(key: UsageCacheKey): Int? = synchronized(requestedTargetsLock) {
        requestedTargets[key]
    }

    private fun putRequestedTarget(key: UsageCacheKey, target: Int) {
        synchronized(requestedTargetsLock) {
            requestedTargets[key] = target
        }
    }

    private fun removeRequestedTarget(key: UsageCacheKey) {
        synchronized(requestedTargetsLock) {
            val _ = requestedTargets.remove(key)
        }
    }

    private fun removeRequestedTargetIfValue(key: UsageCacheKey, expected: Int) {
        synchronized(requestedTargetsLock) {
            if (requestedTargets[key] == expected) {
                val _ = requestedTargets.remove(key)
            }
        }
    }

    private fun pruneRequestedTargets(shouldRemove: (UsageCacheKey, Int) -> Boolean) {
        synchronized(requestedTargetsLock) {
            val it = requestedTargets.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (shouldRemove(entry.key, entry.value)) {
                    it.remove()
                }
            }
        }
    }

    private fun clearRequestedTargets() {
        synchronized(requestedTargetsLock) {
            requestedTargets.clear()
        }
    }

    private class CachedLocalTexture(
        val source: TextureData,
        val maxDimension: Int,
        val profile: TextureCompressionProfile,
        val data: TextureData,
        val byteSize: Long,
    )

    private class InFlightLocalPrep(
        val source: TextureData,
        val maxDimension: Int,
        val profile: TextureCompressionProfile,
        val job: Deferred<Result<TextureData>>,
    )

    private fun getLocalPrepared(key: UsageCacheKey): CachedLocalTexture? = synchronized(localPreparedLock) {
        localPreparedCache[key]
    }

    private fun putLocalPrepared(
        key: UsageCacheKey,
        entry: CachedLocalTexture,
        reqGen: Long,
        reqEpoch: Long,
    ) {
        synchronized(localPreparedLock) {
            if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) return
            localPreparedCache.remove(key)?.let { old ->
                localPreparedBytes = (localPreparedBytes - old.byteSize).coerceAtLeast(0L)
            }
            localPreparedCache[key] = entry
            localPreparedBytes += entry.byteSize
            evictLocalPreparedToLimitsLocked(protectedKey = key)
        }
    }

    private fun removeLocalPrepared(key: UsageCacheKey) {
        synchronized(localPreparedLock) {
            localPreparedCache.remove(key)?.let { old ->
                localPreparedBytes = (localPreparedBytes - old.byteSize).coerceAtLeast(0L)
            }
        }
    }

    private fun cancelInFlightLocalPrep(key: UsageCacheKey) {
        localPrepInFlight.remove(key)?.let { inFlight ->
            if (!inFlight.job.isCompleted) {
                inFlight.job.cancel()
            }
        }
    }

    private fun evictLocalPreparedToLimitsLocked(protectedKey: UsageCacheKey?) {
        val maxEntries = _maxLocalPreparedEntries.coerceAtLeast(1)
        val maxBytes = _maxLocalPreparedBytes.coerceAtLeast(1L)
        val it = localPreparedCache.entries.iterator()
        while (it.hasNext() && (localPreparedCache.size > maxEntries || localPreparedBytes > maxBytes)) {
            val oldest = it.next()
            if (oldest.key == protectedKey) continue
            localPreparedBytes = (localPreparedBytes - oldest.value.byteSize).coerceAtLeast(0L)
            it.remove()
        }
    }

    /**
     * Evict prepared local texture entries (and cancel any in-flight preparation jobs) for [id].
     * Called on explicit local texture removal or format incompatibility, never on normal post-upload
     * [release].
     */
    fun evictLocalPrepared(id: UUID, usage: TextureUsage? = null) {
        val usages = if (usage != null) listOf(usage) else TextureUsage.entries
        for (u in usages) {
            val key = UsageCacheKey(id, u)
            removeLocalPrepared(key)
            cancelInFlightLocalPrep(key)
        }
    }

    /**
     * Evict all prepared local texture entries and cancel all in-flight local preparation jobs.
     * Called on session reset, explicit local texture clear, memory trim, or compression/cap changes.
     */
    fun evictAllLocalPrepared() {
        val _ = localPreparedEpoch.incrementAndGet()
        synchronized(localPreparedLock) {
            localPreparedCache.clear()
            localPreparedBytes = 0L
        }
        val snapshot = ArrayList(localPrepInFlight.entries)
        localPrepInFlight.clear()
        for ((_, inFlight) in snapshot) {
            if (!inFlight.job.isCompleted) {
                inFlight.job.cancel()
            }
        }
    }
    private val inFlightRaw = ConcurrentHashMap<UUID, Deferred<Result<ByteArray>>>()
    private val generation = AtomicLong(0L)

    /** Bounded LRU accounting for completed decoded pixels still awaiting GPU upload. */
    private val decodedLock = Any()
    private val fullDecodedLru = LinkedHashMap<UsageCacheKey, Long>(32, 0.75f, true)
    private var fullDecodedBytes = 0L
    private val mipDecodedLru = LinkedHashMap<UsageCacheKey, Long>(32, 0.75f, true)
    private var mipDecodedBytes = 0L

    /** Small bounded in-memory raw J2K ring for preview->full promotion when [diskCache] is null. */
    private val rawMemLock = Any()
    private val rawMemLru = object : LinkedHashMap<UUID, ByteArray>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<UUID, ByteArray>?): Boolean = size > MAX_IN_MEMORY_RAW_PROMOTION
    }
    private val compressedDiskKeysByTexture = ConcurrentHashMap<UUID, MutableSet<String>>()

    private val _preloadedMipCount = AtomicLong(0L)
    private val _upgradedToFullCount = AtomicLong(0L)
    private val telemetry = AssetTelemetryCounters()

    /** Snapshot of texture cache hits, misses, HTTP errors, active HTTP requests, and decode latency. */
    fun telemetrySnapshot(): AssetFetcherTelemetry = telemetry.snapshot(pending)

    /** Total number of predictive low-res preview mipmaps decoded since session start. */
    val preloadedMipCount: Long get() = _preloadedMipCount.get()

    /** Total number of textures promoted from a predictive preview mipmap to full resolution. */
    val upgradedToFullCount: Long get() = _upgradedToFullCount.get()

    /** Current JVM heap bytes held by completed full-res decoded textures awaiting GPU upload. */
    val decodedFullBytes: Long get() = synchronized(decodedLock) { fullDecodedBytes }

    /** Current JVM heap bytes held by completed preview mipmaps awaiting GPU upload. */
    val decodedMipBytes: Long get() = synchronized(decodedLock) { mipDecodedBytes }

    /** Full-resolution decoded texture, or null while downloading/decoding or failed. */
    fun peek(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? {
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            if (usage.isLuminanceBump) return null
            return peekLocalTexture(id, usage)
        }
        val key = UsageCacheKey(id, usage)
        val value = fullCache[key]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { val _ = fullDecodedLru[key] }
        return value
    }

    private fun peekLocalTexture(id: UUID, usage: TextureUsage): TextureData? {
        val key = UsageCacheKey(id, usage)
        val raw = localTextureResolver?.invoke(id)
        if (raw == null) {
            removeLocalPrepared(key)
            cancelInFlightLocalPrep(key)
            return null
        }
        val safeMax = maxDimension.coerceAtLeast(1)
        val compressor = activeBlockCompressor
        val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
        val expectedFormat = expectedPixelFormatFor(raw.hasAlpha, usage, effectiveProfile)
        val needsDownsample = maxOf(raw.width, raw.height) > safeMax
        val needsCompression = effectiveProfile.isEnabled &&
            compressor != null &&
            expectedFormat.isCompressed &&
            raw.pixelFormat != expectedFormat
        if (!needsDownsample && !needsCompression) {
            removeLocalPrepared(key)
            cancelInFlightLocalPrep(key)
            return raw
        }
        val cached = getLocalPrepared(key)
        if (cached != null &&
            cached.source === raw &&
            cached.maxDimension == safeMax &&
            cached.profile == effectiveProfile
        ) {
            return cached.data
        }
        if (cached != null) {
            removeLocalPrepared(key)
        }
        return null
    }

    private fun downsampleLocalTexture(
        raw: TextureData,
        safeMax: Int,
        usage: TextureUsage,
    ): TextureData {
        if (raw.levels.isEmpty() || raw.pixelFormat != TexturePixelFormat.RGBA8) return raw
        if (raw.levels.size > 1) {
            var lw = raw.width
            var lh = raw.height
            for (idx in raw.levels.indices) {
                if (lw <= safeMax && lh <= safeMax) {
                    return TextureData(
                        width = lw,
                        height = lh,
                        hasAlpha = raw.hasAlpha,
                        levels = raw.levels.subList(idx, raw.levels.size),
                        isFullyTransparent = raw.isFullyTransparent,
                        isPreviewMip = raw.isPreviewMip,
                        targetMaxDimension = maxOf(lw, lh),
                        pixelFormat = raw.pixelFormat,
                        usage = raw.usage,
                        isTopDown = raw.isTopDown,
                    )
                }
                lw = maxOf(1, lw / 2)
                lh = maxOf(1, lh / 2)
            }
        }
        val downsampled = TextureOps.downsampleToMaxDimension(
            img = J2kImage(raw.width, raw.height, 4, raw.levels.first()),
            targetMaxDimension = safeMax,
            usage = usage,
        )
        val levels = if (generateCpuMipChain) {
            TextureOps.mipChain(downsampled.data, downsampled.width, downsampled.height)
        } else {
            listOf(downsampled.data)
        }
        return TextureData(
            width = downsampled.width,
            height = downsampled.height,
            hasAlpha = raw.hasAlpha,
            levels = levels,
            isFullyTransparent = raw.isFullyTransparent,
            isPreviewMip = raw.isPreviewMip,
            targetMaxDimension = maxOf(downsampled.width, downsampled.height),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = raw.usage,
            isTopDown = raw.isTopDown,
        )
    }

    private fun compressLocalTexture(
        source: TextureData,
        targetFormat: TexturePixelFormat,
        usage: TextureUsage,
        compressor: TextureBlockCompressor,
    ): TextureData {
        val base = source.levels.firstOrNull() ?: return source
        val rowBytes = source.width * 4
        if (base.size < rowBytes * source.height) return source
        val rgbaTopDown = if (source.isTopDown) {
            base
        } else {
            ByteArray(rowBytes * source.height).also { flipped ->
                for (y in 0 until source.height) {
                    System.arraycopy(base, (source.height - 1 - y) * rowBytes, flipped, y * rowBytes, rowBytes)
                }
            }
        }
        val compressedLevels = compressor.compressMipChain(
            rgbaTopDown = rgbaTopDown,
            width = source.width,
            height = source.height,
            format = targetFormat,
            usage = usage,
        )
        if (compressedLevels.isNullOrEmpty()) return source
        return TextureData(
            width = source.width,
            height = source.height,
            hasAlpha = source.hasAlpha,
            levels = compressedLevels,
            isFullyTransparent = source.isFullyTransparent,
            isPreviewMip = source.isPreviewMip,
            targetMaxDimension = maxOf(source.width, source.height),
            pixelFormat = targetFormat,
            usage = usage,
            isTopDown = true,
        )
    }

    /** Predictive low-resolution preview mipmap if decoded (and not yet released). */
    fun peekMip(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? {
        if (LocalTextureRegistry.isLocalTextureId(id)) return null
        val key = UsageCacheKey(id, usage)
        val value = mipCache[key]?.completedValueOrNull() ?: return null
        synchronized(decodedLock) { val _ = mipDecodedLru[key] }
        return value
    }

    /** Returns full-resolution [TextureData] if ready, otherwise the predictive preview mipmap if ready. */
    fun peekBest(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): TextureData? = peek(id, usage) ?: peekMip(id, usage)

    /** True when either a full-resolution fetch or a predictive preview mip fetch is active or decoded. */
    fun hasAny(id: UUID, usage: TextureUsage? = null): Boolean {
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            return localTextureResolver?.invoke(id) != null
        }
        if (usage != null) {
            val key = UsageCacheKey(id, usage)
            return fullCache.containsKey(key) || mipCache.containsKey(key)
        }
        return TextureUsage.entries.any { u ->
            val key = UsageCacheKey(id, u)
            fullCache.containsKey(key) || mipCache.containsKey(key)
        }
    }

    fun failure(id: UUID, usage: TextureUsage? = null): Throwable? {
        if (usage != null) {
            val key = UsageCacheKey(id, usage)
            return fullCache[key]?.completedFailureOrNull()
                ?: mipCache[key]?.completedFailureOrNull()
                ?: fullFailures.get(key)
                ?: mipFailures.get(key)
        }
        for (u in TextureUsage.entries) {
            val key = UsageCacheKey(id, u)
            fullCache[key]?.completedFailureOrNull()?.let { return it }
            mipCache[key]?.completedFailureOrNull()?.let { return it }
            fullFailures.get(key)?.let { return it }
            mipFailures.get(key)?.let { return it }
        }
        return null
    }

    /**
     * Drop the decoded pixels of a finished full-resolution texture once uploaded to the GPU, so
     * they do not pile up on the heap. Failures are kept in bounded tombstones so bad textures are
     * not immediately re-requested.
     */
    fun release(id: UUID, usage: TextureUsage? = null) {
        val usages = if (usage != null) listOf(usage) else TextureUsage.entries
        for (u in usages) {
            val key = UsageCacheKey(id, u)
            val d = fullCache[key]
            if (d == null) {
                removeRequestedTarget(key)
            } else if (d.isCompletedSuccess()) {
                if (fullCache.remove(key, d)) {
                    untrackFullDecoded(key)
                }
                removeRequestedTarget(key)
            }
            releaseMip(id, u)
        }
        if (usage == null || !hasAny(id)) {
            synchronized(rawMemLock) { rawMemLru.remove(id) }
        }
    }

    /** Drop decoded pixels of a completed predictive preview mipmap (e.g., after GPU upload). */
    fun releaseMip(id: UUID, usage: TextureUsage? = null) {
        val usages = if (usage != null) listOf(usage) else TextureUsage.entries
        for (u in usages) {
            val key = UsageCacheKey(id, u)
            val m = mipCache[key]
            if (m != null && m.isCompletedSuccess()) {
                mipCache.remove(key, m)
                untrackMipDecoded(key)
            }
        }
    }

    /**
     * Evict completed decoded pixel buffers under OS memory pressure. Raw J2K codestreams remain
     * in [diskCache], so any visible texture still needed can re-decode without hitting the network.
     */
    fun trimMemory() {
        val fullKeys: List<UsageCacheKey>
        val mipKeys: List<UsageCacheKey>
        synchronized(decodedLock) {
            fullKeys = fullDecodedLru.keys.toList()
            mipKeys = mipDecodedLru.keys.toList()
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
            fullFailures.clear()
            mipFailures.clear()
        }
        for (key in fullKeys) {
            val d = fullCache[key]
            if (d != null && d.isCompletedSuccess()) fullCache.remove(key, d)
        }
        for (key in mipKeys) {
            val m = mipCache[key]
            if (m != null && m.isCompletedSuccess()) mipCache.remove(key, m)
        }
        pruneRequestedTargets { key, _ -> fullCache[key]?.let { !it.isCompleted } != true }
        synchronized(rawMemLock) { rawMemLru.clear() }
        evictAllLocalPrepared()
    }

    /** Number of full-resolution texture jobs currently in flight. */
    val pending: Int get() = fullCache.values.count { !it.isCompleted } + localPrepInFlight.values.count { !it.job.isCompleted }

    /** Number of predictive low-res mipmap preload jobs currently in flight. */
    val preloadPending: Int get() = mipCache.values.count { !it.isCompleted }

    /**
     * Start a full-resolution texture download/decode if not already started.
     * Reuses cached/in-flight raw J2K bytes if a predictive mip preload already downloaded them.
     * When [highPriority] is true (self/nearby avatars, BoM layers, worn attachments), decodes on
     * the dedicated [avatarDecodeGate] so avatars never stall behind distant scenery textures.
     * Returns false while no capability is known yet and nothing is cached.
     */
    fun request(
        id: UUID,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestForDistance(id, targetMaxDimension = maxDimension, highPriority = highPriority, usage = usage)

    /**
     * Lumiya-inspired distance/screen-size targeted JPEG 2000 decode: decodes up to
     * [targetMaxDimension] (clamped to `[MIN_PRELOAD_MIP_DIM, maxDimension]`). If the camera
     * later approaches close enough that [targetMaxDimension] is at least 2x higher than the
     * currently queued/decoded target, upgrades seamlessly from the cached raw J2K codestream.
     */
    private data class MipRequestResult(
        val deferred: Deferred<Result<TextureData>>?,
        val newlyQueued: Boolean,
    )

    fun requestForDistance(
        id: UUID,
        targetMaxDimension: Int,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean {
        if (AvatarTextureSlots.isBomSentinel(id)) return false
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            if (usage.isLuminanceBump) return false
            return requestLocalTexturePreparation(id, highPriority = highPriority, usage = usage)
        }
        return requestForDistanceDeferred(
            id = id,
            targetMaxDimension = targetMaxDimension,
            highPriority = highPriority,
            usage = usage,
        ) != null
    }

    private fun requestLocalTexturePreparation(
        id: UUID,
        highPriority: Boolean,
        usage: TextureUsage,
    ): Boolean {
        val key = UsageCacheKey(id, usage)
        val raw = localTextureResolver?.invoke(id)
        if (raw == null) {
            removeLocalPrepared(key)
            cancelInFlightLocalPrep(key)
            return false
        }
        val safeMax = maxDimension.coerceAtLeast(1)
        val compressor = activeBlockCompressor
        val effectiveProfile = if (compressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
        val expectedFormat = expectedPixelFormatFor(raw.hasAlpha, usage, effectiveProfile)
        val needsDownsample = maxOf(raw.width, raw.height) > safeMax
        val needsCompression = effectiveProfile.isEnabled &&
            compressor != null &&
            expectedFormat.isCompressed &&
            raw.pixelFormat != expectedFormat
        if (!needsDownsample && !needsCompression) {
            removeLocalPrepared(key)
            cancelInFlightLocalPrep(key)
            return true
        }
        val cached = getLocalPrepared(key)
        if (cached != null) {
            if (cached.source === raw &&
                cached.maxDimension == safeMax &&
                cached.profile == effectiveProfile
            ) {
                return true
            }
            removeLocalPrepared(key)
        }
        val existing = localPrepInFlight[key]
        if (existing != null &&
            !existing.job.isCompleted &&
            !existing.job.isCancelled &&
            existing.source === raw &&
            existing.maxDimension == safeMax &&
            existing.profile == effectiveProfile
        ) {
            val _ = existing.job.start()
            return true
        }
        val reqGen = generation.get()
        val reqEpoch = localPreparedEpoch.get()
        val decodeGate = if (highPriority) avatarDecodeGate else worldDecodeGate
        lateinit var inFlight: InFlightLocalPrep
        val job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                    throw CancellationException("TextureFetcher local preparation invalidated")
                }
                decodeGate.withPermit {
                    if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                        throw CancellationException("TextureFetcher local preparation invalidated")
                    }
                    if (localTextureResolver.invoke(id) !== raw) {
                        throw CancellationException("Local texture source changed or removed")
                    }
                    val capped = if (needsDownsample) {
                        downsampleLocalTexture(raw, safeMax, usage)
                    } else {
                        raw
                    }
                    val prepared = if (needsCompression) {
                        compressLocalTexture(capped, expectedFormat, usage, checkNotNull(compressor))
                    } else {
                        capped
                    }
                    if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
                        throw CancellationException("TextureFetcher local preparation invalidated")
                    }
                    val currentMax = maxDimension.coerceAtLeast(1)
                    val currentCompressor = activeBlockCompressor
                    val currentProfile = if (currentCompressor != null) compressionProfile else TextureCompressionProfile.UNCOMPRESSED
                    if (localPrepInFlight[key] === inFlight &&
                        localTextureResolver.invoke(id) === raw &&
                        currentMax == safeMax &&
                        currentProfile == effectiveProfile
                    ) {
                        val byteSize = prepared.levels.sumOf { it.size.toLong() }.coerceAtLeast(1L)
                        putLocalPrepared(
                            key = key,
                            entry = CachedLocalTexture(
                                source = raw,
                                maxDimension = safeMax,
                                profile = effectiveProfile,
                                data = prepared,
                                byteSize = byteSize,
                            ),
                            reqGen = reqGen,
                            reqEpoch = reqEpoch,
                        )
                    }
                    prepared
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }
        }
        inFlight = InFlightLocalPrep(
            source = raw,
            maxDimension = safeMax,
            profile = effectiveProfile,
            job = job,
        )
        if (existing != null) {
            val replaced = localPrepInFlight.replace(key, existing, inFlight)
            if (!replaced) {
                val prior = localPrepInFlight.putIfAbsent(key, inFlight)
                if (prior != null) {
                    job.cancel()
                    val _ = prior.job.start()
                    return true
                }
            } else if (!existing.job.isCompleted) {
                existing.job.cancel()
            }
        } else {
            val prior = localPrepInFlight.putIfAbsent(key, inFlight)
            if (prior != null) {
                job.cancel()
                val _ = prior.job.start()
                return true
            }
        }
        if (generation.get() != reqGen || localPreparedEpoch.get() != reqEpoch) {
            val _ = localPrepInFlight.remove(key, inFlight)
            job.cancel()
            return false
        }
        val _ = job.invokeOnCompletion {
            val _ = localPrepInFlight.remove(key, inFlight)
        }
        val _ = job.start()
        return true
    }

    private fun requestForDistanceDeferred(
        id: UUID,
        targetMaxDimension: Int,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Deferred<Result<TextureData>>? {
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        if (LocalTextureRegistry.isLocalTextureId(id)) return null
        val safeMax = maxDimension.coerceAtLeast(1)
        val usageMax = if (usage.isLuminanceBump) {
            minOf(safeMax, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
        } else {
            safeMax
        }
        val minTarget = minOf(MIN_PRELOAD_MIP_DIM, usageMax)
        val clampedTarget = targetMaxDimension.coerceIn(minTarget, usageMax)
        val usageKey = UsageCacheKey(id, usage)
        val prevTarget = getRequestedTarget(usageKey)
        val existingRaw = fullCache[usageKey]
        val existing =
            if (existingRaw != null && existingRaw.isCancelled) {
                if (fullCache.remove(usageKey, existingRaw) && prevTarget != null) {
                    removeRequestedTargetIfValue(usageKey, prevTarget)
                }
                null
            } else {
                existingRaw
            }
        if (existing != null) {
            if (existing.completedFailureOrNull() != null) return existing
            val existingData = existing.completedValueOrNull()
            if (existingData != null && !existingData.isPreviewMip && existingData.targetMaxDimension >= clampedTarget) {
                telemetry.recordRamHit()
                if (prevTarget == null || clampedTarget > prevTarget) {
                    putRequestedTarget(usageKey, clampedTarget)
                }
                val _ = textureCacheHits.incrementAndGet()
                return existing
            }
            if (prevTarget != null && prevTarget >= clampedTarget) {
                existing.start()
                val _ = textureCacheHits.incrementAndGet()
                return existing
            }
            // Only replace an existing decode when significantly higher detail is needed (e.g. >= 2x).
            if (prevTarget != null && clampedTarget < prevTarget * 2 && clampedTarget < usageMax) {
                existing.start()
                val _ = textureCacheHits.incrementAndGet()
                return existing
            }
            if (prevTarget != null && prevTarget == usageMax) {
                existing.start()
                val _ = textureCacheHits.incrementAndGet()
                return existing
            }
        } else {
            fullFailures.get(usageKey)?.let { err ->
                return CompletableDeferred(Result.failure(err))
            }
        }
        val cacheKey = cacheKeyFor(id)
        val profile = compressionProfile
        val compressor = activeBlockCompressor
        val compCacheKey =
            if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
                compressedCacheKeyFor(id, clampedTarget, isPreview = false, profile = profile, usage = usage)
            } else {
                null
            }
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
            return null
        }

        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        val existingMipJob = mipCache[usageKey]
        val completedMipData = existingMipJob?.completedValueOrNull()
        val existingCompleted = existing?.completedValueOrNull() ?: completedMipData
        // Cancel any still-in-flight preview mip job superseded by this full-resolution request.
        if (existingMipJob != null && !existingMipJob.isCompleted && mipCache.remove(usageKey, existingMipJob)) {
            existingMipJob.cancel()
        }
        val hadPreview = completedMipData != null || mipCache.containsKey(usageKey)
        val decodeGate = if (highPriority) avatarDecodeGate else worldDecodeGate
        lateinit var job: Deferred<Result<TextureData>>
        job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val cachedCompressed =
                    if (compCacheKey != null) {
                        readCompressedDiskCache(compCacheKey, clampedTarget, profile, usage)
                    } else {
                        null
                    }
                var isPartialTarget = false
                var retainedForMemPromotion: ByteArray? = null
                val data = if (cachedCompressed != null) {
                    val _ = textureCacheHits.incrementAndGet()
                    telemetry.recordDiskHit()
                    isPartialTarget = cachedCompressed.isPreviewMip
                    cachedCompressed
                } else {
                    var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                    var stagedBytes = 0L
                    if (diskCache != null && diskCache.enabled) {
                        val rawSize = rawBytes!!.size.toLong()
                        if (tryReserveStagedBytes(rawSize)) {
                            stagedBytes = rawSize
                        } else {
                            rawBytes = null
                        }
                    }
                    try {
                        decodeGate.withPermit {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            val bytesToDecode = rawBytes
                                ?: readDiskCachedRaw(cacheKey)
                                ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                            rawBytes = null
                            val effectiveMax = if (usage.isLuminanceBump) {
                                minOf(maxDimension.coerceAtLeast(1), LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
                            } else {
                                maxDimension.coerceAtLeast(1)
                            }
                            val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                            val discard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                            val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                            val targetDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveTarget)
                            val fullDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveMax)
                            isPartialTarget = effectiveTarget < effectiveMax && if (targetDims != null && fullDims != null) {
                                targetDims.first < fullDims.first || targetDims.second < fullDims.second
                            } else {
                                discard > fullDiscard
                            }
                            val decodeStartNs = System.nanoTime()
                            DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                                val img = J2kDecoder.decode(
                                    bytesToDecode,
                                    discardLevels = discard,
                                    maxSourcePixels = maxSourcePixels,
                                )
                                if (isPartialTarget && diskCache == null) {
                                    retainedForMemPromotion = bytesToDecode
                                }
                                buildTextureData(
                                    img = img,
                                    isPreviewMip = isPartialTarget,
                                    targetMaxDimension = effectiveTarget,
                                    profile = profile,
                                    compressor = compressor,
                                    usage = usage,
                                    existingCompressed = existingCompleted,
                                    isSuperseded = { (getRequestedTarget(usageKey) ?: 0) > clampedTarget },
                                )
                            }.also {
                                telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                            }
                        }
                    } finally {
                        if (stagedBytes > 0L) {
                            stagedRawBytes.addAndGet(-stagedBytes)
                        }
                    }.also { built ->
                        if (compCacheKey != null && CompressedTextureCacheCodec.isCacheableMipChain(built)) {
                            writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                        }
                    }
                }
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                retainedForMemPromotion?.let { bytes ->
                    synchronized(rawMemLock) {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        rawMemLru[id] = bytes
                    }
                }
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val removedMip = mipCache.remove(usageKey)
                if (removedMip != null) untrackMipDecoded(usageKey)
                if (hadPreview || removedMip != null) {
                    _upgradedToFullCount.incrementAndGet()
                }
                if (!isPartialTarget) {
                    synchronized(rawMemLock) {
                        if (generation.get() == reqGen) {
                            val _ = rawMemLru.remove(id)
                        }
                    }
                }
                if (!trackFullDecoded(usageKey, TextureEviction.gpuBytes(data), reqGen)) {
                    throw CancellationException("TextureFetcher reset for grid switch")
                }
                data
            }.onFailure { err ->
                if (err is CancellationException) throw err
                synchronized(decodedLock) {
                    if (generation.get() == reqGen && FailureTombstone.isCacheable(err)) {
                        val _ = fullFailures.record(usageKey, err)
                    }
                }
                if (fullCache.remove(usageKey, job)) {
                    removeRequestedTargetIfValue(usageKey, clampedTarget)
                }
            }
        }
        if (existing != null) {
            if (generation.get() != reqGen) {
                job.cancel()
                return null
            }
            val replaced = fullCache.replace(usageKey, existing, job)
            if (!replaced) {
                if (generation.get() != reqGen) {
                    job.cancel()
                    return null
                }
                val prior = fullCache.putIfAbsent(usageKey, job)
                if (prior != null) {
                    job.cancel()
                    prior.start()
                    return prior
                }
            }
            putRequestedTarget(usageKey, clampedTarget)
            if (generation.get() != reqGen) {
                val _ = fullCache.remove(usageKey, job)
                removeRequestedTargetIfValue(usageKey, clampedTarget)
                job.cancel()
                return null
            }
            if (!existing.isCompleted) {
                existing.cancel()
            }
            job.invokeOnCompletion { cause ->
                if (cause != null && fullCache.remove(usageKey, job)) {
                    removeRequestedTargetIfValue(usageKey, clampedTarget)
                }
            }
            job.start()
            return job
        }
        val prior = fullCache.putIfAbsent(usageKey, job)
        if (prior != null) {
            job.cancel()
            prior.start()
            return prior
        }
        putRequestedTarget(usageKey, clampedTarget)
        if (generation.get() != reqGen) {
            val _ = fullCache.remove(usageKey, job)
            removeRequestedTargetIfValue(usageKey, clampedTarget)
            job.cancel()
            return null
        }
        job.invokeOnCompletion { cause ->
            if (cause != null && fullCache.remove(usageKey, job)) {
                removeRequestedTargetIfValue(usageKey, clampedTarget)
            }
        }
        job.start()
        return job
    }

    /**
     * Progressive avatar texture request coalesced onto the dedicated high-priority avatar decode
     * lane. Avoids launching a redundant low-resolution preview decode alongside an immediate
     * full-resolution request for the same texture UUID.
     */
    fun requestAvatarProgressive(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestForDistance(id, targetMaxDimension = targetMaxDimension, highPriority = true, usage = usage)

    /**
     * Suspends until the texture for [id] is downloaded and decoded as uncompressed RGBA8
     * (or returns `null` if no capability is available or decoding fails). Intended for
     * lightweight 2D UI previews such as resident profile portraits and pick/classified snapshots.
     */
    suspend fun awaitTexture(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
    ): TextureData? {
        if (AvatarTextureSlots.isBomSentinel(id)) return null
        val activeMax = targetMaxDimension.coerceIn(1, maxDimension.coerceAtLeast(1))
        peek(id)?.takeUnless { it.pixelFormat.isCompressed || it.pixelFormat == TexturePixelFormat.RG8 }?.let {
            val _ = textureCacheHits.incrementAndGet()
            return it
        }
        if (LocalTextureRegistry.isLocalTextureId(id)) {
            return localTextureResolver?.invoke(id)
        }
        if (compressionProfile.isEnabled && activeBlockCompressor != null) {
            val cacheKey = cacheKeyFor(id)
            val cap = capability()
            if (cap == null && !hasLocalRaw(id, cacheKey)) return null
            val reqGen = generation.get()
            return runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                var stagedBytes = 0L
                val rawSize = rawBytes!!.size.toLong()
                if (tryReserveStagedBytes(rawSize)) {
                    stagedBytes = rawSize
                } else if (diskCache != null && diskCache.enabled) {
                    rawBytes = null
                }
                try {
                    worldDecodeGate.withPermit {
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        val bytesToDecode = rawBytes
                            ?: readDiskCachedRaw(cacheKey)
                            ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = false)
                        rawBytes = null
                        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                        withContext(Dispatchers.Default) {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            val decodeStartNs = System.nanoTime()
                            DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                                val discard = J2kHeader.discardLevelsFor(bytesToDecode, activeMax)
                                val img = J2kDecoder.decode(
                                    bytesToDecode,
                                    discardLevels = discard,
                                    maxSourcePixels = maxSourcePixels,
                                )
                                TextureOps.fromImage(
                                    img = img,
                                    isPreviewMip = false,
                                    generateCpuMipChain = false,
                                    targetMaxDimension = activeMax,
                                )
                            }.also {
                                telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                            }
                        }
                    }
                } finally {
                    if (stagedBytes > 0L) {
                        stagedRawBytes.addAndGet(-stagedBytes)
                    }
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }.getOrNull()
        }
        val deferred = requestForDistanceDeferred(id, targetMaxDimension = activeMax) ?: return null
        return runCatching {
            deferred.await().getOrNull()
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }.getOrNull()
    }

    /** Currently requested target max dimension for [id], or null if not yet requested. */
    fun requestedTargetDimension(id: UUID, usage: TextureUsage = TextureUsage.LINEAR_DATA): Int? = getRequestedTarget(UsageCacheKey(id, usage))

    /**
     * Start (or join) a distance-targeted full-resolution async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Invokes immediately when already completed.
     * Returns `false` if no capability or local cached codestream is currently available.
     */
    fun observeFullAsync(
        id: UUID,
        targetMaxDimension: Int = maxDimension,
        highPriority: Boolean = false,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        val deferred = requestForDistanceDeferred(id, targetMaxDimension, highPriority, usage = usage) ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Start (or join) a low-resolution preview mipmap async stream for [id] and invoke
     * [onReady] or [onFailed] once decoded. Returns `false` if already present/queued or
     * when no capability/local cache is available.
     */
    fun observeMipAsync(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
        onReady: (TextureData) -> Unit,
        onFailed: (Throwable) -> Unit = {},
    ): Boolean {
        val deferred = requestMipDeferred(id, targetMaxDimension, usage = usage).deferred ?: return false
        deferred.invokeOnCompletion { cause ->
            if (cause != null) {
                onFailed(cause)
            } else {
                val value = deferred.completedValueOrNull()
                if (value != null) {
                    onReady(value)
                } else {
                    deferred.completedFailureOrNull()?.let(onFailed)
                }
            }
        }
        return true
    }

    /**
     * Predictively preload a lower-resolution JPEG 2000 mipmap (bounded by [targetMaxDimension])
     * for an object approaching the player's viewport.
     *
     * Never duplicates an active full-resolution fetch or an already-queued preview mip, and runs
     * on its own preload concurrency gate so active viewport textures are never starved.
     *
     * Returns `true` if a new predictive mip preload was queued, or `false` if already present,
     * failed, or no capability is available.
     */
    fun requestMip(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): Boolean = requestMipDeferred(id, targetMaxDimension, usage = usage).newlyQueued

    private fun requestMipDeferred(
        id: UUID,
        targetMaxDimension: Int = DEFAULT_PRELOAD_MIP_DIM,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): MipRequestResult {
        if (AvatarTextureSlots.isBomSentinel(id)) return MipRequestResult(null, newlyQueued = false)
        if (LocalTextureRegistry.isLocalTextureId(id)) return MipRequestResult(null, newlyQueued = false)
        val usageKey = UsageCacheKey(id, usage)
        val existingFull = fullCache[usageKey]
        if (existingFull != null) {
            if (existingFull.isCancelled) {
                val _ = fullCache.remove(usageKey, existingFull)
            } else {
                val activeMip = mipCache[usageKey]?.takeUnless { it.isCancelled }
                return MipRequestResult(activeMip ?: existingFull, newlyQueued = false)
            }
        }
        val existingMip = mipCache[usageKey]
        if (existingMip != null) {
            if (existingMip.isCancelled) {
                val _ = mipCache.remove(usageKey, existingMip)
            } else {
                return MipRequestResult(existingMip, newlyQueued = false)
            }
        }
        (fullFailures.get(usageKey) ?: mipFailures.get(usageKey))?.let { err ->
            return MipRequestResult(CompletableDeferred(Result.failure(err)), newlyQueued = false)
        }
        val cacheKey = cacheKeyFor(id)
        val safeMax = maxDimension.coerceAtLeast(1)
        val usageMax = if (usage.isLuminanceBump) {
            minOf(safeMax, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
        } else {
            safeMax
        }
        val minTarget = minOf(MIN_PRELOAD_MIP_DIM, usageMax)
        val clampedTarget = targetMaxDimension.coerceIn(minTarget, usageMax)
        val profile = compressionProfile
        val compressor = activeBlockCompressor
        val compCacheKey =
            if ((profile.isEnabled && compressor != null) || usage.isTangentNormalMap) {
                compressedCacheKeyFor(id, clampedTarget, isPreview = true, profile = profile, usage = usage)
            } else {
                null
            }
        val cap = capability()
        if (cap == null && !hasLocalRaw(id, cacheKey) && (compCacheKey == null || diskCache?.contains(compCacheKey) != true)) {
            return MipRequestResult(null, newlyQueued = false)
        }

        val reqGen = generation.get()
        val expectedDirGen = diskCache?.dirGeneration()
        lateinit var job: Deferred<Result<TextureData>>
        job = scope.async(Dispatchers.Default, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val cachedCompressed =
                    if (compCacheKey != null) {
                        readCompressedDiskCache(compCacheKey, clampedTarget, profile, usage)
                    } else {
                        null
                    }
                var isPreview = false
                var retainedForMemPromotion: ByteArray? = null
                val data = if (cachedCompressed != null) {
                    telemetry.recordDiskHit()
                    isPreview = cachedCompressed.isPreviewMip
                    cachedCompressed
                } else {
                    var rawBytes: ByteArray? = fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                    var stagedBytes = 0L
                    if (diskCache != null && diskCache.enabled) {
                        val rawSize = rawBytes!!.size.toLong()
                        if (tryReserveStagedBytes(rawSize)) {
                            stagedBytes = rawSize
                        } else {
                            rawBytes = null
                        }
                    }
                    try {
                        preloadDecodeGate.withPermit {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            if (fullCache.containsKey(usageKey)) {
                                throw CancellationException("Preview mip superseded by full-resolution request")
                            }
                            val bytesToDecode = rawBytes
                                ?: readDiskCachedRaw(cacheKey)
                                ?: fetchRawBytes(id, cacheKey, cap, reqGen, isPreload = true)
                            rawBytes = null
                            val effectiveMax = if (usage.isLuminanceBump) {
                                minOf(maxDimension.coerceAtLeast(1), LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
                            } else {
                                maxDimension.coerceAtLeast(1)
                            }
                            val effectiveTarget = clampedTarget.coerceAtMost(effectiveMax)
                            val mipDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveTarget)
                            val fullDiscard = J2kHeader.discardLevelsFor(bytesToDecode, effectiveMax)
                            val targetDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveTarget)
                            val fullDims = J2kHeader.effectiveDimensionsFor(bytesToDecode, effectiveMax)
                            isPreview = effectiveTarget < effectiveMax && if (targetDims != null && fullDims != null) {
                                targetDims.first < fullDims.first || targetDims.second < fullDims.second
                            } else {
                                mipDiscard > fullDiscard
                            }
                            val decodeStartNs = System.nanoTime()
                            DiagnosticsTrace.section("Linkpoint.TextureDecode") {
                                val img = J2kDecoder.decode(
                                    bytesToDecode,
                                    discardLevels = mipDiscard,
                                    maxSourcePixels = maxSourcePixels,
                                )
                                if (isPreview && diskCache == null) {
                                    retainedForMemPromotion = bytesToDecode
                                }
                                buildTextureData(
                                    img = img,
                                    isPreviewMip = isPreview,
                                    targetMaxDimension = effectiveTarget,
                                    profile = profile,
                                    compressor = compressor,
                                    usage = usage,
                                    isSuperseded = { fullCache.containsKey(usageKey) },
                                )
                            }.also {
                                telemetry.recordDecodeNanos(System.nanoTime() - decodeStartNs)
                            }
                        }
                    } finally {
                        if (stagedBytes > 0L) {
                            stagedRawBytes.addAndGet(-stagedBytes)
                        }
                    }.also { built ->
                        if (compCacheKey != null && CompressedTextureCacheCodec.isCacheableMipChain(built)) {
                            writeCompressedDiskCache(compCacheKey, built, expectedDirGeneration = expectedDirGen)
                        }
                    }
                }
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                val byteCount = TextureEviction.gpuBytes(data)
                if (isPreview) {
                    retainedForMemPromotion?.let { bytes ->
                        synchronized(rawMemLock) {
                            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                            rawMemLru[id] = bytes
                        }
                    }
                    if (!trackMipDecoded(usageKey, byteCount, reqGen)) {
                        throw CancellationException("TextureFetcher reset for grid switch")
                    }
                    _preloadedMipCount.incrementAndGet()
                } else {
                    // Source texture is already <= targetMaxDimension: promote directly to fullCache
                    // so entering the viewport never triggers a redundant second decode.
                    val promoted = kotlinx.coroutines.CompletableDeferred(Result.success(data))
                    if (fullCache.putIfAbsent(usageKey, promoted) == null) {
                        if (generation.get() != reqGen) {
                            val _ = fullCache.remove(usageKey, promoted)
                            throw CancellationException("TextureFetcher reset for grid switch")
                        }
                        putRequestedTarget(usageKey, clampedTarget)
                        if (generation.get() != reqGen) {
                            val _ = fullCache.remove(usageKey, promoted)
                            removeRequestedTargetIfValue(usageKey, clampedTarget)
                            throw CancellationException("TextureFetcher reset for grid switch")
                        }
                        if (!trackFullDecoded(usageKey, byteCount, reqGen)) {
                            val _ = fullCache.remove(usageKey, promoted)
                            removeRequestedTargetIfValue(usageKey, clampedTarget)
                            throw CancellationException("TextureFetcher reset for grid switch")
                        }
                    }
                    if (!trackMipDecoded(usageKey, byteCount, reqGen)) {
                        throw CancellationException("TextureFetcher reset for grid switch")
                    }
                    _preloadedMipCount.incrementAndGet()
                }
                data
            }.onFailure { err ->
                if (err is CancellationException) throw err
                synchronized(decodedLock) {
                    if (generation.get() == reqGen && FailureTombstone.isCacheable(err)) {
                        val _ = mipFailures.record(usageKey, err)
                    }
                }
                val _ = mipCache.remove(usageKey, job)
            }
        }
        val prior = mipCache.putIfAbsent(usageKey, job)
        if (prior != null) {
            job.cancel()
            return MipRequestResult(prior, newlyQueued = false)
        }
        if (generation.get() != reqGen) {
            val _ = mipCache.remove(usageKey, job)
            job.cancel()
            return MipRequestResult(null, newlyQueued = false)
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) {
                val _ = mipCache.remove(usageKey, job)
            }
        }
        job.start()
        return MipRequestResult(job, newlyQueued = true)
    }

    /**
     * Evict specific server texture [ids] from all in-memory decoded/raw/failure caches,
     * cancel any in-flight fetch/decode jobs for those IDs, and delete their raw (`tex_<uuid>`)
     * and compressed disk-cache entries so the next render re-fetches fresh bytes.
     *
     * Skips [FaceAppearance.NULL_ID] and synthetic [LocalTextureRegistry] UUIDs.
     * Returns the number of unique valid texture IDs targeted for eviction.
     */
    fun evictTextures(ids: Collection<UUID>): Int {
        if (ids.isEmpty()) return 0
        val sanitized = LinkedHashSet<UUID>(ids.size)
        for (id in ids) {
            if (id == FaceAppearance.NULL_ID || LocalTextureRegistry.isLocalTextureId(id)) continue
            val _ = sanitized.add(id)
        }
        if (sanitized.isEmpty()) return 0

        val jobsToCancel = ArrayList<Deferred<*>>()
        val diskKeysToRemove = HashSet<String>(sanitized.size * 4)
        val profile = compressionProfile
        val candidateDims = LinkedHashSet<Int>(8).apply {
            val _ = add(maxDimension.coerceAtLeast(1))
            val _ = add(64)
            val _ = add(128)
            val _ = add(256)
            val _ = add(512)
            val _ = add(1024)
            val _ = add(2048)
        }

        for (id in sanitized) {
            for (usage in TextureUsage.entries) {
                val key = UsageCacheKey(id, usage)
                fullCache.remove(key)?.let { d ->
                    if (!d.isCompleted) jobsToCancel.add(d)
                }
                mipCache.remove(key)?.let { d ->
                    if (!d.isCompleted) jobsToCancel.add(d)
                }
                untrackFullDecoded(key)
                untrackMipDecoded(key)
                fullFailures.remove(key)
                mipFailures.remove(key)
                val requestedDim = synchronized(requestedTargetsLock) { requestedTargets.remove(key) }
                if (requestedDim != null) {
                    val _ = candidateDims.add(requestedDim)
                }
            }
            inFlightRaw.remove(id)?.let { d ->
                if (!d.isCompleted) jobsToCancel.add(d)
            }
            synchronized(rawMemLock) {
                val _ = rawMemLru.remove(id)
            }
            val _ = diskKeysToRemove.add(cacheKeyFor(id))
            compressedDiskKeysByTexture.remove(id)?.let { tracked ->
                val _ = diskKeysToRemove.addAll(tracked)
            }
            if (diskCache != null) {
                for (usage in TextureUsage.entries) {
                    if (!profile.isEnabled && !usage.isTangentNormalMap) continue
                    for (dim in candidateDims) {
                        val _ = diskKeysToRemove.add(formatCompressedCacheKey(id, dim, isPreview = false, profile = profile, usage = usage))
                        val _ = diskKeysToRemove.add(formatCompressedCacheKey(id, dim, isPreview = true, profile = profile, usage = usage))
                    }
                }
            }
        }

        for (job in jobsToCancel) {
            if (!job.isCompleted) job.cancel()
        }
        if (diskKeysToRemove.isNotEmpty()) {
            val _ = diskCache?.removeKeys(diskKeysToRemove)
        }
        return sanitized.size
    }

    fun clear() {
        synchronized(decodedLock) {
            val _ = generation.incrementAndGet()
            fullDecodedLru.clear()
            fullDecodedBytes = 0L
            mipDecodedLru.clear()
            mipDecodedBytes = 0L
            fullFailures.clear()
            mipFailures.clear()
            clearRequestedTargets()
        }
        synchronized(rawMemLock) { rawMemLru.clear() }
        compressedDiskKeysByTexture.clear()
        evictAllLocalPrepared()
        val fullSnapshot = ArrayList(fullCache.values)
        val mipSnapshot = ArrayList(mipCache.values)
        val rawSnapshot = ArrayList(inFlightRaw.values)
        fullCache.clear()
        mipCache.clear()
        inFlightRaw.clear()
        for (d in fullSnapshot) if (!d.isCompleted) d.cancel()
        for (d in mipSnapshot) if (!d.isCompleted) d.cancel()
        for (d in rawSnapshot) if (!d.isCompleted) d.cancel()
    }

    private fun trackFullDecoded(key: UsageCacheKey, byteCount: Long, reqGen: Long): Boolean {
        val evicted = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            if (generation.get() != reqGen) return false
            fullDecodedLru.remove(key)?.let { fullDecodedBytes -= it }
            fullDecodedLru[key] = byteCount
            fullDecodedBytes += byteCount
            if (maxDecodedCacheBytes > 0L && fullDecodedBytes > maxDecodedCacheBytes) {
                val it = fullDecodedLru.entries.iterator()
                while (fullDecodedBytes > maxDecodedCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == key) continue
                    fullDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        if (generation.get() != reqGen) return false
        for (victim in evicted) {
            val d = fullCache[victim]
            if (d != null && d.isCompletedSuccess() && fullCache.remove(victim, d)) {
                removeRequestedTarget(victim)
            }
        }
        return true
    }

    private fun trackMipDecoded(key: UsageCacheKey, byteCount: Long, reqGen: Long): Boolean {
        val evicted = ArrayList<UsageCacheKey>()
        synchronized(decodedLock) {
            if (generation.get() != reqGen) return false
            mipDecodedLru.remove(key)?.let { mipDecodedBytes -= it }
            mipDecodedLru[key] = byteCount
            mipDecodedBytes += byteCount
            if (maxMipCacheBytes > 0L && mipDecodedBytes > maxMipCacheBytes) {
                val it = mipDecodedLru.entries.iterator()
                while (mipDecodedBytes > maxMipCacheBytes && it.hasNext()) {
                    val entry = it.next()
                    if (entry.key == key) continue
                    mipDecodedBytes -= entry.value
                    evicted += entry.key
                    it.remove()
                }
            }
        }
        if (generation.get() != reqGen) return false
        for (victim in evicted) {
            val m = mipCache[victim]
            if (m != null && m.isCompletedSuccess()) {
                val _ = mipCache.remove(victim, m)
            }
        }
        return true
    }

    private fun untrackFullDecoded(key: UsageCacheKey) {
        synchronized(decodedLock) {
            fullDecodedLru.remove(key)?.let { fullDecodedBytes = (fullDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    private fun untrackMipDecoded(key: UsageCacheKey) {
        synchronized(decodedLock) {
            mipDecodedLru.remove(key)?.let { mipDecodedBytes = (mipDecodedBytes - it).coerceAtLeast(0L) }
        }
    }

    private fun cacheKeyFor(id: UUID): String = "tex_$id"

    internal fun compressedCacheKeyFor(
        id: UUID,
        targetMaxDimension: Int,
        isPreview: Boolean,
        profile: TextureCompressionProfile,
        usage: TextureUsage = TextureUsage.LINEAR_DATA,
    ): String {
        val key = formatCompressedCacheKey(id, targetMaxDimension, isPreview, profile, usage)
        if (diskCache != null) {
            val _ = compressedDiskKeysByTexture.computeIfAbsent(id) { ConcurrentHashMap.newKeySet() }.add(key)
        }
        return key
    }

    private fun formatCompressedCacheKey(
        id: UUID,
        targetMaxDimension: Int,
        isPreview: Boolean,
        profile: TextureCompressionProfile,
        usage: TextureUsage,
    ): String {
        val kind = if (isPreview) "texcm" else "texc"
        return "${kind}_${CompressedTextureCacheCodec.CACHE_VERSION_TAG}_${usage.cacheTag}_${id}_${targetMaxDimension}_${profile.cacheKeySuffix}"
    }

    private fun buildTextureData(
        img: J2kImage,
        isPreviewMip: Boolean,
        targetMaxDimension: Int,
        profile: TextureCompressionProfile,
        compressor: TextureBlockCompressor?,
        usage: TextureUsage,
        existingCompressed: TextureData? = null,
        isSuperseded: () -> Boolean = { false },
    ): TextureData {
        val effectiveCap = if (usage.isLuminanceBump) {
            minOf(targetMaxDimension, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM)
        } else {
            targetMaxDimension
        }
        val cappedImg = TextureOps.downsampleToMaxDimension(
            img = img,
            targetMaxDimension = effectiveCap,
            usage = if (usage.isLuminanceBump) TextureUsage.LINEAR_DATA else usage,
        )
        if (cappedImg.width > 0 && cappedImg.height > 0 && usage.isLuminanceBump) {
            val topDown = TextureOps.toTopDownRgba(cappedImg)
            val diffuseRgba = TextureData(
                width = cappedImg.width,
                height = cappedImg.height,
                hasAlpha = false,
                levels = listOf(topDown.rgba),
                isFullyTransparent = false,
                isPreviewMip = isPreviewMip,
                targetMaxDimension = effectiveCap,
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = usage,
                isTopDown = true,
            )
            val normalRgba = LegacySurfaceMaterial.generateLuminanceBumpNormalMap(
                diffuse = diffuseRgba,
                invert = usage == TextureUsage.LUMINANCE_BUMP_DARKNESS,
                maxDim = effectiveCap,
            )
            if (normalRgba != null && normalRgba.levels.isNotEmpty()) {
                val targetFormat = TexturePixelFormat.RG8
                if (existingCompressed != null &&
                    existingCompressed.pixelFormat == targetFormat &&
                    existingCompressed.usage == usage &&
                    existingCompressed.isTopDown &&
                    existingCompressed.width == normalRgba.width &&
                    existingCompressed.height == normalRgba.height &&
                    !existingCompressed.hasAlpha &&
                    !existingCompressed.isFullyTransparent &&
                    existingCompressed.levels.isNotEmpty()
                ) {
                    return TextureData(
                        width = normalRgba.width,
                        height = normalRgba.height,
                        hasAlpha = false,
                        levels = existingCompressed.levels,
                        isFullyTransparent = false,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = effectiveCap,
                        pixelFormat = targetFormat,
                        usage = usage,
                        isTopDown = true,
                    )
                }
                if (isSuperseded()) {
                    throw CancellationException("Texture compression superseded by higher-resolution request")
                }
                val levels = compressor?.compressMipChain(
                    rgbaTopDown = normalRgba.levels[0],
                    width = normalRgba.width,
                    height = normalRgba.height,
                    format = targetFormat,
                    usage = TextureUsage.TANGENT_NORMAL,
                )?.takeIf { it.isNotEmpty() }
                    ?: TextureOps.buildNormalMipChain(
                        rgbaTopDown = normalRgba.levels[0],
                        w = normalRgba.width,
                        h = normalRgba.height,
                        hasAlpha = false,
                    )
                return TextureData(
                    width = normalRgba.width,
                    height = normalRgba.height,
                    hasAlpha = false,
                    levels = levels,
                    isFullyTransparent = false,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = effectiveCap,
                    pixelFormat = targetFormat,
                    usage = usage,
                    isTopDown = true,
                )
            }
        }
        if (cappedImg.width > 0 && cappedImg.height > 0 && usage == TextureUsage.TANGENT_NORMAL) {
            val topDown = TextureOps.toTopDownRgba(cappedImg)
            val targetFormat = if (topDown.hasAlpha) TexturePixelFormat.RGBA8 else TexturePixelFormat.RG8
            if (existingCompressed != null &&
                existingCompressed.pixelFormat == targetFormat &&
                existingCompressed.usage == TextureUsage.TANGENT_NORMAL &&
                existingCompressed.isTopDown &&
                existingCompressed.width == cappedImg.width &&
                existingCompressed.height == cappedImg.height &&
                existingCompressed.hasAlpha == topDown.hasAlpha &&
                existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
                existingCompressed.levels.isNotEmpty()
            ) {
                return TextureData(
                    width = cappedImg.width,
                    height = cappedImg.height,
                    hasAlpha = topDown.hasAlpha,
                    levels = existingCompressed.levels,
                    isFullyTransparent = topDown.isFullyTransparent,
                    isPreviewMip = isPreviewMip,
                    targetMaxDimension = targetMaxDimension,
                    pixelFormat = targetFormat,
                    usage = TextureUsage.TANGENT_NORMAL,
                    isTopDown = true,
                )
            }
            if (isSuperseded()) {
                throw CancellationException("Texture compression superseded by higher-resolution request")
            }
            val levels = compressor?.compressMipChain(
                rgbaTopDown = topDown.rgba,
                width = cappedImg.width,
                height = cappedImg.height,
                format = targetFormat,
                usage = TextureUsage.TANGENT_NORMAL,
            )?.takeIf { it.isNotEmpty() }
                ?: TextureOps.buildNormalMipChain(
                    rgbaTopDown = topDown.rgba,
                    w = cappedImg.width,
                    h = cappedImg.height,
                    hasAlpha = topDown.hasAlpha,
                )
            return TextureData(
                width = cappedImg.width,
                height = cappedImg.height,
                hasAlpha = topDown.hasAlpha,
                levels = levels,
                isFullyTransparent = topDown.isFullyTransparent,
                isPreviewMip = isPreviewMip,
                targetMaxDimension = targetMaxDimension,
                pixelFormat = targetFormat,
                usage = TextureUsage.TANGENT_NORMAL,
                isTopDown = true,
            )
        }
        if (profile.isEnabled && compressor != null && cappedImg.width > 0 && cappedImg.height > 0) {
            val topDown = TextureOps.toTopDownRgba(cappedImg)
            val targetFormat = profile.formatFor(topDown.hasAlpha)
            if (targetFormat.isCompressed) {
                if (existingCompressed != null &&
                    existingCompressed.pixelFormat == targetFormat &&
                    existingCompressed.usage == usage &&
                    existingCompressed.width == cappedImg.width &&
                    existingCompressed.height == cappedImg.height &&
                    existingCompressed.hasAlpha == topDown.hasAlpha &&
                    existingCompressed.isFullyTransparent == topDown.isFullyTransparent &&
                    existingCompressed.levels.isNotEmpty()
                ) {
                    return TextureData(
                        width = cappedImg.width,
                        height = cappedImg.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = existingCompressed.levels,
                        isFullyTransparent = topDown.isFullyTransparent,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = targetMaxDimension,
                        pixelFormat = targetFormat,
                        usage = usage,
                        isTopDown = true,
                    )
                }
                if (isSuperseded()) {
                    throw CancellationException("Texture compression superseded by higher-resolution request")
                }
                val compressedLevels = compressor.compressMipChain(
                    rgbaTopDown = topDown.rgba,
                    width = cappedImg.width,
                    height = cappedImg.height,
                    format = targetFormat,
                    usage = usage,
                )
                if (!compressedLevels.isNullOrEmpty()) {
                    return TextureData(
                        width = cappedImg.width,
                        height = cappedImg.height,
                        hasAlpha = topDown.hasAlpha,
                        levels = compressedLevels,
                        isFullyTransparent = topDown.isFullyTransparent,
                        isPreviewMip = isPreviewMip,
                        targetMaxDimension = targetMaxDimension,
                        pixelFormat = targetFormat,
                        usage = usage,
                        isTopDown = true,
                    )
                }
            }
        }
        return TextureOps.fromImage(
            img = cappedImg,
            isPreviewMip = isPreviewMip,
            generateCpuMipChain = generateCpuMipChain,
            targetMaxDimension = targetMaxDimension,
            usage = usage,
        )
    }

    private suspend fun readCompressedDiskCache(
        compCacheKey: String,
        targetMaxDimension: Int,
        profile: TextureCompressionProfile,
        usage: TextureUsage,
    ): TextureData? {
        val blob = readDiskCachedRaw(compCacheKey) ?: return null
        val decoded = CompressedTextureCacheCodec.decode(blob, targetMaxDimension) ?: return null
        if (decoded.usage != usage) return null
        if (decoded.pixelFormat != expectedPixelFormatFor(decoded.hasAlpha, usage, profile)) return null
        if (decoded.width > targetMaxDimension || decoded.height > targetMaxDimension) return null
        return decoded
    }

    private suspend fun writeCompressedDiskCache(
        compCacheKey: String,
        data: TextureData,
        expectedDirGeneration: Long? = null,
    ) {
        val blob = CompressedTextureCacheCodec.encode(data) ?: return
        writeDiskCachedRaw(compCacheKey, blob, expectedDirGeneration = expectedDirGeneration)
    }

    private fun hasLocalRaw(id: UUID, cacheKey: String): Boolean {
        if (diskCache?.contains(cacheKey) == true) return true
        if (inFlightRaw.containsKey(id)) return true
        return synchronized(rawMemLock) { rawMemLru.containsKey(id) }
    }

    private fun tryReserveStagedBytes(bytes: Long): Boolean {
        if (bytes <= 0L) return true
        while (true) {
            val current = stagedRawBytes.get()
            if (current + bytes > maxStagedRawBytesLimit) return false
            if (stagedRawBytes.compareAndSet(current, current + bytes)) return true
        }
    }

    private suspend fun readDiskCachedRaw(cacheKey: String): ByteArray? {
        val cache = diskCache ?: return null
        if (!cache.enabled) return null
        return withContext(Dispatchers.IO) {
            diskGate.withPermit {
                cache.get(cacheKey)
            }
        }
    }

    private suspend fun writeDiskCachedRaw(
        cacheKey: String,
        data: ByteArray,
        expectedDirGeneration: Long? = null,
    ) {
        val cache = diskCache ?: return
        if (!cache.enabled || data.isEmpty()) return
        withContext(Dispatchers.IO) {
            diskGate.withPermit {
                cache.put(cacheKey, data, expectedDirGeneration = expectedDirGeneration)
            }
        }
    }

    private suspend fun fetchFromHttpWithRetry(id: UUID, url: String, isPreload: Boolean): ByteArray {
        var lastError: Throwable? = null
        for (attempt in 0 until MAX_HTTP_ATTEMPTS) {
            try {
                val r = withContext(Dispatchers.IO) {
                    if (isPreload) {
                        preloadHttpGate.withPermit {
                            httpGate.withPermit {
                                telemetry.beginHttpRequest()
                                val httpStartNs = System.nanoTime()
                                try {
                                    http.get(url, HEADERS, TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also {
                                        telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                                    throw e
                                } finally {
                                    telemetry.endHttpRequest()
                                }
                            }
                        }
                    } else {
                        httpGate.withPermit {
                            telemetry.beginHttpRequest()
                            val httpStartNs = System.nanoTime()
                            try {
                                http.get(url, HEADERS, TIMEOUT_MS, maxResponseBytes = effectiveMaxResponseBytes).also {
                                    telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                telemetry.recordHttpFetchNanos(System.nanoTime() - httpStartNs)
                                throw e
                            } finally {
                                telemetry.endHttpRequest()
                            }
                        }
                    }
                }
                if (r.ok) return r.body
                telemetry.recordHttpError()
                val err = HttpStatusException(r.status, "Texture $id: HTTP ${r.status}")
                if (err.isPermanentClientError) throw err
                lastError = err
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpStatusException) {
                if (e.isPermanentClientError) throw e
                lastError = e
            } catch (e: IOException) {
                telemetry.recordHttpError()
                lastError = e
            }
            if (attempt + 1 < MAX_HTTP_ATTEMPTS) {
                delay(HTTP_RETRY_DELAY_MS)
            }
        }
        throw lastError ?: IOException("Texture $id: HTTP download failed")
    }

    private suspend fun fetchRawBytes(
        id: UUID,
        cacheKey: String,
        capturedCap: String?,
        reqGen: Long,
        isPreload: Boolean = false,
    ): ByteArray {
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        synchronized(rawMemLock) { rawMemLru[id] }?.let {
            val _ = textureCacheHits.incrementAndGet()
            telemetry.recordRamHit()
            return it
        }
        readDiskCachedRaw(cacheKey)?.let {
            val _ = textureCacheHits.incrementAndGet()
            telemetry.recordDiskHit()
            return it
        }

        val existing = inFlightRaw[id]
        if (existing != null && !existing.isCancelled) {
            existing.start()
            val bytes = existing.await().getOrThrow()
            if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
            return bytes
        }

        val downloadJob = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
            runCatching {
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                synchronized(rawMemLock) { rawMemLru[id] }?.let {
                    telemetry.recordRamHit()
                    return@runCatching it
                }
                readDiskCachedRaw(cacheKey)?.let {
                    telemetry.recordDiskHit()
                    return@runCatching it
                }
                telemetry.recordMiss()
                val activeCap = capturedCap ?: capability()
                    ?: throw NoCapabilityException("No capability for Texture $id")
                val expectedDirGen = diskCache?.dirGeneration()
                val url = capabilityAssetUrl(activeCap, "texture_id", id)
                val _ = textureCacheMisses.incrementAndGet()
                val body = fetchFromHttpWithRetry(id, url, isPreload)
                if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
                if (diskCache != null && diskCache.enabled) {
                    writeDiskCachedRaw(cacheKey, body, expectedDirGeneration = expectedDirGen)
                } else {
                    // Retain the raw bytes before this job completes and
                    // leaves inFlightRaw, so a decode path arriving after
                    // the download finishes -- but before the first decode
                    // stores or drops its copy -- joins this download
                    // instead of issuing a duplicate HTTP fetch (CI #7951
                    // TextureFetcherConcurrencyTest coalescing failure).
                    // Bounded by the rawMemLru promotion ring; a completed
                    // full decode drops the entry again.
                    synchronized(rawMemLock) {
                        if (generation.get() == reqGen) {
                            rawMemLru[id] = body
                        }
                    }
                }
                body
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }
        }
        val winner = inFlightRaw.putIfAbsent(id, downloadJob) ?: downloadJob
        if (winner === downloadJob) {
            if (generation.get() != reqGen) {
                val _ = inFlightRaw.remove(id, downloadJob)
                downloadJob.cancel()
                throw CancellationException("TextureFetcher reset for grid switch")
            }
            downloadJob.invokeOnCompletion { val _ = inFlightRaw.remove(id, downloadJob) }
        } else {
            downloadJob.cancel()
        }
        winner.start()
        val bytes = winner.await().getOrThrow()
        if (generation.get() != reqGen) throw CancellationException("TextureFetcher reset for grid switch")
        return bytes
    }

    companion object {
        const val MIN_PRELOAD_MIP_DIM: Int = 32
        const val DEFAULT_PRELOAD_MIP_DIM: Int = 64
        const val AVATAR_PRELOAD_MIP_DIM: Int = 128
        const val DEFAULT_MAX_DIMENSION: Int = 512
        const val MAX_SUPPORTED_DIMENSION: Int = 1024
        const val DEFAULT_MAX_CONCURRENT: Int = 3
        const val DEFAULT_MAX_PRELOAD_CONCURRENT: Int = 2
        const val DEFAULT_MAX_AVATAR_CONCURRENT: Int = 3
        const val DEFAULT_MAX_DECODED_CACHE_BYTES: Long = 24L * 1024 * 1024
        const val MAX_TEXTURE_RESPONSE_BYTES: Int = 32 * 1024 * 1024
        const val DEFAULT_MAX_MIP_CACHE_BYTES: Long = 6L * 1024 * 1024
        private const val DISK_CONCURRENCY: Int = 4
        const val DEFAULT_HTTP_CONCURRENCY: Int = 8
        private const val PRELOAD_DECODE_CONCURRENCY: Int = 1
        const val DEFAULT_MAX_STAGED_RAW_BYTES: Long = 8L * 1024 * 1024
        const val DEFAULT_MAX_FAILURE_ENTRIES: Int = BoundedFailureCache.DEFAULT_MAX_ENTRIES
        const val DEFAULT_MAX_REQUESTED_TARGETS: Int = 1024
        private const val MAX_IN_MEMORY_RAW_PROMOTION: Int = 32
        private const val TIMEOUT_MS: Int = 15_000
        private const val MAX_HTTP_ATTEMPTS: Int = 2
        private const val HTTP_RETRY_DELAY_MS: Long = 100L
        private val HEADERS = mapOf("Accept" to "image/x-j2c")

        /** Construct a [TextureFetcher] configured with the limits of [tier]. */
        fun forMemoryTier(
            tier: TextureMemoryTier,
            http: Http,
            scope: CoroutineScope,
            capability: () -> String?,
            diskCache: DiskByteCache? = null,
            maxDecodedCacheBytes: Long = tier.maxDecodedCacheBytes,
            maxMipCacheBytes: Long = tier.maxMipCacheBytes,
            generateCpuMipChain: Boolean = true,
            blockCompressor: TextureBlockCompressor? = null,
            initialCompressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
            maxDimension: Int = tier.maxDimension,
            maxStagedRawBytes: Long = DEFAULT_MAX_STAGED_RAW_BYTES,
            localTextureResolver: ((UUID) -> TextureData?)? = null,
        ): TextureFetcher = TextureFetcher(
            http = http,
            scope = scope,
            capability = capability,
            maxDimension = maxDimension,
            maxConcurrent = tier.maxConcurrent,
            diskCache = diskCache,
            maxPreloadConcurrent = tier.maxPreloadConcurrent,
            maxDecodedCacheBytes = maxDecodedCacheBytes,
            maxMipCacheBytes = maxMipCacheBytes,
            maxAvatarConcurrent = tier.maxAvatarConcurrent,
            generateCpuMipChain = generateCpuMipChain,
            blockCompressor = blockCompressor,
            initialCompressionProfile = initialCompressionProfile,
            maxStagedRawBytes = maxStagedRawBytes,
            maxHttpConcurrent = tier.maxHttpConcurrent,
            maxResponseBytes = tier.maxResponseBytes,
            maxSourcePixels = tier.maxSourcePixels,
            tierMaxDimension = tier.maxAllowedDimension,
            localTextureResolver = localTextureResolver,
            maxLocalPreparedEntries = tier.maxLocalPreparedEntries,
            maxLocalPreparedBytes = tier.maxLocalPreparedBytes,
        )
    }
}

/** Reads just the image size from a codestream or JP2 file. */
object J2kHeader {
    /**
     * Lumiya-inspired screen-coverage & distance-based J2K decode dimension target.
     * Large distant objects or close objects decode full [maxDimension]; small distant scenery
     * steps down by wavelet power-of-two levels (especially when [discardBoost] > 0 under GPU load).
     */
    fun recommendedTargetDimension(
        distanceMeters: Float,
        boundingRadiusMeters: Float = 1.5f,
        maxDimension: Int = 512,
        discardBoost: Int = 0,
        isAvatarOrAttachment: Boolean = false,
    ): Int {
        val safeMax = maxDimension.coerceAtLeast(TextureFetcher.MIN_PRELOAD_MIP_DIM)
        val safeDist = if (distanceMeters.isFinite() && distanceMeters >= 0f) distanceMeters else 0f
        if (isAvatarOrAttachment && safeDist <= 28f) return safeMax
        val safeRadius = boundingRadiusMeters.coerceAtLeast(0.25f)
        // Apparent angular ratio: radius / distance. Close or huge objects get full resolution.
        val angular = safeRadius / max(safeDist, 1f)
        var shift = when {
            safeDist <= 14f || angular >= 0.30f -> 0
            safeDist <= 38f || angular >= 0.10f -> 1
            safeDist <= 85f || angular >= 0.04f -> 2
            else -> 3
        }
        if (safeDist > 16f && discardBoost > 0) {
            shift += discardBoost.coerceIn(0, 2)
        }
        return (safeMax shr shift).coerceIn(TextureFetcher.MIN_PRELOAD_MIP_DIM, safeMax)
    }

    private data class HeaderInfo(
        val width: Int,
        val height: Int,
        val xsiz: Long,
        val ysiz: Long,
        val xosiz: Long,
        val yosiz: Long,
        val decompositionLevels: Int?,
    )

    private fun ceilDivPow2Long(value: Long, shift: Int): Long {
        if (shift <= 0) return value
        val step = 1L shl shift.coerceAtMost(30)
        return (value + step - 1L) ushr shift.coerceAtMost(30)
    }

    private fun parseHeader(b: ByteArray): HeaderInfo? {
        fun u16(p: Int) = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF)
        fun u32(p: Int) = (u16(p) shl 16) or u16(p + 2)
        fun u32Long(p: Int) = u32(p).toLong() and 0xFFFFFFFFL
        var p = 0
        var end = b.size
        if (b.size > 4 && u16(0) != 0xFF4F) {
            // JP2: find the codestream box.
            var foundJp2c = false
            while (p + 8 <= b.size) {
                val remaining = (b.size - p).toLong()
                var len = u32Long(p)
                val type = u32(p + 4)
                var header = 8
                if (len == 1L) {
                    if (p + 16 > b.size) return null
                    len = (u32Long(p + 8) shl 32) or u32Long(p + 12)
                    header = 16
                } else if (len == 0L) {
                    len = remaining
                }
                if (len < header) return null
                if (type == 0x6A703263) {
                    end = p + minOf(len, remaining).toInt()
                    p += header
                    foundJp2c = true
                    break
                }
                if (len > remaining) return null
                p += len.toInt()
            }
            if (!foundJp2c) return null
        }
        if (p + 2 + 40 > end || u16(p) != 0xFF4F || u16(p + 2) != 0xFF51) return null
        val xsiz = u32Long(p + 8)
        val ysiz = u32Long(p + 12)
        val xo = u32Long(p + 16)
        val yo = u32Long(p + 20)
        val w = xsiz - xo
        val h = ysiz - yo
        if (w !in 1L..Int.MAX_VALUE.toLong() || h !in 1L..Int.MAX_VALUE.toLong()) return null

        var codLevels: Int? = null
        val lsiz = u16(p + 4)
        if (lsiz >= 38 && p + 4 + lsiz <= end) {
            var q = p + 4 + lsiz
            while (q + 2 <= end) {
                val marker = u16(q)
                q += 2
                if (marker == 0xFF90 || marker == 0xFFD9 || marker == 0xFF93) break
                if (marker == 0xFF4F || marker == 0xFF92 || marker in 0xFF30..0xFF3F) continue
                if ((marker and 0xFF00) != 0xFF00) break
                if (q + 2 > end) break
                val len = u16(q)
                if (len < 2 || q + len > end) break
                if (marker == 0xFF52) {
                    if (len >= 12) {
                        codLevels = b[q + 7].toInt() and 0xFF
                    }
                    break
                }
                q += len
            }
        }
        return HeaderInfo(
            width = w.toInt(),
            height = h.toInt(),
            xsiz = xsiz,
            ysiz = ysiz,
            xosiz = xo,
            yosiz = yo,
            decompositionLevels = codLevels,
        )
    }

    /** How many resolution levels to drop so the larger side is at most [maxDimension]. */
    fun discardLevelsFor(b: ByteArray, maxDimension: Int): Int {
        val (w, h) = size(b) ?: return 0
        val target = max(1, maxDimension)
        var d = 0
        var m = max(w, h)
        while (m > target) {
            m = (m + 1) / 2
            d++
        }
        return d
    }

    /**
     * Reads the main-header COD decomposition level count (`SPcod.levels`) without decoding tile
     * packets, or returns `null` if the codestream header is invalid or lacks a main-header COD.
     */
    fun decompositionLevels(b: ByteArray): Int? = parseHeader(b)?.decompositionLevels

    /**
     * Computes the effective `(width, height)` produced after COD-clamped J2K decoding and
     * iterative 2×2 post-cap downsampling to [targetMaxDimension].
     */
    internal fun effectiveDimensionsFor(b: ByteArray, targetMaxDimension: Int): Pair<Int, Int>? {
        val info = parseHeader(b) ?: return null
        val target = max(1, targetMaxDimension)
        var rawDiscard = 0
        var m = max(info.width, info.height)
        while (m > target) {
            m = (m + 1) / 2
            rawDiscard++
        }
        val clampedDiscard = info.decompositionLevels?.let { minOf(rawDiscard, it) } ?: rawDiscard
        var w = (ceilDivPow2Long(info.xsiz, clampedDiscard) - ceilDivPow2Long(info.xosiz, clampedDiscard))
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        var h = (ceilDivPow2Long(info.ysiz, clampedDiscard) - ceilDivPow2Long(info.yosiz, clampedDiscard))
            .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
        while (w > target || h > target) {
            w = max(1, w / 2)
            h = max(1, h / 2)
        }
        return w to h
    }

    fun size(b: ByteArray): Pair<Int, Int>? = parseHeader(b)?.let { it.width to it.height }
}
