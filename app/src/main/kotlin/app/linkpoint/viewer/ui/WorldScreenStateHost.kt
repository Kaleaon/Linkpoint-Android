package app.linkpoint.viewer.ui

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.util.Log
import android.view.View
import androidx.camera.view.PreviewView
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.activeLayoutPack
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.mapTrimMemoryLevel
import app.linkpoint.viewer.setCinematicLookSplitWipeEnabled
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.HingeSafeOverlayFrame
import app.linkpoint.viewer.ui.components.HingeSafeOverlayPaneMetrics
import app.linkpoint.viewer.ui.components.PredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.ui.poser.rememberWorldLiveFacePuppeteerBinding
import app.linkpoint.viewer.world.ArCoreAvailabilityProber
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreFallbackReason
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.ArSpatialInspectorSubject
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.CameraPassthroughUnavailableReason
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolver
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.PointerCaptureLossAction
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.PointerCaptureStateTracker
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.StagedMaterialPreloader
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ProjectedVoiceCaptionInput
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.captureCubemapFaces
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class SpatialPinEditorDraft(
    val existingPin: SpatialPin?,
    val regionName: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val gridKey: String,
)

/** Top-level render engine and audio host flows collected by [WorldScreen]. */
internal data class WorldEngineHostState(
    val audioSettings: AudioSettings,
    val renderEngineBackend: RenderEngineBackend,
    val filamentGraphicsApi: FilamentGraphicsApi,
    val renderEngineRetryNonce: Int,
    val renderBackendStatus: RenderBackendStatus,
)

@Composable
internal fun collectWorldEngineHostState(host: ViewerHost): WorldEngineHostState {
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val renderEngineBackend by host.renderEngineBackend.collectAsStateWithLifecycle()
    val filamentGraphicsApi by host.filamentGraphicsApi.collectAsStateWithLifecycle()
    val renderEngineRetryNonce by host.renderEngineRetryNonce.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    return WorldEngineHostState(
        audioSettings = audioSettings,
        renderEngineBackend = renderEngineBackend,
        filamentGraphicsApi = filamentGraphicsApi,
        renderEngineRetryNonce = renderEngineRetryNonce,
        renderBackendStatus = renderBackendStatus,
    )
}

