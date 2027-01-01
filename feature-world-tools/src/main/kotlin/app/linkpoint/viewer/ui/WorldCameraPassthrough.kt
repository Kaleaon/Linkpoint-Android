package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.LifecycleOwner
import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.PixelCopyCapturePolicy
import app.linkpoint.viewer.world.SnapshotCapture
import java.util.concurrent.Executor

interface PassthroughCameraProvider {
    fun hasCamera(cameraSelector: CameraSelector): Boolean
    fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        preview: Preview,
    )
    fun unbind(preview: Preview)
}

fun interface PassthroughCameraProviderLoader {
    fun load(
        context: Context,
        executor: Executor,
        onReady: (() -> PassthroughCameraProvider) -> Unit,
    )
}

val PASSTHROUGH_PREVIEW_TARGET_CONSTRAINED = Size(1280, 720)
val PASSTHROUGH_PREVIEW_TARGET_STANDARD = Size(1920, 1080)

fun resolvePassthroughPreviewTargetSize(deviceTier: DeviceTier): Size = when (deviceTier) {
    DeviceTier.CONSTRAINED -> PASSTHROUGH_PREVIEW_TARGET_CONSTRAINED
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> PASSTHROUGH_PREVIEW_TARGET_STANDARD
}

fun createPassthroughPreviewResolutionSelector(deviceTier: DeviceTier): ResolutionSelector = ResolutionSelector.Builder()
    .setResolutionStrategy(
        ResolutionStrategy(
            resolvePassthroughPreviewTargetSize(deviceTier),
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
        ),
    )
    .build()

typealias PassthroughCameraSessionBinder = (
    previewView: PreviewView,
    lens: CameraPassthroughLens,
    lifecycleOwner: LifecycleOwner,
    deviceTier: DeviceTier,
    onCameraError: (String?) -> Unit,
) -> () -> Unit

private fun PassthroughCameraProviderLoader.toCameraXProviderLoader(): CameraXProviderLoader = CameraXProviderLoader { context, executor, onReady ->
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
                    delegate.bindToLifecycle(lifecycleOwner, cameraSelector, preview)
                    return null
                }

                override fun unbind(vararg useCases: UseCase) {
                    useCases.filterIsInstance<Preview>().forEach(delegate::unbind)
                }

                override fun unbindAll() = Unit
            }
        }
    }
}

fun defaultPassthroughCameraSessionBinder(
    previewView: PreviewView,
    lens: CameraPassthroughLens,
    lifecycleOwner: LifecycleOwner,
    onCameraError: (String?) -> Unit,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    providerLoader: PassthroughCameraProviderLoader? = null,
    mainExecutorProvider: (Context) -> Executor = Context::getMainExecutor,
): () -> Unit {
    val ctx = previewView.context
    val resolvedLoader = providerLoader?.toCameraXProviderLoader() ?: defaultCameraXProviderLoader
    return bindCameraXSession(
        context = ctx,
        lifecycleOwner = lifecycleOwner,
        useFrontCamera = lens == CameraPassthroughLens.FRONT,
        unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
        fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
        providerLoader = resolvedLoader,
        mainExecutor = mainExecutorProvider(ctx),
        buildUseCases = { _ ->
            val preview = Preview.Builder()
                .setResolutionSelector(createPassthroughPreviewResolutionSelector(deviceTier))
                .build()
                .apply {
                    surfaceProvider = previewView.surfaceProvider
                }
            listOf(preview)
        },
        onBound = { onCameraError(null) },
        onError = { err ->
            onCameraError(
                err.toUserFacingError(
                    context = ctx,
                    fallbackResId = ViewerResourceBridge.stringResByName(
                        "world_phototools_passthrough_camera_error",
                        "Camera preview could not start.",
                    ),
                    logTag = "WorldCameraPassthrough",
                ),
            )
        },
    )
}

private val DefaultPassthroughCameraSessionBinder: PassthroughCameraSessionBinder = {
        previewView,
        activeLens,
        owner,
        deviceTier,
        onError,
    ->
    defaultPassthroughCameraSessionBinder(
        previewView = previewView,
        lens = activeLens,
        lifecycleOwner = owner,
        onCameraError = onError,
        deviceTier = deviceTier,
    )
}

@Composable
fun CameraPassthroughPreviewLayer(
    lens: CameraPassthroughLens,
    lifecycleOwner: LifecycleOwner,
    onPreviewViewChanged: (PreviewView?) -> Unit,
    onCameraError: (String?) -> Unit,
    modifier: Modifier = Modifier,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    cameraSessionBinder: PassthroughCameraSessionBinder = DefaultPassthroughCameraSessionBinder,
) {
    val currentOnPreviewViewChanged by rememberUpdatedState(onPreviewViewChanged)
    val currentOnCameraError by rememberUpdatedState(onCameraError)
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val activePreviewView = previewView

    DisposableEffect(activePreviewView) {
        if (activePreviewView != null) {
            currentOnPreviewViewChanged(activePreviewView)
        }
        onDispose {
            if (activePreviewView != null) {
                currentOnPreviewViewChanged(null)
            }
        }
    }

    DisposableEffect(activePreviewView, lens, lifecycleOwner, deviceTier, cameraSessionBinder) {
        if (activePreviewView == null) {
            onDispose {}
        } else {
            val disposeBinding = cameraSessionBinder(
                activePreviewView,
                lens,
                lifecycleOwner,
                deviceTier,
                { err -> currentOnCameraError(err) },
            )
            onDispose {
                disposeBinding()
            }
        }
    }

    AndroidView(
        factory = { viewCtx ->
            PreviewView(viewCtx).apply {
                implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }.also { pv ->
                previewView = pv
            }
        },
        onRelease = {
            previewView = null
            currentOnPreviewViewChanged(null)
        },
        modifier = modifier,
    )
}

fun findDescendantSurfaceView(viewGroup: ViewGroup): SurfaceView? {
    for (index in 0 until viewGroup.childCount) {
        val child = viewGroup.getChildAt(index)
        if (child is SurfaceView) return child
        if (child is ViewGroup) {
            val nested = findDescendantSurfaceView(child)
            if (nested != null) return nested
        }
    }
    return null
}

/**
 * Capture a passthrough camera frame asynchronously without blocking the main thread.
 * When [previewView] is backed by a child [SurfaceView] (CameraX `PERFORMANCE` mode), copies it
 * via [SnapshotCapture.captureSurfaceBitmap]; only falls back to [PreviewView.getBitmap] when no
 * child [SurfaceView] exists (e.g. quirked devices where CameraX selects `TextureView`).
 */
suspend fun capturePassthroughPreviewBitmap(
    previewView: PreviewView,
    maxLongEdgePx: Int = 0,
    captureSurface: suspend (SurfaceView, Int) -> Bitmap? = { surfaceView, maxEdge ->
        SnapshotCapture.captureSurfaceBitmap(
            surfaceView = surfaceView,
            capturePolicy = PixelCopyCapturePolicy.fromMaxLongEdgePx(maxEdge),
        )
    },
    fallbackTextureBitmap: (PreviewView) -> Bitmap? = { it.bitmap },
): Bitmap? {
    val surfaceView = findDescendantSurfaceView(previewView)
    return if (surfaceView != null) {
        captureSurface(surfaceView, maxLongEdgePx)
    } else {
        fallbackTextureBitmap(previewView)?.let { bmp ->
            SnapshotCapture.scaleBitmapToMaxLongEdge(bmp, maxLongEdgePx)
        }
    }
}
