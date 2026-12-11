package app.linkpoint.core.image

import java.io.ByteArrayOutputStream
import kotlin.math.abs

/**
 * Pure-Kotlin ISO 15444-1 (JPEG 2000) lossless codestream encoder (0 decomposition levels,
 * 5/3 reversible transform, standard MQ arithmetic coding, 64x64 code-blocks).
 *
 * Designed for legacy OpenSim / Second Life baked avatar texture uploads with strictly bounded
 * memory and verified round-trip compatibility with [J2kDecoder].
 */
object J2kEncoder {

    private const val SIG = 1
    private const val REFINED = 2
    private const val VISITED = 4
    private const val NEG = 8

    private val SIGN_LUT = intArrayOf(
        (13 shl 1) or 1, (12 shl 1) or 1, (11 shl 1) or 1,
        (10 shl 1) or 1, (9 shl 1) or 0, (10 shl 1) or 0,
        (11 shl 1) or 0, (12 shl 1) or 0, (13 shl 1) or 0,
    )

    /**
     * Encode an 8-bit interleaved [J2kImage] (top-row-first, 1..4 components) into a valid
     * raw JPEG 2000 codestream (`SOC ... EOC`).
     */
    fun encode(image: J2kImage): ByteArray = encode(image.width, image.height, image.components, image.data)

    /**
     * Encode an 8-bit interleaved pixel buffer (`width * height * components` bytes, top-row-first)
     * into a valid raw JPEG 2000 codestream.
     */
    fun encode(width: Int, height: Int, components: Int, data: ByteArray): ByteArray {
        require(width > 0 && height > 0) { "Image dimensions must be positive: ${width}x$height" }
        require(components in 1..4) { "Unsupported component count: $components" }
        require(data.size >= width * height * components) {
            "Pixel buffer too small: ${data.size} < ${width * height * components}"
        }

        val out = ByteArrayOutputStream(maxOf(256, width * height * components / 2))

        // SOC (Start of Codestream)
        writeU16(out, 0xFF4F)

        // SIZ (Image and tile size)
        writeU16(out, 0xFF51)
        writeU16(out, 38 + 3 * components)
        writeU16(out, 0) // Rsiz
        writeU32(out, width) // Xsiz
        writeU32(out, height) // Ysiz
        writeU32(out, 0) // XOsiz
        writeU32(out, 0) // YOsiz
        writeU32(out, width) // XTsiz (single tile)
        writeU32(out, height) // YTsiz (single tile)
        writeU32(out, 0) // XTOsiz
        writeU32(out, 0) // YTOsiz
        writeU16(out, components) // Csiz
        for (c in 0 until components) {
            out.write(7) // Ssiz: 8-bit unsigned (precision - 1 = 7)
            out.write(1) // XRsiz
            out.write(1) // YRsiz
        }

        // COD (Coding style default)
        writeU16(out, 0xFF52)
        writeU16(out, 12)
        out.write(0) // Scod: default precincts, no SOP, no EPH
        out.write(0) // Progression order: LRCP
        writeU16(out, 1) // Number of layers: 1
        out.write(0) // Multiple component transform: none
        out.write(0) // Decomposition levels: 0 (LL only)
        out.write(4) // Code-block width exponent offset: 2^(4+2) = 64
        out.write(4) // Code-block height exponent offset: 2^(4+2) = 64
        out.write(0) // Code-block style: standard MQ
        out.write(1) // Wavelet transform: 5/3 reversible

        // QCD (Quantization default): guardBits = 1, style = 0 (reversible), epsilon = 8 for LL0
        // numbps = guardBits + epsilon - 1 = 8 (handles level-shifted values -128..+127)
        writeU16(out, 0xFF5C)
        writeU16(out, 4)
        out.write((1 shl 5) or 0) // Sqcd: guardBits = 1, style = 0
        out.write(8 shl 3) // SPqcd for LL0: epsilon = 8

        val tileData = encodeTileData(width, height, components, data)

        // SOT (Start of Tile-Part)
        // Psot = 12 (SOT marker+body) + 2 (SOD marker) + tileData.size
        val psot = 12 + 2 + tileData.size
        writeU16(out, 0xFF90)
        writeU16(out, 10)
        writeU16(out, 0) // Isot: tile 0
        writeU32(out, psot) // Psot
        out.write(0) // TPsot
        out.write(1) // TNsot

        // SOD (Start of Data)
        writeU16(out, 0xFF93)
        out.write(tileData)

        // EOC (End of Codestream)
        writeU16(out, 0xFFD9)

        return out.toByteArray()
    }

