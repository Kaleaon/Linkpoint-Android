package app.linkpoint.core.image

import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Configuration for [J2kEncoder].
 *
 * Second Life limits uploaded textures to 1024×1024 pixels and expects power-of-two dimensions.
 */
data class J2kEncodeOptions(
    val maxDimension: Int = J2kEncoder.SL_MAX_TEXTURE_DIMENSION,
    val resizeToPowerOfTwo: Boolean = true,
) {
    init {
        require(maxDimension in 4..J2kEncoder.SL_MAX_TEXTURE_DIMENSION) {
            "maxDimension ($maxDimension) must be between 4 and ${J2kEncoder.SL_MAX_TEXTURE_DIMENSION}"
        }
    }
}

/** Result of encoding an image to a JPEG 2000 (`.j2c`) codestream. */
data class J2kEncodeResult(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val components: Int,
    val resized: Boolean,
    val hasAlpha: Boolean,
)

/**
 * Clean-room pure-Kotlin ISO 15444-1 JPEG 2000 (`.j2c`) codestream encoder using the reversible
 * 5/3 wavelet transform, reversible component transform (RCT) on RGB, lossless alpha preservation,
 * Annex D bit-plane coding, and Annex C MQ arithmetic coding.
 *
 * Outputs raw `.j2c` codestreams accepted by Second Life / OpenSimulator and round-trip decodable
 * by [J2kDecoder].
 */
object J2kEncoder {

    const val SL_MAX_TEXTURE_DIMENSION = 1024
    private const val MIN_POT_DIMENSION = 4
    private const val CODEBLOCK_EXP = 4 // 2^(4+2) = 64x64 code-blocks
    private const val CODEBLOCK_SIZE = 64
    private const val GUARD_BITS = 2

    /**
     * Encode interleaved 8-bit [pixels] (`1 = grey`, `2 = grey+alpha`, `3 = RGB`, `4 = RGBA`,
     * top row first) into a raw ISO 15444-1 `.j2c` codestream.
     */
    fun encode(
        width: Int,
        height: Int,
        components: Int,
        pixels: ByteArray,
        options: J2kEncodeOptions = J2kEncodeOptions(),
    ): J2kEncodeResult {
        require(width > 0 && height > 0) { "Image dimensions must be positive (${width}x$height)" }
        require(components in 1..4) { "Unsupported component count: $components (expected 1..4)" }
        require(pixels.size >= width * height * components) {
            "Pixel buffer too small: ${pixels.size} < ${width * height * components}"
        }

        val maxDim = options.maxDimension.coerceAtMost(SL_MAX_TEXTURE_DIMENSION)
        val (targetW, targetH) = computeTargetDimensions(width, height, maxDim, options.resizeToPowerOfTwo)
        val resized = targetW != width || targetH != height
        val src = if (resized) {
            resizeBilinear(pixels, width, height, targetW, targetH, components)
        } else {
            pixels
        }

        val hasAlpha = (components == 2 || components == 4) && hasNonOpaqueAlpha(src, targetW * targetH, components)
        val encodedBytes = encodeCodestream(targetW, targetH, components, src)
        return J2kEncodeResult(
            bytes = encodedBytes,
            width = targetW,
            height = targetH,
            components = components,
            resized = resized,
            hasAlpha = hasAlpha,
        )
    }

    /** Compute power-of-two (or clamped) target dimensions within Second Life's 1024 px limit. */
    fun computeTargetDimensions(
        width: Int,
        height: Int,
        maxDimension: Int = SL_MAX_TEXTURE_DIMENSION,
        resizeToPowerOfTwo: Boolean = true,
    ): Pair<Int, Int> {
        val clampedMax = maxDimension.coerceIn(MIN_POT_DIMENSION, SL_MAX_TEXTURE_DIMENSION)
        if (!resizeToPowerOfTwo) {
            var w = width.coerceAtLeast(1)
            var h = height.coerceAtLeast(1)
            if (w > clampedMax || h > clampedMax) {
                val scale = clampedMax.toDouble() / max(w, h).toDouble()
                w = (w * scale).toInt().coerceIn(1, clampedMax)
                h = (h * scale).toInt().coerceIn(1, clampedMax)
            }
            return w to h
        }
        return nearestPowerOfTwo(width, clampedMax) to nearestPowerOfTwo(height, clampedMax)
    }

