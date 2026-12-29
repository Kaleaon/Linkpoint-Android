package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollectionFilterSpec

/**
 * Resolved UI filter and sort selection decoded from a persisted [InventorySmartCollectionFilterSpec].
 */
data class InventorySmartCollectionSelection(
    val filterState: InventoryFilterState,
    val selectedAssetTypes: Set<Int>,
    val sortOrder: InventorySortOrder?,
)

/**
 * Converts the active inventory filter and sort controls into a wire-safe
 * [InventorySmartCollectionFilterSpec] for per-account persistence.
 */
fun toSmartCollectionFilterSpec(
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    sortOrder: InventorySortOrder?,
): InventorySmartCollectionFilterSpec = InventorySmartCollectionFilterSpec(
    tab = filterState.tab.name,
    assetFilter = filterState.assetFilter.name,
    selectedAssetTypes = selectedAssetTypes.sorted(),
    permissionFilters = filterState.permissionFilters.map { it.name }.sorted(),
    includeTrash = filterState.includeTrash,
    demosOnly = filterState.demosOnly,
    dateSinceLogoff = filterState.dateFilter.sinceLogoff,
    dateDirection = filterState.dateFilter.direction.name,
    dateHoursAgo = filterState.dateFilter.sanitizedHoursAgo,
    dateDaysAgo = filterState.dateFilter.sanitizedDaysAgo,
    linkFilter = filterState.linkFilter?.name,
    emptyFolderVisibility = filterState.emptyFolderVisibility.name,
    tagFilter = filterState.normalizedTagFilter,
    colorLabelFilter = filterState.colorLabelFilter?.wireKey,
    sortOrder = (sortOrder ?: InventorySortOrder.NAME_ASC).name,
)

/**
 * Maps a persisted [InventorySmartCollectionFilterSpec] back into live [InventoryFilterState],
 * extra asset type IDs, and optional [InventorySortOrder]. Unknown enum names safely fall back
 * to defaults so forward/backward schema drift never crashes inventory browsing.
 */
fun InventorySmartCollectionFilterSpec.toInventorySelection(): InventorySmartCollectionSelection {
    val resolvedTab = InventoryTab.entries.firstOrNull { it.name == tab } ?: InventoryTab.ALL
    val resolvedAssetFilter = InventoryAssetFilter.entries.firstOrNull { it.name == assetFilter } ?: InventoryAssetFilter.ALL
    val resolvedPermissions = permissionFilters
        .mapNotNull { raw -> InventoryPermissionFilter.entries.firstOrNull { it.name == raw } }
        .toSet()
    val resolvedDateDirection = InventoryDateDirection.entries.firstOrNull { it.name == dateDirection }
        ?: InventoryDateDirection.NEWER_THAN
    val resolvedLinkFilter = linkFilter?.let { raw ->
        InventoryLinkFilter.entries.firstOrNull { it.name == raw }
    }
    val resolvedEmptyFolderVisibility = EmptyFolderVisibility.fromPrefValue(emptyFolderVisibility)
    val resolvedTagFilter = tagFilter?.let(InventoryItemTagEntry::normalizeTag)
    val resolvedColorLabel = InventoryColorLabel.fromWireKey(colorLabelFilter)
    val resolvedSortOrder = InventorySortOrder.entries.firstOrNull { it.name == sortOrder }
    return InventorySmartCollectionSelection(
        filterState = InventoryFilterState(
            tab = resolvedTab,
            assetFilter = resolvedAssetFilter,
            permissionFilters = resolvedPermissions,
            includeTrash = includeTrash,
            demosOnly = demosOnly,
            dateFilter = InventoryDateFilter(
                sinceLogoff = dateSinceLogoff,
                direction = resolvedDateDirection,
                hoursAgo = dateHoursAgo.coerceAtLeast(0),
                daysAgo = dateDaysAgo.coerceAtLeast(0),
            ),
            linkFilter = resolvedLinkFilter,
            emptyFolderVisibility = resolvedEmptyFolderVisibility,
            tagFilter = resolvedTagFilter,
            colorLabelFilter = resolvedColorLabel,
        ),
        selectedAssetTypes = selectedAssetTypes.toSet(),
        sortOrder = resolvedSortOrder,
    )
}