    private class EncodedBlock(
        val included: Boolean,
        val zeroBitPlanes: Int,
        val passes: Int,
        val bytes: ByteArray,
    )

    private fun encodeTileData(width: Int, height: Int, components: Int, data: ByteArray): ByteArray {
        val tileOut = ByteArrayOutputStream()
        val cbSize = 64
        val ncx = (width + cbSize - 1) / cbSize
        val ncy = (height + cbSize - 1) / cbSize

        // LRCP with 1 layer, 1 resolution (r=0), 1 precinct per component: one packet per component.
        for (c in 0 until components) {
            val blocks = ArrayList<EncodedBlock>(ncx * ncy)
            var anyIncluded = false
            for (cy in 0 until ncy) {
                for (cx in 0 until ncx) {
                    val x0 = cx * cbSize
                    val y0 = cy * cbSize
                    val x1 = minOf(width, x0 + cbSize)
                    val y1 = minOf(height, y0 + cbSize)
                    val enc = encodeCodeBlock(data, width, components, c, x0, y0, x1 - x0, y1 - y0)
                    if (enc.included) anyIncluded = true
                    blocks += enc
                }
            }

            val headerBits = PacketBitWriter()
            if (!anyIncluded) {
                headerBits.bit(0) // empty packet
                tileOut.write(headerBits.finish())
                continue
            }

            headerBits.bit(1) // non-empty packet
            val incTree = TagTreeEncoder(ncx, ncy)
            val zbpTree = TagTreeEncoder(ncx, ncy)
            for (cy in 0 until ncy) {
                for (cx in 0 until ncx) {
                    val blk = blocks[cy * ncx + cx]
                    incTree.setValue(cx, cy, if (blk.included) 0 else 1)
                    if (blk.included) {
                        zbpTree.setValue(cx, cy, blk.zeroBitPlanes)
                    }
                }
            }
            incTree.propagate()
            zbpTree.propagate()

            for (cy in 0 until ncy) {
                for (cx in 0 until ncx) {
                    val blk = blocks[cy * ncx + cx]
                    incTree.encode(cx, cy, 1, headerBits)
                    if (!blk.included) continue
                    zbpTree.encode(cx, cy, blk.zeroBitPlanes + 1, headerBits)
                    writePasses(headerBits, blk.passes)
                    val len = blk.bytes.size
                    val bitsNeeded = if (len == 0) 1 else (32 - Integer.numberOfLeadingZeros(len))
                    val passLog2 = 31 - Integer.numberOfLeadingZeros(blk.passes)
                    val requiredLblock = maxOf(3, bitsNeeded - passLog2)
                    val lblockInc = requiredLblock - 3
                    repeat(lblockInc) { headerBits.bit(1) }
                    headerBits.bit(0)
                    val lenBits = requiredLblock + passLog2
                    headerBits.bits(len, lenBits)
                }
            }
            tileOut.write(headerBits.finish())
            for (blk in blocks) {
                if (blk.included && blk.bytes.isNotEmpty()) {
                    tileOut.write(blk.bytes)
                }
            }
        }
        return tileOut.toByteArray()
    }

