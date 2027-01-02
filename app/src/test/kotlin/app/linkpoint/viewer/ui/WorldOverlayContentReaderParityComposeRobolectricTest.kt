package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelBudgetFootprint
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPack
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldOverlayContentReaderParityComposeRobolectricTest {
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

    private fun createTabletHudMetrics(
        viewportWidth: Dp,
        viewportHeight: Dp,
    ): WorldHudLayoutMetrics {
        val bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT)
        val dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = viewportWidth,
            viewportHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
        )
        val minimapClearance = computeMinimapAndBannerClearance(
            viewportWidthDp = viewportWidth,
            viewportMaxHeightDp = viewportHeight,
            hudTopClearance = 56.dp,
            hudBottomClearance = 96.dp,
            measuredBannerHeight = 0.dp,
            isCompactPhone = false,
            bannerActive = false,
            camFlyOnTrailingEdge = true,
            measuredActionClusterHeight = 96.dp,
            measuredMovementPadHeight = 112.dp,
            isNarrowActionStack = false,
            useDpad = false,
            autoHideWhenIdle = false,
            movementPadRevealed = true,
            joystickDiameterDp = 112.dp,
            zenMode = false,
            imeVisible = false,
            minimapScale = 1f,
            extraHorizontalInsetDp = 0.dp,
            minimapVisible = false,
            minimapPanned = false,
            anyBottomSheetExpanded = false,
            trailingDrawerClearance = 0.dp,
        )
        return WorldHudLayoutMetrics(
            maxWidth = viewportWidth,
            maxHeight = viewportHeight,
            isCompactPane = false,
            isCompactHeight = false,
            isTabletViewport = true,
            isNarrowActionStack = false,
            isCompactMinimap = false,
            isCompactChatBar = false,
            viewportMaxHeight = viewportHeight,
            joystickDiameter = 112.dp,
            dpadButtonSize = 48.dp,
            movementButtonSize = 48.dp,
            movementSpacing = 6.dp,
            topEssentialsChipMinHeight = 48.dp,
            topEssentialsSpacing = 6.dp,
            actionChipMinHeight = 48.dp,
            actionSpacing = 6.dp,
            chatBarMaxWidth = 380.dp,
            chatBarMinHeight = 48.dp,
            minimapScale = 1f,
            bottomSlots = bottomSlots,
            pick = null,
            banner = null,
            extraHudPadH = 0.dp,
            extraHudPadTop = 0.dp,
            extraHudPadBottom = 0.dp,
            dockedViewportHostActive = false,
            dockedHostLayout = dockedHostLayout,
            dockedTrailingDrawerActive = false,
            trailingDrawerClearance = 0.dp,
            topStartAvailableWidth = viewportWidth - 32.dp,
            chatBarVisible = true,
            hudBottomClearance = 96.dp,
            bottomCenterClearance = 96.dp,
            anyBottomSheetExpanded = false,
            protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
            imeBottomInsetDp = 0.dp,
            minimapClearance = minimapClearance,
            resolved2dClusterPlacements = emptyMap(),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun parcelBudgetFromWorldOverlayHostUses480DpTrailingSheetAndHorizontalTabletRowsAt768Dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        val agentId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val selfIdField = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
        }
        selfIdField.set(app.host.session, agentId)
        val footprint = checkNotNull(ParcelBudgetFootprint.fromBitmap(ByteArray(512) { 0xFF.toByte() }))
        setSessionFlow(app.host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(
            app.host.session,
            "_region",
            RegionInfo(name = "Tablet Sandbox", access = 13, handle = 1_000_000L),
        )
        setSessionFlow(
            app.host.session,
            "_parcel",
            ParcelInfo(
                localId = 1,
                name = "Tablet Builder Parcel",
                description = "",
                areaSqm = 65536,
                ownerId = agentId,
                maxPrims = 500,
                totalPrims = 25,
                musicUrl = "",
                mediaUrl = "",
                budgetFootprint = footprint,
            ),
        )
        setSessionFlow(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        app.host.session.scene.putForTest(
            SimObject(
                localId = 501L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        lateinit var state: WorldScreenState

        composeRule.setContent {
            val metrics = remember { createTabletHudMetrics(viewportWidth = 768.dp, viewportHeight = 1024.dp) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.fillMaxSize()) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle { state.activeTool = ActiveWorldTool.PARCEL_BUDGET }
        composeRule.waitForIdle()
        app.host.requestParcelBudgetRefresh()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.parcelBudgetSnapshotState.value.snapshot.rows.any { it.localId == 501L }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
        assertTrue(
            "PARCEL_BUDGET trailing sheet width (${sheetBounds.width}) should be ~480.dp at 768dp",
            sheetBounds.width in 476.dp..484.dp,
        )

        val xrayBounds = composeRule.onNodeWithTag("parcel_budget_xray_toggle")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        val refreshBounds = composeRule.onNodeWithTag("parcel_budget_refresh_button")
            .performScrollTo()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected horizontal ParcelBudgetActionsRow at 768dp (xray top=${xrayBounds.top}, refresh top=${refreshBounds.top})",
            abs((xrayBounds.top - refreshBounds.top).value) <= 4f,
        )
        assertTrue(
            "Expected Refresh button (${refreshBounds.left}) beside X-Ray button (${xrayBounds.right})",
            refreshBounds.left >= xrayBounds.right,
        )

        if (
            composeRule.onAllNodesWithTag("parcel_budget_inspector_content", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        ) {
            composeRule.onNodeWithTag("parcel_budget_inspector_content")
                .performScrollToNode(hasTestTag("parcel_budget_row_501"))
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Unnamed object")
            .getUnclippedBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("parcel_budget_severity_501")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected horizontal ParcelBudgetObjectRowCard header at 768dp (title top=${titleBounds.top}, badge top=${badgeBounds.top})",
            abs((titleBounds.top - badgeBounds.top).value) <= 12f,
        )
        assertTrue(
            "Expected severity badge (${badgeBounds.left}) beside object title (${titleBounds.right})",
            badgeBounds.left >= titleBounds.right,
        )
    }

    private fun assertDenseToolsUseCenteredModalAt1280Dp(
        layout: LayoutPack,
        expectedWidthDp: Dp,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            val metrics = remember { createTabletHudMetrics(viewportWidth = 1280.dp, viewportHeight = 800.dp) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.fillMaxSize()) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val contentReaderTools = listOf(
            ActiveWorldTool.PARCEL_BUDGET,
            ActiveWorldTool.RLVA_AUDIT,
            ActiveWorldTool.GRIEF_GUARD_TRAY,
            ActiveWorldTool.COMBAT_STATUS,
            ActiveWorldTool.VENUE_PROFILE,
        )
        for (tool in contentReaderTools) {
            composeRule.runOnIdle { state.activeTool = tool }
            composeRule.waitForIdle()

            val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal").getUnclippedBoundsInRoot()
            assertTrue(
                "$tool under ${layout.key} should use ~$expectedWidthDp centered modal at 1280dp (actual=${modalBounds.width})",
                modalBounds.width in (expectedWidthDp - 4.dp)..(expectedWidthDp + 4.dp),
            )
            composeRule.runOnIdle { state.activeTool = ActiveWorldTool.NONE }
            composeRule.waitForIdle()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun denseInspectorsUse560DpContentReaderCenteredModalAt1280Dp() {
        assertDenseToolsUseCenteredModalAt1280Dp(layout = LayoutPacks.DEFAULT, expectedWidthDp = 560.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun denseInspectorsUse520DpContentReaderCenteredModalUnderPressAt1280Dp() {
        assertDenseToolsUseCenteredModalAt1280Dp(layout = LayoutPacks.PRESS, expectedWidthDp = 520.dp)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun lightweightToolsKeepCompactWorldHudDrawerAt1280Dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState

        composeRule.setContent {
            val metrics = remember { createTabletHudMetrics(viewportWidth = 1280.dp, viewportHeight = 800.dp) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.fillMaxSize()) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (tool in listOf(ActiveWorldTool.TOOLS_MENU, ActiveWorldTool.VOICE_MIXER)) {
            composeRule.runOnIdle { state.activeTool = tool }
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").getUnclippedBoundsInRoot()
            assertTrue(
                "$tool must remain <= 360.dp WORLD_HUD_DRAWER at 1280dp (actual=${sheetBounds.width})",
                sheetBounds.width <= 362.dp,
            )
            assertTrue(
                "$tool must not render as adaptive_centered_modal at 1280dp",
                composeRule.onAllNodesWithTag("adaptive_centered_modal", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty(),
            )
            composeRule.runOnIdle { state.activeTool = ActiveWorldTool.NONE }
            composeRule.waitForIdle()
        }
    }
}
