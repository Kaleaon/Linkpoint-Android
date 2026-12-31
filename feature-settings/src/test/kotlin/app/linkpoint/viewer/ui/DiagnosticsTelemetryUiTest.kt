package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class DiagnosticsTelemetryUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun packetLossHelpersRenderEmDashWhenAbsentAndNeverMarkNullHealthy() {
        val empty = SimTelemetry()
        assertNull(resolveLivePacketLoss(empty, circuitPacketLossRatio = null))
        assertEquals("—", formatPacketLoss(null, Locale.US))
        assertFalse(isPacketLossHealthy(isLive = true, packetLossRatio = null))
        assertFalse(isPacketLossHealthy(isLive = false, packetLossRatio = null))

        // Active circuit with no SimStats sample shows circuit loss, but stays non-healthy.
        assertEquals(0.015f, resolveLivePacketLoss(empty, circuitPacketLossRatio = 0.015f))
        assertEquals("1.5%", formatPacketLoss(0.015f, Locale.US))
        assertFalse(isPacketLossHealthy(isLive = false, packetLossRatio = 0.015f))

        // Live sample uses threshold <= 2% for healthy status.
        val live = SimTelemetry(packetLossRatio = 0.012f, updatedAtMs = 10_000L)
        assertEquals(0.012f, resolveLivePacketLoss(live, circuitPacketLossRatio = 0.25f))
        assertTrue(isPacketLossHealthy(isLive = true, packetLossRatio = 0.012f))
        assertFalse(isPacketLossHealthy(isLive = true, packetLossRatio = 0.05f))
    }

    @Test
    fun noSampleWithoutCircuitRendersEmDashPacketLossAndNoStaleBlock() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSimulatorTelemetryPanel(
                    simTelemetry = SimTelemetry(),
                    circuitPingRttMs = null,
                    circuitPacketLossRatio = null,
                    regionName = null,
                    nowMs = 100_000L,
                    onCopySnapshot = {},
                )
            }
        }

        val _ = composeRule.onNode(hasTestTag("diagnostics_metric_loss") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        composeRule.onNode(hasTestTag("diagnostics_metric_loss") and hasAnyChild(hasText("0.0%"))).assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Waiting for simulator telemetry").assertIsDisplayed()
        composeRule.onNodeWithText("SIMSTATS", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("linkpoint_state_block_stale").assertDoesNotExist()
    }

    @Test
    fun noSampleWithActiveCircuitShowsCircuitLossWhileKeepingNoSampleSubtitle() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSimulatorTelemetryPanel(
                    simTelemetry = SimTelemetry(),
                    circuitPingRttMs = 48L,
                    circuitPacketLossRatio = 0.015f,
                    regionName = "Sandbox",
                    nowMs = 100_000L,
                    onCopySnapshot = {},
                )
            }
        }

        val _ = composeRule.onNode(hasTestTag("diagnostics_metric_loss") and hasAnyChild(hasText("1.5%"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_metric_ping") and hasAnyChild(hasText("48 ms"))).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Waiting for simulator telemetry").assertIsDisplayed()
        composeRule.onNodeWithTag("linkpoint_state_block_stale").assertDoesNotExist()
    }

    @Test
    fun liveTelemetryShowsLocalizedSubtitleAndHidesStaleBlock() {
        val sample = SimTelemetry(
            simFps = 44.8f,
            timeDilation = 0.99f,
            pingRttMs = 42L,
            packetLossRatio = 0.005f,
            updatedAtMs = 100_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSimulatorTelemetryPanel(
                    simTelemetry = sample,
                    circuitPingRttMs = null,
                    circuitPacketLossRatio = null,
                    regionName = "Sandbox",
                    nowMs = 102_000L,
                    onCopySnapshot = {},
                )
            }
        }

        val _ = composeRule.onNodeWithText("Live · Updated 2s ago · Sandbox").assertIsDisplayed()
        composeRule.onNodeWithText("SIMSTATS", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("linkpoint_state_block_stale").assertDoesNotExist()
    }

    @Test
    fun staleTelemetryRendersStateBlockInsideLazyColumnWithLocalizedCopy() {
        val sample = SimTelemetry(
            simFps = 44.8f,
            timeDilation = 0.99f,
            pingRttMs = 42L,
            packetLossRatio = 0.0f,
            updatedAtMs = 1_700_000_000_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LazyColumn {
                    item {
                        LiveSimulatorTelemetryPanel(
                            simTelemetry = sample,
                            circuitPingRttMs = null,
                            circuitPacketLossRatio = null,
                            regionName = "Sandbox",
                            nowMs = 1_700_000_045_000L,
                            onCopySnapshot = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("linkpoint_state_block_stale").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Telemetry paused").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Showing last known readings from Sandbox (45s ago). Threshold colors pause until live updates resume.",
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Stale (last known) · Updated ", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("SIMSTATS", substring = true).assertDoesNotExist()
    }

    @Test
    fun staleTelemetryWithFutureTimestampShowsLocalizedUnknownAgeInSubtitleAndStateBlock() {
        val futureSample = SimTelemetry(
            simFps = 45.0f,
            timeDilation = 1.0f,
            updatedAtMs = 200_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSimulatorTelemetryPanel(
                    simTelemetry = futureSample,
                    circuitPingRttMs = null,
                    circuitPacketLossRatio = null,
                    regionName = null,
                    nowMs = 100_000L,
                    onCopySnapshot = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("linkpoint_state_block_stale").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Stale (last known) · age unknown · Unknown region").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Showing last known readings from Unknown region (age unknown). Threshold colors pause until live updates resume.",
        ).assertIsDisplayed()
    }

    @Test
    fun localizedTelemetryAgeLabelFormatsSecondsMinutesHoursDaysAndUnknown() {
        val results = mutableListOf<String>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                results.clear()
                results += localizedTelemetryAgeLabel(null)
                results += localizedTelemetryAgeLabel(5_000L)
                results += localizedTelemetryAgeLabel(125_000L)
                results += localizedTelemetryAgeLabel(7_200_000L)
                results += localizedTelemetryAgeLabel(172_800_000L)
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf("age unknown", "5s ago", "2m ago", "2h ago", "2d ago"),
            results,
        )
    }

    @Test
    fun kpiTilesRenderFifteenSegmentMetersSimFpsDenominatorAndTargetCaptions() {
        val sample = SimTelemetry(
            simFps = 44.5f,
            timeDilation = 0.99f,
            pingRttMs = 64L,
            packetLossRatio = 0.005f,
            updatedAtMs = 100_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LiveSimulatorTelemetryPanel(
                    simTelemetry = sample,
                    circuitPingRttMs = null,
                    circuitPacketLossRatio = null,
                    regionName = "Sandbox",
                    nowMs = 101_000L,
                    onCopySnapshot = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("diagnostics_metric_fps_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(44.5f, 0f..45f, 15))
        val _ = composeRule.onNodeWithTag("diagnostics_metric_dilation_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(0.99f, 0f..1f, 15))
        val _ = composeRule.onNodeWithTag("diagnostics_metric_ping_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(64f, 0f..500f, 15))
        val _ = composeRule.onNodeWithTag("diagnostics_metric_loss_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(0.5f, 0f..10f, 15))

        val _ = composeRule.onNode(hasTestTag("diagnostics_metric_fps") and hasAnyChild(hasText("/ 45.0"))).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Target: 45.0 FPS").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Target: 1.00").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Target: ≤ 250 ms").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Target: ≤ 2.0%").assertIsDisplayed()
    }

    @Test
    fun breakdownSectionRendersLivePhysicsAndNetworkMetricsAndStacksOnNarrowViewport() {
        val sample = SimTelemetry(
            simFps = 44.9f,
            timeDilation = 1.0f,
            physicsFps = 44.8f,
            activeScripts = 312,
            scriptsTimeMs = 7.4f,
            frameTimeMs = 21.8f,
            activeAgents = 14,
            updatedAtMs = 100_000L,
        )
        val net = NetworkTelemetry(
            udpInKbps = 184.6f,
            udpOutKbps = 29.3f,
            packetsSent = 120L,
            packetsReceived = 540L,
        )
        val region = RegionInfo(
            name = "Sandbox",
            access = 13,
            handle = 1099511628032000L,
            productName = "Second Life Server",
            hardMaxObjects = 20_000,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp)) {
                    DiagnosticsTelemetryBreakdownSection(
                        simTelemetry = sample,
                        networkTelemetry = net,
                        region = region,
                        circuitRemote = "sim1042.agni.lindenlab.com:13001",
                        nowMs = 101_000L,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_physics_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_network_panel").assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_physics_fps_row") and hasAnyChild(hasText("44.8"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_active_scripts_row") and hasAnyChild(hasText("312"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_script_frame_time_row") and hasAnyChild(hasText("7.4 ms"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_frame_time_row") and hasAnyChild(hasText("21.8 ms"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_active_agents_row") and hasAnyChild(hasText("14"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_prim_capacity_row") and hasAnyChild(hasText("— / 20,000"))).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_prim_capacity_meter").assertIsDisplayed()

        val _ = composeRule.onNode(hasTestTag("diagnostics_sim_host_row") and hasAnyChild(hasText("sim1042.agni.lindenlab.com:13001"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_udp_inbound_row") and hasAnyChild(hasText("184.6 kbps"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_udp_outbound_row") and hasAnyChild(hasText("29.3 kbps"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_region_product_row") and hasAnyChild(hasText("Second Life Server"))).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun breakdownSectionUsesTwoColumnsOnWideViewportAndDashFallbacksWhenOffline() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(720.dp)) {
                    DiagnosticsTelemetryBreakdownSection(
                        simTelemetry = SimTelemetry(),
                        networkTelemetry = null,
                        region = null,
                        circuitRemote = null,
                        nowMs = 100_000L,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_physics_fps_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_active_scripts_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_prim_capacity_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_sim_host_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_udp_inbound_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_udp_outbound_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_http_asset_inbound_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_region_product_row") and hasAnyChild(hasText("—"))).assertIsDisplayed()
    }

    @Test
    fun breakdownSectionRendersHttpAssetInboundBandwidthWhenAssetTelemetryIsPresent() {
        val assetTelemetry = app.linkpoint.core.diagnostics.AssetPipelineTelemetry(
            textures = app.linkpoint.core.diagnostics.AssetFetcherTelemetry(
                httpFetchCount = 3L,
                httpBytesIn = 320_000L,
                httpInKbps = 256.0f,
            ),
            meshes = app.linkpoint.core.diagnostics.AssetFetcherTelemetry(
                httpFetchCount = 1L,
                httpBytesIn = 80_000L,
                httpInKbps = 64.0f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp)) {
                    DiagnosticsTelemetryBreakdownSection(
                        simTelemetry = SimTelemetry(),
                        networkTelemetry = null,
                        assetTelemetry = assetTelemetry,
                        region = null,
                        circuitRemote = null,
                        nowMs = 100_000L,
                    )
                }
            }
        }

        val _ = composeRule.onNode(
            hasTestTag("diagnostics_http_asset_inbound_row") and hasAnyChild(hasText("320.0 kbps")),
        ).assertIsDisplayed()
    }

    @Test
    fun breakdownSectionRendersLivePrimCapacityMeterAndExtendedSimMetricsAndMutesWhenStale() {
        val sample = SimTelemetry(
            simFps = 44.9f,
            timeDilation = 1.0f,
            physicsFps = 44.8f,
            activeScripts = 312,
            scriptsTimeMs = 7.4f,
            frameTimeMs = 21.8f,
            activeAgents = 14,
            simObjects = 4_250,
            activeObjects = 188,
            spareTimeMs = 12.6f,
            sleepTimeMs = 3.1f,
            scriptIps = 15_200f,
            inPps = 210.4f,
            outPps = 540.8f,
            updatedAtMs = 100_000L,
        )
        val region = RegionInfo(
            name = "Sandbox",
            access = 13,
            handle = 1099511628032000L,
            productName = "Second Life Server",
            hardMaxObjects = 20_000,
        )
        var nowMs = 101_000L
        val nowMsState = androidx.compose.runtime.mutableLongStateOf(nowMs)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.width(360.dp)) {
                    DiagnosticsTelemetryBreakdownSection(
                        simTelemetry = sample,
                        networkTelemetry = null,
                        region = region,
                        circuitRemote = "sim1042.agni.lindenlab.com:13001",
                        nowMs = nowMsState.longValue,
                    )
                }
            }
        }

        // Live state: formatted prim count, active SegmentedMeter range, and all extended simulator stats.
        val _ = composeRule.onNode(hasTestTag("diagnostics_prim_capacity_row") and hasAnyChild(hasText("4,250 / 20,000")))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_prim_capacity_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(4_250f, 0f..20_000f, 20))
        val _ = composeRule.onNode(hasTestTag("diagnostics_active_objects_row") and hasAnyChild(hasText("188 · 15,200 IPS")))
            .assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_spare_sleep_row") and hasAnyChild(hasText("12.6 ms / 3.1 ms")))
            .assertIsDisplayed()
        val _ = composeRule.onNode(hasTestTag("diagnostics_sim_pps_row") and hasAnyChild(hasText("↓210.4 / ↑540.8 pps")))
            .assertIsDisplayed()

        // Stale state (C.17): prim capacity falls back to muted placeholder and disables live meter fill.
        composeRule.runOnUiThread {
            nowMs = 110_000L
            nowMsState.longValue = nowMs
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(hasTestTag("diagnostics_prim_capacity_row") and hasAnyChild(hasText("— / 20,000")))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("diagnostics_prim_capacity_meter")
            .assertIsDisplayed()
            .assertRangeInfoEquals(ProgressBarRangeInfo(0f, 0f..20_000f, 20))
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun breakdownSectionStaysSingleColumnInBookPostureCompactHeightAndHostSplit() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 410, top = 0, right = 430, bottom = 768),
            isSeparating = true,
        )
        val bookLayout = classifyWindowLayout(widthDp = 840f, heightDp = 768f, posture = bookPosture)
        val compactHeightLayout = classifyWindowLayout(widthDp = 844f, heightDp = 384f)
        val flatWideLayout = classifyWindowLayout(widthDp = 1280f, heightDp = 800f)
        val visibleHostSplit = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = true
        }
        val collapsedHostSplit = NonWorldSplitSelectionState().apply {
            isSplitSecondaryPaneVisible = false
            isSplitDetailPaneActive = false
        }

        val layoutState = androidx.compose.runtime.mutableStateOf(bookLayout)
        val splitSelectionState = androidx.compose.runtime.mutableStateOf<NonWorldSplitSelectionState?>(collapsedHostSplit)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides layoutState.value,
                LocalNonWorldSplitSelection provides splitSelectionState.value,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.width(720.dp)) {
                        DiagnosticsTelemetryBreakdownSection(
                            simTelemetry = SimTelemetry(),
                            networkTelemetry = null,
                            region = null,
                            circuitRemote = null,
                            nowMs = 100_000L,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // BOOK posture with collapsed host side pane stays single-column.
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertDoesNotExist()

        // Compact-height landscape viewport stays single-column.
        composeRule.runOnIdle {
            layoutState.value = compactHeightLayout
            splitSelectionState.value = null
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertDoesNotExist()

        // Wide flat viewport with active host split secondary pane stays single-column.
        composeRule.runOnIdle {
            layoutState.value = flatWideLayout
            splitSelectionState.value = visibleHostSplit
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertDoesNotExist()

        // Wide flat viewport with collapsed host split restores two-column breakdown.
        composeRule.runOnIdle {
            splitSelectionState.value = collapsedHostSplit
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("diagnostics_breakdown_two_column").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_breakdown_single_column").assertDoesNotExist()
    }
}