    private fun encodeCodeBlock(
        data: ByteArray,
        imgWidth: Int,
        components: Int,
        comp: Int,
        x0: Int,
        y0: Int,
        bw: Int,
        bh: Int,
    ): EncodedBlock {
        val count = bw * bh
        val mags = IntArray(count)
        val negs = BooleanArray(count)
        var maxMag = 0
        for (y in 0 until bh) {
            val rowOff = ((y0 + y) * imgWidth + x0) * components + comp
            val dstRow = y * bw
            for (x in 0 until bw) {
                val raw = (data[rowOff + x * components].toInt() and 0xFF) - 128
                val m = abs(raw)
                mags[dstRow + x] = m
                negs[dstRow + x] = raw < 0
                if (m > maxMag) maxMag = m
            }
        }
        if (maxMag == 0) {
            return EncodedBlock(included = false, zeroBitPlanes = 8, passes = 0, bytes = ByteArray(0))
        }

        val activeBitPlanes = 32 - Integer.numberOfLeadingZeros(maxMag) // 1..8
        val zeroBitPlanes = (8 - activeBitPlanes).coerceAtLeast(0)
        val totalPasses = 3 * activeBitPlanes - 2

        val stride = bw + 2
        val st = ByteArray((bw + 2) * (bh + 2))
        val ctx = ByteArray(19)
        ctx[0] = (4 shl 1).toByte()
        ctx[17] = (46 shl 1).toByte()
        ctx[18] = (3 shl 1).toByte()

        val mq = MqEncoder()

        fun at(x: Int, y: Int) = (y + 1) * stride + x + 1
        fun sig(i: Int) = st[i].toInt() and SIG

        fun zcContext(i: Int): Int {
            val hh = sig(i - 1) + sig(i + 1)
            val vv = sig(i - stride) + sig(i + stride)
            val dd = sig(i - stride - 1) + sig(i - stride + 1) + sig(i + stride - 1) + sig(i + stride + 1)
            return when {
                hh == 2 -> 8
                hh == 1 -> if (vv >= 1) 7 else if (dd >= 1) 6 else 5
                else -> if (vv == 2) 4 else if (vv == 1) 3 else if (dd >= 2) 2 else dd
            }
        }

        fun zcContextAny(i: Int): Boolean {
            val any = sig(i - 1) + sig(i + 1) + sig(i - stride) + sig(i - stride - 1) + sig(i - stride + 1) +
                sig(i + stride) + sig(i + stride - 1) + sig(i + stride + 1)
            return any != 0
        }

        fun signContribution(a: Int, aNeg: Boolean, b: Int, bNeg: Boolean): Int {
            val x = (if (a != 0) (if (aNeg) -1 else 1) else 0) + (if (b != 0) (if (bNeg) -1 else 1) else 0)
            return x.coerceIn(-1, 1)
        }

        fun encodeSign(i: Int, negative: Boolean) {
            val l = st[i - 1].toInt()
            val r = st[i + 1].toInt()
            val n = st[i - stride].toInt()
            val s = st[i + stride].toInt()
            val hc = signContribution(l and SIG, l and NEG != 0, r and SIG, r and NEG != 0)
            val vc = signContribution(n and SIG, n and NEG != 0, s and SIG, s and NEG != 0)
            val packed = SIGN_LUT[(hc + 1) * 3 + (vc + 1)]
            val signBit = if (negative) 1 else 0
            mq.encode(ctx, packed shr 1, signBit xor (packed and 1))
        }

        fun markSignificant(i: Int, negative: Boolean) {
            st[i] = (st[i].toInt() or SIG or (if (negative) NEG else 0)).toByte()
        }

        for (bp in activeBitPlanes - 1 downTo 0) {
            val mask = 1 shl bp
            val isTopPlane = bp == activeBitPlanes - 1

            if (!isTopPlane) {
                // Pass 0: Significance propagation
                for (y0s in 0 until bh step 4) {
                    val yEnd = minOf(y0s + 4, bh)
                    for (x in 0 until bw) {
                        for (y in y0s until yEnd) {
                            val i = at(x, y)
                            if (sig(i) != 0) continue
                            val zc = zcContext(i)
                            if (zc == 0) continue
                            val idx = y * bw + x
                            val b = if (mags[idx] and mask != 0) 1 else 0
                            mq.encode(ctx, zc, b)
                            if (b != 0) {
                                encodeSign(i, negs[idx])
                                markSignificant(i, negs[idx])
                            }
                            st[i] = (st[i].toInt() or VISITED).toByte()
                        }
                    }
                }

                // Pass 1: Magnitude refinement
                for (y0s in 0 until bh step 4) {
                    val yEnd = minOf(y0s + 4, bh)
                    for (x in 0 until bw) {
                        for (y in y0s until yEnd) {
                            val i = at(x, y)
                            val s = st[i].toInt()
                            if (s and SIG == 0 || s and VISITED != 0) continue
                            val context = if (s and REFINED != 0) 16 else if (zcContextAny(i)) 15 else 14
                            val idx = y * bw + x
                            val b = if (mags[idx] and mask != 0) 1 else 0
                            mq.encode(ctx, context, b)
                            st[i] = (s or REFINED).toByte()
                        }
                    }
                }
            }

            // Pass 2: Cleanup
            for (y0s in 0 until bh step 4) {
                val yEnd = minOf(y0s + 4, bh)
                for (x in 0 until bw) {
                    var y = y0s
                    if (y0s + 4 <= bh) {
                        var allClear = true
                        for (k in 0 until 4) {
                            val i = at(x, y0s + k)
                            if (st[i].toInt() and (SIG or VISITED) != 0 || zcContext(i) != 0) {
                                allClear = false
                                break
                            }
                        }
                        if (allClear) {
                            var firstSig = -1
                            for (k in 0 until 4) {
                                if (mags[(y0s + k) * bw + x] and mask != 0) {
                                    firstSig = k
                                    break
                                }
                            }
                            if (firstSig < 0) {
                                mq.encode(ctx, 18, 0)
                                continue
                            } else {
                                mq.encode(ctx, 18, 1)
                                mq.encode(ctx, 17, (firstSig shr 1) and 1)
                                mq.encode(ctx, 17, firstSig and 1)
                                val yy = y0s + firstSig
                                val i = at(x, yy)
                                val idx = yy * bw + x
                                encodeSign(i, negs[idx])
                                markSignificant(i, negs[idx])
                                y = yy + 1
                            }
                        }
                    }
                    while (y < yEnd) {
                        val i = at(x, y)
                        val s = st[i].toInt()
                        if (s and (SIG or VISITED) == 0) {
                            val idx = y * bw + x
                            val b = if (mags[idx] and mask != 0) 1 else 0
                            mq.encode(ctx, zcContext(i), b)
                            if (b != 0) {
                                encodeSign(i, negs[idx])
                                markSignificant(i, negs[idx])
                            }
                        }
                        y++
                    }
                }
            }
            for (k in st.indices) st[k] = (st[k].toInt() and VISITED.inv()).toByte()
        }

        val encoded = mq.flush()
        return EncodedBlock(
            included = true,
            zeroBitPlanes = zeroBitPlanes,
            passes = totalPasses,
            bytes = encoded,
        )
    }

