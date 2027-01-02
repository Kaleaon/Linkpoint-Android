package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner ensuring neutral `ThemedSurface(role = ThemedSurfaceRole.CARD)`
 * containers do not apply unguarded hardcoded `cardPadding` or `screenPadding` horizontally.
 *
 * Under Swiss Grid (`CardStyle.RULE`) and Press (`CardStyle.QUIET`), `ThemedSurface` normalizes
 * neutral `surfaceContainer*` and default card fills to transparent and draws hairline rules.
 * Hardcoded horizontal `cardPadding` / `screenPadding` leaves card content floating inward from
 * the hairline rule.
 *
 * Callers should either:
 * 1. Migrate vertical `Column`-based neutral cards to `ThemedCard(...)` (which resolves
 *    rule-aware content padding automatically via `resolveThemedCardContentPadding`),
 * 2. Use `resolveThemedCardRuleAwareHorizontalPadding(...)` or `resolveThemedCardContentPadding(...)`
 *    when keeping `ThemedSurface(role = ThemedSurfaceRole.CARD)` for `Row`-based or specialized layouts, or
 * 3. Document an intentional exception with `// guardrail-allow-hardcoded-card-padding: <reason>`.
 *
 * Placed in `world/src/testFixtures` alongside [ThemedSurfaceEnabledForwardingGuardrailScanner]
 * so guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object NeutralCardRuleAwarePaddingGuardrailScanner {

    const val ALLOW_HARDCODED_CARD_PADDING_COMMENT = "guardrail-allow-hardcoded-card-padding:"

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Neutral ThemedSurface(CARD) rule-aware padding guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val THEMED_SURFACE_CALL_RE = Regex("""(?<![.\w])ThemedSurface\s*\(""")
    private val NEUTRAL_COLOR_RE = Regex(
        """\b(?:surfaceContainer(?:Lowest|Low|High|Highest)?|surfaceVariant|surface|cardSurface)\b""",
    )
    private val SEMANTIC_COLOR_RE = Regex(
        """\b(?:primaryContainer|secondaryContainer|tertiaryContainer|errorContainer|inverseSurface|primary|secondary|tertiary|error)\b""",
    )
    private val ALPHA_COPY_RE = Regex("""\.copy\s*\(\s*alpha\s*=""")
    private val ALPHA_ONE_RE = Regex("""\balpha\s*=\s*1f\b""")
    private val ALPHA_ZERO_RE = Regex("""\balpha\s*=\s*0f\b""")
    private val PADDING_CALL_RE = Regex("""(?:\.padding|PaddingValues)\s*\(""")
    private val PADDING_TOKEN_RE = Regex("""\b(?:cardPadding|screenPadding)\b""")
    private val GUARDED_HELPER_RE = Regex(
        """\b(?:resolveThemedCardRuleAwareHorizontalPadding|resolveThemedCardContentPadding)\b""",
    )
    private val NAMED_ARG_RE = Regex("""^([A-Za-z_]\w*)\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val NESTED_SURFACE_RE = Regex("""(?<![.\w])(?:ThemedSurface|ThemedCard|ThemedViewportOverlay|ThemedHoldActionButton|Surface)\s*\(""")
    private val HORIZONTAL_PADDING_KEYS = setOf("horizontal", "start", "end", "all")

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
        if (!source.contains("ThemedSurface")) {
            return emptyList()
        }
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val violations = mutableListOf<String>()

        for (callMatch in THEMED_SURFACE_CALL_RE.findAll(masked)) {
            val argsOpen = callMatch.range.last
            val argsClose = findMatchingDelimiter(masked, argsOpen, '(', ')')
            if (argsClose == -1) continue

            val rawArgs = masked.substring(argsOpen + 1, argsClose)
            val args = splitTopLevelNamedArgs(rawArgs)

            val roleExpr = args["role"]
            if (roleExpr != null && !roleExpr.contains("CARD")) continue

            if (args["allowNeutralCardFillNormalization"]?.trim() == "false") continue

            val containerColorExpr = args["containerColor"]?.trim()
            if (!isNeutralOrDefaultCardContainerColor(containerColorExpr)) continue

            val bodyOpen = findTrailingLambdaOpenBrace(masked, argsClose + 1) ?: continue
            val bodyClose = findMatchingDelimiter(masked, bodyOpen, '{', '}')
            if (bodyClose == -1) continue

            val rawBody = masked.substring(bodyOpen + 1, bodyClose)
            val directBody = maskNestedSurfaceBodies(rawBody)

            val contentPaddingExpr = args["contentPadding"] ?: ""
            val hasGuardedHelper = GUARDED_HELPER_RE.containsMatchIn(contentPaddingExpr) ||
                GUARDED_HELPER_RE.containsMatchIn(directBody)
            if (hasGuardedHelper) continue

            val badContentPadding = hasHardcodedHorizontalCardOrScreenPadding(contentPaddingExpr)
            val badBodyPadding = hasHardcodedHorizontalCardOrScreenPadding(directBody)
            if (!badContentPadding && !badBodyPadding) continue

            val line = lineNumberAt(masked, callMatch.range.first)
            if (hasAllowCommentNearLine(rawLines, line, ALLOW_HARDCODED_CARD_PADDING_COMMENT)) continue

            violations += "$fileName:$line: neutral `ThemedSurface(role = ThemedSurfaceRole.CARD)` applies " +
                "hardcoded horizontal `cardPadding`/`screenPadding`. Migrate vertical Column cards to " +
                "`ThemedCard`, use `resolveThemedCardRuleAwareHorizontalPadding(...)` / " +
                "`resolveThemedCardContentPadding(...)`, or document an exception with " +
                "`// $ALLOW_HARDCODED_CARD_PADDING_COMMENT <reason>`."
        }

        return violations
    }

    private fun isNeutralOrDefaultCardContainerColor(containerColorExpr: String?): Boolean {
        if (containerColorExpr == null || containerColorExpr == "null") return true
        if (containerColorExpr.contains("Transparent") || ALPHA_ZERO_RE.containsMatchIn(containerColorExpr)) {
            return false
        }
        if (ALPHA_COPY_RE.containsMatchIn(containerColorExpr) && !ALPHA_ONE_RE.containsMatchIn(containerColorExpr)) {
            return false
        }
        val hasNeutral = NEUTRAL_COLOR_RE.containsMatchIn(containerColorExpr)
        if (hasNeutral) return true
        val hasSemantic = SEMANTIC_COLOR_RE.containsMatchIn(containerColorExpr)
        if (hasSemantic) return false
        return false
    }

    private fun hasHardcodedHorizontalCardOrScreenPadding(text: String): Boolean {
        if (!PADDING_TOKEN_RE.containsMatchIn(text)) return false
        for (match in PADDING_CALL_RE.findAll(text)) {
            val openIdx = match.range.last
            val closeIdx = findMatchingDelimiter(text, openIdx, '(', ')')
            if (closeIdx == -1) continue
            val inner = text.substring(openIdx + 1, closeIdx)
            if (!PADDING_TOKEN_RE.containsMatchIn(inner)) continue
            val namedArgs = splitTopLevelNamedArgs(inner)
            if (namedArgs.isEmpty()) {
                // Positional argument applies uniformly to all sides including horizontal.
                return true
            }
            for (key in HORIZONTAL_PADDING_KEYS) {
                val value = namedArgs[key] ?: continue
                if (PADDING_TOKEN_RE.containsMatchIn(value) && !GUARDED_HELPER_RE.containsMatchIn(value)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Masks nested `ThemedSurface(...) { ... }`, `ThemedCard(...) { ... }`, and `Surface(...) { ... }`
     * calls inside a card body so nested containers are evaluated independently rather than attributed
     * to the outer card.
     */
    private fun maskNestedSurfaceBodies(body: String): String {
        val out = body.toCharArray()
        for (match in NESTED_SURFACE_RE.findAll(body)) {
            val argsOpen = match.range.last
            val argsClose = findMatchingDelimiter(body, argsOpen, '(', ')')
            if (argsClose == -1) continue
            val lambdaOpen = findTrailingLambdaOpenBrace(body, argsClose + 1)
            val end = if (lambdaOpen != null) {
                findMatchingDelimiter(body, lambdaOpen, '{', '}').takeIf { it != -1 } ?: argsClose
            } else {
                argsClose
            }
            for (i in match.range.first..end) {
                if (out[i] != '\n') out[i] = ' '
            }
        }
        return String(out)
    }

    private fun splitTopLevelNamedArgs(rawArgs: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val cur = StringBuilder()
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0

        fun flushPart() {
            val part = cur.toString().trim()
            cur.setLength(0)
            if (part.isEmpty()) return
            val m = NAMED_ARG_RE.matchEntire(part) ?: return
            result[m.groupValues[1]] = m.groupValues[2].trim()
        }

        for (c in rawArgs) {
            if (c == ',' && parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                flushPart()
                continue
            }
            when (c) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '{' -> braceDepth++
                '}' -> if (braceDepth > 0) braceDepth--
                '[' -> bracketDepth++
                ']' -> if (bracketDepth > 0) bracketDepth--
            }
            cur.append(c)
        }
        flushPart()
        return result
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
