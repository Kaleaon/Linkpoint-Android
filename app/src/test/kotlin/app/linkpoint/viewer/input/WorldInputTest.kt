package app.linkpoint.viewer.input

import android.view.KeyEvent
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldInputTest {

    @Test
    fun standardSlKeyboardDefaultsArePresent() {
        val cfg = InputConfig.DEFAULT
        assertTrue(cfg.keyBindings[WorldAction.MOVE_FORWARD]?.contains(KeyChord(KeyEvent.KEYCODE_W)) == true)
        assertTrue(cfg.keyBindings[WorldAction.MOVE_BACKWARD]?.contains(KeyChord(KeyEvent.KEYCODE_S)) == true)
        assertTrue(cfg.keyBindings[WorldAction.TURN_LEFT]?.contains(KeyChord(KeyEvent.KEYCODE_A)) == true)
        assertTrue(cfg.keyBindings[WorldAction.STRAFE_LEFT]?.contains(KeyChord(KeyEvent.KEYCODE_A, shift = true)) == true)
        assertTrue(cfg.keyBindings[WorldAction.TOGGLE_FLY]?.contains(KeyChord(KeyEvent.KEYCODE_F)) == true)
        assertTrue(cfg.keyBindings[WorldAction.TOGGLE_MOUSELOOK]?.contains(KeyChord(KeyEvent.KEYCODE_M)) == true)
        assertTrue(cfg.keyBindings[WorldAction.RESET_CAMERA]?.contains(KeyChord(KeyEvent.KEYCODE_ESCAPE)) == true)
    }

    @Test
    fun shiftAMatchesStrafeWhilePlainAMatchesTurn() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
        assertTrue("Shift+A should strafe left", controller.axes.value.moveStrafe > 0.5f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = true)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = false))
        assertTrue("Plain A should turn left", controller.axes.value.turnYaw > 0.5f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
    }

    @Test
    fun textInputFocusSuppresses3dBindings() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.textInputFocused = true

        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        controller.textInputFocused = false
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
    }

    @Test
    fun conflictDetectionAndSerializeParseRoundTrip() {
        val base = InputConfig.DEFAULT
        val conflict = base.findKeyConflict(WorldAction.TOGGLE_FLY, KeyChord(KeyEvent.KEYCODE_W))
        assertEquals(WorldAction.MOVE_FORWARD, conflict)

        val rebound = base.withKeyBinding(
            action = WorldAction.TOGGLE_FLY,
            chord = KeyChord(KeyEvent.KEYCODE_G, ctrl = true),
            slot = 0,
        ).copy(
            stickDeadzone = 0.22f,
            lookSensitivity = 1.45f,
            invertLookY = true,
        )
        assertNull(rebound.findKeyConflict(WorldAction.TOGGLE_FLY, KeyChord(KeyEvent.KEYCODE_G, ctrl = true)))

        val raw = rebound.serialize()
        val parsed = InputConfig.parse(raw)
        assertEquals(0.22f, parsed.stickDeadzone, 1e-4f)
        assertEquals(1.45f, parsed.lookSensitivity, 1e-4f)
        assertTrue(parsed.invertLookY)
        assertNotNull(parsed.keyBindings[WorldAction.TOGGLE_FLY]?.find { it == KeyChord(KeyEvent.KEYCODE_G, ctrl = true) })
    }

    @Test
    fun analogStickDeadzoneAndQuadraticShaping() {
        assertEquals(0f, InputConfig.shapeAxis(0.10f, deadzone = 0.15f), 1e-4f)
        assertEquals(0f, InputConfig.shapeAxis(-0.14f, deadzone = 0.15f), 1e-4f)
        val mid = InputConfig.shapeAxis(0.575f, deadzone = 0.15f)
        assertEquals(0.25f, mid, 0.02f)
        assertEquals(-1.0f, InputConfig.shapeAxis(-1.0f, deadzone = 0.15f), 1e-4f)
    }

    @Test
    fun composeUiFocusAndOverlayOpenPassThroughNavigationKeys() {
        val cfgWithTab = InputConfig.DEFAULT.withKeyBinding(
            action = WorldAction.OPEN_QUICK_MENU,
            chord = KeyChord(KeyEvent.KEYCODE_TAB),
            slot = 0,
        )
        val controller = WorldInputController(cfgWithTab)
        controller.worldActive = true
        controller.viewportFocused = false // Compose HUD chip / button holds focus

        val passthroughKeys = listOf(
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
        )
        for (code in passthroughKeys) {
            assertFalse("Key $code must pass through when Compose UI holds focus", controller.dispatchKeyDirect(code, down = true))
        }
        assertFalse("Shift+Tab must pass through when Compose UI holds focus", controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))

        // Restore viewport focus, then open an overlay drawer/sheet/modal: keys must still pass through.
        controller.viewportFocused = true
        controller.overlayOpen = true
        for (code in passthroughKeys) {
            assertFalse("Key $code must pass through when an overlay is open", controller.dispatchKeyDirect(code, down = true))
        }
        assertFalse("Shift+Tab must pass through when an overlay is open", controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))

        // Closing the overlay while viewport holds focus re-enables 3D bindings, while Shift+Tab still traverses.
        controller.overlayOpen = false
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))
    }

    @Test
    fun losingViewportFocusOrOpeningOverlayClearsHeldMovementAxes() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveUp > 0.5f)

        // Losing 3D viewport focus immediately clears held movement axes.
        controller.viewportFocused = false
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        // Re-focus viewport, hold movement, then open an overlay: axes must also clear immediately.
        controller.viewportFocused = true
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true))
        assertTrue(controller.axes.value.turnYaw < -0.5f)

        controller.overlayOpen = true
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
    }

    @Test
    fun keyRebindCaptureExemptsEscapeBackAndTabWithoutOverwritingBinding() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        var captured: CapturedInput? = null
        var canceledCount = 0

        controller.captureListener = { captured = it }
        controller.captureCancelListener = { canceledCount++ }

        // Tab and Shift+Tab must return false and NOT capture so focus can move between "Clear Binding" and "Cancel".
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = false))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))
        assertNull(captured)
        assertEquals(0, canceledCount)

        // When a dialog button holds focus, Enter/Space activate that button instead of capturing.
        controller.captureDialogButtonFocused = true
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ENTER, down = true))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SPACE, down = true))
        assertNull(captured)
        controller.captureDialogButtonFocused = false

        // Escape cancels key-capture immediately without overwriting the binding.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true))
        assertNull(captured)
        assertEquals(1, canceledCount)

        // Back also cancels key-capture without overwriting the binding.
        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BACK, down = true))
        assertNull(captured)
        assertEquals(2, canceledCount)

        // Normal key chord captures cleanly when rebind dialog is listening.
        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_G, down = true, ctrl = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_G, ctrl = true)), captured)
    }

    @Test
    fun rapidNavKeyTapsEmitMovementPulsesAndReturnAxesToZero() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val pulses = ArrayList<WorldAction>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            controller.movementPulses.collect { pulses += it }
        }
        try {
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, shift = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, shift = true))

            assertEquals(
                listOf(WorldAction.MOVE_FORWARD, WorldAction.TURN_LEFT, WorldAction.STRAFE_RIGHT),
                pulses,
            )
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun releasingModifierBeforeNavKeyDoesNotLeaveMovementStuck() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Hold Shift+DPAD_LEFT (STRAFE_LEFT), release Shift first, then release DPAD_LEFT (matches TURN_LEFT)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, shift = true))
        assertTrue(controller.axes.value.moveStrafe > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, shift = false))
        assertEquals("STRAFE_LEFT must not remain stuck when Shift is released before DPAD_LEFT", 0f, controller.axes.value.moveStrafe, 1e-4f)

        // Hold W (MOVE_FORWARD), press Ctrl before releasing W (Ctrl+W is unbound)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, ctrl = true))
        assertEquals("MOVE_FORWARD must release even if an extra modifier is held on ACTION_UP", 0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun motionGatingSuppressesAnalogInputWhileTextInputFocusedAndIgnoresNeutralPackets() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true

        // Neutral idle packets must return false and not mark hardware active or update lastHardwareMs.
        assertFalse(controller.dispatchMotionDirect())
        assertEquals(0L, controller.lastHardwareEventMs)
        assertFalse(controller.axes.value.hardwareActive)

        // Small drift inside deadzone must also be treated as neutral.
        assertFalse(controller.dispatchMotionDirect(rawLeftX = 0.08f, rawRightTrigger = 0.10f))
        assertEquals(0L, controller.lastHardwareEventMs)
        assertFalse(controller.axes.value.hardwareActive)

        // While typing in chat, analog sticks, triggers, and HAT axes must return false and leave axes unchanged.
        controller.textInputFocused = true
        assertFalse(
            controller.dispatchMotionDirect(
                rawLeftX = 0.9f,
                rawLeftY = -0.9f,
                rawRightX = 0.8f,
                rawRightTrigger = 1.0f,
                hatX = -1.0f,
            ),
        )
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0L, controller.lastHardwareEventMs)

        // Dismissing text input re-enables analog motion; transitioning back to neutral returns true once,
        // and subsequent neutral idle packets return false without refreshing lastHardwareMs.
        controller.textInputFocused = false
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertTrue(controller.axes.value.moveForward > 0.9f)
        assertTrue(controller.axes.value.hardwareActive)

        assertTrue("Transition back to neutral must be consumed to zero axes", controller.dispatchMotionDirect())
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        val afterNeutralMs = controller.lastHardwareEventMs
        assertTrue(afterNeutralMs > 0L)

        assertFalse("Subsequent neutral idle packet must not be consumed", controller.dispatchMotionDirect())
        assertEquals(afterNeutralMs, controller.lastHardwareEventMs)
    }

    @Test
    fun updateConfigDeviceRemovalAndWindowFocusLossZeroAllAnalogAndHeldState() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. updateConfig resets sticks, triggers, HAT virtual flags, and heldActions.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchMotionDirect(rawLeftX = 1.0f, rawRightY = -1.0f, rawRightTrigger = 1.0f, hatX = -1.0f))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveStrafe < -0.5f)
        assertTrue(controller.axes.value.zoomDelta > 0.5f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)

        controller.updateConfig(InputConfig.DEFAULT.copy(lookSensitivity = 1.2f))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // 2. MainActivity onInputDeviceRemoved clears all held and analog state.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f, rawLeftTrigger = 1.0f, hatY = -1.0f))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.zoomDelta < -0.5f)
        app.linkpoint.viewer.handleInputDeviceRemoved(controller)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        // 3. MainActivity onWindowFocusChanged(false) clears all held and analog state.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
        assertTrue(controller.dispatchMotionDirect(rawRightX = 1.0f, rawRightTrigger = 1.0f, hatX = 1.0f))
        assertTrue(controller.axes.value.moveUp > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)
        assertTrue(controller.axes.value.zoomDelta > 0.5f)
        assertTrue(controller.axes.value.turnYaw < -0.5f)
        app.linkpoint.viewer.handleWindowFocusChanged(hasFocus = false, worldInput = controller)
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
    }

    @Test
    fun unboundTriggersIncludingClearPadProduceZeroZoomDelta() {
        val clearedPadConfig = InputConfig.DEFAULT.copy(
            gamepadBindings = WorldAction.entries.associateWith { 0 },
        )
        val controller = WorldInputController(clearedPadConfig)
        controller.worldActive = true

        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 1.0f, rawRightTrigger = 0.0f))
        assertEquals("Unbound L2 must not zoom out", 0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 1.0f))
        assertEquals("Unbound R2 must not zoom in", 0f, controller.axes.value.zoomDelta, 1e-4f)

        // Rebinding only L2 to ZOOM_OUT still leaves R2 unbound.
        controller.updateConfig(clearedPadConfig.withGamepadBinding(WorldAction.ZOOM_OUT, KeyEvent.KEYCODE_BUTTON_L2))
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 1.0f))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 1.0f, rawRightTrigger = 0.0f))
        assertTrue("Bound L2 should zoom out", controller.axes.value.zoomDelta < -0.5f)
    }

    @Test
    fun interleavedDigitalAndAnalogTriggerOrHatEventsEmitOnceWithoutPhantomRepeats() {
        // Bind R2 to discrete TOGGLE_FLY and L2 to discrete SIT_OR_STAND to count exact emissions.
        val cfg = InputConfig.DEFAULT
            .withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, WorldAction.TOGGLE_FLY)
            .withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_L2, WorldAction.SIT_OR_STAND)
        val controller = WorldInputController(cfg)
        controller.worldActive = true

        val emittedActions = ArrayList<WorldAction>()
        val emittedPulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job1 = scope.launch { controller.actions.collect { emittedActions += it } }
        val job2 = scope.launch { controller.movementPulses.collect { emittedPulses += it } }
        try {
            // Case 1: Analog R2 arrives before digital R2 press, then digital R2 lifts while analog still lingers above 0.55.
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.75f))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.65f)) // Lingering analog value after digital up
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
            assertEquals(listOf(WorldAction.TOGGLE_FLY), emittedActions)

            // Case 2: Digital L2 press arrives before analog L2, then digital lifts while analog lingers.
            emittedActions.clear()
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true))
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.90f))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true))
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.70f))
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f))
            assertEquals(listOf(WorldAction.SIT_OR_STAND), emittedActions)

            // Case 3: Interleaved HAT axis and digital DPAD_LEFT emits one pulse and releases cleanly.
            assertTrue(controller.dispatchMotionDirect(hatX = -1.0f))
            assertTrue(controller.axes.value.turnYaw > 0.5f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true))
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            // Lingering HAT packet after digital release must not phantom-press TURN_LEFT again.
            controller.dispatchMotionDirect(hatX = -1.0f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            controller.dispatchMotionDirect(hatX = 0.0f)
            assertEquals(listOf(WorldAction.TURN_LEFT), emittedPulses)
        } finally {
            job1.cancel()
            job2.cancel()
        }
    }

    @Test
    fun releasingShiftFirstClearsStrafeLeftImmediatelyAndPreventsSimultaneousTurn() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Hold Shift+A -> STRAFE_LEFT active.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
        assertTrue(controller.axes.value.moveStrafe > 0.5f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Release Shift before A -> STRAFE_LEFT must clear immediately.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Subsequent plain A must activate only TURN_LEFT, never simultaneous STRAFE_LEFT + TURN_LEFT.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = false))
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Also verify Ctrl and Alt modifier chords release immediately when the modifier lifts first.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
        assertTrue(controller.axes.value.zoomDelta > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_CTRL_LEFT, down = false, ctrl = false))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, alt = true))
        assertTrue(controller.axes.value.lookPitch > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ALT_LEFT, down = false, alt = false))
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)
    }

    @Test
    fun virtualAccessibilityNodeIdsAreDistinctForHudPrimsAndSceneObjects() {
        val hudId1 = app.linkpoint.viewer.world.WorldSurfaceView.hudVirtualId(101L)
        val hudId2 = app.linkpoint.viewer.world.WorldSurfaceView.hudVirtualId(102L)
        val sceneId1 = app.linkpoint.viewer.world.WorldSurfaceView.sceneVirtualId(101L)

        assertTrue(hudId1 > 0)
        assertTrue(sceneId1 > 0)
        assertFalse(hudId1 == hudId2)
        assertFalse("HUD and 3D scene virtual IDs for the same numeric localId must not collide", hudId1 == sceneId1)
    }
}
