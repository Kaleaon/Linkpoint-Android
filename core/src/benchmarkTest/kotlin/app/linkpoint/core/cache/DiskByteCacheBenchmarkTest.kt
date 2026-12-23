package app.linkpoint.core.cache

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/**
 * Deterministic JVM microbenchmark for [DiskByteCache] synchronous writes, warm reads, and LRU trimming.
 */
class DiskByteCacheBenchmarkTest {
    @Test
    fun benchmarkPutGetAndTrim() {
        val tempRoot = Files.createTempDirectory("linkpoint-disk-cache-bench").toFile()
        try {
            val cache = DiskByteCache(
                initialDir = tempRoot,
                initialMaxBytes = 16L * 1024L * 1024L,
                initialEnabled = true,
                eagerScan = true,
            )
            val entryCount = 32
            val keys = List(entryCount) { idx -> "asset_bench_key_$idx" }
            val payloads = List(entryCount) { idx ->
                ByteArray(4096) { b -> ((b * 19 + idx * 37) and 0xFF).toByte() }
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runPutBatch(timestampBase: Long): Long {
                var written = 0L
                for (i in 0 until entryCount) {
                    if (cache.putImmediate(keys[i], payloads[i], timestampMs = timestampBase + i)) {
                        written += payloads[i].size.toLong()
                    }
                }
                return written
            }

            fun runGetBatch(rounds: Int): Long {
                var bytesRead = 0L
                for (r in 0 until rounds) {
                    for (i in 0 until entryCount) {
                        val bytes = cache.get(keys[i])
                        if (bytes != null) {
                            bytesRead += bytes.size.toLong() + bytes[0].toLong()
                        }
                    }
                }
                return bytesRead
            }

            // Warmup JIT and filesystem page cache
            repeat(5) { w ->
                blackhole.consume(runPutBatch(timestampBase = 1_000_000L + w * 100L))
                blackhole.consume(runGetBatch(rounds = 4))
                val trimRes = cache.trimToSize(targetBytes = 64L * 1024L)
                blackhole.consume(trimRes.bytesFreed + trimRes.filesRemoved.toLong())
            }

            val samples = 25
            val putSamplesNs = LongArray(samples)
            val getSamplesNs = LongArray(samples)
            val trimSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val putBytes = runPutBatch(timestampBase = 2_000_000L + s * 100L)
                putSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(putBytes)

                val t1 = System.nanoTime()
                val readBytes = runGetBatch(rounds = 8)
                getSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(readBytes)

                val t2 = System.nanoTime()
                val purge = cache.trimToSize(targetBytes = 64L * 1024L)
                trimSamplesNs[s] = System.nanoTime() - t2
                blackhole.consume(purge.bytesFreed + purge.filesRemoved.toLong())
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 3L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "DiskByteCacheBenchmarkTest",
                metric = "put_immediate_32x4kib",
                samplesNanos = putSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "DiskByteCacheBenchmarkTest",
                metric = "get_warm_256x4kib",
                samplesNanos = getSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "DiskByteCacheBenchmarkTest",
                metric = "trim_to_size_half_budget",
                samplesNanos = trimSamplesNs,
            )
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}
