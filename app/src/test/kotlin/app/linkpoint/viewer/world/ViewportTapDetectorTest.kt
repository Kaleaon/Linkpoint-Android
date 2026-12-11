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

    @Test
    fun pointerDownStartsViewportDragWhenAnotherPointerIsOnComposeControls() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)

        // Pointer 0 is held on Compose joystick; pointer 1 lands on the 3D viewport.
        assertEquals(1, detector.onPointerDown(pointerId = 1, x = 500f, y = 400f, eventTimeMs = 1_000L))

        // Move event contains both pointer 0 (joystick) and pointer 1 (viewport).
        // Detector must ONLY track owned pointer 1 and never latch pinch-zoom.
        val cross = detector.onPointersMove { pid ->
            when (pid) {
                1 -> 530f to 400f
                else -> null
            }
        }
        assertTrue(cross.isDragging)
        assertFalse(cross.isPinching)
        assertEquals(0f, cross.panDx, 0f)

        val drag = detector.onPointersMove { pid ->
            when (pid) {
                1 -> 555f to 415f
                else -> null
            }
        }
        assertTrue(drag.isDragging)
        assertFalse(drag.isPinching)
        assertEquals(25f, drag.panDx, 1e-5f)
        assertEquals(15f, drag.panDy, 1e-5f)

        // Unowned pointer 0 lifting must NOT cancel or end viewport pointer 1's drag.
        assertFalse(detector.onPointerUp(pointerId = 0, x = 80f, y = 700f, eventTimeMs = 1_100L))
        assertEquals(1, detector.ownedPointerCount)

        val dragAfterJoystickUp = detector.onPointersMove { pid ->
            when (pid) {
                1 -> 570f to 420f
                else -> null
            }
        }
        assertTrue(dragAfterJoystickUp.isDragging)
        assertFalse(dragAfterJoystickUp.isPinching)
        assertEquals(15f, dragAfterJoystickUp.panDx, 1e-5f)
        assertEquals(5f, dragAfterJoystickUp.panDy, 1e-5f)

        assertFalse(detector.onPointerUp(pointerId = 1, x = 570f, y = 420f, eventTimeMs = 1_150L))
        assertEquals(0, detector.ownedPointerCount)
    }

    @Test
    fun twoViewportOwnedPointersPinchAndHandOffCleanlyOnLift() {
        val detector = ViewportTapDetector(touchSlopPx = 20f, tapMaxDurationMs = 300L)

        assertEquals(1, detector.onPointerDown(pointerId = 2, x = 300f, y = 300f, eventTimeMs = 2_000L))
        assertEquals(2, detector.onPointerDown(pointerId = 5, x = 400f, y = 300f, eventTimeMs = 2_010L))

        val pinch = detector.onPointersMove { pid ->
            when (pid) {
                2 -> 250f to 300f
                5 -> 450f to 300f
                else -> null
            }
        }
        assertTrue(pinch.isPinching)
        assertEquals(2.0f, pinch.pinchRatio, 1e-5f)

        // Lift primary pointer 2; remaining pointer 5 stays anchored with no jump.
        detector.updateOwnedPointer(5, 450f, 300f)
        assertFalse(detector.onPointerUp(pointerId = 2, x = 250f, y = 300f, eventTimeMs = 2_050L))
        assertEquals(1, detector.ownedPointerCount)

        val handoffDrag = detector.onPointersMove { pid ->
            if (pid == 5) 462f to 308f else null
        }
        assertTrue(handoffDrag.isDragging)
        assertFalse(handoffDrag.isPinching)
        assertEquals(12f, handoffDrag.panDx, 1e-5f)
        assertEquals(8f, handoffDrag.panDy, 1e-5f)

        assertFalse(detector.onPointerUp(pointerId = 5, x = 462f, y = 308f, eventTimeMs = 2_080L))
        assertEquals(0, detector.ownedPointerCount)
    }
}
