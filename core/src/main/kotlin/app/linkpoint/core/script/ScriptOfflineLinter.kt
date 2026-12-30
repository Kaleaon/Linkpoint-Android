package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage

/** Severity for an offline static lint diagnostic. */
enum class ScriptLintSeverity {
    ERROR,
    WARNING,
}

/** Structured offline lint diagnostic reason enabling localized UI rendering without Android dependencies in `:core`. */
sealed interface ScriptLintReason {
    val code: String
    val fallbackMessage: String

    data object UnterminatedLslBlockComment : ScriptLintReason {
        override val code: String = "UNTERMINATED_COMMENT"
        override val fallbackMessage: String = "Unterminated block comment '/*'"
    }

    data object UnterminatedSluaBlockComment : ScriptLintReason {
        override val code: String = "UNTERMINATED_COMMENT"
        override val fallbackMessage: String = "Unterminated SLua block comment"
    }

    data object UnterminatedMultiLineString : ScriptLintReason {
        override val code: String = "UNTERMINATED_STRING"
        override val fallbackMessage: String = "Unterminated multi-line string literal"
    }

    data object UnterminatedString : ScriptLintReason {
        override val code: String = "UNTERMINATED_STRING"
        override val fallbackMessage: String = "Unterminated string literal"
    }

    data class UnexpectedClosingDelimiter(
        val closer: Char,
        val expectedOpener: Char,
    ) : ScriptLintReason {
        override val code: String = "UNBALANCED_DELIMITER"
        override val fallbackMessage: String = "Unexpected closing '$closer' without matching '$expectedOpener'"
    }

    data class MismatchedClosingDelimiter(
        val closer: Char,
        val expectedCloser: Char,
        val opener: Char,
        val openerLine: Int,
    ) : ScriptLintReason {
        override val code: String = "UNBALANCED_DELIMITER"
        override val fallbackMessage: String =
            "Mismatched closing '$closer' (expected '$expectedCloser' for '$opener' at line $openerLine)"
    }

    data class UnclosedDelimiter(
        val opener: Char,
        val expectedCloser: Char,
    ) : ScriptLintReason {
        override val code: String = "UNBALANCED_DELIMITER"
        override val fallbackMessage: String = "Unclosed '$opener' (missing '$expectedCloser')"
    }

    data class UnknownLslFunction(
        val functionName: String,
    ) : ScriptLintReason {
        override val code: String = "UNKNOWN_BUILTIN"
        override val fallbackMessage: String = "Unknown LSL function '$functionName'"
    }

    data class UnknownSluaFunction(
        val functionName: String,
    ) : ScriptLintReason {
        override val code: String = "UNKNOWN_BUILTIN"
        override val fallbackMessage: String = "Unknown SLua function '$functionName'"
    }

    data class WrongArgCount(
        val functionName: String,
        val expectedArgs: Int,
        val actualArgs: Int,
        val signature: String,
    ) : ScriptLintReason {
        override val code: String = "WRONG_ARG_COUNT"
        override val fallbackMessage: String =
            "'$functionName' expects $expectedArgs argument(s), got $actualArgs: $signature"
    }

    data object MissingSemicolon : ScriptLintReason {
        override val code: String = "MISSING_SEMICOLON"
        override val fallbackMessage: String = "Missing ';' at end of statement"
    }

    data object SluaUnexpectedUntil : ScriptLintReason {
        override val code: String = "SLUA_UNMATCHED_BLOCK"
        override val fallbackMessage: String = "Unexpected 'until' without matching 'repeat'"
    }

    data object SluaUnexpectedEnd : ScriptLintReason {
        override val code: String = "SLUA_UNMATCHED_BLOCK"
        override val fallbackMessage: String = "Unexpected 'end' without a matching block opener"
    }

    data class SluaRepeatClosedWithEnd(
        val repeatLine: Int,
    ) : ScriptLintReason {
        override val code: String = "SLUA_UNMATCHED_BLOCK"
        override val fallbackMessage: String = "'repeat' block at line $repeatLine must be closed with 'until', not 'end'"
    }

    data class SluaUnclosedBlock(
        val opener: String,
        val expectedCloser: String,
    ) : ScriptLintReason {
        override val code: String = "SLUA_UNCLOSED_BLOCK"
        override val fallbackMessage: String = "Unclosed '$opener' block (missing '$expectedCloser')"
    }

    data object OpenPublicChannelListener : ScriptLintReason {
        override val code: String = "PERF_OPEN_CHANNEL_0_LISTENER"
        override val fallbackMessage: String = "Open channel-0 listener processes all public chat in the region"
    }

    data class FastTimerInterval(
        val functionName: String,
        val intervalSeconds: String,
    ) : ScriptLintReason {
        override val code: String = "PERF_FAST_TIMER"
        override val fallbackMessage: String =
            "Fast timer (${intervalSeconds}s) in '$functionName' increases simulator frame time"
    }

    data class FastSensorRepeatInterval(
        val functionName: String,
        val intervalSeconds: String,
    ) : ScriptLintReason {
        override val code: String = "PERF_FAST_SENSOR"
        override val fallbackMessage: String =
            "Fast sensor repeat (${intervalSeconds}s) in '$functionName' increases simulator load"
    }

