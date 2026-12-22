package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.GridPlatform
import java.util.Locale
import java.util.UUID

enum class MarketplaceFilter {
    ALL,
    ACTIVE,
    INACTIVE,
    UNASSOCIATED,
}

enum class MarketplaceSortOrder {
    NAME_ASC,
    STOCK_ASC,
    STOCK_DESC,
}

/**
 * Merged Marketplace listing entry combining Second Life Marketplace (SLM) REST metadata
 * with local `FT_MARKETPLACE_LISTINGS` (53) / `FT_MARKETPLACE_VERSION` (55) /
 * `FT_MARKETPLACE_STOCK` (54) folder hierarchy.
 */
data class MarketplaceListingEntry(
    val key: String,
    val title: String,
    val listingId: Long?,
    val folderId: UUID?,
    val versionFolderId: UUID?,
    val status: MarketplaceListingStatus,
    val stockCount: Int?,
    val localStockCount: Int?,
    val versionFolderCount: Int,
    val editUrl: String?,
) {
    /** Effective stock count displayed on the card (prefers local stock folder count if available, else SLM `countOnHand`). */
    val displayStockCount: Int? get() = stockCount ?: localStockCount

    fun resolvedWebUrl(): String? = when {
        !editUrl.isNullOrBlank() -> editUrl
        listingId != null -> "https://marketplace.secondlife.com/p/$listingId"
        else -> null
    }
}

object MarketplaceListingsLogic {

    /**
     * Returns true when the Marketplace tab should be shown for [platform].
     * OpenSim and LocalGrid sessions hide the Marketplace tab.
     */
    fun canShowMarketplaceTab(platform: GridPlatform): Boolean = platform != GridPlatform.LOCAL && platform != GridPlatform.OPENSIM

    fun resolveActiveInventorySubView(rawActiveSubView: String, platform: GridPlatform): String = if (rawActiveSubView == "marketplace" && !canShowMarketplaceTab(platform)) "all" else rawActiveSubView

    fun resolveInventorySubViewTab(activeSubView: String): InventoryTab = when (activeSubView) {
        "recent" -> InventoryTab.RECENT
        "worn" -> InventoryTab.WORN
        "inbox" -> InventoryTab.INBOX
        "marketplace" -> InventoryTab.MARKETPLACE
        "library" -> InventoryTab.LIBRARY
        else -> InventoryTab.ALL
    }

    fun resolveActiveInventoryTab(rawActiveSubView: String, platform: GridPlatform): InventoryTab = resolveInventorySubViewTab(resolveActiveInventorySubView(rawActiveSubView, platform))

