package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ChipColors
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.LinkMatch
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.icons.filled.PhotoLibrary
import app.linkpoint.viewer.ui.ChangeThumbnailActionRow
import app.linkpoint.viewer.ui.LoginAddCustomGridAction
import app.linkpoint.viewer.ui.ReplaceAffectedRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying error, disabled, and selected states
 * for [ThemedTextField], [SkinSlider], [ThemedDropdownMenuItem], and [Modifier.themedEnabledState]
 * across dark, light, high-contrast, sharp, beveled, and translucent themes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedControlStatesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun themedTextFieldPopulatesErrorAndDisabledColorsAcrossThemeFamilies() {
        val themePairs = listOf(
            "cyber_ice" to "cyberpunk",
            "paper" to "editorial",
            "noir" to "brutalist",
            "aero" to "liquid_glass",
        )
        var activePair by mutableStateOf(themePairs.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedColors by mutableStateOf<TextFieldColors?>(null)

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.requireByKey(paletteKey),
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
            if (look.look.card == CardStyle.TONAL) {
                assertEquals("$ctx disabledBorderColor must be transparent for TONAL", Color.Transparent, colors.disabledIndicatorColor)
            } else {
                assertEquals("$ctx disabledBorderColor", tokens.disabledBorderColor, colors.disabledIndicatorColor)
            }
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
                palette = Palettes.requireByKey("cyber_ice"),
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
                palette = Palettes.requireByKey("cyberv"),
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

    @Test
    fun themedButtonWiresDisabledStateTokensAcrossAllVariantsAndHonorsOverrides() {
        val themePairs = listOf(
            "vaporwave" to "cyberpunk",
            "paper" to "editorial",
            "noir" to "brutalist",
            "aero" to "liquid_glass",
        )
        var activePair by mutableStateOf(themePairs.first())
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedPrimary by mutableStateOf<ButtonColors?>(null)
        var capturedTonal by mutableStateOf<ButtonColors?>(null)
        var capturedOutlined by mutableStateOf<ButtonColors?>(null)
        var capturedText by mutableStateOf<ButtonColors?>(null)
        var capturedOutlinedDisabledBorder by mutableStateOf<BorderStroke?>(null)
        var capturedRetroOutlinedBorder by mutableStateOf<BorderStroke?>(BorderStroke(1.dp, Color.Red))
        var disabledClicks = 0
        var enabledClicks = 0

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.requireByKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                capturedTokens = tokens
                capturedPrimary = resolveThemedButtonColors(ThemedButtonVariant.PRIMARY, look, cs, tokens)
                capturedTonal = resolveThemedButtonColors(ThemedButtonVariant.TONAL, look, cs, tokens)
                capturedOutlined = resolveThemedButtonColors(ThemedButtonVariant.OUTLINED, look, cs, tokens)
                capturedText = resolveThemedButtonColors(ThemedButtonVariant.TEXT, look, cs, tokens)
                capturedOutlinedDisabledBorder = resolveThemedOutlinedButtonBorder(
                    enabled = false,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = tokens,
                )
                capturedRetroOutlinedBorder = resolveThemedOutlinedButtonBorder(
                    enabled = false,
                    isRetroBevel = true,
                    look = look,
                    stateTokens = tokens,
                )

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_primary_enabled"),
                    ) { Text("Primary") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_primary_disabled"),
                    ) { Text("Primary Disabled") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.TONAL,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_tonal_disabled"),
                    ) { Text("Tonal Disabled") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_outlined_disabled"),
                    ) { Text("Outlined Disabled") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.TEXT,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_text_disabled"),
                    ) { Text("Text Disabled") }
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.OUTLINED,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.secondary),
                        border = BorderStroke(2.dp, cs.secondary),
                        playInteractionSound = false,
                        modifier = Modifier.testTag("btn_custom_override"),
                    ) { Text("Custom Override") }
                }
            }
        }

        for (pair in themePairs) {
            activePair = pair
            composeRule.waitForIdle()

            val tokens = requireNotNull(capturedTokens)
            val primary = requireNotNull(capturedPrimary)
            val tonal = requireNotNull(capturedTonal)
            val outlined = requireNotNull(capturedOutlined)
            val text = requireNotNull(capturedText)
            val ctx = "${pair.first}/${pair.second}"

            assertEquals("$ctx primary disabledContainer", tokens.buttonPrimaryDisabledContainerColor, primary.disabledContainerColor)
            assertEquals("$ctx primary disabledContent", tokens.buttonPrimaryDisabledContentColor, primary.disabledContentColor)
            assertEquals("$ctx tonal disabledContainer", tokens.buttonTonalDisabledContainerColor, tonal.disabledContainerColor)
            assertEquals("$ctx tonal disabledContent", tokens.buttonTonalDisabledContentColor, tonal.disabledContentColor)
            assertEquals("$ctx outlined disabledContainer", tokens.buttonOutlinedDisabledContainerColor, outlined.disabledContainerColor)
            assertEquals("$ctx outlined disabledContent", tokens.buttonOutlinedDisabledContentColor, outlined.disabledContentColor)
            assertEquals("$ctx text disabledContainer", tokens.buttonTextDisabledContainerColor, text.disabledContainerColor)
            assertEquals("$ctx text disabledContent", tokens.buttonTextDisabledContentColor, text.disabledContentColor)

            val outlinedBorderColor = (capturedOutlinedDisabledBorder?.brush as? SolidColor)?.value
            assertEquals("$ctx outlined disabledBorder", tokens.buttonOutlinedDisabledBorderColor, outlinedBorderColor)
            assertNull("$ctx retro bevel outlined border must remain null", capturedRetroOutlinedBorder)

            val _ = composeRule.onNodeWithTag("btn_primary_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("btn_tonal_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("btn_outlined_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("btn_text_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("btn_custom_override").assertIsDisplayed().assertIsEnabled()
        }

        val _ = composeRule.onNodeWithTag("btn_primary_enabled").performClick()
        val _ = composeRule.onNodeWithTag("btn_custom_override").performClick()
        composeRule.waitForIdle()
        assertEquals(2, enabledClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun themedChipWiresDisabledStateTokensForFilterAndAssistChips() {
        val themePairs = listOf(
            "cyber_ice" to "cyberpunk",
            "paper" to "editorial",
            "noir" to "brutalist",
            "aero" to "liquid_glass",
        )
        var activePair by mutableStateOf(themePairs.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedInactiveFilter by mutableStateOf<SelectableChipColors?>(null)
        var capturedSelectedFilter by mutableStateOf<SelectableChipColors?>(null)
        var expectedInactiveFilter by mutableStateOf<SelectableChipColors?>(null)
        var expectedSelectedFilter by mutableStateOf<SelectableChipColors?>(null)
        var capturedInactiveFilterBorder by mutableStateOf<BorderStroke?>(null)
        var capturedSelectedFilterBorder by mutableStateOf<BorderStroke?>(null)
        var capturedAssist by mutableStateOf<ChipColors?>(null)
        var capturedAssistBorder by mutableStateOf<BorderStroke?>(null)
        var disabledClicks = 0

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.requireByKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                capturedLook = look
                capturedTokens = tokens
                capturedInactiveFilter = resolveThemedFilterChipColors(false, look, cs, tokens)
                capturedSelectedFilter = resolveThemedFilterChipColors(true, look, cs, tokens)
                expectedInactiveFilter = FilterChipDefaults.filterChipColors(
                    containerColor = look.chipInactiveContainer,
                    labelColor = look.chipInactiveContent,
                    iconColor = look.chipInactiveContent,
                    disabledContainerColor = tokens.chipDisabledContainerColor,
                    disabledLabelColor = tokens.chipDisabledContentColor,
                    disabledLeadingIconColor = tokens.chipDisabledContentColor,
                    disabledTrailingIconColor = tokens.chipDisabledContentColor,
                    selectedContainerColor = look.chipActiveContainer,
                    disabledSelectedContainerColor = tokens.chipDisabledSelectedContainerColor,
                    selectedLabelColor = look.chipActiveContent,
                    selectedLeadingIconColor = look.chipActiveContent,
                )
                expectedSelectedFilter = FilterChipDefaults.filterChipColors(
                    containerColor = look.chipInactiveContainer,
                    labelColor = look.chipInactiveContent,
                    iconColor = look.chipInactiveContent,
                    disabledContainerColor = tokens.chipDisabledContainerColor,
                    disabledLabelColor = tokens.chipDisabledSelectedContentColor,
                    disabledLeadingIconColor = tokens.chipDisabledSelectedContentColor,
                    disabledTrailingIconColor = tokens.chipDisabledSelectedContentColor,
                    selectedContainerColor = look.chipActiveContainer,
                    disabledSelectedContainerColor = tokens.chipDisabledSelectedContainerColor,
                    selectedLabelColor = look.chipActiveContent,
                    selectedLeadingIconColor = look.chipActiveContent,
                )
                capturedInactiveFilterBorder = resolveThemedFilterChipBorder(false, false, look, cs, tokens)
                capturedSelectedFilterBorder = resolveThemedFilterChipBorder(false, true, look, cs, tokens)
                capturedAssist = resolveThemedAssistChipColors(look, cs, tokens)
                capturedAssistBorder = resolveThemedAssistChipBorder(false, look, cs, tokens)

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedChip(
                        onClick = { disabledClicks++ },
                        label = { Text("Disabled Inactive Filter") },
                        selected = false,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("chip_filter_inactive_disabled"),
                    )
                    ThemedChip(
                        onClick = { disabledClicks++ },
                        label = { Text("Disabled Selected Filter") },
                        selected = true,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("chip_filter_selected_disabled"),
                    )
                    ThemedChip(
                        onClick = { disabledClicks++ },
                        label = { Text("Disabled Assist") },
                        selected = null,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("chip_assist_disabled"),
                    )
                }
            }
        }

        for (pair in themePairs) {
            activePair = pair
            composeRule.waitForIdle()

            val tokens = requireNotNull(capturedTokens)
            val inactiveFilter = requireNotNull(capturedInactiveFilter)
            val selectedFilter = requireNotNull(capturedSelectedFilter)
            val assist = requireNotNull(capturedAssist)
            val ctx = "${pair.first}/${pair.second}"

            assertEquals("$ctx inactive filter colors", expectedInactiveFilter, inactiveFilter)
            assertEquals("$ctx selected filter colors", expectedSelectedFilter, selectedFilter)

            assertEquals("$ctx assist disabledContainer", tokens.chipDisabledContainerColor, assist.disabledContainerColor)
            assertEquals("$ctx assist disabledLabel", tokens.chipDisabledContentColor, assist.disabledLabelColor)
            assertEquals("$ctx assist disabledLeadingIcon", tokens.chipDisabledContentColor, assist.disabledLeadingIconContentColor)

            val look = requireNotNull(capturedLook)
            if (look.look.card == CardStyle.TONAL) {
                assertNull("$ctx inactive filter disabledBorder must be null for TONAL", capturedInactiveFilterBorder)
                assertNull("$ctx selected filter disabledSelectedBorder must be null for TONAL", capturedSelectedFilterBorder)
                assertNull("$ctx assist disabledBorder must be null for TONAL", capturedAssistBorder)
            } else {
                val inactiveBorderColor = (capturedInactiveFilterBorder?.brush as? SolidColor)?.value
                val selectedBorderColor = (capturedSelectedFilterBorder?.brush as? SolidColor)?.value
                val assistBorderColor = (capturedAssistBorder?.brush as? SolidColor)?.value
                assertEquals("$ctx inactive filter disabledBorder", tokens.chipDisabledBorderColor, inactiveBorderColor)
                assertEquals("$ctx selected filter disabledSelectedBorder", tokens.chipDisabledSelectedBorderColor, selectedBorderColor)
                assertEquals("$ctx assist disabledBorder", tokens.chipDisabledBorderColor, assistBorderColor)
            }

            val _ = composeRule.onNodeWithTag("chip_filter_inactive_disabled").assertIsDisplayed().assertIsNotEnabled().assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("chip_filter_selected_disabled").assertIsDisplayed().assertIsNotEnabled().assertIsSelected()
            val _ = composeRule.onNodeWithTag("chip_assist_disabled").assertIsDisplayed().assertIsNotEnabled()
        }

        assertEquals(0, disabledClicks)
    }

    @Test
    fun resolveThemedClickableSurfaceColorsUsesSharedDisabledAlphaToken() {
        val enabledBorder = BorderStroke(1.dp, Color(0xFF336699))
        val surface = Color(0xFF121212)
        val container = Color(0xFF222222)
        val disabledColors = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = container,
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
            highContrast = false,
            surfaceColor = surface,
        )
        assertEquals(
            ColorContrast.blend(surface, container, ThemedControlStateTokens.DISABLED_ALPHA),
            disabledColors.containerColor,
        )
        assertEquals(1f, disabledColors.contentColor.alpha, 0.0001f)
        assertTrue(
            ColorContrast.contrastRatio(disabledColors.contentColor, disabledColors.containerColor) >= ColorContrast.WCAG_AA_CHROME,
        )
        val disabledBorderColor = (disabledColors.border?.brush as? SolidColor)?.value
        assertNotNull(disabledBorderColor)
        assertTrue(
            ColorContrast.contrastRatio(requireNotNull(disabledBorderColor), disabledColors.containerColor) >=
                ThemedControlStateTokens.DISABLED_BORDER_MIN_CONTRAST,
        )

        val highContrastDisabled = resolveThemedClickableSurfaceColors(
            enabled = false,
            color = container,
            contentColor = Color(0xFFEEEEEE),
            border = enabledBorder,
            highContrast = true,
            surfaceColor = surface,
        )
        assertEquals(
            ColorContrast.blend(surface, container, ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA),
            highContrastDisabled.containerColor,
        )
        assertTrue(
            ColorContrast.contrastRatio(highContrastDisabled.contentColor, highContrastDisabled.containerColor) >=
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR,
        )
        val hcBorderColor = (highContrastDisabled.border?.brush as? SolidColor)?.value
        assertNotNull(hcBorderColor)
        assertTrue(
            ColorContrast.contrastRatio(requireNotNull(hcBorderColor), highContrastDisabled.containerColor) >=
                ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR,
        )
    }

    @Test
    fun themedTabAppliesFocusRingAndDisabledState() {
        val focusRequester = FocusRequester()
        var tabIsFocused by mutableStateOf(false)
        var enabledClicks = 0
        var disabledClicks = 0

        composeRule.setContent {
            val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            LinkpointTheme(
                palette = Palettes.requireByKey("cyberv"),
                layout = LayoutPacks.byKey("cyberpunk"),
            ) {
                val interactionSource = remember { MutableInteractionSource() }
                tabIsFocused = interactionSource.collectIsFocusedAsState().value
                ThemedTabRow(selectedTabIndex = 0) {
                    ThemedTab(
                        selected = true,
                        onClick = { enabledClicks++ },
                        text = { Text("Active Tab") },
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .focusRequester(focusRequester)
                            .testTag("themed_tab_enabled"),
                    )
                    ThemedTab(
                        selected = false,
                        onClick = { disabledClicks++ },
                        enabled = false,
                        text = { Text("Disabled Tab") },
                        modifier = Modifier.testTag("themed_tab_disabled"),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("themed_tab_enabled")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("themed_tab_disabled")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnIdle { focusRequester.requestFocus() }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_tab_enabled").assertIsFocused()
        assertTrue("ThemedTab shared MutableInteractionSource must observe keyboard focus", tabIsFocused)

        val _ = composeRule.onNodeWithTag("themed_tab_enabled").performClick()
        composeRule.waitForIdle()
        assertEquals(1, enabledClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun toolPanelBeveledCloseButtonAppliesFocusRingAndDisabledState() {
        var enabledCloses = 0
        var disabledCloses = 0
        val win95Palette = Palettes.requireByKey("win95_classic")
        val win95Layout = LayoutPacks.byKey("win95")
        assertNotNull("win95_classic must declare shadow effects", win95Palette.effects?.shadows)
        assertEquals("win95_classic must use zero-blur shadows", 0f, win95Palette.effects!!.shadows.blur, 0f)
        assertEquals(CornerProfile.SHARP, win95Layout.cornerProfile)
        assertEquals(ShadowPolicy.BEVEL, win95Layout.shadowPolicy)

        var resolvedLook: ResolvedLook? = null
        composeRule.setContent {
            val inputModeManager = androidx.compose.ui.platform.LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) {
                inputModeManager.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            LinkpointTheme(
                palette = win95Palette,
                layout = win95Layout,
            ) {
                resolvedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.padding(16.dp)) {
                    ToolPanelCloseButton(
                        onClose = { enabledCloses++ },
                        contentDescription = "Close Enabled",
                        closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 13.dp,
                        closeTestTag = "beveled_close_enabled",
                        playInteractionSound = false,
                        closeEnabled = true,
                    )
                    ToolPanelCloseButton(
                        onClose = { disabledCloses++ },
                        contentDescription = "Close Disabled",
                        closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 13.dp,
                        closeTestTag = "beveled_close_disabled",
                        playInteractionSound = false,
                        closeEnabled = false,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithContentDescription("Close Enabled")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .requestFocus()
            .assertIsFocused()
            .performClick()
        val _ = composeRule.onNodeWithContentDescription("Close Disabled")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val disabledNode = composeRule.onNodeWithContentDescription("Close Disabled").fetchSemanticsNode()
        assertEquals(Role.Button, disabledNode.config.getOrNull(SemanticsProperties.Role))

        composeRule.waitForIdle()
        assertEquals(1, enabledCloses)
        assertEquals(0, disabledCloses)
        val look = requireNotNull(resolvedLook) { "Expected LocalLinkpointLook under win95_classic theme" }
        assertEquals(0.dp, look.cardElevation)
        assertEquals(RectangleShape, look.cardShape)
        assertEquals(RectangleShape, look.buttonShape)
    }

    @Test
    fun replaceAffectedRowAndChangeThumbnailActionRowPreserveSemanticsAndDisabledBehavior() {
        val enabledId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val disabledId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val parentId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val enabledMatch = LinkMatch(
            linkItem = InventoryItem(
                id = enabledId,
                parentId = parentId,
                name = "Jacket Link",
                assetType = 24,
                invType = 0,
                description = "",
                assetId = null,
            ),
            parentFolderId = parentId,
            parentFolderName = "Everyday Outfit",
            folderBreadcrumb = "My Outfits / Everyday Outfit",
            isInCurrentOutfit = false,
            isInLibrary = false,
            isInMyOutfits = true,
            preservesWearableLayerOrder = false,
        )
        val disabledMatch = enabledMatch.copy(
            linkItem = enabledMatch.linkItem.copy(id = disabledId),
            parentFolderName = "Current Outfit",
            folderBreadcrumb = "Current Outfit",
            isInCurrentOutfit = true,
        )

        var replaceEnabledClicks = 0
        var replaceDisabledClicks = 0
        var thumbEnabledClicks = 0
        var thumbDisabledClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("noir"),
                layout = LayoutPacks.byKey("cyberpunk"),
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ReplaceAffectedRow(
                        match = enabledMatch,
                        checked = true,
                        enabled = true,
                        onToggle = { replaceEnabledClicks++ },
                    )
                    ReplaceAffectedRow(
                        match = disabledMatch,
                        checked = false,
                        enabled = false,
                        onToggle = { replaceDisabledClicks++ },
                    )
                    ChangeThumbnailActionRow(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "Choose from Inventory",
                        subtitle = "Pick an existing texture",
                        enabled = true,
                        onClick = { thumbEnabledClicks++ },
                        modifier = Modifier.testTag("thumb_row_enabled"),
                    )
                    ChangeThumbnailActionRow(
                        icon = Icons.Filled.PhotoLibrary,
                        title = "Upload Image",
                        subtitle = "Requires connection",
                        enabled = false,
                        onClick = { thumbDisabledClicks++ },
                        modifier = Modifier.testTag("thumb_row_disabled"),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("link_manager_replace_row_$enabledId")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("link_manager_replace_row_$disabledId")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)
        val replaceDisabledNode = composeRule.onNodeWithTag("link_manager_replace_row_$disabledId").fetchSemanticsNode()
        assertEquals(Role.Checkbox, replaceDisabledNode.config.getOrNull(SemanticsProperties.Role))

        val _ = composeRule.onNodeWithTag("thumb_row_enabled")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("thumb_row_disabled")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertHeightIsAtLeast(48.dp)
        val thumbDisabledNode = composeRule.onNodeWithTag("thumb_row_disabled").fetchSemanticsNode()
        assertEquals(Role.Button, thumbDisabledNode.config.getOrNull(SemanticsProperties.Role))

        composeRule.waitForIdle()
        assertEquals(1, replaceEnabledClicks)
        assertEquals(0, replaceDisabledClicks)
        assertEquals(1, thumbEnabledClicks)
        assertEquals(0, thumbDisabledClicks)
    }

    @Test
    fun themedChipSuppressesDecorativeAndRendersHairlineTextTabWhenChipsDisabled() {
        val paletteKeys = listOf("paper", "cyber_ice", "noir")
        var activePaletteKey by mutableStateOf(paletteKeys.first())
        var filterSelected by mutableStateOf(true)
        var filterClicks = 0
        var assistClicks = 0
        var decorativeClicks = 0
        var disabledClicks = 0
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedStateTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedSelectedTokens by mutableStateOf<HairlineChipTabTokens?>(null)
        var capturedUnselectedTokens by mutableStateOf<HairlineChipTabTokens?>(null)
        var capturedDisabledTokens by mutableStateOf<HairlineChipTabTokens?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey(activePaletteKey),
                layout = LayoutPacks.SWISS,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val stateTokens = ThemedControlStateTokens.resolve(look, cs)
                capturedLook = look
                capturedStateTokens = stateTokens
                capturedSelectedTokens = resolveHairlineChipTabTokens(
                    selected = true,
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                capturedUnselectedTokens = resolveHairlineChipTabTokens(
                    selected = false,
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                capturedDisabledTokens = resolveHairlineChipTabTokens(
                    selected = true,
                    enabled = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedChip(
                        onClick = { decorativeClicks++ },
                        label = { Text("Decorative Shortcut") },
                        respectLookChips = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("swiss_decorative_chip"),
                    )
                    ThemedChip(
                        onClick = {
                            filterSelected = !filterSelected
                            filterClicks++
                        },
                        selected = filterSelected,
                        role = Role.Tab,
                        label = { Text("Functional Filter") },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("swiss_functional_filter_tab"),
                    )
                    ThemedChip(
                        onClick = { assistClicks++ },
                        selected = null,
                        label = { Text("Functional Action") },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("swiss_functional_assist_tab"),
                    )
                    ThemedChip(
                        onClick = { disabledClicks++ },
                        selected = true,
                        role = Role.Tab,
                        enabled = false,
                        label = { Text("Disabled Tab") },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("swiss_disabled_filter_tab"),
                    )
                }
            }
        }

        for (paletteKey in paletteKeys) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val stateTokens = requireNotNull(capturedStateTokens)
            val selectedTokens = requireNotNull(capturedSelectedTokens)
            val unselectedTokens = requireNotNull(capturedUnselectedTokens)
            val disabledTokens = requireNotNull(capturedDisabledTokens)

            assertFalse("SWISS layout pack must have chipsEnabled == false", look.chipsEnabled)
            assertEquals(Color.Transparent, selectedTokens.containerColor)
            assertEquals(RectangleShape, selectedTokens.shape)
            assertEquals(look.chipActiveContainer, selectedTokens.underlineColor)
            assertEquals(look.segActiveContent, selectedTokens.contentColor)
            assertNull(unselectedTokens.underlineColor)
            assertEquals(look.segInactiveContent, unselectedTokens.contentColor)
            assertEquals(stateTokens.buttonTextDisabledContentColor, disabledTokens.contentColor)
            assertEquals(stateTokens.buttonOutlinedDisabledBorderColor, disabledTokens.underlineColor)

            composeRule.onNodeWithTag("swiss_decorative_chip").assertDoesNotExist()
            val filterTab = composeRule.onNodeWithTag("swiss_functional_filter_tab")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "swiss_functional_filter_tab touch height must be >= 48.dp",
                with(composeRule.density) { filterTab.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val assistTab = composeRule.onNodeWithTag("swiss_functional_assist_tab")
                .assertIsDisplayed()
                .assertIsEnabled()
            assertTrue(
                "swiss_functional_assist_tab touch height must be >= 48.dp",
                with(composeRule.density) { assistTab.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val disabledTab = composeRule.onNodeWithTag("swiss_disabled_filter_tab")
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertIsSelected()
            assertTrue(
                "swiss_disabled_filter_tab touch height must be >= 48.dp",
                with(composeRule.density) { disabledTab.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
        }

        val filterNode = composeRule.onNodeWithTag("swiss_functional_filter_tab").fetchSemanticsNode()
        assertEquals(Role.Tab, filterNode.config.getOrNull(SemanticsProperties.Role))
        val assistNode = composeRule.onNodeWithTag("swiss_functional_assist_tab").fetchSemanticsNode()
        assertEquals(Role.Button, assistNode.config.getOrNull(SemanticsProperties.Role))

        val _ = composeRule.onNodeWithTag("swiss_functional_filter_tab").assertIsSelected().performClick()
        val _ = composeRule.onNodeWithTag("swiss_functional_assist_tab").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("swiss_functional_filter_tab").assertIsNotSelected()
        assertEquals(1, filterClicks)
        assertEquals(1, assistClicks)
        assertEquals(0, decorativeClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun swissGridThemedHudChipRoutesNonRecessedTabsToHairlineAndPreservesRecessedAndButtons() {
        var selectedTab by mutableStateOf("sign_in")
        var recessedClicks = 0
        var buttonClicks = 0
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedScheme by mutableStateOf<androidx.compose.material3.ColorScheme?>(null)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { sound -> capturedSounds.add(sound) },
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { it.light },
                    layout = LayoutPacks.SWISS,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    capturedScheme = MaterialTheme.colorScheme
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        ThemedHudChip(
                            label = "Sign In",
                            icon = Icons.Filled.Search,
                            selected = selectedTab == "sign_in",
                            role = Role.Tab,
                            contentDescription = "Sign In Tab",
                            stateDescription = if (selectedTab == "sign_in") "Active" else "Inactive",
                            onClick = { selectedTab = "sign_in" },
                            trailingContent = {
                                Text("3", modifier = Modifier.testTag("swiss_hud_tab_badge"))
                            },
                            modifier = Modifier.testTag("swiss_hud_tab_signin"),
                        )
                        ThemedHudChip(
                            label = "Splash",
                            selected = selectedTab == "splash",
                            role = Role.Tab,
                            onClick = { selectedTab = "splash" },
                            modifier = Modifier.testTag("swiss_hud_tab_splash"),
                        )
                        ThemedHudChip(
                            label = "HUD Overlay",
                            selected = false,
                            role = Role.Tab,
                            recessed = true,
                            onClick = { recessedClicks++ },
                            modifier = Modifier.testTag("swiss_hud_recessed_tab"),
                        )
                        ThemedHudChip(
                            label = "Action",
                            role = Role.Button,
                            onClick = { buttonClicks++ },
                            modifier = Modifier.testTag("swiss_hud_button"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        val cs = requireNotNull(capturedScheme)
        assertFalse("Swiss Grid must have chipsEnabled == false", look.chipsEnabled)

        val selectedTokens = resolveHairlineChipTabTokens(
            selected = true,
            enabled = true,
            look = look,
            colorScheme = cs,
        )
        assertEquals(Color.Transparent, selectedTokens.containerColor)
        assertEquals(RectangleShape, selectedTokens.shape)
        assertEquals(look.chipActiveContainer, selectedTokens.underlineColor)

        // Non-recessed Role.Tab renders hairline tab with badge, semantics, bold selected text, and >= 48dp target.
        val signInNode = composeRule.onNodeWithTag("swiss_hud_tab_signin")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Tab, signInNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(listOf("Sign In Tab"), signInNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals("Active", signInNode.config.getOrNull(SemanticsProperties.StateDescription))
        val _ = composeRule.onNodeWithTag("swiss_hud_tab_badge", useUnmergedTree = true).assertIsDisplayed()

        val selectedTextLayouts = mutableListOf<TextLayoutResult>()
        val selectedTextAction = composeRule.onNodeWithText("Sign In", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(selectedTextAction.action?.invoke(selectedTextLayouts) == true)
        assertEquals(FontWeight.Bold, selectedTextLayouts.first().layoutInput.style.fontWeight)

        val unselectedTextLayouts = mutableListOf<TextLayoutResult>()
        val unselectedTextAction = composeRule.onNodeWithText("Splash", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(unselectedTextAction.action?.invoke(unselectedTextLayouts) == true)
        assertEquals(FontWeight.Medium, unselectedTextLayouts.first().layoutInput.style.fontWeight)

        // Audio: re-tapping selected tab stays silent; switching tab emits TAB_SWITCH.
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("swiss_hud_tab_signin").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        val _ = composeRule.onNodeWithTag("swiss_hud_tab_splash").performClick()
        composeRule.waitForIdle()
        assertEquals("splash", selectedTab)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), capturedSounds)

        // Recessed Role.Tab and Role.Button keep boxed chip styling (SemiBold inactive text, non-transparent containers).
        val recessedLayouts = mutableListOf<TextLayoutResult>()
        val recessedAction = composeRule.onNodeWithText("HUD Overlay", useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue(recessedAction.action?.invoke(recessedLayouts) == true)
        assertEquals(FontWeight.SemiBold, recessedLayouts.first().layoutInput.style.fontWeight)
        val _ = composeRule.onNodeWithTag("swiss_hud_recessed_tab")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, recessedClicks)

        val buttonNode = composeRule.onNodeWithTag("swiss_hud_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Button, buttonNode.config.getOrNull(SemanticsProperties.Role))
        val buttonBg = hudChipBackgroundColor(
            pack = LayoutPacks.SWISS,
            isActive = false,
            enabled = true,
            activeBaseBg = cs.primary,
            resolvedLook = look,
            colorScheme = cs,
        )
        assertTrue("Non-tab button chip must retain non-transparent container fill", buttonBg != Color.Transparent)
        val _ = composeRule.onNodeWithTag("swiss_hud_button").performClick()
        assertEquals(1, buttonClicks)
    }

    @Test
    fun swissGridThemedHudChipRoutesRadioAndSelectableToHairlineAndPreservesCheckedOptOutAndLoginAction() {
        var selectedRadio by mutableStateOf("adaptive")
        var selectedFilter by mutableStateOf("all")
        var toggleChecked by mutableStateOf(false)
        var hudOptOutSelected by mutableStateOf(false)
        var addCustomClicks = 0
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalUiAudioFeedback provides { sound -> capturedSounds.add(sound) },
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first { it.light },
                    layout = LayoutPacks.SWISS,
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        ThemedHudChip(
                            label = "Adaptive",
                            selected = selectedRadio == "adaptive",
                            role = Role.RadioButton,
                            onClick = { selectedRadio = "adaptive" },
                            modifier = Modifier.testTag("swiss_hud_radio_adaptive"),
                        )
                        ThemedHudChip(
                            label = "Locked",
                            selected = selectedRadio == "locked",
                            role = Role.RadioButton,
                            onClick = { selectedRadio = "locked" },
                            modifier = Modifier.testTag("swiss_hud_radio_locked"),
                        )
                        ThemedHudChip(
                            label = "All Items",
                            selected = selectedFilter == "all",
                            onClick = { selectedFilter = "all" },
                            modifier = Modifier.testTag("swiss_hud_selectable_all"),
                        )
                        ThemedHudChip(
                            label = "Recent",
                            selected = selectedFilter == "recent",
                            onClick = { selectedFilter = "recent" },
                            modifier = Modifier.testTag("swiss_hud_selectable_recent"),
                        )
                        ThemedHudChip(
                            label = "Toggle Filter",
                            checked = toggleChecked,
                            onClick = { toggleChecked = !toggleChecked },
                            modifier = Modifier.testTag("swiss_hud_checked_toggle"),
                        )
                        ThemedHudChip(
                            label = "Camera HUD",
                            selected = hudOptOutSelected,
                            allowHairlineTab = false,
                            onClick = { hudOptOutSelected = !hudOptOutSelected },
                            modifier = Modifier.testTag("swiss_hud_optout_overlay"),
                        )
                        LoginAddCustomGridAction(
                            enabled = true,
                            onClick = { addCustomClicks++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Role.RadioButton routes to hairline tab with preserved Role.RadioButton and Bold/Medium typography.
        val radioSelectedNode = composeRule.onNodeWithTag("swiss_hud_radio_adaptive")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.RadioButton, radioSelectedNode.config.getOrNull(SemanticsProperties.Role))
        val radioSelectedLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("Adaptive", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(radioSelectedLayouts) == true,
        )
        assertEquals(FontWeight.Bold, radioSelectedLayouts.first().layoutInput.style.fontWeight)

        val radioUnselectedLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("Locked", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(radioUnselectedLayouts) == true,
        )
        assertEquals(FontWeight.Medium, radioUnselectedLayouts.first().layoutInput.style.fontWeight)

        // RadioButton uses SELECTION_TICK and does not suppress sound when already selected.
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("swiss_hud_radio_adaptive").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("swiss_hud_radio_locked").performClick()
        composeRule.waitForIdle()
        assertEquals("locked", selectedRadio)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // Selectable chip without Role.Tab/RadioButton routes to hairline tab and preserves Role.Button + SELECTION_TICK.
        val selectableNode = composeRule.onNodeWithTag("swiss_hud_selectable_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Button, selectableNode.config.getOrNull(SemanticsProperties.Role))
        val selectableUnselectedLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("Recent", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(selectableUnselectedLayouts) == true,
        )
        assertEquals(FontWeight.Medium, selectableUnselectedLayouts.first().layoutInput.style.fontWeight)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("swiss_hud_selectable_recent").performClick()
        composeRule.waitForIdle()
        assertEquals("recent", selectedFilter)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // checked != null toggle chip stays on boxed path (SemiBold inactive text, Checkbox role).
        val checkedNode = composeRule.onNodeWithTag("swiss_hud_checked_toggle")
            .assertIsDisplayed()
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Checkbox, checkedNode.config.getOrNull(SemanticsProperties.Role))
        val checkedLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("Toggle Filter", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(checkedLayouts) == true,
        )
        assertEquals(FontWeight.SemiBold, checkedLayouts.first().layoutInput.style.fontWeight)

        // allowHairlineTab = false keeps 3D viewport HUD chips on boxed path (SemiBold inactive text).
        val optOutLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("Camera HUD", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(optOutLayouts) == true,
        )
        assertEquals(FontWeight.SemiBold, optOutLayouts.first().layoutInput.style.fontWeight)
        val _ = composeRule.onNodeWithTag("swiss_hud_optout_overlay")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(hudOptOutSelected)

        // LoginAddCustomGridAction in Swiss Grid renders as a framed action chip with Role.Button and >= 48dp target.
        val addCustomNode = composeRule.onNodeWithTag("login_add_custom_grid")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .fetchSemanticsNode()
        assertEquals(Role.Button, addCustomNode.config.getOrNull(SemanticsProperties.Role))
        val addCustomLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            composeRule.onNodeWithText("+ Custom", useUnmergedTree = true)
                .fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
                .action?.invoke(addCustomLayouts) == true,
        )
        assertEquals(FontWeight.SemiBold, addCustomLayouts.first().layoutInput.style.fontWeight)
        val _ = composeRule.onNodeWithTag("login_add_custom_grid").performClick()
        assertEquals(1, addCustomClicks)
    }

    @Test
    fun themedFilledButtonsAndBrutalistControlsEnforce1dpBoxBordersAndHonorOverrides() {
        val boxPacks = listOf("terminal", "brutalist", "compact")
        val nonBoxPacks = listOf("editorial", "cyberpunk", "liquid_glass", "win95")
        val allPacks = boxPacks + nonBoxPacks
        var activePackKey by mutableStateOf(allPacks.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedEnabledBorder by mutableStateOf<BorderStroke?>(null)
        var capturedDisabledBorder by mutableStateOf<BorderStroke?>(null)
        var capturedRetroBorder by mutableStateOf<BorderStroke?>(BorderStroke(2.dp, Color.Red))
        var enabledClicks = 0
        var disabledClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("noir"),
                layout = LayoutPacks.byKey(activePackKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                capturedLook = look
                capturedTokens = tokens
                capturedEnabledBorder = resolveThemedFilledButtonBorder(
                    enabled = true,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = tokens,
                )
                capturedDisabledBorder = resolveThemedFilledButtonBorder(
                    enabled = false,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = tokens,
                )
                capturedRetroBorder = resolveThemedFilledButtonBorder(
                    enabled = true,
                    isRetroBevel = true,
                    look = look,
                    stateTokens = tokens,
                )

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_primary_enabled"),
                    ) { Text("Box Primary") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_primary_disabled"),
                    ) { Text("Box Primary Disabled") }
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.TONAL,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_tonal_enabled"),
                    ) { Text("Box Tonal") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.TONAL,
                        enabled = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_tonal_disabled"),
                    ) { Text("Box Tonal Disabled") }
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        border = BorderStroke(3.dp, cs.secondary),
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_primary_override"),
                    ) { Text("Primary Override") }
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.TONAL,
                        border = BorderStroke(3.dp, cs.tertiary),
                        playInteractionSound = false,
                        modifier = Modifier.testTag("box_btn_tonal_override"),
                    ) { Text("Tonal Override") }
                    SkinCheckboxIndicator(
                        checked = true,
                        enabled = true,
                    )
                    SkinRadioIndicator(
                        selected = true,
                        enabled = true,
                    )
                }
            }
        }

        for (packKey in allPacks) {
            activePackKey = packKey
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val tokens = requireNotNull(capturedTokens)

            assertNull("$packKey retro-bevel filled button border must remain null", capturedRetroBorder)

            if (packKey in boxPacks) {
                val enabledBorder = requireNotNull(capturedEnabledBorder) {
                    "$packKey CardStyle.BOX enabled PRIMARY/TONAL button must resolve a default border"
                }
                val disabledBorder = requireNotNull(capturedDisabledBorder) {
                    "$packKey CardStyle.BOX disabled PRIMARY/TONAL button must resolve a default border"
                }
                assertEquals("$packKey enabled border width", 1.dp, enabledBorder.width)
                assertEquals("$packKey enabled border width matches controlBorderWidth", look.controlBorderWidth, enabledBorder.width)
                assertEquals(
                    "$packKey enabled border color",
                    look.outlinedButtonBorder,
                    (enabledBorder.brush as? SolidColor)?.value,
                )
                assertEquals("$packKey disabled border width", 1.dp, disabledBorder.width)
                assertEquals(
                    "$packKey disabled border color",
                    tokens.buttonOutlinedDisabledBorderColor,
                    (disabledBorder.brush as? SolidColor)?.value,
                )
            } else {
                assertNull("$packKey non-box enabled filled button border must be null", capturedEnabledBorder)
                assertNull("$packKey non-box disabled filled button border must be null", capturedDisabledBorder)
            }

            if (packKey == "brutalist") {
                assertEquals("BRUTALIST control border width must be 1.dp", 1.dp, resolveBrutalistControlBorderWidth(look))
                val _ = composeRule.onNodeWithTag("skin_checkbox_brutalist").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("skin_radio_brutalist").assertIsDisplayed()
            }

            val _ = composeRule.onNodeWithTag("box_btn_primary_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("box_btn_primary_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("box_btn_tonal_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("box_btn_tonal_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("box_btn_primary_override").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("box_btn_tonal_override").assertIsDisplayed().assertIsEnabled()
        }

        activePackKey = "brutalist"
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("box_btn_primary_enabled").performClick()
        val _ = composeRule.onNodeWithTag("box_btn_tonal_enabled").performClick()
        val _ = composeRule.onNodeWithTag("box_btn_primary_override").performClick()
        val _ = composeRule.onNodeWithTag("box_btn_tonal_override").performClick()
        composeRule.waitForIdle()
        assertEquals(4, enabledClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun skeuomorphRecessedControlsHonorCheckedUncheckedDisabledStatesAndTopLitLightingAcrossLightAndDarkPalettes() {
        val paletteKeys = listOf("paper", "aero", "cyber_ice", "noir")
        var activePaletteKey by mutableStateOf(paletteKeys.first())
        var switchChecked by mutableStateOf(false)
        var checkboxChecked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var disabledInteractions = 0
        var capturedLighting by mutableStateOf<SkeuomorphRecessedLighting?>(null)
        var capturedTrackOn by mutableStateOf(Color.Transparent)
        var capturedTrackOff by mutableStateOf(Color.Transparent)
        var capturedSurfaceLowest by mutableStateOf(Color.Transparent)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey(activePaletteKey),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                capturedLighting = resolveSkeuomorphRecessedLighting(
                    isLight = lp.isLight,
                    scrim = cs.scrim,
                    surfaceContainerLowest = cs.surfaceContainerLowest,
                    specularHighlight = lp.specularHighlight,
                )
                capturedTrackOn = look.controlTrackOn
                capturedTrackOff = look.controlTrackOff
                capturedSurfaceLowest = cs.surfaceContainerLowest

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedSwitchRow(
                        checked = switchChecked,
                        onCheckedChange = { switchChecked = it },
                        title = "Skeuomorph Switch",
                        modifier = Modifier.testTag("skeuo_switch_row_enabled"),
                    )
                    ThemedSwitchRow(
                        checked = true,
                        onCheckedChange = { disabledInteractions++ },
                        title = "Skeuomorph Switch Disabled",
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_switch_row_disabled"),
                    )
                    ThemedCheckboxRow(
                        checked = checkboxChecked,
                        onCheckedChange = { checkboxChecked = it },
                        title = "Skeuomorph Checkbox",
                        modifier = Modifier.testTag("skeuo_checkbox_row_enabled"),
                    )
                    ThemedCheckboxRow(
                        checked = true,
                        onCheckedChange = { disabledInteractions++ },
                        title = "Skeuomorph Checkbox Disabled",
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_checkbox_row_disabled"),
                    )
                    ThemedRadioRow(
                        selected = radioSelected,
                        onClick = { radioSelected = !radioSelected },
                        title = "Skeuomorph Radio",
                        modifier = Modifier.testTag("skeuo_radio_row_enabled"),
                    )
                    ThemedRadioRow(
                        selected = true,
                        onClick = { disabledInteractions++ },
                        title = "Skeuomorph Radio Disabled",
                        enabled = false,
                        modifier = Modifier.testTag("skeuo_radio_row_disabled"),
                    )
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        enabled = true,
                        modifier = Modifier.fillMaxWidth().testTag("skeuo_slider_enabled"),
                    )
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = { disabledInteractions++ },
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().testTag("skeuo_slider_disabled"),
                    )
                }
            }
        }

        for (paletteKey in paletteKeys) {
            activePaletteKey = paletteKey
            composeRule.waitForIdle()

            val lighting = requireNotNull(capturedLighting)
            assertTrue(
                "$paletteKey top shadow must be darker than bottom catchlight",
                lighting.topShadowColor.luminance() < lighting.bottomCatchlightColor.luminance(),
            )
            for (baseFill in listOf(capturedTrackOn, capturedTrackOff, capturedSurfaceLowest)) {
                assertTrue(
                    "$paletteKey top shadow composited over $baseFill must be darker than bottom catchlight",
                    lighting.topShadowColor.compositeOver(baseFill).luminance() <
                        lighting.bottomCatchlightColor.compositeOver(baseFill).luminance(),
                )
            }

            val _ = composeRule.onNodeWithTag("skeuo_switch_row_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skeuo_switch_row_disabled").assertIsDisplayed().assertIsNotEnabled().assertIsOn()
            val _ = composeRule.onNodeWithTag("skeuo_checkbox_row_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skeuo_checkbox_row_disabled").assertIsDisplayed().assertIsNotEnabled().assertIsOn()
            val _ = composeRule.onNodeWithTag("skeuo_radio_row_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skeuo_radio_row_disabled").assertIsDisplayed().assertIsNotEnabled().assertIsSelected()
            val _ = composeRule.onNodeWithTag("skeuo_slider_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("skeuo_slider_disabled").assertIsDisplayed().assertIsNotEnabled()
        }

        val _ = composeRule.onNodeWithTag("skeuo_switch_row_enabled").assertIsOff().performClick()
        val _ = composeRule.onNodeWithTag("skeuo_checkbox_row_enabled").assertIsOff().performClick()
        val _ = composeRule.onNodeWithTag("skeuo_radio_row_enabled").assertIsNotSelected().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("skeuo_switch_row_enabled").assertIsOn()
        val _ = composeRule.onNodeWithTag("skeuo_checkbox_row_enabled").assertIsOn()
        val _ = composeRule.onNodeWithTag("skeuo_radio_row_enabled").assertIsSelected()
        assertEquals("Disabled Skeuomorph controls must never emit interactions", 0, disabledInteractions)
    }

    @Test
    fun m3ExpressiveTextFieldAndChipsAreBorderlessTonalWhileNonTonalPacksPreserveBorders() {
        val palette = Palettes.ALL.first()
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedTextFieldColors by mutableStateOf<TextFieldColors?>(null)
        var capturedFilterUnselectedBorder by mutableStateOf<BorderStroke?>(null)
        var capturedFilterSelectedBorder by mutableStateOf<BorderStroke?>(null)
        var capturedAssistBorder by mutableStateOf<BorderStroke?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activePack,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                capturedLook = look
                capturedTokens = tokens
                capturedTextFieldColors = resolveThemedTextFieldColors(look, cs)
                capturedFilterUnselectedBorder = resolveThemedFilterChipBorder(
                    enabled = true,
                    selected = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                capturedFilterSelectedBorder = resolveThemedFilterChipBorder(
                    enabled = true,
                    selected = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )
                capturedAssistBorder = resolveThemedAssistChipBorder(
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                )

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedTextField(
                        value = "Hello M3",
                        onValueChange = {},
                        label = { Text("Chat") },
                        modifier = Modifier.fillMaxWidth().testTag("tonal_string_field"),
                    )
                    ThemedTextField(
                        value = TextFieldValue("Editable"),
                        onValueChange = {},
                        label = { Text("Bio") },
                        modifier = Modifier.fillMaxWidth().testTag("tonal_tfv_field"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Filter") },
                        selected = false,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("tonal_filter_chip"),
                    )
                    ThemedChip(
                        onClick = {},
                        label = { Text("Assist") },
                        selected = null,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("tonal_assist_chip"),
                    )
                }
            }
        }

        for (pack in LayoutPacks.ALL) {
            activePack = pack
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val tokens = requireNotNull(capturedTokens)
            val tfColors = requireNotNull(capturedTextFieldColors)
            val ctx = pack.key

            assertEquals("$ctx focusedBorderColor must remain visible", look.inputFocusedBorder, tfColors.focusedIndicatorColor)
            assertEquals("$ctx errorBorderColor must remain visible", tokens.errorBorderColor, tfColors.errorIndicatorColor)

            if (pack.look.card == CardStyle.TONAL) {
                assertEquals("$ctx unfocusedBorderColor must be transparent for TONAL", Color.Transparent, tfColors.unfocusedIndicatorColor)
                assertEquals("$ctx disabledBorderColor must be transparent for TONAL", Color.Transparent, tfColors.disabledIndicatorColor)
                assertNull("$ctx unselected FilterChip border must be null for TONAL", capturedFilterUnselectedBorder)
                assertNull("$ctx selected FilterChip border must be null for TONAL", capturedFilterSelectedBorder)
                assertNull("$ctx AssistChip border must be null for TONAL", capturedAssistBorder)
            } else if (!look.retroControlBevel.enabled) {
                assertEquals("$ctx unfocusedBorderColor must be preserved", look.inputUnfocusedBorder, tfColors.unfocusedIndicatorColor)
                assertEquals("$ctx disabledBorderColor must be preserved", tokens.disabledBorderColor, tfColors.disabledIndicatorColor)
                assertNotNull("$ctx unselected FilterChip border must be preserved", capturedFilterUnselectedBorder)
                assertNotNull("$ctx selected FilterChip border must be preserved", capturedFilterSelectedBorder)
                assertNotNull("$ctx AssistChip border must be preserved", capturedAssistBorder)
            }
        }
    }

    @Test
    fun themedButtonAndIconButtonsCalibrateCustomOverridesAndGlossAcrossLightDarkWin95AndGlossPacks() {
        val glossPack = LayoutPacks.ALL.first { LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.GLOSS }
        val themePairs = listOf(
            "paper" to "editorial",
            "cyber_ice" to "cyberpunk",
            "paper" to "win95",
            "aero" to glossPack.key,
        )
        var activePair by mutableStateOf(themePairs.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedSurface by mutableStateOf(Color.Transparent)
        var capturedSurfaceLowest by mutableStateOf(Color.Transparent)
        var capturedOnSurface by mutableStateOf(Color.Transparent)
        var capturedError by mutableStateOf(Color.Transparent)
        var capturedOnError by mutableStateOf(Color.Transparent)
        var capturedCalibratedPrimary by mutableStateOf<ButtonColors?>(null)
        var capturedCalibratedOutlined by mutableStateOf<ButtonColors?>(null)
        var capturedDefaultIcon by mutableStateOf<IconButtonColors?>(null)
        var capturedCalibratedIcon by mutableStateOf<IconButtonColors?>(null)
        var capturedDefaultTonalIcon by mutableStateOf<IconButtonColors?>(null)
        var capturedCalibratedTonalIcon by mutableStateOf<IconButtonColors?>(null)
        var enabledClicks = 0
        var disabledClicks = 0

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.requireByKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val stateTokens = ThemedControlStateTokens.resolve(look, cs)
                val customPrimary = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                )
                val customOutlined = ButtonDefaults.outlinedButtonColors(
                    contentColor = cs.error,
                )
                val customIcon = IconButtonDefaults.iconButtonColors(
                    contentColor = cs.error,
                )
                val customTonalIcon = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = cs.errorContainer,
                    contentColor = cs.onErrorContainer,
                )

                capturedLook = look
                capturedSurface = cs.surface
                capturedSurfaceLowest = cs.surfaceContainerLowest
                capturedOnSurface = cs.onSurface
                capturedError = cs.error
                capturedOnError = cs.onError
                capturedCalibratedPrimary = calibrateThemedButtonColors(
                    colors = customPrimary,
                    variant = ThemedButtonVariant.PRIMARY,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                capturedCalibratedOutlined = calibrateThemedButtonColors(
                    colors = customOutlined,
                    variant = ThemedButtonVariant.OUTLINED,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                capturedDefaultIcon = resolveThemedIconButtonColors(look, cs, stateTokens)
                capturedCalibratedIcon = calibrateThemedIconButtonColors(
                    colors = customIcon,
                    isFilledTonal = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )
                capturedDefaultTonalIcon = resolveThemedFilledTonalIconButtonColors(look, cs, stateTokens)
                capturedCalibratedTonalIcon = calibrateThemedIconButtonColors(
                    colors = customTonalIcon,
                    isFilledTonal = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                )

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedButton(
                        onClick = { enabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        colors = customPrimary,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_primary_enabled"),
                    ) { Text("Delete") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.PRIMARY,
                        enabled = false,
                        colors = customPrimary,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_primary_disabled"),
                    ) { Text("Delete Disabled") }
                    ThemedButton(
                        onClick = { disabledClicks++ },
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = false,
                        colors = customOutlined,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_outlined_disabled"),
                    ) { Text("Kick Disabled") }
                    ThemedIconButton(
                        onClick = { enabledClicks++ },
                        colors = customIcon,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_icon_enabled"),
                    ) { Icon(Icons.Filled.Search, contentDescription = "Enabled icon") }
                    ThemedIconButton(
                        onClick = { disabledClicks++ },
                        enabled = false,
                        colors = customIcon,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_icon_disabled"),
                    ) { Icon(Icons.Filled.Search, contentDescription = "Disabled icon") }
                    ThemedFilledTonalIconButton(
                        onClick = { enabledClicks++ },
                        colors = customTonalIcon,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_tonal_icon_enabled"),
                    ) { Icon(Icons.Filled.Search, contentDescription = "Enabled tonal icon") }
                    ThemedFilledTonalIconButton(
                        onClick = { disabledClicks++ },
                        enabled = false,
                        colors = customTonalIcon,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("custom_tonal_icon_disabled"),
                    ) { Icon(Icons.Filled.Search, contentDescription = "Disabled tonal icon") }
                }
            }
        }

        for (pair in themePairs) {
            activePair = pair
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val surfaceOpaque = capturedSurface.copy(alpha = 1f)
            val cardSurfaceOpaque = if (look.cardSurface.alpha < 1f) {
                ColorContrast.blend(surfaceOpaque, look.cardSurface, look.cardSurface.alpha)
            } else {
                look.cardSurface.copy(alpha = 1f)
            }
            val calibratedPrimary = requireNotNull(capturedCalibratedPrimary)
            val calibratedOutlined = requireNotNull(capturedCalibratedOutlined)
            val defaultIcon = requireNotNull(capturedDefaultIcon)
            val calibratedIcon = requireNotNull(capturedCalibratedIcon)
            val defaultTonalIcon = requireNotNull(capturedDefaultTonalIcon)
            val calibratedTonalIcon = requireNotNull(capturedCalibratedTonalIcon)
            val ctx = "${pair.first}/${pair.second}"

            assertEquals("$ctx primary enabled containerColor preserved", capturedError, calibratedPrimary.containerColor)
            if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
                val glossHighlight = if (ColorContrast.relativeLuminance(surfaceOpaque) > 0.35) {
                    capturedSurfaceLowest
                } else {
                    capturedOnSurface
                }
                val glossed = ColorContrast.aeroGlossCompositedSurface(capturedError, glossHighlight)
                assertTrue(
                    "$ctx GLOSS custom button content must meet WCAG_AA_TEXT against glossed surface",
                    ColorContrast.contrastRatio(calibratedPrimary.contentColor, glossed) >= ColorContrast.WCAG_AA_TEXT,
                )
            } else {
                assertEquals("$ctx non-gloss primary enabled contentColor preserved", capturedOnError, calibratedPrimary.contentColor)
            }

            assertTrue(
                "$ctx custom primary disabled contrast < 3.0",
                ColorContrast.contrastRatio(calibratedPrimary.disabledContentColor, calibratedPrimary.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx custom outlined disabled contrast vs surface < 3.0",
                ColorContrast.contrastRatio(calibratedOutlined.disabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx default icon disabled contrast vs surface < 3.0",
                ColorContrast.contrastRatio(defaultIcon.disabledContentColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx custom icon disabled contrast vs cardSurface < 3.0",
                ColorContrast.contrastRatio(calibratedIcon.disabledContentColor, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx default tonal icon disabled contrast < 3.0",
                ColorContrast.contrastRatio(defaultTonalIcon.disabledContentColor, defaultTonalIcon.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx custom tonal icon disabled contrast < 3.0",
                ColorContrast.contrastRatio(calibratedTonalIcon.disabledContentColor, calibratedTonalIcon.disabledContainerColor) >= ColorContrast.WCAG_AA_CHROME,
            )

            val _ = composeRule.onNodeWithTag("custom_primary_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("custom_primary_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("custom_outlined_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("custom_icon_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("custom_icon_disabled").assertIsDisplayed().assertIsNotEnabled()
            val _ = composeRule.onNodeWithTag("custom_tonal_icon_enabled").assertIsDisplayed().assertIsEnabled()
            val _ = composeRule.onNodeWithTag("custom_tonal_icon_disabled").assertIsDisplayed().assertIsNotEnabled()
        }

        val _ = composeRule.onNodeWithTag("custom_primary_enabled").performClick()
        val _ = composeRule.onNodeWithTag("custom_icon_enabled").performClick()
        val _ = composeRule.onNodeWithTag("custom_tonal_icon_enabled").performClick()
        composeRule.waitForIdle()
        assertEquals(3, enabledClicks)
        assertEquals(0, disabledClicks)
    }

    @Test
    fun pressThemedTabRowRendersTransparentContainerBottomRuleAndRectangularUnderline() {
        var fixedSelected by mutableIntStateOf(0)
        var scrollableSelected by mutableIntStateOf(0)
        var pressLook: ResolvedLook? = null
        var filledLook: ResolvedLook? = null
        val overrideShape = RoundedCornerShape(4.dp)

        composeRule.setContent {
            Column(modifier = Modifier.fillMaxWidth()) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.PRESS,
                ) {
                    pressLook = LocalLinkpointLook.current
                    ThemedTabRow(
                        selectedTabIndex = fixedSelected,
                        modifier = Modifier.testTag("press_fixed_tab_row"),
                    ) {
                        ThemedTab(
                            selected = fixedSelected == 0,
                            onClick = { fixedSelected = 0 },
                            text = { Text("Events") },
                            modifier = Modifier.testTag("press_fixed_tab_0"),
                        )
                        ThemedTab(
                            selected = fixedSelected == 1,
                            onClick = { fixedSelected = 1 },
                            text = { Text("Watchdog") },
                            modifier = Modifier.testTag("press_fixed_tab_1"),
                        )
                    }
                    ThemedTabRow(
                        selectedTabIndex = scrollableSelected,
                        scrollable = true,
                        modifier = Modifier.testTag("press_scrollable_tab_row"),
                    ) {
                        listOf("Estate", "Covenant", "Terrain", "Access").forEachIndexed { index, label ->
                            ThemedTab(
                                selected = scrollableSelected == index,
                                onClick = { scrollableSelected = index },
                                text = { Text(label) },
                                modifier = Modifier.testTag("press_scrollable_tab_$index"),
                            )
                        }
                    }
                    ThemedTabRow(
                        selectedTabIndex = 0,
                        indicatorShape = overrideShape,
                        modifier = Modifier.testTag("press_override_tab_row"),
                    ) {
                        ThemedTab(
                            selected = true,
                            onClick = {},
                            text = { Text("Custom") },
                            modifier = Modifier.testTag("press_override_tab_0"),
                        )
                    }
                }
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    filledLook = LocalLinkpointLook.current
                    ThemedTabRow(
                        selectedTabIndex = 0,
                        modifier = Modifier.testTag("filled_fixed_tab_row"),
                    ) {
                        ThemedTab(
                            selected = true,
                            onClick = {},
                            text = { Text("Filled") },
                            modifier = Modifier.testTag("filled_fixed_tab_0"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resolvedPress = checkNotNull(pressLook)
        val resolvedFilled = checkNotNull(filledLook)
        assertEquals(SegStyle.TEXT, resolvedPress.look.seg)
        assertEquals(SegStyle.FILL, resolvedFilled.look.seg)

        val pressStyle = resolveThemedTabRowStyle(resolvedPress)
        assertEquals(Color.Transparent, pressStyle.containerColor)
        assertEquals(RectangleShape, pressStyle.indicatorShape)
        assertTrue(pressStyle.showDivider)
        assertEquals(resolvedPress.controlBorderWidth, pressStyle.dividerThickness)
        assertEquals(
            resolvedPress.headerDividerColor.copy(alpha = resolvedPress.segmentedDividerAlpha),
            pressStyle.dividerColor,
        )

        fun collectBackgroundColors(tag: String): List<Color> {
            val colors = mutableListOf<Color>()
            val root = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val queue = ArrayDeque<androidx.compose.ui.layout.LayoutInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                current.getModifierInfo().forEach { info ->
                    val mod = info.modifier
                    if (mod.javaClass.simpleName == "BackgroundElement") {
                        val colorField = mod.javaClass.declaredFields.firstOrNull { it.name == "color" }
                        if (colorField != null) {
                            colorField.isAccessible = true
                            val raw = colorField.get(mod)
                            val color = when (raw) {
                                is Color -> raw
                                is Long -> Color(raw.toULong())
                                else -> null
                            }
                            if (color != null) colors.add(color)
                        }
                    }
                }
                // Check only the row surface itself (root) and immediate layout children, not descendant text/indicator
                if (current === root) {
                    break
                }
            }
            return colors
        }

        fun layoutChildren(info: androidx.compose.ui.layout.LayoutInfo): List<androidx.compose.ui.layout.LayoutInfo> {
            val method = info.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren$")) && it.parameterCount == 0
            }
            val raw = method?.invoke(info) as? List<*> ?: return emptyList()
            return raw.filterIsInstance<androidx.compose.ui.layout.LayoutInfo>()
        }

        fun collectIndicatorShapes(tag: String): List<Shape> {
            val shapes = mutableListOf<Shape>()
            val root = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val queue = ArrayDeque<androidx.compose.ui.layout.LayoutInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                current.getModifierInfo().forEach { info ->
                    val mod = info.modifier
                    if (mod.javaClass.simpleName == "BackgroundElement") {
                        val colorField = mod.javaClass.declaredFields.firstOrNull { it.name == "color" }
                        val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" }
                        if (colorField != null && shapeField != null) {
                            colorField.isAccessible = true
                            shapeField.isAccessible = true
                            val rawColor = colorField.get(mod)
                            val color = when (rawColor) {
                                is Color -> rawColor
                                is Long -> Color(rawColor.toULong())
                                else -> null
                            }
                            val shape = shapeField.get(mod) as? Shape
                            if (color == pressStyle.contentColor && shape != null) {
                                shapes.add(shape)
                            }
                        }
                    }
                }
                layoutChildren(current).forEach { queue.add(it) }
            }
            return shapes
        }

        fun hasBottomDivider(tag: String): Boolean {
            val root = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
            val queue = ArrayDeque<androidx.compose.ui.layout.LayoutInfo>()
            queue.add(root)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                val hasDrawBehind = current.getModifierInfo().any { info ->
                    info.modifier.javaClass.simpleName == "DrawBehindElement"
                }
                if (hasDrawBehind && current.height in 1..4 && current.width > 0) {
                    return true
                }
                layoutChildren(current).forEach { queue.add(it) }
            }
            return false
        }

        val pressFixedBg = collectBackgroundColors("press_fixed_tab_row")
        assertTrue(
            "PRESS fixed ThemedTabRow must render with Color.Transparent container (not sectionSurface), got: $pressFixedBg",
            pressFixedBg.contains(Color.Transparent) && !pressFixedBg.contains(resolvedPress.sectionSurface),
        )
        val pressScrollableBg = collectBackgroundColors("press_scrollable_tab_row")
        assertTrue(
            "PRESS scrollable ThemedTabRow must render with Color.Transparent container (not sectionSurface), got: $pressScrollableBg",
            pressScrollableBg.contains(Color.Transparent) && !pressScrollableBg.contains(resolvedPress.sectionSurface),
        )
        val filledFixedBg = collectBackgroundColors("filled_fixed_tab_row")
        assertTrue(
            "M3_EXPRESSIVE SegStyle.FILL ThemedTabRow must retain filled sectionSurface container, got: $filledFixedBg",
            filledFixedBg.contains(resolvedFilled.sectionSurface),
        )

        assertTrue("PRESS fixed ThemedTabRow must display bottom divider", hasBottomDivider("press_fixed_tab_row"))
        assertTrue("PRESS scrollable ThemedTabRow must display bottom divider", hasBottomDivider("press_scrollable_tab_row"))

        assertTrue(
            "PRESS fixed ThemedTabRow active indicator must use RectangleShape",
            collectIndicatorShapes("press_fixed_tab_row").contains(RectangleShape),
        )
        assertTrue(
            "PRESS scrollable ThemedTabRow active indicator must use RectangleShape",
            collectIndicatorShapes("press_scrollable_tab_row").contains(RectangleShape),
        )
        assertTrue(
            "PRESS ThemedTabRow must respect explicit caller indicatorShape override",
            collectIndicatorShapes("press_override_tab_row").contains(overrideShape),
        )

        val _ = composeRule.onNodeWithTag("press_fixed_tab_0").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("press_fixed_tab_1").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithTag("press_scrollable_tab_1").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        assertEquals(1, fixedSelected)
        assertEquals(1, scrollableSelected)
    }

    private data class CapturedInteractiveOverlayDraw(
        val shape: Shape?,
        val drawBorder: Boolean?,
    )

    private fun collectModifierInfosForTag(tag: String): List<androidx.compose.ui.layout.ModifierInfo> {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        return node.layoutInfo.getModifierInfo()
    }

    private fun collectPointerHoverIcons(tag: String): List<PointerIcon> = collectModifierInfosForTag(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
        val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
        iconField.isAccessible = true
        iconField.get(mod) as? PointerIcon
    }

    private fun hasHoverableElement(tag: String): Boolean = collectModifierInfosForTag(tag).any { it.modifier.javaClass.simpleName == "HoverableElement" }

    private fun collectInteractiveOverlayDraws(tag: String): List<CapturedInteractiveOverlayDraw> = collectModifierInfosForTag(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedShape: Shape? = null
        var capturedDrawBorder: Boolean? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Shape -> capturedShape = value

                value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                    capturedDrawBorder = value

                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) {
            CapturedInteractiveOverlayDraw(shape = capturedShape, drawBorder = capturedDrawBorder)
        } else {
            null
        }
    }

    @Test
    fun pressHairlineChipAndBorderlessTabsSuppressBoxHoverBordersAndAlignOverlayShape() {
        val tabPacks = listOf(
            LayoutPacks.PRESS,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.TERMINAL,
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        val enabledChipInteraction = MutableInteractionSource()
        val disabledChipInteraction = MutableInteractionSource()
        val enabledTabInteraction = MutableInteractionSource()
        val disabledTabInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedChip(
                        onClick = {},
                        selected = true,
                        role = Role.Tab,
                        enabled = true,
                        interactionSource = enabledChipInteraction,
                        label = { Text("Press Hairline Chip") },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("press_hairline_chip_enabled"),
                    )
                    ThemedChip(
                        onClick = {},
                        selected = true,
                        role = Role.Tab,
                        enabled = false,
                        interactionSource = disabledChipInteraction,
                        label = { Text("Press Disabled Chip") },
                        playInteractionSound = false,
                        modifier = Modifier.testTag("press_hairline_chip_disabled"),
                    )
                    ThemedTabRow(selectedTabIndex = 0) {
                        ThemedTab(
                            selected = true,
                            onClick = {},
                            enabled = true,
                            text = { Text("Enabled Tab") },
                            interactionSource = enabledTabInteraction,
                            modifier = Modifier.testTag("interactive_tab_enabled"),
                        )
                        ThemedTab(
                            selected = false,
                            onClick = {},
                            enabled = false,
                            text = { Text("Disabled Tab") },
                            interactionSource = disabledTabInteraction,
                            modifier = Modifier.testTag("interactive_tab_disabled"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Press hairline chip (!chipsEnabled): RectangleShape overlay, drawBorder=false, PointerIcon.Hand.
        assertEquals(
            "Enabled Press hairline chip must attach PointerIcon.Hand",
            listOf(PointerIcon.Hand),
            collectPointerHoverIcons("press_hairline_chip_enabled"),
        )
        assertTrue(
            "Disabled Press hairline chip must not attach a pointer hover icon",
            collectPointerHoverIcons("press_hairline_chip_disabled").isEmpty(),
        )
        assertTrue(
            "Resting Press hairline chip must not attach interactive overlay draw",
            collectInteractiveOverlayDraws("press_hairline_chip_enabled").isEmpty(),
        )

        val chipHover = HoverInteraction.Enter()
        val disabledChipHover = HoverInteraction.Enter()
        scope.launch {
            enabledChipInteraction.emit(chipHover)
            disabledChipInteraction.emit(disabledChipHover)
        }
        composeRule.waitForIdle()

        val hoveredChipDraws = collectInteractiveOverlayDraws("press_hairline_chip_enabled")
        assertEquals("Hovered Press hairline chip must attach one interactive overlay", 1, hoveredChipDraws.size)
        assertEquals("Hovered Press hairline chip overlay must use RectangleShape", RectangleShape, hoveredChipDraws.single().shape)
        assertEquals("Hovered Press hairline chip must disable 4-sided box border", false, hoveredChipDraws.single().drawBorder)
        assertTrue(
            "Disabled Press hairline chip must stay inert on hover",
            collectInteractiveOverlayDraws("press_hairline_chip_disabled").isEmpty(),
        )

        val chipPress = PressInteraction.Press(Offset.Zero)
        scope.launch { enabledChipInteraction.emit(chipPress) }
        composeRule.waitForIdle()
        val pressedChipDraws = collectInteractiveOverlayDraws("press_hairline_chip_enabled")
        assertEquals("Pressed Press hairline chip must attach one interactive overlay", 1, pressedChipDraws.size)
        assertEquals("Pressed Press hairline chip overlay must use RectangleShape", RectangleShape, pressedChipDraws.single().shape)
        assertEquals("Pressed Press hairline chip must disable 4-sided box border", false, pressedChipDraws.single().drawBorder)

        scope.launch {
            enabledChipInteraction.emit(PressInteraction.Release(chipPress))
            enabledChipInteraction.emit(HoverInteraction.Exit(chipHover))
            disabledChipInteraction.emit(HoverInteraction.Exit(disabledChipHover))
        }
        composeRule.waitForIdle()

        // 2. ThemedTab across borderless (TEXT/PIVOT), bevel, and boxed FILL packs.
        for (pack in tabPacks) {
            activePack = pack
            composeRule.waitForIdle()

            assertEquals(
                "${pack.key} enabled ThemedTab must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                collectPointerHoverIcons("interactive_tab_enabled"),
            )
            assertTrue(
                "${pack.key} disabled ThemedTab must not attach pointer hover icon",
                collectPointerHoverIcons("interactive_tab_disabled").isEmpty(),
            )

            val tabHover = HoverInteraction.Enter()
            val disabledTabHover = HoverInteraction.Enter()
            scope.launch {
                enabledTabInteraction.emit(tabHover)
                disabledTabInteraction.emit(disabledTabHover)
            }
            composeRule.waitForIdle()

            val expectedDrawBorder = pack == LayoutPacks.M3_EXPRESSIVE || pack == LayoutPacks.TERMINAL
            val tabDraws = collectInteractiveOverlayDraws("interactive_tab_enabled")
            assertEquals("${pack.key} hovered ThemedTab must attach one interactive overlay", 1, tabDraws.size)
            assertEquals(
                "${pack.key} hovered ThemedTab drawBorder mismatch",
                expectedDrawBorder,
                tabDraws.single().drawBorder,
            )
            assertTrue(
                "${pack.key} disabled ThemedTab must stay inert on hover",
                collectInteractiveOverlayDraws("interactive_tab_disabled").isEmpty(),
            )

            scope.launch {
                enabledTabInteraction.emit(HoverInteraction.Exit(tabHover))
                disabledTabInteraction.emit(HoverInteraction.Exit(disabledTabHover))
            }
            composeRule.waitForIdle()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedSegmentedSelectorWiresHoverOverlayAndPointerIconWithBorderlessTabPolicy() {
        val selectorPacks = listOf(
            LayoutPacks.PRESS,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
            LayoutPacks.SKEUOMORPH,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.TERMINAL,
        )
        var activePack by mutableStateOf(LayoutPacks.PRESS)
        var selectedOption by mutableStateOf("friends")
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedSegmentedSelector(
                        options = listOf(
                            ThemedSegmentedOption(
                                value = "friends",
                                label = "Friends",
                                enabled = true,
                                testTag = "seg_opt_enabled",
                            ),
                            ThemedSegmentedOption(
                                value = "groups",
                                label = "Groups",
                                enabled = false,
                                testTag = "seg_opt_disabled",
                            ),
                        ),
                        selectedValue = selectedOption,
                        onSelect = { selectedOption = it },
                    )
                }
            }
        }

        for (pack in selectorPacks) {
            activePack = pack
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val expectedDrawBorder = pack == LayoutPacks.M3_EXPRESSIVE || pack == LayoutPacks.TERMINAL

            assertTrue(
                "${pack.key} enabled segment must attach HoverableElement",
                hasHoverableElement("seg_opt_enabled"),
            )
            assertEquals(
                "${pack.key} enabled segment must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                collectPointerHoverIcons("seg_opt_enabled"),
            )
            assertFalse(
                "${pack.key} disabled segment must not attach HoverableElement",
                hasHoverableElement("seg_opt_disabled"),
            )
            assertTrue(
                "${pack.key} disabled segment must not attach pointer hover icon",
                collectPointerHoverIcons("seg_opt_disabled").isEmpty(),
            )
            assertTrue(
                "${pack.key} resting enabled segment must not attach interactive overlay draw",
                collectInteractiveOverlayDraws("seg_opt_enabled").isEmpty(),
            )

            val _ = composeRule.onNodeWithTag("seg_opt_enabled").performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()

            val hoveredDraws = collectInteractiveOverlayDraws("seg_opt_enabled")
            assertEquals("${pack.key} hovered segment must attach one interactive overlay", 1, hoveredDraws.size)
            assertEquals(
                "${pack.key} hovered segment overlay shape must match segShape",
                look.segShape,
                hoveredDraws.single().shape,
            )
            assertEquals(
                "${pack.key} hovered segment drawBorder mismatch",
                expectedDrawBorder,
                hoveredDraws.single().drawBorder,
            )

            val _ = composeRule.onNodeWithTag("seg_opt_enabled").performMouseInput {
                exit()
            }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} segment must clear interactive overlay after pointer exit",
                collectInteractiveOverlayDraws("seg_opt_enabled").isEmpty(),
            )

            val _ = composeRule.onNodeWithTag("seg_opt_disabled").performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} disabled segment must remain visually inert on hover",
                collectInteractiveOverlayDraws("seg_opt_disabled").isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("seg_opt_disabled").performMouseInput {
                exit()
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun rememberThemedControlStateTokensCalibratesForFrostedHostsAndHonorsGlassEffectsToggle() {
        var layoutPack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var glassEnabled by mutableStateOf(true)
        var inFrostedHost by mutableStateOf(true)

        var observedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var expectedFrosted by mutableStateOf<ThemedControlStateTokens?>(null)
        var expectedOpaque by mutableStateOf<ThemedControlStateTokens?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("aero"),
                layout = layoutPack,
            ) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                    LocalFrostedBackdropHost provides inFrostedHost,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    observedTokens = rememberThemedControlStateTokens()
                    expectedFrosted = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = false,
                        frostedBackdrop = true,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                    )
                    expectedOpaque = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        trackFill = lp.trackFill,
                        highContrast = false,
                        frostedBackdrop = false,
                        isLight = lp.isLight,
                        specularHighlight = lp.specularHighlight,
                    )
                }
            }
        }

        // 1. Frosted pack + frosted host + glass enabled -> frosted-calibrated tokens.
        composeRule.waitForIdle()
        assertEquals(
            "Frosted host with LocalGlassEffectsEnabled=true must return frosted-calibrated tokens",
            expectedFrosted,
            observedTokens,
        )

        // 2. Frosted pack + glass disabled -> opaque-calibrated tokens even inside frosted host.
        glassEnabled = false
        composeRule.waitForIdle()
        assertEquals(
            "LocalGlassEffectsEnabled=false must return opaque-calibrated tokens",
            expectedOpaque,
            observedTokens,
        )

        // 3. Frosted pack outside explicit frosted host + glass enabled -> frosted-calibrated tokens.
        glassEnabled = true
        inFrostedHost = false
        composeRule.waitForIdle()
        assertEquals(
            "SurfaceTreatment.FROSTED with LocalGlassEffectsEnabled=true must return frosted-calibrated tokens",
            expectedFrosted,
            observedTokens,
        )

        // 4. Opaque pack outside frosted host + glass enabled -> opaque-calibrated tokens.
        layoutPack = LayoutPacks.SWISS
        inFrostedHost = false
        glassEnabled = true
        composeRule.waitForIdle()
        assertEquals(
            "Opaque layout pack outside frosted host must return opaque-calibrated tokens",
            expectedOpaque,
            observedTokens,
        )

        // 5. Opaque pack inside explicit frosted host + glass enabled -> frosted-calibrated tokens.
        inFrostedHost = true
        composeRule.waitForIdle()
        assertEquals(
            "Explicit LocalFrostedBackdropHost=true with LocalGlassEffectsEnabled=true must return frosted-calibrated tokens",
            expectedFrosted,
            observedTokens,
        )

        // 6. Opaque pack inside explicit frosted host + glass disabled -> opaque-calibrated tokens.
        glassEnabled = false
        composeRule.waitForIdle()
        assertEquals(
            "Explicit LocalFrostedBackdropHost=true with LocalGlassEffectsEnabled=false must return opaque-calibrated tokens",
            expectedOpaque,
            observedTokens,
        )
    }

    private fun layoutChildrenOf(info: androidx.compose.ui.layout.LayoutInfo): List<androidx.compose.ui.layout.LayoutInfo> {
        val method = info.javaClass.methods.firstOrNull {
            (it.name == "getChildren" || it.name.startsWith("getChildren$")) && it.parameterCount == 0
        }
        val raw = method?.invoke(info) as? List<*> ?: return emptyList()
        return raw.filterIsInstance<androidx.compose.ui.layout.LayoutInfo>()
    }

    private fun extractInteractiveOverlayDraws(
        modifiers: List<androidx.compose.ui.layout.ModifierInfo>,
    ): List<CapturedInteractiveOverlayDraw> = modifiers.mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedShape: Shape? = null
        var capturedDrawBorder: Boolean? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Shape -> capturedShape = value

                value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                    capturedDrawBorder = value

                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) {
            CapturedInteractiveOverlayDraw(shape = capturedShape, drawBorder = capturedDrawBorder)
        } else {
            null
        }
    }

    private fun collectDescendantInteractiveOverlayDraws(tag: String): List<CapturedInteractiveOverlayDraw> {
        val root = composeRule.onNodeWithTag(tag).fetchSemanticsNode().layoutInfo
        val results = mutableListOf<CapturedInteractiveOverlayDraw>()
        val queue = ArrayDeque<androidx.compose.ui.layout.LayoutInfo>()
        layoutChildrenOf(root).forEach { queue.add(it) }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            results += extractInteractiveOverlayDraws(current.getModifierInfo())
            layoutChildrenOf(current).forEach { queue.add(it) }
        }
        return results
    }

    private fun resolveRenderedTextColor(text: String): Color {
        val node = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
        val results = mutableListOf<TextLayoutResult>()
        val _ = action?.action?.invoke(results)
        return requireNotNull(results.firstOrNull()) {
            "Expected TextLayoutResult for '$text'"
        }.layoutInput.style.color
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun toggleRowsWireInteractiveStateIndicatorFlagsAndDisabledTokensAcrossThemeFamilies() {
        val themePairs = listOf(
            "cyber_ice" to "m3_expressive",
            "paper" to "editorial",
            "noir" to "brutalist",
            "aero" to "liquid_glass",
            "win95_classic" to "win95",
        )
        var activePair by mutableStateOf(themePairs.first())
        var switchChecked by mutableStateOf(false)
        var checkboxChecked by mutableStateOf(false)
        var radioSelected by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedOnSurface by mutableStateOf(Color.Unspecified)
        var capturedOnSurfaceVariant by mutableStateOf(Color.Unspecified)
        var capturedSurface by mutableStateOf(Color.Unspecified)

        composeRule.setContent {
            val (paletteKey, packKey) = activePair
            LinkpointTheme(
                palette = Palettes.requireByKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedLook = look
                capturedTokens = rememberThemedControlStateTokens()
                capturedOnSurface = cs.onSurface
                capturedOnSurfaceVariant = cs.onSurfaceVariant
                capturedSurface = cs.surface

                Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedSwitchRow(
                        title = "Switch Enabled",
                        summary = "Switch Enabled Summary",
                        checked = switchChecked,
                        onCheckedChange = { switchChecked = it },
                        enabled = true,
                        modifier = Modifier.testTag("toggle_switch_enabled"),
                    )
                    ThemedSwitchRow(
                        title = "Switch Disabled",
                        summary = "Switch Disabled Summary",
                        checked = false,
                        onCheckedChange = {},
                        enabled = false,
                        modifier = Modifier.testTag("toggle_switch_disabled"),
                    )
                    ThemedCheckboxRow(
                        title = "Checkbox Enabled",
                        summary = "Checkbox Enabled Summary",
                        checked = checkboxChecked,
                        onCheckedChange = { checkboxChecked = it },
                        enabled = true,
                        modifier = Modifier.testTag("toggle_checkbox_enabled"),
                    )
                    ThemedCheckboxRow(
                        title = "Checkbox Disabled",
                        summary = "Checkbox Disabled Summary",
                        checked = false,
                        onCheckedChange = {},
                        enabled = false,
                        modifier = Modifier.testTag("toggle_checkbox_disabled"),
                    )
                    ThemedRadioRow(
                        title = "Radio Enabled",
                        summary = "Radio Enabled Summary",
                        selected = radioSelected,
                        onClick = { radioSelected = true },
                        enabled = true,
                        modifier = Modifier.testTag("toggle_radio_enabled"),
                    )
                    ThemedRadioRow(
                        title = "Radio Disabled",
                        summary = "Radio Disabled Summary",
                        selected = false,
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.testTag("toggle_radio_disabled"),
                    )
                }
            }
        }

        for (pair in themePairs) {
            activePair = pair
            composeRule.waitForIdle()

            val ctx = "${pair.first}/${pair.second}"
            val look = requireNotNull(capturedLook)
            val tokens = requireNotNull(capturedTokens)
            val surfaceOpaque = capturedSurface.copy(alpha = 1f)

            assertNotEquals(
                "$ctx disabled row title token must differ from enabled onSurface",
                capturedOnSurface,
                tokens.listRowDisabledTitleColor,
            )
            assertTrue(
                "$ctx listRowDisabledTitleColor must meet WCAG_AA_CHROME against surface",
                ColorContrast.contrastRatio(tokens.listRowDisabledTitleColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "$ctx disabledSupportingTextColor must meet WCAG_AA_CHROME against surface",
                ColorContrast.contrastRatio(tokens.disabledSupportingTextColor, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )

            data class ToggleRowSpec(
                val name: String,
                val enabledTag: String,
                val disabledTag: String,
                val enabledTitle: String,
                val enabledSummary: String,
                val disabledTitle: String,
                val disabledSummary: String,
                val indicatorShape: Shape,
            )

            val specs = listOf(
                ToggleRowSpec(
                    name = "ThemedSwitchRow",
                    enabledTag = "toggle_switch_enabled",
                    disabledTag = "toggle_switch_disabled",
                    enabledTitle = "Switch Enabled",
                    enabledSummary = "Switch Enabled Summary",
                    disabledTitle = "Switch Disabled",
                    disabledSummary = "Switch Disabled Summary",
                    indicatorShape = look.controlTrackShape,
                ),
                ToggleRowSpec(
                    name = "ThemedCheckboxRow",
                    enabledTag = "toggle_checkbox_enabled",
                    disabledTag = "toggle_checkbox_disabled",
                    enabledTitle = "Checkbox Enabled",
                    enabledSummary = "Checkbox Enabled Summary",
                    disabledTitle = "Checkbox Disabled",
                    disabledSummary = "Checkbox Disabled Summary",
                    indicatorShape = look.checkboxShape,
                ),
                ToggleRowSpec(
                    name = "ThemedRadioRow",
                    enabledTag = "toggle_radio_enabled",
                    disabledTag = "toggle_radio_disabled",
                    enabledTitle = "Radio Enabled",
                    enabledSummary = "Radio Enabled Summary",
                    disabledTitle = "Radio Disabled",
                    disabledSummary = "Radio Disabled Summary",
                    indicatorShape = look.radioShape,
                ),
            )

            for (spec in specs) {
                // Enabled row resting state: hoverable + hand cursor, no overlay on row or child indicator.
                assertTrue(
                    "$ctx ${spec.name} enabled row must attach HoverableElement",
                    hasHoverableElement(spec.enabledTag),
                )
                assertEquals(
                    "$ctx ${spec.name} enabled row must attach PointerIcon.Hand",
                    listOf(PointerIcon.Hand),
                    collectPointerHoverIcons(spec.enabledTag),
                )
                assertTrue(
                    "$ctx ${spec.name} resting enabled row must not attach interactive overlay",
                    collectInteractiveOverlayDraws(spec.enabledTag).isEmpty(),
                )
                assertTrue(
                    "$ctx ${spec.name} resting child indicator must not attach interactive overlay",
                    collectDescendantInteractiveOverlayDraws(spec.enabledTag).isEmpty(),
                )

                // Hovering enabled row activates overlay on both row (tileShape) and child Skin*Indicator.
                val _ = composeRule.onNodeWithTag(spec.enabledTag).performMouseInput {
                    enter(center)
                }
                composeRule.waitForIdle()

                val hoveredRowDraws = collectInteractiveOverlayDraws(spec.enabledTag)
                assertEquals(
                    "$ctx ${spec.name} hovered row must attach one interactive overlay",
                    1,
                    hoveredRowDraws.size,
                )
                assertEquals(
                    "$ctx ${spec.name} hovered row overlay shape must match tileShape",
                    look.tileShape,
                    hoveredRowDraws.single().shape,
                )
                val hoveredIndicatorDraws = collectDescendantInteractiveOverlayDraws(spec.enabledTag)
                assertEquals(
                    "$ctx ${spec.name} hovered child indicator must attach one interactive overlay",
                    1,
                    hoveredIndicatorDraws.size,
                )
                assertEquals(
                    "$ctx ${spec.name} hovered child indicator shape mismatch",
                    spec.indicatorShape,
                    hoveredIndicatorDraws.single().shape,
                )

                // Pressing enabled row keeps interactive overlay active on row and child indicator.
                val _ = composeRule.onNodeWithTag(spec.enabledTag).performMouseInput {
                    press()
                }
                composeRule.waitForIdle()
                assertEquals(
                    "$ctx ${spec.name} pressed row must attach one interactive overlay",
                    1,
                    collectInteractiveOverlayDraws(spec.enabledTag).size,
                )
                assertEquals(
                    "$ctx ${spec.name} pressed child indicator must attach one interactive overlay",
                    1,
                    collectDescendantInteractiveOverlayDraws(spec.enabledTag).size,
                )

                val _ = composeRule.onNodeWithTag(spec.enabledTag).performMouseInput {
                    release()
                    exit()
                }
                composeRule.waitForIdle()
                assertTrue(
                    "$ctx ${spec.name} row must clear interactive overlay after release and exit",
                    collectInteractiveOverlayDraws(spec.enabledTag).isEmpty(),
                )
                assertTrue(
                    "$ctx ${spec.name} child indicator must clear interactive overlay after release and exit",
                    collectDescendantInteractiveOverlayDraws(spec.enabledTag).isEmpty(),
                )

                // Disabled row: no hoverable, no hand cursor, visually inert on pointer hover.
                assertFalse(
                    "$ctx ${spec.name} disabled row must not attach HoverableElement",
                    hasHoverableElement(spec.disabledTag),
                )
                assertTrue(
                    "$ctx ${spec.name} disabled row must not attach pointer hover icon",
                    collectPointerHoverIcons(spec.disabledTag).isEmpty(),
                )
                val _ = composeRule.onNodeWithTag(spec.disabledTag).performMouseInput {
                    enter(center)
                }
                composeRule.waitForIdle()
                assertTrue(
                    "$ctx ${spec.name} disabled row must remain inert on hover",
                    collectInteractiveOverlayDraws(spec.disabledTag).isEmpty(),
                )
                assertTrue(
                    "$ctx ${spec.name} disabled child indicator must remain inert on hover",
                    collectDescendantInteractiveOverlayDraws(spec.disabledTag).isEmpty(),
                )
                val _ = composeRule.onNodeWithTag(spec.disabledTag).performMouseInput {
                    exit()
                }
                composeRule.waitForIdle()

                // Verify enabled vs disabled title and summary text colors use stateTokens.
                assertEquals(
                    "$ctx ${spec.name} enabled title color",
                    capturedOnSurface,
                    resolveRenderedTextColor(spec.enabledTitle),
                )
                assertEquals(
                    "$ctx ${spec.name} enabled summary color",
                    capturedOnSurfaceVariant,
                    resolveRenderedTextColor(spec.enabledSummary),
                )
                assertEquals(
                    "$ctx ${spec.name} disabled title must use listRowDisabledTitleColor",
                    tokens.listRowDisabledTitleColor,
                    resolveRenderedTextColor(spec.disabledTitle),
                )
                assertEquals(
                    "$ctx ${spec.name} disabled summary must use disabledSupportingTextColor",
                    tokens.disabledSupportingTextColor,
                    resolveRenderedTextColor(spec.disabledSummary),
                )
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedHudChipExposesHoverAndPressOverlaysWhenEnabledAndSuppressesWhenDisabled() {
        val chipPacks = listOf(
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
            LayoutPacks.SKEUOMORPH,
        )
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    ThemedHudChip(
                        label = "Camera",
                        onClick = {},
                        enabled = true,
                        modifier = Modifier.testTag("hud_chip_enabled"),
                    )
                    ThemedHudChip(
                        label = "Locked",
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.testTag("hud_chip_disabled"),
                    )
                }
            }
        }

        for (pack in chipPacks) {
            activePack = pack
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val expectedDrawBorder = pack == LayoutPacks.M3_EXPRESSIVE

            assertTrue(
                "${pack.key} enabled ThemedHudChip must attach HoverableElement",
                hasHoverableElement("hud_chip_enabled"),
            )
            assertEquals(
                "${pack.key} enabled ThemedHudChip must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                collectPointerHoverIcons("hud_chip_enabled"),
            )
            assertFalse(
                "${pack.key} disabled ThemedHudChip must not attach HoverableElement",
                hasHoverableElement("hud_chip_disabled"),
            )
            assertTrue(
                "${pack.key} disabled ThemedHudChip must not attach pointer hover icon",
                collectPointerHoverIcons("hud_chip_disabled").isEmpty(),
            )
            assertTrue(
                "${pack.key} resting enabled ThemedHudChip must not attach interactive overlay draw",
                collectInteractiveOverlayDraws("hud_chip_enabled").isEmpty(),
            )

            val _ = composeRule.onNodeWithTag("hud_chip_enabled").performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()

            val hoveredDraws = collectInteractiveOverlayDraws("hud_chip_enabled")
            assertEquals("${pack.key} hovered ThemedHudChip must attach one interactive overlay", 1, hoveredDraws.size)
            assertEquals(
                "${pack.key} hovered ThemedHudChip overlay shape must match chipShape",
                look.chipShape,
                hoveredDraws.single().shape,
            )
            assertEquals(
                "${pack.key} hovered ThemedHudChip drawBorder mismatch",
                expectedDrawBorder,
                hoveredDraws.single().drawBorder,
            )

            val _ = composeRule.onNodeWithTag("hud_chip_enabled").performMouseInput {
                press()
            }
            composeRule.waitForIdle()
            val pressedDraws = collectInteractiveOverlayDraws("hud_chip_enabled")
            assertEquals("${pack.key} pressed ThemedHudChip must attach one interactive overlay", 1, pressedDraws.size)
            assertEquals(
                "${pack.key} pressed ThemedHudChip drawBorder mismatch",
                expectedDrawBorder,
                pressedDraws.single().drawBorder,
            )

            val _ = composeRule.onNodeWithTag("hud_chip_enabled").performMouseInput {
                release()
                exit()
            }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} ThemedHudChip must clear interactive overlay after pointer exit",
                collectInteractiveOverlayDraws("hud_chip_enabled").isEmpty(),
            )

            val _ = composeRule.onNodeWithTag("hud_chip_disabled").performMouseInput {
                enter(center)
            }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} disabled ThemedHudChip must remain visually inert on hover",
                collectInteractiveOverlayDraws("hud_chip_disabled").isEmpty(),
            )
            val _ = composeRule.onNodeWithTag("hud_chip_disabled").performMouseInput {
                exit()
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun themedClickableSurfaceExposesHoverAndPressOverlaysAndRespectsHighContrast() {
        val surfacePacks = listOf(
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.WIN95,
            LayoutPacks.SKEUOMORPH,
        )
        var activePack by mutableStateOf(LayoutPacks.M3_EXPRESSIVE)
        var highContrast by mutableStateOf(false)
        lateinit var scope: CoroutineScope
        val enabledInteraction = MutableInteractionSource()
        val disabledInteraction = MutableInteractionSource()

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalHighContrastEnabled provides highContrast) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedClickableSurface(
                            onClick = {},
                            enabled = true,
                            interactionSource = enabledInteraction,
                            modifier = Modifier.testTag("clickable_surface_enabled"),
                        ) {
                            Text("Settings Tile")
                        }
                        ThemedClickableSurface(
                            onClick = {},
                            enabled = false,
                            interactionSource = disabledInteraction,
                            modifier = Modifier.testTag("clickable_surface_disabled"),
                        ) {
                            Text("Disabled Tile")
                        }
                    }
                }
            }
        }

        for (pack in surfacePacks) {
            activePack = pack
            highContrast = pack == LayoutPacks.M3_EXPRESSIVE
            composeRule.waitForIdle()

            val expectedDrawBorder = pack == LayoutPacks.M3_EXPRESSIVE

            assertTrue(
                "${pack.key} enabled ThemedClickableSurface must attach HoverableElement",
                hasHoverableElement("clickable_surface_enabled"),
            )
            assertEquals(
                "${pack.key} enabled ThemedClickableSurface must attach PointerIcon.Hand",
                listOf(PointerIcon.Hand),
                collectPointerHoverIcons("clickable_surface_enabled"),
            )
            assertFalse(
                "${pack.key} disabled ThemedClickableSurface must not attach HoverableElement",
                hasHoverableElement("clickable_surface_disabled"),
            )
            assertTrue(
                "${pack.key} disabled ThemedClickableSurface must not attach pointer hover icon",
                collectPointerHoverIcons("clickable_surface_disabled").isEmpty(),
            )
            assertTrue(
                "${pack.key} resting enabled ThemedClickableSurface must not attach interactive overlay draw",
                collectInteractiveOverlayDraws("clickable_surface_enabled").isEmpty(),
            )

            val hover = HoverInteraction.Enter()
            val disabledHover = HoverInteraction.Enter()
            scope.launch {
                enabledInteraction.emit(hover)
                disabledInteraction.emit(disabledHover)
            }
            composeRule.waitForIdle()

            val hoveredDraws = collectInteractiveOverlayDraws("clickable_surface_enabled")
            assertEquals("${pack.key} hovered ThemedClickableSurface must attach one interactive overlay", 1, hoveredDraws.size)
            assertEquals(
                "${pack.key} hovered ThemedClickableSurface drawBorder mismatch",
                expectedDrawBorder,
                hoveredDraws.single().drawBorder,
            )
            assertTrue(
                "${pack.key} disabled ThemedClickableSurface must remain inert on hover",
                collectInteractiveOverlayDraws("clickable_surface_disabled").isEmpty(),
            )

            val press = PressInteraction.Press(Offset.Zero)
            scope.launch { enabledInteraction.emit(press) }
            composeRule.waitForIdle()
            val pressedDraws = collectInteractiveOverlayDraws("clickable_surface_enabled")
            assertEquals("${pack.key} pressed ThemedClickableSurface must attach one interactive overlay", 1, pressedDraws.size)
            assertEquals(
                "${pack.key} pressed ThemedClickableSurface drawBorder mismatch",
                expectedDrawBorder,
                pressedDraws.single().drawBorder,
            )

            scope.launch {
                enabledInteraction.emit(PressInteraction.Release(press))
                enabledInteraction.emit(HoverInteraction.Exit(hover))
                disabledInteraction.emit(HoverInteraction.Exit(disabledHover))
            }
            composeRule.waitForIdle()
            assertTrue(
                "${pack.key} ThemedClickableSurface must clear interactive overlay after release/exit",
                collectInteractiveOverlayDraws("clickable_surface_enabled").isEmpty(),
            )
        }
    }

    private fun collectSubtreeDisabledAlphas(root: LayoutInfo): List<Float> {
        val alphas = mutableListOf<Float>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            current.getModifierInfo().forEach { info ->
                val mod = info.modifier
                val alphaField = mod.javaClass.declaredFields.firstOrNull {
                    it.name == "alpha" && (it.type == Float::class.javaPrimitiveType || it.type == Float::class.java)
                }
                if (alphaField != null) {
                    alphaField.isAccessible = true
                    val value = alphaField.get(mod) as? Float
                    if (value != null && value < 1f) {
                        alphas.add(value)
                    }
                }
                if (mod is ThemedEnabledStateElement) {
                    val coord = info.coordinates
                    val nodeGetter = coord.javaClass.methods.firstOrNull {
                        it.name == "getLayoutModifierNode" && it.parameterCount == 0
                    }
                    val node = nodeGetter?.invoke(coord) as? ThemedEnabledStateNode
                    if (node != null && node.lastAppliedAlpha < 1f) {
                        alphas.add(node.lastAppliedAlpha)
                    }
                }
            }
            val getChildren = current.javaClass.methods.firstOrNull {
                (it.name == "getChildren" || it.name.startsWith("getChildren$")) && it.parameterCount == 0
            }
            val children = (getChildren?.invoke(current) as? List<*>)?.filterIsInstance<LayoutInfo>().orEmpty()
            queue.addAll(children)
        }
        return alphas
    }

    @Test
    fun themedEnabledStateModifierResolvesHighContrastAlphaFromCompositionLocalAndHonorsExplicitOverride() {
        val baseModifier = Modifier.padding(4.dp)
        assertSame(
            "Enabled modifier must remain a no-op returning the original instance",
            baseModifier,
            baseModifier.themedEnabledState(enabled = true),
        )
        assertNotEquals(
            "Disabled modifier without explicit alpha must attach ThemedEnabledStateElement",
            baseModifier,
            baseModifier.themedEnabledState(enabled = false),
        )

        var highContrastOverride by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.ALL.first(),
                highContrastOverride = highContrastOverride,
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedEnabledState(enabled = false)
                            .testTag("auto_disabled_box"),
                    )
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedEnabledState(enabled = false, disabledAlpha = 0.72f)
                            .testTag("override_disabled_box"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stdAlphas = collectSubtreeDisabledAlphas(
            composeRule.onNodeWithTag("auto_disabled_box", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Standard mode must resolve DISABLED_ALPHA (0.45f), got $stdAlphas",
            stdAlphas.any { kotlin.math.abs(it - ThemedControlStateTokens.DISABLED_ALPHA) < 0.001f },
        )
        val stdOverrideAlphas = collectSubtreeDisabledAlphas(
            composeRule.onNodeWithTag("override_disabled_box", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Explicit disabledAlpha override must remain 0.72f, got $stdOverrideAlphas",
            stdOverrideAlphas.any { kotlin.math.abs(it - 0.72f) < 0.001f },
        )

        highContrastOverride = true
        composeRule.waitForIdle()
        val hcAlphas = collectSubtreeDisabledAlphas(
            composeRule.onNodeWithTag("auto_disabled_box", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "High-contrast mode must resolve HIGH_CONTRAST_DISABLED_ALPHA (0.65f), got $hcAlphas",
            hcAlphas.any { kotlin.math.abs(it - ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA) < 0.001f },
        )
        val hcOverrideAlphas = collectSubtreeDisabledAlphas(
            composeRule.onNodeWithTag("override_disabled_box", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Explicit disabledAlpha override must remain 0.72f in high contrast, got $hcOverrideAlphas",
            hcOverrideAlphas.any { kotlin.math.abs(it - 0.72f) < 0.001f },
        )

        highContrastOverride = false
        composeRule.waitForIdle()
        val restoredAlphas = collectSubtreeDisabledAlphas(
            composeRule.onNodeWithTag("auto_disabled_box", useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
        )
        assertTrue(
            "Returning to standard mode must restore DISABLED_ALPHA (0.45f), got $restoredAlphas",
            restoredAlphas.any { kotlin.math.abs(it - ThemedControlStateTokens.DISABLED_ALPHA) < 0.001f },
        )
    }

    @Test
    fun disabledSkinIndicatorsAndToolPanelCloseButtonsUseHighContrastDisabledAlpha() {
        var highContrastOverride by mutableStateOf(true)
        var observedStateTokens by mutableStateOf<ThemedControlStateTokens?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
                highContrastOverride = highContrastOverride,
            ) {
                observedStateTokens = rememberThemedControlStateTokens()
                Column(modifier = Modifier.padding(8.dp)) {
                    Box(modifier = Modifier.testTag("hc_disabled_switch")) {
                        SkinSwitchIndicator(checked = true, enabled = false)
                    }
                    Box(modifier = Modifier.testTag("hc_disabled_checkbox")) {
                        SkinCheckboxIndicator(checked = true, enabled = false)
                    }
                    Box(modifier = Modifier.testTag("hc_disabled_radio")) {
                        SkinRadioIndicator(selected = true, enabled = false)
                    }
                    Box(modifier = Modifier.testTag("hc_disabled_bevel_close_wrapper")) {
                        ToolPanelCloseButton(
                            onClose = {},
                            contentDescription = "Close Bevel Disabled",
                            closeStyle = PanelCloseStyle.BEVELED_SQUARE,
                            tint = MaterialTheme.colorScheme.onSurface,
                            iconSize = 13.dp,
                            closeTestTag = "hc_disabled_bevel_close",
                            playInteractionSound = false,
                            closeEnabled = false,
                        )
                    }
                    ToolPanelCloseButton(
                        onClose = {},
                        contentDescription = "Close Icon Disabled",
                        closeStyle = PanelCloseStyle.ICON_BUTTON,
                        tint = MaterialTheme.colorScheme.onSurface,
                        iconSize = 18.dp,
                        closeTestTag = "hc_disabled_icon_close",
                        playInteractionSound = false,
                        closeEnabled = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val hcAlpha = ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
        assertEquals(hcAlpha, requireNotNull(observedStateTokens).disabledAlpha, 0.0001f)

        for (tag in listOf("hc_disabled_switch", "hc_disabled_checkbox", "hc_disabled_radio", "hc_disabled_bevel_close_wrapper")) {
            val alphas = collectSubtreeDisabledAlphas(
                composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "$tag must render at $hcAlpha alpha in high contrast, got $alphas",
                alphas.any { kotlin.math.abs(it - hcAlpha) < 0.001f },
            )
        }
        val _ = composeRule.onNodeWithContentDescription("Close Icon Disabled")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        highContrastOverride = false
        composeRule.waitForIdle()
        val stdAlpha = ThemedControlStateTokens.DISABLED_ALPHA
        assertEquals(stdAlpha, requireNotNull(observedStateTokens).disabledAlpha, 0.0001f)

        for (tag in listOf("hc_disabled_switch", "hc_disabled_checkbox", "hc_disabled_radio", "hc_disabled_bevel_close_wrapper")) {
            val alphas = collectSubtreeDisabledAlphas(
                composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().layoutInfo,
            )
            assertTrue(
                "$tag must render at $stdAlpha alpha in standard mode, got $alphas",
                alphas.any { kotlin.math.abs(it - stdAlpha) < 0.001f },
            )
        }
    }

    @Test
    fun themedAudioModifiersEmitAudioHoverPressOverlaysAndSuppressWhenDisabled() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var clickCount = 0
        var selected by mutableStateOf(false)
        var toggled by mutableStateOf(false)
        var disabledClickCount = 0
        var disabledSelectCount = 0
        var disabledToggleCount = 0

        val clickInteraction = MutableInteractionSource()
        val selectInteraction = MutableInteractionSource()
        val toggleInteraction = MutableInteractionSource()
        val disabledClickInteraction = MutableInteractionSource()
        val disabledSelectInteraction = MutableInteractionSource()
        val disabledToggleInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioClickable(
                                    interactionSource = clickInteraction,
                                    role = Role.Button,
                                    onClick = { clickCount++ },
                                )
                                .testTag("themed_audio_click_enabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioClickable(
                                    enabled = false,
                                    interactionSource = disabledClickInteraction,
                                    role = Role.Button,
                                    onClick = { disabledClickCount++ },
                                )
                                .testTag("themed_audio_click_disabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioSelectable(
                                    selected = selected,
                                    interactionSource = selectInteraction,
                                    role = Role.Tab,
                                    onClick = { selected = !selected },
                                )
                                .testTag("themed_audio_select_enabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioSelectable(
                                    selected = false,
                                    enabled = false,
                                    interactionSource = disabledSelectInteraction,
                                    role = Role.Tab,
                                    onClick = { disabledSelectCount++ },
                                )
                                .testTag("themed_audio_select_disabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioToggleable(
                                    value = toggled,
                                    interactionSource = toggleInteraction,
                                    role = Role.Switch,
                                    onValueChange = { toggled = it },
                                )
                                .testTag("themed_audio_toggle_enabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioToggleable(
                                    value = false,
                                    enabled = false,
                                    interactionSource = disabledToggleInteraction,
                                    role = Role.Switch,
                                    onValueChange = { disabledToggleCount++ },
                                )
                                .testTag("themed_audio_toggle_disabled"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val enabledCases = listOf(
            "themed_audio_click_enabled" to clickInteraction,
            "themed_audio_select_enabled" to selectInteraction,
            "themed_audio_toggle_enabled" to toggleInteraction,
        )
        val disabledCases = listOf(
            "themed_audio_click_disabled" to disabledClickInteraction,
            "themed_audio_select_disabled" to disabledSelectInteraction,
            "themed_audio_toggle_disabled" to disabledToggleInteraction,
        )

        for ((tag, interaction) in enabledCases) {
            assertTrue("$tag must attach HoverableElement", hasHoverableElement(tag))
            assertEquals("$tag must attach PointerIcon.Hand", listOf(PointerIcon.Hand), collectPointerHoverIcons(tag))
            assertTrue("$tag must have no resting overlay", collectInteractiveOverlayDraws(tag).isEmpty())

            val hover = HoverInteraction.Enter()
            scope.launch { interaction.emit(hover) }
            composeRule.waitForIdle()
            assertEquals("$tag must draw interactive overlay on hover", 1, collectInteractiveOverlayDraws(tag).size)

            val press = PressInteraction.Press(Offset.Zero)
            scope.launch { interaction.emit(press) }
            composeRule.waitForIdle()
            assertEquals("$tag must draw interactive overlay on press", 1, collectInteractiveOverlayDraws(tag).size)

            scope.launch {
                interaction.emit(PressInteraction.Release(press))
                interaction.emit(HoverInteraction.Exit(hover))
            }
            composeRule.waitForIdle()
            assertTrue("$tag must clear overlay on release/exit", collectInteractiveOverlayDraws(tag).isEmpty())
        }

        for ((tag, interaction) in disabledCases) {
            assertFalse("$tag must not attach HoverableElement", hasHoverableElement(tag))
            assertTrue("$tag must not attach PointerIcon.Hand", collectPointerHoverIcons(tag).isEmpty())
            val hover = HoverInteraction.Enter()
            scope.launch { interaction.emit(hover) }
            composeRule.waitForIdle()
            assertTrue("$tag must remain inert on hover", collectInteractiveOverlayDraws(tag).isEmpty())
            scope.launch { interaction.emit(HoverInteraction.Exit(hover)) }
            composeRule.waitForIdle()
        }

        // Enabled clicks emit expected UI audio cues.
        val _ = composeRule.onNodeWithTag("themed_audio_click_enabled").performClick()
        val _ = composeRule.onNodeWithTag("themed_audio_select_enabled").performClick()
        val _ = composeRule.onNodeWithTag("themed_audio_toggle_enabled").performClick()
        composeRule.waitForIdle()

        assertEquals(1, clickCount)
        assertTrue(selected)
        assertTrue(toggled)
        assertEquals(
            listOf(
                UiInteractionSound.BUTTON_TAP,
                UiInteractionSound.SELECTION_TICK,
                UiInteractionSound.TOGGLE_ON,
            ),
            capturedSounds,
        )

        // Disabled nodes must not emit audio or invoke callbacks.
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("themed_audio_click_disabled").assertIsNotEnabled().performClick()
        val _ = composeRule.onNodeWithTag("themed_audio_select_disabled").assertIsNotEnabled().performClick()
        val _ = composeRule.onNodeWithTag("themed_audio_toggle_disabled").assertIsNotEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals(0, disabledClickCount)
        assertEquals(0, disabledSelectCount)
        assertEquals(0, disabledToggleCount)
        assertTrue("Disabled themedAudio* controls must not emit audio cues", capturedSounds.isEmpty())
    }

    @Test
    fun themedAudioCombinedClickableSharesSingleInteractionSourceAndPreservesSemanticsAndAudio() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var clickCount = 0
        var longClickCount = 0
        var disabledClickCount = 0
        val sharedInteraction = MutableInteractionSource()
        val disabledInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioCombinedClickable(
                                    onClickLabel = "Open item",
                                    onLongClickLabel = "Select items",
                                    role = Role.Button,
                                    interactionSource = sharedInteraction,
                                    sound = UiInteractionSound.BUTTON_TAP,
                                    longClickSound = UiInteractionSound.SELECTION_TICK,
                                    onClick = { clickCount++ },
                                    onLongClick = { longClickCount++ },
                                )
                                .testTag("themed_audio_combined_enabled"),
                        )
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .themedAudioCombinedClickable(
                                    onClickLabel = "Open disabled item",
                                    onLongClickLabel = "Select disabled items",
                                    enabled = false,
                                    role = Role.Button,
                                    interactionSource = disabledInteraction,
                                    onClick = { disabledClickCount++ },
                                    onLongClick = { disabledClickCount++ },
                                )
                                .testTag("themed_audio_combined_disabled"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val enabledTag = "themed_audio_combined_enabled"
        assertTrue("$enabledTag must attach HoverableElement", hasHoverableElement(enabledTag))
        assertEquals("$enabledTag must attach PointerIcon.Hand", listOf(PointerIcon.Hand), collectPointerHoverIcons(enabledTag))
        assertTrue("$enabledTag must have no resting overlay", collectInteractiveOverlayDraws(enabledTag).isEmpty())

        // Shared MutableInteractionSource drives both hover and press themed overlays.
        val hover = HoverInteraction.Enter()
        scope.launch { sharedInteraction.emit(hover) }
        composeRule.waitForIdle()
        assertEquals("$enabledTag must draw interactive overlay on hover", 1, collectInteractiveOverlayDraws(enabledTag).size)

        val press = PressInteraction.Press(Offset.Zero)
        scope.launch { sharedInteraction.emit(press) }
        composeRule.waitForIdle()
        assertEquals("$enabledTag must draw interactive overlay on press", 1, collectInteractiveOverlayDraws(enabledTag).size)

        scope.launch {
            sharedInteraction.emit(PressInteraction.Release(press))
            sharedInteraction.emit(HoverInteraction.Exit(hover))
        }
        composeRule.waitForIdle()
        assertTrue("$enabledTag must clear overlay on release/exit", collectInteractiveOverlayDraws(enabledTag).isEmpty())

        // Click emits BUTTON_TAP and invokes onClick.
        val _ = composeRule.onNodeWithTag(enabledTag).performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickCount)

        // CustomAccessibilityAction for onLongClickLabel is registered and dispatches longClickSound + onLongClick.
        val node = composeRule.onNodeWithTag(enabledTag).fetchSemanticsNode()
        assertEquals("Open item", node.config.getOrNull(SemanticsActions.OnClick)?.label)
        assertEquals("Select items", node.config.getOrNull(SemanticsActions.OnLongClick)?.label)
        val customActions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
        assertEquals(listOf("Select items"), customActions.map { it.label })
        assertTrue(customActions.single().action())
        composeRule.waitForIdle()
        assertEquals(1, longClickCount)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.SELECTION_TICK),
            capturedSounds,
        )

        // Disabled node remains inert.
        capturedSounds.clear()
        val disabledTag = "themed_audio_combined_disabled"
        assertFalse("$disabledTag must not attach HoverableElement", hasHoverableElement(disabledTag))
        assertTrue("$disabledTag must not attach PointerIcon.Hand", collectPointerHoverIcons(disabledTag).isEmpty())
        val _ = composeRule.onNodeWithTag(disabledTag).assertIsNotEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(0, disabledClickCount)
        assertTrue("Disabled themedAudioCombinedClickable must not emit audio cues", capturedSounds.isEmpty())
    }

    @Test
    fun themedAudioCombinedClickableRejectsBlankOnClickLabel() {
        var blankClickLabelError: Throwable? = null
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedAudioCombinedClickable(
                                onClickLabel = "   ",
                                onClick = {},
                            ),
                    )
                }
            }
            composeRule.waitForIdle()
        } catch (t: Throwable) {
            blankClickLabelError = t
        }
        assertTrue(
            "Expected IllegalArgumentException for blank onClickLabel, got $blankClickLabelError",
            blankClickLabelError is IllegalArgumentException,
        )
    }

    @Test
    fun themedAudioCombinedClickableRejectsMissingOnLongClickLabelWhenOnLongClickProvided() {
        var missingLongClickLabelError: Throwable? = null
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.requireByKey("cyber_ice"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .themedAudioCombinedClickable(
                                onClickLabel = "Open item",
                                onLongClickLabel = null,
                                onLongClick = {},
                                onClick = {},
                            ),
                    )
                }
            }
            composeRule.waitForIdle()
        } catch (t: Throwable) {
            missingLongClickLabelError = t
        }
        assertTrue(
            "Expected IllegalArgumentException for missing onLongClickLabel when onLongClick is provided, got $missingLongClickLabelError",
            missingLongClickLabelError is IllegalArgumentException,
        )
    }

    @Test
    fun activeAssistChipResolvesActiveColorsAndBordersAcrossSurfaceTreatments() {
        val cases = listOf(
            "winamp_classic" to "winamp",
            "aero" to "liquid_glass",
            "mac_aqua" to "mac_aqua",
            "aero" to "frutiger_aero",
            "cyber_ice" to "cyberpunk",
            "noir" to "brutalist",
            "paper" to "polished",
        )
        var activeCase by mutableStateOf(cases.first())
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedTokens by mutableStateOf<ThemedControlStateTokens?>(null)
        var capturedStandardActive by mutableStateOf<ChipColors?>(null)
        var capturedOpaqueActive by mutableStateOf<ChipColors?>(null)
        var capturedFrostedActive by mutableStateOf<ChipColors?>(null)
        var capturedFrostedSurface by mutableStateOf<FrostedControlSurfaceSpec?>(null)
        var capturedNestedActive by mutableStateOf<ChipColors?>(null)
        var capturedAquaActive by mutableStateOf<ChipColors?>(null)
        var capturedAquaFallbackActive by mutableStateOf<ChipColors?>(null)
        var capturedAquaGelStyle by mutableStateOf<MacAquaButtonGelStyle?>(null)
        var capturedAeroActive by mutableStateOf<ChipColors?>(null)
        var capturedActiveEnabledBorder by mutableStateOf<BorderStroke?>(null)
        var capturedActiveDisabledBorder by mutableStateOf<BorderStroke?>(null)
        var capturedSurfaceBg by mutableStateOf(Color.Unspecified)
        var clicks = 0

        composeRule.setContent {
            val (paletteKey, packKey) = activeCase
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(packKey),
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val tokens = ThemedControlStateTokens.resolve(look, cs)
                capturedLook = look
                capturedTokens = tokens
                capturedSurfaceBg = cs.surface

                val frostedSurface = resolveFrostedControlSurface(
                    baseContainer = look.chipActiveContainer,
                    alpha = 0.88f,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    rawBorderColor = look.chipBorderColor,
                    look = look,
                    highlight = lp.specularHighlight,
                    isLight = lp.isLight,
                )
                capturedFrostedSurface = frostedSurface

                val aquaGel = resolveMacAquaButtonGelStyle(
                    containerColor = look.chipActiveContainer,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    specularHighlight = lp.specularHighlight,
                    policy = app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy.from(look, glassEnabled = true),
                    foreground = look.chipActiveContent,
                    alternateForeground = cs.onSurface,
                    pressed = false,
                    cornerRadius = 999.dp,
                )
                capturedAquaGelStyle = aquaGel

                capturedStandardActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                )
                capturedOpaqueActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    forceOpaqueContainer = true,
                )
                capturedFrostedActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    useFrostedGlass = true,
                    frostedSurface = frostedSurface,
                )
                capturedNestedActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    useNestedFrostedInset = true,
                )
                capturedAquaActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    useAquaSelectedGel = true,
                    aquaSelectedGelBase = aquaGel.base,
                    aquaSelectedGelContentColor = aquaGel.contentColor,
                )
                capturedAquaFallbackActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    useAquaSelectedGel = true,
                    aquaSelectedGelBase = aquaGel.base,
                    aquaSelectedGelContentColor = null,
                )
                capturedAeroActive = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                    useAeroGloss = true,
                )
                capturedActiveEnabledBorder = resolveThemedAssistChipBorder(
                    enabled = true,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                )
                capturedActiveDisabledBorder = resolveThemedAssistChipBorder(
                    enabled = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = tokens,
                    active = true,
                )

                Column(modifier = Modifier.padding(12.dp)) {
                    ThemedChip(
                        onClick = { clicks++ },
                        label = { Text("Active Action") },
                        active = true,
                        playInteractionSound = false,
                        modifier = Modifier.testTag("active_assist_chip"),
                    )
                }
            }
        }

        for (entry in cases) {
            activeCase = entry
            composeRule.waitForIdle()

            val ctx = "${entry.first}/${entry.second}"
            val look = requireNotNull(capturedLook)
            val tokens = requireNotNull(capturedTokens)
            val standard = requireNotNull(capturedStandardActive)
            val opaque = requireNotNull(capturedOpaqueActive)
            val frosted = requireNotNull(capturedFrostedActive)
            val frostedSurface = requireNotNull(capturedFrostedSurface)
            val nested = requireNotNull(capturedNestedActive)
            val aqua = requireNotNull(capturedAquaActive)
            val aquaFallback = requireNotNull(capturedAquaFallbackActive)
            val aquaGel = requireNotNull(capturedAquaGelStyle)
            val aero = requireNotNull(capturedAeroActive)

            // Standard pack active assist colors
            assertEquals("$ctx standard active container", look.chipActiveContainer, standard.containerColor)
            assertEquals("$ctx standard active label", look.chipActiveContent, standard.labelColor)
            assertEquals("$ctx standard active leadingIcon", look.chipActiveContent, standard.leadingIconContentColor)
            assertEquals("$ctx standard active trailingIcon", look.chipActiveContent, standard.trailingIconContentColor)
            assertEquals("$ctx standard active disabledContainer", tokens.chipDisabledSelectedContainerColor, standard.disabledContainerColor)
            assertEquals("$ctx standard active disabledLabel", tokens.chipDisabledSelectedContentColor, standard.disabledLabelColor)
            assertEquals("$ctx standard active disabledLeadingIcon", tokens.chipDisabledSelectedContentColor, standard.disabledLeadingIconContentColor)
            assertEquals("$ctx standard active disabledTrailingIcon", tokens.chipDisabledSelectedContentColor, standard.disabledTrailingIconContentColor)
            val standardBg = look.chipActiveContainer.compositeOver(capturedSurfaceBg)
            assertTrue(
                "$ctx standard active assist contrast >= 4.5:1",
                ColorContrast.contrastRatio(standard.labelColor, standardBg) >= ColorContrast.WCAG_AA_TEXT,
            )

            // Opaque fallback active assist colors
            assertEquals("$ctx opaque active container", look.chipActiveContainer.copy(alpha = 1f), opaque.containerColor)
            assertEquals("$ctx opaque active disabledContainer", tokens.chipDisabledSelectedContainerColor.copy(alpha = 1f), opaque.disabledContainerColor)

            // Frosted Glass active assist colors
            assertEquals("$ctx frosted active container is transparent", Color.Transparent, frosted.containerColor)
            assertEquals("$ctx frosted active disabledContainer is transparent", Color.Transparent, frosted.disabledContainerColor)
            val expectedFrostedFg = frostedSurface.calibrateForeground(look.chipActiveContent)
            assertEquals("$ctx frosted active label", expectedFrostedFg, frosted.labelColor)
            assertEquals("$ctx frosted active leadingIcon", expectedFrostedFg, frosted.leadingIconContentColor)
            assertEquals("$ctx frosted active trailingIcon", expectedFrostedFg, frosted.trailingIconContentColor)
            for (frostedBg in frostedSurface.compositeEnvelope) {
                assertTrue(
                    "$ctx frosted active assist contrast >= 4.5:1 against $frostedBg",
                    ColorContrast.contrastRatio(frosted.labelColor, frostedBg) >= ColorContrast.WCAG_AA_TEXT,
                )
            }

            // Nested Frosted Inset active assist colors
            val expectedNestedContainer = look.chipActiveContainer.copy(alpha = 0.88f)
            assertEquals("$ctx nested active container", expectedNestedContainer, nested.containerColor)
            assertEquals("$ctx nested active disabledContainer", tokens.chipDisabledSelectedContainerColor.copy(alpha = 0.65f), nested.disabledContainerColor)
            val nestedBg = expectedNestedContainer.compositeOver(capturedSurfaceBg)
            assertTrue(
                "$ctx nested frosted active assist contrast >= 4.5:1",
                ColorContrast.contrastRatio(nested.labelColor, nestedBg) >= ColorContrast.WCAG_AA_TEXT,
            )

            // Aqua gel active assist colors (explicit contentColor and fallback)
            assertEquals("$ctx aqua active container is transparent", Color.Transparent, aqua.containerColor)
            assertEquals("$ctx aqua active label", aquaGel.contentColor, aqua.labelColor)
            assertEquals("$ctx aqua active leadingIcon", aquaGel.contentColor, aqua.leadingIconContentColor)
            assertEquals("$ctx aqua active trailingIcon", aquaGel.contentColor, aqua.trailingIconContentColor)
            assertTrue(
                "$ctx aqua active assist contrast >= 4.5:1",
                ColorContrast.contrastRatio(aqua.labelColor, aquaGel.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )
            assertTrue(
                "$ctx aqua fallback active assist contrast >= 4.5:1",
                ColorContrast.contrastRatio(aquaFallback.labelColor, aquaGel.base.copy(alpha = 1f)) >= ColorContrast.WCAG_AA_TEXT,
            )

            // Aero Gloss active assist colors
            assertEquals("$ctx aero active container is transparent", Color.Transparent, aero.containerColor)
            assertEquals("$ctx aero active label", look.chipActiveContent, aero.labelColor)
            assertEquals("$ctx aero active leadingIcon", look.chipActiveContent, aero.leadingIconContentColor)
            assertEquals("$ctx aero active trailingIcon", look.chipActiveContent, aero.trailingIconContentColor)

            // Active assist border tokens
            if (look.retroControlBevel.enabled || (look.look.card == CardStyle.TONAL && !look.highContrast)) {
                assertNull("$ctx active enabled border null for retro bevel / tonal", capturedActiveEnabledBorder)
                assertNull("$ctx active disabled border null for retro bevel / tonal", capturedActiveDisabledBorder)
            } else {
                assertEquals(
                    "$ctx active enabled border color",
                    look.chipActiveContainer,
                    (capturedActiveEnabledBorder?.brush as? SolidColor)?.value,
                )
                assertEquals(
                    "$ctx active disabled border color",
                    tokens.chipDisabledSelectedBorderColor,
                    (capturedActiveDisabledBorder?.brush as? SolidColor)?.value,
                )
            }

            // AssistChip keeps non-toggleable button semantics (no Selected or ToggleableState)
            val node = composeRule.onNodeWithTag("active_assist_chip").assertIsDisplayed().assertIsEnabled().fetchSemanticsNode()
            assertNull("$ctx active AssistChip must not expose Selected semantics", node.config.getOrNull(SemanticsProperties.Selected))
            assertNull("$ctx active AssistChip must not expose ToggleableState semantics", node.config.getOrNull(SemanticsProperties.ToggleableState))
        }

        val _ = composeRule.onNodeWithTag("active_assist_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clicks)
    }

    @Test
    fun aquaSelectedGelFallbackChipsMeetHighContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val macAquaLayout = LayoutPacks.byKey("mac_aqua")
        val failures = mutableListOf<String>()
        var checkedPalettes = 0

        composeRule.setContent {
            for (palette in Palettes.ALL) {
                LinkpointTheme(
                    palette = palette,
                    layout = macAquaLayout,
                    highContrastOverride = true,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val lp = LocalLinkpoint.current
                    val tokens = ThemedControlStateTokens.resolve(
                        look = look,
                        colorScheme = cs,
                        highContrast = LocalHighContrastEnabled.current,
                    )
                    val aquaGel = resolveMacAquaButtonGelStyle(
                        containerColor = look.chipActiveContainer,
                        primary = cs.primary,
                        scrim = cs.scrim,
                        specularHighlight = lp.specularHighlight,
                        policy = app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy.from(look, glassEnabled = true),
                        foreground = look.chipActiveContent,
                        alternateForeground = cs.onSurface,
                        pressed = false,
                        cornerRadius = 999.dp,
                    )
                    val filterColors = resolveThemedFilterChipColors(
                        selected = true,
                        look = look,
                        colorScheme = cs,
                        useAquaSelectedGel = true,
                        aquaSelectedGelBase = aquaGel.base,
                        aquaSelectedGelContentColor = null,
                    )
                    val assistColors = resolveThemedAssistChipColors(
                        look = look,
                        colorScheme = cs,
                        active = true,
                        useAquaSelectedGel = true,
                        aquaSelectedGelBase = aquaGel.base,
                        aquaSelectedGelContentColor = null,
                    )
                    val base = aquaGel.base.copy(alpha = 1f)
                    val expectedSelectedContent = ColorContrast.bestOnColor(
                        container = base,
                        preferred = look.chipActiveContent,
                        alternate = cs.onSurface,
                        minRatio = ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                    )
                    val expectedFilterColors = FilterChipDefaults.filterChipColors(
                        containerColor = look.chipInactiveContainer,
                        labelColor = look.chipInactiveContent,
                        iconColor = look.chipInactiveContent,
                        disabledContainerColor = tokens.chipDisabledContainerColor,
                        disabledLabelColor = tokens.chipDisabledSelectedContentColor,
                        disabledLeadingIconColor = tokens.chipDisabledSelectedContentColor,
                        disabledTrailingIconColor = tokens.chipDisabledSelectedContentColor,
                        selectedContainerColor = Color.Transparent,
                        disabledSelectedContainerColor = tokens.chipDisabledSelectedContainerColor,
                        selectedLabelColor = expectedSelectedContent,
                        selectedLeadingIconColor = expectedSelectedContent,
                    )
                    if (filterColors != expectedFilterColors) {
                        failures += "${palette.key} filterChip did not resolve High Contrast Aqua fallback color"
                    }
                    val filterLabelRatio = ColorContrast.contrastRatio(expectedSelectedContent, base)
                    val assistLabelRatio = ColorContrast.contrastRatio(assistColors.labelColor, base)
                    val assistIconRatio = ColorContrast.contrastRatio(assistColors.leadingIconContentColor, base)

                    if (filterLabelRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key} filterChip label=${"%.2f".format(filterLabelRatio)}:1 (< 7.0)"
                    }
                    if (assistLabelRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key} assistChip label=${"%.2f".format(assistLabelRatio)}:1 (< 7.0)"
                    }
                    if (assistIconRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT) {
                        failures += "${palette.key} assistChip icon=${"%.2f".format(assistIconRatio)}:1 (< 7.0)"
                    }
                    checkedPalettes++
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(64, checkedPalettes)
        assertTrue(
            "Aqua selected-gel fallback High Contrast violations (${failures.size}):\n${failures.take(20).joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