    data class UnguardedListGrowth(
        val variableName: String,
    ) : ScriptLintReason {
        override val code: String = "PERF_UNGUARDED_LIST_GROWTH"
        override val fallbackMessage: String =
            "List '$variableName' grows in a repeating loop or handler without a length check or trim"
    }

    data class TightSleepInLoop(
        val functionName: String,
    ) : ScriptLintReason {
        override val code: String = "PERF_SLEEP_IN_LOOP"
        override val fallbackMessage: String = "'$functionName' inside a loop stalls script event queues"
    }
}

/** Deterministic quick-fix action category for localized UI rendering without Android dependencies in `:core`. */
enum class ScriptLintQuickFixKind {
    FILTER_LISTENER_TO_OWNER,
    SET_TIMER_INTERVAL_ONE_SECOND,
    SET_SENSOR_INTERVAL_TWO_SECONDS,
}

/** Verified token-span replacement offered as a one-tap quick fix on a lint diagnostic. */
data class ScriptLintQuickFix(
    val kind: ScriptLintQuickFixKind,
    val fallbackLabel: String,
    val startOffset: Int,
    val endOffset: Int,
    val replacement: String,
)

/** Single offline lint finding with 1-based line and column coordinates. */
data class ScriptLintDiagnostic(
    val line: Int,
    val column: Int,
    val severity: ScriptLintSeverity,
    val reason: ScriptLintReason,
    val code: String = reason.code,
    val message: String = reason.fallbackMessage,
    val quickFix: ScriptLintQuickFix? = null,
    val startOffset: Int? = null,
    val endOffset: Int? = null,
) {
    /** Formatted in simulator-compatible coordinate style so jump-to-line parsing works directly. */
    val formattedLine: String
        get() {
            val tag = if (severity == ScriptLintSeverity.ERROR) "ERROR" else "WARNING"
            return "($line, $column) : $tag : $message"
        }
}

/**
 * Pure-Kotlin offline static linter for Second Life LSL and SLua scripts.
 *
 * Checks balanced delimiters (`()`, `{}`, `[]`), unterminated strings and block comments,
 * missing LSL semicolons, SLua block pairing (`function`/`if`/`for`/`while`/`do`/`repeat`
 * vs `end`/`until`), unknown `ll*`/`ll.*` built-in calls, and argument counts for known
 * catalog functions. Designed to run off the main UI thread on debounced edits.
 */
object ScriptOfflineLinter {
    internal enum class TokenKind {
        IDENT,
        NUMBER,
        STRING,
        SYMBOL,
    }

    internal data class Token(
        val kind: TokenKind,
        val text: String,
        val line: Int,
        val column: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private data class DelimFrame(
        val opener: Char,
        val line: Int,
        val column: Int,
    )

    private val LSL_TYPE_KEYWORDS = setOf(
        "integer",
        "float",
        "string",
        "key",
        "vector",
        "rotation",
        "list",
    )

    private val LSL_CONTROL_KEYWORDS = setOf(
        "if",
        "else",
        "for",
        "while",
        "do",
    )

    private val LSL_STATEMENT_START_KEYWORDS = setOf(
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
        "while",
        "do",
        "return",
        "jump",
        "state",
    )

    private val CONTINUATION_END_SYMBOLS = setOf(
        ";", "{", "}", ",", ":", "=", "+", "-", "*", "/", "%",
        "==", "!=", "<", "<=", ">", ">=", "&&", "||", "&", "|", "^",
        "!", "~", "?", "+=", "-=", "*=", "/=", "%=", "<<", ">>", "(", "[",
    )

    private val CONTINUATION_START_SYMBOLS = setOf(
        "{", ",", ")", "]", ";", ":", "=", "+", "-", "*", "/", "%",
        "==", "!=", "<", "<=", ">", ">=", "&&", "||", "&", "|", "^",
        "?", "+=", "-=", "*=", "/=", "%=", "<<", ">>", ".",
    )

    fun lint(source: String, language: ScriptLanguage): List<ScriptLintDiagnostic> {
        if (source.isBlank()) return emptyList()
        val diagnostics = ArrayList<ScriptLintDiagnostic>()
        val tokens = tokenize(source, language, diagnostics)
        checkBalancedDelimiters(tokens, diagnostics)
        checkBuiltinCallsAndArgCounts(tokens, language, diagnostics)
        when (language) {
            ScriptLanguage.LSL -> checkMissingLslSemicolons(tokens, diagnostics)
            ScriptLanguage.SLUA -> checkSluaBlockPairing(tokens, diagnostics)
        }
        ScriptLagBudgetAnalyzer.checkPerformanceAdvisories(source, tokens, language, diagnostics)
        diagnostics.sortWith(compareBy({ it.line }, { it.column }, { it.code }))
        return diagnostics
    }

    /**
     * Applies a verified [ScriptLintQuickFix] replacement to [source], or returns `null` if the
     * target span is no longer within bounds.
     */
    fun applyQuickFix(source: String, quickFix: ScriptLintQuickFix): String? {
        if (quickFix.startOffset < 0 || quickFix.endOffset > source.length || quickFix.startOffset >= quickFix.endOffset) {
            return null
        }
        return buildString(source.length - (quickFix.endOffset - quickFix.startOffset) + quickFix.replacement.length) {
            append(source, 0, quickFix.startOffset)
            append(quickFix.replacement)
            append(source, quickFix.endOffset, source.length)
        }
    }

    private fun isIdentStart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || ch == '_'

    private fun isIdentPart(ch: Char): Boolean = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_'

    private fun tokenize(
        source: String,
        language: ScriptLanguage,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ): List<Token> {
        val tokens = ArrayList<Token>(source.length / 4 + 16)
        val len = source.length
        var i = 0
        var line = 1
        var col = 1

        fun advanceChar(): Char {
            val c = source[i++]
            if (c == '\n') {
                line++
                col = 1
            } else {
                col++
            }
            return c
        }

        while (i < len) {
            val ch = source[i]
            when {
                ch.isWhitespace() -> {
                    val _ = advanceChar()
                }

                // LSL line comment
                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '/' -> {
                    while (i < len && source[i] != '\n') {
                        val _ = advanceChar()
                    }
                }

                // LSL block comment
                language == ScriptLanguage.LSL && ch == '/' && i + 1 < len && source[i + 1] == '*' -> {
                    val startLine = line
                    val startCol = col
                    val _ = advanceChar()
                    val _ = advanceChar()
                    var closed = false
                    while (i + 1 < len) {
                        if (source[i] == '*' && source[i + 1] == '/') {
                            val _ = advanceChar()
                            val _ = advanceChar()
                            closed = true
                            break
                        }
                        val _ = advanceChar()
                    }
                    if (!closed) {
                        while (i < len) {
                            val _ = advanceChar()
                        }
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = startLine,
                                column = startCol,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.UnterminatedLslBlockComment,
                            ),
                        )
                    }
                }

                // SLua comments (-- or --[[...]])
                language == ScriptLanguage.SLUA && ch == '-' && i + 1 < len && source[i + 1] == '-' -> {
                    val startLine = line
                    val startCol = col
                    val _ = advanceChar()
                    val _ = advanceChar()
                    if (i < len && source[i] == '[') {
                        val eqCount = countLongBracketEquals(source, i)
                        if (eqCount >= 0) {
                            // Consume opening [=*[
                            repeat(eqCount + 2) { val _ = advanceChar() }
                            val closeSeq = "]" + "=".repeat(eqCount) + "]"
                            val closeIdx = source.indexOf(closeSeq, startIndex = i)
                            if (closeIdx < 0) {
                                while (i < len) {
                                    val _ = advanceChar()
                                }
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = startLine,
                                        column = startCol,
                                        severity = ScriptLintSeverity.ERROR,
                                        reason = ScriptLintReason.UnterminatedSluaBlockComment,
                                    ),
                                )
                            } else {
                                val target = closeIdx + closeSeq.length
                                while (i < target) {
                                    val _ = advanceChar()
                                }
                            }
                            continue
                        }
                    }
                    while (i < len && source[i] != '\n') {
                        val _ = advanceChar()
                    }
                }

