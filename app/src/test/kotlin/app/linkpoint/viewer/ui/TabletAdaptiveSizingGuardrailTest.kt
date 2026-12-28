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
    fun scannerAcceptsAdaptiveHelpersWideGridPolicyAndAllowlistComments() {
        val goodSource =
            """
            @Composable
            fun GoodAdaptiveScreen(items: List<String>, isGrid: Boolean, onDismiss: () -> Unit) {
                ResponsiveScreenContainer(
                    widthPolicy = if (isGrid) PanelContentWidthPolicy.WIDE_GRID else PanelContentWidthPolicy.READING,
                    maxWidth = if (isGrid) PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth else 840.dp,
                ) {
                    LazyVerticalGrid(columns = GridCells.Adaptive(minSize = 156.dp)) {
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
}
