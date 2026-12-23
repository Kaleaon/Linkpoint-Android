package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.resolveCyberpunkFpsRatio
import app.linkpoint.viewer.ui.components.resolveCyberpunkTelemetrySegments
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose UI and WCAG 2.2 AA contrast guardrail tests for Cyberpunk
 * tactical framing across [WorldTouchCockpit], [WorldPerformanceMonitorOverlay], and
 * [MoreHubProfileCard] across light and dark palettes.
 */
@RunWith(RobolectricTestRunner::class)
class CyberpunkTacticalFramingComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val cyberpunkTestPalettes by lazy {
        listOf(
            Palettes.byKey("vaporwave"),
            Palettes.byKey("paper"),
        )
    }

    @Test
    fun cyberpunkTacticalColorsMeetWcagAaAcrossAllLightAndDarkPalettes() {
        assertTrue(
            "Expected both light and dark palettes",
            Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light },
        )
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp)

            val containers = listOf(
                cs.background,
                cs.surface,
                cs.surfaceContainerLow,
                cs.surfaceContainer,
                cs.surfaceContainerHigh,
                look.panelSurface,
                look.viewportOverlaySurface,
            )
            for (bg in containers) {
                val opaqueBg = bg.copy(alpha = 1f)
                val tactical = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
                )
                assertTrue(
                    "Border contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.border, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Tick contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.tick, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active telemetry contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.telemetryActive, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Idle telemetry contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.telemetryIdle, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Divider contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.divider, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Label contrast < 4.5:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.labelColor, opaqueBg) >= ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun cyberpunkTelemetryRatioAndSegmentHelpersHandleEdgeCases() {
        assertEquals(0f, resolveCyberpunkFpsRatio(fps = 0, targetFps = 60), 0.0001f)
        assertEquals(0f, resolveCyberpunkFpsRatio(fps = -5, targetFps = 60), 0.0001f)
        assertEquals(0.5f, resolveCyberpunkFpsRatio(fps = 30, targetFps = 60), 0.0001f)
        assertEquals(1f, resolveCyberpunkFpsRatio(fps = 90, targetFps = 60), 0.0001f)
        assertEquals(1f, resolveCyberpunkFpsRatio(fps = 12, targetFps = 0), 0.0001f)

        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = 0f, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = -0.25f, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = Float.NaN, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = Float.POSITIVE_INFINITY, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = 0.5f, segmentCount = 0))
        assertEquals(4, resolveCyberpunkTelemetrySegments(fraction = 0.5f, segmentCount = 8))
        assertEquals(8, resolveCyberpunkTelemetrySegments(fraction = 1.5f, segmentCount = 8))
    }

    @Test
    fun worldPerformanceOverlayRendersCyberpunkTelemetryRuleAndPreservesCloseTarget() {
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 45, targetFps = 60, frameTimeMs = 22.2f),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closeClicks++ },
                )
            }
        }

        var expectedClicks = 0
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val overlayBounds = composeRule.onNodeWithTag("world_performance_monitor_overlay")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Overlay width ${overlayBounds.width} must be >= $HUD_PERF_OVERLAY_MIN_WIDTH",
                    overlayBounds.width >= HUD_PERF_OVERLAY_MIN_WIDTH,
                )
                assertTrue(
                    "Overlay width ${overlayBounds.width} must be <= $HUD_PERF_OVERLAY_MAX_WIDTH",
                    overlayBounds.width <= HUD_PERF_OVERLAY_MAX_WIDTH,
                )
                if (targetPack == LayoutPacks.CYBERPUNK) {
                    val _ = composeRule.onNodeWithTag("world_perf_overlay_cyberpunk_telemetry_rule").assertIsDisplayed()
                    composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
                    composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_gauge").assertDoesNotExist()
                } else {
                    composeRule.onNodeWithTag("world_perf_overlay_cyberpunk_telemetry_rule").assertDoesNotExist()
                }
                val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.waitForIdle()
                expectedClicks++
                assertEquals(
                    "Disable callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedClicks,
                    closeClicks,
                )
            }
        }
    }

    @Test
    fun worldTouchCockpitRendersCyberpunkHeaderTelemetryAndPreservesExitTarget() {
        val cameraRig = CameraRig()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var exitClicks = 0
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Night City Deck Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = { exitClicks++ },
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }

        var expectedClicks = 0
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_display_info").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_content").assertIsDisplayed()
                if (targetPack == LayoutPacks.CYBERPUNK) {
                    val _ = composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertIsDisplayed()
                    composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
                    composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
                } else {
                    composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertDoesNotExist()
                }
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.waitForIdle()
                expectedClicks++
                assertEquals(
                    "Exit callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedClicks,
                    exitClicks,
                )
            }
        }
    }

    @Test
    fun moreHubProfileCardRendersCyberpunkFramingAndPreservesTouchTargets() {
        val cyberpunkPack = LayoutPacks.CYBERPUNK
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = cyberpunkPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, cyberpunkPack)
            val lp = buildLinkpointExtraColors(targetPalette, cyberpunkPack)
            val look = LookResolver.resolve(cyberpunkPack, cs, lp)
            val config = resolveMoreHubChromeConfig(
                layout = cyberpunkPack,
                look = look,
                glassEnabled = false,
            )
            assertNotNull(
                "CYBERPUNK MoreHub must preserve profileAndTileBorder for ${targetPalette.key}",
                config.profileAndTileBorder,
            )

            composeRule.runOnIdle {
                palette = targetPalette
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_item_my_profile")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_item_settings"))
            val _ = composeRule.onNodeWithTag("more_item_settings")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(64.dp)
            val _ = composeRule.onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_item_my_profile"))
        }
    }
}