    private fun nearestPowerOfTwo(v: Int, maxDim: Int): Int {
        val clamped = v.coerceIn(MIN_POT_DIMENSION, maxDim)
        var lo = MIN_POT_DIMENSION
        while ((lo shl 1) <= clamped && (lo shl 1) <= maxDim) {
            lo = lo shl 1
        }
        val hi = (lo shl 1).coerceAtMost(maxDim)
        return if (hi == lo || clamped - lo <= hi - clamped) lo else hi
    }

    private fun hasNonOpaqueAlpha(pixels: ByteArray, pixelCount: Int, components: Int): Boolean {
        val alphaIdx = components - 1
        for (i in 0 until pixelCount) {
            if ((pixels[i * components + alphaIdx].toInt() and 0xFF) < 255) return true
        }
        return false
    }

    private fun resizeBilinear(
        src: ByteArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int,
        components: Int,
    ): ByteArray {
        val dst = ByteArray(dstW * dstH * components)
        val scaleX = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val scaleY = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f
        for (y in 0 until dstH) {
            val fy = y * scaleY
            val y0 = fy.toInt().coerceIn(0, srcH - 1)
            val y1 = (y0 + 1).coerceAtMost(srcH - 1)
            val wy = fy - y0
            val wy0 = 1f - wy
            for (x in 0 until dstW) {
                val fx = x * scaleX
                val x0 = fx.toInt().coerceIn(0, srcW - 1)
                val x1 = (x0 + 1).coerceAtMost(srcW - 1)
                val wx = fx - x0
                val wx0 = 1f - wx

                val i00 = (y0 * srcW + x0) * components
                val i10 = (y0 * srcW + x1) * components
                val i01 = (y1 * srcW + x0) * components
                val i11 = (y1 * srcW + x1) * components
                val outOff = (y * dstW + x) * components

                for (c in 0 until components) {
                    val v00 = src[i00 + c].toInt() and 0xFF
                    val v10 = src[i10 + c].toInt() and 0xFF
                    val v01 = src[i01 + c].toInt() and 0xFF
                    val v11 = src[i11 + c].toInt() and 0xFF
                    val top = v00 * wx0 + v10 * wx
                    val bot = v01 * wx0 + v11 * wx
                    dst[outOff + c] = (top * wy0 + bot * wy + 0.5f).toInt().coerceIn(0, 255).toByte()
                }
            }
        }
        return dst
    }

    // ---- Core ISO 15444-1 codestream generation -------------------------------------------------

    private class SubbandData(
        val orient: Int, // 0=LL, 1=HL, 2=LH, 3=HH
        val w: Int,
        val h: Int,
        val coeffs: IntArray,
    )

