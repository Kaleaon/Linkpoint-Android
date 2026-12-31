package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.ProceduralArrayInstance
import app.linkpoint.core.scene.ProceduralArrayMode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.OfflineBuildStudioController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineBuildStudioTaskContentsPersistenceTest {

    private lateinit var tempFilesDir: File

    @Before
    fun setUp() {
        tempFilesDir = Files.createTempDirectory("offline-task-contents-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempFilesDir.deleteRecursively()
    }

    @Test
    fun createAndEditScriptAndNotecardSupportUndoRedoAndDirtyNotification() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        var mutationCount = 0
        state.setOnSceneMutatedListener { mutationCount++ }

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        // Staging a script seeds DEFAULT_OFFLINE_LSL_SOURCE.
        assertTrue(backend.createTaskScript(prim.localId, "DoorController"))
        val scriptItem = state.taskInventoryFor(prim.localId).single { it.isScript }
        assertEquals(
            OfflineSceneBuildBackend.DEFAULT_OFFLINE_LSL_SOURCE,
            backend.taskScriptSourceFor(scriptItem),
        )

        // Editing script text updates payload, marks dirty, and supports Undo/Redo.
        val mutationsBeforeScriptEdit = mutationCount
        val editedScript = "default\n{\n    touch_start(integer n)\n    {\n        llSay(0, \"Opened\");\n    }\n}\n"
        assertTrue(backend.updateTaskScriptSource(prim.localId, scriptItem.itemId, editedScript))
        assertEquals(editedScript, backend.taskScriptSourceFor(scriptItem))
        assertTrue(mutationCount > mutationsBeforeScriptEdit)

        // No-op save with identical text does not record another mutation.
        val mutationsAfterScriptEdit = mutationCount
        assertTrue(backend.updateTaskScriptSource(prim.localId, scriptItem.itemId, editedScript))
        assertEquals(mutationsAfterScriptEdit, mutationCount)

        assertNotNull(state.undo())
        assertEquals(
            OfflineSceneBuildBackend.DEFAULT_OFFLINE_LSL_SOURCE,
            backend.taskScriptSourceFor(scriptItem),
        )
        assertNotNull(state.redo())
        assertEquals(editedScript, backend.taskScriptSourceFor(scriptItem))

        // Staging a notecard seeds empty text.
        assertTrue(backend.createTaskNotecard(prim.localId, "Assembly Notes"))
        val noteItem = state.taskInventoryFor(prim.localId).single { it.isNotecard }
        assertEquals("", backend.taskNotecardBodyFor(noteItem))

        // Editing notecard text updates payload and supports Undo/Redo.
        val editedBody = "Step 1: Rez root prim\nStep 2: Link roof"
        assertTrue(backend.updateTaskNotecardBody(prim.localId, noteItem.itemId, editedBody))
        assertEquals(editedBody, backend.taskNotecardBodyFor(noteItem))

        assertNotNull(state.undo())
        assertEquals("", backend.taskNotecardBodyFor(noteItem))
        assertNotNull(state.redo())
        assertEquals(editedBody, backend.taskNotecardBodyFor(noteItem))

        // Undoing back past staging removes the staged payload cleanly.
        assertNotNull(state.undo()) // undo edit notecard
        assertNotNull(state.undo()) // undo stage notecard
        assertNull(state.taskAssetTextFor(noteItem.assetId))
    }

    @Test
    fun lockedPrimBlocksScriptAndNotecardMutationsAndEnforcesNotecardByteLimit() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!

        assertTrue(backend.createTaskScript(prim.localId, "LockedScript"))
        assertTrue(backend.createTaskNotecard(prim.localId, "LockedNote"))
        val scriptItem = state.taskInventoryFor(prim.localId).single { it.isScript }
        val noteItem = state.taskInventoryFor(prim.localId).single { it.isNotecard }

        // Over-limit notecard rejected even while unlocked.
        val oversized = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 1)
        var sizeError: String? = null
        assertFalse(backend.updateTaskNotecardBody(prim.localId, noteItem.itemId, oversized) { sizeError = it })
        assertNotNull(sizeError)
        assertEquals("", backend.taskNotecardBodyFor(noteItem))

        // Lock the prim via owner mask (clear PERM_MOVE).
        val info = state.inspectInfoFor(prim.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = prim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = info.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = info.ownerMask,
            ),
        )
        assertTrue(state.isPrimLocked(prim.localId))

        var scriptError: String? = null
        assertFalse(
            backend.updateTaskScriptSource(prim.localId, scriptItem.itemId, "// blocked") { scriptError = it },
        )
        assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, scriptError)
        assertEquals(
            OfflineSceneBuildBackend.DEFAULT_OFFLINE_LSL_SOURCE,
            backend.taskScriptSourceFor(scriptItem),
        )

        var noteError: String? = null
        assertFalse(
            backend.updateTaskNotecardBody(prim.localId, noteItem.itemId, "blocked") { noteError = it },
        )
        assertEquals(OfflineSceneBuildBackend.OFFLINE_LOCKED_OBJECT_MESSAGE, noteError)
        assertEquals("", backend.taskNotecardBodyFor(noteItem))
    }

    @Test
    fun controllerExportImportAndAutosavePreserveAuthoredScriptAndNotecardPayloads() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val assetStore1 = StudioLocalAssetStore(
            projectDir = File(tempFilesDir, "assets_1"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        val controller1 = OfflineBuildStudioController(
            filesDir = tempFilesDir,
            studioLocalAssetStore = assetStore1,
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            autosaveDebounceMs = 40L,
        )
        controller1.ensureLoaded()
        val backend1 = OfflineSceneBuildBackend(controller1.state)

        assertTrue(backend1.rezPrim(PrimPreset.BOX))
        val prim = controller1.state.primarySelectedPrim()!!
        assertTrue(backend1.createTaskScript(prim.localId, "Lights"))
        assertTrue(backend1.createTaskNotecard(prim.localId, "Spec"))
        val scriptItem = controller1.state.taskInventoryFor(prim.localId).single { it.isScript }
        val noteItem = controller1.state.taskInventoryFor(prim.localId).single { it.isNotecard }

        val customScript = "// Lights\ndefault { state_entry() { llSetLinkPrimitiveParamsFast(LINK_THIS, [PRIM_FULLBRIGHT, ALL_SIDES, TRUE]); } }\n"
        val customNote = "Light fixture specification v2"
        assertTrue(backend1.updateTaskScriptSource(prim.localId, scriptItem.itemId, customScript))
        assertTrue(backend1.updateTaskNotecardBody(prim.localId, noteItem.itemId, customNote))

        // 1. Verify debounced autosave restores across a fresh controller instance.
        advanceTimeBy(100L)
        advanceUntilIdle()

        val assetStore2 = StudioLocalAssetStore(
            projectDir = File(tempFilesDir, "assets_2"),
            pngCodec = MinimalRgbaPngCodec,
            autoLoad = false,
        )
        val controller2 = OfflineBuildStudioController(
            filesDir = tempFilesDir,
            studioLocalAssetStore = assetStore2,
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            autosaveDebounceMs = 40L,
        )
        controller2.ensureLoaded()
        val backend2 = OfflineSceneBuildBackend(controller2.state)
        val restoredPrim = controller2.state.primarySelectedPrim()!!
        val restoredScript = controller2.state.taskInventoryFor(restoredPrim.localId).single { it.isScript }
        val restoredNote = controller2.state.taskInventoryFor(restoredPrim.localId).single { it.isNotecard }
        assertEquals(customScript, backend2.taskScriptSourceFor(restoredScript))
        assertEquals(customNote, backend2.taskNotecardBodyFor(restoredNote))

        // 2. Verify explicit .pfs export & import into a clean controller preserves both payloads.
        val exportedBytes = ByteArrayOutputStream()
        val exportResult = controller2.exportPfs(exportedBytes, projectName = "Authored Contents")
        assertTrue(exportResult.assetCount >= 2)

        val cleanDir = Files.createTempDirectory("offline-task-contents-import").toFile()
        try {
            val controller3 = OfflineBuildStudioController(
                filesDir = cleanDir,
                studioLocalAssetStore = StudioLocalAssetStore(
                    projectDir = File(cleanDir, "assets"),
                    pngCodec = MinimalRgbaPngCodec,
                    autoLoad = false,
                ),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 40L,
            )
            controller3.ensureLoaded()
            val _ = controller3.importPfs(ByteArrayInputStream(exportedBytes.toByteArray()))
            val backend3 = OfflineSceneBuildBackend(controller3.state)
            val importedPrim = controller3.state.primarySelectedPrim()!!
            val importedScript = controller3.state.taskInventoryFor(importedPrim.localId).single { it.isScript }
            val importedNote = controller3.state.taskInventoryFor(importedPrim.localId).single { it.isNotecard }
            assertEquals(customScript, backend3.taskScriptSourceFor(importedScript))
            assertEquals(customNote, backend3.taskNotecardBodyFor(importedNote))
        } finally {
            val _ = cleanDir.deleteRecursively()
        }
    }

    @Test
    fun copyOnWriteIsolatesClonedScriptAndNotecardAcrossAllCloneFlows() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val sourcePrim = state.primarySelectedPrim()!!
        val originalScript = "// Original script\ndefault { state_entry() { llOwnerSay(\"source\"); } }\n"
        val originalNote = "Original shared notecard"

        assertTrue(backend.createTaskScript(sourcePrim.localId, "DoorScript"))
        assertTrue(backend.createTaskNotecard(sourcePrim.localId, "DoorNote"))
        val sourceScript = state.taskInventoryFor(sourcePrim.localId).single { it.isScript }
        val sourceNote = state.taskInventoryFor(sourcePrim.localId).single { it.isNotecard }
        assertTrue(backend.updateTaskScriptSource(sourcePrim.localId, sourceScript.itemId, originalScript))
        assertTrue(backend.updateTaskNotecardBody(sourcePrim.localId, sourceNote.itemId, originalNote))

        val originalScriptAssetId = sourceScript.assetId!!
        val originalNoteAssetId = sourceNote.assetId!!
        assertEquals(2, state.taskAssetTextsSnapshot().size)

        // 1. duplicateObject
        assertTrue(backend.duplicateObject(sourcePrim.localId))
        val dupSingleId = state.primarySelectedId!!
        // 2. duplicateObjects
        assertTrue(backend.duplicateObjects(listOf(sourcePrim.localId)))
        val dupMultiId = state.primarySelectedId!!
        // 3. duplicateObjectsOnRay
        assertTrue(
            backend.duplicateObjectsOnRay(
                localIds = listOf(sourcePrim.localId),
                rayStart = Vec3(0f, 0f, 10f),
                rayEnd = Vec3(10f, 10f, 1f),
                rayTargetId = null,
                surfaceNormal = Vec3(0f, 0f, 1f),
                bypassRaycast = false,
                rayEndIsIntersection = true,
                copyCenters = true,
                copyRotates = false,
                dupFlags = 0L,
            ),
        )
        val dupRayId = state.primarySelectedId!!
        // 4. createLinearArray (2 copies)
        state.selectPrim(sourcePrim.localId)
        assertTrue(state.createLinearArray(copies = 2, step = Vec3(2f, 0f, 0f)))
        val linearArrayIds = state.selectedLocalIds
        assertEquals(2, linearArrayIds.size)
        // 5. commitProceduralArray (2 instances from sourceLocalId)
        val procResult = state.commitProceduralArray(
            ProceduralArrayCreateRequest(
                mode = ProceduralArrayMode.LINEAR,
                instances = listOf(
                    ProceduralArrayInstance(
                        index = 0,
                        position = Vec3(20f, 20f, 2f),
                        rotation = Quat.IDENTITY,
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                    ),
                    ProceduralArrayInstance(
                        index = 1,
                        position = Vec3(22f, 20f, 2f),
                        rotation = Quat.IDENTITY,
                        scale = Vec3(0.5f, 0.5f, 0.5f),
                    ),
                ),
                sourceLocalId = sourcePrim.localId,
                preset = PrimPreset.BOX,
                autoLink = false,
            ),
        )
        assertEquals(2, procResult.createdLocalIds.size)

        // Cloning stays lightweight: zero duplicate entries in taskAssetTextMap before any edit.
        assertEquals(2, state.taskAssetTextsSnapshot().size)
        val allCloneIds = listOf(dupSingleId, dupMultiId, dupRayId) + linearArrayIds + procResult.createdLocalIds
        for (cloneId in allCloneIds) {
            val cloneScript = state.taskInventoryFor(cloneId).single { it.isScript }
            val cloneNote = state.taskInventoryFor(cloneId).single { it.isNotecard }
            assertEquals(originalScriptAssetId, cloneScript.assetId)
            assertEquals(originalNoteAssetId, cloneNote.assetId)
        }

        // Edit one clone from each flow; verify source and unedited siblings remain untouched.
        val editedCloneIds = listOf(
            dupSingleId,
            dupMultiId,
            dupRayId,
            linearArrayIds.first(),
            procResult.createdLocalIds.first(),
        )
        val uneditedSiblingIds = listOf(
            linearArrayIds.last(),
            procResult.createdLocalIds.last(),
        )

        editedCloneIds.forEachIndexed { idx, cloneId ->
            val cloneScript = state.taskInventoryFor(cloneId).single { it.isScript }
            val cloneNote = state.taskInventoryFor(cloneId).single { it.isNotecard }
            val newScriptText = "// Edited script #$idx\n"
            val newNoteText = "Edited notecard #$idx"

            assertTrue(backend.updateTaskScriptSource(cloneId, cloneScript.itemId, newScriptText))
            assertTrue(backend.updateTaskNotecardBody(cloneId, cloneNote.itemId, newNoteText))

            val updatedScript = state.taskInventoryFor(cloneId).single { it.isScript }
            val updatedNote = state.taskInventoryFor(cloneId).single { it.isNotecard }
            assertNotEquals(originalScriptAssetId, updatedScript.assetId)
            assertNotEquals(originalNoteAssetId, updatedNote.assetId)
            assertEquals(newScriptText, backend.taskScriptSourceFor(updatedScript))
            assertEquals(newNoteText, backend.taskNotecardBodyFor(updatedNote))

            // A subsequent edit on the now-isolated clone updates its assetId in place.
            val secondScriptText = "// Edited script #$idx v2\n"
            val secondNoteText = "Edited notecard #$idx v2"
            assertTrue(backend.updateTaskScriptSource(cloneId, updatedScript.itemId, secondScriptText))
            assertTrue(backend.updateTaskNotecardBody(cloneId, updatedNote.itemId, secondNoteText))
            val updatedScriptV2 = state.taskInventoryFor(cloneId).single { it.isScript }
            val updatedNoteV2 = state.taskInventoryFor(cloneId).single { it.isNotecard }
            assertEquals(updatedScript.assetId, updatedScriptV2.assetId)
            assertEquals(updatedNote.assetId, updatedNoteV2.assetId)
            assertEquals(secondScriptText, backend.taskScriptSourceFor(updatedScriptV2))
            assertEquals(secondNoteText, backend.taskNotecardBodyFor(updatedNoteV2))
        }

        // Source prim and unedited sibling clones still share the original assets and text.
        val unchangedIds = listOf(sourcePrim.localId) + uneditedSiblingIds
        for (unchangedId in unchangedIds) {
            val scriptItem = state.taskInventoryFor(unchangedId).single { it.isScript }
            val noteItem = state.taskInventoryFor(unchangedId).single { it.isNotecard }
            assertEquals(originalScriptAssetId, scriptItem.assetId)
            assertEquals(originalNoteAssetId, noteItem.assetId)
            assertEquals(originalScript, backend.taskScriptSourceFor(scriptItem))
            assertEquals(originalNote, backend.taskNotecardBodyFor(noteItem))
        }
    }

    @Test
    fun editingUnlockedCloneOfLockedSourcePreservesLockedSourceContents() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val sourcePrim = state.primarySelectedPrim()!!
        val masterScript = "// Master locked script\n"
        val masterNote = "Master locked notecard"

        assertTrue(backend.createTaskScript(sourcePrim.localId, "MasterScript"))
        assertTrue(backend.createTaskNotecard(sourcePrim.localId, "MasterNote"))
        val sourceScript = state.taskInventoryFor(sourcePrim.localId).single { it.isScript }
        val sourceNote = state.taskInventoryFor(sourcePrim.localId).single { it.isNotecard }
        assertTrue(backend.updateTaskScriptSource(sourcePrim.localId, sourceScript.itemId, masterScript))
        assertTrue(backend.updateTaskNotecardBody(sourcePrim.localId, sourceNote.itemId, masterNote))

        // Lock the master prim, clone it, and unlock the clone.
        val sourceInfo = state.inspectInfoFor(sourcePrim.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = sourcePrim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = sourceInfo.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = sourceInfo.ownerMask,
            ),
        )
        assertTrue(state.isPrimLocked(sourcePrim.localId))

        assertTrue(backend.duplicateObject(sourcePrim.localId))
        val cloneId = state.primarySelectedId!!
        val cloneInfo = state.inspectInfoFor(cloneId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = cloneId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = cloneInfo.ownerMask or InventoryPermissions.PERM_MOVE,
                previousMask = cloneInfo.ownerMask,
            ),
        )
        assertFalse(state.isPrimLocked(cloneId))

        val cloneScript = state.taskInventoryFor(cloneId).single { it.isScript }
        val cloneNote = state.taskInventoryFor(cloneId).single { it.isNotecard }
        val customCloneScript = "// Unlocked clone script\n"
        val customCloneNote = "Unlocked clone notecard"

        assertTrue(backend.updateTaskScriptSource(cloneId, cloneScript.itemId, customCloneScript))
        assertTrue(backend.updateTaskNotecardBody(cloneId, cloneNote.itemId, customCloneNote))

        // Clone has its own updated text; locked master prim is completely unchanged.
        val updatedCloneScript = state.taskInventoryFor(cloneId).single { it.isScript }
        val updatedCloneNote = state.taskInventoryFor(cloneId).single { it.isNotecard }
        assertEquals(customCloneScript, backend.taskScriptSourceFor(updatedCloneScript))
        assertEquals(customCloneNote, backend.taskNotecardBodyFor(updatedCloneNote))

        val currentSourceScript = state.taskInventoryFor(sourcePrim.localId).single { it.isScript }
        val currentSourceNote = state.taskInventoryFor(sourcePrim.localId).single { it.isNotecard }
        assertEquals(sourceScript.assetId, currentSourceScript.assetId)
        assertEquals(sourceNote.assetId, currentSourceNote.assetId)
        assertEquals(masterScript, backend.taskScriptSourceFor(currentSourceScript))
        assertEquals(masterNote, backend.taskNotecardBodyFor(currentSourceNote))
    }

    @Test
    fun copyOnWriteUndoRedoRestoresSharedAssetIdAndRemovesOrphanedAssetText() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val sourceId = state.primarySelectedId!!
        val originalScript = "// Original\n"
        val originalNote = "Original note"
        assertTrue(backend.createTaskScript(sourceId, "Script"))
        assertTrue(backend.createTaskNotecard(sourceId, "Note"))
        val sourceScript = state.taskInventoryFor(sourceId).single { it.isScript }
        val sourceNote = state.taskInventoryFor(sourceId).single { it.isNotecard }
        assertTrue(backend.updateTaskScriptSource(sourceId, sourceScript.itemId, originalScript))
        assertTrue(backend.updateTaskNotecardBody(sourceId, sourceNote.itemId, originalNote))
        val sharedScriptAssetId = sourceScript.assetId!!
        val sharedNoteAssetId = sourceNote.assetId!!

        assertTrue(backend.duplicateObject(sourceId))
        val cloneId = state.primarySelectedId!!
        val cloneScript = state.taskInventoryFor(cloneId).single { it.isScript }
        val cloneNote = state.taskInventoryFor(cloneId).single { it.isNotecard }

        // Edit clone script (triggers copy-on-write).
        val editedScript = "// Cloned custom script\n"
        assertTrue(backend.updateTaskScriptSource(cloneId, cloneScript.itemId, editedScript))
        val cowScriptAssetId = state.taskInventoryFor(cloneId).single { it.isScript }.assetId!!
        assertNotEquals(sharedScriptAssetId, cowScriptAssetId)
        assertEquals(editedScript, state.taskAssetTextFor(cowScriptAssetId))

        // Undo restores shared assetId and removes orphaned new asset text entry.
        assertNotNull(state.undo())
        assertEquals(sharedScriptAssetId, state.taskInventoryFor(cloneId).single { it.isScript }.assetId)
        assertNull(state.taskAssetTextFor(cowScriptAssetId))
        assertEquals(originalScript, backend.taskScriptSourceFor(state.taskInventoryFor(cloneId).single { it.isScript }))

        // Redo restores the allocated assetId and edited text.
        assertNotNull(state.redo())
        assertEquals(cowScriptAssetId, state.taskInventoryFor(cloneId).single { it.isScript }.assetId)
        assertEquals(editedScript, state.taskAssetTextFor(cowScriptAssetId))
        assertEquals(originalScript, backend.taskScriptSourceFor(state.taskInventoryFor(sourceId).single { it.isScript }))

        // Repeat undo/redo check for notecard copy-on-write.
        val editedNote = "Cloned custom note"
        assertTrue(backend.updateTaskNotecardBody(cloneId, cloneNote.itemId, editedNote))
        val cowNoteAssetId = state.taskInventoryFor(cloneId).single { it.isNotecard }.assetId!!
        assertNotEquals(sharedNoteAssetId, cowNoteAssetId)
        assertEquals(editedNote, state.taskAssetTextFor(cowNoteAssetId))

        assertNotNull(state.undo())
        assertEquals(sharedNoteAssetId, state.taskInventoryFor(cloneId).single { it.isNotecard }.assetId)
        assertNull(state.taskAssetTextFor(cowNoteAssetId))
        assertEquals(originalNote, backend.taskNotecardBodyFor(state.taskInventoryFor(cloneId).single { it.isNotecard }))

        assertNotNull(state.redo())
        assertEquals(cowNoteAssetId, state.taskInventoryFor(cloneId).single { it.isNotecard }.assetId)
        assertEquals(editedNote, state.taskAssetTextFor(cowNoteAssetId))
        assertEquals(originalNote, backend.taskNotecardBodyFor(state.taskInventoryFor(sourceId).single { it.isNotecard }))
    }

    @Test
    fun importedPfsWithSharedAssetsIsolatesEditsAndPreservesDeduplication() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller1 = OfflineBuildStudioController(
            filesDir = tempFilesDir,
            studioLocalAssetStore = StudioLocalAssetStore(
                projectDir = File(tempFilesDir, "assets_cow_1"),
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            ),
            tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
            scope = backgroundScope,
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            autosaveDebounceMs = 40L,
        )
        controller1.ensureLoaded()
        val backend1 = OfflineSceneBuildBackend(controller1.state)

        // Create a source prim with script + notecard and clone 2 copies (3 prims sharing 2 assets).
        assertTrue(backend1.rezPrim(PrimPreset.BOX))
        val sourceId = controller1.state.primarySelectedId!!
        val sharedScriptText = "// Shared array script\n"
        val sharedNoteText = "Shared array note"
        assertTrue(backend1.createTaskScript(sourceId, "ArrayScript"))
        assertTrue(backend1.createTaskNotecard(sourceId, "ArrayNote"))
        val srcScript = controller1.state.taskInventoryFor(sourceId).single { it.isScript }
        val srcNote = controller1.state.taskInventoryFor(sourceId).single { it.isNotecard }
        assertTrue(backend1.updateTaskScriptSource(sourceId, srcScript.itemId, sharedScriptText))
        assertTrue(backend1.updateTaskNotecardBody(sourceId, srcNote.itemId, sharedNoteText))
        assertTrue(controller1.state.createLinearArray(copies = 2, step = Vec3(2f, 0f, 0f)))

        // Export initial .pfs archive with pre-existing shared assetIds (deduplicated to 2 assets).
        val initialPfs = ByteArrayOutputStream()
        val initialExport = controller1.exportPfs(initialPfs, projectName = "Shared Array")
        assertEquals(2, initialExport.assetCount)

        // Import into a clean controller and edit only the second prim (first clone).
        val importDir = Files.createTempDirectory("offline-cow-import").toFile()
        val reimportDir = Files.createTempDirectory("offline-cow-reimport").toFile()
        try {
            val controller2 = OfflineBuildStudioController(
                filesDir = importDir,
                studioLocalAssetStore = StudioLocalAssetStore(
                    projectDir = File(importDir, "assets"),
                    pngCodec = MinimalRgbaPngCodec,
                    autoLoad = false,
                ),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 40L,
            )
            controller2.ensureLoaded()
            val _ = controller2.importPfs(ByteArrayInputStream(initialPfs.toByteArray()))
            val backend2 = OfflineSceneBuildBackend(controller2.state)

            val importedPrims = controller2.state.primsSnapshot()
            assertEquals(3, importedPrims.size)
            val prim0 = importedPrims[0]
            val prim1 = importedPrims[1]
            val prim2 = importedPrims[2]

            // All 3 imported prims initially share the same script & notecard assetIds.
            val sharedImportedScriptId = controller2.state.taskInventoryFor(prim0.localId).single { it.isScript }.assetId!!
            val sharedImportedNoteId = controller2.state.taskInventoryFor(prim0.localId).single { it.isNotecard }.assetId!!
            assertEquals(sharedImportedScriptId, controller2.state.taskInventoryFor(prim1.localId).single { it.isScript }.assetId)
            assertEquals(sharedImportedScriptId, controller2.state.taskInventoryFor(prim2.localId).single { it.isScript }.assetId)
            assertEquals(sharedImportedNoteId, controller2.state.taskInventoryFor(prim1.localId).single { it.isNotecard }.assetId)
            assertEquals(sharedImportedNoteId, controller2.state.taskInventoryFor(prim2.localId).single { it.isNotecard }.assetId)

            // Edit prim1 only; prim0 and prim2 must remain unchanged and still deduplicated.
            val editedScriptText = "// Customized clone #1 script\n"
            val editedNoteText = "Customized clone #1 note"
            val prim1Script = controller2.state.taskInventoryFor(prim1.localId).single { it.isScript }
            val prim1Note = controller2.state.taskInventoryFor(prim1.localId).single { it.isNotecard }
            assertTrue(backend2.updateTaskScriptSource(prim1.localId, prim1Script.itemId, editedScriptText))
            assertTrue(backend2.updateTaskNotecardBody(prim1.localId, prim1Note.itemId, editedNoteText))

            assertNotEquals(sharedImportedScriptId, controller2.state.taskInventoryFor(prim1.localId).single { it.isScript }.assetId)
            assertNotEquals(sharedImportedNoteId, controller2.state.taskInventoryFor(prim1.localId).single { it.isNotecard }.assetId)
            assertEquals(sharedImportedScriptId, controller2.state.taskInventoryFor(prim0.localId).single { it.isScript }.assetId)
            assertEquals(sharedImportedScriptId, controller2.state.taskInventoryFor(prim2.localId).single { it.isScript }.assetId)
            assertEquals(sharedScriptText, backend2.taskScriptSourceFor(controller2.state.taskInventoryFor(prim0.localId).single { it.isScript }))
            assertEquals(sharedScriptText, backend2.taskScriptSourceFor(controller2.state.taskInventoryFor(prim2.localId).single { it.isScript }))
            assertEquals(editedScriptText, backend2.taskScriptSourceFor(controller2.state.taskInventoryFor(prim1.localId).single { it.isScript }))

            // Flush journal/autosave and verify recovery preserves distinct payloads.
            advanceTimeBy(100L)
            advanceUntilIdle()

            val recoveredController = OfflineBuildStudioController(
                filesDir = importDir,
                studioLocalAssetStore = StudioLocalAssetStore(
                    projectDir = File(importDir, "assets_recovered"),
                    pngCodec = MinimalRgbaPngCodec,
                    autoLoad = false,
                ),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 40L,
            )
            recoveredController.ensureLoaded()
            val recoveredBackend = OfflineSceneBuildBackend(recoveredController.state)
            val recoveredPrims = recoveredController.state.primsSnapshot()
            assertEquals(3, recoveredPrims.size)
            assertEquals(sharedScriptText, recoveredBackend.taskScriptSourceFor(recoveredController.state.taskInventoryFor(recoveredPrims[0].localId).single { it.isScript }))
            assertEquals(editedScriptText, recoveredBackend.taskScriptSourceFor(recoveredController.state.taskInventoryFor(recoveredPrims[1].localId).single { it.isScript }))
            assertEquals(sharedScriptText, recoveredBackend.taskScriptSourceFor(recoveredController.state.taskInventoryFor(recoveredPrims[2].localId).single { it.isScript }))
            assertEquals(sharedNoteText, recoveredBackend.taskNotecardBodyFor(recoveredController.state.taskInventoryFor(recoveredPrims[0].localId).single { it.isNotecard }))
            assertEquals(editedNoteText, recoveredBackend.taskNotecardBodyFor(recoveredController.state.taskInventoryFor(recoveredPrims[1].localId).single { it.isNotecard }))
            assertEquals(sharedNoteText, recoveredBackend.taskNotecardBodyFor(recoveredController.state.taskInventoryFor(recoveredPrims[2].localId).single { it.isNotecard }))

            // Export again: 4 assets total (2 deduplicated for prim0 & prim2, 2 new for prim1).
            val updatedPfs = ByteArrayOutputStream()
            val updatedExport = recoveredController.exportPfs(updatedPfs, projectName = "Shared Array Customized")
            assertEquals(4, updatedExport.assetCount)

            // Re-import into a clean controller and verify distinct + deduplicated payloads.
            val controller3 = OfflineBuildStudioController(
                filesDir = reimportDir,
                studioLocalAssetStore = StudioLocalAssetStore(
                    projectDir = File(reimportDir, "assets"),
                    pngCodec = MinimalRgbaPngCodec,
                    autoLoad = false,
                ),
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = backgroundScope,
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                autosaveDebounceMs = 40L,
            )
            controller3.ensureLoaded()
            val _ = controller3.importPfs(ByteArrayInputStream(updatedPfs.toByteArray()))
            val backend3 = OfflineSceneBuildBackend(controller3.state)
            val reimportedPrims = controller3.state.primsSnapshot()
            assertEquals(3, reimportedPrims.size)

            val r0Script = controller3.state.taskInventoryFor(reimportedPrims[0].localId).single { it.isScript }
            val r1Script = controller3.state.taskInventoryFor(reimportedPrims[1].localId).single { it.isScript }
            val r2Script = controller3.state.taskInventoryFor(reimportedPrims[2].localId).single { it.isScript }
            val r0Note = controller3.state.taskInventoryFor(reimportedPrims[0].localId).single { it.isNotecard }
            val r1Note = controller3.state.taskInventoryFor(reimportedPrims[1].localId).single { it.isNotecard }
            val r2Note = controller3.state.taskInventoryFor(reimportedPrims[2].localId).single { it.isNotecard }

            assertEquals(r0Script.assetId, r2Script.assetId)
            assertNotEquals(r0Script.assetId, r1Script.assetId)
            assertEquals(r0Note.assetId, r2Note.assetId)
            assertNotEquals(r0Note.assetId, r1Note.assetId)

            assertEquals(sharedScriptText, backend3.taskScriptSourceFor(r0Script))
            assertEquals(editedScriptText, backend3.taskScriptSourceFor(r1Script))
            assertEquals(sharedScriptText, backend3.taskScriptSourceFor(r2Script))
            assertEquals(sharedNoteText, backend3.taskNotecardBodyFor(r0Note))
            assertEquals(editedNoteText, backend3.taskNotecardBodyFor(r1Note))
            assertEquals(sharedNoteText, backend3.taskNotecardBodyFor(r2Note))
        } finally {
            val _ = importDir.deleteRecursively()
            val _ = reimportDir.deleteRecursively()
        }
    }

    @Test
    fun customFormatErrorReceivesNotecardSizeAndLockedObjectErrors() {
        val state = OfflineBuildStudioState()
        val seenErrors = mutableListOf<OfflineBuildError>()
        val backend = OfflineSceneBuildBackend(
            state = state,
            formatError = { error ->
                seenErrors += error
                "custom:${error::class.simpleName}"
            },
        )
        assertTrue(backend.rezPrim(PrimPreset.BOX))
        val prim = state.primarySelectedPrim()!!
        assertTrue(backend.createTaskNotecard(prim.localId, "Note"))
        val note = state.taskInventoryFor(prim.localId).single { it.isNotecard }

        val oversized = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 1)
        var sizeError: String? = null
        assertFalse(backend.updateTaskNotecardBody(prim.localId, note.itemId, oversized) { sizeError = it })
        assertEquals("custom:NotecardBodyTooLarge", sizeError)
        assertEquals(
            OfflineBuildError.NotecardBodyTooLarge(byteCount = NotecardParser.MAX_NOTECARD_BODY_BYTES + 1),
            seenErrors.last(),
        )

        val info = state.inspectInfoFor(prim.localId)!!
        assertTrue(
            backend.setObjectPermissionMask(
                localId = prim.localId,
                field = ObjectPermissionsLogic.FIELD_OWNER,
                newMask = info.ownerMask and InventoryPermissions.PERM_MOVE.inv(),
                previousMask = info.ownerMask,
            ),
        )
        var lockedError: String? = null
        assertFalse(backend.updateTaskNotecardBody(prim.localId, note.itemId, "ok") { lockedError = it })
        assertEquals("custom:LockedObject", lockedError)
        assertEquals(OfflineBuildError.LockedObject, seenErrors.last())
    }
}
