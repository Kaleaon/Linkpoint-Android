package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.viewer.data.InventoryColorLabel
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.InventorySmartCollection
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

/**
 * Returns true when the live inventory filter state matches this decoded Smart Collection
 * selection with no active search query and (on [InventoryTab.RECENT]) an unchanged
 * [recentWindow] compared against [baselineRecentWindow].
 */
fun InventorySmartCollectionSelection.matchesLiveState(
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    sortOrder: InventorySortOrder,
    filterQuery: String = "",
    recentWindow: RecentTimeWindow? = null,
    baselineRecentWindow: RecentTimeWindow? = null,
): Boolean {
    if (filterQuery.isNotBlank()) return false
    if (selectedAssetTypes != this.selectedAssetTypes) return false
    if (this.sortOrder != null && sortOrder != this.sortOrder) return false
    if (this.filterState.tab == InventoryTab.RECENT &&
        baselineRecentWindow != null &&
        recentWindow != baselineRecentWindow
    ) {
        return false
    }
    return filterState.matchesSmartCollectionFilterState(this.filterState)
}

/**
 * Returns true when the live inventory filter state matches this persisted
 * [InventorySmartCollectionFilterSpec]. Short-circuits before decoding when [filterQuery] is
 * non-blank so recomposition while typing stays allocation-light.
 */
fun InventorySmartCollectionFilterSpec.matchesLiveState(
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    sortOrder: InventorySortOrder,
    filterQuery: String = "",
    recentWindow: RecentTimeWindow? = null,
    baselineRecentWindow: RecentTimeWindow? = null,
): Boolean {
    if (filterQuery.isNotBlank()) return false
    return toInventorySelection().matchesLiveState(
        filterState = filterState,
        selectedAssetTypes = selectedAssetTypes,
        sortOrder = sortOrder,
        filterQuery = filterQuery,
        recentWindow = recentWindow,
        baselineRecentWindow = baselineRecentWindow,
    )
}

/**
 * Derives the effective active Smart Collection ID from [candidatePresetId] and live inventory
 * controls. Only [candidatePresetId] can match so duplicate presets with identical filter specs
 * remain deterministically disambiguated.
 */
fun resolveEffectiveActiveSmartCollectionId(
    candidatePresetId: String?,
    presets: List<InventorySmartCollection>,
    filterState: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    sortOrder: InventorySortOrder,
    filterQuery: String = "",
    recentWindow: RecentTimeWindow? = null,
    baselineRecentWindow: RecentTimeWindow? = null,
): String? {
    if (candidatePresetId == null || filterQuery.isNotBlank()) return null
    val candidate = presets.firstOrNull { it.id == candidatePresetId } ?: return null
    return candidate.id.takeIf {
        candidate.filterSpec.matchesLiveState(
            filterState = filterState,
            selectedAssetTypes = selectedAssetTypes,
            sortOrder = sortOrder,
            filterQuery = filterQuery,
            recentWindow = recentWindow,
            baselineRecentWindow = baselineRecentWindow,
        )
    }
}

/**
 * Returns the default [InventorySortOrder] applied on a manual switch to [tab], or `null` when
 * [tab] does not reset the current sort order.
 */
fun defaultInventoryTabSortOrder(tab: InventoryTab): InventorySortOrder? = when (tab) {
    InventoryTab.RECENT -> InventorySortOrder.NEWEST_FIRST
    InventoryTab.ALL, InventoryTab.LIBRARY -> InventorySortOrder.NAME_ASC
    else -> null
}

/**
 * Resolves the next [InventorySortOrder] for an [activeTab] transition. Preserves
 * [currentSortOrder] only for a one-shot preset-triggered tab switch targeting [activeTab];
 * every other tab transition resets to [defaultInventoryTabSortOrder] when defined.
 */
fun resolveTabSwitchSortOrder(
    activeTab: InventoryTab,
    currentSortOrder: InventorySortOrder,
    pendingPresetTabTarget: InventoryTab?,
): InventorySortOrder = if (pendingPresetTabTarget == activeTab) {
    currentSortOrder
} else {
    defaultInventoryTabSortOrder(activeTab) ?: currentSortOrder
}

private fun InventoryFilterState.matchesSmartCollectionFilterState(
    expected: InventoryFilterState,
): Boolean = tab == expected.tab &&
    assetFilter == expected.assetFilter &&
    permissionFilters == expected.permissionFilters &&
    includeTrash == expected.includeTrash &&
    demosOnly == expected.demosOnly &&
    dateFilter.sinceLogoff == expected.dateFilter.sinceLogoff &&
    dateFilter.direction == expected.dateFilter.direction &&
    dateFilter.sanitizedHoursAgo == expected.dateFilter.sanitizedHoursAgo &&
    dateFilter.sanitizedDaysAgo == expected.dateFilter.sanitizedDaysAgo &&
    effectiveLinkFilter == expected.effectiveLinkFilter &&
    emptyFolderVisibility == expected.emptyFolderVisibility &&
    normalizedTagFilter.equals(expected.normalizedTagFilter, ignoreCase = true) &&
    colorLabelFilter == expected.colorLabelFilter
