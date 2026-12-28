package app.linkpoint.core.image

import kotlinx.coroutines.flow.StateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * Common contract implemented by both the in-memory [LocalTextureRegistry] and the disk-backed
 * [StudioLocalAssetStore], allowing UI sheets and upload flows to operate identically with or
 * without an active [app.linkpoint.core.ViewerSession].
 */
interface LocalTextureStore {
    val maxDimension: Int
    val maxEntries: Int
    val maxTotalBytes: Long
    val activeEntries: StateFlow<List<LocalTextureEntry>>
    val size: Int
    val totalResidentBytes: Long

    fun register(
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
        usage: TextureUsage = TextureUsage.SRGB_COLOR,
    ): Pair<LocalTextureEntry, List<UUID>>

    fun get(id: UUID): LocalTextureEntry?

    fun resolveTextureData(id: UUID): TextureData?

    fun readPngBytes(id: UUID): ByteArray?

    /**
     * Returns true when a valid, readable PNG payload exists for [id] within store limits.
     * Disk-backed stores override this to inspect file metadata without buffering PNG bytes in heap.
     */
    fun hasPng(id: UUID): Boolean = readPngBytes(id)?.isNotEmpty() == true

    /**
     * Streams the stored PNG bytes for [id] directly to [output] without closing [output].
     * Returns true if at least one byte was written, or false if the texture is unavailable or
     * exceeds store limits.
     */
    fun streamPngTo(id: UUID, output: OutputStream): Boolean {
        val bytes = readPngBytes(id)?.takeIf { it.isNotEmpty() } ?: return false
        output.write(bytes)
        return true
    }

    fun removeTexture(localTextureId: UUID): List<LocalTextureFaceRestore>

    fun updateBudget(
        maxDimension: Int = this.maxDimension,
        maxEntries: Int = this.maxEntries,
        maxTotalBytes: Long = this.maxTotalBytes,
    ): LocalTextureTrimResult

    fun trimMemory(aggressive: Boolean): LocalTextureTrimResult
}

/** Decoded RGBA8 bottom-up image returned by [LocalTexturePngCodec.decodePng]. */
data class DecodedLocalTextureRgba(
    val width: Int,
    val height: Int,
    val rgbaBottomUp: ByteArray,
    val hasAlpha: Boolean,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecodedLocalTextureRgba) return false
        return width == other.width &&
            height == other.height &&
            hasAlpha == other.hasAlpha &&
            rgbaBottomUp.contentEquals(other.rgbaBottomUp)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + rgbaBottomUp.contentHashCode()
        result = 31 * result + hasAlpha.hashCode()
        return result
    }
}

/**
 * Pluggable PNG codec used by [StudioLocalAssetStore].
 *
 * On Android, `AndroidLocalTexturePngCodec` delegates to `BitmapFactory` and `Bitmap.compress`.
 * On pure JVM (including `:core:test`), [MinimalRgbaPngCodec] provides a zero-dependency
 * RFC 2083 RGBA8 PNG implementation backed by `java.util.zip`.
 */
interface LocalTexturePngCodec {
    fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray
    fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba?
}

/**
 * Zero-dependency pure-JVM RGBA8 PNG codec using `java.util.zip` (`Deflater`, `Inflater`, `CRC32`).
 *
 * Writes standard 8-bit truecolor+alpha PNG files (color type 6, filter 0) readable by Android
 * `BitmapFactory` and standard PNG decoders, and decodes 8-bit RGBA8 PNGs (all 5 PNG scanline
 * filters) back into Second Life bottom-up RGBA8 bytes.
 */
object MinimalRgbaPngCodec : LocalTexturePngCodec {
    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(),
        0x50,
        0x4E,
        0x47,
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray {
        require(width > 0 && height > 0) { "PNG dimensions must be positive (${width}x$height)" }
        val expected = width.toLong() * height.toLong() * 4L
        require(rgbaBottomUp.size.toLong() == expected) {
            "Expected $expected RGBA8 bytes for ${width}x$height, got ${rgbaBottomUp.size}"
        }
        val rowBytes = width * 4
        val raw = ByteArray(height * (1 + rowBytes))
        for (y in 0 until height) {
            val dstOffset = y * (1 + rowBytes)
            raw[dstOffset] = 0 // Filter type 0 (None)
            val srcRow = (height - 1 - y) * rowBytes // Flip bottom-up -> top-down PNG scanlines
            System.arraycopy(rgbaBottomUp, srcRow, raw, dstOffset + 1, rowBytes)
        }
        val compressed = zlibCompress(raw)

        val out = ByteArrayOutputStream(64 + compressed.size)
        out.write(PNG_SIGNATURE)

        val ihdr = ByteArrayOutputStream(13)
        DataOutputStream(ihdr).use { dos ->
            dos.writeInt(width)
            dos.writeInt(height)
            dos.writeByte(8) // bit depth
            dos.writeByte(6) // color type: RGBA
            dos.writeByte(0) // compression: deflate
            dos.writeByte(0) // filter: adaptive
            dos.writeByte(0) // interlace: none
        }
        writeChunk(out, "IHDR", ihdr.toByteArray())
        writeChunk(out, "IDAT", compressed)
        writeChunk(out, "IEND", ByteArray(0))
        return out.toByteArray()
    }

    override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
        if (pngBytes.size < 33) return null
        for (i in PNG_SIGNATURE.indices) {
            if (pngBytes[i] != PNG_SIGNATURE[i]) return null
        }
        val input = DataInputStream(ByteArrayInputStream(pngBytes, PNG_SIGNATURE.size, pngBytes.size - PNG_SIGNATURE.size))
        var width = 0
        var height = 0
        var bitDepth = 0
        var colorType = -1
        var interlace = 0
        val idat = ByteArrayOutputStream()
        var sawIhdr = false
        var sawIend = false

