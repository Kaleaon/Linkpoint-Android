package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal interface EepCameraCaptureHandle {
    fun captureLighting(
        baseDraft: EepDraftState,
        onSuccess: (EepDraftState) -> Unit,
        onError: (Throwable) -> Unit,
    )
}

internal typealias EepCameraSessionBinder = (
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    captureExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    onBound: (EepCameraCaptureHandle) -> Unit,
    onError: (Throwable) -> Unit,
) -> () -> Unit

private fun defaultEepCameraSessionBinder(
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    captureExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    onBound: (EepCameraCaptureHandle) -> Unit,
    onError: (Throwable) -> Unit,
): () -> Unit {
    val ctx = previewView.context
    val mainExecutor = ctx.mainExecutor
    var effectDisposed = false
    var resolvedProvider: ProcessCameraProvider? = null
    val providerFuture = ProcessCameraProvider.getInstance(ctx)
    providerFuture.addListener(
        {
            runCatching {
                val provider = providerFuture.get()
                if (effectDisposed || dialogDisposed.get()) {
                    provider.unbindAll()
                    return@runCatching
                }
                resolvedProvider = provider
                val preview = Preview.Builder().build().apply {
                    surfaceProvider = previewView.surfaceProvider
                }
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(
                        buildCameraCaptureResolutionSelector(EepPhotoLightingMatcher.MAX_ANALYSIS_EDGE_PX),
                    )
                    .build()
                provider.unbindAll()
                val preferred = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val fallback = if (useFrontCamera) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                val selector = when {
                    provider.hasCamera(preferred) -> preferred
                    provider.hasCamera(fallback) -> fallback
                    else -> error(ctx.getString(R.string.upload_camera_unavailable))
                }
                val _ = provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                onBound(
                    object : EepCameraCaptureHandle {
                        override fun captureLighting(
                            baseDraft: EepDraftState,
                            onSuccess: (EepDraftState) -> Unit,
                            onError: (Throwable) -> Unit,
                        ) {
                            if (dialogDisposed.get() || captureExecutor.isShutdown) return
                            capture.takePicture(
                                captureExecutor,
                                object : ImageCapture.OnImageCapturedCallback() {
                                    override fun onCaptureSuccess(image: ImageProxy) {
                                        if (dialogDisposed.get()) {
                                            image.close()
                                            return
                                        }
                                        val result = runCatching {
                                            val rotation = image.imageInfo.rotationDegrees
                                            val buffer = image.planes[0].buffer
                                            val bytes = ByteArray(buffer.remaining())
                                            val _ = buffer.get(bytes)
                                            EepPhotoLightingMatcher.matchFromJpegBytes(
                                                bytes = bytes,
                                                rotationDegrees = rotation,
                                                baseDraft = baseDraft,
                                            ) ?: error(ctx.getString(R.string.world_eep_match_error_unreadable))
                                        }
                                        image.close()
                                        mainExecutor.execute {
                                            result.onSuccess(onSuccess).onFailure(onError)
                                        }
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        mainExecutor.execute {
                                            onError(exception)
                                        }
                                    }
                                },
                            )
                        }
                    },
                )
            }.onFailure { err ->
                if (!effectDisposed && !dialogDisposed.get()) {
                    onError(err)
                }
            }
        },
        mainExecutor,
    )
    return {
        effectDisposed = true
        val _ = runCatching { resolvedProvider?.unbindAll() }
    }
}

/**
 * Lifecycle-aware CameraX still-capture modal that samples a real-world frame off the main thread
 * and emits an extracted 17-parameter EEP Sky [EepDraftState].
 *
 * Caller MUST verify/request `Manifest.permission.CAMERA` on demand before showing this modal.
 */
