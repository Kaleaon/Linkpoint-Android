package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner ensuring that `@Composable` functions declaring an
 * `enabled: Boolean` parameter forward `enabled = ...` into any [ThemedSurface] or
 * `Modifier.roundedTactileBevel` calls in their body.
 *
 * Both `ThemedSurface` and `Modifier.roundedTactileBevel` default `enabled` to `true`, so
 * omitting `enabled` in an interactive wrapper skips `ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE`
 * (`0.38f`) bevel attenuation in Skeuomorph mode.
 *
 * Calls are exempt when:
 * 1. Top-level arguments explicitly pass `enabled = ...`.
 * 2. Top-level arguments pass `applySurfaceTreatment = false` (intentionally decorative swatch
 *    surfaces with no bevel treatment).
 * 3. The call line or immediately preceding line carries a documented opt-out comment:
 *    `// guardrail-allow-unforwarded-enabled: <reason>`.
 *
 * Placed in `world/src/testFixtures` alongside [StatelessActionChipGuardrailScanner] so guardrail
 * tests remain fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py`.
 */
object ThemedSurfaceEnabledForwardingGuardrailScanner {

    const val ALLOW_UNFORWARDED_ENABLED_COMMENT: String = "guardrail-allow-unforwarded-enabled:"

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("ThemedSurface/roundedTactileBevel enabled-forwarding guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val COMPOSABLE_FUN_RE = Regex(
        """@Composable\b(?:\s+@[A-Za-z_]\w*(?:\([^)]*\))?)*\s+(?:(?:private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val ENABLED_PARAM_RE = Regex("""\benabled\s*:\s*Boolean\b""")
    private val TARGET_CALL_RE = Regex("""(?<![.\w])(ThemedSurface)\s*\(|\.\s*(roundedTactileBevel)\s*\(""")
    private val ENABLED_ARG_RE = Regex("""\benabled\s*=""")
    private val APPLY_SURFACE_TREATMENT_FALSE_RE = Regex("""\bapplySurfaceTreatment\s*=\s*false\b""")
    private val ALLOW_COMMENT_RE = Regex("""//\s*guardrail-allow-unforwarded-enabled:\s*\S+""")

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
        if (!source.contains("ThemedSurface") && !source.contains("roundedTactileBevel")) return emptyList()
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<String>()

        for (funMatch in COMPOSABLE_FUN_RE.findAll(masked)) {
            val funName = funMatch.groupValues[1]
            val openParen = funMatch.range.last
            val closeParen = findMatchingDelimiter(masked, openParen, '(', ')')
            if (closeParen == -1) continue

            val rawParams = masked.substring(openParen + 1, closeParen)
            val topLevelParams = maskNestedDelimiters(rawParams)
            if (!ENABLED_PARAM_RE.containsMatchIn(topLevelParams)) continue

            var bodyCursor = closeParen + 1
            while (bodyCursor < masked.length && masked[bodyCursor] != '{' && masked[bodyCursor] != '=') {
                bodyCursor++
            }
            if (bodyCursor >= masked.length) continue

            val bodyStart: Int
            val bodyEnd: Int
            if (masked[bodyCursor] == '{') {
                val closeBrace = findMatchingDelimiter(masked, bodyCursor, '{', '}')
                if (closeBrace == -1) continue
                bodyStart = bodyCursor
                bodyEnd = closeBrace + 1
            } else {
                // Expression-bodied composable: scan until next top-level @Composable / fun or EOF.
                bodyStart = bodyCursor
                val nextFun = COMPOSABLE_FUN_RE.find(masked, startIndex = bodyCursor + 1)
                bodyEnd = nextFun?.range?.first ?: masked.length
            }

            val body = masked.substring(bodyStart, bodyEnd)
            for (callMatch in TARGET_CALL_RE.findAll(body)) {
                val callName = callMatch.groupValues[1].ifEmpty { callMatch.groupValues[2] }
                val callOpenParen = callMatch.range.last
                val callCloseParen = findMatchingDelimiter(body, callOpenParen, '(', ')')
                if (callCloseParen == -1) continue

                val rawArgs = body.substring(callOpenParen + 1, callCloseParen)
                val topLevelArgs = maskNestedDelimiters(rawArgs)
                if (ENABLED_ARG_RE.containsMatchIn(topLevelArgs)) continue
                if (callName == "ThemedSurface" && APPLY_SURFACE_TREATMENT_FALSE_RE.containsMatchIn(topLevelArgs)) {
                    continue
                }

                val absoluteOffset = bodyStart + callMatch.range.first
                val line = lineNumberAt(masked, absoluteOffset)
                if (hasAllowOptOutComment(rawLines, line)) continue

                violations += "$fileName:$line: `$callName` inside `$funName(enabled: Boolean)` omits `enabled = ...` " +
                    "(forward `enabled = enabled` so Skeuomorph bevels dim when disabled, pass " +
                    "`applySurfaceTreatment = false` for decorative swatches, or add " +
                    "`// $ALLOW_UNFORWARDED_ENABLED_COMMENT <reason>`)."
            }
        }

        return violations
    }

    private fun hasAllowOptOutComment(rawLines: List<String>, lineNumber: Int): Boolean {
        val currentIdx = lineNumber - 1
        if (currentIdx in rawLines.indices && ALLOW_COMMENT_RE.containsMatchIn(rawLines[currentIdx])) {
            return true
        }
        val prevIdx = currentIdx - 1
        if (prevIdx in rawLines.indices && ALLOW_COMMENT_RE.containsMatchIn(rawLines[prevIdx])) {
            return true
        }
        return false
    }

    private fun findMatchingDelimiter(source: String, openIndex: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        for (i in openIndex until source.length) {
            when (source[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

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
