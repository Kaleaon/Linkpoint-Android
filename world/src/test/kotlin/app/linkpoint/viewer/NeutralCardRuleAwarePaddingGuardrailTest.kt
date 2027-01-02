package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that neutral `ThemedSurface(role = ThemedSurfaceRole.CARD)`
 * blocks across all UI source roots do not hardcode horizontal `cardPadding` or `screenPadding`
 * without rule-aware padding helpers (`ThemedCard`, `resolveThemedCardRuleAwareHorizontalPadding`,
 * or `resolveThemedCardContentPadding`).
 */
class NeutralCardRuleAwarePaddingGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsNeutralCardRuleAwarePaddingGuardrail() {
        val report = NeutralCardRuleAwarePaddingGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsNeutralCardWithHardcodedCardOrScreenPaddingAndEmptyOptOut() {
        val neutralBodyPadding =
            """
            @Composable
            fun PaymentSummaryCard() {
                val cs = MaterialTheme.colorScheme
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(
                            horizontal = LocalLinkpointDensity.current.screenPadding,
                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                        ),
                    ) {
                        Text("Summary")
                    }
                }
            }
            """.trimIndent()

        val defaultColorContentPadding =
            """
            @Composable
            fun DefaultCardWithContentPadding() {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    contentPadding = PaddingValues(LocalLinkpointDensity.current.cardPadding),
                ) {
                    Text("Body")
                }
            }
            """.trimIndent()

        val emptyOptOut =
            """
            @Composable
            fun UndocumentedCard() {
                val cs = MaterialTheme.colorScheme
                // guardrail-allow-hardcoded-card-padding:
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerHigh,
                ) {
                    Row(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Banner")
                    }
                }
            }
            """.trimIndent()

        val bodyViolations = NeutralCardRuleAwarePaddingGuardrailScanner.scanUiSource(
            "PaymentSummaryCard.kt",
            neutralBodyPadding,
        )
        val cpViolations = NeutralCardRuleAwarePaddingGuardrailScanner.scanUiSource(
            "DefaultCardWithContentPadding.kt",
            defaultColorContentPadding,
        )
        val emptyOptOutViolations = NeutralCardRuleAwarePaddingGuardrailScanner.scanUiSource(
            "UndocumentedCard.kt",
            emptyOptOut,
        )

        assertEquals("Expected neutral body padding to be flagged", 1, bodyViolations.size)
        assertTrue(bodyViolations.single().contains("ThemedCard"))
        assertEquals("Expected default-color contentPadding to be flagged", 1, cpViolations.size)
        assertFalse("Expected empty opt-out reason to still be flagged", emptyOptOutViolations.isEmpty())
    }

    @Test
    fun scannerAcceptsThemedCardRuleAwareHelpersSemanticFillsNonCardRolesAndDocumentedOptOuts() {
        val cleanSource =
            """
            @Composable
            fun CleanCards() {
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val density = look.densityTokens

                ThemedCard(
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Uses ThemedCard")
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerHigh,
                    borderColor = cs.error,
                    modifier = Modifier.padding(horizontal = density.screenPadding),
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = look,
                                defaultHorizontal = density.screenPadding,
                            ),
                            vertical = density.menuItemVerticalPadding,
                        ),
                    ) {
                        Text("Rule-aware row")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.errorContainer,
                ) {
                    Column(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Semantic error fill keeps full padding")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.secondaryContainer,
                ) {
                    Column(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Semantic secondary fill keeps full padding")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerLow,
                ) {
                    Column(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Non-card role")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    allowNeutralCardFillNormalization = false,
                ) {
                    Column(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Explicitly opts out of neutral normalization")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                ) {
                    Column(modifier = Modifier.padding(vertical = density.cardPadding)) {
                        Text("Vertical-only padding")
                    }
                }

                // guardrail-allow-hardcoded-card-padding: preview swatch requires symmetric inset
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerHigh,
                ) {
                    Box(modifier = Modifier.padding(density.cardPadding)) {
                        Text("Documented opt-out")
                    }
                }
            }
            """.trimIndent()

        val violations = NeutralCardRuleAwarePaddingGuardrailScanner.scanUiSource("CleanCards.kt", cleanSource)
        assertTrue("Expected clean usages to pass, got: $violations", violations.isEmpty())
    }
}
