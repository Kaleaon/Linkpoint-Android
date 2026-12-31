package app.linkpoint.viewer.world

import app.linkpoint.core.env.WaterRippleTierConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor

/**
 * Pure-Kotlin behavioral unit tests for [WaterRippleFieldController] and
 * [WaterRippleUploadBufferRing], verifying deferred texture retirement on live disable/resize,
 * synchronous teardown on `destroy()`, pending-destroy gating on `activeTexture`, and triple-buffered
 * upload slot protection.
 */
class WaterRippleGpuFieldTest {

    private class FakeTexture(
        val id: Int,
        val dim: Int,
        var nativeHandle: Long = id.toLong(),
    ) {
        var destroyCount: Int = 0
    }

    private data class RecordedUpload(
        val texture: FakeTexture,
        val buffer: ByteBuffer,
        val snapshot: ByteArray,
        val onComplete: Runnable,
    )

    private class TestHarness(
        frameDelay: Int = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
        useDestroyQueue: Boolean = true,
        private val uploadFailure: RuntimeException? = null,
    ) {
        val destroyedOrder = mutableListOf<FakeTexture>()
        val events = mutableListOf<String>()
        val createdTextures = mutableListOf<FakeTexture>()
        val uploads = mutableListOf<RecordedUpload>()
        private var nextTextureId = 1

        val destroyQueue: DeferredTextureDestroyQueue<FakeTexture>? = if (useDestroyQueue) {
            DeferredTextureDestroyQueue(
                frameDelay = frameDelay,
                isAlive = { it.nativeHandle != 0L },
                destroy = { tex ->
                    tex.destroyCount++
                    tex.nativeHandle = 0L
                    destroyedOrder.add(tex)
                    events.add("destroy:${tex.id}")
                },
            )
        } else {
            null
        }

        val controller = WaterRippleFieldController<FakeTexture>(
            createTexture = { dim ->
                val tex = FakeTexture(id = nextTextureId++, dim = dim)
                createdTextures.add(tex)
                events.add("create:${tex.id}:$dim")
                tex
            },
            uploadTexture = { tex, buf, _, onComplete ->
                uploadFailure?.let { throw it }
                val dup = buf.duplicate()
                val copy = ByteArray(dup.remaining())
                val _ = dup.get(copy)
                uploads.add(RecordedUpload(tex, buf, copy, onComplete))
                events.add("upload:${tex.id}")
            },
            retireTextureDeferred = { old ->
                events.add("retire:${old.id}")
                val queue = destroyQueue
                if (queue != null) {
                    val _ = queue.enqueue(old)
                } else if (old.nativeHandle != 0L) {
                    old.destroyCount++
                    old.nativeHandle = 0L
                    destroyedOrder.add(old)
                    events.add("fallbackDestroy:${old.id}")
                }
            },
            destroyTextureImmediately = { old ->
                events.add("destroyImmediate:${old.id}")
                val queue = destroyQueue
                if (queue != null) {
                    val _ = queue.destroyImmediately(old)
                } else if (old.nativeHandle != 0L) {
                    old.destroyCount++
                    old.nativeHandle = 0L
                    destroyedOrder.add(old)
                    events.add("fallbackDestroy:${old.id}")
                }
            },
            isPendingDestroy = { tex -> destroyQueue?.isPendingDestroy(tex) == true },
            callbackExecutor = Executor { runnable -> runnable.run() },
        )

        fun completeAllUploads() {
            for (upload in uploads) {
                upload.onComplete.run()
            }
        }
    }

