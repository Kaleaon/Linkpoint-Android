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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ViewportModalSheetRegistryComposeRobolectricTest {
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

    private fun testPickHit(
        localId: Long = 9001L,
        fullId: UUID = UUID.randomUUID(),
        simObject: SimObject = SimObject(localId = localId, fullId = fullId),
    ): PickHit = PickHit(
        obj = simObject,
        distance = 3f,
        worldPoint = Vec3(10f, 10f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3.ZERO,
        isAvatar = false,
        fullId = fullId,
    )

    private fun testRentalSignal(): DetectedRentalSignal = DetectedRentalSignal(
        source = RentalDetectionSource.OBJECT_IM,
        kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
        rentBoxId = UUID.randomUUID(),
        rentBoxName = "Harbor Loft Rent Box",
        regionName = "TestRegion",
        amountLinden = 500,
        estimatedCycleDays = 7,
        rawMessage = "Thank you for paying L$500 for 1 week.",
        detectedAtUtcMs = 1_700_000_000_000L,
    )

    private fun populateAllTenModalTargets(
        app: TestLinkpointApp,
        state: WorldScreenState,
        signal: DetectedRentalSignal,
    ): UUID {
        val mediaObjId = UUID.randomUUID()
        val mediaEntry = MediaEntry(
            homeUrl = "about:blank",
            currentUrl = "about:blank",
            controls = SharedMediaLogic.CONTROLS_STANDARD,
            permsControl = ObjectMediaPlayback.PERM_ANYONE,
            permsInteract = ObjectMediaPlayback.PERM_ANYONE,
            autoPlay = true,
        )
        val mediaObj = SimObject(
            localId = 4201L,
            fullId = mediaObjId,
            mediaEntries = listOf(mediaEntry),
            mediaTextureIds = listOf(UUID.randomUUID()),
        )
        app.host.session.scene.putForTest(mediaObj)
        app.host.session.focusObjectMedia(mediaObjId, 0)

        state.sharedMediaTarget = SharedMediaTarget(
            hit = testPickHit(localId = 4201L, fullId = mediaObjId, simObject = mediaObj),
            faceIndex = 0,
            isHud = false,
        )
        state.visualLensTarget = VisualLensSessionTarget.ViewportLens
        state.inspectAvatarAttachmentsTarget = InspectAvatarAttachmentsTarget(
            avatarId = UUID.randomUUID(),
            avatarLocalId = 77L,
            fallbackDisplayName = "Test Resident",
        )
        state.arSpatialInspectorSubject = ArSpatialInspectorSubject.OfflineBuild(
            title = "Test Build",
            prims = emptyList(),
            boundsSizeMeters = Vec3(1f, 1f, 1f),
            landImpact = 1,
        )
        state.inspectedSpatialPinId = UUID.randomUUID()
        state.editorSpatialPinDraft = SpatialPinEditorDraft(
            existingPin = null,
            regionName = "TestRegion",
            x = 128f,
            y = 128f,
            z = 25f,
            gridKey = "test-grid",
        )
        state.quickBuyTarget = testPickHit(localId = 4202L)
        state.toolbarButtonsPickerEdge = HudToolbarDockEdge.BOTTOM
        state.showTextureConsoleSheet = true
        state.pendingLeasePrompt = signal
        return mediaObjId
    }

    private fun assertAllNineTransientModalTargetsCleared(state: WorldScreenState) {
        assertNull("sharedMediaTarget must be cleared", state.sharedMediaTarget)
        assertNull("visualLensTarget must be cleared", state.visualLensTarget)
        assertNull("inspectAvatarAttachmentsTarget must be cleared", state.inspectAvatarAttachmentsTarget)
        assertNull("arSpatialInspectorSubject must be cleared", state.arSpatialInspectorSubject)
        assertNull("inspectedSpatialPinId must be cleared", state.inspectedSpatialPinId)
        assertNull("editorSpatialPinDraft must be cleared", state.editorSpatialPinDraft)
        assertNull("quickBuyTarget must be cleared", state.quickBuyTarget)
        assertNull("toolbarButtonsPickerEdge must be cleared", state.toolbarButtonsPickerEdge)
        assertFalse("showTextureConsoleSheet must be cleared", state.showTextureConsoleSheet)
    }

    private fun createTestWorldHudMetrics(): WorldHudLayoutMetrics {
        val viewportWidth = 1280.dp
        val viewportHeight = 800.dp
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
            chatBarMaxWidth = 420.dp,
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
            topStartAvailableWidth = 480.dp,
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

    @Test
    fun enterHud2dEditLayoutModeClearsAllNineTransientModalsAndMediaFocusWhilePreservingLeasePrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val signal = testRentalSignal()

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val mediaObjId = populateAllTenModalTargets(app = app, state = state, signal = signal)
        val focusedBefore = runBlocking {
            app.host.session.observeObjectMediaState(mediaObjId, 0).first().impl?.focused == true
        }
        assertTrue("SharedMedia focus must be active before entering 2D edit mode", focusedBefore)
        assertTrue(state.anyNon2dEditOverlayOpen)

        composeRule.runOnIdle {
            state.enterHud2dEditLayoutMode()
        }
        composeRule.waitForIdle()

        assertTrue("2D HUD edit mode must be active", state.hud2dEditLayoutMode)
        assertAllNineTransientModalTargetsCleared(state)
        assertEquals("pendingLeasePrompt must be preserved without dismissal", signal, state.pendingLeasePrompt)
        val focusedAfter = runBlocking {
            app.host.session.observeObjectMediaState(mediaObjId, 0).first().impl?.focused == true
        }
        assertFalse("clearObjectMediaFocus must run when sharedMediaTarget is cleared", focusedAfter)
        assertFalse(
            "Deferred lease prompt must not keep anyNon2dEditOverlayOpen true during 2D HUD edit mode",
            state.anyNon2dEditOverlayOpen,
        )
    }

    @Test
    fun pendingHud2dEditLayoutRequestClearsAllNineTransientModalsAndPreservesLeasePrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val signal = testRentalSignal()

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
            with(state) {
                SyncSessionAndHudSettings()
            }
        }
        composeRule.waitForIdle()

        val mediaObjId = populateAllTenModalTargets(app = app, state = state, signal = signal)
        composeRule.runOnIdle {
            app.host.requestHud2dEditLayoutMode()
        }
        composeRule.waitForIdle()

        assertTrue("Settings deep-link must activate 2D HUD edit mode", state.hud2dEditLayoutMode)
        assertAllNineTransientModalTargetsCleared(state)
        assertEquals("pendingLeasePrompt must remain deferred across deep-link edit entry", signal, state.pendingLeasePrompt)
        val focusedAfter = runBlocking {
            app.host.session.observeObjectMediaState(mediaObjId, 0).first().impl?.focused == true
        }
        assertFalse("clearObjectMediaFocus must run via pendingHud2dEditLayoutRequest", focusedAfter)
    }

    @Test
    fun anyNon2dEditOverlayOpenAndWorldInputSuppressionTrackAllTenModalsAndReleaseWhenIsolated() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val signal = testRentalSignal()

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
        }
        composeRule.waitForIdle()

        val openEachModal: List<Pair<String, () -> Unit>> = listOf(
            "sharedMediaTarget" to {
                state.sharedMediaTarget = SharedMediaTarget(hit = testPickHit(), faceIndex = 0)
            },
            "visualLensTarget" to {
                state.visualLensTarget = VisualLensSessionTarget.ViewportLens
            },
            "inspectAvatarAttachmentsTarget" to {
                state.inspectAvatarAttachmentsTarget = InspectAvatarAttachmentsTarget(
                    avatarId = UUID.randomUUID(),
                    avatarLocalId = 88L,
                    fallbackDisplayName = "Resident",
                )
            },
            "arSpatialInspectorSubject" to {
                state.arSpatialInspectorSubject = ArSpatialInspectorSubject.OfflineBuild(
                    title = "Build",
                    prims = emptyList(),
                    boundsSizeMeters = Vec3(1f, 1f, 1f),
                    landImpact = 1,
                )
            },
            "inspectedSpatialPinId" to {
                state.inspectedSpatialPinId = UUID.randomUUID()
            },
            "editorSpatialPinDraft" to {
                state.editorSpatialPinDraft = SpatialPinEditorDraft(
                    existingPin = null,
                    regionName = "Region",
                    x = 10f,
                    y = 10f,
                    z = 25f,
                    gridKey = "grid",
                )
            },
            "quickBuyTarget" to {
                state.quickBuyTarget = testPickHit()
            },
            "toolbarButtonsPickerEdge" to {
                state.toolbarButtonsPickerEdge = HudToolbarDockEdge.LEFT
            },
            "showTextureConsoleSheet" to {
                state.showTextureConsoleSheet = true
            },
            "pendingLeasePrompt" to {
                state.pendingLeasePrompt = signal
            },
        )

        for ((name, openModal) in openEachModal) {
            composeRule.runOnIdle {
                state.dismissTransientViewportModalSheets()
                state.pendingLeasePrompt = null
                state.zenMode = false
                state.capturingPhoto = false
                state.isInPip = false
            }
            assertFalse("Baseline anyNon2dEditOverlayOpen must be false before $name", state.anyNon2dEditOverlayOpen)
            assertFalse("Baseline worldInputOverlaySuppressed must be false before $name", state.worldInputOverlaySuppressed)

            composeRule.runOnIdle { openModal() }
            assertTrue("anyNon2dEditOverlayOpen must be true when $name is visible", state.anyNon2dEditOverlayOpen)
            assertTrue("worldInputOverlaySuppressed must be true when $name is visible", state.worldInputOverlaySuppressed)

            composeRule.runOnIdle { state.zenMode = true }
            assertFalse("Zen mode must release anyNon2dEditOverlayOpen when $name is hidden", state.anyNon2dEditOverlayOpen)
            assertFalse("Zen mode must release worldInputOverlaySuppressed when $name is hidden", state.worldInputOverlaySuppressed)

            composeRule.runOnIdle {
                state.zenMode = false
                state.capturingPhoto = true
            }
            assertFalse("Photo capture must release anyNon2dEditOverlayOpen when $name is hidden", state.anyNon2dEditOverlayOpen)
            assertFalse("Photo capture must release worldInputOverlaySuppressed when $name is hidden", state.worldInputOverlaySuppressed)

            composeRule.runOnIdle {
                state.capturingPhoto = false
                state.isInPip = true
            }
            assertFalse("PiP must release anyNon2dEditOverlayOpen when $name is hidden", state.anyNon2dEditOverlayOpen)
            assertFalse("PiP must release worldInputOverlaySuppressed when $name is hidden", state.worldInputOverlaySuppressed)
        }
    }

    @Test
    fun landWatchdogLeasePromptHostDefersDuringIsolatedModesAndResumesCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val signal = testRentalSignal()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                if (state.viewportOverlayIsolationState.allows(ViewportOverlayTier.MODAL_SHEET)) {
                    LandWatchdogLeasePromptHost(host = app.host, signal = state.pendingLeasePrompt)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            state.pendingLeasePrompt = signal
        }
        composeRule.waitForIdle()
        assertTrue(
            "Lease prompt dialog should be composed in normal viewport mode",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )

        composeRule.runOnIdle { state.zenMode = true }
        composeRule.waitForIdle()
        assertTrue(
            "Lease prompt dialog must not compose in Zen mode",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isEmpty(),
        )
        assertEquals("Zen mode must not clear pendingLeasePrompt", signal, state.pendingLeasePrompt)

        composeRule.runOnIdle {
            state.zenMode = false
            state.enterHud2dEditLayoutMode()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Lease prompt dialog must not compose in 2D HUD edit mode",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isEmpty(),
        )
        assertEquals("2D HUD edit mode must not clear pendingLeasePrompt", signal, state.pendingLeasePrompt)

        composeRule.runOnIdle {
            state.exitHud2dEditLayoutMode()
            state.capturingPhoto = true
        }
        composeRule.waitForIdle()
        assertTrue(
            "Lease prompt dialog must not compose during photo capture",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isEmpty(),
        )

        composeRule.runOnIdle { state.capturingPhoto = false }
        composeRule.waitForIdle()
        assertTrue(
            "Lease prompt dialog must reappear once normal viewport mode resumes",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun overlayHostsGateModalSheetsByModalSheetIsolationTierAtRuntime() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val signal = testRentalSignal()

        composeRule.setContent {
            val metrics = remember { createTestWorldHudMetrics() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                Box(modifier = Modifier.size(1280.dp, 800.dp)) {
                    with(state) {
                        WorldModalToolSheetHost(boxScope = this@Box, metrics = metrics)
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

        // 1. WorldOverlaySheetHost: HudToolbarToyboxSheet respects MODAL_SHEET isolation tier.
        composeRule.runOnIdle {
            state.toolbarButtonsPickerEdge = HudToolbarDockEdge.BOTTOM
        }
        composeRule.waitForIdle()
        assertTrue(
            "HudToolbarToyboxSheet must compose in normal viewport mode",
            composeRule.onAllNodesWithTag("hud_toolbar_toybox_sheet").fetchSemanticsNodes().isNotEmpty(),
        )

        composeRule.runOnIdle { state.capturingPhoto = true }
        composeRule.waitForIdle()
        assertTrue(
            "HudToolbarToyboxSheet must hide during photo capture",
            composeRule.onAllNodesWithTag("hud_toolbar_toybox_sheet").fetchSemanticsNodes().isEmpty(),
        )

        composeRule.runOnIdle {
            state.capturingPhoto = false
            state.isInPip = true
        }
        composeRule.waitForIdle()
        assertTrue(
            "HudToolbarToyboxSheet must hide in PiP",
            composeRule.onAllNodesWithTag("hud_toolbar_toybox_sheet").fetchSemanticsNodes().isEmpty(),
        )

        composeRule.runOnIdle {
            state.isInPip = false
            state.toolbarButtonsPickerEdge = null
        }
        composeRule.waitForIdle()

        // 2. WorldHudBottomControlsOverlay: SpatialPinEditorSheet respects MODAL_SHEET isolation tier.
        composeRule.runOnIdle {
            state.editorSpatialPinDraft = SpatialPinEditorDraft(
                existingPin = null,
                regionName = "TestRegion",
                x = 128f,
                y = 128f,
                z = 25f,
                gridKey = "test-grid",
            )
        }
        composeRule.waitForIdle()
        assertTrue(
            "SpatialPinEditorSheet must compose in normal viewport mode",
            composeRule.onAllNodesWithTag("spatial_pin_editor_sheet").fetchSemanticsNodes().isNotEmpty(),
        )

        composeRule.runOnIdle { state.capturingPhoto = true }
        composeRule.waitForIdle()
        assertTrue(
            "SpatialPinEditorSheet must hide during photo capture",
            composeRule.onAllNodesWithTag("spatial_pin_editor_sheet").fetchSemanticsNodes().isEmpty(),
        )

        composeRule.runOnIdle {
            state.capturingPhoto = false
            state.isInPip = true
        }
        composeRule.waitForIdle()
        assertTrue(
            "SpatialPinEditorSheet must hide in PiP",
            composeRule.onAllNodesWithTag("spatial_pin_editor_sheet").fetchSemanticsNodes().isEmpty(),
        )

        composeRule.runOnIdle {
            state.isInPip = false
            state.editorSpatialPinDraft = null
        }
        composeRule.waitForIdle()

        // 3. WorldHudTopOverlay: LandWatchdogLeasePromptHost defers without losing pendingLeasePrompt.
        composeRule.runOnIdle {
            state.pendingLeasePrompt = signal
        }
        composeRule.waitForIdle()
        assertTrue(
            "LandWatchdogLeasePromptHost must compose in WorldHudTopOverlay during normal mode",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )

        composeRule.runOnIdle { state.capturingPhoto = true }
        composeRule.waitForIdle()
        assertTrue(
            "LandWatchdogLeasePromptHost must hide in WorldHudTopOverlay during photo capture",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isEmpty(),
        )
        assertEquals("pendingLeasePrompt must remain preserved while hidden", signal, state.pendingLeasePrompt)

        composeRule.runOnIdle { state.capturingPhoto = false }
        composeRule.waitForIdle()
        assertTrue(
            "LandWatchdogLeasePromptHost must reappear in WorldHudTopOverlay when photo capture ends",
            composeRule.onAllNodesWithText(signal.rentBoxName, substring = true).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
