package app.linkpoint.viewer.data

import android.graphics.Bitmap
import androidx.core.graphics.get
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Perceptual CIE L*a*b* (D65) color coordinate.
 */
data class CieLabColor(
    val l: Double,
    val a: Double,
    val b: Double,
)

/**
 * Persisted wear-frequency metadata for a saved outfit folder.
 */
data class OutfitWearHistory(
    val wearCount: Int = 0,
    val lastWornAtMs: Long? = null,
) {
    val hasBeenWorn: Boolean get() = wearCount > 0 || (lastWornAtMs != null && lastWornAtMs > 0L)
}

/**
 * Preset wardrobe color filter swatches matching the Outfit Lookbook color bar.
 */
enum class PresetColorSwatch(
    val key: String,
    val argb: Int,
) {
    DEEP_EMERALD("emerald", 0xFF00A572.toInt()),
    CRIMSON("crimson", 0xFF93000A.toInt()),
    COBALT("cobalt", 0xFF4EA8DE.toInt()),
    CHARCOAL("charcoal", 0xFF333538.toInt()),
    IVORY("ivory", 0xFFE2E2E6.toInt()),
    GOLD("gold", 0xFFFFB95F.toInt()),
}

/**
 * Dominant sRGB swatch extraction, CIE-Lab perceptual color distance, and compact hex codec for
 * Outfit Lookbook thumbnails. Designed to run safely off the main thread on background dispatchers.
 */
object OutfitColorPalette {
    const val MAX_SWATCHES = 5
    const val DEFAULT_MIN_CHANNEL_DISTANCE = 28
    const val DEFAULT_MAX_DELTA_E = 55.0
    private const val SAMPLE_GRID_DIM = 16
    private const val ALPHA_OPAQUE_MASK = 0xFF000000.toInt()
    private const val RGB_MASK = 0x00FFFFFF

    /** Normalizes any ARGB int to opaque `0xFFRRGGBB`. */
    fun toOpaqueArgb(argb: Int): Int = ALPHA_OPAQUE_MASK or (argb and RGB_MASK)

    /** Normalizes, deduplicates, and caps a dominant swatch list to [MAX_SWATCHES] opaque ARGB ints. */
    fun normalizeSwatches(
        colors: List<Int>,
        maxSwatches: Int = MAX_SWATCHES,
    ): List<Int> {
        if (colors.isEmpty() || maxSwatches <= 0) return emptyList()
        val out = ArrayList<Int>(minOf(colors.size, maxSwatches))
        val seen = HashSet<Int>()
        for (raw in colors) {
            if (out.size >= maxSwatches) break
            val opaque = toOpaqueArgb(raw)
            if (seen.add(opaque)) {
                out += opaque
            }
        }
        return out
    }

