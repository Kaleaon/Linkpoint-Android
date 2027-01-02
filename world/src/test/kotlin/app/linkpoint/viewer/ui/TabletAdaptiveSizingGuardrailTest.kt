package app.linkpoint.viewer.ui

import app.linkpoint.viewer.TabletAdaptiveSizingGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail enforcing presentation-aware sizing inside adaptive sheets,
 * picker dialogs, and wide tablet grid screens.
 */
class TabletAdaptiveSizingGuardrailTest {

    @Test
    fun repositoryMeetsTabletAdaptiveSizingGuardrails() {
        val report = TabletAdaptiveSizingGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsFractionalFillMaxHeightInThemedBottomSheet() {
        val source =
            """
            @Composable
            fun BadSheet(onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.72f)) {
                        Text("Content")
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadSheet.kt", source)
        assertFalse("Expected fractional fillMaxHeight inside ThemedBottomSheet to fail", violations.isEmpty())
        assertTrue(
            "Expected fillMaxHeight(0.72f) violation, got: $violations",
            violations.any { it.contains("fillMaxHeight(0.72f)") },
        )
    }

    @Test
    fun scannerFlagsFixedHeightInMaxOnListInsideThemedBottomSheet() {
        val source =
            """
            @Composable
            fun BadListSheet(items: List<String>, onDismiss: () -> Unit) {
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 360.dp),
                    ) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadListSheet.kt", source)
        assertFalse("Expected fixed heightIn(max = 360.dp) inside ThemedBottomSheet to fail", violations.isEmpty())
        assertTrue(
            "Expected adaptiveSheetListHeight guidance, got: $violations",
            violations.any { it.contains("adaptiveSheetListHeight") },
        )
    }

