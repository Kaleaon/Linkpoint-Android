package app.linkpoint.viewer.ui.poser

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.scene.BodyLandmark3D
import app.linkpoint.core.scene.BodyLandmarkType
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.safeLaunch
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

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
 * Dialog for capturing an on-device 3D body pose from either Live Camera (CameraX + ML Kit)
 * or a zero-permission picked photo (`ActivityResultContracts.PickVisualMedia`).
 *
 * When `CAMERA` permission is declined or no camera hardware is present, the dialog remains
 * fully usable with the Pick Photo workflow without crashing.
 */
@Composable
fun PoseCaptureDialog(
    onLandmarksCaptured: (landmarks: Map<BodyLandmarkType, BodyLandmark3D>, mirrorCamera: Boolean) -> Unit,
    onDismiss: () -> Unit,
    hasCameraHardwareOverride: Boolean? = null,
    cameraPermissionGrantedOverride: Boolean? = null,
    photoPoseDetector: (suspend (Uri) -> Result<Map<BodyLandmarkType, BodyLandmark3D>>)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val hasCameraHardware = hasCameraHardwareOverride ?: remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    val liveCameraActive = remember { mutableStateOf(false) }
    val processingPhoto = remember { mutableStateOf(false) }
    val statusMessage = remember { mutableStateOf<String?>(null) }
    val latestLiveLandmarks = remember { mutableStateOf<Map<BodyLandmarkType, BodyLandmark3D>>(emptyMap()) }

    val cameraDeniedText = stringResource(R.string.world_poser_capture_camera_denied)
    val cameraUnavailableText = stringResource(R.string.world_poser_capture_camera_unavailable)
    val noPoseText = stringResource(R.string.world_poser_capture_no_pose)
    val photoPickerUnavailableText = stringResource(R.string.picker_photo_unavailable)

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            statusMessage.value = null
            liveCameraActive.value = true
        } else {
            liveCameraActive.value = false
            statusMessage.value = cameraDeniedText
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        processingPhoto.value = true
        statusMessage.value = null
        scope.launch {
            val result = if (photoPoseDetector != null) {
                photoPoseDetector(uri)
            } else {
                PoseCaptureBridge.detectPoseFromUri(context, uri)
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
                    statusMessage.value = err.message ?: noPoseText
                },
            )
        }
    }

    val isLive = liveCameraActive.value
    val isProcessing = processingPhoto.value
    val currentStatus = statusMessage.value
    val liveLandmarks = latestLiveLandmarks.value

    ThemedDialog(
        title = stringResource(R.string.world_poser_capture_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            if (isLive) {
                ThemedButton(
                    onClick = {
                        if (liveLandmarks.isEmpty()) {
                            statusMessage.value = noPoseText
                        } else {
                            onLandmarksCaptured(liveLandmarks, false)
                        }
                    },
                    enabled = liveLandmarks.isNotEmpty(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("poser_capture_frame_button"),
                ) {
                    Text(stringResource(R.string.world_poser_capture_frame_action))
                }
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("poser_capture_cancel_button"),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("poser_capture_dialog_body"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(R.string.world_poser_capture_dialog_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isLive) {
                LiveCameraPosePreview(
                    onLandmarksDetected = { latestLiveLandmarks.value = it },
                    onCameraError = { err ->
                        liveCameraActive.value = false
                        statusMessage.value = err.message ?: cameraUnavailableText
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp)
                        .testTag("poser_capture_camera_preview"),
                )
                val cameraHintText = stringResource(R.string.world_poser_capture_camera_hint)
                val landmarkVisualText = if (liveLandmarks.isNotEmpty()) {
                    pluralStringResource(
                        R.plurals.world_poser_capture_landmarks_detected,
                        liveLandmarks.size,
                        liveLandmarks.size,
                        cameraHintText,
                    )
                } else {
                    cameraHintText
                }
                val detectionState = resolvePoseCaptureLandmarkDetectionState(liveLandmarks.size)
                val latchedLandmarkCount = remember(detectionState) { liveLandmarks.size }
                val landmarkAnnouncement = when (detectionState) {
                    PoseCaptureLandmarkDetectionState.DETECTED -> pluralStringResource(
                        R.plurals.world_poser_capture_landmarks_detected,
                        latchedLandmarkCount,
                        latchedLandmarkCount,
                        cameraHintText,
                    )

                    PoseCaptureLandmarkDetectionState.NONE -> cameraHintText
                }
                Text(
                    text = landmarkVisualText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .testTag("poser_capture_landmark_status")
                        .clearAndSetSemantics {
                            liveRegion = LiveRegionMode.Polite
                            contentDescription = landmarkAnnouncement
                        },
                )
            }

            if (isProcessing) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 18.dp,
                    label = stringResource(R.string.world_poser_capture_processing),
                    labelStyle = MaterialTheme.typography.bodySmall,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.testTag("poser_capture_processing_indicator"),
                )
            }

            currentStatus?.let { msg ->
                ThemedInlineStatusText(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("poser_capture_status_message"),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedButton(
                    onClick = {
                        if (!hasCameraHardware) {
                            statusMessage.value = cameraUnavailableText
                        } else {
                            val granted = cameraPermissionGrantedOverride ?: (
                                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                    PackageManager.PERMISSION_GRANTED
                                )
                            if (granted) {
                                statusMessage.value = null
                                liveCameraActive.value = true
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                    },
                    enabled = !isProcessing,
                    variant = if (isLive) ThemedButtonVariant.OUTLINED else ThemedButtonVariant.PRIMARY,
                    selected = isLive,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_capture_live_camera_button"),
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_poser_capture_camera_live))
                }
                ThemedButton(
                    onClick = {
                        liveCameraActive.value = false
                        val _ = photoPickerLauncher.safeLaunch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        ) {
                            statusMessage.value = photoPickerUnavailableText
                        }
                    },
                    enabled = !isProcessing,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("poser_capture_pick_photo_button"),
                ) {
                    Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_poser_capture_pick_photo))
                }
            }
        }
    }
}

@Composable
private fun LiveCameraPosePreview(
    onLandmarksDetected: (Map<BodyLandmarkType, BodyLandmark3D>) -> Unit,
    onCameraError: (Throwable) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val detector = remember { PoseCaptureBridge.createStreamDetector() }

    DisposableEffect(Unit) {
        onDispose {
            val _ = runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }
            detector.close()
            analysisExecutor.shutdown()
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            factory = { ctx ->
                val previewView = PreviewView(ctx)
                val providerFuture = ProcessCameraProvider.getInstance(ctx)
                providerFuture.addListener(
                    {
                        runCatching {
                            val cameraProvider = providerFuture.get()
                            val preview = Preview.Builder().build().apply {
                                surfaceProvider = previewView.surfaceProvider
                            }
                            val analysis = ImageAnalysis.Builder()
                                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                                .build()
                                .apply {
                                    setAnalyzer(analysisExecutor) { imageProxy ->
                                        PoseCaptureBridge.processImageProxy(
                                            detector = detector,
                                            imageProxy = imageProxy,
                                            onLandmarks = onLandmarksDetected,
                                            onError = {},
                                        )
                                    }
                                }
                            cameraProvider.unbindAll()
                            val selector = if (cameraProvider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                                CameraSelector.DEFAULT_BACK_CAMERA
                            } else {
                                CameraSelector.DEFAULT_FRONT_CAMERA
                            }
                            val _ = cameraProvider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                        }.onFailure(onCameraError)
                    },
                    ContextCompat.getMainExecutor(ctx),
                )
                previewView
            },
            modifier = Modifier.fillMaxWidth().height(260.dp),
        )
    }
}
