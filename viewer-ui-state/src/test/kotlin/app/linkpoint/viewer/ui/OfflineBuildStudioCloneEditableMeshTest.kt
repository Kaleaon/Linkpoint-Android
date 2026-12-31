package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.ProceduralArrayConfig
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.ProceduralArraySolver
import app.linkpoint.core.scene.SubObjectEditMode
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.core.sim.StudioProjectStore
import app.linkpoint.viewer.OfflineBuildStudioController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBuildStudioCloneEditableMeshTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var tempFilesDir: File

    @Before
    fun setUp() {
        tempFilesDir = Files.createTempDirectory("offline-clone-editable-mesh-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempFilesDir.deleteRecursively()
    }

    private fun createEditedPrim(
        state: OfflineBuildStudioState,
        delta: Vec3 = Vec3(0.35f, 0.1f, 0f),
    ): Long {
        val prim = state.createPrim()
        assertTrue(state.convertToEditableMesh(prim.localId) is ConvertEditableMeshResult.Converted)
        state.setSubObjectEditMode(SubObjectEditMode.VERTEX)
        state.selectSubObjectElement(0)
        assertTrue(state.applySubObjectTranslation(delta, isFinal = true))
        return prim.localId
    }

    @Test
    fun duplicateObjectObjectsAndOnRayCopyEditableMeshReferencesAndSupportUndoRedo() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val rootId = createEditedPrim(state, Vec3(0.3f, 0f, 0f))
        val childId = createEditedPrim(state, Vec3(0f, 0.25f, 0f))
        val rootMesh = state.editableMeshFor(rootId)!!
        val childMesh = state.editableMeshFor(childId)!!

        // Link child to root so we test both linkset duplication and detached child duplication.
        state.updateSelectionInternal(nextSelectedLocalIds = listOf(childId, rootId))
        assertTrue(backend.linkObjects(listOf(childId, rootId)))

        // 1. duplicateObject on a linked child produces a detached clone with the child's mesh.
        val revBeforeChildDup = state.editedMeshRevision
        assertTrue(backend.duplicateObject(childId))
        assertTrue(state.editedMeshRevision > revBeforeChildDup)
        val detachedCloneId = state.selectedLocalIds.single()
        assertNotEquals(childId, detachedCloneId)
        assertSame(childMesh, state.editableMeshFor(detachedCloneId))
        assertSame(childMesh, state.peekEditableMesh(detachedCloneId))

        // Undo removes detached clone's editable mesh; Redo restores it.
        assertNotNull(state.undo())
        assertNull(state.editableMeshFor(detachedCloneId))
        assertNotNull(state.redo())
        assertSame(childMesh, state.editableMeshFor(detachedCloneId))

        // 2. duplicateObjects on the linkset root clones both root and child meshes.
        val revBeforeLinksetDup = state.editedMeshRevision
        assertTrue(backend.duplicateObjects(listOf(rootId)))
        assertTrue(state.editedMeshRevision > revBeforeLinksetDup)
        val clonedRootId = state.selectedLocalIds.single()
        val clonedMembers = state.scene.linksetMembers(state.scene.get(clonedRootId)!!)
        assertEquals(2, clonedMembers.size)
        val clonedChild = clonedMembers.single { it.parentId == clonedRootId }
        assertSame(rootMesh, state.editableMeshFor(clonedRootId))
        assertSame(childMesh, state.editableMeshFor(clonedChild.localId))

        // Undo removes both cloned meshes; Redo restores both.
        assertNotNull(state.undo())
        assertNull(state.editableMeshFor(clonedRootId))
        assertNull(state.editableMeshFor(clonedChild.localId))
        assertNotNull(state.redo())
        assertSame(rootMesh, state.editableMeshFor(clonedRootId))
        assertSame(childMesh, state.editableMeshFor(clonedChild.localId))

        // 3. duplicateObjectsOnRay (Copy Selection) copies editable mesh onto placed clone.
        val revBeforeRayDup = state.editedMeshRevision
        assertTrue(
            backend.duplicateObjectsOnRay(
                localIds = listOf(detachedCloneId),
                rayStart = Vec3(128f, 128f, 30f),
                rayEnd = Vec3(132f, 128f, 22f),
                rayTargetId = null,
                surfaceNormal = Vec3(0f, 0f, 1f),
                bypassRaycast = false,
                rayEndIsIntersection = true,
                copyCenters = true,
                copyRotates = true,
                dupFlags = 0L,
            ),
        )
        assertTrue(state.editedMeshRevision > revBeforeRayDup)
        val rayCloneId = state.selectedLocalIds.single()
        assertNotEquals(detachedCloneId, rayCloneId)
        assertSame(childMesh, state.editableMeshFor(rayCloneId))
    }

    @Test
    fun linearArrayAndProceduralArrayCopyEditableMeshWithCopyOnWriteIsolationAndUndoRedo() {
        val state = OfflineBuildStudioState()
        val sourceId = createEditedPrim(state, Vec3(0.4f, 0f, 0f))
        val sourceMesh = state.editableMeshFor(sourceId)!!
        val sourceVertex0 = sourceMesh.vertexPosition(0)

        // 1. Linear array copies editable mesh reference to every generated prim.
        state.selectPrim(sourceId)
        val revBeforeLinear = state.editedMeshRevision
        assertTrue(state.createLinearArray(copies = 3, step = Vec3(1.5f, 0f, 0f)))
        assertTrue(state.editedMeshRevision > revBeforeLinear)
        val linearIds = state.selectedLocalIds
        assertEquals(3, linearIds.size)
        for (id in linearIds) {
            assertSame(sourceMesh, state.editableMeshFor(id))
        }

        // Copy-on-write isolation: editing one clone leaves source and sibling clones untouched.
        val editedCloneId = linearIds[0]
        val siblingCloneId = linearIds[1]
        assertTrue(state.enterSubObjectEditMode(editedCloneId))
        state.setSubObjectEditMode(SubObjectEditMode.VERTEX)
        state.selectSubObjectElement(0)
        assertTrue(state.applySubObjectTranslation(Vec3(0f, 0.5f, 0f), isFinal = true))

        val editedCloneMesh = state.editableMeshFor(editedCloneId)!!
        assertNotSame(sourceMesh, editedCloneMesh)
        assertEquals(sourceVertex0 + Vec3(0f, 0.5f, 0f), editedCloneMesh.vertexPosition(0))
        assertSame(sourceMesh, state.editableMeshFor(sourceId))
        assertSame(sourceMesh, state.editableMeshFor(siblingCloneId))
        assertEquals(sourceVertex0, state.editableMeshFor(sourceId)!!.vertexPosition(0))
        assertEquals(sourceVertex0, state.editableMeshFor(siblingCloneId)!!.vertexPosition(0))

        // Undo the vertex edit, then undo the linear array -> all array meshes removed.
        assertNotNull(state.undo())
        assertSame(sourceMesh, state.editableMeshFor(editedCloneId))
        assertNotNull(state.undo())
        for (id in linearIds) {
            assertNull(state.editableMeshFor(id))
        }
        // Redo restores all array meshes.
        assertNotNull(state.redo())
        for (id in linearIds) {
            assertSame(sourceMesh, state.editableMeshFor(id))
        }

        // 2. Source-based procedural array copies editable mesh to every generated prim.
        val solution = ProceduralArraySolver.solve(
            origin = Vec3(128f, 128f, 22f),
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.ARCH,
                count = 4,
                radius = 3f,
                arcAngleDeg = 180f,
            ),
        )
        val revBeforeProc = state.editedMeshRevision
        val procResult = state.commitProceduralArray(
            ProceduralArrayCreateRequest(
                mode = ProceduralArrayMode.ARCH,
                instances = solution.instances,
                sourceLocalId = sourceId,
                preset = PrimPreset.BOX,
                autoLink = false,
            ),
        )
        assertTrue(procResult.succeeded)
        assertTrue(state.editedMeshRevision > revBeforeProc)
        assertEquals(4, procResult.createdLocalIds.size)
        for (id in procResult.createdLocalIds) {
            assertSame(sourceMesh, state.editableMeshFor(id))
        }

        // Undo removes all procedural array editable meshes; Redo restores them.
        assertNotNull(state.undo())
        for (id in procResult.createdLocalIds) {
            assertNull(state.editableMeshFor(id))
        }
        assertNotNull(state.redo())
        for (id in procResult.createdLocalIds) {
            assertSame(sourceMesh, state.editableMeshFor(id))
        }
    }

    @Test
    fun bakeEditableMeshesDeduplicatesUnnamedClonesIntoSingleSharedPfsAsset() {
        val state = OfflineBuildStudioState()
        val sourceId = createEditedPrim(state, Vec3(0.45f, 0f, 0f))
        val sourceMesh = state.editableMeshFor(sourceId)!!
        state.selectPrim(sourceId)
        assertTrue(state.createLinearArray(copies = 5, step = Vec3(1.25f, 0f, 0f)))

        val (bakedPrims, bakedAssets) = bakeEditableMeshesForProject(
            prims = state.buildLocalScenePrims(),
            editableMeshes = state.editableMeshSnapshot(),
        )
        assertEquals(6, bakedPrims.size)
        assertEquals(1, bakedAssets.size)
        val sharedAssetId = bakedAssets.keys.single()
        assertEquals(PfsAssetKind.MESH, bakedAssets.getValue(sharedAssetId).kind)
        for (prim in bakedPrims) {
            assertEquals(sharedAssetId, prim.sculpt?.assetId)
            assertEquals(5, prim.sculpt?.type)
        }

        // Round-trip through PrimforgeProjectCodec without changing schema version.
        val project = PrimforgeProject(
            manifest = PfsManifest(projectName = "DeduplicatedCloneArray"),
            prims = bakedPrims,
            assets = bakedAssets,
        )
        val out = ByteArrayOutputStream()
        val _ = PrimforgeProjectCodec.write(project, out)
        val imported = PrimforgeProjectCodec.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(PrimforgeProjectCodec.CURRENT_SCHEMA_VERSION, imported.project.manifest.schemaVersion)
        assertEquals(1, imported.project.assets.size)
        val decodedLlMesh = LlMesh.decode(imported.project.assets.getValue(sharedAssetId).bytes, preferred = "high_lod")
        val expectedMaxX = sourceMesh.toPrimMesh().bounds()!![3]
        var decodedMaxX = Float.NEGATIVE_INFINITY
        for (face in decodedLlMesh.faces) {
            var i = 0
            while (i < face.positions.size) {
                if (face.positions[i] > decodedMaxX) decodedMaxX = face.positions[i]
                i += 3
            }
        }
        assertEquals(expectedMaxX, decodedMaxX, 0.01f)

        // Editing one clone diverges its mesh into a second distinct asset while siblings stay shared.
        val editedCloneId = state.selectedLocalIds.first()
        assertTrue(state.enterSubObjectEditMode(editedCloneId))
        state.selectSubObjectElement(0)
        assertTrue(state.applySubObjectTranslation(Vec3(0.3f, 0f, 0f), isFinal = true))

        val (divergedPrims, divergedAssets) = bakeEditableMeshesForProject(
            prims = state.buildLocalScenePrims(),
            editableMeshes = state.editableMeshSnapshot(),
        )
        assertEquals(2, divergedAssets.size)
        val editedBaked = divergedPrims.single { it.localId == editedCloneId }
        assertNotEquals(sharedAssetId, editedBaked.sculpt?.assetId)
        for (prim in divergedPrims.filter { it.localId != editedCloneId }) {
            assertEquals(sharedAssetId, prim.sculpt?.assetId)
        }
    }

    @Test
    fun controllerJournalsDeduplicatedMeshSidecarAndRecoversClonedArrayAfterCrash() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = OfflineBuildStudioController(
            filesDir = tempFilesDir,
            studioLocalAssetStore = StudioLocalAssetStore(
                projectDir = File(tempFilesDir, "assets_1"),
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            ),
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            // Long debounce so journal drains without autosave compacting it, simulating a crash.
            autosaveDebounceMs = 60_000L,
        )
        controller.ensureLoaded()
        runCurrent()

        val sourceId = createEditedPrim(controller.state, Vec3(0.4f, 0f, 0f))
        runCurrent()

        val store = OfflineBuildStudioController.studioProjectStore(tempFilesDir)
        val sidecarsBeforeArray = store.journalAssetsDir.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()
        val sourceEntriesBeforeArray = store.readJournal().entries
        val latestSourceBake = sourceEntriesBeforeArray.last {
            it.recordKind == StudioProjectStore.JOURNAL_RECORD_KIND_MESH_BAKE && it.localId == sourceId
        }
        val editedAssetId = latestSourceBake.assetId
        val editedSidecarName = latestSourceBake.sidecarFileName
        assertNotNull(editedAssetId)
        assertNotNull(editedSidecarName)

        controller.state.selectPrim(sourceId)
        assertTrue(controller.state.createLinearArray(copies = 4, step = Vec3(1.5f, 0f, 0f)))
        val cloneLocalIds = controller.state.selectedLocalIds.toSet()
        val expectedLocalIds = setOf(sourceId) + cloneLocalIds

        // Let the immediate journal drain run while autosave remains pending.
        runCurrent()

        val sidecarsAfterArray = store.journalAssetsDir.listFiles().orEmpty().filter { it.isFile }.map { it.name }.toSet()
        assertEquals(sidecarsBeforeArray, sidecarsAfterArray)

        val entries = store.readJournal().entries
        val cloneBakeEntries = entries.filter {
            it.recordKind == StudioProjectStore.JOURNAL_RECORD_KIND_MESH_BAKE && it.localId in cloneLocalIds
        }
        assertEquals(cloneLocalIds, cloneBakeEntries.map { it.localId }.toSet())
        for (entry in cloneBakeEntries) {
            assertEquals(editedAssetId, entry.assetId)
            assertEquals(editedSidecarName, entry.sidecarFileName)
        }

        // Replay journal directly to verify crash recovery restores all 5 prims bound to the shared edited mesh.
        val replay = store.replayJournalEntries(project = null, entries = entries)
        val recoveredProject = replay.project!!
        assertEquals(expectedLocalIds, recoveredProject.prims.map { it.localId }.toSet())
        for (prim in recoveredProject.prims) {
            assertEquals(editedAssetId, prim.sculpt?.assetId?.toString())
            assertEquals(5, prim.sculpt?.type)
        }
        assertNotNull(recoveredProject.assets[java.util.UUID.fromString(editedAssetId)])
    }
}
