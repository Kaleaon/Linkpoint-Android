package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventoryAncestorProtectionTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val protectedVaultId = UUID.fromString("00000000-0000-4000-8000-0000000000a1")
    private val nestedSubfolderId = UUID.fromString("00000000-0000-4000-8000-0000000000a2")
    private val nestedDemoFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000a3")
    private val siblingFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000a4")
    private val unprotectedDemoFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000a5")

    private val directProtectedItem = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000101"),
        parentId = protectedVaultId,
        name = "Vault Body",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
        ownerMask = InventoryItem.PERM_ALL,
    )
    private val nestedProtectedItem = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000102"),
        parentId = nestedSubfolderId,
        name = "Nested Dress DEMO",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
        ownerMask = InventoryItem.PERM_ALL,
    )
    private val unprotectedItem = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000103"),
        parentId = siblingFolderId,
        name = "Loose DEMO",
        assetType = 6,
        invType = 6,
        description = "",
        assetId = UUID.randomUUID(),
        ownerMask = InventoryItem.PERM_ALL,
    )

    private fun sampleState(protectedIds: Set<UUID> = setOf(protectedVaultId)): InventoryState = InventoryState(
        rootId = rootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            protectedVaultId to InventoryFolder(protectedVaultId, clothingId, "Vault", -1, 1),
            nestedSubfolderId to InventoryFolder(nestedSubfolderId, protectedVaultId, "Evening", -1, 1),
            nestedDemoFolderId to InventoryFolder(nestedDemoFolderId, protectedVaultId, "Gown (DEMO)", -1, 1),
            siblingFolderId to InventoryFolder(siblingFolderId, clothingId, "Temp", -1, 1),
            unprotectedDemoFolderId to InventoryFolder(unprotectedDemoFolderId, clothingId, "Jacket (DEMO)", -1, 1),
        ),
        items = mapOf(
            protectedVaultId to listOf(directProtectedItem),
            nestedSubfolderId to listOf(nestedProtectedItem),
            siblingFolderId to listOf(unprotectedItem),
        ),
        loaded = setOf(
            rootId,
            clothingId,
            trashId,
            protectedVaultId,
            nestedSubfolderId,
            nestedDemoFolderId,
            siblingFolderId,
            unprotectedDemoFolderId,
        ),
        userProtectedFolderIds = protectedIds,
    )

    @Test
    fun capabilitiesFor_blocksDestructiveAndShareActionsForNestedFoldersAndItems() {
        val state = sampleState()
        val nestedFolder = state.folders.getValue(nestedSubfolderId)
        val siblingFolder = state.folders.getValue(siblingFolderId)

        val nestedFolderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(nestedFolder))
        assertFalse(nestedFolderCaps.isUserProtectedFolder)
        assertTrue(nestedFolderCaps.hasProtectedAncestor)
        assertTrue(nestedFolderCaps.canCreateSubfolder)
        assertFalse(nestedFolderCaps.canRename)
        assertFalse(nestedFolderCaps.canMove)
        assertFalse(nestedFolderCaps.canMoveToTrash)
        assertFalse(nestedFolderCaps.canDeletePermanentlyWithConfirm)
        assertFalse(nestedFolderCaps.canShare)
        assertFalse(nestedFolderCaps.canUngroup)
        assertTrue(InventoryActionLogic.isProtectedForBulkDelete(state, nestedFolder))
        assertEquals(
            InventoryShareBlockedReason.USER_PROTECTED_FOLDER,
            InventoryActionLogic.shareValidationError(state, InventoryTarget.Folder(nestedFolder)),
        )

        val siblingFolderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(siblingFolder))
        assertFalse(siblingFolderCaps.hasProtectedAncestor)
        assertTrue(siblingFolderCaps.canRename)
        assertTrue(siblingFolderCaps.canMove)
        assertTrue(siblingFolderCaps.canMoveToTrash)
        assertTrue(siblingFolderCaps.canShare)
        assertFalse(InventoryActionLogic.isProtectedForBulkDelete(state, siblingFolder))
        assertNull(InventoryActionLogic.shareValidationError(state, InventoryTarget.Folder(siblingFolder)))

        for (protectedItem in listOf(directProtectedItem, nestedProtectedItem)) {
            val itemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(protectedItem))
            assertTrue(itemCaps.hasProtectedAncestor)
            assertFalse(itemCaps.canMoveToTrash)
            assertFalse(itemCaps.canDeletePermanentlyWithConfirm)
            assertFalse(itemCaps.canShare)
            assertTrue(itemCaps.canMove)
            assertEquals(
                InventoryShareBlockedReason.USER_PROTECTED_FOLDER,
                InventoryActionLogic.shareValidationError(state, InventoryTarget.Item(protectedItem)),
            )
        }

        val unprotectedItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(unprotectedItem))
        assertFalse(unprotectedItemCaps.hasProtectedAncestor)
        assertTrue(unprotectedItemCaps.canMoveToTrash)
        assertTrue(unprotectedItemCaps.canShare)
        assertNull(InventoryActionLogic.shareValidationError(state, InventoryTarget.Item(unprotectedItem)))
    }

    @Test
    fun bulkCapabilitiesAndDemoTrashPlanner_skipNestedProtectedTargets() {
        val state = sampleState()
        val nestedDemoFolder = state.folders.getValue(nestedDemoFolderId)
        val unprotectedDemoFolder = state.folders.getValue(unprotectedDemoFolderId)

        val bulkWithNestedItem = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Item(unprotectedItem),
                InventoryTarget.Item(nestedProtectedItem),
            ),
        )
        assertTrue(bulkWithNestedItem.hasProtectedSelection)
        assertFalse(bulkWithNestedItem.canMoveToTrash)
        assertFalse(bulkWithNestedItem.canDeletePermanently)
        assertFalse(bulkWithNestedItem.canShare)

        val bulkWithNestedFolder = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Folder(unprotectedDemoFolder),
                InventoryTarget.Folder(nestedDemoFolder),
            ),
        )
        assertTrue(bulkWithNestedFolder.hasProtectedSelection)
        assertFalse(bulkWithNestedFolder.canMove)
        assertFalse(bulkWithNestedFolder.canMoveToTrash)
        assertFalse(bulkWithNestedFolder.canShare)

        val plan = InventoryActionLogic.planBulkDemoTrash(
            state = state,
            targets = listOf(
                InventoryTarget.Folder(nestedDemoFolder),
                InventoryTarget.Folder(unprotectedDemoFolder),
                InventoryTarget.Item(nestedProtectedItem),
                InventoryTarget.Item(unprotectedItem),
            ),
        )
        assertEquals(listOf(unprotectedDemoFolderId), plan.folderIds)
        assertEquals(listOf(unprotectedItem.id), plan.itemIds)
        assertEquals(2, plan.skippedCount)
    }

    @Test
    fun capabilitiesFor_disablesRezAndRestoreForProtectedOrWornNoCopyItemsAndLinks() {
        val protectedNoCopy = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000201"),
            parentId = nestedSubfolderId,
            name = "Protected NoCopy Relic",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val linkToProtectedNoCopy = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000202"),
            parentId = siblingFolderId,
            name = "Link To Protected NoCopy",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = protectedNoCopy.id,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val linkToProtectedCopyable = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000203"),
            parentId = siblingFolderId,
            name = "Link To Protected Copyable",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = nestedProtectedItem.id,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val wornNoCopy = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000204"),
            parentId = siblingFolderId,
            name = "Worn NoCopy HUD",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val linkToWornNoCopy = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000205"),
            parentId = siblingFolderId,
            name = "Link To Worn NoCopy HUD",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = wornNoCopy.id,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val wornCopyable = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000206"),
            parentId = siblingFolderId,
            name = "Worn Copyable HUD",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_ALL,
        )

        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                nestedSubfolderId to (base.items[nestedSubfolderId].orEmpty() + protectedNoCopy),
                siblingFolderId to (
                    base.items[siblingFolderId].orEmpty() + listOf(
                        linkToProtectedNoCopy,
                        linkToProtectedCopyable,
                        wornNoCopy,
                        linkToWornNoCopy,
                        wornCopyable,
                    )
                    ),
            ),
        )
        val activeWornIds = setOf(wornNoCopy.id, wornCopyable.id)

        // Protected no-copy item and link targeting it cannot be rezzed or restored
        for (target in listOf(protectedNoCopy, linkToProtectedNoCopy)) {
            val caps = InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Item(target),
                activeWornItemIds = activeWornIds,
            )
            assertFalse("Expected canRez=false for ${target.name}", caps.canRez)
            assertFalse("Expected canRestoreToLastPosition=false for ${target.name}", caps.canRestoreToLastPosition)
        }

        // Actively worn no-copy item and link targeting it cannot be rezzed or restored
        for (target in listOf(wornNoCopy, linkToWornNoCopy)) {
            val caps = InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Item(target),
                activeWornItemIds = activeWornIds,
            )
            assertFalse("Expected canRez=false for ${target.name}", caps.canRez)
            assertFalse("Expected canRestoreToLastPosition=false for ${target.name}", caps.canRestoreToLastPosition)
        }

        // Copyable protected item, link to copyable protected item, and worn copyable item remain rezzable and restorable
        for (target in listOf(nestedProtectedItem, linkToProtectedCopyable, wornCopyable)) {
            val caps = InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Item(target),
                activeWornItemIds = activeWornIds,
            )
            assertTrue("Expected canRez=true for ${target.name}", caps.canRez)
            assertTrue("Expected canRestoreToLastPosition=true for ${target.name}", caps.canRestoreToLastPosition)
        }
    }
}
