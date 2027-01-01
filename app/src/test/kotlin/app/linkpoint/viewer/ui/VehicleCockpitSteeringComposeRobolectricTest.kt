package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VehicleCockpitSteeringComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val host = app.host
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }

    @Test
    fun centerResetAndPadSwitchCancelTurnStepJobAndClearStepTurnAndTrim() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        // 1. centerVehicleSteeringTrim cancels turnStepJob, clears stepTurn, and resets steeringTrim.
        composeRule.runOnIdle {
            state.nudgeVehicleSteeringTrim(1)
            val activeJob = state.turnStepJob
            assertNotNull(activeJob)
            assertEquals(1, state.stepTurn)
            assertEquals(1, state.vehicleCockpitState.steeringTrim)

            state.centerVehicleSteeringTrim()
            assertTrue(activeJob!!.isCancelled)
            assertNull(state.turnStepJob)
            assertEquals(0, state.stepTurn)
            assertEquals(0, state.vehicleCockpitState.steeringTrim)
        }

        // 2. resetVehicleCockpitInputs cancels turnStepJob, clears stepTurn, and resets steeringTrim + throttle.
        composeRule.runOnIdle {
            state.toggleVehicleThrottleLatch(1)
            state.nudgeVehicleSteeringTrim(-1)
            val activeJob = state.turnStepJob
            assertNotNull(activeJob)
            assertEquals(-1, state.stepTurn)
            assertEquals(-1, state.vehicleCockpitState.steeringTrim)
            assertEquals(1, state.vehicleCockpitState.latchedThrottle)

            state.resetVehicleCockpitInputs(clearStandardPadPreference = true)
            assertTrue(activeJob!!.isCancelled)
            assertNull(state.turnStepJob)
            assertEquals(0, state.stepTurn)
            assertEquals(0, state.vehicleCockpitState.steeringTrim)
            assertEquals(0, state.vehicleCockpitState.latchedThrottle)
            assertFalse(state.vehicleCockpitState.preferStandardPad)
        }

        // 3. setVehiclePreferStandardPad(true) cancels turnStepJob, clears stepTurn, and clears latchedThrottle.
        composeRule.runOnIdle {
            state.toggleVehicleThrottleLatch(1)
            state.nudgeVehicleSteeringTrim(1)
            val activeJob = state.turnStepJob
            assertNotNull(activeJob)
            assertEquals(1, state.stepTurn)

            state.setVehiclePreferStandardPad(true)
            assertTrue(activeJob!!.isCancelled)
            assertNull(state.turnStepJob)
            assertEquals(0, state.stepTurn)
            assertEquals(0, state.vehicleCockpitState.latchedThrottle)
            assertTrue(state.vehicleCockpitState.preferStandardPad)
        }
    }

    @Test
    fun touchCockpitDriveDeckWiresHoldToSteerInteractionsAndTapPulses() {
        val driveInteractions = TouchCockpitDriveInteractions()
        val pulseEvents = mutableListOf<Int>()
        var leftPressedState = false
        var rightPressedState = false

        composeRule.setContent {
            val leftPressed by driveInteractions.left.collectIsPressedAsState()
            val rightPressed by driveInteractions.right.collectIsPressedAsState()
            leftPressedState = leftPressed
            rightPressedState = rightPressed
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                TouchCockpitDrivePadColumn(
                    driveState = TouchCockpitDriveState(
                        isSeated = true,
                        scriptControls = ScriptControlState(
                            capturedMask = AgentControl.AT_POS or AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT,
                            passOnMask = 0L,
                        ),
                    ),
                    driveCallbacks = TouchCockpitDriveCallbacks(
                        onPulseTurnStep = { direction -> pulseEvents += direction },
                    ),
                    driveInteractions = driveInteractions,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_touch_cockpit_drive_deck").assertIsDisplayed()

        // Sustained hold on Steer L drives driveInteractions.left until release.
        assertFalse(leftPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue(leftPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse(leftPressedState)

        // Sustained hold on Steer R drives driveInteractions.right until release.
        assertFalse(rightPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertTrue(rightPressedState)
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performTouchInput { up() }
        composeRule.waitForIdle()
        assertFalse(rightPressedState)

        // Short taps dispatch onPulseTurnStep.
        pulseEvents.clear()
        composeRule.onNodeWithTag("vehicle_cockpit_steer_left").performClick()
        composeRule.onNodeWithTag("vehicle_cockpit_steer_right").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(1, -1), pulseEvents)
    }
}
