package app.linkpoint.core.net

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.cache.DiskByteCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

/**
 * Deterministic JVM microbenchmark for [CapabilityAssetCache] RAM hits, warm disk hits, and telemetry snapshots.
 */
class CapabilityAssetCacheBenchmarkTest {
    private class StubHttp(private val payload: ByteArray) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, payload)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(405, ByteArray(0))
    }

    @Test
    fun benchmarkRamHitDiskHitAndTelemetrySnapshot() = runBlocking {
        val tempRoot = Files.createTempDirectory("linkpoint-cap-asset-cache-bench").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val diskCache = DiskByteCache(
                initialDir = tempRoot,
                initialMaxBytes = 16L * 1024L * 1024L,
                initialEnabled = true,
                eagerScan = true,
            )
            val payload = ByteArray(2048) { idx -> ((idx * 13) and 0xFF).toByte() }
            val ids = List(32) { idx ->
                UUID(0x5000_0000_0000_0000L + idx.toLong(), 0x6000_0000_0000_0000L + idx.toLong())
            }
            for (id in ids) {
                val _ = diskCache.putImmediate("mesh_id_$id", payload)
            }

            val cache = CapabilityAssetCache(
                http = StubHttp(payload),
                scope = scope,
                capability = { "https://sim.example/cap/GetMesh2" },
                queryParam = "mesh_id",
                label = "MeshBench",
                maxConcurrent = 4,
                ioDispatcher = Dispatchers.Unconfined,
                diskCache = diskCache,
                cacheKeyPrefix = "mesh_id",
                maxCachedBytes = 8L * 1024L * 1024L,
                sizeOf = { it.size.toLong() },
            ) { bytes -> bytes }

            // Populate RAM cache from warm disk once and verify decode result
            for (id in ids) {
                val result = cache.request(id)!!.await().getOrThrow()
                assertEquals(payload.size, result.size)
            }

            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runRamHitBatch(rounds: Int): Long {
                var total = 0L
                for (r in 0 until rounds) {
                    for (id in ids) {
                        val hit = cache.peek(id)
                        if (hit != null) {
                            total += hit.size.toLong()
                        }
                    }
                }
                return total
            }

            suspend fun runDiskHitBatch(): Long {
                cache.trimMemory()
                var total = 0L
                for (id in ids) {
                    val bytes = cache.request(id)!!.await().getOrThrow()
                    total += bytes.size.toLong()
                }
                return total
            }

            fun runTelemetryBatch(iterations: Int): Long {
                var acc = 0L
                for (i in 0 until iterations) {
                    val snap = cache.telemetrySnapshot()
                    acc += snap.ramHits + snap.diskHits + snap.pending.toLong()
                }
                return acc
            }

            // Warmup JIT
            repeat(12) {
                blackhole.consume(runRamHitBatch(rounds = 100))
                blackhole.consume(runDiskHitBatch())
                blackhole.consume(runTelemetryBatch(iterations = 250))
            }

            val samples = 30
            val ramHitSamplesNs = LongArray(samples)
            val diskHitSamplesNs = LongArray(samples)
            val telemetrySamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val ramBytes = runRamHitBatch(rounds = 200)
                ramHitSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(ramBytes)

                val t1 = System.nanoTime()
                val diskBytes = runDiskHitBatch()
                diskHitSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(diskBytes)

                val t2 = System.nanoTime()
                val telemetryAcc = runTelemetryBatch(iterations = 500)
                telemetrySamplesNs[s] = System.nanoTime() - t2
                blackhole.consume(telemetryAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 3L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "CapabilityAssetCacheBenchmarkTest",
                metric = "ram_hit_6400_peeks",
                samplesNanos = ramHitSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "CapabilityAssetCacheBenchmarkTest",
                metric = "disk_hit_32x2kib_reload",
                samplesNanos = diskHitSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "CapabilityAssetCacheBenchmarkTest",
                metric = "telemetry_snapshot_500_calls",
                samplesNanos = telemetrySamplesNs,
            )
        } finally {
            scope.cancel()
            val _ = tempRoot.deleteRecursively()
        }
    }
}
