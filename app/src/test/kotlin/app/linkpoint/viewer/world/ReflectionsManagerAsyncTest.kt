package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.RegionEnvironment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReflectionsManagerAsyncTest {

    private fun readWorldFile(name: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/world/$name"),
            File("app/src/main/kotlin/app/linkpoint/viewer/world/$name"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$name not found; tried: ${candidates.joinToString()}")
        return file.readText()
    }

    @Test
    fun `async cubemap scheduler dispatches without blocking and drops stale worker results`() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val secondDone = CountDownLatch(1)
            var callCount = 0

            val scheduler = AsyncCubemapScheduler(
                executor = executor,
                ownsExecutor = false,
                generator = { sky, state ->
                    val call = ++callCount
                    if (call == 1) {
                        firstStarted.countDown()
                        val _ = releaseFirst.await(5, TimeUnit.SECONDS)
                    }
                    val cube = DynamicCubemap.generate(sky, state, size = 4)
                    if (call == 2) secondDone.countDown()
                    cube
                },
            )

            val sample1 = RegionEnvironment.FALLBACK.sample(3600.0)
            val sample2 = RegionEnvironment.FALLBACK.sample(7200.0)
            val ambient = floatArrayOf(0.4f, 0.4f, 0.4f)

            // Request 1 returns immediately without blocking on generator.
            assertTrue(scheduler.request(1001L, sample1, ambient))
            assertTrue("Worker must start asynchronously", firstStarted.await(5, TimeUnit.SECONDS))
            assertNull("Result must not be ready while worker is running", scheduler.takeReady())

            // Duplicate request for in-flight fingerprint is ignored.
            assertFalse(scheduler.request(1001L, sample1, ambient))

            // Request 2 supersedes request 1 before request 1 completes.
            assertTrue(scheduler.request(2002L, sample2, ambient))
            releaseFirst.countDown()
            assertTrue("Second job must finish", secondDone.await(5, TimeUnit.SECONDS))

            // Give worker thread a moment to publish pendingResult after latch.
            var ready: AsyncCubemapScheduler.ReadyCubemap? = null
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (ready == null && System.nanoTime() < deadline) {
                ready = scheduler.takeReady()
                if (ready == null) Thread.sleep(5)
            }
            assertNotNull("Latest generation cubemap must be delivered", ready)
            assertEquals("Stale first result must be dropped in favor of latest fingerprint", 2002L, ready!!.fingerprint)
            scheduler.markInstalled(ready.fingerprint)

            // Re-requesting already-installed fingerprint is a no-op.
            assertFalse(scheduler.request(2002L, sample2, ambient))

            // Invalidate drops any pending result.
            assertTrue(scheduler.request(3003L, sample1, ambient))
            scheduler.invalidate()
            assertNull("Invalidated scheduler must drop pending results", scheduler.takeReady())
        } finally {
            val _ = executor.shutdownNow()
        }
    }

    @Test
    fun `pooled cubemap face uploads allocate zero new direct buffers after initial warmup`() {
        val sample = RegionEnvironment.FALLBACK.sample(7200.0)
        val cubemap = DynamicCubemap.generate(sample.sky, sample.state, size = DynamicCubemap.BASE_SIZE)
        val expectedFaceUploads = cubemap.levels * DynamicCubemap.FACE_COUNT
        assertEquals(42, expectedFaceUploads)

        val pool = NativeBufferPool(
            minSlabBytes = NativeBufferPool.DEFAULT_MIN_SLAB_BYTES,
            maxRetainedSlabBytes = 64 * 1024,
            maxTotalRetainedBytes = 512L * 1024L,
        )

        // First rebuild warms the pool; completion callbacks run after upload submission.
        val callbacks1 = ArrayList<Runnable>(expectedFaceUploads)
        ReflectionsManager.uploadCubemapFaces(cubemap, pool) { _, _, _, buf, onComplete ->
            assertTrue("Upload slab must be direct", buf.isDirect)
            callbacks1.add(onComplete)
        }
        assertEquals(expectedFaceUploads, callbacks1.size)
        for (cb in callbacks1) cb.run()
        val missesAfterWarmup = pool.missCount
        assertEquals("Warmup should allocate once per face upload", expectedFaceUploads.toLong(), missesAfterWarmup)

        // Subsequent rebuilds must reuse pooled slabs with zero new direct ByteBuffer allocations.
        for (rebuild in 0 until 3) {
            val callbacks = ArrayList<Runnable>(expectedFaceUploads)
            ReflectionsManager.uploadCubemapFaces(cubemap, pool) { _, _, _, _, onComplete ->
                callbacks.add(onComplete)
            }
            for (cb in callbacks) cb.run()
            assertEquals(
                "Rebuild #$rebuild must allocate zero new direct ByteBuffers after warmup",
                missesAfterWarmup,
                pool.missCount,
            )
        }
        assertEquals((expectedFaceUploads * 3).toLong(), pool.hitCount)
    }

    @Test
    fun `worldRenderer wires async reflections drain, pooled staging, and refraction throttling`() {
        val worldSrc = readWorldFile("WorldRenderer.kt")
        val reflectionsSrc = readWorldFile("ReflectionsManager.kt")

        assertTrue(
            "WorldRenderer passes sharedPool.textureStagingPool to ReflectionsManager",
            worldSrc.contains("ReflectionsManager(") &&
                worldSrc.contains("stagingPool = sharedPool.textureStagingPool"),
        )
        assertTrue(
            "WorldRenderer drains ready reflections atomically on the render thread",
            worldSrc.contains("applyReadyReflections()") &&
                worldSrc.contains("reflections.pollAndInstall("),
        )
        assertTrue(
            "WorldRenderer throttles RefractionPass via FilamentRenderPolicy.shouldRedrawRefractionPass",
            worldSrc.contains("FilamentRenderPolicy.shouldRedrawRefractionPass("),
        )
        assertTrue(
            "ReflectionsManager uses upload completion callbacks for pooled slabs",
            reflectionsSrc.contains("callbackExecutor = DIRECT_CALLBACK_EXECUTOR") &&
                reflectionsSrc.contains("callback = onComplete"),
        )
    }
}
