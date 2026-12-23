package app.linkpoint.core.llsd

import java.nio.ByteBuffer
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.io.encoding.Base64

/**
 * LLSD in its binary and notation encodings. Mesh assets carry their header in one of these and
 * their geometry in zlib-compressed binary LLSD. Binary maps/arrays/strings/binaries map to the
 * same Kotlin types as [Llsd].
 */
object LlsdBinary {
    class Parsed(val value: Any?, val end: Int)

    private const val SENTINEL = "<? llsd/binary ?>"
    internal const val MAX_DEPTH = 64

    /** Parse one value starting at [start]. Detects optional `<? llsd/binary ?>` and `<? llsd/notation ?>` headers and notation payloads. */
    fun parse(data: ByteArray, start: Int = 0): Parsed {
        require(start in 0..data.size) { "LLSD start offset out of bounds: $start" }
        var pos = start
        var explicitBinary = false
        var explicitNotation = false
        // Skip an optional <? llsd/binary ?> or <? llsd/notation ?> sentinel header.
        if (data.size - pos >= 4 && data[pos].toInt() == '<'.code && data[pos + 1].toInt() == '?'.code) {
            val headerEnd = findSentinelEnd(data, pos)
            if (headerEnd >= 0) {
                val head = String(data, pos, headerEnd - pos, Charsets.US_ASCII).lowercase()
                when {
                    head.contains("llsd/binary") -> {
                        explicitBinary = true
                        pos = skipOptionalNewline(data, headerEnd)
                    }

                    head.contains("llsd/notation") -> {
                        explicitNotation = true
                        pos = skipOptionalNewline(data, headerEnd)
                    }
                }
            } else {
                val probe = String(data, pos, minOf(32, data.size - pos), Charsets.US_ASCII).lowercase()
                if (probe.contains("llsd/binary") || probe.contains("llsd/notation")) {
                    throw IllegalArgumentException("Unterminated LLSD header")
                }
            }
        }
        require(pos < data.size) { "Empty LLSD" }
        val notation = explicitNotation || (!explicitBinary && isHeaderlessNotation(data, pos))
        return if (notation) {
            LlsdNotation(data, pos).parseTop()
        } else {
            val buf = ByteBuffer.wrap(data) // big-endian by default
            buf.position(pos)
            val v = try {
                read(buf)
            } catch (e: java.nio.BufferUnderflowException) {
                throw IllegalArgumentException("Truncated LLSD", e)
            }
            Parsed(v, buf.position())
        }
    }

    private fun findSentinelEnd(data: ByteArray, start: Int): Int {
        val limit = minOf(data.size - 1, start + 64)
        for (i in start + 2 until limit) {
            if (data[i].toInt() == '?'.code && data[i + 1].toInt() == '>'.code) {
                return i + 2
            }
        }
        return -1
    }

    private fun skipOptionalNewline(data: ByteArray, pos: Int): Int {
        var next = pos
        if (next < data.size && data[next].toInt() == '\r'.code) next++
        if (next < data.size && data[next].toInt() == '\n'.code) next++
        return next
    }

    private fun isHeaderlessNotation(data: ByteArray, pos: Int): Boolean {
        if (pos + 1 >= data.size) return false
        val first = data[pos].toInt().toChar()
        val second = data[pos + 1].toInt().toChar()
        return when (first) {
            // Notation maps open with '{' followed by whitespace, '}', or a key ('...', "...", s(N)"...");
            // binary maps open with '{' followed by a 4-byte BE count (high byte 0x00 for valid lengths).
            '{' -> second in "'\" \n\r\t}s"

            // Notation arrays open with '[' followed by whitespace, ']', or any notation value token;
            // binary arrays open with '[' followed by a 4-byte BE count (high byte 0x00 for valid lengths).
            '[' -> second in " \n\r\t]{}['\"!irtTfF10ubdsl"

            else -> false
        }
    }

    private fun read(b: ByteBuffer, depth: Int = 0): Any? {
        require(b.hasRemaining()) { "Truncated LLSD" }
        return when (val t = b.get().toInt().toChar()) {
            '!' -> null

            '1' -> true

            '0' -> false

            'i' -> b.int

            'r' -> b.double

            'u' -> {
                val msb = b.long
                val lsb = b.long
                UUID(msb, lsb)
            }

            'b' -> bytes(b, b.int)

            's', 'l' -> String(bytes(b, b.int), Charsets.UTF_8)

            'd' -> LlsdDate(b.double.toString())

            '[' -> {
                require(depth < MAX_DEPTH) { "LLSD nesting depth exceeds limit ($MAX_DEPTH)" }
                val n = b.int
                require(n in 0..1_000_000) { "Bad array length" }
                val list = ArrayList<Any?>(minOf(n, 1024))
                repeat(n) { list += read(b, depth + 1) }
                require(b.get().toInt().toChar() == ']') { "Missing ]" }
                list
            }

            '{' -> {
                require(depth < MAX_DEPTH) { "LLSD nesting depth exceeds limit ($MAX_DEPTH)" }
                val n = b.int
                require(n in 0..1_000_000) { "Bad map length" }
                val map = LinkedHashMap<String, Any?>()
                repeat(n) {
                    require(b.get().toInt().toChar() == 'k') { "Expected map key" }
                    val key = String(bytes(b, b.int), Charsets.UTF_8)
                    map[key] = read(b, depth + 1)
                }
                require(b.get().toInt().toChar() == '}') { "Missing }" }
                map
            }

            else -> throw IllegalArgumentException("Unknown LLSD type '$t'")
        }
    }

