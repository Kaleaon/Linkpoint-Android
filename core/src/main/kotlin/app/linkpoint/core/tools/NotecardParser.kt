package app.linkpoint.core.tools

/**
 * Pure-Kotlin parser for Second Life Notecard assets (`AssetType = 7`).
 *
 * Official SL notecards use the `Linden text version 2` container framing
 * `LLEmbeddedItems version 1` and `Text length <N>` followed by `<N>` UTF-8 bytes
 * of body text. Also handles plain-text notecards from OpenSim grids gracefully.
 */
object NotecardParser {
    private val embeddedTextLenRegex = Regex("""(?m)^Text length (\d+)\r?\n""")
    private val urlRegex = Regex("""(?:secondlife://[^\s<>"']+|hop://[^\s<>"']+|https?://maps\.secondlife\.com/secondlife/[^\s<>"']+)""", RegexOption.IGNORE_CASE)

    fun parseText(rawBytes: ByteArray): String {
        if (rawBytes.isEmpty()) return ""
        val raw = rawBytes.toString(Charsets.UTF_8).trimStart()
        if (!raw.startsWith("Linden text version", ignoreCase = true)) {
            return raw.trimEnd('\u0000')
        }
        val m = embeddedTextLenRegex.find(raw)
        if (m != null) {
            val len = m.groupValues[1].toIntOrNull() ?: 0
            val startIdx = m.range.last + 1
            if (startIdx < raw.length) {
                val afterHeader = raw.substring(startIdx)
                val body = if (len > 0) {
                    val utf8 = afterHeader.toByteArray(Charsets.UTF_8)
                    val sliceLen = minOf(len, utf8.size)
                    String(utf8, 0, sliceLen, Charsets.UTF_8)
                } else {
                    afterHeader.substringBeforeLast("\n}")
                }
                return body.trimEnd('\u0000')
            }
        }
        return raw.trimEnd('\u0000')
    }

    /** Extract distinct SLurl destinations embedded inside notecard body text. */
    fun extractSlurls(text: String): List<SlurlDestination> =
        urlRegex.findAll(text)
            .mapNotNull { SlurlParser.parseUrl(it.value.trimEnd('.', ',', ')', ']')) }
            .distinct()
            .toList()
}
