package app.linkpoint.viewer.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.View
import androidx.camera.view.PreviewView
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleOwner
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.PhototoolsSkyPresets
import app.linkpoint.core.env.SkyHyperlapsePreset
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TimelapseConfig
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoCaptureMode
import app.linkpoint.viewer.PhototoolsSkyState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.PredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolver
import app.linkpoint.viewer.world.PointerCaptureLossAction
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.PointerCaptureStateTracker
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

internal class WorldScreenState(
    val host: ViewerHost,
    val renderer: WorldRenderEngine,
    val selection: Pair<WorldRenderEngine, RenderBackendStatus>,
    val engineHolder: Array<WorldRenderEngine?>,
    val composedRendererHolder: Array<WorldRenderEngine?>,
    val ctx: Context,
    val focusManager: FocusManager,
    val hostWindowView: View,
    val scope: CoroutineScope,
    val isActiveFlow: MutableStateFlow<Boolean>,
    val xrManager: OpenXrSessionManager,
    val gyroViewfinder: HandheldGyroViewfinderController,
    val gyroController: GyroCameraController,
    val decoupledYawState: DecoupledYawAccumulator,
    val dragAndStylusState: WorldDragAndStylusState,
    val worldBackPreviewState: PredictiveBackPreviewState,
    selectedSnapshotFormatState: MutableState<SnapshotFormat>,
    selectedSnapshotResolutionState: MutableState<SnapshotResolution>,
    compositionGuideModeState: MutableState<CompositionGuideMode>,
    showAspectFrameMaskState: MutableState<Boolean>,
    customSnapshotSizeState: MutableState<CustomSnapshotSize>,
    phototoolsCaptureModeState: MutableState<PhototoolsCaptureMode>,
    selectedVideoResolutionState: MutableState<VideoResolution>,
    selectedVideoAudioModeState: MutableState<VideoAudioMode>,
    selectedReplayWindowSecondsState: MutableIntState,
    dockedDetentState: MutableState<DockedViewportDetent>,
    lastNonPeekDetentState: MutableState<DockedViewportDetent>,
    initialIsActive: Boolean,
    initialLifecycleResumed: Boolean,
    activeToolState: MutableState<ActiveWorldTool> = mutableStateOf(ActiveWorldTool.NONE),
    buildStudioTargetState: MutableState<Pair<PickHit?, BuildStudioTab>?> = mutableStateOf(null),
    selectedVideoCaptureModeState: MutableState<VideoCaptureMode> = mutableStateOf(VideoCaptureMode.VIDEO),
    selectedTimelapseIntervalMsState: MutableState<Long> = mutableStateOf(TimelapseConfig.DEFAULT_INTERVAL_MS),
    selectedTimelapseOutputFpsState: MutableIntState = mutableIntStateOf(TimelapseConfig.DEFAULT_OUTPUT_FPS),
    dimScreenDuringTimelapseState: MutableState<Boolean> = mutableStateOf(false),
    skyHyperlapseStartPresetState: MutableState<SkyHyperlapsePreset> = mutableStateOf(SkyHyperlapsePreset.SUNSET),
    skyHyperlapseEndPresetState: MutableState<SkyHyperlapsePreset> = mutableStateOf(SkyHyperlapsePreset.MIDNIGHT),
    skyHyperlapseDurationSecondsState: MutableIntState = mutableIntStateOf(10),
    skyHyperlapseCustomStartAzimuthState: MutableState<Float> = mutableFloatStateOf(SkyHyperlapsePreset.SUNSET.azimuthDeg),
    skyHyperlapseCustomStartElevationState: MutableState<Float> = mutableFloatStateOf(SkyHyperlapsePreset.SUNSET.elevationDeg),
    skyHyperlapseCustomEndAzimuthState: MutableState<Float> = mutableFloatStateOf(SkyHyperlapsePreset.MIDNIGHT.azimuthDeg),
    skyHyperlapseCustomEndElevationState: MutableState<Float> = mutableFloatStateOf(SkyHyperlapsePreset.MIDNIGHT.elevationDeg),
    theaterCockpitTabState: MutableState<TouchCockpitTab> = mutableStateOf(TouchCockpitTab.TRACKPAD),
    selectedPickState: MutableState<PickHit?> = mutableStateOf(null),
    selectedPickPresentationState: MutableState<WorldPickPresentation> = mutableStateOf(WorldPickPresentation.ACTION_SHEET),
    inspectAvatarAttachmentsTargetState: MutableState<InspectAvatarAttachmentsTarget?> = mutableStateOf(null),
) {
    var isActive by mutableStateOf(initialIsActive)
    var zenMode by mutableStateOf(false)
    var onToggleZen: () -> Unit = {}
    var onFocusChat: () -> Unit = {}
    var onOpenGraphicsSettings: () -> Unit = {}
    var onOpenHudLayoutSettings: () -> Unit = {}
    var onOpenMoreDestination: (String) -> Unit = {}
    var onOpenWorldMap: () -> Unit = {}
    var isSplitCockpitDocked by mutableStateOf(false)
    var isDesktopFloatersActive by mutableStateOf(false)
    var desktopFloaterFocused by mutableStateOf(false)
    var desktopModalOverlayOpen by mutableStateOf(false)
    var onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null
    var onOpenDesktopFloater: ((String) -> Unit)? = null
    var onToggleDesktopFloater: ((String) -> Unit)? = null
    var viewportFocusReturnNonce by mutableIntStateOf(0)
    var onFirstViewportFrameReady: () -> Unit = {}
    var audioSettings by mutableStateOf(host.audioSettings.value)
    var renderEngineBackend by mutableStateOf(host.renderEngineBackend.value)
    var filamentGraphicsApi by mutableStateOf(host.filamentGraphicsApi.value)
    var renderBackendStatus by mutableStateOf(host.renderBackendStatus.value)
    var density: Density = Density(1f)
    lateinit var inputModeManager: InputModeManager
    lateinit var owner: LifecycleOwner
    lateinit var windowInfo: WindowInfo
    var worldSnackbarHost: SnackbarHostState? = null
    var performHaptic: (HapticEffect) -> Unit = {}
    var performUiAudio: (UiInteractionSound) -> Unit = {}
    var worldReducedMotion by mutableStateOf(false)
    var imeVisible by mutableStateOf(false)
    var imeBottomInsetDp by mutableStateOf(0.dp)
    var currentSplitCockpitDocked by mutableStateOf(false)
    var currentOnOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null
    var currentAnyOverlayOpen by mutableStateOf(false)
    var latestIsActive by mutableStateOf(initialIsActive)
    var latestIsInPip by mutableStateOf(false)
    var syncWorldRenderState: (Boolean, Boolean, Boolean) -> Unit = { _, _, _ -> }

    val worldChatFocusRequester = FocusRequester()
    val activeDrawerFocusRequester = FocusRequester()
    val quickPrefsTriggerFocusRequester = FocusRequester()
    val toolsMenuTriggerFocusRequester = FocusRequester()
    val targetPickerTriggerFocusRequester = FocusRequester()
    val mcpKillChipFocusRequester = FocusRequester()
    val liveCaptionHeightPxState = mutableIntStateOf(0)
    val liveCaptionOffsetPxState = mutableIntStateOf(0)
    val chatInputBarHeightPxState = mutableIntStateOf(0)
    val fwdInteraction = MutableInteractionSource()
    val backInteraction = MutableInteractionSource()
    val leftInteraction = MutableInteractionSource()
    val rightInteraction = MutableInteractionSource()
    val upInteraction = MutableInteractionSource()
    val downInteraction = MutableInteractionSource()
    val zoomInInteraction = MutableInteractionSource()
    val zoomOutInteraction = MutableInteractionSource()
    val pitchUpInteraction = MutableInteractionSource()
    val pitchDownInteraction = MutableInteractionSource()

    var fwdPressed by mutableStateOf(false)
    var backPressed by mutableStateOf(false)
    var leftPressed by mutableStateOf(false)
    var rightPressed by mutableStateOf(false)
    var upPressed by mutableStateOf(false)
    var downPressed by mutableStateOf(false)
    var zoomInPressed by mutableStateOf(false)
    var zoomOutPressed by mutableStateOf(false)
    var pitchUpPressed by mutableStateOf(false)
    var pitchDownPressed by mutableStateOf(false)

    var selectedSnapshotFormat by selectedSnapshotFormatState
    var selectedSnapshotResolution by selectedSnapshotResolutionState
    var compositionGuideMode by compositionGuideModeState
    var showAspectFrameMask by showAspectFrameMaskState
    var customSnapshotSize by customSnapshotSizeState
    var phototoolsCaptureMode by phototoolsCaptureModeState
    var selectedVideoResolution by selectedVideoResolutionState
    var selectedVideoAudioMode by selectedVideoAudioModeState
    var selectedReplayWindowSeconds by selectedReplayWindowSecondsState
    var selectedVideoCaptureMode by selectedVideoCaptureModeState
    var selectedTimelapseIntervalMs by selectedTimelapseIntervalMsState
    var selectedTimelapseOutputFps by selectedTimelapseOutputFpsState
    var dimScreenDuringTimelapse by dimScreenDuringTimelapseState
    var timelapseDimScreenDismissed by mutableStateOf(false)
    var isTimelapseRecordingActive by mutableStateOf(false)
    val timelapseDimScreenActive: Boolean
        get() = dimScreenDuringTimelapse && !timelapseDimScreenDismissed && isTimelapseRecordingActive
    var skyHyperlapseStartPreset by skyHyperlapseStartPresetState
    var skyHyperlapseEndPreset by skyHyperlapseEndPresetState
    var skyHyperlapseDurationSeconds by skyHyperlapseDurationSecondsState
    var skyHyperlapseCustomStartAzimuthDeg by skyHyperlapseCustomStartAzimuthState
    var skyHyperlapseCustomStartElevationDeg by skyHyperlapseCustomStartElevationState
    var skyHyperlapseCustomEndAzimuthDeg by skyHyperlapseCustomEndAzimuthState
    var skyHyperlapseCustomEndElevationDeg by skyHyperlapseCustomEndElevationState
    var skyHyperlapseRestoreState by mutableStateOf<PhototoolsSkyState?>(null)

    fun restoreSkyHyperlapseEnvironment() {
        val prior = skyHyperlapseRestoreState ?: return
        skyHyperlapseRestoreState = null
        if (rlvaEnabled && !host.session.rlva.canSetEnvironment()) return
        val restoredSky = PhototoolsSkyPresets.resolveSkyForState(
            activePreset = prior.activePreset,
            sunAzimuthDeg = prior.sunAzimuthDeg,
            sunElevationDeg = prior.sunElevationDeg,
        )
        if (restoredSky == null) {
            val _ = host.session.clearFixedEnvironment()
        } else {
            host.session.setFixedEnvironment(restoredSky, Env.DEFAULT_WATER)
        }
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = prior.activePreset,
            azimuthDeg = prior.sunAzimuthDeg,
            elevationDeg = prior.sunElevationDeg,
            activeAssetId = prior.activeAssetId,
        )
    }
    var dockedDetent by dockedDetentState
    var lastNonPeekDetent by lastNonPeekDetentState

    var surfaceViewRef by mutableStateOf<WorldSurfaceView?>(null)
    var composeHudFocused by mutableStateOf(false)
    var surfaceHasViewFocus by mutableStateOf(true)
    var theaterCockpitTab by theaterCockpitTabState
    var stereoHeadTrackingPaused by mutableStateOf(false)
    var touchFirePressed by mutableStateOf(false)
    var selectedPick by selectedPickState
    var selectedPickPresentation by selectedPickPresentationState
    var sharedMediaTarget by mutableStateOf<SharedMediaTarget?>(null)
    var visualLensTarget by mutableStateOf<VisualLensSessionTarget?>(null)
    var inspectAvatarAttachmentsTarget by inspectAvatarAttachmentsTargetState
    var arSpatialInspectorSubject by mutableStateOf<ArSpatialInspectorSubject?>(null)
    var activeRegionSpatialPins by mutableStateOf<List<SpatialPin>>(emptyList())
    var inspectedSpatialPinId by mutableStateOf<UUID?>(null)
    var editorSpatialPinDraft by mutableStateOf<SpatialPinEditorDraft?>(null)

    fun openInspectSpatialPin(pinId: UUID) {
        selectedPick = null
        editorSpatialPinDraft = null
        inspectedSpatialPinId = pinId
    }

    fun openDropSpatialPinAt(x: Float, y: Float, z: Float) {
        val regionName = host.session.region.value?.name?.trim()?.takeIf { it.isNotEmpty() } ?: return
        selectedPick = null
        inspectedSpatialPinId = null
        activeTool = ActiveWorldTool.NONE
        editorSpatialPinDraft = SpatialPinEditorDraft(
            existingPin = null,
            regionName = regionName,
            x = x,
            y = y,
            z = z,
            gridKey = host.activeSpatialPinGridKey(),
        )
    }

    var quickBuyTarget by mutableStateOf<PickHit?>(null)
    var buildStudioTarget by buildStudioTargetState
    var selectedScriptDebugObjectId by mutableStateOf<UUID?>(null)
    var buildMultiSelectMode by mutableStateOf(false)
    var buildMultiSelectedIds by mutableStateOf<List<Long>>(emptyList())
    var buildEditLinkedMode by mutableStateOf(false)
    var buildBoxSelectMode by mutableStateOf(false)
    var buildMarqueeRect by mutableStateOf<app.linkpoint.viewer.world.shared.MarqueeSelectionRect?>(null)
    var buildCopySelectionMode by mutableStateOf(false)
    var buildCopySelectionKeepTool by mutableStateOf(false)
    var buildCopySelectionCenterCopy by mutableStateOf(true)
    var buildCopySelectionRotateCopy by mutableStateOf(true)
    var buildFaceDropperActive by mutableStateOf(false)
    var buildFaceDropperSwatchSession: BuildStudioMaterialSwatchSession? = null
    var buildFaceDropperPreviousDetent by mutableStateOf<DockedViewportDetent?>(null)
    var buildFaceDropperStatus by mutableStateOf<Pair<Int, BuildStudioStatus>?>(null)
    var gizmoMode by mutableStateOf(GizmoMode.TRANSLATE)
    var buildReferenceLocalId by mutableStateOf<Long?>(null)
    var measurePointA by mutableStateOf<Vec3?>(null)
    var measurePointB by mutableStateOf<Vec3?>(null)
    var measureShowAvatarSilhouette by mutableStateOf(false)
    var measureAvatarHeightMeters by mutableFloatStateOf(
        app.linkpoint.viewer.world.shared.ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
    )
    var terrainSculptAction by mutableStateOf(app.linkpoint.core.model.TerraformAction.RAISE)
    var terrainSculptBrushSize by mutableIntStateOf(1)
    var terrainSculptRadiusMeters by mutableFloatStateOf(4.0f)
    var terrainSculptStrength by mutableFloatStateOf(0.65f)
    var terrainSculptCameraMode by mutableStateOf(false)
    var terrainSculptSampleMode by mutableStateOf(false)
    var terrainSculptLockedHeight by mutableStateOf<Float?>(null)
    var terrainSculptLiveElevation by mutableStateOf<Float?>(null)
    var terrainSculptStylusPressure by mutableStateOf<Float?>(null)
    var terrainSculptUndoFeedback by mutableStateOf<String?>(null)

    fun pinMeasurePoint(worldPoint: Vec3) {
        when {
            measurePointA == null -> {
                measurePointA = worldPoint
                measurePointB = null
            }

            measurePointB == null -> {
                measurePointB = worldPoint
            }

            else -> {
                measurePointA = worldPoint
                measurePointB = null
            }
        }
    }

    fun swapMeasurePins() {
        val a = measurePointA
        val b = measurePointB
        if (a != null && b != null) {
            measurePointA = b
            measurePointB = a
        }
    }

    fun resetMeasurePins() {
        measurePointA = null
        measurePointB = null
    }

    fun cycleMeasureAvatarHeight() {
        measureAvatarHeightMeters =
            app.linkpoint.viewer.world.shared.ViewportGizmoProjector.nextAvatarHeightPreset(
                measureAvatarHeightMeters,
            )
    }
    var poserSelectedGroup by mutableStateOf(PoseBoneGroup.HEAD_SPINE)
    var poserSelectedBone by mutableStateOf(PoseBoneGroup.HEAD_SPINE.joints.first().boneName)
    var poserIkMode by mutableStateOf(false)
    val buildBatchPositionHistory = BuildBatchPositionHistory()
    var buildExternalTransformSyncRevision by mutableIntStateOf(0)
    var quickTouchBanner by mutableStateOf<Pair<PickHit, String>?>(null)
    var activeTool by activeToolState
    var previousActiveTool by mutableStateOf(ActiveWorldTool.NONE)
    var dockedToolDismissGuard: (() -> Boolean)? = null
        private set

    fun registerDockedToolDismissGuard(guard: () -> Boolean): () -> Unit {
        dockedToolDismissGuard = guard
        return {
            if (dockedToolDismissGuard === guard) {
                dockedToolDismissGuard = null
            }
        }
    }

    fun canDismissActiveDockedTool(): Boolean = dockedToolDismissGuard?.invoke() ?: true
    var placesDestinationsExpanded by mutableStateOf(false)
    var wasActiveForPlaces by mutableStateOf(initialIsActive)
    var savedCustomSnap by mutableStateOf(host.savedCustomCameraSnap())
    var capturingPhoto by mutableStateOf(false)
    var capturing360 by mutableStateOf(false)
    var capturingTurnaround by mutableStateOf(false)
    var selectedTurnaroundPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
    var captureStatus by mutableStateOf<String?>(null)
    var showSnapshotPreview by mutableStateOf(false)
    var snapshotPreviewBitmap by mutableStateOf<Bitmap?>(null)
    var snapshotPreviewBeforeBitmap by mutableStateOf<Bitmap?>(null)
    var snapshotPreviewBeforeLabel by mutableStateOf<String?>(null)
    var snapshotPreviewMotionClip by mutableStateOf<app.linkpoint.viewer.world.ReplayMicroVideoClip?>(null)
    var snapshotPreviewIs360 by mutableStateOf(false)
    var snapshotPreviewStudioBackdrop by mutableStateOf(StudioBackdropMode.WORLD)
    var snapshotPreviewCanDismiss by mutableStateOf(true)
    var showContactSheetStudio by mutableStateOf(false)
    var contactSheetTiles by mutableStateOf<List<ContactSheetTile>>(emptyList())
    var contactSheetPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
    var contactSheetStudioBackdrop by mutableStateOf(StudioBackdropMode.WORLD)
    var contactSheetMetadata by mutableStateOf(SnapshotMetadata())
    var contactSheetCanDismiss by mutableStateOf(true)
    var contactSheetTrimPending by mutableStateOf(false)
    var retakingTurnaroundTileIndex by mutableStateOf<Int?>(null)
    internal var turnaroundCaptureJob: Job? = null

    fun clearSnapshotPreview() {
        showSnapshotPreview = false
        snapshotPreviewBitmap = null
        snapshotPreviewBeforeBitmap = null
        snapshotPreviewBeforeLabel = null
        snapshotPreviewMotionClip = null
        snapshotPreviewIs360 = false
        snapshotPreviewStudioBackdrop = StudioBackdropMode.WORLD
        snapshotPreviewCanDismiss = true
    }
    var isHidingCaptureOverlaysForSnapshot by mutableStateOf(false)
    var retakingSnapshotPreview by mutableStateOf(false)
    var freezeFrameEnabled by mutableStateOf(false)
    var lastRegionIdentity by mutableStateOf<Pair<UUID?, Long>?>(host.session.region.value?.let { it.regionId to it.handle })
    var hudMenuOpen by mutableStateOf(false)
    var hudEditLayoutMode by mutableStateOf(false)
    var hudLoupeModeEnabled by mutableStateOf(false)
    var hudMacroRecordModeEnabled by mutableStateOf(false)
    var hudLoupeActive by mutableStateOf(false)
    var hudLoupeX by mutableFloatStateOf(0f)
    var hudLoupeY by mutableFloatStateOf(0f)
    var hudLoupePinOnRelease by mutableStateOf(false)
    var hudLoupeSnapshotBitmap by mutableStateOf<Bitmap?>(null)
    var pendingMacroDraftHit by mutableStateOf<HudPickHit?>(null)
    var hudLoupeSnapshotJob: Job? = null

    fun releaseHudLoupeSnapshotBitmap() {
        hudLoupeSnapshotJob?.cancel()
        hudLoupeSnapshotJob = null
        val oldBitmap = hudLoupeSnapshotBitmap
        hudLoupeSnapshotBitmap = null
        if (oldBitmap != null && !oldBitmap.isRecycled) {
            oldBitmap.recycle()
        }
    }

    fun clearHudLoupeSession() {
        hudLoupeActive = false
        releaseHudLoupeSnapshotBitmap()
    }

    fun triggerHudMacroWithFeedback(macro: HudTapMacro) {
        val result = host.triggerHudTapMacro(macro)
        performHaptic(if (result.succeeded) HapticEffect.CONFIRM else HapticEffect.REJECT)
        val snackbarHost = worldSnackbarHost
        if (snackbarHost != null) {
            scope.launch {
                val _ = snackbarHost.showSnackbar(result.message)
            }
        }
    }

    fun savePendingHudMacro(label: String) {
        val hit = pendingMacroDraftHit ?: return
        pendingMacroDraftHit = null
        val fallbackHud = wornHuds.firstOrNull { it.localId == hit.hudRootId }
        val macro = HudTapMacroResolver.captureFromHit(
            hit = hit,
            scene = host.session.scene,
            knownName = host.session::knownName,
            label = label,
            fallbackHudOption = fallbackHud,
        )
        if (macro != null && host.addHudTapMacro(macro)) {
            performHaptic(HapticEffect.CONFIRM)
            val msg = ctx.getString(R.string.world_hud_macro_saved_toast, macro.label)
            val snackbarHost = worldSnackbarHost
            if (snackbarHost != null) {
                scope.launch {
                    val _ = snackbarHost.showSnackbar(msg)
                }
            }
        } else {
            performHaptic(HapticEffect.REJECT)
        }
    }
    var hud2dEditLayoutMode by mutableStateOf(false)
    var active2dDragGuide by mutableStateOf<Hud2dActiveDragGuide?>(null)
    val hud2dClusterSizesDp = mutableStateMapOf<Hud2dClusterId, Pair<Float, Float>>()

    fun reportHud2dClusterSize(clusterId: Hud2dClusterId, widthDp: Float, heightDp: Float) {
        val clampedW = widthDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val clampedH = heightDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
        val previous = hud2dClusterSizesDp[clusterId]
        if (
            previous == null ||
            kotlin.math.abs(previous.first - clampedW) > 0.5f ||
            kotlin.math.abs(previous.second - clampedH) > 0.5f
        ) {
            hud2dClusterSizesDp[clusterId] = clampedW to clampedH
        }
    }
    var hudPanExpanded by mutableStateOf(false)
    var hudLowerOffsetActive by mutableStateOf(false)
    var isSuppressingHudForSnapshot by mutableStateOf(false)
    var hudScalePercent by mutableIntStateOf((renderer.hudScaleFactor * 100f).roundToInt())
    var detachedSessionHuds by mutableStateOf<List<HudOption>>(emptyList())
    var touchJoystickState by mutableStateOf(TouchJoystickState.NEUTRAL)
    var lastToolTriggerFocus by mutableStateOf<FocusRequester?>(null)
    var prevActiveTool by mutableStateOf(ActiveWorldTool.NONE)
    var camControlsExpanded by mutableStateOf(false)
    var prevCamControlsExpanded by mutableStateOf(false)
    var postureExpanded by mutableStateOf(false)
    var desktopCameraHudVisible by mutableStateOf(host.desktopCameraHudVisible.value)
    var hasDesktopTaskbar by mutableStateOf(false)
    var onToggleDesktopCameraHud: () -> Unit = host::toggleDesktopCameraHudVisible
    var onDismissDesktopCameraHud: () -> Unit = { host.setDesktopCameraHudVisible(false) }
    var desktopCameraHudOverlayBridge: DesktopCameraHudOverlayBridge? = null
    var desktopDockedToolOverlayBridge: DesktopDockedToolOverlayBridge? = null
    var onHud2dEditLayoutModeChanged: ((Boolean) -> Unit)? = null
    var dockedDragDeltaPx by mutableFloatStateOf(0f)
    var isDockedDragging by mutableStateOf(false)
    var movementPadRevealed by mutableStateOf(false)
    var diagnosticPickMode by mutableStateOf(false)
    var dofTapFocusPickMode by mutableStateOf(false)
    var dofTapFocusCaptureSlot by mutableStateOf(DofTapFocusCaptureSlot.ACTIVE)
    var chatMiniFeedExpanded by mutableStateOf(false)
    var topHudHeightPx by mutableIntStateOf(0)
    var topEssentialsHeightPx by mutableIntStateOf(0)
    var topEndHudWidthPx by mutableIntStateOf(0)
    var topEndHudHeightPx by mutableIntStateOf(0)
    var topBannerHeightPx by mutableIntStateOf(0)
    var oneHandedUtilityRailHeightPx by mutableIntStateOf(0)
    var movementPadWidthPx by mutableIntStateOf(0)
    var movementPadHeightPx by mutableIntStateOf(0)
    var actionClusterWidthPx by mutableIntStateOf(0)
    var actionClusterHeightPx by mutableIntStateOf(0)
    var macroStripWidthPx by mutableIntStateOf(0)
    var macroStripHeightPx by mutableIntStateOf(0)
    var inlineSubViewWidthPx by mutableIntStateOf(0)
    var inlineSubViewHeightPx by mutableIntStateOf(0)
    var desktopCameraHudWidthPx by mutableIntStateOf(0)
    var desktopCameraHudHeightPx by mutableIntStateOf(0)
    var desktopCameraHudTaskbarWidthPx by mutableIntStateOf(0)
    var desktopCameraHudTaskbarHeightPx by mutableIntStateOf(0)
    var leftToolbarRailWidthPx by mutableIntStateOf(0)
    var leftToolbarRailHeightPx by mutableIntStateOf(0)
    var rightToolbarRailWidthPx by mutableIntStateOf(0)
    var rightToolbarRailHeightPx by mutableIntStateOf(0)
    var hudTouchRestoreNonce by mutableIntStateOf(0)
    var wasImeVisible by mutableStateOf(false)
    var stepFwd by mutableIntStateOf(0)
    var stepStrafe by mutableIntStateOf(0)
    var stepTurn by mutableIntStateOf(0)
    var stepUp by mutableIntStateOf(0)
    var fwdStepJob by mutableStateOf<Job?>(null)
    var strafeStepJob by mutableStateOf<Job?>(null)
    var turnStepJob by mutableStateOf<Job?>(null)
    var upStepJob by mutableStateOf<Job?>(null)
    var isLifecycleResumed by mutableStateOf(initialLifecycleResumed)
    var wornHuds by mutableStateOf(renderer.wornHuds)
    var displayedHud by mutableStateOf(renderer.displayedHudId)
    var visibleHudIds by mutableStateOf(renderer.visibleHudIds)

    var deviceTier by mutableStateOf(host.deviceTierState.value)
    var privacyShield by mutableStateOf(host.privacyShieldState.value)
    var griefPanicShield by mutableStateOf(host.griefPanicShieldState.value)
    var safeArrivalOverride by mutableStateOf(host.safeArrivalOverrideState.value)
    var griefGuardState by mutableStateOf(host.griefGuardState.value)
    var effectiveShowHoverText by mutableStateOf(true)
    var avatarPoseState by mutableStateOf(host.avatarPoseState.value)
    var cinematicLook by mutableStateOf(host.cinematicLook.value)
    var severeThermalActive by mutableStateOf(host.displayPowerMonitor.telemetry.value.powerState.isSevereThermal)
    var thermalThrottlingActive by mutableStateOf(host.displayPowerMonitor.telemetry.value.powerState.thermalThrottling)
    var thermalProtectionActive by mutableStateOf(host.displayPowerMonitor.telemetry.value.powerState.isThermalProtectionActive)
    var severeAdaptiveBudgetActive by mutableStateOf(isSevereAdaptiveFrameBudget(host.latestWorldStats.value))
    var passthroughLens by mutableStateOf(CameraPassthroughLens.REAR)
    var passthroughPermissionGranted by mutableStateOf(
        ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
    )
    var passthroughPermissionDenied by mutableStateOf(false)
    var passthroughCameraError by mutableStateOf<String?>(null)
    var passthroughMemoryTrimPaused by mutableStateOf(false)
    var passthroughNoticeOverride by mutableStateOf<String?>(null)
    var passthroughPreviewViewRef by mutableStateOf<PreviewView?>(null)
    var arCoreAvailability by mutableStateOf(ArCoreAvailabilityStatus.UNKNOWN)
    var arCoreTrackingStatus by mutableStateOf(ArCoreTrackingStatus.INACTIVE)
    var arCoreSessionFailed by mutableStateOf(false)
    var liveLightMatchRequested by mutableStateOf(true)
    var requestCameraPassthroughPermission: () -> Unit = {}
    var liveFaceState by mutableStateOf(LiveFacePuppeteerState())
    var onToggleLiveFace: () -> Unit = {}
    var miniMapState by mutableStateOf(host.miniMapState.value)
    var autoPilotState by mutableStateOf(host.session.autoPilot.value)
    var mcpStatus by mutableStateOf(host.mcpStatus.value)
    var mcpPendingApprovals by mutableStateOf(host.mcpPendingApprovals.value)
    var mcpKillSwitchEngaged by mutableStateOf(host.mcpKillSwitchEngaged.value)
    var effectiveVramBudgetMb by mutableIntStateOf(host.effectiveVramBudgetMb.value)
    var stereoEnabled by mutableStateOf(host.stereoPreviewEnabled.value)
    var batterySaver by mutableStateOf(host.batterySaverEnabled.value)
    var effectiveBatterySaver by mutableStateOf(
        SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = host.batterySaverEnabled.value,
            telemetry = host.displayPowerMonitor.telemetry.value,
        ),
    )
    var isInPip by mutableStateOf(host.isInPictureInPictureMode.value)
    var externalPresentationState by mutableStateOf(host.externalPresentationState.value)
    var keepWorldInBackground by mutableStateOf(host.keepWorldSceneInBackground.value)
    var developerMode by mutableStateOf(host.developerModeEnabled.value)
    var perfMonitorEnabled by mutableStateOf(host.performanceMonitorEnabled.value)
    var showRenderStats by mutableStateOf(host.showRenderStats.value)
    var showLagMeter by mutableStateOf(host.showLagMeter.value)
    var telemetryVerbosity by mutableStateOf(host.telemetryVerbosity.value)
    var mouselookSelfVisibility by mutableStateOf(host.mouselookSelfVisibility.value)
    var showHudsInMouselook by mutableStateOf(host.showHudsInMouselook.value)
    var hapticsEnabled by mutableStateOf(host.hapticFeedbackEnabled.value)
    var doubleTapLandAction by mutableStateOf(host.doubleTapLandAction.value)
    var activeBeacon by mutableStateOf(host.activeBeacon.value)
    var renderDebugFilter by mutableStateOf(host.renderDebugFilter.value)
    var isSeated by mutableStateOf(host.session.isSeated.value)
    var isGroundSitting by mutableStateOf(host.session.isGroundSitting.value)
    var scriptControls by mutableStateOf(host.session.scriptControls.value)
    var regionBorderGuard by mutableStateOf(host.session.regionBorderGuard.value)
    var regionCrossingFailureCount by mutableLongStateOf(host.session.regionCrossingFailureCount.value)
    var agentPosition by mutableStateOf(host.session.agentPosition.value)
    var headingDegrees by mutableStateOf(host.session.headingDegrees.value)
    var vehicleCockpitState by mutableStateOf(VehicleCockpitControlState())
    var isFlying by mutableStateOf(host.session.isFlying.value)
    var alwaysRun by mutableStateOf(host.session.alwaysRun.value)
    var parcelAllowsFly by mutableStateOf(host.session.parcelAllowsFly.value)
    var avatarHealth by mutableFloatStateOf(host.session.avatarHealth.value)
    var parcelAllowsDamage by mutableStateOf(host.session.parcelAllowsDamage.value)
    var quickTouch by mutableStateOf(host.quickTouchEnabled.value)
    var rlvaEnabled by mutableStateOf(host.rlvaEnabled.value)
    var rlvaRestrictions by mutableStateOf(host.session.rlvaRestrictions.value)
    var allowAvatarNames by mutableStateOf(true)
    var allowAnyAvatarNameplates by mutableStateOf(true)
    var effectiveShowAvatarNameplates by mutableStateOf(true)
    var complexityXRayEnabled by mutableStateOf(host.complexityXRayEnabled.value)
    var objectBudgetXRayEnabled by mutableStateOf(host.objectBudgetXRayEnabled.value)
    var objectBudgetMetric by mutableStateOf(host.objectBudgetMetric.value)
    var nearbyAvatarComplexity by mutableStateOf(host.nearbyAvatarComplexity.value)
    var showLookAtCrosshairs by mutableStateOf(false)
    var showLookAtLines by mutableStateOf(false)
    var showSelectionBeam by mutableStateOf(true)
    var effectiveShowChatBubbles by mutableStateOf(true)
    var effectiveShowVoiceCaptionBubbles by mutableStateOf(false)
    var effectiveShowEdgeVoiceCaptionPills by mutableStateOf(false)
    var rlvaCanReceiveChat by mutableStateOf(true)
    var chatBubbleOpacity by mutableFloatStateOf(Prefs.DEFAULT_CHAT_BUBBLE_OPACITY)
    var rlvaCanAlwaysRun by mutableStateOf(true)
    var rlvaCanFly by mutableStateOf(true)
    var rlvaCanSitGround by mutableStateOf(true)
    var rlvaCanUnsit by mutableStateOf(true)
    var rlvaCanShowHud by mutableStateOf(true)
    var rlvaMouselookForced by mutableStateOf(false)
    var rlvaVisionSphere by mutableStateOf(host.session.rlvaVisionSphere.value)
    var lovenseConfig by mutableStateOf(host.lovenseConfig.value)
    var lovenseStatus by mutableStateOf(host.lovenseStatus.value)
    var pendingTeleportPrompt by mutableStateOf(host.pendingTeleportPrompt.value)
    var pendingChatCommandPrompt by mutableStateOf(host.pendingChatCommandPrompt.value)
    var pendingRoutineTrigger by mutableStateOf(host.pendingRoutineTrigger.value)
    var groupInspectorState by mutableStateOf(host.groupInspectorState.value)
    var parcelInspectorState by mutableStateOf(host.parcelInspectorState.value)
    var pendingAgentActionPrompt by mutableStateOf(host.pendingAgentActionPrompt.value)
    var pendingObjectImInfo by mutableStateOf(host.pendingObjectImInfo.value)
    var experienceInspectorState by mutableStateOf(host.experienceInspectorState.value)
    var classifiedInspectorState by mutableStateOf(host.classifiedInspectorState.value)
    var eventInspectorState by mutableStateOf(host.eventInspectorState.value)
    var activeTeleport by mutableStateOf(host.session.teleportSession.value)
    var activeError by mutableStateOf(host.errorRecoveryManager.activeError.value)
    var inputConfig by mutableStateOf(host.worldInput.config.value)
    var placesDrawerOpen by mutableStateOf(host.placesDrawerOpen.value)
    var worldSubView by mutableStateOf("cam")
    var commandPaletteStartVoice by mutableStateOf(false)
    var mcpWorldToolReq by mutableStateOf(host.pendingWorldToolNavigation.value)
    var pendingBuildStudioEdit by mutableStateOf(host.pendingBuildStudioEdit.value)
    var pendingDesktopBuildCommand by mutableStateOf(host.pendingDesktopBuildCommand.value)
    var camMode by mutableStateOf(renderer.cameraRig.modeFlow.value)
    var camFocusTarget by mutableStateOf(renderer.cameraRig.focusTargetFlow.value)
    var sitCamera by mutableStateOf(host.session.sitCamera.value)
    var followCam by mutableStateOf(host.session.followCam.value)
    var cameraConstraintPlane by mutableStateOf(host.session.cameraConstraintPlane.value)
    var disableCameraConstraints by mutableStateOf(host.disableCameraConstraints.value)
    var studioLightThermalCapActive by mutableStateOf(renderer.studioLightThermalCapActive.value)
    var connectionState by mutableStateOf(host.session.state.value)
    var currentRegion by mutableStateOf(host.session.region.value)
    var recentTeleports by mutableStateOf(host.recentTeleportLocations.value)
    var hudOverlayLayout by mutableStateOf(host.hudOverlayLayoutSettings.value)
    var hudToolbarLayout by mutableStateOf(host.hudToolbarLayoutSettings.value)
    var toolbarButtonsPickerEdge by mutableStateOf<app.linkpoint.viewer.data.HudToolbarDockEdge?>(null)
    var hudVisibility by mutableStateOf(host.hudClusterVisibility.value)
    var localHoverHeight by mutableFloatStateOf(host.localHoverHeight.value)
    var movementControlStyle by mutableStateOf(host.movementControlStyle.value)
    var joystickHorizontalMode by mutableStateOf(host.joystickHorizontalMode.value)
    var thumbstickPlacement by mutableStateOf(host.thumbstickPlacement.value)
    var savedCameraBookmarks by mutableStateOf(host.cameraBookmarks.value)
    var doNotDisturb by mutableStateOf(host.session.doNotDisturb.value)
    var aoRuntime by mutableStateOf(host.aoRuntime.value)
    var pendingOpenEepEditor by mutableStateOf(host.pendingOpenEepEditor.value)
    var windowHasFocus by mutableStateOf(host.worldInput.windowHasFocus.value)
    var pointerCaptured by mutableStateOf(host.worldInput.pointerCaptured.value)
    var mouselookRecapturePromptVisible by mutableStateOf(false)
    val pointerCaptureTracker = PointerCaptureStateTracker()
    var textInputFocused by mutableStateOf(host.worldInput.textInputFocusedState.value)
    var gyroViewfinderState by mutableStateOf(gyroViewfinder.state.value)
    var handheldGyroEnabled by mutableStateOf(host.handheldGyroEnabled.value)
    var layout by mutableStateOf(host.activeLayoutPack.value)
    var layoutState by mutableStateOf(host.layoutState.value)
    var lastDispatchedAvatarYaw: Float = host.session.bodyYawRadians
    var cameraTurnPulseActive: Boolean = false

    fun evaluatePointerCapturePolicy(
        desktopFloaterFocusedOverride: Boolean = desktopFloaterFocused,
    ): Boolean = PointerCapturePolicy.shouldCapture(
        isMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
        worldActive = isActive,
        windowHasFocus = host.worldInput.windowHasFocus.value && (surfaceViewRef?.hasWindowFocus() != false),
        overlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused || imeVisible || host.worldInput.textInputFocused,
        isInPip = isInPip,
        dockedPanelOpen = dockedPanelOpen,
        theaterCockpitActive = theaterCockpitActive,
        desktopFloaterFocused = desktopFloaterFocusedOverride,
    )

    fun handlePointerCaptureChanged(hasCapture: Boolean) {
        val shouldCapture = evaluatePointerCapturePolicy()
        val isMouselookForced = renderer.cameraRig.isMouselookForced()
        val action = pointerCaptureTracker.onPointerCaptureChanged(
            hasCapture = hasCapture,
            shouldCapture = shouldCapture,
            isMouselookForced = isMouselookForced,
        )
        mouselookRecapturePromptVisible = pointerCaptureTracker.shouldShowRecaptureHint(
            shouldCapture = shouldCapture,
            pointerCaptured = hasCapture,
            isMouselookForced = isMouselookForced,
        )
        if (action == PointerCaptureLossAction.EXIT_MOUSELOOK) {
            renderer.cameraRig.selectMode(CameraMode.ORBIT, host.session.bodyYawRadians)
        }
    }

    val isCameraDecoupled: Boolean get() = camMode.isDecoupled
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
    val regionIdentity: Pair<UUID?, Long>? get() = currentRegion?.let { it.regionId to it.handle }
    val hudTopClearance: Dp get() = computeHudTopClearance(
        measuredTopHudHeight = with(density) { topHudHeightPx.toDp() },
    )
    val topStartEndPadding: Dp get() = computeHudTopStartEndPadding(
        measuredTopEndWidth = with(density) { topEndHudWidthPx.toDp() },
    )
    val anyNon2dEditOverlayOpen: Boolean get() = selectedPick != null ||
        sharedMediaTarget != null ||
        visualLensTarget != null ||
        inspectAvatarAttachmentsTarget != null ||
        arSpatialInspectorSubject != null ||
        inspectedSpatialPinId != null ||
        editorSpatialPinDraft != null ||
        quickBuyTarget != null ||
        activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET ||
        hudMenuOpen ||
        toolbarButtonsPickerEdge != null ||
        hudLoupeActive ||
        hudEditLayoutMode ||
        chatMiniFeedExpanded ||
        cameraPassthroughState.active ||
        showSnapshotPreview ||
        showContactSheetStudio ||
        timelapseDimScreenActive ||
        capturing360 ||
        capturingTurnaround ||
        pendingMacroDraftHit != null ||
        pendingTeleportPrompt != null ||
        pendingChatCommandPrompt != null ||
        pendingRoutineTrigger != null ||
        groupInspectorState != null ||
        parcelInspectorState != null ||
        pendingAgentActionPrompt != null ||
        pendingObjectImInfo != null ||
        experienceInspectorState != null ||
        classifiedInspectorState != null ||
        eventInspectorState != null ||
        activeTeleport != null ||
        activeError != null ||
        desktopModalOverlayOpen
    val anyOverlayOpen: Boolean get() = hud2dEditLayoutMode || anyNon2dEditOverlayOpen
    val worldInputOverlaySuppressed: Boolean get() = resolveWorldInputOverlaySuppressed(
        anyOverlayOpen = anyOverlayOpen,
        theaterCockpitActive = theaterCockpitActive,
        theaterCockpitTab = theaterCockpitTab,
    )
    val viewportHoldsFocus: Boolean get() = resolveViewportHoldsFocus(
        theaterCockpitActive = theaterCockpitActive,
        theaterCockpitTab = theaterCockpitTab,
        composeHudFocused = composeHudFocused,
        surfaceHasViewFocus = surfaceHasViewFocus,
        anyOverlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused,
        imeVisible = imeVisible,
        desktopFloaterFocused = desktopFloaterFocused,
        windowHasFocus = windowHasFocus && windowInfo.isWindowFocused,
    )
    val dockedPanelOpen: Boolean get() = isDockedViewportPanelOpen(activeTool, camControlsExpanded)
    val isWorldResumed: Boolean get() = isActive && isLifecycleResumed
    val isWorldInputActive: Boolean get() = shouldDispatchWorldInput(
        isWorldResumed = isWorldResumed,
        isWindowFocused = windowInfo.isWindowFocused && windowHasFocus,
        overlaySuppressed = worldInputOverlaySuppressed,
    )
    val hasCameraHardware: Boolean
        get() = ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val cameraPassthroughState: CameraPassthroughState
        get() = CameraPassthroughPolicy.resolveState(
            backdrop = cinematicLook.studioBackdrop,
            rendererSupportsPassthrough = renderer.supportsCameraPassthrough,
            hasCameraHardware = hasCameraHardware,
            hasCameraPermission = passthroughPermissionGranted,
            permissionDenied = passthroughPermissionDenied,
            isWorldResumed = isWorldResumed,
            isSevereThermal = severeThermalActive,
            isInPip = isInPip,
            externalDisplayOnlyMode = hidePrimarySurfaceForExternal,
            lens = passthroughLens,
            arCoreAvailability = arCoreAvailability,
            arCoreSessionFailed = arCoreSessionFailed,
            arCoreTrackingStatus = arCoreTrackingStatus,
            liveLightMatchRequested = liveLightMatchRequested,
            deviceTier = deviceTier,
            isSevereAdaptiveBudget = severeAdaptiveBudgetActive,
            rendererSupportsArCore = renderer.supportsArCorePassthrough,
            stereoPreviewEnabled = stereoEnabled,
            batterySaver = effectiveBatterySaver,
            isThermalThrottling = thermalThrottlingActive,
            memoryTrimPaused = passthroughMemoryTrimPaused,
        )
    val cameraPassthroughNotice: String?
        get() = passthroughCameraError
            ?: passthroughNoticeOverride
            ?: resolveCameraPassthroughNoticeRes(
                unavailableReason = cameraPassthroughState.unavailableReason,
                arCoreFallbackReason = cameraPassthroughState.arCoreFallbackReason,
            )?.let(ctx::getString)

    val phototoolsGyroViewfinderActive: Boolean get() = activeTool == ActiveWorldTool.PHOTOTOOLS &&
        gyroViewfinderState.enabled
    val shouldTrackHandheldGyro: Boolean get() = isActive && handheldGyroEnabled && !stereoEnabled &&
        !phototoolsGyroViewfinderActive &&
        !cameraPassthroughState.active &&
        !isInPip &&
        !capturing360
    val theaterCockpitActive: Boolean get() = isActive && !isInPip && externalPresentationState.isPresentingExternally
    val hidePrimarySurfaceForExternal: Boolean get() = theaterCockpitActive && externalPresentationState.externalSurfaceReady
    val showPrimarySurface: Boolean get() = isActive && !hidePrimarySurfaceForExternal

    fun selectBuildStudioObject(
        nextObj: SimObject,
        faceIndex: Int = -1,
        tab: BuildStudioTab? = null,
    ) {
        val prevLocalId = buildStudioTarget?.first?.obj?.localId
        if (prevLocalId != null && prevLocalId != nextObj.localId) {
            host.session.deselectObject(prevLocalId)
        }
        val liveObj = host.session.scene.get(nextObj.localId) ?: nextObj
        val worldPos = host.session.scene.worldTransform(liveObj)?.first ?: liveObj.position
        val nextHit = PickHit(
            obj = liveObj,
            distance = buildStudioTarget?.first?.distance ?: 0f,
            worldPoint = worldPos,
            localPoint = Vec3.ZERO,
            faceIndex = faceIndex,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = liveObj.fullId,
        )
        buildStudioTarget = nextHit to (tab ?: buildStudioTarget?.second ?: BuildStudioTab.OBJECT)
        if (!buildMultiSelectMode) {
            buildMultiSelectedIds = listOf(liveObj.localId)
        }
        val _ = runConnectedSessionAction(host.session) {
            host.session.inspectObject(liveObj.localId)
        }
    }

    @JvmName("applyFreezeFrameEnabled")
    fun setFreezeFrameEnabled(enabled: Boolean) {
        freezeFrameEnabled = enabled
        renderer.freezeFrameEnabled = enabled
    }

    fun currentOverlayState(): WorldHudOverlayState = WorldHudOverlayState(
        activeTool = activeTool,
        hasSelectedPick = selectedPick != null,
        camControlsExpanded = camControlsExpanded,
        showHoverPopover = false,
        hudMenuOpen = hudMenuOpen,
        hudEditLayoutMode = hudEditLayoutMode,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        diagnosticPickMode = diagnosticPickMode,
        chatMiniFeedExpanded = chatMiniFeedExpanded,
    )

    fun applyOverlayState(next: WorldHudOverlayState, nextPick: PickHit? = selectedPick) {
        activeTool = next.activeTool
        selectedPick = if (next.hasSelectedPick) nextPick else null
        camControlsExpanded = next.camControlsExpanded
        hudMenuOpen = next.hudMenuOpen
        hudEditLayoutMode = next.hudEditLayoutMode
        hud2dEditLayoutMode = next.hud2dEditLayoutMode
        if (!next.hud2dEditLayoutMode) {
            active2dDragGuide = null
        }
        diagnosticPickMode = next.diagnosticPickMode
        chatMiniFeedExpanded = next.chatMiniFeedExpanded
    }

    fun enterHudEditLayoutMode() {
        applyOverlayState(currentOverlayState().enterHudEditLayoutMode(), nextPick = null)
    }

    fun exitHudEditLayoutMode() {
        applyOverlayState(currentOverlayState().exitHudEditLayoutMode())
    }

    fun enterHud2dEditLayoutMode() {
        clearHudLoupeSession()
        applyOverlayState(currentOverlayState().enterHud2dEditLayoutMode(), nextPick = null)
    }

    fun exitHud2dEditLayoutMode() {
        hud2dEditLayoutMode = false
        active2dDragGuide = null
    }

    fun openTool(tool: ActiveWorldTool) {
        applyOverlayState(currentOverlayState().openTool(tool), nextPick = null)
    }

    fun toggleTool(tool: ActiveWorldTool) {
        applyOverlayState(currentOverlayState().toggleTool(tool), nextPick = null)
    }

    fun openOrToggleVoiceControls(toggle: Boolean = false) {
        val onOpenDockedPane = this.onOpenDockedPane
        when {
            isDesktopFloatersActive -> {
                exitHud2dEditLayoutMode()
                exitHudEditLayoutMode()
                selectedPick = null
                camControlsExpanded = false
                if (activeTool == ActiveWorldTool.VOICE_MIXER) openTool(ActiveWorldTool.NONE)
                if (toggle) {
                    onToggleDesktopFloater?.invoke("voice")
                        ?: onOpenDesktopFloater?.invoke("voice")
                        ?: toggleDesktopFloaterInWorkspace(
                            floaterId = "voice",
                            host = host,
                            isDesktopFloatersMode = true,
                            onPinWorldDestination = {},
                            onSelectDestination = {},
                        )
                } else {
                    onOpenDesktopFloater?.invoke("voice")
                        ?: openDesktopFloaterInWorkspace(
                            floaterId = "voice",
                            host = host,
                            onPinWorldDestination = {},
                        )
                }
            }

            isSplitCockpitDocked && onOpenDockedPane != null -> {
                exitHud2dEditLayoutMode()
                exitHudEditLayoutMode()
                selectedPick = null
                camControlsExpanded = false
                if (activeTool == ActiveWorldTool.VOICE_MIXER) openTool(ActiveWorldTool.NONE)
                host.openSoundTargetKey.value = SOUND_VOICE_PANEL_KEY
                onOpenDockedPane(SplitCockpitPane.SOUND)
            }

            toggle -> toggleTool(ActiveWorldTool.VOICE_MIXER)

            else -> openTool(ActiveWorldTool.VOICE_MIXER)
        }
    }

    fun shouldAllowWorldPickOpen(): Boolean = shouldAllowWorldPickOpen(
        zenMode = zenMode,
        cameraPassthroughActive = cameraPassthroughState.active,
        hud2dEditLayoutMode = hud2dEditLayoutMode,
        isHidingCaptureOverlaysForSnapshot = isHidingCaptureOverlaysForSnapshot,
        showSnapshotPreview = showSnapshotPreview,
        capturing360 = capturing360,
    )

    fun openPick(hit: PickHit, preferRadial: Boolean = host.radialPieMenuEnabled.value) {
        if (!shouldAllowWorldPickOpen()) return
        selectedPickPresentation = resolveWorldPickPresentation(preferRadial)
        applyOverlayState(currentOverlayState().openPick(), nextPick = hit)
    }

    fun setCameraControlsExpanded(expanded: Boolean) {
        applyOverlayState(currentOverlayState().setCameraControlsExpanded(expanded))
    }

    fun requestViewportFocus(clearComposeFocus: Boolean = false) {
        if (clearComposeFocus) {
            focusManager.clearFocus(force = true)
            if (!desktopModalOverlayOpen) {
                desktopFloaterFocused = false
            }
        }
        composeHudFocused = false
        surfaceHasViewFocus = true
        val sv = surfaceViewRef ?: return
        if (sv.isAttachedToWindow && sv.isVisible) {
            sv.requestFocus()
        }
        sv.post {
            if (sv.isAttachedToWindow && sv.isVisible && !anyOverlayOpen && !composeHudFocused && !desktopFloaterFocused && !host.worldInput.textInputFocused) {
                sv.requestFocus()
            }
        }
    }

    fun releaseViewportFocusToHud() {
        haltWorldInputs()
        composeHudFocused = true
        surfaceHasViewFocus = false
        host.worldInput.viewportFocused = false
        val focusedPrimary = runCatching {
            quickPrefsTriggerFocusRequester.requestFocus()
            true
        }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
        if (!focusedPrimary) {
            val focusedTools = runCatching {
                toolsMenuTriggerFocusRequester.requestFocus()
                true
            }.onFailure { if (it is CancellationException) throw it }.getOrDefault(false)
            if (!focusedTools) {
                val _ = runCatching { focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Next) }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
    }

    fun haltWorldInputs(cancelActiveTouchGestures: Boolean = true) {
        fwdStepJob?.cancel()
        fwdStepJob = null
        strafeStepJob?.cancel()
        strafeStepJob = null
        turnStepJob?.cancel()
        turnStepJob = null
        upStepJob?.cancel()
        upStepJob = null
        stepFwd = 0
        stepStrafe = 0
        stepTurn = 0
        stepUp = 0
        touchFirePressed = false
        touchJoystickState = TouchJoystickState.NEUTRAL
        if (vehicleCockpitState.latchedThrottle != 0 || vehicleCockpitState.autoSlowTriggered) {
            vehicleCockpitState = vehicleCockpitState.copy(
                latchedThrottle = 0,
                autoSlowTriggered = false,
            )
        }
        host.worldInput.clearHeld()
        host.session.haltMovement()
        if (cancelActiveTouchGestures) {
            renderer.cancelActiveTouchGestures()
        }
    }

    fun setTouchFirePressedWithHaptic(pressed: Boolean) {
        if (pressed && !touchFirePressed) {
            performHaptic(HapticEffect.CHIP_TAP)
        }
        touchFirePressed = pressed
    }

    val armReplayBufferAction: () -> Unit = this::armReplayBuffer
    val disarmReplayBufferAction: () -> Unit = this::disarmReplayBuffer
    val saveReplayClipAction: () -> Unit = this::saveReplayClip
    val previewCameraRailAction: (CameraRail) -> Unit = this::previewCameraRail
    val recordCameraRailAction: (CameraRail) -> Unit = this::recordCameraRail
    val stopCameraRailAction: () -> Unit = this::stopCameraRail
}

internal fun shouldAllowWorldPickOpen(
    zenMode: Boolean,
    cameraPassthroughActive: Boolean,
    hud2dEditLayoutMode: Boolean,
    isHidingCaptureOverlaysForSnapshot: Boolean,
    showSnapshotPreview: Boolean,
    capturing360: Boolean,
): Boolean = !zenMode &&
    !cameraPassthroughActive &&
    !hud2dEditLayoutMode &&
    !isHidingCaptureOverlaysForSnapshot &&
    !showSnapshotPreview &&
    !capturing360
