package app.linkpoint.viewer.world

import org.junit.Assert.*
import org.junit.Test

class ViewportTapDetectorTest {

    @Test
    fun shortSingleFingerTapFiresWithoutCameraPan() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)
        detector.onDown(x = 200f, y = 300f, eventTimeMs = 1_000L)

        // Small finger micro-jitter inside touchSlopPx must not pan camera or cancel tap.
        val jitter1 = detector.onMove(x = 206f, y = 305f, pointerCount = 1)
        assertFalse(jitter1.isDragging)
        assertEquals(0f, jitter1.panDx, 0f)
        assertEquals(0f, jitter1.panDy, 0f)

        val jitter2 = detector.onMove(x = 210f, y = 308f, pointerCount = 1)
        assertFalse(jitter2.isDragging)
        assertEquals(0f, jitter2.panDx, 0f)
        assertEquals(0f, jitter2.panDy, 0f)

        assertTrue(detector.onUp(x = 210f, y = 308f, eventTimeMs = 1_140L))
    }

    @Test
    fun cameraDragPastSlopPansSmoothlyAndNeverFiresTap() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)
        detector.onDown(x = 100f, y = 100f, eventTimeMs = 2_000L)

        // Cross slop (dx = 25 > 20): anchors drag without jumping by 25px on the crossing event.
        val cross = detector.onMove(x = 125f, y = 100f, pointerCount = 1)
        assertTrue(cross.isDragging)
        assertFalse(cross.isPinching)
        assertEquals(0f, cross.panDx, 0f)
        assertEquals(0f, cross.panDy, 0f)

        // Next move emits exact incremental delta.
        val drag = detector.onMove(x = 140f, y = 112f, pointerCount = 1)
        assertTrue(drag.isDragging)
        assertEquals(15f, drag.panDx, 1e-5f)
        assertEquals(12f, drag.panDy, 1e-5f)

        // Even if the user drags back to the original down point within 300ms, it is NOT a tap!
        detector.onMove(x = 100f, y = 100f, pointerCount = 1)
        assertFalse(detector.onUp(x = 100f, y = 100f, eventTimeMs = 2_180L))
    }

    @Test
    fun twoFingerPinchZoomNeverFiresAccidentalTap() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)
        detector.onDown(x = 400f, y = 500f, eventTimeMs = 3_000L)
        detector.onPointerDown(spreadPx = 120f)

        val pinch = detector.onMove(x = 402f, y = 501f, pointerCount = 2, spreadPx = 180f)
        assertTrue(pinch.isDragging)
        assertTrue(pinch.isPinching)
        assertEquals(1.5f, pinch.pinchRatio, 1e-5f)

        detector.onPointerUp(remainingX = 401f, remainingY = 500f)
        // Quick release right at initial coordinates must NEVER fire tap after pinch!
        assertFalse(detector.onUp(x = 401f, y = 500f, eventTimeMs = 3_120L))
    }

    @Test
    fun longPressAndCancelNeverFireTap() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)

        // Long press (> 300ms) with zero movement does not fire tap.
        detector.onDown(x = 50f, y = 50f, eventTimeMs = 5_000L)
        assertFalse(detector.onUp(x = 50f, y = 50f, eventTimeMs = 5_450L))

        // Cancelled gesture does not fire tap.
        detector.onDown(x = 50f, y = 50f, eventTimeMs = 6_000L)
        detector.onCancel()
        assertFalse(detector.onUp(x = 50f, y = 50f, eventTimeMs = 6_050L))
    }
}