internal data class WorldHudLayoutMetrics(
    val maxWidth: Dp,
    val maxHeight: Dp,
    val isCompactPhone: Boolean,
    val isCompactHeight: Boolean,
    val isTabletViewport: Boolean,
    val isNarrowActionStack: Boolean,
    val isCompactMinimap: Boolean,
    val isCompactChatBar: Boolean,
    val viewportMaxHeight: Dp,
    val joystickDiameter: Dp,
    val dpadButtonSize: Dp,
    val movementButtonSize: Dp,
    val movementSpacing: Dp,
    val topEssentialsChipMinHeight: Dp,
    val topEssentialsSpacing: Dp,
    val actionChipMinHeight: Dp,
    val actionSpacing: Dp,
    val chatBarMaxWidth: Dp,
    val chatBarMinHeight: Dp,
    val minimapScale: Float,
    val bottomSlots: WorldHudBottomSlots,
    val pick: PickHit?,
    val banner: Pair<PickHit, String>?,
    val extraHudPadH: Dp,
    val extraHudPadTop: Dp,
    val extraHudPadBottom: Dp,
    val dockedViewportHostActive: Boolean,
    val dockedHostLayout: DockedToolHostLayout,
    val dockedTrailingDrawerActive: Boolean,
    val trailingDrawerClearance: Dp,
    val topStartAvailableWidth: Dp,
    val chatBarVisible: Boolean,
    val hudBottomClearance: Dp,
    val bottomCenterClearance: Dp,
    val anyBottomSheetExpanded: Boolean,
    val protectedTopEndBounds: HudRect,
    val imeBottomInsetDp: Dp,
    val minimapClearance: WorldMinimapAndBannerClearance,
    val resolved2dClusterPlacements: Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement>,
    val hud2dDragPreviewContext: WorldHudSlotLayout.Hud2dDragPreviewContext? = null,
    val effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    val oneHandedLayout: WorldHudOneHandedLayoutGeometry? = null,
    val bottomCenterBandBottomPadding: Dp = bottomCenterClearance,
    val showMacroStrip: Boolean = false,
    val hudTapMacros: List<HudTapMacro> = emptyList(),
    val activeTopBannerHeightDp: Dp = 0.dp,
    val foldableSafePanes: WorldHudFoldableSafePaneMetrics = WorldHudFoldableSafePaneMetrics.unconstrained(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
    ),
    val inlineSubViewLayout: WorldInlineSubViewLayout? = null,
) {
    val isOneHandedActive: Boolean
        get() = effectiveOneHandedMode.isActive
}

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
    var dockedDetent by dockedDetentState
    var lastNonPeekDetent by lastNonPeekDetentState

    var surfaceViewRef by mutableStateOf<WorldSurfaceView?>(null)
    var composeHudFocused by mutableStateOf(false)
    var surfaceHasViewFocus by mutableStateOf(true)
    var theaterCockpitTab by mutableStateOf(TouchCockpitTab.TRACKPAD)
    var stereoHeadTrackingPaused by mutableStateOf(false)
    var touchFirePressed by mutableStateOf(false)
    var selectedPick by mutableStateOf<PickHit?>(null)
    var selectedPickPresentation by mutableStateOf(WorldPickPresentation.ACTION_SHEET)
    var sharedMediaTarget by mutableStateOf<SharedMediaTarget?>(null)
    var visualLensTarget by mutableStateOf<VisualLensSessionTarget?>(null)
    var inspectAvatarAttachmentsTarget by mutableStateOf<InspectAvatarAttachmentsTarget?>(null)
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
    var buildStudioTarget by mutableStateOf<Pair<PickHit?, BuildStudioTab>?>(null)
    var selectedScriptDebugObjectId by mutableStateOf<UUID?>(null)
    var buildMultiSelectMode by mutableStateOf(false)
    var buildMultiSelectedIds by mutableStateOf<List<Long>>(emptyList())
    var buildEditLinkedMode by mutableStateOf(false)
    var buildFaceDropperActive by mutableStateOf(false)
    var buildFaceDropperPreviousDetent by mutableStateOf<DockedViewportDetent?>(null)
    var buildFaceDropperStatus by mutableStateOf<Pair<Int, BuildStudioStatus>?>(null)
    var gizmoMode by mutableStateOf(GizmoMode.TRANSLATE)
    var gizmoCoordFrame by mutableStateOf(GizmoCoordFrame.WORLD)
    var gizmoSnapEnabled by mutableStateOf(false)
    var measurePointA by mutableStateOf<Vec3?>(null)
    var measurePointB by mutableStateOf<Vec3?>(null)
    var measureShowAvatarSilhouette by mutableStateOf(false)
    var measureAvatarHeightMeters by mutableStateOf(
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
    val buildBatchPositionHistory = BuildBatchPositionHistory()
    var buildExternalTransformSyncRevision by mutableIntStateOf(0)
    var quickTouchBanner by mutableStateOf<Pair<PickHit, String>?>(null)
    var activeTool by mutableStateOf(ActiveWorldTool.NONE)
    var previousActiveTool by mutableStateOf(ActiveWorldTool.NONE)
    var placesDestinationsExpanded by mutableStateOf(false)
    var wasActiveForPlaces by mutableStateOf(initialIsActive)
    var savedCustomSnap by mutableStateOf(host.savedCustomCameraSnap())
    var capturingPhoto by mutableStateOf(false)
    var capturing360 by mutableStateOf(false)
    var captureStatus by mutableStateOf<String?>(null)
    var showSnapshotPreview by mutableStateOf(false)
    var snapshotPreviewBitmap by mutableStateOf<Bitmap?>(null)
    var snapshotPreviewBeforeBitmap by mutableStateOf<Bitmap?>(null)
    var snapshotPreviewBeforeLabel by mutableStateOf<String?>(null)
    var snapshotPreviewMotionClip by mutableStateOf<app.linkpoint.viewer.world.ReplayMicroVideoClip?>(null)
    var snapshotPreviewIs360 by mutableStateOf(false)
    var snapshotPreviewStudioBackdrop by mutableStateOf(StudioBackdropMode.WORLD)
    var snapshotPreviewCanDismiss by mutableStateOf(true)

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
    var hideHudBeforeSnapshotCapture by mutableStateOf(false)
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
    var desktopCameraHudVisible by mutableStateOf(host.desktopCameraHudVisible.value)
    var hasDesktopTaskbar by mutableStateOf(false)
    var onToggleDesktopCameraHud: () -> Unit = host::toggleDesktopCameraHudVisible
    var onDismissDesktopCameraHud: () -> Unit = { host.setDesktopCameraHudVisible(false) }
    var dockedDragDeltaPx by mutableFloatStateOf(0f)
    var isDockedDragging by mutableStateOf(false)
    var movementPadRevealed by mutableStateOf(false)
    var diagnosticPickMode by mutableStateOf(false)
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
    var vramBudgetMb by mutableIntStateOf(host.vramBudgetMb.value)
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
    var isFlying by mutableStateOf(host.session.isFlying.value)
    var alwaysRun by mutableStateOf(host.session.alwaysRun.value)
    var parcelAllowsFly by mutableStateOf(host.session.parcelAllowsFly.value)
    var quickTouch by mutableStateOf(host.quickTouchEnabled.value)
    var rlvaEnabled by mutableStateOf(host.rlvaEnabled.value)
    var rlvaRestrictions by mutableStateOf(host.session.rlvaRestrictions.value)
    var allowAvatarNames by mutableStateOf(true)
    var effectiveShowAvatarNameplates by mutableStateOf(true)
    var complexityXRayEnabled by mutableStateOf(host.complexityXRayEnabled.value)
    var objectBudgetXRayEnabled by mutableStateOf(host.objectBudgetXRayEnabled.value)
    var objectBudgetMetric by mutableStateOf(host.objectBudgetMetric.value)
    var nearbyAvatarComplexity by mutableStateOf(host.nearbyAvatarComplexity.value)
    var showLookAtCrosshairs by mutableStateOf(false)
    var showLookAtLines by mutableStateOf(false)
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

    val desktopFloaterOpen: Boolean
        get() = hasVisibleDesktopFloaters(
            layoutState = layoutState,
            desktopFloatersActive = isDesktopFloatersActive,
        )

    fun evaluatePointerCapturePolicy(): Boolean = PointerCapturePolicy.shouldCapture(
        isMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
        worldActive = isActive,
        windowHasFocus = host.worldInput.windowHasFocus.value && (surfaceViewRef?.hasWindowFocus() != false),
        overlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused || imeVisible || host.worldInput.textInputFocused,
        isInPip = isInPip,
        dockedPanelOpen = dockedPanelOpen,
        theaterCockpitActive = theaterCockpitActive,
        desktopFloaterOpen = hasVisibleDesktopFloaters(
            layoutState = host.layoutState.value,
            desktopFloatersActive = isDesktopFloatersActive,
        ),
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
    val anyOverlayOpen: Boolean get() = selectedPick != null ||
        sharedMediaTarget != null ||
        visualLensTarget != null ||
        inspectAvatarAttachmentsTarget != null ||
        arSpatialInspectorSubject != null ||
        inspectedSpatialPinId != null ||
        editorSpatialPinDraft != null ||
        quickBuyTarget != null ||
        activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET ||
        hudMenuOpen ||
        hudLoupeActive ||
        hudEditLayoutMode ||
        hud2dEditLayoutMode ||
        chatMiniFeedExpanded ||
        cameraPassthroughState.active ||
        showSnapshotPreview ||
        capturing360 ||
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

    fun selectStudioBackdrop(backdrop: StudioBackdropMode) {
        passthroughCameraError = null
        passthroughMemoryTrimPaused = false
        passthroughNoticeOverride = null
        if (!backdrop.isTransparentPassthrough) {
            passthroughPermissionDenied = false
            host.updateCinematicLook(cinematicLook.copy(studioBackdrop = backdrop))
            return
        }
        if (!renderer.supportsCameraPassthrough) {
            passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_backend)
            performHaptic(HapticEffect.REJECT)
            return
        }
        if (!hasCameraHardware) {
            passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_no_camera)
            performHaptic(HapticEffect.REJECT)
            return
        }
        val granted = ctx.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        passthroughPermissionGranted = granted
        if (!granted) {
            passthroughPermissionDenied = false
            requestCameraPassthroughPermission()
            return
        }
        host.updateCinematicLook(
            CameraPassthroughPolicy.resolveBackdropSelection(
                current = cinematicLook,
                backdrop = backdrop,
                hasExplicitObjectIsolation = renderDebugFilter.isolatedLocalId != null,
            ),
        )
    }

    fun toggleCameraPassthroughLens() {
        performHaptic(HapticEffect.CHIP_TAP)
        if (renderer.videoRecordingState.value.isRecording) {
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        }
        passthroughCameraError = null
        arCoreSessionFailed = false
        passthroughLens = passthroughLens.toggled()
    }

    fun recenterCameraPassthrough() {
        performHaptic(HapticEffect.CHIP_TAP)
        renderer.cameraRig.recenterPassthroughFraming()
        gyroViewfinder.recenter()
    }

    fun resetArCoreAnchor() {
        performHaptic(HapticEffect.CHIP_TAP)
        renderer.resetArCoreAnchor()
    }

    fun toggleLiveLightMatch() {
        performHaptic(HapticEffect.CHIP_TAP)
        liveLightMatchRequested = !liveLightMatchRequested
    }

    fun exitCameraPassthrough() {
        performHaptic(HapticEffect.CHIP_TAP)
        if (renderer.videoRecordingState.value.isRecording) {
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        }
        arCoreSessionFailed = false
        arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
        passthroughMemoryTrimPaused = false
        selectStudioBackdrop(StudioBackdropMode.WORLD)
    }

    fun triggerArPassthroughShutter() {
        when (
            resolveArPassthroughShutterAction(
                supportsViewportVideoRecording = renderer.supportsViewportVideoRecording,
                captureMode = phototoolsCaptureMode,
                videoState = renderer.videoRecordingState.value,
            )
        ) {
            ArPassthroughShutterAction.STOP_RECORDING -> {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
            }

            ArPassthroughShutterAction.IGNORE -> Unit

            ArPassthroughShutterAction.CAPTURE_PHOTO -> trigger2dSnapshot()

            ArPassthroughShutterAction.START_RECORDING -> {
                performHaptic(HapticEffect.CHIP_TAP)
                val started = renderer.startVideoRecording(
                    resolution = selectedVideoResolution,
                    metadata = currentSnapshotMetadata(),
                    audioMode = selectedVideoAudioMode,
                )
                if (started) {
                    setFreezeFrameEnabled(false)
                } else {
                    performHaptic(HapticEffect.REJECT)
                }
            }
        }
    }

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

    fun enterHud2dEditLayoutMode() {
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

    fun openPick(hit: PickHit, preferRadial: Boolean = host.radialPieMenuEnabled.value) {
        selectedPickPresentation = resolveWorldPickPresentation(preferRadial)
        applyOverlayState(currentOverlayState().openPick(), nextPick = hit)
    }

    fun setCameraControlsExpanded(expanded: Boolean) {
        applyOverlayState(currentOverlayState().setCameraControlsExpanded(expanded))
    }

    fun requestViewportFocus(clearComposeFocus: Boolean = false) {
        if (clearComposeFocus) {
            focusManager.clearFocus(force = true)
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

    fun releaseScriptControlsWithHaptic() {
        if (host.session.state.value == ConnectionState.CONNECTED) {
            performHaptic(HapticEffect.CHIP_TAP)
            host.session.releaseScriptControls()
        }
    }

    fun toggleMouselookWithHaptic() {
        if (!rlvaMouselookForced && !renderer.cameraRig.isMouselookForced()) {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.cameraRig.toggleMouselook(host.session.bodyYawRadians)
        }
    }

    fun pulseForwardStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
        fwdStepJob?.cancel()
        stepFwd = dir
        fwdStepJob = scope.launch {
            delay(durationMs)
            stepFwd = 0
        }
    }

    fun pulseStrafeStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
        strafeStepJob?.cancel()
        stepStrafe = dir
        strafeStepJob = scope.launch {
            delay(durationMs)
            stepStrafe = 0
        }
    }

    fun pulseTurnStep(dir: Int, durationMs: Long = STEP_NUDGE_MS, orbitStepRad: Float = STEP_TURN_RAD) {
        if (orbitStepRad != 0f && !isLocalTurnBlocked(dir, host.session.scriptControls.value)) {
            if (renderer.cameraRig.mode.couplesAvatarHeading) {
                renderer.cameraRig.applyLocomotionTurn(deltaYaw = dir * orbitStepRad)
            } else {
                decoupledYawState.applyPulse(
                    deltaYaw = dir * orbitStepRad,
                    sessionBodyYaw = host.session.bodyYawRadians,
                )
            }
        }
        turnStepJob?.cancel()
        stepTurn = dir
        turnStepJob = scope.launch {
            delay(durationMs)
            stepTurn = 0
        }
    }

    fun pulseVerticalStep(dir: Int, durationMs: Long = STEP_NUDGE_MS) {
        upStepJob?.cancel()
        stepUp = dir
        upStepJob = scope.launch {
            delay(durationMs)
            stepUp = 0
        }
    }

    fun currentSnapshotMetadata(): SnapshotMetadata {
        val region = host.session.region.value
        val pos = host.session.agentPosition.value
        return SnapshotMetadata(
            regionName = region?.name,
            parcelName = host.session.parcel.value?.name,
            x = pos?.x?.roundToInt(),
            y = pos?.y?.roundToInt(),
            z = pos?.z?.roundToInt(),
            gridX = region?.gridX,
            gridY = region?.gridY,
            photographerName = host.session.selfName,
            includeLocation = true,
            includePhotographer = false,
        )
    }

    val armReplayBufferAction: () -> Unit = {
        performHaptic(HapticEffect.CHIP_TAP)
        val armed = renderer.armReplayBuffer(
            resolution = selectedVideoResolution,
            audioMode = selectedVideoAudioMode,
            windowSeconds = selectedReplayWindowSeconds,
        )
        if (!armed) {
            performHaptic(HapticEffect.REJECT)
        }
    }
    val disarmReplayBufferAction: () -> Unit = {
        performHaptic(HapticEffect.CHIP_TAP)
        renderer.disarmReplayBuffer(VideoStopReason.USER_STOPPED)
    }
    val saveReplayClipAction: () -> Unit = {
        performHaptic(HapticEffect.CHIP_TAP)
        val saved = renderer.saveReplayClip(metadata = currentSnapshotMetadata())
        if (!saved) {
            performHaptic(HapticEffect.REJECT)
        }
    }
    val previewCameraRailAction: (CameraRail) -> Unit = { rail ->
        performHaptic(HapticEffect.CHIP_TAP)
        val started = renderer.cameraRig.startCameraRail(
            rail = rail,
            recordingActive = false,
            restorePoseOnEnd = true,
        )
        if (!started) {
            performHaptic(HapticEffect.REJECT)
        }
    }
    val recordCameraRailAction: (CameraRail) -> Unit = { rail ->
        performHaptic(HapticEffect.CHIP_TAP)
        val startedRecording = renderer.startVideoRecording(
            resolution = selectedVideoResolution,
            metadata = currentSnapshotMetadata(),
            audioMode = selectedVideoAudioMode,
        )
        if (!startedRecording) {
            performHaptic(HapticEffect.REJECT)
        } else {
            val startedRail = renderer.cameraRig.startCameraRail(
                rail = rail,
                recordingActive = true,
                onCompleted = {
                    renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
                },
            )
            if (!startedRail) {
                renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
                performHaptic(HapticEffect.REJECT)
            }
        }
    }
    val stopCameraRailAction: () -> Unit = {
        performHaptic(HapticEffect.CHIP_TAP)
        renderer.cameraRig.cancelCameraRail()
        if (renderer.videoRecordingState.value.isRecording) {
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        }
    }

    fun trigger2dSnapshot() {
        if (capturingPhoto) return
        val sv = surfaceViewRef ?: return
        val format = SnapshotCapture.clampFormatForDevice(
            format = selectedSnapshotFormat,
            deviceTier = deviceTier,
            batterySaverEnabled = effectiveBatterySaver,
            thermalProtectionActive = thermalProtectionActive,
        )
        val resolution = SnapshotCapture.clampResolutionForTier(selectedSnapshotResolution, deviceTier)
        val metadata = currentSnapshotMetadata()
        val preferredColorSpace = if (renderer.isDisplayP3OutputActive) {
            ColorSpace.get(ColorSpace.Named.DISPLAY_P3)
        } else {
            null
        }
        scope.launch {
            val savedComparison = renderer.cinematicLookComparison
            val suppressSplitForCapture = savedComparison.splitWipeEnabled || savedComparison.bypassActive
            if (suppressSplitForCapture) {
                renderer.cinematicLookComparison = savedComparison.copy(
                    splitWipeEnabled = false,
                    bypassActive = false,
                )
                delay(48)
            }
            try {
                runPhototools2dSnapshot(
                    format = format,
                    resolution = resolution,
                    saveSnapshot = { fmt, res ->
                        SnapshotCapture.save2dSnapshot(
                            context = ctx,
                            surfaceView = sv,
                            format = fmt,
                            resolution = res,
                            metadata = metadata,
                            deviceTier = deviceTier,
                            batterySaverEnabled = effectiveBatterySaver,
                            preferredColorSpace = preferredColorSpace,
                            hdrLinearFrameProvider = if (
                                fmt == SnapshotFormat.ULTRA_HDR &&
                                renderer.isHdrSnapshotEligible(effectiveBatterySaver, thermalProtectionActive)
                            ) {
                                { renderer.captureHdrLinearFrame() }
                            } else {
                                null
                            },
                            customSize = customSnapshotSize,
                            journalStore = host.snapshotJournalStore,
                            accountScope = host.activeAccountKey(),
                            thermalProtectionActive = thermalProtectionActive,
                        )
                    },
                    onCapturingChanged = { capturingPhoto = it },
                    onHaptic = performHaptic,
                    onStatus = { captureStatus = it },
                    statusCapturing = ctx.getString(R.string.phototools_status_capturing_2d),
                    statusSaved = { saved -> ctx.getString(R.string.phototools_status_saved_2d, saved) },
                    statusFailed = ctx.getString(R.string.phototools_status_snapshot_failed),
                    onShutterSound = { host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false) },
                )
            } finally {
                if (suppressSplitForCapture) {
                    renderer.cinematicLookComparison = host.cinematicLookComparison.value
                }
            }
        }
    }

    fun triggerUploadSnapshotToSl() {
        captureSnapshotPreview(
            setBusy = { capturingPhoto = it },
            onCaptureSuccess = {
                showSnapshotPreview = true
                activeTool = ActiveWorldTool.NONE
            },
        )
    }

    fun retakeSnapshotPreview() {
        captureSnapshotPreview(
            setBusy = { retakingSnapshotPreview = it },
        )
    }

    private fun captureSnapshotPreview(
        setBusy: (Boolean) -> Unit,
        onCaptureSuccess: () -> Unit = {},
    ) {
        if (capturingPhoto || retakingSnapshotPreview) return
        val sv = surfaceViewRef ?: return
        scope.launch {
            setBusy(true)
            val savedComparison = host.cinematicLookComparison.value
            val suppressSplitForCapture = savedComparison.splitWipeEnabled || savedComparison.bypassActive
            var hudSnapshot: app.linkpoint.viewer.world.MultiHudState.HudVisibilitySnapshot? = null
            try {
                if (hideHudBeforeSnapshotCapture) {
                    isSuppressingHudForSnapshot = true
                    hudSnapshot = renderer.suppressAllHudsTemporarily().also {
                        displayedHud = null
                    }
                }
                if (suppressSplitForCapture) {
                    renderer.cinematicLookComparison = savedComparison.copy(
                        splitWipeEnabled = false,
                        bypassActive = false,
                    )
                }
                if (hideHudBeforeSnapshotCapture || suppressSplitForCapture) {
                    delay(80)
                }
                val currentDeviceTier = host.deviceTierState.value
                val passthroughMaxLongEdgePx = if (cameraPassthroughState.isCameraXActive) {
                    resolvePassthroughSnapshotMaxLongEdgePx(currentDeviceTier)
                } else {
                    0
                }
                val captureMaxLongEdgePx = resolveSnapshotCaptureMaxLongEdgePx(
                    deviceTier = currentDeviceTier,
                    batterySaver = effectiveBatterySaver,
                    thermalProtectionActive = thermalProtectionActive,
                )
                val effectiveMaxLongEdgePx = when {
                    passthroughMaxLongEdgePx > 0 && captureMaxLongEdgePx > 0 ->
                        minOf(passthroughMaxLongEdgePx, captureMaxLongEdgePx)

                    passthroughMaxLongEdgePx > 0 -> passthroughMaxLongEdgePx

                    else -> captureMaxLongEdgePx
                }
                val passthroughBgProvider: (suspend () -> Bitmap?)? = if (cameraPassthroughState.isCameraXActive) {
                    {
                        passthroughPreviewViewRef?.let { previewView ->
                            capturePassthroughPreviewBitmap(
                                previewView = previewView,
                                maxLongEdgePx = effectiveMaxLongEdgePx,
                            )
                        }
                    }
                } else {
                    null
                }
                val bmp = captureViewportSnapshotBitmap(
                    sv = sv,
                    renderer = renderer,
                    requestHdr = renderer.isHdrSnapshotEligible(effectiveBatterySaver, thermalProtectionActive),
                    batterySaver = effectiveBatterySaver,
                    passthroughCameraBackgroundProvider = passthroughBgProvider,
                    thermalProtectionActive = thermalProtectionActive,
                    maxLongEdgePx = effectiveMaxLongEdgePx,
                )
                if (bmp != null) {
                    val activeGrade = app.linkpoint.core.scene.CinematicLook.resolve(host.cinematicLook.value)
                    val shouldCaptureBefore = shouldCaptureSnapshotBeforeFrame(
                        colorGradingActive = activeGrade.colorGradingActive,
                        hasReferenceLook = savedComparison.referenceLook != null,
                        activeBackend = host.renderBackendStatus.value.activeBackend,
                        deviceTier = currentDeviceTier,
                        batterySaver = effectiveBatterySaver,
                        thermalProtectionActive = thermalProtectionActive,
                    )
                    val beforeBmp = if (shouldCaptureBefore) {
                        renderer.cinematicLookComparison = savedComparison.copy(
                            splitWipeEnabled = false,
                            bypassActive = true,
                        )
                        delay(64)
                        captureViewportSnapshotBitmap(
                            sv = sv,
                            renderer = renderer,
                            requestHdr = false,
                            batterySaver = effectiveBatterySaver,
                            passthroughCameraBackgroundProvider = passthroughBgProvider,
                            thermalProtectionActive = thermalProtectionActive,
                            maxLongEdgePx = effectiveMaxLongEdgePx,
                        )
                    } else {
                        null
                    }
                    val currentVideoState = renderer.videoRecordingState.value
                    val motionClip = if (
                        currentVideoState.isReplayArmed &&
                        currentVideoState.replayBufferedBytes > 0L &&
                        SnapshotCapture.isMotionExportSupported(
                            is360Panorama = false,
                            deviceTier = host.deviceTierState.value,
                            batterySaverEnabled = effectiveBatterySaver,
                            severeThermalActive = host.displayPowerMonitor.telemetry.value.powerState.isSevereThermal,
                        )
                    ) {
                        renderer.extractTrailingReplayMp4()
                    } else {
                        null
                    }
                    host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                    snapshotPreviewIs360 = false
                    snapshotPreviewStudioBackdrop = host.cinematicLook.value.studioBackdrop
                    snapshotPreviewMotionClip = motionClip
                    snapshotPreviewBeforeBitmap = beforeBmp
                    snapshotPreviewBeforeLabel = savedComparison.referenceLabel
                    snapshotPreviewBitmap = bmp
                    onCaptureSuccess()
                } else {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.phototools_status_snapshot_failed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.phototools_status_snapshot_failed)
            } finally {
                renderer.cinematicLookComparison = host.cinematicLookComparison.value
                if (hudSnapshot != null) {
                    renderer.restoreTemporaryHudSuppression(hudSnapshot)
                    displayedHud = renderer.displayedHudId
                }
                isSuppressingHudForSnapshot = false
                setBusy(false)
            }
        }
    }

    fun trigger360Panorama() {
        if (capturingPhoto) return
        val sv = surfaceViewRef ?: return
        if (host.cinematicLookComparison.value.splitWipeEnabled) {
            host.setCinematicLookSplitWipeEnabled(false)
        }
        capturingPhoto = true
        capturing360 = true
        captureStatus = ctx.getString(R.string.world_snapshot_360_capturing)
        val metadata = currentSnapshotMetadata()
        scope.launch {
            try {
                val tierDefaults = DeviceTierDefaults.forTier(deviceTier)
                val faceSize = tierDefaults.panoramaFaceSizePx
                val outWidth = tierDefaults.panoramaOutputWidth
                val outHeight = tierDefaults.panoramaOutputHeight
                val origin = renderer.currentEyePosition()
                val captured = captureCubemapFaces(
                    renderer = renderer,
                    origin = origin,
                    perFaceTimeoutMs = CubemapCaptureCoordinator.DEFAULT_FACE_READY_TIMEOUT_MS,
                    scrimDelayMs = CubemapCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
                    captureFace = {
                        SnapshotCapture.captureSurfaceBitmap(sv, targetWidth = faceSize, targetHeight = faceSize)
                    },
                    recycleFace = { bmp ->
                        if (!bmp.isRecycled) bmp.recycle()
                    },
                )
                if (captured != null && captured.size == 6) {
                    captureStatus = ctx.getString(R.string.world_snapshot_360_stitching)
                    val stitched = SnapshotCapture.stitch360PanoramaBitmap(
                        faces = captured.toTypedArray(),
                        outWidth = outWidth,
                        outHeight = outHeight,
                    )
                    if (stitched != null) {
                        val saved = SnapshotCapture.saveBitmapToDevice(
                            context = ctx,
                            bitmap = stitched,
                            format = SnapshotFormat.JPEG,
                            resolution = SnapshotResolution.NATIVE,
                            metadata = metadata,
                            includePostcardBadge = false,
                            is360Panorama = true,
                            journalStore = host.snapshotJournalStore,
                            accountScope = host.activeAccountKey(),
                        )
                        host.playUiSound(UiSoundEffect.SNAPSHOT_SHUTTER, respectDoNotDisturb = false)
                        performHaptic(if (saved != null) HapticEffect.CONFIRM else HapticEffect.REJECT)
                        captureStatus = if (saved != null) {
                            ctx.getString(R.string.world_snapshot_360_saved, saved)
                        } else {
                            ctx.getString(R.string.world_snapshot_360_stitch_failed)
                        }
                        snapshotPreviewIs360 = true
                        snapshotPreviewStudioBackdrop = StudioBackdropMode.WORLD
                        snapshotPreviewMotionClip = null
                        snapshotPreviewBeforeBitmap = null
                        snapshotPreviewBeforeLabel = null
                        snapshotPreviewBitmap = stitched
                        showSnapshotPreview = true
                        activeTool = ActiveWorldTool.NONE
                    } else {
                        performHaptic(HapticEffect.REJECT)
                        captureStatus = ctx.getString(R.string.world_snapshot_360_stitch_failed)
                    }
                } else {
                    performHaptic(HapticEffect.REJECT)
                    captureStatus = ctx.getString(R.string.world_snapshot_360_interrupted)
                }
            } finally {
                renderer.cubemapPoseOverride = null
                capturing360 = false
                capturingPhoto = false
            }
        }
    }
}

