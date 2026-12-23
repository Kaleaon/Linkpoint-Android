package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage

/** Kind of API symbol proposed by [ScriptAssistantEngine]. */
enum class ScriptCompletionKind {
    FUNCTION,
    EVENT,
    CONSTANT,
}

/** Ranked autocomplete suggestion bound to a token span in the active editor buffer. */
data class ScriptCompletionItem(
    val displayName: String,
    val kind: ScriptCompletionKind,
    val insertText: String,
    val cursorOffsetInInsertion: Int,
    val replaceStart: Int,
    val replaceEnd: Int,
    val signature: String? = null,
)

/** Result of applying a [ScriptCompletionItem] to a script buffer. */
data class ScriptCompletionResult(
    val text: String,
    val cursorOffset: Int,
)

/** Active call-site parameter hint for the function enclosing the cursor. */
data class ScriptSignatureHint(
    val functionName: String,
    val returnType: String,
    val params: List<ScriptApiParam>,
    val activeParamIndex: Int,
    val language: ScriptLanguage,
)

/**
 * Pure-Kotlin prefix autocomplete and call-site signature hint engine for LSL and SLua.
 */
object ScriptAssistantEngine {
    const val DEFAULT_MAX_SUGGESTIONS = 12

    private fun isIdentStart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || ch == '_'

    private fun isIdentPart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_'

    /**
     * Returns ranked autocomplete suggestions for the identifier prefix immediately preceding
     * [cursorOffset] in [source]. Suppresses identifier completions inside comments and string
     * literals.
     */
    fun suggestCompletions(
        source: String,
        cursorOffset: Int,
        language: ScriptLanguage,
        limit: Int = DEFAULT_MAX_SUGGESTIONS,
    ): List<ScriptCompletionItem> {
        if (limit <= 0 || source.isEmpty()) return emptyList()
        val cursor = cursorOffset.coerceIn(0, source.length)
        if (cursor == 0) return emptyList()

        val lexState = ScriptCursorContextScanner.scanToOffset(source, cursor, language)
        if (lexState.inComment || lexState.inString) {
            return emptyList()
        }

        // Extract identifier token ending at cursor (including dot-qualified ll./LLEvents./LLTimers. in SLua)
        var start = cursor
        while (start > 0 && isIdentPart(source[start - 1])) {
            start--
        }
        if (language == ScriptLanguage.SLUA && start > 0 && source[start - 1] == '.') {
            var nsStart = start - 1
            while (nsStart > 0 && isIdentPart(source[nsStart - 1])) {
                nsStart--
            }
            val namespace = source.substring(nsStart, start - 1)
            if (namespace == "ll" || namespace == "LLEvents" || namespace == "LLTimers") {
                start = nsStart
            }
        }

        val prefix = source.substring(start, cursor)
        if (prefix.isEmpty()) return emptyList()
        if (!isIdentStart(prefix[0])) return emptyList()
        // Require at least 2 chars unless it's a dot-qualified SLua prefix like "ll."
        if (prefix.length < 2 && !prefix.contains('.')) return emptyList()

        val candidates = ArrayList<RankedCandidate>(32)

        for (fn in ScriptApiCatalog.functionsFor(language)) {
            val display = fn.displayName(language)
            val matchTier = matchPrefixTier(display, prefix)
            if (matchTier >= 0) {
                val hasTrailingOpenParen = cursor < source.length && source[cursor] == '('
                val insertText = if (hasTrailingOpenParen) display else "$display()"
                val cursorInInsert = if (hasTrailingOpenParen) {
                    display.length
                } else {
                    display.length + 1
                }
                candidates.add(
                    RankedCandidate(
                        tier = matchTier,
                        kindPriority = 0,
                        item = ScriptCompletionItem(
                            displayName = display,
                            kind = ScriptCompletionKind.FUNCTION,
                            insertText = insertText,
                            cursorOffsetInInsertion = cursorInInsert,
                            replaceStart = start,
                            replaceEnd = cursor,
                            signature = fn.formatSignature(language),
                        ),
                    ),
                )
            }
        }

        if (language == ScriptLanguage.LSL) {
            for (evt in ScriptApiCatalog.events) {
                val matchTier = matchPrefixTier(evt.name, prefix)
                if (matchTier >= 0) {
                    val sig = evt.formatSignature(ScriptLanguage.LSL)
                    candidates.add(
                        RankedCandidate(
                            tier = matchTier,
                            kindPriority = 1,
                            item = ScriptCompletionItem(
                                displayName = evt.name,
                                kind = ScriptCompletionKind.EVENT,
                                insertText = sig,
                                cursorOffsetInInsertion = sig.length,
                                replaceStart = start,
                                replaceEnd = cursor,
                                signature = sig,
                            ),
                        ),
                    )
                }
            }
        }

        if (!prefix.contains('.')) {
            for (constant in ScriptApiCatalog.constants) {
                val matchTier = matchPrefixTier(constant.name, prefix)
                if (matchTier >= 0) {
                    candidates.add(
                        RankedCandidate(
                            tier = matchTier,
                            kindPriority = 2,
                            item = ScriptCompletionItem(
                                displayName = constant.name,
                                kind = ScriptCompletionKind.CONSTANT,
                                insertText = constant.name,
                                cursorOffsetInInsertion = constant.name.length,
                                replaceStart = start,
                                replaceEnd = cursor,
                                signature = "${constant.type} ${constant.name}",
                            ),
                        ),
                    )
                }
            }
        }

        if (candidates.isEmpty()) return emptyList()

        candidates.sortWith(
            compareBy<RankedCandidate>(
                { it.tier },
                { it.kindPriority },
                { it.item.displayName.length },
                { it.item.displayName },
            ),
        )

        val resultSize = minOf(limit, candidates.size)
        val result = ArrayList<ScriptCompletionItem>(resultSize)
        for (i in 0 until resultSize) {
            result.add(candidates[i].item)
        }
        return result
    }

