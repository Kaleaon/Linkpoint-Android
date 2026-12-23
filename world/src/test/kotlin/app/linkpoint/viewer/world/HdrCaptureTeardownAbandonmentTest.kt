package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for offscreen HDR capture teardown and stalled-engine abandonment.
 * Verifies that normal completion and normal destroy release GPU resources exactly once, while
 * abandoning a stalled Filament engine marks in-flight handles abandoned and prevents queued
 * readback callbacks or cleanup blocks from invoking native Filament destroy calls.
 */
class HdrCaptureTeardownAbandonmentTest {

    private class FakeHdrGpuResources(val id: String) : HdrCaptureResourceHandle {
        private val guard = HdrCaptureReleaseGuard()
        var nativeReleaseCalls: Int = 0
            private set

        override val isReleased: Boolean
            get() = guard.isReleased

        override fun markAbandoned() {
            guard.markAbandoned()
        }

        fun releaseNative() {
            val _ = guard.releaseOnce {
                nativeReleaseCalls++
            }
        }
    }

    @Test
    fun `normal release invokes native teardown once and is idempotent`() {
        val resources = FakeHdrGpuResources("normal-1")
        assertFalse(resources.isReleased)

        resources.releaseNative()
        assertTrue(resources.isReleased)
        assertEquals(1, resources.nativeReleaseCalls)

        // Second release must be a no-op.
        resources.releaseNative()
        assertEquals(1, resources.nativeReleaseCalls)
    }

    @Test
    fun `markAbandoned prevents subsequent native release calls`() {
        val resources = FakeHdrGpuResources("abandoned-1")
        assertFalse(resources.isReleased)

        resources.markAbandoned()
        assertTrue(resources.isReleased)
        assertEquals(0, resources.nativeReleaseCalls)

        resources.releaseNative()
        assertEquals(0, resources.nativeReleaseCalls)
    }

    @Test
    fun `normal readback callback delivers frame clears buffer and releases native resources`() {
        val tracker = HdrCaptureResourceTracker<FakeHdrGpuResources>()
        val resources = FakeHdrGpuResources("cb-normal")
        tracker.track(resources)
        assertEquals(1, tracker.activeCount)

        var directBuffer: ByteArray? = ByteArray(16)
        var deliveredFrame: HdrLinearFrame? = null
        var finishCalls = 0
        val expectedFrame = HdrLinearFrame(
            halfFloatRgba = ByteArray(16) { it.toByte() },
            width = 2,
            height = 1,
            exposureEv = 0.5f,
            isBottomUp = true,
        )

        finishHdrReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            readFrame = { expectedFrame },
            finishRequest = { frame ->
                finishCalls++
                deliveredFrame = frame
            },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = resources,
            releaseNative = { it.releaseNative() },
        )

