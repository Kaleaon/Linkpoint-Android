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

    internal const val LAZY_LIST_SET_HELPER: String =
        "list lazy_list_set(list L, integer i, list v)\n" +
            "{\n" +
            "    while (llGetListLength(L) < i)\n" +
            "        L = L + 0;\n" +
            "    return llListReplaceList(L, v, i, i);\n" +
            "}\n"

    fun lower(source: String): String {
        val out = StringBuilder(source.length + 64)
        var usedLazySet = false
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
                    val loweredIndex = lower(castMatch.indexExpr)
                    val getter = CAST_TYPES.getValue(castMatch.castType)
                    if (castMatch.castType == "list") {
                        out.append("$getter(${castMatch.listName}, $loweredIndex, $loweredIndex)")
                    } else {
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
                if (identEnd < source.length && source[identEnd] == '[' && ident !in RESERVED_NON_LIST_KEYWORDS) {
                    val closeBracket = findMatchingDelimiter(source, identEnd, '[', ']')
                    if (closeBracket > identEnd) {
                        val indexExpr = lower(source.substring(identEnd + 1, closeBracket).trim())
                        // Look ahead for single `=` (not `==`)
                        var afterBracket = closeBracket + 1
                        while (afterBracket < source.length && (source[afterBracket] == ' ' || source[afterBracket] == '\t')) {
                            afterBracket++
                        }
                        if (afterBracket < source.length &&
                            source[afterBracket] == '=' &&
                            (afterBracket + 1 >= source.length || source[afterBracket + 1] != '=')
                        ) {
                            val rhsStart = afterBracket + 1
                            val rhsEnd = findStatementEnd(source, rhsStart)
                            val rhsExpr = lower(source.substring(rhsStart, rhsEnd).trim())
                            out.append("$ident = lazy_list_set($ident, $indexExpr, [$rhsExpr])")
                            usedLazySet = true
                            i = rhsEnd
                            continue
                        } else {
                            out.append("llList2List($ident, $indexExpr, $indexExpr)")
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

        val transformed = out.toString()
        return if (usedLazySet && !transformed.contains("list lazy_list_set(")) {
            "$LAZY_LIST_SET_HELPER\n$transformed"
        } else {
            transformed
        }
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
        if (idx >= source.length || source[idx] != '[') return null
        val closeBracket = findMatchingDelimiter(source, idx, '[', ']')
        if (closeBracket <= idx) return null
        // Do not match if this is actually an assignment target
        var look = closeBracket + 1
        while (look < source.length && (source[look] == ' ' || source[look] == '\t')) look++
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
    )

    fun lower(source: String, diagnostics: MutableList<LslPreprocessorDiagnostic>): String {
        val out = StringBuilder(source.length + 64)
        var switchCounter = 0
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
                        val rawBody = source.substring(cursor + 1, closeBrace)
                        val loweredBody = lower(rawBody, diagnostics)
                        val indent = leadingIndentOfLine(source, i)
                        val loweredSwitch = emitSwitch(
                            switchExpr = switchExpr,
                            body = loweredBody,
                            indent = indent,
                            switchId = switchCounter++,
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
        val clauses = parseClauses(body)
        if (clauses.isEmpty()) {
            return "{}"
        }
        // Check if any non-default clause with a non-empty body lacks break/return (needs fallthrough jump)
        val needsFallthrough = clauses.dropLast(1).any { clause ->
            clause.body.isNotBlank() && !clause.hasBreak
        }
        return if (needsFallthrough) {
            emitFallthroughSwitch(switchExpr, clauses, indent, switchId)
        } else {
            emitIfElseSwitch(switchExpr, clauses, indent, diagnostics, sourceLine)
        }
    }

    private fun emitIfElseSwitch(
        switchExpr: String,
        clauses: List<SwitchClause>,
        indent: String,
        diagnostics: MutableList<LslPreprocessorDiagnostic>,
        sourceLine: Int,
    ): String {
        val sb = StringBuilder()
        var firstBranch = true
        var defaultClause: SwitchClause? = null

        for (clause in clauses) {
            if (clause.isDefault) {
                if (defaultClause != null) {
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
                defaultClause = clause
                continue
            }
            val condition = clause.caseExprs.joinToString(" || ") { expr ->
                if (clause.caseExprs.size > 1) "($switchExpr) == ($expr)" else "$switchExpr == $expr"
            }
            if (firstBranch) {
                sb.append("if ($condition) {\n")
                firstBranch = false
            } else {
                sb.append(" else if ($condition) {\n")
            }
            appendIndentedBody(sb, clause.body, "$indent    ")
            sb.append("$indent}")
        }

        if (defaultClause != null) {
            if (firstBranch) {
                sb.append("{\n")
            } else {
                sb.append(" else {\n")
            }
            appendIndentedBody(sb, defaultClause.body, "$indent    ")
            sb.append("$indent}")
        }

        return sb.toString()
    }

    private fun emitFallthroughSwitch(
        switchExpr: String,
        clauses: List<SwitchClause>,
        indent: String,
        switchId: Int,
    ): String {
        val sb = StringBuilder()
        val endLabel = "__lsl_sw_end_$switchId"
        sb.append("{\n")
        val innerIndent = "$indent    "
        var defaultLabel: String? = null
        val labels = clauses.indices.map { idx -> "__lsl_sw_${switchId}_$idx" }

        clauses.forEachIndexed { idx, clause ->
            if (clause.isDefault) {
                defaultLabel = labels[idx]
            } else {
                val condition = clause.caseExprs.joinToString(" || ") { expr ->
                    "($switchExpr) == ($expr)"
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

    private fun parseClauses(body: String): List<SwitchClause> {
        val rawSegments = ArrayList<Pair<String?, String>>() // null = default, else case expr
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
                val (cleanedBody, hadBreak) = stripTrailingBreak(trimmed)
                merged.add(
                    SwitchClause(
                        caseExprs = pendingCases.toList(),
                        isDefault = pendingDefault,
                        body = cleanedBody,
                        hasBreak = hadBreak || endsWithReturnOrJump(cleanedBody),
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
                ),
            )
        }
        val _ = rawSegments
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

    private fun stripTrailingBreak(body: String): Pair<String, Boolean> {
        val regex = Regex("""(?s)^(.*?)(?:^|\s|;)break\s*;\s*$""")
        val match = regex.matchEntire(body)
        if (match != null) {
            return match.groupValues[1].trim() to true
        }
        if (body.trim() == "break;") {
            return "" to true
        }
        return body to false
    }

    private fun endsWithReturnOrJump(body: String): Boolean {
        val trimmed = body.trimEnd()
        return Regex("""(?:^|\s|;)(?:return\b[^;]*|jump\s+[A-Za-z_][A-Za-z0-9_]*)\s*;$""").containsMatchIn(trimmed)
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
