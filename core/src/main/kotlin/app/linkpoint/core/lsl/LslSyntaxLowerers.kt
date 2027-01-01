package app.linkpoint.core.lsl

/**
 * Firestorm-compatible syntax lowering passes for LSL:
 * - [LslLazyListLowerer]: lowers `list[idx]` reads and `list[idx] = val` writes.
 * - [LslSwitchLowerer]: lowers `switch (expr) { case ...: ... break; default: ... }` into LSL `if`/`else if`/`else` (or jump-based fallthrough).
 * - [LslDeadCodeOptimizer]: strips unreachable top-level globals and user functions before `default` / `state` blocks.
 */
internal object LslLazyListLowerer {
    private val CAST_TYPES = mapOf(
        "integer" to "llList2Integer",
        "float" to "llList2Float",
        "string" to "llList2String",
        "key" to "llList2Key",
        "vector" to "llList2Vector",
        "rotation" to "llList2Rot",
        "list" to "llList2List",
    )

    internal const val LAZY_LIST_GET_HELPER: String =
        "list lazy_list_get(list L, integer i)\n" +
            "{\n" +
            "    return llList2List(L, i, i);\n" +
            "}\n"

    internal const val LAZY_LIST_SET_HELPER: String =
        "list lazy_list_set(list L, integer i, list v)\n" +
            "{\n" +
            "    while (llGetListLength(L) < i)\n" +
            "        L = L + 0;\n" +
            "    return llListReplaceList(L, v, i, i);\n" +
            "}\n"

    private class HelperUsage(
        var usedLazyGet: Boolean = false,
        var usedLazySet: Boolean = false,
    )

    fun lower(source: String): String {
        val usage = HelperUsage()
        val transformed = lowerInternal(source, usage)
        val helpers = StringBuilder()
        if (usage.usedLazyGet && !transformed.contains("list lazy_list_get(")) {
            helpers.append(LAZY_LIST_GET_HELPER).append('\n')
        }
        if (usage.usedLazySet && !transformed.contains("list lazy_list_set(")) {
            helpers.append(LAZY_LIST_SET_HELPER).append('\n')
        }
        return if (helpers.isNotEmpty()) {
            "$helpers$transformed"
        } else {
            transformed
        }
    }

    private fun lowerInternal(source: String, usage: HelperUsage): String {
        val out = StringBuilder(source.length + 64)
        var i = 0
        while (i < source.length) {
            val ch = source[i]
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '/') {
                val end = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '*') {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '"') {
                val end = LslMacroPreprocessor.findStringEnd(source, i)
                out.append(source, i, end)
                i = end
                continue
            }

            // Check typed cast read: (integer)myList[idx]
            if (ch == '(') {
                val castMatch = matchCastLazyRead(source, i)
                if (castMatch != null) {
                    val loweredIndex = lowerInternal(castMatch.indexExpr, usage)
                    if (castMatch.castType == "list") {
                        out.append("lazy_list_get(${castMatch.listName}, $loweredIndex)")
                        usage.usedLazyGet = true
                    } else {
                        val getter = CAST_TYPES.getValue(castMatch.castType)
                        out.append("$getter(${castMatch.listName}, $loweredIndex)")
                    }
                    i = castMatch.nextIndex
                    continue
                }
            }

            // Check identifier[idx] (either write `ident[idx] = rhs;` or read `ident[idx]`)
            if (LslMacroPreprocessor.isIdentStart(ch)) {
                var identEnd = i + 1
                while (identEnd < source.length && LslMacroPreprocessor.isIdentPart(source[identEnd])) {
                    identEnd++
                }
                val ident = source.substring(i, identEnd)
                var openBracket = identEnd
                while (openBracket < source.length && source[openBracket].isWhitespace()) {
                    openBracket++
                }
                if (openBracket < source.length && source[openBracket] == '[' && ident !in RESERVED_NON_LIST_KEYWORDS) {
                    val closeBracket = findMatchingDelimiter(source, openBracket, '[', ']')
                    if (closeBracket > openBracket) {
                        val indexExpr = lowerInternal(source.substring(openBracket + 1, closeBracket).trim(), usage)
                        // Look ahead for single `=` (not `==`)
                        var afterBracket = closeBracket + 1
                        while (afterBracket < source.length && source[afterBracket].isWhitespace()) {
                            afterBracket++
                        }
                        if (afterBracket < source.length &&
                            source[afterBracket] == '=' &&
                            (afterBracket + 1 >= source.length || source[afterBracket + 1] != '=')
                        ) {
                            val rhsStart = afterBracket + 1
                            val rhsEnd = findStatementEnd(source, rhsStart)
                            val rhsExpr = lowerInternal(source.substring(rhsStart, rhsEnd).trim(), usage)
                            out.append("$ident = lazy_list_set($ident, $indexExpr, [$rhsExpr])")
                            usage.usedLazySet = true
                            i = rhsEnd
                            continue
                        } else {
                            out.append("lazy_list_get($ident, $indexExpr)")
                            usage.usedLazyGet = true
                            i = closeBracket + 1
                            continue
                        }
                    }
                }
                out.append(ident)
                i = identEnd
                continue
            }

            out.append(ch)
            i++
        }

