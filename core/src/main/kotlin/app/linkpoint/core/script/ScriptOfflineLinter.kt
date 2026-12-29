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
        ) : SluaStackFrame

        data class IfExpr(
            var stage: SluaIfExprStage,
        ) : SluaStackFrame
    }

    private val SLUA_IF_EXPR_PREV_SYMBOLS = setOf(
        "=", "(", ",", "[", "{", "+", "-", "*", "/", "%", "^", "..",
        "==", "~=", "<", "<=", ">", ">=", "+=", "-=", "*=", "/=", "..=",
    )

    private val SLUA_IF_EXPR_PREV_KEYWORDS = setOf(
        "return",
        "and",
        "or",
        "not",
        "if",
        "elseif",
    )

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

    internal fun isSluaIfExpressionStart(
        prev: Token?,
        stack: ArrayDeque<SluaStackFrame>,
    ): Boolean {
        if (prev == null) return false
        if (prev.kind == TokenKind.SYMBOL && prev.text in SLUA_IF_EXPR_PREV_SYMBOLS) return true
        if (prev.kind == TokenKind.IDENT && prev.text in SLUA_IF_EXPR_PREV_KEYWORDS) return true
        if (prev.kind == TokenKind.IDENT && (prev.text == "then" || prev.text == "else")) {
            val top = stack.lastOrNull()
            if (top is SluaStackFrame.IfExpr) {
                return (prev.text == "then" && top.stage == SluaIfExprStage.THEN) ||
                    (prev.text == "else" && top.stage == SluaIfExprStage.ELSE)
            }
        }
        return false
    }

    internal fun popCompletedIfExprs(stack: ArrayDeque<SluaStackFrame>) {
        while (stack.lastOrNull() is SluaStackFrame.IfExpr &&
            (stack.last() as SluaStackFrame.IfExpr).stage == SluaIfExprStage.ELSE
        ) {
            stack.removeLast()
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
    ): Int? {
        var parenDepth = 0
        var bracketDepth = 0
        var braceDepth = 0
        var angleDepth = 0
        var commas = 0
        var hasAnyTokenInside = false
        val sluaStack = if (language == ScriptLanguage.SLUA) ArrayDeque<SluaStackFrame>() else null
        var sluaBlockDepth = 0
        var awaitingLoopDo = false

        for (j in openParenIdx until tokens.size) {
            val t = tokens[j]
            if (t.kind == TokenKind.SYMBOL) {
                when (t.text) {
                    "(" -> {
                        parenDepth++
                        if (parenDepth > 1) hasAnyTokenInside = true
                    }

                    ")" -> {
                        parenDepth--
                        if (parenDepth == 0) {
                            return if (!hasAnyTokenInside) 0 else commas + 1
                        }
                    }

                    "[" -> {
                        bracketDepth++
                        hasAnyTokenInside = true
                    }

                    "]" -> if (bracketDepth > 0) bracketDepth--

                    "{" -> {
                        braceDepth++
                        hasAnyTokenInside = true
                    }

                    "}" -> if (braceDepth > 0) braceDepth--

                    "<" -> {
                        if (language == ScriptLanguage.LSL &&
                            parenDepth == 1 &&
                            bracketDepth == 0 &&
                            braceDepth == 0 &&
                            isLslVectorStart(tokens, j)
                        ) {
                            angleDepth++
                        }
                        hasAnyTokenInside = true
                    }

                    ">" -> {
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
                            sluaBlockDepth == 0
                        ) {
                            commas++
                        }
                    }

                    else -> if (parenDepth >= 1) hasAnyTokenInside = true
                }
            } else if (parenDepth >= 1) {
                hasAnyTokenInside = true
                if (sluaStack != null && t.kind == TokenKind.IDENT) {
                    val prev = tokens.getOrNull(j - 1)
                    val isPropertyAccess = prev != null &&
                        prev.kind == TokenKind.SYMBOL &&
                        (prev.text == "." || prev.text == ":")
                    if (!isPropertyAccess) {
                        when (t.text) {
                            "function" -> {
                                sluaStack.addLast(SluaStackFrame.Block("function", t.line, t.column))
                                sluaBlockDepth++
                            }

                            "if" -> {
                                if (isSluaIfExpressionStart(prev, sluaStack)) {
                                    if (prev?.kind == TokenKind.IDENT && prev.text == "else") {
                                        popCompletedIfExprs(sluaStack)
                                    }
                                    sluaStack.addLast(SluaStackFrame.IfExpr(SluaIfExprStage.COND))
                                } else {
                                    popCompletedIfExprs(sluaStack)
                                    sluaStack.addLast(SluaStackFrame.Block("if", t.line, t.column))
                                    sluaBlockDepth++
                                }
                            }

                            "then" -> {
                                val top = sluaStack.lastOrNull()
                                if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.COND) {
                                    top.stage = SluaIfExprStage.THEN
                                }
                            }

                            "elseif" -> {
                                popCompletedIfExprs(sluaStack)
                                val top = sluaStack.lastOrNull()
                                if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.THEN) {
                                    top.stage = SluaIfExprStage.COND
                                }
                            }

                            "else" -> {
                                popCompletedIfExprs(sluaStack)
                                val top = sluaStack.lastOrNull()
                                if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.THEN) {
                                    top.stage = SluaIfExprStage.ELSE
                                }
                            }

                            "for", "while" -> {
                                popCompletedIfExprs(sluaStack)
                                sluaStack.addLast(SluaStackFrame.Block(t.text, t.line, t.column))
                                sluaBlockDepth++
                                awaitingLoopDo = true
                            }

                            "do" -> {
                                popCompletedIfExprs(sluaStack)
                                if (awaitingLoopDo) {
                                    awaitingLoopDo = false
                                } else {
                                    sluaStack.addLast(SluaStackFrame.Block("do", t.line, t.column))
                                    sluaBlockDepth++
                                }
                            }

                            "repeat" -> {
                                popCompletedIfExprs(sluaStack)
                                sluaStack.addLast(SluaStackFrame.Block("repeat", t.line, t.column))
                                sluaBlockDepth++
                            }

                            "until" -> {
                                popCompletedIfExprs(sluaStack)
                                val top = sluaStack.lastOrNull()
                                if (top is SluaStackFrame.Block && top.opener == "repeat") {
                                    sluaStack.removeLast()
                                    if (sluaBlockDepth > 0) sluaBlockDepth--
                                }
                            }

                            "end" -> {
                                popCompletedIfExprs(sluaStack)
                                val top = sluaStack.lastOrNull()
                                if (top is SluaStackFrame.Block && top.opener != "repeat") {
                                    sluaStack.removeLast()
                                    if (sluaBlockDepth > 0) sluaBlockDepth--
                                }
                            }
                        }
                    }
                }
            }
        }
        return null
    }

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
        val stack = ArrayDeque<SluaStackFrame>()
        // Tracks whether we are inside a `for ... do` or `while ... do` header so its `do` does not push a duplicate frame
        var awaitingLoopDo = false

        for (i in tokens.indices) {
            val tok = tokens[i]
            if (tok.kind != TokenKind.IDENT) continue
            // Ignore property access like `obj.end` or `obj.function`
            val prev = tokens.getOrNull(i - 1)
            if (prev != null && prev.kind == TokenKind.SYMBOL && (prev.text == "." || prev.text == ":")) {
                continue
            }

            when (tok.text) {
                "function" -> {
                    stack.addLast(SluaStackFrame.Block("function", tok.line, tok.column))
                }

                "if" -> {
                    // Distinguish statement-level `if ... end` from Luau `if cond then a else b` expressions,
                    // including nested `if` expressions immediately after `then`, `else`, or `elseif`.
                    if (isSluaIfExpressionStart(prev, stack)) {
                        if (prev?.kind == TokenKind.IDENT && prev.text == "else") {
                            popCompletedIfExprs(stack)
                        }
                        stack.addLast(SluaStackFrame.IfExpr(SluaIfExprStage.COND))
                    } else {
                        popCompletedIfExprs(stack)
                        stack.addLast(SluaStackFrame.Block("if", tok.line, tok.column))
                    }
                }

                "then" -> {
                    val top = stack.lastOrNull()
                    if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.COND) {
                        top.stage = SluaIfExprStage.THEN
                    }
                }

                "elseif" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.THEN) {
                        top.stage = SluaIfExprStage.COND
                    }
                }

                "else" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top is SluaStackFrame.IfExpr && top.stage == SluaIfExprStage.THEN) {
                        top.stage = SluaIfExprStage.ELSE
                    }
                }

                "for", "while" -> {
                    popCompletedIfExprs(stack)
                    stack.addLast(SluaStackFrame.Block(tok.text, tok.line, tok.column))
                    awaitingLoopDo = true
                }

                "do" -> {
                    popCompletedIfExprs(stack)
                    if (awaitingLoopDo) {
                        awaitingLoopDo = false
                    } else {
                        stack.addLast(SluaStackFrame.Block("do", tok.line, tok.column))
                    }
                }

                "repeat" -> {
                    popCompletedIfExprs(stack)
                    stack.addLast(SluaStackFrame.Block("repeat", tok.line, tok.column))
                }

                "until" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top !is SluaStackFrame.Block || top.opener != "repeat") {
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = tok.line,
                                column = tok.column,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.SluaUnexpectedUntil,
                            ),
                        )
                    } else {
                        stack.removeLast()
                    }
                }

                "end" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top !is SluaStackFrame.Block) {
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = tok.line,
                                column = tok.column,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.SluaUnexpectedEnd,
                            ),
                        )
                    } else if (top.opener == "repeat") {
                        diagnostics.add(
                            ScriptLintDiagnostic(
                                line = tok.line,
                                column = tok.column,
                                severity = ScriptLintSeverity.ERROR,
                                reason = ScriptLintReason.SluaRepeatClosedWithEnd(repeatLine = top.line),
                            ),
                        )
                    } else {
                        stack.removeLast()
                    }
                }
            }
        }

        while (stack.isNotEmpty()) {
            val frame = stack.removeLast()
            if (frame !is SluaStackFrame.Block) continue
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
