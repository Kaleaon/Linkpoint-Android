package app.linkpoint.core

import java.io.File

/**
 * Structural static guardrail scanner ensuring `ThemedAccordionSection` bodies across all UI
 * module roots declared in `tools/ci/ui_token_exemption_manifest.json` do not directly nest
 * default-ruled `ThemedCard`, `ThemedSurface` (with `CARD`, omitted, or full-width `TILE` role),
 * or discovered card helper composables without `embeddedInAccordion = true`.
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
    private const val SURFACES_COMPONENT_FILE_SUFFIX = "/ThemedSurfacesAndCards.kt"

    private val PRIMITIVE_EXCLUDED_NAMES = setOf(
        "ThemedCard",
        "ThemedSurface",
        "ThemedAccordionSection",
        "ThemedAccordionBodyContainer",
    )

    private val ACCORDION_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedAccordionSection\s*\(""")
    private val ACCORDION_BODY_CONTAINER_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])ThemedAccordionBodyContainer\s*\(""")
    private val FUN_DECL_PREFIX_REGEX = Regex("""\bfun\s+$""")
    private val FUN_DECL_REGEX = Regex("""\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_.]+\.)?([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
    private val COMPOSABLE_ANNOTATION_REGEX = Regex("""@Composable\b""")
    private val EMBEDDED_IN_ACCORDION_PARAM_REGEX = Regex("""\bembeddedInAccordion\s*:\s*Boolean\b""")
    private val CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
    private val DIRECT_SURFACE_OR_CARD_CALL_REGEX = Regex("""(?<![A-Za-z0-9_.])(ThemedCard|ThemedSurface)\s*\(""")
    private val ROLE_ARG_PREFIX_REGEX = Regex("""^role\s*=""")
    private val ROLE_CARD_ARG_REGEX = Regex("""^role\s*=\s*(?:[A-Za-z0-9_.]+\.)?ThemedSurfaceRole\.CARD$""")
    private val ROLE_TILE_ARG_REGEX = Regex("""^role\s*=\s*(?:[A-Za-z0-9_.]+\.)?ThemedSurfaceRole\.TILE$""")
    private val FILL_MAX_WIDTH_REGEX = Regex("""\bfillMaxWidth\s*\(""")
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
        val sources = LinkedHashMap<String, String>()
        for ((repoRelativePath, file) in UiSourceRootManifest.listRepoRelativeMainKotlinFiles(repoRoot)) {
            sources[repoRelativePath] = file.readText()
        }
        return scanSources(sources)
    }

    /**
     * Two-pass scan over a map of `(filePath -> source)`:
     * 1. Indexes composable card helpers across all provided files.
     * 2. Scans every `ThemedAccordionSection` body for direct ruled cards/surfaces and calls to
     *    discovered card helpers missing `embeddedInAccordion = true`.
     */
    fun scanSources(
        sources: Map<String, String>,
    ): List<Violation> {
        val maskedByPath = LinkedHashMap<String, String>(sources.size)
        for ((filePath, source) in sources) {
            maskedByPath[filePath] = KotlinSourceMasking.maskCommentsAndStrings(source)
        }
        val discoveredHelpers = discoverCardHelperNamesFromMasked(maskedByPath)
        val violations = mutableListOf<Violation>()
        for ((filePath, source) in sources) {
            if (isAccordionComponentFile(filePath)) {
                continue
            }
            violations += scanMaskedSource(
                filePath = filePath,
                source = source,
                masked = maskedByPath.getValue(filePath),
                discoveredCardHelpers = discoveredHelpers,
            )
        }
        return violations
    }

    /**
     * Pass 1 helper indexer over a map of `(filePath -> source)`. Returns the set of `@Composable`
     * function names that render a ruled `ThemedCard`, a `ThemedSurface` with `CARD` or omitted
     * role, or a full-width `ThemedSurface` with `TILE` role without `ThemedAccordionBodyContainer`,
     * or declare an `embeddedInAccordion: Boolean` parameter.
     */
    fun discoverCardHelperNames(
        sources: Map<String, String>,
    ): Set<String> {
        val maskedByPath = LinkedHashMap<String, String>(sources.size)
        for ((filePath, source) in sources) {
            maskedByPath[filePath] = KotlinSourceMasking.maskCommentsAndStrings(source)
        }
        return discoverCardHelperNamesFromMasked(maskedByPath)
    }

    fun scanSource(
        filePath: String,
        source: String,
        discoveredCardHelpers: Set<String> = emptySet(),
    ): List<Violation> {
        val masked = KotlinSourceMasking.maskCommentsAndStrings(source)
        val localHelpers = discoverCardHelperNamesFromMasked(mapOf(filePath to masked))
        val effectiveHelpers = if (discoveredCardHelpers.isEmpty()) {
            localHelpers
        } else {
            localHelpers + discoveredCardHelpers
        }
        return scanMaskedSource(
            filePath = filePath,
            source = source,
            masked = masked,
            discoveredCardHelpers = effectiveHelpers,
        )
    }

    private fun isAccordionComponentFile(filePath: String): Boolean = filePath.endsWith(ACCORDION_COMPONENT_FILE_SUFFIX) || filePath == "ThemedAccordionSection.kt"

    private fun isSurfacesComponentFile(filePath: String): Boolean = filePath.endsWith(SURFACES_COMPONENT_FILE_SUFFIX) || filePath == "ThemedSurfacesAndCards.kt"

    private fun discoverCardHelperNamesFromMasked(
        maskedByPath: Map<String, String>,
    ): Set<String> {
        val helpers = LinkedHashSet<String>()
        for ((filePath, masked) in maskedByPath) {
            if (isAccordionComponentFile(filePath) || isSurfacesComponentFile(filePath)) {
                continue
            }
            for (funMatch in FUN_DECL_REGEX.findAll(masked)) {
                val funName = funMatch.groupValues[1]
                if (funName in PRIMITIVE_EXCLUDED_NAMES) {
                    continue
                }
                if (!hasPrecedingComposableAnnotation(masked, funMatch.range.first)) {
                    continue
                }
                val openParenIdx = funMatch.range.last
                val closeParenIdx = findMatchingDelimiter(masked, openParenIdx, '(', ')') ?: continue
                val paramsMasked = masked.substring(openParenIdx + 1, closeParenIdx)
                if (EMBEDDED_IN_ACCORDION_PARAM_REGEX.containsMatchIn(paramsMasked)) {
                    helpers += funName
                    continue
                }
                val bodyMasked = extractFunctionBody(masked, closeParenIdx + 1) ?: continue
                val bodyWithoutAccordions = stripAccordionBodies(bodyMasked)
                if (ACCORDION_BODY_CONTAINER_CALL_REGEX.containsMatchIn(bodyWithoutAccordions)) {
                    continue
                }
                if (containsRuledCardOrSurfaceCall(bodyWithoutAccordions)) {
                    helpers += funName
                }
            }
        }
        return helpers
    }

    private fun hasPrecedingComposableAnnotation(
        masked: String,
        funKeywordOffset: Int,
    ): Boolean {
        var scanIdx = funKeywordOffset - 1
        val lowerBound = (funKeywordOffset - 400).coerceAtLeast(0)
        while (scanIdx >= lowerBound) {
            val ch = masked[scanIdx]
            if (ch == '}' || ch == '{' || ch == ';') {
                break
            }
            scanIdx--
        }
        val headerSlice = masked.substring(scanIdx + 1, funKeywordOffset)
        return COMPOSABLE_ANNOTATION_REGEX.containsMatchIn(headerSlice)
    }

    private fun extractFunctionBody(
        masked: String,
        afterParamsIdx: Int,
    ): String? {
        var idx = skipWhitespace(masked, afterParamsIdx)
        if (idx >= masked.length) return null
        if (masked[idx] == ':') {
            idx++
            var angleDepth = 0
            var parenDepth = 0
            while (idx < masked.length) {
                when (masked[idx]) {
                    '<' -> angleDepth++
                    '>' -> if (angleDepth > 0) angleDepth--
                    '(' -> parenDepth++
                    ')' -> if (parenDepth > 0) parenDepth--
                    '{', '=' -> if (angleDepth == 0 && parenDepth == 0) break
                }
                idx++
            }
        }
        if (idx >= masked.length) return null
        return when (masked[idx]) {
            '{' -> {
                val closeBraceIdx = findMatchingDelimiter(masked, idx, '{', '}') ?: return null
                masked.substring(idx + 1, closeBraceIdx)
            }

            '=' -> {
                val exprStart = skipWhitespace(masked, idx + 1)
                val nextLineEnd = masked.indexOf('\n', exprStart).takeIf { it >= 0 } ?: masked.length
                val openParen = masked.indexOf('(', exprStart).takeIf { it in exprStart until nextLineEnd }
                if (openParen != null) {
                    val closeParen = findMatchingDelimiter(masked, openParen, '(', ')')
                    if (closeParen != null) {
                        val afterParen = skipWhitespace(masked, closeParen + 1)
                        if (afterParen < masked.length && masked[afterParen] == '{') {
                            val closeBrace = findMatchingDelimiter(masked, afterParen, '{', '}') ?: return null
                            return masked.substring(exprStart, closeBrace + 1)
                        }
                        return masked.substring(exprStart, closeParen + 1)
                    }
                }
                masked.substring(exprStart, nextLineEnd)
            }

            else -> null
        }
    }

    private fun stripAccordionBodies(bodyMasked: String): String {
        val matches = ACCORDION_CALL_REGEX.findAll(bodyMasked).toList()
        if (matches.isEmpty()) return bodyMasked
        val chars = bodyMasked.toCharArray()
        for (match in matches) {
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingDelimiter(bodyMasked, openParenIdx, '(', ')') ?: continue
            val bodyOpenIdx = skipWhitespace(bodyMasked, closeParenIdx + 1)
            if (bodyOpenIdx >= bodyMasked.length || bodyMasked[bodyOpenIdx] != '{') continue
            val bodyCloseIdx = findMatchingDelimiter(bodyMasked, bodyOpenIdx, '{', '}') ?: continue
            for (i in (bodyOpenIdx + 1) until bodyCloseIdx) {
                if (chars[i] != '\n') chars[i] = ' '
            }
        }
        return String(chars)
    }

    private fun containsRuledCardOrSurfaceCall(bodyMasked: String): Boolean {
        for (match in DIRECT_SURFACE_OR_CARD_CALL_REGEX.findAll(bodyMasked)) {
            val localStart = match.range.first
            val prefixStart = (localStart - 16).coerceAtLeast(0)
            if (FUN_DECL_PREFIX_REGEX.containsMatchIn(bodyMasked.substring(prefixStart, localStart))) {
                continue
            }
            val calleeName = match.groupValues[1]
            val openParen = match.range.last
            val closeParen = findMatchingDelimiter(bodyMasked, openParen, '(', ')') ?: continue
            val argsMasked = bodyMasked.substring(openParen + 1, closeParen)
            val topLevelArgs = splitTopLevelArgs(argsMasked)
            val kind = classifyDirectSurfaceOrCard(calleeName, topLevelArgs, argsMasked)
            if (kind != null) {
                return true
            }
        }
        return false
    }

    private fun classifyDirectSurfaceOrCard(
        calleeName: String,
        topLevelArgs: List<String>,
        argsMasked: String,
    ): ViolationKind? {
        val disablesDefaultBorder = topLevelArgs.any { USE_DEFAULT_BORDER_FALSE_ARG_REGEX.matches(it) }
        if (disablesDefaultBorder) {
            return null
        }
        return when (calleeName) {
            "ThemedCard" -> ViolationKind.DIRECT_THEMED_CARD

            "ThemedSurface" -> {
                val roleArg = topLevelArgs.firstOrNull { ROLE_ARG_PREFIX_REGEX.containsMatchIn(it) }
                when {
                    roleArg == null -> ViolationKind.DIRECT_THEMED_SURFACE_CARD

                    ROLE_CARD_ARG_REGEX.matches(roleArg) -> ViolationKind.DIRECT_THEMED_SURFACE_CARD

                    ROLE_TILE_ARG_REGEX.matches(roleArg) && FILL_MAX_WIDTH_REGEX.containsMatchIn(argsMasked) ->
                        ViolationKind.DIRECT_THEMED_SURFACE_CARD

                    else -> null
                }
            }

            else -> null
        }
    }

    private fun scanMaskedSource(
        filePath: String,
        source: String,
        masked: String,
        discoveredCardHelpers: Set<String>,
    ): List<Violation> {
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

            for (nestedMatch in CALL_REGEX.findAll(bodyMasked)) {
                val calleeName = nestedMatch.groupValues[1]
                val isDirectSurfaceOrCard = calleeName == "ThemedCard" || calleeName == "ThemedSurface"
                val isDiscoveredHelper = !isDirectSurfaceOrCard && calleeName in discoveredCardHelpers
                if (!isDirectSurfaceOrCard && !isDiscoveredHelper) {
                    continue
                }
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
                val nestedOpenParen = nestedMatch.range.last
                val nestedCloseParen = findMatchingDelimiter(bodyMasked, nestedOpenParen, '(', ')') ?: continue
                val argsMasked = bodyMasked.substring(nestedOpenParen + 1, nestedCloseParen)
                val topLevelArgs = splitTopLevelArgs(argsMasked)

                val kind = if (isDirectSurfaceOrCard) {
                    classifyDirectSurfaceOrCard(calleeName, topLevelArgs, argsMasked)
                } else {
                    val isEmbedded = topLevelArgs.any { EMBEDDED_IN_ACCORDION_TRUE_ARG_REGEX.matches(it) }
                    if (isEmbedded) null else ViolationKind.SHARED_CARD_MISSING_EMBEDDED_FLAG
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
