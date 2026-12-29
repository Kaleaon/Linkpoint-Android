package app.linkpoint.viewer

import java.util.Locale
import java.util.regex.Pattern

/**
 * Chat channel scopes that can independently participate in custom keyword matching.
 */
enum class KeywordAlertScope {
    LOCAL_CHAT,
    PRIVATE_IM,
    GROUP_CHAT,
}

/**
 * Immutable user configuration for custom chat keyword alerts.
 */
data class KeywordAlertConfig(
    val enabled: Boolean = false,
    val rawKeywords: String = "",
    val includeAvatarName: Boolean = true,
    val wholeWordsOnly: Boolean = true,
    val watchLocalChat: Boolean = true,
    val watchPrivateIm: Boolean = true,
    val watchGroupChat: Boolean = true,
    val highlightStyle: KeywordHighlightStyle = KeywordHighlightStyle.AMBER,
    val rawNegativeKeywords: String = "",
) {
    fun isScopeEnabled(scope: KeywordAlertScope): Boolean = when (scope) {
        KeywordAlertScope.LOCAL_CHAT -> watchLocalChat
        KeywordAlertScope.PRIVATE_IM -> watchPrivateIm
        KeywordAlertScope.GROUP_CHAT -> watchGroupChat
    }
}

/**
 * Lightweight precompiled literal-alternation matcher used for per-group positive/negative
 * keyword filters and avatar mention detection.
 */
class KeywordTermMatcher private constructor(
    val terms: List<String>,
    val wholeWordsOnly: Boolean,
    private val pattern: Pattern?,
) {
    val isEmpty: Boolean get() = pattern == null

    fun matches(text: String): Boolean {
        val compiled = pattern ?: return false
        if (text.isEmpty()) return false
        return compiled.matcher(text).find()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeywordTermMatcher) return false
        return terms == other.terms && wholeWordsOnly == other.wholeWordsOnly
    }

    override fun hashCode(): Int {
        var result = terms.hashCode()
        result = 31 * result + wholeWordsOnly.hashCode()
        return result
    }

    companion object {
        val EMPTY: KeywordTermMatcher = KeywordTermMatcher(
            terms = emptyList(),
            wholeWordsOnly = true,
            pattern = null,
        )

        fun compile(
            rawKeywords: String,
            wholeWordsOnly: Boolean = true,
        ): KeywordTermMatcher = compileList(
            terms = KeywordAlertMatcher.parseKeywords(rawKeywords),
            wholeWordsOnly = wholeWordsOnly,
        )

        fun compileList(
            terms: List<String>,
            wholeWordsOnly: Boolean = true,
        ): KeywordTermMatcher {
            if (terms.isEmpty()) {
                return if (wholeWordsOnly) EMPTY else KeywordTermMatcher(emptyList(), false, null)
            }
            val compiled = KeywordAlertMatcher.compileAlternationPattern(terms, wholeWordsOnly)
            return KeywordTermMatcher(
                terms = terms,
                wholeWordsOnly = wholeWordsOnly,
                pattern = compiled,
            )
        }
    }
}

/**
 * Half-open `[start, end)` character span of a matched keyword in a chat message.
 */
data class KeywordMatchSpan(
    val start: Int,
    val end: Int,
    val matchedText: String,
)

/**
 * Pure-Kotlin, precompiled keyword matcher shared across chat transcript highlighting,
 * [AlertEventClassifier], [ForegroundAlertRouter], and [BackgroundNotificationManager].
 *
 * Uses a single precompiled alternation [Pattern] with escaped literal terms (no user regex
 * injection) so each message scan runs in a single linear pass with zero regex recompilation
 * during `LazyColumn` scrolling.
 */
