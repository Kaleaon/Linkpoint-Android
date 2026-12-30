package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.cache.ExternalStorageContributor
import app.linkpoint.core.cache.ExternalStorageReclaimPolicy
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.login.Grid
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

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
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = {
                        contributorBytesCalls.incrementAndGet()
                        30L * AssetCacheManager.BYTES_PER_MIB
                    },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )

        val initial = manager.initialOverview()
        assertEquals(0, contributorBytesCalls.get())
        assertTrue(initial.externalContributorBytes.isEmpty())
        assertEquals(0L, initial.externalContributorsTotalBytes)
        assertEquals(0L, initial.sharedExternalBytesUsed)
        assertTrue(initial.sharedExternalContributorBytes.isEmpty())
        assertEquals(0L, initial.activeGridBytesUsed)
        assertEquals(0L, initial.totalBytesUsed)
    }

    @Test
    fun initialOverviewDoesNotInvokePerGridExternalStorageProvider() {
        val perGridCalls = AtomicInteger(0)
        val sharedCalls = AtomicInteger(0)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "zero-io-per-grid"),
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            eagerScan = false,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = {
                        sharedCalls.incrementAndGet()
                        2L * AssetCacheManager.BYTES_PER_MIB
                    },
                    perGridBytesProvider = {
                        perGridCalls.incrementAndGet()
                        mapOf(
                            GridCacheKey.fromGrid(Grid.AGNI) to 8L * AssetCacheManager.BYTES_PER_MIB,
                            GridCacheKey.fromGrid(Grid.OSGRID) to 4L * AssetCacheManager.BYTES_PER_MIB,
                        )
                    },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )

        val initial = manager.initialOverview()
        assertEquals(0, sharedCalls.get())
        assertEquals(0, perGridCalls.get())
        assertEquals(0L, initial.activeGridBytesUsed)
        assertEquals(0L, initial.sharedExternalBytesUsed)
        assertEquals(0L, initial.allGridsBytesUsed)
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
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )
        manager.textures.putImmediate("tex-1", ByteArray(4096) { 1 })

        val ov = manager.overview()
        assertEquals(15L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS])
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorsTotalBytes)
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalBytesUsed)
        assertEquals(15L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS])
        assertEquals(4096L, ov.activeGridBytesUsed)
        assertEquals(4096L, ov.totalBytesUsed)
        assertEquals(4096L, ov.allGridsBytesUsed)
        assertEquals(ov.allGridsBytesUsed, ov.gridEntries.sumOf { it.bytesUsed })
        assertEquals(4096L + 75L * AssetCacheManager.BYTES_PER_MIB, manager.allGridsTotalBytesUsed())
    }

    @Test
    fun overviewAttributesPerGridExternalBytesSeparatesSharedStorageAndIncludesWebViewOnlyInactiveGrids() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val perGridWebView = linkedMapOf(
            agniKey to 10L * AssetCacheManager.BYTES_PER_MIB,
            osgridKey to 5L * AssetCacheManager.BYTES_PER_MIB,
            aditiKey to 3L * AssetCacheManager.BYTES_PER_MIB,
        )
        val sharedWebViewOverhead = AtomicLong(2L * AssetCacheManager.BYTES_PER_MIB)
        val mlKitBytes = AtomicLong(60L * AssetCacheManager.BYTES_PER_MIB)

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "per-grid-attribution"),
            initialTotalLimitBytes = 256L * AssetCacheManager.BYTES_PER_MIB,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { sharedWebViewOverhead.get() },
                    perGridBytesProvider = { LinkedHashMap(perGridWebView) },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )
        manager.textures.putImmediate("tex-agni", ByteArray(4096) { 1 })
        // Create an inactive asset directory ONLY for aditi (osgrid is WebView-only with no asset dir).
        val aditiAssetDir = manager.gridDirectory(aditiKey).apply { mkdirs() }
        File(aditiAssetDir, "aditi-tex.dat").writeBytes(ByteArray(2048) { 2 })

        val ov = manager.overview()
        val expectedAgni = 4096L + 10L * AssetCacheManager.BYTES_PER_MIB
        val expectedOsgrid = 5L * AssetCacheManager.BYTES_PER_MIB
        val expectedAditi = 2048L + 3L * AssetCacheManager.BYTES_PER_MIB

        assertEquals(expectedAgni, ov.activeGridBytesUsed)
        assertEquals(expectedAgni, ov.totalBytesUsed)
        assertEquals(expectedAgni, ov.gridEntries.first { it.isActive }.bytesUsed)
        assertEquals(expectedOsgrid, ov.gridEntries.first { it.gridKey == osgridKey && !it.isActive }.bytesUsed)
        assertEquals(expectedAditi, ov.gridEntries.first { it.gridKey == aditiKey && !it.isActive }.bytesUsed)
        assertEquals(expectedAgni + expectedOsgrid + expectedAditi, ov.allGridsBytesUsed)
        assertEquals(ov.allGridsBytesUsed, ov.gridEntries.sumOf { it.bytesUsed })
        assertEquals(62L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalBytesUsed)
        assertEquals(2L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS])
        assertEquals(20L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(80L * AssetCacheManager.BYTES_PER_MIB, ov.externalContributorsTotalBytes)
        assertEquals(ov.allGridsBytesUsed + ov.sharedExternalBytesUsed, manager.allGridsTotalBytesUsed())

        // Clearing active grid drops active-grid usage to 0 while keeping other grids and shared storage intact.
        manager.clearAll()
        val _ = perGridWebView.remove(agniKey)
        val afterActiveClear = manager.overview()
        assertEquals(0L, afterActiveClear.activeGridBytesUsed)
        assertEquals(0L, afterActiveClear.gridEntries.first { it.isActive }.bytesUsed)
        assertEquals(expectedOsgrid + expectedAditi, afterActiveClear.allGridsBytesUsed)
        assertEquals(afterActiveClear.allGridsBytesUsed, afterActiveClear.gridEntries.sumOf { it.bytesUsed })
        assertEquals(62L * AssetCacheManager.BYTES_PER_MIB, afterActiveClear.sharedExternalBytesUsed)

        // Removing the WebView-only inactive grid removes its row from gridEntries.
        val _ = perGridWebView.remove(osgridKey)
        val afterOsgridClear = manager.overview()
        assertTrue(afterOsgridClear.gridEntries.none { it.gridKey == osgridKey })
        assertEquals(expectedAditi, afterOsgridClear.allGridsBytesUsed)
        assertEquals(afterOsgridClear.allGridsBytesUsed, afterOsgridClear.gridEntries.sumOf { it.bytesUsed })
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
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val perGridWebViewBytes = AtomicLong(30L * AssetCacheManager.BYTES_PER_MIB)
        val sharedWebViewBytes = AtomicLong(10L * AssetCacheManager.BYTES_PER_MIB)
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
                    bytesUsedProvider = { sharedWebViewBytes.get() },
                    perGridBytesProvider = {
                        val v = perGridWebViewBytes.get()
                        if (v > 0L) mapOf(osgridKey to v) else emptyMap()
                    },
                    reclaimer = { bytesToFree ->
                        val freedPerGrid = minOf(perGridWebViewBytes.get(), bytesToFree)
                        perGridWebViewBytes.addAndGet(-freedPerGrid)
                        val remaining = bytesToFree - freedPerGrid
                        val freedShared = minOf(sharedWebViewBytes.get(), remaining)
                        sharedWebViewBytes.addAndGet(-freedShared)
                        val freed = freedPerGrid + freedShared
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
        assertEquals(5L * AssetCacheManager.BYTES_PER_MIB, perGridWebViewBytes.get())
        assertEquals(10L * AssetCacheManager.BYTES_PER_MIB, sharedWebViewBytes.get())
        assertEquals(60L * AssetCacheManager.BYTES_PER_MIB, mlKitBytes.get())
        val after = manager.overview()
        assertEquals(5L * AssetCacheManager.BYTES_PER_MIB, after.allGridsBytesUsed)
        assertEquals(70L * AssetCacheManager.BYTES_PER_MIB, after.sharedExternalBytesUsed)
        assertEquals(75L * AssetCacheManager.BYTES_PER_MIB, manager.allGridsTotalBytesUsed())
    }

    @Test
    fun atomicSnapshotProviderReadsOncePerCallAndNeverDoubleCountsAcrossSwaps() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val constantTotal = 40L * AssetCacheManager.BYTES_PER_MIB
        val beforeSwap = ExternalStorageSnapshot(
            sharedBytes = 30L * AssetCacheManager.BYTES_PER_MIB,
            perGridBytes = mapOf(agniKey to 10L * AssetCacheManager.BYTES_PER_MIB),
        )
        val afterSwap = ExternalStorageSnapshot(
            sharedBytes = 10L * AssetCacheManager.BYTES_PER_MIB,
            perGridBytes = mapOf(
                agniKey to 10L * AssetCacheManager.BYTES_PER_MIB,
                osgridKey to 20L * AssetCacheManager.BYTES_PER_MIB,
            ),
        )
        val currentSnapshot = AtomicReference(beforeSwap)
        val snapshotReads = AtomicInteger(0)
        val legacyCalls = AtomicInteger(0)
        val reclaimCalls = AtomicInteger(0)

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "atomic-snapshot"),
            initialTotalLimitBytes = 50L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 0L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            eagerScan = false,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = {
                        legacyCalls.incrementAndGet()
                        999L * AssetCacheManager.BYTES_PER_MIB
                    },
                    perGridBytesProvider = {
                        legacyCalls.incrementAndGet()
                        mapOf(osgridKey to 999L * AssetCacheManager.BYTES_PER_MIB)
                    },
                    snapshotProvider = {
                        // Flip snapshot on every read to verify each caller reads only once.
                        val readIndex = snapshotReads.incrementAndGet()
                        if (readIndex % 2 == 1) {
                            currentSnapshot.getAndSet(afterSwap)
                        } else {
                            currentSnapshot.getAndSet(beforeSwap)
                        }
                    },
                    reclaimer = {
                        reclaimCalls.incrementAndGet()
                        PurgeResult()
                    },
                ),
            ),
        )

        // initialOverview() must remain zero-I/O and never invoke snapshotProvider.
        val initial = manager.initialOverview()
        assertEquals(0, snapshotReads.get())
        assertEquals(0, legacyCalls.get())
        assertEquals(0L, initial.externalContributorsTotalBytes)
        assertEquals(0L, initial.sharedExternalBytesUsed)

        // First overview() reads beforeSwap in a single snapshot call.
        val firstOverview = manager.overview()
        assertEquals(1, snapshotReads.get())
        assertEquals(0, legacyCalls.get())
        assertEquals(30L * AssetCacheManager.BYTES_PER_MIB, firstOverview.sharedExternalBytesUsed)
        assertEquals(10L * AssetCacheManager.BYTES_PER_MIB, firstOverview.activeGridBytesUsed)
        assertEquals(constantTotal, firstOverview.externalContributorsTotalBytes)
        assertEquals(constantTotal, firstOverview.allGridsBytesUsed + firstOverview.sharedExternalBytesUsed)

        // Second overview() reads afterSwap in a single snapshot call without mixing buckets.
        val secondOverview = manager.overview()
        assertEquals(2, snapshotReads.get())
        assertEquals(0, legacyCalls.get())
        assertEquals(10L * AssetCacheManager.BYTES_PER_MIB, secondOverview.sharedExternalBytesUsed)
        assertEquals(10L * AssetCacheManager.BYTES_PER_MIB, secondOverview.activeGridBytesUsed)
        assertEquals(30L * AssetCacheManager.BYTES_PER_MIB, secondOverview.allGridsBytesUsed)
        assertEquals(constantTotal, secondOverview.externalContributorsTotalBytes)
        assertEquals(constantTotal, secondOverview.allGridsBytesUsed + secondOverview.sharedExternalBytesUsed)

        // allGridsTotalBytesUsed() reads once per call and never double-counts to 60 MiB.
        assertEquals(constantTotal, manager.allGridsTotalBytesUsed())
        assertEquals(3, snapshotReads.get())
        assertEquals(constantTotal, manager.allGridsTotalBytesUsed())
        assertEquals(4, snapshotReads.get())

        // High-water mark is 45 MiB (90% of 50 MiB); 40 MiB must not trigger spurious eviction.
        val purgeSummary = manager.autoPurgeIfNeeded(nowMs = 3_000_000L)
        assertEquals(PurgeReason.NONE, purgeSummary.reason)
        assertEquals(0, reclaimCalls.get())
        assertEquals(0, legacyCalls.get())
    }

    @Test
    fun failingAndNegativeAtomicSnapshotProvidersDegradeSafelyToZero() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "atomic-snapshot-guards"),
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    snapshotProvider = { error("boom") },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = -512L,
                            perGridBytes = mapOf(agniKey to -1024L),
                        )
                    },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )

        val ov = manager.overview()
        assertEquals(0L, ov.externalContributorsTotalBytes)
        assertEquals(0L, ov.sharedExternalBytesUsed)
        assertEquals(0L, ov.activeGridBytesUsed)
        assertEquals(0L, manager.allGridsTotalBytesUsed())
    }

    @Test
    fun overviewSeparatesReclaimableAndPreservedBytesAcrossActiveInactiveAndSharedContributors() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val kitelyKey = GridCacheKey.fromGrid(Grid.KITELY)
        val mib = AssetCacheManager.BYTES_PER_MIB

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "clear-lifecycle-separation"),
            initialTotalLimitBytes = 256L * mib,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 2L * mib,
                            perGridBytes = mapOf(
                                agniKey to 3L * mib,
                                osgridKey to 4L * mib,
                            ),
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { 30L * mib },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                    purgePriority = 2,
                    bytesUsedProvider = { 6L * mib },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK,
                    purgePriority = 3,
                    perGridBytesProvider = {
                        mapOf(
                            agniKey to 1L * mib,
                            osgridKey to 2L * mib,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_BUG_REPORTS,
                    purgePriority = 4,
                    bytesUsedProvider = { 5L * mib },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                    purgePriority = 5,
                    bytesUsedProvider = { 1L * mib },
                    perGridBytesProvider = {
                        mapOf(
                            agniKey to 7L * mib,
                            osgridKey to 8L * mib,
                            kitelyKey to 9L * mib,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX,
                    purgePriority = 6,
                    bytesUsedProvider = { 3L * mib },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )
        manager.textures.putImmediate("agni-tex", ByteArray(4096) { 0x42 })

        val ov = manager.overview()

        // Active grid (agni): 4096 B bucket + 3 MiB webview + 1 MiB lookbook reclaimable; 7 MiB chat logs preserved.
        val expectedAgniReclaimable = 4096L + 3L * mib + 1L * mib
        val expectedAgniPreserved = 7L * mib
        assertEquals(expectedAgniReclaimable + expectedAgniPreserved, ov.activeGridBytesUsed)
        assertEquals(expectedAgniReclaimable, ov.activeGridReclaimableBytes)
        assertEquals(expectedAgniPreserved, ov.activeGridPreservedBytes)

        val agniEntry = ov.gridEntries.first { it.gridKey == agniKey }
        assertTrue(agniEntry.isActive)
        assertEquals(expectedAgniReclaimable + expectedAgniPreserved, agniEntry.bytesUsed)
        assertEquals(expectedAgniReclaimable, agniEntry.reclaimableBytes)
        assertEquals(expectedAgniPreserved, agniEntry.preservedBytes)

        // Inactive grid (osgrid): 4 MiB webview + 2 MiB lookbook reclaimable; 8 MiB chat logs preserved.
        val osgridEntry = ov.gridEntries.first { it.gridKey == osgridKey }
        assertEquals(14L * mib, osgridEntry.bytesUsed)
        assertEquals(6L * mib, osgridEntry.reclaimableBytes)
        assertEquals(8L * mib, osgridEntry.preservedBytes)

        // Chat-log-only inactive grid (kitely): 0 B reclaimable; 9 MiB preserved.
        val kitelyEntry = ov.gridEntries.first { it.gridKey == kitelyKey }
        assertEquals(9L * mib, kitelyEntry.bytesUsed)
        assertEquals(0L, kitelyEntry.reclaimableBytes)
        assertEquals(9L * mib, kitelyEntry.preservedBytes)

        // Shared storage: webview (2 MiB) + translation (30 MiB) reclaimable; filamat (6) + bug reports (5) + legacy chat (1) + appsearch (3) = 15 MiB preserved.
        // Per-grid-only outfit_lookbook (0 B shared) is filtered out of sharedExternalContributorBytes.
        assertEquals(47L * mib, ov.sharedExternalBytesUsed)
        assertEquals(32L * mib, ov.sharedReclaimableExternalBytes)
        assertEquals(15L * mib, ov.sharedPreservedExternalBytes)
        assertEquals(6, ov.sharedExternalContributorBytes.size)
        assertFalse(AssetCacheManager.CONTRIBUTOR_OUTFIT_LOOKBOOK in ov.sharedExternalContributorBytes)
        assertEquals(ov.sharedExternalBytesUsed, ov.sharedExternalContributorBytes.values.sum())

        // All grids + clear-all reclaimable excludes all preserved per-grid and shared bytes.
        val expectedAllGridsReclaimable = expectedAgniReclaimable + 6L * mib
        val expectedAllGridsPreserved = (7L + 8L + 9L) * mib
        assertEquals(expectedAllGridsReclaimable, ov.allGridsReclaimableBytes)
        assertEquals(expectedAllGridsPreserved, ov.allGridsPreservedBytes)
        assertEquals(expectedAllGridsReclaimable + expectedAllGridsPreserved, ov.allGridsBytesUsed)
        assertEquals(ov.allGridsBytesUsed + ov.sharedExternalBytesUsed, ov.enforcedGlobalBytesUsed)
        assertEquals(manager.allGridsTotalBytesUsed(), ov.enforcedGlobalBytesUsed)
        assertEquals(expectedAllGridsReclaimable + 32L * mib, ov.clearAllReclaimableBytes)
    }

    @Test
    fun routineHighWaterAndManualMaintenanceSweepsNeverReclaimPreservedContributors() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val mib = AssetCacheManager.BYTES_PER_MIB
        val webViewBytes = AtomicLong(2L * mib)
        val mlKitBytes = AtomicLong(2L * mib)
        val externalBucketBytes = AtomicLong(2L * mib)
        val chatLogBytes = AtomicLong(40L * mib)
        val draftBytes = AtomicLong(40L * mib)
        val preservedReclaimCalls = AtomicInteger(0)
        val reclaimOrder = mutableListOf<String>()

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "routine-sweeps-preserve-user-data"),
            initialTotalLimitBytes = 20L * mib,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 0L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            externalBytesProvider = { bucket ->
                if (bucket == CacheBucket.DOWNLOADS) externalBucketBytes.get() else 0L
            },
            externalReclaimer = { bucket, bytesToFree ->
                if (bucket == CacheBucket.DOWNLOADS && externalBucketBytes.get() > 0L) {
                    reclaimOrder += "tier2b_downloads"
                    val freed = minOf(externalBucketBytes.get(), bytesToFree)
                    externalBucketBytes.addAndGet(-freed)
                    PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                } else {
                    PurgeResult()
                }
            },
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { webViewBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier2a_webview"
                        val freed = minOf(webViewBytes.get(), bytesToFree)
                        webViewBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier2a_mlkit"
                        val freed = minOf(mlKitBytes.get(), bytesToFree)
                        mlKitBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                    purgePriority = 2,
                    bytesUsedProvider = { chatLogBytes.get() },
                    reclaimer = { bytesToFree ->
                        preservedReclaimCalls.incrementAndGet()
                        val freed = minOf(chatLogBytes.get(), bytesToFree)
                        chatLogBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
                    purgePriority = 3,
                    bytesUsedProvider = { draftBytes.get() },
                    reclaimer = { bytesToFree ->
                        preservedReclaimCalls.incrementAndGet()
                        val freed = minOf(draftBytes.get(), bytesToFree)
                        draftBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )

        // Populate Tier 1 (inactive grid) and Tier 3 (active-grid managed bucket).
        val inactiveSoundsDir = File(manager.gridDirectory(osgridKey), CacheBucket.SOUNDS.dirName).apply { mkdirs() }
        val inactiveFile = File(inactiveSoundsDir, "inactive-sound.dat").apply { writeBytes(ByteArray(16_384) { 1 }) }
        manager.textures.putImmediate("active-tex", ByteArray(32_768) { 2 })

        // Preserved bytes (80 MiB) alone exceed totalLimitBytes (20 MiB); high-water sweep must drain Tiers 1-3 and stop cleanly.
        val highWaterSummary = manager.autoPurgeIfNeeded(nowMs = 1_000_000L, forceSweep = false)
        assertEquals(PurgeReason.CACHE_HIGH_WATER, highWaterSummary.reason)
        assertEquals(listOf("tier2a_webview", "tier2a_mlkit", "tier2b_downloads"), reclaimOrder)
        assertTrue("Tier 1 inactive grid file should be reclaimed", !inactiveFile.exists())
        assertEquals(0L, webViewBytes.get())
        assertEquals(0L, mlKitBytes.get())
        assertEquals(0L, externalBucketBytes.get())
        assertEquals(0L, manager.textures.bytesUsed())
        assertEquals("High-water sweep must never invoke preserved reclaimers", 0, preservedReclaimCalls.get())
        assertEquals(40L * mib, chatLogBytes.get())
        assertEquals(40L * mib, draftBytes.get())

        // Subsequent forceSweep (MANUAL_MAINTENANCE) with only preserved bytes remaining must stop cleanly without touching Tier 4.
        val manualSummary = manager.autoPurgeIfNeeded(nowMs = 2_000_000L, forceSweep = true)
        assertEquals(PurgeReason.NONE, manualSummary.reason)
        assertEquals(0, manualSummary.filesRemoved)
        assertEquals(0L, manualSummary.bytesFreed)
        assertEquals("Manual maintenance sweep must never invoke preserved reclaimers", 0, preservedReclaimCalls.get())
        assertEquals(40L * mib, chatLogBytes.get())
        assertEquals(40L * mib, draftBytes.get())

        // Re-seed active-grid texture under low-water < total <= high-water, and verify MANUAL_MAINTENANCE also skips preserved stores.
        manager.setTotalLimitBytes(100L * mib)
        manager.textures.putImmediate("active-tex-2", ByteArray(32_768) { 3 })
        val manualActiveSummary = manager.autoPurgeIfNeeded(nowMs = 3_000_000L, forceSweep = true)
        assertEquals(PurgeReason.MANUAL_MAINTENANCE, manualActiveSummary.reason)
        assertEquals(0L, manager.textures.bytesUsed())
        assertEquals("Manual maintenance sweep must never invoke preserved reclaimers", 0, preservedReclaimCalls.get())
        assertEquals(40L * mib, chatLogBytes.get())
        assertEquals(40L * mib, draftBytes.get())
    }

    @Test
    fun enforceGlobalBudgetNeverReclaimsPreservedContributors() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val mib = AssetCacheManager.BYTES_PER_MIB
        val expendableBytes = AtomicLong(4L * mib)
        val preservedBytes = AtomicLong(50L * mib)
        val preservedReclaimCalls = AtomicInteger(0)

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "enforce-budget-preserves-user-data"),
            initialTotalLimitBytes = 100L * mib,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_THUMBNAILS,
                    purgePriority = 1,
                    bytesUsedProvider = { expendableBytes.get() },
                    reclaimer = { bytesToFree ->
                        val freed = minOf(expendableBytes.get(), bytesToFree)
                        expendableBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_LINDEN_LEDGER,
                    purgePriority = 0,
                    bytesUsedProvider = { preservedBytes.get() },
                    reclaimer = { bytesToFree ->
                        preservedReclaimCalls.incrementAndGet()
                        val freed = minOf(preservedBytes.get(), bytesToFree)
                        preservedBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )
        manager.textures.putImmediate("budget-tex", ByteArray(16_384) { 7 })

        // Lower budget below preserved bytes alone and enforce global budget.
        manager.setTotalLimitBytes(10L * mib)
        manager.enforceGlobalBudget()

        assertEquals(0L, expendableBytes.get())
        assertEquals(0L, manager.textures.bytesUsed())
        assertEquals("enforceGlobalBudget must never invoke preserved reclaimers", 0, preservedReclaimCalls.get())
        assertEquals(50L * mib, preservedBytes.get())

        // Toggling a bucket disabled/enabled triggers enforceGlobalBudget() paths too; preserved stays untouched.
        manager.setBucketEnabled(CacheBucket.SOUNDS, false)
        manager.enforceGlobalBudget()
        assertEquals(0, preservedReclaimCalls.get())
        assertEquals(50L * mib, preservedBytes.get())
    }

    @Test
    fun lowDiskEmergencyExhaustsTiersOneThroughThreeBeforeReclaimingTierFourPreservedInPriorityOrder() {
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val mib = AssetCacheManager.BYTES_PER_MIB
        val webViewBytes = AtomicLong(4L * mib)
        val mlKitBytes = AtomicLong(4L * mib)
        val externalBucketBytes = AtomicLong(4L * mib)
        val filamatBytes = AtomicLong(5L * mib)
        val appSearchBytes = AtomicLong(5L * mib)
        val chatLogBytes = AtomicLong(10L * mib)
        val simulatedFreeDisk = AtomicLong(50L * mib)
        val reclaimOrder = mutableListOf<String>()

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "low-disk-four-tier-order"),
            initialTotalLimitBytes = 512L * mib,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 100L * mib,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            externalBytesProvider = { bucket ->
                if (bucket == CacheBucket.DOWNLOADS) externalBucketBytes.get() else 0L
            },
            externalReclaimer = { bucket, bytesToFree ->
                if (bucket == CacheBucket.DOWNLOADS && externalBucketBytes.get() > 0L) {
                    reclaimOrder += "tier2b_downloads"
                    val freed = minOf(externalBucketBytes.get(), bytesToFree)
                    externalBucketBytes.addAndGet(-freed)
                    simulatedFreeDisk.addAndGet(freed)
                    PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                } else {
                    PurgeResult()
                }
            },
            freeSpaceProvider = { simulatedFreeDisk.get() },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                // Deliberately register preserved contributors with lower/interleaved priorities to prove Tier 4 isolation.
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                    purgePriority = 7,
                    bytesUsedProvider = { chatLogBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier4_chat_logs"
                        val freed = minOf(chatLogBytes.get(), bytesToFree)
                        chatLogBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                    purgePriority = 2,
                    bytesUsedProvider = { filamatBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier4_filamat"
                        val freed = minOf(filamatBytes.get(), bytesToFree)
                        filamatBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_APPSEARCH_INDEX,
                    purgePriority = 5,
                    bytesUsedProvider = { appSearchBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier4_appsearch"
                        val freed = minOf(appSearchBytes.get(), bytesToFree)
                        appSearchBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 3,
                    bytesUsedProvider = { mlKitBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier2a_mlkit"
                        val freed = minOf(mlKitBytes.get(), bytesToFree)
                        mlKitBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    bytesUsedProvider = { webViewBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimOrder += "tier2a_webview"
                        val freed = minOf(webViewBytes.get(), bytesToFree)
                        webViewBytes.addAndGet(-freed)
                        simulatedFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
            ),
        )

        // Seed Tier 1 (inactive grid) and Tier 3 (active-grid managed bucket).
        val inactiveSoundsDir = File(manager.gridDirectory(osgridKey), CacheBucket.SOUNDS.dirName).apply { mkdirs() }
        val inactiveFile = File(inactiveSoundsDir, "inactive-sound.dat").apply { writeBytes(ByteArray(32_768) { 1 }) }
        manager.textures.putImmediate("active-tex", ByteArray(65_536) { 2 })

        val summary = manager.autoPurgeIfNeeded(nowMs = 4_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, summary.reason)
        assertTrue("Tier 1 inactive grid must be exhausted", !inactiveFile.exists())
        assertEquals("Tier 3 active-grid textures must be exhausted", 0L, manager.textures.bytesUsed())
        assertEquals(
            listOf(
                "tier2a_webview",
                "tier2a_mlkit",
                "tier2b_downloads",
                "tier4_filamat",
                "tier4_appsearch",
                "tier4_chat_logs",
            ),
            reclaimOrder,
        )
        assertEquals(0L, filamatBytes.get())
        assertEquals(0L, appSearchBytes.get())
        assertEquals(0L, chatLogBytes.get())

        // Verify Tier 1 and Tier 3 are already drained before Tier 4 starts.
        var activeTexturesBytesWhenTier4Started = -1L
        var inactiveExistsWhenTier4Started = true
        val tier3BeforeTier4Order = mutableListOf<String>()
        lateinit var probeManager: AssetCacheManager
        val probeInactiveDir = File(File(tempRoot, "low-disk-tier3-before-tier4"), "grids/$osgridKey/${CacheBucket.SOUNDS.dirName}")
        val probeInactiveFile = File(probeInactiveDir, "old.dat")
        probeManager = AssetCacheManager(
            initialRootDir = File(tempRoot, "low-disk-tier3-before-tier4"),
            initialTotalLimitBytes = 512L * mib,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 100L * mib,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { 50L * mib },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_NOTECARD_DRAFTS,
                    purgePriority = 0,
                    bytesUsedProvider = { 10L * mib },
                    reclaimer = {
                        inactiveExistsWhenTier4Started = probeInactiveFile.exists()
                        activeTexturesBytesWhenTier4Started = probeManager.textures.bytesUsed()
                        tier3BeforeTier4Order += "tier4_drafts"
                        PurgeResult(filesRemoved = 1, bytesFreed = 10L * mib)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )
        val _ = probeInactiveDir.mkdirs()
        probeInactiveFile.writeBytes(ByteArray(8192) { 5 })
        probeManager.textures.putImmediate("probe-tex", ByteArray(16_384) { 6 })

        val probeSummary = probeManager.autoPurgeIfNeeded(nowMs = 5_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, probeSummary.reason)
        assertEquals(listOf("tier4_drafts"), tier3BeforeTier4Order)
        assertEquals("Tier 1 must already be deleted before Tier 4 runs", false, inactiveExistsWhenTier4Started)
        assertEquals("Tier 3 active-grid bucket must already be empty before Tier 4 runs", 0L, activeTexturesBytesWhenTier4Started)

        // When Tiers 1-3 satisfy the low-disk shortfall, Tier 4 preserved contributors must NOT be invoked.
        val tier4SkippedCalls = AtomicInteger(0)
        val sufficientExpendable = AtomicLong(100L * mib)
        val sufficientFreeDisk = AtomicLong(90L * mib)
        val sufficientManager = AssetCacheManager(
            initialRootDir = File(tempRoot, "low-disk-tier4-skipped"),
            initialTotalLimitBytes = 512L * mib,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 100L * mib,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { sufficientFreeDisk.get() },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 1,
                    bytesUsedProvider = { sufficientExpendable.get() },
                    reclaimer = { bytesToFree ->
                        val freed = minOf(sufficientExpendable.get(), bytesToFree)
                        sufficientExpendable.addAndGet(-freed)
                        sufficientFreeDisk.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                    purgePriority = 0,
                    bytesUsedProvider = { 50L * mib },
                    reclaimer = {
                        tier4SkippedCalls.incrementAndGet()
                        PurgeResult(filesRemoved = 1, bytesFreed = 50L * mib)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )
        val sufficientSummary = sufficientManager.autoPurgeIfNeeded(nowMs = 6_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, sufficientSummary.reason)
        assertEquals("Tier 4 must not run when Tier 2a satisfies low-disk bytesNeeded", 0, tier4SkippedCalls.get())
    }

    @Test
    fun lowDiskPurgeStopsAfterTierThreeSatisfiesShortfallWithoutInvokingTierFour() {
        val kib = 1024L
        val mib = AssetCacheManager.BYTES_PER_MIB
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)

        // minFreeDiskBytes = 60 KiB => safetyHeadroomBytes = (60 KiB / 6) = 10 KiB.
        // With 54 KiB free disk (< 60 KiB), bytesNeeded = 60 KiB + 10 KiB - 54 KiB = 16 KiB.
        // Tier 1 and Tier 2b are empty, and Tier 2a only has 4 KiB, leaving 12 KiB for Tier 3.
        val tier2aBytes = AtomicLong(4L * kib)
        val freeDiskBytes = AtomicLong(54L * kib)
        val tier4Calls = AtomicInteger(0)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "low-disk-tier3-stops-before-tier4"),
            initialTotalLimitBytes = 512L * mib,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 60L * kib,
                autoPurgeEnabled = true,
                maxAssetAgeMs = 0L,
            ),
            freeSpaceProvider = { freeDiskBytes.get() },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 1,
                    bytesUsedProvider = { tier2aBytes.get() },
                    reclaimer = { bytesToFree ->
                        val freed = minOf(tier2aBytes.get(), bytesToFree)
                        tier2aBytes.addAndGet(-freed)
                        freeDiskBytes.addAndGet(freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_CHAT_LOGS,
                    purgePriority = 0,
                    bytesUsedProvider = { 50L * mib },
                    reclaimer = {
                        tier4Calls.incrementAndGet()
                        PurgeResult(filesRemoved = 1, bytesFreed = 50L * mib)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )

        assertTrue(
            "First active-grid texture write should succeed",
            manager.textures.putImmediate("tier3-tex-1", ByteArray(16 * 1024) { 1 }, timestampMs = 1_000L),
        )
        assertTrue(
            "Second active-grid texture write should succeed",
            manager.textures.putImmediate("tier3-tex-2", ByteArray(16 * 1024) { 2 }, timestampMs = 2_000L),
        )
        val texturesBefore = manager.textures.bytesUsed()
        assertEquals(32L * kib, texturesBefore)

        val summary = manager.autoPurgeIfNeeded(nowMs = 7_000_000L)
        assertEquals(PurgeReason.LOW_DISK_SPACE, summary.reason)
        assertEquals("Tier 2a should be exhausted before falling through to Tier 3", 0L, tier2aBytes.get())
        assertTrue(
            "Tier 3 active-grid textures should drop to cover the remaining low-disk shortfall",
            manager.textures.bytesUsed() < texturesBefore,
        )
        assertEquals(
            "Tier 4 PRESERVED_ON_MANUAL_CLEAR reclaimer must not run when Tier 3 satisfies bytesNeeded",
            0,
            tier4Calls.get(),
        )
    }

    @Test
    fun studioLocalAssetsContributorReportsBytesPreservesOnManualClearAndReclaimsUnderLowDisk() {
        val studioDir = File(tempRoot, "studio-local-assets")
        var nowMs = 1_000L
        val studioStore = StudioLocalAssetStore.forDeviceTier(
            projectDir = studioDir,
            deviceTier = DeviceTier.CONSTRAINED,
            clockMs = {
                nowMs += 100L
                nowMs
            },
        )
        val rgba = ByteArray(32 * 32 * 4) { i -> (i * 13 and 0xFF).toByte() }
        val (first, _) = studioStore.register("First", 32, 32, rgba, false)
        val (second, _) = studioStore.register("Second", 32, 32, rgba, false)

        val simulatedFreeDisk = AtomicLong(4L * AssetCacheManager.BYTES_PER_GIB)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "studio-cache-root"),
            initialTotalLimitBytes = 256L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 200L * AssetCacheManager.BYTES_PER_MIB,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { simulatedFreeDisk.get() },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES,
                    purgePriority = 15,
                    bytesUsedProvider = { studioStore.totalBytesOnDisk() },
                    reclaimer = { bytesToFree -> studioStore.reclaimBytes(bytesToFree) },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )

        val before = manager.overview()
        val expectedBytes = studioStore.totalBytesOnDisk()
        assertTrue(expectedBytes > 0L)
        assertEquals(expectedBytes, before.externalContributorBytes[AssetCacheManager.CONTRIBUTOR_STUDIO_LOCAL_TEXTURES])
        assertEquals(expectedBytes, before.sharedPreservedExternalBytes)
        assertEquals(0L, before.sharedReclaimableExternalBytes)

        // Manual cache clears must preserve studio_local_assets.
        manager.clearAll()
        assertEquals(2, studioStore.size)
        assertTrue(studioStore.pngFileFor(first.id).isFile)
        assertTrue(studioStore.pngFileFor(second.id).isFile)

        // Under low-disk pressure, autoPurgeIfNeeded invokes StudioLocalAssetStore.reclaimBytes().
        simulatedFreeDisk.set(100L * AssetCacheManager.BYTES_PER_MIB)
        val report = manager.autoPurgeIfNeeded(forceSweep = true)
        assertEquals(PurgeReason.LOW_DISK_SPACE, report.reason)
        assertTrue(report.bytesFreed > 0L)
        assertEquals(0, studioStore.size)
        assertTrue(studioStore.activeEntries.value.isEmpty())
    }

    @Test
    fun overviewRespectsExplicitSharedReclaimableBytesAcrossNullZeroPartialNegativeAndOverflowSnapshots() {
        val mib = AssetCacheManager.BYTES_PER_MIB
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)

        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "explicit-shared-reclaimable"),
            initialTotalLimitBytes = 512L * mib,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            externalStorageContributors = listOf(
                // Explicit 0L shared reclaimable (e.g. WebView shared app_webview overhead + reclaimable per-grid profiles).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES,
                    purgePriority = 0,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 4L * mib,
                            perGridBytes = mapOf(
                                agniKey to 6L * mib,
                                osgridKey to 5L * mib,
                            ),
                            sharedReclaimableBytes = 0L,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_GRID_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                // Explicit partial shared reclaimable (e.g. ML Kit: 3 packs total, 1 pack evictable).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS,
                    purgePriority = 1,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 90L * mib,
                            sharedReclaimableBytes = 30L * mib,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                // Null sharedReclaimableBytes falls back to clearLifecycle (CLEARED_ON_ALL_GRIDS_CLEAR -> full reclaimable).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_UPDATE_APKS,
                    purgePriority = 2,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 8L * mib,
                            sharedReclaimableBytes = null,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                // Null sharedReclaimableBytes falls back to clearLifecycle (PRESERVED_ON_MANUAL_CLEAR -> full preserved).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_FILAMAT_CACHE,
                    purgePriority = 3,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 12L * mib,
                            sharedReclaimableBytes = null,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                // Explicit value exceeding sharedBytes clamps to sharedBytes (0 preserved).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS,
                    purgePriority = 4,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 3L * mib,
                            sharedReclaimableBytes = 9L * mib,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
                // Explicit negative value clamps to 0L (full sharedBytes preserved).
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_UI_SOUNDS,
                    purgePriority = 5,
                    snapshotProvider = {
                        ExternalStorageSnapshot(
                            sharedBytes = 2L * mib,
                            sharedReclaimableBytes = -5L * mib,
                        )
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.CLEARED_ON_ALL_GRIDS_CLEAR,
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("test overview accounting"),
                ),
            ),
        )
        manager.textures.putImmediate("agni-tex", ByteArray(4096) { 7 })

        val ov = manager.overview()
        val expectedAllGrids = 4096L + (6L + 5L) * mib
        val expectedSharedTotal = (4L + 90L + 8L + 12L + 3L + 2L) * mib
        val expectedSharedReclaimable = (0L + 30L + 8L + 0L + 3L + 0L) * mib
        val expectedSharedPreserved = (4L + 60L + 0L + 12L + 0L + 2L) * mib

        assertEquals(expectedSharedTotal, ov.sharedExternalBytesUsed)
        assertEquals(4L * mib, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_WEBVIEW_PROFILES])
        assertEquals(90L * mib, ov.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_TRANSLATION_MODELS])
        assertEquals(expectedSharedReclaimable, ov.sharedReclaimableExternalBytes)
        assertEquals(expectedSharedPreserved, ov.sharedPreservedExternalBytes)
        assertEquals(expectedSharedTotal, ov.sharedReclaimableExternalBytes + ov.sharedPreservedExternalBytes)
        assertEquals(expectedAllGrids, ov.allGridsReclaimableBytes)
        assertEquals(expectedAllGrids + expectedSharedReclaimable, ov.clearAllReclaimableBytes)
        assertEquals(expectedAllGrids + expectedSharedTotal, ov.enforcedGlobalBytesUsed)
    }

    @Test
    fun exemptReclaimPolicyRejectsBlankReasonAndSkipsTier4WhileReclaimableRuns() {
        var blankRejected = false
        try {
            val _ = ExternalStorageReclaimPolicy.Exempt("   ")
        } catch (_: IllegalArgumentException) {
            blankRejected = true
        }
        assertTrue("Blank exemption reason must fail fast", blankRejected)

        val reclaimableCalls = AtomicInteger(0)
        val reclaimableBytes = AtomicLong(128L * 1024L)
        val manager = AssetCacheManager(
            initialRootDir = File(tempRoot, "reclaim-policy-contract"),
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 10L * AssetCacheManager.BYTES_PER_MIB,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 1L * AssetCacheManager.BYTES_PER_MIB },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
            externalStorageContributors = listOf(
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_SNAPSHOT_JOURNAL_INDEX,
                    purgePriority = 1,
                    bytesUsedProvider = { 16L * 1024L },
                    reclaimPolicy = ExternalStorageReclaimPolicy.Exempt("metadata index only"),
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
                ExternalStorageContributor(
                    id = AssetCacheManager.CONTRIBUTOR_GROUP_NOTICE_COMPOSER,
                    purgePriority = 2,
                    bytesUsedProvider = { reclaimableBytes.get() },
                    reclaimer = { bytesToFree ->
                        reclaimableCalls.incrementAndGet()
                        val freed = minOf(reclaimableBytes.get(), bytesToFree)
                        reclaimableBytes.addAndGet(-freed)
                        PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
                    },
                    clearLifecycle = ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR,
                ),
            ),
        )

        val registered = manager.registeredExternalStorageContributors()
        assertEquals(2, registered.size)
        assertTrue(registered[0].reclaimPolicy is ExternalStorageReclaimPolicy.Exempt)
        assertTrue(registered[1].reclaimPolicy is ExternalStorageReclaimPolicy.Reclaimable)

        val summary = manager.autoPurgeIfNeeded(nowMs = System.currentTimeMillis())
        assertEquals(PurgeReason.LOW_DISK_SPACE, summary.reason)
        assertEquals(1, reclaimableCalls.get())
        assertEquals(128L * 1024L, summary.bytesFreed)
        assertEquals(0L, reclaimableBytes.get())
    }
}
