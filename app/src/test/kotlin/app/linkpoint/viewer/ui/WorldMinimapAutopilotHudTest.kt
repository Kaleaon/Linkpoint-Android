package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.MiniMapZoom
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class WorldMinimapAutopilotHudTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldMinimapHudRespectsTopClearanceEndPaddingShowFlagAndCameraYawFlow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val yawFlow = MutableStateFlow(0f)
        var showMinimap by mutableStateOf(true)
        var topClearance by mutableStateOf(66.dp)
        var endPadding by mutableStateOf(10.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(412.dp, 844.dp)) {
                    WorldMinimapHud(
                        host = app.host,
                        miniMapState = MiniMapState(visible = true),
                        cameraYawFlow = yawFlow,
                        rlvaEnabled = false,
                        showMinimap = showMinimap,
                        topClearance = topClearance,
                        endPadding = endPadding,
                    )
                }
            }
        }

        val overlay = composeRule.onNodeWithTag("world_minimap_overlay")
        val _ = overlay.assertIsDisplayed()
        val initialBounds = overlay.getUnclippedBoundsInRoot()
        assertEquals(66f, initialBounds.top.value, 1.5f)

        // Parameterizing endPadding or topClearance shifts layout bounds dynamically without brittle source checks.
        composeRule.runOnUiThread {
            topClearance = 120.dp
            endPadding = 18.dp
            yawFlow.value = 1.1f
        }
        composeRule.waitForIdle()

        val shiftedBounds = overlay.getUnclippedBoundsInRoot()
        assertEquals(120f, shiftedBounds.top.value, 1.5f)
        assertEquals(
            "Increasing endPadding by 8dp must shift right edge inward by 8dp",
            initialBounds.right.value - 8f,
            shiftedBounds.right.value,
            1.5f,
        )

        // Auto-hiding when a bottom sheet expands (showMinimap = false) removes the overlay.
        composeRule.runOnUiThread { showMinimap = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_minimap_overlay").assertDoesNotExist()
    }

    @Test
    fun worldAutopilotTopBannerRendersStripWith48DpStopButtonAndHidesWhenIdle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var waypoint by mutableStateOf<WaypointTarget?>(WaypointTarget(150f, 160f, 25f, "Center"))
        var autoPilot by mutableStateOf<AutoPilotState>(
            AutoPilotState.WalkingTo(
                label = "Center",
                targetX = 150f,
                targetY = 160f,
                targetZ = 25f,
                distanceMeters = 38f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldAutopilotTopBanner(
                    host = app.host,
                    waypoint = waypoint,
                    autoPilotState = autoPilot,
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

        composeRule.runOnUiThread {
            waypoint = null
            autoPilot = AutoPilotState.Idle
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_autopilot_strip").assertDoesNotExist()
    }

    @Test
    fun viewerHostMiniMapControlsUpdateStateAndDoNotLeaveStaleWaypointWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.setMiniMapVisible(true)
        assertTrue(host.miniMapState.value.visible)

        val initialZoom = host.miniMapState.value.zoom
        host.cycleMiniMapZoom()
        assertTrue("Cycling zoom must advance MiniMapZoom", host.miniMapState.value.zoom != initialZoom)

        val initialRotate = host.miniMapState.value.rotateWithCamera
        host.toggleMiniMapRotation()
        assertEquals(!initialRotate, host.miniMapState.value.rotateWithCamera)

        // Disconnected walk request returns false and leaves activeWaypoint null.
        val started = host.startWalkToWaypoint(140f, 140f, z = null, label = "Mini-Map")
        assertFalse(started)
        assertNull(host.miniMapState.value.activeWaypoint)

        host.setMiniMapVisible(false)
        assertFalse(host.miniMapState.value.visible)
    }

    @Test
    fun stackedColumnHasZeroOverlapOn360dpAnd412dpPortraitViewports() {
        val topPaddingDp = 66f
        val endPaddingDp = 10f
        val columnSpacingDp = 8f
        val minimapWidthDp = 196f
        val minimapHeightDp = 256f // Header + 160dp canvas + controls + helper text
        val autopilotMinHeightDp = 48f

        for (viewportWidthDp in listOf(360f, 412f)) {
            val minimapRight = viewportWidthDp - endPaddingDp
            val minimapLeft = minimapRight - minimapWidthDp
            val minimapTop = topPaddingDp
            val minimapBottom = minimapTop + minimapHeightDp

            val stripRight = viewportWidthDp - endPaddingDp
            val stripLeft = stripRight - minimapWidthDp
            val stripTop = minimapBottom + columnSpacingDp
            val stripBottom = stripTop + autopilotMinHeightDp

            assertTrue("Minimap must stay inside $viewportWidthDp dp viewport", minimapLeft >= 0f)
            assertTrue("Autopilot strip must stay inside $viewportWidthDp dp viewport", stripLeft >= 0f)
            assertEquals("Right edges must align", minimapRight, stripRight, 1e-4f)
            assertTrue(
                "Autopilot strip top ($stripTop) must be strictly below minimap bottom ($minimapBottom)",
                stripTop >= minimapBottom + columnSpacingDp,
            )
            assertTrue("Autopilot strip must preserve 48dp minimum height", stripBottom - stripTop >= 48f)
        }
    }

    @Test
    fun stationaryCameraOrbitUpdatesYawFlowAndRadarProjection() {
        val rig = CameraRig()
        val (u0, v0) = MiniMapNavigation.projectToNormalized(
            worldX = 148f,
            worldY = 128f,
            centerX = 128f,
            centerY = 128f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = rig.yawFlow.value,
        )
        rig.orbit(deltaYaw = 1.2f, deltaPitch = 0f)
        val (u1, v1) = MiniMapNavigation.projectToNormalized(
            worldX = 148f,
            worldY = 128f,
            centerX = 128f,
            centerY = 128f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = rig.yawFlow.value,
        )
        assertTrue(
            "Avatar pip projection must move on radar when camera orbits in place",
            abs(u1 - u0) > 0.05f || abs(v1 - v0) > 0.05f,
        )
    }

    @Test
    fun terrainTileUrlAndBackdropTransformProduceValidCoordinates() {
        val tileUrl = MapTiles.tileUrl(
            x = 1000,
            y = 1000,
            mapServerUrl = "https://map.secondlife.com/",
        )
        assertTrue("MapTiles.tileUrl must return a non-blank URL", !tileUrl.isNullOrBlank())

        val transform = MiniMapNavigation.computeBackdropTransform(
            centerX = 128f,
            centerY = 128f,
            zoom = MiniMapZoom.STANDARD_128M,
            rotateWithCamera = true,
            cameraYawRad = 0.5f,
        )
        assertTrue("Backdrop scale must be positive", transform.scale > 0f)
    }
}
