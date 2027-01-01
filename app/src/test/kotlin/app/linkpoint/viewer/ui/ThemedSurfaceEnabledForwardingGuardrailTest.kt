package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ThemedSurfaceEnabledForwardingGuardrailScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that composables accepting `enabled: Boolean` forward
 * `enabled` into [app.linkpoint.viewer.ui.components.ThemedSurface] and
 * `Modifier.roundedTactileBevel` calls so disabled Skeuomorph controls render dimmed bevels.
 */
class ThemedSurfaceEnabledForwardingGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsThemedSurfaceEnabledForwardingGuardrail() {
        val report = ThemedSurfaceEnabledForwardingGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsMissingEnabledOnThemedSurfaceAndRoundedTactileBevel() {
        val missingSurfaceEnabled =
            """
            @Composable
            fun LockedCard(enabled: Boolean) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedButton(enabled = enabled, onClick = {}) { Text("Apply") }
                }
            }
            """.trimIndent()

        val missingBevelEnabled =
            """
            @Composable
            fun SubmitButton(enabled: Boolean) {
                Box(
                    modifier = Modifier.roundedTactileBevel(
                        cornerRadius = 8.dp,
                        raised = true,
                    ),
                )
            }
            """.trimIndent()

        val emptyOptOutReason =
            """
            @Composable
            fun UndocumentedOptOut(enabled: Boolean) {
                // guardrail-allow-unforwarded-enabled:
                ThemedSurface(role = ThemedSurfaceRole.TILE) {}
            }
            """.trimIndent()

        val surfaceViolations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource(
            "LockedCard.kt",
            missingSurfaceEnabled,
        )
        val bevelViolations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource(
            "SubmitButton.kt",
            missingBevelEnabled,
        )
        val emptyOptOutViolations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource(
            "UndocumentedOptOut.kt",
            emptyOptOutReason,
        )

        assertEquals("Expected missing ThemedSurface enabled to be flagged", 1, surfaceViolations.size)
        assertTrue(
            "Expected ThemedSurface guidance, got: $surfaceViolations",
            surfaceViolations.single().contains("ThemedSurface"),
        )
        assertEquals("Expected missing roundedTactileBevel enabled to be flagged", 1, bevelViolations.size)
        assertTrue(
            "Expected roundedTactileBevel guidance, got: $bevelViolations",
            bevelViolations.single().contains("roundedTactileBevel"),
        )
        assertFalse("Expected empty opt-out reason to still be flagged", emptyOptOutViolations.isEmpty())
    }

    @Test
    fun scannerAcceptsForwardedEnabledDecorativeSwatchesDocumentedOptOutsAndNonEnabledComposables() {
        val cleanSource =
            """
            @Composable
            fun GoodWrapper(enabled: Boolean) {
                // ThemedSurface(role = ThemedSurfaceRole.CARD) {}
                val doc = "Modifier.roundedTactileBevel(cornerRadius = 4.dp)"
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    enabled = enabled,
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        applySurfaceTreatment = false,
                    ) {}
                    // guardrail-allow-unforwarded-enabled: informational warning banner
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                    ) {
                        Box(
                            modifier = Modifier.roundedTactileBevel(
                                cornerRadius = 6.dp,
                                enabled = enabled,
                            ),
                        ) {
                            Text(doc)
                        }
                    }
                }
            }

            @Composable
            fun StaticContainer() {
                ThemedSurface(role = ThemedSurfaceRole.CARD) {
                    Box(modifier = Modifier.roundedTactileBevel(cornerRadius = 8.dp))
                }
            }
            """.trimIndent()

        val violations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource("GoodWrapper.kt", cleanSource)
        assertTrue("Expected clean usages to pass, got: $violations", violations.isEmpty())
    }
}
