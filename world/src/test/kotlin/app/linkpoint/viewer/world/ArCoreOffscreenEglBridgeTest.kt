package app.linkpoint.viewer.world

import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.DeadlineExceededException
import com.google.ar.core.exceptions.FatalException
import com.google.ar.core.exceptions.MissingGlContextException
import com.google.ar.core.exceptions.NotYetAvailableException
import com.google.ar.core.exceptions.SessionPausedException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.pow

class ArCoreOffscreenEglBridgeTest {

    @Test
    fun lifecycleStateMachineAllocatesAndDeletesOesTextureOnlyWhileContextIsCurrent() {
        var eglCreated = false
        var eglDestroyed = false
        var contextCurrent = false
        var allocatedWhileCurrent = false
        var deletedWhileCurrent = false
        var deletedTexId = 0

        val machine = ArCoreEglLifecycleStateMachine(
            createEglResources = {
                eglCreated = true
                true
            },
            makePbufferCurrent = {
                if (!eglCreated || eglDestroyed) return@ArCoreEglLifecycleStateMachine false
                contextCurrent = true
                true
            },
            restoreOrClearCurrent = {
                contextCurrent = false
            },
            allocateOesTexture = {
                allocatedWhileCurrent = contextCurrent
                42
            },
            deleteOesTexture = { id ->
                deletedWhileCurrent = contextCurrent
                deletedTexId = id
            },
            destroyEglResources = {
                eglDestroyed = true
            },
        )

        assertTrue(machine.ensureInitialized())
        assertTrue(machine.isReady)
        assertEquals(42, machine.oesTextureId)
        assertTrue("OES texture must be allocated while offscreen EGL context is current", allocatedWhileCurrent)
        assertFalse("Offscreen EGL context must be unbound after ensureInitialized()", contextCurrent)

        // Calling withContextCurrent makes context current for the block and restores afterwards.
        var blockSawCurrentContext = false
        val result = machine.withContextCurrent {
            blockSawCurrentContext = contextCurrent
            "arcore-frame"
        }
        assertEquals("arcore-frame", result)
        assertTrue(blockSawCurrentContext)
        assertFalse("Offscreen EGL context must be unbound after withContextCurrent()", contextCurrent)

        // Destroying deletes OES texture while context is current, then tears down EGL.
        machine.destroy()
        assertFalse(machine.isReady)
        assertEquals(0, machine.oesTextureId)
        assertTrue("OES texture must be deleted while offscreen EGL context is current", deletedWhileCurrent)
        assertEquals(42, deletedTexId)
        assertTrue(eglDestroyed)
        assertFalse("Offscreen EGL context must be unbound after destroy()", contextCurrent)

        // Idempotent second destroy should not re-delete texture.
        deletedTexId = 0
        machine.destroy()
        assertEquals(0, deletedTexId)
    }