                // SLua long bracket string [[...]] or [=[...]=]
                language == ScriptLanguage.SLUA && ch == '[' && countLongBracketEquals(source, i) >= 0 -> {
                    val startLine = line
                    val startCol = col
                    val startIdx = i
                    val eqCount = countLongBracketEquals(source, i)
                    repeat(eqCount + 2) { val _ = advanceChar() }
                    val closeSeq = "]" + "=".repeat(eqCount) + "]"
                    val closeIdx = source.indexOf(closeSeq, startIndex = i)
                    if (closeIdx < 0) {
                        while (i < len) {
                            val _ = advanceChar()
                        }
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = startLine,
                                column = startCol,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.UnterminatedMultiLineString,
                            ),
                        )
                    } else {
                        val target = closeIdx + closeSeq.length
                        while (i < target) {
                            val _ = advanceChar()
                        }
                        tokens.add(Token(TokenKind.STRING, "\"\"", startLine, startCol, startIdx, i))
                    }
                }

                // Quoted string literals
                ch == '"' || (language == ScriptLanguage.SLUA && (ch == '\'' || ch == '`')) -> {
                    val startLine = line
                    val startCol = col
                    val startIdx = i
                    val quote = advanceChar()
                    val allowNewline = language == ScriptLanguage.LSL || quote == '`'
                    var closed = false
                    while (i < len) {
                        val c = source[i]
                        when {
                            c == '\\' -> {
                                val _ = advanceChar()
                                if (i < len) {
                                    val _ = advanceChar()
                                }
                            }

                            c == quote -> {
                                val _ = advanceChar()
                                closed = true
                                break
                            }

                            c == '\n' && !allowNewline -> {
                                break
                            }

                            else -> {
                                val _ = advanceChar()
                            }
                        }
                    }
                    if (!closed) {
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = startLine,
                                column = startCol,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.UnterminatedString,
                            ),
                        )
                    }
                    tokens.add(Token(TokenKind.STRING, "$quote$quote", startLine, startCol, startIdx, i))
                }

                // Preprocessor directives in LSL (ignore line so Firestorm directives don't cause noise)
                language == ScriptLanguage.LSL && ch == '#' && col == 1 -> {
                    while (i < len && source[i] != '\n') {
                        val _ = advanceChar()
                    }
                }

                // Numbers
                ch in '0'..'9' -> {
                    val startLine = line
                    val startCol = col
                    val startIdx = i
                    val _ = advanceChar()
                    while (i < len && (isIdentPart(source[i]) || source[i] == '.')) {
                        val _ = advanceChar()
                    }
                    tokens.add(Token(TokenKind.NUMBER, source.substring(startIdx, i), startLine, startCol, startIdx, i))
                }

                // Identifiers
                isIdentStart(ch) -> {
                    val startLine = line
                    val startCol = col
                    val startIdx = i
                    val _ = advanceChar()
                    while (i < len && isIdentPart(source[i])) {
                        val _ = advanceChar()
                    }
                    tokens.add(Token(TokenKind.IDENT, source.substring(startIdx, i), startLine, startCol, startIdx, i))
                }

                // Multi-character operators
                else -> {
                    val startLine = line
                    val startCol = col
                    val startIdx = i
                    val twoChar = if (i + 1 < len) source.substring(i, i + 2) else ""
                    val sym = when (twoChar) {
                        "==", "!=", "~=", "<=", ">=", "&&", "||", "++", "--",
                        "+=", "-=", "*=", "/=", "%=", "<<", ">>", "..", "->", "::",
                        -> {
                            val _ = advanceChar()
                            val _ = advanceChar()
                            twoChar
                        }

                        else -> advanceChar().toString()
                    }
                    tokens.add(Token(TokenKind.SYMBOL, sym, startLine, startCol, startIdx, i))
                }
            }
        }
        return tokens
    }

    internal fun countLongBracketEquals(source: String, openBracketIdx: Int): Int {
        if (openBracketIdx >= source.length || source[openBracketIdx] != '[') return -1
        var j = openBracketIdx + 1
        while (j < source.length && source[j] == '=') j++
        return if (j < source.length && source[j] == '[') j - (openBracketIdx + 1) else -1
    }

    private fun checkBalancedDelimiters(
        tokens: List<Token>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        val stack = ArrayDeque<DelimFrame>()
        for (tok in tokens) {
            if (tok.kind != TokenKind.SYMBOL || tok.text.length != 1) continue
            when (val ch = tok.text[0]) {
                '(', '{', '[' -> stack.addLast(DelimFrame(ch, tok.line, tok.column))

                ')', '}', ']' -> {
                    val expectedOpener = matchingOpener(ch)
                    if (stack.isEmpty()) {
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = tok.line,
                                column = tok.column,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.UnexpectedClosingDelimiter(
                                    closer = ch,
                                    expectedOpener = expectedOpener,
                                ),
                            ),
                        )
                    } else if (stack.last().opener == expectedOpener) {
                        stack.removeLast()
                    } else {
                        val top = stack.last()
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = tok.line,
                                column = tok.column,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.MismatchedClosingDelimiter(
                                    closer = ch,
                                    expectedCloser = matchingCloser(top.opener),
                                    opener = top.opener,
                                    openerLine = top.line,
                                ),
                            ),
                        )
                        // Pop matching opener if present deeper in stack to prevent cascading errors
                        val matchIdx = stack.indexOfLast { it.opener == expectedOpener }
                        if (matchIdx >= 0) {
                            while (stack.size > matchIdx) {
                                stack.removeLast()
                            }
                        }
                    }
                }
            }
        }
        while (stack.isNotEmpty()) {
            val unclosed = stack.removeLast()
            diagnostics.add(
                ScriptLintDiagnostic(
                    line = unclosed.line,
                    column = unclosed.column,
                    severity = ScriptLintSeverity.ERROR,
                    reason = ScriptLintReason.UnclosedDelimiter(
                        opener = unclosed.opener,
                        expectedCloser = matchingCloser(unclosed.opener),
                    ),
                ),
            )
        }
    }

    private fun matchingOpener(closer: Char): Char = when (closer) {
        ')' -> '('
        '}' -> '{'
        ']' -> '['
        else -> closer
    }

    private fun matchingCloser(opener: Char): Char = when (opener) {
        '(' -> ')'
        '{' -> '}'
        '[' -> ']'
        else -> opener
    }

    private fun checkBuiltinCallsAndArgCounts(
        tokens: List<Token>,
        language: ScriptLanguage,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            when (language) {
                ScriptLanguage.LSL -> {
                    if (tok.kind == TokenKind.IDENT &&
                        tok.text.length >= 3 &&
                        tok.text.startsWith("ll") &&
                        tok.text[2] in 'A'..'Z' &&
                        i + 1 < tokens.size &&
                        tokens[i + 1].kind == TokenKind.SYMBOL &&
                        tokens[i + 1].text == "("
                    ) {
                        val fn = ScriptApiCatalog.findFunction(tok.text, ScriptLanguage.LSL)
                        if (fn == null) {
                            diagnostics.add(
                                ScriptLintDiagnostic(
                                    line = tok.line,
                                    column = tok.column,
                                    severity = ScriptLintSeverity.ERROR,
                                    reason = ScriptLintReason.UnknownLslFunction(functionName = tok.text),
                                ),
                            )
                        } else {
                            val argCount = countCallArguments(tokens, openParenIdx = i + 1, language = ScriptLanguage.LSL)
                            if (argCount != null && (argCount < fn.minArgs || argCount > fn.maxArgs)) {
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.ERROR,
                                        reason = ScriptLintReason.WrongArgCount(
                                            functionName = fn.name,
                                            expectedArgs = fn.minArgs,
                                            actualArgs = argCount,
                                            signature = fn.formatSignature(ScriptLanguage.LSL),
                                        ),
                                    ),
                                )
                            }
                        }
                    }
                }

                ScriptLanguage.SLUA -> {
                    if (tok.kind == TokenKind.IDENT &&
                        (tok.text == "ll" || tok.text == "LLEvents" || tok.text == "LLTimers") &&
                        i + 3 < tokens.size &&
                        tokens[i + 1].kind == TokenKind.SYMBOL &&
                        tokens[i + 1].text == "." &&
                        tokens[i + 2].kind == TokenKind.IDENT &&
                        tokens[i + 3].kind == TokenKind.SYMBOL &&
                        tokens[i + 3].text == "("
                    ) {
                        val fullName = "${tok.text}.${tokens[i + 2].text}"
                        val fn = ScriptApiCatalog.findFunction(fullName, ScriptLanguage.SLUA)
                        if (fn == null) {
                            if (tok.text == "ll") {
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.ERROR,
                                        reason = ScriptLintReason.UnknownSluaFunction(functionName = fullName),
                                    ),
                                )
                            }
                        } else {
                            val argCount = countCallArguments(tokens, openParenIdx = i + 3, language = ScriptLanguage.SLUA)
                            if (argCount != null && (argCount < fn.minArgs || argCount > fn.maxArgs)) {
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.ERROR,
                                        reason = ScriptLintReason.WrongArgCount(
                                            functionName = fullName,
                                            expectedArgs = fn.minArgs,
                                            actualArgs = argCount,
                                            signature = fn.formatSignature(ScriptLanguage.SLUA),
                                        ),
                                    ),
                                )
                            }
                        }
                        i += 2
                    }
                }
            }
            i++
        }
    }

    internal enum class SluaIfExprStage {
        COND,
        THEN,
        ELSE,
    }

    internal sealed interface SluaStackFrame {
        data class Block(
            val opener: String,
            val line: Int,
            val column: Int,
            val tokenIdx: Int,
        ) : SluaStackFrame

        data class IfExpr(
            var stage: SluaIfExprStage,
        ) : SluaStackFrame
    }

    private val LSL_OPERAND_END_SYMBOLS = setOf(")", "]", ">", "}", "++", "--")

    internal fun isLslVectorStart(tokens: List<Token>, angleIdx: Int): Boolean {
        val prev = tokens.getOrNull(angleIdx - 1) ?: return true
        return when (prev.kind) {
            TokenKind.NUMBER, TokenKind.STRING -> false

            TokenKind.IDENT -> prev.text == "return"

            TokenKind.SYMBOL -> {
                if (prev.text == ")") {
                    val maybeType = tokens.getOrNull(angleIdx - 2)
                    val maybeOpen = tokens.getOrNull(angleIdx - 3)
                    maybeType != null &&
                        maybeType.kind == TokenKind.IDENT &&
                        maybeType.text in LSL_TYPE_KEYWORDS &&
                        maybeOpen != null &&
                        maybeOpen.kind == TokenKind.SYMBOL &&
                        maybeOpen.text == "("
                } else {
                    prev.text !in LSL_OPERAND_END_SYMBOLS
                }
            }
        }
    }

    /**
     * Counts top-level comma-separated arguments inside `(...)` starting at [openParenIdx].
     * Returns `null` if the call's closing `)` is missing (already reported by delimiter check).
     */
    private fun countCallArguments(
        tokens: List<Token>,
        openParenIdx: Int,
        language: ScriptLanguage,
    ): Int? = scanCallArguments(
        tokens = tokens,
        openParenIdx = openParenIdx,
        language = language,
        emptySlotMode = CallArgEmptySlotMode.PERMISSIVE,
    )?.argCount

    /**
     * Checks for missing semicolons at the end of LSL statements inside `{ ... }` blocks.
     */
    private fun checkMissingLslSemicolons(
        tokens: List<Token>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        if (tokens.size < 2) return
        var braceDepth = 0
        var parenDepth = 0
        var bracketDepth = 0

        // Track the first token on the current line to detect control/declaration headers
        var lineFirstToken: Token? = null
        var currentLine = -1

        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.line != currentLine) {
                currentLine = tok.line
                lineFirstToken = tok
            }

            if (tok.kind == TokenKind.SYMBOL) {
                when (tok.text) {
                    "{" -> braceDepth++
                    "}" -> if (braceDepth > 0) braceDepth--
                    "(" -> parenDepth++
                    ")" -> if (parenDepth > 0) parenDepth--
                    "[" -> bracketDepth++
                    "]" -> if (bracketDepth > 0) bracketDepth--
                }
            }

            val next = tokens.getOrNull(i + 1) ?: continue
            // Only inspect line boundaries when all parens/brackets are balanced
            if (next.line == tok.line) continue
            if (parenDepth != 0 || bracketDepth != 0) continue

            // Skip if current token naturally continues or terminates a statement/block
            if (tok.kind == TokenKind.SYMBOL && tok.text in CONTINUATION_END_SYMBOLS) continue

            // Skip if next token continues the expression or opens a block
            if (next.kind == TokenKind.SYMBOL && next.text in CONTINUATION_START_SYMBOLS) continue

            // Skip top-level state/function declarations (braceDepth == 0) unless it looks like a global variable assignment
            if (braceDepth == 0) {
                val first = lineFirstToken
                val isGlobalVar = first != null &&
                    first.kind == TokenKind.IDENT &&
                    first.text in LSL_TYPE_KEYWORDS &&
                    tok.text != ")"
                if (!isGlobalVar) continue
            } else {
                // Inside a state block (braceDepth == 1), skip event headers like `touch_start(integer n)`
                if (braceDepth == 1 && tok.kind == TokenKind.SYMBOL && tok.text == ")") continue
                // Skip control-flow headers (`if (...)`, `for (...)`, `while (...)`, `else`, `do`)
                val first = lineFirstToken
                if (first != null && first.kind == TokenKind.IDENT && first.text in LSL_CONTROL_KEYWORDS) {
                    continue
                }
                // Skip `else if (...)`
                if (tok.kind == TokenKind.SYMBOL && tok.text == ")" && first?.text == "else") {
                    continue
                }
            }

            // Next token starts a new statement or closes a block
            val nextStartsStatementOrCloses =
                (next.kind == TokenKind.SYMBOL && next.text == "}") ||
                    (next.kind == TokenKind.IDENT && (next.text in LSL_STATEMENT_START_KEYWORDS || next.text.startsWith("ll") || isLikelyAssignmentOrCall(tokens, i + 1)))

            if (nextStartsStatementOrCloses) {
                diagnostics.add(
                    ScriptLintDiagnostic(
                        line = tok.line,
                        column = tok.column + tok.text.length,
                        severity = ScriptLintSeverity.ERROR,
                        reason = ScriptLintReason.MissingSemicolon,
                    ),
                )
            }
        }
    }

    private fun isLikelyAssignmentOrCall(tokens: List<Token>, index: Int): Boolean {
        val next = tokens.getOrNull(index + 1) ?: return false
        return next.kind == TokenKind.SYMBOL &&
            (next.text == "(" || next.text == "=" || next.text == "+=" || next.text == "-=" || next.text == "*=" || next.text == "/=" || next.text == "++" || next.text == "--")
    }

    /**
     * Checks SLua (Luau) block pairing: `function`, `if`, `for`, `while`, standalone `do`
     * must be closed with `end`; `repeat` must be closed with `until`.
     */
    private fun checkSluaBlockPairing(
        tokens: List<Token>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        val tracker = SluaBlockTracker()

        for (i in tokens.indices) {
            when (val event = tracker.processToken(tokens, i)) {
                is SluaBlockEvent.UnexpectedUntil -> {
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = event.token.line,
                            column = event.token.column,
                            severity = ScriptLintSeverity.ERROR,
                            reason = ScriptLintReason.SluaUnexpectedUntil,
                        ),
                    )
                }

                is SluaBlockEvent.UnexpectedEnd -> {
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = event.token.line,
                            column = event.token.column,
                            severity = ScriptLintSeverity.ERROR,
                            reason = ScriptLintReason.SluaUnexpectedEnd,
                        ),
                    )
                }

                is SluaBlockEvent.RepeatClosedWithEnd -> {
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = event.token.line,
                            column = event.token.column,
                            severity = ScriptLintSeverity.ERROR,
                            reason = ScriptLintReason.SluaRepeatClosedWithEnd(repeatLine = event.repeatBlock.line),
                        ),
                    )
                }

                is SluaBlockEvent.Closed, null -> Unit
            }
        }

        for (frame in tracker.unclosedBlocks()) {
            val expectedCloser = if (frame.opener == "repeat") "until" else "end"
            diagnostics.add(
                ScriptLintDiagnostic(
                    line = frame.line,
                    column = frame.column,
                    severity = ScriptLintSeverity.ERROR,
                    reason = ScriptLintReason.SluaUnclosedBlock(
                        opener = frame.opener,
                        expectedCloser = expectedCloser,
                    ),
                ),
            )
        }
    }
}