    /** ISO 15444-1 Annex C MQ arithmetic encoder mirroring [MqDecoder]. */
    private class MqEncoder {
        private val out = ByteArrayOutputStream()
        private var a = 0x8000
        private var c = 0
        private var ct = 12
        private var lastByte = -1

        fun encode(contexts: ByteArray, pos: Int, d: Int) {
            var idx = (contexts[pos].toInt() and 0xFF) shr 1
            var mps = contexts[pos].toInt() and 1
            val qe = QE[idx]
            a -= qe
            if (d == mps) {
                if (a and 0x8000 == 0) {
                    if (a < qe) {
                        a = qe
                    } else {
                        c += qe
                    }
                    idx = NMPS[idx]
                    renorm()
                    contexts[pos] = ((idx shl 1) or mps).toByte()
                } else {
                    c += qe
                }
            } else {
                if (a < qe) {
                    c += qe
                } else {
                    a = qe
                }
                if (SWITCH[idx] == 1) mps = 1 xor mps
                idx = NLPS[idx]
                renorm()
                contexts[pos] = ((idx shl 1) or mps).toByte()
            }
        }

        private fun renorm() {
            do {
                a = a shl 1
                c = c shl 1
                ct--
                if (ct == 0) byteOut()
            } while (a and 0x8000 == 0)
        }

        private fun byteOut() {
            if (lastByte == 0xFF) {
                emitByte(0xFF)
                lastByte = (c ushr 20) and 0xFF
                c = c and 0xFFFFF
                ct = 7
            } else {
                if (c and 0x8000000 != 0) {
                    if (lastByte >= 0) lastByte++
                    c = c and 0x7FFFFFF
                    if (lastByte == 0xFF) {
                        emitByte(0xFF)
                        lastByte = (c ushr 20) and 0xFF
                        c = c and 0xFFFFF
                        ct = 7
                        return
                    }
                }
                if (lastByte >= 0) emitByte(lastByte)
                lastByte = (c ushr 19) and 0xFF
                c = c and 0x7FFFF
                ct = 8
            }
        }

