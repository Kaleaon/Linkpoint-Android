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
    fun multiFrameEnqueuesRetireStrictlyAfterTheirOwningFrameCompletes() {
        val destroyedEvents = mutableListOf<String>()
        val queue = PreViewPassDeferredResourceQueue<String, String>(
            destroyRenderTarget = { destroyedEvents += "rt:$it" },
            destroyMaterialInstance = { destroyedEvents += "mi:$it" },
        )

        // Frame 1: pre-view pass submits mip 0 targets while keeping face material instances alive across frames.
        queue.enqueueRenderTarget("mip0-face0")
        queue.enqueueRenderTarget("mip0-face1")
        assertTrue(destroyedEvents.isEmpty())

        queue.onFrameCompleted()
        assertEquals(listOf("rt:mip0-face0", "rt:mip0-face1"), destroyedEvents)
        assertEquals(0, queue.pendingRenderTargetCount)

        // Frame 2: final mip level finishes session and retires both mip 1 targets and face material instances.
        queue.enqueueRenderTarget("mip1-face0")
        queue.enqueueMaterialInstance("session-face0-mi")
        assertEquals(
            "Frame 2 resources must remain live until Frame 2 endFrame completes",
            listOf("rt:mip0-face0", "rt:mip0-face1"),
            destroyedEvents,
        )

        queue.onFrameCompleted()
        assertEquals(
            listOf("rt:mip0-face0", "rt:mip0-face1", "rt:mip1-face0", "mi:session-face0-mi"),
            destroyedEvents,
        )
        assertEquals(0, queue.pendingRenderTargetCount)
        assertEquals(0, queue.pendingMaterialInstanceCount)
    }
}
