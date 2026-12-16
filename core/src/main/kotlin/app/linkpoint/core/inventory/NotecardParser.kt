package app.linkpoint.core.inventory

/**
 * Parsed representation of a Second Life / OpenSim notecard asset (`AT_NOTECARD = 7`),
 * preserving the raw `LLEmbeddedItems` block verbatim so text edits never drop embedded inventory items.
 */
data class ParsedNotecard(
    val bodyText: String,
    val embeddedItemsBlock: ByteArray? = null,
    val embeddedItemCount: Int = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedNotecard) return false
        if (bodyText != other.bodyText) return false
        if (embeddedItemCount != other.embeddedItemCount) return false
        if (embeddedItemsBlock != null) {
            if (other.embeddedItemsBlock == null) return false
            if (!embeddedItemsBlock.contentEquals(other.embeddedItemsBlock)) return false
        } else if (other.embeddedItemsBlock != null) {
            return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = bodyText.hashCode()
        result = 31 * result + (embeddedItemsBlock?.contentHashCode() ?: 0)
        result = 31 * result + embeddedItemCount
        return result
    }
}

/**
 * Decodes Second Life / OpenSim notecard assets (`AT_NOTECARD = 7`).
 *
 * Official `LLNotecard::importStream` wire format (`llnotecard.cpp`):
 * ```
 * Linden text version 2
 * {
 * LLEmbeddedItems version 1
 * {
 * count 0
 * }
 * Text length <byte_count>
 * <byte_count UTF-8 bytes>}
 * ```
 * Notice `Text length` specifies the UTF-8 **byte** length of the body, not UTF-16 code units.
 * If the asset is raw UTF-8 text without a `Linden text version` header (e.g. a custom OpenSim
 * text asset), the full UTF-8 string is returned directly.
 */
object NotecardParser {
    private val HEADER_PREFIX = "Linden text version ".toByteArray(Charsets.US_ASCII)
    private val EMBEDDED_ITEMS_PREFIX = "LLEmbeddedItems ".toByteArray(Charsets.US_ASCII)
    private val COUNT_PREFIX = "count ".toByteArray(Charsets.US_ASCII)
    private val TEXT_LENGTH_MARKER = "Text length ".toByteArray(Charsets.US_ASCII)
    private val NAME_FIELD = "name".toByteArray(Charsets.US_ASCII)
    private val DESC_FIELD = "desc".toByteArray(Charsets.US_ASCII)

