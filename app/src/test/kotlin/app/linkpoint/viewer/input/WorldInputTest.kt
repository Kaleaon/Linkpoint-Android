package app.linkpoint.viewer.input

import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.hypot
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
        val src = worldScreenFile.readText()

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
}
