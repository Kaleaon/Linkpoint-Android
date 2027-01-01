package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.StatelessActionChipGuardrailScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that production UI sources never pass hardcoded
 * `selected = false` literals to [app.linkpoint.viewer.ui.components.ThemedChip] or
 * [app.linkpoint.viewer.ui.components.ThemedHudChip] (WCAG 2.2 SC 4.1.2).
 */
class StatelessActionChipGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsStatelessActionChipGuardrail() {
        val report = StatelessActionChipGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsHardcodedSelectedFalseOnThemedChipAndThemedHudChip() {
        val composableChip =
            """
            @Composable
            fun BadActionChip() {
                ThemedChip(
                    selected = false,
                    onClick = {},
                    label = { Text("Reset") },
                )
            }
            """.trimIndent()

        val stringChip =
            """
            @Composable
            fun BadStringActionChip() {
                ThemedChip(
                    label = "Previous day",
                    selected = false,
                    onClick = {},
                )
            }
            """.trimIndent()

        val hudChip =
            """
            @Composable
            fun BadHudActionChip() {
                ThemedHudChip(
                    label = "Front",
                    selected = false,
                    onClick = {},
                )
            }
            """.trimIndent()

        val composableViolations = StatelessActionChipGuardrailScanner.scanUiSource("BadActionChip.kt", composableChip)
        val stringViolations = StatelessActionChipGuardrailScanner.scanUiSource("BadStringActionChip.kt", stringChip)
        val hudViolations = StatelessActionChipGuardrailScanner.scanUiSource("BadHudActionChip.kt", hudChip)

        assertFalse("Expected ThemedChip(selected = false, ...) to be flagged", composableViolations.isEmpty())
        assertTrue(
            "Expected ThemedActionChip guidance, got: $composableViolations",
            composableViolations.single().contains("ThemedActionChip"),
        )
        assertFalse("Expected string-label ThemedChip(selected = false, ...) to be flagged", stringViolations.isEmpty())
        assertFalse("Expected ThemedHudChip(selected = false, ...) to be flagged", hudViolations.isEmpty())
        assertTrue(
            "Expected ThemedHudActionChip guidance, got: $hudViolations",
            hudViolations.single().contains("ThemedHudActionChip"),
        )
    }

    @Test
    fun scannerAcceptsStatelessActionChipsDynamicSelectionRadioRoleAndComments() {
        val cleanSource =
            """
            @Composable
            fun GoodChips(isSelected: Boolean) {
                // ThemedChip(selected = false, onClick = {}, label = { Text("Commented") })
                val note = "ThemedHudChip(label = \"Doc\", selected = false, onClick = {})"
                ThemedActionChip(
                    onClick = {},
                    label = { Text(note) },
                )
                ThemedHudActionChip(
                    label = "Front",
                    onClick = {},
                )
                ThemedChip(
                    selected = isSelected,
                    onClick = {},
                    label = { Text("Dynamic") },
                )
                ThemedHudChip(
                    label = "Orbit",
                    selected = isSelected,
                    onClick = {},
                )
                ThemedChip(
                    selected = false,
                    role = Role.RadioButton,
                    onClick = {},
                    label = { Text("All") },
                )
                ThemedChip(
                    onClick = {},
                    label = {
                        OtherComposable(selected = false)
                    },
                )
            }
            """.trimIndent()

        val violations = StatelessActionChipGuardrailScanner.scanUiSource("GoodChips.kt", cleanSource)
        assertTrue("Expected clean chip usages to pass, got: $violations", violations.isEmpty())
    }
}