    private fun bytes(b: ByteBuffer, n: Int): ByteArray {
        require(n >= 0 && n <= b.remaining()) { "Truncated LLSD data" }
        return ByteArray(n).also { b.get(it) }
    }

    /** Serialize a Kotlin LLSD value (`null`, `Boolean`, `Number`, `String`, `UUID`, `ByteArray`, `List`, `Map`) to binary LLSD. */
    fun encode(value: Any?, includeSentinel: Boolean = false): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        if (includeSentinel) out.write("$SENTINEL\n".toByteArray(Charsets.US_ASCII))
        writeBinary(out, value)
        return out.toByteArray()
    }

    private fun writeIntBe(out: java.io.ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeLongBe(out: java.io.ByteArrayOutputStream, v: Long) {
        for (s in 56 downTo 0 step 8) out.write(((v ushr s) and 0xFF).toInt())
    }

    private fun writeBinary(out: java.io.ByteArrayOutputStream, v: Any?) {
        when (v) {
            null -> out.write('!'.code)

            is Boolean -> out.write(if (v) '1'.code else '0'.code)

            is Int -> {
                out.write('i'.code)
                writeIntBe(out, v)
            }

            is Long -> {
                out.write('i'.code)
                writeIntBe(out, v.toInt())
            }

            is Float -> {
                out.write('r'.code)
                writeLongBe(out, v.toDouble().toRawBits())
            }

            is Double -> {
                out.write('r'.code)
                writeLongBe(out, v.toRawBits())
            }

            is UUID -> {
                out.write('u'.code)
                writeLongBe(out, v.mostSignificantBits)
                writeLongBe(out, v.leastSignificantBits)
            }

            is ByteArray -> {
                out.write('b'.code)
                writeIntBe(out, v.size)
                out.write(v)
            }

            is String -> {
                val b = v.toByteArray(Charsets.UTF_8)
                out.write('s'.code)
                writeIntBe(out, b.size)
                out.write(b)
            }

            is LlsdDate -> {
                out.write('d'.code)
                writeLongBe(out, llsdDateToEpochSeconds(v).toRawBits())
            }

            is Iterable<*> -> {
                val items = v.toList()
                out.write('['.code)
                writeIntBe(out, items.size)
                for (item in items) writeBinary(out, item)
                out.write(']'.code)
            }

            is Map<*, *> -> {
                out.write('{'.code)
                writeIntBe(out, v.size)
                for ((k, elem) in v) {
                    val kb = k.toString().toByteArray(Charsets.UTF_8)
                    out.write('k'.code)
                    writeIntBe(out, kb.size)
                    out.write(kb)
                    writeBinary(out, elem)
                }
                out.write('}'.code)
            }

            else -> throw IllegalArgumentException("Unsupported LLSD binary value: ${v::class.simpleName}")
        }
    }

    private fun llsdDateToEpochSeconds(date: LlsdDate): Double {
        val trimmed = date.iso.trim()
        if (trimmed.isEmpty()) return 0.0
        trimmed.toDoubleOrNull()?.let { return it }
        val instant = runCatching { Instant.parse(trimmed) }
            .recoverCatching { OffsetDateTime.parse(trimmed).toInstant() }
            .getOrElse { throw IllegalArgumentException("Invalid LLSD date '${date.iso}'", it) }
        return instant.epochSecond.toDouble() + instant.nano / 1_000_000_000.0
    }
}

/** A small recursive-descent parser for LLSD notation (maps, arrays, scalars). */
internal class LlsdNotation(private val d: ByteArray, private var p: Int) {
    fun parseTop(): LlsdBinary.Parsed {
        val v = value()
        return LlsdBinary.Parsed(v, p)
    }

    private fun ws() {
        while (p < d.size && d[p].toInt().toChar().isWhitespace()) p++
    }
    private fun peek(): Char {
        require(p < d.size) { "Truncated LLSD notation" }
        return d[p].toInt().toChar()
    }