    private fun encodeCodestream(w: Int, h: Int, csiz: Int, pixels: ByteArray): ByteArray {
        val minDim = min(w, h)
        var levels = 0
        var d = minDim
        while (levels < 5 && d >= 2) {
            levels++
            d = (d + 1) shr 1
        }
        val mct = if (csiz >= 3) 1 else 0
        val n = w * h

        // Level-shift unsigned 8-bit samples to signed [-128, 127].
        val planes = Array(csiz) { IntArray(n) }
        for (i in 0 until n) {
            val base = i * csiz
            for (c in 0 until csiz) {
                planes[c][i] = (pixels[base + c].toInt() and 0xFF) - 128
            }
        }

        // Forward Reversible Component Transform (RCT) on RGB; alpha (component 3) is untouched.
        if (mct == 1) {
            val p0 = planes[0]
            val p1 = planes[1]
            val p2 = planes[2]
            for (i in 0 until n) {
                val r = p0[i]
                val g = p1[i]
                val b = p2[i]
                val y = (r + 2 * g + b) shr 2
                val cb = b - g
                val cr = r - g
                p0[i] = y
                p1[i] = cb
                p2[i] = cr
            }
        }

        // Forward 5/3 reversible DWT per component, collecting subbands by resolution level.
        val compResBands = Array(csiz) { c ->
            forwardDwt53AllLevels(planes[c], w, h, levels)
        }

        // Determine per-subband epsilon so mb = GUARD_BITS + epsilon - 1 fits every coefficient.
        val numSubbands = 1 + 3 * levels
        val epsilons = IntArray(numSubbands)
        for (s in 0 until numSubbands) {
            val resIdx = if (s == 0) 0 else 1 + (s - 1) / 3
            val bandIdx = if (s == 0) 0 else (s - 1) % 3
            val orient = if (s == 0) 0 else bandIdx + 1
            val gain = when (orient) {
                0 -> 0
                3 -> 2
                else -> 1
            }
            var maxAbs = 0
            for (c in 0 until csiz) {
                val sb = compResBands[c][resIdx][bandIdx]
                for (v in sb.coeffs) {
                    val a = abs(v)
                    if (a > maxAbs) maxAbs = a
                }
            }
            val requiredBits = if (maxAbs == 0) 1 else (32 - Integer.numberOfLeadingZeros(maxAbs))
            val minEps = 8 + gain
            val neededEps = max(minEps, requiredBits - GUARD_BITS + 1)
            epsilons[s] = neededEps.coerceAtMost(31)
        }

        // Build tile packets in LRCP order: layer 0 -> resolution 0..levels -> component 0..csiz-1.
        val tileBody = ByteArrayOutputStream()
        for (r in 0..levels) {
            for (c in 0 until csiz) {
                val bands = compResBands[c][r]
                writePacket(tileBody, bands, r, epsilons)
            }
        }
        val tileData = tileBody.toByteArray()

        // Assemble full codestream: SOC, SIZ, COD, QCD, SOT, SOD, tileData, EOC.
        val out = ByteArrayOutputStream(tileData.size + 128)
        writeU16(out, 0xFF4F) // SOC

        // SIZ
        writeU16(out, 0xFF51)
        writeU16(out, 38 + 3 * csiz)
        writeU16(out, 0) // Rsiz
        writeU32(out, w) // Xsiz
        writeU32(out, h) // Ysiz
        writeU32(out, 0) // XOsiz
        writeU32(out, 0) // YOsiz
        writeU32(out, w) // XTsiz
        writeU32(out, h) // YTsiz
        writeU32(out, 0) // XTOsiz
        writeU32(out, 0) // YTOsiz
        writeU16(out, csiz)
        for (c in 0 until csiz) {
            out.write(7) // Ssiz: 8-bit unsigned
            out.write(1) // XRsiz
            out.write(1) // YRsiz
        }

        // COD
        writeU16(out, 0xFF52)
        writeU16(out, 12)
        out.write(0) // Scod: default precincts, no SOP/EPH
        out.write(0) // Progression: LRCP
        writeU16(out, 1) // Number of layers: 1
        out.write(mct) // Multiple component transform
        out.write(levels) // Number of decomposition levels
        out.write(CODEBLOCK_EXP) // xcb = 4 (64)
        out.write(CODEBLOCK_EXP) // ycb = 4 (64)
        out.write(0) // Code-block style: standard MQ
        out.write(1) // Transformation: 5-3 reversible

        // QCD (no quantization, reversible)
        writeU16(out, 0xFF5C)
        writeU16(out, 3 + numSubbands)
        out.write((GUARD_BITS shl 5) or 0) // Sqcd
        for (s in 0 until numSubbands) {
            out.write((epsilons[s] and 0x1F) shl 3)
        }

        // SOT
        writeU16(out, 0xFF90)
        writeU16(out, 10)
        writeU16(out, 0) // Isot (tile 0)
        writeU32(out, 12 + 2 + tileData.size) // Psot
        out.write(0) // TPsot
        out.write(1) // TNsot

        // SOD + tile data
        writeU16(out, 0xFF93)
        out.write(tileData)

        // EOC
        writeU16(out, 0xFFD9)
        return out.toByteArray()
    }

