package app.linkpoint.viewer.ui.poser

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.core.scene.FaceCaptureFrame
import app.linkpoint.core.scene.FaceRetargetOptions
import app.linkpoint.core.scene.MocapFrameRecorder
import app.linkpoint.core.scene.MocapProcessOptions
import app.linkpoint.core.scene.MocapProcessResult
import app.linkpoint.core.scene.PoseRetargetOptions
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.CameraPermissionReason
import app.linkpoint.viewer.ui.CameraXLensFallbackPolicy
import app.linkpoint.viewer.ui.CameraXProvider
import app.linkpoint.viewer.ui.CameraXProviderLoader
import app.linkpoint.viewer.ui.CameraXUnbindPolicy
import app.linkpoint.viewer.ui.DialogCameraPreview
import app.linkpoint.viewer.ui.NullableUiTextSaver
import app.linkpoint.viewer.ui.UiText
import app.linkpoint.viewer.ui.asString
import app.linkpoint.viewer.ui.bindCameraXSession
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.defaultCameraXProviderLoader
import app.linkpoint.viewer.ui.rememberCameraPermissionRequester
import app.linkpoint.viewer.ui.safeLaunch
import app.linkpoint.viewer.ui.toUserFacingErrorUiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val DETECTION_ERROR_THROTTLE_MS = 2_000L

/**
 * Thread-safe, throttled reporter for live camera ML Kit / MediaPipe frame detection errors.
 * Prevents 30 fps frame failures from spamming state updates while allowing immediate reporting
 * after [reset] (called when a valid landmark or face frame arrives).
 */
internal class ThrottledDetectionErrorReporter(
    private val fallbackMessage: UiText,
    private val throttleMs: Long = DETECTION_ERROR_THROTTLE_MS,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val formatError: (Throwable) -> UiText = { fallbackMessage },
    private val onReport: (UiText) -> Unit,
) {
    private val lastReportedAtMs = AtomicLong(Long.MIN_VALUE)

    fun report(error: Throwable) {
        val now = clockMs()
        while (true) {
            val prev = lastReportedAtMs.get()
            if (prev != Long.MIN_VALUE && now - prev < throttleMs) {
                return
            }
            if (lastReportedAtMs.compareAndSet(prev, now)) {
                val message = formatError(error)
                onReport(message)
                return
            }
        }
    }

    fun reset() {
        lastReportedAtMs.set(Long.MIN_VALUE)
    }
}

/** Capture pipeline mode inside [PoseCaptureDialog]. */
enum class PoseCaptureMode {
    BODY,
    FACE,
}

/** Single-frame snapshot vs continuous mocap clip recording mode inside [PoseCaptureDialog]. */
enum class PoseCaptureActionMode {
    SNAPSHOT,
    RECORD,
}

/**
 * Coarse detection state used to throttle live camera TalkBack announcements in
 * [PoseCaptureDialog] so consecutive frames with unchanged detection presence do not
 * chatter on every camera frame (WCAG 2.2 SC 4.1.3).
 */
internal enum class PoseCaptureLandmarkDetectionState {
    NONE,
    DETECTED,
}

internal fun resolvePoseCaptureLandmarkDetectionState(
    landmarkCount: Int,
): PoseCaptureLandmarkDetectionState = if (landmarkCount > 0) {
    PoseCaptureLandmarkDetectionState.DETECTED
} else {
    PoseCaptureLandmarkDetectionState.NONE
}

/**
 * Dialog for capturing an on-device 3D body pose (BlazePose) or 52-blendshape Bento facial
 * expression (MediaPipe Face Landmarker) from either Live Camera (front/back) or a zero-permission
 * picked photo (`ActivityResultContracts.PickVisualMedia`).
 *
 * Face capture defaults to the front camera with `mirrorCamera = true` automatically when the
 * front camera is active. When `CAMERA` permission is declined or no camera hardware is present,
 * the dialog remains fully usable with the Pick Photo workflow without crashing.
 */
