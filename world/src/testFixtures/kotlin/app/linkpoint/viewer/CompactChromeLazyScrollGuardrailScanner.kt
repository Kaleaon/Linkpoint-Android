package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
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
        """\b(?:adaptiveSheetListHeight|adaptiveDialogListHeight|adaptivePanelListHeight|adaptiveViewportMaxHeight|viewportBoundedHeightIn|heightIn)\s*\(|\.\s*height\s*\(""",
    )
    private val UNIFIED_SCROLL_ELSE_BRANCH_RE = Regex(
        """\bLocalCompactChromeUnifiedScroll\b""",
    )
    private val IF_KEYWORD_RE = Regex("""\bif\s*\(""")
    private val HAS_BOUNDED_HEIGHT_RE = Regex("""\bconstraints\.hasBoundedHeight\b""")
    private val DERIVED_NEGATED_SCROLL_FLAG_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*(?:![A-Za-z_]\w*(?:UnifiedScroll|unifiedScroll)|shouldUseOwn\w*Scroll\s*\()""",
    )
    private val DERIVED_BOUNDED_HEIGHT_FLAG_RE = Regex(
        """\bval\s+([A-Za-z_]\w*)\s*=\s*[^;\n]*constraints\.hasBoundedHeight""",
    )
    private val COMPOSABLE_FUN_RE = Regex(
        """(?:@Composable\s+)(?:(private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val CALL_NAME_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")
    private val SIMPLE_IDENTIFIER_RE = Regex("""^[A-Za-z_]\w*$""")
    private val CONFIRM_VALUE_CHANGE_RE = Regex("""\bconfirmValueChange\s*=""")
    private val REMEMBER_MODAL_SHEET_STATE_RE = Regex("""\brememberModalBottomSheetState\s*\(""")
    private val REMEMBER_GUARDED_SHEET_STATE_RE = Regex("""\brememberGuardedThemedBottomSheetState\s*\(""")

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
        if (fileName.substringAfterLast('/') in EXCLUDED_INFRA_FILES) return emptyList()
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
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val sourcesByRelativePath = LinkedHashMap<String, String>()
        for ((relName, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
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
            val shellLine = lineNumberAt(masked, shellMatch.range.first)
            if (shellName == "ThemedBottomSheet" && args.isNotEmpty()) {
                checkGuardedBottomSheetState(
                    fileName = fileName,
                    shellLine = shellLine,
                    shellOffset = shellMatch.range.first,
                    args = args,
                    masked = masked,
                    violations = violations,
                )
            }
            if (body.isEmpty()) continue
            val isAdaptive = !ADAPTIVE_DISABLED_RE.containsMatchIn(args)
            val isScrollingShell = (shellName == "ThemedDialog" || shellName == "ThemedBottomSheet") &&
                !SCROLLABLE_BODY_DISABLED_RE.containsMatchIn(args)
            if (!isAdaptive && !isScrollingShell) continue

            val inlineBody = maskModalWindowSubtrees(body)

            // 1. Direct lazy / nested verticalScroll children inside the shell body.
            scanBodyForViolations(
                shellFileName = fileName,
                shellName = shellName,
                shellLine = shellLine,
                targetFileName = fileName,
                isAdaptive = isAdaptive,
                isScrollingShell = isScrollingShell,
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
                            isScrollingShell = isScrollingShell,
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
        isScrollingShell: Boolean,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""

        if (isAdaptive || isScrollingShell) {
            for (lazyMatch in LAZY_CALL_RE.findAll(body)) {
                val lazyName = lazyMatch.groupValues[1]
                val (lazyArgs, _, _) = extractCallArgsAndTrailingLambda(body, lazyMatch.range.last)
                if (GUARDED_LAZY_ARGS_RE.containsMatchIn(lazyArgs)) continue
                if (!isScrollingShell && isGuardedByUnifiedScrollBranch(body, lazyMatch.range.first)) continue

                val lazyLine = lineNumberAt(fullMaskedSource, bodyStartOffset + lazyMatch.range.first)
                val locationPrefix = if (targetFileName == shellFileName) {
                    "$shellFileName:$lazyLine"
                } else {
                    "$shellFileName:$shellLine -> $targetFileName:$lazyLine"
                }
                val fixHint = if (isScrollingShell) {
                    "set scrollableBody = false or bound height with Modifier.adaptiveSheetListHeight / heightIn / height."
                } else {
                    "without CompactChromeAdaptiveList, CompactChromeAdaptiveGrid, Modifier.adaptiveSheetListHeight, or explicit heightIn/height bounds."
                }
                violations += if (isScrollingShell) {
                    "$locationPrefix nests unguarded $lazyName inside scrolling $shellName " +
                        "(line $shellLine)$helperSuffix; $fixHint"
                } else {
                    "$locationPrefix nests unguarded $lazyName inside $shellName " +
                        "(line $shellLine)$helperSuffix $fixHint"
                }
            }
        }

        for (scrollMatch in VERTICAL_SCROLL_RE.findAll(body)) {
            if (isScrollingShell) {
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
            if (isBoundedModifierChain(body, scrollMatch.range.first)) continue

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
     * [scrollOffset] already bounds the container's height (e.g., `heightIn(...)`,
     * `viewportBoundedHeightIn(...)`, or `.height(...)`), preventing infinite max-height crashes
     * inside an ancestor unified vertical scroll.
     */
    private fun isBoundedModifierChain(body: String, scrollOffset: Int): Boolean {
        var i = scrollOffset - 1
        var parenDepth = 0
        var braceDepth = 0
        while (i >= 0) {
            when (body[i]) {
                ')' -> parenDepth++
                '(' -> if (parenDepth > 0) parenDepth-- else break
                '}' -> braceDepth++
                '{' -> if (braceDepth > 0) braceDepth-- else break
                '=', ',', ';' -> if (parenDepth == 0 && braceDepth == 0) break
            }
            i--
        }
        val chainPrefix = body.substring((i + 1).coerceAtLeast(0), scrollOffset)
        return GUARDED_LAZY_ARGS_RE.containsMatchIn(chainPrefix)
    }

    /**
     * Returns `true` when [body] reads `LocalCompactChromeUnifiedScroll` (or checks
     * `constraints.hasBoundedHeight` in a `BoxWithConstraints`) before [lazyOffset] and
     * [lazyOffset] is lexically inside an active `else` branch whose matching `if` condition
     * positively tests `LocalCompactChromeUnifiedScroll` / a derived unified-scroll flag
     * (e.g. `if (unifiedScroll) { ... } else { ... }`) or a negated/bounded `if` branch whose
     * condition explicitly tests `!unifiedScroll`, `unifiedScroll == false`, a derived negated
     * unified-scroll flag, or `constraints.hasBoundedHeight`, using brace-depth scope tracking so
     * unrelated or closed `if`/`else` blocks never suppress unguarded scroll containers.
     */
    private fun isGuardedByUnifiedScrollBranch(body: String, lazyOffset: Int): Boolean {
        val prefix = body.substring(0, lazyOffset)
        val hasUnifiedRef = UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(prefix)
        val hasBoundedHeightRef = HAS_BOUNDED_HEIGHT_RE.containsMatchIn(prefix)
        if (!hasUnifiedRef && !hasBoundedHeightRef) return false

        val positiveUnifiedFlags = if (hasUnifiedRef) collectPositiveUnifiedScrollFlags(prefix) else emptySet()
        val derivedNegatedFlags = if (hasUnifiedRef) {
            collectDerivedNegatedUnifiedScrollFlags(prefix, positiveUnifiedFlags)
        } else {
            emptySet()
        }
        val derivedBoundedHeightFlags = if (hasBoundedHeightRef) {
            DERIVED_BOUNDED_HEIGHT_FLAG_RE.findAll(prefix).map { it.groupValues[1] }.toSet()
        } else {
            emptySet()
        }

        for (ifMatch in IF_KEYWORD_RE.findAll(prefix)) {
            val openParenIdx = ifMatch.range.last
            val closeParenIdx = findMatchingDelimiter(body, openParenIdx, '(', ')')
            if (closeParenIdx < 0 || closeParenIdx >= lazyOffset) continue
            val condition = body.substring(openParenIdx + 1, closeParenIdx)

            val isNegatedUnifiedCondition = hasUnifiedRef &&
                isNegatedUnifiedScrollCondition(condition, positiveUnifiedFlags, derivedNegatedFlags)
            val isGuardedByBoundedHeight = hasBoundedHeightRef && (
                HAS_BOUNDED_HEIGHT_RE.containsMatchIn(condition) ||
                    derivedBoundedHeightFlags.any { flag ->
                        Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(condition)
                    }
                )
            if ((isNegatedUnifiedCondition || isGuardedByBoundedHeight) &&
                isOffsetInsideBranchScope(body, closeParenIdx + 1, lazyOffset, stopAtElse = true)
            ) {
                return true
            }

            if (hasUnifiedRef && isPositiveUnifiedScrollCondition(condition, positiveUnifiedFlags)) {
                val elseBodyStart = findMatchingElseBodyStart(body, closeParenIdx + 1)
                if (elseBodyStart in 0..lazyOffset &&
                    isOffsetInsideBranchScope(body, elseBodyStart, lazyOffset, stopAtElse = false)
                ) {
                    return true
                }
            }
        }

        return false
    }

    private fun collectPositiveUnifiedScrollFlags(prefix: String): Set<String> {
        val flags = linkedSetOf<String>()
        val valDeclRe = Regex("""\bval\s+([A-Za-z_]\w*)\s*=\s*([^\n;]+)""")
        val declarations = valDeclRe.findAll(prefix).map { it.groupValues[1] to it.groupValues[2].trim() }.toList()
        for ((name, rhs) in declarations) {
            if (UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(rhs) &&
                !isNegatedReference(rhs, "LocalCompactChromeUnifiedScroll")
            ) {
                flags += name
            }
        }
        // Propagate one hop for derived positive flags such as `val useUnified = hostUnifiedScroll || ...`.
        var changed = true
        while (changed) {
            changed = false
            for ((name, rhs) in declarations) {
                if (name in flags) continue
                if (flags.any { flag ->
                        Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(rhs) &&
                            !isNegatedReference(rhs, flag)
                    }
                ) {
                    flags += name
                    changed = true
                }
            }
        }
        return flags
    }

    private fun collectDerivedNegatedUnifiedScrollFlags(
        prefix: String,
        positiveUnifiedFlags: Set<String>,
    ): Set<String> {
        val flags = mutableSetOf<String>()
        for (match in DERIVED_NEGATED_SCROLL_FLAG_RE.findAll(prefix)) {
            flags += match.groupValues[1]
        }
        val valDeclRe = Regex("""\bval\s+([A-Za-z_]\w*)\s*=\s*([^\n;]+)""")
        for (match in valDeclRe.findAll(prefix)) {
            val name = match.groupValues[1]
            val rhs = match.groupValues[2].trim()
            val negatesLocal = UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(rhs) &&
                isNegatedReference(rhs, "LocalCompactChromeUnifiedScroll")
            val negatesFlag = positiveUnifiedFlags.any { flag ->
                Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(rhs) &&
                    isNegatedReference(rhs, flag)
            }
            if (negatesLocal || negatesFlag) {
                flags += name
            }
        }
        return flags
    }

    private fun isPositiveUnifiedScrollCondition(
        condition: String,
        positiveUnifiedFlags: Set<String>,
    ): Boolean {
        if (UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(condition) &&
            !isNegatedReference(condition, "LocalCompactChromeUnifiedScroll")
        ) {
            return true
        }
        return positiveUnifiedFlags.any { flag ->
            Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(condition) &&
                !isNegatedReference(condition, flag)
        }
    }

    private fun isNegatedUnifiedScrollCondition(
        condition: String,
        positiveUnifiedFlags: Set<String>,
        derivedNegatedFlags: Set<String>,
    ): Boolean {
        if (UNIFIED_SCROLL_ELSE_BRANCH_RE.containsMatchIn(condition) &&
            isNegatedReference(condition, "LocalCompactChromeUnifiedScroll")
        ) {
            return true
        }
        if (positiveUnifiedFlags.any { flag ->
                Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(condition) &&
                    isNegatedReference(condition, flag)
            }
        ) {
            return true
        }
        return derivedNegatedFlags.any { flag ->
            Regex("""\b${Regex.escape(flag)}\b""").containsMatchIn(condition) &&
                !isNegatedReference(condition, flag)
        }
    }

    private fun isNegatedReference(expression: String, symbol: String): Boolean {
        val escaped = Regex.escape(symbol)
        val prefixNegation = Regex("""!\s*(?:[A-Za-z_]\w*\.)*$escaped(?:\.[A-Za-z_]\w*)*\b""")
        val equalsFalse = Regex("""\b$escaped(?:\.[A-Za-z_]\w*)*\s*==\s*false\b""")
        val falseEquals = Regex("""\bfalse\s*==\s*(?:[A-Za-z_]\w*\.)*$escaped(?:\.[A-Za-z_]\w*)*\b""")
        return prefixNegation.containsMatchIn(expression) ||
            equalsFalse.containsMatchIn(expression) ||
            falseEquals.containsMatchIn(expression)
    }

    private fun findMatchingElseBodyStart(body: String, thenBranchStart: Int): Int {
        var j = thenBranchStart
        while (j < body.length && body[j].isWhitespace()) {
            j++
        }
        if (j >= body.length) return -1

        val afterThen = if (body[j] == '{') {
            val closeBraceIdx = findMatchingDelimiter(body, j, '{', '}')
            if (closeBraceIdx < 0) return -1
            closeBraceIdx + 1
        } else {
            var i = j
            var braceDepth = 0
            var parenDepth = 0
            while (i < body.length) {
                when (body[i]) {
                    '{' -> braceDepth++

                    '}' -> {
                        if (braceDepth == 0) return -1
                        braceDepth--
                    }

                    '(' -> parenDepth++

                    ')' -> {
                        if (parenDepth == 0) return -1
                        parenDepth--
                    }
                }
                if (braceDepth == 0 && parenDepth == 0 && isKeywordAt(body, i, "else")) {
                    return i + 4
                }
                i++
            }
            return -1
        }

        var k = afterThen
        while (k < body.length && body[k].isWhitespace()) {
            k++
        }
        return if (isKeywordAt(body, k, "else")) k + 4 else -1
    }

    private fun isKeywordAt(text: String, index: Int, keyword: String): Boolean {
        if (index < 0 || index + keyword.length > text.length) return false
        if (!text.startsWith(keyword, index)) return false
        val prevOk = index == 0 || (!text[index - 1].isLetterOrDigit() && text[index - 1] != '_')
        val nextIdx = index + keyword.length
        val nextOk = nextIdx >= text.length || (!text[nextIdx].isLetterOrDigit() && text[nextIdx] != '_')
        return prevOk && nextOk
    }

    private fun isOffsetInsideBranchScope(
        body: String,
        branchStartOffset: Int,
        targetOffset: Int,
        stopAtElse: Boolean,
    ): Boolean {
        var j = branchStartOffset
        while (j < body.length && body[j].isWhitespace()) {
            j++
        }
        if (j >= body.length || j > targetOffset) return false

        if (body[j] == '{') {
            val closeBraceIdx = findMatchingDelimiter(body, j, '{', '}')
            return closeBraceIdx > j && targetOffset in (j + 1) until closeBraceIdx
        }

        // Single-expression unbraced branch (e.g. `else LazyColumn(...)` or `if (!unified) Modifier.verticalScroll(...)`).
        var braceDepth = 0
        var parenDepth = 0
        var i = j
        while (i < targetOffset) {
            val ch = body[i]
            when (ch) {
                '{' -> braceDepth++

                '}' -> {
                    braceDepth--
                    if (braceDepth < 0) return false
                }

                '(' -> parenDepth++

                ')' -> {
                    parenDepth--
                    if (parenDepth < 0) return false
                }

                '\n' -> {
                    if (braceDepth == 0 && parenDepth == 0) {
                        var k = i + 1
                        while (k < targetOffset && (body[k] == ' ' || body[k] == '\t' || body[k] == '\r')) {
                            k++
                        }
                        if (k < targetOffset && body[k] != '.' && body[k] != '?' && body[k] != '\n') {
                            return false
                        }
                    }
                }
            }
            if (stopAtElse && braceDepth == 0 && parenDepth == 0 && body.startsWith("else", i)) {
                val prevOk = i == 0 || (!body[i - 1].isLetterOrDigit() && body[i - 1] != '_')
                val nextIdx = i + 4
                val nextOk = nextIdx >= body.length || (!body[nextIdx].isLetterOrDigit() && body[nextIdx] != '_')
                if (prevOk && nextOk) return false
            }
            i++
        }
        return true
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

    /**
     * Verifies that a [ThemedBottomSheet] call specifying a non-trivial `canDismiss` argument does
     * not also pass an explicit `sheetState` created via `rememberModalBottomSheetState(...)`
     * without `confirmValueChange`, which would bypass the shell's swipe-down dismissal veto.
     */
    private fun checkGuardedBottomSheetState(
        fileName: String,
        shellLine: Int,
        shellOffset: Int,
        args: String,
        masked: String,
        violations: MutableList<String>,
    ) {
        val topLevelArgs = extractTopLevelNamedArgs(args)
        val canDismissExpr = topLevelArgs["canDismiss"]?.trim() ?: return
        if (canDismissExpr == "true") return
        val sheetStateExpr = topLevelArgs["sheetState"]?.trim() ?: return
        if (sheetStateExpr == "null") return
        if (REMEMBER_GUARDED_SHEET_STATE_RE.containsMatchIn(sheetStateExpr)) return

        val inlineModalMatch = REMEMBER_MODAL_SHEET_STATE_RE.find(sheetStateExpr)
        if (inlineModalMatch != null) {
            val (modalArgs, _, _) = extractCallArgsAndTrailingLambda(sheetStateExpr, inlineModalMatch.range.last)
            if (!CONFIRM_VALUE_CHANGE_RE.containsMatchIn(modalArgs)) {
                violations += "$fileName:$shellLine passes unguarded inline rememberModalBottomSheetState " +
                    "to ThemedBottomSheet alongside canDismiss = $canDismissExpr; omit sheetState, " +
                    "use rememberGuardedThemedBottomSheetState, or supply confirmValueChange."
            }
            return
        }

        if (!SIMPLE_IDENTIFIER_RE.matches(sheetStateExpr)) return
        val varDeclRegex = Regex("""\b(?:val|var)\s+${Regex.escape(sheetStateExpr)}\b(?:\s*:\s*[^=]+)?\s*=""")
        val prefix = masked.substring(0, shellOffset)
        val lastDecl = varDeclRegex.findAll(prefix).lastOrNull() ?: return
        val afterEquals = prefix.substring(lastDecl.range.last + 1).trimStart()
        if (REMEMBER_GUARDED_SHEET_STATE_RE.find(afterEquals)?.range?.first == 0) return
        val rememberMatch = REMEMBER_MODAL_SHEET_STATE_RE.find(afterEquals) ?: return
        if (rememberMatch.range.first != 0) return
        val (modalArgs, _, _) = extractCallArgsAndTrailingLambda(afterEquals, rememberMatch.range.last)
        if (!CONFIRM_VALUE_CHANGE_RE.containsMatchIn(modalArgs)) {
            violations += "$fileName:$shellLine passes unguarded sheetState '$sheetStateExpr' " +
                "(created without confirmValueChange) to ThemedBottomSheet alongside " +
                "canDismiss = $canDismissExpr; omit sheetState, use " +
                "rememberGuardedThemedBottomSheetState, or supply confirmValueChange."
        }
    }

    /**
     * Parses top-level `name = value` pairs from a parenthesized call argument string `( ... )`.
     */
    private fun extractTopLevelNamedArgs(args: String): Map<String, String> {
        if (args.length < 2 || args.first() != '(' || args.last() != ')') return emptyMap()
        val inner = args.substring(1, args.length - 1)
        val parts = mutableListOf<String>()
        var start = 0
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (i in inner.indices) {
            when (inner[i]) {
                '(' -> parenDepth++

                ')' -> if (parenDepth > 0) parenDepth--

                '{' -> braceDepth++

                '}' -> if (braceDepth > 0) braceDepth--

                '[' -> bracketDepth++

                ']' -> if (bracketDepth > 0) bracketDepth--

                ',' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    parts += inner.substring(start, i)
                    start = i + 1
                }
            }
        }
        if (start < inner.length) {
            parts += inner.substring(start)
        }
        val result = LinkedHashMap<String, String>()
        for (part in parts) {
            val eqIdx = findTopLevelEquals(part)
            if (eqIdx > 0) {
                val name = part.substring(0, eqIdx).trim()
                if (SIMPLE_IDENTIFIER_RE.matches(name)) {
                    result[name] = part.substring(eqIdx + 1).trim()
                }
            }
        }
        return result
    }

    private fun findTopLevelEquals(segment: String): Int {
        var parenDepth = 0
        var braceDepth = 0
        var bracketDepth = 0
        for (i in segment.indices) {
            when (segment[i]) {
                '(' -> parenDepth++

                ')' -> if (parenDepth > 0) parenDepth--

                '{' -> braceDepth++

                '}' -> if (braceDepth > 0) braceDepth--

                '[' -> bracketDepth++

                ']' -> if (bracketDepth > 0) bracketDepth--

                '=' -> if (parenDepth == 0 && braceDepth == 0 && bracketDepth == 0) {
                    val prev = segment.getOrNull(i - 1)
                    val next = segment.getOrNull(i + 1)
                    if (prev != '=' && prev != '!' && prev != '<' && prev != '>' && next != '=') {
                        return i
                    }
                }
            }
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
