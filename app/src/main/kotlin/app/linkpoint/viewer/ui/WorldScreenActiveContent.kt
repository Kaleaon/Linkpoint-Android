package app.linkpoint.viewer.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.resolveActiveDisplayRotation
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

@Composable
internal fun WorldScreenActiveContent(
    host: ViewerHost,
    selection: Pair<WorldRenderEngine, RenderBackendStatus>,
    engineHolder: Array<WorldRenderEngine?>,
    composedRendererHolder: Array<WorldRenderEngine?>,
    ctx: Context,
    focusManager: FocusManager,
    hostWindowView: View,
    scope: CoroutineScope,
    isActiveFlow: MutableStateFlow<Boolean>,
    audioSettings: AudioSettings,
    renderEngineBackend: RenderEngineBackend,
    filamentGraphicsApi: FilamentGraphicsApi,
    renderBackendStatus: RenderBackendStatus,
    isActive: Boolean,
    zenMode: Boolean,
    onToggleZen: () -> Unit,
    onFocusChat: () -> Unit,
    onOpenGraphicsSettings: () -> Unit,
    onOpenHudLayoutSettings: () -> Unit,
    onOpenMoreDestination: (String) -> Unit,
    onOpenWorldMap: () -> Unit,
    isSplitCockpitDocked: Boolean,
    isDesktopFloatersActive: Boolean = false,
    desktopFloaterFocused: Boolean = false,
    desktopModalOverlayOpen: Boolean = false,
    onOpenDockedPane: ((SplitCockpitPane) -> Unit)?,
    onOpenDesktopFloater: ((String) -> Unit)? = null,
    onToggleDesktopFloater: ((String) -> Unit)? = null,
    viewportFocusReturnNonce: Int = 0,
    onFirstViewportFrameReady: () -> Unit,
    desktopCameraHudVisible: Boolean,
    hasDesktopTaskbar: Boolean = false,
    onToggleDesktopCameraHud: (() -> Unit)?,
    onDismissDesktopCameraHud: (() -> Unit)?,
    desktopCameraHudOverlayBridge: DesktopCameraHudOverlayBridge? = null,
    desktopDockedToolOverlayBridge: DesktopDockedToolOverlayBridge? = null,
    onHud2dEditLayoutModeChanged: ((Boolean) -> Unit)? = null,
    onSuppressWorldFloatingOverlaysChanged: ((Boolean) -> Unit)? = null,
) {
    val renderer = selection.first
    val initialDeviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val inputModeManager = LocalInputModeManager.current
    val worldSnackbarHost = LocalSnackbarHostState.current
    val performHaptic = rememberHapticPerformer()
    val performUiAudio = rememberUiAudioPerformer()
    val worldBackPreviewState = rememberPredictiveBackPreviewState()
    val worldReducedMotion = rememberReducedMotionEnabled()
    val dragAndStylusState = remember { WorldDragAndStylusState() }
    val decoupledYawState = remember(host.session) { DecoupledYawAccumulator(host.session.bodyYawRadians) }
    val xrManager = remember(ctx, hostWindowView) {
        OpenXrSessionManager(
            context = ctx,
            displayRotationProvider = { resolveActiveDisplayRotation(ctx, hostWindowView) },
        )
    }
    val gyroViewfinder = remember(ctx, hostWindowView) {
        HandheldGyroViewfinderController(
            context = ctx,
            displayRotationProvider = { resolveActiveDisplayRotation(ctx, hostWindowView) },
        )
    }
    val gyroController = remember(ctx, hostWindowView) {
        GyroCameraController(
            context = ctx,
            displayRotationProvider = { resolveActiveDisplayRotation(ctx, hostWindowView) },
        )
    }
    val selectedSnapshotFormatState = rememberSaveable { mutableStateOf(SnapshotFormat.JPEG) }
    val selectedSnapshotResolutionState = rememberSaveable { mutableStateOf(SnapshotResolution.NATIVE) }
    val compositionGuideModeState = rememberSaveable { mutableStateOf(CompositionGuideMode.OFF) }
    val showAspectFrameMaskState = rememberSaveable { mutableStateOf(false) }
    val customSnapshotSizeState = rememberSaveable(stateSaver = customSnapshotSizeSaver) {
        mutableStateOf(CustomSnapshotSize())
    }
    val phototoolsCaptureModeState = rememberSaveable { mutableStateOf(PhototoolsCaptureMode.PHOTO) }
    val selectedVideoResolutionState = rememberSaveable {
        mutableStateOf(VideoResolution.defaultForTier(initialDeviceTier))
    }
    val selectedVideoAudioModeState = rememberSaveable { mutableStateOf(VideoAudioMode.WORLD_AUDIO) }
    val selectedReplayWindowSecondsState = rememberSaveable {
        mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS)
    }
    val selectedVideoCaptureModeState = rememberSaveable { mutableStateOf(VideoCaptureMode.VIDEO) }
    val selectedTimelapseIntervalMsState = rememberSaveable { mutableStateOf(TimelapseConfig.DEFAULT_INTERVAL_MS) }
    val selectedTimelapseOutputFpsState = rememberSaveable { mutableIntStateOf(TimelapseConfig.DEFAULT_OUTPUT_FPS) }
    val dimScreenDuringTimelapseState = rememberSaveable { mutableStateOf(false) }
    val skyHyperlapseStartPresetState = rememberSaveable { mutableStateOf(SkyHyperlapsePreset.SUNSET) }
    val skyHyperlapseEndPresetState = rememberSaveable { mutableStateOf(SkyHyperlapsePreset.MIDNIGHT) }
    val skyHyperlapseDurationSecondsState = rememberSaveable { mutableIntStateOf(10) }
    val skyHyperlapseCustomStartAzimuthState = rememberSaveable { mutableFloatStateOf(SkyHyperlapsePreset.SUNSET.azimuthDeg) }
    val skyHyperlapseCustomStartElevationState = rememberSaveable { mutableFloatStateOf(SkyHyperlapsePreset.SUNSET.elevationDeg) }
    val skyHyperlapseCustomEndAzimuthState = rememberSaveable { mutableFloatStateOf(SkyHyperlapsePreset.MIDNIGHT.azimuthDeg) }
    val skyHyperlapseCustomEndElevationState = rememberSaveable { mutableFloatStateOf(SkyHyperlapsePreset.MIDNIGHT.elevationDeg) }
    val dockedDetentState = rememberSaveable { mutableStateOf(DockedViewportDetent.EXPANDED) }
    val lastNonPeekDetentState = rememberSaveable { mutableStateOf(DockedViewportDetent.EXPANDED) }
    val activeToolState = rememberSaveable { mutableStateOf(ActiveWorldTool.NONE) }
    val savedBuildStudioTargetSaver = remember(host) {
        buildStudioTargetSaver(
            resolveObject = { localId -> host.session.scene.get(localId) },
            resolveWorldPosition = { obj ->
                host.session.scene.worldTransform(obj)?.first ?: obj.position
            },
        )
    }
    val buildStudioTargetState = rememberSaveable(stateSaver = savedBuildStudioTargetSaver) {
        mutableStateOf<Pair<PickHit?, BuildStudioTab>?>(null)
    }
    val theaterCockpitTabState = rememberSaveable { mutableStateOf(TouchCockpitTab.TRACKPAD) }
    val savedSelectedPickSaver = remember(host) {
        selectedPickSaver(
            resolveObject = { localId -> host.session.scene.get(localId) },
            resolveWorldPosition = { obj ->
                host.session.scene.worldTransform(obj)?.first ?: obj.position
            },
        )
    }
    val selectedPickState = rememberSaveable(stateSaver = savedSelectedPickSaver) {
        mutableStateOf<PickHit?>(null)
    }
    val selectedPickPresentationState = rememberSaveable {
        mutableStateOf(WorldPickPresentation.ACTION_SHEET)
    }
    val savedInspectAvatarAttachmentsTargetSaver = remember(host) {
        inspectAvatarAttachmentsTargetSaver(
            isTargetAvailable = { avatarId, avatarLocalId ->
                avatarId == host.session.selfId ||
                    host.session.scene.get(avatarLocalId) != null ||
                    host.session.scene.findByFullId(avatarId) != null
            },
        )
    }
    val inspectAvatarAttachmentsTargetState = rememberSaveable(
        stateSaver = savedInspectAvatarAttachmentsTargetSaver,
    ) {
        mutableStateOf<InspectAvatarAttachmentsTarget?>(null)
    }

    val state = remember(renderer, host) {
        WorldScreenState(
            host = host,
            renderer = renderer,
            selection = selection,
            engineHolder = engineHolder,
            composedRendererHolder = composedRendererHolder,
            ctx = ctx,
            focusManager = focusManager,
            hostWindowView = hostWindowView,
            scope = scope,
            isActiveFlow = isActiveFlow,
            xrManager = xrManager,
            gyroViewfinder = gyroViewfinder,
            gyroController = gyroController,
            decoupledYawState = decoupledYawState,
            dragAndStylusState = dragAndStylusState,
            worldBackPreviewState = worldBackPreviewState,
            selectedSnapshotFormatState = selectedSnapshotFormatState,
            selectedSnapshotResolutionState = selectedSnapshotResolutionState,
            compositionGuideModeState = compositionGuideModeState,
            showAspectFrameMaskState = showAspectFrameMaskState,
            customSnapshotSizeState = customSnapshotSizeState,
            phototoolsCaptureModeState = phototoolsCaptureModeState,
            selectedVideoResolutionState = selectedVideoResolutionState,
            selectedVideoAudioModeState = selectedVideoAudioModeState,
            selectedReplayWindowSecondsState = selectedReplayWindowSecondsState,
            selectedVideoCaptureModeState = selectedVideoCaptureModeState,
            selectedTimelapseIntervalMsState = selectedTimelapseIntervalMsState,
            selectedTimelapseOutputFpsState = selectedTimelapseOutputFpsState,
            dimScreenDuringTimelapseState = dimScreenDuringTimelapseState,
            skyHyperlapseStartPresetState = skyHyperlapseStartPresetState,
            skyHyperlapseEndPresetState = skyHyperlapseEndPresetState,
            skyHyperlapseDurationSecondsState = skyHyperlapseDurationSecondsState,
            skyHyperlapseCustomStartAzimuthState = skyHyperlapseCustomStartAzimuthState,
            skyHyperlapseCustomStartElevationState = skyHyperlapseCustomStartElevationState,
            skyHyperlapseCustomEndAzimuthState = skyHyperlapseCustomEndAzimuthState,
            skyHyperlapseCustomEndElevationState = skyHyperlapseCustomEndElevationState,
            dockedDetentState = dockedDetentState,
            lastNonPeekDetentState = lastNonPeekDetentState,
            initialIsActive = isActive,
            initialLifecycleResumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
            activeToolState = activeToolState,
            buildStudioTargetState = buildStudioTargetState,
            theaterCockpitTabState = theaterCockpitTabState,
            selectedPickState = selectedPickState,
            selectedPickPresentationState = selectedPickPresentationState,
            inspectAvatarAttachmentsTargetState = inspectAvatarAttachmentsTargetState,
        )
    }

    state.isActive = isActive
    state.zenMode = zenMode
    state.onToggleZen = onToggleZen
    state.onFocusChat = onFocusChat
    state.onOpenGraphicsSettings = onOpenGraphicsSettings
    state.onOpenHudLayoutSettings = onOpenHudLayoutSettings
    state.onOpenMoreDestination = onOpenMoreDestination
    state.onOpenWorldMap = onOpenWorldMap
    state.isSplitCockpitDocked = isSplitCockpitDocked
    state.isDesktopFloatersActive = isDesktopFloatersActive
    state.desktopFloaterFocused = desktopFloaterFocused
    state.desktopModalOverlayOpen = desktopModalOverlayOpen
    state.onOpenDockedPane = onOpenDockedPane
    state.onOpenDesktopFloater = onOpenDesktopFloater
    state.onToggleDesktopFloater = onToggleDesktopFloater
    state.viewportFocusReturnNonce = viewportFocusReturnNonce
    state.onFirstViewportFrameReady = onFirstViewportFrameReady
    state.desktopCameraHudVisible = desktopCameraHudVisible
    state.hasDesktopTaskbar = hasDesktopTaskbar
    state.onToggleDesktopCameraHud = onToggleDesktopCameraHud ?: host::toggleDesktopCameraHudVisible
    state.onDismissDesktopCameraHud = onDismissDesktopCameraHud ?: {
        host.setDesktopCameraHudVisible(false)
    }
    state.desktopCameraHudOverlayBridge = desktopCameraHudOverlayBridge
    state.desktopDockedToolOverlayBridge = desktopDockedToolOverlayBridge
    state.onHud2dEditLayoutModeChanged = onHud2dEditLayoutModeChanged
    state.onSuppressWorldFloatingOverlaysChanged = onSuppressWorldFloatingOverlaysChanged
    state.audioSettings = audioSettings
    state.renderEngineBackend = renderEngineBackend
    state.filamentGraphicsApi = filamentGraphicsApi
    state.renderBackendStatus = renderBackendStatus
    state.density = density
    state.inputModeManager = inputModeManager
    state.owner = owner
    state.windowInfo = windowInfo
    state.worldSnackbarHost = worldSnackbarHost
    state.performHaptic = performHaptic
    state.performUiAudio = performUiAudio
    state.worldReducedMotion = worldReducedMotion
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    state.imeVisible = rememberEffectiveImeVisible()
    state.imeBottomInsetDp = with(density) { imeBottomPx.toDp() }

    var hudSharedMediaHost by remember { mutableStateOf<ViewGroup?>(null) }

    with(state) {
        SyncRendererGraphicsAndDeviceSettings()
        SyncEffectivePredictivePreloading(host = host, renderer = renderer)
        SyncCameraPassthroughAndHudLoupeEffects()
        SyncPrivacyAndRlvaPolicies()
        SyncAvatarLocomotionSessionFlags()
        SyncInspectorPromptAndIntegrationFlows()
        SyncNearbyAvatarComplexity()
        SyncDisplayPowerTelemetry()
        SyncAvatarPoseState()
        SyncMiniMapState()
        SyncAutoPilotState()
        SyncGriefGuardState()
        SyncAvatarComplexitySettings()
        SyncSessionAndHudSettings()
        SyncCameraRigRuntimeFlows()
        SyncMovementAndCameraButtonPressStates()
        SyncGyroViewfinderState()
        SyncLiveFacePuppeteerBinding()
        SyncViewportGizmoEffects()
        SyncTimelapseRecordingState()
        WorldToolAndSessionEffects()
        WorldRendererPickEffects()
        WorldEngineLifecycleEffects()
        HudSharedMediaProducerEffect(hostContainer = hudSharedMediaHost)
        ParcelVideoPlaybackEffect()
        WorldInputHandlerEffects()
        WorldViewportAndOverlayHost(
            onHudSharedMediaHostChanged = { hudSharedMediaHost = it },
            onHudSharedMediaHostReleased = { released ->
                if (hudSharedMediaHost === released) {
                    hudSharedMediaHost = null
                }
            },
        )
    }
}

private val customSnapshotSizeSaver = listSaver<CustomSnapshotSize, Any>(
    save = { listOf(it.width, it.height, it.lockAspectRatio) },
    restore = { saved ->
        CustomSnapshotSize(
            width = (saved.getOrNull(0) as? Int) ?: SnapshotCapture.DEFAULT_CUSTOM_WIDTH_PX,
            height = (saved.getOrNull(1) as? Int) ?: SnapshotCapture.DEFAULT_CUSTOM_HEIGHT_PX,
            lockAspectRatio = (saved.getOrNull(2) as? Boolean) ?: true,
        )
    },
)