@Composable
internal fun EepCameraLightingCaptureDialog(
    baseDraft: EepDraftState,
    onMatched: (EepDraftState) -> Unit,
    onDismiss: () -> Unit,
    cameraSessionBinder: EepCameraSessionBinder? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    val dialogDisposed = remember { AtomicBoolean(false) }

    var useFrontCamera by remember { mutableStateOf(false) }
    var bindRetryNonce by remember { mutableIntStateOf(0) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var captureHandle by remember { mutableStateOf<EepCameraCaptureHandle?>(null) }
    var captureBusy by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            dialogDisposed.set(true)
            captureExecutor.shutdown()
        }
    }

    DisposableEffect(previewView, lifecycleOwner, useFrontCamera, cameraSessionBinder, bindRetryNonce) {
        val activePreviewView = previewView
        if (activePreviewView == null) {
            captureHandle = null
            onDispose {}
        } else {
            val activeBinder = cameraSessionBinder ?: ::defaultEepCameraSessionBinder
            val unbind = activeBinder(
                activePreviewView,
                lifecycleOwner,
                useFrontCamera,
                captureExecutor,
                dialogDisposed,
                { handle ->
                    captureHandle = handle
                    cameraError = null
                },
                { err ->
                    captureHandle = null
                    cameraError = err.message ?: ctx.getString(R.string.upload_camera_unavailable)
                },
            )
            onDispose {
                captureHandle = null
                unbind()
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.world_eep_match_camera_dialog_title),
        onDismissRequest = {
            if (!captureBusy) {
                onDismiss()
            }
        },
        canDismiss = !captureBusy,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        dismissButton = {
            ThemedButton(
                enabled = !captureBusy,
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_camera_match_cancel_btn"),
            ) {
                Text(stringResource(R.string.world_eep_editor_confirm_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = captureHandle != null && !captureBusy,
                onClick = {
                    val handle = captureHandle ?: return@ThemedButton
                    captureBusy = true
                    cameraError = null
                    handle.captureLighting(
                        baseDraft = baseDraft,
                        onSuccess = { matched ->
                            if (dialogDisposed.get()) return@captureLighting
                            captureBusy = false
                            onMatched(matched)
                        },
                        onError = { err ->
                            if (dialogDisposed.get()) return@captureLighting
                            captureBusy = false
                            cameraError = err.message ?: ctx.getString(R.string.world_eep_match_error_unreadable)
                        },
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_camera_match_capture_btn"),
            ) {
                if (captureBusy) {
                    CrystalLoader(
                        size = 18.dp,
                        variant = CrystalLoaderVariant.Inline,
                        modifier = Modifier.testTag("eep_camera_match_busy"),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_eep_match_analyzing))
                } else {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.world_eep_match_camera_capture))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("eep_camera_match_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.world_eep_match_camera_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(MaterialTheme.shapes.medium)
                    .background(Color.Black) // guardrail-allow-hardcoded-color: camera viewfinder backdrop stays black over the live preview in both themes
                    .testTag("eep_camera_match_viewfinder"),
            ) {
                AndroidView(
                    factory = { viewCtx ->
                        PreviewView(viewCtx).also { previewView = it }
                    },
                    update = {},
                    onRelease = { releasedView ->
                        if (previewView === releasedView) {
                            previewView = null
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedButton(
                    enabled = !captureBusy,
                    onClick = { useFrontCamera = !useFrontCamera },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_camera_match_flip_btn"),
                ) {
                    Icon(Icons.Filled.Cameraswitch, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.upload_camera_flip))
                }
            }
            cameraError?.let { err ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = err,
                        color = cs.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("eep_camera_match_error"),
                    )
                    ThemedButton(
                        enabled = !captureBusy,
                        onClick = {
                            cameraError = null
                            bindRetryNonce++
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("eep_camera_match_retry_btn"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.upload_camera_retry))
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhototoolsEepActionsSection(
    host: ViewerHost,
    hasActiveInventoryPreset: Boolean,
    envLockedByRlva: Boolean,
    resetSignal: Int,
    onShowMyEnvironmentsChange: (Boolean) -> Unit,
    onOpenEepEditor: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var matchingLighting by remember { mutableStateOf(false) }
    var showCameraMatcher by remember { mutableStateOf(false) }
    var matchStatus by remember { mutableStateOf<String?>(null) }
    var matchError by remember { mutableStateOf<String?>(null) }
    var hasMatchedSky by remember { mutableStateOf(false) }

    LaunchedEffect(resetSignal) {
        if (resetSignal > 0) {
            hasMatchedSky = false
            matchStatus = null
            matchError = null
        }
    }

    LaunchedEffect(envLockedByRlva) {
        if (envLockedByRlva) {
            showCameraMatcher = false
        }
    }

    val cameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.EEP_LIGHTING_MATCH,
    )

    fun applyMatchedLighting(matched: EepDraftState) {
        if (envLockedByRlva) {
            matchError = ctx.getString(R.string.world_phototools_sky_env_locked_rlva)
            matchStatus = null
            return
        }
        val matchedSky = matched.buildSky()
        val preservedWater = matched.buildWater()
        host.session.setFixedEnvironment(matchedSky, preservedWater, null)
        host.setPhototoolsSkyPreset(
            preset = "Matched",
            azimuthDeg = matched.sunAzimuth,
            elevationDeg = matched.sunElevation,
            activeAssetId = null,
        )
        hasMatchedSky = true
        matchError = null
        matchStatus = ctx.getString(R.string.world_eep_match_status_applied)
    }

    val photoMatcherLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null || matchingLighting || envLockedByRlva) return@rememberLauncherForActivityResult
        matchingLighting = true
        matchError = null
        matchStatus = null
        val baseDraft = EepDraftState.fromEnvironment(host.session.environment.value)
        scope.launch {
            val matched = try {
                withContext(Dispatchers.IO) {
                    EepPhotoLightingMatcher.matchFromUri(
                        contentResolver = ctx.contentResolver,
                        uri = uri,
                        baseDraft = baseDraft,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                matchingLighting = false
            }
            if (matched != null) {
                applyMatchedLighting(matched)
            } else {
                matchError = ctx.getString(R.string.world_eep_match_error_unreadable)
            }
        }
    }

    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedHudChip(
            label = stringResource(R.string.phototools_action_my_environments),
            icon = LinkpointIcons.World.EnvironmentSun,
            selected = hasActiveInventoryPreset,
            enabled = !envLockedByRlva,
            onClick = { if (!envLockedByRlva) onShowMyEnvironmentsChange(true) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_my_environments"),
        )
        ThemedHudChip(
            label = stringResource(
                if (envLockedByRlva) {
                    R.string.phototools_action_locked_rlva
                } else {
                    R.string.phototools_action_full_eep_studio
                },
            ),
            icon = LinkpointIcons.System.Sliders,
            enabled = !envLockedByRlva,
            onClick = { if (!envLockedByRlva) onOpenEepEditor() },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_open_eep_studio"),
        )
        ThemedHudChip(
            label = stringResource(
                if (matchingLighting) {
                    R.string.world_eep_match_analyzing
                } else {
                    R.string.world_eep_match_from_photo
                },
            ),
            icon = Icons.Filled.PhotoLibrary,
            enabled = !envLockedByRlva && !matchingLighting,
            onClick = {
                if (envLockedByRlva || matchingLighting) return@ThemedHudChip
                matchError = null
                val _ = photoMatcherLauncher.safeLaunch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                ) {
                    matchError = ctx.getString(R.string.picker_photo_unavailable)
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_match_photo"),
        )
        ThemedHudChip(
            label = stringResource(R.string.world_eep_match_from_camera),
            icon = Icons.Filled.CameraAlt,
            enabled = !envLockedByRlva && !matchingLighting,
            onClick = {
                if (envLockedByRlva || matchingLighting) return@ThemedHudChip
                matchError = null
                if (!hasCameraHardware(ctx)) {
                    matchError = ctx.getString(R.string.upload_camera_unavailable)
                } else {
                    cameraPermissionRequester.request(
                        onGranted = {
                            if (!envLockedByRlva) {
                                matchError = null
                                showCameraMatcher = true
                            }
                        },
                        onDenied = {
                            matchError = ctx.getString(R.string.world_eep_match_camera_permission_denied)
                        },
                    )
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_match_camera"),
        )
    }
    matchError?.let { err ->
        ThemedInlineStatusText(
            text = err,
            color = cs.error,
            style = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("phototools_match_error"),
        )
    }
    matchStatus?.let { status ->
        ThemedInlineStatusText(
            text = status,
            color = cs.primary,
            style = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("phototools_match_status"),
        )
    }
    if (hasMatchedSky && !envLockedByRlva) {
        ThemedHudChip(
            label = stringResource(R.string.world_eep_match_finetune_eep_studio),
            icon = LinkpointIcons.System.Sliders,
            active = true,
            onClick = { if (!envLockedByRlva) onOpenEepEditor() },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_match_finetune_eep"),
        )
    }
    if (showCameraMatcher && !envLockedByRlva) {
        val baseDraft = remember(showCameraMatcher) {
            EepDraftState.fromEnvironment(host.session.environment.value)
        }
        EepCameraLightingCaptureDialog(
            baseDraft = baseDraft,
            onMatched = { matched ->
                showCameraMatcher = false
                applyMatchedLighting(matched)
            },
            onDismiss = { showCameraMatcher = false },
        )
    }
}