    fun parse(assetBytes: ByteArray): ParsedNotecard {
        if (assetBytes.isEmpty()) return ParsedNotecard(bodyText = "")
        val startOffset = skipUtf8Bom(assetBytes)
        val headerStart = skipHorizontalWhitespace(assetBytes, startOffset, assetBytes.size)
        if (!startsWithAt(assetBytes, headerStart, HEADER_PREFIX)) {
            return ParsedNotecard(
                bodyText = decodeCleanUtf8(assetBytes, startOffset, assetBytes.size - startOffset),
            )
        }

        // Scan line-by-line in raw bytes for the outer `LLEmbeddedItems` block and `Text length <N>`
        // header so multi-byte UTF-8 inside embedded item names or body text never skews byte offsets.
        var cursor = startOffset
        var braceDepth = 0
        var embeddedStart = -1
        var embeddedEnd = -1
        var embeddedCount = 0
        var inEmbeddedBlock = false
        var embeddedBlockOpened = false

        while (cursor < assetBytes.size) {
            val lineEnd = indexOfByte(assetBytes, '\n'.code.toByte(), cursor)
            val contentEnd = when {
                lineEnd == -1 -> assetBytes.size
                lineEnd > cursor && assetBytes[lineEnd - 1] == '\r'.code.toByte() -> lineEnd - 1
                else -> lineEnd
            }
            val trimmedStart = skipHorizontalWhitespace(assetBytes, cursor, contentEnd)
            val trimmedEnd = trimTrailingHorizontalWhitespace(assetBytes, trimmedStart, contentEnd)
            // Ignore pipe-terminated free-text `name` and `desc` lines inside `LLEmbeddedItems`
            // so arbitrary user text (braces, `count`, `Text length`, etc.) never affects block
            // boundary tracking.
            val isFreeTextField = inEmbeddedBlock &&
                isPipeTerminatedFreeTextLine(assetBytes, trimmedStart, trimmedEnd)
            if (!isFreeTextField) {
                // Outer notecard block is braceDepth == 1 (`Linden text version N` followed by `{`).
                // Embedded items live at braceDepth >= 2, so checking braceDepth <= 1 avoids mistaking
                // an embedded item's fields for the outer `Text length` header.
                if (braceDepth <= 1 && startsWithAt(assetBytes, trimmedStart, TEXT_LENGTH_MARKER, trimmedEnd)) {
                    val lengthStr = String(
                        assetBytes,
                        trimmedStart + TEXT_LENGTH_MARKER.size,
                        trimmedEnd - (trimmedStart + TEXT_LENGTH_MARKER.size),
                        Charsets.US_ASCII,
                    ).trim()
                    val byteLength = lengthStr.toIntOrNull()
                    if (byteLength != null && lineEnd != -1) {
                        val bodyStart = lineEnd + 1
                        val safeLen = byteLength.coerceAtLeast(0).coerceAtMost(assetBytes.size - bodyStart)
                        val embeddedBlock = if (embeddedStart >= 0 && embeddedEnd > embeddedStart) {
                            assetBytes.copyOfRange(embeddedStart, embeddedEnd)
                        } else {
                            null
                        }
                        return ParsedNotecard(
                            bodyText = decodeCleanUtf8(assetBytes, bodyStart, safeLen),
                            embeddedItemsBlock = embeddedBlock,
                            embeddedItemCount = if (embeddedBlock != null) embeddedCount else 0,
                        )
                    }
                } else if (
                    braceDepth == 1 &&
                    !inEmbeddedBlock &&
                    embeddedStart == -1 &&
                    startsWithAt(assetBytes, trimmedStart, EMBEDDED_ITEMS_PREFIX, trimmedEnd)
                ) {
                    embeddedStart = trimmedStart
                    inEmbeddedBlock = true
                    embeddedBlockOpened = false
                } else if (
                    inEmbeddedBlock &&
                    embeddedBlockOpened &&
                    braceDepth == 2 &&
                    startsWithAt(assetBytes, trimmedStart, COUNT_PREFIX, trimmedEnd)
                ) {
                    val countStr = String(
                        assetBytes,
                        trimmedStart + COUNT_PREFIX.size,
                        trimmedEnd - (trimmedStart + COUNT_PREFIX.size),
                        Charsets.US_ASCII,
                    ).trim()
                    embeddedCount = countStr.toIntOrNull()?.coerceAtLeast(0) ?: 0
                }

                // Track `{` and `}` depth only on structural brace lines (lines whose trimmed
                // content is a single `{` or `}`), never on arbitrary bytes inside header fields.
                if (trimmedEnd - trimmedStart == 1) {
                    when (assetBytes[trimmedStart]) {
                        '{'.code.toByte() -> {
                            braceDepth++
                            if (inEmbeddedBlock && !embeddedBlockOpened && braceDepth == 2) {
                                embeddedBlockOpened = true
                            }
                        }

                        '}'.code.toByte() -> {
                            if (braceDepth > 0) braceDepth--
                            if (inEmbeddedBlock && embeddedBlockOpened && braceDepth == 1) {
                                embeddedEnd = trimmedStart + 1
                                inEmbeddedBlock = false
                            }
                        }
                    }
                }
            }
            if (lineEnd == -1) break
            cursor = lineEnd + 1
        }

        return ParsedNotecard(
            bodyText = decodeCleanUtf8(assetBytes, startOffset, assetBytes.size - startOffset),
        )
    }

    fun extractBodyText(assetBytes: ByteArray): String = parse(assetBytes).bodyText

    /** True when [assetBytes] already starts with a `Linden text version ` header (after optional BOM/whitespace). */
    fun isLindenNotecard(assetBytes: ByteArray): Boolean {
        if (assetBytes.isEmpty()) return false
        val startOffset = skipUtf8Bom(assetBytes)
        val headerStart = skipHorizontalWhitespace(assetBytes, startOffset, assetBytes.size)
        return startsWithAt(assetBytes, headerStart, HEADER_PREFIX)
    }

