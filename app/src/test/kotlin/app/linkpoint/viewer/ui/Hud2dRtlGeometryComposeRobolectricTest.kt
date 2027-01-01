package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Hud2dRtlGeometryComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun rtlTopEndControlsAndClusterSlotBoxDoNotOverlapAndRespectTrailingDrawer() {
        var layoutDirection by mutableStateOf(LayoutDirection.Rtl)
        val viewportW = 1024.dp
        val viewportH = 768.dp
        val drawerClearance = 360.dp
        val customSettings = HudOverlayLayoutSettings(
            landscapeClusterPositions = mapOf(
                Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0f, 0f),
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                    val protectedTopEnd = computeProtectedTopEndBounds(
                        viewportWidthDp = viewportW,
                        measuredTopEndWidthDp = 112.dp,
                        measuredTopEndHeightDp = 48.dp,
                        extraHorizontalPadding = 0.dp,
                        extraTopPadding = 0.dp,
                        isRtl = isRtl,
                    )
                    Box(modifier = Modifier.size(viewportW, viewportH)) {
                        // Logical Alignment.TopEnd (Zen toggle / MCP Kill Switch) mirrors to physical top-left in RTL.
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 8.dp, end = 8.dp)
                                .size(112.dp, 48.dp)
                                .testTag("test_top_end_controls"),
                        )
                        // Logical Alignment.TopEnd docked drawer mirrors to physical left in RTL.
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(340.dp, viewportH)
                                .testTag("test_trailing_drawer"),
                        )
                        Hud2dSnapGridOverlay(
                            layoutSettings = customSettings,
                            activeDragGuide = null,
                            trailingDrawerClearanceDp = drawerClearance,
                        )
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MINIMAP,
                            editMode = false,
                            viewportWidthDp = viewportW,
                            viewportHeightDp = viewportH,
                            layoutSettings = customSettings,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = protectedTopEnd,
                            defaultAlignment = Alignment.TopEnd,
                            trailingDrawerClearanceDp = drawerClearance,
                            layoutOrientation = Hud2dLayoutOrientation.LANDSCAPE,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(modifier = Modifier.size(120.dp, 64.dp))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rtlTopEnd = composeRule.onNodeWithTag("test_top_end_controls")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val rtlDrawer = composeRule.onNodeWithTag("test_trailing_drawer")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val rtlCluster = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        val rtlTopEndRect = HudRect(rtlTopEnd.left.value, rtlTopEnd.top.value, rtlTopEnd.right.value, rtlTopEnd.bottom.value)
        val rtlDrawerRect = HudRect(rtlDrawer.left.value, rtlDrawer.top.value, rtlDrawer.right.value, rtlDrawer.bottom.value)
        val rtlClusterRect = HudRect(rtlCluster.left.value, rtlCluster.top.value, rtlCluster.right.value, rtlCluster.bottom.value)

        // In RTL, Top-End and drawer render on physical left; custom cluster must clear both with 0 overlap.
        assertTrue("RTL Top-End should render on physical left ($rtlTopEndRect)", rtlTopEndRect.left <= 10f)
        assertTrue("RTL drawer should render on physical left ($rtlDrawerRect)", rtlDrawerRect.left <= 1f)
        assertFalse("RTL cluster ($rtlClusterRect) must not overlap Top-End ($rtlTopEndRect)", rtlClusterRect.overlaps(rtlTopEndRect))
        assertFalse("RTL cluster ($rtlClusterRect) must not overlap drawer ($rtlDrawerRect)", rtlClusterRect.overlaps(rtlDrawerRect))
        assertTrue("RTL cluster left (${rtlClusterRect.left}) must clear 360dp drawer reserve", rtlClusterRect.left >= 360f)

        // Switch back to LTR: drawer moves to physical right and cluster at (0,0) moves to physical left.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Ltr }
        composeRule.waitForIdle()

        val ltrDrawer = composeRule.onNodeWithTag("test_trailing_drawer").getUnclippedBoundsInRoot()
        val ltrCluster = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").getUnclippedBoundsInRoot()
        assertTrue("LTR drawer should render on physical right ($ltrDrawer)", ltrDrawer.left >= 680.dp)
        assertTrue("LTR cluster at (0,0) should render on physical left ($ltrCluster)", ltrCluster.left <= 12.dp)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun rtlSideToolbarRailObstaclesMatchRenderedComposeSlots() {
        val viewportW = 1024.dp
        val viewportH = 768.dp
        val edgePad = 8.dp
        val drawerClearance = 360.dp

        val rtlReserves = resolveWorldSideToolbarEdgeBandReserves(
            visible = true,
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            leftButtonCount = 3,
            rightButtonCount = 3,
            leftDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            rightDisplayMode = HudToolbarDisplayMode.ICONS_ONLY,
            edgePaddingDp = edgePad,
            trailingDrawerClearanceDp = drawerClearance,
            measuredLeftWidthDp = 48.dp,
            measuredLeftHeightDp = 160.dp,
            measuredRightWidthDp = 48.dp,
            measuredRightHeightDp = 160.dp,
            isRtl = true,
        )
        val expectedLeftRail = requireNotNull(rtlReserves.leftRailBounds)
        val expectedRightRail = requireNotNull(rtlReserves.rightRailBounds)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(viewportW, viewportH)) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = edgePad)
                                .size(48.dp, 160.dp)
                                .testTag("test_start_rail"),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = drawerClearance)
                                .size(48.dp, 160.dp)
                                .testTag("test_end_rail"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val renderedStartRail = composeRule.onNodeWithTag("test_start_rail").getUnclippedBoundsInRoot()
        val renderedEndRail = composeRule.onNodeWithTag("test_end_rail").getUnclippedBoundsInRoot()

        assertTrue(
            "RTL leftRailBounds left (${expectedLeftRail.left}) must match CenterStart rail (${renderedStartRail.left.value})",
            abs(expectedLeftRail.left - renderedStartRail.left.value) <= 1f,
        )
        assertTrue(
            "RTL leftRailBounds right (${expectedLeftRail.right}) must match CenterStart rail (${renderedStartRail.right.value})",
            abs(expectedLeftRail.right - renderedStartRail.right.value) <= 1f,
        )
        assertTrue(
            "RTL rightRailBounds left (${expectedRightRail.left}) must match CenterEnd rail (${renderedEndRail.left.value})",
            abs(expectedRightRail.left - renderedEndRail.left.value) <= 1f,
        )
        assertTrue(
            "RTL rightRailBounds right (${expectedRightRail.right}) must match CenterEnd rail (${renderedEndRail.right.value})",
            abs(expectedRightRail.right - renderedEndRail.right.value) <= 1f,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun rtlSoundRadarOverlayOriginMatchesPhysicalDrawerClearance() {
        val viewportW = 1024.dp
        val viewportH = 768.dp
        val drawerClearance = 360.dp
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:rtl:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = 0f,
                    distanceMeters = 6f,
                    intensity = 0.9f,
                    label = "Nadia",
                ),
            ),
        )
        val rtlObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = viewportW.value,
            viewportHeightDp = viewportH.value,
            movementPadVisible = true,
            movementPadSizeDp = 140f to 140f,
            actionClusterVisible = true,
            actionClusterSizeDp = 140f to 140f,
            trailingDrawerClearanceDp = drawerClearance.value,
            isRtl = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.POLISHED) {
                    Box(modifier = Modifier.size(viewportW, viewportH)) {
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 64.dp,
                            hudBottomClearance = 64.dp,
                            trailingDrawerClearance = drawerClearance,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = true,
                            obstacleRects = rtlObstacles,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val overlayBounds = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val canvasBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        // In RTL, effectiveEndPad (360dp) is on physical left and startPad (8dp) is on physical right.
        assertTrue(
            "RTL SoundRadar overlay left (${overlayBounds.left.value}) must match 360dp drawer clearance",
            abs(overlayBounds.left.value - drawerClearance.value) <= 1f,
        )
        assertTrue(
            "RTL SoundRadar overlay right (${overlayBounds.right.value}) must match 8dp startPad on physical right",
            abs(overlayBounds.right.value - (viewportW.value - 8f)) <= 1f,
        )
        // Radar ring must be centered inside the physical overlay box without overlapping the drawer.
        assertTrue(
            "RTL SoundRadar ring left (${canvasBounds.left.value}) must clear 360dp drawer",
            canvasBounds.left.value >= drawerClearance.value,
        )
        val expectedCenterX = (overlayBounds.left.value + overlayBounds.right.value) * 0.5f
        val actualCenterX = (canvasBounds.left.value + canvasBounds.right.value) * 0.5f
        assertTrue(
            "RTL SoundRadar ring center ($actualCenterX) must align with overlay center ($expectedCenterX)",
            abs(actualCenterX - expectedCenterX) <= 1f,
        )
    }
}
