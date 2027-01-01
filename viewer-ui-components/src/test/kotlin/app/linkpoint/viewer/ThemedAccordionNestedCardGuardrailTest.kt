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
                        Text("Tile surface")
                    }
                    PoseStandControlCard(host = host, tagPrefix = "test", embeddedInAccordion = true)
                    PbrColorCard(title = "Tint", r = 1f, g = 1f, b = 1f, enabled = true, onRChange = {}, onGChange = {}, onBChange = {}, onCommit = {}, testTagPrefix = "t", embeddedInAccordion = true)
                    BuildStudioUvCanvasCard(tagPrefix = "uv", textureId = null, uvTransform = state, enabled = true, materialEnv = env, onTransformChange = {}, embeddedInAccordion = true)
                    RadarModerationBar(headerText = "Mod", permissionHint = null, embeddedInAccordion = true) {}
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
}
