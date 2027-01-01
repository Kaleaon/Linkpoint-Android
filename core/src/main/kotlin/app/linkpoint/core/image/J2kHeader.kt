package app.linkpoint.core.image

import kotlin.math.max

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

    /** Basic image metadata parsed from a JPEG 2000 SIZ marker without decoding pixel buffers. */
    data class Metadata(
        val width: Int,
        val height: Int,
        val components: Int,
    )

    private data class HeaderInfo(
        val width: Int,
        val height: Int,
        val components: Int,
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
        val lsiz = u16(p + 4)
        val csiz = u16(p + 40)
        if (csiz == 0 || lsiz < 38 + csiz * 3 || p + 4 + lsiz > end) return null
        val xsiz = u32Long(p + 8)
        val ysiz = u32Long(p + 12)
        val xo = u32Long(p + 16)
        val yo = u32Long(p + 20)
        val w = xsiz - xo
        val h = ysiz - yo
        if (w !in 1L..Int.MAX_VALUE.toLong() || h !in 1L..Int.MAX_VALUE.toLong()) return null

        var codLevels: Int? = null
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
        return HeaderInfo(
            width = w.toInt(),
            height = h.toInt(),
            components = csiz,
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

    /**
     * Estimated byte budget for decoding a JPEG 2000 codestream at [discardLevels].
     *
     * @property discardLevels Effective wavelet discard levels clamped to COD decomposition levels.
     * @property estimatedBytes Estimated prefix byte count required to decode at [discardLevels].
     * @property isFullResolution True when [discardLevels] is 0 (full codestream needed).
     */
    data class DiscardByteBudget(
        val discardLevels: Int,
        val estimatedBytes: Int,
        val isFullResolution: Boolean,
    )

    /** Official Second Life J2C header/first-packet overhead heuristic in bytes. */
    const val FIRST_PACKET_SIZE_BYTES: Int = 600

    /** Minimum prefix range size so headers and low-resolution packets fit cleanly in one RTT. */
    const val MIN_DISCARD_PREFIX_BYTES: Int = 4096

    /** Default JPEG 2000 compression ratio heuristic (`1 / 8` = 0.125) matching Second Life's `LLImageJ2C::calcDataSize`. */
    const val DEFAULT_J2C_COMPRESSION_RATE: Float = 0.125f

    /** Heuristic threshold (32 MB) past which continuation Range requests switch to open-ended `bytes=<start>-`. */
    const val OPEN_ENDED_RANGE_THRESHOLD_BYTES: Int = 32 * 1024 * 1024

    /**
     * Estimates the JPEG 2000 prefix byte size needed to decode an image of `(width, height, components)`
     * at [discardLevels], matching the Second Life viewer's `LLImageJ2C::calcDataSize` sizing heuristic.
     */
    fun estimateDataSizeBytes(
        width: Int,
        height: Int,
        components: Int,
        discardLevels: Int = 0,
        compressionRate: Float = DEFAULT_J2C_COMPRESSION_RATE,
    ): Int {
        val safeW = width.coerceAtLeast(1).toLong()
        val safeH = height.coerceAtLeast(1).toLong()
        val safeComps = components.coerceIn(1, 4).toLong()
        val safeDiscard = discardLevels.coerceIn(0, 30)
        val safeRate = if (compressionRate.isFinite() && compressionRate > 0f) {
            compressionRate.toDouble()
        } else {
            DEFAULT_J2C_COMPRESSION_RATE.toDouble()
        }
        val scaledW = ceilDivPow2Long(safeW, safeDiscard).coerceAtLeast(1L)
        val scaledH = ceilDivPow2Long(safeH, safeDiscard).coerceAtLeast(1L)
        val rawPixelsBytes = scaledW.toDouble() * scaledH.toDouble() * safeComps.toDouble()
        val estimated = kotlin.math.ceil(rawPixelsBytes * safeRate).toLong() + FIRST_PACKET_SIZE_BYTES.toLong()
        return estimated.coerceIn(MIN_DISCARD_PREFIX_BYTES.toLong(), OPEN_ENDED_RANGE_THRESHOLD_BYTES.toLong()).toInt()
    }

    /**
     * Computes the discard-level byte budget for [targetMaxDimension] using SIZ and COD metadata
     * parsed from [b], or returns `null` if [b] does not contain a valid JPEG 2000 header.
     */
    fun discardByteBudget(
        b: ByteArray,
        targetMaxDimension: Int,
        compressionRate: Float = DEFAULT_J2C_COMPRESSION_RATE,
    ): DiscardByteBudget? {
        val info = parseHeader(b) ?: return null
        val target = max(1, targetMaxDimension)
        var rawDiscard = 0
        var m = max(info.width, info.height)
        while (m > target) {
            m = (m + 1) / 2
            rawDiscard++
        }
        val clampedDiscard = info.decompositionLevels?.let { minOf(rawDiscard, it) } ?: rawDiscard
        val bytes = estimateDataSizeBytes(
            width = info.width,
            height = info.height,
            components = info.components,
            discardLevels = clampedDiscard,
            compressionRate = compressionRate,
        )
        return DiscardByteBudget(
            discardLevels = clampedDiscard,
            estimatedBytes = bytes,
            isFullResolution = clampedDiscard == 0,
        )
    }

    /**
     * Computes the initial Range prefix byte budget for a cold fetch before SIZ/COD metadata is known.
     * Returns `null` when a full-resolution download is requested (not a preview mip and not distance-capped).
     */
    fun initialPrefixByteBudget(
        targetMaxDimension: Int,
        maxDimension: Int,
        isPreviewMip: Boolean,
        compressionRate: Float = DEFAULT_J2C_COMPRESSION_RATE,
    ): Int? {
        val safeMax = maxDimension.coerceAtLeast(1)
        val safeTarget = targetMaxDimension.coerceIn(1, safeMax)
        if (!isPreviewMip && safeTarget >= safeMax) return null
        return estimateDataSizeBytes(
            width = safeTarget,
            height = safeTarget,
            components = 4,
            discardLevels = 0,
            compressionRate = compressionRate,
        )
    }

    /**
     * Parses `(width, height, components)` from the JPEG 2000 SIZ marker of a raw codestream or
     * JP2 container without decoding tile packets or allocating pixel buffers. Returns `null` for
     * malformed or truncated headers.
     */
    fun probe(b: ByteArray): Metadata? = parseHeader(b)?.let {
        Metadata(
            width = it.width,
            height = it.height,
            components = it.components,
        )
    }

    fun size(b: ByteArray): Pair<Int, Int>? = parseHeader(b)?.let { it.width to it.height }
}
