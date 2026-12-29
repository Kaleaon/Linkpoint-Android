package app.linkpoint.core.script

import app.linkpoint.core.model.ScriptLanguage
import app.linkpoint.core.script.ScriptOfflineLinter.SluaIfExprStage
import app.linkpoint.core.script.ScriptOfflineLinter.SluaStackFrame
import app.linkpoint.core.script.ScriptOfflineLinter.Token
import app.linkpoint.core.script.ScriptOfflineLinter.TokenKind
import app.linkpoint.core.script.ScriptOfflineLinter.countLongBracketEquals
import app.linkpoint.core.script.ScriptOfflineLinter.isLslVectorStart
import app.linkpoint.core.script.ScriptOfflineLinter.isSluaIfExpressionStart
import app.linkpoint.core.script.ScriptOfflineLinter.popCompletedIfExprs

/**
 * Static lag-budget and Mono memory-safety advisory pass for LSL and SLua scripts.
 *
 * Emits [ScriptLintSeverity.WARNING] diagnostics with verified token-offset quick fixes so
 * scripters can fix simulator lag hotspots before compiling without blocking Save & Compile.
 */
internal object ScriptLagBudgetAnalyzer {
    private data class CallArgSpan(
        val startTokenIdx: Int,
        val endTokenIdx: Int,
    )

    private data class ParsedCall(
        val args: List<CallArgSpan>,
        val closeParenIdx: Int,
    )

    private data class NumericLiteralSpan(
        val value: Double,
        val rawText: String,
        val startOffset: Int,
        val endOffset: Int,
    )

    private val LSL_REPEATING_EVENTS = setOf(
        "listen",
        "timer",
        "sensor",
        "touch",
        "collision",
        "dataserver",
        "http_response",
        "changed",
        "at_target",
        "link_message",
        "control",
    )

    private val SLUA_REPEATING_EVENTS = setOf(
        "listen",
        "timer",
        "sensor",
        "touch",
        "collision",
        "dataserver",
        "http_response",
        "changed",
        "at_target",
        "link_message",
        "control",
    )

    private const val ZERO_UUID = "00000000-0000-0000-0000-000000000000"
    private const val MIN_RECOMMENDED_TIMER_SECONDS = 1.0
    private const val MIN_RECOMMENDED_SENSOR_SECONDS = 2.0

    /**
     * Static lag-budget and Mono memory-safety advisory pass.
     * Emits [ScriptLintSeverity.WARNING] diagnostics with verified token-offset quick fixes.
     */
    internal fun checkPerformanceAdvisories(
        source: String,
        tokens: List<Token>,
        language: ScriptLanguage,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        if (tokens.isEmpty()) return
        checkCallPerformanceAdvisories(source, tokens, language, diagnostics)
        when (language) {
            ScriptLanguage.LSL -> checkLslLoopAndMemoryAdvisories(tokens, diagnostics)
            ScriptLanguage.SLUA -> checkSluaLoopAndMemoryAdvisories(source, tokens, diagnostics)
        }
    }

