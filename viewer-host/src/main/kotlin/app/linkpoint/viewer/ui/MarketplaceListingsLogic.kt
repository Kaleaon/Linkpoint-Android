package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.Locale
import java.util.UUID

enum class MarketplaceListingFilter(
    @param:StringRes val labelRes: Int,
) {
    ALL(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_MARKETPLACE_FILTER_ALL)),
    ACTIVE(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_MARKETPLACE_FILTER_ACTIVE)),
    INACTIVE(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_MARKETPLACE_FILTER_INACTIVE)),
    UNASSOCIATED(ViewerHostBridge.stringRes(ViewerHostStringKey.INVENTORY_MARKETPLACE_FILTER_UNASSOCIATED)),
}

enum class MarketplaceSortOrder {
    NAME_ASC,
    STOCK_ASC,
    STOCK_DESC,
}

/** Unified Marketplace listing entry joining local inventory folders with SLM metadata. */
data class MarketplaceListingRow(
    val folderId: UUID?,
    val folderName: String,
    val listingId: Int?,
    val versionFolderId: UUID?,
    val versionFolderCount: Int,
    val stockFolderId: UUID?,
    val localStockCount: Int?,
    val slmStockCount: Int?,
    val status: MarketplaceListingStatus,
    val editUrl: String?,
) {
    /** Effective stock count shown on the card (`null` means unlimited/copyable). */
    val effectiveStockCount: Int? get() = localStockCount ?: slmStockCount

    /** True when the listing has a no-copy stock folder or finite SLM stock count. */
    val hasStockTracking: Boolean get() = stockFolderId != null || slmStockCount != null

    /** Stable UI list key across inventory folders and SLM-only entries. */
    val stableKey: String get() = listingId?.let { "listing_$it" } ?: "folder_${folderId ?: folderName}"
}

fun resolveInventorySubViewTab(activeSubView: String): InventoryTab = when (activeSubView) {
    "recent" -> InventoryTab.RECENT
    "worn" -> InventoryTab.WORN
    "inbox" -> InventoryTab.INBOX
    "marketplace" -> InventoryTab.MARKETPLACE
    "library" -> InventoryTab.LIBRARY
    else -> InventoryTab.ALL
}

object MarketplaceListingsLogic {
    fun visibleMarketplaceEntries(
        state: InventoryState,
        trimmedQuery: String,
        unloadedCount: Int,
        locale: Locale,
        itemFilter: (InventoryItem) -> Boolean,
    ): InventoryVisibleEntries {
        val marketplaceId = state.marketplaceListingsFolderId()
            ?: return InventoryVisibleEntries(
                isGlobalSearch = false,
                folders = emptyList(),
                items = emptyList(),
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        val listingFolders = InventoryActionLogic.directChildren(state, marketplaceId, locale).filter { f ->
            trimmedQuery.isEmpty() || f.name.contains(trimmedQuery, ignoreCase = true)
        }
        val listingItems = state.items[marketplaceId]
            .orEmpty()
            .filter(itemFilter)
            .sortedWith(InventoryActionLogic.itemNameComparator(locale = locale))
        return InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = listingFolders,
            items = listingItems,
            isRecentView = false,
            unloadedFolderCount = unloadedCount,
        )
    }

