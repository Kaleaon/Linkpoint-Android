package app.linkpoint.core.chat

import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.util.LocaleCollation
import java.util.UUID

/** Active gesture trigger token span detected at the composer cursor. */
data class GestureTriggerQuery(
    val startIndex: Int,
    val endIndex: Int,
    val rawToken: String,
)

/** Ranked active gesture trigger suggestion for chat composer autocomplete. */
data class GestureTriggerSuggestion(
    val gesture: ActiveGesture,
    val trigger: String,
    val displayName: String,
    val isFavorite: Boolean,
    val lastUsedAtMs: Long,
)

/** Result of replacing an active gesture trigger token in composer text. */
data class GestureTriggerReplacement(
    val text: String,
    val cursorPosition: Int,
    val gesture: ActiveGesture,
)

/**
 * Pure gesture chat-trigger query extractor, prefix matcher/ranker, and text replacer for chat
 * composers.
 *
 * Activates at token boundaries when the resident types `/` or a prefix matching any loaded active
 * gesture's configured chat trigger, ranking results by exact match, trigger prefix match,
 * favorite status, and recent usage.
 */
object ChatGestureTriggerMatcher {
    const val DEFAULT_MAX_RESULTS: Int = 8
    const val MAX_TOKEN_LENGTH: Int = 48
    private const val MIN_ALPHANUMERIC_TRIGGER_PREFIX: Int = 2

    private val LEADING_BOUNDARY_PUNCTUATION: Set<Char> = setOf(
        '(',
        '[',
        '{',
        '"',
        '\'',
        '«',
        '“',
        '‘',
    )

    /**
     * Extracts an active gesture trigger query immediately preceding [cursorPosition].
     *
     * Returns `null` when:
     * - Selection is not collapsed (`selectionStart != cursorPosition`),
     * - The cursor is not at a valid token or exceeds [MAX_TOKEN_LENGTH],
     * - The token is inside a URL scheme (such as `https://example.com`),
     * - The token does not start with `/` and does not match the prefix of any active gesture's
     *   configured trigger (requiring at least 2 characters for alphanumeric triggers so normal
     *   prose does not open autocomplete).
     */
    fun extractTriggerQuery(
        text: String,
        cursorPosition: Int,
        selectionStart: Int = cursorPosition,
        activeGestures: List<ActiveGesture> = emptyList(),
    ): GestureTriggerQuery? {
        if (selectionStart != cursorPosition) return null
        val cursor = cursorPosition.coerceIn(0, text.length)
        if (cursor == 0) return null

        var start = cursor
        while (start > 0) {
            val ch = text[start - 1]
            if (ch.isWhitespace() || ch in LEADING_BOUNDARY_PUNCTUATION) {
                break
            }
            if (cursor - (start - 1) > MAX_TOKEN_LENGTH) return null
            start--
        }

        if (start == cursor) return null
        if (!isValidOpeningBoundary(text, start)) return null

        val token = text.substring(start, cursor)
        if (token.isEmpty()) return null
        if (token.contains("://")) return null

        // Always activate on leading '/' (e.g. "/", "/wa", "/dance") so slash triggers surface
        // immediately, excluding bare double-slash comment/URL fragments like "//foo".
        if (token.startsWith('/')) {
            if (token.length >= 2 && token[1] == '/') return null
            return GestureTriggerQuery(
                startIndex = start,
                endIndex = cursor,
                rawToken = token,
            )
        }

        // Also activate when typing the prefix of any active gesture's custom non-slash trigger
        // (e.g. "!clap" at length >= 1, or alphanumeric "lol" at length >= 2).
        if (activeGestures.isEmpty()) return null
        val firstChar = token[0]
        if (firstChar.isLetterOrDigit() && token.length < MIN_ALPHANUMERIC_TRIGGER_PREFIX) {
            return null
        }

        val hasPrefixMatch = activeGestures.any { gesture ->
            val trigger = gesture.trigger.trim()
            trigger.isNotEmpty() && trigger.startsWith(token, ignoreCase = true)
        }
        if (!hasPrefixMatch) return null

        return GestureTriggerQuery(
            startIndex = start,
            endIndex = cursor,
            rawToken = token,
        )
    }

