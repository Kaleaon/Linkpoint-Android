package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner preventing adjacent label starvation when an unweighted
 * [app.linkpoint.viewer.ui.components.ThemedFlowActionRow] (which defaults to `fillMaxWidth = true`)
 * is placed directly inside a Compose `Row` alongside a `Modifier.weight(...)` sibling without
 * setting `fillMaxWidth = false`.
 *
 * Placed in `world/src/testFixtures` alongside [CompactChromeLazyScrollGuardrailScanner] so
 * guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object FlowActionRowLabelStarvationGuardrailScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("ThemedFlowActionRow label-starvation guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val ROW_CALL_RE = Regex("""(?<![.\w])Row\s*(?=[({])""")
    private val FLOW_ACTION_ROW_RE = Regex("""(?<![.\w])ThemedFlowActionRow\s*(?=[({])""")
    private val SAFE_LIST_ITEM_CALL_RE = Regex("""(?<![.\w])SafeListItem\s*(?=\()""")
    private val TRAILING_CONTENT_ARG_RE = Regex("""\btrailingContent\s*=\s*\{""")
    private val BOX_WITH_CONSTRAINTS_RE = Regex("""(?<![.\w])BoxWithConstraints\s*(?=[({])""")
    private val SIBLING_CALL_RE = Regex("""(?<![.\w])[A-Z][A-Za-z0-9_]*\s*[({]""")
    private val WEIGHT_MODIFIER_RE = Regex("""\.\s*weight\s*\(""")
    private val FILL_MAX_WIDTH_FALSE_RE = Regex("""\bfillMaxWidth\s*=\s*false\b""")
    private val CONTROL_FLOW_KEYWORD_RE = Regex("""\b(if|when)\s*$""")
    private val ELSE_OR_ARROW_RE = Regex("""(?:\belse|->)\s*$""")

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val violations = mutableListOf<String>()
        for ((relName, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            violations += scanUiSource(relName, file.readText())
        }
        return ScanReport(violations = violations)
    }

    fun scanUiSource(fileName: String, source: String): List<String> {
        if (!source.contains("ThemedFlowActionRow")) return emptyList()
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val violations = mutableListOf<String>()

        val boxWithConstraintsRanges = collectBoxWithConstraintsBodies(masked)

        for (rowMatch in ROW_CALL_RE.findAll(masked)) {
            val rowCall = extractCallArgsAndBody(masked, rowMatch.range.last + 1) ?: continue
            if (!rowCall.body.contains("ThemedFlowActionRow")) continue

            val directChildren = maskNestedContainerBodies(rowCall.body)
            if (!directChildren.contains("ThemedFlowActionRow")) continue

            for (flowMatch in FLOW_ACTION_ROW_RE.findAll(directChildren)) {
                val flowCall = extractCallArgsAndBody(directChildren, flowMatch.range.last + 1) ?: continue
                val hasFillMaxWidthFalse = FILL_MAX_WIDTH_FALSE_RE.containsMatchIn(flowCall.args)
                val isWeightedSelf = WEIGHT_MODIFIER_RE.containsMatchIn(flowCall.args)
                if (isWeightedSelf) continue

                val siblingPrefix = directChildren.substring(0, flowMatch.range.first)
                val siblingSuffix = directChildren.substring(flowCall.endExclusive)
                val hasWeightedSibling = WEIGHT_MODIFIER_RE.containsMatchIn(siblingPrefix) ||
                    WEIGHT_MODIFIER_RE.containsMatchIn(siblingSuffix)

                if (!hasFillMaxWidthFalse) {
                    if (hasWeightedSibling) {
                        val line = lineNumberAt(masked, rowCall.bodyStart + flowMatch.range.first)
                        violations += "$fileName:$line: Unweighted ThemedFlowActionRow inside Row beside " +
                            "weight(...) sibling omits fillMaxWidth = false (use AdaptiveContentActionRow " +
                            "or ThemedSelectionActionBar / BoxWithConstraints stacking)."
                    }
                } else {
                    val hasAnySibling = hasWeightedSibling ||
                        SIBLING_CALL_RE.containsMatchIn(siblingPrefix) ||
                        SIBLING_CALL_RE.containsMatchIn(siblingSuffix)
                    if (
                        hasAnySibling &&
                        !isInsideGuardedWideBranch(masked, rowMatch.range.first, boxWithConstraintsRanges)
                    ) {
                        val line = lineNumberAt(masked, rowCall.bodyStart + flowMatch.range.first)
                        violations += "$fileName:$line: Unguarded ThemedFlowActionRow(fillMaxWidth = false) " +
                            "inside Row beside sibling content starves labels on narrow phones (use " +
                            "AdaptiveContentActionRow or guard inside a BoxWithConstraints wide branch)."
                    }
                }
            }
        }

        if (masked.contains("SafeListItem") && masked.contains("trailingContent")) {
            for (safeMatch in SAFE_LIST_ITEM_CALL_RE.findAll(masked)) {
                val safeCall = extractCallArgsAndBody(masked, safeMatch.range.last + 1) ?: continue
                if (!safeCall.args.contains("trailingContent")) continue
                for (trailingMatch in TRAILING_CONTENT_ARG_RE.findAll(safeCall.args)) {
                    val openBrace = trailingMatch.range.last
                    val closeBrace = findMatchingDelimiter(safeCall.args, openBrace, '{', '}')
                    if (closeBrace == -1) continue
                    val trailingBody = safeCall.args.substring(openBrace + 1, closeBrace)
                    val nestedFlow = FLOW_ACTION_ROW_RE.find(trailingBody)
                    if (nestedFlow != null) {
                        val line = lineNumberAt(
                            masked,
                            safeCall.argsStart + openBrace + 1 + nestedFlow.range.first,
                        )
                        violations += "$fileName:$line: ThemedFlowActionRow inside SafeListItem.trailingContent " +
                            "starves headlineContent/supportingContent on narrow phones (move multi-action " +
                            "rows into SafeListItem.bottomContent)."
                    }
                }
            }
        }

        return violations
    }

    private data class CallExtraction(
        val argsStart: Int,
        val args: String,
        val bodyStart: Int,
        val body: String,
        val endExclusive: Int,
    )

    private fun collectBoxWithConstraintsBodies(masked: String): List<IntRange> {
        if (!masked.contains("BoxWithConstraints")) return emptyList()
        val ranges = mutableListOf<IntRange>()
        for (match in BOX_WITH_CONSTRAINTS_RE.findAll(masked)) {
            val call = extractCallArgsAndBody(masked, match.range.last + 1) ?: continue
            if (call.body.isNotEmpty()) {
                ranges += call.bodyStart until (call.endExclusive - 1)
            }
        }
        return ranges
    }

    /**
     * Returns `true` when the `Row` at [rowStartIndex] is nested inside a conditional branch
     * (`if` / `else` / `when` / `->`) within an enclosing `BoxWithConstraints` block (such as
     * `AdaptiveContentActionRow` or `ThemedSelectionActionBar`), indicating intentional
     * wide-viewport inline placement with compact stacking fallback.
     */
    private fun isInsideGuardedWideBranch(
        masked: String,
        rowStartIndex: Int,
        boxRanges: List<IntRange>,
    ): Boolean {
        for (range in boxRanges) {
            if (rowStartIndex !in range) continue
            val prefix = masked.substring(range.first, rowStartIndex)
            val openBraces = ArrayDeque<Int>()
            for (idx in prefix.indices) {
                when (prefix[idx]) {
                    '{' -> openBraces.addLast(idx)
                    '}' -> if (openBraces.isNotEmpty()) openBraces.removeLast()
                }
            }
            for (braceIdx in openBraces) {
                if (isControlFlowBlock(prefix, braceIdx)) return true
            }
        }
        return false
    }

    private fun extractCallArgsAndBody(source: String, startIndex: Int): CallExtraction? {
        val n = source.length
        var i = skipWhitespace(source, startIndex)
        var argsStart = i
        var args = ""
        if (i < n && source[i] == '(') {
            val closeParen = findMatchingDelimiter(source, i, '(', ')')
            if (closeParen == -1) return null
            argsStart = i + 1
            args = source.substring(i + 1, closeParen)
            i = skipWhitespace(source, closeParen + 1)
        }
        return if (i < n && source[i] == '{') {
            val closeBrace = findMatchingDelimiter(source, i, '{', '}')
            if (closeBrace == -1) return null
            CallExtraction(
                argsStart = argsStart,
                args = args,
                bodyStart = i + 1,
                body = source.substring(i + 1, closeBrace),
                endExclusive = closeBrace + 1,
            )
        } else {
            CallExtraction(
                argsStart = argsStart,
                args = args,
                bodyStart = i,
                body = "",
                endExclusive = i,
            )
        }
    }

    /**
     * Masks nested composable/lambda `{ ... }` bodies inside a `Row` while keeping Kotlin
     * control-flow blocks (`if (...) { ... }`, `else { ... }`, `when (...) { ... }`, and
     * `-> { ... }` branches) visible so direct children inside conditionals are still checked.
     */
    private fun maskNestedContainerBodies(rowBody: String): String {
        val out = StringBuilder(rowBody.length)
        var i = 0
        val n = rowBody.length
        while (i < n) {
            val ch = rowBody[i]
            if (ch == '{') {
                val closeBrace = findMatchingDelimiter(rowBody, i, '{', '}')
                if (closeBrace == -1) {
                    out.append(ch)
                    i++
                } else if (isControlFlowBlock(rowBody, i)) {
                    out.append('{')
                    out.append(maskNestedContainerBodies(rowBody.substring(i + 1, closeBrace)))
                    out.append('}')
                    i = closeBrace + 1
                } else {
                    out.append('{')
                    for (j in (i + 1) until closeBrace) {
                        out.append(if (rowBody[j] == '\n') '\n' else ' ')
                    }
                    out.append('}')
                    i = closeBrace + 1
                }
            } else {
                out.append(ch)
                i++
            }
        }
        return out.toString()
    }

    private fun isControlFlowBlock(source: String, openBraceIndex: Int): Boolean {
        var j = openBraceIndex - 1
        while (j >= 0 && source[j].isWhitespace()) j--
        if (j < 0) return false

        val prefix = source.substring(0, j + 1)
        if (ELSE_OR_ARROW_RE.containsMatchIn(prefix)) return true

        if (source[j] == ')') {
            val openParen = findMatchingOpenParenBackward(source, j)
            if (openParen > 0) {
                val beforeParen = source.substring(0, openParen)
                if (CONTROL_FLOW_KEYWORD_RE.containsMatchIn(beforeParen)) return true
            }
        } else if (prefix.endsWith("when") && (prefix.length == 4 || !prefix[prefix.length - 5].isLetterOrDigit())) {
            return true
        }
        return false
    }

    private fun findMatchingOpenParenBackward(source: String, closeParenIndex: Int): Int {
        var depth = 0
        var i = closeParenIndex
        while (i >= 0) {
            when (source[i]) {
                ')' -> depth++

                '(' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i--
        }
        return -1
    }

    private fun findMatchingDelimiter(source: String, openIndex: Int, open: Char, close: Char): Int {
        var depth = 0
        var i = openIndex
        val n = source.length
        while (i < n) {
            when (source[i]) {
                open -> depth++

                close -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    private fun skipWhitespace(source: String, start: Int): Int {
        var i = start
        val n = source.length
        while (i < n && source[i].isWhitespace()) i++
        return i
    }

    private fun lineNumberAt(source: String, index: Int): Int {
        var line = 1
        val limit = index.coerceIn(0, source.length)
        for (i in 0 until limit) {
            if (source[i] == '\n') line++
        }
        return line
    }
}
