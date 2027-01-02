package app.linkpoint.viewer.data

/**
 * Shared escaping/unescaping helpers for line-oriented pipe- and tab-delimited persistence codecs
 * in `viewer-data`.
 */
internal object DelimitedTextCodec {
    fun escapePipeSingleLine(s: String, stripCr: Boolean = true): String {
        val escaped = s.replace("\\", "\\\\").replace("|", "\\p")
        return if (stripCr) {
            escaped.replace("\r", "").replace("\n", "")
        } else {
            escaped.replace("\n", "")
        }
    }

    fun unescapePipeSingleLine(s: String): String = unescape(s) { next ->
        when (next) {
            '\\' -> '\\'
            'p' -> '|'
            else -> next
        }
    }

    fun escapePipeMultiline(s: String): String = s.replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace("\r", "")
        .replace("\n", "\\n")

    fun unescapePipeMultiline(s: String): String = unescape(s) { next ->
        when (next) {
            '\\' -> '\\'
            'p' -> '|'
            'n' -> '\n'
            else -> next
        }
    }

    fun escapeTabMultiline(s: String): String = s.replace("\\", "\\\\")
        .replace("\t", "\\t")
        .replace("\n", "\\n")
        .replace("\r", "")

    fun unescapeTabMultiline(s: String): String = unescape(s) { next ->
        when (next) {
            '\\' -> '\\'
            't' -> '\t'
            'n' -> '\n'
            else -> next
        }
    }

    private inline fun unescape(s: String, decodeEscape: (Char) -> Char): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                sb.append(decodeEscape(s[i + 1]))
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
