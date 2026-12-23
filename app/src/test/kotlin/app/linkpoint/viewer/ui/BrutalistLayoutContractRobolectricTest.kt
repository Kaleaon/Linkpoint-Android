package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.CornerProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LoginHeaderStyle
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SkinControlProfile
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.SwitchControlStyle
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose contract tests verifying all seven Brutalist UI `testTag`
 * surfaces (`shell_brutalist_root`, `shell_brutalist_bar`, `shell_brutalist_rail`,
 * `login_header_brutalist`, `skin_switch_brutalist`, `skin_checkbox_brutalist`, and
 * `skin_radio_brutalist`) alongside runtime 0dp corners, 1dp borders, zero shadows, and
 * exposed uppercase monospace headers.
 */
@RunWith(RobolectricTestRunner::class)
class BrutalistLayoutContractRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val brutalistPack: LayoutPack = LayoutPacks.BRUTALIST

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Raw Grid · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    private fun assertRenderedMonospaceUppercaseHeader(
        expectedTitleUpper: String,
        expectedSubtitleUpper: String,
    ) {
        val titleNode = composeRule.onNodeWithText(expectedTitleUpper)
        val _ = titleNode.assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedSubtitleUpper).assertIsDisplayed()

        // Brutalist headers are exposed uppercase strings without bracket ornaments.
        composeRule.onNodeWithText("[$expectedTitleUpper]").assertDoesNotExist()
        composeRule.onNodeWithText("[ $expectedTitleUpper ]").assertDoesNotExist()

        val layouts = mutableListOf<TextLayoutResult>()
        val action = titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
        assertTrue("Expected GetTextLayoutResult action on Brutalist title header", action.action?.invoke(layouts) == true)
        assertTrue("Expected non-empty TextLayoutResult for Brutalist title header", layouts.isNotEmpty())
        val layoutInput = layouts.first().layoutInput
        assertEquals(expectedTitleUpper, layoutInput.text.text)
        assertFalse(
            "Brutalist header must not include bracket ornaments",
            layoutInput.text.text.contains('[') || layoutInput.text.text.contains(']'),
        )
        assertEquals(
            "Brutalist top-bar title must render with FontFamily.Monospace",
            FontFamily.Monospace,
            layoutInput.style.fontFamily,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactBar_rendersUppercaseMonospaceHeaderAndUpdatesSelectionOnClick() {
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BRUTALIST,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Brutalist compact body")
                }
            }
        }

        // Compact phone viewport renders root + bottom bar and hides the wide side rail.
        val _ = composeRule.onNodeWithTag("shell_brutalist_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_brutalist_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_brutalist_rail").assertDoesNotExist()

        assertRenderedMonospaceUppercaseHeader(
            expectedTitleUpper = "LOCAL CHAT",
            expectedSubtitleUpper = "RAW GRID · 128,128",
        )

        // Clicking a different compact bar tab honors >= 48dp touch target and updates active selection.
        val targetDestination = NavDestination.COMPACT_ITEMS.first { it != NavDestination.CHAT }
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Brutalist tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideRail_matchesPackGeometryAndUpdatesSelectionOnClick() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedState: ShellChromeState? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                val state = makeState(
                    isWide = true,
                    selected = selected,
                    onSelect = { selected = it },
                )
                observedState = state
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BRUTALIST,
                        state = state,
                    ) {
                        Text("Brutalist wide body")
                    }
                }
            }
        }

        val state = requireNotNull(observedState) { "Expected ShellChromeState for Brutalist wide rail" }
        assertEquals(
            "BRUTALIST must resolve LpPackGeometry from LpLayoutModel",
            LpLayoutModel.geometryFor("brutalist"),
            state.packGeometry,
        )

        // Wide viewport renders root + side rail and hides the compact bottom bar.
        val _ = composeRule.onNodeWithTag("shell_brutalist_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_brutalist_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_brutalist_bar").assertDoesNotExist()

        assertRenderedMonospaceUppercaseHeader(
            expectedTitleUpper = "LOCAL CHAT",
            expectedSubtitleUpper = "RAW GRID · 128,128",
        )

        val railBounds = composeRule.onNodeWithTag("shell_brutalist_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Brutalist rail width ${railBounds.width} must be >= $SHELL_PACK_RAIL_MIN_WIDTH",
            railBounds.width >= SHELL_PACK_RAIL_MIN_WIDTH - 0.5.dp,
        )
        assertTrue(
            "Brutalist rail width ${railBounds.width} must be <= $SHELL_ADAPTIVE_RAIL_MAX_WIDTH",
            railBounds.width <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH + 0.5.dp,
        )

        // Selecting Inventory on the wide rail updates active destination.
        val targetDestination = NavDestination.INVENTORY
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Wide Brutalist tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
    }

    @Test
    fun loginScreen_rendersBrutalistBlockHeaderWhenBrutalistPackActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.BRUTALIST.key)

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val expectedLabel = app.getString(R.string.shell_login_brutalist_grid_access)
        val _ = composeRule.onNodeWithTag("login_header_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(expectedLabel).assertIsDisplayed()
    }

    @Test
    fun nativeControls_renderBrutalistIndicatorsInCheckedAndUncheckedStates() {
        var checked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                Column {
                    SkinSwitchIndicator(checked = checked, enabled = true)
                    SkinCheckboxIndicator(checked = checked, enabled = true)
                    SkinRadioIndicator(selected = checked, enabled = true)
                }
            }
        }

        // Unchecked / unselected state
        val _ = composeRule.onNodeWithTag("skin_switch_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_checkbox_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_radio_brutalist").assertIsDisplayed()

        // Checked / selected state
        checked = true
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("skin_switch_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_checkbox_brutalist").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("skin_radio_brutalist").assertIsDisplayed()
    }

    @Test
    fun linkpointTheme_resolvesBrutalistSharpZeroShadowMonospaceTokens() {
        var observedLayout: LayoutPack? = null
        var observedLook: ResolvedLook? = null
        var observedTypography: Typography? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = brutalistPack,
            ) {
                observedLayout = LocalLinkpointLayout.current
                observedLook = LocalLinkpointLook.current
                observedTypography = MaterialTheme.typography
            }
        }

        val layout = requireNotNull(observedLayout) { "Expected LocalLinkpointLayout inside LinkpointTheme" }
        val look = requireNotNull(observedLook) { "Expected LocalLinkpointLook inside LinkpointTheme" }
        val typography = requireNotNull(observedTypography) { "Expected MaterialTheme.typography inside LinkpointTheme" }

        // 0dp sharp corners across layout geometry and resolved look shapes
        assertEquals(CornerProfile.SHARP, layout.cornerProfile)
        assertEquals(0.dp, layout.cornerSmall)
        assertEquals(0.dp, layout.cornerMedium)
        assertEquals(0.dp, layout.cornerLarge)
        assertTrue("Brutalist navIndicatorRadius must be 0dp on all corners", layout.navIndicatorRadius.isZero)
        assertEquals(RectangleShape, look.navIndicatorShape)
        assertEquals(RectangleShape, look.cardShape)
        assertEquals(RectangleShape, look.panelShape)
        assertEquals(RectangleShape, look.controlTrackShape)
        assertEquals(RectangleShape, look.controlThumbShape)
        assertEquals(RectangleShape, look.checkboxShape)
        assertEquals(RectangleShape, look.radioShape)

        // 1dp solid borders across layout, panel, card, and control look tokens
        assertEquals(1.dp, layout.borderWidth)
        assertNotNull("Brutalist panelBorder must be present", look.panelBorder)
        assertEquals(1.dp, look.panelBorder?.width)
        assertNotNull("Brutalist cardBorder must be present", look.cardBorder)
        assertEquals(1.dp, look.cardBorder?.width)
        assertEquals(1.dp, look.controlBorderWidth)

        // Zero shadows and flat non-elevated chrome
        assertEquals(ShadowPolicy.NONE, layout.shadowPolicy)
        assertEquals(ShadowPolicy.NONE, look.shadowPolicy)
        assertEquals(0.dp, look.cardElevation)
        assertFalse("Brutalist chrome must not be elevated", look.elevatedChrome)

        // Exposed uppercase monospace display typography and Brutalist control/login profiles
        assertTrue("Brutalist headers must be uppercase", layout.uppercaseHeaders)
        assertEquals(FontFamily.Monospace, layout.displayFontFamily)
        assertEquals(FontFamily.Monospace, typography.displayLarge.fontFamily)
        assertEquals(FontFamily.Monospace, typography.headlineMedium.fontFamily)
        assertEquals(FontFamily.Monospace, typography.titleLarge.fontFamily)
        assertEquals(FontFamily.Monospace, typography.titleMedium.fontFamily)
        assertEquals(FontFamily.Monospace, typography.labelLarge.fontFamily)
        assertEquals(LoginHeaderStyle.BRUTALIST_BLOCK, look.loginHeaderStyle)
        assertEquals(
            SkinControlProfile(
                switchStyle = SwitchControlStyle.BRUTALIST_BLOCK,
                checkboxStyle = CheckboxControlStyle.BRUTALIST_BLOCK,
                radioStyle = RadioControlStyle.BRUTALIST_SQUARE,
                sliderThumbStyle = SliderThumbStyle.BRUTALIST_BLOCK,
                sliderTrackStyle = SliderTrackStyle.SHARP,
            ),
            look.controlProfile,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceState(
        voice: VoiceController,
        state: VoiceSessionState,
    ) {
        val field = VoiceController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(voice) as kotlinx.coroutines.flow.MutableStateFlow<VoiceSessionState>).value = state
    }

    @Test
    fun brutalistSettingsAccentBadgeAndCockpitPttPillUseMonospaceZeroTracking() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setVoicePttToggleMode(false)
        host.setVoicePttEnabled(true)
        setVoiceState(host.session.voice, VoiceSessionState.CONNECTED)

        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = brutalistPack,
                ) {
                    Column {
                        SettingsAccentBadge(
                            text = "Active",
                            accent = MaterialTheme.colorScheme.primary,
                        )
                        VoiceCockpitPill(
                            host = host,
                            onOpenControls = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val badgeNode = composeRule.onNodeWithText("ACTIVE")
            val _ = badgeNode.assertIsDisplayed()
            val badgeLayouts = mutableListOf<TextLayoutResult>()
            val badgeAction = badgeNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on SettingsAccentBadge", badgeAction.action?.invoke(badgeLayouts) == true)
            assertTrue("Expected TextLayoutResult for SettingsAccentBadge", badgeLayouts.isNotEmpty())
            assertEquals(FontFamily.Monospace, badgeLayouts.first().layoutInput.style.fontFamily)
            assertEquals(0.sp, badgeLayouts.first().layoutInput.style.letterSpacing)

            val pttNode = composeRule.onNodeWithTag("voice_cockpit_pill")
            val _ = pttNode.assertIsDisplayed()
            val pttLayouts = mutableListOf<TextLayoutResult>()
            val pttAction = pttNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on cockpit PTT pill", pttAction.action?.invoke(pttLayouts) == true)
            assertTrue("Expected TextLayoutResult for cockpit PTT pill", pttLayouts.isNotEmpty())
            assertEquals(FontFamily.Monospace, pttLayouts.first().layoutInput.style.fontFamily)
            assertEquals(0.sp, pttLayouts.first().layoutInput.style.letterSpacing)
        } finally {
            setVoiceState(host.session.voice, VoiceSessionState.IDLE)
        }
    }
}