        private fun emitByte(b: Int) {
            out.write(b and 0xFF)
        }

        fun flush(): ByteArray {
            val tempC = c + a
            c = c or 0xFFFF
            if (c >= tempC) c -= 0x8000
            c = c shl ct
            byteOut()
            c = c shl ct
            byteOut()
            if (lastByte >= 0 && lastByte != 0xFF) {
                emitByte(lastByte)
            }
            return out.toByteArray()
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

    /** Packet header bit writer with ISO 15444-1 0xFF bit-stuffing. */
    private class PacketBitWriter {
        private val out = ByteArrayOutputStream()
        private var buf = 0
        private var used = 0
        private var cap = 8

        fun bit(v: Int) {
            buf = (buf shl 1) or (v and 1)
            used++
            if (used == cap) {
                out.write(buf)
                cap = if (buf == 0xFF) 7 else 8
                buf = 0
                used = 0
            }
        }

        fun bits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                bit((value ushr i) and 1)
            }
        }

        fun finish(): ByteArray {
            if (used > 0) {
                val padded = buf shl (cap - used)
                out.write(padded)
                if (padded == 0xFF) {
                    out.write(0)
                }
            } else if (cap == 7) {
                out.write(0)
            }
            return out.toByteArray()
        }
    }

    /** Tag-tree encoder mirroring [TagTree] in [J2kDecoder]. */
    private class TagTreeEncoder(private val width: Int, private val height: Int) {
        private class Node(var parent: Node? = null) {
            var value = Int.MAX_VALUE
            var low = 0
            var known = false
        }

        private val leaves: Array<Node>
        private val levels = ArrayList<Array<Node>>()

        init {
            var lw = maxOf(width, 1)
            var lh = maxOf(height, 1)
            while (true) {
                levels += Array(lw * lh) { Node() }
                if (lw <= 1 && lh <= 1) break
                lw = (lw + 1) / 2
                lh = (lh + 1) / 2
            }
            for (l in 0 until levels.size - 1) {
                val cw = (maxOf(width, 1) + (1 shl l) - 1) / (1 shl l)
                val pw = (maxOf(width, 1) + (1 shl (l + 1)) - 1) / (1 shl (l + 1))
                for ((n, node) in levels[l].withIndex()) {
                    node.parent = levels[l + 1][(n / cw / 2) * pw + (n % cw) / 2]
                }
            }
            leaves = levels[0]
        }

        fun setValue(x: Int, y: Int, v: Int) {
            leaves[y * width + x].value = v
        }

        fun propagate() {
            for (l in 0 until levels.size - 1) {
                for (node in levels[l]) {
                    val p = node.parent ?: continue
                    if (node.value < p.value) p.value = node.value
                }
            }
        }

        fun encode(x: Int, y: Int, threshold: Int, bits: PacketBitWriter) {
            val stack = ArrayList<Node>()
            var node: Node? = leaves[y * width + x]
            while (node != null) {
                stack += node
                node = node.parent
            }
            var low = 0
            for (i in stack.size - 1 downTo 0) {
                val cur = stack[i]
                if (low > cur.low) cur.low = low else low = cur.low
                while (low < threshold && !cur.known) {
                    if (cur.value == low) {
                        bits.bit(1)
                        cur.known = true
                    } else {
                        bits.bit(0)
                        low++
                    }
                }
                cur.low = low
            }
        }
    }

    private fun writePasses(w: PacketBitWriter, passes: Int) {
        when {
            passes == 1 -> w.bit(0)
            passes == 2 -> { w.bit(1); w.bit(0) }
            passes in 3..5 -> { w.bit(1); w.bit(1); w.bits(passes - 3, 2) }
            passes in 6..36 -> { w.bit(1); w.bit(1); w.bits(3, 2); w.bits(passes - 6, 5) }
            else -> {
                w.bit(1); w.bit(1); w.bits(3, 2); w.bits(31, 5)
                w.bits((passes - 37).coerceIn(0, 127), 7)
            }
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
