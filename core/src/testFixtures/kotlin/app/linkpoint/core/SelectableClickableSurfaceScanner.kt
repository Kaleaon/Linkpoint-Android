package app.linkpoint.core

import java.io.File

/**
 * Static guardrail scanner ensuring clickable `ThemedSurface(onClick = ...)` and
 * `ThemedClickableSurface(...)` calls across every UI module root declared in
 * `tools/ci/ui_token_exemption_manifest.json` pass `selected = ...` whenever they branch
 * `containerColor`, `color`, `contentColor`, `border`, or `borderColor` on selection or
 * expanded/active state.
 *
 * `ThemedClickableSurface` and the clickable `ThemedSurface` overload default `selected = false`
 * and forward `selectedOrActive = selected` to `rememberBevelRaised`. Callers that visually style
 * active, selected, or expanded states without passing `selected = ...` stay raised instead of
 * recessing in Skeuomorph and Retro bevel packs.
 */
object SelectableClickableSurfaceScanner {

    /**
     * Narrow, documented allowlist of repo-relative or file-name paths for intentionally
     * non-recessing primitives (kept empty unless a verified exception is documented here).
     */
    val ALLOWLIST: Set<String> = emptySet()

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val surfaceName: String,
        val styledArgs: List<String>,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber: $surfaceName branches ${styledArgs.joinToString(", ")} " +
            "on selection/expanded state without passing selected = ... -> ${line.trim()}"
    }

    private val SURFACE_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])(ThemedSurface|ThemedClickableSurface)\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val ON_CLICK_ARG_REGEX = Regex("""^onClick\s*=""")
    private val SELECTED_ARG_REGEX = Regex("""^selected\s*=""")
    private val STYLE_ARG_REGEX = Regex("""^(containerColor|color|contentColor|border|borderColor)\s*=\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)
    private val SELECTION_OR_EXPANDED_IDENT_REGEX = Regex(
        """\b(?:isSelected\w*|selected\w*|isExpanded\w*|expanded\w*|isChecked\w*|checked\w*|""" +
            """activeRecording\w*|activePersona\w*|isActive\w*|isToggled\w*|toggled\w*|""" +
            """categoryMenuOpen\w*|menuOpen\w*|isMenuOpen\w*)\b""",
    )

    fun resolveMainKotlinRoots(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
    ): List<File> = UiSourceRootManifest.resolveMainKotlinRoots(repoRoot)

    fun scanManifestUiModules(
        repoRoot: File = UiSourceRootManifest.resolveRepoRoot(),
        allowlist: Set<String> = ALLOWLIST,
    ): List<Violation> {
        val mainRoots = resolveMainKotlinRoots(repoRoot)
        check(mainRoots.isNotEmpty()) {
            "Expected at least one main Kotlin root from ${UiSourceRootManifest.MANIFEST_REL_PATH} under ${repoRoot.absolutePath}"
        }
        val violations = mutableListOf<Violation>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeMainKotlinFiles(repoRoot)) {
            violations += scanSource(
                filePath = repoRelativePath,
                source = file.readText(),
                allowlist = allowlist,
            )
        }
        return violations
    }

    fun scanSource(
        filePath: String,
        source: String,
        allowlist: Set<String> = ALLOWLIST,
    ): List<Violation> {
        val normalizedPath = filePath.replace('\\', '/')
        val fileName = normalizedPath.substringAfterLast('/')
        if (normalizedPath in allowlist || fileName in allowlist) {
            return emptyList()
        }

        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val rawLines = source.lines()
        val lineStarts = computeLineStartOffsets(source)
        val violations = mutableListOf<Violation>()

        for (match in SURFACE_CALL_REGEX.findAll(masked)) {
            val callStart = match.range.first
            val prefixStart = (callStart - 16).coerceAtLeast(0)
            val prefix = masked.substring(prefixStart, callStart)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }
            val surfaceName = match.groupValues[1]
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(masked, openParenIdx) ?: continue
            val argsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
            val topLevelArgs = splitTopLevelArgs(argsMasked)

            if (surfaceName == "ThemedSurface" && topLevelArgs.none { ON_CLICK_ARG_REGEX.containsMatchIn(it) }) {
                continue
            }

            if (topLevelArgs.any { SELECTED_ARG_REGEX.containsMatchIn(it) }) {
                continue
            }

            val styledArgs = mutableListOf<String>()
            for (arg in topLevelArgs) {
                val styleMatch = STYLE_ARG_REGEX.matchEntire(arg) ?: continue
                val argName = styleMatch.groupValues[1]
                val argExpr = styleMatch.groupValues[2]
                if (SELECTION_OR_EXPANDED_IDENT_REGEX.containsMatchIn(argExpr)) {
                    styledArgs += argName
                }
            }
            if (styledArgs.isEmpty()) {
                continue
            }

            val lineNumber = lineNumberForOffset(lineStarts, callStart)
            val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
            violations += Violation(
                filePath = filePath,
                lineNumber = lineNumber,
                surfaceName = surfaceName,
                styledArgs = styledArgs,
                line = rawLine,
            )
        }
        return violations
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
