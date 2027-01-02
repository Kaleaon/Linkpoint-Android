package app.linkpoint.viewer.input

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.viewer.ui.resolveActiveZoomRate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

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
        val focusLease = controller.acquireTextInputFocus()

        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        focusLease.release()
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
    fun radialStickShapingHonorsDeadzoneBoundariesAndCurves() {
        val dz = 0.15f
        // Inside circular deadzone (including diagonal vector whose magnitude is ~0.1414 <= 0.15)
        assertEquals(0f to 0f, InputConfig.shapeStick(0f, 0f, dz, quadratic = false))
        assertEquals(0f to 0f, InputConfig.shapeStick(0.14f, 0f, dz, quadratic = false))
        assertEquals(0f to 0f, InputConfig.shapeStick(0.15f, 0f, dz, quadratic = false))
        assertEquals(0f to 0f, InputConfig.shapeStick(0.10f, -0.10f, dz, quadratic = false))

        // Just outside deadzone on cardinal axis engages immediately above 0.01f with linear rescaling
        val (justOutX, justOutY) = InputConfig.shapeStick(0.16f, 0f, dz, quadratic = false)
        assertTrue("Linear radial response just past deadzone should exceed 0.01f, was $justOutX", justOutX > 0.01f)
        assertEquals(0f, justOutY, 1e-6f)

        // Midpoint [0.15, 1.0] -> 0.575 yields 0.5 linear and 0.25 quadratic
        val (linMidX, linMidY) = InputConfig.shapeStick(0.575f, 0f, dz, quadratic = false)
        assertEquals(0.5f, linMidX, 1e-4f)
        assertEquals(0f, linMidY, 1e-6f)

        val (quadMidX, quadMidY) = InputConfig.shapeStick(0.575f, 0f, dz, quadratic = true)
        assertEquals(0.25f, quadMidX, 1e-4f)
        assertEquals(0f, quadMidY, 1e-6f)

        // Full cardinal deflection reaches unit magnitude in both modes
        val (fullLinX, fullLinY) = InputConfig.shapeStick(0f, -1f, dz, quadratic = false)
        assertEquals(0f, fullLinX, 1e-6f)
        assertEquals(-1f, fullLinY, 1e-4f)

        val (fullQuadX, fullQuadY) = InputConfig.shapeStick(-1f, 0f, dz, quadratic = true)
        assertEquals(-1f, fullQuadX, 1e-4f)
        assertEquals(0f, fullQuadY, 1e-6f)
    }

    @Test
    fun radialStickShapingPreservesDiagonalsAndClampsSquareGate() {
        val dz = 0.15f
        // Diagonal (0.12, 0.12) has magnitude ~0.1697 > 0.15 even though each axis is < 0.15:
        // axial deadzone would zero it out, whereas radial deadzone preserves the 45-degree vector.
        val (diagX, diagY) = InputConfig.shapeStick(0.12f, 0.12f, dz, quadratic = false)
        assertTrue("Diagonal past circular deadzone must not snap to zero", diagX > 0f && diagY > 0f)
        assertEquals("45-degree diagonal direction must be preserved", diagX, diagY, 1e-5f)
        val expectedMag = (hypot(0.12f, 0.12f) - dz) / (1f - dz)
        assertEquals(expectedMag, hypot(diagX, diagY), 1e-4f)

        // Square-gate full diagonal (1f, 1f) must clamp to unit magnitude while preserving direction.
        val (sqX, sqY) = InputConfig.shapeStick(1f, -1f, dz, quadratic = false)
        assertEquals(1f, hypot(sqX, sqY), 1e-4f)
        assertEquals(sqX, -sqY, 1e-5f)

        val (sqQuadX, sqQuadY) = InputConfig.shapeStick(1f, 1f, dz, quadratic = true)
        assertEquals(1f, hypot(sqQuadX, sqQuadY), 1e-4f)
        assertEquals(sqQuadX, sqQuadY, 1e-5f)
    }

    @Test
    fun rightStickResolverSelectsBipolarPairOverUnipolarTriggers() {
        val bipolar = StickAxisRange(min = -1f, max = 1f, flat = 0.05f)
        val unipolarTrigger = StickAxisRange(min = 0f, max = 1f, flat = 0f)

        // Standard gamepad: Z/RZ are bipolar -> select Z/RZ.
        val standard = resolveRightStickAxes { axis ->
            when (axis) {
                MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> bipolar
                MotionEvent.AXIS_RX, MotionEvent.AXIS_RY -> unipolarTrigger
                else -> null
            }
        }
        assertNotNull(standard)
        assertEquals(MotionEvent.AXIS_Z, standard!!.xAxis)
        assertEquals(MotionEvent.AXIS_RZ, standard.yAxis)

        // Controller with unipolar triggers on Z/RZ and bipolar right stick on RX/RY -> select RX/RY.
        val altStick = resolveRightStickAxes { axis ->
            when (axis) {
                MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> unipolarTrigger
                MotionEvent.AXIS_RX, MotionEvent.AXIS_RY -> bipolar
                else -> null
            }
        }
        assertNotNull(altStick)
        assertEquals(MotionEvent.AXIS_RX, altStick!!.xAxis)
        assertEquals(MotionEvent.AXIS_RY, altStick.yAxis)

        // Device with only unipolar triggers and no bipolar right-stick pair -> return null (emit 0f).
        val triggersOnly = resolveRightStickAxes { axis ->
            when (axis) {
                MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> unipolarTrigger
                else -> null
            }
        }
        assertNull("Unipolar triggers must not be selected as right-stick look axes", triggersOnly)

        // Null device (synthetic/virtual MotionEvent) -> fall back directly to AXIS_Z/AXIS_RZ.
        val synthetic = resolveRightStickAxes(null)
        assertNotNull(synthetic)
        assertEquals(MotionEvent.AXIS_Z, synthetic!!.xAxis)
        assertEquals(MotionEvent.AXIS_RZ, synthetic.yAxis)
        assertNull(synthetic.xRange)
        assertNull(synthetic.yRange)
    }

    @Test
    fun effectiveStickDeadzoneHonorsHardwareFlatZones() {
        val lowFlat = StickAxisRange(min = -1f, max = 1f, flat = 0.04f)
        val highFlatX = StickAxisRange(min = -1f, max = 1f, flat = 0.22f)
        val highFlatY = StickAxisRange(min = -1f, max = 1f, flat = 0.28f)

        assertEquals(0.15f, effectiveStickDeadzone(0.15f, lowFlat, lowFlat), 1e-6f)
        assertEquals(0.22f, effectiveStickDeadzone(0.15f, highFlatX, lowFlat), 1e-6f)
        assertEquals(0.28f, effectiveStickDeadzone(0.15f, highFlatX, highFlatY), 1e-6f)
        assertEquals(0.15f, effectiveStickDeadzone(0.15f, null, null), 1e-6f)

        // Hardware drift inside the flat zone is suppressed even when configured deadzone is lower.
        val effectiveDz = effectiveStickDeadzone(0.08f, highFlatX, lowFlat)
        assertEquals(0f to 0f, InputConfig.shapeStick(0.18f, 0.05f, effectiveDz, quadratic = false))
    }

    @Test
    fun dispatchGenericMotionEventDirectFallsBackToJoystickAndSingleArgMotionRanges() {
        val controller = WorldInputController(InputConfig.DEFAULT.copy(stickDeadzone = 0.08f))
        controller.worldActive = true
        controller.viewportFocused = true

        val bipolarStick = StickAxisRange(min = -1f, max = 1f, flat = 0.05f)
        val highFlatStick = StickAxisRange(min = -1f, max = 1f, flat = 0.28f)
        val unipolarTrigger = StickAxisRange(min = 0f, max = 1f, flat = 0f)

        // 1. SOURCE_GAMEPAD event whose ranges are registered under SOURCE_JOYSTICK (exact source misses).
        val joystickOnlyLookup: (Int, Int?) -> StickAxisRange? = { axis, src ->
            if (src == InputDevice.SOURCE_JOYSTICK) {
                when (axis) {
                    MotionEvent.AXIS_X, MotionEvent.AXIS_Y -> highFlatStick
                    MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> bipolarStick
                    else -> null
                }
            } else {
                null
            }
        }
        assertTrue(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 7,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_X -> 0.20f

                        // inside hardware flat = 0.28f
                        MotionEvent.AXIS_Z -> 0.90f

                        MotionEvent.AXIS_RZ -> -0.80f

                        else -> 0f
                    }
                },
                motionRangeLookup = joystickOnlyLookup,
            ),
        )
        assertEquals("Left-stick drift inside hardware flat zone must stay zero", 0f, controller.axes.value.turnYaw, 1e-4f)
        assertTrue("Right-stick AXIS_Z must drive lookYaw via SOURCE_JOYSTICK fallback", controller.axes.value.lookYaw > 0.5f)
        assertTrue("Right-stick AXIS_RZ must drive lookPitch via SOURCE_JOYSTICK fallback", controller.axes.value.lookPitch > 0.3f)

        // 2. Combined SOURCE_JOYSTICK | SOURCE_GAMEPAD event whose ranges are only returned by single-arg getMotionRange(axis).
        val singleArgAltStickLookup: (Int, Int?) -> StickAxisRange? = { axis, src ->
            if (src == null) {
                when (axis) {
                    MotionEvent.AXIS_X, MotionEvent.AXIS_Y -> bipolarStick
                    MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ -> unipolarTrigger
                    MotionEvent.AXIS_RX, MotionEvent.AXIS_RY -> bipolarStick
                    else -> null
                }
            } else {
                null
            }
        }
        assertTrue(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 8,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_Z -> 1.0f

                        // unipolar trigger, must be ignored
                        MotionEvent.AXIS_RX -> -0.90f

                        MotionEvent.AXIS_RY -> 0.85f

                        else -> 0f
                    }
                },
                motionRangeLookup = singleArgAltStickLookup,
            ),
        )
        controller.clearHeld()
        assertTrue(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 8,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_Z -> 1.0f
                        MotionEvent.AXIS_RX -> -0.90f
                        MotionEvent.AXIS_RY -> 0.85f
                        else -> 0f
                    }
                },
                motionRangeLookup = singleArgAltStickLookup,
            ),
        )
        assertTrue("Single-arg fallback must select bipolar AXIS_RX", controller.axes.value.lookYaw < -0.5f)
        assertTrue("Single-arg fallback must select bipolar AXIS_RY", controller.axes.value.lookPitch < -0.4f)

        // 3. Unipolar triggers only (no bipolar right-stick pair) must still resolve to zero look axes.
        controller.clearHeld()
        val unipolarOnlyLookup: (Int, Int?) -> StickAxisRange? = { axis, src ->
            if (src == InputDevice.SOURCE_JOYSTICK && (axis == MotionEvent.AXIS_Z || axis == MotionEvent.AXIS_RZ)) {
                unipolarTrigger
            } else {
                null
            }
        }
        assertFalse(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_GAMEPAD,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 9,
                axisValue = { axis -> if (axis == MotionEvent.AXIS_Z || axis == MotionEvent.AXIS_RZ) 1.0f else 0f },
                motionRangeLookup = unipolarOnlyLookup,
            ),
        )
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)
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

        // Bare Escape cancels key-capture immediately without overwriting the binding.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true))
        assertNull(captured)
        assertEquals(1, canceledCount)

        // Back also cancels key-capture without overwriting the binding.
        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BACK, down = true))
        assertNull(captured)
        assertEquals(2, canceledCount)

        // Modified Escape chords (Shift+Esc, Ctrl+Esc, Alt+Esc) capture cleanly without canceling.
        controller.captureListener = { captured = it }
        controller.captureGamepadOnly = false
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, shift = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_ESCAPE, shift = true)), captured)
        assertEquals(2, canceledCount)
        // Releasing modifier before Escape (bare Esc ACTION_UP) must not trigger a cancel.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = false))
        assertEquals(2, canceledCount)

        captured = null
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, ctrl = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_ESCAPE, ctrl = true)), captured)
        assertEquals(2, canceledCount)

        captured = null
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, alt = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_ESCAPE, alt = true)), captured)
        assertEquals(2, canceledCount)

        // Modified Escape must not bind or cancel when captureGamepadOnly is true.
        captured = null
        controller.captureGamepadOnly = true
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, shift = true))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, ctrl = true))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, alt = true))
        assertNull(captured)
        assertEquals(2, canceledCount)
        controller.captureGamepadOnly = false

        // Normal key chord captures cleanly when rebind dialog is listening.
        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_G, down = true, ctrl = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_G, ctrl = true)), captured)

        // Keyboard arrow chords still capture when captureGamepadOnly is false (CaptureTarget.KeyboardSlot).
        captured = null
        controller.captureGamepadOnly = false
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, shift = true))
        assertEquals(CapturedInput.Keyboard(KeyChord(KeyEvent.KEYCODE_DPAD_UP, shift = true)), captured)
    }

    @Test
    fun gamepadOnlyCapturePassesKeyboardNavigationAndCapturesPhysicalController() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        var captured: CapturedInput? = null
        var canceledCount = 0

        controller.captureListener = { captured = it }
        controller.captureCancelListener = { canceledCount++ }
        controller.captureGamepadOnly = true

        // Keyboard D-pad arrows, Tab, Shift+Tab, Enter, Numpad Enter, DPAD_CENTER, and Space
        // must pass through to Compose (return false) so picker chips are navigable and activatable.
        val passThroughKeys = listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE,
        )
        for (keyCode in passThroughKeys) {
            assertFalse("Expected keyCode=$keyCode down to pass through", controller.dispatchKeyDirect(keyCode, down = true))
            assertFalse("Expected keyCode=$keyCode up to pass through", controller.dispatchKeyDirect(keyCode, down = false))
        }
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))
        assertNull(captured)
        assertEquals(0, canceledCount)

        // Escape and Back still cancel gamepad-only capture without overwriting the binding.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true))
        assertNull(captured)
        assertEquals(1, canceledCount)

        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BACK, down = true))
        assertNull(captured)
        assertEquals(2, canceledCount)

        // Physical gamepad buttons still capture cleanly.
        controller.captureListener = { captured = it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
        assertEquals(CapturedInput.Gamepad(KeyEvent.KEYCODE_BUTTON_A), captured)

        // Virtual HAT presses from a physical controller still capture cleanly.
        captured = null
        assertTrue(controller.dispatchMotionDirect(hatY = -1f))
        assertEquals(CapturedInput.Gamepad(KeyEvent.KEYCODE_DPAD_UP), captured)
    }

    @Test
    fun captureDialogButtonFocusedPassesAllActivationKeysWhileCapturingGamepadButtons() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        var captured: CapturedInput? = null

        controller.captureListener = { captured = it }
        controller.captureDialogButtonFocused = true

        val activationKeys = listOf(
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE,
        )
        for (keyCode in activationKeys) {
            assertFalse(
                "Expected key down for $keyCode to pass through when a capture dialog control is focused",
                controller.dispatchKeyDirect(keyCode, down = true),
            )
            assertFalse(
                "Expected key up for $keyCode to pass through when a capture dialog control is focused",
                controller.dispatchKeyDirect(keyCode, down = false),
            )
            assertNull("Expected activation key $keyCode not to trigger capture", captured)
        }

        // Physical gamepad button presses must still capture while a picker chip holds keyboard focus.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
        assertEquals(CapturedInput.Gamepad(KeyEvent.KEYCODE_BUTTON_A), captured)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true))

        captured = null
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = true, isGamepad = true))
        assertEquals(CapturedInput.Gamepad(KeyEvent.KEYCODE_DPAD_CENTER), captured)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = false, isGamepad = true))
    }

    @Test
    fun rapidNavKeyTapsEmitMovementPulsesAndReturnAxesToZero() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val pulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val _ = scope.launch {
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
            scope.cancel()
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
        val focusLease = controller.acquireTextInputFocus()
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
        focusLease.release()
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

        // Release Shift before A -> STRAFE_LEFT clears immediately and transitions cleanly to TURN_LEFT.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)

        // Lifting A afterwards clears TURN_LEFT cleanly.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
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
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, alt = false))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun pressingAndReleasingShiftWhileHoldingTurnKeyTransitionsCleanlyWithoutDuplicatePulses() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val emittedPulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.movementPulses.collect { emittedPulses += it } }
        try {
            for (turnKey in listOf(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_DPAD_LEFT)) {
                emittedPulses.clear()

                // Press plain A / DPAD_LEFT -> TURN_LEFT only, emits one pulse.
                assertTrue(controller.dispatchKeyDirect(turnKey, down = true, shift = false))
                assertTrue(controller.axes.value.turnYaw > 0.5f)
                assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
                assertEquals(listOf(WorldAction.TURN_LEFT), emittedPulses)

                // Press Shift while key stays held -> transitions to STRAFE_LEFT with zero turnYaw and no extra pulse.
                assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = true, shift = true))
                assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
                assertTrue(controller.axes.value.moveStrafe > 0.5f)
                assertEquals(listOf(WorldAction.TURN_LEFT), emittedPulses)

                // Shifted key repeat keeps STRAFE_LEFT active without reintroducing TURN_LEFT or extra pulses.
                assertTrue(controller.dispatchKeyDirect(turnKey, down = true, shift = true, repeatCount = 1))
                assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
                assertTrue(controller.axes.value.moveStrafe > 0.5f)
                assertEquals(listOf(WorldAction.TURN_LEFT), emittedPulses)

                // Release Shift while key stays held -> transitions back to TURN_LEFT immediately without extra pulse.
                assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))
                assertTrue(controller.axes.value.turnYaw > 0.5f)
                assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
                assertEquals(listOf(WorldAction.TURN_LEFT), emittedPulses)

                // Release physical key -> all horizontal axes return to zero.
                assertTrue(controller.dispatchKeyDirect(turnKey, down = false, shift = false))
                assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
                assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
            }
        } finally {
            job.cancel()
        }
    }

    @Test
    fun shiftedKeyRepeatClearsPriorSameKeyChordEvenWithoutModifierDownEvent() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true, shift = false))
        assertTrue(controller.axes.value.turnYaw < -0.5f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)

        // Direct shifted repeat for the same physical key must clear TURN_RIGHT before adding STRAFE_RIGHT.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true, shift = true, repeatCount = 1))
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertTrue(controller.axes.value.moveStrafe < -0.5f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = false, shift = true))
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
    }

    @Test
    fun dualShiftReleaseKeepsStrafeActiveAndUnboundModifierDoesNotDropUnmodifiedHold() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Pressing/releasing an unbound modifier with no held keyboard keys is unconsumed.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = true, shift = true))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))

        // Holding W and pressing Ctrl (no Ctrl+W binding) preserves MOVE_FORWARD and leaves Ctrl unconsumed.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_CTRL_LEFT, down = true, ctrl = true))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_CTRL_LEFT, down = false, ctrl = false))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        // Holding A with both Shift keys: releasing left Shift while right Shift remains held keeps STRAFE_LEFT active.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = false))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_RIGHT, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Left Shift lifts while right Shift is still pressed (shift = true) -> STRAFE_LEFT stays active.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Right Shift lifts (shift = false) -> transitions cleanly to TURN_LEFT.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_RIGHT, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.turnYaw, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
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
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val _ = scope.launch {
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
            scope.cancel()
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
        assertTrue(customized.serialize().lineSequence().first() == "v=${InputConfig.CURRENT_CONFIG_VERSION}")
    }

    @Test
    fun v2InputConfigMigratesLegacySitAndQuickMenuDefaultsToV3WhilePreservingCustomBindings() {
        val legacyCtrlShiftS = KeyChord(KeyEvent.KEYCODE_S, shift = true, ctrl = true).serialize()
        val legacyAltShiftS = KeyChord(KeyEvent.KEYCODE_S, shift = true, alt = true).serialize()
        val legacyCtrlF = KeyChord(KeyEvent.KEYCODE_F, ctrl = true).serialize()
        val legacyV2Defaults = """
            v=2
            deadzone=0.22
            k.SIT_OR_STAND=$legacyCtrlShiftS
            k.SIT_ON_GROUND=$legacyAltShiftS
            k.OPEN_QUICK_MENU=$legacyCtrlF
            g.SIT_OR_STAND=${KeyEvent.KEYCODE_BUTTON_L1}
            g.OPEN_QUICK_MENU=${KeyEvent.KEYCODE_BUTTON_START}
        """.trimIndent()

        val migrated = InputConfig.parse(legacyV2Defaults)
        assertEquals(0.22f, migrated.stickDeadzone, 1e-4f)
        assertEquals(
            listOf(app.linkpoint.viewer.ui.DesktopShortcutCatalog.SIT_OR_STAND_CHORD),
            migrated.keyBindings[WorldAction.SIT_OR_STAND],
        )
        assertEquals(emptyList<KeyChord>(), migrated.keyBindings[WorldAction.SIT_ON_GROUND])
        assertEquals(emptyList<KeyChord>(), migrated.keyBindings[WorldAction.OPEN_QUICK_MENU])
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, migrated.gamepadBindings[WorldAction.SIT_OR_STAND])
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, migrated.gamepadBindings[WorldAction.OPEN_QUICK_MENU])
        assertTrue(migrated.serialize().startsWith("v=${InputConfig.CURRENT_CONFIG_VERSION}"))

        // Custom v=2 bindings for the same actions must remain untouched.
        val customSit = KeyChord(KeyEvent.KEYCODE_S, ctrl = true, alt = true)
        val customGroundSit = KeyChord(KeyEvent.KEYCODE_G, shift = true, alt = true)
        val customQuickMenu = KeyChord(KeyEvent.KEYCODE_Q, alt = true)
        val customV2Payload = """
            v=2
            k.SIT_OR_STAND=${customSit.serialize()}
            k.SIT_ON_GROUND=${customGroundSit.serialize()}
            k.OPEN_QUICK_MENU=${customQuickMenu.serialize()}
        """.trimIndent()

        val preserved = InputConfig.parse(customV2Payload)
        assertEquals(listOf(customSit), preserved.keyBindings[WorldAction.SIT_OR_STAND])
        assertEquals(listOf(customGroundSit), preserved.keyBindings[WorldAction.SIT_ON_GROUND])
        assertEquals(listOf(customQuickMenu), preserved.keyBindings[WorldAction.OPEN_QUICK_MENU])

        // Explicit v=3 configs must not re-run v=2 migration even if the user manually chose Ctrl+F.
        val explicitV3Payload = """
            v=3
            k.OPEN_QUICK_MENU=$legacyCtrlF
        """.trimIndent()
        val parsedV3 = InputConfig.parse(explicitV3Payload)
        assertEquals(
            listOf(KeyChord(KeyEvent.KEYCODE_F, ctrl = true)),
            parsedV3.keyBindings[WorldAction.OPEN_QUICK_MENU],
        )
    }

    @Test
    fun defaultWorldKeysAndDesktopShortcutCatalogHaveZeroUnintendedCollisions() {
        val seenWorldChords = HashMap<KeyChord, WorldAction>()
        for ((action, chords) in InputConfig.DEFAULT_SL_KEYS) {
            for (chord in chords) {
                val previous = seenWorldChords.put(chord, action)
                assertEquals(
                    "Duplicate default WorldInput chord ${chord.displayLabel()} between $previous and $action",
                    null,
                    previous,
                )
            }
        }

        val seenDesktopChords = HashMap<KeyChord, Int>()
        for (entry in app.linkpoint.viewer.ui.DesktopShortcutCatalog.ALL) {
            val chord = entry.chord ?: continue
            val previous = seenDesktopChords.put(chord, entry.labelRes)
            assertEquals(
                "Duplicate DesktopShortcutCatalog chord ${chord.displayLabel()} between $previous and ${entry.labelRes}",
                null,
                previous,
            )
        }

        for ((action, chords) in InputConfig.DEFAULT_SL_KEYS) {
            for (chord in chords) {
                val conflict = app.linkpoint.viewer.ui.DesktopShortcutCatalog.findConflict(action, chord)
                assertEquals(
                    "Default WorldAction.$action chord ${chord.displayLabel()} collides with desktop shortcut ${conflict?.labelRes}",
                    null,
                    conflict,
                )
            }
        }

        assertEquals(
            listOf(app.linkpoint.viewer.ui.DesktopShortcutCatalog.SIT_OR_STAND_CHORD),
            InputConfig.DEFAULT_SL_KEYS[WorldAction.SIT_OR_STAND],
        )
        assertEquals(emptyList<KeyChord>(), InputConfig.DEFAULT_SL_KEYS[WorldAction.SIT_ON_GROUND])
        assertEquals(emptyList<KeyChord>(), InputConfig.DEFAULT_SL_KEYS[WorldAction.OPEN_QUICK_MENU])
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, InputConfig.DEFAULT_GAMEPAD_BUTTONS[WorldAction.SIT_OR_STAND])
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, InputConfig.DEFAULT_GAMEPAD_BUTTONS[WorldAction.OPEN_QUICK_MENU])
    }

    @Test
    fun repeatedKeyPressesEmitMultipleAxesButOnlyOneHardwareActiveTransition() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val axesEmissions = ArrayList<InputAxesState>()
        val hardwareActiveEmissions = ArrayList<Boolean>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val axesJob = scope.launch { controller.axes.collect { axesEmissions += it } }
        val hwJob = scope.launch { controller.hardwareActive.collect { hardwareActiveEmissions += it } }
        try {
            assertEquals(listOf(false), hardwareActiveEmissions)
            assertEquals(1, axesEmissions.size)

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = false))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false))

            assertTrue("Expected multiple axes emissions across key transitions, got ${axesEmissions.size}", axesEmissions.size >= 7)
            assertEquals(
                "hardwareActive must emit only initial false and a single transition to true",
                listOf(false, true),
                hardwareActiveEmissions,
            )
            assertEquals(controller.axes.value.hardwareActive, controller.hardwareActive.value)
        } finally {
            axesJob.cancel()
            hwJob.cancel()
        }
    }

    @Test
    fun analogStickBurstOf100MotionEventsEmits100AxesUpdatesButOnlyOneHardwareActiveTransition() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true

        val axesEmissions = ArrayList<InputAxesState>()
        val hardwareActiveEmissions = ArrayList<Boolean>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val axesJob = scope.launch { controller.axes.collect { axesEmissions += it } }
        val hwJob = scope.launch { controller.hardwareActive.collect { hardwareActiveEmissions += it } }
        try {
            // Simulate a 100-event burst of continuous analog gamepad stick motion (~1.6s at 60Hz)
            for (i in 1..100) {
                val frac = i / 100f
                controller.applyAnalogAxes(
                    lx = frac * 0.5f,
                    ly = -frac,
                    rx = frac * 0.25f,
                    ry = -frac * 0.25f,
                )
            }

            // Initial state + 100 distinct analog axis updates = 101 axes emissions
            assertEquals(101, axesEmissions.size)
            // Initial false + single transition to true = 2 emissions (0 redundant emissions across 99 subsequent events)
            assertEquals(listOf(false, true), hardwareActiveEmissions)
            assertTrue(controller.hardwareActive.value)
            assertEquals(controller.axes.value.hardwareActive, controller.hardwareActive.value)

            // clearHeld() and updateConfig() keep hardwareActive synchronized with InputAxesState.hardwareActive
            controller.clearHeld()
            assertEquals(controller.axes.value.hardwareActive, controller.hardwareActive.value)
            controller.updateConfig(InputConfig.DEFAULT.copy(stickDeadzone = 0.20f))
            assertEquals(controller.axes.value.hardwareActive, controller.hardwareActive.value)
            assertEquals(
                "clearHeld and updateConfig within the 10s window must not spuriously re-emit hardwareActive",
                listOf(false, true),
                hardwareActiveEmissions,
            )
        } finally {
            axesJob.cancel()
            hwJob.cancel()
        }
    }

    @Test
    fun worldScreenScopesHardwareActiveCollectionOutsideRootComposable() {
        val candidates = listOf(
            java.io.File("src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt"),
            java.io.File("app/src/main/kotlin/app/linkpoint/viewer/ui/WorldScreen.kt"),
        )
        val worldScreenFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate WorldScreen.kt from ${java.io.File(".").absolutePath}")
        val src = listOf(
            worldScreenFile,
            java.io.File(worldScreenFile.parentFile, "WorldInputHandlerEffects.kt"),
            KotlinPackageSourceLookup.resolveAppSourceFile(
                "src/main/kotlin/app/linkpoint/viewer/ui/WorldMovementPadOverlay.kt",
            ),
            java.io.File(worldScreenFile.parentFile, "WorldViewportLabelsAndReticle.kt"),
        ).joinToString("\n") { it.readText() }

        assertFalse(
            "WorldScreen root must not collect host.worldInput.axes.collectAsState()",
            src.contains("host.worldInput.axes.collectAsState()"),
        )
        assertTrue(
            "WorldScreen movement loop must continue reading host.worldInput.axes.value directly outside composition",
            src.contains("host.worldInput.axes.value"),
        )
        assertTrue(
            "WorldScreen must pass host.worldInput.hardwareActive to scoped child composables",
            src.contains("hardwareActiveFlow = host.worldInput.hardwareActive"),
        )
        assertTrue(
            "WorldScreen must scope hardwareActive collection inside WorldCenterReticle",
            src.contains("private fun BoxScope.WorldCenterReticle("),
        )
        assertTrue(
            "WorldScreen must scope hardwareActive collection inside WorldMovementPadContainer",
            src.contains("private fun WorldMovementPadContainer("),
        )
    }

    @Test
    fun toggleMasterMuteDefaultsToAltMAndWorksGloballyWithoutDoubleTriggering() {
        val cfg = InputConfig.DEFAULT
        assertTrue(
            "TOGGLE_MASTER_MUTE must default to Alt+M",
            cfg.keyBindings[WorldAction.TOGGLE_MASTER_MUTE]?.contains(KeyChord(KeyEvent.KEYCODE_M, alt = true)) == true,
        )

        // Round-trip serialization preserves TOGGLE_MASTER_MUTE binding
        val parsed = InputConfig.parse(cfg.serialize())
        assertTrue(
            parsed.keyBindings[WorldAction.TOGGLE_MASTER_MUTE]?.contains(KeyChord(KeyEvent.KEYCODE_M, alt = true)) == true,
        )

        val controller = WorldInputController(cfg)

        // Off WorldScreen (e.g. LoginScreen / Chat tab / overlay open): onKeyEvent returns false, global fallback fires once on ACTION_DOWN.
        controller.worldActive = false
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_M, down = true, alt = true))
        var globalToggles = 0
        assertTrue(
            controller.dispatchGlobalActionDirect(
                keyCode = KeyEvent.KEYCODE_M,
                down = true,
                alt = true,
                targetAction = WorldAction.TOGGLE_MASTER_MUTE,
                onTriggered = { globalToggles++ },
            ),
        )
        assertEquals(1, globalToggles)

        // Key repeat and ACTION_UP consume the chord without toggling again
        assertTrue(
            controller.dispatchGlobalActionDirect(
                keyCode = KeyEvent.KEYCODE_M,
                down = true,
                repeatCount = 1,
                alt = true,
                targetAction = WorldAction.TOGGLE_MASTER_MUTE,
                onTriggered = { globalToggles++ },
            ),
        )
        assertTrue(
            controller.dispatchGlobalActionDirect(
                keyCode = KeyEvent.KEYCODE_M,
                down = false,
                alt = true,
                targetAction = WorldAction.TOGGLE_MASTER_MUTE,
                onTriggered = { globalToggles++ },
            ),
        )
        assertEquals(1, globalToggles)

        // Plain M is TOGGLE_MOUSELOOK, not TOGGLE_MASTER_MUTE
        assertFalse(
            controller.dispatchGlobalActionDirect(
                keyCode = KeyEvent.KEYCODE_M,
                down = true,
                alt = false,
                targetAction = WorldAction.TOGGLE_MASTER_MUTE,
                onTriggered = { globalToggles++ },
            ),
        )
        assertEquals(1, globalToggles)

        // On WorldScreen with viewport focused, dispatchKeyDirect consumes Alt+M and emits TOGGLE_MASTER_MUTE
        controller.worldActive = true
        controller.viewportFocused = true
        val emitted = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.actions.collect { emitted += it } }
        try {
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_M, down = true, alt = true))
            assertEquals(listOf(WorldAction.TOGGLE_MASTER_MUTE), emitted)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun zoomDeltaWithoutRightTriggerSuppressesRightTriggerWhilePreservingLeftTriggerAndKeyboardZoom() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. Partial analog R2 pull (above deadzone, below 0.55f fire threshold):
        // zoomDelta zooms in, rightTriggerPressed stays false, zoomDeltaWithoutRightTrigger stays 0.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.35f))
        assertTrue(controller.axes.value.zoomDelta > 0.05f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 2. Full analog R2 hold: zoomDelta zooms in, rightTriggerPressed is true,
        // zoomDeltaWithoutRightTrigger stays 0.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertTrue(controller.axes.value.zoomDelta > 0.5f)
        assertTrue(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 3. L2 analog zoom-out while R2 is still held: zoomDeltaWithoutRightTrigger still zooms out.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 1.0f, rawRightTrigger = 1.0f))
        assertEquals(-1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // Release both triggers.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.0f))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 4. Digital R2 press (KEYCODE_BUTTON_R2 on a digital-only controller without an analog axis):
        // zoomDelta is +1, rightTriggerPressed is true, zoomDeltaWithoutRightTrigger stays 0.
        controller.onHardwareDeviceRemoved()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertTrue(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 5. Keyboard ZOOM_IN (Ctrl + '=') works even while digital R2 is held.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
        assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = false, ctrl = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 6. Keyboard ZOOM_OUT (Ctrl + '-') works independently.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MINUS, down = true, ctrl = true))
        assertEquals(-1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(-1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MINUS, down = false, ctrl = true))
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 7. Standalone L2 digital press still zooms out.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true))
        assertEquals(-1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true))
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 8. Rebinding ZOOM_IN to a non-R2 gamepad button preserves zoomDeltaWithoutRightTrigger.
        controller.updateConfig(
            InputConfig.DEFAULT.withGamepadBinding(WorldAction.ZOOM_IN, KeyEvent.KEYCODE_BUTTON_R1),
        )
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R1, down = true, isGamepad = true))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R1, down = false, isGamepad = true))
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
    }

    @Test
    fun swappedTriggersPreserveProportionalAnalogZoomDigitalFallbackAndMouselookResolution() {
        val swappedConfig = InputConfig.DEFAULT
            .withGamepadBinding(WorldAction.ZOOM_IN, KeyEvent.KEYCODE_BUTTON_L2)
            .withGamepadBinding(WorldAction.ZOOM_OUT, KeyEvent.KEYCODE_BUTTON_R2)
        val controller = WorldInputController(swappedConfig)
        controller.worldActive = true
        controller.viewportFocused = true
        val lbuttonCapture = ScriptControlState(capturedMask = AgentControl.LBUTTON_DOWN)

        // 1. Partial analog L2 pull below 0.55f virtual-button threshold zooms in proportionally.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.35f))
        val expectedPartial = InputConfig.shapeAxis(0.35f, swappedConfig.stickDeadzone)
        assertEquals(expectedPartial, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(expectedPartial, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(
            expectedPartial,
            resolveActiveZoomRate(controller.axes.value, uiZoom = 0f, isMouselook = true, scriptControls = ScriptControlState.NONE),
            1e-4f,
        )
        assertEquals(
            expectedPartial,
            resolveActiveZoomRate(controller.axes.value, uiZoom = 0f, isMouselook = false, scriptControls = lbuttonCapture),
            1e-4f,
        )

        // 2. Partial analog R2 pull below 0.55f zooms out proportionally and is not suppressed in Mouselook/capture.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.35f))
        assertEquals(-expectedPartial, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(-expectedPartial, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(
            -expectedPartial,
            resolveActiveZoomRate(controller.axes.value, uiZoom = 0f, isMouselook = true, scriptControls = ScriptControlState.NONE),
            1e-4f,
        )
        assertEquals(
            -expectedPartial,
            resolveActiveZoomRate(controller.axes.value, uiZoom = 0f, isMouselook = false, scriptControls = lbuttonCapture),
            1e-4f,
        )

        // 3. Analog pulls above 0.55f stay proportional instead of jumping to +/-1f from virtual button synthesis.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.75f, rawRightTrigger = 0.0f))
        val expectedHigh = InputConfig.shapeAxis(0.75f, swappedConfig.stickDeadzone)
        assertTrue(expectedHigh < 0.9f)
        assertEquals(expectedHigh, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(expectedHigh, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)

        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.75f))
        assertEquals(-expectedHigh, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(-expectedHigh, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)

        // 4. Simultaneous opposing analog pulls combine as leftTrigger - rightTrigger.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.75f, rawRightTrigger = 0.35f))
        val expectedCombined = expectedHigh - expectedPartial
        assertEquals(expectedCombined, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(expectedCombined, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 5. Controllers emitting both hardware KeyEvent and analog axis values do not double-count digital +/-1f.
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.65f, rawRightTrigger = 0.0f))
        val expectedDual = InputConfig.shapeAxis(0.65f, swappedConfig.stickDeadzone)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true))
        assertEquals(expectedDual, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(expectedDual, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true))
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.65f))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertEquals(-expectedDual, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(-expectedDual, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.0f))

        // 6. Digital-only trigger KeyEvents (controller without analog triggers) still produce +/-1f in normal and Mouselook/capture modes.
        controller.onHardwareDeviceRemoved()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertEquals(-1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(-1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(
            -1f,
            resolveActiveZoomRate(controller.axes.value, uiZoom = 0f, isMouselook = true, scriptControls = ScriptControlState.NONE),
            1e-4f,
        )
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
    }

    @Test
    fun rightTriggerPressedIsGatedOnDefaultR2ZoomBindingForAnalogAndDigitalInput() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. Default ZOOM_IN binding on R2: analog pull >= 0.55f and digital press set rightTriggerPressed.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.35f))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)

        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertTrue(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertTrue(controller.axes.value.zoomDelta > 0.5f)

        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)

        // Digital-only R2 controller (after disconnecting the analog controller above).
        controller.onHardwareDeviceRemoved()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertTrue(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)

        // 2. Unbound R2: neither analog pull nor digital press sets rightTriggerPressed or primaryFire.
        controller.updateConfig(
            InputConfig.DEFAULT.withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, null),
        )
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
        assertFalse(controller.axes.value.rightTriggerPressed)

        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)

        // 3. Rebound R2 (e.g. JUMP_FLY_UP): triggers the rebound action without setting rightTriggerPressed or primaryFire.
        controller.updateConfig(
            InputConfig.DEFAULT.withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, WorldAction.JUMP_FLY_UP),
        )
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        // 4. Explicit PRIMARY_FIRE bound to R2: analog and digital inputs drive primaryFire directly while rightTriggerPressed stays false.
        controller.updateConfig(
            InputConfig.DEFAULT.withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, WorldAction.PRIMARY_FIRE),
        )
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertTrue(controller.axes.value.primaryFire)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
        assertFalse(controller.axes.value.primaryFire)
        assertFalse(controller.axes.value.rightTriggerPressed)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertTrue(controller.axes.value.primaryFire)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
        assertFalse(controller.axes.value.primaryFire)
        assertFalse(controller.axes.value.rightTriggerPressed)

        // 5. Live rebinding while R2 is held clears held trigger state immediately.
        controller.updateConfig(InputConfig.DEFAULT)
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertTrue(controller.axes.value.rightTriggerPressed)

        controller.updateConfig(
            InputConfig.DEFAULT.withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, null),
        )
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertFalse(controller.axes.value.primaryFire)
    }

    @Test
    fun analogTriggerReleaseSweepIsMonotonicWithoutDigitalFallbackSpike() {
        val releaseSamples = listOf(1.0f, 0.75f, 0.55f, 0.45f, 0.41f, 0.40f, 0.39f, 0.25f, 0.15f, 0.0f)
        for (deadzone in listOf(0.15f, 0.40f)) {
            val controller = WorldInputController(InputConfig.DEFAULT.copy(stickDeadzone = deadzone))
            controller.worldActive = true
            controller.viewportFocused = true

            // Analog R2 press-through at 0.55f (where virtual hold engages with shaped output <= 0.1f at 0.40f deadzone)
            // and release sweep from 1.0f down through 0.41f and 0.40f to 0.0f.
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.55f))
            val expectedPressR2 = InputConfig.shapeAxis(0.55f, deadzone)
            assertEquals(expectedPressR2, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

            var prevRightZoom = Float.POSITIVE_INFINITY
            for (raw in releaseSamples) {
                val _ = controller.dispatchMotionDirect(rawRightTrigger = raw)
                val axes = controller.axes.value
                val expected = InputConfig.shapeAxis(raw, deadzone)
                assertEquals(
                    "R2 zoomDelta mismatch at deadzone=$deadzone raw=$raw",
                    expected,
                    axes.zoomDelta,
                    1e-4f,
                )
                assertTrue(
                    "R2 zoomDelta must decrease monotonically at deadzone=$deadzone raw=$raw (prev=$prevRightZoom, cur=${axes.zoomDelta})",
                    axes.zoomDelta <= prevRightZoom + 1e-6f,
                )
                assertEquals(
                    "R2 must not affect zoomDeltaWithoutRightTrigger at deadzone=$deadzone raw=$raw",
                    0f,
                    axes.zoomDeltaWithoutRightTrigger,
                    1e-4f,
                )
                prevRightZoom = axes.zoomDelta
            }
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

            // Analog L2 press-through at 0.55f and release sweep from 1.0f down through 0.41f and 0.40f to 0.0f.
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.55f))
            val expectedPressL2 = -InputConfig.shapeAxis(0.55f, deadzone)
            assertEquals(expectedPressL2, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(expectedPressL2, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

            var prevLeftZoom = Float.NEGATIVE_INFINITY
            var prevLeftZoomWithoutR2 = Float.NEGATIVE_INFINITY
            for (raw in releaseSamples) {
                val _ = controller.dispatchMotionDirect(rawLeftTrigger = raw)
                val axes = controller.axes.value
                val expected = -InputConfig.shapeAxis(raw, deadzone)
                assertEquals(
                    "L2 zoomDelta mismatch at deadzone=$deadzone raw=$raw",
                    expected,
                    axes.zoomDelta,
                    1e-4f,
                )
                assertEquals(
                    "L2 zoomDeltaWithoutRightTrigger mismatch at deadzone=$deadzone raw=$raw",
                    expected,
                    axes.zoomDeltaWithoutRightTrigger,
                    1e-4f,
                )
                assertTrue(
                    "L2 zoomDelta must increase monotonically toward 0 at deadzone=$deadzone raw=$raw (prev=$prevLeftZoom, cur=${axes.zoomDelta})",
                    axes.zoomDelta >= prevLeftZoom - 1e-6f,
                )
                assertTrue(
                    "L2 zoomDeltaWithoutRightTrigger must increase monotonically toward 0 at deadzone=$deadzone raw=$raw (prev=$prevLeftZoomWithoutR2, cur=${axes.zoomDeltaWithoutRightTrigger})",
                    axes.zoomDeltaWithoutRightTrigger >= prevLeftZoomWithoutR2 - 1e-6f,
                )
                prevLeftZoom = axes.zoomDelta
                prevLeftZoomWithoutR2 = axes.zoomDeltaWithoutRightTrigger
            }
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

            // Physical digital L2 and R2 key presses on a digital-only controller emit +/-1f fallback.
            val digitalOnlyController = WorldInputController(InputConfig.DEFAULT.copy(stickDeadzone = deadzone))
            digitalOnlyController.worldActive = true
            digitalOnlyController.viewportFocused = true
            assertTrue(digitalOnlyController.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
            assertEquals(1f, digitalOnlyController.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, digitalOnlyController.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(digitalOnlyController.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
            assertEquals(0f, digitalOnlyController.axes.value.zoomDelta, 1e-4f)

            assertTrue(digitalOnlyController.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true))
            assertEquals(-1f, digitalOnlyController.axes.value.zoomDelta, 1e-4f)
            assertEquals(-1f, digitalOnlyController.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(digitalOnlyController.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true))
            assertEquals(0f, digitalOnlyController.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, digitalOnlyController.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        }
    }

    @Test
    fun dualSignalTriggerRampsSuppressDigitalZoomFallbackAcrossDeadzones() {
        val pressSamples = listOf(0.05f, 0.15f, 0.25f, 0.40f, 0.55f, 0.75f, 1.0f)
        val releaseSamples = listOf(1.0f, 0.75f, 0.55f, 0.45f, 0.40f, 0.25f, 0.15f, 0.05f, 0.0f)
        for (deadzone in listOf(0.15f, 0.40f)) {
            val controller = WorldInputController(InputConfig.DEFAULT.copy(stickDeadzone = deadzone))
            controller.worldActive = true
            controller.viewportFocused = true

            // Dual-signal R2: digital ACTION_DOWN arrives alongside light analog pull and stays held during sweep.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
            var prevRightZoom = -1f
            for (raw in pressSamples) {
                val _ = controller.dispatchMotionDirect(rawRightTrigger = raw, gamepadDeviceId = 7)
                val expected = InputConfig.shapeAxis(raw, deadzone)
                assertEquals("Dual-signal R2 press mismatch at dz=$deadzone raw=$raw", expected, controller.axes.value.zoomDelta, 1e-4f)
                assertTrue("Dual-signal R2 press must be monotonic", controller.axes.value.zoomDelta >= prevRightZoom - 1e-6f)
                assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
                prevRightZoom = controller.axes.value.zoomDelta
            }
            for (raw in releaseSamples) {
                val _ = controller.dispatchMotionDirect(rawRightTrigger = raw, gamepadDeviceId = 7)
                val expected = InputConfig.shapeAxis(raw, deadzone)
                assertEquals("Dual-signal R2 release mismatch at dz=$deadzone raw=$raw", expected, controller.axes.value.zoomDelta, 1e-4f)
                assertTrue("Dual-signal R2 release must be monotonic", controller.axes.value.zoomDelta <= prevRightZoom + 1e-6f)
                prevRightZoom = controller.axes.value.zoomDelta
            }
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 7))
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

            // Dual-signal L2: digital ACTION_DOWN alongside analog L2 press and release sweep.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true, gamepadDeviceId = 7))
            var prevLeftZoom = 1f
            for (raw in pressSamples) {
                val _ = controller.dispatchMotionDirect(rawLeftTrigger = raw, gamepadDeviceId = 7)
                val expected = -InputConfig.shapeAxis(raw, deadzone)
                assertEquals("Dual-signal L2 press mismatch at dz=$deadzone raw=$raw", expected, controller.axes.value.zoomDelta, 1e-4f)
                assertEquals(expected, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
                assertTrue("Dual-signal L2 press must be monotonic", controller.axes.value.zoomDelta <= prevLeftZoom + 1e-6f)
                prevLeftZoom = controller.axes.value.zoomDelta
            }
            for (raw in releaseSamples) {
                val _ = controller.dispatchMotionDirect(rawLeftTrigger = raw, gamepadDeviceId = 7)
                val expected = -InputConfig.shapeAxis(raw, deadzone)
                assertEquals("Dual-signal L2 release mismatch at dz=$deadzone raw=$raw", expected, controller.axes.value.zoomDelta, 1e-4f)
                assertEquals(expected, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
                assertTrue("Dual-signal L2 release must be monotonic", controller.axes.value.zoomDelta >= prevLeftZoom - 1e-6f)
                prevLeftZoom = controller.axes.value.zoomDelta
            }
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true, gamepadDeviceId = 7))
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        }
    }

    @Test
    fun analogTriggerCapabilitySurvivesClearHeldAndResetsOnHardwareDeviceRemoved() {
        val connectedNames = mutableListOf("Analog Pad", "Digital Pad")
        val connectedIds = mutableListOf(7, 11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        val triggerRange = StickAxisRange(min = 0f, max = 1f, flat = 0f)
        val _ = controller.dispatchGenericMotionEventDirect(
            source = InputDevice.SOURCE_GAMEPAD,
            action = MotionEvent.ACTION_MOVE,
            deviceId = 7,
            motionRangeLookup = { axis, src ->
                if (src == InputDevice.SOURCE_JOYSTICK && (axis == MotionEvent.AXIS_LTRIGGER || axis == MotionEvent.AXIS_RTRIGGER)) {
                    triggerRange
                } else {
                    null
                }
            },
        )

        // Even before any non-zero analog trigger travel, digital R2/L2 on device 7 suppresses +/-1f fallback.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 7))

        // Transient overlay/clearHeld preserves per-device analog trigger capability.
        controller.overlayOpen = true
        controller.overlayOpen = false
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true, gamepadDeviceId = 7))

        // Separate digital-only controller (device 11) still gets full +/-1f digital zoom fallback.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 11))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 11))

        // Disconnecting device 7 clears its analog trigger capability tracking.
        val _ = connectedNames.remove("Analog Pad")
        val _ = connectedIds.remove(7)
        controller.onHardwareDeviceRemoved(7)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun hardwareActiveExpiresAfterTenSecondsOfKeyboardAndAnalogInactivity() = runTest {
        val baseClockMs = 1_000L
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { baseClockMs + testScheduler.currentTime },
            expiryScope = backgroundScope,
            connectedGamepadsProvider = { emptyList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        val hardwareActiveEmissions = ArrayList<Boolean>()
        val collectJob = backgroundScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) {
            controller.hardwareActive.collect { hardwareActiveEmissions += it }
        }
        try {
            assertFalse(controller.hardwareActive.value)
            assertFalse(controller.axes.value.hardwareActive)

            // 1. Hold keyboard input activates hardwareActive and expires at 10s.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
            assertTrue(controller.hardwareActive.value)
            assertTrue(controller.axes.value.hardwareActive)

            advanceTimeBy(WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS - 1L)
            runCurrent()
            assertTrue("hardwareActive must remain true before 10s elapsed", controller.hardwareActive.value)
            assertTrue(controller.axes.value.hardwareActive)

            advanceTimeBy(1L)
            runCurrent()
            assertFalse("hardwareActive must expire at 10s of keyboard inactivity", controller.hardwareActive.value)
            assertFalse(controller.axes.value.hardwareActive)

            // 2. Continuous analog burst extends the single coalesced expiry window to 10s after the last event.
            for (step in 1..10) {
                controller.applyAnalogAxes(lx = step * 0.05f, ly = -0.5f)
                if (step < 10) {
                    advanceTimeBy(100L)
                    runCurrent()
                }
            }
            assertTrue(controller.hardwareActive.value)
            assertTrue(controller.axes.value.hardwareActive)

            // 10s after the first analog event (only 9.1s after the last) must still be active.
            advanceTimeBy(WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS - 900L)
            runCurrent()
            assertTrue("Coalesced timer must not expire before 10s after the final analog event", controller.hardwareActive.value)

            // Remaining 899ms -> still active; final 1ms -> expires.
            advanceTimeBy(899L)
            runCurrent()
            assertTrue(controller.hardwareActive.value)
            advanceTimeBy(1L)
            runCurrent()
            assertFalse("hardwareActive must expire 10s after the last analog event", controller.hardwareActive.value)
            assertFalse(controller.axes.value.hardwareActive)

            // 3. Discrete (non-hold) keyboard action also activates and expires after 10s.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
            assertTrue(controller.hardwareActive.value)
            assertTrue(controller.axes.value.hardwareActive)

            advanceTimeBy(WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS)
            runCurrent()
            assertFalse(controller.hardwareActive.value)
            assertFalse(controller.axes.value.hardwareActive)

            assertEquals(listOf(false, true, false, true, false, true, false), hardwareActiveEmissions)
        } finally {
            collectJob.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun gamepadConnectActivatesHardwareImmediatelyAndDisconnectResetsImmediately() = runTest {
        var connected = emptyList<String>()
        val baseClockMs = 1_000L
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { baseClockMs + testScheduler.currentTime },
            expiryScope = backgroundScope,
            connectedGamepadsProvider = { connected },
        )
        controller.worldActive = true

        controller.refreshConnectedGamepads()
        assertFalse(controller.hardwareActive.value)
        assertFalse(controller.axes.value.hardwareActive)

        // Connecting a gamepad immediately activates hardwareActive.
        connected = listOf("Xbox Wireless Controller")
        controller.refreshConnectedGamepads()
        assertEquals(listOf("Xbox Wireless Controller"), controller.connectedGamepads.value)
        assertTrue(controller.hardwareActive.value)
        assertTrue(controller.axes.value.hardwareActive)

        // Analog input while connected keeps hardwareActive true even past 10s because the pad is still connected.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        advanceTimeBy(WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS + 5_000L)
        runCurrent()
        assertTrue(controller.hardwareActive.value)
        assertTrue(controller.axes.value.hardwareActive)

        // Fresh analog input followed immediately by unplugging the gamepad resets hardwareActive right away.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -0.8f))
        connected = emptyList()
        app.linkpoint.viewer.handleInputDeviceRemoved(controller)
        assertTrue(controller.connectedGamepads.value.isEmpty())
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertFalse("Unplugging the last gamepad must clear hardwareActive immediately", controller.hardwareActive.value)
        assertFalse(controller.axes.value.hardwareActive)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun unrelatedGamepadRemovalPreservesRecentKeyboardActivityUntilTimeout() = runTest {
        var connected = listOf("DualSense Wireless Controller")
        val baseClockMs = 1_000L
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { baseClockMs + testScheduler.currentTime },
            expiryScope = backgroundScope,
            connectedGamepadsProvider = { connected },
        )
        controller.worldActive = true
        controller.viewportFocused = true
        controller.refreshConnectedGamepads()

        // Active gamepad input and recent keyboard input.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -0.9f))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.hardwareActive.value)

        // Advance 3s, then remove the gamepad: held state clears, but recent keyboard activity stays active.
        advanceTimeBy(3_000L)
        runCurrent()
        connected = emptyList()
        app.linkpoint.viewer.handleInputDeviceRemoved(controller)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertTrue("Recent keyboard activity must survive unrelated gamepad removal", controller.hardwareActive.value)
        assertTrue(controller.axes.value.hardwareActive)

        // Remaining 7s window for the keyboard press still expires on schedule.
        advanceTimeBy(WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS - 3_000L - 1L)
        runCurrent()
        assertTrue(controller.hardwareActive.value)

        advanceTimeBy(1L)
        runCurrent()
        assertFalse(controller.hardwareActive.value)
        assertFalse(controller.axes.value.hardwareActive)
    }

    @Test
    fun fakeClockNearZeroDoesNotReportHardwareActiveBeforeFirstEvent() {
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { 500L },
            connectedGamepadsProvider = { emptyList() },
        )
        controller.clearHeld()
        controller.refreshConnectedGamepads()
        controller.refreshHardwareActive()

        assertFalse(controller.hardwareActive.value)
        assertFalse(controller.axes.value.hardwareActive)
    }

    @Test
    fun shiftFallbackSupportsDiagonalStrafingAndVerticalMovement() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Diagonal forward-left strafe: Shift+A followed by Shift+W.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        // Release W while still holding Shift+A -> forward clears, strafe continues.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)

        // Vertical flight/jump/crouch while strafing: E / PgUp and C / PgDn.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_PAGE_UP, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_PAGE_UP, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_C, down = true, shift = true))
        assertEquals(-1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_C, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_PAGE_DOWN, down = true, shift = true))
        assertEquals(-1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_PAGE_DOWN, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

        // Release Shift+A, then test backward-right strafe with Shift+D + Shift+S and arrow keys.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true))
        assertEquals(-1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(-1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = false, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = false, shift = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = true, shift = true))
        assertEquals(-1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = false, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, shift = true))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun releasingShiftDuringDiagonalStrafeClearsStrafeWhileKeepingForwardActive() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Hold Shift+A (STRAFE_LEFT) and Shift+W (fallback MOVE_FORWARD).
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        // Lifting Shift clears STRAFE_LEFT (which requires Shift) but keeps MOVE_FORWARD active.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        // Releasing W afterwards clears MOVE_FORWARD cleanly.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun shiftFallbackPreservesExactModifiersNonHoldActionsAndGlobalStrictMatching() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val emittedActions = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.actions.collect { emittedActions += it } }
        try {
            // Exact Shift bindings still take precedence: Shift+A -> STRAFE_LEFT, Shift+D -> STRAFE_RIGHT,
            // Shift+Esc -> RELEASE_CONTROLS, Shift+Tab -> focus traversal (returns false).
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
            assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = true))

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true, shift = true))
            assertEquals(-1f, controller.axes.value.moveStrafe, 1e-4f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = false, shift = true))

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_ESCAPE, down = true, shift = true))
            assertEquals(listOf(WorldAction.RELEASE_CONTROLS), emittedActions)
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))

            // Non-holdable movement (Shift+F -> TOGGLE_FLY) and non-movement holdable (Shift+Space -> PRIMARY_FIRE)
            // must not fall back.
            emittedActions.clear()
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true, shift = true))
            assertTrue(emittedActions.isEmpty())
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SPACE, down = true, shift = true))
            assertFalse(controller.axes.value.primaryFire)

            // Ctrl or Alt combinations must never fall back to movement:
            // Shift+Alt+S -> SIT_OR_STAND; Shift+Ctrl+S (Take Snapshot), Ctrl+F (Search), Shift+Ctrl+W, and Shift+Alt+W are unbound in WorldInput.
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, ctrl = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true, ctrl = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, alt = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.SIT_OR_STAND), emittedActions)

            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, shift = true, ctrl = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, shift = true, alt = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

            // Even if SIT_OR_STAND and SIT_ON_GROUND are cleared, Shift+Ctrl+S and Shift+Alt+S must not fall back.
            val withoutSitBindings = InputConfig.DEFAULT
                .withKeyBinding(WorldAction.SIT_OR_STAND, chord = null, slot = 0)
                .withKeyBinding(WorldAction.SIT_ON_GROUND, chord = null, slot = 0)
            controller.updateConfig(withoutSitBindings)
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, ctrl = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, alt = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

            // dispatchGlobalActionDirect keeps strict exact matching (no Shift fallback).
            var triggered = 0
            assertFalse(
                controller.dispatchGlobalActionDirect(
                    keyCode = KeyEvent.KEYCODE_W,
                    down = true,
                    shift = true,
                    targetAction = WorldAction.MOVE_FORWARD,
                    onTriggered = { triggered++ },
                ),
            )
            assertEquals(0, triggered)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun dockedPanelAllowsHardwareLocomotionWhileFocusAndModalOverlayStillGateInput() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.overlayOpen = false // Docked viewport tool or Camera Controls open (non-modal)
        controller.viewportFocused = true
        assertFalse(controller.textInputFocused)

        val emittedActions = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.actions.collect { emittedActions += it } }
        try {
            // 1. Physical keyboard locomotion, turning, jump/fly, crouch, and sit stay active while docked panel is open.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
            assertTrue(controller.axes.value.moveForward > 0.5f)
            assertTrue(controller.axes.value.turnYaw < -0.5f)
            assertTrue(controller.axes.value.moveUp > 0.5f)

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = false))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_C, down = true))
            assertTrue(controller.axes.value.moveUp < -0.5f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_C, down = false))

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, alt = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true, shift = true, ctrl = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true, ctrl = true))
            assertEquals(listOf(WorldAction.TOGGLE_FLY, WorldAction.SIT_OR_STAND), emittedActions)

            // Gamepad left stick, virtual HAT, & buttons also remain active while docked panel is open.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_D, down = false))
            assertTrue(controller.dispatchMotionDirect(rawLeftY = -1f, rawRightX = 0.8f, hatX = -1f))
            assertTrue(controller.axes.value.moveForward > 0.5f)
            assertTrue(controller.axes.value.lookYaw > 0.1f)
            assertTrue(controller.axes.value.turnYaw > 0.5f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertTrue(controller.axes.value.moveUp > 0.5f)

            // 2. Moving focus into a docked panel sets viewportFocused = false, clears all held keyboard
            //    and gamepad buttons, virtual HAT states, and analog axes, and passes navigation keys,
            //    gamepad buttons, HAT, and analog sticks through to Compose without world movement.
            val actionsBeforeUnfocus = emittedActions.size
            controller.viewportFocused = false
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
            assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
            val navKeys = listOf(
                KeyEvent.KEYCODE_TAB,
                KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_ESCAPE,
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
            )
            for (code in navKeys) {
                assertFalse("Key $code must pass through to focused docked panel", controller.dispatchKeyDirect(code, down = true))
            }
            assertFalse("Shift+Tab must pass through to focused docked panel", controller.dispatchKeyDirect(KeyEvent.KEYCODE_TAB, down = true, shift = true))
            val gamepadKeys = listOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_BUTTON_A,
                KeyEvent.KEYCODE_BUTTON_B,
                KeyEvent.KEYCODE_BUTTON_X,
                KeyEvent.KEYCODE_BUTTON_Y,
                KeyEvent.KEYCODE_BUTTON_START,
            )
            for (code in gamepadKeys) {
                assertFalse(
                    "Gamepad key $code must pass through to focused docked panel",
                    controller.dispatchKeyDirect(code, down = true, isGamepad = true),
                )
            }
            assertFalse(
                "Gamepad analog sticks, triggers, and HAT must not drive world while docked panel is focused",
                controller.dispatchMotionDirect(
                    rawLeftX = 1f,
                    rawLeftY = -1f,
                    rawRightX = 1f,
                    rawRightY = -1f,
                    rawLeftTrigger = 1f,
                    rawRightTrigger = 1f,
                    hatX = -1f,
                    hatY = -1f,
                ),
            )
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
            assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
            assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
            assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(actionsBeforeUnfocus, emittedActions.size)

            // 3. Focusing a text field inside a docked panel suppresses both keyboard and gamepad world bindings.
            val focusLease = controller.acquireTextInputFocus()
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertFalse(controller.dispatchMotionDirect(rawLeftY = -1f))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

            // 4. Returning focus to the 3D viewport while the docked panel stays open restores keyboard and gamepad movement.
            focusLease.release()
            controller.viewportFocused = true
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.axes.value.moveForward > 0.5f)
            assertTrue(controller.dispatchMotionDirect(rawRightX = 0.8f))
            assertTrue(controller.axes.value.lookYaw > 0.1f)

            // 5. Opening a MODAL_SHEET tool or blocking dialog sets overlayOpen = true, clears held axes,
            //    and blocks both keyboard and gamepad world bindings.
            controller.overlayOpen = true
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertFalse(controller.dispatchMotionDirect(rawLeftY = -1f))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun overlappingDualKeyboardKeysStayHeldUntilLastKeyReleasesAndEmitSinglePulse() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val pulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.movementPulses.collect { pulses += it } }
        try {
            // Press W then Up (both bound to MOVE_FORWARD): emits a single pulse on 0 -> 1 transition.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD), pulses)

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD), pulses)

            // Releasing W keeps MOVE_FORWARD active because Up is still held.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

            // Releasing Up drops MOVE_FORWARD to 0.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

            // Pressing Up again transitions 0 -> 1 and emits a fresh pulse.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD, WorldAction.MOVE_FORWARD), pulses)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun overlappingShiftFallbackAndModifierReleasePreservesRemainingHoldSources() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Hold both Shift+A and Shift+Left (STRAFE_LEFT) plus Shift+W and Shift+Up (fallback MOVE_FORWARD).
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, shift = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, shift = true))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        // Release A with shift=false (modifier mismatch): removes only Shift+A, leaving Shift+Left active.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = false, shift = false))
        assertEquals(1f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        // Lifting Shift clears Shift+Left (STRAFE_LEFT) while keeping both W and Up (MOVE_FORWARD) active.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        // Releasing W leaves Up still holding MOVE_FORWARD until Up releases.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, shift = false))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, shift = false))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun overlappingKeyboardAndGamepadHoldsPreserveActionAndZoomSeparation() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val pulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.movementPulses.collect { pulses += it } }
        try {
            // Hold keyboard E and gamepad Button A (both JUMP_FLY_UP).
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
            assertEquals(listOf(WorldAction.JUMP_FLY_UP), pulses)

            // Releasing keyboard E keeps JUMP_FLY_UP active while gamepad A stays held.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = false))
            assertEquals(1f, controller.axes.value.moveUp, 1e-4f)

            // Releasing gamepad A clears JUMP_FLY_UP.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true))
            assertEquals(0f, controller.axes.value.moveUp, 1e-4f)

            // Hold digital R2 and keyboard Ctrl+= (both ZOOM_IN).
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
            assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(controller.axes.value.rightTriggerPressed)

            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
            assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(controller.axes.value.rightTriggerPressed)

            // Releasing Ctrl+= drops zoomDeltaWithoutRightTrigger back to 0 while digital R2 keeps zoomDelta at +1.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = false, ctrl = true))
            assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(controller.axes.value.rightTriggerPressed)

            // Re-pressing Ctrl+= then lifting Ctrl removes only the keyboard chord, preserving gamepad R2.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
            assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_CTRL_LEFT, down = false, ctrl = false))
            assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertTrue(controller.axes.value.rightTriggerPressed)

            // Releasing R2 clears ZOOM_IN completely.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true))
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertFalse(controller.axes.value.rightTriggerPressed)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun overlappingVirtualTriggerHandoffAndClearHeldResetAllSources() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. Virtual analog R2 trigger overlapping with keyboard Ctrl+=.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 1.0f))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertTrue(controller.axes.value.rightTriggerPressed)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // Releasing analog R2 keeps keyboard ZOOM_IN active.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f))
        assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = false, ctrl = true))
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

        // 2. Virtual HAT-to-digital handoff overlapping with keyboard W.
        val pulses = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.movementPulses.collect { pulses += it } }
        try {
            assertTrue(controller.dispatchMotionDirect(hatY = -1.0f))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD), pulses)

            // Overlapping keyboard W and hardware digital DPAD_UP handoff must not emit duplicate pulses.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD), pulses)

            // Releasing W keeps MOVE_FORWARD held by the adopted digital DPAD_UP source.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

            // Releasing digital DPAD_UP clears MOVE_FORWARD cleanly.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

            // 3. clearHeld resets all overlapping keyboard and gamepad sources across multiple actions.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_EQUALS, down = true, ctrl = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
            assertEquals(1f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(1f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)

            pulses.clear()
            controller.clearHeld()
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
            assertEquals(0f, controller.axes.value.zoomDeltaWithoutRightTrigger, 1e-4f)
            assertFalse(controller.axes.value.rightTriggerPressed)

            // After clearHeld, a fresh press transitions 0 -> 1 and emits a new pulse.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
            assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(listOf(WorldAction.MOVE_FORWARD), pulses)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun isGamepadKeyEventClassifiesGamepadDpadByDeviceSourcesWithoutBreakingKeyboardOrRemotes() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        val dpadKeys = listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER,
        )

        // 1. Gamepad-capable devices emitting SOURCE_DPAD (or SOURCE_KEYBOARD) for D-pad keys classify as gamepad.
        val gamepadDeviceSources = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_DPAD
        val joystickDeviceSources = InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_DPAD
        for (keyCode in dpadKeys) {
            assertTrue(
                "Gamepad SOURCE_DPAD event for keyCode=$keyCode must classify as gamepad",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_DPAD, gamepadDeviceSources),
            )
            assertTrue(
                "Joystick SOURCE_DPAD event for keyCode=$keyCode must classify as gamepad",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_DPAD, joystickDeviceSources),
            )
            assertTrue(
                "Gamepad-capable device emitting D-pad keyCode=$keyCode with SOURCE_KEYBOARD must classify as gamepad",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_KEYBOARD, gamepadDeviceSources),
            )
        }
        assertTrue(
            "SOURCE_DPAD event from a gamepad-capable device must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_UNKNOWN, InputDevice.SOURCE_DPAD, gamepadDeviceSources),
        )

        // 2. Physical keyboard arrow keys stay on the keyboard path.
        for (keyCode in dpadKeys) {
            assertFalse(
                "Physical keyboard arrow keyCode=$keyCode must stay on keyboard path",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_KEYBOARD, InputDevice.SOURCE_KEYBOARD),
            )
        }

        // 3. Standalone D-pad remotes and Switch Access (no SOURCE_GAMEPAD/SOURCE_JOYSTICK) stay on keyboard path.
        val remoteSources = InputDevice.SOURCE_DPAD or InputDevice.SOURCE_KEYBOARD
        for (keyCode in dpadKeys) {
            assertFalse(
                "Standalone D-pad remote keyCode=$keyCode must stay on keyboard path",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_DPAD, InputDevice.SOURCE_DPAD),
            )
            assertFalse(
                "Remote with SOURCE_DPAD|SOURCE_KEYBOARD keyCode=$keyCode must stay on keyboard path",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_DPAD, remoteSources),
            )
        }

        // 4. Hybrid keyboard-gamepad devices: D-pad & gamepad buttons -> gamepad; normal keyboard keys -> keyboard.
        val hybridSources = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_KEYBOARD or InputDevice.SOURCE_DPAD
        val normalKeyboardKeys = listOf(
            KeyEvent.KEYCODE_W,
            KeyEvent.KEYCODE_A,
            KeyEvent.KEYCODE_ESCAPE,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_TAB,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_M,
        )
        for (keyCode in normalKeyboardKeys) {
            assertFalse(
                "Hybrid device normal keyboard keyCode=$keyCode must stay on keyboard path",
                controller.isGamepadKeyEvent(keyCode, InputDevice.SOURCE_KEYBOARD, hybridSources),
            )
        }
        assertTrue(
            "Hybrid device D-pad key must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, InputDevice.SOURCE_DPAD, hybridSources),
        )
        assertTrue(
            "Hybrid device gamepad button must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_BUTTON_A, InputDevice.SOURCE_KEYBOARD, hybridSources),
        )

        // 5. Null device sources (deviceSources = 0 on synthetic KeyEvents) fall back to eventSource and button codes.
        assertFalse(
            "Synthetic SOURCE_DPAD event with null device must stay on keyboard path",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_DPAD_UP, InputDevice.SOURCE_DPAD, 0),
        )
        assertTrue(
            "Synthetic SOURCE_GAMEPAD event with null device must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_DPAD_UP, InputDevice.SOURCE_GAMEPAD, 0),
        )
        assertTrue(
            "Synthetic SOURCE_JOYSTICK event with null device must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN, InputDevice.SOURCE_JOYSTICK, 0),
        )
        assertTrue(
            "Synthetic gamepad button code with null device and source=0 must classify as gamepad",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_BUTTON_A, 0, 0),
        )
        assertFalse(
            "Synthetic keyboard key with null device and source=0 must stay on keyboard path",
            controller.isGamepadKeyEvent(KeyEvent.KEYCODE_W, 0, 0),
        )
    }

    @Test
    fun gamepadDpadClassifiedViaDeviceSourcesRoutesToGamepadPresetAndDeduplicatesHat() {
        val orbitPresetConfig = InputConfig.DEFAULT.withGamepadPreset(GamepadPreset.SL_CAMERA_ORBIT).copy(
            keyboardEnabled = false,
            gamepadEnabled = true,
        )
        val controller = WorldInputController(orbitPresetConfig)
        controller.worldActive = true
        controller.viewportFocused = false
        controller.visualMapperActive = true

        val isGamepad = controller.isGamepadKeyEvent(
            keyCode = KeyEvent.KEYCODE_DPAD_LEFT,
            eventSource = InputDevice.SOURCE_DPAD,
            deviceSources = InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_DPAD,
        )
        assertTrue(isGamepad)

        // While viewportFocused is false, controller D-pad passes through without driving 3D camera orbit,
        // while visualMapperActive still observes live button highlights.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = isGamepad))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = isGamepad))
        assertFalse(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)

        // With viewportFocused restored (even while keyboardEnabled is false), controller D-pad left
        // activates ORBIT_LEFT (negative lookYaw), updates live state, and suppresses HAT duplicates.
        controller.viewportFocused = true
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = isGamepad))
        assertTrue("SL_CAMERA_ORBIT D-pad left should orbit camera left", controller.axes.value.lookYaw < -0.5f)
        assertTrue(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = isGamepad))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertFalse(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)

        // Lingering HAT packet after digital D-pad release must be suppressed by digitalPadButtonsSeen.
        val _ = controller.dispatchMotionDirect(hatX = -1.0f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
    }

    @Test
    fun unfocusedViewportKeepsVisualMapperPreviewAndRebindCaptureActiveWithoutWorldControl() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = false
        controller.visualMapperActive = true

        // 1. Live preview still tracks analog sticks, triggers, and virtual HAT without consuming or driving world axes.
        assertFalse(
            controller.dispatchMotionDirect(
                rawLeftX = 0.75f,
                rawLeftY = -1f,
                rawRightX = 0.8f,
                rawRightTrigger = 0.9f,
                hatX = -1f,
            ),
        )
        assertTrue(controller.gamepadLive.value.leftStickY < -0.5f)
        assertTrue(controller.gamepadLive.value.rightTrigger > 0.5f)
        assertTrue(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // Virtual-to-digital button adoption must return false for world bindings while viewportFocused is false.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true))
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true))

        // 2. Rebind capture stays active while viewportFocused is false, including virtual HAT and adoption.
        controller.clearHeld()
        val captured = ArrayList<CapturedInput>()
        controller.captureListener = { captured += it }
        assertTrue(controller.dispatchMotionDirect(hatY = -1f))
        assertEquals(listOf(CapturedInput.Gamepad(KeyEvent.KEYCODE_DPAD_UP)), captured)
        // Matching hardware ACTION_DOWN adopts the virtual press and returns true during capture without double-firing.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
        assertEquals(1, captured.size)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_X, down = true, isGamepad = true))
        assertEquals(
            listOf(
                CapturedInput.Gamepad(KeyEvent.KEYCODE_DPAD_UP),
                CapturedInput.Gamepad(KeyEvent.KEYCODE_BUTTON_X),
            ),
            captured,
        )
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @Test
    fun exitingVisualMapperClearsVirtualHatAndTriggerHoldsWithoutSwallowingNextPress() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = false
        controller.viewportFocused = true
        controller.visualMapperActive = true

        // Activate virtual HAT left and L2/R2 trigger flags during visual mapper preview.
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, rawLeftTrigger = 0.9f, rawRightTrigger = 0.9f))
        assertTrue(KeyEvent.KEYCODE_DPAD_LEFT in controller.gamepadLive.value.pressedButtons)
        assertTrue(KeyEvent.KEYCODE_BUTTON_R2 in controller.gamepadLive.value.pressedButtons)

        // Exit visual mapper and re-enter world without sending a neutral packet first.
        controller.visualMapperActive = false
        controller.worldActive = true
        assertFalse("Exiting mapper must not leave rightTriggerPressed stuck", controller.axes.value.rightTriggerPressed)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)

        // Next virtual HAT press in world must not be swallowed by stale hatLeftHeld.
        assertTrue(controller.dispatchMotionDirect(hatX = -1.0f))
        assertTrue("Subsequent HAT left press must drive turnYaw", controller.axes.value.turnYaw > 0.5f)
        assertTrue(controller.dispatchMotionDirect(hatX = 0.0f))
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
    }

    @Test
    fun digitalR2DuringBlockedUiStatesDoesNotLeakIntoHeldStateOrRightTriggerPressed() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. Overlay open: R2 press without release must not leak after overlay closes.
        controller.overlayOpen = true
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        controller.overlayOpen = false
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertFalse("R2 pressed during overlay must not trigger rightTriggerPressed", controller.axes.value.rightTriggerPressed)
        assertTrue(controller.dispatchMotionDirect(rawLeftY = 0.0f))

        // 2. Text input focused: R2 press without release must not leak after last lease releases.
        val lease = controller.acquireTextInputFocus()
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        lease.release()
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertFalse("R2 pressed during text focus must not trigger rightTriggerPressed", controller.axes.value.rightTriggerPressed)
        assertTrue(controller.dispatchMotionDirect(rawLeftY = 0.0f))

        // 3. World inactive: R2 press without release must not leak on world re-entry.
        controller.worldActive = false
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        controller.worldActive = true
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertFalse("R2 pressed while world inactive must not trigger rightTriggerPressed", controller.axes.value.rightTriggerPressed)
        assertTrue(controller.dispatchMotionDirect(rawLeftY = 0.0f))

        // 4. Gamepad disabled: R2 press must not leak and rightTriggerPressed must stay false while disabled.
        controller.updateConfig(InputConfig.DEFAULT.copy(gamepadEnabled = false))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true))
        assertFalse(controller.axes.value.rightTriggerPressed)
        controller.updateConfig(InputConfig.DEFAULT.copy(gamepadEnabled = true))
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertFalse("R2 pressed while gamepadEnabled=false must not leak after re-enabling", controller.axes.value.rightTriggerPressed)
    }

    @Test
    fun activeGamepadIdForHapticsTracksModalityRecencyAndRestoration() {
        var nowMs = 10_000L
        val connectedNames = listOf("Xbox Wireless Controller")
        val connectedIds = listOf(7)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { nowMs },
            connectedGamepadsProvider = { connectedNames },
            connectedGamepadIdsProvider = { connectedIds },
        )
        controller.worldActive = true
        controller.viewportFocused = true
        controller.refreshConnectedGamepads()

        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertNull(controller.activeGamepadIdForHaptics())

        // Physical gamepad motion activates gamepad modality and haptic routing.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -0.8f, gamepadDeviceId = 7))
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertEquals(7, controller.activeGamepadDeviceId.value)
        assertEquals(7, controller.activeGamepadIdForHaptics())

        // Hardware keyboard input immediately switches modality away from gamepad while preserving connected diagnostics.
        nowMs += 500L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertEquals(InputModality.KEYBOARD, controller.activeInputModality.value)
        assertNull(controller.activeGamepadIdForHaptics())
        assertEquals(7, controller.activeGamepadDeviceId.value)
        assertEquals(connectedNames, controller.connectedGamepads.value)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))

        // Subsequent physical gamepad key input restores haptic routing without reconnecting.
        nowMs += 500L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertEquals(7, controller.activeGamepadIdForHaptics())
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true, gamepadDeviceId = 7))

        // Non-touchscreen motion sources must not clear gamepad modality.
        controller.onTouchInteraction(InputDevice.SOURCE_JOYSTICK)
        controller.onTouchInteraction(InputDevice.SOURCE_GAMEPAD)
        controller.onTouchInteraction(InputDevice.SOURCE_MOUSE)
        controller.onTouchInteraction(InputDevice.SOURCE_UNKNOWN)
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertEquals(7, controller.activeGamepadIdForHaptics())

        // Touchscreen interaction immediately switches modality to TOUCH and clears haptic routing.
        nowMs += 500L
        controller.onTouchInteraction()
        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertNull(controller.activeGamepadIdForHaptics())

        // Idle stick noise inside the deadzone must not hijack modality back to gamepad.
        nowMs += 500L
        assertTrue(controller.dispatchMotionDirect(rawLeftY = 0f, gamepadDeviceId = 7)) // release previous -0.8f stick
        controller.onTouchInteraction()
        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertFalse(controller.dispatchMotionDirect(rawLeftX = 0.04f, rawLeftY = 0.04f, gamepadDeviceId = 7))
        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertNull(controller.activeGamepadIdForHaptics())

        // Active gamepad stick deflection restores haptic routing.
        nowMs += 500L
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -0.9f, gamepadDeviceId = 7))
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertEquals(7, controller.activeGamepadIdForHaptics())

        // Idle timeout expiry clears haptic routing once clockMs reaches HARDWARE_ACTIVE_TIMEOUT_MS.
        nowMs += WorldInputController.HARDWARE_ACTIVE_TIMEOUT_MS - 1L
        assertEquals(7, controller.activeGamepadIdForHaptics())
        nowMs += 1L
        assertNull(controller.activeGamepadIdForHaptics())
        assertEquals(7, controller.activeGamepadDeviceId.value)
        assertEquals(connectedNames, controller.connectedGamepads.value)

        // Picking up the controller again after timeout immediately restores haptic routing.
        nowMs += 2_000L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(7, controller.activeGamepadIdForHaptics())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun textInputFocusedStateMirrorsSetterAndEmitsTransitions() = runTest {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        assertFalse(controller.textInputFocused)
        assertFalse(controller.textInputFocusedState.value)

        val observed = ArrayList<Boolean>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.textInputFocusedState.collect { observed += it }
        }

        // Hold a movement key so we also confirm focus gain still clears held axes.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)

        val leaseA = controller.acquireTextInputFocus()
        assertTrue(leaseA.isActive)
        assertTrue(controller.textInputFocused)
        assertTrue(controller.textInputFocusedState.value)
        assertEquals(1, controller.activeTextInputFocusCount)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        // Overlapping second lease keeps focus true and does not emit duplicate transitions.
        val leaseB = controller.acquireTextInputFocus()
        assertEquals(2, controller.activeTextInputFocusCount)
        leaseA.release()
        assertFalse(leaseA.isActive)
        // Duplicate release on leaseA is an idempotent no-op and must not release leaseB.
        leaseA.release()
        assertTrue(controller.textInputFocused)
        assertTrue(controller.textInputFocusedState.value)
        assertEquals(1, controller.activeTextInputFocusCount)

        leaseB.close()
        assertFalse(leaseB.isActive)
        assertFalse(controller.textInputFocused)
        assertFalse(controller.textInputFocusedState.value)
        assertEquals(0, controller.activeTextInputFocusCount)

        assertEquals(listOf(false, true, false), observed)
        collectJob.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun overlayOpenStateMirrorsSetterAndEmitsTransitions() = runTest {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        assertFalse(controller.overlayOpen)
        assertFalse(controller.overlayOpenState.value)

        val observed = ArrayList<Boolean>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.overlayOpenState.collect { observed += it }
        }

        // Hold a movement key so we also confirm opening an overlay still clears held axes.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)

        controller.overlayOpen = true
        assertTrue(controller.overlayOpen)
        assertTrue(controller.overlayOpenState.value)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        controller.overlayOpen = false
        assertFalse(controller.overlayOpen)
        assertFalse(controller.overlayOpenState.value)

        assertEquals(listOf(false, true, false), observed)
        collectJob.cancel()
    }

    @Test
    fun digitalOrbitBindingsApplyInvertLookXAndInvertLookY() {
        val baseConfig = InputConfig.DEFAULT.withGamepadPreset(GamepadPreset.SL_CAMERA_ORBIT).copy(
            lookSensitivity = 1.5f,
            invertLookX = false,
            invertLookY = false,
        )
        val controller = WorldInputController(baseConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        // Baseline (uninverted) directions for D-pad digital orbit bindings.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true))
        assertEquals(-1.5f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true))
        assertEquals(1.5f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
        assertEquals(1.5f, controller.axes.value.lookPitch, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = true, isGamepad = true))
        assertEquals(-1.5f, controller.axes.value.lookPitch, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = false, isGamepad = true))

        // Enabling invertLookX and invertLookY flips both digital yaw and pitch axes.
        controller.updateConfig(baseConfig.copy(invertLookX = true, invertLookY = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true))
        assertEquals(1.5f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true))
        assertEquals(-1.5f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
        assertEquals(-1.5f, controller.axes.value.lookPitch, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true))

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = true, isGamepad = true))
        assertEquals(1.5f, controller.axes.value.lookPitch, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_DOWN, down = false, isGamepad = true))
    }

    @Test
    fun gestureHotkeyDispatchesOnceOnNonRepeatDownAndConsumesActionUp() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val gesture = app.linkpoint.core.tools.ActiveGesture(
            itemId = java.util.UUID.randomUUID(),
            assetId = java.util.UUID.randomUUID(),
            name = "Wave",
            loaded = true,
            key = app.linkpoint.core.tools.GestureEngine.KEY_F2,
            mask = app.linkpoint.core.tools.GestureEngine.MASK_CONTROL,
        )
        val triggered = ArrayList<app.linkpoint.core.tools.ActiveGesture>()

        // Non-repeat ACTION_DOWN fires once and consumes
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggered += it },
            ),
        )
        assertEquals(listOf(gesture), triggered)

        // Key repeat is consumed without re-triggering
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 2,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggered += it },
            ),
        )
        assertEquals(1, triggered.size)

        // Matching ACTION_UP is consumed cleanly even if Ctrl was lifted first
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                ctrl = false,
                activeGestures = listOf(gesture),
                onTriggered = { triggered += it },
            ),
        )
        assertEquals(1, triggered.size)

        // Unbound key is not consumed
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F3,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggered += it },
            ),
        )
    }

    @Test
    fun gestureHotkeyRespectsWorldActionPriorityAndInputGating() {
        val customConfig = InputConfig.DEFAULT.withKeyBinding(
            WorldAction.TOGGLE_FLY,
            KeyChord(KeyEvent.KEYCODE_F2, ctrl = true),
        )
        val controller = WorldInputController(customConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        val gestureF2 = app.linkpoint.core.tools.ActiveGesture(
            itemId = java.util.UUID.randomUUID(),
            assetId = java.util.UUID.randomUUID(),
            name = "Wave",
            loaded = true,
            key = app.linkpoint.core.tools.GestureEngine.KEY_F2,
            mask = app.linkpoint.core.tools.GestureEngine.MASK_CONTROL,
        )
        val gestureF5 = app.linkpoint.core.tools.ActiveGesture(
            itemId = java.util.UUID.randomUUID(),
            assetId = java.util.UUID.randomUUID(),
            name = "Cheer",
            loaded = true,
            key = app.linkpoint.core.tools.GestureEngine.KEY_F5,
            mask = app.linkpoint.core.tools.GestureEngine.MASK_SHIFT,
        )
        val gestures = listOf(gestureF2, gestureF5)
        var triggerCount = 0

        // WorldAction binding takes priority over gesture hotkey
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                ctrl = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        assertEquals(0, triggerCount)

        // Blocked when textInputFocused
        val focusLease = controller.acquireTextInputFocus()
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        focusLease.release()

        // Blocked when overlayOpen
        controller.overlayOpen = true
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        controller.overlayOpen = false

        // Blocked when captureListener != null
        controller.captureListener = {}
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        controller.captureListener = null

        // Blocked when viewport unfocused or world inactive or keyboard disabled
        controller.viewportFocused = false
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        controller.viewportFocused = true

        controller.worldActive = false
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        controller.worldActive = true

        controller.updateConfig(customConfig.copy(keyboardEnabled = false))
        assertFalse(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        assertEquals(0, triggerCount)

        // Succeeds once all gates are clear
        controller.updateConfig(customConfig.copy(keyboardEnabled = true))
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F5,
                action = KeyEvent.ACTION_DOWN,
                shift = true,
                activeGestures = gestures,
                onTriggered = { triggerCount++ },
            ),
        )
        assertEquals(1, triggerCount)
    }

    @Test
    fun keypadEscapeKeysBypassConsumptionClearHeldAxesAndEmitFocusEscapeRequest() {
        val reboundConfig = InputConfig.DEFAULT
            .withKeyBinding(WorldAction.TOGGLE_FLY, KeyChord(KeyEvent.KEYCODE_MENU), slot = 0)
            .withKeyBinding(WorldAction.TOGGLE_MOUSELOOK, KeyChord(KeyEvent.KEYCODE_SOFT_LEFT), slot = 0)
            .withKeyBinding(WorldAction.INTERACT_RETICLE, KeyChord(KeyEvent.KEYCODE_SOFT_RIGHT), slot = 0)
            .withKeyBinding(WorldAction.RESET_CAMERA, KeyChord(KeyEvent.KEYCODE_BACK), slot = 0)
        val controller = WorldInputController(reboundConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        var escapeCount = 0
        val emittedActions = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val escapeJob = scope.launch { controller.viewportFocusEscapeRequests.collect { escapeCount++ } }
        val actionJob = scope.launch { controller.actions.collect { emittedActions += it } }
        try {
            // Direct keypad escape keys (Menu, Soft Left, Soft Right) bypass consumption even if rebound,
            // clear held D-pad movement axes immediately, and emit a viewport focus escape request.
            for (escapeKey in listOf(KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.KEYCODE_SOFT_RIGHT)) {
                val beforeCount = escapeCount
                assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
                assertTrue("D-pad Up should drive forward axis before escape", controller.axes.value.moveForward > 0.5f)

                assertFalse(
                    "Keypad escape key $escapeKey must not be consumed by WorldInput",
                    controller.dispatchKeyDirect(escapeKey, down = true),
                )
                assertEquals("Held forward axis must clear on keypad escape key $escapeKey", 0f, controller.axes.value.moveForward, 1e-4f)
                assertEquals("Escape request must emit once on ACTION_DOWN for $escapeKey", beforeCount + 1, escapeCount)
                assertTrue("Rebound action must not fire for keypad escape key $escapeKey", emittedActions.isEmpty())

                // ACTION_UP must not emit a duplicate escape request.
                assertFalse(controller.dispatchKeyDirect(escapeKey, down = false))
                assertEquals(beforeCount + 1, escapeCount)
            }

            // KEYCODE_BACK must also bypass consumption even if rebound, without emitting the direct
            // viewport escape flow (PredictiveBackHandler owns overlay/camera/focus priority for Back).
            val countBeforeBack = escapeCount
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BACK, down = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BACK, down = false))
            assertEquals(countBeforeBack, escapeCount)
            assertTrue(emittedActions.isEmpty())

            // When viewportFocused is false or overlayOpen is true, Menu/Soft keys must not emit escape requests.
            controller.viewportFocused = false
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MENU, down = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true))
            assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
            assertEquals(countBeforeBack, escapeCount)

            controller.viewportFocused = true
            controller.overlayOpen = true
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MENU, down = true))
            assertEquals(countBeforeBack, escapeCount)
        } finally {
            escapeJob.cancel()
            actionJob.cancel()
        }
    }

    @Test
    fun dpadCenterTriggersInteractReticleInMoveModeAndPassesThroughInHudOrOverlay() {
        val defaultBindings = InputConfig.DEFAULT.keyBindings[WorldAction.INTERACT_RETICLE].orEmpty()
        assertEquals(
            listOf(KeyChord(KeyEvent.KEYCODE_T), KeyChord(KeyEvent.KEYCODE_DPAD_CENTER)),
            defaultBindings,
        )
        assertEquals("Center", KeyChord.keyCodeLabel(KeyEvent.KEYCODE_DPAD_CENTER))

        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        val emittedActions = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val actionJob = scope.launch { controller.actions.collect { emittedActions += it } }
        try {
            // In Move mode, D-pad Center triggers INTERACT_RETICLE.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = false))
            assertEquals(listOf(WorldAction.INTERACT_RETICLE), emittedActions)

            // In HUD mode (viewportFocused = false), D-pad Center is NOT consumed so Compose activates focused buttons.
            controller.viewportFocused = false
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = false))
            assertEquals(1, emittedActions.size)

            // With an overlay open, D-pad Center is NOT consumed by WorldInput.
            controller.viewportFocused = true
            controller.overlayOpen = true
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = true))
            assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_CENTER, down = false))
            assertEquals(1, emittedActions.size)
        } finally {
            actionJob.cancel()
        }
    }

    @Test
    fun inputConfigParseMigratesV3InteractReticleDefaultToIncludeDpadCenter() {
        val legacyV3Raw = buildString {
            appendLine("v=3")
            appendLine("k.INTERACT_RETICLE=${KeyChord(KeyEvent.KEYCODE_T).serialize()}")
        }
        val migrated = InputConfig.parse(legacyV3Raw)
        assertEquals(
            listOf(KeyChord(KeyEvent.KEYCODE_T), KeyChord(KeyEvent.KEYCODE_DPAD_CENTER)),
            migrated.keyBindings[WorldAction.INTERACT_RETICLE],
        )

        // Custom v3 binding must be preserved across migration.
        val customV3Raw = buildString {
            appendLine("v=3")
            appendLine("k.INTERACT_RETICLE=${KeyChord(KeyEvent.KEYCODE_X).serialize()}")
        }
        val customMigrated = InputConfig.parse(customV3Raw)
        assertEquals(
            listOf(KeyChord(KeyEvent.KEYCODE_X)),
            customMigrated.keyBindings[WorldAction.INTERACT_RETICLE],
        )

        // Explicit v4 config with only T must not be overwritten.
        val explicitV4Raw = buildString {
            appendLine("v=${InputConfig.CURRENT_CONFIG_VERSION}")
            appendLine("k.INTERACT_RETICLE=${KeyChord(KeyEvent.KEYCODE_T).serialize()}")
        }
        val explicitV4 = InputConfig.parse(explicitV4Raw)
        assertEquals(
            listOf(KeyChord(KeyEvent.KEYCODE_T)),
            explicitV4.keyBindings[WorldAction.INTERACT_RETICLE],
        )
    }

    @Test
    fun switchingGamepadsPreservesHatDpadOnSecondControllerWhileSuppressingFirst() {
        val orbitPresetConfig = InputConfig.DEFAULT.withGamepadPreset(GamepadPreset.SL_CAMERA_ORBIT).copy(
            keyboardEnabled = false,
            gamepadEnabled = true,
        )
        val controller = WorldInputController(orbitPresetConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        // Controller A (deviceId = 7) emits digital D-pad left, recording KEYCODE_DPAD_LEFT for device 7.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.axes.value.lookYaw < -0.5f)
        assertEquals(7, controller.activeGamepadDeviceId.value)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // Lingering HAT packet on controller A remains suppressed.
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // Switching to controller B (deviceId = 11) with HAT-only D-pad must still drive camera orbit.
        assertTrue(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 11))
        assertTrue("Second controller HAT D-pad left must orbit camera left", controller.axes.value.lookYaw < -0.5f)
        assertEquals(11, controller.activeGamepadDeviceId.value)
        assertTrue(controller.dispatchMotionDirect(hatX = 0.0f, gamepadDeviceId = 11))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // Returning to controller A still preserves its own digital-seen suppression for lingering HAT packets.
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // clearHeld() clears per-device seen history so HAT works again on controller A after reset/disconnect.
        controller.clearHeld()
        assertTrue(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 7))
        assertTrue(controller.axes.value.lookYaw < -0.5f)
    }

    @Test
    fun switchingGamepadsPreservesAnalogL2R2TriggersOnSecondController() {
        val triggerActionConfig = InputConfig.DEFAULT
            .withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_L2, WorldAction.SIT_OR_STAND)
            .withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, WorldAction.TOGGLE_FLY)
        val controller = WorldInputController(triggerActionConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        val emittedActions = ArrayList<WorldAction>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val actionJob = scope.launch { controller.actions.collect { emittedActions += it } }
        try {
            // Controller A (deviceId = 7) emits digital L2 and R2 key events.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = true, isGamepad = true, gamepadDeviceId = 7))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_L2, down = false, isGamepad = true, gamepadDeviceId = 7))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 7))
            assertEquals(listOf(WorldAction.SIT_OR_STAND, WorldAction.TOGGLE_FLY), emittedActions)

            // Lingering analog L2/R2 packets on controller A must not re-fire discrete actions.
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.85f, rawRightTrigger = 0.85f, gamepadDeviceId = 7))
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, rawRightTrigger = 0.0f, gamepadDeviceId = 7))
            assertEquals(listOf(WorldAction.SIT_OR_STAND, WorldAction.TOGGLE_FLY), emittedActions)

            // Switching to controller B (deviceId = 11) with analog-only triggers must fire both actions.
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.85f, gamepadDeviceId = 11))
            assertTrue(controller.dispatchMotionDirect(rawLeftTrigger = 0.0f, gamepadDeviceId = 11))
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.85f, gamepadDeviceId = 11))
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f, gamepadDeviceId = 11))
            assertEquals(
                listOf(
                    WorldAction.SIT_OR_STAND,
                    WorldAction.TOGGLE_FLY,
                    WorldAction.SIT_OR_STAND,
                    WorldAction.TOGGLE_FLY,
                ),
                emittedActions,
            )
            assertEquals(11, controller.activeGamepadDeviceId.value)
        } finally {
            actionJob.cancel()
        }
    }

    @Test
    fun switchingGamepadsAllowsHatAndTriggerRebindCaptureOnSecondController() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = false

        // Controller A (deviceId = 7) records digital D-pad Up and R2 before rebind capture starts.
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 7))

        val captured = ArrayList<CapturedInput>()
        controller.captureListener = { captured += it }

        // Controller A's virtual HAT and analog R2 stay suppressed during capture.
        assertTrue(controller.dispatchMotionDirect(hatY = -1.0f, rawRightTrigger = 0.9f, gamepadDeviceId = 7))
        assertTrue(captured.isEmpty())

        // Controller B (deviceId = 11) can still capture HAT D-pad Up and analog R2.
        assertTrue(controller.dispatchMotionDirect(hatY = -1.0f, gamepadDeviceId = 11))
        assertTrue(controller.dispatchMotionDirect(hatY = 0.0f, gamepadDeviceId = 11))
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.9f, gamepadDeviceId = 11))
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.0f, gamepadDeviceId = 11))
        assertEquals(
            listOf(
                CapturedInput.Gamepad(KeyEvent.KEYCODE_DPAD_UP),
                CapturedInput.Gamepad(KeyEvent.KEYCODE_BUTTON_R2),
            ),
            captured,
        )
        assertEquals(11, controller.activeGamepadDeviceId.value)
    }

    @Test
    fun nullAndNonPositiveGamepadDeviceIdsShareFallbackSeenBucketWithoutBlockingPhysicalGamepad() {
        val orbitPresetConfig = InputConfig.DEFAULT.withGamepadPreset(GamepadPreset.SL_CAMERA_ORBIT).copy(
            keyboardEnabled = false,
            gamepadEnabled = true,
        )
        val controller = WorldInputController(orbitPresetConfig)
        controller.worldActive = true
        controller.viewportFocused = true

        // Synthetic digital D-pad left with null deviceId records into the fallback bucket.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true, gamepadDeviceId = null))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true, gamepadDeviceId = null))

        // Null and non-positive (0, -1) HAT events share that fallback bucket and remain suppressed.
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = null))
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 0))
        assertFalse(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = -1))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)

        // A distinct physical gamepad (deviceId = 9) is unaffected by the fallback bucket.
        assertTrue(controller.dispatchMotionDirect(hatX = -1.0f, gamepadDeviceId = 9))
        assertTrue(controller.axes.value.lookYaw < -0.5f)
    }

    @Test
    fun idleSecondaryGamepadNeutralMotionDoesNotClobberActiveGamepadAxesOrHolds() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        // Device A (deviceId = 7) holds deflected left stick, right stick, right trigger, and virtual HAT left.
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftY = -1.0f,
                rawRightX = 0.85f,
                rawRightTrigger = 0.85f,
                hatX = -1.0f,
                gamepadDeviceId = 7,
            ),
        )
        val activeAxesBefore = controller.axes.value
        assertTrue(activeAxesBefore.moveForward > 0.5f)
        assertTrue(activeAxesBefore.lookYaw > 0.4f)
        assertTrue(activeAxesBefore.zoomDelta > 0.4f)
        assertTrue(activeAxesBefore.rightTriggerPressed)
        assertTrue(activeAxesBefore.turnYaw > 0.5f)
        assertEquals(7, controller.activeGamepadDeviceId.value)

        // Idle secondary Device B (deviceId = 11) emits neutral ACTION_MOVE packets.
        assertFalse(controller.dispatchMotionDirect(gamepadDeviceId = 11))
        assertEquals(activeAxesBefore, controller.axes.value)
        assertEquals(7, controller.activeGamepadDeviceId.value)

        // Device A releasing its own stick, trigger, and HAT returns axes to zero cleanly.
        assertTrue(controller.dispatchMotionDirect(gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)

        // Switching to Device B with active deflection immediately takes control.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f, gamepadDeviceId = 11))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertEquals(11, controller.activeGamepadDeviceId.value)
    }

    @Test
    fun onHardwareDeviceRemovedScopesCleanupToDisconnectedController() {
        val connectedNames = mutableListOf("Pad A", "Pad B")
        val connectedIds = mutableListOf(7, 11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // Device A holds forward stick and digital D-pad left; Device B holds right stick look and digital R2.
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f, gamepadDeviceId = 7))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.dispatchMotionDirect(rawRightX = 0.9f, gamepadDeviceId = 11))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 11))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)
        assertTrue(controller.axes.value.rightTriggerPressed)

        // Disconnect Device B while Device A remains connected: only Device B's axes/holds clear.
        val _ = connectedNames.remove("Pad B")
        val _ = connectedIds.remove(11)
        controller.onHardwareDeviceRemoved(11)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertTrue("Device A moveForward must survive Device B disconnect", controller.axes.value.moveForward > 0.5f)
        assertTrue("Device A held turnYaw must survive Device B disconnect", controller.axes.value.turnYaw > 0.5f)

        // Disconnect final controller Device A: full reset clears remaining axes and active device ID.
        connectedNames.clear()
        connectedIds.clear()
        controller.onHardwareDeviceRemoved(7)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertNull(controller.activeGamepadDeviceId.value)
    }

    @Test
    fun automaticFlyAndTapTapHoldRunDefaultTrueAndRoundTrip() {
        val defaults = InputConfig.DEFAULT
        assertTrue(defaults.automaticFly)
        assertTrue(defaults.tapTapHoldRun)

        val disabled = defaults.copy(automaticFly = false, tapTapHoldRun = false)
        val parsedDisabled = InputConfig.parse(disabled.serialize())
        assertFalse(parsedDisabled.automaticFly)
        assertFalse(parsedDisabled.tapTapHoldRun)

        val legacyRaw = buildString {
            appendLine("v=4")
            appendLine("deadzone=0.18")
            appendLine("kb=true")
            appendLine("pad=true")
        }
        val parsedLegacy = InputConfig.parse(legacyRaw)
        assertTrue("Legacy configs without automaticFly should default to true", parsedLegacy.automaticFly)
        assertTrue("Legacy configs without tapTapHoldRun should default to true", parsedLegacy.tapTapHoldRun)
    }

    @Test
    fun doubleTapHoldForwardEngagesTransientSprintWithinWindowAndClearsOnReleaseOrReset() {
        var nowMs = 1_000L
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            clockMs = { nowMs },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // First press does not engage transient sprint (including OS key repeats while holding first tap).
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertFalse(controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, repeatCount = 1))
        assertFalse(controller.axes.value.transientSprint)

        // Release and press again within 400 ms latches transient sprint.
        nowMs += 80L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertFalse(controller.axes.value.transientSprint)

        nowMs += 150L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.transientSprint)

        // OS key repeats while held preserve transient sprint.
        nowMs += 50L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, repeatCount = 1))
        assertTrue(controller.axes.value.transientSprint)

        // Releasing forward clears transient sprint.
        nowMs += 50L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertFalse(controller.axes.value.transientSprint)

        // A second tap beyond the 400 ms window does not engage transient sprint.
        nowMs += 500L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse(controller.axes.value.transientSprint)
        nowMs += 50L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        nowMs += WorldInputController.TAP_TAP_HOLD_RUN_WINDOW_MS + 1L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse(controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))

        // Overlay open / text-input focus / clearHeld() clears pending tap timer so subsequent press does not sprint.
        nowMs += 1_000L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        val focusLease = controller.acquireTextInputFocus()
        focusLease.release()
        nowMs += 100L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse("Text focus transition must clear pending tap timer", controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))

        // Disabling tapTapHoldRun clears active sprint and prevents new double-tap sprints.
        nowMs += 1_000L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        nowMs += 100L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.transientSprint)

        controller.updateConfig(InputConfig.DEFAULT.copy(tapTapHoldRun = false))
        assertFalse(controller.axes.value.transientSprint)

        nowMs += 100L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        nowMs += 100L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse("Disabled tapTapHoldRun must not engage transientSprint", controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))

        // Intervening MOVE_BACKWARD clears pending forward tap timer so W -> S -> W within 400 ms does not sprint.
        controller.updateConfig(InputConfig.DEFAULT.copy(tapTapHoldRun = true))
        nowMs += 500L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        nowMs += 50L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_S, down = false))
        nowMs += 50L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertFalse("MOVE_BACKWARD must clear pending forward tap timer", controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))

        // Gamepad D-pad Up double-tap-hold also latches transientSprint when enabled.
        nowMs += 500L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
        assertFalse(controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true))
        nowMs += 200L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true))
        assertTrue("Gamepad D-pad Up double-tap-hold must latch transientSprint", controller.axes.value.transientSprint)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true))
        assertFalse(controller.axes.value.transientSprint)
    }

    @Test
    fun actionWheelResolveSliceIndexCoversAll8CompassDirectionsAndDeadzone() {
        val deadzone = 0.20f
        assertNull(WorldInputController.resolveActionWheelSliceIndex(0f, 0f, deadzone))
        assertNull(WorldInputController.resolveActionWheelSliceIndex(0.10f, -0.10f, deadzone))

        // 0 = North (0, -1), clockwise in 45° steps
        assertEquals(0, WorldInputController.resolveActionWheelSliceIndex(0f, -1f, deadzone))
        assertEquals(1, WorldInputController.resolveActionWheelSliceIndex(0.75f, -0.75f, deadzone))
        assertEquals(2, WorldInputController.resolveActionWheelSliceIndex(1f, 0f, deadzone))
        assertEquals(3, WorldInputController.resolveActionWheelSliceIndex(0.75f, 0.75f, deadzone))
        assertEquals(4, WorldInputController.resolveActionWheelSliceIndex(0f, 1f, deadzone))
        assertEquals(5, WorldInputController.resolveActionWheelSliceIndex(-0.75f, 0.75f, deadzone))
        assertEquals(6, WorldInputController.resolveActionWheelSliceIndex(-1f, 0f, deadzone))
        assertEquals(7, WorldInputController.resolveActionWheelSliceIndex(-0.75f, -0.75f, deadzone))
    }

    @Test
    fun actionWheelHoldModeOpensAimsConfirmsOnReleaseAndCancelsInDeadzone() {
        val config = InputConfig.DEFAULT.copy(
            actionWheelMode = ActionWheelActivationMode.HOLD,
            stickDeadzone = 0.20f,
        )
        val controller = WorldInputController(config)
        controller.worldActive = true
        controller.viewportFocused = true

        val events = mutableListOf<ActionWheelEvent>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.actionWheelEvents.collect { events += it } }
        try {
            // Hold Select opens the wheel
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = true, isGamepad = true))
            assertTrue(controller.actionWheelState.value.isOpen)
            assertNull(controller.actionWheelState.value.highlightedSliceIndex)

            // Aim East -> slice 2
            controller.applyAnalogAxes(lx = 0f, ly = 0f, rx = 0.9f, ry = 0f)
            assertEquals(2, controller.actionWheelState.value.highlightedSliceIndex)

            // Release Select while aiming East -> emits Confirm(sliceIndex = 2, fromHoldRelease = true)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = false, isGamepad = true))
            assertEquals(
                listOf(ActionWheelEvent.Confirm(categoryIndex = null, sliceIndex = 2, fromHoldRelease = true)),
                events,
            )

            // Close wheel, then reopen and release inside deadzone -> cancels without Confirm
            controller.closeActionWheel()
            events.clear()
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = true, isGamepad = true))
            controller.applyAnalogAxes(lx = 0f, ly = 0f, rx = 0.05f, ry = -0.05f)
            assertNull(controller.actionWheelState.value.highlightedSliceIndex)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = false, isGamepad = true))
            assertFalse(controller.actionWheelState.value.isOpen)
            assertEquals(listOf(ActionWheelEvent.Dismissed), events)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun negativeRestingTriggersDoNotHijackGamepadModalityOrTelemetry() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true
        controller.visualMapperActive = true

        assertFalse(
            "Negative resting triggers must return false from dispatchMotionDirect",
            controller.dispatchMotionDirect(
                rawLeftTrigger = -1.0f,
                rawRightTrigger = -1.0f,
                gamepadDeviceId = 17,
            ),
        )
        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertFalse(controller.hardwareActive.value)
        assertNull(controller.activeGamepadDeviceId.value)
        assertEquals(0f, controller.gamepadLive.value.leftTrigger, 1e-6f)
        assertEquals(0f, controller.gamepadLive.value.rightTrigger, 1e-6f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-6f)

        // Positive trigger pulls must still shape normally and activate gamepad modality.
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftTrigger = 0.75f,
                rawRightTrigger = 0.0f,
                gamepadDeviceId = 17,
            ),
        )
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertTrue(controller.hardwareActive.value)
        assertEquals(17, controller.activeGamepadDeviceId.value)
        val expectedLeftTrigger = InputConfig.shapeAxis(0.75f, InputConfig.DEFAULT.stickDeadzone)
        assertEquals(
            expectedLeftTrigger,
            controller.gamepadLive.value.leftTrigger,
            1e-5f,
        )
        assertEquals(0f, controller.gamepadLive.value.rightTrigger, 1e-6f)
        assertEquals(
            "Positive left trigger (L2 = ZOOM_OUT) should drive negative zoomDelta",
            -expectedLeftTrigger,
            controller.axes.value.zoomDelta,
            1e-5f,
        )
    }

    @Test
    fun nanAndNegativeTriggerAxesNormalizeBeforeShapingWhilePreservingStickAndPairedAxis() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true
        controller.visualMapperActive = true

        // NaN and negative resting values across AXIS_LTRIGGER/AXIS_BRAKE/AXIS_RTRIGGER/AXIS_GAS must stay idle.
        assertFalse(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 23,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_LTRIGGER -> Float.NaN
                        MotionEvent.AXIS_BRAKE -> -1.0f
                        MotionEvent.AXIS_RTRIGGER -> -0.5f
                        MotionEvent.AXIS_GAS -> Float.NaN
                        else -> 0f
                    }
                },
            ),
        )
        assertEquals(InputModality.TOUCH, controller.activeInputModality.value)
        assertNull(controller.activeGamepadDeviceId.value)
        assertEquals(0f, controller.gamepadLive.value.leftTrigger, 1e-6f)
        assertEquals(0f, controller.gamepadLive.value.rightTrigger, 1e-6f)

        // Valid stick movement alongside negative resting triggers activates gamepad mode while reporting 0f triggers.
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftY = -1.0f,
                rawLeftTrigger = -1.0f,
                rawRightTrigger = Float.NaN,
                gamepadDeviceId = 23,
            ),
        )
        assertEquals(InputModality.GAMEPAD, controller.activeInputModality.value)
        assertEquals(23, controller.activeGamepadDeviceId.value)
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertEquals(0f, controller.gamepadLive.value.leftTrigger, 1e-6f)
        assertEquals(0f, controller.gamepadLive.value.rightTrigger, 1e-6f)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-6f)

        // A NaN on one paired trigger axis must not poison a valid positive pull on the other axis.
        assertTrue(
            controller.dispatchGenericMotionEventDirect(
                source = InputDevice.SOURCE_JOYSTICK,
                action = MotionEvent.ACTION_MOVE,
                deviceId = 23,
                axisValue = { axis ->
                    when (axis) {
                        MotionEvent.AXIS_LTRIGGER -> 0.8f
                        MotionEvent.AXIS_BRAKE -> Float.NaN
                        MotionEvent.AXIS_RTRIGGER -> Float.NaN
                        MotionEvent.AXIS_GAS -> 0.0f
                        else -> 0f
                    }
                },
            ),
        )
        assertEquals(
            InputConfig.shapeAxis(0.8f, InputConfig.DEFAULT.stickDeadzone),
            controller.gamepadLive.value.leftTrigger,
            1e-5f,
        )
        assertEquals(0f, controller.gamepadLive.value.rightTrigger, 1e-6f)
    }

    @Test
    fun applyAnalogAxesClampsNegativeAndNanTriggersToZero() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        controller.applyAnalogAxes(lx = 0f, ly = 0f, lt = -0.8f, rt = Float.NaN)
        assertEquals(0f, controller.axes.value.zoomDelta, 1e-6f)

        // Subsequent idle motion event must see hasShapedAnalog() == false and return false.
        assertFalse(
            "Clamped triggers in applyAnalogAxes must not leave lingering shaped analog state",
            controller.dispatchMotionDirect(rawLeftTrigger = 0f, rawRightTrigger = 0f),
        )
    }

    @Test
    fun dualEventControllerRightTriggerPressedUsesRawThresholdAcrossDeadzones() {
        for (deadzone in listOf(0.15f, 0.30f)) {
            val controller = WorldInputController(InputConfig.DEFAULT.copy(stickDeadzone = deadzone))
            controller.worldActive = true
            controller.viewportFocused = true

            // Emit a digital R2 press+release first so virtual R2 axis holds are suppressed for device 7.
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = 7))
            assertTrue(controller.axes.value.rightTriggerPressed)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = 7))
            assertFalse(controller.axes.value.rightTriggerPressed)

            // Just below the 0.55f raw threshold: rightTriggerPressed remains false while analog zoom uses shaped output.
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.54f, gamepadDeviceId = 7))
            assertFalse("rawRightTrigger=0.54f must not set rightTriggerPressed (deadzone=$deadzone)", controller.axes.value.rightTriggerPressed)
            assertEquals(InputConfig.shapeAxis(0.54f, deadzone), controller.axes.value.zoomDelta, 1e-4f)

            // At 0.55f raw travel: rightTriggerPressed engages regardless of deadzone/quadratic shaping, while zoomDelta stays shaped.
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.55f, gamepadDeviceId = 7))
            assertTrue("rawRightTrigger=0.55f must set rightTriggerPressed (deadzone=$deadzone)", controller.axes.value.rightTriggerPressed)
            assertEquals(InputConfig.shapeAxis(0.55f, deadzone), controller.axes.value.zoomDelta, 1e-4f)

            // Releasing back below 0.55f clears rightTriggerPressed.
            assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.54f, gamepadDeviceId = 7))
            assertFalse(controller.axes.value.rightTriggerPressed)
        }
    }

    @Test
    fun actionWheelToggleModeSupportsDpadConfirmAndSubRingBackWithB() {
        val config = InputConfig.DEFAULT.copy(
            actionWheelMode = ActionWheelActivationMode.TOGGLE,
            stickDeadzone = 0.16f,
        )
        val controller = WorldInputController(config)
        controller.worldActive = true
        controller.viewportFocused = true

        val events = mutableListOf<ActionWheelEvent>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val job = scope.launch { controller.actionWheelEvents.collect { events += it } }
        try {
            // Tap Select opens wheel and stays open on key-up
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = false, isGamepad = true))
            assertTrue(controller.actionWheelState.value.isOpen)

            // D-pad steps highlight clockwise
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, isGamepad = true))
            assertEquals(0, controller.actionWheelState.value.highlightedSliceIndex)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, isGamepad = true))
            assertEquals(1, controller.actionWheelState.value.highlightedSliceIndex)

            // A confirms slice 1
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true))
            assertEquals(
                listOf(ActionWheelEvent.Confirm(categoryIndex = null, sliceIndex = 1, fromHoldRelease = false)),
                events,
            )

            // Enter sub-ring; first B backs out to top level, second B closes wheel
            controller.openActionWheelSubRing(categoryIndex = 1)
            assertTrue(controller.actionWheelState.value.isInSubRing)
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = false, isGamepad = true))
            assertTrue(controller.actionWheelState.value.isOpen)
            assertFalse(controller.actionWheelState.value.isInSubRing)

            events.clear()
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = true, isGamepad = true))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = false, isGamepad = true))
            assertFalse(controller.actionWheelState.value.isOpen)
            assertEquals(listOf(ActionWheelEvent.Dismissed), events)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun actionWheelOpenReleasesPreHeldGamepadButtonsDpadAndHatWithoutDismissingOnBRelease() {
        var nowMs = 1_000L
        val config = InputConfig.DEFAULT.copy(
            actionWheelMode = ActionWheelActivationMode.TOGGLE,
            tapTapHoldRun = true,
        )
        val controller = WorldInputController(initialConfig = config, clockMs = { nowMs })
        controller.worldActive = true
        controller.viewportFocused = true

        // 1. Pre-held BUTTON_A (JUMP_FLY_UP) released while Action Wheel is open
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        controller.openActionWheel()
        assertTrue(controller.actionWheelState.value.isOpen)
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.actionWheelState.value.isOpen)
        controller.closeActionWheel()

        // 2. Pre-held BUTTON_B (CROUCH_FLY_DOWN) released while Action Wheel is open must not dismiss wheel
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(-1f, controller.axes.value.moveUp, 1e-4f)
        controller.openActionWheel()
        assertEquals(-1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_B, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
        assertTrue("Releasing pre-held BUTTON_B must keep Action Wheel open", controller.actionWheelState.value.isOpen)
        controller.closeActionWheel()

        // 3. Pre-held digital DPAD_UP (double-tapped for sprint latch) & DPAD_LEFT released while wheel is open
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true, gamepadDeviceId = 7))
        nowMs += 100L
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(1f, controller.axes.value.turnYaw, 1e-4f)
        assertTrue(controller.axes.value.transientSprint)
        controller.openActionWheel()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_LEFT, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertFalse(controller.axes.value.transientSprint)
        assertTrue(controller.actionWheelState.value.isOpen)
        controller.closeActionWheel()

        // 4. Pre-held analog HAT D-pad released while Action Wheel is open (on fresh device without digital D-pad seen)
        assertTrue(controller.dispatchMotionDirect(hatX = 1f, hatY = -1f, gamepadDeviceId = 9))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(-1f, controller.axes.value.turnYaw, 1e-4f)
        controller.openActionWheel()
        assertTrue(controller.dispatchMotionDirect(hatX = 0f, hatY = 0f, gamepadDeviceId = 9))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertTrue(controller.actionWheelState.value.isOpen)
        controller.closeActionWheel()

        // 5. SL_CAMERA_ORBIT preset: pre-held D-pad orbit released while wheel is open
        controller.updateConfig(InputConfig.DEFAULT.withGamepadPreset(GamepadPreset.SL_CAMERA_ORBIT))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.axes.value.lookYaw > 0f)
        controller.openActionWheel()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_RIGHT, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue(controller.actionWheelState.value.isOpen)
    }

    @Test
    fun actionWheelOpenGamepadReleasePreservesConcurrentKeyboardAndSecondGamepadHolds() {
        val controller = WorldInputController(InputConfig.DEFAULT.copy(actionWheelMode = ActionWheelActivationMode.TOGGLE))
        controller.worldActive = true
        controller.viewportFocused = true

        // Concurrent keyboard W and gamepad 7 DPAD_UP both hold MOVE_FORWARD
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, isGamepad = false))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertEquals(1f, controller.axes.value.moveForward, 1e-4f)

        controller.openActionWheel()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_DPAD_UP, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals("Keyboard W hold must remain active after gamepad DPAD_UP release", 1f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, isGamepad = false))
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        controller.closeActionWheel()

        // Concurrent gamepad 7 and gamepad 11 BUTTON_A both hold JUMP_FLY_UP
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 11))
        assertEquals(1f, controller.axes.value.moveUp, 1e-4f)

        controller.openActionWheel()
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true, gamepadDeviceId = 7))
        assertEquals("Second gamepad BUTTON_A hold must remain active", 1f, controller.axes.value.moveUp, 1e-4f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = false, isGamepad = true, gamepadDeviceId = 11))
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
    }

    @Test
    fun rawRightTriggerThresholdRespectsMultiGamepadAggregationDisconnectAndGuards() {
        val connectedNames = mutableListOf("Pad A", "Pad B")
        val connectedIds = mutableListOf(7, 11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT.copy(stickDeadzone = 0.30f),
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // Suppress virtual R2 holds on both controllers to exercise the aggregated rawRightTrigger path.
        for (deviceId in listOf(7, 11)) {
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = true, isGamepad = true, gamepadDeviceId = deviceId))
            assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_R2, down = false, isGamepad = true, gamepadDeviceId = deviceId))
        }

        // Pad A at 0.45f and Pad B at 0.55f: max rawRightTrigger across devices sets rightTriggerPressed.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.45f, gamepadDeviceId = 7))
        assertFalse(controller.axes.value.rightTriggerPressed)
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.55f, gamepadDeviceId = 11))
        assertTrue(controller.axes.value.rightTriggerPressed)

        // Disconnecting Pad B clears its PerDeviceGamepadState so rawRightTrigger does not stay latched.
        val _ = connectedNames.remove("Pad B")
        val _ = connectedIds.remove(11)
        controller.onHardwareDeviceRemoved(11)
        assertFalse(controller.axes.value.rightTriggerPressed)

        // Pad A pulled to 0.55f engages rightTriggerPressed, but rebinding R2 or disabling gamepad clears it.
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.55f, gamepadDeviceId = 7))
        assertTrue(controller.axes.value.rightTriggerPressed)

        controller.updateConfig(
            InputConfig.DEFAULT.copy(stickDeadzone = 0.30f).withGamepadButtonMapped(KeyEvent.KEYCODE_BUTTON_R2, WorldAction.JUMP_FLY_UP),
        )
        assertFalse(controller.axes.value.rightTriggerPressed)

        controller.updateConfig(InputConfig.DEFAULT.copy(stickDeadzone = 0.30f))
        assertTrue(controller.dispatchMotionDirect(rawRightTrigger = 0.55f, gamepadDeviceId = 7))
        assertTrue(controller.axes.value.rightTriggerPressed)

        controller.updateConfig(InputConfig.DEFAULT.copy(stickDeadzone = 0.30f, gamepadEnabled = false))
        assertFalse(controller.axes.value.rightTriggerPressed)
    }

    @Test
    fun onHardwareDeviceRemovedReleasesDisconnectedKeyboardWhileKeepingGamepadActive() {
        val connectedNames = mutableListOf("Pad B")
        val connectedIds = mutableListOf(11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, keyboardDeviceId = 21))
        assertTrue(controller.dispatchMotionDirect(rawRightX = 0.9f, gamepadDeviceId = 11))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 11))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)
        assertTrue(controller.axes.value.moveUp > 0.5f)

        // Disconnecting keyboard A while gamepad B stays connected clears only keyboard A's held keys.
        controller.onHardwareDeviceRemoved(21)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertTrue("Gamepad B analog look must survive keyboard A disconnect", controller.axes.value.lookYaw > 0.5f)
        assertTrue("Gamepad B held button must survive keyboard A disconnect", controller.axes.value.moveUp > 0.5f)
        assertEquals(11, controller.activeGamepadDeviceId.value)
    }

    @Test
    fun onHardwareDeviceRemovedReleasesReconciledShiftChordFromRemovedKeyboard() {
        val connectedNames = mutableListOf("Pad B")
        val connectedIds = mutableListOf(11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // Same-keyboard Shift toggle: Shift+A (STRAFE_LEFT) -> release Shift -> reconciled to A (TURN_LEFT) on device 21.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true, keyboardDeviceId = 21))
        assertTrue(controller.axes.value.moveStrafe > 0.5f)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false, keyboardDeviceId = 21))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)

        controller.onHardwareDeviceRemoved(21)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)

        // Cross-keyboard Shift toggle: Shift+A on device 21, Shift toggled off from device 31 -> owner remains device 21.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_A, down = true, shift = true, keyboardDeviceId = 21))
        assertTrue(controller.axes.value.moveStrafe > 0.5f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_SHIFT_LEFT, down = false, shift = false, keyboardDeviceId = 31))
        assertEquals(0f, controller.axes.value.moveStrafe, 1e-4f)
        assertTrue(controller.axes.value.turnYaw > 0.5f)

        // Removing device 31 must not drop device 21's reconciled hold; removing device 21 releases it.
        controller.onHardwareDeviceRemoved(31)
        assertTrue("Reconciled hold owned by device 21 must survive device 31 removal", controller.axes.value.turnYaw > 0.5f)
        controller.onHardwareDeviceRemoved(21)
        assertEquals(0f, controller.axes.value.turnYaw, 1e-4f)
    }

    @Test
    fun onHardwareDeviceRemovedIgnoresUnrelatedDevicesForActiveKeyboard() {
        val connectedNames = mutableListOf("Pad C")
        val connectedIds = mutableListOf(11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // Keyboard A holds W; Keyboard B holds E and also presses/releases W.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, keyboardDeviceId = 21))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, keyboardDeviceId = 22))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_E, down = true, keyboardDeviceId = 22))
        assertTrue(controller.dispatchMotionDirect(rawRightX = 0.85f, gamepadDeviceId = 11))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveUp > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)

        // Releasing W on keyboard B must keep keyboard A's W held.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false, keyboardDeviceId = 22))
        assertTrue("Keyboard A W must remain held after keyboard B releases W", controller.axes.value.moveForward > 0.5f)

        // Removing an unrelated mouse (device 99) does not affect keyboard A, keyboard B, or gamepad C.
        controller.onHardwareDeviceRemoved(99)
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveUp > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)

        // Removing keyboard B clears only keyboard B's E.
        controller.onHardwareDeviceRemoved(22)
        assertEquals(0f, controller.axes.value.moveUp, 1e-4f)
        assertTrue("Keyboard A W must survive keyboard B disconnect", controller.axes.value.moveForward > 0.5f)

        // Removing the last connected gamepad C clears gamepad C without dropping keyboard A's held W.
        connectedNames.clear()
        connectedIds.clear()
        controller.onHardwareDeviceRemoved(11)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertTrue("Keyboard A W must survive last gamepad C disconnect", controller.axes.value.moveForward > 0.5f)

        // Removing an unrelated mouse while no gamepads are connected still keeps keyboard A's W held.
        controller.onHardwareDeviceRemoved(99)
        assertTrue("Keyboard A W must survive mouse disconnect with no gamepads", controller.axes.value.moveForward > 0.5f)

        // Finally removing keyboard A clears its held W.
        controller.onHardwareDeviceRemoved(21)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun onHardwareDeviceRemovedClearsCompositeDeviceGamepadAndKeyboardInSinglePass() = runTest {
        val connectedNames = mutableListOf("Composite Pad", "Pad B")
        val connectedIds = mutableListOf(15, 11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, keyboardDeviceId = 15))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true, gamepadDeviceId = 15))
        assertTrue(controller.dispatchMotionDirect(rawRightX = 0.9f, gamepadDeviceId = 15))
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveUp > 0.5f)
        assertTrue(controller.axes.value.lookYaw > 0.5f)

        val emissions = ArrayList<InputAxesState>()
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            controller.axes.collect { emissions += it }
        }
        try {
            emissions.clear()
            val _ = connectedNames.remove("Composite Pad")
            val _ = connectedIds.remove(15)
            controller.onHardwareDeviceRemoved(15)

            assertEquals("Composite device removal should emit a single recomputeAxes update", 1, emissions.size)
            val cleared = emissions.single()
            assertEquals(0f, cleared.moveForward, 1e-4f)
            assertEquals(0f, cleared.moveUp, 1e-4f)
            assertEquals(0f, cleared.lookYaw, 1e-4f)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun actionWheelKeepsLeftStickLocomotionActiveWhileSuppressingCameraLook() {
        val controller = WorldInputController(InputConfig.DEFAULT)
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = true, isGamepad = true))
        assertTrue(controller.actionWheelState.value.isOpen)
        assertFalse("Action Wheel must not mark overlayOpen=true", controller.overlayOpen)
        assertTrue("Action Wheel must preserve viewportFocused=true", controller.viewportFocused)

        // Move forward-right with left stick while aiming right stick at North slice
        controller.applyAnalogAxes(lx = 0.5f, ly = -1.0f, rx = 0.0f, ry = -0.95f)
        assertTrue("Left-stick forward locomotion must continue while wheel is open", controller.axes.value.moveForward > 0.5f)
        assertTrue("Left-stick strafe locomotion must continue while wheel is open", controller.axes.value.moveStrafe < -0.2f)
        assertEquals("Right-stick camera yaw must be suppressed while wheel is open", 0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals("Right-stick camera pitch must be suppressed while wheel is open", 0f, controller.axes.value.lookPitch, 1e-4f)
        assertEquals(0, controller.actionWheelState.value.highlightedSliceIndex)
    }

    @Test
    fun actionWheelDispatchMotionDirectPreservesRightStickHighlightAcrossLocomotionTriggersAndDeadzoneReturn() {
        val config = InputConfig.DEFAULT.copy(
            actionWheelMode = ActionWheelActivationMode.HOLD,
            stickDeadzone = 0.20f,
        )
        val controller = WorldInputController(config)
        controller.worldActive = true
        controller.viewportFocused = true

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_SELECT, down = true, isGamepad = true, gamepadDeviceId = 7))
        assertTrue(controller.actionWheelState.value.isOpen)

        // Move left stick while aiming right stick East (slice 2)
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftX = 0.5f,
                rawLeftY = -1.0f,
                rawRightX = 0.9f,
                rawRightY = 0f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(2, controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertTrue(controller.axes.value.moveStrafe < -0.2f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)

        // Trigger pull on the same motion dispatch preserves slice 2 while suppressing camera look
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftX = 0.5f,
                rawLeftY = -1.0f,
                rawRightX = 0.9f,
                rawRightY = 0f,
                rawLeftTrigger = 0.8f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(2, controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(controller.axes.value.zoomDelta < 0f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)

        // Returning right stick inside deadzone clears highlightedSliceIndex so hold-mode release cancels
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftX = 0.5f,
                rawLeftY = -1.0f,
                rawRightX = 0.05f,
                rawRightY = -0.05f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertNull(controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)
    }

    @Test
    fun actionWheelDispatchMotionDirectPreservesDpadHatHighlightAcrossCenteredRightStickAndTriggerEvents() {
        val config = InputConfig.DEFAULT.copy(
            actionWheelMode = ActionWheelActivationMode.TOGGLE,
            stickDeadzone = 0.20f,
        )
        val controller = WorldInputController(config)
        controller.worldActive = true
        controller.viewportFocused = true

        controller.openActionWheel()
        assertTrue(controller.actionWheelState.value.isOpen)

        // HAT right press with centered right stick must keep slice 0 highlighted on the same motion frame
        assertTrue(
            controller.dispatchMotionDirect(
                rawRightX = 0f,
                rawRightY = 0f,
                hatX = 1f,
                hatY = 0f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(0, controller.actionWheelState.value.highlightedSliceIndex)

        // Releasing HAT while moving left stick and pulling trigger preserves slice 0
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftX = 0.4f,
                rawLeftY = -0.9f,
                rawRightX = 0f,
                rawRightY = 0f,
                rawLeftTrigger = 0.7f,
                hatX = 0f,
                hatY = 0f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(0, controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(controller.axes.value.moveForward > 0.5f)
        assertEquals(0f, controller.axes.value.lookYaw, 1e-4f)
        assertEquals(0f, controller.axes.value.lookPitch, 1e-4f)

        // Step to slice 1 with HAT right, then move left stick on a controller without a right stick
        assertTrue(
            controller.dispatchMotionDirect(
                hatX = 1f,
                hatY = 0f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(1, controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(
            controller.dispatchMotionDirect(
                rawLeftX = -0.5f,
                rawLeftY = -0.8f,
                hasRightStick = false,
                gamepadDeviceId = 11,
            ),
        )
        assertEquals(1, controller.actionWheelState.value.highlightedSliceIndex)

        // Actively deflecting the right stick South (slice 4) takes over, and returning it to center clears it
        assertTrue(
            controller.dispatchMotionDirect(
                rawRightX = 0f,
                rawRightY = 0.9f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertEquals(4, controller.actionWheelState.value.highlightedSliceIndex)
        assertTrue(
            controller.dispatchMotionDirect(
                rawRightX = 0f,
                rawRightY = 0f,
                hasRightStick = true,
                gamepadDeviceId = 7,
            ),
        )
        assertNull(controller.actionWheelState.value.highlightedSliceIndex)
    }

    @Test
    fun inputConfigRoundTripsActionWheelModeSlotsAndMigratesV4SelectBinding() {
        val customSlots = listOf(
            ActionWheelCategory.AUDIO_MUTE,
            ActionWheelCategory.SIT_STAND,
            ActionWheelCategory.VOICE,
            ActionWheelCategory.QUICK_TOOLS,
            ActionWheelCategory.LANDMARKS,
            ActionWheelCategory.CAMERA_PRESETS,
            ActionWheelCategory.OUTFITS,
            ActionWheelCategory.GESTURES,
        )
        val original = InputConfig.DEFAULT
            .copy(actionWheelMode = ActionWheelActivationMode.TOGGLE)
            .withActionWheelSlots(customSlots)
        val parsed = InputConfig.parse(original.serialize())
        assertEquals(ActionWheelActivationMode.TOGGLE, parsed.actionWheelMode)
        assertEquals(customSlots, parsed.actionWheelSlots)

        // Legacy v4 config with TOGGLE_ZEN_HUD bound to SELECT and no OPEN_ACTION_WHEEL key
        val v4Serialized = """
            v=4
            g.TOGGLE_ZEN_HUD=${KeyEvent.KEYCODE_BUTTON_SELECT}
            g.OPEN_QUICK_MENU=${KeyEvent.KEYCODE_BUTTON_START}
        """.trimIndent()
        val migrated = InputConfig.parse(v4Serialized)
        assertEquals(KeyEvent.KEYCODE_BUTTON_SELECT, migrated.gamepadBindings[WorldAction.OPEN_ACTION_WHEEL])
        assertEquals(0, migrated.gamepadBindings[WorldAction.TOGGLE_ZEN_HUD])
        assertEquals(KeyEvent.KEYCODE_BUTTON_START, migrated.gamepadBindings[WorldAction.OPEN_QUICK_MENU])
    }

    @Test
    fun onHardwareDeviceRemovedClearsGestureHotkeysForRemovedKeyboardOnly() {
        val connectedNames = mutableListOf("Pad B")
        val connectedIds = mutableListOf(11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        val gesture = app.linkpoint.core.tools.ActiveGesture(
            itemId = java.util.UUID.randomUUID(),
            assetId = java.util.UUID.randomUUID(),
            name = "Wave",
            loaded = true,
            key = app.linkpoint.core.tools.GestureEngine.KEY_F2,
            mask = app.linkpoint.core.tools.GestureEngine.MASK_CONTROL,
        )
        var triggeredCount = 0

        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 21,
            ),
        )
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 22,
            ),
        )
        assertEquals(2, triggeredCount)

        // Removing keyboard 21 clears its tracked gesture hotkey without affecting keyboard 22.
        controller.onHardwareDeviceRemoved(21)

        assertFalse(
            "Repeat on disconnected keyboard 21 must not stay tracked",
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 1,
                ctrl = false,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 21,
            ),
        )
        assertFalse(
            "ACTION_UP on disconnected keyboard 21 must not stay tracked",
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                ctrl = false,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 21,
            ),
        )
        assertTrue(
            "Repeat on remaining keyboard 22 must still be consumed",
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 1,
                ctrl = false,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 22,
            ),
        )
        assertTrue(
            "ACTION_UP on remaining keyboard 22 must still be consumed",
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_UP,
                repeatCount = 0,
                ctrl = false,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredCount++ },
                keyboardDeviceId = 22,
            ),
        )
        assertEquals(2, triggeredCount)
    }

    @Test
    fun fallbackKeyboardDeviceKeySurvivesUnrelatedPhysicalDeviceRemoval() {
        val connectedNames = mutableListOf("Pad B")
        val connectedIds = mutableListOf(11)
        val controller = WorldInputController(
            initialConfig = InputConfig.DEFAULT,
            connectedGamepadsProvider = { connectedNames.toList() },
            connectedGamepadIdsProvider = { connectedIds.toList() },
        )
        controller.worldActive = true
        controller.viewportFocused = true

        // Virtual / non-positive device IDs normalize to the fallback key and survive unrelated physical disconnects.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true, keyboardDeviceId = -1))
        assertTrue(controller.axes.value.moveForward > 0.5f)

        controller.onHardwareDeviceRemoved(21)
        assertTrue("Fallback keyboard hold must survive unrelated physical device removal", controller.axes.value.moveForward > 0.5f)

        // Unknown-device removal (null) still clears fallback holds.
        controller.onHardwareDeviceRemoved(null)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
    }
}
