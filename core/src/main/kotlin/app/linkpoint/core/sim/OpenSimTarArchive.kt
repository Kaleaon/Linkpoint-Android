package app.linkpoint.core.sim

import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * `:core`-internal POSIX ustar TAR streaming reader, writer, bounded decompression stream,
 * path validator, and byte helpers shared by [LocalGridIarCodec] and [LocalGridOarCodec].
 */
internal object OpenSimTarArchive {
    private val DRIVE_PREFIX_REGEX = Regex("""^[A-Za-z]:""")

    /**
     * Streaming handle for a single validated TAR entry yielded by [forEachGzipEntry].
     *
     * Callers may either read the payload via [readBytes] or skip it via [skip]. If neither is
     * invoked before the callback returns normally, [forEachGzipEntry] automatically skips any
     * unread payload and 512-byte padding.
     */
    internal class TarEntry internal constructor(
        val name: String,
        val rawName: String,
        val typeFlag: Char,
        val size: Long,
        private val pad: Long,
        private val stream: InputStream,
        private val skipScratch: ByteArray,
        private val strictEof: Boolean,
        private val archiveLabel: String,
    ) {
        val isDirectory: Boolean
            get() = typeFlag == '5' || name.endsWith("/")

        private var consumed: Boolean = false

        fun readBytes(
            requireFull: Boolean = strictEof,
            truncatedMessage: String = "Truncated $archiveLabel archive entry '$name'",
        ): ByteArray {
            check(!consumed) { "TarEntry '$name' has already been consumed" }
            require(size <= Int.MAX_VALUE.toLong()) { "TAR entry '$name' size $size exceeds maximum byte array length" }
            consumed = true
            val data = if (size > 0L) {
                val buf = ByteArray(size.toInt())
                val read = readFully(stream, buf)
                if ((strictEof || requireFull) && read != buf.size) {
                    throw EOFException(truncatedMessage)
                }
                buf
            } else {
                ByteArray(0)
            }
            if (pad > 0L) {
                skipFully(stream, pad, skipScratch, strictEof = strictEof, archiveLabel = archiveLabel)
            }
            return data
        }

        fun skip() {
            if (consumed) return
            consumed = true
            if (size > 0L) {
                skipFully(stream, size, skipScratch, strictEof = strictEof, archiveLabel = archiveLabel)
            }
            if (pad > 0L) {
                skipFully(stream, pad, skipScratch, strictEof = strictEof, archiveLabel = archiveLabel)
            }
        }

        internal fun ensureConsumed() {
            if (!consumed) {
                skip()
            }
        }
    }

    /**
     * Streams a gzip-compressed POSIX ustar TAR archive from [input], enforcing [maxEntries],
     * [maxTotalDecompressedBytes], path normalization, and rejection of symlink/hardlink entries.
     *
     * Strict mode requires complete records/payloads/padding and a full zero end marker. It
     * consumes only zero record padding through gzip EOF (CRC/size validation); a single complete
     * zero marker is accepted for older writers. The explicit permissive mode retains its legacy
     * early-EOF behavior and must not be used for committing imported user content.
     */
    internal fun forEachGzipEntry(
        input: InputStream,
        maxEntries: Int,
        maxTotalDecompressedBytes: Long,
        strictEof: Boolean,
        archiveLabel: String,
        onMaxEntriesExceeded: (Int) -> Throwable,
        onMaxDecompressedBytesExceeded: (Long) -> Throwable,
        onMalformedPath: (entryPath: String, message: String) -> Throwable,
        onEntry: (TarEntry) -> Unit,
    ) {
        var entryCount = 0
        val skipScratch = ByteArray(4096)

        BoundedInputStream(
            delegate = GZIPInputStream(input),
            maxBytes = maxTotalDecompressedBytes,
            onLimitExceeded = onMaxDecompressedBytesExceeded,
        ).use { bounded ->
            val header = ByteArray(512)
            while (true) {
                val read = readFully(bounded, header)
                if (read != header.size) {
                    if (strictEof) {
                        throw EOFException("Truncated $archiveLabel tar header or missing end marker ($read/${header.size} bytes)")
                    }
                    break
                }
                if (header.all { it.toInt() == 0 }) {
                    if (strictEof) validateTarEnd(bounded, skipScratch, archiveLabel)
                    break
                }

                entryCount++
                if (entryCount > maxEntries) {
                    throw onMaxEntriesExceeded(maxEntries)
                }

                val namePart = extractString(header, 0, 100)
                val prefixPart = extractString(header, 345, 155)
                val rawEntryName = if (prefixPart.isNotEmpty()) "$prefixPart/$namePart" else namePart
                val typeFlag = header[156].toInt().toChar()
                val sizeOctal = extractString(header, 124, 12).trim()
                val size = parseTarSize(sizeOctal, rawEntryName)
                val pad = (512L - (size % 512L)) % 512L
                val remainingBudget = maxTotalDecompressedBytes - bounded.totalBytesRead
                if (size > remainingBudget || pad > remainingBudget - size) {
                    throw onMaxDecompressedBytesExceeded(maxTotalDecompressedBytes)
                }

                val entryName = validateAndNormalizeEntryPath(rawEntryName, archiveLabel, onMalformedPath)
                if (typeFlag == '1' || typeFlag == '2') {
                    throw onMalformedPath(rawEntryName, "$archiveLabel archive entry '$rawEntryName' must not be a tar link")
                }

                val entry = TarEntry(
                    name = entryName,
                    rawName = rawEntryName,
                    typeFlag = typeFlag,
                    size = size,
                    pad = pad,
                    stream = bounded,
                    skipScratch = skipScratch,
                    strictEof = strictEof,
                    archiveLabel = archiveLabel,
                )
                onEntry(entry)
                entry.ensureConsumed()
            }
        }
    }

