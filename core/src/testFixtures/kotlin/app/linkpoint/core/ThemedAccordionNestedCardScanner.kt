package app.linkpoint.core

import java.io.File

/**
 * Structural static guardrail scanner ensuring `ThemedAccordionSection` bodies across all UI
 * module roots declared in `tools/ci/ui_token_exemption_manifest.json` do not directly nest
 * default-ruled `ThemedCard` or `ThemedSurface(role = ThemedSurfaceRole.CARD)` wrappers, or
 * standalone-reused card helpers without `embeddedInAccordion = true`.
 *
 * Expanded accordion bodies must use `ThemedAccordionBodyContainer` (directly or via an explicit
 * `embeddedInAccordion = true` flag on shared helpers) so Press (`CardStyle.QUIET`) and
 * Swiss / Rule Rail (`CardStyle.RULE`) packs render a single hairline rule and flush grid
 * alignment instead of stacking duplicate rules and inset card padding.
 */
object ThemedAccordionNestedCardScanner {

    enum class ViolationKind {
        DIRECT_THEMED_CARD,
        DIRECT_THEMED_SURFACE_CARD,
        SHARED_CARD_MISSING_EMBEDDED_FLAG,
    }

    data class Violation(
        val filePath: String,
        val lineNumber: Int,
        val kind: ViolationKind,
        val line: String,
    ) {
        override fun toString(): String = "$filePath:$lineNumber [$kind]: " +
            "ThemedAccordionSection body must use ThemedAccordionBodyContainer instead of a nested ruled card -> ${line.trim()}"
    }

    private const val ACCORDION_COMPONENT_FILE_SUFFIX = "/ThemedAccordionSection.kt"

    private val ACCORDION_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedAccordionSection\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val NESTED_CALL_REGEX = Regex(
        """(?<![A-Za-z0-9_.])(ThemedCard|ThemedSurface|PoseStandControlCard|PbrColorCard|BuildStudioUvCanvasCard|RadarModerationBar)\s*\(""",
    )
    private val ROLE_CARD_ARG_REGEX = Regex("""^role\s*=\s*(?:[A-Za-z0-9_.]+\.)?ThemedSurfaceRole\.CARD$""")
    private val USE_DEFAULT_BORDER_FALSE_ARG_REGEX = Regex("""^useDefaultBorder\s*=\s*false$""")
    private val EMBEDDED_IN_ACCORDION_TRUE_ARG_REGEX = Regex("""^embeddedInAccordion\s*=\s*true$""")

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
            if (repoRelativePath.endsWith(ACCORDION_COMPONENT_FILE_SUFFIX) || repoRelativePath == "ThemedAccordionSection.kt") {
                continue
            }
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
        val reportedOffsets = mutableSetOf<Int>()

        for (accordionMatch in ACCORDION_CALL_REGEX.findAll(masked)) {
            val callStart = accordionMatch.range.first
            val prefixStart = (callStart - 16).coerceAtLeast(0)
            val prefix = masked.substring(prefixStart, callStart)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(prefix)) {
                continue
            }
            val openParenIdx = accordionMatch.range.last
            val closeParenIdx = findMatchingDelimiter(masked, openParenIdx, '(', ')') ?: continue
            val bodyOpenIdx = skipWhitespace(masked, closeParenIdx + 1)
            if (bodyOpenIdx >= masked.length || masked[bodyOpenIdx] != '{') {
                continue
            }
            val bodyCloseIdx = findMatchingDelimiter(masked, bodyOpenIdx, '{', '}') ?: continue
            val bodyMasked = masked.substring(bodyOpenIdx + 1, bodyCloseIdx)
            val bodyBaseOffset = bodyOpenIdx + 1

            for (nestedMatch in NESTED_CALL_REGEX.findAll(bodyMasked)) {
                val nestedLocalStart = nestedMatch.range.first
                val nestedAbsoluteStart = bodyBaseOffset + nestedLocalStart
                if (!reportedOffsets.add(nestedAbsoluteStart)) {
                    continue
                }
                val nestedPrefixStart = (nestedLocalStart - 16).coerceAtLeast(0)
                val nestedPrefix = bodyMasked.substring(nestedPrefixStart, nestedLocalStart)
                if (FUN_DECL_PREFIX_REGEX.containsMatchIn(nestedPrefix)) {
                    continue
                }
                val calleeName = nestedMatch.groupValues[1]
                val nestedOpenParen = nestedMatch.range.last
                val nestedCloseParen = findMatchingDelimiter(bodyMasked, nestedOpenParen, '(', ')') ?: continue
                val argsMasked = bodyMasked.substring(nestedOpenParen + 1, nestedCloseParen)
                val topLevelArgs = splitTopLevelArgs(argsMasked)

                val kind = when (calleeName) {
                    "ThemedCard" -> {
                        val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
                        if (disablesDefaultBorder) null else ViolationKind.DIRECT_THEMED_CARD
                    }

                    "ThemedSurface" -> {
                        val isCardRole = topLevelArgs.any { ROLE_CARD_ARG_REGEX.matches(it) }
                        val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
                        if (isCardRole && !disablesDefaultBorder) ViolationKind.DIRECT_THEMED_SURFACE_CARD else null
                    }

                    else -> {
                        val isEmbedded = topLevelArgs.any { EMBEDDED_IN_ACCORDION_TRUE_ARG_REGEX.matches(it) }
                        if (isEmbedded) null else ViolationKind.SHARED_CARD_MISSING_EMBEDDED_FLAG
                    }
                } ?: continue

                val lineNumber = lineNumberForOffset(lineStarts, nestedAbsoluteStart)
                val rawLine = rawLines.getOrElse(lineNumber - 1) { "" }
                violations += Violation(
                    filePath = filePath,
                    lineNumber = lineNumber,
                    kind = kind,
                    line = rawLine,
                )
            }
        }
        return violations
    }

    private fun skipWhitespace(
        text: String,
        startIdx: Int,
    ): Int {
        var idx = startIdx
        while (idx < text.length && text[idx].isWhitespace()) {
            idx++
        }
        return idx
    }

    private fun findMatchingDelimiter(
        text: String,
        openIdx: Int,
        openChar: Char,
        closeChar: Char,
    ): Int? {
        var depth = 0
        for (i in openIdx until text.length) {
            when (text[i]) {
                openChar -> depth++

                closeChar -> {
                    depth--
                    if (depth == 0) {
                        return i
                    }
                }
            }
        }
        return null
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

                ',' -> {
                    if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                        val trimmed = current.toString().trim()
                        if (trimmed.isNotEmpty()) {
                            result += trimmed
                        }
                        current.setLength(0)
                        continue
                    }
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

    private fun computeLineStartOffsets(source: String): IntArray {
        val starts = mutableListOf(0)
        for (i in source.indices) {
            if (source[i] == '\n') {
                starts += i + 1
            }
        }
        return starts.toIntArray()
    }

    private fun lineNumberForOffset(
        lineStarts: IntArray,
        offset: Int,
    ): Int {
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