    fun resolveVisibleEntries(
        state: InventoryState,
        trimmed: String,
        unloadedCount: Int,
        locale: Locale = Locale.getDefault(),
    ): InventoryVisibleEntries {
        val mktId = state.marketplaceListingsFolderId()
        if (mktId == null) {
            return InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = emptyList(),
                items = emptyList(),
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        }
        val mktFolders = InventoryActionLogic.directChildren(state, mktId, locale).filter { f ->
            trimmed.isEmpty() || f.name.contains(trimmed, ignoreCase = true)
        }
        return InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = mktFolders,
            items = emptyList(),
            isRecentView = false,
            unloadedFolderCount = unloadedCount,
        )
    }

    /**
     * Counts local no-copy stock items inside any `FT_MARKETPLACE_STOCK` (`54`) child folder
     * beneath [versionFolderId] (or directly beneath [listingFolderId] if [versionFolderId] is null).
     * Returns `null` when no stock folder exists (indicating an unlimited/copyable listing).
     */
    fun resolveLocalStockCount(
        state: InventoryState,
        listingFolderId: UUID?,
        versionFolderId: UUID?,
    ): Int? {
        val searchParent = versionFolderId ?: listingFolderId ?: return null
        val children = state.folders.values.filter { it.parentId == searchParent }
        val stockFolders = children.filter { it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK }
        if (stockFolders.isNotEmpty()) {
            return stockFolders.sumOf { stockFolder -> state.items[stockFolder.id].orEmpty().size }
        }
        if (versionFolderId == null && listingFolderId != null) {
            val versionChild = children.firstOrNull { it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION }
            if (versionChild != null) {
                val nestedStock = state.folders.values.filter {
                    it.parentId == versionChild.id && it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK
                }
                if (nestedStock.isNotEmpty()) {
                    return nestedStock.sumOf { stockFolder -> state.items[stockFolder.id].orEmpty().size }
                }
            }
        }
        return null
    }

    /**
     * Merges Second Life Marketplace (SLM) listings with local folders under
     * `FT_MARKETPLACE_LISTINGS` (`53`) so Active, Inactive, and Unassociated entries
     * appear together in the Marketplace tab.
     */
    fun buildMarketplaceEntries(
        state: InventoryState,
        slmListings: List<MarketplaceListing>,
        locale: Locale = Locale.getDefault(),
    ): List<MarketplaceListingEntry> {
        val rootId = state.marketplaceListingsFolderId()
        val localListingFolders = if (rootId != null) {
            InventoryActionLogic.directChildren(state, rootId, locale)
        } else {
            emptyList()
        }
        val localFolderById = localListingFolders.associateBy { it.id }
        val versionFoldersByParent = HashMap<UUID, List<InventoryFolder>>()
        for (folder in localListingFolders) {
            val children = state.folders.values.filter { it.parentId == folder.id }
            val versions = children.filter { it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION }
            versionFoldersByParent[folder.id] = if (versions.isNotEmpty()) versions else children
        }

        val matchedLocalFolderIds = HashSet<UUID>()
        val entries = ArrayList<MarketplaceListingEntry>(slmListings.size + localListingFolders.size)

        for (listing in slmListings) {
            val matchedFolder = listing.listingFolderId?.let { localFolderById[it] }
                ?: listing.versionFolderId?.let { vId ->
                    val parentId = state.folders[vId]?.parentId
                    parentId?.let { localFolderById[it] }
                }
            if (matchedFolder != null) {
                val _ = matchedLocalFolderIds.add(matchedFolder.id)
            }
            val versions = matchedFolder?.let { versionFoldersByParent[it.id].orEmpty() }.orEmpty()
            val resolvedVersionId = listing.versionFolderId ?: versions.firstOrNull()?.id
            val localStock = resolveLocalStockCount(
                state = state,
                listingFolderId = matchedFolder?.id ?: listing.listingFolderId,
                versionFolderId = resolvedVersionId,
            )
            entries += MarketplaceListingEntry(
                key = "slm_${listing.listingId}",
                title = listing.title.ifBlank { matchedFolder?.name.orEmpty().ifBlank { "Listing #${listing.listingId}" } },
                listingId = listing.listingId,
                folderId = matchedFolder?.id ?: listing.listingFolderId,
                versionFolderId = resolvedVersionId,
                status = listing.status,
                stockCount = listing.countOnHand,
                localStockCount = localStock,
                versionFolderCount = versions.size,
                editUrl = listing.editUrl,
            )
        }

        for (folder in localListingFolders) {
            if (folder.id in matchedLocalFolderIds) continue
            val versions = versionFoldersByParent[folder.id].orEmpty()
            val firstVersionId = versions.firstOrNull()?.id
            val localStock = resolveLocalStockCount(
                state = state,
                listingFolderId = folder.id,
                versionFolderId = firstVersionId,
            )
            entries += MarketplaceListingEntry(
                key = "folder_${folder.id}",
                title = folder.name,
                listingId = null,
                folderId = folder.id,
                versionFolderId = firstVersionId,
                status = MarketplaceListingStatus.UNASSOCIATED,
                stockCount = localStock,
                localStockCount = localStock,
                versionFolderCount = versions.size,
                editUrl = null,
            )
        }

        return entries
    }

    /**
     * Filters [entries] by [filter] (All/Active/Inactive/Unassociated) and case-insensitive [query],
     * then sorts by [sortOrder] (alphabetical or stock count ascending/descending).
     */
    fun filterAndSortMarketplaceEntries(
        entries: List<MarketplaceListingEntry>,
        filter: MarketplaceFilter,
        query: String,
        sortOrder: MarketplaceSortOrder,
        locale: Locale = Locale.getDefault(),
    ): List<MarketplaceListingEntry> {
        val trimmed = query.trim()
        val filtered = entries.filter { entry ->
            val matchesFilter = when (filter) {
                MarketplaceFilter.ALL -> true
                MarketplaceFilter.ACTIVE -> entry.status == MarketplaceListingStatus.ACTIVE
                MarketplaceFilter.INACTIVE -> entry.status == MarketplaceListingStatus.INACTIVE
                MarketplaceFilter.UNASSOCIATED -> entry.status == MarketplaceListingStatus.UNASSOCIATED
            }
            if (!matchesFilter) return@filter false
            if (trimmed.isEmpty()) return@filter true
            entry.title.contains(trimmed, ignoreCase = true) ||
                (entry.listingId?.toString()?.contains(trimmed) == true)
        }
        val nameCmp = Comparator<MarketplaceListingEntry> { a, b ->
            a.title.lowercase(locale).compareTo(b.title.lowercase(locale))
        }
        return when (sortOrder) {
            MarketplaceSortOrder.NAME_ASC -> filtered.sortedWith(nameCmp)

            MarketplaceSortOrder.STOCK_ASC -> filtered.sortedWith(
                compareBy<MarketplaceListingEntry> { it.displayStockCount ?: Int.MAX_VALUE }
                    .then(nameCmp),
            )

            MarketplaceSortOrder.STOCK_DESC -> filtered.sortedWith(
                compareByDescending<MarketplaceListingEntry> { it.displayStockCount ?: Int.MAX_VALUE }
                    .then(nameCmp),
            )
        }
    }
}
