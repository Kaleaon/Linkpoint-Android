package app.linkpoint.core.lsl

/**
 * Lossless Firestorm-compatible `//start_unprocessed_text` / `//end_unprocessed_text`
 * round-trip codec.
 *
 * When a script is preprocessed and saved, Firestorm embeds the original unprocessed source
 * inside a commented header block so reopening the script in Firestorm or Linkpoint-Android
 * restores the original directives, macros, `switch()` statements, and lazy lists without loss.
 */
object LslUnprocessedBlockCodec {
    const val START_MARKER: String = "//start_unprocessed_text"
    const val END_MARKER: String = "//end_unprocessed_text"
    const val VERSION_MARKER: String = "//nfo_preprocessor_version 0"
    const val PROGRAM_START_MARKER: String = "//program_start"

    private const val COMMENT_OPEN: String = "/*"
    private const val COMMENT_CLOSE: String = "*/"
    private const val LINE_COMMENT_PREFIX: String = "//*"

    /**
     * Extract the embedded unprocessed source if [rawScript] starts with or contains a
     * Firestorm `//start_unprocessed_text` ... `//end_unprocessed_text` block.
     *
     * Supports both:
     * - Block-comment format (with escaped star-slash sequences)
     * - Per-line Firestorm format (lines prefixed with slash-slash-star)
     */
    fun decode(rawScript: String): DecodedLslScript {
        val normalized = rawScript.replace("\r\n", "\n").replace("\r", "\n")
        val startIdx = findMarkerLineIndex(normalized, START_MARKER)
            ?: return DecodedLslScript(unprocessedSource = rawScript, hasUnprocessedBlock = false)
        val afterStartLineEnd = normalized.indexOf('\n', startIdx)
        if (afterStartLineEnd < 0) {
            return DecodedLslScript(unprocessedSource = rawScript, hasUnprocessedBlock = false)
        }
        val bodyStart = afterStartLineEnd + 1
        val endIdx = findMarkerLineIndex(normalized, END_MARKER, fromIndex = bodyStart)
            ?: return DecodedLslScript(unprocessedSource = rawScript, hasUnprocessedBlock = false)

        val rawBlock = normalized.substring(bodyStart, endIdx).removeSuffix("\n")
        val decoded = decodeBlockPayload(rawBlock)
        return DecodedLslScript(
            unprocessedSource = decoded,
            hasUnprocessedBlock = true,
        )
    }

    /**
     * Wrap [unprocessedSource] and [preprocessedCode] in Firestorm's `//start_unprocessed_text`
     * envelope so the simulator compiles [preprocessedCode] while preserving [unprocessedSource]
     * inside a valid LSL block comment.
     */
    fun encode(unprocessedSource: String, preprocessedCode: String): String {
        val normalizedSource = unprocessedSource.replace("\r\n", "\n").replace("\r", "\n")
        val normalizedCode = preprocessedCode.replace("\r\n", "\n").replace("\r", "\n")
        val escaped = escapeBlockCommentBody(normalizedSource)
        return buildString(escaped.length + normalizedCode.length + 128) {
            append(START_MARKER).append('\n')
            append(COMMENT_OPEN).append(escaped).append(COMMENT_CLOSE).append('\n')
            append(END_MARKER).append('\n')
            append(VERSION_MARKER).append('\n')
            append(PROGRAM_START_MARKER).append('\n')
            append(normalizedCode)
        }
    }

    /** Returns true when [rawScript] contains both Firestorm unprocessed-text markers. */
    fun hasUnprocessedBlock(rawScript: String): Boolean {
        val normalized = rawScript.replace("\r\n", "\n").replace("\r", "\n")
        val startIdx = findMarkerLineIndex(normalized, START_MARKER) ?: return false
        val afterStartLineEnd = normalized.indexOf('\n', startIdx)
        if (afterStartLineEnd < 0) return false
        return findMarkerLineIndex(normalized, END_MARKER, fromIndex = afterStartLineEnd + 1) != null
    }

    private fun findMarkerLineIndex(text: String, marker: String, fromIndex: Int = 0): Int? {
        var idx = fromIndex
        while (idx <= text.length) {
            val lineEnd = text.indexOf('\n', idx).let { if (it < 0) text.length else it }
            val line = text.substring(idx, lineEnd).trimEnd()
            if (line == marker) {
                return idx
            }
            if (lineEnd >= text.length) break
            idx = lineEnd + 1
        }
        return null
    }

    private fun decodeBlockPayload(rawBlock: String): String {
        if (rawBlock.startsWith(COMMENT_OPEN) && rawBlock.endsWith(COMMENT_CLOSE) && rawBlock.length >= 4) {
            val inner = rawBlock.substring(COMMENT_OPEN.length, rawBlock.length - COMMENT_CLOSE.length)
            return unescapeBlockCommentBody(inner)
        }
        val lines = rawBlock.split('\n')
        if (lines.all { it.startsWith(LINE_COMMENT_PREFIX) || it.isEmpty() }) {
            return lines.joinToString("\n") { line ->
                if (line.startsWith(LINE_COMMENT_PREFIX)) {
                    line.removePrefix(LINE_COMMENT_PREFIX)
                } else {
                    line
                }
            }
        }
        return rawBlock
    }

    /**
     * Escape any block-comment close sequences (`*` + `/`) inside the block comment reversibly:
     * - `*` followed by `k` backslashes (`k >= 0`) and `/` becomes `*` + `k + 1` backslashes + `/`.
     * This guarantees no literal block-comment terminator appears in the output while remaining 100% lossless on decode.
     */
    private fun escapeBlockCommentBody(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '*') {
                var j = i + 1
                while (j < text.length && text[j] == '\\') {
                    j++
                }
                if (j < text.length && text[j] == '/') {
                    out.append('*')
                    repeat(j - i) { out.append('\\') }
                    out.append('/')
                    i = j + 1
                    continue
                }
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }

    /** Reverse [escapeBlockCommentBody] by removing one backslash from `*\\.../` sequences. */
    private fun unescapeBlockCommentBody(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            if (text[i] == '*') {
                var j = i + 1
                while (j < text.length && text[j] == '\\') {
                    j++
                }
                val slashCount = j - (i + 1)
                if (slashCount > 0 && j < text.length && text[j] == '/') {
                    out.append('*')
                    repeat(slashCount - 1) { out.append('\\') }
                    out.append('/')
                    i = j + 1
                    continue
                }
            }
            out.append(text[i])
            i++
        }
        return out.toString()
    }
}
