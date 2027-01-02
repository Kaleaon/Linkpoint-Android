package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SpaceBetweenUnweightedLabelGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that `Arrangement.SpaceBetween` `Row`s pairing an
 * expandable label with a control, badge, or icon either migrate to [AdaptiveCompactEntityHeader]
 * or apply `Modifier.weight(1f)` on the expandable label.
 */
class SpaceBetweenUnweightedLabelGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsSpaceBetweenUnweightedLabelGuardrail() {
        val report = SpaceBetweenUnweightedLabelGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsUnweightedSpaceBetweenLabelAndButtonRow() {
        val source =
            """
            @Composable
            fun BadHeaderRow() {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Tap any key or controller button chip to rebind")
                    ThemedButton(onClick = {}) {
                        Text("Reset SL Defaults")
                    }
                }
            }
            """.trimIndent()

        val violations = SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("BadHeaderRow.kt", source)
        assertFalse(
            "Expected unweighted Arrangement.SpaceBetween label+button Row to be flagged",
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerFlagsUnweightedSpaceBetweenPaginationSwitchAndBadgeRows() {
        val unweightedPagination =
            """
            @Composable
            fun BadPaginationRow() {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedIconButton(onClick = {}) { Icon(LinkpointIcons.Nav.ChevronLeft, null) }
                    Text("Jan 1 - Jan 7", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ThemedIconButton(onClick = {}) { Icon(LinkpointIcons.Nav.ChevronRight, null) }
                }
            }
            """.trimIndent()

        val unweightedSwitch =
            """
            @Composable
            fun BadSwitchRow() {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("HUD Macros (3)")
                    Row {
                        Text("Show strip")
                        ThemedSwitch(checked = true, onCheckedChange = {})
                    }
                }
            }
            """.trimIndent()

        val unweightedBadge =
            """
            @Composable
            fun BadBadgeRow() {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    ThemedSectionTitle("Base Material")
                    ThemedSurface { Text("Override") }
                }
            }
            """.trimIndent()

        assertFalse(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("BadPaginationRow.kt", unweightedPagination).isEmpty())
        assertFalse(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("BadSwitchRow.kt", unweightedSwitch).isEmpty())
        assertFalse(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("BadBadgeRow.kt", unweightedBadge).isEmpty())
    }

    @Test
    fun scannerAllowsAdaptiveCompactEntityHeaderWeightedRowsAndBoxWithConstraintsWideBranch() {
        val adaptiveHeader =
            """
            @Composable
            fun GoodAdaptiveHeader() {
                AdaptiveCompactEntityHeader(
                    title = { Text("Base Material") },
                    trailing = { ThemedButton(onClick = {}) { Text("Manual UUID") } },
                )
            }
            """.trimIndent()

        val weightedRow =
            """
            @Composable
            fun GoodWeightedRow() {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Bedtime Wind-Down", modifier = Modifier.weight(1f))
                    Icon(LinkpointIcons.System.DarkMode, contentDescription = null)
                }
            }
            """.trimIndent()

        val guardedWideBranch =
            """
            @Composable
            fun GoodGuardedWideRow() {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    if (maxWidth >= 360.dp) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Title")
                            ThemedButton(onClick = {}) { Text("Action") }
                        }
                    } else {
                        Column {
                            Text("Title")
                            ThemedButton(onClick = {}) { Text("Action") }
                        }
                    }
                }
            }
            """.trimIndent()

        assertTrue(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("GoodAdaptiveHeader.kt", adaptiveHeader).isEmpty())
        assertTrue(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("GoodWeightedRow.kt", weightedRow).isEmpty())
        assertTrue(SpaceBetweenUnweightedLabelGuardrailScanner.scanUiSource("GoodGuardedWideRow.kt", guardedWideBranch).isEmpty())
    }
}
