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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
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
import androidx.compose.ui.graphics.Shape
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.core.content.ContextCompat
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
import app.linkpoint.viewer.input.InputAxesState
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.media.HudSharedMediaWebViewProducer
import app.linkpoint.viewer.resolveActiveDisplayRotation
import app.linkpoint.viewer.theme.LayoutPack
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
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.lens.VisualLensHost
import app.linkpoint.viewer.ui.poser.LiveFaceHudChip
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.ui.poser.rememberWorldLiveFacePuppeteerBinding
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
import app.linkpoint.viewer.world.Materials
import app.linkpoint.viewer.world.MobileMaterialCompiler
import app.linkpoint.viewer.world.NativeGraphicsLoader
import app.linkpoint.viewer.world.PointerCapturePolicy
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

@Composable
internal fun WorldScreenState.WorldHudBottomControlsOverlay(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    with(boxScope) {
        with(metrics) {
            // Slot 4 (Bottom Thumb-Zone): Configurable Movement Pad + opposing compact Cam/Fly cluster
            val movementPadVisible = !zenMode && !imeVisible && hudVisibility.showMovementPad
            val actionClusterVisible = !zenMode && !imeVisible && hudVisibility.showActionCluster
            if (!movementPadVisible || !actionClusterVisible) {
                LaunchedEffect(movementPadVisible, actionClusterVisible) {
                    if (!movementPadVisible) {
                        movementPadWidthPx = 0
                        movementPadHeightPx = 0
                    }
                    if (!actionClusterVisible) {
                        actionClusterWidthPx = 0
                        actionClusterHeightPx = 0
                    }
                }
            }
            if (!zenMode && !imeVisible) {
                if (isOneHandedActive) {
                    val activeEdgeAlignment = bottomSlots.movementPadAlignment
                    val activeHorizontalAlignment = bottomSlots.movementPadHorizontalAlignment
                    Column(
                        modifier = Modifier
                            .align(activeEdgeAlignment)
                            .padding(
                                start = 12.dp + extraHudPadH,
                                end = if (activeHorizontalAlignment == Alignment.End) {
                                    maxOf(12.dp + extraHudPadH, trailingDrawerClearance)
                                } else {
                                    12.dp + extraHudPadH
                                },
                                top = 12.dp,
                                bottom = hudBottomClearance,
                            )
                            .testTag("world_one_handed_thumb_stack"),
                        horizontalAlignment = activeHorizontalAlignment,
                        verticalArrangement = Arrangement.spacedBy(HUD_SLOT_VERTICAL_GUTTER),
                    ) {
                        if (hudVisibility.showActionCluster) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    actionClusterWidthPx = 0
                                    actionClusterHeightPx = 0
                                }
                            }
                            Box {
                                WorldCamFlyActionCluster(
                                    host = host,
                                    renderer = renderer,
                                    bottomSlots = bottomSlots,
                                    extraHudPadH = extraHudPadH,
                                    trailingDrawerClearance = trailingDrawerClearance,
                                    hudBottomClearance = hudBottomClearance,
                                    useExternalPlacement = true,
                                    inputEnabled = !anyOverlayOpen,
                                    chatMiniFeedExpanded = chatMiniFeedExpanded,
                                    displayedHud = displayedHud,
                                    rlvaCanShowHud = rlvaCanShowHud,
                                    hudPanExpanded = hudPanExpanded,
                                    onHudPanExpandedChange = { hudPanExpanded = it },
                                    hudEditLayoutMode = hudEditLayoutMode,
                                    onHudEditLayoutModeChange = { next ->
                                        if (next) exitHud2dEditLayoutMode()
                                        hudEditLayoutMode = next
                                    },
                                    onHudScalePercentChange = { hudScalePercent = it },
                                    isNarrowActionStack = isNarrowActionStack,
                                    actionChipMinHeight = actionChipMinHeight,
                                    actionSpacing = actionSpacing,
                                    isSeated = isSeated,
                                    isFlying = isFlying,
                                    isConnected = isConnected,
                                    isGroundSitting = isGroundSitting,
                                    parcelAllowsFly = parcelAllowsFly,
                                    rlvaCanFly = rlvaCanFly,
                                    rlvaCanSitGround = rlvaCanSitGround,
                                    rlvaCanUnsit = rlvaCanUnsit,
                                    hapticsEnabled = hapticsEnabled,
                                    scriptControls = scriptControls,
                                    upInteraction = upInteraction,
                                    downInteraction = downInteraction,
                                    onPulseVerticalStep = ::pulseVerticalStep,
                                    onCancelVerticalStep = {
                                        upStepJob?.cancel()
                                        stepUp = 0
                                    },
                                    camMode = camMode,
                                    touchFirePressed = touchFirePressed,
                                    onTouchFirePressedChange = { touchFirePressed = it },
                                    camControlsExpanded = camControlsExpanded,
                                    onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
                                    isCameraDecoupled = isCameraDecoupled,
                                    localHoverHeight = localHoverHeight,
                                    visibleHudIds = visibleHudIds,
                                    wornHuds = wornHuds,
                                    detachedSessionHuds = detachedSessionHuds,
                                    onOpenHudMenu = { hudMenuOpen = true },
                                    onSizeChanged = { w, h ->
                                        actionClusterWidthPx = w
                                        actionClusterHeightPx = h
                                    },
                                    hudLowerOffsetActive = hudLowerOffsetActive,
                                    onToggleHudLowerOffset = { hudLowerOffsetActive = !hudLowerOffsetActive },
                                )
                            }
                        }
                        if (hudVisibility.showMovementPad) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    movementPadWidthPx = 0
                                    movementPadHeightPx = 0
                                }
                            }
                            Box {
                                WorldMovementPadOverlay(
                                    host = host,
                                    isConnected = isConnected,
                                    bottomSlots = bottomSlots,
                                    extraHudPadH = extraHudPadH,
                                    trailingDrawerClearance = trailingDrawerClearance,
                                    hudBottomClearance = hudBottomClearance,
                                    hudEditLayoutMode = hudEditLayoutMode,
                                    useExternalPlacement = true,
                                    inputEnabled = !anyOverlayOpen,
                                    hardwareInputEnabled = inputConfig.keyboardEnabled || inputConfig.gamepadEnabled,
                                    chatMiniFeedExpanded = chatMiniFeedExpanded,
                                    movementPadRevealed = movementPadRevealed,
                                    onMovementPadRevealedChange = { movementPadRevealed = it },
                                    movementControlStyle = movementControlStyle,
                                    camMode = camMode,
                                    alwaysRun = alwaysRun,
                                    rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                                    hapticsEnabled = hapticsEnabled,
                                    joystickHorizontalMode = joystickHorizontalMode,
                                    isNarrowActionStack = isNarrowActionStack,
                                    isTabletViewport = isTabletViewport,
                                    joystickDiameter = joystickDiameter,
                                    dpadButtonSize = dpadButtonSize,
                                    movementButtonSize = movementButtonSize,
                                    movementSpacing = movementSpacing,
                                    onTouchJoystickStateChange = { touchJoystickState = it },
                                    onPulseForwardStep = ::pulseForwardStep,
                                    onPulseTurnStep = ::pulseTurnStep,
                                    onPulseStrafeStep = ::pulseStrafeStep,
                                    fwdInteraction = fwdInteraction,
                                    leftInteraction = leftInteraction,
                                    rightInteraction = rightInteraction,
                                    backInteraction = backInteraction,
                                    onSizeChanged = { w, h ->
                                        movementPadWidthPx = w
                                        movementPadHeightPx = h
                                    },
                                )
                            }
                        }
                    }
                } else {
                    if (hudVisibility.showMovementPad || hud2dEditLayoutMode) {
                        DisposableEffect(Unit) {
                            onDispose {
                                movementPadWidthPx = 0
                                movementPadHeightPx = 0
                            }
                        }
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MOVEMENT_PAD,
                            editMode = hud2dEditLayoutMode,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = hudOverlayLayout,
                            thumbstickPlacement = thumbstickPlacement,
                            protectedTopEndBounds = protectedTopEndBounds,
                            defaultAlignment = bottomSlots.movementPadAlignment,
                            defaultModeModifier = Modifier.padding(
                                start = 12.dp + extraHudPadH,
                                end = if (bottomSlots.movementPadHorizontalAlignment == Alignment.End) {
                                    maxOf(12.dp + extraHudPadH, trailingDrawerClearance)
                                } else {
                                    12.dp + extraHudPadH
                                },
                                top = 12.dp,
                                bottom = hudBottomClearance,
                            ),
                            trailingDrawerClearanceDp = trailingDrawerClearance,
                            imeBottomInsetDp = metrics.imeBottomInsetDp,
                            resolvedBoundsOverride = resolved2dClusterPlacements[Hud2dClusterId.MOVEMENT_PAD]?.bounds,
                            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.MOVEMENT_PAD, wDp, hDp) },
                            onCommitPosition = host::setHud2dClusterPosition,
                            onResetClusterPosition = host::clearHud2dClusterPosition,
                            onDragGuideChange = { active2dDragGuide = it },
                        ) {
                            if (hudVisibility.showMovementPad) {
                                Box {
                                    WorldMovementPadOverlay(
                                        host = host,
                                        isConnected = isConnected,
                                        bottomSlots = bottomSlots,
                                        extraHudPadH = extraHudPadH,
                                        trailingDrawerClearance = trailingDrawerClearance,
                                        hudBottomClearance = hudBottomClearance,
                                        hudEditLayoutMode = hudEditLayoutMode,
                                        useExternalPlacement = true,
                                        inputEnabled = !anyOverlayOpen,
                                        hardwareInputEnabled = inputConfig.keyboardEnabled || inputConfig.gamepadEnabled,
                                        chatMiniFeedExpanded = chatMiniFeedExpanded,
                                        movementPadRevealed = movementPadRevealed,
                                        onMovementPadRevealedChange = { movementPadRevealed = it },
                                        movementControlStyle = movementControlStyle,
                                        camMode = camMode,
                                        alwaysRun = alwaysRun,
                                        rlvaCanAlwaysRun = rlvaCanAlwaysRun,
                                        hapticsEnabled = hapticsEnabled,
                                        joystickHorizontalMode = joystickHorizontalMode,
                                        isNarrowActionStack = isNarrowActionStack,
                                        isTabletViewport = isTabletViewport,
                                        joystickDiameter = joystickDiameter,
                                        dpadButtonSize = dpadButtonSize,
                                        movementButtonSize = movementButtonSize,
                                        movementSpacing = movementSpacing,
                                        onTouchJoystickStateChange = { touchJoystickState = it },
                                        onPulseForwardStep = ::pulseForwardStep,
                                        onPulseTurnStep = ::pulseTurnStep,
                                        onPulseStrafeStep = ::pulseStrafeStep,
                                        fwdInteraction = fwdInteraction,
                                        leftInteraction = leftInteraction,
                                        rightInteraction = rightInteraction,
                                        backInteraction = backInteraction,
                                        onSizeChanged = { w, h ->
                                            movementPadWidthPx = w
                                            movementPadHeightPx = h
                                        },
                                    )
                                }
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.MOVEMENT_PAD)
                            }
                        }
                    }

                    // Opposing bottom-corner clean cluster: Fly + Cam bottom-sheet trigger (+ Up/Down only while flying, HUD only when worn)
                    if (hudVisibility.showActionCluster || hud2dEditLayoutMode) {
                        DisposableEffect(Unit) {
                            onDispose {
                                actionClusterWidthPx = 0
                                actionClusterHeightPx = 0
                            }
                        }
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.ACTION_CLUSTER,
                            editMode = hud2dEditLayoutMode,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = hudOverlayLayout,
                            thumbstickPlacement = thumbstickPlacement,
                            protectedTopEndBounds = protectedTopEndBounds,
                            defaultAlignment = bottomSlots.camFlyAlignment,
                            defaultModeModifier = Modifier.padding(
                                start = 12.dp + extraHudPadH,
                                end = if (bottomSlots.camFlyHorizontalAlignment == Alignment.End) {
                                    maxOf(12.dp + extraHudPadH, trailingDrawerClearance)
                                } else {
                                    12.dp + extraHudPadH
                                },
                                top = 12.dp,
                                bottom = hudBottomClearance,
                            ),
                            trailingDrawerClearanceDp = trailingDrawerClearance,
                            imeBottomInsetDp = metrics.imeBottomInsetDp,
                            resolvedBoundsOverride = resolved2dClusterPlacements[Hud2dClusterId.ACTION_CLUSTER]?.bounds,
                            onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.ACTION_CLUSTER, wDp, hDp) },
                            onCommitPosition = host::setHud2dClusterPosition,
                            onResetClusterPosition = host::clearHud2dClusterPosition,
                            onDragGuideChange = { active2dDragGuide = it },
                        ) {
                            if (hudVisibility.showActionCluster) {
                                Box {
                                    WorldCamFlyActionCluster(
                                        host = host,
                                        renderer = renderer,
                                        bottomSlots = bottomSlots,
                                        extraHudPadH = extraHudPadH,
                                        trailingDrawerClearance = trailingDrawerClearance,
                                        hudBottomClearance = hudBottomClearance,
                                        useExternalPlacement = true,
                                        inputEnabled = !anyOverlayOpen,
                                        chatMiniFeedExpanded = chatMiniFeedExpanded,
                                        displayedHud = displayedHud,
                                        rlvaCanShowHud = rlvaCanShowHud,
                                        hudPanExpanded = hudPanExpanded,
                                        onHudPanExpandedChange = { hudPanExpanded = it },
                                        hudEditLayoutMode = hudEditLayoutMode,
                                        onHudEditLayoutModeChange = { next ->
                                            if (next) exitHud2dEditLayoutMode()
                                            hudEditLayoutMode = next
                                        },
                                        onHudScalePercentChange = { hudScalePercent = it },
                                        isNarrowActionStack = isNarrowActionStack,
                                        actionChipMinHeight = actionChipMinHeight,
                                        actionSpacing = actionSpacing,
                                        isSeated = isSeated,
                                        isFlying = isFlying,
                                        isConnected = isConnected,
                                        isGroundSitting = isGroundSitting,
                                        parcelAllowsFly = parcelAllowsFly,
                                        rlvaCanFly = rlvaCanFly,
                                        rlvaCanSitGround = rlvaCanSitGround,
                                        rlvaCanUnsit = rlvaCanUnsit,
                                        hapticsEnabled = hapticsEnabled,
                                        scriptControls = scriptControls,
                                        upInteraction = upInteraction,
                                        downInteraction = downInteraction,
                                        onPulseVerticalStep = ::pulseVerticalStep,
                                        onCancelVerticalStep = {
                                            upStepJob?.cancel()
                                            stepUp = 0
                                        },
                                        camMode = camMode,
                                        touchFirePressed = touchFirePressed,
                                        onTouchFirePressedChange = { touchFirePressed = it },
                                        camControlsExpanded = camControlsExpanded,
                                        onToggleCameraControls = { setCameraControlsExpanded(!camControlsExpanded) },
                                        isCameraDecoupled = isCameraDecoupled,
                                        localHoverHeight = localHoverHeight,
                                        visibleHudIds = visibleHudIds,
                                        wornHuds = wornHuds,
                                        detachedSessionHuds = detachedSessionHuds,
                                        onOpenHudMenu = { hudMenuOpen = true },
                                        onSizeChanged = { w, h ->
                                            actionClusterWidthPx = w
                                            actionClusterHeightPx = h
                                        },
                                        hudLowerOffsetActive = hudLowerOffsetActive,
                                        onToggleHudLowerOffset = { hudLowerOffsetActive = !hudLowerOffsetActive },
                                    )
                                }
                            } else {
                                Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.ACTION_CLUSTER)
                            }
                        }
                    }
                }
            }

            if (shouldShowWorldInlineSubViewOverlay(
                    zenMode = zenMode,
                    isInPip = isInPip,
                    imeVisible = imeVisible,
                    anyOverlayOpen = anyOverlayOpen,
                    dockedViewportHostActive = dockedViewportHostActive,
                    hasSelectedPick = pick != null,
                    hasQuickTouchBanner = banner != null,
                    hud2dEditLayoutMode = hud2dEditLayoutMode,
                )
            ) {
                val baseInlineBottomPadding = resolveDockedBottomCenterBandBottomPadding(
                    showMovementPad = hudVisibility.showMovementPad,
                    showActionCluster = hudVisibility.showActionCluster,
                    hudOverlayLayout = hudOverlayLayout,
                    isNarrowActionStack = isNarrowActionStack,
                    useDpad = movementControlStyle == MovementControlStyle.DPAD,
                    autoHideWhenIdle = bottomSlots.autoHideWhenIdle,
                    movementPadRevealed = movementPadRevealed,
                    joystickDiameter = joystickDiameter,
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    isCompactPhone = isCompactPhone,
                    imeVisible = imeVisible,
                    isSeated = isSeated,
                    isGroundSitting = isGroundSitting,
                    isFlying = isFlying,
                    hasWornHud = displayedHud != null && rlvaCanShowHud,
                    hudAdjustActive = hudEditLayoutMode,
                    actionChipMinHeight = actionChipMinHeight,
                    hudBottomClearance = bottomCenterClearance,
                    measuredMovementPadWidth = if (movementPadWidthPx > 0) with(density) { movementPadWidthPx.toDp() } else Dp.Unspecified,
                    measuredMovementPadHeight = with(density) { movementPadHeightPx.toDp() },
                    measuredActionClusterWidth = if (actionClusterWidthPx > 0) with(density) { actionClusterWidthPx.toDp() } else Dp.Unspecified,
                    measuredActionClusterHeight = with(density) { actionClusterHeightPx.toDp() },
                    extraHudPadH = extraHudPadH,
                    trailingDrawerClearance = trailingDrawerClearance,
                )
                val inlineBottomPadding = resolveWorldInlineSubViewBottomPadding(
                    baseBottomCenterPadding = baseInlineBottomPadding,
                    isSeated = isSeated,
                )
                WorldInlineSubViewOverlayHost(
                    host = host,
                    worldSubView = worldSubView,
                    camMode = camMode,
                    onSnapFront = {
                        renderer.cameraRig.snapToPreset(
                            app.linkpoint.core.scene.CameraSnapPreset.FRONT,
                            host.session.bodyYawRadians,
                        )
                    },
                    onSelectOrbit = {
                        renderer.cameraRig.selectMode(
                            app.linkpoint.core.scene.CameraMode.ORBIT,
                            host.session.bodyYawRadians,
                        )
                    },
                    onSelectMouselook = {
                        renderer.cameraRig.selectMode(
                            app.linkpoint.core.scene.CameraMode.MOUSELOOK,
                            host.session.bodyYawRadians,
                        )
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(
                            start = 12.dp + extraHudPadH,
                            end = maxOf(12.dp + extraHudPadH, trailingDrawerClearance),
                            bottom = inlineBottomPadding,
                        ),
                )
            }

            if (!zenMode) {
                sharedMediaTarget?.let { target ->
                    SharedMediaSheet(
                        host = host,
                        hit = target.hit,
                        initialFaceIndex = target.faceIndex,
                        onFocusCamera = { pos ->
                            renderer.cameraRig.focusOn(pos)
                        },
                        onDismiss = {
                            sharedMediaTarget = null
                            host.session.clearObjectMediaFocus()
                        },
                        isHud = target.isHud,
                    )
                }
                visualLensTarget?.let { lensTarget ->
                    VisualLensHost(
                        host = host,
                        target = lensTarget,
                        surfaceViewProvider = { surfaceViewRef },
                        onDismiss = { visualLensTarget = null },
                    )
                }
                quickBuyTarget?.let { rawBuyHit ->
                    val objectProperties by host.session.objectProperties.collectAsStateWithLifecycle()
                    val rawBuyTargetId = rawBuyHit.fullId ?: rawBuyHit.obj.fullId
                    val liveBuyObj = if (!rawBuyHit.isAvatar && rawBuyTargetId != null) {
                        host.session.scene.findByFullId(rawBuyTargetId) ?: rawBuyHit.obj
                    } else {
                        rawBuyHit.obj
                    }
                    val buyHit = resolveLinksetRootHit(host.session.scene, rawBuyHit, liveBuyObj)
                    val buyTargetId = buyHit.fullId ?: buyHit.obj.fullId
                    val buyProps = buyTargetId?.let { objectProperties[it] }
                        ?: host.session.objectPropertiesFor(buyHit.obj.localId, buyTargetId)
                    val buyDisplayName = buyProps?.name?.takeIf { it.isNotBlank() }
                        ?: buyTargetId?.let { host.session.knownName(it) }?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.world_unnamed_object)
                    val saleDetailsFailedBanner = stringResource(
                        R.string.world_quick_buy_sale_details_failed,
                        buyDisplayName,
                    )
                    val notForSaleBanner = stringResource(
                        R.string.world_quick_buy_not_for_sale,
                        buyDisplayName,
                    )
                    LaunchedEffect(buyHit, buyProps) {
                        if (buyProps == null) {
                            delay(5_000L)
                            quickBuyTarget = null
                            quickTouchBanner = buyHit to saleDetailsFailedBanner
                        } else if (!buyProps.isForSale) {
                            quickBuyTarget = null
                            quickTouchBanner = buyHit to notForSaleBanner
                        }
                    }
                    if (buyProps != null && buyProps.isForSale) {
                        ObjectBuySheet(
                            host = host,
                            hit = buyHit,
                            props = buyProps,
                            displayName = buyDisplayName,
                            onDismiss = { quickBuyTarget = null },
                            onPurchased = { msg ->
                                quickBuyTarget = null
                                quickTouchBanner = buyHit to msg
                            },
                        )
                    }
                }
            }

            // Persistent 3D local chat bar anchored at the bottom (lifts flush above soft keyboard via shell IME insets),
            // with the opt-in draggable 2-line live captions overlay stacked directly above it.
            val liveCaptionState by host.voiceLiveCaptions.state.collectAsStateWithLifecycle()
            val liveVoiceState by host.session.voice.state.collectAsStateWithLifecycle()
            val showLiveCaptionsOverlay = liveCaptionState.supported &&
                liveCaptionState.enabled &&
                (liveVoiceState == app.linkpoint.core.voice.VoiceSessionState.CONNECTED || liveCaptionState.hasTranscript)
            val showChatBarContent = chatBarVisible &&
                activeTool.presentationMode != WorldToolPresentationMode.DOCKED_VIEWPORT &&
                !camControlsExpanded
            val showBottomChatColumn = showChatBarContent || showLiveCaptionsOverlay
            if (showBottomChatColumn || (!zenMode && hud2dEditLayoutMode)) {
                Hud2dClusterSlotBox(
                    clusterId = Hud2dClusterId.CHAT_BAR,
                    editMode = hud2dEditLayoutMode,
                    viewportWidthDp = maxWidth,
                    viewportHeightDp = maxHeight,
                    layoutSettings = hudOverlayLayout,
                    thumbstickPlacement = thumbstickPlacement,
                    protectedTopEndBounds = protectedTopEndBounds,
                    defaultAlignment = Alignment.BottomCenter,
                    modifier = Modifier.widthIn(max = chatBarMaxWidth),
                    defaultModeModifier = Modifier.padding(
                        start = 8.dp + extraHudPadH,
                        end = 8.dp + extraHudPadH,
                        top = 6.dp,
                        bottom = 6.dp + extraHudPadBottom,
                    ),
                    trailingDrawerClearanceDp = trailingDrawerClearance,
                    imeBottomInsetDp = metrics.imeBottomInsetDp,
                    resolvedBoundsOverride = resolved2dClusterPlacements[Hud2dClusterId.CHAT_BAR]?.bounds,
                    onContentSizeMeasured = { wDp, hDp -> reportHud2dClusterSize(Hud2dClusterId.CHAT_BAR, wDp, hDp) },
                    onCommitPosition = host::setHud2dClusterPosition,
                    onResetClusterPosition = host::clearHud2dClusterPosition,
                    onDragGuideChange = { active2dDragGuide = it },
                ) {
                    if (showBottomChatColumn) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing / 2),
                            modifier = Modifier.widthIn(max = chatBarMaxWidth),
                        ) {
                            if (showLiveCaptionsOverlay) {
                                DisposableEffect(Unit) {
                                    onDispose { liveCaptionHeightPxState.intValue = 0 }
                                }
                                VoiceLiveCaptionOverlay(
                                    host = host,
                                    modifier = Modifier
                                        .onSizeChanged { liveCaptionHeightPxState.intValue = it.height }
                                        .alpha(if (hudEditLayoutMode) 0.45f else 1f),
                                )
                            }
                            if (showChatBarContent) {
                                DisposableEffect(Unit) {
                                    onDispose { chatInputBarHeightPxState.intValue = 0 }
                                }
                                WorldChatBar(
                                    host = host,
                                    focusRequester = worldChatFocusRequester,
                                    onOpenFullChat = onFocusChat,
                                    onMessageSent = { requestViewportFocus(clearComposeFocus = false) },
                                    onDismissed = {
                                        if (shouldRestoreViewportFocusAfterChatDismissal(
                                                isActive = isActive,
                                                anyOverlayOpen = anyOverlayOpen,
                                                textInputFocused = host.worldInput.textInputFocused,
                                                isTouchMode = inputModeManager.inputMode == InputMode.Touch,
                                                composeHudFocused = composeHudFocused,
                                            )
                                        ) {
                                            requestViewportFocus(clearComposeFocus = true)
                                        }
                                    },
                                    compactLayout = isCompactChatBar,
                                    barMinHeight = chatBarMinHeight,
                                    feedExpanded = chatMiniFeedExpanded,
                                    onFeedExpandedChange = { expanded ->
                                        applyOverlayState(currentOverlayState().setChatMiniFeedExpanded(expanded))
                                    },
                                    onInputBarHeightChanged = { chatInputBarHeightPxState.intValue = it },
                                    modifier = Modifier
                                        .then(
                                            if (chatMiniFeedExpanded) {
                                                Modifier.predictiveBackSheetPreview(
                                                    progress = worldBackPreviewState.progress,
                                                    reducedMotion = worldReducedMotion,
                                                )
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .alpha(if (hudEditLayoutMode) 0.45f else 1f),
                                )
                            }
                        }
                    } else {
                        Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.CHAT_BAR)
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorldScreenState.WorldDockedToolContent(
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    with(metrics) {
        if (dockedViewportHostActive) {
            val look = LocalLinkpointLook.current
            val peekHeightDp = DockedViewportDetentMath.heightForDetent(
                detent = DockedViewportDetent.PEEK,
                viewportHeight = viewportMaxHeight,
            )
            val expandedHeightDp = DockedViewportDetentMath.heightForDetent(
                detent = DockedViewportDetent.EXPANDED,
                viewportHeight = viewportMaxHeight,
            )
            val targetDetentHeight = DockedViewportDetentMath.heightForDetent(
                detent = dockedDetent,
                viewportHeight = viewportMaxHeight,
            )
            val liveHeightDp = (targetDetentHeight - with(density) { dockedDragDeltaPx.toDp() })
                .coerceIn(peekHeightDp, expandedHeightDp)
            val animatedDockMaxHeight by animateDpAsState(
                targetValue = targetDetentHeight,
                label = "world_docked_host_height",
            )
            val effectiveDockMaxHeight = when {
                dockedTrailingDrawerActive -> dockedHostLayout.maxHeightDp
                activeTool == ActiveWorldTool.PLACES && placesDestinationsExpanded -> dockedHostLayout.maxHeightDp
                isDockedDragging -> liveHeightDp
                else -> animatedDockMaxHeight
            }
            val dockedPeekCollapsed = if (!dockedTrailingDrawerActive && isDockedDragging) {
                liveHeightDp <= peekHeightDp + 16.dp
            } else {
                dockedDetent == DockedViewportDetent.PEEK
            }

            fun applyDockedDetent(next: DockedViewportDetent) {
                if (next != dockedDetent) {
                    performHaptic(HapticEffect.SLIDER_STEP)
                }
                dockedDetent = next
                if (next != DockedViewportDetent.PEEK) {
                    lastNonPeekDetent = next
                }
            }

            fun dismissDockedTool() {
                performHaptic(HapticEffect.SLIDER_STEP)
                if (camControlsExpanded) {
                    camControlsExpanded = false
                } else if (activeTool.presentationMode == WorldToolPresentationMode.DOCKED_VIEWPORT) {
                    activeTool = ActiveWorldTool.NONE
                }
            }

            fun toggleDockedPeek() {
                applyDockedDetent(
                    DockedViewportDetentMath.togglePeek(
                        current = dockedDetent,
                        lastNonPeekDetent = lastNonPeekDetent,
                    ),
                )
            }

            WorldDockedViewportHostFrame(
                dockedDetent = dockedDetent,
                viewportMaxHeight = viewportMaxHeight,
                effectiveDockMaxHeight = effectiveDockMaxHeight,
                dockedTrailingDrawerActive = dockedTrailingDrawerActive,
                isDockedDragging = isDockedDragging,
                dockedDragDeltaPx = dockedDragDeltaPx,
                onDockedDragDeltaChange = { delta -> dockedDragDeltaPx += delta },
                onDockedDragStarted = {
                    isDockedDragging = true
                    dockedDragDeltaPx = 0f
                },
                onDockedDragEnded = {
                    isDockedDragging = false
                    dockedDragDeltaPx = 0f
                },
                onApplyDetent = ::applyDockedDetent,
                onDismissDockedTool = ::dismissDockedTool,
                backPreviewProgress = worldBackPreviewState.progress,
                reducedMotion = worldReducedMotion,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_active_tool_sheet"),
                ) {
                    CompositionLocalProvider(LocalPanelHeaderFocusRequester provides activeDrawerFocusRequester) {
                        when {
                            camControlsExpanded -> {
                                val camSheetTitle = stringResource(R.string.world_cam_sheet_title)
                                ThemedToolPanel(
                                    title = camSheetTitle,
                                    subtitle = stringResource(camMode.labelRes()),
                                    accentColor = cs.primary,
                                    onClose = { camControlsExpanded = false },
                                    playCloseSound = false,
                                    closeTestTag = "world_cam_sheet_close",
                                    closeContentDescription = stringResource(
                                        R.string.world_cam_sheet_close_cd,
                                    ),
                                    showBody = !dockedPeekCollapsed,
                                    headerActions = {
                                        ThemedButton(
                                            onClick = {
                                                performHaptic(HapticEffect.CHIP_TAP)
                                                renderer.cameraRig.resetToDefault(
                                                    host.session.bodyYawRadians,
                                                )
                                            },
                                            variant = ThemedButtonVariant.TEXT,
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("world_cam_reset_default"),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.RestartAlt,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(stringResource(R.string.camera_snap_reset_default))
                                        }
                                        ThemedToolPanelCollapseButton(
                                            collapsed = dockedPeekCollapsed,
                                            onToggle = ::toggleDockedPeek,
                                            testTag = "world_cam_collapse_toggle",
                                        )
                                    },
                                    scrollableBody = true,
                                    embeddedInSheet = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .semantics { paneTitle = camSheetTitle }
                                        .testTag("world_cam_bottom_sheet"),
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("world_camera_controls_panel"),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        WorldCameraControlsSheetContent(
                                            host = host,
                                            renderer = renderer,
                                            camMode = camMode,
                                            savedCameraBookmarks = savedCameraBookmarks,
                                            savedCustomSnap = savedCustomSnap,
                                            onSavedCustomSnapChange = { savedCustomSnap = it },
                                            pitchUpInteraction = pitchUpInteraction,
                                            pitchDownInteraction = pitchDownInteraction,
                                            zoomOutInteraction = zoomOutInteraction,
                                            zoomInInteraction = zoomInInteraction,
                                            localHoverHeight = localHoverHeight,
                                        )
                                    }
                                }
                            }

                            activeTool == ActiveWorldTool.QUICK_PREFS -> QuickPrefsDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                hasGyroSensor = gyroController.hasRotationSensor,
                                stereoEnabled = stereoEnabled,
                                onRecenterGyro = {
                                    performHaptic(HapticEffect.CHIP_TAP)
                                    gyroController.recenter()
                                },
                                onOpenHudLayoutSettings = {
                                    activeTool = ActiveWorldTool.NONE
                                    onOpenHudLayoutSettings()
                                },
                                onOpenAvatarRenderSettings = {
                                    activeTool = ActiveWorldTool.NONE
                                    onOpenMoreDestination(MoreScreen.AVATAR_RENDER_SETTINGS.name)
                                },
                                onEdit2dHudLayout = {
                                    activeTool = ActiveWorldTool.NONE
                                    enterHud2dEditLayoutMode()
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.AO -> WorldAoDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.ANIMATION_EXPLORER -> AnimationExplorerPanel(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.PHOTOTOOLS -> WorldPhototoolsDrawer(
                                onOpenVisualLens = {
                                    activeTool = ActiveWorldTool.NONE
                                    visualLensTarget = VisualLensSessionTarget.ViewportLens
                                },
                                onHideHud = {
                                    activeTool = ActiveWorldTool.NONE
                                    onToggleZen()
                                },
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.EEP_EDITOR -> EepEditorDialog(
                                host = host,
                                onDismiss = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.POSER -> PoserDrawer(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                selectedGroupOverride = poserSelectedGroup,
                                onSelectGroupOverride = { poserSelectedGroup = it },
                                selectedBoneOverride = poserSelectedBone,
                                onSelectBoneOverride = { poserSelectedBone = it },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.PLACES -> PlacesDrawer(
                                host = host,
                                onDismiss = {
                                    activeTool = ActiveWorldTool.NONE
                                    host.closePlacesDrawer()
                                },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                onDestinationsExpandedChanged = { placesDestinationsExpanded = it },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.BODY_SHAPE -> BodyShapeStudioSheet(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.OUTFITS -> OutfitLookbookSheet(
                                host = host,
                                onClose = { activeTool = ActiveWorldTool.NONE },
                                embeddedInSheet = true,
                                collapsedOverride = dockedPeekCollapsed,
                                onToggleCollapsedOverride = ::toggleDockedPeek,
                                onCaptureViewportBitmap = {
                                    surfaceViewRef?.let { SnapshotCapture.captureSurfaceBitmap(it) }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )

                            activeTool == ActiveWorldTool.BUILD_STUDIO -> {
                                val targetHit = buildStudioTarget?.first
                                val initialTab = buildStudioTarget?.second ?: BuildStudioTab.CREATE
                                BuildStudioSheet(
                                    host = host,
                                    selectedObject = targetHit?.obj,
                                    initialFaceIndex = targetHit?.faceIndex ?: -1,
                                    initialTab = initialTab,
                                    multiSelectEnabled = buildMultiSelectMode,
                                    selectedLocalIds = buildMultiSelectedIds,
                                    editLinkedEnabled = buildEditLinkedMode,
                                    onToggleMultiSelect = { enabled ->
                                        buildMultiSelectMode = enabled
                                        if (enabled) {
                                            buildEditLinkedMode = false
                                            val currentObj = buildStudioTarget?.first?.obj
                                            if (currentObj != null) {
                                                val rootObj = host.session.scene.linksetRoot(currentObj)
                                                if (rootObj != null && rootObj.localId != currentObj.localId) {
                                                    selectBuildStudioObject(rootObj)
                                                }
                                            }
                                            if (buildMultiSelectedIds.isEmpty()) {
                                                buildStudioTarget?.first?.obj?.localId?.let {
                                                    buildMultiSelectedIds = listOf(it)
                                                }
                                            }
                                        }
                                    },
                                    onToggleEditLinked = { enabled ->
                                        buildEditLinkedMode = enabled
                                        if (enabled) {
                                            buildMultiSelectMode = false
                                        } else {
                                            val currentObj = buildStudioTarget?.first?.obj
                                            if (currentObj != null) {
                                                val rootObj = host.session.scene.linksetRoot(currentObj)
                                                if (rootObj != null && rootObj.localId != currentObj.localId) {
                                                    selectBuildStudioObject(rootObj)
                                                }
                                            }
                                        }
                                    },
                                    onSelectObject = { nextObj ->
                                        selectBuildStudioObject(nextObj)
                                    },
                                    onSelectTab = { nextTab ->
                                        buildStudioTarget =
                                            buildStudioTarget?.let { it.first to nextTab }
                                                ?: (null to nextTab)
                                    },
                                    onLinkSelected = {
                                        if (buildMultiSelectedIds.size >= 2) {
                                            // Last selected prim is root; ObjectLink expects root prim first.
                                            val rootId = buildMultiSelectedIds.last()
                                            val ordered = listOf(rootId) + buildMultiSelectedIds.dropLast(1)
                                            if (runConnectedSessionAction(host.session) {
                                                    host.session.linkObjects(ordered)
                                                }
                                            ) {
                                                buildMultiSelectedIds = listOf(rootId)
                                            }
                                        }
                                    },
                                    onClearMultiSelect = {
                                        buildMultiSelectedIds = targetHit?.obj?.localId?.let { listOf(it) } ?: emptyList()
                                    },
                                    onClose = {
                                        activeTool = ActiveWorldTool.NONE
                                        buildStudioTarget = null
                                        buildMultiSelectMode = false
                                        buildMultiSelectedIds = emptyList()
                                        buildEditLinkedMode = false
                                    },
                                    externalBatchPositionHistory = buildBatchPositionHistory,
                                    externalTransformSyncRevision = buildExternalTransformSyncRevision,
                                    embeddedInSheet = true,
                                    collapsedOverride = dockedPeekCollapsed,
                                    onToggleCollapsedOverride = ::toggleDockedPeek,
                                    onCaptureViewportBitmap = {
                                        surfaceViewRef?.let { SnapshotCapture.captureSurfaceBitmap(it) }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            activeTool == ActiveWorldTool.SCRIPT_DEBUG -> {
                                WorldScriptDebugSheetHost(
                                    host = host,
                                    selectedObjectId = selectedScriptDebugObjectId,
                                    onSelectObjectTab = { nextId ->
                                        selectedScriptDebugObjectId = nextId
                                        host.session.markScriptDebugRead(nextId)
                                    },
                                    onInspectSceneObject = { obj ->
                                        selectBuildStudioObject(obj, tab = BuildStudioTab.CONTENTS)
                                        openTool(ActiveWorldTool.BUILD_STUDIO)
                                    },
                                    onClose = {
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    collapsedOverride = dockedPeekCollapsed,
                                    onToggleCollapsedOverride = ::toggleDockedPeek,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

internal fun worldDockedViewportHostShapeFor(
    pack: LayoutPack,
    panelShape: Shape,
    dockedTrailingDrawerActive: Boolean,
): Shape = if (dockedTrailingDrawerActive) {
    panelShape
} else {
    sheetTopShapeFor(pack)
}

@Composable
internal fun WorldDockedViewportHostFrame(
    dockedDetent: DockedViewportDetent,
    viewportMaxHeight: Dp,
    effectiveDockMaxHeight: Dp,
    dockedTrailingDrawerActive: Boolean,
    isDockedDragging: Boolean,
    dockedDragDeltaPx: Float,
    onDockedDragDeltaChange: (Float) -> Unit,
    onDockedDragStarted: () -> Unit,
    onDockedDragEnded: () -> Unit,
    onApplyDetent: (DockedViewportDetent) -> Unit,
    onDismissDockedTool: () -> Unit,
    modifier: Modifier = Modifier,
    backPreviewProgress: Float = 0f,
    reducedMotion: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val currentDetent by rememberUpdatedState(dockedDetent)
    val activeDragDeltaPx = remember { floatArrayOf(dockedDragDeltaPx) }
    val currentOnApplyDetent by rememberUpdatedState(onApplyDetent)
    val currentOnDismissDockedTool by rememberUpdatedState(onDismissDockedTool)
    val dragHandleCd = stringResource(R.string.world_tool_dock_drag_handle_cd)
    val detentStateLabel = when (dockedDetent) {
        DockedViewportDetent.PEEK -> stringResource(R.string.world_tool_dock_detent_peek)
        DockedViewportDetent.COMPACT -> stringResource(R.string.world_tool_dock_detent_compact)
        DockedViewportDetent.EXPANDED -> stringResource(R.string.world_tool_dock_detent_expanded)
    }
    val dragState = rememberDraggableState { delta ->
        activeDragDeltaPx[0] += delta
        onDockedDragDeltaChange(delta)
    }

    val safeChromeInsets = safeAreaChromeInsets()
    val topSafeInsetDp = with(density) { safeChromeInsets.getTop(density).toDp() }
    val bottomSafeInsetDp = with(density) {
        safeChromeInsets.union(WindowInsets.ime).getBottom(density).toDp()
    }
    val clampedDockMaxHeight = if (viewportMaxHeight > 0.dp) {
        val availableHeight = (viewportMaxHeight - topSafeInsetDp - bottomSafeInsetDp).coerceAtLeast(0.dp)
        effectiveDockMaxHeight.coerceAtMost(availableHeight)
    } else {
        effectiveDockMaxHeight
    }

    ThemedDockedSheetSurface(
        accentColor = cs.primary,
        paneTitleText = dragHandleCd,
        showDragHandle = false,
        applyNavigationBarsPadding = true,
        applyImePadding = true,
        shape = worldDockedViewportHostShapeFor(
            pack = pack,
            panelShape = look.panelShape,
            dockedTrailingDrawerActive = dockedTrailingDrawerActive,
        ),
        modifier = modifier
            .fillMaxWidth()
            .consumeUnconsumedScrollEvents()
            .predictiveBackSheetPreview(
                progress = backPreviewProgress,
                reducedMotion = reducedMotion,
            )
            .testTag("world_docked_tool_host"),
        contentModifier = Modifier.heightIn(max = clampedDockMaxHeight),
        dragHandle = if (dockedTrailingDrawerActive) {
            null
        } else {
            { handleStyle, defaultHandleColor ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .audioClickable(
                            role = Role.Button,
                            onClickLabel = dragHandleCd,
                        ) {
                            currentOnApplyDetent(DockedViewportDetentMath.nextCycleDetent(currentDetent))
                        }
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStarted = {
                                activeDragDeltaPx[0] = 0f
                                onDockedDragStarted()
                            },
                            onDragStopped = { velocity ->
                                val dragDeltaDp = with(density) { activeDragDeltaPx[0].toDp() }
                                activeDragDeltaPx[0] = 0f
                                onDockedDragEnded()
                                when (
                                    val outcome = DockedViewportDetentMath.resolveDragOutcome(
                                        startDetent = currentDetent,
                                        dragDeltaDp = dragDeltaDp,
                                        velocityPxPerSec = velocity,
                                        viewportHeight = viewportMaxHeight,
                                    )
                                ) {
                                    DockedViewportDragOutcome.Dismiss -> currentOnDismissDockedTool()
                                    is DockedViewportDragOutcome.Snap -> currentOnApplyDetent(outcome.detent)
                                }
                            },
                        )
                        .semantics {
                            contentDescription = dragHandleCd
                            stateDescription = detentStateLabel
                        }
                        .testTag("world_docked_drag_handle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        ThemedSheetDragHandle(
                            style = handleStyle,
                            color = if (isDockedDragging) cs.primary else defaultHandleColor,
                            secondaryColor = cs.secondary,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(bottom = 4.dp),
                        ) {
                            for (detent in DockedViewportDetent.entries) {
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .background(
                                            if (detent == dockedDetent) {
                                                cs.primary
                                            } else {
                                                cs.outline.copy(alpha = 0.4f)
                                            },
                                            look.badgeShape,
                                        ),
                                )
                            }
                        }
                    }
                }
            }
        },
        content = content,
    )
}

@Composable
internal fun WorldScreenState.WorldPhototoolsDrawer(
    onOpenVisualLens: () -> Unit,
    onHideHud: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
) {
    PhototoolsDrawer(
        host = host,
        cameraRig = renderer.cameraRig,
        capturing = capturingPhoto,
        captureStatus = captureStatus,
        selectedFormat = selectedSnapshotFormat,
        selectedResolution = selectedSnapshotResolution,
        onSelectFormat = { selectedSnapshotFormat = it },
        onSelectResolution = { selectedSnapshotResolution = it },
        compositionGuideMode = compositionGuideMode,
        onSelectCompositionGuideMode = { compositionGuideMode = it },
        showAspectFrameMask = showAspectFrameMask,
        onToggleAspectFrameMask = { showAspectFrameMask = it },
        customSnapshotSize = customSnapshotSize,
        onCustomSnapshotSizeChange = { customSnapshotSize = it },
        onCapture2d = { trigger2dSnapshot() },
        onUploadSnapshotToSl = { triggerUploadSnapshotToSl() },
        onCapture360 = { trigger360Panorama() },
        onOpenEepEditor = {
            if (canOpenEepEditor(rlvaEnabled, host.session.rlva.canSetEnvironment())) {
                activeTool = ActiveWorldTool.EEP_EDITOR
            }
        },
        onOpenVisualLens = onOpenVisualLens,
        onHideHud = onHideHud,
        onCameraChanged = {},
        onClose = onClose,
        embeddedInSheet = true,
        collapsedOverride = collapsedOverride,
        onToggleCollapsedOverride = onToggleCollapsedOverride,
        gyroViewfinderState = gyroViewfinderState,
        onToggleGyroViewfinder = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.setEnabled(enabled)
            if (enabled) {
                renderer.cameraRig.beginGyroViewfinder()
            } else {
                renderer.cameraRig.endGyroViewfinder()
            }
        },
        onRecenterGyroViewfinder = {
            performHaptic(HapticEffect.CHIP_TAP)
            gyroViewfinder.recenter()
        },
        onToggleGyroLock = {
            performHaptic(HapticEffect.CHIP_TAP)
            val nextLocked = !gyroViewfinderState.locked
            if (!nextLocked) {
                renderer.cameraRig.beginGyroViewfinder()
            }
            gyroViewfinder.setLocked(nextLocked)
        },
        onGyroSensitivityChange = { gyroViewfinder.setSensitivity(it) },
        onGyroDutchRollChange = { gyroViewfinder.setDutchRollEnabled(it) },
        captureMode = phototoolsCaptureMode,
        onSelectCaptureMode = { phototoolsCaptureMode = it },
        videoRecordingSupported = renderer.supportsViewportVideoRecording,
        videoRecordingStateFlow = renderer.videoRecordingState,
        studioLightThermalCapActive = studioLightThermalCapActive,
        liveDofFocusDistanceMetersFlow = renderer.liveDofFocusDistanceMeters,
        freezeFrameEnabled = freezeFrameEnabled,
        onToggleFreezeFrame = { enabled ->
            performHaptic(HapticEffect.CHIP_TAP)
            setFreezeFrameEnabled(enabled)
        },
        cameraPassthroughState = cameraPassthroughState,
        cameraPassthroughNotice = cameraPassthroughNotice,
        onSelectStudioBackdrop = ::selectStudioBackdrop,
        onToggleCameraPassthroughLens = ::toggleCameraPassthroughLens,
        onRecenterCameraPassthrough = ::recenterCameraPassthrough,
        selectedVideoResolution = selectedVideoResolution,
        onSelectVideoResolution = { selectedVideoResolution = it },
        selectedVideoAudioMode = selectedVideoAudioMode,
        onSelectVideoAudioMode = { selectedVideoAudioMode = it },
        onStartVideoRecording = {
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
        },
        onStopVideoRecording = {
            performHaptic(HapticEffect.CHIP_TAP)
            renderer.stopVideoRecording(VideoStopReason.USER_STOPPED)
        },
        onShareVideoClip = { clip ->
            performHaptic(HapticEffect.CHIP_TAP)
            val launched = ViewportVideoMediaStore.launchVideoShareIntent(
                context = ctx,
                clip = clip,
                chooserTitle = ctx.getString(R.string.phototools_video_share_chooser),
            )
            if (!launched) {
                performHaptic(HapticEffect.REJECT)
                captureStatus = ctx.getString(R.string.phototools_video_share_failed)
            }
        },
        selectedReplayWindowSeconds = selectedReplayWindowSeconds,
        onSelectReplayWindowSeconds = { selectedReplayWindowSeconds = it },
        onArmReplayBuffer = armReplayBufferAction,
        onDisarmReplayBuffer = disarmReplayBufferAction,
        onSaveReplayClip = saveReplayClipAction,
        onPreviewCameraRail = previewCameraRailAction,
        onRecordCameraRail = recordCameraRailAction,
        onStopCameraRail = stopCameraRailAction,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorldScreenState.WorldModalToolSheetHost(
    boxScope: BoxScope,
    metrics: WorldHudLayoutMetrics,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val pictureInPictureEnabled by host.pictureInPictureEnabled.collectAsStateWithLifecycle()
    with(boxScope) {
        with(metrics) {
            // Bottom Sheet: Camera Modes & Categorized World Tools Modal Sheets (never top-anchored)
            if (!zenMode && pick == null) {
                if (!showSnapshotPreview && activeTool.presentationMode == WorldToolPresentationMode.MODAL_SHEET) {
                    val toolSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    val isToolsMenu = activeTool == ActiveWorldTool.TOOLS_MENU
                    val modalToolPaneTitle = when (activeTool) {
                        ActiveWorldTool.TOOLS_MENU -> stringResource(R.string.world_tools_sheet_title)
                        ActiveWorldTool.VOICE_MIXER -> stringResource(R.string.social_voice_title)
                        ActiveWorldTool.RLVA_AUDIT -> "RLVa Status & Audit"
                        ActiveWorldTool.LOVENSE_CONTROL -> stringResource(R.string.settings_lovense_sheet_title)
                        ActiveWorldTool.AVATAR_HEALTH -> stringResource(R.string.world_avatar_health_title)
                        ActiveWorldTool.GRIEF_GUARD_TRAY -> stringResource(R.string.world_grief_guard_tray_title)
                        ActiveWorldTool.GESTURES -> stringResource(R.string.world_gestures_title)
                        else -> stringResource(R.string.world_tools_sheet_title)
                    }
                    WorldModalToolSheet(
                        onDismissRequest = { activeTool = ActiveWorldTool.NONE },
                        isToolsMenu = isToolsMenu,
                        paneTitleText = modalToolPaneTitle,
                        sheetState = toolSheetState,
                        accentColor = cs.primary,
                        closeTestTag = "world_tools_close_button",
                        playTransitionSound = false,
                        headerFocusRequester = activeDrawerFocusRequester,
                        modifier = Modifier
                            .testTag(if (isToolsMenu) "world_tools_drawer" else "world_active_tool_sheet")
                            .predictiveBackSheetPreview(
                                progress = worldBackPreviewState.progress,
                                reducedMotion = worldReducedMotion,
                            ),
                    ) {
                        when (activeTool) {
                            ActiveWorldTool.TOOLS_MENU -> {
                                WorldToolsMenuSheetContent(
                                    avatarPoseEnabled = avatarPoseState.enabled,
                                    liveFaceStreaming = liveFaceState.isStreaming || liveFaceState.userRequested,
                                    onToggleLiveFace = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        onToggleLiveFace()
                                    },
                                    aoEnabled = aoRuntime.enabled,
                                    aoSlotShortLabel = stringResource(aoRuntime.detectedSlot.shortLabelRes()),
                                    activeTool = activeTool,
                                    miniMapVisible = miniMapState.visible,
                                    quickTouch = quickTouch,
                                    statsVisible = showRenderStats || perfMonitorEnabled,
                                    lagMeterVisible = showLagMeter,
                                    pictureInPictureEnabled = pictureInPictureEnabled,
                                    developerMode = developerMode,
                                    diagnosticPickMode = diagnosticPickMode,
                                    rlvaEnabled = rlvaEnabled,
                                    rlvaRestrictionsCount = rlvaRestrictions.size,
                                    lovenseEnabled = lovenseConfig.enabled,
                                    lovensePanicStopped = lovenseStatus.panicStopped,
                                    mcpActiveOrKilled = mcpStatus is McpRuntimeStatus.Running || mcpKillSwitchEngaged,
                                    griefPanicShieldActive = griefPanicShield.active,
                                    griefGuardIncidentCount = griefGuardState.activeIncidentCount,
                                    recentTeleports = recentTeleports,
                                    canTeleportNow = PlacesUiLogic.canExecuteLocationTeleport(
                                        connectionState = connectionState,
                                        rlvaEnabled = rlvaEnabled,
                                        canTeleportLocation = host.session.rlva.canTeleportLocation(),
                                    ),
                                    rlvaTeleportBlocked = rlvaEnabled && !host.session.rlva.canTeleportLocation(),
                                    isOffline = connectionState != ConnectionState.CONNECTED,
                                    onSelectTool = { tool ->
                                        selectedPick = null
                                        activeTool = tool
                                    },
                                    onCaptureSnapshot = {
                                        activeTool = ActiveWorldTool.NONE
                                        trigger2dSnapshot()
                                    },
                                    onOpenCameraPresets = {
                                        setCameraControlsExpanded(true)
                                    },
                                    onOpenWorldMap = {
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenWorldMap()
                                    },
                                    onToggleMiniMap = {
                                        val enable = !miniMapState.visible
                                        host.setMiniMapVisible(enable)
                                        if (enable) {
                                            selectedPick = null
                                            activeTool = ActiveWorldTool.NONE
                                        }
                                    },
                                    onToggleQuickTouch = { host.setQuickTouchEnabled(!quickTouch) },
                                    onTogglePictureInPicture = { host.setPictureInPictureEnabled(!pictureInPictureEnabled) },
                                    onToggleStats = {
                                        val statsVisible = showRenderStats || perfMonitorEnabled
                                        if (statsVisible) {
                                            host.setShowRenderStats(false)
                                            if (perfMonitorEnabled) host.setPerformanceMonitorEnabled(false)
                                        } else {
                                            host.setShowRenderStats(true)
                                        }
                                    },
                                    onToggleLagMeter = {
                                        host.setShowLagMeter(!showLagMeter)
                                    },
                                    onToggleDiagnosticPick = {
                                        diagnosticPickMode = !diagnosticPickMode
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onPanicStopLovense = { host.panicStopLovense() },
                                    onTriggerMcpKillSwitch = {
                                        host.triggerMcpKillSwitch("World Tools")
                                        activeTool = ActiveWorldTool.NONE
                                    },
                                    onToggleGriefPanicShield = {
                                        val _ = host.toggleGriefPanicShield()
                                    },
                                    onOpenMoreDestination = { dest ->
                                        activeTool = ActiveWorldTool.NONE
                                        onOpenMoreDestination(dest)
                                    },
                                    onOpenAreaSearch = {
                                        activeTool = ActiveWorldTool.NONE
                                        val onOpenDockedPane = this@WorldModalToolSheetHost.onOpenDockedPane
                                        if (isSplitCockpitDocked && onOpenDockedPane != null) {
                                            onOpenDockedPane(SplitCockpitPane.OBJECTS)
                                        } else {
                                            onOpenMoreDestination("AREA_SEARCH")
                                        }
                                    },
                                    onOpenDiagnosticsMore = {
                                        activeTool = ActiveWorldTool.NONE
                                        scope.launch {
                                            surfaceViewRef?.let {
                                                SnapshotCapture.captureBugReportSnapshot(it)
                                                    ?.let(host::updateCachedViewportSnapshot)
                                            }
                                        }
                                        onOpenMoreDestination("DIAGNOSTICS")
                                    },
                                    onTeleportHistoryEntry = { entry ->
                                        performHaptic(HapticEffect.CONFIRM)
                                        activeTool = ActiveWorldTool.NONE
                                        host.teleportToHistoryLocation(entry)
                                    },
                                    onOpenFullTeleportHistory = {
                                        performHaptic(HapticEffect.CHIP_TAP)
                                        host.openPlacesDrawer(PlacesTab.HISTORY)
                                        openTool(ActiveWorldTool.PLACES)
                                    },
                                    onClose = { activeTool = ActiveWorldTool.NONE },
                                    onHapticChipTap = { performHaptic(HapticEffect.CHIP_TAP) },
                                )
                            }

                            else -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                            ) {
                                when (activeTool) {
                                    ActiveWorldTool.VOICE_MIXER -> if (!isSplitCockpitDocked) {
                                        VoiceControlsSheet(
                                            host = host,
                                            onClose = { activeTool = ActiveWorldTool.NONE },
                                            embeddedInSheet = true,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }

                                    ActiveWorldTool.RLVA_AUDIT -> RlvaAuditSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.LOVENSE_CONTROL -> LovenseControlSheet(
                                        host = host,
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.AVATAR_HEALTH -> AvatarHealthSheet(
                                        host = host,
                                        onResetSkeleton = {
                                            host.resetAvatarPose()
                                            renderer.resetAvatarSkeleton(host.session.selfId)
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        onOpenAnimationExplorer = { activeTool = ActiveWorldTool.ANIMATION_EXPLORER },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.GRIEF_GUARD_TRAY -> GriefGuardQuarantineTraySheet(
                                        panicShield = griefPanicShield,
                                        griefGuardState = griefGuardState,
                                        onSetPanicShieldActive = host::setGriefPanicShieldActive,
                                        onRestoreIncident = { targetId ->
                                            val _ = host.restoreGriefGuardIncident(targetId)
                                        },
                                        onPromotePermanent = { incident ->
                                            val _ = host.promoteGriefGuardIncidentPermanent(incident)
                                        },
                                        onReportAbuse = { incident ->
                                            activeTool = ActiveWorldTool.NONE
                                            host.openAbuseReportForIncident(incident)
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    ActiveWorldTool.GESTURES -> WorldGesturesSheet(
                                        host = host,
                                        onOpenManager = {
                                            activeTool = ActiveWorldTool.NONE
                                            onOpenMoreDestination("GESTURES")
                                        },
                                        onClose = { activeTool = ActiveWorldTool.NONE },
                                        embeddedInSheet = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    else -> Unit
                                }
                            }
                        }
                    }
                }

                if (!showSnapshotPreview && hudMenuOpen) {
                    WorldWornHudSheet(
                        host = host,
                        renderer = renderer,
                        ctx = ctx,
                        connectionState = connectionState,
                        surfaceViewHeightPx = surfaceViewRef?.height?.takeIf { it > 0 },
                        wornHuds = wornHuds,
                        visibleHudIds = visibleHudIds,
                        detachedSessionHuds = detachedSessionHuds,
                        hudGlobalScale = hudOverlayLayout.globalScale,
                        performHaptic = performHaptic,
                        onDetachedSessionHudsChanged = { detachedSessionHuds = it },
                        onSyncHudState = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            if (displayedHud == null) hudEditLayoutMode = false
                        },
                        onHideAllHuds = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudEditLayoutMode = false
                            hudMenuOpen = false
                        },
                        onOpenScaleAndPadding = {
                            openHudLayoutSettingsFromWornHudSheet(
                                setHudMenuOpen = { hudMenuOpen = it },
                                clearSelectedPick = { selectedPick = null },
                                setCamControlsExpanded = { camControlsExpanded = it },
                                setHudEditLayoutMode = { hudEditLayoutMode = it },
                                setActiveTool = { activeTool = it },
                                onOpenHudLayoutSettings = onOpenHudLayoutSettings,
                            )
                        },
                        onOpenHudMediaTarget = { mediaTarget ->
                            quickTouchBanner = null
                            selectedPick = null
                            quickBuyTarget = null
                            hudEditLayoutMode = false
                            activeTool = ActiveWorldTool.NONE
                            hudMenuOpen = false
                            sharedMediaTarget = mediaTarget
                        },
                        onStartEditingHud = {
                            visibleHudIds = renderer.visibleHudIds
                            displayedHud = renderer.displayedHudId
                            hudScalePercent = (renderer.hudScaleFactor * 100f).roundToInt()
                            hudEditLayoutMode = true
                            hudMenuOpen = false
                        },
                        loupeModeEnabled = hudLoupeModeEnabled,
                        macroRecordModeEnabled = hudMacroRecordModeEnabled,
                        onToggleLoupeMode = {
                            hudLoupeModeEnabled = !hudLoupeModeEnabled
                            if (hudLoupeModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onToggleMacroRecordMode = {
                            hudMacroRecordModeEnabled = !hudMacroRecordModeEnabled
                            if (hudMacroRecordModeEnabled) {
                                hudMenuOpen = false
                            }
                        },
                        onDismiss = { hudMenuOpen = false },
                    )
                }
            }
        }
    }
}

internal fun openHudLayoutSettingsFromWornHudSheet(
    setHudMenuOpen: (Boolean) -> Unit,
    clearSelectedPick: () -> Unit,
    setCamControlsExpanded: (Boolean) -> Unit,
    setHudEditLayoutMode: (Boolean) -> Unit,
    setActiveTool: (ActiveWorldTool) -> Unit,
    onOpenHudLayoutSettings: () -> Unit,
) {
    setHudMenuOpen(false)
    clearSelectedPick()
    setCamControlsExpanded(false)
    setHudEditLayoutMode(false)
    setActiveTool(ActiveWorldTool.NONE)
    onOpenHudLayoutSettings()
}
