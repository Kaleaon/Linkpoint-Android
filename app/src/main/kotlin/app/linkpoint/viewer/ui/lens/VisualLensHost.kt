package app.linkpoint.viewer.ui.lens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.util.Log
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TriggerSource
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerUriRouter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.lens.MlKitVisualLensOcrEngine
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.lens.VisualLensActionItem
import app.linkpoint.viewer.lens.VisualLensBitmapResolver
import app.linkpoint.viewer.lens.VisualLensFallbackReason
import app.linkpoint.viewer.lens.VisualLensScanFailureReason
import app.linkpoint.viewer.lens.VisualLensScanState
import app.linkpoint.viewer.lens.VisualLensScanner
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.lens.VisualLensSourceKind
import app.linkpoint.viewer.lens.VisualLensStatusNotice
import app.linkpoint.viewer.lens.VisualLensTranslationErrorReason
import app.linkpoint.viewer.lens.VisualLensTranslationState
import app.linkpoint.viewer.lens.ZxingVisualLensQrEngine
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.SoftKeyAction
import app.linkpoint.viewer.ui.classifyUserFacingErrorResId
import app.linkpoint.viewer.ui.components.AccessibleModalOverlayHost
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.consumeModalSurfaceTaps
import app.linkpoint.viewer.ui.launchExternalIntentSafely
import app.linkpoint.viewer.ui.viewportOverlayBottomSafeAreaPadding
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

internal fun classifyVisualLensTranslationError(
    rawMessage: String? = null,
    throwable: Throwable? = null,
): VisualLensTranslationErrorReason {
    if (throwable != null) {
        if (throwable is IOException) return VisualLensTranslationErrorReason.MODEL_UNAVAILABLE
        val genericRes = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again.")
        val offlineRes = ViewerResourceBridge.stringResByName(
            "core_error_offline",
            "Unable to reach the server. Check your internet connection and try again.",
        )
        val timeoutRes = ViewerResourceBridge.stringResByName(
            "core_error_timeout",
            "The request timed out. Please try again.",
        )
        val classified = throwable.classifyUserFacingErrorResId(fallbackResId = genericRes)
        if (classified == offlineRes || classified == timeoutRes) {
            return VisualLensTranslationErrorReason.MODEL_UNAVAILABLE
        }
    }
    val normalized = rawMessage?.lowercase().orEmpty()
    return if (
        "model" in normalized ||
        "download" in normalized ||
        "network" in normalized ||
        "wifi" in normalized ||
        "storage" in normalized
    ) {
        VisualLensTranslationErrorReason.MODEL_UNAVAILABLE
    } else {
        VisualLensTranslationErrorReason.TRANSLATION_FAILED
    }
}

internal fun resolveVisualLensCapturePolicy(
    deviceTier: DeviceTier,
    batterySaverEnabled: Boolean,
    thermalProtectionActive: Boolean,
): PixelCopyCapturePolicy = PixelCopyCapturePolicy.TierAwareViewport(
    deviceTier = deviceTier,
    batterySaverEnabled = batterySaverEnabled,
    thermalProtectionActive = thermalProtectionActive,
)

internal fun resolveVisualLensTapViewportSize(
    surfaceWidth: Int,
    surfaceHeight: Int,
    bitmapWidth: Int,
    bitmapHeight: Int,
): Pair<Int, Int> = if (surfaceWidth > 0 && surfaceHeight > 0) {
    surfaceWidth to surfaceHeight
} else {
    bitmapWidth to bitmapHeight
}

/**
 * Orchestrates a complete Visual Lens session over the 3D world viewport:
 * - Resolves tapped prim-face textures via `TextureFetcher.awaitTexture` (respecting the active
 *   memory-tier `maxDimension` cap) with automatic fallback to `SnapshotCapture.captureSurfaceBitmap`.
 * - Presents [VisualLensCropOverlay] for Lens mode or manual viewport fallback/refinement.
 * - Runs OCR and QR decoding concurrently off the main and render threads via [VisualLensScanner].
 * - Recycles all temporary and retained [Bitmap] instances deterministically on completion,
 *   replacement, cancellation, or dismissal.
 */
