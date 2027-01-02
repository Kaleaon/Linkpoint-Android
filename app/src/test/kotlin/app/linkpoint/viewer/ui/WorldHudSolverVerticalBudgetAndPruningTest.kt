package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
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

/**
 * Behavioral Robolectric tests verifying:
 * - [WorldScreenState.solveActive2dClusterLayout] excludes `ACTION_CLUSTER` when
 *   [shouldShowWorldActionClusterForVerticalBudget] is false on short viewports (640x160dp,
 *   720x175dp), eliminating phantom BottomEnd deflections while preserving edit-mode previews.
 * - [WorldScreenState.solveActive2dClusterLayout] threads [DensityProfile] into default obstacle
 *   bounds across `COMPACT`, `STANDARD`, and `COMFORTABLE`.
 * - [WorldScreenState.clearHud2dClusterSize] and [WorldScreenState.WorldHud2dClusterSlot]'s
 *   `DisposableEffect` prune stale cached entries from `hud2dClusterSizesDp` on unmount.
 */
@RunWith(RobolectricTestRunner::class)
class WorldHudSolverVerticalBudgetAndPruningTest {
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
    fun shortViewportsExcludeHiddenActionClusterAndEliminatePhantomBottomEndDeflection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        lateinit var state: WorldScreenState

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val testViewports = listOf(640.dp to 160.dp, 720.dp to 175.dp)
        val topClearance = 64.dp
        val bottomClearance = 68.dp

