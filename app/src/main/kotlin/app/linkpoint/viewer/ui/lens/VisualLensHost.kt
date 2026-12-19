package app.linkpoint.viewer.ui.lens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.chat.TranslationResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.lens.MlKitVisualLensOcrEngine
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.lens.VisualLensActionItem
import app.linkpoint.viewer.lens.VisualLensBitmapResolver
import app.linkpoint.viewer.lens.VisualLensFallbackReason
import app.linkpoint.viewer.lens.VisualLensScanResult
import app.linkpoint.viewer.lens.VisualLensScanner
import app.linkpoint.viewer.lens.VisualLensSessionTarget
import app.linkpoint.viewer.lens.VisualLensSourceKind
import app.linkpoint.viewer.lens.VisualLensTranslationState
import app.linkpoint.viewer.lens.ZxingVisualLensQrEngine
import app.linkpoint.viewer.ui.components.ProvideModalTransitionAudioScope
import app.linkpoint.viewer.ui.components.rememberModalTransitionAudioController
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val transitionAudio = rememberModalTransitionAudioController(lifecycleKey = target)
    val ocrEngine = remember { MlKitVisualLensOcrEngine() }
    val scanner = remember(ocrEngine) {
        VisualLensScanner(
            ocrEngine = ocrEngine,
            qrEngine = ZxingVisualLensQrEngine(),
        )
    }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var translationJob by remember { mutableStateOf<Job?>(null) }
    var snapshotBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var cropRect by remember { mutableStateOf(NormalizedCropRect.DEFAULT) }
    var showingCropOverlay by remember { mutableStateOf(false) }
    var pendingFallbackReason by remember { mutableStateOf(VisualLensFallbackReason.NONE) }
    var scanning by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<VisualLensScanResult?>(null) }
    var translationState by remember { mutableStateOf<VisualLensTranslationState>(VisualLensTranslationState.Idle) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val defaultTitle = stringResource(R.string.visual_lens_title)
    val copiedStatus = stringResource(R.string.visual_lens_copied_status)
    val shareChooserTitle = stringResource(R.string.visual_lens_share_chooser)
    val captureFailedText = stringResource(R.string.visual_lens_capture_failed)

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
        statusMessage = null
        pendingFallbackReason = fallbackReason
        activeJob = scope.launch {
            scanning = true
            try {
                val sv = surfaceViewProvider()
                val captured = if (sv != null) {
                    SnapshotCapture.captureSurfaceBitmap(sv)
                } else {
                    null
                }
                if (captured == null) {
                    scanning = false
                    showingCropOverlay = false
                    statusMessage = captureFailedText
                    scanResult = VisualLensScanResult(
                        extractedText = "",
                        qrPayloads = emptyList(),
                        actionItems = emptyList(),
                        sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                        fallbackReason = fallbackReason,
                    )
                    return@launch
                }
                replaceSnapshotBitmap(captured)
                cropRect = VisualLensBitmapResolver.initialCropAroundTap(
                    screenX = screenX,
                    screenY = screenY,
                    viewportWidth = captured.width,
                    viewportHeight = captured.height,
                )
                scanning = false
                showingCropOverlay = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scanning = false
                showingCropOverlay = false
                statusMessage = captureFailedText
            }
        }
    }

    fun launchPrimTextureScan(primTarget: VisualLensSessionTarget.PrimSign) {
        activeJob?.cancel()
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Idle
        statusMessage = null
        showingCropOverlay = false
        activeJob = scope.launch {
            scanning = true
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

                val result = scanner.analyzeBitmap(
                    bitmap = decodedBitmap,
                    sourceKind = VisualLensSourceKind.PRIM_TEXTURE,
                    fallbackReason = VisualLensFallbackReason.NONE,
                    recycleBitmapOnFinish = true,
                )
                scanResult = result
                scanning = false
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
        val snap = snapshotBitmap ?: return
        activeJob?.cancel()
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Idle
        statusMessage = null
        showingCropOverlay = false
        val currentCrop = cropRect
        val reason = pendingFallbackReason
        activeJob = scope.launch {
            scanning = true
            try {
                val maxDim = host.textures.maxDimension.coerceAtLeast(1)
                val cropped = withContext(Dispatchers.Default) {
                    VisualLensBitmapResolver.cropBitmapNormalized(
                        source = snap,
                        crop = currentCrop,
                        maxDimensionPx = maxDim,
                    )
                }
                if (cropped == null) {
                    scanning = false
                    scanResult = VisualLensScanResult(
                        extractedText = "",
                        qrPayloads = emptyList(),
                        actionItems = emptyList(),
                        sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                        fallbackReason = reason,
                    )
                    return@launch
                }
                val result = scanner.analyzeBitmap(
                    bitmap = cropped,
                    sourceKind = VisualLensSourceKind.VIEWPORT_CROP,
                    fallbackReason = reason,
                    recycleBitmapOnFinish = true,
                )
                scanResult = result
                scanning = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scanning = false
            }
        }
    }

    fun runTranslation(allowMeteredDownload: Boolean) {
        val text = scanResult?.extractedText?.trim().orEmpty()
        if (text.isEmpty()) return
        translationJob?.cancel()
        translationState = VisualLensTranslationState.Translating
        translationJob = scope.launch {
            try {
                val outcome = host.chatTranslationController.translateAdHoc(
                    text = text,
                    allowMeteredDownload = allowMeteredDownload,
                )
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

                    is TranslationResult.Error -> VisualLensTranslationState.Error(res.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                translationState = VisualLensTranslationState.Error(e.message ?: "Translation failed")
            }
        }
    }

    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(defaultTitle, text))
        statusMessage = copiedStatus
    }

    fun sharePlainText(text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, shareChooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val _ = runCatching { context.startActivity(chooser) }
    }

    LaunchedEffect(target) {
        when (target) {
            is VisualLensSessionTarget.PrimSign -> launchPrimTextureScan(target)
            VisualLensSessionTarget.ViewportLens -> launchViewportCropCapture(VisualLensFallbackReason.NONE)
        }
    }

    val activeSnapshot = snapshotBitmap
    ProvideModalTransitionAudioScope(transitionAudio) {
        if (showingCropOverlay && activeSnapshot != null && !activeSnapshot.isRecycled) {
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
                onCropChange = { cropRect = it },
                onConfirmScan = { scanCurrentViewportCrop() },
                onCancel = {
                    if (scanResult != null) {
                        showingCropOverlay = false
                    } else {
                        transitionAudio.emitCloseOnce()
                        onDismiss()
                    }
                },
                playCancelInteractionSound = scanResult != null,
                fallbackBannerText = fallbackBanner,
                modifier = modifier,
            )
        } else {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                contentAlignment = Alignment.BottomCenter,
            ) {
                VisualLensSheet(
                    title = title,
                    scanning = scanning,
                    scanResult = scanResult,
                    translationState = translationState,
                    canSwitchToPrimTexture = canSwitchToPrimTexture,
                    statusMessage = statusMessage,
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
                        val primTarget = target as? VisualLensSessionTarget.PrimSign ?: return@VisualLensSheet
                        launchPrimTextureScan(primTarget)
                    },
                    onActionItemClick = { item ->
                        when (item) {
                            is VisualLensActionItem.ViewerUri -> {
                                val _ = host.uriRouter.routeAction(item.action, sourceLabel = title)
                            }

                            is VisualLensActionItem.Pairing -> {
                                val routed = host.uriRouter.route(item.rawUri, sourceLabel = title)
                                if (!routed) {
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
                    onDismiss = {
                        transitionAudio.emitCloseOnce()
                        onDismiss()
                    },
                )
            }
        }
    }
}
