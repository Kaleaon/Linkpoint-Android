package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.PbrMaterialSynthesizer
import app.linkpoint.core.image.PbrSynthesisParams
import app.linkpoint.core.image.SynthesizedPbrMaps
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BoundedBitmapDecoder
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import android.util.Size as AndroidSize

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
) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val clampedCap = maxDimension.coerceIn(1, LocalTextureRegistry.MAX_DIMENSION)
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
    var pbrParams by remember { mutableStateOf(PbrSynthesisParams()) }
    var pbrChannel by remember { mutableStateOf(PbrPreviewChannel.BASE_COLOR) }
    var pbrSourceRgba by remember { mutableStateOf<Pair<Int, ByteArray>?>(null) }
    var synthesizedPbrMaps by remember { mutableStateOf<SynthesizedPbrMaps?>(null) }
    var pbrChannelBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pbrSynthesizing by remember { mutableStateOf(false) }

    LaunchedEffect(mode, capturedBitmap, clampedCap) {
        val bmp = capturedBitmap?.takeUnless { it.isRecycled }
        if (mode != CameraCaptureMode.PBR_MATERIAL || bmp == null) {
            pbrSourceRgba = null
            synthesizedPbrMaps = null
            pbrSynthesizing = false
            return@LaunchedEffect
        }
        pbrSynthesizing = true
        pbrSourceRgba = withContext(Dispatchers.Default) {
            LocalTextureBitmapHelper.bitmapToSquarePotRgbaBottomUp(bmp, maxDimension = clampedCap)
        }
    }

    LaunchedEffect(mode, pbrSourceRgba, pbrParams) {
        val source = pbrSourceRgba
        if (mode != CameraCaptureMode.PBR_MATERIAL || source == null) {
            synthesizedPbrMaps = null
            pbrSynthesizing = false
            return@LaunchedEffect
        }
        pbrSynthesizing = true
        val maps = withContext(Dispatchers.Default) {
            PbrMaterialSynthesizer.synthesize(
                size = source.first,
                rgbaBottomUp = source.second,
                params = pbrParams,
            )
        }
        synthesizedPbrMaps = maps
        pbrSynthesizing = false
    }

    LaunchedEffect(mode, synthesizedPbrMaps, pbrChannel) {
        val maps = synthesizedPbrMaps
        if (mode != CameraCaptureMode.PBR_MATERIAL || maps == null) {
            pbrChannelBitmap = null
            return@LaunchedEffect
        }
        pbrChannelBitmap = withContext(Dispatchers.Default) {
            LocalTextureBitmapHelper.pbrChannelToPreviewBitmap(maps, pbrChannel)
        }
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
                val canConfirmPbr = mode != CameraCaptureMode.PBR_MATERIAL || (activeMaps != null && !pbrSynthesizing)
                ThemedButton(
                    enabled = !isConfirmBusy && canConfirmPbr,
                    onClick = {
                        val stamp = System.currentTimeMillis() / 1000L
                        if (mode == CameraCaptureMode.PBR_MATERIAL && onPbrCaptured != null && activeMaps != null) {
                            onPbrCaptured(activeMaps, "pbr_scan_$stamp")
                        } else {
                            transferredBitmap.set(previewBmp)
                            onCaptured(previewBmp, "camera_texture_$stamp.png")
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_use_btn"),
                ) {
                    if (isConfirmBusy || (mode == CameraCaptureMode.PBR_MATERIAL && pbrSynthesizing)) {
                        CrystalLoader(
                            size = 18.dp,
                            variant = CrystalLoaderVariant.Inline,
                            modifier = Modifier.testTag("camera_capture_use_busy"),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (mode == CameraCaptureMode.PBR_MATERIAL && pbrSynthesizing) {
                                    R.string.upload_pbr_synthesizing
                                } else {
                                    R.string.upload_camera_encoding
                                },
                            ),
                        )
                    } else {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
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
                                cameraError = err.message ?: ctx.getString(R.string.upload_camera_unavailable)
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
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_camera_capturing))
                    } else {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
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
                    border = BorderStroke(1.dp, cs.outlineVariant),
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
                                onClick = { pbrChannel = channel },
                                label = { Text(stringResource(channel.labelRes)) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("camera_pbr_channel_${channel.tagSuffix}"),
                            )
                        }
                    }
                    PbrScannerSliderControls(
                        params = pbrParams,
                        onParamsChange = { pbrParams = it },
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
                        leadingIcon = { Icon(Icons.Filled.GridView, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_tile_toggle"),
                    )
                    ThemedButton(
                        enabled = !isConfirmBusy,
                        onClick = {
                            capturedBitmap = null
                            tilePreviewEnabled = false
                            pbrSourceRgba = null
                            synthesizedPbrMaps = null
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("camera_capture_retake_btn"),
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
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
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.upload_camera_flip))
                    }
                }
            }

            cameraError?.let { err ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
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

@Composable
private fun PbrScannerSliderControls(
    params: PbrSynthesisParams,
    onParamsChange: (PbrSynthesisParams) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val readouts = formatPbrSliderReadouts(params)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_seam_blend),
            valueText = readouts.seamBlendText,
            value = params.seamBlendWidth,
            valueRange = 0f..0.5f,
            tag = "camera_pbr_seam_blend",
            onValueChange = { onParamsChange(params.copy(seamBlendWidth = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_normal_strength),
            valueText = readouts.normalStrengthText,
            value = params.normalStrength,
            valueRange = 0f..6f,
            tag = "camera_pbr_normal_strength",
            onValueChange = { onParamsChange(params.copy(normalStrength = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_roughness_bias),
            valueText = readouts.roughnessBiasText,
            value = params.roughnessBias,
            valueRange = 0f..1f,
            tag = "camera_pbr_roughness",
            onValueChange = { onParamsChange(params.copy(roughnessBias = it)) },
        )
        PbrParamSliderRow(
            label = stringResource(R.string.upload_pbr_metallic),
            valueText = readouts.metallicFactorText,
            value = params.metallicFactor,
            valueRange = 0f..1f,
            tag = "camera_pbr_metallic",
            onValueChange = { onParamsChange(params.copy(metallicFactor = it)) },
        )
        Row(
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.upload_pbr_invert_normal_y),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
            )
            Switch(
                checked = params.invertNormalY,
                onCheckedChange = { onParamsChange(params.copy(invertNormalY = it)) },
                modifier = Modifier.testTag("camera_pbr_invert_normal_y"),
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
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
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
        borderColor = cs.outlineVariant.copy(alpha = 0.45f),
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
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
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
                    Spacer(Modifier.width(6.dp))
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
                        Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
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
                            Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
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
                        Spacer(Modifier.width(6.dp))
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
) {
    val scope = rememberCoroutineScope()
    var isEncodingCameraPng by remember { mutableStateOf(false) }

    if (showCameraCaptureDialog) {
        CameraTextureCaptureDialog(
            isConfirmBusy = isEncodingCameraPng,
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
