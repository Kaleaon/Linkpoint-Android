package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCopyBatchOutcome
import app.linkpoint.core.model.InventoryCopyBatchResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchOutcome
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryLinkBatchResult
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

class InventoryActionLogicPart5Test : InventoryActionLogicTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun directChildrenNewestFirstSortsBySubtreeDateWithAlphabeticalAndUuidTieBreakersAndHandlesCycles() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        val sysOldId = UUID.fromString("00000000-0000-4000-8000-000000000602")
        val sysNewId = UUID.fromString("00000000-0000-4000-8000-000000000603")
        val sysNestedId = UUID.fromString("00000000-0000-4000-8000-000000000604")
        val customOldId = UUID.fromString("00000000-0000-4000-8000-000000000605")
        val customNewId = UUID.fromString("00000000-0000-4000-8000-000000000606")
        val customEmptyBId = UUID.fromString("00000000-0000-4000-8000-000000000607")
        val customEmptyAId = UUID.fromString("00000000-0000-4000-8000-000000000608")
        val dupNameHighUuid = UUID.fromString("00000000-0000-4000-8000-000000000699")
        val dupNameLowUuid = UUID.fromString("00000000-0000-4000-8000-000000000609")

        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                sysOldId to InventoryFolder(sysOldId, rootId, "Animations", typeDefault = 20, version = 1),
                sysNewId to InventoryFolder(sysNewId, rootId, "Textures", typeDefault = 0, version = 1),
                sysNestedId to InventoryFolder(sysNestedId, sysNewId, "Nested Textures", typeDefault = -1, version = 1),
                customOldId to InventoryFolder(customOldId, rootId, "Alpha Custom", typeDefault = -1, version = 1),
                customNewId to InventoryFolder(customNewId, rootId, "Zebra Custom", typeDefault = -1, version = 1),
                customEmptyBId to InventoryFolder(customEmptyBId, rootId, "Empty B", typeDefault = -1, version = 1),
                customEmptyAId to InventoryFolder(customEmptyAId, rootId, "Empty A", typeDefault = -1, version = 1),
                dupNameHighUuid to InventoryFolder(dupNameHighUuid, rootId, "Same Name", typeDefault = -1, version = 1),
                dupNameLowUuid to InventoryFolder(dupNameLowUuid, rootId, "Same Name", typeDefault = -1, version = 1),
            ),
            items = linkedMapOf(
                sysOldId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000602"),
                        parentId = sysOldId,
                        name = "Old Anim",
                        assetType = InventoryActionLogic.ASSET_ANIMATION,
                        invType = 19,
                        description = "",
                        assetId = null,
                        creationDate = 100,
                    ),
                ),
                sysNestedId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000604"),
                        parentId = sysNestedId,
                        name = "Recent Nested Texture",
                        assetType = InventoryActionLogic.ASSET_TEXTURE,
                        invType = 0,
                        description = "",
                        assetId = null,
                        creationDate = 800,
                    ),
                ),
                customOldId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000605"),
                        parentId = customOldId,
                        name = "Old Custom",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = null,
                        creationDate = 200,
                    ),
                ),
                customNewId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000606"),
                        parentId = customNewId,
                        name = "New Custom",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = null,
                        creationDate = 900,
                    ),
                ),
            ),
            loaded = setOf(rootId, sysOldId, sysNewId, sysNestedId, customOldId, customNewId),
        )

        // systemFoldersToTop = true, alwaysSortFoldersByName = false, NEWEST_FIRST:
        // System partition: Textures (800 via nested item) before Animations (100).
        // Custom partition: Zebra Custom (900) > Alpha Custom (200) > empty/unloaded folders alphabetically with UUID tie-break.
        val pinnedNewest = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            locale = java.util.Locale.US,
            sortOrder = InventorySortOrder.NEWEST_FIRST,
            systemFoldersToTop = true,
            alwaysSortFoldersByName = false,
        )
        assertEquals(
            listOf(
                sysNewId,
                sysOldId,
                customNewId,
                customOldId,
                customEmptyAId,
                customEmptyBId,
                dupNameLowUuid,
                dupNameHighUuid,
            ),
            pinnedNewest.map { it.id },
        )

        // alwaysSortFoldersByName = true keeps each partition strictly alphabetical even under NEWEST_FIRST.
        val pinnedByName = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            locale = java.util.Locale.US,
            sortOrder = InventorySortOrder.NEWEST_FIRST,
            systemFoldersToTop = true,
            alwaysSortFoldersByName = true,
        )
        assertEquals(
            listOf(
                sysOldId,
                sysNewId,
                customOldId,
                customEmptyAId,
                customEmptyBId,
                dupNameLowUuid,
                dupNameHighUuid,
                customNewId,
            ),
            pinnedByName.map { it.id },
        )

        // Cyclic parent references must not crash or infinite-loop during subtree date scanning.
        val cycleAId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val cycleBId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val cyclicState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                cycleAId to InventoryFolder(cycleAId, rootId, "Cycle A", typeDefault = -1, version = 1),
                cycleBId to InventoryFolder(cycleBId, cycleAId, "Cycle B", typeDefault = -1, version = 1),
            ).apply {
                // Create a cycle: cycleA -> cycleB -> cycleA via root-level child check.
                put(cycleAId, InventoryFolder(cycleAId, cycleBId, "Cycle A", typeDefault = -1, version = 1))
            },
            items = linkedMapOf(
                cycleBId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000702"),
                        parentId = cycleBId,
                        name = "Cycle Item",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = null,
                        creationDate = 500,
                    ),
                ),
            ),
            loaded = setOf(rootId, cycleAId, cycleBId),
        )
        val sortedCyclic = listOf(
            cyclicState.folders.getValue(cycleAId),
            cyclicState.folders.getValue(cycleBId),
        ).sortedWith(
            InventoryActionLogic.folderComparator(
                state = cyclicState,
                sortOrder = InventorySortOrder.NEWEST_FIRST,
                systemFoldersToTop = false,
                alwaysSortFoldersByName = false,
                locale = java.util.Locale.US,
            ),
        )
        assertEquals(listOf(cycleAId, cycleBId), sortedCyclic.map { it.id })
    }

    @Test
    fun resolveVisibleEntriesThreadsFolderSortFlagsIntoBrowseAndSearchViews() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val customPackId = UUID.fromString("00000000-0000-4000-8000-000000000802")
        val systemTexturesId = UUID.fromString("00000000-0000-4000-8000-000000000803")

        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                customPackId to InventoryFolder(customPackId, rootId, "Alpha Pack", typeDefault = -1, version = 1),
                systemTexturesId to InventoryFolder(systemTexturesId, rootId, "Textures Pack", typeDefault = 0, version = 1),
            ),
            items = linkedMapOf(
                customPackId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000802"),
                        parentId = customPackId,
                        name = "Alpha Item",
                        assetType = InventoryActionLogic.ASSET_OBJECT,
                        invType = 6,
                        description = "",
                        assetId = null,
                        creationDate = 9_000,
                    ),
                ),
                systemTexturesId to listOf(
                    InventoryItem(
                        id = UUID.fromString("10000000-0000-4000-8000-000000000803"),
                        parentId = systemTexturesId,
                        name = "Texture Item",
                        assetType = InventoryActionLogic.ASSET_TEXTURE,
                        invType = 0,
                        description = "",
                        assetId = null,
                        creationDate = 1_000,
                    ),
                ),
            ),
            loaded = setOf(rootId, customPackId, systemTexturesId),
        )

        val searchPinned = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Pack",
            filter = InventoryFilterState(tab = InventoryTab.ALL),
            sortOrder = InventorySortOrder.NAME_ASC,
            locale = java.util.Locale.US,
            systemFoldersToTop = true,
            alwaysSortFoldersByName = true,
        )
        assertEquals(listOf("Textures Pack", "Alpha Pack"), searchPinned.folders.map { it.name })

        val searchNewestUnpinned = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "Pack",
            filter = InventoryFilterState(tab = InventoryTab.ALL),
            sortOrder = InventorySortOrder.NEWEST_FIRST,
            locale = java.util.Locale.US,
            systemFoldersToTop = false,
            alwaysSortFoldersByName = false,
        )
        assertEquals(listOf("Alpha Pack", "Textures Pack"), searchNewestUnpinned.folders.map { it.name })
    }

    @Test
    fun crossPaneEligibilityAllowsUpwardFolderMovesAndBlocksSelfParentAndCycles() {
        val parentId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val childId = UUID.fromString("00000000-0000-4000-8000-000000000902")
        val grandchildId = UUID.fromString("00000000-0000-4000-8000-000000000903")
        val parentFolder = InventoryFolder(parentId, rootId, "Parent", -1, 1)
        val childFolder = InventoryFolder(childId, parentId, "Child", -1, 1)
        val grandchildFolder = InventoryFolder(grandchildId, childId, "Grandchild", -1, 1)
        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                parentId to parentFolder,
                childId to childFolder,
                grandchildId to grandchildFolder,
            ),
            loaded = base.loaded + setOf(parentId, childId, grandchildId),
        )

        // Upward move to non-root ancestor (Grandchild -> Parent) is allowed in single and bulk flows.
        assertTrue(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(grandchildFolder), parentId).canMove,
        )
        val upwardPlan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(InventoryTarget.Folder(grandchildFolder)),
            destFolderId = parentId,
        )
        assertTrue(upwardPlan.canMove)
        assertEquals(listOf(grandchildId), upwardPlan.movableFolders.map { it.id })

        // Upward move to root (Grandchild -> My Inventory) is allowed.
        assertTrue(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(grandchildFolder), rootId).canMove,
        )

        // Immediate parent, self, and descendant cycles remain blocked in both single and bulk flows.
        assertFalse(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(grandchildFolder), childId).canMove,
        )
        assertFalse(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(grandchildFolder), grandchildId).canMove,
        )
        assertFalse(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(parentFolder), childId).canMove,
        )
        assertFalse(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(parentFolder), grandchildId).canMove,
        )
        val cyclePlan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(InventoryTarget.Folder(parentFolder)),
            destFolderId = grandchildId,
        )
        assertFalse(cyclePlan.canMove)
        assertTrue(cyclePlan.movableFolders.isEmpty())

        // Protected system folder (Trash) cannot be moved.
        val trashFolder = state.folders[trashId]!!
        assertFalse(
            InventoryActionLogic.crossPaneEligibilityFor(state, InventoryTarget.Folder(trashFolder), parentId).canMove,
        )
    }

    @Test
    fun crossPaneBulkTransferGuardsTrashCurrentOutfitLibraryNoCopyAndLinkItems() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000910")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000911")
        val libFolderId = UUID.fromString("00000000-0000-4000-8000-000000000912")
        val destId = UUID.fromString("00000000-0000-4000-8000-000000000913")
        val cofItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000920"),
            parentId = cofId,
            name = "Worn Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val libItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000921"),
            parentId = libFolderId,
            name = "Library Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val libLink = libItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000922"),
            name = "Library Link",
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val noCopyItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000923"),
            parentId = customFolderId,
            name = "Unique Sculpture",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val personalLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000924"),
            parentId = customFolderId,
            name = "Personal Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 6,
            description = "",
            assetId = notecardItem.id,
        )
        val alreadyInDestItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000925"),
            parentId = destId,
            name = "Already Here",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val base = sampleState()
        val state = base.copy(
            libraryRootId = libRootId,
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libFolderId to InventoryFolder(libFolderId, libRootId, "Library Textures", -1, 1),
                destId to InventoryFolder(destId, rootId, "Destination", -1, 1),
            ),
            items = base.items + mapOf(
                cofId to listOf(cofItem),
                libFolderId to listOf(libItem, libLink),
                customFolderId to listOf(noCopyItem, personalLink),
                destId to listOf(alreadyInDestItem),
            ),
            loaded = base.loaded + setOf(cofId, libRootId, libFolderId, destId),
        )

        // Selecting only Trash, Current Outfit, or Library items disables bulk Link to Pane.
        val linkBlockedPlan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(
                InventoryTarget.Item(trashedItem),
                InventoryTarget.Item(cofItem),
                InventoryTarget.Item(libItem),
                InventoryTarget.Item(libLink),
            ),
            destFolderId = destId,
        )
        assertFalse(linkBlockedPlan.canLink)
        // Library non-link item still supports Copy to Pane, while Trash/COF/Library-link do not.
        assertTrue(linkBlockedPlan.canCopy)
        assertEquals(listOf(libItem.id), linkBlockedPlan.copyableItems.map { it.id })

        // Selecting only Trash, Current Outfit, no-copy, or link items disables bulk Copy to Pane.
        val copyBlockedPlan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(
                InventoryTarget.Item(trashedItem),
                InventoryTarget.Item(cofItem),
                InventoryTarget.Item(noCopyItem),
                InventoryTarget.Item(personalLink),
            ),
            destFolderId = destId,
        )
        assertFalse(copyBlockedPlan.canCopy)
        // Only the personal no-copy non-link item is linkable.
        assertTrue(copyBlockedPlan.canLink)
        assertEquals(listOf(noCopyItem.id), copyBlockedPlan.linkableItems.map { it.id })

        // Selecting only items already in destination or COF disables bulk Move to Pane.
        val moveBlockedPlan = InventoryActionLogic.planCrossPaneBulkTransfer(
            state = state,
            targets = listOf(
                InventoryTarget.Item(alreadyInDestItem),
                InventoryTarget.Item(cofItem),
                InventoryTarget.Item(libItem),
            ),
            destFolderId = destId,
        )
        assertFalse(moveBlockedPlan.canMove)
    }

    @Test
    fun adaptCopyAndLinkBatchResultsRetainFailedSelectionAndReportErrors() {
        val itemA = notecardItem.copy(id = UUID.fromString("10000000-0000-4000-8000-000000000930"), name = "Alpha Note")
        val itemB = notecardItem.copy(id = UUID.fromString("10000000-0000-4000-8000-000000000931"), name = "Beta Note")
        val itemC = notecardItem.copy(id = UUID.fromString("10000000-0000-4000-8000-000000000932"), name = "Gamma Note")

        // Partial copy failure: first item fails, second item succeeds.
        val copyBatch = InventoryCopyBatchResult(
            outcomes = listOf(
                InventoryCopyBatchOutcome(itemA.id, copiedItemId = null, error = IllegalStateException("No copy permission")),
                InventoryCopyBatchOutcome(itemB.id, copiedItemId = UUID.randomUUID(), error = null),
            ),
        )
        val adaptedCopy = InventoryActionLogic.adaptCopyBatchResult(listOf(itemA, itemB), copyBatch) { item, cause ->
            "${item.name}: ${cause?.message ?: "failed"}"
        }
        assertEquals(1, adaptedCopy.bulkResult.succeeded)
        assertEquals(1, adaptedCopy.bulkResult.failed)
        assertEquals(setOf(itemA.id), adaptedCopy.bulkResult.failedIds)
        assertEquals(listOf("Beta Note"), adaptedCopy.succeededNames)
        assertEquals(listOf("Alpha Note: No copy permission"), adaptedCopy.bulkResult.errors)

        val initialSelection = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = setOf(itemA.id, itemB.id),
        )
        val afterPartialCopy = InventoryActionLogic.resolveSelectionAfterBulkOperation(
            selectionState = initialSelection,
            result = adaptedCopy.bulkResult,
            syncSelection = true,
        )
        assertTrue(afterPartialCopy.isMultiSelectMode)
        assertEquals(setOf(itemA.id), afterPartialCopy.selectedIds)

        // Partial link failure: 3 items, first fails, 2 succeed.
        val reqA = InventoryLinkBatchRequest(itemA.id, itemA.invType, itemA.name, itemA.description, InventoryActionLogic.ASSET_LINK)
        val reqB = InventoryLinkBatchRequest(itemB.id, itemB.invType, itemB.name, itemB.description, InventoryActionLogic.ASSET_LINK)
        val reqC = InventoryLinkBatchRequest(itemC.id, itemC.invType, itemC.name, itemC.description, InventoryActionLogic.ASSET_LINK)
        val linkBatch = InventoryLinkBatchResult(
            outcomes = listOf(
                InventoryLinkBatchOutcome(reqA, linkId = null, error = IllegalStateException("Link rejected")),
                InventoryLinkBatchOutcome(reqB, linkId = UUID.randomUUID(), error = null),
                InventoryLinkBatchOutcome(reqC, linkId = UUID.randomUUID(), error = null),
            ),
        )
        val adaptedLink = InventoryActionLogic.adaptLinkBatchResult(linkBatch) { req, cause ->
            "${req.name}: ${cause?.message ?: "failed"}"
        }
        assertEquals(2, adaptedLink.bulkResult.succeeded)
        assertEquals(1, adaptedLink.bulkResult.failed)
        assertEquals(setOf(itemA.id), adaptedLink.bulkResult.failedIds)
        assertEquals(listOf("Beta Note", "Gamma Note"), adaptedLink.succeededNames)
        assertEquals(listOf("Alpha Note: Link rejected"), adaptedLink.bulkResult.errors)

        val fullSuccessSelection = InventoryActionLogic.resolveSelectionAfterBulkOperation(
            selectionState = initialSelection,
            result = BulkInventoryResult(succeeded = 2, failed = 0),
            syncSelection = true,
        )
        assertFalse(fullSuccessSelection.isMultiSelectMode)
        assertTrue(fullSuccessSelection.selectedIds.isEmpty())
    }

    @Test
    fun buildLinkBatchRequestsSetsAssetLinkForNonLinkItems() {
        val note = notecardItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000940"),
            name = "Field Notes",
            description = "Region notes",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
        )
        val jacket = notecardItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000941"),
            name = "Leather Jacket",
            description = "Mesh outerwear",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )

        val requests = InventoryActionLogic.buildLinkBatchRequests(listOf(note, jacket))

        assertEquals(
            listOf(
                InventoryLinkBatchRequest(
                    targetId = note.id,
                    invType = note.invType,
                    name = note.name,
                    description = note.description,
                    assetType = InventoryActionLogic.ASSET_LINK,
                ),
                InventoryLinkBatchRequest(
                    targetId = jacket.id,
                    invType = jacket.invType,
                    name = jacket.name,
                    description = jacket.description,
                    assetType = InventoryActionLogic.ASSET_LINK,
                ),
            ),
            requests,
        )
        assertTrue(requests.all { it.assetType == 24 })
        assertTrue(InventoryActionLogic.buildLinkBatchRequests(emptyList()).isEmpty())
    }

    @Test
    fun formatCrossPaneCopyAndLinkNoticesHandleSingleSecondItemPluralPartialAndAllFailed() {
        assertNull(
            InventoryActionLogic.formatCrossPaneCopyNotice(
                succeededNames = emptyList(),
                failedCount = 2,
                folderName = "Folder Beta",
                pastTenseLabel = "Copied",
            ),
        )
        assertEquals(
            UiText.StringResource(FeatureInventoryR.string.social_info_notice_copied_item, "Beta Note", "Folder Beta"),
            InventoryActionLogic.formatCrossPaneCopyNotice(
                succeededNames = listOf("Beta Note"),
                failedCount = 0,
                folderName = "Folder Beta",
                pastTenseLabel = "Copied",
            ),
        )
        assertEquals(
            UiText.PluralResource(R.plurals.inventory_clipboard_pasted_many, 2, 2, "Folder Beta"),
            InventoryActionLogic.formatCrossPaneCopyNotice(
                succeededNames = listOf("Alpha Note", "Beta Note"),
                failedCount = 0,
                folderName = "Folder Beta",
                pastTenseLabel = "Copied",
            ),
        )
        assertEquals(
            UiText.PluralResource(R.plurals.social_inventory_bulk_partial, 1, "Copied", 1, 1),
            InventoryActionLogic.formatCrossPaneCopyNotice(
                succeededNames = listOf("Beta Note"),
                failedCount = 1,
                folderName = "Folder Beta",
                pastTenseLabel = "Copied",
            ),
        )

        assertNull(
            InventoryActionLogic.formatCrossPaneLinkNotice(
                succeededNames = emptyList(),
                failedCount = 1,
                folderName = "Folder Beta",
            ),
        )
        assertEquals(
            UiText.StringResource(FeatureInventoryR.string.social_info_notice_created_link, "Beta Note", "Folder Beta"),
            InventoryActionLogic.formatCrossPaneLinkNotice(
                succeededNames = listOf("Beta Note"),
                failedCount = 0,
                folderName = "Folder Beta",
            ),
        )
        assertEquals(
            UiText.PluralResource(R.plurals.inventory_clipboard_pasted_link_many, 2, 2, "Folder Beta"),
            InventoryActionLogic.formatCrossPaneLinkNotice(
                succeededNames = listOf("Alpha Note", "Beta Note"),
                failedCount = 0,
                folderName = "Folder Beta",
            ),
        )
        assertEquals(
            UiText.PluralResource(R.plurals.inventory_clipboard_pasted_link_partial, 2, 2, 1, "Folder Beta"),
            InventoryActionLogic.formatCrossPaneLinkNotice(
                succeededNames = listOf("Beta Note", "Gamma Note"),
                failedCount = 1,
                folderName = "Folder Beta",
            ),
        )
        assertEquals(
            UiText.StringResource(
                FeatureInventoryR.string.social_info_notice_created_link,
                "Beta Note",
                UiText.StringResource(FeatureInventoryR.string.social_info_my_inventory),
            ),
            InventoryActionLogic.formatCrossPaneLinkNotice(
                succeededNames = listOf("Beta Note"),
                failedCount = 0,
                folderName = "",
            ),
        )
    }

    @Test
    fun bulkCreateFolderFromSelectionRequiresSameEligibleParentAndUnprotectedTargets() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-0000000000c0")
        val receivedId = UUID.fromString("00000000-0000-4000-8000-0000000000c1")
        val receivedSubId = UUID.fromString("00000000-0000-4000-8000-0000000000c2")
        val marketplaceId = UUID.fromString("00000000-0000-4000-8000-0000000000c3")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-0000000000c4")
        val protectedFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000c5")
        val siblingFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000c6")

        val itemA = notecardItem.copy(id = UUID.randomUUID(), parentId = customFolderId, name = "Jacket A")
        val itemB = notecardItem.copy(id = UUID.randomUUID(), parentId = customFolderId, name = "Jacket B")
        val otherParentItem = notecardItem.copy(id = UUID.randomUUID(), parentId = nestedCustomId, name = "Nested Note")
        val trashItem = notecardItem.copy(id = UUID.randomUUID(), parentId = trashId, name = "Trashed Note")
        val cofItem = notecardItem.copy(id = UUID.randomUUID(), parentId = cofId, name = "Worn Link")
        val receivedItem = notecardItem.copy(id = UUID.randomUUID(), parentId = receivedSubId, name = "Boxed Item")
        val marketItem = notecardItem.copy(id = UUID.randomUUID(), parentId = marketplaceId, name = "Listing Item")
        val libItem = notecardItem.copy(id = UUID.randomUUID(), parentId = libraryRootId, name = "Library Item")

        val base = sampleState()
        val state = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + listOf(
                InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                InventoryFolder(receivedId, rootId, "Received Items", 50, 1),
                InventoryFolder(receivedSubId, receivedId, "Vendor Box", -1, 1),
                InventoryFolder(marketplaceId, rootId, "Marketplace Listings", 53, 1),
                InventoryFolder(libraryRootId, null, "Library", 8, 1),
                InventoryFolder(protectedFolderId, customFolderId, "Protected Folder", -1, 1),
                InventoryFolder(siblingFolderId, customFolderId, "Sibling Folder", -1, 1),
            ).associateBy { it.id },
            items = base.items + mapOf(
                customFolderId to listOf(itemA, itemB),
                nestedCustomId to listOf(otherParentItem),
                trashId to listOf(trashItem),
                cofId to listOf(cofItem),
                receivedSubId to listOf(receivedItem),
                marketplaceId to listOf(marketItem),
                libraryRootId to listOf(libItem),
            ),
            userProtectedFolderIds = setOf(protectedFolderId),
        )

        // Same eligible parent (mix of items and unprotected subfolder) -> enabled.
        val sameParentCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Item(itemA),
                InventoryTarget.Item(itemB),
                InventoryTarget.Folder(state.folders.getValue(siblingFolderId)),
            ),
        )
        assertTrue(sameParentCaps.canCreateFolderFromSelection)
        assertEquals(
            customFolderId,
            InventoryActionLogic.commonParentFolderIdForSelection(
                state,
                listOf(InventoryTarget.Item(itemA), InventoryTarget.Item(itemB)),
            ),
        )

        // Cross-parent selection -> blocked.
        val crossParentCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(itemA), InventoryTarget.Item(otherParentItem)),
        )
        assertFalse(crossParentCaps.canCreateFolderFromSelection)

        // Selection including a user-protected folder -> blocked.
        val protectedCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Item(itemA),
                InventoryTarget.Folder(state.folders.getValue(protectedFolderId)),
            ),
        )
        assertFalse(protectedCaps.canCreateFolderFromSelection)

        // Blocked special roots/subtrees: Trash, Current Outfit, Received Items, Marketplace Listings, Library.
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(state, listOf(InventoryTarget.Item(trashItem)))
                .canCreateFolderFromSelection,
        )
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(state, listOf(InventoryTarget.Item(cofItem)))
                .canCreateFolderFromSelection,
        )
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(state, listOf(InventoryTarget.Item(receivedItem)))
                .canCreateFolderFromSelection,
        )
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(state, listOf(InventoryTarget.Item(marketItem)))
                .canCreateFolderFromSelection,
        )
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(state, listOf(InventoryTarget.Item(libItem)))
                .canCreateFolderFromSelection,
        )
    }

    @Test
    fun ungroupFolderCapabilityBlocksProtectedOutfitMyOutfitsTrashCofAndRoot() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-0000000000d0")
        val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-0000000000d1")
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000d2")
        val customInMyOutfitsId = UUID.fromString("00000000-0000-4000-8000-0000000000d3")
        val outfitOutsideMyOutfitsId = UUID.fromString("00000000-0000-4000-8000-0000000000d4")
        val protectedChildId = UUID.fromString("00000000-0000-4000-8000-0000000000d5")
        val parentOfProtectedId = UUID.fromString("00000000-0000-4000-8000-0000000000d6")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-0000000000d7")
        val librarySubId = UUID.fromString("00000000-0000-4000-8000-0000000000d8")

        val base = sampleState()
        val state = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + listOf(
                InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                InventoryFolder(outfitFolderId, myOutfitsId, "Cyberpunk Look", 47, 1),
                InventoryFolder(customInMyOutfitsId, myOutfitsId, "Seasonal", -1, 1),
                InventoryFolder(outfitOutsideMyOutfitsId, customFolderId, "Loose Outfit", 47, 1),
                InventoryFolder(parentOfProtectedId, rootId, "Archive", -1, 1),
                InventoryFolder(protectedChildId, parentOfProtectedId, "Keep Safe", -1, 1),
                InventoryFolder(libraryRootId, null, "Library", 8, 1),
                InventoryFolder(librarySubId, libraryRootId, "Library Sub", -1, 1),
            ).associateBy { it.id },
            userProtectedFolderIds = setOf(protectedChildId),
        )

        // Regular custom folder is ungroupable.
        assertTrue(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(customFolderId))).canUngroup,
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(nestedCustomId))).canUngroup,
        )

        // Root, system-protected, user-protected, protected descendant, Trash, trashed folder,
        // Current Outfit, outfit folder (typeDefault == 47), folders inside My Outfits (typeDefault == 48), and Library are blocked.
        val blockedIds = listOf(
            rootId,
            texturesId,
            protectedChildId,
            parentOfProtectedId,
            trashId,
            trashedSubfolderId,
            cofId,
            myOutfitsId,
            outfitFolderId,
            customInMyOutfitsId,
            outfitOutsideMyOutfitsId,
            libraryRootId,
            librarySubId,
        )
        for (id in blockedIds) {
            val folder = state.folders.getValue(id)
            assertFalse(
                "Expected canUngroup=false for ${folder.name} ($id)",
                InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(folder)).canUngroup,
            )
        }
    }

    @Test
    fun executeCreateFolderFromSelectionRecordsUndoAndTrashesWrapperWhenAllMovesFail() = runBlocking {
        val createdId = UUID.randomUUID()
        val itemA = notecardItem.copy(id = UUID.randomUUID(), parentId = customFolderId, name = "A")
        val itemB = notecardItem.copy(id = UUID.randomUUID(), parentId = customFolderId, name = "B")
        val targets = listOf(InventoryTarget.Item(itemA), InventoryTarget.Item(itemB))
        val trashed = mutableListOf<UUID>()

        // Happy path: records InventoryUndoCommand.Move and does not trash created folder.
        val ok = InventoryActionLogic.executeCreateFolderFromSelection(
            parentId = customFolderId,
            folderName = "  Fitted Bodies  ",
            targets = targets,
            createFolder = { _, _ -> createdId },
            moveTargetsBulk = { _, itemIds, destId, _ ->
                assertEquals(createdId, destId)
                assertEquals(listOf(itemA.id, itemB.id), itemIds)
                BulkInventoryResult(succeeded = 2, failed = 0, succeededIds = setOf(itemA.id, itemB.id))
            },
            trashFolder = { trashed += it },
        )
        assertFalse(ok.cleanedUpEmptyFolder)
        assertTrue(trashed.isEmpty())
        val undo = ok.undoCommand
        assertEquals(createdId, undo?.destinationFolderId)
        assertEquals("Fitted Bodies", undo?.destinationName)
        assertEquals(listOf(itemA.id, itemB.id), undo?.entries?.map { it.id })

        // All moves fail: trashes empty wrapper folder and records no undo command.
        val allFailed = InventoryActionLogic.executeCreateFolderFromSelection(
            parentId = customFolderId,
            folderName = "Empty Wrapper",
            targets = targets,
            createFolder = { _, _ -> createdId },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 0,
                    failed = 2,
                    errors = listOf("move failed"),
                    failedIds = setOf(itemA.id, itemB.id),
                )
            },
            trashFolder = { trashed += it },
        )
        assertTrue(allFailed.cleanedUpEmptyFolder)
        assertEquals(listOf(createdId), trashed)
        assertNull(allFailed.undoCommand)
    }

    @Test
    fun executeUngroupFolderFetchesWhenUnloadedRetainsWrapperOnPartialFailureAndRecordsBatchUndo() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childFolderId = UUID.randomUUID()
        val childItem = notecardItem.copy(id = UUID.randomUUID(), parentId = wrapperId, name = "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, customFolderId, "Cyber Jacket Box", -1, 1)
        val childFolder = InventoryFolder(childFolderId, wrapperId, "Textures", -1, 1)

        // 1. Unloaded empty folder -> fetches first and returns Empty without trashing.
        var state = sampleState().copy(
            folders = sampleState().folders + (wrapperId to wrapperFolder),
        )
        val fetched = mutableListOf<UUID>()
        val trashed = mutableListOf<UUID>()
        val emptyOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { id ->
                fetched += id
                state = state.copy(loaded = state.loaded + id)
            },
            moveTargetsBulk = { _, _, _, _ -> error("Should not move when empty") },
            trashFolder = { trashed += it },
        )
        assertEquals(listOf(wrapperId), fetched)
        assertEquals(InventoryActionLogic.UngroupFolderOutcome.Empty, emptyOutcome)
        assertTrue(trashed.isEmpty())

        // 2. Partial move failure -> retains wrapper folder (never trashes) and records only succeeded Move undo.
        state = state.copy(
            folders = state.folders + (childFolderId to childFolder),
            items = state.items + (wrapperId to listOf(childItem)),
            loaded = state.loaded + wrapperId,
        )
        val partialOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { folderIds, itemIds, destId, _ ->
                assertEquals(listOf(childFolderId), folderIds)
                assertEquals(listOf(childItem.id), itemIds)
                assertEquals(customFolderId, destId)
                BulkInventoryResult(
                    succeeded = 1,
                    failed = 1,
                    errors = listOf("child folder locked"),
                    failedIds = setOf(childFolderId),
                    succeededIds = setOf(childItem.id),
                )
            },
            trashFolder = { trashed += it },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(partialOutcome.wrapperTrashed)
        assertTrue(trashed.isEmpty())
        val partialMoveUndo = partialOutcome.undoCommand as InventoryUndoCommand.Move
        assertEquals(listOf(childItem.id), partialMoveUndo.entries.map { it.id })
        assertEquals(customFolderId, partialMoveUndo.destinationFolderId)

        // 3. Full success -> moves children, trashes wrapper, and records InventoryUndoCommand.Batch(Move, Trash).
        val fullOutcome = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { trashed += it },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertTrue(fullOutcome.wrapperTrashed)
        assertEquals(listOf(wrapperId), trashed)
        val batch = fullOutcome.undoCommand as InventoryUndoCommand.Batch
        assertEquals(2, batch.commands.size)
        val moveCmd = batch.commands[0] as InventoryUndoCommand.Move
        val trashCmd = batch.commands[1] as InventoryUndoCommand.Trash
        assertEquals(setOf(childFolderId, childItem.id), moveCmd.entries.map { it.id }.toSet())
        assertEquals(listOf(wrapperId), trashCmd.entries.map { it.id })
    }

    @Test
    fun executeUngroupFolderPreservesMoveUndoAndRecordsFailureWhenWrapperTrashFails() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childFolderId = UUID.randomUUID()
        val childItem = notecardItem.copy(id = UUID.randomUUID(), parentId = wrapperId, name = "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, customFolderId, "Cyber Jacket Box", -1, 1)
        val childFolder = InventoryFolder(childFolderId, wrapperId, "Textures", -1, 1)
        val state = sampleState().copy(
            folders = sampleState().folders + (wrapperId to wrapperFolder) + (childFolderId to childFolder),
            items = sampleState().items + (wrapperId to listOf(childItem)),
            loaded = sampleState().loaded + wrapperId,
        )

        val withFormattedError = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { throw IllegalStateException("Trash folder unavailable") },
            formatError = { "Localized trash failure" },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(withFormattedError.wrapperTrashed)
        assertTrue(withFormattedError.moveResult.hasFailures)
        assertEquals(2, withFormattedError.moveResult.succeeded)
        assertEquals(1, withFormattedError.moveResult.failed)
        assertEquals(setOf(wrapperId), withFormattedError.moveResult.failedIds)
        assertEquals(listOf("Localized trash failure"), withFormattedError.moveResult.errors)
        val preservedMoveUndo = withFormattedError.undoCommand as InventoryUndoCommand.Move
        assertEquals(setOf(childFolderId, childItem.id), preservedMoveUndo.entries.map { it.id }.toSet())
        assertEquals(customFolderId, preservedMoveUndo.destinationFolderId)

        val withDefaultFallback = InventoryActionLogic.executeUngroupFolder(
            folder = wrapperFolder,
            currentState = { state },
            fetchFolder = { error("Already loaded") },
            moveTargetsBulk = { _, _, _, _ ->
                BulkInventoryResult(
                    succeeded = 2,
                    failed = 0,
                    succeededIds = setOf(childFolderId, childItem.id),
                )
            },
            trashFolder = { throw IllegalStateException("internal stack detail") },
        ) as InventoryActionLogic.UngroupFolderOutcome.Completed
        assertFalse(withDefaultFallback.wrapperTrashed)
        assertTrue(withDefaultFallback.moveResult.hasFailures)
        assertEquals(setOf(wrapperId), withDefaultFallback.moveResult.failedIds)
        assertEquals(listOf("Could not move folder to Trash."), withDefaultFallback.moveResult.errors)
        assertTrue(withDefaultFallback.moveResult.errors.none { it.contains("internal stack detail") })
        val fallbackMoveUndo = withDefaultFallback.undoCommand as InventoryUndoCommand.Move
        assertEquals(setOf(childFolderId, childItem.id), fallbackMoveUndo.entries.map { it.id }.toSet())
    }

    @Test
    fun executeUngroupFolderPropagatesCancellationWhenWrapperTrashCancels() = runBlocking {
        val wrapperId = UUID.randomUUID()
        val childItem = notecardItem.copy(id = UUID.randomUUID(), parentId = wrapperId, name = "Loose Item")
        val wrapperFolder = InventoryFolder(wrapperId, customFolderId, "Cyber Jacket Box", -1, 1)
        val state = sampleState().copy(
            folders = sampleState().folders + (wrapperId to wrapperFolder),
            items = sampleState().items + (wrapperId to listOf(childItem)),
            loaded = sampleState().loaded + wrapperId,
        )

        var caught: CancellationException? = null
        try {
            val _ = InventoryActionLogic.executeUngroupFolder(
                folder = wrapperFolder,
                currentState = { state },
                fetchFolder = { error("Already loaded") },
                moveTargetsBulk = { _, _, _, _ ->
                    BulkInventoryResult(
                        succeeded = 1,
                        failed = 0,
                        succeededIds = setOf(childItem.id),
                    )
                },
                trashFolder = { throw CancellationException("cancelled") },
            )
        } catch (e: CancellationException) {
            caught = e
        }
        assertEquals("cancelled", caught?.message)
    }

    @Test
    fun linkFilterEvaluatesShowHideAndOnlyLinksAcrossAllAndRecentTabs() {
        val outfitFolderId = UUID.fromString("00000000-0000-4000-8000-0000000000dd")
        val targetJacket = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000091"),
            parentId = customFolderId,
            name = "Leather Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "Original jacket",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000091"),
            creationDate = 2_000,
        )
        val jacketLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000092"),
            parentId = outfitFolderId,
            name = "Leather Jacket",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "Wardrobe link",
            assetId = targetJacket.id,
            creationDate = 3_000,
        )
        val folderLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000093"),
            parentId = outfitFolderId,
            name = "Outfit Folder Link",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            description = "Folder link",
            assetId = customFolderId,
            creationDate = 4_000,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                customFolderId to InventoryFolder(customFolderId, rootId, "Clothing", -1, 1),
                outfitFolderId to InventoryFolder(outfitFolderId, rootId, "Outfits", -1, 1),
            ),
            items = mapOf(
                customFolderId to listOf(targetJacket),
                outfitFolderId to listOf(jacketLink, folderLink),
            ),
            loaded = setOf(rootId, customFolderId, outfitFolderId),
        )

        // ALL tab defaults to SHOW_LINKS.
        val allDefault = InventoryFilterState(tab = InventoryTab.ALL)
        assertEquals(InventoryLinkFilter.SHOW_LINKS, allDefault.effectiveLinkFilter)
        assertFalse(allDefault.hasActiveLinkFilter)
        assertTrue(InventoryActionLogic.matchesFilters(state, targetJacket, "", allDefault))
        assertTrue(InventoryActionLogic.matchesFilters(state, jacketLink, "", allDefault))
        assertTrue(InventoryActionLogic.matchesFilters(state, folderLink, "", allDefault))

        // ALL tab with HIDE_LINKS excludes both AT_LINK and AT_LINK_FOLDER (with blank or search query).
        val allHideLinks = allDefault.copy(linkFilter = InventoryLinkFilter.HIDE_LINKS)
        assertTrue(allHideLinks.hasActiveLinkFilter)
        assertTrue(allHideLinks.hasActiveItemFilter)
        assertEquals(
            listOf(targetJacket.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "", allHideLinks).items.map { it.id },
        )
        assertEquals(
            listOf(targetJacket.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "Leather", allHideLinks).items.map { it.id },
        )

        // ALL tab with ONLY_LINKS isolates links (with blank or search query).
        val allOnlyLinks = allDefault.copy(linkFilter = InventoryLinkFilter.ONLY_LINKS)
        assertTrue(allOnlyLinks.hasActiveLinkFilter)
        assertEquals(
            setOf(jacketLink.id, folderLink.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "", allOnlyLinks).items.map { it.id }.toSet(),
        )
        assertEquals(
            listOf(jacketLink.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "Leather", allOnlyLinks).items.map { it.id },
        )

        // RECENT tab defaults to HIDE_LINKS (matching legacy !it.isLink behavior).
        val recentDefault = InventoryFilterState(tab = InventoryTab.RECENT)
        assertEquals(InventoryLinkFilter.HIDE_LINKS, recentDefault.effectiveLinkFilter)
        assertFalse(recentDefault.hasActiveLinkFilter)
        assertEquals(
            listOf(targetJacket.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "", recentDefault).items.map { it.id },
        )

        // RECENT tab with explicit SHOW_LINKS includes links alongside regular items.
        val recentShowLinks = recentDefault.copy(linkFilter = InventoryLinkFilter.SHOW_LINKS)
        assertTrue(recentShowLinks.hasActiveLinkFilter)
        assertEquals(
            listOf(folderLink.id, jacketLink.id, targetJacket.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "", recentShowLinks).items.map { it.id },
        )

        // RECENT tab with explicit ONLY_LINKS isolates links only.
        val recentOnlyLinks = recentDefault.copy(linkFilter = InventoryLinkFilter.ONLY_LINKS)
        assertTrue(recentOnlyLinks.hasActiveLinkFilter)
        assertEquals(
            listOf(folderLink.id, jacketLink.id),
            InventoryActionLogic.resolveVisibleEntries(state, rootId, "", recentOnlyLinks).items.map { it.id },
        )
    }

    @Test
    fun chipFilterSelectionCountsNonDefaultLinkFilterAndResetsToTabDefault() {
        // ALL tab: default SHOW_LINKS -> 0 active filters.
        val allSelection = InventoryChipFilterSelection(InventoryFilterState(tab = InventoryTab.ALL))
        assertEquals(0, allSelection.activeFilterCount)
        assertFalse(allSelection.hasActiveFilters)

        val allHide = allSelection.selectLinkFilter(InventoryLinkFilter.HIDE_LINKS)
        assertEquals(InventoryLinkFilter.HIDE_LINKS, allHide.filterState.linkFilter)
        assertEquals(1, allHide.activeFilterCount)
        assertTrue(allHide.hasActiveFilters)

        val allOnly = allHide.selectLinkFilter(InventoryLinkFilter.ONLY_LINKS)
        assertEquals(InventoryLinkFilter.ONLY_LINKS, allOnly.filterState.linkFilter)
        assertEquals(1, allOnly.activeFilterCount)

        // Selecting ALL's default (SHOW_LINKS) normalizes linkFilter to null and clears badge count.
        val allBackToDefault = allOnly.selectLinkFilter(InventoryLinkFilter.SHOW_LINKS)
        assertNull(allBackToDefault.filterState.linkFilter)
        assertEquals(0, allBackToDefault.activeFilterCount)

        // RECENT tab: default HIDE_LINKS -> 0 active filters.
        val recentSelection = InventoryChipFilterSelection(InventoryFilterState(tab = InventoryTab.RECENT))
        assertEquals(0, recentSelection.activeFilterCount)
        assertEquals(InventoryLinkFilter.HIDE_LINKS, recentSelection.filterState.effectiveLinkFilter)

        val recentShow = recentSelection.selectLinkFilter(InventoryLinkFilter.SHOW_LINKS)
        assertEquals(InventoryLinkFilter.SHOW_LINKS, recentShow.filterState.linkFilter)
        assertEquals(1, recentShow.activeFilterCount)

        val recentOnly = recentShow.selectLinkFilter(InventoryLinkFilter.ONLY_LINKS)
        assertEquals(1, recentOnly.activeFilterCount)

        // Selecting RECENT's default (HIDE_LINKS) normalizes linkFilter to null and clears badge count.
        val recentBackToDefault = recentOnly.selectLinkFilter(InventoryLinkFilter.HIDE_LINKS)
        assertNull(recentBackToDefault.filterState.linkFilter)
        assertEquals(0, recentBackToDefault.activeFilterCount)

        // Reset restores default tab-aware state.
        val resetRecent = InventoryChipFilterSelection(InventoryFilterState(tab = recentShow.filterState.tab))
        assertNull(resetRecent.filterState.linkFilter)
        assertEquals(InventoryLinkFilter.HIDE_LINKS, resetRecent.filterState.effectiveLinkFilter)
        assertEquals(0, resetRecent.activeFilterCount)
    }

    @Test
    fun directChildrenAppliesEmptyFolderVisibilityRecursivelyAndKeepsUnloadedAndCyclicFoldersSafe() {
        val emptySystemId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val emptyCustomParentId = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val emptyCustomLeafId = UUID.fromString("00000000-0000-4000-8000-000000000503")
        val deepNonEmptyParentId = UUID.fromString("00000000-0000-4000-8000-000000000504")
        val deepNonEmptyMidId = UUID.fromString("00000000-0000-4000-8000-000000000505")
        val unloadedCustomId = UUID.fromString("00000000-0000-4000-8000-000000000506")
        val cycleAId = UUID.fromString("00000000-0000-4000-8000-000000000507")
        val cycleBId = UUID.fromString("00000000-0000-4000-8000-000000000508")
        val deepItem = notecardItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000501"),
            parentId = deepNonEmptyMidId,
            name = "Deep Note",
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                emptySystemId to InventoryFolder(emptySystemId, rootId, "Textures", 0, 1),
                emptyCustomParentId to InventoryFolder(emptyCustomParentId, rootId, "Empty Tree", -1, 1),
                emptyCustomLeafId to InventoryFolder(emptyCustomLeafId, emptyCustomParentId, "Empty Leaf", -1, 1),
                deepNonEmptyParentId to InventoryFolder(deepNonEmptyParentId, rootId, "Deep NonEmpty", -1, 1),
                deepNonEmptyMidId to InventoryFolder(deepNonEmptyMidId, deepNonEmptyParentId, "Deep Mid", -1, 1),
                unloadedCustomId to InventoryFolder(unloadedCustomId, rootId, "Unloaded Branch", -1, 1),
                cycleAId to InventoryFolder(cycleAId, rootId, "Cycle A", -1, 1),
                cycleBId to InventoryFolder(cycleBId, cycleAId, "Cycle B", -1, 1),
            ),
            items = mapOf(deepNonEmptyMidId to listOf(deepItem)),
            loaded = setOf(
                rootId,
                emptySystemId,
                emptyCustomParentId,
                emptyCustomLeafId,
                deepNonEmptyParentId,
                deepNonEmptyMidId,
                cycleAId,
                cycleBId,
            ),
        )
        // Introduce cyclic folder parent reference by adding a child cycle state (Cycle A <-> Cycle B).
        val cyclicState = state.copy(
            folders = state.folders + (cycleAId to InventoryFolder(cycleAId, cycleBId, "Cycle A", -1, 1)),
        )

        val alwaysNames = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
        ).map { it.name }
        assertEquals(
            listOf("Cycle A", "Deep NonEmpty", "Empty Tree", "Textures", "Unloaded Branch"),
            alwaysNames,
        )

        val showEmptySystemNames = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            emptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM,
        ).map { it.name }
        assertEquals(
            listOf("Deep NonEmpty", "Textures", "Unloaded Branch"),
            showEmptySystemNames,
        )

        val hideEmptyNames = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            emptyFolderVisibility = EmptyFolderVisibility.HIDE_EMPTY,
        ).map { it.name }
        assertEquals(
            listOf("Deep NonEmpty", "Unloaded Branch"),
            hideEmptyNames,
        )

        // Cyclic empty folders terminate safely and are pruned under HIDE_EMPTY.
        val cyclicVisible = InventoryActionLogic.directChildren(
            state = cyclicState,
            folderId = cycleBId,
            emptyFolderVisibility = EmptyFolderVisibility.HIDE_EMPTY,
        )
        assertTrue(cyclicVisible.isEmpty())

        // Removing the last item from the currently viewed folder keeps currentFolderId navigable.
        val afterRemovingLastItem = state.copy(items = emptyMap())
        assertEquals(
            listOf(deepNonEmptyParentId, deepNonEmptyMidId),
            InventoryActionLogic.reconcileNavigationPath(
                afterRemovingLastItem,
                listOf(deepNonEmptyParentId, deepNonEmptyMidId),
            ),
        )
        val currentEmptyView = InventoryActionLogic.resolveVisibleEntries(
            state = afterRemovingLastItem,
            currentFolderId = deepNonEmptyMidId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                emptyFolderVisibility = EmptyFolderVisibility.HIDE_EMPTY,
            ),
        )
        assertTrue(currentEmptyView.folders.isEmpty())
        assertTrue(currentEmptyView.items.isEmpty())
    }

    @Test
    fun resolveVisibleEntriesRetainsFilteredBranchesAcrossAllInboxAndLibraryAndLeavesFlatTabsUnchanged() {
        val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000601")
        val inboxMatchFolderId = UUID.fromString("00000000-0000-4000-8000-000000000602")
        val inboxMatchNestedId = UUID.fromString("00000000-0000-4000-8000-000000000603")
        val inboxOtherFolderId = UUID.fromString("00000000-0000-4000-8000-000000000604")
        val inboxProtectedEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000606")
        val emptyCustomId = UUID.fromString("00000000-0000-4000-8000-000000000605")
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000610")
        val libObjectsId = UUID.fromString("00000000-0000-4000-8000-000000000611")
        val libEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000612")
        val libProtectedEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000613")

        val clothingPersonal = landmarkItem.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000601"),
            parentId = nestedCustomId,
            name = "Silk Coat",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            creationDate = 2_000,
        )
        val clothingInbox = clothingPersonal.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000602"),
            parentId = inboxMatchNestedId,
            name = "Purchased Dress",
        )
        val scriptInboxOther = clothingPersonal.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000603"),
            parentId = inboxOtherFolderId,
            name = "Helper Script",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = 10,
        )
        val libObject = clothingPersonal.copy(
            id = UUID.fromString("10000000-0000-4000-8000-000000000604"),
            parentId = libObjectsId,
            name = "Starter Crate",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )

        val base = sampleState()
        val state = base.copy(
            libraryRootId = libRootId,
            folders = base.folders + mapOf(
                inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                inboxMatchFolderId to InventoryFolder(inboxMatchFolderId, inboxId, "Dress Box", -1, 1),
                inboxMatchNestedId to InventoryFolder(inboxMatchNestedId, inboxMatchFolderId, "Sizes", -1, 1),
                inboxOtherFolderId to InventoryFolder(inboxOtherFolderId, inboxId, "Script Box", -1, 1),
                inboxProtectedEmptyId to InventoryFolder(inboxProtectedEmptyId, inboxId, "Inbox System Empty", 0, 1),
                emptyCustomId to InventoryFolder(emptyCustomId, rootId, "Empty Custom", -1, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                libObjectsId to InventoryFolder(libObjectsId, libRootId, "Lib Objects", -1, 1),
                libEmptyId to InventoryFolder(libEmptyId, libRootId, "Lib Empty", -1, 1),
                libProtectedEmptyId to InventoryFolder(libProtectedEmptyId, libRootId, "Lib Textures", 0, 1),
            ),
            items = base.items + mapOf(
                nestedCustomId to listOf(notecardItem, clothingPersonal),
                inboxMatchNestedId to listOf(clothingInbox),
                inboxOtherFolderId to listOf(scriptInboxOther),
                libObjectsId to listOf(libObject),
            ),
            loaded = base.folders.keys + setOf(
                inboxId,
                inboxMatchFolderId,
                inboxMatchNestedId,
                inboxOtherFolderId,
                inboxProtectedEmptyId,
                emptyCustomId,
                libRootId,
                libObjectsId,
                libEmptyId,
                libProtectedEmptyId,
            ),
        )

        // ALL tab with CLOTHING filter keeps only ancestor folders of matching items under every EmptyFolderVisibility.
        for (visibility in EmptyFolderVisibility.entries) {
            val allFiltered = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.ALL,
                    assetFilter = InventoryAssetFilter.CLOTHING,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertEquals(
                "ALL filtered folders for $visibility",
                listOf("Builds", "Dress Box", "Received Items", "Sizes", "Skyboxes"),
                allFiltered.folders.map { it.name },
            )
            assertEquals(
                "ALL filtered items for $visibility",
                listOf("Purchased Dress", "Silk Coat"),
                allFiltered.items.map { it.name },
            )
        }

        // INBOX tab with CLOTHING filter retains only Dress Box (nested match) under every EmptyFolderVisibility.
        for (visibility in EmptyFolderVisibility.entries) {
            val inboxFiltered = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.INBOX,
                    assetFilter = InventoryAssetFilter.CLOTHING,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertEquals(
                "INBOX filtered folders for $visibility",
                listOf("Dress Box"),
                inboxFiltered.folders.map { it.name },
            )
        }

        // LIBRARY tab with OBJECTS filter retains only Lib Objects under every EmptyFolderVisibility.
        for (visibility in EmptyFolderVisibility.entries) {
            val libFiltered = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = libRootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.LIBRARY,
                    assetFilter = InventoryAssetFilter.OBJECTS,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertEquals(
                "LIBRARY filtered folders for $visibility",
                listOf("Lib Objects"),
                libFiltered.folders.map { it.name },
            )
            assertEquals(
                "LIBRARY filtered items for $visibility",
                listOf("Starter Crate"),
                libFiltered.items.map { it.name },
            )
        }

        // Zero-result filtered searches return empty folders and items across ALL, INBOX, and LIBRARY under every EmptyFolderVisibility.
        for (visibility in EmptyFolderVisibility.entries) {
            val zeroAll = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.ALL,
                    assetFilter = InventoryAssetFilter.ANIMATIONS,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertTrue("Zero-result ALL folders for $visibility", zeroAll.folders.isEmpty())
            assertTrue("Zero-result ALL items for $visibility", zeroAll.items.isEmpty())

            val zeroInbox = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.INBOX,
                    assetFilter = InventoryAssetFilter.ANIMATIONS,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertTrue("Zero-result INBOX folders for $visibility", zeroInbox.folders.isEmpty())
            assertTrue("Zero-result INBOX items for $visibility", zeroInbox.items.isEmpty())

            val zeroLibrary = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = libRootId,
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.LIBRARY,
                    assetFilter = InventoryAssetFilter.ANIMATIONS,
                    emptyFolderVisibility = visibility,
                ),
            )
            assertTrue("Zero-result LIBRARY folders for $visibility", zeroLibrary.folders.isEmpty())
            assertTrue("Zero-result LIBRARY items for $visibility", zeroLibrary.items.isEmpty())
        }

        // Unfiltered browsing in ALL, INBOX, and LIBRARY still respects EmptyFolderVisibility.
        val browseAllShowSystem = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                emptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM,
            ),
        )
        assertTrue(browseAllShowSystem.folders.any { it.name == "Textures" })
        assertFalse(browseAllShowSystem.folders.any { it.name == "Empty Custom" })

        val browseAllAlwaysShow = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.ALL,
                emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
            ),
        )
        assertTrue(browseAllAlwaysShow.folders.any { it.name == "Textures" })
        assertTrue(browseAllAlwaysShow.folders.any { it.name == "Empty Custom" })

        val browseInboxShowSystem = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.INBOX,
                emptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM,
            ),
        )
        assertTrue(browseInboxShowSystem.folders.any { it.name == "Inbox System Empty" })

        val browseLibShowSystem = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = libRootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.LIBRARY,
                emptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM,
            ),
        )
        assertTrue(browseLibShowSystem.folders.any { it.name == "Lib Textures" })
        assertFalse(browseLibShowSystem.folders.any { it.name == "Lib Empty" })

        val browseLibAlwaysShow = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = libRootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.LIBRARY,
                emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
            ),
        )
        assertTrue(browseLibAlwaysShow.folders.any { it.name == "Lib Empty" })

        // Flat views (RECENT, WORN) remain flat regardless of emptyFolderVisibility.
        val recentAlwaysShow = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = InventoryFilterState(
                tab = InventoryTab.RECENT,
                emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
            ),
        )
        assertTrue(recentAlwaysShow.folders.isEmpty())
    }

    @Test
    fun emptyFolderVisibilityDefaultsToAlwaysShowAndContributesToActiveFilterCount() {
        assertEquals(EmptyFolderVisibility.ALWAYS_SHOW, EmptyFolderVisibility.DEFAULT)
        assertEquals(EmptyFolderVisibility.ALWAYS_SHOW, EmptyFolderVisibility.fromPrefValue(null))
        assertEquals(EmptyFolderVisibility.ALWAYS_SHOW, InventoryFilterState().emptyFolderVisibility)

        val defaultSelection = InventoryChipFilterSelection()
        assertEquals(0, defaultSelection.activeFilterCount)
        assertFalse(defaultSelection.hasActiveFilters)
        assertFalse(defaultSelection.filterState.hasActiveEmptyFolderFilter)
        assertFalse(defaultSelection.filterState.hasActiveItemFilter)

        val showEmptySystemSelection = InventoryChipFilterSelection(
            filterState = InventoryFilterState(emptyFolderVisibility = EmptyFolderVisibility.SHOW_EMPTY_SYSTEM),
        )
        assertEquals(1, showEmptySystemSelection.activeFilterCount)
        assertTrue(showEmptySystemSelection.hasActiveFilters)
        assertTrue(showEmptySystemSelection.filterState.hasActiveEmptyFolderFilter)
        assertFalse(showEmptySystemSelection.filterState.hasActiveItemFilter)

        val hideEmptySelection = InventoryChipFilterSelection(
            filterState = InventoryFilterState(emptyFolderVisibility = EmptyFolderVisibility.HIDE_EMPTY),
        )
        assertEquals(1, hideEmptySelection.activeFilterCount)
        assertTrue(hideEmptySelection.hasActiveFilters)
        assertTrue(hideEmptySelection.filterState.hasActiveEmptyFolderFilter)
        assertFalse(hideEmptySelection.filterState.hasActiveItemFilter)
    }

    @Test
    fun sessionPinnedEmptyFoldersAndAncestorsStayVisibleUnderShowEmptySystemAndHideEmpty() {
        val parentEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000701")
        val pinnedLeafId = UUID.fromString("00000000-0000-4000-8000-000000000702")
        val unpinnedEmptyId = UUID.fromString("00000000-0000-4000-8000-000000000703")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                parentEmptyId to InventoryFolder(parentEmptyId, rootId, "Projects", -1, 1),
                pinnedLeafId to InventoryFolder(pinnedLeafId, parentEmptyId, "New Outfits", -1, 1),
                unpinnedEmptyId to InventoryFolder(unpinnedEmptyId, rootId, "Stale Empty", -1, 1),
            ),
            loaded = setOf(rootId, parentEmptyId, pinnedLeafId, unpinnedEmptyId),
            sessionPinnedFolderIds = setOf(pinnedLeafId),
        )

        for (mode in listOf(EmptyFolderVisibility.SHOW_EMPTY_SYSTEM, EmptyFolderVisibility.HIDE_EMPTY)) {
            val rootChildren = InventoryActionLogic.directChildren(
                state = state,
                folderId = rootId,
                emptyFolderVisibility = mode,
            ).map { it.name }
            assertEquals("Ancestor of pinned folder should remain visible under $mode", listOf("Projects"), rootChildren)

            val projectChildren = InventoryActionLogic.directChildren(
                state = state,
                folderId = parentEmptyId,
                emptyFolderVisibility = mode,
            ).map { it.name }
            assertEquals("Pinned folder should remain visible under $mode", listOf("New Outfits"), projectChildren)

            val searchResult = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "New Outfits",
                filter = InventoryFilterState(tab = InventoryTab.ALL, emptyFolderVisibility = mode),
            )
            assertEquals("Pinned folder should remain searchable under $mode", listOf("New Outfits"), searchResult.folders.map { it.name })

            val unpinnedSearch = InventoryActionLogic.resolveVisibleEntries(
                state = state,
                currentFolderId = rootId,
                query = "Stale Empty",
                filter = InventoryFilterState(tab = InventoryTab.ALL, emptyFolderVisibility = mode),
            )
            assertTrue("Unpinned empty folder should remain hidden under $mode", unpinnedSearch.folders.isEmpty())
        }
    }

    @Test
    fun findSelfAttachedSceneObjectScopesToLocalAvatarAndAvoidsCrossAvatarCollisions() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000801")
        val otherAvatarId = UUID.fromString("00000000-0000-4000-8000-000000000802")
        val sharedAttachItemId = UUID.fromString("00000000-0000-4000-8000-000000000810")
        val otherOnlyItemId = UUID.fromString("00000000-0000-4000-8000-000000000811")
        val selfLocalId = 10L
        val otherAvatarLocalId = 99L

        val scene = SceneStore()
        scene.putObject(
            SimObject(
                localId = otherAvatarLocalId,
                fullId = otherAvatarId,
                pcode = PCode.AVATAR,
            ),
        )
        scene.putObject(
            SimObject(
                localId = 801L,
                fullId = UUID.randomUUID(),
                parentId = otherAvatarLocalId,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = sharedAttachItemId,
            ),
        )
        scene.putObject(
            SimObject(
                localId = 803L,
                fullId = UUID.randomUUID(),
                parentId = otherAvatarLocalId,
                attachmentPoint = 2,
                attachItemId = otherOnlyItemId,
            ),
        )

        // Missing selfId or unloaded local avatar must never fall back to another avatar's attachment.
        assertNull(
            InventoryActionLogic.findSelfAttachedSceneObject(
                scene = scene,
                selfId = null,
                targetId = sharedAttachItemId,
                itemId = sharedAttachItemId,
            ),
        )
        assertNull(
            InventoryActionLogic.findSelfAttachedSceneObject(
                scene = scene,
                selfId = selfId,
                targetId = sharedAttachItemId,
                itemId = sharedAttachItemId,
            ),
        )

        // Once the local avatar arrives, an attachment worn only by another avatar still returns null.
        scene.putObject(
            SimObject(
                localId = selfLocalId,
                fullId = selfId,
                pcode = PCode.AVATAR,
            ),
        )
        assertNull(
            InventoryActionLogic.findSelfAttachedSceneObject(
                scene = scene,
                selfId = selfId,
                targetId = otherOnlyItemId,
                itemId = otherOnlyItemId,
            ),
        )

        // When both avatars wear the same attachItemId, only the local avatar's object is returned.
        scene.putObject(
            SimObject(
                localId = 802L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2,
                attachItemId = sharedAttachItemId,
            ),
        )
        val matched = InventoryActionLogic.findSelfAttachedSceneObject(
            scene = scene,
            selfId = selfId,
            targetId = sharedAttachItemId,
            itemId = sharedAttachItemId,
        )
        assertEquals(802L, matched?.localId)
    }

    @Test
    fun findSelfAttachedSceneObjectFallsBackFromTargetIdToLinkItemIdForLocalAvatarOnly() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000821")
        val otherAvatarId = UUID.fromString("00000000-0000-4000-8000-000000000822")
        val targetId = UUID.fromString("00000000-0000-4000-8000-000000000830")
        val linkItemId = UUID.fromString("00000000-0000-4000-8000-000000000831")
        val selfLocalId = 20L
        val otherAvatarLocalId = 120L

        val scene = SceneStore()
        scene.putObject(SimObject(localId = otherAvatarLocalId, fullId = otherAvatarId, pcode = PCode.AVATAR))
        scene.putObject(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        // Another avatar wears targetId; self wears linkItemId.
        scene.putObject(
            SimObject(
                localId = 901L,
                fullId = UUID.randomUUID(),
                parentId = otherAvatarLocalId,
                attachmentPoint = 2,
                attachItemId = targetId,
            ),
        )
        scene.putObject(
            SimObject(
                localId = 902L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 5,
                attachItemId = linkItemId,
            ),
        )

        val fallbackMatch = InventoryActionLogic.findSelfAttachedSceneObject(
            scene = scene,
            selfId = selfId,
            targetId = targetId,
            itemId = linkItemId,
        )
        assertEquals(902L, fallbackMatch?.localId)

        // When the local avatar also wears targetId, targetId takes precedence over linkItemId.
        scene.putObject(
            SimObject(
                localId = 903L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = targetId,
            ),
        )
        val targetMatch = InventoryActionLogic.findSelfAttachedSceneObject(
            scene = scene,
            selfId = selfId,
            targetId = targetId,
            itemId = linkItemId,
        )
        assertEquals(903L, targetMatch?.localId)
    }
}
