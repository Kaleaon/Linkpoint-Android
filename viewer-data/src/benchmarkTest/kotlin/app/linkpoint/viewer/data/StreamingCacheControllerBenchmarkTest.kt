package app.linkpoint.viewer.data

import android.content.ContextWrapper
import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Deterministic JVM microbenchmark for [StreamingCacheController] hot paths:
 * - `downloadsExtraBytesUsed()` and `willResetStreamingCache()` lock-guarded budget accounting
 * - `reconfigure()` cache-limit and toggle transitions
 */
class StreamingCacheControllerBenchmarkTest {
    @Test
    fun benchmarkStreamingCacheAccountingAndReconfigure() {
        val tempRoot = Files.createTempDirectory("linkpoint-streaming-cache-bench").toFile()
        try {
            val cacheRoot = File(tempRoot, "active").apply { val _ = mkdirs() }
            val altRoot = File(tempRoot, "alt").apply { val _ = mkdirs() }
            val httpDir = File(cacheRoot, "downloads_http").apply { val _ = mkdirs() }
            val coilDir = File(cacheRoot, "downloads_coil").apply { val _ = mkdirs() }
            val streamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
            File(httpDir, "playlist.bin").writeBytes(ByteArray(4096) { (it and 0xFF).toByte() })
            File(coilDir, "tile.bin").writeBytes(ByteArray(4096) { ((it * 3) and 0xFF).toByte() })
            File(streamingDir, "segment.bin").writeBytes(ByteArray(8192) { ((it * 7) and 0xFF).toByte() })

            val controller = StreamingCacheController(
                context = ContextWrapper(null),
                initialRootDir = cacheRoot,
                initialStreamingLimitBytes = 32L * 1024L * 1024L,
                initialDownloadsLimitBytes = 16L * 1024L * 1024L,
                initialStreamingEnabled = true,
                initialDownloadsEnabled = true,
            )
            try {
                val blackhole = BenchmarkBlackhole()
                val initialBlackholeState = blackhole.flush()

                fun runAccountingBatch(iterations: Int): Long {
                    var total = 0L
                    for (i in 0 until iterations) {
                        val bytes = controller.downloadsExtraBytesUsed()
                        val streamingBytes = controller.streamingBytesUsed()
                        val wouldReset = controller.willResetStreamingCache(
                            newRootDir = if ((i and 1) == 0) cacheRoot else altRoot,
                            newStreamingLimitBytes = 32L * 1024L * 1024L,
                            newStreamingEnabled = true,
                        )
                        total += bytes + streamingBytes + if (wouldReset) 1L else 0L
                    }
                    return total
                }

                fun runReconfigureBatch(iterations: Int): Long {
                    var acc = 0L
                    for (i in 0 until iterations) {
                        val limit = if ((i and 1) == 0) 32L * 1024L * 1024L else 48L * 1024L * 1024L
                        controller.reconfigure(
                            newRootDir = cacheRoot,
                            newStreamingLimitBytes = limit,
                            newDownloadsLimitBytes = 16L * 1024L * 1024L,
                            newStreamingEnabled = true,
                            newDownloadsEnabled = true,
                        )
                        controller.updateCacheLimits(
                            maxMemoryCacheBytes = if ((i and 1) == 0) 32L * 1024L * 1024L else 64L * 1024L * 1024L,
                        )
                        acc += controller.memoryCacheLimitBytes()
                    }
                    return acc
                }

                // Warmup JIT
                repeat(20) {
                    blackhole.consume(runAccountingBatch(iterations = 500))
                    blackhole.consume(runReconfigureBatch(iterations = 1_000))
                }

                val samples = 30
                val accountingSamplesNs = LongArray(samples)
                val reconfigureSamplesNs = LongArray(samples)

                for (s in 0 until samples) {
                    val t0 = System.nanoTime()
                    val accResult = runAccountingBatch(iterations = 1_000)
                    accountingSamplesNs[s] = System.nanoTime() - t0
                    blackhole.consume(accResult)

                    val t1 = System.nanoTime()
                    val reconfResult = runReconfigureBatch(iterations = 4_000)
                    reconfigureSamplesNs[s] = System.nanoTime() - t1
                    blackhole.consume(reconfResult)
                }

                val flushed = blackhole.flush()
                assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
                assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

                BenchmarkReporter.recordNanos(
                    suite = "StreamingCacheControllerBenchmarkTest",
                    metric = "cache_accounting_1000_queries",
                    samplesNanos = accountingSamplesNs,
                )
                BenchmarkReporter.recordNanos(
                    suite = "StreamingCacheControllerBenchmarkTest",
                    metric = "cache_reconfigure_4000_cycles",
                    samplesNanos = reconfigureSamplesNs,
                )
            } finally {
                controller.release()
            }
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}