@Composable
fun VisualLensHost(
    host: ViewerHost,
    target: VisualLensSessionTarget,
    surfaceViewProvider: () -> SurfaceView?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    scannerOverride: VisualLensScanner? = null,
    uriRouterOverride: ViewerUriRouter? = null,
    captureSnapshot: (suspend () -> Bitmap?)? = null,
    translateAdHoc: (suspend (String, Boolean) -> app.linkpoint.viewer.chat.AdHocTranslationOutcome)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ocrEngine = remember { MlKitVisualLensOcrEngine(context = context.applicationContext) }
    val scanner = remember(ocrEngine, scannerOverride) {
        scannerOverride ?: VisualLensScanner(
            ocrEngine = ocrEngine,
            qrEngine = ZxingVisualLensQrEngine(),
        )
    }
    val uriRouter = uriRouterOverride ?: host.uriRouter

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var translationJob by remember { mutableStateOf<Job?>(null) }
    var snapshotBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropRect by remember { mutableStateOf(NormalizedCropRect.DEFAULT) }
    var showingCropOverlay by remember { mutableStateOf(false) }
    var pendingFallbackReason by remember { mutableStateOf(VisualLensFallbackReason.NONE) }
    var scanState by remember(target) {
        val initialSource = when (target) {
            is VisualLensSessionTarget.PrimSign -> VisualLensSourceKind.PRIM_TEXTURE
            VisualLensSessionTarget.ViewportLens -> VisualLensSourceKind.VIEWPORT_CROP
        }
        mutableStateOf<VisualLensScanState>(VisualLensScanState.Loading(sourceKind = initialSource))
    }
    var translationState by remember { mutableStateOf<VisualLensTranslationState>(VisualLensTranslationState.Idle) }
    var statusNotice by remember { mutableStateOf<VisualLensStatusNotice?>(null) }

    val defaultTitle = stringResource(R.string.visual_lens_title)
    val copiedStatus = stringResource(R.string.visual_lens_copied_status)
    val shareChooserTitle = stringResource(R.string.visual_lens_share_chooser)
    val shareUnavailableStatus = stringResource(R.string.visual_lens_share_unavailable)
    val connectionRequiredStatus = stringResource(R.string.visual_lens_action_requires_connection)

    val title = when (target) {
        is VisualLensSessionTarget.PrimSign -> target.displayName.ifBlank { defaultTitle }
        VisualLensSessionTarget.ViewportLens -> defaultTitle
    }
    val primFace = when (target) {
        is VisualLensSessionTarget.PrimSign -> {
            val liveObj = (target.hit.fullId ?: target.hit.obj.fullId)?.let { host.session.scene.findByFullId(it) }
                ?: target.hit.obj
            liveObj.textures?.face(target.faceIndex)
        }

        VisualLensSessionTarget.ViewportLens -> null
    }
    val canSwitchToPrimTexture = target is VisualLensSessionTarget.PrimSign &&
        VisualLensBitmapResolver.evaluatePrimFaceForTextureRead(primFace) == VisualLensFallbackReason.NONE

    fun replaceSnapshotBitmap(next: Bitmap?) {
        val old = snapshotBitmap
        snapshotBitmap = next
        if (old != null && old !== next && !old.isRecycled) {
            old.recycle()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeJob?.cancel()
            translationJob?.cancel()
            ocrEngine.close()
            replaceSnapshotBitmap(null)
        }
    }

    fun launchViewportCropCapture(
        fallbackReason: VisualLensFallbackReason,
        screenX: Float? = null,
        screenY: Float? = null,
    ) {
        activeJob?.cancel()
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Idle
        statusNotice = null
        pendingFallbackReason = fallbackReason
        activeJob = scope.launch {
            scanState = VisualLensScanState.Loading(
                sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                fallbackReason = fallbackReason,
            )
            try {
                val sv = surfaceViewProvider()
                val sourceSurfaceWidth = sv?.width ?: 0
                val sourceSurfaceHeight = sv?.height ?: 0
                val captured = if (captureSnapshot != null) {
                    captureSnapshot()
                } else if (sv != null) {
                    val telemetry = host.displayPowerMonitor.telemetry.value
                    val capturePolicy = resolveVisualLensCapturePolicy(
                        deviceTier = host.deviceTierState.value,
                        batterySaverEnabled = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                            batterySaverEnabled = host.batterySaverEnabled.value,
                            telemetry = telemetry,
                        ),
                        thermalProtectionActive = telemetry.powerState.isThermalProtectionActive,
                    )
                    SnapshotCapture.captureSurfaceBitmap(
                        surfaceView = sv,
                        capturePolicy = capturePolicy,
                    )
                } else {
                    null
                }
                if (captured == null) {
                    showingCropOverlay = false
                    scanState = VisualLensScanState.Error(
                        sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                        fallbackReason = fallbackReason,
                        reason = VisualLensScanFailureReason.CAPTURE_FAILED,
                    )
                    return@launch
                }
                replaceSnapshotBitmap(captured)
                val (tapViewportWidth, tapViewportHeight) = resolveVisualLensTapViewportSize(
                    surfaceWidth = sourceSurfaceWidth,
                    surfaceHeight = sourceSurfaceHeight,
                    bitmapWidth = captured.width,
                    bitmapHeight = captured.height,
                )
                cropRect = VisualLensBitmapResolver.initialCropAroundTap(
                    screenX = screenX,
                    screenY = screenY,
                    viewportWidth = tapViewportWidth,
                    viewportHeight = tapViewportHeight,
                )
                showingCropOverlay = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                showingCropOverlay = false
                scanState = VisualLensScanState.Error(
                    sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                    fallbackReason = fallbackReason,
                    reason = VisualLensScanFailureReason.CAPTURE_FAILED,
                )
            }
        }
    }

    fun launchPrimTextureScan(primTarget: VisualLensSessionTarget.PrimSign) {
        activeJob?.cancel()
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Idle
        statusNotice = null
        showingCropOverlay = false
        activeJob = scope.launch {
            scanState = VisualLensScanState.Loading(
                sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
                fallbackReason = VisualLensFallbackReason.NONE,
            )
            try {
                val liveObj = (primTarget.hit.fullId ?: primTarget.hit.obj.fullId)
                    ?.let { host.session.scene.findByFullId(it) }
                    ?: primTarget.hit.obj
                val face = liveObj.textures?.face(primTarget.faceIndex)
                val fallback = VisualLensBitmapResolver.evaluatePrimFaceForTextureRead(face)
                if (fallback != VisualLensFallbackReason.NONE || face == null) {
                    launchViewportCropCapture(
                        fallbackReason = fallback,
                        screenX = primTarget.hit.screenX,
                        screenY = primTarget.hit.screenY,
                    )
                    return@launch
                }

                val textureData = host.textures.awaitTexture(face.textureId)
                if (textureData == null) {
                    launchViewportCropCapture(
                        fallbackReason = VisualLensFallbackReason.TEXTURE_FETCH_FAILED,
                        screenX = primTarget.hit.screenX,
                        screenY = primTarget.hit.screenY,
                    )
                    return@launch
                }

                val maxDim = host.textures.maxDimension.coerceAtLeast(1)
                val decodedBitmap = withContext(Dispatchers.Default) {
                    VisualLensBitmapResolver.textureDataToTopDownBitmap(
                        data = textureData,
                        maxDimensionPx = maxDim,
                    )
                }
                if (decodedBitmap == null) {
                    launchViewportCropCapture(
                        fallbackReason = VisualLensFallbackReason.TEXTURE_FETCH_FAILED,
                        screenX = primTarget.hit.screenX,
                        screenY = primTarget.hit.screenY,
                    )
                    return@launch
                }

                val outcome = scanner.analyzeBitmap(
                    bitmap = decodedBitmap,
                    sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
                    fallbackReason = VisualLensFallbackReason.NONE,
                    recycleBitmapOnFinish = true,
                )
                scanState = outcome.toScanState()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                launchViewportCropCapture(
                    fallbackReason = VisualLensFallbackReason.TEXTURE_FETCH_FAILED,
                    screenX = primTarget.hit.screenX,
                    screenY = primTarget.hit.screenY,
                )
            }
        }
    }

    fun scanCurrentViewportCrop() {
        val snap = snapshotBitmap
        val reason = pendingFallbackReason
        activeJob?.cancel()
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Idle
        statusNotice = null
        showingCropOverlay = false
        if (snap == null || snap.isRecycled) {
            scanState = VisualLensScanState.Error(
                sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                fallbackReason = reason,
                reason = VisualLensScanFailureReason.CROP_FAILED,
            )
            return
        }
        val currentCrop = cropRect
        activeJob = scope.launch {
            scanState = VisualLensScanState.Loading(
                sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                fallbackReason = reason,
            )
            try {
                val maxDim = host.textures.maxDimension.coerceAtLeast(1)
                val cropped = try {
                    withContext(Dispatchers.Default) {
                        VisualLensBitmapResolver.cropBitmapNormalized(
                            source = snap,
                            crop = currentCrop,
                            maxDimensionPx = maxDim,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (cropped == null) {
                    scanState = VisualLensScanState.Error(
                        sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                        fallbackReason = reason,
                        reason = VisualLensScanFailureReason.CROP_FAILED,
                    )
                    return@launch
                }
                val outcome = scanner.analyzeBitmap(
                    bitmap = cropped,
                    sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                    fallbackReason = reason,
                    recycleBitmapOnFinish = true,
                )
                scanState = outcome.toScanState()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scanState = VisualLensScanState.Error(
                    sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                    fallbackReason = reason,
                    reason = VisualLensScanFailureReason.ENGINES_FAILED,
                )
            }
        }
    }

    fun retryCurrentScan() {
        val current = scanState
        if (current.sourceKind == VisualLensSourceKind.PRIM_TEXTURE && target is VisualLensSessionTarget.PrimSign) {
            launchPrimTextureScan(target)
            return
        }
        val existingSnap = snapshotBitmap
        if (existingSnap != null && !existingSnap.isRecycled) {
            scanCurrentViewportCrop()
        } else {
            val primHit = (target as? VisualLensSessionTarget.PrimSign)?.hit
            launchViewportCropCapture(
                fallbackReason = pendingFallbackReason,
                screenX = primHit?.screenX,
                screenY = primHit?.screenY,
            )
        }
    }

    fun recaptureViewport() {
        launchViewportCropCapture(fallbackReason = pendingFallbackReason)
    }

    fun runTranslation(allowMeteredDownload: Boolean) {
        val text = (scanState as? VisualLensScanState.Content)?.result?.extractedText?.trim().orEmpty()
        if (text.isEmpty()) return
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Translating
        translationJob = scope.launch {
            try {
                val outcome = if (translateAdHoc != null) {
                    translateAdHoc(text, allowMeteredDownload)
                } else {
                    host.chatTranslationController.translateAdHoc(
                        text = text,
                        allowMeteredDownload = allowMeteredDownload,
                    )
                }
                translationState = when (val res = outcome.result) {
                    is TranslationResult.Translated -> VisualLensTranslationState.Translated(
                        translatedText = res.translatedText,
                        sourceLanguage = res.sourceLanguage,
                        targetLanguage = res.targetLanguage,
                        showingOriginal = false,
                    )

                    is TranslationResult.ModelDownloadRequired -> VisualLensTranslationState.ModelDownloadRequired(
                        sourceLanguage = res.sourceLanguage,
                        targetLanguage = res.targetLanguage,
                        estimatedSizeMb = res.estimatedSizeMb,
                        isMeteredConnection = outcome.isMeteredConnection,
                        wifiOnlyEnabled = outcome.wifiOnlyEnabled,
                        isLowStorage = outcome.isLowStorage,
                    )

                    is TranslationResult.Skipped -> VisualLensTranslationState.Skipped(res.reason)

                    is TranslationResult.Error -> VisualLensTranslationState.Error(
                        reason = if (res.kind == TranslationResult.Error.Kind.LANGUAGE_DETECTION_UNAVAILABLE) {
                            VisualLensTranslationErrorReason.LANGUAGE_DETECTION_UNAVAILABLE
                        } else {
                            classifyVisualLensTranslationError(rawMessage = res.message)
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val _ = Log.w("VisualLensHost", "Visual lens translation failed (${e::class.java.simpleName}): ${e.message}", e)
                translationState = VisualLensTranslationState.Error(
                    reason = classifyVisualLensTranslationError(throwable = e),
                )
            }
        }
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText(defaultTitle, text))
        statusNotice = VisualLensStatusNotice(message = copiedStatus)
    }

    fun sharePlainText(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, shareChooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (context.launchExternalIntentSafely(chooser).isFailure) {
            statusNotice = VisualLensStatusNotice(
                message = shareUnavailableStatus,
                isError = true,
            )
        }
    }

    LaunchedEffect(target) {
        when (target) {
            is VisualLensSessionTarget.PrimSign -> launchPrimTextureScan(target)
            VisualLensSessionTarget.ViewportLens -> launchViewportCropCapture(VisualLensFallbackReason.NONE)
        }
    }

    val activeSnapshot = snapshotBitmap
    val isCropOverlayActive = showingCropOverlay && activeSnapshot != null && !activeSnapshot.isRecycled
    VisualLensModalContent(
        target = target,
        title = title,
        scanState = scanState,
        translationState = translationState,
        canSwitchToPrimTexture = canSwitchToPrimTexture,
        statusNotice = statusNotice,
        activeSnapshot = activeSnapshot,
        isCropOverlayActive = isCropOverlayActive,
        cropRect = cropRect,
        pendingFallbackReason = pendingFallbackReason,
        onCropChange = { cropRect = it },
        onConfirmScan = { scanCurrentViewportCrop() },
        onRecapture = { recaptureViewport() },
        onReturnToSheet = { showingCropOverlay = false },
        onSwitchToViewportCrop = {
            val existingSnap = snapshotBitmap
            if (existingSnap != null && !existingSnap.isRecycled) {
                showingCropOverlay = true
            } else {
                val primHit = (target as? VisualLensSessionTarget.PrimSign)?.hit
                launchViewportCropCapture(
                    fallbackReason = VisualLensFallbackReason.NONE,
                    screenX = primHit?.screenX,
                    screenY = primHit?.screenY,
                )
            }
        },
        onSwitchToPrimTexture = {
            val primTarget = target as? VisualLensSessionTarget.PrimSign ?: return@VisualLensModalContent
            launchPrimTextureScan(primTarget)
        },
        onRetryScan = { retryCurrentScan() },
        onActionItemClick = { item, dismissOverlay, qrSourceFallback, qrSourceWithTitle ->
            when (item) {
                is VisualLensActionItem.ViewerUri -> {
                    val routed = uriRouter.routeAction(item.action, sourceLabel = title)
                    if (routed) {
                        dismissOverlay()
                    } else {
                        statusNotice = VisualLensStatusNotice(
                            message = connectionRequiredStatus,
                            copyableUri = item.rawUri,
                        )
                    }
                }

                is VisualLensActionItem.Pairing -> {
                    val qrSource = if (title.isNotBlank()) qrSourceWithTitle else qrSourceFallback
                    val routed = uriRouter.route(
                        rawUri = item.rawUri,
                        sourceLabel = qrSource,
                        triggerSource = TriggerSource.Qr(title = title.takeIf { it.isNotBlank() }),
                    )
                    if (routed) {
                        dismissOverlay()
                    } else {
                        copyToClipboard(item.rawUri)
                    }
                }

                is VisualLensActionItem.PlainQr -> copyToClipboard(item.text)
            }
        },
        onCopyText = ::copyToClipboard,
        onShareText = ::sharePlainText,
        onTranslate = { runTranslation(allowMeteredDownload = false) },
        onToggleShowOriginal = {
            val current = translationState
            if (current is VisualLensTranslationState.Translated) {
                translationState = current.copy(showingOriginal = !current.showingOriginal)
            }
        },
        onConfirmModelDownload = { runTranslation(allowMeteredDownload = true) },
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

@Composable
private fun VisualLensModalContent(
    target: VisualLensSessionTarget,
    title: String,
    scanState: VisualLensScanState,
    translationState: VisualLensTranslationState,
    canSwitchToPrimTexture: Boolean,
    statusNotice: VisualLensStatusNotice?,
    activeSnapshot: Bitmap?,
    isCropOverlayActive: Boolean,
    cropRect: NormalizedCropRect,
    pendingFallbackReason: VisualLensFallbackReason,
    onCropChange: (NormalizedCropRect) -> Unit,
    onConfirmScan: () -> Unit,
    onRecapture: () -> Unit,
    onReturnToSheet: () -> Unit,
    onSwitchToViewportCrop: () -> Unit,
    onSwitchToPrimTexture: () -> Unit,
    onRetryScan: () -> Unit,
    onActionItemClick: (
        item: VisualLensActionItem,
        dismissOverlay: () -> Unit,
        qrSourceFallback: String,
        qrSourceWithTitle: String,
    ) -> Unit,
    onCopyText: (String) -> Unit,
    onShareText: (String) -> Unit,
    onTranslate: () -> Unit,
    onToggleShowOriginal: () -> Unit,
    onConfirmModelDownload: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cropTitle = stringResource(R.string.visual_lens_crop_title)
    val scanSoftKeyLabel = stringResource(R.string.visual_lens_crop_scan)
    val selectSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_select)
    val closeSoftKeyLabel = stringResource(FeatureWorldToolsR.string.shell_soft_key_close)
    val canReturnToSheetFromCrop = scanState !is VisualLensScanState.Loading
    val scrimColor = if (isCropOverlayActive) {
        Color.Transparent
    } else {
        MaterialTheme.colorScheme.scrim.copy(alpha = 0.55f)
    }

    AccessibleModalOverlayHost(
        paneTitle = if (isCropOverlayActive) cropTitle else title,
        onDismiss = onDismiss,
        modifier = modifier,
        scrimColor = scrimColor,
        contentAlignment = Alignment.BottomCenter,
        overlayTestTag = "visual_lens_modal_overlay",
        scrimTestTag = "visual_lens_modal_scrim",
        focusKey = Pair(target, isCropOverlayActive),
        softKeyLeft = if (isCropOverlayActive) {
            SoftKeyAction(
                label = scanSoftKeyLabel,
                onInvoke = onConfirmScan,
            )
        } else {
            null
        },
        softKeyCenter = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        softKeyRight = if (isCropOverlayActive && canReturnToSheetFromCrop) {
            SoftKeyAction(
                label = closeSoftKeyLabel,
                sound = UiInteractionSound.DRAWER_CLOSE,
                allowDuringTextInput = true,
                onInvoke = onReturnToSheet,
            )
        } else {
            null
        },
        onBackOverride = if (isCropOverlayActive) {
            {
                if (scanState !is VisualLensScanState.Loading) {
                    onReturnToSheet()
                    true
                } else {
                    false
                }
            }
        } else {
            null
        },
        blurBackdrop = !isCropOverlayActive,
    ) { headerFocusRequester, dismissOverlay ->
        if (isCropOverlayActive && activeSnapshot != null) {
            val fallbackBanner = when (pendingFallbackReason) {
                VisualLensFallbackReason.NONE -> null

                VisualLensFallbackReason.NO_TEXTURE_ENTRY,
                VisualLensFallbackReason.BLANK_OR_NULL_TEXTURE,
                -> stringResource(R.string.visual_lens_fallback_blank_texture)

                VisualLensFallbackReason.SHARED_MEDIA_FACE -> stringResource(R.string.visual_lens_fallback_shared_media)

                VisualLensFallbackReason.NON_STANDARD_UV -> stringResource(R.string.visual_lens_fallback_non_standard_uv)

                VisualLensFallbackReason.TEXTURE_FETCH_FAILED -> stringResource(R.string.visual_lens_fallback_fetch_failed)
            }
            VisualLensCropOverlay(
                snapshotImage = remember(activeSnapshot) { activeSnapshot.asImageBitmap() },
                cropRect = cropRect,
                onCropChange = onCropChange,
                onConfirmScan = onConfirmScan,
                onRecapture = onRecapture,
                onCancel = {
                    if (scanState !is VisualLensScanState.Loading) {
                        onReturnToSheet()
                    } else {
                        dismissOverlay()
                    }
                },
                playCancelInteractionSound = scanState !is VisualLensScanState.Loading,
                fallbackBannerText = fallbackBanner,
                headerFocusRequester = headerFocusRequester,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            val qrSourceFallback = stringResource(R.string.visual_lens_qr_source)
            val qrSourceWithTitle = stringResource(R.string.visual_lens_qr_source_with_title, title)
            val modalPaneMetrics = LocalHingeSafeModalPaneMetrics.current
            val verticalPadding = LocalLinkpointDensity.current.cardPadding
            val sheetMaxHeightDp = if (
                modalPaneMetrics != null &&
                modalPaneMetrics.isConstrained &&
                modalPaneMetrics.postureKind == DevicePostureKind.TABLETOP
            ) {
                (modalPaneMetrics.paneHeightDp - verticalPadding * 2).coerceAtLeast(0.dp)
            } else {
                Dp.Unspecified
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("visual_lens_sheet_hinge_pane")
                    .consumeModalSurfaceTaps()
                    .viewportOverlayBottomSafeAreaPadding()
                    .padding(
                        horizontal = LocalLinkpointDensity.current.screenPadding,
                        vertical = verticalPadding,
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                VisualLensSheet(
                    title = title,
                    scanState = scanState,
                    translationState = translationState,
                    canSwitchToPrimTexture = canSwitchToPrimTexture,
                    statusNotice = statusNotice,
                    onSwitchToViewportCrop = onSwitchToViewportCrop,
                    onSwitchToPrimTexture = onSwitchToPrimTexture,
                    onRetryScan = onRetryScan,
                    onRecaptureViewport = onRecapture,
                    onActionItemClick = { item ->
                        onActionItemClick(item, dismissOverlay, qrSourceFallback, qrSourceWithTitle)
                    },
                    onCopyText = onCopyText,
                    onShareText = onShareText,
                    onTranslate = onTranslate,
                    onToggleShowOriginal = onToggleShowOriginal,
                    onConfirmModelDownload = onConfirmModelDownload,
                    onDismiss = dismissOverlay,
                    maxHeightDp = sheetMaxHeightDp,
                    headerFocusRequester = headerFocusRequester,
                )
            }
        }
    }
}
