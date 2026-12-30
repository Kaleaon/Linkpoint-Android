package app.linkpoint.viewer.ui.components

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SystemGestureExclusionTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun returnsZeroRectForNonPositiveCanvasDimensionsOrInvalidMaxHeight() {
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize.Zero, 400f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(0, 300), 400f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 0), 400f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(-10, 300), 400f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, -10), 400f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 300), 0f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 300), -50f))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 300), Float.NaN))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 300), Float.POSITIVE_INFINITY))
        assertEquals(Rect.Zero, computeCenteredEdgeGestureExclusionRect(IntSize(300, 300), Float.NEGATIVE_INFINITY))
    }

    @Test
    fun coversFullCanvasWhenHeightIsUnderOrEqualToCap() {
        val underCap = computeCenteredEdgeGestureExclusionRect(
            canvasSize = IntSize(width = 360, height = 160),
            maxVerticalHeightPx = 200f,
        )
        assertEquals(0f, underCap.left, 0.001f)
        assertEquals(0f, underCap.top, 0.001f)
        assertEquals(360f, underCap.right, 0.001f)
        assertEquals(160f, underCap.bottom, 0.001f)

        val exactCap = computeCenteredEdgeGestureExclusionRect(
            canvasSize = IntSize(width = 400, height = 200),
            maxVerticalHeightPx = 200f,
        )
        assertEquals(0f, exactCap.left, 0.001f)
        assertEquals(0f, exactCap.top, 0.001f)
        assertEquals(400f, exactCap.right, 0.001f)
        assertEquals(200f, exactCap.bottom, 0.001f)
    }

    @Test
    fun clampsAndCentersVerticallyWhenCanvasExceedsCap() {
        val rect = computeCenteredEdgeGestureExclusionRect(
            canvasSize = IntSize(width = 400, height = 360),
            maxVerticalHeightPx = 200f,
        )
        assertEquals(0f, rect.left, 0.001f)
        assertEquals(400f, rect.right, 0.001f)
        assertEquals(80f, rect.top, 0.001f)
        assertEquals(280f, rect.bottom, 0.001f)
        assertEquals(200f, rect.height, 0.001f)
        assertEquals(180f, (rect.top + rect.bottom) * 0.5f, 0.001f)
    }
}
