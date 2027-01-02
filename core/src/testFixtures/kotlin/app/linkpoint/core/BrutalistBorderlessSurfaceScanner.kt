package app.linkpoint.core

import java.io.File

/**
 * Static guardrail scanner ensuring:
 * 1. `ThemedSurface`, `ThemedViewportOverlay`, `ThemedClickableSurface`, and
 *    `ThemedToggleableSurface` calls with `useDefaultBorder = false` across every UI module root
 *    declared in `tools/ci/ui_token_exemption_manifest.json` explicitly declare their Brutalist
 *    border intent via `allowBorderlessInBrutalist = ...` or supply a verified non-null `border`
 *    (or `borderColor`) argument.
 * 2. Bordered themed surface calls that keep default borders active do not wrap a direct
 *    unpadded `Column` whose first or last child is a flush `ThemedHorizontalDivider` (which
 *    creates a 2dp double edge border in Brutalist mode).
 *
 * In Brutalist mode, these themed surface wrappers enforce a four-sided 1dp default border
 * whenever `border` is `null` and `allowBorderlessInBrutalist` is `false`, even when
 * `useDefaultBorder = false`. Docked bars with their own edge dividers and intentionally
 * borderless rows must pass `useDefaultBorder = false` and `allowBorderlessInBrutalist = true`,
 * while cards, tiles, and badges that intentionally rely on Brutalist's 1dp default border must
 * pass `allowBorderlessInBrutalist = false` explicitly when disabling default borders.
 */
object BrutalistBorderlessSurfaceScanner {