internal sealed interface SluaBlockEvent {
    data class Closed(
        val block: ScriptOfflineLinter.SluaStackFrame.Block,
        val closerTokenIdx: Int,
    ) : SluaBlockEvent

    data class UnexpectedUntil(
        val token: ScriptOfflineLinter.Token,
    ) : SluaBlockEvent

    data class UnexpectedEnd(
        val token: ScriptOfflineLinter.Token,
    ) : SluaBlockEvent

    data class RepeatClosedWithEnd(
        val token: ScriptOfflineLinter.Token,
        val repeatBlock: ScriptOfflineLinter.SluaStackFrame.Block,
    ) : SluaBlockEvent
}

/**
 * Shared SLua (Luau) keyword block tracker used by both [ScriptOfflineLinter] and
 * [ScriptLagBudgetAnalyzer] to track block nesting, `if ... then ... else` expressions,
 * loop headers, and unmatched block closer events.
 */
internal class SluaBlockTracker {
    private val stack = ArrayDeque<ScriptOfflineLinter.SluaStackFrame>()

    // Tracks whether we are inside a `for ... do` or `while ... do` header so its `do` does not push a duplicate frame.
    private var awaitingLoopDo = false

    var blockDepth: Int = 0
        private set

    @IgnorableReturnValue
    fun processToken(
        tokens: List<ScriptOfflineLinter.Token>,
        tokenIdx: Int,
    ): SluaBlockEvent? {
        val tok = tokens[tokenIdx]
        if (tok.kind != ScriptOfflineLinter.TokenKind.IDENT) return null
        // Ignore property access like `obj.end` or `obj:function`.
        val prev = tokens.getOrNull(tokenIdx - 1)
        if (prev != null &&
            prev.kind == ScriptOfflineLinter.TokenKind.SYMBOL &&
            (prev.text == "." || prev.text == ":")
        ) {
            return null
        }

        return when (tok.text) {
            "function" -> {
                stack.addLast(ScriptOfflineLinter.SluaStackFrame.Block("function", tok.line, tok.column, tokenIdx))
                blockDepth++
                null
            }

            "if" -> {
                // Distinguish statement-level `if ... end` from Luau `if cond then a else b` expressions,
                // including nested `if` expressions immediately after `then`, `else`, or `elseif`.
                if (isSluaIfExpressionStart(prev)) {
                    if (prev?.kind == ScriptOfflineLinter.TokenKind.IDENT && prev.text == "else") {
                        popCompletedIfExprs()
                    }
                    stack.addLast(ScriptOfflineLinter.SluaStackFrame.IfExpr(ScriptOfflineLinter.SluaIfExprStage.COND))
                } else {
                    popCompletedIfExprs()
                    stack.addLast(ScriptOfflineLinter.SluaStackFrame.Block("if", tok.line, tok.column, tokenIdx))
                    blockDepth++
                }
                null
            }

            "then" -> {
                val top = stack.lastOrNull()
                if (top is ScriptOfflineLinter.SluaStackFrame.IfExpr &&
                    top.stage == ScriptOfflineLinter.SluaIfExprStage.COND
                ) {
                    top.stage = ScriptOfflineLinter.SluaIfExprStage.THEN
                }
                null
            }

            "elseif" -> {
                popCompletedIfExprs()
                val top = stack.lastOrNull()
                if (top is ScriptOfflineLinter.SluaStackFrame.IfExpr &&
                    top.stage == ScriptOfflineLinter.SluaIfExprStage.THEN
                ) {
                    top.stage = ScriptOfflineLinter.SluaIfExprStage.COND
                }
                null
            }

            "else" -> {
                popCompletedIfExprs()
                val top = stack.lastOrNull()
                if (top is ScriptOfflineLinter.SluaStackFrame.IfExpr &&
                    top.stage == ScriptOfflineLinter.SluaIfExprStage.THEN
                ) {
                    top.stage = ScriptOfflineLinter.SluaIfExprStage.ELSE
                }
                null
            }

            "for", "while" -> {
                popCompletedIfExprs()
                stack.addLast(ScriptOfflineLinter.SluaStackFrame.Block(tok.text, tok.line, tok.column, tokenIdx))
                blockDepth++
                awaitingLoopDo = true
                null
            }

            "do" -> {
                popCompletedIfExprs()
                if (awaitingLoopDo) {
                    awaitingLoopDo = false
                } else {
                    stack.addLast(ScriptOfflineLinter.SluaStackFrame.Block("do", tok.line, tok.column, tokenIdx))
                    blockDepth++
                }
                null
            }

            "repeat" -> {
                popCompletedIfExprs()
                stack.addLast(ScriptOfflineLinter.SluaStackFrame.Block("repeat", tok.line, tok.column, tokenIdx))
                blockDepth++
                null
            }

            "until" -> {
                popCompletedIfExprs()
                val top = stack.lastOrNull()
                if (top is ScriptOfflineLinter.SluaStackFrame.Block && top.opener == "repeat") {
                    stack.removeLast()
                    if (blockDepth > 0) blockDepth--
                    SluaBlockEvent.Closed(block = top, closerTokenIdx = tokenIdx)
                } else {
                    SluaBlockEvent.UnexpectedUntil(token = tok)
                }
            }

            "end" -> {
                popCompletedIfExprs()
                val top = stack.lastOrNull()
                if (top !is ScriptOfflineLinter.SluaStackFrame.Block) {
                    SluaBlockEvent.UnexpectedEnd(token = tok)
                } else if (top.opener == "repeat") {
                    // Keep the `repeat` frame on the stack so unclosed-block reporting stays unchanged.
                    SluaBlockEvent.RepeatClosedWithEnd(token = tok, repeatBlock = top)
                } else {
                    stack.removeLast()
                    if (blockDepth > 0) blockDepth--
                    SluaBlockEvent.Closed(block = top, closerTokenIdx = tokenIdx)
                }
            }

            else -> null
        }
    }

