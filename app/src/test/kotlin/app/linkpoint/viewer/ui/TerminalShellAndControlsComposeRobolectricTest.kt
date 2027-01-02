package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.Typography
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.resolveTerminalCheckboxForegroundColor
import app.linkpoint.viewer.ui.components.resolveTerminalSliderThumbBorderColor
import app.linkpoint.viewer.ui.components.resolveTerminalSwitchForegroundColor
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedDialogFooterChrome
import app.linkpoint.viewer.ui.components.resolveThemedDividerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedTextFieldColors
import app.linkpoint.viewer.ui.components.resolveThemedTextFieldOutlineBorderThickness
import app.linkpoint.viewer.ui.components.sheetDragHandleShapeFor
import app.linkpoint.viewer.ui.components.sheetDragHandleStyleFor
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Compose Robolectric tests for [LayoutPacks.TERMINAL] ([NavChrome.BOTTOM_TERMINAL]),
 * covering:
 * - [TerminalWireframeShell] start rail (`shell_terminal_rail`), compact-height merged rail
 *   header (`shell_compact_rail_header`), compact bottom bar (`shell_terminal_bar`), and active
 *   tab selection
 * - [ThemedDialog] and [ThemedBottomSheet] Terminal CRT chrome tokens, `adaptive_bottom_sheet`,
 *   and [SheetDragHandleStyle.TERMINAL_RULE]
 * - [LayoutWireframePreview] with [NavChrome.BOTTOM_TERMINAL] across standard and high-density
 *   [LocalDensity] configurations
 * - [SkinCheckboxIndicator] (`skin_checkbox_terminal`), [SkinRadioIndicator]
 *   (`skin_radio_terminal`), and [SkinSlider] (`skin_slider_thumb_terminal`)
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalShellAndControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun terminalWireframeShellRendersStartRailAndSwitchesActiveTabOnWideLayout() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("TERMINAL_BODY")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_terminal_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail_header").assertDoesNotExist()
        composeRule.onNodeWithText("[ LOCAL CHAT ]").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
            .assertIsDisplayed()
            .assertIsSelected()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .performClick()

        composeRule.waitForIdle()
        assertEquals(NavDestination.WORLD, selectedDestination)
        composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
            .assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun terminalWireframeShellMergesCompactHeightHeaderIntoStartRail() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = true,
                        isCompactHeight = true,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("COMPACT_LANDSCAPE_BODY")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_terminal_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_rail_header_actions_button").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_terminal_bar").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terminalWireframeShellRendersBottomBarOnCompactPhone() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = false,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { selectedDestination = it },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("PHONE_BODY")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_terminal_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_terminal_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_terminal_bar_top_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
            .assertIsDisplayed()
            .assertIsSelected()
    }

    @Test
    fun terminalThemedDialogResolvesCrtChromeTokensAndHandlesActions() {
        val cs = buildLinkpointColorScheme(darkPalette, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(darkPalette, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)
        assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)

        val tokens = modalChromeTokens(
            pack = LayoutPacks.TERMINAL,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = Typography(),
            extra = extra,
            resolvedLook = look,
        )
        assertEquals(cs.background, tokens.opaqueSurfaceRef)
        assertEquals(1.dp, tokens.borderWidth)
        assertNotNull(tokens.border)

        val footerChrome = resolveThemedDialogFooterChrome(
            headStyle = LayoutPacks.TERMINAL.look.head,
            chromeProfile = look.chromeProfile,
            colorScheme = cs,
        )
        assertTrue("Terminal footer chrome must enable divider", footerChrome.showDivider)
        assertEquals(THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG, footerChrome.dividerTestTag)
        assertEquals(Color.Transparent, footerChrome.backgroundColor)

        val hcLook = LookResolver.resolve(
            layout = LayoutPacks.TERMINAL,
            colorScheme = cs,
            extra = extra,
            highContrast = true,
        )
        val hcFooterChrome = resolveThemedDialogFooterChrome(
            headStyle = LayoutPacks.TERMINAL.look.head,
            chromeProfile = hcLook.chromeProfile,
            colorScheme = cs,
        )
        assertTrue("High-contrast Terminal footer chrome must enable divider", hcFooterChrome.showDivider)
        assertEquals(THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG, hcFooterChrome.dividerTestTag)
        assertEquals(Color.Transparent, hcFooterChrome.backgroundColor)

        val hcTokens = modalChromeTokens(
            pack = LayoutPacks.TERMINAL,
            accentColor = cs.primary,
            colorScheme = cs,
            typography = Typography(),
            extra = extra,
            resolvedLook = hcLook,
        )
        val hcDivider = resolveThemedDividerStyle(
            look = hcLook,
            style = ThemedDividerStyle.SINGLE,
            surfaceColor = hcTokens.opaqueSurfaceRef,
            highContrast = hcLook.highContrast,
        )
        assertEquals(1.0f, hcDivider.color.alpha, 0.001f)
        assertTrue("High-contrast Terminal divider thickness must be >= 1.dp", hcDivider.thickness >= 1.dp)
        val hcContrast = ColorContrast.contrastRatio(hcDivider.color, hcTokens.opaqueSurfaceRef)
        assertTrue(
            "High-contrast Terminal dialog footer divider must meet 4.5:1 contrast floor, got $hcContrast",
            hcContrast >= 4.5,
        )

        val standardFooterChrome = resolveThemedDialogFooterChrome(
            headStyle = HeadStyle.STACK,
            chromeProfile = ChromeProfile.STANDARD,
            colorScheme = cs,
        )
        assertFalse("Standard footer chrome must not enable divider", standardFooterChrome.showDivider)
        assertNull(standardFooterChrome.dividerTestTag)
        assertEquals(cs.surfaceDim.copy(alpha = 0.22f), standardFooterChrome.backgroundColor)

        var confirmed = false
        var dismissed = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    ThemedDialog(
                        title = "Terminal Command",
                        subtitle = "TTY0",
                        onDismissRequest = { dismissed = true },
                        playTransitionSound = false,
                        closeTestTag = "terminal_dialog_close",
                        confirmButton = {
                            ThemedButton(
                                onClick = { confirmed = true },
                                variant = ThemedButtonVariant.PRIMARY,
                            ) {
                                Text("Confirm")
                            }
                        },
                    ) {
                        Text("Execute diagnostic probe")
                    }
                }
            }
        }

        composeRule.onNodeWithText("[ TERMINAL COMMAND ]").assertIsDisplayed()
        composeRule.onNodeWithText("Execute diagnostic probe").assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithText("Confirm").assertIsDisplayed().performClick()
        assertTrue(confirmed)
        composeRule.onNodeWithTag("terminal_dialog_close").assertIsDisplayed().performClick()
        assertTrue(dismissed)
    }

    @Test
    fun terminalThemedDialogOmitsFooterDividerWhenNoFooterButtonsExist() {
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    ThemedDialog(
                        title = "Terminal Notice",
                        subtitle = "TTY1",
                        onDismissRequest = {},
                        playTransitionSound = false,
                    ) {
                        Text("Status check complete")
                    }
                }
            }
        }

        composeRule.onNodeWithText("[ TERMINAL NOTICE ]").assertIsDisplayed()
        composeRule.onNodeWithText("Status check complete").assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_TERMINAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertDoesNotExist()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terminalThemedBottomSheetRendersAdaptiveSheetAndTerminalRuleHandle() {
        val cs = buildLinkpointColorScheme(darkPalette, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(darkPalette, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)

        assertEquals(SheetDragHandleStyle.TERMINAL_RULE, sheetDragHandleStyleFor(LayoutPacks.TERMINAL))
        assertNull(sheetDragHandleShapeFor(SheetDragHandleStyle.TERMINAL_RULE, look))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Terminal Sheet",
                        subtitle = "Wireframe Drawer",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    ) {
                        Text("TERMINAL_SHEET_CONTENT")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("[ TERMINAL SHEET ]").assertIsDisplayed()
        composeRule.onNodeWithText("TERMINAL_SHEET_CONTENT").assertIsDisplayed()
    }

    @Test
    fun layoutWireframePreviewRendersBottomTerminalAcrossStandardAndHighDensity() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                    CompositionLocalProvider(LocalDensity provides Density(density = 2.0f, fontScale = 1.0f)) {
                        LayoutWireframePreview(
                            chrome = NavChrome.BOTTOM_TERMINAL,
                            selected = true,
                            modifier = Modifier
                                .size(width = 72.dp, height = 52.dp)
                                .testTag("wireframe_terminal_standard_density"),
                        )
                    }
                    CompositionLocalProvider(LocalDensity provides Density(density = 4.0f, fontScale = 1.5f)) {
                        LayoutWireframePreview(
                            chrome = NavChrome.BOTTOM_TERMINAL,
                            selected = false,
                            modifier = Modifier
                                .size(width = 72.dp, height = 52.dp)
                                .testTag("wireframe_terminal_high_density"),
                        )
                    }
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = 3.0f, fontScale = 1.0f),
                        LocalHighContrastEnabled provides true,
                    ) {
                        LayoutWireframePreview(
                            chrome = NavChrome.BOTTOM_TERMINAL,
                            selected = true,
                            modifier = Modifier
                                .size(width = 72.dp, height = 52.dp)
                                .testTag("wireframe_terminal_high_contrast"),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("wireframe_terminal_standard_density")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(70.dp)
            .assertHeightIsAtLeast(50.dp)
        composeRule.onNodeWithTag("wireframe_terminal_high_density")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(70.dp)
            .assertHeightIsAtLeast(50.dp)
        composeRule.onNodeWithTag("wireframe_terminal_high_contrast")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(70.dp)
            .assertHeightIsAtLeast(50.dp)
    }

    @Test
    fun terminalSkinNativeControlsRenderCheckboxRadioAndSliderThumb() {
        val cs = buildLinkpointColorScheme(darkPalette, LayoutPacks.TERMINAL)
        val extra = buildLinkpointExtraColors(darkPalette, LayoutPacks.TERMINAL)
        val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra)

        assertEquals(CheckboxControlStyle.TERMINAL_BOX, look.controlProfile.checkboxStyle)
        assertEquals(RadioControlStyle.TERMINAL_RING, look.controlProfile.radioStyle)
        assertEquals(SliderThumbStyle.TERMINAL_BLOCK, look.controlProfile.sliderThumbStyle)
        assertEquals(SliderTrackStyle.SEGMENTED_BLOCKS, look.controlProfile.sliderTrackStyle)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Box(modifier = Modifier.padding(4.dp)) {
                            SkinCheckboxIndicator(checked = true, enabled = true)
                        }
                        Box(modifier = Modifier.padding(4.dp)) {
                            SkinRadioIndicator(selected = true, enabled = true)
                        }
                        SkinSlider(
                            value = 0.5f,
                            onValueChange = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("skin_checkbox_terminal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("skin_radio_terminal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("skin_slider_thumb_terminal", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun terminalWireframeShellHighContrastUses2dpBordersAnd45DividerContrast() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
            val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)
            val chrome = resolveTerminalShellChromeTokens(look, cs)

            assertEquals("${palette.key} high-contrast ruleWidth", 2.dp, chrome.ruleWidth)
            assertEquals("${palette.key} high-contrast controlBorderWidth", 2.dp, look.controlBorderWidth)

            val railOnSurface = ColorContrast.compositedContrastRatio(chrome.railDividerColor, cs.surface)
            val railOnBackground = ColorContrast.compositedContrastRatio(chrome.railDividerColor, cs.background)
            val barOnSurface = ColorContrast.compositedContrastRatio(chrome.barDividerColor, cs.surface)
            assertTrue(
                "${palette.key} rail divider contrast on surface was $railOnSurface (< 4.5)",
                railOnSurface >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            assertTrue(
                "${palette.key} rail divider contrast on background was $railOnBackground (< 4.5)",
                railOnBackground >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            assertTrue(
                "${palette.key} bar divider contrast on surface was $barOnSurface (< 4.5)",
                barOnSurface >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )

            val activeTabBorder = resolveThemedBorderSpec(
                look = look,
                color = cs.primary,
                width = chrome.ruleWidth,
                shape = look.navIndicatorShape,
            )
            val inactiveTabBorder = resolveThemedBorderSpec(
                look = look,
                color = cs.outlineVariant,
                width = chrome.ruleWidth,
                shape = look.navIndicatorShape,
            )
            assertEquals("${palette.key} active tab border width", 2.dp, activeTabBorder.width)
            assertEquals("${palette.key} inactive tab border width", 2.dp, inactiveTabBorder.width)
            assertTrue(
                "${palette.key} active tab border contrast on surface (< 4.5)",
                ColorContrast.compositedContrastRatio(activeTabBorder.color, cs.surface) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            assertTrue(
                "${palette.key} inactive tab border contrast on surface (< 4.5)",
                ColorContrast.compositedContrastRatio(inactiveTabBorder.color, cs.surface) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }

        val standardBudget = resolveTerminalRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 1.dp,
        )
        val highContrastBudget = resolveTerminalRailChromeBudget(
            baseGap = 4.dp,
            mergeHeaderIntoRail = true,
            dividerThickness = 2.dp,
        )
        assertEquals(standardBudget.extraFixedHeight + 1.dp, highContrastBudget.extraFixedHeight)

        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = darkPalette,
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = true,
                ) {
                    val state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = true,
                        isCompactHeight = true,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("HIGH_CONTRAST_RAIL_BODY")
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_terminal_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_compact_rail_header").assertIsDisplayed()
    }

    @Test
    fun terminalModalChromeTokensHighContrastMeet2dpBorder45ChromeAnd70Text() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
            val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)
            val tokens = modalChromeTokens(
                pack = LayoutPacks.TERMINAL,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = Typography(),
                extra = extra,
                resolvedLook = look,
            )

            assertEquals("${palette.key} modal borderWidth", 2.dp, tokens.borderWidth)
            val border = tokens.border
            assertNotNull("${palette.key} modal border", border)
            assertEquals("${palette.key} modal BorderStroke width", 2.dp, border!!.width)
            val strokeColor = (border.brush as SolidColor).value

            assertTrue(
                "${palette.key} border stroke contrast (< 4.5)",
                ColorContrast.compositedContrastRatio(strokeColor, tokens.opaqueSurfaceRef) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            assertTrue(
                "${palette.key} drag handle contrast (< 4.5)",
                ColorContrast.compositedContrastRatio(tokens.dragHandleColor, tokens.opaqueSurfaceRef) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            val closeBg = if (tokens.panelStyle.headerBackground.alpha > 0f) {
                tokens.headerBackgroundRef
            } else {
                tokens.opaqueSurfaceRef
            }
            assertTrue(
                "${palette.key} close icon contrast (< 4.5)",
                ColorContrast.compositedContrastRatio(tokens.panelStyle.closeIconTint, closeBg) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
            fun expectedTextFloor(bg: Color): Double {
                val maxAchievable = maxOf(
                    ColorContrast.contrastRatio(Color.White, bg),
                    ColorContrast.contrastRatio(Color.Black, bg),
                )
                return minOf(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, maxAchievable - 0.01)
            }
            assertTrue(
                "${palette.key} body text contrast (< 7.0)",
                ColorContrast.contrastRatio(tokens.contentColor, tokens.opaqueSurfaceRef) >= expectedTextFloor(tokens.opaqueSurfaceRef),
            )
            assertTrue(
                "${palette.key} header text contrast (< 7.0)",
                ColorContrast.contrastRatio(tokens.headerForeground, tokens.headerBackgroundRef) >= expectedTextFloor(tokens.headerBackgroundRef),
            )
            assertTrue(
                "${palette.key} subtitle text contrast (< 7.0)",
                ColorContrast.contrastRatio(tokens.subtitleColor, tokens.subtitleBackgroundRef) >= expectedTextFloor(tokens.subtitleBackgroundRef),
            )
            assertTrue(
                "${palette.key} destructive text contrast (< 7.0)",
                ColorContrast.contrastRatio(tokens.destructiveContent, tokens.destructiveContainer) >= expectedTextFloor(tokens.destructiveContainer),
            )
            assertTrue(
                "${palette.key} dismiss text contrast (< 7.0)",
                ColorContrast.contrastRatio(tokens.dismissContent, tokens.opaqueSurfaceRef) >= expectedTextFloor(tokens.opaqueSurfaceRef),
            )
        }
    }

    @Test
    fun terminalNativeControlsHighContrastMeet70TextAnd2dp45SliderThumbBorder() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL)
            val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = true)

            assertEquals("${palette.key} high-contrast controlBorderWidth", 2.dp, look.controlBorderWidth)

            val switchOnFg = resolveTerminalSwitchForegroundColor(checked = true, look = look, colorScheme = cs)
            val switchOffFg = resolveTerminalSwitchForegroundColor(checked = false, look = look, colorScheme = cs)
            val checkboxOnFg = resolveTerminalCheckboxForegroundColor(look = look, colorScheme = cs)
            val sliderThumbBorder = resolveTerminalSliderThumbBorderColor(look = look, colorScheme = cs)

            assertTrue(
                "${palette.key} switch ON fg contrast (< 7.0)",
                ColorContrast.contrastRatio(switchOnFg, cs.primary) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "${palette.key} switch OFF fg contrast (< 7.0)",
                ColorContrast.contrastRatio(switchOffFg, cs.background) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "${palette.key} checkbox ON fg contrast (< 7.0)",
                ColorContrast.contrastRatio(checkboxOnFg, cs.primary) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertTrue(
                "${palette.key} slider thumb border contrast (< 4.5)",
                ColorContrast.compositedContrastRatio(sliderThumbBorder, cs.primary) >= LookResolver.HIGH_CONTRAST_CHROME_FLOOR,
            )
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = darkPalette,
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = true,
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Box(modifier = Modifier.padding(4.dp)) {
                            SkinSwitchIndicator(checked = true, enabled = true)
                        }
                        Box(modifier = Modifier.padding(4.dp)) {
                            SkinCheckboxIndicator(checked = true, enabled = true)
                        }
                        Box(modifier = Modifier.padding(4.dp)) {
                            SkinRadioIndicator(selected = true, enabled = true)
                        }
                        SkinSlider(
                            value = 0.65f,
                            onValueChange = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("skin_switch_terminal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("skin_checkbox_terminal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("skin_radio_terminal", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("skin_slider_thumb_terminal", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun terminalWorldMapOverlaysCanvasTilesAndMinimapUsePrimaryWireframeBordersInStandardAndHighContrast() {
        for (highContrast in listOf(false, true)) {
            val expectedWidth = if (highContrast) 2.dp else 1.dp
            val expectedContrastFloor = if (highContrast) {
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR
            } else {
                ColorContrast.WCAG_AA_CHROME
            }

            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val expectedWireframeBorder = look.viewportOverlayBorder
                assertNotNull("${palette.key} (hc=$highContrast) viewportOverlayBorder", expectedWireframeBorder)
                assertEquals("${palette.key} (hc=$highContrast) viewportOverlayBorder width", expectedWidth, expectedWireframeBorder!!.width)
                val expectedWireframeColor = (expectedWireframeBorder.brush as SolidColor).value

                // Seven World Map overlays omit borderColor so they inherit look.viewportOverlayBorder.
                val (overlayStyle, _) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = cs.hudOverlaySurface(look),
                    borderColor = null,
                )
                assertNotNull("${palette.key} (hc=$highContrast) overlay style border", overlayStyle.border)
                assertEquals("${palette.key} (hc=$highContrast) overlay border width", expectedWidth, overlayStyle.border!!.width)
                assertEquals(
                    "${palette.key} (hc=$highContrast) overlay border color must match Terminal primary wireframe token",
                    expectedWireframeColor,
                    (overlayStyle.border!!.brush as SolidColor).value,
                )
                assertTrue(
                    "${palette.key} (hc=$highContrast) overlay border contrast",
                    ColorContrast.compositedContrastRatio(expectedWireframeColor, look.cardContrastSurface) >= expectedContrastFloor,
                )

                // Error overlay retains semantic error border rather than Terminal primary wireframe.
                val (errorOverlayStyle, _) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = cs.hudOverlaySurface(look),
                    borderColor = cs.error,
                )
                assertNotNull("${palette.key} (hc=$highContrast) error overlay border", errorOverlayStyle.border)
                assertEquals("${palette.key} (hc=$highContrast) error overlay border width", expectedWidth, errorOverlayStyle.border!!.width)
                if (cs.error != cs.primary) {
                    assertNotEquals(
                        "${palette.key} (hc=$highContrast) error overlay must stay distinct from primary wireframe border",
                        expectedWireframeColor,
                        (errorOverlayStyle.border!!.brush as SolidColor).value,
                    )
                }

                // World Map canvas routes through Terminal's primary wireframe border token.
                val terminalCanvasColor = resolveWorldMapCanvasBorderColor(
                    look = look,
                    colorScheme = cs,
                    isPipBoy = false,
                    pipBoyAccent = Color.Green,
                )
                assertEquals(
                    "${palette.key} (hc=$highContrast) Terminal canvas border must use primary wireframe token",
                    expectedWireframeColor,
                    terminalCanvasColor,
                )
                assertEquals(
                    "${palette.key} (hc=$highContrast) Pip-Boy canvas border must preserve pipBoyAccent",
                    Color.Green,
                    resolveWorldMapCanvasBorderColor(
                        look = look,
                        colorScheme = cs,
                        isPipBoy = true,
                        pipBoyAccent = Color.Green,
                    ),
                )

                // World Map tiles: current uses full cs.primary, non-current uses dimmed primary wireframe hue.
                val currentTileColor = resolveWorldMapTileBorderColor(
                    look = look,
                    colorScheme = cs,
                    isCurrent = true,
                )
                val nonCurrentTileColor = resolveWorldMapTileBorderColor(
                    look = look,
                    colorScheme = cs,
                    isCurrent = false,
                )
                assertEquals("${palette.key} (hc=$highContrast) current tile border", cs.primary, currentTileColor)
                assertEquals(
                    "${palette.key} (hc=$highContrast) non-current tile border must use Terminal primary hue",
                    expectedWireframeColor.copy(alpha = 0.55f),
                    nonCurrentTileColor,
                )
                assertNotEquals(
                    "${palette.key} (hc=$highContrast) current and non-current Terminal tiles must stay visually distinct",
                    currentTileColor,
                    nonCurrentTileColor,
                )
                val resolvedNonCurrentTileSpec = resolveThemedBorderSpec(
                    look = look,
                    color = nonCurrentTileColor,
                    width = resolveWorldMapTileBorderWidth(look = look, isCurrent = false),
                    shape = RectangleShape,
                )
                assertEquals("${palette.key} (hc=$highContrast) non-current tile border width", expectedWidth, resolvedNonCurrentTileSpec.width)
                assertTrue(
                    "${palette.key} (hc=$highContrast) non-current tile border contrast",
                    ColorContrast.compositedContrastRatio(resolvedNonCurrentTileSpec.color, look.cardContrastSurface) >= expectedContrastFloor,
                )

                // Minimap status chip inherits viewportOverlayBorder when healthy and preserves
                // semantic secondary border on CDN_UNREACHABLE; MapMiniReadout uses look.cardBorder.
                val (miniWarnOverlayStyle, _) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = cs.hudOverlaySurface(look),
                    borderColor = cs.secondary,
                )
                assertNotNull("${palette.key} (hc=$highContrast) minimap warning overlay border", miniWarnOverlayStyle.border)
                assertEquals("${palette.key} (hc=$highContrast) minimap warning overlay border width", expectedWidth, miniWarnOverlayStyle.border!!.width)
                assertNotNull("${palette.key} (hc=$highContrast) Terminal minimap readout cardBorder", look.cardBorder)
                assertEquals("${palette.key} (hc=$highContrast) Terminal minimap readout cardBorder width", expectedWidth, look.cardBorder!!.width)
                assertEquals(
                    "${palette.key} (hc=$highContrast) Terminal minimap readout cardBorder color",
                    expectedWireframeColor,
                    (look.cardBorder!!.brush as SolidColor).value,
                )
            }

            // Non-Terminal packs preserve outlineVariant canvas/tile borders.
            for (nonTerminalPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO, LayoutPacks.BRUTALIST)) {
                val cs = buildLinkpointColorScheme(darkPalette, nonTerminalPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(darkPalette, nonTerminalPack, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(nonTerminalPack, cs, extra, highContrast = highContrast)

                assertEquals(
                    "${nonTerminalPack.key} (hc=$highContrast) canvas border must preserve outlineVariant",
                    cs.outlineVariant,
                    resolveWorldMapCanvasBorderColor(
                        look = look,
                        colorScheme = cs,
                        isPipBoy = false,
                        pipBoyAccent = Color.Green,
                    ),
                )
                assertEquals(
                    "${nonTerminalPack.key} (hc=$highContrast) non-current tile border must preserve outlineVariant",
                    cs.outlineVariant,
                    resolveWorldMapTileBorderColor(
                        look = look,
                        colorScheme = cs,
                        isCurrent = false,
                    ),
                )
            }
        }
    }

    @Test
    fun terminalWorldMapOverlaysAndMinimapComposeInStandardAndHighContrast() {
        var highContrast by mutableStateOf(false)
        val agentPositionFlow = MutableStateFlow<app.linkpoint.core.scene.Vec3?>(null)
        val headingDegreesFlow = MutableStateFlow<Int?>(90)
        val drawDistanceMetersFlow = MutableStateFlow(128f)
        val nearbyFlow = MutableStateFlow<List<app.linkpoint.core.model.NearbyAvatar>>(emptyList())
        val sampleBlock = MapBlockInfo(
            x = 1001,
            y = 1000,
            name = "Morris",
            access = 13,
            regionFlags = 0L,
            waterHeight = 20,
            agents = 4,
            mapImageId = java.util.UUID(0L, 0L),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = darkPalette,
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        WorldMapFloatingSearchBar(
                            destination = "Morris",
                            parsedDestination = null,
                            parsedLocalCoordinates = null,
                            isConnected = true,
                            isSearching = false,
                            onDestinationChange = {},
                            onFind = {},
                            onImeSearch = {},
                        )
                        WorldMapFloatingSearchResultsOverlay(
                            isSearching = false,
                            searchError = null,
                            searchResults = listOf(sampleBlock),
                            lastSearchQuery = "Morris",
                            selectedTarget = null,
                            onSelectResult = {},
                        )
                        WorldMapAdaptiveZoomStack(
                            layout = MapScreenAccessibility.MapZoomStackLayout.HORIZONTAL,
                            onZoomIn = {},
                            onZoomOut = {},
                            onRecenter = {},
                            onOpenControls = {},
                        )
                        WorldMapDirectionalPanBar(
                            onPanWest = {},
                            onPanNorth = {},
                            onPanSouth = {},
                            onPanEast = {},
                        )
                        MapMiniReadout(
                            regionName = "Ahern",
                            agentPositionFlow = agentPositionFlow,
                            headingDegreesFlow = headingDegreesFlow,
                            drawDistanceMetersFlow = drawDistanceMetersFlow,
                            hideLocation = false,
                            showFooter = false,
                        )
                        WorldMapMiniStatusChip(
                            drawDistanceMetersFlow = drawDistanceMetersFlow,
                            nearbyFlow = nearbyFlow,
                            tileStatus = WorldMapTileStatus.LIVE,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("map_floating_search_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("map_search_results_list").assertIsDisplayed()
        composeRule.onNodeWithTag("map_zoom_stack").assertIsDisplayed()
        composeRule.onNodeWithTag("map_pan_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_readout").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_status_chip").assertIsDisplayed()

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("map_floating_search_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("map_search_results_list").assertIsDisplayed()
        composeRule.onNodeWithTag("map_zoom_stack").assertIsDisplayed()
        composeRule.onNodeWithTag("map_pan_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_readout").assertIsDisplayed()
        composeRule.onNodeWithTag("map_mini_status_chip").assertIsDisplayed()
    }

    @Test
    fun terminalThemedTextFieldAppliesTwoDpHighContrastOutlineAndPreservesStates() {
        val standardCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.TERMINAL, highContrast = false)
        val standardExtra = buildLinkpointExtraColors(darkPalette, LayoutPacks.TERMINAL)
        val standardLook = LookResolver.resolve(LayoutPacks.TERMINAL, standardCs, standardExtra, highContrast = false)
        val standardThickness = resolveThemedTextFieldOutlineBorderThickness(standardLook)
        assertEquals(1.dp, standardThickness.unfocused)
        assertEquals(2.dp, standardThickness.focused)

        val hcCs = buildLinkpointColorScheme(darkPalette, LayoutPacks.TERMINAL, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(darkPalette, LayoutPacks.TERMINAL)
        val hcLook = LookResolver.resolve(LayoutPacks.TERMINAL, hcCs, hcExtra, highContrast = true)
        val hcThickness = resolveThemedTextFieldOutlineBorderThickness(hcLook)
        assertEquals(2.dp, hcThickness.unfocused)
        assertEquals(2.5.dp, hcThickness.focused)

        var highContrast by mutableStateOf(true)
        var stringValue by mutableStateOf("")
        var tfvValue by mutableStateOf(TextFieldValue(""))
        var capturedColors: TextFieldColors? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = darkPalette,
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    capturedColors = resolveThemedTextFieldColors(look = look, colorScheme = cs)
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        ThemedTextField(
                            value = stringValue,
                            onValueChange = { stringValue = it },
                            label = { Text("Command") },
                            supportingText = { Text("Enter SL command") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("terminal_hc_string_field"),
                        )
                        ThemedTextField(
                            value = tfvValue,
                            onValueChange = { tfvValue = it },
                            label = { Text("Error Field") },
                            errorMessage = "Invalid syntax",
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("terminal_hc_error_field"),
                        )
                        ThemedTextField(
                            value = "Read-only",
                            onValueChange = {},
                            label = { Text("Disabled Field") },
                            enabled = false,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("terminal_hc_disabled_field"),
                        )
                    }
                }
            }
        }

        val colors = requireNotNull(capturedColors)
        assertEquals(hcLook.inputUnfocusedBorder, colors.unfocusedIndicatorColor)
        assertEquals(hcLook.inputFocusedBorder, colors.focusedIndicatorColor)
        assertTrue(
            "High Contrast unfocused border must meet 4.5:1 contrast",
            ColorContrast.contrastRatio(colors.unfocusedIndicatorColor, hcLook.inputContainer) >=
                LookResolver.HIGH_CONTRAST_CHROME_FLOOR - 0.01,
        )

        // High Contrast routes String, TextFieldValue (error), and disabled fields through the 2dp custom outline container.
        composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("terminal_hc_string_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("terminal_hc_error_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("terminal_hc_disabled_field")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        composeRule.onNodeWithText("Invalid syntax").assertIsDisplayed()
        composeRule.onNodeWithTag("terminal_hc_string_field").performTextInput("/say hello")
        composeRule.waitForIdle()
        assertEquals("/say hello", stringValue)

        composeRule.onNodeWithTag("terminal_hc_error_field").performTextInput("cmd")
        composeRule.waitForIdle()
        assertEquals("cmd", tfvValue.text)

        // Toggling High Contrast off returns Terminal (1dp controlBorderWidth) to the standard OutlinedTextField branch.
        highContrast = false
        composeRule.waitForIdle()
        composeRule.onNode(
            hasTestTag(THEMED_TEXT_FIELD_CUSTOM_OUTLINE_TAG) and hasAnyAncestor(hasTestTag("terminal_hc_string_field")),
            useUnmergedTree = true,
        ).assertDoesNotExist()
    }

    @Test
    fun terminalProjectedWorldLabelAndHoverTooltipUsePrimaryWireframeBorderTokens() {
        var verifiedDistinctFromTrackOutline = 0
        var verifiedDistinctFromOutlineVariant = 0

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.TERMINAL, cs, extra, highContrast = highContrast)
                val expectedWidth = if (highContrast) 2.dp else 1.dp
                val expectedRawBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder

                assertEquals("${palette.key} (hc=$highContrast) hudOverlayBorderAlpha", 1.0f, look.hudOverlayBorderAlpha, 0.0001f)
                assertEquals("${palette.key} (hc=$highContrast) controlBorderWidth", expectedWidth, look.controlBorderWidth)

                for (glassEnabled in listOf(true, false)) {
                    val labelStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = LayoutPacks.TERMINAL,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals("${palette.key} label cornerStyle", HudOverlayCornerStyle.ROUNDED, labelStyle.cornerStyle)
                    assertEquals("${palette.key} label bubbleCornerDp", 4.dp, labelStyle.bubbleCornerDp)
                    assertEquals("${palette.key} label nameplateCornerDp", 4.dp, labelStyle.nameplateCornerDp)
                    assertEquals("${palette.key} label hoverCornerDp", 4.dp, labelStyle.hoverCornerDp)
                    assertEquals("${palette.key} label borderWidthDp (hc=$highContrast)", expectedWidth, labelStyle.borderWidthDp)
                    assertEquals("${palette.key} label border alpha (hc=$highContrast, glass=$glassEnabled)", 1.0f, labelStyle.borderColor.alpha, 0.0001f)

                    val labelBackdrops = resolveProjectedOverlayBackdropEnvelope(labelStyle.nameplateFill) +
                        resolveProjectedOverlayBackdropEnvelope(labelStyle.hoverFill)
                    val expectedLabelBorder = resolveProjectedOverlayBorderColor(
                        rawBorder = expectedRawBorder,
                        backgrounds = labelBackdrops,
                        minRatio = look.chromeFloor,
                    ).copy(alpha = 1.0f)
                    assertEquals("${palette.key} label borderColor uses primary wireframe token", expectedLabelBorder, labelStyle.borderColor)
                    for (bg in labelBackdrops) {
                        assertTrue(
                            "${palette.key} label border contrast (< ${look.chromeFloor})",
                            ColorContrast.compositedContrastRatio(labelStyle.borderColor, bg) >= look.chromeFloor,
                        )
                    }
                    if (!highContrast && glassEnabled && labelStyle.borderColor != extra.trackOutline.copy(alpha = 0.90f)) {
                        verifiedDistinctFromTrackOutline++
                    }

                    val tooltipStyle = resolveViewportHoverTooltipFrameStyle(
                        layout = LayoutPacks.TERMINAL,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals("${palette.key} tooltip cornerStyle", HudOverlayCornerStyle.ROUNDED, tooltipStyle.cornerStyle)
                    assertEquals("${palette.key} tooltip cornerSizeDp", 4.dp, tooltipStyle.cornerSizeDp)
                    assertEquals("${palette.key} tooltip borderWidthDp (hc=$highContrast)", expectedWidth, tooltipStyle.borderWidthDp)
                    assertEquals("${palette.key} tooltip border alpha (hc=$highContrast, glass=$glassEnabled)", 1.0f, tooltipStyle.borderColor.alpha, 0.0001f)

                    val expectedTooltipBorder = cs.hudOverlayBorderColor(
                        look = look,
                        baseColor = expectedRawBorder,
                        minAlpha = look.hudOverlayBorderAlpha,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals("${palette.key} tooltip borderColor uses primary wireframe token", expectedTooltipBorder, tooltipStyle.borderColor)

                    val tooltipBackdrops = if (tooltipStyle.fillColor.alpha >= 1f) {
                        listOf(tooltipStyle.fillColor.copy(alpha = 1f))
                    } else {
                        listOf(
                            ColorContrast.compositeOver(tooltipStyle.fillColor, Color.Black),
                            ColorContrast.compositeOver(tooltipStyle.fillColor, Color.White),
                        )
                    }
                    for (bg in tooltipBackdrops) {
                        assertTrue(
                            "${palette.key} tooltip border contrast (< ${look.chromeFloor})",
                            ColorContrast.compositedContrastRatio(tooltipStyle.borderColor, bg) >= look.chromeFloor,
                        )
                    }
                    val fallbackTooltipBorder = cs.hudOverlayBorderColor(
                        look = look,
                        minAlpha = 0.65f,
                        glassEnabled = glassEnabled,
                    )
                    if (!highContrast && glassEnabled && tooltipStyle.borderColor != fallbackTooltipBorder) {
                        verifiedDistinctFromOutlineVariant++
                    }
                }
            }
        }

        assertTrue("Expected Terminal label borders to differ from trackOutline", verifiedDistinctFromTrackOutline > 0)
        assertTrue("Expected Terminal tooltip borders to differ from outlineVariant fallback", verifiedDistinctFromOutlineVariant > 0)
    }

    @Test
    fun terminalSubtleAndDoubleEditorialDividersPreserveWireframeThicknessAndContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(LayoutPacks.TERMINAL, stdCs, stdExtra, highContrast = false)
            val stdBgRef = stdLook.cardContrastSurface.copy(alpha = 1f)

            val stdSubtle = resolveThemedDividerStyle(stdLook, style = ThemedDividerStyle.SUBTLE)
            assertEquals(
                "${palette.key}: Terminal SUBTLE divider must preserve 1.dp floor in standard contrast",
                1.dp,
                stdSubtle.thickness,
            )
            assertEquals(
                "${palette.key}: Terminal SUBTLE secondaryThickness must preserve 1.dp floor in standard contrast",
                1.dp,
                stdSubtle.secondaryThickness,
            )
            val stdSubtleContrast = ColorContrast.contrastRatio(stdSubtle.color, stdBgRef)
            assertTrue(
                "${palette.key}: Terminal SUBTLE divider must meet WCAG AA chrome contrast >= 3.0:1, got $stdSubtleContrast",
                stdSubtleContrast >= ColorContrast.WCAG_AA_CHROME - 0.01,
            )

            val stdEditorial = resolveThemedDividerStyle(stdLook, style = ThemedDividerStyle.DOUBLE_EDITORIAL)
            assertEquals(
                "${palette.key}: Terminal DOUBLE_EDITORIAL secondaryThickness must preserve 1.dp floor in standard contrast",
                1.dp,
                stdEditorial.secondaryThickness,
            )
            assertEquals(
                "${palette.key}: Terminal DOUBLE_EDITORIAL gap must stay 2.dp",
                2.dp,
                stdEditorial.doubleRuleGap,
            )

            val hcCs = buildLinkpointColorScheme(palette, LayoutPacks.TERMINAL, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, LayoutPacks.TERMINAL, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(LayoutPacks.TERMINAL, hcCs, hcExtra, highContrast = true)
            val hcBgRef = hcLook.cardContrastSurface.copy(alpha = 1f)

            val hcSubtle = resolveThemedDividerStyle(
                look = hcLook,
                style = ThemedDividerStyle.SUBTLE,
                highContrast = true,
            )
            assertTrue(
                "${palette.key}: High-contrast Terminal SUBTLE divider must be >= 2.dp, got ${hcSubtle.thickness}",
                hcSubtle.thickness >= 2.dp,
            )
            assertTrue(
                "${palette.key}: High-contrast Terminal SUBTLE secondaryThickness must be >= 2.dp, got ${hcSubtle.secondaryThickness}",
                hcSubtle.secondaryThickness >= 2.dp,
            )
            val hcSubtleContrast = ColorContrast.contrastRatio(hcSubtle.color, hcBgRef)
            assertTrue(
                "${palette.key}: High-contrast Terminal SUBTLE divider must meet 4.5:1 contrast, got $hcSubtleContrast",
                hcSubtleContrast >= 4.5 - 0.01,
            )

            val hcEditorial = resolveThemedDividerStyle(
                look = hcLook,
                style = ThemedDividerStyle.DOUBLE_EDITORIAL,
                highContrast = true,
            )
            assertTrue(
                "${palette.key}: High-contrast Terminal DOUBLE_EDITORIAL secondaryThickness must be >= 2.dp, got ${hcEditorial.secondaryThickness}",
                hcEditorial.secondaryThickness >= 2.dp,
            )
        }
    }

    @Test
    fun terminalVerticalDividerAndAdaptivePreviewCardHonorPrimaryColorAndHighContrastThickness() {
        var highContrast by mutableStateOf(false)
        var stacked by mutableStateOf(false)
        var observedLook: app.linkpoint.viewer.theme.ResolvedLook? = null
        var observedOutlineVariant: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = darkPalette,
                layout = LayoutPacks.TERMINAL,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                observedLook = look
                observedOutlineVariant = MaterialTheme.colorScheme.outlineVariant
                val dividerStyle = resolveThemedDividerStyle(
                    look = look,
                    highContrast = highContrast,
                )
                Column {
                    ThemedVerticalDivider(
                        modifier = Modifier
                            .height(20.dp)
                            .testTag("terminal_vertical_divider_probe"),
                    )
                    Layout(
                        modifier = Modifier.width(if (stacked) 300.dp else 400.dp),
                        content = {
                            Box(modifier = Modifier.testTag("adaptive_probe_preview"))
                            Box(modifier = Modifier.testTag("adaptive_probe_divider"))
                            Box(modifier = Modifier.testTag("adaptive_probe_content")) {
                                Text("Content")
                            }
                        },
                    ) { measurables, constraints ->
                        measureAdaptivePreviewCard(
                            measurables = measurables,
                            constraints = constraints,
                            fontScale = if (stacked) 1.6f else 1.0f,
                            dividerThickness = dividerStyle.thickness,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val stdLook = requireNotNull(observedLook)
        assertEquals(ChromeProfile.TERMINAL_CRT, stdLook.chromeProfile)
        val stdStyle = resolveThemedDividerStyle(look = stdLook, highContrast = false)
        assertNotEquals(
            "Terminal divider color must use primary headerDividerColor rather than outlineVariant",
            observedOutlineVariant,
            stdStyle.color,
        )
        assertEquals(1.dp, stdStyle.thickness)
        val stdVertBounds = composeRule.onNodeWithTag("terminal_vertical_divider_probe").getUnclippedBoundsInRoot()
        assertTrue("Expected 1dp ThemedVerticalDivider width, got ${stdVertBounds.width}", stdVertBounds.width in 0.75.dp..1.25.dp)
        val stdHorizDividerBounds = composeRule.onNodeWithTag("adaptive_probe_divider").getUnclippedBoundsInRoot()
        assertTrue("Expected 1dp horizontal adaptive divider width, got ${stdHorizDividerBounds.width}", stdHorizDividerBounds.width in 0.75.dp..1.25.dp)

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcLook = requireNotNull(observedLook)
        val hcStyle = resolveThemedDividerStyle(look = hcLook, highContrast = true)
        assertEquals(2.dp, hcStyle.thickness)
        assertTrue(
            "High Contrast Terminal divider must meet 4.5:1 contrast",
            ColorContrast.contrastRatio(hcStyle.color, hcLook.cardSurface) >= 4.5 - 0.01,
        )
        val hcVertBounds = composeRule.onNodeWithTag("terminal_vertical_divider_probe").getUnclippedBoundsInRoot()
        assertTrue("Expected 2dp High Contrast ThemedVerticalDivider width, got ${hcVertBounds.width}", hcVertBounds.width in 1.75.dp..2.25.dp)
        val hcHorizDividerBounds = composeRule.onNodeWithTag("adaptive_probe_divider").getUnclippedBoundsInRoot()
        assertTrue("Expected 2dp High Contrast horizontal adaptive divider width, got ${hcHorizDividerBounds.width}", hcHorizDividerBounds.width in 1.75.dp..2.25.dp)

        composeRule.runOnUiThread { stacked = true }
        composeRule.waitForIdle()

        val hcStackedDividerBounds = composeRule.onNodeWithTag("adaptive_probe_divider").getUnclippedBoundsInRoot()
        assertTrue("Expected full-width stacked divider (> 200dp), got ${hcStackedDividerBounds.width}", hcStackedDividerBounds.width > 200.dp)
        assertTrue("Expected 2dp High Contrast stacked adaptive divider height, got ${hcStackedDividerBounds.height}", hcStackedDividerBounds.height in 1.75.dp..2.25.dp)
    }

    @Test
    fun virtualTouchJoystickRendersAndUsesButtonShapeCaptureRingUnderTerminal() {
        var observedCaptureShape: Shape? = null
        var observedButtonShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = darkPalette,
                layout = LayoutPacks.TERMINAL,
            ) {
                val look = LocalLinkpointLook.current
                observedCaptureShape = resolveJoystickCaptureShape(look)
                observedButtonShape = look.buttonShape
                VirtualTouchJoystick(
                    horizontalMode = JoystickHorizontalMode.STRAFE,
                    onStateChanged = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_touch_joystick").assertIsDisplayed()
        assertNotNull(observedButtonShape)
        assertEquals(
            "Terminal joystick capture shape must match look.buttonShape",
            observedButtonShape,
            observedCaptureShape,
        )
        assertNotEquals(
            "Terminal joystick capture shape must not fall back to CircleShape",
            CircleShape,
            observedCaptureShape,
        )
    }
}
