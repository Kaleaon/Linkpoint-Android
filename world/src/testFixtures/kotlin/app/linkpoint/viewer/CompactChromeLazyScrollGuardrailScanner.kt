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

    private val SHELL_CALL_RE = Regex("""\b(ThemedToolPanel|ThemedBottomSheet|ThemedDialog)\s*\(""")
    private val LAZY_CALL_RE = Regex("""\b(LazyColumn|LazyVerticalGrid|ResponsiveLazyColumn)\s*\(""")
    private val VERTICAL_SCROLL_RE = Regex("""\.\s*verticalScroll\s*\(""")
    private val ADAPTIVE_DISABLED_RE = Regex("""\bcompactHeightScrollAdaptive\s*=\s*false\b""")
    private val SCROLLABLE_BODY_DISABLED_RE = Regex("""\bscrollableBody\s*=\s*false\b""")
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
        "ThemedDialog.kt",
        "ThemedDialogsAndMenus.kt",
        "StatePrimitives.kt",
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
     * Scans a single Kotlin UI source file for `ThemedToolPanel`, `ThemedBottomSheet`, or
     * `ThemedDialog` shells that wrap unguarded `LazyColumn`, `LazyVerticalGrid`,
     * `ResponsiveLazyColumn`, or nested `verticalScroll` calls directly or via `@Composable` helpers.
     */
    fun scanUiSource(fileName: String, source: String): List<String> = scanUiSources(mapOf(fileName to source))

    /**
     * Scans a map of relative Kotlin UI source paths to file contents, resolving transitive
     * `@Composable` helper calls across file boundaries (such as `PostDisconnectChatSheet`
     * calling `TranscriptList` in `ChatTranscriptList.kt`).
     */
    fun scanUiSources(sourcesByFile: Map<String, String>): List<String> {
        val maskedByFile = linkedMapOf<String, String>()
        val helpersByFile = linkedMapOf<String, Map<String, HelperBody>>()
        val globalHelpers = linkedMapOf<String, MutableList<IndexedHelper>>()

        for ((relPath, source) in sourcesByFile) {
            val baseName = relPath.substringAfterLast('/')
            if (baseName in EXCLUDED_INFRA_FILES) continue
            val masked = maskCommentsAndStrings(source)
            maskedByFile[relPath] = masked
            val fileHelpers = indexComposableFunctions(masked)
            helpersByFile[relPath] = fileHelpers
            for ((name, body) in fileHelpers) {
                globalHelpers.getOrPut(name) { mutableListOf() } += IndexedHelper(
                    fileName = relPath,
                    bodyStart = body.bodyStart,
                    body = body.body,
                    fullMaskedSource = masked,
                )
            }
        }

        val violations = mutableListOf<String>()

        for ((fileName, masked) in maskedByFile) {
            val sameFileHelpers = helpersByFile[fileName].orEmpty()
            for (shellMatch in SHELL_CALL_RE.findAll(masked)) {
                val shellName = shellMatch.groupValues[1]
                val openParenIdx = shellMatch.range.last
                val (args, bodyStart, body) = extractCallArgsAndTrailingLambda(masked, openParenIdx)
                if (body.isEmpty()) continue
                val isAdaptive = !ADAPTIVE_DISABLED_RE.containsMatchIn(args)
                val isScrollingDialog = shellName == "ThemedDialog" && !SCROLLABLE_BODY_DISABLED_RE.containsMatchIn(args)
                if (!isAdaptive && !isScrollingDialog) continue

                val shellLine = lineNumberAt(masked, shellMatch.range.first)
                val directBody = maskNestedModalShells(body)

                // 1. Direct lazy / nested verticalScroll children inside the shell body.
                scanBodyForViolations(
                    shellFileName = fileName,
                    targetFileName = fileName,
                    shellName = shellName,
                    shellLine = shellLine,
                    isScrollingDialog = isScrollingDialog,
                    body = directBody,
                    bodyStartOffset = bodyStart,
                    fullMaskedSource = masked,
                    viaHelper = null,
                    violations = violations,
                )

                // 2. Transitive same-file and cross-file @Composable helper calls (up to depth 3).
                val visitedHelpers = mutableSetOf<String>()
                var frontier = collectCalledUpperCamelNames(directBody)
                var depth = 0
                while (frontier.isNotEmpty() && depth < 3) {
                    val nextFrontier = mutableSetOf<String>()
                    for (callee in frontier) {
                        if (!visitedHelpers.add(callee)) continue
                        val resolvedHelpers = sameFileHelpers[callee]?.let { local ->
                            listOf(
                                IndexedHelper(
                                    fileName = fileName,
                                    bodyStart = local.bodyStart,
                                    body = local.body,
                                    fullMaskedSource = masked,
                                ),
                            )
                        } ?: globalHelpers[callee].orEmpty()
                        for (helper in resolvedHelpers) {
                            val helperBody = maskNestedModalShells(helper.body)
                            scanBodyForViolations(
                                shellFileName = fileName,
                                targetFileName = helper.fileName,
                                shellName = shellName,
                                shellLine = shellLine,
                                isScrollingDialog = isScrollingDialog,
                                body = helperBody,
                                bodyStartOffset = helper.bodyStart,
                                fullMaskedSource = helper.fullMaskedSource,
                                viaHelper = callee,
                                violations = violations,
                            )
                            nextFrontier += collectCalledUpperCamelNames(helperBody)
                        }
                    }
                    frontier = nextFrontier
                    depth++
                }
            }
        }

        return violations.distinct()
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }
        val sourcesByFile = linkedMapOf<String, String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(uiDir).path }
            .forEach { file ->
                val relName = file.relativeTo(uiDir).path
                sourcesByFile[relName] = file.readText()
            }

        return ScanReport(violations = scanUiSources(sourcesByFile))
    }

    private data class HelperBody(
        val bodyStart: Int,
        val body: String,
    )

    private data class IndexedHelper(
        val fileName: String,
        val bodyStart: Int,
        val body: String,
        val fullMaskedSource: String,
    )

    private fun scanBodyForViolations(
        shellFileName: String,
        targetFileName: String,
        shellName: String,
        shellLine: Int,
        isScrollingDialog: Boolean,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        val shellOrigin = if (shellFileName == targetFileName) {
            "line $shellLine"
        } else {
            "$shellFileName:$shellLine"
        }
        val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""

        for (lazyMatch in LAZY_CALL_RE.findAll(body)) {
            val lazyName = lazyMatch.groupValues[1]
            val (lazyArgs, _, _) = extractCallArgsAndTrailingLambda(body, lazyMatch.range.last)
            if (GUARDED_LAZY_ARGS_RE.containsMatchIn(lazyArgs)) continue
            if (isGuardedByUnifiedScrollBranch(body, lazyMatch.range.first)) continue

            val lazyLine = lineNumberAt(fullMaskedSource, bodyStartOffset + lazyMatch.range.first)
            violations += "$targetFileName:$lazyLine nests unguarded $lazyName inside $shellName " +
                "($shellOrigin)$helperSuffix without CompactChromeAdaptiveList, " +
                "CompactChromeAdaptiveGrid, Modifier.adaptiveSheetListHeight, or explicit heightIn/height bounds."
        }

        for (scrollMatch in VERTICAL_SCROLL_RE.findAll(body)) {
            if (!isScrollingDialog && isGuardedByUnifiedScrollBranch(body, scrollMatch.range.first)) continue
            if (!isScrollingDialog) continue

            val scrollLine = lineNumberAt(fullMaskedSource, bodyStartOffset + scrollMatch.range.first)
            violations += "$targetFileName:$scrollLine nests verticalScroll inside scrolling $shellName " +
                "($shellOrigin)$helperSuffix; remove the inner verticalScroll or set scrollableBody = false."
        }
    }

    /**
     * Replaces nested `ThemedDialog(...) { ... }` and `ThemedBottomSheet(...) { ... }` calls with
     * whitespace (preserving newlines and character offsets) because a nested modal opens in a
     * separate window rather than inside the outer shell's scroll container.
     */
    private fun maskNestedModalShells(body: String): String {
        val chars = body.toCharArray()
        val nestedModalRe = Regex("""\b(ThemedDialog|ThemedBottomSheet|ThemedModalDialog)\s*\(""")
        for (match in nestedModalRe.findAll(body)) {
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingDelimiter(body, openParenIdx, '(', ')')
            if (closeParenIdx < 0) continue
            var endIdx = closeParenIdx
            var j = closeParenIdx + 1
            while (j < body.length && body[j].isWhitespace()) {
                j++
            }
            if (j < body.length && body[j] == '{') {
                val closeBraceIdx = findMatchingDelimiter(body, j, '{', '}')
                if (closeBraceIdx > j) {
                    endIdx = closeBraceIdx
                }
            }
            for (k in match.range.first..endIdx) {
                if (chars[k] != '\n') chars[k] = ' '
            }
        }
        return String(chars)
    }

    /**
     * Returns `true` when [body] reads `LocalCompactChromeUnifiedScroll` before [lazyOffset] and
     * places the lazy/scroll container inside an `else` branch (e.g. `if (unifiedScroll) Column { ... } else LazyColumn { ... }`)
     * or negated branch (e.g. `if (!unifiedScroll) { ... }`).
     */
    private fun isGuardedByUnifiedScrollBranch(body: String, lazyOffset: Int): Boolean {
        val prefix = body.substring(0, lazyOffset)
        if (!UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(prefix)) return false
        val lastElse = prefix.lastIndexOf("else")
        if (lastElse >= 0) {
            val betweenElseAndLazy = prefix.substring(lastElse)
            if (betweenElseAndLazy.contains("{") || !betweenElseAndLazy.contains("}")) {
                return true
            }
        }
        val lastIf = prefix.lastIndexOf("if")
        if (lastIf >= 0) {
            val betweenIfAndLazy = prefix.substring(lastIf)
            if (betweenIfAndLazy.contains("!") || betweenIfAndLazy.contains("== false")) {
                return true
            }
        }
        return false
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
        .filter {
            it != "ThemedToolPanel" &&
                it != "ThemedBottomSheet" &&
                it != "ThemedDialog" &&
                it != "LazyColumn" &&
                it != "LazyVerticalGrid" &&
                it != "ResponsiveLazyColumn" &&
                it != "CompactChromeAdaptiveList" &&
                it != "CompactChromeAdaptiveGrid"
        }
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
