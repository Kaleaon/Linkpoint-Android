package app.linkpoint.viewer.input

import android.view.KeyEvent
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
}
