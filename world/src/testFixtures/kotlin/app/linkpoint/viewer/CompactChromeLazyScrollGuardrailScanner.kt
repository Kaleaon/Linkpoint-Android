package app.linkpoint.viewer

import java.io.File

/**
 * Fast JVM static CI guardrail scanner enforcing that adaptive chrome shells ([ThemedToolPanel],
 * [ThemedBottomSheet], and [ThemedDialog] with `compactHeightScrollAdaptive = true`, the default)
 * never wrap an unguarded `LazyColumn`, `LazyVerticalGrid`, `ResponsiveLazyColumn`, or
 * `verticalScroll` that would crash with `IllegalStateException` when
 * `LocalCompactChromeUnifiedScroll` switches the enclosing shell to `Modifier.verticalScroll`.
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
    private val MODAL_WINDOW_CALL_RE = Regex(
        """\b(ThemedModalDialog|ThemedDialog|ThemedAlertDialog|Dialog|ModalBottomSheet|ThemedBottomSheet)\s*\(""",
    )
    private val LAZY_CALL_RE = Regex("""\b(LazyColumn|LazyVerticalGrid|ResponsiveLazyColumn)\s*\(""")
    private val VERTICAL_SCROLL_RE = Regex("""\.\s*verticalScroll\s*\(""")
    private val ADAPTIVE_DISABLED_RE = Regex("""\bcompactHeightScrollAdaptive\s*=\s*false\b""")
    private val SCROLLABLE_BODY_DISABLED_RE = Regex("""\bscrollableBody\s*=\s*false\b""")
    private val GUARDED_LAZY_ARGS_RE = Regex(
        """\b(?:adaptiveSheetListHeight|adaptiveDialogListHeight|viewportBoundedHeightIn|heightIn)\s*\(|\.\s*height\s*\(""",
    )
    private val UNIFIED_SCROLL_ELSE_BRANCH_RE = Regex(
        """\bLocalCompactChromeUnifiedScroll\b""",
    )
    private val COMPOSABLE_FUN_RE = Regex(
        """(?:@Composable\s+)(?:(private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val CALL_NAME_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")

    private val EXCLUDED_INFRA_FILES = setOf(
        "CompactChromeScrollContract.kt",
        "StatePrimitives.kt",
        "ThemedToolChrome.kt",
        "ThemedBottomSheet.kt",
        "ThemedDialog.kt",
        "ThemedDialogsAndMenus.kt",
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
     * `ResponsiveLazyColumn`, or nested `verticalScroll` calls directly or via same-file
     * `@Composable` helpers.
     */
    fun scanUiSource(fileName: String, source: String): List<String> {
        if (fileName in EXCLUDED_INFRA_FILES) return emptyList()
        val masked = maskCommentsAndStrings(source)
        val helperBodies = indexComposableFunctions(fileName, masked)
        return scanMaskedSource(
            fileName = fileName,
            masked = masked,
            localHelpers = helperBodies,
            crossFileHelpers = emptyMap(),
        )
    }

    /**
     * Scans a set of Kotlin UI source files keyed by relative path, resolving `@Composable` helper
     * call chains across files up to depth 3.
     */
    fun scanUiSources(sourcesByRelativePath: Map<String, String>): List<String> {
        val maskedByPath = LinkedHashMap<String, String>(sourcesByRelativePath.size)
        val localHelpersByPath = LinkedHashMap<String, Map<String, HelperBody>>(sourcesByRelativePath.size)
        val crossFileHelpers = mutableMapOf<String, MutableList<HelperBody>>()

        for ((relPath, source) in sourcesByRelativePath.entries.sortedBy { it.key }) {
            val baseName = relPath.substringAfterLast('/')
            if (baseName in EXCLUDED_INFRA_FILES) continue
            val masked = maskCommentsAndStrings(source)
            maskedByPath[relPath] = masked
            val localHelpers = indexComposableFunctions(relPath, masked)
            localHelpersByPath[relPath] = localHelpers
            for ((name, helper) in localHelpers) {
                if (!helper.isPrivate) {
                    crossFileHelpers.getOrPut(name) { mutableListOf() }.add(helper)
                }
            }
        }

        val violations = mutableListOf<String>()
        for ((relPath, masked) in maskedByPath) {
            violations += scanMaskedSource(
                fileName = relPath,
                masked = masked,
                localHelpers = localHelpersByPath[relPath].orEmpty(),
                crossFileHelpers = crossFileHelpers,
            )
        }
        return violations
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }

        val sourcesByRelativePath = LinkedHashMap<String, String>()
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(uiDir).invariantSeparatorsPath }
            .forEach { file ->
                val relName = file.relativeTo(uiDir).invariantSeparatorsPath
                sourcesByRelativePath[relName] = file.readText()
            }

        return ScanReport(violations = scanUiSources(sourcesByRelativePath))
    }

    private fun scanMaskedSource(
        fileName: String,
        masked: String,
        localHelpers: Map<String, HelperBody>,
        crossFileHelpers: Map<String, List<HelperBody>>,
    ): List<String> {
        val violations = mutableListOf<String>()

        for (shellMatch in SHELL_CALL_RE.findAll(masked)) {
            val shellName = shellMatch.groupValues[1]
            val openParenIdx = shellMatch.range.last
            val (args, bodyStart, body) = extractCallArgsAndTrailingLambda(masked, openParenIdx)
            if (body.isEmpty()) continue
            val isAdaptive = !ADAPTIVE_DISABLED_RE.containsMatchIn(args)
            val isScrollingDialog = shellName == "ThemedDialog" && !SCROLLABLE_BODY_DISABLED_RE.containsMatchIn(args)
            if (!isAdaptive && !isScrollingDialog) continue

            val shellLine = lineNumberAt(masked, shellMatch.range.first)
            val inlineBody = maskModalWindowSubtrees(body)

            // 1. Direct lazy / nested verticalScroll children inside the shell body.
            scanBodyForViolations(
                shellFileName = fileName,
                shellName = shellName,
                shellLine = shellLine,
                targetFileName = fileName,
                isAdaptive = isAdaptive,
                isScrollingDialog = isScrollingDialog,
                body = inlineBody,
                bodyStartOffset = bodyStart,
                fullMaskedSource = masked,
                viaHelper = null,
                violations = violations,
            )

            // 2. Transitive same-file and cross-file @Composable helper calls (up to depth 3).
            val visitedHelpers = mutableSetOf<String>()
            var frontier = collectCalledUpperCamelNames(inlineBody)
            var depth = 0
            while (frontier.isNotEmpty() && depth < 3) {
                val nextFrontier = mutableSetOf<String>()
                for (callee in frontier) {
                    val candidates = buildList {
                        localHelpers[callee]?.let { add(it) }
                        crossFileHelpers[callee]?.forEach { candidate ->
                            if (candidate.fileName != fileName) {
                                add(candidate)
                            }
                        }
                    }
                    for (helper in candidates) {
                        val visitKey = "${helper.fileName}#$callee"
                        if (!visitedHelpers.add(visitKey)) continue
                        val viaLabel = if (helper.fileName == fileName) callee else "${helper.fileName}#$callee"
                        val inlineHelperBody = maskModalWindowSubtrees(helper.body)
                        scanBodyForViolations(
                            shellFileName = fileName,
                            shellName = shellName,
                            shellLine = shellLine,
                            targetFileName = helper.fileName,
                            isAdaptive = isAdaptive,
                            isScrollingDialog = isScrollingDialog,
                            body = inlineHelperBody,
                            bodyStartOffset = helper.bodyStart,
                            fullMaskedSource = helper.maskedSource,
                            viaHelper = viaLabel,
                            violations = violations,
                        )
                        nextFrontier += collectCalledUpperCamelNames(inlineHelperBody)
                    }
                }
                frontier = nextFrontier
                depth++
            }
        }

        return violations.distinct()
    }
    private data class HelperBody(
        val fileName: String,
        val bodyStart: Int,
        val body: String,
        val maskedSource: String,
        val isPrivate: Boolean,
    )

    private fun scanBodyForViolations(
        shellFileName: String,
        shellName: String,
        shellLine: Int,
        targetFileName: String,
        isAdaptive: Boolean,
        isScrollingDialog: Boolean,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""

        if (isAdaptive) {
            for (lazyMatch in LAZY_CALL_RE.findAll(body)) {
                val lazyName = lazyMatch.groupValues[1]
                val (lazyArgs, _, _) = extractCallArgsAndTrailingLambda(body, lazyMatch.range.last)
                if (GUARDED_LAZY_ARGS_RE.containsMatchIn(lazyArgs)) continue
                if (isGuardedByUnifiedScrollBranch(body, lazyMatch.range.first)) continue

                val lazyLine = lineNumberAt(fullMaskedSource, bodyStartOffset + lazyMatch.range.first)
                val locationPrefix = if (targetFileName == shellFileName) {
                    "$shellFileName:$lazyLine"
                } else {
                    "$shellFileName:$shellLine -> $targetFileName:$lazyLine"
                }
                violations += "$locationPrefix nests unguarded $lazyName inside $shellName " +
                    "(line $shellLine)$helperSuffix without CompactChromeAdaptiveList, " +
                    "CompactChromeAdaptiveGrid, Modifier.adaptiveSheetListHeight, or explicit heightIn/height bounds."
            }
        }

        for (scrollMatch in VERTICAL_SCROLL_RE.findAll(body)) {
            if (isScrollingDialog) {
                val scrollLine = lineNumberAt(fullMaskedSource, bodyStartOffset + scrollMatch.range.first)
                val locationPrefix = if (targetFileName == shellFileName) {
                    "$shellFileName:$scrollLine"
                } else {
                    "$shellFileName:$shellLine -> $targetFileName:$scrollLine"
                }
                violations += "$locationPrefix nests verticalScroll inside scrolling $shellName " +
                    "(line $shellLine)$helperSuffix; remove the inner verticalScroll or set scrollableBody = false."
                continue
            }

            if (!isAdaptive) continue
            if (isGuardedByUnifiedScrollBranch(body, scrollMatch.range.first)) continue
            if (isBoundedVerticalScrollModifier(body, scrollMatch.range.first)) continue

            val scrollLine = lineNumberAt(fullMaskedSource, bodyStartOffset + scrollMatch.range.first)
            val locationPrefix = if (targetFileName == shellFileName) {
                "$shellFileName:$scrollLine"
            } else {
                "$shellFileName:$shellLine -> $targetFileName:$scrollLine"
            }
            violations += "$locationPrefix nests unguarded verticalScroll inside adaptive $shellName " +
                "(line $shellLine)$helperSuffix; use Modifier.compactChromeAdaptiveVerticalScroll, " +
                "guard with LocalCompactChromeUnifiedScroll, or bound height with heightIn/height."
        }
    }

    /**
     * Returns `true` when the modifier chain immediately preceding `.verticalScroll(` at
     * [scrollOffset] bounds the vertical height (for example `heightIn(max = ...)`,
     * `viewportBoundedHeightIn(...)`, or `.height(...)`), preventing infinite max-height crashes
     * inside an ancestor unified vertical scroll.
     */
    private fun isBoundedVerticalScrollModifier(body: String, scrollOffset: Int): Boolean {
        val windowStart = (scrollOffset - 260).coerceAtLeast(0)
        val preceding = body.substring(windowStart, scrollOffset)
        val modifierStart = maxOf(
            preceding.lastIndexOf("Modifier"),
            preceding.lastIndexOf("modifier ="),
            preceding.lastIndexOf("modifier="),
        )
        val chain = if (modifierStart >= 0) preceding.substring(modifierStart) else preceding
        return GUARDED_LAZY_ARGS_RE.containsMatchIn(chain)
    }

    private val IF_KEYWORD_RE = Regex("""\bif\b""")
    private val ELSE_KEYWORD_RE = Regex("""\belse\b""")
    private val HAS_BOUNDED_HEIGHT_RE = Regex("""\bconstraints\.hasBoundedHeight\b""")

    /**
     * Returns `true` when [body] reads `LocalCompactChromeUnifiedScroll` (or checks
     * `constraints.hasBoundedHeight` in a `BoxWithConstraints`) before [lazyOffset] and
     * places the lazy/scroll container inside an `else` branch (e.g. `if (unifiedScroll) Column { ... } else LazyColumn { ... }`)
     * or negated/bounded branch (e.g. `if (!unifiedScroll) { ... }`, a local boolean derived from
     * `!hostUnifiedScroll`, or a local boolean guarded by `constraints.hasBoundedHeight`).
     */
    private fun isGuardedByUnifiedScrollBranch(body: String, lazyOffset: Int): Boolean {
        val prefix = body.substring(0, lazyOffset)
        val hasUnifiedRef = UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(prefix)
        val hasBoundedHeightRef = HAS_BOUNDED_HEIGHT_RE.containsMatchIn(prefix)
        if (!hasUnifiedRef && !hasBoundedHeightRef) return false

        val lastElse = ELSE_KEYWORD_RE.findAll(prefix).lastOrNull()?.range?.first ?: -1
        if (hasUnifiedRef && lastElse >= 0) {
            val betweenElseAndLazy = prefix.substring(lastElse)
            if (betweenElseAndLazy.contains("{") || !betweenElseAndLazy.contains("}")) {
                return true
            }
        }
        val lastIf = IF_KEYWORD_RE.findAll(prefix).lastOrNull()?.range?.first ?: -1
        if (lastIf >= 0) {
            val betweenIfAndLazy = prefix.substring(lastIf)
            if (hasUnifiedRef && (betweenIfAndLazy.contains("!") || betweenIfAndLazy.contains("== false"))) {
                return true
            }
            val openParen = betweenIfAndLazy.indexOf('(')
            val closeParen = if (openParen >= 0) findMatchingDelimiter(betweenIfAndLazy, openParen, '(', ')') else -1
            if (openParen >= 0 && closeParen > openParen) {
                val condition = betweenIfAndLazy.substring(openParen + 1, closeParen).trim()
                val condVar = Regex("""^[A-Za-z_]\w*$""").find(condition)?.value
                if (condVar != null) {
                    if (hasUnifiedRef && Regex("""\bval\s+$condVar\s*=\s*[^;\n]*!""").containsMatchIn(prefix)) {
                        return true
                    }
                    if (hasBoundedHeightRef && Regex("""\bval\s+$condVar\s*=\s*[^;\n]*constraints\.hasBoundedHeight""").containsMatchIn(prefix)) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun indexComposableFunctions(fileName: String, masked: String): Map<String, HelperBody> {
        val result = mutableMapOf<String, HelperBody>()
        for (match in COMPOSABLE_FUN_RE.findAll(masked)) {
            val visibility = match.groupValues[1]
            val name = match.groupValues[2]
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
                        fileName = fileName,
                        bodyStart = i,
                        body = masked.substring(i, closeBraceIdx + 1),
                        maskedSource = masked,
                        isPrivate = visibility == "private",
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

    /**
     * Masks arguments and trailing lambda bodies of modal window calls (e.g. `ThemedModalDialog`,
     * `ThemedDialog`, `ThemedBottomSheet`) with spaces while preserving newlines, since modal
     * windows mount in a separate window root and do not inherit an enclosing shell's vertical
     * scroll constraints.
     */
    private fun maskModalWindowSubtrees(body: String): String {
        val matches = MODAL_WINDOW_CALL_RE.findAll(body).toList()
        if (matches.isEmpty()) return body
        val chars = body.toCharArray()
        for (match in matches) {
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

    private fun lineNumberAt(code: String, offset: Int): Int {
        var line = 1
        val limit = offset.coerceAtMost(code.length)
        for (i in 0 until limit) {
            if (code[i] == '\n') line++
        }
        return line
    }
}
