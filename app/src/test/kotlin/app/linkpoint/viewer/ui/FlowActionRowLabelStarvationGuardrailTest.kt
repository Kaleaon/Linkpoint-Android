package app.linkpoint.viewer.ui

import app.linkpoint.viewer.FlowActionRowLabelStarvationGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that unweighted [ThemedFlowActionRow] calls inside a
 * Compose `Row` beside a `Modifier.weight(...)` sibling always specify `fillMaxWidth = false` so
 * they never starve adjacent labels to `0.dp`.
 */
class FlowActionRowLabelStarvationGuardrailTest {

    @Test
    fun repositoryMeetsFlowActionRowLabelStarvationGuardrail() {
        val report = FlowActionRowLabelStarvationGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsUnweightedDefaultThemedFlowActionRowBesideWeightedSiblingInRow() {
        val source =
            """
            @Composable
            fun BadStepperRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Count",
                        modifier = Modifier.weight(1f),
                    )
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                    ) {
                        ThemedButton(onClick = {}) { Text("-") }
                        ThemedButton(onClick = {}) { Text("+") }
                    }
                }
            }
            """.trimIndent()

        val violations = FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadStepperRow.kt", source)
        assertFalse(
            "Expected unweighted default ThemedFlowActionRow beside weight(1f) inside Row to fail",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsParenlessAndExplicitFillMaxWidthTrueCallsBesideWeightedSiblingInRow() {
        val parenless =
            """
            @Composable
            fun BadParenlessRow() {
                Row {
                    Text("Label", modifier = Modifier.weight(1f))
                    ThemedFlowActionRow {
                        ThemedButton(onClick = {}) { Text("Go") }
                    }
                }
            }
            """.trimIndent()

        val explicitTrue =
            """
            @Composable
            fun BadExplicitTrueRow() {
                Row {
                    Text("Label", modifier = Modifier.weight(1f))
                    ThemedFlowActionRow(fillMaxWidth = true) {
                        ThemedButton(onClick = {}) { Text("Go") }
                    }
                }
            }
            """.trimIndent()

        val conditionalInRow =
            """
            @Composable
            fun BadConditionalRow(showActions: Boolean) {
                Row {
                    Text("Label", modifier = Modifier.weight(1f))
                    if (showActions) {
                        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                            ThemedButton(onClick = {}) { Text("Go") }
                        }
                    }
                }
            }
            """.trimIndent()

        assertFalse(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadParenlessRow.kt", parenless).isEmpty())
        assertFalse(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadExplicitTrueRow.kt", explicitTrue).isEmpty())
        assertFalse(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadConditionalRow.kt", conditionalInRow).isEmpty())
    }

    @Test
    fun scannerFlagsUnguardedFillMaxWidthFalseInsideRowAndSafeListItemTrailingContent() {
        val unguardedWeightedRow =
            """
            @Composable
            fun BadUnguardedFillMaxWidthFalseRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("Label", modifier = Modifier.weight(1f))
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        fillMaxWidth = false,
                    ) {
                        ThemedButton(onClick = {}) { Text("Action") }
                    }
                }
            }
            """.trimIndent()

        val unguardedUnweightedRow =
            """
            @Composable
            fun BadUnguardedChipsBesideBadgeRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    ThemedFlowActionRow(fillMaxWidth = false) {
                        ThemedChip(label = "PNG", selected = true, onClick = {})
                        ThemedChip(label = "TGA", selected = false, onClick = {})
                    }
                    Text("Full perms")
                }
            }
            """.trimIndent()

        val safeListItemTrailing =
            """
            @Composable
            fun BadSafeListItemTrailingFlowRow() {
                SafeListItem(
                    headlineContent = { Text("Sound Name") },
                    trailingContent = {
                        ThemedFlowActionRow(fillMaxWidth = false) {
                            ThemedButton(onClick = {}) { Text("Play") }
                            ThemedButton(onClick = {}) { Text("Restore") }
                        }
                    },
                )
            }
            """.trimIndent()

        assertFalse(
            "Expected unguarded fillMaxWidth = false beside weighted sibling in Row to fail",
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadUnguardedFillMaxWidthFalseRow.kt", unguardedWeightedRow).isEmpty(),
        )
        assertFalse(
            "Expected unguarded fillMaxWidth = false beside unweighted sibling in Row to fail",
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadUnguardedChipsBesideBadgeRow.kt", unguardedUnweightedRow).isEmpty(),
        )
        assertFalse(
            "Expected ThemedFlowActionRow inside SafeListItem.trailingContent to fail",
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("BadSafeListItemTrailingFlowRow.kt", safeListItemTrailing).isEmpty(),
        )
    }

    @Test
    fun scannerAcceptsGuardedWideBranchWeightedBottomContentAndNonRowUsages() {
        val guardedWideBranch =
            """
            @Composable
            fun GoodAdaptiveContentActionRow() {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isCompact = isCompactActionBarSpace(maxWidth, 1.0f)
                    if (!isCompact) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text("Label", modifier = Modifier.weight(1f))
                            ThemedFlowActionRow(
                                horizontalSpacing = 8.dp,
                                fillMaxWidth = false,
                            ) {
                                ThemedButton(onClick = {}) { Text("Action") }
                            }
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text("Label")
                            ThemedFlowActionRow(fillMaxWidth = true) {
                                ThemedButton(onClick = {}) { Text("Action") }
                            }
                        }
                    }
                }
            }
            """.trimIndent()

        val safeListItemBottomContent =
            """
            @Composable
            fun GoodSafeListItemBottomFlowRow() {
                SafeListItem(
                    headlineContent = { Text("Sound Name") },
                    bottomContent = {
                        ThemedFlowActionRow {
                            ThemedButton(onClick = {}) { Text("Play") }
                            ThemedButton(onClick = {}) { Text("Restore") }
                        }
                    },
                )
            }
            """.trimIndent()

        val weightedSelf =
            """
            @Composable
            fun GoodWeightedFlowRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    ThemedFlowActionRow(
                        modifier = Modifier.weight(1f),
                    ) {
                        ThemedButton(onClick = {}) { Text("Chip") }
                    }
                    ThemedButton(onClick = {}) { Text("Close") }
                }
            }
            """.trimIndent()

        val columnStacked =
            """
            @Composable
            fun GoodColumnStacked() {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Label", modifier = Modifier.weight(1f))
                    ThemedFlowActionRow {
                        ThemedButton(onClick = {}) { Text("Action") }
                    }
                }
            }
            """.trimIndent()

        val nestedColumnInsideRow =
            """
            @Composable
            fun GoodNestedColumnInsideRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Label")
                        ThemedFlowActionRow {
                            ThemedButton(onClick = {}) { Text("Action") }
                        }
                    }
                    ThemedButton(onClick = {}) { Text("More") }
                }
            }
            """.trimIndent()

        val unweightedRowSiblings =
            """
            @Composable
            fun GoodUnweightedRow() {
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text("Badge")
                    ThemedFlowActionRow {
                        ThemedButton(onClick = {}) { Text("Action") }
                    }
                }
            }
            """.trimIndent()

        assertTrue(
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodAdaptiveContentActionRow.kt", guardedWideBranch).isEmpty(),
        )
        assertTrue(
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodSafeListItemBottomFlowRow.kt", safeListItemBottomContent).isEmpty(),
        )
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodWeightedFlowRow.kt", weightedSelf).isEmpty())
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodColumnStacked.kt", columnStacked).isEmpty())
        assertTrue(
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodNestedColumnInsideRow.kt", nestedColumnInsideRow).isEmpty(),
        )
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodUnweightedRow.kt", unweightedRowSiblings).isEmpty())
    }
}
