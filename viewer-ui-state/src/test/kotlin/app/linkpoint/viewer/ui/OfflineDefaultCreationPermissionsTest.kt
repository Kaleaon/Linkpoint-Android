package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.CategoryDefaultPermissions
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.PCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OfflineDefaultCreationPermissionsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun newPrimsAndFoliageStampConfiguredObjectPermissionsWithoutMutatingExistingItems() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)

        // Create an initial prim under DEFAULT permissions (Mod + Copy + Transfer).
        val initialPrim = state.createPrim()
        val initialInfo = state.inspectInfoFor(initialPrim.localId)!!
        assertEquals(DefaultCreationPermissions.DEFAULT.objects.nextOwnerMask, initialInfo.nextOwnerMask)
        assertEquals(0L, initialInfo.groupMask)
        assertEquals(0L, initialInfo.everyoneMask)

        // Configure Copy-only + Share with Group + Allow Everyone Copy for new objects.
        val copyOnlyObjects = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = true,
        )
        state.updateDefaultCreationPermissions(
            DefaultCreationPermissions(objects = copyOnlyObjects),
        )

        // Existing prim retains its original creation-time masks.
        val initialAfterUpdate = state.inspectInfoFor(initialPrim.localId)!!
        assertEquals(initialInfo.nextOwnerMask, initialAfterUpdate.nextOwnerMask)
        assertEquals(initialInfo.groupMask, initialAfterUpdate.groupMask)
        assertEquals(initialInfo.everyoneMask, initialAfterUpdate.everyoneMask)

        // Newly created prim via createPrim, createPrimFromPreset, rezPrim, and createFoliage inherit new masks.
        val secondPrim = state.createPrim()
        val presetPrim = state.createPrimFromPreset(PrimPreset.SPHERE)
        assertTrue(backend.rezPrim(PrimPreset.CYLINDER))
        val rezzedPrim = state.primarySelectedPrim()!!
        val tree = state.createFoliage(pcode = PCode.TREE, speciesId = 1)
        assertTrue(backend.rezFoliage(pcode = PCode.GRASS, speciesId = 0))
        val grass = state.primarySelectedPrim()!!

        for (created in listOf(secondPrim, presetPrim, rezzedPrim, tree, grass)) {
            val info = state.inspectInfoFor(created.localId)
            assertNotNull("Expected inspectInfo for ${created.localId}", info)
            assertEquals(InventoryPermissions.PERM_ALL, info!!.baseMask)
            assertEquals(InventoryPermissions.PERM_ALL, info.ownerMask)
            assertEquals(copyOnlyObjects.nextOwnerMask, info.nextOwnerMask)
            assertEquals(copyOnlyObjects.groupMask, info.groupMask)
            assertEquals(copyOnlyObjects.everyoneMask, info.everyoneMask)
        }
    }

    @Test
    fun undoAndRedoOfPrimAndFoliageCreationRestoreCreationTimePermissions() {
        val state = OfflineBuildStudioState()

        val copyOnly = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = false,
        )
        state.updateDefaultCreationPermissions(DefaultCreationPermissions(objects = copyOnly))

        val prim = state.createPrimFromPreset(PrimPreset.BOX)
        val tree = state.createFoliage(pcode = PCode.TREE, speciesId = 0)

        // Change defaults after creation to Transfer-only + Everyone Copy.
        val transferOnly = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = false,
            nextOwnerTransfer = true,
            shareWithGroup = false,
            allowEveryoneCopy = true,
        )
        state.updateDefaultCreationPermissions(DefaultCreationPermissions(objects = transferOnly))

        // Undo foliage and prim creation.
        assertNotNull(state.undo())
        assertNull(state.inspectInfoFor(tree.localId))
        assertNotNull(state.undo())
        assertNull(state.inspectInfoFor(prim.localId))

        // Redo restores both objects with their original creation-time masks (not the newer defaults).
        assertNotNull(state.redo())
        val redonePrimInfo = state.inspectInfoFor(prim.localId)!!
        assertEquals(copyOnly.nextOwnerMask, redonePrimInfo.nextOwnerMask)
        assertEquals(copyOnly.groupMask, redonePrimInfo.groupMask)
        assertEquals(copyOnly.everyoneMask, redonePrimInfo.everyoneMask)

        assertNotNull(state.redo())
        val redoneTreeInfo = state.inspectInfoFor(tree.localId)!!
        assertEquals(copyOnly.nextOwnerMask, redoneTreeInfo.nextOwnerMask)
        assertEquals(copyOnly.groupMask, redoneTreeInfo.groupMask)
        assertEquals(copyOnly.everyoneMask, redoneTreeInfo.everyoneMask)
    }

    @Test
    fun stagedScriptsAndNotecardsInheritCategoryPermissionsAndPreserveExistingItems() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val prim = state.createPrim()

        // Stage initial script and notecard with DEFAULT permissions.
        assertTrue(backend.createTaskScript(prim.localId, "InitialScript"))
        assertTrue(backend.createTaskNotecard(prim.localId, "InitialNote"))
        val initialScript = state.taskInventoryFor(prim.localId).single { it.name == "InitialScript" }
        val initialNote = state.taskInventoryFor(prim.localId).single { it.name == "InitialNote" }
        assertEquals(DefaultCreationPermissions.DEFAULT.scripts.nextOwnerMask, initialScript.nextOwnerMask)
        assertEquals(0L, initialScript.groupMask)
        assertEquals(0L, initialScript.everyoneMask)
        assertEquals(DefaultCreationPermissions.DEFAULT.notecards.nextOwnerMask, initialNote.nextOwnerMask)
        assertEquals(0L, initialNote.groupMask)
        assertEquals(0L, initialNote.everyoneMask)

        // Update scripts and notecards defaults independently.
        val scriptPerms = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = true,
            nextOwnerTransfer = false,
            shareWithGroup = true,
            allowEveryoneCopy = false,
        )
        val notePerms = CategoryDefaultPermissions(
            nextOwnerModify = true,
            nextOwnerCopy = false,
            nextOwnerTransfer = true,
            shareWithGroup = false,
            allowEveryoneCopy = true,
        )
        state.updateDefaultCreationPermissions(
            DefaultCreationPermissions(
                scripts = scriptPerms,
                notecards = notePerms,
            ),
        )

        assertTrue(backend.createTaskScript(prim.localId, "CopyOnlyScript"))
        assertTrue(backend.createTaskNotecard(prim.localId, "TransferOnlyNote"))

        val inventory = state.taskInventoryFor(prim.localId).associateBy { it.name }
        val newScript = inventory.getValue("CopyOnlyScript")
        assertEquals(scriptPerms.nextOwnerMask, newScript.nextOwnerMask)
        assertEquals(scriptPerms.groupMask, newScript.groupMask)
        assertEquals(scriptPerms.everyoneMask, newScript.everyoneMask)

        val newNote = inventory.getValue("TransferOnlyNote")
        assertEquals(notePerms.nextOwnerMask, newNote.nextOwnerMask)
        assertEquals(notePerms.groupMask, newNote.groupMask)
        assertEquals(notePerms.everyoneMask, newNote.everyoneMask)

        // Previously staged items keep their original masks.
        assertEquals(initialScript.nextOwnerMask, inventory.getValue("InitialScript").nextOwnerMask)
        assertEquals(initialScript.groupMask, inventory.getValue("InitialScript").groupMask)
        assertEquals(initialNote.nextOwnerMask, inventory.getValue("InitialNote").nextOwnerMask)
        assertEquals(initialNote.everyoneMask, inventory.getValue("InitialNote").everyoneMask)
    }

    @Test
    fun updateDefaultCreationPermissionsSanitizesInvalidNextOwnerCopyTransferOffState() {
        val state = OfflineBuildStudioState()
        val invalid = CategoryDefaultPermissions(
            nextOwnerModify = false,
            nextOwnerCopy = false,
            nextOwnerTransfer = false,
        )
        state.updateDefaultCreationPermissions(DefaultCreationPermissions(objects = invalid))

        val sanitizedObjects = state.defaultCreationPermissions.objects
        assertTrue(
            "Next Owner must retain at least Copy or Transfer",
            sanitizedObjects.nextOwnerCopy || sanitizedObjects.nextOwnerTransfer,
        )
        val mask = sanitizedObjects.nextOwnerMask
        assertTrue(
            (mask and (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER)) != 0L,
        )
    }
}