@Composable
fun PoseCaptureDialog(
    onLandmarksCaptured: (landmarks: Map<BodyLandmarkType, BodyLandmark3D>, mirrorCamera: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onFaceCaptured: ((frame: FaceCaptureFrame, mirrorCamera: Boolean) -> Unit)? = null,
    onMocapClipCaptured: ((MocapProcessResult) -> Unit)? = null,
    basePoseForRecording: AvatarPoseState = AvatarPoseState.INACTIVE,
    initialMode: PoseCaptureMode = PoseCaptureMode.BODY,
    initialActionMode: PoseCaptureActionMode = PoseCaptureActionMode.SNAPSHOT,
    hasCameraHardwareOverride: Boolean? = null,
    cameraPermissionGrantedOverride: Boolean? = null,
    hasRequestedCameraPermission: (() -> Boolean)? = null,
    markCameraPermissionRequested: (() -> Unit)? = null,
    photoPoseDetector: (suspend (Uri) -> Result<Map<BodyLandmarkType, BodyLandmark3D>>)? = null,
    photoFaceDetector: (suspend (Uri) -> Result<FaceCaptureFrame?>)? = null,
    liveFaceFrameOverride: FaceCaptureFrame? = null,
    liveCameraPreviewOverride: (@Composable (PoseCaptureMode, Boolean) -> Unit)? = null,
    onLiveCaptureCallbacksReady: (
        (
            onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
            onDetectionError: (Throwable) -> Unit,
        ) -> Unit
    )? = null,
    onLiveFaceCallbackReady: (((FaceCaptureFrame?) -> Unit) -> Unit)? = null,
    recordingClockMs: () -> Long = { SystemClock.elapsedRealtime() },
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    trimEvent: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainExecutor = remember(context) { context.mainExecutor }
    val captureBudget = remember(deviceTier) { LiveCaptureBudget.forTier(deviceTier) }

    val hasCameraHardware = hasCameraHardwareOverride ?: remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    val captureModeState = rememberSaveable(initialMode) { mutableStateOf(initialMode) }
    val actionModeState = rememberSaveable(initialActionMode) { mutableStateOf(initialActionMode) }
    val useFrontCameraState = rememberSaveable(initialMode) { mutableStateOf(initialMode == PoseCaptureMode.FACE) }
    val liveCameraActive = rememberSaveable { mutableStateOf(false) }
    val processingPhoto = remember { mutableStateOf(false) }
    val statusMessage = rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    val latestLiveLandmarks = remember { mutableStateOf<Map<BodyLandmarkType, BodyLandmark3D>>(emptyMap()) }
    val latestLiveFace = remember(liveFaceFrameOverride) { mutableStateOf(liveFaceFrameOverride) }
    val seamlessLoopState = rememberSaveable { mutableStateOf(true) }
    val isRecordingState = remember { mutableStateOf(false) }
    val recordedFrameCountState = remember { mutableIntStateOf(0) }
    val recordedElapsedSecState = remember { mutableFloatStateOf(0f) }
    val mocapRecorder = remember { MocapFrameRecorder() }

    val cameraDeniedText = UiText.StringResource(R.string.world_poser_capture_camera_denied)
    val cameraUnavailableText = UiText.StringResource(R.string.world_poser_capture_camera_unavailable)
    val detectionFailedText = UiText.StringResource(R.string.world_poser_capture_detection_failed)
    val noPoseText = UiText.StringResource(R.string.world_poser_capture_no_pose)
    val noFaceText = UiText.StringResource(R.string.world_poser_capture_no_face)
    val modelMissingText = UiText.StringResource(R.string.world_poser_capture_model_missing)
    val photoPickerUnavailableText = UiText.StringResource(R.string.picker_photo_unavailable)
    val recordTooShortText = UiText.StringResource(R.string.world_poser_capture_record_too_short)
    val recordLimitReachedText = UiText.StringResource(R.string.world_poser_capture_record_limit_reached)
    val lowMemoryPausedText = UiText.StringResource(R.string.world_poser_capture_paused_low_memory)

    val currentOnMocapClipCaptured by rememberUpdatedState(onMocapClipCaptured)
    val currentClockMs by rememberUpdatedState(recordingClockMs)

    val finishRecording: (Boolean) -> Unit = remember(mocapRecorder, recordTooShortText, recordLimitReachedText) {
        { hitLimit ->
            isRecordingState.value = false
            val result = mocapRecorder.stopAndProcess(
                options = MocapProcessOptions(
                    seamlessLoopBlend = seamlessLoopState.value,
                ),
            )
            recordedFrameCountState.intValue = 0
            recordedElapsedSecState.floatValue = 0f
            if (result.keyframes.size < 2 || result.animatedBoneCount == 0) {
                statusMessage.value = if (hitLimit) recordLimitReachedText else recordTooShortText
            } else {
                statusMessage.value = null
                currentOnMocapClipCaptured?.invoke(result)
            }
        }
    }

    LaunchedEffect(isRecordingState.value) {
        while (isRecordingState.value) {
            val elapsed = mocapRecorder.elapsedSec(currentClockMs())
            recordedElapsedSecState.floatValue = elapsed
            if (elapsed >= app.linkpoint.core.scene.BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC) {
                finishRecording(true)
                break
            }
            delay(100L)
        }
    }

    DisposableEffect(mocapRecorder) {
        onDispose {
            mocapRecorder.cancel()
        }
    }

    LaunchedEffect(trimEvent, lowMemoryPausedText, liveFaceFrameOverride) {
        val flow = trimEvent ?: return@LaunchedEffect
        flow.drop(1).collect { event ->
            if (event.tier.isAggressive) {
                if (isRecordingState.value) {
                    mocapRecorder.cancel()
                    isRecordingState.value = false
                    recordedFrameCountState.intValue = 0
                    recordedElapsedSecState.floatValue = 0f
                }
                if (liveCameraActive.value) {
                    liveCameraActive.value = false
                    latestLiveLandmarks.value = emptyMap()
                    latestLiveFace.value = liveFaceFrameOverride
                    statusMessage.value = lowMemoryPausedText
                }
            }
        }
    }

    val detectionErrorReporter = remember(detectionFailedText, mainExecutor) {
        ThrottledDetectionErrorReporter(
            fallbackMessage = detectionFailedText,
            formatError = { err ->
                err.toUserFacingErrorUiText(
                    fallbackResId = R.string.world_poser_capture_detection_failed,
                    logTag = "PoseCaptureDialog",
                )
            },
            onReport = { message ->
                mainExecutor.execute {
                    statusMessage.value = message
                }
            },
        )
    }

    val handleLiveLandmarks: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit = remember(mainExecutor, detectionErrorReporter, mocapRecorder) {
        { landmarks ->
            mainExecutor.execute {
                latestLiveLandmarks.value = landmarks
                if (landmarks.isNotEmpty()) {
                    detectionErrorReporter.reset()
                    statusMessage.value = null
                    if (isRecordingState.value && captureModeState.value == PoseCaptureMode.BODY) {
                        val nowMs = currentClockMs()
                        val keepGoing = mocapRecorder.recordBodyFrame(
                            landmarks = landmarks,
                            timestampMs = nowMs,
                            options = PoseRetargetOptions(mirrorCamera = useFrontCameraState.value),
                        )
                        recordedFrameCountState.intValue = mocapRecorder.frameCount
                        recordedElapsedSecState.floatValue = mocapRecorder.elapsedSec(nowMs)
                        if (!keepGoing) {
                            finishRecording(true)
                        }
                    }
                }
            }
        }
    }

    val handleLiveFace: (FaceCaptureFrame?) -> Unit = remember(mainExecutor, detectionErrorReporter, mocapRecorder) {
        { frame ->
            mainExecutor.execute {
                latestLiveFace.value = frame
                if (frame != null && frame.blendshapes.isNotEmpty()) {
                    detectionErrorReporter.reset()
                    statusMessage.value = null
                    if (isRecordingState.value && captureModeState.value == PoseCaptureMode.FACE) {
                        val nowMs = currentClockMs()
                        val keepGoing = mocapRecorder.recordFaceFrame(
                            frame = frame,
                            timestampMs = nowMs,
                            options = FaceRetargetOptions(mirrorCamera = useFrontCameraState.value),
                        )
                        recordedFrameCountState.intValue = mocapRecorder.frameCount
                        recordedElapsedSecState.floatValue = mocapRecorder.elapsedSec(nowMs)
                        if (!keepGoing) {
                            finishRecording(true)
                        }
                    }
                }
            }
        }
    }

    val handleDetectionError: (Throwable) -> Unit = remember(detectionErrorReporter) {
        { err -> detectionErrorReporter.report(err) }
    }

    if (onLiveCaptureCallbacksReady != null) {
        SideEffect {
            onLiveCaptureCallbacksReady(handleLiveLandmarks, handleDetectionError)
        }
    }
    if (onLiveFaceCallbackReady != null) {
        SideEffect {
            onLiveFaceCallbackReady(handleLiveFace)
        }
    }

    var localCameraPermissionRequested by remember { mutableStateOf(false) }
    val cameraPermissionRequester = rememberCameraPermissionRequester(
        reason = CameraPermissionReason.POSE_CAPTURE,
        hasRequestedPermission = {
            hasRequestedCameraPermission?.invoke() ?: localCameraPermissionRequested
        },
        markPermissionRequested = {
            localCameraPermissionRequested = true
            markCameraPermissionRequested?.invoke()
        },
        checkPermissionOverride = cameraPermissionGrantedOverride?.let { granted -> { granted } },
        onGranted = {
            statusMessage.value = null
            liveCameraActive.value = true
        },
        onDenied = {
            liveCameraActive.value = false
            statusMessage.value = cameraDeniedText
        },
    )

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        processingPhoto.value = true
        statusMessage.value = null
        val mode = captureModeState.value
        scope.launch {
            if (mode == PoseCaptureMode.FACE && onFaceCaptured != null) {
                val result = if (photoFaceDetector != null) {
                    photoFaceDetector(uri)
                } else {
                    FaceCaptureBridge.detectFaceFromUri(
                        context = context,
                        uri = uri,
                        maxEdgePx = captureBudget.maxPhotoEdgePx,
                    )
                }
                processingPhoto.value = false
                result.fold(
                    onSuccess = { frame ->
                        if (frame == null || frame.blendshapes.isEmpty()) {
                            statusMessage.value = noFaceText
                        } else {
                            onFaceCaptured(frame, false)
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        statusMessage.value = err.toUserFacingErrorUiText(
                            fallbackResId = R.string.world_poser_capture_no_face,
                            logTag = "PoseCaptureDialog",
                        )
                    },
                )
            } else {
                val result = if (photoPoseDetector != null) {
                    photoPoseDetector(uri)
                } else {
                    PoseCaptureBridge.detectPoseFromUri(
                        context = context,
                        uri = uri,
                        maxEdgePx = captureBudget.maxPhotoEdgePx,
                    )
                }
                processingPhoto.value = false
                result.fold(
                    onSuccess = { landmarks ->
                        if (landmarks.isEmpty()) {
                            statusMessage.value = noPoseText
                        } else {
                            onLandmarksCaptured(landmarks, false)
                        }
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        statusMessage.value = if (err.isPoseModelUnavailable()) {
                            modelMissingText
                        } else {
                            err.toUserFacingErrorUiText(
                                fallbackResId = R.string.world_poser_capture_no_pose,
                                logTag = "PoseCaptureDialog",
                            )
                        }
                    },
                )
            }
        }
    }

    val captureMode = captureModeState.value
    val actionMode = actionModeState.value
    val useFrontCamera = useFrontCameraState.value
    val mirrorCamera = useFrontCamera
    val isLive = liveCameraActive.value
    val isProcessing = processingPhoto.value
    val isRecording = isRecordingState.value
    val currentStatus = statusMessage.value?.asString()
    val liveLandmarks = latestLiveLandmarks.value
    val liveFace = latestLiveFace.value
    val canRecordClip = onMocapClipCaptured != null
    val canCaptureLiveFrame = when (captureMode) {
        PoseCaptureMode.BODY -> liveLandmarks.isNotEmpty()
        PoseCaptureMode.FACE -> liveFace != null && liveFace.blendshapes.isNotEmpty() && onFaceCaptured != null
    }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val performDismiss: () -> Unit = {
        showDiscardConfirm = false
        mocapRecorder.cancel()
        isRecordingState.value = false
        onDismiss()
    }
    val requestDismiss: () -> Unit = {
        when {
            isProcessing -> Unit
            isRecording -> showDiscardConfirm = true
            else -> performDismiss()
        }
    }

    ThemedDialog(
        title = stringResource(R.string.world_poser_capture_dialog_title),
        onDismissRequest = requestDismiss,
        canDismiss = !isRecording && !isProcessing,
        onDismissBlocked = if (isRecording) {
            { showDiscardConfirm = true }
        } else {
            null
        },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        confirmButton = {
            if (isLive) {
                if (actionMode == PoseCaptureActionMode.RECORD && canRecordClip) {
                    ThemedButton(
                        onClick = {
                            if (isRecording) {
                                finishRecording(false)
                            } else {
                                statusMessage.value = null
                                val nowMs = currentClockMs()
                                mocapRecorder.start(
                                    basePose = basePoseForRecording,
                                    startTimestampMs = nowMs,
                                )
                                isRecordingState.value = true
                                recordedFrameCountState.intValue = 0
                                recordedElapsedSecState.floatValue = 0f
                                // Seed first frame immediately if live tracking is already locked.
                                if (captureMode == PoseCaptureMode.BODY && liveLandmarks.isNotEmpty()) {
                                    val _ = mocapRecorder.recordBodyFrame(
                                        landmarks = liveLandmarks,
                                        timestampMs = nowMs,
                                        options = PoseRetargetOptions(mirrorCamera = mirrorCamera),
                                    )
                                    recordedFrameCountState.intValue = mocapRecorder.frameCount
                                } else if (captureMode == PoseCaptureMode.FACE && liveFace != null && liveFace.blendshapes.isNotEmpty()) {
                                    val _ = mocapRecorder.recordFaceFrame(
                                        frame = liveFace,
                                        timestampMs = nowMs,
                                        options = FaceRetargetOptions(mirrorCamera = mirrorCamera),
                                    )
                                    recordedFrameCountState.intValue = mocapRecorder.frameCount
                                }
                            }
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag(if (isRecording) "poser_capture_record_stop_button" else "poser_capture_record_start_button"),
                    ) {
                        Icon(
                            imageVector = if (isRecording) LinkpointIcons.Media.Stop else LinkpointIcons.Media.RecordDot,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (isRecording) {
                                    R.string.world_poser_capture_record_stop
                                } else {
                                    R.string.world_poser_capture_record_start
                                },
                            ),
                        )
                    }
                } else {
                    ThemedButton(
                        onClick = {
                            when (captureMode) {
                                PoseCaptureMode.BODY -> {
                                    if (liveLandmarks.isEmpty()) {
                                        statusMessage.value = noPoseText
                                    } else {
                                        onLandmarksCaptured(liveLandmarks, mirrorCamera)
                                    }
                                }

                                PoseCaptureMode.FACE -> {
                                    if (liveFace == null || liveFace.blendshapes.isEmpty() || onFaceCaptured == null) {
                                        statusMessage.value = noFaceText
                                    } else {
                                        onFaceCaptured(liveFace, mirrorCamera)
                                    }
                                }
                            }
                        },
                        enabled = canCaptureLiveFrame,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("poser_capture_frame_button"),
                    ) {
                        Text(stringResource(R.string.world_poser_capture_frame_action))
                    }
                }
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = requestDismiss,
                enabled = !isProcessing,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("poser_capture_cancel_button"),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val useTwoPane = twoColumn && isLive
        val previewScrollState = rememberScrollState()
        val controlsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("poser_capture_dialog_body"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            MovableTwoPaneContainer(
                useTwoPane = useTwoPane,
                layoutKey = Pair(useTwoPane, isUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(previewScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(1f)
                        .verticalScroll(controlsScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                verticalArrangement = if (isLive) Arrangement.spacedBy(density.listSpacing) else Arrangement.Top,
                primaryContent = { paneModifier ->
                    if (isLive) {
                        Box(modifier = paneModifier.testTag("poser_capture_preview_pane")) {
                            if (liveCameraPreviewOverride != null) {
                                liveCameraPreviewOverride(captureMode, useFrontCamera)
                            } else {
                                key(captureMode, useFrontCamera, deviceTier) {
                                    LiveCameraCapturePreview(
                                        captureMode = captureMode,
                                        useFrontCamera = useFrontCamera,
                                        onLandmarksDetected = handleLiveLandmarks,
                                        onFaceDetected = handleLiveFace,
                                        onDetectionError = handleDetectionError,
                                        onCameraError = { err ->
                                            liveCameraActive.value = false
                                            mocapRecorder.cancel()
                                            isRecordingState.value = false
                                            statusMessage.value = if (err.isPoseModelUnavailable()) {
                                                modelMissingText
                                            } else {
                                                err.toUserFacingErrorUiText(
                                                    fallbackResId = R.string.world_poser_capture_camera_unavailable,
                                                    logTag = "PoseCaptureDialog",
                                                )
                                            }
                                        },
                                        deviceTier = deviceTier,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 260.dp)
                                            .testTag("poser_capture_camera_preview"),
                                    )
                                }
                            }
                            if (captureMode == PoseCaptureMode.BODY && liveLandmarks.isNotEmpty()) {
                                LiveSkeletonOverlay(
                                    landmarks = liveLandmarks,
                                    mirrorX = mirrorCamera,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 260.dp)
                                        .testTag("poser_capture_skeleton_overlay"),
                                )
                            }
                        }
                    }
                },
                secondaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("poser_capture_controls_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.world_poser_capture_dialog_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        CaptureModeAndCameraRow(
                            captureMode = captureMode,
                            showFaceMode = onFaceCaptured != null,
                            useFrontCamera = useFrontCamera,
                            onSelectMode = { nextMode ->
                                if (isRecording) {
                                    mocapRecorder.cancel()
                                    isRecordingState.value = false
                                }
                                captureModeState.value = nextMode
                                useFrontCameraState.value = (nextMode == PoseCaptureMode.FACE)
                                statusMessage.value = null
                                latestLiveLandmarks.value = emptyMap()
                                latestLiveFace.value = liveFaceFrameOverride
                            },
                            onToggleCamera = {
                                if (!isRecording) {
                                    useFrontCameraState.value = !useFrontCameraState.value
                                }
                            },
                        )

                        if (canRecordClip) {
                            ThemedFlowActionRow(
                                modifier = Modifier.selectableGroup(),
                                horizontalSpacing = density.listSpacing,
                                verticalSpacing = 6.dp,
                            ) {
                                ThemedChip(
                                    selected = actionMode == PoseCaptureActionMode.SNAPSHOT,
                                    onClick = {
                                        if (isRecording) {
                                            mocapRecorder.cancel()
                                            isRecordingState.value = false
                                        }
                                        actionModeState.value = PoseCaptureActionMode.SNAPSHOT
                                    },
                                    label = { Text(stringResource(R.string.world_poser_capture_action_snapshot)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("poser_capture_action_snapshot"),
                                )
                                ThemedChip(
                                    selected = actionMode == PoseCaptureActionMode.RECORD,
                                    onClick = { actionModeState.value = PoseCaptureActionMode.RECORD },
                                    label = { Text(stringResource(R.string.world_poser_capture_action_record)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("poser_capture_action_record"),
                                )
                            }
                        }

                        if (isLive) {
                            if (actionMode == PoseCaptureActionMode.RECORD && canRecordClip) {
                                ThemedAdaptiveKeyValueRow(
                                    modifier = Modifier.testTag("poser_capture_record_status_row"),
                                    labelWeight = 0.5f,
                                    valueWeight = 0.5f,
                                    rowVerticalAlignment = Alignment.CenterVertically,
                                    label = { labelModifier ->
                                        Text(
                                            text = stringResource(
                                                R.string.world_poser_capture_record_timer,
                                                LocaleFormatters.formatDecimal(recordedElapsedSecState.floatValue, decimals = 1),
                                            ),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                            modifier = labelModifier.testTag("poser_capture_record_timer"),
                                        )
                                    },
                                    value = { valueModifier ->
                                        Text(
                                            text = pluralStringResource(
                                                R.plurals.world_poser_capture_record_frames,
                                                recordedFrameCountState.intValue,
                                                recordedFrameCountState.intValue,
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = valueModifier.testTag("poser_capture_record_frames"),
                                        )
                                    },
                                )
                                ThemedSwitchRow(
                                    title = stringResource(R.string.world_poser_capture_record_seamless_loop),
                                    summary = stringResource(R.string.world_poser_capture_record_seamless_loop_summary),
                                    checked = seamlessLoopState.value,
                                    onCheckedChange = { seamlessLoopState.value = it },
                                    modifier = Modifier.testTag("poser_capture_record_seamless_switch"),
                                )
                            }
                            LiveCaptureHintText(
                                captureMode = captureMode,
                                liveLandmarksCount = liveLandmarks.size,
                                liveFace = liveFace,
                            )
                        }

                        if (isProcessing) {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Inline,
                                size = 18.dp,
                                label = stringResource(
                                    if (captureMode == PoseCaptureMode.FACE) {
                                        R.string.world_poser_capture_face_processing
                                    } else {
                                        R.string.world_poser_capture_processing
                                    },
                                ),
                                labelStyle = MaterialTheme.typography.bodySmall,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                contentPadding = PaddingValues(),
                                modifier = Modifier.testTag("poser_capture_processing_indicator"),
                            )
                        }

                        currentStatus?.let { msg ->
                            ThemedInlineStatusBanner(
                                message = msg,
                                tone = StatusBadgeTone.ERROR,
                                textStyle = MaterialTheme.typography.bodySmall,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("poser_capture_status_message"),
                            )
                        }

                        PoseCaptureSourceActionButtons(
                            isLive = isLive,
                            isProcessing = isProcessing,
                            onLiveCameraClick = {
                                if (!hasCameraHardware) {
                                    statusMessage.value = cameraUnavailableText
                                } else {
                                    cameraPermissionRequester.request()
                                }
                            },
                            onPickPhotoClick = {
                                liveCameraActive.value = false
                                val _ = photoPickerLauncher.safeLaunch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                ) {
                                    statusMessage.value = photoPickerUnavailableText
                                }
                            },
                        )
                    }
                },
            )
        }
    }

    if (showDiscardConfirm && isRecording) {
        ConfirmDiscardChangesDialog(
            onDiscard = performDismiss,
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "poser_capture_discard_confirm",
            keepEditingTestTag = "poser_capture_discard_keep_editing",
        )
    }
}

@Composable
private fun PoseCaptureSourceActionButtons(
    isLive: Boolean,
    isProcessing: Boolean,
    onLiveCameraClick: () -> Unit,
    onPickPhotoClick: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = density.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = onLiveCameraClick,
            enabled = !isProcessing,
            variant = if (isLive) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.PRIMARY,
            selected = isLive,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_capture_live_camera_button"),
        ) {
            Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(density.compactSpacing))
            Text(stringResource(R.string.world_poser_capture_camera_live))
        }
        ThemedButton(
            onClick = onPickPhotoClick,
            enabled = !isProcessing,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_capture_pick_photo_button"),
        ) {
            Icon(LinkpointIcons.Media.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(density.compactSpacing))
            Text(stringResource(R.string.world_poser_capture_pick_photo))
        }
    }
}

@Composable
private fun CaptureModeAndCameraRow(
    captureMode: PoseCaptureMode,
    showFaceMode: Boolean,
    useFrontCamera: Boolean,
    onSelectMode: (PoseCaptureMode) -> Unit,
    onToggleCamera: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedFlowActionRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = density.listSpacing,
        verticalSpacing = 6.dp,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (showFaceMode) {
            ThemedFlowActionRow(
                modifier = Modifier.selectableGroup(),
                horizontalSpacing = density.listSpacing,
                verticalSpacing = 6.dp,
                itemVerticalAlignment = Alignment.CenterVertically,
                fillMaxWidth = false,
            ) {
                ThemedChip(
                    selected = captureMode == PoseCaptureMode.BODY,
                    onClick = { onSelectMode(PoseCaptureMode.BODY) },
                    label = { Text(stringResource(R.string.world_poser_capture_mode_body)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_capture_mode_body"),
                )
                ThemedChip(
                    selected = captureMode == PoseCaptureMode.FACE,
                    onClick = { onSelectMode(PoseCaptureMode.FACE) },
                    label = { Text(stringResource(R.string.world_poser_capture_mode_face)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_capture_mode_face"),
                )
            }
        }
        ThemedButton(
            onClick = onToggleCamera,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("poser_capture_camera_switch_button"),
        ) {
            Icon(LinkpointIcons.Media.CameraSwitch, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(
                stringResource(
                    if (useFrontCamera) {
                        R.string.world_poser_capture_camera_front
                    } else {
                        R.string.world_poser_capture_camera_back
                    },
                ),
            )
        }
    }
}

@Composable
private fun LiveCaptureHintText(
    captureMode: PoseCaptureMode,
    liveLandmarksCount: Int,
    liveFace: FaceCaptureFrame?,
) {
    val activeFaceCount = liveFace?.blendshapes?.count { (k, v) -> k != "_neutral" && v >= 0.05f } ?: 0
    val detectedCount = when (captureMode) {
        PoseCaptureMode.BODY -> liveLandmarksCount
        PoseCaptureMode.FACE -> activeFaceCount
    }
    val detectionState = resolvePoseCaptureLandmarkDetectionState(detectedCount)
    val latchedCount = remember(captureMode, detectionState) { detectedCount }
    val bodyHintText = stringResource(R.string.world_poser_capture_camera_hint)
    val faceHintText = stringResource(R.string.world_poser_capture_face_hint)
    val text = when (captureMode) {
        PoseCaptureMode.BODY -> {
            if (liveLandmarksCount > 0) {
                pluralStringResource(
                    R.plurals.world_poser_capture_landmarks_detected,
                    liveLandmarksCount,
                    liveLandmarksCount,
                    bodyHintText,
                )
            } else {
                bodyHintText
            }
        }

        PoseCaptureMode.FACE -> {
            if (activeFaceCount > 0) {
                pluralStringResource(
                    R.plurals.world_poser_capture_blendshapes_detected,
                    activeFaceCount,
                    activeFaceCount,
                    faceHintText,
                )
            } else {
                faceHintText
            }
        }
    }
    val announcement = when (captureMode) {
        PoseCaptureMode.BODY -> when (detectionState) {
            PoseCaptureLandmarkDetectionState.DETECTED -> pluralStringResource(
                R.plurals.world_poser_capture_landmarks_detected,
                latchedCount,
                latchedCount,
                bodyHintText,
            )

            PoseCaptureLandmarkDetectionState.NONE -> bodyHintText
        }

        PoseCaptureMode.FACE -> when (detectionState) {
            PoseCaptureLandmarkDetectionState.DETECTED -> pluralStringResource(
                R.plurals.world_poser_capture_blendshapes_detected,
                latchedCount,
                latchedCount,
                faceHintText,
            )

            PoseCaptureLandmarkDetectionState.NONE -> faceHintText
        }
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .testTag("poser_capture_landmark_status")
            .clearAndSetSemantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = announcement
            },
    )
}

internal val LIVE_CAPTURE_ANALYSIS_TARGET_SIZE = LiveCaptureBudget.STANDARD.analysisTargetSize

internal fun createLiveCaptureImageAnalysis(
    targetSize: Size = LIVE_CAPTURE_ANALYSIS_TARGET_SIZE,
): ImageAnalysis {
    val resolutionSelector = ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(
                targetSize,
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
            ),
        )
        .build()
    return ImageAnalysis.Builder()
        .setResolutionSelector(resolutionSelector)
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()
}

internal interface PoseCaptureCameraProvider {
    fun hasCamera(cameraSelector: CameraSelector): Boolean
    fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        preview: Preview,
        analysis: ImageAnalysis,
    )
    fun unbind(vararg useCases: UseCase)
}

internal fun interface PoseCaptureCameraProviderLoader {
    fun load(
        context: Context,
        executor: Executor,
        onReady: (() -> PoseCaptureCameraProvider) -> Unit,
    )
}

internal interface PoseCaptureFrameAnalyzer : AutoCloseable {
    fun analyze(imageProxy: ImageProxy)
}

internal typealias PoseCaptureCameraSessionBinder = (
    previewView: PreviewView,
    captureMode: PoseCaptureMode,
    useFrontCamera: Boolean,
    lifecycleOwner: LifecycleOwner,
    onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
    onFaceDetected: (FaceCaptureFrame?) -> Unit,
    onDetectionError: (Throwable) -> Unit,
    onCameraError: (Throwable) -> Unit,
) -> () -> Unit

private fun PoseCaptureCameraProviderLoader.toCameraXProviderLoader(): CameraXProviderLoader = CameraXProviderLoader { context, executor, onReady ->
    load(context, executor) { getProvider ->
        onReady {
            val delegate = getProvider()
            object : CameraXProvider {
                override fun hasCamera(cameraSelector: CameraSelector): Boolean = delegate.hasCamera(cameraSelector)

                override fun bindToLifecycle(
                    lifecycleOwner: LifecycleOwner,
                    cameraSelector: CameraSelector,
                    vararg useCases: UseCase,
                ): Camera? {
                    val preview = useCases.filterIsInstance<Preview>().single()
                    val analysis = useCases.filterIsInstance<ImageAnalysis>().single()
                    delegate.bindToLifecycle(lifecycleOwner, cameraSelector, preview, analysis)
                    return null
                }

                override fun unbind(vararg useCases: UseCase) {
                    delegate.unbind(*useCases)
                }

                override fun unbindAll() = Unit
            }
        }
    }
}

private fun Throwable.isPoseModelUnavailable(): Boolean = this is PoseModelUnavailableException || cause is PoseModelUnavailableException

private fun defaultPoseCaptureFrameAnalyzer(
    context: Context,
    captureMode: PoseCaptureMode,
    onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
    onFaceDetected: (FaceCaptureFrame?) -> Unit,
    onDetectionError: (Throwable) -> Unit,
): Result<PoseCaptureFrameAnalyzer> = when (captureMode) {
    PoseCaptureMode.BODY -> PoseCaptureBridge.createStreamLandmarker(context = context).map { poseLandmarker ->
        val frameBuffer = FaceCaptureBridge.ReusableFrameBitmapBuffer()
        object : PoseCaptureFrameAnalyzer {
            override fun analyze(imageProxy: ImageProxy) {
                PoseCaptureBridge.processImageProxy(
                    landmarker = poseLandmarker,
                    imageProxy = imageProxy,
                    onLandmarks = onLandmarksDetected,
                    onError = onDetectionError,
                    frameBuffer = frameBuffer,
                )
            }

            override fun close() {
                frameBuffer.close()
                poseLandmarker.close()
            }
        }
    }

    PoseCaptureMode.FACE -> FaceCaptureBridge.createStreamLandmarker(context = context).map { faceLandmarker ->
        val frameBuffer = FaceCaptureBridge.ReusableFrameBitmapBuffer()
        object : PoseCaptureFrameAnalyzer {
            override fun analyze(imageProxy: ImageProxy) {
                FaceCaptureBridge.processImageProxy(
                    landmarker = faceLandmarker,
                    imageProxy = imageProxy,
                    onFrame = onFaceDetected,
                    onError = onDetectionError,
                    frameBuffer = frameBuffer,
                )
            }

            override fun close() {
                frameBuffer.close()
                faceLandmarker.close()
            }
        }
    }
}

internal fun defaultPoseCaptureCameraSessionBinder(
    previewView: PreviewView,
    captureMode: PoseCaptureMode,
    useFrontCamera: Boolean,
    lifecycleOwner: LifecycleOwner,
    onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
    onFaceDetected: (FaceCaptureFrame?) -> Unit,
    onDetectionError: (Throwable) -> Unit,
    onCameraError: (Throwable) -> Unit,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    clockMs: () -> Long = SystemClock::elapsedRealtime,
    providerLoader: PoseCaptureCameraProviderLoader? = null,
    frameAnalyzerFactory: (
        context: Context,
        captureMode: PoseCaptureMode,
        onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
        onFaceDetected: (FaceCaptureFrame?) -> Unit,
        onDetectionError: (Throwable) -> Unit,
    ) -> Result<PoseCaptureFrameAnalyzer> = ::defaultPoseCaptureFrameAnalyzer,
    mainExecutorProvider: (Context) -> Executor = Context::getMainExecutor,
    analysisExecutorFactory: () -> ExecutorService = { Executors.newSingleThreadExecutor() },
    imageAnalysisFactory: ((Executor, ImageAnalysis.Analyzer) -> ImageAnalysis)? = null,
): () -> Unit {
    val ctx = previewView.context
    val captureBudget = LiveCaptureBudget.forTier(deviceTier)
    val minFrameIntervalMs = captureBudget.minFrameIntervalMs
    val lastAnalyzedFrameMs = AtomicLong(Long.MIN_VALUE)
    val disposed = AtomicBoolean(false)
    val analysisExecutor = analysisExecutorFactory()
    val analyzerResult = frameAnalyzerFactory(
        ctx,
        captureMode,
        { landmarks ->
            if (!disposed.get()) onLandmarksDetected(landmarks)
        },
        { frame ->
            if (!disposed.get()) onFaceDetected(frame)
        },
        { err ->
            if (!disposed.get()) onDetectionError(err)
        },
    )
    val frameAnalyzer = analyzerResult.getOrNull()
    if (frameAnalyzer == null) {
        analysisExecutor.shutdown()
        analyzerResult.exceptionOrNull()?.let { err ->
            if (!disposed.get()) onCameraError(err)
        }
        return {
            disposed.set(true)
        }
    }

    val resolvedLoader = providerLoader?.toCameraXProviderLoader() ?: defaultCameraXProviderLoader
    return bindCameraXSession(
        context = ctx,
        lifecycleOwner = lifecycleOwner,
        useFrontCamera = useFrontCamera,
        unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
        fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
        disposed = disposed,
        providerLoader = resolvedLoader,
        mainExecutor = mainExecutorProvider(ctx),
        buildUseCases = { isDisposed ->
            val preview = Preview.Builder().build().apply {
                surfaceProvider = previewView.surfaceProvider
            }
            val wrappedAnalyzer = ImageAnalysis.Analyzer { imageProxy ->
                if (isDisposed()) {
                    imageProxy.close()
                    return@Analyzer
                }
                val nowMs = clockMs()
                val prevMs = lastAnalyzedFrameMs.get()
                if (prevMs != Long.MIN_VALUE && (nowMs - prevMs) < minFrameIntervalMs) {
                    imageProxy.close()
                    return@Analyzer
                }
                lastAnalyzedFrameMs.set(nowMs)
                frameAnalyzer.analyze(imageProxy)
            }
            val analysis = if (imageAnalysisFactory != null) {
                imageAnalysisFactory(analysisExecutor, wrappedAnalyzer)
            } else {
                createLiveCaptureImageAnalysis(
                    targetSize = captureBudget.analysisTargetSize,
                ).apply {
                    setAnalyzer(analysisExecutor, wrappedAnalyzer)
                }
            }
            listOf(preview, analysis)
        },
        onError = onCameraError,
        onBeforeUnbind = { useCases ->
            useCases.filterIsInstance<ImageAnalysis>().forEach(ImageAnalysis::clearAnalyzer)
        },
        onDispose = {
            val _ = runCatching { frameAnalyzer.close() }
            analysisExecutor.shutdown()
        },
    )
}

@Composable
internal fun LiveCameraCapturePreview(
    captureMode: PoseCaptureMode,
    useFrontCamera: Boolean,
    onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
    onFaceDetected: (FaceCaptureFrame?) -> Unit,
    onDetectionError: (Throwable) -> Unit,
    onCameraError: (Throwable) -> Unit,
    modifier: Modifier = Modifier,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    cameraSessionBinder: PoseCaptureCameraSessionBinder? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnLandmarksDetected by rememberUpdatedState(onLandmarksDetected)
    val currentOnFaceDetected by rememberUpdatedState(onFaceDetected)
    val currentOnDetectionError by rememberUpdatedState(onDetectionError)
    val currentOnCameraError by rememberUpdatedState(onCameraError)
    val resolvedBinder: PoseCaptureCameraSessionBinder = cameraSessionBinder ?: remember(deviceTier) {
        {
                previewView,
                activeMode,
                frontCamera,
                owner,
                onLandmarks,
                onFace,
                onDetectErr,
                onCamErr,
            ->
            defaultPoseCaptureCameraSessionBinder(
                previewView = previewView,
                captureMode = activeMode,
                useFrontCamera = frontCamera,
                lifecycleOwner = owner,
                onLandmarksDetected = onLandmarks,
                onFaceDetected = onFace,
                onDetectionError = onDetectErr,
                onCameraError = onCamErr,
                deviceTier = deviceTier,
            )
        }
    }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val activePreviewView = previewView

    DisposableEffect(activePreviewView, captureMode, useFrontCamera, lifecycleOwner, resolvedBinder) {
        if (activePreviewView == null) {
            onDispose {}
        } else {
            val disposeBinding = resolvedBinder(
                activePreviewView,
                captureMode,
                useFrontCamera,
                lifecycleOwner,
                { landmarks -> currentOnLandmarksDetected(landmarks) },
                { frame -> currentOnFaceDetected(frame) },
                { err -> currentOnDetectionError(err) },
                { err -> currentOnCameraError(err) },
            )
            onDispose {
                disposeBinding()
            }
        }
    }

    Box(modifier = modifier) {
        DialogCameraPreview(
            onPreviewViewCreated = { pv -> previewView = pv },
            onPreviewViewReleased = { releasedView ->
                if (previewView === releasedView) {
                    previewView = null
                }
            },
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 260.dp),
        )
    }
}

private val SKELETON_OVERLAY_EDGES: List<Pair<BodyLandmarkType, BodyLandmarkType>> = listOf(
    BodyLandmarkType.LEFT_SHOULDER to BodyLandmarkType.RIGHT_SHOULDER,
    BodyLandmarkType.LEFT_SHOULDER to BodyLandmarkType.LEFT_ELBOW,
    BodyLandmarkType.LEFT_ELBOW to BodyLandmarkType.LEFT_WRIST,
    BodyLandmarkType.RIGHT_SHOULDER to BodyLandmarkType.RIGHT_ELBOW,
    BodyLandmarkType.RIGHT_ELBOW to BodyLandmarkType.RIGHT_WRIST,
    BodyLandmarkType.LEFT_SHOULDER to BodyLandmarkType.LEFT_HIP,
    BodyLandmarkType.RIGHT_SHOULDER to BodyLandmarkType.RIGHT_HIP,
    BodyLandmarkType.LEFT_HIP to BodyLandmarkType.RIGHT_HIP,
    BodyLandmarkType.LEFT_HIP to BodyLandmarkType.LEFT_KNEE,
    BodyLandmarkType.LEFT_KNEE to BodyLandmarkType.LEFT_ANKLE,
    BodyLandmarkType.RIGHT_HIP to BodyLandmarkType.RIGHT_KNEE,
    BodyLandmarkType.RIGHT_KNEE to BodyLandmarkType.RIGHT_ANKLE,
)

@Composable
private fun LiveSkeletonOverlay(
    landmarks: Map<BodyLandmarkType, BodyLandmark3D>,
    mirrorX: Boolean,
    modifier: Modifier = Modifier,
) {
    val lineColor = MaterialTheme.colorScheme.secondary
    val jointColor = MaterialTheme.colorScheme.primary
    Canvas(modifier = modifier.fillMaxSize()) {
        val visible = landmarks.values.filter { it.visibility >= 0.35f }
        if (visible.isEmpty()) return@Canvas
        val minX = visible.minOf { it.x }
        val maxX = visible.maxOf { it.x }
        val minY = visible.minOf { it.y }
        val maxY = visible.maxOf { it.y }
        val spanX = (maxX - minX).coerceAtLeast(1e-3f)
        val spanY = (maxY - minY).coerceAtLeast(1e-3f)
        val pad = 24f
        val drawW = (size.width - pad * 2f).coerceAtLeast(1f)
        val drawH = (size.height - pad * 2f).coerceAtLeast(1f)

        fun toOffset(lm: BodyLandmark3D): Offset {
            val nx = ((lm.x - minX) / spanX).coerceIn(0f, 1f)
            val ny = ((lm.y - minY) / spanY).coerceIn(0f, 1f)
            val px = pad + (if (mirrorX) 1f - nx else nx) * drawW
            val py = pad + ny * drawH
            return Offset(px, py)
        }

        for ((aType, bType) in SKELETON_OVERLAY_EDGES) {
            val a = landmarks[aType]?.takeIf { it.visibility >= 0.35f } ?: continue
            val b = landmarks[bType]?.takeIf { it.visibility >= 0.35f } ?: continue
            drawLine(
                color = lineColor,
                start = toOffset(a),
                end = toOffset(b),
                strokeWidth = 3f,
            )
        }
        for (lm in visible) {
            drawCircle(
                color = jointColor,
                radius = 5f,
                center = toOffset(lm),
            )
        }
    }
}
