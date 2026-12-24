package app.linkpoint.viewer

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.SavedAccountProfile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class StudioBuildStorageIntegrationRobolectricTest {

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        cleanupStorageDirs()
    }

    @After
    fun tearDown() {
        cleanupStorageDirs()
    }

    private fun cleanupStorageDirs() {
        val _ = File(app.filesDir, "offline_outbox_builds").deleteRecursively()
        val _ = File(app.filesDir, "studio_build_sync").deleteRecursively()
        val _ = File(app.filesDir, "offline_outbox").deleteRecursively()
    }

    @Test
    fun `ViewerHost accounts for staged builds and sync manifests and preserves active builds on manual clear`() {
        val accountScope = host.prefs.canonicalAccountScope(Grid.AGNI.key, "Alice Resident")
        val sanitizedScope = OfflineOutboxStore.sanitizeScope(accountScope)
        val buildsAccountDir = File(File(app.filesDir, "offline_outbox_builds"), sanitizedScope).apply {
            val _ = mkdirs()
        }
        val activeBuild = File(buildsAccountDir, "active_project.pfs").apply {
            writeBytes(ByteArray(4096) { 1 })
        }
        val orphanBuild = File(buildsAccountDir, "orphan_project.pfs").apply {
            writeBytes(ByteArray(2048) { 2 })
        }

        val enqueueResult = host.offlineOutboxStore.enqueueStudioBuildSync(
            accountScope = accountScope,
            projectId = "active_project",
            projectName = "Active Project",
            pfsFilePath = activeBuild.absolutePath,
            targetRegionName = "Sandcastle",
        )
        assertTrue("Expected enqueue to succeed, got $enqueueResult", enqueueResult is OfflineOutboxResult.Ok)

        val manifest = StudioBuildSyncManifest(
            accountScope = accountScope,
            projectId = "active_project",
            projectName = "Active Project",
            regionId = "region_sandcastle",
            regionName = "Sandcastle",
        )
        host.studioBuildSyncManifestStore.save(manifest)
        val manifestBytes = host.studioBuildSyncManifestStore.totalBytesOnDisk()
        assertTrue("Expected saved manifest bytes > 0", manifestBytes > 0L)

        val overview = host.caches.overview()
        val sharedBuildsBytes = overview.sharedExternalContributorBytes[AssetCacheManager.CONTRIBUTOR_OFFLINE_OUTBOX_BUILDS] ?: 0L
        val agniGridSummary = overview.gridEntries.firstOrNull { it.gridKey == Grid.AGNI.key }
        assertNotNull("Expected active grid summary for agni", agniGridSummary)
        assertEquals(
            "Unreferenced orphan build must be accounted under shared contributor bytes",
            2048L,
            sharedBuildsBytes,
        )
        assertEquals(
            "Active build must be attributed to agni per-grid storage",
            4096L,
            host.offlineOutboxStore.stagedBuildsPerGridBytesOnDisk()[Grid.AGNI.key],
        )
        assertEquals(
            "Manifest must be attributed to agni per-grid storage",
            manifestBytes,
            host.studioBuildSyncManifestStore.perGridBytesOnDisk()[Grid.AGNI.key],
        )
        assertTrue(
            "Active grid overview must include both active staged build and sync manifest bytes",
            (agniGridSummary?.bytesUsed ?: 0L) >= 4096L + manifestBytes,
        )
        assertTrue(
            "Enforced global bytes must include active build, orphan build, and manifest bytes",
            overview.enforcedGlobalBytesUsed >= 4096L + 2048L + manifestBytes,
        )

        // Manual cache clear must preserve active queued builds (PRESERVED_ON_MANUAL_CLEAR).
        host.caches.clearAll()
        assertTrue("Active queued staged build must survive manual cache clear", activeBuild.isFile)
        assertNotNull(
            "Saved manifest must survive manual cache clear because contributor is preserved",
            host.studioBuildSyncManifestStore.load(accountScope, "active_project", "region_sandcastle"),
        )

        // Bounded reclamation reclaims orphaned build while keeping active build intact.
        val freed = host.offlineOutboxStore.reclaimStagedBuildBytes(bytesToFree = 2048L)
        assertTrue("Expected orphan build bytes freed", freed.bytesFreed >= 2048L)
        assertFalse("Orphan build must be reclaimed", orphanBuild.exists())
        assertTrue("Active queued build must remain on disk", activeBuild.isFile)
    }

    @Test
    fun `removeSavedAccount clears staged builds and sync manifests only for target account`() {
        val alice = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Alice Resident")
        val bob = SavedAccountProfile(Grid.AGNI.key, Grid.AGNI.label, "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(alice)
        val _ = host.prefs.upsertSavedAccount(bob)

        val aliceScope = host.prefs.canonicalAccountScope(alice.gridKey, alice.residentName)
        val bobScope = host.prefs.canonicalAccountScope(bob.gridKey, bob.residentName)

        val buildsRoot = File(app.filesDir, "offline_outbox_builds")
        val aliceBuild = File(File(buildsRoot, OfflineOutboxStore.sanitizeScope(aliceScope)), "alice_proj.pfs").apply {
            val _ = parentFile?.mkdirs()
            writeBytes(ByteArray(1024) { 7 })
        }
        val bobBuild = File(File(buildsRoot, OfflineOutboxStore.sanitizeScope(bobScope)), "bob_proj.pfs").apply {
            val _ = parentFile?.mkdirs()
            writeBytes(ByteArray(1024) { 8 })
        }

        val aliceEnqueue = host.offlineOutboxStore.enqueueStudioBuildSync(
            accountScope = aliceScope,
            projectId = "alice_proj",
            projectName = "Alice Build",
            pfsFilePath = aliceBuild.absolutePath,
            targetRegionName = "Sandbox",
        )
        val bobEnqueue = host.offlineOutboxStore.enqueueStudioBuildSync(
            accountScope = bobScope,
            projectId = "bob_proj",
            projectName = "Bob Build",
            pfsFilePath = bobBuild.absolutePath,
            targetRegionName = "Sandbox",
        )
        assertTrue(aliceEnqueue is OfflineOutboxResult.Ok)
        assertTrue(bobEnqueue is OfflineOutboxResult.Ok)

        host.studioBuildSyncManifestStore.save(
            StudioBuildSyncManifest(
                accountScope = aliceScope,
                projectId = "alice_proj",
                projectName = "Alice Build",
                regionId = "region_1",
            ),
        )
        host.studioBuildSyncManifestStore.save(
            StudioBuildSyncManifest(
                accountScope = bobScope,
                projectId = "bob_proj",
                projectName = "Bob Build",
                regionId = "region_1",
            ),
        )

        host.removeSavedAccount(alice, alsoClearPassword = false)

        assertFalse("Removed account staged build must be deleted", aliceBuild.exists())
        assertTrue("Other account staged build must remain untouched", bobBuild.isFile)
        assertNull(
            "Removed account sync manifest must be deleted",
            host.studioBuildSyncManifestStore.load(aliceScope, "alice_proj", "region_1"),
        )
        assertNotNull(
            "Other account sync manifest must remain untouched",
            host.studioBuildSyncManifestStore.load(bobScope, "bob_proj", "region_1"),
        )
    }
}