    private fun validateTarEnd(input: InputStream, scratch: ByteArray, archiveLabel: String) {
        while (true) {
            val n = input.read(scratch)
            if (n < 0) return
            for (i in 0 until n) {
                if (scratch[i].toInt() != 0) throw IOException("Nonzero data follows $archiveLabel tar end marker")
            }
        }
    }

    internal fun validateAndNormalizeEntryPath(
        rawPath: String,
        archiveLabel: String,
        onMalformedPath: (entryPath: String, message: String) -> Throwable,
    ): String {
        if (rawPath.indexOf('\u0000') >= 0) {
            throw onMalformedPath(rawPath, "$archiveLabel archive entry path contains NUL byte")
        }
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) {
            throw onMalformedPath(rawPath, "$archiveLabel archive entry path is empty")
        }
        if (trimmed.startsWith("/") || trimmed.startsWith("\\") || trimmed.contains('\\') || DRIVE_PREFIX_REGEX.containsMatchIn(trimmed)) {
            throw onMalformedPath(rawPath, "$archiveLabel archive entry path '$rawPath' must be relative and use POSIX separators")
        }
        val normalized = trimmed.removePrefix("./")
        val segments = normalized.split('/')
        for (segment in segments) {
            if (segment == "..") {
                throw onMalformedPath(rawPath, "$archiveLabel archive entry path '$rawPath' contains parent directory traversal")
            }
        }
        return normalized
    }

    internal fun parseUuidOrNull(raw: String): UUID? = try {
        UUID.fromString(raw.trim())
    } catch (_: IllegalArgumentException) {
        null
    }

    internal fun parseTarSize(sizeOctal: String, entryName: String): Long {
        if (sizeOctal.isEmpty()) return 0L
        if (sizeOctal.startsWith('-')) {
            throw IllegalArgumentException("Negative tar entry size '$sizeOctal' for '$entryName'")
        }
        if (!sizeOctal.all { it in '0'..'7' }) {
            throw IllegalArgumentException("Invalid tar entry size '$sizeOctal' for '$entryName'")
        }
        return sizeOctal.toLongOrNull(8)
            ?: throw IllegalArgumentException("Tar entry size overflow '$sizeOctal' for '$entryName'")
    }

    internal fun extractString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(buf.size)
        while (end < limit && buf[end].toInt() != 0) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    internal fun readFully(input: InputStream, dest: ByteArray): Int {
        var total = 0
        while (total < dest.size) {
            val n = input.read(dest, total, dest.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    internal fun skipFully(
        input: InputStream,
        count: Long,
        scratch: ByteArray,
        strictEof: Boolean = true,
        archiveLabel: String = "TAR",
    ) {
        var remaining = count
        while (remaining > 0L) {
            val n = input.read(scratch, 0, minOf(remaining, scratch.size.toLong()).toInt())
            if (n < 0) {
                if (strictEof) {
                    throw EOFException("Truncated $archiveLabel archive while skipping $remaining bytes")
                }
                break
            }
            remaining -= n
        }
    }

    internal class BoundedInputStream(
        private val delegate: InputStream,
        private val maxBytes: Long,
        private val onLimitExceeded: (Long) -> Throwable,
    ) : InputStream() {
        var totalBytesRead: Long = 0L
            private set

        override fun read(): Int {
            val value = delegate.read()
            if (value >= 0) {
                totalBytesRead += 1L
                if (totalBytesRead > maxBytes) {
                    throw onLimitExceeded(maxBytes)
                }
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val remaining = maxBytes - totalBytesRead
            val maxToRead = when {
                remaining <= 0L -> 1
                remaining >= len.toLong() -> len
                else -> (remaining + 1L).toInt()
            }
            val n = delegate.read(b, off, maxToRead)
            if (n > 0) {
                totalBytesRead += n.toLong()
                if (totalBytesRead > maxBytes) {
                    throw onLimitExceeded(maxBytes)
                }
            }
            return n
        }

        override fun close() {
            delegate.close()
        }
    }

    /** Stream a complete TAR through gzip, retaining caller ownership and exact compressed count. */
    internal fun writeGzip(output: OutputStream, writeEntries: (TarWriter) -> Unit): Long {
        val counted = CountingOutputStream(output)
        // Buffer even the constructor's 10-byte gzip header so caller I/O can only fail after
        // the deflater is available for deterministic release. Both buffers are fixed-size.
        val buffered = BufferedOutputStream(counted, EXPORT_BUFFER_BYTES)
        val gzip = ExportGzipStream(buffered)
        try {
            val tar = TarWriter(gzip)
            writeEntries(tar)
            tar.finish()
            gzip.finish()
            buffered.flush()
        } finally {
            // Do not close gzip: close() would try to finish a partial archive after failure.
            gzip.release()
        }
        output.flush()
        return counted.bytesWritten
    }

    private const val EXPORT_BUFFER_BYTES = 8192

    private class CountingOutputStream(private val output: OutputStream) : OutputStream() {
        var bytesWritten = 0L
            private set

        override fun write(value: Int) {
            output.write(value)
            bytesWritten += 1L
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            output.write(bytes, offset, length)
            bytesWritten += length.toLong()
        }
    }

    private class ExportGzipStream(output: OutputStream) : GZIPOutputStream(output, EXPORT_BUFFER_BYTES) {
        fun release() {
            def.end()
        }
    }

    internal class TarWriter(private val out: OutputStream) {

        fun addDirectory(name: String) {
            writeEntry(name = name, data = ByteArray(0), typeFlag = "5")
        }

        fun add(name: String, data: ByteArray) {
            writeEntry(name = name, data = data, typeFlag = "0")
        }

        private fun writeEntry(name: String, data: ByteArray, typeFlag: String) {
            val h = ByteArray(512)
            fun put(off: Int, s: String) = s.toByteArray(Charsets.UTF_8).copyInto(h, off)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            if (nameBytes.size <= 99) {
                put(0, name)
            } else {
                val split = name.lastIndexOf('/')
                if (split in 1..154 && name.length - split - 1 <= 99) {
                    put(0, name.substring(split + 1))
                    put(345, name.substring(0, split))
                } else {
                    put(0, name.take(99))
                }
            }
            put(100, if (typeFlag == "5") "0000755\u0000" else "0000644\u0000")
            put(108, "0000000\u0000")
            put(116, "0000000\u0000")
            put(124, String.format(Locale.ROOT, "%011o\u0000", data.size))
            put(136, String.format(Locale.ROOT, "%011o\u0000", System.currentTimeMillis() / 1000L))
            put(156, typeFlag)
            put(257, "ustar\u000000")
            for (i in 148 until 156) h[i] = ' '.code.toByte()
            put(148, String.format(Locale.ROOT, "%06o\u0000 ", h.sumOf { it.toInt() and 0xFF }))
            out.write(h)
            if (data.isNotEmpty()) {
                out.write(data)
                val rem = (512 - data.size % 512) % 512
                if (rem > 0) out.write(ByteArray(rem))
            }
        }

        fun finish() {
            out.write(ByteArray(1024))
        }
    }
}
