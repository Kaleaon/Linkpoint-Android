package app.linkpoint.viewer.ui

import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PreparedInventoryQuery
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.PriorityQueue
import java.util.UUID

/**
 * Validates full parent ancestry for [path] starting from [InventoryState.rootId].
 * - Returns [path] unchanged when every segment exists and its `parentId` matches the prior segment.
 * - If an ancestor or leaf folder was moved, follows the deepest existing folder reachable from `rootId`.
 * - If folders were deleted or orphaned, truncates safely to the deepest valid ancestor (or empty list).
 */
internal fun InventoryActionLogic.reconcileNavigationPathImpl(
    state: InventoryState,
    path: List<UUID>,
    rootId: UUID? = state.rootId,
): List<UUID> {
    val effectiveRoot = rootId ?: return emptyList()
    if (path.isEmpty()) return emptyList()

    fun isValidChain(chain: List<UUID>): Boolean {
        var expectedParent = effectiveRoot
        val visited = HashSet<UUID>(chain.size)
        for (folderId in chain) {
            if (!visited.add(folderId)) return false
            val folder = state.folders[folderId] ?: return false
            if (folder.parentId != expectedParent) return false
            expectedParent = folderId
        }
        return true
    }

    if (isValidChain(path)) return path

    for (i in path.lastIndex downTo 0) {
        val folderId = path[i]
        if (folderId !in state.folders) continue
        val candidate = state.navigationPathTo(folderId)
        if (candidate.isNotEmpty() && isValidChain(candidate)) {
            return candidate
        }
    }
    return emptyList()
}

/**
 * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryFolder] names
 * (`Collator.SECONDARY`, tie-broken deterministically by folder UUID).
 */
internal fun InventoryActionLogic.folderNameComparatorImpl(
    locale: Locale = Locale.getDefault(),
): Comparator<InventoryFolder> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    return Comparator { a, b ->
        val cmp = nameComparator.compare(a.name, b.name)
        if (cmp != 0) cmp else a.id.compareTo(b.id)
    }
}

/**
 * Allocates a single-sort-pass [Comparator] for [InventoryFolder] entries supporting:
 * - [systemFoldersToTop]: places protected default system folders ([InventoryFolder.isProtectedDefault])
 *   before custom folders.
 * - [alwaysSortFoldersByName]: when `false` and [sortOrder] is [InventorySortOrder.NEWEST_FIRST],
 *   sorts folders within each partition by the newest loaded item `creationDate` in the folder
 *   subtree descending (defaulting empty/unloaded folders to `0`), tie-broken by locale-collated
 *   name ascending and folder UUID ascending.
 */
internal fun InventoryActionLogic.folderComparatorImpl(
    state: InventoryState? = null,
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
    locale: Locale = Locale.getDefault(),
): Comparator<InventoryFolder> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    val sortByNewestDate = !alwaysSortFoldersByName &&
        sortOrder == InventorySortOrder.NEWEST_FIRST &&
        state != null
    val newestDateMemo = if (sortByNewestDate) HashMap<UUID, Int>() else null
    val visiting = if (sortByNewestDate) HashSet<UUID>() else null

    fun newestCreationDate(folderId: UUID): Int {
        val inv = state ?: return 0
        val memo = newestDateMemo ?: return 0
        val active = visiting ?: return 0
        memo[folderId]?.let { return it }
        if (!active.add(folderId)) return 0
        var maxDate = 0
        val directItems = inv.items[folderId]
        if (directItems != null) {
            for (item in directItems) {
                if (item.creationDate > maxDate) {
                    maxDate = item.creationDate
                }
            }
        }
        for (child in inv.children(folderId)) {
            val childMax = newestCreationDate(child.id)
            if (childMax > maxDate) {
                maxDate = childMax
            }
        }
        active.remove(folderId)
        memo[folderId] = maxDate
        return maxDate
    }

    return Comparator { a, b ->
        if (systemFoldersToTop && a.isProtectedDefault != b.isProtectedDefault) {
            return@Comparator if (a.isProtectedDefault) -1 else 1
        }
        if (sortByNewestDate) {
            val byDate = newestCreationDate(b.id).compareTo(newestCreationDate(a.id))
            if (byDate != 0) return@Comparator byDate
        }
        val byName = nameComparator.compare(a.name, b.name)
        if (byName != 0) byName else a.id.compareTo(b.id)
    }
}

/**
 * Allocates a single-sort-pass locale-collated [Comparator] for [InventoryItem] names
 * (`Collator.SECONDARY`, tie-broken deterministically by item UUID).
 */
internal fun InventoryActionLogic.itemNameComparatorImpl(
    locale: Locale = Locale.getDefault(),
    descending: Boolean = false,
): Comparator<InventoryItem> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale, descending = descending)
    return Comparator { a, b ->
        val cmp = nameComparator.compare(a.name, b.name)
        if (cmp != 0) {
            cmp
        } else if (descending) {
            b.id.compareTo(a.id)
        } else {
            a.id.compareTo(b.id)
        }
    }
}

internal fun InventoryActionLogic.newestFirstItemComparator(
    locale: Locale = Locale.getDefault(),
): Comparator<InventoryItem> {
    val nameComparator = LocaleFormatters.stringComparator(locale = locale)
    return Comparator { a, b ->
        val byDate = b.creationDate.compareTo(a.creationDate)
        if (byDate != 0) {
            byDate
        } else {
            val byName = nameComparator.compare(a.name, b.name)
            if (byName != 0) byName else a.id.compareTo(b.id)
        }
    }
}

/** True when the UI is in direct-folder browse mode (ALL or LIBRARY tab, blank query, and no active filters). */
internal fun InventoryActionLogic.isBrowseModeImpl(
    query: String,
    filter: InventoryFilterState,
    selectedAssetTypes: Set<Int> = emptySet(),
): Boolean = (filter.tab == InventoryTab.ALL || filter.tab == InventoryTab.LIBRARY) &&
    query.isBlank() &&
    !filter.hasActiveItemFilter &&
    selectedAssetTypes.isEmpty()