        return out.toString()
    }

    private data class CastLazyRead(
        val castType: String,
        val listName: String,
        val indexExpr: String,
        val nextIndex: Int,
    )

    private fun matchCastLazyRead(source: String, openParen: Int): CastLazyRead? {
        var idx = openParen + 1
        while (idx < source.length && source[idx].isWhitespace()) idx++
        val typeStart = idx
        while (idx < source.length && LslMacroPreprocessor.isIdentPart(source[idx])) idx++
        val typeName = source.substring(typeStart, idx)
        if (typeName !in CAST_TYPES) return null
        while (idx < source.length && source[idx].isWhitespace()) idx++
        if (idx >= source.length || source[idx] != ')') return null
        idx++
        while (idx < source.length && source[idx].isWhitespace()) idx++
        if (idx >= source.length || !LslMacroPreprocessor.isIdentStart(source[idx])) return null
        val identStart = idx
        while (idx < source.length && LslMacroPreprocessor.isIdentPart(source[idx])) idx++
        val ident = source.substring(identStart, idx)
        if (ident in RESERVED_NON_LIST_KEYWORDS) return null
        while (idx < source.length && source[idx].isWhitespace()) idx++
        if (idx >= source.length || source[idx] != '[') return null
        val closeBracket = findMatchingDelimiter(source, idx, '[', ']')
        if (closeBracket <= idx) return null
        // Do not match if this is actually an assignment target
        var look = closeBracket + 1
        while (look < source.length && source[look].isWhitespace()) look++
        if (look < source.length && source[look] == '=' && (look + 1 >= source.length || source[look + 1] != '=')) {
            return null
        }
        return CastLazyRead(
            castType = typeName,
            listName = ident,
            indexExpr = source.substring(idx + 1, closeBracket).trim(),
            nextIndex = closeBracket + 1,
        )
    }

    private val RESERVED_NON_LIST_KEYWORDS = setOf(
        "if", "else", "while", "for", "do", "switch", "case", "default", "return", "jump", "state",
    )
}

internal object LslSwitchLowerer {
    private data class SwitchClause(
        val caseExprs: List<String>,
        val isDefault: Boolean,
        val body: String,
        val hasBreak: Boolean,
        val usedEndLabel: Boolean,
    )

    private data class ProcessedClauseBody(
        val body: String,
        val hasTrailingBreak: Boolean,
        val endsWithReturnOrJump: Boolean,
        val usedEndLabel: Boolean,
    )

    fun lower(source: String, diagnostics: MutableList<LslPreprocessorDiagnostic>): String = lowerInternal(source, diagnostics, intArrayOf(0))

