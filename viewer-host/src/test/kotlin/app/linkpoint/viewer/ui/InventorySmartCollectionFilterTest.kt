package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class InventorySmartCollectionFilterTest {

    private val rootId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val outfitsFolderId = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val giftsFolderId = UUID.fromString("00000000-0000-0000-0000-000000000003")

    private fun testItem(
        id: UUID = UUID.randomUUID(),
        parentId: UUID = outfitsFolderId,
        name: String,
        assetType: Int = InventoryActionLogic.ASSET_OBJECT,
        creationDate: Int = 1_700_000_000,
        ownerMask: Long = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        assetId: UUID? = UUID.randomUUID(),
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = assetId,
        ownerMask = ownerMask,
        creationDate = creationDate,
    )

    private fun buildState(itemsByFolder: Map<UUID, List<InventoryItem>>): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            outfitsFolderId to InventoryFolder(id = outfitsFolderId, parentId = rootId, name = "Outfits", typeDefault = -1, version = 1),
            giftsFolderId to InventoryFolder(id = giftsFolderId, parentId = rootId, name = "Gifts", typeDefault = -1, version = 1),
        ),
        items = itemsByFolder,
        loaded = setOf(rootId, outfitsFolderId, giftsFolderId),
    )

    @Test
    fun mapping_roundTripsFilterStateAssetTypesAndSortOrder() {
        val originalFilter = InventoryFilterState(
            tab = InventoryTab.ALL,
            assetFilter = InventoryAssetFilter.CLOTHING,
            permissionFilters = setOf(InventoryPermissionFilter.TRANSFERABLE, InventoryPermissionFilter.COPYABLE),
            includeTrash = false,
            demosOnly = true,
            dateFilter = InventoryDateFilter(
                sinceLogoff = false,
                direction = InventoryDateDirection.NEWER_THAN,
                hoursAgo = 6,
                daysAgo = 7,
            ),
            linkFilter = InventoryLinkFilter.HIDE_LINKS,
            emptyFolderVisibility = EmptyFolderVisibility.HIDE_EMPTY,
            tagFilter = "Roleplay",
            colorLabelFilter = InventoryColorLabel.BLUE,
        )
        val spec = toSmartCollectionFilterSpec(
            filterState = originalFilter,
            selectedAssetTypes = setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_NOTECARD),
            sortOrder = InventorySortOrder.NEWEST_FIRST,
        )
        val decoded = spec.toInventorySelection()
        assertEquals(originalFilter, decoded.filterState)
        assertEquals(setOf(InventoryActionLogic.ASSET_OBJECT, InventoryActionLogic.ASSET_NOTECARD), decoded.selectedAssetTypes)
        assertEquals(InventorySortOrder.NEWEST_FIRST, decoded.sortOrder)
    }

    @Test
    fun starterPresets_matchExpectedInventoryEntries() {
        val nowSec = 1_700_600_000L
        val twoDaysAgo = (nowSec - 2 * 86_400L).toInt()
        val thirtyDaysAgo = (nowSec - 30 * 86_400L).toInt()

        val demoItem = testItem(name = "Cyber Jacket [DEMO]", creationDate = thirtyDaysAgo)
        val recentUnpacked = testItem(name = "Mesh Boots", creationDate = twoDaysAgo)
        val giftItem = testItem(
            parentId = giftsFolderId,
            name = "Birthday Box",
            creationDate = thirtyDaysAgo,
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val giftLink = testItem(
            parentId = outfitsFolderId,
            name = "Birthday Box",
            assetType = InventoryActionLogic.ASSET_LINK,
            creationDate = twoDaysAgo,
            assetId = giftItem.id,
        )
        val state = buildState(
            mapOf(
                outfitsFolderId to listOf(demoItem, recentUnpacked, giftLink),
                giftsFolderId to listOf(giftItem),
            ),
        )

        // 1. Demos to Clean
        val demosPreset = InventorySmartCollectionStore.STARTER_PRESETS
            .first { it.id == InventorySmartCollectionStore.STARTER_ID_DEMOS_TO_CLEAN }
            .filterSpec.toInventorySelection()
        val demosVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = demosPreset.filterState,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
            selectedAssetTypes = demosPreset.selectedAssetTypes,
            nowEpochSec = nowSec,
        )
        assertEquals(listOf(demoItem.id), demosVisible.items.map { it.id })

        // 2. Unpacked Recently (7 days, links hidden, newest first)
        val recentPreset = InventorySmartCollectionStore.STARTER_PRESETS
            .first { it.id == InventorySmartCollectionStore.STARTER_ID_UNPACKED_RECENTLY }
            .filterSpec.toInventorySelection()
        val recentVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = recentPreset.filterState,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
            selectedAssetTypes = recentPreset.selectedAssetTypes,
            sortOrder = recentPreset.sortOrder ?: InventorySortOrder.NAME_ASC,
            nowEpochSec = nowSec,
        )
        assertEquals(listOf(recentUnpacked.id), recentVisible.items.map { it.id })

        // 3. Transferable Gifts (transferable, links hidden)
        val giftsPreset = InventorySmartCollectionStore.STARTER_PRESETS
            .first { it.id == InventorySmartCollectionStore.STARTER_ID_TRANSFERABLE_GIFTS }
            .filterSpec.toInventorySelection()
        val giftsVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = giftsPreset.filterState,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
            selectedAssetTypes = giftsPreset.selectedAssetTypes,
            nowEpochSec = nowSec,
        )
        assertEquals(listOf(giftItem.id), giftsVisible.items.map { it.id })
    }

    @Test
    fun tagAndColorFilters_matchTaggedItemsLinksAndDirectlyTaggedFolders() {
        val gown = testItem(name = "Evening Gown")
        val gownLink = testItem(
            name = "Evening Gown Link",
            assetType = InventoryActionLogic.ASSET_LINK,
            assetId = gown.id,
        )
        val sneakers = testItem(name = "Sneakers")
        val state = buildState(
            mapOf(
                outfitsFolderId to listOf(gown, gownLink, sneakers),
            ),
        )
        val tags = mapOf(
            gown.id to InventoryItemTagEntry(tags = listOf("Formal", "Gala"), colorLabel = InventoryColorLabel.PURPLE),
            giftsFolderId to InventoryItemTagEntry(tags = listOf("Formal"), colorLabel = InventoryColorLabel.RED),
        )

        // Filter by tag (case-insensitive) matches target item, its AT_LINK, and directly tagged folder
        val tagFilterState = InventoryFilterState(tab = InventoryTab.ALL, tagFilter = "formal")
        val tagVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = tagFilterState,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
            itemTags = tags,
        )
        assertEquals(setOf(gown.id, gownLink.id), tagVisible.items.map { it.id }.toSet())
        assertTrue(giftsFolderId in tagVisible.folders.map { it.id })

        // Filter by tag + color label narrows to exact match
        val combinedFilter = InventoryFilterState(
            tab = InventoryTab.ALL,
            tagFilter = "formal",
            colorLabelFilter = InventoryColorLabel.PURPLE,
        )
        val combinedVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = combinedFilter,
            wornWearables = emptyMap(),
            wornAttachmentIds = emptySet(),
            itemTags = tags,
        )
        assertEquals(setOf(gown.id, gownLink.id), combinedVisible.items.map { it.id }.toSet())
        assertFalse(giftsFolderId in combinedVisible.folders.map { it.id })

        // Active filter count accounts for tagFilter and colorLabelFilter
        assertEquals(2, InventoryChipFilterSelection(combinedFilter).activeFilterCount)
    }
}