class KeywordAlertMatcher private constructor(
    val config: KeywordAlertConfig,
    val effectiveKeywords: List<String>,
    private val pattern: Pattern?,
    val effectiveNegativeKeywords: List<String> = emptyList(),
    private val negativePattern: Pattern? = null,
) {
    /** Returns `true` if keyword alerts are enabled, [scope] is watched, and [text] matches. */
    fun matches(text: String, scope: KeywordAlertScope): Boolean {
        if (!config.enabled || !config.isScopeEnabled(scope)) return false
        return matchesCompiledPattern(text)
    }

    /**
     * Returns `true` if [text] matches any global negative spam keyword.
     * Negative spam keywords apply whenever configured, regardless of [KeywordAlertConfig.enabled].
     */
    fun matchesNegative(text: String): Boolean {
        val compiled = negativePattern ?: return false
        if (text.isEmpty()) return false
        return compiled.matcher(text).find()
    }

    /** Returns non-overlapping matched spans in [text] when enabled and [scope] is watched. */
    fun findMatches(text: String, scope: KeywordAlertScope): List<KeywordMatchSpan> {
        if (!config.enabled || !config.isScopeEnabled(scope)) return emptyList()
        return findMatchesCompiled(text)
    }

    /**
     * Returns non-overlapping matched spans in [text] regardless of [KeywordAlertConfig.enabled]
     * or scope toggles, used by the Settings live preview bubble.
     */
    fun findMatchesForPreview(text: String): List<KeywordMatchSpan> = findMatchesCompiled(text)

    private fun matchesCompiledPattern(text: String): Boolean {
        val compiled = pattern ?: return false
        if (text.isEmpty()) return false
        return compiled.matcher(text).find()
    }

    private fun findMatchesCompiled(text: String): List<KeywordMatchSpan> {
        val compiled = pattern ?: return emptyList()
        if (text.isEmpty()) return emptyList()
        val matcher = compiled.matcher(text)
        if (!matcher.find()) return emptyList()
        val spans = ArrayList<KeywordMatchSpan>()
        do {
            val _ = spans.add(
                KeywordMatchSpan(
                    start = matcher.start(),
                    end = matcher.end(),
                    matchedText = matcher.group(),
                ),
            )
        } while (matcher.find())
        return spans
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is KeywordAlertMatcher) return false
        return config == other.config &&
            effectiveKeywords == other.effectiveKeywords &&
            effectiveNegativeKeywords == other.effectiveNegativeKeywords
    }

    override fun hashCode(): Int {
        var result = config.hashCode()
        result = 31 * result + effectiveKeywords.hashCode()
        result = 31 * result + effectiveNegativeKeywords.hashCode()
        return result
    }

    companion object {
        private val KEYWORD_DELIMITERS = Regex("[,\\r\\n]+")
        private const val LEGACY_RESIDENT_SUFFIX = " resident"

        /**
         * Parses comma-separated or newline-separated keywords, trimming whitespace, ignoring
         * blank entries, and deduplicating case-insensitively while preserving order.
         */
        fun parseKeywords(raw: String): List<String> {
            if (raw.isBlank()) return emptyList()
            val seen = HashSet<String>()
            val result = ArrayList<String>()
            for (token in raw.split(KEYWORD_DELIMITERS)) {
                val trimmed = token.trim()
                if (trimmed.isEmpty()) continue
                val key = trimmed.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    val _ = result.add(trimmed)
                }
            }
            return result
        }

        /** Extracts normalized avatar mention variants (full name and legacy "Resident"-stripped base). */
        fun extractAvatarMentionTerms(avatarName: String?): List<String> {
            val cleanAvatar = avatarName?.trim()?.takeIf { it.isNotEmpty() && it != "—" } ?: return emptyList()
            val result = ArrayList<String>(2)
            val _ = result.add(cleanAvatar)
            if (cleanAvatar.lowercase(Locale.ROOT).endsWith(LEGACY_RESIDENT_SUFFIX)) {
                val base = cleanAvatar.dropLast(LEGACY_RESIDENT_SUFFIX.length).trim()
                if (base.isNotEmpty() && !base.equals(cleanAvatar, ignoreCase = true)) {
                    val _ = result.add(base)
                }
            }
            return result
        }

        /** Returns `true` if [text] mentions [avatarName] (case-insensitive, literal-escaped). */
        fun matchesAvatarMention(
            text: String,
            avatarName: String?,
            wholeWordsOnly: Boolean = true,
        ): Boolean {
            if (text.isEmpty()) return false
            val terms = extractAvatarMentionTerms(avatarName)
            if (terms.isEmpty()) return false
            return KeywordTermMatcher.compileList(terms, wholeWordsOnly).matches(text)
        }

        /** Compiles a standalone literal-escaped term matcher for per-group positive/negative lists. */
        fun compileTerms(
            rawKeywords: String,
            wholeWordsOnly: Boolean = true,
        ): KeywordTermMatcher = KeywordTermMatcher.compile(rawKeywords, wholeWordsOnly)

        /**
         * Compiles a [KeywordAlertMatcher] for [config] and the optional signed-in [avatarName].
         */
        fun compile(
            config: KeywordAlertConfig,
            avatarName: String? = null,
        ): KeywordAlertMatcher {
            val seen = HashSet<String>()
            val terms = ArrayList<String>()

            fun addTerm(raw: String?) {
                val trimmed = raw?.trim().orEmpty()
                if (trimmed.isEmpty()) return
                val key = trimmed.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    val _ = terms.add(trimmed)
                }
            }

            for (kw in parseKeywords(config.rawKeywords)) {
                addTerm(kw)
            }

            if (config.includeAvatarName) {
                for (variant in extractAvatarMentionTerms(avatarName)) {
                    addTerm(variant)
                }
            }

            val negativeTerms = parseKeywords(config.rawNegativeKeywords)
            val positivePattern = if (terms.isEmpty()) {
                null
            } else {
                compileAlternationPattern(terms, config.wholeWordsOnly)
            }
            val negativePattern = if (negativeTerms.isEmpty()) {
                null
            } else {
                compileAlternationPattern(negativeTerms, config.wholeWordsOnly)
            }
            return KeywordAlertMatcher(
                config = config,
                effectiveKeywords = terms,
                pattern = positivePattern,
                effectiveNegativeKeywords = negativeTerms,
                negativePattern = negativePattern,
            )
        }

        internal fun compileAlternationPattern(
            terms: List<String>,
            wholeWordsOnly: Boolean,
        ): Pattern {
            // Sort longest-first so multi-word phrases win over shorter prefixes in alternation.
            val orderedForRegex = terms.sortedByDescending { it.length }
            val alternation = orderedForRegex.joinToString(separator = "|") { term ->
                val quoted = Pattern.quote(term)
                if (wholeWordsOnly) {
                    val startBoundary = if (isWordChar(term.first())) "(?<![\\p{L}\\p{N}_])" else ""
                    val endBoundary = if (isWordChar(term.last())) "(?![\\p{L}\\p{N}_])" else ""
                    "$startBoundary$quoted$endBoundary"
                } else {
                    quoted
                }
            }
            return Pattern.compile(
                alternation,
                Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
            )
        }

        private fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '_'
    }
}