    private fun lowerInternal(
        source: String,
        diagnostics: MutableList<LslPreprocessorDiagnostic>,
        switchCounter: IntArray,
    ): String {
        val out = StringBuilder(source.length + 64)
        var i = 0
        while (i < source.length) {
            val ch = source[i]
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '/') {
                val end = source.indexOf('\n', i).let { if (it < 0) source.length else it }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < source.length && source[i + 1] == '*') {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                out.append(source, i, end)
                i = end
                continue
            }
            if (ch == '"') {
                val end = LslMacroPreprocessor.findStringEnd(source, i)
                out.append(source, i, end)
                i = end
                continue
            }
            if (LslMacroPreprocessor.isIdentStart(ch)) {
                var end = i + 1
                while (end < source.length && LslMacroPreprocessor.isIdentPart(source[end])) end++
                val word = source.substring(i, end)
                if (word == "switch") {
                    var cursor = skipWhitespaceAndComments(source, end)
                    if (cursor < source.length && source[cursor] == '(') {
                        val closeParen = findMatchingDelimiter(source, cursor, '(', ')')
                        if (closeParen < 0) {
                            diagnostics.add(
                                LslPreprocessorDiagnostic(
                                    severity = LslPreprocessorDiagnosticSeverity.ERROR,
                                    message = "Unterminated switch(...) expression",
                                    line = lineNumberAt(source, i),
                                    col = 1,
                                    code = LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_EXPRESSION,
                                ),
                            )
                            out.append(word)
                            i = end
                            continue
                        }
                        val switchExpr = source.substring(cursor + 1, closeParen).trim()
                        cursor = skipWhitespaceAndComments(source, closeParen + 1)
                        if (cursor >= source.length || source[cursor] != '{') {
                            diagnostics.add(
                                LslPreprocessorDiagnostic(
                                    severity = LslPreprocessorDiagnosticSeverity.ERROR,
                                    message = "Expected '{' after switch($switchExpr)",
                                    line = lineNumberAt(source, i),
                                    col = 1,
                                    code = LslPreprocessorDiagnosticCode.SWITCH_EXPECTED_OPEN_BRACE,
                                    args = listOf(switchExpr),
                                ),
                            )
                            out.append(word)
                            i = end
                            continue
                        }
                        val closeBrace = findMatchingDelimiter(source, cursor, '{', '}')
                        if (closeBrace < 0) {
                            diagnostics.add(
                                LslPreprocessorDiagnostic(
                                    severity = LslPreprocessorDiagnosticSeverity.ERROR,
                                    message = "Unterminated switch block (missing '}')",
                                    line = lineNumberAt(source, i),
                                    col = 1,
                                    code = LslPreprocessorDiagnosticCode.SWITCH_UNTERMINATED_BLOCK,
                                ),
                            )
                            out.append(word)
                            i = end
                            continue
                        }
                        val switchId = switchCounter[0]++
                        val rawBody = source.substring(cursor + 1, closeBrace)
                        val loweredBody = lowerInternal(rawBody, diagnostics, switchCounter)
                        val indent = leadingIndentOfLine(source, i)
                        val loweredSwitch = emitSwitch(
                            switchExpr = switchExpr,
                            body = loweredBody,
                            indent = indent,
                            switchId = switchId,
                            diagnostics = diagnostics,
                            sourceLine = lineNumberAt(source, i),
                        )
                        out.append(loweredSwitch)
                        i = closeBrace + 1
                        continue
                    }
                }
                out.append(word)
                i = end
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun emitSwitch(
        switchExpr: String,
        body: String,
        indent: String,
        switchId: Int,
        diagnostics: MutableList<LslPreprocessorDiagnostic>,
        sourceLine: Int,
    ): String {
        val endLabel = "__lsl_sw_end_$switchId"
        val clauses = parseClauses(body, endLabel)
        if (clauses.isEmpty()) {
            return "{}"
        }
        var seenDefault = false
        for (clause in clauses) {
            if (clause.isDefault) {
                if (seenDefault) {
                    diagnostics.add(
                        LslPreprocessorDiagnostic(
                            severity = LslPreprocessorDiagnosticSeverity.ERROR,
                            message = "Duplicate default: label in switch($switchExpr)",
                            line = sourceLine,
                            col = 1,
                            code = LslPreprocessorDiagnosticCode.SWITCH_DUPLICATE_DEFAULT,
                            args = listOf(switchExpr),
                        ),
                    )
                }
                seenDefault = true
            }
        }
        // Check if any non-default clause with a non-empty body lacks break/return (needs fallthrough jump)
        val needsFallthrough = clauses.dropLast(1).any { clause ->
            clause.body.isNotBlank() && !clause.hasBreak
        }
        return if (needsFallthrough) {
            emitFallthroughSwitch(switchExpr, clauses, indent, switchId, endLabel)
        } else {
            emitIfElseSwitch(switchExpr, clauses, indent, switchId, endLabel)
        }
    }

    private fun emitIfElseSwitch(
        switchExpr: String,
        clauses: List<SwitchClause>,
        indent: String,
        switchId: Int,
        endLabel: String,
    ): String {
        val sb = StringBuilder()
        val innerIndent = "$indent    "
        val valName = "__lsl_sw_val_$switchId"
        var firstBranch = true
        var defaultClause: SwitchClause? = null
        val needsEndLabel = clauses.any { it.usedEndLabel }

        sb.append("{\n")
        sb.append("${innerIndent}list $valName = [($switchExpr)];\n")

        for (clause in clauses) {
            if (clause.isDefault) {
                defaultClause = clause
                continue
            }
            val condition = clause.caseExprs.joinToString(" || ") { expr ->
                "llListFindList($valName, [($expr)]) != -1"
            }
            if (firstBranch) {
                sb.append("${innerIndent}if ($condition) {\n")
                firstBranch = false
            } else {
                sb.append(" else if ($condition) {\n")
            }
            appendIndentedBody(sb, clause.body, "$innerIndent    ")
            sb.append("$innerIndent}")
        }

        if (defaultClause != null) {
            if (firstBranch) {
                sb.append("$innerIndent{\n")
            } else {
                sb.append(" else {\n")
            }
            appendIndentedBody(sb, defaultClause.body, "$innerIndent    ")
            sb.append("$innerIndent}")
        }
        if (!firstBranch || defaultClause != null) {
            sb.append('\n')
        }
        if (needsEndLabel) {
            sb.append("$innerIndent@$endLabel;\n")
        }
        sb.append("$indent}")
        return sb.toString()
    }

    private fun emitFallthroughSwitch(
        switchExpr: String,
        clauses: List<SwitchClause>,
        indent: String,
        switchId: Int,
        endLabel: String,
    ): String {
        val sb = StringBuilder()
        val valName = "__lsl_sw_val_$switchId"
        sb.append("{\n")
        val innerIndent = "$indent    "
        sb.append("${innerIndent}list $valName = [($switchExpr)];\n")
        var defaultLabel: String? = null
        val labels = clauses.indices.map { idx -> "__lsl_sw_${switchId}_$idx" }

        clauses.forEachIndexed { idx, clause ->
            if (clause.isDefault) {
                defaultLabel = labels[idx]
            } else {
                val condition = clause.caseExprs.joinToString(" || ") { expr ->
                    "llListFindList($valName, [($expr)]) != -1"
                }
                sb.append("${innerIndent}if ($condition) jump ${labels[idx]};\n")
            }
        }
        sb.append("${innerIndent}jump ${defaultLabel ?: endLabel};\n")

        clauses.forEachIndexed { idx, clause ->
            sb.append("$innerIndent@${labels[idx]};\n")
            appendIndentedBody(sb, clause.body, innerIndent)
            if (clause.hasBreak) {
                sb.append("${innerIndent}jump $endLabel;\n")
            }
        }
        sb.append("$innerIndent@$endLabel;\n")
        sb.append("$indent}")
        return sb.toString()
    }

    private fun parseClauses(body: String, endLabel: String): List<SwitchClause> {
        var i = 0
        var braceDepth = 0
        var parenDepth = 0
        var currentLabel: String? = null
        var hasCurrentLabel = false
        var isCurrentDefault = false
        var segmentStart = 0

        val entries = ArrayList<Triple<String?, Boolean, String>>() // (caseExpr, isDefault, rawBody)

        while (i < body.length) {
            val ch = body[i]
            if (ch == '/' && i + 1 < body.length && body[i + 1] == '/') {
                i = body.indexOf('\n', i).let { if (it < 0) body.length else it + 1 }
                continue
            }
            if (ch == '/' && i + 1 < body.length && body[i + 1] == '*') {
                i = body.indexOf("*/", i + 2).let { if (it < 0) body.length else it + 2 }
                continue
            }
            if (ch == '"') {
                i = LslMacroPreprocessor.findStringEnd(body, i)
                continue
            }
            when (ch) {
                '{' -> braceDepth++
                '}' -> braceDepth = (braceDepth - 1).coerceAtLeast(0)
                '(' -> parenDepth++
                ')' -> parenDepth = (parenDepth - 1).coerceAtLeast(0)
            }
            if (braceDepth == 0 && parenDepth == 0 && LslMacroPreprocessor.isIdentStart(ch)) {
                var end = i + 1
                while (end < body.length && LslMacroPreprocessor.isIdentPart(body[end])) end++
                val word = body.substring(i, end)
                if (word == "case") {
                    val colon = findTopLevelColon(body, end)
                    if (colon > end) {
                        if (hasCurrentLabel) {
                            entries.add(Triple(currentLabel, isCurrentDefault, body.substring(segmentStart, i)))
                        }
                        currentLabel = body.substring(end, colon).trim()
                        isCurrentDefault = false
                        hasCurrentLabel = true
                        segmentStart = colon + 1
                        i = colon + 1
                        continue
                    }
                } else if (word == "default") {
                    val after = skipWhitespaceAndComments(body, end)
                    if (after < body.length && body[after] == ':') {
                        if (hasCurrentLabel) {
                            entries.add(Triple(currentLabel, isCurrentDefault, body.substring(segmentStart, i)))
                        }
                        currentLabel = null
                        isCurrentDefault = true
                        hasCurrentLabel = true
                        segmentStart = after + 1
                        i = after + 1
                        continue
                    }
                }
                i = end
                continue
            }
            i++
        }
        if (hasCurrentLabel) {
            entries.add(Triple(currentLabel, isCurrentDefault, body.substring(segmentStart)))
        }

        // Merge consecutive empty `case a: case b:` labels into a single clause
        val merged = ArrayList<SwitchClause>()
        val pendingCases = ArrayList<String>()
        var pendingDefault = false
        for ((expr, isDef, segBody) in entries) {
            if (isDef) {
                pendingDefault = true
            } else if (expr != null) {
                pendingCases.add(expr)
            }
            val trimmed = segBody.trim()
            if (trimmed.isNotEmpty()) {
                val processed = processClauseBody(trimmed, endLabel)
                merged.add(
                    SwitchClause(
                        caseExprs = pendingCases.toList(),
                        isDefault = pendingDefault,
                        body = processed.body,
                        hasBreak = processed.hasTrailingBreak || processed.endsWithReturnOrJump,
                        usedEndLabel = processed.usedEndLabel,
                    ),
                )
                pendingCases.clear()
                pendingDefault = false
            }
        }
        if (pendingCases.isNotEmpty() || pendingDefault) {
            merged.add(
                SwitchClause(
                    caseExprs = pendingCases.toList(),
                    isDefault = pendingDefault,
                    body = "",
                    hasBreak = true,
                    usedEndLabel = false,
                ),
            )
        }
        return merged
    }

    private fun findTopLevelColon(text: String, start: Int): Int {
        var i = start
        var paren = 0
        var bracket = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '"') {
                i = LslMacroPreprocessor.findStringEnd(text, i)
                continue
            }
            when (c) {
                '(' -> paren++
                ')' -> paren = (paren - 1).coerceAtLeast(0)
                '[' -> bracket++
                ']' -> bracket = (bracket - 1).coerceAtLeast(0)
                ':' -> if (paren == 0 && bracket == 0) return i
                ';', '{', '}' -> if (paren == 0 && bracket == 0) return -1
            }
            i++
        }
        return -1
    }

