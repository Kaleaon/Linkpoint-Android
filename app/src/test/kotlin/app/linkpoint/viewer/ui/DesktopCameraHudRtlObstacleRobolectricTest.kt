package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
class DesktopCameraHudRtlObstacleRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun rtlRenderedCameraHudAndTaskbarBoundsMatchObstaclesFor2dSolverAndSoundRadar() {
        val viewportWidthDp = 1440.dp
        val viewportHeightDp = 900.dp
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 24.dp,
            panelBottomPaddingDp = 140.dp,
            taskbarEndPaddingDp = 12.dp,
            taskbarBottomPaddingDp = 6.dp,
        )
        var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        var panelWidthPx by mutableIntStateOf(0)
        var panelHeightPx by mutableIntStateOf(0)
        var taskbarWidthPx by mutableIntStateOf(0)
        var taskbarHeightPx by mutableIntStateOf(0)
        var densityValue = 1f

        composeRule.setContent {
            densityValue = LocalDensity.current.density
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.panelEndPaddingDp,
                                    bottom = placement.panelBottomPaddingDp,
                                ),
                            maxWidthDp = placement.maxPanelWidthDp,
                            onSizeMeasured = { w, h ->
                                panelWidthPx = w
                                panelHeightPx = h
                            },
                        )
                        DesktopCameraHudTaskbarToggle(
                            visible = true,
                            onToggle = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(
                                    end = placement.taskbarEndPaddingDp,
                                    bottom = placement.taskbarBottomPaddingDp,
                                ),
                            onSizeMeasured = { w, h ->
                                taskbarWidthPx = w
                                taskbarHeightPx = h
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val renderedPanel = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val renderedTaskbar = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val measuredPanelWidthDp = (panelWidthPx / densityValue).dp
        val measuredPanelHeightDp = (panelHeightPx / densityValue).dp
        val measuredTaskbarWidthDp = (taskbarWidthPx / densityValue).dp
        val measuredTaskbarHeightDp = (taskbarHeightPx / densityValue).dp

        // Verify RTL obstacle rects match rendered physical bottom-left bounds within 1dp.
        val rtlObstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = measuredPanelWidthDp,
            panelHeightDp = measuredPanelHeightDp,
            taskbarWidthDp = measuredTaskbarWidthDp,
            taskbarHeightDp = measuredTaskbarHeightDp,
            hasDesktopTaskbar = false,
            isRtl = true,
        )
        assertEquals(2, rtlObstacles.size)
        val panelObstacle = rtlObstacles[0]
        val taskbarObstacle = rtlObstacles[1]

        assertTrue("RTL panel should render on physical left half ($renderedPanel)", renderedPanel.right < 720.dp)
        assertTrue("RTL taskbar should render on physical left half ($renderedTaskbar)", renderedTaskbar.right < 720.dp)
        assertTrue(
            "RTL panel obstacle left (${panelObstacle.left}) must match rendered (${renderedPanel.left.value}) within 1dp",
            abs(panelObstacle.left - renderedPanel.left.value) <= 1f,
        )
        assertTrue(
            "RTL panel obstacle right (${panelObstacle.right}) must match rendered (${renderedPanel.right.value}) within 1dp",
            abs(panelObstacle.right - renderedPanel.right.value) <= 1f,
        )
        assertTrue(
            "RTL panel obstacle top (${panelObstacle.top}) must match rendered (${renderedPanel.top.value}) within 1dp",
            abs(panelObstacle.top - renderedPanel.top.value) <= 1f,
        )
        assertTrue(
            "RTL panel obstacle bottom (${panelObstacle.bottom}) must match rendered (${renderedPanel.bottom.value}) within 1dp",
            abs(panelObstacle.bottom - renderedPanel.bottom.value) <= 1f,
        )
        assertTrue(
            "RTL taskbar obstacle left (${taskbarObstacle.left}) must match rendered (${renderedTaskbar.left.value}) within 1dp",
            abs(taskbarObstacle.left - renderedTaskbar.left.value) <= 1f,
        )
        assertTrue(
            "RTL taskbar obstacle right (${taskbarObstacle.right}) must match rendered (${renderedTaskbar.right.value}) within 1dp",
            abs(taskbarObstacle.right - renderedTaskbar.right.value) <= 1f,
        )
        assertTrue(
            "RTL taskbar obstacle top (${taskbarObstacle.top}) must match rendered (${renderedTaskbar.top.value}) within 1dp",
            abs(taskbarObstacle.top - renderedTaskbar.top.value) <= 1f,
        )
        assertTrue(
            "RTL taskbar obstacle bottom (${taskbarObstacle.bottom}) must match rendered (${renderedTaskbar.bottom.value}) within 1dp",
            abs(taskbarObstacle.bottom - renderedTaskbar.bottom.value) <= 1f,
        )

        // Verify Sound Radar obstacle collection includes the RTL physical bottom-left rects.
        val radarObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            desktopCameraHudObstacles = rtlObstacles,
            desktopTaskbarToggleObstacles = listOf(taskbarObstacle),
        )
        assertTrue("Sound Radar obstacles must contain RTL Camera HUD panel rect", panelObstacle in radarObstacles)
        assertTrue("Sound Radar obstacles must contain RTL taskbar toggle rect", taskbarObstacle in radarObstacles)

        // Verify 2D HUD solver avoids the RTL physical bottom-left Camera HUD area when a cluster
        // is dragged onto it, while allowing placement in the empty physical bottom-right corner.
        val clusterSize = 180f to 100f
        val leftTargetX = (panelObstacle.left / (viewportWidthDp.value - clusterSize.first)).coerceIn(0f, 1f)
        val leftTargetY = (panelObstacle.top / (viewportHeightDp.value - clusterSize.second)).coerceIn(0f, 1f)
        val solvedNearRtlCameraHud = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = clusterSize.first,
                    heightDp = clusterSize.second,
                    customPosition = Hud2dClusterPosition(x = leftTargetX, y = leftTargetY),
                ),
            ),
            layoutSettings = HudOverlayLayoutSettings(),
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            fixedObstacles = rtlObstacles,
        )
        val minimapNearLeft = solvedNearRtlCameraHud.getValue(Hud2dClusterId.MINIMAP).bounds
        assertFalse(
            "Dragged cluster ($minimapNearLeft) must not overlap RTL Camera HUD obstacle ($panelObstacle)",
            minimapNearLeft.overlaps(panelObstacle),
        )
        assertFalse(
            "Dragged cluster ($minimapNearLeft) must not overlap RTL taskbar obstacle ($taskbarObstacle)",
            minimapNearLeft.overlaps(taskbarObstacle),
        )

        val rightTargetX = ((viewportWidthDp.value - 24f - clusterSize.first) / (viewportWidthDp.value - clusterSize.first))
            .coerceIn(0f, 1f)
        val solvedInEmptyBottomRight = WorldHudSlotLayout.solve2dClusterLayout(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            clusters = listOf(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = Hud2dClusterId.MINIMAP,
                    widthDp = clusterSize.first,
                    heightDp = clusterSize.second,
                    customPosition = Hud2dClusterPosition(x = rightTargetX, y = leftTargetY),
                ),
            ),
            layoutSettings = HudOverlayLayoutSettings(),
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            fixedObstacles = rtlObstacles,
        )
        val minimapBottomRight = solvedInEmptyBottomRight.getValue(Hud2dClusterId.MINIMAP).bounds
        assertTrue(
            "Empty physical bottom-right corner should remain available in RTL ($minimapBottomRight)",
            minimapBottomRight.left > viewportWidthDp.value - 240f,
        )

        // Switching back to LTR mirrors rendered bounds to physical bottom-right, matching isRtl = false.
        composeRule.runOnIdle {
            layoutDirection = LayoutDirection.Ltr
        }
        composeRule.waitForIdle()

        val ltrRenderedPanel = composeRule.onNodeWithTag("desktop_camera_hud")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val ltrObstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = ltrRenderedPanel.width,
            panelHeightDp = ltrRenderedPanel.height,
            taskbarWidthDp = measuredTaskbarWidthDp,
            taskbarHeightDp = measuredTaskbarHeightDp,
            hasDesktopTaskbar = false,
            isRtl = false,
        )
        assertTrue("LTR panel should render on physical right half ($ltrRenderedPanel)", ltrRenderedPanel.left > 720.dp)
        assertTrue(
            "LTR panel obstacle left (${ltrObstacles[0].left}) must match rendered (${ltrRenderedPanel.left.value}) within 1dp",
            abs(ltrObstacles[0].left - ltrRenderedPanel.left.value) <= 1f,
        )
        assertTrue(
            "LTR panel obstacle right (${ltrObstacles[0].right}) must match rendered (${ltrRenderedPanel.right.value}) within 1dp",
            abs(ltrObstacles[0].right - ltrRenderedPanel.right.value) <= 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun liveWorldScreenInRtlAvoidsPhysicalBottomLeftCameraHudTaskbarToggle() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        val prevCamHud = host.desktopCameraHudVisible.value
        val prevZen = host.layoutState.value.zen
        val prevLayout = host.hudOverlayLayoutSettings.value
        val engine = FakeWorldRenderEngine().apply { cameraRig.resetToDefault(0f) }

        try {
            host.setDesktopCameraHudVisible(true)
            val _ = host.layoutPackController.setZen(false)
            host.resetHud2dClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
            host.setHudOneHandedMode(OneHandedHudMode.OFF)
            // Drag ACTION_CLUSTER into the physical bottom-left corner occupied by the RTL taskbar toggle.
            host.setHud2dClusterPosition(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                position = Hud2dClusterPosition(x = 0.0f, y = 1.0f),
                orientation = Hud2dLayoutOrientation.LANDSCAPE,
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                        WorldScreenHudTestHost(
                            host = host,
                            selection = engine to RenderBackendStatus(),
                            isActive = true,
                            zenMode = false,
                            onToggleZen = {},
                            isDesktopFloatersActive = false,
                            hasDesktopTaskbar = false,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val cameraHudBounds = composeRule.onNodeWithTag("desktop_camera_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val actionClusterBounds = composeRule.onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue("RTL taskbar toggle must be on physical left half ($taskbarBounds)", taskbarBounds.right < 720.dp)
            assertTrue("RTL Camera HUD must be on physical left half ($cameraHudBounds)", cameraHudBounds.right < 720.dp)

            val overlapsTaskbar = actionClusterBounds.left < taskbarBounds.right &&
                actionClusterBounds.right > taskbarBounds.left &&
                actionClusterBounds.top < taskbarBounds.bottom &&
                actionClusterBounds.bottom > taskbarBounds.top
            assertFalse(
                "Dragged ACTION_CLUSTER ($actionClusterBounds) must not overlap RTL taskbar toggle ($taskbarBounds)",
                overlapsTaskbar,
            )
        } finally {
            host.updateHudOverlayLayoutSettings { prevLayout }
            val _ = host.layoutPackController.setZen(prevZen)
            host.setDesktopCameraHudVisible(prevCamHud)
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun rtlCameraHudPreservesPhysicalLeftToRightOrbitControlsAndActionDispatch() {
        val actions = mutableListOf<DesktopCameraHudAction>()

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = { actions += it },
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val orbitLeftBounds = composeRule.onNodeWithTag("desktop_camera_hud_orbit_left")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val resetBounds = composeRule.onNodeWithTag("desktop_camera_hud_reset")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val orbitRightBounds = composeRule.onNodeWithTag("desktop_camera_hud_orbit_right")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "In RTL, desktop_camera_hud_orbit_left ($orbitLeftBounds) must stay physically left of reset ($resetBounds)",
            orbitLeftBounds.right <= resetBounds.left + 0.5.dp,
        )
        assertTrue(
            "In RTL, desktop_camera_hud_reset ($resetBounds) must stay physically left of orbit_right ($orbitRightBounds)",
            resetBounds.right <= orbitRightBounds.left + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_left").performClick()
        val _ = composeRule.onNodeWithTag("desktop_camera_hud_orbit_right").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(DesktopCameraHudAction.ORBIT_LEFT, DesktopCameraHudAction.ORBIT_RIGHT),
            actions,
        )
    }
}
