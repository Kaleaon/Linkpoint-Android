package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CubemapGgxPrefilterLifecycleTest {
    @Test
    fun deferredQueueKeepsResourcesAliveUntilOnFrameCompleted() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("face0")
        queue.enqueueRenderTarget("face1")
        queue.enqueueMaterialInstance("face0-mi")
        queue.enqueueMaterialInstance("face1-mi")

        assertTrue("Resources must stay alive while frame is still active", destroyedEvents.isEmpty())
        assertEquals(2, queue.pendingRenderTargetCount)
        assertEquals(2, queue.pendingMaterialInstanceCount)

        queue.onFrameCompleted()

        assertEquals(
            listOf("rt:face0", "rt:face1", "mi:face0-mi", "mi:face1-mi"),
            destroyedEvents,
        )
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
    }

    @Test
    fun onFrameCompletedIsIdempotentAcrossSubsequentFrames() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("mip0-face0")
        queue.enqueueMaterialInstance("mip0-mi0")
        queue.onFrameCompleted()
        queue.onFrameCompleted()

        assertEquals(listOf("rt:mip0-face0", "mi:mip0-mi0"), destroyedEvents)
    }

    @Test
    fun flushAllDrainsQueuedHandlesDuringTeardown() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        queue.enqueueRenderTarget("pending-rt")
        queue.enqueueMaterialInstance("pending-mi")

        queue.flushAll()

        assertEquals(listOf("rt:pending-rt", "mi:pending-mi"), destroyedEvents)
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
    }

    @Test
    fun renderTargetOnlyQueueDefersFaceAndReadbackTargetsAcrossFramesUntilPostFrameRetirement() {
        val destroyedTargets = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, Unit>(
            destroyRenderTarget = { destroyedTargets += it },
            destroyMaterialInstance = {},
        )

        queue.enqueueRenderTarget("probe-face-0")
        queue.enqueueRenderTarget("sh-readback-face-0")
        queue.enqueueRenderTarget("sh-readback-face-1")

        assertTrue("Submitted face and SH readback targets must remain alive until endFrame", destroyedTargets.isEmpty())
        assertEquals(3, queue.pendingRenderTargetCount)

        queue.onFrameCompleted()

        assertEquals(
            listOf("probe-face-0", "sh-readback-face-0", "sh-readback-face-1"),
            destroyedTargets,
        )
        assertEquals(0, queue.pendingRenderTargetCount)

        // Next frame enqueues and flushes cleanly during teardown.
        queue.enqueueRenderTarget("probe-face-1")
        assertEquals(1, queue.pendingRenderTargetCount)
        queue.flushAll()
        assertEquals(
            listOf("probe-face-0", "sh-readback-face-0", "sh-readback-face-1", "probe-face-1"),
            destroyedTargets,
        )
        assertEquals(0, queue.pendingRenderTargetCount)
    }
}
