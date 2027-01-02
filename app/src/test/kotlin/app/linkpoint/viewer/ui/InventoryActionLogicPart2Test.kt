package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryActionLogicPart2Test : InventoryActionLogicTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun selectionStateTransitionsEnterToggleSelectAllClearPruneAndExit() {
        val id1 = UUID.fromString("50000000-0000-4000-8000-000000000001")
        val id2 = UUID.fromString("50000000-0000-4000-8000-000000000002")
        val id3 = UUID.fromString("50000000-0000-4000-8000-000000000003")

        val initial = InventorySelectionState()
        assertFalse(initial.isMultiSelectMode)
        assertFalse(initial.hasSelection)
        assertEquals(0, initial.selectedCount)

        // Long-press enters multi-select with initial item selected
        val entered = initial.enterMultiSelect(id1)
        assertTrue(entered.isMultiSelectMode)
        assertEquals(setOf(id1), entered.selectedIds)

        // Toggle adds and removes items while staying in multi-select mode
        val added = entered.toggle(id2)
        assertEquals(setOf(id1, id2), added.selectedIds)
        val removed = added.toggle(id1)
        assertTrue(removed.isMultiSelectMode)
        assertEquals(setOf(id2), removed.selectedIds)

        // Select all adds all visible IDs
        val allSelected = removed.selectAll(listOf(id1, id2, id3))
        assertEquals(setOf(id1, id2, id3), allSelected.selectedIds)

        // Prune drops stale IDs that are no longer in inventory
        val pruned = allSelected.retainValid(setOf(id1, id3))
        assertEquals(setOf(id1, id3), pruned.selectedIds)

        // Clear keeps multi-select mode open with empty selection
        val cleared = pruned.clearSelection()
        assertTrue(cleared.isMultiSelectMode)
        assertFalse(cleared.hasSelection)

        // Exit turns off multi-select mode and clears selection
        val exited = allSelected.exitMultiSelect()
        assertFalse(exited.isMultiSelectMode)
        assertTrue(exited.selectedIds.isEmpty())
    }

    @Test
    fun enterMultiSelectResetsStaleIdsOutsideMultiSelectAndPreservesUnionInsideMultiSelect() {
        val staleId = UUID.fromString("50000000-0000-4000-8000-000000000010")
        val freshId = UUID.fromString("50000000-0000-4000-8000-000000000011")
        val secondId = UUID.fromString("50000000-0000-4000-8000-000000000012")

        // Stale IDs while outside multi-select mode are discarded on fresh entry with an initial ID
        val staleOutside = InventorySelectionState(isMultiSelectMode = false, selectedIds = setOf(staleId))
        val enteredWithId = staleOutside.enterMultiSelect(freshId)
        assertTrue(enteredWithId.isMultiSelectMode)
        assertEquals(setOf(freshId), enteredWithId.selectedIds)

        // Stale IDs while outside multi-select mode are cleared on toolbar entry with null initialId
        val enteredEmpty = staleOutside.enterMultiSelect(null)
        assertTrue(enteredEmpty.isMultiSelectMode)
        assertTrue(enteredEmpty.selectedIds.isEmpty())

        // Already in multi-select mode preserves existing selection and unions initialId
        val unioned = enteredWithId.enterMultiSelect(secondId)
        assertTrue(unioned.isMultiSelectMode)
        assertEquals(setOf(freshId, secondId), unioned.selectedIds)

        val unchanged = unioned.enterMultiSelect(null)
        assertTrue(unchanged.isMultiSelectMode)
        assertEquals(setOf(freshId, secondId), unchanged.selectedIds)
    }

    @Test
    fun resolveSelectionAfterBulkOperationDecouplesNonSelectionOperations() {
        val activeId = UUID.fromString("50000000-0000-4000-8000-000000000021")
        val failedDemoId = UUID.fromString("50000000-0000-4000-8000-000000000022")
        val partialFailure = BulkInventoryResult(
            succeeded = 2,
            failed = 1,
            failedIds = setOf(failedDemoId),
            errors = listOf("Demo item: failed"),
        )
        val fullSuccess = BulkInventoryResult(succeeded = 3, failed = 0)

        // Non-selection bulk partial failure outside multi-select leaves selection untouched
        val outside = InventorySelectionState()
        assertEquals(
            outside,
            InventoryActionLogic.resolveSelectionAfterBulkOperation(
                selectionState = outside,
                result = partialFailure,
                syncSelection = false,
            ),
        )

        // Defensive guard: even with syncSelection=true, outside multi-select never writes failedIds
        assertEquals(
            outside,
            InventoryActionLogic.resolveSelectionAfterBulkOperation(
                selectionState = outside,
                result = partialFailure,
                syncSelection = true,
            ),
        )

        // Non-selection bulk operation triggered during active multi-select preserves active selection
        val activeMultiSelect = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = setOf(activeId),
        )
        assertEquals(
            activeMultiSelect,
            InventoryActionLogic.resolveSelectionAfterBulkOperation(
                selectionState = activeMultiSelect,
                result = partialFailure,
                syncSelection = false,
            ),
        )
        assertEquals(
            activeMultiSelect,
            InventoryActionLogic.resolveSelectionAfterBulkOperation(
                selectionState = activeMultiSelect,
                result = fullSuccess,
                syncSelection = false,
            ),
        )
    }

    @Test
    fun resolveSelectionAfterBulkOperationRetainsFailedIdsAndExitsOnFullSuccessInMultiSelect() {
        val okId = UUID.fromString("50000000-0000-4000-8000-000000000031")
        val failedId = UUID.fromString("50000000-0000-4000-8000-000000000032")
        val activeMultiSelect = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = setOf(okId, failedId),
        )

        // Partial failure in multi-select keeps only failed IDs selected
        val partialFailure = BulkInventoryResult(
            succeeded = 1,
            failed = 1,
            failedIds = setOf(failedId),
            errors = listOf("Failed item"),
        )
        val afterPartial = InventoryActionLogic.resolveSelectionAfterBulkOperation(
            selectionState = activeMultiSelect,
            result = partialFailure,
            syncSelection = true,
        )
        assertTrue(afterPartial.isMultiSelectMode)
        assertEquals(setOf(failedId), afterPartial.selectedIds)

        // Full success in multi-select exits multi-select and clears selection
        val fullSuccess = BulkInventoryResult(succeeded = 2, failed = 0)
        val afterSuccess = InventoryActionLogic.resolveSelectionAfterBulkOperation(
            selectionState = activeMultiSelect,
            result = fullSuccess,
            syncSelection = true,
        )
        assertFalse(afterSuccess.isMultiSelectMode)
        assertTrue(afterSuccess.selectedIds.isEmpty())
    }

    @Test
    fun bulkCapabilitiesComputeIntersectionForWearableDetachMoveTrashAndShare() {
        val shirt = InventoryItem(
            id = UUID.fromString("60000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Bom Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.fromString("70000000-0000-4000-8000-000000000001"),
            flags = WearableType.SHIRT.code,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val meshVisor = InventoryItem(
            id = UUID.fromString("60000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Cyber Visor",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.fromString("70000000-0000-4000-8000-000000000002"),
            ownerMask = InventoryPermissions.PERM_TRANSFER, // no-copy transferable
        )
        val shape = InventoryItem(
            id = UUID.fromString("60000000-0000-4000-8000-000000000003"),
            parentId = customFolderId,
            name = "Avatar Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            assetId = UUID.fromString("70000000-0000-4000-8000-000000000003"),
            flags = WearableType.SHAPE.code,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )
        val base = sampleState()
        val state = base.copy(
            items = base.items + (customFolderId to listOf(shirt, meshVisor, shape)),
        )

        // Empty selection disables all bulk actions
        val emptyCaps = InventoryActionLogic.bulkCapabilitiesFor(state, emptyList())
        assertFalse(emptyCaps.hasAnyAction)
        assertEquals(0, emptyCaps.selectedCount)

        // Two wearable/attachable transferable items (one no-copy)
        val wearAndShareCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(meshVisor)),
        )
        assertEquals(2, wearAndShareCaps.selectedCount)
        assertTrue(wearAndShareCaps.canMove)
        assertTrue(wearAndShareCaps.canMoveToTrash)
        assertTrue(wearAndShareCaps.canWearOrAdd)
        assertFalse(wearAndShareCaps.canDetach)
        assertTrue(wearAndShareCaps.canShare)
        assertTrue(wearAndShareCaps.requiresNoCopyTransferConfirm)
        assertFalse(wearAndShareCaps.hasProtectedSelection)

        // Mixed selection (wearable + notecard): Move/Trash allowed, Wear/Add disallowed
        val mixedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(notecardItem)),
        )
        assertTrue(mixedCaps.canMove)
        assertTrue(mixedCaps.canMoveToTrash)
        assertFalse("Notecard prevents bulk Wear/Add", mixedCaps.canWearOrAdd)
        assertFalse(mixedCaps.canDetach)

        // Worn shirt + attached mesh visor: Detach is enabled
        val wornShirt = WornWearable(WearableType.SHIRT, shirt.id, shirt.assetId!!, shirt.name)
        val wornCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(meshVisor)),
            wornWearables = mapOf(WearableType.SHIRT to listOf(wornShirt)),
            wornAttachmentIds = setOf(meshVisor.id),
        )
        assertTrue(wornCaps.canDetach)

        // Mandatory body part (Shape) cannot be detached even when worn, and non-transferable disables Share
        val wornShape = WornWearable(WearableType.SHAPE, shape.id, shape.assetId!!, shape.name)
        val shapeCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(shape)),
            wornWearables = mapOf(
                WearableType.SHIRT to listOf(wornShirt),
                WearableType.SHAPE to listOf(wornShape),
            ),
        )
        assertFalse("Mandatory body part must block bulk Detach", shapeCaps.canDetach)
        assertFalse("Non-transferable item must block bulk Share", shapeCaps.canShare)

        // Items already in Trash cannot be moved to Trash, worn, or shared
        val trashedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(trashedItem)),
        )
        assertFalse(trashedCaps.canMoveToTrash)
        assertFalse(trashedCaps.canWearOrAdd)
        assertFalse(trashedCaps.canShare)
        assertTrue(trashedCaps.canMove)
    }

    @Test
    fun bulkCapabilitiesGuardProtectedSystemFoldersTrashAndLostAndFoundRoots() {
        val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + (
                lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1)
                ),
        )

        for (protectedId in listOf(rootId, texturesId, landmarksId, trashId, lostAndFoundId)) {
            val folder = state.folders[protectedId]!!
            assertTrue(
                "Folder ${folder.name} (typeDefault=${folder.typeDefault}) must be protected for bulk delete",
                InventoryActionLogic.isProtectedForBulkDelete(state, folder),
            )
            // Even when mixed with a normal user item, protected folder blocks Move, Trash, and Share
            val caps = InventoryActionLogic.bulkCapabilitiesFor(
                state = state,
                targets = listOf(InventoryTarget.Item(notecardItem), InventoryTarget.Folder(folder)),
            )
            assertTrue(caps.hasProtectedSelection)
            assertFalse("Protected folder ${folder.name} must block bulk Move", caps.canMove)
            assertFalse("Protected folder ${folder.name} must block bulk Delete to Trash", caps.canMoveToTrash)
            assertFalse("Protected folder ${folder.name} must block bulk Share", caps.canShare)
            assertFalse(caps.canWearOrAdd)
            assertFalse(caps.canDetach)
        }

        // Non-protected user folder + item allow bulk Move and bulk Delete to Trash
        val customFolder = state.folders[customFolderId]!!
        assertFalse(InventoryActionLogic.isProtectedForBulkDelete(state, customFolder))
        val userBulkCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(customFolder), InventoryTarget.Item(notecardItem)),
        )
        assertFalse(userBulkCaps.hasProtectedSelection)
        assertTrue(userBulkCaps.canMove)
        assertTrue(userBulkCaps.canMoveToTrash)
        assertFalse("Folder selection disables Wear/Add", userBulkCaps.canWearOrAdd)
    }

    @Test
    fun eligibleBulkMoveTargetsExcludeTrashAndAllSelectedFolderSubtrees() {
        val state = sampleState()
        val customFolder = state.folders[customFolderId]!!
        val destinations = InventoryActionLogic.eligibleBulkMoveTargets(
            state = state,
            targets = listOf(InventoryTarget.Folder(customFolder), InventoryTarget.Item(landmarkItem)),
        ).map { it.id }.toSet()

        assertTrue(rootId in destinations)
        assertTrue(notecardsId in destinations)
        assertFalse("Cannot bulk-move folder into itself", customFolderId in destinations)
        assertFalse("Cannot bulk-move folder into descendant", nestedCustomId in destinations)
        assertFalse("Bulk move excludes Trash", trashId in destinations)
        assertFalse("Bulk move excludes Trash descendants", trashedSubfolderId in destinations)
    }

    @Test
    fun formatBulkActionSummaryReportsSuccessPartialFailureAndAllFailure() {
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_inventory_bulk_succeeded, 1, "Moved", 1),
            InventoryActionLogic.formatBulkActionSummary("Moved", succeeded = 1, failed = 0),
        )
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_inventory_bulk_succeeded, 4, "Moved", 4),
            InventoryActionLogic.formatBulkActionSummary("Moved", succeeded = 4, failed = 0),
        )
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_inventory_bulk_partial, 3, "Moved to Trash", 3, 2),
            InventoryActionLogic.formatBulkActionSummary("Moved to Trash", succeeded = 3, failed = 2),
        )
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_inventory_bulk_failed, 1, 1),
            InventoryActionLogic.formatBulkActionSummary("Moved", succeeded = 0, failed = 1),
        )
        assertEquals(
            UiText.PluralResource(app.linkpoint.viewer.R.plurals.social_inventory_bulk_failed, 5, 5),
            InventoryActionLogic.formatBulkActionSummary("Moved", succeeded = 0, failed = 5),
        )
        assertEquals(
            UiText.StringResource(app.linkpoint.viewer.R.string.social_inventory_bulk_none_changed),
            InventoryActionLogic.formatBulkActionSummary("Moved", succeeded = 0, failed = 0),
        )
    }

    @Test
    fun inventoryScreenWiresMultiSelectToolbarCheckboxesBulkBarConfirmDialogAndSnackbar() {
        val infoSrc = listOf(
            "InventoryScreen.kt",
            "InventoryScreenActionRunners.kt",
            "InventoryModalsHost.kt",
            "InventoryHeaderAndBreadcrumbs.kt",
            "InventoryContentListSection.kt",
            "InventoryFolderAndItemRows.kt",
            "InventorySearchAndStatusSection.kt",
        ).joinToString("\n", transform = ::readUiFile)
        assertTrue("Must expose multi-select toggle", infoSrc.contains("inventory_multi_select_toggle"))
        assertTrue("Must expose Select All control", infoSrc.contains("inventory_multi_select_select_all"))
        assertTrue("Must expose Clear selection control", infoSrc.contains("inventory_multi_select_clear"))
        assertTrue("Must render skin-native checkbox indicator", infoSrc.contains("SkinCheckboxIndicator("))
        assertTrue("Must render contextual bulk action bar", infoSrc.contains("inventory_bulk_action_bar"))
        assertTrue("Must confirm destructive bulk delete once", infoSrc.contains("inventory_bulk_delete_dialog"))
        assertTrue("Must invoke bulk trash on ViewerSession", infoSrc.contains("trashInventoryTargetsBulkAsync("))
        assertTrue("Must invoke bulk move on ViewerSession", infoSrc.contains("moveInventoryTargetsBulkAsync("))
        assertTrue("Must invoke bulk wear/add on ViewerSession", infoSrc.contains("wearOrAddItemsBulkAsync("))
        assertTrue("Must invoke bulk detach on ViewerSession", infoSrc.contains("detachItemsBulkAsync("))
        assertTrue("Must invoke bulk share on ViewerSession", infoSrc.contains("shareInventoryTargetsBulkAsync("))
        assertTrue("Must invoke bulk restore on ViewerSession", infoSrc.contains("restoreInventoryTargetsBulkAsync("))
        assertTrue("Must invoke bulk permanent delete on ViewerSession", infoSrc.contains("deleteInventoryTargetsPermanentlyBulkAsync("))
        assertTrue("Must expose bulk restore button", infoSrc.contains("inventory_bulk_restore"))
        assertTrue("Must expose bulk delete permanently button", infoSrc.contains("inventory_bulk_delete_permanently"))
        assertTrue("Must confirm destructive bulk permanent delete once", infoSrc.contains("inventory_bulk_permanent_delete_dialog"))
        assertTrue("Must surface bulk error details banner", infoSrc.contains("inventory_bulk_error_banner"))
        assertTrue("Must show completion snackbar summary", infoSrc.contains("formatBulkActionSummary("))
    }

    @Test
    fun settingsFilterMatchesSettingsAssetsAndUnwrapsAtLinkItems() {
        val settingsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000056")
        val skyItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000056"),
            parentId = settingsFolderId,
            name = "Alpine Sunset Sky",
            assetType = InventoryActionLogic.ASSET_SETTINGS,
            invType = 25,
            description = "Warm sunset sky",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000056"),
            flags = 0,
        )
        val waterLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000057"),
            parentId = customFolderId,
            name = "Favorite Sky Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 25,
            description = "Link to Alpine Sunset Sky",
            assetId = skyItem.id,
        )
        val dayCycleItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000058"),
            parentId = settingsFolderId,
            name = "Full Day Cycle",
            assetType = InventoryActionLogic.ASSET_SETTINGS,
            invType = 25,
            description = "4-phase cycle",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000058"),
            flags = 2,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + (settingsFolderId to InventoryFolder(settingsFolderId, rootId, "Settings", 56, 1)),
            items = base.items +
                (settingsFolderId to listOf(skyItem, dayCycleItem)) +
                (customFolderId to listOf(waterLink)),
            loaded = base.loaded + settingsFolderId + customFolderId,
        )

        assertTrue(
            "ASSET_TYPE_FILTER_CHIPS must include Settings (56)",
            InventoryActionLogic.ASSET_TYPE_FILTER_CHIPS.any { it.assetType == InventoryActionLogic.ASSET_SETTINGS },
        )
        assertEquals(setOf(InventoryActionLogic.ASSET_SETTINGS), InventoryAssetFilter.SETTINGS.assetTypes)

        val filter = InventoryFilterState(tab = InventoryTab.ALL, assetFilter = InventoryAssetFilter.SETTINGS)
        assertTrue(InventoryActionLogic.matchesFilters(state, skyItem, "", filter))
        assertTrue(InventoryActionLogic.matchesFilters(state, waterLink, "", filter))
        assertFalse(InventoryActionLogic.matchesFilters(state, landmarkItem, "", filter))

        val visible = InventoryActionLogic.resolveVisibleEntries(state, rootId, "", filter)
        assertEquals(
            listOf("Alpine Sunset Sky", "Favorite Sky Link", "Full Day Cycle"),
            visible.items.map { it.name },
        )

        val collected = InventoryActionLogic.collectSettingsItems(state, query = "alpine")
        assertEquals(listOf("Alpine Sunset Sky", "Favorite Sky Link"), collected.map { it.name })

        assertEquals(app.linkpoint.core.env.EnvironmentSettingsKind.SKY, InventoryActionLogic.inferSettingsKind(skyItem))
        assertEquals(app.linkpoint.core.env.EnvironmentSettingsKind.DAY_CYCLE, InventoryActionLogic.inferSettingsKind(dayCycleItem))
        assertEquals(
            app.linkpoint.core.env.EnvironmentSettingsKind.WATER,
            InventoryActionLogic.inferSettingsKind(skyItem.copy(flags = 1)),
        )
    }

    @Test
    fun folderCapabilitiesInspectLoadedSubtreeForShareabilityAndNoCopyConfirm() {
        val noTransferNested = InventoryItem(
            id = UUID.fromString("61000000-0000-4000-8000-000000000001"),
            parentId = nestedCustomId,
            name = "Locked Object",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY,
        )
        val noCopyNested = InventoryItem(
            id = UUID.fromString("61000000-0000-4000-8000-000000000002"),
            parentId = nestedCustomId,
            name = "Rare Ticket",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val linkNested = InventoryItem(
            id = UUID.fromString("61000000-0000-4000-8000-000000000003"),
            parentId = nestedCustomId,
            name = "Shirt Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val copyTransNested = InventoryItem(
            id = UUID.fromString("61000000-0000-4000-8000-000000000004"),
            parentId = nestedCustomId,
            name = "Shareable Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val base = sampleState()
        val customFolder = base.folders[customFolderId]!!

        val blockedNoTransfer = InventoryActionLogic.capabilitiesFor(
            state = base.copy(items = base.items + (nestedCustomId to listOf(noTransferNested))),
            target = InventoryTarget.Folder(customFolder),
        )
        assertFalse("Folder with non-transferable nested item must block share", blockedNoTransfer.canShare)
        assertFalse(blockedNoTransfer.requiresNoCopyTransferConfirm)

        val blockedLink = InventoryActionLogic.capabilitiesFor(
            state = base.copy(items = base.items + (nestedCustomId to listOf(linkNested))),
            target = InventoryTarget.Folder(customFolder),
        )
        assertFalse("Folder with inventory link must block share", blockedLink.canShare)
        assertFalse(blockedLink.requiresNoCopyTransferConfirm)

        val noCopyState = base.copy(items = base.items + (nestedCustomId to listOf(copyTransNested, noCopyNested)))
        val noCopyCaps = InventoryActionLogic.capabilitiesFor(
            state = noCopyState,
            target = InventoryTarget.Folder(customFolder),
        )
        assertTrue("Folder with transferable no-copy item can share", noCopyCaps.canShare)
        assertTrue("Folder with no-copy nested item must require no-copy confirm", noCopyCaps.requiresNoCopyTransferConfirm)

        val bulkFolderNoCopyCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = noCopyState,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertTrue(bulkFolderNoCopyCaps.canShare)
        assertTrue(bulkFolderNoCopyCaps.requiresNoCopyTransferConfirm)

        val copyableCaps = InventoryActionLogic.capabilitiesFor(
            state = base.copy(items = base.items + (nestedCustomId to listOf(copyTransNested))),
            target = InventoryTarget.Folder(customFolder),
        )
        assertTrue(copyableCaps.canShare)
        assertFalse(copyableCaps.requiresNoCopyTransferConfirm)
    }

    @Test
    fun bulkCapabilitiesExposeRestoreAndPermanentDeleteForTrashSelections() {
        val state = sampleState()
        val trashedFolder = state.folders[trashedSubfolderId]!!

        val trashCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(trashedFolder), InventoryTarget.Item(trashedItem)),
        )
        assertTrue(trashCaps.canRestoreFromTrash)
        assertTrue(trashCaps.canDeletePermanently)
        assertFalse(trashCaps.canMoveToTrash)
        assertTrue(trashCaps.hasAnyAction)

        val mixedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(trashedItem), InventoryTarget.Item(notecardItem)),
        )
        assertFalse(mixedCaps.canRestoreFromTrash)
        assertFalse(mixedCaps.canDeletePermanently)
        assertFalse(mixedCaps.canMoveToTrash)

        val trashRoot = state.folders[trashId]!!
        val protectedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(trashRoot)),
        )
        assertFalse(protectedCaps.canRestoreFromTrash)
        assertFalse(protectedCaps.canDeletePermanently)
        assertFalse(protectedCaps.hasAnyAction)
    }

    @Test
    fun selectAllReplacesPreviousOffScreenSelection() {
        val hiddenId = UUID.fromString("62000000-0000-4000-8000-000000000001")
        val visibleId = UUID.fromString("62000000-0000-4000-8000-000000000002")
        val state = InventorySelectionState().enterMultiSelect(hiddenId)
        val replaced = state.selectAll(listOf(visibleId))
        assertEquals(setOf(visibleId), replaced.selectedIds)
    }

    @Test
    fun globalSearchReturnsAtLinkItemsMatchingOnlyResolvedTargetNameOrDescription() {
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val landmarkLink = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000101"),
            parentId = outfitFolderId,
            name = "Favorite Shortcut",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 3,
            description = "",
            assetId = landmarkItem.id,
        )
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + (outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Favorites", 47, 1)),
            items = base.items + (outfitFolderId to listOf(landmarkLink)),
            loaded = base.loaded + outfitFolderId,
        )

        // Query matches only resolved target name ("clubhub")
        val byTargetName = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "clubhub",
            filter = InventoryFilterState(tab = InventoryTab.ALL, assetFilter = InventoryAssetFilter.LANDMARKS),
        )
        assertTrue(byTargetName.isGlobalSearch)
        assertTrue(
            "Global search must include AT_LINK whose resolved target name matches query",
            landmarkLink.id in byTargetName.items.map { it.id },
        )

        // Query matches only resolved target description ("Live music venue")
        val byTargetDesc = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Live music",
            filter = InventoryFilterState(tab = InventoryTab.ALL),
        )
        assertTrue(byTargetDesc.isGlobalSearch)
        assertTrue(
            "Global search must include AT_LINK whose resolved target description matches query",
            landmarkLink.id in byTargetDesc.items.map { it.id },
        )
    }

    @Test
    fun capabilitiesForEnforcesCopyPermissionAndItemUseTrashGuardrail() {
        val state = sampleState()

        val copyableActive = notecardItem.copy(ownerMask = InventoryPermissions.PERM_COPY)
        val copyableCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(copyableActive))
        assertTrue("Copyable active non-link item must allow copy", copyableCaps.canCopy)
        assertTrue("Active item must allow active item actions", copyableCaps.canUseItemActions)

        val noCopyActive = notecardItem.copy(ownerMask = InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER)
        val noCopyCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(noCopyActive))
        assertFalse("No-copy item must not allow Copy to Folder", noCopyCaps.canCopy)
        assertTrue("Active no-copy item still allows active item actions", noCopyCaps.canUseItemActions)

        val trashedCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedItem))
        assertFalse("Trashed item must not allow Copy to Folder", trashedCaps.canCopy)
        assertFalse("Trashed item must block active item actions", trashedCaps.canUseItemActions)
        assertTrue("Trashed item keeps Restore from Trash", trashedCaps.canRestoreFromTrash)
        assertTrue("Trashed item keeps Properties", trashedCaps.canViewProperties)
        assertTrue("Trashed item keeps permanent delete", trashedCaps.canDeletePermanentlyWithConfirm)

        val folderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders[customFolderId]!!))
        assertFalse("Folders do not expose item-use actions", folderCaps.canUseItemActions)
    }

    @Test
    fun primaryTapDecisionRoutesTrashedItemsToActionSheet() {
        val state = sampleState()
        val trashedLandmark = landmarkItem.copy(parentId = trashId)
        val trashedNotecard = notecardItem.copy(parentId = trashedSubfolderId)
        val trashedScript = notecardItem.copy(
            id = UUID.randomUUID(),
            parentId = trashedSubfolderId,
            name = "Trashed Script",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = 10,
        )
        val trashedFolderLink = InventoryItem(
            id = UUID.randomUUID(),
            parentId = trashId,
            name = "Trashed Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = customFolderId,
        )

        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedLandmark))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedNotecard))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedItem))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedScript))
        assertEquals(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET, InventoryActionLogic.primaryTapDecision(state, trashedFolderLink))
    }

    @Test
    fun eligibleMoveTargetsAndBulkMoveTargetsExcludeCurrentOutfitAndItsSubtree() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val cofChildId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                cofChildId to InventoryFolder(cofChildId, cofId, "COF Subfolder", -1, 1),
            ),
        )

        val singleTargets = state.eligibleMoveTargets().map { it.id }.toSet()
        assertFalse("Current Outfit must be excluded from move/copy/link targets", cofId in singleTargets)
        assertFalse("Current Outfit descendants must be excluded from move/copy/link targets", cofChildId in singleTargets)
        assertTrue(customFolderId in singleTargets)

        val bulkTargets = InventoryActionLogic.eligibleBulkMoveTargets(
            state = state,
            targets = listOf(InventoryTarget.Item(landmarkItem)),
        ).map { it.id }.toSet()
        assertFalse("Current Outfit must be excluded from bulk move targets", cofId in bulkTargets)
        assertFalse("Current Outfit descendants must be excluded from bulk move targets", cofChildId in bulkTargets)
    }

    @Test
    fun inventoryActionBottomSheetGatesActiveActionsOnCanUseItemActionsAndPreservesCleanupActions() {
        val infoSrc = listOf(
            "InventoryScreen.kt",
            "InventoryActionBottomSheet.kt",
        ).joinToString("\n", transform = ::readUiFile)
        val sheetSrc = infoSrc.substringAfter("private fun InventoryActionBottomSheet(")

        assertTrue("Action sheet must gate active item actions on caps.canUseItemActions", sheetSrc.contains("if (caps.canUseItemActions)"))
        assertTrue("Action sheet must keep Detach accessible when attached", sheetSrc.contains("if (caps.canUseItemActions || isAttachedItem)"))
        assertTrue("Action sheet must keep Deactivate Gesture accessible when active", sheetSrc.contains("if (caps.canUseItemActions || isActiveGesture)"))
        assertTrue("Action sheet must gate Unpack Box on caps.canUseItemActions", sheetSrc.contains("if (caps.canUseItemActions && inv.effectiveAssetType(item) == InventoryActionLogic.ASSET_OBJECT)"))
    }

    @Test
    fun isItemAttachedRejectsNonAttachableCofWearablesAndFolderLinks() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val shape = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000010"),
            parentId = customFolderId,
            name = "Base Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHAPE.code,
        )
        val shirt = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000011"),
            parentId = customFolderId,
            name = "Studio Tee",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
        )
        val shapeCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000012"),
            parentId = cofId,
            name = "Base Shape",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = shape.id,
            flags = WearableType.SHAPE.code,
        )
        val shirtCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000013"),
            parentId = cofId,
            name = "Studio Tee",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = shirt.id,
            flags = WearableType.SHIRT.code,
        )
        val baseOutfitFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000014"),
            parentId = cofId,
            name = "Everyday Outfit",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = outfitFolderId,
        )
        val unloadedMeshLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000015"),
            parentId = cofId,
            name = "Unloaded Mesh HUD",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 22,
            description = "",
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000099"),
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Everyday Outfit", 47, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(shape, shirt),
                cofId to listOf(shapeCofLink, shirtCofLink, baseOutfitFolderLink, unloadedMeshLink),
            ),
        )

        assertFalse("Body part in COF must not be treated as attached object", InventoryActionLogic.isItemAttached(shape, state, emptySet()))
        assertFalse("Body part COF link must not be treated as attached object", InventoryActionLogic.isItemAttached(shapeCofLink, state, emptySet()))
        assertFalse("Clothing in COF must not be treated as attached object", InventoryActionLogic.isItemAttached(shirt, state, emptySet()))
        assertFalse("Clothing COF link must not be treated as attached object", InventoryActionLogic.isItemAttached(shirtCofLink, state, emptySet()))
        assertFalse("Folder link in COF must not be treated as attached object", InventoryActionLogic.isItemAttached(baseOutfitFolderLink, state, emptySet()))
        assertFalse(
            "Body part must not be treated as attached even if its ID appears in wornAttachmentIds",
            InventoryActionLogic.isItemAttached(shape, state, setOf(shape.id)),
        )
        assertTrue(
            "Unloaded mesh AT_LINK in COF must still be classified as attached via invType fallback",
            InventoryActionLogic.isItemAttached(unloadedMeshLink, state, emptySet()),
        )
    }

    @Test
    fun bulkCapabilitiesForBlocksDetachOnCofBodyPartsAndFolderLinks() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val shape = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000020"),
            parentId = customFolderId,
            name = "Base Shape",
            assetType = InventoryActionLogic.ASSET_BODY_PART,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHAPE.code,
        )
        val shirt = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000021"),
            parentId = customFolderId,
            name = "Studio Tee",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.SHIRT.code,
        )
        val visor = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000022"),
            parentId = customFolderId,
            name = "Cyber Visor",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val shapeCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000023"),
            parentId = cofId,
            name = "Base Shape",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = shape.id,
            flags = WearableType.SHAPE.code,
        )
        val shirtCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000024"),
            parentId = cofId,
            name = "Studio Tee",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = shirt.id,
            flags = WearableType.SHIRT.code,
        )
        val visorCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000025"),
            parentId = cofId,
            name = "Cyber Visor",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 22,
            description = "",
            assetId = visor.id,
        )
        val baseOutfitFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000026"),
            parentId = cofId,
            name = "Everyday Outfit",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = outfitFolderId,
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Everyday Outfit", 47, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(shape, shirt, visor),
                cofId to listOf(shapeCofLink, shirtCofLink, visorCofLink, baseOutfitFolderLink),
            ),
        )
        val wornWearables = mapOf(
            WearableType.SHAPE to listOf(WornWearable(WearableType.SHAPE, shape.id, shape.assetId!!, shape.name)),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirt.id, shirt.assetId!!, shirt.name)),
        )

        val detachableCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(visor)),
            wornWearables = wornWearables,
        )
        assertTrue("Worn clothing and COF-linked mesh attachment must allow bulk Detach", detachableCaps.canDetach)

        val withCofBodyPartCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(shape)),
            wornWearables = wornWearables,
        )
        assertFalse("COF-linked mandatory body part must block bulk Detach", withCofBodyPartCaps.canDetach)

        val withCofFolderLinkCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(shirt), InventoryTarget.Item(baseOutfitFolderLink)),
            wornWearables = wornWearables,
        )
        assertFalse("COF folder link must block bulk Detach", withCofFolderLinkCaps.canDetach)
    }

    @Test
    fun wornTabExcludesFolderLinksFromCurrentOutfitFolder() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")
        val jacket = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000030"),
            parentId = customFolderId,
            name = "Mesh Jacket",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val jacketCofLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000031"),
            parentId = cofId,
            name = "Mesh Jacket",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = jacket.id,
        )
        val baseOutfitFolderLink = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000032"),
            parentId = cofId,
            name = "Base Outfit",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "",
            assetId = outfitFolderId,
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Base Outfit", 47, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(jacket),
                cofId to listOf(jacketCofLink, baseOutfitFolderLink),
            ),
        )

        val visible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
        )

        assertEquals(listOf(jacket.id), visible.items.map { it.id })
        assertFalse(
            "Worn tab must exclude ASSET_LINK_FOLDER entries from Current Outfit",
            visible.items.any { it.assetType == InventoryActionLogic.ASSET_LINK_FOLDER },
        )
    }

    @Test
    fun inventoryScreenWiresFolderLinkNavigationAndOutfitActions() {
        val infoSrc = listOf(
            "InventoryScreen.kt",
            "InventoryClassicBody.kt",
            "InventoryActionBottomSheet.kt",
            "InventoryActionSheetRows.kt",
        ).joinToString("\n", transform = ::readUiFile)
        val openLinkedBlock = infoSrc.substringAfter("InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER -> {")
            .substringBefore("InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR")
        assertTrue("OPEN_LINKED_FOLDER must clear active filters", openLinkedBlock.contains("clearSearchAndFilters()"))
        assertTrue(
            "OPEN_LINKED_FOLDER must pass the resolved navigation location to the screen callback",
            openLinkedBlock.contains("onNavigateToLocation(") &&
                openLinkedBlock.contains("InventoryNavigationLocation(") &&
                openLinkedBlock.contains("InventoryTab.ALL"),
        )
        assertTrue(
            "InventoryScreen must bind primary-pane navigateToLocation to host.inventoryNavigation.navigateToLocation",
            infoSrc.contains("onNavigateToLocation = ::navigateToLocation") &&
                infoSrc.contains("host.inventoryNavigation.navigateToLocation("),
        )
        val sheetFolderLinkBlock = infoSrc.substringAfter("InventoryActionLogic.ASSET_LINK_FOLDER -> {")
            .substringBefore("InventoryActionLogic.ASSET_ANIMATION -> {")
        assertTrue(
            "InventoryActionBottomSheet must resolve linked folder for ASSET_LINK_FOLDER",
            sheetFolderLinkBlock.contains("inv.resolveLinkedFolderId(item)"),
        )
        assertTrue(
            "InventoryActionBottomSheet must gate folder link actions on caps.canUseItemActions",
            sheetFolderLinkBlock.contains("caps.canUseItemActions"),
        )
        assertTrue(
            "InventoryActionBottomSheet must guard linked folders with InventoryActionLogic.canWearFolder",
            sheetFolderLinkBlock.contains("InventoryActionLogic.canWearFolder(inv, linkedFolder)"),
        )
        assertTrue(
            "InventoryActionBottomSheet must delegate linked-folder outfit actions",
            sheetFolderLinkBlock.contains("InventoryLinkedFolderOutfitActions(") &&
                sheetFolderLinkBlock.contains("onWearFolderOutfit = onWearFolderOutfit"),
        )
        val linkedFolderActionsBlock = infoSrc.substringAfter("internal fun InventoryLinkedFolderOutfitActions(")
            .substringBefore("internal fun InventoryActionFolderCreateRows(")
        assertTrue(
            "InventoryLinkedFolderOutfitActions must invoke onWearFolderOutfit for Wear",
            linkedFolderActionsBlock.contains("onWearFolderOutfit(linkedFolder, true)"),
        )
        assertTrue(
            "InventoryLinkedFolderOutfitActions must invoke onWearFolderOutfit for Add",
            linkedFolderActionsBlock.contains("onWearFolderOutfit(linkedFolder, false)"),
        )
    }

    @Test
    fun currentOutfitExcludedFromMoveTargetsAndBlocksRawMutations() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val cofSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val wornShirtId = UUID.fromString("10000000-0000-4000-8000-000000000091")
        val cofLinkId = UUID.fromString("10000000-0000-4000-8000-000000000092")
        val cofDirectItemId = UUID.fromString("10000000-0000-4000-8000-000000000093")

        val wornShirt = InventoryItem(
            id = wornShirtId,
            parentId = customFolderId,
            name = "Worn Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000091"),
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val cofLink = InventoryItem(
            id = cofLinkId,
            parentId = cofId,
            name = "Worn Jacket",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = wornShirtId,
            flags = WearableType.JACKET.code,
            ownerMask = InventoryPermissions.PERM_ALL,
        )
        val cofDirectItem = wornShirt.copy(
            id = cofDirectItemId,
            parentId = cofSubfolderId,
            name = "Nested COF Item",
        )

        val base = sampleState()
        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val cofSubfolder = InventoryFolder(cofSubfolderId, cofId, "Nested COF", -1, 1)
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to cofFolder,
                cofSubfolderId to cofSubfolder,
            ),
            items = base.items + mapOf(
                customFolderId to listOf(wornShirt),
                cofId to listOf(cofLink),
                cofSubfolderId to listOf(cofDirectItem),
            ),
            loaded = base.loaded + setOf(customFolderId, cofId, cofSubfolderId),
        )

        assertTrue(state.isCurrentOutfitFolder(cofId))
        assertTrue(state.isCurrentOutfitFolder(cofSubfolderId))
        assertFalse(state.isCurrentOutfitFolder(customFolderId))
        assertTrue(state.isItemInCurrentOutfit(cofLink))
        assertTrue(state.isItemInCurrentOutfit(cofDirectItem))
        assertFalse(state.isItemInCurrentOutfit(wornShirt))

        val moveTargets = state.eligibleMoveTargets(movingFolderId = null).map { it.id }
        assertFalse("eligibleMoveTargets must exclude Current Outfit", cofId in moveTargets)
        assertFalse("eligibleMoveTargets must exclude Current Outfit descendants", cofSubfolderId in moveTargets)

        val bulkTargets = InventoryActionLogic.eligibleBulkMoveTargets(
            state = state,
            targets = listOf(InventoryTarget.Item(notecardItem)),
        ).map { it.id }
        assertFalse("eligibleBulkMoveTargets must exclude Current Outfit", cofId in bulkTargets)
        assertFalse("eligibleBulkMoveTargets must exclude Current Outfit descendants", cofSubfolderId in bulkTargets)

        for (folder in listOf(cofFolder, cofSubfolder)) {
            val folderCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(folder))
            assertFalse("COF folder ${folder.name} must block subfolder creation", folderCaps.canCreateSubfolder)
            assertFalse("COF folder ${folder.name} must block rename", folderCaps.canRename)
            assertFalse("COF folder ${folder.name} must block move", folderCaps.canMove)
            assertFalse("COF folder ${folder.name} must block move to Trash", folderCaps.canMoveToTrash)
            assertFalse("COF folder ${folder.name} must block permanent delete", folderCaps.canDeletePermanentlyWithConfirm)
            assertFalse("COF folder ${folder.name} must block share", folderCaps.canShare)
            assertTrue("COF folder ${folder.name} must be protected for bulk delete", InventoryActionLogic.isProtectedForBulkDelete(state, folder))
        }

        for (cofItem in listOf(cofLink, cofDirectItem)) {
            val itemCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(cofItem))
            assertFalse("COF item must block subfolder creation", itemCaps.canCreateSubfolder)
            assertFalse("COF item must block rename", itemCaps.canRename)
            assertFalse("COF item must block move", itemCaps.canMove)
            assertFalse("COF item must block copy", itemCaps.canCopy)
            assertFalse("COF item must block link creation", itemCaps.canCreateLink)
            assertFalse("COF item must block move to Trash", itemCaps.canMoveToTrash)
            assertFalse("COF item must block permanent delete", itemCaps.canDeletePermanentlyWithConfirm)
            assertFalse("COF item must block share", itemCaps.canShare)
            assertTrue("COF item must still allow Properties", itemCaps.canViewProperties)
            assertTrue("COF item must keep active wearable/detach actions available", itemCaps.canUseItemActions)
        }

        val wornMap = mapOf(
            WearableType.JACKET to listOf(
                WornWearable(
                    wearableType = WearableType.JACKET,
                    itemId = wornShirtId,
                    assetId = wornShirt.assetId!!,
                    name = wornShirt.name,
                ),
            ),
        )
        val bulkCofCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(cofLink)),
            wornWearables = wornMap,
        )
        assertFalse("Bulk move must be disabled for COF links", bulkCofCaps.canMove)
        assertFalse("Bulk move to Trash must be disabled for COF links", bulkCofCaps.canMoveToTrash)
        assertFalse("Bulk permanent delete must be disabled for COF links", bulkCofCaps.canDeletePermanently)
        assertFalse("Bulk share must be disabled for COF links", bulkCofCaps.canShare)
        assertTrue("Bulk detach/take-off must remain enabled for worn COF links", bulkCofCaps.canDetach)
    }

    @Test
    fun capabilitiesForBlocksItemActionsForLinksTargetingTrash() {
        val trashedShirtId = UUID.fromString("10000000-0000-4000-8000-000000000095")
        val linkToTrashedId = UUID.fromString("10000000-0000-4000-8000-000000000096")
        val trashedShirt = InventoryItem(
            id = trashedShirtId,
            parentId = trashId,
            name = "Trashed Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000095"),
            flags = WearableType.SHIRT.code,
        )
        val linkToTrashed = InventoryItem(
            id = linkToTrashedId,
            parentId = customFolderId,
            name = "Link to Trashed Shirt",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = trashedShirtId,
            flags = WearableType.SHIRT.code,
        )
        val base = sampleState()
        val state = base.copy(
            items = base.items + mapOf(
                trashId to listOf(trashedShirt),
                customFolderId to listOf(linkToTrashed),
            ),
        )

        val trashedCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedShirt))
        assertFalse("Trashed item must hide active item actions", trashedCaps.canUseItemActions)
        assertTrue("Trashed item must keep Restore from Trash", trashedCaps.canRestoreFromTrash)
        assertTrue("Trashed item must keep Delete Permanently", trashedCaps.canDeletePermanentlyWithConfirm)
        assertTrue("Trashed item must keep Properties", trashedCaps.canViewProperties)

        val linkCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(linkToTrashed))
        assertFalse("Link resolving into Trash must hide active item actions", linkCaps.canUseItemActions)
    }

    @Test
    fun inventoryScreenGatesToolbarAndOutfitBannerOnCurrentOutfitSubtree() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val cofSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000146")
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                cofSubfolderId to InventoryFolder(cofSubfolderId, cofId, "Subfolder", -1, 1),
            ),
            loaded = base.loaded + setOf(cofId, cofSubfolderId),
        )
        val cofVisible = InventoryActionLogic.resolveVisibleEntries(state, cofId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val cofContext = InventoryActionLogic.resolveTabFolderContext(state, InventoryTab.ALL, cofId, cofVisible)
        assertTrue("Current Outfit root must set isInCurrentOutfitSubtree", cofContext.isInCurrentOutfitSubtree)
        assertFalse("Current Outfit root must disable canCreateInFolder", cofContext.canCreateInFolder)
        assertFalse("Current Outfit root must disable canWearFolderOutfit", cofContext.canWearFolderOutfit)

        val cofSubVisible = InventoryActionLogic.resolveVisibleEntries(state, cofSubfolderId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val cofSubContext = InventoryActionLogic.resolveTabFolderContext(state, InventoryTab.ALL, cofSubfolderId, cofSubVisible)
        assertTrue("Current Outfit subfolder must set isInCurrentOutfitSubtree", cofSubContext.isInCurrentOutfitSubtree)
        assertFalse("Current Outfit subfolder must disable canCreateInFolder", cofSubContext.canCreateInFolder)
        assertFalse("Current Outfit subfolder must disable canWearFolderOutfit", cofSubContext.canWearFolderOutfit)

        val infoSrc = listOf(
            "InventoryScreen.kt",
            "InventoryHeaderAndBreadcrumbs.kt",
            "InventorySearchAndStatusSection.kt",
        ).joinToString("\n", transform = ::readUiFile)
        assertTrue(
            "InventoryScreen must resolve tabContext via InventoryActionLogic.resolveTabFolderContext",
            infoSrc.contains("InventoryActionLogic.resolveTabFolderContext("),
        )
        assertTrue(
            "InventoryScreen toolbar creation buttons must be gated on tabContext.canCreateInFolder",
            infoSrc.contains("else if (tabContext.canCreateInFolder)"),
        )
        assertTrue(
            "InventoryScreen folder outfit banner must be gated on tabContext.canWearFolderOutfit",
            infoSrc.contains("if (wearableCountInFolder > 0 && tabContext.canWearFolderOutfit && outfitFolderId != null)"),
        )
    }

    @Test
    fun capabilitiesForAndBulkCapabilitiesForFlagUnloadedShareSubtreesAndRecomputeAfterLoad() {
        val base = sampleState()
        val customFolder = base.folders[customFolderId]!!

        // In sampleState(), customFolderId is not in loaded while nestedCustomId is loaded.
        val unloadedCaps = InventoryActionLogic.capabilitiesFor(base, InventoryTarget.Folder(customFolder))
        assertTrue("Unloaded folder remains shareable so picker can trigger prefetch", unloadedCaps.canShare)
        assertTrue("Unloaded folder in subtree must flag hasUnloadedShareSubtree", unloadedCaps.hasUnloadedShareSubtree)

        val unloadedBulkCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = base,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertTrue(unloadedBulkCaps.canShare)
        assertTrue(unloadedBulkCaps.hasUnloadedShareSubtree)

        // Once every folder in the subtree is loaded with a no-copy transferable item,
        // hasUnloadedShareSubtree clears and requiresNoCopyTransferConfirm becomes true.
        val noCopyNested = InventoryItem(
            id = UUID.fromString("61000000-0000-4000-8000-000000000010"),
            parentId = nestedCustomId,
            name = "Rare Ticket",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val fullyLoadedNoCopyState = base.copy(
            items = base.items + (nestedCustomId to listOf(noCopyNested)),
            loaded = base.loaded + customFolderId + nestedCustomId,
        )
        val loadedNoCopyCaps = InventoryActionLogic.capabilitiesFor(
            fullyLoadedNoCopyState,
            InventoryTarget.Folder(customFolder),
        )
        assertTrue(loadedNoCopyCaps.canShare)
        assertFalse(loadedNoCopyCaps.hasUnloadedShareSubtree)
        assertTrue(loadedNoCopyCaps.requiresNoCopyTransferConfirm)
        assertNull(InventoryActionLogic.shareValidationError(fullyLoadedNoCopyState, InventoryTarget.Folder(customFolder)))

        val loadedBulkNoCopyCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = fullyLoadedNoCopyState,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertTrue(loadedBulkNoCopyCaps.canShare)
        assertFalse(loadedBulkNoCopyCaps.hasUnloadedShareSubtree)
        assertTrue(loadedBulkNoCopyCaps.requiresNoCopyTransferConfirm)
        assertNull(
            InventoryActionLogic.bulkShareValidationError(
                fullyLoadedNoCopyState,
                listOf(InventoryTarget.Folder(customFolder)),
            ),
        )

        // When a newly loaded subfolder contains a link or no-transfer item, canShare flips to false
        // and shareValidationError explains why.
        val linkNested = noCopyNested.copy(
            id = UUID.fromString("61000000-0000-4000-8000-000000000011"),
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val loadedLinkState = fullyLoadedNoCopyState.copy(
            items = fullyLoadedNoCopyState.items + (nestedCustomId to listOf(linkNested)),
        )
        val linkCaps = InventoryActionLogic.capabilitiesFor(loadedLinkState, InventoryTarget.Folder(customFolder))
        assertFalse(linkCaps.canShare)
        assertFalse(linkCaps.hasUnloadedShareSubtree)
        assertEquals(
            InventoryShareBlockedReason.FOLDER_CONTAINS_LINKS,
            InventoryActionLogic.shareValidationError(loadedLinkState, InventoryTarget.Folder(customFolder)),
        )

        val noTransferNested = noCopyNested.copy(
            id = UUID.fromString("61000000-0000-4000-8000-000000000012"),
            ownerMask = InventoryPermissions.PERM_COPY,
        )
        val loadedNoTransferState = fullyLoadedNoCopyState.copy(
            items = fullyLoadedNoCopyState.items + (nestedCustomId to listOf(noTransferNested)),
        )
        val noTransferBulkCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = loadedNoTransferState,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertFalse(noTransferBulkCaps.canShare)
        assertFalse(noTransferBulkCaps.hasUnloadedShareSubtree)
        assertEquals(
            InventoryShareBlockedReason.FOLDER_CONTAINS_NON_TRANSFERABLE,
            InventoryActionLogic.bulkShareValidationError(
                loadedNoTransferState,
                listOf(InventoryTarget.Folder(customFolder)),
            ),
        )
    }

    @Test
    fun resolveTabFolderContextHandlesAllTabTrashSubtreeAndGlobalSearch() {
        val base = sampleState()
        val normalVisible = InventoryActionLogic.resolveVisibleEntries(base, customFolderId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val normalCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.ALL, customFolderId, normalVisible)
        assertEquals(customFolderId, normalCtx.actionFolderId)
        assertEquals("Builds", normalCtx.actionFolder?.name)
        assertFalse(normalCtx.isTrashRoot)
        assertFalse(normalCtx.isInTrashSubtree)
        assertFalse(normalCtx.isInCurrentOutfitSubtree)
        assertFalse(normalCtx.canEmptyTrash)
        assertEquals(0, normalCtx.trashDescendantCount)
        assertTrue(normalCtx.canCreateInFolder)
        assertTrue(normalCtx.canWearFolderOutfit)
        assertEquals(customFolderId, normalCtx.manualRefreshFolderId)
        // customFolderId is unloaded in sampleState()
        assertEquals(customFolderId, normalCtx.unloadedRefreshFolderId)
        assertEquals(listOf(customFolderId, texturesId, notecardsId, trashId), normalCtx.unloadedRefreshFolderIds)

        val trashVisible = InventoryActionLogic.resolveVisibleEntries(base, trashId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val trashCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.ALL, trashId, trashVisible)
        assertEquals(trashId, trashCtx.actionFolderId)
        assertTrue(trashCtx.isTrashRoot)
        assertTrue(trashCtx.isInTrashSubtree)
        assertTrue(trashCtx.canEmptyTrash)
        assertEquals(base.trashDescendantCount(), trashCtx.trashDescendantCount)
        assertTrue(trashCtx.trashDescendantCount > 0)
        assertFalse(trashCtx.canCreateInFolder)
        assertFalse(trashCtx.canWearFolderOutfit)

        val trashedSubVisible = InventoryActionLogic.resolveVisibleEntries(base, trashedSubfolderId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val trashedSubCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.ALL, trashedSubfolderId, trashedSubVisible)
        assertFalse(trashedSubCtx.isTrashRoot)
        assertTrue(trashedSubCtx.isInTrashSubtree)
        assertFalse(trashedSubCtx.canEmptyTrash)
        assertEquals(0, trashedSubCtx.trashDescendantCount)
        assertFalse(trashedSubCtx.canCreateInFolder)
        assertFalse(trashedSubCtx.canWearFolderOutfit)
        // trashedSubfolderId is loaded; unloadedRefreshFolderId selects the first unloaded folder in state.folders.keys
        assertEquals(texturesId, trashedSubCtx.unloadedRefreshFolderId)
        assertEquals(listOf(texturesId, notecardsId, trashId, customFolderId), trashedSubCtx.unloadedRefreshFolderIds)

        val searchVisible = InventoryActionLogic.resolveVisibleEntries(base, trashId, "skybox", InventoryFilterState(tab = InventoryTab.ALL))
        val searchCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.ALL, trashId, searchVisible)
        assertTrue(searchVisible.isGlobalSearch)
        assertFalse(searchCtx.canEmptyTrash)
        assertEquals(0, searchCtx.trashDescendantCount)
        assertFalse(searchCtx.canCreateInFolder)
        assertFalse(searchCtx.canWearFolderOutfit)
    }

    @Test
    fun resolveTabFolderContextComputesTrashDescendantCountForEmptyNestedAndSystemFolders() {
        val base = sampleState()
        val emptyTrashState = base.copy(
            folders = base.folders - trashedSubfolderId,
            items = base.items - trashId - trashedSubfolderId,
        )
        val emptyVisible = InventoryActionLogic.resolveVisibleEntries(emptyTrashState, trashId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val emptyCtx = InventoryActionLogic.resolveTabFolderContext(emptyTrashState, InventoryTab.ALL, trashId, emptyVisible)
        assertTrue(emptyCtx.canEmptyTrash)
        assertEquals(0, emptyCtx.trashDescendantCount)

        val nestedSubId = UUID.fromString("00000000-0000-4000-8000-000000000097")
        val sysSubId = UUID.fromString("00000000-0000-4000-8000-000000000098")
        val nestedItem = InventoryItem(
            id = UUID.fromString("99999999-0000-4000-8000-000000000097"),
            parentId = nestedSubId,
            name = "Nested Junk",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        val nestedState = emptyTrashState.copy(
            folders = emptyTrashState.folders + mapOf(
                trashedSubfolderId to InventoryFolder(trashedSubfolderId, trashId, "Old Folder", -1, 1),
                nestedSubId to InventoryFolder(nestedSubId, trashedSubfolderId, "Inner Folder", -1, 1),
                sysSubId to InventoryFolder(sysSubId, trashId, "System Child", 6, 1),
            ),
            items = emptyTrashState.items + (nestedSubId to listOf(nestedItem)),
        )
        val nestedVisible = InventoryActionLogic.resolveVisibleEntries(nestedState, trashId, "", InventoryFilterState(tab = InventoryTab.ALL))
        val nestedCtx = InventoryActionLogic.resolveTabFolderContext(nestedState, InventoryTab.ALL, trashId, nestedVisible)
        assertTrue(nestedCtx.canEmptyTrash)
        // 2 non-system subfolders + 1 item = 3 (Trash root and system child folder excluded).
        assertEquals(3, nestedCtx.trashDescendantCount)
    }

    @Test
    fun resolveTabFolderContextTargetsReceivedItemsOnInboxEvenWhenAllTabIsOnTrash() {
        val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val base = sampleState()
        val stateWithInbox = base.copy(
            folders = base.folders + (inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1)),
        )
        val inboxVisible = InventoryActionLogic.resolveVisibleEntries(
            state = stateWithInbox,
            currentFolderId = trashId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.INBOX),
        )
        val ctx = InventoryActionLogic.resolveTabFolderContext(stateWithInbox, InventoryTab.INBOX, trashId, inboxVisible)
        assertEquals(inboxId, ctx.actionFolderId)
        assertEquals("Received Items", ctx.actionFolder?.name)
        assertFalse("INBOX must not inherit Trash root guard from ALL tab", ctx.isTrashRoot)
        assertFalse("INBOX must not inherit Trash subtree guard from ALL tab", ctx.isInTrashSubtree)
        assertFalse("INBOX must hide Empty Trash", ctx.canEmptyTrash)
        assertTrue("INBOX must allow creating items/folders in Received Items", ctx.canCreateInFolder)
        assertTrue("INBOX must allow wearing outfit from Received Items", ctx.canWearFolderOutfit)
        assertEquals(inboxId, ctx.manualRefreshFolderId)
        assertEquals("Unloaded Received Items must be prioritized for unloadedRefreshFolderId", inboxId, ctx.unloadedRefreshFolderId)
        assertEquals(listOf(inboxId, texturesId, notecardsId, trashId, customFolderId), ctx.unloadedRefreshFolderIds)

        // When Received Items is already loaded, unloadedRefreshFolderId advances to first unloaded folder.
        val loadedInboxState = stateWithInbox.copy(loaded = stateWithInbox.loaded + inboxId)
        val loadedCtx = InventoryActionLogic.resolveTabFolderContext(loadedInboxState, InventoryTab.INBOX, trashId, inboxVisible)
        assertEquals(inboxId, loadedCtx.manualRefreshFolderId)
        assertEquals(texturesId, loadedCtx.unloadedRefreshFolderId)
        assertEquals(listOf(texturesId, notecardsId, trashId, customFolderId), loadedCtx.unloadedRefreshFolderIds)

        // When Received Items is missing, INBOX hides creation/outfit actions and never refreshes ALL tab folder.
        val missingInboxVisible = InventoryActionLogic.resolveVisibleEntries(
            state = base,
            currentFolderId = trashId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.INBOX),
        )
        val missingCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.INBOX, trashId, missingInboxVisible)
        assertNull(missingCtx.actionFolderId)
        assertNull(missingCtx.actionFolder)
        assertFalse(missingCtx.canEmptyTrash)
        assertFalse(missingCtx.canCreateInFolder)
        assertFalse(missingCtx.canWearFolderOutfit)
        assertNull("Missing Received Items must not silently refresh ALL tab folder", missingCtx.manualRefreshFolderId)
        assertEquals(texturesId, missingCtx.unloadedRefreshFolderId)
        assertEquals(listOf(texturesId, notecardsId, trashId, customFolderId), missingCtx.unloadedRefreshFolderIds)
    }

    @Test
    fun resolveTabFolderContextTargetsCurrentOutfitOnWornAndUnloadedOrRootOnRecent() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val base = sampleState()
        val stateWithCof = base.copy(
            folders = base.folders + (cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)),
        )

        val wornVisible = InventoryActionLogic.resolveVisibleEntries(
            state = stateWithCof,
            currentFolderId = customFolderId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
        )
        val wornCtx = InventoryActionLogic.resolveTabFolderContext(stateWithCof, InventoryTab.WORN, customFolderId, wornVisible)
        assertEquals(cofId, wornCtx.actionFolderId)
        assertTrue(wornCtx.isInCurrentOutfitSubtree)
        assertFalse(wornCtx.canEmptyTrash)
        assertFalse(wornCtx.canCreateInFolder)
        assertFalse(wornCtx.canWearFolderOutfit)
        assertEquals(cofId, wornCtx.manualRefreshFolderId)
        assertEquals(cofId, wornCtx.unloadedRefreshFolderId)
        assertEquals(listOf(cofId, texturesId, notecardsId, trashId, customFolderId), wornCtx.unloadedRefreshFolderIds)

        // Missing Current Outfit on WORN does not silently refresh ALL tab folder.
        val missingWornVisible = InventoryActionLogic.resolveVisibleEntries(
            state = base,
            currentFolderId = customFolderId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.WORN),
        )
        val missingWornCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.WORN, customFolderId, missingWornVisible)
        assertNull(missingWornCtx.actionFolderId)
        assertFalse(missingWornCtx.canCreateInFolder)
        assertFalse(missingWornCtx.canWearFolderOutfit)
        assertNull(missingWornCtx.manualRefreshFolderId)
        assertEquals(texturesId, missingWornCtx.unloadedRefreshFolderId)
        assertEquals(listOf(texturesId, notecardsId, trashId, customFolderId), missingWornCtx.unloadedRefreshFolderIds)

        // RECENT selects the first unloaded folder, or falls back to rootId when all folders are loaded.
        val recentVisible = InventoryActionLogic.resolveVisibleEntries(
            state = base,
            currentFolderId = customFolderId,
            query = "",
            filter = InventoryFilterState(tab = InventoryTab.RECENT),
        )
        val recentUnloadedCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.RECENT, customFolderId, recentVisible)
        assertNull(recentUnloadedCtx.actionFolderId)
        assertFalse(recentUnloadedCtx.canEmptyTrash)
        assertFalse(recentUnloadedCtx.canCreateInFolder)
        assertFalse(recentUnloadedCtx.canWearFolderOutfit)
        assertEquals(texturesId, recentUnloadedCtx.manualRefreshFolderId)
        assertEquals(texturesId, recentUnloadedCtx.unloadedRefreshFolderId)
        assertEquals(listOf(texturesId, notecardsId, trashId, customFolderId), recentUnloadedCtx.unloadedRefreshFolderIds)

        val allLoadedState = base.copy(loaded = base.folders.keys)
        val recentAllLoadedCtx = InventoryActionLogic.resolveTabFolderContext(allLoadedState, InventoryTab.RECENT, customFolderId, recentVisible)
        assertEquals(rootId, recentAllLoadedCtx.manualRefreshFolderId)
        assertEquals(rootId, recentAllLoadedCtx.unloadedRefreshFolderId)
        assertEquals(emptyList<UUID>(), recentAllLoadedCtx.unloadedRefreshFolderIds)
    }

    @Test
    fun libraryTabCountsUnloadedLibraryFoldersAndResolvesRefreshTarget() {
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val libObjectsId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val libItem = InventoryItem(
            id = UUID.fromString("20000000-0000-4000-8000-000000000101"),
            parentId = libClothingId,
            name = "Starter Jacket",
            assetType = 5,
            invType = 5,
            description = "",
            assetId = null,
            ownerId = libOwnerId,
        )

        val base = sampleState()
        val withUnloadedLib = base.copy(
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = base.folders + mapOf(
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
                libObjectsId to InventoryFolder(libObjectsId, libRootId, "Objects", 6, 1),
            ),
            items = base.items + (libClothingId to listOf(libItem)),
            loaded = base.loaded + libRootId,
        )
        val libFilter = InventoryFilterState(tab = InventoryTab.LIBRARY)

        // Two Library subfolders are unloaded; personal unloaded folders in sampleState() are excluded.
        assertEquals(2, InventoryActionLogic.unloadedLibraryFolderCount(withUnloadedLib))
        val browseVisible = InventoryActionLogic.resolveVisibleEntries(withUnloadedLib, libRootId, "", libFilter)
        assertEquals(2, browseVisible.unloadedFolderCount)
        val searchVisible = InventoryActionLogic.resolveVisibleEntries(withUnloadedLib, libRootId, "Starter", libFilter)
        assertTrue(searchVisible.isGlobalSearch)
        assertEquals(2, searchVisible.unloadedFolderCount)

        // Personal ALL tab continues to count only personal unloaded folders.
        val allVisible = InventoryActionLogic.resolveVisibleEntries(withUnloadedLib, rootId, "", InventoryFilterState(tab = InventoryTab.ALL))
        assertEquals(base.unloadedFolderCount, allVisible.unloadedFolderCount)

        // When active Library folder is loaded, unloadedRefreshFolderId targets the first unloaded Library subfolder.
        val loadedRootCtx = InventoryActionLogic.resolveTabFolderContext(withUnloadedLib, InventoryTab.LIBRARY, libRootId, searchVisible)
        assertEquals(libClothingId, loadedRootCtx.unloadedRefreshFolderId)
        assertEquals(listOf(libClothingId, libObjectsId), loadedRootCtx.unloadedRefreshFolderIds)

        // When active Library subfolder is itself unloaded, unloadedRefreshFolderId targets that active subfolder.
        val unloadedSubCtx = InventoryActionLogic.resolveTabFolderContext(withUnloadedLib, InventoryTab.LIBRARY, libObjectsId, searchVisible)
        assertEquals(libObjectsId, unloadedSubCtx.unloadedRefreshFolderId)
        assertEquals(listOf(libObjectsId, libClothingId), unloadedSubCtx.unloadedRefreshFolderIds)

        // When Library root itself is unloaded and active, unloadedRefreshFolderId targets Library root and count includes it.
        val rootUnloadedState = withUnloadedLib.copy(loaded = base.loaded)
        assertEquals(3, InventoryActionLogic.unloadedLibraryFolderCount(rootUnloadedState))
        val unloadedRootCtx = InventoryActionLogic.resolveTabFolderContext(rootUnloadedState, InventoryTab.LIBRARY, libRootId, searchVisible)
        assertEquals(libRootId, unloadedRootCtx.unloadedRefreshFolderId)
        assertEquals(listOf(libRootId, libClothingId, libObjectsId), unloadedRootCtx.unloadedRefreshFolderIds)

        // Once all Library folders are loaded, count drops to 0 and refresh falls back to active Library folder or libraryRootId.
        val allLibLoaded = withUnloadedLib.copy(loaded = withUnloadedLib.loaded + setOf(libClothingId, libObjectsId))
        assertEquals(0, InventoryActionLogic.unloadedLibraryFolderCount(allLibLoaded))
        assertEquals(0, InventoryActionLogic.resolveVisibleEntries(allLibLoaded, libRootId, "Starter", libFilter).unloadedFolderCount)
        val allLoadedSubCtx = InventoryActionLogic.resolveTabFolderContext(allLibLoaded, InventoryTab.LIBRARY, libClothingId, searchVisible)
        assertEquals(libClothingId, allLoadedSubCtx.unloadedRefreshFolderId)
        assertEquals(emptyList<UUID>(), allLoadedSubCtx.unloadedRefreshFolderIds)
        val allLoadedFallbackCtx = InventoryActionLogic.resolveTabFolderContext(allLibLoaded, InventoryTab.LIBRARY, rootId, searchVisible)
        assertEquals(libRootId, allLoadedFallbackCtx.unloadedRefreshFolderId)
        assertEquals(emptyList<UUID>(), allLoadedFallbackCtx.unloadedRefreshFolderIds)

        // When libraryRootId is null (e.g. OpenSim grid without Library), count is 0 and refresh target is null.
        assertEquals(0, InventoryActionLogic.unloadedLibraryFolderCount(base))
        val noLibVisible = InventoryActionLogic.resolveVisibleEntries(base, rootId, "Starter", libFilter)
        assertEquals(0, noLibVisible.unloadedFolderCount)
        val noLibCtx = InventoryActionLogic.resolveTabFolderContext(base, InventoryTab.LIBRARY, rootId, noLibVisible)
        assertNull(noLibCtx.unloadedRefreshFolderId)
        assertEquals(emptyList<UUID>(), noLibCtx.unloadedRefreshFolderIds)
    }

    @Test
    fun isFullCrawlCompleteRequiresIdleCrawlerAndZeroUnloadedPersonalAndLibraryFolders() {
        val base = sampleState()
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000800")
        val libClothingId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val allPersonalLoadedWithUnloadedLib = base.copy(
            libraryRootId = libRootId,
            folders = base.folders + mapOf(
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libClothingId to InventoryFolder(libClothingId, libRootId, "Clothing", 5, 1),
            ),
            loaded = base.folders.keys + libRootId,
        )
        val unloadedPersonalOnly = base.copy(
            loaded = base.folders.keys - customFolderId,
        )
        val fullyLoaded = allPersonalLoadedWithUnloadedLib.copy(
            loaded = allPersonalLoadedWithUnloadedLib.folders.keys,
        )

        assertFalse(InventoryActionLogic.isFullCrawlComplete(unloadedPersonalOnly, InventoryCrawlProgress(isCrawling = false)))
        assertFalse(InventoryActionLogic.isFullCrawlComplete(allPersonalLoadedWithUnloadedLib, InventoryCrawlProgress(isCrawling = false)))
        assertFalse(InventoryActionLogic.isFullCrawlComplete(fullyLoaded, InventoryCrawlProgress(isCrawling = true)))
        assertTrue(InventoryActionLogic.isFullCrawlComplete(fullyLoaded, InventoryCrawlProgress(isCrawling = false)))
        assertTrue(InventoryActionLogic.isFullCrawlComplete(fullyLoaded))
    }
}
