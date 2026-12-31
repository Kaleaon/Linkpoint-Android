package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner preventing unweighted expandable labels inside
 * `Arrangement.SpaceBetween` Compose `Row`s alongside trailing controls, badges, or icons.
 *
 * Unweighted `Arrangement.SpaceBetween` rows allow expanding labels at compact widths (`320dp`)
 * or accessibility font scales (`1.5x`–`2.0x`) to push trailing buttons, switches, badges, or
 * icons out of bounds or force mid-word wrapping. Reflowable header/control rows should adopt
 * `AdaptiveCompactEntityHeader`, and fixed single-line rows (such as 3-slot pagination bars or
 * icon-trailing headers) should apply `Modifier.weight(1f)` with `Arrangement.spacedBy(...)`.
 *
 * Placed in `world/src/testFixtures` alongside [FlowActionRowLabelStarvationGuardrailScanner] so
 * guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object SpaceBetweenUnweightedLabelGuardrailScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Unweighted Arrangement.SpaceBetween label-row guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val ROW_CALL_RE = Regex("""(?<![.\w])Row\s*(?=[({])""")
    private val SPACE_BETWEEN_RE = Regex("""Arrangement\s*\.\s*SpaceBetween\b""")
    private val WEIGHT_MODIFIER_RE = Regex("""\.\s*weight\s*\(""")
    private val BOX_WITH_CONSTRAINTS_RE = Regex("""(?<![.\w])BoxWithConstraints\s*(?=[({])""")
    private val COMPOSABLE_CALL_RE = Regex("""(?<![.\w])([A-Z][A-Za-z0-9_]*)\s*[({]""")
    private val CONTROL_FLOW_KEYWORD_RE = Regex("""\b(if|when)\s*$""")
    private val ELSE_OR_ARROW_RE = Regex("""(?:\belse|->)\s*$""")

    private val LABEL_COMPOSABLES = setOf(
        "Text",
        "ThemedSectionTitle",
    )

    private val CONTROL_OR_BADGE_COMPOSABLES = setOf(
        "ThemedButton",
        "Button",
        "OutlinedButton",
        "TextButton",
        "ElevatedButton",
        "FilledTonalButton",
        "ThemedIconButton",
        "IconButton",
        "ThemedSwitch",
        "Switch",
        "ThemedCheckbox",
        "Checkbox",
        "ThemedSurface",
        "ThemedStatusBadge",
        "Icon",
        "Box",
    )

    private val GROUP_CONTAINERS = setOf(
        "Row",
        "Column",
    )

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
        if (!source.contains("SpaceBetween")) return emptyList()
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val violations = mutableListOf<String>()
        val boxWithConstraintsRanges = collectBoxWithConstraintsBodies(masked)

        for (rowMatch in ROW_CALL_RE.findAll(masked)) {
            val rowCall = extractCallArgsAndBody(masked, rowMatch.range.last + 1) ?: continue
            if (!SPACE_BETWEEN_RE.containsMatchIn(rowCall.args)) continue
            if (rowCall.body.isEmpty()) continue
            if (isInsideGuardedWideBranch(masked, rowMatch.range.first, boxWithConstraintsRanges)) continue

            val directChildren = maskNestedContainerBodies(rowCall.body)
            if (WEIGHT_MODIFIER_RE.containsMatchIn(directChildren)) continue

            var hasLabelChild = false
            var hasControlOrBadgeChild = false
            var directComposableCount = 0

            for (childMatch in COMPOSABLE_CALL_RE.findAll(directChildren)) {
                val name = childMatch.groupValues[1]
                when {
                    name in LABEL_COMPOSABLES -> {
                        hasLabelChild = true
                        directComposableCount++
                    }

                    name in CONTROL_OR_BADGE_COMPOSABLES -> {
                        hasControlOrBadgeChild = true
                        directComposableCount++
                    }

                    name in GROUP_CONTAINERS -> {
                        directComposableCount++
                        val rawChildCall = extractCallArgsAndBody(
                            rowCall.body,
                            childMatch.range.first + name.length,
                        )
                        val nestedBody = rawChildCall?.body.orEmpty()
                        val nestedCalls = COMPOSABLE_CALL_RE.findAll(nestedBody).map { it.groupValues[1] }.toSet()
                        if (nestedCalls.any { it in LABEL_COMPOSABLES }) {
                            hasLabelChild = true
                        }
                        if (nestedCalls.any { it in CONTROL_OR_BADGE_COMPOSABLES }) {
                            hasControlOrBadgeChild = true
                        }
                    }
                }
            }

            if (directComposableCount >= 2 && hasLabelChild && hasControlOrBadgeChild) {
                val line = lineNumberAt(masked, rowMatch.range.first)
                violations += "$fileName:$line: Unweighted Arrangement.SpaceBetween Row pairs an expandable " +
                    "label with a control/badge/icon without Modifier.weight(1f) or vertical reflow " +
                    "(migrate to AdaptiveCompactEntityHeader or weight the label with Arrangement.spacedBy)."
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
