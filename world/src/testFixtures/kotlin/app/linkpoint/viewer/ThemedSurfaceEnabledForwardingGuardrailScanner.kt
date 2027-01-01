package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner ensuring composables with an `enabled: Boolean` parameter
 * forward `enabled` into [app.linkpoint.viewer.ui.components.ThemedSurface] and
 * `Modifier.roundedTactileBevel` calls in production UI sources.
 *
 * Both `ThemedSurface` and `Modifier.roundedTactileBevel` default `enabled` to `true`, so callers
 * that omit `enabled` skip `ROUNDED_TACTILE_BEVEL_DISABLED_ALPHA_SCALE` (`0.38f`) attenuation in
 * Skeuomorph mode.
 *
 * Intentionally decorative surfaces that pass `applySurfaceTreatment = false` are automatically
 * exempted. Other intentional exceptions (such as informational banners or surfaces inside a
 * parent that already applies `Modifier.themedEnabledState(enabled)`) can opt out with an inline
 * `// guardrail-allow-unforwarded-enabled: <reason>` comment on or immediately above the call.
 *
 * Placed in `world/src/testFixtures` alongside [StatelessActionChipGuardrailScanner] so guardrail
 * tests remain fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py`.
 */
object ThemedSurfaceEnabledForwardingGuardrailScanner {

    const val ALLOW_UNFORWARDED_ENABLED_COMMENT = "guardrail-allow-unforwarded-enabled:"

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

    private val FUN_DECL_RE = Regex("""\bfun\s+(?:<[^>]*>\s+)?(?:[A-Za-z0-9_?.]+\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
    private val ENABLED_PARAM_RE = Regex("""\benabled\s*:\s*Boolean\b""")
    private val TARGET_CALL_RE = Regex("""(?<![.\w])(ThemedSurface)\s*\(|\.\s*(roundedTactileBevel)\s*\(""")
    private val ENABLED_ARG_RE = Regex("""\benabled\s*=""")
    private val APPLY_SURFACE_TREATMENT_FALSE_RE = Regex("""\bapplySurfaceTreatment\s*=\s*false\b""")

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
        if (!source.contains("ThemedSurface") && !source.contains("roundedTactileBevel")) {
            return emptyList()
        }
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<String>()
        val reportedCallOffsets = HashSet<Int>()

        for (funMatch in FUN_DECL_RE.findAll(masked)) {
            val funName = funMatch.groupValues[1]
            val paramsOpen = funMatch.range.last
            val paramsClose = findMatchingDelimiter(masked, paramsOpen, '(', ')')
            if (paramsClose == -1) continue

            val topLevelParams = maskNestedDelimiters(masked.substring(paramsOpen + 1, paramsClose))
            if (!ENABLED_PARAM_RE.containsMatchIn(topLevelParams)) continue

            val bodyOpen = findFunctionBodyOpenBrace(masked, paramsClose + 1) ?: continue
            val bodyClose = findMatchingDelimiter(masked, bodyOpen, '{', '}')
            if (bodyClose == -1) continue

            val body = masked.substring(bodyOpen, bodyClose + 1)
            for (callMatch in TARGET_CALL_RE.findAll(body)) {
                val callOffset = bodyOpen + callMatch.range.first
                if (!reportedCallOffsets.add(callOffset)) continue

                val callName = callMatch.groupValues[1].ifEmpty { callMatch.groupValues[2] }
                val argsOpen = bodyOpen + callMatch.range.last
                val argsClose = findMatchingDelimiter(masked, argsOpen, '(', ')')
                if (argsClose == -1) continue

                val rawArgs = masked.substring(argsOpen + 1, argsClose)
                val topLevelArgs = maskNestedDelimiters(rawArgs)
                if (ENABLED_ARG_RE.containsMatchIn(topLevelArgs)) continue
                if (callName == "ThemedSurface" && APPLY_SURFACE_TREATMENT_FALSE_RE.containsMatchIn(topLevelArgs)) {
                    continue
                }

                val line = lineNumberAt(masked, callOffset)
                if (hasAllowCommentNearLine(rawLines, line, ALLOW_UNFORWARDED_ENABLED_COMMENT)) continue

                violations += "$fileName:$line: `$callName(...)` inside `$funName(enabled: Boolean, ...)` omits " +
                    "`enabled = ...`. Forward `enabled = enabled` so disabled Skeuomorph bevels dim, pass " +
                    "`applySurfaceTreatment = false` for decorative swatches, or document an exception with " +
                    "`// $ALLOW_UNFORWARDED_ENABLED_COMMENT <reason>`."
            }
        }

        return violations
    }

    private fun findFunctionBodyOpenBrace(source: String, startIndex: Int): Int? {
        var angleDepth = 0
        var parenDepth = 0
        var i = startIndex
        while (i < source.length) {
            when (source[i]) {
                '<' -> angleDepth++
                '>' -> if (angleDepth > 0) angleDepth--
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '{' -> if (angleDepth == 0 && parenDepth == 0) return i
                '=' -> if (angleDepth == 0 && parenDepth == 0) return null
            }
            i++
        }
        return null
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

    /**
     * Replaces content inside nested `(...)`, `{...}`, and `[...]` with spaces so top-level
     * parameter/argument regexes do not match identifiers inside nested lambdas or default values.
     */
    private fun maskNestedDelimiters(text: String): String {
        val out = text.toCharArray()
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

    private fun hasAllowCommentNearLine(rawLines: List<String>, oneBasedLine: Int, marker: String): Boolean {
        val startIdx = (oneBasedLine - 1).coerceIn(0, rawLines.lastIndex)
        if (hasDocumentedMarker(rawLines[startIdx], marker)) return true
        var idx = startIdx - 1
        while (idx >= 0) {
            val trimmed = rawLines[idx].trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                if (hasDocumentedMarker(trimmed, marker)) return true
                idx--
            } else if (trimmed.isEmpty()) {
                idx--
            } else {
                break
            }
        }
        return false
    }

    private fun hasDocumentedMarker(line: String, marker: String): Boolean {
        val markerIdx = line.indexOf(marker)
        if (markerIdx == -1) return false
        val reason = line.substring(markerIdx + marker.length).trim()
        return reason.isNotEmpty()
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
