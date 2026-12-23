package app.linkpoint.viewer.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.PixelFormat
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import androidx.activity.compose.PredictiveBackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ControlCamera
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyOff
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardDoubleArrowLeft
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.PanoramaPhotosphere
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.AssetPipelineTelemetry
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.TextureStreamerTelemetry
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.CameraLookPreferences
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GriefGuardState
import app.linkpoint.core.scene.MiniMapNavigation
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoPolicyBlockReason
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.GriefPanicShieldState
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.PictureInPicturePolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.DoubleTapLandAction
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.MovementControlStyle
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.media.HudSharedMediaWebViewProducer
import app.linkpoint.viewer.resolveActiveDisplayRotation
import app.linkpoint.viewer.setCinematicLookSplitWipeEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AudioMuteHudChip
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MasterAudioMuteButton
import app.linkpoint.viewer.ui.components.PredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSheetDragHandle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHudFloatingButtonBorderColor
import app.linkpoint.viewer.ui.lens.VisualLensHost
import app.linkpoint.viewer.ui.poser.LiveFaceHudChip
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.ui.poser.rememberWorldLiveFacePuppeteerBinding
import app.linkpoint.viewer.world.ArCoreAvailabilityProber
import app.linkpoint.viewer.world.ArCoreAvailabilityStatus
import app.linkpoint.viewer.world.ArCoreFallbackReason
import app.linkpoint.viewer.world.ArCoreTrackingStatus
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.CameraPassthroughPolicy
import app.linkpoint.viewer.world.CameraPassthroughState
import app.linkpoint.viewer.world.CameraPassthroughUnavailableReason
import app.linkpoint.viewer.world.CapturedSnapshot
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolver
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.PointerCaptureLossAction
import app.linkpoint.viewer.world.PointerCapturePolicy
import app.linkpoint.viewer.world.PointerCaptureStateTracker
import app.linkpoint.viewer.world.PreparedMaterialPayload
import app.linkpoint.viewer.world.RenderBackendProbe
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.RenderFallbackReason
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.StagedMaterialPreloader
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoRecordingSnapshot
import app.linkpoint.viewer.world.VideoRecordingState
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.VideoStopReason
import app.linkpoint.viewer.world.ViewportVideoMediaStore
import app.linkpoint.viewer.world.VulkanAutoSelectionReason
import app.linkpoint.viewer.world.VulkanCapabilityInfo
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.WorldRenderer
import app.linkpoint.viewer.world.WorldStats
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoHandleId
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import app.linkpoint.viewer.world.shared.captureCubemapFaces
import app.linkpoint.viewer.xr.GyroViewfinderState
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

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
    val resolved2dClusterPlacements: Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement>,
    val effectiveOneHandedMode: OneHandedHudMode = OneHandedHudMode.OFF,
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
    var onOpenDockedPane: ((SplitCockpitPane) -> Unit)? = null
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
    val mcpKillChipFocusRequester = FocusRequester()
    val liveCaptionHeightPxState = mutableIntStateOf(0)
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
    var quickBuyTarget by mutableStateOf<PickHit?>(null)
    var buildStudioTarget by mutableStateOf<Pair<PickHit?, BuildStudioTab>?>(null)
    var selectedScriptDebugObjectId by mutableStateOf<UUID?>(null)
    var buildMultiSelectMode by mutableStateOf(false)
    var buildMultiSelectedIds by mutableStateOf<List<Long>>(emptyList())
    var buildEditLinkedMode by mutableStateOf(false)
    var gizmoMode by mutableStateOf(GizmoMode.TRANSLATE)
    var gizmoCoordFrame by mutableStateOf(GizmoCoordFrame.WORLD)
    var gizmoSnapEnabled by mutableStateOf(false)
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

    fun clearSnapshotPreview() {
        showSnapshotPreview = false
        snapshotPreviewBitmap = null
        snapshotPreviewBeforeBitmap = null
        snapshotPreviewBeforeLabel = null
        snapshotPreviewMotionClip = null
        snapshotPreviewIs360 = false
        snapshotPreviewStudioBackdrop = StudioBackdropMode.WORLD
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

    fun clearHudLoupeSession() {
        hudLoupeActive = false
        hudLoupeSnapshotJob?.cancel()
        hudLoupeSnapshotJob = null
        val oldBitmap = hudLoupeSnapshotBitmap
        hudLoupeSnapshotBitmap = null
        if (oldBitmap != null && !oldBitmap.isRecycled) {
            oldBitmap.recycle()
        }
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
        val clampedW = widthDp.coerceAtLeast(48f)
        val clampedH = heightDp.coerceAtLeast(48f)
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
    var hudScalePercent by mutableIntStateOf((renderer.hudScaleFactor * 100f).roundToInt())
    var detachedSessionHuds by mutableStateOf<List<HudOption>>(emptyList())
    var touchJoystickState by mutableStateOf(TouchJoystickState.NEUTRAL)
    var lastToolTriggerFocus by mutableStateOf<FocusRequester?>(null)
    var prevActiveTool by mutableStateOf(ActiveWorldTool.NONE)
    var camControlsExpanded by mutableStateOf(false)
    var prevCamControlsExpanded by mutableStateOf(false)
    var desktopCameraHudVisible by mutableStateOf(host.desktopCameraHudVisible.value)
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
    var griefGuardState by mutableStateOf(host.griefGuardState.value)
    var effectiveShowHoverText by mutableStateOf(true)
    var avatarPoseState by mutableStateOf(host.avatarPoseState.value)
    var cinematicLook by mutableStateOf(host.cinematicLook.value)
    var severeThermalActive by mutableStateOf(host.displayPowerMonitor.telemetry.value.powerState.isSevereThermal)
    var thermalProtectionActive by mutableStateOf(host.displayPowerMonitor.telemetry.value.powerState.isThermalProtectionActive)
    var passthroughLens by mutableStateOf(CameraPassthroughLens.REAR)
    var passthroughPermissionGranted by mutableStateOf(
        ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
    )
    var passthroughPermissionDenied by mutableStateOf(false)
    var passthroughCameraError by mutableStateOf<String?>(null)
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
    var nearbyAvatarComplexity by mutableStateOf(host.nearbyAvatarComplexity.value)
    var showLookAtCrosshairs by mutableStateOf(false)
    var showLookAtLines by mutableStateOf(false)
    var effectiveShowChatBubbles by mutableStateOf(true)
    var chatBubbleOpacity by mutableStateOf(Prefs.DEFAULT_CHAT_BUBBLE_OPACITY)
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
    var mcpWorldToolReq by mutableStateOf(host.pendingWorldToolNavigation.value)
    var pendingBuildStudioEdit by mutableStateOf(host.pendingBuildStudioEdit.value)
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
    var lastDispatchedAvatarYaw: Float = host.session.bodyYawRadians
    var cameraTurnPulseActive: Boolean = false

    fun evaluatePointerCapturePolicy(): Boolean = PointerCapturePolicy.shouldCapture(
        isMouselook = renderer.cameraRig.mode == CameraMode.MOUSELOOK,
        worldActive = isActive,
        windowHasFocus = host.worldInput.windowHasFocus.value && (surfaceViewRef?.hasWindowFocus() != false),
        overlayOpen = anyOverlayOpen,
        textInputFocused = textInputFocused || imeVisible || host.worldInput.textInputFocused,
        isInPip = isInPip,
        dockedPanelOpen = dockedPanelOpen,
        theaterCockpitActive = theaterCockpitActive,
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
        quickBuyTarget != null ||
        activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET ||
        hudMenuOpen ||
        hudEditLayoutMode ||
        hud2dEditLayoutMode ||
        chatMiniFeedExpanded ||
        showSnapshotPreview ||
        capturing360 ||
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
        activeError != null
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
    )
    val dockedPanelOpen: Boolean get() = isDockedViewportPanelOpen(activeTool, camControlsExpanded)
    val isWorldResumed: Boolean get() = isActive && isLifecycleResumed
    val isWorldInputActive: Boolean get() = shouldDispatchWorldInput(
        isWorldResumed = isWorldResumed,
        isWindowFocused = windowInfo.isWindowFocused,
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
        )
    val cameraPassthroughNotice: String?
        get() = passthroughCameraError
            ?: passthroughNoticeOverride
            ?: when (cameraPassthroughState.unavailableReason) {
                CameraPassthroughUnavailableReason.UNSUPPORTED_BACKEND ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_backend)

                CameraPassthroughUnavailableReason.NO_CAMERA_HARDWARE ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_no_camera)

                CameraPassthroughUnavailableReason.PERMISSION_DENIED ->
                    ctx.getString(R.string.world_phototools_passthrough_unavailable_permission)

                CameraPassthroughUnavailableReason.THERMAL_THROTTLED ->
                    ctx.getString(R.string.world_phototools_passthrough_paused_thermal)

                CameraPassthroughUnavailableReason.NONE -> when (cameraPassthroughState.arCoreFallbackReason) {
                    ArCoreFallbackReason.FRONT_CAMERA ->
                        ctx.getString(R.string.world_phototools_arcore_fallback_front_camera)

                    ArCoreFallbackReason.ARCORE_UNSUPPORTED ->
                        ctx.getString(R.string.world_phototools_arcore_fallback_unsupported)

                    ArCoreFallbackReason.ARCORE_INSTALL_REQUIRED ->
                        ctx.getString(R.string.world_phototools_arcore_fallback_install_required)

                    ArCoreFallbackReason.ARCORE_SESSION_FAILED ->
                        ctx.getString(R.string.world_phototools_arcore_fallback_session_failed)

                    ArCoreFallbackReason.NONE -> null
                }
            }

    fun selectStudioBackdrop(backdrop: StudioBackdropMode) {
        passthroughCameraError = null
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
        arCoreSessionFailed = false
        arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
        selectStudioBackdrop(StudioBackdropMode.WORLD)
    }

    fun triggerArPassthroughShutter() {
        val useVideo = renderer.supportsViewportVideoRecording &&
            phototoolsCaptureMode == PhototoolsCaptureMode.VIDEO
        if (!useVideo) {
            trigger2dSnapshot()
            return
        }
        performHaptic(HapticEffect.CHIP_TAP)
        if (renderer.videoRecordingState.value.isRecording) {
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        } else {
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
            focusManager.clearFocus()
        }
        composeHudFocused = false
        surfaceHasViewFocus = true
        val sv = surfaceViewRef ?: return
        if (sv.isAttachedToWindow && sv.isVisible) {
            sv.requestFocus()
        }
        sv.post {
            if (sv.isAttachedToWindow && sv.isVisible && !composeHudFocused && !host.worldInput.textInputFocused) {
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

    fun haltWorldInputs() {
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
        val started = renderer.cameraRig.startCameraRail(rail = rail, recordingActive = false)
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
            val hudSnapshot = if (hideHudBeforeSnapshotCapture) {
                renderer.suppressAllHudsTemporarily().also {
                    displayedHud = null
                }
            } else {
                null
            }
            try {
                if (suppressSplitForCapture) {
                    renderer.cinematicLookComparison = savedComparison.copy(
                        splitWipeEnabled = false,
                        bypassActive = false,
                    )
                }
                if (hideHudBeforeSnapshotCapture || suppressSplitForCapture) {
                    delay(80)
                }
                val passthroughBgProvider: (() -> Bitmap?)? = if (cameraPassthroughState.isCameraXActive) {
                    { passthroughPreviewViewRef?.bitmap }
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
                )
                if (bmp != null) {
                    val activeGrade = app.linkpoint.core.scene.CinematicLook.resolve(host.cinematicLook.value)
                    val shouldCaptureBefore =
                        (activeGrade.colorGradingActive || savedComparison.referenceLook != null) &&
                            host.renderBackendStatus.value.activeBackend == RenderEngineBackend.FILAMENT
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
internal fun WorldScreenState.SyncRendererSettingsAndFlows() {
    // Synchronize graphics & power-user settings into the active WorldRenderEngine (including across swaps).
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, deviceTier) {
        renderer.updateDeviceTier(deviceTier)
        if (renderer is WorldRenderer) {
            val missing = renderer.missingMaterialsForTier(deviceTier)
            if (missing.isNotEmpty()) {
                val activeTargetApi = renderer.activeFilamentApi.toMaterialTargetApi()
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
    val showHoverText by host.showHoverText.collectAsStateWithLifecycle()
    val showAvatarNameplates by host.showAvatarNameplates.collectAsStateWithLifecycle()
    val complexityXRayEnabled by host.complexityXRayEnabled.collectAsStateWithLifecycle()
    val nearbyAvatarComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, complexityXRayEnabled) { renderer.showComplexityXRay = complexityXRayEnabled }
    val showLookAtCrosshairs by host.showLookAtCrosshairs.collectAsStateWithLifecycle()
    val showLookAtNames by host.showLookAtNames.collectAsStateWithLifecycle()
    val hideOwnLookAtCrosshair by host.hideOwnLookAtCrosshair.collectAsStateWithLifecycle()
    val showLookAtLines by host.showLookAtLines.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, showLookAtCrosshairs) { renderer.showLookAtCrosshairs = showLookAtCrosshairs }
    LaunchedEffect(renderer, showLookAtNames) { renderer.showLookAtNames = showLookAtNames }
    LaunchedEffect(renderer, hideOwnLookAtCrosshair) { renderer.hideOwnLookAtCrosshair = hideOwnLookAtCrosshair }
    LaunchedEffect(renderer, showLookAtLines) { renderer.showLookAtLines = showLookAtLines }
    val showChatBubbles by host.showChatBubbles.collectAsStateWithLifecycle()
    val chatBubbleOpacity by host.chatBubbleOpacity.collectAsStateWithLifecycle()
    val chatBubbleFadeSeconds by host.chatBubbleFadeSeconds.collectAsStateWithLifecycle()
    val showObjectChatBubbles by host.showObjectChatBubbles.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val effectiveShowHoverText = privacyShield.effectiveShowHoverText(showHoverText)
    LaunchedEffect(renderer, effectiveShowHoverText) { renderer.showHoverTextLabels = effectiveShowHoverText }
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
    val displayPowerTelemetry by host.displayPowerMonitor.telemetry.collectAsStateWithLifecycle()
    val cameraPassthroughPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.CAMERA_PASSTHROUGH,
    )
    requestCameraPassthroughPermission = {
        cameraPassthroughPermissionRequester.request(
            onGranted = {
                passthroughPermissionGranted = true
                passthroughPermissionDenied = false
                passthroughNoticeOverride = null
                passthroughCameraError = null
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
    val avatarPoseState by host.avatarPoseState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, avatarPoseState) { renderer.avatarPoseState = avatarPoseState }
    val miniMapState by host.miniMapState.collectAsStateWithLifecycle()
    val autoPilotState by host.session.autoPilot.collectAsStateWithLifecycle()
    val mcpStatus by host.mcpStatus.collectAsStateWithLifecycle()
    val mcpPendingApprovals by host.mcpPendingApprovals.collectAsStateWithLifecycle()
    val mcpKillSwitchEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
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
    val assetBlacklist by host.assetBlacklist.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, assetBlacklist) { renderer.setAssetBlacklist(assetBlacklist) }
    val griefPanicShield by host.griefPanicShieldState.collectAsStateWithLifecycle()
    val griefGuardState by host.griefGuardState.collectAsStateWithLifecycle()
    LaunchedEffect(renderer) { renderer.setGriefGuard(host.griefGuard) }
    LaunchedEffect(renderer, griefPanicShield.active) { renderer.setGriefPanicShieldActive(griefPanicShield.active) }
    val stereoEnabled by host.stereoPreviewEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, stereoEnabled) { renderer.stereoPreviewEnabled = stereoEnabled }
    val gpuSkinning by host.gpuSkinningEnabled.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, gpuSkinning) { renderer.gpuSkinningEnabled = gpuSkinning }
    val shadowScale by host.shadowResolutionScale.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, shadowScale) { renderer.shadowResolutionScale = shadowScale }
    val drawDistanceMeters by host.drawDistanceMeters.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, drawDistanceMeters) {
        renderer.drawDistanceMeters = drawDistanceMeters
        host.session.updateDrawDistance(drawDistanceMeters)
    }
    val maxDrawnObjects by host.maxDrawnObjects.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, maxDrawnObjects) { renderer.maxDrawnObjects = maxDrawnObjects }
    val lodFactor by host.lodFactor.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, lodFactor) { renderer.lodFactor = lodFactor }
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
    SyncEffectivePredictivePreloading(host = host, renderer = renderer)
    val keepWorldInBackground by host.keepWorldSceneInBackground.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, keepWorldInBackground) { renderer.backgroundWarmupEnabled = keepWorldInBackground }
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val perfMonitorEnabled by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val showRenderStats by host.showRenderStats.collectAsStateWithLifecycle()
    val showLagMeter by host.showLagMeter.collectAsStateWithLifecycle()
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

    val isSeated by host.session.isSeated.collectAsStateWithLifecycle()
    val isGroundSitting by host.session.isGroundSitting.collectAsStateWithLifecycle()
    val scriptControls by host.session.scriptControls.collectAsStateWithLifecycle()
    val isFlying by host.session.isFlying.collectAsStateWithLifecycle()
    val alwaysRun by host.session.alwaysRun.collectAsStateWithLifecycle()
    val parcelAllowsFly by host.session.parcelAllowsFly.collectAsStateWithLifecycle()
    val quickTouch by host.quickTouchEnabled.collectAsStateWithLifecycle()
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
    LaunchedEffect(renderer, effectiveShowAvatarNameplates) {
        renderer.showAvatarNameplateLabels = effectiveShowAvatarNameplates
    }
    LaunchedEffect(
        renderer,
        effectiveShowChatBubbles,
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
    val inputConfig by host.worldInput.config.collectAsStateWithLifecycle()
    LaunchedEffect(renderer, inputConfig.lookSensitivity, inputConfig.invertLookX, inputConfig.invertLookY) {
        renderer.cameraRig.lookPreferences = CameraLookPreferences(
            sensitivity = inputConfig.lookSensitivity,
            invertX = inputConfig.invertLookX,
            invertY = inputConfig.invertLookY,
        )
    }
    this.deviceTier = deviceTier
    this.privacyShield = privacyShield
    this.griefPanicShield = griefPanicShield
    this.griefGuardState = griefGuardState
    this.effectiveShowHoverText = effectiveShowHoverText
    this.avatarPoseState = avatarPoseState
    this.cinematicLook = cinematicLook
    this.severeThermalActive = displayPowerTelemetry.powerState.isSevereThermal
    this.thermalProtectionActive = displayPowerTelemetry.powerState.isThermalProtectionActive
    LaunchedEffect(isWorldResumed) {
        if (isWorldResumed) {
            passthroughPermissionGranted = ctx.checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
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
    LaunchedEffect(cinematicLook.studioBackdrop.isTransparentPassthrough, isWorldResumed) {
        if (cinematicLook.studioBackdrop.isTransparentPassthrough && isWorldResumed) {
            arCoreAvailability = ArCoreAvailabilityProber.probe(ctx)
        } else if (!cinematicLook.studioBackdrop.isTransparentPassthrough) {
            arCoreSessionFailed = false
            arCoreTrackingStatus = ArCoreTrackingStatus.INACTIVE
        }
    }
    LaunchedEffect(
        renderer,
        cameraPassthroughState.isArCoreActive,
        cameraPassthroughState.liveLightMatchEnabled,
    ) {
        renderer.setArCorePassthroughConfig(
            enabled = cameraPassthroughState.isArCoreActive,
            liveLightMatchEnabled = cameraPassthroughState.liveLightMatchEnabled,
        )
    }
    LaunchedEffect(renderer, hudLoupeModeEnabled, hudMacroRecordModeEnabled) {
        renderer.hudLoupeModeEnabled = hudLoupeModeEnabled || hudMacroRecordModeEnabled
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
                hudLoupeSnapshotJob = scope.launch {
                    val bmp = runCatching {
                        captureViewportSnapshotBitmap(
                            sv = sv,
                            renderer = renderer,
                            requestHdr = false,
                            batterySaver = batterySaver,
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
    this.miniMapState = miniMapState
    this.autoPilotState = autoPilotState
    this.mcpStatus = mcpStatus
    this.mcpPendingApprovals = mcpPendingApprovals
    this.mcpKillSwitchEngaged = mcpKillSwitchEngaged
    this.vramBudgetMb = vramBudgetMb
    this.stereoEnabled = stereoEnabled
    this.batterySaver = batterySaver
    this.effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
        batterySaverEnabled = batterySaver,
        telemetry = displayPowerTelemetry,
    )
    this.isInPip = isInPip
    this.externalPresentationState = externalPresentationState
    this.keepWorldInBackground = keepWorldInBackground
    this.developerMode = developerMode
    this.perfMonitorEnabled = perfMonitorEnabled
    this.showRenderStats = showRenderStats
    this.showLagMeter = showLagMeter
    this.mouselookSelfVisibility = mouselookSelfVisibility
    this.showHudsInMouselook = showHudsInMouselook
    this.hapticsEnabled = hapticsEnabled
    this.doubleTapLandAction = doubleTapLandAction
    this.activeBeacon = activeBeacon
    this.renderDebugFilter = renderDebugFilter
    this.isSeated = isSeated
    this.isGroundSitting = isGroundSitting
    this.scriptControls = scriptControls
    this.isFlying = isFlying
    this.alwaysRun = alwaysRun
    this.parcelAllowsFly = parcelAllowsFly
    this.quickTouch = quickTouch
    this.rlvaEnabled = rlvaEnabled
    this.rlvaRestrictions = rlvaRestrictions
    this.allowAvatarNames = allowAvatarNames
    this.effectiveShowAvatarNameplates = effectiveShowAvatarNameplates
    this.complexityXRayEnabled = complexityXRayEnabled
    this.nearbyAvatarComplexity = nearbyAvatarComplexity
    this.showLookAtCrosshairs = showLookAtCrosshairs
    this.showLookAtLines = showLookAtLines
    this.effectiveShowChatBubbles = effectiveShowChatBubbles
    this.chatBubbleOpacity = chatBubbleOpacity
    this.rlvaCanAlwaysRun = rlvaCanAlwaysRun
    this.rlvaCanFly = rlvaCanFly
    this.rlvaCanSitGround = rlvaCanSitGround
    this.rlvaCanUnsit = rlvaCanUnsit
    this.rlvaCanShowHud = rlvaCanShowHud
    this.rlvaMouselookForced = rlvaMouselookForced
    this.rlvaVisionSphere = rlvaVisionSphere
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
    this.inputConfig = inputConfig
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
internal fun WorldScreenState.SyncSessionAndControlFlows() {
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
    val camModeState by renderer.cameraRig.modeFlow.collectAsStateWithLifecycle()
    val camFocusTargetState by renderer.cameraRig.focusTargetFlow.collectAsStateWithLifecycle()
    val sitCameraState by host.session.sitCamera.collectAsStateWithLifecycle()
    val followCamState by host.session.followCam.collectAsStateWithLifecycle()
    val cameraConstraintPlaneState by host.session.cameraConstraintPlane.collectAsStateWithLifecycle()
    val disableCameraConstraintsState by host.disableCameraConstraints.collectAsStateWithLifecycle()
    val studioLightThermalCapState by renderer.studioLightThermalCapActive.collectAsStateWithLifecycle()
    val connectionStateVal by host.session.state.collectAsStateWithLifecycle()
    val (liveFaceStateVal, toggleLiveFace) = rememberWorldLiveFacePuppeteerBinding(
        host = host,
        renderer = renderer,
        freezeFrameEnabled = freezeFrameEnabled,
        isLifecycleResumed = isLifecycleResumed,
        connectionState = connectionStateVal,
        snackbarHost = worldSnackbarHost,
    )
    this.liveFaceState = liveFaceStateVal
    this.onToggleLiveFace = toggleLiveFace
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
    val gyroViewfinderStateVal by gyroViewfinder.state.collectAsStateWithLifecycle()
    val handheldGyroEnabledVal by host.handheldGyroEnabled.collectAsStateWithLifecycle()
    val layoutVal by host.activeLayoutPack.collectAsStateWithLifecycle()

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

    currentSplitCockpitDocked = currentSplitCockpitDockedState
    currentOnOpenDockedPane = currentOnOpenDockedPaneState
    currentAnyOverlayOpen = currentAnyOverlayOpenState
    latestIsActive = latestIsActiveState
    latestIsInPip = latestIsInPipState
    placesDrawerOpen = placesDrawerOpenState
    worldSubView = subViewSelections[app.linkpoint.viewer.ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
    mcpWorldToolReq = mcpWorldToolReqState
    pendingBuildStudioEdit = pendingBuildStudioEditState
    camMode = camModeState
    camFocusTarget = camFocusTargetState
    sitCamera = sitCameraState
    followCam = followCamState
    cameraConstraintPlane = cameraConstraintPlaneState
    disableCameraConstraints = disableCameraConstraintsState
    studioLightThermalCapActive = studioLightThermalCapState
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
    gyroViewfinderState = gyroViewfinderStateVal
    handheldGyroEnabled = handheldGyroEnabledVal
    layout = layoutVal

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

    val syncWorldRenderState = remember(owner, isActive, renderer, keepWorldInBackground, batterySaver) {
        { resumed: Boolean, started: Boolean, inPip: Boolean ->
            isLifecycleResumed = resumed
            val shouldRenderVisible = PictureInPicturePolicy.shouldRenderWorldViewport(
                isActive = isActive,
                isResumed = resumed,
                isStarted = started,
                isInPictureInPictureMode = inPip,
            )
            host.worldInput.worldActive = shouldRenderVisible && !inPip
            if (shouldRenderVisible) {
                if (inPip) {
                    host.worldInput.clearHeld()
                    host.session.haltMovement()
                } else {
                    host.worldInput.viewportFocused = viewportHoldsFocus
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
    val liveCaptionHeightPx = liveCaptionHeightPxState.intValue
    val chatInputBarHeightPx = chatInputBarHeightPxState.intValue
    val persistentBottomChromeVisible = liveCaptionHeightPx > 0 || chatInputBarHeightPx > 0
    val measuredBottomHudHeight = computeMeasuredBottomHudHeight(
        liveCaptionHeightDp = with(density) { liveCaptionHeightPx.toDp() },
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
    val fallbackActionWidth = (
        computeActionClusterFallbackWidthDp(
            compactActionRows = isNarrowActionStack,
            isSeated = isSeated,
            isGroundSitting = isGroundSitting,
            isFlying = isFlying,
            hasWornHud = displayedHud != null && rlvaCanShowHud,
            hudAdjustActive = hudEditLayoutMode,
        ).value * hudOverlayLayout.actionClusterScale
        ).dp.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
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
): Map<Hud2dClusterId, WorldHudSlotLayout.Hud2dResolvedClusterPlacement> {
    if (zenMode || effectiveOneHandedMode.isActive || (!hud2dEditLayoutMode && hudOverlayLayout.clusterPositions.isEmpty())) {
        return emptyMap()
    }
    val safeArea = if (!hud2dEditLayoutMode) {
        WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = hudOverlayLayout,
            trailingDrawerClearanceDp = trailingDrawerClearance.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
        )
    } else {
        null
    }
    val activeSpecs = ArrayList<WorldHudSlotLayout.Hud2dClusterLayoutSpec>(Hud2dClusterId.entries.size)
    val fixedObstacles = ArrayList<HudRect>(Hud2dClusterId.entries.size)
    for (clusterId in Hud2dClusterId.entries) {
        val isClusterActive = when (clusterId) {
            Hud2dClusterId.TOP_ESSENTIALS -> hudVisibility.showTopEssentialsBar || hud2dEditLayoutMode
            Hud2dClusterId.PERF_LAG -> hudVisibility.showPerformanceOverlays || hud2dEditLayoutMode
            Hud2dClusterId.MINIMAP -> (miniMapState.visible && !anyBottomSheetExpanded && !dockedTrailingDrawerActive) || hud2dEditLayoutMode
            Hud2dClusterId.MOVEMENT_PAD -> !imeVisible && (hudVisibility.showMovementPad || hud2dEditLayoutMode)
            Hud2dClusterId.ACTION_CLUSTER -> !imeVisible && (hudVisibility.showActionCluster || hud2dEditLayoutMode)
            Hud2dClusterId.CHAT_BAR -> (chatBarVisible && activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT && !camControlsExpanded) || liveCaptionHeightPx > 0 || hud2dEditLayoutMode
        }
        if (!isClusterActive) continue
        val measured = hud2dClusterSizesDp[clusterId]
        val widthDp = measured?.first ?: 48f
        val heightDp = measured?.second ?: 48f
        val usesGrid = hud2dEditLayoutMode || hudOverlayLayout.clusterPositions.containsKey(clusterId)
        if (usesGrid) {
            activeSpecs.add(
                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                    clusterId = clusterId,
                    widthDp = widthDp,
                    heightDp = heightDp,
                    customPosition = hudOverlayLayout.clusterPositions[clusterId],
                ),
            )
        } else if (safeArea != null) {
            fixedObstacles.add(
                WorldHudSlotLayout.resolveClusterBounds(
                    position = WorldHudSlotLayout.defaultClusterPosition(
                        clusterId = clusterId,
                        thumbstickPlacement = thumbstickPlacement,
                    ),
                    clusterWidthDp = widthDp,
                    clusterHeightDp = heightDp,
                    safeArea = safeArea,
                    protectedTopEndBounds = protectedTopEndBounds,
                ),
            )
        }
    }
    return WorldHudSlotLayout.solve2dClusterLayout(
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
}

@Composable
internal fun WorldScreenState.WorldHud2dClusterSlot(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
    clusterId: Hud2dClusterId,
    defaultAlignment: Alignment,
    modifier: Modifier = Modifier,
    defaultModeModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    with(boxScope) {
        Hud2dClusterSlotBox(
            clusterId = clusterId,
            editMode = hud2dEditLayoutMode,
            viewportWidthDp = metrics.maxWidth,
            viewportHeightDp = metrics.maxHeight,
            layoutSettings = hudOverlayLayout,
            thumbstickPlacement = thumbstickPlacement,
            protectedTopEndBounds = metrics.protectedTopEndBounds,
            defaultAlignment = defaultAlignment,
            modifier = modifier,
            defaultModeModifier = defaultModeModifier,
            trailingDrawerClearanceDp = metrics.trailingDrawerClearance,
            imeBottomInsetDp = metrics.imeBottomInsetDp,
            resolvedBoundsOverride = metrics.resolved2dClusterPlacements[clusterId]?.bounds,
            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(clusterId, wDp, hDp) },
            onCommitPosition = host::setHud2dClusterPosition,
            onResetClusterPosition = host::clearHud2dClusterPosition,
            onDragGuideChange = { active2dDragGuide = it },
            content = content,
        )
    }
}
