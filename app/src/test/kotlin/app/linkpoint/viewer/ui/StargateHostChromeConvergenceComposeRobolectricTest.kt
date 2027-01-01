package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral unit and Robolectric Compose UI tests verifying shared themed header and panel chrome
 * convergence across [LoginStartupOverlay] and [PersistentRadarMapPane] under Stargate Command
 * (standard and high-contrast), Default, and PSP XMB layout packs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StargateHostChromeConvergenceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun persistentRadarMapChevronIndexMapsAllSidePaneModesDeterministically() {
        assertEquals(0, resolvePersistentRadarMapChevronIndex(PersistentSidePaneMode.BOTH))
        assertEquals(1, resolvePersistentRadarMapChevronIndex(PersistentSidePaneMode.RADAR))
        assertEquals(2, resolvePersistentRadarMapChevronIndex(PersistentSidePaneMode.MAP))
    }

    @Test
    fun loginStartupOverlayRendersStargateThemedHeaderAndDividersAcrossStandardAndHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var overlay by mutableStateOf(StartupOverlay.SETTINGS)
        var backClicks = 0
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(
                    LocalUiAudioFeedback provides { sound -> capturedSounds += sound },
                ) {
                    LoginStartupOverlay(
                        host = app.host,
                        startupOverlay = overlay,
                        gridKey = "secondlife",
                        name = "Test Resident",
                        onBack = { backClicks++ },
                        onNavigateOverlay = {},
                        onOpenDiagnosticsFromDev = {},
                        onOpenMcpFromDev = {},
                        onConnectAndTeleport = { _, _ -> },
                    )
                }
            }
        }

        // Standard Stargate Command on Settings overlay
        val headerDivider = composeRule.onNodeWithTag("themed_screen_header_stargate_divider", useUnmergedTree = true)
        val _ = headerDivider.assertIsDisplayed()
        assertDecorativeClearedSemantics(headerDivider.fetchSemanticsNode().config)
        val headerDividerBounds = headerDivider.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected header Stargate divider height <= 4.5.dp, got ${headerDividerBounds.height}",
            headerDividerBounds.height <= 4.5.dp,
        )
        composeRule.onNodeWithTag("login_startup_overlay_subview_stargate_divider", useUnmergedTree = true)
            .assertDoesNotExist()

        val backButton = composeRule.onNodeWithTag("startup_settings_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val titleNode = composeRule.onNodeWithText(
            app.getString(R.string.shell_login_overlay_settings),
            ignoreCase = true,
        )
        val _ = titleNode.assertIsDisplayed()
        assertTrue(
            "Overlay title must expose TalkBack heading semantics",
            SemanticsProperties.Heading in titleNode.fetchSemanticsNode().config,
        )

        // Back button must invoke onBack without emitting BUTTON_TAP audio
        capturedSounds.clear()
        val _ = backButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, backClicks)
        assertEquals(0, capturedSounds.count { it == UiInteractionSound.BUTTON_TAP })

        // Sound overlay renders StargateTacticalRuleDivider below both header and SubViewBarHost
        composeRule.runOnUiThread { overlay = StartupOverlay.SOUND }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_screen_header_stargate_divider", useUnmergedTree = true)
            .assertIsDisplayed()
        val subviewDivider = composeRule.onNodeWithTag("login_startup_overlay_subview_stargate_divider", useUnmergedTree = true)
        val _ = subviewDivider.assertIsDisplayed()
        assertDecorativeClearedSemantics(subviewDivider.fetchSemanticsNode().config)
        val subviewDividerBounds = subviewDivider.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Sound SubViewBarHost Stargate divider height <= 4.5.dp, got ${subviewDividerBounds.height}",
            subviewDividerBounds.height <= 4.5.dp,
        )

        // High-contrast Stargate Command keeps both Stargate tactical dividers active
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("themed_screen_header_stargate_divider", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_startup_overlay_subview_stargate_divider", useUnmergedTree = true)
            .assertIsDisplayed()

        // Default layout pack omits Stargate dividers while keeping back button functional
        composeRule.runOnUiThread {
            highContrast = false
            layout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("themed_screen_header_stargate_divider", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("login_startup_overlay_subview_stargate_divider", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("startup_settings_back")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun persistentRadarMapPaneRendersStargateChromeAndSwitchesModesAcrossWideNarrowAndHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var paneWidth by mutableStateOf(680.dp)
        var paneMode by mutableStateOf(PersistentSidePaneMode.BOTH)
        var collapseClicks = 0

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = layout,
                glassEffectsEnabled = glassEnabled,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.size(width = paneWidth, height = 560.dp)) {
                    PersistentRadarMapPane(
                        host = app.host,
                        paneMode = paneMode,
                        onCyclePaneMode = {},
                        onSelectPaneMode = { paneMode = it },
                        onCollapseSidePane = { collapseClicks++ },
                    )
                }
            }
        }
        pumpFrames()

        // Wide Stargate Command header renders chevron telemetry, tactical divider, mode chips, and collapse control
        val _ = composeRule.onNodeWithTag("persistent_radar_map_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_header_title").assertIsDisplayed()

        val chevron = composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
        val _ = chevron.assertIsDisplayed()
        assertDecorativeClearedSemantics(chevron.fetchSemanticsNode().config)
        val chevronBounds = chevron.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected persistent_radar_map_stargate_chevron_accent visible bounds, got $chevronBounds",
            chevronBounds.width > 0f && chevronBounds.height > 0f,
        )

        val panelDivider = composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
        val _ = panelDivider.assertIsDisplayed()
        assertDecorativeClearedSemantics(panelDivider.fetchSemanticsNode().config)
        val panelDividerBounds = panelDivider.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected panel Stargate divider height <= 4.5.dp, got ${panelDividerBounds.height}",
            panelDividerBounds.height <= 4.5.dp,
        )

        // Switching modes via chips keeps Stargate chrome and header title functional
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.RADAR, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_map").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.MAP, paneMode)
        val _ = composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
            .assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("persistent_pane_mode_chip").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(PersistentSidePaneMode.BOTH, paneMode)

        // Collapse button remains functional
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").assertIsDisplayed().performClick()
        pumpFrames()
        assertEquals(1, collapseClicks)

        // Narrow stacked header + high contrast keeps Stargate chrome and mode chips intact
        composeRule.runOnUiThread {
            paneWidth = 360.dp
            highContrast = true
        }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("persistent_pane_mode_radar").assertIsDisplayed()

        // Default layout pack omits Stargate chevron accent and Stargate tactical rule divider
        composeRule.runOnUiThread {
            highContrast = false
            layout = LayoutPacks.DEFAULT
        }
        pumpFrames()
        composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
            .assertDoesNotExist()

        // PSP XMB with frosted glass omits Stargate chrome while preserving header & mode chips
        composeRule.runOnUiThread {
            layout = LayoutPacks.PSP_XMB
            glassEnabled = true
        }
        pumpFrames()
        composeRule.onNodeWithTag("persistent_radar_map_stargate_chevron_accent", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("panel_stargate_tactical_rule_divider", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("persistent_radar_map_header").assertIsDisplayed()
    }

    private fun assertDecorativeClearedSemantics(config: SemanticsConfiguration) {
        assertFalse(
            "Decorative Stargate chrome should not expose TalkBack contentDescription",
            SemanticsProperties.ContentDescription in config,
        )
        assertFalse(
            "Decorative Stargate chrome should not expose TalkBack text",
            SemanticsProperties.Text in config,
        )
        assertFalse(
            "Decorative Stargate chrome should not expose TalkBack role",
            SemanticsProperties.Role in config,
        )
    }
}
