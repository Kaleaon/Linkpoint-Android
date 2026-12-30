package app.linkpoint.viewer

import app.linkpoint.core.UiSourceRootManifest
import java.io.File

/**
 * Fast JVM static CI guardrail scanner enforcing tablet adaptive sizing contracts:
 * 1. Adaptive sheets (`ThemedBottomSheet`) must not apply fractional `fillMaxHeight(...)` caps
 *    (use `Modifier.adaptiveSheetFillHeight(bottomSheetFraction = ...)` instead) unless opted out
 *    with `// guardrail-allow-fixed-sheet-height: <reason>`.
 * 2. Scrollable list containers (`LazyColumn`, `LazyVerticalGrid`, `ResponsiveLazyColumn`,
 *    `CompactChromeAdaptiveList`, `CompactChromeAdaptiveGrid`), scrollable `Column.verticalScroll`,
 *    bounded `Column`/`Box`/`ThemedSurface` containers inside `ThemedBottomSheet`, `ThemedDialog`
 *    (both default and `scrollableBody = false`), or `ThemedToolPanel`, and `ThemedDropdownMenu`
 *    must not hardcode raw `heightIn(max = <N>.dp)` caps (use `Modifier.adaptiveSheetListHeight`,
 *    `Modifier.adaptiveDialogListHeight`, `Modifier.adaptivePanelListHeight`, or
 *    `Modifier.adaptiveViewportMaxHeight` instead) unless opted out with
 *    `// guardrail-allow-fixed-sheet-height: <reason>`,
 *    `// guardrail-allow-fixed-dialog-height: <reason>`, or
 *    `// guardrail-allow-fixed-panel-height: <reason>`.
 * 3. Grid screens (`LazyVerticalGrid` / `CompactChromeAdaptiveGrid` / `AdaptiveTileGrid` /
 *    `ResponsiveLazyTileGrid`) must not clamp container width (`ResponsiveScreenContainer` /
 *    `ResponsiveLazyColumn` / `effectiveResponsiveMaxWidth`) to hardcoded `maxWidth <= 840.dp`
 *    without `PanelContentWidthPolicy.WIDE_GRID` or `PanelContentWidthPolicy.FULL_WORKSPACE`
 *    unless opted out with `// guardrail-allow-grid-width-clamp: <reason>`.
 * 4. Lazy tile grids (`LazyVerticalGrid`, including inside `CompactChromeScrollContract.kt`) must
 *    not use raw `GridCells.Adaptive(...)` (use `ResponsiveLazyTileGrid` or `GridCells.Fixed` with
 *    `resolveAdaptiveTileColumnCount` so large font scales collapse to 1 column and tablets cap at
 *    4 columns), and `CompactChromeAdaptiveGrid` callers must not disable `collapseFontScale` or
 *    exceed `maxColumns = 4`, unless opted out with
 *    `// guardrail-allow-unbounded-adaptive-grid: <reason>`.
 * 5. Single-column containers (`ResponsiveScreenContainer`, `ResponsiveLazyColumn`,
 *    `ThemedToolPanel`, or `effectiveResponsiveMaxWidth`) must not unconditionally apply
 *    `PanelContentWidthPolicy.WIDE_GRID` or `PanelContentWidthPolicy.FULL_WORKSPACE` to
 *    single-column `LazyColumn` or full-span-only `LazyVerticalGrid` content without a
 *    multi-column grid, two-pane split, or `// guardrail-allow-wide-single-column: <reason>`.
 *
 * Placed in `world/src/testFixtures` alongside [CompactChromeLazyScrollGuardrailScanner] so
 * guardrail tests remain fast, self-contained, and compliant with
 * `tools/ci/check_source_scraping_tests.py`.
 */
object TabletAdaptiveSizingGuardrailScanner {

