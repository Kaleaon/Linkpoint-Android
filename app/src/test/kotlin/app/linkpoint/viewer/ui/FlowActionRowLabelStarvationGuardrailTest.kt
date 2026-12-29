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
    fun scannerAcceptsSafeFillMaxWidthFalseWeightedAndNonRowUsages() {
        val inlineFillMaxWidthFalse =
            """
            @Composable
            fun GoodInlineRow() {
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

        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodInlineRow.kt", inlineFillMaxWidthFalse).isEmpty())
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodWeightedFlowRow.kt", weightedSelf).isEmpty())
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodColumnStacked.kt", columnStacked).isEmpty())
        assertTrue(
            FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodNestedColumnInsideRow.kt", nestedColumnInsideRow).isEmpty(),
        )
        assertTrue(FlowActionRowLabelStarvationGuardrailScanner.scanUiSource("GoodUnweightedRow.kt", unweightedRowSiblings).isEmpty())
    }
}
