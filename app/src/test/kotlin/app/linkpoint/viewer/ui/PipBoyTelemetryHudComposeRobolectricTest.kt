package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.PipBoySegmentedPhosphorGauge
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.pipBoyTelemetryColors
import app.linkpoint.viewer.ui.components.resolvePipBoyFpsGaugeSegments
import app.linkpoint.viewer.ui.components.resolvePipBoyTelemetrySegments
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose UI tests for shared Pip-Boy telemetry primitives
 * ([PipBoySegmentedPhosphorGauge], [ThemedTelemetryCard],
 * [withTelemetryTabularMono]) and all four telemetry HUDs ([AvatarHealthSheet],
 * [WorldPerformanceMonitorOverlay], [WorldLagMeterOverlay], and [WorldStatsAndPerformanceOverlay]).
 */
@RunWith(RobolectricTestRunner::class)
class PipBoyTelemetryHudComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val pipBoyPaletteKeys = listOf(
        "pipboy_green",
        "pipboy_amber",
        "pipboy_blue",
        "pipboy_white",
        "pipboy_manual",
    )

    private fun sampleWorldStats(): WorldStats = WorldStats(
        fps = 60,
        targetFps = 60,
        frameTimeMs = 16.6f,
        vramUsedMb = 384,
        drawCalls = 980,
        triangleCount = 142_000,
        drawn = 240,
        objectsInRegion = 420,
        avatars = 12,
        frameSampleCount = 60,
        p50FrameMs = 16.2f,
        p95FrameMs = 18.4f,
        p99FrameMs = 20.1f,
    )

    private fun sampleLiveHealthySimTelemetry(nowMs: Long): SimTelemetry = SimTelemetry(
        simFps = 45.0f,
        timeDilation = 1.0f,
        physicsFps = 45.0f,
        pingRttMs = 42L,
        packetLossRatio = 0.0f,
        activeAgents = 12,
        activeScripts = 420,
        updatedAtMs = nowMs - 500L,
        frameTimeMs = 22.1f,
        netTimeMs = 0.8f,
        physicsTimeMs = 1.2f,
        scriptsTimeMs = 4.5f,
        agentTimeMs = 0.9f,
        imageTimeMs = 0.6f,
    )

    @Test
    fun pipBoyTelemetryColorsMeetWcagAaNonTextContrastAcrossAllFivePalettes() {
        val pipBoyPalettes = pipBoyPaletteKeys.map { key ->
            Palettes.ALL.first { it.key == key }
        }
        assertEquals(5, pipBoyPalettes.size)

        var activePaletteIndex by mutableIntStateOf(0)
        val checkedPalettes = mutableSetOf<String>()

        composeRule.setContent {
            val palette = pipBoyPalettes[activePaletteIndex]
            LinkpointTheme(palette = palette, layout = LayoutPacks.PIP_BOY) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                val look = LocalLinkpointLook.current
                val surfaces = listOf(
                    look.viewportOverlaySurface.copy(alpha = 1f),
                    cs.surfaceContainerLow.copy(alpha = 1f),
                    cs.surfaceContainer.copy(alpha = 1f),
                )
                val accents = listOf(cs.primary, lp.ok, lp.warn, cs.error, cs.onSurfaceVariant)
                for (bg in surfaces) {
                    for (accent in accents) {
                        val colors = pipBoyTelemetryColors(
                            colorScheme = cs,
                            accentColor = accent,
                            surfaceBackground = bg,
                            highContrast = false,
                        )
                        val borderRatio = ColorContrast.contrastRatio(colors.border, bg)
                        val filledRatio = ColorContrast.contrastRatio(colors.segmentFilled, bg)
                        val emptyOverBg = ColorContrast.compositeOver(colors.segmentEmpty, bg)
                        val emptyRatio = ColorContrast.contrastRatio(emptyOverBg, bg)
                        assertTrue(
                            "Palette ${palette.key} border contrast $borderRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                            borderRatio >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "Palette ${palette.key} filled segment contrast $filledRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                            filledRatio >= ColorContrast.WCAG_AA_CHROME,
                        )
                        assertTrue(
                            "Palette ${palette.key} empty segment contrast $emptyRatio must be >= ${ColorContrast.WCAG_AA_CHROME}",
                            emptyRatio >= ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }
                checkedPalettes += palette.key
            }
        }

        for (index in pipBoyPalettes.indices) {
            composeRule.runOnUiThread { activePaletteIndex = index }
            composeRule.waitForIdle()
        }
        assertEquals(pipBoyPaletteKeys.toSet(), checkedPalettes)
    }

    @Test
    fun pipBoySegmentHelpersAndSharedPrimitivesRenderExpectedSegmentsAndTabularStyle() {
        assertEquals(0, resolvePipBoyTelemetrySegments(0f))
        assertEquals(0, resolvePipBoyTelemetrySegments(Float.NaN))
        assertEquals(4, resolvePipBoyTelemetrySegments(0.5f, segmentCount = 8))
        assertEquals(8, resolvePipBoyTelemetrySegments(1.2f, segmentCount = 8))

        assertEquals(0, resolvePipBoyFpsGaugeSegments(fps = 0, targetFps = 60))
        assertEquals(8, resolvePipBoyFpsGaugeSegments(fps = 60, targetFps = 60))
        assertEquals(4, resolvePipBoyFpsGaugeSegments(fps = 30, targetFps = 60))
        assertEquals(1, resolvePipBoyFpsGaugeSegments(fps = 1, targetFps = 60))

        assertEquals(8, resolvePipBoyLagGaugeSegments(LagSeverity.NORMAL, isLive = true))
        assertEquals(4, resolvePipBoyLagGaugeSegments(LagSeverity.WARNING, isLive = true))
        assertEquals(2, resolvePipBoyLagGaugeSegments(LagSeverity.CRITICAL, isLive = true))
        assertEquals(0, resolvePipBoyLagGaugeSegments(LagSeverity.UNKNOWN, isLive = true))
        assertEquals(0, resolvePipBoyLagGaugeSegments(LagSeverity.NORMAL, isLive = false))

        var capturedStyle: TextStyle? = null
        var capturedMonoFont: FontFamily? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "pipboy_green" },
                layout = LayoutPacks.PIP_BOY,
            ) {
                capturedMonoFont = LocalLinkpointLook.current.monoFontFamily
                capturedStyle = MaterialTheme.typography.labelSmall.withTelemetryTabularMono()
                ThemedTelemetryCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("test_telemetry_card"),
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        PipBoySegmentedPhosphorGauge(
                            filledSegments = 5,
                            segmentCount = 8,
                            segmentTestTagPrefix = "test_pipboy_seg",
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .testTag("test_pipboy_gauge"),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_telemetry_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_pipboy_gauge").assertIsDisplayed()
        for (i in 0 until 5) {
            val _ = composeRule.onNodeWithTag("test_pipboy_seg_filled_$i").assertExists()
        }
        for (i in 5 until 8) {
            val _ = composeRule.onNodeWithTag("test_pipboy_seg_empty_$i").assertExists()
        }
        assertEquals("tnum", capturedStyle?.fontFeatureSettings)
        assertEquals(capturedMonoFont, capturedStyle?.fontFamily)
    }

    @Test
    fun worldPerformanceOverlayRendersPipBoyGaugeAndPreservesStargateAndDefault() {
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "pipboy_green" },
                layout = layout,
            ) {
                WorldPerformanceMonitorOverlay(
                    stats = sampleWorldStats(),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closeClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_performance_monitor_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_gauge").assertIsDisplayed()
        for (i in 0 until 8) {
            val _ = composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_segment_filled_$i").assertExists()
        }
        composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, closeClicks)

        // Switch to Stargate: chevron accent appears and Pip-Boy gauge disappears
        composeRule.runOnUiThread { layout = LayoutPacks.STARGATE }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertIsDisplayed()
        composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_gauge").assertDoesNotExist()

        // Switch to Default: neither Pip-Boy gauge nor Stargate accent appears
        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_gauge").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_performance_monitor_overlay").assertIsDisplayed()
    }

    @Test
    fun worldLagMeterOverlayRendersPipBoyHealthGaugeAndRespectsC17FreshnessRule() {
        val nowMs = 60_000L
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        var simTelemetry by mutableStateOf(sampleLiveHealthySimTelemetry(nowMs))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "pipboy_amber" },
                layout = layout,
            ) {
                WorldLagMeterOverlay(
                    worldStats = sampleWorldStats(),
                    simTelemetry = simTelemetry,
                    regionName = "Vault 101",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                )
            }
        }

        // LIVE healthy telemetry: 8 filled segments + all inner telemetry cards visible + >= 48dp targets
        val _ = composeRule.onNodeWithTag("world_lag_meter_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertIsDisplayed()
        for (i in 0 until 8) {
            val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_segment_filled_$i").assertExists()
        }
        val _ = composeRule.onNodeWithTag("world_lag_meter_causes_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Stale telemetry (C.17 rule): 0 filled segments so stale samples stay neutral instead of phosphor green
        composeRule.runOnUiThread {
            simTelemetry = sampleLiveHealthySimTelemetry(nowMs).copy(
                updatedAtMs = nowMs - 45_000L,
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertIsDisplayed()
        composeRule.onNodeWithTag("world_lag_meter_pipboy_health_segment_filled_0").assertDoesNotExist()
        for (i in 0 until 8) {
            val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_segment_empty_$i").assertExists()
        }

        // Default layout pack: no Pip-Boy gauge
        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_lag_meter_overlay").assertIsDisplayed()
    }

    @Test
    fun worldStatsCompactOverlayRendersInPipBoyAndDefaultModes() {
        var layout by mutableStateOf(LayoutPacks.PIP_BOY)
        val statsFlow = MutableStateFlow(sampleWorldStats())
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "pipboy_green" },
                layout = layout,
            ) {
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = false,
                    showRenderStats = true,
                    latestWorldStatsFlow = statsFlow,
                    preloadTelemetryFlow = preloadFlow,
                    vramBudgetMb = 512,
                    developerMode = false,
                    onDisablePerfMonitor = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
    }

    @Test
    fun avatarHealthSheetRendersTelemetryCardsAndPreserves52dpActionRowsInPipBoyMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "pipboy_manual" },
                layout = LayoutPacks.PIP_BOY,
            ) {
                AvatarHealthSheet(
                    host = app.host,
                    onResetSkeleton = {},
                    onClose = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("avatar_health_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_diagnostic_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_active_anims_count").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_animating_objects_count").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_captured_controls_count").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_health_stop_anims")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(52.dp)
        val _ = composeRule.onNodeWithTag("avatar_health_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        val scriptsSection = composeRule.onNodeWithTag("avatar_health_scripts_section")
        val _ = scriptsSection.performScrollTo()
        val _ = scriptsSection.assertExists()
    }
}