    private fun checkCallPerformanceAdvisories(
        source: String,
        tokens: List<Token>,
        language: ScriptLanguage,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            val callName: String?
            val openParenIdx: Int
            when (language) {
                ScriptLanguage.LSL -> {
                    if (tok.kind == TokenKind.IDENT &&
                        i + 1 < tokens.size &&
                        tokens[i + 1].kind == TokenKind.SYMBOL &&
                        tokens[i + 1].text == "("
                    ) {
                        callName = tok.text
                        openParenIdx = i + 1
                    } else {
                        callName = null
                        openParenIdx = -1
                    }
                }

                ScriptLanguage.SLUA -> {
                    if (tok.kind == TokenKind.IDENT &&
                        (tok.text == "ll" || tok.text == "LLTimers") &&
                        i + 3 < tokens.size &&
                        tokens[i + 1].kind == TokenKind.SYMBOL &&
                        tokens[i + 1].text == "." &&
                        tokens[i + 2].kind == TokenKind.IDENT &&
                        tokens[i + 3].kind == TokenKind.SYMBOL &&
                        tokens[i + 3].text == "("
                    ) {
                        callName = "${tok.text}.${tokens[i + 2].text}"
                        openParenIdx = i + 3
                    } else {
                        callName = null
                        openParenIdx = -1
                    }
                }
            }

            if (callName != null && openParenIdx >= 0) {
                when (callName) {
                    "llListen", "ll.Listen" -> {
                        val parsed = parseCallArguments(tokens, openParenIdx, language)
                        if (parsed != null && parsed.args.size == 4) {
                            val chArg = parsed.args[0]
                            val nameArg = parsed.args[1]
                            val idArg = parsed.args[2]
                            val msgArg = parsed.args[3]
                            if (isZeroChannelArg(tokens, chArg) &&
                                isEmptyStringArg(source, tokens, nameArg) &&
                                isUnfilteredKeyArg(source, tokens, idArg, language) &&
                                isEmptyStringArg(source, tokens, msgArg)
                            ) {
                                val callStartOffset = tok.startOffset
                                val callEndOffset = tokens[parsed.closeParenIdx].endOffset
                                val idStartOffset = tokens[idArg.startTokenIdx].startOffset
                                val idEndOffset = tokens[idArg.endTokenIdx].endOffset
                                val ownerReplacement = if (language == ScriptLanguage.SLUA) "ll.GetOwner()" else "llGetOwner()"
                                val quickFix = buildVerifiedQuickFix(
                                    source = source,
                                    callStartOffset = callStartOffset,
                                    callEndOffset = callEndOffset,
                                    targetStartOffset = idStartOffset,
                                    targetEndOffset = idEndOffset,
                                    kind = ScriptLintQuickFixKind.FILTER_LISTENER_TO_OWNER,
                                    fallbackLabel = "Filter to owner",
                                    replacement = ownerReplacement,
                                )
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.WARNING,
                                        reason = ScriptLintReason.OpenPublicChannelListener,
                                        quickFix = quickFix,
                                        startOffset = callStartOffset,
                                        endOffset = callEndOffset,
                                    ),
                                )
                            }
                        }
                    }

                    "llSetTimerEvent", "ll.SetTimerEvent", "LLTimers.every" -> {
                        val parsed = parseCallArguments(tokens, openParenIdx, language)
                        val minArgs = if (callName == "LLTimers.every") 2 else 1
                        if (parsed != null && parsed.args.size >= minArgs) {
                            val interval = parsePositiveNumericLiteral(source, tokens, parsed.args[0])
                            if (interval != null && interval.value > 0.0 && interval.value < MIN_RECOMMENDED_TIMER_SECONDS) {
                                val callStartOffset = tok.startOffset
                                val callEndOffset = tokens[parsed.closeParenIdx].endOffset
                                val quickFix = buildVerifiedQuickFix(
                                    source = source,
                                    callStartOffset = callStartOffset,
                                    callEndOffset = callEndOffset,
                                    targetStartOffset = interval.startOffset,
                                    targetEndOffset = interval.endOffset,
                                    kind = ScriptLintQuickFixKind.SET_TIMER_INTERVAL_ONE_SECOND,
                                    fallbackLabel = "Set 1.0s",
                                    replacement = "1.0",
                                )
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.WARNING,
                                        reason = ScriptLintReason.FastTimerInterval(
                                            functionName = callName,
                                            intervalSeconds = interval.rawText,
                                        ),
                                        quickFix = quickFix,
                                        startOffset = callStartOffset,
                                        endOffset = callEndOffset,
                                    ),
                                )
                            }
                        }
                    }

                    "llSensorRepeat", "ll.SensorRepeat" -> {
                        val parsed = parseCallArguments(tokens, openParenIdx, language)
                        if (parsed != null && parsed.args.size == 6) {
                            val rate = parsePositiveNumericLiteral(source, tokens, parsed.args[5])
                            if (rate != null && rate.value > 0.0 && rate.value < MIN_RECOMMENDED_SENSOR_SECONDS) {
                                val callStartOffset = tok.startOffset
                                val callEndOffset = tokens[parsed.closeParenIdx].endOffset
                                val quickFix = buildVerifiedQuickFix(
                                    source = source,
                                    callStartOffset = callStartOffset,
                                    callEndOffset = callEndOffset,
                                    targetStartOffset = rate.startOffset,
                                    targetEndOffset = rate.endOffset,
                                    kind = ScriptLintQuickFixKind.SET_SENSOR_INTERVAL_TWO_SECONDS,
                                    fallbackLabel = "Set 2.0s",
                                    replacement = "2.0",
                                )
                                diagnostics.add(
                                    ScriptLintDiagnostic(
                                        line = tok.line,
                                        column = tok.column,
                                        severity = ScriptLintSeverity.WARNING,
                                        reason = ScriptLintReason.FastSensorRepeatInterval(
                                            functionName = callName,
                                            intervalSeconds = rate.rawText,
                                        ),
                                        quickFix = quickFix,
                                        startOffset = callStartOffset,
                                        endOffset = callEndOffset,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            i++
        }
    }

    private fun buildVerifiedQuickFix(
        source: String,
        callStartOffset: Int,
        callEndOffset: Int,
        targetStartOffset: Int,
        targetEndOffset: Int,
        kind: ScriptLintQuickFixKind,
        fallbackLabel: String,
        replacement: String,
    ): ScriptLintQuickFix? {
        if (callStartOffset < 0 || callEndOffset > source.length || callStartOffset >= callEndOffset) return null
        if (targetStartOffset < callStartOffset || targetEndOffset > callEndOffset || targetStartOffset >= targetEndOffset) {
            return null
        }
        return ScriptLintQuickFix(
            kind = kind,
            fallbackLabel = fallbackLabel,
            startOffset = targetStartOffset,
            endOffset = targetEndOffset,
            replacement = replacement,
        )
    }

    private fun parseCallArguments(
        tokens: List<Token>,
        openParenIdx: Int,
        language: ScriptLanguage,
    ): ParsedCall? {
        var parenDepth = 0
        var bracketDepth = 0
        var braceDepth = 0
        var angleDepth = 0
        val sluaStack = if (language == ScriptLanguage.SLUA) ArrayDeque<SluaStackFrame>() else null
        var sluaBlockDepth = 0
        var awaitingLoopDo = false
        val args = ArrayList<CallArgSpan>()
        var currentArgStart = -1

        for (j in openParenIdx until tokens.size) {
            val t = tokens[j]
            if (t.kind == TokenKind.SYMBOL) {
                when (t.text) {
                    "(" -> {
                        parenDepth++
                        if (parenDepth > 1 && currentArgStart < 0) currentArgStart = j
                    }

                    ")" -> {
                        parenDepth--
                        if (parenDepth == 0) {
                            if (currentArgStart >= 0 && j - 1 >= currentArgStart) {
                                args.add(CallArgSpan(currentArgStart, j - 1))
                            }
                            return ParsedCall(args = args, closeParenIdx = j)
                        }
                    }

                    "[" -> {
                        if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                        bracketDepth++
                    }

                    "]" -> if (bracketDepth > 0) bracketDepth--

                    "{" -> {
                        if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                        braceDepth++
                    }

                    "}" -> if (braceDepth > 0) braceDepth--

                    "<" -> {
                        if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                        if (language == ScriptLanguage.LSL &&
                            parenDepth == 1 &&
                            bracketDepth == 0 &&
                            braceDepth == 0 &&
                            isLslVectorStart(tokens, j)
                        ) {
                            angleDepth++
                        }
                    }

                    ">" -> {
                        if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                        if (language == ScriptLanguage.LSL && angleDepth > 0) {
                            angleDepth--
                        }
                    }

                    "," -> {
                        if (parenDepth == 1 &&
                            bracketDepth == 0 &&
                            braceDepth == 0 &&
                            angleDepth == 0 &&
                            sluaBlockDepth == 0
                        ) {
                            if (currentArgStart < 0) return null
                            args.add(CallArgSpan(currentArgStart, j - 1))
                            currentArgStart = -1
                        }
                    }

                    else -> if (parenDepth >= 1 && currentArgStart < 0) currentArgStart = j
                }
            } else if (parenDepth >= 1) {
                if (currentArgStart < 0) currentArgStart = j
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

    private fun extractStringLiteralContent(source: String, token: Token): String? {
        if (token.kind != TokenKind.STRING) return null
        if (token.startOffset < 0 || token.endOffset > source.length || token.endOffset - token.startOffset < 2) {
            return null
        }
        val raw = source.substring(token.startOffset, token.endOffset)
        if (raw.startsWith("[")) {
            val eqCount = countLongBracketEquals(raw, 0)
            if (eqCount >= 0) {
                val prefixLen = eqCount + 2
                val suffixLen = eqCount + 2
                if (raw.length >= prefixLen + suffixLen) {
                    return raw.substring(prefixLen, raw.length - suffixLen)
                }
            }
            return null
        }
        val quote = raw.first()
        if (raw.last() != quote) return null
        return raw.substring(1, raw.length - 1)
    }

    private fun isZeroChannelArg(tokens: List<Token>, span: CallArgSpan): Boolean {
        if (span.startTokenIdx != span.endTokenIdx) return false
        val tok = tokens[span.startTokenIdx]
        return tok.kind == TokenKind.NUMBER && tok.text.toIntOrNull() == 0
    }

    private fun isEmptyStringArg(source: String, tokens: List<Token>, span: CallArgSpan): Boolean {
        if (span.startTokenIdx != span.endTokenIdx) return false
        val content = extractStringLiteralContent(source, tokens[span.startTokenIdx])
        return content != null && content.isEmpty()
    }

    private fun isUnfilteredKeyArg(
        source: String,
        tokens: List<Token>,
        span: CallArgSpan,
        language: ScriptLanguage,
    ): Boolean {
        if (span.startTokenIdx != span.endTokenIdx) return false
        val tok = tokens[span.startTokenIdx]
        return when (tok.kind) {
            TokenKind.IDENT -> tok.text == "NULL_KEY" || (language == ScriptLanguage.SLUA && tok.text == "nil")

            TokenKind.STRING -> {
                val content = extractStringLiteralContent(source, tok)
                content != null && (content.isEmpty() || content == ZERO_UUID)
            }

            else -> false
        }
    }

    private fun parsePositiveNumericLiteral(
        source: String,
        tokens: List<Token>,
        span: CallArgSpan,
    ): NumericLiteralSpan? {
        val count = span.endTokenIdx - span.startTokenIdx + 1
        return when (count) {
            1 -> {
                val tok = tokens[span.startTokenIdx]
                if (tok.kind != TokenKind.NUMBER) return null
                val parsed = tok.text.toDoubleOrNull() ?: return null
                NumericLiteralSpan(
                    value = parsed,
                    rawText = tok.text,
                    startOffset = tok.startOffset,
                    endOffset = tok.endOffset,
                )
            }

            2 -> {
                val first = tokens[span.startTokenIdx]
                val second = tokens[span.endTokenIdx]
                if (first.kind == TokenKind.SYMBOL &&
                    first.text == "." &&
                    second.kind == TokenKind.NUMBER &&
                    first.endOffset == second.startOffset
                ) {
                    val raw = source.substring(first.startOffset, second.endOffset)
                    val parsed = raw.toDoubleOrNull() ?: return null
                    NumericLiteralSpan(
                        value = parsed,
                        rawText = raw,
                        startOffset = first.startOffset,
                        endOffset = second.endOffset,
                    )
                } else {
                    null
                }
            }

            else -> null
        }
    }

    private fun findMatchingBrace(tokens: List<Token>, openBraceIdx: Int): Int {
        var depth = 0
        for (i in openBraceIdx until tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.SYMBOL) {
                if (tok.text == "{") {
                    depth++
                } else if (tok.text == "}") {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findMatchingParen(tokens: List<Token>, openParenIdx: Int): Int {
        var depth = 0
        for (i in openParenIdx until tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.SYMBOL) {
                if (tok.text == "(") {
                    depth++
                } else if (tok.text == ")") {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findStatementEnd(tokens: List<Token>, startIdx: Int): Int {
        var parenDepth = 0
        var bracketDepth = 0
        for (i in startIdx until tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.SYMBOL) {
                when (tok.text) {
                    "(" -> parenDepth++
                    ")" -> if (parenDepth > 0) parenDepth--
                    "[" -> bracketDepth++
                    "]" -> if (bracketDepth > 0) bracketDepth--
                    ";" -> if (parenDepth == 0 && bracketDepth == 0) return i
                    "}" -> if (parenDepth == 0 && bracketDepth == 0) return i - 1
                }
            }
        }
        return tokens.lastIndex
    }

    /**
     * Checks LSL loops (`for`, `while`, `do`) for `llSleep` calls and loops/repeating event
     * handlers for unguarded list concatenation (`items += [...]` / `items = items + [...]`).
     */
    private fun checkLslLoopAndMemoryAdvisories(
        tokens: List<Token>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        val reportedSleepOffsets = HashSet<Int>()
        val reportedGrowthOffsets = HashSet<Int>()
        var braceDepth = 0
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.kind == TokenKind.SYMBOL) {
                when (tok.text) {
                    "{" -> braceDepth++
                    "}" -> if (braceDepth > 0) braceDepth--
                }
                i++
                continue
            }

            // Repeating LSL event handler at state body level (braceDepth == 1)
            if (braceDepth == 1 &&
                tok.kind == TokenKind.IDENT &&
                tok.text in LSL_REPEATING_EVENTS &&
                i + 1 < tokens.size &&
                tokens[i + 1].kind == TokenKind.SYMBOL &&
                tokens[i + 1].text == "("
            ) {
                val closeParen = findMatchingParen(tokens, i + 1)
                if (closeParen > 0 &&
                    closeParen + 1 < tokens.size &&
                    tokens[closeParen + 1].kind == TokenKind.SYMBOL &&
                    tokens[closeParen + 1].text == "{"
                ) {
                    val closeBrace = findMatchingBrace(tokens, closeParen + 1)
                    if (closeBrace > closeParen + 1) {
                        scanLslBlockForUnguardedListGrowth(
                            tokens = tokens,
                            startIdx = closeParen + 2,
                            endIdx = closeBrace - 1,
                            reportedOffsets = reportedGrowthOffsets,
                            diagnostics = diagnostics,
                        )
                    }
                }
            }

            // LSL loops: for (...) { ... }, while (...) { ... }, do { ... } while (...)
            if (tok.kind == TokenKind.IDENT && (tok.text == "for" || tok.text == "while" || tok.text == "do")) {
                val bodyRange: IntRange? = when (tok.text) {
                    "for", "while" -> {
                        if (i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.SYMBOL && tokens[i + 1].text == "(") {
                            val closeParen = findMatchingParen(tokens, i + 1)
                            if (closeParen > 0 && closeParen + 1 < tokens.size) {
                                if (tokens[closeParen + 1].kind == TokenKind.SYMBOL && tokens[closeParen + 1].text == "{") {
                                    val closeBrace = findMatchingBrace(tokens, closeParen + 1)
                                    if (closeBrace > closeParen + 1) (closeParen + 2) until closeBrace else null
                                } else {
                                    val stmtEnd = findStatementEnd(tokens, closeParen + 1)
                                    if (stmtEnd >= closeParen + 1) (closeParen + 1)..stmtEnd else null
                                }
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }

                    "do" -> {
                        if (i + 1 < tokens.size && tokens[i + 1].kind == TokenKind.SYMBOL && tokens[i + 1].text == "{") {
                            val closeBrace = findMatchingBrace(tokens, i + 1)
                            if (closeBrace > i + 1) (i + 2) until closeBrace else null
                        } else {
                            null
                        }
                    }

                    else -> null
                }

                if (bodyRange != null && !bodyRange.isEmpty()) {
                    scanLslLoopForSleep(
                        tokens = tokens,
                        startIdx = bodyRange.first,
                        endIdx = bodyRange.last,
                        reportedOffsets = reportedSleepOffsets,
                        diagnostics = diagnostics,
                    )
                    scanLslBlockForUnguardedListGrowth(
                        tokens = tokens,
                        startIdx = bodyRange.first,
                        endIdx = bodyRange.last,
                        reportedOffsets = reportedGrowthOffsets,
                        diagnostics = diagnostics,
                    )
                }
            }
            i++
        }
    }

    private fun scanLslLoopForSleep(
        tokens: List<Token>,
        startIdx: Int,
        endIdx: Int,
        reportedOffsets: MutableSet<Int>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        for (j in startIdx..endIdx) {
            val t = tokens[j]
            if (t.kind == TokenKind.IDENT &&
                t.text == "llSleep" &&
                j + 1 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "(" &&
                reportedOffsets.add(t.startOffset)
            ) {
                val closeParen = findMatchingParen(tokens, j + 1)
                val endOffset = if (closeParen >= 0) tokens[closeParen].endOffset else t.endOffset
                diagnostics.add(
                    ScriptLintDiagnostic(
                        line = t.line,
                        column = t.column,
                        severity = ScriptLintSeverity.WARNING,
                        reason = ScriptLintReason.TightSleepInLoop(functionName = "llSleep"),
                        startOffset = t.startOffset,
                        endOffset = endOffset,
                    ),
                )
            }
        }
    }

    private fun hasLslListGuardOrTrim(tokens: List<Token>, startIdx: Int, endIdx: Int, varName: String): Boolean {
        for (j in startIdx..endIdx) {
            val t = tokens[j]
            if (t.kind == TokenKind.IDENT &&
                (t.text == "llGetListLength" || t.text == "llList2List" || t.text == "llDeleteSubList")
            ) {
                return true
            }
            // Resetting list (`varName = []`)
            if (t.kind == TokenKind.IDENT &&
                t.text == varName &&
                j + 3 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "=" &&
                tokens[j + 2].kind == TokenKind.SYMBOL &&
                tokens[j + 2].text == "[" &&
                tokens[j + 3].kind == TokenKind.SYMBOL &&
                tokens[j + 3].text == "]"
            ) {
                return true
            }
        }
        return false
    }

    private fun scanLslBlockForUnguardedListGrowth(
        tokens: List<Token>,
        startIdx: Int,
        endIdx: Int,
        reportedOffsets: MutableSet<Int>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        var j = startIdx
        while (j <= endIdx) {
            val t = tokens[j]
            if (t.kind == TokenKind.IDENT && j + 2 <= endIdx) {
                val op = tokens[j + 1]
                val isCompoundListAppend = op.kind == TokenKind.SYMBOL &&
                    op.text == "+=" &&
                    isLslListExpressionStart(tokens, j + 2, endIdx)
                val isAssignListConcat = op.kind == TokenKind.SYMBOL &&
                    op.text == "=" &&
                    isLslSelfListConcat(tokens, t.text, j + 2, endIdx)
                if ((isCompoundListAppend || isAssignListConcat) &&
                    !hasLslListGuardOrTrim(tokens, startIdx, endIdx, t.text) &&
                    reportedOffsets.add(t.startOffset)
                ) {
                    val stmtEnd = findStatementEnd(tokens, j)
                    val endOffset = if (stmtEnd in j..endIdx) tokens[stmtEnd].endOffset else t.endOffset
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = t.line,
                            column = t.column,
                            severity = ScriptLintSeverity.WARNING,
                            reason = ScriptLintReason.UnguardedListGrowth(variableName = t.text),
                            startOffset = t.startOffset,
                            endOffset = endOffset,
                        ),
                    )
                }
            }
            j++
        }
    }

    private fun isLslListExpressionStart(tokens: List<Token>, exprIdx: Int, endIdx: Int): Boolean {
        if (exprIdx > endIdx) return false
        val first = tokens[exprIdx]
        if (first.kind == TokenKind.SYMBOL && first.text == "[") return true
        // `(list)...` cast
        if (first.kind == TokenKind.SYMBOL &&
            first.text == "(" &&
            exprIdx + 2 <= endIdx &&
            tokens[exprIdx + 1].kind == TokenKind.IDENT &&
            tokens[exprIdx + 1].text == "list" &&
            tokens[exprIdx + 2].kind == TokenKind.SYMBOL &&
            tokens[exprIdx + 2].text == ")"
        ) {
            return true
        }
        return false
    }

    private fun isLslSelfListConcat(tokens: List<Token>, varName: String, exprStartIdx: Int, endIdx: Int): Boolean {
        val stmtEnd = findStatementEnd(tokens, exprStartIdx).coerceAtMost(endIdx)
        var sawSelf = false
        var sawPlus = false
        var sawBracket = false
        for (k in exprStartIdx..stmtEnd) {
            val tk = tokens[k]
            if (tk.kind == TokenKind.IDENT && tk.text == varName) sawSelf = true
            if (tk.kind == TokenKind.SYMBOL && tk.text == "+") sawPlus = true
            if (tk.kind == TokenKind.SYMBOL && tk.text == "[") sawBracket = true
        }
        return sawSelf && sawPlus && sawBracket
    }

    /**
     * Checks SLua loops (`for`, `while`, `repeat`) for `ll.Sleep` calls and loops/repeating
     * callbacks (`LLEvents.on`, `LLTimers.every`) for unguarded table growth.
     */
    private fun checkSluaLoopAndMemoryAdvisories(
        source: String,
        tokens: List<Token>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        val reportedSleepOffsets = HashSet<Int>()
        val reportedGrowthOffsets = HashSet<Int>()

        // Track active SLua blocks using the same pairing logic as checkSluaBlockPairing
        val stack = ArrayDeque<SluaStackFrame>()
        val blockStartStack = ArrayDeque<Pair<String, Int>>() // opener -> startTokenIdx
        var awaitingLoopDo = false

        for (i in tokens.indices) {
            val tok = tokens[i]
            // Check repeating callback registrations: LLEvents.on("listen", function(...) ... end) and LLTimers.every(t, function() ... end)
            if (tok.kind == TokenKind.IDENT &&
                (tok.text == "LLEvents" || tok.text == "LLTimers") &&
                i + 3 < tokens.size &&
                tokens[i + 1].kind == TokenKind.SYMBOL &&
                tokens[i + 1].text == "." &&
                tokens[i + 2].kind == TokenKind.IDENT &&
                tokens[i + 3].kind == TokenKind.SYMBOL &&
                tokens[i + 3].text == "("
            ) {
                val fullName = "${tok.text}.${tokens[i + 2].text}"
                val parsed = parseCallArguments(tokens, i + 3, ScriptLanguage.SLUA)
                if (parsed != null) {
                    val isRepeatingCallback = when (fullName) {
                        "LLTimers.every" -> parsed.args.size >= 2

                        "LLEvents.on" -> {
                            val eventName = parsed.args.firstOrNull()?.let { span ->
                                if (span.startTokenIdx == span.endTokenIdx) {
                                    extractStringLiteralContent(source, tokens[span.startTokenIdx])
                                } else {
                                    null
                                }
                            }
                            eventName != null && eventName in SLUA_REPEATING_EVENTS && parsed.args.size >= 2
                        }

                        else -> false
                    }
                    if (isRepeatingCallback) {
                        val callbackArg = parsed.args[1]
                        scanSluaBlockForUnguardedListGrowth(
                            tokens = tokens,
                            startIdx = callbackArg.startTokenIdx,
                            endIdx = callbackArg.endTokenIdx,
                            reportedOffsets = reportedGrowthOffsets,
                            diagnostics = diagnostics,
                        )
                    }
                }
            }

            if (tok.kind != TokenKind.IDENT) continue
            val prev = tokens.getOrNull(i - 1)
            if (prev != null && prev.kind == TokenKind.SYMBOL && (prev.text == "." || prev.text == ":")) {
                continue
            }

            when (tok.text) {
                "function" -> {
                    stack.addLast(SluaStackFrame.Block("function", tok.line, tok.column))
                    blockStartStack.addLast("function" to i)
                }

                "if" -> {
                    if (isSluaIfExpressionStart(prev, stack)) {
                        if (prev?.kind == TokenKind.IDENT && prev.text == "else") {
                            popCompletedIfExprs(stack)
                        }
                        stack.addLast(SluaStackFrame.IfExpr(SluaIfExprStage.COND))
                    } else {
                        popCompletedIfExprs(stack)
                        stack.addLast(SluaStackFrame.Block("if", tok.line, tok.column))
                        blockStartStack.addLast("if" to i)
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
                    blockStartStack.addLast(tok.text to i)
                    awaitingLoopDo = true
                }

                "do" -> {
                    popCompletedIfExprs(stack)
                    if (awaitingLoopDo) {
                        awaitingLoopDo = false
                    } else {
                        stack.addLast(SluaStackFrame.Block("do", tok.line, tok.column))
                        blockStartStack.addLast("do" to i)
                    }
                }

                "repeat" -> {
                    popCompletedIfExprs(stack)
                    stack.addLast(SluaStackFrame.Block("repeat", tok.line, tok.column))
                    blockStartStack.addLast("repeat" to i)
                }

                "until" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top is SluaStackFrame.Block && top.opener == "repeat") {
                        stack.removeLast()
                        val (_, startIdx) = blockStartStack.removeLast()
                        scanSluaLoopForSleep(tokens, startIdx + 1, i - 1, reportedSleepOffsets, diagnostics)
                        scanSluaBlockForUnguardedListGrowth(tokens, startIdx + 1, i - 1, reportedGrowthOffsets, diagnostics)
                    }
                }

                "end" -> {
                    popCompletedIfExprs(stack)
                    val top = stack.lastOrNull()
                    if (top is SluaStackFrame.Block && top.opener != "repeat") {
                        stack.removeLast()
                        val (opener, startIdx) = blockStartStack.removeLast()
                        if (opener == "for" || opener == "while") {
                            scanSluaLoopForSleep(tokens, startIdx + 1, i - 1, reportedSleepOffsets, diagnostics)
                            scanSluaBlockForUnguardedListGrowth(tokens, startIdx + 1, i - 1, reportedGrowthOffsets, diagnostics)
                        }
                    }
                }
            }
        }
    }

    private fun scanSluaLoopForSleep(
        tokens: List<Token>,
        startIdx: Int,
        endIdx: Int,
        reportedOffsets: MutableSet<Int>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        for (j in startIdx..endIdx) {
            val t = tokens[j]
            if (t.kind == TokenKind.IDENT &&
                t.text == "ll" &&
                j + 3 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "." &&
                tokens[j + 2].kind == TokenKind.IDENT &&
                tokens[j + 2].text == "Sleep" &&
                tokens[j + 3].kind == TokenKind.SYMBOL &&
                tokens[j + 3].text == "(" &&
                reportedOffsets.add(t.startOffset)
            ) {
                val closeParen = findMatchingParen(tokens, j + 3)
                val endOffset = if (closeParen >= 0) tokens[closeParen].endOffset else tokens[j + 2].endOffset
                diagnostics.add(
                    ScriptLintDiagnostic(
                        line = t.line,
                        column = t.column,
                        severity = ScriptLintSeverity.WARNING,
                        reason = ScriptLintReason.TightSleepInLoop(functionName = "ll.Sleep"),
                        startOffset = t.startOffset,
                        endOffset = endOffset,
                    ),
                )
            }
        }
    }

    private fun hasSluaListGuardOrTrim(tokens: List<Token>, startIdx: Int, endIdx: Int, varName: String): Boolean {
        val cmpOps = setOf("<", "<=", ">", ">=", "==", "~=")
        for (j in startIdx..endIdx) {
            val t = tokens[j]
            // table.remove / table.clear
            if (t.kind == TokenKind.IDENT &&
                t.text == "table" &&
                j + 2 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "." &&
                tokens[j + 2].kind == TokenKind.IDENT &&
                (tokens[j + 2].text == "remove" || tokens[j + 2].text == "clear")
            ) {
                return true
            }
            // #varName compared with a limit
            if (t.kind == TokenKind.SYMBOL &&
                t.text == "#" &&
                j + 2 <= endIdx &&
                tokens[j + 1].kind == TokenKind.IDENT &&
                tokens[j + 1].text == varName &&
                tokens[j + 2].kind == TokenKind.SYMBOL &&
                tokens[j + 2].text in cmpOps
            ) {
                return true
            }
            // varName = {}
            if (t.kind == TokenKind.IDENT &&
                t.text == varName &&
                j + 3 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "=" &&
                tokens[j + 2].kind == TokenKind.SYMBOL &&
                tokens[j + 2].text == "{" &&
                tokens[j + 3].kind == TokenKind.SYMBOL &&
                tokens[j + 3].text == "}"
            ) {
                return true
            }
        }
        return false
    }

    private fun scanSluaBlockForUnguardedListGrowth(
        tokens: List<Token>,
        startIdx: Int,
        endIdx: Int,
        reportedOffsets: MutableSet<Int>,
        diagnostics: MutableList<ScriptLintDiagnostic>,
    ) {
        var j = startIdx
        while (j <= endIdx) {
            val t = tokens[j]
            // Pattern 1: table.insert(items, ...)
            if (t.kind == TokenKind.IDENT &&
                t.text == "table" &&
                j + 4 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "." &&
                tokens[j + 2].kind == TokenKind.IDENT &&
                tokens[j + 2].text == "insert" &&
                tokens[j + 3].kind == TokenKind.SYMBOL &&
                tokens[j + 3].text == "(" &&
                tokens[j + 4].kind == TokenKind.IDENT
            ) {
                val varName = tokens[j + 4].text
                if (!hasSluaListGuardOrTrim(tokens, startIdx, endIdx, varName) &&
                    reportedOffsets.add(t.startOffset)
                ) {
                    val closeParen = findMatchingParen(tokens, j + 3)
                    val endOffset = if (closeParen >= 0) tokens[closeParen].endOffset else tokens[j + 4].endOffset
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = t.line,
                            column = t.column,
                            severity = ScriptLintSeverity.WARNING,
                            reason = ScriptLintReason.UnguardedListGrowth(variableName = varName),
                            startOffset = t.startOffset,
                            endOffset = endOffset,
                        ),
                    )
                }
            }
            // Pattern 2: items[#items + 1] = ...
            if (t.kind == TokenKind.IDENT &&
                j + 7 <= endIdx &&
                tokens[j + 1].kind == TokenKind.SYMBOL &&
                tokens[j + 1].text == "[" &&
                tokens[j + 2].kind == TokenKind.SYMBOL &&
                tokens[j + 2].text == "#" &&
                tokens[j + 3].kind == TokenKind.IDENT &&
                tokens[j + 3].text == t.text &&
                tokens[j + 4].kind == TokenKind.SYMBOL &&
                tokens[j + 4].text == "+" &&
                tokens[j + 5].kind == TokenKind.NUMBER &&
                tokens[j + 5].text == "1" &&
                tokens[j + 6].kind == TokenKind.SYMBOL &&
                tokens[j + 6].text == "]" &&
                tokens[j + 7].kind == TokenKind.SYMBOL &&
                tokens[j + 7].text == "="
            ) {
                if (!hasSluaListGuardOrTrim(tokens, startIdx, endIdx, t.text) &&
                    reportedOffsets.add(t.startOffset)
                ) {
                    diagnostics.add(
                        ScriptLintDiagnostic(
                            line = t.line,
                            column = t.column,
                            severity = ScriptLintSeverity.WARNING,
                            reason = ScriptLintReason.UnguardedListGrowth(variableName = t.text),
                            startOffset = t.startOffset,
                            endOffset = tokens[j + 7].endOffset,
                        ),
                    )
                }
            }
            j++
        }
    }
}
