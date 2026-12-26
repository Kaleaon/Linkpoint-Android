package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.net.GridPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.UUID

class InventoryRezValidationTest {
    private val rootId = UUID(0L, 1L)
    private val objectsId = UUID(0L, 2L)
    private val trashId = UUID(0L, 3L)

    private fun baseInventory(
        items: Map<UUID, List<InventoryItem>> = emptyMap(),
    ): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
        ),
        items = items,
    )

    private fun sampleItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = objectsId,
        name: String = "Crate",
        assetType: Int = 6,
        invType: Int = 6,
        assetId: UUID? = UUID.randomUUID(),
        ownerMask: Long = 0x7FFFFFFFL,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
    )

    @Test
    fun validateRezInventoryItemBlocksWhenRlvaForbidsRez() {
        val item = sampleItem()
        val result = validateRezInventoryItem(
            item = item,
            canRez = false,
            inventory = baseInventory(),
            isPendingNoCopyRez = {
                fail("pending check should not run when RLVa blocks rez")
                false
            },
        )
        val invalid = result as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.BlockedByRlva)
        assertEquals(SessionNoticeReason.RlvaRezRestricted, invalid.typedReason)
        assertTrue(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsTrashedItemAndLinkToTrash() {
        val trashedObject = sampleItem(parentId = trashId, name = "Old Box")
        val linkToTrash = sampleItem(
            parentId = objectsId,
            name = "Shortcut",
            assetType = AT_LINK,
            invType = 6,
            assetId = trashedObject.id,
        )
        val inv = baseInventory(
            items = mapOf(
                trashId to listOf(trashedObject),
                objectsId to listOf(linkToTrash),
            ),
        )

        val directInvalid = validateRezInventoryItem(trashedObject, true, inv) { false } as RezItemValidation.Invalid
        assertTrue(directInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInTrashBeforeAction("Old Box", TrashBlockedAction.REZ),
            directInvalid.typedReason,
        )
        assertTrue(directInvalid.emitNoticeInResult)

        val linkInvalid = validateRezInventoryItem(linkToTrash, true, inv) { false } as RezItemValidation.Invalid
        assertTrue(linkInvalid.result is OutfitActionResult.Failed)
        assertEquals(
            SessionNoticeReason.ItemInTrashBeforeAction("Shortcut", TrashBlockedAction.REZ),
            linkInvalid.typedReason,
        )
        assertTrue(linkInvalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsUnsupportedAssetType() {
        val notecard = sampleItem(name = "Notes", assetType = 7, invType = 7)
        val invalid = validateRezInventoryItem(notecard, true, baseInventory()) { false } as RezItemValidation.Invalid
        assertEquals(
            OutfitActionResult.UnsupportedItem(assetType = 7, detail = "\"Notes\" cannot be rezzed in world."),
            invalid.result,
        )
        assertEquals(SessionNoticeReason.ItemCannotBeRezzed("Notes"), invalid.typedReason)
        assertFalse(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemRejectsUnloadedLink() {
        val unloadedLink = sampleItem(
            name = "Unloaded Link",
            assetType = AT_LINK,
            invType = 6,
            assetId = UUID.randomUUID(),
        )
        val invalid = validateRezInventoryItem(unloadedLink, true, baseInventory()) { false } as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.Failed)
        assertEquals(SessionNoticeReason.RezLinkOpenOriginalFolderFirst("Unloaded Link"), invalid.typedReason)
        assertFalse(invalid.emitNoticeInResult)
    }

    @Test
    fun validateRezInventoryItemBlocksDuplicatePendingNoCopyRezAndShortCircuitsForCopyable() {
        val noCopy = sampleItem(name = "Rare Chair", ownerMask = 0L)
        val pending = validateRezInventoryItem(noCopy, true, baseInventory()) { it == noCopy.id }
        val invalid = pending as RezItemValidation.Invalid
        assertTrue(invalid.result is OutfitActionResult.Failed)
        assertEquals(SessionNoticeReason.ItemAlreadyBeingRezzed("Rare Chair"), invalid.typedReason)
        assertTrue(invalid.emitNoticeInResult)

        val copyable = sampleItem(name = "Copyable Mesh", assetType = 49, invType = 6)
        val valid = validateRezInventoryItem(copyable, true, baseInventory()) {
            fail("pending check should short-circuit for copyable items")
            true
        }
        assertEquals(RezItemValidation.Valid(copyable), valid)
    }

    @Test
    fun isNoCopyRestoreToWorldBlockedForPlatformRespectsPermissionsOverrideAndPlatform() {
        val copyable = sampleItem(ownerMask = 0x7FFFFFFFL)
        val noCopy = sampleItem(ownerMask = 0L)

        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(copyable, allowNoCopyOverride = false, platform = GridPlatform.SECOND_LIFE))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = true, platform = GridPlatform.SECOND_LIFE))
        assertTrue(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.SECOND_LIFE))
        assertTrue(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.UNKNOWN))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.OPENSIM))
        assertFalse(isNoCopyRestoreToWorldBlockedForPlatform(noCopy, allowNoCopyOverride = false, platform = GridPlatform.LOCAL))
    }
}
