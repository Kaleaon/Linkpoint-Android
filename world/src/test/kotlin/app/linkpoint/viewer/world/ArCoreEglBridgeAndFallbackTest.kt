package app.linkpoint.viewer.world

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.StudioBackdropMode
import com.google.android.filament.SwapChainFlags
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.DeadlineExceededException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.MissingGlContextException
import com.google.ar.core.exceptions.NotTrackingException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.ResourceExhaustedException
import com.google.ar.core.exceptions.SessionPausedException
import com.google.ar.core.exceptions.TextureNotSetException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArCoreEglBridgeAndFallbackTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun resumeRejectsZeroAndNegativeCameraTextureIdsWithoutActivatingSession() {
        val session = ArCorePassthroughSession(context)

        val zeroErr = session.resume(0)
        assertNotNull("Expected non-null error string for cameraTextureId == 0", zeroErr)
        assertFalse("Session must not be marked active after resume(0)", session.isResumed)
        assertEquals(
            ArCoreFrameUpdateResult.NotReady,
            session.updateFrame(near = 0.1f, far = 100f, dtSeconds = 0.016f, extractLightEstimate = false),
        )

        val negErr = session.resume(-7)
        assertNotNull("Expected non-null error string for negative cameraTextureId", negErr)
        assertFalse("Session must not be marked active after negative texture ID", session.isResumed)
    }

    @Test
    fun sceneLayerRejectsZeroAndNegativeCameraTextureIds() {
        assertFalse(ArCoreFilamentSceneLayer.isValidCameraTextureId(0))
        assertFalse(ArCoreFilamentSceneLayer.isValidCameraTextureId(-1))
        assertTrue(ArCoreFilamentSceneLayer.isValidCameraTextureId(1))
        assertTrue(ArCoreFilamentSceneLayer.isValidCameraTextureId(42))
    }

    @Test
    fun classifyUpdateFrameErrorDistinguishesTransientFromFatalArCoreExceptions() {
        val transientErrors = listOf(
            NotYetAvailableException(),
            DeadlineExceededException(),
            SessionPausedException(),
            NotTrackingException(),
        )
        for (err in transientErrors) {
            assertEquals(
                "Expected TRANSIENT for ${err::class.java.simpleName}",
                ArCoreUpdateErrorDisposition.TRANSIENT,
                ArCorePassthroughSession.classifyUpdateFrameError(err),
            )
        }

        val fatalErrors = listOf(
            MissingGlContextException(),
            CameraNotAvailableException(),
            TextureNotSetException(),
            FatalException(),
            ResourceExhaustedException(),
            SecurityException("Camera permission revoked"),
            IllegalStateException("Session closed"),
        )
        for (err in fatalErrors) {
            assertEquals(
                "Expected FATAL for ${err::class.java.simpleName}",
                ArCoreUpdateErrorDisposition.FATAL,
                ArCorePassthroughSession.classifyUpdateFrameError(err),
            )
        }
    }

    @Test
    fun executeUpdateFrameStepToleratesTransientErrorsResetsOnSuccessAndEscalatesAtThreshold() {
        var closedCount = 0
        var consecutiveErrors = 0

        // Transient NotYetAvailableException below threshold skips frame without closing session.
        val firstSkip = ArCorePassthroughSession.executeUpdateFrameStep(
            onFailureClose = { closedCount++ },
            consecutiveTransientErrors = consecutiveErrors,
            maxConsecutiveTransientErrors = 3,
            onConsecutiveTransientErrorsChanged = { consecutiveErrors = it },
        ) {
            throw NotYetAvailableException()
        }
        assertTrue(firstSkip is ArCoreFrameUpdateResult.TransientSkip)
        assertEquals(0, closedCount)
        assertEquals(1, consecutiveErrors)

        // A successful frame resets consecutive transient error count back to zero.
        val success = ArCorePassthroughSession.executeUpdateFrameStep(
            onFailureClose = { closedCount++ },
            consecutiveTransientErrors = consecutiveErrors,
            maxConsecutiveTransientErrors = 3,
            onConsecutiveTransientErrorsChanged = { consecutiveErrors = it },
        ) {
            dummySnapshot()
        }
        assertTrue(success is ArCoreFrameUpdateResult.Frame)
        assertEquals(0, closedCount)
        assertEquals(0, consecutiveErrors)

        // Reaching threshold of consecutive transient errors closes session and escalates to Failed.
        for (attempt in 1..2) {
            val skip = ArCorePassthroughSession.executeUpdateFrameStep(
                onFailureClose = { closedCount++ },
                consecutiveTransientErrors = consecutiveErrors,
                maxConsecutiveTransientErrors = 3,
                onConsecutiveTransientErrorsChanged = { consecutiveErrors = it },
            ) {
                throw DeadlineExceededException()
            }
            assertTrue("Attempt $attempt should be TransientSkip", skip is ArCoreFrameUpdateResult.TransientSkip)
            assertEquals(0, closedCount)
        }
        val escalated = ArCorePassthroughSession.executeUpdateFrameStep(
            onFailureClose = { closedCount++ },
            consecutiveTransientErrors = consecutiveErrors,
            maxConsecutiveTransientErrors = 3,
            onConsecutiveTransientErrorsChanged = { consecutiveErrors = it },
        ) {
            throw DeadlineExceededException()
        }
        assertTrue("3rd consecutive transient error must escalate to Failed", escalated is ArCoreFrameUpdateResult.Failed)
        assertEquals(1, closedCount)

        // Immediately fatal MissingGlContextException closes session on first occurrence.
        var fatalCloseCount = 0
        val fatalMissingGl = ArCorePassthroughSession.executeUpdateFrameStep(
            onFailureClose = { fatalCloseCount++ },
        ) {
            throw MissingGlContextException()
        }
        assertTrue(fatalMissingGl is ArCoreFrameUpdateResult.Failed)
        assertEquals(1, fatalCloseCount)

        // CancellationException must be rethrown without closing session.
        var cancelCloseCount = 0
        var rethrown = false
        try {
            val _ = ArCorePassthroughSession.executeUpdateFrameStep(
                onFailureClose = { cancelCloseCount++ },
            ) {
                throw CancellationException("Coroutine cancelled")
            }
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue("Expected CancellationException to be rethrown", rethrown)
        assertEquals(0, cancelCloseCount)
    }

    @Test
    fun handleBridgeStepResultPropagatesFatalErrorCleansUpAndTransitionsPolicyToCameraX2d() {
        val events = mutableListOf<String>()
        var arCorePassthroughRequested = true
        var arCoreSessionFailed = false

        // NotReady and TransientSkip must NOT tear down or fire onArCoreSessionError.
        val notReadyPayload = ArCorePassthroughSession.handleBridgeStepResult(
            result = ArCoreBridgeStepResult.NotReady,
            onTeardownAndDisable = { events += "teardown" },
            onSessionError = { events += "error:$it" },
        )
        assertNull(notReadyPayload)
        val transientPayload = ArCorePassthroughSession.handleBridgeStepResult(
            result = ArCoreBridgeStepResult.TransientSkip("NotYetAvailableException"),
            onTeardownAndDisable = { events += "teardown" },
            onSessionError = { events += "error:$it" },
        )
        assertNull(transientPayload)
        assertTrue(events.isEmpty())
        assertTrue(arCorePassthroughRequested)

        // Fatal error tears down scene layer + EGL bridge, clears requested flag, and notifies host.
        val failedPayload = ArCorePassthroughSession.handleBridgeStepResult(
            result = ArCoreBridgeStepResult.Failed("MissingGlContextException", MissingGlContextException()),
            onTeardownAndDisable = {
                events += "teardown"
                arCorePassthroughRequested = false
            },
            onSessionError = { msg ->
                events += "error:$msg"
                arCoreSessionFailed = true
            },
        )
        assertNull(failedPayload)
        assertFalse(arCorePassthroughRequested)
        assertTrue(arCoreSessionFailed)
        assertEquals(listOf("teardown", "error:MissingGlContextException"), events)

        val resolved = CameraPassthroughPolicy.resolveState(
            backdrop = StudioBackdropMode.CAMERA_PASSTHROUGH,
            rendererSupportsPassthrough = true,
            hasCameraHardware = true,
            hasCameraPermission = true,
            permissionDenied = false,
            isWorldResumed = true,
            isSevereThermal = false,
            isInPip = false,
            externalDisplayOnlyMode = false,
            lens = CameraPassthroughLens.REAR,
            arCoreAvailability = ArCoreAvailabilityStatus.SUPPORTED_INSTALLED,
            arCoreSessionFailed = arCoreSessionFailed,
            rendererSupportsArCore = true,
        )
        assertTrue(resolved.isCameraXActive)
        assertFalse(resolved.isArCoreActive)
        assertEquals(CameraPassthroughBackend.CAMERAX_2D, resolved.backend)
        assertEquals(ArCoreFallbackReason.ARCORE_SESSION_FAILED, resolved.arCoreFallbackReason)
        assertEquals(
            SwapChainFlags.CONFIG_TRANSPARENT,
            CameraPassthroughPolicy.resolveSwapChainFlagsForBackend(
                backend = resolved.backend,
                translucentBlendSupported = true,
            ),
        )
    }

    @Test
    fun frameHandoffSlotEvictsReplacedBuffersAndClosesCleanly() {
        val evicted = mutableListOf<String>()
        val slot = ArCoreFrameHandoffSlot<String> { evicted += it }

        slot.publish("frame-1")
        slot.publish("frame-2")
        assertEquals(listOf("frame-1"), evicted)
        assertEquals("frame-2", slot.takeLatest())
        assertNull(slot.takeLatest())

        slot.publish("frame-3")
        slot.closeAndClear()
        assertEquals(listOf("frame-1", "frame-3"), evicted)

        // Late publish after close must immediately evict without retaining the buffer.
        slot.publish("frame-4")
        assertEquals(listOf("frame-1", "frame-3", "frame-4"), evicted)
        assertNull(slot.takeLatest())

        // Idempotent second close.
        slot.closeAndClear()
        assertEquals(listOf("frame-1", "frame-3", "frame-4"), evicted)
    }

    @Test
    fun normalizeRingDimensionBoundsDimensionsSafely() {
        assertEquals(1280, ArCoreEglFrameBridge.normalizeRingDimension(0, 1280))
        assertEquals(720, ArCoreEglFrameBridge.normalizeRingDimension(-10, 720))
        assertEquals(64, ArCoreEglFrameBridge.normalizeRingDimension(16, 720))
        assertEquals(
            ArCoreEglFrameBridge.MAX_RING_DIMENSION,
            ArCoreEglFrameBridge.normalizeRingDimension(3840, 1280),
        )
        assertEquals(1080, ArCoreEglFrameBridge.normalizeRingDimension(1080, 720))
    }

    @Test
    fun consecutiveCameraTransferFailuresTriggerFailoverAndSuccessResetsCounter() {
        val failoverMessages = mutableListOf<String>()
        var consecutiveErrors = 0

        repeat(ArCorePassthroughSession.MAX_CONSECUTIVE_TRANSFER_ERRORS - 1) {
            consecutiveErrors = ArCorePassthroughSession.recordCameraTransferOutcome(
                submitted = false,
                consecutiveErrors = consecutiveErrors,
                onFailover = { failoverMessages += it },
            )
        }
        assertEquals(ArCorePassthroughSession.MAX_CONSECUTIVE_TRANSFER_ERRORS - 1, consecutiveErrors)
        assertTrue(failoverMessages.isEmpty())

        // A single successful transfer resets the consecutive failure counter.
        consecutiveErrors = ArCorePassthroughSession.recordCameraTransferOutcome(
            submitted = true,
            consecutiveErrors = consecutiveErrors,
            onFailover = { failoverMessages += it },
        )
        assertEquals(0, consecutiveErrors)
        assertTrue(failoverMessages.isEmpty())

        // Reaching MAX_CONSECUTIVE_TRANSFER_ERRORS triggers failover and resets the counter.
        repeat(ArCorePassthroughSession.MAX_CONSECUTIVE_TRANSFER_ERRORS) {
            consecutiveErrors = ArCorePassthroughSession.recordCameraTransferOutcome(
                submitted = false,
                consecutiveErrors = consecutiveErrors,
                onFailover = { failoverMessages += it },
            )
        }
        assertEquals(0, consecutiveErrors)
        assertEquals(listOf("ARCore offscreen camera frame transfer failed"), failoverMessages)
    }

    @Test
    fun retiredImageReaderGenerationDefersCloseUntilAllInFlightBuffersRelease() {
        val closedReaders = mutableListOf<String>()
        val gen1 = ArCoreImageReaderGeneration("reader-gen-1") { closedReaders += it }

        // Acquire two in-flight buffers (e.g., one sampled by Filament, one queued in handoff slot).
        assertTrue(gen1.tryAcquireBuffer())
        assertTrue(gen1.tryAcquireBuffer())
        assertEquals(2, gen1.inFlightCount)
        assertFalse(gen1.isRetired)
        assertFalse(gen1.isClosed)

        // Mid-session camera resize retires gen1 while both buffers are still in flight.
        gen1.retire()
        assertTrue(gen1.isRetired)
        assertFalse("Retired generation must stay open while buffers remain in flight", gen1.isClosed)
        assertTrue("reader.close() must not be called while buffers are in flight", closedReaders.isEmpty())

        // Retired generation rejects new buffer acquisitions.
        assertFalse(gen1.tryAcquireBuffer())
        assertEquals(2, gen1.inFlightCount)

        // New generation can allocate and acquire buffers independently without waiting for gen1.
        val gen2 = ArCoreImageReaderGeneration("reader-gen-2") { closedReaders += it }
        assertTrue(gen2.tryAcquireBuffer())
        assertEquals(1, gen2.inFlightCount)

        // Releasing the first buffer from gen1 decrements count to 1; gen1 stays open.
        gen1.onBufferReleased()
        assertEquals(1, gen1.inFlightCount)
        assertFalse(gen1.isClosed)
        assertTrue(closedReaders.isEmpty())

        // Releasing the final buffer from gen1 closes reader-gen-1 immediately while gen2 stays open.
        gen1.onBufferReleased()
        assertEquals(0, gen1.inFlightCount)
        assertTrue(gen1.isClosed)
        assertEquals(listOf("reader-gen-1"), closedReaders)
        assertFalse(gen2.isClosed)

        // Repeated retire() or extra onBufferReleased() calls are idempotent and never double-close.
        gen1.retire()
        gen1.onBufferReleased()
        assertEquals(listOf("reader-gen-1"), closedReaders)

        // Retiring gen2 after its buffer releases closes it immediately.
        gen2.onBufferReleased()
        assertEquals(0, gen2.inFlightCount)
        assertFalse(gen2.isClosed)
        gen2.retire()
        assertTrue(gen2.isClosed)
        assertEquals(listOf("reader-gen-1", "reader-gen-2"), closedReaders)
    }

    @Test
    fun retiredImageReaderGenerationWithZeroInFlightBuffersClosesImmediately() {
        val closedReaders = mutableListOf<String>()
        val gen = ArCoreImageReaderGeneration("reader-empty") { closedReaders += it }

        gen.retire()
        assertTrue(gen.isRetired)
        assertTrue(gen.isClosed)
        assertEquals(listOf("reader-empty"), closedReaders)

        // Idempotent second retire.
        gen.retire()
        assertEquals(listOf("reader-empty"), closedReaders)
    }

    private fun dummySnapshot(): ArCoreFrameSnapshot = ArCoreFrameSnapshot(
        cameraPoseMatrixAr = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        },
        projectionMatrixAr = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = -1f
            this[11] = -1f
            this[14] = -0.2f
        },
        anchorMatrixAr = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        },
        trackingStatus = ArCoreTrackingStatus.SCANNING_SURFACES,
        isAnchored = false,
        hasDetectedPlane = false,
        transformedUvCoords = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f),
        lightEstimate = null,
        anchorYawOffsetRad = 0f,
        avatarScale = 1.0f,
        cameraTextureWidth = 1280,
        cameraTextureHeight = 720,
    )
}
