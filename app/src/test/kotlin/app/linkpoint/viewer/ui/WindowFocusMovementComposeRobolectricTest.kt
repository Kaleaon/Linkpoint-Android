package app.linkpoint.viewer.ui

import android.os.Build
import android.view.KeyEvent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.handleWindowFocusChanged
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.GamepadRumblePattern
import app.linkpoint.viewer.ui.components.HapticPrimitive
import app.linkpoint.viewer.ui.components.OneShotPulse
import app.linkpoint.viewer.ui.components.PrimitiveStep
import app.linkpoint.viewer.ui.components.WaveformPattern
import app.linkpoint.viewer.ui.components.WorldHapticBackend
import app.linkpoint.viewer.ui.components.WorldHapticEngine
import app.linkpoint.viewer.ui.components.WorldHapticEvent
import app.linkpoint.viewer.ui.components.WorldHapticSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral JVM + Robolectric Compose tests verifying that OS window focus loss clears active
 * touch joystick, keyboard, and simulator movement state while keeping background rendering active.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class WindowFocusMovementComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeWindowInfo(initialFocused: Boolean = true) : WindowInfo {
        var focusedState by mutableStateOf(initialFocused)
        override val isWindowFocused: Boolean
            get() = focusedState
    }

    private class MinimalHapticBackend : WorldHapticBackend {
        override val sdkInt: Int = Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        var phoneCancelCount: Int = 0

        override fun isSystemHapticsEnabled(): Boolean = true

        override fun hasPhoneVibrator(): Boolean = true

        override fun hasPhoneAmplitudeControl(): Boolean = true

        override fun arePhonePrimitivesSupported(primitives: List<HapticPrimitive>): Boolean = true

        override fun playPhoneComposition(steps: List<PrimitiveStep>): Boolean = true

        override fun playPhoneWaveform(pattern: WaveformPattern): Boolean = true

        override fun playPhoneOneShot(pulse: OneShotPulse): Boolean = true

        override fun cancelPhone() {
            phoneCancelCount++
        }

        override fun queryGamepadVibratorIds(deviceId: Int): IntArray = IntArray(0)

        override fun playGamepadRumble(
            deviceId: Int,
            vibratorIds: IntArray,
            rumble: GamepadRumblePattern,
        ): Boolean = false

        override fun cancelGamepad(deviceId: Int) = Unit
    }

    @Test
    fun handleWindowFocusChangedClearsInputCancelsHapticsReleasesPointerCaptureAndHaltsMovement() {
        val controller = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
        }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue("Expected forward axis active while W is held", controller.axes.value.moveForward > 0f)

        val hapticBackend = MinimalHapticBackend()
        val haptics = WorldHapticEngine(
            backend = hapticBackend,
            settingsProvider = { WorldHapticSettings() },
        )
        val _ = haptics.dispatch(WorldHapticEvent.FlightLanding)

        var pointerCaptureReleases = 0
        var haltMovementCalls = 0

        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = controller,
            worldHaptics = haptics,
            releasePointerCapture = { pointerCaptureReleases++ },
            haltMovement = { haltMovementCalls++ },
        )

        assertFalse("windowHasFocus must become false on focus loss", controller.windowHasFocus.value)
        assertEquals("Held forward axis must clear on focus loss", 0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals("Active haptics must be cancelled on focus loss", 1, hapticBackend.phoneCancelCount)
        assertEquals("Pointer capture must be released on focus loss", 1, pointerCaptureReleases)
        assertEquals("Simulator movement halt callback must run on focus loss", 1, haltMovementCalls)

        // Regaining focus must not re-invoke haltMovement or replay stale held keys.
        handleWindowFocusChanged(
            hasFocus = true,
            worldInput = controller,
            worldHaptics = haptics,
            releasePointerCapture = { pointerCaptureReleases++ },
            haltMovement = { haltMovementCalls++ },
        )

        assertTrue("windowHasFocus must restore to true on focus gain", controller.windowHasFocus.value)
        assertEquals("Forward axis must remain zero on focus gain", 0f, controller.axes.value.moveForward, 1e-4f)
        assertEquals("Pointer capture release must not run on focus gain", 1, pointerCaptureReleases)
        assertEquals("Simulator movement halt callback must not run on focus gain", 1, haltMovementCalls)
    }

    @Test
    fun virtualTouchJoystickResetsHeldKeysAndRunDetentOnWindowFocusLossAndDoesNotReplayOnRegain() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val neutralDesc = app.getString(R.string.world_touch_joystick_state_neutral)
        val runningDesc = app.getString(R.string.world_touch_joystick_state_running)
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        val emittedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = { emittedStates += it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.assertIsFocused()

        // Enter D-pad capture mode, then hold Shift + Up without releasing (simulating missed KeyUp when an overlay appears).
        val _ = joystick.performKeyInput {
            pressKey(Key.DirectionCenter)
            keyDown(Key.ShiftLeft)
            keyDown(Key.DirectionUp)
        }
        composeRule.waitForIdle()

        val activeState = emittedStates.last()
        assertTrue("Joystick must become active on directional key press", activeState.active)
        assertEquals(1, activeState.forwardDir)
        assertTrue("Shift + Up must engage run detent", activeState.runDetent)
        val _ = joystick.assert(
            SemanticsMatcher("stateDescription contains $runningDesc") { node ->
                val stateDesc = node.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }
                stateDesc != null && stateDesc.contains(runningDesc)
            },
        )

        // Drop OS window focus while Compose node focus remains unchanged.
        fakeWindowInfo.focusedState = false
        composeRule.waitForIdle()

        assertEquals(
            "Losing window focus must emit TouchJoystickState.NEUTRAL",
            TouchJoystickState.NEUTRAL,
            emittedStates.last(),
        )
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))
        val emissionsAfterLoss = emittedStates.size

        // Regain OS window focus: must not replay stale directional input.
        fakeWindowInfo.focusedState = true
        composeRule.waitForIdle()

        assertEquals(
            "Regaining window focus must not emit stale movement states",
            emissionsAfterLoss,
            emittedStates.size,
        )
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())

        // Fresh press of DirectionRight (after re-entering capture mode) must NOT include stale DirectionUp from before focus loss.
        val _ = joystick.performKeyInput {
            keyUp(Key.ShiftLeft)
            pressKey(Key.DirectionCenter)
            keyDown(Key.DirectionRight)
        }
        composeRule.waitForIdle()

        val freshState = emittedStates.last()
        assertTrue("Fresh press after focus regain must resume movement", freshState.active)
        assertEquals("Stale DirectionUp must not linger in pressedDirections", 0, freshState.forwardDir)
        assertTrue("Fresh DirectionRight must turn right (negative turnRate)", freshState.turnRate < 0f)
    }

    @Test
    fun worldInputGateHaltsOnWindowFocusLossWhilePreservingRenderVisibility() {
        assertTrue(shouldDispatchWorldInput(isWorldResumed = true, isWindowFocused = true))
        assertTrue(shouldDispatchWorldInput(isWorldResumed = true, isWindowFocused = true, overlaySuppressed = false))
        assertFalse(shouldDispatchWorldInput(isWorldResumed = true, isWindowFocused = true, overlaySuppressed = true))
        assertFalse(shouldDispatchWorldInput(isWorldResumed = true, isWindowFocused = false))
        assertFalse(shouldDispatchWorldInput(isWorldResumed = false, isWindowFocused = true))
        assertFalse(shouldDispatchWorldInput(isWorldResumed = false, isWindowFocused = false))

        // Under translucent overlay or multi-resume split-screen focus loss, lifecycle stays RESUMED
        // so viewport rendering stays active even though world input dispatch is gated off.
        assertTrue(
            "3D viewport must continue rendering while RESUMED even when window focus is lost",
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = true,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )
    }

    @Test
    fun worldMovementDispatchLoopHaltsAndStopsSetMovementOnWindowFocusLossAndStaysIdleOnRegain() {
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        var isLifecycleResumed by mutableStateOf(true)
        var touchJoystickState by mutableStateOf(TouchJoystickState.NEUTRAL)
        var haltCalls = 0
        val dispatchedForwards = mutableListOf<Int>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                    val windowInfo = LocalWindowInfo.current
                    val isWorldResumed = isLifecycleResumed
                    val isWorldInputActive = shouldDispatchWorldInput(
                        isWorldResumed = isWorldResumed,
                        isWindowFocused = windowInfo.isWindowFocused,
                    )

                    LaunchedEffect(isWorldInputActive) {
                        if (!isWorldInputActive) {
                            touchJoystickState = TouchJoystickState.NEUTRAL
                            haltCalls++
                            return@LaunchedEffect
                        }
                        while (true) {
                            val stick = touchJoystickState
                            if (stick.active && stick.forwardDir != 0) {
                                dispatchedForwards += stick.forwardDir
                            }
                            delay(16L)
                        }
                    }

                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = { touchJoystickState = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.performKeyInput {
            pressKey(Key.DirectionCenter)
            keyDown(Key.DirectionUp)
        }
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()

        assertTrue("Expected setMovement forward dispatches while focused", dispatchedForwards.isNotEmpty())
        assertTrue(dispatchedForwards.all { it == 1 })
        assertEquals(0, haltCalls)

        // Drop window focus while activity stays RESUMED.
        fakeWindowInfo.focusedState = false
        composeRule.waitForIdle()

        assertEquals("haltWorldInputs must run immediately on window focus loss", 1, haltCalls)
        assertEquals(TouchJoystickState.NEUTRAL, touchJoystickState)
        val dispatchesAtFocusLoss = dispatchedForwards.size

        // Advance time while unfocused: zero movement dispatches may occur.
        composeRule.mainClock.advanceTimeBy(256L)
        composeRule.waitForIdle()
        assertEquals(
            "No setMovement calls may fire while window is unfocused",
            dispatchesAtFocusLoss,
            dispatchedForwards.size,
        )

        // Regain focus: avatar stays stationary until a fresh input occurs.
        fakeWindowInfo.focusedState = true
        composeRule.mainClock.advanceTimeBy(256L)
        composeRule.waitForIdle()
        assertEquals(
            "Regaining focus must not replay stale movement",
            dispatchesAtFocusLoss,
            dispatchedForwards.size,
        )

        // Fresh key press resumes movement normally after re-entering capture mode.
        val _ = joystick.performKeyInput {
            pressKey(Key.DirectionCenter)
            keyDown(Key.DirectionDown)
        }
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()
        assertTrue("Fresh press after focus regain must dispatch movement", dispatchedForwards.size > dispatchesAtFocusLoss)
        assertEquals(-1, dispatchedForwards.last())
    }

    @Test
    fun overlayOpenClearsTouchJoystickStepJobsFireStateCallsHaltMovementAndBlocksInputUntilClose() {
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        var anyOverlayOpen by mutableStateOf(false)
        var touchJoystickState by mutableStateOf(TouchJoystickState.NEUTRAL)
        var touchFirePressed by mutableStateOf(false)
        var stepFwd by mutableIntStateOf(0)
        var stepStrafe by mutableIntStateOf(0)
        var stepTurn by mutableIntStateOf(0)
        var stepUp by mutableIntStateOf(0)
        var fwdStepJob: Job? = null
        var strafeStepJob: Job? = null
        var turnStepJob: Job? = null
        var upStepJob: Job? = null
        var haltCalls = 0
        val dispatchedMoves = mutableListOf<Pair<Int, Boolean>>()
        val forcedYawFlow = MutableSharedFlow<Float>(extraBufferCapacity = 4)
        val cameraRig = CameraRig()
        var syncedHudCount by mutableIntStateOf(0)
        var triggerStepJobs: (() -> Unit)? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                    val scope = rememberCoroutineScope()
                    val isWorldResumed = true
                    val isWorldInputActive = shouldDispatchWorldInput(
                        isWorldResumed = isWorldResumed,
                        isWindowFocused = LocalWindowInfo.current.isWindowFocused,
                        overlaySuppressed = anyOverlayOpen,
                    )

                    triggerStepJobs = {
                        stepFwd = 1
                        stepStrafe = 1
                        stepTurn = -1
                        stepUp = 1
                        fwdStepJob = scope.launch {
                            delay(5_000L)
                            stepFwd = 0
                        }
                        strafeStepJob = scope.launch {
                            delay(5_000L)
                            stepStrafe = 0
                        }
                        turnStepJob = scope.launch {
                            delay(5_000L)
                            stepTurn = 0
                        }
                        upStepJob = scope.launch {
                            delay(5_000L)
                            stepUp = 0
                        }
                    }

                    // Mirrors LaunchedEffect(isWorldResumed, renderer) for non-input forced-yaw & 10 Hz HUD sync.
                    LaunchedEffect(isWorldResumed) {
                        launch {
                            forcedYawFlow.collect { forcedYaw ->
                                cameraRig.applyForcedAvatarYaw(CameraRig.wrapAngle(forcedYaw))
                            }
                        }
                        while (true) {
                            syncedHudCount++
                            delay(96L)
                        }
                    }

                    // Mirrors LaunchedEffect(isWorldInputActive, renderer) for 60 Hz movement dispatch + haltWorldInputs().
                    LaunchedEffect(isWorldInputActive) {
                        if (!isWorldInputActive) {
                            fwdStepJob?.cancel()
                            fwdStepJob = null
                            strafeStepJob?.cancel()
                            strafeStepJob = null
                            turnStepJob?.cancel()
                            turnStepJob = null
                            upStepJob?.cancel()
                            upStepJob = null
                            stepFwd = 0
                            stepStrafe = 0
                            stepTurn = 0
                            stepUp = 0
                            touchFirePressed = false
                            touchJoystickState = TouchJoystickState.NEUTRAL
                            haltCalls++
                            return@LaunchedEffect
                        }
                        while (true) {
                            val stick = touchJoystickState
                            val fwd = if (stick.active && stick.forwardDir != 0) stick.forwardDir else stepFwd
                            if (fwd != 0 || touchFirePressed) {
                                dispatchedMoves += fwd to touchFirePressed
                            }
                            delay(16L)
                        }
                    }

                    Column {
                        VirtualTouchJoystick(
                            horizontalMode = JoystickHorizontalMode.TURN,
                            onStateChanged = { touchJoystickState = it },
                            inputEnabled = !anyOverlayOpen,
                        )
                        ContextualFireButton(
                            pressed = touchFirePressed,
                            onPressedChanged = { touchFirePressed = it },
                            enabled = !anyOverlayOpen,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Start active joystick input, active step pulse jobs, and active fire press.
        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val fireButton = composeRule.onNodeWithTag("world_fire_button")
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.performKeyInput {
            pressKey(Key.DirectionCenter)
            keyDown(Key.DirectionUp)
        }
        composeRule.runOnIdle {
            triggerStepJobs?.invoke()
            touchFirePressed = true
        }
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()

        assertTrue("Expected movement dispatches while overlay is closed", dispatchedMoves.isNotEmpty())
        assertTrue("Expected active joystick state before overlay opens", touchJoystickState.active)
        assertTrue("Expected active fire state before overlay opens", touchFirePressed)
        assertEquals(0, haltCalls)

        // Open an in-window overlay while window focus and lifecycle remain resumed.
        anyOverlayOpen = true
        composeRule.waitForIdle()

        assertEquals("haltWorldInputs must run immediately when anyOverlayOpen becomes true", 1, haltCalls)
        assertEquals("touchJoystickState must reset to NEUTRAL", TouchJoystickState.NEUTRAL, touchJoystickState)
        assertFalse("touchFirePressed must clear when overlay opens", touchFirePressed)
        assertEquals("stepFwd must reset to 0", 0, stepFwd)
        assertEquals("stepStrafe must reset to 0", 0, stepStrafe)
        assertEquals("stepTurn must reset to 0", 0, stepTurn)
        assertEquals("stepUp must reset to 0", 0, stepUp)
        assertEquals(null, fwdStepJob)
        assertEquals(null, strafeStepJob)
        assertEquals(null, turnStepJob)
        assertEquals(null, upStepJob)

        val movesAtOverlayOpen = dispatchedMoves.size
        val hudSyncsAtOverlayOpen = syncedHudCount

        // Touching the disabled joystick and fire button behind a non-fullscreen overlay must emit zero movement or fire updates.
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
            up()
        }
        val _ = fireButton.performClick()
        // Forced yaw event during teleport overlay must still apply to CameraRig, and 10 Hz HUD sync must keep running.
        assertTrue(forcedYawFlow.tryEmit(1.25f))
        composeRule.mainClock.advanceTimeBy(256L)
        composeRule.waitForIdle()

        assertEquals("Zero movement dispatches may occur while overlay is open", movesAtOverlayOpen, dispatchedMoves.size)
        assertEquals("Disabled joystick must stay NEUTRAL on touch", TouchJoystickState.NEUTRAL, touchJoystickState)
        assertFalse("Disabled fire button must not activate while overlay is open", touchFirePressed)
        assertTrue("10 Hz HUD sync must keep running while overlay is open", syncedHudCount > hudSyncsAtOverlayOpen)
        assertEquals(
            "forcedYawEvents must still update CameraRig while teleport/overlay is open",
            1.25f,
            cameraRig.yaw,
            0.01f,
        )

        // Closing the overlay must not replay stale movement until a fresh input starts.
        anyOverlayOpen = false
        composeRule.mainClock.advanceTimeBy(128L)
        composeRule.waitForIdle()
        assertEquals("Closing overlay must not replay stale movement", movesAtOverlayOpen, dispatchedMoves.size)

        // Fresh input resumes movement normally after re-entering capture mode.
        val _ = joystick.requestFocus()
        composeRule.waitForIdle()
        val _ = joystick.performKeyInput {
            pressKey(Key.DirectionCenter)
            keyDown(Key.DirectionDown)
        }
        composeRule.mainClock.advanceTimeBy(64L)
        composeRule.waitForIdle()
        assertTrue("Fresh input after overlay closes must dispatch movement", dispatchedMoves.size > movesAtOverlayOpen)
        assertEquals(-1, dispatchedMoves.last().first)
    }
}
