package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class OfflineOutboxStagingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun queueingSameProjectIdAcrossDistinctAccountsProducesIsolatedFilesWithoutOverwriting() {
        val filesDir = tempFolder.newFolder("files")
        val aliceProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "shared-project-id", projectName = "Alice Tower"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Alice Pillar", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 2f),
            ),
        )
        val bobProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "shared-project-id", projectName = "Bob Cottage"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Bob Wall", x = 130f, y = 128f, z = 25f, sx = 4f, sy = 0.2f, sz = 3f),
            ),
        )

        val aliceFile = stageOfflineOutboxBuild(
            filesDir = filesDir,
            accountScope = "agni_alice",
            project = aliceProject,
        )
        val bobFile = stageOfflineOutboxBuild(
            filesDir = filesDir,
            accountScope = "agni_bob",
            project = bobProject,
        )

        assertTrue(aliceFile.isFile)
        assertTrue(bobFile.isFile)
        assertEquals(
            File(File(File(filesDir, "offline_outbox"), "agni_alice"), "builds").canonicalPath,
            aliceFile.parentFile?.canonicalPath,
        )
        assertEquals(
            File(File(File(filesDir, "offline_outbox"), "agni_bob"), "builds").canonicalPath,
            bobFile.parentFile?.canonicalPath,
        )
        assertNotEquals(aliceFile.canonicalPath, bobFile.canonicalPath)
        assertNotEquals(aliceFile.parentFile?.canonicalPath, bobFile.parentFile?.canonicalPath)
        assertFalse(File(aliceFile.parentFile, "${aliceFile.name}.tmp").exists())
        assertFalse(File(bobFile.parentFile, "${bobFile.name}.tmp").exists())

        val decodedAlice = aliceFile.inputStream().use { PrimforgeProjectCodec.read(it).project }
        val decodedBob = bobFile.inputStream().use { PrimforgeProjectCodec.read(it).project }
        assertEquals("Alice Tower", decodedAlice.manifest.projectName)
        assertEquals("Bob Cottage", decodedBob.manifest.projectName)
    }

    @Test
    fun queueingSameProjectTwiceForSameAccountProducesUniqueFiles() {
        val filesDir = tempFolder.newFolder("files-same-account")
        val v1 = PrimforgeProject(
            manifest = PfsManifest(projectId = "same-project", projectName = "Draft 1"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube V1", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val v2 = PrimforgeProject(
            manifest = PfsManifest(projectId = "same-project", projectName = "Draft 2"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube V2", x = 128f, y = 128f, z = 25f, sx = 2f, sy = 2f, sz = 2f),
            ),
        )

        val file1 = stageOfflineOutboxBuild(filesDir = filesDir, accountScope = "agni_alice", project = v1)
        val file2 = stageOfflineOutboxBuild(filesDir = filesDir, accountScope = "agni_alice", project = v2)

        assertEquals(file1.parentFile?.canonicalPath, file2.parentFile?.canonicalPath)
        assertNotEquals(file1.name, file2.name)
        assertEquals("Draft 1", file1.inputStream().use { PrimforgeProjectCodec.read(it).project.manifest.projectName })
        assertEquals("Draft 2", file2.inputStream().use { PrimforgeProjectCodec.read(it).project.manifest.projectName })
    }

    @Test
    fun stageOfflineOutboxBuildRejectsWhenFreeSpaceIsInsufficientLeavingNoPartialFiles() {
        val filesDir = tempFolder.newFolder("files-low-space")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-low-space", projectName = "Low Space"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )

        var caught: OfflineOutboxBuildStagingException? = null
        try {
            val _ = stageOfflineOutboxBuild(
                filesDir = filesDir,
                accountScope = "agni_alice",
                project = project,
                minFreeSpaceBytes = 16L * 1024L * 1024L,
                freeSpaceProvider = { 4L * 1024L * 1024L },
            )
        } catch (e: OfflineOutboxBuildStagingException) {
            caught = e
        }

        assertEquals(OfflineOutboxBuildStagingFailureReason.INSUFFICIENT_FREE_SPACE, caught?.reason)
        val outboxRoot = File(filesDir, "offline_outbox")
        assertFalse(outboxRoot.exists())
    }

    @Test
    fun stageOfflineOutboxBuildRejectsWhenTierQuotaIsExceededLeavingNoTmpOrPartialPfs() {
        val filesDir = tempFolder.newFolder("files-quota-exceeded")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-quota", projectName = "Over Quota"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )

        var caught: OfflineOutboxBuildStagingException? = null
        try {
            val _ = stageOfflineOutboxBuild(
                filesDir = filesDir,
                accountScope = "agni_alice",
                project = project,
                maxTotalBytes = 64L,
                minFreeSpaceBytes = 0L,
                freeSpaceProvider = { 1024L * 1024L * 1024L },
            )
        } catch (e: OfflineOutboxBuildStagingException) {
            caught = e
        }

        assertEquals(OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED, caught?.reason)
        val outboxRoot = File(filesDir, "offline_outbox")
        val leftoverFiles = outboxRoot.walkTopDown().filter { it.isFile }.toList()
        assertTrue("No .tmp or partial .pfs files should remain after quota rejection", leftoverFiles.isEmpty())
    }

    @Test
    fun prepareBoundedOfflineOutboxArchiveWriterEnforcesQuotaInsideStageAndEnqueueStudioBuild() {
        val filesDir = tempFolder.newFolder("files-unified-quota")
        val outboxRoot = File(filesDir, "offline_outbox")
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = app.linkpoint.viewer.data.OfflineOutboxStore(
            rootDir = outboxRoot,
            keyProvider = { key },
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-unified", projectName = "Unified Build"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Cube", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )

        val writeArchive = prepareBoundedOfflineOutboxArchiveWriter(
            filesDir = filesDir,
            project = project,
            outboxStore = store,
            maxTotalBytes = 64L * 1024L,
            minFreeSpaceBytes = 0L,
            freeSpaceProvider = { 1024L * 1024L * 1024L },
        )
        val okRes = store.stageAndEnqueueStudioBuild(
            accountScope = "agni_alice",
            projectId = project.manifest.projectId,
            projectName = project.manifest.projectName,
            writeArchive = writeArchive,
        )
        assertTrue(okRes is app.linkpoint.viewer.data.OfflineOutboxResult.Ok)
        val item = (okRes as app.linkpoint.viewer.data.OfflineOutboxResult.Ok).value
        val payload = item.payload as app.linkpoint.viewer.data.OfflineOutboxPayload.DeferredStudioBuildSync
        val stagedFile = File(payload.pfsFilePath)
        assertTrue(stagedFile.isFile)
        assertEquals("Unified Build", stagedFile.inputStream().use { PrimforgeProjectCodec.read(it).project.manifest.projectName })
    }

    @Test
    fun resolveOfflineLocalManifestProvenanceTokenResolvesLocalMatchesAndFailsClosedForExternalImports() {
        val manifestStore = FileStudioBuildSyncManifestStore(tempFolder.newFolder("manifests"))
        val scope = "agni_alice"
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = scope,
                projectId = "proj-local",
                projectName = "Local Cottage",
                regionId = "handle:100",
                regionName = "Ahern",
                updatedAtUtc = "2026-01-01T00:00:00Z",
                provenanceToken = "tok-ahern",
            ),
        )
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = scope,
                projectId = "proj-local",
                projectName = "Local Cottage",
                regionId = "handle:200",
                regionName = "Morris",
                updatedAtUtc = "2026-02-01T00:00:00Z",
                provenanceToken = "tok-morris",
            ),
        )

        // Matching specific target region returns that region's provenance token.
        assertEquals(
            "tok-ahern",
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = scope,
                projectId = "proj-local",
                targetRegionName = "ahern",
                isExternalImport = false,
            ),
        )

        // Unspecified target region returns the most recently updated manifest token.
        assertEquals(
            "tok-morris",
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = scope,
                projectId = "proj-local",
                targetRegionName = null,
                isExternalImport = false,
            ),
        )

        // Mismatched target region returns null.
        assertNull(
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = scope,
                projectId = "proj-local",
                targetRegionName = "OtherRegion",
                isExternalImport = false,
            ),
        )

        // External .pfs import ALWAYS fails closed (returns null) even when projectId matches.
        assertNull(
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = scope,
                projectId = "proj-local",
                targetRegionName = "Ahern",
                isExternalImport = true,
            ),
        )
    }
}