    @Test
    fun `live disable unbinds before enqueueing and defers texture destroy by 3 frames`() {
        val harness = TestHarness()
        val queue = harness.destroyQueue!!

        val _ = harness.controller.update(
            avatarX = 128f,
            avatarY = 128f,
            avatarZ = 19.5f,
            waterHeight = 20f,
            dtSeconds = 0.05f,
            config = WaterRippleTierConfig.STANDARD,
        )
        harness.controller.injectImpulse(128f, 128f, 1.5f, 0.8f)

        val tex = harness.createdTextures.single()
        assertTrue(harness.controller.isActive)
        assertSame(tex, harness.controller.activeTexture)

        val _ = harness.controller.update(
            avatarX = 128f,
            avatarY = 128f,
            avatarZ = 19.5f,
            waterHeight = 20f,
            dtSeconds = 0.05f,
            config = WaterRippleTierConfig.DISABLED,
            onBeforeDestroyTexture = { old -> harness.events.add("unbind:${old.id}") },
        )

        assertFalse(harness.controller.isActive)
        assertNull(harness.controller.activeTexture)
        assertEquals(0, tex.destroyCount)
        assertTrue(tex.nativeHandle != 0L)
        assertTrue(queue.isPendingDestroy(tex))
        assertEquals(1, queue.pendingCount)

        val unbindIndex = harness.events.indexOf("unbind:${tex.id}")
        val retireIndex = harness.events.indexOf("retire:${tex.id}")
        assertTrue("onBeforeDestroyTexture must run before enqueue", unbindIndex in 0 until retireIndex)

        // Frames 1 and 2 must keep the retired texture alive for in-flight swapchain frames.
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, tex.destroyCount)

