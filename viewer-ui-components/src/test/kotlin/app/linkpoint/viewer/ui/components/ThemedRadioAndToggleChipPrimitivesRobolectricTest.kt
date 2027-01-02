package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.AvatarMarkColorPickerStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose semantics tests verifying [ThemedRadioChipGroup] and
 * [ThemedToggleChip] expose `SelectableGroup`, `Role.RadioButton`, `Selected`, `Role.Checkbox`,
 * and `ToggleableState` across both chip-enabled (`M3_EXPRESSIVE`) and chip-disabled hairline
 * (`METRO`) look packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedRadioAndToggleChipPrimitivesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun radioChipGroupExposesSelectableGroupAndRadioButtonSemanticsInChipAndHairlinePacks() {
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var selectedOption by mutableStateOf("alpha")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ThemedRadioChipGroup(
                    modifier = Modifier.testTag("radio_group_container"),
                ) {
                    RadioChip(
                        selected = selectedOption == "alpha",
                        onClick = { selectedOption = "alpha" },
                        label = { Text("Alpha") },
                        modifier = Modifier.testTag("radio_chip_composable"),
                    )
                    RadioChip(
                        label = "Beta",
                        selected = selectedOption == "beta",
                        onClick = { selectedOption = "beta" },
                        modifier = Modifier.testTag("radio_chip_string"),
                    )
                    val swatchInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .audioSelectable(
                                selected = selectedOption == "swatch",
                                interactionSource = swatchInteraction,
                                indication = LocalIndication.current,
                                role = Role.RadioButton,
                            ) {
                                selectedOption = "swatch"
                            }
                            .semantics {
                                contentDescription = "Custom Swatch"
                            }
                            .testTag("radio_chip_custom_swatch"),
                    )
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                selectedOption = "alpha"
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("radio_group_container")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

            val _ = composeRule.onNodeWithTag("radio_chip_composable")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsSelected()

            val _ = composeRule.onNodeWithTag("radio_chip_string")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()

            val _ = composeRule.onNodeWithTag("radio_chip_custom_swatch")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()

            val _ = composeRule.onNodeWithTag("radio_chip_string").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selectedOption)
            val _ = composeRule.onNodeWithTag("radio_chip_composable").assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("radio_chip_string").assertIsSelected()

            val _ = composeRule.onNodeWithTag("radio_chip_custom_swatch").performClick()
            composeRule.waitForIdle()
            assertEquals("swatch", selectedOption)
            val _ = composeRule.onNodeWithTag("radio_chip_string").assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("radio_chip_custom_swatch").assertIsSelected()
        }
    }

    @Test
    fun toggleChipExposesCheckboxRoleAndToggleableStateInChipAndHairlinePacks() {
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var flagA by mutableStateOf(true)
        var flagB by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.testTag("toggle_container")) {
                    ThemedToggleChip(
                        checked = flagA,
                        onClick = { flagA = !flagA },
                        label = { Text("Flag A") },
                        modifier = Modifier.testTag("toggle_chip_composable"),
                    )
                    ThemedToggleChip(
                        label = "Flag B",
                        checked = flagB,
                        onClick = { flagB = !flagB },
                        modifier = Modifier.testTag("toggle_chip_string"),
                    )
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                flagA = true
                flagB = false
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("toggle_container")
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.SelectableGroup))

            val _ = composeRule.onNodeWithTag("toggle_chip_composable")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
                .assertIsOn()

            val _ = composeRule.onNodeWithTag("toggle_chip_string")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assertIsOff()

            val _ = composeRule.onNodeWithTag("toggle_chip_composable").performClick()
            val _ = composeRule.onNodeWithTag("toggle_chip_string").performClick()
            composeRule.waitForIdle()

            assertFalse(flagA)
            assertTrue(flagB)
            val _ = composeRule.onNodeWithTag("toggle_chip_composable").assertIsOff()
            val _ = composeRule.onNodeWithTag("toggle_chip_string").assertIsOn()
        }
    }

    @Test
    fun singleSelectChipGroupExposesSelectableGroupRadioRoleAndOptionStateDescriptionInChipAndHairlinePacks() {
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var selectedOption by mutableStateOf("lookbook_4")
        val options = listOf("lookbook_4", "vendor_6", "orbit_8")
        val capReason = "Thermal limit active — capped to 4 frames"

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                ThemedSingleSelectChipGroup(
                    options = options,
                    isSelected = { selectedOption == it },
                    onSelect = { selectedOption = it },
                    optionLabel = { Text(it) },
                    modifier = Modifier.testTag("single_select_group_container"),
                    optionEnabled = { it != "orbit_8" },
                    optionModifier = { option -> Modifier.testTag("single_select_chip_$option") },
                    optionStateDescription = { option -> if (option == "orbit_8") capReason else null },
                )
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                selectedOption = "lookbook_4"
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("single_select_group_container")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

            val _ = composeRule.onNodeWithTag("single_select_chip_lookbook_4")
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsSelected()

            val _ = composeRule.onNodeWithTag("single_select_chip_vendor_6")
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()

            val _ = composeRule.onNodeWithTag("single_select_chip_orbit_8")
                .assertHeightIsAtLeast(48.dp)
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, capReason))

            val _ = composeRule.onNodeWithTag("single_select_chip_vendor_6").performClick()
            composeRule.waitForIdle()
            assertEquals("vendor_6", selectedOption)
            val _ = composeRule.onNodeWithTag("single_select_chip_lookbook_4").assertIsNotSelected()
            val _ = composeRule.onNodeWithTag("single_select_chip_vendor_6").assertIsSelected()
        }
    }

    @Test
    fun actionChipAndHudActionChipExposeButtonRoleWithoutSelectionSemanticsInChipAndHairlinePacks() {
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var composableClicks = 0
        var stringClicks = 0
        var hudClicks = 0
        var hudLongClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column(modifier = Modifier.testTag("action_chip_container")) {
                    ThemedActionChip(
                        onClick = { composableClicks++ },
                        label = { Text("Reset tempo") },
                        stateDescription = "Manual tempo active",
                        modifier = Modifier.testTag("action_chip_composable"),
                    )
                    ThemedActionChip(
                        label = "Previous day",
                        onClick = { stringClicks++ },
                        modifier = Modifier.testTag("action_chip_string"),
                    )
                    ThemedHudActionChip(
                        label = "Sit",
                        onClick = { hudClicks++ },
                        onLongClick = { hudLongClicks++ },
                        onLongClickLabel = "Customize Sit",
                        stateDescription = "Locked by RLVa",
                        modifier = Modifier.testTag("hud_action_chip"),
                    )
                    ThemedHudActionChip(
                        label = "Front",
                        onClick = { hudClicks++ },
                        modifier = Modifier.testTag("hud_action_chip_simple"),
                    )
                }
            }
        }

        val actionTags = listOf(
            "action_chip_composable",
            "action_chip_string",
            "hud_action_chip",
            "hud_action_chip_simple",
        )

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
            }
            composeRule.waitForIdle()

            for (tag in actionTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertHeightIsAtLeast(48.dp)
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
                    .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            }

            val _ = composeRule.onNodeWithTag("action_chip_composable")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Manual tempo active"))
            val _ = composeRule.onNodeWithTag("hud_action_chip")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Locked by RLVa"))

            val beforeComposable = composableClicks
            val beforeString = stringClicks
            val beforeHud = hudClicks

            val _ = composeRule.onNodeWithTag("action_chip_composable").performClick()
            val _ = composeRule.onNodeWithTag("action_chip_string").performClick()
            val _ = composeRule.onNodeWithTag("hud_action_chip").performClick()
            val _ = composeRule.onNodeWithTag("hud_action_chip_simple").performClick()
            composeRule.waitForIdle()

            assertEquals(beforeComposable + 1, composableClicks)
            assertEquals(beforeString + 1, stringClicks)
            assertEquals(beforeHud + 2, hudClicks)
            assertEquals(0, hudLongClicks)
        }
    }

    @Test
    fun radioChipStripRowAndLazyRowExposeSelectableGroupAndRadioSemanticsInChipAndHairlinePacks() {
        val packs = listOf(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.METRO)
        var activePack by mutableStateOf(packs.first())
        var stripSelected by mutableStateOf("fire")
        var rowSelected by mutableStateOf("arc")
        var lazySelected by mutableStateOf("all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                Column {
                    ThemedRadioChipStrip(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("radio_strip_container"),
                    ) {
                        for (opt in listOf("fire", "snow", "spark")) {
                            RadioChip(
                                label = opt,
                                selected = stripSelected == opt,
                                onClick = { stripSelected = opt },
                                modifier = Modifier.testTag("radio_strip_$opt"),
                            )
                        }
                    }
                    ThemedRadioChipRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("radio_row_container"),
                    ) {
                        for (opt in listOf("arc", "scripts")) {
                            RadioChip(
                                selected = rowSelected == opt,
                                onClick = { rowSelected = opt },
                                label = { Text(opt) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("radio_row_$opt"),
                            )
                        }
                    }
                    ThemedRadioChipLazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("radio_lazy_container"),
                    ) {
                        items(listOf("all", "bom", "clothing"), key = { it }) { opt ->
                            RadioChip(
                                label = opt,
                                selected = lazySelected == opt,
                                onClick = { lazySelected = opt },
                                modifier = Modifier.testTag("radio_lazy_$opt"),
                            )
                        }
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread {
                activePack = pack
                stripSelected = "fire"
                rowSelected = "arc"
                lazySelected = "all"
            }
            composeRule.waitForIdle()

            for (container in listOf("radio_strip_container", "radio_row_container", "radio_lazy_container")) {
                val _ = composeRule.onNodeWithTag(container)
                    .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            }

            val _ = composeRule.onNodeWithTag("radio_strip_fire")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("radio_strip_snow").performClick()
            composeRule.waitForIdle()
            assertEquals("snow", stripSelected)
            val _ = composeRule.onNodeWithTag("radio_strip_snow").assertIsSelected()
            val _ = composeRule.onNodeWithTag("radio_strip_fire").assertIsNotSelected()

            val _ = composeRule.onNodeWithTag("radio_row_arc")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("radio_row_scripts").performClick()
            composeRule.waitForIdle()
            assertEquals("scripts", rowSelected)
            val _ = composeRule.onNodeWithTag("radio_row_scripts").assertIsSelected()

            val _ = composeRule.onNodeWithTag("radio_lazy_all")
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("radio_lazy_bom").performClick()
            composeRule.waitForIdle()
            assertEquals("bom", lazySelected)
            val _ = composeRule.onNodeWithTag("radio_lazy_bom").assertIsSelected()
        }
    }

    @Test
    fun avatarMarkColorPickerStripGroupsSwatchesAsRadioButtonsAndKeepsClearOutsideGroupAt200PercentFontScale() {
        var selectedColor by mutableStateOf<MiniMapMarkColor?>(MiniMapMarkColor.RED)
        var clearedCount = 0

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        AvatarMarkColorPickerStrip(
                            selectedColor = selectedColor,
                            onSelectColor = { selectedColor = it },
                            onClearColor = {
                                clearedCount++
                                selectedColor = null
                            },
                            testTagPrefix = "test_mark",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_mark_swatch_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        val _ = composeRule.onNodeWithTag("test_mark_swatch_red")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assert(hasAnyAncestor(hasTestTag("test_mark_swatch_group")))
            .assertIsSelected()

        val _ = composeRule.onNodeWithTag("test_mark_swatch_blue")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assert(hasAnyAncestor(hasTestTag("test_mark_swatch_group")))
            .assertIsNotSelected()

        val _ = composeRule.onNodeWithTag("test_mark_clear_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            .assert(!hasAnyAncestor(hasTestTag("test_mark_swatch_group")))

        val _ = composeRule.onNodeWithTag("test_mark_swatch_blue").performClick()
        composeRule.waitForIdle()
        assertEquals(MiniMapMarkColor.BLUE, selectedColor)
        val _ = composeRule.onNodeWithTag("test_mark_swatch_blue").assertIsSelected()
        val _ = composeRule.onNodeWithTag("test_mark_swatch_red").assertIsNotSelected()

        val _ = composeRule.onNodeWithTag("test_mark_clear_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, clearedCount)
        assertEquals(null, selectedColor)
    }
}