    /**
     * Joins local `FT_MARKETPLACE_LISTINGS` child folders with SLM [MarketplaceListing] records
     * into unified [MarketplaceListingRow] entries for the Marketplace Listings view.
     */
    fun buildMarketplaceListingRows(
        state: InventoryState,
        slmListings: List<MarketplaceListing>,
        locale: Locale = Locale.getDefault(),
        fallbackListingTitle: (Int) -> String = { listingId -> "#$listingId" },
    ): List<MarketplaceListingRow> {
        val mktRootId = state.marketplaceListingsFolderId()
        val listingFolders = if (mktRootId != null) InventoryActionLogic.directChildren(state, mktRootId, locale) else emptyList()
        val matchedListingIds = HashSet<Int>()
        val listingsByFolderId = HashMap<UUID, MarketplaceListing>()
        val listingsByVersionId = HashMap<UUID, MarketplaceListing>()
        for (listing in slmListings) {
            listing.listingUuid?.let { listingsByFolderId[it] = listing }
            listing.versionFolderUuid?.let { listingsByVersionId[it] = listing }
        }

        val rows = ArrayList<MarketplaceListingRow>(listingFolders.size + slmListings.size)
        for (folder in listingFolders) {
            val childFolders = InventoryActionLogic.directChildren(state, folder.id, locale)
            val versionFolders = childFolders.filter {
                it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION || it.typeDefault == -1
            }
            val matchedByFolder = listingsByFolderId[folder.id]
            val matchedByVersion = if (matchedByFolder == null) {
                versionFolders.firstNotNullOfOrNull { vf -> listingsByVersionId[vf.id] }
            } else {
                null
            }
            val slm = matchedByFolder ?: matchedByVersion
            if (slm != null) {
                val _ = matchedListingIds.add(slm.listingId)
            }
            val activeVersionFolder = slm?.versionFolderUuid?.let { state.folders[it] }
                ?: versionFolders.firstOrNull()
            val stockSearchParentId = activeVersionFolder?.id ?: folder.id
            val stockFolder = InventoryActionLogic.directChildren(state, stockSearchParentId, locale)
                .firstOrNull { it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK }
                ?: childFolders.firstOrNull { it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK }
            val localStockCount = stockFolder?.let { sf ->
                state.items[sf.id]?.size ?: sf.descendents.takeIf { it >= 0 }
            }
            val status = when {
                slm == null -> MarketplaceListingStatus.UNASSOCIATED
                slm.isListed -> MarketplaceListingStatus.ACTIVE
                else -> MarketplaceListingStatus.INACTIVE
            }
            rows += MarketplaceListingRow(
                folderId = folder.id,
                folderName = folder.name.ifBlank { slm?.title.orEmpty() },
                listingId = slm?.listingId,
                versionFolderId = activeVersionFolder?.id ?: slm?.versionFolderUuid,
                versionFolderCount = versionFolders.size,
                stockFolderId = stockFolder?.id,
                localStockCount = localStockCount,
                slmStockCount = slm?.countOnHand,
                status = status,
                editUrl = slm?.resolvedEditUrl(),
            )
        }

        // Include any SLM listings whose inventory folder is not yet loaded locally.
        for (slm in slmListings) {
            if (slm.listingId in matchedListingIds) continue
            val fallbackFolder = slm.listingUuid?.let { state.folders[it] }
            rows += MarketplaceListingRow(
                folderId = slm.listingUuid,
                folderName = fallbackFolder?.name?.takeIf { it.isNotBlank() }
                    ?: slm.title?.takeIf { it.isNotBlank() }
                    ?: fallbackListingTitle(slm.listingId),
                listingId = slm.listingId,
                versionFolderId = slm.versionFolderUuid,
                versionFolderCount = if (slm.versionFolderUuid != null) 1 else 0,
                stockFolderId = null,
                localStockCount = null,
                slmStockCount = slm.countOnHand,
                status = slm.status,
                editUrl = slm.resolvedEditUrl(),
            )
        }
        return rows
    }

    /**
     * Filters [rows] by [filter] (All, Active, Inactive, Unassociated) and search [query],
     * then sorts by [sortOrder] (name or stock count ascending/descending).
     */
    fun filterAndSortMarketplaceListings(
        rows: List<MarketplaceListingRow>,
        filter: MarketplaceListingFilter,
        query: String = "",
        sortOrder: MarketplaceSortOrder = MarketplaceSortOrder.NAME_ASC,
        locale: Locale = Locale.getDefault(),
    ): List<MarketplaceListingRow> {
        val trimmed = query.trim()
        val filtered = rows.filter { row ->
            val statusMatch = when (filter) {
                MarketplaceListingFilter.ALL -> true
                MarketplaceListingFilter.ACTIVE -> row.status == MarketplaceListingStatus.ACTIVE
                MarketplaceListingFilter.INACTIVE -> row.status == MarketplaceListingStatus.INACTIVE
                MarketplaceListingFilter.UNASSOCIATED -> row.status == MarketplaceListingStatus.UNASSOCIATED
            }
            if (!statusMatch) return@filter false
            if (trimmed.isEmpty()) return@filter true
            row.folderName.contains(trimmed, ignoreCase = true) ||
                row.listingId?.toString()?.contains(trimmed) == true
        }
        val stringComparator = LocaleFormatters.stringComparator(locale = locale)
        val nameComparator = Comparator<MarketplaceListingRow> { a, b ->
            val cmp = stringComparator.compare(a.folderName, b.folderName)
            if (cmp != 0) {
                cmp
            } else {
                val idA = a.listingId
                val idB = b.listingId
                when {
                    idA != null && idB != null && idA != idB -> idA.compareTo(idB)
                    else -> a.stableKey.compareTo(b.stableKey)
                }
            }
        }
        return when (sortOrder) {
            MarketplaceSortOrder.NAME_ASC -> filtered.sortedWith(nameComparator)

            MarketplaceSortOrder.STOCK_ASC -> filtered.sortedWith(
                compareBy<MarketplaceListingRow> { it.effectiveStockCount ?: Int.MAX_VALUE }
                    .then(nameComparator),
            )

            MarketplaceSortOrder.STOCK_DESC -> filtered.sortedWith(
                compareByDescending<MarketplaceListingRow> { it.effectiveStockCount ?: Int.MIN_VALUE }
                    .then(nameComparator),
            )
        }
    }
}
