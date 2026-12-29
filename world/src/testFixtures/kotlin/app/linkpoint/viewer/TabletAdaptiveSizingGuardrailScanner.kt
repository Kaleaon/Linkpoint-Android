package app.linkpoint.viewer

import java.io.File

/**
 * Fast JVM static CI guardrail scanner enforcing tablet adaptive sizing contracts:
 * 1. Adaptive sheets (`ThemedBottomSheet`) must not apply fractional `fillMaxHeight(...)` caps
 *    (use `Modifier.adaptiveSheetFillHeight(bottomSheetFraction = ...)` instead) unless opted out
 *    with `// guardrail-allow-fixed-sheet-height: <reason>`.
 * 2. Scrollable list containers (`LazyColumn`, `LazyVerticalGrid`, `ResponsiveLazyColumn`,
 *    `CompactChromeAdaptiveList`, `CompactChromeAdaptiveGrid`) inside `ThemedBottomSheet` or
 *    `ThemedDialog(scrollableBody = false)` must not hardcode raw `heightIn(max = <N>.dp)` caps
 *    (use `Modifier.adaptiveSheetListHeight(...)` or `Modifier.adaptiveDialogListHeight(...)`
 *    instead) unless opted out with `// guardrail-allow-fixed-sheet-height: <reason>` or
 *    `// guardrail-allow-fixed-dialog-height: <reason>`.
 * 3. Grid screens (`LazyVerticalGrid` / `CompactChromeAdaptiveGrid` / `AdaptiveTileGrid` /
 *    `ResponsiveLazyTileGrid`) must not clamp container width (`ResponsiveScreenContainer` /
 *    `ResponsiveLazyColumn` / `effectiveResponsiveMaxWidth`) to hardcoded `maxWidth <= 840.dp`
 *    without `PanelContentWidthPolicy.WIDE_GRID` or `PanelContentWidthPolicy.FULL_WORKSPACE`
 *    unless opted out with `// guardrail-allow-grid-width-clamp: <reason>`.
 * 4. Lazy tile grids (`LazyVerticalGrid`) must not use raw `GridCells.Adaptive(...)` (use
 *    `ResponsiveLazyTileGrid` so large font scales collapse to 1 column and tablets cap at 4
 *    columns) unless opted out with `// guardrail-allow-unbounded-adaptive-grid: <reason>`.
 *
 * Placed in `world/src/testFixtures` alongside [CompactChromeLazyScrollGuardrailScanner] so
 * guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object TabletAdaptiveSizingGuardrailScanner {

    const val ALLOW_SHEET_HEIGHT_COMMENT = "guardrail-allow-fixed-sheet-height:"
    const val ALLOW_DIALOG_HEIGHT_COMMENT = "guardrail-allow-fixed-dialog-height:"
    const val ALLOW_GRID_WIDTH_COMMENT = "guardrail-allow-grid-width-clamp:"
    const val ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT = "guardrail-allow-unbounded-adaptive-grid:"

    data class ScanReport(
        val violations: List<String>,
    ) {
        val isClean: Boolean
            get() = violations.isEmpty()

        fun formatFailures(): String = buildString {
            appendLine("Tablet adaptive sizing guardrail violations (${violations.size}):")
            for (violation in violations) {
                appendLine("  - $violation")
            }
        }
    }

    private val SHELL_CALL_RE = Regex("""\b(ThemedBottomSheet|ThemedDialog)\s*\(""")
    private val MODAL_WINDOW_CALL_RE = Regex(
        """\b(ThemedModalDialog|ThemedDialog|ThemedAlertDialog|Dialog|ModalBottomSheet|ThemedBottomSheet)\s*\(""",
    )
    private val SCROLLABLE_BODY_DISABLED_RE = Regex("""\bscrollableBody\s*=\s*false\b""")
    private val FRACTIONAL_FILL_MAX_HEIGHT_RE = Regex("""\.\s*fillMaxHeight\s*\(\s*([^)\s][^)]*)\)""")
    private val LIST_CALL_RE = Regex(
        """\b(LazyColumn|LazyVerticalGrid|ResponsiveLazyColumn|ResponsiveLazyTileGrid|CompactChromeAdaptiveList|CompactChromeAdaptiveGrid)\s*\(""",
    )
    private val FIXED_HEIGHT_IN_MAX_RE = Regex("""\bheightIn\s*\([^)]*\bmax\s*=\s*[^,)]*\d+\s*\.dp""")
    private val UNIFIED_SCROLL_GUARD_RE = Regex(
        """\bif\s*\(\s*(?:is)?[Uu]nified[Ss]croll\s*\)\s*[^:\n]*\bheightIn\s*\(""",
    )
    private val GRID_CALL_RE = Regex(
        """\b(LazyVerticalGrid|CompactChromeAdaptiveGrid|AdaptiveTileGrid|ResponsiveLazyTileGrid)\s*\(""",
    )
    private val LAZY_VERTICAL_GRID_CALL_RE = Regex("""\bLazyVerticalGrid\s*\(""")
    private val GRID_CELLS_ADAPTIVE_RE = Regex("""\bGridCells\s*\.\s*Adaptive\s*\(""")
    private val WIDTH_CONTAINER_CALL_RE = Regex(
        """\b(ResponsiveScreenContainer|ResponsiveLazyColumn|effectiveResponsiveMaxWidth)\s*\(""",
    )
    private val FIXED_NARROW_MAX_WIDTH_RE = Regex("""\bmaxWidth\s*=\s*(\d+(?:\.\d+)?)\.dp\b""")
    private val WIDE_GRID_OR_FULL_WORKSPACE_POLICY_RE = Regex(
        """\bPanelContentWidthPolicy\s*\.\s*(?:WIDE_GRID|FULL_WORKSPACE)\b""",
    )
    private val COMPOSABLE_FUN_RE = Regex(
        """(?:@Composable\s+)(?:(private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val CALL_NAME_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")

    private val EXCLUDED_INFRA_FILES = setOf(
        "CompactLayoutPrimitives.kt",
        "CompactChromeScrollContract.kt",
        "ThemedBottomSheet.kt",
        "ThemedDialog.kt",
        "ThemedDialogsAndMenus.kt",
        "ThemedResponsiveContainers.kt",
        "ThemedToolChrome.kt",
    )

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    fun scanUiSource(fileName: String, source: String): List<String> {
        val baseName = fileName.substringAfterLast('/')
        if (baseName in EXCLUDED_INFRA_FILES) return emptyList()

        val rawLines = source.lines()
        val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
        val localHelpers = indexComposableFunctions(fileName, masked)
        val violations = mutableListOf<String>()

        scanShellHeightClamps(
            fileName = fileName,
            masked = masked,
            rawLines = rawLines,
            localHelpers = localHelpers,
            violations = violations,
        )
        scanGridWidthClamps(
            fileName = fileName,
            masked = masked,
            rawLines = rawLines,
            violations = violations,
        )
        scanUnboundedAdaptiveGrids(
            fileName = fileName,
            masked = masked,
            rawLines = rawLines,
            violations = violations,
        )
        return violations.distinct()
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDir = File(repoRoot, "app/src/main/kotlin/app/linkpoint/viewer/ui")
        require(uiDir.isDirectory) { "Missing UI source directory: ${uiDir.absolutePath}" }

        val violations = mutableListOf<String>()
        uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .sortedBy { it.relativeTo(uiDir).invariantSeparatorsPath }
            .forEach { file ->
                val relName = file.relativeTo(uiDir).invariantSeparatorsPath
                violations += scanUiSource(relName, file.readText())
            }
        return ScanReport(violations = violations)
    }

    private fun scanShellHeightClamps(
        fileName: String,
        masked: String,
        rawLines: List<String>,
        localHelpers: Map<String, HelperBody>,
        violations: MutableList<String>,
    ) {
        for (shellMatch in SHELL_CALL_RE.findAll(masked)) {
            val shellName = shellMatch.groupValues[1]
            val (args, bodyStart, body) = extractCallArgsAndTrailingLambda(masked, shellMatch.range.last)
            if (body.isEmpty()) continue
            val isDialog = shellName == "ThemedDialog"
            if (isDialog && !SCROLLABLE_BODY_DISABLED_RE.containsMatchIn(args)) continue

            val shellLine = lineNumberAt(masked, shellMatch.range.first)
            val inlineBody = maskModalWindowSubtrees(body)
            scanBodyForHeightClamps(
                fileName = fileName,
                shellName = shellName,
                shellLine = shellLine,
                isDialog = isDialog,
                body = inlineBody,
                bodyStartOffset = bodyStart,
                fullMaskedSource = masked,
                rawLines = rawLines,
                viaHelper = null,
                violations = violations,
            )

            val visited = mutableSetOf<String>()
            var frontier = collectCalledUpperCamelNames(inlineBody)
            var depth = 0
            while (frontier.isNotEmpty() && depth < 3) {
                val nextFrontier = mutableSetOf<String>()
                for (callee in frontier) {
                    val helper = localHelpers[callee] ?: continue
                    if (!visited.add(callee)) continue
                    val helperBody = maskModalWindowSubtrees(helper.body)
                    scanBodyForHeightClamps(
                        fileName = fileName,
                        shellName = shellName,
                        shellLine = shellLine,
                        isDialog = isDialog,
                        body = helperBody,
                        bodyStartOffset = helper.bodyStart,
                        fullMaskedSource = masked,
                        rawLines = rawLines,
                        viaHelper = callee,
                        violations = violations,
                    )
                    nextFrontier += collectCalledUpperCamelNames(helperBody)
                }
                frontier = nextFrontier
                depth++
            }
        }
    }

    private fun scanBodyForHeightClamps(
        fileName: String,
        shellName: String,
        shellLine: Int,
        isDialog: Boolean,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        rawLines: List<String>,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""
        val allowMarker = if (isDialog) ALLOW_DIALOG_HEIGHT_COMMENT else ALLOW_SHEET_HEIGHT_COMMENT

        if (!isDialog) {
            for (fillMatch in FRACTIONAL_FILL_MAX_HEIGHT_RE.findAll(body)) {
                val fractionArg = fillMatch.groupValues[1].trim()
                if (fractionArg == "1f" || fractionArg == "1.0f") continue
                val line = lineNumberAt(fullMaskedSource, bodyStartOffset + fillMatch.range.first)
                if (hasAllowCommentNearLine(rawLines, line, allowMarker)) continue
                violations += "$fileName:$line hardcodes fillMaxHeight($fractionArg) inside $shellName " +
                    "(line $shellLine)$helperSuffix; use Modifier.adaptiveSheetFillHeight(bottomSheetFraction = ...) " +
                    "or document an exception with // $allowMarker <reason>."
            }
        }

        for (listMatch in LIST_CALL_RE.findAll(body)) {
            val listName = listMatch.groupValues[1]
            val (listArgs, _, _) = extractCallArgsAndTrailingLambda(body, listMatch.range.last)
            if (listArgs.isEmpty()) continue
            val heightMatch = FIXED_HEIGHT_IN_MAX_RE.find(listArgs) ?: continue
            if (UNIFIED_SCROLL_GUARD_RE.containsMatchIn(listArgs)) continue

            val clampLine = lineNumberAt(
                fullMaskedSource,
                bodyStartOffset + listMatch.range.last + heightMatch.range.first,
            )
            if (hasAllowCommentNearLine(rawLines, clampLine, allowMarker)) continue

            val recommendedHelper = if (isDialog) {
                "Modifier.adaptiveDialogListHeight(...)"
            } else {
                "Modifier.adaptiveSheetListHeight(...)"
            }
            violations += "$fileName:$clampLine clamps $listName with fixed heightIn(max = ...) inside $shellName " +
                "(line $shellLine)$helperSuffix; use $recommendedHelper " +
                "or document an exception with // $allowMarker <reason>."
        }
    }

    private fun scanGridWidthClamps(
        fileName: String,
        masked: String,
        rawLines: List<String>,
        violations: MutableList<String>,
    ) {
        if (!GRID_CALL_RE.containsMatchIn(masked)) return
        for (callMatch in WIDTH_CONTAINER_CALL_RE.findAll(masked)) {
            val callName = callMatch.groupValues[1]
            val (args, _, _) = extractCallArgsAndTrailingLambda(masked, callMatch.range.last)
            if (args.isEmpty()) continue
            val clampMatch = FIXED_NARROW_MAX_WIDTH_RE.find(args) ?: continue
            val maxWidthDp = clampMatch.groupValues[1].toDoubleOrNull() ?: continue
            if (maxWidthDp > 840.0) continue
            if (WIDE_GRID_OR_FULL_WORKSPACE_POLICY_RE.containsMatchIn(args)) continue

            val line = lineNumberAt(masked, callMatch.range.last + clampMatch.range.first)
            if (hasAllowCommentNearLine(rawLines, line, ALLOW_GRID_WIDTH_COMMENT)) continue

            violations += "$fileName:$line clamps grid container $callName to maxWidth = ${clampMatch.groupValues[1]}.dp; " +
                "use PanelContentWidthPolicy.WIDE_GRID so wide tablets expand past 840dp " +
                "or document an exception with // $ALLOW_GRID_WIDTH_COMMENT <reason>."
        }
    }

    private fun scanUnboundedAdaptiveGrids(
        fileName: String,
        masked: String,
        rawLines: List<String>,
        violations: MutableList<String>,
    ) {
        for (gridMatch in LAZY_VERTICAL_GRID_CALL_RE.findAll(masked)) {
            val (args, _, _) = extractCallArgsAndTrailingLambda(masked, gridMatch.range.last)
            if (args.isEmpty()) continue
            val adaptiveMatch = GRID_CELLS_ADAPTIVE_RE.find(args) ?: continue

            val adaptiveLine = lineNumberAt(masked, gridMatch.range.last + adaptiveMatch.range.first)
            val callLine = lineNumberAt(masked, gridMatch.range.first)
            if (
                hasAllowCommentNearLine(rawLines, adaptiveLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT) ||
                hasAllowCommentNearLine(rawLines, callLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
            ) {
                continue
            }

            violations += "$fileName:$adaptiveLine uses raw GridCells.Adaptive inside LazyVerticalGrid; " +
                "use ResponsiveLazyTileGrid so large font scales collapse to 1 column and tablets cap at 4 columns, " +
                "or document an exception with // $ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT <reason>."
        }
    }

    private fun hasAllowCommentNearLine(
        rawLines: List<String>,
        oneBasedLine: Int,
        marker: String,
    ): Boolean {
        val idx = oneBasedLine - 1
        for (checkIdx in (idx - 2).coerceAtLeast(0)..(idx + 1).coerceAtMost(rawLines.lastIndex)) {
            if (rawLines[checkIdx].contains(marker)) return true
        }
        return false
    }

    private data class HelperBody(
        val bodyStart: Int,
        val body: String,
    )

    private fun indexComposableFunctions(fileName: String, masked: String): Map<String, HelperBody> {
        val result = mutableMapOf<String, HelperBody>()
        for (match in COMPOSABLE_FUN_RE.findAll(masked)) {
            val name = match.groupValues[2]
            val closeParenIdx = findMatchingDelimiter(masked, match.range.last, '(', ')')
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
            it != "ThemedBottomSheet" &&
                it != "ThemedDialog" &&
                it != "LazyColumn" &&
                it != "LazyVerticalGrid" &&
                it != "ResponsiveLazyColumn" &&
                it != "ResponsiveLazyTileGrid" &&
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

    private fun maskModalWindowSubtrees(body: String): String {
        val matches = MODAL_WINDOW_CALL_RE.findAll(body).toList()
        if (matches.isEmpty()) return body
        val chars = body.toCharArray()
        for (match in matches) {
            val closeParenIdx = findMatchingDelimiter(body, match.range.last, '(', ')')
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

    private fun lineNumberAt(text: String, offset: Int): Int {
        var line = 1
        val end = offset.coerceAtMost(text.length)
        for (i in 0 until end) {
            if (text[i] == '\n') line++
        }
        return line
    }
}
