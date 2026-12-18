package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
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
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying error, disabled, and selected states
 * for [ThemedTextField], [SkinSlider], [ThemedDropdownMenuItem], and [Modifier.themedEnabledState]
 * across dark, light, high-contrast, sharp, beveled, and translucent themes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h1400dp", application = TestLinkpointApp::class)
class ThemedControlStatesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedTextFieldPopulatesErrorAndDisabledColorsAcrossThemeFamilies() {
        val themePairs = listOf(
            "neon_cyber" to "cyberpunk",
            "paper_day" to "editorial",
            "high_contrast" to "brutalist",
            "ocean_glass" to "liquid_glass",
        )
        var activePair by mutableStateOf(themePairs.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedColors by mutableStateOf<TextFieldColors?>(null)

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedLook = look
                capturedTokens = ThemedControlStateTokens.resolve(look, cs)
                capturedColors = resolveThemedTextFieldColors(look, cs)

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedTextField(
                        value = "Bad input",
                        onValueChange = {},
                        label = { Text("Parcel Name") },
                        placeholder = { Text("Enter name") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        errorMessage = "Name is required",
                        modifier = Modifier.fillMaxWidth().testTag("error_string_field"),
                    )
                    ThemedTextField(
                        value = TextFieldValue("Read only"),
                        onValueChange = {},
                        enabled = false,
                        label = { Text("Region UUID") },
                        modifier = Modifier.fillMaxWidth().testTag("disabled_tfv_field"),
                    )
                }
            }
        }

        for (pair in themePairs) {
            activePair = pair
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val tokens = requireNotNull(capturedTokens)
            val colors = requireNotNull(capturedColors)
            val ctx = "${pair.first}/${pair.second}"

            assertEquals("$ctx errorContainerColor", look.inputContainer, colors.errorContainerColor)
            assertNotEquals("$ctx errorContainerColor must not be transparent", Color.Transparent, colors.errorContainerColor)
            assertEquals("$ctx errorTextColor", tokens.errorTextColor, colors.errorTextColor)
            assertEquals("$ctx errorPlaceholderColor", tokens.errorPlaceholderColor, colors.errorPlaceholderColor)
            assertEquals("$ctx errorLeadingIconColor", tokens.errorLeadingIconColor, colors.errorLeadingIconColor)
            assertEquals("$ctx errorTrailingIconColor", tokens.errorTrailingIconColor, colors.errorTrailingIconColor)
            assertEquals("$ctx errorSupportingTextColor", tokens.errorSupportingTextColor, colors.errorSupportingTextColor)
            assertEquals("$ctx errorCursorColor", tokens.errorCursorColor, colors.errorCursorColor)

            assertEquals("$ctx disabledContainerColor", tokens.disabledContainerColor, colors.disabledContainerColor)
            assertNotEquals("$ctx disabledContainerColor must not be transparent", Color.Transparent, colors.disabledContainerColor)
            assertEquals("$ctx disabledBorderColor", tokens.disabledBorderColor, colors.disabledIndicatorColor)
            assertEquals("$ctx disabledTextColor", tokens.disabledTextColor, colors.disabledTextColor)
            assertEquals("$ctx disabledPlaceholderColor", tokens.disabledPlaceholderColor, colors.disabledPlaceholderColor)
            assertEquals("$ctx disabledLabelColor", tokens.disabledLabelColor, colors.disabledLabelColor)
            assertEquals("$ctx disabledLeadingIconColor", tokens.disabledLeadingIconColor, colors.disabledLeadingIconColor)
            assertEquals("$ctx disabledTrailingIconColor", tokens.disabledTrailingIconColor, colors.disabledTrailingIconColor)
            assertEquals("$ctx disabledSupportingTextColor", tokens.disabledSupportingTextColor, colors.disabledSupportingTextColor)

            val _ = composeRule.onNodeWithText("Name is required").assertIsDisplayed()
            val errorNode = composeRule.onNodeWithTag("error_string_field").fetchSemanticsNode()
            assertEquals("Name is required", errorNode.config.getOrNull(SemanticsProperties.Error))
            val _ = composeRule.onNodeWithTag("disabled_tfv_field").assertIsNotEnabled()
        }
    }

    @Test
    fun skinSliderRendersEnabledAndDisabledAcrossAllThumbAndTrackStyles() {
        val coveredThumbStyles = mutableSetOf<SliderThumbStyle>()
        val coveredTrackStyles = mutableSetOf<SliderTrackStyle>()
        var activePackKey by mutableStateOf(LayoutPacks.ALL.first().key)
        var disabledChangeCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("neon_cyber"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                coveredThumbStyles += look.controlProfile.sliderThumbStyle
                coveredTrackStyles += look.sliderTrackStyle

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    SkinSlider(
                        value = 0.65f,
                        onValueChange = {},
                        enabled = true,
                        modifier = Modifier.fillMaxWidth().testTag("skin_slider_enabled"),
                    )
                    SkinSlider(
                        value = 0.35f,
                        onValueChange = { disabledChangeCount++ },
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().testTag("skin_slider_disabled"),
                    )
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            activePackKey = pack.key
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("skin_slider_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skin_slider_disabled").assertIsDisplayed().assertIsNotEnabled()
        }

        assertEquals(
            "All 18 SliderThumbStyle branches must be exercised across LayoutPacks.ALL",
            SliderThumbStyle.entries.toSet(),
            coveredThumbStyles,
        )
        assertEquals(
            "All 7 SliderTrackStyle branches must be exercised across LayoutPacks.ALL",
            SliderTrackStyle.entries.toSet(),
            coveredTrackStyles,
        )
        assertEquals("Disabled SkinSlider must never emit value changes", 0, disabledChangeCount)
    }

    @Test
    fun themedDropdownMenuItemAppliesSelectedColorsAndHonorsCallerOverrides() {
        val representativePacks = listOf("metro", "skeuomorph", "brutalist", "cyberpunk", "liquid_glass")
        var activePack by mutableStateOf(representativePacks.first())
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedSelectedColors by mutableStateOf<MenuItemColors?>(null)
        var capturedUnselectedColors by mutableStateOf<MenuItemColors?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("neon_cyber"),
                layout = LayoutPacks.byKey(activePack),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedTokens = ThemedControlStateTokens.resolve(look, cs)
                capturedSelectedColors = resolveThemedDropdownMenuItemColors(look, cs, selected = true)
                capturedUnselectedColors = resolveThemedDropdownMenuItemColors(look, cs, selected = false)

                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                        modifier = Modifier.testTag("state_dropdown_menu"),
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Selected Option") },
                            onClick = {},
                            selected = true,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_selected"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Unselected Option") },
                            onClick = {},
                            selected = false,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_unselected"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Disabled Option") },
                            onClick = {},
                            enabled = false,
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_disabled"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Custom Colors Option") },
                            onClick = {},
                            selected = true,
                            colors = MenuDefaults.itemColors(textColor = cs.secondary),
                            playInteractionSound = false,
                            modifier = Modifier.testTag("dropdown_item_custom_colors"),
                        )
                    }
                }
            }
        }

        for (packKey in representativePacks) {
            activePack = packKey
            composeRule.waitForIdle()

            val tokens = requireNotNull(capturedTokens)
            val selectedColors = requireNotNull(capturedSelectedColors)
            val unselectedColors = requireNotNull(capturedUnselectedColors)

            assertEquals(tokens.dropdownSelectedContentColor, selectedColors.textColor)
            assertEquals(tokens.dropdownSelectedIconColor, selectedColors.leadingIconColor)
            assertEquals(tokens.dropdownSelectedIconColor, selectedColors.trailingIconColor)
            assertEquals(tokens.dropdownSelectedDisabledContentColor, selectedColors.disabledTextColor)
            assertEquals(tokens.dropdownUnselectedContentColor, unselectedColors.textColor)
            assertEquals(tokens.dropdownDisabledContentColor, unselectedColors.disabledTextColor)

            val _ = composeRule.onNodeWithTag("dropdown_item_selected").assertIsDisplayed().assertIsSelected()
            val _ = composeRule.onNodeWithTag("dropdown_item_unselected").assertIsDisplayed().assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("dropdown_item_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("dropdown_item_custom_colors").assertIsDisplayed().assertIsSelected()
        }
    }

    @Test
    fun themedEnabledStateModifierDimsOnlyWhenDisabledAndPreservesClickableBehavior() {
        val baseModifier = Modifier.padding(4.dp)
        assertSame(
            "Enabled modifier should be a no-op returning the original Modifier instance",
            baseModifier,
            baseModifier.themedEnabledState(enabled = true),
        )
        assertNotEquals(
            "Disabled modifier should attach an alpha dimming element",
            baseModifier,
            baseModifier.themedEnabledState(enabled = false),
        )

        var rowEnabled by mutableStateOf(true)
        var clickCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.ALL.first(),
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedEnabledState(rowEnabled)
                        .clickable(enabled = rowEnabled, role = Role.Button) { clickCount++ }
                        .testTag("custom_clickable_row"),
                ) {
                    Text("Custom Action Row", modifier = Modifier.padding(12.dp))
                }
            }
        }

        val _ = composeRule.onNodeWithTag("custom_clickable_row").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickCount)

        rowEnabled = false
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_clickable_row").assertIsNotEnabled()
        val node = composeRule.onNodeWithTag("custom_clickable_row").fetchSemanticsNode()
        assertTrue(
            "Disabled custom row must preserve Role.Button semantics",
            node.config.getOrNull(SemanticsProperties.Role) == Role.Button,
        )
    }
}
