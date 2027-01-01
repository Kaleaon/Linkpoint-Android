package app.linkpoint.viewer.world

import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTouchControllerTest {

    private class RecordingView : View(null) {
        var performClickCount = 0

        override fun performClick(): Boolean {
            performClickCount++
            return true
        }
    }

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun pinchZoomRoutesThroughCameraRigZoomAndClampsToMinAndMaxDistance() {
        val rig = CameraRig().apply { distance = 50f }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        controller.handlePointerDown(pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 400f, eventTimeMs = 1_010L)

        // Pinch together (spread 200 -> 100, ratio 0.5): would push to 100m, must clamp to MAX_DISTANCE (64f).
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 250f to 400f
                1 -> 350f to 400f
                else -> null
            }
        }
        assertEquals(CameraRig.MAX_DISTANCE, rig.distance, 1e-4f)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Spread fingers wide (spread 100 -> 600, ratio 6.0) repeatedly to enter Mouselook via CameraRig.zoom.
        rig.distance = 2.0f
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 100f to 400f
                1 -> 500f to 400f
                else -> null
            }
        }
        assertEquals(CameraRig.MIN_DISTANCE, rig.distance, 1e-4f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Smooth multi-frame pinch-out while in Mouselook exits back to ORBIT through CameraRig.zoom.
        var spread = 400f
        repeat(8) {
            spread *= 0.94f
            controller.handlePointersMove { pid ->
                when (pid) {
                    0 -> 300f - spread / 2f to 400f
                    1 -> 300f + spread / 2f to 400f
                    else -> null
                }
            }
        }
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(rig.distance >= CameraRig.MIN_DISTANCE)
    }

    @Test
    fun hudEditModeScalesAndPansHudWithoutMutatingCameraRig() {
        val rig = CameraRig().apply {
            distance = 8.0f
            yaw = 0.5f
        }
        var hudScale = 1.0f
        var hudOffsetX = 0f
        var hudOffsetY = 0f
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { true },
            onHudPinch = { ratio -> hudScale = (hudScale * ratio).coerceIn(0.4f, 1.9f) },
            onHudPan = { dx, dy, h ->
                val unit = h / 2f
                hudOffsetX = (hudOffsetX - dx / unit).coerceIn(-1.5f, 1.5f)
                hudOffsetY = (hudOffsetY - dy / unit).coerceIn(-1.5f, 1.5f)
            },
        )

        // Single-finger HUD pan leaves camera yaw unchanged.
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        controller.handlePointersMove(viewHeight = 1000) { if (it == 0) 225f to 200f else null }
        controller.handlePointersMove(viewHeight = 1000) { if (it == 0) 275f to 250f else null }
        assertEquals(0.5f, rig.yaw, 1e-5f)
        assertTrue(hudOffsetX < 0f)
        assertTrue(hudOffsetY < 0f)

        // Two-finger HUD pinch scales HUD within bounds and leaves camera distance unchanged.
        controller.handlePointerDown(pointerId = 1, x = 375f, y = 250f, eventTimeMs = 1_050L)
        controller.handlePointersMove(viewHeight = 1000) { pid ->
            when (pid) {
                0 -> 275f to 250f

                1 -> 575f to 250f

                // spread 100 -> 300 (ratio 3.0 -> clamped to 1.9)
                else -> null
            }
        }
        assertEquals(1.9f, hudScale, 1e-5f)
        assertEquals(8.0f, rig.distance, 1e-5f)
    }

    @Test
    fun performClickIsCalledOnTapAndNotOnDragOrPinchGestures() {
        val rig = CameraRig()
        var fallbackTapCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            tapMaxDurationMs = 300L,
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
        )
        val view = RecordingView()

        // 1. Short single-finger tap within touch slop invokes performClick().
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 1_000L)
        controller.handlePointersMove { pid -> if (pid == 0) 204f to 303f else null }
        val tapped = controller.finishPointerUp(view, pointerId = 0, x = 204f, y = 303f, eventTimeMs = 1_120L)
        assertTrue("Short single-finger tap must be recognized", tapped)
        assertEquals("performClick() must be called once on tap", 1, view.performClickCount)
        assertEquals("Fallback tap callback must run for non-WorldSurfaceView", 1, fallbackTapCount)

        // 2. Single-finger drag exceeding touch slop must NOT invoke performClick().
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 2_000L)
        controller.handlePointersMove { pid -> if (pid == 0) 240f to 300f else null }
        val dragTapped = controller.finishPointerUp(view, pointerId = 0, x = 240f, y = 300f, eventTimeMs = 2_100L)
        assertFalse("Drag gesture must not be recognized as tap", dragTapped)
        assertEquals("performClick() must not be called on drag", 1, view.performClickCount)
        assertEquals(1, fallbackTapCount)

        // 3. Two-finger pinch gesture must NOT invoke performClick() on either pointer lift.
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 3_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 300f, eventTimeMs = 3_020L)
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 150f to 300f
                1 -> 450f to 300f
                else -> null
            }
        }
        val firstLiftTapped = controller.finishPointerUp(view, pointerId = 1, x = 450f, y = 300f, eventTimeMs = 3_080L)
        val secondLiftTapped = controller.finishPointerUp(view, pointerId = 0, x = 150f, y = 300f, eventTimeMs = 3_120L)
        assertFalse("Secondary pinch lift must not trigger tap", firstLiftTapped)
        assertFalse("Final pinch lift must not trigger tap", secondLiftTapped)
        assertEquals("performClick() must not be called on pinch", 1, view.performClickCount)
        assertEquals(1, fallbackTapCount)
    }

    @Test
    fun bothRenderersUseSharedViewportTouchControllerWithoutDirectDistanceMutation() {
        val filament = loadPackage("world", "app.linkpoint.viewer.world")
        val gles = loadPackage("world", "app.linkpoint.viewer.world.gles")
        val surface = loadPackage("world", "app.linkpoint.viewer.world")

        assertTrue("WorldRenderer must use shared ViewportTouchController", filament.contains("ViewportTouchController("))
        assertTrue(
            "GlesWorldRenderer must use shared ViewportTouchController",
            gles.contains("attachViewportSurfaceListeners(") && filament.contains("createViewportTouchController("),
        )
        assertFalse("WorldRenderer must not bypass CameraRig.zoom with 1.5f..80f", filament.contains(".coerceIn(1.5f, 80f)"))
        assertFalse("GlesWorldRenderer must not bypass CameraRig.zoom with 1.5f..80f", gles.contains(".coerceIn(1.5f, 80f)"))
        assertTrue(
            "WorldSurfaceView must override performClick() calling super.performClick()",
            surface.contains("override fun performClick(): Boolean") && surface.contains("super.performClick()"),
        )
    }

    @Test
    fun twoFingerParallelDragEntersFreePanAndUpdatesFreeOffsetWithoutTurningYaw() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 10f
            yaw = 0.4f
        }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 300f, eventTimeMs = 1_010L)

        // Small parallel drift inside deadzone does not switch out of ORBIT.
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 206f to 304f
                1 -> 406f to 304f
                else -> null
            }
        }
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(0f, rig.freeOffset.x, 1e-5f)
        assertEquals(0f, rig.freeOffset.y, 1e-5f)
        assertEquals(0f, rig.freeOffset.z, 1e-5f)

        // Crossing deadzone engages two-finger pan into FREE_PAN and moves freeOffset.
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 246f to 334f
                1 -> 446f to 334f
                else -> null
            }
        }
        assertEquals(CameraMode.FREE_PAN, rig.mode)
        assertEquals(0.4f, rig.yaw, 1e-5f)
        assertTrue(
            "Two-finger horizontal drag must move lateral freeOffset",
            kotlin.math.abs(rig.freeOffset.x) > 1e-3f || kotlin.math.abs(rig.freeOffset.y) > 1e-3f,
        )
        assertTrue("Two-finger vertical drag must move vertical freeOffset", rig.freeOffset.z > 1e-3f)
    }

    @Test
    fun pinchZoomWithSmallMidpointDriftPreservesOrbitAndEntersMouselook() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 2.0f
        }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        // Initial midpoint (300, 400), spread 200.
        controller.handlePointerDown(pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 400f, eventTimeMs = 1_010L)

        // Spread wide with 5px accidental midpoint drift (inside TWO_FINGER_PAN_DEADZONE_PX).
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 105f to 403f
                1 -> 505f to 403f
                else -> null
            }
        }
        assertEquals(CameraRig.MIN_DISTANCE, rig.distance, 1e-4f)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(0f, rig.freeOffset.x, 1e-5f)
        assertEquals(0f, rig.freeOffset.y, 1e-5f)
        assertEquals(0f, rig.freeOffset.z, 1e-5f)
    }

    @Test
    fun twoFingerPanInMouselookNeverEntersFreePan() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            distance = CameraRig.MIN_DISTANCE
        }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 300f, eventTimeMs = 1_010L)

        // Large parallel two-finger pan while in MOUSELOOK must stay in MOUSELOOK.
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 320f to 380f
                1 -> 520f to 380f
                else -> null
            }
        }
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(0f, rig.freeOffset.x, 1e-5f)
        assertEquals(0f, rig.freeOffset.y, 1e-5f)
        assertEquals(0f, rig.freeOffset.z, 1e-5f)
    }

    @Test
    fun hudEditModeIsolatesTwoFingerPanFromCameraRig() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 8.0f
        }
        var pinchCalls = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { true },
            onHudPinch = { pinchCalls++ },
        )

        controller.handlePointerDown(pointerId = 0, x = 200f, y = 300f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 400f, y = 300f, eventTimeMs = 1_010L)
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 300f to 380f
                1 -> 550f to 380f
                else -> null
            }
        }

        assertEquals(1, pinchCalls)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(8.0f, rig.distance, 1e-5f)
        assertEquals(0f, rig.freeOffset.x, 1e-5f)
        assertEquals(0f, rig.freeOffset.y, 1e-5f)
        assertEquals(0f, rig.freeOffset.z, 1e-5f)
    }

    @Test
    fun thirdPointerHandoffDoesNotJumpCameraFreeOffset() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 10f
            yaw = 0f
        }
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        controller.handlePointerDown(pointerId = 0, x = 100f, y = 200f, eventTimeMs = 1_000L)
        controller.handlePointerDown(pointerId = 1, x = 300f, y = 200f, eventTimeMs = 1_010L)

        // Engage pan with pointers (0, 1).
        controller.handlePointersMove { pid ->
            when (pid) {
                0 -> 140f to 220f
                1 -> 340f to 220f
                else -> null
            }
        }
        assertEquals(CameraMode.FREE_PAN, rig.mode)
        val offsetBeforeThird = rig.freeOffset

        // Add pointer 2 far away and lift pointer 0: midpoint re-anchors to (1, 2) with no jump.
        controller.handlePointerDown(pointerId = 2, x = 900f, y = 900f, eventTimeMs = 1_020L)
        controller.handlePointerUp(pointerId = 0, x = 140f, y = 220f, eventTimeMs = 1_030L)

        // Zero-movement frame after handoff leaves freeOffset identical.
        controller.handlePointersMove { pid ->
            when (pid) {
                1 -> 340f to 220f
                2 -> 900f to 900f
                else -> null
            }
        }
        assertEquals(offsetBeforeThird.x, rig.freeOffset.x, 1e-5f)
        assertEquals(offsetBeforeThird.y, rig.freeOffset.y, 1e-5f)
        assertEquals(offsetBeforeThird.z, rig.freeOffset.z, 1e-5f)
    }

    @Test
    fun secondaryPointerHudGrabCancelsActiveViewportDragWithoutCameraJumpOrTap() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 10f
            yaw = 0.25f
        }
        val grabDownCoords = ArrayList<Pair<Float, Float>>()
        val grabMoveCoords = ArrayList<Pair<Float, Float>>()
        val grabUpCoords = ArrayList<Pair<Float, Float>>()
        var grabCancelCount = 0
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, x, y ->
                if (x >= 700f) {
                    grabDownCoords += x to y
                    true
                } else {
                    false
                }
            },
            onHudGrabMove = { _, x, y -> grabMoveCoords += x to y },
            onHudGrabUp = { _, x, y -> grabUpCoords += x to y },
            onHudGrabCancel = { grabCancelCount++ },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
        )
        val view = RecordingView()

        // Primary finger starts a 3D viewport drag.
        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        controller.dispatchMove(view, viewHeight = 900) { pid -> if (pid == 0) 240f to 400f else null }
        controller.dispatchMove(view, viewHeight = 900) { pid -> if (pid == 0) 300f to 400f else null }
        val yawAfterDrag = rig.yaw
        assertTrue("Primary viewport drag must rotate camera", kotlin.math.abs(yawAfterDrag - 0.25f) > 1e-4f)

        // Secondary finger lands on a HUD: starts HUD grab and cancels the active viewport drag.
        controller.dispatchPointerDown(view, pointerId = 1, x = 800f, y = 200f, eventTimeMs = 1_050L)
        assertEquals(listOf(800f to 200f), grabDownCoords)

        // Subsequent moves route exclusively to the HUD grab pointer and leave camera yaw untouched.
        controller.dispatchMove(view, viewHeight = 900) { pid ->
            when (pid) {
                0 -> 450f to 400f
                1 -> 825f to 215f
                else -> null
            }
        }
        assertEquals(listOf(825f to 215f), grabMoveCoords)
        assertEquals(yawAfterDrag, rig.yaw, 1e-5f)

        // Lifting the non-HUD primary finger neither ends the HUD grab nor fires a tap.
        controller.dispatchPointerUp(view, pointerId = 0, x = 450f, y = 400f, eventTimeMs = 1_080L)
        assertTrue(grabUpCoords.isEmpty())
        assertEquals(0, grabCancelCount)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)

        // Lifting the HUD grab finger releases the HUD grab cleanly without firing a viewport tap.
        controller.dispatchUp(view, pointerId = 1, x = 830f, y = 220f, eventTimeMs = 1_120L)
        assertEquals(listOf(830f to 220f), grabUpCoords)
        assertEquals(0, grabCancelCount)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
        assertEquals(yawAfterDrag, rig.yaw, 1e-5f)
    }

    @Test
    fun missingHudGrabPointerOnMoveCancelsGrabAndAllowsRecovery() {
        val rig = CameraRig()
        var grabCancelCount = 0
        val grabMoveCoords = ArrayList<Pair<Float, Float>>()
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, x, _ -> x >= 700f },
            onHudGrabMove = { _, x, y -> grabMoveCoords += x to y },
            onHudGrabCancel = { grabCancelCount++ },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
        )
        val view = RecordingView()

        // Start HUD grab on pointer 1.
        controller.dispatchDown(view, pointerId = 1, x = 750f, y = 300f, eventTimeMs = 1_000L)

        // Pointer 1 vanishes during ACTION_MOVE (findPointerIndex returns -1 -> lookup returns null).
        controller.dispatchMove(view, viewHeight = 900) { null }
        assertEquals(1, grabCancelCount)
        assertTrue(grabMoveCoords.isEmpty())

        // Subsequent tap outside the HUD works normally once the stale grab is cleared.
        controller.dispatchDown(view, pointerId = 2, x = 200f, y = 300f, eventTimeMs = 2_000L)
        controller.dispatchUp(view, pointerId = 2, x = 202f, y = 301f, eventTimeMs = 2_050L)
        assertEquals(1, view.performClickCount)
        assertEquals(1, fallbackTapCount)
    }

    @Test
    fun mismatchedPointerOnActionUpCancelsHudGrabInsteadOfReleasingAtWrongCoords() {
        val rig = CameraRig()
        var grabUpCount = 0
        var grabCancelCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, _, _ -> true },
            onHudGrabUp = { _, _, _ -> grabUpCount++ },
            onHudGrabCancel = { grabCancelCount++ },
        )
        val view = RecordingView()

        // Start HUD grab on pointer 1, then receive ACTION_UP for a different pointer ID (0).
        controller.dispatchDown(view, pointerId = 1, x = 750f, y = 300f, eventTimeMs = 1_000L)
        controller.dispatchUp(view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_050L)
        assertEquals(0, grabUpCount)
        assertEquals(1, grabCancelCount)
    }

    @Test
    fun stylusPrimarySideButtonOpensContextMenuWithoutOrbitingOrClicking() {
        val rig = CameraRig().apply {
            yaw = 0.25f
            pitch = 0.10f
            distance = 6.0f
        }
        val contextClicks = mutableListOf<Pair<Float, Float>>()
        var fallbackTapCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onStylusPrimaryButton = { _, x, y ->
                contextClicks += x to y
                true
            },
        )
        val view = RecordingView()

        // Press with TOOL_TYPE_STYLUS + BUTTON_STYLUS_PRIMARY, drag far past touch slop, then release.
        controller.dispatchDown(
            v = view,
            pointerId = 0,
            x = 320f,
            y = 480f,
            eventTimeMs = 1_000L,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY,
        )
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 460f to 620f else null }
        controller.dispatchUp(view, pointerId = 0, x = 460f, y = 620f, eventTimeMs = 1_060L)

        assertEquals(listOf(320f to 480f), contextClicks)
        assertEquals(0.25f, rig.yaw, 1e-5f)
        assertEquals(0.10f, rig.pitch, 1e-5f)
        assertEquals(6.0f, rig.distance, 1e-5f)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)

        // TOOL_TYPE_ERASER + BUTTON_STYLUS_PRIMARY also opens context menu without orbiting.
        controller.dispatchDown(
            v = view,
            pointerId = 1,
            x = 150f,
            y = 220f,
            eventTimeMs = 2_000L,
            toolType = MotionEvent.TOOL_TYPE_ERASER,
            buttonState = MotionEvent.BUTTON_STYLUS_PRIMARY,
        )
        controller.dispatchUp(view, pointerId = 1, x = 150f, y = 220f, eventTimeMs = 2_040L)
        assertEquals(listOf(320f to 480f, 150f to 220f), contextClicks)
        assertEquals(0, view.performClickCount)

        // Normal stylus drag without side button still orbits camera normally.
        controller.dispatchDown(
            v = view,
            pointerId = 2,
            x = 300f,
            y = 300f,
            eventTimeMs = 3_000L,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
            buttonState = 0,
        )
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 2) 340f to 300f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 2) 420f to 300f else null }
        controller.dispatchUp(view, pointerId = 2, x = 420f, y = 300f, eventTimeMs = 3_120L)
        assertTrue(rig.yaw != 0.25f)
        assertEquals(2, contextClicks.size)
    }

    @Test
    fun doubleTapDefersAndSuppressesSingleTapPerformClick() {
        val rig = CameraRig()
        var fallbackTapCount = 0
        val doubleTaps = ArrayList<Pair<Float, Float>>()
        val scheduled = ArrayList<Pair<Long, Runnable>>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            tapMaxDurationMs = 300L,
            doubleTapTimeoutMs = 300L,
            doubleTapSlopPx = 80f,
            isDoubleTapEnabled = { true },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onFallbackDoubleTap = { _, x, y -> doubleTaps += x to y },
            postDelayedAction = { _, delayMs, runnable -> scheduled += delayMs to runnable },
            cancelDelayedAction = { _, runnable -> scheduled.removeAll { it.second === runnable } },
        )
        val view = RecordingView()

        // Tap 1: single-tap confirmation must be deferred, not dispatched immediately.
        controller.dispatchDown(view, pointerId = 0, x = 320f, y = 240f, eventTimeMs = 1_000L)
        controller.dispatchUp(view, pointerId = 0, x = 322f, y = 241f, eventTimeMs = 1_060L)
        assertEquals("First tap must be deferred while double-tap is enabled", 0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
        assertEquals(1, scheduled.size)
        assertEquals(300L, scheduled[0].first)

        // Tap 2 within window: cancels pending single-tap and fires double-tap only.
        controller.dispatchDown(view, pointerId = 0, x = 326f, y = 244f, eventTimeMs = 1_200L)
        assertTrue("Second tap down must cancel pending single-tap runnable", scheduled.isEmpty())
        controller.dispatchUp(view, pointerId = 0, x = 326f, y = 244f, eventTimeMs = 1_250L)
        assertEquals("Single-tap performClick must NEVER fire during double-tap", 0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
        assertEquals(1, doubleTaps.size)
        assertEquals(326f, doubleTaps[0].first, 1e-4f)
        assertEquals(244f, doubleTaps[0].second, 1e-4f)
    }

    @Test
    fun singleTapConfirmsAfterDoubleTapTimeoutAndZeroDelayWhenDisabled() {
        val rig = CameraRig()
        var doubleTapEnabled = true
        var fallbackTapCount = 0
        var doubleTapCount = 0
        val scheduled = ArrayList<Runnable>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            tapMaxDurationMs = 300L,
            doubleTapTimeoutMs = 300L,
            isDoubleTapEnabled = { doubleTapEnabled },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onFallbackDoubleTap = { _, _, _ -> doubleTapCount++ },
            postDelayedAction = { _, _, runnable -> scheduled += runnable },
            cancelDelayedAction = { _, runnable -> scheduled.removeAll { it === runnable } },
        )
        val view = RecordingView()

        // 1. With double-tap enabled, single tap fires once the timeout expires.
        controller.dispatchDown(view, pointerId = 0, x = 150f, y = 250f, eventTimeMs = 1_000L)
        controller.dispatchUp(view, pointerId = 0, x = 150f, y = 250f, eventTimeMs = 1_050L)
        assertEquals(0, view.performClickCount)
        assertEquals(1, scheduled.size)
        scheduled.removeAt(0).run()
        assertEquals(1, view.performClickCount)
        assertEquals(1, fallbackTapCount)
        assertEquals(0, doubleTapCount)

        // 2. With double-tap disabled (DoubleTapLandAction.NONE), single tap fires immediately with zero delay.
        doubleTapEnabled = false
        controller.dispatchDown(view, pointerId = 0, x = 150f, y = 250f, eventTimeMs = 1_120L)
        controller.dispatchUp(view, pointerId = 0, x = 150f, y = 250f, eventTimeMs = 1_160L)
        assertTrue("No delayed runnable should be posted when double-tap is disabled", scheduled.isEmpty())
        assertEquals(2, view.performClickCount)
        assertEquals(2, fallbackTapCount)
        assertEquals(0, doubleTapCount)
    }

    @Test
    fun hudGrabBypassesDoubleTapDeferralAndCancelClearsPendingSingleTap() {
        val rig = CameraRig()
        var hudIntercept = false
        var hudGrabUpCount = 0
        var doubleTapCount = 0
        val scheduled = ArrayList<Runnable>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            doubleTapTimeoutMs = 300L,
            onHudGrabDown = { _, _, _ -> hudIntercept },
            onHudGrabUp = { _, _, _ -> hudGrabUpCount++ },
            isDoubleTapEnabled = { true },
            onFallbackDoubleTap = { _, _, _ -> doubleTapCount++ },
            postDelayedAction = { _, _, runnable -> scheduled += runnable },
            cancelDelayedAction = { _, runnable -> scheduled.removeAll { it === runnable } },
        )
        val view = RecordingView()

        // Single tap on world schedules deferred click; cancel clears it.
        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        controller.dispatchUp(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_040L)
        assertEquals(1, scheduled.size)
        controller.dispatchCancel()
        assertTrue("Cancel must clear pending deferred single tap", scheduled.isEmpty())

        // HUD grab bypasses double-tap completely.
        hudIntercept = true
        controller.dispatchDown(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_100L)
        controller.dispatchUp(view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_140L)
        assertEquals(1, hudGrabUpCount)
        assertTrue(scheduled.isEmpty())
        assertEquals(0, doubleTapCount)
    }

    @Test
    fun gizmoGrabCapturesPointerIdAndFallsThroughToCameraOrbitOnMiss() {
        val rig = CameraRig().apply { yaw = 0.25f }
        var gizmoIntercept = true
        val moveCoords = mutableListOf<Pair<Float, Float>>()
        var lastToolType = -1
        var grabUpCount = 0
        var grabCancelCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onGizmoGrabDown = { _, _, _, toolType ->
                lastToolType = toolType
                gizmoIntercept
            },
            onGizmoGrabMove = { _, x, y -> moveCoords += x to y },
            onGizmoGrabUp = { _, _, _ -> grabUpCount++ },
            onGizmoGrabCancel = { grabCancelCount++ },
        )
        val view = RecordingView()

        // 1. Hit on gizmo claims pointer, forwards toolType & moves without mutating camera yaw, and ignores secondary pointer.
        controller.dispatchDown(
            v = view,
            pointerId = 5,
            x = 300f,
            y = 400f,
            eventTimeMs = 1_000L,
            toolType = MotionEvent.TOOL_TYPE_STYLUS,
        )
        assertTrue(controller.isPointerGestureActive)
        assertEquals(MotionEvent.TOOL_TYPE_STYLUS, lastToolType)
        controller.dispatchPointerDown(view, pointerId = 6, x = 500f, y = 400f, eventTimeMs = 1_010L)
        controller.dispatchMove(view, viewHeight = 1000) { pid ->
            when (pid) {
                5 -> 340f to 410f
                6 -> 540f to 410f
                else -> null
            }
        }
        assertEquals(listOf(340f to 410f), moveCoords)
        assertEquals(0.25f, rig.yaw, 1e-5f)

        // Lifting non-owner pointer does not release gizmo grab; lifting owner releases it.
        controller.dispatchPointerUp(view, pointerId = 6, x = 540f, y = 410f, eventTimeMs = 1_020L)
        assertEquals(0, grabUpCount)
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchUp(view, pointerId = 5, x = 340f, y = 410f, eventTimeMs = 1_030L)
        assertEquals(1, grabUpCount)
        assertFalse(controller.isPointerGestureActive)

        // 2. Cancel during gizmo grab invokes onGizmoGrabCancel cleanly.
        controller.dispatchDown(view, pointerId = 7, x = 300f, y = 400f, eventTimeMs = 2_000L)
        controller.dispatchCancel()
        assertEquals(1, grabCancelCount)
        assertFalse(controller.isPointerGestureActive)

        // 3. Miss on gizmo falls through to normal camera orbit.
        gizmoIntercept = false
        controller.dispatchDown(view, pointerId = 8, x = 100f, y = 100f, eventTimeMs = 3_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 8) 140f to 100f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 8) 200f to 100f else null }
        controller.dispatchUp(view, pointerId = 8, x = 200f, y = 100f, eventTimeMs = 3_080L)
        assertTrue("Missed gizmo drag must still orbit the camera", rig.yaw != 0.25f)
        assertEquals(1, grabUpCount)
    }

    @Test
    fun singleFingerTouchDragAndAltPrimaryMouseOrbitApplyLookPreferences() {
        val baseTouchRig = CameraRig().apply {
            yaw = 0f
            pitch = 0.2f
        }
        val invertedTouchRig = CameraRig().apply {
            yaw = 0f
            pitch = 0.2f
            lookPreferences = CameraLookPreferences(sensitivity = 2.0f, invertX = true, invertY = true)
        }
        val baseTouchController = ViewportTouchController(cameraRig = baseTouchRig, touchSlopPx = 8f)
        val invertedTouchController = ViewportTouchController(cameraRig = invertedTouchRig, touchSlopPx = 8f)

        for (controller in listOf(baseTouchController, invertedTouchController)) {
            controller.handlePointerDown(pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
            controller.handlePointersMove { pid -> if (pid == 0) 220f to 200f else null }
            controller.handlePointersMove { pid -> if (pid == 0) 260f to 230f else null }
        }

        val baseYawDelta = baseTouchRig.yaw
        val basePitchDelta = baseTouchRig.pitch - 0.2f
        assertTrue(baseYawDelta != 0f)
        assertTrue(basePitchDelta != 0f)
        assertEquals(-baseYawDelta * 2.0f, invertedTouchRig.yaw, 1e-4f)
        assertEquals(-basePitchDelta * 2.0f, invertedTouchRig.pitch - 0.2f, 1e-4f)

        // Desktop Ctrl+Alt+Primary orbit must apply identical sensitivity and X/Y inversion.
        val baseMouseRig = CameraRig().apply {
            yaw = 0f
            pitch = 0.2f
        }
        val invertedMouseRig = CameraRig().apply {
            yaw = 0f
            pitch = 0.2f
            lookPreferences = CameraLookPreferences(sensitivity = 2.0f, invertX = true, invertY = true)
        }
        val baseMouseController = ViewportTouchController(cameraRig = baseMouseRig, touchSlopPx = 8f)
        val invertedMouseController = ViewportTouchController(cameraRig = invertedMouseRig, touchSlopPx = 8f)

        val view = RecordingView()
        for (controller in listOf(baseMouseController, invertedMouseController)) {
            assertTrue(
                controller.dispatchMouseDown(
                    v = view,
                    pointerId = 0,
                    x = 200f,
                    y = 200f,
                    buttonState = MotionEvent.BUTTON_PRIMARY,
                    metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
                ),
            )
            controller.dispatchMouseMove(x = 240f, y = 230f)
        }

        assertEquals(CameraMode.FOCUS, baseMouseRig.mode)
        assertEquals(CameraMode.FOCUS, invertedMouseRig.mode)
        assertEquals(-baseMouseRig.yaw * 2.0f, invertedMouseRig.yaw, 1e-4f)
        assertEquals(-(baseMouseRig.pitch - 0.2f) * 2.0f, invertedMouseRig.pitch - 0.2f, 1e-4f)
    }

    @Test
    fun altPrimaryDollyOrbitCtrlAltShiftPanAndMidDragMetaStateTransitions() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0f
            pitch = 0.2f
            distance = 5.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 8f)

        // Plain Alt+Primary: horizontal orbits yaw, vertical dollys distance, pitch unchanged.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 200f,
                y = 200f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON,
            ),
        )
        controller.dispatchMouseMove(x = 240f, y = 160f, metaState = KeyEvent.META_ALT_ON)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertTrue("Alt+Primary horizontal drag must orbit yaw", rig.yaw != 0f)
        assertEquals("Alt+Primary vertical drag must not change pitch", 0.2f, rig.pitch, 1e-5f)
        assertTrue("Alt+Primary upward drag must zoom in", rig.distance < 5.0f)

        // Transition mid-drag to Ctrl+Alt+Shift: pans in FREE_PAN mode.
        controller.dispatchMouseMove(
            x = 290f,
            y = 190f,
            metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON,
        )
        assertEquals(CameraMode.FREE_PAN, rig.mode)
        assertTrue("Ctrl+Alt+Shift mid-drag must update freeOffset", rig.freeOffset != Vec3.ZERO)

        // Transition mid-drag to Ctrl+Alt: returns to FOCUS and orbits pitch.
        controller.dispatchMouseMove(
            x = 290f,
            y = 230f,
            metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
        )
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertTrue("Ctrl+Alt mid-drag must orbit pitch", rig.pitch != 0.2f)

        // Omitting metaState preserves the current active gesture mode.
        val pitchBeforeNullMeta = rig.pitch
        controller.dispatchMouseMove(x = 290f, y = 260f)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertTrue("dispatchMouseMove without metaState must preserve active gesture", rig.pitch != pitchBeforeNullMeta)

        controller.dispatchMouseUp(view, pointerId = 0, x = 290f, y = 260f)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun hudLoupeModeActivatesImmediatelyAndCommitsOnReleaseWithoutChangingCamera() {
        val rig = CameraRig().apply { yaw = 1.25f }
        val events = mutableListOf<String>()
        var hudGrabDownCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudLoupeModeEnabled = { true },
            canStartHudLoupeAt = { _, _, _ -> true },
            onHudLoupeStart = { _, x, y ->
                events += "start:$x,$y"
                true
            },
            onHudLoupeMove = { _, x, y -> events += "move:$x,$y" },
            onHudLoupeCommit = { _, x, y -> events += "commit:$x,$y" },
            onHudLoupeCancel = { events += "cancel" },
            onHudGrabDown = { _, _, _ ->
                hudGrabDownCount++
                true
            },
        )
        val view = RecordingView()

        controller.dispatchDown(v = view, pointerId = 0, x = 120f, y = 240f, eventTimeMs = 1_000L)
        controller.dispatchMove(v = view, viewHeight = 1920) { pid ->
            if (pid == 0) 135f to 255f else null
        }
        controller.dispatchUp(v = view, pointerId = 0, x = 135f, y = 255f, eventTimeMs = 1_080L)

        assertEquals(0, hudGrabDownCount)
        assertEquals(1.25f, rig.yaw, 1e-5f)
        assertEquals(listOf("start:120.0,240.0", "move:135.0,255.0", "commit:135.0,255.0"), events)
    }

    @Test
    fun hudLoupeModeOffStartsLiveHudGrabImmediatelyWithoutSchedulingLoupeTimer() {
        val rig = CameraRig()
        var loupeStarts = 0
        var loupeCommits = 0
        var hudGrabDowns = 0
        var hudGrabMoves = 0
        var hudGrabUps = 0
        var hudGrabCancels = 0
        val scheduled = mutableListOf<Runnable>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            postDelayedAction = { _, _, r ->
                val _ = scheduled.add(r)
            },
            cancelDelayedAction = { _, r ->
                val _ = scheduled.remove(r)
            },
            isHudLoupeModeEnabled = { false },
            canStartHudLoupeAt = { _, _, _ -> true },
            onHudLoupeStart = { _, _, _ ->
                loupeStarts++
                true
            },
            onHudLoupeCommit = { _, _, _ -> loupeCommits++ },
            onHudGrabDown = { _, _, _ ->
                hudGrabDowns++
                true
            },
            onHudGrabMove = { _, _, _ -> hudGrabMoves++ },
            onHudGrabUp = { _, _, _ -> hudGrabUps++ },
            onHudGrabCancel = { hudGrabCancels++ },
        )
        val view = RecordingView()

        // 1. Quick tap starts live HUD grab immediately on down, schedules zero runnables, and ends on release.
        controller.dispatchDown(v = view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_000L)
        assertTrue("Loupe mode off must schedule zero delayed runnables", scheduled.isEmpty())
        assertEquals(0, loupeStarts)
        assertEquals(1, hudGrabDowns)
        assertEquals(0, hudGrabUps)
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchUp(v = view, pointerId = 0, x = 102f, y = 101f, eventTimeMs = 1_120L)
        assertEquals(0, loupeStarts)
        assertEquals(1, hudGrabDowns)
        assertEquals(1, hudGrabUps)
        assertFalse(controller.isPointerGestureActive)

        // 2. HUD drag starts live HUD grab immediately on down, forwards move, and ends on release.
        controller.dispatchDown(v = view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 2_000L)
        assertTrue(scheduled.isEmpty())
        assertEquals(2, hudGrabDowns)
        controller.dispatchMove(v = view, viewHeight = 1920) { pid ->
            if (pid == 0) 140f to 100f else null
        }
        assertEquals(1, hudGrabMoves)
        controller.dispatchUp(v = view, pointerId = 0, x = 140f, y = 100f, eventTimeMs = 2_090L)
        assertEquals(0, loupeStarts)
        assertEquals(2, hudGrabUps)

        // 3. Stationary hold past 320ms stays in live HUD grab until pointer lifts, never opening loupe.
        controller.dispatchDown(v = view, pointerId = 0, x = 150f, y = 150f, eventTimeMs = 3_000L)
        assertTrue(scheduled.isEmpty())
        assertEquals(3, hudGrabDowns)
        assertEquals(2, hudGrabUps)
        assertEquals(0, loupeStarts)
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchUp(v = view, pointerId = 0, x = 150f, y = 150f, eventTimeMs = 3_600L)
        assertEquals(0, loupeStarts)
        assertEquals(0, loupeCommits)
        assertEquals(3, hudGrabUps)
        assertFalse(controller.isPointerGestureActive)

        // 4. Stationary hold cancelled invokes onHudGrabCancel and never opens loupe.
        controller.dispatchDown(v = view, pointerId = 0, x = 150f, y = 150f, eventTimeMs = 4_000L)
        assertEquals(4, hudGrabDowns)
        controller.dispatchCancel()
        assertEquals(0, loupeStarts)
        assertEquals(1, hudGrabCancels)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun hudLoupeModeRespectsCanStartHudLoupeAtGuardAndFallsThroughToNormalTouch() {
        val rig = CameraRig().apply { yaw = 0.5f }
        var loupeStarts = 0
        var hudGrabDowns = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudLoupeModeEnabled = { true },
            canStartHudLoupeAt = { _, _, _ -> false },
            onHudLoupeStart = { _, _, _ ->
                loupeStarts++
                true
            },
            onHudGrabDown = { _, _, _ ->
                hudGrabDowns++
                false
            },
        )
        val view = RecordingView()

        controller.dispatchDown(v = view, pointerId = 0, x = 120f, y = 240f, eventTimeMs = 1_000L)
        controller.dispatchMove(v = view, viewHeight = 1920) { pid ->
            if (pid == 0) 200f to 240f else null
        }
        controller.dispatchMove(v = view, viewHeight = 1920) { pid ->
            if (pid == 0) 260f to 240f else null
        }
        controller.dispatchUp(v = view, pointerId = 0, x = 260f, y = 240f, eventTimeMs = 1_100L)

        assertEquals(0, loupeStarts)
        assertEquals(1, hudGrabDowns)
        assertTrue("Camera orbit must proceed when canStartHudLoupeAt returns false", rig.yaw != 0.5f)
    }

    @Test
    fun cancelActiveTouchGesturesResetsOrbitGizmoHudMouseAndDeferredTapTimer() {
        val rig = CameraRig().apply {
            yaw = 0.5f
            pitch = 0.1f
            distance = 4.0f
        }
        var gizmoIntercept = false
        var hudIntercept = false
        var gizmoMoves = 0
        var gizmoUps = 0
        var gizmoCancels = 0
        var hudMoves = 0
        var hudUps = 0
        var hudCancels = 0
        var secondaryClicks = 0
        var fallbackTaps = 0
        val scheduled = ArrayList<Runnable>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 12f,
            doubleTapTimeoutMs = 300L,
            onGizmoGrabDown = { _, _, _, _ -> gizmoIntercept },
            onGizmoGrabMove = { _, _, _ -> gizmoMoves++ },
            onGizmoGrabUp = { _, _, _ -> gizmoUps++ },
            onGizmoGrabCancel = { gizmoCancels++ },
            onHudGrabDown = { _, _, _ -> hudIntercept },
            onHudGrabMove = { _, _, _ -> hudMoves++ },
            onHudGrabUp = { _, _, _ -> hudUps++ },
            onHudGrabCancel = { hudCancels++ },
            onSecondaryClick = { _, _, _ -> secondaryClicks++ },
            isDoubleTapEnabled = { true },
            onFallbackTap = { _, _, _ -> fallbackTaps++ },
            postDelayedAction = { _, _, runnable -> scheduled += runnable },
            cancelDelayedAction = { _, runnable -> scheduled.removeAll { it === runnable } },
        )
        val view = RecordingView()

        // 1. Active camera orbit drag is aborted and subsequent move/up do not orbit or trigger a tap.
        controller.dispatchDown(view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_000L)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 140f to 100f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 180f to 120f else null }
        assertTrue(controller.isPointerGestureActive)
        val yawBeforeCancel = rig.yaw
        val pitchBeforeCancel = rig.pitch
        controller.dispatchCancel()
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 260f to 180f else null }
        controller.dispatchUp(view, pointerId = 0, x = 260f, y = 180f, eventTimeMs = 1_080L)
        assertEquals(yawBeforeCancel, rig.yaw, 1e-5f)
        assertEquals(pitchBeforeCancel, rig.pitch, 1e-5f)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTaps)

        // 2. Active gizmo grab is aborted cleanly and ignores subsequent move/up.
        gizmoIntercept = true
        controller.dispatchDown(view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 2_000L)
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchCancel()
        assertEquals(1, gizmoCancels)
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 1) 240f to 220f else null }
        controller.dispatchUp(view, pointerId = 1, x = 240f, y = 220f, eventTimeMs = 2_060L)
        assertEquals(0, gizmoMoves)
        assertEquals(0, gizmoUps)
        // Idempotent second cancel does not double-fire callback.
        controller.dispatchCancel()
        assertEquals(1, gizmoCancels)
        gizmoIntercept = false

        // 3. Active HUD grab is aborted cleanly and ignores subsequent move/up.
        hudIntercept = true
        controller.dispatchDown(view, pointerId = 2, x = 300f, y = 300f, eventTimeMs = 3_000L)
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchCancel()
        assertEquals(1, hudCancels)
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 2) 340f to 320f else null }
        controller.dispatchUp(view, pointerId = 2, x = 340f, y = 320f, eventTimeMs = 3_060L)
        assertEquals(0, hudMoves)
        assertEquals(0, hudUps)
        hudIntercept = false

        // 4. Active desktop mouse gestures (Alt+Primary orbit and Secondary click) are aborted cleanly.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 3,
                x = 200f,
                y = 200f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        val yawBeforeMouseCancel = rig.yaw
        controller.dispatchCancel()
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMouseMove(x = 320f, y = 260f, metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON)
        assertEquals(yawBeforeMouseCancel, rig.yaw, 1e-5f)

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 4,
                x = 220f,
                y = 220f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                metaState = 0,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchCancel()
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMouseUp(view, pointerId = 4, x = 220f, y = 220f)
        assertEquals(0, secondaryClicks)

        // 5. Deferred single-tap confirmation timer is cancelled before it can fire.
        controller.dispatchDown(view, pointerId = 5, x = 250f, y = 250f, eventTimeMs = 4_000L)
        controller.dispatchUp(view, pointerId = 5, x = 250f, y = 250f, eventTimeMs = 4_040L)
        assertEquals(1, scheduled.size)
        controller.dispatchCancel()
        assertTrue("Deferred single-tap timer must be cleared on cancel", scheduled.isEmpty())
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTaps)
    }

    @Test
    fun cancelActiveTouchGesturesResetsOrbitGizmoHudMouseAndDeferredTapTimers() {
        // Default WorldRenderEngine implementation is a safe no-op for fakes and headless engines.
        val defaultEngine: WorldRenderEngine = FakeWorldRenderEngine()
        defaultEngine.cancelActiveTouchGestures()

        val rig = CameraRig().apply {
            yaw = 0.5f
            pitch = 0.2f
            distance = 6.0f
        }
        var gizmoIntercept = false
        var gizmoGrabUpCount = 0
        var gizmoGrabCancelCount = 0
        var hudIntercept = false
        var hudGrabUpCount = 0
        var hudGrabCancelCount = 0
        var hudLoupeEnabled = false
        var hudLoupeCancelCount = 0
        var doubleTapEnabled = false
        var fallbackTapCount = 0
        val scheduled = mutableListOf<Runnable>()

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            doubleTapTimeoutMs = 250L,
            postDelayedAction = { _, _, r ->
                val _ = scheduled.add(r)
            },
            cancelDelayedAction = { _, r ->
                val _ = scheduled.remove(r)
            },
            isDoubleTapEnabled = { doubleTapEnabled },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onGizmoGrabDown = { _, _, _, _ -> gizmoIntercept },
            onGizmoGrabUp = { _, _, _ -> gizmoGrabUpCount++ },
            onGizmoGrabCancel = { gizmoGrabCancelCount++ },
            onHudGrabDown = { _, _, _ -> hudIntercept },
            onHudGrabUp = { _, _, _ -> hudGrabUpCount++ },
            onHudGrabCancel = { hudGrabCancelCount++ },
            isHudLoupeModeEnabled = { hudLoupeEnabled },
            canStartHudLoupeAt = { _, _, _ -> hudLoupeEnabled },
            onHudLoupeStart = { _, _, _ -> true },
            onHudLoupeCancel = { hudLoupeCancelCount++ },
        )
        val engine: WorldRenderEngine = object : FakeWorldRenderEngine() {
            override fun cancelActiveTouchGestures() {
                controller.dispatchCancel()
            }
        }
        val view = RecordingView()

        // 1. Active camera orbit drag is aborted; subsequent move/up does not orbit or fire a tap.
        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 240f to 200f else null }
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 280f to 200f else null }
        assertTrue(controller.isPointerGestureActive)
        val yawAfterDrag = rig.yaw
        assertTrue("Orbit drag must rotate camera yaw", yawAfterDrag != 0.5f)
        engine.cancelActiveTouchGestures()
        assertFalse("Cancel must clear active orbit gesture", controller.isPointerGestureActive)
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 360f to 200f else null }
        controller.dispatchUp(v = view, pointerId = 0, x = 360f, y = 200f, eventTimeMs = 1_050L)
        assertEquals("Cancelled orbit must ignore subsequent moves", yawAfterDrag, rig.yaw, 1e-5f)
        assertEquals("Cancelled orbit must not fire fallback tap on up", 0, fallbackTapCount)

        // 2. Active gizmo grab is cancelled cleanly without firing onGizmoGrabUp.
        gizmoIntercept = true
        controller.dispatchDown(v = view, pointerId = 1, x = 300f, y = 300f, eventTimeMs = 2_000L)
        assertTrue(controller.isPointerGestureActive)
        engine.cancelActiveTouchGestures()
        assertEquals(1, gizmoGrabCancelCount)
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchUp(v = view, pointerId = 1, x = 310f, y = 300f, eventTimeMs = 2_040L)
        assertEquals(0, gizmoGrabUpCount)
        gizmoIntercept = false

        // 3. Active HUD grab is cancelled cleanly without firing onHudGrabUp.
        hudIntercept = true
        controller.dispatchDown(v = view, pointerId = 2, x = 150f, y = 150f, eventTimeMs = 3_000L)
        assertTrue(controller.isPointerGestureActive)
        engine.cancelActiveTouchGestures()
        assertEquals(1, hudGrabCancelCount)
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchUp(v = view, pointerId = 2, x = 155f, y = 150f, eventTimeMs = 3_040L)
        assertEquals(0, hudGrabUpCount)
        hudIntercept = false

        // 4. Active mouse orbit gesture is reset and subsequent mouse moves are ignored.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 3,
                x = 200f,
                y = 200f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
            ),
        )
        controller.dispatchMouseMove(x = 250f, y = 220f)
        assertTrue(controller.isPointerGestureActive)
        val yawAfterMouseDrag = rig.yaw
        val pitchAfterMouseDrag = rig.pitch
        engine.cancelActiveTouchGestures()
        assertFalse(controller.isPointerGestureActive)
        controller.dispatchMouseMove(x = 320f, y = 280f)
        assertEquals(yawAfterMouseDrag, rig.yaw, 1e-5f)
        assertEquals(pitchAfterMouseDrag, rig.pitch, 1e-5f)

        // 5. Deferred single-tap timer is cancelled before it can fire.
        doubleTapEnabled = true
        controller.dispatchDown(v = view, pointerId = 4, x = 220f, y = 220f, eventTimeMs = 4_000L)
        controller.dispatchUp(v = view, pointerId = 4, x = 221f, y = 221f, eventTimeMs = 4_060L)
        assertEquals("Deferred single-tap timer should be scheduled", 1, scheduled.size)
        engine.cancelActiveTouchGestures()
        assertTrue("Cancel must remove deferred single-tap timer", scheduled.isEmpty())
        assertEquals(0, fallbackTapCount)
        doubleTapEnabled = false

        // 6. Active HUD loupe hold is cancelled when cancelActiveTouchGestures() is explicitly invoked.
        hudLoupeEnabled = true
        controller.dispatchDown(v = view, pointerId = 5, x = 120f, y = 120f, eventTimeMs = 5_000L)
        assertTrue(controller.isPointerGestureActive)
        engine.cancelActiveTouchGestures()
        assertEquals(1, hudLoupeCancelCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun touchInputSuppressionCancelsActiveGesturesBlocksSubsequentTouchesAndRestoresOnClear() {
        // Default WorldRenderEngine implementation is a safe no-op for fakes and headless engines.
        val defaultEngine: WorldRenderEngine = FakeWorldRenderEngine()
        defaultEngine.setViewportTouchSuppressed(true)
        defaultEngine.setViewportTouchSuppressed(false)

        val rig = CameraRig().apply {
            yaw = 0.5f
            pitch = 0.2f
            distance = 6.0f
        }
        var fallbackTapCount = 0
        var gizmoDownCount = 0
        var hudDownCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onGizmoGrabDown = { _, _, _, _ ->
                gizmoDownCount++
                false
            },
            onHudGrabDown = { _, _, _ ->
                hudDownCount++
                false
            },
        )
        val view = RecordingView()

        // 1. Start an active camera orbit drag, then suppress touch input.
        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 240f to 200f else null }
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 280f to 200f else null }
        assertTrue(controller.isPointerGestureActive)
        val yawBeforeSuppress = rig.yaw
        assertTrue("Orbit drag must rotate camera yaw before suppression", yawBeforeSuppress != 0.5f)

        controller.setTouchInputSuppressed(true)
        assertTrue(controller.isTouchInputSuppressed)
        assertFalse("Enabling suppression must cancel active gestures", controller.isPointerGestureActive)

        val gizmoCallsBefore = gizmoDownCount
        val hudCallsBefore = hudDownCount

        // 2. Subsequent touch drag, tap, pinch, and mouse gestures are ignored while suppressed.
        controller.dispatchDown(v = view, pointerId = 1, x = 100f, y = 100f, eventTimeMs = 2_000L)
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 1) 180f to 160f else null }
        controller.dispatchUp(v = view, pointerId = 1, x = 180f, y = 160f, eventTimeMs = 2_050L)
        assertEquals(yawBeforeSuppress, rig.yaw, 1e-5f)
        assertEquals(0.2f, rig.pitch, 1e-5f)
        assertEquals(0, fallbackTapCount)
        assertEquals(0, view.performClickCount)
        assertEquals(gizmoCallsBefore, gizmoDownCount)
        assertEquals(hudCallsBefore, hudDownCount)
        assertFalse(controller.isPointerGestureActive)

        assertEquals(0, controller.handlePointerDown(pointerId = 2, x = 150f, y = 150f, eventTimeMs = 2_500L))
        val suppressedMove = controller.handlePointersMove(viewHeight = 1000) { if (it == 2) 220f to 150f else null }
        assertFalse(suppressedMove.isDragging)
        assertFalse(suppressedMove.isPinching)
        assertFalse(controller.finishPointerUp(view, pointerId = 2, x = 150f, y = 150f, eventTimeMs = 2_550L))

        assertFalse(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 3,
                x = 200f,
                y = 200f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
            ),
        )
        controller.dispatchMouseMove(x = 260f, y = 240f)
        assertEquals(yawBeforeSuppress, rig.yaw, 1e-5f)
        assertEquals(0.2f, rig.pitch, 1e-5f)

        // 3. Clearing suppression restores normal tap and drag gestures.
        controller.setTouchInputSuppressed(false)
        assertFalse(controller.isTouchInputSuppressed)

        controller.dispatchDown(v = view, pointerId = 4, x = 200f, y = 200f, eventTimeMs = 3_000L)
        controller.dispatchUp(v = view, pointerId = 4, x = 202f, y = 202f, eventTimeMs = 3_050L)
        assertEquals("Tap must work again after suppression is cleared", 1, fallbackTapCount)
        assertEquals(1, view.performClickCount)

        controller.dispatchDown(v = view, pointerId = 5, x = 200f, y = 200f, eventTimeMs = 4_000L)
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 5) 240f to 200f else null }
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 5) 290f to 200f else null }
        assertTrue("Orbit drag must work again after suppression is cleared", rig.yaw != yawBeforeSuppress)
    }

    @Test
    fun longPressWorldGrabLocksDragWithoutOrbitAndEndsOnReleaseWithoutTap() {
        val rig = CameraRig().apply {
            distance = 6.0f
            yaw = 0.5f
            pitch = 0.2f
        }
        val view = RecordingView()
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        val holdCalls = mutableListOf<Pair<Float, Float>>()
        val moveCalls = mutableListOf<Pair<Float, Float>>()
        val upCalls = mutableListOf<Pair<Float, Float>>()
        var cancelCalls = 0
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            worldGrabHoldTimeoutMs = 250L,
            onWorldGrabHold = { _, x, y ->
                holdCalls += x to y
                true
            },
            onWorldGrabMove = { _, x, y -> moveCalls += x to y },
            onWorldGrabUp = { _, x, y -> upCalls += x to y },
            onWorldGrabCancel = { cancelCalls++ },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            postDelayedAction = { _, delayMs, action -> scheduled += delayMs to action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it.second === action } },
        )

        controller.dispatchDown(v = view, pointerId = 0, x = 300f, y = 400f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)
        assertEquals(250L, scheduled.single().first)

        // Small jitter within touchSlopPx keeps the timer armed and updates pick coordinates.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 305f to 404f else null }
        assertEquals(1, scheduled.size)

        // Hold timer fires -> latches in-world grab at updated coordinates.
        scheduled.removeAt(0).second.run()
        assertEquals(listOf(305f to 404f), holdCalls)
        assertTrue(controller.isPointerGestureActive)

        // Subsequent drag routes to onWorldGrabMove without orbiting the camera.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 380f to 420f else null }
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 440f to 430f else null }
        assertEquals(listOf(380f to 420f, 440f to 430f), moveCalls)
        assertEquals(0.5f, rig.yaw, 1e-5f)
        assertEquals(0.2f, rig.pitch, 1e-5f)

        // Release ends grab via onWorldGrabUp without firing performClick or fallback tap.
        controller.dispatchUp(v = view, pointerId = 0, x = 440f, y = 430f, eventTimeMs = 1_600L)
        assertEquals(listOf(440f to 430f), upCalls)
        assertEquals(0, cancelCalls)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun immediateSwipeBeyondSlopCancelsPendingWorldGrabAndOrbitsCamera() {
        val rig = CameraRig().apply {
            distance = 6.0f
            yaw = 0.5f
            pitch = 0.2f
        }
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var holdCalls = 0
        var moveCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onWorldGrabHold = { _, _, _ ->
                holdCalls++
                true
            },
            onWorldGrabMove = { _, _, _ -> moveCalls++ },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)

        // Crossing touchSlopPx cancels the pending hold timer immediately.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 230f to 200f else null }
        assertTrue("Pending hold timer must be cancelled on slop crossing", scheduled.isEmpty())

        // Continued drag orbits the camera normally without invoking world grab callbacks.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 0) 290f to 200f else null }
        assertTrue("Camera yaw must orbit on immediate swipe", rig.yaw != 0.5f)
        assertEquals(0, holdCalls)
        assertEquals(0, moveCalls)
    }

    @Test
    fun shortTapBeforeHoldTimeoutCancelsPendingWorldGrabAndTriggersQuickTouch() {
        val rig = CameraRig()
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var holdCalls = 0
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onWorldGrabHold = { _, _, _ ->
                holdCalls++
                true
            },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)

        controller.dispatchUp(v = view, pointerId = 0, x = 202f, y = 201f, eventTimeMs = 1_080L)
        assertTrue("Pending hold timer must be cancelled on early pointer up", scheduled.isEmpty())
        assertEquals(0, holdCalls)
        assertEquals(1, view.performClickCount)
        assertEquals(1, fallbackTapCount)
    }

    @Test
    fun multiTouchBeforeHoldTimeoutCancelsTimerAndSecondaryPointerInterruptsActiveGrab() {
        val rig = CameraRig().apply { distance = 10f }
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var holdCalls = 0
        var cancelCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onWorldGrabHold = { _, _, _ ->
                holdCalls++
                true
            },
            onWorldGrabCancel = { cancelCalls++ },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        // 1. Secondary finger before hold timeout cancels pending timer and allows pinch-zoom.
        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 400f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 400f, y = 400f, eventTimeMs = 1_020L)
        assertTrue("Multi-touch must cancel pending world grab timer", scheduled.isEmpty())
        controller.dispatchMove(v = view, viewHeight = 1000) { pid ->
            when (pid) {
                0 -> 250f to 400f
                1 -> 350f to 400f
                else -> null
            }
        }
        assertTrue("Pinch-zoom must still work after cancelling pending hold", rig.distance > 10f)
        assertEquals(0, holdCalls)
        controller.dispatchCancel()

        // 2. Secondary finger arriving during an active grab cancels the grab cleanly.
        controller.dispatchDown(v = view, pointerId = 2, x = 250f, y = 250f, eventTimeMs = 2_000L)
        scheduled.removeAt(0).run()
        assertEquals(1, holdCalls)
        assertTrue(controller.isPointerGestureActive)

        controller.dispatchPointerDown(v = view, pointerId = 3, x = 450f, y = 250f, eventTimeMs = 2_300L)
        assertEquals(1, cancelCalls)
        assertFalse(controller.isPointerGestureActive)

        // 3. Touch suppression cancels an active grab cleanly.
        controller.dispatchDown(v = view, pointerId = 4, x = 250f, y = 250f, eventTimeMs = 3_000L)
        scheduled.removeAt(0).run()
        assertEquals(2, holdCalls)
        controller.setTouchInputSuppressed(true)
        assertEquals(2, cancelCalls)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun hudAndGizmoGrabsTakePriorityOverInWorldHoldTimerAndNonGrabbableHoldAllowsOrbit() {
        val rig = CameraRig().apply { yaw = 0.5f }
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var hudClaims = true
        var gizmoClaims = false
        var worldClaims = false

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, _, _ -> hudClaims },
            onGizmoGrabDown = { _, _, _, _ -> gizmoClaims },
            onWorldGrabHold = { _, _, _ -> worldClaims },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        // HUD grab prevents scheduling world grab hold timer.
        controller.dispatchDown(v = view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_000L)
        assertTrue(scheduled.isEmpty())
        controller.dispatchUp(v = view, pointerId = 0, x = 100f, y = 100f, eventTimeMs = 1_100L)

        // Gizmo grab prevents scheduling world grab hold timer.
        hudClaims = false
        gizmoClaims = true
        controller.dispatchDown(v = view, pointerId = 1, x = 100f, y = 100f, eventTimeMs = 2_000L)
        assertTrue(scheduled.isEmpty())
        controller.dispatchUp(v = view, pointerId = 1, x = 100f, y = 100f, eventTimeMs = 2_100L)

        // Non-grabbable prim (onWorldGrabHold returns false) leaves camera orbit intact.
        gizmoClaims = false
        worldClaims = false
        controller.dispatchDown(v = view, pointerId = 2, x = 200f, y = 200f, eventTimeMs = 3_000L)
        assertEquals(1, scheduled.size)
        scheduled.removeAt(0).run()
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 2) 240f to 200f else null }
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 2) 300f to 200f else null }
        assertTrue("Dragging after non-grabbable hold must still orbit camera", rig.yaw != 0.5f)
    }

    @Test
    fun secondaryPointerDownWithOwnedCountOneSchedulesAndCompletesWorldGrab() {
        val rig = CameraRig().apply {
            distance = 6.0f
            yaw = 0.5f
            pitch = 0.2f
        }
        val view = RecordingView()
        val scheduled = mutableListOf<Pair<Long, Runnable>>()
        val holdCalls = mutableListOf<Pair<Float, Float>>()
        val moveCalls = mutableListOf<Pair<Float, Float>>()
        val upCalls = mutableListOf<Pair<Float, Float>>()
        var cancelCalls = 0
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            worldGrabHoldTimeoutMs = 250L,
            onWorldGrabHold = { _, x, y ->
                holdCalls += x to y
                true
            },
            onWorldGrabMove = { _, x, y -> moveCalls += x to y },
            onWorldGrabUp = { _, x, y -> upCalls += x to y },
            onWorldGrabCancel = { cancelCalls++ },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            postDelayedAction = { _, delayMs, action -> scheduled += delayMs to action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it.second === action } },
        )

        // Pointer 0 is held on a Compose HUD control; pointer 1 arrives via ACTION_POINTER_DOWN (ownedCount == 1).
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 300f, y = 400f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)
        assertEquals(250L, scheduled.single().first)

        // Small jitter within touchSlopPx keeps the timer armed and updates pick coordinates.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 1) 304f to 403f else null }
        assertEquals(1, scheduled.size)

        // Hold timer fires -> latches in-world grab at updated coordinates.
        scheduled.removeAt(0).second.run()
        assertEquals(listOf(304f to 403f), holdCalls)
        assertTrue(controller.isPointerGestureActive)

        // Subsequent drag routes to onWorldGrabMove without orbiting the camera.
        controller.dispatchMove(v = view, viewHeight = 1000) { if (it == 1) 390f to 420f else null }
        assertEquals(listOf(390f to 420f), moveCalls)
        assertEquals(0.5f, rig.yaw, 1e-5f)
        assertEquals(0.2f, rig.pitch, 1e-5f)

        // Lifting pointer 1 while pointer 0 remains on Compose HUD ends grab via onWorldGrabUp cleanly.
        controller.dispatchPointerUp(v = view, pointerId = 1, x = 390f, y = 420f, eventTimeMs = 1_500L)
        assertEquals(listOf(390f to 420f), upCalls)
        assertEquals(0, cancelCalls)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun secondaryPointerDownWorldGrabIsBlockedByHudEditPassthroughAndTouchExploration() {
        val rig = CameraRig()
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var hudEditActive = false
        var passthroughActive = false
        var touchExplorationActive = false
        var holdCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { hudEditActive },
            isCameraPassthroughActive = { passthroughActive },
            isTouchExplorationEnabled = { touchExplorationActive },
            onWorldGrabHold = { _, _, _ ->
                holdCalls++
                true
            },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        // 1. HUD edit mode blocks secondary pointer-down world grab.
        hudEditActive = true
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 1_000L)
        assertTrue("HUD edit mode must block pending world grab on secondary pointer down", scheduled.isEmpty())
        controller.dispatchCancel()
        hudEditActive = false

        // 2. Camera passthrough mode blocks secondary pointer-down world grab.
        passthroughActive = true
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 2_000L)
        assertTrue("Camera passthrough mode must block pending world grab on secondary pointer down", scheduled.isEmpty())
        controller.dispatchCancel()
        passthroughActive = false

        // 3. Touch exploration blocks both primary and secondary pointer-down world grab.
        touchExplorationActive = true
        controller.dispatchDown(v = view, pointerId = 0, x = 200f, y = 200f, eventTimeMs = 3_000L)
        assertTrue("Touch exploration must block pending world grab on primary down", scheduled.isEmpty())
        controller.dispatchCancel()

        controller.dispatchPointerDown(v = view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 4_000L)
        assertTrue("Touch exploration must block pending world grab on secondary pointer down", scheduled.isEmpty())
        controller.dispatchCancel()
        touchExplorationActive = false

        // 4. Touch exploration enabled after scheduling suppresses the pending hold runnable when it fires.
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 5_000L)
        assertEquals(1, scheduled.size)
        touchExplorationActive = true
        scheduled.removeAt(0).run()
        assertEquals(0, holdCalls)
        controller.dispatchPointerUp(v = view, pointerId = 1, x = 200f, y = 200f, eventTimeMs = 5_300L)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun secondaryPointerDownWorldGrabIsCancelledBySecondViewportPointer() {
        val rig = CameraRig().apply { distance = 10f }
        val view = RecordingView()
        val scheduled = mutableListOf<Runnable>()
        var holdCalls = 0
        var cancelCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onWorldGrabHold = { _, _, _ ->
                holdCalls++
                true
            },
            onWorldGrabCancel = { cancelCalls++ },
            postDelayedAction = { _, _, action -> scheduled += action },
            cancelDelayedAction = { _, action -> val _ = scheduled.removeAll { it === action } },
        )

        // 1. Second viewport pointer arriving before hold timeout cancels pending grab and allows pinch-zoom.
        controller.dispatchPointerDown(v = view, pointerId = 1, x = 200f, y = 400f, eventTimeMs = 1_000L)
        assertEquals(1, scheduled.size)
        controller.dispatchPointerDown(v = view, pointerId = 2, x = 400f, y = 400f, eventTimeMs = 1_020L)
        assertTrue("Second viewport pointer must cancel pending world grab timer", scheduled.isEmpty())
        controller.dispatchMove(v = view, viewHeight = 1000) { pid ->
            when (pid) {
                1 -> 250f to 400f
                2 -> 350f to 400f
                else -> null
            }
        }
        assertTrue("Pinch-zoom must work after cancelling secondary-pointer pending hold", rig.distance > 10f)
        assertEquals(0, holdCalls)
        controller.dispatchCancel()

        // 2. Second viewport pointer arriving after hold timer latches cancels the active grab cleanly.
        controller.dispatchPointerDown(v = view, pointerId = 3, x = 250f, y = 250f, eventTimeMs = 2_000L)
        assertEquals(1, scheduled.size)
        scheduled.removeAt(0).run()
        assertEquals(1, holdCalls)
        assertTrue(controller.isPointerGestureActive)

        controller.dispatchPointerDown(v = view, pointerId = 4, x = 450f, y = 250f, eventTimeMs = 2_300L)
        assertEquals(1, cancelCalls)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun mousePointerUpBeforeAndAfterConcurrentTouchPointerCompletesCleanlyWithoutSpuriousTap() {
        val rig = CameraRig()
        val view = RecordingView()
        val secondaryClicks = mutableListOf<Pair<Float, Float>>()
        var fallbackTapCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onSecondaryClick = { _, x, y -> secondaryClicks += x to y },
        )

        // Case 1: Mouse pointer (0) lifts via ACTION_POINTER_UP while unowned touch pointer (1) stays down.
        controller.dispatchActionDown(
            v = view,
            pointerId = 0,
            x = 320f,
            y = 240f,
            eventTimeMs = 1_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_SECONDARY,
        )
        assertTrue(controller.isPointerGestureActive)

        // Mouse pointer lifts first via ACTION_POINTER_UP -> completes secondary click immediately.
        assertTrue(controller.dispatchMousePointerUp(view, pointerId = 0, x = 322f, y = 241f))
        assertEquals(listOf(322f to 241f), secondaryClicks)
        assertFalse(controller.isPointerGestureActive)

        // Unowned touch pointer (1) later lifts via ACTION_UP -> must not fire a spurious tap.
        controller.dispatchUp(view, pointerId = 1, x = 600f, y = 400f, eventTimeMs = 1_050L)
        assertEquals("Unowned touch lift after mouse pointer-up must not invoke performClick()", 0, view.performClickCount)
        assertEquals("Unowned touch lift after mouse pointer-up must not invoke fallback tap", 0, fallbackTapCount)

        // Case 2: Concurrent touch pointer (1) lifts via ACTION_POINTER_UP before mouse pointer (0) lifts via ACTION_UP.
        secondaryClicks.clear()
        controller.dispatchActionDown(
            v = view,
            pointerId = 0,
            x = 400f,
            y = 300f,
            eventTimeMs = 2_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_SECONDARY,
        )
        assertTrue(controller.isPointerGestureActive)

        // Non-mouse pointer lift is consumed without cancelling or completing the active mouse gesture.
        assertTrue(controller.dispatchMousePointerUp(view, pointerId = 1, x = 600f, y = 400f))
        assertTrue("Active mouse gesture must remain active after unrelated pointer lifts", controller.isPointerGestureActive)
        assertTrue(secondaryClicks.isEmpty())

        // Mouse pointer lifts via ACTION_UP -> completes secondary click cleanly.
        controller.dispatchMouseUp(view, pointerId = 0, x = 402f, y = 301f)
        assertEquals(listOf(402f to 301f), secondaryClicks)
        assertFalse(controller.isPointerGestureActive)
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTapCount)
    }

    @Test
    fun activeViewportModesBlockMouseGesturesWhilePreservingPlainPrimaryClicks() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.25f
            pitch = 0.15f
            distance = 6.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        var hudEdit = false
        var passthrough = false
        var hudLoupe = false
        var secondaryClicks = 0
        var altFocusCalls = 0
        var recaptureCalls = 0
        var hudPanCalls = 0
        var passthroughDragCalls = 0
        var hudLoupeStartCalls = 0
        var hudLoupeCommitCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { hudEdit },
            onHudPan = { _, _, _ -> hudPanCalls++ },
            onSecondaryClick = { _, _, _ -> secondaryClicks++ },
            onAltPrimaryFocusDown = { _, _, _ ->
                altFocusCalls++
                true
            },
            isCameraPassthroughActive = { passthrough },
            onPassthroughDrag = { _, _, _ -> passthroughDragCalls++ },
            shouldConsumePrimaryMouseClickForRecapture = { true },
            onPrimaryMouseRecapture = { recaptureCalls++ },
            isHudLoupeModeEnabled = { hudLoupe },
            canStartHudLoupeAt = { _, _, _ -> true },
            onHudLoupeStart = { _, _, _ ->
                hudLoupeStartCalls++
                true
            },
            onHudLoupeCommit = { _, _, _ -> hudLoupeCommitCalls++ },
        )

        val blockedCombos = listOf(
            MotionEvent.BUTTON_SECONDARY to 0,
            MotionEvent.BUTTON_TERTIARY to 0,
            MotionEvent.BUTTON_PRIMARY to KeyEvent.META_ALT_ON,
            MotionEvent.BUTTON_PRIMARY to (KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON),
            MotionEvent.BUTTON_PRIMARY to (KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON),
        )

        // 1. HUD edit mode blocks non-primary mouse gestures without falling through to HUD pan,
        //    while plain primary mouse drag still pans HUD.
        hudEdit = true
        for ((buttonState, metaState) in blockedCombos) {
            controller.dispatchActionDown(
                v = view,
                pointerId = 0,
                x = 200f,
                y = 200f,
                eventTimeMs = 1_000L,
                toolType = MotionEvent.TOOL_TYPE_MOUSE,
                buttonState = buttonState,
                metaState = metaState,
            )
            assertFalse(controller.isPointerGestureActive)
            controller.dispatchMove(view, viewHeight = 1000) { if (it == 0) 280f to 240f else null }
            controller.dispatchUp(view, pointerId = 0, x = 280f, y = 240f, eventTimeMs = 1_050L)
        }
        assertEquals(0, secondaryClicks)
        assertEquals(0, altFocusCalls)
        assertEquals(0, recaptureCalls)
        assertEquals(0, hudPanCalls)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(0.25f, rig.yaw, 1e-5f)

        // Plain primary mouse drag still drives HUD edit pan.
        controller.dispatchActionDown(
            v = view,
            pointerId = 1,
            x = 200f,
            y = 200f,
            eventTimeMs = 2_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_PRIMARY,
        )
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 1) 230f to 200f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 1) 280f to 220f else null }
        controller.dispatchUp(view, pointerId = 1, x = 280f, y = 220f, eventTimeMs = 2_060L)
        assertTrue("Plain primary drag must still pan HUD in HUD edit mode", hudPanCalls > 0)
        assertEquals(0, recaptureCalls)
        hudEdit = false

        // 2. Camera passthrough mode blocks non-primary mouse gestures, while plain primary drag still drives passthrough.
        passthrough = true
        for ((buttonState, metaState) in blockedCombos) {
            controller.dispatchActionDown(
                v = view,
                pointerId = 2,
                x = 200f,
                y = 200f,
                eventTimeMs = 3_000L,
                toolType = MotionEvent.TOOL_TYPE_MOUSE,
                buttonState = buttonState,
                metaState = metaState,
            )
            assertFalse(controller.isPointerGestureActive)
            controller.dispatchMove(view, viewHeight = 1000) { if (it == 2) 280f to 240f else null }
            controller.dispatchUp(view, pointerId = 2, x = 280f, y = 240f, eventTimeMs = 3_050L)
        }
        assertEquals(0, passthroughDragCalls)

        controller.dispatchActionDown(
            v = view,
            pointerId = 3,
            x = 200f,
            y = 200f,
            eventTimeMs = 4_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_PRIMARY,
        )
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 3) 230f to 200f else null }
        controller.dispatchMove(view, viewHeight = 1000) { if (it == 3) 280f to 220f else null }
        controller.dispatchUp(view, pointerId = 3, x = 280f, y = 220f, eventTimeMs = 4_060L)
        assertTrue("Plain primary drag must still drive passthrough framing", passthroughDragCalls > 0)
        passthrough = false

        // 3. HUD loupe mode blocks non-primary mouse gestures, while plain primary press still starts/commits loupe.
        hudLoupe = true
        for ((buttonState, metaState) in blockedCombos) {
            controller.dispatchActionDown(
                v = view,
                pointerId = 4,
                x = 200f,
                y = 200f,
                eventTimeMs = 5_000L,
                toolType = MotionEvent.TOOL_TYPE_MOUSE,
                buttonState = buttonState,
                metaState = metaState,
            )
            assertFalse(controller.isPointerGestureActive)
            controller.dispatchUp(view, pointerId = 4, x = 200f, y = 200f, eventTimeMs = 5_050L)
        }
        assertEquals(0, hudLoupeStartCalls)

        controller.dispatchActionDown(
            v = view,
            pointerId = 5,
            x = 200f,
            y = 200f,
            eventTimeMs = 6_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_PRIMARY,
        )
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchUp(view, pointerId = 5, x = 205f, y = 205f, eventTimeMs = 6_050L)
        assertEquals(1, hudLoupeStartCalls)
        assertEquals(1, hudLoupeCommitCalls)
        assertEquals(0, secondaryClicks)
        assertEquals(0, altFocusCalls)
        assertEquals(0, recaptureCalls)
    }

    @Test
    fun midGestureModeActivationResetsActiveMouseDragAndSuppressesSecondaryClick() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.3f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        var hudEdit = false
        var passthrough = false
        var hudLoupe = false
        var secondaryClicks = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { hudEdit },
            isCameraPassthroughActive = { passthrough },
            isHudLoupeModeEnabled = { hudLoupe },
            onSecondaryClick = { _, _, _ -> secondaryClicks++ },
        )

        // 1. Mid-drag HUD edit activation resets tertiary pan without mutating camera freeOffset.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 300f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_TERTIARY,
                metaState = 0,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        hudEdit = true
        controller.dispatchMouseMove(380f, 360f)
        assertFalse("Mid-drag HUD edit activation must reset mouse gesture state", controller.isPointerGestureActive)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(Vec3.ZERO, rig.freeOffset)
        hudEdit = false

        // 2. Mid-click passthrough activation suppresses secondary click on release.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 1,
                x = 300f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                metaState = 0,
            ),
        )
        passthrough = true
        controller.dispatchMouseUp(view, pointerId = 1, x = 302f, y = 301f)
        assertFalse(controller.isPointerGestureActive)
        assertEquals(0, secondaryClicks)
        passthrough = false

        // 3. Mid-click HUD loupe activation suppresses secondary click on ACTION_POINTER_UP.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 2,
                x = 300f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                metaState = 0,
            ),
        )
        hudLoupe = true
        assertTrue(controller.dispatchMousePointerUp(view, pointerId = 2, x = 301f, y = 301f))
        assertFalse(controller.isPointerGestureActive)
        assertEquals(0, secondaryClicks)
    }

    @Test
    fun mouselookSuppressesDoubleTapDeferralAndRapidDoubleTapAndRestoresOnExit() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            distance = CameraRig.MIN_DISTANCE
        }
        var fallbackTapCount = 0
        val doubleTaps = ArrayList<Pair<Float, Float>>()
        val scheduled = ArrayList<Pair<Long, Runnable>>()
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            tapMaxDurationMs = 300L,
            doubleTapTimeoutMs = 300L,
            doubleTapSlopPx = 80f,
            isDoubleTapEnabled = { true },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onFallbackDoubleTap = { _, x, y -> doubleTaps += x to y },
            postDelayedAction = { _, delayMs, runnable -> scheduled += delayMs to runnable },
            cancelDelayedAction = { _, runnable -> scheduled.removeAll { it.second === runnable } },
        )
        val view = RecordingView()

        // 1. Single tap in Mouselook fires immediately with zero delay.
        controller.dispatchDown(view, pointerId = 0, x = 320f, y = 240f, eventTimeMs = 1_000L)
        controller.dispatchUp(view, pointerId = 0, x = 322f, y = 241f, eventTimeMs = 1_050L)
        assertTrue("Single tap in Mouselook must not post delayed runnable", scheduled.isEmpty())
        assertEquals(1, view.performClickCount)
        assertEquals(1, fallbackTapCount)
        assertTrue(doubleTaps.isEmpty())

        // 2. Rapid second tap within double-tap window fires a second single tap instead of double-tap.
        controller.dispatchDown(view, pointerId = 0, x = 324f, y = 242f, eventTimeMs = 1_120L)
        controller.dispatchUp(view, pointerId = 0, x = 324f, y = 242f, eventTimeMs = 1_160L)
        assertTrue("Rapid second tap in Mouselook must not post delayed runnable", scheduled.isEmpty())
        assertEquals(2, view.performClickCount)
        assertEquals(2, fallbackTapCount)
        assertTrue("Rapid taps in Mouselook must never fire double-tap", doubleTaps.isEmpty())

        // 3. Exiting Mouselook to Orbit resumes double-tap without pairing against Mouselook tap history.
        rig.selectMode(CameraMode.ORBIT)
        controller.dispatchDown(view, pointerId = 0, x = 324f, y = 242f, eventTimeMs = 1_220L)
        controller.dispatchUp(view, pointerId = 0, x = 324f, y = 242f, eventTimeMs = 1_260L)
        assertEquals("First Orbit tap after Mouselook must be deferred as a fresh single tap", 1, scheduled.size)
        assertEquals(2, view.performClickCount)
        assertTrue(doubleTaps.isEmpty())

        controller.dispatchDown(view, pointerId = 0, x = 326f, y = 244f, eventTimeMs = 1_360L)
        controller.dispatchUp(view, pointerId = 0, x = 326f, y = 244f, eventTimeMs = 1_400L)
        assertTrue(scheduled.isEmpty())
        assertEquals(2, view.performClickCount)
        assertEquals(1, doubleTaps.size)

        // 4. Entering Mouselook while an Orbit single tap is pending cancels it and fires immediately.
        controller.dispatchDown(view, pointerId = 0, x = 400f, y = 300f, eventTimeMs = 2_000L)
        controller.dispatchUp(view, pointerId = 0, x = 400f, y = 300f, eventTimeMs = 2_040L)
        assertEquals(1, scheduled.size)

        rig.selectMode(CameraMode.MOUSELOOK)
        controller.dispatchDown(view, pointerId = 0, x = 402f, y = 301f, eventTimeMs = 2_120L)
        controller.dispatchUp(view, pointerId = 0, x = 402f, y = 301f, eventTimeMs = 2_160L)
        assertTrue("Entering Mouselook must cancel any pending single-tap runnable", scheduled.isEmpty())
        assertEquals(3, view.performClickCount)
        assertEquals(3, fallbackTapCount)
        assertEquals(1, doubleTaps.size)
    }
}
