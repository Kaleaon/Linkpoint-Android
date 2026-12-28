package app.linkpoint.viewer

import java.io.File

/**
 * Fast JVM static CI guardrail scanner enforcing that adaptive chrome shells ([ThemedToolPanel]
 * and [ThemedBottomSheet] with `compactHeightScrollAdaptive = true`, the default) never wrap
 * an unguarded `LazyColumn` or `LazyVerticalGrid` that would crash with `IllegalStateException`
 * when `LocalCompactChromeUnifiedScroll` switches the enclosing shell to `Modifier.verticalScroll`.
 *
 * Placed in `world/src/testFixtures` alongside [ResponsiveTwoPaneMovableScanner] so guardrail
 * tests remain fast, self-contained, and compliant with `tools/ci/check_source_scraping_tests.py`.
 */
object CompactChromeLazyScrollGuardrailScanner {

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Compact-chrome lazy scroll guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val SHELL_CALL_RE = Regex("""\b(ThemedToolPanel|ThemedBottomSheet)\s*\(""")
    private val LAZY_CALL_RE = Regex("""\b(LazyColumn|LazyVerticalGrid)\s*\(""")
    private val ADAPTIVE_DISABLED_RE = Regex("""\bcompactHeightScrollAdaptive\s*=\s*false\b""")
    private val GUARDED_LAZY_ARGS_RE = Regex(
        """\b(?:adaptiveSheetListHeight|viewportBoundedHeightIn|heightIn)\s*\(|\.\s*height\s*\(""",
    )
    private val UNIFIED_SCROLL_ELSE_BRANCH_RE = Regex(
        """\bLocalCompactChromeUnifiedScroll\b""",
    )
    private val COMPOSABLE_FUN_RE = Regex(
        """(?:@Composable\s+)(?:(?:private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val CALL_NAME_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")

    private val EXCLUDED_INFRA_FILES = setOf(
        "CompactChromeScrollContract.kt",
        "ThemedToolChrome.kt",
        "ThemedBottomSheet.kt",
    )

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    /**
     * Masks comments (preserving newlines for accurate line reporting) and string literals using
     * a linear O(N) pass so arbitrarily long string/comment blocks never overflow regex stacks.
     */
    fun maskCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            val next = if (i + 1 < n) source[i + 1] else '\u0000'
            when {
                // Single-line comment: // ... \n
                c == '/' && next == '/' -> {
                    i += 2
                    while (i < n && source[i] != '\n') {
                        i++
                    }
                }

                // Block comment (supports Kotlin nested /* ... */)
                c == '/' && next == '*' -> {
                    var depth = 1
                    i += 2
                    while (i < n && depth > 0) {
                        val ch = source[i]
                        val nx = if (i + 1 < n) source[i + 1] else '\u0000'
                        if (ch == '/' && nx == '*') {
                            depth++
                            i += 2
                        } else if (ch == '*' && nx == '/') {
                            depth--
                            i += 2
                        } else {
                            if (ch == '\n') out.append('\n')
                            i++
                        }
                    }
                }

                // Triple-quoted raw string literal: """ ... """
                c == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append('"')
                    i += 3
                    while (i < n) {
                        if (source[i] == '"' && i + 2 < n && source[i + 1] == '"' && source[i + 2] == '"') {
                            i += 3
                            break
                        }
                        if (source[i] == '\n') out.append('\n')
                        i++
                    }
                    out.append('"')
                }

                // Regular double-quoted string literal
                c == '"' -> {
                    out.append('"')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            if (source[i + 1] == '\n') out.append('\n')
                            i += 2
                        } else if (ch == '"') {
                            i++
                            break
                        } else {
                            if (ch == '\n') out.append('\n')
                            i++
                        }
                    }
                    out.append('"')
                }

                // Character literal
                c == '\'' -> {
                    out.append('\'')
                    i++
                    while (i < n) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < n) {
                            i += 2
                        } else if (ch == '\'') {
                            i++
                            break
                        } else {
                            if (ch == '\n') out.append('\n')
                            i++
                        }
                    }
                    out.append('\'')
                }

                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /**
     * Scans a single Kotlin UI source file for `ThemedToolPanel` or `ThemedBottomSheet` shells
     * (with default or explicit `compactHeightScrollAdaptive = true`) that wrap unguarded
     * `LazyColumn` or `LazyVerticalGrid` calls directly or via same-file `@Composable` helpers.
     */
    fun scanUiSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val masked = maskCommentsAndStrings(source)
        val helperBodies = indexComposableFunctions(masked)
        val violations = mutableListOf<String>()

        for (shellMatch in SHELL_CALL_RE.findAll(masked)) {
            val shellName = shellMatch.groupValues[1]
            val openParenIdx = shellMatch.range.last
            val (args, bodyStart, body) = extractCallArgsAndTrailingLambda(masked, openParenIdx)
            if (body.isEmpty()) continue
            if (ADAPTIVE_DISABLED_RE.containsMatchIn(args)) continue

            val shellLine = lineNumberAt(masked, shellMatch.range.first)

            // 1. Direct lazy children inside the shell body.
            scanBodyForUnguardedLazy(
                fileName = fileName,
                shellName = shellName,
                shellLine = shellLine,
                body = body,
                bodyStartOffset = bodyStart,
                fullMaskedSource = masked,
                viaHelper = null,
                violations = violations,
            )

            // 2. Transitive same-file @Composable helper calls (up to depth 3).
            val visitedHelpers = mutableSetOf<String>()
            var frontier = collectCalledUpperCamelNames(body)
            var depth = 0
            while (frontier.isNotEmpty() && depth < 3) {
                val nextFrontier = mutableSetOf<String>()
                for (callee in frontier) {
                    if (!visitedHelpers.add(callee)) continue
                    val helper = helperBodies[callee] ?: continue
                    scanBodyForUnguardedLazy(
                        fileName = fileName,
                        shellName = shellName,
                        shellLine = shellLine,
                        body = helper.body,
                        bodyStartOffset = helper.bodyStart,
                        fullMaskedSource = masked,
                        viaHelper = callee,
                        violations = violations,
                    )
                    nextFrontier += collectCalledUpperCamelNames(helper.body)
                }
                frontier = nextFrontier
                depth++
            }
        }

        return violations.distinct()
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }
        val violations = mutableListOf<String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(uiDir).path }
            .forEach { file ->
                val relName = file.relativeTo(uiDir).path
                violations += scanUiSource(file.name, file.readText()).map { msg ->
                    if (relName.contains('/')) msg.replaceFirst(file.name, relName) else msg
                }
            }

        return ScanReport(violations = violations)
    }

    private data class HelperBody(
        val bodyStart: Int,
        val body: String,
    )

    private fun scanBodyForUnguardedLazy(
        fileName: String,
        shellName: String,
        shellLine: Int,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        for (lazyMatch in LAZY_CALL_RE.findAll(body)) {
            val lazyName = lazyMatch.groupValues[1]
            val (lazyArgs, _, _) = extractCallArgsAndTrailingLambda(body, lazyMatch.range.last)
            if (GUARDED_LAZY_ARGS_RE.containsMatchIn(lazyArgs)) continue
            if (isGuardedByUnifiedScrollBranch(body, lazyMatch.range.first)) continue

            val lazyLine = lineNumberAt(fullMaskedSource, bodyStartOffset + lazyMatch.range.first)
            val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""
            violations += "$fileName:$lazyLine nests unguarded $lazyName inside $shellName " +
                "(line $shellLine)$helperSuffix without CompactChromeAdaptiveList, " +
                "CompactChromeAdaptiveGrid, Modifier.adaptiveSheetListHeight, or explicit heightIn/height bounds."
        }
    }

    /**
     * Returns `true` when [body] reads `LocalCompactChromeUnifiedScroll` before [lazyOffset] and
     * places the lazy container inside an `else` branch (e.g. `if (unifiedScroll) Column { ... } else LazyColumn { ... }`).
     */
    private fun isGuardedByUnifiedScrollBranch(body: String, lazyOffset: Int): Boolean {
        val prefix = body.substring(0, lazyOffset)
        if (!UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(prefix)) return false
        val lastElse = prefix.lastIndexOf("else")
        if (lastElse < 0) return false
        val betweenElseAndLazy = prefix.substring(lastElse)
        return betweenElseAndLazy.contains("{")
    }

    private fun indexComposableFunctions(masked: String): Map<String, HelperBody> {
        val result = mutableMapOf<String, HelperBody>()
        for (match in COMPOSABLE_FUN_RE.findAll(masked)) {
            val name = match.groupValues[1]
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingDelimiter(masked, openParenIdx, '(', ')')
            if (closeParenIdx < 0) continue
            var i = closeParenIdx + 1
            while (i < masked.length && masked[i] != '{' && masked[i] != '=') {
                i++
            }
            if (i < masked.length && masked[i] == '{') {
                val closeBraceIdx = findMatchingDelimiter(masked, i, '{', '}')
                if (closeBraceIdx > i) {
                    result[name] = HelperBody(
                        bodyStart = i,
                        body = masked.substring(i, closeBraceIdx + 1),
                    )
                }
            }
        }
        return result
    }

    private fun collectCalledUpperCamelNames(body: String): Set<String> = CALL_NAME_RE.findAll(body)
        .map { it.groupValues[1] }
        .filter { it != "ThemedToolPanel" && it != "ThemedBottomSheet" && it != "LazyColumn" && it != "LazyVerticalGrid" }
        .toSet()

    private fun extractCallArgsAndTrailingLambda(
        code: String,
        openParenIdx: Int,
    ): Triple<String, Int, String> {
        val closeParenIdx = findMatchingDelimiter(code, openParenIdx, '(', ')')
        if (closeParenIdx < 0) return Triple("", -1, "")
        val args = code.substring(openParenIdx, closeParenIdx + 1)
        var j = closeParenIdx + 1
        while (j < code.length && code[j].isWhitespace()) {
            j++
        }
        if (j < code.length && code[j] == '{') {
            val closeBraceIdx = findMatchingDelimiter(code, j, '{', '}')
            if (closeBraceIdx > j) {
                return Triple(args, j, code.substring(j, closeBraceIdx + 1))
            }
        }
        return Triple(args, -1, "")
    }

    private fun findMatchingDelimiter(
        code: String,
        startIdx: Int,
        open: Char,
        close: Char,
    ): Int {
        var depth = 0
        var i = startIdx
        while (i < code.length) {
            when (code[i]) {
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

    private fun lineNumberAt(code: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(code.length)
        for (i in 0 until limit) {
            if (code[i] == '\n') line++
        }
        return line
    }
}
