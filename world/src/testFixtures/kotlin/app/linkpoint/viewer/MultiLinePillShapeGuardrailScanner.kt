package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner ensuring multi-line `Column` containers wrapped in
 * [app.linkpoint.viewer.ui.components.ThemedSurface] or
 * [app.linkpoint.viewer.ui.components.ThemedViewportOverlay] do not apply pill shapes
 * (`look.chipShape` or `look.badgeShape`).
 *
 * Under the default `M3_EXPRESSIVE` theme, `chipShape` and `badgeShape` resolve to
 * `RoundedCornerShape(999.dp)` semicircular pill caps, which clip and crowd two-line text on
 * compact widths, compact density, and scaled fonts. Multi-line containers should use
 * `look.tileShape` or `look.cardShape`, or conditionally switch to a non-pill shape when
 * multi-row (e.g. `if (isCompact) look.chipShape else look.tileShape`).
 *
 * Intentional single-row branches that still contain a `Column` can opt out with an inline
 * `// guardrail-allow-multiline-pill-shape: <reason>` comment on or immediately above the call
 * (or on the `shape = ...` line). Empty reasons are rejected.
 *
 * Placed in `world/src/testFixtures` alongside [ThemedSurfaceEnabledForwardingGuardrailScanner]
 * so guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object MultiLinePillShapeGuardrailScanner {

    const val ALLOW_MULTILINE_PILL_SHAPE_COMMENT = "guardrail-allow-multiline-pill-shape:"

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Multi-line pill-shape guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val SURFACE_CALL_RE = Regex("""(?<![.\w])(ThemedSurface|ThemedViewportOverlay)\s*\(""")
    private val COLUMN_CALL_RE = Regex("""(?<![.\w])Column\s*(?:\(|\{)""")
    private val PILL_TOKEN_RE = Regex("""\b(?:chipShape|badgeShape)\b""")
    private val NON_PILL_TOKEN_RE = Regex("""\b(?:tileShape|cardShape|panelShape|sheetShape|dialogShape)\b""")
    private val SHAPE_NAMED_ARG_RE = Regex("""^\s*shape\s*=\s*(.+)$""", setOf(RegexOption.DOT_MATCHES_ALL))
    private val SIMPLE_IDENT_RE = Regex("""^[A-Za-z_][A-Za-z0-9_]*$""")
    private val VAL_DECL_RE = Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?::[^=\n]+)?=\s*([^\n]+)""")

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
        if (!source.contains("ThemedSurface") && !source.contains("ThemedViewportOverlay")) {
            return emptyList()
        }
        if (!source.contains("chipShape") && !source.contains("badgeShape")) {
            return emptyList()
        }
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val valBindings = collectValBindings(masked)
        val violations = mutableListOf<String>()

        for (callMatch in SURFACE_CALL_RE.findAll(masked)) {
            val callName = callMatch.groupValues[1]
            val callOffset = callMatch.range.first
            val argsOpen = callMatch.range.last
            val argsClose = findMatchingDelimiter(masked, argsOpen, '(', ')')
            if (argsClose == -1) continue

            val rawArgs = masked.substring(argsOpen + 1, argsClose)
            val shapeArg = extractShapeArgument(rawArgs) ?: continue
            val resolvedShapeExpr = resolveShapeExpression(shapeArg.expression, valBindings)
            if (!PILL_TOKEN_RE.containsMatchIn(resolvedShapeExpr)) continue
            if (NON_PILL_TOKEN_RE.containsMatchIn(resolvedShapeExpr)) continue

            val trailingLambdaOpen = findTrailingLambdaOpenBrace(masked, argsClose + 1) ?: continue
            val trailingLambdaClose = findMatchingDelimiter(masked, trailingLambdaOpen, '{', '}')
            if (trailingLambdaClose == -1) continue

            val lambdaBody = masked.substring(trailingLambdaOpen, trailingLambdaClose + 1)
            if (!COLUMN_CALL_RE.containsMatchIn(lambdaBody)) continue

            val callLine = lineNumberAt(masked, callOffset)
            val shapeLine = lineNumberAt(masked, argsOpen + 1 + shapeArg.relativeStartOffset)
            if (
                hasAllowCommentNearLine(rawLines, callLine, ALLOW_MULTILINE_PILL_SHAPE_COMMENT) ||
                hasAllowCommentNearLine(rawLines, shapeLine, ALLOW_MULTILINE_PILL_SHAPE_COMMENT)
            ) {
                continue
            }

            violations += "$fileName:$callLine: `$callName(...)` combines pill shape " +
                "`${shapeArg.expression.trim()}` with multi-line `Column` content. " +
                "Use `look.tileShape` or `look.cardShape` (or switch to a non-pill shape when multi-row), " +
                "or document a single-row branch with `// $ALLOW_MULTILINE_PILL_SHAPE_COMMENT <reason>`."
        }

        return violations
    }

    private data class ShapeArgument(
        val expression: String,
        val relativeStartOffset: Int,
    )

    private fun collectValBindings(masked: String): Map<String, String> {
        val bindings = HashMap<String, String>()
        for (match in VAL_DECL_RE.findAll(masked)) {
            val name = match.groupValues[1]
            val rhs = match.groupValues[2].trim()
            if (PILL_TOKEN_RE.containsMatchIn(rhs) || NON_PILL_TOKEN_RE.containsMatchIn(rhs)) {
                bindings[name] = rhs
            }
        }
        return bindings
    }

    private fun resolveShapeExpression(expr: String, valBindings: Map<String, String>): String {
        val trimmed = expr.trim()
        if (SIMPLE_IDENT_RE.matches(trimmed)) {
            return valBindings[trimmed] ?: trimmed
        }
        return trimmed
    }

    private fun extractShapeArgument(rawArgs: String): ShapeArgument? {
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        var argStart = 0
        for (i in 0..rawArgs.length) {
            val atEnd = i == rawArgs.length
            val c = if (atEnd) ',' else rawArgs[i]
            if (!atEnd) {
                when (c) {
                    '(' -> parenDepth++
                    ')' -> if (parenDepth > 0) parenDepth--
                    '{' -> braceDepth++
                    '}' -> if (braceDepth > 0) braceDepth--
                    '[' -> bracketDepth++
                    ']' -> if (bracketDepth > 0) bracketDepth--
                }
            }
            if ((atEnd || c == ',') && parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                val segment = rawArgs.substring(argStart, i)
                val match = SHAPE_NAMED_ARG_RE.matchEntire(segment)
                if (match != null) {
                    val nonWsOffset = segment.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                    return ShapeArgument(
                        expression = match.groupValues[1],
                        relativeStartOffset = argStart + nonWsOffset,
                    )
                }
                argStart = i + 1
            }
        }
        return null
    }

    private fun findTrailingLambdaOpenBrace(source: String, startIndex: Int): Int? {
        var i = startIndex
        while (i < source.length && source[i].isWhitespace()) {
            i++
        }
        return if (i < source.length && source[i] == '{') i else null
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
