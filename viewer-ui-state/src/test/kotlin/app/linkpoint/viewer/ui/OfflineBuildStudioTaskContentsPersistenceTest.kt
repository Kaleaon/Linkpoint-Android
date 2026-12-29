package app.linkpoint.viewer.ui

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.viewer.OfflineBuildStudioController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