@Composable
internal fun WorldScreenState.SyncRendererGraphicsAndDeviceSettings() {
    // Synchronize rarely changed graphics, display, XR, and power-user settings into the active WorldRenderEngine.
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, deviceTier) {
        renderer.updateDeviceTier(deviceTier)
        if (renderer is WorldRenderer) {
            val missing = renderer.missingMaterialsForTier(deviceTier)
            if (missing.isNotEmpty()) {
                val activeTargetApi = renderer.activeFilamentApi
                val _ = StagedMaterialPreloader.stageMissingMaterials(
                    engine = renderer,
                    missingNames = missing,
                    prepareMaterial = { name ->
                        MobileMaterialCompiler.prepareOptionalMaterialPayload(ctx, name, targetApi = activeTargetApi)
                    },
                    attachMaterial = { activeRenderer, name, payload ->
                        activeRenderer.attachOptionalMaterial(name, payload)
                    },
                    warmMaterialVariant = { activeRenderer, name ->
                        val _ = activeRenderer.warmOptionalMaterialVariant(name)
                    },
                    cancelPendingWarmups = { activeRenderer ->
                        activeRenderer.cancelPendingMaterialWarmups()
                    },
                    onMaterialFailure = { name, error ->
                        Log.w("WorldScreen", "Deferred material '$name' failed to stage on tier upgrade; continuing without it", error)
                    },
                )
            }
        }
    }
    val skyIbl by host.dynamicSkyIbl.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, skyIbl) { renderer.dynamicSkyIbl = skyIbl }
    val shadowDetail by host.shadowDetail.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, shadowDetail) { renderer.shadowDetail = shadowDetail }
    val glowOn by host.glowOn.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, glowOn) { renderer.glowOn = glowOn }
    val complexityXRayEnabled by host.complexityXRayEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, complexityXRayEnabled) { renderer.showComplexityXRay = complexityXRayEnabled }
    val objectBudgetXRayEnabled by host.objectBudgetXRayEnabled.collectAsStateWithLifecycle()
    val objectBudgetMetric by host.objectBudgetMetric.collectAsStateWithLifecycle()
    val parcelLandResourcesReport by host.parcelLandResourcesReport.collectAsStateWithLifecycle()
    val currentParcelForBudget by host.session.parcel.collectAsStateWithLifecycle()
    DisposableEffect(host, renderer) {
        host.residentTextureBytesProvider = renderer::residentBytesForTexture
        onDispose {
            host.residentTextureBytesProvider = null
        }
    }
    LaunchedEffect(renderer, objectBudgetXRayEnabled) {
        renderer.showObjectBudgetXRay = objectBudgetXRayEnabled
        if (!objectBudgetXRayEnabled) {
            renderer.objectBudgetBadges = emptyMap()
        }
    }
    LaunchedEffect(
        renderer,
        objectBudgetXRayEnabled,
        objectBudgetMetric,
        parcelLandResourcesReport,
        currentParcelForBudget,
    ) {
        if (!objectBudgetXRayEnabled) {
            renderer.objectBudgetBadges = emptyMap()
            return@LaunchedEffect
        }
        var lastVersion = -1L
        while (true) {
            val currentVersion = host.session.scene.version
            if (currentVersion != lastVersion) {
                lastVersion = currentVersion
                val snapshot = app.linkpoint.core.scene.ParcelBudgetAggregator.buildSnapshot(
                    scene = host.session.scene,
                    referencePos = host.session.agentPosition.value,
                    landResourcesReport = parcelLandResourcesReport,
                    residentTextureBytesLookup = renderer::residentBytesForTexture,
                    sortMetric = objectBudgetMetric,
                )
                renderer.objectBudgetBadges = buildObjectBudgetBadges(snapshot, objectBudgetMetric)
            }
            kotlinx.coroutines.delay(500L)
        }
    }
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showLookAtCrosshairs) { renderer.showLookAtCrosshairs = showLookAtCrosshairs }
    LaunchedEffect(renderer, showLookAtNames) { renderer.showLookAtNames = showLookAtNames }
    LaunchedEffect(renderer, hideOwnLookAtCrosshair) { renderer.hideOwnLookAtCrosshair = hideOwnLookAtCrosshair }
    LaunchedEffect(renderer, showLookAtLines) { renderer.showLookAtLines = showLookAtLines }
    val showPropertyLines by host.showPropertyLines.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showPropertyLines) { renderer.showPropertyLines = showPropertyLines }
    val showLandOwners by host.showLandOwners.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showLandOwners) { renderer.showLandOwners = showLandOwners }
    val banLineMode by host.banLineMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, banLineMode) { renderer.banLineMode = banLineMode }
    val antiAliasingMode by host.antiAliasingMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, antiAliasingMode) { renderer.antiAliasingMode = antiAliasingMode }
    val ssaoQuality by host.ssaoQuality.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, ssaoQuality) { renderer.ssaoQuality = ssaoQuality }
    val ssrEnabled by host.ssrEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, ssrEnabled) { renderer.ssrEnabled = ssrEnabled }
    val pbrMaterialsEnabled by host.pbrMaterialsEnabled.collectAsStateWithLifecycle()
    val effectivePbrMaterialsEnabled = renderBackendStatus.effectivePbrEnabled(pbrMaterialsEnabled)
    LaunchedEffect(renderer, effectivePbrMaterialsEnabled) {
        renderer.pbrMaterialsEnabled = effectivePbrMaterialsEnabled
    }
    val bounceLightLevel by host.bounceLightLevel.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, bounceLightLevel) { renderer.bounceLightLevel = bounceLightLevel }
    val adaptiveExposure by host.adaptiveExposure.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, adaptiveExposure) { renderer.adaptiveExposureEnabled = adaptiveExposure }
    val auroraSettings by host.auroraSettings.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, auroraSettings) { renderer.auroraSettings = auroraSettings }
    val weatherSettings by host.weatherSettings.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, weatherSettings) { renderer.weatherSettings = weatherSettings }
    val cinematicLook by host.cinematicLook.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, cinematicLook) { renderer.cinematicLook = cinematicLook }
    val cinematicLookComparison by host.cinematicLookComparison.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, cinematicLookComparison) { renderer.cinematicLookComparison = cinematicLookComparison }
    val pendingCamPreset by host.pendingCameraPreset.collectAsStateWithLifecycle()
    LaunchedEffect(pendingCamPreset, renderer) {
        val req = pendingCamPreset ?: return@LaunchedEffect
        val bodyYaw = host.session.bodyYawRadians
        when (req.second.lowercase(Locale.ROOT)) {
            "behind" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.BEHIND, bodyYaw)
            "shoulder" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.SHOULDER, bodyYaw)
            "front" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.FRONT, bodyYaw)
            "left" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.LEFT, bodyYaw)
            "right" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.RIGHT, bodyYaw)
            "overhead" -> renderer.cameraRig.snapToPreset(CameraSnapPreset.OVERHEAD, bodyYaw)
            "reset" -> renderer.cameraRig.resetToDefault(bodyYaw)
        }
        host.consumeCameraPreset(req.first)
    }
    val pendingSkeletonReset by host.pendingSkeletonReset.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSkeletonReset, renderer) {
        val reqId = pendingSkeletonReset ?: return@LaunchedEffect
        renderer.resetAvatarSkeleton(host.session.selfId)
        host.consumeAvatarSkeletonReset(reqId)
    }
    val vramBudgetMb by host.vramBudgetMb.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, vramBudgetMb) { renderer.setVramBudgetMb(vramBudgetMb) }
    val assetBlacklist by host.assetBlacklist.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, assetBlacklist) { renderer.setAssetBlacklist(assetBlacklist) }
    val safeArrivalOverride by host.safeArrivalOverrideState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, safeArrivalOverride.active) {
        renderer.setSafeArrivalOverrideActive(safeArrivalOverride.active)
    }
    val stereoEnabled by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, stereoEnabled) { renderer.stereoPreviewEnabled = stereoEnabled }
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, gpuSkinning) { renderer.gpuSkinningEnabled = gpuSkinning }
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, shadowScale) { renderer.shadowResolutionScale = shadowScale }
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, drawDistanceMeters, safeArrivalOverride.active) {
        val effectiveDrawDistance = safeArrivalOverride.effectiveDrawDistanceMeters(drawDistanceMeters)
        renderer.drawDistanceMeters = effectiveDrawDistance
        host.session.updateDrawDistance(effectiveDrawDistance)
    }
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, maxDrawnObjects) { renderer.maxDrawnObjects = maxDrawnObjects }
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, lodFactor) { renderer.lodFactor = lodFactor }
    val avatarPhysicsDetail by host.avatarPhysicsDetail.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, avatarPhysicsDetail) { renderer.avatarPhysicsDetail = avatarPhysicsDetail }
    val dynamicResolution by host.dynamicResolutionEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, dynamicResolution) { renderer.dynamicResolutionEnabled = dynamicResolution }
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, batterySaver) { renderer.batterySaverEnabled = batterySaver }
    val isInPip by host.isInPictureInPictureMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, isInPip) { renderer.pictureInPictureMode = isInPip }
    val externalPresentationState by host.externalPresentationState.collectAsStateWithLifecycle()
    DisposableEffect(renderer) {
        host.registerActiveWorldRenderEngine(renderer)
        onDispose {
            host.unregisterActiveWorldRenderEngine(renderer)
        }
    }
    LaunchedEffect(
        renderer,
        externalPresentationState.isPresentingExternally,
        externalPresentationState.externalSurfaceReady,
    ) {
        renderer.externalDisplayOnlyMode = externalPresentationState.isPresentingExternally &&
            externalPresentationState.externalSurfaceReady
    }
    LaunchedEffect(renderer, externalPresentationState.showWornHudsOnExternalDisplay) {
        renderer.showWornHudsOnExternalDisplay = externalPresentationState.showWornHudsOnExternalDisplay
    }
    val vsyncMode by host.vsyncMode.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, vsyncMode) { renderer.vsyncMode = vsyncMode }
    val frameRateCap by host.frameRateCap.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, frameRateCap) { renderer.frameRateCap = frameRateCap }
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, keepWorldInBackground) { renderer.backgroundWarmupEnabled = keepWorldInBackground }
    val pocketModeEnabled by host.pocketModeEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, pocketModeEnabled) { renderer.pocketModeEnabled = pocketModeEnabled }
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val perfMonitorEnabled by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val showRenderStats by host.showRenderStats.collectAsStateWithLifecycle()
    val showLagMeter by host.showLagMeter.collectAsStateWithLifecycle()
    val telemetryVerbosity by host.telemetryVerbosity.collectAsStateWithLifecycle()
    val mouselookSelfVisibility by host.mouselookSelfVisibility.collectAsStateWithLifecycle()
    val showHudsInMouselook by host.showHudsInMouselook.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showHudsInMouselook) {
        renderer.showHudsInMouselook = showHudsInMouselook
    }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, hapticsEnabled) { renderer.hapticsEnabled = hapticsEnabled }
    LaunchedEffect(renderer, audioSettings.mediaOn) {
        renderer.sharedMediaEnabled = audioSettings.mediaOn
    }
    LaunchedEffect(audioSettings.mediaOn) {
        if (!audioSettings.mediaOn) {
            host.session.clearObjectMediaFocus()
        }
    }
    val doubleTapLandAction by host.doubleTapLandAction.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, doubleTapLandAction) {
        renderer.doubleTapLandEnabled = doubleTapLandAction.isEnabled
    }
    val xrIpdMm by host.xrIpdMm.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, xrIpdMm, stereoEnabled) {
        renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(
            enabled = stereoEnabled,
            ipdMeters = xrIpdMm / 1000f,
        )
    }
    val xrHeadTracking by host.xrHeadTrackingEnabled.collectAsStateWithLifecycle()
    DisposableEffect(xrManager, renderer, isActive, stereoEnabled, xrHeadTracking, stereoHeadTrackingPaused) {
        xrManager.onHeadPose = { q ->
            renderer.cameraRig.stereo = renderer.cameraRig.stereo.copy(headRotation = q)
        }
        if (isActive && stereoEnabled && xrHeadTracking && !stereoHeadTrackingPaused) {
            xrManager.startTracking()
        } else {
            xrManager.stopTracking()
        }
        onDispose {
            xrManager.stopTracking()
            xrManager.onHeadPose = null
        }
    }
    LaunchedEffect(stereoEnabled) {
        if (!stereoEnabled) stereoHeadTrackingPaused = false
    }
    LaunchedEffect(renderer, stereoHeadTrackingPaused) {
        renderer.stereoHeadTrackingPaused = stereoHeadTrackingPaused
    }
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val renderDebugFilter by host.renderDebugFilter.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, activeBeacon) { renderer.activeBeacon = activeBeacon }

    val focusTarget by host.focusCameraTarget.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, focusTarget) {
        val target = focusTarget ?: return@LaunchedEffect
        renderer.cameraRig.focusOn(target)
        host.focusCameraTarget.value = null
    }

    val inputConfig by host.worldInput.config.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, inputConfig.lookSensitivity, inputConfig.invertLookX, inputConfig.invertLookY) {
        renderer.cameraRig.lookPreferences = CameraLookPreferences(
            sensitivity = inputConfig.lookSensitivity,
            invertX = inputConfig.invertLookX,
            invertY = inputConfig.invertLookY,
        )
    }

    this.deviceTier = deviceTier
    this.safeArrivalOverride = safeArrivalOverride
    this.cinematicLook = cinematicLook
    this.vramBudgetMb = vramBudgetMb
    this.stereoEnabled = stereoEnabled
    this.batterySaver = batterySaver
    this.isInPip = isInPip
    this.externalPresentationState = externalPresentationState
    this.keepWorldInBackground = keepWorldInBackground
    this.developerMode = developerMode
    this.perfMonitorEnabled = perfMonitorEnabled
    this.showRenderStats = showRenderStats
    this.showLagMeter = showLagMeter
    this.telemetryVerbosity = telemetryVerbosity
    this.mouselookSelfVisibility = mouselookSelfVisibility
    this.showHudsInMouselook = showHudsInMouselook
    this.hapticsEnabled = hapticsEnabled
    this.doubleTapLandAction = doubleTapLandAction
    this.activeBeacon = activeBeacon
    this.renderDebugFilter = renderDebugFilter
    this.complexityXRayEnabled = complexityXRayEnabled
    this.objectBudgetXRayEnabled = objectBudgetXRayEnabled
    this.objectBudgetMetric = objectBudgetMetric
    this.showLookAtCrosshairs = showLookAtCrosshairs
    this.showLookAtLines = showLookAtLines
    this.inputConfig = inputConfig
}

