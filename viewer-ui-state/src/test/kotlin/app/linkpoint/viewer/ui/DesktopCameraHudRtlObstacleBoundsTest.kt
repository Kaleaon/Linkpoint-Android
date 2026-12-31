package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure JVM unit tests verifying RTL horizontal mirroring and clamping for
 * [DesktopCameraHudPlacement.panelBounds], [DesktopCameraHudPlacement.taskbarBounds], and
 * [computeDesktopCameraHudObstacleRects].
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
}