    private fun processClauseBody(body: String, endLabel: String): ProcessedClauseBody {
        val out = StringBuilder(body.length + 32)
        val braceIsLoopStack = ArrayDeque<Boolean>()
        var loopBraceDepth = 0
        val singleStmtLoopBraceDepths = ArrayList<Int>()
        var loopBraceOpenOffset = -1
        var singleStmtLoopStartOffset = -1
        var parenDepth = 0
        var prevToken: String? = null
        var hasTrailingBreak = false
        var endsWithReturnOrJump = false
        var usedEndLabel = false

        var i = 0
        while (i < body.length) {
            if (i == singleStmtLoopStartOffset) {
                singleStmtLoopBraceDepths.add(braceIsLoopStack.size)
                singleStmtLoopStartOffset = -1
            }
            val ch = body[i]
            if (ch.isWhitespace()) {
                out.append(ch)
                i++
                continue
            }
            if (ch == '/' && i + 1 < body.length && body[i + 1] == '/') {
                val end = body.indexOf('\n', i).let { if (it < 0) body.length else it }
                out.append(body, i, end)
                i = end
                continue
            }
            if (ch == '/' && i + 1 < body.length && body[i + 1] == '*') {
                val end = body.indexOf("*/", i + 2).let { if (it < 0) body.length else it + 2 }
                out.append(body, i, end)
                i = end
                continue
            }
            if (ch == '"') {
                val end = LslMacroPreprocessor.findStringEnd(body, i)
                out.append(body, i, end)
                prevToken = "\""
                i = end
                continue
            }

            if (ch == '{') {
                val isLoopBrace = i == loopBraceOpenOffset
                if (isLoopBrace) {
                    loopBraceOpenOffset = -1
                    loopBraceDepth++
                }
                braceIsLoopStack.addLast(isLoopBrace)
                out.append(ch)
                prevToken = "{"
                i++
                continue
            }
            if (ch == '}') {
                if (braceIsLoopStack.isNotEmpty() && braceIsLoopStack.removeLast()) {
                    loopBraceDepth = (loopBraceDepth - 1).coerceAtLeast(0)
                }
                out.append(ch)
                prevToken = "}"
                i++
                continue
            }
            if (ch == '(') {
                parenDepth++
                out.append(ch)
                prevToken = "("
                i++
                continue
            }
            if (ch == ')') {
                parenDepth = (parenDepth - 1).coerceAtLeast(0)
                out.append(ch)
                prevToken = ")"
                i++
                continue
            }
            if (ch == ';') {
                if (parenDepth == 0) {
                    while (singleStmtLoopBraceDepths.isNotEmpty() &&
                        singleStmtLoopBraceDepths.last() == braceIsLoopStack.size
                    ) {
                        val _ = singleStmtLoopBraceDepths.removeAt(singleStmtLoopBraceDepths.lastIndex)
                    }
                }
                out.append(ch)
                prevToken = ";"
                i++
                continue
            }

            if (LslMacroPreprocessor.isIdentStart(ch)) {
                var end = i + 1
                while (end < body.length && LslMacroPreprocessor.isIdentPart(body[end])) end++
                val word = body.substring(i, end)

                if (parenDepth == 0 && (word == "while" || word == "for")) {
                    val openParen = skipWhitespaceAndComments(body, end)
                    if (openParen < body.length && body[openParen] == '(') {
                        val closeParen = findMatchingDelimiter(body, openParen, '(', ')')
                        if (closeParen > openParen) {
                            val afterParen = skipWhitespaceAndComments(body, closeParen + 1)
                            if (afterParen < body.length && body[afterParen] == '{') {
                                loopBraceOpenOffset = afterParen
                            } else if (afterParen < body.length && body[afterParen] != ';') {
                                singleStmtLoopStartOffset = afterParen
                            }
                        }
                    }
                    out.append(word)
                    prevToken = word
                    i = end
                    continue
                }

                if (parenDepth == 0 && word == "do") {
                    val afterDo = skipWhitespaceAndComments(body, end)
                    if (afterDo < body.length && body[afterDo] == '{') {
                        loopBraceOpenOffset = afterDo
                    } else if (afterDo < body.length && body[afterDo] != ';') {
                        singleStmtLoopStartOffset = afterDo
                    }
                    out.append(word)
                    prevToken = word
                    i = end
                    continue
                }

                val inInnerLoop = loopBraceDepth > 0 || singleStmtLoopBraceDepths.isNotEmpty()
                if (word == "break" && !inInnerLoop) {
                    val afterBreak = skipWhitespaceAndComments(body, end)
                    if (afterBreak < body.length && body[afterBreak] == ';') {
                        val afterSemi = skipWhitespaceAndComments(body, afterBreak + 1)
                        val isUnconditionalTopLevel =
                            braceIsLoopStack.isEmpty() &&
                                parenDepth == 0 &&
                                (prevToken == null || prevToken == ";" || prevToken == "}")
                        if (isUnconditionalTopLevel && afterSemi >= body.length) {
                            hasTrailingBreak = true
                        } else {
                            out.append("jump ").append(endLabel).append(';')
                            usedEndLabel = true
                        }
                        prevToken = ";"
                        i = afterBreak + 1
                        continue
                    }
                }

                if (braceIsLoopStack.isEmpty() &&
                    parenDepth == 0 &&
                    (prevToken == null || prevToken == ";" || prevToken == "}")
                ) {
                    if (word == "return") {
                        val semi = findStatementEnd(body, end)
                        if (semi < body.length && body[semi] == ';' && skipWhitespaceAndComments(body, semi + 1) >= body.length) {
                            endsWithReturnOrJump = true
                        }
                    } else if (word == "jump") {
                        val labelStart = skipWhitespaceAndComments(body, end)
                        if (labelStart < body.length && LslMacroPreprocessor.isIdentStart(body[labelStart])) {
                            var labelEnd = labelStart + 1
                            while (labelEnd < body.length && LslMacroPreprocessor.isIdentPart(body[labelEnd])) labelEnd++
                            val semi = skipWhitespaceAndComments(body, labelEnd)
                            if (semi < body.length && body[semi] == ';' && skipWhitespaceAndComments(body, semi + 1) >= body.length) {
                                endsWithReturnOrJump = true
                            }
                        }
                    }
                }

                out.append(word)
                prevToken = word
                i = end
                continue
            }

            out.append(ch)
            prevToken = ch.toString()
            i++
        }

        return ProcessedClauseBody(
            body = out.toString().trim(),
            hasTrailingBreak = hasTrailingBreak,
            endsWithReturnOrJump = endsWithReturnOrJump,
            usedEndLabel = usedEndLabel,
        )
    }