    /** Returns remaining unclosed block frames in LIFO (innermost-first) order. */
    fun unclosedBlocks(): List<ScriptOfflineLinter.SluaStackFrame.Block> = stack.asReversed().filterIsInstance<ScriptOfflineLinter.SluaStackFrame.Block>()

    private fun isSluaIfExpressionStart(prev: ScriptOfflineLinter.Token?): Boolean {
        if (prev == null) return false
        if (prev.kind == ScriptOfflineLinter.TokenKind.SYMBOL && prev.text in SLUA_IF_EXPR_PREV_SYMBOLS) return true
        if (prev.kind == ScriptOfflineLinter.TokenKind.IDENT && prev.text in SLUA_IF_EXPR_PREV_KEYWORDS) return true
        if (prev.kind == ScriptOfflineLinter.TokenKind.IDENT && (prev.text == "then" || prev.text == "else")) {
            val top = stack.lastOrNull()
            if (top is ScriptOfflineLinter.SluaStackFrame.IfExpr) {
                return (prev.text == "then" && top.stage == ScriptOfflineLinter.SluaIfExprStage.THEN) ||
                    (prev.text == "else" && top.stage == ScriptOfflineLinter.SluaIfExprStage.ELSE)
            }
        }
        return false
    }

    private fun popCompletedIfExprs() {
        while (stack.lastOrNull() is ScriptOfflineLinter.SluaStackFrame.IfExpr &&
            (stack.last() as ScriptOfflineLinter.SluaStackFrame.IfExpr).stage == ScriptOfflineLinter.SluaIfExprStage.ELSE
        ) {
            stack.removeLast()
        }
    }

