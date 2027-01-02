package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Compose Robolectric tests verifying that in `LayoutPacks.SKEUOMORPH`:
 * - Clickable `ThemedSurface` and `ThemedClickableSurface` invert from raised (`raised = true`)
 *   to recessed (`raised = false`) bevels when `selected = true`.
 * - `ThemedDropdownSelector` inverts from raised to recessed when `expanded = true`.
 * - Disabled clickable surfaces (`enabled = false`) attenuate their bevel (`enabled = false`)
 *   and reject clicks at the surface layer.
 */
@RunWith(RobolectricTestRunner::class)
class SkeuomorphSelectableSurfaceBevelComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun collectSubtreeRoundedBevels(tag: String): List<RoundedTactileBevelElement> {
        val rootNode = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val rootLayout = rootNode.layoutInfo
        val visited = LinkedHashSet<LayoutInfo>()
        fun collectUpToRoot(start: LayoutInfo?) {
            var current = start
            while (current != null && visited.add(current)) {
                if (current == rootLayout) break
                current = current.parentInfo
            }
        }
        fun walkSemantics(node: SemanticsNode) {
            collectUpToRoot(node.layoutInfo)
            node.children.forEach(::walkSemantics)
        }
        walkSemantics(rootNode)
        return visited.flatMap { it.getModifierInfo() }.mapNotNull { it.modifier as? RoundedTactileBevelElement }
    }

    @Test
    fun skeuomorphSelectableSurfacesInvertBevelPolarityWhenSelected() {
        var surfaceSelected by mutableStateOf(false)
        var clickableSelected by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedSurface(
                        onClick = { surfaceSelected = !surfaceSelected },
                        selected = surfaceSelected,
                        role = ThemedSurfaceRole.TILE,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("skeuo_selectable_surface"),
                    ) {
                        Text("Selectable Surface")
                    }
                    ThemedClickableSurface(
                        onClick = { clickableSelected = !clickableSelected },
                        selected = clickableSelected,
                        role = ThemedSurfaceRole.TILE,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("skeuo_selectable_clickable"),
                    ) {
                        Text("Selectable Clickable")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialSurfaceBevels = collectSubtreeRoundedBevels("skeuo_selectable_surface")
        assertTrue("Expected Skeuomorph bevel on ThemedSurface", initialSurfaceBevels.isNotEmpty())
        assertTrue("Unselected ThemedSurface must be raised", initialSurfaceBevels.all { it.raised })

        val initialClickableBevels = collectSubtreeRoundedBevels("skeuo_selectable_clickable")
        assertTrue("Expected Skeuomorph bevel on ThemedClickableSurface", initialClickableBevels.isNotEmpty())
        assertTrue("Unselected ThemedClickableSurface must be raised", initialClickableBevels.all { it.raised })

        val _ = composeRule.onNodeWithTag("skeuo_selectable_surface").performClick()
        val _ = composeRule.onNodeWithTag("skeuo_selectable_clickable").performClick()
        composeRule.waitForIdle()

        val selectedSurfaceBevels = collectSubtreeRoundedBevels("skeuo_selectable_surface")
        assertTrue("Expected Skeuomorph bevel on selected ThemedSurface", selectedSurfaceBevels.isNotEmpty())
        assertTrue("Selected ThemedSurface must be recessed (raised = false)", selectedSurfaceBevels.all { !it.raised })

        val selectedClickableBevels = collectSubtreeRoundedBevels("skeuo_selectable_clickable")
        assertTrue("Expected Skeuomorph bevel on selected ThemedClickableSurface", selectedClickableBevels.isNotEmpty())
        assertTrue("Selected ThemedClickableSurface must be recessed (raised = false)", selectedClickableBevels.all { !it.raised })
    }

    @Test
    fun skeuomorphThemedDropdownSelectorInvertsBevelWhenExpanded() {
        var expanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedDropdownSelector(
                        label = "Category",
                        selectedValue = "Harassment",
                        expanded = expanded,
                        onExpandedChange = { expanded = it },
                        modifier = Modifier.testTag("skeuo_dropdown_trigger"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Harassment") },
                            onClick = { expanded = false },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val collapsedBevels = collectSubtreeRoundedBevels("skeuo_dropdown_trigger")
        assertTrue("Expected Skeuomorph bevel on collapsed ThemedDropdownSelector", collapsedBevels.isNotEmpty())
        assertTrue("Collapsed ThemedDropdownSelector must be raised", collapsedBevels.all { it.raised })

        val _ = composeRule.onNodeWithTag("skeuo_dropdown_trigger").performClick()
        composeRule.waitForIdle()
        assertTrue("Dropdown should be expanded after clicking trigger", expanded)

        val expandedBevels = collectSubtreeRoundedBevels("skeuo_dropdown_trigger")
        assertTrue("Expected Skeuomorph bevel on expanded ThemedDropdownSelector", expandedBevels.isNotEmpty())
        assertTrue("Expanded ThemedDropdownSelector must be recessed (raised = false)", expandedBevels.all { !it.raised })
    }

    @Test
    fun skeuomorphDisabledSelectableSurfaceAttenuatesBevelAndRejectsClicks() {
        var clicks by mutableIntStateOf(0)
        var locked by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ThemedSurface(
                    onClick = { clicks++ },
                    enabled = !locked,
                    selected = true,
                    role = ThemedSurfaceRole.TILE,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("skeuo_locked_target_chip"),
                ) {
                    Text("Target Chip")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skeuo_locked_target_chip").assertIsNotEnabled()
        val lockedBevels = collectSubtreeRoundedBevels("skeuo_locked_target_chip")
        assertTrue("Expected Skeuomorph bevel on locked target chip", lockedBevels.isNotEmpty())
        assertTrue("Selected locked target chip must be recessed", lockedBevels.all { !it.raised })
        assertTrue("Locked target chip bevel must report enabled = false", lockedBevels.all { !it.enabled })

        val _ = composeRule.onNodeWithTag("skeuo_locked_target_chip").performClick()
        composeRule.waitForIdle()
        assertEquals("Disabled surface must reject clicks", 0, clicks)

        locked = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("skeuo_locked_target_chip").assertIsEnabled()
        val unlockedBevels = collectSubtreeRoundedBevels("skeuo_locked_target_chip")
        assertTrue("Unlocked target chip bevel must report enabled = true", unlockedBevels.all { it.enabled })
        val _ = composeRule.onNodeWithTag("skeuo_locked_target_chip").performClick()
        composeRule.waitForIdle()
        assertEquals("Enabled surface must accept clicks", 1, clicks)
    }
}