/**
 * Returns a memoized, cycle-safe predicate evaluating whether an [InventoryFolder] should be
 * shown under [emptyFolderVisibility]. Unloaded folders (`folderId !in state.loaded`) are treated
 * as non-empty so background crawl does not hide unindexed folders before fetch completes.
 */
internal fun InventoryActionLogic.createEmptyFolderVisibilityPredicate(
    state: InventoryState,
    emptyFolderVisibility: EmptyFolderVisibility,
): (InventoryFolder) -> Boolean {
    if (emptyFolderVisibility == EmptyFolderVisibility.ALWAYS_SHOW) {
        return { true }
    }
    val memo = HashMap<UUID, Boolean>()
    val visiting = HashSet<UUID>()

    fun hasVisibleContent(folderId: UUID): Boolean {
        memo[folderId]?.let { return it }
        if (!visiting.add(folderId)) return false
        var hitCycle = false
        val result = when {
            folderId !in state.loaded -> true

            folderId in state.sessionPinnedFolderIds -> true

            !state.items[folderId].isNullOrEmpty() -> true

            else -> {
                var found = false
                for (child in state.children(folderId)) {
                    if (emptyFolderVisibility == EmptyFolderVisibility.SHOW_EMPTY_SYSTEM && child.isProtectedDefault) {
                        found = true
                        break
                    }
                    if (child.id in visiting) {
                        hitCycle = true
                        continue
                    }
                    if (hasVisibleContent(child.id)) {
                        found = true
                        break
                    }
                }
                found
            }
        }
        val _ = visiting.remove(folderId)
        if (result || !hitCycle) {
            memo[folderId] = result
        }
        return result
    }

    return { folder ->
        (emptyFolderVisibility == EmptyFolderVisibility.SHOW_EMPTY_SYSTEM && folder.isProtectedDefault) ||
            hasVisibleContent(folder.id)
    }
}

private fun collectMatchingAncestorFolderIds(
    state: InventoryState,
    matchedItems: List<InventoryItem>,
    stopAtRootId: UUID?,
): Set<UUID> {
    if (matchedItems.isEmpty()) return emptySet()
    val result = HashSet<UUID>()
    val visited = HashSet<UUID>()
    for (item in matchedItems) {
        var cursor: UUID? = item.parentId
        visited.clear()
        while (cursor != null && cursor != stopAtRootId && visited.add(cursor)) {
            if (!result.add(cursor)) {
                break
            }
            cursor = state.folders[cursor]?.parentId
        }
    }
    return result
}

private fun InventoryActionLogic.retainFilteredFolders(
    state: InventoryState,
    matchedItems: List<InventoryItem>,
    isLibrary: Boolean,
    includeTrash: Boolean,
    sortOrder: InventorySortOrder,
    systemFoldersToTop: Boolean,
    alwaysSortFoldersByName: Boolean,
    locale: Locale,
    filter: InventoryFilterState? = null,
    trimmedQuery: String = "",
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): List<InventoryFolder> {
    val rootId = if (isLibrary) state.libraryRootId else state.rootId
    val trashId = if (isLibrary || includeTrash) null else state.trashFolderId()
    val matchingFolderIds = HashSet<UUID>()
    if (matchedItems.isNotEmpty()) {
        val _ = matchingFolderIds.addAll(
            collectMatchingAncestorFolderIds(
                state = state,
                matchedItems = matchedItems,
                stopAtRootId = rootId,
            ),
        )
    }
    if (filter != null && filter.hasActiveTagOrColorFilter && itemTags.isNotEmpty()) {
        for (folder in state.folders.values) {
            if (folder.id == rootId) continue
            if (!matchesFolderTagAndColorFilters(folder.id, filter, itemTags)) continue
            if (trimmedQuery.isNotEmpty() && !folder.name.contains(trimmedQuery, ignoreCase = true)) continue
            val _ = matchingFolderIds.add(folder.id)
        }
    }
    if (matchingFolderIds.isEmpty()) return emptyList()
    val retained = ArrayList<InventoryFolder>(matchingFolderIds.size)
    for (folderId in matchingFolderIds) {
        val folder = state.folders[folderId] ?: continue
        if (folder.id == rootId) continue
        val folderInLibrary = state.isLibraryFolder(folder.id)
        if (folderInLibrary != isLibrary) continue
        if (trashId != null && (folder.id == trashId || state.isInSubtree(folder.id, trashId))) {
            continue
        }
        val _ = retained.add(folder)
    }
    if (retained.size > 1) {
        retained.sortWith(
            folderComparator(
                state = state,
                sortOrder = sortOrder,
                systemFoldersToTop = systemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
                locale = locale,
            ),
        )
    }
    return retained
}

private fun InventoryActionLogic.retainFilteredInboxFolders(
    state: InventoryState,
    inboxId: UUID,
    sortOrder: InventorySortOrder,
    systemFoldersToTop: Boolean,
    alwaysSortFoldersByName: Boolean,
    locale: Locale,
    filter: InventoryFilterState,
    trimmedQuery: String = "",
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
    itemMatches: (InventoryItem) -> Boolean,
): List<InventoryFolder> {
    val direct = directChildren(
        state = state,
        folderId = inboxId,
        locale = locale,
        sortOrder = sortOrder,
        systemFoldersToTop = systemFoldersToTop,
        alwaysSortFoldersByName = alwaysSortFoldersByName,
        emptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
    )
    if (direct.isEmpty()) return emptyList()
    val checkFolderTags = filter.hasActiveTagOrColorFilter && itemTags.isNotEmpty()
    val memo = HashMap<UUID, Boolean>()
    val visiting = HashSet<UUID>()

    fun matchesDirectFolderTagAndQuery(folder: InventoryFolder): Boolean {
        if (!checkFolderTags) return false
        if (!matchesFolderTagAndColorFilters(folder.id, filter, itemTags)) return false
        if (trimmedQuery.isNotEmpty() && !folder.name.contains(trimmedQuery, ignoreCase = true)) return false
        return true
    }

    fun hasMatchingEntryInSubtree(folder: InventoryFolder): Boolean {
        memo[folder.id]?.let { return it }
        if (!visiting.add(folder.id)) return false
        var hitCycle = false
        var found = matchesDirectFolderTagAndQuery(folder)
        if (!found) {
            val directItems = state.items[folder.id]
            found = directItems != null && directItems.any(itemMatches)
        }
        if (!found) {
            for (child in state.children(folder.id)) {
                if (child.id in visiting) {
                    hitCycle = true
                    continue
                }
                if (hasMatchingEntryInSubtree(child)) {
                    found = true
                    break
                }
            }
        }
        val _ = visiting.remove(folder.id)
        if (found || !hitCycle) {
            memo[folder.id] = found
        }
        return found
    }

    return direct.filter { folder -> hasMatchingEntryInSubtree(folder) }
}

