package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying that [ThemedChip] and [ThemedHairlineChipTab]
 * preserve semantic roles (`Role.RadioButton`, `Role.Switch`, `Role.Checkbox`, `Role.Button`),
 * toggle/selection states, accessibility labels, state descriptions, and trailing content
 * in chip-disabled packs such as [LayoutPacks.METRO] as well as chip-enabled packs.
 */
@RunWith(RobolectricTestRunner::class)
class ThemedChipHairlineSemanticsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun metroHairlineChipPreservesRadioSwitchCheckboxAndButtonRolesAndStates() {
        var clicks = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                Column {
                    ThemedChip(
                        label = "VSync Auto",
                        selected = true,
                        role = Role.RadioButton,
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("metro_radio"),
                    )
                    ThemedChip(
                        label = "Audio",
                        checked = true,
                        role = Role.Switch,
                        stateDescription = "Enabled",
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("metro_switch"),
                    )
                    ThemedChip(
                        label = "G",
                        checked = false,
                        accessibilityLabel = "General maturity",
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("metro_checkbox"),
                    )
                    ThemedChip(
                        label = "Save",
                        role = Role.Button,
                        trailingContent = { Text("2", modifier = Modifier.testTag("metro_trailing")) },
                        onClick = { clicks++ },
                        modifier = Modifier.testTag("metro_button"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("metro_radio")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
            .performClick()

        composeRule.onNodeWithTag("metro_switch")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Enabled"))
            .performClick()

        composeRule.onNodeWithTag("metro_checkbox")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .assertIsOff()
            .assertContentDescriptionEquals("General maturity")
            .performClick()

        composeRule.onNodeWithTag("metro_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()

        composeRule.onNodeWithTag("metro_trailing", useUnmergedTree = true).assertExists()
        assertEquals(4, clicks)
    }

    @Test
    fun chipEnabledPackPreservesCheckedRoleAndAccessibilitySemantics() {
        var toggled = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                Column {
                    ThemedChip(
                        label = "Moderate",
                        checked = true,
                        role = Role.Switch,
                        accessibilityLabel = "Moderate maturity",
                        stateDescription = "Active",
                        onClick = { toggled++ },
                        modifier = Modifier.testTag("material_switch_chip"),
                    )
                    ThemedChip(
                        label = "Option A",
                        selected = true,
                        role = Role.RadioButton,
                        onClick = { toggled++ },
                        modifier = Modifier.testTag("material_radio_chip"),
                    )
                }
            }
        }

        composeRule.onNodeWithTag("material_switch_chip")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Active"))
            .assertContentDescriptionEquals("Moderate maturity")
            .performClick()

        composeRule.onNodeWithTag("material_radio_chip")
            .assertIsSelected()
            .performClick()

        assertEquals(2, toggled)
    }

    @Test
    fun themedChipOnClickLabelExposesActionLabelAndEmitsSingleAudioCueInChipAndHairlinePacks() {
        val sounds = mutableListOf<UiInteractionSound>()
        var materialClicks = 0
        var metroClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                Column {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.M3_EXPRESSIVE,
                    ) {
                        ThemedChip(
                            label = "W",
                            onClick = { materialClicks++ },
                            role = Role.Button,
                            accessibilityLabel = "W, primary key for Move forward",
                            stateDescription = "Bound",
                            onClickLabel = "Rebind primary key for Move forward",
                            modifier = Modifier.testTag("material_rebind_chip"),
                        )
                    }
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.METRO,
                    ) {
                        ThemedChip(
                            label = "W",
                            onClick = { metroClicks++ },
                            role = Role.Button,
                            accessibilityLabel = "W, primary key for Move forward",
                            stateDescription = "Bound",
                            onClickLabel = "Rebind primary key for Move forward",
                            modifier = Modifier.testTag("metro_rebind_chip"),
                        )
                    }
                }
            }
        }

        val materialNode = composeRule.onNodeWithTag("material_rebind_chip")
        val _ = materialNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Bound"))
            .assertContentDescriptionEquals("W, primary key for Move forward")
        assertEquals(
            "Rebind primary key for Move forward",
            materialNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        val _ = materialNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, materialClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        sounds.clear()
        val metroNode = composeRule.onNodeWithTag("metro_rebind_chip")
        val _ = metroNode
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Bound"))
            .assertContentDescriptionEquals("W, primary key for Move forward")
        assertEquals(
            "Rebind primary key for Move forward",
            metroNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
        )
        val _ = metroNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, metroClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
    }
}
