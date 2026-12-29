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
}
