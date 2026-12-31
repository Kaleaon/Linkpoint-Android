package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class InventorySharePickerLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testItem(
        name: String,
        parentId: UUID,
        assetType: Int = InventoryActionLogic.ASSET_LANDMARK,
        ownerMask: Long = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        description: String = "",
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = parentId,
        name = name,
        assetId = UUID.randomUUID(),
        assetType = assetType,
        invType = 0,
        description = description,
        ownerMask = ownerMask,
    )

    private fun testFolder(
        id: UUID = UUID.randomUUID(),
        parentId: UUID?,
        name: String,
        typeDefault: Int = -1,
    ): InventoryFolder = InventoryFolder(
        id = id,
        parentId = parentId,
        name = name,
        typeDefault = typeDefault,
        version = 1,
    )

    @Test
    fun canOpenForRecipientBlocksDisconnectedNullAndSelf() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        assertTrue(InventorySharePickerLogic.canOpenForRecipient(isConnected = true, selfId = selfId, recipientId = peerId))
        assertFalse(InventorySharePickerLogic.canOpenForRecipient(isConnected = false, selfId = selfId, recipientId = peerId))
        assertFalse(InventorySharePickerLogic.canOpenForRecipient(isConnected = true, selfId = selfId, recipientId = selfId))
        assertFalse(InventorySharePickerLogic.canOpenForRecipient(isConnected = true, selfId = selfId, recipientId = Messages.NULL_UUID))
    }

    @Test
    fun evaluateItemEnforcesTransferLinkTrashCurrentOutfitLibraryAndNoCopyRules() {
        val rootId = UUID.randomUUID()
        val userFolderId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val userFolder = testFolder(id = userFolderId, parentId = rootId, name = "Gifts", typeDefault = -1)
        val trash = testFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14)
        val cof = testFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library", typeDefault = 8)

        val copyTransferItem = testItem("Welcome Landmark", userFolderId)
        val noCopyTransferItem = testItem(
            "Rare Sculpture",
            userFolderId,
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val noTransferItem = testItem(
            "Personal HUD",
            userFolderId,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        val linkItem = testItem(
            "Outfit Link",
            userFolderId,
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val trashItem = testItem("Old Notecard", trashId)
        val cofItem = testItem("Worn Jacket", cofId)
        val libraryItem = testItem("Library Texture", libRootId)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to root,
                userFolderId to userFolder,
                trashId to trash,
                cofId to cof,
                libRootId to libRoot,
            ),
            items = mapOf(
                userFolderId to listOf(copyTransferItem, noCopyTransferItem, noTransferItem, linkItem),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
                libRootId to listOf(libraryItem),
            ),
            loaded = setOf(rootId, userFolderId, trashId, cofId, libRootId),
        )

        val okEval = InventorySharePickerLogic.evaluateItem(state, copyTransferItem)
        assertTrue(okEval.canShare)
        assertFalse(okEval.requiresNoCopyConfirm)
        assertNull(okEval.blockedReason)

        val noCopyEval = InventorySharePickerLogic.evaluateItem(state, noCopyTransferItem)
        assertTrue(noCopyEval.canShare)
        assertTrue(noCopyEval.requiresNoCopyConfirm)
        assertNull(noCopyEval.blockedReason)

        val noTransEval = InventorySharePickerLogic.evaluateItem(state, noTransferItem)
        assertFalse(noTransEval.canShare)
        assertEquals(InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM, noTransEval.blockedReason)

        val linkEval = InventorySharePickerLogic.evaluateItem(state, linkItem)
        assertFalse(linkEval.canShare)
        assertEquals(InventoryShareBlockedReason.LINK_ITEM, linkEval.blockedReason)

        val trashEval = InventorySharePickerLogic.evaluateItem(state, trashItem)
        assertFalse(trashEval.canShare)
        assertEquals(InventoryShareBlockedReason.TRASH_ITEM, trashEval.blockedReason)

        val cofEval = InventorySharePickerLogic.evaluateItem(state, cofItem)
        assertFalse(cofEval.canShare)
        assertEquals(InventoryShareBlockedReason.CURRENT_OUTFIT_ITEM, cofEval.blockedReason)

        val libEval = InventorySharePickerLogic.evaluateItem(state, libraryItem)
        assertFalse(libEval.canShare)
        assertEquals(InventoryShareBlockedReason.LIBRARY_ITEM, libEval.blockedReason)
    }

    @Test
    fun evaluateFolderDetectsUnloadedSubtreeNoCopyAndRestrictedFolders() {
        val rootId = UUID.randomUUID()
        val cleanFolderId = UUID.randomUUID()
        val unloadedParentId = UUID.randomUUID()
        val unloadedChildId = UUID.randomUUID()
        val restrictedFolderId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val cleanFolder = testFolder(id = cleanFolderId, parentId = rootId, name = "Gift Box", typeDefault = -1)
        val unloadedParent = testFolder(id = unloadedParentId, parentId = rootId, name = "Pending Pack", typeDefault = -1)
        val unloadedChild = testFolder(id = unloadedChildId, parentId = unloadedParentId, name = "Nested", typeDefault = -1)
        val restrictedFolder = testFolder(id = restrictedFolderId, parentId = rootId, name = "Mixed Pack", typeDefault = -1)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library", typeDefault = 8)
        val trash = testFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14)
        val cof = testFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46)

        val noCopyItem = testItem("Unique Token", cleanFolderId, ownerMask = InventoryItem.PERM_TRANSFER)
        val noTransItem = testItem("Bound Item", restrictedFolderId, ownerMask = InventoryItem.PERM_COPY)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to root,
                cleanFolderId to cleanFolder,
                unloadedParentId to unloadedParent,
                unloadedChildId to unloadedChild,
                restrictedFolderId to restrictedFolder,
                libRootId to libRoot,
                trashId to trash,
                cofId to cof,
            ),
            items = mapOf(
                cleanFolderId to listOf(noCopyItem),
                restrictedFolderId to listOf(noTransItem),
            ),
            loaded = setOf(rootId, cleanFolderId, unloadedParentId, restrictedFolderId, libRootId, trashId, cofId),
        )

        val cleanEval = InventorySharePickerLogic.evaluateFolder(state, cleanFolder)
        assertTrue(cleanEval.canShare)
        assertTrue(cleanEval.requiresNoCopyConfirm)
        assertFalse(cleanEval.hasUnloadedSubtree)

        val unloadedEval = InventorySharePickerLogic.evaluateFolder(state, unloadedParent)
        assertTrue(unloadedEval.canShare)
        assertTrue(unloadedEval.hasUnloadedSubtree)

        val restrictedEval = InventorySharePickerLogic.evaluateFolder(state, restrictedFolder)
        assertFalse(restrictedEval.canShare)
        assertEquals(
            InventoryShareBlockedReason.FOLDER_CONTAINS_NON_TRANSFERABLE,
            restrictedEval.blockedReason,
        )

        val libEval = InventorySharePickerLogic.evaluateFolder(state, libRoot)
        assertFalse(libEval.canShare)
        assertEquals(InventoryShareBlockedReason.LIBRARY_FOLDER, libEval.blockedReason)

        val trashEval = InventorySharePickerLogic.evaluateFolder(state, trash)
        assertFalse(trashEval.canShare)
        assertEquals(InventoryShareBlockedReason.SYSTEM_FOLDER, trashEval.blockedReason)

        val cofEval = InventorySharePickerLogic.evaluateFolder(state, cof)
        assertFalse(cofEval.canShare)
        assertEquals(InventoryShareBlockedReason.SYSTEM_FOLDER, cofEval.blockedReason)
    }

    @Test
    fun allShareBlockedReasonsMapToDistinctStringResources() {
        val ids = InventoryShareBlockedReason.entries.map { it.messageResId }
        assertEquals(InventoryShareBlockedReason.entries.size, ids.toSet().size)
        assertTrue(ids.all { it != 0 })
    }

    @Test
    fun canOpenForRecipientAndEvaluationsBlockWhenRlvaDisallowsShare() {
        val selfId = UUID.randomUUID()
        val recipientId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val folderId = UUID.randomUUID()

        assertTrue(
            InventorySharePickerLogic.canOpenForRecipient(
                isConnected = true,
                selfId = selfId,
                recipientId = recipientId,
                rlvaAllowsShare = true,
            ),
        )
        assertFalse(
            InventorySharePickerLogic.canOpenForRecipient(
                isConnected = true,
                selfId = selfId,
                recipientId = recipientId,
                rlvaAllowsShare = false,
            ),
        )

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val userFolder = testFolder(id = folderId, parentId = rootId, name = "Gifts", typeDefault = -1)
        val item = testItem("Gift Box", folderId)
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to root, folderId to userFolder),
            items = mapOf(folderId to listOf(item)),
            loaded = setOf(rootId, folderId),
        )

        val blockedItem = InventorySharePickerLogic.evaluateItem(state, item, rlvaAllowsShare = false)
        assertFalse(blockedItem.canShare)
        assertEquals(InventoryShareBlockedReason.RLVA_RESTRICTED, blockedItem.blockedReason)

        val blockedFolder = InventorySharePickerLogic.evaluateFolder(state, userFolder, rlvaAllowsShare = false)
        assertFalse(blockedFolder.canShare)
        assertEquals(InventoryShareBlockedReason.RLVA_RESTRICTED, blockedFolder.blockedReason)
    }

    @Test
    fun evaluateItemAndFolderBlockActivelyWornNoCopyButAllowWornCopyable() {
        val rootId = UUID.randomUUID()
        val wornNoCopyFolderId = UUID.randomUUID()
        val wornCopyFolderId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val wornNoCopyFolder = testFolder(id = wornNoCopyFolderId, parentId = rootId, name = "Worn NoCopy", typeDefault = -1)
        val wornCopyFolder = testFolder(id = wornCopyFolderId, parentId = rootId, name = "Worn Copy", typeDefault = -1)

        val wornNoCopyItem = testItem(
            name = "NoCopy Jacket",
            parentId = wornNoCopyFolderId,
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val wornCopyItem = testItem(
            name = "Copy Jacket",
            parentId = wornCopyFolderId,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                wornNoCopyFolderId to wornNoCopyFolder,
                wornCopyFolderId to wornCopyFolder,
            ),
            items = mapOf(
                wornNoCopyFolderId to listOf(wornNoCopyItem),
                wornCopyFolderId to listOf(wornCopyItem),
            ),
            loaded = setOf(rootId, wornNoCopyFolderId, wornCopyFolderId),
        )
        val activeWorn = setOf(wornNoCopyItem.id, wornCopyItem.id)

        val blockedItemEval = InventorySharePickerLogic.evaluateItem(
            state = state,
            item = wornNoCopyItem,
            activeWornItemIds = activeWorn,
        )
        assertFalse(blockedItemEval.canShare)
        assertEquals(InventoryShareBlockedReason.WORN_NO_COPY_ITEM, blockedItemEval.blockedReason)

        val blockedFolderEval = InventorySharePickerLogic.evaluateFolder(
            state = state,
            folder = wornNoCopyFolder,
            activeWornItemIds = activeWorn,
        )
        assertFalse(blockedFolderEval.canShare)
        assertEquals(InventoryShareBlockedReason.FOLDER_CONTAINS_WORN_NO_COPY, blockedFolderEval.blockedReason)

        val allowedItemEval = InventorySharePickerLogic.evaluateItem(
            state = state,
            item = wornCopyItem,
            activeWornItemIds = activeWorn,
        )
        assertTrue(allowedItemEval.canShare)
        assertNull(allowedItemEval.blockedReason)

        val allowedFolderEval = InventorySharePickerLogic.evaluateFolder(
            state = state,
            folder = wornCopyFolder,
            activeWornItemIds = activeWorn,
        )
        assertTrue(allowedFolderEval.canShare)
        assertNull(allowedFolderEval.blockedReason)
    }

    @Test
    fun filterEntriesBrowsesCurrentFolderAndSupportsGlobalSearch() {
        val rootId = UUID.randomUUID()
        val landmarksId = UUID.randomUUID()
        val notesId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val landmarks = testFolder(id = landmarksId, parentId = rootId, name = "Landmarks", typeDefault = 3)
        val notes = testFolder(id = notesId, parentId = rootId, name = "Notecards", typeDefault = 7)

        val beachLm = testItem("Sunset Beach", landmarksId, description = "Tropical cove")
        val clubNote = testItem("Club Rules", notesId, description = "Welcome info")

        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(rootId to root, landmarksId to landmarks, notesId to notes),
            items = mapOf(landmarksId to listOf(beachLm), notesId to listOf(clubNote)),
            loaded = setOf(rootId, landmarksId, notesId),
        )

        val browseRoot = InventorySharePickerLogic.filterEntries(state, rootId, "")
        assertFalse(browseRoot.isGlobalSearch)
        assertEquals(2, browseRoot.folders.size)
        assertTrue(browseRoot.items.isEmpty())

        val searchBeach = InventorySharePickerLogic.filterEntries(state, rootId, "sunset")
        assertTrue(searchBeach.isGlobalSearch)
        assertEquals(listOf(beachLm), searchBeach.items)

        val searchFolder = InventorySharePickerLogic.filterEntries(state, rootId, "notecard")
        assertTrue(searchFolder.isGlobalSearch)
        assertEquals(listOf(notes), searchFolder.folders)
    }

    @Test
    fun filterEntriesGlobalSearchExcludesLibraryTrashAndCurrentOutfit() {
        val rootId = UUID.randomUUID()
        val giftsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libSubId = UUID.randomUUID()
        val libOwnerId = UUID.randomUUID()
        val detachedLibParentId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val trashSubId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val cofSubId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val gifts = testFolder(id = giftsId, parentId = rootId, name = "Shared Beach Gifts", typeDefault = -1)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library Beach Root", typeDefault = 8)
        val libSub = testFolder(id = libSubId, parentId = libRootId, name = "Library Beach Sub", typeDefault = -1)
        val trash = testFolder(id = trashId, parentId = rootId, name = "Trash Beach", typeDefault = 14)
        val trashSub = testFolder(id = trashSubId, parentId = trashId, name = "Old Beach Box", typeDefault = -1)
        val cof = testFolder(id = cofId, parentId = rootId, name = "Current Outfit Beach", typeDefault = 46)
        val cofSub = testFolder(id = cofSubId, parentId = cofId, name = "Worn Beach Layer", typeDefault = -1)

        val personalItem = testItem("Personal Beach Towel", giftsId, description = "Beach gear")
        val libRootItem = testItem("Library Beach Ball", libRootId, description = "Beach toy")
        val libSubItem = testItem("Library Beach Chair", libSubId, description = "Beach seat")
        val detachedLibItem = testItem("Detached Library Beach Mat", detachedLibParentId, description = "Beach mat")
            .copy(ownerId = libOwnerId)
        val trashItem = testItem("Trashed Beach Hat", trashId, description = "Beach hat")
        val trashSubItem = testItem("Nested Trashed Beach Sandals", trashSubId, description = "Beach shoes")
        val cofItem = testItem("Worn Beach Jacket", cofId, description = "Beach wear")
        val cofSubItem = testItem("Nested Worn Beach Scarf", cofSubId, description = "Beach scarf")

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = mapOf(
                rootId to root,
                giftsId to gifts,
                libRootId to libRoot,
                libSubId to libSub,
                trashId to trash,
                trashSubId to trashSub,
                cofId to cof,
                cofSubId to cofSub,
            ),
            items = mapOf(
                giftsId to listOf(personalItem),
                libRootId to listOf(libRootItem),
                libSubId to listOf(libSubItem),
                detachedLibParentId to listOf(detachedLibItem),
                trashId to listOf(trashItem),
                trashSubId to listOf(trashSubItem),
                cofId to listOf(cofItem),
                cofSubId to listOf(cofSubItem),
            ),
            loaded = setOf(rootId, giftsId, libRootId, libSubId, trashId, trashSubId, cofId, cofSubId),
        )

        val results = InventorySharePickerLogic.filterEntries(state, rootId, "beach")
        assertTrue(results.isGlobalSearch)
        assertEquals(listOf(gifts), results.folders)
        assertEquals(listOf(personalItem), results.items)

        // Also verify behavior when libraryRootId is null (e.g. grid without a Library root).
        val noLibraryState = InventoryState(
            rootId = rootId,
            libraryRootId = null,
            libraryOwnerId = libOwnerId,
            folders = mapOf(
                rootId to root,
                giftsId to gifts,
                trashId to trash,
                cofId to cof,
            ),
            items = mapOf(
                giftsId to listOf(personalItem),
                detachedLibParentId to listOf(detachedLibItem),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
            ),
            loaded = setOf(rootId, giftsId, trashId, cofId),
        )
        val noLibraryResults = InventorySharePickerLogic.filterEntries(noLibraryState, rootId, "beach")
        assertTrue(noLibraryResults.isGlobalSearch)
        assertEquals(listOf(gifts), noLibraryResults.folders)
        assertEquals(listOf(personalItem), noLibraryResults.items)
    }

    @Test
    fun resolveActiveFolderIdFallsBackToRootForLibraryMissingAndNull() {
        val rootId = UUID.randomUUID()
        val giftsId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val libSubId = UUID.randomUUID()
        val missingId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val gifts = testFolder(id = giftsId, parentId = rootId, name = "Gifts", typeDefault = -1)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library", typeDefault = 8)
        val libSub = testFolder(id = libSubId, parentId = libRootId, name = "Textures", typeDefault = -1)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to root,
                giftsId to gifts,
                libRootId to libRoot,
                libSubId to libSub,
            ),
            loaded = setOf(rootId, giftsId, libRootId, libSubId),
        )

        assertEquals(giftsId, InventorySharePickerLogic.resolveActiveFolderId(state, giftsId))
        assertEquals(rootId, InventorySharePickerLogic.resolveActiveFolderId(state, null))
        assertEquals(rootId, InventorySharePickerLogic.resolveActiveFolderId(state, libRootId))
        assertEquals(rootId, InventorySharePickerLogic.resolveActiveFolderId(state, libSubId))
        assertEquals(rootId, InventorySharePickerLogic.resolveActiveFolderId(state, missingId))
    }

    @Test
    fun evaluateGroupNoticeAttachmentRequiresCopyAndTransferAndRejectsLinksLibraryTrashAndCurrentOutfit() {
        val rootId = UUID.randomUUID()
        val userFolderId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val userFolder = testFolder(id = userFolderId, parentId = rootId, name = "Events", typeDefault = -1)
        val trash = testFolder(id = trashId, parentId = rootId, name = "Trash", typeDefault = 14)
        val cof = testFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library", typeDefault = 8)

        val copyTransferItem = testItem(
            "Sunset Beach",
            userFolderId,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val noCopyTransferItem = testItem(
            "Rare Sculpture",
            userFolderId,
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        val copyNoTransferItem = testItem(
            "Personal HUD",
            userFolderId,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        val linkItem = testItem(
            "Outfit Link",
            userFolderId,
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val trashItem = testItem("Old Notecard", trashId)
        val cofItem = testItem("Worn Jacket", cofId)
        val libraryItem = testItem("Library Landmark", libRootId)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to root,
                userFolderId to userFolder,
                trashId to trash,
                cofId to cof,
                libRootId to libRoot,
            ),
            items = mapOf(
                userFolderId to listOf(copyTransferItem, noCopyTransferItem, copyNoTransferItem, linkItem),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
                libRootId to listOf(libraryItem),
            ),
            loaded = setOf(rootId, userFolderId, trashId, cofId, libRootId),
        )

        val okEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, copyTransferItem)
        assertTrue(okEval.canAttach)
        assertNull(okEval.blockedReason)

        val noCopyEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, noCopyTransferItem)
        assertFalse(noCopyEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.MISSING_COPY_OR_TRANSFER, noCopyEval.blockedReason)

        val noTransferEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, copyNoTransferItem)
        assertFalse(noTransferEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.MISSING_COPY_OR_TRANSFER, noTransferEval.blockedReason)

        val linkEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, linkItem)
        assertFalse(linkEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.LINK_ITEM, linkEval.blockedReason)

        val trashEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, trashItem)
        assertFalse(trashEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.TRASH_ITEM, trashEval.blockedReason)

        val cofEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, cofItem)
        assertFalse(cofEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.CURRENT_OUTFIT_ITEM, cofEval.blockedReason)

        val libEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(state, libraryItem)
        assertFalse(libEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.LIBRARY_ITEM, libEval.blockedReason)

        val rlvaValidationErr = InventoryActionLogic.groupNoticeAttachmentValidationError(
            state = state,
            item = copyTransferItem,
            rlvaAllowsShare = false,
        )
        assertEquals(GroupNoticeAttachmentBlockedReason.RLVA_RESTRICTED, rlvaValidationErr)

        val rlvaEval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(
            state = state,
            item = copyTransferItem,
            rlvaAllowsShare = false,
        )
        assertFalse(rlvaEval.canAttach)
        assertEquals(GroupNoticeAttachmentBlockedReason.RLVA_RESTRICTED, rlvaEval.blockedReason)
    }

    @Test
    fun filterEntriesOffMainThreadFindsItemsBeyond100CapAt50kItemsAndRunsOffCallerThread() = runBlocking {
        val rootId = UUID(1L, 0L)
        val folders = LinkedHashMap<UUID, InventoryFolder>(502)
        val items = LinkedHashMap<UUID, List<InventoryItem>>(500)
        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        folders[rootId] = root

        var seq = 0L
        var targetItem: InventoryItem? = null
        for (f in 0 until 500) {
            val folderId = UUID(10L, f.toLong())
            folders[folderId] = testFolder(id = folderId, parentId = rootId, name = "Folder $f")
            val folderItems = ArrayList<InventoryItem>(100)
            for (i in 0 until 100) {
                val item = if (f == 499 && i == 99) {
                    testItem(
                        name = "Zebra Sunset Beach",
                        parentId = folderId,
                        description = "Special group event landmark",
                    ).also { targetItem = it }
                } else {
                    testItem(
                        name = "Alpha Item ${seq.toString().padStart(5, '0')}",
                        parentId = folderId,
                    )
                }
                val _ = folderItems.add(item)
                seq++
            }
            items[folderId] = folderItems
        }
        assertEquals(50_000L, seq)
        val expectedTarget = requireNotNull(targetItem)

        val state = InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
        )

        val callerThread = Thread.currentThread().name
        var workerThread: String? = null
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "picker-search-worker") }
        try {
            val dispatcher = executor.asCoroutineDispatcher()
            val byName = InventorySharePickerLogic.filterEntriesOffMainThread(
                state = state,
                currentFolderId = rootId,
                query = "sunset",
                dispatcher = dispatcher,
            )
            val byDescription = InventorySharePickerLogic.filterEntriesOffMainThread(
                state = state,
                currentFolderId = rootId,
                query = "event landmark",
                dispatcher = dispatcher,
            )
            kotlinx.coroutines.withContext(dispatcher) {
                workerThread = Thread.currentThread().name
            }

            assertTrue(byName.isGlobalSearch)
            assertEquals(listOf(expectedTarget), byName.items)
            assertEquals(listOf(expectedTarget), byDescription.items)
            assertTrue(
                "Expected picker-search-worker thread, got $workerThread",
                workerThread.orEmpty().startsWith("picker-search-worker"),
            )
            assertTrue(workerThread != callerThread)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun filterEntriesOffMainThreadMatchesSyncAndRunsOffCallerThread() = runBlocking {
        val rootId = UUID.randomUUID()
        val giftsId = UUID.randomUUID()
        val artId = UUID.randomUUID()
        val trashId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()

        val root = testFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8)
        val gifts = testFolder(id = giftsId, parentId = rootId, name = "zeta Sunset", typeDefault = -1)
        val art = testFolder(id = artId, parentId = rootId, name = "Alpha Sunset", typeDefault = -1)
        val trash = testFolder(id = trashId, parentId = rootId, name = "Trash Sunset", typeDefault = 14)
        val cof = testFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46)
        val libRoot = testFolder(id = libRootId, parentId = null, name = "Library Sunset", typeDefault = 8)

        val itemZ = testItem(name = "Zebra Sunset", parentId = giftsId, description = "Warm sky")
        val itemA = testItem(name = "amber Card", parentId = artId, description = "Sunset print")
        val trashItem = testItem(name = "Deleted Sunset", parentId = trashId)
        val cofItem = testItem(name = "Worn Sunset", parentId = cofId)
        val libItem = testItem(name = "Library Sunset", parentId = libRootId)

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to root,
                giftsId to gifts,
                artId to art,
                trashId to trash,
                cofId to cof,
                libRootId to libRoot,
            ),
            items = mapOf(
                giftsId to listOf(itemZ),
                artId to listOf(itemA),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
                libRootId to listOf(libItem),
            ),
            loaded = setOf(rootId, giftsId, artId, trashId, cofId, libRootId),
        )

        val callerThread = Thread.currentThread().name
        val workerThread = AtomicReference<String?>(null)
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread {
                workerThread.set(Thread.currentThread().name)
                runnable.run()
            }.apply { name = "share-picker-offload-worker" }
        }
        try {
            val dispatcher = executor.asCoroutineDispatcher()
            val syncResult = InventorySharePickerLogic.filterEntries(state, rootId, "SUNSET")
            val asyncResult = InventorySharePickerLogic.filterEntriesOffMainThread(
                state = state,
                currentFolderId = rootId,
                query = "SUNSET",
                dispatcher = dispatcher,
            )
            assertEquals(syncResult, asyncResult)
            assertTrue(asyncResult.isGlobalSearch)
            assertEquals(listOf(art, gifts), asyncResult.folders)
            assertEquals(listOf(itemA, itemZ), asyncResult.items)
            assertNotEquals(callerThread, workerThread.get())
        } finally {
            executor.shutdownNow()
        }
    }
}
