package app.linkpoint.viewer.ui

import android.content.Context
import android.graphics.Bitmap
import android.util.Size
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.world.CameraPassthroughLens
import app.linkpoint.viewer.world.SnapshotCapture
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

internal interface PassthroughCameraProvider {
    fun hasCamera(cameraSelector: CameraSelector): Boolean
    fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        preview: Preview,
    )
    fun unbind(preview: Preview)
}

internal fun interface PassthroughCameraProviderLoader {
    fun load(
        context: Context,
        executor: Executor,
        onReady: (() -> PassthroughCameraProvider) -> Unit,
    )
}

internal val PASSTHROUGH_PREVIEW_TARGET_CONSTRAINED = Size(1280, 720)
internal val PASSTHROUGH_PREVIEW_TARGET_STANDARD = Size(1920, 1080)

internal fun resolvePassthroughPreviewTargetSize(deviceTier: DeviceTier): Size = when (deviceTier) {
    DeviceTier.CONSTRAINED -> PASSTHROUGH_PREVIEW_TARGET_CONSTRAINED
    DeviceTier.STANDARD, DeviceTier.HIGH_END -> PASSTHROUGH_PREVIEW_TARGET_STANDARD
}

internal fun createPassthroughPreviewResolutionSelector(deviceTier: DeviceTier): ResolutionSelector = ResolutionSelector.Builder()
    .setResolutionStrategy(
        ResolutionStrategy(
            resolvePassthroughPreviewTargetSize(deviceTier),
            ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
        ),
    )
    .build()

internal typealias PassthroughCameraSessionBinder = (
    previewView: PreviewView,
    lens: CameraPassthroughLens,
    lifecycleOwner: LifecycleOwner,
    deviceTier: DeviceTier,
    onCameraError: (String?) -> Unit,
) -> () -> Unit

private class ProcessPassthroughCameraProvider(
    private val delegate: ProcessCameraProvider,
) : PassthroughCameraProvider {
    override fun hasCamera(cameraSelector: CameraSelector): Boolean = delegate.hasCamera(cameraSelector)

    override fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        preview: Preview,
    ) {
        val _ = delegate.bindToLifecycle(lifecycleOwner, cameraSelector, preview)
    }

    override fun unbind(preview: Preview) {
        delegate.unbind(preview)
    }
}

private val defaultPassthroughCameraProviderLoader = PassthroughCameraProviderLoader { ctx, executor, onReady ->
    val providerFuture = ProcessCameraProvider.getInstance(ctx)
    providerFuture.addListener(
        {
            onReady { ProcessPassthroughCameraProvider(providerFuture.get()) }
        },
        executor,
    )
}

internal fun defaultPassthroughCameraSessionBinder(
    previewView: PreviewView,
    lens: CameraPassthroughLens,
    lifecycleOwner: LifecycleOwner,
    onCameraError: (String?) -> Unit,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    providerLoader: PassthroughCameraProviderLoader = defaultPassthroughCameraProviderLoader,
    mainExecutorProvider: (Context) -> Executor = Context::getMainExecutor,
): () -> Unit {
    val ctx = previewView.context
    val disposed = AtomicBoolean(false)
    var resolvedProvider: PassthroughCameraProvider? = null
    var boundPreview: Preview? = null

    providerLoader.load(ctx, mainExecutorProvider(ctx)) { getProvider ->
        if (disposed.get()) return@load
        runCatching {
            val provider = getProvider()
            if (disposed.get()) return@runCatching
            val preview = Preview.Builder()
                .setResolutionSelector(createPassthroughPreviewResolutionSelector(deviceTier))
                .build()
                .apply {
                    surfaceProvider = previewView.surfaceProvider
                }
            val preferred = if (lens == CameraPassthroughLens.FRONT) {
                CameraSelector.DEFAULT_FRONT_CAMERA
            } else {
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            val fallback = if (lens == CameraPassthroughLens.FRONT) {
                CameraSelector.DEFAULT_BACK_CAMERA
            } else {
                CameraSelector.DEFAULT_FRONT_CAMERA
            }
            val selector = if (provider.hasCamera(preferred)) preferred else fallback
            provider.bindToLifecycle(lifecycleOwner, selector, preview)
            if (disposed.get()) {
                val _ = runCatching { provider.unbind(preview) }
                return@runCatching
            }
            resolvedProvider = provider
            boundPreview = preview
            onCameraError(null)
        }.onFailure { err ->
            if (err is CancellationException) throw err
            if (!disposed.get()) {
                onCameraError(err.message ?: ctx.getString(R.string.world_phototools_passthrough_camera_error))
            }
        }
    }

    return {
        if (disposed.compareAndSet(false, true)) {
            val providerToUnbind = resolvedProvider
            val previewToUnbind = boundPreview
            resolvedProvider = null
            boundPreview = null
            if (providerToUnbind != null && previewToUnbind != null) {
                val _ = runCatching { providerToUnbind.unbind(previewToUnbind) }
            }
        }
    }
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
internal fun CameraPassthroughPreviewLayer(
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

internal fun findDescendantSurfaceView(viewGroup: ViewGroup): SurfaceView? {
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
internal suspend fun capturePassthroughPreviewBitmap(
    previewView: PreviewView,
    maxLongEdgePx: Int = 0,
    captureSurface: suspend (SurfaceView, Int) -> Bitmap? = { surfaceView, maxEdge ->
        SnapshotCapture.captureSurfaceBitmap(
            surfaceView = surfaceView,
            maxLongEdgePx = maxEdge,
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