    private companion object {
        val SLUA_IF_EXPR_PREV_SYMBOLS = setOf(
            "=", "(", ",", "[", "{", "+", "-", "*", "/", "%", "^", "..",
            "==", "~=", "<", "<=", ">", ">=", "+=", "-=", "*=", "/=", "..=",
        )

        val SLUA_IF_EXPR_PREV_KEYWORDS = setOf(
            "return",
            "and",
            "or",
            "not",
            "if",
            "elseif",
        )
    }
}

internal data class CallArgSpan(
    val startTokenIdx: Int,
    val endTokenIdx: Int,
)

internal enum class CallArgEmptySlotMode {
    /** Reject leading or consecutive empty comma slots (`null`) and omit a trailing empty slot. */
    STRICT,

    /** Count top-level comma slots permissively (`0` when no non-comma tokens appear inside `()`). */
    PERMISSIVE,
}

internal data class ScannedCallArguments(
    val args: List<CallArgSpan>,
    val argCount: Int,
    val closeParenIdx: Int,
)

/**
 * Scans top-level comma-separated call arguments inside `(...)` starting at [openParenIdx].
 * Handles nested `()`, `[]`, `{}`, LSL `<...>` vector literals, and SLua keyword blocks.
 * Returns `null` if the call's closing `)` is missing or if [emptySlotMode] is [CallArgEmptySlotMode.STRICT]
 * and a leading or consecutive empty comma slot is encountered.
 */
