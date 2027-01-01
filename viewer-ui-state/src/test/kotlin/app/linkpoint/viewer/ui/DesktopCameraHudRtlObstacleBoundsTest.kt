package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM unit tests verifying RTL horizontal mirroring and clamping for
 * [DesktopCameraHudPlacement.panelBounds], [DesktopCameraHudPlacement.taskbarBounds],
 * [computeDesktopCameraHudObstacleRects], [computeDefaultMinimapBounds],
 * [computeProtectedTopEndBounds], and [computeDesktopCameraHudPlacement].
 */
class DesktopCameraHudRtlObstacleBoundsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun panelBoundsReturnsBottomRightInLtrAndBottomLeftInRtl() {
        val viewportWidth = 1280.dp
        val viewportHeight = 720.dp
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 16.dp,
            panelBottomPaddingDp = 96.dp,
            taskbarEndPaddingDp = 12.dp,
            taskbarBottomPaddingDp = 6.dp,
            maxPanelWidthDp = 280.dp,
        )

        val defaultBounds = placement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
        )
        val ltrBounds = placement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            isRtl = false,
        )
        val rtlBounds = placement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            isRtl = true,
        )

        assertEquals(ltrBounds, defaultBounds)

        // LTR: physical bottom-right
        assertEquals(1280f - 16f - 220f, ltrBounds.left, 0.01f)
        assertEquals(1280f - 16f, ltrBounds.right, 0.01f)
        assertEquals(720f - 96f - 148f, ltrBounds.top, 0.01f)
        assertEquals(720f - 96f, ltrBounds.bottom, 0.01f)

        // RTL: physical bottom-left (exact horizontal mirror of LTR)
        assertEquals(16f, rtlBounds.left, 0.01f)
        assertEquals(16f + 220f, rtlBounds.right, 0.01f)
        assertEquals(ltrBounds.top, rtlBounds.top, 0.01f)
        assertEquals(ltrBounds.bottom, rtlBounds.bottom, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.right, rtlBounds.left, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.left, rtlBounds.right, 0.01f)
    }

    @Test
    fun taskbarBoundsReturnsBottomRightInLtrAndBottomLeftInRtl() {
        val viewportWidth = 1280.dp
        val viewportHeight = 720.dp
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 16.dp,
            panelBottomPaddingDp = 96.dp,
            taskbarEndPaddingDp = 20.dp,
            taskbarBottomPaddingDp = 8.dp,
        )

        val defaultBounds = placement.taskbarBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            taskbarWidthDp = 112.dp,
            taskbarHeightDp = 48.dp,
        )
        val ltrBounds = placement.taskbarBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            taskbarWidthDp = 112.dp,
            taskbarHeightDp = 48.dp,
            isRtl = false,
        )
        val rtlBounds = placement.taskbarBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            taskbarWidthDp = 112.dp,
            taskbarHeightDp = 48.dp,
            isRtl = true,
        )

        assertEquals(ltrBounds, defaultBounds)

        // LTR: physical bottom-right
        assertEquals(1280f - 20f - 112f, ltrBounds.left, 0.01f)
        assertEquals(1280f - 20f, ltrBounds.right, 0.01f)
        assertEquals(720f - 8f - 48f, ltrBounds.top, 0.01f)
        assertEquals(720f - 8f, ltrBounds.bottom, 0.01f)

        // RTL: physical bottom-left
        assertEquals(20f, rtlBounds.left, 0.01f)
        assertEquals(20f + 112f, rtlBounds.right, 0.01f)
        assertEquals(ltrBounds.top, rtlBounds.top, 0.01f)
        assertEquals(ltrBounds.bottom, rtlBounds.bottom, 0.01f)
    }

    @Test
    fun computeDesktopCameraHudObstacleRectsForwardsIsRtlForPanelAndTaskbar() {
        val viewportWidth = 1440.dp
        val viewportHeight = 900.dp
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 24.dp,
            panelBottomPaddingDp = 120.dp,
            taskbarEndPaddingDp = 12.dp,
            taskbarBottomPaddingDp = 6.dp,
        )

        val ltrObstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            taskbarWidthDp = 104.dp,
            taskbarHeightDp = 48.dp,
            hasDesktopTaskbar = false,
            isRtl = false,
        )
        val rtlObstacles = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            placement = placement,
            desktopCameraHudVisible = true,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            taskbarWidthDp = 104.dp,
            taskbarHeightDp = 48.dp,
            hasDesktopTaskbar = false,
            isRtl = true,
        )

        assertEquals(2, ltrObstacles.size)
        assertEquals(2, rtlObstacles.size)

        // Panel obstacle
        assertEquals(
            placement.panelBounds(viewportWidth, viewportHeight, 220.dp, 148.dp, isRtl = false),
            ltrObstacles[0],
        )
        assertEquals(
            placement.panelBounds(viewportWidth, viewportHeight, 220.dp, 148.dp, isRtl = true),
            rtlObstacles[0],
        )
        assertTrue(ltrObstacles[0].left > viewportWidth.value / 2f)
        assertTrue(rtlObstacles[0].right < viewportWidth.value / 2f)

        // Taskbar toggle obstacle
        assertEquals(
            placement.taskbarBounds(viewportWidth, viewportHeight, 104.dp, 48.dp, isRtl = false),
            ltrObstacles[1],
        )
        assertEquals(
            placement.taskbarBounds(viewportWidth, viewportHeight, 104.dp, 48.dp, isRtl = true),
            rtlObstacles[1],
        )
        assertTrue(ltrObstacles[1].left > viewportWidth.value / 2f)
        assertTrue(rtlObstacles[1].right < viewportWidth.value / 2f)

        // Taskbar-only mode (panel hidden)
        val rtlTaskbarOnly = computeDesktopCameraHudObstacleRects(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            placement = placement,
            desktopCameraHudVisible = false,
            taskbarWidthDp = 104.dp,
            taskbarHeightDp = 48.dp,
            hasDesktopTaskbar = false,
            isRtl = true,
        )
        assertEquals(listOf(rtlObstacles[1]), rtlTaskbarOnly)
    }

    @Test
    fun rtlBoundsClampHorizontallyWhenEndPaddingPlusWidthExceedsViewport() {
        val viewportWidth = 200.dp
        val viewportHeight = 600.dp
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 60.dp,
            panelBottomPaddingDp = 80.dp,
            taskbarEndPaddingDp = 150.dp,
            taskbarBottomPaddingDp = 6.dp,
            maxPanelWidthDp = 240.dp,
        )

        val panelRtl = placement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 300.dp,
            panelHeightDp = 148.dp,
            isRtl = true,
        )
        assertEquals(60f, panelRtl.left, 0.01f)
        assertEquals(200f, panelRtl.right, 0.01f)

        val taskbarRtl = placement.taskbarBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            taskbarWidthDp = 110.dp,
            taskbarHeightDp = 48.dp,
            isRtl = true,
        )
        assertEquals(150f, taskbarRtl.left, 0.01f)
        assertEquals(200f, taskbarRtl.right, 0.01f)

        // When endPadding itself exceeds viewportWidth, both left and right clamp to viewportWidth.
        val overflowPlacement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 260.dp,
            panelBottomPaddingDp = 80.dp,
            taskbarEndPaddingDp = 260.dp,
            taskbarBottomPaddingDp = 6.dp,
        )
        val overflowPanel = overflowPlacement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            isRtl = true,
        )
        val overflowTaskbar = overflowPlacement.taskbarBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            taskbarWidthDp = 110.dp,
            taskbarHeightDp = 48.dp,
            isRtl = true,
        )
        assertEquals(200f, overflowPanel.left, 0.01f)
        assertEquals(200f, overflowPanel.right, 0.01f)
        assertEquals(200f, overflowTaskbar.left, 0.01f)
        assertEquals(200f, overflowTaskbar.right, 0.01f)
    }

    @Test
    fun rtlPanelBoundsRespectsMaxPanelWidthCap() {
        val placement = DesktopCameraHudPlacement(
            panelEndPaddingDp = 12.dp,
            panelBottomPaddingDp = 72.dp,
            taskbarEndPaddingDp = 12.dp,
            taskbarBottomPaddingDp = 6.dp,
            maxPanelWidthDp = 180.dp,
        )

        val panelRtl = placement.panelBounds(
            viewportWidthDp = 1024.dp,
            viewportHeightDp = 768.dp,
            panelWidthDp = 260.dp,
            panelHeightDp = 148.dp,
            isRtl = true,
        )

        assertEquals(12f, panelRtl.left, 0.01f)
        assertEquals(12f + 180f, panelRtl.right, 0.01f)
    }

    @Test
    fun computeDefaultMinimapBoundsMirrorsHorizontallyInRtlAndKeepsLtrDefault() {
        val viewportWidth = 1280.dp
        val viewportHeight = 720.dp
        val minimapBudget = WorldMinimapBudget(
            widthDp = 180.dp,
            canvasSizeDp = 160.dp,
            totalHeightDp = 210.dp,
            collapsedToPill = false,
        )

        val defaultBounds = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            extraHorizontalInsetDp = 6.dp,
            minimapEndPadding = 10.dp,
            sideToolbarEndClearanceDp = 24.dp,
        )
        val ltrBounds = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            extraHorizontalInsetDp = 6.dp,
            minimapEndPadding = 10.dp,
            sideToolbarEndClearanceDp = 24.dp,
            isRtl = false,
        )
        val rtlBounds = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            extraHorizontalInsetDp = 6.dp,
            minimapEndPadding = 10.dp,
            sideToolbarEndClearanceDp = 24.dp,
            isRtl = true,
        )

        assertEquals(ltrBounds, defaultBounds)

        // LTR: physical top-right (effectiveEndInset = maxOf(10 + 6, 24) = 24)
        assertEquals(1280f - 24f - 180f, ltrBounds.left, 0.01f)
        assertEquals(1280f - 24f, ltrBounds.right, 0.01f)
        assertEquals(64f, ltrBounds.top, 0.01f)
        assertEquals(64f + 210f, ltrBounds.bottom, 0.01f)

        // RTL: physical top-left (exact horizontal mirror of LTR)
        assertEquals(24f, rtlBounds.left, 0.01f)
        assertEquals(24f + 180f, rtlBounds.right, 0.01f)
        assertEquals(ltrBounds.top, rtlBounds.top, 0.01f)
        assertEquals(ltrBounds.bottom, rtlBounds.bottom, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.right, rtlBounds.left, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.left, rtlBounds.right, 0.01f)
    }

    @Test
    fun computeDefaultMinimapBoundsClampsHorizontallyInNarrowRtlViewport() {
        val minimapBudget = WorldMinimapBudget(
            widthDp = 180.dp,
            canvasSizeDp = 160.dp,
            totalHeightDp = 200.dp,
            collapsedToPill = false,
        )

        val clamped = computeDefaultMinimapBounds(
            viewportWidthDp = 200.dp,
            viewportHeightDp = 600.dp,
            minimapTopClearance = 56.dp,
            minimapBudget = minimapBudget,
            minimapEndPadding = 60.dp,
            isRtl = true,
        )
        assertEquals(60f, clamped.left, 0.01f)
        assertEquals(200f, clamped.right, 0.01f)

        val overflow = computeDefaultMinimapBounds(
            viewportWidthDp = 200.dp,
            viewportHeightDp = 600.dp,
            minimapTopClearance = 56.dp,
            minimapBudget = minimapBudget,
            sideToolbarEndClearanceDp = 260.dp,
            isRtl = true,
        )
        assertEquals(200f, overflow.left, 0.01f)
        assertEquals(200f, overflow.right, 0.01f)
    }

    @Test
    fun computeProtectedTopEndBoundsMirrorsHorizontallyInRtlAndClamps() {
        val viewportWidth = 1280.dp

        val defaultBounds = computeProtectedTopEndBounds(
            viewportWidthDp = viewportWidth,
            measuredTopEndWidthDp = 140.dp,
            measuredTopEndHeightDp = 52.dp,
            extraHorizontalPadding = 12.dp,
            extraTopPadding = 6.dp,
        )
        val ltrBounds = computeProtectedTopEndBounds(
            viewportWidthDp = viewportWidth,
            measuredTopEndWidthDp = 140.dp,
            measuredTopEndHeightDp = 52.dp,
            extraHorizontalPadding = 12.dp,
            extraTopPadding = 6.dp,
            isRtl = false,
        )
        val rtlBounds = computeProtectedTopEndBounds(
            viewportWidthDp = viewportWidth,
            measuredTopEndWidthDp = 140.dp,
            measuredTopEndHeightDp = 52.dp,
            extraHorizontalPadding = 12.dp,
            extraTopPadding = 6.dp,
            isRtl = true,
        )

        assertEquals(ltrBounds, defaultBounds)

        // topEndMargin = 8 + 12 = 20, topEndWidth = 140
        assertEquals(1280f - 20f - 140f, ltrBounds.left, 0.01f)
        assertEquals(1280f - 20f, ltrBounds.right, 0.01f)
        assertEquals(20f, rtlBounds.left, 0.01f)
        assertEquals(20f + 140f, rtlBounds.right, 0.01f)
        assertEquals(ltrBounds.top, rtlBounds.top, 0.01f)
        assertEquals(ltrBounds.bottom, rtlBounds.bottom, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.right, rtlBounds.left, 0.01f)
        assertEquals(viewportWidth.value - ltrBounds.left, rtlBounds.right, 0.01f)

        // Narrow viewport clamping in RTL
        val clampedRtl = computeProtectedTopEndBounds(
            viewportWidthDp = 100.dp,
            measuredTopEndWidthDp = 140.dp,
            measuredTopEndHeightDp = 52.dp,
            extraHorizontalPadding = 12.dp,
            extraTopPadding = 6.dp,
            isRtl = true,
        )
        assertEquals(20f, clampedRtl.left, 0.01f)
        assertEquals(100f, clampedRtl.right, 0.01f)

        val overflowRtl = computeProtectedTopEndBounds(
            viewportWidthDp = 100.dp,
            measuredTopEndWidthDp = 140.dp,
            measuredTopEndHeightDp = 52.dp,
            extraHorizontalPadding = 120.dp,
            extraTopPadding = 6.dp,
            isRtl = true,
        )
        assertEquals(100f, overflowRtl.left, 0.01f)
        assertEquals(100f, overflowRtl.right, 0.01f)
    }

    @Test
    fun computeDesktopCameraHudPlacementIsSymmetricForMirroredRtlMinimapBounds() {
        val viewportWidth = 840.dp
        val viewportHeight = 480.dp
        val minimapBudget = WorldMinimapBudget(
            widthDp = 220.dp,
            canvasSizeDp = 200.dp,
            totalHeightDp = 270.dp,
            collapsedToPill = false,
        )
        val ltrMinimap = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            isRtl = false,
        )
        val rtlMinimap = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            isRtl = true,
        )

        val defaultPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 64.dp,
            hudBottomClearance = 72.dp,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = 160.dp,
            measuredBottomEndClusterWidth = 140.dp,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            minimapBounds = ltrMinimap,
        )
        val ltrPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 64.dp,
            hudBottomClearance = 72.dp,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = 160.dp,
            measuredBottomEndClusterWidth = 140.dp,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            minimapBounds = ltrMinimap,
            isRtl = false,
        )
        val rtlPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 64.dp,
            hudBottomClearance = 72.dp,
            bottomEndClusterVisible = true,
            measuredBottomEndClusterHeight = 160.dp,
            measuredBottomEndClusterWidth = 140.dp,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            minimapBounds = rtlMinimap,
            isRtl = true,
        )

        assertEquals(ltrPlacement, defaultPlacement)
        assertEquals(ltrPlacement.panelEndPaddingDp.value, rtlPlacement.panelEndPaddingDp.value, 0.01f)
        assertEquals(ltrPlacement.panelBottomPaddingDp.value, rtlPlacement.panelBottomPaddingDp.value, 0.01f)
        assertEquals(ltrPlacement.maxPanelWidthDp.value, rtlPlacement.maxPanelWidthDp.value, 0.01f)

        val ltrPanelRect = ltrPlacement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            isRtl = false,
        )
        val rtlPanelRect = rtlPlacement.panelBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            panelWidthDp = 220.dp,
            panelHeightDp = 148.dp,
            isRtl = true,
        )

        assertFalse("LTR panel must not overlap LTR minimap", ltrPanelRect.overlaps(ltrMinimap))
        assertFalse("RTL panel must not overlap RTL minimap", rtlPanelRect.overlaps(rtlMinimap))
        assertEquals(viewportWidth.value - ltrPanelRect.right, rtlPanelRect.left, 0.01f)
        assertEquals(viewportWidth.value - ltrPanelRect.left, rtlPanelRect.right, 0.01f)
        assertEquals(ltrPanelRect.top, rtlPanelRect.top, 0.01f)
        assertEquals(ltrPanelRect.bottom, rtlPanelRect.bottom, 0.01f)
        // Confirm endToClearMinimap actually shifted the panel past the minimap width
        assertTrue(
            "RTL placement should shift startward past rtlMinimap.right",
            rtlPlacement.panelEndPaddingDp.value >= rtlMinimap.right + HUD_SLOT_HORIZONTAL_GUTTER.value,
        )
    }

    @Test
    fun computeDesktopCameraHudPlacementMirrorsMinimapClearBudgetInRtl() {
        val viewportWidth = 520.dp
        val viewportHeight = 480.dp
        val minimapBudget = WorldMinimapBudget(
            widthDp = 220.dp,
            canvasSizeDp = 200.dp,
            totalHeightDp = 160.dp,
            collapsedToPill = false,
        )
        val ltrMinimap = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            isRtl = false,
        )
        val rtlMinimap = computeDefaultMinimapBounds(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            minimapTopClearance = 64.dp,
            minimapBudget = minimapBudget,
            isRtl = true,
        )

        val ltrPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 64.dp,
            hudBottomClearance = 72.dp,
            bottomEndClusterVisible = false,
            minimapBounds = ltrMinimap,
            sideToolbarStartClearanceDp = 40.dp,
            isRtl = false,
        )
        val rtlPlacement = computeDesktopCameraHudPlacement(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 64.dp,
            hudBottomClearance = 72.dp,
            bottomEndClusterVisible = false,
            minimapBounds = rtlMinimap,
            sideToolbarStartClearanceDp = 40.dp,
            isRtl = true,
        )

        // availableStartSpan = 520 - 10 - 220 = 290; budget = 290 - 40 - 8 = 242 (< DESKTOP_CAMERA_HUD_MAX_WIDTH = 280)
        assertEquals(242f, ltrPlacement.maxPanelWidthDp.value, 0.01f)
        assertEquals(ltrPlacement.maxPanelWidthDp.value, rtlPlacement.maxPanelWidthDp.value, 0.01f)
    }
}
