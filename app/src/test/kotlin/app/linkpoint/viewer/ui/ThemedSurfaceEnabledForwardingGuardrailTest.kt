package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.ThemedSurfaceEnabledForwardingGuardrailScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that `@Composable` wrappers accepting `enabled: Boolean`
 * forward `enabled` into [app.linkpoint.viewer.ui.components.ThemedSurface] and
 * `Modifier.roundedTactileBevel` calls unless explicitly decorative (`applySurfaceTreatment = false`)
 * or opted out with `// guardrail-allow-unforwarded-enabled: <reason>`.
 */
class ThemedSurfaceEnabledForwardingGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsThemedSurfaceEnabledForwardingGuardrail() {
        assertTrue(BuildConfig.APPLICATION_ID.isNotBlank())
        val report = ThemedSurfaceEnabledForwardingGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsMissingEnabledOnThemedSurfaceAndRoundedTactileBevel() {
        val missingSurfaceEnabled =
            """
            @Composable
            fun BadCard(enabled: Boolean) {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainer,
                ) {
                    ThemedButton(enabled = enabled, onClick = {}) {}
                }
            }
            """.trimIndent()

        val missingBevelEnabled =
            """
            @Composable
            fun BadBevelButton(enabled: Boolean = true) {
                Box(
                    modifier = Modifier.roundedTactileBevel(
                        raised = true,
                        drawRim = false,
                    ),
                )
            }
            """.trimIndent()

        val surfaceViolations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource(
            "BadCard.kt",
            missingSurfaceEnabled,
        )
        val bevelViolations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource(
            "BadBevelButton.kt",
            missingBevelEnabled,
        )

        assertEquals("Expected single ThemedSurface violation, got: $surfaceViolations", 1, surfaceViolations.size)
        assertTrue(
            "Expected violation to mention ThemedSurface and BadCard, got: $surfaceViolations",
            surfaceViolations.single().contains("ThemedSurface") && surfaceViolations.single().contains("BadCard"),
        )
        assertEquals("Expected single roundedTactileBevel violation, got: $bevelViolations", 1, bevelViolations.size)
        assertTrue(
            "Expected violation to mention roundedTactileBevel and BadBevelButton, got: $bevelViolations",
            bevelViolations.single().contains("roundedTactileBevel") &&
                bevelViolations.single().contains("BadBevelButton"),
        )
    }

    @Test
    fun scannerAcceptsForwardedEnabledDecorativeSwatchesOptOutCommentsAndNonEnabledComposables() {
        val cleanSource =
            """
            @Composable
            fun StaticContainer() {
                ThemedSurface(role = ThemedSurfaceRole.CARD) {
                    Text("Static")
                }
            }

            @Composable
            fun GoodWrapper(enabled: Boolean) {
                // ThemedSurface(role = ThemedSurfaceRole.CARD) {}
                val doc = "Modifier.roundedTactileBevel(raised = true)"
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    enabled = enabled,
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = Color.Red,
                        applySurfaceTreatment = false,
                    ) {}
                    // guardrail-allow-unforwarded-enabled: decorative status banner stays full-strength
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = Color.Blue,
                    ) {
                        Text(doc)
                    }
                    Box(
                        modifier = Modifier.roundedTactileBevel(
                            raised = true,
                            enabled = enabled,
                        ),
                    )
                }
            }
            """.trimIndent()

        val violations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource("GoodWrapper.kt", cleanSource)
        assertTrue("Expected clean usages to pass, got: $violations", violations.isEmpty())
    }

    @Test
    fun scannerRejectsOptOutCommentWithoutReason() {
        val blankReasonSource =
            """
            @Composable
            fun BlankReason(enabled: Boolean) {
                // guardrail-allow-unforwarded-enabled:
                ThemedSurface(role = ThemedSurfaceRole.CARD) {}
            }
            """.trimIndent()

        val violations = ThemedSurfaceEnabledForwardingGuardrailScanner.scanUiSource("BlankReason.kt", blankReasonSource)
        assertFalse("Expected blank opt-out reason to be rejected", violations.isEmpty())
    }
}