    /**
     * Matches and ranks [activeGestures] against [query].
     *
     * Ranking order:
     * 1. Exact case-insensitive trigger match
     * 2. Trigger prefix match ahead of gesture-name prefix match (for `/` queries)
     * 3. Pinned favorites (`itemId in favoriteIds`)
     * 4. Recent usage timestamp descending (`recentUsedAtMs[itemId] ?: 0L`)
     * 5. Shorter trigger length, then case-insensitive lexicographical trigger/name order
     */
    fun matchSuggestions(
        query: GestureTriggerQuery,
        activeGestures: List<ActiveGesture>,
        favoriteIds: Set<UUID> = emptySet(),
        recentUsedAtMs: Map<UUID, Long> = emptyMap(),
        maxResults: Int = DEFAULT_MAX_RESULTS,
    ): List<GestureTriggerSuggestion> {
        if (activeGestures.isEmpty() || maxResults <= 0) return emptyList()
        val token = query.rawToken.trim()
        if (token.isEmpty()) return emptyList()
        val slashBody = if (token.startsWith('/')) token.substring(1) else null

        data class Scored(
            val suggestion: GestureTriggerSuggestion,
            val exactTrigger: Boolean,
            val triggerPrefix: Boolean,
        )

        val seenIds = HashSet<UUID>(activeGestures.size)
        val scored = ArrayList<Scored>(activeGestures.size)
        for (gesture in activeGestures) {
            val trigger = gesture.trigger.trim()
            if (trigger.isEmpty()) continue
            if (!seenIds.add(gesture.itemId)) continue

            val displayName = gesture.name.trim().ifEmpty { trigger }
            val exactTrigger = trigger.equals(token, ignoreCase = true)
            val triggerPrefix = trigger.startsWith(token, ignoreCase = true)
            val namePrefix = slashBody != null &&
                slashBody.isNotEmpty() &&
                trigger.startsWith('/') &&
                displayName.startsWith(slashBody, ignoreCase = true)

            if (!triggerPrefix && !namePrefix) continue

            val _ = scored.add(
                Scored(
                    suggestion = GestureTriggerSuggestion(
                        gesture = gesture,
                        trigger = trigger,
                        displayName = displayName,
                        isFavorite = gesture.itemId in favoriteIds,
                        lastUsedAtMs = recentUsedAtMs[gesture.itemId] ?: 0L,
                    ),
                    exactTrigger = exactTrigger,
                    triggerPrefix = triggerPrefix,
                ),
            )
        }

        if (scored.isEmpty()) return emptyList()

        val collator = LocaleCollation.stringComparator()
        scored.sortWith(
            compareByDescending<Scored> { it.exactTrigger }
                .thenByDescending { it.triggerPrefix }
                .thenByDescending { it.suggestion.isFavorite }
                .thenByDescending { it.suggestion.lastUsedAtMs }
                .thenBy { it.suggestion.trigger.length }
                .thenBy(collator) { it.suggestion.trigger }
                .thenBy(collator) { it.suggestion.displayName },
        )

        return scored.take(maxResults).map { it.suggestion }
    }

    /**
     * Replaces an active [GestureTriggerQuery] span in [text] with [suggestion]'s trigger text.
     */
    fun applyTrigger(
        text: String,
        query: GestureTriggerQuery,
        suggestion: GestureTriggerSuggestion,
        appendTrailingSpace: Boolean = true,
    ): GestureTriggerReplacement {
        val safeStart = query.startIndex.coerceIn(0, text.length)
        val safeEnd = query.endIndex.coerceIn(safeStart, text.length)
        val prefix = text.substring(0, safeStart)
        val suffix = text.substring(safeEnd)
        val needsSpace = appendTrailingSpace &&
            (suffix.isEmpty() || !suffix[0].isWhitespace())
        val insertion = if (needsSpace) "${suggestion.trigger} " else suggestion.trigger
        val updated = prefix + insertion + suffix
        val newCursor = (prefix.length + insertion.length).coerceIn(0, updated.length)
        return GestureTriggerReplacement(
            text = updated,
            cursorPosition = newCursor,
            gesture = suggestion.gesture,
        )
    }

    /**
     * Removes an active [GestureTriggerQuery] span from [text] when the resident fires a gesture
     * directly from the autocomplete strip instead of inserting the trigger text.
     */
    fun removeTriggerToken(
        text: String,
        query: GestureTriggerQuery,
    ): Pair<String, Int> {
        val safeStart = query.startIndex.coerceIn(0, text.length)
        val safeEnd = query.endIndex.coerceIn(safeStart, text.length)
        val prefix = text.substring(0, safeStart)
        val suffix = text.substring(safeEnd)
        val updated = prefix + suffix
        val newCursor = prefix.length.coerceIn(0, updated.length)
        return updated to newCursor
    }

    private fun isValidOpeningBoundary(text: String, tokenStart: Int): Boolean {
        if (tokenStart == 0) return true
        val prev = text[tokenStart - 1]
        return prev.isWhitespace() || prev in LEADING_BOUNDARY_PUNCTUATION
    }
}
