package app.linkpoint.core

import java.io.File

/**
 * Static guardrail scanner ensuring `ThemedSurface`, `ThemedViewportOverlay`,
 * `ThemedClickableSurface`, and `ThemedToggleableSurface` calls with `useDefaultBorder = false`
 * across every UI module root declared in `tools/ci/ui_token_exemption_manifest.json` explicitly
 * declare their Brutalist border intent via `allowBorderlessInBrutalist = ...` or supply a
 * verified non-null `border` (or `borderColor`) argument.
 *
 * In Brutalist mode, these themed surface wrappers enforce a four-sided 1dp default border
 * whenever `border` is `null` and `allowBorderlessInBrutalist` is `false`, even when
 * `useDefaultBorder = false`. Docked bars with their own edge dividers and intentionally
 * borderless rows must pass `allowBorderlessInBrutalist = true`, while cards, tiles, and badges
 * that intentionally rely on Brutalist's 1dp default border must pass
 * `allowBorderlessInBrutalist = false` explicitly.
 */
object BrutalistBorderlessSurfaceScanner {

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val line: String,
        val wrapperName: String = "ThemedSurface",
    ) {
        override fun toString(): String = "$filePath:$lineNumber: $wrapperName(..., useDefaultBorder = false) omits " +
            "allowBorderlessInBrutalist and does not supply a verified non-null border -> ${line.trim()}"
    }

    private val THEMED_SURFACE_CALL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])(ThemedSurface|ThemedViewportOverlay|ThemedClickableSurface|ThemedToggleableSurface)\s*\(""",
    )
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val USE_DEFAULT_BORDER_FALSE_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*false$""")
    private val ALLOW_BORDERLESS_ARG_REGEX = Regex("""^allowBorderlessInBrutalist\s*=""")
    private val BORDER_ARG_REGEX = Regex("""^border\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val BORDER_COLOR_ARG_REGEX = Regex("""^borderColor\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val NULL_EQUALITY_CHECK_REGEX = Regex("""[!=]==?\s*null\b""")
    private val NULL_LITERAL_REGEX = Regex("""\bnull\b""")
    private val NULLABLE_BORDER_OPERATOR_REGEX = Regex("""\?\.|\btakeIf\b|\btakeUnless\b|\bas\?""")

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
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            val topLevelArgs = splitTopLevelArgs(argsMasked)

            val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
            if (!disablesDefaultBorder) {
                continue
            }

            val hasExplicitBrutalistOpt = topLevelArgs.any { ALLOW_BORDERLESS_ARG_REGEX.containsMatchIn(it) }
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
            )
        }
        return violations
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

    private fun findMatchingCloseParen(text: String, openParenIdx: Int): Int? {
        var depth = 0
        for (i in openParenIdx until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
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