    /** Applies [item] to [source], replacing its token range and positioning the cursor. */
    fun applyCompletion(source: String, item: ScriptCompletionItem): ScriptCompletionResult {
        val safeStart = item.replaceStart.coerceIn(0, source.length)
        val safeEnd = item.replaceEnd.coerceIn(safeStart, source.length)
        val updated = buildString(source.length - (safeEnd - safeStart) + item.insertText.length) {
            append(source, 0, safeStart)
            append(item.insertText)
            append(source, safeEnd, source.length)
        }
        val nextCursor = (safeStart + item.cursorOffsetInInsertion).coerceIn(0, updated.length)
        return ScriptCompletionResult(text = updated, cursorOffset = nextCursor)
    }

    /**
     * Resolves the active parameter signature hint for the innermost known function call enclosing
     * [cursorOffset], or `null` if the cursor is not inside a recognized call.
     */
    fun activeSignatureHint(
        source: String,
        cursorOffset: Int,
        language: ScriptLanguage,
    ): ScriptSignatureHint? {
        if (source.isEmpty()) return null
        val cursor = cursorOffset.coerceIn(0, source.length)
        if (cursor == 0) return null

        // Lex forward up to cursor so strings and comments are handled accurately
        val callStack = ArrayDeque<OpenCallFrame>()
        val delimiterStack = ArrayDeque<Char>()
        val len = cursor
        var i = 0
        var lastToken = ""
        var lastTokenEnd = -1

        while (i < len) {
            val ch = source[i]
            when {
                // LSL comments
                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '/' -> {
                    i += 2
                    while (i < len && source[i] != '\n') i++
                }

                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < len && !(source[i] == '*' && source[i + 1] == '/')) i++
                    i = if (i + 1 < len) i + 2 else len
                }

                // SLua comments
                language == ScriptLanguage.SLUA && ch == '-' && i + 1 < len && source[i + 1] == '-' -> {
                    i = skipSluaComment(source, i + 2, len)
                }

                // Strings
                ch == '"' || (language == ScriptLanguage.SLUA && (ch == '\'' || ch == '`')) -> {
                    i = skipQuotedString(source, i + 1, len, ch, allowNewline = language == ScriptLanguage.LSL || ch == '`')
                    lastToken = ""
                    lastTokenEnd = -1
                }

                // Identifiers (with optional namespace.member in SLua)
                isIdentStart(ch) -> {
                    val tokenStart = i
                    i++
                    while (i < len && isIdentPart(source[i])) i++
                    if (language == ScriptLanguage.SLUA && i + 1 < len && source[i] == '.' && isIdentStart(source[i + 1])) {
                        i++
                        while (i < len && isIdentPart(source[i])) i++
                    }
                    lastToken = source.substring(tokenStart, i)
                    lastTokenEnd = i
                }

                ch == '(' -> {
                    val fnName = if (lastToken.isNotEmpty() && isOnlyWhitespaceBetween(source, lastTokenEnd, i)) {
                        lastToken
                    } else {
                        null
                    }
                    callStack.addLast(OpenCallFrame(functionName = fnName, commaCount = 0, nestedAngleDepth = 0))
                    delimiterStack.addLast('(')
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch == ')' -> {
                    if (delimiterStack.isNotEmpty() && delimiterStack.last() == '(') {
                        delimiterStack.removeLast()
                        if (callStack.isNotEmpty()) callStack.removeLast()
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch == '[' || ch == '{' -> {
                    delimiterStack.addLast(ch)
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch == ']' -> {
                    if (delimiterStack.isNotEmpty() && delimiterStack.last() == '[') {
                        delimiterStack.removeLast()
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch == '}' -> {
                    if (delimiterStack.isNotEmpty() && delimiterStack.last() == '{') {
                        delimiterStack.removeLast()
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                language == ScriptLanguage.LSL && ch == '<' -> {
                    // Track LSL vector/rotation literal `<x, y, z>` so commas inside don't advance arg index
                    if (callStack.isNotEmpty() && delimiterStack.lastOrNull() == '(') {
                        val nextCh = if (i + 1 < len) source[i + 1] else '\u0000'
                        if (nextCh != '=' && nextCh != '<') {
                            callStack.last().nestedAngleDepth++
                        }
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                language == ScriptLanguage.LSL && ch == '>' -> {
                    if (callStack.isNotEmpty() && callStack.last().nestedAngleDepth > 0) {
                        callStack.last().nestedAngleDepth--
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch == ',' -> {
                    if (callStack.isNotEmpty() &&
                        delimiterStack.lastOrNull() == '(' &&
                        callStack.last().nestedAngleDepth == 0
                    ) {
                        callStack.last().commaCount++
                    }
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }

                ch.isWhitespace() -> i++

                else -> {
                    lastToken = ""
                    lastTokenEnd = -1
                    i++
                }
            }
        }

        // Walk innermost open call frames to find a recognized catalog function
        while (callStack.isNotEmpty()) {
            val frame = callStack.removeLast()
            val name = frame.functionName ?: continue
            val fn = ScriptApiCatalog.findFunction(name, language) ?: continue
            val clampedParamIndex = if (fn.params.isEmpty()) {
                0
            } else {
                frame.commaCount.coerceIn(0, fn.params.lastIndex)
            }
            return ScriptSignatureHint(
                functionName = fn.displayName(language),
                returnType = if (language == ScriptLanguage.SLUA) {
                    ScriptApiCatalog.toSluaType(fn.returnType)
                } else {
                    fn.returnType
                },
                params = fn.params,
                activeParamIndex = clampedParamIndex,
                language = language,
            )
        }
        return null
    }

    private fun matchPrefixTier(candidate: String, prefix: String): Int = when {
        candidate.startsWith(prefix, ignoreCase = false) -> 0
        candidate.startsWith(prefix, ignoreCase = true) -> 1
        else -> -1
    }

    private fun isOnlyWhitespaceBetween(source: String, start: Int, end: Int): Boolean {
        if (start < 0 || start > end) return false
        for (idx in start until end) {
            if (!source[idx].isWhitespace()) return false
        }
        return true
    }

    private fun skipSluaComment(source: String, from: Int, len: Int): Int {
        if (from < len && source[from] == '[') {
            var eqEnd = from + 1
            while (eqEnd < len && source[eqEnd] == '=') eqEnd++
            if (eqEnd < len && source[eqEnd] == '[') {
                val closeSeq = "]" + "=".repeat(eqEnd - (from + 1)) + "]"
                val closeIdx = source.indexOf(closeSeq, startIndex = eqEnd + 1)
                return if (closeIdx >= 0 && closeIdx + closeSeq.length <= len) {
                    closeIdx + closeSeq.length
                } else {
                    len
                }
            }
        }
        var j = from
        while (j < len && source[j] != '\n') j++
        return j
    }

    private fun skipQuotedString(
        source: String,
        from: Int,
        len: Int,
        quote: Char,
        allowNewline: Boolean,
    ): Int {
        var j = from
        while (j < len) {
            val c = source[j]
            when {
                c == '\\' -> j = minOf(j + 2, len)
                c == quote -> return j + 1
                c == '\n' && !allowNewline -> return j
                else -> j++
            }
        }
        return len
    }

    private class RankedCandidate(
        val tier: Int,
        val kindPriority: Int,
        val item: ScriptCompletionItem,
    )

    private class OpenCallFrame(
        val functionName: String?,
        var commaCount: Int,
        var nestedAngleDepth: Int,
    )
}

/** Lexer state at a given character offset in a script buffer. */
internal data class ScriptCursorLexState(
    val inString: Boolean,
    val stringQuote: Char?,
    val inLineComment: Boolean,
    val inBlockComment: Boolean,
) {
    val inComment: Boolean get() = inLineComment || inBlockComment
}

/** Lightweight forward scanner to determine whether a cursor lies inside a string or comment. */
internal object ScriptCursorContextScanner {
    fun scanToOffset(
        source: String,
        offset: Int,
        language: ScriptLanguage,
    ): ScriptCursorLexState {
        val len = offset.coerceIn(0, source.length)
        var i = 0
        while (i < len) {
            val ch = source[i]
            when {
                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '/' -> {
                    i += 2
                    while (i < len && source[i] != '\n') i++
                    if (i == len) {
                        return ScriptCursorLexState(
                            inString = false,
                            stringQuote = null,
                            inLineComment = true,
                            inBlockComment = false,
                        )
                    }
                    i++
                }

                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '*' -> {
                    i += 2
                    var closed = false
                    while (i + 1 < len) {
                        if (source[i] == '*' && source[i + 1] == '/') {
                            i += 2
                            closed = true
                            break
                        }
                        i++
                    }
                    if (!closed) {
                        return ScriptCursorLexState(
                            inString = false,
                            stringQuote = null,
                            inLineComment = false,
                            inBlockComment = true,
                        )
                    }
                }

                language == ScriptLanguage.SLUA && ch == '-' && i + 1 < len && source[i + 1] == '-' -> {
                    val afterDashes = i + 2
                    if (afterDashes < len && source[afterDashes] == '[') {
                        var eqEnd = afterDashes + 1
                        while (eqEnd < len && source[eqEnd] == '=') eqEnd++
                        if (eqEnd < len && source[eqEnd] == '[') {
                            val closeSeq = "]" + "=".repeat(eqEnd - (afterDashes + 1)) + "]"
                            val closeIdx = source.indexOf(closeSeq, startIndex = eqEnd + 1)
                            if (closeIdx < 0 || closeIdx + closeSeq.length > len) {
                                return ScriptCursorLexState(
                                    inString = false,
                                    stringQuote = null,
                                    inLineComment = false,
                                    inBlockComment = true,
                                )
                            }
                            i = closeIdx + closeSeq.length
                            continue
                        }
                    }
                    i = afterDashes
                    while (i < len && source[i] != '\n') i++
                    if (i == len) {
                        return ScriptCursorLexState(
                            inString = false,
                            stringQuote = null,
                            inLineComment = true,
                            inBlockComment = false,
                        )
                    }
                    i++
                }

                ch == '"' || (language == ScriptLanguage.SLUA && (ch == '\'' || ch == '`')) -> {
                    val quote = ch
                    val allowNewline = language == ScriptLanguage.LSL || quote == '`'
                    i++
                    var closed = false
                    while (i < len) {
                        val c = source[i]
                        when {
                            c == '\\' -> {
                                if (i + 1 >= len) {
                                    return ScriptCursorLexState(
                                        inString = true,
                                        stringQuote = quote,
                                        inLineComment = false,
                                        inBlockComment = false,
                                    )
                                }
                                i += 2
                            }

                            c == quote -> {
                                i++
                                closed = true
                                break
                            }

                            c == '\n' && !allowNewline -> {
                                i++
                                closed = true
                                break
                            }

                            else -> i++
                        }
                    }
                    if (!closed) {
                        return ScriptCursorLexState(
                            inString = true,
                            stringQuote = quote,
                            inLineComment = false,
                            inBlockComment = false,
                        )
                    }
                }

                else -> i++
            }
        }
        return ScriptCursorLexState(
            inString = false,
            stringQuote = null,
            inLineComment = false,
            inBlockComment = false,
        )
    }
}