    /**
     * Forward 5/3 reversible 2D DWT across [levels] decompositions.
     * Returns an array of length `levels + 1`, where index 0 contains `[LL]` and index `r` (1..levels)
     * contains `[HL, LH, HH]` for resolution level `r`.
     */
    private fun forwardDwt53AllLevels(
        plane: IntArray,
        width: Int,
        height: Int,
        levels: Int,
    ): Array<List<SubbandData>> {
        val result = Array<List<SubbandData>>(levels + 1) { emptyList() }
        var cur = plane.copyOf()
        var curW = width
        var curH = height

        for (r in levels downTo 1) {
            val llW = (curW + 1) shr 1
            val hlW = curW shr 1
            val llH = (curH + 1) shr 1
            val lhH = curH shr 1

            // Vertical 1D forward 5/3 on every column first (exact inverse of J2kDecoder.synthesise
            // which applies horizontal inverse 5/3 before vertical inverse 5/3; integer lifting
            // rounding is non-linear so the 2D order must be reversed between analysis and synthesis).
            val colBuf = IntArray(curH + 4)
            for (x in 0 until curW) {
                for (y in 0 until curH) colBuf[2 + y] = cur[y * curW + x]
                forward53OneDim(colBuf, 2, curH)
                for (y in 0 until llH) cur[y * curW + x] = colBuf[2 + y * 2]
                for (y in 0 until lhH) cur[(llH + y) * curW + x] = colBuf[2 + y * 2 + 1]
            }

            // Horizontal 1D forward 5/3 on every row
            val rowBuf = IntArray(curW + 4)
            for (y in 0 until curH) {
                System.arraycopy(cur, y * curW, rowBuf, 2, curW)
                forward53OneDim(rowBuf, 2, curW)
                // De-interleave even -> left, odd -> right
                val rowOff = y * curW
                for (x in 0 until llW) cur[rowOff + x] = rowBuf[2 + x * 2]
                for (x in 0 until hlW) cur[rowOff + llW + x] = rowBuf[2 + x * 2 + 1]
            }

            // Extract subbands HL, LH, HH and keep LL for next decomposition
            val ll = IntArray(llW * llH)
            val hl = IntArray(hlW * llH)
            val lh = IntArray(llW * lhH)
            val hh = IntArray(hlW * lhH)

            for (y in 0 until llH) {
                val srcRow = y * curW
                System.arraycopy(cur, srcRow, ll, y * llW, llW)
                if (hlW > 0) System.arraycopy(cur, srcRow + llW, hl, y * hlW, hlW)
            }
            for (y in 0 until lhH) {
                val srcRow = (llH + y) * curW
                System.arraycopy(cur, srcRow, lh, y * llW, llW)
                if (hlW > 0) System.arraycopy(cur, srcRow + llW, hh, y * hlW, hlW)
            }

            result[r] = listOf(
                SubbandData(1, hlW, llH, hl),
                SubbandData(2, llW, lhH, lh),
                SubbandData(3, hlW, lhH, hh),
            )
            cur = ll
            curW = llW
            curH = lhH.let { llH }
        }
        result[0] = listOf(SubbandData(0, curW, curH, cur))
        return result
    }

    /** Exact forward inverse of `J2kDecoder.filter1d` reversible 5/3 (with global origin `i0 = 0`). */
    private fun forward53OneDim(x: IntArray, off: Int, n: Int) {
        if (n <= 1) return
        fun mirror(i: Int): Int {
            val period = 2 * (n - 1)
            var m = Math.floorMod(i, period)
            if (m >= n) m = period - m
            return m
        }
        // Symmetric extension for predict step
        x[off - 1] = x[off + mirror(-1)]
        x[off - 2] = x[off + mirror(-2)]
        x[off + n] = x[off + mirror(n)]
        x[off + n + 1] = x[off + mirror(n + 1)]

        // Predict odd indices: d[k] = x[2k+1] - floor((x[2k] + x[2k+2]) / 2)
        var i = 1
        while (i < n) {
            x[off + i] -= (x[off + i - 1] + x[off + i + 1]) shr 1
            i += 2
        }

        // Re-extend odd boundary samples after predict before update
        x[off - 1] = x[off + mirror(-1)]
        x[off + n] = x[off + mirror(n)]

        // Update even indices: s[k] = x[2k] + floor((d[k-1] + d[k] + 2) / 4)
        i = 0
        while (i < n) {
            x[off + i] += (x[off + i - 1] + x[off + i + 1] + 2) shr 2
            i += 2
        }
    }

    // ---- Packet header & body writing -----------------------------------------------------------

    private class EncodedBlock(
        val included: Boolean,
        val zeroBitPlanes: Int,
        val numPasses: Int,
        val data: ByteArray,
    )