    /**
     * Samples a bounded 16x16 grid across the central 70% of [bitmap] and extracts up to
     * [maxSwatches] distinct dominant opaque ARGB colors without allocating a full-frame pixel copy.
     */
    fun extractDominantSwatches(
        bitmap: Bitmap,
        maxSwatches: Int = MAX_SWATCHES,
        minChannelDistance: Int = DEFAULT_MIN_CHANNEL_DISTANCE,
    ): List<Int> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0 || maxSwatches <= 0) {
            return emptyList()
        }
        val width = bitmap.width
        val height = bitmap.height
        val startX = (width * 0.15f).roundToInt().coerceIn(0, width - 1)
        val endX = (width * 0.85f).roundToInt().coerceIn(startX, width - 1)
        val startY = (height * 0.15f).roundToInt().coerceIn(0, height - 1)
        val endY = (height * 0.85f).roundToInt().coerceIn(startY, height - 1)

        val samples = IntArray(SAMPLE_GRID_DIM * SAMPLE_GRID_DIM)
        var idx = 0
        for (gy in 0 until SAMPLE_GRID_DIM) {
            val py = if (endY == startY) {
                startY
            } else {
                startY + ((endY - startY) * gy) / (SAMPLE_GRID_DIM - 1)
            }
            for (gx in 0 until SAMPLE_GRID_DIM) {
                val px = if (endX == startX) {
                    startX
                } else {
                    startX + ((endX - startX) * gx) / (SAMPLE_GRID_DIM - 1)
                }
                samples[idx++] = bitmap[px.coerceIn(0, width - 1), py.coerceIn(0, height - 1)]
            }
        }
        return extractDominantSwatchesFromArgb(
            argbSamples = samples,
            maxSwatches = maxSwatches,
            minChannelDistance = minChannelDistance,
        )
    }

    /**
     * Extracts up to [maxSwatches] distinct dominant opaque ARGB colors from packed [argbSamples]
     * using deterministic 4-bit-per-channel color bucketing and channel-separation filtering.
     */
    fun extractDominantSwatchesFromArgb(
        argbSamples: IntArray,
        maxSwatches: Int = MAX_SWATCHES,
        minChannelDistance: Int = DEFAULT_MIN_CHANNEL_DISTANCE,
    ): List<Int> {
        if (argbSamples.isEmpty() || maxSwatches <= 0) return emptyList()
        class Bucket(var count: Int = 0, var sumR: Long = 0, var sumG: Long = 0, var sumB: Long = 0)
        val buckets = HashMap<Int, Bucket>(64)
        for (argb in argbSamples) {
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            val key = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.count++
            bucket.sumR += r
            bucket.sumG += g
            bucket.sumB += b
        }
        val ranked = buckets.values
            .sortedWith(
                compareByDescending<Bucket> { it.count }
                    .thenByDescending { it.sumR + it.sumG + it.sumB },
            )
            .map { bucket ->
                val r = (bucket.sumR / bucket.count).toInt().coerceIn(0, 255)
                val g = (bucket.sumG / bucket.count).toInt().coerceIn(0, 255)
                val b = (bucket.sumB / bucket.count).toInt().coerceIn(0, 255)
                ALPHA_OPAQUE_MASK or (r shl 16) or (g shl 8) or b
            }

        val selected = ArrayList<Int>(minOf(maxSwatches, ranked.size))
        for (candidate in ranked) {
            if (selected.size >= maxSwatches) break
            val cr = (candidate ushr 16) and 0xFF
            val cg = (candidate ushr 8) and 0xFF
            val cb = candidate and 0xFF
            val tooClose = selected.any { existing ->
                val er = (existing ushr 16) and 0xFF
                val eg = (existing ushr 8) and 0xFF
                val eb = existing and 0xFF
                maxOf(abs(er - cr), abs(eg - cg), abs(eb - cb)) < minChannelDistance
            }
            if (!tooClose) {
                selected += candidate
            }
        }
        if (selected.isEmpty() && ranked.isNotEmpty()) {
            selected += ranked.first()
        }
        return selected
    }

    /** Converts packed sRGB [argb] into CIE L*a*b* (D65 reference white). */
    fun srgbToCieLab(argb: Int): CieLabColor {
        val r = srgbChannelToLinear(((argb ushr 16) and 0xFF) / 255.0)
        val g = srgbChannelToLinear(((argb ushr 8) and 0xFF) / 255.0)
        val b = srgbChannelToLinear((argb and 0xFF) / 255.0)

        // sRGB -> CIE XYZ (D65)
        val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
        val y = (0.2126729 * r + 0.7151522 * g + 0.0721750 * b) / 1.00000
        val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883

        val fx = labTransfer(x)
        val fy = labTransfer(y)
        val fz = labTransfer(z)

        return CieLabColor(
            l = 116.0 * fy - 16.0,
            a = 500.0 * (fx - fy),
            b = 200.0 * (fy - fz),
        )
    }

    /** Computes perceptual CIE76 Delta-E distance between two sRGB colors. */
    fun cieLabDistance(argbA: Int, argbB: Int): Double {
        if (toOpaqueArgb(argbA) == toOpaqueArgb(argbB)) return 0.0
        val labA = srgbToCieLab(argbA)
        val labB = srgbToCieLab(argbB)
        val dl = labA.l - labB.l
        val da = labA.a - labB.a
        val db = labA.b - labB.b
        return sqrt(dl * dl + da * da + db * db)
    }

    /**
     * Returns the minimum perceptual CIE-Lab Delta-E distance between [targetArgb] and any swatch
     * in [palette], or `null` when [palette] is empty.
     */
    fun minCieLabDistance(targetArgb: Int, palette: List<Int>): Double? {
        if (palette.isEmpty()) return null
        val targetLab = srgbToCieLab(targetArgb)
        var best = Double.POSITIVE_INFINITY
        for (swatch in palette) {
            val lab = srgbToCieLab(swatch)
            val dl = targetLab.l - lab.l
            val da = targetLab.a - lab.a
            val db = targetLab.b - lab.b
            val dist = sqrt(dl * dl + da * da + db * db)
            if (dist < best) {
                best = dist
            }
        }
        return if (best.isFinite()) best else null
    }

    /** Converts a CIE-Lab Delta-E distance into a user-friendly `0..100` match percentage. */
    fun matchPercentageForDistance(deltaE: Double): Int {
        if (!deltaE.isFinite()) return 0
        val normalized = (1.0 - (deltaE.coerceAtLeast(0.0) / 100.0)).coerceIn(0.0, 1.0)
        return (normalized * 100.0).roundToInt().coerceIn(0, 100)
    }

    /** Formats a normalized swatch list as comma-separated uppercase 6-digit hex codes (`RRGGBB`). */
    fun encodeHexList(colors: List<Int>): String = normalizeSwatches(colors)
        .joinToString(",") { argb ->
            String.format(Locale.ROOT, "%06X", argb and RGB_MASK)
        }

    /** Parses comma-separated 6-digit hex codes into opaque ARGB ints (capped to [MAX_SWATCHES]). */
    fun decodeHexList(raw: String?): List<Int> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = ArrayList<Int>(MAX_SWATCHES)
        for (token in raw.split(',')) {
            val clean = token.trim().removePrefix("#")
            if (clean.length != 6) continue
            val rgb = clean.toIntOrNull(16) ?: continue
            parsed += (ALPHA_OPAQUE_MASK or (rgb and RGB_MASK))
            if (parsed.size >= MAX_SWATCHES) break
        }
        return normalizeSwatches(parsed)
    }

    private fun srgbChannelToLinear(c: Double): Double = if (c <= 0.04045) {
        c / 12.92
    } else {
        ((c + 0.055) / 1.055).pow(2.4)
    }

    private fun labTransfer(t: Double): Double = if (t > 0.008856) {
        cbrt(t)
    } else {
        (7.787 * t) + (16.0 / 116.0)
    }
}
