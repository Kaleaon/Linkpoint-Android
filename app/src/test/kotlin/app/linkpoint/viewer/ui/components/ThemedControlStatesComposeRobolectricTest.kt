package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying error, disabled, and selected states
 * for [ThemedTextField], [SkinSlider], [ThemedDropdownMenuItem], and [Modifier.themedEnabledState]
 * across palettes and layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = TestLinkpointApp::class)
class ThemedControlStatesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val representativePackKeys = listOf(
        "metro",
        "brutalist",
        "skeuomorph",
        "liquid_glass",
        "m3_expressive",
    )

    @Test
    fun themedTextFieldAppliesErrorAndDisabledTokensAndSemanticsAcrossThemes() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var capturedColors by mutableStateOf<TextFieldColors?>(null)
        var capturedInputContainer by mutableStateOf(Color.Transparent)

        composeRule.setContent {
            androidx.compose.runtime.key(activePack) {
                LinkpointTheme(
                    palette = Palettes.byKey("neon_cyber"),
                    layout = LayoutPacks.byKey(activePack),
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    capturedInputContainer = look.inputContainer
                    capturedColors = themedTextFieldColors(look = look, colorScheme = cs)

                    Column(modifier = Modifier.padding(12.dp)) {
                        ThemedTextField(
                            value = "Invalid region",
                            onValueChange = {},
                            label = { Text("Region Name") },
                            errorMessage = "Region not found",
                            modifier = Modifier.testTag("error_text_field"),
                        )
                        ThemedTextField(
                            value = TextFieldValue("Locked value"),
                            onValueChange = {},
                            enabled = false,
                            label = { Text("Read-only Field") },
                            modifier = Modifier.testTag("disabled_text_field"),
                        )
                    }
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()

            val colors = requireNotNull(capturedColors) { "Missing TextFieldColors for $packKey" }
            assertEquals(
                "Error container should preserve themed inputContainer for $packKey",
                capturedInputContainer,
                colors.errorContainerColor,
            )
            assertNotEquals(
                "Error container must not fall back to Color.Transparent for $packKey",
                Color.Transparent,
                colors.errorContainerColor,
            )
            assertNotEquals(
                "Disabled container must not fall back to Color.Transparent for $packKey",
                Color.Transparent,
                colors.disabledContainerColor,
            )

            val errorNode = composeRule.onNodeWithTag("error_text_field")
            val _ = errorNode.assertIsDisplayed()
            assertEquals(
                "Region not found",
                errorNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
            )
            val _ = composeRule.onNodeWithText("Region not found").assertIsDisplayed()

            val disabledNode = composeRule.onNodeWithTag("disabled_text_field")
            val _ = disabledNode.assertIsDisplayed()
            val _ = disabledNode.assertIsNotEnabled()
        }
    }

    @Test
    fun skinSliderRendersEnabledAndDisabledAcrossAll21LayoutPacks() {
        var activePack by mutableStateOf(LayoutPacks.ALL.first())

        composeRule.setContent {
            androidx.compose.runtime.key(activePack.key) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        SkinSlider(
                            value = 0.6f,
                            onValueChange = {},
                            enabled = true,
                            modifier = Modifier.testTag("skin_slider_enabled"),
                        )
                        SkinSlider(
                            value = 0.6f,
                            onValueChange = {},
                            enabled = false,
                            modifier = Modifier.testTag("skin_slider_disabled"),
                        )
                    }
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            activePack = pack
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("skin_slider_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skin_slider_disabled").assertIsDisplayed().assertIsNotEnabled()
        }
    }

    @Test
    fun themedDropdownMenuItemExposesSelectedVisualStyleAndSemanticsAcrossPacks() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var capturedSelectedStyle by mutableStateOf<ThemedDropdownMenuItemStyle?>(null)
        var capturedUnselectedStyle by mutableStateOf<ThemedDropdownMenuItemStyle?>(null)

        composeRule.setContent {
            androidx.compose.runtime.key(activePack) {
                LinkpointTheme(
                    palette = Palettes.byKey("neon_cyber"),
                    layout = LayoutPacks.byKey(activePack),
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val defaults = MenuDefaults.itemColors()
                    capturedSelectedStyle = resolveThemedDropdownMenuItemStyle(
                        look = look,
                        colorScheme = cs,
                        selected = true,
                        enabled = true,
                        colors = defaults,
                        defaultColors = defaults,
                    )
                    capturedUnselectedStyle = resolveThemedDropdownMenuItemStyle(
                        look = look,
                        colorScheme = cs,
                        selected = false,
                        enabled = true,
                        colors = defaults,
                        defaultColors = defaults,
                    )

                    Column(modifier = Modifier.padding(12.dp)) {
                        ThemedDropdownMenuItem(
                            text = { Text("Active Option") },
                            onClick = {},
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_selected"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Inactive Option") },
                            onClick = {},
                            selected = false,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_unselected"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Disabled Option") },
                            onClick = {},
                            enabled = false,
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_disabled"),
                        )
                    }
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()

            val selectedStyle = requireNotNull(capturedSelectedStyle)
            val unselectedStyle = requireNotNull(capturedUnselectedStyle)
            assertNotEquals(
                "Selected dropdown item must apply a non-transparent tint for $packKey",
                Color.Transparent,
                selectedStyle.containerColor,
            )
            assertNotNull("Selected dropdown item must resolve a border accent for $packKey", selectedStyle.borderColor)
            assertEquals(Color.Transparent, unselectedStyle.containerColor)

            val _ = composeRule.onNodeWithTag("dropdown_item_selected")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("dropdown_item_unselected")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("dropdown_item_disabled")
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertIsSelected()
        }
    }

    @Test
    fun themedEnabledStatePreservesClickSemanticsAndGatesDisabledRow() {
        var rowEnabled by mutableStateOf(true)
        var clickCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .themedEnabledState(rowEnabled)
                        .clickable(enabled = rowEnabled, role = Role.Button) {
                            clickCount++
                        }
                        .testTag("custom_clickable_row"),
                ) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        Text("Dynamic Action Row")
                    }
                }
            }
        }

        val rowNode = composeRule.onNodeWithTag("custom_clickable_row")
        val _ = rowNode.assertIsDisplayed().assertIsEnabled()
        val _ = rowNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickCount)

        rowEnabled = false
        composeRule.waitForIdle()
        val _ = rowNode.assertIsDisplayed().assertIsNotEnabled()
        val _ = rowNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickCount)
    }
}
