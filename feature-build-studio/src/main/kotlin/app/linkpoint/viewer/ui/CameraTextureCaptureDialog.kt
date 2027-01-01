package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveViewportDualToneStrokeColors
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.viewportBoundedAspectRatio
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import android.util.Size as AndroidSize
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Maximum square power-of-two edge used for interactive PBR slider preview synthesis. */
const val PBR_INTERACTIVE_PREVIEW_MAX_DIMENSION: Int = 256

/** Debounce interval for interactive PBR slider drags before re-synthesizing preview maps. */
const val PBR_SLIDER_DEBOUNCE_MS: Long = 135L

/** Capture mode for [CameraTextureCaptureDialog]. */
enum class CameraCaptureMode {
    /** Single raw diffuse bitmap capture for legacy textures and standard image uploads. */
    DIFFUSE_TEXTURE,

    /** On-device seamless PBR material scanner synthesizing Base Color, Normal, and packed ORM maps. */
    PBR_MATERIAL,
}

/** Preview channel displayed inside [CameraTextureCaptureDialog] when in [CameraCaptureMode.PBR_MATERIAL]. */

fun buildCameraCaptureResolutionSelector(
    maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
): ResolutionSelector {
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
    return ResolutionSelector.Builder()
        .setResolutionStrategy(
            ResolutionStrategy(
                AndroidSize(clampedCap, clampedCap),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
            ),
        )
        .build()
}

fun decodeAndCropCapturedJpeg(
    bytes: ByteArray,
    rotationDegrees: Int,
    maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    decodeFailureMessage: String = "Failed to decode captured frame",
): Bitmap {
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
    val raw = BoundedBitmapDecoder.decodeByteArray(
        bytes = bytes,
        maxEdgePx = clampedCap,
        preserveMinimumResolution = true,
    ) ?: error(decodeFailureMessage)
    return try {
        LocalTextureBitmapHelper.cropSquareAndScalePot(
            source = raw,
            rotationDegrees = rotationDegrees,
            maxDimension = clampedCap,
        )
    } finally {
        if (!raw.isRecycled) raw.recycle()
    }
}

interface CameraCaptureHandle {
    fun takePicture(
        onSuccess: (Bitmap) -> Unit,
        onError: (Throwable) -> Unit,
    )
}

typealias CameraSessionBinder = (
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    captureExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    onBound: (CameraCaptureHandle) -> Unit,
    onError: (Throwable) -> Unit,
) -> () -> Unit

private fun createDefaultCameraSessionBinder(maxDimension: Int): CameraSessionBinder = {
        previewView,
        lifecycleOwner,
        useFrontCamera,
        captureExecutor,
        dialogDisposed,
        onBound,
        onError,
    ->
    defaultCameraSessionBinder(
        previewView = previewView,
        lifecycleOwner = lifecycleOwner,
        useFrontCamera = useFrontCamera,
        captureExecutor = captureExecutor,
        dialogDisposed = dialogDisposed,
        maxDimension = maxDimension,
        onBound = onBound,
        onError = onError,
    )
}

