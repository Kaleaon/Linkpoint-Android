package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin behavioral unit tests for [DeferredTextureDestroyQueue] and its interaction with
 * [TextureRebindLogic] (Issue #855: Filament 1.81 `Postcondition in handleCast:131 —
 * use-after-free of Handle with tag=FTexture`).
 */
class DeferredTextureDestroyerTest {

    private class FakeTexture(
        val id: Int,
        var nativeHandle: Long = id.toLong(),
    ) {
        var destroyCount: Int = 0
    }

    private class FakeMaterialInstance(
        var nativeHandle: Long,
        val params: MutableMap<String, Any> = LinkedHashMap(),
    )

    private data class FakeBoundSlot(
        val instance: FakeMaterialInstance,
        val textureParam: String,
        val useFlagParam: String?,
    )

    private fun newQueue(
        frameDelay: Int = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
        destroyedOrder: MutableList<FakeTexture> = mutableListOf(),
    ): DeferredTextureDestroyQueue<FakeTexture> = DeferredTextureDestroyQueue(
        frameDelay = frameDelay,
        isAlive = { it.nativeHandle != 0L },
        destroy = { tex ->
            tex.destroyCount++
            tex.nativeHandle = 0L
            destroyedOrder.add(tex)
        },
    )

    @Test
    fun `enqueue defers texture destruction until frameDelay completed frames`() {
        val destroyed = mutableListOf<FakeTexture>()
        val queue = newQueue(frameDelay = 3, destroyedOrder = destroyed)
        val tex = FakeTexture(30184)

        assertTrue(queue.enqueue(tex))
        assertEquals(1, queue.pendingCount)
        assertTrue(queue.isPendingDestroy(tex))
        assertEquals(0, tex.destroyCount)

        // Frames 1 and 2 must NOT destroy the texture yet (in-flight frames may still reference it).
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(1, queue.pendingCount)
        assertTrue(queue.isPendingDestroy(tex))
        assertEquals(0, tex.destroyCount)

        // Frame 3 completes the delay window and destroys the texture exactly once.
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(0, queue.pendingCount)
        assertFalse(queue.isPendingDestroy(tex))
        assertEquals(1, tex.destroyCount)
        assertEquals(0L, tex.nativeHandle)
        assertEquals(listOf(tex), destroyed)
    }

    @Test
    fun `enqueue guards against double-destroy for duplicate and already-destroyed textures`() {
        val queue = newQueue(frameDelay = 2)
        val liveTex = FakeTexture(100)
        val deadTex = FakeTexture(101, nativeHandle = 0L)

        assertFalse("Already-destroyed texture must not be enqueued", queue.enqueue(deadTex))
        assertEquals(0, queue.pendingCount)

        assertTrue(queue.enqueue(liveTex))
        assertFalse("Duplicate enqueue of pending texture must be ignored", queue.enqueue(liveTex))
        assertEquals(1, queue.pendingCount)

        assertEquals(0, queue.onFrameCompleted())
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(1, liveTex.destroyCount)

        // Re-enqueuing after native destruction must also be a safe no-op.
        assertFalse(queue.enqueue(liveTex))
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(1, liveTex.destroyCount)
    }

    @Test
    fun `flushAll destroys all pending textures immediately and prevents double-destroy`() {
        val destroyed = mutableListOf<FakeTexture>()
        val queue = newQueue(frameDelay = 3, destroyedOrder = destroyed)
        val t1 = FakeTexture(1)
        val t2 = FakeTexture(2)

        assertTrue(queue.enqueue(t1))
        assertEquals(0, queue.onFrameCompleted())
        assertTrue(queue.enqueue(t2))
        assertEquals(2, queue.pendingCount)

        assertEquals(2, queue.flushAll())
        assertEquals(0, queue.pendingCount)
        assertFalse(queue.isPendingDestroy(t1))
        assertFalse(queue.isPendingDestroy(t2))
        assertEquals(listOf(t1, t2), destroyed)
        assertEquals(1, t1.destroyCount)
        assertEquals(1, t2.destroyCount)

        // Subsequent frame completions and flushes must never destroy again.
        repeat(5) { assertEquals(0, queue.onFrameCompleted()) }
        assertEquals(0, queue.flushAll())
        assertEquals(1, t1.destroyCount)
        assertEquals(1, t2.destroyCount)
    }

    @Test
    fun `destroyImmediately cancels queued entry and destroys texture at most once`() {
        val queue = newQueue(frameDelay = 3)
        val tex = FakeTexture(42)

        assertTrue(queue.enqueue(tex))
        assertTrue(queue.isPendingDestroy(tex))

        assertTrue(queue.destroyImmediately(tex))
        assertEquals(1, tex.destroyCount)
        assertEquals(0L, tex.nativeHandle)
        assertFalse(queue.isPendingDestroy(tex))
        assertEquals(0, queue.pendingCount)

        // Calling destroyImmediately again or draining frames must never double-destroy.
        assertFalse(queue.destroyImmediately(tex))
        repeat(4) { assertEquals(0, queue.onFrameCompleted()) }
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `interleaved enqueues across multiple frames drain strictly in retirement order`() {
        val destroyed = mutableListOf<FakeTexture>()
        val queue = newQueue(frameDelay = 2, destroyedOrder = destroyed)
        val tFrame0 = FakeTexture(10)
        val tFrame1 = FakeTexture(20)
        val tFrame2 = FakeTexture(30)

        assertTrue(queue.enqueue(tFrame0)) // retires at frame 2
        assertEquals(0, queue.onFrameCompleted()) // frame 1
        assertTrue(queue.enqueue(tFrame1)) // retires at frame 3
        assertEquals(1, queue.onFrameCompleted()) // frame 2 -> destroys tFrame0
        assertEquals(listOf(tFrame0), destroyed)

        assertTrue(queue.enqueue(tFrame2)) // retires at frame 4
        assertEquals(1, queue.onFrameCompleted()) // frame 3 -> destroys tFrame1
        assertEquals(listOf(tFrame0, tFrame1), destroyed)

        assertEquals(1, queue.onFrameCompleted()) // frame 4 -> destroys tFrame2
        assertEquals(listOf(tFrame0, tFrame1, tFrame2), destroyed)
        assertEquals(0, queue.pendingCount)
    }

    @Test
    fun `rebind and deferred destroy prevents binding pending texture while preserving safe handle until delay elapses`() {
        val queue = newQueue(frameDelay = 3)
        val white = FakeTexture(1)
        val preview = FakeTexture(10)
        val full = FakeTexture(20)
        val mi = FakeMaterialInstance(
            nativeHandle = 500L,
            params = linkedMapOf("uTexture" to preview, "uUseTexture" to 1f),
        )
        val bindings = linkedMapOf(
            preview to mutableListOf(FakeBoundSlot(mi, "uTexture", "uUseTexture")),
        )

        fun validBindable(tex: FakeTexture?): FakeTexture? = tex?.takeIf {
            it.nativeHandle != 0L && !queue.isPendingDestroy(it)
        }

        // Step 1: Preview-to-full promotion rebinds MaterialInstance BEFORE enqueuing preview for deferred destroy.
        val rebound = TextureRebindLogic.rebindSlots(
            slots = bindings.remove(preview),
            hasReplacement = validBindable(full) != null,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot -> slot.instance.params[slot.textureParam] = full },
            trackReplacement = { slot -> bindings.getOrPut(full) { mutableListOf() }.add(slot) },
            retireSlot = {},
        )
        assertEquals(1, rebound)
        assertTrue(queue.enqueue(preview))

        // While preview is pending destroy, its native handle is still alive for in-flight frames,
        // but validBindable() refuses to bind it to any new MaterialInstance.
        assertTrue(preview.nativeHandle != 0L)
        assertEquals(null, validBindable(preview))
        assertEquals(full, mi.params["uTexture"])

        // Step 2: Evict full texture before preview's 3-frame delay finishes.
        val evictedRebound = TextureRebindLogic.rebindSlots(
            slots = bindings.remove(full),
            hasReplacement = false,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.params[slot.textureParam] = white
                slot.useFlagParam?.let { slot.instance.params[it] = 0f }
            },
            trackReplacement = {},
            retireSlot = {},
        )
        assertEquals(1, evictedRebound)
        assertTrue(queue.enqueue(full))
        assertEquals(white, mi.params["uTexture"])
        assertEquals(0f, mi.params["uUseTexture"])
        assertEquals(null, validBindable(full))

        // Step 3: After 3 completed frames, both textures are cleanly destroyed once each.
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(2, queue.onFrameCompleted())
        assertEquals(1, preview.destroyCount)
        assertEquals(1, full.destroyCount)
        assertEquals(0, queue.pendingCount)
    }

    @Test
    fun `zero frameDelay drains on first completed frame`() {
        val queue = newQueue(frameDelay = 0)
        val tex = FakeTexture(7)
        assertTrue(queue.enqueue(tex))
        assertEquals(0, tex.destroyCount)
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(1, tex.destroyCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `negative frameDelay throws IllegalArgumentException`() {
        val _ = newQueue(frameDelay = -1)
    }
}