    @Test
    fun lifecycleStateMachineUnbindsContextWhenScopedBlockThrows() {
        var contextCurrent = false
        val machine = ArCoreEglLifecycleStateMachine(
            createEglResources = { true },
            makePbufferCurrent = {
                contextCurrent = true
                true
            },
            restoreOrClearCurrent = {
                contextCurrent = false
            },
            allocateOesTexture = { 7 },
            deleteOesTexture = {},
            destroyEglResources = {},
        )

        assertTrue(machine.ensureInitialized())
        try {
            machine.withContextCurrent {
                assertTrue(contextCurrent)
                throw IllegalArgumentException("simulated ARCore failure")
            }
            fail("Expected exception to propagate")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertFalse("Context must be unbound in finally even when block throws", contextCurrent)
    }

    @Test
    fun lifecycleStateMachineCleansUpIfOesTextureAllocationReturnsZero() {
        var eglDestroyed = false
        val machine = ArCoreEglLifecycleStateMachine(
            createEglResources = { true },
            makePbufferCurrent = { true },
            restoreOrClearCurrent = {},
            allocateOesTexture = { 0 },
            deleteOesTexture = { fail("Zero texture ID must not be deleted") },
            destroyEglResources = { eglDestroyed = true },
        )

        assertFalse(machine.ensureInitialized())
        assertFalse(machine.isReady)
        assertEquals(0, machine.oesTextureId)
        assertTrue("Partial EGL resources must be destroyed when OES allocation fails", eglDestroyed)
    }

    @Test
    fun lifecycleStateMachineRejectsWithContextCurrentAfterDestroy() {
        val machine = ArCoreEglLifecycleStateMachine(
            createEglResources = { true },
            makePbufferCurrent = { true },
            restoreOrClearCurrent = {},
            allocateOesTexture = { 9 },
            deleteOesTexture = {},
            destroyEglResources = {},
        )

        assertTrue(machine.ensureInitialized())
        machine.destroy()

        try {
            machine.withContextCurrent { Unit }
            fail("Expected IllegalStateException after destroy()")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun errorTrackerClassifiesFatalExceptionsAsImmediatelyUnrecoverable() {
        val fatalErrors = listOf(
            MissingGlContextException(),
            FatalException("driver fault"),
            CameraNotAvailableException(),
            SecurityException("camera permission revoked"),
            IllegalStateException("offscreen EGL context lost"),
        )
        for (err in fatalErrors) {
            val tracker = ArCoreUpdateErrorTracker(maxConsecutiveTransientErrors = 5)
            val result = tracker.classifyFailure(err)
            assertTrue("Expected Error for ${err.javaClass.simpleName}", result is ArCoreFrameUpdateResult.Error)
            assertTrue(
                "Expected ${err.javaClass.simpleName} to be immediately unrecoverable",
                (result as ArCoreFrameUpdateResult.Error).unrecoverable,
            )
        }
    }

    @Test
    fun errorTrackerTreatsSessionPausedAsNotReadyAndEscalatesPersistentTransientErrors() {
        val tracker = ArCoreUpdateErrorTracker(maxConsecutiveTransientErrors = 3)

        assertEquals(ArCoreFrameUpdateResult.NotReady, tracker.classifyFailure(SessionPausedException()))

        val first = tracker.classifyFailure(NotYetAvailableException()) as ArCoreFrameUpdateResult.Error
        assertFalse(first.unrecoverable)

        val second = tracker.classifyFailure(DeadlineExceededException()) as ArCoreFrameUpdateResult.Error
        assertFalse(second.unrecoverable)

        // A successful frame resets the consecutive transient failure counter.
        tracker.recordSuccess()
        val afterSuccess = tracker.classifyFailure(NotYetAvailableException()) as ArCoreFrameUpdateResult.Error
        assertFalse(afterSuccess.unrecoverable)

        val secondAfterReset = tracker.classifyFailure(NotYetAvailableException()) as ArCoreFrameUpdateResult.Error
        assertFalse(secondAfterReset.unrecoverable)

        val thirdAfterReset = tracker.classifyFailure(NotYetAvailableException()) as ArCoreFrameUpdateResult.Error
        assertTrue("Expected persistent transient failures to become unrecoverable at threshold", thirdAfterReset.unrecoverable)
    }

    @Test
    fun errorTrackerRethrowsCancellationException() {
        val tracker = ArCoreUpdateErrorTracker()
        try {
            val _ = tracker.classifyFailure(CancellationException("cancelled"))
            fail("CancellationException must be rethrown")
        } catch (_: CancellationException) {
            // expected
        }
    }

    @Test
    fun srgbToLinearAndExposureMathMatchesIec61966TransferCurve() {
        // Mirrors materials/ar_camera_bg.mat srgbToLinear(c) * getExposure().
        fun srgbToLinearChannel(c: Float): Float {
            val safe = c.coerceAtLeast(0f)
            return if (safe <= 0.04045f) {
                safe / 12.92f
            } else {
                ((safe + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
            }
        }

        // Black stays 0, white stays 1, negative values clamp to 0.
        assertEquals(0f, srgbToLinearChannel(-0.25f), 1e-6f)
        assertEquals(0f, srgbToLinearChannel(0f), 1e-6f)
        assertEquals(1f, srgbToLinearChannel(1f), 1e-5f)

        // Linear toe below 0.04045.
        assertEquals(0.02f / 12.92f, srgbToLinearChannel(0.02f), 1e-6f)

        // Mid-gray sRGB 0.5 decodes to ~0.214041 linear (prevents washed-out backdrop in Filament HDR).
        val midLinear = srgbToLinearChannel(0.5f)
        assertEquals(0.214041f, midLinear, 1e-4f)

        // Exposure scaling preserves linear luminance ratios.
        val exposure = 1.6f
        assertEquals(midLinear * exposure, srgbToLinearChannel(0.5f) * exposure, 1e-6f)
    }
}