private fun defaultCameraSessionBinder(
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    captureExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    maxDimension: Int,
    onBound: (CameraCaptureHandle) -> Unit,
    onError: (Throwable) -> Unit,
): () -> Unit {
    val ctx = previewView.context
    val mainExecutor = ctx.mainExecutor
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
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
                .setResolutionSelector(buildCameraCaptureResolutionSelector(clampedCap))
                .build()
            listOf(preview, capture)
        },
        onBound = { session ->
            val capture = session.useCases.filterIsInstance<ImageCapture>().first()
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        captureJpegBytes(
                            imageCapture = capture,
                            captureExecutor = captureExecutor,
                            mainExecutor = mainExecutor,
                            isDisposed = dialogDisposed::get,
                            decode = { bytes, rotation ->
                                decodeAndCropCapturedJpeg(
                                    bytes = bytes,
                                    rotationDegrees = rotation,
                                    maxDimension = clampedCap,
                                    decodeFailureMessage =
                                    ctx.getString(BuildStudioR.string.upload_camera_decode_failed),
                                )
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

/** Snapshot of resident PBR preview buffers in [CameraTextureCaptureDialog] for diagnostics and tests. */
data class PbrPreviewBufferSnapshot(
    val hasCapturedBitmap: Boolean,
    val hasPreviewSourceRgba: Boolean,
    val hasSynthesizedMaps: Boolean,
    val hasChannelBitmap: Boolean,
)

/**
 * CameraX square-crop texture capture dialog with optional 2x2 tile-edge preview.
 *
 * Caller MUST verify/request `Manifest.permission.CAMERA` on demand before showing this dialog.
 */
@Composable
fun CameraTextureCaptureDialog(
    onCaptured: (bitmap: Bitmap, suggestedName: String) -> Unit,
    onDismiss: () -> Unit,
    isConfirmBusy: Boolean = false,
    restoreFocusRequester: FocusRequester? = null,
    cameraSessionBinder: CameraSessionBinder? = null,
    maxDimension: Int = LocalTextureRegistry.MAX_DIMENSION,
    initialCapturedBitmap: Bitmap? = null,
    mode: CameraCaptureMode = CameraCaptureMode.DIFFUSE_TEXTURE,
    onPbrCaptured: ((maps: SynthesizedPbrMaps, suggestedName: String) -> Unit)? = null,
    cameraBinder: (
        (
            previewView: PreviewView,
            lifecycleOwner: LifecycleOwner,
            useFrontCamera: Boolean,
            onBound: (ImageCapture) -> Unit,
            onError: (String) -> Unit,
        ) -> Unit
    )? = null,
    onSnapAction: ((ImageCapture, onSuccess: (Bitmap) -> Unit, onFailure: (String) -> Unit) -> Unit)? = null,
    pbrPreviewDebounceMs: Long = PBR_SLIDER_DEBOUNCE_MS,
    pbrSynthesizer: ((size: Int, rgbaBottomUp: ByteArray, params: PbrSynthesisParams) -> SynthesizedPbrMaps)? = null,
    pbrParamsState: MutableState<PbrSynthesisParams>? = null,
    memoryTrimEvents: StateFlow<ViewerHost.MemoryTrimEvent>? = null,
    onPbrBufferStateChanged: ((PbrPreviewBufferSnapshot) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
    val previewCap = minOf(clampedCap, PBR_INTERACTIVE_PREVIEW_MAX_DIMENSION)
    val captureExecutor = remember { Executors.newSingleThreadExecutor() }
    val dialogDisposed = remember { AtomicBoolean(false) }
    val transferredBitmap = remember { AtomicReference<Bitmap?>(null) }

    var useFrontCamera by remember { mutableStateOf(false) }
    var bindRetryNonce by remember { mutableIntStateOf(0) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var captureHandle by remember { mutableStateOf<CameraCaptureHandle?>(null) }
    var capturedBitmap by remember(initialCapturedBitmap) { mutableStateOf(initialCapturedBitmap) }
    var tilePreviewEnabled by remember { mutableStateOf(false) }
    var captureBusy by remember { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    // On-device PBR scanner synthesis state (runs strictly off the main thread).
    val internalPbrParamsState = remember { mutableStateOf(PbrSynthesisParams()) }
    var pbrParams by pbrParamsState ?: internalPbrParamsState
    var pbrChannel by remember { mutableStateOf(PbrPreviewChannel.BASE_COLOR) }
    var pbrPreviewSourceRgba by remember { mutableStateOf<Pair<Int, ByteArray>?>(null) }
    var synthesizedPbrMaps by remember { mutableStateOf<SynthesizedPbrMaps?>(null) }
    var pbrChannelBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pbrSynthesizing by remember { mutableStateOf(false) }
    var pbrConfirming by remember { mutableStateOf(false) }
    var pbrPreviewTrimmed by remember { mutableStateOf(false) }
    var pbrPreviewReloadNonce by remember { mutableIntStateOf(0) }
    var pbrSynthesisReloadNonce by remember { mutableIntStateOf(0) }
    var pbrChannelReloadNonce by remember { mutableIntStateOf(0) }
    val pbrPreviewWorkEpoch = remember { PbrPreviewWorkEpoch() }
    val previewEpochAtComposition = pbrPreviewWorkEpoch.current
    var pbrPreviewJob by remember { mutableStateOf<Job?>(null) }
    var pbrConfirmJob by remember { mutableStateOf<Job?>(null) }

    fun reportPbrBufferState() {
        onPbrBufferStateChanged?.invoke(
            PbrPreviewBufferSnapshot(
                hasCapturedBitmap = capturedBitmap?.let { !it.isRecycled } == true,
                hasPreviewSourceRgba = pbrPreviewSourceRgba != null,
                hasSynthesizedMaps = synthesizedPbrMaps != null,
                hasChannelBitmap = pbrChannelBitmap?.let { !it.isRecycled } == true,
            ),
        )
    }

    fun clearAllPbrPreviewBuffers() {
        pbrPreviewWorkEpoch.invalidate()
        pbrPreviewJob?.cancel()
        pbrPreviewJob = null
        pbrSynthesizing = false
        pbrPreviewSourceRgba = null
        synthesizedPbrMaps = null
        pbrChannelBitmap = null
        reportPbrBufferState()
    }

    LaunchedEffect(memoryTrimEvents) {
        val trimFlow = memoryTrimEvents ?: return@LaunchedEffect
        trimFlow.drop(1).collect { event ->
            when (event.tier) {
                MemoryTrimTier.MODERATE -> Unit

                MemoryTrimTier.NORMAL -> {
                    pbrPreviewWorkEpoch.invalidate()
                    pbrPreviewJob?.cancel()
                    pbrPreviewJob = null
                    pbrSynthesizing = false
                    if (!pbrConfirming && !captureBusy) {
                        pbrChannelBitmap = null
                        if (capturedBitmap != null && synthesizedPbrMaps == null) {
                            pbrPreviewTrimmed = true
                        }
                    }
                    reportPbrBufferState()
                }

                MemoryTrimTier.AGGRESSIVE -> {
                    if (capturedBitmap != null) {
                        pbrPreviewTrimmed = true
                    }
                    clearAllPbrPreviewBuffers()
                }
            }
        }
    }

    LaunchedEffect(mode, capturedBitmap, previewCap, pbrPreviewReloadNonce) {
        val bmp = capturedBitmap?.takeUnless { it.isRecycled }
        if (mode != CameraCaptureMode.PBR_MATERIAL || bmp == null) {
            pbrPreviewTrimmed = false
            clearAllPbrPreviewBuffers()
            return@LaunchedEffect
        }
        if (!pbrPreviewWorkEpoch.accepts(previewEpochAtComposition) || pbrConfirming) return@LaunchedEffect
        pbrPreviewTrimmed = false
        pbrSynthesizing = true
        synthesizedPbrMaps = null
        pbrPreviewWorkEpoch.produceIfCurrent(
            token = previewEpochAtComposition,
            dispatcher = Dispatchers.Default,
            produce = { LocalTextureBitmapHelper.bitmapToSquarePotRgbaBottomUp(bmp, maxDimension = previewCap) },
            publish = { pbrPreviewSourceRgba = it },
        )
        reportPbrBufferState()
    }

    LaunchedEffect(mode, pbrPreviewSourceRgba, pbrParams, pbrPreviewDebounceMs, pbrSynthesisReloadNonce) {
        val source = pbrPreviewSourceRgba
        if (mode != CameraCaptureMode.PBR_MATERIAL || source == null) {
            pbrPreviewJob?.cancel()
            pbrPreviewJob = null
            synthesizedPbrMaps = null
            pbrSynthesizing = false
            reportPbrBufferState()
            return@LaunchedEffect
        }
        if (!pbrPreviewWorkEpoch.accepts(previewEpochAtComposition) || pbrConfirming) return@LaunchedEffect
        val shouldDebounce = synthesizedPbrMaps != null && pbrPreviewDebounceMs > 0L
        pbrSynthesizing = true
        val job = launch {
            try {
                if (shouldDebounce) {
                    delay(pbrPreviewDebounceMs)
                }
                val maps = withContext(Dispatchers.Default) {
                    pbrSynthesizer?.invoke(source.first, source.second, pbrParams)
                        ?: PbrMaterialSynthesizer.synthesize(
                            size = source.first,
                            rgbaBottomUp = source.second,
                            params = pbrParams,
                            reuseInputBuffer = false,
                        )
                }
                if (pbrPreviewWorkEpoch.accepts(previewEpochAtComposition) && !pbrConfirming) {
                    synthesizedPbrMaps = maps
                    pbrPreviewTrimmed = false
                }
            } finally {
                if (pbrPreviewJob === coroutineContext[Job]) {
                    pbrPreviewJob = null
                    pbrSynthesizing = false
                }
                reportPbrBufferState()
            }
        }
        pbrPreviewJob = job
        job.join()
    }

    LaunchedEffect(mode, synthesizedPbrMaps, pbrChannel, pbrChannelReloadNonce) {
        val maps = synthesizedPbrMaps
        if (mode != CameraCaptureMode.PBR_MATERIAL || maps == null) {
            pbrChannelBitmap = null
            reportPbrBufferState()
            return@LaunchedEffect
        }
        if (!pbrPreviewWorkEpoch.accepts(previewEpochAtComposition) || pbrConfirming) return@LaunchedEffect
        val channel = pbrChannel
        pbrPreviewWorkEpoch.produceIfCurrent(
            token = previewEpochAtComposition,
            dispatcher = Dispatchers.Default,
            produce = { LocalTextureBitmapHelper.pbrChannelToPreviewBitmap(maps, channel) },
            discard = { if (!it.isRecycled) it.recycle() },
            publish = { pbrChannelBitmap = it },
        )
        reportPbrBufferState()
    }

    DisposableEffect(pbrChannelBitmap) {
        val bmp = pbrChannelBitmap
        onDispose {
            if (bmp != null && !bmp.isRecycled) {
                bmp.recycle()
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            dialogDisposed.set(true)
            pbrPreviewWorkEpoch.invalidate()
            pbrPreviewJob?.cancel()
            pbrConfirmJob?.cancel()
            captureExecutor.shutdown()
        }
    }

    DisposableEffect(capturedBitmap) {
        val bitmap = capturedBitmap
        onDispose {
            if (bitmap != null && bitmap !== initialCapturedBitmap && transferredBitmap.get() !== bitmap && !bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    DisposableEffect(previewView, lifecycleOwner, useFrontCamera, clampedCap, cameraSessionBinder, cameraBinder, bindRetryNonce) {
        val activePreviewView = previewView
        if (activePreviewView == null) {
            captureHandle = null
            onDispose {}
        } else {
            val activeBinder: CameraSessionBinder = cameraSessionBinder
                ?: cameraBinder?.let { legacyBinder ->
                    { view, owner, front, executor, disposed, onBound, onError ->
                        var effectDisposed = false
                        val mainExecutor = ctx.mainExecutor
                        legacyBinder(
                            view,
                            owner,
                            front,
                            { imageCapture ->
                                if (!effectDisposed && !disposed.get()) {
                                    onBound(
                                        object : CameraCaptureHandle {
                                            override fun takePicture(
                                                onSuccess: (Bitmap) -> Unit,
                                                onError: (Throwable) -> Unit,
                                            ) {
                                                if (disposed.get() || executor.isShutdown) return
                                                if (onSnapAction != null) {
                                                    onSnapAction(
                                                        imageCapture,
                                                        onSuccess,
                                                        { errMsg -> onError(IllegalStateException(errMsg)) },
                                                    )
                                                } else {
                                                    captureJpegBytes(
                                                        imageCapture = imageCapture,
                                                        captureExecutor = executor,
                                                        mainExecutor = mainExecutor,
                                                        isDisposed = disposed::get,
                                                        decode = { bytes, rotation ->
                                                            decodeAndCropCapturedJpeg(
                                                                bytes = bytes,
                                                                rotationDegrees = rotation,
                                                                maxDimension = clampedCap,
                                                                decodeFailureMessage =
                                                                ctx.getString(
                                                                    BuildStudioR.string.upload_camera_decode_failed,
                                                                ),
                                                            )
                                                        },
                                                        onSuccess = onSuccess,
                                                        onError = onError,
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }
                            },
                            { errMsg ->
                                if (!effectDisposed && !disposed.get()) {
                                    onError(IllegalStateException(errMsg))
                                }
                            },
                        )
                        val unbindLegacy: () -> Unit = { effectDisposed = true }
                        unbindLegacy
                    }
                }
                ?: createDefaultCameraSessionBinder(clampedCap)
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
                        context = ctx,
                        fallbackResId = ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."),
                        logTag = "CameraTextureCapture",
                    )
                },
            )
            onDispose {
                captureHandle = null
                unbind()
            }
        }
    }

    val primaryActionFocusRequester = remember { FocusRequester() }
    var pendingPrimaryFocusRestore by remember { mutableStateOf(false) }
    var statusAnnouncement by remember { mutableStateOf("") }
    val activePreviewBitmap = capturedBitmap?.takeUnless { it.isRecycled }
    val primaryReadyForFocus = if (activePreviewBitmap != null) {
        val activeMaps = synthesizedPbrMaps
        val canConfirmPbr = mode != CameraCaptureMode.PBR_MATERIAL ||
            ((activeMaps != null || pbrPreviewTrimmed) && !pbrSynthesizing && !pbrConfirming)
        !isConfirmBusy && canConfirmPbr
    } else {
        captureHandle != null && !captureBusy
    }
    LaunchedEffect(activePreviewBitmap != null, primaryReadyForFocus, pendingPrimaryFocusRestore) {
        if (pendingPrimaryFocusRestore && primaryReadyForFocus) {
            pendingPrimaryFocusRestore = false
            val _ = runCatching { primaryActionFocusRequester.requestFocus() }
        }
    }

    ThemedDialog(
        title = stringResource(
            if (mode == CameraCaptureMode.PBR_MATERIAL) {
                BuildStudioR.string.upload_pbr_dialog_title
            } else {
                ViewerResourceBridge.stringResByName("upload_camera_dialog_title", "Capture Texture Photo")
            },
        ),
        onDismissRequest = {
            if (!isConfirmBusy) {
                onDismiss()
            }
        },
        canDismiss = !isConfirmBusy,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        restoreFocusRequester = restoreFocusRequester,
        dismissButton = {
            ThemedButton(
                enabled = !isConfirmBusy,
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_cancel_btn"),
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
        confirmButton = {
            val previewBmp = capturedBitmap?.takeUnless { it.isRecycled }
            val activeMaps = synthesizedPbrMaps
            val isPbrBusy = mode == CameraCaptureMode.PBR_MATERIAL && (pbrSynthesizing || pbrConfirming)
            val canConfirmPbr = mode != CameraCaptureMode.PBR_MATERIAL ||
                ((activeMaps != null || pbrPreviewTrimmed) && !pbrSynthesizing && !pbrConfirming)
            val primaryEnabled = if (previewBmp != null) {
                !isConfirmBusy && canConfirmPbr
            } else {
                captureHandle != null && !captureBusy
            }
            ThemedButton(
                enabled = primaryEnabled,
                onClick = {
                    if (previewBmp != null) {
                        if (isConfirmBusy || pbrConfirming) return@ThemedButton
                        val stamp = System.currentTimeMillis() / 1000L
                        if (mode == CameraCaptureMode.PBR_MATERIAL && onPbrCaptured != null) {
                            val canReusePreview = previewCap == clampedCap &&
                                activeMaps != null &&
                                activeMaps.params == pbrParams &&
                                !pbrSynthesizing
                            if (canReusePreview) {
                                onPbrCaptured(activeMaps, "pbr_scan_$stamp")
                            } else {
                                val targetBitmap = previewBmp
                                val targetParams = pbrParams
                                pbrConfirmJob?.cancel()
                                // Release preview buffers (~5.25 MiB at 1024 px) before full-res synthesis starts.
                                clearAllPbrPreviewBuffers()
                                pbrConfirming = true
                                pbrConfirmJob = coroutineScope.launch {
                                    var delivered = false
                                    try {
                                        val fullMaps = withContext(Dispatchers.Default) {
                                            if (dialogDisposed.get() || targetBitmap.isRecycled) {
                                                return@withContext null
                                            }
                                            try {
                                                val (fullSize, fullRgba) =
                                                    LocalTextureBitmapHelper.bitmapToSquarePotRgbaBottomUp(
                                                        targetBitmap,
                                                        maxDimension = clampedCap,
                                                    )
                                                if (dialogDisposed.get() || !isActive) {
                                                    return@withContext null
                                                }
                                                pbrSynthesizer?.invoke(fullSize, fullRgba, targetParams)
                                                    ?: PbrMaterialSynthesizer.synthesize(
                                                        size = fullSize,
                                                        rgbaBottomUp = fullRgba,
                                                        params = targetParams,
                                                        reuseInputBuffer = true,
                                                    )
                                            } catch (ce: CancellationException) {
                                                throw ce
                                            } catch (_: IllegalStateException) {
                                                null
                                            }
                                        }
                                        if (
                                            fullMaps != null &&
                                            !dialogDisposed.get() &&
                                            capturedBitmap === targetBitmap &&
                                            !targetBitmap.isRecycled &&
                                            pbrParams == targetParams
                                        ) {
                                            delivered = true
                                            onPbrCaptured(fullMaps, "pbr_scan_$stamp")
                                        }
                                    } finally {
                                        pbrConfirming = false
                                        if (
                                            !delivered &&
                                            !dialogDisposed.get() &&
                                            capturedBitmap === targetBitmap &&
                                            !targetBitmap.isRecycled
                                        ) {
                                            pbrPreviewReloadNonce += 1
                                        }
                                    }
                                }
                            }
                        } else {
                            transferredBitmap.set(previewBmp)
                            onCaptured(previewBmp, "camera_texture_$stamp.png")
                        }
                    } else {
                        val cap = captureHandle ?: return@ThemedButton
                        captureBusy = true
                        cameraError = null
                        cap.takePicture(
                            onSuccess = { bmp ->
                                if (dialogDisposed.get()) {
                                    if (!bmp.isRecycled) bmp.recycle()
                                    return@takePicture
                                }
                                captureBusy = false
                                capturedBitmap = bmp
                                statusAnnouncement = ctx.getString(BuildStudioR.string.upload_camera_status_captured)
                                pendingPrimaryFocusRestore = true
                            },
                            onError = { err ->
                                if (dialogDisposed.get()) return@takePicture
                                captureBusy = false
                                cameraError = err.toUserFacingError(
                                    context = ctx,
                                    fallbackResId = ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device."),
                                    logTag = "CameraTextureCapture",
                                )
                            },
                        )
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .focusRequester(primaryActionFocusRequester)
                    .testTag(if (previewBmp != null) "camera_capture_use_btn" else "camera_capture_snap_btn"),
            ) {
                if (previewBmp != null) {
                    if (isConfirmBusy || isPbrBusy) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            modifier = Modifier.testTag("camera_capture_use_busy"),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (isPbrBusy) {
                                    BuildStudioR.string.upload_pbr_synthesizing
                                } else {
                                    BuildStudioR.string.upload_camera_encoding
                                },
                            ),
                        )
                    } else {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (mode == CameraCaptureMode.PBR_MATERIAL) {
                                    BuildStudioR.string.upload_pbr_use_material
                                } else {
                                    BuildStudioR.string.upload_camera_use_photo
                                },
                            ),
                        )
                    }
                } else {
                    if (captureBusy) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            modifier = Modifier.testTag("camera_capture_snap_busy"),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(BuildStudioR.string.upload_camera_capturing))
                    } else {
                        Icon(LinkpointIcons.Media.CameraSnapshot, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(BuildStudioR.string.upload_camera_snap))
                    }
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
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .size(0.dp)
                    .testTag("camera_capture_status_announcer")
                    .linkpointPoliteStatus(announcement = statusAnnouncement),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("camera_capture_dialog"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                val previewBmp = capturedBitmap?.takeUnless { it.isRecycled }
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
                            modifier = paneModifier.testTag("camera_capture_preview_pane"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            if (previewBmp != null) {
                                val activeDisplayBmp = if (mode == CameraCaptureMode.PBR_MATERIAL) {
                                    pbrChannelBitmap?.takeUnless { it.isRecycled } ?: previewBmp
                                } else {
                                    previewBmp
                                }
                                val imageBitmap = remember(activeDisplayBmp) { activeDisplayBmp.asImageBitmap() }
                                val channelLabel = if (mode == CameraCaptureMode.PBR_MATERIAL) {
                                    stringResource(pbrChannel.labelRes)
                                } else {
                                    null
                                }
                                val singlePreviewDescription = if (channelLabel != null) {
                                    stringResource(BuildStudioR.string.upload_camera_preview_channel_content_desc, channelLabel)
                                } else {
                                    stringResource(BuildStudioR.string.upload_camera_preview_content_desc)
                                }
                                val tileGridDescription = if (channelLabel != null) {
                                    stringResource(BuildStudioR.string.upload_camera_tile_grid_channel_content_desc, channelLabel)
                                } else {
                                    stringResource(BuildStudioR.string.upload_camera_tile_grid_content_desc)
                                }
                                ThemedSurface(
                                    containerColor = contentCs.surface,
                                    contentColor = contentCs.onSurface,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally).viewportBoundedAspectRatio(ratio = 1f, compactHeightFraction = 0.50f, minHeight = 140.dp)
                                        .clip(LocalLinkpointLook.current.cardShape)
                                        .testTag("camera_capture_preview_surface"),
                                ) {
                                    if (tilePreviewEnabled) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .semantics(mergeDescendants = true) {
                                                    contentDescription = tileGridDescription
                                                }
                                                .testTag("camera_capture_tile_grid"),
                                        ) {
                                            repeat(2) {
                                                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                                    repeat(2) {
                                                        Image(
                                                            bitmap = imageBitmap,
                                                            contentDescription = null,
                                                            contentScale = ContentScale.Crop,
                                                            modifier = Modifier.weight(1f).fillMaxSize(),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    } else {
                                        Image(
                                            bitmap = imageBitmap,
                                            contentDescription = singlePreviewDescription,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize().testTag("camera_capture_single_preview"),
                                        )
                                    }
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally).viewportBoundedAspectRatio(ratio = 1f, compactHeightFraction = 0.50f, minHeight = 140.dp)
                                        .clip(LocalLinkpointLook.current.cardShape)
                                        .background(Color.Black) // guardrail-allow-hardcoded-color: camera viewfinder backdrop stays black over the live preview in both themes
                                        .testTag("camera_capture_viewfinder"),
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
                                    // 1:1 square crop framing guide + rule-of-thirds grid overlay
                                    val highContrast = LocalHighContrastEnabled.current || LocalLinkpointLook.current.highContrast
                                    val extra = LocalLinkpoint.current
                                    val cropBorderColors = resolveViewportDualToneStrokeColors(
                                        strokeColor = Color.White, // guardrail-allow-hardcoded-color: framing grid stays white over the live camera preview in both themes
                                        preferredHalo = extra.reticleHalo,
                                        alternateHalo = contentCs.scrim,
                                        highContrast = highContrast,
                                        preferredHaloAlpha = 0.80f,
                                        preferredStrokeAlpha = 0.85f,
                                    )
                                    val ruleOfThirdsColors = resolveViewportDualToneStrokeColors(
                                        strokeColor = Color.White, // guardrail-allow-hardcoded-color: framing grid stays white over the live camera preview in both themes
                                        preferredHalo = extra.reticleHalo,
                                        alternateHalo = contentCs.scrim,
                                        highContrast = highContrast,
                                        preferredHaloAlpha = 0.80f,
                                        preferredStrokeAlpha = 0.65f,
                                    )
                                    Canvas(modifier = Modifier.fillMaxSize().testTag("camera_capture_framing_guide")) {
                                        val inset = size.minDimension * 0.04f
                                        val squareSize = size.minDimension - inset * 2f
                                        val topLeft = Offset((size.width - squareSize) / 2f, (size.height - squareSize) / 2f)
                                        val cropStrokeWidth = if (highContrast) 2.5.dp.toPx() else 2.dp.toPx()
                                        val cropHaloWidth = if (highContrast) 4.5.dp.toPx() else 4.dp.toPx()
                                        val gridStrokeWidth = if (highContrast) 1.5.dp.toPx() else 1.dp.toPx()
                                        val gridHaloWidth = if (highContrast) 3.dp.toPx() else 2.5.dp.toPx()
                                        drawRect(
                                            color = cropBorderColors.halo,
                                            topLeft = topLeft,
                                            size = Size(squareSize, squareSize),
                                            style = Stroke(width = cropHaloWidth),
                                        )
                                        drawRect(
                                            color = cropBorderColors.stroke,
                                            topLeft = topLeft,
                                            size = Size(squareSize, squareSize),
                                            style = Stroke(width = cropStrokeWidth),
                                        )
                                        val third = squareSize / 3f
                                        for (i in 1..2) {
                                            val vStart = Offset(topLeft.x + third * i, topLeft.y)
                                            val vEnd = Offset(topLeft.x + third * i, topLeft.y + squareSize)
                                            drawLine(
                                                color = ruleOfThirdsColors.halo,
                                                start = vStart,
                                                end = vEnd,
                                                strokeWidth = gridHaloWidth,
                                            )
                                            drawLine(
                                                color = ruleOfThirdsColors.stroke,
                                                start = vStart,
                                                end = vEnd,
                                                strokeWidth = gridStrokeWidth,
                                            )
                                            val hStart = Offset(topLeft.x, topLeft.y + third * i)
                                            val hEnd = Offset(topLeft.x + squareSize, topLeft.y + third * i)
                                            drawLine(
                                                color = ruleOfThirdsColors.halo,
                                                start = hStart,
                                                end = hEnd,
                                                strokeWidth = gridHaloWidth,
                                            )
                                            drawLine(
                                                color = ruleOfThirdsColors.stroke,
                                                start = hStart,
                                                end = hEnd,
                                                strokeWidth = gridStrokeWidth,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                    secondaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("camera_capture_controls_pane"),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            if (previewBmp != null) {
                                if (mode == CameraCaptureMode.PBR_MATERIAL) {
                                    ThemedFlowActionRow(
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp,
                                    ) {
                                        for (channel in PbrPreviewChannel.entries) {
                                            val isChannelSelected = pbrChannel == channel
                                            ThemedChip(
                                                selected = isChannelSelected,
                                                onClick = {
                                                    pbrChannel = channel
                                                    if (!pbrConfirming) {
                                                        if (pbrPreviewSourceRgba == null) {
                                                            pbrPreviewReloadNonce += 1
                                                        } else if (synthesizedPbrMaps == null) {
                                                            pbrSynthesisReloadNonce += 1
                                                        } else if (pbrChannelBitmap == null) {
                                                            pbrChannelReloadNonce += 1
                                                        }
                                                    }
                                                },
                                                label = { Text(stringResource(channel.labelRes)) },
                                                leadingIcon = if (isChannelSelected) {
                                                    { Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                                } else {
                                                    null
                                                },
                                                modifier = Modifier
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("camera_pbr_channel_${channel.tagSuffix}"),
                                            )
                                        }
                                    }
                                    val pbrControlsEnabled = !isConfirmBusy && !pbrConfirming
                                    PbrScannerSliderControls(
                                        params = pbrParams,
                                        enabled = pbrControlsEnabled,
                                        onParamsChange = { next ->
                                            if (pbrControlsEnabled) {
                                                pbrParams = next
                                                if (pbrPreviewSourceRgba == null) {
                                                    pbrPreviewReloadNonce += 1
                                                }
                                            }
                                        },
                                    )
                                }
                                ThemedFlowActionRow(
                                    horizontalSpacing = density.listSpacing,
                                    verticalSpacing = 6.dp,
                                ) {
                                    ThemedChip(
                                        selected = tilePreviewEnabled,
                                        onClick = {
                                            val nextEnabled = !tilePreviewEnabled
                                            tilePreviewEnabled = nextEnabled
                                            statusAnnouncement = ctx.getString(
                                                if (nextEnabled) {
                                                    BuildStudioR.string.upload_camera_status_tile_on
                                                } else {
                                                    BuildStudioR.string.upload_camera_status_tile_off
                                                },
                                            )
                                        },
                                        label = { Text(stringResource(BuildStudioR.string.upload_camera_tile_preview)) },
                                        leadingIcon = {
                                            Icon(
                                                if (tilePreviewEnabled) LinkpointIcons.Status.Confirm else LinkpointIcons.Nav.TilesGrid,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_tile_toggle"),
                                    )
                                    ThemedButton(
                                        enabled = !isConfirmBusy,
                                        onClick = {
                                            pbrConfirmJob?.cancel()
                                            pbrConfirmJob = null
                                            pbrConfirming = false
                                            capturedBitmap = null
                                            tilePreviewEnabled = false
                                            pbrPreviewSourceRgba = null
                                            synthesizedPbrMaps = null
                                            statusAnnouncement = ctx.getString(BuildStudioR.string.upload_camera_status_retake)
                                            pendingPrimaryFocusRestore = true
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_retake_btn"),
                                    ) {
                                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(stringResource(BuildStudioR.string.upload_camera_retake))
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(BuildStudioR.string.upload_camera_frame_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                                val lensStateDescription = stringResource(
                                    if (useFrontCamera) {
                                        BuildStudioR.string.upload_camera_lens_front
                                    } else {
                                        BuildStudioR.string.upload_camera_lens_back
                                    },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (twoColumn) Arrangement.Start else Arrangement.End,
                                ) {
                                    ThemedButton(
                                        onClick = {
                                            val nextFront = !useFrontCamera
                                            useFrontCamera = nextFront
                                            statusAnnouncement = ctx.getString(
                                                if (nextFront) {
                                                    BuildStudioR.string.upload_camera_status_lens_front
                                                } else {
                                                    BuildStudioR.string.upload_camera_status_lens_back
                                                },
                                            )
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        stateDescription = lensStateDescription,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_flip_btn"),
                                    ) {
                                        Icon(LinkpointIcons.Media.CameraSwitch, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                                        Text(viewerStringResource("upload_camera_flip", "Flip Camera"))
                                    }
                                }
                            }

                            cameraError?.let { err ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.BadgeAlert,
                                        contentDescription = null,
                                        tint = contentCs.error,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = err,
                                        color = contentCs.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier
                                            .weight(1f)
                                            .linkpointAssertiveAlert()
                                            .testTag("camera_capture_error"),
                                    )
                                    ThemedButton(
                                        onClick = {
                                            cameraError = null
                                            bindRetryNonce++
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_retry_btn"),
                                    ) {
                                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                        Text(viewerStringResource("upload_camera_retry", "Retry"))
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PbrScannerSliderControls(
    params: PbrSynthesisParams,
    onParamsChange: (PbrSynthesisParams) -> Unit,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val readouts = formatPbrSliderReadouts(params, locale = activeLocale)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        PbrParamSliderRow(
            label = stringResource(BuildStudioR.string.upload_pbr_seam_blend),
            valueText = readouts.seamBlendText,
            value = params.seamBlendWidth,
            valueRange = 0f..0.5f,
            tag = "camera_pbr_seam_blend",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(seamBlendWidth = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(BuildStudioR.string.upload_pbr_normal_strength),
            valueText = readouts.normalStrengthText,
            value = params.normalStrength,
            valueRange = 0f..6f,
            tag = "camera_pbr_normal_strength",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(normalStrength = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(BuildStudioR.string.upload_pbr_roughness_bias),
            valueText = readouts.roughnessBiasText,
            value = params.roughnessBias,
            valueRange = 0f..1f,
            tag = "camera_pbr_roughness",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(roughnessBias = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(BuildStudioR.string.upload_pbr_metallic),
            valueText = readouts.metallicFactorText,
            value = params.metallicFactor,
            valueRange = 0f..1f,
            tag = "camera_pbr_metallic",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(metallicFactor = it)) },
        )
        val invertNormalYLabel = stringResource(BuildStudioR.string.upload_pbr_invert_normal_y)
        AdaptiveCompactEntityHeader(
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            title = {
                Text(
                    text = invertNormalYLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface,
                )
            },
            trailing = {
                ThemedSwitch(
                    checked = params.invertNormalY,
                    onCheckedChange = { onParamsChange(params.copy(invertNormalY = it)) },
                    enabled = enabled,
                    modifier =
                    Modifier
                        .testTag("camera_pbr_invert_normal_y")
                        .semantics { contentDescription = invertNormalYLabel },
                )
            },
        )
    }
}

@Composable
private fun PbrParamSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    tag: String,
    onValueChange: (Float) -> Unit,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        ThemedAdaptiveKeyValueRow(
            labelWeight = 0.55f,
            valueWeight = 0.45f,
            rowVerticalAlignment = Alignment.CenterVertically,
            stackWidthThreshold = 260.dp,
            label = { labelModifier ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface,
                    modifier = labelModifier,
                )
            },
            value = { valueModifier ->
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = valueModifier,
                )
            },
        )
        ThemedSlider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    contentDescription = label
                    stateDescription = valueText
                }
                .testTag(tag),
        )
    }
}