    const val ALLOW_SHEET_HEIGHT_COMMENT = "guardrail-allow-fixed-sheet-height:"
    const val ALLOW_DIALOG_HEIGHT_COMMENT = "guardrail-allow-fixed-dialog-height:"
    const val ALLOW_PANEL_HEIGHT_COMMENT = "guardrail-allow-fixed-panel-height:"
    const val ALLOW_GRID_WIDTH_COMMENT = "guardrail-allow-grid-width-clamp:"
    const val ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT = "guardrail-allow-unbounded-adaptive-grid:"
    const val ALLOW_WIDE_SINGLE_COLUMN_COMMENT = "guardrail-allow-wide-single-column:"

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

    private enum class ShellKind(
        val allowMarker: String,
        val recommendedListHelper: String,
    ) {
        SHEET(
            allowMarker = ALLOW_SHEET_HEIGHT_COMMENT,
            recommendedListHelper = "Modifier.adaptiveSheetListHeight(...)",
        ),
        DIALOG(
            allowMarker = ALLOW_DIALOG_HEIGHT_COMMENT,
            recommendedListHelper = "Modifier.adaptiveDialogListHeight(...)",
        ),
        PANEL(
            allowMarker = ALLOW_PANEL_HEIGHT_COMMENT,
            recommendedListHelper = "Modifier.adaptivePanelListHeight(...) or Modifier.adaptiveViewportMaxHeight(...)",
        ),
    }

    private data class IndexedFile(
        val fileName: String,
        val masked: String,
        val rawLines: List<String>,
        val localHelpers: Map<String, HelperBody>,
    )

    private data class HelperBody(
        val fileName: String,
        val bodyStart: Int,
        val body: String,
        val fullMaskedSource: String,
        val rawLines: List<String>,
    )

