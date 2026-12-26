package app.linkpoint.core.chat

/** Active `:query` shortcode token span detected at the composer cursor. */
data class EmojiShortcodeQuery(
    val startIndex: Int,
    val endIndex: Int,
    val query: String,
)

/** Result of replacing a `:shortcode:` token or inserting an emoji glyph into composer text. */
data class EmojiShortcodeReplacement(
    val text: String,
    val cursorPosition: Int,
    val entry: EmojiEntry,
)

/**
 * Pure `:shortcode:` query extractor, exact-commit detector, and text replacer modeled on
 * Firestorm's `LLEmojiHelper` (`llemojihelper.cpp`).
 *
 * Guardrails:
 * - Requires a collapsed cursor (`selectionStart == cursorPosition`) for inline detection.
 * - Requires at least [MIN_QUERY_LENGTH] valid shortcode characters.
 * - Ignores numeric timestamps (e.g. `12:30`), standalone numeric tokens (`:30`), and URL schemes
 *   (e.g. `https://secondlife.com`, `secondlife://...`).
 * - Leaves uncommitted MU* poses (e.g. `:waves hello`) intact until the user explicitly selects a
 *   suggestion or types a valid closing colon (`:wave:`).
 */
object ChatEmojiShortcodeMatcher {
    const val MIN_QUERY_LENGTH: Int = 2
    const val MAX_QUERY_LENGTH: Int = 32
    const val DEFAULT_MAX_RESULTS: Int = EmojiDictionary.DEFAULT_MAX_RESULTS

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
     * Extracts an active `:query` shortcode token immediately preceding [cursorPosition].
     *
     * Returns `null` when:
     * - Selection is not collapsed (`selectionStart != cursorPosition`),
     * - The token has fewer than [MIN_QUERY_LENGTH] or more than [MAX_QUERY_LENGTH] characters,
     * - Any character in the token is invalid for a shortcode,
     * - The opening `:` is embedded inside a word, number, or URL scheme (such as `12:30` or `https://`),
     * - The token consists solely of digits (such as `:30`).
     */
    fun extractShortcodeQuery(
        text: String,
        cursorPosition: Int,
        selectionStart: Int = cursorPosition,
    ): EmojiShortcodeQuery? {
        if (selectionStart != cursorPosition) return null
        val cursor = cursorPosition.coerceIn(0, text.length)
        if (cursor < MIN_QUERY_LENGTH + 1) return null

        var index = cursor - 1
        while (index >= 0) {
            val ch = text[index]
            if (ch == ':') {
                if (!isValidOpeningColonBoundary(text, index)) return null
                val query = text.substring(index + 1, cursor)
                if (!isValidShortcodeBody(query)) return null
                return EmojiShortcodeQuery(
                    startIndex = index,
                    endIndex = cursor,
                    query = query,
                )
            }
            if (!isShortcodeChar(ch)) return null
            if (cursor - index > MAX_QUERY_LENGTH) return null
            index--
        }
        return null
    }

    /**
     * Detects when the resident just typed a closing `:` completing a valid `:shortcode:` token
     * at a collapsed cursor, and returns the Unicode emoji replacement.
     *
     * Must run before [ChatAutoReplaceEngine.tryLiveReplace] so the closing colon (which is also
     * in `TRAILING_BOUNDARY_PUNCTUATION`) does not trigger conflicting auto-replace rules or undo
     * banners.
     */
    fun tryCommitExactShortcode(
        previousText: String,
        currentText: String,
        cursorPosition: Int,
        selectionStart: Int = cursorPosition,
    ): EmojiShortcodeReplacement? {
        if (selectionStart != cursorPosition) return null
        if (currentText.length <= previousText.length) return null
        val cursor = cursorPosition.coerceIn(0, currentText.length)
        if (cursor < MIN_QUERY_LENGTH + 2) return null
        if (currentText[cursor - 1] != ':') return null

        var index = cursor - 2
        while (index >= 0) {
            val ch = currentText[index]
            if (ch == ':') {
                if (!isValidOpeningColonBoundary(currentText, index)) return null
                val body = currentText.substring(index + 1, cursor - 1)
                if (!isValidShortcodeBody(body)) return null
                val entry = EmojiDictionary.findByShortcode(body) ?: return null
                val prefix = currentText.substring(0, index)
                val suffix = currentText.substring(cursor)
                val updated = prefix + entry.glyph + suffix
                val newCursor = prefix.length + entry.glyph.length
                return EmojiShortcodeReplacement(
                    text = updated,
                    cursorPosition = newCursor.coerceIn(0, updated.length),
                    entry = entry,
                )
            }
            if (!isShortcodeChar(ch)) return null
            if ((cursor - 1) - index > MAX_QUERY_LENGTH) return null
            index--
        }
        return null
    }

    /**
     * Replaces an active [EmojiShortcodeQuery] span in [text] with [entry]'s Unicode glyph.
     */
    fun applyShortcode(
        text: String,
        query: EmojiShortcodeQuery,
        entry: EmojiEntry,
    ): EmojiShortcodeReplacement {
        val safeStart = query.startIndex.coerceIn(0, text.length)
        val safeEnd = query.endIndex.coerceIn(safeStart, text.length)
        val prefix = text.substring(0, safeStart)
        val suffix = text.substring(safeEnd)
        val updated = prefix + entry.glyph + suffix
        val newCursor = prefix.length + entry.glyph.length
        return EmojiShortcodeReplacement(
            text = updated,
            cursorPosition = newCursor.coerceIn(0, updated.length),
            entry = entry,
        )
    }

    /**
     * Inserts [entry]'s Unicode glyph at the current selection (replacing any selected range).
     */
    fun insertGlyph(
        text: String,
        selectionStart: Int,
        selectionEnd: Int,
        entry: EmojiEntry,
    ): EmojiShortcodeReplacement {
        val rawStart = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
        val rawEnd = maxOf(selectionStart, selectionEnd).coerceIn(rawStart, text.length)
        val prefix = text.substring(0, rawStart)
        val suffix = text.substring(rawEnd)
        val updated = prefix + entry.glyph + suffix
        val newCursor = prefix.length + entry.glyph.length
        return EmojiShortcodeReplacement(
            text = updated,
            cursorPosition = newCursor.coerceIn(0, updated.length),
            entry = entry,
        )
    }

    private fun isValidOpeningColonBoundary(text: String, colonIndex: Int): Boolean {
        if (colonIndex == 0) return true
        val prev = text[colonIndex - 1]
        return prev.isWhitespace() || prev in LEADING_BOUNDARY_PUNCTUATION
    }

    private fun isValidShortcodeBody(body: String): Boolean {
        if (body.length !in MIN_QUERY_LENGTH..MAX_QUERY_LENGTH) return false
        if (body.all { it.isDigit() }) return false
        return true
    }

    private fun isShortcodeChar(ch: Char): Boolean = (ch in 'a'..'z') ||
        (ch in 'A'..'Z') ||
        (ch in '0'..'9') ||
        ch == '_' ||
        ch == '-' ||
        ch == '+'
}
