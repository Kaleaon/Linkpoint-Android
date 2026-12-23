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

        fun runBatch(workerCount: Int, blackhole: BenchmarkBlackhole? = null): Long {
            val executor = SharedTextureStreamer.createWorkerExecutor(workerCount)
            val pool = SharedRenderResourcePool(
                maxTexturePoolBytes = 64L * 1024L * 1024L,
                maxGeometryPoolBytes = 1024L * 1024L,
                streamerWorkerExecutor = executor,
            )
            val preparedOutputs = arrayOfNulls<PreparedFilamentTexture>(textureCount)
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
                return elapsedNs
            } finally {
                pool.shutdown()
                val _ = executor.shutdownNow()
            }
        }

        val priorityPoolWorkers = minOf(3, Runtime.getRuntime().availableProcessors().coerceAtLeast(1))
        val warmupRounds = 3
        val sampleCount = 15

        // Warm up JIT on both paths before measuring.
        repeat(warmupRounds) {
            val _ = runBatch(workerCount = 1)
            val _ = runBatch(workerCount = priorityPoolWorkers)
        }

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        val singleThreadSamplesNs = LongArray(sampleCount)
        val priorityPoolSamplesNs = LongArray(sampleCount)
        val speedupSamples = DoubleArray(sampleCount)

        for (sampleIdx in 0 until sampleCount) {
            val singleNs = runBatch(workerCount = 1, blackhole = blackhole)
            val poolNs = runBatch(workerCount = priorityPoolWorkers, blackhole = blackhole)
            singleThreadSamplesNs[sampleIdx] = singleNs
            priorityPoolSamplesNs[sampleIdx] = poolNs
            speedupSamples[sampleIdx] = singleNs.toDouble() / poolNs.coerceAtLeast(1L).toDouble()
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
