package app.linkpoint.viewer.ui

import android.content.Context
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCase
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.lifecycle.LifecycleOwner
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.CancellationException
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

interface CameraXProvider {
    fun hasCamera(cameraSelector: CameraSelector): Boolean

    fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        vararg useCases: UseCase,
    ): Camera?

    fun unbind(vararg useCases: UseCase)

    fun unbindAll()
}

fun interface CameraXProviderLoader {
    fun load(
        context: Context,
        executor: Executor,
        onReady: (() -> CameraXProvider) -> Unit,
    )
}

private class ProcessCameraXProvider(
    private val delegate: ProcessCameraProvider,
) : CameraXProvider {
    override fun hasCamera(cameraSelector: CameraSelector): Boolean = delegate.hasCamera(cameraSelector)

    override fun bindToLifecycle(
        lifecycleOwner: LifecycleOwner,
        cameraSelector: CameraSelector,
        vararg useCases: UseCase,
    ): Camera = delegate.bindToLifecycle(lifecycleOwner, cameraSelector, *useCases)

    override fun unbind(vararg useCases: UseCase) {
        delegate.unbind(*useCases)
    }

    override fun unbindAll() {
        delegate.unbindAll()
    }
}

val defaultCameraXProviderLoader = CameraXProviderLoader { context, executor, onReady ->
    val providerFuture = ProcessCameraProvider.getInstance(context)
    providerFuture.addListener(
        {
            onReady { ProcessCameraXProvider(providerFuture.get()) }
        },
        executor,
    )
}

enum class CameraXUnbindPolicy {
    /** Calls [CameraXProvider.unbindAll] before binding and on disposal. */
    UNBIND_ALL,

    /** Unbinds only the use cases bound by this session on disposal. */
    SELECTIVE,
}

enum class CameraXLensFallbackPolicy {
    /** Validates both preferred and fallback cameras via [CameraXProvider.hasCamera]. */
    STRICT,

    /** Uses preferred camera if available; otherwise falls back without checking [CameraXProvider.hasCamera]. */
    UNCHECKED_FALLBACK,
}

data class BoundCameraXSession(
    val camera: Camera?,
    val selector: CameraSelector,
    val useCases: List<UseCase>,
    val isDisposed: () -> Boolean,
)

fun resolveCameraSelector(
    provider: CameraXProvider,
    useFrontCamera: Boolean,
    fallbackPolicy: CameraXLensFallbackPolicy,
    unavailableMessage: () -> String,
): CameraSelector {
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
    return when (fallbackPolicy) {
        CameraXLensFallbackPolicy.STRICT -> when {
            provider.hasCamera(preferred) -> preferred
            provider.hasCamera(fallback) -> fallback
            else -> error(unavailableMessage())
        }

        CameraXLensFallbackPolicy.UNCHECKED_FALLBACK -> {
            if (provider.hasCamera(preferred)) preferred else fallback
        }
    }
}