@Composable
internal fun WorldScreenState.SyncCameraPassthroughAndHudLoupeEffects() {
    val cameraPassthroughPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.CAMERA_PASSTHROUGH,
    )
    requestCameraPassthroughPermission = remember(this, cameraPassthroughPermissionRequester, host, ctx) {
        {
            cameraPassthroughPermissionRequester.request(
                onGranted = {
                    passthroughPermissionGranted = true
                    passthroughPermissionDenied = false
                    passthroughNoticeOverride = null
                    passthroughCameraError = null
                    passthroughMemoryTrimPaused = false
                    host.updateCinematicLook(
                        CameraPassthroughPolicy.resolveBackdropSelection(
                            current = this.cinematicLook,
                            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
                            hasExplicitObjectIsolation = this.renderDebugFilter.isolatedLocalId != null,
                        ),
                    )
                },
                onDenied = {
                    passthroughPermissionGranted = false
                    passthroughPermissionDenied = true
                    passthroughNoticeOverride = ctx.getString(R.string.world_phototools_passthrough_unavailable_permission)
                    performHaptic(HapticEffect.REJECT)
                    if (this.cinematicLook.studioBackdrop.isTransparentPassthrough) {
                        host.updateCinematicLook(this.cinematicLook.copy(studioBackdrop = StudioBackdropMode.WORLD))
                    }
                },
            )
        }
    }
    LaunchedEffect(isWorldResumed) {
        if (isWorldResumed) {
            passthroughPermissionGranted = ctx.checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            clearHudLoupeSession()
        }
    }
    DisposableEffect(ctx) {
        val trimCallbacks = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (mapTrimMemoryLevel(level, deviceTier) != null) {
                    clearHudLoupeSession()
                    if (cameraPassthroughState.isCameraXActive) {
                        passthroughMemoryTrimPaused = true
                    }
                }
            }

            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Android ComponentCallbacks")
            override fun onLowMemory() {
                clearHudLoupeSession()
                if (cameraPassthroughState.isCameraXActive) {
                    passthroughMemoryTrimPaused = true
                }
            }
        }
        ctx.registerComponentCallbacks(trimCallbacks)
        onDispose {
            ctx.unregisterComponentCallbacks(trimCallbacks)
        }
    }
    LaunchedEffect(cameraPassthroughState.shouldRevertBackdrop, cinematicLook.studioBackdrop) {
        if (cameraPassthroughState.shouldRevertBackdrop && cinematicLook.studioBackdrop.isTransparentPassthrough) {
            passthroughNoticeOverride = when (cameraPassthroughState.unavailableReason) {
                CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_backend)

                CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_no_camera)

                CameraPassthroughUnavailableReason.PERMISSION_DENIED ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_permission)

                else -> passthroughNoticeOverride
            }
            host.updateCinematicLook(cinematicLook.copy(studioBackdrop = StudioBackdropMode.WORLD))
        }
    }
    LaunchedEffect(host, cinematicLook.studioBackdrop.isTransparentPassthrough) {
        if (!cinematicLook.studioBackdrop.isTransparentPassthrough) {
            severeAdaptiveBudgetActive = false
            return@LaunchedEffect
        }
        host.latestWorldStats.collect { stats ->
            severeAdaptiveBudgetActive = isSevereAdaptiveFrameBudget(stats)
        }
    }
    LaunchedEffect(cinematicLook.studioBackdrop.isTransparentPassthrough, isWorldResumed, deviceTier) {
        if (cinematicLook.studioBackdrop.isTransparentPassthrough && isWorldResumed) {
            arCoreAvailability = if (deviceTier == DeviceTier.CONSTRAINED) {
                ArCoreAvailabilityStatus.UNSUPPORTED
            } else {
                ArCoreAvailabilityProber.probe(ctx)
            }
        } else if (!cinematicLook.studioBackdrop.isTransparentPassthrough) {
            arCoreSessionFailed = false
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            passthroughMemoryTrimPaused = false
        }
    }
    LaunchedEffect(
        renderer,
        cameraPassthroughState.isArCoreActive,
        cameraPassthroughState.liveLightMatchEnabled,
        arSpatialInspectorSubject,
    ) {
        val passthroughAllowed = arSpatialInspectorSubject == null
        renderer.setArCorePassthroughConfig(
            enabled = passthroughAllowed && cameraPassthroughState.isArCoreActive,
            liveLightMatchEnabled = passthroughAllowed && cameraPassthroughState.liveLightMatchEnabled,
        )
    }
    LaunchedEffect(renderer, hudLoupeModeEnabled, hudMacroRecordModeEnabled) {
        renderer.hudLoupeModeEnabled = hudLoupeModeEnabled || hudMacroRecordModeEnabled
    }
    LaunchedEffect(host) {
        host.hudLoupeTrimSignal.drop(1).collect {
            releaseHudLoupeSnapshotBitmap()
        }
    }
    LaunchedEffect(host) {
        host.cameraPassthroughTrimSignal.drop(1).collect {
            if (cameraPassthroughState.isCameraXActive) {
                passthroughMemoryTrimPaused = true
            }
        }
    }
    LaunchedEffect(host) {
        host.snapshotPreviewTrimEvent.drop(1).collect { event ->
            applySnapshotPreviewMemoryTrim(
                tier = event.tier,
                canDismiss = snapshotPreviewCanDismiss,
                dropBeforeBitmap = {
                    snapshotPreviewBeforeBitmap = null
                    snapshotPreviewBeforeLabel = null
                },
                clearPreview = { clearSnapshotPreview() },
            )
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                clearHudLoupeSession()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(renderer, surfaceViewRef) {
        renderer.onHudLoupeStart = { x, y ->
            hudLoupeX = x
            hudLoupeY = y
            hudLoupePinOnRelease = hudMacroRecordModeEnabled
            hudLoupeActive = true
            performHaptic(HapticEffect.CHIP_TAP)
            hudLoupeSnapshotJob?.cancel()
            val sv = surfaceViewRef
            if (sv != null && sv.width > 0 && sv.height > 0) {
                val loupeMaxLongEdgePx = resolveHudLoupeMaxLongEdgePx(
                    deviceTier = deviceTier,
                    batterySaver = batterySaver,
                )
                hudLoupeSnapshotJob = scope.launch {
                    val bmp = runCatching {
                        captureViewportSnapshotBitmap(
                            sv = sv,
                            renderer = renderer,
                            requestHdr = false,
                            batterySaver = batterySaver,
                            maxLongEdgePx = loupeMaxLongEdgePx,
                        )
                    }.getOrNull()
                    if (hudLoupeActive && bmp != null) {
                        val previous = hudLoupeSnapshotBitmap
                        hudLoupeSnapshotBitmap = bmp
                        if (previous != null && previous !== bmp && !previous.isRecycled) {
                            previous.recycle()
                        }
                    } else if (bmp != null && !bmp.isRecycled) {
                        bmp.recycle()
                    }
                }
            }
            true
        }
        renderer.onHudLoupeMove = { x, y ->
            hudLoupeX = x
            hudLoupeY = y
        }
        renderer.onHudLoupeCommit = { x, y ->
            val shouldPin = hudLoupePinOnRelease || hudMacroRecordModeEnabled
            clearHudLoupeSession()
            val hit = renderer.commitHudLoupeTap(x, y)
            if (hit != null) {
                performHaptic(HapticEffect.CONFIRM)
                if (shouldPin) {
                    pendingMacroDraftHit = hit
                    hudMacroRecordModeEnabled = false
                }
            } else {
                performHaptic(HapticEffect.REJECT)
                if (rlvaEnabled && (!host.session.rlva.canShowHud() || !host.session.rlva.canTouchHud(null))) {
                    val msg = ctx.getString(R.string.world_hud_rlva_touch_locked_notice)
                    val snackbarHost = worldSnackbarHost
                    if (snackbarHost != null) {
                        scope.launch {
                            val _ = snackbarHost.showSnackbar(msg)
                        }
                    }
                }
            }
        }
        renderer.onHudLoupeCancel = {
            clearHudLoupeSession()
        }
        onDispose {
            renderer.onHudLoupeStart = null
            renderer.onHudLoupeMove = null
            renderer.onHudLoupeCommit = null
            renderer.onHudLoupeCancel = null
            clearHudLoupeSession()
        }
    }
    DisposableEffect(renderer, cameraPassthroughState.active) {
        if (cameraPassthroughState.active) {
            renderer.onCameraPassthroughRecenter = {
                gyroViewfinder.recenter()
            }
            renderer.onArCoreTrackingStatusChanged = { status ->
                arCoreTrackingStatus = status
            }
            renderer.onArCoreSessionError = {
                arCoreSessionFailed = true
                arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            }
        } else {
            renderer.onCameraPassthroughRecenter = null
            renderer.onArCoreTrackingStatusChanged = null
            renderer.onArCoreSessionError = null
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
            renderer.cameraRig.resetPassthroughFraming()
        }
        onDispose {
            renderer.onCameraPassthroughRecenter = null
            renderer.onArCoreTrackingStatusChanged = null
            renderer.onArCoreSessionError = null
            if (!cameraPassthroughState.active) {
                renderer.cameraRig.resetPassthroughFraming()
            }
        }
    }
}

@Composable
internal fun WorldScreenState.SyncPrivacyAndRlvaPolicies() {
    val showHoverText by host.showHoverText.collectAsStateWithLifecycle()
    val showAvatarNameplates by host.showAvatarNameplates.collectAsStateWithLifecycle()
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatBubbleOpacity by host.chatBubbleOpacity.collectAsStateWithLifecycle()
    val chatBubbleFadeSeconds by host.chatBubbleFadeSeconds.collectAsStateWithLifecycle()
    val showObjectChatBubbles by host.showObjectChatBubbles.collectAsStateWithLifecycle()
    val liveCaptionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
    val voiceParticipants by host.session.voice.participants.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val effectiveShowHoverText = privacyShield.effectiveShowHoverText(showHoverText)
    LaunchedEffect(renderer, effectiveShowHoverText) { renderer.showHoverTextLabels = effectiveShowHoverText }
    val spatialPinRevision by host.spatialPinStore.revision.collectAsStateWithLifecycle()
    val activeRegion by host.session.region.collectAsStateWithLifecycle()
    val activeRegionName = activeRegion?.name?.trim().orEmpty()
    val activePinAccountScope = host.activeSpatialPinAccountScope()
    val activePinGridKey = host.activeSpatialPinGridKey()
    LaunchedEffect(renderer, activePinAccountScope, activePinGridKey, activeRegionName, spatialPinRevision) {
        val pins = if (activeRegionName.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                host.spatialPinStore.loadPinsForRegion(
                    accountScope = activePinAccountScope,
                    regionName = activeRegionName,
                )
            }
        }
        activeRegionSpatialPins = pins
        renderer.spatialPins = pins
        host.updateMiniMapRegionPins(pins)
    }
    LaunchedEffect(renderer, privacyShield.isActive) {
        renderer.showSpatialPinLabels = !privacyShield.isActive
    }
    val griefPanicShield by host.griefPanicShieldState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer) { renderer.setGriefGuard(host.griefGuard) }
    LaunchedEffect(renderer, griefPanicShield.active) { renderer.setGriefPanicShieldActive(griefPanicShield.active) }
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val allowAvatarNames = remember(rlvaEnabled, rlvaRestrictions) {
        !(rlvaEnabled && !host.session.rlva.canShowNames())
    }
    val rlvaCanReceiveChat = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canReceiveChat()
    }
    val effectiveShowAvatarNameplates = privacyShield.effectiveShowAvatarNameplates(
        savedShowAvatarNameplates = showAvatarNameplates,
        rlvaAllowsNames = allowAvatarNames,
    )
    val effectiveShowChatBubbles = privacyShield.effectiveShowChatBubbles(
        savedShowChatBubbles = showChatBubbles,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val effectiveShowVoiceCaptionBubbles = privacyShield.effectiveShowVoiceCaptionBubbles(
        savedShowVoiceCaptionBubbles = liveCaptionState.supported &&
            liveCaptionState.enabled &&
            liveCaptionState.layoutMode.showsSpatialBubbles,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val effectiveShowEdgeVoiceCaptionPills = privacyShield.effectiveShowVoiceCaptionBubbles(
        savedShowVoiceCaptionBubbles = liveCaptionState.supported &&
            liveCaptionState.enabled &&
            liveCaptionState.layoutMode.showsEdgePills,
        rlvaCanReceiveChat = rlvaCanReceiveChat,
    )
    val projectedVoiceCaptionInputs = remember(
        effectiveShowVoiceCaptionBubbles,
        liveCaptionState.activeCaptionsBySpeaker,
        liveCaptionState.translationEnabled,
        liveCaptionState.displayMode,
        voiceParticipants,
    ) {
        if (!effectiveShowVoiceCaptionBubbles) {
            emptyMap()
        } else {
            val active = liveCaptionState.activeSpeakerCaptions(nowMs = System.currentTimeMillis())
            if (active.isEmpty()) {
                emptyMap()
            } else {
                val out = LinkedHashMap<UUID, ProjectedVoiceCaptionInput>(active.size)
                for ((speakerId, segment) in active) {
                    val formatted = segment.formattedCaptionText(
                        translationEnabled = liveCaptionState.translationEnabled,
                        displayMode = liveCaptionState.displayMode,
                    )
                    if (formatted.isEmpty()) continue
                    val participant = voiceParticipants[speakerId]
                    val intensity = participant?.level?.coerceIn(0f, 1f)
                        ?: if (!segment.isFinal) 1f else 0.5f
                    out[speakerId] = ProjectedVoiceCaptionInput(
                        speakerId = speakerId,
                        text = formatted,
                        timestampMs = segment.timestampMs,
                        isFinal = segment.isFinal,
                        intensity = intensity,
                    )
                }
                out
            }
        }
    }
    LaunchedEffect(renderer, effectiveShowAvatarNameplates) {
        renderer.showAvatarNameplateLabels = effectiveShowAvatarNameplates
    }
    LaunchedEffect(
        renderer,
        effectiveShowChatBubbles,
        effectiveShowVoiceCaptionBubbles,
        projectedVoiceCaptionInputs,
        rlvaCanReceiveChat,
        privacyShield.isActive,
        showObjectChatBubbles,
        chatBubbleOpacity,
        chatBubbleFadeSeconds,
    ) {
        renderer.showChatBubbleLabels = effectiveShowChatBubbles
        renderer.allowChatBubbleLabels = rlvaCanReceiveChat && !privacyShield.isActive
        renderer.showObjectChatBubbleLabels = showObjectChatBubbles
        renderer.chatBubbleOpacity = chatBubbleOpacity
        renderer.chatBubbleFadeDurationMs = chatBubbleFadeSeconds * 1_000L
        renderer.showVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles
        renderer.allowVoiceCaptionBubbles = rlvaCanReceiveChat && !privacyShield.isActive
        renderer.voiceCaptionInputs = projectedVoiceCaptionInputs
    }
    val rlvaCanAlwaysRun = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canAlwaysRun()
    }
    val rlvaCanFly = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canFly()
    }
    val rlvaCanSitGround = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || (host.session.rlva.canSit() && host.session.rlva.canSitGround())
    }
    val rlvaCanUnsit = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canUnsit()
    }
    val rlvaCanShowHud = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShowHud()
    }
    val rlvaMouselookForced = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && (host.session.rlva.maxCameraDistanceMeters()?.let { it <= CameraRig.MOUSELOOK_LOCK_MAX_DISTANCE } == true)
    }
    LaunchedEffect(renderer, allowAvatarNames, privacyShield.isActive) {
        renderer.allowAvatarNameplateLabels = allowAvatarNames && !privacyShield.isActive
    }
    val rlvaVisionSphere by host.session.rlvaVisionSphere.collectAsStateWithLifecycle()

    this.privacyShield = privacyShield
    this.griefPanicShield = griefPanicShield
    this.effectiveShowHoverText = effectiveShowHoverText
    this.rlvaEnabled = rlvaEnabled
    this.rlvaRestrictions = rlvaRestrictions
    this.allowAvatarNames = allowAvatarNames
    this.effectiveShowAvatarNameplates = effectiveShowAvatarNameplates
    this.effectiveShowChatBubbles = effectiveShowChatBubbles
    this.effectiveShowVoiceCaptionBubbles = effectiveShowVoiceCaptionBubbles
    this.effectiveShowEdgeVoiceCaptionPills = effectiveShowEdgeVoiceCaptionPills
    this.rlvaCanReceiveChat = rlvaCanReceiveChat
    this.chatBubbleOpacity = chatBubbleOpacity
    this.rlvaCanAlwaysRun = rlvaCanAlwaysRun
    this.rlvaCanFly = rlvaCanFly
    this.rlvaCanSitGround = rlvaCanSitGround
    this.rlvaCanUnsit = rlvaCanUnsit
    this.rlvaCanShowHud = rlvaCanShowHud
    this.rlvaMouselookForced = rlvaMouselookForced
    this.rlvaVisionSphere = rlvaVisionSphere
}

