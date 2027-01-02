package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FileStudioBuildSyncManifestStore
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.OfflineBuildStudioController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun externalPfsImportAcrossRestartAndBackupRecoveryNeverResolvesVictimProvenanceToken() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val filesDir = tempFolder.newFolder("studio_files")
        val assetDir = tempFolder.newFolder("studio_assets")
        val manifestStore = FileStudioBuildSyncManifestStore(tempFolder.newFolder("victim_manifests"))
        val accountScope = "agni_victim"
        val victimProjectId = "victim-verified-project-id"
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = accountScope,
                projectId = victimProjectId,
                projectName = "Victim Storefront",
                regionId = "handle:100",
                regionName = "Ahern",
                updatedAtUtc = "2026-03-01T00:00:00Z",
                provenanceToken = "verified-victim-token",
            ),
        )

        val untrustedArchive = PrimforgeProject(
            manifest = PfsManifest(
                projectId = victimProjectId,
                projectName = "Downloaded Freebie",
            ),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Freebie Box", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(untrustedArchive, it) }.toByteArray()

        fun newController(): OfflineBuildStudioController = OfflineBuildStudioController(
            filesDir = filesDir,
            studioLocalAssetStore = StudioLocalAssetStore(
                projectDir = assetDir,
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            ),
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            autosaveDebounceMs = 60_000L,
        )

        val controller1 = newController()
        val imported = controller1.importPfs(ByteArrayInputStream(archiveBytes))
        val rotatedProjectId = imported.project.manifest.projectId
        assertNotEquals(victimProjectId, rotatedProjectId)
        assertNotNull(runCatching { UUID.fromString(rotatedProjectId) }.getOrNull())

        // Follow-up edit + autosave pushes the imported archive into rolling .pfs.bak.1.
        val _ = controller1.state.createPrim(position = Vec3(130f, 128f, 25f))
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Simulate app restart: new controller loads from disk with isExternalImport = false.
        val controller2 = newController()
        controller2.ensureLoaded()
        assertFalse(controller2.isExternallyImportedProject())
        val reloaded = controller2.snapshotProject()
        assertEquals(rotatedProjectId, reloaded.manifest.projectId)
        assertNotEquals(victimProjectId, reloaded.manifest.projectId)
        assertNull(
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = accountScope,
                projectId = reloaded.manifest.projectId,
                targetRegionName = "Ahern",
                isExternalImport = false,
            ),
        )

        // Corrupt primary .pfs so recovery falls back to rolling .pfs.bak.1.
        val store = OfflineBuildStudioController.studioProjectStore(filesDir)
        assertTrue(store.backupFile(1).isFile)
        store.projectFile.writeBytes(byteArrayOf(0x7F, 0x00, 0x42))

        val controller3 = newController()
        controller3.ensureLoaded()
        assertTrue(controller3.persistenceState.value.recoveredFromBackup)
        val recovered = controller3.snapshotProject()
        assertEquals(rotatedProjectId, recovered.manifest.projectId)
        assertNull(
            resolveOfflineLocalManifestProvenanceToken(
                manifestStore = manifestStore,
                accountScope = accountScope,
                projectId = recovered.manifest.projectId,
                targetRegionName = "Ahern",
                isExternalImport = false,
            ),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun controllerlessFallbackImportRotatesProjectIdAndPreservesProjectContents() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val assetDir = tempFolder.newFolder("fallback_assets")
        val assetStore = StudioLocalAssetStore(
            projectDir = assetDir,
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        val matId = UUID.fromString("12121212-3434-4565-8787-909090909090")
        val meshId = UUID.fromString("23232323-4545-4676-8898-010101010101")
        val meshBytes = byteArrayOf(0x05, 0x06, 0x07)
        val externalProjectId = "victim-fallback-project-id"
        val workspaceSettings = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(snapEnabled = false, gridUnitMeters = 0.5f),
            targetParcelBudget = 120,
        )
        val externalProject = PrimforgeProject(
            manifest = PfsManifest(
                projectId = externalProjectId,
                projectName = "Fallback Gazebo",
            ),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Gazebo Post",
                    x = 128f,
                    y = 128f,
                    z = 26f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    materialIds = listOf(matId),
                ),
            ),
            pbrMaterials = mapOf(matId to GltfMaterial(metallicFactor = 0.25f, roughnessFactor = 0.75f)),
            assets = mapOf(
                meshId to PfsBundledAsset(
                    id = meshId,
                    extension = "llmesh",
                    bytes = meshBytes,
                    kind = PfsAssetKind.MESH,
                ),
            ),
            workspaceSettings = workspaceSettings,
        )
        val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(externalProject, it) }.toByteArray()

        val state = OfflineBuildStudioState()
        var restoredMaterials: Map<UUID, GltfMaterial> = emptyMap()
        var restoredAssets: Map<UUID, PfsBundledAsset> = emptyMap()
        val imported = importExternalPfsWithoutController(
            input = ByteArrayInputStream(archiveBytes),
            limits = DeviceTierDefaults.STANDARD.pfsReadLimits,
            effectiveLocalAssetStore = assetStore,
            state = state,
            onFallbackAssetsRestored = { mats, assets ->
                restoredMaterials = mats
                restoredAssets = assets
            },
            mainDispatcher = dispatcher,
        )

        assertNotEquals(externalProjectId, imported.project.manifest.projectId)
        assertNotNull(runCatching { UUID.fromString(imported.project.manifest.projectId) }.getOrNull())
        assertEquals("Fallback Gazebo", imported.project.manifest.projectName)
        assertEquals(1, state.primsSnapshot().size)
        assertTrue(matId in restoredMaterials)
        assertArrayEquals(meshBytes, restoredAssets[meshId]?.bytes)
        assertEquals(workspaceSettings.sanitized(), state.snapshotWorkspaceSettings())
    }
}
