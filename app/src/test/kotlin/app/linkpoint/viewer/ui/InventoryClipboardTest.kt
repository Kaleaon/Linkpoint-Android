package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** Behavioral tests for the session inventory clipboard policy. */
class InventoryClipboardTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val customId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val nestedId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val trashedSubId = UUID.fromString("00000000-0000-4000-8000-0000000000cc")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-0000000000dd")
    private val libraryId = UUID.fromString("00000000-0000-4000-8000-0000000000ee")

    private fun item(
        id: String,
        parentId: UUID,
        assetType: Int = 7,
        invType: Int = 7,
        assetId: UUID? = null,
        ownerMask: Long = InventoryPermissions.PERM_CMT,
        name: String = "Item $id",
    ): InventoryItem = InventoryItem(
        id = UUID.fromString(id),
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "desc $id",
        assetId = assetId,
        ownerMask = ownerMask,
    )

    private val notecard = item("10000000-0000-4000-8000-000000000001", nestedId)
    private val noCopy = item(
        "10000000-0000-4000-8000-000000000002",
        nestedId,
        ownerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
    )
    private val linkToNotecard = item(
        "10000000-0000-4000-8000-000000000003",
        customId,
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 7,
        assetId = notecard.id,
    )
    private val trashed = item("10000000-0000-4000-8000-000000000004", trashedSubId)
    private val wornLink = item(
        "10000000-0000-4000-8000-000000000005",
        cofId,
        assetType = InventoryActionLogic.ASSET_LINK,
        assetId = notecard.id,
    )

    private fun state(): InventoryState {
        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(customId, rootId, "Builds", -1, 1),
            InventoryFolder(nestedId, customId, "Notes", -1, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(trashedSubId, trashId, "Old", -1, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            InventoryFolder(libraryId, null, "Library", 8, 1),
        ).associateBy { it.id }
        val items = mapOf(
            nestedId to listOf(notecard, noCopy),
            customId to listOf(linkToNotecard),
            trashedSubId to listOf(trashed),
            cofId to listOf(wornLink),
        )
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys,
            libraryRootId = libraryId,
        )
    }

    @Test
    fun copyCapturesItemOutsideTrashAndCurrentOutfitOnly() {
        val state = state()
        assertTrue(InventoryClipboardPolicy.canCopyToClipboard(state, notecard))
        assertTrue(InventoryClipboardPolicy.canCopyToClipboard(state, linkToNotecard))
        assertTrue(InventoryClipboardPolicy.canCopyToClipboard(state, noCopy))
        assertFalse(InventoryClipboardPolicy.canCopyToClipboard(state, trashed))
        assertFalse(InventoryClipboardPolicy.canCopyToClipboard(state, wornLink))
    }

    @Test
    fun pasteCopyRequiresOwnerCopyAndNonLink() {
        val state = state()
        assertTrue(
            InventoryClipboardPolicy.canPaste(
                state,
                customId,
                InventoryClipboardItem.from(notecard),
            ),
        )
        assertFalse(
            InventoryClipboardPolicy.canPaste(
                state,
                customId,
                InventoryClipboardItem.from(noCopy),
            ),
        )
        assertFalse(
            InventoryClipboardPolicy.canPaste(
                state,
                customId,
                InventoryClipboardItem.from(linkToNotecard),
            ),
        )
        assertFalse(InventoryClipboardPolicy.canPaste(state, customId, null))
    }

    @Test
    fun pasteTargetsExcludeTrashCurrentOutfitLibraryAndUnknown() {
        val state = state()
        val clipboard = InventoryClipboardItem.from(notecard)
        assertTrue(InventoryClipboardPolicy.canPaste(state, rootId, clipboard))
        assertTrue(InventoryClipboardPolicy.canPaste(state, nestedId, clipboard))
        assertFalse(InventoryClipboardPolicy.canPaste(state, trashId, clipboard))
        assertFalse(InventoryClipboardPolicy.canPaste(state, trashedSubId, clipboard))
        assertFalse(InventoryClipboardPolicy.canPaste(state, cofId, clipboard))
        assertFalse(InventoryClipboardPolicy.canPaste(state, libraryId, clipboard))
        assertFalse(InventoryClipboardPolicy.canPaste(state, UUID.randomUUID(), clipboard))
        assertFalse(InventoryClipboardPolicy.canPasteAsLink(state, trashId, clipboard))
    }

    @Test
    fun pasteAsLinkDirectItemTargetsItself() {
        val payload = InventoryClipboardPolicy.resolvePasteLinkTarget(
            state(),
            InventoryClipboardItem.from(notecard),
        )
        assertEquals(notecard.id, payload?.targetId)
        assertEquals(InventoryActionLogic.ASSET_LINK, payload?.assetType)
        assertEquals(notecard.invType, payload?.invType)
        assertEquals(notecard.name, payload?.name)
    }

    @Test
    fun pasteAsLinkUnwrapsLoadedLinkToOriginal() {
        val payload = InventoryClipboardPolicy.resolvePasteLinkTarget(
            state(),
            InventoryClipboardItem.from(linkToNotecard),
        )
        assertEquals(notecard.id, payload?.targetId)
        assertEquals(notecard.invType, payload?.invType)
        assertEquals(linkToNotecard.name, payload?.name)
    }

    @Test
    fun pasteAsLinkUnloadedLinkUsesAssetIdAndRejectsDegenerateTargets() {
        val state = state()
        val unloaded = InventoryClipboardItem(
            itemId = UUID.fromString("10000000-0000-4000-8000-000000000099"),
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            name = "Unloaded link",
            description = "",
            canOwnerCopy = true,
            assetId = notecard.id,
        )
        assertEquals(
            notecard.id,
            InventoryClipboardPolicy.resolvePasteLinkTarget(state, unloaded)?.targetId,
        )
        assertNull(
            InventoryClipboardPolicy.resolvePasteLinkTarget(
                state,
                unloaded.copy(assetId = unloaded.itemId),
            ),
        )
        assertNull(
            InventoryClipboardPolicy.resolvePasteLinkTarget(
                state,
                unloaded.copy(assetId = UUID(0L, 0L)),
            ),
        )
        assertNull(
            InventoryClipboardPolicy.resolvePasteLinkTarget(
                state,
                unloaded.copy(assetId = null),
            ),
        )
        assertNull(InventoryClipboardPolicy.resolvePasteLinkTarget(state, null))
    }

    @Test
    fun pasteAsLinkRejectsFolderLinkAndZeroUuid() {
        val state = state()
        val folderLink = InventoryClipboardItem(
            itemId = UUID.fromString("10000000-0000-4000-8000-000000000098"),
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            name = "Folder link",
            description = "",
            canOwnerCopy = true,
            assetId = customId,
        )
        assertNull(InventoryClipboardPolicy.resolvePasteLinkTarget(state, folderLink))
        assertNull(
            InventoryClipboardPolicy.resolvePasteLinkTarget(
                state,
                InventoryClipboardItem.from(notecard).copy(itemId = UUID(0L, 0L)),
            ),
        )
    }

    @Test
    fun clipboardClearsWhenCopiedItemOrAncestorFolderDeleted() {
        val state = state()
        val clipboard = InventoryClipboardItem.from(notecard)
        assertTrue(InventoryClipboardPolicy.shouldClearOnItemDeleted(clipboard, notecard.id))
        assertFalse(InventoryClipboardPolicy.shouldClearOnItemDeleted(clipboard, noCopy.id))
        assertFalse(InventoryClipboardPolicy.shouldClearOnItemDeleted(null, notecard.id))
        assertTrue(
            InventoryClipboardPolicy.shouldClearOnFolderDeleted(state, clipboard, nestedId),
        )
        assertTrue(
            InventoryClipboardPolicy.shouldClearOnFolderDeleted(state, clipboard, customId),
        )
        assertFalse(
            InventoryClipboardPolicy.shouldClearOnFolderDeleted(state, clipboard, trashId),
        )
        assertFalse(InventoryClipboardPolicy.shouldClearOnFolderDeleted(state, null, customId))
    }
}
