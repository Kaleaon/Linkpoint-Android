package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveStargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.PI

@RunWith(RobolectricTestRunner::class)
class StargateTacticalSurfacesComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateTacticalColorsMeetWcagAaChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val containers = listOf(
                colorScheme.background,
                colorScheme.surface,
                colorScheme.surfaceContainerLow,
                colorScheme.surfaceContainer,
                colorScheme.surfaceContainerHigh,
            )
            for (container in containers) {
                val resolved = resolveStargateTacticalColors(
                    accentColor = colorScheme.primary,
                    containerColor = container,
                    colorScheme = colorScheme,
                )
                val refBg = container.copy(alpha = 1f)
                val borderRatio = ColorContrast.contrastRatio(resolved.border, refBg)
                val activeRatio = ColorContrast.contrastRatio(resolved.chevronActive, refBg)
                val mutedRatio = ColorContrast.contrastRatio(resolved.chevronMuted, refBg)
                val dividerRatio = ColorContrast.contrastRatio(resolved.divider, refBg)
                val labelRatio = ColorContrast.contrastRatio(resolved.labelColor, refBg)
                assertTrue(
                    "Border contrast $borderRatio < 3.0 for ${palette.key}",
                    borderRatio >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active chevron contrast $activeRatio < 3.0 for ${palette.key}",
                    activeRatio >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Muted chevron contrast $mutedRatio < 3.0 for ${palette.key}",
                    mutedRatio >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Divider contrast $dividerRatio < 3.0 for ${palette.key}",
                    dividerRatio >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Label contrast $labelRatio < 4.5 for ${palette.key}",
                    labelRatio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun stargateChevronStripAndLoginChevronsMeetWcagAaContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val refBg = colorScheme.surfaceContainerLow.copy(alpha = 1f)

            val stripColors = resolveStargateChevronStripColors(
                colorScheme = colorScheme,
                surfaceBackground = colorScheme.surfaceContainerLow,
            )
            val stripActiveRatio = ColorContrast.contrastRatio(stripColors.active, refBg)
            val stripEngagedRatio = ColorContrast.contrastRatio(stripColors.engaged, refBg)
            val stripIdleRatio = ColorContrast.contrastRatio(stripColors.idle, refBg)
            assertTrue(
                "Chevron strip active contrast $stripActiveRatio < 3.0 for ${palette.key}",
                stripActiveRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Chevron strip engaged contrast $stripEngagedRatio < 3.0 for ${palette.key}",
                stripEngagedRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Chevron strip idle contrast $stripIdleRatio < 3.0 for ${palette.key}",
                stripIdleRatio >= ColorContrast.WCAG_AA_CHROME,
            )

            val loginColors = stargateTacticalColors(
                colorScheme = colorScheme,
                surfaceBackground = colorScheme.surfaceContainerLow,
            )
            val loginActiveRatio = ColorContrast.contrastRatio(loginColors.chevronActive, refBg)
            val loginIdleRatio = ColorContrast.contrastRatio(loginColors.chevronIdle, refBg)
            val loginLabelRatio = ColorContrast.contrastRatio(loginColors.labelColor, refBg)
            assertTrue(
                "Login active chevron contrast $loginActiveRatio < 3.0 for ${palette.key}",
                loginActiveRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Login idle chevron contrast $loginIdleRatio < 3.0 for ${palette.key}",
                loginIdleRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Login dialing label contrast $loginLabelRatio < 4.5 for ${palette.key}",
                loginLabelRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun polarRadarStargateTickHalosMeetWcagAaChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val tickColors = resolveStargateRadarTickColors(
                primary = colorScheme.primary,
                secondary = colorScheme.secondary,
                reticleHalo = extra.reticleHalo,
            )
            val primaryRatio = ColorContrast.contrastRatio(
                tickColors.primaryTick,
                tickColors.halo,
            )
            val secondaryRatio = ColorContrast.contrastRatio(
                tickColors.secondaryTick,
                tickColors.halo,
            )
            assertTrue(
                "Polar radar primary tick contrast $primaryRatio < 3.0 for ${palette.key}",
                primaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Polar radar secondary tick contrast $secondaryRatio < 3.0 for ${palette.key}",
                secondaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun soundRadarStargateTickHalosMeetWcagAaChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val colors = resolveSoundRadarContrastColors(colorScheme, extra)
            val primaryRatio = ColorContrast.contrastRatio(
                colors.stargatePrimaryTick.copy(alpha = 1f),
                colors.stargatePrimaryTickHalo.copy(alpha = 1f),
            )
            val secondaryRatio = ColorContrast.contrastRatio(
                colors.stargateSecondaryTick.copy(alpha = 1f),
                colors.stargateSecondaryTickHalo.copy(alpha = 1f),
            )
            assertTrue(
                "Stargate primary tick contrast $primaryRatio < 3.0 for ${palette.key}",
                primaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Stargate secondary tick contrast $secondaryRatio < 3.0 for ${palette.key}",
                secondaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun themedHudSurfaceAndToolPanelRenderUnderStargateAndDefaultPacks() {
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var closeCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.fillMaxSize()) {
                    ThemedHudSurface(modifier = Modifier.testTag("stargate_hud_surface_test")) {
                        ThemedToolPanel(
                            title = "Tactical Console",
                            onClose = { closeCount++ },
                            closeTestTag = "stargate_panel_close",
                        ) {
                            Text("Telemetry active")
                        }
                    }
                }
            }
        }

        for ((index, targetPack) in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT).withIndex()) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("stargate_hud_surface_test").assertIsDisplayed()
            val closeBtn = composeRule.onNodeWithTag("tool_panel_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = closeBtn.performClick()
            composeRule.waitForIdle()
            assertEquals("Close callback must fire for ${targetPack.key}", index + 1, closeCount)
        }
    }

    @Test
    fun soundRadarPreservesFootprintAndTouchPassthroughUnderStargateAndDefault() {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (PI / 4.0).toFloat(),
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "SG-1",
                ),
            ),
        )
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("stargate_radar_viewport")
                            .clickable { clicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                    )
                }
            }
        }

        val widths = mutableListOf<Float>()
        for ((index, targetPack) in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT).withIndex()) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
            val bounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(bounds.width.value, bounds.height.value, 0.5f)
            widths += bounds.width.value

            val _ = composeRule.onNodeWithTag("stargate_radar_viewport").performClick()
            assertEquals("SoundRadarOverlay must stay touch-passthrough for ${targetPack.key}", index + 1, clicks)
        }

        assertEquals("Stargate must not change radar outer diameter", widths[0], widths[1], 0.5f)
    }

    @Test
    fun worldPerformanceOverlayPreservesBoundsAndTouchTargetsUnderStargateAndDefault() {
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var disableCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { disableCount++ },
                )
            }
        }

        for ((index, targetPack) in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT).withIndex()) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val overlay = composeRule.onNodeWithTag("world_performance_monitor_overlay").assertIsDisplayed()
            val bounds = overlay.getUnclippedBoundsInRoot()
            assertTrue("Width ${bounds.width} >= $HUD_PERF_OVERLAY_MIN_WIDTH", bounds.width >= HUD_PERF_OVERLAY_MIN_WIDTH)
            assertTrue("Width ${bounds.width} <= $HUD_PERF_OVERLAY_MAX_WIDTH", bounds.width <= HUD_PERF_OVERLAY_MAX_WIDTH)

            val closeBtn = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = closeBtn.performClick()
            composeRule.waitForIdle()
            assertEquals("Disable callback must fire for ${targetPack.key}", index + 1, disableCount)
        }
    }

    @Test
    fun worldTouchCockpitPreservesTagsAndTouchTargetsUnderStargateAndDefault() {
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var exitCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                WorldTouchCockpit(
                    presentationState = ExternalPresentationState(
                        activeDisplayName = "External Display",
                        activeDisplayWidthPx = 1920,
                        activeDisplayHeightPx = 1080,
                    ),
                    cameraRig = CameraRig(),
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = { exitCount++ },
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }

        for ((index, targetPack) in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT).withIndex()) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_touch_cockpit_display_info").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_touch_cockpit_content").assertIsDisplayed()
            val exitBtn = composeRule.onNodeWithTag("world_touch_cockpit_exit_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = exitBtn.performClick()
            composeRule.waitForIdle()
            assertEquals("Exit callback must fire for ${targetPack.key}", index + 1, exitCount)
        }
    }

    @Test
    fun nonWorldSplitHostPreservesToggleRailAndHingeUnderStargateAndDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var toggleCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                NonWorldSplitHost(
                    host = host,
                    destination = NavDestination.CHAT,
                    splitMode = splitMode,
                    posture = WindowPostureState(),
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1200f,
                    containerHeightPx = 800f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                    sidePaneVisible = true,
                    onToggleSidePaneVisible = { toggleCount++ },
                    primaryContent = { Text("Primary Pane") },
                )
            }
        }

        for ((index, targetPack) in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT).withIndex()) {
            composeRule.runOnIdle {
                pack = targetPack
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_primary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
            val toggleRail = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
            val _ = toggleRail.performClick()
            composeRule.waitForIdle()
            assertEquals("Side pane toggle callback must fire for ${targetPack.key}", index + 1, toggleCount)
        }

        // Verify TABLETOP hinge spacer renders under Stargate Command
        composeRule.runOnIdle {
            pack = LayoutPacks.STARGATE
            splitMode = SplitCockpitMode.TABLETOP
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
    }

    @Test
    fun worldChatBarPreservesTagsAndTouchTargetsUnderStargateAndDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var pack by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                WorldChatBar(
                    host = host,
                    focusRequester = FocusRequester(),
                    onOpenFullChat = {},
                )
            }
        }

        for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun placesDrawerPreservesTagsAndTouchTargetsUnderStargateAndDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        host.openPlacesDrawer(PlacesTab.FAVORITES)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                Box(Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }

        for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("tool_panel_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("places_tab_strip").assertIsDisplayed()
        }
    }
}
