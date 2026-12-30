package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying:
 * - [QuickPrefsDrawer] omits inline [HudOverlayLayoutControls] sliders.
 * - [QuickPrefsDrawer] renders sections in usage-frequency order with everyday controls at the top.
 * - Tapping the compact HUD Overlay Layout summary row displays live scale/padding percentages,
 *   respects >= 48dp touch targets, and invokes both `onClose` and `onOpenHudLayoutSettings`.
 * - Tapping the Global Scale & Padding button in [WornHudPanel] clears transient world overlays
 *   and invokes `onOpenHudLayoutSettings` directly without opening [ActiveWorldTool.QUICK_PREFS].
 * - [SettingsScreen] deep-links to [SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY], clearing search/category
 *   filters, expanding the panel, scrolling to it, and clearing [app.linkpoint.viewer.ViewerHost.openSettingsTargetKey].
 */
@RunWith(RobolectricTestRunner::class)
class QuickPrefsDrawerHudLayoutDeepLinkComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsDrawerRemovesInlineHudLayoutSlidersAndOrdersSectionsByUsageFrequency() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val previousDevMode = host.developerModeEnabled.value
        host.setDeveloperModeEnabled(true)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    QuickPrefsDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Inline HudOverlayLayoutControls must no longer be embedded in QuickPrefsDrawer.
            composeRule.onNodeWithTag("quick_prefs_hud_layout_controls").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_hud_layout_global_scale_slider").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_hud_layout_reset_button").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_hud_layout_edit_2d_button").assertDoesNotExist()

            // Verify strict top-to-bottom section ordering by usage frequency.
            val orderedTags = listOf(
                "quick_routines_section",
                "quick_prefs_privacy_shield",
                "quick_prefs_accordion_lookat_privacy",
                "quick_prefs_presence_online",
                "quick_prefs_audio_master_mute",
                "quick_prefs_accordion_audio_chimes",
                "quick_prefs_accordion_sky_presets",
                "quick_prefs_draw_distance",
                "quick_prefs_accordion_graphics_advanced",
                "quick_prefs_accordion_camera_motion",
                "quick_prefs_accordion_touch_input",
                "quick_prefs_accordion_labels",
                "quick_prefs_accordion_parcel",
                "quick_prefs_accordion_beacons",
                "quick_prefs_hud_layout_settings_row",
            )

            val tops = orderedTags.map { tag ->
                tag to composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().top
            }
            for (i in 0 until tops.lastIndex) {
                val (prevTag, prevTop) = tops[i]
                val (nextTag, nextTop) = tops[i + 1]
                assertTrue(
                    "Expected '$prevTag' (top=$prevTop) to appear above '$nextTag' (top=$nextTop)",
                    prevTop < nextTop,
                )
            }
        } finally {
            host.setDeveloperModeEnabled(previousDevMode)
        }
    }

    @Test
    fun quickPrefsHudLayoutRowShowsLiveSummaryMeetsTouchTargetAndInvokesDeepLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.resetHudOverlayLayoutSettings()
        host.setGlobalHudScale(1.20f)
        host.setHudHorizontalPadding(0.10f)
        host.setHudTopPadding(0.06f)
        host.setHudBottomPadding(0.08f)

        var closeCount = 0
        var openHudLayoutCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = { closeCount += 1 },
                    onOpenHudLayoutSettings = { openHudLayoutCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val row = composeRule.onNodeWithTag("quick_prefs_hud_layout_settings_row")
        val _ = row.performScrollTo()
        val _ = row.assertIsDisplayed()
        val _ = row.assertHeightIsAtLeast(48.dp)

        val settings = host.hudOverlayLayoutSettings.value
        val expectedSubtitle = app.getString(
            R.string.hud_layout_panel_subtitle,
            settings.globalScalePercent,
            settings.horizontalPaddingPercent,
            settings.topPaddingPercent,
            settings.bottomPaddingPercent,
        )
        val _ = composeRule
            .onNodeWithTag("quick_prefs_hud_layout_settings_summary", useUnmergedTree = true)
            .assertTextEquals(expectedSubtitle)

        val _ = row.performClick()
        composeRule.waitForIdle()

        assertEquals("Tapping HUD layout row must close the docked sheet", 1, closeCount)
        assertEquals("Tapping HUD layout row must trigger Settings deep link", 1, openHudLayoutCount)
    }

    @Test
    fun settingsScreenDeepLinkClearsSearchExpandsHudOverlayLayoutPanelAndClearsKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Filter Settings to a different panel so HUD Overlay Layout is filtered out.
        composeRule.onNodeWithTag("settings_search_input").performTextInput("Lovense")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY).assertDoesNotExist()

        // Trigger the HUD Overlay Layout deep link.
        app.host.openSettingsTargetKey.value = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY
        composeRule.waitForIdle()

        assertNull(
            "SettingsScreen must clear openSettingsTargetKey after handling the deep link",
            app.host.openSettingsTargetKey.value,
        )
        composeRule.onNodeWithTag("settings_search_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_hud_layout_controls").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_hud_layout_global_scale_slider").assertIsDisplayed()
    }

    @Test
    fun openSettingsFromWorldSetsReturnDestinationTargetKeyAndNavigatesToMore() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSettingsTargetKey.value = null
        app.host.openSettingsRequested.value = false

        var recordedReturn: NavDestination? = null
        var recordedDestination: NavDestination? = null

        openSettingsFromWorld(
            host = app.host,
            targetKey = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
            onSetReturnDestination = { recordedReturn = it },
            onNavigate = { recordedDestination = it },
        )

        assertEquals(NavDestination.WORLD, recordedReturn)
        assertEquals(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY, app.host.openSettingsTargetKey.value)
        assertTrue(app.host.openSettingsRequested.value)
        assertEquals(NavDestination.MORE, recordedDestination)
    }

    @Test
    fun wornHudScaleAndPaddingActionClearsTransientOverlaysAndOpensHudLayoutSettingsDirectly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.openSettingsTargetKey.value = null
        app.host.openSettingsRequested.value = false

        var hudMenuOpen = true
        var selectedPickPresent = true
        var camControlsExpanded = true
        var hudEditLayoutMode = true
        var activeTool = ActiveWorldTool.PHOTOTOOLS
        var openHudLayoutCount = 0
        var recordedReturn: NavDestination? = null
        var recordedDestination: NavDestination? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                WornHudPanel(
                    wornHuds = emptyList(),
                    visibleHudIds = emptyList(),
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1000,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {
                        openHudLayoutSettingsFromWornHudSheet(
                            setHudMenuOpen = { hudMenuOpen = it },
                            clearSelectedPick = { selectedPickPresent = false },
                            setCamControlsExpanded = { camControlsExpanded = it },
                            setHudEditLayoutMode = { hudEditLayoutMode = it },
                            setActiveTool = { activeTool = it },
                            onOpenHudLayoutSettings = {
                                assertFalse("hudMenuOpen must clear before navigating", hudMenuOpen)
                                assertFalse("selectedPick must clear before navigating", selectedPickPresent)
                                assertFalse("camControlsExpanded must clear before navigating", camControlsExpanded)
                                assertFalse("hudEditLayoutMode must clear before navigating", hudEditLayoutMode)
                                assertEquals(
                                    "activeTool must reset to NONE before navigating",
                                    ActiveWorldTool.NONE,
                                    activeTool,
                                )
                                openHudLayoutCount += 1
                                openSettingsFromWorld(
                                    host = app.host,
                                    targetKey = SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
                                    onSetReturnDestination = { recordedReturn = it },
                                    onNavigate = { recordedDestination = it },
                                )
                            },
                        )
                    },
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule
            .onNodeWithTag("world_hud_open_layout_settings")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(hudMenuOpen)
        assertFalse(selectedPickPresent)
        assertFalse(camControlsExpanded)
        assertFalse(hudEditLayoutMode)
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertNotEquals(ActiveWorldTool.QUICK_PREFS, activeTool)
        assertEquals(1, openHudLayoutCount)
        assertEquals(NavDestination.WORLD, recordedReturn)
        assertEquals(SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY, app.host.openSettingsTargetKey.value)
        assertTrue(app.host.openSettingsRequested.value)
        assertEquals(NavDestination.MORE, recordedDestination)
    }

    @Test
    fun openHudLayoutSettingsFromWornHudSheetHandlesDefaultEmptyCallbackCleanly() {
        var hudMenuOpen = true
        var selectedPickPresent = true
        var camControlsExpanded = true
        var hudEditLayoutMode = true
        var activeTool = ActiveWorldTool.QUICK_PREFS

        openHudLayoutSettingsFromWornHudSheet(
            setHudMenuOpen = { hudMenuOpen = it },
            clearSelectedPick = { selectedPickPresent = false },
            setCamControlsExpanded = { camControlsExpanded = it },
            setHudEditLayoutMode = { hudEditLayoutMode = it },
            setActiveTool = { activeTool = it },
            onOpenHudLayoutSettings = {},
        )

        assertFalse(hudMenuOpen)
        assertFalse(selectedPickPresent)
        assertFalse(camControlsExpanded)
        assertFalse(hudEditLayoutMode)
        assertEquals(ActiveWorldTool.NONE, activeTool)
    }
}
