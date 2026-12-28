package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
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

        val priorityPoolWorkers = minOf(3, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val warmupRounds = 15
        val sampleCount = 45

        val singleExecutor = SharedTextureStreamer.createWorkerExecutor(1)
        val poolExecutor = SharedTextureStreamer.createWorkerExecutor(priorityPoolWorkers)
        val singlePool = SharedRenderResourcePool(
            maxTexturePoolBytes = 64L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            streamerWorkerExecutor = singleExecutor,
        )
        val priorityPool = SharedRenderResourcePool(
            maxTexturePoolBytes = 64L * 1024L * 1024L,
            maxGeometryPoolBytes = 1024L * 1024L,
            streamerWorkerExecutor = poolExecutor,
        )
        val textureIds = Array(textureCount) { i -> UUID(0xBEEFL, i.toLong()) }
        val preparedOutputs = arrayOfNulls<PreparedFilamentTexture>(textureCount)

        fun runBatch(
            executor: ExecutorService,
            pool: SharedRenderResourcePool,
            blackhole: BenchmarkBlackhole? = null,
        ): Long {
            val done = CountDownLatch(textureCount)
            val startNs = System.nanoTime()
            for (i in 0 until textureCount) {
                val id = textureIds[i]
                val decoded = decodedBatch[i]
                executor.execute {
                    val prepared = SharedTextureStreamer.prepareFilamentTexture(
                        decoded = decoded,
                        allowCompactRgb565 = true,
                        config = prepConfig,
                    )
                    preparedOutputs[i] = prepared
                    val stripped = SharedTextureStreamer.stripRawLevels(decoded)
                    val _ = pool.putTexture(id, stripped, filamentPrepared = prepared)
                    val _ = checksum.addAndGet(prepared?.levels?.size ?: 0)
                    done.countDown()
                }
            }
            assertTrue("Batch of $textureCount textures must complete", done.await(30L, TimeUnit.SECONDS))
            val elapsedNs = System.nanoTime() - startNs
            val residentCount = pool.textureCount
            assertEquals(textureCount, residentCount)
            if (blackhole != null) {
                for (i in 0 until textureCount) {
                    blackhole.consume(preparedOutputs[i])
                }
                blackhole.consume(residentCount)
            }
            // Release batch allocations immediately after timing so pools do not retain ~20 MiB
            // across consecutive batches.
            preparedOutputs.fill(null)
            pool.clear()
            return elapsedNs
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val singleThreadSamplesNs = LongArray(sampleCount)
        val priorityPoolSamplesNs = LongArray(sampleCount)
        val speedupSamples = DoubleArray(sampleCount)

        try {
            // Isolate single-thread and priority-pool phases with dedicated warmups so 3-thread
            // pool allocation bursts do not trigger GC pauses during single-thread sampling.
            repeat(warmupRounds) {
                val _ = runBatch(singleExecutor, singlePool)
            }
            for (sampleIdx in 0 until sampleCount) {
                singleThreadSamplesNs[sampleIdx] = runBatch(singleExecutor, singlePool, blackhole = blackhole)
            }

            repeat(warmupRounds) {
                val _ = runBatch(poolExecutor, priorityPool)
            }
            for (sampleIdx in 0 until sampleCount) {
                priorityPoolSamplesNs[sampleIdx] = runBatch(poolExecutor, priorityPool, blackhole = blackhole)
            }

            for (sampleIdx in 0 until sampleCount) {
                val singleNs = singleThreadSamplesNs[sampleIdx]
                val poolNs = priorityPoolSamplesNs[sampleIdx]
                speedupSamples[sampleIdx] = singleNs.toDouble() / poolNs.coerceAtLeast(1L).toDouble()
            }
        } finally {
            singlePool.shutdown()
            priorityPool.shutdown()
            val _ = singleExecutor.shutdownNow()
            val _ = poolExecutor.shutdownNow()
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume prepared texture results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "SharedTextureStreamerPrepBenchmarkTest",
            metric = "prepare_32x512_srgb_rgb565_single_thread",
            samplesNanos = singleThreadSamplesNs,
            unit = "ms",
            direction = BenchmarkReporter.Direction.LOWER_IS_BETTER,
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedTextureStreamerPrepBenchmarkTest",
            metric = "prepare_32x512_srgb_rgb565_priority_pool",
            samplesNanos = priorityPoolSamplesNs,
            unit = "ms",
            direction = BenchmarkReporter.Direction.LOWER_IS_BETTER,
        )
        BenchmarkReporter.recordSamples(
            suite = "SharedTextureStreamerPrepBenchmarkTest",
            metric = "prepare_32x512_srgb_rgb565_speedup",
            unit = "ratio",
            samples = speedupSamples,
            direction = BenchmarkReporter.Direction.HIGHER_IS_BETTER,
        )

        val medianSingleMs = singleThreadSamplesNs.sorted()[sampleCount / 2] / 1_000_000.0
        val medianPoolMs = priorityPoolSamplesNs.sorted()[sampleCount / 2] / 1_000_000.0
        val medianSpeedup = speedupSamples.sorted()[sampleCount / 2]
        if (priorityPoolWorkers >= 2) {
            assertTrue(
                "Expected measurable median speedup with $priorityPoolWorkers workers " +
                    "(single=${"%.2f".format(medianSingleMs)}ms, pool=${"%.2f".format(medianPoolMs)}ms, " +
                    "speedup=${"%.2f".format(medianSpeedup)}x)",
                medianSpeedup > 1.0,
            )
        }
    }
}
