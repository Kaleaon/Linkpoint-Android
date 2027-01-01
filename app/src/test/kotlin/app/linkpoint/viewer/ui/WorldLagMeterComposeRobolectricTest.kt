package app.linkpoint.viewer.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.core.tools.HopStopStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests for [WorldLagMeterOverlay] on compact 360dp phone
 * viewports, verifying collapsed pill, expandable Statistics HUD, Slot 1 width budget
 * (`computeTopStartAvailableWidth`), C.17 stale telemetry handling, and >= 48dp touch targets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp")
class WorldLagMeterComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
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

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalLabel = context.getString(R.string.world_lag_meter_severity_normal)
        val warningLabel = context.getString(R.string.world_lag_meter_severity_warning)
        val expandedLabel = context.getString(R.string.a11y_state_expanded)
        val collapsedLabel = context.getString(R.string.a11y_state_collapsed)
        val bottleneckBadge = context.getString(R.string.world_lag_meter_bottleneck_badge)
        val bottleneckState = context.getString(R.string.world_lag_meter_bottleneck_state)

        val pillNode = composeRule.onNodeWithTag("world_lag_meter_pill")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        val expandButtonNode = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        val closeButtonNode = composeRule.onNodeWithTag("world_lag_meter_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Verify expand and close icon buttons are siblings of the clickable pill, not nested inside it
        val pillSemanticsId = pillNode.fetchSemanticsNode().id
        assertFalse(
            "Expand button must not be nested inside clickable pill",
            hasAncestorWithId(expandButtonNode.fetchSemanticsNode(), pillSemanticsId),
        )
        assertFalse(
            "Close button must not be nested inside clickable pill",
            hasAncestorWithId(closeButtonNode.fetchSemanticsNode(), pillSemanticsId),
        )

        // Verify localized Client/Network/Server severity states
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, normalLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, normalLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_server_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, warningLabel))

        composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertDoesNotExist()

        // Tap pill to expand Statistics HUD
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_pill")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertIsDisplayed()
        val expandedWidth = composeRule.onNodeWithTag("world_lag_meter_overlay").getUnclippedBoundsInRoot().width
        assertTrue(
            "Expanded Statistics HUD width ($expandedWidth) must not exceed Slot 1 budget ($slot1MaxWidth)",
            expandedWidth <= slot1MaxWidth + 0.5.dp,
        )

        // Verify all 4 sections, collapsible section states, and per-subsystem server time tiles
        val _ = composeRule.onNodeWithTag("world_lag_meter_causes_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertTextContains("Bay City - Rollers", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_header")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_header")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_header")
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedLabel))

        // Dominant simulator bottleneck (Scripts) exposes non-color badge text and stateDescription
        val _ = composeRule.onNodeWithTag("world_lag_meter_sub_scripts")
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, bottleneckState))
            .assertTextContains(bottleneckBadge, substring = true)
            .assertTextContains("16.4 ms", substring = true)
        val nonDominantTags = listOf(
            "world_lag_meter_sub_physics",
            "world_lag_meter_sub_agent",
            "world_lag_meter_sub_net",
            "world_lag_meter_sub_image",
            "world_lag_meter_sub_frame",
        )
        for (tag in nonDominantTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertExists()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        }

        // Tap again to collapse
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedLabel))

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
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val unknownLabel = context.getString(R.string.world_lag_meter_severity_unknown)

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, unknownLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_server_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, unknownLabel))
        val _ = composeRule.onNodeWithTag("world_lag_meter_freshness_label")
            .assertTextContains("Stale", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_cause_text")
            .assertTextContains("stale", substring = true, ignoreCase = true)

        val allSubsystemTags = listOf(
            "world_lag_meter_sub_scripts",
            "world_lag_meter_sub_physics",
            "world_lag_meter_sub_agent",
            "world_lag_meter_sub_net",
            "world_lag_meter_sub_image",
            "world_lag_meter_sub_frame",
        )
        for (tag in allSubsystemTags) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertExists()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        }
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
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                    circuitPingRttMs = 450L,
                    circuitPacketLossRatio = 0.08f,
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val criticalLabel = context.getString(R.string.world_lag_meter_severity_critical)
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, criticalLabel))
            .assertTextContains("450 ms", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_section").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("world_lag_meter_network_section")) and
                hasText("450 ms", substring = true) and
                hasText("8.0%", substring = true),
        ).assertIsDisplayed()
    }

    @Test
    fun missingSimAndCircuitNetworkMetricsRenderDashPlaceholders() {
        val nowMs = 60_000L
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldLagMeterOverlay(
                    worldStats = sampleWorldStats(),
                    simTelemetry = SimTelemetry(),
                    regionName = "Sandbox",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = nowMs,
                    circuitPingRttMs = null,
                    circuitPacketLossRatio = null,
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedSummary = context.getString(R.string.world_lag_meter_network_summary, "—", "—")
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_section").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("world_lag_meter_network_section")) and
                hasText(expectedSummary),
        ).assertIsDisplayed()
    }

    private fun hasAncestorWithId(node: SemanticsNode, targetId: Int): Boolean {
        var current = node.parent
        while (current != null) {
            if (current.id == targetId) return true
            current = current.parent
        }
        return false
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

    @Test
    fun expandedLagMeterAndPerfMonitorStayBoundedOn360dpTallViewportWithTouchTargets() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val combinedMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 64.dp,
            bottomClearanceDp = 70.dp,
        )
        assertEquals(162.dp, combinedMaxHeight)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 360.dp)) {
                    Column(
                        modifier = Modifier.testTag("perf_lag_stack"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = 288.dp,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = 1.0f,
                            maxOverlayHeight = combinedMaxHeight,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expand lag meter while performance monitor is also active.
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        val perfBounds = composeRule.onNodeWithTag("world_performance_monitor_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val lagBounds = composeRule.onNodeWithTag("world_lag_meter_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val expandedBodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val stackBounds = composeRule.onNodeWithTag("perf_lag_stack").getUnclippedBoundsInRoot()

        assertTrue(
            "Expanded lag meter body height (${expandedBodyBounds.height}) must be strictly positive on 360dp-tall viewport",
            expandedBodyBounds.height > 0.dp,
        )
        assertTrue(
            "Collapsed companion performance monitor height (${perfBounds.height}) must stay compact",
            perfBounds.height <= 72.dp,
        )
        assertTrue(
            "Expanded lag meter height (${lagBounds.height}) must stay within combined cap ($combinedMaxHeight)",
            lagBounds.height <= combinedMaxHeight,
        )
        assertTrue(
            "Combined stack height (${stackBounds.height}) must stay within $combinedMaxHeight on 360dp-tall viewport",
            stackBounds.height <= combinedMaxHeight + 2.dp,
        )

        // All interactive buttons preserve >= 48dp touch targets even when height-capped.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun stackedLagMeterAndPerfMonitorStayBoundedWithPositiveBodyAcrossCompactLandscapeViewportsAndScales() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val viewports = listOf(
            720.dp to 360.dp,
            800.dp to 360.dp,
            844.dp to 390.dp,
        )
        val scales = listOf(1.00f, 1.25f, 1.40f)
        var viewportWidth by mutableStateOf(viewports.first().first)
        var viewportHeight by mutableStateOf(viewports.first().second)
        var scale by mutableStateOf(scales.first())

        composeRule.setContent {
            val combinedMaxHeight = computePerfOverlayMaxHeightDp(
                viewportHeightDp = viewportHeight,
                topOffsetDp = 64.dp,
                bottomClearanceDp = 70.dp,
            )
            val availableWidth = computeTopStartAvailableWidth(
                viewportWidthDp = viewportWidth,
                topStartEndPadding = 64.dp,
                perfOverlayScale = scale,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    Column(
                        modifier = Modifier.testTag("perf_lag_landscape_stack"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = availableWidth,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = scale,
                            maxOverlayHeight = combinedMaxHeight,
                            telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expand lag meter once; it stays expanded across viewport/scale changes while perf monitor stays a compact header.
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        for ((widthDp, heightDp) in viewports) {
            val expectedCap = computePerfOverlayMaxHeightDp(
                viewportHeightDp = heightDp,
                topOffsetDp = 64.dp,
                bottomClearanceDp = 70.dp,
            )
            for (targetScale in scales) {
                composeRule.runOnUiThread {
                    viewportWidth = widthDp
                    viewportHeight = heightDp
                    scale = targetScale
                }
                composeRule.waitForIdle()

                val stackBounds = composeRule.onNodeWithTag("perf_lag_landscape_stack")
                    .getUnclippedBoundsInRoot()
                val expandedBodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val _ = composeRule.onNodeWithTag("world_performance_monitor_overlay")
                    .assertIsDisplayed()

                assertTrue(
                    "Stack height (${stackBounds.height}) must stay within $expectedCap on ${widthDp}x$heightDp at ${targetScale}x",
                    stackBounds.height <= expectedCap + 2.dp,
                )
                assertTrue(
                    "Expanded lag body height (${expandedBodyBounds.height}) must be > 0dp on ${widthDp}x$heightDp at ${targetScale}x",
                    expandedBodyBounds.height > 0.dp,
                )
                val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }

        // Tapping the collapsed performance monitor header switches the accordion back to perf monitor.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_pacing_row").assertIsDisplayed()
    }

    @Test
    fun stackedLagMeterAndPerfMonitorRemainScrollableUnderTight102dpClearance() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val tightMaxHeight = 102.dp
        var scale by mutableFloatStateOf(1.00f)

        composeRule.setContent {
            val availableWidth = computeTopStartAvailableWidth(
                viewportWidthDp = 720.dp,
                topStartEndPadding = 64.dp,
                perfOverlayScale = scale,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 720.dp, height = 360.dp)) {
                    Column(
                        modifier = Modifier.testTag("tight_clearance_stack"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = availableWidth,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = scale,
                            maxOverlayHeight = tightMaxHeight,
                            telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        for (targetScale in listOf(1.00f, 1.40f)) {
            composeRule.runOnUiThread { scale = targetScale }
            composeRule.waitForIdle()

            val stackBounds = composeRule.onNodeWithTag("tight_clearance_stack")
                .getUnclippedBoundsInRoot()
            val bodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Tight clearance stack height (${stackBounds.height}) must stay <= $tightMaxHeight at ${targetScale}x",
                stackBounds.height <= tightMaxHeight + 2.dp,
            )
            assertTrue(
                "Expanded lag meter body height (${bodyBounds.height}) must be strictly positive under $tightMaxHeight at ${targetScale}x",
                bodyBounds.height > 0.dp,
            )
            val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                .performScrollTo()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun stackedLagMeterAndRenderStatsStayWithinMaxHeightAndScroll() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(
            sampleWorldStats().copy(
                meshesPending = 3,
                texturesPending = 7,
                sunShadowsActive = true,
                particles = 14,
            ),
        )
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val combinedMaxHeight = 162.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 720.dp, height = 360.dp)) {
                    Column(
                        modifier = Modifier.testTag("lag_render_stats_stack"),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = false,
                            showRenderStats = true,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = false,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = 288.dp,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = 1.40f,
                            maxOverlayHeight = combinedMaxHeight,
                            telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expand lag meter while render stats strip is also active.
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").performClick()
        composeRule.waitForIdle()

        val stackBounds = composeRule.onNodeWithTag("lag_render_stats_stack")
            .getUnclippedBoundsInRoot()
        val expandedBodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("world_render_stats_overlay")
            .assertIsDisplayed()
            .assert(hasScrollAction())

        assertTrue(
            "Stacked lag meter + render stats height (${stackBounds.height}) must stay within $combinedMaxHeight",
            stackBounds.height <= combinedMaxHeight + 2.dp,
        )
        assertTrue(
            "Expanded lag meter body height (${expandedBodyBounds.height}) must be > 0dp alongside render stats",
            expandedBodyBounds.height > 0.dp,
        )
    }

    @Test
    fun perfLagOffsetsBelowTopEndRestoreControlsWithoutOverlapOn360dpPhone() {
        val nowMs = 50_000L
        val topEndWidth = 220.dp
        val topEndHeight = 64.dp
        val topStartEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = topEndWidth)
        val offsetBelowTopEnd = shouldOffsetPerfLagBelowTopEnd(
            showTopEssentialsBar = false,
            viewportWidthDp = 360.dp,
            topStartEndPadding = topStartEndPadding,
        )
        assertTrue("360dp phone with 220dp Top-End restore controls must offset PERF_LAG", offsetBelowTopEnd)

        val perfLagTopOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = false,
            measuredTopEssentialsHeightDp = 0.dp,
            measuredTopEndHeightDp = topEndHeight,
            viewportWidthDp = 360.dp,
            topStartEndPadding = topStartEndPadding,
        )
        val droppedEndPadding = 8.dp
        val rowTwoWidth = computeTopStartAvailableWidth(
            viewportWidthDp = 360.dp,
            topStartEndPadding = droppedEndPadding,
            perfOverlayScale = 1.0f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .width(topEndWidth)
                            .defaultMinSize(minHeight = topEndHeight)
                            .testTag("simulated_top_end_restore_controls"),
                    ) {}
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 8.dp, top = perfLagTopOffset, end = droppedEndPadding),
                    ) {
                        WorldLagMeterOverlay(
                            worldStats = sampleWorldStats(),
                            simTelemetry = sampleServerLagTelemetry(nowMs),
                            regionName = "Sandbox",
                            vramBudgetMb = 512,
                            onDisableOverlay = {},
                            maxWidth = rowTwoWidth,
                            initialExpanded = false,
                            nowMsOverride = nowMs,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val topEndBounds = composeRule.onNodeWithTag("simulated_top_end_restore_controls").getUnclippedBoundsInRoot()
        val overlayBounds = composeRule.onNodeWithTag("world_lag_meter_overlay").getUnclippedBoundsInRoot()
        assertTrue(
            "PERF_LAG top (${overlayBounds.top}) must sit strictly below Top-End restore controls bottom (${topEndBounds.bottom})",
            overlayBounds.top >= topEndBounds.bottom,
        )
        assertTrue(
            "Dropping topStartEndPadding on row two lets overlay exceed narrow 148dp floor (${overlayBounds.width})",
            overlayBounds.width <= rowTwoWidth + 0.5.dp,
        )
    }

    @Test
    fun perfOverlayHeaderControlsDoNotIntersectTopBannerOrHopItineraryAndRemainClickable() {
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val viewportWidth = 360.dp
        val viewportHeight = 800.dp
        val hudTopClearance = 66.dp
        val bannerHeight = 56.dp
        val hopHeight = 88.dp
        val perfLagStartPad = 8.dp
        val topStartEndPadding = 64.dp
        val perfAvailableWidth = computeTopStartAvailableWidth(
            viewportWidthDp = viewportWidth,
            topStartEndPadding = topStartEndPadding,
            startPadding = perfLagStartPad,
            perfOverlayScale = 1.0f,
        )
        val leadingOcclusion = perfLagStartPad + perfAvailableWidth + HUD_SLOT_HORIZONTAL_GUTTER
        val topBannerLayout = computeTopBannerSlotLayout(
            viewportWidthDp = viewportWidth,
            minimapVisible = false,
            minimapWidthDp = HUD_MINIMAP_COMPACT_WIDTH,
            leadingOcclusionWidthDp = leadingOcclusion,
        )
        assertFalse(
            "Compact 360dp viewport must fall back vertically rather than clearing PERF_LAG horizontally",
            topBannerLayout.leadingClearedHorizontally,
        )
        val hopTopPadding = computeHopItineraryTopClearance(
            hudTopClearance = hudTopClearance,
            bannerActive = true,
            measuredBannerHeight = bannerHeight,
        )
        val perfLagTopOffset = computePerfLagTopOffsetDp(
            showTopEssentialsBar = true,
            measuredTopEssentialsHeightDp = 58.dp,
            measuredTopEndHeightDp = 58.dp,
            viewportWidthDp = viewportWidth,
            topStartEndPadding = topStartEndPadding,
            startPadding = perfLagStartPad,
            clearTopCenterStack = !topBannerLayout.leadingClearedHorizontally,
            hudTopClearanceDp = hudTopClearance,
            bannerActive = true,
            measuredBannerHeightDp = bannerHeight,
            hopItineraryActive = true,
            measuredHopItineraryHeightDp = hopHeight,
        )
        val perfLagMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = viewportHeight,
            topOffsetDp = perfLagTopOffset,
            bottomClearanceDp = 70.dp,
        )
        val itinerary = HopItinerary(
            id = "tour-collision-check",
            name = "Telemetry Check",
            stops = listOf(
                HopItineraryStop(id = "s1", title = "Stop One", regionName = "Alpha", status = HopStopStatus.PENDING),
                HopItineraryStop(id = "s2", title = "Stop Two", regionName = "Beta", status = HopStopStatus.PENDING),
            ),
        )
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    // PERF_LAG composed before top-center banner and hop itinerary, matching WorldHudTopOverlay Z-order.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = perfLagStartPad, top = perfLagTopOffset, end = topStartEndPadding),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = { closeClicks++ },
                            maxOverlayWidth = perfAvailableWidth,
                            showLagMeter = false,
                            perfOverlayScale = 1.0f,
                            maxOverlayHeight = perfLagMaxHeight,
                        )
                    }
                    // Top-Center banner slot drawn above PERF_LAG with zIndex(1f).
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(
                                top = hudTopClearance,
                                start = topBannerLayout.startPaddingDp,
                                end = topBannerLayout.endPaddingDp,
                            )
                            .zIndex(1f),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Surface(
                            modifier = Modifier
                                .widthIn(max = topBannerLayout.maxWidthDp)
                                .defaultMinSize(minHeight = bannerHeight)
                                .testTag("world_top_center_banner_slot"),
                        ) {
                            Text("Autopilot active")
                        }
                    }
                    // Default-slot HopItineraryHudPill composed after top banner.
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(
                                top = hopTopPadding,
                                start = maxOf(HUD_BOTTOM_CLUSTER_EDGE_PADDING, topBannerLayout.startPaddingDp),
                                end = maxOf(HUD_BOTTOM_CLUSTER_EDGE_PADDING, topBannerLayout.endPaddingDp),
                            ),
                    ) {
                        HopItineraryHudPill(
                            itinerary = itinerary,
                            paused = false,
                            collapsed = true,
                            onToggleCollapsed = {},
                            onNextStop = {},
                            onSkipStop = {},
                            onTogglePause = {},
                            onExit = {},
                            maxWidth = topBannerLayout.maxWidthDp,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bannerBounds = composeRule.onNodeWithTag("world_top_center_banner_slot")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val hopBounds = composeRule.onNodeWithTag("hop_itinerary_hud_pill")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val headerToggleBounds = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val closeButtonBounds = composeRule.onNodeWithTag("world_perf_overlay_close_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        fun overlaps(a: androidx.compose.ui.unit.DpRect, b: androidx.compose.ui.unit.DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

        assertFalse(
            "Header toggle ($headerToggleBounds) must not intersect top banner ($bannerBounds)",
            overlaps(headerToggleBounds, bannerBounds),
        )
        assertFalse(
            "Header toggle ($headerToggleBounds) must not intersect hop itinerary ($hopBounds)",
            overlaps(headerToggleBounds, hopBounds),
        )
        assertFalse(
            "Close button ($closeButtonBounds) must not intersect top banner ($bannerBounds)",
            overlaps(closeButtonBounds, bannerBounds),
        )
        assertFalse(
            "Close button ($closeButtonBounds) must not intersect hop itinerary ($hopBounds)",
            overlaps(closeButtonBounds, hopBounds),
        )

        // Verify both header toggle and close button remain interactive and unobstructed.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }

    @Test
    fun allocateStackedTelemetryHeightsAccountsForThemeHeadersAndTopStrips() {
        assertEquals(
            55.dp,
            lagMeterCollapsedHeaderContentHeight(NavChrome.STARGATE_COMMAND, clampedScale = 1.0f, compactBudget = true),
        )
        assertEquals(
            55.dp,
            lagMeterCollapsedHeaderContentHeight(NavChrome.PIP_BOY, clampedScale = 1.4f, compactBudget = true),
        )
        assertEquals(
            50.dp,
            lagMeterCollapsedHeaderContentHeight(NavChrome.CYBERPUNK, clampedScale = 1.4f, compactBudget = true),
        )
        assertEquals(
            58.dp,
            perfMonitorCollapsedHeaderContentHeight(NavChrome.STARGATE_COMMAND, clampedScale = 1.0f, compactBudget = true),
        )
        assertEquals(
            57.dp,
            perfMonitorCollapsedHeaderContentHeight(NavChrome.PIP_BOY, clampedScale = 0.75f, compactBudget = true),
        )
        assertEquals(
            59.6.dp,
            perfMonitorCollapsedHeaderContentHeight(NavChrome.PIP_BOY, clampedScale = 1.4f, compactBudget = true),
        )
        assertEquals(
            59.6.dp,
            perfMonitorCollapsedHeaderContentHeight(NavChrome.CYBERPUNK, clampedScale = 1.4f, compactBudget = true),
        )
        assertEquals(
            52.dp,
            perfMonitorCollapsedHeaderContentHeight(NavChrome.TOP_PIVOT, clampedScale = 1.4f, compactBudget = true),
        )

        // Pip-Boy at 1.4x: lag collapsed = 55dp + 2dp strip = 57dp; perf collapsed = 59.6dp + 2dp strip = 61.6dp.
        val pipBoyLagCollapsed = allocateStackedTelemetryHeights(
            maxOverlayHeight = 162.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = false,
            perfMonitorExpanded = true,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 55.dp,
            perfMonitorCollapsedHeaderHeight = 59.6.dp,
            perCardTopStripHeight = 2.dp,
        )
        assertFalse(pipBoyLagCollapsed.useCompactScrollHost)
        assertEquals(57.dp, pipBoyLagCollapsed.lagMeterMaxHeight)
        assertEquals(99.dp, pipBoyLagCollapsed.perfMonitorMaxHeight)

        val pipBoyPerfCollapsed = allocateStackedTelemetryHeights(
            maxOverlayHeight = 162.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = true,
            perfMonitorExpanded = false,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 55.dp,
            perfMonitorCollapsedHeaderHeight = 59.6.dp,
            perCardTopStripHeight = 2.dp,
        )
        assertFalse(pipBoyPerfCollapsed.useCompactScrollHost)
        assertEquals(61.6.dp, pipBoyPerfCollapsed.perfMonitorMaxHeight)
        assertEquals(94.4.dp, pipBoyPerfCollapsed.lagMeterMaxHeight)

        // Tight 102dp clearance falls back to compact scroll host while keeping collapsed minimums intact.
        val pipBoyTight = allocateStackedTelemetryHeights(
            maxOverlayHeight = 102.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = true,
            perfMonitorExpanded = false,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 55.dp,
            perfMonitorCollapsedHeaderHeight = 59.6.dp,
            perCardTopStripHeight = 2.dp,
        )
        assertTrue(pipBoyTight.useCompactScrollHost)
        assertTrue(pipBoyTight.compactAccordionMode)
        assertEquals(93.dp, pipBoyTight.lagMeterMaxHeight)
        assertEquals(61.6.dp, pipBoyTight.perfMonitorMaxHeight)

        // Asymmetric both-collapsed split (Cyberpunk 1.4x: 50dp + 59.6dp = 109.6dp).
        val bothCollapsedFits = allocateStackedTelemetryHeights(
            maxOverlayHeight = 118.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = false,
            perfMonitorExpanded = false,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 50.dp,
            perfMonitorCollapsedHeaderHeight = 59.6.dp,
            perCardTopStripHeight = 0.dp,
        )
        assertFalse(bothCollapsedFits.useCompactScrollHost)
        assertEquals(51.2.dp, bothCollapsedFits.lagMeterMaxHeight)
        assertEquals(60.8.dp, bothCollapsedFits.perfMonitorMaxHeight)

        val bothCollapsedTight = allocateStackedTelemetryHeights(
            maxOverlayHeight = 112.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = false,
            perfMonitorExpanded = false,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 50.dp,
            perfMonitorCollapsedHeaderHeight = 59.6.dp,
            perCardTopStripHeight = 0.dp,
        )
        assertTrue(bothCollapsedTight.useCompactScrollHost)
        assertEquals(50.dp, bothCollapsedTight.lagMeterMaxHeight)
        assertEquals(59.6.dp, bothCollapsedTight.perfMonitorMaxHeight)

        // Stacked lag + renderStats: Top Pivot adds 4dp top strip to lag meter only (renderStats showTopStrip = false).
        val topPivotRenderStats = allocateStackedTelemetryHeights(
            maxOverlayHeight = 162.dp,
            showLagMeter = true,
            perfMonitorEnabled = false,
            showRenderStats = true,
            lagMeterExpanded = false,
            perfMonitorExpanded = false,
            stackGap = 6.dp,
            lagMeterCollapsedHeaderHeight = 50.dp,
            perfMonitorCollapsedHeaderHeight = 52.dp,
            perCardTopStripHeight = 4.dp,
        )
        assertFalse(topPivotRenderStats.useCompactScrollHost)
        assertEquals(54.dp, topPivotRenderStats.lagMeterMaxHeight)
        assertEquals(102.dp, topPivotRenderStats.renderStatsMaxHeight)
    }

    @Test
    fun stackedTelemetryPreservesTouchTargetsAndBoundedHeightAcrossThemesAndScales() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val themedPacks = listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.METRO,
            LayoutPacks.SWISS,
        )
        val scales = listOf(0.75f, 1.00f, 1.40f)
        val combinedMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 64.dp,
            bottomClearanceDp = 70.dp,
        )
        var activePack by mutableStateOf(themedPacks.first())
        var activeScale by mutableStateOf(scales.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                val stackGap = LocalLinkpointLook.current.densityTokens.listSpacing
                Box(modifier = Modifier.size(width = 360.dp, height = 360.dp)) {
                    Column(
                        modifier = Modifier.testTag("themed_telemetry_stack"),
                        verticalArrangement = Arrangement.spacedBy(stackGap),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = 288.dp,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = activeScale,
                            maxOverlayHeight = combinedMaxHeight,
                            telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (pack in themedPacks) {
            for (targetScale in scales) {
                composeRule.runOnUiThread {
                    activePack = pack
                    activeScale = targetScale
                }
                composeRule.waitForIdle()

                // Verify default state (lag meter collapsed, perf monitor expanded)
                val defaultStackBounds = composeRule.onNodeWithTag("themed_telemetry_stack")
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Stack height (${defaultStackBounds.height}) must stay <= $combinedMaxHeight for ${pack.key} at ${targetScale}x",
                    defaultStackBounds.height <= combinedMaxHeight + 2.dp,
                )
                val _ = composeRule.onNodeWithTag("world_lag_meter_pill")
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                // Toggle lag meter open (lag expanded, perf monitor collapsed)
                val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
                composeRule.waitForIdle()

                val expandedStackBounds = composeRule.onNodeWithTag("themed_telemetry_stack")
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Expanded lag stack height (${expandedStackBounds.height}) must stay <= $combinedMaxHeight for ${pack.key} at ${targetScale}x",
                    expandedStackBounds.height <= combinedMaxHeight + 2.dp,
                )
                val lagBodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Expanded lag body height (${lagBodyBounds.height}) must be > 0dp for ${pack.key} at ${targetScale}x",
                    lagBodyBounds.height > 0.dp,
                )
                val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                // Collapse lag meter back for next iteration
                val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
                composeRule.waitForIdle()
            }
        }
    }

    @Test
    fun stackedTelemetryWrappedHeadersRemainScrollableAndPreserveTargetsAt150FontScale() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val themedPacks = listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.METRO,
            LayoutPacks.SWISS,
        )
        val scales = listOf(1.00f, 1.40f)
        val combinedMaxHeight = computePerfOverlayMaxHeightDp(
            viewportHeightDp = 360.dp,
            topOffsetDp = 64.dp,
            bottomClearanceDp = 70.dp,
        )
        var activePack by mutableStateOf(themedPacks.first())
        var activeScale by mutableStateOf(scales.first())

        RuntimeEnvironment.setFontScale(1.5f)
        try {
            composeRule.setContent {
                val topStartEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = 56.dp)
                val slot1MaxWidth = computeTopStartAvailableWidth(
                    viewportWidthDp = 360.dp,
                    topStartEndPadding = topStartEndPadding,
                    perfOverlayScale = activeScale,
                )
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    val stackGap = LocalLinkpointLook.current.densityTokens.listSpacing
                    Box(modifier = Modifier.size(width = 360.dp, height = 360.dp)) {
                        Column(
                            modifier = Modifier.testTag("font_scale_telemetry_stack"),
                            verticalArrangement = Arrangement.spacedBy(stackGap),
                        ) {
                            WorldStatsAndPerformanceOverlay(
                                perfMonitorEnabled = true,
                                showRenderStats = false,
                                latestWorldStatsFlow = latestWorldStatsFlow,
                                preloadTelemetryFlow = preloadTelemetryFlow,
                                vramBudgetMb = 512,
                                developerMode = true,
                                onDisablePerfMonitor = {},
                                maxOverlayWidth = slot1MaxWidth,
                                showLagMeter = true,
                                simTelemetryFlow = simTelemetryFlow,
                                regionName = "Bay City - Rollers",
                                onDisableLagMeter = {},
                                perfOverlayScale = activeScale,
                                maxOverlayHeight = combinedMaxHeight,
                                telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            for (pack in themedPacks) {
                for (targetScale in scales) {
                    composeRule.runOnUiThread {
                        activePack = pack
                        activeScale = targetScale
                    }
                    composeRule.waitForIdle()

                    val stackBounds = composeRule.onNodeWithTag("font_scale_telemetry_stack")
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "1.5x font scale stack height (${stackBounds.height}) must stay <= $combinedMaxHeight for ${pack.key} at ${targetScale}x",
                        stackBounds.height <= combinedMaxHeight + 2.dp,
                    )
                    val _ = composeRule.onNodeWithTag("world_lag_meter_pill")
                        .assertHeightIsAtLeast(48.dp)
                    val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                        .assertWidthIsAtLeast(48.dp)
                        .assertHeightIsAtLeast(48.dp)
                    val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                        .assertWidthIsAtLeast(48.dp)
                        .assertHeightIsAtLeast(48.dp)
                    val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                        .assertWidthIsAtLeast(48.dp)
                        .assertHeightIsAtLeast(48.dp)

                    // All wrapped FlowRow indicators must be reachable via scrolling without clipping.
                    val _ = composeRule.onNodeWithTag("world_lag_meter_client_indicator")
                        .performScrollTo()
                        .assertIsDisplayed()
                    val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
                        .performScrollTo()
                        .assertIsDisplayed()
                    val _ = composeRule.onNodeWithTag("world_lag_meter_server_indicator")
                        .performScrollTo()
                        .assertIsDisplayed()
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun stackedTelemetryTight102dpClearanceActivatesScrollHostAcrossAccentedThemes() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        val themedPacks = listOf(
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.METRO,
            LayoutPacks.SWISS,
        )
        val tightMaxHeight = 102.dp
        var activePack by mutableStateOf(themedPacks.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                val stackGap = LocalLinkpointLook.current.densityTokens.listSpacing
                Box(modifier = Modifier.size(width = 360.dp, height = 360.dp)) {
                    Column(
                        modifier = Modifier.testTag("tight_themed_telemetry_stack"),
                        verticalArrangement = Arrangement.spacedBy(stackGap),
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = true,
                            showRenderStats = false,
                            latestWorldStatsFlow = latestWorldStatsFlow,
                            preloadTelemetryFlow = preloadTelemetryFlow,
                            vramBudgetMb = 512,
                            developerMode = true,
                            onDisablePerfMonitor = {},
                            maxOverlayWidth = 288.dp,
                            showLagMeter = true,
                            simTelemetryFlow = simTelemetryFlow,
                            regionName = "Bay City - Rollers",
                            onDisableLagMeter = {},
                            perfOverlayScale = 1.40f,
                            maxOverlayHeight = tightMaxHeight,
                            telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        composeRule.waitForIdle()

        for (pack in themedPacks) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_telemetry_compact_scroll_host")
                .assertIsDisplayed()
                .assert(hasScrollAction())
            val stackBounds = composeRule.onNodeWithTag("tight_themed_telemetry_stack")
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Tight 102dp stack height (${stackBounds.height}) must stay <= $tightMaxHeight for ${pack.key}",
                stackBounds.height <= tightMaxHeight + 2.dp,
            )
            val bodyBounds = composeRule.onNodeWithTag("world_lag_meter_expanded_body")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expanded lag body height (${bodyBounds.height}) must be > 0dp under 102dp cap for ${pack.key}",
                bodyBounds.height > 0.dp,
            )
            val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_lag_meter_close_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                .performScrollTo()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun cyberpunkLagFillFractionMatchesPipBoyGaugeSegmentsAndStaleRules() {
        val segmentCount = 8
        for (severity in LagSeverity.entries) {
            for (isLive in listOf(true, false)) {
                val fraction = resolveCyberpunkLagFillFraction(severity = severity, isLive = isLive)
                val pipBoySegments = resolvePipBoyLagGaugeSegments(
                    severity = severity,
                    isLive = isLive,
                    segmentCount = segmentCount,
                )
                assertEquals(
                    "Cyberpunk fill fraction for $severity (isLive=$isLive) must match Pip-Boy segments",
                    pipBoySegments.toFloat() / segmentCount.toFloat(),
                    fraction,
                    0.0001f,
                )
            }
        }
        assertEquals(1f, resolveCyberpunkLagFillFraction(LagSeverity.NORMAL, isLive = true), 0.0001f)
        assertEquals(0.5f, resolveCyberpunkLagFillFraction(LagSeverity.WARNING, isLive = true), 0.0001f)
        assertEquals(0.25f, resolveCyberpunkLagFillFraction(LagSeverity.CRITICAL, isLive = true), 0.0001f)
        assertEquals(0f, resolveCyberpunkLagFillFraction(LagSeverity.UNKNOWN, isLive = true), 0.0001f)
        assertEquals(0f, resolveCyberpunkLagFillFraction(LagSeverity.NORMAL, isLive = false), 0.0001f)
    }

    @Test
    fun lagMeterAccentHeightReservesVerticalBudgetForCyberpunkAndStackedHeights() {
        assertEquals(
            lagMeterAccentHeight(NavChrome.PIP_BOY, clampedScale = 1f, compactBudget = true),
            lagMeterAccentHeight(NavChrome.CYBERPUNK, clampedScale = 1f, compactBudget = true),
        )
        assertEquals(5.dp, lagMeterAccentHeight(NavChrome.CYBERPUNK, clampedScale = 1f, compactBudget = true))
        assertEquals(
            lagMeterAccentHeight(NavChrome.STARGATE_COMMAND, clampedScale = 1.25f, compactBudget = false),
            lagMeterAccentHeight(NavChrome.CYBERPUNK, clampedScale = 1.25f, compactBudget = false),
        )
        assertEquals(12.5.dp, lagMeterAccentHeight(NavChrome.CYBERPUNK, clampedScale = 1.25f, compactBudget = false))
        assertEquals(0.dp, lagMeterAccentHeight(NavChrome.BOTTOM_DOCK, clampedScale = 1f, compactBudget = false))

        val cyberHeaderHeight = lagMeterCollapsedHeaderContentHeight(
            navChrome = NavChrome.CYBERPUNK,
            clampedScale = 1f,
            compactBudget = true,
        )
        val defaultHeaderHeight = lagMeterCollapsedHeaderContentHeight(
            navChrome = NavChrome.BOTTOM_DOCK,
            clampedScale = 1f,
            compactBudget = true,
        )
        assertEquals(defaultHeaderHeight + 5.dp, cyberHeaderHeight)

        val budget = allocateStackedTelemetryHeights(
            maxOverlayHeight = 220.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = true,
            perfMonitorExpanded = false,
            lagMeterCollapsedHeaderHeight = cyberHeaderHeight,
            perfMonitorCollapsedHeaderHeight = perfMonitorCollapsedHeaderContentHeight(
                navChrome = NavChrome.CYBERPUNK,
                clampedScale = 1f,
                compactBudget = true,
            ),
        )
        assertTrue(
            "Allocated Cyberpunk lag meter max height (${budget.lagMeterMaxHeight}) must accommodate header ($cyberHeaderHeight)",
            budget.lagMeterMaxHeight >= cyberHeaderHeight,
        )
    }

    @Test
    fun cyberpunkLagMeterOverlayRendersHeaderRuleAndTelemetryCardsOn360dpPhone() {
        val nowMs = 50_000L
        val topStartEndPadding = computeHudTopStartEndPadding(measuredTopEndWidth = 56.dp)
        val slot1MaxWidth = computeTopStartAvailableWidth(
            viewportWidthDp = 360.dp,
            topStartEndPadding = topStartEndPadding,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("vaporwave"), layout = LayoutPacks.CYBERPUNK) {
                Box(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleServerLagTelemetry(nowMs),
                        regionName = "Bay City - Rollers",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        maxWidth = slot1MaxWidth,
                        initialExpanded = false,
                        nowMsOverride = nowMs,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_pill").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_cyberpunk_telemetry_rule").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_causes_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_client_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_simulator_section").assertIsDisplayed()
    }

    @Test
    fun artDecoHeightBudgetReservesRuleHeaderHeightForLagMeterAndPerfMonitor() {
        assertEquals(6.dp, lagMeterAccentHeight(NavChrome.LEFT_RAIL, clampedScale = 1f, compactBudget = true))
        assertEquals(13.5.dp, lagMeterAccentHeight(NavChrome.LEFT_RAIL, clampedScale = 1.25f, compactBudget = false))

        val artDecoLagHeader = lagMeterCollapsedHeaderContentHeight(
            navChrome = NavChrome.LEFT_RAIL,
            clampedScale = 1f,
            compactBudget = true,
        )
        val defaultLagHeader = lagMeterCollapsedHeaderContentHeight(
            navChrome = NavChrome.BOTTOM_DOCK,
            clampedScale = 1f,
            compactBudget = true,
        )
        assertEquals(defaultLagHeader + 6.dp, artDecoLagHeader)

        val artDecoPerfCompactHeader = perfMonitorCollapsedHeaderContentHeight(
            navChrome = NavChrome.LEFT_RAIL,
            clampedScale = 1f,
            compactBudget = true,
        )
        val artDecoPerfStandardHeader = perfMonitorCollapsedHeaderContentHeight(
            navChrome = NavChrome.LEFT_RAIL,
            clampedScale = 1f,
            compactBudget = false,
        )
        assertEquals(58.dp, artDecoPerfCompactHeader)
        assertEquals(69.dp, artDecoPerfStandardHeader)

        val budget = allocateStackedTelemetryHeights(
            maxOverlayHeight = 220.dp,
            showLagMeter = true,
            perfMonitorEnabled = true,
            showRenderStats = false,
            lagMeterExpanded = true,
            perfMonitorExpanded = false,
            lagMeterCollapsedHeaderHeight = artDecoLagHeader,
            perfMonitorCollapsedHeaderHeight = artDecoPerfCompactHeader,
        )
        assertTrue(
            "Allocated Art Deco lag meter max height (${budget.lagMeterMaxHeight}) must accommodate header ($artDecoLagHeader)",
            budget.lagMeterMaxHeight >= artDecoLagHeader,
        )
        assertTrue(
            "Allocated Art Deco perf monitor max height (${budget.perfMonitorMaxHeight}) must accommodate header ($artDecoPerfCompactHeader)",
            budget.perfMonitorMaxHeight >= artDecoPerfCompactHeader,
        )
    }

    @Test
    fun artDecoLagMeterAndPerformanceOverlayRenderRuleAccentsAndExpandedDividers() {
        val nowMs = 50_000L
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var perfExpanded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("deco"), layout = activePack) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleServerLagTelemetry(nowMs),
                        regionName = "Ahern",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        initialExpanded = false,
                        nowMsOverride = nowMs,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                    WorldPerformanceMonitorOverlay(
                        stats = sampleWorldStats(),
                        vramBudgetMb = 512,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                        expanded = perfExpanded,
                        onToggleExpanded = { perfExpanded = !perfExpanded },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_art_deco_header_rule").assertIsDisplayed()
        composeRule.onNodeWithTag("world_lag_meter_art_deco_divider").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_art_deco_header_rule").assertIsDisplayed()
        composeRule.onNodeWithTag("world_perf_overlay_art_deco_divider").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_header_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_art_deco_header_rule").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_lag_meter_art_deco_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_art_deco_header_rule").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_art_deco_divider").assertIsDisplayed()

        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_lag_meter_art_deco_header_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_lag_meter_art_deco_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_art_deco_header_rule").assertDoesNotExist()
        composeRule.onNodeWithTag("world_perf_overlay_art_deco_divider").assertDoesNotExist()
    }

    @Test
    fun worldStatsOverlayRetainsLagMeterExpandedStateAcrossCompactScrollHostTransitions() {
        val nowMs = 50_000L
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(sampleServerLagTelemetry(nowMs))
        var maxHeightDp by mutableStateOf(420.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 500.dp)) {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = true,
                        showRenderStats = false,
                        latestWorldStatsFlow = latestWorldStatsFlow,
                        preloadTelemetryFlow = preloadTelemetryFlow,
                        vramBudgetMb = 512,
                        developerMode = true,
                        onDisablePerfMonitor = {},
                        maxOverlayWidth = 288.dp,
                        showLagMeter = true,
                        simTelemetryFlow = simTelemetryFlow,
                        regionName = "Bay City - Rollers",
                        onDisableLagMeter = {},
                        perfOverlayScale = 1.40f,
                        maxOverlayHeight = maxHeightDp,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Expand the lag meter while in non-compact mode.
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertIsDisplayed()

        // Shrink maxOverlayHeight into compact scroll host mode and verify expanded state survives.
        composeRule.runOnUiThread { maxHeightDp = 102.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_telemetry_compact_scroll_host")
            .assertIsDisplayed()
            .assert(hasScrollAction())
        val _ = composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertIsDisplayed()

        // Expand back out of compact scroll host mode and verify expanded state still survives.
        composeRule.runOnUiThread { maxHeightDp = 420.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_expanded_body").assertIsDisplayed()
    }

    @Test
    fun slidingWindowPacketLossRecoversLagMeterToNormalAndIdleCircuitFallsBackToSimLoss() {
        val nowMs = System.currentTimeMillis()
        val latestWorldStatsFlow = MutableStateFlow(sampleWorldStats())
        val preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetryFlow = MutableStateFlow(
            sampleServerLagTelemetry(nowMs = nowMs).copy(
                simFps = 45.0f,
                timeDilation = 1.0f,
                scriptsTimeMs = 1.5f,
                pingRttMs = 68L,
                packetLossRatio = 0.04f,
            ),
        )
        var currentTelemetry: NetworkTelemetry? = NetworkTelemetry()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 500.dp)) {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = false,
                        latestWorldStatsFlow = latestWorldStatsFlow,
                        preloadTelemetryFlow = preloadTelemetryFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        maxOverlayWidth = 288.dp,
                        showLagMeter = true,
                        simTelemetryFlow = simTelemetryFlow,
                        regionName = "Sandbox",
                        onDisableLagMeter = {},
                        circuitPacketLossRatioProvider = {
                            currentTelemetry?.takeIf { it.hasUdpActivity }?.windowPacketLossRatio
                        },
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val normalLabel = context.getString(R.string.world_lag_meter_severity_normal)
        val warningLabel = context.getString(R.string.world_lag_meter_severity_warning)
        val criticalLabel = context.getString(R.string.world_lag_meter_severity_critical)

        // Expand so the Network section loss percentage is also visible.
        val _ = composeRule.onNodeWithTag("world_lag_meter_expand_button").performClick()
        composeRule.waitForIdle()

        // 1. Idle circuit (hasUdpActivity == false) yields null -> falls back to live simTelemetry.packetLossRatio (4.0% WARNING).
        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, warningLabel))
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("world_lag_meter_network_section")) and
                hasText("4.0%", substring = true),
        ).assertIsDisplayed()

        // 2. Active UDP spike: 10.0% windowed loss drives Network indicator to CRITICAL even with 0% sim loss.
        currentTelemetry = NetworkTelemetry(
            packetsSent = 20L,
            packetsLost = 2L,
            packetLossRatio = 0.10f,
            windowPacketLossRatio = 0.10f,
        )
        simTelemetryFlow.value = simTelemetryFlow.value.copy(
            packetLossRatio = 0.0f,
            updatedAtMs = nowMs - 500L,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, criticalLabel))
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("world_lag_meter_network_section")) and
                hasText("10.0%", substring = true),
        ).assertIsDisplayed()

        // 3. After the 10-second sliding window clears, windowPacketLossRatio is 0.0% while lifetime
        // packetLossRatio remains 10.0%; Lag Meter recovers to NORMAL and displays 0.0%.
        currentTelemetry = NetworkTelemetry(
            packetsSent = 20L,
            packetsLost = 2L,
            packetLossRatio = 0.10f,
            windowPacketLossRatio = 0.0f,
        )
        simTelemetryFlow.value = simTelemetryFlow.value.copy(
            packetLossRatio = 0.0f,
            updatedAtMs = nowMs - 400L,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_lag_meter_network_indicator")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, normalLabel))
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("world_lag_meter_network_section")) and
                hasText("0.0%", substring = true),
        ).assertIsDisplayed()
    }

    @Test
    fun statsPerformanceAndLagMeterOverlaysUseEffectiveVramBudgetAndRaiseClientHighVram() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val am = app.getSystemService(ActivityManager::class.java)
        val shadowAm = Shadows.shadowOf(am)
        shadowAm.setIsLowRamDevice(false)
        shadowAm.setMemoryInfo(
            ActivityManager.MemoryInfo().apply {
                totalMem = 4L * 1024L * 1024L * 1024L
            },
        )
        val sp = app.getSharedPreferences("effective_vram_lag_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, DeviceTierDefaults.forTier(DeviceTier.STANDARD)))
        try {
            runBlocking<Unit> {
                host.renderBackendProbeJob?.join()
            }
            host.setVramBudgetMb(1024)
            assertEquals(256, host.effectiveVramBudgetMb.value)

            val statsFlow = MutableStateFlow(
                WorldStats(
                    fps = 12,
                    targetFps = 60,
                    frameTimeMs = 83.3f,
                    trackedGpuMemoryMb = 256,
                    vramUsedMb = 256,
                    textureMemoryMb = 220,
                    geometryMemoryMb = 28,
                    shadowBufferMemoryMb = 8,
                ),
            )
            val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
            val simFlow = MutableStateFlow(
                SimTelemetry(
                    simFps = 45.0f,
                    timeDilation = 1.0f,
                    physicsFps = 45.0f,
                    pingRttMs = 45L,
                    packetLossRatio = 0f,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    val effectiveVramMb by host.effectiveVramBudgetMb.collectAsStateWithLifecycle()
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = true,
                        showRenderStats = false,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = effectiveVramMb,
                        developerMode = true,
                        onDisablePerfMonitor = {},
                        showLagMeter = true,
                        simTelemetryFlow = simFlow,
                        regionName = "Sandbox",
                        onDisableLagMeter = {},
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
                .assertTextContains("256/256MB", substring = true)
            val _ = composeRule.onNodeWithText("VRAM: 256/256MB", substring = true)
                .assertExists()

            val lagPill = composeRule.onNodeWithTag("world_lag_meter_pill")
            val _ = lagPill.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("high graphics memory usage", substring = true, ignoreCase = true)
                .assertExists()
        } finally {
            host.close()
        }
    }
}