        assertEquals(1, finishCalls)
        assertNotNull(deliveredFrame)
        assertEquals(expectedFrame.width, deliveredFrame?.width)
        assertEquals(expectedFrame.height, deliveredFrame?.height)
        assertNull("directBuffer must be cleared in finally", directBuffer)
        assertEquals(0, tracker.activeCount)
        assertTrue(resources.isReleased)
        assertEquals(1, resources.nativeReleaseCalls)
    }

    @Test
    fun `normal destroy drains and releases all in-flight handles once even when callback runs later`() {
        val tracker = HdrCaptureResourceTracker<FakeHdrGpuResources>()
        val first = FakeHdrGpuResources("destroy-1")
        val second = FakeHdrGpuResources("destroy-2")
        tracker.track(first)
        tracker.track(second)
        assertEquals(2, tracker.activeCount)

        tracker.drainAndReleaseAll { it.releaseNative() }

        assertEquals(0, tracker.activeCount)
        assertEquals(1, first.nativeReleaseCalls)
        assertEquals(1, second.nativeReleaseCalls)

        // Queued callback runs after normal destroy completes.
        var directBuffer: ByteArray? = ByteArray(8)
        var finishedWithFrame: HdrLinearFrame? = HdrLinearFrame(ByteArray(8), 1, 1, 0f, true)
        finishHdrReadbackCallback(
            cancelled = false,
            destroyed = true,
            teardownAbandoned = { false },
            hasBuffer = directBuffer != null,
            readFrame = { error("readFrame must not run when destroyed") },
            finishRequest = { finishedWithFrame = it },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = first,
            releaseNative = { it.releaseNative() },
        )

        assertNull(finishedWithFrame)
        assertNull(directBuffer)
        assertEquals(1, first.nativeReleaseCalls)
    }

    @Test
    fun `abandonAll marks in-flight handles abandoned and post-abandonment callback skips native destroy`() {
        val tracker = HdrCaptureResourceTracker<FakeHdrGpuResources>()
        val first = FakeHdrGpuResources("wedged-1")
        val second = FakeHdrGpuResources("wedged-2")
        tracker.track(first)
        tracker.track(second)
        assertEquals(2, tracker.activeCount)

        // Simulate abandonStalledEngineOnDestroy() on a wedged Filament backend.
        var teardownAbandoned = true
        tracker.abandonAll()

        assertEquals(0, tracker.activeCount)
        assertTrue(first.isReleased)
        assertTrue(second.isReleased)
        assertEquals(0, first.nativeReleaseCalls)
        assertEquals(0, second.nativeReleaseCalls)

        // Simulate queued readRenderTargetPixels callback running later on mainHandler.
        var directBuffer: ByteArray? = ByteArray(16)
        var readFrameCalled = false
        var delivered: HdrLinearFrame? = HdrLinearFrame(ByteArray(8), 1, 1, 0f, true)

        finishHdrReadbackCallback(
            cancelled = false,
            destroyed = true,
            teardownAbandoned = { teardownAbandoned },
            hasBuffer = directBuffer != null,
            readFrame = {
                readFrameCalled = true
                HdrLinearFrame(ByteArray(16), 2, 1, 0f, true)
            },
            finishRequest = { delivered = it },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = first,
            releaseNative = { it.releaseNative() },
        )

        assertFalse("readFrame must not execute after engine abandonment", readFrameCalled)
        assertNull("callback must finish with null after abandonment", delivered)
        assertNull("directBuffer must still be cleared after abandonment", directBuffer)
        assertEquals(0, first.nativeReleaseCalls)

        // Even if releaseNative were called directly on an abandoned handle, it remains a no-op.
        second.releaseNative()
        assertEquals(0, second.nativeReleaseCalls)
    }

    @Test
    fun `late teardownAbandoned during callback skips native destroy and clears buffer`() {
        val tracker = HdrCaptureResourceTracker<FakeHdrGpuResources>()
        val resources = FakeHdrGpuResources("late-abandon")
        tracker.track(resources)

        var teardownAbandoned = false
        var directBuffer: ByteArray? = ByteArray(8)
        var delivered: HdrLinearFrame? = null

        finishHdrReadbackCallback(
            cancelled = false,
            destroyed = false,
            teardownAbandoned = { teardownAbandoned },
            hasBuffer = directBuffer != null,
            readFrame = {
                // Simulate onAbandonStalledBackend flipping teardownAbandoned mid-callback.
                teardownAbandoned = true
                HdrLinearFrame(ByteArray(8), 1, 1, 0f, true)
            },
            finishRequest = { delivered = it },
            clearBuffer = { directBuffer = null },
            tracker = tracker,
            handle = resources,
            releaseNative = { it.releaseNative() },
        )

        assertNotNull(delivered)
        assertNull("directBuffer must be cleared even on late abandonment", directBuffer)
        assertEquals(0, tracker.activeCount)
        assertTrue(resources.isReleased)
        assertEquals(
            "Native teardown must be skipped when teardownAbandoned becomes true before finally",
            0,
            resources.nativeReleaseCalls,
        )
    }

    @Test
    fun `unsubmitted failure cleanup respects teardownAbandoned flag`() {
        val tracker = HdrCaptureResourceTracker<FakeHdrGpuResources>()

        val normalFailed = FakeHdrGpuResources("unsubmitted-normal")
        tracker.track(normalFailed)
        tracker.finishHandle(normalFailed, teardownAbandoned = false) { it.releaseNative() }
        assertEquals(0, tracker.activeCount)
        assertTrue(normalFailed.isReleased)
        assertEquals(1, normalFailed.nativeReleaseCalls)

        val abandonedFailed = FakeHdrGpuResources("unsubmitted-abandoned")
        tracker.track(abandonedFailed)
        tracker.finishHandle(abandonedFailed, teardownAbandoned = true) { it.releaseNative() }
        assertEquals(0, tracker.activeCount)
        assertTrue(abandonedFailed.isReleased)
        assertEquals(0, abandonedFailed.nativeReleaseCalls)
    }
}
