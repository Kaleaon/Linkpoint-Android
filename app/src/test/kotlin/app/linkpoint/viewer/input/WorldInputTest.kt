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
    fun virtualAccessibilityNodeIdsAreDistinctForHudPrimsAndSceneObjects() {
        val hudId1 = app.linkpoint.viewer.world.WorldSurfaceView.hudVirtualId(101L)
        val hudId2 = app.linkpoint.viewer.world.WorldSurfaceView.hudVirtualId(102L)
        val sceneId1 = app.linkpoint.viewer.world.WorldSurfaceView.sceneVirtualId(101L)

        assertTrue(hudId1 > 0)
        assertTrue(sceneId1 > 0)
        assertFalse(hudId1 == hudId2)
        assertFalse("HUD and 3D scene virtual IDs for the same numeric localId must not collide", hudId1 == sceneId1)
    }

    @Test
    fun primaryFireAndReleaseControlsDefaultsAndDispatchWork() {
        val cfg = InputConfig.DEFAULT
        assertTrue("PRIMARY_FIRE must be holdable", WorldAction.PRIMARY_FIRE.isHold)
        assertFalse("RELEASE_CONTROLS must be discrete", WorldAction.RELEASE_CONTROLS.isHold)
        assertTrue(cfg.keyBindings[WorldAction.PRIMARY_FIRE]?.contains(KeyChord(KeyEvent.KEYCODE_SPACE)) == true)
        assertTrue(cfg.keyBindings[WorldAction.RELEASE_CONTROLS]?.contains(KeyChord(KeyEvent.KEYCODE_ESCAPE, shift = true)) == true)

        val controller = WorldInputController(cfg)
        controller.worldActive = true
        controller.viewportFocused = true

        val firedActions = ArrayList<WorldAction>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            controller.actions.collect { firedActions += it }
        }
        try {
            // Holding Space sets primaryFire axis true; releasing clears it.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SPACE, down = true))
            assertTrue(controller.axes.value.primaryFire)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SPACE, down = false))
            assertFalse(controller.axes.value.primaryFire)

            // Shift+Esc emits discrete RELEASE_CONTROLS action.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, shift = true))
            assertEquals(listOf(WorldAction.RELEASE_CONTROLS), firedActions)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun v2InputConfigPayloadParsesBackwardCompatiblyWithNewScriptControlActions() {
        val legacyV2Payload = """
            v=2
            deadzone=0.18
            sensitivity=1.25
            turnSpeed=2.3
            invertY=false
            invertX=false
            kb=true
            pad=true
            leftStickMode=SL_STRAFE
            k.MOVE_FORWARD=51:0:0:0
            g.JUMP_FLY_UP=96
        """.trimIndent()

        val parsed = InputConfig.parse(legacyV2Payload)
        assertEquals(0.18f, parsed.stickDeadzone, 1e-4f)
        assertEquals(1.25f, parsed.lookSensitivity, 1e-4f)
        assertTrue(parsed.keyBindings[WorldAction.PRIMARY_FIRE]?.contains(KeyChord(KeyEvent.KEYCODE_SPACE)) == true)
        assertTrue(parsed.keyBindings[WorldAction.RELEASE_CONTROLS]?.contains(KeyChord(KeyEvent.KEYCODE_ESCAPE, shift = true)) == true)

        // Round-trip serialization preserves customized PRIMARY_FIRE and RELEASE_CONTROLS bindings.
        val customized = parsed
            .withKeyBinding(WorldAction.PRIMARY_FIRE, KeyChord(KeyEvent.KEYCODE_J))
            .withKeyBinding(WorldAction.RELEASE_CONTROLS, KeyChord(KeyEvent.KEYCODE_K, ctrl = true))
            .withGamepadBinding(WorldAction.PRIMARY_FIRE, KeyEvent.KEYCODE_BUTTON_R2)
        val reparsed = InputConfig.parse(customized.serialize())
        assertTrue(reparsed.keyBindings[WorldAction.PRIMARY_FIRE]?.contains(KeyChord(KeyEvent.KEYCODE_J)) == true)
        assertTrue(reparsed.keyBindings[WorldAction.RELEASE_CONTROLS]?.contains(KeyChord(KeyEvent.KEYCODE_K, ctrl = true)) == true)
        assertEquals(KeyEvent.KEYCODE_BUTTON_R2, reparsed.gamepadBindings[WorldAction.PRIMARY_FIRE])
    }
}
