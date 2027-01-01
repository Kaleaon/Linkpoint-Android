package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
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
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WorldScreenStateHaltThrottleRobolectricTest {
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
                selectedReplayWindowSecondsState = mutableIntStateOf(
                    VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
                ),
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
    fun haltWorldInputsClearsForwardAndReverseLatchedThrottleAndAutoSlowWhilePreservingSettings() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val customPreferences = VehicleCockpitControlState(
            throttleMode = VehicleThrottleMode.CONTINUOUS_LATCH,
            latchedThrottle = 1,
            steeringTrim = 2,
            preferStandardPad = true,
            autoSlowEnabled = false,
            autoSlowSpeedThresholdMps = 11.5f,
            autoSlowTriggered = true,
        )

        composeRule.runOnUiThread {
            worldState.vehicleCockpitState = customPreferences
            worldState.haltWorldInputs(cancelActiveTouchGestures = false)
        }
        composeRule.waitForIdle()

        val afterForwardHalt = worldState.vehicleCockpitState
        assertEquals(0, afterForwardHalt.latchedThrottle)
        assertFalse(afterForwardHalt.autoSlowTriggered)
        assertEquals(VehicleThrottleMode.CONTINUOUS_LATCH, afterForwardHalt.throttleMode)
        assertEquals(2, afterForwardHalt.steeringTrim)
        assertEquals(true, afterForwardHalt.preferStandardPad)
        assertEquals(false, afterForwardHalt.autoSlowEnabled)
        assertEquals(11.5f, afterForwardHalt.autoSlowSpeedThresholdMps, 0.0001f)

        composeRule.runOnUiThread {
            worldState.vehicleCockpitState = afterForwardHalt.copy(
                latchedThrottle = -1,
                autoSlowTriggered = true,
            )
            worldState.haltWorldInputs(cancelActiveTouchGestures = false)
        }
        composeRule.waitForIdle()

        val afterReverseHalt = worldState.vehicleCockpitState
        assertEquals(0, afterReverseHalt.latchedThrottle)
        assertFalse(afterReverseHalt.autoSlowTriggered)
        assertEquals(VehicleThrottleMode.CONTINUOUS_LATCH, afterReverseHalt.throttleMode)
        assertEquals(2, afterReverseHalt.steeringTrim)
        assertEquals(true, afterReverseHalt.preferStandardPad)
        assertEquals(false, afterReverseHalt.autoSlowEnabled)
        assertEquals(11.5f, afterReverseHalt.autoSlowSpeedThresholdMps, 0.0001f)
    }

    @Test
    fun haltWorldInputsDoesNotMutateVehicleCockpitStateWhenAlreadyNeutral() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val neutralState = VehicleCockpitControlState(
            throttleMode = VehicleThrottleMode.GEAR_STEP,
            latchedThrottle = 0,
            steeringTrim = -1,
            preferStandardPad = false,
            autoSlowEnabled = true,
            autoSlowSpeedThresholdMps = 9.0f,
            autoSlowTriggered = false,
        )

        composeRule.runOnUiThread {
            worldState.vehicleCockpitState = neutralState
            worldState.haltWorldInputs(cancelActiveTouchGestures = false)
        }
        composeRule.waitForIdle()

        assertSame(neutralState, worldState.vehicleCockpitState)
    }
}
