package app.linkpoint.viewer

import java.io.File

/**
 * Static CI guardrail scanner enforcing that responsive internal two-pane branch splits in
 * `app/src/main/kotlin/app/linkpoint/viewer/ui/` preserve pane composition state via
 * `MovableTwoPaneContainer`, `MovableListDetailContainer`, `MovableTwoPaneLayout`, or
 * `movableContentOf`, rather than re-instantiating panes in separate `if`/`else` branches.
 *
 * Placed in `world/src/testFixtures` alongside [TabletLayoutCoverageScanner] so guardrail tests
 * remain fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py`.
 */
object ResponsiveTwoPaneMovableScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Responsive two-pane movable-container guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val BLOCK_COMMENT_RE = Regex("""/\*[\s\S]*?\*/""")
    private val LINE_COMMENT_RE = Regex("""//[^\n]*""")

    private const val SPLIT_CONDITION_EXPR =
        """(?:canUseInternalTwoPaneSplit(?:InPane)?|[A-Za-z_]\w*\.twoColumn\b|shouldStackPersistentBothHorizontally|isCompactHeight|DevicePostureKind\.(?:BOOK|TABLETOP)|postureKind\s*==\s*DevicePostureKind\.(?:BOOK|TABLETOP))"""

    private const val WIDTH_BRANCH_CONDITION_EXPR =
        """(?:isCompactActionBarSpace|rememberShouldUseExpandedInlineRow|rememberShouldUseSingleColumnLayout|shouldUseExpandedInlineRow|shouldUseSingleColumnLayout|maxWidth\s*[<>]=?|isCompact\w*|[A-Za-z_]\w*\.twoColumn\b)"""

    private val TWO_COLUMN_PROP_RE = Regex("""\b[A-Za-z_]\w*\.twoColumn\b""")

    private val WIDTH_BRANCH_CONDITION_RE = Regex(WIDTH_BRANCH_CONDITION_EXPR)

    private val WIDTH_FLAG_DECL_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*[^\n;]*$WIDTH_BRANCH_CONDITION_EXPR""",
    )

    private val IF_OPEN_PAREN_RE = Regex("""\bif\s*\(""")

    private val THEMED_TEXT_FIELD_CALL_RE = Regex("""\b(?:ThemedTextField|TextField|OutlinedTextField)\s*\(""")

    private val REMEMBER_SCROLL_STATE_CALL_RE = Regex("""\brememberScrollState\s*\(""")

    private val LOCAL_COMPOSABLE_LAMBDA_DECL_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*(?::\s*@Composable\b[^=]*=\s*\{|=\s*@Composable\s*\{)""",
    )

    /**
     * Responsive split flag assignment or direct condition using `canUseInternalTwoPaneSplit*`,
     * `adaptiveSpec.twoColumn`, `shouldStackPersistentBothHorizontally`, `isCompactHeight`, or
     * posture-driven (`DevicePostureKind.BOOK` / `TABLETOP`) split expressions.
     */
    private val SPLIT_FLAG_DECL_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*[^\n;]*$SPLIT_CONDITION_EXPR""",
    )

    private val DIRECT_IF_SPLIT_RE = Regex(
        """\bif\s*\([^\n]*$SPLIT_CONDITION_EXPR[^\n]*\)\s*\{""",
    )

    private val MOVABLE_PRIMITIVE_RE = Regex(
        """\b(?:MovableTwoPaneContainer|MovableListDetailContainer|MovableTwoPaneLayout|MovableFoldableHeaderList|MovableReflowRowOrColumn|rememberMovableHeaderSlot|rememberMovableSlot|movableContentOf)\b""",
    )

    private val MOVABLE_SLOT_DECL_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*(?:remember\b[^{;\n]*\{\s*)?(?:movableContentOf|rememberMovableHeaderSlot|rememberMovableSlot)\b""",
    )

    private val MOVABLE_LAYOUT_CALL_RE = Regex(
        """\bMovableTwoPaneLayout\s*\(""",
    )

    private val MOVABLE_CONTAINER_CALL_RE = Regex(
        """\b(MovableTwoPaneContainer|MovableListDetailContainer)\s*\(""",
    )

    private val LAYOUT_KEY_ARG_RE = Regex(
        """(?:^|[,\s])layoutKey\s*=""",
    )

    private val ELSE_BLOCK_PREFIX_RE = Regex(
        """^\s*else\s*\{""",
    )

    private val ELSE_IF_PREFIX_RE = Regex(
        """^\s*else\s+if\s*\(""",
    )

    private val FOLD_SEARCH_HEADER_CALL_RE = Regex(
        """\bshouldFoldSearchFilterHeaderIntoList\s*\(""",
    )

    private val FOLDABLE_HEADER_CONTAINER_RE = Regex(
        """\bMovableFoldableHeaderList\b""",
    )

    private val BRANCH_LAYOUT_CONTAINER_RE = Regex(
        """\b(?:Row|Column|ThemedBottomSheet)\s*\(""",
    )

    private val EXCLUDED_INFRA_FILES = setOf(
        "WindowPosture.kt",
        "FoldableTwoPaneScaffold.kt",
        "ThemedResponsiveContainers.kt",
    )

    private data class IfElseBlock(
        val thenRange: IntRange,
        val elseRange: IntRange?,
    ) {
        val fullRange: IntRange
            get() = thenRange.first..(elseRange?.last ?: thenRange.last)
    }

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    fun stripComments(source: String): String = LINE_COMMENT_RE.replace(BLOCK_COMMENT_RE.replace(source, ""), "")

    private fun skipStringOrCharLiteral(code: String, startIndex: Int): Int {
        if (code.startsWith("\"\"\"", startIndex)) {
            val endIdx = code.indexOf("\"\"\"", startIndex + 3)
            return if (endIdx < 0) code.length - 1 else endIdx + 2
        }
        val quote = code[startIndex]
        var i = startIndex + 1
        while (i < code.length) {
            when (code[i]) {
                '\\' -> i += 2
                quote -> return i
                else -> i++
            }
        }
        return code.length - 1
    }

    private fun findMatchingDelimiter(
        code: String,
        openIndex: Int,
        openChar: Char,
        closeChar: Char,
    ): Int {
        if (openIndex < 0 || openIndex >= code.length || code[openIndex] != openChar) return -1
        var depth = 0
        var i = openIndex
        while (i < code.length) {
            val c = code[i]
            when {
                c == '"' || c == '\'' -> i = skipStringOrCharLiteral(code, i)

                c == openChar -> depth++

                c == closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun extractIfElseBlock(code: String, openBraceIdx: Int): IfElseBlock? {
        val thenClose = findMatchingDelimiter(code, openBraceIdx, '{', '}')
        if (thenClose < 0) return null
        val thenRange = openBraceIdx..thenClose
        var cursor = thenClose + 1
        var elseStart: Int? = null
        var elseEnd: Int? = null

        while (cursor < code.length) {
            val remaining = code.substring(cursor)
            val elseIfMatch = ELSE_IF_PREFIX_RE.find(remaining)
            if (elseIfMatch != null) {
                val condOpen = cursor + elseIfMatch.range.last
                val condClose = findMatchingDelimiter(code, condOpen, '(', ')')
                if (condClose < 0) break
                var braceIdx = condClose + 1
                while (braceIdx < code.length && code[braceIdx].isWhitespace()) braceIdx++
                if (braceIdx >= code.length || code[braceIdx] != '{') break
                val branchClose = findMatchingDelimiter(code, braceIdx, '{', '}')
                if (branchClose < 0) break
                if (elseStart == null) elseStart = braceIdx
                elseEnd = branchClose
                cursor = branchClose + 1
                continue
            }
            val elseMatch = ELSE_BLOCK_PREFIX_RE.find(remaining)
            if (elseMatch != null) {
                val braceIdx = cursor + elseMatch.range.last
                val branchClose = findMatchingDelimiter(code, braceIdx, '{', '}')
                if (branchClose >= 0) {
                    if (elseStart == null) elseStart = braceIdx
                    elseEnd = branchClose
                }
            }
            break
        }

        val elseRange = if (elseStart != null && elseEnd != null) elseStart..elseEnd else null
        return IfElseBlock(thenRange = thenRange, elseRange = elseRange)
    }

    private fun findEnclosingBraceRange(code: String, position: Int): IntRange {
        val stack = ArrayDeque<Int>()
        var i = 0
        while (i < position && i < code.length) {
            val c = code[i]
            when {
                c == '"' || c == '\'' -> i = skipStringOrCharLiteral(code, i)
                c == '{' -> stack.addLast(i)
                c == '}' -> if (stack.isNotEmpty()) stack.removeLast()
            }
            i++
        }
        val openIdx = stack.lastOrNull() ?: return 0 until code.length
        val closeIdx = findMatchingDelimiter(code, openIdx, '{', '}')
        return if (closeIdx >= openIdx) openIdx..closeIdx else openIdx until code.length
    }

    private fun findMovableTwoPaneLayoutTrailingLambdaRanges(code: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        for (match in MOVABLE_LAYOUT_CALL_RE.findAll(code)) {
            val openParen = match.range.last
            val closeParen = findMatchingDelimiter(code, openParen, '(', ')')
            if (closeParen < 0) continue
            var cursor = closeParen + 1
            while (cursor < code.length && code[cursor].isWhitespace()) cursor++
            if (cursor < code.length && code[cursor] == '{') {
                val closeBrace = findMatchingDelimiter(code, cursor, '{', '}')
                if (closeBrace > cursor) {
                    ranges += cursor..closeBrace
                }
            }
        }
        return ranges
    }

    private fun hasTopLevelLayoutKeyArgument(code: String, openParenIdx: Int, closeParenIdx: Int): Boolean {
        val topLevelBuilder = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var i = openParenIdx + 1
        while (i < closeParenIdx) {
            val c = code[i]
            when {
                c == '"' || c == '\'' -> {
                    i = skipStringOrCharLiteral(code, i)
                }

                c == '(' -> parenDepth++

                c == ')' -> if (parenDepth > 0) parenDepth--

                c == '{' -> braceDepth++

                c == '}' -> if (braceDepth > 0) braceDepth--

                c == '[' -> bracketDepth++

                c == ']' -> if (bracketDepth > 0) bracketDepth--

                parenDepth == 0 && braceDepth == 0 && bracketDepth == 0 -> topLevelBuilder.append(c)
            }
            i++
        }
        return LAYOUT_KEY_ARG_RE.containsMatchIn(topLevelBuilder.toString())
    }

    private fun isIfElseGuardedByMovable(
        code: String,
        ifStart: Int,
        block: IfElseBlock,
        layoutTrailingRanges: List<IntRange>,
    ): Boolean {
        if (layoutTrailingRanges.any { ifStart in it }) return true
        val branchSlice = code.substring(block.fullRange)
        if (MOVABLE_PRIMITIVE_RE.containsMatchIn(branchSlice)) return true
        val enclosingScope = findEnclosingBraceRange(code, ifStart)
        val precedingInScope = code.substring(enclosingScope.first, ifStart)
        for (slotDecl in MOVABLE_SLOT_DECL_RE.findAll(precedingInScope)) {
            val slotName = slotDecl.groupValues[1]
            if (Regex("""\b${Regex.escape(slotName)}\s*\(""").containsMatchIn(branchSlice)) {
                return true
            }
        }
        return false
    }

    /**
     * Scans a single Kotlin UI source file for unguarded responsive two-pane branch splits,
     * unguarded width-branched text fields, duplicated `rememberScrollState()` calls inside
     * responsive branches, and missing explicit `layoutKey` arguments on movable two-pane containers.
     */
    fun scanUiSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val code = stripComments(source)
        val violations = mutableListOf<String>()
        val layoutTrailingRanges = findMovableTwoPaneLayoutTrailingLambdaRanges(code)

        // 1. Check direct `if (windowLayoutClass.canUseInternalTwoPaneSplit...() / *.twoColumn / isCompactHeight / posture...) { ... } else { ... }`
        for (match in DIRECT_IF_SPLIT_RE.findAll(code)) {
            val prefix = code.substring((match.range.first - 6).coerceAtLeast(0), match.range.first)
            if (prefix.trimEnd().endsWith("=")) continue
            val block = extractIfElseBlock(code, match.range.last) ?: continue
            if (block.elseRange == null) continue
            val thenSlice = code.substring(block.thenRange)
            val elseSlice = code.substring(block.elseRange)
            val isTwoColumnSplit = TWO_COLUMN_PROP_RE.containsMatchIn(match.value)
            val hasLayoutSplit = if (isTwoColumnSplit) {
                BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(thenSlice) ||
                    BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(elseSlice)
            } else {
                BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(thenSlice) &&
                    BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(elseSlice)
            }
            if (hasLayoutSplit &&
                !isIfElseGuardedByMovable(code, match.range.first, block, layoutTrailingRanges)
            ) {
                violations += "$fileName splits responsive two-pane layout in a direct conditional " +
                    "branch without MovableTwoPaneContainer, MovableListDetailContainer, " +
                    "MovableTwoPaneLayout, or movableContentOf."
            }
        }

        // 2. Check `val flag = ...` followed by `if (flag) { ... Row/Column/ThemedBottomSheet ... } else { ... }`
        //    scoped to the flag's enclosing brace-balanced block so inner/subsequent branches stay checked.
        for (decl in SPLIT_FLAG_DECL_RE.findAll(code)) {
            val flagName = decl.groupValues[1]
            val enclosingScope = findEnclosingBraceRange(code, decl.range.first)
            val scopeEnd = (enclosingScope.last + 1).coerceAtMost(code.length)
            val afterDeclStart = (decl.range.last + 1).coerceAtMost(scopeEnd)
            val afterDecl = code.substring(afterDeclStart, scopeEnd)
            val ifFlagRe = Regex("""\bif\s*\(\s*!?\s*${Regex.escape(flagName)}(?:\s*&&[^)]*)?\)\s*\{""")
            for (ifMatch in ifFlagRe.findAll(afterDecl)) {
                val absoluteIfStart = afterDeclStart + ifMatch.range.first
                val prefix = code.substring((absoluteIfStart - 6).coerceAtLeast(0), absoluteIfStart)
                if (prefix.trimEnd().endsWith("=")) continue
                val absoluteOpenBrace = afterDeclStart + ifMatch.range.last
                val block = extractIfElseBlock(code, absoluteOpenBrace) ?: continue
                if (block.elseRange == null) continue
                val thenSlice = code.substring(block.thenRange)
                val elseSlice = code.substring(block.elseRange)
                val isTwoColumnSplit = TWO_COLUMN_PROP_RE.containsMatchIn(decl.value)
                val hasLayoutSplit = if (isTwoColumnSplit) {
                    BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(thenSlice) ||
                        BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(elseSlice)
                } else {
                    BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(thenSlice) &&
                        BRANCH_LAYOUT_CONTAINER_RE.containsMatchIn(elseSlice)
                }
                if (hasLayoutSplit &&
                    !isIfElseGuardedByMovable(code, absoluteIfStart, block, layoutTrailingRanges)
                ) {
                    violations += "$fileName branches on responsive split flag '$flagName' across " +
                        "conditional Row/Column/ThemedBottomSheet branches without " +
                        "MovableTwoPaneContainer, MovableListDetailContainer, MovableTwoPaneLayout, " +
                        "or movableContentOf."
                }
            }
        }

        // 3. Verify MovableTwoPaneContainer and MovableListDetailContainer call sites pass an explicit `layoutKey`.
        for (callMatch in MOVABLE_CONTAINER_CALL_RE.findAll(code)) {
            val containerName = callMatch.groupValues[1]
            val openParenIdx = callMatch.range.last
            val closeParenIdx = findMatchingDelimiter(code, openParenIdx, '(', ')')
            if (closeParenIdx < 0) continue
            if (!hasTopLevelLayoutKeyArgument(code, openParenIdx, closeParenIdx)) {
                violations += "$fileName calls $containerName without passing an explicit " +
                    "layoutKey argument to preserve focus across transitions."
            }
        }

        // 4. Detect width-branched ThemedTextField instantiations without movable reflow slots.
        violations += scanWidthBranchedTextFields(fileName, code, layoutTrailingRanges)

        // 5. Detect duplicated rememberScrollState() calls across conditional if/else branches.
        violations += scanDuplicatedScrollStates(fileName, code)

        return violations.distinct()
    }

    private fun scanWidthBranchedTextFields(
        fileName: String,
        code: String,
        layoutTrailingRanges: List<IntRange>,
    ): List<String> {
        if (!THEMED_TEXT_FIELD_CALL_RE.containsMatchIn(code)) return emptyList()
        val violations = mutableListOf<String>()
        val widthFlagsByScope = mutableListOf<Pair<String, IntRange>>()
        for (decl in WIDTH_FLAG_DECL_RE.findAll(code)) {
            val flagName = decl.groupValues[1]
            val scope = findEnclosingBraceRange(code, decl.range.first)
            widthFlagsByScope += flagName to scope
        }

        val nonMovableTextFieldLambdas = mutableListOf<Pair<String, IntRange>>()
        for (lambdaDecl in LOCAL_COMPOSABLE_LAMBDA_DECL_RE.findAll(code)) {
            val lambdaName = lambdaDecl.groupValues[1]
            val openBrace = lambdaDecl.range.last
            val closeBrace = findMatchingDelimiter(code, openBrace, '{', '}')
            if (closeBrace < 0) continue
            val body = code.substring(openBrace..closeBrace)
            if (THEMED_TEXT_FIELD_CALL_RE.containsMatchIn(body) &&
                !MOVABLE_PRIMITIVE_RE.containsMatchIn(body)
            ) {
                val scope = findEnclosingBraceRange(code, lambdaDecl.range.first)
                nonMovableTextFieldLambdas += lambdaName to scope
            }
        }

        for (ifMatch in IF_OPEN_PAREN_RE.findAll(code)) {
            val ifStart = ifMatch.range.first
            val prefix = code.substring((ifStart - 6).coerceAtLeast(0), ifStart)
            if (prefix.trimEnd().endsWith("=")) continue
            val openParen = ifMatch.range.last
            val closeParen = findMatchingDelimiter(code, openParen, '(', ')')
            if (closeParen < 0) continue
            val condition = code.substring(openParen + 1, closeParen)
            val isWidthCondition = WIDTH_BRANCH_CONDITION_RE.containsMatchIn(condition) ||
                widthFlagsByScope.any { (flagName, scope) ->
                    ifStart in scope && Regex("""\b${Regex.escape(flagName)}\b""").containsMatchIn(condition)
                }
            if (!isWidthCondition) continue
            var braceIdx = closeParen + 1
            while (braceIdx < code.length && code[braceIdx].isWhitespace()) braceIdx++
            if (braceIdx >= code.length || code[braceIdx] != '{') continue
            val block = extractIfElseBlock(code, braceIdx) ?: continue
            if (block.elseRange == null) continue
            val thenSlice = code.substring(block.thenRange)
            val elseSlice = code.substring(block.elseRange)
            val directSplit = THEMED_TEXT_FIELD_CALL_RE.containsMatchIn(thenSlice) &&
                THEMED_TEXT_FIELD_CALL_RE.containsMatchIn(elseSlice)
            val lambdaSplit = nonMovableTextFieldLambdas.any { (lambdaName, scope) ->
                ifStart in scope &&
                    Regex("""\b${Regex.escape(lambdaName)}\s*\(""").containsMatchIn(thenSlice) &&
                    Regex("""\b${Regex.escape(lambdaName)}\s*\(""").containsMatchIn(elseSlice)
            }
            if ((directSplit || lambdaSplit) &&
                !isIfElseGuardedByMovable(code, ifStart, block, layoutTrailingRanges)
            ) {
                violations += "$fileName branches ThemedTextField across a responsive width condition " +
                    "without MovableReflowRowOrColumn, MovableTwoPaneLayout, or movableContentOf."
            }
        }
        return violations
    }

    private fun scanDuplicatedScrollStates(
        fileName: String,
        code: String,
    ): List<String> {
        if (REMEMBER_SCROLL_STATE_CALL_RE.findAll(code).take(2).count() < 2) return emptyList()
        val violations = mutableListOf<String>()
        for (ifMatch in IF_OPEN_PAREN_RE.findAll(code)) {
            val openParen = ifMatch.range.last
            val closeParen = findMatchingDelimiter(code, openParen, '(', ')')
            if (closeParen < 0) continue
            var braceIdx = closeParen + 1
            while (braceIdx < code.length && code[braceIdx].isWhitespace()) braceIdx++
            if (braceIdx >= code.length || code[braceIdx] != '{') continue
            val block = extractIfElseBlock(code, braceIdx) ?: continue
            if (block.elseRange == null) continue
            val thenSlice = code.substring(block.thenRange)
            val elseSlice = code.substring(block.elseRange)
            if (REMEMBER_SCROLL_STATE_CALL_RE.containsMatchIn(thenSlice) &&
                REMEMBER_SCROLL_STATE_CALL_RE.containsMatchIn(elseSlice)
            ) {
                violations += "$fileName duplicates rememberScrollState() across conditional if/else " +
                    "branches instead of hoisting scroll state above the branch."
            }
        }
        return violations
    }

    /**
     * Scans a single Kotlin UI source file for unguarded `shouldFoldSearchFilterHeaderIntoList`
     * usage that does not delegate header folding to `MovableFoldableHeaderList`.
     */
    fun scanFoldableSearchHeaderSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val code = stripComments(source)
        if (!FOLD_SEARCH_HEADER_CALL_RE.containsMatchIn(code)) return emptyList()
        return if (FOLDABLE_HEADER_CONTAINER_RE.containsMatchIn(code)) {
            emptyList()
        } else {
            listOf(
                "$fileName calls shouldFoldSearchFilterHeaderIntoList without using " +
                    "MovableFoldableHeaderList to preserve search focus and scroll state.",
            )
        }
    }

    /**
     * Verifies that `Root.kt` wraps `LoginScreen` in `movableContentOf` across `loginSplitMode`
     * branches so switching between `DESKTOP_FLOATERS` and full-screen preserves login form state.
     */
    fun scanRootLoginSplit(rootSource: String): List<String> {
        val code = stripComments(rootSource)
        val loginSplitIdx = code.indexOf("loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS")
        if (loginSplitIdx < 0) return emptyList()
        val windowStart = (loginSplitIdx - 600).coerceAtLeast(0)
        val windowEnd = (loginSplitIdx + 600).coerceAtMost(code.length)
        val window = code.substring(windowStart, windowEnd)
        return if (window.contains("movableContentOf")) {
            emptyList()
        } else {
            listOf(
                "Root.kt switches LoginScreen across loginSplitMode == SplitCockpitMode.DESKTOP_FLOATERS " +
                    "without wrapping it in movableContentOf.",
            )
        }
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }
        val violations = mutableListOf<String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.name }
            .forEach { file ->
                val source = file.readText()
                violations += scanUiSource(file.name, source)
                violations += scanFoldableSearchHeaderSource(file.name, source)
                if (file.name == "Root.kt" || file.name == "RootDestinationRouting.kt") {
                    violations += scanRootLoginSplit(source)
                }
            }

        return ScanReport(violations = violations)
    }
}
