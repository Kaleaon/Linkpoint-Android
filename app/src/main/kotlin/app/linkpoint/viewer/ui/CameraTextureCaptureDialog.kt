package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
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
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import android.util.Size as AndroidSize

/** Maximum square power-of-two edge used for interactive PBR slider preview synthesis. */
internal const val PBR_INTERACTIVE_PREVIEW_MAX_DIMENSION: Int = 256

/** Debounce interval for interactive PBR slider drags before re-synthesizing preview maps. */
internal const val PBR_SLIDER_DEBOUNCE_MS: Long = 135L

/** Capture mode for [CameraTextureCaptureDialog]. */
internal enum class CameraCaptureMode {
    /** Single raw diffuse bitmap capture for legacy textures and standard image uploads. */
    DIFFUSE_TEXTURE,

    /** On-device seamless PBR material scanner synthesizing Base Color, Normal, and packed ORM maps. */
    PBR_MATERIAL,
}

/** Preview channel displayed inside [CameraTextureCaptureDialog] when in [CameraCaptureMode.PBR_MATERIAL]. */
internal enum class PbrPreviewChannel(
    val tagSuffix: String,
    val labelRes: Int,
) {
    BASE_COLOR(tagSuffix = "base_color", labelRes = R.string.upload_pbr_channel_base_color),
    NORMAL(tagSuffix = "normal", labelRes = R.string.upload_pbr_channel_normal),
    ROUGHNESS(tagSuffix = "roughness", labelRes = R.string.upload_pbr_channel_roughness),
    OCCLUSION(tagSuffix = "occlusion", labelRes = R.string.upload_pbr_channel_occlusion),
}