internal fun scanCallArguments(
    tokens: List<ScriptOfflineLinter.Token>,
    openParenIdx: Int,
    language: ScriptLanguage,
    emptySlotMode: CallArgEmptySlotMode,
): ScannedCallArguments? {
    var parenDepth = 0
    var bracketDepth = 0
    var braceDepth = 0
    var angleDepth = 0
    var commas = 0
    var hasAnyTokenInside = false
    val sluaTracker = if (language == ScriptLanguage.SLUA) SluaBlockTracker() else null
    val args = ArrayList<CallArgSpan>()
    var currentArgStart = -1

    for (j in openParenIdx until tokens.size) {
        val t = tokens[j]
        if (t.kind == ScriptOfflineLinter.TokenKind.SYMBOL) {
            when (t.text) {
                "(" -> {
                    parenDepth++
                    if (parenDepth > 1) {
                        hasAnyTokenInside = true
                        if (currentArgStart < 0) currentArgStart = j
                    }
                }

                ")" -> {
                    parenDepth--
                    if (parenDepth == 0) {
                        if (currentArgStart >= 0 && j - 1 >= currentArgStart) {
                            args.add(CallArgSpan(currentArgStart, j - 1))
                        }
                        val argCount = when (emptySlotMode) {
                            CallArgEmptySlotMode.STRICT -> args.size
                            CallArgEmptySlotMode.PERMISSIVE -> if (!hasAnyTokenInside) 0 else commas + 1
                        }
                        return ScannedCallArguments(
                            args = args,
                            argCount = argCount,
                            closeParenIdx = j,
                        )
                    }
                }

                "[" -> {
                    if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                    bracketDepth++
                    hasAnyTokenInside = true
                }

                "]" -> if (bracketDepth > 0) bracketDepth--

                "{" -> {
                    if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                    braceDepth++
                    hasAnyTokenInside = true
                }

                "}" -> if (braceDepth > 0) braceDepth--

                "<" -> {
                    if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                    if (language == ScriptLanguage.LSL &&
                        parenDepth == 1 &&
                        bracketDepth == 0 &&
                        braceDepth == 0 &&
                        ScriptOfflineLinter.isLslVectorStart(tokens, j)
                    ) {
                        angleDepth++
                    }
                    hasAnyTokenInside = true
                }

                ">" -> {
                    if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                    if (language == ScriptLanguage.LSL && angleDepth > 0) {
                        angleDepth--
                    }
                    hasAnyTokenInside = true
                }

                "," -> {
                    if (parenDepth == 1 &&
                        bracketDepth == 0 &&
                        braceDepth == 0 &&
                        angleDepth == 0 &&
                        (sluaTracker?.blockDepth ?: 0) == 0
                    ) {
                        commas++
                        if (currentArgStart < 0) {
                            if (emptySlotMode == CallArgEmptySlotMode.STRICT) return null
                        } else {
                            args.add(CallArgSpan(currentArgStart, j - 1))
                            currentArgStart = -1
                        }
                    }
                }

                else -> {
                    if (parenDepth >= 1) {
                        hasAnyTokenInside = true
                        if (currentArgStart < 0) currentArgStart = j
                    }
                }
            }
        } else if (parenDepth >= 1) {
            hasAnyTokenInside = true
            if (currentArgStart < 0) currentArgStart = j
            sluaTracker?.processToken(tokens, j)
        }
    }
    return null
}
