package app.linkpoint.viewer.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class FlycamInputBindingTest {

    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(15)

    @Test
    fun defaultKeyboardBindingsMapAltFToToggleFlycam() {
        val bindings = InputConfig().keyBindings
        val chords = bindings[WorldAction.TOGGLE_FLYCAM]
        assertEquals(listOf(KeyChord(KeyEvent.KEYCODE_F, alt = true)), chords)
    }

    @Test
    fun slCameraOrbitGamepadPresetBindsL3ToToggleFlycam() {
        val bindings = GamepadPreset.SL_CAMERA_ORBIT.bindings
        assertEquals(KeyEvent.KEYCODE_BUTTON_THUMBL, bindings[WorldAction.TOGGLE_FLYCAM])
        assertFalse(WorldAction.TOGGLE_FLYCAM.isHold)
        assertEquals(ActionCategory.CAMERA, WorldAction.TOGGLE_FLYCAM.category)
    }
}