internal fun buildCameraCaptureResolutionSelector(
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

internal fun decodeAndCropCapturedJpeg(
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

internal interface CameraCaptureHandle {
    fun takePicture(
        onSuccess: (Bitmap) -> Unit,
        onError: (Throwable) -> Unit,
    )
}

internal typealias CameraSessionBinder = (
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
                    .setResolutionSelector(buildCameraCaptureResolutionSelector(clampedCap))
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
                    object : CameraCaptureHandle {
                        override fun takePicture(
                            onSuccess: (Bitmap) -> Unit,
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
                                            decodeAndCropCapturedJpeg(
                                                bytes = bytes,
                                                rotationDegrees = rotation,
                                                maxDimension = clampedCap,
                                                decodeFailureMessage =
                                                ctx.getString(R.string.upload_camera_decode_failed),
                                            )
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

/** Snapshot of resident PBR preview buffers in [CameraTextureCaptureDialog] for diagnostics and tests. */
internal data class PbrPreviewBufferSnapshot(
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
internal fun CameraTextureCaptureDialog(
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
    val cs = MaterialTheme.colorScheme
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
                                                    imageCapture.takePicture(
                                                        executor,
                                                        object : ImageCapture.OnImageCapturedCallback() {
                                                            override fun onCaptureSuccess(image: ImageProxy) {
                                                                if (disposed.get()) {
                                                                    image.close()
                                                                    return
                                                                }
                                                                val result = runCatching {
                                                                    val rotation = image.imageInfo.rotationDegrees
                                                                    val buffer = image.planes[0].buffer
                                                                    val bytes = ByteArray(buffer.remaining())
                                                                    val _ = buffer.get(bytes)
                                                                    decodeAndCropCapturedJpeg(
                                                                        bytes = bytes,
                                                                        rotationDegrees = rotation,
                                                                        maxDimension = clampedCap,
                                                                        decodeFailureMessage =
                                                                        ctx.getString(
                                                                            R.string.upload_camera_decode_failed,
                                                                        ),
                                                                    )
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
                        fallbackResId = R.string.upload_camera_unavailable,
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

    ThemedDialog(
        title = stringResource(
            if (mode == CameraCaptureMode.PBR_MATERIAL) {
                R.string.upload_pbr_dialog_title
            } else {
                R.string.upload_camera_dialog_title
            },
        ),
        onDismissRequest = {
            if (!isConfirmBusy) {
                onDismiss()
            }
        },
        canDismiss = !isConfirmBusy,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        restoreFocusRequester = restoreFocusRequester,
        dismissButton = {
            ThemedButton(
                enabled = !isConfirmBusy,
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_cancel_btn"),
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
        confirmButton = {
            val previewBmp = capturedBitmap?.takeUnless { it.isRecycled }
            if (previewBmp != null) {
                val activeMaps = synthesizedPbrMaps
                val isPbrBusy = mode == CameraCaptureMode.PBR_MATERIAL && (pbrSynthesizing || pbrConfirming)
                val canConfirmPbr = mode != CameraCaptureMode.PBR_MATERIAL ||
                    ((activeMaps != null || pbrPreviewTrimmed) && !pbrSynthesizing && !pbrConfirming)
                ThemedButton(
                    enabled = !isConfirmBusy && canConfirmPbr,
                    onClick = {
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
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_use_btn"),
                ) {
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
                                    R.string.upload_pbr_synthesizing
                                } else {
                                    R.string.upload_camera_encoding
                                },
                            ),
                        )
                    } else {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (mode == CameraCaptureMode.PBR_MATERIAL) {
                                    R.string.upload_pbr_use_material
                                } else {
                                    R.string.upload_camera_use_photo
                                },
                            ),
                        )
                    }
                }
            } else {
                ThemedButton(
                    enabled = captureHandle != null && !captureBusy,
                    onClick = {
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
                            },
                            onError = { err ->
                                if (dialogDisposed.get()) return@takePicture
                                captureBusy = false
                                cameraError = err.toUserFacingError(
                                    context = ctx,
                                    fallbackResId = R.string.upload_camera_unavailable,
                                    logTag = "CameraTextureCapture",
                                )
                            },
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_snap_btn"),
                ) {
                    if (captureBusy) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            modifier = Modifier.testTag("camera_capture_snap_busy"),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.upload_camera_capturing))
                    } else {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.upload_camera_snap))
                    }
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("camera_capture_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val previewBmp = capturedBitmap?.takeUnless { it.isRecycled }
            if (previewBmp != null) {
                val activeDisplayBmp = if (mode == CameraCaptureMode.PBR_MATERIAL) {
                    pbrChannelBitmap?.takeUnless { it.isRecycled } ?: previewBmp
                } else {
                    previewBmp
                }
                val imageBitmap = remember(activeDisplayBmp) { activeDisplayBmp.asImageBitmap() }
                ThemedSurface(
                    shape = MaterialTheme.shapes.medium,
                    containerColor = cs.surface,
                    contentColor = cs.onSurface,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .testTag("camera_capture_preview_surface"),
                ) {
                    if (tilePreviewEnabled) {
                        Column(modifier = Modifier.fillMaxSize().testTag("camera_capture_tile_grid")) {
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
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (mode == CameraCaptureMode.PBR_MATERIAL) {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        for (channel in PbrPreviewChannel.entries) {
                            ThemedChip(
                                selected = pbrChannel == channel,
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
                        onClick = { tilePreviewEnabled = !tilePreviewEnabled },
                        label = { Text(stringResource(R.string.upload_camera_tile_preview)) },
                        leadingIcon = { Icon(LinkpointIcons.Nav.TilesGrid, contentDescription = null, modifier = Modifier.size(16.dp)) },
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
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_retake_btn"),
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(R.string.upload_camera_retake))
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.upload_camera_frame_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(MaterialTheme.shapes.medium)
                        .background(Color.Black) // guardrail-allow-hardcoded-color: camera viewfinder backdrop stays black over the live preview in both themes
                        .testTag("camera_capture_viewfinder"),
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
                    // 1:1 square crop framing guide + rule-of-thirds grid overlay
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val inset = size.minDimension * 0.04f
                        val squareSize = size.minDimension - inset * 2f
                        val topLeft = Offset((size.width - squareSize) / 2f, (size.height - squareSize) / 2f)
                        drawRect(
                            color = Color.White.copy(alpha = 0.85f), // guardrail-allow-hardcoded-color: framing grid stays white over the live camera preview in both themes
                            topLeft = topLeft,
                            size = Size(squareSize, squareSize),
                            style = Stroke(width = 2.dp.toPx()),
                        )
                        val third = squareSize / 3f
                        for (i in 1..2) {
                            drawLine(
                                color = Color.White.copy(alpha = 0.35f), // guardrail-allow-hardcoded-color: framing grid stays white over the live camera preview in both themes
                                start = Offset(topLeft.x + third * i, topLeft.y),
                                end = Offset(topLeft.x + third * i, topLeft.y + squareSize),
                                strokeWidth = 1.dp.toPx(),
                            )
                            drawLine(
                                color = Color.White.copy(alpha = 0.35f), // guardrail-allow-hardcoded-color: framing grid stays white over the live camera preview in both themes
                                start = Offset(topLeft.x, topLeft.y + third * i),
                                end = Offset(topLeft.x + squareSize, topLeft.y + third * i),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    ThemedButton(
                        onClick = { useFrontCamera = !useFrontCamera },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_flip_btn"),
                    ) {
                        Icon(Icons.Filled.Cameraswitch, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.upload_camera_flip))
                    }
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
                        modifier = Modifier.weight(1f).testTag("camera_capture_error"),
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
                        Text(stringResource(R.string.upload_camera_retry))
                    }
                }
            }
        }
    }
}

internal data class PbrSliderReadouts(
    val seamBlendText: String,
    val normalStrengthText: String,
    val roughnessBiasText: String,
    val metallicFactorText: String,
)

internal fun formatPbrSliderReadouts(
    params: PbrSynthesisParams,
    locale: Locale = Locale.getDefault(),
): PbrSliderReadouts = PbrSliderReadouts(
    seamBlendText = LocaleFormatters.formatDecimal(
        value = params.seamBlendWidth * 100f,
        decimals = 0,
        template = "%s%%",
        locale = locale,
    ),
    normalStrengthText = LocaleFormatters.formatDecimal(
        value = params.normalStrength,
        decimals = 1,
        locale = locale,
    ),
    roughnessBiasText = LocaleFormatters.formatDecimal(
        value = params.roughnessBias,
        decimals = 2,
        locale = locale,
    ),
    metallicFactorText = LocaleFormatters.formatDecimal(
        value = params.metallicFactor,
        decimals = 2,
        locale = locale,
    ),
)

internal interface CameraColorSessionHandle {
    val hasTorch: Boolean
    fun setTorchEnabled(enabled: Boolean)
}

internal typealias CameraColorSessionBinder = (
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    analysisExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    isFrozen: AtomicBoolean,
    onSample: (CameraColorFrameSample) -> Unit,
    onBound: (CameraColorSessionHandle) -> Unit,
    onError: (Throwable) -> Unit,
) -> () -> Unit

private fun buildColorAnalysisResolutionSelector(): ResolutionSelector = ResolutionSelector.Builder()
    .setResolutionStrategy(
        ResolutionStrategy(
            AndroidSize(320, 240),
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
        ),
    )
    .build()

private fun defaultCameraColorSessionBinder(
    previewView: PreviewView,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    analysisExecutor: ExecutorService,
    dialogDisposed: AtomicBoolean,
    isFrozen: AtomicBoolean,
    onSample: (CameraColorFrameSample) -> Unit,
    onBound: (CameraColorSessionHandle) -> Unit,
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
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(buildColorAnalysisResolutionSelector())
                    .build()
                analysis.setAnalyzer(analysisExecutor) { image ->
                    try {
                        if (effectDisposed || dialogDisposed.get() || isFrozen.get()) {
                            return@setAnalyzer
                        }
                        val sample = BuildStudioColorSamplerLogic.analyzeImageProxy(image)
                            ?: return@setAnalyzer
                        mainExecutor.execute {
                            if (!effectDisposed && !dialogDisposed.get() && !isFrozen.get()) {
                                onSample(sample)
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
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
                val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                val hasFlash = camera.cameraInfo.hasFlashUnit() && selector == CameraSelector.DEFAULT_BACK_CAMERA
                onBound(
                    object : CameraColorSessionHandle {
                        override val hasTorch: Boolean = hasFlash
                        override fun setTorchEnabled(enabled: Boolean) {
                            if (hasFlash && !effectDisposed && !dialogDisposed.get()) {
                                val _ = runCatching { camera.cameraControl.enableTorch(enabled) }
                            }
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

@Composable
private fun PbrScannerSliderControls(
    params: PbrSynthesisParams,
    onParamsChange: (PbrSynthesisParams) -> Unit,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val readouts = formatPbrSliderReadouts(params)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_seam_blend),
            valueText = readouts.seamBlendText,
            value = params.seamBlendWidth,
            valueRange = 0f..0.5f,
            tag = "camera_pbr_seam_blend",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(seamBlendWidth = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_normal_strength),
            valueText = readouts.normalStrengthText,
            value = params.normalStrength,
            valueRange = 0f..6f,
            tag = "camera_pbr_normal_strength",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(normalStrength = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_roughness_bias),
            valueText = readouts.roughnessBiasText,
            value = params.roughnessBias,
            valueRange = 0f..1f,
            tag = "camera_pbr_roughness",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(roughnessBias = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_metallic),
            valueText = readouts.metallicFactorText,
            value = params.metallicFactor,
            valueRange = 0f..1f,
            tag = "camera_pbr_metallic",
            enabled = enabled,
            onValueChange = { onParamsChange(params.copy(metallicFactor = it)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val invertNormalYLabel = stringResource(R.string.upload_pbr_invert_normal_y)
            Text(
                text = invertNormalYLabel,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
            )
            ThemedSwitch(
                checked = params.invertNormalY,
                onCheckedChange = { onParamsChange(params.copy(invertNormalY = it)) },
                enabled = enabled,
                modifier = Modifier
                    .testTag("camera_pbr_invert_normal_y")
                    .semantics { contentDescription = invertNormalYLabel },
            )
        }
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
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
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

/**
 * Live CameraX color eyedropper dialog using `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`).
 *
 * Averages the center reticle off the main thread, supports freezing a frame to extract up to 5
 * dominant palette swatches, toggling front/rear camera and torch, and degrades gracefully when
 * camera permission is denied or camera hardware is unavailable.
 */
@Composable
internal fun CameraColorEyedropperDialog(
    hasCameraHardware: Boolean,
    cameraPermissionGranted: Boolean,
    cameraPermissionDenied: Boolean,
    onRequestCameraPermission: () -> Unit,
    onColorSelected: (SampledSrgbColor) -> Unit,
    onDismiss: () -> Unit,
    onFallbackToViewport: (() -> Unit)? = null,
    onFallbackToManualPicker: (() -> Unit)? = null,
    cameraSessionBinder: CameraColorSessionBinder? = null,
    isCameraPermissionPermanentlyDenied: Boolean = false,
    onOpenAppSettings: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val dialogDisposed = remember { AtomicBoolean(false) }
    val isFrozenFlag = remember { AtomicBoolean(false) }

    var useFrontCamera by remember { mutableStateOf(false) }
    var torchEnabled by remember { mutableStateOf(false) }
    var isFrozen by remember { mutableStateOf(false) }
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var sessionHandle by remember { mutableStateOf<CameraColorSessionHandle?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var liveSample by remember { mutableStateOf<CameraColorFrameSample?>(null) }
    var dominantPalette by remember { mutableStateOf<List<SampledSrgbColor>>(emptyList()) }

    val activeColor = liveSample?.centerColor ?: SampledSrgbColor.WHITE
    val canRunCamera = hasCameraHardware && cameraPermissionGranted

    DisposableEffect(Unit) {
        onDispose {
            dialogDisposed.set(true)
            sessionHandle?.setTorchEnabled(false)
            analysisExecutor.shutdown()
        }
    }

    DisposableEffect(canRunCamera, previewView, lifecycleOwner, useFrontCamera, cameraSessionBinder) {
        val activePreview = previewView
        if (!canRunCamera || activePreview == null) {
            sessionHandle = null
            onDispose {}
        } else {
            val binder = cameraSessionBinder ?: ::defaultCameraColorSessionBinder
            val unbind = binder(
                activePreview,
                lifecycleOwner,
                useFrontCamera,
                analysisExecutor,
                dialogDisposed,
                isFrozenFlag,
                { sample -> liveSample = sample },
                { handle ->
                    sessionHandle = handle
                    cameraError = null
                    if (torchEnabled && handle.hasTorch && !useFrontCamera) {
                        handle.setTorchEnabled(true)
                    } else if (!handle.hasTorch || useFrontCamera) {
                        torchEnabled = false
                    }
                },
                { err ->
                    sessionHandle = null
                    cameraError = err.toUserFacingError(
                        context = ctx,
                        fallbackResId = R.string.upload_camera_unavailable,
                        logTag = "CameraTextureCapture",
                    )
                },
            )
            onDispose {
                sessionHandle?.setTorchEnabled(false)
                sessionHandle = null
                unbind()
            }
        }
    }

    fun toggleFreeze() {
        val nextFrozen = !isFrozen
        isFrozen = nextFrozen
        isFrozenFlag.set(nextFrozen)
        if (nextFrozen) {
            val grid = liveSample?.gridArgbSamples
            if (grid != null && grid.isNotEmpty()) {
                val mainExecutor = ctx.mainExecutor
                if (!analysisExecutor.isShutdown) {
                    analysisExecutor.execute {
                        val extracted = BuildStudioColorSamplerLogic.extractDominantPalette(
                            argbSamples = grid,
                            maxSwatches = BuildStudioColorSamplerLogic.MAX_DOMINANT_PALETTE_SWATCHES,
                        )
                        mainExecutor.execute {
                            if (!dialogDisposed.get() && isFrozenFlag.get()) {
                                dominantPalette = extracted
                            }
                        }
                    }
                } else {
                    dominantPalette = BuildStudioColorSamplerLogic.extractDominantPalette(
                        argbSamples = grid,
                        maxSwatches = BuildStudioColorSamplerLogic.MAX_DOMINANT_PALETTE_SWATCHES,
                    )
                }
            } else {
                dominantPalette = listOf(activeColor)
            }
        } else {
            dominantPalette = emptyList()
        }
    }

    val hexLabel = activeColor.toHexString()
    val rgbLabel = stringResource(
        R.string.world_build_studio_rgb_channels,
        activeColor.red8,
        activeColor.green8,
        activeColor.blue8,
    )

    ThemedDialog(
        title = stringResource(R.string.world_build_studio_camera_eyedropper_title),
        onDismissRequest = onDismiss,
        maxWidth = 520.dp,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("camera_eyedropper_cancel_btn"),
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
        confirmButton = if (canRunCamera && cameraError == null) {
            {
                ThemedButton(
                    onClick = { onColorSelected(activeColor) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("camera_eyedropper_apply_btn"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(R.string.world_build_studio_eyedropper_apply_color))
                }
            }
        } else {
            null
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("camera_color_eyedropper_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (!hasCameraHardware || !cameraPermissionGranted || cameraError != null) {
                CameraEyedropperFallbackContent(
                    hasCameraHardware = hasCameraHardware,
                    cameraPermissionGranted = cameraPermissionGranted,
                    cameraPermissionDenied = cameraPermissionDenied,
                    cameraError = cameraError,
                    onRequestCameraPermission = onRequestCameraPermission,
                    onFallbackToViewport = onFallbackToViewport,
                    onFallbackToManualPicker = onFallbackToManualPicker,
                    isCameraPermissionPermanentlyDenied = isCameraPermissionPermanentlyDenied,
                    onOpenAppSettings = onOpenAppSettings,
                )
            } else {
                // Live CameraX viewfinder with center reticle and live averaged swatch ring
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.scrim,
                    shape = MaterialTheme.shapes.medium,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .testTag("camera_eyedropper_viewfinder"),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        AndroidView(
                            factory = { viewCtx ->
                                PreviewView(viewCtx).apply {
                                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                    scaleType = PreviewView.ScaleType.FILL_CENTER
                                    previewView = this
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val ringRadius = 26.dp.toPx()
                            drawCircle(
                                color = cs.scrim.copy(alpha = 0.6f),
                                radius = ringRadius + 4.dp.toPx(),
                                center = center,
                                style = Stroke(width = 3.dp.toPx()),
                            )
                            drawCircle(
                                color = Color(activeColor.r, activeColor.g, activeColor.b, 1f),
                                radius = ringRadius,
                                center = center,
                                style = Stroke(width = 6.dp.toPx()),
                            )
                            drawCircle(
                                color = cs.inverseOnSurface,
                                radius = 3.dp.toPx(),
                                center = center,
                            )
                        }
                    }
                }

                // Live hex/RGB readout bar
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.medium,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("camera_eyedropper_readout"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.cardPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = Color(activeColor.r, activeColor.g, activeColor.b, 1f),
                            shape = LocalLinkpointLook.current.badgeShape,
                            borderColor = cs.outline,
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("camera_eyedropper_live_swatch"),
                        ) {}
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = hexLabel,
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                modifier = Modifier.testTag("camera_eyedropper_hex_readout"),
                            )
                            Text(
                                text = rgbLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.testTag("camera_eyedropper_rgb_readout"),
                            )
                        }
                    }
                }

                // Controls: Lock/Freeze, Switch Camera, Torch
                ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                    ThemedButton(
                        onClick = { toggleFreeze() },
                        variant = if (isFrozen) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { selected = isFrozen }
                            .testTag("camera_eyedropper_freeze_btn"),
                    ) {
                        Icon(
                            imageVector = if (isFrozen) Icons.Filled.LockOpen else LinkpointIcons.System.Locked,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            stringResource(
                                if (isFrozen) {
                                    R.string.world_build_studio_camera_eyedropper_unfreeze
                                } else {
                                    R.string.world_build_studio_camera_eyedropper_freeze
                                },
                            ),
                        )
                    }
                    ThemedButton(
                        onClick = {
                            if (!useFrontCamera && torchEnabled) {
                                torchEnabled = false
                                sessionHandle?.setTorchEnabled(false)
                            }
                            useFrontCamera = !useFrontCamera
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("camera_eyedropper_switch_camera"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cameraswitch,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_build_studio_camera_eyedropper_switch_camera))
                    }
                    if (sessionHandle?.hasTorch == true && !useFrontCamera) {
                        ThemedButton(
                            onClick = {
                                val nextTorch = !torchEnabled
                                torchEnabled = nextTorch
                                sessionHandle?.setTorchEnabled(nextTorch)
                            },
                            variant = if (torchEnabled) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { selected = torchEnabled }
                                .testTag("camera_eyedropper_torch_btn"),
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Filled.FlashOn else LinkpointIcons.Status.ScriptsDisabled,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(R.string.world_build_studio_camera_eyedropper_torch))
                        }
                    }
                }

                // Extracted dominant palette chips when frame is frozen
                if (isFrozen && dominantPalette.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("camera_eyedropper_palette_section"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.world_build_studio_camera_eyedropper_palette_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            dominantPalette.forEachIndexed { index, swatch ->
                                val swatchDesc = stringResource(
                                    R.string.world_build_studio_eyedropper_swatch_cd,
                                    swatch.toHexString(),
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .audioClickable(role = Role.Button) {
                                            onColorSelected(swatch)
                                        }
                                        .semantics { contentDescription = swatchDesc }
                                        .testTag("camera_eyedropper_palette_chip_$index"),
                                ) {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.TILE,
                                        containerColor = Color(swatch.r, swatch.g, swatch.b, 1f),
                                        shape = LocalLinkpointLook.current.badgeShape,
                                        borderColor = cs.outline,
                                        modifier = Modifier.size(36.dp),
                                    ) {}
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraEyedropperFallbackContent(
    hasCameraHardware: Boolean,
    cameraPermissionGranted: Boolean,
    cameraPermissionDenied: Boolean,
    cameraError: String?,
    onRequestCameraPermission: () -> Unit,
    onFallbackToViewport: (() -> Unit)?,
    onFallbackToManualPicker: (() -> Unit)? = null,
    isCameraPermissionPermanentlyDenied: Boolean = false,
    onOpenAppSettings: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val fallbackMessage = when {
        !hasCameraHardware -> stringResource(R.string.world_build_studio_camera_eyedropper_no_hardware)
        cameraError != null -> cameraError
        cameraPermissionDenied -> stringResource(R.string.world_build_studio_camera_eyedropper_permission_denied)
        else -> stringResource(R.string.world_build_studio_camera_eyedropper_permission_required)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        borderColor = cs.outlineVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("camera_eyedropper_fallback_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = fallbackMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("camera_eyedropper_fallback_message"),
            )
            ThemedFlowActionRow(modifier = Modifier.fillMaxWidth()) {
                if (hasCameraHardware && !cameraPermissionGranted && cameraError == null) {
                    if (isCameraPermissionPermanentlyDenied && onOpenAppSettings != null) {
                        ThemedButton(
                            onClick = onOpenAppSettings,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("camera_eyedropper_open_settings_btn"),
                        ) {
                            Text(stringResource(R.string.mic_permission_recovery_open_settings))
                        }
                    } else {
                        ThemedButton(
                            onClick = onRequestCameraPermission,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("camera_eyedropper_grant_permission_btn"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_camera_eyedropper_grant_permission))
                        }
                    }
                }
                if (onFallbackToViewport != null) {
                    ThemedButton(
                        onClick = onFallbackToViewport,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("camera_eyedropper_fallback_viewport_btn"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Colorize,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_build_studio_viewport_eyedropper_label))
                    }
                }
                if (onFallbackToManualPicker != null) {
                    ThemedButton(
                        onClick = onFallbackToManualPicker,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("camera_eyedropper_fallback_manual_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.ThemeStudio,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.outfits_color_manual_swatch_fallback))
                    }
                }
            }
        }
    }
}

private const val LOUPE_NUDGE_STEP = 0.03f
private const val LOUPE_ZOOM_FACTOR = 4f

/**
 * Full-frame touch-drag viewport color loupe dialog over a frozen `WorldSurfaceView` snapshot.
 *
 * Samples a 3x3 pixel average around the touch coordinate, renders a magnified loupe circle
 * offset above the finger, and commits the sampled sRGB color when the user releases a drag
 * or taps Apply. Recycles [snapshotBitmap] on close/cancel when [recycleOnDispose] is true.
 */
@Composable
internal fun ViewportColorLoupeDialog(
    snapshotBitmap: Bitmap,
    onColorSelected: (SampledSrgbColor) -> Unit,
    onDismiss: () -> Unit,
    recycleOnDispose: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    DisposableEffect(snapshotBitmap, recycleOnDispose) {
        onDispose {
            if (recycleOnDispose && !snapshotBitmap.isRecycled) {
                snapshotBitmap.recycle()
            }
        }
    }

    val imageBitmap = remember(snapshotBitmap) { snapshotBitmap.asImageBitmap() }
    val bitmapAspect = remember(snapshotBitmap) {
        val w = snapshotBitmap.width.coerceAtLeast(1).toFloat()
        val h = snapshotBitmap.height.coerceAtLeast(1).toFloat()
        (w / h).coerceIn(0.45f, 2.2f)
    }

    var normX by remember(snapshotBitmap) { mutableFloatStateOf(0.5f) }
    var normY by remember(snapshotBitmap) { mutableFloatStateOf(0.5f) }
    var isDragging by remember(snapshotBitmap) { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var sampledColor by remember(snapshotBitmap) {
        mutableStateOf(BuildStudioColorSamplerLogic.sampleBitmap3x3Average(snapshotBitmap, 0.5f, 0.5f))
    }

    fun updateSampleAt(nextNormX: Float, nextNormY: Float) {
        val clampedX = nextNormX.coerceIn(0f, 1f)
        val clampedY = nextNormY.coerceIn(0f, 1f)
        normX = clampedX
        normY = clampedY
        sampledColor = BuildStudioColorSamplerLogic.sampleBitmap3x3Average(
            bitmap = snapshotBitmap,
            normX = clampedX,
            normY = clampedY,
        )
    }

    fun updateSampleFromOffset(offset: Offset) {
        val w = canvasSize.width.coerceAtLeast(1).toFloat()
        val h = canvasSize.height.coerceAtLeast(1).toFloat()
        updateSampleAt(offset.x / w, offset.y / h)
    }

    val surfaceDesc = stringResource(R.string.world_build_studio_viewport_loupe_surface_desc)
    val hexLabel = sampledColor.toHexString()
    val rgbLabel = stringResource(
        R.string.world_build_studio_rgb_channels,
        sampledColor.red8,
        sampledColor.green8,
        sampledColor.blue8,
    )
    val stateDesc = stringResource(
        R.string.world_build_studio_eyedropper_live_readout_desc,
        hexLabel,
        sampledColor.red8,
        sampledColor.green8,
        sampledColor.blue8,
    )

    ThemedDialog(
        title = stringResource(R.string.world_build_studio_viewport_loupe_title),
        subtitle = stringResource(R.string.world_build_studio_viewport_loupe_hint),
        onDismissRequest = onDismiss,
        maxWidth = 640.dp,
        maxHeight = 760.dp,
        widthFraction = 0.96f,
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("viewport_loupe_cancel_btn"),
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onColorSelected(sampledColor) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("viewport_loupe_apply_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(R.string.world_build_studio_eyedropper_apply_color))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("viewport_color_loupe_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // Compact live color readout bar
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium,
                borderColor = cs.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("viewport_loupe_readout_bar"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = Color(sampledColor.r, sampledColor.g, sampledColor.b, 1f),
                        shape = LocalLinkpointLook.current.badgeShape,
                        borderColor = cs.outline,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("viewport_loupe_swatch_preview"),
                    ) {}
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = hexLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                            modifier = Modifier.testTag("viewport_loupe_hex_readout"),
                        )
                        Text(
                            text = rgbLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("viewport_loupe_rgb_readout"),
                        )
                    }
                }
            }

            // Interactive frozen viewport frame with touch-drag magnified loupe
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.scrim,
                shape = MaterialTheme.shapes.medium,
                borderColor = cs.outlineVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(bitmapAspect),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .onSizeChanged { canvasSize = it }
                            .linkpointDpadCapture(
                                baseStateDescription = stateDesc,
                                onCapturedKeyEvent = { event ->
                                    if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                                    when (event.key) {
                                        Key.DirectionLeft -> {
                                            updateSampleAt(normX - LOUPE_NUDGE_STEP, normY)
                                            true
                                        }

                                        Key.DirectionRight -> {
                                            updateSampleAt(normX + LOUPE_NUDGE_STEP, normY)
                                            true
                                        }

                                        Key.DirectionUp -> {
                                            updateSampleAt(normX, normY - LOUPE_NUDGE_STEP)
                                            true
                                        }

                                        Key.DirectionDown -> {
                                            updateSampleAt(normX, normY + LOUPE_NUDGE_STEP)
                                            true
                                        }

                                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                                            onColorSelected(sampledColor)
                                            true
                                        }

                                        else -> false
                                    }
                                },
                            )
                            .pointerInput(snapshotBitmap) {
                                detectTapGestures { offset ->
                                    updateSampleFromOffset(offset)
                                }
                            }
                            .pointerInput(snapshotBitmap) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        isDragging = true
                                        updateSampleFromOffset(startOffset)
                                    },
                                    onDragEnd = {
                                        isDragging = false
                                        onColorSelected(sampledColor)
                                    },
                                    onDragCancel = {
                                        isDragging = false
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        updateSampleFromOffset(change.position)
                                    },
                                )
                            }
                            .semantics {
                                contentDescription = surfaceDesc
                                stateDescription = stateDesc
                            }
                            .testTag("viewport_loupe_canvas"),
                    ) {
                        val dstW = size.width.roundToInt().coerceAtLeast(1)
                        val dstH = size.height.roundToInt().coerceAtLeast(1)
                        drawImage(
                            image = imageBitmap,
                            dstSize = IntSize(dstW, dstH),
                        )

                        val touchX = normX * size.width
                        val touchY = normY * size.height
                        val crosshairColor = cs.inverseOnSurface
                        val crosshairShadow = cs.scrim.copy(alpha = 0.65f)

                        // Touch point reticle
                        val reticleRadius = 10.dp.toPx()
                        drawCircle(
                            color = crosshairShadow,
                            radius = reticleRadius + 1.5.dp.toPx(),
                            center = Offset(touchX, touchY),
                            style = Stroke(width = 3.dp.toPx()),
                        )
                        drawCircle(
                            color = crosshairColor,
                            radius = reticleRadius,
                            center = Offset(touchX, touchY),
                            style = Stroke(width = 1.5.dp.toPx()),
                        )

                        // Offset magnified loupe circle above the finger (flips below near top edge)
                        val loupeRadius = 46.dp.toPx()
                        val verticalOffset = 74.dp.toPx()
                        val preferredY = touchY - verticalOffset
                        val loupeCenterY = if (preferredY - loupeRadius >= 4.dp.toPx()) {
                            preferredY
                        } else {
                            (touchY + verticalOffset).coerceAtMost(size.height - loupeRadius - 4.dp.toPx())
                        }.coerceIn(loupeRadius + 4.dp.toPx(), (size.height - loupeRadius - 4.dp.toPx()).coerceAtLeast(loupeRadius))
                        val loupeCenterX = touchX.coerceIn(
                            loupeRadius + 4.dp.toPx(),
                            (size.width - loupeRadius - 4.dp.toPx()).coerceAtLeast(loupeRadius),
                        )
                        val loupeCenter = Offset(loupeCenterX, loupeCenterY)
                        val loupeRect = Rect(
                            left = loupeCenter.x - loupeRadius,
                            top = loupeCenter.y - loupeRadius,
                            right = loupeCenter.x + loupeRadius,
                            bottom = loupeCenter.y + loupeRadius,
                        )
                        val loupePath = Path().apply { addOval(loupeRect) }

                        val bmpW = imageBitmap.width.coerceAtLeast(1)
                        val bmpH = imageBitmap.height.coerceAtLeast(1)
                        val srcSpanW = ((loupeRadius * 2f / size.width.coerceAtLeast(1f)) * bmpW / LOUPE_ZOOM_FACTOR)
                            .roundToInt()
                            .coerceIn(5, bmpW)
                        val srcSpanH = ((loupeRadius * 2f / size.height.coerceAtLeast(1f)) * bmpH / LOUPE_ZOOM_FACTOR)
                            .roundToInt()
                            .coerceIn(5, bmpH)
                        val samplePxX = (normX * (bmpW - 1)).roundToInt()
                        val samplePxY = (normY * (bmpH - 1)).roundToInt()
                        val srcLeft = (samplePxX - srcSpanW / 2).coerceIn(0, (bmpW - srcSpanW).coerceAtLeast(0))
                        val srcTop = (samplePxY - srcSpanH / 2).coerceIn(0, (bmpH - srcSpanH).coerceAtLeast(0))

                        clipPath(loupePath) {
                            drawImage(
                                image = imageBitmap,
                                srcOffset = IntOffset(srcLeft, srcTop),
                                srcSize = IntSize(srcSpanW, srcSpanH),
                                dstOffset = IntOffset(loupeRect.left.roundToInt(), loupeRect.top.roundToInt()),
                                dstSize = IntSize(loupeRect.width.roundToInt().coerceAtLeast(1), loupeRect.height.roundToInt().coerceAtLeast(1)),
                                filterQuality = FilterQuality.None,
                            )
                            // Center pixel crosshair inside magnified loupe
                            val crossHalf = 8.dp.toPx()
                            drawLine(
                                color = crosshairShadow,
                                start = Offset(loupeCenter.x - crossHalf, loupeCenter.y),
                                end = Offset(loupeCenter.x + crossHalf, loupeCenter.y),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawLine(
                                color = crosshairShadow,
                                start = Offset(loupeCenter.x, loupeCenter.y - crossHalf),
                                end = Offset(loupeCenter.x, loupeCenter.y + crossHalf),
                                strokeWidth = 3.dp.toPx(),
                            )
                            drawLine(
                                color = crosshairColor,
                                start = Offset(loupeCenter.x - crossHalf, loupeCenter.y),
                                end = Offset(loupeCenter.x + crossHalf, loupeCenter.y),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                            drawLine(
                                color = crosshairColor,
                                start = Offset(loupeCenter.x, loupeCenter.y - crossHalf),
                                end = Offset(loupeCenter.x, loupeCenter.y + crossHalf),
                                strokeWidth = 1.5.dp.toPx(),
                            )
                        }

                        // Colored swatch ring around loupe
                        val ringWidth = if (isDragging) 7.dp.toPx() else 5.dp.toPx()
                        drawCircle(
                            color = Color(sampledColor.r, sampledColor.g, sampledColor.b, 1f),
                            radius = loupeRadius,
                            center = loupeCenter,
                            style = Stroke(width = ringWidth),
                        )
                        drawCircle(
                            color = crosshairShadow,
                            radius = loupeRadius + ringWidth / 2f,
                            center = loupeCenter,
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                    }
                }
            }
        }
    }
}

/**
 * On-Device PBR Scanner & zero-L$ local face preview card hosted inside Build Studio's PBR tab.
 */
@Composable
internal fun BuildStudioPbrScannerCard(
    host: ViewerHost,
    liveObject: SimObject,
    faceIdx: Int,
    inspectionFaceIdx: Int,
    onStatus: (String, Boolean) -> Unit,
    onSceneVersionRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val pbrContext = LocalContext.current
    val localPbrMaterials by session.localTextures.activePbrMaterials.collectAsStateWithLifecycle()
    val localPbrBindings by session.localTextures.activePbrBindings.collectAsStateWithLifecycle()
    var showPbrScannerDialog by remember { mutableStateOf(false) }
    val pbrCameraPermissionRequester = rememberCameraPermissionRequester(
        host = host,
        reason = CameraPermissionReason.TEXTURE_CAPTURE,
    )
    val activeLocalPbrBinding =
        remember(localPbrBindings, liveObject.localId, faceIdx, inspectionFaceIdx) {
            localPbrBindings.firstOrNull { binding ->
                binding.localId == liveObject.localId &&
                    (binding.faceIndex == faceIdx || binding.faceIndex == inspectionFaceIdx)
            }
        }
    val activeLocalPbrEntry =
        remember(localPbrMaterials, activeLocalPbrBinding) {
            activeLocalPbrBinding?.let { binding ->
                localPbrMaterials.firstOrNull { it.id == binding.localMaterialId }
            }
        }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth().testTag("build_pbr_local_scanner_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointLook.current.densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.world_build_studio_pbr_local_section_title),
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
            )
            if (activeLocalPbrEntry != null) {
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = cs.secondaryContainer,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth().testTag("build_pbr_local_banner"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.world_build_studio_pbr_local_badge),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSecondaryContainer,
                        )
                        Text(
                            text = activeLocalPbrEntry.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = 6.dp,
            ) {
                ThemedButton(
                    onClick = {
                        if (!hasCameraHardware(pbrContext)) {
                            onStatus(pbrContext.getString(R.string.upload_camera_unavailable), true)
                        } else {
                            pbrCameraPermissionRequester.request(
                                onGranted = { showPbrScannerDialog = true },
                                onDenied = {
                                    onStatus(pbrContext.getString(R.string.upload_camera_permission_denied), true)
                                },
                            )
                        }
                    },
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_scan_btn"),
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(R.string.world_build_studio_pbr_local_scan_btn))
                }
                val previewCandidate = activeLocalPbrEntry ?: localPbrMaterials.lastOrNull()
                if (previewCandidate != null) {
                    ThemedButton(
                        onClick = {
                            val applied = session.applyLocalPbrMaterialOverride(
                                localId = liveObject.localId,
                                faceIdx = faceIdx,
                                localMaterialId = previewCandidate.id,
                            )
                            if (applied) {
                                onSceneVersionRefresh()
                                onStatus(
                                    pbrContext.getString(
                                        R.string.world_build_studio_pbr_local_applied_status,
                                        previewCandidate.displayName,
                                    ),
                                    false,
                                )
                            } else {
                                onStatus(pbrContext.getString(R.string.world_build_studio_pbr_local_apply_failed), true)
                            }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_preview_btn"),
                    ) {
                        Icon(LinkpointIcons.Action.VisibilityOn, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_build_studio_pbr_local_preview_btn))
                    }
                    if (activeLocalPbrEntry != null) {
                        ThemedButton(
                            onClick = {
                                session.clearLocalPbrMaterialOverride(liveObject.localId, faceIdx)
                                onSceneVersionRefresh()
                                onStatus(
                                    pbrContext.getString(R.string.world_build_studio_pbr_local_reverted_status),
                                    false,
                                )
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_revert"),
                        ) {
                            Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(R.string.world_build_studio_pbr_local_revert_btn))
                        }
                    }
                    ThemedButton(
                        onClick = {
                            host.promoteLocalPbrMaterialToUpload(previewCandidate.id)
                            onClose()
                        },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_pbr_local_upload_pack"),
                    ) {
                        Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.world_build_studio_pbr_local_upload_pack_btn))
                    }
                }
            }
        }
    }

    if (showPbrScannerDialog) {
        CameraTextureCaptureDialog(
            mode = CameraCaptureMode.PBR_MATERIAL,
            maxDimension = session.localTextures.maxDimension,
            memoryTrimEvents = host.creativeToolTrimEvent,
            onDismiss = { showPbrScannerDialog = false },
            onCaptured = { bmp, _ ->
                if (!bmp.isRecycled) bmp.recycle()
                showPbrScannerDialog = false
            },
            onPbrCaptured = { maps, capturedName ->
                showPbrScannerDialog = false
                scope.launch {
                    val label = capturedName.substringBeforeLast('.').ifBlank {
                        "pbr_scan_${System.currentTimeMillis() / 1000L}"
                    }
                    val (entry, evictedIds) = withContext(Dispatchers.Default) {
                        session.localTextures.registerPbrMaterial(
                            displayName = label,
                            maps = maps,
                        )
                    }
                    if (evictedIds.isNotEmpty()) {
                        host.evictLocalTextureIds(evictedIds)
                    }
                    val applied = session.applyLocalPbrMaterialOverride(
                        localId = liveObject.localId,
                        faceIdx = faceIdx,
                        localMaterialId = entry.id,
                    )
                    if (applied) {
                        onSceneVersionRefresh()
                        onStatus(
                            pbrContext.getString(
                                R.string.world_build_studio_pbr_local_applied_status,
                                entry.displayName,
                            ),
                            false,
                        )
                    } else {
                        onStatus(pbrContext.getString(R.string.world_build_studio_pbr_local_apply_failed), true)
                    }
                }
            },
        )
    }
}

@Composable
internal fun AssetUploadCaptureDialogs(
    showCameraCaptureDialog: Boolean,
    showMicRecordDialog: Boolean,
    host: ViewerHost? = null,
    audioFocusCoordinator: app.linkpoint.viewer.audio.AppAudioFocusCoordinator? = host?.audioFocusCoordinator,
    onCameraCaptured: (ByteArray, String) -> Unit,
    onDismissCamera: () -> Unit,
    onMicRecorded: (ByteArray, String) -> Unit,
    onDismissMic: () -> Unit,
    initialCameraBitmap: Bitmap? = null,
    pngEncoder: (Bitmap) -> ByteArray = LocalTextureBitmapHelper::encodeBitmapToPngBytes,
    cameraSessionBinderFactory: ((maxDimension: Int) -> CameraSessionBinder)? = null,
) {
    val scope = rememberCoroutineScope()
    var isEncodingCameraPng by remember { mutableStateOf(false) }
    val cameraMaxDimension = host?.session?.localTextures?.maxDimension ?: LocalTextureRegistry.MAX_DIMENSION

    if (showCameraCaptureDialog) {
        CameraTextureCaptureDialog(
            isConfirmBusy = isEncodingCameraPng,
            maxDimension = cameraMaxDimension,
            memoryTrimEvents = host?.creativeToolTrimEvent,
            cameraSessionBinder = cameraSessionBinderFactory?.invoke(cameraMaxDimension),
            initialCapturedBitmap = initialCameraBitmap,
            onCaptured = { capturedBitmap, capturedName ->
                if (isEncodingCameraPng) return@CameraTextureCaptureDialog
                isEncodingCameraPng = true
                scope.launch {
                    val pngResult = withContext(Dispatchers.Default) {
                        try {
                            Result.success(pngEncoder(capturedBitmap))
                        } catch (ce: kotlinx.coroutines.CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            Result.failure(err)
                        } finally {
                            if (!capturedBitmap.isRecycled) {
                                capturedBitmap.recycle()
                            }
                        }
                    }
                    isEncodingCameraPng = false
                    pngResult.onSuccess { pngBytes ->
                        onCameraCaptured(pngBytes, capturedName)
                    }.onFailure {
                        onDismissCamera()
                    }
                }
            },
            onDismiss = {
                if (!isEncodingCameraPng) {
                    onDismissCamera()
                }
            },
        )
    }
    if (showMicRecordDialog) {
        MicSoundRecorderDialog(
            host = host,
            onRecorded = onMicRecorded,
            onDismiss = onDismissMic,
            audioFocusCoordinator = audioFocusCoordinator ?: host?.audioFocusCoordinator,
        )
    }
}