    private fun writePacket(
        out: ByteArrayOutputStream,
        bands: List<SubbandData>,
        resLevel: Int,
        epsilons: IntArray,
    ) {
        val bandBlocks = ArrayList<Triple<Int, Int, List<EncodedBlock>>>(bands.size)
        var anyIncluded = false

        for ((bIdx, band) in bands.withIndex()) {
            val subbandIndex = if (resLevel == 0) 0 else 1 + (resLevel - 1) * 3 + bIdx
            val mb = GUARD_BITS + epsilons[subbandIndex] - 1
            val ncx = if (band.w == 0) 0 else (band.w + CODEBLOCK_SIZE - 1) / CODEBLOCK_SIZE
            val ncy = if (band.h == 0) 0 else (band.h + CODEBLOCK_SIZE - 1) / CODEBLOCK_SIZE
            val blocks = ArrayList<EncodedBlock>(ncx * ncy)
            for (cy in 0 until ncy) {
                val y0 = cy * CODEBLOCK_SIZE
                val bh = min(CODEBLOCK_SIZE, band.h - y0)
                for (cx in 0 until ncx) {
                    val x0 = cx * CODEBLOCK_SIZE
                    val bw = min(CODEBLOCK_SIZE, band.w - x0)
                    val eb = encodeCodeBlock(band, x0, y0, bw, bh, mb)
                    if (eb.included) anyIncluded = true
                    blocks += eb
                }
            }
            bandBlocks += Triple(ncx, ncy, blocks)
        }

        val bw = PacketBitWriter()
        if (!anyIncluded) {
            bw.bit(0)
            bw.flushTo(out)
            return
        }

        bw.bit(1) // non-empty packet
        val bodies = ArrayList<ByteArray>()

        for ((ncx, ncy, blocks) in bandBlocks) {
            if (ncx == 0 || ncy == 0) continue
            val incTree = TagTreeEncoder(ncx, ncy)
            val zbpTree = TagTreeEncoder(ncx, ncy)
            for (n in blocks.indices) {
                val cx = n % ncx
                val cy = n / ncx
                val eb = blocks[n]
                incTree.setValue(cx, cy, if (eb.included) 0 else 1)
                if (eb.included) {
                    zbpTree.setValue(cx, cy, eb.zeroBitPlanes)
                }
            }
            for (n in blocks.indices) {
                val cx = n % ncx
                val cy = n / ncx
                val eb = blocks[n]
                incTree.encode(cx, cy, threshold = 1, bw)
                if (!eb.included) continue
                zbpTree.encode(cx, cy, threshold = eb.zeroBitPlanes + 1, bw)
                writeNumPasses(bw, eb.numPasses)
                val len = eb.data.size
                val floorLog2Passes = 31 - Integer.numberOfLeadingZeros(eb.numPasses)
                var lblock = 3
                while (len >= (1 shl (lblock + floorLog2Passes))) {
                    lblock++
                }
                val lblockInc = lblock - 3
                repeat(lblockInc) { bw.bit(1) }
                bw.bit(0)
                bw.bits(len, lblock + floorLog2Passes)
                bodies += eb.data
            }
        }

        bw.flushTo(out)
        for (body in bodies) {
            out.write(body)
        }
    }

    private fun writeNumPasses(bw: PacketBitWriter, passes: Int) {
        when {
            passes == 1 -> bw.bit(0)
            passes == 2 -> {
                bw.bit(1); bw.bit(0)
            }
            passes in 3..5 -> {
                bw.bits(3, 2)
                bw.bits(passes - 3, 2)
            }
            passes in 6..36 -> {
                bw.bits(0xF, 4)
                bw.bits(passes - 6, 5)
            }
            else -> {
                bw.bits(0x1FF, 9)
                bw.bits(passes - 37, 7)
            }
        }
    }

    // ---- Annex D bit-plane encoder --------------------------------------------------------------

    private fun encodeCodeBlock(
        band: SubbandData,
        x0: Int,
        y0: Int,
        bw: Int,
        bh: Int,
        mb: Int,
    ): EncodedBlock {
        val mags = IntArray(bw * bh)
        val signs = BooleanArray(bw * bh)
        var maxMag = 0
        for (y in 0 until bh) {
            val srcOff = (y0 + y) * band.w + x0
            val dstOff = y * bw
            for (x in 0 until bw) {
                val v = band.coeffs[srcOff + x]
                val a = abs(v)
                mags[dstOff + x] = a
                signs[dstOff + x] = v < 0
                if (a > maxMag) maxMag = a
            }
        }
        if (maxMag == 0) {
            return EncodedBlock(included = false, zeroBitPlanes = 0, numPasses = 0, data = ByteArray(0))
        }

        val numBitPlanes = 32 - Integer.numberOfLeadingZeros(maxMag)
        val zbp = (mb - numBitPlanes).coerceAtLeast(0)
        val enc = BlockEncoder(bw, bh, band.orient, mags, signs)
        // First bit-plane (MSB): cleanup pass only; subsequent bit-planes: sigProp, magRef, cleanup.
        val topPlane = numBitPlanes - 1
        enc.cleanup(topPlane)
        for (p in topPlane - 1 downTo 0) {
            enc.significancePropagation(p)
            enc.magnitudeRefinement(p)
            enc.cleanup(p)
        }
        val numPasses = 1 + 3 * topPlane
        val data = enc.finish()
        return EncodedBlock(included = true, zeroBitPlanes = zbp, numPasses = numPasses, data = data)
    }