    private fun appendIndentedBody(sb: StringBuilder, body: String, indent: String) {
        if (body.isBlank()) return
        for (line in body.lines()) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                sb.append(indent).append(trimmed).append('\n')
            }
        }
    }
}

internal object LslDeadCodeOptimizer {
    private val LSL_TYPES = setOf("integer", "float", "string", "key", "vector", "rotation", "list")

    internal data class OptimizationOutput(
        val text: String,
        val strippedCount: Int,
    )

    private data class TopLevelDecl(
        val name: String,
        val startOffset: Int,
        val endOffset: Int,
        val referencedIdentifiers: Set<String>,
        val isStateOrRoot: Boolean,
    )

    fun optimize(source: String): OptimizationOutput {
        val decls = parseTopLevelDeclarations(source)
        if (decls.none { !it.isStateOrRoot }) {
            return OptimizationOutput(text = source, strippedCount = 0)
        }

        val declByName = HashMap<String, TopLevelDecl>()
        for (decl in decls) {
            if (!decl.isStateOrRoot) {
                declByName[decl.name] = decl
            }
        }

        val liveNames = HashSet<String>()
        val queue = ArrayDeque<String>()
        for (decl in decls) {
            if (decl.isStateOrRoot) {
                for (ref in decl.referencedIdentifiers) {
                    if (ref in declByName && liveNames.add(ref)) {
                        queue.addLast(ref)
                    }
                }
            }
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val decl = declByName[current] ?: continue
            for (ref in decl.referencedIdentifiers) {
                if (ref != current && ref in declByName && liveNames.add(ref)) {
                    queue.addLast(ref)
                }
            }
        }

        val deadDecls = decls.filter { !it.isStateOrRoot && it.name !in liveNames }
        if (deadDecls.isEmpty()) {
            return OptimizationOutput(text = source, strippedCount = 0)
        }

        val out = StringBuilder(source.length)
        var cursor = 0
        for (dead in deadDecls.sortedBy { it.startOffset }) {
            if (dead.startOffset > cursor) {
                out.append(source, cursor, dead.startOffset)
            }
            cursor = dead.endOffset
            // Also swallow a single trailing newline left behind by the removed declaration
            if (cursor < source.length && source[cursor] == '\n') {
                cursor++
            }
        }
        if (cursor < source.length) {
            out.append(source, cursor, source.length)
        }
        return OptimizationOutput(
            text = out.toString().replace(Regex("\n{3,}"), "\n\n").trimStart('\n'),
            strippedCount = deadDecls.size,
        )
    }

