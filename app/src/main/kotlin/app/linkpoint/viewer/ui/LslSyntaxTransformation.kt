package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.viewer.theme.LinkpointColors

internal class LslSyntaxSpanCache {
    private var cachedLanguage: ScriptLanguage? = null
    private var cachedText: String? = null
    private var cachedKeywordColor: Color = Color.Unspecified
    private var cachedEventColor: Color = Color.Unspecified
    private var cachedBuiltinColor: Color = Color.Unspecified
    private var cachedStringColor: Color = Color.Unspecified
    private var cachedCommentColor: Color = Color.Unspecified
    private var cachedSpans: List<AnnotatedString.Range<SpanStyle>> = emptyList()

    internal var lexCount: Int = 0
        private set

    fun getOrLex(
        language: ScriptLanguage = ScriptLanguage.LSL,
        raw: String,
        keywordColor: Color,
        eventColor: Color,
        builtinColor: Color,
        stringColor: Color,
        commentColor: Color,
        keywordStyle: SpanStyle,
        eventStyle: SpanStyle,
        builtinStyle: SpanStyle,
        stringStyle: SpanStyle,
        commentStyle: SpanStyle,
    ): List<AnnotatedString.Range<SpanStyle>> {
        if (cachedLanguage == language &&
            cachedText == raw &&
            cachedKeywordColor == keywordColor &&
            cachedEventColor == eventColor &&
            cachedBuiltinColor == builtinColor &&
            cachedStringColor == stringColor &&
            cachedCommentColor == commentColor
        ) {
            return cachedSpans
        }
        lexCount++
        val spans = LslSyntaxTransformation.lexSyntaxSpans(
            language = language,
            raw = raw,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        cachedLanguage = language
        cachedText = raw
        cachedKeywordColor = keywordColor
        cachedEventColor = eventColor
        cachedBuiltinColor = builtinColor
        cachedStringColor = stringColor
        cachedCommentColor = commentColor
        cachedSpans = spans
        return spans
    }
}

internal class LslSyntaxTransformation(
    private val language: ScriptLanguage = ScriptLanguage.LSL,
    internal val keywordColor: Color,
    internal val eventColor: Color,
    internal val builtinColor: Color,
    internal val stringColor: Color,
    internal val commentColor: Color,
    private val matchRanges: List<IntRange> = emptyList(),
    private val activeMatchIndex: Int = -1,
    internal val matchHighlightColor: Color = Color.Unspecified,
    internal val activeMatchHighlightColor: Color = Color.Unspecified,
    internal val matchTextColor: Color = Color.Unspecified,
    internal val activeMatchTextColor: Color = Color.Unspecified,
    private val warningUnderlineRanges: List<IntRange> = emptyList(),
    private val syntaxCache: LslSyntaxSpanCache = LslSyntaxSpanCache(),
) : VisualTransformation {
    private val commentStyle = SpanStyle(color = commentColor)
    private val stringStyle = SpanStyle(color = stringColor)
    private val keywordStyle = SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)
    private val eventStyle = SpanStyle(color = eventColor, fontWeight = FontWeight.SemiBold)
    private val builtinStyle = SpanStyle(color = builtinColor)
    private val warningUnderlineStyle = SpanStyle(textDecoration = TextDecoration.Underline)
    private val matchHighlightStyle = if (matchHighlightColor != Color.Unspecified) {
        SpanStyle(color = matchTextColor, background = matchHighlightColor)
    } else {
        null
    }
    private val activeMatchHighlightStyle = if (activeMatchHighlightColor != Color.Unspecified) {
        SpanStyle(color = activeMatchTextColor, background = activeMatchHighlightColor)
    } else {
        null
    }

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val baseSpans = syntaxCache.getOrLex(
            language = language,
            raw = raw,
            keywordColor = keywordColor,
            eventColor = eventColor,
            builtinColor = builtinColor,
            stringColor = stringColor,
            commentColor = commentColor,
            keywordStyle = keywordStyle,
            eventStyle = eventStyle,
            builtinStyle = builtinStyle,
            stringStyle = stringStyle,
            commentStyle = commentStyle,
        )
        val hasMatches = matchRanges.isNotEmpty() && (matchHighlightStyle != null || activeMatchHighlightStyle != null)
        if (!hasMatches && warningUnderlineRanges.isEmpty()) {
            return TransformedText(
                AnnotatedString(text = raw, spanStyles = baseSpans),
                OffsetMapping.Identity,
            )
        }
        val allSpans = ArrayList<AnnotatedString.Range<SpanStyle>>(
            baseSpans.size + warningUnderlineRanges.size + matchRanges.size,
        )
        allSpans.addAll(baseSpans)
        warningUnderlineRanges.forEach { range ->
            val start = range.first.coerceIn(0, raw.length)
            val end = (range.last + 1).coerceIn(start, raw.length)
            if (start < end) {
                allSpans.add(AnnotatedString.Range(item = warningUnderlineStyle, start = start, end = end))
            }
        }
        if (hasMatches) {
            matchRanges.forEachIndexed { index, range ->
                val start = range.first.coerceIn(0, raw.length)
                val end = (range.last + 1).coerceIn(start, raw.length)
                if (start < end) {
                    val style = if (index == activeMatchIndex && activeMatchHighlightStyle != null) {
                        activeMatchHighlightStyle
                    } else {
                        matchHighlightStyle
                    }
                    if (style != null) {
                        allSpans.add(AnnotatedString.Range(item = style, start = start, end = end))
                    }
                }
            }
        }
        return TransformedText(
            AnnotatedString(text = raw, spanStyles = allSpans),
            OffsetMapping.Identity,
        )
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LslSyntaxTransformation) return false
        return language == other.language &&
            keywordColor == other.keywordColor &&
            eventColor == other.eventColor &&
            builtinColor == other.builtinColor &&
            stringColor == other.stringColor &&
            commentColor == other.commentColor &&
            matchRanges == other.matchRanges &&
            activeMatchIndex == other.activeMatchIndex &&
            matchHighlightColor == other.matchHighlightColor &&
            activeMatchHighlightColor == other.activeMatchHighlightColor &&
            matchTextColor == other.matchTextColor &&
            activeMatchTextColor == other.activeMatchTextColor &&
            warningUnderlineRanges == other.warningUnderlineRanges
    }

    override fun hashCode(): Int {
        var result = language.hashCode()
        result = 31 * result + keywordColor.hashCode()
        result = 31 * result + eventColor.hashCode()
        result = 31 * result + builtinColor.hashCode()
        result = 31 * result + stringColor.hashCode()
        result = 31 * result + commentColor.hashCode()
        result = 31 * result + matchRanges.hashCode()
        result = 31 * result + activeMatchIndex
        result = 31 * result + matchHighlightColor.hashCode()
        result = 31 * result + activeMatchHighlightColor.hashCode()
        result = 31 * result + matchTextColor.hashCode()
        result = 31 * result + activeMatchTextColor.hashCode()
        result = 31 * result + warningUnderlineRanges.hashCode()
        return result
    }

    companion object {
        internal fun fromTheme(
            colorScheme: ColorScheme,
            linkpointColors: LinkpointColors,
            language: ScriptLanguage = ScriptLanguage.LSL,
            matchRanges: List<IntRange> = emptyList(),
            activeMatchIndex: Int = -1,
            warningUnderlineRanges: List<IntRange> = emptyList(),
            syntaxCache: LslSyntaxSpanCache = LslSyntaxSpanCache(),
        ): LslSyntaxTransformation = LslSyntaxTransformation(
            language = language,
            keywordColor = colorScheme.primary,
            eventColor = colorScheme.secondary,
            builtinColor = colorScheme.tertiary,
            stringColor = linkpointColors.ok,
            commentColor = linkpointColors.mutedOnSurface,
            matchRanges = matchRanges,
            activeMatchIndex = activeMatchIndex,
            matchHighlightColor = colorScheme.secondaryContainer,
            activeMatchHighlightColor = colorScheme.primary,
            matchTextColor = colorScheme.onSecondaryContainer,
            activeMatchTextColor = colorScheme.onPrimary,
            warningUnderlineRanges = warningUnderlineRanges,
            syntaxCache = syntaxCache,
        )

        private const val MIN_KEYWORD_LEN = 2
        private const val MAX_KEYWORD_LEN = 8
        private const val MIN_EVENT_LEN = 5
        private const val MAX_EVENT_LEN = 20

        private val KEYWORDS: HashSet<String> = hashSetOf(
            "default",
            "state",
            "integer",
            "float",
            "string",
            "key",
            "vector",
            "rotation",
            "list",
            "if",
            "else",
            "for",
            "do",
            "while",
            "jump",
            "return",
            "TRUE",
            "FALSE",
            "NULL_KEY",
        )

        private val EVENTS: HashSet<String> = hashSetOf(
            "state_entry",
            "state_exit",
            "touch_start",
            "touch",
            "touch_end",
            "collision_start",
            "collision",
            "collision_end",
            "listen",
            "timer",
            "on_rez",
            "changed",
            "attach",
            "dataserver",
            "http_response",
            "link_message",
            "money",
            "run_time_permissions",
            "control",
            "sensor",
            "no_sensor",
            "moving_start",
            "moving_end",
            "object_rez",
        )

        private val SLUA_KEYWORDS: HashSet<String> = hashSetOf(
            "and",
            "break",
            "continue",
            "do",
            "else",
            "elseif",
            "end",
            "export",
            "false",
            "for",
            "function",
            "if",
            "in",
            "local",
            "nil",
            "not",
            "or",
            "repeat",
            "return",
            "then",
            "true",
            "type",
            "typeof",
            "until",
            "while",
        )

        private val SLUA_EVENTS: HashSet<String> = hashSetOf(
            "LLEvents",
            "LLTimers",
        )

        private val SLUA_BUILTINS: HashSet<String> = hashSetOf(
            "ll",
            "vector",
            "quaternion",
            "uuid",
            "number",
            "string",
            "boolean",
            "table",
            "any",
            "unknown",
            "never",
            "print",
            "pairs",
            "ipairs",
            "next",
            "pcall",
            "xpcall",
            "tostring",
            "tonumber",
            "math",
            "bit32",
            "utf8",
            "os",
            "coroutine",
            "NULL_KEY",
        )

        private fun isIdentifierStart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || ch == '_'

        private fun isIdentifierPart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_'

        private fun scanLuauComment(raw: String, from: Int, len: Int): Int {
            if (from < len && raw[from] == '[') {
                val eqStart = from + 1
                var eqEnd = eqStart
                while (eqEnd < len && raw[eqEnd] == '=') eqEnd++
                if (eqEnd < len && raw[eqEnd] == '[') {
                    val closeSeq = "]" + "=".repeat(eqEnd - eqStart) + "]"
                    val closeIdx = raw.indexOf(closeSeq, startIndex = eqEnd + 1)
                    return if (closeIdx >= 0) closeIdx + closeSeq.length else len
                }
            }
            var j = from
            while (j < len && raw[j] != '\n') j++
            return j
        }

        private fun scanSluaQuotedString(
            raw: String,
            from: Int,
            len: Int,
            quote: Char,
            allowNewline: Boolean,
        ): Int {
            var j = from
            while (j < len) {
                val c = raw[j]
                when {
                    c == '\\' && j + 1 < len -> j += 2
                    c == quote -> return j + 1
                    c == '\n' && !allowNewline -> return j
                    else -> j++
                }
            }
            return j
        }

        internal fun lexSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
            language: ScriptLanguage = ScriptLanguage.LSL,
        ): List<AnnotatedString.Range<SpanStyle>> = when (language) {
            ScriptLanguage.LSL -> lexLslSyntaxSpans(
                raw = raw,
                keywordStyle = keywordStyle,
                eventStyle = eventStyle,
                builtinStyle = builtinStyle,
                stringStyle = stringStyle,
                commentStyle = commentStyle,
            )

            ScriptLanguage.SLUA -> lexSluaSyntaxSpans(
                raw = raw,
                keywordStyle = keywordStyle,
                eventStyle = eventStyle,
                builtinStyle = builtinStyle,
                stringStyle = stringStyle,
                commentStyle = commentStyle,
            )
        }

        private fun lexLslSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
        ): List<AnnotatedString.Range<SpanStyle>> {
            val len = raw.length
            if (len == 0) return emptyList()
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            var i = 0
            while (i < len) {
                val ch = raw[i]
                when {
                    ch == '/' && i + 1 < len && raw[i + 1] == '/' -> {
                        var j = i + 2
                        while (j < len && raw[j] != '\n') {
                            j++
                        }
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = j))
                        i = j
                    }

                    ch == '/' && i + 1 < len && raw[i + 1] == '*' -> {
                        var j = i + 2
                        while (j + 1 < len && !(raw[j] == '*' && raw[j + 1] == '/')) {
                            j++
                        }
                        val end = if (j + 1 < len) j + 2 else len
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = end))
                        i = end
                    }

                    ch == '"' -> {
                        var j = i + 1
                        while (j < len) {
                            val c = raw[j]
                            if (c == '\\') {
                                j += 2
                            } else if (c == '"') {
                                j++
                                break
                            } else {
                                j++
                            }
                        }
                        val end = minOf(j, len)
                        spans.add(AnnotatedString.Range(item = stringStyle, start = i, end = end))
                        i = end
                    }

                    ch in '0'..'9' -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        i = j
                    }

                    isIdentifierStart(ch) -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        val tokenLen = j - i
                        val style = when {
                            tokenLen >= 3 &&
                                ((ch == 'l' && raw[i + 1] == 'l') || (ch == 'o' && raw[i + 1] == 's')) &&
                                raw[i + 2] in 'A'..'Z' -> builtinStyle

                            tokenLen in MIN_KEYWORD_LEN..MAX_EVENT_LEN -> {
                                val word = raw.substring(i, j)
                                when {
                                    tokenLen <= MAX_KEYWORD_LEN && word in KEYWORDS -> keywordStyle
                                    tokenLen >= MIN_EVENT_LEN && word in EVENTS -> eventStyle
                                    else -> null
                                }
                            }

                            else -> null
                        }
                        if (style != null) {
                            spans.add(AnnotatedString.Range(item = style, start = i, end = j))
                        }
                        i = j
                    }

                    else -> i++
                }
            }
            return spans
        }

        private fun lexSluaSyntaxSpans(
            raw: String,
            keywordStyle: SpanStyle,
            eventStyle: SpanStyle,
            builtinStyle: SpanStyle,
            stringStyle: SpanStyle,
            commentStyle: SpanStyle,
        ): List<AnnotatedString.Range<SpanStyle>> {
            val len = raw.length
            if (len == 0) return emptyList()
            val spans = ArrayList<AnnotatedString.Range<SpanStyle>>()
            var i = 0
            while (i < len) {
                val ch = raw[i]
                when {
                    ch == '-' && i + 1 < len && raw[i + 1] == '-' -> {
                        val end = scanLuauComment(raw, i + 2, len)
                        spans.add(AnnotatedString.Range(item = commentStyle, start = i, end = end))
                        i = end
                    }

                    ch == '"' || ch == '\'' || ch == '`' -> {
                        val end = scanSluaQuotedString(raw, i + 1, len, ch, allowNewline = ch == '`')
                        spans.add(AnnotatedString.Range(item = stringStyle, start = i, end = end))
                        i = end
                    }

                    ch in '0'..'9' -> {
                        var j = i + 1
                        while (j < len && isIdentifierPart(raw[j])) {
                            j++
                        }
                        i = j
                    }

                    isIdentifierStart(ch) -> {
                        var wordEnd = i + 1
                        while (wordEnd < len && isIdentifierPart(raw[wordEnd])) {
                            wordEnd++
                        }
                        val word = raw.substring(i, wordEnd)
                        if ((word == "ll" || word == "LLEvents" || word == "LLTimers") &&
                            wordEnd + 1 < len && raw[wordEnd] == '.' && isIdentifierStart(raw[wordEnd + 1])
                        ) {
                            var memberEnd = wordEnd + 2
                            while (memberEnd < len && isIdentifierPart(raw[memberEnd])) {
                                memberEnd++
                            }
                            val style = if (word == "ll") builtinStyle else eventStyle
                            spans.add(AnnotatedString.Range(item = style, start = i, end = memberEnd))
                            i = memberEnd
                        } else {
                            val style = when {
                                word in SLUA_KEYWORDS -> keywordStyle
                                word in SLUA_EVENTS -> eventStyle
                                word in SLUA_BUILTINS -> builtinStyle
                                else -> null
                            }
                            if (style != null) {
                                spans.add(AnnotatedString.Range(item = style, start = i, end = wordEnd))
                            }
                            i = wordEnd
                        }
                    }

                    else -> i++
                }
            }
            return spans
        }
    }
}
