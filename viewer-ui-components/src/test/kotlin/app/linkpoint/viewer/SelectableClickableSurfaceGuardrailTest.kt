package app.linkpoint.viewer

import app.linkpoint.core.SelectableClickableSurfaceScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

/**
 * CI static guardrail preventing clickable `ThemedSurface(onClick = ...)` and
 * `ThemedClickableSurface(...)` call sites across all manifest UI source roots from branching
 * surface/border/content styling on selection or expanded state without passing `selected = ...`.
 */
class SelectableClickableSurfaceGuardrailTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)

    @Test
    fun noUnannotatedSelectableClickableSurfacesInManifestUiModules() {
        val violations = SelectableClickableSurfaceScanner.scanManifestUiModules()

        assertTrue(
            "Clickable ThemedSurface / ThemedClickableSurface calls branch on selection or expanded " +
                "state without passing selected = ... (leaving Skeuomorph bevels raised when active):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsMissingSelectedAndAllowsProperlyWiredNonClickableAndAllowlistedCases() {
        val sample =
            """
            package app.linkpoint.viewer.ui

            @Composable
            fun BadSelectableSurface(isSelected: Boolean) {
                ThemedSurface(
                    onClick = {},
                    containerColor = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
                    borderColor = if (isSelected) cs.primary else null,
                ) {
                    Text("Bad")
                }
            }

            @Composable
            fun BadExpandableClickableSurface(expanded: Boolean) {
                ThemedClickableSurface(
                    onClick = {},
                    border = resolveBorder(expanded = expanded),
                ) {
                    Text("Bad dropdown")
                }
            }

            @Composable
            fun GoodSelectableSurface(isSelected: Boolean) {
                ThemedSurface(
                    onClick = {},
                    selected = isSelected,
                    containerColor = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
                ) {
                    Text("Good")
                }
            }

            @Composable
            fun GoodExpandableClickableSurface(expanded: Boolean) {
                ThemedClickableSurface(
                    onClick = {},
                    selected = expanded,
                    color = if (expanded) cs.secondaryContainer else cs.surfaceContainer,
                ) {
                    Text("Good dropdown")
                }
            }

            @Composable
            fun NonClickableSelectedCard(isSelected: Boolean) {
                ThemedSurface(
                    containerColor = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
                ) {
                    Text("Read-only badge")
                }
            }

            @Composable
            fun PlainActionCard(hasError: Boolean) {
                ThemedSurface(
                    onClick = {},
                    containerColor = if (hasError) cs.errorContainer else cs.surfaceContainerLow,
                ) {
                    Text("Action card")
                }
            }

            @Composable
            fun CommentsAndStringsOnly() {
                // ThemedSurface(onClick = {}, containerColor = if (isSelected) a else b)
                val doc = "ThemedClickableSurface(onClick = {}, color = if (expanded) a else b)"
            }
            """.trimIndent()

        val violations = SelectableClickableSurfaceScanner.scanSource("SampleSelectable.kt", sample)
        assertEquals("Expected exactly 2 synthetic violations, got: $violations", 2, violations.size)
        assertEquals("ThemedSurface", violations[0].surfaceName)
        assertEquals(listOf("containerColor", "borderColor"), violations[0].styledArgs)
        assertEquals("ThemedClickableSurface", violations[1].surfaceName)
        assertEquals(listOf("border"), violations[1].styledArgs)

        val allowlistedViolations = SelectableClickableSurfaceScanner.scanSource(
            filePath = "viewer-ui-components/src/main/kotlin/app/linkpoint/viewer/ui/components/SampleSelectable.kt",
            source = sample,
            allowlist = setOf("SampleSelectable.kt"),
        )
        assertTrue(
            "Allowlisted file must not be flagged",
            allowlistedViolations.isEmpty(),
        )
    }
}
