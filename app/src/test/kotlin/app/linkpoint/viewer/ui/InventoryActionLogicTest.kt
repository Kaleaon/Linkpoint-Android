package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class InventoryActionLogicTest {

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
    private val landmarksId = UUID.fromString("00000000-0000-4000-8000-000000000004")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-00000000000e")
    private val customFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val nestedCustomId = UUID.fromString("00000000-0000-4000-8000-0000000000bb")
    private val trashedSubfolderId = UUID.fromString("00000000-0000-4000-8000-0000000000cc")

    private val landmarkItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
        parentId = landmarksId,
        name = "clubhub Arrival",
        assetType = 3,
        invType = 3,
        description = "Live music venue",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
    )
    private val notecardItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
        parentId = nestedCustomId,
        name = "Builder Notes",
        assetType = 7,
        invType = 7,
        description = "UTF-8 instructions for skybox",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
    )
    private val trashedItem = InventoryItem(
        id = UUID.fromString("10000000-0000-4000-8000-000000000003"),
        parentId = trashedSubfolderId,
        name = "Discarded Texture",
        assetType = 0,
        invType = 0,
        description = "",
        assetId = UUID.fromString("20000000-0000-4000-8000-000000000003"),
    )

    private fun sampleState(): InventoryState {
        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
            InventoryFolder(landmarksId, rootId, "Landmarks", 3, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(customFolderId, rootId, "Builds", -1, 1),
            InventoryFolder(nestedCustomId, customFolderId, "Skyboxes", -1, 1),
            InventoryFolder(trashedSubfolderId, trashId, "Old Builds", -1, 1),
        ).associateBy { it.id }

        val items = mapOf(
            landmarksId to listOf(landmarkItem),
            nestedCustomId to listOf(notecardItem),
            trashedSubfolderId to listOf(trashedItem),
        )
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = setOf(rootId, landmarksId, nestedCustomId, trashedSubfolderId),
        )
    }

    @Test
    fun blankQueryShowsOnlyCurrentFolderWhileNonBlankSearchesAllLoadedFoldersAndItems() {
        val state = sampleState()

        val rootView = InventoryActionLogic.resolveVisibleEntries(state, rootId, "")
        assertFalse(rootView.isGlobalSearch)
        assertEquals(listOf("Builds", "Landmarks", "Notecards", "Textures", "Trash"), rootView.folders.map { it.name })
        assertTrue(rootView.items.isEmpty())

        // Searching "skybox" from root finds BOTH nested folder "Skyboxes" AND nested item matching description!
        val searchView = InventoryActionLogic.resolveVisibleEntries(state, rootId, "skybox")
        assertTrue(searchView.isGlobalSearch)
        assertEquals(listOf("Skyboxes"), searchView.folders.map { it.name })
        assertEquals(listOf("Builder Notes"), searchView.items.map { it.name })
        assertEquals("My Inventory / Builds / Skyboxes", state.folderBreadcrumb(nestedCustomId))
    }

    @Test
    fun primaryTapRoutesLandmarkAndNotecardToDedicatedModals() {
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM,
            InventoryActionLogic.primaryTapDecision(landmarkItem),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_NOTECARD_READER,
            InventoryActionLogic.primaryTapDecision(notecardItem),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW,
            InventoryActionLogic.primaryTapDecision(trashedItem),
        )
        val objectItem = trashedItem.copy(name = "Boxed Jacket", assetType = InventoryActionLogic.ASSET_OBJECT, invType = 6)
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET,
            InventoryActionLogic.primaryTapDecision(objectItem),
        )
    }

    @Test
    fun protectedSystemFoldersCannotBeRenamedMovedOrDeleted() {
        val state = sampleState()

        for (id in listOf(rootId, texturesId, notecardsId, landmarksId)) {
            val caps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[id]!!))
            assertTrue(caps.isProtectedSystemFolder)
            assertFalse(caps.canRename)
            assertFalse(caps.canMove)
            assertFalse(caps.canMoveToTrash)
            assertFalse(caps.canDeletePermanentlyWithConfirm)
            assertFalse(caps.canEmptyTrashWithConfirm)
        }

        val trashCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[trashId]!!))
        assertTrue(trashCaps.isProtectedSystemFolder)
        assertTrue(trashCaps.isTrashRootFolder)
        assertTrue(trashCaps.canEmptyTrashWithConfirm)
        assertFalse(trashCaps.canRename)
        assertFalse(trashCaps.canMove)
        assertFalse(trashCaps.canDeletePermanentlyWithConfirm)
    }

    @Test
    fun outfitFoldersAreEditableWhileSystemOutfitContainersRemainProtected() {
        val currentOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000048")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val trashedOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000147")
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                currentOutfitId to InventoryFolder(currentOutfitId, rootId, "Current Outfit", 46, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                outfitFolderId to InventoryFolder(outfitFolderId, myOutfitsId, "Evening Wear", 47, 1),
                trashedOutfitId to InventoryFolder(trashedOutfitId, trashId, "Old Outfit", 47, 1),
            ),
        )

        for (sysId in listOf(currentOutfitId, myOutfitsId)) {
            val caps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[sysId]!!))
            assertTrue("System outfit container $sysId must stay protected", caps.isProtectedSystemFolder)
            assertFalse(caps.canRename)
            assertFalse(caps.canMove)
            assertFalse(caps.canMoveToTrash)
            assertFalse(caps.canDeletePermanentlyWithConfirm)
        }

        val activeOutfitCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[outfitFolderId]!!))
        assertFalse("FT_OUTFIT (47) folder must not be protected", activeOutfitCaps.isProtectedSystemFolder)
        assertTrue(activeOutfitCaps.canRename)
        assertTrue(activeOutfitCaps.canMove)
        assertTrue(activeOutfitCaps.canMoveToTrash)
        assertFalse(activeOutfitCaps.canDeletePermanentlyWithConfirm)

        val trashedOutfitCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[trashedOutfitId]!!))
        assertFalse(trashedOutfitCaps.isProtectedSystemFolder)
        assertTrue(trashedOutfitCaps.canRename)
        assertTrue(trashedOutfitCaps.canMove)
        assertFalse(trashedOutfitCaps.canMoveToTrash)
        assertTrue(trashedOutfitCaps.canDeletePermanentlyWithConfirm)
    }

    @Test
    fun itemsAndUserFoldersMoveToTrashFirstAndRequireTrashBeforePermanentDelete() {
        val state = sampleState()

        val activeFolderCaps = InventoryActionLogic.capabilitiesFor(
            state,
            InventoryTarget.Folder(state.folders[customFolderId]!!),
        )
        assertTrue(activeFolderCaps.canRename)
        assertTrue(activeFolderCaps.canMove)
        assertFalse("Folders do not support item copy", activeFolderCaps.canCopy)
        assertTrue(activeFolderCaps.canMoveToTrash)
        assertFalse("Active folder must move to Trash first", activeFolderCaps.canDeletePermanentlyWithConfirm)

        val trashedFolderCaps = InventoryActionLogic.capabilitiesFor(
            state,
            InventoryTarget.Folder(state.folders[trashedSubfolderId]!!),
        )
        assertFalse("Folder already in Trash should not offer Move to Trash", trashedFolderCaps.canMoveToTrash)
        assertFalse("Trashed folder cannot be copied", trashedFolderCaps.canCopy)
        assertTrue("Folder in Trash should allow confirmed permanent delete", trashedFolderCaps.canDeletePermanentlyWithConfirm)

        val activeItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(notecardItem))
        assertTrue(activeItemCaps.canRename)
        assertTrue(activeItemCaps.canMove)
        assertTrue("Active non-link item must support Copy to Folder", activeItemCaps.canCopy)
        assertTrue(activeItemCaps.canMoveToTrash)
        assertFalse("Active item must move to Trash first", activeItemCaps.canDeletePermanentlyWithConfirm)

        val trashedItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedItem))
        assertFalse("Trashed item should not offer Copy to Folder", trashedItemCaps.canCopy)
        assertFalse(trashedItemCaps.canMoveToTrash)
        assertTrue(trashedItemCaps.canDeletePermanentlyWithConfirm)

        val linkItem = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000099"),
            parentId = customFolderId,
            name = "Notecard Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = notecardItem.id,
        )
        val linkItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(linkItem))
        assertFalse("Inventory links should not offer Copy to Folder", linkItemCaps.canCopy)
    }

    @Test
    fun eligibleMoveTargetsExcludeTrashAndSelfSubtree() {
        val state = sampleState()
        val targetsForBuilds = state.eligibleMoveTargets(movingFolderId = customFolderId).map { it.id }.toSet()

        assertTrue(rootId in targetsForBuilds)
        assertTrue(notecardsId in targetsForBuilds)
        assertFalse("Cannot move folder into itself", customFolderId in targetsForBuilds)
        assertFalse("Cannot move folder into its own descendant", nestedCustomId in targetsForBuilds)
        assertFalse("Move destination picker excludes Trash", trashId in targetsForBuilds)
        assertFalse("Move destination picker excludes subfolders inside Trash", trashedSubfolderId in targetsForBuilds)
    }

    @Test
    fun linkItemsResolveTypeLabelsWearabilityAndPrimaryTapTargets() {
        val state = sampleState()
        val loadedNotecardLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Builder Notes Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = notecardItem.id,
        )
        val unloadedClothLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000005"),
            parentId = customFolderId,
            name = "BoM Tattoo Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000005"),
            flags = 14,
        )
        val unloadedTextureLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000006"),
            parentId = customFolderId,
            name = "Unloaded Texture Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000006"),
        )

        assertEquals("Link", InventoryActionLogic.assetTypeLabel(InventoryActionLogic.ASSET_LINK))
        assertEquals("Folder link", InventoryActionLogic.assetTypeLabel(InventoryActionLogic.ASSET_LINK_FOLDER))
        assertEquals("Material", InventoryActionLogic.assetTypeLabel(InventoryActionLogic.ASSET_MATERIAL))
        assertEquals("Notecard link", InventoryActionLogic.assetTypeLabel(state, loadedNotecardLink))
        assertEquals("Clothing link", InventoryActionLogic.assetTypeLabel(state, unloadedClothLink))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, unloadedClothLink))
        assertFalse(InventoryActionLogic.isWearableOrAttachable(state, loadedNotecardLink))
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_NOTECARD_READER,
            InventoryActionLogic.primaryTapDecision(state, loadedNotecardLink),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET,
            InventoryActionLogic.primaryTapDecision(state, unloadedTextureLink),
        )
    }

    @Test
    fun notecardSaveGuardRequiresDirtyBodyForEditAndNonBlankTitleForCreate() {
        // Existing notecard: cannot save until body actually changes
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Hello world",
                initialBody = "Hello world",
                saving = false,
            ),
        )
        assertTrue(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Hello updated world",
                initialBody = "Hello world",
                saving = false,
            ),
        )
        // Disabled while saving
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Hello updated world",
                initialBody = "Hello world",
                saving = true,
            ),
        )
        // New notecard: requires non-blank title (even if body is empty)
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = true,
                title = "   ",
                body = "Draft text",
                initialBody = "",
                saving = false,
            ),
        )
        assertTrue(
            InventoryActionLogic.canSaveNotecard(
                isCreate = true,
                title = "New Note",
                body = "",
                initialBody = "",
                saving = false,
            ),
        )
    }

    @Test
    fun permissionSummaryAndGiveGatingReflectOwnerMask() {
        val noTransferJacket = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Cyber Jacket (Mesh)",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        assertEquals("Copy · Modify · No Transfer", InventoryActionLogic.permissionSummary(noTransferJacket))
        assertFalse(InventoryActionLogic.canGiveItem(noTransferJacket))

        val transferableGift = noTransferJacket.copy(
            ownerMask = InventoryItem.PERM_TRANSFER,
        )
        assertEquals("No Copy · No Modify · Transfer", InventoryActionLogic.permissionSummary(transferableGift))
        assertTrue(InventoryActionLogic.canGiveItem(transferableGift))

        val linkItem = transferableGift.copy(assetType = InventoryActionLogic.ASSET_LINK)
        assertFalse("Links cannot be given directly", InventoryActionLogic.canGiveItem(linkItem))
    }

    @Test
    fun isItemAttachedChecksWornAttachmentIdsAndCofLinks() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val jacket = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Cyber Jacket (Mesh)",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = cofId,
            name = "Cyber Jacket (Mesh)",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = jacket.id,
        )
        val baseState = sampleState()
        assertFalse(InventoryActionLogic.isItemAttached(jacket, baseState, emptySet()))
        assertTrue(InventoryActionLogic.isItemAttached(jacket, baseState, setOf(jacket.id)))

        val stateWithCof = baseState.copy(
            folders = baseState.folders + (cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)),
            items = baseState.items + (cofId to listOf(cofLink)),
        )
        assertTrue(InventoryActionLogic.isItemAttached(jacket, stateWithCof, emptySet()))
    }
}
