package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.viewer.diagnostics.AutoBugReporter
import app.linkpoint.viewer.ui.prepareSharedChatExportDir
import app.linkpoint.viewer.update.ReleaseAsset
import app.linkpoint.viewer.update.ReleaseInfo
import app.linkpoint.viewer.update.UpdateUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class StagingCachesIntegrationRobolectricTest {

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        cleanupStagingDirs()
    }

    @After
    fun tearDown() {
        host.updates.setStateForTest(UpdateUiState.Idle)
        cleanupStagingDirs()
    }

    private fun cleanupStagingDirs() {
        val _ = File(app.cacheDir, "updates").deleteRecursively()
        val _ = File(app.cacheDir, "shared").deleteRecursively()
        val _ = File(app.cacheDir, "ui_sounds").deleteRecursively()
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
}