    private fun parseTopLevelDeclarations(source: String): List<TopLevelDecl> {
        val result = ArrayList<TopLevelDecl>()
        var i = 0
        while (i < source.length) {
            i = skipWhitespaceAndComments(source, i)
            if (i >= source.length) break
            val declStart = i
            if (!LslMacroPreprocessor.isIdentStart(source[i])) {
                i++
                continue
            }
            val firstWordEnd = readIdentifierEnd(source, i)
            val firstWord = source.substring(i, firstWordEnd)

            // `default { ... }`
            if (firstWord == "default") {
                val brace = skipWhitespaceAndComments(source, firstWordEnd)
                if (brace < source.length && source[brace] == '{') {
                    val closeBrace = findMatchingDelimiter(source, brace, '{', '}')
                    if (closeBrace > brace) {
                        val blockText = source.substring(brace, closeBrace + 1)
                        result.add(
                            TopLevelDecl(
                                name = "default",
                                startOffset = declStart,
                                endOffset = closeBrace + 1,
                                referencedIdentifiers = collectIdentifiers(blockText),
                                isStateOrRoot = true,
                            ),
                        )
                        i = closeBrace + 1
                        continue
                    }
                }
                break
            }

            // `state foo { ... }`
            if (firstWord == "state") {
                val nameStart = skipWhitespaceAndComments(source, firstWordEnd)
                val nameEnd = if (nameStart < source.length && LslMacroPreprocessor.isIdentStart(source[nameStart])) {
                    readIdentifierEnd(source, nameStart)
                } else {
                    nameStart
                }
                val brace = skipWhitespaceAndComments(source, nameEnd)
                if (brace < source.length && source[brace] == '{') {
                    val closeBrace = findMatchingDelimiter(source, brace, '{', '}')
                    if (closeBrace > brace) {
                        val blockText = source.substring(brace, closeBrace + 1)
                        result.add(
                            TopLevelDecl(
                                name = "state_${source.substring(nameStart, nameEnd)}",
                                startOffset = declStart,
                                endOffset = closeBrace + 1,
                                referencedIdentifiers = collectIdentifiers(blockText),
                                isStateOrRoot = true,
                            ),
                        )
                        i = closeBrace + 1
                        continue
                    }
                }
                break
            }

            // Check typed declaration: `type name(...) { ... }` or `type name [= expr];`
            if (firstWord in LSL_TYPES) {
                val nameStart = skipWhitespaceAndComments(source, firstWordEnd)
                if (nameStart >= source.length || !LslMacroPreprocessor.isIdentStart(source[nameStart])) {
                    i = firstWordEnd
                    continue
                }
                val nameEnd = readIdentifierEnd(source, nameStart)
                val declName = source.substring(nameStart, nameEnd)
                val afterName = skipWhitespaceAndComments(source, nameEnd)
                if (afterName < source.length && source[afterName] == '(') {
                    val closeParen = findMatchingDelimiter(source, afterName, '(', ')')
                    if (closeParen < 0) break
                    val brace = skipWhitespaceAndComments(source, closeParen + 1)
                    if (brace < source.length && source[brace] == '{') {
                        val closeBrace = findMatchingDelimiter(source, brace, '{', '}')
                        if (closeBrace > brace) {
                            val bodyText = source.substring(brace, closeBrace + 1)
                            result.add(
                                TopLevelDecl(
                                    name = declName,
                                    startOffset = declStart,
                                    endOffset = closeBrace + 1,
                                    referencedIdentifiers = collectIdentifiers(bodyText),
                                    isStateOrRoot = false,
                                ),
                            )
                            i = closeBrace + 1
                            continue
                        }
                    }
                } else {
                    val semi = findStatementEnd(source, afterName)
                    if (semi < source.length && source[semi] == ';') {
                        val initText = source.substring(afterName, semi)
                        result.add(
                            TopLevelDecl(
                                name = declName,
                                startOffset = declStart,
                                endOffset = semi + 1,
                                referencedIdentifiers = collectIdentifiers(initText),
                                isStateOrRoot = false,
                            ),
                        )
                        i = semi + 1
                        continue
                    }
                }
            }

            // Void user function: `funcName(...) { ... }`
            val afterFirst = skipWhitespaceAndComments(source, firstWordEnd)
            if (afterFirst < source.length && source[afterFirst] == '(') {
                val closeParen = findMatchingDelimiter(source, afterFirst, '(', ')')
                if (closeParen > afterFirst) {
                    val brace = skipWhitespaceAndComments(source, closeParen + 1)
                    if (brace < source.length && source[brace] == '{') {
                        val closeBrace = findMatchingDelimiter(source, brace, '{', '}')
                        if (closeBrace > brace) {
                            val bodyText = source.substring(brace, closeBrace + 1)
                            result.add(
                                TopLevelDecl(
                                    name = firstWord,
                                    startOffset = declStart,
                                    endOffset = closeBrace + 1,
                                    referencedIdentifiers = collectIdentifiers(bodyText),
                                    isStateOrRoot = false,
                                ),
                            )
                            i = closeBrace + 1
                            continue
                        }
                    }
                }
            }

            i = firstWordEnd
        }
        return result
    }

