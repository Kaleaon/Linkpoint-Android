package app.linkpoint.viewer.world

import android.graphics.Bitmap
import android.graphics.Color
import android.view.PixelCopy
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SnapshotCapturePixelCopyLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inFlightCancellationWaitsForPixelCopyListenerBeforeRecyclingBitmap() = runTest {
        var allocatedBitmap: Bitmap? = null
        var pendingCallback: ((Int) -> Unit)? = null

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                framingDispatcher = StandardTestDispatcher(testScheduler),
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                pendingCallback = onFinished
            }
        }

        val captured = assertNotNullAndReturn(allocatedBitmap)
        val callback = assertNotNullAndReturn(pendingCallback)
        assertFalse("Bitmap must not be recycled while PixelCopy is in-flight", captured.isRecycled)

        // Cancel while PixelCopy is still writing on RenderThread.
        job.cancelAndJoin()
        assertFalse(
            "Bitmap must remain unrecycled after cancellation until RenderThread invokes the PixelCopy listener",
            captured.isRecycled,
        )

        // Once RenderThread finishes and invokes the listener, the bitmap is recycled safely.
        callback(PixelCopy.SUCCESS)
        assertTrue("Bitmap must be recycled once the PixelCopy listener runs for a cancelled capture", captured.isRecycled)
    }

    @Test
    fun inFlightCancellationWithErrorCallbackRecyclesBitmapOnce() = runTest {
        var allocatedBitmap: Bitmap? = null
        var pendingCallback: ((Int) -> Unit)? = null

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                framingDispatcher = StandardTestDispatcher(testScheduler),
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                pendingCallback = onFinished
            }
        }

        val captured = assertNotNullAndReturn(allocatedBitmap)
        val callback = assertNotNullAndReturn(pendingCallback)

        job.cancelAndJoin()
        assertFalse(captured.isRecycled)

        callback(PixelCopy.ERROR_UNKNOWN)
        assertTrue(captured.isRecycled)
    }

    @Test
    fun dispatchWindowCancellationRecyclesBitmapAfterSuccessfulResume() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var allocatedBitmap: Bitmap? = null
        var pendingCallback: ((Int) -> Unit)? = null

        val job = launch(dispatcher) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                framingDispatcher = dispatcher,
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                pendingCallback = onFinished
            }
        }
        testScheduler.runCurrent()

        val captured = assertNotNullAndReturn(allocatedBitmap)
        val callback = assertNotNullAndReturn(pendingCallback)

        // Resume succeeds while continuation is active, queueing dispatch on StandardTestDispatcher.
        callback(PixelCopy.SUCCESS)
        // Cancel before the resumed continuation executes on the dispatcher.
        job.cancel()
        testScheduler.advanceUntilIdle()

        assertTrue(
            "Bitmap must be recycled by cont.resume onCancellation when cancelled in the dispatch window",
            captured.isRecycled,
        )
    }

    @Test
    fun nonSuccessPixelCopyCodeRecyclesBitmapAndReturnsNull() = runTest {
        var allocatedBitmap: Bitmap? = null

        val result = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 64,
            srcH = 48,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { bmp, onFinished ->
            allocatedBitmap = bmp
            onFinished(PixelCopy.ERROR_SOURCE_INVALID)
        }

        assertNull(result)
        val captured = assertNotNullAndReturn(allocatedBitmap)
        assertTrue("Bitmap must be recycled on non-success PixelCopy result", captured.isRecycled)
    }

    @Test
    fun synchronousPixelCopyExceptionRecyclesBitmapAndReturnsNull() = runTest {
        var allocatedBitmap: Bitmap? = null

        val result = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 64,
            srcH = 48,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { bmp, _ ->
            allocatedBitmap = bmp
            throw IllegalArgumentException("Surface is no longer valid")
        }

        assertNull(result)
        val captured = assertNotNullAndReturn(allocatedBitmap)
        assertTrue("Bitmap must be recycled when PixelCopy.request throws synchronously", captured.isRecycled)
    }

    @Test
    fun cancellationBeforeFramingStartsRecyclesSourceBitmap() = runTest {
        val framingDispatcher = StandardTestDispatcher(testScheduler)
        var allocatedBitmap: Bitmap? = null
        var framingCalled = false

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                targetWidth = 32,
                targetHeight = 32,
                framingDispatcher = framingDispatcher,
                frameBitmap = { src, w, h, mode ->
                    framingCalled = true
                    SnapshotCapture.frameBitmapToDimensions(src, w, h, mode)
                },
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                onFinished(PixelCopy.SUCCESS)
            }
        }

        val captured = assertNotNullAndReturn(allocatedBitmap)
        assertFalse(framingCalled)

        // Cancel while suspended waiting to enter withContext(framingDispatcher).
        job.cancel()
        testScheduler.advanceUntilIdle()

        assertFalse("Framing lambda should not run after cancellation", framingCalled)
        assertTrue("Source bitmap must be recycled when framing is cancelled", captured.isRecycled)
    }

    @Test
    fun cancellationDuringFramingRecyclesBothSourceAndUnreturnedFramedBitmap() = runTest {
        val framingDispatcher = StandardTestDispatcher(testScheduler)
        var allocatedSource: Bitmap? = null
        var allocatedFramed: Bitmap? = null
        val framingStarted = CompletableDeferred<Unit>()
        lateinit var jobRef: kotlinx.coroutines.Job

        jobRef = launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                targetWidth = 32,
                targetHeight = 32,
                framingDispatcher = framingDispatcher,
                frameBitmap = { src, w, h, _ ->
                    framingStarted.complete(Unit)
                    val out = createBitmap(w, h)
                    allocatedFramed = out
                    // Cancel the outer job before withContext delivers `out`.
                    jobRef.cancel()
                    out
                },
            ) { bmp, onFinished ->
                allocatedSource = bmp
                onFinished(PixelCopy.SUCCESS)
            }
        }

        testScheduler.advanceUntilIdle()
        assertTrue(framingStarted.isCompleted)

        val source = assertNotNullAndReturn(allocatedSource)
        val framed = assertNotNullAndReturn(allocatedFramed)
        assertNotSame(source, framed)
        assertTrue("Source bitmap must be recycled when framing is cancelled mid-flight", source.isRecycled)
        assertTrue("Unreturned framed bitmap must be recycled when framing is cancelled mid-flight", framed.isRecycled)
    }

    @Test
    fun framingExceptionRecyclesSourceBitmapAndPropagates() = runTest {
        val framingDispatcher = StandardTestDispatcher(testScheduler)
        var allocatedSource: Bitmap? = null
        var caught: Throwable? = null

        val deferred = async(start = CoroutineStart.UNDISPATCHED) {
            try {
                SnapshotCapture.captureSurfaceBitmapInternal(
                    srcW = 64,
                    srcH = 48,
                    capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                    targetWidth = 32,
                    targetHeight = 32,
                    framingDispatcher = framingDispatcher,
                    frameBitmap = { _, _, _, _ ->
                        throw IllegalStateException("Simulated framing failure")
                    },
                ) { bmp, onFinished ->
                    allocatedSource = bmp
                    onFinished(PixelCopy.SUCCESS)
                }
            } catch (e: IllegalStateException) {
                caught = e
                null
            }
        }
        testScheduler.advanceUntilIdle()

        assertNull(deferred.await())
        assertNotNull(caught)
        val source = assertNotNullAndReturn(allocatedSource)
        assertTrue("Source bitmap must be recycled when framing throws", source.isRecycled)
    }

    @Test
    fun normalCaptureWithoutFramingReturnsUnrecycledBitmap() = runTest {
        var allocatedSource: Bitmap? = null

        val result = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 64,
            srcH = 48,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { bmp, onFinished ->
            allocatedSource = bmp
            onFinished(PixelCopy.SUCCESS)
        }

        val bmp = assertNotNullAndReturn(result)
        try {
            assertSame(allocatedSource, bmp)
            assertFalse(bmp.isRecycled)
            assertEquals(64, bmp.width)
            assertEquals(48, bmp.height)
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    @Test
    fun normalCaptureWithFramingRecyclesSourceAndReturnsFramedBitmap() = runTest {
        val framingDispatcher = StandardTestDispatcher(testScheduler)
        var allocatedSource: Bitmap? = null

        val deferred = async {
            SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                targetWidth = 32,
                targetHeight = 32,
                framingMode = SnapshotFramingMode.CROP,
                framingDispatcher = framingDispatcher,
            ) { bmp, onFinished ->
                allocatedSource = bmp
                onFinished(PixelCopy.SUCCESS)
            }
        }
        testScheduler.advanceUntilIdle()

        val framed = assertNotNullAndReturn(deferred.await())
        try {
            val source = assertNotNullAndReturn(allocatedSource)
            assertNotSame(source, framed)
            assertTrue("Source bitmap must be recycled after framing produces a new bitmap", source.isRecycled)
            assertFalse("Returned framed bitmap must not be recycled", framed.isRecycled)
            assertEquals(32, framed.width)
            assertEquals(32, framed.height)
        } finally {
            if (!framed.isRecycled) framed.recycle()
        }
    }

    @Test
    fun normalCaptureWithSameInstanceFramingReturnDoesNotRecycleSourceBitmap() = runTest {
        val framingDispatcher = StandardTestDispatcher(testScheduler)
        var allocatedSource: Bitmap? = null

        val deferred = async {
            SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 64,
                srcH = 48,
                capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
                targetWidth = 32,
                targetHeight = 32,
                framingDispatcher = framingDispatcher,
                frameBitmap = { src, _, _, _ -> src },
            ) { bmp, onFinished ->
                allocatedSource = bmp
                onFinished(PixelCopy.SUCCESS)
            }
        }
        testScheduler.advanceUntilIdle()

        val returned = assertNotNullAndReturn(deferred.await())
        try {
            val source = assertNotNullAndReturn(allocatedSource)
            assertSame(source, returned)
            assertFalse("Same-instance return from framing must not be recycled", returned.isRecycled)
        } finally {
            if (!returned.isRecycled) returned.recycle()
        }
    }

    @Test
    fun invalidSurfaceOrDimensionsReturnsNullWithoutRequestingPixelCopy() = runTest {
        var requested = false
        val invalidSurface = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 64,
            srcH = 48,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            isSurfaceValid = false,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { _, _ -> requested = true }
        val zeroWidth = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 0,
            srcH = 48,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            isSurfaceValid = true,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { _, _ -> requested = true }

        assertNull(invalidSurface)
        assertNull(zeroWidth)
        assertFalse(requested)
    }

    @Test
    fun boundedMaxLongEdgePreScalesPixelCopyDestinationPreservingAspectRatio() = runTest {
        val cases = listOf(
            Triple(1080 to 2400, 1080, 486 to 1080),
            Triple(1080 to 2400, 640, 288 to 640),
            Triple(2400 to 1080, 640, 640 to 288),
            Triple(1440 to 3120, 640, 295 to 640),
        )
        for ((src, maxLongEdge, expected) in cases) {
            var allocatedBitmap: Bitmap? = null
            val result = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = src.first,
                srcH = src.second,
                capturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(maxLongEdge),
                framingDispatcher = StandardTestDispatcher(testScheduler),
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                onFinished(PixelCopy.SUCCESS)
            }
            val bmp = assertNotNullAndReturn(result)
            try {
                assertSame(allocatedBitmap, bmp)
                assertFalse(bmp.isRecycled)
                assertEquals("Width mismatch for $src capped to $maxLongEdge", expected.first, bmp.width)
                assertEquals("Height mismatch for $src capped to $maxLongEdge", expected.second, bmp.height)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    @Test
    fun maxLongEdgeZeroOrLargerThanSurfaceKeepsFullNativeDimensions() = runTest {
        val nativeResult = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 1080,
            srcH = 2400,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { _, onFinished -> onFinished(PixelCopy.SUCCESS) }
        val nativeBmp = assertNotNullAndReturn(nativeResult)
        try {
            assertEquals(1080, nativeBmp.width)
            assertEquals(2400, nativeBmp.height)
        } finally {
            if (!nativeBmp.isRecycled) nativeBmp.recycle()
        }

        val smallerSurfaceResult = SnapshotCapture.captureSurfaceBitmapInternal(
            srcW = 640,
            srcH = 480,
            capturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(1080),
            framingDispatcher = StandardTestDispatcher(testScheduler),
        ) { _, onFinished -> onFinished(PixelCopy.SUCCESS) }
        val smallerBmp = assertNotNullAndReturn(smallerSurfaceResult)
        try {
            assertEquals(640, smallerBmp.width)
            assertEquals(480, smallerBmp.height)
        } finally {
            if (!smallerBmp.isRecycled) smallerBmp.recycle()
        }
    }

    @Test
    fun boundedMaxLongEdgeClampsExtremeAspectRatiosToAtLeastOnePixel() {
        assertEquals(640 to 1, SnapshotCapture.computeBoundedCaptureDimensions(10_000, 1, 640))
        assertEquals(1 to 640, SnapshotCapture.computeBoundedCaptureDimensions(1, 10_000, 640))
    }

    @Test
    fun inFlightCancellationWithBoundedMaxLongEdgeRecyclesDownscaledBitmapSafely() = runTest {
        var allocatedBitmap: Bitmap? = null
        var pendingCallback: ((Int) -> Unit)? = null

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            val _ = SnapshotCapture.captureSurfaceBitmapInternal(
                srcW = 1080,
                srcH = 2400,
                capturePolicy = PixelCopyCapturePolicy.FixedMaxLongEdge(640),
                framingDispatcher = StandardTestDispatcher(testScheduler),
            ) { bmp, onFinished ->
                allocatedBitmap = bmp
                pendingCallback = onFinished
            }
        }

        val captured = assertNotNullAndReturn(allocatedBitmap)
        val callback = assertNotNullAndReturn(pendingCallback)
        assertEquals(288, captured.width)
        assertEquals(640, captured.height)
        assertFalse(captured.isRecycled)

        job.cancelAndJoin()
        assertFalse(captured.isRecycled)

        callback(PixelCopy.SUCCESS)
        assertTrue(captured.isRecycled)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun capturePassthroughCompositeBitmapCompositesSuspendingCameraBackgroundAndRecyclesInputs() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cameraBg = createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(20, 140, 220))
        }
        val overlay = createBitmap(40, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.TRANSPARENT)
            setPixel(20, 20, Color.argb(255, 220, 30, 40))
        }

        val deferred = async(dispatcher) {
            SnapshotCapture.capturePassthroughCompositeBitmapInternal(
                cameraBackgroundProvider = {
                    yield()
                    cameraBg
                },
                overlayProvider = {
                    yield()
                    overlay
                },
                compositeDispatcher = dispatcher,
            )
        }
        testScheduler.advanceUntilIdle()

        val result = assertNotNullAndReturn(deferred.await())
        try {
            assertTrue("Camera background bitmap must be recycled after compositing", cameraBg.isRecycled)
            assertTrue("Mutable 3D overlay bitmap should be composited in place", result === overlay)
            assertFalse("Composited output bitmap must remain valid", result.isRecycled)

            val bgPixel = result.getPixel(2, 2)
            assertEquals(Color.rgb(20, 140, 220), bgPixel)
            val fgPixel = result.getPixel(20, 20)
            assertEquals(Color.rgb(220, 30, 40), fgPixel)
        } finally {
            if (!result.isRecycled) result.recycle()
        }
    }

    @Test
    fun capturePassthroughCompositeBitmapReturnsOverlayDirectlyWhenCameraFrameIsNull() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val overlay = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.argb(255, 180, 60, 90))
        }

        val deferred = async(dispatcher) {
            SnapshotCapture.capturePassthroughCompositeBitmapInternal(
                cameraBackgroundProvider = {
                    yield()
                    null
                },
                overlayProvider = {
                    yield()
                    overlay
                },
                compositeDispatcher = dispatcher,
            )
        }
        testScheduler.advanceUntilIdle()

        val result = assertNotNullAndReturn(deferred.await())
        try {
            assertSame("Null camera frame must return the 3D overlay directly", overlay, result)
            assertFalse("Returned 3D overlay must not be recycled", result.isRecycled)
        } finally {
            if (!result.isRecycled) result.recycle()
        }
    }

    @Test
    fun capturePassthroughCompositeBitmapRecyclesCameraBackgroundWhenOverlayIsNull() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cameraBg = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(10, 20, 30))
        }

        val deferred = async(dispatcher) {
            SnapshotCapture.capturePassthroughCompositeBitmapInternal(
                cameraBackgroundProvider = {
                    yield()
                    cameraBg
                },
                overlayProvider = {
                    yield()
                    null
                },
                compositeDispatcher = dispatcher,
            )
        }
        testScheduler.advanceUntilIdle()

        assertNull(deferred.await())
        assertTrue("Camera background must be recycled when overlay capture returns null", cameraBg.isRecycled)
    }

    @Test
    fun capturePassthroughCompositeBitmapRecyclesCameraBackgroundOnOverlayCancellation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val cameraBg = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(50, 100, 150))
        }
        val overlayStarted = CompletableDeferred<Unit>()
        val overlayGate = CompletableDeferred<Bitmap?>()

        val job = launch(dispatcher) {
            val _ = SnapshotCapture.capturePassthroughCompositeBitmapInternal(
                cameraBackgroundProvider = { cameraBg },
                overlayProvider = {
                    val _ = overlayStarted.complete(Unit)
                    overlayGate.await()
                },
                compositeDispatcher = dispatcher,
            )
        }
        testScheduler.advanceUntilIdle()
        overlayStarted.await()
        assertFalse(cameraBg.isRecycled)

        job.cancelAndJoin()
        assertTrue("Camera background must be recycled if cancelled while awaiting 3D overlay", cameraBg.isRecycled)
    }

    @Test
    fun captureWindowBitmapUsesWindowPixelCopyWhenAttachedAndSucceeds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var fallbackCalls = 0
        var windowCopyCalled = false

        val result = SnapshotCapture.captureWindowBitmapInternal(
            hasWindow = true,
            srcW = 64,
            srcH = 36,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = dispatcher,
            requestWindowPixelCopy = { bmp, onFinished ->
                windowCopyCalled = true
                bmp.eraseColor(Color.rgb(12, 34, 56))
                onFinished(PixelCopy.SUCCESS)
            },
            fallbackSurfaceCapture = {
                fallbackCalls++
                createBitmap(32, 32)
            },
        )

        val bitmap = assertNotNullAndReturn(result)
        assertTrue(windowCopyCalled)
        assertEquals(0, fallbackCalls)
        assertEquals(64, bitmap.width)
        assertEquals(36, bitmap.height)
        bitmap.recycle()
    }

    @Test
    fun captureWindowBitmapFallsBackToSurfaceCaptureWhenNoWindowAttached() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fallbackBmp = createBitmap(40, 24)
        var windowCopyCalled = false

        val result = SnapshotCapture.captureWindowBitmapInternal(
            hasWindow = false,
            srcW = 64,
            srcH = 36,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = dispatcher,
            requestWindowPixelCopy = { _, onFinished ->
                windowCopyCalled = true
                onFinished(PixelCopy.SUCCESS)
            },
            fallbackSurfaceCapture = { fallbackBmp },
        )

        assertFalse(windowCopyCalled)
        assertSame(fallbackBmp, result)
        fallbackBmp.recycle()
    }

    @Test
    fun captureWindowBitmapFallsBackToSurfaceCaptureWhenWindowPixelCopyFails() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val fallbackBmp = createBitmap(40, 24)
        var windowBitmap: Bitmap? = null

        val result = SnapshotCapture.captureWindowBitmapInternal(
            hasWindow = true,
            srcW = 64,
            srcH = 36,
            capturePolicy = PixelCopyCapturePolicy.NativeUnbounded,
            framingDispatcher = dispatcher,
            requestWindowPixelCopy = { bmp, onFinished ->
                windowBitmap = bmp
                onFinished(PixelCopy.ERROR_SOURCE_INVALID)
            },
            fallbackSurfaceCapture = { fallbackBmp },
        )

        assertSame(fallbackBmp, result)
        assertTrue("Failed window bitmap must be recycled before fallback", assertNotNullAndReturn(windowBitmap).isRecycled)
        fallbackBmp.recycle()
    }

    private fun <T : Any> assertNotNullAndReturn(value: T?): T {
        assertNotNull(value)
        return value!!
    }
}