    private fun value(depth: Int = 0): Any? {
        ws()
        return when (val c = peek()) {
            '!' -> {
                p++
                null
            }

            '{' -> {
                require(depth < LlsdBinary.MAX_DEPTH) { "LLSD nesting depth exceeds limit (${LlsdBinary.MAX_DEPTH})" }
                p++
                val m = LinkedHashMap<String, Any?>()
                ws()
                while (peek() != '}') {
                    val k = mapKey()
                    ws()
                    require(peek() == ':') { "Expected ':' in notation map" }
                    p++
                    m[k] = value(depth + 1)
                    ws()
                    if (peek() == ',') {
                        p++
                        ws()
                    }
                }
                p++
                m
            }

            '[' -> {
                require(depth < LlsdBinary.MAX_DEPTH) { "LLSD nesting depth exceeds limit (${LlsdBinary.MAX_DEPTH})" }
                p++
                val l = ArrayList<Any?>()
                ws()
                while (peek() != ']') {
                    l += value(depth + 1)
                    ws()
                    if (peek() == ',') {
                        p++
                        ws()
                    }
                }
                p++
                l
            }

            '\'', '"' -> scalarString()

            's' -> rawSizedString()

            'd' -> {
                p++
                LlsdDate(scalarString())
            }

            'l' -> {
                p++
                scalarString()
            }

            'i' -> {
                p++
                number().toLong().toInt()
            }

            'r' -> {
                p++
                number().toDouble()
            }

            't', 'T' -> {
                word()
                true
            }

            'f', 'F' -> {
                word()
                false
            }

            '1' -> {
                p++
                true
            }

            '0' -> {
                p++
                false
            }

            'u' -> {
                p++
                require(d.size - p >= 36) { "Truncated LLSD UUID" }
                java.util.UUID.fromString(String(d, p, 36, Charsets.US_ASCII)).also { p += 36 }
            }

            'b' -> {
                p++
                if (peek() == '(') {
                    p++
                    val n = number().toInt()
                    require(peek() == ')') { "Expected ')'" }
                    p++
                    require(peek() == '"') { "Expected '\"'" }
                    p++
                    require(n >= 0 && n <= d.size - p) { "Truncated binary" }
                    val out = d.copyOfRange(p, p + n)
                    p += n
                    require(peek() == '"') { "Expected closing '\"'" }
                    p++
                    out
                } else {
                    val base = number()
                    val encoded = scalarString()
                    when (base) {
                        "64" -> Base64.Mime.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded.trim())
                        "16" -> decodeHex(encoded)
                        else -> throw IllegalArgumentException("Unsupported base-encoded binary in notation: b$base")
                    }
                }
            }

            else -> throw IllegalArgumentException("Unexpected '$c' in LLSD notation")
        }
    }

    private fun word() {
        while (p < d.size && d[p].toInt().toChar().isLetter()) p++
    }

    private fun number(): String {
        val s = p
        while (p < d.size && d[p].toInt().toChar().let { it.isDigit() || it in "+-.eE" }) p++
        return String(d, s, p - s, Charsets.US_ASCII)
    }

    private fun mapKey(): String = if (peek() == 's') rawSizedString() else scalarString()

    private fun rawSizedString(): String {
        require(peek() == 's') { "Expected 's'" }
        p++
        require(peek() == '(') { "Expected '(' after 's'" }
        p++
        val n = number().toInt()
        require(peek() == ')') { "Expected ')' in raw string" }
        p++
        val q = peek()
        require(q == '"' || q == '\'') { "Expected quote in raw string" }
        p++
        require(n >= 0 && n <= d.size - p) { "Truncated raw string" }
        val out = String(d, p, n, Charsets.UTF_8)
        p += n
        require(peek() == q) { "Expected closing '$q' in raw string" }
        p++
        return out
    }

    private fun decodeHex(raw: String): ByteArray {
        val hex = buildString(raw.length) {
            for (ch in raw) {
                if (!ch.isWhitespace()) append(ch)
            }
        }
        require(hex.length % 2 == 0) { "Odd-length hex binary literal in LLSD notation" }
        return ByteArray(hex.length / 2) { idx ->
            val hi = Character.digit(hex[idx * 2], 16)
            val lo = Character.digit(hex[idx * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex digit in LLSD notation binary literal" }
            ((hi shl 4) or lo).toByte()
        }
    }

    private fun scalarString(): String {
        val q = peek()
        p++
        val sb = StringBuilder()
        while (true) {
            val c = peek()
            if (c == q) {
                p++
                break
            }
            if (c == '\\') {
                p++
                sb.append(peek())
                p++
            } else {
                sb.append(c)
                p++
            }
        }
        return sb.toString()
    }
}
