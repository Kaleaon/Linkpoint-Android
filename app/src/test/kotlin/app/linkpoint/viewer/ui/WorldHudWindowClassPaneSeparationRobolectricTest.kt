package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying that [WorldScreenState.WorldStandardHudOverlayHost]
 * derives tablet HUD controls and one-handed mode eligibility from the window-level
 * [LocalLinkpointWindowClass] while keeping spatial fitting (such as narrow 2x2 joystick toolbar
 * grid) bound to the World pane's `BoxWithConstraints` dimensions.
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudWindowClassPaneSeparationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun landscape1280x800TabletSplitPaneKeepsTabletJoystickTogglesAndAudioMuteChip() {
        val windowClass = classifyLinkpointWindowClass(widthDp = 1280f, heightDp = 800f)
        renderStandardHudInPane(
            windowClass = windowClass,
            paneWidthDp = 660.dp,
            paneHeightDp = 800.dp,
        )

        composeRule.onNodeWithTag("world_audio_mute_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_always_run_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_joystick_toolbar_grid").assertDoesNotExist()
        composeRule.onNodeWithTag("world_one_handed_utility_rail").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun landscape1024x768TabletSplitPaneKeepsTabletControlsAndSuppressesOneHandedMode() {
        val windowClass = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
        renderStandardHudInPane(
            windowClass = windowClass,
            paneWidthDp = 500.dp,
            paneHeightDp = 768.dp,
            layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
        )

        composeRule.onNodeWithTag("world_one_handed_utility_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("world_audio_mute_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_always_run_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait800x1280TabletWithWideRailKeepsTabletJoystickTogglesAndAudioMuteChip() {
        val windowClass = classifyLinkpointWindowClass(widthDp = 800f, heightDp = 1280f)
        renderStandardHudInPane(
            windowClass = windowClass,
            paneWidthDp = 680.dp,
            paneHeightDp = 1280.dp,
        )

        composeRule.onNodeWithTag("world_audio_mute_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_always_run_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tabletWindowWithNarrowSplitPaneBelow430dpRendersJoystickToolbarGrid() {
        val windowClass = classifyLinkpointWindowClass(widthDp = 1024f, heightDp = 768f)
        renderStandardHudInPane(
            windowClass = windowClass,
            paneWidthDp = 400.dp,
            paneHeightDp = 768.dp,
        )

        composeRule.onNodeWithTag("world_joystick_toolbar_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("world_always_run_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertIsDisplayed()
        composeRule.onNodeWithTag("world_audio_mute_chip").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait768x1024BaselineDoesNotEnableTabletOnlyControls() {
        val windowClass = classifyLinkpointWindowClass(widthDp = 768f, heightDp = 1024f)
        renderStandardHudInPane(
            windowClass = windowClass,
            paneWidthDp = 680.dp,
            paneHeightDp = 1024.dp,
        )

        composeRule.onNodeWithTag("world_audio_mute_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_always_run_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("world_joystick_horizontal_mode_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("world_joystick_toolbar_grid").assertDoesNotExist()
    }

    private fun renderStandardHudInPane(
        windowClass: LinkpointWindowClass,
        paneWidthDp: Dp,
        paneHeightDp: Dp,
        layoutSettings: HudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalWindowPosture provides WindowPostureState.FLAT,
                    LocalLinkpointWindowClass provides windowClass,
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        renderer = renderer,
                        layoutSettings = layoutSettings,
                    )
                    Box(modifier = Modifier.size(width = paneWidthDp, height = paneHeightDp)) {
                        with(worldState) {
                            WorldStandardHudOverlayHost(
                                modifier = Modifier,
                                keypadActive = false,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
        layoutSettings: HudOverlayLayoutSettings,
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
        state.hudOverlayLayout = layoutSettings
        state.movementControlStyle = MovementControlStyle.JOYSTICK
        state.connectionState = ConnectionState.CONNECTED
        return state
    }
}