fun bindCameraXSession(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    useFrontCamera: Boolean,
    unbindPolicy: CameraXUnbindPolicy,
    fallbackPolicy: CameraXLensFallbackPolicy,
    buildUseCases: (isDisposed: () -> Boolean) -> List<UseCase>,
    onBound: (BoundCameraXSession) -> Unit = {},
    onError: (Throwable) -> Unit,
    disposed: AtomicBoolean = AtomicBoolean(false),
    externalDisposed: () -> Boolean = { false },
    providerLoader: CameraXProviderLoader = defaultCameraXProviderLoader,
    mainExecutor: Executor = context.mainExecutor,
    unavailableMessage: () -> String = { context.getString(ViewerResourceBridge.stringResByName("upload_camera_unavailable", "Camera preview unavailable on this device.")) },
    onBeforeUnbind: (List<UseCase>) -> Unit = {},
    onDispose: () -> Unit = {},
): () -> Unit {
    fun isDisposed(): Boolean = disposed.get() || externalDisposed()

    var resolvedProvider: CameraXProvider? = null
    var boundUseCases: List<UseCase> = emptyList()

    providerLoader.load(context, mainExecutor) { getProvider ->
        if (isDisposed()) return@load
        runCatching {
            val provider = getProvider()
            if (isDisposed()) {
                if (unbindPolicy == CameraXUnbindPolicy.UNBIND_ALL) {
                    val _ = runCatching { provider.unbindAll() }
                }
                return@runCatching
            }
            val useCases = buildUseCases(::isDisposed)
            if (unbindPolicy == CameraXUnbindPolicy.UNBIND_ALL) {
                provider.unbindAll()
            }
            val selector = resolveCameraSelector(
                provider = provider,
                useFrontCamera = useFrontCamera,
                fallbackPolicy = fallbackPolicy,
                unavailableMessage = unavailableMessage,
            )
            val camera = provider.bindToLifecycle(lifecycleOwner, selector, *useCases.toTypedArray())
            if (isDisposed()) {
                val _ = runCatching {
                    when (unbindPolicy) {
                        CameraXUnbindPolicy.UNBIND_ALL -> provider.unbindAll()

                        CameraXUnbindPolicy.SELECTIVE -> {
                            onBeforeUnbind(useCases)
                            provider.unbind(*useCases.toTypedArray())
                        }
                    }
                }
                return@runCatching
            }
            resolvedProvider = provider
            boundUseCases = useCases
            onBound(
                BoundCameraXSession(
                    camera = camera,
                    selector = selector,
                    useCases = useCases,
                    isDisposed = ::isDisposed,
                ),
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
            if (!isDisposed()) {
                onError(err)
            }
        }
    }

    return {
        if (disposed.compareAndSet(false, true)) {
            val providerToUnbind = resolvedProvider
            val useCasesToUnbind = boundUseCases
            resolvedProvider = null
            boundUseCases = emptyList()
            if (providerToUnbind != null) {
                val _ = runCatching {
                    when (unbindPolicy) {
                        CameraXUnbindPolicy.UNBIND_ALL -> providerToUnbind.unbindAll()

                        CameraXUnbindPolicy.SELECTIVE -> {
                            if (useCasesToUnbind.isNotEmpty()) {
                                onBeforeUnbind(useCasesToUnbind)
                                providerToUnbind.unbind(*useCasesToUnbind.toTypedArray())
                            }
                        }
                    }
                }
            }
            onDispose()
        }
    }
}

fun <T> createJpegImageCapturedCallback(
    mainExecutor: Executor,
    isDisposed: () -> Boolean,
    decode: (bytes: ByteArray, rotationDegrees: Int) -> T,
    onSuccess: (T) -> Unit,
    onError: (Throwable) -> Unit,
): ImageCapture.OnImageCapturedCallback = object : ImageCapture.OnImageCapturedCallback() {
    override fun onCaptureSuccess(image: ImageProxy) {
        if (isDisposed()) {
            image.close()
            return
        }
        val result = try {
            runCatching {
                val rotation = image.imageInfo.rotationDegrees
                val buffer = image.planes[0].buffer
                val bytes = ByteArray(buffer.remaining())
                val _ = buffer.get(bytes)
                decode(bytes, rotation)
            }
        } finally {
            image.close()
        }
        mainExecutor.execute {
            val _ = result.onSuccess(onSuccess).onFailure(onError)
        }
    }

    override fun onError(exception: ImageCaptureException) {
        mainExecutor.execute {
            onError(exception)
        }
    }
}

fun <T> captureJpegBytes(
    imageCapture: ImageCapture,
    captureExecutor: ExecutorService,
    mainExecutor: Executor,
    isDisposed: () -> Boolean,
    decode: (bytes: ByteArray, rotationDegrees: Int) -> T,
    onSuccess: (T) -> Unit,
    onError: (Throwable) -> Unit,
) {
    if (isDisposed() || captureExecutor.isShutdown) return
    imageCapture.takePicture(
        captureExecutor,
        createJpegImageCapturedCallback(
            mainExecutor = mainExecutor,
            isDisposed = isDisposed,
            decode = decode,
            onSuccess = onSuccess,
            onError = onError,
        ),
    )
}
