package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ThemedAccordionNestedCardScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Structural source-contract guardrail ensuring no non-test `ThemedAccordionSection` body
 * directly nests a default-ruled `ThemedCard` or `ThemedSurface(role = ThemedSurfaceRole.CARD)`
 * wrapper, or calls a standalone-reused card helper without `embeddedInAccordion = true`.
 */
class ThemedAccordionNestedCardGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noNestedRuledCardsInsideAccordionBodiesAcrossManifestUiModules() {
        val violations = ThemedAccordionNestedCardScanner.scanManifestUiModules()

        assertTrue(
            "Nested ruled card wrappers found inside ThemedAccordionSection bodies. " +
                "Use ThemedAccordionBodyContainer or pass embeddedInAccordion = true:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsNestedRuledCardsAndAllowsAccordionBodyContainerBorderlessAndEmbeddedHelpers() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun PoseStandControlCard(host: Any, tagPrefix: String, embeddedInAccordion: Boolean = false) {
                if (embeddedInAccordion) {
                    ThemedAccordionBodyContainer { }
                } else {
                    ThemedCard { }
                }
            }
            @Composable
            fun BadAccordionBodies() {
                ThemedAccordionSection(title = "Bad 1", expanded = true, onToggle = {}) {
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Text("Double rule")
                    }
                }
                ThemedAccordionSection(title = "Bad 2", expanded = true, onToggle = {}) {
                    ThemedSurface(role = ThemedSurfaceRole.CARD, modifier = Modifier.fillMaxWidth()) {
                        Text("Double rule surface")
                    }
                }
                ThemedAccordionSection(title = "Bad 3", expanded = true, onToggle = {}) {
                    PoseStandControlCard(host = host, tagPrefix = "test")
                }
            }
            @Composable
            fun GoodAccordionBodies() {
                ThemedAccordionSection(title = "Good 1", expanded = true, onToggle = {}) {
                    ThemedAccordionBodyContainer(modifier = Modifier.fillMaxWidth()) { contentPadding ->
                        Text("Flat under Press/Swiss", modifier = Modifier.padding(contentPadding))
                    }
                }
                ThemedAccordionSection(title = "Good 2", expanded = true, onToggle = {}) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = true,
                    ) {
                        Text("Explicit borderless")
                    }
                    ThemedSurface(role = ThemedSurfaceRole.TILE) {
                        Text("Compact tile surface")
                    }
                    PoseStandControlCard(host = host, tagPrefix = "test", embeddedInAccordion = true)
                }
            }
            @Composable
            fun StandaloneOutsideAccordion() {
                ThemedCard(modifier = Modifier.fillMaxWidth()) { Text("Standalone card") }
                PoseStandControlCard(host = host, tagPrefix = "standalone")
                // ThemedAccordionSection(title = "Comment", expanded = true, onToggle = {}) { ThemedCard {} }
                val doc = "ThemedAccordionSection(title = \"Str\", expanded = true, onToggle = {}) { ThemedCard {} }"
            }
            """.trimIndent()

        val violations = ThemedAccordionNestedCardScanner.scanSource("SampleAccordion.kt", sample)
        assertEquals(3, violations.size)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.DIRECT_THEMED_CARD, violations[0].kind)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.DIRECT_THEMED_SURFACE_CARD, violations[1].kind)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.SHARED_CARD_MISSING_EMBEDDED_FLAG, violations[2].kind)
    }

    @Test
    fun scannerFlagsOmittedRoleThemedSurfaceUnlessBorderless() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun AccordionWithOmittedRoleSurfaces() {
                ThemedAccordionSection(title = "Omitted Role", expanded = true, onToggle = {}) {
                    ThemedSurface(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = cs.surfaceContainerLow,
                    ) {
                        Text("Defaults to ThemedSurfaceRole.CARD")
                    }
                    ThemedSurface(
                        modifier = Modifier.fillMaxWidth(),
                        useDefaultBorder = false,
                    ) {
                        Text("Explicitly borderless omitted-role surface")
                    }
                }
            }
            """.trimIndent()

        val violations = ThemedAccordionNestedCardScanner.scanSource("OmittedRoleSample.kt", sample)
        assertEquals(1, violations.size)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.DIRECT_THEMED_SURFACE_CARD, violations[0].kind)
    }

    @Test
    fun scannerDiscoversCardHelpersViaTwoPassScanAcrossFiles() {
        val helperSource =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun TelemetrySummaryBlock() {
                ThemedSurface(modifier = Modifier.fillMaxWidth()) {
                    Text("Omitted-role card helper")
                }
            }
            @Composable
            fun DualModeStatusBlock(embeddedInAccordion: Boolean = false) {
                if (embeddedInAccordion) {
                    ThemedAccordionBodyContainer { Text("Flat") }
                } else {
                    ThemedCard { Text("Boxed") }
                }
            }
            @Composable
            fun AlreadyMigratedAccordionHelper() {
                ThemedAccordionBodyContainer(modifier = Modifier.fillMaxWidth()) { _ ->
                    Text("Safe helper")
                }
            }
            """.trimIndent()
        val consumerSource =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun SettingsScreen() {
                ThemedAccordionSection(title = "Engine", expanded = true, onToggle = {}) {
                    TelemetrySummaryBlock()
                    DualModeStatusBlock()
                    DualModeStatusBlock(embeddedInAccordion = true)
                    AlreadyMigratedAccordionHelper()
                }
            }
            """.trimIndent()

        val violations = ThemedAccordionNestedCardScanner.scanSources(
            mapOf(
                "Helpers.kt" to helperSource,
                "SettingsScreen.kt" to consumerSource,
            ),
        )
        assertEquals(2, violations.size)
        assertTrue(
            violations.all { it.kind == ThemedAccordionNestedCardScanner.ViolationKind.SHARED_CARD_MISSING_EMBEDDED_FLAG },
        )
        assertTrue(violations.any { it.line.contains("TelemetrySummaryBlock") })
        assertTrue(violations.any { it.line.contains("DualModeStatusBlock") })
    }

    @Test
    fun scannerFlagsFullWidthTileCardsAndExemptsCompactTileSwatches() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun FullWidthTileHelper() {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Full-width tile card")
                }
            }
            @Composable
            fun GelSwatchPill() {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    modifier = Modifier.size(26.dp),
                ) {
                    Box(Modifier.size(20.dp))
                }
            }
            @Composable
            fun StudioLightRigAccordion() {
                ThemedAccordionSection(title = "Studio Light Rig", expanded = true, onToggle = {}) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Direct full-width tile")
                    }
                    FullWidthTileHelper()
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        modifier = Modifier.size(30.dp),
                    ) {
                        Box(Modifier.size(24.dp))
                    }
                    GelSwatchPill()
                }
            }
            """.trimIndent()

        val violations = ThemedAccordionNestedCardScanner.scanSource("TileSample.kt", sample)
        assertEquals(2, violations.size)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.DIRECT_THEMED_SURFACE_CARD, violations[0].kind)
        assertEquals(ThemedAccordionNestedCardScanner.ViolationKind.SHARED_CARD_MISSING_EMBEDDED_FLAG, violations[1].kind)
        assertTrue(violations[1].line.contains("FullWidthTileHelper"))
    }
}
