package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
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
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WayfindingHapticsUiSyncComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun compassGuidanceChipTogglesWayfindingWithoutClearingActiveBeacon() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val beacon = WorldBeacon(label = "Maya Chen", position = Vec3(146f, 128f, 25f))
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setWayfindingHapticsEnabled(false)
        host.haptics.setWayfindingHapticsIntensity(0.8f)
        host.setActiveBeacon(beacon)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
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
                val worldState = remember(renderer, host) {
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
                }.apply {
                    this.owner = owner
                    this.density = density
                    this.inputModeManager = inputModeManager
                    this.windowInfo = windowInfo
                    this.hudOverlayLayout = HudOverlayLayoutSettings.DEFAULT
                    this.connectionState = ConnectionState.CONNECTED
                }
                val metrics = remember {
                    val widthDp = 390.dp
                    val heightDp = 844.dp
                    val hudTopClearance = computeHudTopClearance(0.dp)
                    val chatBarMinHeight = computeScaledTouchTargetDp(scale = 1f)
                    val hudBottomClearance = chatBarMinHeight + 18.dp
                    WorldHudLayoutMetrics(
                        maxWidth = widthDp,
                        maxHeight = heightDp,
                        isCompactPhone = true,
                        isCompactHeight = false,
                        isTabletViewport = false,
                        isNarrowActionStack = widthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
                        isCompactMinimap = widthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH,
                        isCompactChatBar = widthDp < HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
                        viewportMaxHeight = heightDp,
                        joystickDiameter = computeJoystickDiameter(widthDp, heightDp, 1f, 0.dp, 0.dp),
                        dpadButtonSize = computeDpadButtonSizeDp(widthDp, heightDp, 1f, 0.dp, 0.dp),
                        movementButtonSize = computeScaledTouchTargetDp(scale = 1f),
                        movementSpacing = computeScaledHudSpacingDp(6.dp, 1f),
                        topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = 1f),
                        topEssentialsSpacing = computeScaledHudSpacingDp(6.dp, 1f),
                        actionChipMinHeight = computeScaledTouchTargetDp(scale = 1f),
                        actionSpacing = computeScaledHudSpacingDp(6.dp, 1f),
                        chatBarMaxWidth = computeChatBarMaxWidthDp(widthDp, heightDp, 1f, 0.dp),
                        chatBarMinHeight = chatBarMinHeight,
                        minimapScale = 1f,
                        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT, OneHandedHudMode.OFF),
                        pick = null,
                        banner = null,
                        extraHudPadH = 0.dp,
                        extraHudPadTop = 0.dp,
                        extraHudPadBottom = 0.dp,
                        dockedViewportHostActive = false,
                        dockedHostLayout = computeDockedToolHostLayout(widthDp, heightDp, hudTopClearance),
                        dockedTrailingDrawerActive = false,
                        trailingDrawerClearance = 0.dp,
                        topStartAvailableWidth = 366.dp,
                        chatBarVisible = true,
                        hudBottomClearance = hudBottomClearance,
                        bottomCenterClearance = hudBottomClearance,
                        anyBottomSheetExpanded = false,
                        protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
                        imeBottomInsetDp = 0.dp,
                        minimapClearance = WorldMinimapAndBannerClearance(
                            minimapTopClearance = hudTopClearance,
                            bottomReservedForMinimap = hudBottomClearance,
                            minimapBudget = WorldMinimapBudget(140.dp, 120.dp, 140.dp, false),
                            topBannerLayout = TopBannerSlotLayout(366.dp, 12.dp),
                        ),
                        resolved2dClusterPlacements = emptyMap(),
                    )
                }
                Box(modifier = Modifier.width(366.dp)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val compassChip = composeRule.onNodeWithTag("world_compass_guidance_chip")
        val _ = compassChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertContentDescriptionEquals("Compass guidance off. Tap to enable spatial haptics")
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.wayfindingHapticsEnabled.value)
        assertNotNull("Toggling compass guidance must not clear activeBeacon", host.activeBeacon.value)
        val _ = composeRule.onNodeWithTag("world_clear_beacon_chip").assertIsDisplayed()

        val _ = compassChip.performClick()
        composeRule.waitForIdle()

        assertFalse(host.wayfindingHapticsEnabled.value)
        assertNotNull("Pausing compass guidance must keep activeBeacon visible", host.activeBeacon.value)
        host.setActiveBeacon(null)
    }

    @Test
    fun settingsScreenSynchronizesWayfindingToggleAndIntensityWithHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.haptics.setHapticFeedbackEnabled(true)
        host.haptics.setWorldHapticsQuietMode(false)
        host.haptics.setWayfindingHapticsEnabled(false)
        host.haptics.setWayfindingHapticsIntensity(0.8f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_controls_panel"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_controls_panel_header")
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_wayfinding_haptics_toggle"))
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag("settings_wayfinding_haptics_toggle")
        val _ = toggle
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
        composeRule.waitForIdle()

        assertTrue(host.wayfindingHapticsEnabled.value)
        val _ = toggle.assertIsOn()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_wayfinding_haptics_intensity_slider"))
        val _ = composeRule.onNodeWithTag("settings_wayfinding_haptics_intensity_slider")
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.runOnUiThread {
            host.haptics.setWayfindingHapticsIntensity(0.6f)
        }
        composeRule.waitForIdle()
        assertEquals(0.6f, host.wayfindingHapticsIntensity.value, 0.001f)
    }
}
