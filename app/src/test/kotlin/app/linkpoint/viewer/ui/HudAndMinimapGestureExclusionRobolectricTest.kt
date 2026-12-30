package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HudAndMinimapGestureExclusionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun computeHud2dDragExclusionRectBoundsEdgeHandlesAndSkipsCenterAndInvalidInputs() {
        val leftEdgeRect = computeHud2dDragExclusionRect(
            handleSize = IntSize(width = 160, height = 180),
            handleLeftPx = 12f,
            viewportWidthPx = 1080f,
            edgeZoneWidthPx = 144f,
            maxVerticalHeightPx = 144f,
        )
        assertEquals(Rect(left = 0f, top = 18f, right = 160f, bottom = 162f), leftEdgeRect)

        val rightEdgeRect = computeHud2dDragExclusionRect(
            handleSize = IntSize(width = 160, height = 100),
            handleLeftPx = 910f,
            viewportWidthPx = 1080f,
            edgeZoneWidthPx = 144f,
            maxVerticalHeightPx = 144f,
        )
        assertEquals(Rect(left = 0f, top = 0f, right = 160f, bottom = 100f), rightEdgeRect)

        val centerRect = computeHud2dDragExclusionRect(
            handleSize = IntSize(width = 160, height = 120),
            handleLeftPx = 460f,
            viewportWidthPx = 1080f,
            edgeZoneWidthPx = 144f,
            maxVerticalHeightPx = 144f,
        )
        assertEquals(Rect.Zero, centerRect)

        assertEquals(
            Rect.Zero,
            computeHud2dDragExclusionRect(
                handleSize = IntSize(width = 0, height = 120),
                handleLeftPx = 0f,
                viewportWidthPx = 1080f,
                edgeZoneWidthPx = 144f,
                maxVerticalHeightPx = 144f,
            ),
        )
        assertEquals(
            Rect.Zero,
            computeHud2dDragExclusionRect(
                handleSize = IntSize(width = 120, height = 0),
                handleLeftPx = 0f,
                viewportWidthPx = 1080f,
                edgeZoneWidthPx = 144f,
                maxVerticalHeightPx = 144f,
            ),
        )
        assertEquals(
            Rect.Zero,
            computeHud2dDragExclusionRect(
                handleSize = IntSize(width = 120, height = 120),
                handleLeftPx = Float.NaN,
                viewportWidthPx = 1080f,
                edgeZoneWidthPx = 144f,
                maxVerticalHeightPx = 144f,
            ),
        )
        assertEquals(
            Rect.Zero,
            computeHud2dDragExclusionRect(
                handleSize = IntSize(width = 120, height = 120),
                handleLeftPx = -200f,
                viewportWidthPx = 1080f,
                edgeZoneWidthPx = 144f,
                maxVerticalHeightPx = 144f,
            ),
        )
    }

    @Test
    fun resolveMinimapPanExclusionRectCapsAt200dpAndHandlesShortAndInvalidSizes() {
        val tallRect = resolveMinimapPanExclusionRect(
            canvasSize = IntSize(width = 260, height = 300),
            maxVerticalHeightPx = 200f,
        )
        assertEquals(Rect(left = 0f, top = 50f, right = 260f, bottom = 250f), tallRect)

        val shortRect = resolveMinimapPanExclusionRect(
            canvasSize = IntSize(width = 160, height = 160),
            maxVerticalHeightPx = 200f,
        )
        assertEquals(Rect(left = 0f, top = 0f, right = 160f, bottom = 160f), shortRect)

        assertEquals(
            Rect.Zero,
            resolveMinimapPanExclusionRect(
                canvasSize = IntSize(width = 0, height = 160),
                maxVerticalHeightPx = 200f,
            ),
        )
        assertEquals(
            Rect.Zero,
            resolveMinimapPanExclusionRect(
                canvasSize = IntSize(width = 160, height = 0),
                maxVerticalHeightPx = 200f,
            ),
        )
        assertEquals(
            Rect.Zero,
            resolveMinimapPanExclusionRect(
                canvasSize = IntSize(width = 160, height = 160),
                maxVerticalHeightPx = 0f,
            ),
        )
        assertEquals(
            Rect.Zero,
            resolveMinimapPanExclusionRect(
                canvasSize = IntSize(width = 160, height = 160),
                maxVerticalHeightPx = Float.NaN,
            ),
        )
    }

    @Test
    fun hud2dEditModeExcludesEdgeHandlesOnlyAndClearsOnExit() {
        var hostView: View? = null
        var editMode by mutableStateOf(true)
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.MOVEMENT_PAD, Hud2dClusterPosition(0f, 0.25f))
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0.5f, 0.5f))
            .withClusterPosition(Hud2dClusterId.ACTION_CLUSTER, Hud2dClusterPosition(1f, 0.75f))

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MOVEMENT_PAD,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomStart,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 100.dp, height = 80.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 100.dp, height = 64.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.ACTION_CLUSTER,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomEnd,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 100.dp, height = 80.dp))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val leftHandleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.MOVEMENT_PAD.key}")
        val centerHandleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.CHAT_BAR.key}")
        val rightHandleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.ACTION_CLUSTER.key}")
        val _ = leftHandleNode.assertIsDisplayed()
        val _ = centerHandleNode.assertIsDisplayed()
        val _ = rightHandleNode.assertIsDisplayed()

        val rects = view.systemGestureExclusionRects
        assertEquals(
            "Expected only the 2 edge-adjacent handles to register exclusion rects (center cluster should consume zero budget), found $rects",
            2,
            rects.size,
        )
        for (rect in rects) {
            val heightDp = rect.height() / density
            assertTrue(
                "HUD drag handle exclusion height (${heightDp}dp) must be clamped to <= 48dp",
                heightDp <= 48.5f,
            )
            assertTrue(
                "HUD drag handle exclusion height (${heightDp}dp) must be positive",
                heightDp > 0f,
            )
        }

        val leftHandleBounds = leftHandleNode.getUnclippedBoundsInRoot()
        val rightHandleBounds = rightHandleNode.getUnclippedBoundsInRoot()
        val expectedLeftPx = leftHandleBounds.left.value * density
        val expectedRightPx = rightHandleBounds.right.value * density
        assertTrue(
            "Expected one exclusion rect aligned with left-edge handle (rects=$rects, left=$expectedLeftPx)",
            rects.any { abs(it.left - expectedLeftPx) <= 2f },
        )
        assertTrue(
            "Expected one exclusion rect aligned with right-edge handle (rects=$rects, right=$expectedRightPx)",
            rects.any { abs(it.right - expectedRightPx) <= 2f },
        )

        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()

        assertTrue(
            "Exiting 2D edit mode must clear all systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }

    @Test
    fun minimapOverlayRegistersBoundedPanExclusionCapsAt200dpAndClearsWhenCollapsedToPill() {
        var hostView: View? = null
        var collapsedToPill by mutableStateOf(false)
        var canvasSize by mutableStateOf(160.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey("ink")) {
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
                    widthOverride = 280.dp,
                    canvasSizeOverride = canvasSize,
                    collapsedToPill = collapsedToPill,
                )
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val canvasNode = composeRule.onNodeWithTag("minimap_canvas")
        val _ = canvasNode.assertIsDisplayed()
        val standardCanvasBounds = canvasNode.getUnclippedBoundsInRoot()

        val standardRects = view.systemGestureExclusionRects
        assertEquals("Expected one systemGestureExclusion rect for expanded minimap_canvas", 1, standardRects.size)
        val standardRect = standardRects.single()
        val expectedStandardHeightPx = (standardCanvasBounds.bottom.value - standardCanvasBounds.top.value) * density
        assertTrue(
            "Standard minimap exclusion height (${standardRect.height()}) should match canvas height ($expectedStandardHeightPx)",
            abs(standardRect.height() - expectedStandardHeightPx) <= 2f,
        )
        assertTrue(
            "Standard minimap exclusion height (${standardRect.height() / density}dp) must stay within 200dp cap",
            standardRect.height() / density <= 200.5f,
        )

        // Resize canvas taller than 200dp and verify the exclusion band is centered and capped at 200dp.
        composeRule.runOnUiThread { canvasSize = 260.dp }
        composeRule.waitForIdle()

        val tallCanvasBounds = canvasNode.getUnclippedBoundsInRoot()
        val tallRects = view.systemGestureExclusionRects
        assertEquals("Expected one systemGestureExclusion rect for tall minimap_canvas", 1, tallRects.size)
        val tallRect = tallRects.single()
        val expectedCappedHeightPx = 200f * density
        val expectedCenterYPx = ((tallCanvasBounds.top.value + tallCanvasBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (tallRect.top + tallRect.bottom) * 0.5f
        assertTrue(
            "Oversized minimap exclusion height (${tallRect.height() / density}dp) must clamp to 200dp",
            abs(tallRect.height() - expectedCappedHeightPx) <= 2f,
        )
        assertTrue(
            "Oversized minimap exclusion rect must remain vertically centered on minimap_canvas (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        // Collapsing to pill must clear all systemGestureExclusion rects.
        composeRule.runOnUiThread { collapsedToPill = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("minimap_canvas").assertDoesNotExist()
        assertTrue(
            "Collapsed minimap pill must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }
}