@Composable
internal fun WorldScreenState.SyncAvatarLocomotionSessionFlags() {
    val isSeated by host.session.isSeated.collectAsStateWithLifecycle()
    val isGroundSitting by host.session.isGroundSitting.collectAsStateWithLifecycle()
    val scriptControls by host.session.scriptControls.collectAsStateWithLifecycle()
    val isFlying by host.session.isFlying.collectAsStateWithLifecycle()
    val alwaysRun by host.session.alwaysRun.collectAsStateWithLifecycle()
    val parcelAllowsFly by host.session.parcelAllowsFly.collectAsStateWithLifecycle()
    val quickTouch by host.quickTouchEnabled.collectAsStateWithLifecycle()

    this.isSeated = isSeated
    this.isGroundSitting = isGroundSitting
    this.scriptControls = scriptControls
    this.isFlying = isFlying
    this.alwaysRun = alwaysRun
    this.parcelAllowsFly = parcelAllowsFly
    this.quickTouch = quickTouch
}

@Composable
internal fun WorldScreenState.SyncInspectorPromptAndIntegrationFlows() {
    val mcpStatus by host.mcpStatus.collectAsStateWithLifecycle()
    val mcpPendingApprovals by host.mcpPendingApprovals.collectAsStateWithLifecycle()
    val mcpKillSwitchEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val pendingTeleportPrompt by host.pendingTeleportPrompt.collectAsStateWithLifecycle()
    val pendingChatCommandPrompt by host.pendingChatCommandPrompt.collectAsStateWithLifecycle()
    val pendingRoutineTrigger by host.pendingRoutineTrigger.collectAsStateWithLifecycle()
    val groupInspectorState by host.groupInspectorState.collectAsStateWithLifecycle()
    val parcelInspectorState by host.parcelInspectorState.collectAsStateWithLifecycle()
    val pendingAgentActionPrompt by host.pendingAgentActionPrompt.collectAsStateWithLifecycle()
    val pendingObjectImInfo by host.pendingObjectImInfo.collectAsStateWithLifecycle()
    val experienceInspectorState by host.experienceInspectorState.collectAsStateWithLifecycle()
    val classifiedInspectorState by host.classifiedInspectorState.collectAsStateWithLifecycle()
    val eventInspectorState by host.eventInspectorState.collectAsStateWithLifecycle()
    val activeTeleport by host.session.teleportSession.collectAsStateWithLifecycle()
    val activeError by host.errorRecoveryManager.activeError.collectAsStateWithLifecycle()

    this.mcpStatus = mcpStatus
    this.mcpPendingApprovals = mcpPendingApprovals
    this.mcpKillSwitchEngaged = mcpKillSwitchEngaged
    this.lovenseConfig = lovenseConfig
    this.lovenseStatus = lovenseStatus
    this.pendingTeleportPrompt = pendingTeleportPrompt
    this.pendingChatCommandPrompt = pendingChatCommandPrompt
    this.pendingRoutineTrigger = pendingRoutineTrigger
    this.groupInspectorState = groupInspectorState
    this.parcelInspectorState = parcelInspectorState
    this.pendingAgentActionPrompt = pendingAgentActionPrompt
    this.pendingObjectImInfo = pendingObjectImInfo
    this.experienceInspectorState = experienceInspectorState
    this.classifiedInspectorState = classifiedInspectorState
    this.eventInspectorState = eventInspectorState
    this.activeTeleport = activeTeleport
    this.activeError = activeError
}

