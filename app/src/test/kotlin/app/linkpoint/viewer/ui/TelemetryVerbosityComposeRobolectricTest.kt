package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Behavioral Robolectric Compose UI tests verifying the persisted [TelemetryVerbosity]
 * preference across [GraphicsSettingsPanel], [ViewerHost] backup/reload sync,
 * [WorldStatsAndPerformanceOverlay], and [WorldLagMeterOverlay].
 */
@RunWith(RobolectricTestRunner::class)
class TelemetryVerbosityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createTestHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rawPrefs = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "${prefsName}_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        return ViewerHost(app, prefs)
    }

    private fun sampleWorldStats(): WorldStats = WorldStats(
        fps = 58,
        targetFps = 60,
        frameTimeMs = 17.2f,
        vramUsedMb = 412,
        drawCalls = 1240,
        triangleCount = 185_000,
        drawn = 310,
        objectsInRegion = 520,
        avatars = 6,
        particles = 12,
        meshesPending = 2,
        texturesPending = 4,
        sunShadowsActive = true,
        engineLabel = "Filament",
    )

    private fun sampleSimTelemetry(nowMs: Long): SimTelemetry = SimTelemetry(
        simFps = 34.2f,
        timeDilation = 0.84f,
        physicsFps = 44.8f,
        pingRttMs = 68L,
        packetLossRatio = 0.002f,
        activeAgents = 18,
        activeScripts = 940,
        updatedAtMs = nowMs - 1_000L,
        frameTimeMs = 22.6f,
        netTimeMs = 1.4f,
        physicsTimeMs = 2.1f,
        scriptsTimeMs = 16.4f,
        agentTimeMs = 1.8f,
        imageTimeMs = 0.9f,
    )

    @Test
    fun graphicsSettingsDisplaysTelemetryVerbositySelectorDefaultsSimpleAndPersistsAcrossReload() {
        val host = createTestHost("telemetry_verbosity_settings_test")
        host.setDrawDistanceMeters(96f)
        assertEquals(TelemetryVerbosity.SIMPLE, host.telemetryVerbosity.value)
        assertEquals(TelemetryVerbosity.SIMPLE, host.prefs.telemetryVerbosity)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    GraphicsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.ALL,
                    )
                }
            }
        }

        val simpleOption = composeRule.onNodeWithTag("settings_telemetry_verbosity_simple")
        val advancedOption = composeRule.onNodeWithTag("settings_telemetry_verbosity_advanced")
        val previewLine = composeRule.onNodeWithTag("settings_telemetry_verbosity_preview_line")
        val distanceTile = composeRule.onNodeWithTag("settings_telemetry_preview_tile_distance")
        val qualityTile = composeRule.onNodeWithTag("settings_telemetry_preview_tile_quality")
        val fpsTile = composeRule.onNodeWithTag("settings_telemetry_preview_tile_fps")

        val _ = simpleOption
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
        val _ = advancedOption
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
        val _ = previewLine
            .performScrollTo()
            .assertTextContains("View distance 96 m", substring = true)
            .assertTextContains("Smooth", substring = true)
        val _ = distanceTile.performScrollTo().assertTextContains("VIEW DISTANCE", substring = true)
        val _ = qualityTile.performScrollTo().assertTextContains("GRAPHICS", substring = true)
        val _ = fpsTile.performScrollTo().assertTextContains("FRAME RATE", substring = true)

        // Switch to Advanced (Technical)
        val _ = advancedOption.performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(TelemetryVerbosity.ADVANCED, host.telemetryVerbosity.value)
        assertEquals(TelemetryVerbosity.ADVANCED, host.prefs.telemetryVerbosity)
        val _ = advancedOption.assertIsSelected()
        val _ = simpleOption.assertIsNotSelected()
        val _ = previewLine
            .performScrollTo()
            .assertTextContains("DD 96m", substring = true)
            .assertTextContains("VRAM", substring = true)
        val _ = distanceTile.performScrollTo().assertTextContains("DRAW", substring = true)
        val _ = qualityTile.performScrollTo().assertTextContains("QUALITY", substring = true)
        val _ = fpsTile.performScrollTo().assertTextContains("FPS", substring = true)

        // Verify settings backup export, reset, and restore reload ViewerHost.telemetryVerbosity
        val backupJson = host.exportSettingsBackupJson(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
        val parsedBackup = SettingsBackupCodec.decode(backupJson) as SettingsBackupParseResult.Success
        val _ = host.resetSettingsCategories(setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS))
        composeRule.waitForIdle()
        assertEquals(TelemetryVerbosity.SIMPLE, host.telemetryVerbosity.value)
        assertEquals(TelemetryVerbosity.SIMPLE, host.prefs.telemetryVerbosity)

        val _ = host.importSettingsBackup(
            document = parsedBackup.document,
            selectedCategories = setOf(SettingsCategory.GRAPHICS_PHOTOTOOLS),
        )
        composeRule.waitForIdle()
        assertEquals(TelemetryVerbosity.ADVANCED, host.telemetryVerbosity.value)
        assertEquals(TelemetryVerbosity.ADVANCED, host.prefs.telemetryVerbosity)
    }

    @Test
    fun worldStatsAndLagMeterSwitchReactivelyBetweenSimpleAndAdvancedCopy() {
        val nowMs = 50_000L
        val statsFlow = MutableStateFlow(sampleWorldStats())
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleSimTelemetry(nowMs))
        var verbosity by mutableStateOf(TelemetryVerbosity.SIMPLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        showLagMeter = false,
                        telemetryVerbosity = verbosity,
                    )
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleSimTelemetry(nowMs),
                        regionName = "Heliotrope",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        initialExpanded = false,
                        nowMsOverride = nowMs,
                        telemetryVerbosity = verbosity,
                    )
                }
            }
        }

        // SIMPLE mode: plain-language stats and lag meter chips
        val statsNode = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
        val _ = statsNode.assertTextContains("Smooth (58 fps)", substring = true)
        val _ = statsNode.assertTextContains("6 people nearby", substring = true)
        val _ = statsNode.assertTextContains("Loading scene details", substring = true)

        val clientChip = composeRule.onNodeWithTag("world_lag_meter_client_indicator").assertIsDisplayed()
        val networkChip = composeRule.onNodeWithTag("world_lag_meter_network_indicator").assertIsDisplayed()
        val serverChip = composeRule.onNodeWithTag("world_lag_meter_server_indicator").assertIsDisplayed()
        val _ = clientChip.assertTextContains("Frame rate Smooth", substring = true)
        val _ = networkChip.assertTextContains("Connection Smooth", substring = true)
        val _ = serverChip.assertTextContains("Region Moderate", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill")
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)

        // ADVANCED mode: raw counters and technical abbreviations restored immediately
        composeRule.runOnUiThread {
            verbosity = TelemetryVerbosity.ADVANCED
        }
        composeRule.waitForIdle()

        val _ = statsNode.assertTextContains("Filament", substring = true)
        val _ = statsNode.assertTextContains("310/520 objs", substring = true)
        val _ = statsNode.assertTextContains("412MB", substring = true)
        val _ = clientChip.assertTextContains("Client 58 FPS", substring = true)
        val _ = networkChip.assertTextContains("Network 68 ms", substring = true)
        val _ = serverChip.assertTextContains("Server 34.2 FPS", substring = true)
    }

    @Test
    fun performanceMonitorOverlaySwitchesBetweenSimpleAndAdvancedAndRendersSingleQualifiedGpuRow() {
        val nowMs = 50_000L
        val statsFlow = MutableStateFlow(
            sampleWorldStats().copy(
                p50FrameMs = 16.4f,
                p95FrameMs = 20.1f,
                p99FrameMs = 24.8f,
                cpuFrameMs = 5.4f,
                gpuFrameMs = 9.9f,
                gpuDurationMeanMs = 7.4f,
                gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
                frameSampleCount = 60,
                jankFrames = 2,
                jankPercent = 3.3f,
                simFps = 44.5f,
                timeDilation = 0.99f,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleSimTelemetry(nowMs))
        val arcSummary = app.linkpoint.core.diagnostics.AvatarComplexitySummary(
            nearbyAvatarCount = 3,
            totalNearbyArc = 260_000L,
            selfArc = 48_000,
            jellyDollCount = 1,
            overLimitCount = 1,
            maxComplexityLimit = 100_000,
            topHeaviestAvatars = listOf(
                app.linkpoint.core.diagnostics.AvatarComplexityEntry(
                    avatarId = java.util.UUID.fromString("00000000-0000-0000-0000-000000000077"),
                    score = 142_000,
                    attachmentCount = 11,
                    triangleEstimate = 64_500,
                    isJellyDoll = true,
                    isOverLimit = true,
                ),
            ),
        )
        var verbosity by mutableStateOf(TelemetryVerbosity.SIMPLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = true,
                    showRenderStats = false,
                    latestWorldStatsFlow = statsFlow,
                    preloadTelemetryFlow = preloadFlow,
                    vramBudgetMb = 512,
                    developerMode = false,
                    onDisablePerfMonitor = {},
                    simTelemetryFlow = simTelemetryFlow,
                    avatarComplexityProvider = { arcSummary },
                    telemetryVerbosity = verbosity,
                )
            }
        }

        // SIMPLE mode: high-level pacing, single qualified GPU row, sim/net health, and ARC summary only.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_pacing_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("5.4 ms", substring = true)
            .assertTextContains("7.4 ms (wall)", substring = true)
        val simNetNode = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
            .assertTextContains("44.5", substring = true)
        val simNetText = simNetNode.fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        org.junit.Assert.assertFalse(
            "Sim/Net row must not duplicate GPU timing: $simNetText",
            simNetText.contains("GPU:"),
        )
        val _ = composeRule.onNodeWithTag("world_perf_overlay_arc_row").assertIsDisplayed()

        // Advanced rows and sections are hidden in SIMPLE mode.
        composeRule.onNodeWithTag("world_perf_overlay_phases_row").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_draw_load_row").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_thermal_row").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_memory_row").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_network_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_arc_top_row").assertDoesNotExist()

        // Toggle to ADVANCED mode: phases, draw load, thermal, expandable sections, and detailed top ARC appear.
        composeRule.runOnUiThread {
            verbosity = TelemetryVerbosity.ADVANCED
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_phases_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_draw_load_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_arc_top_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("142,000(J)", substring = true)
            .assertTextContains("11att/64.5k", substring = true)
    }

    @Test
    fun expandedLagMeterSwitchesBetweenSimpleSummariesAndAdvancedTechnicalBreakdown() {
        val nowMs = 50_000L
        val stats = sampleWorldStats().copy(
            frameSampleCount = 60,
            p50FrameMs = 16.5f,
            p95FrameMs = 19.8f,
        )
        var verbosity by mutableStateOf(TelemetryVerbosity.SIMPLE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldLagMeterOverlay(
                    worldStats = stats,
                    simTelemetry = sampleSimTelemetry(nowMs),
                    regionName = "Heliotrope",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                    telemetryVerbosity = verbosity,
                )
            }
        }
        composeRule.waitForIdle()

        // Expand Client section so its body is also verified in both modes.
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header").performClick()
        composeRule.waitForIdle()

        // SIMPLE mode: plain-language health summaries and cause guidance; technical breakdowns hidden.
        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertIsDisplayed()
            .assertTextContains("Heliotrope", substring = true)
        val _ = composeRule.onNodeWithText("Smooth (58 fps)", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Connection: Smooth", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Region health: Moderate", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Main slowdown: Scripts", substring = true).assertExists()

        assertEquals(0, composeRule.onAllNodesWithText("Draw Calls", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("kTris", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("p50", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Dilation", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Physics", substring = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("world_lag_meter_sub_scripts").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_sub_physics").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_sub_agent").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_sub_net").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_sub_image").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_sub_frame").assertDoesNotExist()

        // ADVANCED mode: full technical breakdown including draw calls, kTris, pacing, dilation, physics FPS, and 6 subsystem tiles.
        composeRule.runOnUiThread {
            verbosity = TelemetryVerbosity.ADVANCED
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Draw Calls", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("kTris", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("p50", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Dilation", substring = true).assertExists()
        val _ = composeRule.onNodeWithText("Physics 44.8 FPS", substring = true).assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_scripts").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_physics").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_agent").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_net").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_image").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_frame").assertExists()
    }
}
