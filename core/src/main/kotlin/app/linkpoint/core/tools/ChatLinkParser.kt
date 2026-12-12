package app.linkpoint.core.tools

import app.linkpoint.core.model.LoadUrlValidationResult
import app.linkpoint.core.model.LoadUrlValidator

/** Classification of a clickable link detected inside a chat message. */
enum class ChatLinkKind {
    SLURL,
    WEB,
}

/**
 * One detected clickable span inside a chat message body.
 *
 * [start] and [endExclusive] index into the original message text after trimming any trailing
 * sentence punctuation (`.`, `,`, `)`, `]`, `!`, `?`, etc.) so punctuation stays plain text.
 */
data class ChatLinkSpan(
    val start: Int,
    val endExclusive: Int,
    val rawText: String,
    val url: String,
    val kind: ChatLinkKind,
    val slurl: SlurlDestination? = null,
)

/**
 * Pure-Kotlin inline link detector for Second Life chat messages.
 *
 * Detects:
 * - Explicit SLURL schemes (`secondlife://`, `sl://`, `hop://`)
 * - Web SLURL hosts (`maps.secondlife.com/secondlife/...`, `(www.)slurl.com/secondlife/...`),
 *   with or without an `http(s)://` prefix
 * - Standard `http://` and `https://` web links validated via [LoadUrlValidator]
 *
 * All SLURL candidates are parsed through [SlurlParser.parseUrl] so chat links and external
 * deep links share one parser.
 */
object ChatLinkParser {
    private val CANDIDATE_REGEX = Regex(
        """(?i)(?:(?:secondlife|sl|hop|https?)://\S+|(?<=^|[\s(\[<"'])(?:maps\.secondlife\.com|(?:www\.)?slurl\.com)/secondlife/\S+)""",
    )

    private val ALWAYS_TRIM_TRAILING = setOf('.', ',', '!', '?', ';', ':', '>', '"', '\'')

    fun parse(text: String): List<ChatLinkSpan> {
        if (text.isEmpty()) return emptyList()
        val spans = ArrayList<ChatLinkSpan>()
        for (match in CANDIDATE_REGEX.findAll(text)) {
            val start = match.range.first
            val rawCandidate = match.value
            val trimmed = trimTrailingPunctuation(rawCandidate)
            if (trimmed.isEmpty()) continue
            val endExclusive = start + trimmed.length
            val normalizedUrl = if (trimmed.contains("://")) trimmed else "https://$trimmed"

            val slurl = SlurlParser.parseUrl(normalizedUrl)
            if (slurl != null) {
                spans.add(
                    ChatLinkSpan(
                        start = start,
                        endExclusive = endExclusive,
                        rawText = trimmed,
                        url = normalizedUrl,
                        kind = ChatLinkKind.SLURL,
                        slurl = slurl,
                    ),
                )
                continue
            }

            if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                val validation = LoadUrlValidator.validate(trimmed)
                if (validation is LoadUrlValidationResult.Valid) {
                    spans.add(
                        ChatLinkSpan(
                            start = start,
                            endExclusive = endExclusive,
                            rawText = trimmed,
                            url = validation.url,
                            kind = ChatLinkKind.WEB,
                            slurl = null,
                        ),
                    )
                }
            }
        }
        return spans
    }

    private fun trimTrailingPunctuation(candidate: String): String {
        var end = candidate.length
        while (end > 0) {
            val last = candidate[end - 1]
            val shouldTrim = when {
                last in ALWAYS_TRIM_TRAILING -> true
                last == ')' -> countChar(candidate, end, ')') > countChar(candidate, end, '(')
                last == ']' -> countChar(candidate, end, ']') > countChar(candidate, end, '[')
                else -> false
            }
            if (!shouldTrim) break
            end--
        }
        return candidate.substring(0, end)
    }

    private fun countChar(value: String, endExclusive: Int, target: Char): Int {
        var count = 0
        for (i in 0 until endExclusive) {
            if (value[i] == target) count++
        }
        return count
    }
}
