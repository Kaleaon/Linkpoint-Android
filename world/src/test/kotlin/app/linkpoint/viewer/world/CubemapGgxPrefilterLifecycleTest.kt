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
}