    private val SHELL_CALL_RE = Regex("""\b(ThemedBottomSheet|ThemedDialog|ThemedToolPanel)\s*\(""")
    private val MODAL_WINDOW_CALL_RE = Regex(
        """\b(ThemedModalDialog|ThemedDialog|ThemedAlertDialog|Dialog|ModalBottomSheet|ThemedBottomSheet|ThemedToolPanel)\s*\(""",
    )
    private val MODAL_ONLY_WINDOW_CALL_RE = Regex(
        """\b(ThemedModalDialog|ThemedDialog|ThemedAlertDialog|Dialog|ModalBottomSheet|ThemedBottomSheet)\s*\(""",
    )
    private val SCROLLABLE_BODY_DISABLED_RE = Regex("""\bscrollableBody\s*=\s*false\b""")
    private val FRACTIONAL_FILL_MAX_HEIGHT_RE = Regex("""\.\s*fillMaxHeight\s*\(\s*([^)\s][^)]*)\)""")
    private val LIST_CALL_RE = Regex(
        """\b(LazyColumn|LazyVerticalGrid|ResponsiveLazyColumn|ResponsiveLazyTileGrid|CompactChromeAdaptiveList|CompactChromeAdaptiveGrid)\s*\(""",
    )
    private val BOUNDED_CONTAINER_CALL_RE = Regex("""\b(Column|Box|ThemedSurface)\s*\(""")
    private val COLUMN_CALL_RE = Regex("""\bColumn\s*\(""")
    private val DROPDOWN_CALL_RE = Regex("""\bThemedDropdownMenu\s*\(""")
    private val VERTICAL_SCROLL_RE = Regex("""\.\s*verticalScroll\s*\(""")
    private val FIXED_HEIGHT_IN_MAX_RE = Regex("""\bheightIn\s*\([^)]*\bmax\s*=\s*\d+(?:\.\d+)?\s*\.dp\b""")
    private val UNIFIED_SCROLL_GUARD_RE = Regex(
        """\bif\s*\(\s*(?:is)?[Uu]nified[Ss]croll\s*\)\s*(?:\{\s*)?(?:(?!\belse\b)[^;}\n])*\bheightIn\s*\(""",
    )
    private val GRID_CALL_RE = Regex(
        """\b(LazyVerticalGrid|CompactChromeAdaptiveGrid|AdaptiveTileGrid|ResponsiveLazyTileGrid)\s*\(""",
    )
    private val LAZY_VERTICAL_GRID_CALL_RE = Regex("""\bLazyVerticalGrid\s*\(""")
    private val COMPACT_CHROME_ADAPTIVE_GRID_CALL_RE = Regex("""\bCompactChromeAdaptiveGrid\s*\(""")
    private val GRID_CELLS_ADAPTIVE_RE = Regex("""\bGridCells\s*\.\s*Adaptive\s*\(""")
    private val COLLAPSE_FONT_SCALE_DISABLED_RE = Regex(
        """\bcollapseFontScale\s*=\s*(?:null|Float\s*\.\s*POSITIVE_INFINITY)\b""",
    )
    private val MAX_COLUMNS_ARG_RE = Regex("""\bmaxColumns\s*=\s*(\d+)\b""")
    private val WIDTH_CONTAINER_CALL_RE = Regex(
        """\b(ResponsiveScreenContainer|ResponsiveLazyColumn|effectiveResponsiveMaxWidth)\s*\(""",
    )
    private val FIXED_NARROW_MAX_WIDTH_RE = Regex("""\bmaxWidth\s*=\s*(\d+(?:\.\d+)?)\.dp\b""")
    private val WIDE_GRID_OR_FULL_WORKSPACE_POLICY_RE = Regex(
        """\bPanelContentWidthPolicy\s*\.\s*(?:WIDE_GRID|FULL_WORKSPACE)\b""",
    )
    private val READING_POLICY_RE = Regex("""\bPanelContentWidthPolicy\s*\.\s*READING\b""")
    private val WIDE_POLICY_CONTAINER_CALL_RE = Regex(
        """\b(ResponsiveScreenContainer|ResponsiveLazyColumn|ThemedToolPanel|effectiveResponsiveMaxWidth)\s*\(""",
    )
    private val SINGLE_COLUMN_LIST_CALL_RE = Regex("""\b(LazyColumn|CompactChromeAdaptiveList)\s*[({]""")
    private val MULTI_COLUMN_GRID_HELPER_CALL_RE = Regex(
        """\b(ResponsiveLazyTileGrid|AdaptiveTileGrid|CompactChromeAdaptiveGrid)\s*\(""",
    )
    private val GRID_ITEM_CALL_RE = Regex("""\b(item|items|itemsIndexed|gridItems)\s*\(""")
    private val FULL_SPAN_RE = Regex("""\bGridItemSpan\s*\(\s*maxLineSpan\s*\)""")
    private val TWO_PANE_SPLIT_RE = Regex(
        """\b(?:canUseInternalTwoPaneSplit\w*|isTwoPane\w*|useTwoPane\w*|isSplitDetailPaneActive|TwoPane\w*)\b""",
    )
    private val COMPOSABLE_FUN_RE = Regex(
        """(?:@Composable\s+)(?:(private|internal|public)\s+)?fun\s+(?:<[^>]+>\s+)?(?:[A-Za-z_]\w*\.)?([A-Za-z_]\w*)\s*\(""",
    )
    private val CALL_NAME_RE = Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""")
    private val NAMED_CONTENT_LAMBDA_RE = Regex("""\bcontent\s*=\s*\{""")

    private val EXCLUDED_INFRA_FILES = setOf(
        "CompactLayoutPrimitives.kt",
        "CompactChromeScrollContract.kt",
        "ThemedBottomSheet.kt",
        "ThemedDialog.kt",
        "ThemedDialogsAndMenus.kt",
        "ThemedResponsiveContainers.kt",
        "ThemedToolChrome.kt",
    )

    private val ALL_HEIGHT_ALLOW_MARKERS = listOf(
        ALLOW_SHEET_HEIGHT_COMMENT,
        ALLOW_DIALOG_HEIGHT_COMMENT,
        ALLOW_PANEL_HEIGHT_COMMENT,
    )

    fun resolveRepoRoot(): File = TabletLayoutCoverageScanner.resolveRepoRoot()

    fun scanUiSource(fileName: String, source: String): List<String> = scanUiSources(mapOf(fileName to source))

    fun scanUiSources(sources: Map<String, String>): List<String> {
        val indexedFiles = mutableListOf<IndexedFile>()
        val repoHelpers = mutableMapOf<String, MutableList<HelperBody>>()
        val violations = mutableListOf<String>()

        for ((fileName, source) in sources) {
            val baseName = fileName.substringAfterLast('/')
            if (baseName in EXCLUDED_INFRA_FILES) {
                if (baseName == "CompactChromeScrollContract.kt") {
                    val rawLines = source.lines()
                    val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
                    scanUnboundedAdaptiveGrids(
                        fileName = fileName,
                        masked = masked,
                        rawLines = rawLines,
                        violations = violations,
                    )
                }
                continue
            }
            val rawLines = source.lines()
            val masked = CompactChromeLazyScrollGuardrailScanner.maskCommentsAndStrings(source)
            val localHelpers = indexComposableFunctions(fileName, masked, rawLines)
            indexedFiles += IndexedFile(
                fileName = fileName,
                masked = masked,
                rawLines = rawLines,
                localHelpers = localHelpers,
            )
            for ((name, helper) in localHelpers) {
                repoHelpers.getOrPut(name) { mutableListOf() }.add(helper)
            }
        }

        for (indexed in indexedFiles) {
            scanShellHeightClamps(
                indexed = indexed,
                repoHelpers = repoHelpers,
                violations = violations,
            )
            scanStandaloneScrollAndDropdownClamps(
                fileName = indexed.fileName,
                masked = indexed.masked,
                rawLines = indexed.rawLines,
                violations = violations,
            )
            scanGridWidthClamps(
                fileName = indexed.fileName,
                masked = indexed.masked,
                rawLines = indexed.rawLines,
                violations = violations,
            )
            scanUnboundedAdaptiveGrids(
                fileName = indexed.fileName,
                masked = indexed.masked,
                rawLines = indexed.rawLines,
                violations = violations,
            )
            scanWideSingleColumnContainers(
                indexed = indexed,
                repoHelpers = repoHelpers,
                violations = violations,
            )
        }
        return violations.distinct()
    }

    fun scanRepository(repoRoot: File = resolveRepoRoot()): ScanReport {
        val uiDirs = UiSourceRootManifest.resolveUiDirs(repoRoot)
        val sources = linkedMapOf<String, String>()
        for ((relName, file) in UiSourceRootManifest.listRepoRelativeKotlinFiles(repoRoot, uiDirs)) {
            sources[relName] = file.readText()
        }
        return ScanReport(violations = scanUiSources(sources))
    }

    private fun scanShellHeightClamps(
        indexed: IndexedFile,
        repoHelpers: Map<String, List<HelperBody>>,
        violations: MutableList<String>,
    ) {
        val masked = indexed.masked
        for (shellMatch in SHELL_CALL_RE.findAll(masked)) {
            val shellName = shellMatch.groupValues[1]
            val (args, bodyStart, body) = extractCallArgsAndTrailingLambda(masked, shellMatch.range.last)
            if (body.isEmpty()) continue

            val shellKind = when (shellName) {
                "ThemedDialog" -> ShellKind.DIALOG
                "ThemedToolPanel" -> ShellKind.PANEL
                else -> ShellKind.SHEET
            }
            val scrollableBodyDisabled = SCROLLABLE_BODY_DISABLED_RE.containsMatchIn(args)
            val isDefaultScrollableDialog = shellKind == ShellKind.DIALOG && !scrollableBodyDisabled
            val shellLine = lineNumberAt(masked, shellMatch.range.first)
            val inlineBody = maskModalWindowSubtrees(body)

            scanBodyForHeightClamps(
                fileName = indexed.fileName,
                shellName = shellName,
                shellLine = shellLine,
                shellKind = shellKind,
                isDefaultScrollableDialog = isDefaultScrollableDialog,
                body = inlineBody,
                bodyStartOffset = bodyStart,
                fullMaskedSource = masked,
                rawLines = indexed.rawLines,
                viaHelper = null,
                violations = violations,
            )

            val visited = mutableSetOf<String>()
            var frontier = collectCalledUpperCamelNames(inlineBody)
            var depth = 0
            while (frontier.isNotEmpty() && depth < 3) {
                val nextFrontier = mutableSetOf<String>()
                for (callee in frontier) {
                    val candidates = resolveHelpers(callee, indexed, repoHelpers)
                    if (candidates.isEmpty()) continue
                    for (helper in candidates) {
                        val visitKey = "${helper.fileName}:$callee"
                        if (!visited.add(visitKey)) continue
                        val helperBody = maskModalWindowSubtrees(helper.body)
                        val viaLabel = if (helper.fileName == indexed.fileName) {
                            callee
                        } else {
                            "$callee in ${helper.fileName}"
                        }
                        scanBodyForHeightClamps(
                            fileName = helper.fileName,
                            shellName = shellName,
                            shellLine = shellLine,
                            shellKind = shellKind,
                            isDefaultScrollableDialog = isDefaultScrollableDialog,
                            body = helperBody,
                            bodyStartOffset = helper.bodyStart,
                            fullMaskedSource = helper.fullMaskedSource,
                            rawLines = helper.rawLines,
                            viaHelper = viaLabel,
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

    private fun resolveHelpers(
        callee: String,
        indexed: IndexedFile,
        repoHelpers: Map<String, List<HelperBody>>,
    ): List<HelperBody> {
        val local = indexed.localHelpers[callee]
        if (local != null) return listOf(local)
        return repoHelpers[callee].orEmpty()
    }

    private fun scanBodyForHeightClamps(
        fileName: String,
        shellName: String,
        shellLine: Int,
        shellKind: ShellKind,
        isDefaultScrollableDialog: Boolean,
        body: String,
        bodyStartOffset: Int,
        fullMaskedSource: String,
        rawLines: List<String>,
        viaHelper: String?,
        violations: MutableList<String>,
    ) {
        val helperSuffix = viaHelper?.let { " (via $it)" } ?: ""
        val allowMarker = shellKind.allowMarker

        if (shellKind == ShellKind.SHEET) {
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
            if (hasAnyAllowCommentNearLine(rawLines, clampLine, allowMarker)) continue

            val guidance = if (isDefaultScrollableDialog) {
                "set scrollableBody = false on ThemedDialog and use Modifier.adaptiveDialogListHeight(...)"
            } else {
                "use ${shellKind.recommendedListHelper}"
            }
            violations += "$fileName:$clampLine clamps $listName with fixed heightIn(max = ...) inside $shellName " +
                "(line $shellLine)$helperSuffix; $guidance " +
                "or document an exception with // $allowMarker <reason>."
        }

        for (containerMatch in BOUNDED_CONTAINER_CALL_RE.findAll(body)) {
            val containerName = containerMatch.groupValues[1]
            val (containerArgs, _, _) = extractCallArgsAndTrailingLambda(body, containerMatch.range.last)
            if (containerArgs.isEmpty()) continue
            val heightMatch = FIXED_HEIGHT_IN_MAX_RE.find(containerArgs) ?: continue
            if (UNIFIED_SCROLL_GUARD_RE.containsMatchIn(containerArgs)) continue

            val clampLine = lineNumberAt(
                fullMaskedSource,
                bodyStartOffset + containerMatch.range.last + heightMatch.range.first,
            )
            if (hasAnyAllowCommentNearLine(rawLines, clampLine, allowMarker)) continue

            val isScrollableColumn = containerName == "Column" && VERTICAL_SCROLL_RE.containsMatchIn(containerArgs)
            val descriptor = if (isScrollableColumn) "scrollable $containerName" else containerName
            val recommendedHelper = if (shellKind == ShellKind.DIALOG) {
                "Modifier.adaptiveDialogListHeight(...), Modifier.compactChromeAdaptiveVerticalScroll(...), or Modifier.adaptiveViewportMaxHeight(...)"
            } else if (shellKind == ShellKind.SHEET) {
                "ViewportBoundedSheetBody, Modifier.adaptiveSheetListHeight(...), or Modifier.adaptiveViewportMaxHeight(...)"
            } else {
                "Modifier.adaptivePanelListHeight(...) or Modifier.adaptiveViewportMaxHeight(...)"
            }
            violations += "$fileName:$clampLine clamps $descriptor with fixed heightIn(max = ...) inside $shellName " +
                "(line $shellLine)$helperSuffix; use $recommendedHelper " +
                "or document an exception with // $allowMarker <reason>."
        }
    }

    private fun scanStandaloneScrollAndDropdownClamps(
        fileName: String,
        masked: String,
        rawLines: List<String>,
        violations: MutableList<String>,
    ) {
        for (dropdownMatch in DROPDOWN_CALL_RE.findAll(masked)) {
            val (args, _, _) = extractCallArgsAndTrailingLambda(masked, dropdownMatch.range.last)
            if (args.isEmpty()) continue
            val heightMatch = FIXED_HEIGHT_IN_MAX_RE.find(args) ?: continue
            if (UNIFIED_SCROLL_GUARD_RE.containsMatchIn(args)) continue
            val clampLine = lineNumberAt(masked, dropdownMatch.range.last + heightMatch.range.first)
            if (hasAnyHeightAllowCommentNearLine(rawLines, clampLine)) continue
            violations += "$fileName:$clampLine clamps ThemedDropdownMenu with fixed heightIn(max = ...); " +
                "use Modifier.adaptiveViewportMaxHeight(...) " +
                "or document an exception with // $ALLOW_PANEL_HEIGHT_COMMENT <reason>."
        }

        for (columnMatch in COLUMN_CALL_RE.findAll(masked)) {
            val (args, _, _) = extractCallArgsAndTrailingLambda(masked, columnMatch.range.last)
            if (args.isEmpty()) continue
            if (!VERTICAL_SCROLL_RE.containsMatchIn(args)) continue
            val heightMatch = FIXED_HEIGHT_IN_MAX_RE.find(args) ?: continue
            if (UNIFIED_SCROLL_GUARD_RE.containsMatchIn(args)) continue
            val clampLine = lineNumberAt(masked, columnMatch.range.last + heightMatch.range.first)
            if (hasAnyHeightAllowCommentNearLine(rawLines, clampLine)) continue
            violations += "$fileName:$clampLine clamps scrollable Column with fixed heightIn(max = ...); " +
                "use Modifier.adaptiveViewportMaxHeight(...) or Modifier.compactChromeAdaptiveVerticalScroll(...) " +
                "or document an exception with // $ALLOW_PANEL_HEIGHT_COMMENT <reason>."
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

    private fun hasAnyAllowCommentNearLine(
        rawLines: List<String>,
        oneBasedLine: Int,
        primaryMarker: String,
    ): Boolean = hasAllowCommentNearLine(rawLines, oneBasedLine, primaryMarker) ||
        hasAnyHeightAllowCommentNearLine(rawLines, oneBasedLine)

    private fun hasAnyHeightAllowCommentNearLine(
        rawLines: List<String>,
        oneBasedLine: Int,
    ): Boolean = ALL_HEIGHT_ALLOW_MARKERS.any { marker ->
        hasAllowCommentNearLine(rawLines, oneBasedLine, marker)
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

        for (gridMatch in COMPACT_CHROME_ADAPTIVE_GRID_CALL_RE.findAll(masked)) {
            val (args, _, _) = extractCallArgsAndTrailingLambda(masked, gridMatch.range.last)
            if (args.isEmpty()) continue
            val callLine = lineNumberAt(masked, gridMatch.range.first)

            val disabledCollapseMatch = COLLAPSE_FONT_SCALE_DISABLED_RE.find(args)
            if (disabledCollapseMatch != null) {
                val argLine = lineNumberAt(masked, gridMatch.range.last + disabledCollapseMatch.range.first)
                if (
                    !hasAllowCommentNearLine(rawLines, argLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT) &&
                    !hasAllowCommentNearLine(rawLines, callLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
                ) {
                    violations += "$fileName:$argLine disables collapseFontScale on CompactChromeAdaptiveGrid; " +
                        "keep the default 1.5x single-column collapse for readable cards, " +
                        "or document an exception with // $ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT <reason>."
                }
            }

            val maxColumnsMatch = MAX_COLUMNS_ARG_RE.find(args)
            val maxColumnsValue = maxColumnsMatch?.groupValues?.get(1)?.toIntOrNull()
            if (maxColumnsMatch != null && maxColumnsValue != null && maxColumnsValue > 4) {
                val argLine = lineNumberAt(masked, gridMatch.range.last + maxColumnsMatch.range.first)
                if (
                    !hasAllowCommentNearLine(rawLines, argLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT) &&
                    !hasAllowCommentNearLine(rawLines, callLine, ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
                ) {
                    violations += "$fileName:$argLine sets maxColumns = $maxColumnsValue (> 4) on CompactChromeAdaptiveGrid; " +
                        "cap card grids at maxColumns <= 4 on wide sheets, " +
                        "or document an exception with // $ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT <reason>."
                }
            }
        }
    }

    private fun scanWideSingleColumnContainers(
        indexed: IndexedFile,
        repoHelpers: Map<String, List<HelperBody>>,
        violations: MutableList<String>,
    ) {
        val masked = indexed.masked
        for (callMatch in WIDE_POLICY_CONTAINER_CALL_RE.findAll(masked)) {
            val containerName = callMatch.groupValues[1]
            val (args, _, body) = extractCallArgsAndTrailingLambda(masked, callMatch.range.last)
            if (args.isEmpty()) continue
            val policyMatch = WIDE_GRID_OR_FULL_WORKSPACE_POLICY_RE.find(args) ?: continue
            // Conditional gating that falls back to READING for single-column modes is allowed.
            if (READING_POLICY_RE.containsMatchIn(args)) continue

            val callLine = lineNumberAt(masked, callMatch.range.first)
            val policyLine = lineNumberAt(masked, callMatch.range.last + policyMatch.range.first)
            if (
                hasAllowCommentNearLine(indexed.rawLines, callLine, ALLOW_WIDE_SINGLE_COLUMN_COMMENT) ||
                hasAllowCommentNearLine(indexed.rawLines, policyLine, ALLOW_WIDE_SINGLE_COLUMN_COMMENT)
            ) {
                continue
            }

            val rootScope = if (containerName == "effectiveResponsiveMaxWidth" || body.isEmpty()) {
                findEnclosingComposableBody(indexed, callMatch.range.first) ?: masked
            } else {
                maskSubtrees(body, MODAL_ONLY_WINDOW_CALL_RE)
            }

            val inspectedBodies = mutableListOf(rootScope)
            val visited = mutableSetOf<String>()
            var frontier = collectCalledUpperCamelNames(rootScope)
            var depth = 0
            while (frontier.isNotEmpty() && depth < 2) {
                val nextFrontier = mutableSetOf<String>()
                for (callee in frontier) {
                    val candidates = resolveHelpers(callee, indexed, repoHelpers)
                    for (helper in candidates) {
                        val visitKey = "${helper.fileName}:$callee"
                        if (!visited.add(visitKey)) continue
                        val helperBody = maskSubtrees(helper.body, MODAL_ONLY_WINDOW_CALL_RE)
                        inspectedBodies += helperBody
                        nextFrontier += collectCalledUpperCamelNames(helperBody)
                    }
                }
                frontier = nextFrontier
                depth++
            }

            val hasMultiColumnGrid = inspectedBodies.any(::hasMultiColumnGridLayout)
            val hasTwoPaneSplit = inspectedBodies.any { TWO_PANE_SPLIT_RE.containsMatchIn(it) }
            if (hasMultiColumnGrid || hasTwoPaneSplit) continue

            val hasSingleColumnContent = containerName == "ResponsiveLazyColumn" ||
                inspectedBodies.any { scope ->
                    SINGLE_COLUMN_LIST_CALL_RE.containsMatchIn(scope) || hasFullSpanOnlyLazyVerticalGrid(scope)
                }
            if (!hasSingleColumnContent) continue

            val policyLabel = policyMatch.value.replace(Regex("""\s+"""), "")
            violations += "${indexed.fileName}:$policyLine applies $policyLabel to single-column $containerName " +
                "without a multi-column grid or two-pane split; use PanelContentWidthPolicy.READING " +
                "or document an exception with // $ALLOW_WIDE_SINGLE_COLUMN_COMMENT <reason>."
        }
    }

    private fun findEnclosingComposableBody(
        indexed: IndexedFile,
        offset: Int,
    ): String? = indexed.localHelpers.values
        .filter { offset in it.bodyStart until (it.bodyStart + it.body.length) }
        .minByOrNull { it.body.length }
        ?.body
        ?.let { maskSubtrees(it, MODAL_ONLY_WINDOW_CALL_RE) }

    private fun hasMultiColumnGridLayout(scope: String): Boolean {
        if (MULTI_COLUMN_GRID_HELPER_CALL_RE.containsMatchIn(scope)) return true
        for (gridMatch in LAZY_VERTICAL_GRID_CALL_RE.findAll(scope)) {
            val (_, _, gridBody) = extractCallArgsAndTrailingLambda(scope, gridMatch.range.last)
            if (gridBody.isEmpty() || !isFullSpanOnlyLazyVerticalGrid(gridBody)) {
                return true
            }
        }
        return false
    }

    private fun hasFullSpanOnlyLazyVerticalGrid(scope: String): Boolean {
        for (gridMatch in LAZY_VERTICAL_GRID_CALL_RE.findAll(scope)) {
            val (_, _, gridBody) = extractCallArgsAndTrailingLambda(scope, gridMatch.range.last)
            if (gridBody.isNotEmpty() && isFullSpanOnlyLazyVerticalGrid(gridBody)) {
                return true
            }
        }
        return false
    }

    private fun isFullSpanOnlyLazyVerticalGrid(gridBody: String): Boolean {
        var foundItemCall = false
        var cursor = 0
        while (cursor < gridBody.length) {
            val match = GRID_ITEM_CALL_RE.find(gridBody, cursor) ?: break
            val (itemArgs, itemBodyStart, itemBody) = extractCallArgsAndTrailingLambda(gridBody, match.range.last)
            if (itemArgs.isNotEmpty()) {
                foundItemCall = true
                if (!FULL_SPAN_RE.containsMatchIn(itemArgs)) {
                    return false
                }
                cursor = if (itemBodyStart >= 0 && itemBody.isNotEmpty()) {
                    itemBodyStart + itemBody.length
                } else {
                    match.range.last + itemArgs.length
                }
            } else {
                cursor = match.range.last + 1
            }
        }
        return foundItemCall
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

    private fun indexComposableFunctions(
        fileName: String,
        masked: String,
        rawLines: List<String>,
    ): Map<String, HelperBody> {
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
                        fileName = fileName,
                        bodyStart = i,
                        body = masked.substring(i, closeBraceIdx + 1),
                        fullMaskedSource = masked,
                        rawLines = rawLines,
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
                it != "ThemedToolPanel" &&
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
        val namedBody = extractNamedContentLambda(code, openParenIdx, closeParenIdx)
        if (namedBody != null) {
            return Triple(args, namedBody.first, namedBody.second)
        }
        return Triple(args, -1, "")
    }

    private fun extractNamedContentLambda(
        code: String,
        openParenIdx: Int,
        closeParenIdx: Int,
    ): Pair<Int, String>? {
        var parenDepth = 0
        var braceDepth = 0
        var i = openParenIdx + 1
        while (i < closeParenIdx) {
            when (code[i]) {
                '(' -> parenDepth++

                ')' -> parenDepth--

                '{' -> braceDepth++

                '}' -> braceDepth--

                'c' -> if (parenDepth == 0 && braceDepth == 0) {
                    val match = NAMED_CONTENT_LAMBDA_RE.matchAt(code, i)
                    if (match != null && (i == openParenIdx + 1 || (!code[i - 1].isLetterOrDigit() && code[i - 1] != '_'))) {
                        val braceStart = match.range.last
                        val braceEnd = findMatchingDelimiter(code, braceStart, '{', '}')
                        if (braceEnd in (braceStart + 1) until closeParenIdx) {
                            return braceStart to code.substring(braceStart, braceEnd + 1)
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun maskModalWindowSubtrees(body: String): String = maskSubtrees(body, MODAL_WINDOW_CALL_RE)

    private fun maskSubtrees(body: String, callRegex: Regex): String {
        val matches = callRegex.findAll(body).toList()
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
