package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryItemActionControllerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val clothingId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000005")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000006")
    private val customFolderId = UUID.fromString("00000000-0000-4000-8000-000000000007")

    private val shirtItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000011"),
        parentId = clothingId,
        name = "Blue Shirt",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 5,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000011"),
    )

    private val crateObject = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000012"),
        parentId = objectsId,
        name = "Wooden Crate",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000012"),
    )

    private val notecardItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000013"),
        parentId = customFolderId,
        name = "Readme Note",
        assetType = InventoryActionLogic.ASSET_NOTECARD,
        invType = 7,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000013"),
    )

    private val libraryTexture = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000014"),
        parentId = libraryRootId,
        name = "Library Brick",
        assetType = InventoryActionLogic.ASSET_TEXTURE,
        invType = 0,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000014"),
    )

    private val trashLinkToShirt = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000015"),
        parentId = trashId,
        name = "Trashed Shirt Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 5,
        description = "",
        assetId = shirtItem.id,
    )

    private val trashLinkToCrate = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000016"),
        parentId = trashId,
        name = "Trashed Crate Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 6,
        description = "",
        assetId = crateObject.id,
    )

    private val cofLinkToShirt = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000017"),
        parentId = cofId,
        name = "COF Shirt Link",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 5,
        description = "",
        assetId = shirtItem.id,
    )

    private val wornAttachment = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000018"),
        parentId = objectsId,
        name = "HUD Collar",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000018"),
    )

    private fun baseState(): InventoryState = InventoryState(
        rootId = rootId,
        libraryRootId = libraryRootId,
        folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            customFolderId to InventoryFolder(customFolderId, rootId, "Notes", -1, 1),
            libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
        ),
        items = linkedMapOf(
            clothingId to listOf(shirtItem),
            objectsId to listOf(crateObject, wornAttachment),
            customFolderId to listOf(notecardItem),
            libraryRootId to listOf(libraryTexture),
            trashId to listOf(trashLinkToShirt, trashLinkToCrate),
            cofId to listOf(cofLinkToShirt),
        ),
        loaded = setOf(rootId, objectsId, clothingId, trashId, cofId, customFolderId, libraryRootId),
    )

    private class FakeGateway(
        var inventory: InventoryState,
        var connected: Boolean = true,
        var outfitBusy: Boolean = false,
        var rlvaLocked: Boolean = false,
        var rlvaRezAllowed: Boolean = true,
        var rlvaShareAllowed: Boolean = true,
        var wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
        var wornAttachmentIds: Set<UUID> = emptySet(),
    ) : InventoryItemActionGateway {
        val wornCalls = mutableListOf<InventoryItem>()
        val rezzedCalls = mutableListOf<InventoryItem>()
        val prunedClipboardIds = mutableListOf<UUID>()
        val restoredFromTrashIds = mutableListOf<UUID>()

        private val executor = object : InventoryUndoExecutor {
            override fun currentInventory(): InventoryState = inventory

            override suspend fun renameFolder(folderId: UUID, newName: String) {
                val folder = inventory.folders[folderId] ?: error("Folder missing: $folderId")
                inventory = inventory.copy(folders = inventory.folders + (folderId to folder.copy(name = newName)))
            }

            override suspend fun renameItem(itemId: UUID, newName: String) {
                this@FakeGateway.renameItem(itemId, newName)
            }

            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                val folder = inventory.folders[folderId] ?: error("Folder missing: $folderId")
                inventory = inventory.copy(folders = inventory.folders + (folderId to folder.copy(parentId = destinationFolderId)))
            }

            override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) {
                moveItemInState(itemId, destinationFolderId)
            }

            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult {
                itemIds.forEach { moveItemInState(it, destinationFolderId) }
                return BulkInventoryResult(succeeded = itemIds.size, failed = 0)
            }

            override suspend fun trashFolder(folderId: UUID) = Unit

            override suspend fun trashItem(itemId: UUID) {
                this@FakeGateway.trashItem(itemId)
            }

            override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult {
                itemIds.forEach { this@FakeGateway.trashItem(it) }
                return BulkInventoryResult(succeeded = itemIds.size, failed = 0)
            }

            override suspend fun restoreFolderFromTrash(folderId: UUID): UUID = inventory.rootId!!

            override suspend fun restoreFromTrash(itemId: UUID): UUID {
                val fallbackDest = inventory.rootId!!
                restoredFromTrashIds.add(itemId)
                moveItemInState(itemId, fallbackDest)
                return fallbackDest
            }

            override suspend fun restoreBulkFromTrash(folderIds: List<UUID>, itemIds: List<UUID>): BulkInventoryResult {
                val fallbackDest = inventory.rootId!!
                itemIds.forEach {
                    restoredFromTrashIds.add(it)
                    moveItemInState(it, fallbackDest)
                }
                return BulkInventoryResult(succeeded = itemIds.size, failed = 0)
            }
        }

        private fun moveItemInState(itemId: UUID, destFolderId: UUID) {
            val item = inventory.findItem(itemId) ?: error("Item missing: $itemId")
            val updatedMap = inventory.items.toMutableMap()
            updatedMap[item.parentId] = (updatedMap[item.parentId] ?: emptyList()).filterNot { it.id == itemId }
            updatedMap[destFolderId] = (updatedMap[destFolderId] ?: emptyList()) + item.copy(parentId = destFolderId)
            inventory = inventory.copy(items = updatedMap)
        }

        override fun currentInventory(): InventoryState = inventory

        override fun currentWornWearables(): Map<WearableType, List<WornWearable>> = wornWearables

        override fun currentWornAttachmentIds(): Set<UUID> = wornAttachmentIds

        override fun isConnected(): Boolean = connected

        override fun isOutfitMutationBusy(): Boolean = outfitBusy

        override fun isInventoryLockedByRlva(): Boolean = rlvaLocked

        override fun rlvaAllowsRez(): Boolean = rlvaRezAllowed

        override fun rlvaAllowsShare(): Boolean = rlvaShareAllowed

        override fun isSecondLifeGrid(): Boolean = true

        override fun allowNoCopyRestoreToWorld(): Boolean = false

        override fun wearItemResult(item: InventoryItem, replace: Boolean): OutfitActionResult {
            wornCalls.add(item)
            return OutfitActionResult.Success(itemCount = 1)
        }

        override fun rezInventoryItemResult(item: InventoryItem): OutfitActionResult {
            rezzedCalls.add(item)
            return OutfitActionResult.Success(itemCount = 1)
        }

        override suspend fun renameItem(itemId: UUID, newName: String) {
            val updated = inventory.items.mapValues { (_, list) ->
                list.map { if (it.id == itemId) it.copy(name = newName) else it }
            }
            inventory = inventory.copy(items = updated)
        }

        override suspend fun trashItem(itemId: UUID) {
            val trash = inventory.trashFolderId() ?: error("No Trash folder")
            moveItemInState(itemId, trash)
        }

        override fun pruneClipboardOnItemDeleted(itemId: UUID) {
            prunedClipboardIds.add(itemId)
        }

        override fun undoExecutor(): InventoryUndoExecutor = executor
    }

    @Test
    fun rlvaInventoryLockBlocksAllActionsAndUndo() = runBlocking {
        val gateway = FakeGateway(inventory = baseState(), rlvaLocked = true)
        val undoCoordinator = InventoryUndoCoordinator()
        val controller = InventoryItemActionController(gateway, undoCoordinator)

        val elig = controller.evaluate(crateObject)
        assertTrue(elig.isInventoryLockedByRlva)
        assertFalse(elig.canWear)
        assertFalse(elig.canRez)
        assertFalse(elig.canRename)
        assertFalse(elig.canTrash)

        assertTrue(controller.wearItem(crateObject) is OutfitActionResult.Failed)
        assertTrue(controller.rezItem(crateObject) is OutfitActionResult.Failed)
        assertTrue(controller.renameItem(crateObject, "New Crate") is InventoryItemRenameResult.Blocked)
        assertTrue(controller.trashItem(crateObject) is InventoryItemTrashResult.Blocked)
        assertTrue(gateway.wornCalls.isEmpty())
        assertTrue(gateway.rezzedCalls.isEmpty())

        undoCoordinator.record(InventoryUndoCommand.Rename(crateObject.id, false, "Wooden Crate", "Other"))
        assertEquals(InventoryUndoOutcome.NothingToApply, controller.undoLastMutation())
    }

    @Test
    fun trashLinksAreBlockedFromResolvingToNonTrashedTargetsForWearAndRez() {
        val gateway = FakeGateway(inventory = baseState())
        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        val shirtLinkElig = controller.evaluate(trashLinkToShirt)
        assertTrue(shirtLinkElig.isInTrashOrTargetInTrash)
        assertFalse(shirtLinkElig.canWear)
        assertFalse(shirtLinkElig.canRez)
        assertFalse(shirtLinkElig.canTrash)
        assertTrue(controller.wearItem(trashLinkToShirt) is OutfitActionResult.Failed)
        assertTrue(gateway.wornCalls.isEmpty())

        val crateLinkElig = controller.evaluate(trashLinkToCrate)
        assertTrue(crateLinkElig.isInTrashOrTargetInTrash)
        assertFalse(crateLinkElig.canWear)
        assertFalse(crateLinkElig.canRez)
        assertFalse(crateLinkElig.canTrash)
        assertTrue(controller.rezItem(trashLinkToCrate) is OutfitActionResult.Failed)
        assertTrue(gateway.rezzedCalls.isEmpty())
    }

    @Test
    fun capabilityFilteringCoversLibraryNotecardCofWornAndRlvaRez() {
        val gateway = FakeGateway(
            inventory = baseState(),
            wornAttachmentIds = setOf(wornAttachment.id),
            rlvaRezAllowed = true,
        )
        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        // Library texture: not wearable, not rezzable, read-only (no rename/trash)
        val libElig = controller.evaluate(libraryTexture)
        assertFalse(libElig.canWear)
        assertFalse(libElig.canRez)
        assertFalse(libElig.canRename)
        assertFalse(libElig.canTrash)

        // Notecard: not wearable or rezzable, but renamable & trashable
        val noteElig = controller.evaluate(notecardItem)
        assertFalse(noteElig.canWear)
        assertFalse(noteElig.canRez)
        assertTrue(noteElig.canRename)
        assertTrue(noteElig.canTrash)

        // Current Outfit link: protected from rename & trash
        val cofElig = controller.evaluate(cofLinkToShirt)
        assertFalse(cofElig.canRename)
        assertFalse(cofElig.canTrash)

        // Actively worn attachment: wearable/rezzable when allowed, renamable, but blocked from Trash
        val wornElig = controller.evaluate(wornAttachment)
        assertTrue(wornElig.isActivelyWorn)
        assertTrue(wornElig.canWear)
        assertTrue(wornElig.canRez)
        assertTrue(wornElig.canRename)
        assertFalse(wornElig.canTrash)

        // RLVa @rez=n disables Rez while keeping Wear/Rename/Trash on eligible object
        gateway.rlvaRezAllowed = false
        val noRezElig = controller.evaluate(crateObject)
        assertTrue(noRezElig.canWear)
        assertFalse(noRezElig.canRez)
        assertTrue(noRezElig.canRename)
        assertTrue(noRezElig.canTrash)
        assertTrue(controller.rezItem(crateObject) is OutfitActionResult.Failed)
    }

    @Test
    fun renameAndTrashRecordSharedUndoPruneClipboardAndFallbackWhenPriorParentDisappears() = runBlocking {
        val gateway = FakeGateway(inventory = baseState())
        val undoCoordinator = InventoryUndoCoordinator()
        val controller = InventoryItemActionController(gateway, undoCoordinator)

        // Rename records InventoryUndoCommand.Rename and undo restores original name
        val renameResult = controller.renameItem(notecardItem, "Updated Note")
        assertTrue(renameResult is InventoryItemRenameResult.Renamed)
        assertEquals("Updated Note", gateway.inventory.findItem(notecardItem.id)?.name)
        assertTrue(undoCoordinator.state.value.peekUndo is InventoryUndoCommand.Rename)

        val renameUndo = controller.undoLastMutation()
        assertTrue(renameUndo is InventoryUndoOutcome.Applied)
        assertEquals("Readme Note", gateway.inventory.findItem(notecardItem.id)?.name)

        // Trash records InventoryUndoCommand.Trash and prunes clipboard
        val liveNotecard = gateway.inventory.findItem(notecardItem.id)!!
        val trashResult = controller.trashItem(liveNotecard)
        assertTrue(trashResult is InventoryItemTrashResult.Trashed)
        assertEquals(trashId, gateway.inventory.findItem(notecardItem.id)?.parentId)
        assertEquals(listOf(notecardItem.id), gateway.prunedClipboardIds)
        assertTrue(undoCoordinator.state.value.peekUndo is InventoryUndoCommand.Trash)

        // Remove original parent folder before Undo -> falls back to restoreFromTrash
        gateway.inventory = gateway.inventory.copy(
            folders = gateway.inventory.folders - customFolderId,
            items = gateway.inventory.items - customFolderId,
        )
        val trashUndo = controller.undoLastMutation()
        assertTrue(trashUndo is InventoryUndoOutcome.Applied)
        assertEquals(listOf(notecardItem.id), gateway.restoredFromTrashIds)
        assertEquals(rootId, gateway.inventory.findItem(notecardItem.id)?.parentId)
        assertNull(undoCoordinator.state.value.peekUndo)
    }

    @Test
    fun staleInspectorUndoUsesActualLiveNameAndParent() = runBlocking {
        val initial = baseState()
        val moved = notecardItem.copy(parentId = objectsId, name = "Live Note")
        val gateway = FakeGateway(
            inventory = initial.copy(
                items = initial.items + (customFolderId to emptyList<InventoryItem>()) +
                    (objectsId to (initial.items[objectsId].orEmpty() + moved)),
            ),
        )
        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        // The inspector still retains the original name and parent.
        assertTrue(controller.renameItem(notecardItem, "Updated Note") is InventoryItemRenameResult.Renamed)
        assertTrue(controller.undoLastMutation() is InventoryUndoOutcome.Applied)
        assertEquals("Live Note", gateway.inventory.findItem(notecardItem.id)?.name)

        assertTrue(controller.trashItem(notecardItem) is InventoryItemTrashResult.Trashed)
        assertTrue(controller.undoLastMutation() is InventoryUndoOutcome.Applied)
        assertEquals(objectsId, gateway.inventory.findItem(notecardItem.id)?.parentId)
    }

    @Test
    fun undoLastMutationWithExpectedCommandSkipsWhenSupersededAndAppliesWhenTopMatches() = runBlocking {
        val gateway = FakeGateway(inventory = baseState())
        val undoCoordinator = InventoryUndoCoordinator()
        val controller = InventoryItemActionController(gateway, undoCoordinator)

        val firstRename = controller.renameItem(notecardItem, "Updated Note") as InventoryItemRenameResult.Renamed
        val firstCommand = requireNotNull(firstRename.undoCommand)

        val secondRename = controller.renameItem(crateObject, "Newer Crate") as InventoryItemRenameResult.Renamed
        val secondCommand = requireNotNull(secondRename.undoCommand)

        // Stale expectedCommand does not revert the newer mutation or pop the stack
        val staleOutcome = controller.undoLastMutation(expectedCommand = firstCommand)
        assertEquals(InventoryUndoOutcome.NothingToApply, staleOutcome)
        assertEquals("Newer Crate", gateway.inventory.findItem(crateObject.id)?.name)
        assertEquals("Updated Note", gateway.inventory.findItem(notecardItem.id)?.name)
        assertEquals(secondCommand, undoCoordinator.state.value.peekUndo)

        // Matching expectedCommand applies the inverse mutation
        val matchingOutcome = controller.undoLastMutation(expectedCommand = secondCommand)
        assertTrue(matchingOutcome is InventoryUndoOutcome.Applied)
        assertEquals("Wooden Crate", gateway.inventory.findItem(crateObject.id)?.name)
        assertEquals(firstCommand, undoCoordinator.state.value.peekUndo)

        // Cleared undo stack returns NothingToApply for a previously recorded command
        undoCoordinator.clear()
        val clearedOutcome = controller.undoLastMutation(expectedCommand = firstCommand)
        assertEquals(InventoryUndoOutcome.NothingToApply, clearedOutcome)
        assertEquals("Updated Note", gateway.inventory.findItem(notecardItem.id)?.name)
    }

    @Test
    fun trashItemPassesPreDeleteInventoryStateToClipboardPrune() = runBlocking {
        val initialState = baseState()
        val capturedPruneStates = mutableListOf<Pair<UUID, InventoryState?>>()
        val delegate = FakeGateway(inventory = initialState)
        val gateway = object : InventoryItemActionGateway by delegate {
            override fun pruneClipboardOnItemDeleted(itemId: UUID, preDeleteState: InventoryState?) {
                capturedPruneStates.add(itemId to preDeleteState)
                delegate.pruneClipboardOnItemDeleted(itemId)
            }
        }
        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        val result = controller.trashItem(notecardItem)
        assertTrue(result is InventoryItemTrashResult.Trashed)
        assertEquals(1, capturedPruneStates.size)
        val (prunedId, preDeleteState) = capturedPruneStates.single()
        assertEquals(notecardItem.id, prunedId)
        assertEquals(customFolderId, preDeleteState?.findItem(notecardItem.id)?.parentId)
        assertEquals(trashId, delegate.inventory.findItem(notecardItem.id)?.parentId)
    }

    @Test
    fun canRezRequiresConnectedIdleAndUnrestrictedRlva() {
        val gateway = FakeGateway(inventory = baseState())
        val controller = InventoryItemActionController(gateway, InventoryUndoCoordinator())

        val baseline = controller.evaluate(crateObject)
        assertTrue(baseline.isRezEligible)
        assertTrue(baseline.canRez)

        // Offline blocks live rez/restore/unpack while static eligibility remains true
        gateway.connected = false
        val offline = controller.evaluate(crateObject)
        assertTrue(offline.isRezEligible)
        assertFalse(offline.canRez)

        // Busy mutation blocks live rez/restore/unpack while connected
        gateway.connected = true
        val busy = controller.evaluate(crateObject, isBusy = true)
        assertTrue(busy.isRezEligible)
        assertFalse(busy.canRez)

        // RLVa @showinv=n blocks both static and live rez eligibility
        gateway.rlvaLocked = true
        val showInvLocked = controller.evaluate(crateObject)
        assertFalse(showInvLocked.isRezEligible)
        assertFalse(showInvLocked.canRez)

        // RLVa @rez=n blocks both static and live rez eligibility
        gateway.rlvaLocked = false
        gateway.rlvaRezAllowed = false
        val rezRestricted = controller.evaluate(crateObject)
        assertFalse(rezRestricted.isRezEligible)
        assertFalse(rezRestricted.canRez)
    }
}
