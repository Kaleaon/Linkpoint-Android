package app.linkpoint.viewer

import app.linkpoint.core.KotlinSourceMasking
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.ui.ThemedAccordionHeaderGuardrailScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Structural source-contract guardrail ensuring non-test composables across manifest UI modules
 * do not hand-roll collapsible accordion headers pairing `LinkpointIcons.Nav.ExpandLess` and
 * `LinkpointIcons.Nav.ExpandMore` with raw `Text` outside `ThemedAccordionSection` or
 * `ThemedAccordionHeader`.
 */
class ThemedAccordionHeaderGuardrailTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun noHandRolledCollapsibleHeadersAcrossManifestUiModules() {
        val mainRoots = UiSourceRootManifest.resolveMainKotlinRoots()
        assertTrue(
            "Expected at least one main Kotlin root from ${UiSourceRootManifest.MANIFEST_REL_PATH}",
            mainRoots.isNotEmpty(),
        )
        val violations = ThemedAccordionHeaderGuardrailScanner.scanFiles(
            repoRelativeFiles = UiSourceRootManifest.listRepoRelativeMainKotlinFiles(),
            maskSource = KotlinSourceMasking::maskCommentsAndStrings,
        )

        assertTrue(
            "Hand-rolled collapsible headers found outside ThemedAccordionSection / ThemedAccordionHeader:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun noStaleExemptionsInAccordionHeaderGuardrailAllowlist() {
        val stale = ThemedAccordionHeaderGuardrailScanner.findStaleExemptions(
            repoRelativeFiles = UiSourceRootManifest.listRepoRelativeMainKotlinFiles(),
            maskSource = KotlinSourceMasking::maskCommentsAndStrings,
        )

        assertTrue(
            "Stale entries in ThemedAccordionHeaderGuardrailScanner.EXEMPT_NON_ACCORDION_FILES " +
                "(remove files that no longer hand-roll ExpandLess/ExpandMore + Text):\n" +
                stale.joinToString("\n"),
            stale.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsHandRolledCollapsibleHeadersAndAllowsCanonicalAccordionsAndButtonDisclosures() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun HandRolledAccordion(expanded: Boolean, onToggle: () -> Unit) {
                ThemedCard(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(text = "Particle Rate", style = MaterialTheme.typography.titleSmall)
                        Icon(
                            imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                            contentDescription = null,
                        )
                    }
                }
            }
            @Composable
            fun CanonicalAccordions(expanded: Boolean, onToggle: () -> Unit) {
                ThemedAccordionSection(
                    title = "Particle Rate",
                    expanded = expanded,
                    onToggle = onToggle,
                ) {
                    ThemedAccordionBodyContainer { contentPadding ->
                        Text("Body", modifier = Modifier.padding(contentPadding))
                    }
                }
                ThemedAccordionHeader(
                    title = "Appearance Diagnostics",
                    expanded = expanded,
                    onToggle = onToggle,
                )
            }
            @Composable
            fun ButtonDisclosure(expanded: Boolean, onToggle: () -> Unit) {
                ThemedButton(onClick = onToggle, variant = ThemedButtonVariant.TEXT) {
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                    )
                    Text("Show details")
                }
                ThemedIconButton(onClick = onToggle) {
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                    )
                }
                // if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore Text("comment")
            }
            """.trimIndent()

        val violations = ThemedAccordionHeaderGuardrailScanner.scanSource(
            filePath = "SampleHandRolledAccordion.kt",
            source = sample,
            maskSource = KotlinSourceMasking::maskCommentsAndStrings,
        )
        assertEquals(1, violations.size)
        assertEquals(8, violations.single().lineNumber)
    }
}
