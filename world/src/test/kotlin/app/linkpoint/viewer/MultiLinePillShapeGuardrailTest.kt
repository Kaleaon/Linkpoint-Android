package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fast JVM static CI guardrail verifying that multi-line `Column` containers in
 * [app.linkpoint.viewer.ui.components.ThemedSurface] and
 * [app.linkpoint.viewer.ui.components.ThemedViewportOverlay] do not apply pill shapes
 * (`look.chipShape` or `look.badgeShape`), which clip two-line text under `M3_EXPRESSIVE`.
 */
class MultiLinePillShapeGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun repositoryMeetsMultiLinePillShapeGuardrail() {
        val report = MultiLinePillShapeGuardrailScanner.scanRepository()
        assertTrue(report.formatFailures(), report.isClean)
    }

    @Test
    fun scannerFlagsMultiLinePillContainersAndRejectsEmptyOptOutComments() {
        val surfaceChipColumn =
            """
            @Composable
            fun TelemetryTile() {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.chipShape,
                ) {
                    Column {
                        Text("SPEED")
                        Text("12.4 m/s")
                    }
                }
            }
            """.trimIndent()

        val viewportBadgeColumn =
            """
            @Composable
            fun BorderBanner() {
                ThemedViewportOverlay(
                    shape = LocalLinkpointLook.current.badgeShape,
                ) {
                    Row {
                        Column {
                            Text("Region Edge")
                            Text("14m ahead")
                        }
                    }
                }
            }
            """.trimIndent()

        val localAliasPillColumn =
            """
            @Composable
            fun AliasedPillTile() {
                val pillShape = look.chipShape
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = pillShape,
                ) {
                    Column {
                        Text("Line 1")
                        Text("Line 2")
                    }
                }
            }
            """.trimIndent()

        val emptyOptOutReason =
            """
            @Composable
            fun UndocumentedOptOut() {
                // guardrail-allow-multiline-pill-shape:
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.chipShape,
                ) {
                    Column {
                        Text("Line 1")
                        Text("Line 2")
                    }
                }
            }
            """.trimIndent()

        val surfaceViolations = MultiLinePillShapeGuardrailScanner.scanUiSource("TelemetryTile.kt", surfaceChipColumn)
        val viewportViolations = MultiLinePillShapeGuardrailScanner.scanUiSource("BorderBanner.kt", viewportBadgeColumn)
        val aliasViolations = MultiLinePillShapeGuardrailScanner.scanUiSource("AliasedPillTile.kt", localAliasPillColumn)
        val emptyOptOutViolations = MultiLinePillShapeGuardrailScanner.scanUiSource("UndocumentedOptOut.kt", emptyOptOutReason)

        assertEquals("Expected ThemedSurface with look.chipShape + Column to be flagged", 1, surfaceViolations.size)
        assertTrue(
            "Expected ThemedSurface guidance, got: $surfaceViolations",
            surfaceViolations.single().contains("ThemedSurface") && surfaceViolations.single().contains("look.tileShape"),
        )
        assertEquals("Expected ThemedViewportOverlay with badgeShape + Column to be flagged", 1, viewportViolations.size)
        assertTrue(
            "Expected ThemedViewportOverlay guidance, got: $viewportViolations",
            viewportViolations.single().contains("ThemedViewportOverlay"),
        )
        assertEquals("Expected local val pill-shape alias + Column to be flagged", 1, aliasViolations.size)
        assertFalse("Expected empty opt-out reason to still be flagged", emptyOptOutViolations.isEmpty())
    }

    @Test
    fun scannerAcceptsTileAndCardShapesConditionalMultiRowSwitchSingleLineChipsAndDocumentedOptOuts() {
        val cleanSource =
            """
            @Composable
            fun CleanCockpitSurfaces(isCompact: Boolean) {
                // ThemedSurface(shape = look.chipShape) { Column { Text("commented") } }
                val doc = "ThemedViewportOverlay(shape = look.badgeShape) { Column { Text(\"string\") } }"

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.tileShape,
                ) {
                    Column {
                        Text("SPEED")
                        Text("12.4 m/s")
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = look.cardShape,
                ) {
                    Column {
                        Text("Region Edge")
                        Text(doc)
                    }
                }

                val toggleShape = if (isCompact) look.chipShape else look.tileShape
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = toggleShape,
                ) {
                    if (isCompact) {
                        Row { Text("HUD") }
                    } else {
                        Column {
                            Text("HUD")
                            Text("Visible")
                        }
                    }
                }

                ThemedViewportOverlay(
                    shape = if (isCompact) look.chipShape else look.tileShape,
                ) {
                    Column { Text("Status") }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.chipShape,
                ) {
                    Row { Text("Single-line chip") }
                }

                // guardrail-allow-multiline-pill-shape: Column is only used for single-row alignment wrapper
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                ) {
                    Column { Text("Single-row opt-out") }
                }
            }
            """.trimIndent()

        val violations = MultiLinePillShapeGuardrailScanner.scanUiSource("CleanCockpitSurfaces.kt", cleanSource)
        assertTrue("Expected clean usages to pass, got: $violations", violations.isEmpty())
    }
}
