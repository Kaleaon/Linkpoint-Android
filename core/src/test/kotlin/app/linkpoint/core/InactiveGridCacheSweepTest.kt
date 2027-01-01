package app.linkpoint.core

import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.AutoPurgeSummary
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskSpacePolicy
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeReason
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.cache.collectInactiveEvictionUnits
import app.linkpoint.core.login.Grid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class InactiveGridCacheSweepTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-inactive-grid-sweep-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    @Test
    fun autoPurgeRemovesStaleInactiveFilesAndAtomicAuxiliaryDirsWithoutTouchingActiveGrid() {
        val baseDir = File(tempRoot, "stale-inactive")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 20_000_000L
        val staleTime = now - 120_000L
        val olderStaleTime = now - 240_000L
        val freshTime = now - 5_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        // Active grid (Agni): fresh asset that must remain untouched.
        val activePayload = ByteArray(4096) { 0x11 }
        manager.textures.putImmediate("active-tex", activePayload, timestampMs = freshTime)

        // Inactive grid 1 (Aditi): ALL files are stale -> entire grid directory should be evicted & removed.
        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/tex_stale.dat"), 2000, staleTime)
        val aditiDl = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl_stale.dat"), 1500, staleTime)
        val aditiStage = writeFile(File(aditiDir, "sound_stage/staged_stale.ogg"), 1200, staleTime)
        val aditiStreamDir = File(aditiDir, CacheBucket.STREAMING.dirName)
        val _ = writeFile(File(aditiStreamDir, "cached_content_index.exi"), 500, olderStaleTime)
        val _ = writeFile(File(aditiStreamDir, "0/chunk.exo"), 3000, staleTime)
        val aditiHttpDir = File(aditiDir, "downloads_http")
        val _ = writeFile(File(aditiHttpDir, "journal"), 400, olderStaleTime)
        val _ = writeFile(File(aditiHttpDir, "entry.0"), 1600, staleTime)
        val aditiCoilDir = File(aditiDir, "downloads_coil")
        val _ = writeFile(File(aditiCoilDir, "journal"), 300, olderStaleTime)
        val _ = writeFile(File(aditiCoilDir, "img.0"), 1700, staleTime)

        // Inactive grid 2 (OSgrid): streaming has one stale journal + one fresh chunk (must stay intact as an atomic unit),
        // while a stale download file should be removed.
        val osgridDir = manager.gridDirectory(osgridKey)
        val osgridStaleDl = writeFile(File(osgridDir, "${CacheBucket.DOWNLOADS.dirName}/old.dat"), 1000, staleTime)
        val osgridStreamDir = File(osgridDir, CacheBucket.STREAMING.dirName)
        val osgridStreamOldJournal = writeFile(File(osgridStreamDir, "cached_content_index.exi"), 600, olderStaleTime)
        val osgridStreamFreshChunk = writeFile(File(osgridStreamDir, "chunk_fresh.exo"), 2400, freshTime)

        val expectedRemovedFiles = 1 + 1 + 1 + 2 + 2 + 2 + 1 // 10 files total
        val expectedFreedBytes = 2000L + 1500L + 1200L + 500L + 3000L + 400L + 1600L + 300L + 1700L + 1000L

        val summary = manager.autoPurgeIfNeeded(nowMs = now)
        assertEquals(PurgeReason.STALE_AGE, summary.reason)
        assertEquals(expectedRemovedFiles, summary.filesRemoved)
        assertEquals(expectedFreedBytes, summary.bytesFreed)

        // Active grid is untouched.
        assertArrayEquals(activePayload, manager.textures.get("active-tex"))

        // Aditi's stale files, atomic dirs, empty subdirs, and empty grid dir are all removed.
        assertFalse(aditiTex.exists())
        assertFalse(aditiDl.exists())
        assertFalse(aditiStage.exists())
        assertFalse(aditiStreamDir.exists())
        assertFalse(aditiHttpDir.exists())
        assertFalse(aditiCoilDir.exists())
        assertFalse("Empty inactive grid directory should be removed", aditiDir.exists())

        // OSgrid's stale download is removed, but its streaming dir stays completely intact (including older journal file).
        assertFalse(osgridStaleDl.exists())
        assertFalse(File(osgridDir, CacheBucket.DOWNLOADS.dirName).exists())
        assertTrue("Atomic streaming dir with fresh file must stay intact", osgridStreamDir.exists())
        assertTrue("Individual older file inside non-stale atomic dir must never be deleted", osgridStreamOldJournal.exists())
        assertTrue(osgridStreamFreshChunk.exists())
        assertTrue(osgridDir.exists())

        // Overview reflects updated totals and purge accounting.
        val overview = manager.overview()
        assertEquals(expectedRemovedFiles, overview.totalAutoPurgedFiles)
        assertEquals(expectedFreedBytes, overview.totalAutoPurgedBytes)
        assertEquals(4096L, overview.totalBytesUsed)
        assertEquals(4096L + 600L + 2400L, overview.allGridsBytesUsed)
        assertEquals(2, overview.cachedGridCount)
    }

    @Test
    fun autoPurgeUnderLowDiskSpaceEvictsInactiveGridsBeforeActiveBucketsInPriorityOrder() {
        val baseDir = File(tempRoot, "low-disk-inactive-first")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 5_000_000L

        // Free space = 10 KiB, minFreeDiskBytes = 24 KiB -> headroom = 4 KiB -> bytesNeeded = 18 KiB.
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 512L * 1024L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 24L * 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 10L * 1024L },
            initialGridKey = agniKey,
        )

        // Seed active grid (Agni) with low-priority downloads and high-priority glTF.
        manager.downloads.putImmediate("active-dl", ByteArray(8 * 1024) { 1 }, timestampMs = now - 50_000L)
        manager.gltfAssets.putImmediate("active-gltf", ByteArray(8 * 1024) { 2 }, timestampMs = now - 10_000L)

        // Seed inactive grid (Aditi) with 24 KiB across priorities:
        // downloads (0, 6 KiB), sound_stage (1, 6 KiB), streaming atomic dir (2, 6 KiB), textures (4, 6 KiB).
        val aditiDir = manager.gridDirectory(aditiKey)
        val inactiveDlOld = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl_old.dat"), 3 * 1024, now - 40_000L)
        val inactiveDlNew = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl_new.dat"), 3 * 1024, now - 20_000L)
        val inactiveStage = writeFile(File(aditiDir, "sound_stage/snd.ogg"), 6 * 1024, now - 30_000L)
        val inactiveStreamDir = File(aditiDir, CacheBucket.STREAMING.dirName)
        val _ = writeFile(File(inactiveStreamDir, "journal"), 2 * 1024, now - 35_000L)
        val _ = writeFile(File(inactiveStreamDir, "seg.exo"), 4 * 1024, now - 25_000L)
        val inactiveTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/tex.dat"), 6 * 1024, now - 60_000L)

        val summary = manager.autoPurgeIfNeeded(nowMs = now)
        assertEquals(PurgeReason.LOW_DISK_SPACE, summary.reason)
        assertFalse(summary.diskPressureActive)
        assertEquals(18L * 1024L, summary.bytesFreed)
        assertEquals(5, summary.filesRemoved) // 2 downloads + 1 sound_stage + 2 streaming files

        // Lower-priority inactive caches (downloads, sound_stage, streaming) were evicted first.
        assertFalse(inactiveDlOld.exists())
        assertFalse(inactiveDlNew.exists())
        assertFalse(inactiveStage.exists())
        assertFalse(inactiveStreamDir.exists())
        // Higher-priority inactive texture survived because 18 KiB deficit was already satisfied.
        assertTrue(inactiveTex.exists())

        // Active grid buckets were not touched at all!
        assertNotNull("Active downloads must survive while inactive grids satisfy deficit", manager.downloads.get("active-dl"))
        assertNotNull("Active glTF must survive", manager.gltfAssets.get("active-gltf"))
    }

    @Test
    fun autoPurgeAboveHighWaterRatioTrimsInactiveGridsBeforeActiveBuckets() {
        val baseDir = File(tempRoot, "high-water-inactive-first")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 10_000_000L

        // Total limit = 100 KB, highWater = 80 KB, lowWater = 50 KB.
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 100_000L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.80f,
                lowWaterRatio = 0.50f,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 500L * 1024L * 1024L },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Active grid uses 40 KB (well below 80 KB high-water on its own).
        manager.textures.putImmediate("active-t1", ByteArray(25_000) { 1 }, timestampMs = now - 5_000L)
        manager.gltfAssets.putImmediate("active-g1", ByteArray(15_000) { 2 }, timestampMs = now - 4_000L)

        // Inactive grid uses 50 KB -> combined allGridsTotalBytesUsed = 90 KB (> 80 KB high-water).
        val aditiDir = manager.gridDirectory(aditiKey)
        val inactiveDl = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/d1.dat"), 20_000, now - 3_000L)
        val inactiveSounds = writeFile(File(aditiDir, "${CacheBucket.SOUNDS.dirName}/s1.dat"), 20_000, now - 2_000L)
        val inactiveTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/t1.dat"), 10_000, now - 1_000L)

        assertEquals(90_000L, manager.allGridsTotalBytesUsed())

        val summary = manager.autoPurgeIfNeeded(nowMs = now)
        assertEquals(PurgeReason.CACHE_HIGH_WATER, summary.reason)
        assertEquals(2, summary.filesRemoved)
        assertEquals(40_000L, summary.bytesFreed)

        // Total usage across all grids is now at low-water (50 KB), and active grid was untouched.
        assertEquals(50_000L, manager.allGridsTotalBytesUsed())
        assertFalse(inactiveDl.exists())
        assertFalse(inactiveSounds.exists())
        assertTrue(inactiveTex.exists())
        assertNotNull(manager.textures.get("active-t1"))
        assertNotNull(manager.gltfAssets.get("active-g1"))
    }

    @Test
    fun enforceGlobalBudgetReducesAllGridsTotalBytesUsedByTrimmingInactiveGridsFirst() {
        val baseDir = File(tempRoot, "enforce-global-budget")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 15_000_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 200_000L,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Active grid: 20 KB textures + 10 KB glTF = 30 KB.
        manager.textures.putImmediate("active-tex", ByteArray(20_000) { 1 }, timestampMs = now - 1_000L)
        manager.gltfAssets.putImmediate("active-gltf", ByteArray(10_000) { 2 }, timestampMs = now - 1_000L)

        // Inactive grid 1 (Aditi): 30 KB in downloads_http atomic dir + 20 KB in textures = 50 KB.
        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiHttpDir = File(aditiDir, "downloads_http")
        val _ = writeFile(File(aditiHttpDir, "journal"), 10_000, now - 10_000L)
        val _ = writeFile(File(aditiHttpDir, "body.0"), 20_000, now - 9_000L)
        val aditiTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/tex.dat"), 20_000, now - 8_000L)

        // Inactive grid 2 (OSgrid): 40 KB in downloads_coil atomic dir.
        val osgridDir = manager.gridDirectory(osgridKey)
        val osgridCoilDir = File(osgridDir, "downloads_coil")
        val _ = writeFile(File(osgridCoilDir, "journal"), 10_000, now - 20_000L)
        val _ = writeFile(File(osgridCoilDir, "img.0"), 30_000, now - 15_000L)

        // Warm overview cache before lowering limit.
        val before = manager.overview()
        assertEquals(30_000L, before.totalBytesUsed)
        assertEquals(120_000L, before.allGridsBytesUsed)
        assertEquals(3, before.cachedGridCount)

        // User lowers total limit from 200 KB to 60 KB (active 30 KB fits within bucket shares).
        manager.setTotalLimitBytes(60_000L)
        manager.enforceGlobalBudget()

        assertTrue(
            "Expected allGridsTotalBytesUsed (${manager.allGridsTotalBytesUsed()}) <= 60_000",
            manager.allGridsTotalBytesUsed() <= 60_000L,
        )
        // Atomic download caches (priority 0) were evicted first; OSgrid was completely emptied and removed.
        assertFalse(osgridCoilDir.exists())
        assertFalse("Emptied OSgrid directory should be removed", osgridDir.exists())
        assertFalse(aditiHttpDir.exists())
        assertTrue("Aditi texture (20 KB) should survive because 30 KB active + 20 KB Aditi <= 60 KB", aditiTex.exists())
        assertNotNull("Active textures must survive", manager.textures.get("active-tex"))
        assertNotNull("Active glTF must survive", manager.gltfAssets.get("active-gltf"))

        val after = manager.overview()
        assertEquals(50_000L, after.allGridsBytesUsed)
        assertEquals(2, after.cachedGridCount)
    }

    @Test
    fun concurrentSwitchGridAndAutoPurgeProtectsNewlyActiveGridAndDoesNotBlockLockReaders() {
        val baseDir = File(tempRoot, "concurrent-switch-grid")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 30_000_000L

        // Total limit = 100 KB, highWater = 80 KB, lowWater = 50 KB.
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 100_000L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.80f,
                lowWaterRatio = 0.50f,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Seed Aditi (currently inactive) with oldest priority-0 download (fits within downloads bucket limit),
        // streaming atomic dir, and textures so it is visited first by purgeInactiveGrids.
        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiDl = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl.dat"), 2_000, now - 100_000L)
        val aditiStreamDir = File(aditiDir, CacheBucket.STREAMING.dirName)
        val aditiStreamFile = writeFile(File(aditiStreamDir, "seg.exo"), 20_000, now - 90_000L)
        val aditiTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/tex.dat"), 18_000, now - 80_000L)

        // Seed OSgrid (also inactive) with enough downloads to satisfy the high-water overflow (40 KB)
        // once Aditi becomes active and is skipped.
        val osgridDir = manager.gridDirectory(osgridKey)
        val osgridDl = writeFile(File(osgridDir, "${CacheBucket.DOWNLOADS.dirName}/os_dl.dat"), 50_000, now - 50_000L)

        val hookEntered = CountDownLatch(1)
        val hookRelease = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)
        manager.beforeInactiveGridDeleteHook = { gridKey, _ ->
            if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                hookEntered.countDown()
                val _ = hookRelease.await(5, TimeUnit.SECONDS)
            }
        }

        val purgeSummary = AtomicReference<AutoPurgeSummary?>(null)
        val purgeError = AtomicReference<Throwable?>(null)
        val purgeThread = Thread {
            try {
                purgeSummary.set(manager.autoPurgeIfNeeded(nowMs = now))
            } catch (t: Throwable) {
                purgeError.set(t)
            }
        }
        purgeThread.start()
        assertTrue("autoPurgeIfNeeded should pause in beforeInactiveGridDeleteHook", hookEntered.await(5, TimeUnit.SECONDS))

        // While autoPurgeIfNeeded is paused off-lock, lock readers must not block.
        val readStartNs = System.nanoTime()
        assertEquals(agniKey, manager.activeGridKey())
        assertEquals(100_000L, manager.totalLimitBytes())
        assertTrue(manager.isBucketEnabled(CacheBucket.TEXTURES))
        val readElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - readStartNs)
        assertTrue("Lock readers must not block during inactive-grid sweep (took ${readElapsedMs}ms)", readElapsedMs < 500L)

        // Switch active grid to Aditi while the sweep is mid-flight!
        assertTrue(manager.switchGrid(aditiKey))

        // Resume the sweep and verify the stale sweep aborted cleanly on mutationGeneration change.
        hookRelease.countDown()
        manager.beforeInactiveGridDeleteHook = null
        purgeThread.join(5_000L)
        assertNull(purgeError.get())
        assertEquals("Concurrent switchGrid must abort in-flight autoPurgeIfNeeded with 0 deletions", 0, purgeSummary.get()?.filesRemoved)

        assertTrue("Newly active grid's download file must survive concurrent sweep", aditiDl.exists())
        assertTrue("Newly active grid's streaming file must survive concurrent sweep", aditiStreamFile.exists())
        assertTrue("Newly active grid's texture file must survive concurrent sweep", aditiTex.exists())
        assertTrue(aditiDir.exists())
        assertTrue("Aborted sweep must not delete remaining inactive grid files", osgridDl.exists())

        // A subsequent sweep after the switch trims OSgrid while protecting newly active Aditi.
        val followUp = manager.autoPurgeIfNeeded(nowMs = now, forceSweep = true)
        assertTrue("Follow-up sweep should trim remaining inactive grid", followUp.filesRemoved > 0)
        assertTrue("Newly active grid's download file must survive follow-up sweep", aditiDl.exists())
        assertTrue("Newly active grid's streaming file must survive follow-up sweep", aditiStreamFile.exists())
        assertTrue("Newly active grid's texture file must survive follow-up sweep", aditiTex.exists())
        assertFalse("Remaining inactive grid (OSgrid) should be trimmed by follow-up sweep", osgridDl.exists())
    }

    @Test
    fun activeEvictionSerializesWithSwitchConfigureLocationAndClearGridWithoutBlockingLockReaders() {
        val baseDir = File(tempRoot, "active-eviction-serialization")
        val relocatedDir = File(tempRoot, "active-eviction-relocated")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 40_000_000L

        val reclaimEntered = CountDownLatch(1)
        val reclaimRelease = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 100_000L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.70f,
                lowWaterRatio = 0.50f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            externalReclaimer = { bucket, _ ->
                if (bucket == CacheBucket.DOWNLOADS && pausedOnce.compareAndSet(false, true)) {
                    reclaimEntered.countDown()
                    val _ = reclaimRelease.await(5, TimeUnit.SECONDS)
                }
                PurgeResult()
            },
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Populate active grid above high-water (70 KB) within per-bucket limits so
        // reclaimExternalBuckets and purgeOldestAcrossBuckets run.
        assertTrue(manager.downloads.putImmediate("active-dl-old", ByteArray(2_000) { 1 }, timestampMs = now - 120_000L))
        assertTrue(manager.textures.putImmediate("active-tex-1", ByteArray(20_000) { 2 }, timestampMs = now - 10_000L))
        assertTrue(manager.textures.putImmediate("active-tex-2", ByteArray(20_000) { 3 }, timestampMs = now - 5_000L))
        assertTrue(manager.meshesAssets.putImmediate("active-mesh-1", ByteArray(20_000) { 4 }, timestampMs = now - 4_000L))
        assertTrue(manager.gltfAssets.putImmediate("active-gltf-1", ByteArray(15_000) { 5 }, timestampMs = now - 3_000L))

        // Also seed an inactive grid so deleteInactiveUnit runs in the same sweep.
        val osgridDir = manager.gridDirectory(osgridKey)
        val _ = writeFile(File(osgridDir, "${CacheBucket.DOWNLOADS.dirName}/os_stale.dat"), 2_000, now - 120_000L)

        val purgeError = AtomicReference<Throwable?>(null)
        val purgeThread = Thread {
            try {
                val _ = manager.autoPurgeIfNeeded(nowMs = now, forceSweep = true)
            } catch (t: Throwable) {
                purgeError.set(t)
            }
        }
        purgeThread.start()
        assertTrue(
            "autoPurgeIfNeeded should pause inside externalReclaimer under mutationLock",
            reclaimEntered.await(5, TimeUnit.SECONDS),
        )

        // Lock readers must remain non-blocking even while purgeLock -> mutationLock are both held.
        assertEquals(agniKey, manager.activeGridKey())
        assertEquals(100_000L, manager.totalLimitBytes())
        assertTrue(manager.isBucketEnabled(CacheBucket.TEXTURES))

        // Concurrent switchGrid must wait on mutationLock until reclaimExternalBuckets releases it.
        val switchDone = CountDownLatch(1)
        val switchError = AtomicReference<Throwable?>(null)
        val switchThread = Thread {
            try {
                val _ = manager.switchGrid(aditiKey)
            } catch (t: Throwable) {
                switchError.set(t)
            } finally {
                switchDone.countDown()
            }
        }
        switchThread.start()
        assertFalse(
            "switchGrid must wait on mutationLock while autoPurgeIfNeeded holds it",
            switchDone.await(150, TimeUnit.MILLISECONDS),
        )

        reclaimRelease.countDown()
        purgeThread.join(5_000L)
        switchThread.join(5_000L)
        assertNull(purgeError.get())
        assertNull(switchError.get())
        assertEquals(aditiKey, manager.activeGridKey())

        // Stress concurrent autoPurgeIfNeeded against switchGrid, configureLocation, and clearGrid.
        val errors = AtomicReference<Throwable?>(null)
        val stressStart = CountDownLatch(1)
        val purger = Thread {
            try {
                val _ = stressStart.await(5, TimeUnit.SECONDS)
                repeat(12) { idx ->
                    val _ = manager.autoPurgeIfNeeded(nowMs = now + idx * 1_000L, forceSweep = true)
                }
            } catch (t: Throwable) {
                val _ = errors.compareAndSet(null, t)
            }
        }
        val mutator = Thread {
            try {
                val _ = stressStart.await(5, TimeUnit.SECONDS)
                val _ = manager.switchGrid(agniKey)
                manager.clearGrid(osgridKey)
                val _ = manager.configureLocation(relocatedDir, isExternal = true, clearOldLocation = true)
                val _ = manager.switchGrid(aditiKey)
                manager.clearGrid(agniKey)
            } catch (t: Throwable) {
                val _ = errors.compareAndSet(null, t)
            }
        }
        purger.start()
        mutator.start()
        stressStart.countDown()
        purger.join(10_000L)
        mutator.join(10_000L)
        assertNull("Concurrent purge and mutations must not throw or deadlock", errors.get())
        assertEquals(aditiKey, manager.activeGridKey())
        assertEquals(relocatedDir.absolutePath, manager.baseRootDirectory().absolutePath)
    }

    @Test
    fun backgroundAssetCacheEngineSerializesSweepsWithSweepMutexAndSupportsLockedMaintenance() = runBlocking {
        val baseDir = File(tempRoot, "bg-sweep-mutex")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        val mutex = Mutex()
        val scope = liveIoTestScope()
        val engine = BackgroundAssetCacheEngine(
            cacheManager = manager,
            scope = scope,
            sweepMutex = mutex,
        )
        try {
            val lockedMaintenanceRan = CompletableDeferred<Unit>()
            val externalMaintenanceDone = CompletableDeferred<Unit>()

            mutex.withLock {
                // Calling runMaintenanceNow() while sweepMutex is held must wait rather than run concurrently.
                val _ = scope.launch {
                    val _ = engine.runMaintenanceNow(forceSweep = true)
                    externalMaintenanceDone.complete(Unit)
                }
                // Calling runMaintenanceNowLocked() while already holding sweepMutex must complete without deadlocking.
                val _ = withTimeout(5_000L) {
                    engine.runMaintenanceNowLocked(forceSweep = true)
                }
                lockedMaintenanceRan.complete(Unit)
                assertFalse(
                    "runMaintenanceNow must remain suspended while sweepMutex is held",
                    externalMaintenanceDone.isCompleted,
                )
            }

            withTimeout(5_000L) {
                lockedMaintenanceRan.await()
                externalMaintenanceDone.await()
            }
        } finally {
            engine.stop()
            scope.cancel()
        }
    }

    @Test
    fun backgroundSweepAbortsBetweenPhasesAndSkipsOverviewWhenTopologyEpochAdvances() = runBlocking {
        val baseDir = File(tempRoot, "bg-epoch-abort")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = System.currentTimeMillis()
        val staleTime = now - 30L * 24L * 60L * 60L * 1000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiStaleFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/stale.dat"), 4096, staleTime)

        val epoch = java.util.concurrent.atomic.AtomicLong(1L)
        val overviewCallbacks = java.util.concurrent.atomic.AtomicInteger(0)
        val hookEntered = CountDownLatch(1)
        val hookRelease = CountDownLatch(1)
        manager.beforeCollectInactiveUnitsHook = {
            if (hookEntered.count > 0L) {
                hookEntered.countDown()
                val _ = hookRelease.await(5, TimeUnit.SECONDS)
            }
        }

        val executorDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + executorDispatcher)
        val engine = BackgroundAssetCacheEngine(
            cacheManager = manager,
            scope = scope,
            topologyEpochProvider = { epoch.get() },
            onOverviewChangedWithEpoch = { _, _ -> val _ = overviewCallbacks.incrementAndGet() },
        )
        try {
            val sweepDeferred = CompletableDeferred<app.linkpoint.core.cache.AutoPurgeSummary>()
            val _ = scope.launch {
                val summary = engine.runMaintenanceNow(forceSweep = true)
                val _ = sweepDeferred.complete(summary)
            }
            assertTrue("Sweep should pause in beforeCollectInactiveUnitsHook", hookEntered.await(5, TimeUnit.SECONDS))

            // Advance topology epoch while the sweep is mid-flight, then switch grid to Aditi.
            val _ = epoch.incrementAndGet()
            assertTrue(manager.switchGrid(aditiKey))

            hookRelease.countDown()
            val summary = withTimeout(5_000L) { sweepDeferred.await() }
            assertEquals("Aborted sweep must not delete newly active grid files", 0, summary.filesRemoved)
            assertTrue("Stale file in newly active grid must survive aborted sweep", aditiStaleFile.exists())
            assertEquals("Stale sweep must not invoke onOverviewChangedWithEpoch", 0, overviewCallbacks.get())
        } finally {
            manager.beforeCollectInactiveUnitsHook = null
            engine.stop()
            scope.cancel()
            executorDispatcher.close()
        }
    }

    @Test
    fun inactiveMapTilesPurgeAtDownloadsPriorityBeforeTexturesAndGltfAndLegacyCleanupDeletesMapTiles() {
        val baseDir = File(tempRoot, "map-tiles-inactive-priority")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 25_000_000L

        // Total limit = 100 KB, highWater = 80 KB, lowWater = 50 KB.
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 100_000L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.80f,
                lowWaterRatio = 0.50f,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Active grid uses 30 KB (well under high-water on its own).
        assertTrue(manager.textures.putImmediate("active-tex", ByteArray(20_000) { 1 }, timestampMs = now - 5_000L))
        assertTrue(manager.gltfAssets.putImmediate("active-gltf", ByteArray(10_000) { 2 }, timestampMs = now - 4_000L))

        // Inactive grid (Aditi) has newer map_tiles (priority 0) alongside older textures (4) and glTF (5).
        // Combined = 30 KB active + 60 KB inactive = 90 KB (> 80 KB high-water), overflow = 40 KB.
        val aditiDir = manager.gridDirectory(aditiKey)
        val inactiveMapTile1 = writeFile(
            File(aditiDir, "${AssetCacheManager.MAP_TILES_DIR_NAME}/tile_1.dat"),
            20_000,
            now - 1_000L,
        )
        val inactiveMapTile2 = writeFile(
            File(aditiDir, "${AssetCacheManager.MAP_TILES_DIR_NAME}/tile_2.dat"),
            20_000,
            now - 500L,
        )
        val inactiveTex = writeFile(
            File(aditiDir, "${CacheBucket.TEXTURES.dirName}/older_tex.dat"),
            10_000,
            now - 60_000L,
        )
        val inactiveGltf = writeFile(
            File(aditiDir, "${CacheBucket.GLTF_ASSETS.dirName}/older_gltf.dat"),
            10_000,
            now - 90_000L,
        )

        val summary = manager.autoPurgeIfNeeded(nowMs = now)
        assertEquals(PurgeReason.CACHE_HIGH_WATER, summary.reason)
        assertEquals(2, summary.filesRemoved)
        assertEquals(40_000L, summary.bytesFreed)

        assertFalse("Inactive map_tiles must be evicted at DOWNLOADS priority (0)", inactiveMapTile1.exists())
        assertFalse("Inactive map_tiles must be evicted at DOWNLOADS priority (0)", inactiveMapTile2.exists())
        assertTrue("Inactive TEXTURES (priority 4) must survive when map_tiles satisfy overflow", inactiveTex.exists())
        assertTrue("Inactive GLTF_ASSETS (priority 5) must survive when map_tiles satisfy overflow", inactiveGltf.exists())

        // Legacy un-namespaced <baseRoot>/map_tiles directory must be deleted by cleanupLegacyUnnamespacedCaches().
        val legacyMapTilesDir = File(baseDir, AssetCacheManager.MAP_TILES_DIR_NAME)
        val legacyTileFile = writeFile(File(legacyMapTilesDir, "legacy_tile.dat"), 4096, now - 10_000L)
        assertTrue(legacyTileFile.exists())
        manager.cleanupLegacyUnnamespacedCaches()
        assertFalse("cleanupLegacyUnnamespacedCaches() must remove <baseRoot>/map_tiles", legacyMapTilesDir.exists())
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun mapTilesColdRestartIndexingGridSwitchStaleAgePurgeAndBackgroundHooks() = runTest {
        val baseDir = File(tempRoot, "map-tiles-lifecycle")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 50_000_000L
        val staleTime = now - 120_000L
        val freshTime = now - 5_000L

        // Seed pre-existing map tiles in both Agni and Aditi from a prior session.
        val firstSession = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialGridKey = agniKey,
        )
        val agniTile1 = ByteArray(4096) { 0x1A }
        val agniTile2 = ByteArray(4096) { 0x2B }
        assertTrue(firstSession.mapTiles.putImmediate("map_tile:agni-1", agniTile1, timestampMs = staleTime))
        assertTrue(firstSession.mapTiles.putImmediate("map_tile:agni-2", agniTile2, timestampMs = freshTime))
        assertTrue(firstSession.switchGrid(aditiKey))
        val aditiTile = ByteArray(6144) { 0x3C }
        assertTrue(firstSession.mapTiles.putImmediate("map_tile:aditi-1", aditiTile, timestampMs = freshTime))

        // Cold restart on Agni with eagerScan = false (non-blocking startup).
        // Keep maxAssetAgeMs = 0 during initial startup sweep so we can assert pre-purge indexed counts
        // and then trigger a deterministic stale-age sweep at `now`.
        val reopened = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
            eagerScan = false,
        )
        assertFalse("Cold restart must not synchronously index mapTiles", reopened.mapTiles.isIndexed())
        assertEquals(0L, reopened.mapTiles.bytesUsed())

        val sweepObserved = CompletableDeferred<Unit>()
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val engine = BackgroundAssetCacheEngine(
            cacheManager = reopened,
            scope = backgroundScope,
            ioDispatcher = testDispatcher,
            writePurgeThresholdBytes = 2048L,
            onOverviewChanged = {
                if (reopened.mapTiles.isIndexed()) {
                    val _ = sweepObserved.complete(Unit)
                }
            },
        )
        try {
            engine.start()
            withTimeout(5_000L) {
                engine.awaitIndexed()
            }

            // Ensure BackgroundAssetCacheEngine indexed pre-existing Agni map_tiles.
            assertTrue("ensureIndexed() must index mapTiles", reopened.mapTiles.isIndexed())
            assertEquals(8192L, reopened.mapTiles.bytesUsed())
            val downloadsStats = reopened.overview().buckets.first { it.bucket == CacheBucket.DOWNLOADS }
            assertEquals(8192L, downloadsStats.bytesUsed)
            assertEquals(2, downloadsStats.entryCount)
            val initialDownloadsStats = reopened.initialOverview().buckets.first { it.bucket == CacheBucket.DOWNLOADS }
            assertEquals(8192L, initialDownloadsStats.bytesUsed)

            // Active stale-age sweep purges expired map_tiles entries while keeping fresh ones.
            reopened.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = 1024L,
                    maxAssetAgeMs = 60_000L,
                    autoPurgeEnabled = true,
                ),
            )
            val staleSummary = reopened.autoPurgeIfNeeded(nowMs = now)
            assertEquals(PurgeReason.STALE_AGE, staleSummary.reason)
            assertEquals(1, staleSummary.filesRemoved)
            assertEquals(4096L, staleSummary.bytesFreed)
            assertNull("Expired map tile should be purged", reopened.mapTiles.get("map_tile:agni-1"))
            assertArrayEquals("Fresh map tile should remain", agniTile2, reopened.mapTiles.get("map_tile:agni-2"))

            // Disable stale-age cutoff before triggering wall-clock background sweeps on synthetic timestamps.
            reopened.setDiskSpacePolicy(
                DiskSpacePolicy(
                    minFreeDiskBytes = 1024L,
                    maxAssetAgeMs = 0L,
                    autoPurgeEnabled = true,
                ),
            )

            // BackgroundAssetCacheEngine write-behind hooks work for mapTiles without colliding with downloads.
            val sharedKey = "shared-key"
            val downloadsPayload = ByteArray(1024) { 0x44 }
            val mapTilePayload = ByteArray(3072) { 0x55 }
            reopened.downloads.put(sharedKey, downloadsPayload)
            reopened.mapTiles.put(sharedKey, mapTilePayload)
            assertArrayEquals(downloadsPayload, reopened.downloads.get(sharedKey))
            assertArrayEquals(mapTilePayload, reopened.mapTiles.get(sharedKey))
            withTimeout(5_000L) {
                engine.flushPendingWrites()
                sweepObserved.await()
            }
            assertEquals(1024L + 4096L + 3072L, reopened.overview().buckets.first { it.bucket == CacheBucket.DOWNLOADS }.bytesUsed)

            // Active-grid evictOldest() trims pre-existing indexed map tiles.
            val evicted = reopened.mapTiles.evictOldest(4096L)
            assertEquals(1, evicted.filesRemoved)
            assertEquals(4096L, evicted.bytesFreed)

            // Switching grids re-indexes pre-existing Aditi map_tiles and reports them in CacheOverview.
            assertTrue(reopened.switchGrid(aditiKey))
            assertTrue(reopened.mapTiles.isIndexed())
            assertEquals(6144L, reopened.mapTiles.bytesUsed())
            assertEquals(6144L, reopened.overview().buckets.first { it.bucket == CacheBucket.DOWNLOADS }.bytesUsed)
            assertArrayEquals(aditiTile, reopened.mapTiles.get("map_tile:aditi-1"))
        } finally {
            engine.stop()
        }
    }

    @Test
    fun autoPurgeStep1InvokesExternalAgePurgerInPriorityOrderAndSetsStaleAgeReason() {
        val baseDir = File(tempRoot, "external-age-purge-order")
        val now = 20_000_000L
        val maxAge = 60_000L
        val expectedCutoff = now - maxAge
        val recordedCalls = ArrayList<Pair<CacheBucket, Long>>()

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = maxAge,
                autoPurgeEnabled = true,
            ),
            externalAgePurger = { bucket, cutoff ->
                recordedCalls += bucket to cutoff
                when (bucket) {
                    CacheBucket.STREAMING -> PurgeResult(filesRemoved = 2, bytesFreed = 4096L)
                    CacheBucket.DOWNLOADS -> error("Simulated external age-purge failure")
                    CacheBucket.SOUNDS -> PurgeResult(filesRemoved = 1, bytesFreed = 1024L)
                    else -> PurgeResult()
                }
            },
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
        )

        // Fresh managed asset must remain untouched while only external buckets reclaim stale entries.
        val freshPayload = ByteArray(2048) { 0x42 }
        assertTrue(manager.textures.putImmediate("fresh-tex", freshPayload, timestampMs = now - 5_000L))

        val summary = manager.autoPurgeIfNeeded(nowMs = now)
        assertEquals(PurgeReason.STALE_AGE, summary.reason)
        assertEquals(3, summary.filesRemoved)
        assertEquals(5120L, summary.bytesFreed)
        assertEquals(
            CacheBucket.entries.sortedBy { it.purgePriority },
            recordedCalls.map { it.first },
        )
        assertTrue(
            "Every externalAgePurger call must receive nowMs - maxAssetAgeMs",
            recordedCalls.all { it.second == expectedCutoff },
        )
        assertArrayEquals(freshPayload, manager.textures.get("fresh-tex"))
    }

    @Test
    fun autoPurgeStep1ExternalAgePurgerHonorsShouldAbort() {
        val baseDir = File(tempRoot, "external-age-purge-abort")
        val now = 20_000_000L
        val maxAge = 60_000L
        val abortFlag = AtomicBoolean(false)
        val recordedBuckets = ArrayList<CacheBucket>()

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = maxAge,
                autoPurgeEnabled = true,
            ),
            externalAgePurger = { bucket, _ ->
                recordedBuckets += bucket
                abortFlag.set(true)
                PurgeResult(filesRemoved = 1, bytesFreed = 512L)
            },
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = GridCacheKey.fromGrid(Grid.AGNI),
        )

        val summary = manager.autoPurgeIfNeeded(
            nowMs = now,
            shouldAbort = { abortFlag.get() },
        )
        assertEquals(
            "Only the first priority bucket should run before shouldAbort stops remaining buckets",
            listOf(CacheBucket.entries.minBy { it.purgePriority }),
            recordedBuckets,
        )
        assertEquals(PurgeReason.STALE_AGE, summary.reason)
        assertEquals(1, summary.filesRemoved)
        assertEquals(512L, summary.bytesFreed)
    }

    @Test
    fun switchGridAndClearBucketCompleteImmediatelyWhileInactiveDirectoryScanIsInProgress() {
        val baseDir = File(tempRoot, "mid-walk-switch-grid")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 60_000_000L

        // Total limit = 100 KB, highWater = 80 KB, lowWater = 50 KB.
        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 100_000L,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.80f,
                lowWaterRatio = 0.50f,
                maxAssetAgeMs = 0L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        // Seed inactive Aditi with managed bucket files and an atomic auxiliary directory.
        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiTex = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/tex_stale.dat"), 18_000, now - 80_000L)
        val aditiDl = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl_stale.dat"), 2_000, now - 100_000L)
        val aditiHttpDir = File(aditiDir, "downloads_http")
        val aditiHttpJournal = writeFile(File(aditiHttpDir, "journal"), 20_000, now - 90_000L)

        // Seed inactive OSgrid with enough downloads to satisfy the high-water overflow (40 KB)
        // once Aditi becomes active mid-walk.
        val osgridDir = manager.gridDirectory(osgridKey)
        val osgridDl = writeFile(File(osgridDir, "${CacheBucket.DOWNLOADS.dirName}/os_dl.dat"), 50_000, now - 50_000L)

        val walkEntered = CountDownLatch(1)
        val walkRelease = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)
        manager.onCollectInactiveFileHook = { gridKey, _ ->
            if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                walkEntered.countDown()
                val _ = walkRelease.await(5, TimeUnit.SECONDS)
            }
        }

        val purgeSummary = AtomicReference<AutoPurgeSummary?>(null)
        val purgeError = AtomicReference<Throwable?>(null)
        val purgeFinished = AtomicBoolean(false)
        val purgeThread = Thread {
            try {
                purgeSummary.set(manager.autoPurgeIfNeeded(nowMs = now))
            } catch (t: Throwable) {
                purgeError.set(t)
            } finally {
                purgeFinished.set(true)
            }
        }
        purgeThread.start()
        assertTrue(
            "autoPurgeIfNeeded should pause mid-walk inside onCollectInactiveFileHook",
            walkEntered.await(5, TimeUnit.SECONDS),
        )

        try {
            // While the inactive directory walk is paused mid-flight, switchGrid and clearBucket
            // must acquire mutationLock and complete BEFORE the scan finishes.
            assertTrue("switchGrid must succeed while inactive scan is mid-walk", manager.switchGrid(aditiKey))
            assertFalse("Inactive scan must still be paused when switchGrid completes", purgeFinished.get())
            assertEquals(aditiKey, manager.activeGridKey())

            manager.clearBucket(CacheBucket.SOUNDS)
            assertFalse("Inactive scan must still be paused when clearBucket completes", purgeFinished.get())
        } finally {
            walkRelease.countDown()
            manager.onCollectInactiveFileHook = null
        }

        purgeThread.join(5_000L)
        assertNull("Purge thread must not throw", purgeError.get())
        assertEquals("Stale sweep must abort on mutationGeneration increment with 0 deletions", 0, purgeSummary.get()?.filesRemoved)

        // Newly active grid (Aditi) and remaining inactive grid (OSgrid) both survive the aborted sweep.
        assertTrue("Newly active grid texture must survive mid-walk switchGrid", aditiTex.exists())
        assertTrue("Newly active grid download must survive mid-walk switchGrid", aditiDl.exists())
        assertTrue("Newly active grid atomic HTTP dir must survive mid-walk switchGrid", aditiHttpJournal.exists())
        assertTrue("Aborted sweep must not delete remaining inactive grid files", osgridDl.exists())

        // A subsequent sweep after the switch completes trims OSgrid while protecting newly active Aditi.
        val followUp = manager.autoPurgeIfNeeded(nowMs = now, forceSweep = true)
        assertTrue("Follow-up sweep should trim remaining inactive grid", followUp.filesRemoved > 0)
        assertTrue("Newly active grid texture must survive follow-up sweep", aditiTex.exists())
        assertTrue("Newly active grid download must survive follow-up sweep", aditiDl.exists())
        assertTrue("Newly active grid atomic HTTP dir must survive follow-up sweep", aditiHttpJournal.exists())
        assertFalse("Remaining inactive grid (OSgrid) download should be trimmed by follow-up sweep", osgridDl.exists())
    }

    @Test
    fun enforceGlobalBudgetAndDirectReclaimBytesAbortStaleScansOnConcurrentMutations() {
        val baseDir = File(tempRoot, "mutation-gen-abort")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 70_000_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 200_000L,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )
        manager.setBucketEnabled(CacheBucket.STREAMING, false)

        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/dl.dat"), 40_000, now - 10_000L)

        // 1. Direct reclaimBytes aborts stale scan when switchGrid runs (even to a third grid).
        run {
            val walkEntered = CountDownLatch(1)
            val walkRelease = CountDownLatch(1)
            val pausedOnce = AtomicBoolean(false)
            manager.onCollectInactiveFileHook = { gridKey, _ ->
                if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                    walkEntered.countDown()
                    val _ = walkRelease.await(5, TimeUnit.SECONDS)
                }
            }
            val resultRef = AtomicReference<PurgeResult?>(null)
            val errorRef = AtomicReference<Throwable?>(null)
            val reclaimThread = Thread {
                try {
                    resultRef.set(manager.reclaimBytes(bytesToFree = 20_000L))
                } catch (t: Throwable) {
                    errorRef.set(t)
                }
            }
            reclaimThread.start()
            assertTrue("reclaimBytes should pause mid-walk", walkEntered.await(5, TimeUnit.SECONDS))
            try {
                assertTrue(manager.switchGrid(osgridKey))
            } finally {
                walkRelease.countDown()
                manager.onCollectInactiveFileHook = null
            }
            reclaimThread.join(5_000L)
            assertNull(errorRef.get())
            assertEquals("Stale reclaimBytes must abort with 0 files removed after switchGrid", 0, resultRef.get()?.filesRemoved)
            assertTrue("Inactive grid file must survive aborted reclaimBytes", aditiFile.exists())
        }

        // 2. enforceGlobalBudget aborts stale scan when clearBucket runs concurrently.
        run {
            manager.setTotalLimitBytes(10_000L)
            val walkEntered = CountDownLatch(1)
            val walkRelease = CountDownLatch(1)
            val pausedOnce = AtomicBoolean(false)
            manager.onCollectInactiveFileHook = { gridKey, _ ->
                if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                    walkEntered.countDown()
                    val _ = walkRelease.await(5, TimeUnit.SECONDS)
                }
            }
            val errorRef = AtomicReference<Throwable?>(null)
            val enforceThread = Thread {
                try {
                    manager.enforceGlobalBudget()
                } catch (t: Throwable) {
                    errorRef.set(t)
                }
            }
            enforceThread.start()
            assertTrue("enforceGlobalBudget should pause mid-walk", walkEntered.await(5, TimeUnit.SECONDS))
            try {
                manager.clearBucket(CacheBucket.SOUNDS)
            } finally {
                walkRelease.countDown()
                manager.onCollectInactiveFileHook = null
            }
            enforceThread.join(5_000L)
            assertNull(errorRef.get())
            assertTrue("Inactive grid file must survive aborted enforceGlobalBudget", aditiFile.exists())
        }
    }

    @Test
    fun unlockedInactiveWalkAndEmptyDirCleanupHandleConcurrentFileDisappearanceGracefully() {
        val baseDir = File(tempRoot, "concurrent-vanish")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 80_000_000L
        val staleTime = now - 120_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val vanishingFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/vanish.dat"), 2048, staleTime)
        val survivingStale = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/stale.dat"), 4096, staleTime)

        manager.onCollectInactiveFileHook = { _, file ->
            if (file.absolutePath == vanishingFile.absolutePath) {
                val _ = file.delete()
            }
        }
        try {
            val summary = manager.autoPurgeIfNeeded(nowMs = now)
            assertEquals(PurgeReason.STALE_AGE, summary.reason)
            assertFalse(vanishingFile.exists())
            assertFalse(survivingStale.exists())
            assertFalse("Empty inactive grid dir should be cleaned up", aditiDir.exists())
        } finally {
            manager.onCollectInactiveFileHook = null
        }
    }

    @Test
    fun directAutoPurgeAbortsOnConcurrentSwitchGridClearBucketAndConfigureLocation() {
        val baseDir = File(tempRoot, "auto-purge-gen-abort")
        val relocatedDir = File(tempRoot, "auto-purge-gen-abort-relocated")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 90_000_000L
        val staleTime = now - 120_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/stale.dat"), 4096, staleTime)

        fun runPausedAutoPurgeWithMutation(mutationName: String, mutate: () -> Unit) {
            val walkEntered = CountDownLatch(1)
            val walkRelease = CountDownLatch(1)
            val pausedOnce = AtomicBoolean(false)
            manager.onCollectInactiveFileHook = { gridKey, _ ->
                if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                    walkEntered.countDown()
                    val _ = walkRelease.await(5, TimeUnit.SECONDS)
                }
            }
            val summaryRef = AtomicReference<AutoPurgeSummary?>(null)
            val errorRef = AtomicReference<Throwable?>(null)
            val purgeThread = Thread {
                try {
                    summaryRef.set(manager.autoPurgeIfNeeded(nowMs = now))
                } catch (t: Throwable) {
                    errorRef.set(t)
                }
            }
            purgeThread.start()
            assertTrue("autoPurgeIfNeeded should pause mid-walk before $mutationName", walkEntered.await(5, TimeUnit.SECONDS))
            try {
                mutate()
            } finally {
                walkRelease.countDown()
                manager.onCollectInactiveFileHook = null
            }
            purgeThread.join(5_000L)
            assertNull("$mutationName purge thread must not throw", errorRef.get())
            assertEquals(
                "Direct autoPurgeIfNeeded must abort with 0 files removed after $mutationName",
                0,
                summaryRef.get()?.filesRemoved,
            )
            assertTrue("Inactive grid file must survive aborted autoPurgeIfNeeded ($mutationName)", aditiFile.exists())
        }

        runPausedAutoPurgeWithMutation("switchGrid") {
            assertTrue(manager.switchGrid(osgridKey))
        }
        runPausedAutoPurgeWithMutation("clearBucket") {
            manager.clearBucket(CacheBucket.SOUNDS)
        }
        runPausedAutoPurgeWithMutation("configureLocation") {
            val result = manager.configureLocation(
                newRootDir = relocatedDir,
                isExternal = true,
                clearOldLocation = false,
            )
            assertTrue(result.changed)
        }
    }

    @Test
    fun staleAgeSweepReChecksTimestampsUnderMutationLockAndProtectsAbaReactivatedFiles() {
        val baseDir = File(tempRoot, "timestamp-recheck-and-aba")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 100_000_000L
        val staleTime = now - 120_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1024L,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val refreshedFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/refreshed.dat"), 2048, staleTime)
        val stillStaleFile = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/still_stale.dat"), 2048, staleTime)
        val atomicHttpDir = File(aditiDir, "downloads_http")
        val atomicJournal = writeFile(File(atomicHttpDir, "journal"), 4096, staleTime)

        // 1. Direct timestamp refresh before deleteInactiveUnit acquires mutationLock (no mutationGeneration change).
        manager.beforeInactiveGridDeleteHook = { _, target ->
            when (target.absolutePath) {
                refreshedFile.absolutePath -> assertTrue(refreshedFile.setLastModified(now))
                atomicHttpDir.absolutePath -> assertTrue(atomicJournal.setLastModified(now))
            }
        }
        try {
            val summary = manager.autoPurgeIfNeeded(nowMs = now)
            assertEquals("Only the genuinely stale file should be removed", 1, summary.filesRemoved)
            assertTrue("Refreshed regular file must survive timestamp re-check", refreshedFile.exists())
            assertTrue("Refreshed atomic directory must survive timestamp re-check", atomicJournal.exists())
            assertFalse("Unrefreshed stale file should still be removed", stillStaleFile.exists())
        } finally {
            manager.beforeInactiveGridDeleteHook = null
        }

        // 2. ABA grid reactivation (inactive -> active -> inactive) mid-sweep refreshes a file and aborts the sweep.
        val abaFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/aba.dat"), 2048, staleTime)
        val hookEntered = CountDownLatch(1)
        val hookRelease = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)
        manager.beforeInactiveGridDeleteHook = { _, target ->
            if (target.absolutePath == abaFile.absolutePath && pausedOnce.compareAndSet(false, true)) {
                hookEntered.countDown()
                val _ = hookRelease.await(5, TimeUnit.SECONDS)
            }
        }
        val summaryRef = AtomicReference<AutoPurgeSummary?>(null)
        val errorRef = AtomicReference<Throwable?>(null)
        val purgeThread = Thread {
            try {
                summaryRef.set(manager.autoPurgeIfNeeded(nowMs = now))
            } catch (t: Throwable) {
                errorRef.set(t)
            }
        }
        purgeThread.start()
        assertTrue("autoPurgeIfNeeded should pause before deleting abaFile", hookEntered.await(5, TimeUnit.SECONDS))
        try {
            assertTrue(manager.switchGrid(aditiKey))
            assertTrue(abaFile.setLastModified(now))
            assertTrue(manager.switchGrid(agniKey))
        } finally {
            hookRelease.countDown()
            manager.beforeInactiveGridDeleteHook = null
        }
        purgeThread.join(5_000L)
        assertNull(errorRef.get())
        assertEquals("ABA reactivation must prevent stale deletion", 0, summaryRef.get()?.filesRemoved)
        assertTrue("ABA refreshed file must survive", abaFile.exists())
    }

    @Test
    fun collectInactiveEvictionUnitsDiscardsPartialStagedUnitsWhenGridActivatesMidScan() {
        val baseDir = File(tempRoot, "partial-unit-discard")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val osgridKey = GridCacheKey.fromGrid(Grid.OSGRID)
        val now = 110_000_000L

        val manager = AssetCacheManager(
            initialRootDir = baseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            freeSpaceProvider = { 4L * AssetCacheManager.BYTES_PER_GIB },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val _ = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/a.dat"), 1024, now - 50_000L)
        val _ = writeFile(File(aditiDir, "${CacheBucket.TEXTURES.dirName}/b.dat"), 1024, now - 40_000L)
        val _ = writeFile(File(aditiDir, "downloads_http/journal"), 1024, now - 30_000L)

        val osgridDir = manager.gridDirectory(osgridKey)
        val _ = writeFile(File(osgridDir, "${CacheBucket.DOWNLOADS.dirName}/os.dat"), 2048, now - 20_000L)

        var aditiFilesVisited = 0
        manager.onCollectInactiveFileHook = { gridKey, _ ->
            if (gridKey == aditiKey) {
                aditiFilesVisited++
                if (aditiFilesVisited == 2) {
                    assertTrue(manager.switchGrid(aditiKey))
                }
            }
        }
        try {
            val gridsRoot = File(baseDir, AssetCacheManager.GRIDS_DIR_NAME)
            val units = manager.collectInactiveEvictionUnits(
                gridsRoot = gridsRoot,
                currentActiveKey = agniKey,
            )
            assertTrue("Hook should have visited at least 2 files in Aditi before activation", aditiFilesVisited >= 2)
            assertTrue(
                "All partially staged units for newly activated Aditi must be discarded",
                units.none { it.gridKey == aditiKey },
            )
            assertTrue(
                "Still-inactive OSgrid units should remain collected",
                units.any { it.gridKey == osgridKey },
            )
        } finally {
            manager.onCollectInactiveFileHook = null
        }
    }

    @Test
    fun configureLocationToLowSpaceVolumeMidSweepReflectsNewVolumeDiskPressure() {
        val spaciousBaseDir = File(tempRoot, "spacious-volume")
        val crampedBaseDir = File(tempRoot, "cramped-volume")
        val agniKey = GridCacheKey.fromGrid(Grid.AGNI)
        val aditiKey = GridCacheKey.fromGrid(Grid.ADITI)
        val now = 120_000_000L
        val staleTime = now - 120_000L

        val manager = AssetCacheManager(
            initialRootDir = spaciousBaseDir,
            initialTotalLimitBytes = 64L * AssetCacheManager.BYTES_PER_MIB,
            initialPolicy = DiskSpacePolicy(
                minFreeDiskBytes = 1L * AssetCacheManager.BYTES_PER_MIB,
                highWaterRatio = 0.90f,
                lowWaterRatio = 0.75f,
                maxAssetAgeMs = 60_000L,
                autoPurgeEnabled = true,
            ),
            freeSpaceProvider = { dir ->
                if (dir.absolutePath.startsWith(crampedBaseDir.absolutePath)) {
                    50_000L
                } else {
                    4L * AssetCacheManager.BYTES_PER_GIB
                }
            },
            initialGridKey = agniKey,
        )

        val aditiDir = manager.gridDirectory(aditiKey)
        val aditiFile = writeFile(File(aditiDir, "${CacheBucket.DOWNLOADS.dirName}/stale.dat"), 4096, staleTime)

        val walkEntered = CountDownLatch(1)
        val walkRelease = CountDownLatch(1)
        val pausedOnce = AtomicBoolean(false)
        manager.onCollectInactiveFileHook = { gridKey, _ ->
            if (gridKey == aditiKey && pausedOnce.compareAndSet(false, true)) {
                walkEntered.countDown()
                val _ = walkRelease.await(5, TimeUnit.SECONDS)
            }
        }

        val summaryRef = AtomicReference<AutoPurgeSummary?>(null)
        val errorRef = AtomicReference<Throwable?>(null)
        val purgeThread = Thread {
            try {
                summaryRef.set(manager.autoPurgeIfNeeded(nowMs = now))
            } catch (t: Throwable) {
                errorRef.set(t)
            }
        }
        purgeThread.start()
        assertTrue("autoPurgeIfNeeded should pause mid-walk", walkEntered.await(5, TimeUnit.SECONDS))
        try {
            val relocated = manager.configureLocation(
                newRootDir = crampedBaseDir,
                isExternal = true,
                clearOldLocation = false,
            )
            assertTrue("configureLocation should relocate rootDir", relocated.changed)
        } finally {
            walkRelease.countDown()
            manager.onCollectInactiveFileHook = null
        }

        purgeThread.join(5_000L)
        assertNull(errorRef.get())
        val summary = summaryRef.get()
        assertNotNull(summary)
        assertEquals("Relocation mid-sweep must abort with 0 deletions", 0, summary!!.filesRemoved)
        assertTrue(
            "Returned diskPressureActive must reflect the relocated low-space volume",
            summary.diskPressureActive,
        )
        assertTrue(
            "Stored diskPressureState must reflect the relocated low-space volume",
            manager.isDiskPressureActive(),
        )
        assertTrue("Old volume file must survive aborted sweep", aditiFile.exists())
    }

    private fun writeFile(file: File, sizeBytes: Int, lastModifiedMs: Long): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(sizeBytes) { 0x33 })
        assertTrue("Failed to set lastModified on ${file.path}", file.setLastModified(lastModifiedMs))
        return file
    }
}
