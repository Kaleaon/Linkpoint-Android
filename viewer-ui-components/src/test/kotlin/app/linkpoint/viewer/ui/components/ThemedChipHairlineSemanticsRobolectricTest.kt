package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test
    fun metroNonTabChipsRenderFramedZeroDpRectanglesAndScaleBorderInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column {
                    ThemedChip(
                        label = "Profile",
                        role = Role.Button,
                        onClick = {},
                        modifier = Modifier.testTag("metro_action_inactive"),
                    )
                    ThemedChip(
                        label = "Conference",
                        role = Role.Button,
                        active = true,
                        onClick = {},
                        modifier = Modifier.testTag("metro_action_active"),
                    )
                    ThemedChip(
                        label = "Gyro",
                        checked = false,
                        role = Role.Checkbox,
                        onClick = {},
                        modifier = Modifier.testTag("metro_checkbox_off"),
                    )
                    ThemedChip(
                        label = "Audio",
                        checked = false,
                        role = Role.Switch,
                        onClick = {},
                        modifier = Modifier.testTag("metro_switch_off"),
                    )
                    ThemedChip(
                        label = "Objects",
                        selected = false,
                        role = Role.RadioButton,
                        onClick = {},
                        modifier = Modifier.testTag("metro_radio_unselected"),
                    )
                    ThemedChip(
                        label = "Untyped Action",
                        onClick = {},
                        modifier = Modifier.testTag("metro_untyped_action"),
                    )
                    ThemedChip(
                        label = "Untyped Filter",
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("metro_untyped_filter"),
                    )
                    ThemedChip(
                        label = "Toggleable Tab",
                        checked = false,
                        role = Role.Tab,
                        onClick = {},
                        modifier = Modifier.testTag("metro_toggleable_tab"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val inactiveTags = listOf(
            "metro_action_inactive",
            "metro_checkbox_off",
            "metro_switch_off",
            "metro_radio_unselected",
            "metro_untyped_action",
            "metro_untyped_filter",
            "metro_toggleable_tab",
        )

        for (isHighContrast in listOf(false, true)) {
            highContrast = isHighContrast
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertFalse("Metro must have chipsEnabled == false", look.chipsEnabled)
            assertEquals(RectangleShape, look.chipShape)
            val expectedBorderWidth = if (isHighContrast) 2.dp else 1.dp
            assertEquals(expectedBorderWidth, look.controlBorderWidth)

            for (tag in inactiveTags) {
                val backgrounds = collectBackgroundElements(tag)
                assertTrue(
                    "$tag (hc=$isHighContrast) must render non-transparent inactive container ${look.chipInactiveContainer}, got $backgrounds",
                    backgrounds.any { it.color == look.chipInactiveContainer && it.color.alpha > 0f && it.shape == RectangleShape },
                )
                val borders = collectBorderElements(tag)
                assertTrue(
                    "$tag (hc=$isHighContrast) must render visible $expectedBorderWidth RectangleShape border, got $borders",
                    borders.any { it.width == expectedBorderWidth && it.shape == RectangleShape },
                )
            }

            val activeBackgrounds = collectBackgroundElements("metro_action_active")
            assertTrue(
                "metro_action_active (hc=$isHighContrast) must render active accent fill ${look.chipActiveContainer}, got $activeBackgrounds",
                activeBackgrounds.any { it.color == look.chipActiveContainer && it.color.alpha > 0f && it.shape == RectangleShape },
            )
            val activeBorders = collectBorderElements("metro_action_active")
            assertTrue(
                "metro_action_active (hc=$isHighContrast) must render visible $expectedBorderWidth RectangleShape border, got $activeBorders",
                activeBorders.any { it.width == expectedBorderWidth && it.shape == RectangleShape },
            )
        }
    }

    @Test
    fun metroRoleTabChipsAndHudTabsRenderHairlineWithSingleInteractiveState() {
        val tabChipInteraction = MutableInteractionSource()
        lateinit var scope: CoroutineScope

        composeRule.setContent {
            scope = rememberCoroutineScope()
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                Column {
                    ThemedChip(
                        label = "Nearby",
                        selected = true,
                        role = Role.Tab,
                        interactionSource = tabChipInteraction,
                        onClick = {},
                        modifier = Modifier.testTag("metro_role_tab_chip"),
                    )
                    ThemedHudChip(
                        label = "HUD Tab",
                        selected = true,
                        role = Role.Tab,
                        onClick = {},
                        modifier = Modifier.testTag("metro_hud_role_tab"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("metro_role_tab_chip")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
        val tabBackgrounds = collectBackgroundElements("metro_role_tab_chip")
        assertTrue(
            "Metro Role.Tab ThemedChip must render hairline transparent container, got $tabBackgrounds",
            tabBackgrounds.any { it.color == Color.Transparent },
        )
        assertTrue(
            "Metro Role.Tab ThemedChip must not render a 4-sided chip border, got ${collectBorderElements("metro_role_tab_chip")}",
            collectBorderElements("metro_role_tab_chip").isEmpty(),
        )
        assertEquals(
            "Metro Role.Tab ThemedChip must attach PointerIcon.Hand once",
            listOf(PointerIcon.Hand),
            collectPointerHoverIcons("metro_role_tab_chip"),
        )
        assertEquals(
            "Metro Role.Tab ThemedChip must attach HoverableElement once",
            1,
            countModifierElementsBySimpleName("metro_role_tab_chip", "HoverableElement"),
        )
        assertEquals(
            "Resting Metro Role.Tab ThemedChip must have zero interactive overlays",
            0,
            countInteractiveOverlayDraws("metro_role_tab_chip"),
        )

        val hover = HoverInteraction.Enter()
        scope.launch { tabChipInteraction.emit(hover) }
        composeRule.waitForIdle()
        assertEquals(
            "Hovered Metro Role.Tab ThemedChip must draw a single interactive overlay",
            1,
            countInteractiveOverlayDraws("metro_role_tab_chip"),
        )

        val press = PressInteraction.Press(Offset.Zero)
        scope.launch { tabChipInteraction.emit(press) }
        composeRule.waitForIdle()
        assertEquals(
            "Pressed Metro Role.Tab ThemedChip must draw a single interactive overlay",
            1,
            countInteractiveOverlayDraws("metro_role_tab_chip"),
        )

        scope.launch {
            tabChipInteraction.emit(PressInteraction.Release(press))
            tabChipInteraction.emit(HoverInteraction.Exit(hover))
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("metro_hud_role_tab")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
        assertEquals(
            "Metro Role.Tab ThemedHudChip must attach PointerIcon.Hand once",
            listOf(PointerIcon.Hand),
            collectPointerHoverIcons("metro_hud_role_tab"),
        )
        assertEquals(
            "Metro Role.Tab ThemedHudChip must attach HoverableElement once",
            1,
            countModifierElementsBySimpleName("metro_hud_role_tab", "HoverableElement"),
        )
    }

    @Test
    fun swissHudHairlineChipForwardsCustomAccentAndHighContrastUnderline() {
        var localHighContrast by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        val customAccent = Color(0xFFD93025)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = false,
            ) {
                capturedLook = LocalLinkpointLook.current
                CompositionLocalProvider(LocalHighContrastEnabled provides localHighContrast) {
                    Column {
                        ThemedHudChip(
                            label = "Default Accent",
                            selected = true,
                            role = Role.Tab,
                            onClick = {},
                            modifier = Modifier.testTag("swiss_hud_hairline_default"),
                        )
                        ThemedHudChip(
                            label = "Custom Accent",
                            selected = true,
                            role = Role.Tab,
                            accent = customAccent,
                            onClick = {},
                            modifier = Modifier.testTag("swiss_hud_hairline_custom"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        assertFalse("Swiss Grid must use hairline chips", look.chipsEnabled)
        assertFalse("Base look must stay standard contrast to exercise LocalHighContrastEnabled", look.highContrast)

        val stdDefaultTokens = collectHairlineUnderlineTokens("swiss_hud_hairline_default").single()
        assertEquals(look.chipActiveContainer, stdDefaultTokens.underlineColor)
        assertEquals(2.dp, stdDefaultTokens.underlineWidth)

        val stdCustomTokens = collectHairlineUnderlineTokens("swiss_hud_hairline_custom").single()
        assertEquals(customAccent, stdCustomTokens.underlineColor)
        assertEquals(2.dp, stdCustomTokens.underlineWidth)

        composeRule.runOnUiThread { localHighContrast = true }
        composeRule.waitForIdle()

        val hcDefaultTokens = collectHairlineUnderlineTokens("swiss_hud_hairline_default").single()
        assertEquals(look.chipActiveContainer, hcDefaultTokens.underlineColor)
        assertEquals(3.dp, hcDefaultTokens.underlineWidth)

        val hcCustomTokens = collectHairlineUnderlineTokens("swiss_hud_hairline_custom").single()
        assertEquals(customAccent, hcCustomTokens.underlineColor)
        assertEquals(3.dp, hcCustomTokens.underlineWidth)
    }

    private data class CapturedBackground(
        val color: Color,
        val shape: Shape?,
    )

    private data class CapturedBorder(
        val width: Dp,
        val shape: Shape?,
    )

    private fun collectSubtreeModifierInfos(tag: String): List<androidx.compose.ui.layout.ModifierInfo> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val result = mutableListOf<androidx.compose.ui.layout.ModifierInfo>()
        fun visit(layoutNode: androidx.compose.ui.layout.LayoutInfo) {
            result += layoutNode.getModifierInfo()
        }
        visit(node.layoutInfo)
        node.children.forEach { child -> visit(child.layoutInfo) }
        return result
    }

    private fun collectBackgroundElements(tag: String): List<CapturedBackground> = collectSubtreeModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = mod.javaClass.declaredFields.firstOrNull { it.name == "color" } ?: return@mapNotNull null
        val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" }
        colorField.isAccessible = true
        shapeField?.isAccessible = true
        val rawColor = colorField.get(mod)
        val color = when (rawColor) {
            is Color -> rawColor
            is Long -> Color(rawColor.toULong())
            else -> return@mapNotNull null
        }
        CapturedBackground(
            color = color,
            shape = shapeField?.get(mod) as? Shape,
        )
    }

    private fun collectBorderElements(tag: String): List<CapturedBorder> = collectSubtreeModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "BorderModifierNodeElement") return@mapNotNull null
        val widthField = mod.javaClass.declaredFields.firstOrNull { it.name == "width" } ?: return@mapNotNull null
        val shapeField = mod.javaClass.declaredFields.firstOrNull { it.name == "shape" }
        widthField.isAccessible = true
        shapeField?.isAccessible = true
        val rawWidth = widthField.get(mod)
        val width = when (rawWidth) {
            is Dp -> rawWidth
            is Float -> Dp(rawWidth)
            else -> return@mapNotNull null
        }
        CapturedBorder(
            width = width,
            shape = shapeField?.get(mod) as? Shape,
        )
    }

    private fun collectPointerHoverIcons(tag: String): List<PointerIcon> = collectSubtreeModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "PointerHoverIconModifierElement") return@mapNotNull null
        val iconField = mod.javaClass.declaredFields.firstOrNull { it.name == "icon" } ?: return@mapNotNull null
        iconField.isAccessible = true
        iconField.get(mod) as? PointerIcon
    }

    private fun countModifierElementsBySimpleName(tag: String, simpleName: String): Int = collectSubtreeModifierInfos(tag).count { it.modifier.javaClass.simpleName == simpleName }

    private fun collectHairlineUnderlineTokens(tag: String): List<HairlineChipTabTokens> = collectSubtreeModifierInfos(tag).mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawBehindElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        lambda.javaClass.declaredFields.firstNotNullOfOrNull { field ->
            field.isAccessible = true
            field.get(lambda) as? HairlineChipTabTokens
        }
    }

    private fun countInteractiveOverlayDraws(tag: String): Int = collectSubtreeModifierInfos(tag).count { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@count false
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@count false
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@count false
        lambda.javaClass.declaredFields.any { field ->
            field.isAccessible = true
            field.get(lambda)?.javaClass?.simpleName == "InteractiveStateVisuals"
        }
    }
}
