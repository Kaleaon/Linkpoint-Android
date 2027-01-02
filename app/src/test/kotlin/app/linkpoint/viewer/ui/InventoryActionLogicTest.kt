package app.linkpoint.viewer.ui

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

internal fun readUiFile(name: String): String {
    val candidates = listOf(
        File("src/main/kotlin/app/linkpoint/viewer/ui/$name"),
        File("app/src/main/kotlin/app/linkpoint/viewer/ui/$name"),
    )
    return candidates.firstOrNull { it.exists() }?.readText()
        ?: error("Could not locate $name")
}

class InventoryActionLogicTest : InventoryActionLogicTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun inventoryScreenUsesSharedDestinationFolderPickerDialogWithConsistentTestTags() {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
            File("src/main/kotlin/app/linkpoint/viewer/ui/InventoryDestinationFolderPickerDialog.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryDestinationFolderPickerDialog.kt"),
        )
        val modalCandidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InventoryModalsHost.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryModalsHost.kt"),
        )
        val modalSrc = modalCandidates.firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate InventoryModalsHost.kt")
        val infoSrc = candidates.filter { it.exists() }
            .joinToString("") { it.readText() }
            .ifEmpty { error("Could not locate InfoScreens.kt") } + modalSrc
        assertTrue(
            "Must define shared InventoryDestinationFolderPickerDialog helper",
            infoSrc.contains("internal fun InventoryDestinationFolderPickerDialog("),
        )
        assertTrue(
            "Must call shared InventoryDestinationFolderPickerDialog",
            infoSrc.contains("InventoryDestinationFolderPickerDialog("),
        )
        assertTrue("Must expose move folder filter testTag", infoSrc.contains("inventory_move_folder_filter"))
        assertTrue("Must expose copy folder filter testTag", infoSrc.contains("inventory_copy_folder_filter"))
        assertTrue("Must expose link folder filter testTag", infoSrc.contains("inventory_link_folder_filter"))
        assertTrue("Must expose bulk move folder filter testTag", infoSrc.contains("inventory_bulk_move_filter"))
        assertTrue("Must expose bulk move dialog testTag", infoSrc.contains("inventory_bulk_move_dialog"))
    }

    @Test
    fun shareDialogFlowsPrefetchUnloadedSubtreesGateConfirmationAndUseAsyncFolderShare() {
        val infoCandidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InfoScreens.kt"),
        )
        val dialogsCandidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InventoryDialogs.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryDialogs.kt"),
        )
        val modalCandidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui/InventoryModalsHost.kt"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui/InventoryModalsHost.kt"),
        )
        val modalSrc = modalCandidates.firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate InventoryModalsHost.kt")
        val infoSrc = (
            infoCandidates.firstOrNull { it.exists() }?.readText()
                ?: error("Could not locate InfoScreens.kt")
            ) + modalSrc
        val dialogsSrc = dialogsCandidates.firstOrNull { it.exists() }?.readText()
            ?: error("Could not locate InventoryDialogs.kt")

        assertTrue(
            "Single-target share flow must prefetch unloaded subfolders via fetchInventorySubtreeAsync",
            infoSrc.contains("host.session.fetchInventorySubtreeAsync(target.folder.id)"),
        )
        assertTrue(
            "Single-target folder share must invoke shareInventoryFolderAsync",
            infoSrc.contains("host.session.shareInventoryFolderAsync("),
        )
        assertTrue(
            "Bulk share flow must prefetch unloaded subfolders via fetchInventorySubtreesAsync",
            infoSrc.contains("host.session.fetchInventorySubtreesAsync(selectedFolderIds)"),
        )
        assertTrue(
            "ResidentPickerDialog must gate recipient selection while verifying or blocked",
            dialogsSrc.contains("val canConfirmRecipient = !isVerifyingShare && shareBlockedMessage == null") &&
                dialogsSrc.contains("if (!canConfirmRecipient) return"),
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
        val scriptItem = trashedItem.copy(name = "Door Script", assetType = InventoryActionLogic.ASSET_SCRIPT, invType = 10)
        assertEquals(10, InventoryActionLogic.ASSET_SCRIPT)
        assertEquals("Script", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_SCRIPT))
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR,
            InventoryActionLogic.primaryTapDecision(scriptItem),
        )
        val soundItem = trashedItem.copy(name = "Wind Chimes", assetType = InventoryActionLogic.ASSET_SOUND, invType = 1)
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW,
            InventoryActionLogic.primaryTapDecision(soundItem),
        )
        val animItem = trashedItem.copy(name = "Victory Dance", assetType = InventoryActionLogic.ASSET_ANIMATION, invType = 19)
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW,
            InventoryActionLogic.primaryTapDecision(animItem),
        )
    }

    @Test
    fun primaryTapRoutesNonTrashSoundsAndAnimationsToPreviewAndKeepsTrashInActionSheet() {
        val base = sampleState()
        val soundItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Wind Chimes Ambient",
            description = "",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_SOUND,
            invType = 1,
            flags = 0,
        )
        val animItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Victory Dance",
            description = "",
            assetId = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_ANIMATION,
            invType = 19,
            flags = 0,
        )
        val trashedSound = soundItem.copy(id = UUID.randomUUID(), parentId = trashId, name = "Old Sound")
        val trashedAnim = animItem.copy(id = UUID.randomUUID(), parentId = trashId, name = "Old Dance")
        val linkToSound = InventoryItem(
            id = UUID.randomUUID(),
            parentId = rootId,
            name = "Wind Chimes Link",
            description = "",
            assetId = soundItem.id,
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 1,
            flags = 0,
        )
        val state = base.copy(
            items = base.items +
                (rootId to (base.items[rootId].orEmpty() + listOf(soundItem, animItem, linkToSound))) +
                (trashId to (base.items[trashId].orEmpty() + listOf(trashedSound, trashedAnim))),
        )

        assertEquals(InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW, InventoryActionLogic.primaryTapDecision(state, soundItem))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW, InventoryActionLogic.primaryTapDecision(state, animItem))
        assertEquals(InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW, InventoryActionLogic.primaryTapDecision(state, linkToSound))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedSound))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedAnim))

        assertEquals("—", InventoryActionLogic.formatAudioDuration(0L))
        assertEquals("—", InventoryActionLogic.formatAudioDuration(-500L))
        assertEquals("0:01", InventoryActionLogic.formatAudioDuration(400L))
        assertEquals("0:06", InventoryActionLogic.formatAudioDuration(6_000L))
        assertEquals("1:05", InventoryActionLogic.formatAudioDuration(65_000L))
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

        assertEquals("Link", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_LINK))
        assertEquals("Folder link", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_LINK_FOLDER))
        assertEquals("Material", InventoryActionLogic.assetTypeLabelEnglish(InventoryActionLogic.ASSET_MATERIAL))
        assertEquals("Notecard link", InventoryActionLogic.assetTypeLabelEnglish(state, loadedNotecardLink))
        assertEquals("Clothing link", InventoryActionLogic.assetTypeLabelEnglish(state, unloadedClothLink))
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
    fun meshAndLinkItemsClassifyWearableAttachableAndWornStatusCorrectly() {
        val meshItem = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Cyber Visor Mesh",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000001"),
        )
        val shirtItem = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Bom Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000002"),
            flags = WearableType.SHIRT.code,
        )
        val loadedMeshLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            parentId = nestedCustomId,
            name = "Cyber Visor Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 22,
            description = "",
            assetId = meshItem.id,
        )
        val unloadedMeshLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000004"),
            parentId = nestedCustomId,
            name = "Unloaded Mesh Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 22,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000049"),
        )
        val loadedShirtLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000005"),
            parentId = nestedCustomId,
            name = "Bom Shirt Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = shirtItem.id,
            flags = WearableType.SHIRT.code,
        )
        val unresolvedGenericLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000006"),
            parentId = nestedCustomId,
            name = "Unknown Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = -1,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000099"),
        )

        val base = sampleState()
        val state = base.copy(
            items = base.items + (customFolderId to listOf(meshItem, shirtItem)),
        )

        // Direct mesh item
        assertEquals("Mesh", InventoryActionLogic.assetTypeLabelEnglish(state, meshItem))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, meshItem))
        assertTrue(InventoryActionLogic.isAttachableObject(state, meshItem))
        assertFalse(InventoryActionLogic.isWearable(state, meshItem))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, meshItem))

        // Loaded mesh link
        assertEquals("Mesh link", InventoryActionLogic.assetTypeLabelEnglish(state, loadedMeshLink))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, loadedMeshLink))
        assertTrue(InventoryActionLogic.isAttachableObject(state, loadedMeshLink))
        assertFalse(InventoryActionLogic.isWearable(state, loadedMeshLink))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, loadedMeshLink))

        // Unloaded mesh link (resolved via invType == 22)
        assertEquals("Mesh link", InventoryActionLogic.assetTypeLabelEnglish(state, unloadedMeshLink))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, unloadedMeshLink))
        assertTrue(InventoryActionLogic.isAttachableObject(state, unloadedMeshLink))
        assertFalse(InventoryActionLogic.isWearable(state, unloadedMeshLink))

        // Unresolved generic link
        assertEquals("Link", InventoryActionLogic.assetTypeLabelEnglish(state, unresolvedGenericLink))
        assertFalse(InventoryActionLogic.isWearableOrAttachable(state, unresolvedGenericLink))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, unresolvedGenericLink))

        // Worn resolution via linkTargetId
        val wornShirt = WornWearable(WearableType.SHIRT, shirtItem.id, shirtItem.assetId!!, shirtItem.name)
        val wornMap = mapOf(WearableType.SHIRT to listOf(wornShirt))
        assertEquals(wornShirt, InventoryActionLogic.findWornWearable(state, shirtItem, wornMap))
        assertEquals(wornShirt, InventoryActionLogic.findWornWearable(state, loadedShirtLink, wornMap))
        assertNull(InventoryActionLogic.findWornWearable(state, meshItem, wornMap))
    }

    @Test
    fun encodeAttachmentPointAppliesAddFlagAndFormatOutfitActionResultDistinguishesAllErrors() {
        assertEquals(0x80, InventoryActionLogic.encodeAttachmentPoint(0, add = true))
        assertEquals(0, InventoryActionLogic.encodeAttachmentPoint(0, add = false))
        assertEquals(2 or 0x80, InventoryActionLogic.encodeAttachmentPoint(2, add = true))
        assertEquals(2, InventoryActionLogic.encodeAttachmentPoint(2, add = false))

        assertEquals(
            OutfitActionFeedback.Text("Done"),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.Success()) {
                OutfitActionFeedback.Text("Done")
            },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_not_connected),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.NotConnected) {
                OutfitActionFeedback.Text("ok")
            },
        )
        assertEquals(
            OutfitActionFeedback.Text("Locked by RLVa"),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.BlockedByRlva("Locked by RLVa")) {
                OutfitActionFeedback.Text("ok")
            },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_blocked_by_rlva),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.BlockedByRlva("   ")) {
                OutfitActionFeedback.Text("ok")
            },
        )
        assertEquals(
            OutfitActionFeedback.Resource(
                R.string.outfits_action_mandatory_body_part,
                listOf(WearableType.SHAPE.label),
            ),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE),
            ) { OutfitActionFeedback.Text("ok") },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_mandatory_body_part_generic),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.MandatoryBodyPart(null),
            ) { OutfitActionFeedback.Text("ok") },
        )

        assertEquals(
            OutfitActionFeedback.Text("Notecards cannot be worn."),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.UnsupportedItem(7, "Notecards cannot be worn."),
            ) { OutfitActionFeedback.Text("ok") },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_unsupported_item),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.UnsupportedItem(7, ""),
            ) { OutfitActionFeedback.Text("ok") },
        )

        assertEquals(
            OutfitActionFeedback.Text("Shirt is not currently worn."),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.NotWorn("Shirt is not currently worn."),
            ) { OutfitActionFeedback.Text("ok") },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_not_worn),
            InventoryActionLogic.resolveOutfitActionResult(
                OutfitActionResult.NotWorn(" "),
            ) { OutfitActionFeedback.Text("ok") },
        )

        assertEquals(
            OutfitActionFeedback.Text("Network timeout"),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.Failed("Network timeout")) {
                OutfitActionFeedback.Text("ok")
            },
        )
        assertEquals(
            OutfitActionFeedback.Resource(R.string.outfits_action_failed),
            InventoryActionLogic.resolveOutfitActionResult(OutfitActionResult.Failed("")) {
                OutfitActionFeedback.Text("ok")
            },
        )
    }

    @Test
    fun resolveBulkFailureDetailsCoversAllOutfitVariantsBlankFallbacksDeduplicationAndErrorsFallback() {
        val allVariantsResult = BulkInventoryResult(
            succeeded = 0,
            failed = 11,
            errors = listOf("should not be used when outfitFailures is present"),
            outfitFailures = listOf(
                OutfitActionResult.NotConnected,
                OutfitActionResult.NotConnected,
                OutfitActionResult.BlockedByRlva("Locked by RLVa"),
                OutfitActionResult.BlockedByRlva("   "),
                OutfitActionResult.BlockedByRlva(null),
                OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE),
                OutfitActionResult.MandatoryBodyPart(null),
                OutfitActionResult.UnsupportedItem(7, "Notecards cannot be worn."),
                OutfitActionResult.UnsupportedItem(7, ""),
                OutfitActionResult.NotWorn("Shirt is not currently worn."),
                OutfitActionResult.NotWorn(" "),
                OutfitActionResult.Failed("Network timeout"),
                OutfitActionResult.Failed(""),
            ),
        )

        assertEquals(
            listOf(
                OutfitActionFeedback.Resource(R.string.outfits_action_not_connected),
                OutfitActionFeedback.Text("Locked by RLVa"),
                OutfitActionFeedback.Resource(R.string.outfits_action_blocked_by_rlva),
                OutfitActionFeedback.Resource(
                    R.string.outfits_action_mandatory_body_part,
                    listOf(WearableType.SHAPE.label),
                ),
                OutfitActionFeedback.Resource(R.string.outfits_action_mandatory_body_part_generic),
                OutfitActionFeedback.Text("Notecards cannot be worn."),
                OutfitActionFeedback.Resource(R.string.outfits_action_unsupported_item),
                OutfitActionFeedback.Text("Shirt is not currently worn."),
                OutfitActionFeedback.Resource(R.string.outfits_action_not_worn),
                OutfitActionFeedback.Text("Network timeout"),
                OutfitActionFeedback.Resource(R.string.outfits_action_failed),
            ),
            InventoryActionLogic.resolveBulkFailureDetails(allVariantsResult),
        )

        val nonOutfitBulkResult = BulkInventoryResult(
            succeeded = 1,
            failed = 3,
            errors = listOf("Could not move item", "", "   ", "Could not move item", "Permission denied"),
        )
        assertEquals(
            listOf(
                OutfitActionFeedback.Text("Could not move item"),
                OutfitActionFeedback.Text("Permission denied"),
            ),
            InventoryActionLogic.resolveBulkFailureDetails(nonOutfitBulkResult),
        )
    }

    @Test
    fun formatSaveOutfitResultDistinguishesSuccessPartialFailureTotalFailureAndDisconnected() {
        val folderId = UUID.randomUUID()
        assertEquals(
            UiText.PluralResource(
                app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit,
                35,
                "Night Look",
                35,
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Success(folderId = folderId, outfitName = "Night Look", linkedItemCount = 35),
            ),
        )
        assertEquals(
            UiText.PluralResource(
                app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit,
                1,
                "Solo",
                1,
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Success(folderId = folderId, outfitName = "Solo", linkedItemCount = 1),
            ),
        )
        assertEquals(
            UiText.StringResource(
                app.linkpoint.viewer.R.string.social_inventory_saved_outfit_with_note,
                UiText.PluralResource(
                    app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit,
                    3,
                    "Clean Look",
                    3,
                ),
                UiText.PluralResource(
                    app.linkpoint.viewer.R.plurals.core_notice_broken_outfit_links_skipped,
                    2,
                    2,
                ),
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Success(
                    folderId = folderId,
                    outfitName = "Clean Look",
                    linkedItemCount = 3,
                    skippedBrokenLinkCount = 2,
                ),
            ),
        )
        assertEquals(
            UiText.StringResource(
                app.linkpoint.viewer.R.string.social_inventory_saved_outfit_with_note,
                UiText.PluralResource(
                    app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit,
                    2,
                    "Starter Look",
                    2,
                ),
                UiText.PluralResource(
                    app.linkpoint.viewer.R.plurals.core_notice_library_outfit_items_skipped,
                    3,
                    3,
                ),
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Success(
                    folderId = folderId,
                    outfitName = "Starter Look",
                    linkedItemCount = 2,
                    skippedLibraryItemCount = 3,
                ),
            ),
        )
        assertEquals(
            UiText.StringResource(
                app.linkpoint.viewer.R.string.social_inventory_saved_outfit_with_note,
                UiText.StringResource(
                    app.linkpoint.viewer.R.string.social_inventory_saved_outfit_with_note,
                    UiText.PluralResource(
                        app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit,
                        1,
                        "Mixed Look",
                        1,
                    ),
                    UiText.PluralResource(
                        app.linkpoint.viewer.R.plurals.core_notice_broken_outfit_links_skipped,
                        1,
                        1,
                    ),
                ),
                UiText.PluralResource(
                    app.linkpoint.viewer.R.plurals.core_notice_library_outfit_items_skipped,
                    2,
                    2,
                ),
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Success(
                    folderId = folderId,
                    outfitName = "Mixed Look",
                    linkedItemCount = 1,
                    skippedBrokenLinkCount = 1,
                    skippedLibraryItemCount = 2,
                ),
            ),
        )
        val partialMsg = InventoryActionLogic.formatSaveOutfitResult(
            SaveOutfitResult.PartialFailure(
                folderId = folderId,
                outfitName = "Partial Look",
                linkedItemCount = 3,
                failedItemCount = 2,
                reason = "HTTP 403",
            ),
        )
        assertEquals(
            UiText.PluralResource(
                app.linkpoint.viewer.R.plurals.social_inventory_saved_outfit_partial_detail,
                3,
                "Partial Look",
                3,
                2,
                "HTTP 403",
            ),
            partialMsg,
        )

        assertEquals(
            UiText.PluralResource(
                app.linkpoint.viewer.R.plurals.core_notice_save_outfit_all_links_failed,
                3,
                "Broken Look",
                3,
            ),
            InventoryActionLogic.formatSaveOutfitResult(
                SaveOutfitResult.Failed(
                    app.linkpoint.core.model.SessionNoticeReason.SaveOutfitAllLinksFailed(
                        outfitName = "Broken Look",
                        linkCount = 3,
                        detail = "AIS HTTP POST failed",
                    ),
                    rolledBack = true,
                ),
            ),
        )
        assertEquals(
            UiText.StringResource(app.linkpoint.viewer.R.string.social_inventory_save_outfit_not_connected),
            InventoryActionLogic.formatSaveOutfitResult(SaveOutfitResult.NotConnected),
        )
    }

    @Test
    fun recentViewFiltersByCutoffExcludesTrashAndSortsNewestFirst() {
        val jacket = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Cyberpunk Moto Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "Unpacked jacket",
            assetId = UUID.randomUUID(),
            creationDate = 1_765_010_000,
        )
        val boots = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Alpha Boots",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "Older boots",
            assetId = UUID.randomUUID(),
            creationDate = 1_765_001_000,
        )
        val freshLandmark = landmarkItem.copy(creationDate = 1_765_015_000)
        val freshTrashed = trashedItem.copy(creationDate = 1_765_099_999)
        val base = sampleState()
        val state = base.copy(
            items = mapOf(
                landmarksId to listOf(freshLandmark),
                customFolderId to listOf(boots, jacket),
                trashedSubfolderId to listOf(freshTrashed),
            ),
        )

        val recentAll = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            viewMode = InventoryViewMode.RECENT,
            minCreationDateSec = 1_765_005_000,
            sortOrder = InventorySortOrder.NEWEST_FIRST,
        )
        assertTrue(recentAll.isRecentView)
        assertFalse(recentAll.isGlobalSearch)
        assertTrue(recentAll.folders.isEmpty())
        assertEquals(listOf("clubhub Arrival", "Cyberpunk Moto Jacket"), recentAll.items.map { it.name })
        assertTrue(recentAll.unloadedFolderCount > 0)

        val recentClothingOnly = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            viewMode = InventoryViewMode.RECENT,
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_CLOTHING),
            minCreationDateSec = 1_765_000_000,
            sortOrder = InventorySortOrder.NEWEST_FIRST,
        )
        assertEquals(listOf("Cyberpunk Moto Jacket", "Alpha Boots"), recentClothingOnly.items.map { it.name })

        val recentClothingAlpha = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            viewMode = InventoryViewMode.RECENT,
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_CLOTHING),
            minCreationDateSec = 1_765_000_000,
            sortOrder = InventorySortOrder.NAME_ASC,
        )
        assertEquals(listOf("Alpha Boots", "Cyberpunk Moto Jacket"), recentClothingAlpha.items.map { it.name })
    }

    @Test
    fun assetTypeFilterChipsFilterFolderAndGlobalSearchAndClearingRestoresFullList() {
        val folderLandmark = landmarkItem.copy(parentId = customFolderId, creationDate = 100)
        val folderNotecard = notecardItem.copy(parentId = customFolderId, creationDate = 300)
        val folderObject = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000010"),
            parentId = customFolderId,
            name = "A Boxed Outfit",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Live venue prop",
            assetId = UUID.randomUUID(),
            creationDate = 200,
        )
        val base = sampleState()
        val state = base.copy(
            items = mapOf(
                customFolderId to listOf(folderLandmark, folderNotecard, folderObject),
            ),
        )

        // Single-type chip in current folder hides subfolders and filters to landmarks only
        val landmarksOnly = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = customFolderId,
            query = "",
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_LANDMARK),
        )
        assertTrue(landmarksOnly.folders.isEmpty())
        assertEquals(listOf("clubhub Arrival"), landmarksOnly.items.map { it.name })

        // Multi-type chip with Newest sort
        val landmarkOrNotecardNewest = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = customFolderId,
            query = "",
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_LANDMARK, InventoryActionLogic.ASSET_NOTECARD),
            sortOrder = InventorySortOrder.NEWEST_FIRST,
        )
        assertEquals(listOf("Builder Notes", "clubhub Arrival"), landmarkOrNotecardNewest.items.map { it.name })

        // Clearing chips restores subfolders and all items in A-Z order
        val restored = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = customFolderId,
            query = "",
            selectedAssetTypes = emptySet(),
            sortOrder = InventorySortOrder.NAME_ASC,
        )
        assertEquals(listOf("Skyboxes"), restored.folders.map { it.name })
        assertEquals(listOf("A Boxed Outfit", "Builder Notes", "clubhub Arrival"), restored.items.map { it.name })

        // Global search combined with type filter
        val searchLiveObjects = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "live",
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_OBJECT),
        )
        assertTrue(searchLiveObjects.isGlobalSearch)
        assertTrue(searchLiveObjects.folders.isEmpty())
        assertEquals(listOf("A Boxed Outfit"), searchLiveObjects.items.map { it.name })
    }

    @Test
    fun capabilitiesForEnforcesTransferPermissionExcludesLinksAndTrashAndFlagsNoCopy() {
        val state = sampleState()

        val transferableCopyable = notecardItem.copy(
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val capsFull = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(transferableCopyable))
        assertTrue(capsFull.canShare)
        assertFalse(capsFull.requiresNoCopyTransferConfirm)

        val transferableNoCopy = notecardItem.copy(ownerMask = InventoryItem.PERM_TRANSFER)
        val capsNoCopy = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(transferableNoCopy))
        assertTrue(capsNoCopy.canShare)
        assertTrue(capsNoCopy.requiresNoCopyTransferConfirm)

        val noTransfer = notecardItem.copy(ownerMask = InventoryItem.PERM_COPY)
        val capsNoTransfer = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(noTransfer))
        assertFalse(capsNoTransfer.canShare)
        assertFalse(capsNoTransfer.requiresNoCopyTransferConfirm)

        val linkItem = transferableCopyable.copy(
            id = UUID.randomUUID(),
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val capsLink = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(linkItem))
        assertFalse(capsLink.canShare)

        val trashedCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedItem))
        assertFalse(trashedCaps.canShare)

        val folderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[customFolderId]!!))
        assertTrue(folderCaps.canShare)
        assertFalse(folderCaps.requiresNoCopyTransferConfirm)
    }

    @Test
    fun recentTimeWindowsAndRelativeAgeFormattingBehavePredictably() {
        val now = 1_765_100_000L
        val login = 1_765_090_000L
        assertEquals(login.toInt(), RecentTimeWindow.SINCE_LOGIN.cutoffEpochSec(now, login))
        assertEquals(0, RecentTimeWindow.SINCE_LOGIN.cutoffEpochSec(now, null))
        assertEquals((now - 86_400L).toInt(), RecentTimeWindow.LAST_24H.cutoffEpochSec(now, login))
        assertEquals((now - 7L * 86_400L).toInt(), RecentTimeWindow.LAST_7D.cutoffEpochSec(now, login))
        assertEquals((now - 30L * 86_400L).toInt(), RecentTimeWindow.LAST_30D.cutoffEpochSec(now, login))

        assertEquals(
            "Just now",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(30L, locale = java.util.Locale.ENGLISH),
        )
        assertEquals(
            "15m ago",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(900L, locale = java.util.Locale.ENGLISH),
        )
        assertEquals(
            "2h ago",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(7_200L, locale = java.util.Locale.ENGLISH),
        )
        assertEquals(
            "3d ago",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(3L * 86_400L, locale = java.util.Locale.ENGLISH),
        )
        assertEquals(
            "2mo ago",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(65L * 86_400L, locale = java.util.Locale.ENGLISH),
        )
        assertEquals(
            "65d ago",
            app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(
                65L * 86_400L,
                monthsTemplate = null,
                locale = java.util.Locale.ENGLISH,
            ),
        )
        val arabicLocale = java.util.Locale.forLanguageTag("ar")
        val arabicAge = app.linkpoint.viewer.ui.components.LocaleFormatters.formatRelativeAgeSeconds(
            elapsedSeconds = 900L,
            minutesTemplate = "منذ %1\$s د",
            locale = arabicLocale,
        )
        assertTrue(
            "Arabic relative age must isolate numeric count with LRI/PDI: $arabicAge",
            arabicAge.contains(app.linkpoint.viewer.ui.components.LocaleFormatters.LRI) &&
                arabicAge.contains(app.linkpoint.viewer.ui.components.LocaleFormatters.PDI),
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
        // Byte ceiling: 65,536 allowed, 65,537 blocked
        assertTrue(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Updated",
                initialBody = "Original",
                saving = false,
                byteCount = 65_536,
                isConnected = true,
            ),
        )
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Updated",
                initialBody = "Original",
                saving = false,
                byteCount = 65_537,
                isConnected = true,
            ),
        )
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = true,
                title = "New Note",
                body = "Updated",
                initialBody = "",
                saving = false,
                byteCount = 65_537,
                isConnected = true,
            ),
        )
        // Disconnected simulator blocks saving in both create and edit modes
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = false,
                title = "Welcome",
                body = "Updated",
                initialBody = "Original",
                saving = false,
                byteCount = 7,
                isConnected = false,
            ),
        )
        assertFalse(
            InventoryActionLogic.canSaveNotecard(
                isCreate = true,
                title = "New Note",
                body = "",
                initialBody = "",
                saving = false,
                byteCount = 0,
                isConnected = false,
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

        // Inventory link pointing to an attached mesh/object also reports attached
        val outfitLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            parentId = nestedCustomId,
            name = "Cyber Jacket (Mesh) Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = jacket.id,
        )
        val stateWithDirectAndLink = baseState.copy(
            items = baseState.items + mapOf(
                customFolderId to listOf(jacket),
                nestedCustomId to listOf(outfitLink),
            ),
        )
        assertFalse(InventoryActionLogic.isItemAttached(outfitLink, stateWithDirectAndLink, emptySet()))
        assertTrue(InventoryActionLogic.isItemAttached(outfitLink, stateWithDirectAndLink, setOf(jacket.id)))
        assertTrue(InventoryActionLogic.isItemAttached(outfitLink, stateWithCof, emptySet()))
    }

    @Test
    fun wornTabIncludesLiveWornAttachmentIdsAndDeduplicatesAgainstWearablesAndCof() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val liveMeshJacket = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000011"),
            parentId = customFolderId,
            name = "Cyber Jacket (Mesh)",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "Attached mesh jacket",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000011"),
        )
        val cofHud = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000012"),
            parentId = customFolderId,
            name = "Neon Visor HUD",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "HUD attachment",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000012"),
        )
        val cofHudLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000013"),
            parentId = cofId,
            name = "Neon Visor HUD",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = cofHud.id,
        )
        val classicPants = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000014"),
            parentId = customFolderId,
            name = "Leather Pants",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000014"),
            flags = WearableType.PANTS.code,
        )
        val unwornObject = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000015"),
            parentId = customFolderId,
            name = "Backup Hair Rig",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000015"),
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + (cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)),
            items = base.items + mapOf(
                customFolderId to listOf(liveMeshJacket, cofHud, classicPants, unwornObject),
                cofId to listOf(cofHudLink),
            ),
            loaded = base.loaded + setOf(customFolderId, cofId),
        )
        val wornMap = mapOf(
            WearableType.PANTS to listOf(
                WornWearable(WearableType.PANTS, classicPants.id, classicPants.assetId!!, classicPants.name),
            ),
        )
        val unloadedAttachmentId = UUID.fromString("99999999-0000-4000-8000-000000000099")

        val wornView = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
            wornWearables = wornMap,
            wornAttachmentIds = setOf(liveMeshJacket.id, cofHud.id, unloadedAttachmentId),
        )
        assertEquals(
            listOf("Cyber Jacket (Mesh)", "Leather Pants", "Neon Visor HUD"),
            wornView.items.map { it.name },
        )
        assertFalse("Unworn items must not appear in Worn tab", wornView.items.any { it.id == unwornObject.id })

        // Filter chips still apply to live wornAttachmentIds
        val objectsOnly = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.WORN,
                assetFilter = InventoryAssetFilter.OBJECTS,
            ),
            wornWearables = wornMap,
            wornAttachmentIds = setOf(liveMeshJacket.id, cofHud.id),
        )
        assertEquals(listOf("Cyber Jacket (Mesh)", "Neon Visor HUD"), objectsOnly.items.map { it.name })
    }

    @Test
    fun capabilitiesEnforceTransferNoCopyAndProtectedFolderGuards() {
        val state = sampleState()

        val copyTransItem = notecardItem.copy(
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val noCopyTransItem = notecardItem.copy(
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val noTransItem = notecardItem.copy(
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )

        val copyTransCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(copyTransItem))
        assertTrue(copyTransCaps.canShare)
        assertFalse(copyTransCaps.requiresNoCopyTransferConfirm)
        assertTrue(copyTransCaps.canViewProperties)

        val noCopyTransCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(noCopyTransItem))
        assertTrue(noCopyTransCaps.canShare)
        assertTrue(noCopyTransCaps.requiresNoCopyTransferConfirm)

        val noTransCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(noTransItem))
        assertFalse("Non-transferable items must disable Share", noTransCaps.canShare)
        assertFalse(noTransCaps.requiresNoCopyTransferConfirm)
        assertTrue(noTransCaps.canViewProperties)

        val trashedCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedItem))
        assertFalse("Items in Trash must not be shareable", trashedCaps.canShare)

        val userFolderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[customFolderId]!!))
        assertTrue("User folders can be shared", userFolderCaps.canShare)
        assertFalse(userFolderCaps.canViewProperties)

        val systemFolderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[landmarksId]!!))
        assertFalse("Protected system folders must never be shareable", systemFolderCaps.canShare)
    }

    @Test
    fun resolveVisibleEntriesSupportsRecentWornInboxTabsAndFilterChips() {
        val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")

        val olderJacket = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Mesh Jacket - Onyx",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "Dark jacket",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000001"),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
            creationDate = 1_700_000_100,
        )
        val newestGiftBox = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = inboxId,
            name = "Summer Sneakers Box",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Marketplace delivery",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000002"),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
            creationDate = 1_700_000_500,
        )
        val cofJacketLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000003"),
            parentId = cofId,
            name = "Mesh Jacket - Onyx",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = olderJacket.id,
            creationDate = 1_700_000_600,
        )
        val cofAttachment = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000004"),
            parentId = cofId,
            name = "HUD Watch",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Wrist attachment",
            assetId = UUID.fromString("50000000-0000-4000-8000-000000000004"),
            ownerMask = InventoryPermissions.PERM_COPY,
            creationDate = 1_700_000_200,
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(olderJacket),
                inboxId to listOf(newestGiftBox),
                cofId to listOf(cofJacketLink, cofAttachment),
            ),
            loaded = base.loaded + setOf(customFolderId, inboxId, cofId),
        )

        // 1. Recent tab sorts by creationDate descending and excludes Trash & links
        val recentView = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.RECENT),
        )
        assertTrue(recentView.folders.isEmpty())
        assertEquals("Summer Sneakers Box", recentView.items.first().name)
        assertEquals(listOf("Summer Sneakers Box", "HUD Watch", "Mesh Jacket - Onyx"), recentView.items.take(3).map { it.name })
        assertFalse("Trash items must be excluded from Recent", recentView.items.any { it.id == trashedItem.id })
        assertFalse("Link items must be excluded from Recent", recentView.items.any { it.id == cofJacketLink.id })

        // 2. Worn tab merges wornWearables + COF and deduplicates resolved links
        val wornMap = mapOf(
            WearableType.JACKET to listOf(
                WornWearable(
                    wearableType = WearableType.JACKET,
                    itemId = olderJacket.id,
                    assetId = olderJacket.assetId!!,
                ),
            ),
        )
        val wornView = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
            wornWearables = wornMap,
        )
        assertEquals(listOf("HUD Watch", "Mesh Jacket - Onyx"), wornView.items.map { it.name })

        // 3. Inbox tab loads Received Items (typeDefault == 50) directly
        val inboxView = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.INBOX),
        )
        assertEquals(listOf("Summer Sneakers Box"), inboxView.items.map { it.name })

        // 4. Asset type + Permission filter chips work globally across folders
        val clothingNoTransFilter = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                assetFilter = InventoryAssetFilter.CLOTHING,
                permissionFilters = setOf(InventoryPermissionFilter.TRANSFERABLE),
            ),
        )
        assertTrue("No clothing item is transferable", clothingNoTransFilter.items.isEmpty())

        val transferableObjects = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                assetFilter = InventoryAssetFilter.OBJECTS,
                permissionFilters = setOf(InventoryPermissionFilter.TRANSFERABLE),
            ),
        )
        assertEquals(listOf("Summer Sneakers Box"), transferableObjects.items.map { it.name })
    }

    @Test
    fun meshItemsFolderLinksAndShapeLinksAreHandledConsistently() {
        val state = sampleState()
        val meshItem = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000010"),
            parentId = customFolderId,
            name = "Mesh Jacket",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000010"),
        )
        val unloadedMeshLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000011"),
            parentId = customFolderId,
            name = "Mesh Jacket Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 22,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000011"),
        )
        val unloadedZeroFlagWearableLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000012"),
            parentId = customFolderId,
            name = "Avatar Wearable Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = UUID.fromString("90000000-0000-4000-8000-000000000012"),
            flags = 0,
        )
        val unloadedSkinLink = unloadedZeroFlagWearableLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000017"),
            name = "Avatar Skin Link",
            flags = WearableType.SKIN.code,
        )
        val loadedLandmarkLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000013"),
            parentId = customFolderId,
            name = "Landmark Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 3,
            description = "",
            assetId = landmarkItem.id,
        )
        val loadedTextureLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000014"),
            parentId = customFolderId,
            name = "Texture Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = trashedItem.id,
        )
        val validFolderLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000015"),
            parentId = customFolderId,
            name = "Skyboxes Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = nestedCustomId,
        )
        val missingFolderLink = validFolderLink.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000016"),
            assetId = UUID.fromString("99999999-0000-4000-8000-000000000016"),
        )

        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, meshItem))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, unloadedMeshLink))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, unloadedZeroFlagWearableLink))
        assertTrue(InventoryActionLogic.isWearableOrAttachable(state, unloadedSkinLink))
        assertEquals("Mesh", InventoryActionLogic.assetTypeLabelEnglish(state, meshItem))
        assertEquals("Mesh link", InventoryActionLogic.assetTypeLabelEnglish(state, unloadedMeshLink))
        assertEquals("Clothing link", InventoryActionLogic.assetTypeLabelEnglish(state, unloadedZeroFlagWearableLink))
        assertEquals("Body part link", InventoryActionLogic.assetTypeLabelEnglish(state, unloadedSkinLink))
        assertEquals("Folder link", InventoryActionLogic.assetTypeLabelEnglish(state, validFolderLink))

        assertEquals(
            InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM,
            InventoryActionLogic.primaryTapDecision(state, loadedLandmarkLink),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW,
            InventoryActionLogic.primaryTapDecision(state, loadedTextureLink),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER,
            InventoryActionLogic.primaryTapDecision(state, validFolderLink),
        )
        assertEquals(
            InventoryPrimaryTapDecision.OPEN_ACTION_SHEET,
            InventoryActionLogic.primaryTapDecision(state, missingFolderLink),
        )
    }

    @Test
    fun outfitScreensAndDialogsEnforceFocusCleanupInteractiveBomChipsAndTypedErrors() {
        val dialogsSrc = readUiFile("OutfitBomDialogs.kt")
        assertTrue("Save/Rename dialogs must use worldTextInputFocus", dialogsSrc.contains(".worldTextInputFocus(host.worldInput)"))
        assertFalse("OutfitBomDialogs must not manually assign textInputFocused", dialogsSrc.contains("textInputFocused ="))
        assertFalse("BomWearablesStatusCard must not contain empty AssistChip onClick = {}", Regex("""AssistChip\s*\([^)]*onClick\s*=\s*\{\s*\}""").containsMatchIn(dialogsSrc))
        assertTrue("Shared AttachmentPointPickerDialog must exist", dialogsSrc.contains("fun AttachmentPointPickerDialog("))

        val outfitsSrc = listOf(
            "OutfitsAppearanceScreen",
            "OutfitsSavedSubView",
            "OutfitsWornSubView",
            "AppearanceEditorTab",
        ).joinToString("\n") { symbol ->
            KotlinPackageSourceLookup.readSymbolSource("app", "app.linkpoint.viewer.ui", symbol)
        }
        val outfitsComposablesSrc = outfitsSrc.substringAfter("fun OutfitsAppearanceScreen")
        assertFalse(
            "OutfitsAppearanceScreen composables must not hardcode Blocked by RLVa fallback",
            outfitsComposablesSrc.contains("\"Blocked by RLVa\""),
        )
        assertTrue("OutfitsAppearanceScreen must use wearOutfitFolderResult", outfitsComposablesSrc.contains("wearOutfitFolderResult("))

        val infoSrc = readUiFile("InventoryScreen.kt") + readUiFile("InventoryClassicBody.kt") +
            readUiFile("InventoryModalsHost.kt") +
            readUiFile("InventorySearchAndStatusSection.kt")
        assertTrue("InfoScreens must use shared AttachmentPointPickerDialog", infoSrc.contains("AttachmentPointPickerDialog("))
        assertTrue("InfoScreens must use wearOutfitFolderResult", infoSrc.contains("wearOutfitFolderResult("))
        assertTrue("InfoScreens must use link-aware primaryTapDecision", infoSrc.contains("InventoryActionLogic.primaryTapDecision(inv, item)"))
    }

    @Test
    fun reconcileNavigationPathValidatesFullAncestryAcrossMovesDeletesAndOrphans() {
        val state = sampleState()
        val initialPath = listOf(customFolderId, nestedCustomId)

        // Valid chain is preserved verbatim
        assertEquals(initialPath, InventoryActionLogic.reconcileNavigationPath(state, initialPath))

        // Moving leaf folder under Notecards reconciles to its new ancestry
        val movedLeafState = state.copy(
            folders = state.folders + (nestedCustomId to state.folders[nestedCustomId]!!.copy(parentId = notecardsId)),
        )
        assertEquals(
            listOf(notecardsId, nestedCustomId),
            InventoryActionLogic.reconcileNavigationPath(movedLeafState, initialPath),
        )

        // Moving ancestor folder under Notecards reconciles full path
        val movedAncestorState = state.copy(
            folders = state.folders + (customFolderId to state.folders[customFolderId]!!.copy(parentId = notecardsId)),
        )
        assertEquals(
            listOf(notecardsId, customFolderId, nestedCustomId),
            InventoryActionLogic.reconcileNavigationPath(movedAncestorState, initialPath),
        )

        // Deleting leaf truncates to parent
        val deletedLeafState = state.copy(folders = state.folders - nestedCustomId)
        assertEquals(
            listOf(customFolderId),
            InventoryActionLogic.reconcileNavigationPath(deletedLeafState, initialPath),
        )

        // Deleting parent while leaf remains orphaned resets safely to root
        val orphanedLeafState = state.copy(folders = state.folders - customFolderId)
        assertEquals(
            emptyList<UUID>(),
            InventoryActionLogic.reconcileNavigationPath(orphanedLeafState, initialPath),
        )
    }

    @Test
    fun searchFiltersByAssetTypeAndExcludesTrashByDefault() {
        val state = sampleState()

        // Default search excludes Trash folders and Trash items
        val defaultFolderSearch = InventoryActionLogic.resolveVisibleEntries(state, rootId, "Builds")
        assertEquals(listOf("Builds"), defaultFolderSearch.folders.map { it.name })

        val defaultTrashItemSearch = InventoryActionLogic.resolveVisibleEntries(state, rootId, "Discarded")
        assertTrue(defaultTrashItemSearch.items.isEmpty())

        // Enabling includeTrash surfaces trashed folders and items
        val includeTrashFolderSearch = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Builds",
            includeTrash = true,
        )
        assertEquals(listOf("Builds", "Old Builds"), includeTrashFolderSearch.folders.map { it.name })

        val includeTrashTextureSearch = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Discarded",
            assetFilter = InventoryAssetFilter.TEXTURES,
            includeTrash = true,
        )
        assertTrue("Asset filter omits folders from results", includeTrashTextureSearch.folders.isEmpty())
        assertEquals(listOf("Discarded Texture"), includeTrashTextureSearch.items.map { it.name })

        // Non-matching asset filter hides notecard when filtering for landmarks
        val mismatchedFilter = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Builder",
            assetFilter = InventoryAssetFilter.LANDMARKS,
        )
        assertTrue(mismatchedFilter.folders.isEmpty())
        assertTrue(mismatchedFilter.items.isEmpty())

        val matchingFilter = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Builder",
            assetFilter = InventoryAssetFilter.NOTECARDS,
        )
        assertTrue(matchingFilter.folders.isEmpty())
        assertEquals(listOf("Builder Notes"), matchingFilter.items.map { it.name })
    }

    @Test
    fun trashSubtreeBlocksSubfolderCreationAndExposesLinkRestoreAndOutfitCapabilities() {
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val outfitFolder = InventoryFolder(outfitFolderId, rootId, "Evening Wear", 47, 1)
        val base = sampleState()
        val state = base.copy(folders = base.folders + (outfitFolderId to outfitFolder))

        // Nested Trash subfolder blocks subfolder creation and offers Restore from Trash
        val trashedFolderCaps = InventoryActionLogic.capabilitiesFor(
            state,
            InventoryTarget.Folder(state.folders[trashedSubfolderId]!!),
        )
        assertFalse("Nested Trash folder must not allow creating subfolders", trashedFolderCaps.canCreateSubfolder)
        assertTrue("Nested Trash folder must offer Restore from Trash", trashedFolderCaps.canRestoreFromTrash)
        assertFalse(trashedFolderCaps.canCreateLink)

        // Trash root blocks subfolder creation and does not offer Restore
        val trashRootCaps = InventoryActionLogic.capabilitiesFor(
            state,
            InventoryTarget.Folder(state.folders[trashId]!!),
        )
        assertFalse(trashRootCaps.canCreateSubfolder)
        assertFalse(trashRootCaps.canRestoreFromTrash)

        // Custom outfit folder (typeDefault == 47) is mutable
        val outfitCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(outfitFolder))
        assertFalse(outfitCaps.isProtectedSystemFolder)
        assertTrue(outfitCaps.canRename)
        assertTrue(outfitCaps.canMove)
        assertTrue(outfitCaps.canMoveToTrash)
        assertTrue(outfitCaps.canCreateSubfolder)

        // Active item supports Copy and Create Link, not Restore
        val activeItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(notecardItem))
        assertTrue(activeItemCaps.canCopy)
        assertTrue(activeItemCaps.canCreateLink)
        assertFalse(activeItemCaps.canRestoreFromTrash)

        // Trashed item supports Restore, not Copy or Create Link
        val trashedItemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedItem))
        assertFalse(trashedItemCaps.canCopy)
        assertFalse(trashedItemCaps.canCreateLink)
        assertTrue(trashedItemCaps.canRestoreFromTrash)

        // Link item does not support Copy or Create Link
        val linkItem = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000088"),
            parentId = customFolderId,
            name = "Builder Notes Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 7,
            description = "",
            assetId = notecardItem.id,
        )
        val linkCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(linkItem))
        assertFalse(linkCaps.canCopy)
        assertFalse(linkCaps.canCreateLink)
        assertFalse(linkCaps.canRestoreFromTrash)
    }

    @Test
    fun resolveCopyableAssetUuidAndCapabilityEnforceFullPermsLinksAndKnowableTypes() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000009001")
        val texturesId = UUID.fromString("00000000-0000-4000-8000-000000009002")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000009003")
        val libTexturesId = UUID.fromString("00000000-0000-4000-8000-000000009004")

        val fullPermAssetId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val libAssetId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val partialAssetId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val callingCardAssetId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val zeroUuid = UUID(0L, 0L)

        val fullPermItem = InventoryItem(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000001"),
            parentId = texturesId,
            name = "Stone Wall Albedo",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = fullPermAssetId,
            ownerMask = InventoryPermissions.PERM_CMT,
        )
        val noModifyItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000002"),
            name = "No Mod Texture",
            assetId = partialAssetId,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val noCopyItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000003"),
            name = "No Copy Texture",
            assetId = partialAssetId,
            ownerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
        )
        val noTransferItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000004"),
            name = "No Trans Texture",
            assetId = partialAssetId,
            ownerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_COPY,
        )
        val libraryItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000005"),
            parentId = libTexturesId,
            name = "Library Texture",
            assetId = libAssetId,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val libraryNoTransferItem = libraryItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000006"),
            name = "Library Restricted",
            ownerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_COPY,
        )
        val loadedLinkToFullPerm = InventoryItem(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000007"),
            parentId = texturesId,
            name = "Link to Stone Wall",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = fullPermItem.id,
            ownerMask = 0L,
        )
        val chainedLinkToFullPerm = loadedLinkToFullPerm.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000008"),
            name = "Chained Link",
            assetId = loadedLinkToFullPerm.id,
        )
        val loadedLinkToPartial = loadedLinkToFullPerm.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000009"),
            name = "Link to No Trans",
            assetId = noTransferItem.id,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val unloadedLink = loadedLinkToFullPerm.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000010"),
            name = "Unloaded Link",
            assetId = UUID.fromString("99999999-9999-4999-8999-999999999999"),
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val folderLink = InventoryItem(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000011"),
            parentId = texturesId,
            name = "Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 18,
            description = "",
            assetId = texturesId,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val callingCard = InventoryItem(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000012"),
            parentId = texturesId,
            name = "Alice Resident",
            assetType = InventoryActionLogic.ASSET_CALLING_CARD,
            invType = 2,
            description = "",
            assetId = callingCardAssetId,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val zeroUuidItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000013"),
            name = "Zero UUID Texture",
            assetId = zeroUuid,
        )
        val nullAssetItem = fullPermItem.copy(
            id = UUID.fromString("a0000000-0000-4000-8000-000000000014"),
            name = "Null Asset Texture",
            assetId = null,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libTexturesId to InventoryFolder(libTexturesId, libRootId, "Library Textures", 0, 1),
            ),
            items = linkedMapOf(
                texturesId to listOf(
                    fullPermItem,
                    noModifyItem,
                    noCopyItem,
                    noTransferItem,
                    loadedLinkToFullPerm,
                    chainedLinkToFullPerm,
                    loadedLinkToPartial,
                    unloadedLink,
                    folderLink,
                    callingCard,
                    zeroUuidItem,
                    nullAssetItem,
                ),
                libTexturesId to listOf(libraryItem, libraryNoTransferItem),
            ),
            loaded = linkedSetOf(rootId, texturesId, libRootId, libTexturesId),
        )

        // Full-permission personal item & Library item succeed.
        assertEquals(fullPermAssetId, InventoryActionLogic.resolveCopyableAssetUuid(state, fullPermItem))
        assertTrue(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(fullPermItem)).canCopyAssetUuid)
        assertEquals(libAssetId, InventoryActionLogic.resolveCopyableAssetUuid(state, libraryItem))
        assertTrue(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(libraryItem)).canCopyAssetUuid)

        // Loaded AT_LINK (direct & chained) resolves through to the target's asset UUID.
        assertEquals(fullPermAssetId, InventoryActionLogic.resolveCopyableAssetUuid(state, loadedLinkToFullPerm))
        assertTrue(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(loadedLinkToFullPerm)).canCopyAssetUuid)
        assertEquals(fullPermAssetId, InventoryActionLogic.resolveCopyableAssetUuid(state, chainedLinkToFullPerm))
        assertTrue(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(chainedLinkToFullPerm)).canCopyAssetUuid)

        // Partial permissions (personal, library, and via link) are rejected.
        for (restricted in listOf(noModifyItem, noCopyItem, noTransferItem, libraryNoTransferItem, loadedLinkToPartial)) {
            assertNull("Expected null for ${restricted.name}", InventoryActionLogic.resolveCopyableAssetUuid(state, restricted))
            assertFalse(
                "Expected canCopyAssetUuid=false for ${restricted.name}",
                InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(restricted)).canCopyAssetUuid,
            )
        }

        // Unloaded AT_LINK, AT_LINK_FOLDER, calling card, ZERO_UUID, and null assetId are rejected.
        for (nonCopyable in listOf(unloadedLink, folderLink, callingCard, zeroUuidItem, nullAssetItem)) {
            assertNull("Expected null for ${nonCopyable.name}", InventoryActionLogic.resolveCopyableAssetUuid(state, nonCopyable))
            assertFalse(
                "Expected canCopyAssetUuid=false for ${nonCopyable.name}",
                InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(nonCopyable)).canCopyAssetUuid,
            )
        }

        // Folder targets never allow copying an asset UUID.
        assertFalse(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(texturesId))).canCopyAssetUuid,
        )
    }
}