        for ((viewportW, viewportH) in testViewports) {
            val hasVerticalRoom = shouldShowWorldActionClusterForVerticalBudget(
                viewportHeightDp = viewportH,
                hudTopClearanceDp = topClearance,
                hudBottomClearanceDp = bottomClearance,
                actionChipMinHeightDp = HUD_MIN_TOUCH_TARGET,
                hud2dEditLayoutMode = false,
            )
            assertFalse(
                "Expected vertical budget to hide ACTION_CLUSTER on ${viewportW}x$viewportH",
                hasVerticalRoom,
            )

            composeRule.runOnUiThread {
                state.hudVisibility = HudClusterVisibilitySettings(
                    showTopEssentialsBar = false,
                    showMovementPad = false,
                    showActionCluster = true,
                    showBottomChatBar = false,
                    showMiniMap = false,
                    performanceMonitorEnabled = true,
                )
                state.perfMonitorEnabled = true
                state.hud2dEditLayoutMode = false
                state.hudOverlayLayout = HudOverlayLayoutSettings(
                    landscapeClusterPositions = mapOf(
                        Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(1f, 1f),
                    ),
                )
                state.reportHud2dClusterSize(Hud2dClusterId.PERF_LAG, 96f, 48f)
                // Seed a stale ACTION_CLUSTER measurement to prove vertical budget still excludes it.
                state.reportHud2dClusterSize(Hud2dClusterId.ACTION_CLUSTER, 84f, 64f)
            }
            composeRule.waitForIdle()

            val solution = state.solveActive2dClusterLayout(
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                anyBottomSheetExpanded = false,
                dockedTrailingDrawerActive = false,
                chatBarVisible = false,
                liveCaptionHeightPx = 0,
                protectedTopEndBounds = HudRect(viewportW.value - 56f, 8f, viewportW.value - 8f, 56f),
                trailingDrawerClearance = 0.dp,
                hudBottomClearanceDp = bottomClearance,
                hasVerticalRoomForActionCluster = hasVerticalRoom,
                densityProfile = DensityProfile.STANDARD,
            )

            val previewContext = requireNotNull(solution.previewContext)
            assertTrue(
                "Hidden ACTION_CLUSTER must not produce any fixedObstacles on ${viewportW}x$viewportH: ${previewContext.fixedObstacles}",
                previewContext.fixedObstacles.isEmpty(),
            )
            assertTrue(
                "Hidden ACTION_CLUSTER must not appear in activeSpecs on ${viewportW}x$viewportH",
                previewContext.clusters.none { it.clusterId == Hud2dClusterId.ACTION_CLUSTER },
            )
            val perfPlacement = requireNotNull(solution.placements[Hud2dClusterId.PERF_LAG])
            assertEquals(
                "Custom BottomEnd cluster must snap directly to safeArea.right with zero phantom deflection on ${viewportW}x$viewportH",
                previewContext.safeArea.right,
                perfPlacement.bounds.right,
                0.01f,
            )
            assertEquals(
                "Custom BottomEnd cluster must snap directly to safeArea.bottom with zero phantom deflection on ${viewportW}x$viewportH",
                previewContext.safeArea.bottom,
                perfPlacement.bounds.bottom,
                0.01f,
            )

            // In edit mode, ACTION_CLUSTER remains active regardless of vertical budget.
            composeRule.runOnUiThread {
                state.hud2dEditLayoutMode = true
            }
            composeRule.waitForIdle()
            val editSolution = state.solveActive2dClusterLayout(
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                anyBottomSheetExpanded = false,
                dockedTrailingDrawerActive = false,
                chatBarVisible = false,
                liveCaptionHeightPx = 0,
                protectedTopEndBounds = HudRect(viewportW.value - 56f, 8f, viewportW.value - 8f, 56f),
                trailingDrawerClearance = 0.dp,
                hudBottomClearanceDp = bottomClearance,
                hasVerticalRoomForActionCluster = false,
                densityProfile = DensityProfile.STANDARD,
            )
            assertTrue(
                "Edit mode must keep ACTION_CLUSTER active on ${viewportW}x$viewportH",
                editSolution.previewContext?.clusters?.any { it.clusterId == Hud2dClusterId.ACTION_CLUSTER } == true,
            )
        }
    }

    @Test
    fun solveActive2dClusterLayoutThreadsDensityProfileIntoDefaultObstacles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        lateinit var state: WorldScreenState

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val viewportW = 800.dp
        val viewportH = 480.dp
        val bottomClearance = 64.dp

        composeRule.runOnUiThread {
            state.hudVisibility = HudClusterVisibilitySettings(
                showTopEssentialsBar = true,
                showMovementPad = true,
                showActionCluster = true,
                showBottomChatBar = false,
                showMiniMap = false,
                performanceMonitorEnabled = false,
                showRenderStats = false,
                showLagMeter = false,
            )
            state.perfMonitorEnabled = false
            state.hud2dEditLayoutMode = false
            state.hudOverlayLayout = HudOverlayLayoutSettings(
                landscapeClusterPositions = mapOf(
                    Hud2dClusterId.HOP_ITINERARY to Hud2dClusterPosition(0.5f, 0.5f),
                ),
            )
            state.reportHud2dClusterSize(Hud2dClusterId.TOP_ESSENTIALS, 220f, 48f)
            state.reportHud2dClusterSize(Hud2dClusterId.MOVEMENT_PAD, 120f, 120f)
            state.reportHud2dClusterSize(Hud2dClusterId.ACTION_CLUSTER, 84f, 96f)
            state.reportHud2dClusterSize(Hud2dClusterId.HOP_ITINERARY, 180f, 48f)
        }
        composeRule.waitForIdle()

        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(profile)
            val solution = state.solveActive2dClusterLayout(
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                anyBottomSheetExpanded = false,
                dockedTrailingDrawerActive = false,
                chatBarVisible = false,
                liveCaptionHeightPx = 0,
                protectedTopEndBounds = HudRect(744f, 8f, 792f, 56f),
                trailingDrawerClearance = 0.dp,
                hudBottomClearanceDp = bottomClearance,
                hopItineraryActive = true,
                hasVerticalRoomForActionCluster = true,
                densityProfile = profile,
            )
            val obstacles = requireNotNull(solution.previewContext).fixedObstacles

            val expectedTop = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                viewportWidthDp = viewportW.value,
                viewportHeightDp = viewportH.value,
                clusterWidthDp = 220f,
                clusterHeightDp = 48f,
                topStartEndPaddingDp = state.topStartEndPadding.value,
                hudBottomClearanceDp = bottomClearance.value,
                densityProfile = profile,
            )
            val expectedPad = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportW.value,
                viewportHeightDp = viewportH.value,
                clusterWidthDp = 120f,
                clusterHeightDp = 120f,
                hudBottomClearanceDp = bottomClearance.value,
                densityProfile = profile,
            )
            val expectedAction = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportW.value,
                viewportHeightDp = viewportH.value,
                clusterWidthDp = 84f,
                clusterHeightDp = 96f,
                hudBottomClearanceDp = bottomClearance.value,
                densityProfile = profile,
            )

            assertTrue(
                "Expected TOP_ESSENTIALS obstacle with ${tokens.textButtonHorizontalPadding}/${tokens.menuItemVerticalPadding} for $profile",
                obstacles.contains(expectedTop),
            )
            assertTrue(
                "Expected MOVEMENT_PAD obstacle with ${tokens.screenPadding} edge padding for $profile",
                obstacles.contains(expectedPad),
            )
            assertTrue(
                "Expected ACTION_CLUSTER obstacle with ${tokens.screenPadding} edge padding for $profile",
                obstacles.contains(expectedAction),
            )
        }
    }

    @Test
    fun unmountingActionClusterSlotPrunesCachedSizeFromHud2dClusterSizesDp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        var showActionSlot by mutableStateOf(true)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                val metrics = WorldHudLayoutMetrics(
                    maxWidth = 640.dp,
                    maxHeight = if (showActionSlot) 400.dp else 160.dp,
                    isCompactPane = false,
                    isCompactHeight = !showActionSlot,
                    isTabletViewport = false,
                    isNarrowActionStack = false,
                    isCompactMinimap = false,
                    isCompactChatBar = false,
                    viewportMaxHeight = if (showActionSlot) 400.dp else 160.dp,
                    joystickDiameter = 112.dp,
                    dpadButtonSize = 48.dp,
                    movementButtonSize = 48.dp,
                    movementSpacing = 6.dp,
                    topEssentialsChipMinHeight = 48.dp,
                    topEssentialsSpacing = 6.dp,
                    actionChipMinHeight = 48.dp,
                    actionSpacing = 6.dp,
                    chatBarMaxWidth = 360.dp,
                    chatBarMinHeight = 48.dp,
                    minimapScale = 1f,
                    bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
                    pick = null,
                    banner = null,
                    extraHudPadH = 0.dp,
                    extraHudPadTop = 0.dp,
                    extraHudPadBottom = 0.dp,
                    dockedViewportHostActive = false,
                    dockedHostLayout = DockedToolHostLayout(
                        placement = DockedToolHostPlacement.BOTTOM_SHEET,
                        widthDp = 360.dp,
                        maxHeightDp = 240.dp,
                        topClearanceDp = 64.dp,
                        trailingReservedWidthDp = 0.dp,
                        isShortViewport = !showActionSlot,
                    ),
                    dockedTrailingDrawerActive = false,
                    trailingDrawerClearance = 0.dp,
                    topStartAvailableWidth = 400.dp,
                    chatBarVisible = false,
                    hudBottomClearance = 64.dp,
                    bottomCenterClearance = 64.dp,
                    anyBottomSheetExpanded = false,
                    protectedTopEndBounds = HudRect(584f, 8f, 632f, 56f),
                    imeBottomInsetDp = 0.dp,
                    minimapClearance = WorldMinimapAndBannerClearance(
                        minimapTopClearance = 64.dp,
                        bottomReservedForMinimap = 64.dp,
                        minimapBudget = WorldMinimapBudget(
                            widthDp = 120.dp,
                            canvasSizeDp = 112.dp,
                            totalHeightDp = 160.dp,
                            collapsedToPill = false,
                        ),
                        topBannerLayout = TopBannerSlotLayout(
                            startPaddingDp = 12.dp,
                            endPaddingDp = 12.dp,
                            maxWidthDp = 400.dp,
                        ),
                    ),
                    resolved2dClusterPlacements = emptyMap(),
                    active2dOrientation = Hud2dLayoutOrientation.LANDSCAPE,
                )
                Box(modifier = Modifier.size(640.dp, if (showActionSlot) 400.dp else 160.dp)) {
                    if (showActionSlot) {
                        state.WorldHud2dClusterSlot(
                            boxScope = this,
                            metrics = metrics,
                            clusterId = Hud2dClusterId.ACTION_CLUSTER,
                            defaultAlignment = Alignment.BottomEnd,
                            modifier = Modifier,
                        ) {
                            Box(modifier = Modifier.size(84.dp, 64.dp))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotNull(
            "Mounted ACTION_CLUSTER slot must populate hud2dClusterSizesDp",
            state.hud2dClusterSizesDp[Hud2dClusterId.ACTION_CLUSTER],
        )

        composeRule.runOnUiThread {
            showActionSlot = false
        }
        composeRule.waitForIdle()

        assertNull(
            "Unmounting ACTION_CLUSTER slot must prune hud2dClusterSizesDp entry",
            state.hud2dClusterSizesDp[Hud2dClusterId.ACTION_CLUSTER],
        )
    }
}
