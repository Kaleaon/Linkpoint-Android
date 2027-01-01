package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner preventing hardcoded `selected = false` literals on
 * [app.linkpoint.viewer.ui.components.ThemedChip] and
 * [app.linkpoint.viewer.ui.components.ThemedHudChip] in production UI sources.
 *
 * Passing `selected = false` to `ThemedChip` or `ThemedHudChip` causes TalkBack to announce
 * one-shot action buttons as "not selected" (WCAG 2.2 SC 4.1.2). One-shot actions must use
 * `ThemedActionChip` or `ThemedHudActionChip` instead. Explicit radio/tab chips
 * (`role = Role.RadioButton` or `role = Role.Tab`) are excluded because an unselected radio
 * or tab option legitimately carries selection state.
 *
 * Placed in `world/src/testFixtures` alongside [FlowActionRowLabelStarvationGuardrailScanner]
 * so guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object StatelessActionChipGuardrailScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Stateless action chip guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val CHIP_CALL_RE = Regex("""(?<![.\w])(ThemedChip|ThemedHudChip)\s*\(""")
    private val SELECTED_FALSE_RE = Regex("""\bselected\s*=\s*false\b""")
    private val RADIO_OR_TAB_ROLE_RE = Regex("""\brole\s*=\s*Role\.(?:RadioButton|Tab)\b""")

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
        if (!source.contains("ThemedChip") && !source.contains("ThemedHudChip")) return emptyList()
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val violations = mutableListOf<String>()

        for (match in CHIP_CALL_RE.findAll(masked)) {
            val chipName = match.groupValues[1]
            val openParen = match.range.last
            val closeParen = findMatchingParen(masked, openParen)
            if (closeParen == -1) continue

            val rawArgs = masked.substring(openParen + 1, closeParen)
            val topLevelArgs = maskNestedDelimiters(rawArgs)
            if (!SELECTED_FALSE_RE.containsMatchIn(topLevelArgs)) continue
            if (RADIO_OR_TAB_ROLE_RE.containsMatchIn(topLevelArgs)) continue

            val line = lineNumberAt(masked, match.range.first)
            val replacement = if (chipName == "ThemedHudChip") "ThemedHudActionChip" else "ThemedActionChip"
            violations += "$fileName:$line: $chipName passes hardcoded `selected = false` without " +
                "Role.RadioButton/Role.Tab (use $replacement for stateless one-shot actions so " +
                "TalkBack does not announce \"not selected\"; WCAG 2.2 SC 4.1.2)."
        }

        return violations
    }

    private fun findMatchingParen(source: String, openIndex: Int): Int {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    /**
     * Replaces content inside nested `(...)`, `{...}`, and `[...]` with spaces so top-level
     * named-argument regexes do not match arguments belonging to nested calls inside lambdas
     * (such as `label = { ... }` or `trailingContent = { ... }`).
     */
    private fun maskNestedDelimiters(args: String): String {
        val out = args.toCharArray()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (i in out.indices) {
            val c = out[i]
            val nestedBefore = parenDepth > 0 || braceDepth > 0 || bracketDepth > 0
            when (c) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '{' -> braceDepth++
                '}' -> if (braceDepth > 0) braceDepth--
                '[' -> bracketDepth++
                ']' -> if (bracketDepth > 0) bracketDepth--
            }
            val nestedAfter = parenDepth > 0 || braceDepth > 0 || bracketDepth > 0
            if ((nestedBefore || nestedAfter) && c != '\n') {
                out[i] = ' '
            }
        }
        return String(out)
    }

    private fun lineNumberAt(source: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(source.length)
        for (i in 0 until limit) {
            if (source[i] == '\n') line++
        }
        return line
    }
}
