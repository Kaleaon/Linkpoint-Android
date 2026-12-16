package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.login.Grid
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class ExternalStorageGovernanceTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-ext-storage-gov-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    @Test
    fun initialOverviewDoesNotInvokeExternalStorageContributors() {
        val contributorBytesCalls = AtomicInteger(0)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "zero-io"),
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            eagerScan = false,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = {
                        contributorBytesCalls.incrementAndGet()
                        12L * AssetCacheManager.BYTES_PER_MIB
                    },
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = {
                        contributorBytesCalls.incrementAndGet()
                        30L * AssetCacheManager.BYTES_PER_MIB
                    },
                ),
            ),
        )

        val initial = manager.initialOverview()
        assertEquals(0, contributorBytesCalls.get())
        assertTrue(initial.externalContributorBytes.isEmpty())
        assertEquals(0L, initial.externalContributorsTotalBytes)
        assertEquals(0L, initial.totalBytesUsed)
    }

    @Test
    fun overviewReportsWebViewAndTranslationContributorBytes() {
        val webViewBytes = AtomicLong(15L * AssetCacheManager.BYTES_PER_MIB)
        val mlKitBytes = AtomicLong(60L * AssetCacheManager.BYTES_PER_MIB)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "overview-bytes"),
            initialTotalLimitBytes = 256L * AssetCacheManager.BYTES_PER_MIB,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { webViewBytes.get() },
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                ),
            ),
        )
        manager.textures.putImmediate("tex-1", ByteArray(4096) { 1 })

        val ov = manager.overview()
        assertEquals(15L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS])
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorsTotalBytes)
        assertEquals(4096L + 75L * AssetCacheManager.BYTES_PER_MIB, ov.totalBytesUsed)
        assertEquals(4096L + 75L * AssetCacheManager.BYTES_PER_MIB, ov.allGridsBytesUsed)
    }

    @Test
    fun autoPurgeUnderLowDiskReclaimsContributorsInPriorityOrderAndReducesOverviewBytes() {
        val webViewBytes = AtomicLong(40L * AssetCacheManager.BYTES_PER_MIB)
        val mlKitBytes = AtomicLong(60L * AssetCacheManager.BYTES_PER_MIB)
        val simulatedFreeDisk = AtomicLong(100L * AssetCacheManager.BYTES_PER_MIB)
        val reclaimOrder = mutableListOf<String>()

        lateinit var manager: AssetCacheManager
        manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "low-disk-purge"),
            initialTotalLimitBytes = 512L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 200L * AssetCacheManager.BYTES_PER_MIB,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { simulatedFreeDisk.get() },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimer = { bytesToFree ->
                        // Verify AssetCacheManager.lock is NOT held while reclaimer runs.
                        assertEquals(GridCacheKey.fromGrid(Grid.AGNI), manager.activeGridKey())
                        reclaimOrder += AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS
                        val freed = minOf(mlKitBytes.get(), bytesToFree)
                        mlKitBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { webViewBytes.get() },
                    reclaimer = { bytesToFree ->
                        assertEquals(GridCacheKey.fromGrid(Grid.AGNI), manager.activeGridKey())
                        reclaimOrder += AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES
                        val freed = minOf(webViewBytes.get(), bytesToFree)
                        webViewBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                ),
            ),
        )

        val before = manager.overview()
        assertEquals(100L * AssetCacheManager.BYTES_PER_MIB, before.externalContributorsTotalBytes)
        assertTrue(before.diskPressureActive)

        val summary = manager.autoPurgeIfNeeded(nowMs = 1_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, summary.reason)
        assertEquals(
            listOf(
                AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
            ),
            reclaimOrder,
        )
        assertEquals(2, summary.filesRemoved)
        assertEquals(100L * AssetCacheManager.BYTES_PER_MIB, summary.bytesFreed)

        val after = manager.overview()
        assertEquals(0L, after.externalContributorsTotalBytes)
        assertEquals(0L, after.totalBytesUsed)
    }

    @Test
    fun autoPurgeUnderHighWaterReclaimsContributors() {
        val webViewBytes = AtomicLong(40L * AssetCacheManager.BYTES_PER_MIB)
        val mlKitBytes = AtomicLong(60L * AssetCacheManager.BYTES_PER_MIB)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "high-water-purge"),
            initialTotalLimitBytes = 100L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 0L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { webViewBytes.get() },
                    reclaimer = { bytesToFree ->
                        val freed = minOf(webViewBytes.get(), bytesToFree)
                        webViewBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimer = { bytesToFree ->
                        val freed = minOf(mlKitBytes.get(), bytesToFree)
                        mlKitBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                ),
            ),
        )

        val summary = manager.autoPurgeIfNeeded(nowMs = 2_000_000L)
        assertEquals(PurgeReason.CACHE_HIGH_WATER, summary.reason)
        assertEquals(25L * AssetCacheManager.BYTES_PER_MIB, summary.bytesFreed)
        assertEquals(15L * AssetCacheManager.BYTES_PER_MIB, webViewBytes.get())
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, mlKitBytes.get())
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, manager.overview().totalBytesUsed)
    }
}