/**
 * Returns direct child folders of [folderId] filtered by [emptyFolderVisibility] and sorted
 * according to [sortOrder], [systemFoldersToTop], [alwaysSortFoldersByName], and [locale] using
 * [state]'s incremental parent-to-children index (O(K log K) for K direct children instead of O(F)).
 */
internal fun InventoryActionLogic.directChildrenImpl(
    state: InventoryState,
    folderId: UUID,
    locale: Locale = Locale.getDefault(),
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
    emptyFolderVisibility: EmptyFolderVisibility = EmptyFolderVisibility.ALWAYS_SHOW,
): List<InventoryFolder> {
    val indexed = state.children(folderId)
    if (indexed.isEmpty()) return indexed
    val filtered = if (emptyFolderVisibility == EmptyFolderVisibility.ALWAYS_SHOW) {
        indexed
    } else {
        val predicate = createEmptyFolderVisibilityPredicate(state, emptyFolderVisibility)
        indexed.filter(predicate)
    }
    if (filtered.size <= 1) return filtered
    return ArrayList(filtered).apply {
        sortWith(
            folderComparator(
                state = state,
                sortOrder = sortOrder,
                systemFoldersToTop = systemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
                locale = locale,
            ),
        )
    }
}

/** Sorts [items] using per-pass locale collation (`Collator.SECONDARY`). */
internal fun InventoryActionLogic.sortItemsByOrderImpl(
    items: List<InventoryItem>,
    sortOrder: InventorySortOrder,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> = when (sortOrder) {
    InventorySortOrder.NAME_ASC -> items.sortedWith(itemNameComparator(locale = locale))
    InventorySortOrder.NEWEST_FIRST -> items.sortedWith(newestFirstItemComparator(locale = locale))
}

/** Coalescing delay for off-main-thread inventory queries during typing or background crawling. */
internal fun InventoryActionLogic.queryCoalescingDelayMsImpl(
    queryChanged: Boolean,
    isCrawling: Boolean,
    hasPreviousResult: Boolean,
): Long = when {
    queryChanged && hasPreviousResult -> 75L
    isCrawling && hasPreviousResult -> 100L
    else -> 0L
}

/**
 * Resolves the bounded quick-recents strip off the main thread on [dispatcher]
 * (defaults to [Dispatchers.Default]) with optional crawl coalescing delay.
 */
internal suspend fun InventoryActionLogic.resolveQuickRecentItemsOffMainThreadImpl(
    state: InventoryState,
    minCreationDateSec: Int,
    limit: Int = DEFAULT_QUICK_RECENTS_LIMIT,
    isCrawling: Boolean = false,
    hasPreviousResult: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
): List<InventoryItem> {
    val debounceMs = queryCoalescingDelayMs(
        queryChanged = false,
        isCrawling = isCrawling,
        hasPreviousResult = hasPreviousResult,
    )
    if (debounceMs > 0L) {
        delay(debounceMs)
    }
    return withContext(dispatcher) {
        state.recentItems(
            minCreationDateSec = minCreationDateSec,
            sortOrder = InventorySortOrder.NEWEST_FIRST,
            limit = limit,
        )
    }
}

/** Runs [resolveVisibleEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
internal suspend fun InventoryActionLogic.resolveVisibleEntriesOffMainThreadImpl(
    state: InventoryState,
    currentFolderId: UUID,
    query: String,
    filter: InventoryFilterState,
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    selectedAssetTypes: Set<Int> = emptySet(),
    minCreationDateSec: Int = 0,
    sortOrder: InventorySortOrder? = null,
    knownNames: Map<UUID, String> = emptyMap(),
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): InventoryVisibleEntries = withContext(dispatcher) {
    resolveVisibleEntries(
        state = state,
        currentFolderId = currentFolderId,
        query = query,
        filter = filter,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        selectedAssetTypes = selectedAssetTypes,
        minCreationDateSec = minCreationDateSec,
        sortOrder = sortOrder,
        knownNames = knownNames,
        locale = locale,
        nowEpochSec = nowEpochSec,
        lastLogoffEpochSec = lastLogoffEpochSec,
        loginEpochSec = loginEpochSec,
        systemFoldersToTop = systemFoldersToTop,
        alwaysSortFoldersByName = alwaysSortFoldersByName,
        itemTags = itemTags,
    )
}

/**
 * Counts known Library folders (the Library root and its descendants present in [InventoryState.folders])
 * whose contents have not yet been loaded. Returns `0` when the grid provides no Library tree.
 */
internal fun InventoryActionLogic.unloadedLibraryFolderCountImpl(state: InventoryState): Int = state.unloadedLibraryFolderCount

/**
 * Returns `true` when no background inventory folder crawl is actively running and every known
 * personal and Library folder in [state] has been loaded.
 */
internal fun InventoryActionLogic.isFullCrawlCompleteImpl(
    state: InventoryState,
    crawlProgress: InventoryCrawlProgress = InventoryCrawlProgress(),
): Boolean = !crawlProgress.isCrawling &&
    state.unloadedFolderCount == 0 &&
    unloadedLibraryFolderCount(state) == 0

/**
 * Projects loaded inventory items matching [assetType], deduplicated by [InventoryItem.id]
 * and sorted by locale collation without flattening [items].
 */
internal fun InventoryActionLogic.projectItemsByAssetTypeImpl(
    items: Map<UUID, List<InventoryItem>>,
    assetType: Int,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> {
    if (items.isEmpty()) return emptyList()
    val seen = HashSet<UUID>()
    val matches = ArrayList<InventoryItem>()
    for (folderItems in items.values) {
        for (item in folderItems) {
            if (item.assetType == assetType && seen.add(item.id)) {
                val _ = matches.add(item)
            }
        }
    }
    if (matches.size > 1) {
        matches.sortWith(itemNameComparator(locale = locale))
    }
    return matches
}

/** Runs [projectItemsByAssetType] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
internal suspend fun InventoryActionLogic.projectItemsByAssetTypeOffMainThreadImpl(
    items: Map<UUID, List<InventoryItem>>,
    assetType: Int,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> = withContext(dispatcher) {
    projectItemsByAssetType(items = items, assetType = assetType, locale = locale)
}

/**
 * Selects up to [limit] inventory items ordered first by [itemNameComparator]
 * using a bounded max-heap of size [limit], avoiding full-inventory flattening and sorting.
 */
internal fun InventoryActionLogic.selectTopAttachableItemsImpl(
    items: Map<UUID, List<InventoryItem>>,
    limit: Int = 100,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> {
    if (limit <= 0 || items.isEmpty()) return emptyList()
    val itemComparator = itemNameComparator(locale = locale)
    val heap = PriorityQueue(limit, itemComparator.reversed())
    var heapSize = 0
    var worst: InventoryItem? = null
    for (folderItems in items.values) {
        val folderSize = folderItems.size
        for (i in 0 until folderSize) {
            val item = folderItems[i]
            if (heapSize < limit) {
                val _ = heap.add(item)
                heapSize++
                if (heapSize == limit) {
                    worst = heap.peek()
                }
            } else {
                val currentWorst = worst ?: continue
                if (itemComparator.compare(item, currentWorst) < 0) {
                    val _ = heap.poll()
                    val _ = heap.add(item)
                    worst = heap.peek()
                }
            }
        }
    }
    if (heapSize == 0) return emptyList()
    val result = ArrayList<InventoryItem>(heapSize)
    val _ = result.addAll(heap)
    if (result.size > 1) {
        result.sortWith(itemComparator)
    }
    return result
}

/** Runs [selectTopAttachableItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
internal suspend fun InventoryActionLogic.selectTopAttachableItemsOffMainThreadImpl(
    items: Map<UUID, List<InventoryItem>>,
    limit: Int = 100,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> = withContext(dispatcher) {
    selectTopAttachableItems(items = items, limit = limit, locale = locale)
}

/**
 * Resolves the target system folder UUID to eagerly fetch for [tab] (`INBOX` -> Received Items,
 * `WORN` -> Current Outfit, `MARKETPLACE` -> Marketplace Listings), or `null` for tabs without
 * a dedicated eager-load folder.
 */
internal fun InventoryActionLogic.eagerLoadTargetFolderIdImpl(
    state: InventoryState,
    tab: InventoryTab,
): UUID? = when (tab) {
    InventoryTab.INBOX -> state.receivedItemsFolderId()
    InventoryTab.WORN -> state.currentOutfitFolderId()
    InventoryTab.MARKETPLACE -> state.marketplaceListingsFolderId()
    else -> null
}

/**
 * Resolves the active folder target, safety guards, toolbar/outfit capabilities, and refresh
 * targets for [tab] without relying on the `ALL` tab navigation stack when another tab is active.
 */
internal fun InventoryActionLogic.resolveTabFolderContextImpl(
    state: InventoryState,
    tab: InventoryTab,
    allTabFolderId: UUID?,
    visible: InventoryVisibleEntries,
): InventoryTabFolderContext {
    val actionFolderId: UUID? = when (tab) {
        InventoryTab.ALL -> allTabFolderId
        InventoryTab.INBOX -> state.receivedItemsFolderId()
        InventoryTab.WORN -> state.currentOutfitFolderId()
        InventoryTab.MARKETPLACE -> state.marketplaceListingsFolderId()
        InventoryTab.RECENT -> null
        InventoryTab.LIBRARY -> allTabFolderId?.takeIf { state.libraryRootId != null && state.isLibraryFolder(it) }
    }
    val actionFolder = actionFolderId?.let { state.folders[it] }
    val isLibraryContext = tab == InventoryTab.LIBRARY || (actionFolderId != null && state.isLibraryFolder(actionFolderId))
    val trashId = state.trashFolderId()
    val lostAndFoundId = state.lostAndFoundFolderId()
    val isTrashRoot =
        !isLibraryContext &&
            actionFolderId != null &&
            (actionFolder?.typeDefault == 14 || (trashId != null && actionFolderId == trashId))
    val isLostAndFoundRoot =
        !isLibraryContext &&
            actionFolderId != null &&
            (actionFolder?.typeDefault == FOLDER_TYPE_LOST_AND_FOUND || (lostAndFoundId != null && actionFolderId == lostAndFoundId))
    val isInTrashSubtree =
        !isLibraryContext &&
            actionFolderId != null &&
            (isTrashRoot || (trashId != null && state.isInSubtree(actionFolderId, trashId)))
    val isInCurrentOutfitSubtree =
        !isLibraryContext &&
            actionFolderId != null &&
            state.isCurrentOutfitFolder(actionFolderId)
    val isDirectFolderView = actionFolderId != null && !visible.isGlobalSearch && !visible.isRecentView
    val canEmptyTrash = !isLibraryContext && isDirectFolderView && isTrashRoot
    val trashDescendantCount = if (canEmptyTrash) state.trashDescendantCount() else 0
    val canEmptyLostAndFound = !isLibraryContext && isDirectFolderView && isLostAndFoundRoot
    val canCreateInFolder = !isLibraryContext && isDirectFolderView && !isInTrashSubtree && !isInCurrentOutfitSubtree
    val canWearFolderOutfit = isDirectFolderView && !isInTrashSubtree && !isInCurrentOutfitSubtree
    val firstUnloadedPersonalFolderId = state.firstUnloadedPersonalFolderId()
    val firstUnloadedLibraryFolderId = state.firstUnloadedLibraryFolderId()
    val manualRefreshFolderId: UUID? = when (tab) {
        InventoryTab.ALL,
        InventoryTab.INBOX,
        InventoryTab.WORN,
        InventoryTab.MARKETPLACE,
        InventoryTab.LIBRARY,
        -> actionFolderId

        InventoryTab.RECENT -> firstUnloadedPersonalFolderId ?: state.rootId
    }
    val unloadedRefreshFolderId: UUID? = when {
        tab == InventoryTab.LIBRARY -> when {
            actionFolderId != null && actionFolderId !in state.loaded -> actionFolderId
            else -> firstUnloadedLibraryFolderId ?: actionFolderId ?: state.libraryRootId
        }

        tab != InventoryTab.RECENT && actionFolderId != null && actionFolderId !in state.loaded -> actionFolderId

        else -> firstUnloadedPersonalFolderId ?: actionFolderId ?: state.rootId
    }
    val isLibraryTab = tab == InventoryTab.LIBRARY
    val unloadedRefreshCount = if (isLibraryTab) {
        state.unloadedLibraryFolderCount
    } else {
        state.unloadedFolderCount
    }
    val prioritizedActionFolderId = actionFolderId?.takeIf { id ->
        id !in state.loaded &&
            id in state.folders &&
            (if (isLibraryTab) state.isLibraryFolder(id) else !state.isLibraryFolder(id))
    }
    val unloadedRefreshFolderIds: List<UUID> = if (unloadedRefreshCount <= 0) {
        emptyList()
    } else {
        LazyUnloadedFolderIdList(unloadedRefreshCount) {
            buildList(unloadedRefreshCount) {
                if (prioritizedActionFolderId != null) {
                    add(prioritizedActionFolderId)
                }
                for (id in state.folders.keys) {
                    if (id == prioritizedActionFolderId || id in state.loaded) continue
                    val inPartition = if (isLibraryTab) state.isLibraryFolder(id) else !state.isLibraryFolder(id)
                    if (inPartition) {
                        add(id)
                    }
                }
            }
        }
    }
    return InventoryTabFolderContext(
        actionFolderId = actionFolderId,
        actionFolder = actionFolder,
        isTrashRoot = isTrashRoot,
        isLostAndFoundRoot = isLostAndFoundRoot,
        isInTrashSubtree = isInTrashSubtree,
        isInCurrentOutfitSubtree = isInCurrentOutfitSubtree,
        canEmptyTrash = canEmptyTrash,
        trashDescendantCount = trashDescendantCount,
        canEmptyLostAndFound = canEmptyLostAndFound,
        canCreateInFolder = canCreateInFolder,
        canWearFolderOutfit = canWearFolderOutfit,
        manualRefreshFolderId = manualRefreshFolderId,
        unloadedRefreshFolderId = unloadedRefreshFolderId,
        unloadedRefreshFolderIds = unloadedRefreshFolderIds,
    )
}

private class LazyUnloadedFolderIdList(
    override val size: Int,
    private val provider: () -> List<UUID>,
) : AbstractList<UUID>() {
    private val delegate: List<UUID> by lazy(LazyThreadSafetyMode.PUBLICATION, provider)

    override fun get(index: Int): UUID = delegate[index]
}

/**
 * Resolves visible folders and items:
 * - When [viewMode] is [InventoryViewMode.RECENT], shows loaded non-trashed items matching
 *   [minCreationDateSec], [selectedAssetTypes] (or [assetFilter]), and optional [query], sorted by [sortOrder].
 * - When [viewMode] is [InventoryViewMode.ALL] and [query] is blank, shows the direct children
 *   (unless type filters are active) and filtered/sorted items of [currentFolderId].
 * - When [viewMode] is [InventoryViewMode.ALL] and [query] is non-blank, searches across ALL
 *   loaded folders (unless type filters are active) and items in [state], excluding Trash by
 *   default unless [includeTrash] is true.
 */
internal fun InventoryActionLogic.resolveVisibleEntriesImpl(
    state: InventoryState,
    currentFolderId: UUID,
    query: String,
    viewMode: InventoryViewMode = InventoryViewMode.ALL,
    selectedAssetTypes: Set<Int> = emptySet(),
    minCreationDateSec: Int = 0,
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    assetFilter: InventoryAssetFilter? = null,
    includeTrash: Boolean = false,
    knownNames: Map<UUID, String> = emptyMap(),
    locale: Locale = Locale.getDefault(),
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
): InventoryVisibleEntries {
    val trimmed = query.trim()
    val unloadedCount = state.unloadedFolderCount
    val effectiveAssetTypes = if (selectedAssetTypes.isNotEmpty()) {
        selectedAssetTypes
    } else {
        assetFilter?.assetTypes.orEmpty()
    }
    if (viewMode == InventoryViewMode.RECENT) {
        return InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = emptyList(),
            items = sortItemsByOrder(
                state.recentItems(
                    minCreationDateSec = minCreationDateSec,
                    assetTypes = effectiveAssetTypes,
                    query = trimmed,
                    sortOrder = sortOrder,
                    knownNames = knownNames,
                ),
                sortOrder = sortOrder,
                locale = locale,
            ),
            isRecentView = true,
            unloadedFolderCount = unloadedCount,
        )
    }
    return if (trimmed.isEmpty()) {
        InventoryVisibleEntries(
            isGlobalSearch = false,
            folders = if (effectiveAssetTypes.isEmpty()) {
                directChildren(
                    state = state,
                    folderId = currentFolderId,
                    locale = locale,
                    sortOrder = sortOrder,
                    systemFoldersToTop = systemFoldersToTop,
                    alwaysSortFoldersByName = alwaysSortFoldersByName,
                )
            } else {
                emptyList()
            },
            items = sortItemsByOrder(
                state.filterAndSortItems(
                    source = state.items[currentFolderId].orEmpty(),
                    assetTypes = effectiveAssetTypes,
                    sortOrder = sortOrder,
                ),
                sortOrder = sortOrder,
                locale = locale,
            ),
            isRecentView = false,
            unloadedFolderCount = unloadedCount,
        )
    } else {
        InventoryVisibleEntries(
            isGlobalSearch = true,
            folders = if (effectiveAssetTypes.isEmpty()) {
                state.searchFolders(trimmed, includeTrash = includeTrash)
                    .sortedWith(
                        folderComparator(
                            state = state,
                            sortOrder = sortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                            locale = locale,
                        ),
                    )
            } else {
                emptyList()
            },
            items = sortItemsByOrder(
                state.searchItems(
                    query = trimmed,
                    assetTypes = effectiveAssetTypes.ifEmpty { null },
                    includeTrash = includeTrash,
                    sortOrder = sortOrder,
                    knownNames = knownNames,
                ),
                sortOrder = sortOrder,
                locale = locale,
            ),
            isRecentView = false,
            unloadedFolderCount = unloadedCount,
        )
    }
}

/**
 * Resolves visible folders and items for the active [InventoryTab], search [query], and
 * asset-type / permission [filter] chips, aligned with Official Viewer `llinventoryfilter.cpp`.
 */
internal fun InventoryActionLogic.resolveVisibleEntriesImpl(
    state: InventoryState,
    currentFolderId: UUID,
    query: String,
    filter: InventoryFilterState,
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    selectedAssetTypes: Set<Int> = emptySet(),
    minCreationDateSec: Int = 0,
    sortOrder: InventorySortOrder? = null,
    knownNames: Map<UUID, String> = emptyMap(),
    locale: Locale = Locale.getDefault(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): InventoryVisibleEntries = resolveVisibleEntriesInternal(
    state = state,
    currentFolderId = currentFolderId,
    query = query,
    filter = filter,
    wornWearables = wornWearables,
    wornAttachmentIds = wornAttachmentIds,
    selectedAssetTypes = selectedAssetTypes,
    minCreationDateSec = minCreationDateSec,
    sortOrder = sortOrder,
    knownNames = knownNames,
    onSort = null,
    locale = locale,
    nowEpochSec = nowEpochSec,
    lastLogoffEpochSec = lastLogoffEpochSec,
    loginEpochSec = loginEpochSec,
    systemFoldersToTop = systemFoldersToTop,
    alwaysSortFoldersByName = alwaysSortFoldersByName,
    itemTags = itemTags,
)

internal fun InventoryActionLogic.resolveVisibleEntriesInternalImpl(
    state: InventoryState,
    currentFolderId: UUID,
    query: String,
    filter: InventoryFilterState,
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    selectedAssetTypes: Set<Int> = emptySet(),
    minCreationDateSec: Int = 0,
    sortOrder: InventorySortOrder? = null,
    knownNames: Map<UUID, String> = emptyMap(),
    onSort: ((Int) -> Unit)? = null,
    locale: Locale = Locale.getDefault(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): InventoryVisibleEntries {
    val preparedQuery = PreparedInventoryQuery.from(query)
    val trimmed = preparedQuery.trimmed
    val unloadedCount = state.unloadedFolderCount
    val hasExtraTypeFilter = selectedAssetTypes.isNotEmpty()
    val hasAnyItemFilter = filter.hasActiveItemFilter || hasExtraTypeFilter
    val activeFolderSortOrder = sortOrder ?: InventorySortOrder.NAME_ASC

    fun List<InventoryItem>.sortedByOrder(defaultOrder: InventorySortOrder): List<InventoryItem> {
        onSort?.invoke(size)
        return sortItemsByOrder(this, sortOrder ?: defaultOrder, locale = locale)
    }

    return when (filter.tab) {
        InventoryTab.ALL -> {
            if (preparedQuery.isEmpty && !hasAnyItemFilter) {
                InventoryVisibleEntries(
                    isGlobalSearch = false,
                    folders = directChildren(
                        state = state,
                        folderId = currentFolderId,
                        locale = locale,
                        sortOrder = activeFolderSortOrder,
                        systemFoldersToTop = systemFoldersToTop,
                        alwaysSortFoldersByName = alwaysSortFoldersByName,
                        emptyFolderVisibility = filter.emptyFolderVisibility,
                    ),
                    items = state.items[currentFolderId].orEmpty().sortedByOrder(InventorySortOrder.NAME_ASC),
                    isRecentView = false,
                    unloadedFolderCount = unloadedCount,
                )
            } else {
                val hasNonDemoItemFilter =
                    filter.assetFilter != InventoryAssetFilter.ALL ||
                        selectedAssetTypes.isNotEmpty() ||
                        filter.permissionFilters.isNotEmpty() ||
                        filter.dateFilter.isActive ||
                        filter.hasActiveLinkFilter ||
                        filter.hasActiveTagOrColorFilter
                val activeSortOrder = sortOrder ?: InventorySortOrder.NAME_ASC
                val matchedItems =
                    if (preparedQuery.isNotEmpty) {
                        val effectiveTypes = combinedAssetTypes(filter.assetFilter, selectedAssetTypes)
                        if (effectiveTypes != null && effectiveTypes.isEmpty()) {
                            emptyList()
                        } else {
                            val searched = state.searchItems(
                                preparedQuery = preparedQuery,
                                assetTypes = effectiveTypes,
                                includeTrash = filter.includeTrash,
                                sortOrder = activeSortOrder,
                                knownNames = knownNames,
                                scope = filter.searchScope,
                            )
                            val filteredSearched = if (
                                filter.permissionFilters.isEmpty() &&
                                !filter.demosOnly &&
                                !filter.dateFilter.isActive &&
                                filter.effectiveLinkFilter == InventoryLinkFilter.SHOW_LINKS &&
                                !filter.hasActiveTagOrColorFilter
                            ) {
                                searched
                            } else {
                                searched.filter { item ->
                                    if (!filter.effectiveLinkFilter.matches(item.isLink)) {
                                        return@filter false
                                    }
                                    val resolved = state.resolveItem(item)
                                    matchesTagAndColorFilters(item.id, resolved.id, filter, itemTags) &&
                                        matchesPermissionFilters(resolved, filter.permissionFilters) &&
                                        (!filter.demosOnly || matchesDemoFilter(state, item, resolved)) &&
                                        (
                                            !filter.dateFilter.isActive ||
                                                filter.dateFilter.matches(
                                                    creationDateSec = resolved.creationDate,
                                                    nowEpochSec = nowEpochSec,
                                                    lastLogoffEpochSec = lastLogoffEpochSec,
                                                    loginEpochSec = loginEpochSec,
                                                )
                                            )
                                }
                            }
                            sortItemsByOrder(filteredSearched, activeSortOrder, locale = locale)
                        }
                    } else {
                        state
                            .allLoadedItems(excludeTrash = !filter.includeTrash)
                            .filter {
                                matchesFilters(
                                    state = state,
                                    item = it,
                                    preparedQuery = preparedQuery,
                                    filter = filter,
                                    selectedAssetTypes = selectedAssetTypes,
                                    knownNames = knownNames,
                                    nowEpochSec = nowEpochSec,
                                    lastLogoffEpochSec = lastLogoffEpochSec,
                                    loginEpochSec = loginEpochSec,
                                    itemTags = itemTags,
                                )
                            }
                            .sortedByOrder(InventorySortOrder.NAME_ASC)
                    }
                val matchedFolders =
                    if (filter.demosOnly && !hasNonDemoItemFilter) {
                        val demoFolders = collectDemoFolders(
                            state = state,
                            trimmedQuery = trimmed,
                            includeTrash = filter.includeTrash,
                            locale = locale,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                        )
                        if (filter.emptyFolderVisibility == EmptyFolderVisibility.ALWAYS_SHOW) {
                            demoFolders
                        } else {
                            val predicate = createEmptyFolderVisibilityPredicate(state, filter.emptyFolderVisibility)
                            demoFolders.filter(predicate)
                        }
                    } else if (preparedQuery.isNotEmpty && !hasAnyItemFilter) {
                        val predicate = createEmptyFolderVisibilityPredicate(state, filter.emptyFolderVisibility)
                        state.searchFolders(trimmed, includeTrash = filter.includeTrash, scope = filter.searchScope)
                            .filter(predicate)
                            .sortedWith(
                                folderComparator(
                                    state = state,
                                    sortOrder = activeFolderSortOrder,
                                    systemFoldersToTop = systemFoldersToTop,
                                    alwaysSortFoldersByName = alwaysSortFoldersByName,
                                    locale = locale,
                                ),
                            )
                    } else {
                        retainFilteredFolders(
                            state = state,
                            matchedItems = matchedItems,
                            isLibrary = false,
                            includeTrash = filter.includeTrash,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                            locale = locale,
                            filter = filter,
                            trimmedQuery = trimmed,
                            itemTags = itemTags,
                        )
                    }
                InventoryVisibleEntries(
                    isGlobalSearch = true,
                    folders = matchedFolders,
                    items = matchedItems,
                    isRecentView = false,
                    unloadedFolderCount = unloadedCount,
                )
            }
        }

        InventoryTab.RECENT -> {
            val recentItems =
                state
                    .allLoadedItems(excludeTrash = !filter.includeTrash)
                    .filter {
                        (minCreationDateSec <= 0 || it.creationDate >= minCreationDateSec) &&
                            matchesFilters(
                                state = state,
                                item = it,
                                preparedQuery = preparedQuery,
                                filter = filter,
                                selectedAssetTypes = selectedAssetTypes,
                                knownNames = knownNames,
                                nowEpochSec = nowEpochSec,
                                lastLogoffEpochSec = lastLogoffEpochSec,
                                loginEpochSec = loginEpochSec,
                                itemTags = itemTags,
                            )
                    }
                    .sortedByOrder(InventorySortOrder.NEWEST_FIRST)
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = emptyList(),
                items = recentItems,
                isRecentView = true,
                unloadedFolderCount = unloadedCount,
            )
        }

        InventoryTab.WORN -> {
            val seen = LinkedHashSet<UUID>()
            val wornList = ArrayList<InventoryItem>()
            // 1. Active wearables from ViewerSession.wornWearables
            for (entries in wornWearables.values) {
                for (entry in entries) {
                    val found = state.findItem(entry.itemId)?.let { state.resolveItem(it) }
                    if (found != null && seen.add(found.id)) {
                        wornList.add(found)
                    }
                }
            }
            // 2. Live attached items from ViewerSession.wornAttachmentIds
            for (attachmentId in wornAttachmentIds) {
                val found = state.findItem(attachmentId)?.let { state.resolveItem(it) }
                if (found != null && seen.add(found.id)) {
                    wornList.add(found)
                }
            }
            // 3. Current Outfit Folder (FT_CURRENT_OUTFIT = 46) items & resolved links
            val cofId = state.currentOutfitFolderId()
            if (cofId != null) {
                for (raw in state.items[cofId].orEmpty()) {
                    if (state.effectiveAssetType(raw) == ASSET_LINK_FOLDER) continue
                    val resolved = state.resolveItem(raw)
                    if (seen.add(resolved.id)) {
                        wornList.add(resolved)
                    }
                }
            }
            val filteredWorn =
                wornList
                    .filter {
                        matchesFilters(
                            state = state,
                            item = it,
                            preparedQuery = preparedQuery,
                            filter = filter,
                            selectedAssetTypes = selectedAssetTypes,
                            knownNames = knownNames,
                            nowEpochSec = nowEpochSec,
                            lastLogoffEpochSec = lastLogoffEpochSec,
                            loginEpochSec = loginEpochSec,
                            itemTags = itemTags,
                        )
                    }
                    .sortedByOrder(InventorySortOrder.NAME_ASC)
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = emptyList(),
                items = filteredWorn,
                isRecentView = false,
                unloadedFolderCount = unloadedCount,
            )
        }

        InventoryTab.INBOX -> {
            val inboxId = state.receivedItemsFolderId()
            if (inboxId == null) {
                InventoryVisibleEntries(
                    isGlobalSearch = false,
                    folders = emptyList(),
                    items = emptyList(),
                    isRecentView = false,
                    unloadedFolderCount = unloadedCount,
                )
            } else {
                val hasNonDemoItemFilter =
                    filter.assetFilter != InventoryAssetFilter.ALL ||
                        selectedAssetTypes.isNotEmpty() ||
                        filter.permissionFilters.isNotEmpty() ||
                        filter.dateFilter.isActive ||
                        filter.hasActiveLinkFilter ||
                        filter.hasActiveTagOrColorFilter
                val inboxFolders =
                    if (!hasNonDemoItemFilter) {
                        directChildren(
                            state = state,
                            folderId = inboxId,
                            locale = locale,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                            emptyFolderVisibility = filter.emptyFolderVisibility,
                        ).filter { f ->
                            val matchesFolderQuery =
                                if (trimmed.isEmpty()) {
                                    true
                                } else {
                                    when (filter.searchScope) {
                                        InventorySearchScope.ALL ->
                                            f.name.contains(trimmed, ignoreCase = true) ||
                                                (preparedQuery.canMatchUuid && preparedQuery.matchesUuid(f.id))

                                        InventorySearchScope.NAME -> f.name.contains(trimmed, ignoreCase = true)

                                        InventorySearchScope.UUID ->
                                            preparedQuery.canMatchUuid && preparedQuery.matchesUuid(f.id)

                                        InventorySearchScope.DESCRIPTION,
                                        InventorySearchScope.CREATOR,
                                        -> false
                                    }
                                }
                            matchesFolderQuery && (!filter.demosOnly || isDemoFolder(f))
                        }
                    } else {
                        retainFilteredInboxFolders(
                            state = state,
                            inboxId = inboxId,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                            locale = locale,
                            filter = filter,
                            trimmedQuery = trimmed,
                            itemTags = itemTags,
                        ) { item ->
                            matchesFilters(
                                state = state,
                                item = item,
                                preparedQuery = preparedQuery,
                                filter = filter,
                                selectedAssetTypes = selectedAssetTypes,
                                knownNames = knownNames,
                                nowEpochSec = nowEpochSec,
                                lastLogoffEpochSec = lastLogoffEpochSec,
                                loginEpochSec = loginEpochSec,
                                itemTags = itemTags,
                            )
                        }
                    }
                val inboxItems =
                    state.items[inboxId]
                        .orEmpty()
                        .filter {
                            matchesFilters(
                                state = state,
                                item = it,
                                preparedQuery = preparedQuery,
                                filter = filter,
                                selectedAssetTypes = selectedAssetTypes,
                                knownNames = knownNames,
                                nowEpochSec = nowEpochSec,
                                lastLogoffEpochSec = lastLogoffEpochSec,
                                loginEpochSec = loginEpochSec,
                                itemTags = itemTags,
                            )
                        }
                        .sortedByOrder(InventorySortOrder.NEWEST_FIRST)
                InventoryVisibleEntries(
                    isGlobalSearch = false,
                    folders = inboxFolders,
                    items = inboxItems,
                    isRecentView = false,
                    unloadedFolderCount = unloadedCount,
                )
            }
        }

        InventoryTab.MARKETPLACE -> MarketplaceListingsLogic.visibleMarketplaceEntries(state, trimmed, unloadedCount, locale) {
            matchesFilters(
                state = state,
                item = it,
                preparedQuery = preparedQuery,
                filter = filter,
                selectedAssetTypes = selectedAssetTypes,
                knownNames = knownNames,
                nowEpochSec = nowEpochSec,
                lastLogoffEpochSec = lastLogoffEpochSec,
                loginEpochSec = loginEpochSec,
                itemTags = itemTags,
            )
        }

        InventoryTab.LIBRARY -> {
            if (state.libraryRootId == null) {
                InventoryVisibleEntries(
                    isGlobalSearch = false,
                    folders = emptyList(),
                    items = emptyList(),
                    isRecentView = false,
                    unloadedFolderCount = 0,
                )
            } else {
                val libraryUnloadedCount = unloadedLibraryFolderCount(state)
                if (preparedQuery.isEmpty && !hasAnyItemFilter) {
                    InventoryVisibleEntries(
                        isGlobalSearch = false,
                        folders = directChildren(
                            state = state,
                            folderId = currentFolderId,
                            locale = locale,
                            sortOrder = activeFolderSortOrder,
                            systemFoldersToTop = systemFoldersToTop,
                            alwaysSortFoldersByName = alwaysSortFoldersByName,
                            emptyFolderVisibility = filter.emptyFolderVisibility,
                        ),
                        items = state.items[currentFolderId].orEmpty().sortedByOrder(InventorySortOrder.NAME_ASC),
                        isRecentView = false,
                        unloadedFolderCount = libraryUnloadedCount,
                    )
                } else {
                    val matchedItems =
                        state
                            .allLoadedLibraryItems()
                            .filter {
                                matchesFilters(
                                    state = state,
                                    item = it,
                                    preparedQuery = preparedQuery,
                                    filter = filter,
                                    selectedAssetTypes = selectedAssetTypes,
                                    knownNames = knownNames,
                                    nowEpochSec = nowEpochSec,
                                    lastLogoffEpochSec = lastLogoffEpochSec,
                                    loginEpochSec = loginEpochSec,
                                    itemTags = itemTags,
                                )
                            }
                            .sortedByOrder(InventorySortOrder.NAME_ASC)
                    val matchedFolders =
                        if (preparedQuery.isNotEmpty && !hasAnyItemFilter) {
                            val predicate = createEmptyFolderVisibilityPredicate(state, filter.emptyFolderVisibility)
                            state.searchLibraryFolders(trimmed, scope = filter.searchScope)
                                .filter(predicate)
                                .sortedWith(
                                    folderComparator(
                                        state = state,
                                        sortOrder = activeFolderSortOrder,
                                        systemFoldersToTop = systemFoldersToTop,
                                        alwaysSortFoldersByName = alwaysSortFoldersByName,
                                        locale = locale,
                                    ),
                                )
                        } else {
                            retainFilteredFolders(
                                state = state,
                                matchedItems = matchedItems,
                                isLibrary = true,
                                includeTrash = true,
                                sortOrder = activeFolderSortOrder,
                                systemFoldersToTop = systemFoldersToTop,
                                alwaysSortFoldersByName = alwaysSortFoldersByName,
                                locale = locale,
                                filter = filter,
                                trimmedQuery = trimmed,
                                itemTags = itemTags,
                            )
                        }
                    InventoryVisibleEntries(
                        isGlobalSearch = true,
                        folders = matchedFolders,
                        items = matchedItems,
                        isRecentView = false,
                        unloadedFolderCount = libraryUnloadedCount,
                    )
                }
            }
        }
    }
}