@Composable
internal fun WorldScreenState.SyncNearbyAvatarComplexity() {
    val nearbyAvatarComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
    this.nearbyAvatarComplexity = nearbyAvatarComplexity
}

@Composable
internal fun WorldScreenState.SyncDisplayPowerTelemetry() {
    val displayPowerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    this.severeThermalActive = displayPowerTelemetry.powerState.isSevereThermal
    this.thermalThrottlingActive = displayPowerTelemetry.powerState.thermalThrottling
    this.thermalProtectionActive = displayPowerTelemetry.powerState.isThermalProtectionActive
    this.effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayPowerTelemetry,
    )
}

@Composable
internal fun WorldScreenState.SyncAvatarPoseState() {
    val avatarPoseState by host.avatarPoseState.collectAsStateWithLifecycle()
    val multiAvatarPoseState by host.multiAvatarPoseState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, avatarPoseState) { renderer.avatarPoseState = avatarPoseState }
    LaunchedEffect(renderer, multiAvatarPoseState) { renderer.multiAvatarPoseState = multiAvatarPoseState }
    this.avatarPoseState = avatarPoseState
}

@Composable
internal fun WorldScreenState.SyncMiniMapState() {
    val miniMapState by host.miniMapState.collectAsStateWithLifecycle()
    this.miniMapState = miniMapState
}

@Composable
internal fun WorldScreenState.SyncAutoPilotState() {
    val autoPilotState by host.session.autoPilot.collectAsStateWithLifecycle()
    this.autoPilotState = autoPilotState
}

@Composable
internal fun WorldScreenState.SyncGriefGuardState() {
    val griefGuardState by host.griefGuardState.collectAsStateWithLifecycle()
    this.griefGuardState = griefGuardState
}

@Composable
internal fun WorldScreenState.SyncAvatarComplexitySettings() {
    val maxArc by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
    val alwaysShowFriends by host.alwaysShowFriends.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val friendIds = remember(friends) { friends.mapTo(HashSet(friends.size)) { it.id } }
    LaunchedEffect(renderer, maxArc, avatarOverrides, alwaysShowFriends, friendIds) {
        renderer.setAvatarComplexitySettings(
            maxArc = maxArc,
            overrides = avatarOverrides,
            alwaysShowFriends = alwaysShowFriends,
            friendIds = friendIds,
        )
    }
}

@Composable
internal fun SyncEffectivePredictivePreloading(
    host: ViewerHost,
    renderer: WorldRenderEngine,
) {
    val predictivePreloading by host.effectivePredictivePreloading.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, predictivePreloading) {
        renderer.predictiveTexturePreloadingEnabled = predictivePreloading
    }
}