    private fun collectIdentifiers(text: String): Set<String> {
        val ids = HashSet<String>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '/' && i + 1 < text.length && text[i + 1] == '/') {
                i = text.indexOf('\n', i).let { if (it < 0) text.length else it + 1 }
                continue
            }
            if (ch == '/' && i + 1 < text.length && text[i + 1] == '*') {
                i = text.indexOf("*/", i + 2).let { if (it < 0) text.length else it + 2 }
                continue
            }
            if (ch == '"') {
                i = LslMacroPreprocessor.findStringEnd(text, i)
                continue
            }
            if (LslMacroPreprocessor.isIdentStart(ch)) {
                val end = readIdentifierEnd(text, i)
                val _ = ids.add(text.substring(i, end))
                i = end
                continue
            }
            i++
        }
        return ids
    }

    private fun readIdentifierEnd(text: String, start: Int): Int {
        var idx = start + 1
        while (idx < text.length && LslMacroPreprocessor.isIdentPart(text[idx])) idx++
        return idx
    }
}

private fun skipWhitespaceAndComments(source: String, start: Int): Int {
    var i = start
    while (i < source.length) {
        val c = source[i]
        if (c.isWhitespace()) {
            i++
            continue
        }
        if (c == '/' && i + 1 < source.length && source[i + 1] == '/') {
            i = source.indexOf('\n', i).let { if (it < 0) source.length else it + 1 }
            continue
        }
        if (c == '/' && i + 1 < source.length && source[i + 1] == '*') {
            i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
            continue
        }
        break
    }
    return i
}

