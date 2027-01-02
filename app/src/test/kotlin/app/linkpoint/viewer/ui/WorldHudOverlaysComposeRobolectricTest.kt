package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.AssetFetcherTelemetry
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.voice.VoiceCaptionSegment
import app.linkpoint.viewer.voice.VoiceCaptionState
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.gles.buildGles1HzWorldStats
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.math.sqrt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests for persistent 3D World HUD overlays, verifying rendered
 * test tags, >= 48dp touch targets, adaptive widths, and interactive callbacks without reading
 * production Kotlin source files.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldHudOverlaysComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun minimapOverlayRendersRequiredTagsTouchTargetsAndHandlesCallbacks() {
        var zoomClicks = 0
        var rotateClicks = 0
        var closeClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true),
                    selfPos = Vec3(128f, 128f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = emptyList(),
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = { zoomClicks++ },
                    onToggleRotate = { rotateClicks++ },
                    onClose = { closeClicks++ },
                    compact = false,
                )
            }
        }
        val _ = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(196.dp)
        val _ = composeRule.onNodeWithTag("minimap_canvas").assertExists()

        val closeBtn = composeRule.onNodeWithTag("minimap_close_button")
        val _ = closeBtn.assertHeightIsAtLeast(48.dp)
        val _ = closeBtn.performClick()

        val zoomBtn = composeRule.onNodeWithTag("minimap_zoom_button")
        val _ = zoomBtn.assertHeightIsAtLeast(48.dp)
        val _ = zoomBtn.performClick()

        val rotateBtn = composeRule.onNodeWithTag("minimap_rotate_button")
        val _ = rotateBtn.assertHeightIsAtLeast(48.dp)
        val _ = rotateBtn.performClick()

        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
        assertEquals(1, zoomClicks)
        assertEquals(1, rotateClicks)
    }

    @Test
    fun minimapOverlaySupportsCompactWidthAndCollapsedPillMode() {
        var compact by mutableStateOf(true)
        var collapsed by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true),
                    selfPos = Vec3(64f, 96f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = emptyList(),
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                    compact = compact,
                    collapsedToPill = collapsed,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .assertWidthIsEqualTo(168.dp)

        composeRule.runOnUiThread { collapsed = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_close_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("minimap_canvas").assertDoesNotExist()
    }

    @Test
    fun minimapOverlaySkipsTerrainSubscriptionWhenCollapsedToPillOrBackedByHttpMapServer() {
        val terrainFlow = MutableStateFlow<Bitmap?>(null)
        val regionHandle = ((1000L * 256L) shl 32) or (1000L * 256L)
        val region = RegionInfo(name = "Sandbox", access = 13, handle = regionHandle, waterHeight = 20f)
        var collapsed by mutableStateOf(true)
        var mapServerUrl by mutableStateOf<String?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMinimapOverlay(
                    state = MiniMapState(visible = true),
                    selfPos = Vec3(128f, 128f, 25f),
                    selfId = null,
                    cameraYawRad = 0f,
                    nearbyAvatars = emptyList(),
                    rlvaCanShowMinimap = true,
                    rlvaCanShowLocation = true,
                    onTapWalk = { _, _ -> },
                    onLongPressTeleport = { _, _ -> },
                    onCycleZoom = {},
                    onToggleRotate = {},
                    onClose = {},
                    collapsedToPill = collapsed,
                    region = region,
                    mapServerUrl = mapServerUrl,
                    terrainTileBitmapFlow = terrainFlow,
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(
            "Collapsed minimap pill must not subscribe to terrainTileBitmapFlow",
            0,
            terrainFlow.subscriptionCount.value,
        )

        composeRule.runOnUiThread { collapsed = false }
        composeRule.waitForIdle()
        assertEquals(
            "Expanded minimap without HTTP map server must subscribe to terrainTileBitmapFlow",
            1,
            terrainFlow.subscriptionCount.value,
        )

        composeRule.runOnUiThread { mapServerUrl = "https://map.example.com" }
        composeRule.waitForIdle()
        assertEquals(
            "Expanded minimap with HTTP map server must not subscribe to terrainTileBitmapFlow",
            0,
            terrainFlow.subscriptionCount.value,
        )
    }

    @Test
    fun waypointAutopilotStripRenders48DpStopButtonAndHidesWhenIdle() {
        var stopClicks = 0
        var state by mutableStateOf<AutoPilotState>(
            AutoPilotState.WalkingTo(
                label = "Plaza",
                targetX = 140f,
                targetY = 140f,
                targetZ = 25f,
                distanceMeters = 17f,
            ),
        )
        var waypoint by mutableStateOf<WaypointTarget?>(WaypointTarget(140f, 140f, 25f, "Plaza"))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WaypointAutopilotStrip(
                    selfPos = Vec3(128f, 128f, 25f),
                    waypoint = waypoint,
                    autoPilotState = state,
                    onStop = { stopClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_autopilot_strip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val stopBtn = composeRule.onNodeWithTag("autopilot_stop_button")
        val _ = stopBtn.assertHeightIsAtLeast(48.dp)
        val _ = stopBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(1, stopClicks)

        composeRule.runOnUiThread {
            state = AutoPilotState.Idle
            waypoint = null
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_autopilot_strip").assertDoesNotExist()
    }

    @Test
    fun performanceMonitorOverlayRespectsDynamicMaxWidthAndCloseTarget() {
        var closed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closed = true },
                    maxWidth = 164.dp,
                )
            }
        }

        val overlay = composeRule.onNodeWithTag("world_performance_monitor_overlay")
        val _ = overlay.assertIsDisplayed()
        val renderedWidth = overlay.getUnclippedBoundsInRoot().width
        assertTrue(
            "Performance monitor overlay width ($renderedWidth) must clamp within 164.dp",
            renderedWidth <= 165.dp,
        )

        val closeBtn = composeRule.onNodeWithTag("world_perf_overlay_close_button")
        val _ = closeBtn.assertHeightIsAtLeast(48.dp)
        val _ = closeBtn.performClick()
        composeRule.waitForIdle()
        assertTrue("Close button must invoke onDisableOverlay", closed)
    }

    @Test
    fun performanceMonitorOverlayDisplaysMeasuredPacingPhasesDrawLoadAndMemoryRows() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(
                        fps = 58,
                        targetFps = 60,
                        frameTimeMs = 17.2f,
                        p50FrameMs = 16.4f,
                        p95FrameMs = 21.8f,
                        p99FrameMs = 28.5f,
                        cpuFrameMs = 6.2f,
                        gpuFrameMs = 9.7f,
                        jankFrames = 4,
                        frameSampleCount = 120,
                        jankPercent = 3.3f,
                        uiToSwapMs = 11.4f,
                        frameMetricsActive = true,
                        syncPhaseMs = 2.1f,
                        avatarSkinPhaseMs = 1.4f,
                        uiPhaseMs = 0.8f,
                        swapPhaseMs = 3.6f,
                        drawCalls = 312,
                        triangleCount = 148_500,
                        textureMemoryMb = 96,
                        geometryMemoryMb = 44,
                        shadowBufferMemoryMb = 8,
                        trackedGpuMemoryMb = 148,
                        nativePssMb = 185,
                        graphicsPssMb = 142,
                        totalPssMb = 420,
                        gpuDurationMeanMs = 7.4f,
                        simFps = 44.8f,
                        timeDilation = 0.99f,
                        packetLossRatio = 0.005f,
                        eventQueueLatencyMs = 42L,
                        j2kMeanDecodeMs = 3.2f,
                        textureCacheHitRate = 0.85f,
                        budgetTier = "BALANCED",
                        thermalPressure = "ELEVATED",
                        thermalHeadroom = 0.82f,
                        androidGameMode = "PERFORMANCE",
                        gpuOverloaded = true,
                    ),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 220.dp,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_pacing_row")
            .assertIsDisplayed()
            .assertTextContains("16.4", substring = true)
            .assertTextContains("21.8", substring = true)
            .assertTextContains("28.5", substring = true)
            .assertTextContains("4", substring = true)
            .assertTextContains("3.3%", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("6.2", substring = true)
            .assertTextContains("7.4", substring = true)
            .assertTextContains("Render Loop", substring = true)
        val cpuGpuRowText = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .fetchSemanticsNode()
            .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        org.junit.Assert.assertFalse(
            "3D render-loop row must not display HWUI UI→Swap timing: $cpuGpuRowText",
            cpuGpuRowText.contains("UI→Swap") || cpuGpuRowText.contains("11.4"),
        )

        val _ = composeRule.onNodeWithTag("world_perf_overlay_phases_row")
            .assertIsDisplayed()
            .assertTextContains("2.1", substring = true)
            .assertTextContains("1.4", substring = true)
            .assertTextContains("0.8", substring = true)
            .assertTextContains("3.6", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_draw_load_row")
            .assertIsDisplayed()
            .assertTextContains("312", substring = true)
            .assertTextContains("148.5", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
            .assertIsDisplayed()
            .assertTextContains("148", substring = true)
            .assertTextContains("T:96", substring = true)
            .assertTextContains("G:44", substring = true)
            .assertTextContains("S:8", substring = true)
            .assertTextContains("185", substring = true)
            .assertTextContains("142", substring = true)
            .assertTextContains("420", substring = true)

        val simNetRow = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
            .assertTextContains("44.8", substring = true)
            .assertTextContains("0.99", substring = true)
            .assertTextContains("0.5", substring = true)
            .assertTextContains("42", substring = true)
            .assertTextContains("3.2", substring = true)
            .assertTextContains("85", substring = true)
        val simNetRowText = simNetRow.fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString(" ") { it.text }
        assertFalse(
            "Sim/Net/J2K row must not duplicate GPU frame time: $simNetRowText",
            simNetRowText.contains("GPU:"),
        )

        val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
            .assertIsDisplayed()
            .assertTextContains("BALANCED", substring = true)
            .assertTextContains("ELEVATED", substring = true)
            .assertTextContains("0.82", substring = true)
            .assertTextContains("PERFORMANCE", substring = true)
    }

    @Test
    fun performanceMonitorOverlayFormatsUnmeasuredTelemetryWithEmDash() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 220.dp,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_pacing_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
            .assertTextContains("Render Loop", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_phases_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_draw_load_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_memory_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
    }

    @Test
    fun performanceMonitorOverlayRendersDashForNullGpuDurationOnActiveFrames() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(
                        fps = 60,
                        targetFps = 60,
                        frameTimeMs = 16.6f,
                        p50FrameMs = 16.5f,
                        p95FrameMs = 17.2f,
                        p99FrameMs = 18.0f,
                        cpuFrameMs = 5.4f,
                        gpuFrameMs = 0f,
                        frameSampleCount = 60,
                        gpuDurationMeanMs = null,
                    ),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 220.dp,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("5.4", substring = true)
            .assertTextContains("GPU: —", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
    }

    @Test
    fun performanceMonitorOverlayCollapsibleAssetAndNetworkSectionsExpandLiveTelemetry() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 260.dp,
                    assetTelemetry = AssetPipelineTelemetry(
                        textures = AssetFetcherTelemetry(
                            ramHits = 80,
                            diskHits = 10,
                            misses = 10,
                            coalescedJoins = 6,
                            httpErrors = 1,
                            activeHttpRequests = 2,
                            decodeCount = 10,
                            decodeAvgMs = 4.5f,
                            decodeMaxMs = 11.0f,
                            decodeLastMs = 3.0f,
                            httpFetchCount = 6,
                            httpFetchAvgMs = 38.4f,
                            httpFetchMaxMs = 64.0f,
                            httpFetchLastMs = 29.0f,
                        ),
                        meshes = AssetFetcherTelemetry(
                            ramHits = 20,
                            diskHits = 5,
                            misses = 5,
                            decodeCount = 5,
                            decodeAvgMs = 2.2f,
                            decodeMaxMs = 5.0f,
                            decodeLastMs = 2.0f,
                            httpFetchCount = 3,
                            httpFetchAvgMs = 19.5f,
                            httpFetchMaxMs = 31.0f,
                            httpFetchLastMs = 15.0f,
                        ),
                        materials = AssetFetcherTelemetry(
                            ramHits = 10,
                            decodeCount = 3,
                            decodeAvgMs = 0.8f,
                            decodeMaxMs = 1.2f,
                            decodeLastMs = 0.7f,
                            httpFetchCount = 2,
                            httpFetchAvgMs = 12.1f,
                            httpFetchMaxMs = 14.0f,
                            httpFetchLastMs = 10.2f,
                        ),
                        sculpts = AssetFetcherTelemetry(
                            coalescedJoins = 3,
                            httpFetchCount = 4,
                            httpFetchAvgMs = 15.7f,
                            httpFetchMaxMs = 22.0f,
                            httpFetchLastMs = 13.0f,
                        ),
                    ),
                    streamerStats = TextureStreamerTelemetry(
                        queuedCount = 7,
                        activeCount = 2,
                        readyForGpuCount = 14,
                        readyForGpuBytes = 4L * 1024L * 1024L,
                        failedStreams = 1,
                        asyncStreamsCompleted = 42,
                    ),
                    networkTelemetry = NetworkTelemetry(
                        udpInKbps = 128.4f,
                        udpOutKbps = 24.6f,
                        packetsSent = 500,
                        packetsReceived = 800,
                        packetsResent = 4,
                        packetsLost = 1,
                        packetLossRatio = 0.002f,
                        windowPacketLossRatio = 0.015f,
                        bytesOut = 50_000,
                        bytesIn = 240_000,
                        pingRttMs = 48,
                        eventQueuePollCount = 12,
                        eventQueueLastPollMs = 140,
                        eventQueueAvgPollMs = 185.5f,
                        eventQueueMaxPollMs = 420,
                    ),
                    simTelemetry = SimTelemetry(
                        timeDilation = 0.99f,
                        simFps = 44.8f,
                        physicsFps = 45.0f,
                        activeAgents = 18,
                        activeScripts = 320,
                        pingRttMs = 48,
                        updatedAtMs = 1_735_000_000_000L,
                        frameTimeMs = 22.1f,
                        netTimeMs = 1.3f,
                        physicsTimeMs = 3.4f,
                        scriptsTimeMs = 9.2f,
                        agentTimeMs = 2.4f,
                        imageTimeMs = 0.7f,
                        simObjects = 4_250,
                        activeObjects = 188,
                        spareTimeMs = 12.6f,
                        sleepTimeMs = 3.1f,
                        scriptIps = 15_200f,
                        inPps = 210.4f,
                        outPps = 540.8f,
                    ),
                )
            }
        }

        // Both sections start collapsed by default with >= 48dp touch targets.
        val assetToggle = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle")
        val _ = assetToggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_perf_overlay_asset_section").assertDoesNotExist()

        val networkToggle = composeRule.onNodeWithTag("world_perf_overlay_network_toggle")
        val _ = networkToggle.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_perf_overlay_network_section").assertDoesNotExist()

        // Expand Asset Pipeline section and verify live telemetry rows.
        val _ = assetToggle.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_section").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_decode_row")
            .assertIsDisplayed()
            .assertTextContains("4.5", substring = true)
            .assertTextContains("2.2", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_http_row")
            .assertIsDisplayed()
            .assertTextContains("38.4", substring = true)
            .assertTextContains("19.5", substring = true)
            .assertTextContains("12.1", substring = true)
            .assertTextContains("15.7", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_cache_row")
            .assertIsDisplayed()
            .assertTextContains("15", substring = true)
            .assertTextContains("9", substring = true)
            .assertTextContains("2", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_streamer_row")
            .assertIsDisplayed()
            .assertTextContains("7", substring = true)
            .assertTextContains("14", substring = true)
            .assertTextContains("4.0", substring = true)

        // Expand Network & Simulator section and verify live telemetry rows.
        val _ = networkToggle.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_section")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_udp_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("128.4", substring = true)
            .assertTextContains("24.6", substring = true)
            .assertTextContains("1.5%", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_eq_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("48", substring = true)
            .assertTextContains("140", substring = true)
            .assertTextContains("420", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("44.8", substring = true)
            .assertTextContains("0.99", substring = true)
            .assertTextContains("18", substring = true)
            .assertTextContains("320", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_times_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("22.1", substring = true)
            .assertTextContains("1.3", substring = true)
            .assertTextContains("3.4", substring = true)
            .assertTextContains("9.2", substring = true)
            .assertTextContains("2.4", substring = true)
            .assertTextContains("0.7", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_objects_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("4,250", substring = true)
            .assertTextContains("188", substring = true)
            .assertTextContains("12.6", substring = true)
            .assertTextContains("3.1", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_rates_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("15,200", substring = true)
            .assertTextContains("210.4", substring = true)
            .assertTextContains("540.8", substring = true)
    }

    @Test
    fun performanceMonitorOverlayAssetAndNetworkSectionsFallbackToEmDashWhenUnmeasured() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 260.dp,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performClick()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_decode_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_cache_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_streamer_row")
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_udp_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_eq_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_evictions_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_times_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_objects_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_rates_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
    }

    @Test
    fun performanceMonitorOverlaySurfacesThermalGovernorSimTimesSculptAndVramEvictions() {
        val thermal = ThermalGovernorTelemetry(
            budgetTier = "REDUCED",
            emaFrameTimeMs = 19.4f,
            targetFrameTimeMs = 16.7f,
            thermalPressure = "MODERATE",
            thermalHeadroom = 0.72f,
            thermalHeadroomTier = "WARM",
            effectiveBatterySaver = true,
            androidGameMode = "BATTERY",
            preferPowerEfficiency = true,
            gpuOverloaded = false,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(
                        fps = 52,
                        targetFps = 60,
                        frameTimeMs = 19.2f,
                        gpuTextureEvictions = 17L,
                        gpuTextureEvictedBytes = 12L * 1024L * 1024L,
                        thermalGovernor = thermal,
                    ),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = true,
                    onDisableOverlay = {},
                    maxWidth = 340.dp,
                    assetTelemetry = AssetPipelineTelemetry(
                        sculpts = AssetFetcherTelemetry(
                            decodeCount = 5L,
                            decodeAvgMs = 3.4f,
                            decodeMaxMs = 6.1f,
                        ),
                    ),
                    networkTelemetry = NetworkTelemetry(
                        eventQueuePollCount = 12L,
                        eventQueueLastPollMs = 90L,
                        eventQueueAvgPollMs = 110f,
                        eventQueueMaxPollMs = 240L,
                        eventQueueIdleTimeouts = 4L,
                    ),
                    simTelemetry = SimTelemetry(
                        simFps = 45.0f,
                        timeDilation = 1.0f,
                        updatedAtMs = 1_000L,
                        frameTimeMs = 22.1f,
                        netTimeMs = 1.4f,
                        physicsTimeMs = 3.6f,
                        scriptsTimeMs = 9.8f,
                        agentTimeMs = 2.5f,
                        imageTimeMs = 0.7f,
                    ),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("REDUCED", substring = true)
            .assertTextContains("MODERATE", substring = true)
            .assertTextContains("WARM", substring = true)
            .assertTextContains("BATTERY", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_evictions_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("3.4", substring = true)
            .assertTextContains("17", substring = true)
            .assertTextContains("12.0", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_eq_idle_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("4", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_sim_times_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("22.1", substring = true)
            .assertTextContains("1.4", substring = true)
            .assertTextContains("3.6", substring = true)
            .assertTextContains("9.8", substring = true)
            .assertTextContains("2.5", substring = true)
            .assertTextContains("0.7", substring = true)
    }

    @Test
    fun mcpHudKillSwitchChipAndApprovalCardMeet48DpTargetsAndWireActions() {
        var killClicks = 0
        var extendedId: String? = null
        var decisionChoice: McpApprovalChoice? = null
        val now = System.currentTimeMillis()
        val pending = McpPendingApproval(
            id = "req-1",
            clientName = "TestAgent",
            toolName = "teleport_region",
            toolTitle = "Teleport Region",
            category = McpToolCategory.NAVIGATION,
            argumentsSummary = "Region: Sandbox",
            createdAtMs = now,
            expiresAtMs = now + 60_000L,
            canApproveForSession = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    McpHudKillSwitchChip(
                        killSwitchEngaged = false,
                        pendingCount = 1,
                        onKillSwitch = { killClicks++ },
                        onOpenCenter = {},
                    )
                    McpApprovalOverlayCard(
                        pending = pending,
                        queueCount = 1,
                        onDecision = { _, choice -> decisionChoice = choice },
                        onKillSwitch = { killClicks++ },
                        onExtend = { id -> extendedId = id },
                    )
                }
            }
        }

        val killChip = composeRule.onNodeWithTag("world_mcp_kill_switch_chip")
        val _ = killChip.assertIsDisplayed()
        val _ = killChip.assertHeightIsAtLeast(48.dp)
        val _ = killChip.performClick()

        val _ = composeRule.onNodeWithTag("mcp_approval_card").assertIsDisplayed()
        val extendBtn = composeRule.onNodeWithTag("mcp_extend_button")
        val _ = extendBtn.assertHeightIsAtLeast(48.dp)
        val _ = extendBtn.performClick()

        composeRule.waitForIdle()
        assertEquals(1, killClicks)
        assertEquals("req-1", extendedId)
        assertEquals(null, decisionChoice)
    }

    @Test
    fun worldChatBarAcceptsExternalFeedExpandedState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var expanded by mutableStateOf(false)
        val focusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = focusRequester,
                    onOpenFullChat = {},
                    feedExpanded = expanded,
                    onFeedExpandedChange = { expanded = it },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_bar").assertExists()
        composeRule.runOnUiThread { expanded = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_bar").assertExists()
    }

    @Test
    fun decoupledCameraResetPillEnforces48DpTouchTargetSemanticsAndResetCallback() {
        var camMode by mutableStateOf(CameraMode.ORBIT)
        var focusTarget by mutableStateOf<CameraFocusTarget?>(null)
        var resetClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DecoupledCameraResetPill(
                    camMode = camMode,
                    focusTarget = focusTarget,
                    onReset = {
                        resetClicks++
                        camMode = CameraMode.ORBIT
                        focusTarget = null
                    },
                )
            }
        }

        // Hidden in coupled ORBIT mode
        composeRule.onNodeWithTag("world_cam_reset_pill").assertDoesNotExist()

        // Shown in FREE_PAN with 48dp touch target and explicit semantics
        composeRule.runOnUiThread { camMode = CameraMode.FREE_PAN }
        composeRule.waitForIdle()
        val panPill = composeRule.onNodeWithTag("world_cam_reset_pill")
        val _ = panPill
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("Camera Pan · Reset")
            .assertContentDescriptionContains("Camera Pan · Reset", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Camera pan active"))

        // Shown in FOCUS with named target
        composeRule.runOnUiThread {
            camMode = CameraMode.FOCUS
            focusTarget = CameraFocusTarget(
                fallbackPosition = Vec3(128f, 128f, 24f),
                localId = 101L,
                displayName = "Maya Chen",
            )
        }
        composeRule.waitForIdle()
        val followPill = composeRule.onNodeWithTag("world_cam_reset_pill")
        val _ = followPill
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("Following Maya Chen · Reset")
            .assertContentDescriptionContains("Following Maya Chen · Reset", substring = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Following Maya Chen"))

        // Tapping pill invokes onReset and hides pill
        val _ = followPill.performClick()
        composeRule.waitForIdle()
        assertEquals(1, resetClicks)
        composeRule.onNodeWithTag("world_cam_reset_pill").assertDoesNotExist()

        // Shown in FOCUS without target name as Free Orbit
        composeRule.runOnUiThread {
            camMode = CameraMode.FOCUS
            focusTarget = null
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_cam_reset_pill")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("Free Orbit · Reset")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Free orbit active"))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactWorldChatBarPreserves180DpInputWidthAndProvidesOverflowTranslateAndSend() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val focusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(360.dp)
                        .padding(horizontal = 8.dp),
                ) {
                    WorldChatBar(
                        host = app.host,
                        focusRequester = focusRequester,
                        onOpenFullChat = {},
                        compactLayout = true,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val inputBounds = composeRule.onNodeWithTag("world_chat_input").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact WorldChatBar input width (${inputBounds.width}) must be >= 180.dp on 360.dp phone",
            inputBounds.width >= 180.dp,
        )

        // Preserve the two leading touch targets while reserving the input budget.
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_chat_range_toggle")
            .assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        // Secondary actions collapse into compact overflow menu with >= 48dp target
        val overflowToggle = composeRule.onNodeWithTag("world_chat_overflow_toggle")
        val _ = overflowToggle.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_chat_overflow_menu").assertIsDisplayed()
        val translateItem = composeRule.onNodeWithTag("world_chat_translate_toggle")
        val _ = translateItem.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()

        // Active outgoing translation banner remains visible in compact mode
        val _ = composeRule.onNodeWithTag("chat_outgoing_translation_preview").assertIsDisplayed()

        // Typing reveals the 48dp send button in the trailing slot
        composeRule.onNodeWithTag("world_chat_input").performTextInput("Hello world")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_send").assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val typedInputBounds = composeRule.onNodeWithTag("world_chat_input").getUnclippedBoundsInRoot()
        assertTrue("Compact input must retain >= 180.dp with send visible", typedInputBounds.width >= 180.dp)
    }

    @Test
    fun minimapCompactHeaderStacksCoordinatesAboveButtonsAt2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        WorldMinimapOverlay(
                            state = MiniMapState(visible = true),
                            selfPos = Vec3(256f, 256f, 25f),
                            selfId = null,
                            cameraYawRad = 0f,
                            nearbyAvatars = emptyList(),
                            rlvaCanShowMinimap = true,
                            rlvaCanShowLocation = true,
                            onTapWalk = { _, _ -> },
                            onLongPressTeleport = { _, _ -> },
                            onCycleZoom = {},
                            onToggleRotate = {},
                            onClose = {},
                            compact = true,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val coordsBounds = composeRule.onNodeWithTag("minimap_coords_label").getUnclippedBoundsInRoot()
        val menuBounds = composeRule.onNodeWithTag("minimap_menu_button").getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("minimap_close_button").getUnclippedBoundsInRoot()

        assertTrue(
            "Stacked coordinate label width (${coordsBounds.width}) must be >= 140.dp instead of crushed 56.dp",
            coordsBounds.width >= 140.dp,
        )
        assertTrue(
            "Coordinate label (${coordsBounds.bottom}) must sit above header buttons (${menuBounds.top})",
            coordsBounds.bottom <= menuBounds.top,
        )
        assertTrue("Close button must preserve >= 48.dp touch target", closeBounds.width >= 48.dp && closeBounds.height >= 48.dp)
    }

    @Test
    fun contextualFireButtonExpandsGracefullyAt2xFontScaleWithoutClipping() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContextualFireButton(
                        pressed = false,
                        onPressedChanged = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("world_fire_button").getUnclippedBoundsInRoot()
        assertTrue("Fire button width (${bounds.width}) must be >= 64.dp", bounds.width >= 64.dp)
        assertTrue("Fire button height (${bounds.height}) must be >= 64.dp", bounds.height >= 64.dp)
    }

    @Test
    fun themedFlowActionRowWrapsButtonsOntoMultipleLinesAt320DpWidthAnd2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ThemedFlowActionRow {
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.defaultMinSize(minWidth = 120.dp, minHeight = 48.dp).testTag("flow_btn_1"),
                            ) { Text("Owner Profile") }
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.defaultMinSize(minWidth = 120.dp, minHeight = 48.dp).testTag("flow_btn_2"),
                            ) { Text("Activate Tag") }
                            ThemedButton(
                                onClick = {},
                                modifier = Modifier.defaultMinSize(minWidth = 120.dp, minHeight = 48.dp).testTag("flow_btn_3"),
                            ) { Text("Group Chat") }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val btn1 = composeRule.onNodeWithTag("flow_btn_1").getUnclippedBoundsInRoot()
        val btn3 = composeRule.onNodeWithTag("flow_btn_3").getUnclippedBoundsInRoot()
        assertTrue("Button 1 right (${btn1.right}) must stay within 320.dp", btn1.right <= 320.dp)
        assertTrue("Button 3 right (${btn3.right}) must stay within 320.dp", btn3.right <= 320.dp)
        assertTrue(
            "Third button (${btn3.top}) must wrap onto a subsequent line below first button (${btn1.bottom})",
            btn3.top >= btn1.bottom,
        )
    }

    @Test
    fun worldModeBannersWrapActionsWithin320DpWidthAt2xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.width(320.dp)) {
                        HudAdjustModeBanner(
                            activeHudLabel = "Long HUD Attachment Name",
                            hudScalePercent = 125,
                            onReset = {},
                            onDone = {},
                        )
                        DiagnosticPickModeBanner(
                            onInspectReticle = {},
                            onCancel = {},
                        )
                        RenderFallbackModeBanner(
                            fallbackMessage = "Vulkan device unavailable; running OpenGL ES 3.2 fallback.",
                            onOpenSettings = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        for (tag in listOf(
            "world_hud_adjust_bar",
            "world_hud_adjust_reset",
            "world_hud_adjust_done",
            "world_diagnostic_pick_banner",
            "world_diagnostic_pick_reticle",
            "world_diagnostic_pick_cancel",
            "render_fallback_banner",
            "render_fallback_settings_button",
            "render_fallback_dismiss_button",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue("$tag right (${bounds.right}) must stay within 320.dp", bounds.right <= 320.dp)
        }
    }

    @Test
    fun hudAdjustModeBannerUsesMediumShapeAndKeepsControlsUnclippedUnderM3Expressive() {
        var fontScale by mutableFloatStateOf(1.0f)
        var expectedMediumShape: Shape? = null
        var pillButtonShape: Shape? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    expectedMediumShape = MaterialTheme.shapes.medium
                    pillButtonShape = LocalLinkpointLook.current.buttonShape
                    Column(modifier = Modifier.width(320.dp)) {
                        HudAdjustModeBanner(
                            activeHudLabel = "Long HUD Attachment Name",
                            hudScalePercent = 125,
                            onReset = {},
                            onDone = {},
                        )
                    }
                }
            }
        }

        val mediumShape = requireNotNull(expectedMediumShape) as RoundedCornerShape
        val buttonShape = requireNotNull(pillButtonShape)
        assertEquals(RoundedCornerShape(16.dp), mediumShape)
        assertNotEquals(buttonShape, mediumShape)

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread { fontScale = scale }
            composeRule.waitForIdle()

            val bannerNode = composeRule.onNodeWithTag("world_hud_adjust_bar").fetchSemanticsNode()
            val appliedShapes = collectNodeShapes(bannerNode.layoutInfo)
            assertTrue(
                "world_hud_adjust_bar at ${scale}x font scale must apply MaterialTheme.shapes.medium ($mediumShape), found $appliedShapes",
                appliedShapes.contains(mediumShape),
            )
            assertFalse(
                "world_hud_adjust_bar at ${scale}x font scale must not apply capsule buttonShape ($buttonShape), found $appliedShapes",
                appliedShapes.contains(buttonShape),
            )

            val bannerBounds = composeRule.onNodeWithTag("world_hud_adjust_bar").getUnclippedBoundsInRoot()
            val cornerRadiusDp = 16.dp
            for (tag in listOf(
                "world_hud_scale_badge",
                "world_hud_adjust_reset",
                "world_hud_adjust_done",
            )) {
                val childBounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$tag left (${childBounds.left}) must be >= banner left (${bannerBounds.left}) at ${scale}x",
                    childBounds.left >= bannerBounds.left,
                )
                assertTrue(
                    "$tag right (${childBounds.right}) must be <= banner right (${bannerBounds.right}) at ${scale}x",
                    childBounds.right <= bannerBounds.right,
                )
                assertTrue(
                    "$tag top (${childBounds.top}) must be >= banner top (${bannerBounds.top}) at ${scale}x",
                    childBounds.top >= bannerBounds.top,
                )
                assertTrue(
                    "$tag bottom (${childBounds.bottom}) must be <= banner bottom (${bannerBounds.bottom}) at ${scale}x",
                    childBounds.bottom <= bannerBounds.bottom,
                )

                val topVerticalInset = (childBounds.top - bannerBounds.top).value.coerceAtLeast(0f)
                val bottomVerticalInset = (bannerBounds.bottom - childBounds.bottom).value.coerceAtLeast(0f)
                val minVerticalInset = minOf(topVerticalInset, bottomVerticalInset)
                val radius = cornerRadiusDp.value
                val requiredHorizontalInset = if (minVerticalInset < radius) {
                    (radius - sqrt((minVerticalInset * (2f * radius - minVerticalInset)).toDouble())).toFloat()
                } else {
                    0f
                }
                val leftInset = (childBounds.left - bannerBounds.left).value
                val rightInset = (bannerBounds.right - childBounds.right).value
                assertTrue(
                    "$tag left inset (${leftInset}dp) must clear 16dp corner inset (${requiredHorizontalInset}dp) at ${scale}x",
                    leftInset >= requiredHorizontalInset,
                )
                assertTrue(
                    "$tag right inset (${rightInset}dp) must clear 16dp corner inset (${requiredHorizontalInset}dp) at ${scale}x",
                    rightInset >= requiredHorizontalInset,
                )
            }
        }
    }

    @Test
    fun renderStatsOverlayUsesMediumShapeAndClearsCornerInsetsUnderPillPacks() {
        val packs = listOf(
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.LCARS,
            LayoutPacks.ORBITAL,
            LayoutPacks.LIQUID_GLASS,
        )
        var activePack by mutableStateOf(packs.first())
        var fontScale by mutableFloatStateOf(1.0f)
        var expectedCardShape: Shape? = null
        var pillBadgeShape: Shape? = null
        var densityPx = 1f

        val statsFlow = MutableStateFlow(
            WorldStats(
                fps = 60,
                drawn = 42,
                objectsInRegion = 100,
                avatars = 5,
                particles = 12,
                meshesPending = 4,
                texturesPending = 7,
            ),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            densityPx = baseDensity.density
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    expectedCardShape = LocalLinkpointLook.current.cardShape
                    pillBadgeShape = LocalLinkpointLook.current.badgeShape
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        perfOverlayScale = HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
                    )
                }
            }
        }

        for (pack in packs) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    activePack = pack
                    fontScale = scale
                }
                composeRule.waitForIdle()

                val cardShape = requireNotNull(expectedCardShape) as RoundedCornerShape
                val badgeShape = requireNotNull(pillBadgeShape)
                assertNotEquals(badgeShape, cardShape)

                val overlayNode = composeRule
                    .onNodeWithTag("world_render_stats_overlay", useUnmergedTree = true)
                    .fetchSemanticsNode()
                val appliedShapes = collectNodeShapes(overlayNode.layoutInfo)
                assertTrue(
                    "world_render_stats_overlay (${pack.key} @ ${scale}x) must apply look.cardShape ($cardShape), found $appliedShapes",
                    appliedShapes.contains(cardShape),
                )
                assertFalse(
                    "world_render_stats_overlay (${pack.key} @ ${scale}x) must not apply pill badgeShape ($badgeShape), found $appliedShapes",
                    appliedShapes.contains(badgeShape),
                )

                val textNodes = collectTextDescendantNodes(overlayNode)
                assertEquals(
                    "Expected 3 telemetry lines when meshesPending > 0 (${pack.key} @ ${scale}x)",
                    3,
                    textNodes.size,
                )

                val overlayBounds = overlayNode.boundsInRoot
                val overlayLeftDp = overlayBounds.left / densityPx
                val overlayRightDp = overlayBounds.right / densityPx
                val overlayTopDp = overlayBounds.top / densityPx
                val overlayBottomDp = overlayBounds.bottom / densityPx
                val radius = pack.cornerMedium.value

                for ((index, textNode) in textNodes.withIndex()) {
                    val childBounds = textNode.boundsInRoot
                    val childLeftDp = childBounds.left / densityPx
                    val childRightDp = childBounds.right / densityPx
                    val childTopDp = childBounds.top / densityPx
                    val childBottomDp = childBounds.bottom / densityPx

                    assertTrue(
                        "Line $index left (${childLeftDp}dp) must be >= overlay left (${overlayLeftDp}dp) (${pack.key} @ ${scale}x)",
                        childLeftDp >= overlayLeftDp,
                    )
                    assertTrue(
                        "Line $index right (${childRightDp}dp) must be <= overlay right (${overlayRightDp}dp) (${pack.key} @ ${scale}x)",
                        childRightDp <= overlayRightDp,
                    )
                    assertTrue(
                        "Line $index top (${childTopDp}dp) must be >= overlay top (${overlayTopDp}dp) (${pack.key} @ ${scale}x)",
                        childTopDp >= overlayTopDp,
                    )
                    assertTrue(
                        "Line $index bottom (${childBottomDp}dp) must be <= overlay bottom (${overlayBottomDp}dp) (${pack.key} @ ${scale}x)",
                        childBottomDp <= overlayBottomDp,
                    )

                    val topVerticalInset = (childTopDp - overlayTopDp).coerceAtLeast(0f)
                    val bottomVerticalInset = (overlayBottomDp - childBottomDp).coerceAtLeast(0f)
                    val minVerticalInset = minOf(topVerticalInset, bottomVerticalInset)
                    val requiredHorizontalInset = if (minVerticalInset < radius) {
                        (radius - sqrt((minVerticalInset * (2f * radius - minVerticalInset)).toDouble())).toFloat()
                    } else {
                        0f
                    }
                    val leftInset = childLeftDp - overlayLeftDp
                    val rightInset = overlayRightDp - childRightDp
                    assertTrue(
                        "Line $index left inset (${leftInset}dp) must clear ${radius}dp corner inset (${requiredHorizontalInset}dp) (${pack.key} @ ${scale}x)",
                        leftInset >= requiredHorizontalInset,
                    )
                    assertTrue(
                        "Line $index right inset (${rightInset}dp) must clear ${radius}dp corner inset (${requiredHorizontalInset}dp) (${pack.key} @ ${scale}x)",
                        rightInset >= requiredHorizontalInset,
                    )
                }
            }
        }
    }

    private fun collectTextDescendantNodes(
        node: androidx.compose.ui.semantics.SemanticsNode,
    ): List<androidx.compose.ui.semantics.SemanticsNode> = buildList {
        fun visit(current: androidx.compose.ui.semantics.SemanticsNode) {
            if (SemanticsProperties.Text in current.config) {
                add(current)
            }
            current.children.forEach(::visit)
        }
        node.children.forEach(::visit)
    }

    private fun collectNodeShapes(layoutInfo: LayoutInfo): List<Shape> = buildList {
        layoutInfo.getModifierInfo().forEach { info ->
            val mod = info.modifier
            var clazz: Class<*>? = mod.javaClass
            while (clazz != null && clazz != Any::class.java) {
                clazz.declaredFields
                    .filter { field -> field.name == "shape" && Shape::class.java.isAssignableFrom(field.type) }
                    .forEach { field ->
                        field.isAccessible = true
                        (field.get(mod) as? Shape)?.let(::add)
                    }
                clazz = clazz.superclass
            }
        }
    }

    @Test
    fun projectedWorldLabelOverlayDefersEmptyStateToDrawAndHandlesLiveUpdatesAndThemeSwitch() {
        val labelsFlow = MutableStateFlow<List<ProjectedWorldLabel>>(emptyList())
        var visible by mutableStateOf(false)
        var allowAvatarNames by mutableStateOf(true)
        var palette by mutableStateOf(Palettes.byKey("ink"))

        composeRule.setContent {
            LinkpointTheme(palette = palette) {
                ProjectedWorldLabelOverlay(
                    labelsFlow = labelsFlow,
                    visible = visible,
                    allowAvatarNames = allowAvatarNames,
                )
            }
        }

        // Hidden when visible == false.
        composeRule.onNodeWithTag("world_projected_label_overlay").assertDoesNotExist()

        // Canvas remains mounted even when labelsFlow is empty (empty check deferred to draw phase).
        composeRule.runOnUiThread { visible = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        // Emit avatar nameplate + overhead chat bubble + hover text (including low-alpha and zero-alpha hover text).
        labelsFlow.value = listOf(
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                text = "Maya Chen",
                secondaryText = "8.4 m",
                screenX = 240f,
                screenY = 320f,
                distanceMeters = 8.4f,
            ),
            ProjectedWorldLabel(
                localId = 1L,
                kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                text = "Meet by the fountain after the live set!",
                screenX = 240f,
                screenY = 270f,
                distanceMeters = 8.4f,
                alpha = 0.85f,
            ),
            ProjectedWorldLabel(
                localId = 2L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Welcome to Linkpoint",
                screenX = 480f,
                screenY = 400f,
                distanceMeters = 5.0f,
                textColorArgb = 0x20FFC640,
            ),
            ProjectedWorldLabel(
                localId = 3L,
                kind = ProjectedWorldLabelKind.HOVER_TEXT,
                text = "Hidden script text",
                screenX = 500f,
                screenY = 420f,
                distanceMeters = 6.0f,
                textColorArgb = 0x00FFFFFF,
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()

        // Simulate 30 Hz coordinate update, theme switch, and avatar nameplate toggle.
        labelsFlow.value = labelsFlow.value.map { it.copy(screenX = it.screenX + 2f, screenY = it.screenY - 1f) }
        composeRule.runOnUiThread {
            palette = Palettes.byKey("retro_os")
            allowAvatarNames = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertExists()
    }

    @Test
    fun wornHudPanelShowsFrontIndicatorAnd48DpFrontButtonForCoveredVisibleHuds() {
        val hudAlpha = HudOption(
            localId = 101L,
            pointId = 31,
            pointName = "HUD Center",
            label = "Alpha HUD",
        )
        val hudBeta = HudOption(
            localId = 102L,
            pointId = 32,
            pointName = "HUD Top",
            label = "Beta HUD",
        )
        val hudHidden = HudOption(
            localId = 103L,
            pointId = 33,
            pointName = "HUD Bottom",
            label = "Hidden HUD",
        )
        var visibleHudIds by mutableStateOf(listOf(101L, 102L))
        var canShowHuds by mutableStateOf(true)
        val promotedIds = mutableListOf<Long>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = listOf(hudAlpha, hudBeta, hudHidden),
                    visibleHudIds = visibleHudIds,
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1000,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    canShowHuds = canShowHuds,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onBringHudToFront = { option ->
                        promotedIds += option.localId
                        visibleHudIds = visibleHudIds.filterNot { it == option.localId } + option.localId
                    },
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onReattachHud = {},
                    onClose = {},
                )
            }
        }

        // Alpha (background visible) shows 48dp Front button; Beta (front-most) shows Front badge in metadata; Hidden shows neither.
        val alphaFrontBtn = composeRule.onNodeWithTag("world_hud_front_101")
        val _ = alphaFrontBtn
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionContains("Bring Alpha HUD to front", substring = true)
        composeRule.onNodeWithTag("world_hud_front_102").assertDoesNotExist()
        composeRule.onNodeWithTag("world_hud_front_103").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("world_hud_meta_102")
            .performScrollTo()
            .assertTextContains("Front", substring = true)

        // Tapping Front on Alpha promotes Alpha to front and swaps the Front button to Beta.
        val _ = alphaFrontBtn.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(101L), promotedIds)
        composeRule.onNodeWithTag("world_hud_front_101").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_hud_front_102")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
        val _ = composeRule.onNodeWithTag("world_hud_meta_101")
            .performScrollTo()
            .assertTextContains("Front", substring = true)

        // When only one HUD is visible, no Front button is rendered.
        composeRule.runOnUiThread { visibleHudIds = listOf(101L) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_front_101").assertDoesNotExist()
        composeRule.onNodeWithTag("world_hud_front_102").assertDoesNotExist()

        // When RLVa disables HUD visibility (canShowHuds = false), no Front button is rendered.
        composeRule.runOnUiThread {
            visibleHudIds = listOf(101L, 102L)
            canShowHuds = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_front_101").assertDoesNotExist()
        composeRule.onNodeWithTag("world_hud_front_102").assertDoesNotExist()
    }

    @Test
    fun alwaysRunToggleButtonSeparatesOfflineDisabledFromRlvaLockBadgeAndSemantics() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        var isConnected by mutableStateOf(false)
        var rlvaCanAlwaysRun by mutableStateOf(true)
        var alwaysRun by mutableStateOf(false)
        var toggles = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlwaysRunToggleButton(
                    alwaysRun = alwaysRun,
                    enabled = isConnected && rlvaCanAlwaysRun,
                    rlvaLocked = !rlvaCanAlwaysRun,
                    onToggle = {
                        toggles++
                        alwaysRun = !alwaysRun
                    },
                )
            }
        }

        // Offline + RLVa allowed: disabled, no RLVa lock badge, non-locked semantics, taps ignored.
        val toggleNode = composeRule.onNodeWithTag("world_always_run_toggle")
        val _ = toggleNode
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    ctx.getString(FeatureWorldToolsR.string.world_always_run_state_off),
                ),
            )
            .assertContentDescriptionContains(ctx.getString(FeatureWorldToolsR.string.world_always_run_off_cd))
        composeRule.onNodeWithTag("world_always_run_rlva_lock_badge").assertDoesNotExist()
        val _ = toggleNode.performClick()
        composeRule.waitForIdle()
        assertEquals(0, toggles)

        // Connected + RLVa allowed: enabled, no lock badge, taps invoke onToggle.
        composeRule.runOnUiThread { isConnected = true }
        composeRule.waitForIdle()
        val _ = toggleNode.assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggles)
        assertTrue(alwaysRun)
        composeRule.onNodeWithTag("world_always_run_rlva_lock_badge").assertDoesNotExist()
        val _ = toggleNode
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    ctx.getString(FeatureWorldToolsR.string.world_always_run_state_on),
                ),
            )
            .assertContentDescriptionContains(ctx.getString(FeatureWorldToolsR.string.world_always_run_on_cd))

        // Connected + RLVa locked: disabled, lock badge displayed, locked semantics.
        composeRule.runOnUiThread { rlvaCanAlwaysRun = false }
        composeRule.waitForIdle()
        val _ = toggleNode
            .assertIsNotEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    ctx.getString(FeatureWorldToolsR.string.world_always_run_state_locked),
                ),
            )
            .assertContentDescriptionContains(ctx.getString(FeatureWorldToolsR.string.world_always_run_locked_cd))
        val _ = composeRule.onNodeWithTag("world_always_run_rlva_lock_badge").assertIsDisplayed()
        val _ = toggleNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, toggles)

        // Offline + RLVa locked: still shows lock badge and locked semantics while disabled.
        composeRule.runOnUiThread { isConnected = false }
        composeRule.waitForIdle()
        val _ = toggleNode
            .assertIsNotEnabled()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.StateDescription,
                    ctx.getString(FeatureWorldToolsR.string.world_always_run_state_locked),
                ),
            )
        val _ = composeRule.onNodeWithTag("world_always_run_rlva_lock_badge").assertIsDisplayed()
    }

    @Test
    fun orbitalHudChipsAndMinimapCalloutRenderWithFrostedBackdropAndGlassFallback() {
        var glassEnabled by mutableStateOf(true)
        var inactiveClicks = 0
        var activeClicks = 0
        var disabledClicks = 0
        var walkClicks = 0
        val residentId = UUID.randomUUID()
        val resident = NearbyAvatar(
            id = residentId,
            name = "Aria Linden",
            x = 138,
            y = 128,
            z = 45,
            distance = 10.0,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.ORBITAL,
                glassEffectsEnabled = glassEnabled,
            ) {
                Column {
                    ThemedHudChip(
                        label = "Camera",
                        active = false,
                        enabled = true,
                        onClick = { inactiveClicks++ },
                        modifier = Modifier.testTag("orbital_inactive_chip"),
                    )
                    ThemedHudChip(
                        label = "Voice",
                        active = true,
                        enabled = true,
                        onClick = { activeClicks++ },
                        modifier = Modifier.testTag("orbital_active_chip"),
                    )
                    ThemedHudChip(
                        label = "Disabled",
                        active = false,
                        enabled = false,
                        onClick = { disabledClicks++ },
                        modifier = Modifier.testTag("orbital_disabled_chip"),
                    )
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = listOf(resident),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        rlvaCanShowNames = true,
                        onTapWalk = { _, _ -> walkClicks++ },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                    )
                }
            }
        }

        fun assertOrbitalChipsAndCallout(expectedClicks: Int) {
            val inactiveChip = composeRule.onNodeWithTag("orbital_inactive_chip")
            val activeChip = composeRule.onNodeWithTag("orbital_active_chip")
            val disabledChip = composeRule.onNodeWithTag("orbital_disabled_chip")

            val _ = inactiveChip
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            val _ = activeChip
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            val _ = disabledChip
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(expectedClicks, inactiveClicks)
            assertEquals(expectedClicks, activeClicks)
            assertEquals(0, disabledClicks)

            val actions = composeRule.onNodeWithTag("minimap_canvas")
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
            val inspect = actions.first { it.label == "Inspect Aria Linden" }
            composeRule.runOnUiThread {
                val _ = inspect.action()
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("minimap_resident_callout").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("minimap_callout_walk_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("minimap_callout_dismiss_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("minimap_resident_callout").assertDoesNotExist()
        }

        // Verify under Orbital HUD with glass effects enabled.
        assertOrbitalChipsAndCallout(expectedClicks = 1)

        // Verify clean fallback when LocalGlassEffectsEnabled = false.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        assertOrbitalChipsAndCallout(expectedClicks = 2)
        assertEquals(0, walkClicks)
    }

    @Test
    fun glesWorldRenderer1HzStatsPopulatesAllThermalGovernorFieldsAndRendersLiveOverlay() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rawPrefs = app.getSharedPreferences("gles_thermal_stats_test_prefs", android.content.Context.MODE_PRIVATE)
        val _ = rawPrefs.edit().clear().commit()
        val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = SecretStore(rawPrefs, alias = "gles_thermal_stats_test_key") { key }
        val prefs = Prefs(sp = rawPrefs, secrets = store)
        prefs.mcpEnabled = false
        val host = ViewerHost(app, prefs)
        val powerMonitor = DevicePowerDisplayMonitor(app)
        powerMonitor.setThermalOverrideForTesting(
            DevicePowerDisplayMonitor.ThermalSensorOverride(
                thermalHeadroom = 0.85f,
                thermalThrottling = false,
                isSevereThermal = false,
            ),
        )
        val framePacing = SharedFramePacingCoordinator()
        val frameTelemetry = FramePacingTelemetry(windowSize = 32)
        val nowNanos = 2_000_000_000L
        frameTelemetry.recordRenderLoopFrame(
            frameDurationNanos = 18_000_000L,
            deadlineMissed = false,
            syncNanos = 2_000_000L,
            avatarSkinNanos = 1_500_000L,
            uiNanos = 800_000L,
            swapNanos = 3_000_000L,
            drawCalls = 120,
            triangleCount = 45_000,
            textureBytes = 16L * 1024L * 1024L,
            geometryBytes = 4L * 1024L * 1024L,
            shadowBufferBytes = 2L * 1024L * 1024L,
            cpuWorkNanos = 6_000_000L,
            gpuWaitNanos = 4_500_000L,
        )
        frameTelemetry.recordFrameMetricsSample(
            totalDurationNanos = 10_000_000L,
            uiToSwapNanos = 6_500_000L,
            jank = false,
            sampleTimestampNanos = nowNanos,
            cpuDurationNanos = 3_000_000L,
            gpuDurationNanos = 4_000_000L,
        )

        val stats = buildGles1HzWorldStats(
            currentStats = WorldStats(),
            frameCount = 55,
            avgFrameMs = 18.1f,
            nowNanos = nowNanos,
            engineLabel = "GLES 3.0",
            effectiveBatterySaver = false,
            maxRenderScalePercent = 100,
            vsyncStatus = "Adapt 60Hz",
            targetFps = 60,
            frameTelemetry = frameTelemetry,
            framePacing = framePacing,
            powerState = powerMonitor.telemetry.value.powerState,
            session = host.session,
            textureFetcher = host.textures,
        )

        val gov = stats.thermalGovernor
        assertNotNull("Expected GlesWorldRenderer 1 Hz update to populate thermalGovernor", gov)
        assertEquals(1, stats.gpuDurationSampleCount)
        assertNotNull("Expected GlesWorldRenderer 1 Hz update to populate uiFrameTelemetry", stats.uiFrameTelemetry)
        assertNotNull("Expected budgetTier on WorldStats", stats.budgetTier)
        assertNotNull("Expected thermalPressure on WorldStats", stats.thermalPressure)
        assertEquals(0.85f, stats.thermalHeadroom ?: -1f, 0.01f)
        assertNotNull("Expected thermalHeadroomTier on WorldStats", stats.thermalHeadroomTier)
        assertNotNull("Expected androidGameMode on WorldStats", stats.androidGameMode)
        assertNotNull("Expected gpuOverloaded on WorldStats", stats.gpuOverloaded)
        assertEquals(gov!!.budgetTier, stats.budgetTier)
        assertEquals(gov.thermalPressure, stats.thermalPressure)
        assertEquals(gov.thermalHeadroom, stats.thermalHeadroom)
        assertEquals(gov.thermalHeadroomTier, stats.thermalHeadroomTier)
        assertEquals(gov.androidGameMode, stats.androidGameMode)
        assertEquals(gov.gpuOverloaded, stats.gpuOverloaded)
        assertEquals(gov.preferPowerEfficiency, stats.preferPowerEfficiency)
        assertEquals(gov.emaFrameTimeMs, stats.emaFrameTimeMs, 1e-4f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = stats,
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 320.dp,
                )
            }
        }

        val thermalRow = composeRule.onNodeWithTag("world_perf_overlay_thermal_row")
            .assertIsDisplayed()
            .assertTextContains(gov.budgetTier, substring = true)
            .assertTextContains(gov.thermalPressure, substring = true)
            .assertTextContains("0.85", substring = true)
            .assertTextContains(gov.androidGameMode, substring = true)
        val renderedText = thermalRow.fetchSemanticsNode().config[SemanticsProperties.Text]
            .joinToString("") { it.text }
        assertFalse(
            "Expected live thermal overlay row without blank em-dash placeholders, got: $renderedText",
            renderedText.contains("—"),
        )
    }

    @Test
    fun metroViewportOverlaysRenderRenderStatsHudSurfaceAndToolPanelWithOverlayTokens() {
        var resolvedBorderWidth: androidx.compose.ui.unit.Dp? = null
        var resolvedCardBorderPresent: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                val look = LocalLinkpointLook.current
                resolvedBorderWidth = look.viewportOverlayBorder?.width
                resolvedCardBorderPresent = look.cardBorder != null

                Column {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = MutableStateFlow(WorldStats(fps = 60, drawn = 42, objectsInRegion = 100)),
                        preloadTelemetryFlow = MutableStateFlow(PredictivePreloadTelemetry()),
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                    )
                    ThemedHudSurface(
                        modifier = Modifier.testTag("metro_hud_surface_sample"),
                    ) {
                        Text("HUD Sample")
                    }
                    ThemedToolPanel(
                        title = "Tools",
                        modifier = Modifier.testTag("metro_tool_panel_sample"),
                    ) {
                        Text("Panel Body")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_hud_surface_sample").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_tool_panel_sample").assertIsDisplayed()
        assertEquals(1.dp, resolvedBorderWidth)
        assertEquals(false, resolvedCardBorderPresent)
    }

    @Test
    fun worldHudOverlaysRenderAndHandleActionsUnderCyberpunkPackWithCanonicalPalettes() {
        val cyberpunkPalettes = listOf(
            Palettes.requireByKey("cyber_ice"),
            Palettes.requireByKey("vaporwave"),
        )
        var activePalette by mutableStateOf(cyberpunkPalettes.first())
        var zoomClicks = 0
        var rotateClicks = 0
        var closeClicks = 0
        var stopClicks = 0
        var alwaysRun by mutableStateOf(false)
        var alwaysRunToggles = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Column {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = { zoomClicks++ },
                        onToggleRotate = { rotateClicks++ },
                        onClose = { closeClicks++ },
                        compact = false,
                    )
                    WaypointAutopilotStrip(
                        selfPos = Vec3(128f, 128f, 25f),
                        waypoint = WaypointTarget(140f, 140f, 25f, "Cyber Plaza"),
                        autoPilotState = AutoPilotState.WalkingTo(
                            label = "Cyber Plaza",
                            targetX = 140f,
                            targetY = 140f,
                            targetZ = 25f,
                            distanceMeters = 17f,
                        ),
                        onStop = { stopClicks++ },
                    )
                    AlwaysRunToggleButton(
                        alwaysRun = alwaysRun,
                        enabled = true,
                        rlvaLocked = false,
                        onToggle = {
                            alwaysRunToggles++
                            alwaysRun = !alwaysRun
                        },
                    )
                }
            }
        }

        cyberpunkPalettes.forEachIndexed { index, palette ->
            composeRule.runOnUiThread { activePalette = palette }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("world_minimap_overlay")
                .assertIsDisplayed()
                .assertWidthIsEqualTo(196.dp)
            val _ = composeRule.onNodeWithTag("minimap_canvas").assertExists()

            val _ = composeRule.onNodeWithTag("minimap_close_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)
            val _ = composeRule.onNodeWithTag("minimap_zoom_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)
            val _ = composeRule.onNodeWithTag("minimap_rotate_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)

            val _ = composeRule.onNodeWithTag("world_autopilot_strip")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("autopilot_stop_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)

            val _ = composeRule.onNodeWithTag("world_always_run_toggle")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)

            composeRule.waitForIdle()
            val expectedCount = index + 1
            assertEquals("closeClicks mismatch for ${palette.key}", expectedCount, closeClicks)
            assertEquals("zoomClicks mismatch for ${palette.key}", expectedCount, zoomClicks)
            assertEquals("rotateClicks mismatch for ${palette.key}", expectedCount, rotateClicks)
            assertEquals("stopClicks mismatch for ${palette.key}", expectedCount, stopClicks)
            assertEquals("alwaysRunToggles mismatch for ${palette.key}", expectedCount, alwaysRunToggles)
        }
    }

    @Test
    fun performanceMonitorOverlayUnifiesWindowedLossCacheHitRateAndDisplaysRateMetrics() {
        val stats = WorldStats(
            fps = 60,
            targetFps = 60,
            frameTimeMs = 16.6f,
            packetLossRatio = 0.01f, // Stale/different fallback; networkTelemetry windowed loss should win
            textureCacheHitRate = 0.25f, // Stale fallback; assetTelemetry.textures.overallCacheHitRate should win
            j2kDecodeMegapixelsPerSec = 12.4f,
            j2kDecodeMegabytesPerSec = 36.8f,
        )
        val assetTelemetry = AssetPipelineTelemetry(
            textures = AssetFetcherTelemetry(
                ramHits = 15L,
                diskHits = 5L,
                misses = 5L,
                coalescedJoins = 4L,
                windowHttpErrorRate = 0.08f,
                windowHttpRequests = 25L,
                windowHttpErrors = 2L,
            ),
        )
        val networkTelemetry = NetworkTelemetry(
            packetsSent = 200L,
            packetsReceived = 190L,
            packetsResent = 20L,
            packetLossRatio = 0.10f, // Lifetime loss 10.0%
            windowPacketLossRatio = 0.035f, // Windowed loss 3.5%
            windowResendRate = 0.045f, // Windowed resend 4.5%
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = stats,
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    assetTelemetry = assetTelemetry,
                    networkTelemetry = networkTelemetry,
                    simTelemetry = SimTelemetry(
                        timeDilation = 1.0f,
                        simFps = 45.0f,
                        physicsFps = 45.0f,
                        activeAgents = 4,
                        activeScripts = 10,
                        pingRttMs = 42L,
                        updatedAtMs = 1_735_000_000_000L,
                    ),
                )
            }
        }

        // Summary strip should show windowed loss (3.5%, NOT lifetime 10.0%) and overall texture hit rate (80%).
        val _ = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
            .assertTextContains("3.5%", substring = true)
            .assertTextContains("80%", substring = true)

        // Expand Asset Pipeline section -> verify J2K MP/s, MB/s, and HTTP error rate row.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_rates_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("12.4", substring = true)
            .assertTextContains("36.8", substring = true)
            .assertTextContains("8.0%", substring = true)

        // Expand Network & Sim section -> verify UDP windowed resend rate row.
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_resend_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("4.5%", substring = true)
    }

    @Test
    fun wornHudPanelDetachAllButtonRespectsEnablementAndRequiresConfirmation() {
        val hudAlpha = HudOption(
            localId = 201L,
            pointId = AttachmentPoint.HUD_CENTER,
            pointName = "HUD Center",
            label = "Alpha HUD",
        )
        val hudBeta = HudOption(
            localId = 202L,
            pointId = AttachmentPoint.HUD_TOP_RIGHT,
            pointName = "HUD Top Right",
            label = "Beta HUD",
        )
        var wornHuds by mutableStateOf(listOf(hudAlpha, hudBeta))
        var canMutateAttachments by mutableStateOf(true)
        var detachAllClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WornHudPanel(
                    wornHuds = wornHuds,
                    visibleHudIds = wornHuds.map { it.localId },
                    detachedHuds = emptyList(),
                    viewportHeightPx = 1000,
                    hudScaleFor = { 1f },
                    canReattach = { false },
                    hasSharedMedia = { false },
                    statusMessage = null,
                    statusIsError = false,
                    canMutateAttachments = canMutateAttachments,
                    onShowAll = {},
                    onHideAll = {},
                    onOpenScaleAndPadding = {},
                    onToggleHudVisibility = {},
                    onOpenHudMedia = {},
                    onAdjustHud = {},
                    onDetachHud = {},
                    onDetachAllHuds = { detachAllClicks++ },
                    onReattachHud = {},
                    onClose = {},
                )
            }
        }

        val detachAllBtn = composeRule.onNodeWithTag("world_hud_detach_all")
        val _ = detachAllBtn
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Tapping Detach All opens confirmation dialog; Cancel dismisses without invoking callback.
        val _ = detachAllBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_detach_all_confirm")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("world_hud_detach_all_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0, detachAllClicks)
        composeRule.onNodeWithTag("world_hud_detach_all_confirm").assertDoesNotExist()

        // Confirming invokes onDetachAllHuds once and closes the dialog.
        val _ = detachAllBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_detach_all_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, detachAllClicks)
        composeRule.onNodeWithTag("world_hud_detach_all_confirm").assertDoesNotExist()

        // Disabled when attachment mutation is blocked or no HUDs are worn.
        composeRule.runOnUiThread { canMutateAttachments = false }
        composeRule.waitForIdle()
        val _ = detachAllBtn.assertIsNotEnabled()

        composeRule.runOnUiThread {
            canMutateAttachments = true
            wornHuds = emptyList()
        }
        composeRule.waitForIdle()
        val _ = detachAllBtn.assertIsNotEnabled()
    }

    @Test
    fun outfitsDetachAllDialogPreChecksHudToggleWhenOnlyHudsWornAndAllowsToggling() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000503")
        val selfUuid = UUID.fromString("00000000-0000-4000-8000-000000000504")
        val hudItemId = UUID.fromString("00000000-0000-4000-8000-000000000505")
        val hudLinkId = UUID.fromString("00000000-0000-4000-8000-000000000506")
        val bodyItemId = UUID.fromString("00000000-0000-4000-8000-000000000507")

        val stateField = ViewerSession::class.java.getDeclaredField("_state").apply { isAccessible = true }
        val invField = ViewerSession::class.java.getDeclaredField("_inventory").apply { isAccessible = true }
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler").apply { isAccessible = true }
        val reconciler = reconcilerField.get(host.session)
        val wornField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>

        @Suppress("UNCHECKED_CAST")
        val invFlow = invField.get(host.session) as MutableStateFlow<InventoryState>

        @Suppress("UNCHECKED_CAST")
        val wornFlow = wornField.get(reconciler) as MutableStateFlow<Set<UUID>>

        val prevState = stateFlow.value
        val prevInv = invFlow.value
        val prevAgent = agentField.get(host.session) as UUID?
        val prevWorn = wornFlow.value

        try {
            stateFlow.value = ConnectionState.CONNECTED
            agentField.set(host.session, selfUuid)
            invFlow.value = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                    cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                    myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                ),
                items = mapOf(
                    cofId to listOf(
                        InventoryItem(
                            id = hudLinkId,
                            parentId = cofId,
                            name = "AO HUD",
                            description = "",
                            assetType = InventoryActionLogic.ASSET_LINK,
                            invType = 6,
                            flags = 0,
                            assetId = hudItemId,
                        ),
                    ),
                ),
                loaded = setOf(rootId, cofId, myOutfitsId),
            )
            wornFlow.value = setOf(hudItemId)
            host.session.scene.clear()
            host.session.scene.putForTest(SimObject(localId = 100L, fullId = selfUuid, pcode = PCode.AVATAR))
            host.session.scene.putForTest(
                SimObject(
                    localId = 505L,
                    fullId = UUID.randomUUID(),
                    parentId = 100L,
                    pcode = PCode.PRIM,
                    attachItemId = hudItemId,
                    attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                ),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                            OutfitsAppearanceScreen(host = host)
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // When only HUDs are worn, Detach All is enabled and pre-checks the HUD toggle.
            val _ = composeRule.onNodeWithTag("outfits_detach_all_button")
                .assertIsDisplayed()
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            val hudToggle = composeRule.onNodeWithTag("outfits_detach_all_include_huds_checkbox")
            val _ = hudToggle
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsOn()

            // Unchecking toggles it off cleanly.
            val _ = hudToggle.performClick()
            composeRule.waitForIdle()
            val _ = hudToggle.assertIsOff()

            // Cancel dialog, add a body attachment, and re-open -> toggle defaults to unchecked.
            val _ = composeRule.onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString(app.getString(FeatureWorldToolsR.string.settings_cache_settings_cancel)))),
            ).performClick()
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                host.session.scene.putForTest(
                    SimObject(
                        localId = 506L,
                        fullId = UUID.randomUUID(),
                        parentId = 100L,
                        pcode = PCode.PRIM,
                        attachItemId = bodyItemId,
                        attachmentPoint = 2, // Skull
                    ),
                )
                wornFlow.value = setOf(hudItemId, bodyItemId)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("outfits_detach_all_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_detach_all_include_huds_checkbox")
                .assertIsDisplayed()
                .assertIsOff()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_detach_all_include_huds_checkbox").assertIsOn()
        } finally {
            host.session.scene.clear()
            stateFlow.value = prevState
            invFlow.value = prevInv
            agentField.set(host.session, prevAgent)
            wornFlow.value = prevWorn
        }
    }

    @Test
    fun performanceMonitorOverlayDisplaysArcSummaryAndHttpAssetBandwidthAndFallsBackToEmDash() {
        var arcSummary by mutableStateOf<app.linkpoint.core.diagnostics.AvatarComplexitySummary?>(
            app.linkpoint.core.diagnostics.AvatarComplexitySummary(
                nearbyAvatarCount = 4,
                totalNearbyArc = 420_000L,
                selfArc = 62_000,
                jellyDollCount = 1,
                overLimitCount = 2,
                maxComplexityLimit = 120_000,
                topHeaviestAvatars = listOf(
                    app.linkpoint.core.diagnostics.AvatarComplexityEntry(
                        avatarId = UUID.fromString("00000000-0000-0000-0000-000000000099"),
                        score = 185_000,
                        attachmentCount = 14,
                        triangleEstimate = 82_000,
                        isJellyDoll = true,
                        isOverLimit = true,
                    ),
                ),
            ),
        )
        var assetTelemetry by mutableStateOf<AssetPipelineTelemetry?>(
            AssetPipelineTelemetry(
                textures = AssetFetcherTelemetry(
                    httpFetchCount = 4L,
                    httpBytesIn = 256_000L,
                    httpInKbps = 204.8f,
                ),
                meshes = AssetFetcherTelemetry(
                    httpFetchCount = 2L,
                    httpBytesIn = 64_000L,
                    httpInKbps = 51.2f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 300.dp,
                    assetTelemetry = assetTelemetry,
                    avatarComplexity = arcSummary,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_arc_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("420,000", substring = true)
            .assertTextContains("62,000", substring = true)
            .assertTextContains("1", substring = true)
            .assertTextContains("2", substring = true)
            .assertTextContains("120,000", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_arc_top_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("185,000(J)", substring = true)
            .assertTextContains("14att/82.0k", substring = true)

        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_http_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("256.0", substring = true)

        // When ARC and asset HTTP data are absent, both rows display em-dash cleanly.
        composeRule.runOnUiThread {
            arcSummary = null
            assetTelemetry = null
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_arc_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
        composeRule.onNodeWithTag("world_perf_overlay_arc_top_row").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_network_http_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("—", substring = true)
    }

    @Test
    fun performanceMonitorOverlayQualifiesBothGpuFrameAndGpuTimeWithActiveBackendSource() {
        org.junit.Assert.assertEquals(
            "9.7 ms (wall)",
            formatGpuFrameText(
                gpuFrameMs = 9.7f,
                gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
            ),
        )
        org.junit.Assert.assertEquals(
            "9.7 ms (swap wall)",
            formatGpuFrameText(
                gpuFrameMs = 9.7f,
                gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK,
            ),
        )
        org.junit.Assert.assertEquals(
            "9.7 ms (GL)",
            formatGpuFrameText(
                gpuFrameMs = 9.7f,
                gpuDurationSource = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED,
            ),
        )
        org.junit.Assert.assertEquals("—", formatGpuFrameText(gpuFrameMs = 0f, gpuDurationSource = null))

        var source by mutableStateOf(
            app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAPCHAIN_COMPLETION_WALL_TIME,
        )
        var gpuDurationMeanMs by mutableStateOf<Float?>(8.4f)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(
                        fps = 60,
                        targetFps = 60,
                        frameTimeMs = 16.6f,
                        cpuFrameMs = 5.2f,
                        gpuFrameMs = 9.7f,
                        gpuDurationMeanMs = gpuDurationMeanMs,
                        gpuDurationSource = source,
                    ),
                    vramBudgetMb = 256,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                    maxWidth = 260.dp,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("8.4", substring = true)
            .assertTextContains("(wall)", substring = true)
        val simNetNode = composeRule.onNodeWithTag("world_perf_overlay_gpu_sim_net_j2k_row")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val simNetText = simNetNode.config[SemanticsProperties.Text].joinToString("") { it.text }
        assertFalse("GPU readout must not be duplicated in sim/net/j2k row: $simNetText", simNetText.contains("GPU:"))

        composeRule.runOnUiThread {
            source = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_GLES_EXT_TIMER_QUERY_GPU_ELAPSED
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("8.4", substring = true)
            .assertTextContains("(GL)", substring = true)

        composeRule.runOnUiThread {
            gpuDurationMeanMs = null
            source = app.linkpoint.core.diagnostics.FramePerformanceTelemetry.GPU_SOURCE_FILAMENT_SWAP_PHASE_WALL_FALLBACK
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_cpu_gpu_row")
            .assertIsDisplayed()
            .assertTextContains("9.7", substring = true)
            .assertTextContains("(swap wall)", substring = true)
    }

    @Test
    fun movementPadTogglesGateExplicitBordersUnderFrostedGlassAndPreserveStatesAcrossPacks() {
        assertFalse(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = false))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.GLOSS, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.BEVEL, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.AQUA_PORCELAIN, glassEnabled = true))
        assertTrue(shouldDrawHudIconButtonExplicitBorder(SurfaceTreatment.STANDARD, glassEnabled = true))

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var glassEnabled by mutableStateOf(true)
        var movementPadRevealed by mutableStateOf(false)
        val movementControlStyle = MovementControlStyle.JOYSTICK
        val horizontalMode = JoystickHorizontalMode.TURN
        var camMode by mutableStateOf(CameraMode.ORBIT)
        val alwaysRun = false
        var rlvaCanAlwaysRun by mutableStateOf(true)
        val fwdInteraction = MutableInteractionSource()
        val leftInteraction = MutableInteractionSource()
        val rightInteraction = MutableInteractionSource()
        val backInteraction = MutableInteractionSource()
        val bottomSlots = WorldHudBottomSlots(
            movementPadAlignment = androidx.compose.ui.Alignment.BottomStart,
            movementPadHorizontalAlignment = androidx.compose.ui.Alignment.Start,
            camFlyAlignment = androidx.compose.ui.Alignment.BottomEnd,
            camFlyHorizontalAlignment = androidx.compose.ui.Alignment.End,
            autoHideWhenIdle = true,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(width = 411.dp, height = 891.dp)) {
                        WorldMovementPadOverlay(
                            host = host,
                            isConnected = true,
                            bottomSlots = bottomSlots,
                            extraHudPadH = 0.dp,
                            trailingDrawerClearance = 0.dp,
                            hudBottomClearance = 0.dp,
                            hudEditLayoutMode = false,
                            inputEnabled = true,
                            hardwareInputEnabled = false,
                            chatMiniFeedExpanded = false,
                            movementPadRevealed = movementPadRevealed,
                            onMovementPadRevealedChange = { movementPadRevealed = it },
                            movementControlStyle = movementControlStyle,
                            camMode = camMode,
                            alwaysRun = alwaysRun,
                            rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                            hapticsEnabled = false,
                            joystickHorizontalMode = horizontalMode,
                            isNarrowActionStack = false,
                            isTabletViewport = true,
                            joystickDiameter = 128.dp,
                            dpadButtonSize = 48.dp,
                            movementButtonSize = 48.dp,
                            movementSpacing = 6.dp,
                            onTouchJoystickStateChange = {},
                            onPulseForwardStep = {},
                            onPulseTurnStep = {},
                            onPulseStrafeStep = {},
                            fwdInteraction = fwdInteraction,
                            leftInteraction = leftInteraction,
                            rightInteraction = rightInteraction,
                            backInteraction = backInteraction,
                            onSizeChanged = { _, _ -> },
                        )
                    }
                }
            }
        }

        val configurations = listOf(
            LayoutPacks.LIQUID_GLASS to true,
            LayoutPacks.LIQUID_GLASS to false,
            LayoutPacks.FRUTIGER_AERO to true,
            LayoutPacks.WIN95 to true,
            LayoutPacks.M3_EXPRESSIVE to true,
        )
        for ((pack, glass) in configurations) {
            composeRule.runOnUiThread {
                activePack = pack
                glassEnabled = glass
                movementPadRevealed = false
                camMode = CameraMode.ORBIT
                rlvaCanAlwaysRun = true
            }
            composeRule.waitForIdle()

            // Collapsed state shows world_movement_reveal_button with >= 48dp touch target and reveals pad on click.
            val _ = composeRule.onNodeWithTag("world_movement_reveal_button")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertTrue("Reveal button must reveal pad for ${pack.key} glass=$glass", movementPadRevealed)

            // Expanded state shows style, horizontal mode, and always-run toggles with >= 48dp targets.
            for (tag in listOf(
                "world_movement_style_toggle",
                "world_joystick_horizontal_mode_toggle",
                "world_always_run_toggle",
            )) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertIsEnabled()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }

        // Verify disabled states under frosted glass keep semantics and disabled state intact.
        composeRule.runOnUiThread {
            activePack = LayoutPacks.LIQUID_GLASS
            glassEnabled = true
            movementPadRevealed = true
            camMode = CameraMode.MOUSELOOK
            rlvaCanAlwaysRun = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_always_run_toggle").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_always_run_rlva_lock_badge").assertIsDisplayed()
    }

    @Test
    fun voiceCaptionsClearTwoRowWorldChatBarAcrossScalesAndAnchorFlushWhenChatHidden() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val focusRequester = FocusRequester()
        var clusterScale by mutableFloatStateOf(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE)
        var showChatBarContent by mutableStateOf(true)
        var chatChromeHeightPx by mutableIntStateOf(0)
        val captionState = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 1L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Alice",
                    text = "Testing live captions above two-row compact chat bar.",
                    timestampMs = 1_000L,
                    isFinal = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val density = LocalDensity.current
                val look = LocalLinkpointLook.current
                val barMinHeight = computeScaledTouchTargetDp(scale = clusterScale)
                val horizPad = look.densityTokens.textButtonHorizontalPadding
                val captionsLayout = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = 360.dp,
                    showChatBarContent = showChatBarContent,
                    measuredChatChromeHeightDp = with(density) { chatChromeHeightPx.toDp() },
                    chatBarMinHeight = barMinHeight,
                    voiceCaptionsScale = clusterScale,
                    inlineBottomRow = false,
                    horizontalEdgePaddingDp = horizPad,
                    estimateTwoRowCompactChatBar = shouldEstimateTwoRowCompactChatBar(
                        viewportWidthDp = 360.dp,
                        chatBarMaxWidth = 360.dp,
                        chatBarMinHeight = barMinHeight,
                        isCompactChatBar = true,
                        horizontalEdgePaddingDp = horizPad,
                        microSpacing = look.densityTokens.microSpacing,
                    ),
                    compactSpacing = look.densityTokens.compactSpacing,
                )
                Box(modifier = Modifier.size(width = 360.dp, height = 800.dp)) {
                    VoiceLiveCaptionOverlayContent(
                        state = captionState,
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                        scale = clusterScale,
                        maxWidth = captionsLayout.maxWidthDp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = captionsLayout.startPaddingDp,
                                end = captionsLayout.endPaddingDp,
                                bottom = captionsLayout.bottomPaddingDp,
                            ),
                    )
                    if (showChatBarContent) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(
                                    start = horizPad,
                                    end = horizPad,
                                    top = 6.dp,
                                    bottom = WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING,
                                ),
                        ) {
                            WorldChatBar(
                                host = host,
                                focusRequester = focusRequester,
                                onOpenFullChat = {},
                                compactLayout = true,
                                barMinHeight = barMinHeight,
                                onInputBarHeightChanged = { chatChromeHeightPx = it },
                            )
                        }
                    }
                }
            }
        }

        // Verify zero overlap at 1.0x and 1.4x (two-row compact reflow).
        for (scale in listOf(1.0f, 1.4f)) {
            composeRule.runOnUiThread {
                showChatBarContent = true
                clusterScale = scale
            }
            composeRule.waitForIdle()
            val captionBounds = composeRule.onNodeWithTag("voice_live_caption_overlay")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val chatChromeBounds = composeRule.onNodeWithTag("world_chat_persistent_chrome")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "VOICE_CAPTIONS bottom (${captionBounds.bottom}) must clear WorldChatBar top (${chatChromeBounds.top}) by ~8dp at scale=$scale",
                captionBounds.bottom <= chatChromeBounds.top - 7.dp,
            )
        }

        // Verify hidden chat bar drops captions flush to 6dp from bottom (no dead floating gap).
        composeRule.runOnUiThread {
            showChatBarContent = false
        }
        composeRule.waitForIdle()
        val hiddenCaptionBounds = composeRule.onNodeWithTag("voice_live_caption_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Hidden chat bar must anchor captions flush at 6dp from bottom",
            (800.dp - WORLD_CHAT_BAR_SLOT_BOTTOM_PADDING).value,
            hiddenCaptionBounds.bottom.value,
            1.5f,
        )
    }

    @Test
    fun worldChatBarPersistentChromeHeightExcludesTransientMiniFeed() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val focusRequester = FocusRequester()
        var feedExpanded by mutableStateOf(false)
        var reportedHeightPx by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 360.dp, height = 600.dp)) {
                    WorldChatBar(
                        host = host,
                        focusRequester = focusRequester,
                        onOpenFullChat = {},
                        compactLayout = true,
                        barMinHeight = 48.dp,
                        feedExpanded = feedExpanded,
                        onFeedExpandedChange = { feedExpanded = it },
                        onInputBarHeightChanged = { reportedHeightPx = it },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val baselineHeightPx = reportedHeightPx
        assertTrue("Baseline persistent chrome height must be positive", baselineHeightPx > 0)

        // Expanding transient WorldChatMiniFeed must NOT inflate persistent chrome height.
        composeRule.runOnUiThread { feedExpanded = true }
        composeRule.waitForIdle()
        assertEquals(
            "Transient WorldChatMiniFeed must not change persistent chat chrome height",
            baselineHeightPx,
            reportedHeightPx,
        )
    }

    @Test
    fun voiceCaptionsShortLandscape740x360And800x360FitInlineCenterLaneAndMatchSolverBounds() {
        val captionState = VoiceCaptionState(
            supported = true,
            enabled = true,
            active = true,
            segments = listOf(
                VoiceCaptionSegment(
                    id = 2L,
                    speakerId = UUID.randomUUID(),
                    speakerName = "Bob",
                    text = "Short landscape inline center lane test caption text.",
                    timestampMs = 2_000L,
                    isFinal = true,
                ),
            ),
        )
        var viewportWidth by mutableStateOf(740.dp)
        val viewportHeight = 360.dp
        val leftClusterWidth = 128.dp
        val rightClusterWidth = 174.dp
        val edgePad = 12.dp
        var resolvedLayout by mutableStateOf(
            computeVoiceCaptionsBottomLayout(
                viewportWidthDp = 740.dp,
                showChatBarContent = true,
                measuredChatChromeHeightDp = 52.dp,
                chatBarMinHeight = 48.dp,
                voiceCaptionsScale = 1.4f,
                inlineBottomRow = true,
                leftClusterWidthDp = leftClusterWidth,
                rightClusterWidthDp = rightClusterWidth,
                startEdgePaddingDp = edgePad,
                endEdgePaddingDp = edgePad,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val layout = computeVoiceCaptionsBottomLayout(
                    viewportWidthDp = viewportWidth,
                    showChatBarContent = true,
                    measuredChatChromeHeightDp = 52.dp,
                    chatBarMinHeight = 48.dp,
                    voiceCaptionsScale = 1.4f,
                    inlineBottomRow = true,
                    leftClusterWidthDp = leftClusterWidth,
                    rightClusterWidthDp = rightClusterWidth,
                    startEdgePaddingDp = edgePad,
                    endEdgePaddingDp = edgePad,
                )
                resolvedLayout = layout
                Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = edgePad, bottom = HUD_HIDDEN_BOTTOM_CLEARANCE)
                            .size(width = leftClusterWidth, height = 140.dp)
                            .testTag("test_inline_left_cluster"),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = edgePad, bottom = HUD_HIDDEN_BOTTOM_CLEARANCE)
                            .size(width = rightClusterWidth, height = 140.dp)
                            .testTag("test_inline_right_cluster"),
                    )
                    VoiceLiveCaptionOverlayContent(
                        state = captionState,
                        onCopyTranscript = {},
                        onSaveTranscript = {},
                        onHideCaptions = {},
                        scale = 1.4f,
                        maxWidth = layout.maxWidthDp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(
                                start = layout.startPaddingDp,
                                end = layout.endPaddingDp,
                                bottom = layout.bottomPaddingDp,
                            ),
                    )
                }
            }
        }

        for (width in listOf(740.dp, 800.dp)) {
            composeRule.runOnUiThread { viewportWidth = width }
            composeRule.waitForIdle()
            val captionBounds = composeRule.onNodeWithTag("voice_live_caption_overlay")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val leftBounds = composeRule.onNodeWithTag("test_inline_left_cluster").getUnclippedBoundsInRoot()
            val rightBounds = composeRule.onNodeWithTag("test_inline_right_cluster").getUnclippedBoundsInRoot()

            assertTrue(
                "Caption left (${captionBounds.left}) must clear left cluster right (${leftBounds.right}) on ${width}x$viewportHeight",
                captionBounds.left >= leftBounds.right + 7.dp,
            )
            assertTrue(
                "Caption right (${captionBounds.right}) must clear right cluster left (${rightBounds.left}) on ${width}x$viewportHeight",
                captionBounds.right <= rightBounds.left - 7.dp,
            )
            val solverRect = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                viewportWidthDp = width.value,
                viewportHeightDp = viewportHeight.value,
                clusterWidthDp = captionBounds.width.value,
                clusterHeightDp = captionBounds.height.value,
                hudBottomClearanceDp = HUD_HIDDEN_BOTTOM_CLEARANCE.value,
                voiceCaptionsBottomLayout = resolvedLayout,
            )
            assertEquals("Solver bottom must match rendered caption bottom on ${width}x$viewportHeight", captionBounds.bottom.value, solverRect.bottom, 1.0f)
            assertEquals("Solver left must match rendered caption left on ${width}x$viewportHeight", captionBounds.left.value, solverRect.left, 1.0f)
            assertEquals("Solver right must match rendered caption right on ${width}x$viewportHeight", captionBounds.right.value, solverRect.right, 1.0f)
        }
    }

    @Test
    fun frostedPackWithGlassEffectsDisabledRendersFilledTonalIconButtonAndHudChipWithOpaqueFallback() {
        var iconButtonClicks = 0
        var chipClicks = 0
        var observedHudSurfaceAlpha = -1f
        var observedRecessedSurfaceAlpha = -1f
        var observedDisabledHudContainerAlpha = -1f

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    val glassEnabled = LocalGlassEffectsEnabled.current
                    val stateTokens = rememberThemedControlStateTokens()
                    val hudSurface = cs.hudOverlaySurface(look, glassEnabled = glassEnabled)
                    val recessedColors = cs.hudRecessedOverlayColors(look, glassEnabled = glassEnabled)
                    observedHudSurfaceAlpha = hudSurface.alpha
                    observedRecessedSurfaceAlpha = recessedColors.surface.alpha
                    observedDisabledHudContainerAlpha = stateTokens.hudDisabledContainerColor.alpha

                    Column {
                        ThemedFilledTonalIconButton(
                            onClick = { iconButtonClicks++ },
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = cs.surfaceContainer.copy(alpha = 0.85f),
                                contentColor = cs.onSurface,
                                disabledContainerColor = stateTokens.hudDisabledContainerColor,
                                disabledContentColor = stateTokens.hudDisabledContentColor,
                            ),
                            modifier = Modifier.testTag("frosted_glass_off_icon_button"),
                        ) {
                            Text("A")
                        }
                        ThemedFilledTonalIconButton(
                            onClick = {},
                            enabled = false,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = Color.Transparent,
                                contentColor = cs.onSurface,
                                disabledContainerColor = Color.Transparent,
                                disabledContentColor = cs.onSurfaceVariant,
                            ),
                            modifier = Modifier.testTag("frosted_glass_off_transparent_icon_button"),
                        ) {
                            Text("T")
                        }
                        ThemedHudChip(
                            label = "HUD Chip",
                            onClick = { chipClicks++ },
                            recessed = true,
                            modifier = Modifier.testTag("frosted_glass_off_recessed_chip"),
                        )
                    }
                }
            }
        }

        assertEquals("hudOverlaySurface must resolve opaque when glassEnabled=false", 1f, observedHudSurfaceAlpha, 1e-4f)
        assertEquals("hudRecessedOverlayColors.surface must resolve opaque when glassEnabled=false", 1f, observedRecessedSurfaceAlpha, 1e-4f)
        assertEquals("rememberThemedControlStateTokens.hudDisabledContainerColor must resolve opaque when glassEnabled=false", 1f, observedDisabledHudContainerAlpha, 1e-4f)

        val iconBtn = composeRule.onNodeWithTag("frosted_glass_off_icon_button")
        val _ = iconBtn.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = iconBtn.performClick()

        val transparentBtn = composeRule.onNodeWithTag("frosted_glass_off_transparent_icon_button")
        val _ = transparentBtn.assertIsDisplayed().assertIsNotEnabled().assertHeightIsAtLeast(48.dp)

        val chip = composeRule.onNodeWithTag("frosted_glass_off_recessed_chip")
        val _ = chip.assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = chip.performClick()

        composeRule.waitForIdle()
        assertEquals(1, iconButtonClicks)
        assertEquals(1, chipClicks)
    }

    @Test(timeout = 30_000L)
    fun performanceOverlayAssetSectionDisplaysPboCountersAndInactivePlaceholder() {
        var currentStats by mutableStateOf(
            WorldStats(
                engineLabel = "GLES 3.0",
                fps = 60,
                targetFps = 60,
                frameTimeMs = 16.5f,
                pboStagingBytes = 1_572_864L,
                pboUploadCount = 42L,
                pboCpuFallbackCount = 3L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldPerformanceMonitorOverlay(
                    stats = currentStats,
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_pbo_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1.50 MB", substring = true)
            .assertTextContains("42 up", substring = true)
            .assertTextContains("3 CPU fallback", substring = true)

        // All-zero (e.g., Filament / OpenGL ES 2.0) renders inactive placeholders.
        currentStats = currentStats.copy(
            engineLabel = "Filament",
            pboStagingBytes = 0L,
            pboUploadCount = 0L,
            pboCpuFallbackCount = 0L,
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_perf_overlay_asset_pbo_row")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("— MB", substring = true)
            .assertTextContains("— up", substring = true)
            .assertTextContains("— CPU fallback", substring = true)
    }
}