@Composable
internal fun WorldScreenState.SyncSessionAndHudSettings() {
    val currentSplitCockpitDockedState by rememberUpdatedState(isSplitCockpitDocked)
    val currentOnOpenDockedPaneState by rememberUpdatedState(onOpenDockedPane)
    val currentAnyOverlayOpenState by rememberUpdatedState(anyOverlayOpen)
    val latestIsActiveState by rememberUpdatedState(isActive)
    val latestIsInPipState by rememberUpdatedState(isInPip)
    val placesDrawerOpenState by host.placesDrawerOpen.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val mcpWorldToolReqState by host.pendingWorldToolNavigation.collectAsStateWithLifecycle()
    val pendingHud2dEditReqState by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(pendingHud2dEditReqState) {
        val reqId = pendingHud2dEditReqState ?: return@LaunchedEffect
        enterHud2dEditLayoutMode()
        host.consumeHud2dEditLayoutRequest(reqId)
    }
    val pendingBuildStudioEditState by host.pendingBuildStudioEdit.collectAsStateWithLifecycle()
    val pendingDesktopBuildCommandState by host.pendingDesktopBuildCommand.collectAsStateWithLifecycle()
    val connectionStateVal by host.session.state.collectAsStateWithLifecycle()
    val currentRegionVal by host.session.region.collectAsStateWithLifecycle()
    val recentTeleportsVal by host.recentTeleportLocations.collectAsStateWithLifecycle()
    val hudOverlayLayoutVal by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val hudVisibilityVal by host.hudClusterVisibility.collectAsStateWithLifecycle()
    val localHoverHeightVal by host.localHoverHeight.collectAsStateWithLifecycle()
    val movementControlStyleVal by host.movementControlStyle.collectAsStateWithLifecycle()
    val joystickHorizontalModeVal by host.joystickHorizontalMode.collectAsStateWithLifecycle()
    val thumbstickPlacementVal by host.thumbstickPlacement.collectAsStateWithLifecycle()
    val savedCameraBookmarksVal by host.cameraBookmarks.collectAsStateWithLifecycle()
    val doNotDisturbVal by host.session.doNotDisturb.collectAsStateWithLifecycle()
    val aoRuntimeVal by host.aoRuntime.collectAsStateWithLifecycle()
    val pendingOpenEepEditorVal by host.pendingOpenEepEditor.collectAsStateWithLifecycle()
    val windowHasFocusVal by host.worldInput.windowHasFocus.collectAsStateWithLifecycle()
    val pointerCapturedVal by host.worldInput.pointerCaptured.collectAsStateWithLifecycle()
    val textInputFocusedVal by host.worldInput.textInputFocusedState.collectAsStateWithLifecycle()
    val handheldGyroEnabledVal by host.handheldGyroEnabled.collectAsStateWithLifecycle()
    val layoutVal by host.activeLayoutPack.collectAsStateWithLifecycle()
    val layoutStateVal by host.layoutState.collectAsStateWithLifecycle()

    currentSplitCockpitDocked = currentSplitCockpitDockedState
    currentOnOpenDockedPane = currentOnOpenDockedPaneState
    currentAnyOverlayOpen = currentAnyOverlayOpenState
    latestIsActive = latestIsActiveState
    latestIsInPip = latestIsInPipState
    placesDrawerOpen = placesDrawerOpenState
    worldSubView = subViewSelections[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
    mcpWorldToolReq = mcpWorldToolReqState
    pendingBuildStudioEdit = pendingBuildStudioEditState
    pendingDesktopBuildCommand = pendingDesktopBuildCommandState
    connectionState = connectionStateVal
    currentRegion = currentRegionVal
    recentTeleports = recentTeleportsVal
    hudOverlayLayout = hudOverlayLayoutVal
    hudVisibility = hudVisibilityVal
    localHoverHeight = localHoverHeightVal
    movementControlStyle = movementControlStyleVal
    joystickHorizontalMode = joystickHorizontalModeVal
    thumbstickPlacement = thumbstickPlacementVal
    savedCameraBookmarks = savedCameraBookmarksVal
    doNotDisturb = doNotDisturbVal
    aoRuntime = aoRuntimeVal
    pendingOpenEepEditor = pendingOpenEepEditorVal
    windowHasFocus = windowHasFocusVal
    pointerCaptured = pointerCapturedVal
    textInputFocused = textInputFocusedVal
    handheldGyroEnabled = handheldGyroEnabledVal
    layout = layoutVal
    layoutState = layoutStateVal

    val syncWorldRenderState = remember(
        owner,
        isActive,
        renderer,
        keepWorldInBackground,
        batterySaver,
        arSpatialInspectorSubject,
    ) {
        { resumed: Boolean, started: Boolean, inPip: Boolean ->
            isLifecycleResumed = resumed
            val shouldRenderVisible = arSpatialInspectorSubject == null &&
                PictureInPicturePolicy.shouldRenderWorldViewport(
                    isActive = isActive,
                    isResumed = resumed,
                    isStarted = started,
                    isInPictureInPictureMode = inPip,
                )
            val canAcceptWorldInput = shouldRenderVisible && resumed && !inPip
            host.worldInput.worldActive = canAcceptWorldInput
            if (shouldRenderVisible) {
                if (canAcceptWorldInput) {
                    host.worldInput.viewportFocused = viewportHoldsFocus
                } else {
                    haltWorldInputs()
                    diagnosticPickMode = false
                    renderer.diagnosticPickMode = false
                }
                renderer.start()
            } else {
                haltWorldInputs()
                diagnosticPickMode = false
                renderer.diagnosticPickMode = false
                // Pause Choreographer immediately whenever the World viewport is not visible
                // while keeping the mounted WorldRenderEngine parked in memory if keepWorldReady.
                renderer.stop()
            }
        }
    }
    this.syncWorldRenderState = syncWorldRenderState
}

@Composable
internal fun WorldScreenState.SyncCameraRigRuntimeFlows() {
    val camModeState by renderer.cameraRig.modeFlow.collectAsStateWithLifecycle()
    val camFocusTargetState by renderer.cameraRig.focusTargetFlow.collectAsStateWithLifecycle()
    val sitCameraState by host.session.sitCamera.collectAsStateWithLifecycle()
    val followCamState by host.session.followCam.collectAsStateWithLifecycle()
    val cameraConstraintPlaneState by host.session.cameraConstraintPlane.collectAsStateWithLifecycle()
    val disableCameraConstraintsState by host.disableCameraConstraints.collectAsStateWithLifecycle()
    val studioLightThermalCapState by renderer.studioLightThermalCapActive.collectAsStateWithLifecycle()

    camMode = camModeState
    camFocusTarget = camFocusTargetState
    sitCamera = sitCameraState
    followCam = followCamState
    cameraConstraintPlane = cameraConstraintPlaneState
    disableCameraConstraints = disableCameraConstraintsState
    studioLightThermalCapActive = studioLightThermalCapState
}

@Composable
internal fun WorldScreenState.SyncMovementAndCameraButtonPressStates() {
    val fwdPressedVal by fwdInteraction.collectIsPressedAsState()
    val backPressedVal by backInteraction.collectIsPressedAsState()
    val leftPressedVal by leftInteraction.collectIsPressedAsState()
    val rightPressedVal by rightInteraction.collectIsPressedAsState()
    val upPressedVal by upInteraction.collectIsPressedAsState()
    val downPressedVal by downInteraction.collectIsPressedAsState()
    val zoomInPressedVal by zoomInInteraction.collectIsPressedAsState()
    val zoomOutPressedVal by zoomOutInteraction.collectIsPressedAsState()
    val pitchUpPressedVal by pitchUpInteraction.collectIsPressedAsState()
    val pitchDownPressedVal by pitchDownInteraction.collectIsPressedAsState()

    fwdPressed = fwdPressedVal
    backPressed = backPressedVal
    leftPressed = leftPressedVal
    rightPressed = rightPressedVal
    upPressed = upPressedVal
    downPressed = downPressedVal
    zoomInPressed = zoomInPressedVal
    zoomOutPressed = zoomOutPressedVal
    pitchUpPressed = pitchUpPressedVal
    pitchDownPressed = pitchDownPressedVal
}

@Composable
internal fun WorldScreenState.SyncGyroViewfinderState() {
    val gyroViewfinderStateVal by gyroViewfinder.state.collectAsStateWithLifecycle()
    gyroViewfinderState = gyroViewfinderStateVal
}

@Composable
internal fun WorldScreenState.SyncLiveFacePuppeteerBinding() {
    val (liveFaceStateVal, toggleLiveFace) = rememberWorldLiveFacePuppeteerBinding(
        host = host,
        renderer = renderer,
        freezeFrameEnabled = freezeFrameEnabled,
        isLifecycleResumed = isLifecycleResumed,
        connectionState = connectionState,
        snackbarHost = worldSnackbarHost,
    )
    this.liveFaceState = liveFaceStateVal
    this.onToggleLiveFace = toggleLiveFace
}

/**
 * Resolves `(hudBottomClearance, stackedHudBottomClearance)` for [WorldScreenState].
 * Side clusters may sit inline with the 360dp bottom chat bar on short landscape viewports when
 * horizontal gutters fit; centered bottom bands always use `stackedHudBottomClearance`.
 */
internal fun WorldScreenState.resolveWorldHudBottomClearances(
    maxWidth: Dp,
    maxHeight: Dp,
    isNarrowActionStack: Boolean,
    isTabletViewport: Boolean,
    joystickDiameter: Dp,
    bottomSlots: WorldHudBottomSlots,
    chatBarVisible: Boolean,
    chatBarMaxWidth: Dp,
    chatBarMinHeight: Dp,
    extraHudPadH: Dp,
    extraHudPadBottom: Dp,
    trailingDrawerClearance: Dp,
): Pair<Dp, Dp> {
    val effectiveLiveCaptionHeightPx = computeEffectiveLiveCaptionBottomClearancePx(
        captionHeightPx = liveCaptionHeightPxState.intValue,
        offsetYPx = liveCaptionOffsetPxState.intValue,
    )
    val chatInputBarHeightPx = chatInputBarHeightPxState.intValue
    val persistentBottomChromeVisible = effectiveLiveCaptionHeightPx > 0 || chatInputBarHeightPx > 0
    val measuredBottomHudHeight = computeMeasuredBottomHudHeight(
        liveCaptionHeightDp = with(density) { effectiveLiveCaptionHeightPx.toDp() },
        chatInputBarHeightDp = with(density) { chatInputBarHeightPx.toDp() },
        extraBottomPadding = extraHudPadBottom,
    )
    val stackedHudBottomClearance = computeHudBottomClearance(
        measuredBottomHudHeight = measuredBottomHudHeight,
        bottomColumnVisible = chatBarVisible || persistentBottomChromeVisible,
        extraBottomPadding = extraHudPadBottom,
        minBottomBarHeight = maxOf(HUD_MIN_BOTTOM_BAR_HEIGHT, chatBarMinHeight + 14.dp),
    )
    val (fallbackPadWidth, _) = computeMovementPadFallbackSizeDp(
        isNarrowToolbar = isNarrowActionStack,
        useDpad = movementControlStyle == MovementControlStyle.DPAD,
        autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
        movementPadRevealed = movementPadRevealed,
        joystickDiameterDp = joystickDiameter,
        isTabletViewport = isTabletViewport,
        movementPadScale = hudOverlayLayout.movementPadScale,
    )
    val fallbackActionWidth = computeActionClusterFallbackWidthDp(
        compactActionRows = isNarrowActionStack,
        isSeated = isSeated,
        isGroundSitting = isGroundSitting,
        isFlying = isFlying,
        hasWornHud = displayedHud != null && rlvaCanShowHud,
        hudAdjustActive = hudEditLayoutMode,
        actionClusterScale = hudOverlayLayout.actionClusterScale,
    )
    val effectivePadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else fallbackPadWidth
    val effectiveActionWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else fallbackActionWidth
    val inlineBottomRow = canPlaceBottomClustersInlineWithChatBar(
        viewportWidthDp = maxWidth,
        viewportHeightDp = maxHeight,
        chatBarVisible = chatBarVisible,
        chatBarWidthDp = chatBarMaxWidth,
        leftClusterWidthDp = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectivePadWidth else effectiveActionWidth,
        rightClusterWidthDp = if (bottomSlots.movementPadHorizontalAlignment == Alignment.Start) effectiveActionWidth else effectivePadWidth,
        startEdgePaddingDp = 12.dp + extraHudPadH,
        endEdgePaddingDp = maxOf(12.dp + extraHudPadH, trailingDrawerClearance),
    )
    val hudBottomClearance = if (inlineBottomRow) {
        HUD_HIDDEN_BOTTOM_CLEARANCE + extraHudPadBottom
    } else {
        stackedHudBottomClearance
    }
    return hudBottomClearance to stackedHudBottomClearance
}

internal fun WorldScreenState.solveActive2dClusterLayout(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    anyBottomSheetExpanded: Boolean,
    dockedTrailingDrawerActive: Boolean,
    chatBarVisible: Boolean,
    liveCaptionHeightPx: Int,
    protectedTopEndBounds: HudRect,
    trailingDrawerClearance: Dp,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    imeBottomInsetDp: Dp = 0.dp,
    activeTopBanner: TopCenterBannerKind? = null,
    topBannerLayout: TopBannerSlotLayout? = null,
    perfLagTopOffsetDp: Dp = 8.dp,
    perfLagEndPaddingDp: Dp = topStartEndPadding,
    minimapTopClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    hudBottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    extraHudPadH: Dp = 0.dp,
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    macroStripObstacleBounds: HudRect? = null,
    extraFixedObstacles: List<HudRect> = emptyList(),
    keypadActive: Boolean = false,
    desktopCameraHudActive: Boolean = false,
    macroStripActive: Boolean = false,
    voiceCaptionsActive: Boolean = liveCaptionHeightPx > 0,
    hopItineraryActive: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
): WorldHudSlotLayout.Hud2dActiveLayoutSolution {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
    )
    val activeClusterPositions = hudOverlayLayout.clusterPositionsFor(activeOrientation)
    if (zenMode || effectiveOneHandedMode.isActive || (!hud2dEditLayoutMode && activeClusterPositions.isEmpty())) {
        return WorldHudSlotLayout.Hud2dActiveLayoutSolution(
            placements = emptyMap(),
            previewContext = null,
        )
    }
    val hasRenderedTelemetry = hudVisibility.showPerformanceOverlays &&
        (perfMonitorEnabled || showRenderStats || showLagMeter)
    val activeSpecs = ArrayList<WorldHudSlotLayout.Hud2dClusterLayoutSpec>(Hud2dClusterId.entries.size)
    val fixedObstacles = ArrayList<HudRect>(Hud2dClusterId.entries.size + extraFixedObstacles.size + 2)
    fixedObstacles.addAll(extraFixedObstacles)
    if (!macroStripActive && macroStripObstacleBounds != null && macroStripObstacleBounds.width > 0f && macroStripObstacleBounds.height > 0f) {
        fixedObstacles.add(macroStripObstacleBounds)
    }
    WorldHudSlotLayout.resolveTopBannerFixedObstacle(
        activeTopBanner = activeTopBanner,
        isOneHandedActive = effectiveOneHandedMode.isActive,
        topBannerLayout = topBannerLayout,
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        hudTopClearanceDp = hudTopClearance.value,
        measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
    )?.let { fixedObstacles.add(it) }
    for (clusterId in Hud2dClusterId.entries) {
        val isClusterActive = when (clusterId) {
            Hud2dClusterId.TOP_ESSENTIALS -> hudVisibility.showTopEssentialsBar || hud2dEditLayoutMode

            Hud2dClusterId.PERF_LAG -> hasRenderedTelemetry || hud2dEditLayoutMode

            Hud2dClusterId.MINIMAP -> (miniMapState.visible && !anyBottomSheetExpanded && !dockedTrailingDrawerActive) || hud2dEditLayoutMode

            Hud2dClusterId.MOVEMENT_PAD -> !imeVisible && shouldReserveMovementPadCluster(
                showMovementPadSetting = hudVisibility.showMovementPad,
                keypadActive = keypadActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
            )

            Hud2dClusterId.ACTION_CLUSTER -> !imeVisible && (hudVisibility.showActionCluster || hud2dEditLayoutMode)

            Hud2dClusterId.CHAT_BAR -> (chatBarVisible && activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT && !camControlsExpanded) || hud2dEditLayoutMode

            Hud2dClusterId.DESKTOP_CAMERA_HUD -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = desktopCameraHudActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                desktopCameraHudEditEligible = desktopCameraHudEditEligible,
            )

            Hud2dClusterId.MACRO_STRIP -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = macroStripActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                imeVisible = imeVisible,
            )

            Hud2dClusterId.VOICE_CAPTIONS -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = voiceCaptionsActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
                camControlsExpanded = camControlsExpanded,
                voiceCaptionsSupported = voiceCaptionsSupported,
            )

            Hud2dClusterId.HOP_ITINERARY -> isSecondary2dClusterActiveForLayout(
                clusterId = clusterId,
                liveActive = hopItineraryActive,
                hud2dEditLayoutMode = hud2dEditLayoutMode,
                activeToolPresentationMode = activeTool.presentationMode,
            )
        }
        if (!isClusterActive) continue
        val measured = hud2dClusterSizesDp[clusterId]
        val usesGrid = hud2dEditLayoutMode || activeClusterPositions.containsKey(clusterId)
        if (usesGrid) {
            val widthDp = (measured?.first ?: 48f).coerceAtLeast(48f)
            val heightDp = (measured?.second ?: 48f).coerceAtLeast(48f)
            activeSpecs.add(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = clusterId,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    customPosition = activeClusterPositions[clusterId],
                ),
            )
        } else {
            if (clusterId == Hud2dClusterId.PERF_LAG && measured != null && (measured.first <= 0f || measured.second <= 0f)) {
                continue
            }
            val widthDp = measured?.first?.takeIf { it > 0f } ?: 48f
            val heightDp = measured?.second?.takeIf { it > 0f } ?: 48f
            fixedObstacles.add(
                WorldHudSlotLayout.computeDefaultClusterBounds(
                    clusterId = clusterId,
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusterWidthDp = widthDp,
                    clusterHeightDp = heightDp,
                    thumbstickPlacement = thumbstickPlacement,
                    topStartEndPaddingDp = topStartEndPadding.value,
                    perfLagTopOffsetDp = perfLagTopOffsetDp.value,
                    perfLagEndPaddingDp = perfLagEndPaddingDp.value,
                    minimapTopClearanceDp = minimapTopClearanceDp.value,
                    hudBottomClearanceDp = hudBottomClearanceDp.value,
                    extraHudPadHDp = extraHudPadH.value,
                    extraHudPadTopDp = extraHudPadTop.value,
                    extraHudPadBottomDp = extraHudPadBottom.value,
                    trailingDrawerClearanceDp = trailingDrawerClearance.value,
                    hudTopClearanceDp = hudTopClearance.value,
                    activeTopBanner = activeTopBanner != null && !effectiveOneHandedMode.isActive,
                    measuredBannerHeightDp = with(density) { topBannerHeightPx.toDp().value },
                    topBannerLayout = topBannerLayout,
                ),
            )
        }
    }
    val placements = WorldHudSlotLayout.solve2dClusterLayout(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        clusters = activeSpecs,
        layoutSettings = hudOverlayLayout,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
        fixedObstacles = fixedObstacles,
    )
    val safeArea = WorldHudSlotLayout.compute2dSafeArea(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        layoutSettings = hudOverlayLayout,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
    )
    val previewContext = WorldHudSlotLayout.Hud2dDragPreviewContext(
        viewportWidthDp = viewportWidthDp.value,
        viewportHeightDp = viewportHeightDp.value,
        safeArea = safeArea,
        clusters = activeSpecs,
        resolvedSiblingBounds = placements.mapValues { (_, placement) -> placement.bounds },
        layoutSettings = hudOverlayLayout,
        thumbstickPlacement = thumbstickPlacement,
        protectedTopEndBounds = protectedTopEndBounds,
        trailingDrawerClearanceDp = trailingDrawerClearance.value,
        imeBottomInsetDp = imeBottomInsetDp.value,
        fixedObstacles = fixedObstacles,
    )
    return WorldHudSlotLayout.Hud2dActiveLayoutSolution(
        placements = placements,
        previewContext = previewContext,
    )
}

