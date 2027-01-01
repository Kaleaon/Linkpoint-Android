package app.linkpoint.viewer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val EEP_CAMERA_VIEWFINDER_COMPACT_HEIGHT_FRACTION = 0.50f

interface EepCameraCaptureHandle {
    fun captureLighting(
        baseDraft: EepDraftState,
        onSuccess: (EepDraftState) -> Unit,
        onError: (Throwable) -> Unit,
    )
}

typealias EepCameraSessionBinder = (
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
    return bindCameraXSession(
        context = ctx,
        lifecycleOwner = lifecycleOwner,
        useFrontCamera = useFrontCamera,
        unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
        fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
        externalDisposed = dialogDisposed::get,
        mainExecutor = mainExecutor,
        buildUseCases = { _ ->
            val preview = Preview.Builder().build().apply {
                surfaceProvider = previewView.surfaceProvider
            }
            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(
                    buildCameraCaptureResolutionSelector(EepPhotoLightingMatcher.MAX_ANALYSIS_EDGE_PX),
                )
                .build()
            listOf(preview, capture)
        },
        onBound = { session ->
            val capture = session.useCases.filterIsInstance<ImageCapture>().first()
            onBound(
                object : EepCameraCaptureHandle {
                    override fun captureLighting(
                        baseDraft: EepDraftState,
                        onSuccess: (EepDraftState) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        captureJpegBytes(
                            imageCapture = capture,
                            captureExecutor = captureExecutor,
                            mainExecutor = mainExecutor,
                            isDisposed = dialogDisposed::get,
                            decode = { bytes, rotation ->
                                EepPhotoLightingMatcher.matchFromJpegBytes(
                                    bytes = bytes,
                                    rotationDegrees = rotation,
                                    baseDraft = baseDraft,
                                ) ?: error(ctx.getString(FeatureWorldToolsR.string.world_eep_match_error_unreadable))
                            },
                            onSuccess = onSuccess,
                            onError = onError,
                        )
                    }
                },
            )
        },
        onError = onError,
    )
}

/**
 * Lifecycle-aware CameraX still-capture modal that samples a real-world frame off the main thread
 * and emits an extracted 17-parameter EEP Sky [EepDraftState].
 *
 * Caller MUST verify/request `Manifest.permission.CAMERA` on demand before showing this modal.
 */