    enum class ViolationKind {
        UNOPTED_BORDERLESS_SURFACE,
        DOUBLE_BORDER_DOCKED_SURFACE,
    }

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
        val wrapperName: String = "ThemedSurface",
        val kind: ViolationKind = ViolationKind.UNOPTED_BORDERLESS_SURFACE,
    ) {
        override fun toString(): String = when (kind) {
            ViolationKind.UNOPTED_BORDERLESS_SURFACE ->
                "$filePath:$lineNumber: $wrapperName(..., useDefaultBorder = false) omits " +
                    "allowBorderlessInBrutalist and does not supply a verified non-null border -> ${line.trim()}"

            ViolationKind.DOUBLE_BORDER_DOCKED_SURFACE ->
                "$filePath:$lineNumber: $wrapperName keeps default borders active while wrapping a direct " +
                    "Column with a flush leading/trailing ThemedHorizontalDivider (pass useDefaultBorder = false " +
                    "and allowBorderlessInBrutalist = true) -> ${line.trim()}"
        }
    }

    private enum class Edge {
        TOP,
        BOTTOM,
    }

    private val THEMED_SURFACE_CALL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])(ThemedSurface|ThemedViewportOverlay|ThemedClickableSurface|ThemedToggleableSurface)\s*(?:\(|(?=\{))""",
    )
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val USE_DEFAULT_BORDER_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val USE_DEFAULT_BORDER_FALSE_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*false$""")
    private val USE_DEFAULT_BORDER_TRUE_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*true$""")
    private val ALLOW_BORDERLESS_ARG_REGEX = Regex("""^allowBorderlessInBrutalist\s*=""")
    private val CONTENT_PADDING_ARG_REGEX = Regex("""^contentPadding\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val CONTENT_LAMBDA_ARG_REGEX = Regex("""^content\s*=\s*(\{.+})$""", RegexOption.DOT_MATCHES_ALL)
    private val BORDER_ARG_REGEX = Regex("""^border\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val BORDER_COLOR_ARG_REGEX = Regex("""^borderColor\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val NULL_EQUALITY_CHECK_REGEX = Regex("""[!=]==?\s*null\b""")
    private val NULL_LITERAL_REGEX = Regex("""\bnull\b""")
    private val NULLABLE_BORDER_OPERATOR_REGEX = Regex("""\?\.|\btakeIf\b|\btakeUnless\b|\bas\?""")
    private val DIRECT_COLUMN_CALL_REGEX = Regex("""^Column\s*(?:\(|(?=\{))""")
    private val HORIZONTAL_DIVIDER_CALL_REGEX = Regex("""^ThemedHorizontalDivider\s*\(""")
    private val IF_STATEMENT_REGEX = Regex("""^if\s*\(""")
    private val PADDING_CALL_REGEX = Regex("""(?<![A-Za-z0-9_])padding\s*\(""")
    private val PADDING_VALUES_CALL_REGEX = Regex("""^PaddingValues\s*\(""")
    private val ZERO_DP_REGEX = Regex("""^0(?:\.0+)?\.dp$""")
    private val NON_UI_DECLARATION_REGEX = Regex("""^(?:val|var|fun|LaunchedEffect|DisposableEffect|SideEffect)\b""")
    private val CONTINUATION_PREFIX_REGEX = Regex("""^(?:\.|\?\.|\{|else\b|catch\b|finally\b|\+|-|\*|/|%|&&|\|\||\?:|==|!=|=|,)""")
    private val CONTINUATION_SUFFIX_REGEX = Regex("""(?:=|\+|-|\*|/|%|&&|\|\||\?:|,|\.|->|:)$""")

    fun resolveMainKotlinRoots(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun scanManifestUiModules(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<Violation> {
        val mainRoots = resolveMainKotlinRoots(repoRoot)
        check(mainRoots.isNotEmpty()) {
            "Expected at least one main Kotlin root from ${UiSourceRootManifest.MANIFEST_REL_PATH} under ${repoRoot.absolutePath}"
        }
        val violations = mutableListOf<Violation>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeMainKotlinFiles(repoRoot)) {
            violations += scanSource(repoRelativePath, file.readText())
        }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
    ): List<Violation> {
        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<Violation>()

        for (match in THEMED_SURFACE_CALL_REGEX.findAll(masked)) {
            val wrapperName = match.groupValues[1]
            val callStart = match.range.first
            val prefixStart = (callStart - 16).coerceAtLeast(0)
            val prefix = masked.substring(prefixStart, callStart)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }

            val hasParens = masked[match.range.last] == '('
            val topLevelArgs: List<String>
            val afterArgsIdx: Int
            if (hasParens) {
                val openParenIdx = match.range.last
                val closeParenIdx = findMatchingDelimiter(masked, openParenIdx, '(', ')') ?: continue
                val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
                topLevelArgs = splitTopLevelArgs(argsMasked)
                afterArgsIdx = closeParenIdx + 1
            } else {
                topLevelArgs = emptyList()
                afterArgsIdx = match.range.last + 1
            }

            val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
            val hasExplicitBrutalistOpt = topLevelArgs.any { ALLOW_BORDERLESS_ARG_REGEX.containsMatchIn(it) }

            if (disablesDefaultBorder) {
                if (hasExplicitBrutalistOpt) {
                    continue
                }

                val hasVerifiedNonNullBorder = topLevelArgs.any { arg ->
                    val borderMatch = BORDER_ARG_REGEX.matchEntire(arg)
                    val borderColorMatch = BORDER_COLOR_ARG_REGEX.matchEntire(arg)
                    when {
                        borderMatch != null -> isVerifiedNonNullBorderExpression(borderMatch.groupValues[1])
                        borderColorMatch != null -> isVerifiedNonNullBorderExpression(borderColorMatch.groupValues[1])
                        else -> false
                    }
                }
                if (hasVerifiedNonNullBorder) {
                    continue
                }

                val lineNumber = lineNumberForOffset(lineStarts, callStart)
                val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLine,
                    wrapperName = wrapperName,
                    kind = ViolationKind.UNOPTED_BORDERLESS_SURFACE,
                )
                continue
            }

            val hasAnyUseDefaultBorderArg = topLevelArgs.any { USE_DEFAULT_BORDER_ARG_REGEX.matches(it) }
            val enablesDefaultBorderExplicitly = topLevelArgs.any { USE_DEFAULT_BORDER_TRUE_ARG_REGEX.matches(it) }
            val keepsDefaultBorderActive = !hasAnyUseDefaultBorderArg ||
                enablesDefaultBorderExplicitly ||
                !hasExplicitBrutalistOpt
            if (keepsDefaultBorderActive && hasFlushEdgeDividerInDirectColumn(masked, afterArgsIdx, topLevelArgs)) {
                val lineNumber = lineNumberForOffset(lineStarts, callStart)
                val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    line = rawLine,
                    wrapperName = wrapperName,
                    kind = ViolationKind.DOUBLE_BORDER_DOCKED_SURFACE,
                )
            }
        }
        return violations
    }

    private fun hasFlushEdgeDividerInDirectColumn(
        masked: String,
        afterArgsIdx: Int,
        surfaceArgs: List<String>,
    ): Boolean {
        val contentPaddingExpr = surfaceArgs.firstNotNullOfOrNull { arg ->
            CONTENT_PADDING_ARG_REGEX.matchEntire(arg)?.groupValues?.get(1)?.trim()
        }
        val surfaceHasTopPadding = contentPaddingExpr != null && paddingValuesHasEdgePadding(contentPaddingExpr, Edge.TOP)
        val surfaceHasBottomPadding = contentPaddingExpr != null && paddingValuesHasEdgePadding(contentPaddingExpr, Edge.BOTTOM)
        if (surfaceHasTopPadding && surfaceHasBottomPadding) {
            return false
        }

        val surfaceBody = extractTrailingOrContentLambdaBody(masked, afterArgsIdx, surfaceArgs) ?: return false
        val surfaceUiStatements = splitTopLevelStatements(surfaceBody).filterNot { isNonUiStatement(it) }
        if (surfaceUiStatements.size != 1) {
            return false
        }

        val directChild = surfaceUiStatements.single()
        val columnMatch = DIRECT_COLUMN_CALL_REGEX.find(directChild) ?: return false
        val columnArgs: String
        val columnAfterArgsIdx: Int
        if (directChild[columnMatch.range.last] == '(') {
            val openParenIdx = columnMatch.range.last
            val closeParenIdx = findMatchingDelimiter(directChild, openParenIdx, '(', ')') ?: return false
            columnArgs = directChild.substring(openParenIdx + 1, closeParenIdx)
            columnAfterArgsIdx = closeParenIdx + 1
        } else {
            columnArgs = ""
            columnAfterArgsIdx = columnMatch.range.last + 1
        }

        val hasTopPadding = surfaceHasTopPadding || hasModifierEdgePadding(columnArgs, Edge.TOP)
        val hasBottomPadding = surfaceHasBottomPadding || hasModifierEdgePadding(columnArgs, Edge.BOTTOM)
        if (hasTopPadding && hasBottomPadding) {
            return false
        }

        val columnBody = extractTrailingLambdaBody(directChild, columnAfterArgsIdx) ?: return false
        val columnUiStatements = splitTopLevelStatements(columnBody).filterNot { isNonUiStatement(it) }
        if (columnUiStatements.isEmpty()) {
            return false
        }

        val leadingFlush = !hasTopPadding && isFlushHorizontalDividerStatement(columnUiStatements.first(), Edge.TOP)
        val trailingFlush = !hasBottomPadding && isFlushHorizontalDividerStatement(columnUiStatements.last(), Edge.BOTTOM)
        return leadingFlush || trailingFlush
    }

    private fun isFlushHorizontalDividerStatement(statement: String, edge: Edge): Boolean {
        val trimmed = statement.trim()
        if (trimmed.isEmpty()) return false

        val dividerMatch = HORIZONTAL_DIVIDER_CALL_REGEX.find(trimmed)
        if (dividerMatch != null) {
            val openParenIdx = dividerMatch.range.last
            val closeParenIdx = findMatchingDelimiter(trimmed, openParenIdx, '(', ')') ?: return false
            val dividerArgs = trimmed.substring(openParenIdx + 1, closeParenIdx)
            return !hasModifierEdgePadding(dividerArgs, edge)
        }

        val ifMatch = IF_STATEMENT_REGEX.find(trimmed) ?: return false
        val condOpenParenIdx = ifMatch.range.last
        val condCloseParenIdx = findMatchingDelimiter(trimmed, condOpenParenIdx, '(', ')') ?: return false
        var idx = skipWhitespace(trimmed, condCloseParenIdx + 1)
        if (idx >= trimmed.length) return false

        val thenBranchFlush = if (trimmed[idx] == '{') {
            val closeBraceIdx = findMatchingDelimiter(trimmed, idx, '{', '}') ?: return false
            val thenBody = trimmed.substring(idx + 1, closeBraceIdx)
            idx = skipWhitespace(trimmed, closeBraceIdx + 1)
            branchHasFlushDivider(thenBody, edge)
        } else {
            // Single-expression if without braces (e.g. `if (cond) ThemedHorizontalDivider()`)
            val rest = trimmed.substring(idx)
            val elseIdx = findTopLevelElseIndex(rest)
            val thenExpr = if (elseIdx != null) rest.substring(0, elseIdx).trim() else rest.trim()
            idx = if (elseIdx != null) idx + elseIdx else trimmed.length
            isFlushHorizontalDividerStatement(thenExpr, edge)
        }
        if (thenBranchFlush) return true

        if (idx < trimmed.length && trimmed.startsWith("else", idx)) {
            val afterElse = idx + 4
            if (afterElse < trimmed.length && !trimmed[afterElse].isLetterOrDigit() && trimmed[afterElse] != '_') {
                val elseStart = skipWhitespace(trimmed, afterElse)
                if (elseStart < trimmed.length) {
                    return if (trimmed[elseStart] == '{') {
                        val elseClose = findMatchingDelimiter(trimmed, elseStart, '{', '}') ?: return false
                        branchHasFlushDivider(trimmed.substring(elseStart + 1, elseClose), edge)
                    } else {
                        isFlushHorizontalDividerStatement(trimmed.substring(elseStart), edge)
                    }
                }
            }
        }
        return false
    }

    private fun branchHasFlushDivider(branchBody: String, edge: Edge): Boolean {
        val uiStatements = splitTopLevelStatements(branchBody).filterNot { isNonUiStatement(it) }
        if (uiStatements.isEmpty()) return false
        val target = when (edge) {
            Edge.TOP -> uiStatements.first()
            Edge.BOTTOM -> uiStatements.last()
        }
        return isFlushHorizontalDividerStatement(target, edge)
    }

    private fun findTopLevelElseIndex(text: String): Int? {
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                '[' -> bracketDepth++

                ']' -> bracketDepth--

                'e' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0 && text.startsWith("else", i)) {
                    val prevOk = i == 0 || (!text[i - 1].isLetterOrDigit() && text[i - 1] != '_')
                    val nextIdx = i + 4
                    val nextOk = nextIdx >= text.length || (!text[nextIdx].isLetterOrDigit() && text[nextIdx] != '_')
                    if (prevOk && nextOk) {
                        return i
                    }
                }
            }
            i++
        }
        return null
    }

    private fun extractTrailingOrContentLambdaBody(
        masked: String,
        afterArgsIdx: Int,
        args: List<String>,
    ): String? {
        extractTrailingLambdaBody(masked, afterArgsIdx)?.let { return it }
        val contentLambda = args.firstNotNullOfOrNull { arg ->
            CONTENT_LAMBDA_ARG_REGEX.matchEntire(arg)?.groupValues?.get(1)?.trim()
        } ?: return null
        return if (contentLambda.startsWith("{") && contentLambda.endsWith("}")) {
            stripLambdaParameters(contentLambda.substring(1, contentLambda.length - 1))
        } else {
            null
        }
    }

    private fun extractTrailingLambdaBody(text: String, startIdx: Int): String? {
        val braceIdx = skipWhitespace(text, startIdx)
        if (braceIdx >= text.length || text[braceIdx] != '{') return null
        val closeBraceIdx = findMatchingDelimiter(text, braceIdx, '{', '}') ?: return null
        return stripLambdaParameters(text.substring(braceIdx + 1, closeBraceIdx))
    }

    private fun stripLambdaParameters(body: String): String {
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (i in body.indices) {
            when (body[i]) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                '[' -> bracketDepth++

                ']' -> bracketDepth--

                '\n' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    return body
                }

                '-' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0 &&
                    i + 1 < body.length &&
                    body[i + 1] == '>'
                ) {
                    return body.substring(i + 2)
                }
            }
        }
        return body
    }

    private fun splitTopLevelStatements(body: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var i = 0

        fun flushCurrent() {
            val trimmed = current.toString().trim()
            if (trimmed.isNotEmpty()) {
                statements += trimmed
            }
            current.setLength(0)
        }

        while (i < body.length) {
            val ch = body[i]
            when (ch) {
                '(' -> {
                    parenDepth++
                    current.append(ch)
                }

                ')' -> {
                    parenDepth--
                    current.append(ch)
                }

                '{' -> {
                    braceDepth++
                    current.append(ch)
                }

                '}' -> {
                    braceDepth--
                    current.append(ch)
                }

                '[' -> {
                    bracketDepth++
                    current.append(ch)
                }

                ']' -> {
                    bracketDepth--
                    current.append(ch)
                }

                ';' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    flushCurrent()
                } else {
                    current.append(ch)
                }

                '\n' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val trimmedCurrent = current.toString().trim()
                    val nextNonWsIdx = skipWhitespace(body, i + 1)
                    val restPreview = if (nextNonWsIdx < body.length) {
                        body.substring(nextNonWsIdx, (nextNonWsIdx + 16).coerceAtMost(body.length))
                    } else {
                        ""
                    }
                    val continuesFromSuffix = trimmedCurrent.isNotEmpty() && CONTINUATION_SUFFIX_REGEX.containsMatchIn(trimmedCurrent)
                    val continuesToPrefix = restPreview.isNotEmpty() && CONTINUATION_PREFIX_REGEX.containsMatchIn(restPreview)
                    if (trimmedCurrent.isNotEmpty() && !continuesFromSuffix && !continuesToPrefix) {
                        flushCurrent()
                    } else {
                        current.append(ch)
                    }
                } else {
                    current.append(ch)
                }

                else -> current.append(ch)
            }
            i++
        }
        flushCurrent()
        return statements
    }

    private fun isNonUiStatement(statement: String): Boolean = NON_UI_DECLARATION_REGEX.containsMatchIn(statement.trim())

    private fun hasModifierEdgePadding(argsText: String, edge: Edge): Boolean {
        for (match in PADDING_CALL_REGEX.findAll(argsText)) {
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingDelimiter(argsText, openParenIdx, '(', ')') ?: continue
            val paddingArgsText = argsText.substring(openParenIdx + 1, closeParenIdx).trim()
            if (paddingArgsHaveEdgePadding(paddingArgsText, edge)) {
                return true
            }
        }
        return false
    }

    private fun paddingValuesHasEdgePadding(expr: String, edge: Edge): Boolean {
        val trimmed = expr.trim()
        val pvMatch = PADDING_VALUES_CALL_REGEX.find(trimmed) ?: return true
        val openParenIdx = pvMatch.range.last
        val closeParenIdx = findMatchingDelimiter(trimmed, openParenIdx, '(', ')') ?: return true
        val pvArgsText = trimmed.substring(openParenIdx + 1, closeParenIdx).trim()
        return paddingArgsHaveEdgePadding(pvArgsText, edge)
    }

    private fun paddingArgsHaveEdgePadding(paddingArgsText: String, edge: Edge): Boolean {
        if (paddingArgsText.isEmpty()) return false
        val args = splitTopLevelArgs(paddingArgsText)
        if (args.isEmpty()) return false
        for (arg in args) {
            val eqIdx = findTopLevelEqualsIndex(arg)
            if (eqIdx == null) {
                if (!ZERO_DP_REGEX.matches(arg.trim())) {
                    return true
                }
            } else {
                val name = arg.substring(0, eqIdx).trim()
                val value = arg.substring(eqIdx + 1).trim()
                if (ZERO_DP_REGEX.matches(value)) {
                    continue
                }
                val affectsEdge = when (name) {
                    "all", "vertical" -> true
                    "top" -> edge == Edge.TOP
                    "bottom" -> edge == Edge.BOTTOM
                    else -> false
                }
                if (affectsEdge) {
                    return true
                }
            }
        }
        return false
    }

    private fun findTopLevelEqualsIndex(text: String): Int? {
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (i in text.indices) {
            when (text[i]) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                '[' -> bracketDepth++

                ']' -> bracketDepth--

                '=' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val prev = if (i > 0) text[i - 1] else ' '
                    val next = if (i + 1 < text.length) text[i + 1] else ' '
                    if (prev != '=' && prev != '!' && prev != '<' && prev != '>' && next != '=') {
                        return i
                    }
                }
            }
        }
        return null
    }

    private fun skipWhitespace(text: String, startIdx: Int): Int {
        var i = startIdx
        while (i < text.length && text[i].isWhitespace()) {
            i++
        }
        return i
    }

    internal fun isVerifiedNonNullBorderExpression(rawExpression: String): Boolean {
        val expression = rawExpression.trim()
        if (expression.isEmpty() || expression == "null") {
            return false
        }
        val withoutNullComparisons = NULL_EQUALITY_CHECK_REGEX.replace(expression, " ")
        if (NULL_LITERAL_REGEX.containsMatchIn(withoutNullComparisons)) {
            return false
        }
        if (NULLABLE_BORDER_OPERATOR_REGEX.containsMatchIn(expression)) {
            return false
        }
        return true
    }

    private fun splitTopLevelArgs(argsText: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (ch in argsText) {
            when (ch) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                '[' -> bracketDepth++

                ']' -> bracketDepth--

                ',' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val trimmed = current.toString().trim()
                    if (trimmed.isNotEmpty()) {
                        result += trimmed
                    }
                    current.setLength(0)
                    continue
                }
            }
            current.append(ch)
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) {
            result += tail
        }
        return result
    }

    private fun findMatchingDelimiter(text: String, openIdx: Int, openChar: Char, closeChar: Char): Int? {
        var depth = 0
        for (i in openIdx until text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun computeLineStartOffsets(source: String): IntArray {
        val starts = ArrayList<Int>(256)
        starts.add(0)
        for (i in source.indices) {
            if (source[i] == '\n') {
                starts.add(i + 1)
            }
        }
        return starts.toIntArray()
    }

    private fun lineNumberForOffset(lineStarts: IntArray, offset: Int): Int {
        var low = 0
        var high = lineStarts.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lineStarts[mid] <= offset) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return high + 1
    }
}