    /**
     * Ensures [assetBytes] is wrapped in `Linden text version 2` format before grid upload.
     * Already-wrapped Linden notecards are returned unchanged; plain UTF-8 text is encoded via
     * [encodeLindenNotecard].
     */
    fun ensureLindenNotecard(assetBytes: ByteArray): ByteArray {
        if (isLindenNotecard(assetBytes)) return assetBytes
        val startOffset = skipUtf8Bom(assetBytes)
        val plainText = decodeCleanUtf8(assetBytes, startOffset, assetBytes.size - startOffset)
        return encodeLindenNotecard(plainText)
    }

    /**
     * Encodes a plain UTF-8 string into a standard `Linden text version 2` notecard payload.
     * When [embeddedItemsBlock] is provided and non-empty, its raw bytes are written verbatim
     * before `Text length` instead of an empty `count 0` block.
     */
    fun encodeLindenNotecard(
        bodyText: String,
        embeddedItemsBlock: ByteArray? = null,
    ): ByteArray {
        val utf8Body = bodyText.toByteArray(Charsets.UTF_8)
        val prefix = "Linden text version 2\n{\n".toByteArray(Charsets.US_ASCII)
        val embedded = if (embeddedItemsBlock != null && embeddedItemsBlock.isNotEmpty()) {
            if (embeddedItemsBlock.last() == '\n'.code.toByte()) {
                embeddedItemsBlock
            } else {
                embeddedItemsBlock + byteArrayOf('\n'.code.toByte())
            }
        } else {
            "LLEmbeddedItems version 1\n{\ncount 0\n}\n".toByteArray(Charsets.US_ASCII)
        }
        val textLengthLine = "Text length ${utf8Body.size}\n".toByteArray(Charsets.US_ASCII)
        val trailer = "\n}\n".toByteArray(Charsets.US_ASCII)
        return prefix + embedded + textLengthLine + utf8Body + trailer
    }

    private fun decodeCleanUtf8(bytes: ByteArray, offset: Int, length: Int): String {
        if (length <= 0) return ""
        // Strip trailing NUL terminator if present in legacy assets.
        var actualLen = length
        while (actualLen > 0 && bytes[offset + actualLen - 1] == 0.toByte()) {
            actualLen--
        }
        return String(bytes, offset, actualLen, Charsets.UTF_8).replace("\r\n", "\n")
    }

    private fun skipUtf8Bom(bytes: ByteArray): Int = if (bytes.size >= 3 &&
        bytes[0] == 0xEF.toByte() &&
        bytes[1] == 0xBB.toByte() &&
        bytes[2] == 0xBF.toByte()
    ) {
        3
    } else {
        0
    }

    private fun skipHorizontalWhitespace(bytes: ByteArray, from: Int, to: Int): Int {
        var i = from
        while (i < to && (bytes[i] == ' '.code.toByte() || bytes[i] == '\t'.code.toByte())) i++
        return i
    }

    private fun trimTrailingHorizontalWhitespace(bytes: ByteArray, from: Int, to: Int): Int {
        var i = to
        while (i > from && (bytes[i - 1] == ' '.code.toByte() || bytes[i - 1] == '\t'.code.toByte())) i--
        return i
    }

    private fun isPipeTerminatedFreeTextLine(bytes: ByteArray, start: Int, end: Int): Boolean {
        if (end <= start || bytes[end - 1] != '|'.code.toByte()) return false
        return startsWithFreeTextField(bytes, start, end, NAME_FIELD) ||
            startsWithFreeTextField(bytes, start, end, DESC_FIELD)
    }

    private fun startsWithFreeTextField(bytes: ByteArray, start: Int, end: Int, field: ByteArray): Boolean {
        if (!startsWithAt(bytes, start, field, end)) return false
        val afterField = start + field.size
        if (afterField >= end) return false
        val sep = bytes[afterField]
        return sep == ' '.code.toByte() || sep == '\t'.code.toByte() || sep == '|'.code.toByte()
    }

    private fun indexOfByte(bytes: ByteArray, target: Byte, from: Int): Int {
        for (i in from until bytes.size) {
            if (bytes[i] == target) return i
        }
        return -1
    }

    private fun startsWithAt(bytes: ByteArray, offset: Int, prefix: ByteArray, limit: Int = bytes.size): Boolean {
        if (offset < 0 || offset + prefix.size > limit) return false
        for (i in prefix.indices) {
            if (bytes[offset + i] != prefix[i]) return false
        }
        return true
    }
}
