package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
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
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that RLVa `@unsit=n` locks disable
 * `world_action_stand`, `world_action_sit`, `object_dialog_sit`, and `world_radial_slice_sit`
 * with localized locked state descriptions and recompute immediately when `isSeated` or RLVa
 * state changes.
 */
@RunWith(RobolectricTestRunner::class)
class RlvaSitAndStandLocksComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.rlva.clearAll()
        app.host.setRlvaEnabled(false)
        setSeated(session, false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSeated(session: ViewerSession, seated: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_isSeated")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<Boolean>
        flow.value = seated
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        app: TestLinkpointApp,
        selfId: UUID,
        targetObj: SimObject,
        seated: Boolean,
        rlvaEnabled: Boolean,
    ) {
        val session = app.host.session
        session.scene.clear()
        session.scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        session.scene.putForTest(targetObj)

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        val targetFullId = targetObj.fullId
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value =
            if (targetFullId != null) {
                mapOf(targetFullId to ObjectPropertiesInfo(objectId = targetFullId, name = "Lounge Chair", ownerId = selfId))
            } else {
                emptyMap()
            }

        session.rlva.clearAll()
        app.host.setRlvaEnabled(rlvaEnabled)
        setSeated(session, seated)
    }

    @Test
    fun worldActionSheetLocksStandAndSitWhenSeatedUnderUnsitRestrictionAndUnlocksWhenStanding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val chair = SimObject(
            localId = 201L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val standNode = composeRule.onNodeWithTag("world_action_stand")
        val _ = standNode.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            lockedState,
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val sitNode = composeRule.onNodeWithTag("world_action_sit")
        val _ = sitNode.performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            lockedState,
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Transitioning isSeated -> false recomputes sitReach and re-enables Sit immediately.
        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitNode.performScrollTo().assertIsEnabled()
        assertNull(
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Re-seating and disabling RLVa unlocks both Stand and Sit.
        setSeated(app.host.session, true)
        app.host.setRlvaEnabled(false)
        composeRule.waitForIdle()
        val _ = standNode.performScrollTo().assertIsEnabled()
        assertNull(
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = sitNode.performScrollTo().assertIsEnabled()
    }

    @Test
    fun objectDetailsDialogRecomputesSitLockWhenSeatedStateChangesUnderUnsitRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111112")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222223")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333334")
        val chair = SimObject(
            localId = 202L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectDetailsDialog(
                    host = app.host,
                    hit = hit,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val lockedState = app.getString(R.string.world_rlva_locked_state)
        val standNode = composeRule.onNodeWithTag("object_dialog_stand")
        val _ = standNode.assertIsNotEnabled()
        assertEquals(
            lockedState,
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        val sitNode = composeRule.onNodeWithTag("object_dialog_sit")
        val _ = sitNode.assertIsNotEnabled()
        assertEquals(
            lockedState,
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitNode.assertIsEnabled()
        assertNull(
            sitNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Test
    fun worldRadialPieMenuLocksSitSliceWhenSeatedUnderUnsitRestrictionAndUnlocksWhenStanding() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111113")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222224")
        val controllerId = UUID.fromString("33333333-3333-4333-8333-333333333335")
        val chair = SimObject(
            localId = 203L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@unsit=n")

        val hit = PickHit(
            obj = chair,
            distance = 1f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
            screenX = 200f,
            screenY = 400f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenu(
                        host = app.host,
                        hit = hit,
                        onOpenMoreActions = {},
                        onOpenProfile = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sitSlice = composeRule.onNodeWithTag("world_radial_slice_sit")
        val _ = sitSlice.assertIsNotEnabled()
        assertEquals(
            app.getString(R.string.world_action_stand_blocked_rlva),
            sitSlice.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Transitioning isSeated -> false recomputes sitReach and re-enables RadialPieAction.SIT.
        setSeated(app.host.session, false)
        composeRule.waitForIdle()
        val _ = sitSlice.assertIsEnabled()
        assertNull(
            sitSlice.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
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
        val state = remember(renderer, app.host) {
            WorldScreenState(
                host = app.host,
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

    private fun createDockedOverlayTestMetrics(
        dockedTrailingDrawerActive: Boolean = false,
    ): WorldHudLayoutMetrics {
        val widthDp = 411.dp
        val heightDp = 891.dp
        return WorldHudLayoutMetrics(
            maxWidth = widthDp,
            maxHeight = heightDp,
            isCompactPane = false,
            isCompactHeight = false,
            isTabletViewport = false,
            isNarrowActionStack = false,
            isCompactMinimap = false,
            isCompactChatBar = false,
            viewportMaxHeight = heightDp,
            joystickDiameter = 96.dp,
            dpadButtonSize = 48.dp,
            movementButtonSize = 48.dp,
            movementSpacing = 6.dp,
            topEssentialsChipMinHeight = HUD_MIN_TOUCH_TARGET,
            topEssentialsSpacing = 6.dp,
            actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
            actionSpacing = 6.dp,
            chatBarMaxWidth = 360.dp,
            chatBarMinHeight = HUD_MIN_TOUCH_TARGET,
            minimapScale = 1f,
            bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
            pick = null,
            banner = null,
            extraHudPadH = 0.dp,
            extraHudPadTop = 0.dp,
            extraHudPadBottom = 0.dp,
            dockedViewportHostActive = dockedTrailingDrawerActive,
            dockedHostLayout = computeDockedToolHostLayout(
                viewportWidthDp = widthDp,
                viewportHeightDp = heightDp,
                hudTopClearance = 56.dp,
            ),
            dockedTrailingDrawerActive = dockedTrailingDrawerActive,
            trailingDrawerClearance = 0.dp,
            topStartAvailableWidth = 320.dp,
            chatBarVisible = true,
            hudBottomClearance = 0.dp,
            bottomCenterClearance = 0.dp,
            anyBottomSheetExpanded = false,
            protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
            imeBottomInsetDp = 0.dp,
            minimapClearance = WorldMinimapAndBannerClearance(
                minimapTopClearance = 56.dp,
                bottomReservedForMinimap = 0.dp,
                minimapBudget = WorldMinimapBudget(
                    widthDp = 160.dp,
                    canvasSizeDp = 144.dp,
                    totalHeightDp = 180.dp,
                    collapsedToPill = false,
                ),
                topBannerLayout = TopBannerSlotLayout(
                    maxWidthDp = 320.dp,
                    endPaddingDp = 12.dp,
                ),
            ),
            resolved2dClusterPlacements = emptyMap(),
        )
    }

    @Test
    fun worldDockedStandUpButtonDisablesForHud2dEditLayoutAndModalOverlaysWhilePreservingRlvaLock() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111114")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222225")
        val chair = SimObject(
            localId = 204L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = true)
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    worldState.WorldDockedOverlayBand(
                        boxScope = this,
                        metrics = createDockedOverlayTestMetrics(),
                    )
                }
            }
        }
        composeRule.runOnUiThread {
            worldState.connectionState = ConnectionState.CONNECTED
            worldState.isSeated = true
            worldState.rlvaCanUnsit = true
            worldState.hud2dEditLayoutMode = false
            worldState.hudMenuOpen = false
        }
        composeRule.waitForIdle()

        val standNode = composeRule.onNodeWithTag("world_stand_up_button")
        assertFalse(worldState.anyOverlayOpen)
        val _ = standNode.assertIsDisplayed().assertIsEnabled()
        assertNull(standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        // 2D HUD edit layout mode sets anyOverlayOpen = true and hides WorldDockedOverlayBand
        // while preserving seated state so Stand Up returns on exit.
        composeRule.runOnUiThread {
            worldState.hud2dEditLayoutMode = true
        }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        assertTrue(worldState.isSeated)
        standNode.assertDoesNotExist()

        // Modal overlays (such as the HUD menu) keep Stand Up visible but disabled without RLVa lock semantics.
        composeRule.runOnUiThread {
            worldState.hud2dEditLayoutMode = false
            worldState.hudMenuOpen = true
        }
        composeRule.waitForIdle()
        assertTrue(worldState.anyOverlayOpen)
        val _ = standNode.assertIsDisplayed().assertIsNotEnabled()
        assertNull(standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        // Clearing overlays and applying RLVa @unsit=n preserves the localized RLVa locked state description.
        composeRule.runOnUiThread {
            worldState.hudMenuOpen = false
            worldState.rlvaCanUnsit = false
        }
        composeRule.waitForIdle()
        assertFalse(worldState.anyOverlayOpen)
        val _ = standNode.assertIsDisplayed().assertIsNotEnabled()
        assertEquals(
            app.getString(R.string.world_rlva_locked_state),
            standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // Removing the RLVa lock re-enables Stand Up.
        composeRule.runOnUiThread {
            worldState.rlvaCanUnsit = true
        }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed().assertIsEnabled()
        assertNull(standNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    fun worldDockedOverlayBandHidesStandUpAndQuickTouchBannerDuringEditAndCaptureFlows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111115")
        val chairId = UUID.fromString("22222222-2222-4222-8222-222222222226")
        val chair = SimObject(
            localId = 205L,
            fullId = chairId,
            position = Vec3(129f, 128f, 25f),
        )
        configureSession(app, selfId, chair, seated = true, rlvaEnabled = false)
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var worldState: WorldScreenState
        val touchHit = PickHit(
            obj = chair,
            distance = 1.5f,
            worldPoint = chair.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = chairId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                worldState = rememberTestWorldScreenState(app = app, renderer = renderer)
                val baseMetrics = createDockedOverlayTestMetrics()
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    worldState.WorldDockedOverlayBand(
                        boxScope = this,
                        metrics = baseMetrics.copy(banner = worldState.quickTouchBanner),
                    )
                }
            }
        }
        composeRule.runOnUiThread {
            worldState.connectionState = ConnectionState.CONNECTED
            worldState.isSeated = true
            worldState.quickTouchBanner = touchHit to "Touched Chair"
        }
        composeRule.waitForIdle()

        val standNode = composeRule.onNodeWithTag("world_stand_up_button")
        val bannerNode = composeRule.onNodeWithTag("world_quick_touch_banner")
        val _ = standNode.assertIsDisplayed()
        val _ = bannerNode.assertIsDisplayed()

        // 1. 2D HUD edit layout mode hides both while preserving isSeated and quickTouchBanner.
        composeRule.runOnUiThread { worldState.hud2dEditLayoutMode = true }
        composeRule.waitForIdle()
        standNode.assertDoesNotExist()
        bannerNode.assertDoesNotExist()
        assertTrue(worldState.isSeated)
        assertEquals("Touched Chair", worldState.quickTouchBanner?.second)

        composeRule.runOnUiThread { worldState.hud2dEditLayoutMode = false }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed()
        val _ = bannerNode.assertIsDisplayed()

        // 2. UI snapshot overlay hiding hides both.
        composeRule.runOnUiThread { worldState.isHidingCaptureOverlaysForSnapshot = true }
        composeRule.waitForIdle()
        standNode.assertDoesNotExist()
        bannerNode.assertDoesNotExist()

        composeRule.runOnUiThread { worldState.isHidingCaptureOverlaysForSnapshot = false }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed()
        val _ = bannerNode.assertIsDisplayed()

        // 3. Snapshot preview hides both.
        composeRule.runOnUiThread { worldState.showSnapshotPreview = true }
        composeRule.waitForIdle()
        standNode.assertDoesNotExist()
        bannerNode.assertDoesNotExist()

        composeRule.runOnUiThread { worldState.showSnapshotPreview = false }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed()
        val _ = bannerNode.assertIsDisplayed()

        // 4. 360 panorama capture hides both and restores on exit.
        composeRule.runOnUiThread { worldState.capturing360 = true }
        composeRule.waitForIdle()
        standNode.assertDoesNotExist()
        bannerNode.assertDoesNotExist()

        composeRule.runOnUiThread { worldState.capturing360 = false }
        composeRule.waitForIdle()
        val _ = standNode.assertIsDisplayed()
        val _ = bannerNode.assertIsDisplayed()
    }
}