        // Frame 3 destroys the texture exactly once.
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(1, tex.destroyCount)
        assertEquals(0L, tex.nativeHandle)
        assertEquals(listOf(tex), harness.destroyedOrder)
        assertEquals(0, queue.pendingCount)
    }

    @Test
    fun `rapid quality toggles between Standard and High defer and drain retired textures in order`() {
        val harness = TestHarness()
        val queue = harness.destroyQueue!!

        // Frame 0: allocate Standard (32x32).
        val _ = harness.controller.update(10f, 10f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        val texStd1 = harness.createdTextures[0]
        assertEquals(32, texStd1.dim)

        // Keep an upload from texStd1 in flight across resize.
        val inFlightStd1 = harness.uploads.last()
        val expectedBytesBeforeResize = inFlightStd1.snapshot.copyOf()

        // Still frame 0: toggle to High (64x64) -> texStd1 retired, texHigh allocated.
        val _ = harness.controller.update(
            10f,
            10f,
            19.5f,
            20f,
            0.05f,
            WaterRippleTierConfig.HIGH,
            onBeforeDestroyTexture = { old -> harness.events.add("unbind:${old.id}") },
        )
        val texHigh = harness.createdTextures[1]
        assertEquals(64, texHigh.dim)
        assertTrue(queue.isPendingDestroy(texStd1))
        assertFalse(queue.isPendingDestroy(texHigh))
        assertEquals(0, texStd1.destroyCount)

        // Frame 1: toggle back to Standard (32x32) before frame delay finishes.
        assertEquals(0, queue.onFrameCompleted())
        val _ = harness.controller.update(
            10f,
            10f,
            19.5f,
            20f,
            0.05f,
            WaterRippleTierConfig.STANDARD,
            onBeforeDestroyTexture = { old -> harness.events.add("unbind:${old.id}") },
        )
        val texStd2 = harness.createdTextures[2]
        assertEquals(32, texStd2.dim)
        assertTrue(queue.isPendingDestroy(texStd1))
        assertTrue(queue.isPendingDestroy(texHigh))
        assertFalse(queue.isPendingDestroy(texStd2))
        assertEquals(2, queue.pendingCount)

        // In-flight buffer from the retired Standard ring must remain completely intact.
        val dup = inFlightStd1.buffer.duplicate()
        val actualBytesAfterResize = ByteArray(dup.remaining())
        val _ = dup.get(actualBytesAfterResize)
        assertArrayEquals(expectedBytesBeforeResize, actualBytesAfterResize)

        // Frame 2: neither retired texture has reached 3 completed frames yet.
        assertEquals(0, queue.onFrameCompleted())
        assertEquals(0, texStd1.destroyCount)
        assertEquals(0, texHigh.destroyCount)

        // Frame 3: texStd1 reaches delay and destroys; texHigh still waits 1 more frame.
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(1, texStd1.destroyCount)
        assertEquals(0, texHigh.destroyCount)

        // Frame 4: texHigh reaches delay and destroys; active texStd2 remains alive.
        assertEquals(1, queue.onFrameCompleted())
        assertEquals(1, texHigh.destroyCount)
        assertEquals(0, texStd2.destroyCount)
        assertTrue(texStd2.nativeHandle != 0L)
        assertEquals(listOf(texStd1, texHigh), harness.destroyedOrder)
    }

    @Test
    fun `final destroy unbinds and destroys texture immediately without double destroy`() {
        val harness = TestHarness()
        val queue = harness.destroyQueue!!

        val _ = harness.controller.update(5f, 5f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        val tex = harness.createdTextures.single()

        harness.controller.destroy { old -> harness.events.add("unbind:${old.id}") }

        assertFalse(harness.controller.isActive)
        assertNull(harness.controller.activeTexture)
        assertEquals(1, tex.destroyCount)
        assertEquals(0L, tex.nativeHandle)
        assertFalse(queue.isPendingDestroy(tex))
        assertEquals(0, queue.pendingCount)

        val unbindIndex = harness.events.indexOf("unbind:${tex.id}")
        val destroyIndex = harness.events.indexOf("destroyImmediate:${tex.id}")
        assertTrue("onBeforeDestroyTexture must run before destroyImmediately", unbindIndex in 0 until destroyIndex)

        // Subsequent frame drains or repeated destroy() must never double-destroy.
        repeat(4) { assertEquals(0, queue.onFrameCompleted()) }
        harness.controller.destroy()
        assertEquals(1, tex.destroyCount)
    }

    @Test
    fun `activeTexture and isActive return null and false when texture is pending destroy`() {
        val harness = TestHarness()
        val queue = harness.destroyQueue!!

        val _ = harness.controller.update(20f, 20f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        harness.controller.injectImpulse(20f, 20f, 1.5f, 0.9f)
        val tex = harness.createdTextures.single()
        assertTrue(harness.controller.isActive)
        assertSame(tex, harness.controller.activeTexture)

        // Simulate the texture being enqueued externally in the destroyer.
        assertTrue(queue.enqueue(tex))
        assertFalse(harness.controller.isActive)
        assertNull(harness.controller.activeTexture)

        // Further uploads must also be skipped while pending destroy.
        val uploadsBefore = harness.uploads.size
        harness.controller.injectImpulse(20f, 20f, 1.5f, 0.9f)
        assertEquals(uploadsBefore, harness.uploads.size)
    }

    @Test
    fun `null destroyer fallback guards already-destroyed native handles`() {
        val harness = TestHarness(useDestroyQueue = false)

        val _ = harness.controller.update(0f, 0f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        val tex = harness.createdTextures.single()
        // Simulate texture already destroyed natively (nativeObject == 0L).
        tex.nativeHandle = 0L

        val _ = harness.controller.update(0f, 0f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.DISABLED)
        assertEquals(0, tex.destroyCount)
        assertTrue(harness.destroyedOrder.isEmpty())
    }

    @Test
    fun `upload ring has at least 3 slots skips when all in flight and resumes on callback`() {
        val harness = TestHarness()

        // Allocation performs upload #0 (initial neutral slope) into slot 0.
        val _ = harness.controller.update(32f, 32f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        val ring = harness.controller.activeUploadRing
        assertNotNull(ring)
        assertEquals(DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY, ring!!.slotCount)
        assertEquals(3, ring.slotCount)

        // Inject impulses until all 3 slots are in flight without firing callbacks.
        while (harness.uploads.size < 3) {
            harness.controller.injectImpulse(32f, 32f, 1.5f, 0.6f)
        }
        assertEquals(3, harness.uploads.size)
        assertEquals(3, ring.inFlightCount)

        val b0 = harness.uploads[0].buffer
        val b1 = harness.uploads[1].buffer
        val b2 = harness.uploads[2].buffer
        assertNotSame(b0, b1)
        assertNotSame(b1, b2)
        assertNotSame(b0, b2)
        for (buf in listOf(b0, b1, b2)) {
            assertTrue("Expected direct ByteBuffer", buf.isDirect)
            assertEquals(ByteOrder.nativeOrder(), buf.order())
        }

        // Snapshot all 3 in-flight buffer contents.
        val snap0 = harness.uploads[0].snapshot.copyOf()
        val snap1 = harness.uploads[1].snapshot.copyOf()
        val snap2 = harness.uploads[2].snapshot.copyOf()

        // 4th upload while all 3 slots are busy must be skipped without mutating any active buffer.
        harness.controller.injectImpulse(33f, 33f, 2.0f, 1.0f)
        assertEquals(3, harness.uploads.size)
        assertEquals(3, ring.inFlightCount)

        fun readCurrentBytes(buf: ByteBuffer): ByteArray {
            val dup = buf.duplicate()
            val out = ByteArray(dup.remaining())
            val _ = dup.get(out)
            return out
        }
        assertArrayEquals(snap0, readCurrentBytes(b0))
        assertArrayEquals(snap1, readCurrentBytes(b1))
        assertArrayEquals(snap2, readCurrentBytes(b2))

        // Completing slot 1 frees it for the next upload without touching slots 0 or 2.
        harness.uploads[1].onComplete.run()
        assertEquals(2, ring.inFlightCount)

        harness.controller.injectImpulse(33f, 33f, 2.0f, 1.0f)
        assertEquals(4, harness.uploads.size)
        assertSame(b1, harness.uploads[3].buffer)
        assertEquals(3, ring.inFlightCount)
        assertArrayEquals(snap0, readCurrentBytes(b0))
        assertArrayEquals(snap2, readCurrentBytes(b2))

        // Releasing all callbacks brings inFlightCount back to 0.
        harness.completeAllUploads()
        assertEquals(0, ring.inFlightCount)
    }

    @Test
    fun `synchronous upload failure releases slot instead of leaking in-flight flag`() {
        val harness = TestHarness(uploadFailure = IllegalStateException("simulated setImage failure"))

        val _ = assertThrows(IllegalStateException::class.java) {
            val _ = harness.controller.update(0f, 0f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        }
        val ring = harness.controller.activeUploadRing
        assertNotNull(ring)
        assertEquals(0, ring!!.inFlightCount)
    }

    @Test(timeout = 15_000L)
    fun `mid-session release unbinds before deferred retirement clears bytes and allows reallocation`() {
        val harness = TestHarness()
        val queue = harness.destroyQueue!!

        val _ = harness.controller.update(
            avatarX = 64f,
            avatarY = 64f,
            avatarZ = 19.5f,
            waterHeight = 20f,
            dtSeconds = 0.05f,
            config = WaterRippleTierConfig.HIGH,
        )
        harness.controller.injectImpulse(64f, 64f, 1.5f, 0.9f)
        val firstTex = harness.createdTextures.single()
        assertEquals(64L * 64L * 4L, harness.controller.estimatedGpuTextureBytes)
        assertNotNull(harness.controller.activeUploadRing)
        assertTrue(harness.controller.isActive)

        harness.controller.release { old -> harness.events.add("unbind:${old.id}") }

        assertFalse(harness.controller.isActive)
        assertNull(harness.controller.activeTexture)
        assertEquals(0L, harness.controller.estimatedGpuTextureBytes)
        assertNull(harness.controller.activeUploadRing)
        assertEquals(0, firstTex.destroyCount)
        assertTrue(queue.isPendingDestroy(firstTex))
        assertEquals(1, queue.pendingCount)

        val unbindIdx = harness.events.indexOf("unbind:${firstTex.id}")
        val retireIdx = harness.events.indexOf("retire:${firstTex.id}")
        assertTrue("onBeforeDestroyTexture must run before deferred retirement", unbindIdx in 0 until retireIdx)

        // Stopped-trim flush destroys the retired texture immediately without double-destroy.
        assertEquals(1, queue.flushAll())
        assertEquals(1, firstTex.destroyCount)
        assertEquals(0, queue.pendingCount)

        // Repeated release when already empty is a safe no-op.
        harness.controller.release { old -> harness.events.add("unexpected:${old.id}") }
        assertFalse(harness.events.any { it.startsWith("unexpected:") })

        // Subsequent active frame lazily reallocates a fresh texture and staging ring.
        val _ = harness.controller.update(
            avatarX = 64f,
            avatarY = 64f,
            avatarZ = 19.5f,
            waterHeight = 20f,
            dtSeconds = 0.05f,
            config = WaterRippleTierConfig.STANDARD,
        )
        assertEquals(2, harness.createdTextures.size)
        assertNotSame(firstTex, harness.createdTextures[1])
        assertEquals(32L * 32L * 4L, harness.controller.estimatedGpuTextureBytes)
        assertNotNull(harness.controller.activeUploadRing)
    }
}
