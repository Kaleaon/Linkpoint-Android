package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Repeatable JVM microbenchmark measuring wall-clock preparation latency for 32 concurrent
 * 512x512 RGBA8 sRGB textures (with `preferCompactOpaqueRgb565 = true` and
 * `supportsSrgb8A8 = false`) on a single-thread baseline vs [SharedTextureStreamer]'s bounded
 * priority worker pool.
 */
class SharedTextureStreamerPrepBenchmarkTest {
    @Test
    fun benchmark32Concurrent512x512SrgbRgb565PreparationSpeedup() {
        val textureCount = 32
        val dim = 512
        val pixels = ByteArray(dim * dim * 4) { idx ->
            when (idx and 3) {
                0 -> ((idx * 13) and 0xFF).toByte()
                1 -> ((idx * 29) and 0xFF).toByte()
                2 -> ((idx * 47) and 0xFF).toByte()
                else -> 0xFF.toByte()
            }
        }
        val decodedBatch = List(textureCount) {
            TextureData(
                width = dim,
                height = dim,
                hasAlpha = false,
                levels = listOf(pixels),
                usage = TextureUsage.SRGB_COLOR,
            )
        }
        val prepConfig = FilamentPreparationConfig(
            preferCompactOpaqueRgb565 = true,
            supportsSrgb8A8 = false,
            supportsRgb565 = true,
            enabled = true,
        )
        val checksum = AtomicInteger(0)

        fun runBatch(workerCount: Int): Long {
            val executor = SharedTextureStreamer.createWorkerExecutor(workerCount)
            val pool = SharedRenderResourcePool(
                maxTexturePoolBytes = 64L * 1024L * 1024L,
                maxGeometryPoolBytes = 1024L * 1024L,
                streamerWorkerExecutor = executor,
            )
            try {
                val done = CountDownLatch(textureCount)
                val startNs = System.nanoTime()
                for (i in 0 until textureCount) {
                    val id = UUID(0xBEEFL, i.toLong())
                    val decoded = decodedBatch[i]
                    executor.execute {
                        val prepared = SharedTextureStreamer.prepareFilamentTexture(
                            decoded = decoded,
                            allowCompactRgb565 = true,
                            config = prepConfig,
                        )
                        val stripped = SharedTextureStreamer.stripRawLevels(decoded)
                        val _ = pool.putTexture(id, stripped, filamentPrepared = prepared)
                        val _ = checksum.addAndGet(prepared?.levels?.size ?: 0)
                        done.countDown()
                    }
                }
                assertTrue("Batch of $textureCount textures must complete", done.await(30L, TimeUnit.SECONDS))
                val elapsedNs = System.nanoTime() - startNs
                assertEquals(textureCount, pool.textureCount)
                return elapsedNs
            } finally {
                pool.shutdown()
                val _ = executor.shutdownNow()
            }
        }

        val priorityPoolWorkers = minOf(3, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        // Warm up JIT on both paths before measuring.
        repeat(3) {
            blackhole.consume(runBatch(workerCount = 1))
            blackhole.consume(runBatch(workerCount = priorityPoolWorkers))
        }

        val samples = 15
        val singleThreadSamplesNs = LongArray(samples)
        val priorityPoolSamplesNs = LongArray(samples)

        for (s in 0 until samples) {
            val singleNs = runBatch(workerCount = 1)
            singleThreadSamplesNs[s] = singleNs
            blackhole.consume(singleNs)

            val poolNs = runBatch(workerCount = priorityPoolWorkers)
            priorityPoolSamplesNs[s] = poolNs
            blackhole.consume(poolNs)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected non-zero checksum", checksum.get() > 0)
        assertTrue("Expected blackhole to consume measured samples", blackhole.consumedCount >= samples * 2L)
        assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushedBlackhole)

        BenchmarkReporter.recordNanos(
            suite = "SharedTextureStreamerPrepBenchmarkTest",
            metric = "single_thread_32x512_rgb565_prep",
            samplesNanos = singleThreadSamplesNs,
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedTextureStreamerPrepBenchmarkTest",
            metric = "priority_pool_32x512_rgb565_prep",
            samplesNanos = priorityPoolSamplesNs,
        )

        val singleMedianMs = singleThreadSamplesNs.sorted()[samples / 2] / 1_000_000.0
        val priorityMedianMs = priorityPoolSamplesNs.sorted()[samples / 2] / 1_000_000.0
        val speedup = singleMedianMs / priorityMedianMs.coerceAtLeast(0.001)

        println(
            "SharedTextureStreamerPrepBenchmark (32x 512x512 RGBA8 sRGB -> RGB565 mips, $samples samples): " +
                "single-thread median=%.2f ms, %d-thread priority pool median=%.2f ms (%.2fx speedup)".format(
                    singleMedianMs,
                    priorityPoolWorkers,
                    priorityMedianMs,
                    speedup,
                ),
        )
        if (priorityPoolWorkers >= 2) {
            assertTrue(
                "Expected measurable speedup with $priorityPoolWorkers workers " +
                    "(single median=${"%.2f".format(singleMedianMs)}ms, pool median=${"%.2f".format(priorityMedianMs)}ms)",
                priorityMedianMs < singleMedianMs,
            )
        }
    }
}
