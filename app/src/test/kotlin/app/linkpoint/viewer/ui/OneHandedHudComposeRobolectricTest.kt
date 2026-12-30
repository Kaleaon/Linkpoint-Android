package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldSurfaceView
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
 * Behavioral Robolectric Compose tests for live one-handed HUD overlays driven by
 * [WorldHudSlotLayout.solveOneHandedSlots], covering RTL physical placement, compact phone
 * width/height budgets at 1.4x scale, priority banner clearance, and snapshot HUD suppression.
 */
@RunWith(RobolectricTestRunner::class)
class OneHandedHudComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudOverlayLayoutControlsExposesReachableOneHandedChipsAndUpdatesSelection() {
        var currentSettings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)
        var lastSelectedMode: OneHandedHudMode? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        HudOverlayLayoutControls(
                            settings = currentSettings,
                            onGlobalScaleChange = {},
                            onHorizontalPaddingChange = {},
                            onTopPaddingChange = {},
                            onBottomPaddingChange = {},
                            onSelectPreset = {},
                            onOneHandedModeChange = { mode ->
                                lastSelectedMode = mode
                                currentSettings = currentSettings.withOneHandedMode(mode)
                            },
                            onReset = {},
                        )
                    }
                }
            }
        }

        for (mode in OneHandedHudMode.entries) {
            val tag = "hud_layout_one_handed_${mode.key}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_right_thumb").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, lastSelectedMode)
        assertEquals(OneHandedHudMode.RIGHT_THUMB, currentSettings.oneHandedMode)

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_left_thumb").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.LEFT_THUMB, lastSelectedMode)
        assertEquals(OneHandedHudMode.LEFT_THUMB, currentSettings.oneHandedMode)

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_off").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.OFF, lastSelectedMode)
        assertEquals(OneHandedHudMode.OFF, currentSettings.oneHandedMode)
    }

    @Test
    fun hudOverlayLayoutControlsShowsPausedCustomPositionsNoticeOnlyWhenOneHandedActiveWithPortraitCustomPositions() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val portraitCustomPos = Hud2dClusterPosition(0.15f, 0.85f)
        val landscapeCustomPos = Hud2dClusterPosition(0.5f, 0.1f)
        var currentSettings by mutableStateOf(
            HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        HudOverlayLayoutControls(
                            settings = currentSettings,
                            onGlobalScaleChange = {},
                            onHorizontalPaddingChange = {},
                            onTopPaddingChange = {},
                            onBottomPaddingChange = {},
                            onSelectPreset = {},
                            onOneHandedModeChange = { mode ->
                                currentSettings = currentSettings.withOneHandedMode(mode)
                            },
                            onReset = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_layout_one_handed_custom_positions_notice").assertDoesNotExist()

        currentSettings = currentSettings.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            landscapeCustomPos,
            Hud2dLayoutOrientation.LANDSCAPE,
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_layout_one_handed_custom_positions_notice").assertDoesNotExist()

        currentSettings = currentSettings.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            portraitCustomPos,
            Hud2dLayoutOrientation.PORTRAIT,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_custom_positions_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.hud_layout_one_handed_custom_positions_paused))

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_off").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hud_layout_one_handed_custom_positions_notice").assertDoesNotExist()
        assertEquals(
            mapOf(Hud2dClusterId.MINIMAP to portraitCustomPos),
            currentSettings.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT),
        )

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_left_thumb").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_custom_positions_notice")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun prefsPersistsOneHandedModeAndPreservesClusterPositionsAndThumbstickPlacement() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = Prefs(context)
        val savedClusters = mapOf(
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.20f, 0.78f),
            Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(0.82f, 0.76f),
        )
        prefs.thumbstickPlacement = ThumbstickPlacement.RIGHT
        prefs.hudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(
            clusterPositions = savedClusters,
            oneHandedMode = OneHandedHudMode.LEFT_THUMB,
        )

        val reloaded = Prefs(context)
        assertEquals(OneHandedHudMode.LEFT_THUMB, reloaded.hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, reloaded.hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, reloaded.thumbstickPlacement)

        reloaded.hudOverlayLayoutSettings = reloaded.hudOverlayLayoutSettings.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, Prefs(context).hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, Prefs(context).hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, Prefs(context).thumbstickPlacement)

        reloaded.hudOverlayLayoutSettings = reloaded.hudOverlayLayoutSettings.withOneHandedMode(OneHandedHudMode.OFF)
        assertEquals(OneHandedHudMode.OFF, Prefs(context).hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, Prefs(context).hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, Prefs(context).thumbstickPlacement)
    }

    @Test
    fun hud2dClusterSlotBoxSuspendsCustomPositionsInOneHandedModeAndRestoresWhenOff() {
        val customPositions = mapOf(
            Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.05f, 0.05f),
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0.05f, 0.85f),
            Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(0.85f, 0.85f),
        )
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(clusterPositions = customPositions)
        var suspendCustom by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(360.dp, 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(200.dp, 48.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(120.dp, 120.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(120.dp, 64.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val chatSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_chat_bar").getUnclippedBoundsInRoot()
        val minimapSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").getUnclippedBoundsInRoot()
        val perfSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_perf_lag").getUnclippedBoundsInRoot()
        assertTrue("CHAT_BAR must anchor at bottom when suspended, got top=${chatSuspended.top}", chatSuspended.top >= 700.dp)
        assertTrue("MINIMAP must anchor at top-end when suspended, got top=${minimapSuspended.top}, left=${minimapSuspended.left}", minimapSuspended.top <= 20.dp && minimapSuspended.left >= 200.dp)
        assertTrue("PERF_LAG must anchor at top-start when suspended, got top=${perfSuspended.top}, left=${perfSuspended.left}", perfSuspended.top <= 20.dp && perfSuspended.left <= 20.dp)

        suspendCustom = false
        composeRule.waitForIdle()
        val chatRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_chat_bar").getUnclippedBoundsInRoot()
        val minimapRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").getUnclippedBoundsInRoot()
        val perfRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_perf_lag").getUnclippedBoundsInRoot()
        assertTrue("CHAT_BAR must restore custom top-left position, got top=${chatRestored.top}", chatRestored.top < 200.dp)
        assertTrue("MINIMAP must restore custom bottom-left position, got top=${minimapRestored.top}, left=${minimapRestored.left}", minimapRestored.top > 500.dp && minimapRestored.left < 120.dp)
        assertTrue("PERF_LAG must restore custom bottom-right position, got top=${perfRestored.top}, left=${perfRestored.left}", perfRestored.top > 500.dp && perfRestored.left > 180.dp)
        assertEquals(customPositions, layoutSettings.clusterPositions)
    }

    private class SnapshotHudTrackingRenderEngine(
        initialHudId: Long? = 42L,
    ) : FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT) {
        private var currentHudId: Long? = initialHudId
        var suppressCalls = 0
        var restoreCalls = 0

        override val displayedHudId: Long?
            get() = currentHudId

        override fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot {
            suppressCalls++
            val saved = currentHudId
            currentHudId = null
            return MultiHudState.HudVisibilitySnapshot(
                visibleIds = listOfNotNull(saved),
                activeEditHudId = saved,
            )
        }

        override fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) {
            restoreCalls++
            currentHudId = snapshot.activeEditHudId
        }
    }

    @Composable
    private fun rememberOneHandedTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
        layoutSettings: HudOverlayLayoutSettings,
        displayedHud: Long? = null,
        wornHuds: List<HudOption> = emptyList(),
        isFlying: Boolean = false,
        hudEditLayoutMode: Boolean = false,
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
        state.connectionState = ConnectionState.CONNECTED
        state.isFlying = isFlying
        state.hudEditLayoutMode = hudEditLayoutMode
        state.displayedHud = displayedHud
        state.wornHuds = wornHuds
        state.visibleHudIds = listOfNotNull(displayedHud)
        return state
    }

    private fun buildOneHandedMetrics(
        widthDp: Dp,
        heightDp: Dp,
        layoutSettings: HudOverlayLayoutSettings,
        hudTopClearance: Dp = computeHudTopClearance(0.dp),
        chatBarVisible: Boolean = true,
        hasWornHud: Boolean = false,
        isFlying: Boolean = false,
        hudAdjustActive: Boolean = false,
        bannerActive: Boolean = false,
        bannerHeightDp: Dp = HUD_MIN_TOP_BANNER_HEIGHT,
    ): WorldHudLayoutMetrics {
        val windowClass = classifyLinkpointWindowClass(
            widthDp = widthDp.value,
            heightDp = heightDp.value,
            posture = WindowPostureState.FLAT,
        )
        val effectiveMode = resolveEffectiveOneHandedHudMode(
            requestedMode = layoutSettings.oneHandedMode,
            windowClass = windowClass,
            hud2dEditLayoutMode = false,
        )
        val bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT, effectiveMode)
        val extraH = layoutSettings.overlayExtraHorizontalInsetDp.dp
        val extraTop = layoutSettings.overlayExtraTopInsetDp.dp
        val extraBottom = layoutSettings.overlayExtraBottomInsetDp.dp
        val joystickDiameter = computeJoystickDiameter(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            scale = layoutSettings.movementPadScale,
            extraHorizontalInsetDp = extraH,
            extraBottomInsetDp = extraBottom,
        )
        val dpadButtonSize = computeDpadButtonSizeDp(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            scale = layoutSettings.movementPadScale,
            extraHorizontalInsetDp = extraH,
            extraBottomInsetDp = extraBottom,
        )
        val chatBarMinHeight = computeScaledTouchTargetDp(scale = layoutSettings.chatBarScale)
        val hudBottomClearance = if (chatBarVisible) {
            chatBarMinHeight + 18.dp + extraBottom
        } else {
            HUD_HIDDEN_BOTTOM_CLEARANCE + extraBottom
        }
        val oneHandedLayout = WorldHudSlotLayout.solveOneHandedSlots(
            viewportWidthDp = widthDp.value,
            viewportHeightDp = heightDp.value,
            layoutSettings = layoutSettings,
            useDpad = false,
            isFlying = isFlying,
            hasWornHud = hasWornHud,
            hudAdjustActive = hudAdjustActive,
            chatBarVisible = chatBarVisible,
            bannerActive = bannerActive,
            bannerHeightDp = bannerHeightDp.value,
            systemTopInsetDp = hudTopClearance.value,
            systemBottomInsetDp = 0f,
        )
        return WorldHudLayoutMetrics(
            maxWidth = widthDp,
            maxHeight = heightDp,
            isCompactPane = widthDp < HUD_COMPACT_PHONE_MAX_WIDTH,
            isCompactHeight = heightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT,
            isTabletViewport = windowClass.useTabletHud,
            isNarrowActionStack = widthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
            isCompactMinimap = widthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH,
            isCompactChatBar = widthDp < HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
            viewportMaxHeight = heightDp,
            joystickDiameter = joystickDiameter,
            dpadButtonSize = dpadButtonSize,
            movementButtonSize = computeScaledTouchTargetDp(scale = layoutSettings.movementPadScale),
            movementSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = layoutSettings.movementPadScale),
            topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = layoutSettings.topEssentialsScale),
            topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = layoutSettings.topEssentialsScale),
            actionChipMinHeight = computeScaledTouchTargetDp(scale = layoutSettings.actionClusterScale),
            actionSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = layoutSettings.actionClusterScale),
            chatBarMaxWidth = computeChatBarMaxWidthDp(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                scale = layoutSettings.chatBarScale,
                extraHorizontalInsetDp = extraH,
            ),
            chatBarMinHeight = chatBarMinHeight,
            minimapScale = layoutSettings.minimapScale,
            bottomSlots = bottomSlots,
            pick = null,
            banner = null,
            extraHudPadH = extraH,
            extraHudPadTop = extraTop,
            extraHudPadBottom = extraBottom,
            dockedViewportHostActive = false,
            dockedHostLayout = computeDockedToolHostLayout(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                hudTopClearance = hudTopClearance,
            ),
            dockedTrailingDrawerActive = false,
            trailingDrawerClearance = 0.dp,
            topStartAvailableWidth = widthDp - 24.dp,
            chatBarVisible = chatBarVisible,
            hudBottomClearance = hudBottomClearance,
            bottomCenterClearance = hudBottomClearance,
            anyBottomSheetExpanded = false,
            protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
            imeBottomInsetDp = 0.dp,
            minimapClearance = WorldMinimapAndBannerClearance(
                minimapTopClearance = hudTopClearance,
                bottomReservedForMinimap = hudBottomClearance,
                minimapBudget = WorldMinimapBudget(
                    widthDp = 140.dp,
                    canvasSizeDp = 120.dp,
                    totalHeightDp = 140.dp,
                    collapsedToPill = false,
                ),
                topBannerLayout = TopBannerSlotLayout(
                    maxWidthDp = (widthDp - 24.dp).coerceAtLeast(120.dp),
                    endPaddingDp = 12.dp,
                ),
            ),
            resolved2dClusterPlacements = emptyMap(),
            effectiveOneHandedMode = effectiveMode,
            oneHandedLayout = oneHandedLayout,
        )
    }

    @Test
    fun rtlLocalePreservesPhysicalLeftAndRightThumbPlacement() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val viewportWidth = 390.dp
        val viewportHeight = 844.dp
        val modeState = mutableStateOf(OneHandedHudMode.RIGHT_THUMB)

        composeRule.setContent {
            val settings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(modeState.value)
            val metrics = buildOneHandedMetrics(
                widthDp = viewportWidth,
                heightDp = viewportHeight,
                layoutSettings = settings,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val state = rememberOneHandedTestWorldScreenState(
                        app = app,
                        renderer = renderer,
                        layoutSettings = settings,
                    )
                    Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                        with(state) {
                            WorldHudTopOverlay(
                                boxScope = this@Box,
                                metrics = metrics,
                                effectiveCanShowHuds = true,
                                activeTopBanner = null,
                                activeQuotaAlert = null,
                            )
                            WorldHudBottomControlsOverlay(
                                boxScope = this@Box,
                                metrics = metrics,
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rightThumbStack = composeRule.onNodeWithTag("world_one_handed_thumb_stack").getUnclippedBoundsInRoot()
        val rightUtilityRail = composeRule.onNodeWithTag("world_one_handed_utility_rail").getUnclippedBoundsInRoot()
        val viewportCenterX = viewportWidth / 2f

        assertTrue(
            "RIGHT_THUMB stack must remain on physical right in RTL (left=${rightThumbStack.left}, right=${rightThumbStack.right})",
            (rightThumbStack.left + rightThumbStack.right) / 2f > viewportCenterX,
        )
        assertTrue(
            "RIGHT_THUMB utility rail must sit physically left of thumb stack in RTL (railRight=${rightUtilityRail.right}, stackLeft=${rightThumbStack.left})",
            rightUtilityRail.right <= rightThumbStack.left + 1.dp,
        )

        composeRule.runOnUiThread { modeState.value = OneHandedHudMode.LEFT_THUMB }
        composeRule.waitForIdle()

        val leftThumbStack = composeRule.onNodeWithTag("world_one_handed_thumb_stack").getUnclippedBoundsInRoot()
        val leftUtilityRail = composeRule.onNodeWithTag("world_one_handed_utility_rail").getUnclippedBoundsInRoot()

        assertTrue(
            "LEFT_THUMB stack must remain on physical left in RTL (left=${leftThumbStack.left}, right=${leftThumbStack.right})",
            (leftThumbStack.left + leftThumbStack.right) / 2f < viewportCenterX,
        )
        assertTrue(
            "LEFT_THUMB utility rail must sit physically right of thumb stack in RTL (railLeft=${leftUtilityRail.left}, stackRight=${leftThumbStack.right})",
            leftUtilityRail.left >= leftThumbStack.right - 1.dp,
        )
    }

    @Test
    fun utilityRailKeepsMinimumWidthAndUnclippedControlsAt440dpWith140PercentActionScaleAndWornHud() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val viewportWidth = 440.dp
        val viewportHeight = 800.dp
        val wornHud = HudOption(localId = 101L, label = "Combat HUD", pointId = 31, pointName = "HUD Center 2")
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(actionClusterScale = 1.40f)
        val metrics = buildOneHandedMetrics(
            widthDp = viewportWidth,
            heightDp = viewportHeight,
            layoutSettings = settings,
            hasWornHud = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = settings,
                    displayedHud = wornHud.localId,
                    wornHuds = listOf(wornHud),
                )
                Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                    with(state) {
                        WorldHudTopOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                            effectiveCanShowHuds = true,
                            activeTopBanner = null,
                            activeQuotaAlert = null,
                        )
                        WorldHudBottomControlsOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val railNode = composeRule.onNodeWithTag("world_one_handed_utility_rail")
        val _ = railNode.assertIsDisplayed().assertWidthIsAtLeast(HUD_ONE_HANDED_UTILITY_RAIL_MIN_WIDTH)
        val railBounds = railNode.getUnclippedBoundsInRoot()
        val stackBounds = composeRule.onNodeWithTag("world_one_handed_thumb_stack").getUnclippedBoundsInRoot()

        assertTrue("Utility rail width (${railBounds.width}) must be >= 48dp", railBounds.width >= 48.dp)
        assertTrue("Utility rail must stay inside viewport left edge (${railBounds.left})", railBounds.left >= 0.dp)
        assertTrue(
            "Utility rail must not overlap thumb stack (railRight=${railBounds.right}, stackLeft=${stackBounds.left})",
            railBounds.right <= stackBounds.left + 1.dp,
        )

        for (tag in listOf("world_quick_prefs_chip", "world_zen_toggle", "world_one_handed_swap_button")) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("$tag width (${bounds.width}) must be >= 48dp", bounds.width >= 48.dp)
            assertTrue("$tag must remain within viewport horizontal bounds", bounds.left >= 0.dp && bounds.right <= viewportWidth)
            assertTrue("$tag must remain within utility rail vertical bounds", bounds.top >= railBounds.top - 1.dp && bounds.bottom <= railBounds.bottom + 1.dp)
        }
    }

    @Test
    fun priorityBannerAndUtilityRailDoNotOverlapOnCompact360x640Viewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val viewportWidth = 360.dp
        val viewportHeight = 640.dp
        val wornHud = HudOption(localId = 102L, label = "Dance HUD", pointId = 31, pointName = "HUD Center 2")
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(topEssentialsScale = 1.40f)
        val metrics = buildOneHandedMetrics(
            widthDp = viewportWidth,
            heightDp = viewportHeight,
            layoutSettings = settings,
            hasWornHud = true,
            hudAdjustActive = true,
            bannerActive = true,
            bannerHeightDp = 56.dp,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = settings,
                    displayedHud = wornHud.localId,
                    wornHuds = listOf(wornHud),
                    hudEditLayoutMode = true,
                )
                Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                    with(state) {
                        WorldHudTopOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                            effectiveCanShowHuds = true,
                            activeTopBanner = TopCenterBannerKind.HUD_ADJUST,
                            activeQuotaAlert = null,
                        )
                        WorldHudBottomControlsOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bannerBounds = composeRule.onNodeWithTag("world_top_center_banner_slot")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("world_one_handed_utility_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Priority banner bottom (${bannerBounds.bottom}) must sit above utility rail top (${railBounds.top}) without vertical overlap",
            bannerBounds.bottom <= railBounds.top,
        )
        assertTrue(
            "Priority banner top (${bannerBounds.top}) must remain inside viewport",
            bannerBounds.top >= 0.dp,
        )
    }

    @Test
    fun movementPadKeepsFullInteractiveHeightWhenExpandedActionClusterScrollsAt140PercentOn360x640() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val viewportWidth = 360.dp
        val viewportHeight = 640.dp
        val wornHud = HudOption(localId = 103L, label = "Flight HUD", pointId = 31, pointName = "HUD Center 2")
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(actionClusterScale = 1.40f)
        val metrics = buildOneHandedMetrics(
            widthDp = viewportWidth,
            heightDp = viewportHeight,
            layoutSettings = settings,
            chatBarVisible = false,
            hasWornHud = true,
            isFlying = true,
            hudAdjustActive = true,
        )
        val solved = requireNotNull(metrics.oneHandedLayout)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = settings,
                    displayedHud = wornHud.localId,
                    wornHuds = listOf(wornHud),
                    isFlying = true,
                    hudEditLayoutMode = true,
                )
                state.movementControlStyle = MovementControlStyle.JOYSTICK
                Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                    with(state) {
                        WorldHudBottomControlsOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val actionScrollBounds = composeRule.onNodeWithTag("world_one_handed_action_cluster_scroll")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val joystickBounds = composeRule.onNodeWithTag("world_touch_joystick")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Action cluster scroll container height (${actionScrollBounds.height}) must be capped to solved bound (${solved.actionClusterBounds.height}dp)",
            actionScrollBounds.height <= solved.actionClusterBounds.height.dp + 1.dp,
        )
        assertTrue(
            "Movement joystick height (${joystickBounds.height}) must stay at its full diameter (${metrics.joystickDiameter})",
            joystickBounds.height >= metrics.joystickDiameter - 2.dp,
        )
        assertTrue(
            "Movement joystick must remain fully inside viewport bottom (${joystickBounds.bottom} <= $viewportHeight)",
            joystickBounds.bottom <= viewportHeight,
        )
    }

    @Test
    fun captureSnapshotPreviewWithHideHudPreservesHudLowerOffsetActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = SnapshotHudTrackingRenderEngine(initialHudId = 42L)
        val wornHud = HudOption(localId = 42L, label = "Mesh Body HUD", pointId = 31, pointName = "HUD Center 2")
        lateinit var state: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
                    displayedHud = wornHud.localId,
                    wornHuds = listOf(wornHud),
                )
                with(state) {
                    WorldToolAndSessionEffects()
                }
            }
        }

        val originalShowHud = state.host.showHudInSnapshot.value
        try {
            composeRule.runOnUiThread {
                state.surfaceViewRef = WorldSurfaceView(app)
                state.host.setShowHudInSnapshot(false)
                state.hudLowerOffsetActive = true
            }
            composeRule.waitForIdle()
            assertTrue("Precondition: hudLowerOffsetActive should be enabled", state.hudLowerOffsetActive)

            composeRule.runOnUiThread {
                state.retakeSnapshotPreview()
            }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.waitForIdle()

            assertEquals("Snapshot capture must temporarily suppress worn HUDs", 1, renderer.suppressCalls)
            assertEquals("Snapshot capture must restore temporary HUD suppression", 1, renderer.restoreCalls)
            assertEquals("Displayed HUD must be restored after snapshot capture", 42L, state.displayedHud)
            assertFalse("isSuppressingHudForSnapshot must reset to false after capture", state.isSuppressingHudForSnapshot)
            assertTrue(
                "hudLowerOffsetActive must be preserved across temporary snapshot HUD suppression",
                state.hudLowerOffsetActive,
            )

            // Detaching/hiding the HUD outside snapshot capture must still reset hudLowerOffsetActive.
            composeRule.runOnUiThread {
                state.displayedHud = null
            }
            composeRule.waitForIdle()
        } finally {
            state.host.setShowHudInSnapshot(originalShowHud)
        }
        assertFalse(
            "hudLowerOffsetActive must reset when displayedHud becomes null outside snapshot suppression",
            state.hudLowerOffsetActive,
        )
    }

    @Test
    fun snapshotAnd360CaptureRespectPersistedShowHudToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = SnapshotHudTrackingRenderEngine(initialHudId = 42L)
        val wornHud = HudOption(localId = 42L, label = "Mesh Body HUD", pointId = 31, pointName = "HUD Center 2")
        lateinit var state: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                    displayedHud = wornHud.localId,
                    wornHuds = listOf(wornHud),
                )
            }
        }

        val originalShowHud = state.host.showHudInSnapshot.value
        val originalShowUi = state.host.showUiInSnapshot.value
        try {
            composeRule.runOnUiThread {
                state.surfaceViewRef = WorldSurfaceView(app)
                state.host.setShowHudInSnapshot(true)
                state.host.setShowUiInSnapshot(false)
            }
            composeRule.waitForIdle()

            composeRule.runOnUiThread {
                state.retakeSnapshotPreview()
            }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.waitForIdle()
            assertEquals("showHudInSnapshot=true must keep worn HUDs visible", 0, renderer.suppressCalls)
            assertEquals("showHudInSnapshot=true must not restore unsuppressed HUDs", 0, renderer.restoreCalls)

            composeRule.runOnUiThread {
                state.host.setShowHudInSnapshot(false)
                state.host.setShowUiInSnapshot(true)
                state.trigger360Panorama()
            }
            composeRule.mainClock.advanceTimeBy(500L)
            composeRule.waitForIdle()
            assertEquals("360 panorama must suppress worn HUDs when showHudInSnapshot=false", 1, renderer.suppressCalls)
            assertEquals("360 panorama must restore worn HUDs after capture", 1, renderer.restoreCalls)
            assertFalse("isHidingCaptureOverlaysForSnapshot must stay false for 360 panorama", state.isHidingCaptureOverlaysForSnapshot)
            assertFalse("isSuppressingHudForSnapshot must reset to false after 360 panorama", state.isSuppressingHudForSnapshot)
            assertEquals("Displayed HUD must remain restored after 360 panorama", 42L, state.displayedHud)
        } finally {
            state.host.setShowHudInSnapshot(originalShowHud)
            state.host.setShowUiInSnapshot(originalShowUi)
        }
    }

    @Test
    fun oneHandedUtilityRailControlsMatchRailButtonSizeAt140PercentWithoutBannerOverlap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val viewportWidth = 390.dp
        val viewportHeight = 844.dp
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
            .copy(topEssentialsScale = 1.40f)
        val expectedMinSize = computeScaledTouchTargetDp(scale = 1.40f) // 67.2.dp
        var zenModeActive by mutableStateOf(false)
        var showTopEssentials by mutableStateOf(true)

        composeRule.setContent {
            val metrics = buildOneHandedMetrics(
                widthDp = viewportWidth,
                heightDp = viewportHeight,
                layoutSettings = settings,
                hudAdjustActive = !zenModeActive,
                bannerActive = !zenModeActive,
                bannerHeightDp = 56.dp,
            )
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val state = rememberOneHandedTestWorldScreenState(
                    app = app,
                    renderer = renderer,
                    layoutSettings = settings,
                    hudEditLayoutMode = !zenModeActive,
                )
                state.mcpKillSwitchEngaged = true
                state.zenMode = zenModeActive
                state.hudVisibility = HudClusterVisibilitySettings.DEFAULT.copy(
                    showTopEssentialsBar = showTopEssentials,
                )
                Box(modifier = Modifier.size(viewportWidth, viewportHeight)) {
                    with(state) {
                        WorldHudTopOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                            effectiveCanShowHuds = true,
                            activeTopBanner = if (!zenModeActive) TopCenterBannerKind.HUD_ADJUST else null,
                            activeQuotaAlert = null,
                        )
                    }
                }
            }
        }

        // Standard one-handed rail with MCP kill switch + priority banner
        composeRule.waitForIdle()
        val bannerBounds = composeRule.onNodeWithTag("world_top_center_banner_slot")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val railBounds = composeRule.onNodeWithTag("world_one_handed_utility_rail")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Priority banner bottom (${bannerBounds.bottom}) must stay above utility rail top (${railBounds.top})",
            bannerBounds.bottom <= railBounds.top,
        )
        for (tag in listOf(
            "world_quick_prefs_chip",
            "world_tools_menu_chip",
            "world_mcp_kill_switch_chip",
            "world_zen_toggle",
            "world_one_handed_swap_button",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag height (${bounds.height}) must match railButtonSize ($expectedMinSize)",
                bounds.height >= expectedMinSize - 1.dp,
            )
        }

        // Restore controls mode (top essentials hidden)
        showTopEssentials = false
        composeRule.waitForIdle()
        for (tag in listOf("world_hud_quick_prefs_restore_button", "world_hud_restore_chip")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag height (${bounds.height}) must match railButtonSize ($expectedMinSize)",
                bounds.height >= expectedMinSize - 1.dp,
            )
        }

        // Zen mode rail controls (mute + notifications)
        zenModeActive = true
        composeRule.waitForIdle()
        for (tag in listOf("world_zen_master_mute_button", "world_zen_notifications_button")) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag height (${bounds.height}) must match railButtonSize ($expectedMinSize)",
                bounds.height >= expectedMinSize - 1.dp,
            )
            assertTrue(
                "$tag width (${bounds.width}) must match railButtonSize ($expectedMinSize)",
                bounds.width >= expectedMinSize - 1.dp,
            )
        }
    }
}