internal fun isSecondary2dClusterActiveForLayout(
    clusterId: Hud2dClusterId,
    liveActive: Boolean,
    hud2dEditLayoutMode: Boolean,
    activeToolPresentationMode: WorldToolPresentationMode,
    imeVisible: Boolean = false,
    camControlsExpanded: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
): Boolean {
    val allowSecondaryEditPlaceholders = hud2dEditLayoutMode &&
        activeToolPresentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT
    return when (clusterId) {
        Hud2dClusterId.DESKTOP_CAMERA_HUD -> liveActive || (allowSecondaryEditPlaceholders && desktopCameraHudEditEligible)
        Hud2dClusterId.MACRO_STRIP -> liveActive || (allowSecondaryEditPlaceholders && !imeVisible)
        Hud2dClusterId.VOICE_CAPTIONS -> liveActive || (allowSecondaryEditPlaceholders && voiceCaptionsSupported && !camControlsExpanded)
        Hud2dClusterId.HOP_ITINERARY -> liveActive || allowSecondaryEditPlaceholders
        else -> liveActive
    }
}

internal fun WorldScreenState.solveActive2dClusterPlacements(
    viewportWidthDp: Dp,
    viewportHeightDp: Dp,
    anyBottomSheetExpanded: Boolean,
    dockedTrailingDrawerActive: Boolean,
    chatBarVisible: Boolean,
    liveCaptionHeightPx: Int,
    protectedTopEndBounds: HudRect,
    trailingDrawerClearance: Dp,
    effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
    imeBottomInsetDp: Dp = 0.dp,
    activeTopBanner: TopCenterBannerKind? = null,
    topBannerLayout: TopBannerSlotLayout? = null,
    perfLagTopOffsetDp: Dp = 8.dp,
    perfLagEndPaddingDp: Dp = topStartEndPadding,
    minimapTopClearanceDp: Dp = HUD_MIN_TOP_BAR_HEIGHT,
    hudBottomClearanceDp: Dp = HUD_MIN_BOTTOM_BAR_HEIGHT,
    extraHudPadH: Dp = 0.dp,
    extraHudPadTop: Dp = 0.dp,
    extraHudPadBottom: Dp = 0.dp,
    macroStripObstacleBounds: HudRect? = null,
    extraFixedObstacles: List<HudRect> = emptyList(),
    keypadActive: Boolean = false,
    desktopCameraHudActive: Boolean = false,
    macroStripActive: Boolean = false,
    voiceCaptionsActive: Boolean = liveCaptionHeightPx > 0,
    hopItineraryActive: Boolean = false,
    desktopCameraHudEditEligible: Boolean = false,
    voiceCaptionsSupported: Boolean = true,
): Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> = solveActive2dClusterLayout(
    viewportWidthDp = viewportWidthDp,
    viewportHeightDp = viewportHeightDp,
    anyBottomSheetExpanded = anyBottomSheetExpanded,
    dockedTrailingDrawerActive = dockedTrailingDrawerActive,
    chatBarVisible = chatBarVisible,
    liveCaptionHeightPx = liveCaptionHeightPx,
    protectedTopEndBounds = protectedTopEndBounds,
    trailingDrawerClearance = trailingDrawerClearance,
    effectiveOneHandedMode = effectiveOneHandedMode,
    imeBottomInsetDp = imeBottomInsetDp,
    activeTopBanner = activeTopBanner,
    topBannerLayout = topBannerLayout,
    perfLagTopOffsetDp = perfLagTopOffsetDp,
    perfLagEndPaddingDp = perfLagEndPaddingDp,
    minimapTopClearanceDp = minimapTopClearanceDp,
    hudBottomClearanceDp = hudBottomClearanceDp,
    extraHudPadH = extraHudPadH,
    extraHudPadTop = extraHudPadTop,
    extraHudPadBottom = extraHudPadBottom,
    macroStripObstacleBounds = macroStripObstacleBounds,
    extraFixedObstacles = extraFixedObstacles,
    keypadActive = keypadActive,
    desktopCameraHudActive = desktopCameraHudActive,
    macroStripActive = macroStripActive,
    voiceCaptionsActive = voiceCaptionsActive,
    hopItineraryActive = hopItineraryActive,
    desktopCameraHudEditEligible = desktopCameraHudEditEligible,
    voiceCaptionsSupported = voiceCaptionsSupported,
).placements

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor? = null,
    hingePaneTestTag: String? = null,
    content: @Composable () -> Unit,
) {
    WorldHud2dClusterSlot(
        boxScope = boxScope,
        metrics = metrics,
        clusterId = clusterId,
        defaultAlignment = defaultAlignment,
        hingeSafeVerticalAnchor = hingeSafeVerticalAnchor,
        hingePaneTestTag = hingePaneTestTag,
        modifierProvider = { modifier },
        defaultModeModifierProvider = { defaultModeModifier },
        content = { _ -> content() },
    )
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    hingeSafeVerticalAnchor: HingeSafeOverlayVerticalAnchor?,
    hingePaneTestTag: String? = null,
    modifierProvider: @Composable (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    defaultModeModifierProvider: @Composable (HingeSafeOverlayPaneMetrics?) -> Modifier = { Modifier },
    content: @Composable (HingeSafeOverlayPaneMetrics?) -> Unit,
) {
    val activeOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = metrics.maxWidth.value,
        viewportHeightDp = metrics.maxHeight.value,
    )
    val resolvedPlacement = metrics.resolved2dClusterPlacements[clusterId]

    @Composable
    fun BoxScope.RenderSlot(overlayMetrics: HingeSafeOverlayPaneMetrics?) {
        val isConstrained = overlayMetrics?.isConstrained == true
        val effectiveViewportWidthDp = if (isConstrained) {
            overlayMetrics.paneWidthDp
        } else {
            metrics.maxWidth
        }
        val effectiveViewportHeightDp = if (isConstrained) {
            overlayMetrics.paneHeightDp
        } else {
            metrics.maxHeight
        }
        val effectiveTrailingClearance = if (
            isConstrained &&
            overlayMetrics.postureKind == DevicePostureKind.BOOK
        ) {
            0.dp
        } else {
            metrics.trailingDrawerClearance
        }
        Hud2dClusterSlotBox(
            clusterId = clusterId,
            editMode = hud2dEditLayoutMode && !isConstrained,
            viewportWidthDp = effectiveViewportWidthDp,
            viewportHeightDp = effectiveViewportHeightDp,
            layoutSettings = hudOverlayLayout,
            thumbstickPlacement = thumbstickPlacement,
            protectedTopEndBounds = metrics.protectedTopEndBounds,
            defaultAlignment = defaultAlignment,
            modifier = modifierProvider(overlayMetrics),
            defaultModeModifier = defaultModeModifierProvider(overlayMetrics),
            trailingDrawerClearanceDp = effectiveTrailingClearance,
            imeBottomInsetDp = metrics.imeBottomInsetDp,
            resolvedBoundsOverride = if (isConstrained) null else resolvedPlacement?.bounds,
            resolvedSnappedPositionOverride = if (isConstrained) null else resolvedPlacement?.snappedPosition,
            dragPreviewContext = if (isConstrained) null else metrics.hud2dDragPreviewContext,
            suspendCustomPositions = metrics.isOneHandedActive || isConstrained,
            layoutOrientation = activeOrientation,
            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(clusterId, wDp, hDp) },
            onCommitPosition = { id, pos -> host.setHud2dClusterPosition(id, pos, activeOrientation) },
            onResetClusterPosition = { id -> host.clearHud2dClusterPosition(id, activeOrientation) },
            onDragGuideChange = { active2dDragGuide = it },
            content = { content(overlayMetrics) },
        )
    }

    if (hingeSafeVerticalAnchor != null) {
        with(boxScope) {
            HingeSafeOverlayFrame(
                verticalAnchor = hingeSafeVerticalAnchor,
                paneContentAlignment = defaultAlignment,
                paneTestTag = hingePaneTestTag,
                modifier = Modifier.fillMaxSize(),
            ) { overlayMetrics ->
                RenderSlot(overlayMetrics)
            }
        }
    } else {
        with(boxScope) {
            RenderSlot(overlayMetrics = null)
        }
    }
}

internal const val HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX = 640
internal const val HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX = 1080
internal const val PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_CONSTRAINED_PX = 1280
internal const val PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_STANDARD_PX = 1920

internal fun resolveHudLoupeMaxLongEdgePx(
    deviceTier: DeviceTier,
    batterySaver: Boolean,
): Int = if (deviceTier == DeviceTier.CONSTRAINED || batterySaver) {
    HUD_LOUPE_MAX_LONG_EDGE_CONSTRAINED_PX
} else {
    HUD_LOUPE_MAX_LONG_EDGE_STANDARD_PX
}

internal fun resolvePassthroughSnapshotMaxLongEdgePx(
    deviceTier: DeviceTier,
): Int = when (deviceTier) {
    DeviceTier.CONSTRAINED -> PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_CONSTRAINED_PX
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> PASSTHROUGH_SNAPSHOT_MAX_LONG_EDGE_STANDARD_PX
}

internal fun resolveSnapshotCaptureMaxLongEdgePx(
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    thermalProtectionActive: Boolean,
): Int = if (deviceTier == DeviceTier.CONSTRAINED || batterySaver || thermalProtectionActive) {
    SnapshotCapture.MAX_CUSTOM_DIMENSION_CONSTRAINED_PX
} else {
    0
}

internal fun shouldCaptureSnapshotBeforeFrame(
    colorGradingActive: Boolean,
    hasReferenceLook: Boolean,
    activeBackend: RenderEngineBackend,
    deviceTier: DeviceTier,
    batterySaver: Boolean,
    thermalProtectionActive: Boolean,
): Boolean = (colorGradingActive || hasReferenceLook) &&
    activeBackend == RenderEngineBackend.FILAMENT &&
    deviceTier != DeviceTier.CONSTRAINED &&
    !batterySaver &&
    !thermalProtectionActive

internal fun applySnapshotPreviewMemoryTrim(
    tier: MemoryTrimTier,
    canDismiss: Boolean,
    dropBeforeBitmap: () -> Unit,
    clearPreview: () -> Unit,
) {
    when (tier) {
        MemoryTrimTier.MODERATE,
        MemoryTrimTier.NORMAL,
        -> dropBeforeBitmap()

        MemoryTrimTier.AGGRESSIVE -> {
            if (canDismiss) {
                clearPreview()
            } else {
                dropBeforeBitmap()
            }
        }
    }
}

internal fun isSevereAdaptiveFrameBudget(stats: WorldStats): Boolean {
    val effectiveBudgetTier = stats.thermalGovernor?.budgetTier ?: stats.budgetTier
    return effectiveBudgetTier.equals(AdaptiveFrameGovernor.BudgetTier.CONSERVE.name, ignoreCase = true)
}

internal fun resolveCameraPassthroughNoticeRes(
    unavailableReason: CameraPassthroughUnavailableReason,
    arCoreFallbackReason: ArCoreFallbackReason,
): Int? = when (unavailableReason) {
    CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND ->
        R.string.world_phototools_passthrough_unavailable_backend

    CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE ->
        R.string.world_phototools_passthrough_unavailable_no_camera

    CameraPassthroughUnavailableReason.PERMISSION_DENIED ->
        R.string.world_phototools_passthrough_unavailable_permission

    CameraPassthroughUnavailableReason.THERMAL_THROTTLED ->
        R.string.world_phototools_passthrough_paused_thermal

    CameraPassthroughUnavailableReason.BATTERY_SAVER ->
        R.string.world_phototools_passthrough_paused_battery_saver

    CameraPassthroughUnavailableReason.MEMORY_TRIMMED ->
        R.string.world_phototools_passthrough_paused_memory

    CameraPassthroughUnavailableReason.NONE -> when (arCoreFallbackReason) {
        ArCoreFallbackReason.FRONT_CAMERA ->
            R.string.world_phototools_arcore_fallback_front_camera

        ArCoreFallbackReason.CONSTRAINED_DEVICE_TIER ->
            R.string.world_phototools_arcore_fallback_constrained_tier

        ArCoreFallbackReason.ADAPTIVE_BUDGET_CONSERVE ->
            R.string.world_phototools_arcore_fallback_performance_budget

        ArCoreFallbackReason.ARCORE_UNSUPPORTED ->
            R.string.world_phototools_arcore_fallback_unsupported

        ArCoreFallbackReason.ARCORE_INSTALL_REQUIRED ->
            R.string.world_phototools_arcore_fallback_install_required

        ArCoreFallbackReason.ARCORE_SESSION_FAILED ->
            R.string.world_phototools_arcore_fallback_session_failed

        ArCoreFallbackReason.NONE -> null
    }
}
