package app.linkpoint.viewer

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.ExternalStorageClearLifecycle
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsWorkspaceSettings
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.ui.OfflinePrimShapePreset
import app.linkpoint.viewer.ui.OfflineSceneBuildBackend
import app.linkpoint.viewer.ui.OfflineSceneEditKind
import app.linkpoint.viewer.ui.createLinearArray
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBuildStudioControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempFilesDir: File

    @Before
    fun setUp() {
        tempFilesDir = Files.createTempDirectory("offline-studio-controller-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempFilesDir.deleteRecursively()
    }

    private fun newAssetStore(dir: File = File(tempFilesDir, "studio_local_assets/default")): StudioLocalAssetStore = StudioLocalAssetStore(
        projectDir = dir,
        pngCodec = MinimalRgbaPngCodec,
        autoLoad = false,
    )

    private fun TestScope.newController(
        filesDir: File = tempFilesDir,
        assetStore: StudioLocalAssetStore = newAssetStore(),
        debounceMs: Long = 50L,
        formatError: ((Throwable) -> String)? = null,
    ): OfflineBuildStudioController {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        return if (formatError != null) {
            OfflineBuildStudioController(
                filesDir = filesDir,
                studioLocalAssetStore = assetStore,
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = testDispatcher,
                mainDispatcher = testDispatcher,
                autosaveDebounceMs = debounceMs,
                formatError = formatError,
            )
        } else {
            OfflineBuildStudioController(
                filesDir = filesDir,
                studioLocalAssetStore = assetStore,
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = testDispatcher,
                mainDispatcher = testDispatcher,
                autosaveDebounceMs = debounceMs,
            )
        }
    }

    @Test
    fun importPfsRoutesSaveFailureThroughInjectedFormatErrorWithoutLeakingRawMessage() = runTest {
        val failingFilesDir = File(tempFilesDir, "failing-localized-import").apply { val _ = mkdirs() }
        val projectDirPath = OfflineBuildStudioController.projectDir(failingFilesDir)
        val _ = projectDirPath.parentFile?.mkdirs()
        projectDirPath.writeText("blocker")

        val project = app.linkpoint.core.sim.PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(projectId = "proj-localized-err", projectName = "Blocked Save"),
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 1L,
                    name = "Imported Cube",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
        )
        val bytes = ByteArrayOutputStream().also { app.linkpoint.core.sim.PrimforgeProjectCodec.write(project, it) }.toByteArray()

        var captured: Throwable? = null
        val controller = newController(
            filesDir = failingFilesDir,
            debounceMs = 60_000L,
            formatError = { err ->
                captured = err
                "Erreur localisée de sauvegarde"
            },
        )
        val _ = controller.importPfs(ByteArrayInputStream(bytes))

        assertNotNull("Expected save failure to be routed to formatError", captured)
        assertEquals("Erreur localisée de sauvegarde", controller.persistenceState.value.lastErrorMessage)
    }

    @Test
    fun debouncedAutosavePersistsAndRestoresAcrossFreshControllerInstance() = runTest {
        val assetStore1 = newAssetStore()
        val controller1 = newController(assetStore = assetStore1, debounceMs = 40L)
        controller1.ensureLoaded()

        val created = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.CYLINDER,
            position = Vec3(140f, 132f, 28f),
            scale = Vec3(1.5f, 1.5f, 2.0f),
        )
        val _ = controller1.state.updateFaceAppearance(created.localId) {
            it.copy(glow = 0.4f, fullbright = true)
        }

        // Advance virtual time past the debounce interval to trigger autosave deterministically.
        advanceTimeBy(100L)
        advanceUntilIdle()
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertTrue("Expected atomic .pfs project file after debounced autosave", store.projectFile.isFile)
        assertNotNull(controller1.persistenceState.value.lastAutosaveTimestampMs)

        // Simulate app restart with a fresh controller pointing at the same filesDir.
        val controller2 = newController(assetStore = newAssetStore(), debounceMs = 40L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot()
        assertEquals(1, restored.size)
        val prim = restored.single()
        assertEquals(created.localId, prim.localId)
        assertEquals(OfflinePrimShapePreset.CYLINDER, OfflinePrimShapePreset.fromParams(prim.params))
        assertEquals(140f, prim.position.x, 1e-4f)
        assertEquals(0.4f, prim.textures!!.default.glow, 1e-4f)
        assertTrue(prim.textures!!.default.fullbright)
    }

    @Test
    fun editAfterSnapshotRemainsJournaledUntilNextAutosave() = runTest {
        val io = StandardTestDispatcher(testScheduler)
        var afterMainCapture: (() -> Unit)? = null

        val main = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                io.dispatch(
                    context,
                    Runnable {
                        block.run()
                        val edit = afterMainCapture
                        afterMainCapture = null
                        edit?.invoke()
                    },
                )
            }
        }

        val controller = OfflineBuildStudioController(
            filesDir = tempFilesDir,
            studioLocalAssetStore = newAssetStore(),
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = io,
            mainDispatcher = main,
            autosaveDebounceMs = 60_000L,
        )
        controller.ensureLoaded()
        val first = controller.state.createPrim()
        var secondId: Long? = null
        afterMainCapture = {
            secondId = controller.state.createPrim(position = Vec3(130f, 130f, 26f)).localId
        }
        assertNotNull(controller.flushPendingAutosaveNow())
        val store = controller.projectStore()
        assertNotNull(secondId)
        assertEquals(listOf(first.localId), store.openWithRecovery().project!!.prims.map { it.localId })
        assertEquals(listOf(secondId), store.readJournal().entries.map { it.localId })
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)

        // A fresh controller must recover the late edit even before the next debounce.
        val recovered = newController(debounceMs = 60_000L)
        recovered.ensureLoaded()
        assertEquals(setOf(first.localId, secondId), recovered.state.primsSnapshot().map { it.localId }.toSet())

        // The original session still has active unsaved edits, so explicit recovery fails closed
        // without discarding the late edit or clearing its journal entry.
        assertTrue(runCatching { controller.recoverFromStore() }.isFailure)
        assertEquals(setOf(first.localId, secondId), controller.state.primsSnapshot().map { it.localId }.toSet())
        assertEquals(listOf(secondId), store.readJournal().entries.map { it.localId })

        // Flushing again commits the late edit and clears the journal.
        assertNotNull(controller.flushPendingAutosaveNow())
        assertEquals(setOf(first.localId, secondId), store.openWithRecovery().project!!.prims.map { it.localId }.toSet())
        assertTrue(store.readJournal().entries.isEmpty())
        assertFalse(controller.persistenceState.value.hasUnsavedChanges)
    }

    @Test
    fun startupRecoversFromBackupAndSurfacesRecoveryBannerWhenPrimaryIsMissing() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        val p1 = controller1.state.createPrim(position = Vec3(120f, 120f, 25f))
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Second save rotates the first save into .pfs.bak.1.
        val _ = controller1.state.createPrim(position = Vec3(124f, 120f, 25f))
        assertNotNull(controller1.flushPendingAutosaveNow())

        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertTrue(store.projectFile.isFile)
        assertTrue(store.backupFile(1).isFile)

        // Simulate interrupted save: remove primary .pfs and leave a truncated .pfs.tmp.
        assertTrue(store.projectFile.delete())
        store.tempFile.writeText("partial-corrupt-temp")

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()

        val persistence = controller2.persistenceState.value
        assertTrue("Recovery banner should be surfaced", persistence.showRecoveryBanner)
        assertTrue("Should report recovery from backup", persistence.recoveredFromBackup)
        assertTrue("Should report discarded temp file", persistence.discardedTempFile)
        assertEquals(1, controller2.state.primsSnapshot().size)
        assertEquals(p1.localId, controller2.state.primsSnapshot().single().localId)
        assertFalse("Temp file should have been cleaned up", store.tempFile.isFile)
    }

    @Test
    fun exportAndImportPfsRoundTripsPrimsAndBundledLocalTextures() = runTest {
        val sourceAssets = newAssetStore(File(tempFilesDir, "src-assets"))
        val rgba = ByteArray(4 * 4 * 4) { 0x7F.toByte() }
        val (entry, _) = sourceAssets.register(
            displayName = "Wood Panel",
            width = 4,
            height = 4,
            rgbaBottomUp = rgba,
            hasAlpha = false,
        )
        val expectedPng = sourceAssets.readPngBytes(entry.id)
        assertNotNull(expectedPng)

        val exporter = newController(
            filesDir = File(tempFilesDir, "exporter-files"),
            assetStore = sourceAssets,
            debounceMs = 60_000L,
        )
        val prim = exporter.state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        val _ = exporter.state.updateFaceAppearance(prim.localId) {
            it.copy(textureId = entry.id, repeatU = 3f, repeatV = 2f)
        }

        val pfsOut = ByteArrayOutputStream()
        val exportResult = exporter.exportPfs(pfsOut)
        assertEquals(1, exportResult.primCount)
        assertEquals(1, exportResult.assetCount)

        // Import into a brand new controller + empty StudioLocalAssetStore.
        val targetAssets = newAssetStore(File(tempFilesDir, "dst-assets"))
        val importer = newController(
            filesDir = File(tempFilesDir, "importer-files"),
            assetStore = targetAssets,
            debounceMs = 60_000L,
        )
        val importResult = importer.importPfs(ByteArrayInputStream(pfsOut.toByteArray()))
        assertEquals(1, importResult.project.prims.size)
        assertEquals(1, importResult.project.assets.size)

        val restoredPrim = importer.state.primsSnapshot().single()
        val restoredFace = restoredPrim.textures!!.default
        assertEquals(entry.id, restoredFace.textureId)
        assertEquals(3f, restoredFace.repeatU, 1e-4f)
        assertEquals(2f, restoredFace.repeatV, 1e-4f)
        assertTrue(targetAssets.contains(entry.id))
        assertArrayEquals(expectedPng, targetAssets.readPngBytes(entry.id))
    }

    @Test
    fun storageContributorPreservesPrimaryPfsAndReclaimsTempAndBackups() = runTest {
        val controller = newController(debounceMs = 60_000L)
        val _ = controller.state.createPrim()
        assertNotNull(controller.flushPendingAutosaveNow())
        val _ = controller.state.createPrim()
        assertNotNull(controller.flushPendingAutosaveNow())

        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        store.tempFile.writeBytes(ByteArray(2048) { 0x42 })
        assertTrue(store.projectFile.isFile)
        assertTrue(store.backupFile(1).isFile)
        assertTrue(store.tempFile.isFile)

        val contributor = OfflineBuildStudioController.storageContributor(tempFilesDir) {
            DeviceTierDefaults.STANDARD
        }
        assertEquals(ExternalStorageClearLifecycle.PRESERVED_ON_MANUAL_CLEAR, contributor.clearLifecycle)
        assertTrue(contributor.bytesUsedProvider() > 0L)

        val purge = contributor.reclaimer(Long.MAX_VALUE)
        assertTrue("Expected temp/backup bytes to be reclaimed", purge.bytesFreed > 0L)
        assertFalse("Temp file should be reclaimed", store.tempFile.isFile)
        assertFalse("Backup file should be reclaimed", store.backupFile(1).isFile)
        assertTrue("Primary .pfs file must NEVER be deleted by cache reclamation", store.projectFile.isFile)
    }

    @Test
    fun offlineStudioAutosaveDoesNotCollideWithLocalGridProjectStore() = runTest {
        val studioDir = OfflineBuildStudioController.projectDir(tempFilesDir)
        val localGridDir = LocalGridRuntime.studioProjectDir(tempFilesDir)
        assertFalse(
            "Offline studio autosave directory must be separate from LocalGrid project directory",
            studioDir.canonicalPath == localGridDir.canonicalPath,
        )

        val controller = newController(debounceMs = 60_000L)
        val _ = controller.state.createPrim()
        assertNotNull(controller.flushPendingAutosaveNow())
        assertTrue(OfflineBuildStudioController.studioProjectStore(tempFilesDir).projectFile.isFile)
        assertFalse(LocalGridRuntime.studioProjectStore(tempFilesDir).projectFile.isFile)
    }

    @Test
    fun importPfsKeepsDirtyTrueAndRecordsErrorWhenSaveAtomicFails() = runTest {
        val failingFilesDir = File(tempFilesDir, "failing-import-files").apply { val _ = mkdirs() }
        val projectDirPath = OfflineBuildStudioController.projectDir(failingFilesDir)
        val _ = projectDirPath.parentFile?.mkdirs()
        // Create a regular file at projectDir so StudioProjectStore.saveAtomic() cannot create the directory.
        projectDirPath.writeText("blocker")

        val project = app.linkpoint.core.sim.PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(projectId = "proj-fail-save", projectName = "Blocked Save"),
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 1L,
                    name = "Imported Cube",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
        )
        val bytes = ByteArrayOutputStream().also { app.linkpoint.core.sim.PrimforgeProjectCodec.write(project, it) }.toByteArray()

        val controller = newController(filesDir = failingFilesDir, debounceMs = 60_000L)
        val _ = controller.importPfs(ByteArrayInputStream(bytes))

        assertEquals(1, controller.state.primsSnapshot().size)
        assertNotNull(
            "Failing saveAtomic during importPfs must surface lastErrorMessage",
            controller.persistenceState.value.lastErrorMessage,
        )
        assertEquals(
            "Failing saveAtomic must not record lastAutosaveTimestampMs",
            null,
            controller.persistenceState.value.lastAutosaveTimestampMs,
        )

        // Remove the blocker file and verify dirty remained true so flushPendingAutosaveNow() persists it.
        assertTrue(projectDirPath.delete())
        val flushed = controller.flushPendingAutosaveNow()
        assertNotNull("dirty flag must remain true after failed import save so subsequent flush saves", flushed)
        assertEquals(null, controller.persistenceState.value.lastErrorMessage)
        assertTrue(OfflineBuildStudioController.studioProjectStore(failingFilesDir).projectFile.isFile)
    }

    @Test
    fun autosaveAfterImportPfsRetainsManifestPbrMaterialsMeshesAndSculpts() = runTest {
        val matId = java.util.UUID.fromString("11111111-2222-4333-8444-555555555555")
        val meshId = java.util.UUID.fromString("22222222-3333-4444-8555-666666666666")
        val sculptId = java.util.UUID.fromString("33333333-4444-4555-8666-777777777777")
        val meshBytes = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val sculptBytes = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D)
        val importedProject = app.linkpoint.core.sim.PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(
                projectId = "proj-rich-import",
                projectName = "Imported Cathedral",
            ),
            regionName = "Imported Cathedral",
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 1L,
                    name = "Archway",
                    x = 128f,
                    y = 128f,
                    z = 26f,
                    sx = 2f,
                    sy = 2f,
                    sz = 3f,
                    materialIds = listOf(matId),
                    sculpt = app.linkpoint.core.scene.SculptInfo(assetId = meshId, type = 5),
                ),
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 2L,
                    name = "SculptColumn",
                    x = 132f,
                    y = 128f,
                    z = 26f,
                    sx = 1f,
                    sy = 1f,
                    sz = 3f,
                    sculpt = app.linkpoint.core.scene.SculptInfo(assetId = sculptId, type = 1),
                ),
            ),
            pbrMaterials = mapOf(
                matId to app.linkpoint.core.scene.GltfMaterial(
                    metallicFactor = 0.8f,
                    roughnessFactor = 0.2f,
                ),
            ),
            assets = mapOf(
                meshId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = meshId,
                    extension = "llmesh",
                    bytes = meshBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.MESH,
                ),
                sculptId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = sculptId,
                    extension = "sculpt",
                    bytes = sculptBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.SCULPT,
                ),
            ),
        )
        val pfsBytes = ByteArrayOutputStream().also { app.linkpoint.core.sim.PrimforgeProjectCodec.write(importedProject, it) }.toByteArray()

        val controller = newController(debounceMs = 60_000L)
        val importResult = controller.importPfs(ByteArrayInputStream(pfsBytes))
        val rotatedProjectId = importResult.project.manifest.projectId
        assertNotEquals("proj-rich-import", rotatedProjectId)
        assertNotNull(runCatching { UUID.fromString(rotatedProjectId) }.getOrNull())

        // Mutate the scene and flush autosave.
        val _ = controller.state.createPrim(position = Vec3(130f, 128f, 26f))
        assertNotNull(controller.flushPendingAutosaveNow())

        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        val reloaded = store.openWithRecovery().project
        assertNotNull(reloaded)
        assertEquals(rotatedProjectId, reloaded!!.manifest.projectId)
        assertNotEquals("proj-rich-import", reloaded.manifest.projectId)
        assertEquals("Imported Cathedral", reloaded.manifest.projectName)
        assertEquals(3, reloaded.prims.size)
        assertTrue("Expected pbrMaterials to be retained on autosave", matId in reloaded.pbrMaterials)
        assertArrayEquals(meshBytes, reloaded.assets[meshId]?.bytes)
        assertArrayEquals(sculptBytes, reloaded.assets[sculptId]?.bytes)
    }

    @Test
    fun importPfsAndEnsureLoadedExposeReadOnlyRetainedPbrMaterialsAndNonTextureAssets() = runTest {
        val matId = java.util.UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val meshId = java.util.UUID.fromString("bbbbbbbb-cccc-4ddd-8eee-ffffffffffff")
        val sculptId = java.util.UUID.fromString("cccccccc-dddd-4eee-8fff-111111111111")
        val meshBytes = byteArrayOf(0x11, 0x22, 0x33)
        val sculptBytes = byteArrayOf(0x44, 0x55, 0x66)
        val project = app.linkpoint.core.sim.PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(
                projectId = "proj-lookup",
                projectName = "Lookup Test",
            ),
            regionName = "Lookup Test",
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 1L,
                    name = "MeshPrim",
                    x = 128f,
                    y = 128f,
                    z = 26f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(matId),
                ),
            ),
            pbrMaterials = mapOf(
                matId to app.linkpoint.core.scene.GltfMaterial(
                    metallicFactor = 0.75f,
                    roughnessFactor = 0.25f,
                ),
            ),
            assets = mapOf(
                meshId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = meshId,
                    extension = "llmesh",
                    bytes = meshBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.MESH,
                ),
                sculptId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = sculptId,
                    extension = "sculpt",
                    bytes = sculptBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.SCULPT,
                ),
            ),
        )
        val pfsBytes = ByteArrayOutputStream().also {
            app.linkpoint.core.sim.PrimforgeProjectCodec.write(project, it)
        }.toByteArray()

        val controller1 = newController(debounceMs = 60_000L)
        assertEquals(0, controller1.retainedAssetsVersion.value)
        val _ = controller1.importPfs(ByteArrayInputStream(pfsBytes))

        assertTrue(controller1.retainedAssetsVersion.value > 0)
        assertEquals(0.75f, controller1.retainedPbrMaterial(matId)?.metallicFactor)
        assertEquals(0.75f, controller1.retainedPbrMaterialsSnapshot()[matId]?.metallicFactor)
        assertArrayEquals(meshBytes, controller1.retainedNonTextureAsset(meshId)?.bytes)
        assertArrayEquals(sculptBytes, controller1.retainedNonTextureAsset(sculptId)?.bytes)
        assertTrue(meshId in controller1.retainedNonTextureAssetsSnapshot())
        assertTrue(sculptId in controller1.retainedNonTextureAssetsSnapshot())

        // Fresh controller restores retained metadata on ensureLoaded().
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        assertEquals(0.75f, controller2.retainedPbrMaterial(matId)?.metallicFactor)
        assertArrayEquals(meshBytes, controller2.retainedNonTextureAsset(meshId)?.bytes)
        assertArrayEquals(sculptBytes, controller2.retainedNonTextureAsset(sculptId)?.bytes)
    }

    @Test
    fun editsRecordJournalDeltasBeforeDebouncedFlushAndReplayOnEnsureLoadedAndRecoverFromStore() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        // Create prim 1 and flush to establish a base project.pfs.
        val prim1 = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertNotNull(controller1.flushPendingAutosaveNow())
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertTrue(store.projectFile.isFile)
        assertEquals(0, store.readJournal().entries.size)

        // Make two edits without flushing .pfs (simulating a crash before the 60s debounce fires).
        assertTrue(
            OfflineSceneBuildBackend(controller1.state).editObjectTransform(
                localId = prim1.localId,
                position = Vec3(134f, 128f, 25f),
                rotation = null,
                scale = null,
            ) {},
        )
        val prim2 = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.SPHERE,
            position = Vec3(140f, 130f, 28f),
        )
        // Advance slightly (less than 60s debounce) so async journal append completes while .pfs is untouched.
        advanceTimeBy(10L)
        val journalBeforeCrash = store.readJournal().entries
        assertEquals(2, journalBeforeCrash.size)
        assertEquals(listOf(2L, 3L), journalBeforeCrash.map { it.sequence })

        // Relaunch with a fresh controller: ensureLoaded must replay both journal entries.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val loadedPrims = controller2.state.primsSnapshot().associateBy { it.localId }
        assertEquals(2, loadedPrims.size)
        assertEquals(134f, loadedPrims.getValue(prim1.localId).position.x, 1e-4f)
        assertEquals(140f, loadedPrims.getValue(prim2.localId).position.x, 1e-4f)
        assertTrue(controller2.persistenceState.value.showRecoveryBanner)

        // Explicit recoverFromStore must also replay both entries and return the exact applied count.
        val recovered = controller2.recoverFromStore()
        assertEquals(2, recovered.replayedJournalEntries.size)
        assertEquals(2, recovered.project?.prims?.size)
        val recoveredPrims = controller2.state.primsSnapshot().associateBy { it.localId }
        assertEquals(134f, recoveredPrims.getValue(prim1.localId).position.x, 1e-4f)
        assertEquals(140f, recoveredPrims.getValue(prim2.localId).position.x, 1e-4f)

        // Flushing now persists the replayed scene and clears journal.jsonl.
        assertNotNull(controller2.flushPendingAutosaveNow())
        assertEquals(0, store.readJournal().entries.size)
    }

    @Test
    fun ensureLoadedAndRecoverFromStoreReplayJournalOnlyEditsWithoutBasePfsFile() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        val created = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.CYLINDER,
            position = Vec3(132f, 128f, 26f),
        )
        advanceTimeBy(10L)
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertFalse("No .pfs should exist before debounced flush", store.projectFile.isFile)
        assertEquals(1, store.readJournal().entries.size)

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        assertEquals(1, controller2.state.primsSnapshot().size)
        assertEquals(created.localId, controller2.state.primsSnapshot().single().localId)

        val recovered = controller2.recoverFromStore()
        assertEquals(1, recovered.replayedJournalEntries.size)
        assertEquals(1, recovered.project?.prims?.size)
    }

    @Test
    fun exportImportAutosaveAndRecoverPreserveMetadataMediaScriptsOverridesAndLocalTextures() = runTest {
        val sourceAssets = newAssetStore(File(tempFilesDir, "v2-src-assets"))
        val rgba = ByteArray(4 * 4 * 4) { 0x5A.toByte() }
        val (overrideTexEntry, _) = sourceAssets.register(
            displayName = "PBR Override Albedo",
            width = 4,
            height = 4,
            rgbaBottomUp = rgba,
            hasAlpha = false,
        )
        val expectedPng = sourceAssets.readPngBytes(overrideTexEntry.id)
        assertNotNull(expectedPng)

        val exporterFiles = File(tempFilesDir, "v2-exporter")
        val exporter = newController(
            filesDir = exporterFiles,
            assetStore = sourceAssets,
            debounceMs = 60_000L,
        )
        val prim = exporter.state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val objId = prim.fullId!!
        val media = listOf(
            MediaEntry(homeUrl = "https://example.org/sign", currentUrl = "https://example.org/sign", autoPlay = true),
        )
        exporter.state.scene.updateObjectLocal(prim.localId) { it.copy(mediaEntries = media) }
        val inspect = ObjectInspectInfo(
            objectId = objId,
            baseMask = InventoryPermissions.PERM_ALL,
            ownerMask = InventoryPermissions.PERM_ALL,
            nextOwnerMask = InventoryPermissions.PERM_COPY,
            saleType = 2,
            salePrice = 120,
            name = "Hero Signboard",
            description = "Front entrance sign",
            touchName = "Visit",
            sitName = "Perch",
        )
        val script = TaskInventoryItem(
            itemId = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444"),
            parentId = objId,
            assetId = UUID.fromString("bbbbbbbb-1111-4222-8333-444444444444"),
            name = "SignRotator.lsl",
            description = "Rotates sign",
            assetType = 10,
            invType = 10,
        )
        val override = MaterialOverride(
            baseColor = floatArrayOf(0.9f, 0.8f, 0.7f, 1f),
            metallicFactor = 0.65f,
            roughnessFactor = 0.35f,
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.5f,
            textures = listOf(overrideTexEntry.id),
        )
        exporter.state.setInspectInfoInternal(prim.localId, inspect)
        exporter.state.setTaskInventoryInternal(prim.localId, listOf(script))
        exporter.state.scene.setLocalFaceOverride(prim.localId, 0, override)

        // 1. Export & import into a fresh controller + asset store.
        val pfsOut = ByteArrayOutputStream()
        val exportResult = exporter.exportPfs(pfsOut, projectName = "Signboard Project")
        assertEquals(1, exportResult.primCount)
        assertEquals(1, exportResult.assetCount)

        val importerAssets = newAssetStore(File(tempFilesDir, "v2-dst-assets"))
        val importerFiles = File(tempFilesDir, "v2-importer")
        val importer = newController(
            filesDir = importerFiles,
            assetStore = importerAssets,
            debounceMs = 60_000L,
        )
        val importResult = importer.importPfs(ByteArrayInputStream(pfsOut.toByteArray()))
        assertEquals(
            app.linkpoint.core.sim.PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION,
            importResult.project.manifest.schemaVersion,
        )
        assertTrue(importResult.missingAssetIds.isEmpty())
        assertEquals(inspect, importer.state.inspectInfoFor(prim.localId))
        assertEquals(listOf(script), importer.state.taskInventoryFor(prim.localId))
        assertEquals(media, importer.state.scene.get(prim.localId)?.mediaEntries)
        assertEquals(override, importer.state.scene.overridesFor(prim.localId)?.get(0))
        assertArrayEquals(expectedPng, importerAssets.readPngBytes(overrideTexEntry.id))

        // 2. Autosave & recoverFromStore on a fresh controller pointing at the same store.
        val recoveredAssets = newAssetStore(File(tempFilesDir, "v2-recovered-assets"))
        val recoveredController = newController(
            filesDir = importerFiles,
            assetStore = recoveredAssets,
            debounceMs = 60_000L,
        )
        val recovery = recoveredController.recoverFromStore()
        assertNotNull(recovery.project)
        assertEquals(inspect, recoveredController.state.inspectInfoFor(prim.localId))
        assertEquals(listOf(script), recoveredController.state.taskInventoryFor(prim.localId))
        assertEquals(media, recoveredController.state.scene.get(prim.localId)?.mediaEntries)
        assertEquals(override, recoveredController.state.scene.overridesFor(prim.localId)?.get(0))
        assertArrayEquals(expectedPng, recoveredAssets.readPngBytes(overrideTexEntry.id))

        // 3. Importing a second project with matching localId clears stale metadata and scripts.
        val projectB = app.linkpoint.core.sim.PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(projectName = "Clean Project B"),
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = prim.localId,
                    name = "Prim #${prim.localId}",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
        )
        val projectBBytes = ByteArrayOutputStream().also {
            app.linkpoint.core.sim.PrimforgeProjectCodec.write(projectB, it)
        }.toByteArray()
        val _ = recoveredController.importPfs(ByteArrayInputStream(projectBBytes))
        assertEquals("Object #${prim.localId}", recoveredController.state.inspectInfoFor(prim.localId)?.name)
        assertTrue(recoveredController.state.taskInventoryFor(prim.localId).isEmpty())
        assertEquals(null, recoveredController.state.scene.overridesFor(prim.localId))
    }

    @Test
    fun rezPrimMarksDirtyAndPersistsViaDebouncedAutosave() = runTest {
        val controller1 = newController(debounceMs = 40L)
        controller1.ensureLoaded()
        val backend = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend.rezPrim(PrimPreset.SPHERE) { error(it) })
        val rezzed = controller1.state.primsSnapshot().single()

        advanceTimeBy(100L)
        advanceUntilIdle()
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertTrue("Expected atomic .pfs project file after rezPrim debounce", store.projectFile.isFile)
        assertNotNull(controller1.persistenceState.value.lastAutosaveTimestampMs)

        val controller2 = newController(debounceMs = 40L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot().single()
        assertEquals(rezzed.localId, restored.localId)
        assertEquals(OfflinePrimShapePreset.SPHERE, OfflinePrimShapePreset.fromParams(restored.params))
    }

    @Test
    fun duplicateObjectMarksDirtyAndPersistsOnFlush() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()
        val backend = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend.rezPrim(PrimPreset.BOX) { error(it) })
        val original = controller1.state.primsSnapshot().single()
        assertNotNull(controller1.flushPendingAutosaveNow())

        assertTrue(backend.duplicateObject(original.localId) { error(it) })
        val flushed = controller1.flushPendingAutosaveNow()
        assertNotNull("Expected duplicateObject to mark controller dirty", flushed)
        assertEquals(2, flushed!!.primCount)
        assertTrue(OfflineBuildStudioController.studioProjectStore(tempFilesDir).projectFile.isFile)

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot()
        assertEquals(2, restored.size)
        assertEquals(original.localId, restored[0].localId)
        assertEquals(original.position.x + 0.5f, restored[1].position.x, 1e-4f)
    }

    @Test
    fun commitMutationTabEditMarksDirtyAndPersistsViaDebouncedAutosave() = runTest {
        val controller1 = newController(debounceMs = 40L)
        controller1.ensureLoaded()
        val backend = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend.rezPrim(PrimPreset.CYLINDER) { error(it) })
        val prim = controller1.state.primsSnapshot().single()
        assertNotNull(controller1.flushPendingAutosaveNow())

        val updatedPos = Vec3(142f, 136f, 30f)
        val updatedScale = Vec3(2.25f, 1.75f, 3.0f)
        assertTrue(
            backend.editObjectTransform(
                localId = prim.localId,
                position = updatedPos,
                rotation = null,
                scale = updatedScale,
            ) { error(it) },
        )

        advanceTimeBy(100L)
        advanceUntilIdle()
        assertTrue(OfflineBuildStudioController.studioProjectStore(tempFilesDir).projectFile.isFile)

        val controller2 = newController(debounceMs = 40L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot().single()
        assertEquals(prim.localId, restored.localId)
        assertEquals(updatedPos.x, restored.position.x, 1e-4f)
        assertEquals(updatedPos.y, restored.position.y, 1e-4f)
        assertEquals(updatedPos.z, restored.position.z, 1e-4f)
        assertEquals(updatedScale.x, restored.scale.x, 1e-4f)
        assertEquals(updatedScale.y, restored.scale.y, 1e-4f)
        assertEquals(updatedScale.z, restored.scale.z, 1e-4f)
    }

    @Test
    fun createLinearArrayMarksDirtyAndPersistsOnFlush() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()
        val backend = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend.rezPrim(PrimPreset.BOX) { error(it) })
        val source = controller1.state.primsSnapshot().single()
        assertNotNull(controller1.flushPendingAutosaveNow())

        assertTrue(controller1.state.createLinearArray(copies = 3, step = Vec3(2f, 0f, 0f)))
        val flushed = controller1.flushPendingAutosaveNow()
        assertNotNull("Expected createLinearArray to mark controller dirty", flushed)
        assertEquals(4, flushed!!.primCount)
        assertTrue(OfflineBuildStudioController.studioProjectStore(tempFilesDir).projectFile.isFile)

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot()
        assertEquals(4, restored.size)
        assertEquals(source.position.x, restored[0].position.x, 1e-4f)
        assertEquals(source.position.x + 2f, restored[1].position.x, 1e-4f)
        assertEquals(source.position.x + 4f, restored[2].position.x, 1e-4f)
        assertEquals(source.position.x + 6f, restored[3].position.x, 1e-4f)
    }

    @Test
    fun notifySceneVersionChangedMarksDirtyAndPersistsOnFlush() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        val prim = controller1.state.createPrim(position = Vec3(130f, 128f, 25f))
        assertNotNull(controller1.flushPendingAutosaveNow())

        val updatedPos = Vec3(135f, 129f, 27f)
        controller1.state.scene.updateObjectLocal(prim.localId) { it.copy(position = updatedPos) }
        controller1.state.notifySceneVersionChanged()

        val flushed = controller1.flushPendingAutosaveNow()
        assertNotNull("Expected notifySceneVersionChanged to mark controller dirty", flushed)
        assertEquals(1, flushed!!.primCount)
        assertTrue(OfflineBuildStudioController.studioProjectStore(tempFilesDir).projectFile.isFile)

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()

        val restored = controller2.state.primsSnapshot().single()
        assertEquals(prim.localId, restored.localId)
        assertEquals(updatedPos.x, restored.position.x, 1e-4f)
        assertEquals(updatedPos.y, restored.position.y, 1e-4f)
        assertEquals(updatedPos.z, restored.position.z, 1e-4f)
    }

    @Test
    fun noopCommitMutationReturnsFalseAndLeavesControllerClean() = runTest {
        val controller = newController(debounceMs = 60_000L)
        controller.ensureLoaded()

        val prim = controller.state.createPrim(position = Vec3(128f, 128f, 25f))
        assertNotNull(controller.flushPendingAutosaveNow())

        val mutated = controller.state.commitMutation(
            kind = OfflineSceneEditKind.POSITION,
            affectedLocalIds = listOf(prim.localId),
        ) {
            // Intentional no-op.
        }
        assertFalse("No-op commitMutation must return false", mutated)
        assertNull("No-op commitMutation must not mark controller dirty", controller.flushPendingAutosaveNow())
    }

    @Test
    fun hasUnsavedChangesTracksDirtyAcrossMutationFlushAndRecovery() = runTest {
        val controller = newController(debounceMs = 60_000L)
        controller.ensureLoaded()
        assertFalse(controller.persistenceState.value.hasUnsavedChanges)

        val _ = controller.state.createPrim(position = Vec3(128f, 128f, 25f))
        assertTrue(
            "Creating a prim should mark hasUnsavedChanges true",
            controller.persistenceState.value.hasUnsavedChanges,
        )

        assertNotNull(controller.flushPendingAutosaveNow())
        assertFalse(
            "Flushing autosave should clear hasUnsavedChanges",
            controller.persistenceState.value.hasUnsavedChanges,
        )

        val _ = controller.state.createPrim(position = Vec3(130f, 128f, 25f))
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)

        val currentPrims = controller.state.primsSnapshot()
        val recovery = runCatching { controller.recoverFromStore() }
        assertTrue("Recovery must not discard unsaved edits", recovery.isFailure)
        assertEquals(currentPrims, controller.state.primsSnapshot())
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)
        advanceTimeBy(10L)
        assertEquals(1, controller.projectStore().readJournal().entries.size)
    }

    @Test
    fun recoveryWithEarlySessionEditPreservesHistoricalJournalExactly() = runTest {
        val first = newController(debounceMs = 60_000L)
        first.ensureLoaded()
        val original = first.state.createPrim(position = Vec3(128f, 128f, 25f))
        val _ = first.state.updateFaceAppearance(original.localId) { it.copy(glow = 0.4f) }
        advanceTimeBy(10L)
        val store = first.projectStore()
        val historical = store.readJournal().entries
        assertEquals(listOf(1L, 2L), historical.map { it.sequence })

        // A new controller edits before ensureLoaded runs; the store assigns a monotonic sequence.
        val second = newController(debounceMs = 60_000L)
        val _ = second.state.createPrim(position = Vec3(144f, 128f, 25f))
        advanceTimeBy(10L)
        val before = store.readJournal().entries
        assertEquals(listOf(1L, 2L, 3L), before.map { it.sequence })
        val currentPrims = second.state.primsSnapshot()

        assertTrue(runCatching { second.recoverFromStore() }.isFailure)
        assertEquals(before, store.readJournal().entries)
        assertEquals(currentPrims, second.state.primsSnapshot())
        assertTrue(second.persistenceState.value.hasUnsavedChanges)
    }

    @Test
    fun preInitEditAutosavePrunesPriorSessionJournalEntriesSoStaleEditsNeverReplay() = runTest {
        val first = newController(debounceMs = 60_000L)
        first.ensureLoaded()
        val stalePrim = first.state.createPrim(position = Vec3(120f, 128f, 25f))
        val _ = first.state.updateFaceAppearance(stalePrim.localId) { it.copy(glow = 0.5f) }
        advanceTimeBy(10L)
        val store = first.projectStore()
        assertEquals(listOf(1L, 2L), store.readJournal().entries.map { it.sequence })

        // New controller edits before ensureLoaded() and flushes autosave.
        val second = newController(debounceMs = 60_000L)
        val freshPrim = second.state.createPrim(position = Vec3(150f, 128f, 25f))
        advanceTimeBy(10L)
        assertEquals(listOf(1L, 2L, 3L), store.readJournal().entries.map { it.sequence })

        assertNotNull(second.flushPendingAutosaveNow())
        assertTrue(
            "Autosave after pre-init edit must prune all superseded prior-session journal entries",
            store.readJournal().entries.isEmpty(),
        )

        // Relaunching a third controller must load only the autosaved scene without stale edits.
        val third = newController(debounceMs = 60_000L)
        third.ensureLoaded()
        val loaded = third.state.primsSnapshot()
        assertEquals(1, loaded.size)
        assertEquals(freshPrim.localId, loaded.single().localId)
        assertEquals(150f, loaded.single().position.x, 1e-4f)
    }

    @Test
    fun ensureLoadedReplaysLegacyCollidingSessionJournalInSessionOrder() = runTest {
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        val primV1 = app.linkpoint.core.sim.LocalScenePrim(
            localId = 42L,
            name = "Legacy Prim",
            x = 120f,
            y = 128f,
            z = 25f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
        )
        val primV2 = primV1.copy(x = 130f)
        val primV3 = primV1.copy(x = 155f)

        // Simulate a legacy journal with colliding sequences across sessions: [1L (s1), 2L (s1), 1L (s2)].
        store.appendJournalEntry(
            app.linkpoint.core.sim.StudioJournalEntry(
                sequence = 1L,
                localId = 42L,
                editKind = app.linkpoint.core.sim.StudioProjectStore.JOURNAL_EDIT_KIND_CREATE,
                beforeJson = "",
                afterJson = PrimforgeProjectCodec.encodePrimJson(primV1),
                sessionId = "legacy-session-1",
            ),
        )
        store.appendJournalEntry(
            app.linkpoint.core.sim.StudioJournalEntry(
                sequence = 2L,
                localId = 42L,
                editKind = app.linkpoint.core.sim.StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                beforeJson = PrimforgeProjectCodec.encodePrimJson(primV1),
                afterJson = PrimforgeProjectCodec.encodePrimJson(primV2),
                sessionId = "legacy-session-1",
            ),
        )
        store.appendJournalEntry(
            app.linkpoint.core.sim.StudioJournalEntry(
                sequence = 1L,
                localId = 42L,
                editKind = app.linkpoint.core.sim.StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                beforeJson = PrimforgeProjectCodec.encodePrimJson(primV2),
                afterJson = PrimforgeProjectCodec.encodePrimJson(primV3),
                sessionId = "legacy-session-2",
            ),
        )

        val recovered = newController(debounceMs = 60_000L)
        recovered.ensureLoaded()
        val restored = recovered.state.primsSnapshot().single()
        assertEquals(42L, restored.localId)
        assertEquals(155f, restored.position.x, 1e-4f)
    }

    @Test
    fun legacyMaterialsRoundTripAcrossJournalReplayAutosaveAndPfsExportImport() = runTest {
        val sourceAssets = newAssetStore(File(tempFilesDir, "legacy-src-assets"))
        val normRgba = ByteArray(4 * 4 * 4) { 0x80.toByte() }
        val specRgba = ByteArray(4 * 4 * 4) { 0xC4.toByte() }
        val (normEntry, _) = sourceAssets.register(
            displayName = "Brick Normal",
            width = 4,
            height = 4,
            rgbaBottomUp = normRgba,
            hasAlpha = false,
        )
        val (specEntry, _) = sourceAssets.register(
            displayName = "Brick Specular",
            width = 4,
            height = 4,
            rgbaBottomUp = specRgba,
            hasAlpha = false,
        )
        val expectedNormPng = sourceAssets.readPngBytes(normEntry.id)
        val expectedSpecPng = sourceAssets.readPngBytes(specEntry.id)
        assertNotNull(expectedNormPng)
        assertNotNull(expectedSpecPng)

        val studioFiles = File(tempFilesDir, "legacy-studio-files")
        val controller1 = newController(
            filesDir = studioFiles,
            assetStore = sourceAssets,
            debounceMs = 60_000L,
        )
        controller1.ensureLoaded()
        val backend = OfflineSceneBuildBackend(controller1.state)

        val prim = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertNotNull(controller1.flushPendingAutosaveNow())

        val authoredMaterial = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 135,
            normMap = normEntry.id,
            normTransform = TextureTransform(
                offsetU = 0.25f,
                offsetV = -0.1f,
                scaleU = 2.0f,
                scaleV = 3.0f,
                rotation = 0.5f,
            ),
            specMap = specEntry.id,
            specTransform = TextureTransform(
                offsetU = -0.25f,
                offsetV = 0.15f,
                scaleU = 1.5f,
                scaleV = 2.5f,
                rotation = -0.75f,
            ),
            specColorR = 0.9f,
            specColorG = 0.6f,
            specColorB = 0.3f,
            specColorA = 0.85f,
            specExp = 144,
            envIntensity = 88,
        )
        assertTrue(
            backend.commitLegacyMaterialEdit(
                localId = prim.localId,
                faceIndices = listOf(0, 2),
                material = authoredMaterial,
                onError = { error(it) },
            ),
        )

        // 1. Crash recovery before debounced autosave fires replays the legacy material journal delta.
        advanceTimeBy(10L)
        val store = OfflineBuildStudioController.studioProjectStore(studioFiles)
        val journalEntries = store.readJournal().entries
        assertEquals(1, journalEntries.size)
        assertEquals(app.linkpoint.core.sim.StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE, journalEntries.single().editKind)

        val crashRecoveredController = newController(
            filesDir = studioFiles,
            assetStore = sourceAssets,
            debounceMs = 60_000L,
        )
        crashRecoveredController.ensureLoaded()
        assertEquals(
            mapOf(0 to authoredMaterial, 2 to authoredMaterial),
            crashRecoveredController.state.scene.localLegacyMaterialsFor(prim.localId),
        )

        // 2. Flushing autosave persists schema v3 .pfs and reloads cleanly on a fresh controller.
        assertNotNull(crashRecoveredController.flushPendingAutosaveNow())
        assertEquals(0, store.readJournal().entries.size)

        val reloadedAssets = newAssetStore(File(tempFilesDir, "legacy-reloaded-assets"))
        val autosaveReloadedController = newController(
            filesDir = studioFiles,
            assetStore = reloadedAssets,
            debounceMs = 60_000L,
        )
        autosaveReloadedController.ensureLoaded()
        assertEquals(
            mapOf(0 to authoredMaterial, 2 to authoredMaterial),
            autosaveReloadedController.state.scene.localLegacyMaterialsFor(prim.localId),
        )
        assertArrayEquals(expectedNormPng, reloadedAssets.readPngBytes(normEntry.id))
        assertArrayEquals(expectedSpecPng, reloadedAssets.readPngBytes(specEntry.id))

        // 3. Exporting .pfs and importing into a brand-new controller preserves legacy materials and bundled maps.
        val pfsOut = ByteArrayOutputStream()
        val exportResult = autosaveReloadedController.exportPfs(pfsOut)
        assertEquals(1, exportResult.primCount)
        assertEquals(2, exportResult.assetCount)

        val importedAssets = newAssetStore(File(tempFilesDir, "legacy-imported-assets"))
        val importer = newController(
            filesDir = File(tempFilesDir, "legacy-importer-files"),
            assetStore = importedAssets,
            debounceMs = 60_000L,
        )
        val importResult = importer.importPfs(ByteArrayInputStream(pfsOut.toByteArray()))
        assertTrue(importResult.missingAssetIds.isEmpty())
        assertEquals(
            mapOf(0 to authoredMaterial, 2 to authoredMaterial),
            importer.state.scene.localLegacyMaterialsFor(prim.localId),
        )
        assertArrayEquals(expectedNormPng, importedAssets.readPngBytes(normEntry.id))
        assertArrayEquals(expectedSpecPng, importedAssets.readPngBytes(specEntry.id))
    }

    @Test
    fun snapshotExportAndFlushConfinePrimCaptureToMainDispatcherAndKeepIoOnIoDispatcher() = runBlocking {
        val mainThreadName = "offline-studio-test-main"
        val ioThreadName = "offline-studio-test-io"
        val rawMainDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, mainThreadName).apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val rawIoDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, ioThreadName).apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val mainDispatchCount = AtomicInteger(0)
        val onMainDispatch = AtomicReference<(() -> Unit)?>(null)
        val trackingMainDispatcher = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = mainDispatchCount.incrementAndGet()
                onMainDispatch.get()?.invoke()
                rawMainDispatcher.dispatch(context, block)
            }
        }
        val controllerScope = CoroutineScope(SupervisorJob() + rawIoDispatcher)
        try {
            val controller = OfflineBuildStudioController(
                filesDir = tempFilesDir,
                studioLocalAssetStore = newAssetStore(),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = controllerScope,
                ioDispatcher = rawIoDispatcher,
                mainDispatcher = trackingMainDispatcher,
                autosaveDebounceMs = 60_000L,
            )
            controller.ensureLoaded()

            val prim = withContext(trackingMainDispatcher) {
                val created = controller.state.createPrim(position = Vec3(128f, 128f, 25f))
                val objId = created.fullId!!
                val _ = controller.state.commitMutation(
                    kind = OfflineSceneEditKind.METADATA,
                    affectedLocalIds = listOf(created.localId),
                ) {
                    controller.state.setInspectInfoInternal(
                        created.localId,
                        ObjectInspectInfo(
                            objectId = objId,
                            baseMask = InventoryPermissions.PERM_ALL,
                            ownerMask = InventoryPermissions.PERM_ALL,
                            nextOwnerMask = InventoryPermissions.PERM_COPY,
                            name = "Prim-${created.localId}-v1",
                            description = "v1",
                        ),
                    )
                    controller.state.setTaskInventoryInternal(
                        created.localId,
                        listOf(
                            TaskInventoryItem(
                                itemId = UUID(created.localId, 1L),
                                parentId = objId,
                                assetId = UUID(created.localId, 101L),
                                name = "Script-${created.localId}-v1",
                                description = "v1",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    )
                }
                created
            }

            // 1. snapshotProject() must wait for mainDispatcher before reading OfflineBuildStudioState.
            val mainBusy = CountDownLatch(1)
            val releaseMain = CountDownLatch(1)
            val snapshotDispatchedToMain = CountDownLatch(1)
            val mainEditJob = launch(trackingMainDispatcher) {
                mainBusy.countDown()
                assertTrue("Timed out waiting to release main dispatcher", releaseMain.await(5, TimeUnit.SECONDS))
                val objId = prim.fullId!!
                val _ = controller.state.commitMutation(
                    kind = OfflineSceneEditKind.METADATA,
                    affectedLocalIds = listOf(prim.localId),
                ) {
                    controller.state.setInspectInfoInternal(
                        prim.localId,
                        ObjectInspectInfo(
                            objectId = objId,
                            baseMask = InventoryPermissions.PERM_ALL,
                            ownerMask = InventoryPermissions.PERM_ALL,
                            nextOwnerMask = InventoryPermissions.PERM_COPY,
                            name = "Prim-${prim.localId}-v2",
                            description = "v2",
                        ),
                    )
                    controller.state.setTaskInventoryInternal(
                        prim.localId,
                        listOf(
                            TaskInventoryItem(
                                itemId = UUID(prim.localId, 2L),
                                parentId = objId,
                                assetId = UUID(prim.localId, 102L),
                                name = "Script-${prim.localId}-v2",
                                description = "v2",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    )
                }
            }
            assertTrue("Timed out waiting for main dispatcher to enter edit", mainBusy.await(5, TimeUnit.SECONDS))
            onMainDispatch.set { snapshotDispatchedToMain.countDown() }
            val snapshotDeferred = async(rawIoDispatcher) {
                controller.snapshotProject(projectName = "Main Confined Snapshot")
            }
            assertTrue(
                "Expected snapshotProject() to dispatch prim capture to mainDispatcher",
                snapshotDispatchedToMain.await(5, TimeUnit.SECONDS),
            )
            assertFalse(
                "snapshotProject() must not complete while mainDispatcher is still mutating state",
                snapshotDeferred.isCompleted,
            )
            onMainDispatch.set(null)
            releaseMain.countDown()
            mainEditJob.join()
            val snapshot = snapshotDeferred.await()
            val snappedPrim = snapshot.prims.single()
            assertEquals("Prim-${prim.localId}-v2", snappedPrim.name)
            assertEquals(listOf("Script-${prim.localId}-v2"), snappedPrim.taskInventory.map { it.name })

            // 2. exportPfs() must capture prims on mainDispatcher and serialize bytes on ioDispatcher.
            val writeThreads = ConcurrentHashMap.newKeySet<String>()
            val backingBytes = ByteArrayOutputStream()
            val recordingOut = object : OutputStream() {
                override fun write(b: Int) {
                    val _ = writeThreads.add(Thread.currentThread().name)
                    backingBytes.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    val _ = writeThreads.add(Thread.currentThread().name)
                    backingBytes.write(b, off, len)
                }
            }
            mainDispatchCount.set(0)
            val exportResult = controller.exportPfs(recordingOut, projectName = "Export Confined")
            assertEquals(1, exportResult.primCount)
            assertTrue(
                "Expected exportPfs() to dispatch prim capture to mainDispatcher",
                mainDispatchCount.get() >= 1,
            )
            assertTrue("Expected exportPfs() to write archive bytes", writeThreads.isNotEmpty())
            assertTrue(
                "Expected exportPfs() serialization to run on ioDispatcher, saw $writeThreads",
                writeThreads.all { it.startsWith(ioThreadName) },
            )
            val decodedExport = PrimforgeProjectCodec.read(ByteArrayInputStream(backingBytes.toByteArray())).project
            assertEquals("Prim-${prim.localId}-v2", decodedExport.prims.single().name)

            // 3. flushPendingAutosaveNow() must dispatch prim capture to mainDispatcher and persist on ioDispatcher.
            withContext(trackingMainDispatcher) {
                assertTrue(
                    OfflineSceneBuildBackend(controller.state).editObjectTransform(
                        localId = prim.localId,
                        position = Vec3(135f, 129f, 27f),
                        rotation = null,
                        scale = null,
                    ) {},
                )
            }
            mainDispatchCount.set(0)
            val flushed = controller.flushPendingAutosaveNow()
            assertNotNull("Expected flushPendingAutosaveNow() to save pending edits", flushed)
            assertTrue(
                "Expected flushPendingAutosaveNow() to dispatch prim capture to mainDispatcher",
                mainDispatchCount.get() >= 1,
            )
            val persisted = OfflineBuildStudioController.studioProjectStore(tempFilesDir).openWithRecovery().project
            assertNotNull(persisted)
            assertEquals(135f, persisted!!.prims.single().x, 1e-4f)
            assertEquals("Prim-${prim.localId}-v2", persisted.prims.single().name)
        } finally {
            controllerScope.cancel()
            rawMainDispatcher.close()
            rawIoDispatcher.close()
        }
    }

    @Test
    fun concurrentMainThreadEditsAndIoSnapshotsNeverThrowOrProduceTornState() = runBlocking {
        val rawMainDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "offline-studio-stress-main").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val rawIoDispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "offline-studio-stress-io").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        val controllerScope = CoroutineScope(SupervisorJob() + rawIoDispatcher)
        try {
            val controller = OfflineBuildStudioController(
                filesDir = tempFilesDir,
                studioLocalAssetStore = newAssetStore(),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = controllerScope,
                ioDispatcher = rawIoDispatcher,
                mainDispatcher = rawMainDispatcher,
                autosaveDebounceMs = 60_000L,
            )
            controller.ensureLoaded()

            fun setPairedMetadata(localId: Long, fullId: UUID, version: Int) {
                val _ = controller.state.commitMutation(
                    kind = OfflineSceneEditKind.METADATA,
                    affectedLocalIds = listOf(localId),
                ) {
                    controller.state.setInspectInfoInternal(
                        localId,
                        ObjectInspectInfo(
                            objectId = fullId,
                            baseMask = InventoryPermissions.PERM_ALL,
                            ownerMask = InventoryPermissions.PERM_ALL,
                            nextOwnerMask = InventoryPermissions.PERM_COPY,
                            name = "Prim-$localId-v$version",
                            description = "version-$version",
                        ),
                    )
                    controller.state.setTaskInventoryInternal(
                        localId,
                        listOf(
                            TaskInventoryItem(
                                itemId = UUID(localId, version.toLong()),
                                parentId = fullId,
                                assetId = UUID(localId, 1_000L + version),
                                name = "Script-$localId-v$version",
                                description = "version-$version",
                                assetType = 10,
                                invType = 10,
                            ),
                        ),
                    )
                }
            }

            fun assertProjectNotTorn(project: PrimforgeProject) {
                val seenIds = HashSet<Long>(project.prims.size)
                for (prim in project.prims) {
                    assertTrue("Duplicate localId ${prim.localId} in snapshot", seenIds.add(prim.localId))
                    if (prim.name.startsWith("Prim-${prim.localId}-v")) {
                        val versionSuffix = prim.name.removePrefix("Prim-${prim.localId}-v")
                        assertEquals(
                            "Torn snapshot: inspect metadata and task inventory version mismatch for prim ${prim.localId}",
                            listOf("Script-${prim.localId}-v$versionSuffix"),
                            prim.taskInventory.map { it.name },
                        )
                    }
                }
            }

            withContext(rawMainDispatcher) {
                repeat(3) { idx ->
                    val created = controller.state.createPrim(position = Vec3(128f + idx, 128f, 25f))
                    setPairedMetadata(created.localId, created.fullId!!, version = 0)
                }
            }

            val editingActive = AtomicBoolean(true)
            val snapshotsTaken = AtomicInteger(0)
            val exportsTaken = AtomicInteger(0)
            val flushesAttempted = AtomicInteger(0)

            val editorJob = launch(rawMainDispatcher) {
                try {
                    for (step in 1..40) {
                        val created = controller.state.createPrim(
                            preset = OfflinePrimShapePreset.entries[step % OfflinePrimShapePreset.entries.size],
                            position = Vec3(128f + (step % 10), 128f + (step / 10), 25f),
                        )
                        setPairedMetadata(created.localId, created.fullId!!, version = step)

                        val existing = controller.state.primsSnapshot().firstOrNull()
                        if (existing != null) {
                            setPairedMetadata(existing.localId, existing.fullId!!, version = step)
                        }

                        if (step % 4 == 0 && controller.state.primsSnapshot().size > 2) {
                            val victim = controller.state.primsSnapshot().last()
                            controller.state.selectPrim(victim.localId)
                            val _ = controller.state.deleteSelectedPrims()
                        }

                        if (step % 5 == 0) {
                            val _ = controller.state.undo()
                            val _ = controller.state.redo()
                        }
                    }
                } finally {
                    editingActive.set(false)
                }
            }

            val ioJob = launch(rawIoDispatcher) {
                while (editingActive.get() || snapshotsTaken.get() < 3) {
                    val snapshot = controller.snapshotProject("Concurrent Snapshot")
                    assertProjectNotTorn(snapshot)
                    val _ = snapshotsTaken.incrementAndGet()

                    val out = ByteArrayOutputStream()
                    val _ = controller.exportPfs(out, projectName = "Concurrent Export")
                    val decoded = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray())).project
                    assertProjectNotTorn(decoded)
                    val _ = exportsTaken.incrementAndGet()

                    val _ = controller.flushPendingAutosaveNow()
                    val _ = flushesAttempted.incrementAndGet()
                }
            }

            editorJob.join()
            ioJob.join()

            assertTrue("Expected at least 3 concurrent snapshots", snapshotsTaken.get() >= 3)
            assertTrue("Expected at least 3 concurrent exports", exportsTaken.get() >= 3)
            assertTrue("Expected at least 3 concurrent flushes", flushesAttempted.get() >= 3)

            // Final flush after all edits must persist the exact final main-thread state.
            val _ = controller.flushPendingAutosaveNow()
            val expectedPrims = withContext(rawMainDispatcher) { controller.state.buildLocalScenePrims() }
            val persisted = OfflineBuildStudioController.studioProjectStore(tempFilesDir).openWithRecovery().project
            assertNotNull("Expected persisted .pfs after concurrent session", persisted)
            assertProjectNotTorn(persisted!!)
            assertEquals(expectedPrims, persisted.prims)
        } finally {
            controllerScope.cancel()
            rawMainDispatcher.close()
            rawIoDispatcher.close()
        }
    }

    @Test
    fun confirmedRecoveryDiscardsActiveSessionEditsAndRestoresSavedProject() = runTest {
        val controller = newController(debounceMs = 60_000L)
        controller.ensureLoaded()

        val savedPrim = controller.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertNotNull(controller.flushPendingAutosaveNow())
        assertFalse(controller.persistenceState.value.hasUnsavedChanges)

        // Make unwanted edits in the active session without flushing .pfs.
        val unwantedPrim = controller.state.createPrim(
            preset = OfflinePrimShapePreset.SPHERE,
            position = Vec3(140f, 128f, 26f),
        )
        advanceTimeBy(10L)
        assertEquals(2, controller.state.primsSnapshot().size)
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)
        val store = controller.projectStore()
        assertEquals(1, store.readJournal().entries.size)
        assertNotNull(store.readJournal().entries.single().sessionId)

        // Default unconfirmed recovery remains fail-closed.
        assertTrue(runCatching { controller.recoverFromStore() }.isFailure)
        assertEquals(setOf(savedPrim.localId, unwantedPrim.localId), controller.state.primsSnapshot().map { it.localId }.toSet())
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)
        assertEquals(1, store.readJournal().entries.size)

        // Confirmed recovery discards active session edits, prunes current-session journal, and restores saved .pfs.
        val recovered = controller.recoverFromStore(discardSessionEdits = true)
        assertEquals(1, recovered.project?.prims?.size)
        assertEquals(0, recovered.replayedJournalEntries.size)
        assertEquals(listOf(savedPrim.localId), controller.state.primsSnapshot().map { it.localId })
        assertTrue(store.readJournal().entries.isEmpty())
        assertFalse(controller.persistenceState.value.hasUnsavedChanges)
        assertFalse(controller.persistenceState.value.isWorking)
        assertNull(controller.persistenceState.value.lastErrorMessage)
        assertTrue(store.projectFile.isFile)

        // Subsequent unconfirmed recovery succeeds cleanly because session edit tracking was reset.
        val secondRecovery = controller.recoverFromStore()
        assertEquals(listOf(savedPrim.localId), secondRecovery.project?.prims?.map { it.localId })
        assertFalse(controller.persistenceState.value.hasUnsavedChanges)
    }

    @Test
    fun confirmedRecoveryPrunesCurrentSessionJournalWhileReplayingPreSessionEntries() = runTest {
        val first = newController(debounceMs = 60_000L)
        first.ensureLoaded()
        val savedPrim = first.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(120f, 120f, 25f),
        )
        assertNotNull(first.flushPendingAutosaveNow())

        // Pre-session crash-recovery edit persisted only to journal.jsonl.
        val preSessionPrim = first.state.createPrim(
            preset = OfflinePrimShapePreset.CYLINDER,
            position = Vec3(126f, 120f, 25f),
        )
        advanceTimeBy(10L)
        val store = first.projectStore()
        val preSessionEntries = store.readJournal().entries
        assertEquals(1, preSessionEntries.size)
        val preSessionId = preSessionEntries.single().sessionId
        assertNotNull(preSessionId)

        // New controller makes an active-session edit before recovering.
        val second = newController(debounceMs = 50L)
        val unwantedPrim = second.state.createPrim(
            preset = OfflinePrimShapePreset.SPHERE,
            position = Vec3(150f, 128f, 28f),
        )
        advanceTimeBy(10L)
        assertEquals(2, store.readJournal().entries.size)

        // Default recovery fails closed and preserves both journal entries.
        assertTrue(runCatching { second.recoverFromStore() }.isFailure)
        assertEquals(2, store.readJournal().entries.size)

        // Confirmed recovery discards only current-session entries and replays the pre-session entry.
        val recovered = second.recoverFromStore(discardSessionEdits = true)
        assertEquals(1, recovered.replayedJournalEntries.size)
        assertEquals(preSessionId, recovered.replayedJournalEntries.single().sessionId)
        assertEquals(
            setOf(savedPrim.localId, preSessionPrim.localId),
            second.state.primsSnapshot().map { it.localId }.toSet(),
        )
        assertFalse(
            second.state.primsSnapshot().any {
                it.position == unwantedPrim.position && it.params == unwantedPrim.params
            },
        )
        assertEquals(preSessionEntries, store.readJournal().entries)
        assertTrue(
            "Replaying pre-session journal entries must publish hasUnsavedChanges = true",
            second.persistenceState.value.hasUnsavedChanges,
        )

        // Scheduled debounced autosave flushes the replayed pre-session state to .pfs and clears journal.
        advanceTimeBy(100L)
        assertTrue(store.readJournal().entries.isEmpty())
        assertFalse(second.persistenceState.value.hasUnsavedChanges)
        assertEquals(
            setOf(savedPrim.localId, preSessionPrim.localId),
            store.openWithRecovery().project!!.prims.map { it.localId }.toSet(),
        )
    }

    @Test
    fun journalReplayInEnsureLoadedAndRecoverSyncsHasUnsavedChangesAndAutosaves() = runTest {
        val writer = newController(debounceMs = 60_000L)
        writer.ensureLoaded()
        val basePrim = writer.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertNotNull(writer.flushPendingAutosaveNow())

        // Leave an uncommitted journal entry on disk.
        val journaledPrim = writer.state.createPrim(
            preset = OfflinePrimShapePreset.SPHERE,
            position = Vec3(136f, 128f, 26f),
        )
        advanceTimeBy(10L)
        val store = writer.projectStore()
        assertEquals(1, store.readJournal().entries.size)

        // 1. ensureLoaded() replays the journal, publishes hasUnsavedChanges = true, and autosaves.
        val startupController = newController(debounceMs = 50L)
        startupController.ensureLoaded()
        assertEquals(
            setOf(basePrim.localId, journaledPrim.localId),
            startupController.state.primsSnapshot().map { it.localId }.toSet(),
        )
        assertTrue(
            "ensureLoaded() journal replay must publish hasUnsavedChanges = true",
            startupController.persistenceState.value.hasUnsavedChanges,
        )
        advanceTimeBy(100L)
        assertFalse(
            "Debounced autosave after ensureLoaded() replay must clear hasUnsavedChanges",
            startupController.persistenceState.value.hasUnsavedChanges,
        )
        assertTrue(store.readJournal().entries.isEmpty())
        assertEquals(
            setOf(basePrim.localId, journaledPrim.localId),
            store.openWithRecovery().project!!.prims.map { it.localId }.toSet(),
        )

        // 2. recoverFromStore() replaying a new uncommitted journal entry also publishes hasUnsavedChanges = true and autosaves.
        val secondWriter = newController(debounceMs = 60_000L)
        secondWriter.ensureLoaded()
        val secondJournaledPrim = secondWriter.state.createPrim(
            preset = OfflinePrimShapePreset.CYLINDER,
            position = Vec3(142f, 128f, 27f),
        )
        advanceTimeBy(10L)
        assertEquals(1, store.readJournal().entries.size)

        val recoverController = newController(debounceMs = 50L)
        val recovered = recoverController.recoverFromStore()
        assertEquals(1, recovered.replayedJournalEntries.size)
        assertTrue(
            "recoverFromStore() journal replay must publish hasUnsavedChanges = true",
            recoverController.persistenceState.value.hasUnsavedChanges,
        )
        advanceTimeBy(100L)
        assertFalse(
            "Debounced autosave after recoverFromStore() replay must clear hasUnsavedChanges",
            recoverController.persistenceState.value.hasUnsavedChanges,
        )
        assertTrue(store.readJournal().entries.isEmpty())
        assertEquals(
            setOf(basePrim.localId, journaledPrim.localId, secondJournaledPrim.localId),
            store.openWithRecovery().project!!.prims.map { it.localId }.toSet(),
        )
    }

    @Test
    fun standardUuidAndSyntheticNonPngTexturesSurviveImportAutosaveReloadAndExport() = runTest {
        val standardJ2kId = UUID.fromString("12345678-1111-4222-8333-444444444444")
        val syntheticLocalJ2kId = app.linkpoint.core.image.LocalTextureRegistry.generateSyntheticUuid(1L, 1_700_000_000_000L)
        val standardJ2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20)
        val syntheticJ2kBytes = byteArrayOf(0xFF.toByte(), 0x4F, 0xFF.toByte(), 0x51, 0x00, 0x2F)

        val sourceProject = PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(
                projectId = "j2k-retention",
                projectName = "J2K Texture Retention",
            ),
            regionName = "J2K Texture Retention",
            prims = listOf(
                app.linkpoint.core.sim.LocalScenePrim(
                    localId = 10L,
                    name = "Textured Wall",
                    x = 128f,
                    y = 128f,
                    z = 26f,
                    sx = 4f,
                    sy = 0.5f,
                    sz = 3f,
                    textures = app.linkpoint.core.scene.TextureEntry(
                        default = FaceAppearance(
                            textureId = standardJ2kId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = mapOf(
                            1 to FaceAppearance(
                                textureId = syntheticLocalJ2kId,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0f,
                            ),
                        ),
                    ),
                ),
            ),
            assets = mapOf(
                standardJ2kId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = standardJ2kId,
                    extension = "j2k",
                    bytes = standardJ2kBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
                syntheticLocalJ2kId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = syntheticLocalJ2kId,
                    extension = "j2k",
                    bytes = syntheticJ2kBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
            ),
        )
        val initialArchive = ByteArrayOutputStream().also {
            val _ = PrimforgeProjectCodec.write(sourceProject, it)
        }.toByteArray()

        val controller1 = newController(debounceMs = 60_000L)
        val _ = controller1.importPfs(ByteArrayInputStream(initialArchive))
        // retainedNonTextureAssetsSnapshot continues to expose only non-texture assets.
        assertFalse(standardJ2kId in controller1.retainedNonTextureAssetsSnapshot())
        assertFalse(syntheticLocalJ2kId in controller1.retainedNonTextureAssetsSnapshot())

        // Mutate the prim and flush autosave so buildProjectSnapshot runs.
        assertTrue(
            OfflineSceneBuildBackend(controller1.state).editObjectTransform(
                localId = 10L,
                position = Vec3(130f, 128f, 26f),
                rotation = null,
                scale = null,
            ) {},
        )
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Reload in a fresh controller and verify both J2K textures survived autosave and export.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val exportedOut = ByteArrayOutputStream()
        val _ = controller2.exportPfs(exportedOut)
        val reimported = PrimforgeProjectCodec.read(ByteArrayInputStream(exportedOut.toByteArray())).project

        assertEquals("j2k", reimported.assets[standardJ2kId]?.extension)
        assertArrayEquals(standardJ2kBytes, reimported.assets[standardJ2kId]?.bytes)
        assertEquals("j2k", reimported.assets[syntheticLocalJ2kId]?.extension)
        assertArrayEquals(syntheticJ2kBytes, reimported.assets[syntheticLocalJ2kId]?.bytes)
    }

    @Test
    fun primDeletionPrunesUnreferencedAssetsAndInSessionUndoRestoresThemOnNextAutosave() = runTest {
        val keptTexId = UUID.fromString("22222222-1111-4222-8333-000000000001")
        val deletedTexId = UUID.fromString("22222222-1111-4222-8333-000000000002")
        val deletedMeshId = UUID.fromString("22222222-1111-4222-8333-000000000003")
        val deletedMatId = UUID.fromString("22222222-1111-4222-8333-000000000004")
        val deletedPbrTexId = UUID.fromString("22222222-1111-4222-8333-000000000005")

        val keptTexBytes = byteArrayOf(0x01, 0x02, 0x03)
        val deletedTexBytes = byteArrayOf(0x04, 0x05, 0x06)
        val deletedMeshBytes = byteArrayOf(0x07, 0x08, 0x09)
        val deletedPbrTexBytes = byteArrayOf(0x0A, 0x0B, 0x0C)

        val keptPrim = app.linkpoint.core.sim.LocalScenePrim(
            localId = 100L,
            name = "KeptPrim",
            x = 128f,
            y = 128f,
            z = 26f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = app.linkpoint.core.scene.TextureEntry(
                default = FaceAppearance(
                    textureId = keptTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val deletedPrim = app.linkpoint.core.sim.LocalScenePrim(
            localId = 200L,
            name = "DeletedPrim",
            x = 132f,
            y = 128f,
            z = 26f,
            sx = 1f,
            sy = 1f,
            sz = 1f,
            textures = app.linkpoint.core.scene.TextureEntry(
                default = FaceAppearance(
                    textureId = deletedTexId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(deletedMatId),
            sculpt = app.linkpoint.core.scene.SculptInfo(assetId = deletedMeshId, type = 5),
        )
        val sourceProject = PrimforgeProject(
            manifest = app.linkpoint.core.sim.PfsManifest(
                projectId = "prune-undo",
                projectName = "Prune and Undo",
            ),
            regionName = "Prune and Undo",
            prims = listOf(keptPrim, deletedPrim),
            pbrMaterials = mapOf(
                deletedMatId to app.linkpoint.core.scene.GltfMaterial(
                    metallicFactor = 0.6f,
                    textures = mapOf(app.linkpoint.core.scene.TextureSlot.BASE_COLOR to deletedPbrTexId),
                ),
            ),
            assets = mapOf(
                keptTexId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = keptTexId,
                    extension = "j2k",
                    bytes = keptTexBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
                deletedTexId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = deletedTexId,
                    extension = "j2k",
                    bytes = deletedTexBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
                deletedMeshId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = deletedMeshId,
                    extension = "llmesh",
                    bytes = deletedMeshBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.MESH,
                ),
                deletedPbrTexId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = deletedPbrTexId,
                    extension = "j2k",
                    bytes = deletedPbrTexBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
            ),
        )
        val archiveBytes = ByteArrayOutputStream().also {
            val _ = PrimforgeProjectCodec.write(sourceProject, it)
        }.toByteArray()

        val controller = newController(debounceMs = 60_000L)
        val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))

        // Delete deletedPrim and flush autosave -> unreferenced assets and PBR material must be pruned.
        controller.state.selectPrim(deletedPrim.localId)
        assertEquals(1, controller.state.deleteSelectedPrims())
        assertNotNull(controller.flushPendingAutosaveNow())

        val prunedAutosave = controller.projectStore().openWithRecovery().project!!
        assertEquals(listOf(keptPrim.localId), prunedAutosave.prims.map { it.localId })
        assertArrayEquals(keptTexBytes, prunedAutosave.assets[keptTexId]?.bytes)
        assertFalse(deletedTexId in prunedAutosave.assets)
        assertFalse(deletedMeshId in prunedAutosave.assets)
        assertFalse(deletedMatId in prunedAutosave.assets)
        assertFalse(deletedMatId in prunedAutosave.pbrMaterials)
        assertFalse(deletedPbrTexId in prunedAutosave.assets)

        // In-session undo restores deletedPrim and re-includes its retained assets on the next autosave.
        assertNotNull(controller.state.undo())
        assertNotNull(controller.flushPendingAutosaveNow())

        val restoredAutosave = controller.projectStore().openWithRecovery().project!!
        assertEquals(setOf(keptPrim.localId, deletedPrim.localId), restoredAutosave.prims.map { it.localId }.toSet())
        assertArrayEquals(keptTexBytes, restoredAutosave.assets[keptTexId]?.bytes)
        assertArrayEquals(deletedTexBytes, restoredAutosave.assets[deletedTexId]?.bytes)
        assertArrayEquals(deletedMeshBytes, restoredAutosave.assets[deletedMeshId]?.bytes)
        assertArrayEquals(deletedPbrTexBytes, restoredAutosave.assets[deletedPbrTexId]?.bytes)
        assertEquals(0.6f, restoredAutosave.pbrMaterials[deletedMatId]?.metallicFactor ?: -1f, 1e-4f)
    }

    @Test
    fun pfsRoundTripPreservesLinkOrderBarePrimNamesAndWorkspaceSettings() = runTest {
        val rootId = 5001L
        val childFirstId = 5002L
        val childSecondId = 5003L
        val customWorkspace = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(
                frame = BuildCoordinateFrame.REFERENCE,
                snapEnabled = true,
                gridUnitMeters = 0.25f,
                snapToSubUnits = true,
                rotationStepDegrees = 30f,
                decimalPrecision = 4,
                stretchBothSides = false,
                stretchTextures = true,
                selectOwnedOnly = true,
                selectMovableOnly = false,
                limitSelectDistance = false,
                maxSelectDistanceMeters = 96f,
            ),
            targetParcelBudget = 1200,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = false,
        )
        val sourceProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Linkset Roundtrip"),
            regionName = "Linkset Roundtrip",
            prims = listOf(
                LocalScenePrim(
                    localId = rootId,
                    name = "Archway Root",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 2f,
                    sz = 1f,
                    fullId = UUID(0L, rootId),
                    parentId = 0L,
                    linkOrder = 0,
                    inspectInfo = null,
                ),
                LocalScenePrim(
                    localId = childFirstId,
                    name = "Left Pillar",
                    x = -1f,
                    y = 0f,
                    z = 1.5f,
                    sx = 0.5f,
                    sy = 0.5f,
                    sz = 3f,
                    fullId = UUID(0L, childFirstId),
                    parentId = rootId,
                    linkOrder = 4,
                    inspectInfo = null,
                ),
                LocalScenePrim(
                    localId = childSecondId,
                    name = "Keystone",
                    x = 0f,
                    y = 0f,
                    z = 3f,
                    sx = 1f,
                    sy = 0.6f,
                    sz = 0.6f,
                    fullId = UUID(0L, childSecondId),
                    parentId = rootId,
                    linkOrder = 2,
                    inspectInfo = null,
                ),
            ),
            workspaceSettings = customWorkspace,
        )
        val inputBytes = ByteArrayOutputStream().also {
            val _ = PrimforgeProjectCodec.write(sourceProject, it)
        }.toByteArray()

        val controller = newController(debounceMs = 60_000L)
        val _ = controller.importPfs(ByteArrayInputStream(inputBytes))

        // Verify restored state has bare prim names and workspace settings.
        assertEquals("Archway Root", controller.state.inspectInfoFor(rootId)?.name)
        assertEquals("Left Pillar", controller.state.inspectInfoFor(childFirstId)?.name)
        assertEquals("Keystone", controller.state.inspectInfoFor(childSecondId)?.name)
        assertEquals(customWorkspace, controller.state.snapshotWorkspaceSettings())

        // Export and verify linkOrder, bare prim names (null inspectInfo), and workspaceSettings survive verbatim.
        val exportedBytes = ByteArrayOutputStream().also {
            val _ = controller.exportPfs(it)
        }.toByteArray()
        val reimported = PrimforgeProjectCodec.read(ByteArrayInputStream(exportedBytes)).project
        val primsById = reimported.prims.associateBy { it.localId }
        assertEquals("Archway Root", primsById.getValue(rootId).name)
        assertEquals(0, primsById.getValue(rootId).linkOrder)
        assertEquals(null, primsById.getValue(rootId).inspectInfo)
        assertEquals("Left Pillar", primsById.getValue(childFirstId).name)
        assertEquals(4, primsById.getValue(childFirstId).linkOrder)
        assertEquals(null, primsById.getValue(childFirstId).inspectInfo)
        assertEquals("Keystone", primsById.getValue(childSecondId).name)
        assertEquals(2, primsById.getValue(childSecondId).linkOrder)
        assertEquals(null, primsById.getValue(childSecondId).inspectInfo)
        assertEquals(customWorkspace, reimported.workspaceSettings)

        // Mutating a workspace setting marks controller dirty and flushes updated settings to disk.
        controller.state.updateTargetParcelBudget(1850)
        assertTrue(controller.persistenceState.value.hasUnsavedChanges)
        assertNotNull(controller.flushPendingAutosaveNow())
        val persisted = controller.projectStore().openWithRecovery().project!!
        assertEquals(1850, persisted.workspaceSettings?.targetParcelBudget)
    }

    @Test
    fun roundTripPreservesLinkOrderBarePrimNamesAndWorkspaceSettingsAcrossControllerAndLinksetReconciler() = runTest {
        val rootPrim = LocalScenePrim(
            localId = 1001L,
            name = "Bridge Deck",
            x = 128f,
            y = 128f,
            z = 25f,
            sx = 6f,
            sy = 2f,
            sz = 0.4f,
            fullId = UUID(0L, 1001L),
            parentId = 0L,
            linkOrder = 1,
            inspectInfo = null,
        )
        val childFirst = LocalScenePrim(
            localId = 1002L,
            name = "East Rail",
            x = 0f,
            y = 1f,
            z = 0.6f,
            sx = 6f,
            sy = 0.1f,
            sz = 0.8f,
            fullId = UUID(0L, 1002L),
            parentId = 1001L,
            linkOrder = 3,
            inspectInfo = null,
        )
        val childSecond = LocalScenePrim(
            localId = 1003L,
            name = "West Rail",
            x = 0f,
            y = -1f,
            z = 0.6f,
            sx = 6f,
            sy = 0.1f,
            sz = 0.8f,
            fullId = UUID(0L, 1003L),
            parentId = 1001L,
            linkOrder = 2,
            inspectInfo = null,
        )
        val customWorkspace = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(
                frame = BuildCoordinateFrame.REFERENCE,
                snapEnabled = true,
                gridUnitMeters = 0.125f,
                snapToSubUnits = true,
                rotationStepDegrees = 30f,
                decimalPrecision = 4,
                stretchBothSides = false,
                stretchTextures = true,
                selectOwnedOnly = true,
                selectMovableOnly = false,
                limitSelectDistance = false,
                maxSelectDistanceMeters = 64f,
            ),
            targetParcelBudget = 450,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = false,
        )
        val initialProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Bridge Project"),
            regionName = "Bridge Project",
            prims = listOf(rootPrim, childFirst, childSecond),
            workspaceSettings = customWorkspace,
        )
        val initialArchive = ByteArrayOutputStream().also {
            val _ = PrimforgeProjectCodec.write(initialProject, it)
        }.toByteArray()

        val controller1 = newController(filesDir = File(tempFilesDir, "c1"), debounceMs = 40L)
        controller1.ensureLoaded()
        val _ = controller1.importPfs(ByteArrayInputStream(initialArchive))

        assertEquals(customWorkspace, controller1.state.snapshotWorkspaceSettings())
        assertEquals("Bridge Deck", controller1.state.inspectInfoFor(1001L)?.name)
        assertEquals("East Rail", controller1.state.inspectInfoFor(1002L)?.name)
        assertEquals("West Rail", controller1.state.inspectInfoFor(1003L)?.name)

        // Mutate workspace settings and verify autosave triggers and persists the change.
        controller1.state.updateTargetParcelBudget(900)
        controller1.state.toggleCopySelectionRotateCopy(true)
        assertTrue(controller1.persistenceState.value.hasUnsavedChanges)
        advanceTimeBy(100L)
        advanceUntilIdle()
        assertFalse(controller1.persistenceState.value.hasUnsavedChanges)

        // Export and reopen in a second controller to verify full round-trip fidelity.
        val exportedBytes = ByteArrayOutputStream().also {
            val _ = controller1.exportPfs(it)
        }.toByteArray()
        val reopenedProject = PrimforgeProjectCodec.read(ByteArrayInputStream(exportedBytes)).project
        assertEquals(900, reopenedProject.workspaceSettings?.targetParcelBudget)
        assertEquals(true, reopenedProject.workspaceSettings?.copySelectionRotateCopy)
        assertEquals(customWorkspace.gridSettings, reopenedProject.workspaceSettings?.gridSettings)

        val reopenedById = reopenedProject.prims.associateBy { it.localId }
        val sortedChildren = reopenedProject.prims
            .filter { it.parentId == 1001L }
            .sortedBy { it.linkOrder }
            .map { it.localId }
        assertEquals(listOf(1003L, 1002L), sortedChildren)
        assertEquals("Bridge Deck", reopenedById.getValue(1001L).name)
        assertEquals(1, reopenedById.getValue(1001L).linkOrder)
        assertNull(reopenedById.getValue(1001L).inspectInfo)
        assertEquals("East Rail", reopenedById.getValue(1002L).name)
        assertEquals(3, reopenedById.getValue(1002L).linkOrder)
        assertNull(reopenedById.getValue(1002L).inspectInfo)
        assertEquals("West Rail", reopenedById.getValue(1003L).name)
        assertEquals(2, reopenedById.getValue(1003L).linkOrder)
        assertNull(reopenedById.getValue(1003L).inspectInfo)

        // Importing a legacy v1 archive without workspaceSettings resets workspace settings to defaults
        // while keeping bare prim custom names and null inspectInfo.
        val v1Zip = ByteArrayOutputStream().also { out ->
            java.util.zip.ZipOutputStream(out).use { zip ->
                val manifest = """{"schemaVersion":1,"projectId":"v1-legacy","projectName":"Legacy V1","assetIndex":{}}"""
                val scene = """{"regionName":"Legacy V1","prims":[{"localId":1010,"name":"Legacy Column","linkOrder":2}]}"""
                zip.putNextEntry(java.util.zip.ZipEntry(PrimforgeProjectCodec.MANIFEST_ENTRY))
                zip.write(manifest.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry(PrimforgeProjectCodec.SCENE_ENTRY))
                zip.write(scene.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }.toByteArray()
        val _ = controller1.importPfs(ByteArrayInputStream(v1Zip))
        assertEquals(PfsWorkspaceSettings(), controller1.state.snapshotWorkspaceSettings())
        val legacyExported = controller1.snapshotProject().prims.single()
        assertEquals("Legacy Column", legacyExported.name)
        assertEquals(2, legacyExported.linkOrder)
        assertNull(legacyExported.inspectInfo)
    }

    @Test
    fun importPfsAcceptsLegacyJsonStudioPlanWithSculptPhysicsMaterialsAndMissingAssets() = runTest {
        val assetStore = newAssetStore()
        val controller = newController(assetStore = assetStore)
        controller.ensureLoaded()

        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000777")
        val sculptId = UUID.fromString("44444444-1111-4000-8000-000000000001")
        val matId = UUID.fromString("44444444-1111-4000-8000-000000000002")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(2 * 2 * 4) { 120 }, 2, 2)
        val encodedPng = kotlin.io.encoding.Base64.Default.encode(pngBytes)
        val legacyJson = """
            {
              "version": 1,
              "name": "Legacy Controller Plan",
              "prims": [
                {
                  "name": "Legacy Pillar",
                  "textures": {
                    "default": {"textureId": "$localTexId"}
                  },
                  "sculpt": {"assetId": "$sculptId", "type": 5},
                  "physicsData": {
                    "physicsShapeType": 2,
                    "density": 1200.0,
                    "friction": 0.7,
                    "restitution": 0.3,
                    "gravityMultiplier": 1.0
                  },
                  "materialIds": ["$matId"]
                }
              ],
              "localTextures": [
                {
                  "localTextureId": "$localTexId",
                  "name": "Swatch",
                  "imageBytesBase64": "$encodedPng"
                }
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val result = controller.importPfs(ByteArrayInputStream(legacyJson))
        assertEquals("Legacy Controller Plan", result.project.manifest.projectName)
        assertTrue(result.appliedMigrations.isEmpty())
        assertEquals(setOf(sculptId, matId), result.missingAssetIds)

        val restoredPrim = controller.snapshotProject().prims.single()
        assertEquals("Legacy Pillar", restoredPrim.name)
        assertEquals(sculptId, restoredPrim.sculpt?.assetId)
        assertEquals(5, restoredPrim.sculpt?.type)
        assertEquals(2, restoredPrim.physicsData?.physicsShapeType)
        assertEquals(listOf(matId), restoredPrim.materialIds)
        assertTrue(assetStore.contains(localTexId))
    }

    @Test
    fun crashRecoveryPreservesSavedCustomMeshAfterSubsequentPrimEditAndAutosave() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()
        val backend1 = OfflineSceneBuildBackend(controller1.state)

        val prim = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertTrue(
            controller1.state.convertToEditableMesh(prim.localId)
                is app.linkpoint.viewer.ui.ConvertEditableMeshResult.Converted,
        )
        controller1.state.selectSubObjectElement(0)
        assertTrue(controller1.state.applySubObjectTranslation(Vec3(0.35f, 0f, 0f), isFinal = true))
        assertNotNull(controller1.flushPendingAutosaveNow())

        val store = controller1.projectStore()
        val savedBeforeEdit = store.openWithRecovery().project!!
        val savedSculpt = savedBeforeEdit.prims.single().sculpt
        assertNotNull("Expected baked mesh sculpt after flush", savedSculpt)
        val savedMeshBytes = savedBeforeEdit.assets[savedSculpt!!.assetId]?.bytes
        assertNotNull("Expected baked .llmesh asset in saved .pfs", savedMeshBytes)

        // Move the prim in the same session without flushing .pfs (simulating a crash before autosave).
        assertTrue(
            backend1.editObjectTransform(
                localId = prim.localId,
                position = Vec3(142f, 130f, 27f),
                rotation = null,
                scale = null,
            ) {},
        )
        advanceTimeBy(10L)
        assertTrue("Expected journal delta for prim transform edit", store.readJournal().entries.isNotEmpty())

        // Restart with a fresh controller: both new transform and custom mesh must survive.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val restoredPrim = controller2.state.primsSnapshot().single()
        assertEquals(142f, restoredPrim.position.x, 1e-4f)
        assertEquals(savedSculpt, restoredPrim.sculpt)
        assertArrayEquals(savedMeshBytes, controller2.retainedNonTextureAsset(savedSculpt.assetId)?.bytes)

        // Subsequent autosave must preserve the custom mesh without pruning it.
        assertNotNull(controller2.flushPendingAutosaveNow())
        val afterSecondSave = store.openWithRecovery().project!!
        assertEquals(142f, afterSecondSave.prims.single().x, 1e-4f)
        assertEquals(savedSculpt, afterSecondSave.prims.single().sculpt)
        assertArrayEquals(savedMeshBytes, afterSecondSave.assets[savedSculpt.assetId]?.bytes)
    }

    @Test
    fun crashRecoveryRestoresUnflushedEditableMeshVertexEditsViaSidecarStaging() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        val prim = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Convert to editable mesh and translate a vertex without flushing .pfs.
        assertTrue(
            controller1.state.convertToEditableMesh(prim.localId)
                is app.linkpoint.viewer.ui.ConvertEditableMeshResult.Converted,
        )
        controller1.state.selectSubObjectElement(0)
        assertTrue(controller1.state.applySubObjectTranslation(Vec3(0.4f, 0f, 0f), isFinal = true))
        val expectedMaxX = controller1.state.editableMeshFor(prim.localId)!!.toPrimMesh().bounds()!![3]
        advanceTimeBy(10L)

        val store = controller1.projectStore()
        val journalEntries = store.readJournal().entries
        assertTrue(
            "Expected MESH_BAKE journal entries",
            journalEntries.any { it.recordKind == app.linkpoint.core.sim.StudioProjectStore.JOURNAL_RECORD_KIND_MESH_BAKE },
        )
        assertTrue("Expected staged sidecar file under journal-assets/", store.journalAssetsDir.isDirectory)

        // Restart with a fresh controller and verify decoded .llmesh preserves the vertex translation.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val restoredPrim = controller2.state.primsSnapshot().single()
        val restoredSculpt = restoredPrim.sculpt
        assertNotNull("Expected restored prim.sculpt from sidecar MESH_BAKE", restoredSculpt)
        val restoredMeshBytes = controller2.retainedNonTextureAsset(restoredSculpt!!.assetId)?.bytes
        assertNotNull("Expected restored .llmesh bytes from sidecar", restoredMeshBytes)
        val decodedLlMesh = app.linkpoint.core.scene.LlMesh.decode(restoredMeshBytes!!, preferred = "high_lod")
        var decodedMaxX = Float.NEGATIVE_INFINITY
        for (face in decodedLlMesh.faces) {
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > decodedMaxX) decodedMaxX = face.positions[i]
                i += 3
            }
        }
        assertEquals(expectedMaxX, decodedMaxX, 0.01f)

        // Flushing commits the recovered mesh into .pfs and cleans up journal-assets/.
        assertNotNull(controller2.flushPendingAutosaveNow())
        assertTrue(store.readJournal().entries.isEmpty())
        assertFalse(store.journalAssetsDir.exists())
    }

    @Test
    fun crashRecoveryRestoresUnflushedScriptNotecardAndWorkspaceSettingsEdits() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()
        val backend1 = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend1.rezPrim(PrimPreset.BOX))
        val prim = controller1.state.primarySelectedPrim()!!
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Stage and edit script, notecard, and workspace settings without flushing .pfs.
        assertTrue(backend1.createTaskScript(prim.localId, "Beacon"))
        assertTrue(backend1.createTaskNotecard(prim.localId, "Readme"))
        val scriptItem = controller1.state.taskInventoryFor(prim.localId).single { it.isScript }
        val noteItem = controller1.state.taskInventoryFor(prim.localId).single { it.isNotecard }
        val expectedScript = "// Beacon\ndefault { state_entry() { llSay(0, \"Crash-safe!\"); } }\n"
        val expectedNote = "Notes line 1\nLine 2 — unicode ✓"
        assertTrue(backend1.updateTaskScriptSource(prim.localId, scriptItem.itemId, expectedScript))
        assertTrue(backend1.updateTaskNotecardBody(prim.localId, noteItem.itemId, expectedNote))

        controller1.state.updateGridSettings(
            BuildGridSettings(
                frame = BuildCoordinateFrame.LOCAL,
                snapEnabled = true,
                gridUnitMeters = 0.25f,
                rotationStepDegrees = 15f,
            ),
        )
        controller1.state.updateTargetParcelBudget(650)
        controller1.state.toggleCopySelectionKeepTool(true)
        controller1.state.toggleCopySelectionCenterCopy(false)
        controller1.state.toggleCopySelectionRotateCopy(false)
        advanceTimeBy(10L)

        // Simulate crash before autosave: restart with fresh controller.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val backend2 = OfflineSceneBuildBackend(controller2.state)
        val restoredPrim = controller2.state.primarySelectedPrim()!!
        val restoredScript = controller2.state.taskInventoryFor(restoredPrim.localId).single { it.isScript }
        val restoredNote = controller2.state.taskInventoryFor(restoredPrim.localId).single { it.isNotecard }
        assertEquals(expectedScript, backend2.taskScriptSourceFor(restoredScript))
        assertEquals(expectedNote, backend2.taskNotecardBodyFor(restoredNote))

        val restoredSettings = controller2.state.snapshotWorkspaceSettings()
        assertEquals(BuildCoordinateFrame.LOCAL, restoredSettings.gridSettings.frame)
        assertTrue(restoredSettings.gridSettings.snapEnabled)
        assertEquals(0.25f, restoredSettings.gridSettings.gridUnitMeters, 1e-4f)
        assertEquals(650, restoredSettings.targetParcelBudget)
        assertTrue(restoredSettings.copySelectionKeepTool)
        assertFalse(restoredSettings.copySelectionCenterCopy)
        assertFalse(restoredSettings.copySelectionRotateCopy)
    }

    @Test
    fun ensureLoadedPreservesSavedCustomMeshWhenReplayingLegacyPrimOnlyJournalEntry() = runTest {
        val controller1 = newController(debounceMs = 60_000L)
        controller1.ensureLoaded()

        val prim = controller1.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(128f, 128f, 25f),
        )
        assertTrue(
            controller1.state.convertToEditableMesh(prim.localId)
                is app.linkpoint.viewer.ui.ConvertEditableMeshResult.Converted,
        )
        assertNotNull(controller1.flushPendingAutosaveNow())

        val store = controller1.projectStore()
        val savedProject = store.openWithRecovery().project!!
        val savedPrim = savedProject.prims.single()
        val savedSculpt = savedPrim.sculpt!!
        val savedMeshBytes = savedProject.assets[savedSculpt.assetId]!!.bytes

        // Simulate an older app build leaving a legacy prim-only UPDATE line with sculpt = null.
        val legacyMoved = savedPrim.copy(x = 136f, sculpt = null)
        store.appendJournalEntry(
            app.linkpoint.core.sim.StudioJournalEntry(
                sequence = 1L,
                localId = savedPrim.localId,
                editKind = app.linkpoint.core.sim.StudioProjectStore.JOURNAL_EDIT_KIND_UPDATE,
                beforeJson = PrimforgeProjectCodec.encodePrimJson(savedPrim.copy(sculpt = null)),
                afterJson = PrimforgeProjectCodec.encodePrimJson(legacyMoved),
                sessionId = null,
                recordKind = null,
            ),
        )

        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val restored = controller2.state.primsSnapshot().single()
        assertEquals(136f, restored.position.x, 1e-4f)
        assertEquals(savedSculpt, restored.sculpt)
        assertArrayEquals(savedMeshBytes, controller2.retainedNonTextureAsset(savedSculpt.assetId)?.bytes)
    }

    @Test
    fun confirmedRecoveryDiscardsCurrentSessionSidecarMeshWhilePreservingPreSessionEdits() = runTest {
        val first = newController(debounceMs = 60_000L)
        first.ensureLoaded()
        val basePrim = first.state.createPrim(
            preset = OfflinePrimShapePreset.BOX,
            position = Vec3(120f, 120f, 25f),
        )
        assertNotNull(first.flushPendingAutosaveNow())

        // Pre-session crash-recovery edit: convert basePrim to editable mesh without flushing.
        assertTrue(
            first.state.convertToEditableMesh(basePrim.localId)
                is app.linkpoint.viewer.ui.ConvertEditableMeshResult.Converted,
        )
        advanceTimeBy(10L)
        val store = first.projectStore()
        val preSessionEntries = store.readJournal().entries
        assertEquals(1, preSessionEntries.size)
        val preSessionSidecar = preSessionEntries.single().sidecarFileName!!
        assertTrue(File(store.journalAssetsDir, preSessionSidecar).isFile)

        // Second controller loads the project and makes a new session vertex edit without flushing.
        val second = newController(debounceMs = 60_000L)
        second.ensureLoaded()
        val extraPrim = second.state.createPrim(
            preset = OfflinePrimShapePreset.SPHERE,
            position = Vec3(145f, 128f, 28f),
        )
        assertTrue(
            second.state.convertToEditableMesh(extraPrim.localId)
                is app.linkpoint.viewer.ui.ConvertEditableMeshResult.Converted,
        )
        advanceTimeBy(10L)
        val allEntries = store.readJournal().entries
        val currentSessionSidecar = allEntries.last().sidecarFileName!!
        assertTrue(File(store.journalAssetsDir, currentSessionSidecar).isFile)

        // Confirmed recovery discards only current-session entries and sidecars.
        val recovered = second.recoverFromStore(discardSessionEdits = true)
        assertEquals(1, recovered.replayedJournalEntries.size)
        assertEquals(listOf(basePrim.localId), second.state.primsSnapshot().map { it.localId })
        assertNotNull(second.state.primsSnapshot().single().sculpt)
        assertTrue(File(store.journalAssetsDir, preSessionSidecar).isFile)
        assertFalse(File(store.journalAssetsDir, currentSessionSidecar).exists())
    }

    @Test
    fun importPfsRotatesProjectIdAcrossRestartAndBackupRecoveryWhilePreservingContent() = runTest {
        val victimProjectId = "victim-live-project-id"
        val matId = UUID.fromString("44444444-5555-4666-8777-888888888888")
        val meshId = UUID.fromString("55555555-6666-4777-8888-999999999999")
        val meshBytes = byteArrayOf(0x10, 0x20, 0x30, 0x40)
        val workspaceSettings = PfsWorkspaceSettings(
            gridSettings = BuildGridSettings(snapEnabled = false, gridUnitMeters = 0.25f),
            targetParcelBudget = 250,
            copySelectionKeepTool = true,
            copySelectionCenterCopy = false,
            copySelectionRotateCopy = false,
        )
        val externalArchive = PrimforgeProject(
            manifest = PfsManifest(
                projectId = victimProjectId,
                projectName = "Shared Pavilion",
            ),
            regionName = "Shared Pavilion",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Pavilion Roof",
                    x = 128f,
                    y = 128f,
                    z = 26f,
                    sx = 4f,
                    sy = 4f,
                    sz = 0.5f,
                    materialIds = listOf(matId),
                    sculpt = app.linkpoint.core.scene.SculptInfo(assetId = meshId, type = 5),
                ),
            ),
            pbrMaterials = mapOf(
                matId to app.linkpoint.core.scene.GltfMaterial(metallicFactor = 0.4f, roughnessFactor = 0.6f),
            ),
            assets = mapOf(
                meshId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = meshId,
                    extension = "llmesh",
                    bytes = meshBytes,
                    kind = app.linkpoint.core.sim.PfsAssetKind.MESH,
                ),
            ),
            workspaceSettings = workspaceSettings,
        )
        val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(externalArchive, it) }.toByteArray()

        val controller1 = newController(debounceMs = 60_000L)
        val importResult = controller1.importPfs(ByteArrayInputStream(archiveBytes))
        val rotatedProjectId = importResult.project.manifest.projectId
        assertNotEquals(victimProjectId, rotatedProjectId)
        assertNotNull(runCatching { UUID.fromString(rotatedProjectId) }.getOrNull())
        assertTrue(controller1.isExternallyImportedProject())
        assertTrue(controller1.persistenceState.value.isExternallyImportedProject)
        assertEquals("Shared Pavilion", importResult.project.manifest.projectName)
        assertEquals(workspaceSettings.sanitized(), controller1.state.snapshotWorkspaceSettings())

        // Follow-up edit + autosave rotates the imported archive into .pfs.bak.1.
        val _ = controller1.state.createPrim(position = Vec3(132f, 128f, 26f))
        assertNotNull(controller1.flushPendingAutosaveNow())

        // Simulate app restart with a fresh controller instance.
        val controller2 = newController(debounceMs = 60_000L)
        controller2.ensureLoaded()
        val reloadedSnapshot = controller2.snapshotProject()
        assertEquals(rotatedProjectId, reloadedSnapshot.manifest.projectId)
        assertNotEquals(victimProjectId, reloadedSnapshot.manifest.projectId)
        assertEquals("Shared Pavilion", reloadedSnapshot.manifest.projectName)
        assertEquals(2, reloadedSnapshot.prims.size)
        assertTrue(matId in reloadedSnapshot.pbrMaterials)
        assertArrayEquals(meshBytes, reloadedSnapshot.assets[meshId]?.bytes)
        assertEquals(workspaceSettings.sanitized(), reloadedSnapshot.workspaceSettings)

        // Corrupt primary .pfs so rolling .pfs.bak.1 backup recovery is exercised.
        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        assertTrue("Expected rolling backup file .pfs.bak.1", store.backupFile(1).isFile)
        store.projectFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02, 0x03))

        val controller3 = newController(debounceMs = 60_000L)
        controller3.ensureLoaded()
        assertTrue(controller3.persistenceState.value.recoveredFromBackup)
        val backupSnapshot = controller3.snapshotProject()
        assertEquals(rotatedProjectId, backupSnapshot.manifest.projectId)
        assertNotEquals(victimProjectId, backupSnapshot.manifest.projectId)
        assertEquals("Shared Pavilion", backupSnapshot.manifest.projectName)
    }

    @Test
    fun importedFromExternalPfsResetsOnStartNewLocalProjectRecoveryAndSceneReplacement() = runTest {
        val externalArchive = PrimforgeProject(
            manifest = PfsManifest(projectId = "ext-taint-id", projectName = "External Build"),
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Ext Prim", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(externalArchive, it) }.toByteArray()

        // 1. startNewLocalProject clears external import taint and rotates to a fresh local manifest.
        val controller = newController(debounceMs = 60_000L)
        val imported = controller.importPfs(ByteArrayInputStream(archiveBytes))
        assertTrue(controller.isExternallyImportedProject())
        assertTrue(controller.persistenceState.value.isExternallyImportedProject)

        controller.startNewLocalProject(projectName = "Fresh Local Project")
        assertFalse(controller.isExternallyImportedProject())
        assertFalse(controller.persistenceState.value.isExternallyImportedProject)
        val localSnapshot = controller.snapshotProject()
        assertEquals("Fresh Local Project", localSnapshot.manifest.projectName)
        assertNotEquals("ext-taint-id", localSnapshot.manifest.projectId)
        assertNotEquals(imported.project.manifest.projectId, localSnapshot.manifest.projectId)

        // 2. recoverFromStore clears external import taint after restoring from store.
        val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))
        assertTrue(controller.isExternallyImportedProject())
        val _ = controller.recoverFromStore(discardSessionEdits = true)
        assertFalse(controller.isExternallyImportedProject())
        assertFalse(controller.persistenceState.value.isExternallyImportedProject)

        // 3. Direct scene replacement on state clears external import taint.
        val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))
        assertTrue(controller.isExternallyImportedProject())
        controller.state.replaceSceneObjects(emptyList(), clearHistory = true, notifyMutation = false)
        assertFalse(controller.isExternallyImportedProject())
        assertFalse(controller.persistenceState.value.isExternallyImportedProject)
    }
}