        while (input.available() >= 12) {
            val length = input.readInt()
            if (length < 0 || length > input.available() - 8) return null
            val typeBytes = ByteArray(4)
            input.readFully(typeBytes)
            val type = String(typeBytes, Charsets.US_ASCII)
            val data = ByteArray(length)
            if (length > 0) {
                input.readFully(data)
            }
            val _ = input.readInt() // CRC

            when (type) {
                "IHDR" -> {
                    if (length != 13) return null
                    val hdr = DataInputStream(ByteArrayInputStream(data))
                    width = hdr.readInt()
                    height = hdr.readInt()
                    bitDepth = hdr.readUnsignedByte()
                    colorType = hdr.readUnsignedByte()
                    val compression = hdr.readUnsignedByte()
                    val filter = hdr.readUnsignedByte()
                    interlace = hdr.readUnsignedByte()
                    if (width <= 0 || height <= 0 || width > LocalTextureRegistry.MAX_DIMENSION * 4 || height > LocalTextureRegistry.MAX_DIMENSION * 4) {
                        return null
                    }
                    if (bitDepth != 8 || (colorType != 6 && colorType != 2) || compression != 0 || filter != 0 || interlace != 0) {
                        return null
                    }
                    sawIhdr = true
                }

                "IDAT" -> {
                    if (!sawIhdr) return null
                    idat.write(data)
                }

                "IEND" -> {
                    sawIend = true
                    break
                }
            }
        }
        if (!sawIhdr || !sawIend) return null

        val bpp = if (colorType == 6) 4 else 3
        val stride = width * bpp
        val expectedRawSize = height.toLong() * (1L + stride.toLong())
        if (expectedRawSize <= 0L || expectedRawSize > 64L * 1024L * 1024L) return null
        val raw = zlibDecompress(idat.toByteArray(), expectedRawSize.toInt()) ?: return null
        if (raw.size != expectedRawSize.toInt()) return null

        val prevRow = ByteArray(stride)
        val curRow = ByteArray(stride)
        val rgbaBottomUp = ByteArray(width * height * 4)
        var hasAlpha = false

        for (y in 0 until height) {
            val rowStart = y * (1 + stride)
            val filterType = raw[rowStart].toInt() and 0xFF
            for (i in 0 until stride) {
                val rawByte = raw[rowStart + 1 + i].toInt() and 0xFF
                val left = if (i >= bpp) curRow[i - bpp].toInt() and 0xFF else 0
                val up = prevRow[i].toInt() and 0xFF
                val upLeft = if (i >= bpp) prevRow[i - bpp].toInt() and 0xFF else 0
                val recon = when (filterType) {
                    0 -> rawByte
                    1 -> (rawByte + left) and 0xFF
                    2 -> (rawByte + up) and 0xFF
                    3 -> (rawByte + ((left + up) ushr 1)) and 0xFF
                    4 -> (rawByte + paethPredictor(left, up, upLeft)) and 0xFF
                    else -> return null
                }
                curRow[i] = recon.toByte()
            }
            System.arraycopy(curRow, 0, prevRow, 0, stride)

            val dstRow = (height - 1 - y) * width * 4
            if (bpp == 4) {
                System.arraycopy(curRow, 0, rgbaBottomUp, dstRow, width * 4)
                if (!hasAlpha) {
                    var x = 3
                    while (x < width * 4) {
                        if ((curRow[x].toInt() and 0xFF) < 255) {
                            hasAlpha = true
                            break
                        }
                        x += 4
                    }
                }
            } else {
                for (x in 0 until width) {
                    val src = x * 3
                    val dst = dstRow + x * 4
                    rgbaBottomUp[dst] = curRow[src]
                    rgbaBottomUp[dst + 1] = curRow[src + 1]
                    rgbaBottomUp[dst + 2] = curRow[src + 2]
                    rgbaBottomUp[dst + 3] = 0xFF.toByte()
                }
            }
        }

        val cappedLimit = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
        return if (width > cappedLimit || height > cappedLimit) {
            val downsampled = TextureOps.downsampleToMaxDimension(
                img = J2kImage(width = width, height = height, components = 4, data = rgbaBottomUp),
                targetMaxDimension = cappedLimit,
                usage = TextureUsage.SRGB_COLOR,
            )
            DecodedLocalTextureRgba(
                width = downsampled.width,
                height = downsampled.height,
                rgbaBottomUp = downsampled.data,
                hasAlpha = hasAlpha,
            )
        } else {
            DecodedLocalTextureRgba(
                width = width,
                height = height,
                rgbaBottomUp = rgbaBottomUp,
                hasAlpha = hasAlpha,
            )
        }
    }

    private fun paethPredictor(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
        try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size / 2 + 64)
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) {
                    out.write(buffer, 0, count)
                } else {
                    break
                }
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun zlibDecompress(input: ByteArray, maxOutputBytes: Int): ByteArray? {
        val inflater = Inflater()
        try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(minOf(maxOutputBytes, 65536))
            val buffer = ByteArray(8192)
            var total = 0
            while (!inflater.finished()) {
                val count = try {
                    inflater.inflate(buffer)
                } catch (_: Exception) {
                    return null
                }
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    total += count
                    if (total > maxOutputBytes) return null
                    out.write(buffer, 0, count)
                }
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val dos = DataOutputStream(out)
        dos.writeInt(data.size)
        dos.write(typeBytes)
        if (data.isNotEmpty()) {
            dos.write(data)
        }
        val crc = CRC32()
        crc.update(typeBytes)
        if (data.isNotEmpty()) {
            crc.update(data)
        }
        dos.writeInt(crc.value.toInt())
    }
}
