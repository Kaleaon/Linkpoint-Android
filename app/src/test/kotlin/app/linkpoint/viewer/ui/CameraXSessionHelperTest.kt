package app.linkpoint.viewer.ui

import app.linkpoint.feature.buildstudio.R as BuildStudioR
import android.graphics.ImageFormat
import android.graphics.Rect
import android.media.Image
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageInfo
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.UseCase
import androidx.camera.core.impl.TagBundle
import androidx.camera.core.impl.utils.ExifData
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
class CameraXSessionHelperTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    private class FakeCameraXProvider(
        private val availableSelectors: Set<CameraSelector> = setOf(
            CameraSelector.DEFAULT_BACK_CAMERA,
            CameraSelector.DEFAULT_FRONT_CAMERA,
        ),
        private val bindFailure: Throwable? = null,
    ) : CameraXProvider {
        val checkedSelectors = ArrayList<CameraSelector>()
        val boundSelectors = ArrayList<CameraSelector>()
        val boundUseCases = ArrayList<List<UseCase>>()
        val unboundUseCases = ArrayList<List<UseCase>>()
        var unbindAllCalls: Int = 0
            private set
        val events = ArrayList<String>()

        override fun hasCamera(cameraSelector: CameraSelector): Boolean {
            checkedSelectors += cameraSelector
            return cameraSelector in availableSelectors
        }

        override fun bindToLifecycle(
            lifecycleOwner: LifecycleOwner,
            cameraSelector: CameraSelector,
            vararg useCases: UseCase,
        ): Camera? {
            events += "bind"
            bindFailure?.let { throw it }
            boundSelectors += cameraSelector
            boundUseCases += useCases.toList()
            return null
        }

        override fun unbind(vararg useCases: UseCase) {
            events += "unbind"
            unboundUseCases += useCases.toList()
        }

        override fun unbindAll() {
            events += "unbindAll"
            unbindAllCalls++
        }
    }

    private class FakeJpegImageProxy(
        private val jpegBytes: ByteArray,
        private val rotation: Int,
    ) : ImageProxy {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
        }

        override fun getCropRect(): Rect = Rect(0, 0, 16, 16)

        override fun setCropRect(rect: Rect?) = Unit

        override fun getFormat(): Int = ImageFormat.JPEG

        override fun getHeight(): Int = 16

        override fun getWidth(): Int = 16

        override fun getPlanes(): Array<ImageProxy.PlaneProxy> = arrayOf(
            object : ImageProxy.PlaneProxy {
                private val byteBuffer = ByteBuffer.wrap(jpegBytes)
                override fun getRowStride(): Int = jpegBytes.size
                override fun getPixelStride(): Int = 1
                override fun getBuffer(): ByteBuffer = byteBuffer
            },
        )

        override fun getImageInfo(): ImageInfo = object : ImageInfo {
            override fun getTagBundle(): TagBundle = TagBundle.emptyBundle()
            override fun getTimestamp(): Long = 0L
            override fun getRotationDegrees(): Int = rotation
            override fun populateExifData(exifBuilder: ExifData.Builder) = Unit
        }

        @ExperimentalGetImage
        override fun getImage(): Image? = null
    }

    @Test
    fun bindCameraXSessionUnbindAllPolicyUnbindsAllBeforeBindAndOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val provider = FakeCameraXProvider()
        val preview = Preview.Builder().build()
        val boundSessions = ArrayList<BoundCameraXSession>()
        val errors = ArrayList<Throwable>()

        val dispose = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = false,
            unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
            fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
            providerLoader = CameraXProviderLoader { _, _, onReady -> onReady { provider } },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(preview) },
            onBound = { boundSessions += it },
            onError = { errors += it },
        )

        assertTrue(errors.isEmpty())
        assertEquals(1, boundSessions.size)
        assertEquals(listOf(CameraSelector.DEFAULT_BACK_CAMERA), provider.boundSelectors)
        assertEquals(listOf("unbindAll", "bind"), provider.events)
        assertEquals(1, provider.unbindAllCalls)
        assertTrue(provider.unboundUseCases.isEmpty())

        dispose()
        dispose()

        assertEquals(2, provider.unbindAllCalls)
        assertTrue(provider.unboundUseCases.isEmpty())
        assertTrue(boundSessions.single().isDisposed())
    }

    @Test
    fun bindCameraXSessionSelectivePolicyUnbindsOnlyOwnUseCasesAndRunsCleanupInOrder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val provider = FakeCameraXProvider()
        val preview = Preview.Builder().build()
        val capture = ImageCapture.Builder().build()
        val order = ArrayList<String>()

        val dispose = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = true,
            unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
            fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
            providerLoader = CameraXProviderLoader { _, _, onReady -> onReady { provider } },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(preview, capture) },
            onError = { fail("Unexpected error: $it") },
            onBeforeUnbind = { useCases ->
                assertEquals(listOf<UseCase>(preview, capture), useCases)
                order += "beforeUnbind"
            },
            onDispose = {
                order += "onDispose"
            },
        )

        assertEquals(0, provider.unbindAllCalls)
        assertEquals(listOf<UseCase>(preview, capture), provider.boundUseCases.single())

        dispose()
        dispose()

        assertEquals(0, provider.unbindAllCalls)
        assertEquals(listOf<UseCase>(preview, capture), provider.unboundUseCases.single())
        assertEquals(listOf("bind", "unbind"), provider.events)
        assertEquals(listOf("beforeUnbind", "onDispose"), order)
    }

    @Test
    fun bindCameraXSessionStrictFallbackValidatesBothLensesAndFailsWhenUnavailable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val fallbackOnlyProvider = FakeCameraXProvider(
            availableSelectors = setOf(CameraSelector.DEFAULT_BACK_CAMERA),
        )
        val errors = ArrayList<Throwable>()

        val disposeFallback = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = true,
            unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
            fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
            providerLoader = CameraXProviderLoader { _, _, onReady -> onReady { fallbackOnlyProvider } },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(Preview.Builder().build()) },
            onError = { errors += it },
        )
        assertTrue(errors.isEmpty())
        assertEquals(
            listOf(CameraSelector.DEFAULT_FRONT_CAMERA, CameraSelector.DEFAULT_BACK_CAMERA),
            fallbackOnlyProvider.checkedSelectors,
        )
        assertEquals(listOf(CameraSelector.DEFAULT_BACK_CAMERA), fallbackOnlyProvider.boundSelectors)
        disposeFallback()

        val emptyProvider = FakeCameraXProvider(availableSelectors = emptySet())
        val disposeEmpty = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = false,
            unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
            fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
            providerLoader = CameraXProviderLoader { _, _, onReady -> onReady { emptyProvider } },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(Preview.Builder().build()) },
            onError = { errors += it },
        )
        assertEquals(
            listOf(CameraSelector.DEFAULT_BACK_CAMERA, CameraSelector.DEFAULT_FRONT_CAMERA),
            emptyProvider.checkedSelectors,
        )
        assertTrue(emptyProvider.boundSelectors.isEmpty())
        assertEquals(1, errors.size)
        assertEquals(app.getString(BuildStudioR.string.upload_camera_unavailable), errors.single().message)
        disposeEmpty()
    }

    @Test
    fun bindCameraXSessionUncheckedFallbackSelectsFallbackWithoutCheckingHasCamera() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val emptyProvider = FakeCameraXProvider(availableSelectors = emptySet())
        val errors = ArrayList<Throwable>()

        val dispose = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = true,
            unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
            fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
            providerLoader = CameraXProviderLoader { _, _, onReady -> onReady { emptyProvider } },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(Preview.Builder().build()) },
            onError = { errors += it },
        )

        assertTrue(errors.isEmpty())
        assertEquals(listOf(CameraSelector.DEFAULT_FRONT_CAMERA), emptyProvider.checkedSelectors)
        assertEquals(listOf(CameraSelector.DEFAULT_BACK_CAMERA), emptyProvider.boundSelectors)
        dispose()
    }

    @Test
    fun bindCameraXSessionEarlyDisposalBeforeProviderResolvesSkipsProviderAndSuppressesErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        var pendingOnReady: ((() -> CameraXProvider) -> Unit)? = null
        var getProviderCalls = 0
        var onDisposeCalls = 0
        val errors = ArrayList<Throwable>()

        val dispose = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = false,
            unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
            fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
            providerLoader = CameraXProviderLoader { _, _, onReady -> pendingOnReady = onReady },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(Preview.Builder().build()) },
            onError = { errors += it },
            onDispose = { onDisposeCalls++ },
        )

        assertNotNull(pendingOnReady)
        dispose()
        assertEquals(1, onDisposeCalls)

        pendingOnReady?.invoke {
            getProviderCalls++
            throw IllegalStateException("Provider should not be resolved after disposal")
        }

        assertEquals(0, getProviderCalls)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun bindCameraXSessionExternalDisposedSuppressesBindAndErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val dialogDisposed = AtomicBoolean(false)
        var pendingOnReady: ((() -> CameraXProvider) -> Unit)? = null
        var getProviderCalls = 0
        val errors = ArrayList<Throwable>()

        val dispose = bindCameraXSession(
            context = app,
            lifecycleOwner = owner,
            useFrontCamera = false,
            unbindPolicy = CameraXUnbindPolicy.UNBIND_ALL,
            fallbackPolicy = CameraXLensFallbackPolicy.STRICT,
            externalDisposed = dialogDisposed::get,
            providerLoader = CameraXProviderLoader { _, _, onReady -> pendingOnReady = onReady },
            mainExecutor = Executor { it.run() },
            buildUseCases = { listOf(Preview.Builder().build()) },
            onError = { errors += it },
        )

        dialogDisposed.set(true)
        pendingOnReady?.invoke {
            getProviderCalls++
            throw IllegalStateException("External disposal must skip getProvider")
        }

        assertEquals(0, getProviderCalls)
        assertTrue(errors.isEmpty())
        dispose()
    }

    @Test
    fun bindCameraXSessionPropagatesCancellationException() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val owner = FakeLifecycleOwner()
        val cancellation = CancellationException("cancelled")
        val errors = ArrayList<Throwable>()

        try {
            val _ = bindCameraXSession(
                context = app,
                lifecycleOwner = owner,
                useFrontCamera = false,
                unbindPolicy = CameraXUnbindPolicy.SELECTIVE,
                fallbackPolicy = CameraXLensFallbackPolicy.UNCHECKED_FALLBACK,
                providerLoader = CameraXProviderLoader { _, _, onReady ->
                    onReady { throw cancellation }
                },
                mainExecutor = Executor { it.run() },
                buildUseCases = { listOf(Preview.Builder().build()) },
                onError = { errors += it },
            )
            fail("Expected CancellationException to propagate")
        } catch (ce: CancellationException) {
            assertSame(cancellation, ce)
        }
        assertTrue(errors.isEmpty())
    }

    @Test
    fun jpegCallbackExtractsPlane0BytesAndClosesImageProxyOnSuccess() {
        val expectedBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x42, 0x11)
        val proxy = FakeJpegImageProxy(jpegBytes = expectedBytes, rotation = 90)
        var decodedBytes: ByteArray? = null
        var decodedRotation = -1
        var deliveredResult: String? = null
        var deliveredError: Throwable? = null
        var mainExecutorRuns = 0

        val callback = createJpegImageCapturedCallback(
            mainExecutor = Executor {
                mainExecutorRuns++
                it.run()
            },
            isDisposed = { false },
            decode = { bytes, rotation ->
                decodedBytes = bytes
                decodedRotation = rotation
                "decoded:${bytes.size}@$rotation"
            },
            onSuccess = { deliveredResult = it },
            onError = { deliveredError = it },
        )

        callback.onCaptureSuccess(proxy)

        assertTrue("ImageProxy must be closed after successful decode", proxy.closed)
        assertArrayEquals(expectedBytes, decodedBytes)
        assertEquals(90, decodedRotation)
        assertEquals("decoded:4@90", deliveredResult)
        assertNull(deliveredError)
        assertEquals(1, mainExecutorRuns)
    }

    @Test
    fun jpegCallbackClosesImageProxyAndDeliversFailureOnDecodeError() {
        val proxy = FakeJpegImageProxy(jpegBytes = byteArrayOf(1, 2, 3), rotation = 270)
        val decodeError = IllegalStateException("Corrupt JPEG")
        var deliveredResult: String? = null
        var deliveredError: Throwable? = null
        var mainExecutorRuns = 0

        val callback = createJpegImageCapturedCallback<String>(
            mainExecutor = Executor {
                mainExecutorRuns++
                it.run()
            },
            isDisposed = { false },
            decode = { _, _ -> throw decodeError },
            onSuccess = { deliveredResult = it },
            onError = { deliveredError = it },
        )

        callback.onCaptureSuccess(proxy)

        assertTrue("ImageProxy must be closed on decode failure", proxy.closed)
        assertNull(deliveredResult)
        assertSame(decodeError, deliveredError)
        assertEquals(1, mainExecutorRuns)
    }

    @Test
    fun jpegCallbackClosesImageProxyAndSkipsDecodeWhenDisposed() {
        val proxy = FakeJpegImageProxy(jpegBytes = byteArrayOf(1, 2, 3), rotation = 0)
        var decodeCalled = false
        var callbackCalled = false

        val callback = createJpegImageCapturedCallback(
            mainExecutor = Executor {
                callbackCalled = true
                it.run()
            },
            isDisposed = { true },
            decode = { _, _ ->
                decodeCalled = true
                "unused"
            },
            onSuccess = { callbackCalled = true },
            onError = { callbackCalled = true },
        )

        callback.onCaptureSuccess(proxy)

        assertTrue("ImageProxy must be closed when already disposed", proxy.closed)
        assertFalse(decodeCalled)
        assertFalse(callbackCalled)
    }

    @Test
    fun jpegCallbackForwardsImageCaptureExceptionOnMainExecutor() {
        val captureError = ImageCaptureException(ImageCapture.ERROR_CAPTURE_FAILED, "capture failed", null)
        var deliveredError: Throwable? = null
        var mainExecutorRuns = 0

        val callback = createJpegImageCapturedCallback(
            mainExecutor = Executor {
                mainExecutorRuns++
                it.run()
            },
            isDisposed = { false },
            decode = { _, _ -> "unused" },
            onSuccess = { fail("Unexpected success") },
            onError = { deliveredError = it },
        )

        callback.onError(captureError)

        assertSame(captureError, deliveredError)
        assertEquals(1, mainExecutorRuns)
    }

    @Test
    fun captureJpegBytesNoOpsWhenDisposedOrExecutorShutDown() {
        val imageCapture = ImageCapture.Builder().build()
        val activeExecutor = Executors.newSingleThreadExecutor()
        val shutDownExecutor = Executors.newSingleThreadExecutor().apply { shutdown() }
        var errorCount = 0

        try {
            // Calling takePicture on an unbound ImageCapture throws/errors if invoked;
            // early-return guards must skip takePicture completely.
            captureJpegBytes(
                imageCapture = imageCapture,
                captureExecutor = activeExecutor,
                mainExecutor = Executor { it.run() },
                isDisposed = { true },
                decode = { _, _ -> "unused" },
                onSuccess = { fail("Unexpected success") },
                onError = { errorCount++ },
            )
            captureJpegBytes(
                imageCapture = imageCapture,
                captureExecutor = shutDownExecutor,
                mainExecutor = Executor { it.run() },
                isDisposed = { false },
                decode = { _, _ -> "unused" },
                onSuccess = { fail("Unexpected success") },
                onError = { errorCount++ },
            )
            assertEquals(0, errorCount)
        } finally {
            activeExecutor.shutdownNow()
            val _ = shutDownExecutor.isShutdown
        }
    }
}
