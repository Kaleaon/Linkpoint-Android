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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.handleWindowFocusChanged
import app.linkpoint.viewer.input.CapturedInput
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldAction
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
import java.util.UUID
import app.linkpoint.feature.worldtools.R as WorldToolsR

/**
 * Behavioral JVM + Robolectric Compose tests verifying that OS window focus loss clears active
 * touch joystick, keyboard, and simulator movement state while keeping background rendering active.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class WindowFocusMovementComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val neutralDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_neutral)
        val runningDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_running)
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
    fun virtualTouchJoystickCancelsHeldTouchDragOnWindowFocusLossIgnoresUnfocusedMovesAndDoesNotReplayOnRegain() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val neutralDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_neutral)
        val runningDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_running)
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
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
        }
        composeRule.waitForIdle()

        val draggedState = emittedStates.last()
        assertTrue("Active touch drag must emit active movement state", draggedState.active)
        assertEquals("Upward touch drag must move forward", 1, draggedState.forwardDir)
        assertTrue("40px upward drag must engage run detent", draggedState.runDetent)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, runningDesc))

        // Drop OS window focus while finger remains held down.
        fakeWindowInfo.focusedState = false
        composeRule.waitForIdle()

        assertEquals(
            "Losing window focus during a touch drag must emit TouchJoystickState.NEUTRAL immediately",
            TouchJoystickState.NEUTRAL,
            emittedStates.last(),
        )
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))
        val emissionsAfterLoss = emittedStates.size

        // Continued finger movement while unfocused must not emit any movement state.
        val _ = joystick.performTouchInput {
            moveBy(Offset(0f, -20f))
            moveBy(Offset(15f, -10f))
        }
        composeRule.waitForIdle()

        assertEquals(
            "Moving held finger while unfocused must emit zero movement states",
            emissionsAfterLoss,
            emittedStates.size,
        )
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))

        // Regain OS window focus while the same finger is still held and moves: must not replay movement.
        fakeWindowInfo.focusedState = true
        composeRule.waitForIdle()
        val _ = joystick.performTouchInput {
            moveBy(Offset(0f, -15f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Regaining focus with the same held finger must not emit active movement states",
            emissionsAfterLoss,
            emittedStates.size,
        )
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))

        // A fresh touch gesture after lifting must resume movement normally.
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, 40f))
        }
        composeRule.waitForIdle()

        val freshState = emittedStates.last()
        assertTrue("Fresh touch drag after focus regain must emit active state", freshState.active)
        assertEquals("Downward fresh drag must move backward", -1, freshState.forwardDir)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, runningDesc))

        val _ = joystick.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
    }

    @Test
    fun virtualTouchJoystickCancelsHeldTouchDragOnTransientInputEnabledToggleAndPreventsUnpressedEmissions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val neutralDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_neutral)
        val runningDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_running)
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        var inputEnabled by mutableStateOf(true)
        val emittedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = { emittedStates += it },
                        inputEnabled = inputEnabled,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
        }
        composeRule.waitForIdle()

        assertTrue("Active touch drag must emit active movement state", emittedStates.last().active)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, runningDesc))

        // Transiently disable inputEnabled while finger stays down.
        inputEnabled = false
        composeRule.waitForIdle()

        assertEquals(
            "Disabling inputEnabled during a touch drag must emit TouchJoystickState.NEUTRAL",
            TouchJoystickState.NEUTRAL,
            emittedStates.last(),
        )
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))
        val emissionsAfterDisable = emittedStates.size

        // Re-enable inputEnabled while the same finger is still down and continues dragging.
        inputEnabled = true
        composeRule.waitForIdle()
        val _ = joystick.performTouchInput {
            moveBy(Offset(0f, -20f))
            moveBy(Offset(10f, -10f))
            up()
        }
        composeRule.waitForIdle()

        assertEquals(
            "Continued movement after transient inputEnabled toggle must not emit active states with isPressed == false",
            emissionsAfterDisable,
            emittedStates.size,
        )
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, neutralDesc))

        // Fresh touch after lifting works normally.
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(0f, -40f))
        }
        composeRule.waitForIdle()
        assertTrue("Fresh touch after transient inputEnabled toggle must become active", emittedStates.last().active)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, runningDesc))

        val _ = joystick.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
    }

    @Test
    fun virtualTouchJoystickReEmitsUpdatedHorizontalModeDuringFocusedEnabledDragWithoutCancellingTouch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val activeDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_active)
        val runningDesc = app.getString(WorldToolsR.string.world_touch_joystick_state_running)
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        var horizontalMode by mutableStateOf(JoystickHorizontalMode.TURN)
        val emittedStates = mutableListOf<TouchJoystickState>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                    VirtualTouchJoystick(
                        horizontalMode = horizontalMode,
                        onStateChanged = { emittedStates += it },
                        inputEnabled = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val joystick = composeRule.onNodeWithTag("world_touch_joystick")
        val _ = joystick.performTouchInput {
            down(center)
            moveBy(Offset(40f, 0f))
        }
        composeRule.waitForIdle()

        val turnState = emittedStates.last()
        assertTrue("Horizontal drag in TURN mode must be active", turnState.active)
        assertTrue("Rightward drag in TURN mode must emit negative turnRate", turnState.turnRate < 0f)
        assertEquals("TURN mode must emit zero strafeDir", 0, turnState.strafeDir)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, activeDesc))

        val emissionsBeforeSwitch = emittedStates.size

        // Switch horizontalMode mid-drag while window focus and inputEnabled stay true.
        horizontalMode = JoystickHorizontalMode.STRAFE
        composeRule.waitForIdle()

        assertTrue(
            "Switching horizontalMode mid-drag must re-emit updated state",
            emittedStates.size > emissionsBeforeSwitch,
        )
        val switchedStates = emittedStates.subList(emissionsBeforeSwitch, emittedStates.size)
        assertFalse(
            "Mid-drag horizontalMode switch must not cancel touch or emit NEUTRAL",
            switchedStates.any { !it.active },
        )
        val strafeState = emittedStates.last()
        assertTrue("Re-emitted state after STRAFE switch must stay active", strafeState.active)
        assertEquals("Rightward drag in STRAFE mode must emit negative strafeDir", -1, strafeState.strafeDir)
        assertEquals("STRAFE mode must emit zero turnRate", 0f, strafeState.turnRate, 1e-4f)
        val _ = joystick.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, runningDesc))

        // Continued drag of the same finger stays alive and emits STRAFE state.
        val _ = joystick.performTouchInput {
            moveBy(Offset(-80f, 0f))
        }
        composeRule.waitForIdle()

        val continuedState = emittedStates.last()
        assertTrue("Continued drag after mode switch must remain active", continuedState.active)
        assertEquals("Leftward drag in STRAFE mode must emit positive strafeDir", 1, continuedState.strafeDir)
        assertEquals(0f, continuedState.turnRate, 1e-4f)

        val _ = joystick.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(TouchJoystickState.NEUTRAL, emittedStates.last())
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
        // or moves to STARTED (paused, still visible) so viewport rendering stays active even though
        // world input dispatch is gated off.
        assertTrue(
            "3D viewport must continue rendering while RESUMED even when window focus is lost",
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = true,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )
        assertTrue(
            "3D viewport must continue rendering while STARTED (paused, still visible) outside PiP",
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = true,
                isInPictureInPictureMode = false,
            ),
        )
        assertFalse(
            "3D viewport must stop rendering once the activity reaches STOPPED",
            PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = true,
                isResumed = false,
                isStarted = false,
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

    @Test
    fun unfocusedWindowRejectsAllHardwareWorldInputsPreservesSettingsCaptureAndResumesOnFocusGain() {
        val controller = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }
        val hapticBackend = MinimalHapticBackend()
        val haptics = WorldHapticEngine(
            backend = hapticBackend,
            settingsProvider = { WorldHapticSettings() },
        )
        val gesture = ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Wave",
            loaded = true,
            key = GestureEngine.KEY_F2,
            mask = GestureEngine.MASK_CONTROL,
        )

        val collectedActions = mutableListOf<WorldAction>()
        val collectedPulses = mutableListOf<WorldAction>()
        val collectedScrolls = mutableListOf<Float>()
        var escapeRequestCount = 0

        composeRule.setContent {
            LaunchedEffect(controller) {
                launch { controller.actions.collect { collectedActions += it } }
                launch { controller.movementPulses.collect { collectedPulses += it } }
                launch { controller.mouseScrollZoom.collect { collectedScrolls += it } }
                launch { controller.viewportFocusEscapeRequests.collect { escapeRequestCount++ } }
            }
        }
        composeRule.waitForIdle()

        // Hold forward before focus loss.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue("Expected forward axis active while W is held", controller.axes.value.moveForward > 0f)
        composeRule.waitForIdle()
        assertEquals(listOf(WorldAction.MOVE_FORWARD), collectedPulses)

        // Lose OS window focus.
        handleWindowFocusChanged(
            hasFocus = false,
            worldInput = controller,
            worldHaptics = haptics,
            releasePointerCapture = {},
            haltMovement = {},
        )
        assertFalse(controller.windowHasFocus.value)
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)

        collectedActions.clear()
        collectedPulses.clear()
        collectedScrolls.clear()
        escapeRequestCount = 0
        val triggeredGestures = mutableListOf<ActiveGesture>()

        // Every hardware world input path must return false, leave axes zero, and emit nothing while unfocused.
        assertFalse(
            "Keyboard movement press must be rejected while window is unfocused",
            controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true),
        )
        assertFalse(
            "Keyboard discrete action press must be rejected while window is unfocused",
            controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true),
        )
        assertFalse(
            "Gamepad button press must be rejected while window is unfocused",
            controller.dispatchKeyDirect(KeyEvent.KEYCODE_BUTTON_A, down = true, isGamepad = true),
        )
        assertFalse(
            "Keypad viewport escape press must be rejected while window is unfocused",
            controller.dispatchKeyDirect(KeyEvent.KEYCODE_MENU, down = true),
        )
        assertFalse(
            "Gamepad analog/HAT/trigger motion must be rejected while window is unfocused",
            controller.dispatchMotionDirect(
                rawLeftX = 0.8f,
                rawLeftY = -1.0f,
                rawRightX = 0.7f,
                rawRightY = -0.6f,
                rawLeftTrigger = 0.9f,
                rawRightTrigger = 0.9f,
                hatY = -1.0f,
            ),
        )
        assertFalse(
            "Gesture hotkey must be rejected while window is unfocused",
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredGestures += it },
            ),
        )
        assertFalse(
            "Mouse scroll zoom must be rejected while window is unfocused",
            controller.dispatchMouseScrollDirect(1.0f),
        )

        composeRule.waitForIdle()
        val axesWhileUnfocused = controller.axes.value
        assertEquals(0f, axesWhileUnfocused.moveForward, 1e-4f)
        assertEquals(0f, axesWhileUnfocused.moveStrafe, 1e-4f)
        assertEquals(0f, axesWhileUnfocused.turnYaw, 1e-4f)
        assertEquals(0f, axesWhileUnfocused.lookYaw, 1e-4f)
        assertEquals(0f, axesWhileUnfocused.lookPitch, 1e-4f)
        assertEquals(0f, axesWhileUnfocused.zoomDelta, 1e-4f)
        assertTrue("No discrete actions may emit while unfocused", collectedActions.isEmpty())
        assertTrue("No movement pulses may emit while unfocused", collectedPulses.isEmpty())
        assertTrue("No mouse scroll zoom may emit while unfocused", collectedScrolls.isEmpty())
        assertEquals("No viewport focus escape requests may emit while unfocused", 0, escapeRequestCount)
        assertTrue("No gesture hotkeys may trigger while unfocused", triggeredGestures.isEmpty())

        // Settings visual controller mapper and key-rebind capture remain intact when world is inactive.
        controller.worldActive = false
        controller.visualMapperActive = true
        assertFalse(controller.dispatchMotionDirect(rawLeftX = 0.9f, rawLeftY = -0.5f))
        assertTrue("Visual mapper live stick X must still update", controller.gamepadLive.value.leftStickX > 0.5f)
        val captured = mutableListOf<CapturedInput>()
        controller.captureListener = { captured += it }
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_J, down = true))
        assertEquals(1, captured.size)
        controller.captureListener = null
        controller.visualMapperActive = false
        controller.worldActive = true

        // Regain OS window focus: cleared inputs must not replay, and fresh inputs resume immediately.
        handleWindowFocusChanged(
            hasFocus = true,
            worldInput = controller,
            worldHaptics = haptics,
            releasePointerCapture = {},
            haltMovement = {},
        )
        composeRule.waitForIdle()
        assertEquals(0f, controller.axes.value.moveForward, 1e-4f)
        assertTrue(collectedActions.isEmpty())
        assertTrue(collectedPulses.isEmpty())

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.axes.value.moveForward > 0f)
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
        assertTrue(controller.dispatchMotionDirect(rawLeftY = -1.0f))
        assertTrue(controller.axes.value.moveForward > 0f)
        assertTrue(
            controller.dispatchGestureHotkeyDirect(
                keyCode = KeyEvent.KEYCODE_F2,
                action = KeyEvent.ACTION_DOWN,
                repeatCount = 0,
                ctrl = true,
                activeGestures = listOf(gesture),
                onTriggered = { triggeredGestures += it },
            ),
        )
        assertTrue(controller.dispatchMouseScrollDirect(1.0f))

        // Uncaptured mouse wheel zoom over the 3D viewport remains allowed when window is focused even if viewportFocused is false.
        controller.viewportFocused = false
        assertTrue(controller.dispatchMouseScrollDirect(-1.0f))

        composeRule.waitForIdle()
        assertEquals(listOf(WorldAction.TOGGLE_FLY), collectedActions)
        assertEquals(listOf(WorldAction.MOVE_FORWARD), collectedPulses)
        assertEquals(listOf(gesture), triggeredGestures)
        assertEquals(2, collectedScrolls.size)
    }

    @Test
    fun windowFocusLossClearsViewportHoldsFocusAndSyncsWorldInputViewportFocused() {
        assertFalse(
            "Standard mode resolveViewportHoldsFocus must return false when windowHasFocus is false",
            resolveViewportHoldsFocus(
                theaterCockpitActive = false,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
                windowHasFocus = false,
            ),
        )
        assertFalse(
            "Theater Mode resolveViewportHoldsFocus must return false when windowHasFocus is false",
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = false,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = false,
                windowHasFocus = false,
            ),
        )

        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        val controller = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
        }
        var latestViewportHoldsFocus by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                val windowHasFocusVal by controller.windowHasFocus.collectAsStateWithLifecycle()
                val windowInfo = LocalWindowInfo.current
                val viewportHoldsFocus = resolveViewportHoldsFocus(
                    theaterCockpitActive = false,
                    theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                    composeHudFocused = false,
                    surfaceHasViewFocus = true,
                    anyOverlayOpen = false,
                    textInputFocused = false,
                    imeVisible = false,
                    windowHasFocus = windowHasFocusVal && windowInfo.isWindowFocused,
                )
                latestViewportHoldsFocus = viewportHoldsFocus
                LaunchedEffect(viewportHoldsFocus) {
                    controller.viewportFocused = viewportHoldsFocus
                }
            }
        }
        composeRule.waitForIdle()
        assertTrue(latestViewportHoldsFocus)
        assertTrue(controller.viewportFocused)

        // Transitioning WorldInputController.windowHasFocus to false clears viewportHoldsFocus and viewportFocused immediately.
        controller.setWindowHasFocus(false)
        composeRule.waitForIdle()
        assertFalse("viewportHoldsFocus must become false when windowHasFocus becomes false", latestViewportHoldsFocus)
        assertFalse("worldInput.viewportFocused must become false when windowHasFocus becomes false", controller.viewportFocused)

        controller.setWindowHasFocus(true)
        composeRule.waitForIdle()
        assertTrue(latestViewportHoldsFocus)
        assertTrue(controller.viewportFocused)

        // Transitioning LocalWindowInfo.isWindowFocused to false also clears viewportHoldsFocus and viewportFocused.
        fakeWindowInfo.focusedState = false
        composeRule.waitForIdle()
        assertFalse("viewportHoldsFocus must become false when windowInfo.isWindowFocused becomes false", latestViewportHoldsFocus)
        assertFalse("worldInput.viewportFocused must become false when windowInfo.isWindowFocused becomes false", controller.viewportFocused)
    }

    @Test
    fun discreteCollectorsDoNotExecuteWhileResumedWithUnfocusedWindow() {
        val fakeWindowInfo = FakeWindowInfo(initialFocused = true)
        val controller = WorldInputController(InputConfig.DEFAULT).apply {
            worldActive = true
            viewportFocused = true
        }
        val cameraRig = CameraRig()
        val executedActions = mutableListOf<WorldAction>()
        val executedPulses = mutableListOf<WorldAction>()
        var executedEscapes = 0
        val initialDistance = cameraRig.distance

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowInfo provides fakeWindowInfo) {
                val windowHasFocusVal by controller.windowHasFocus.collectAsStateWithLifecycle()
                val isWorldResumed = true
                val isWorldInputActive = shouldDispatchWorldInput(
                    isWorldResumed = isWorldResumed,
                    isWindowFocused = LocalWindowInfo.current.isWindowFocused && windowHasFocusVal,
                )

                // Mirrors WorldInputHandlerEffects discrete collectors gated on isWorldInputActive.
                LaunchedEffect(controller, isWorldInputActive) {
                    if (!isWorldInputActive) return@LaunchedEffect
                    controller.movementPulses.collect { executedPulses += it }
                }
                LaunchedEffect(controller, isWorldInputActive, cameraRig) {
                    if (!isWorldInputActive) return@LaunchedEffect
                    controller.mouseScrollZoom.collect { deltaMeters -> cameraRig.zoom(deltaMeters) }
                }
                LaunchedEffect(controller, isWorldInputActive) {
                    if (!isWorldInputActive) return@LaunchedEffect
                    controller.viewportFocusEscapeRequests.collect { executedEscapes++ }
                }
                LaunchedEffect(controller, isWorldInputActive) {
                    if (!isWorldInputActive) return@LaunchedEffect
                    controller.actions.collect { executedActions += it }
                }
            }
        }
        composeRule.waitForIdle()

        // While resumed and focused, discrete events execute normally.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
        assertTrue(controller.dispatchMouseScrollDirect(1.0f))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MENU, down = true))
        composeRule.waitForIdle()

        assertEquals(listOf(WorldAction.MOVE_FORWARD), executedPulses)
        assertEquals(listOf(WorldAction.TOGGLE_FLY), executedActions)
        assertEquals(1, executedEscapes)
        val zoomedDistance = cameraRig.distance
        assertTrue("Focused mouse scroll must change camera distance", zoomedDistance < initialDistance)

        // Lose window focus in Compose WindowInfo while activity stays RESUMED.
        fakeWindowInfo.focusedState = false
        composeRule.waitForIdle()

        // Even if raw controller events fire before setWindowHasFocus arrives, unfocused collectors must not execute them.
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = true))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_W, down = false))
        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
        assertTrue(controller.dispatchMouseScrollDirect(1.0f))
        assertFalse(controller.dispatchKeyDirect(KeyEvent.KEYCODE_MENU, down = true))
        composeRule.waitForIdle()

        assertEquals("Unfocused collector must not execute movementPulses", 1, executedPulses.size)
        assertEquals("Unfocused collector must not execute actions", 1, executedActions.size)
        assertEquals("Unfocused collector must not execute viewportFocusEscapeRequests", 1, executedEscapes)
        assertEquals("Unfocused collector must not apply mouseScrollZoom", zoomedDistance, cameraRig.distance, 1e-4f)

        // Regain window focus: fresh events execute normally.
        fakeWindowInfo.focusedState = true
        composeRule.waitForIdle()

        assertTrue(controller.dispatchKeyDirect(KeyEvent.KEYCODE_F, down = true))
        assertTrue(controller.dispatchMouseScrollDirect(1.0f))
        composeRule.waitForIdle()

        assertEquals(2, executedActions.size)
        assertTrue("Mouse scroll must resume zooming after focus returns", cameraRig.distance < zoomedDistance)
    }
}
