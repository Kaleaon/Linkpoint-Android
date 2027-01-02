package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedOverflowCountBadge
import app.linkpoint.viewer.ui.components.ThemedRemovableTagChip
import app.linkpoint.viewer.ui.components.ThemedSelectableChipGroup
import app.linkpoint.viewer.ui.components.linkpointSelectableChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessibleTagChipControlsComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedSelectableChipGroup_exposesSelectableGroupAndGroupDescription() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.width(320.dp)) {
                    ThemedSelectableChipGroup(
                        modifier = Modifier.testTag("test_chip_group"),
                        groupContentDescription = "Filter category",
                    ) {
                        ThemedChip(
                            selected = true,
                            role = Role.RadioButton,
                            onClick = {},
                            label = { Text("Alpha") },
                            modifier = Modifier.testTag("chip_alpha"),
                        )
                        ThemedChip(
                            selected = false,
                            role = Role.RadioButton,
                            onClick = {},
                            label = { Text("Beta") },
                            modifier = Modifier.testTag("chip_beta"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val groupNode = composeRule.onNodeWithTag("test_chip_group").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in groupNode.config)
        assertEquals(listOf("Filter category"), groupNode.config.getOrNull(SemanticsProperties.ContentDescription))

        val alphaNode = composeRule.onNodeWithTag("chip_alpha").fetchSemanticsNode()
        assertEquals(Role.RadioButton, alphaNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, alphaNode.config.getOrNull(SemanticsProperties.Selected))

        val betaNode = composeRule.onNodeWithTag("chip_beta").fetchSemanticsNode()
        assertEquals(Role.RadioButton, betaNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, betaNode.config.getOrNull(SemanticsProperties.Selected))
    }

    @Test
    fun linkpointSelectableChipGroupModifier_appliesSelectableGroupToHorizontalRow() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Row(
                    modifier = Modifier
                        .linkpointSelectableChipGroup(groupContentDescription = "Presets")
                        .testTag("horizontal_group"),
                ) {
                    Text("Item")
                }
            }
        }
        composeRule.waitForIdle()

        val node = composeRule.onNodeWithTag("horizontal_group").fetchSemanticsNode()
        assertTrue(SemanticsProperties.SelectableGroup in node.config)
        assertEquals(listOf("Presets"), node.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun themedRemovableTagChip_exposesButtonRoleWithoutSelectedStateAndInvokesOnRemove() {
        var removedCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ThemedRemovableTagChip(
                    label = "#formal",
                    removeContentDescription = "Remove tag formal",
                    onRemove = { removedCount += 1 },
                    modifier = Modifier.testTag("removable_chip"),
                )
            }
        }
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("removable_chip")
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val _ = chip.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val node = chip.fetchSemanticsNode()
        assertEquals(listOf("Remove tag formal"), node.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("Remove tag formal", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertFalse(SemanticsProperties.Selected in node.config)
        assertNull(node.config.getOrNull(SemanticsProperties.ToggleableState))

        val _ = chip.performClick()
        composeRule.waitForIdle()
        assertEquals(1, removedCount)
    }

    @Test
    fun themedOverflowCountBadge_exposesLocalizedDescriptionAndRendersCompactText() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ThemedOverflowCountBadge(
                    text = "+3",
                    contentDescription = "3 more tags",
                    modifier = Modifier.testTag("overflow_badge"),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithContentDescription("3 more tags").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("+3", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun themedOverflowCountBadge_rejectsBlankContentDescription() {
        val _ = assertThrows(IllegalArgumentException::class.java) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    ThemedOverflowCountBadge(
                        text = "+2",
                        contentDescription = "   ",
                    )
                }
            }
        }
    }
}