    @Test
    fun scannerFlagsFixedHeightInMaxOnListInsidePickerDialog() {
        val source =
            """
            @Composable
            fun BadPickerDialog(items: List<String>, onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Pick",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                    ) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadPickerDialog.kt", source)
        assertFalse("Expected fixed heightIn(max = 360.dp) inside ThemedDialog to fail", violations.isEmpty())
        assertTrue(
            "Expected adaptiveDialogListHeight guidance, got: $violations",
            violations.any { it.contains("adaptiveDialogListHeight") },
        )
    }

    @Test
    fun scannerFlagsHardcoded840DpGridWidthClamp() {
        val source =
            """
            @Composable
            fun BadGridScreen(items: List<String>) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = 840.dp,
                    respectLookMeasure = false,
                ) {
                    LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 156.dp)) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadGridScreen.kt", source)
        assertFalse("Expected 840.dp grid clamp to fail", violations.isEmpty())
        assertTrue(
            "Expected PanelContentWidthPolicy.WIDE_GRID guidance, got: $violations",
            violations.any { it.contains("PanelContentWidthPolicy.WIDE_GRID") },
        )
    }

    @Test
    fun scannerFlagsAdaptiveTileGridInsideResponsiveLazyColumnWith760DpClamp() {
        val source =
            """
            @Composable
            fun BadDeckScreen(items: List<String>) {
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = 760.dp,
                ) {
                    item {
                        AdaptiveTileGrid(
                            items = items,
                            minColumnWidth = 168.dp,
                            maxColumns = 4,
                        ) { item, mod -> Text(item, modifier = mod) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadDeckScreen.kt", source)
        assertFalse("Expected 760.dp ResponsiveLazyColumn clamp with AdaptiveTileGrid to fail", violations.isEmpty())
        assertTrue(
            "Expected ResponsiveLazyColumn 760.dp violation with PanelContentWidthPolicy.WIDE_GRID guidance, got: $violations",
            violations.any { it.contains("ResponsiveLazyColumn") && it.contains("760.dp") && it.contains("PanelContentWidthPolicy.WIDE_GRID") },
        )
    }

    @Test
    fun scannerAcceptsAdaptiveTileGridInsideWideGridAndFullWorkspaceResponsiveLazyColumn() {
        val source =
            """
            @Composable
            fun GoodDeckScreens(items: List<String>) {
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                ) {
                    item {
                        AdaptiveTileGrid(
                            items = items,
                            minColumnWidth = 168.dp,
                            maxColumns = 4,
                        ) { item, mod -> Text(item, modifier = mod) }
                    }
                }
                ResponsiveLazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
                    maxWidth = 760.dp,
                ) {
                    item {
                        AdaptiveTileGrid(
                            items = items,
                            minColumnWidth = 168.dp,
                            maxColumns = 4,
                        ) { item, mod -> Text(item, modifier = mod) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("GoodDeckScreens.kt", source)
        assertTrue("Expected WIDE_GRID and FULL_WORKSPACE ResponsiveLazyColumn to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerAcceptsAdaptiveHelpersWideGridPolicyAndAllowlistComments() {
        val goodSource =
            """
            @Composable
            fun GoodAdaptiveScreen(items: List<String>, isGrid: Boolean, onDismiss: () -> Unit) {
                ResponsiveScreenContainer(
                    widthPolicy = if (isGrid) PanelContentWidthPolicy.WIDE_GRID else PanelContentWidthPolicy.READING,
                    maxWidth = if (isGrid) PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth else 840.dp,
                ) {
                    ResponsiveLazyTileGrid(minColumnWidth = 156.dp) {
                        items(items) { Text(it) }
                    }
                }
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().adaptiveSheetFillHeight(0.72f)) {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptiveSheetListHeight(columnScope = this, phoneMaxHeight = 360.dp),
                        ) {
                            items(items) { Text(it) }
                        }
                    }
                }
                ThemedDialog(
                    title = "Good Picker",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveDialogListHeight(columnScope = this, unifiedScrollMaxHeight = 360.dp),
                    ) {
                        items(items) { Text(it) }
                    }
                }
                ThemedBottomSheet(
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            // guardrail-allow-fixed-sheet-height: verified fixed-height preview widget
                            .fillMaxHeight(0.5f),
                    ) {
                        Text("Preview")
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("GoodAdaptiveScreen.kt", goodSource)
        assertTrue("Expected adaptive helpers and allowlisted fixture to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerFlagsRawGridCellsAdaptiveInLazyVerticalGrid() {
        val source =
            """
            @Composable
            fun BadAdaptiveGridScreen(items: List<String>) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                ) {
                    LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 156.dp)) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadAdaptiveGridScreen.kt", source)
        assertFalse("Expected raw GridCells.Adaptive inside LazyVerticalGrid to fail", violations.isEmpty())
        assertTrue(
            "Expected ResponsiveLazyTileGrid guidance, got: $violations",
            violations.any {
                it.contains("GridCells.Adaptive") &&
                    it.contains("ResponsiveLazyTileGrid") &&
                    it.contains(TabletAdaptiveSizingGuardrailScanner.ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
            },
        )
    }

    @Test
    fun scannerAcceptsResponsiveLazyTileGridAndAllowlistedGridCellsAdaptive() {
        val source =
            """
            @Composable
            fun GoodAdaptiveGridScreen(items: List<String>) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                ) {
                    ResponsiveLazyTileGrid(minColumnWidth = 156.dp, maxColumns = 4) {
                        items(items) { Text(it) }
                    }
                    LazyVerticalGrid(
                        // guardrail-allow-unbounded-adaptive-grid: drawer-clamped width bounds columns
                        columns = GridCells.Adaptive(minSize = 160.dp),
                    ) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("GoodAdaptiveGridScreen.kt", source)
        assertTrue(
            "Expected ResponsiveLazyTileGrid and allowlisted GridCells.Adaptive to pass, got: $violations",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsRawGridCellsAdaptiveInCompactChromeScrollContract() {
        val source =
            """
            @Composable
            fun <T> CompactChromeAdaptiveGrid(items: List<T>, itemContent: @Composable (T) -> Unit) {
                LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 156.dp)) {
                    items(items) { itemContent(it) }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource(
            "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/CompactChromeScrollContract.kt",
            source,
        )
        assertFalse("Expected raw GridCells.Adaptive in CompactChromeScrollContract.kt to fail", violations.isEmpty())
        assertTrue(
            "Expected GridCells.Adaptive violation, got: $violations",
            violations.any {
                it.contains("GridCells.Adaptive") &&
                    it.contains(TabletAdaptiveSizingGuardrailScanner.ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
            },
        )
    }

    @Test
    fun scannerFlagsUnannotatedCompactChromeAdaptiveGridOptOutsAndAcceptsAllowlisted() {
        val badCollapseNull =
            """
            @Composable
            fun BadCollapseGrid(sections: List<CompactChromeAdaptiveGridSection<String>>) {
                CompactChromeAdaptiveGrid(
                    sections = sections,
                    minCellSize = 120.dp,
                    collapseFontScale = null,
                ) { Text(it) }
            }
            """.trimIndent()
        val collapseViolations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadCollapseGrid.kt", badCollapseNull)
        assertFalse("Expected unannotated collapseFontScale = null to fail", collapseViolations.isEmpty())
        assertTrue(
            "Expected collapseFontScale guidance, got: $collapseViolations",
            collapseViolations.any {
                it.contains("collapseFontScale") &&
                    it.contains(TabletAdaptiveSizingGuardrailScanner.ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
            },
        )

        val badMaxColumns =
            """
            @Composable
            fun BadWideGrid(sections: List<CompactChromeAdaptiveGridSection<String>>) {
                CompactChromeAdaptiveGrid(
                    sections = sections,
                    minCellSize = 120.dp,
                    maxColumns = 6,
                ) { Text(it) }
            }
            """.trimIndent()
        val maxColumnsViolations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadWideGrid.kt", badMaxColumns)
        assertFalse("Expected unannotated maxColumns = 6 to fail", maxColumnsViolations.isEmpty())
        assertTrue(
            "Expected maxColumns guidance, got: $maxColumnsViolations",
            maxColumnsViolations.any {
                it.contains("maxColumns = 6") &&
                    it.contains(TabletAdaptiveSizingGuardrailScanner.ALLOW_UNBOUNDED_ADAPTIVE_GRID_COMMENT)
            },
        )

        val goodAllowlisted =
            """
            @Composable
            fun GoodIconGrid(sections: List<CompactChromeAdaptiveGridSection<String>>) {
                // guardrail-allow-unbounded-adaptive-grid: 48dp icon-only emoji cells intentionally stay multi-column
                CompactChromeAdaptiveGrid(
                    sections = sections,
                    minCellSize = 48.dp,
                    maxColumns = 8,
                    collapseFontScale = null,
                ) { Text(it) }
                CompactChromeAdaptiveGrid(
                    sections = sections,
                    minCellSize = 112.dp,
                    maxColumns = 3,
                ) { Text(it) }
            }
            """.trimIndent()
        val goodViolations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("GoodIconGrid.kt", goodAllowlisted)
        assertTrue("Expected allowlisted icon grid and maxColumns <= 4 to pass, got: $goodViolations", goodViolations.isEmpty())
    }

    @Test
    fun scannerFlagsHardcoded840DpGridWidthClampWithResponsiveLazyTileGrid() {
        val source =
            """
            @Composable
            fun ClampedResponsiveGridScreen(items: List<String>) {
                ResponsiveScreenContainer(
                    modifier = Modifier.fillMaxSize(),
                    maxWidth = 840.dp,
                ) {
                    ResponsiveLazyTileGrid(minColumnWidth = 156.dp) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("ClampedResponsiveGridScreen.kt", source)
        assertFalse("Expected 840.dp clamp with ResponsiveLazyTileGrid to fail", violations.isEmpty())
        assertTrue(
            "Expected PanelContentWidthPolicy.WIDE_GRID guidance, got: $violations",
            violations.any { it.contains("PanelContentWidthPolicy.WIDE_GRID") },
        )
    }

    @Test
    fun scannerFlagsNamedContentLambdaInsideDialogAndSheet() {
        val source =
            """
            @Composable
            fun BadNamedContentDialog(items: List<String>, onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Named Content",
                    onDismissRequest = onDismiss,
                    scrollableBody = false,
                    content = {
                        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                            items(items) { Text(it) }
                        }
                    },
                )
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadNamedContentDialog.kt", source)
        assertFalse("Expected named content = { ... } lambda to be scanned", violations.isEmpty())
        assertTrue(
            "Expected adaptiveDialogListHeight guidance, got: $violations",
            violations.any { it.contains("LazyColumn") && it.contains("adaptiveDialogListHeight") },
        )
    }

    @Test
    fun scannerFlagsFixedHeightInThemedToolPanelAndHonorsPanelAllowComment() {
        val badSource =
            """
            @Composable
            fun BadToolPanel(items: List<String>, onClose: () -> Unit) {
                ThemedToolPanel(title = "Inspector", onClose = onClose) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadToolPanel.kt", badSource)
        assertFalse("Expected fixed heightIn inside ThemedToolPanel to fail", violations.isEmpty())
        assertTrue(
            "Expected panel allow marker guidance, got: $violations",
            violations.any { it.contains("ThemedToolPanel") && it.contains("guardrail-allow-fixed-panel-height:") },
        )

        val allowedSource =
            """
            @Composable
            fun AllowedToolPanel(onClose: () -> Unit) {
                ThemedToolPanel(title = "Inspector", onClose = onClose) {
                    ThemedSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            // guardrail-allow-fixed-panel-height: bounded preview card
                            .heightIn(max = 180.dp),
                    ) {
                        Text("Preview")
                    }
                }
            }
            """.trimIndent()

        val allowedViolations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("AllowedToolPanel.kt", allowedSource)
        assertTrue("Expected panel allow comment to pass, got: $allowedViolations", allowedViolations.isEmpty())
    }

    @Test
    fun scannerFlagsScrollableColumnBoundedContainerAndDropdownClamps() {
        val source =
            """
            @Composable
            fun BadScrollAndDropdown(expanded: Boolean, onDismiss: () -> Unit) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text("Scrollable")
                }
                ThemedDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = onDismiss,
                    modifier = Modifier.heightIn(max = 340.dp),
                ) {
                    Text("Item")
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadScrollAndDropdown.kt", source)
        assertTrue(
            "Expected scrollable Column violation, got: $violations",
            violations.any { it.contains("scrollable Column") },
        )
        assertTrue(
            "Expected ThemedDropdownMenu violation, got: $violations",
            violations.any { it.contains("ThemedDropdownMenu") },
        )
    }

    @Test
    fun scannerFlagsDefaultScrollableThemedDialogWithFixedHeightLazyList() {
        val source =
            """
            @Composable
            fun BadDefaultDialog(items: List<String>, onDismiss: () -> Unit) {
                ThemedDialog(
                    title = "Pick Terrain",
                    onDismissRequest = onDismiss,
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadDefaultDialog.kt", source)
        assertFalse("Expected default ThemedDialog with fixed-height LazyColumn to fail", violations.isEmpty())
        assertTrue(
            "Expected scrollableBody = false guidance, got: $violations",
            violations.any { it.contains("scrollableBody = false") && it.contains("adaptiveDialogListHeight") },
        )
    }

    @Test
    fun scannerResolvesHelpersAcrossFiles() {
        val hostFile =
            """
            @Composable
            fun HostPanel(items: List<String>, onClose: () -> Unit) {
                ThemedToolPanel(title = "Host", onClose = onClose) {
                    ExtractedPanelList(items = items)
                }
            }
            """.trimIndent()
        val helperFile =
            """
            @Composable
            internal fun ExtractedPanelList(items: List<String>) {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                    items(items) { Text(it) }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSources(
            mapOf(
                "HostPanel.kt" to hostFile,
                "ExtractedPanelList.kt" to helperFile,
            ),
        )
        assertFalse("Expected cross-file helper resolution to flag ExtractedPanelList", violations.isEmpty())
        assertTrue(
            "Expected cross-file helper attribution, got: $violations",
            violations.any { it.contains("ExtractedPanelList.kt") && it.contains("via ExtractedPanelList in ExtractedPanelList.kt") },
        )
    }

    @Test
    fun scannerAcceptsUnifiedScrollGuardAndRejectsElseBranchFixedCap() {
        val source =
            """
            @Composable
            fun UnifiedScrollCases(items: List<String>, unifiedScroll: Boolean, onDismiss: () -> Unit) {
                ThemedToolPanel(title = "Good", onClose = onDismiss) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(
                                if (unifiedScroll) {
                                    Modifier.heightIn(max = 360.dp)
                                } else {
                                    Modifier.weight(1f, fill = false)
                                },
                            ),
                    ) {
                        items(items) { Text(it) }
                    }
                }
                ThemedDialog(title = "Bad Else Branch", onDismissRequest = onDismiss, scrollableBody = false) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (unifiedScroll) Modifier else Modifier.heightIn(max = 380.dp)),
                    ) {
                        Text("Capped outside unifiedScroll")
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("UnifiedScrollCases.kt", source)
        assertTrue(
            "Expected only the else-branch fixed cap to be flagged, got: $violations",
            violations.size == 1 && violations.single().contains("Bad Else Branch").not() && violations.single().contains("Column"),
        )
    }

    @Test
    fun scannerFlagsUnconditionalWidePolicyOnSingleColumnContainers() {
        val source =
            """
            @Composable
            fun BadSingleColumnWideViews(items: List<String>, onClose: () -> Unit) {
                ResponsiveScreenContainer(widthPolicy = PanelContentWidthPolicy.WIDE_GRID) {
                    LazyColumn {
                        items(items) { Text(it) }
                    }
                }
                ResponsiveLazyColumn(widthPolicy = PanelContentWidthPolicy.WIDE_GRID) {
                    items(items) { Text(it) }
                }
                ThemedToolPanel(
                    title = "Area Search",
                    onClose = onClose,
                    widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
                ) {
                    LazyColumn {
                        items(items) { Text(it) }
                    }
                }
            }

            @Composable
            fun BadFullSpanOnlyGrid(items: List<String>) {
                val effectiveMaxWidth = effectiveResponsiveMaxWidth(
                    maxWidth = PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth,
                    lookMeasure = null,
                    widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
                )
                LazyVerticalGrid(
                    // guardrail-allow-unbounded-adaptive-grid: full-span-only fixture
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    modifier = Modifier.widthIn(max = effectiveMaxWidth),
                ) {
                    item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow {
                            items(items) { Text(it) }
                        }
                    }
                    items(items, span = { GridItemSpan(maxLineSpan) }) {
                        Text(it)
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("BadSingleColumnWideViews.kt", source)
        assertTrue(
            "Expected all 4 single-column wide containers to be flagged, got (${violations.size}): $violations",
            violations.size == 4 &&
                violations.any { it.contains("ResponsiveScreenContainer") && it.contains("WIDE_GRID") } &&
                violations.any { it.contains("ResponsiveLazyColumn") && it.contains("WIDE_GRID") } &&
                violations.any { it.contains("ThemedToolPanel") && it.contains("FULL_WORKSPACE") } &&
                violations.any { it.contains("effectiveResponsiveMaxWidth") && it.contains("WIDE_GRID") } &&
                violations.all { it.contains(TabletAdaptiveSizingGuardrailScanner.ALLOW_WIDE_SINGLE_COLUMN_COMMENT) },
        )
    }

    @Test
    fun scannerAcceptsConditionalReadingFallbackTwoPaneGridsAndAllowComment() {
        val source =
            """
            @Composable
            fun GoodWideAndSingleColumnCases(
                items: List<String>,
                isGrid: Boolean,
                useTwoPane: Boolean,
            ) {
                ResponsiveScreenContainer(
                    widthPolicy = if (isGrid) PanelContentWidthPolicy.WIDE_GRID else PanelContentWidthPolicy.READING,
                ) {
                    LazyColumn {
                        items(items) { Text(it) }
                    }
                }
                ResponsiveScreenContainer(
                    widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
                ) {
                    val isTwoPaneActive = useTwoPane
                    if (isTwoPaneActive) {
                        Row {
                            LazyColumn { items(items) { Text(it) } }
                            Text("Detail")
                        }
                    }
                }
                ResponsiveScreenContainer(
                    // guardrail-allow-wide-single-column: intentional wide table layout
                    widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
                ) {
                    LazyColumn {
                        items(items) { Text(it) }
                    }
                }
            }
            """.trimIndent()

        val violations = TabletAdaptiveSizingGuardrailScanner.scanUiSource("GoodWideAndSingleColumnCases.kt", source)
        assertTrue(
            "Expected conditional READING fallback, two-pane split, and allowlisted single-column wide containers to pass, got: $violations",
            violations.isEmpty(),
        )
    }
}
