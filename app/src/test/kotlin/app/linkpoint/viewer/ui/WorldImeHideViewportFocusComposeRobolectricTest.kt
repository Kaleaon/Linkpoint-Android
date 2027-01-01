package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationPolicy
import app.linkpoint.viewer.world.ExternalPresentationState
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric Compose regression tests verifying that [WorldScreenState.WorldEngineLifecycleEffects]
 * gates IME-hide viewport focus restoration through [shouldRestoreViewportFocusAfterImeHide]:
 * - Docked split-cockpit panes, docked viewport tool panels, non-trackpad Theater Mode tabs,
 *   desktop floaters, and non-touch (hardware keyboard) sessions retain text-field focus.
 * - Full-screen touch-mode [WorldChatBar] still clears Compose focus and restores viewport focus
 *   when the IME hides with no guarded surfaces active.
 */
@RunWith(RobolectricTestRunner::class)
class WorldImeHideViewportFocusComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingFocusManager(
        private val delegate: FocusManager,
    ) : FocusManager {
        val clearFocusCalls = mutableListOf<Boolean>()

        override fun clearFocus(force: Boolean) {
            clearFocusCalls += force
            delegate.clearFocus(force)
        }

        override fun moveFocus(focusDirection: FocusDirection): Boolean = delegate.moveFocus(focusDirection)
    }

    private class TestInputModeManager(
        initialMode: InputMode,
    ) : InputModeManager {
        private var currentMode by mutableStateOf(initialMode)

        override val inputMode: InputMode
            get() = currentMode

        override fun requestInputMode(inputMode: InputMode): Boolean {
            currentMode = inputMode
            return true
        }
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
        focusManager: FocusManager,
        inputModeManager: InputModeManager,
    ): WorldScreenState {
        val host = app.host
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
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

    private fun activeExternalPresentationState(): ExternalPresentationState {
        val display = ExternalPresentationDisplay(
            displayId = 2,
            name = "External Display",
            widthPx = 1920,
            heightPx = 1080,
            refreshRateHz = 60f,
        )
        val withDisplay = ExternalPresentationPolicy.onAvailableDisplaysChanged(
            ExternalPresentationState(),
            listOf(display),
        )
        return ExternalPresentationPolicy.setTheaterModeEnabled(withDisplay, enabled = true)
    }

    private fun assertImeHideKeepsFocusWhenGuarded(
        inputMode: InputMode = InputMode.Touch,
        configureState: (WorldScreenState) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(inputMode)
        lateinit var worldState: WorldScreenState
        lateinit var recordingFocusManager: RecordingFocusManager

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    focusManager = recordingFocusManager,
                    inputModeManager = testInputModeManager,
                )
                worldState.WorldEngineLifecycleEffects()
                var text by remember { mutableStateOf("") }
                Column {
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("guarded_surface_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            configureState(worldState)
            worldState.surfaceHasViewFocus = false
            recordingFocusManager.clearFocusCalls.clear()
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("guarded_surface_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // IME opens: false -> true
        composeRule.runOnIdle {
            worldState.imeVisible = true
        }
        composeRule.waitForIdle()
        assertTrue(worldState.wasImeVisible)
        val _ = input.assertIsFocused()

        // IME hides: true -> false
        composeRule.runOnIdle {
            worldState.imeVisible = false
        }
        composeRule.waitForIdle()

        assertFalse("wasImeVisible must still update to false after suppressed IME hide", worldState.wasImeVisible)
        assertTrue(
            "focusManager.clearFocus must not be called when IME hide is guarded",
            recordingFocusManager.clearFocusCalls.isEmpty(),
        )
        assertFalse(
            "surfaceHasViewFocus must remain false when IME hide is guarded",
            worldState.surfaceHasViewFocus,
        )
        val _ = input.assertIsFocused()
    }

    @Test
    fun imeHideDoesNotStealFocusInDockedSplitCockpitPane() {
        assertImeHideKeepsFocusWhenGuarded { state ->
            state.currentSplitCockpitDocked = true
        }
    }

    @Test
    fun imeHideDoesNotStealFocusInDockedToolPanel() {
        assertImeHideKeepsFocusWhenGuarded { state ->
            state.activeTool = ActiveWorldTool.BUILD_STUDIO
            assertTrue(state.dockedPanelOpen)
            assertFalse(state.anyOverlayOpen)
        }
    }

    @Test
    fun imeHideDoesNotStealFocusInExpandedCameraControlsPanel() {
        assertImeHideKeepsFocusWhenGuarded { state ->
            state.camControlsExpanded = true
            assertTrue(state.dockedPanelOpen)
            assertFalse(state.anyOverlayOpen)
        }
    }

    @Test
    fun imeHideDoesNotStealFocusInNonTrackpadTheaterModeTab() {
        assertImeHideKeepsFocusWhenGuarded { state ->
            state.externalPresentationState = activeExternalPresentationState()
            state.theaterCockpitTab = TouchCockpitTab.CHAT
            assertTrue(state.theaterCockpitActive)
            assertTrue(state.worldInputOverlaySuppressed)
            assertFalse(state.anyOverlayOpen)
        }
    }

    @Test
    fun imeHideDoesNotStealFocusWhenDesktopFloaterIsFocused() {
        assertImeHideKeepsFocusWhenGuarded { state ->
            state.desktopFloaterFocused = true
        }
    }

    @Test
    fun imeHideDoesNotStealFocusInNonTouchHardwareKeyboardMode() {
        assertImeHideKeepsFocusWhenGuarded(inputMode = InputMode.Keyboard) { state ->
            assertFalse(state.currentSplitCockpitDocked)
            assertFalse(state.dockedPanelOpen)
            assertFalse(state.worldInputOverlaySuppressed)
            assertFalse(state.desktopFloaterFocused)
        }
    }

    @Test
    fun imeHideInTouchModeWorldChatBarRestoresViewportFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(InputMode.Touch)
        lateinit var worldState: WorldScreenState
        lateinit var recordingFocusManager: RecordingFocusManager

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            val chatFocusRequester = remember { FocusRequester() }
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    focusManager = recordingFocusManager,
                    inputModeManager = testInputModeManager,
                )
                worldState.WorldEngineLifecycleEffects()
                WorldChatBar(
                    host = app.host,
                    focusRequester = chatFocusRequester,
                    onOpenFullChat = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            worldState.surfaceHasViewFocus = false
            recordingFocusManager.clearFocusCalls.clear()
        }
        composeRule.waitForIdle()

        val chatInput = composeRule.onNodeWithTag("world_chat_input")
        val _ = chatInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = chatInput.assertIsFocused()

        // IME opens: false -> true
        composeRule.runOnIdle {
            worldState.imeVisible = true
        }
        composeRule.waitForIdle()
        assertTrue(worldState.wasImeVisible)
        val _ = chatInput.assertIsFocused()

        // IME hides in touch mode with no guarded surface active: true -> false
        composeRule.runOnIdle {
            worldState.imeVisible = false
        }
        composeRule.waitForIdle()

        assertFalse(worldState.wasImeVisible)
        assertEquals(
            "focusManager.clearFocus(force = true) must run when touch-mode WorldChatBar IME hides",
            listOf(true),
            recordingFocusManager.clearFocusCalls,
        )
        assertTrue(
            "surfaceHasViewFocus must be restored to true when touch-mode WorldChatBar IME hides",
            worldState.surfaceHasViewFocus,
        )
        val _ = chatInput.assertIsNotFocused()
    }

    @Test
    fun suppressedImeHideResetsWasImeVisibleSoUndockingDoesNotStealFocusLater() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(InputMode.Touch)
        lateinit var worldState: WorldScreenState
        lateinit var recordingFocusManager: RecordingFocusManager

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            CompositionLocalProvider(LocalWorldInputController provides app.host.worldInput) {
                LinkpointTheme(
                    palette = Palettes.byKey("obsidian"),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    worldState = rememberTestWorldScreenState(
                        app = app,
                        renderer = renderer,
                        focusManager = recordingFocusManager,
                        inputModeManager = testInputModeManager,
                    )
                    worldState.WorldEngineLifecycleEffects()
                    var text by remember { mutableStateOf("") }
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stale_state_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("stale_state_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        composeRule.runOnIdle {
            worldState.currentSplitCockpitDocked = true
            worldState.surfaceHasViewFocus = false
            recordingFocusManager.clearFocusCalls.clear()
            worldState.imeVisible = true
        }
        composeRule.waitForIdle()

        // Suppress IME hide while split-cockpit pane is docked
        composeRule.runOnIdle {
            worldState.imeVisible = false
        }
        composeRule.waitForIdle()
        assertFalse(worldState.wasImeVisible)
        assertTrue(recordingFocusManager.clearFocusCalls.isEmpty())
        val _ = input.assertIsFocused()

        // Undocking and cycling isActive while IME stays hidden must not spuriously restore viewport focus
        composeRule.runOnIdle {
            worldState.currentSplitCockpitDocked = false
            worldState.isActive = false
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            worldState.isActive = true
        }
        composeRule.waitForIdle()

        assertTrue(
            "Undocking after a suppressed IME hide must not leave stale wasImeVisible=true",
            recordingFocusManager.clearFocusCalls.isEmpty(),
        )
        assertFalse(worldState.surfaceHasViewFocus)
        val _ = input.assertIsFocused()
    }

    @Test
    fun floatingKeyboardSetsImeVisibleWithZeroBottomInsetAndReleasesViewportFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(InputMode.Touch)
        lateinit var worldState: WorldScreenState
        var hostView: View? = null

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            val recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            val density = LocalDensity.current
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    focusManager = recordingFocusManager,
                    inputModeManager = testInputModeManager,
                )
                val imeBottomPx = WindowInsets.ime.getBottom(density)
                worldState.imeVisible = rememberImeVisible()
                worldState.imeBottomInsetDp = with(density) { imeBottomPx.toDp() }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView)
        assertFalse(worldState.imeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        assertTrue(
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = worldState.imeVisible,
            ),
        )

        // Dispatch floating keyboard: visible == true with 0 px bottom inset.
        composeRule.runOnUiThread {
            val floatingImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, floatingImeInsets)
        }
        composeRule.waitForIdle()

        assertTrue("Floating keyboard must set worldState.imeVisible == true", worldState.imeVisible)
        assertEquals("Floating keyboard must keep imeBottomInsetDp at 0.dp", 0.dp, worldState.imeBottomInsetDp)
        assertFalse(
            "Floating keyboard must release viewport focus in resolveViewportHoldsFocus",
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = worldState.imeVisible,
            ),
        )

        // Dismiss floating keyboard -> imeVisible returns to false and viewport can reclaim focus.
        composeRule.runOnUiThread {
            val hiddenImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, hiddenImeInsets)
        }
        composeRule.waitForIdle()

        assertFalse(worldState.imeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        assertTrue(
            resolveViewportHoldsFocus(
                theaterCockpitActive = true,
                theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                composeHudFocused = false,
                surfaceHasViewFocus = true,
                anyOverlayOpen = false,
                textInputFocused = false,
                imeVisible = worldState.imeVisible,
            ),
        )
    }

    @Test
    fun floatingKeyboardWindowInsetsDrivesLifecycleEffectsAndHonorsGuardedSurfaceFocus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(InputMode.Touch)
        lateinit var worldState: WorldScreenState
        lateinit var recordingFocusManager: RecordingFocusManager
        var hostView: View? = null

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            val density = LocalDensity.current
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    focusManager = recordingFocusManager,
                    inputModeManager = testInputModeManager,
                )
                val imeBottomPx = WindowInsets.ime.getBottom(density)
                worldState.imeVisible = rememberImeVisible()
                worldState.imeBottomInsetDp = with(density) { imeBottomPx.toDp() }
                worldState.WorldEngineLifecycleEffects()
                var text by remember { mutableStateOf("") }
                Column {
                    ThemedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("floating_guarded_surface_input"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected host view to be attached" }
        composeRule.runOnIdle {
            worldState.currentSplitCockpitDocked = true
            worldState.surfaceHasViewFocus = false
            recordingFocusManager.clearFocusCalls.clear()
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("floating_guarded_surface_input")
        val _ = input.requestFocus()
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        composeRule.runOnUiThread {
            val floatingImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, floatingImeInsets)
        }
        composeRule.waitForIdle()

        assertTrue("Floating keyboard must drive worldState.imeVisible == true", worldState.imeVisible)
        assertTrue("WorldEngineLifecycleEffects must update wasImeVisible == true", worldState.wasImeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        val _ = input.assertIsFocused()

        // Floating keyboard hides: Insets.NONE with visible = false
        composeRule.runOnUiThread {
            val hiddenImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, hiddenImeInsets)
        }
        composeRule.waitForIdle()

        assertFalse(worldState.imeVisible)
        assertFalse("wasImeVisible must update to false after guarded floating IME hide", worldState.wasImeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        assertTrue(
            "focusManager.clearFocus must not run when guarded surface hides floating IME",
            recordingFocusManager.clearFocusCalls.isEmpty(),
        )
        assertFalse(
            "surfaceHasViewFocus must remain false when guarded surface hides floating IME",
            worldState.surfaceHasViewFocus,
        )
        val _ = input.assertIsFocused()
    }

    @Test
    fun floatingKeyboardWindowInsetsDrivesLifecycleEffectsAndRestoresViewportFocusForWorldChatBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        val testInputModeManager = TestInputModeManager(InputMode.Touch)
        lateinit var worldState: WorldScreenState
        lateinit var recordingFocusManager: RecordingFocusManager
        var hostView: View? = null

        composeRule.setContent {
            val baseFocusManager = LocalFocusManager.current
            recordingFocusManager = remember(baseFocusManager) { RecordingFocusManager(baseFocusManager) }
            val density = LocalDensity.current
            val chatFocusRequester = remember { FocusRequester() }
            hostView = LocalView.current
            LinkpointTheme(
                palette = Palettes.byKey("obsidian"),
                layout = LayoutPacks.DEFAULT,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    focusManager = recordingFocusManager,
                    inputModeManager = testInputModeManager,
                )
                val imeBottomPx = WindowInsets.ime.getBottom(density)
                worldState.imeVisible = rememberImeVisible()
                worldState.imeBottomInsetDp = with(density) { imeBottomPx.toDp() }
                worldState.WorldEngineLifecycleEffects()
                WorldChatBar(
                    host = app.host,
                    focusRequester = chatFocusRequester,
                    onOpenFullChat = {},
                )
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected host view to be attached" }
        composeRule.runOnIdle {
            worldState.surfaceHasViewFocus = false
            recordingFocusManager.clearFocusCalls.clear()
        }
        composeRule.waitForIdle()

        val chatInput = composeRule.onNodeWithTag("world_chat_input")
        val _ = chatInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = chatInput.assertIsFocused()

        // Floating keyboard opens: Insets.NONE with visible = true
        composeRule.runOnUiThread {
            val floatingImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, floatingImeInsets)
        }
        composeRule.waitForIdle()

        assertTrue(worldState.imeVisible)
        assertTrue(worldState.wasImeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        assertFalse(worldState.viewportHoldsFocus)
        val _ = chatInput.assertIsFocused()

        // Floating keyboard hides in unguarded touch mode: Insets.NONE with visible = false
        composeRule.runOnUiThread {
            val hiddenImeInsets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.NONE)
                .setVisible(WindowInsetsCompat.Type.ime(), false)
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, hiddenImeInsets)
        }
        composeRule.waitForIdle()

        assertFalse(worldState.imeVisible)
        assertFalse(worldState.wasImeVisible)
        assertEquals(0.dp, worldState.imeBottomInsetDp)
        assertEquals(
            "focusManager.clearFocus(force = true) must run when touch-mode WorldChatBar floating IME hides",
            listOf(true),
            recordingFocusManager.clearFocusCalls,
        )
        assertTrue(
            "surfaceHasViewFocus must be restored to true when touch-mode WorldChatBar floating IME hides",
            worldState.surfaceHasViewFocus,
        )
        val _ = chatInput.assertIsNotFocused()
    }
}