private fun findMatchingDelimiter(source: String, openIndex: Int, openChar: Char, closeChar: Char): Int {
    var depth = 0
    var i = openIndex
    while (i < source.length) {
        val c = source[i]
        if (c == '/' && i + 1 < source.length && source[i + 1] == '/') {
            i = source.indexOf('\n', i).let { if (it < 0) source.length else it + 1 }
            continue
        }
        if (c == '/' && i + 1 < source.length && source[i + 1] == '*') {
            i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
            continue
        }
        if (c == '"') {
            i = LslMacroPreprocessor.findStringEnd(source, i)
            continue
        }
        if (c == openChar) {
            depth++
        } else if (c == closeChar) {
            depth--
            if (depth == 0) return i
        }
        i++
    }
    return -1
}

private fun findStatementEnd(source: String, start: Int): Int {
    var paren = 0
    var bracket = 0
    var brace = 0
    var i = start
    while (i < source.length) {
        val c = source[i]
        if (c == '/' && i + 1 < source.length && source[i + 1] == '/') {
            i = source.indexOf('\n', i).let { if (it < 0) source.length else it + 1 }
            continue
        }
        if (c == '/' && i + 1 < source.length && source[i + 1] == '*') {
            i = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
            continue
        }
        if (c == '"') {
            i = LslMacroPreprocessor.findStringEnd(source, i)
            continue
        }
        when (c) {
            '(' -> paren++
            ')' -> if (paren == 0 && bracket == 0 && brace == 0) return i else paren--
            '[' -> bracket++
            ']' -> bracket = (bracket - 1).coerceAtLeast(0)
            '{' -> brace++
            '}' -> if (paren == 0 && bracket == 0 && brace == 0) return i else brace--
            ';' -> if (paren == 0 && bracket == 0 && brace == 0) return i
        }
        i++
    }
    return source.length
}

private fun lineNumberAt(source: String, offset: Int): Int {
    var line = 1
    val clamped = offset.coerceIn(0, source.length)
    for (i in 0 until clamped) {
        if (source[i] == '\n') line++
    }
    return line
}

private fun leadingIndentOfLine(source: String, offset: Int): String {
    val lineStart = source.lastIndexOf('\n', (offset - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
    var i = lineStart
    while (i < offset && (source[i] == ' ' || source[i] == '\t')) i++
    return source.substring(lineStart, i)
}