    private class BlockEncoder(
        private val w: Int,
        private val h: Int,
        private val orient: Int,
        private val mags: IntArray,
        private val signs: BooleanArray,
    ) {
        private val stride = w + 2
        private val st = ByteArray((w + 2) * (h + 2))
        private val ctx = ByteArray(19)
        private val mq = MqEncoder()

        init {
            ctx[0] = (4 shl 1).toByte()
            ctx[17] = (46 shl 1).toByte()
            ctx[18] = (3 shl 1).toByte()
        }

        private fun at(x: Int, y: Int) = (y + 1) * stride + x + 1
        private fun sig(i: Int) = st[i].toInt() and SIG

        private fun zcContext(i: Int): Int {
            val hh = sig(i - 1) + sig(i + 1)
            val vv = sig(i - stride) + sig(i + stride)
            val dd = sig(i - stride - 1) + sig(i - stride + 1) + sig(i + stride - 1) + sig(i + stride + 1)
            var hx = hh
            var vx = vv
            if (orient == 1) {
                hx = vv; vx = hh
            }
            if (orient == 3) {
                val hv = hh + vv
                return when {
                    dd >= 3 -> 8
                    dd == 2 -> if (hv >= 1) 7 else 6
                    dd == 1 -> if (hv >= 2) 5 else if (hv == 1) 4 else 3
                    else -> if (hv >= 2) 2 else hv
                }
            }
            return when {
                hx == 2 -> 8
                hx == 1 -> if (vx >= 1) 7 else if (dd >= 1) 6 else 5
                else -> if (vx == 2) 4 else if (vx == 1) 3 else if (dd >= 2) 2 else dd
            }
        }

        private fun zcContextAny(i: Int): Boolean {
            val any = sig(i - 1) + sig(i + 1) +
                sig(i - stride) + sig(i - stride - 1) + sig(i - stride + 1) +
                sig(i + stride) + sig(i + stride - 1) + sig(i + stride + 1)
            return any != 0
        }

        private fun signContribution(a: Int, aNeg: Boolean, b: Int, bNeg: Boolean): Int {
            val x = (if (a != 0) (if (aNeg) -1 else 1) else 0) + (if (b != 0) (if (bNeg) -1 else 1) else 0)
            return x.coerceIn(-1, 1)
        }

        private fun encodeSign(i: Int, negative: Boolean) {
            val l = st[i - 1].toInt()
            val r = st[i + 1].toInt()
            val n = st[i - stride].toInt()
            val s = st[i + stride].toInt()
            val hc = signContribution(l and SIG, l and NEG != 0, r and SIG, r and NEG != 0)
            val vc = signContribution(n and SIG, n and NEG != 0, s and SIG, s and NEG != 0)
            val (c, xor) = when {
                hc == 1 -> when (vc) { 1 -> 13 to 0; 0 -> 12 to 0; else -> 11 to 0 }
                hc == 0 -> when (vc) { 1 -> 10 to 0; 0 -> 9 to 0; else -> 10 to 1 }
                else -> when (vc) { 1 -> 11 to 1; 0 -> 12 to 1; else -> 13 to 1 }
            }
            val signBit = if (negative) 1 else 0
            mq.encode(ctx, c, signBit xor xor)
        }

        private fun markSignificant(i: Int, negative: Boolean) {
            st[i] = (st[i].toInt() or SIG or (if (negative) NEG else 0)).toByte()
        }

        fun significancePropagation(plane: Int) {
            val mask = 1 shl plane
            for (y0 in 0 until h step 4) for (x in 0 until w) for (y in y0 until min(y0 + 4, h)) {
                val i = at(x, y)
                if (sig(i) != 0) continue
                val zc = zcContext(i)
                if (zc == 0) continue
                val idx = y * w + x
                val bit = if ((mags[idx] and mask) != 0) 1 else 0
                mq.encode(ctx, zc, bit)
                if (bit != 0) {
                    val neg = signs[idx]
                    encodeSign(i, neg)
                    markSignificant(i, neg)
                }
                st[i] = (st[i].toInt() or VISITED).toByte()
            }
        }

        fun magnitudeRefinement(plane: Int) {
            val mask = 1 shl plane
            for (y0 in 0 until h step 4) for (x in 0 until w) for (y in y0 until min(y0 + 4, h)) {
                val i = at(x, y)
                val s = st[i].toInt()
                if ((s and SIG) == 0 || (s and VISITED) != 0) continue
                val context = if ((s and REFINED) != 0) 16 else if (zcContextAny(i)) 15 else 14
                val idx = y * w + x
                val bit = if ((mags[idx] and mask) != 0) 1 else 0
                mq.encode(ctx, context, bit)
                st[i] = (s or REFINED).toByte()
            }
        }

        fun cleanup(plane: Int) {
            val mask = 1 shl plane
            for (y0 in 0 until h step 4) for (x in 0 until w) {
                var y = y0
                val yEnd = min(y0 + 4, h)
                if (y0 + 4 <= h) {
                    var allClear = true
                    for (k in 0 until 4) {
                        val i = at(x, y0 + k)
                        if ((st[i].toInt() and (SIG or VISITED)) != 0 || zcContext(i) != 0) {
                            allClear = false
                            break
                        }
                    }
                    if (allClear) {
                        var firstSig = -1
                        for (k in 0 until 4) {
                            if ((mags[(y0 + k) * w + x] and mask) != 0) {
                                firstSig = k
                                break
                            }
                        }
                        if (firstSig < 0) {
                            mq.encode(ctx, 18, 0)
                            continue
                        }
                        mq.encode(ctx, 18, 1)
                        mq.encode(ctx, 17, (firstSig shr 1) and 1)
                        mq.encode(ctx, 17, firstSig and 1)
                        val yy = y0 + firstSig
                        val i = at(x, yy)
                        val neg = signs[yy * w + x]
                        encodeSign(i, neg)
                        markSignificant(i, neg)
                        y = yy + 1
                    }
                }
                while (y < yEnd) {
                    val i = at(x, y)
                    val s = st[i].toInt()
                    if ((s and (SIG or VISITED)) == 0) {
                        val idx = y * w + x
                        val bit = if ((mags[idx] and mask) != 0) 1 else 0
                        mq.encode(ctx, zcContext(i), bit)
                        if (bit != 0) {
                            val neg = signs[idx]
                            encodeSign(i, neg)
                            markSignificant(i, neg)
                        }
                    }
                    y++
                }
            }
            for (k in st.indices) st[k] = (st[k].toInt() and VISITED.inv()).toByte()
        }

        fun finish(): ByteArray = mq.finish()

        private companion object {
            const val SIG = 1
            const val REFINED = 2
            const val VISITED = 4
            const val NEG = 8
        }
    }

