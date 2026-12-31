package app.linkpoint.viewer.world

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.Window
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.handleWindowFocusChanged
import app.linkpoint.viewer.input.CapturedInput
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.tryConsumeEscapePointerCaptureRelease
import app.linkpoint.viewer.ui.ActiveWorldTool
import app.linkpoint.viewer.ui.WorldToolPresentationMode
import app.linkpoint.viewer.ui.handleViewportTouchDownRecapture
import app.linkpoint.viewer.ui.hasVisibleDesktopFloaters
import app.linkpoint.viewer.ui.isDockedViewportPanelOpen
import app.linkpoint.viewer.wrapKeyInterceptingWindowCallback
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class DesktopMousePipelineTest {

    private class RecordingView : View(null) {
        var performClickCount = 0

        override fun performClick(): Boolean {
            performClickCount++
            return true
        }
    }

    @Test
    fun mouseScrollZoomRoutesToCameraRigEntersAndExitsMouselook() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        val rig = CameraRig().apply { distance = 3.0f }
        val receivedDeltas = ArrayList<Float>()

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.mouseScrollZoom.collect { delta ->
                receivedDeltas += delta
                rig.zoom(delta)
            }
        }

        // Scroll up (positive AXIS_VSCROLL) zooms in (negative deltaMeters).
        assertTrue(input.dispatchMouseScrollDirect(1.0f))
        assertEquals(1, receivedDeltas.size)
        assertTrue("Scroll up must produce negative zoom delta", receivedDeltas[0] < 0f)
        assertTrue("Camera distance must decrease on scroll up", rig.distance < 3.0f)

        // Repeated scroll-up ticks zoom past minimum distance into MOUSELOOK.
        repeat(6) {
            assertTrue(input.dispatchMouseScrollDirect(1.0f))
        }
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Scrolling back down (negative AXIS_VSCROLL) exits MOUSELOOK cleanly back to ORBIT.
        assertTrue(input.dispatchMouseScrollDirect(-1.0f))
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(rig.distance >= CameraRig.MIN_DISTANCE)

        // Works in FOCUS mode as well without forcing ORBIT.
        rig.enterCameraOnlyOrbit()
        val beforeFocusDist = rig.distance
        assertTrue(input.dispatchMouseScrollDirect(-1.0f))
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertTrue(rig.distance > beforeFocusDist)

        collectJob.cancel()
    }

    @Test
    fun mouseScrollIsBlockedWhenTextInputOverlayCaptureOrWorldInactive() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT)
        val received = ArrayList<Float>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.mouseScrollZoom.collect { received += it }
        }

        // World inactive
        assertFalse(input.dispatchMouseScrollDirect(1.0f))

        // Active world, but zero / NaN scroll
        input.worldActive = true
        assertFalse(input.dispatchMouseScrollDirect(0f))
        assertFalse(input.dispatchMouseScrollDirect(Float.NaN))
        assertFalse(input.dispatchMouseScrollDirect(Float.POSITIVE_INFINITY))

        // Text input focused
        val focusLease = input.acquireTextInputFocus()
        assertFalse(input.dispatchMouseScrollDirect(1.0f))
        focusLease.release()

        // Modal overlay open
        input.overlayOpen = true
        assertFalse(input.dispatchMouseScrollDirect(-1.0f))
        input.overlayOpen = false

        // Key-rebind capture active
        input.captureListener = { _: CapturedInput -> }
        assertFalse(input.dispatchMouseScrollDirect(1.0f))
        input.captureListener = null

        assertTrue("No blocked scroll event should emit zoom deltas", received.isEmpty())

        // Unblocked scroll succeeds
        assertTrue(input.dispatchMouseScrollDirect(1.0f))
        assertEquals(1, received.size)

        collectJob.cancel()
    }

    @Test
    fun secondaryClickTriggersRadialMenuWithoutPrimaryTapOrCameraDrag() {
        val rig = CameraRig().apply {
            yaw = 0.25f
            pitch = 0.2f
        }
        val view = RecordingView()
        var secondaryClick: Pair<Float, Float>? = null
        var fallbackTapCount = 0
        var hudGrabDownCount = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, _, _ ->
                hudGrabDownCount++
                false
            },
            onFallbackTap = { _, _, _ -> fallbackTapCount++ },
            onSecondaryClick = { _, x, y -> secondaryClick = x to y },
        )

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 320f,
                y = 240f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                metaState = 0,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchMouseMove(324f, 242f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 324f, y = 242f)

        assertEquals(324f to 242f, secondaryClick)
        assertEquals("Secondary click must not invoke performClick()", 0, view.performClickCount)
        assertEquals("Secondary click must not invoke primary fallback tap", 0, fallbackTapCount)
        assertEquals("Secondary click must not start a HUD grab", 0, hudGrabDownCount)
        assertEquals("Secondary click must not drag camera yaw", 0.25f, rig.yaw, 1e-5f)
        assertEquals("Secondary click must not drag camera pitch", 0.2f, rig.pitch, 1e-5f)
        assertFalse(controller.isPointerGestureActive)

        // Dragging right-click beyond slop suppresses secondary click.
        secondaryClick = null
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 320f,
                y = 240f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                metaState = 0,
            ),
        )
        controller.dispatchMouseMove(400f, 240f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 400f, y = 240f)
        assertEquals(null, secondaryClick)
    }

    @Test
    fun tertiaryDragPansCameraViaTwoFingerPanWithoutPrimaryTap() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 6.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 500f,
                y = 500f,
                buttonState = MotionEvent.BUTTON_TERTIARY,
                metaState = 0,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        controller.dispatchMouseMove(560f, 440f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 560f, y = 440f)

        assertEquals("Middle-click drag must enter FREE_PAN via handleTwoFingerPan", CameraMode.FREE_PAN, rig.mode)
        assertNotEquals("Middle-click drag must update camera freeOffset", Vec3.ZERO, rig.freeOffset)
        assertEquals("Middle-click drag must not trigger performClick()", 0, view.performClickCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun ctrlAltPrimaryDragOrbitsYawAndPitchInFocusModeWithoutCouplingAvatarHeading() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.0f
            pitch = 0.2f
        }
        val view = RecordingView()
        var focusDownCoords: Pair<Float, Float>? = null
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onAltPrimaryFocusDown = { _, x, y ->
                focusDownCoords = x to y
                rig.focusOn(Vec3(128f, 128f, 25f), focusDistance = 5.0f)
                true
            },
        )

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
            ),
        )
        assertEquals(400f to 300f, focusDownCoords)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertFalse("FOCUS mode must not couple avatar heading", rig.mode.couplesAvatarHeading)

        controller.dispatchMouseMove(480f, 260f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 480f, y = 260f)

        assertEquals(CameraMode.FOCUS, rig.mode)
        assertNotEquals("Ctrl+Alt+Left drag must orbit camera yaw", 0.0f, rig.yaw)
        assertNotEquals("Ctrl+Alt+Left drag must orbit camera pitch", 0.2f, rig.pitch)
        assertEquals("Ctrl+Alt+Left drag must not trigger performClick()", 0, view.performClickCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun altPrimaryDragOrbitsYawAndDollyZoomsVerticallyWithoutChangingPitch() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.0f
            pitch = 0.2f
            distance = 5.0f
        }
        val view = RecordingView()
        var focusDownCoords: Pair<Float, Float>? = null
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onAltPrimaryFocusDown = { _, x, y ->
                focusDownCoords = x to y
                rig.focusOn(Vec3(128f, 128f, 25f), focusDistance = 5.0f)
                true
            },
        )

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON,
            ),
        )
        assertEquals(400f to 300f, focusDownCoords)
        assertEquals(CameraMode.FOCUS, rig.mode)

        // Dragging right + up orbits yaw and dollys in (decreases distance) without altering pitch.
        controller.dispatchMouseMove(480f, 240f)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertNotEquals("Alt+Left horizontal drag must orbit yaw", 0.0f, rig.yaw)
        assertEquals("Alt+Left vertical drag must not alter pitch", 0.2f, rig.pitch, 1e-5f)
        assertTrue("Alt+Left upward drag must zoom in", rig.distance < 5.0f)

        val zoomedInDistance = rig.distance
        // Dragging down dollys out (increases distance) without altering pitch.
        controller.dispatchMouseMove(480f, 360f)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals("Alt+Left downward drag must not alter pitch", 0.2f, rig.pitch, 1e-5f)
        assertTrue("Alt+Left downward drag must zoom out", rig.distance > zoomedInDistance)

        controller.dispatchMouseUp(view, pointerId = 0, x = 480f, y = 360f)
        assertEquals("Alt+Left drag must not trigger performClick()", 0, view.performClickCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun ctrlAltShiftPrimaryDragPansCameraWithoutFocusPickOrPrimaryTap() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            distance = 6.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        var focusDownCount = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onAltPrimaryFocusDown = { _, _, _ ->
                focusDownCount++
                true
            },
        )

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 500f,
                y = 500f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON,
            ),
        )
        assertEquals("Ctrl+Alt+Shift+Left must not invoke focus pick", 0, focusDownCount)
        assertTrue(controller.isPointerGestureActive)

        controller.dispatchMouseMove(560f, 440f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 560f, y = 440f)

        assertEquals("Ctrl+Alt+Shift+Left drag must enter FREE_PAN", CameraMode.FREE_PAN, rig.mode)
        assertNotEquals("Ctrl+Alt+Shift+Left drag must update camera freeOffset", Vec3.ZERO, rig.freeOffset)
        assertEquals("Ctrl+Alt+Shift+Left drag must not trigger performClick()", 0, view.performClickCount)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun midDragModifierTransitionsSwitchAltPrimaryCameraModesWithoutReleasingButton() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.0f
            pitch = 0.2f
            distance = 5.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        // Start with plain Alt+Primary (dolly-orbit).
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON,
            ),
        )
        assertEquals(CameraMode.FOCUS, rig.mode)

        // Move vertically with plain Alt: distance changes, pitch stays unchanged.
        controller.dispatchMouseMove(400f, 250f, KeyEvent.META_ALT_ON)
        assertTrue("Alt vertical drag must dolly in", rig.distance < 5.0f)
        assertEquals("Alt vertical drag must keep pitch unchanged", 0.2f, rig.pitch, 1e-5f)

        // Press Ctrl mid-drag -> Ctrl+Alt orbit changes pitch without changing distance.
        val distBeforeOrbit = rig.distance
        controller.dispatchMouseMove(430f, 210f, KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertNotEquals("Ctrl+Alt mid-drag must orbit pitch", 0.2f, rig.pitch)
        assertEquals("Ctrl+Alt mid-drag must not dolly distance", distBeforeOrbit, rig.distance, 1e-5f)

        // Press Shift mid-drag -> Ctrl+Alt+Shift pan enters FREE_PAN and updates freeOffset.
        controller.dispatchMouseMove(
            490f,
            250f,
            KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON,
        )
        assertEquals("Ctrl+Alt+Shift mid-drag must enter FREE_PAN", CameraMode.FREE_PAN, rig.mode)
        assertNotEquals("Ctrl+Alt+Shift mid-drag must update freeOffset", Vec3.ZERO, rig.freeOffset)

        // Release Shift mid-drag -> back to Ctrl+Alt orbit in FOCUS mode.
        val pitchBeforeReOrbit = rig.pitch
        controller.dispatchMouseMove(490f, 290f, KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON)
        assertEquals("Releasing Shift mid-drag must return to FOCUS mode", CameraMode.FOCUS, rig.mode)
        assertNotEquals("Returning to Ctrl+Alt mid-drag must resume pitch orbit", pitchBeforeReOrbit, rig.pitch)

        // Release Alt mid-drag -> keeps active Alt-primary drag alive until ACTION_UP without firing tap.
        val pitchBeforeAltRelease = rig.pitch
        controller.dispatchMouseMove(490f, 330f, 0)
        assertTrue("Releasing Alt mid-drag must keep pointer gesture active", controller.isPointerGestureActive)
        assertNotEquals("Releasing Alt mid-drag must continue active drag", pitchBeforeAltRelease, rig.pitch)

        controller.dispatchMouseUp(view, pointerId = 0, x = 490f, y = 330f)
        assertFalse(controller.isPointerGestureActive)
        assertEquals("Mid-drag modifier transitions must not trigger performClick()", 0, view.performClickCount)
    }

    @Test
    fun altPrimaryMouseDragsRespectRlvaForcedMouselookLock() {
        val rig = CameraRig().apply {
            applyDistanceLimits(minMeters = 0f, maxMeters = 0f, allowCameraUnlock = false)
        }
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertTrue(rig.isMouselookForced())

        val view = RecordingView()
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 300f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON,
            ),
        )
        controller.dispatchMouseMove(340f, 380f, KeyEvent.META_ALT_ON)
        assertEquals("Forced mouselook must block Alt+Primary zoom exit", CameraMode.MOUSELOOK, rig.mode)

        controller.dispatchMouseMove(
            380f,
            340f,
            KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON or KeyEvent.META_SHIFT_ON,
        )
        assertEquals("Forced mouselook must block Ctrl+Alt+Shift pan", CameraMode.MOUSELOOK, rig.mode)
        assertEquals(Vec3.ZERO, rig.freeOffset)

        controller.dispatchMouseUp(view, pointerId = 0, x = 380f, y = 340f)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun plainPrimaryPressDoesNotClaimDesktopMouseGesture() {
        val rig = CameraRig()
        val view = RecordingView()
        val controller = ViewportTouchController(cameraRig = rig, touchSlopPx = 16f)

        assertFalse(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 100f,
                y = 100f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = 0,
            ),
        )
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun pointerCapturePolicyEnforcesMouselookFocusAndOverlayGuards() {
        assertTrue(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = false,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = false,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = false,
                overlayOpen = false,
                textInputFocused = false,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = true,
                textInputFocused = false,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = true,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = true,
            ),
        )
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = true,
            ),
        )
        assertFalse(
            "Pointer capture must be suppressed whenever Theater Mode cockpit is active (even before externalSurfaceReady)",
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = false,
                theaterCockpitActive = true,
            ),
        )
        assertTrue(
            "Passive open desktop floaters without focus must allow pointer capture",
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = false,
                theaterCockpitActive = false,
                desktopFloaterFocused = false,
            ),
        )
        assertFalse(
            "Pointer capture must be suppressed whenever a desktop floater holds focus",
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                isInPip = false,
                dockedPanelOpen = false,
                theaterCockpitActive = false,
                desktopFloaterFocused = true,
            ),
        )
    }

    @Test
    fun hasVisibleDesktopFloatersRespectsModeZenMinimisedAndWorldPanel() {
        val defaultState = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1600, heightDp = 960),
        )

        // Default layout has radar, chat, and friends open, but non-desktop layouts do not
        // report visible desktop floaters.
        assertFalse(
            hasVisibleDesktopFloaters(
                layoutState = defaultState,
                desktopFloatersActive = false,
            ),
        )

        // In DESKTOP_FLOATERS mode, open non-minimized default floaters are reported visible.
        assertTrue(
            hasVisibleDesktopFloaters(
                layoutState = defaultState,
                desktopFloatersActive = true,
            ),
        )

        // Zen mode hides all floaters.
        assertFalse(
            hasVisibleDesktopFloaters(
                layoutState = defaultState.copy(zen = true),
                desktopFloatersActive = true,
            ),
        )

        // Minimizing every open non-world_3d floater leaves no visible floaters.
        val allMinimised = defaultState.copy(
            panels = defaultState.panels.mapValues { (id, panel) ->
                if (id == "world_3d") panel else panel.copy(minimised = true)
            },
        )
        assertFalse(
            hasVisibleDesktopFloaters(
                layoutState = allMinimised,
                desktopFloatersActive = true,
            ),
        )

        // Closing every non-world_3d floater leaves no visible floaters even though world_3d is open.
        val allClosed = defaultState.copy(
            panels = defaultState.panels.mapValues { (id, panel) ->
                if (id == "world_3d") panel.copy(open = true, minimised = false) else panel.copy(open = false, minimised = false)
            },
        )
        assertFalse(
            hasVisibleDesktopFloaters(
                layoutState = allClosed,
                desktopFloatersActive = true,
            ),
        )

        // Opening a single floater (e.g. inventory via Ctrl+I) reports a visible floater again.
        val inventoryState = allClosed.panels.getValue("inventory").copy(open = true, minimised = false)
        val inventoryOpen = allClosed.copy(panels = allClosed.panels + ("inventory" to inventoryState))
        assertTrue(
            hasVisibleDesktopFloaters(
                layoutState = inventoryOpen,
                desktopFloatersActive = true,
            ),
        )
    }

    @Test
    fun focusingDesktopFloaterInMouselookReleasesCaptureWithoutExitingMouselookAndRecapturesOnViewportClick() {
        val rig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()
        val defaultState = LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1600, heightDp = 960),
        )
        // Default desktop layout has radar, chat (canClose = false), and friends visible.
        assertTrue(
            hasVisibleDesktopFloaters(
                layoutState = defaultState,
                desktopFloatersActive = true,
            ),
        )

        var desktopFloaterFocused = false
        var desktopModalOverlayOpen = false

        fun shouldCaptureNow(
            desktopFloaterFocusedOverride: Boolean = desktopFloaterFocused,
        ): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen || desktopModalOverlayOpen,
            textInputFocused = input.textInputFocused,
            desktopFloaterFocused = desktopFloaterFocusedOverride,
        )

        var lastAction = PointerCaptureLossAction.NONE
        input.onPointerCaptureChangedListener = { hasCapture ->
            val shouldCapture = shouldCaptureNow()
            lastAction = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCapture,
                isMouselookForced = rig.isMouselookForced(),
            )
            if (lastAction == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        // Passive visible default floaters (unfocused) allow mouselook pointer capture.
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(true)
        input.setPointerCaptured(true)
        assertTrue(tracker.isCaptured)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Focusing or opening a desktop floater triggers a policy-driven release without exiting mouselook.
        desktopFloaterFocused = true
        assertFalse(shouldCaptureNow())
        tracker.onPolicyUpdated(false)
        input.setPointerCaptured(false)

        assertEquals(PointerCaptureLossAction.NONE, lastAction)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse(tracker.isCaptured)
        assertFalse(tracker.awaitingClickRecapture)
        assertFalse(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = true,
            ),
        )
        assertFalse(
            "While floater remains focused, policy itself keeps capture suppressed",
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )

        // Primary mouse click on the 3D viewport evaluates recapture with non-modal floater focus cleared.
        assertTrue(
            "Primary mouse click on viewport returning from focused floater must be consumed for recapture",
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(desktopFloaterFocusedOverride = desktopModalOverlayOpen),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )

        // Viewport touch-down clears desktopFloaterFocused synchronously and recaptures the pointer.
        if (!desktopModalOverlayOpen) {
            desktopFloaterFocused = false
        }
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(true)
        assertTrue(
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )
        input.setPointerCaptured(true)
        assertTrue(tracker.isCaptured)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Opening a desktop modal overlay releases capture and keeps viewport clicks from recapturing.
        desktopModalOverlayOpen = true
        desktopFloaterFocused = true
        assertFalse(shouldCaptureNow())
        tracker.onPolicyUpdated(false)
        input.setPointerCaptured(false)
        assertEquals(PointerCaptureLossAction.NONE, lastAction)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse(
            "Clicking viewport while a desktop modal overlay is open must keep capture blocked",
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(desktopFloaterFocusedOverride = desktopModalOverlayOpen),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )

        // Dismissing the desktop modal restores capture cleanly even while passive floaters remain visible.
        desktopModalOverlayOpen = false
        desktopFloaterFocused = false
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(true)
        input.setPointerCaptured(true)
        assertTrue(tracker.isCaptured)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
    }

    @Test
    fun windowFocusLossAndPointerCaptureCallbackSynchronizeState() {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        assertTrue(input.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(input.axes.value.moveForward > 0.5f)

        var baseCaptureState: Boolean? = null
        val baseCallback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
        ) { _, method, args ->
            if (method.name == "onPointerCaptureChanged" && args != null && args.isNotEmpty()) {
                baseCaptureState = args[0] as Boolean
                null
            } else {
                when (method.returnType) {
                    java.lang.Boolean.TYPE -> false
                    java.lang.Integer.TYPE -> 0
                    else -> null
                }
            }
        } as Window.Callback

        val wrapped = wrapKeyInterceptingWindowCallback(
            baseCallback = baseCallback,
            onPointerCaptureChanged = { input.setPointerCaptured(it) },
            onKeyEvent = { false },
        )

        wrapped.onPointerCaptureChanged(true)
        assertTrue(input.pointerCaptured.value)
        assertEquals(true, baseCaptureState)

        var releaseCalls = 0
        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = input,
            releasePointerCapture = { releaseCalls++ },
        )
        assertFalse(input.windowHasFocus.value)
        assertFalse(input.pointerCaptured.value)
        assertEquals(0f, input.axes.value.moveForward, 1e-5f)
        assertEquals(1, releaseCalls)

        handleWindowFocusChanged(
            hasFocus = true,
            worldInput = input,
            releasePointerCapture = { releaseCalls++ },
        )
        assertTrue(input.windowHasFocus.value)
        assertEquals(1, releaseCalls)
    }

    @Test
    fun mouseHoverThrottleEnforces15HzCapAnd6PxMovementThreshold() {
        val throttle = MouseHoverThrottle(
            minIntervalMs = MouseHoverThrottle.DEFAULT_MIN_INTERVAL_MS,
            minMovementPx = MouseHoverThrottle.DEFAULT_MIN_MOVEMENT_PX,
        )

        // First hover sample always dispatches.
        assertTrue(throttle.shouldDispatch(100f, 100f, eventTimeMs = 1_000L))

        // Large movement before 66 ms interval is throttled.
        assertFalse(throttle.shouldDispatch(150f, 150f, eventTimeMs = 1_030L))
        assertFalse(throttle.shouldDispatch(160f, 150f, eventTimeMs = 1_065L))

        // Micro-movement <= 6 px after 66 ms interval is suppressed.
        assertFalse(throttle.shouldDispatch(104f, 103f, eventTimeMs = 1_100L))
        assertFalse(throttle.shouldDispatch(106f, 100f, eventTimeMs = 1_200L))

        // Movement > 6 px and >= 66 ms after last dispatch fires.
        assertTrue(throttle.shouldDispatch(107f, 100f, eventTimeMs = 1_200L))

        // Immediate follow-up is throttled again.
        assertFalse(throttle.shouldDispatch(200f, 200f, eventTimeMs = 1_220L))

        // Reset (on ACTION_HOVER_EXIT or pointer capture) allows immediate next hover.
        throttle.reset()
        assertTrue(throttle.shouldDispatch(107f, 100f, eventTimeMs = 1_221L))
    }

    @Test
    fun batchedRelativeMouseHistorySumsHistoricalAndCurrentDeltas() {
        val histX = floatArrayOf(1.5f, -0.5f, 3.0f)
        val histY = floatArrayOf(-2.0f, 0.5f, 1.5f)
        var summedDx = 0f
        var summedDy = 0f

        sumRelativeMouseDeltas(
            historySize = histX.size,
            historicalX = { i -> histX[i] },
            historicalY = { i -> histY[i] },
            currentX = 2.0f,
            currentY = -1.0f,
        ) { dx, dy ->
            summedDx = dx
            summedDy = dy
        }

        assertEquals(6.0f, summedDx, 1e-5f)
        assertEquals(-1.0f, summedDy, 1e-5f)

        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = summedDx,
                y = summedDy,
                buttonState = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(listOf(6.0f to -1.0f), deltas)

        // Zero history forwards current sample unchanged.
        sumRelativeMouseDeltas(
            historySize = 0,
            historicalX = { 0f },
            historicalY = { 0f },
            currentX = -4.25f,
            currentY = 2.75f,
        ) { dx, dy ->
            summedDx = dx
            summedDy = dy
        }
        assertEquals(-4.25f, summedDx, 1e-5f)
        assertEquals(2.75f, summedDy, 1e-5f)

        // Non-finite historical samples are skipped instead of poisoning the sum.
        val badHistX = floatArrayOf(Float.NaN, 2.0f, Float.POSITIVE_INFINITY)
        val badHistY = floatArrayOf(1.0f, -3.0f, 0.5f)
        sumRelativeMouseDeltas(
            historySize = badHistX.size,
            historicalX = { i -> badHistX[i] },
            historicalY = { i -> badHistY[i] },
            currentX = 1.5f,
            currentY = 0.5f,
        ) { dx, dy ->
            summedDx = dx
            summedDy = dy
        }
        assertEquals(3.5f, summedDx, 1e-5f)
        assertEquals(-2.5f, summedDy, 1e-5f)
    }

    @Test
    fun touchpadCapturedPointerTracksRelativeAnchorWithoutJumps() {
        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()
        val primaryActions = ArrayList<Boolean>()

        // ACTION_DOWN at absolute touchpad coordinates seeds the anchor with zero delta.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 640f,
                y = 480f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue("ACTION_DOWN must not emit a delta", deltas.isEmpty())

        // Subsequent ACTION_MOVE emits relative deltas from the anchor.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 652f,
                y = 475f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 650f,
                y = 485f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertEquals(listOf(12f to -5f, -2f to 10f), deltas)

        // Lifting the finger clears the anchor so touching down elsewhere never jumps.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_UP,
                x = 650f,
                y = 485f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 120f,
                y = 900f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 124f,
                y = 898f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )

        assertEquals(listOf(12f to -5f, -2f to 10f, 4f to -2f), deltas)
        assertTrue("Bare touchpad finger contact must not trigger primary actions", primaryActions.isEmpty())
    }

    @Test
    fun touchpadRestingFingerWhenCaptureStartsSeedsAnchorWithoutJump() {
        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()

        // First ACTION_MOVE with no prior ACTION_DOWN seeds anchor with zero delta.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 500f,
                y = 300f,
                buttonState = 0,
                pointerId = 2,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue("First ACTION_MOVE without anchor must emit zero delta", deltas.isEmpty())

        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 508f,
                y = 294f,
                buttonState = 0,
                pointerId = 2,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(listOf(8f to -6f), deltas)
    }

    @Test
    fun touchpadMultiFingerPointerUpClearsOnlyTrackedPointerAnchor() {
        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()

        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 200f,
                y = 200f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        // Second finger touches down at a different coordinate; tracked pointer 0 remains active.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_POINTER_DOWN,
                x = 700f,
                y = 700f,
                buttonState = 0,
                pointerId = 1,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        // Lifting non-tracked pointer 1 preserves pointer 0's anchor.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_POINTER_UP,
                x = 700f,
                y = 700f,
                buttonState = 0,
                pointerId = 1,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(0, processor.activeTouchpadPointerId)
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 205f,
                y = 197f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(listOf(5f to -3f), deltas)

        // Lifting tracked pointer 0 clears the anchor so pointer 1 re-seeds cleanly without jumping.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_POINTER_UP,
                x = 205f,
                y = 197f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(MotionEvent.INVALID_POINTER_ID, processor.activeTouchpadPointerId)
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 710f,
                y = 705f,
                buttonState = 0,
                pointerId = 1,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals("Re-seeding on pointer 1 must not emit a jump delta", listOf(5f to -3f), deltas)
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 716f,
                y = 702f,
                buttonState = 0,
                pointerId = 1,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertEquals(listOf(5f to -3f, 6f to -3f), deltas)
    }

    @Test
    fun capturedPointerPrimaryActionEnforcesButtonPrimaryTransitions() {
        val processor = CapturedPointerEventProcessor()
        val primaryActions = ArrayList<Boolean>()

        // Secondary button alone never triggers primary action.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 0f,
                y = 0f,
                buttonState = MotionEvent.BUTTON_SECONDARY,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_UP,
                x = 0f,
                y = 0f,
                buttonState = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(primaryActions.isEmpty())

        // Mouse left-click: ACTION_DOWN + ACTION_BUTTON_PRESS emits true once; release emits false once.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 0f,
                y = 0f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_BUTTON_PRESS,
                x = 0f,
                y = 0f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        // Pressing and releasing secondary while primary stays held does not release primary.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_BUTTON_PRESS,
                x = 0f,
                y = 0f,
                buttonState = MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_BUTTON_RELEASE,
                x = 0f,
                y = 0f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(processor.isPrimaryActionPressed)
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_BUTTON_RELEASE,
                x = 0f,
                y = 0f,
                buttonState = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_UP,
                x = 0f,
                y = 0f,
                buttonState = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertEquals(listOf(true, false), primaryActions)
        assertFalse(processor.isPrimaryActionPressed)

        // Clickpad press during touchpad move transitions primary action cleanly, and ACTION_CANCEL releases it.
        primaryActions.clear()
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 300f,
                y = 300f,
                buttonState = 0,
                pointerId = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 302f,
                y = 301f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                pointerId = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_CANCEL,
                x = 302f,
                y = 301f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                pointerId = 0,
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertEquals(listOf(true, false), primaryActions)
        assertFalse(processor.isPrimaryActionPressed)
    }

    @Test
    fun capturedPointerResetClearsAnchorAndReleasesStuckPrimaryAction() {
        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()
        val primaryActions = ArrayList<Boolean>()

        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = 400f,
                y = 400f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
                onPrimaryAction = { primaryActions += it },
            ),
        )
        assertTrue(processor.isPrimaryActionPressed)

        // Losing pointer capture while primary is held releases it once and clears anchor.
        processor.reset { primaryActions += it }
        assertFalse(processor.isPrimaryActionPressed)
        assertEquals(MotionEvent.INVALID_POINTER_ID, processor.activeTouchpadPointerId)
        assertEquals(listOf(true, false), primaryActions)

        // Calling reset again is idempotent and does not emit duplicate false.
        processor.reset { primaryActions += it }
        assertEquals(listOf(true, false), primaryActions)

        // Next touchpad move after reset re-seeds anchor with zero delta.
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 50f,
                y = 50f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue("Move after reset must re-seed anchor without jumping", deltas.isEmpty())
    }

    @Test
    fun capturedPointerGuardsNonFiniteInputsAndForwardsFiniteScroll() {
        val processor = CapturedPointerEventProcessor()
        val deltas = ArrayList<Pair<Float, Float>>()
        val scrolls = ArrayList<Float>()

        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = Float.NaN,
                y = 1f,
                buttonState = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 1f,
                y = Float.POSITIVE_INFINITY,
                buttonState = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = 0f,
                y = 0f,
                buttonState = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_DOWN,
                x = Float.NaN,
                y = 100f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_TOUCHPAD,
                actionMasked = MotionEvent.ACTION_MOVE,
                x = Float.NEGATIVE_INFINITY,
                y = 100f,
                buttonState = 0,
                pointerId = 0,
                onDelta = { dx, dy -> deltas += dx to dy },
            ),
        )
        assertTrue("Non-finite or zero inputs must not emit deltas", deltas.isEmpty())

        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                x = 0f,
                y = 0f,
                buttonState = 0,
                vscroll = Float.NaN,
                onScroll = { scrolls += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                x = 0f,
                y = 0f,
                buttonState = 0,
                vscroll = Float.POSITIVE_INFINITY,
                onScroll = { scrolls += it },
            ),
        )
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                x = 0f,
                y = 0f,
                buttonState = 0,
                vscroll = 1.5f,
                onScroll = { scrolls += it },
            ),
        )
        assertEquals(listOf(1.5f), scrolls)
    }

    @Test
    fun dockedViewportToolsAndCamControlsReleasePointerCapture() {
        val dockedTools = ActiveWorldTool.entries.filter {
            it.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT
        }
        assertEquals(
            setOf(
                ActiveWorldTool.QUICK_PREFS,
                ActiveWorldTool.AO,
                ActiveWorldTool.PHOTOTOOLS,
                ActiveWorldTool.EEP_EDITOR,
                ActiveWorldTool.POSER,
                ActiveWorldTool.PLACES,
                ActiveWorldTool.BODY_SHAPE,
                ActiveWorldTool.OUTFITS,
                ActiveWorldTool.ANIMATION_EXPLORER,
                ActiveWorldTool.BUILD_STUDIO,
                ActiveWorldTool.TERRAIN_SCULPT,
                ActiveWorldTool.SCRIPT_DEBUG,
            ),
            dockedTools.toSet(),
        )

        for (tool in dockedTools) {
            val dockedOpen = isDockedViewportPanelOpen(activeTool = tool, camControlsExpanded = false)
            assertTrue("Expected $tool to report dockedPanelOpen=true", dockedOpen)
            assertFalse(
                "Pointer capture must release when docked tool $tool is open",
                PointerCapturePolicy.shouldCapture(
                    isMouselook = true,
                    worldActive = true,
                    windowHasFocus = true,
                    overlayOpen = false,
                    textInputFocused = false,
                    dockedPanelOpen = dockedOpen,
                ),
            )
        }

        // Camera controls expanded releases capture even when no tool is active.
        val camControlsDocked = isDockedViewportPanelOpen(
            activeTool = ActiveWorldTool.NONE,
            camControlsExpanded = true,
        )
        assertTrue(camControlsDocked)
        assertFalse(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                dockedPanelOpen = camControlsDocked,
            ),
        )

        // Closing docked tools and camera controls restores pointer capture.
        val closed = isDockedViewportPanelOpen(
            activeTool = ActiveWorldTool.NONE,
            camControlsExpanded = false,
        )
        assertFalse(closed)
        assertTrue(
            PointerCapturePolicy.shouldCapture(
                isMouselook = true,
                worldActive = true,
                windowHasFocus = true,
                overlayOpen = false,
                textInputFocused = false,
                dockedPanelOpen = closed,
            ),
        )
    }

    @Test
    fun scaleCapturedPointerDeltaAppliesInvertLookXAndInvertLookY() {
        var outDx = 0f
        var outDy = 0f

        scaleCapturedPointerDelta(
            dx = 10f,
            dy = -4f,
            sensitivity = 1.5f,
            invertLookX = false,
            invertLookY = false,
        ) { dx, dy ->
            outDx = dx
            outDy = dy
        }
        assertEquals(15f, outDx, 1e-5f)
        assertEquals(-6f, outDy, 1e-5f)

        scaleCapturedPointerDelta(
            dx = 10f,
            dy = -4f,
            sensitivity = 1.5f,
            invertLookX = true,
            invertLookY = false,
        ) { dx, dy ->
            outDx = dx
            outDy = dy
        }
        assertEquals(-15f, outDx, 1e-5f)
        assertEquals(-6f, outDy, 1e-5f)

        scaleCapturedPointerDelta(
            dx = 10f,
            dy = -4f,
            sensitivity = 1.5f,
            invertLookX = false,
            invertLookY = true,
        ) { dx, dy ->
            outDx = dx
            outDy = dy
        }
        assertEquals(15f, outDx, 1e-5f)
        assertEquals(6f, outDy, 1e-5f)

        scaleCapturedPointerDelta(
            dx = 10f,
            dy = -4f,
            sensitivity = 1.5f,
            invertLookX = true,
            invertLookY = true,
        ) { dx, dy ->
            outDx = dx
            outDy = dy
        }
        assertEquals(-15f, outDx, 1e-5f)
        assertEquals(6f, outDy, 1e-5f)

        // End-to-end check with CameraRig in MOUSELOOK: invertLookX reverses yaw sign.
        val normalRig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            yaw = 0f
            pitch = 0f
        }
        val invertedRig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            yaw = 0f
            pitch = 0f
        }
        scaleCapturedPointerDelta(
            dx = 20f,
            dy = 0f,
            sensitivity = 1.0f,
            invertLookX = false,
            invertLookY = false,
        ) { dx, dy ->
            normalRig.handleTouchDrag(dx, dy)
        }
        scaleCapturedPointerDelta(
            dx = 20f,
            dy = 0f,
            sensitivity = 1.0f,
            invertLookX = true,
            invertLookY = false,
        ) { dx, dy ->
            invertedRig.handleTouchDrag(dx, dy)
        }
        assertNotEquals(0f, normalRig.yaw)
        assertEquals(-normalRig.yaw, invertedRig.yaw, 1e-5f)
    }

    @Test
    fun genericMotionEventIgnoresUncapturedMouseScrollAndKeepsJoystickMove() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        val receivedZooms = ArrayList<Float>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.mouseScrollZoom.collect { receivedZooms += it }
        }

        // Uncaptured mouse ACTION_SCROLL must NOT be intercepted globally by WorldInputController.
        assertFalse(
            input.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_MOUSE,
                action = MotionEvent.ACTION_SCROLL,
                axisValue = { axis -> if (axis == MotionEvent.AXIS_VSCROLL) 1.0f else 0f },
            ),
        )
        assertFalse(
            input.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                action = MotionEvent.ACTION_SCROLL,
                axisValue = { axis -> if (axis == MotionEvent.AXIS_VSCROLL) -2.0f else 0f },
            ),
        )
        assertTrue("Global generic motion handler must not emit mouseScrollZoom", receivedZooms.isEmpty())

        // Joystick/gamepad ACTION_MOVE must continue to be intercepted globally.
        assertTrue(
            input.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK,
                action = MotionEvent.ACTION_MOVE,
                axisValue = { axis -> if (axis == MotionEvent.AXIS_Y) -1.0f else 0f },
            ),
        )
        assertTrue("Joystick forward stick must update moveForward axis", input.axes.value.moveForward > 0.5f)

        assertTrue(
            input.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                axisValue = { axis -> if (axis == MotionEvent.AXIS_X) 1.0f else 0f },
            ),
        )
        assertTrue("Gamepad strafe stick must update moveStrafe axis", input.axes.value.moveStrafe < -0.5f)

        // Exact-source mismatch (SOURCE_GAMEPAD or combined bitmask) still resolves right-stick & flat deadzones.
        input.clearHeld()
        val bipolar = app.linkpoint.viewer.input.StickAxisRange(min = -1f, max = 1f, flat = 0.05f)
        val highFlat = app.linkpoint.viewer.input.StickAxisRange(min = -1f, max = 1f, flat = 0.25f)
        assertTrue(
            input.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 12,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_X -> 0.20f
                        MotionEvent.AXIS_Z -> 0.90f
                        else -> 0f
                    }
                },
                motionRangeLookup = { axis, src ->
                    if (src == InputDevice.SOURCE_JOYSTICK) {
                        when (axis) {
                            MotionEvent.AXIS_X, MotionEvent.AXIS_Y -> highFlat
                            MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> bipolar
                            else -> null
                        }
                    } else {
                        null
                    }
                },
            ),
        )
        assertEquals("Hardware flat zone must suppress drift under combined source bitmask", 0f, input.axes.value.moveStrafe, 1e-4f)
        assertTrue("Right stick must remain active under combined source bitmask", input.axes.value.lookYaw > 0.5f)

        collectJob.cancel()
    }

    @Test
    fun viewportMouseScrollCallbackRoutesToMouseScrollZoomAndIgnoresNonMouseEvents() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT)
        input.worldActive = true
        val receivedZooms = ArrayList<Float>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.mouseScrollZoom.collect { receivedZooms += it }
        }
        val onMouseScroll: (Float) -> Boolean = { vscroll -> input.dispatchMouseScrollDirect(vscroll) }

        // Viewport-originated mouse ACTION_SCROLL routes to mouseScrollZoom.
        assertTrue(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_MOUSE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                vscroll = 1.0f,
                onMouseScroll = onMouseScroll,
            ),
        )
        assertEquals(1, receivedZooms.size)
        assertTrue("Scroll up must emit negative zoom delta", receivedZooms[0] < 0f)

        // Non-mouse or non-scroll events do not trigger viewport mouse scroll.
        assertFalse(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_STYLUS,
                actionMasked = MotionEvent.ACTION_BUTTON_PRESS,
                vscroll = 1.0f,
                onMouseScroll = onMouseScroll,
            ),
        )
        assertFalse(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_MOUSE,
                actionMasked = MotionEvent.ACTION_HOVER_MOVE,
                vscroll = 1.0f,
                onMouseScroll = onMouseScroll,
            ),
        )
        assertFalse(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_MOUSE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                vscroll = 0f,
                onMouseScroll = onMouseScroll,
            ),
        )
        assertFalse(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_MOUSE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                vscroll = Float.NaN,
                onMouseScroll = onMouseScroll,
            ),
        )

        // Guards on dispatchMouseScrollDirect remain enforced.
        input.overlayOpen = true
        assertFalse(
            dispatchViewportMouseScroll(
                source = InputDevice.SOURCE_MOUSE,
                actionMasked = MotionEvent.ACTION_SCROLL,
                vscroll = -1.0f,
                onMouseScroll = onMouseScroll,
            ),
        )
        input.overlayOpen = false
        assertEquals(1, receivedZooms.size)

        collectJob.cancel()
    }

    @Test
    fun rawCapturedPointerDeltasRoutedToCameraRigApplyLookPreferencesOnceWithoutDoubleInversion() {
        val baseRig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            yaw = 0f
            pitch = 0f
        }
        val configuredRig = CameraRig().apply {
            selectMode(CameraMode.MOUSELOOK)
            yaw = 0f
            pitch = 0f
            lookPreferences = CameraLookPreferences(
                sensitivity = 1.75f,
                invertX = true,
                invertY = true,
            )
        }

        val processor = CapturedPointerEventProcessor()
        var capturedDx = 0f
        var capturedDy = 0f
        assertTrue(
            processor.process(
                source = InputDevice.SOURCE_MOUSE_RELATIVE,
                actionMasked = MotionEvent.ACTION_MOVE,
                pointerId = 0,
                x = 24f,
                y = -12f,
                buttonState = 0,
                onDelta = { dx, dy ->
                    capturedDx = dx
                    capturedDy = dy
                },
                onPrimaryAction = {},
            ),
        )

        // Passing raw deltas directly to CameraRig applies sensitivity and X/Y inversion once.
        baseRig.handleTouchDrag(capturedDx, capturedDy)
        configuredRig.handleTouchDrag(capturedDx, capturedDy)

        assertNotEquals(0f, baseRig.yaw)
        assertNotEquals(0f, baseRig.pitch)
        assertEquals(-baseRig.yaw * 1.75f, configuredRig.yaw, 1e-5f)
        assertEquals(-baseRig.pitch * 1.75f, configuredRig.pitch, 1e-5f)
    }

    @Test
    fun externalCaptureLossInUnforcedMouselookExitsToOrbitAndIsIdempotent() {
        val rig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        var exitCount = 0
        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                exitCount++
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        // Enter mouselook and acquire OS pointer capture.
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)
        assertTrue(tracker.isCaptured)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(0, exitCount)

        // OS drops pointer capture externally while window keeps focus.
        input.setPointerCaptured(false)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(1, exitCount)
        assertFalse(tracker.isCaptured)
        assertFalse(tracker.awaitingClickRecapture)

        // Duplicate callback (e.g. both Window.Callback and WorldSurfaceView) is idempotent.
        input.setPointerCaptured(false)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(1, exitCount)
    }

    @Test
    fun escapeWithReboundResetCameraReleasesCaptureAndExitsUnforcedMouselook() {
        val reboundConfig = InputConfig.DEFAULT.copy(
            keyBindings = InputConfig.DEFAULT.keyBindings +
                (WorldAction.RESET_CAMERA to listOf(KeyChord(KeyEvent.KEYCODE_R))),
        )
        val input = WorldInputController(reboundConfig).apply { worldActive = true }
        val rig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tracker = PointerCaptureStateTracker()

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        val baseCallback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                else -> null
            }
        } as Window.Callback

        val wrapped = wrapKeyInterceptingWindowCallback(
            baseCallback = baseCallback,
            onPointerCaptureChanged = { hasCapture -> input.setPointerCaptured(hasCapture) },
            onKeyEvent = { false },
        )

        tracker.onPolicyUpdated(shouldCaptureNow())
        wrapped.onPointerCaptureChanged(true)
        assertTrue(input.pointerCaptured.value)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Pressing Escape with RESET_CAMERA rebound is not consumed by WorldInput,
        // while MainActivity still releases pointer capture and Window.Callback reports capture loss.
        assertFalse(input.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true))
        wrapped.onPointerCaptureChanged(false)

        assertFalse(input.pointerCaptured.value)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertFalse(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )
    }

    @Test
    fun escapeDuringCapturedUnforcedMouselookReleasesCaptureWithoutResettingCameraThenResetsOnNextEscape() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val rig = CameraRig().apply {
            distance = 9.5f
            fovDegrees = 45f
            rollDegrees = 12f
            pitch = 0.25f
            yaw = 1.2f
            selectMode(CameraMode.MOUSELOOK)
        }
        val tracker = PointerCaptureStateTracker()
        val emittedActions = ArrayList<WorldAction>()

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.actions.collect { action ->
                emittedActions += action
                if (action == WorldAction.RESET_CAMERA) {
                    rig.resetToDefault(avatarYaw = 0f)
                }
            }
        }

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        val baseCallback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                else -> null
            }
        } as Window.Callback

        val wrapped = wrapKeyInterceptingWindowCallback(
            baseCallback = baseCallback,
            onPointerCaptureChanged = { hasCapture -> input.setPointerCaptured(hasCapture) },
            onKeyEvent = { false },
        )

        var releaseCalls = 0
        fun dispatchWindowKey(action: Int, keyCode: Int): Boolean {
            if (
                tryConsumeEscapePointerCaptureRelease(
                    action = action,
                    keyCode = keyCode,
                    pointerCaptured = input.pointerCaptured.value,
                    releasePointerCapture = {
                        releaseCalls++
                        wrapped.onPointerCaptureChanged(false)
                    },
                )
            ) {
                return true
            }
            return input.dispatchKeyDirect(keyCode, down = action == KeyEvent.ACTION_DOWN)
        }

        tracker.onPolicyUpdated(shouldCaptureNow())
        wrapped.onPointerCaptureChanged(true)
        assertTrue(input.pointerCaptured.value)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Non-Escape keys while captured do not release pointer capture.
        assertFalse(
            tryConsumeEscapePointerCaptureRelease(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_W,
                pointerCaptured = input.pointerCaptured.value,
                releasePointerCapture = { releaseCalls++ },
            ),
        )
        assertEquals(0, releaseCalls)
        assertTrue(input.pointerCaptured.value)

        // Pressing Escape while captured consumes the keypress to release capture without resetting camera.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
        assertEquals(1, releaseCalls)
        assertFalse(input.pointerCaptured.value)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertTrue(emittedActions.isEmpty())
        assertEquals(45f, rig.fovDegrees, 1e-4f)
        assertEquals(12f, rig.rollDegrees, 1e-4f)
        assertEquals(9.5f, rig.distance, 1e-4f)
        assertEquals(0.25f, rig.pitch, 1e-4f)
        assertEquals(1.2f, rig.yaw, 1e-4f)
        assertFalse(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )

        // Releasing Escape after capture loss does not emit RESET_CAMERA.
        val _ = dispatchWindowKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE)
        assertTrue(emittedActions.isEmpty())
        assertEquals(45f, rig.fovDegrees, 1e-4f)
        assertEquals(12f, rig.rollDegrees, 1e-4f)

        // Pressing Escape again once uncaptured reaches WorldInput and resets the camera.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
        assertEquals(1, releaseCalls)
        assertEquals(listOf(WorldAction.RESET_CAMERA), emittedActions)
        assertEquals(60f, rig.fovDegrees, 1e-4f)
        assertEquals(0f, rig.rollDegrees, 1e-4f)
        assertEquals(0f, rig.yaw, 1e-4f)
        assertNotEquals(9.5f, rig.distance, 1e-4f)

        collectJob.cancel()
    }

    @Test
    fun modifiedEscapeChordsDuringCapturedMouselookPreserveCaptureAndShiftEscapeReleasesControls() = runTest {
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val rig = CameraRig().apply {
            distance = 9.5f
            fovDegrees = 45f
            rollDegrees = 12f
            pitch = 0.25f
            yaw = 1.2f
            selectMode(CameraMode.MOUSELOOK)
        }
        val tracker = PointerCaptureStateTracker()
        val emittedActions = ArrayList<WorldAction>()

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.actions.collect { action ->
                emittedActions += action
            }
        }

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        val baseCallback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                else -> null
            }
        } as Window.Callback

        val wrapped = wrapKeyInterceptingWindowCallback(
            baseCallback = baseCallback,
            onPointerCaptureChanged = { hasCapture -> input.setPointerCaptured(hasCapture) },
            onKeyEvent = { false },
        )

        var releaseCalls = 0
        fun dispatchWindowKey(
            action: Int,
            keyCode: Int,
            shift: Boolean = false,
            ctrl: Boolean = false,
            alt: Boolean = false,
        ): Boolean {
            if (
                tryConsumeEscapePointerCaptureRelease(
                    action = action,
                    keyCode = keyCode,
                    pointerCaptured = input.pointerCaptured.value,
                    hasModifiers = shift || ctrl || alt,
                    releasePointerCapture = {
                        releaseCalls++
                        wrapped.onPointerCaptureChanged(false)
                    },
                )
            ) {
                return true
            }
            return input.dispatchKeyDirect(
                keyCode = keyCode,
                down = action == KeyEvent.ACTION_DOWN,
                shift = shift,
                ctrl = ctrl,
                alt = alt,
            )
        }

        tracker.onPolicyUpdated(shouldCaptureNow())
        wrapped.onPointerCaptureChanged(true)
        assertTrue(input.pointerCaptured.value)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        // Shift+Esc while pointer-captured keeps capture active, stays in Mouselook, and emits RELEASE_CONTROLS.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, shift = true))
        assertEquals(0, releaseCalls)
        assertTrue(input.pointerCaptured.value)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(listOf(WorldAction.RELEASE_CONTROLS), emittedActions)
        val _ = dispatchWindowKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE, shift = true)

        // Ctrl+Esc and Alt+Esc are not consumed as pointer capture release and do not reset camera.
        assertFalse(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, ctrl = true))
        assertFalse(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE, alt = true))
        // Any other modifier (such as Meta+Esc) is also rejected by the capture-release guard.
        assertFalse(
            tryConsumeEscapePointerCaptureRelease(
                action = KeyEvent.ACTION_DOWN,
                keyCode = KeyEvent.KEYCODE_ESCAPE,
                pointerCaptured = input.pointerCaptured.value,
                hasModifiers = true,
                releasePointerCapture = { releaseCalls++ },
            ),
        )
        assertEquals(0, releaseCalls)
        assertTrue(input.pointerCaptured.value)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(listOf(WorldAction.RELEASE_CONTROLS), emittedActions)

        // Bare Escape still releases pointer capture without emitting RESET_CAMERA.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
        assertEquals(1, releaseCalls)
        assertFalse(input.pointerCaptured.value)
        assertEquals(CameraMode.ORBIT, rig.mode)
        assertEquals(listOf(WorldAction.RELEASE_CONTROLS), emittedActions)

        collectJob.cancel()
    }

    @Test
    fun escapeDuringCapturedRlvaForcedMouselookReleasesCaptureWithoutResettingCameraAndKeepsMouselook() = runTest {
        val rig = CameraRig().apply {
            applyDistanceLimits(minMeters = 0f, maxMeters = 0f)
            fovDegrees = 48f
            rollDegrees = -8f
            pitch = 0.3f
            yaw = 1.4f
        }
        assertTrue(rig.isMouselookForced())
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()
        val emittedActions = ArrayList<WorldAction>()

        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            input.actions.collect { action ->
                emittedActions += action
                if (action == WorldAction.RESET_CAMERA) {
                    rig.resetToDefault(avatarYaw = 0f)
                }
            }
        }

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        var lastAction: PointerCaptureLossAction? = null
        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            lastAction = action
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        val baseCallback = Proxy.newProxyInstance(
            Window.Callback::class.java.classLoader,
            arrayOf(Window.Callback::class.java),
        ) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                java.lang.Integer.TYPE -> 0
                else -> null
            }
        } as Window.Callback

        val wrapped = wrapKeyInterceptingWindowCallback(
            baseCallback = baseCallback,
            onPointerCaptureChanged = { hasCapture -> input.setPointerCaptured(hasCapture) },
            onKeyEvent = { false },
        )

        var releaseCalls = 0
        fun dispatchWindowKey(action: Int, keyCode: Int): Boolean {
            if (
                tryConsumeEscapePointerCaptureRelease(
                    action = action,
                    keyCode = keyCode,
                    pointerCaptured = input.pointerCaptured.value,
                    releasePointerCapture = {
                        releaseCalls++
                        wrapped.onPointerCaptureChanged(false)
                    },
                )
            ) {
                return true
            }
            return input.dispatchKeyDirect(keyCode, down = action == KeyEvent.ACTION_DOWN)
        }

        tracker.onPolicyUpdated(shouldCaptureNow())
        wrapped.onPointerCaptureChanged(true)
        assertTrue(input.pointerCaptured.value)

        // Pressing Escape under RLVa forced mouselook frees the cursor without resetting camera.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
        assertEquals(1, releaseCalls)
        assertFalse(input.pointerCaptured.value)
        assertEquals(PointerCaptureLossAction.KEEP_MOUSELOOK_AWAIT_RECAPTURE, lastAction)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertTrue(emittedActions.isEmpty())
        assertEquals(48f, rig.fovDegrees, 1e-4f)
        assertEquals(-8f, rig.rollDegrees, 1e-4f)
        assertEquals(0.3f, rig.pitch, 1e-4f)
        assertEquals(1.4f, rig.yaw, 1e-4f)
        assertTrue(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )

        // Releasing Escape does not reset the camera.
        val _ = dispatchWindowKey(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ESCAPE)
        assertTrue(emittedActions.isEmpty())
        assertEquals(48f, rig.fovDegrees, 1e-4f)

        // A subsequent Escape while uncaptured resets camera state while remaining in forced mouselook.
        assertTrue(dispatchWindowKey(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ESCAPE))
        assertEquals(1, releaseCalls)
        assertEquals(listOf(WorldAction.RESET_CAMERA), emittedActions)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertEquals(60f, rig.fovDegrees, 1e-4f)
        assertEquals(0f, rig.rollDegrees, 1e-4f)
        assertEquals(0f, rig.pitch, 1e-4f)
        assertEquals(0f, rig.yaw, 1e-4f)

        collectJob.cancel()
    }

    @Test
    fun rlvaForcedMouselookKeepsModeShowsRecaptureHintAndRecapturesOnClick() {
        val rig = CameraRig().apply {
            applyDistanceLimits(minMeters = 0f, maxMeters = 0f)
        }
        assertTrue(rig.isMouselookForced())
        assertEquals(CameraMode.MOUSELOOK, rig.mode)

        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
        )

        var lastAction: PointerCaptureLossAction? = null
        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            lastAction = action
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)
        assertTrue(input.pointerCaptured.value)
        assertFalse(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )

        // Escape / OS capture loss under RLVa forced mouselook keeps MOUSELOOK and shows recapture cue.
        input.setPointerCaptured(false)
        assertEquals(PointerCaptureLossAction.KEEP_MOUSELOOK_AWAIT_RECAPTURE, lastAction)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertTrue(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )
        assertTrue(
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )

        // Clicking viewport requests recapture; once Android grants capture again, hint clears.
        input.setPointerCaptured(true)
        assertEquals(PointerCaptureLossAction.NONE, lastAction)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse(
            tracker.shouldShowRecaptureHint(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
                isMouselookForced = rig.isMouselookForced(),
            ),
        )
        assertFalse(
            tracker.shouldRecaptureOnViewportClick(
                shouldCapture = shouldCaptureNow(),
                pointerCaptured = input.pointerCaptured.value,
            ),
        )
    }

    @Test
    fun primaryMouseClickRecaptureConsumesEventWithoutPickOrDrag() {
        val rig = CameraRig().apply {
            applyDistanceLimits(minMeters = 0f, maxMeters = 0f)
            yaw = 0.4f
            pitch = 0.1f
        }
        val view = RecordingView()
        var recaptureNeeded = true
        var recaptureRequests = 0
        var fallbackTaps = 0
        var hudGrabs = 0
        var gizmoGrabs = 0
        var secondaryClicks = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { _, _, _ ->
                hudGrabs++
                false
            },
            onGizmoGrabDown = { _, _, _, _ ->
                gizmoGrabs++
                false
            },
            onFallbackTap = { _, _, _ -> fallbackTaps++ },
            onSecondaryClick = { _, _, _ -> secondaryClicks++ },
            shouldConsumePrimaryMouseClickForRecapture = { recaptureNeeded },
            onPrimaryMouseRecapture = {
                recaptureRequests++
                recaptureNeeded = false
            },
        )

        // First primary mouse click recaptures without firing pick, HUD grab, gizmo grab, or camera drag.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = 0,
            ),
        )
        assertTrue(controller.isPointerGestureActive)
        assertEquals(1, recaptureRequests)

        controller.dispatchMouseMove(450f, 320f)
        controller.dispatchMouseUp(view, pointerId = 0, x = 450f, y = 320f)

        assertFalse(controller.isPointerGestureActive)
        assertEquals("Recapture click must not invoke performClick()", 0, view.performClickCount)
        assertEquals("Recapture click must not invoke fallback tap", 0, fallbackTaps)
        assertEquals("Recapture click must not start HUD grab", 0, hudGrabs)
        assertEquals("Recapture click must not start gizmo grab", 0, gizmoGrabs)
        assertEquals("Recapture click must not trigger secondary click", 0, secondaryClicks)
        assertEquals("Recapture click must not drag camera yaw", 0.4f, rig.yaw, 1e-5f)
        assertEquals("Recapture click must not drag camera pitch", 0.1f, rig.pitch, 1e-5f)

        // Once recaptured (recaptureNeeded == false), plain primary mouse click is no longer consumed.
        assertFalse(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = 0,
            ),
        )
        assertEquals(1, recaptureRequests)

        // Touch-only press (buttonState == 0) is never consumed even when recaptureNeeded == true.
        recaptureNeeded = true
        assertFalse(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = 0,
                metaState = 0,
            ),
        )
        assertEquals(1, recaptureRequests)
    }

    @Test
    fun policyDrivenCaptureReleasePreservesMouselookAndRestoresCaptureWhenCleared() {
        val rig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()
        var dockedPanelOpen = false
        var isInPip = false
        var theaterCockpitActive = false

        fun shouldCaptureNow(): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen,
            textInputFocused = input.textInputFocused,
            isInPip = isInPip,
            dockedPanelOpen = dockedPanelOpen,
            theaterCockpitActive = theaterCockpitActive,
        )

        input.onPointerCaptureChangedListener = { hasCapture ->
            val action = tracker.onPointerCaptureChanged(
                hasCapture = hasCapture,
                shouldCapture = shouldCaptureNow(),
                isMouselookForced = rig.isMouselookForced(),
            )
            if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
                rig.selectMode(CameraMode.ORBIT)
            }
        }

        // Acquire capture in unforced mouselook.
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        // 1. Opening a Compose overlay releases capture without exiting MOUSELOOK.
        input.overlayOpen = true
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(false)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse(tracker.awaitingClickRecapture)

        // Closing the overlay re-enables policy capture.
        input.overlayOpen = false
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        // 2. Opening a docked panel preserves MOUSELOOK.
        dockedPanelOpen = true
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(false)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        dockedPanelOpen = false
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        // 3. Focusing chat/IME preserves MOUSELOOK.
        val focusLease = input.acquireTextInputFocus()
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(false)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        focusLease.release()
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        // 4. Losing window focus preserves MOUSELOOK and regaining focus restores shouldCapture.
        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = input,
            releasePointerCapture = { input.setPointerCaptured(false) },
        )
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse(shouldCaptureNow())
        handleWindowFocusChanged(hasFocus = true, worldInput = input)
        assertTrue(shouldCaptureNow())
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        // 5. Entering PiP or Theater cockpit preserves MOUSELOOK.
        isInPip = true
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(false)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        isInPip = false
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(true)

        theaterCockpitActive = true
        tracker.onPolicyUpdated(shouldCaptureNow())
        input.setPointerCaptured(false)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
    }

    @Test
    fun mousePointerUpReleaseOrderingWithConcurrentTouchCompletesSecondaryClickWithoutSpuriousTap() {
        val rig = CameraRig()
        val view = RecordingView()
        val secondaryClicks = mutableListOf<Pair<Float, Float>>()
        var fallbackTaps = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onFallbackTap = { _, _, _ -> fallbackTaps++ },
            onSecondaryClick = { _, x, y -> secondaryClicks += x to y },
        )

        // Mouse right-click down on pointer 0, then mouse lifts via ACTION_POINTER_UP while touch pointer 1 remains.
        controller.dispatchActionDown(
            v = view,
            pointerId = 0,
            x = 240f,
            y = 180f,
            eventTimeMs = 1_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_SECONDARY,
        )
        assertTrue(controller.isPointerGestureActive)
        assertTrue(controller.dispatchMousePointerUp(view, pointerId = 0, x = 242f, y = 181f))
        assertEquals(listOf(242f to 181f), secondaryClicks)
        assertFalse(controller.isPointerGestureActive)

        // Later ACTION_UP for unowned touch pointer 1 must not trigger a viewport tap.
        assertFalse(controller.dispatchMousePointerUp(view, pointerId = 1, x = 500f, y = 500f))
        assertFalse(controller.finishPointerUp(view, pointerId = 1, x = 500f, y = 500f, eventTimeMs = 1_040L))
        assertEquals(0, view.performClickCount)
        assertEquals(0, fallbackTaps)

        // Touch pointer 1 lifting via ACTION_POINTER_UP before mouse pointer 0 does not cancel secondary click.
        secondaryClicks.clear()
        controller.dispatchActionDown(
            v = view,
            pointerId = 0,
            x = 300f,
            y = 220f,
            eventTimeMs = 2_000L,
            toolType = MotionEvent.TOOL_TYPE_MOUSE,
            buttonState = MotionEvent.BUTTON_SECONDARY,
        )
        assertTrue(controller.dispatchMousePointerUp(view, pointerId = 1, x = 500f, y = 500f))
        assertTrue(controller.isPointerGestureActive)
        assertTrue(secondaryClicks.isEmpty())

        controller.dispatchMouseUp(view, pointerId = 0, x = 301f, y = 221f)
        assertEquals(listOf(301f to 221f), secondaryClicks)
        assertFalse(controller.isPointerGestureActive)
    }

    @Test
    fun desktopMouseGesturesRespectHudEditLoupeAndPassthroughModesIncludingMidDragActivation() {
        val rig = CameraRig().apply {
            selectMode(CameraMode.ORBIT)
            yaw = 0.2f
            pitch = 0.1f
            distance = 5.0f
            freeOffset = Vec3.ZERO
        }
        val view = RecordingView()
        var hudEdit = false
        var passthrough = false
        var hudLoupe = false
        var secondaryClicks = 0
        var altFocusCalls = 0

        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            isHudEditActive = { hudEdit },
            isCameraPassthroughActive = { passthrough },
            isHudLoupeModeEnabled = { hudLoupe },
            onSecondaryClick = { _, _, _ -> secondaryClicks++ },
            onAltPrimaryFocusDown = { _, _, _ ->
                altFocusCalls++
                true
            },
        )

        fun assertBlockedInCurrentMode() {
            assertFalse(
                controller.dispatchMouseDown(
                    v = view,
                    pointerId = 0,
                    x = 320f,
                    y = 240f,
                    buttonState = MotionEvent.BUTTON_SECONDARY,
                    metaState = 0,
                ),
            )
            assertFalse(
                controller.dispatchMouseDown(
                    v = view,
                    pointerId = 0,
                    x = 320f,
                    y = 240f,
                    buttonState = MotionEvent.BUTTON_TERTIARY,
                    metaState = 0,
                ),
            )
            assertFalse(
                controller.dispatchMouseDown(
                    v = view,
                    pointerId = 0,
                    x = 320f,
                    y = 240f,
                    buttonState = MotionEvent.BUTTON_PRIMARY,
                    metaState = KeyEvent.META_ALT_ON,
                ),
            )
            assertFalse(controller.isPointerGestureActive)
        }

        hudEdit = true
        assertBlockedInCurrentMode()
        hudEdit = false

        passthrough = true
        assertBlockedInCurrentMode()
        passthrough = false

        hudLoupe = true
        assertBlockedInCurrentMode()
        hudLoupe = false

        assertEquals(0, secondaryClicks)
        assertEquals(0, altFocusCalls)
        assertEquals(CameraMode.ORBIT, rig.mode)

        // Starting Alt+Primary orbit in normal mode succeeds, then mid-drag mode activation aborts it cleanly.
        assertTrue(
            controller.dispatchMouseDown(
                v = view,
                pointerId = 0,
                x = 400f,
                y = 300f,
                buttonState = MotionEvent.BUTTON_PRIMARY,
                metaState = KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON,
            ),
        )
        assertEquals(1, altFocusCalls)
        assertTrue(controller.isPointerGestureActive)

        hudEdit = true
        val yawBeforeBlockedMove = rig.yaw
        val pitchBeforeBlockedMove = rig.pitch
        controller.dispatchMouseMove(480f, 240f, KeyEvent.META_ALT_ON or KeyEvent.META_CTRL_ON)
        assertFalse(controller.isPointerGestureActive)
        assertEquals(yawBeforeBlockedMove, rig.yaw, 1e-5f)
        assertEquals(pitchBeforeBlockedMove, rig.pitch, 1e-5f)
    }

    @Test
    fun viewportTouchDownRecapturesOnFirstClickDespiteStaleNonModalFloaterFocusAndRespectsModalOverlay() {
        val rig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val input = WorldInputController(InputConfig.DEFAULT).apply { worldActive = true }
        val tracker = PointerCaptureStateTracker()
        // Simulate stale desktopFloaterFocused == true before Compose recomposes after requestViewportFocus.
        val staleDesktopFloaterFocused = true
        var desktopModalOverlayOpen = false
        var focusRequests = 0
        val syncCalls = mutableListOf<Boolean>()

        fun evaluatePolicy(desktopFloaterFocusedOverride: Boolean = staleDesktopFloaterFocused): Boolean = PointerCapturePolicy.shouldCapture(
            isMouselook = rig.mode == CameraMode.MOUSELOOK,
            worldActive = input.worldActive,
            windowHasFocus = input.windowHasFocus.value,
            overlayOpen = input.overlayOpen || desktopModalOverlayOpen,
            textInputFocused = input.textInputFocused,
            desktopFloaterFocused = desktopFloaterFocusedOverride,
        )

        // First click on the viewport with a non-modal floater focused must recapture immediately.
        handleViewportTouchDownRecapture(
            desktopModalOverlayOpen = desktopModalOverlayOpen,
            pointerCaptured = input.pointerCaptured.value,
            pointerCaptureTracker = tracker,
            requestViewportFocus = { focusRequests++ },
            evaluatePointerCapturePolicy = { override -> evaluatePolicy(desktopFloaterFocusedOverride = override) },
            syncPointerCapture = { capture -> syncCalls += capture },
        )
        assertEquals(1, focusRequests)
        assertEquals("First viewport click must recapture even when floater focus state is stale", listOf(true), syncCalls)
        assertTrue(tracker.policyShouldCapture)

        // Once pointer capture is already active, clicking again must not re-sync pointer capture.
        input.setPointerCaptured(true)
        handleViewportTouchDownRecapture(
            desktopModalOverlayOpen = desktopModalOverlayOpen,
            pointerCaptured = input.pointerCaptured.value,
            pointerCaptureTracker = tracker,
            requestViewportFocus = { focusRequests++ },
            evaluatePointerCapturePolicy = { override -> evaluatePolicy(desktopFloaterFocusedOverride = override) },
            syncPointerCapture = { capture -> syncCalls += capture },
        )
        assertEquals(2, focusRequests)
        assertEquals("Already-captured pointer must not re-trigger syncPointerCapture", listOf(true), syncCalls)

        // When a desktop modal overlay is open, viewport touch-down must not recapture.
        input.setPointerCaptured(false)
        desktopModalOverlayOpen = true
        tracker.onPolicyUpdated(false)
        handleViewportTouchDownRecapture(
            desktopModalOverlayOpen = desktopModalOverlayOpen,
            pointerCaptured = input.pointerCaptured.value,
            pointerCaptureTracker = tracker,
            requestViewportFocus = { focusRequests++ },
            evaluatePointerCapturePolicy = { override -> evaluatePolicy(desktopFloaterFocusedOverride = override) },
            syncPointerCapture = { capture -> syncCalls += capture },
        )
        assertEquals(3, focusRequests)
        assertEquals("Modal overlay must keep viewport touch-down from recapturing pointer", listOf(true), syncCalls)
        assertFalse(tracker.policyShouldCapture)
    }
}