@Composable
fun EepCameraLightingCaptureDialog(
    baseDraft: EepDraftState,
    onMatched: (EepDraftState) -> Unit,
    onDismiss: () -> Unit,
    cameraSessionBinder: EepCameraSessionBinder? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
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
                    cameraError = err.toUserFacingError(
                        ctx,
                        fallbackResId = ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."),
                        logTag = "EepCameraLightingCapture",
                    )
                },
            )
            onDispose {
                captureHandle = null
                unbind()
            }
        }
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_eep_match_camera_dialog_title),
        onDismissRequest = {
            if (!captureBusy) {
                onDismiss()
            }
        },
        canDismiss = !captureBusy,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                enabled = !captureBusy,
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("eep_camera_match_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_cancel", "Cancel")))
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
                            cameraError = err.toUserFacingError(
                                ctx,
                                fallbackResId = FeatureWorldToolsR.string.world_eep_match_error_unreadable,
                                logTag = "EepCameraLightingCapture",
                            )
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
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_eep_match_analyzing))
                } else {
                    Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_eep_match_camera_capture))
                }
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val previewScrollState = rememberScrollState()
        val controlsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("eep_camera_match_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            MovableTwoPaneContainer(
                useTwoPane = twoColumn,
                layoutKey = Pair(twoColumn, isUnifiedScroll),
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
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("eep_camera_match_preview_pane"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .viewportBoundedAspectRatio(
                                    ratio = 4f / 3f,
                                    compactHeightFraction = EEP_CAMERA_VIEWFINDER_COMPACT_HEIGHT_FRACTION,
                                    minHeight = 140.dp,
                                )
                                .clip(LocalLinkpointLook.current.cardShape)
                                .background(Color.Black) // guardrail-allow-hardcoded-color: camera viewfinder backdrop stays black over the live preview in both themes
                                .testTag("eep_camera_match_viewfinder"),
                        ) {
                            DialogCameraPreview(
                                onPreviewViewCreated = { previewView = it },
                                onPreviewViewReleased = { releasedView ->
                                    if (previewView === releasedView) {
                                        previewView = null
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                },
                secondaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("eep_camera_match_controls_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_eep_match_camera_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (twoColumn) Arrangement.Start else Arrangement.End,
                        ) {
                            ThemedButton(
                                enabled = !captureBusy,
                                onClick = { useFrontCamera = !useFrontCamera },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("eep_camera_match_flip_btn"),
                            ) {
                                Icon(LinkpointIcons.Media.CameraSwitch, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                Text(stringResource(ViewerResourceBridge.stringResByName("upload_camera_flip", "Flip Camera")))
                            }
                        }
                        cameraError?.let { err ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = err,
                                    color = contentCs.error,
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
                                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                    Text(stringResource(ViewerResourceBridge.stringResByName("upload_camera_retry", "Retry")))
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

@Composable
fun PhototoolsEepActionsSection(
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
        onGranted = {
            if (!envLockedByRlva) {
                matchError = null
                showCameraMatcher = true
            }
        },
        onDenied = {
            matchError = ctx.getString(FeatureWorldToolsR.string.world_eep_match_camera_permission_denied)
        },
    )

    fun applyMatchedLighting(matched: EepDraftState) {
        if (envLockedByRlva) {
            matchError = ctx.getString(ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva", "Sky & environment edits locked by RLVa (@setenv=n)"))
            matchStatus = null
            return
        }
        val matchedSky = matched.buildSky()
        val preservedWater = matched.buildWater()
        host.session.setFixedEnvironment(matchedSky, preservedWater, null)
        host.auroraWeather.setPhototoolsSkyPreset(
            preset = "Matched",
            azimuthDeg = matched.sunAzimuth,
            elevationDeg = matched.sunElevation,
            activeAssetId = null,
        )
        hasMatchedSky = true
        matchError = null
        matchStatus = ctx.getString(FeatureWorldToolsR.string.world_eep_match_status_applied)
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
                matchError = ctx.getString(FeatureWorldToolsR.string.world_eep_match_error_unreadable)
            }
        }
    }

    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        ThemedChip(
            label = stringResource(ViewerResourceBridge.stringResByName("phototools_action_my_environments", "My Environments")),
            icon = LinkpointIcons.World.EnvironmentSun,
            selected = hasActiveInventoryPreset,
            enabled = !envLockedByRlva,
            onClick = { if (!envLockedByRlva) onShowMyEnvironmentsChange(true) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_my_environments"),
        )
        ThemedChip(
            label = stringResource(
                if (envLockedByRlva) {
                    FeatureWorldToolsR.string.phototools_action_locked_rlva
                } else {
                    FeatureWorldToolsR.string.phototools_action_full_eep_studio
                },
            ),
            icon = LinkpointIcons.System.Sliders,
            enabled = !envLockedByRlva,
            onClick = { if (!envLockedByRlva) onOpenEepEditor() },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_open_eep_studio"),
        )
        ThemedChip(
            label = stringResource(
                if (matchingLighting) {
                    FeatureWorldToolsR.string.world_eep_match_analyzing
                } else {
                    FeatureWorldToolsR.string.world_eep_match_from_photo
                },
            ),
            icon = LinkpointIcons.Media.PhotoLibrary,
            enabled = !envLockedByRlva && !matchingLighting,
            onClick = {
                if (envLockedByRlva || matchingLighting) return@ThemedChip
                matchError = null
                val _ = photoMatcherLauncher.safeLaunch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                ) {
                    matchError = ctx.getString(ViewerResourceBridge.stringResByName("picker_photo_unavailable", "No photo picker app is available on this device."))
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_match_photo"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_from_camera),
            icon = LinkpointIcons.Media.CameraSnapshot,
            enabled = !envLockedByRlva && !matchingLighting,
            onClick = {
                if (envLockedByRlva || matchingLighting) return@ThemedChip
                matchError = null
                if (!hasCameraHardware(ctx)) {
                    matchError = ctx.getString(ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."))
                } else {
                    cameraPermissionRequester.request()
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("phototools_match_camera"),
        )
    }
    matchError?.let { err ->
        ThemedInlineStatusBanner(
            message = err,
            tone = StatusBadgeTone.ERROR,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Assertive,
            modifier = Modifier.testTag("phototools_match_error"),
        )
    }
    matchStatus?.let { status ->
        ThemedInlineStatusBanner(
            message = status,
            tone = StatusBadgeTone.PRIMARY,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("phototools_match_status"),
        )
    }
    if (hasMatchedSky && !envLockedByRlva) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.world_eep_match_finetune_eep_studio),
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