    // ---- Annex C MQ arithmetic encoder ----------------------------------------------------------

    private class MqEncoder {
        private var a = 0x8000
        private var c = 0
        private var ct = 12
        private var buf = ByteArray(256)
        private var bp = 0 // index 0 is the Annex C dummy byte (skipped on output)

        fun encode(contexts: ByteArray, pos: Int, d: Int) {
            var idx = (contexts[pos].toInt() and 0xFF) shr 1
            var mps = contexts[pos].toInt() and 1
            val qe = QE[idx]
            a -= qe
            if (d == mps) {
                if ((a and 0x8000) == 0) {
                    if (a < qe) a = qe else c += qe
                    idx = NMPS[idx]
                    renorm()
                } else {
                    c += qe
                }
            } else {
                if (a < qe) c += qe else a = qe
                if (SWITCH[idx] == 1) mps = mps xor 1
                idx = NLPS[idx]
                renorm()
            }
            contexts[pos] = ((idx shl 1) or mps).toByte()
        }

        private fun ensureCapacity(nextIndex: Int) {
            if (nextIndex >= buf.size) {
                buf = buf.copyOf(buf.size * 2)
            }
        }

        private fun renorm() {
            do {
                a = a shl 1
                c = c shl 1
                ct--
                if (ct == 0) byteOut()
            } while ((a and 0x8000) == 0)
        }

        private fun byteOut() {
            if ((buf[bp].toInt() and 0xFF) == 0xFF) {
                bp++
                ensureCapacity(bp)
                buf[bp] = ((c ushr 20) and 0xFF).toByte()
                c = c and 0xFFFFF
                ct = 7
            } else {
                if ((c and 0x8000000) != 0) {
                    buf[bp] = ((buf[bp].toInt() and 0xFF) + 1).toByte()
                    if ((buf[bp].toInt() and 0xFF) == 0xFF) {
                        c = c and 0x7FFFFFF
                        bp++
                        ensureCapacity(bp)
                        buf[bp] = ((c ushr 20) and 0xFF).toByte()
                        c = c and 0xFFFFF
                        ct = 7
                        return
                    }
                }
                bp++
                ensureCapacity(bp)
                buf[bp] = ((c ushr 19) and 0xFF).toByte()
                c = c and 0x7FFFF
                ct = 8
            }
        }

