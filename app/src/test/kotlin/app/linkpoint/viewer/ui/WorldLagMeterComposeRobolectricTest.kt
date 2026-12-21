package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests for [WorldLagMeterOverlay] on compact 360dp phone
 * viewports, verifying collapsed pill, expandable Statistics HUD, Slot 1 width budget
 * (`computeTopStartAvailableWidth`), C.17 stale telemetry handling, and >= 48dp touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp", application = TestLinkpointApp::class)
class WorldLagMeterComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleWorldStats(): WorldStats = WorldStats(
        fps = 58,
        targetFps = 60,
        frameTimeMs = 17.2f,
        vramUsedMb = 412,
        drawCalls = 1240,
        triangleCount = 185_000,
        drawn = 310,
        objectsInRegion = 520,
        avatars = 24,
        frameSampleCount = 60,
        p50FrameMs = 16.5f,
        p95FrameMs = 19.8f,
    )

    private fun sampleServerLagTelemetry(nowMs: Long): SimTelemetry = SimTelemetry(
        simFps = 34.2f,
        timeDilation = 0.84f,
        physicsFps = 44.8f,
        pingRttMs = 68L,
        packetLossRatio = 0.002f,
        activeAgents = 24,
        activeScripts = 1842,
        updatedAtMs = nowMs - 1_000L,
        frameTimeMs = 22.6f,
        netTimeMs = 1.4f,
        physicsTimeMs = 2.1f,
        scriptsTimeMs = 16.4f,
        agentTimeMs = 1.8f,
        imageTimeMs = 0.9f,
    )

    @Test
    fun collapsedPillAndExpandedStatsHudStayWithinTopStartBudgetOn360dpPhone() {
        val nowMs = 50_000L
        val topStartEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = 56.dp)
        val slot1MaxWidth = computeTopStartAvailableWidth(
            viewportWidthDp = 360.dp,
            topStartEndPadding = topStartEndPadding,
        )
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleServerLagTelemetry(nowMs),
                        regionName = "Bay City - Rollers",
                        vramBudgetMb = 512,
                        onDisableOverlay = { closeClicks++ },
                        maxWidth = slot1MaxWidth,
                        initialExpanded = false,
                        nowMsOverride = nowMs,
                    )
                }
            }
        }

        val overlayNode = composeRule.onNodeWithTag("world_lag_meter_overlay").assertIsDisplayed()
        val collapsedWidth = overlayNode.getUnclippedBoundsInRoot().width
        assertTrue(
            "Collapsed pill width ($collapsedWidth) must not exceed Slot 1 budget ($slot1MaxWidth)",
            collapsedWidth <= slot1MaxWidth + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Verify Client/Network/Server severity states
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.NORMAL.name))
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.NORMAL.name))
        val _ = composeRule.onNodeWithTag("world_lag_meter_server_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.WARNING.name))

        composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertDoesNotExist()

        // Tap pill to expand Statistics HUD
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertIsDisplayed()
        val expandedWidth = composeRule.onNodeWithTag("world_lag_meter_overlay").getUnclippedBoundsInRoot().width
        assertTrue(
            "Expanded Statistics HUD width ($expandedWidth) must not exceed Slot 1 budget ($slot1MaxWidth)",
            expandedWidth <= slot1MaxWidth + 0.5.dp,
        )

        // Verify all 4 sections and per-subsystem server time tiles
        val _ = composeRule.onNodeWithTag("world_lag_meter_causes_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertTextContains("Bay City - Rollers", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_header").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_scripts").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_physics").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_agent").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_net").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_image").assertExists()
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_frame").assertExists()

        // Tap again to collapse
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertDoesNotExist()

        // Close button triggers callback
        val _ = composeRule.onNodeWithTag("world_lag_meter_close_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }

    @Test
    fun staleTelemetryRendersUnknownSeverityAndStaleLabelNeverNormal() {
        val nowMs = 60_000L
        val staleTelemetry = sampleServerLagTelemetry(nowMs = 10_000L).copy(
            simFps = 45.0f,
            timeDilation = 1.0f,
            scriptsTimeMs = 1.0f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldLagMeterOverlay(
                    worldStats = sampleWorldStats(),
                    simTelemetry = staleTelemetry,
                    regionName = "Sandbox",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.UNKNOWN.name))
        val _ = composeRule.onNodeWithTag("world_lag_meter_server_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.UNKNOWN.name))
        val _ = composeRule.onNodeWithTag("world_lag_meter_freshness_label")
            .assertTextContains("Stale", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertTextContains("stale", substring = true, ignoreCase = true)
    }

    @Test
    fun circuitPingAndLossFallbackEvaluatesNetworkSeverityWhenSimPingIsAbsent() {
        val nowMs = 60_000L
        val liveNoPingTelemetry = sampleServerLagTelemetry(nowMs = nowMs).copy(
            pingRttMs = null,
            packetLossRatio = 0f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldLagMeterOverlay(
                    worldStats = sampleWorldStats(),
                    simTelemetry = liveNoPingTelemetry,
                    regionName = "Sandbox",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = false,
                    nowMsOverride = nowMs,
                    circuitPingRttMs = 450L,
                    circuitPacketLossRatio = 0.08f,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, LagSeverity.CRITICAL.name))
    }

    @Test
    fun showLagMeterPreferenceDefaultsFalseAndPersists() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)
        assertFalse("Lag Meter should default to off", prefs.showLagMeter)
        prefs.showLagMeter = true
        assertTrue("Lag Meter preference should persist when enabled", prefs.showLagMeter)
        prefs.showLagMeter = false
        assertFalse("Lag Meter preference should persist when disabled", prefs.showLagMeter)
    }

    @Test
    fun worldStatsAndPerformanceOverlayScopesSimTelemetrySubscriptionToLagMeterVisibility() {
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(SimTelemetry())
        var showLagMeter by mutableStateOf(false)
        var rootRecompositions = 0

        composeRule.setContent {
            rootRecompositions++
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldStatsAndPerformanceOverlay(
                    perfMonitorEnabled = false,
                    showRenderStats = false,
                    latestWorldStatsFlow = latestWorldStatsFlow,
                    preloadTelemetryFlow = preloadTelemetryFlow,
                    vramBudgetMb = 512,
                    developerMode = false,
                    onDisablePerfMonitor = {},
                    showLagMeter = showLagMeter,
                    simTelemetryFlow = simTelemetryFlow,
                    regionName = "Sandbox",
                    onDisableLagMeter = { showLagMeter = false },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals("Initial composition must run root once", 1, rootRecompositions)
        assertEquals(
            "Hidden lag meter must not subscribe to simTelemetryFlow",
            0,
            simTelemetryFlow.subscriptionCount.value,
        )

        repeat(3) { idx ->
            simTelemetryFlow.value =
                sampleServerLagTelemetry(nowMs = System.currentTimeMillis()).copy(
                    simFps = 45.0f - idx,
                    updatedAtMs = System.currentTimeMillis() + idx,
                )
            composeRule.waitForIdle()
        }

        assertEquals(
            "1 Hz simTelemetry emissions must not recompose root while lag meter is hidden",
            1,
            rootRecompositions,
        )
        assertEquals(0, simTelemetryFlow.subscriptionCount.value)

        showLagMeter = true
        composeRule.waitForIdle()
        val rootCountAfterShow = rootRecompositions
        assertEquals(
            "Visible lag meter must subscribe to simTelemetryFlow",
            1,
            simTelemetryFlow.subscriptionCount.value,
        )
        val _ = composeRule.onNodeWithTag("world_lag_meter_overlay").assertIsDisplayed()

        simTelemetryFlow.value =
            sampleServerLagTelemetry(nowMs = System.currentTimeMillis()).copy(
                simFps = 39.5f,
                updatedAtMs = System.currentTimeMillis() + 1_000L,
            )
        composeRule.waitForIdle()

        assertEquals(
            "simTelemetry emissions while lag meter is visible must not recompose root",
            rootCountAfterShow,
            rootRecompositions,
        )

        showLagMeter = false
        composeRule.waitForIdle()
        assertEquals(
            "Hiding lag meter must unsubscribe from simTelemetryFlow",
            0,
            simTelemetryFlow.subscriptionCount.value,
        )
    }
}
