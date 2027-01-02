package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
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
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose tests verifying retained-world viewport lifecycle:
 * - [Main] remembers `worldViewport` across tab switches via `movableContentOf` when
 *   `keepWorldSceneInBackground` is enabled, toggling `isWorldVisible` without disposing
 *   the viewport composition, and unmounts it when retention is disabled.
 * - [WorldScreenState.SyncSessionAndHudSettings] + [WorldScreenState.WorldEngineLifecycleEffects]
 *   start the renderer when active, stop and halt world input when parked hidden without
 *   destroying the renderer, and call `renderer.destroy()` only when truly leaving composition.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldBackgroundRetentionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingLifecycleWorldRenderEngine : FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT) {
        var startCount = 0
        var stopCount = 0
        var destroyCount = 0

        override fun start() {
            startCount++
            super.start()
        }

        override fun stop() {
            stopCount++
            super.stop()
        }

        override fun destroy() {
            destroyCount++
            super.destroy()
        }
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
        initialIsActive: Boolean = true,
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
                isActiveFlow = MutableStateFlow(initialIsActive),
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
                initialIsActive = initialIsActive,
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
    fun mainRetainsWorldViewportInstanceAcrossTabSwitchesWhenBackgroundRetentionEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousRetention = host.keepWorldSceneInBackground.value
        val previousFloaters = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(false)
        host.setKeepWorldSceneInBackground(true)
        val _ = host.requestAppNavigation(tab = "WORLD")

        var observedToken: Any? = null
        var observedActive: Boolean? = null
        var viewportCompositionCount = 0
        var viewportDisposalCount = 0

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 1f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { isWorldVisible, _, _, _ ->
                                val token = remember {
                                    viewportCompositionCount++
                                    Any()
                                }
                                DisposableEffect(token) {
                                    onDispose { viewportDisposalCount++ }
                                }
                                observedToken = token
                                observedActive = isWorldVisible
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val initialToken = observedToken
            assertNotNull("World viewport should mount on WORLD tab", initialToken)
            assertEquals("World viewport should be active on WORLD tab", true, observedActive)
            assertEquals(1, viewportCompositionCount)

            // Switching to CHAT parks the retained viewport with isWorldVisible = false without recreating it.
            composeRule.runOnIdle {
                val _ = host.requestAppNavigation(tab = "CHAT")
            }
            composeRule.waitForIdle()

            assertSame("Retained viewport must preserve its remembered composition across tab switches", initialToken, observedToken)
            assertEquals("Parked viewport must receive isWorldVisible = false", false, observedActive)
            assertEquals(1, viewportCompositionCount)

            // Returning to WORLD reactivates the same retained viewport instance.
            composeRule.runOnIdle {
                val _ = host.requestAppNavigation(tab = "WORLD")
            }
            composeRule.waitForIdle()

            assertSame("Returning to WORLD must reuse the same remembered viewport instance", initialToken, observedToken)
            assertEquals("Returning to WORLD must restore isWorldVisible = true", true, observedActive)
            assertEquals(1, viewportCompositionCount)
            assertEquals(0, viewportDisposalCount)

            composeRule.runOnIdle { host.setKeepWorldSceneInBackground(false) }
            composeRule.waitForIdle()
            composeRule.runOnIdle { val _ = host.requestAppNavigation(tab = "CHAT") }
            composeRule.waitForIdle()
            assertEquals("Retention disabled must dispose the viewport on tab switch", 1, viewportDisposalCount)
            composeRule.runOnIdle { val _ = host.requestAppNavigation(tab = "WORLD") }
            composeRule.waitForIdle()
            assertTrue("Returning with retention disabled must mount a new viewport", initialToken !== observedToken)
            assertEquals(2, viewportCompositionCount)
        } finally {
            host.setKeepWorldSceneInBackground(previousRetention)
            host.setDesktopFloatersEnabled(previousFloaters)
        }
    }

    @Test
    fun parkingHiddenViewportStopsRendererWithoutDestroyingUntilFullDisposal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val renderer = RecordingLifecycleWorldRenderEngine()
        var mounted by mutableStateOf(true)
        var active by mutableStateOf(true)
        var stateRef: WorldScreenState? = null

        composeRule.setContent {
            if (mounted) {
                val state = rememberTestWorldScreenState(app = app, renderer = renderer, initialIsActive = active)
                state.isActive = active
                stateRef = state
                with(state) {
                    SyncSessionAndHudSettings()
                    WorldEngineLifecycleEffects()
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue("Active resumed world viewport must start renderer", renderer.startCount >= 1)
        assertTrue("Active resumed world viewport must enable worldActive input", host.worldInput.worldActive)
        assertEquals("Active viewport must not destroy renderer", 0, renderer.destroyCount)

        // Paused-visible non-PiP transition (e.g. translucent permission dialog or split-screen pause):
        // renderer stays running without calling stop(), while inputs and diagnosticPickMode halt.
        val startCountBeforePause = renderer.startCount
        val stopCountBeforePause = renderer.stopCount
        composeRule.runOnIdle {
            val current = checkNotNull(stateRef)
            current.stepFwd = 1
            current.touchFirePressed = true
            current.touchJoystickState = TouchJoystickState(active = true, forwardDir = 1)
            current.diagnosticPickMode = true
            renderer.diagnosticPickMode = true
            current.syncWorldRenderState(false, true, false)
        }
        assertTrue("A paused-visible non-PiP viewport must keep rendering", renderer.startCount > startCountBeforePause)
        assertEquals("A paused-visible non-PiP viewport must not stop renderer", stopCountBeforePause, renderer.stopCount)
        assertFalse("Paused non-PiP rendering must disable worldActive input", host.worldInput.worldActive)
        assertFalse("Paused non-PiP transition must set isLifecycleResumed to false", checkNotNull(stateRef).isLifecycleResumed)
        assertEquals("Paused non-PiP transition must reset step movement", 0, checkNotNull(stateRef).stepFwd)
        assertFalse("Paused non-PiP transition must clear touchFirePressed", checkNotNull(stateRef).touchFirePressed)
        assertEquals(TouchJoystickState.NEUTRAL, checkNotNull(stateRef).touchJoystickState)
        assertFalse("Paused non-PiP transition must clear state diagnosticPickMode", checkNotNull(stateRef).diagnosticPickMode)
        assertFalse("Paused non-PiP transition must clear renderer diagnosticPickMode", renderer.diagnosticPickMode)
        assertEquals(0, renderer.destroyCount)

        // Exercise the actual lifecycle callback for a started, non-resumed PiP viewport.
        val startCountBeforePip = renderer.startCount
        val stopCountBeforePip = renderer.stopCount
        composeRule.runOnIdle {
            val current = checkNotNull(stateRef)
            current.diagnosticPickMode = true
            renderer.diagnosticPickMode = true
            current.syncWorldRenderState(false, true, true)
        }
        assertTrue("A visible PiP viewport must keep rendering", renderer.startCount > startCountBeforePip)
        assertEquals("A visible PiP viewport must not stop renderer", stopCountBeforePip, renderer.stopCount)
        assertFalse("PiP rendering must not enable world input", host.worldInput.worldActive)
        assertFalse("PiP rendering must clear state diagnosticPickMode", checkNotNull(stateRef).diagnosticPickMode)
        assertFalse("PiP rendering must clear renderer diagnosticPickMode", renderer.diagnosticPickMode)
        assertEquals(0, renderer.destroyCount)

        // ON_STOP outside PiP must stop the renderer and keep worldActive disabled without destroying it.
        val stopCountBeforeLifecycleStop = renderer.stopCount
        composeRule.runOnIdle { checkNotNull(stateRef).syncWorldRenderState(false, false, false) }
        assertTrue("ON_STOP must stop the renderer", renderer.stopCount > stopCountBeforeLifecycleStop)
        assertFalse("ON_STOP must keep worldActive disabled", host.worldInput.worldActive)
        assertEquals("ON_STOP must not destroy the retained renderer", 0, renderer.destroyCount)

        composeRule.runOnIdle { checkNotNull(stateRef).syncWorldRenderState(true, true, false) }
        assertTrue(host.worldInput.worldActive)
        assertTrue(checkNotNull(stateRef).isLifecycleResumed)

        val stopCountBeforePark = renderer.stopCount
        active = false
        composeRule.waitForIdle()

        assertTrue("Parking a hidden viewport must stop the renderer", renderer.stopCount > stopCountBeforePark)
        assertFalse("Parking a hidden viewport must disable worldActive input", host.worldInput.worldActive)
        assertEquals("Parking a hidden viewport must NOT destroy the retained renderer", 0, renderer.destroyCount)

        val startCountBeforeResume = renderer.startCount
        active = true
        composeRule.waitForIdle()

        assertTrue("Returning to active viewport must restart the renderer", renderer.startCount > startCountBeforeResume)
        assertTrue("Returning to active viewport must re-enable worldActive input", host.worldInput.worldActive)
        assertEquals("Returning to active viewport must not destroy renderer", 0, renderer.destroyCount)

        // Truly leaving composition disposes DisposableEffect(renderer) and calls renderer.destroy().
        mounted = false
        composeRule.waitForIdle()

        assertEquals("Leaving composition must destroy the renderer exactly once", 1, renderer.destroyCount)
        assertFalse("Leaving composition must leave worldActive disabled", host.worldInput.worldActive)
    }
}