        fun finish(): ByteArray {
            // Standard Annex C FLUSH procedure
            val tempC = c + a
            c = c or 0xFFFF
            if (c >= tempC) c -= 0x8000
            c = c shl ct
            byteOut()
            c = c shl ct
            byteOut()
            val end = if (bp > 0 && (buf[bp].toInt() and 0xFF) == 0xFF) bp else bp + 1
            return if (end <= 1) ByteArray(0) else buf.copyOfRange(1, end)
        }

        private companion object {
            val QE = intArrayOf(
                0x5601, 0x3401, 0x1801, 0x0ac1, 0x0521, 0x0221, 0x5601, 0x5401, 0x4801, 0x3801, 0x3001, 0x2401, 0x1c01, 0x1601,
                0x5601, 0x5401, 0x5101, 0x4801, 0x3801, 0x3401, 0x3001, 0x2801, 0x2401, 0x2201, 0x1c01, 0x1801, 0x1601, 0x1401,
                0x1201, 0x1101, 0x0ac1, 0x09c1, 0x08a1, 0x0521, 0x0441, 0x02a1, 0x0221, 0x0141, 0x0111, 0x0085, 0x0049, 0x0025,
                0x0015, 0x0009, 0x0005, 0x0001, 0x5601,
            )
            val NMPS = intArrayOf(
                1, 2, 3, 4, 5, 38, 7, 8, 9, 10, 11, 12, 13, 29, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32,
                33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 45, 46,
            )
            val NLPS = intArrayOf(
                1, 6, 9, 12, 29, 33, 6, 14, 14, 14, 17, 18, 20, 21, 14, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28,
                29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 46,
            )
            val SWITCH = intArrayOf(
                1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0,
            )
        }
    }

    // ---- Tag tree encoder & packet-header bit writer (B.10) -------------------------------------

    private class TagTreeEncoder(private val width: Int, height: Int) {
        private class Node(var parent: Node? = null) {
            var value = Int.MAX_VALUE
            var low = 0
            var known = false
        }

        private val leaves: Array<Node>

        init {
            val levels = ArrayList<Array<Node>>()
            var lw = width
            var lh = height
            while (true) {
                levels += Array(lw * lh) { Node() }
                if (lw <= 1 && lh <= 1) break
                lw = (lw + 1) / 2
                lh = (lh + 1) / 2
            }
            for (l in 0 until levels.size - 1) {
                val cw = (width + (1 shl l) - 1) shr l
                val pw = (width + (1 shl (l + 1)) - 1) shr (l + 1)
                for ((n, node) in levels[l].withIndex()) {
                    node.parent = levels[l + 1][(n / cw / 2) * pw + (n % cw) / 2]
                }
            }
            leaves = levels[0]
        }

        fun setValue(x: Int, y: Int, value: Int) {
            var cur: Node? = leaves[y * width + x]
            while (cur != null && value < cur.value) {
                cur.value = value
                cur = cur.parent
            }
        }

        fun encode(x: Int, y: Int, threshold: Int, bw: PacketBitWriter) {
            val stack = ArrayList<Node>()
            var node: Node? = leaves[y * width + x]
            while (node?.parent != null) {
                stack += node
                node = node.parent
            }
            var low = 0
            var cur = node!!
            while (true) {
                if (low > cur.low) cur.low = low else low = cur.low
                while (low < threshold && !cur.known) {
                    if (low == cur.value) {
                        bw.bit(1)
                        cur.known = true
                    } else {
                        bw.bit(0)
                        low++
                    }
                }
                cur.low = low
                if (stack.isEmpty()) break
                cur = stack.removeAt(stack.size - 1)
            }
        }
    }

    private class PacketBitWriter {
        private val out = ByteArrayOutputStream(32)
        private var cur = 0
        private var bitsInCur = 0
        private var capacity = 8

        fun bit(b: Int) {
            cur = (cur shl 1) or (b and 1)
            bitsInCur++
            if (bitsInCur == capacity) {
                out.write(cur)
                capacity = if (cur == 0xFF) 7 else 8
                cur = 0
                bitsInCur = 0
            }
        }

        fun bits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bit((value ushr i) and 1)
            }
        }

        fun flushTo(dst: ByteArrayOutputStream) {
            if (bitsInCur > 0) {
                cur = cur shl (capacity - bitsInCur)
                out.write(cur)
                if (cur == 0xFF) {
                    out.write(0)
                }
                cur = 0
                bitsInCur = 0
                capacity = 8
            } else if (capacity == 7) {
                // Previous written byte was 0xFF: emit stuffed zero byte so BitReader.align() consumes it.
                out.write(0)
                capacity = 8
            }
            val bytes = out.toByteArray()
            dst.write(bytes)
        }
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
}
