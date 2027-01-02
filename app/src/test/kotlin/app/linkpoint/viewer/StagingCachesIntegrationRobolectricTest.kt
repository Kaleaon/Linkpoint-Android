package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.ui.OfflineColladaExportHelper
import app.linkpoint.viewer.ui.SoundStudioChunkStager
import app.linkpoint.viewer.ui.prepareSharedChatExportDir
import app.linkpoint.viewer.update.ReleaseAsset
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateUiState
import app.linkpoint.viewer.world.ViewportVideoRecorder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class StagingCachesIntegrationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    private fun awaitClearAllCacheOperationBlocking() {
        // Clear-all launches a guarded IO job independently of pending grid switches.
        // A grid mutex acquisition alone can beat that job to the lock.
        val completed = runBlocking {
            withTimeout(10_000L) {
                host.cacheOperationState.first { it !is CacheOperationState.Running }
            }
        }
        assertTrue("Clear-all cache operation did not succeed: $completed", completed is CacheOperationState.Succeeded)
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        cleanupStagingDirs()
    }

    @After
    fun tearDown() {
        host.updates.setStateForTest(UpdateUiState.Idle)
        host.pendingInboundUpload.value = null
        host.activeBulkUploadSpoolDirPath = null
        host.activeColladaStagedExportPath = null
        cleanupStagingDirs()
    }

    private fun cleanupStagingDirs() {
        val _ = File(app.cacheDir, "updates").deleteRecursively()
        val _ = File(app.cacheDir, "shared").deleteRecursively()
        val _ = File(app.cacheDir, "ui_sounds").deleteRecursively()
        val _ = File(app.cacheDir, "inbound_shares").deleteRecursively()
        val _ = File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME).deleteRecursively()
        val _ = File(app.cacheDir, BulkUploadSpooler.LEGACY_SOUND_STUDIO_CHUNKS_DIR_NAME).deleteRecursively()
        val _ = OfflineColladaExportHelper.cleanupStaleFiles(app.cacheDir)
        val _ = OfflineColladaExportHelper.stageDir(app.cacheDir).deleteRecursively()
        val _ = ViewportVideoRecorder.cleanupOrphanClips(app.cacheDir)
    }

    @Test
    fun `reclaimSharedExports deletes expired files first and preserves recent exports within grace window`() {
        val tempDir = Files.createTempDirectory("shared-exports-reclaim").toFile()
        try {
            val nowMs = 1_000_000_000L
            val expired = File(tempDir, "expired.txt").apply {
                writeBytes(ByteArray(2048) { 1 })
                val _ = setLastModified(nowMs - AutoBugReporter.SHARED_EXPORT_TTL_MS - 60_000L)
            }
            val olderNonExpired = File(tempDir, "older.txt").apply {
                writeBytes(ByteArray(4096) { 2 })
                val _ = setLastModified(nowMs - AutoBugReporter.SHARED_EXPORT_ACTIVE_GRACE_MS - 60_000L)
            }
            val activeShare = File(tempDir, "active.txt").apply {
                writeBytes(ByteArray(8192) { 3 })
                val _ = setLastModified(nowMs - 30_000L)
            }

            assertEquals(2048L + 4096L + 8192L, AutoBugReporter.sharedExportsBytesUsed(tempDir))

            // Automatic eviction deletes expired first, then older non-expired, preserving activeShare.
            val autoPurge = AutoBugReporter.reclaimSharedExports(
                sharedDir = tempDir,
                bytesToFree = 20_000L,
                nowMs = nowMs,
                bypassGraceWindow = false,
            )
            assertEquals(2, autoPurge.filesRemoved)
            assertEquals(2048L + 4096L, autoPurge.bytesFreed)
            assertFalse("Expired export must be deleted", expired.exists())
            assertFalse("Non-expired export outside grace window must be deleted", olderNonExpired.exists())
            assertTrue("Active export within grace window must be preserved on auto eviction", activeShare.isFile)

            // Manual clear bypasses grace window and removes remaining active export.
            val manualPurge = AutoBugReporter.reclaimSharedExports(
                sharedDir = tempDir,
                bytesToFree = Long.MAX_VALUE,
                nowMs = nowMs,
                bypassGraceWindow = true,
            )
            assertEquals(1, manualPurge.filesRemoved)
            assertEquals(8192L, manualPurge.bytesFreed)
            assertFalse("Manual clear must remove active export", activeShare.exists())
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun `prepareSharedChatExportDir sweeps expired shared exports before writing`() {
        val tempCacheDir = Files.createTempDirectory("chat-export-sweep").toFile()
        try {
            val nowMs = 2_000_000_000L
            val sharedDir = File(tempCacheDir, "shared").apply { val _ = mkdirs() }
            val expired = File(sharedDir, "linkpoint_chat_old.txt").apply {
                writeText("old export")
                val _ = setLastModified(nowMs - AutoBugReporter.SHARED_EXPORT_TTL_MS - 1_000L)
            }
            val fresh = File(sharedDir, "linkpoint_chat_recent.txt").apply {
                writeText("recent export")
                val _ = setLastModified(nowMs - 60_000L)
            }

            val prepared = prepareSharedChatExportDir(cacheDir = tempCacheDir, nowMs = nowMs)

            assertEquals(sharedDir.canonicalPath, prepared.canonicalPath)
            assertFalse("Expired chat export must be swept before writing", expired.exists())
            assertTrue("Fresh chat export must be preserved", fresh.isFile)
        } finally {
            val _ = tempCacheDir.deleteRecursively()
        }
    }

    @Test
    fun `ViewerHost accounts for staging caches and reclaims them while skipping active install APK`() {
        val updatesDir = File(app.cacheDir, "updates").apply { val _ = mkdirs() }
        val sharedDir = File(app.cacheDir, "shared").apply { val _ = mkdirs() }
        val uiSoundsDir = File(app.cacheDir, "ui_sounds").apply { val _ = mkdirs() }

        val idleApk = File(updatesDir, "Linkpoint-idle.apk").apply {
            writeBytes(ByteArray(4096) { 1 })
            val _ = setLastModified(1_000L)
        }
        val activeApk = File(updatesDir, "Linkpoint-ready.apk").apply {
            writeBytes(ByteArray(8192) { 2 })
            val _ = setLastModified(2_000L)
        }
        val expiredExport = File(sharedDir, "expired-export.txt").apply {
            writeBytes(ByteArray(3072) { 3 })
            val _ = setLastModified(1_000L)
        }
        val uiSoundWav = File(uiSoundsDir, "im_received_v1.wav").apply {
            writeBytes(ByteArray(2048) { 4 })
            val _ = setLastModified(1_000L)
        }

        val activeRelease = ReleaseInfo(
            tag = "v2.0.0.300",
            name = "Linkpoint v2.0.0.300",
            run = 300,
            apk = ReleaseAsset(
                name = activeApk.name,
                downloadUrl = "https://github.com/Kaleaon/Linkpoint-Android/releases/download/v2.0.0.300/${activeApk.name}",
                sizeBytes = 8192L,
                sha256 = null,
            ),
        )
        host.updates.setStateForTest(UpdateUiState.ReadyToInstall(activeRelease, activeApk))

        val overview = host.caches.overview()
        assertEquals(4096L + 8192L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UPDATE_APKS])
        assertEquals(3072L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SHARED_EXPORTS])
        assertEquals(2048L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_UI_SOUNDS])

        // Tier 2a bounded reclamation reclaims idle APK, expired export, and UI sound WAV while skipping active APK.
        val freed = host.caches.reclaimBytes(bytesToFree = 4096L + 3072L + 2048L)
        assertTrue("Expected at least 9216 bytes freed, got ${freed.bytesFreed}", freed.bytesFreed >= 4096L + 3072L + 2048L)
        assertFalse("Idle update APK must be reclaimed", idleApk.exists())
        assertTrue("ReadyToInstall APK must not be deleted", activeApk.isFile)
        assertFalse("Expired shared export must be reclaimed", expiredExport.exists())
        assertFalse("Cached UI sound WAV must be reclaimed", uiSoundWav.exists())
    }

    @Test
    fun `ViewerHost trimMemory sweeps expired shared exports`() {
        val sharedDir = File(app.cacheDir, "shared").apply { val _ = mkdirs() }
        val expiredExport = File(sharedDir, "expired-trim.txt").apply {
            writeText("stale")
            val _ = setLastModified(1_000L)
        }
        val freshExport = File(sharedDir, "fresh-trim.txt").apply {
            writeText("fresh")
            val _ = setLastModified(System.currentTimeMillis())
        }

        // Wait deterministically for the Dispatchers.IO sweep launched by trimMemory using WatchService.
        java.nio.file.FileSystems.getDefault().newWatchService().use { watchService ->
            sharedDir.toPath().register(watchService, java.nio.file.StandardWatchEventKinds.ENTRY_DELETE)
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            if (expiredExport.exists()) {
                val key = watchService.poll(5L, java.util.concurrent.TimeUnit.SECONDS)
                key?.pollEvents()
                key?.reset()
            }
        }
        assertFalse("Expired shared export must be swept by ViewerHost.trimMemory", expiredExport.exists())
        assertTrue("Fresh shared export must be preserved by ViewerHost.trimMemory", freshExport.isFile)
    }

    @Test
    fun `InboundShareStager accounts bytes and reclaims stale files oldest-first while preserving active paths`() {
        val tempCache = Files.createTempDirectory("inbound-share-reclaim").toFile()
        try {
            val stagingRoot = File(tempCache, "inbound_shares").apply { val _ = mkdirs() }
            val oldestBatch = File(stagingRoot, "batch_old").apply { val _ = mkdirs() }
            val oldestFile = File(oldestBatch, "item_0.png").apply {
                writeBytes(ByteArray(2048) { 1 })
                val _ = setLastModified(1_000L)
            }
            val newerStaleFile = File(stagingRoot, "shared_newer.jpg").apply {
                writeBytes(ByteArray(3072) { 2 })
                val _ = setLastModified(2_000L)
            }
            val keptSingleFile = File(stagingRoot, "shared_active.jpg").apply {
                writeBytes(ByteArray(4096) { 3 })
                val _ = setLastModified(500L)
            }
            val keptBatchDir = File(stagingRoot, "batch_active").apply { val _ = mkdirs() }
            val keptBatchFile = File(keptBatchDir, "item_0.png").apply {
                writeBytes(ByteArray(5120) { 4 })
                val _ = setLastModified(400L)
            }

            assertEquals(
                2048L + 3072L + 4096L + 5120L,
                InboundShareStager.stagedBytesUsed(tempCache),
            )

            // Bounded reclaim deletes oldest stale file first and removes its now-empty stale batch dir.
            val firstReclaim = InboundShareStager.reclaimStaleBytes(
                cacheDir = tempCache,
                bytesToFree = 2048L,
                keepFilePath = keptSingleFile.absolutePath,
                keepDirPath = keptBatchDir.absolutePath,
            )
            assertEquals(1, firstReclaim.filesRemoved)
            assertEquals(2048L, firstReclaim.bytesFreed)
            assertFalse("Oldest stale batch file must be deleted first", oldestFile.exists())
            assertFalse("Empty stale batch directory must be removed", oldestBatch.exists())
            assertTrue("Newer stale file must remain once bytesToFree is met", newerStaleFile.isFile)
            assertTrue("keepFilePath must be preserved", keptSingleFile.isFile)
            assertTrue("keepDirPath must be preserved", keptBatchFile.isFile)

            // Reclaiming more removes remaining stale file while preserving active file and batch dir.
            val secondReclaim = InboundShareStager.reclaimStaleBytes(
                cacheDir = tempCache,
                bytesToFree = 50_000L,
                keepFilePath = keptSingleFile.absolutePath,
                keepDirPath = keptBatchDir.absolutePath,
            )
            assertEquals(1, secondReclaim.filesRemoved)
            assertEquals(3072L, secondReclaim.bytesFreed)
            assertFalse("Remaining stale file must be deleted", newerStaleFile.exists())
            assertTrue("keepFilePath must remain intact", keptSingleFile.isFile)
            assertTrue("keepDirPath must remain intact", keptBatchFile.isFile)
        } finally {
            val _ = tempCache.deleteRecursively()
        }
    }

    @Test
    fun `BulkUploadSpooler accounts bytes and reclaims stale spools oldest-first while preserving active dirs`() {
        val tempCache = Files.createTempDirectory("bulk-spool-reclaim").toFile()
        val activeSessionDir = BulkUploadSpooler.createSessionDir(tempCache)
        try {
            val spoolRoot = File(tempCache, BulkUploadSpooler.SPOOL_DIR_NAME).apply { val _ = mkdirs() }
            val staleOldDir = File(spoolRoot, "spool_old").apply { val _ = mkdirs() }
            val staleOldFile = File(staleOldDir, "item_0.bin").apply {
                writeBytes(ByteArray(2048) { 1 })
                val _ = setLastModified(1_000L)
            }
            val staleNewDir = File(spoolRoot, "spool_new").apply { val _ = mkdirs() }
            val staleNewFile = File(staleNewDir, "item_1.bin").apply {
                writeBytes(ByteArray(3072) { 2 })
                val _ = setLastModified(2_000L)
            }
            val keepDir = File(spoolRoot, "spool_keep").apply { val _ = mkdirs() }
            val keepFile = File(keepDir, "item_2.bin").apply {
                writeBytes(ByteArray(4096) { 3 })
                val _ = setLastModified(500L)
            }
            val activeSessionFile = File(activeSessionDir, "item_3.bin").apply {
                writeBytes(ByteArray(5120) { 4 })
                val _ = setLastModified(400L)
            }

            assertEquals(
                2048L + 3072L + 4096L + 5120L,
                BulkUploadSpooler.spooledBytesUsed(tempCache),
            )

            val firstReclaim = BulkUploadSpooler.reclaimStaleBytes(
                cacheDir = tempCache,
                bytesToFree = 2048L,
                keepDirPath = keepDir.absolutePath,
            )
            assertEquals(1, firstReclaim.filesRemoved)
            assertEquals(2048L, firstReclaim.bytesFreed)
            assertFalse("Oldest stale spool file must be deleted first", staleOldFile.exists())
            assertFalse("Empty stale spool directory must be removed", staleOldDir.exists())
            assertTrue("Newer stale spool file must remain once bytesToFree is met", staleNewFile.isFile)
            assertTrue("keepDirPath must be preserved", keepFile.isFile)
            assertTrue("Registered activeSpoolDirPaths directory must be preserved", activeSessionFile.isFile)

            val secondReclaim = BulkUploadSpooler.reclaimStaleBytes(
                cacheDir = tempCache,
                bytesToFree = 50_000L,
                keepDirPath = keepDir.absolutePath,
            )
            assertEquals(1, secondReclaim.filesRemoved)
            assertEquals(3072L, secondReclaim.bytesFreed)
            assertFalse("Remaining stale spool file must be deleted", staleNewFile.exists())
            assertFalse("Remaining empty stale spool dir must be deleted", staleNewDir.exists())
            assertTrue("keepDirPath must remain intact", keepFile.isFile)
            assertTrue("Registered activeSpoolDirPaths directory must remain intact", activeSessionFile.isFile)
        } finally {
            val _ = BulkUploadSpooler.deleteSessionDir(activeSessionDir.absolutePath)
            val _ = tempCache.deleteRecursively()
        }
    }

    @Test
    fun `SoundStudioChunkStager accounts reclaims and sweeps stale sound_studio_chunks while preserving active files`() {
        val tempCache = Files.createTempDirectory("sound-chunks-sweep").toFile()
        var activeChunk: File? = null
        try {
            activeChunk = SoundStudioChunkStager.stageChunk(
                cacheDir = tempCache,
                suggestedName = "active_chunk.wav",
                wavBytes = ByteArray(2048) { 3 },
            ).apply {
                val _ = setLastModified(500L)
            }
            val stagingRoot = SoundStudioChunkStager.stagingDir(tempCache)
            val nestedDir = File(stagingRoot, "nested_session").apply { val _ = mkdirs() }
            val oldOrphanWav = File(stagingRoot, "old_chunk.wav").apply {
                writeBytes(ByteArray(4096) { 1 })
                val _ = setLastModified(1_000L)
            }
            val newerNestedWav = File(nestedDir, "nested_chunk.wav").apply {
                writeBytes(ByteArray(6144) { 2 })
                val _ = setLastModified(2_000L)
            }

            assertEquals(2048L + 4096L + 6144L, SoundStudioChunkStager.stagedBytesUsed(tempCache))
            assertEquals(0L, BulkUploadSpooler.spooledBytesUsed(tempCache))

            val partialReclaim = SoundStudioChunkStager.reclaimStaleBytes(
                cacheDir = tempCache,
                bytesToFree = 4096L,
            )
            assertEquals(1, partialReclaim.filesRemoved)
            assertEquals(4096L, partialReclaim.bytesFreed)
            assertFalse("Oldest orphan WAV must be reclaimed first", oldOrphanWav.exists())
            assertTrue("Newer nested orphan WAV must remain until needed", newerNestedWav.isFile)
            assertTrue("Active staged WAV must be preserved during reclaim", activeChunk.isFile)
            assertEquals(2048L + 6144L, SoundStudioChunkStager.stagedBytesUsed(tempCache))

            val cleaned = SoundStudioChunkStager.cleanupStaleFiles(tempCache)
            assertEquals(1, cleaned)
            assertFalse("Nested orphan WAV must be deleted on cleanup", newerNestedWav.exists())
            assertFalse("Empty nested dir must be deleted", nestedDir.exists())
            assertTrue("Active staged WAV must remain after stale cleanup", activeChunk.isFile)
            assertEquals(2048L, SoundStudioChunkStager.stagedBytesUsed(tempCache))

            assertTrue(SoundStudioChunkStager.deleteStagedFile(activeChunk.absolutePath))
            assertEquals(0, SoundStudioChunkStager.cleanupStaleFiles(tempCache))
            assertFalse("Empty sound_studio_chunks dir must be deleted", stagingRoot.exists())
            assertEquals(0L, SoundStudioChunkStager.stagedBytesUsed(tempCache))
        } finally {
            val _ = SoundStudioChunkStager.deleteStagedFile(activeChunk?.absolutePath)
            val _ = tempCache.deleteRecursively()
        }
    }

    @Test
    fun `ViewerHost AssetCacheManager accounts reclaims and clears sound_studio_chunks while preserving active chunks and spool`() {
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val spoolRoot = File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME).apply { val _ = mkdirs() }
        val activeSpoolDir = File(spoolRoot, "spool_active_sound").apply { val _ = mkdirs() }
        val activeSpoolFile = File(activeSpoolDir, "item_0.bin").apply {
            writeBytes(ByteArray(2048) { 9 })
            val _ = setLastModified(500L)
        }
        val activeChunk = SoundStudioChunkStager.stageChunk(
            cacheDir = app.cacheDir,
            suggestedName = "active_part_00.wav",
            wavBytes = ByteArray(1536) { 5 },
        ).apply {
            val _ = setLastModified(500L)
        }
        val stagingRoot = SoundStudioChunkStager.stagingDir(app.cacheDir)
        val orphanWavA = File(stagingRoot, "orphan_part_01.wav").apply {
            writeBytes(ByteArray(3072) { 7 })
            val _ = setLastModified(1_000L)
        }
        val orphanWavB = File(stagingRoot, "orphan_part_02.wav").apply {
            writeBytes(ByteArray(5120) { 8 })
            val _ = setLastModified(2_000L)
        }

        host.activeBulkUploadSpoolDirPath = activeSpoolDir.absolutePath
        try {
            val overview = host.caches.overview()
            assertEquals(
                2048L,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL],
            )
            assertEquals(
                1536L + 3072L + 5120L,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_SOUND_STUDIO_CHUNKS],
            )

            val reclaimed = host.caches.reclaimBytes(bytesToFree = 3072L)
            assertTrue("Expected at least 3072 bytes reclaimed, got ${reclaimed.bytesFreed}", reclaimed.bytesFreed >= 3072L)
            assertFalse("Oldest orphan WAV must be reclaimed via AssetCacheManager", orphanWavA.exists())
            assertTrue("Newer orphan WAV remains after partial reclaim", orphanWavB.isFile)
            assertTrue("Active staged WAV must be preserved during reclaimBytes", activeChunk.isFile)
            assertTrue("Active spool file must be preserved during reclaimBytes", activeSpoolFile.isFile)

            val swept = SoundStudioChunkStager.cleanupStaleFiles(cacheDir = app.cacheDir)
            assertEquals(1, swept)
            assertFalse("cleanupStaleFiles must delete remaining orphan WAV", orphanWavB.exists())
            assertTrue("cleanupStaleFiles must preserve active sound chunk", activeChunk.isFile)
            assertTrue("cleanupStaleFiles must preserve active bulk spool", activeSpoolFile.isFile)

            val _ = SoundStudioChunkStager.deleteStagedFile(activeChunk.absolutePath)
            val orphanWavC = File(stagingRoot.apply { val _ = mkdirs() }, "orphan_part_03.wav").apply {
                writeBytes(ByteArray(1024) { 6 })
            }
            host.clearAllGridCaches()
            awaitClearAllCacheOperationBlocking()

            assertFalse("clearAllGridCaches must delete orphan WAV", orphanWavC.exists())
            assertFalse("clearAllGridCaches must remove empty sound_studio_chunks dir", stagingRoot.exists())
        } finally {
            val _ = SoundStudioChunkStager.deleteStagedFile(activeChunk.absolutePath)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun `ViewportVideoRecorder accounts orphan clips and reclaims oldest-first while preserving active and unrelated files`() {
        val tempCache = Files.createTempDirectory("video-clip-reclaim").toFile()
        val registeredActive = File(tempCache, "linkpoint_clip_active_reg.mp4")
        try {
            val oldestOrphan = File(tempCache, "linkpoint_clip_old.mp4").apply {
                writeBytes(ByteArray(2048) { 1 })
                val _ = setLastModified(1_000L)
            }
            val legacyWebpOrphan = File(tempCache, "linkpoint_webp_src_newer.mp4").apply {
                writeBytes(ByteArray(3072) { 2 })
                val _ = setLastModified(2_000L)
            }
            val explicitActive = File(tempCache, "linkpoint_clip_explicit.mp4").apply {
                writeBytes(ByteArray(4096) { 3 })
                val _ = setLastModified(500L)
            }
            registeredActive.apply {
                writeBytes(ByteArray(5120) { 4 })
                val _ = setLastModified(400L)
            }
            ViewportVideoRecorder.registerActiveTempFile(registeredActive)
            val unrelatedFile = File(tempCache, "other_video.mp4").apply {
                writeBytes(ByteArray(9999) { 5 })
                val _ = setLastModified(100L)
            }

            // Unrelated file is excluded from orphanClipBytesUsed.
            assertEquals(
                2048L + 3072L + 4096L + 5120L,
                ViewportVideoRecorder.orphanClipBytesUsed(tempCache),
            )

            val firstReclaim = ViewportVideoRecorder.reclaimOrphanClipBytes(
                cacheDir = tempCache,
                bytesToFree = 2048L,
                activeFilePath = explicitActive.absolutePath,
            )
            assertEquals(1, firstReclaim.filesRemoved)
            assertEquals(2048L, firstReclaim.bytesFreed)
            assertFalse("Oldest orphan clip must be deleted first", oldestOrphan.exists())
            assertTrue("Newer orphan clip must remain once bytesToFree is met", legacyWebpOrphan.isFile)
            assertTrue("Explicit active clip must be preserved", explicitActive.isFile)
            assertTrue("Registered active clip must be preserved", registeredActive.isFile)
            assertTrue("Unrelated file must never be deleted", unrelatedFile.isFile)

            val secondReclaim = ViewportVideoRecorder.reclaimOrphanClipBytes(
                cacheDir = tempCache,
                bytesToFree = 50_000L,
                activeFilePath = explicitActive.absolutePath,
            )
            assertEquals(1, secondReclaim.filesRemoved)
            assertEquals(3072L, secondReclaim.bytesFreed)
            assertFalse("Legacy webp orphan clip must be deleted", legacyWebpOrphan.exists())
            assertTrue("Explicit active clip must remain intact", explicitActive.isFile)
            assertTrue("Registered active clip must remain intact", registeredActive.isFile)
            assertTrue("Unrelated file must remain intact", unrelatedFile.isFile)
        } finally {
            ViewportVideoRecorder.unregisterActiveTempFile(registeredActive)
            val _ = tempCache.deleteRecursively()
        }
    }

    @Test
    fun `ViewerHost accounts and reclaims inbound shares, bulk upload spools, and orphan clips while protecting active entries`() {
        val inboundDir = File(app.cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val spoolRoot = File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME).apply { val _ = mkdirs() }

        val staleInbound = File(inboundDir, "stale_share.png").apply {
            writeBytes(ByteArray(3072) { 1 })
            val _ = setLastModified(1_000L)
        }
        val activeInbound = File(inboundDir, "active_share.png").apply {
            writeBytes(ByteArray(4096) { 2 })
            val _ = setLastModified(500L)
        }
        val staleSpoolDir = File(spoolRoot, "spool_stale").apply { val _ = mkdirs() }
        val staleSpoolFile = File(staleSpoolDir, "item_0.bin").apply {
            writeBytes(ByteArray(5120) { 3 })
            val _ = setLastModified(1_000L)
        }
        val activeSpoolDir = File(spoolRoot, "spool_active").apply { val _ = mkdirs() }
        val activeSpoolFile = File(activeSpoolDir, "item_0.bin").apply {
            writeBytes(ByteArray(6144) { 4 })
            val _ = setLastModified(500L)
        }
        val orphanClip = File(app.cacheDir, "linkpoint_clip_orphan_host.mp4").apply {
            writeBytes(ByteArray(7168) { 5 })
            val _ = setLastModified(1_000L)
        }
        val activeClip = File(app.cacheDir, "linkpoint_clip_active_host.mp4").apply {
            writeBytes(ByteArray(8192) { 6 })
            val _ = setLastModified(500L)
        }

        host.pendingInboundUpload.value = PendingInboundUpload.StagedImage(
            filePath = activeInbound.absolutePath,
            displayName = "active_share.png",
        )
        host.activeBulkUploadSpoolDirPath = activeSpoolDir.absolutePath
        ViewportVideoRecorder.registerActiveTempFile(activeClip)
        try {
            val overview = host.caches.overview()
            assertEquals(3072L + 4096L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_INBOUND_SHARES])
            assertEquals(5120L + 6144L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_BULK_UPLOAD_SPOOL])
            assertEquals(7168L + 8192L, overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_VIDEO_CLIP_TEMP])

            val freed = host.caches.reclaimBytes(bytesToFree = 3072L + 5120L + 7168L)
            assertTrue("Expected at least 15360 bytes freed, got ${freed.bytesFreed}", freed.bytesFreed >= 3072L + 5120L + 7168L)
            assertFalse("Stale inbound share must be reclaimed", staleInbound.exists())
            assertTrue("Active pendingInboundUpload must be preserved", activeInbound.isFile)
            assertFalse("Stale bulk spool file must be reclaimed", staleSpoolFile.exists())
            assertFalse("Empty stale bulk spool dir must be removed", staleSpoolDir.exists())
            assertTrue("Active bulk upload spool must be preserved", activeSpoolFile.isFile)
            assertFalse("Orphan video clip must be reclaimed", orphanClip.exists())
            assertTrue("Active video clip must be preserved", activeClip.isFile)
        } finally {
            ViewportVideoRecorder.unregisterActiveTempFile(activeClip)
        }
    }

    @Test
    fun `ViewerHost clearAllGridCaches cleans stale staging areas while preserving active uploads and recordings`() {
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val inboundDir = File(app.cacheDir, "inbound_shares").apply { val _ = mkdirs() }
        val spoolRoot = File(app.cacheDir, BulkUploadSpooler.SPOOL_DIR_NAME).apply { val _ = mkdirs() }

        val staleInbound = File(inboundDir, "clear_all_stale.png").apply { writeBytes(ByteArray(1024) { 1 }) }
        val activeInbound = File(inboundDir, "clear_all_active.png").apply { writeBytes(ByteArray(1024) { 2 }) }
        val staleSpoolDir = File(spoolRoot, "spool_clear_all_stale").apply { val _ = mkdirs() }
        val staleSpoolFile = File(staleSpoolDir, "item_0.bin").apply { writeBytes(ByteArray(1024) { 3 }) }
        val activeSpoolDir = File(spoolRoot, "spool_clear_all_active").apply { val _ = mkdirs() }
        val activeSpoolFile = File(activeSpoolDir, "item_0.bin").apply { writeBytes(ByteArray(1024) { 4 }) }
        val orphanClip = File(app.cacheDir, "linkpoint_clip_clear_all_orphan.mp4").apply { writeBytes(ByteArray(1024) { 5 }) }
        val activeClip = File(app.cacheDir, "linkpoint_clip_clear_all_active.mp4").apply { writeBytes(ByteArray(1024) { 6 }) }

        host.pendingInboundUpload.value = PendingInboundUpload.StagedImage(
            filePath = activeInbound.absolutePath,
            displayName = "clear_all_active.png",
        )
        host.activeBulkUploadSpoolDirPath = activeSpoolDir.absolutePath
        ViewportVideoRecorder.registerActiveTempFile(activeClip)
        try {
            host.clearAllGridCaches()
            awaitClearAllCacheOperationBlocking()

            assertFalse("clearAllGridCaches must delete stale inbound share", staleInbound.exists())
            assertTrue("clearAllGridCaches must preserve active inbound share", activeInbound.isFile)
            assertFalse("clearAllGridCaches must delete stale bulk spool", staleSpoolFile.exists())
            assertTrue("clearAllGridCaches must preserve active bulk spool", activeSpoolFile.isFile)
            assertFalse("clearAllGridCaches must delete orphan video clip", orphanClip.exists())
            assertTrue("clearAllGridCaches must preserve active video clip", activeClip.isFile)
        } finally {
            ViewportVideoRecorder.unregisterActiveTempFile(activeClip)
            host.webViewStorage.backend = originalBackend
        }
    }

    @Test
    fun `ViewerHost trimMemory sweeps orphan video clips while preserving active clips`() {
        val orphanClip = File(app.cacheDir, "linkpoint_clip_trim_orphan.mp4").apply {
            writeBytes(ByteArray(2048) { 1 })
        }
        val activeClip = File(app.cacheDir, "linkpoint_clip_trim_active.mp4").apply {
            writeBytes(ByteArray(2048) { 2 })
        }
        ViewportVideoRecorder.registerActiveTempFile(activeClip)
        try {
            java.nio.file.FileSystems.getDefault().newWatchService().use { watchService ->
                app.cacheDir.toPath().register(watchService, java.nio.file.StandardWatchEventKinds.ENTRY_DELETE)
                host.trimMemory(MemoryTrimTier.AGGRESSIVE)
                if (orphanClip.exists()) {
                    val key = watchService.poll(5L, java.util.concurrent.TimeUnit.SECONDS)
                    key?.pollEvents()
                    key?.reset()
                }
            }
            assertFalse("Orphan video clip must be swept by ViewerHost.trimMemory", orphanClip.exists())
            assertTrue("Active video clip must be preserved by ViewerHost.trimMemory", activeClip.isFile)
        } finally {
            ViewportVideoRecorder.unregisterActiveTempFile(activeClip)
        }
    }

    @Test
    fun `ViewerHost accounts, reclaims, clears, and trims COLLADA staging while protecting active export`() {
        val originalBackend = host.webViewStorage.backend
        host.webViewStorage.backend = FakeWebViewProfileBackend()
        val stageDir = OfflineColladaExportHelper.stageDir(app.cacheDir).apply { val _ = mkdirs() }
        val staleManaged = File(stageDir, "collada_export_stage_stale.zip").apply {
            writeBytes(ByteArray(3072) { 1 })
            val _ = setLastModified(1_000L)
        }
        val legacyRoot = File(app.cacheDir, "collada_export_stage_legacy.dae").apply {
            writeBytes(ByteArray(2048) { 2 })
            val _ = setLastModified(2_000L)
        }
        val legacyLodDir = File(app.cacheDir, "collada_lod_legacy_dir").apply { val _ = mkdirs() }
        val legacyLodFile = File(legacyLodDir, "high_lod.dae").apply {
            writeBytes(ByteArray(1024) { 3 })
            val _ = setLastModified(3_000L)
        }
        val activeStaged = File(stageDir, "collada_export_stage_active.dae").apply {
            writeBytes(ByteArray(4096) { 4 })
            val _ = setLastModified(500L)
        }

        host.activeColladaStagedExportPath = activeStaged.absolutePath
        try {
            val overview = host.caches.overview()
            assertEquals(
                3072L + 2048L + 1024L + 4096L,
                overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_COLLADA_EXPORT_STAGE],
            )

            // Reclaim frees stale managed and legacy files while preserving activeColladaStagedExportPath.
            val freed = host.caches.reclaimBytes(bytesToFree = 3072L + 2048L + 1024L)
            assertTrue("Expected at least 6144 bytes freed, got ${freed.bytesFreed}", freed.bytesFreed >= 6144L)
            assertFalse("Stale managed COLLADA file must be reclaimed", staleManaged.exists())
            assertFalse("Legacy root COLLADA file must be reclaimed", legacyRoot.exists())
            assertFalse("Legacy LOD file must be reclaimed", legacyLodFile.exists())
            assertFalse("Empty legacy LOD dir must be removed", legacyLodDir.exists())
            assertTrue("Active COLLADA staged file must be preserved on reclaim", activeStaged.isFile)

            // Recreate stale file and verify clearAllGridCaches sweeps it while keeping active file.
            val clearAllStale = File(stageDir, "collada_export_stage_clear_all.dae").apply {
                writeBytes(ByteArray(1024) { 5 })
            }
            host.clearAllGridCaches()
            awaitClearAllCacheOperationBlocking()
            assertFalse("clearAllGridCaches must delete stale COLLADA file", clearAllStale.exists())
            assertTrue("clearAllGridCaches must preserve active COLLADA file", activeStaged.isFile)

            // Recreate stale file and verify trimMemory sweeps it while keeping active file.
            val trimStale = File(stageDir, "collada_export_stage_trim.dae").apply {
                writeBytes(ByteArray(1024) { 6 })
            }
            java.nio.file.FileSystems.getDefault().newWatchService().use { watchService ->
                stageDir.toPath().register(watchService, java.nio.file.StandardWatchEventKinds.ENTRY_DELETE)
                host.trimMemory(MemoryTrimTier.AGGRESSIVE)
                if (trimStale.exists()) {
                    val key = watchService.poll(5L, java.util.concurrent.TimeUnit.SECONDS)
                    key?.pollEvents()
                    key?.reset()
                }
            }
            assertFalse("trimMemory must delete stale COLLADA file", trimStale.exists())
            assertTrue("trimMemory must preserve active COLLADA file", activeStaged.isFile)
        } finally {
            host.activeColladaStagedExportPath = null
            host.webViewStorage.backend = originalBackend
        }
    }
}
