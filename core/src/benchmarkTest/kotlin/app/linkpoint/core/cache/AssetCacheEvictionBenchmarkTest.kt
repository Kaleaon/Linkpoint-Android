package app.linkpoint.core.cache

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Deterministic pure-JVM microbenchmarks for lock-free inactive grid cache scans in
 * `AssetCacheEviction.kt`:
 * - [resolveInactiveGridSummary] lock-free directory size scanning across inactive grids
 * - [AssetCacheManager.autoPurgeIfNeeded] lock-free inactive eviction unit collection
 */
class AssetCacheEvictionBenchmarkTest {
    @Test
    fun benchmarkLockFreeInactiveGridScans() {
        val tempRoot = Files.createTempDirectory("linkpoint-inactive-cache-bench").toFile()
        try {
            val manager = AssetCacheManager(
                initialRootDir = tempRoot,
                initialGridKey = "agni",
                initialPolicy = DiskSpacePolicy(
                    autoPurgeEnabled = true,
                    maxAssetAgeMs = 30L * 24L * 60L * 60L * 1000L,
                    minFreeDiskBytes = 0L,
                    highWaterRatio = 0.99f,
                    lowWaterRatio = 0.85f,
                ),
                freeSpaceProvider = { 8L * 1024L * 1024L * 1024L },
            )

            val inactiveGridKeys = listOf("osgrid", "kitely", "craft", "metro")
            val bucketDirs = listOf(
                CacheBucket.TEXTURES.dirName,
                CacheBucket.MESHES_ASSETS.dirName,
                CacheBucket.SOUNDS.dirName,
                CacheBucket.STREAMING.dirName,
            )
            val payload = ByteArray(1024) { idx -> (idx and 0xFF).toByte() }
            val fixedMtimeMs = 1_700_000_000_000L
            for (gridKey in inactiveGridKeys) {
                val gridDir = manager.gridDirectory(gridKey)
                for (bucketName in bucketDirs) {
                    val bucketDir = File(gridDir, bucketName)
                    val _ = bucketDir.mkdirs()
                    for (fIdx in 0 until 6) {
                        val file = File(bucketDir, "asset_${gridKey}_${bucketName}_$fIdx.dat")
                        file.writeBytes(payload)
                        val _ = file.setLastModified(fixedMtimeMs + fIdx * 1000L)
                    }
                }
            }

            val gridsRoot = File(tempRoot, AssetCacheManager.GRIDS_DIR_NAME)
            val blackhole = BenchmarkBlackhole()
            val initialBlackholeState = blackhole.flush()

            fun runInactiveSummaryScanBatch(iterations: Int): Long {
                var acc = 0L
                for (i in 0 until iterations) {
                    val summary = manager.resolveInactiveGridSummary(
                        gridsRoot = gridsRoot,
                        currentActiveGridKey = "agni",
                        topologyGeneration = 1L,
                        cachedSummary = null,
                    )
                    acc += summary.bytesUsed + summary.populatedCount.toLong() + summary.entries.size.toLong()
                }
                return acc
            }

            // Use a nowMs well within maxAssetAgeMs of fixedMtimeMs so purgeStaleInactiveGrids
            // executes the full lock-free collectInactiveEvictionUnits scan across all 4 inactive
            // grids on every iteration without mutating the fixture files.
            val scanNowMs = fixedMtimeMs + 60_000L
            fun runInactiveEvictionUnitScanBatch(iterations: Int): Long {
                var acc = 0L
                for (i in 0 until iterations) {
                    val summary = manager.autoPurgeIfNeeded(nowMs = scanNowMs, forceSweep = false)
                    acc += summary.filesRemoved.toLong() + summary.bytesFreed + summary.reason.ordinal.toLong() + 1L
                }
                return acc
            }

            // Sanity checks before timing.
            val initialSummary = manager.resolveInactiveGridSummary(
                gridsRoot = gridsRoot,
                currentActiveGridKey = "agni",
                topologyGeneration = 1L,
                cachedSummary = null,
            )
            assertEquals("Expected all 4 inactive grids populated", inactiveGridKeys.size, initialSummary.populatedCount)
            assertEquals(
                "Expected deterministic inactive byte total",
                inactiveGridKeys.size.toLong() * bucketDirs.size.toLong() * 6L * payload.size.toLong(),
                initialSummary.bytesUsed,
            )

            // Warmup JIT and filesystem dentry cache
            repeat(6) {
                blackhole.consume(runInactiveSummaryScanBatch(iterations = 4))
                blackhole.consume(runInactiveEvictionUnitScanBatch(iterations = 4))
            }

            val samples = 30
            val summaryScanSamplesNs = LongArray(samples)
            val evictionScanSamplesNs = LongArray(samples)

            for (s in 0 until samples) {
                val t0 = System.nanoTime()
                val sumAcc = runInactiveSummaryScanBatch(iterations = 10)
                summaryScanSamplesNs[s] = System.nanoTime() - t0
                blackhole.consume(sumAcc)

                val t1 = System.nanoTime()
                val evictAcc = runInactiveEvictionUnitScanBatch(iterations = 10)
                evictionScanSamplesNs[s] = System.nanoTime() - t1
                blackhole.consume(evictAcc)
            }

            val flushed = blackhole.flush()
            assertTrue("Expected blackhole consumption", blackhole.consumedCount >= samples * 2L)
            assertNotEquals("Blackhole accumulator should advance", initialBlackholeState, flushed)

            BenchmarkReporter.recordNanos(
                suite = "AssetCacheEvictionBenchmarkTest",
                metric = "scan_inactive_grid_summary_4_grids_x10",
                samplesNanos = summaryScanSamplesNs,
            )
            BenchmarkReporter.recordNanos(
                suite = "AssetCacheEvictionBenchmarkTest",
                metric = "purge_stale_inactive_grids_scan_4_grids_x10",
                samplesNanos = evictionScanSamplesNs,
            )
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }
}
