package app.linkpoint.core.model

import java.util.UUID

private val ZERO_UUID = UUID(0L, 0L)

/** Field scope restricting which metadata fields inventory search evaluates. */
enum class InventorySearchScope {
    ALL,
    NAME,
    DESCRIPTION,
    CREATOR,
    UUID,
}

private val CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR: Comparator<InventoryFolder> =
    Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }

private val CASE_INSENSITIVE_ITEM_NAME_COMPARATOR: Comparator<InventoryItem> =
    Comparator { a, b -> String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name) }

private val NEWEST_FIRST_ITEM_COMPARATOR: Comparator<InventoryItem> =
    Comparator { a, b ->
        val byDate = b.creationDate.compareTo(a.creationDate)
        if (byDate != 0) byDate else String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name)
    }

/** Ordered ancestor folders from [rootId] (or [libraryRootId]) down to [folderId] for clickable breadcrumb navigation. */
internal fun InventoryState.folderBreadcrumbFoldersHelper(folderId: UUID): List<InventoryFolder> {
    val chain = ArrayList<InventoryFolder>()
    var cur: UUID? = folderId
    val visited = HashSet<UUID>()
    while (cur != null && visited.add(cur)) {
        val f = folders[cur] ?: break
        chain.add(f)
        if (cur == rootId || cur == libraryRootId) break
        cur = f.parentId
    }
    return chain.asReversed()
}

/** Human-readable `/` path for [folderId] (e.g. `My Inventory / Notecards`). */
internal fun InventoryState.folderBreadcrumbHelper(folderId: UUID): String {
    val segments = folderBreadcrumbFolders(folderId)
    if (segments.isEmpty()) return "—"
    return segments.joinToString(" / ") { it.name.ifBlank { "Folder" } }
}

/** Navigation path from immediately below [rootId] (or [libraryRootId]) down to [folderId], suitable for UI `path` state. */
internal fun InventoryState.navigationPathToHelper(folderId: UUID): List<UUID> {
    if (folderId == rootId || folderId == libraryRootId) return emptyList()
    val chain = ArrayList<UUID>()
    var cur: UUID? = folderId
    val visited = HashSet<UUID>()
    while (cur != null && cur != rootId && cur != libraryRootId && visited.add(cur)) {
        val f = folders[cur] ?: break
        chain.add(f.id)
        cur = f.parentId
    }
    return chain.asReversed()
}

/**
 * Searches across all known personal folders (excluding [rootId] and Library folders) matching
 * [query] case-insensitively under [scope]. Excludes Trash and its descendants unless
 * [includeTrash] is true.
 */
internal fun InventoryState.searchFoldersHelper(
    query: String,
    includeTrash: Boolean = false,
    scope: InventorySearchScope = InventorySearchScope.ALL,
): List<InventoryFolder> {
    val preparedQuery = PreparedInventoryQuery.from(query)
    if (preparedQuery.isEmpty) return emptyList()
    if (scope == InventorySearchScope.DESCRIPTION || scope == InventorySearchScope.CREATOR) {
        return emptyList()
    }
    val excludedTrash = if (includeTrash || trashFolderIdCached == null) emptySet() else trashSubtreeIds
    return folders.values
        .filter { folder ->
            folder.id != rootId &&
                !isLibraryFolder(folder.id) &&
                folder.id !in excludedTrash &&
                matchesFolderQuery(folder, preparedQuery, scope)
        }.sortedWith(CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR)
}

/** Searches across known Library folders (excluding [libraryRootId] itself) matching [query] case-insensitively under [scope]. */
internal fun InventoryState.searchLibraryFoldersHelper(
    query: String,
    scope: InventorySearchScope = InventorySearchScope.ALL,
): List<InventoryFolder> {
    val preparedQuery = PreparedInventoryQuery.from(query)
    val libRoot = libraryRootId ?: return emptyList()
    if (preparedQuery.isEmpty) return emptyList()
    if (scope == InventorySearchScope.DESCRIPTION || scope == InventorySearchScope.CREATOR) {
        return emptyList()
    }
    return folders.values
        .filter { folder ->
            folder.id != libRoot &&
                isLibraryFolder(folder.id) &&
                matchesFolderQuery(folder, preparedQuery, scope)
        }.sortedWith(CASE_INSENSITIVE_FOLDER_NAME_COMPARATOR)
}

private fun matchesFolderQuery(
    folder: InventoryFolder,
    preparedQuery: PreparedInventoryQuery,
    scope: InventorySearchScope,
): Boolean = when (scope) {
    InventorySearchScope.ALL ->
        folder.name.contains(preparedQuery.trimmed, ignoreCase = true) ||
            (preparedQuery.canMatchUuid && folder.id != ZERO_UUID && preparedQuery.matchesUuid(folder.id))

    InventorySearchScope.NAME -> folder.name.contains(preparedQuery.trimmed, ignoreCase = true)

    InventorySearchScope.UUID ->
        preparedQuery.canMatchUuid && folder.id != ZERO_UUID && preparedQuery.matchesUuid(folder.id)

    InventorySearchScope.DESCRIPTION,
    InventorySearchScope.CREATOR,
    -> false
}

/** Filters [source] by [assetTypes] (using effective asset types for links) and sorts by [sortOrder]. */
internal fun InventoryState.filterAndSortItemsHelper(
    source: List<InventoryItem>,
    assetTypes: Set<Int> = emptySet(),
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
): List<InventoryItem> {
    val filtered =
        if (assetTypes.isEmpty()) {
            source
        } else {
            source.filter { effectiveAssetType(it) in assetTypes }
        }
    return sortItems(filtered, sortOrder)
}

/**
 * Returns true when [item] (or its resolved `AT_LINK` target [resolved]) matches
 * [preparedQuery] within [scope] against item name, description, item/asset/creator UUIDs,
 * or cached creator name in [knownNames].
 */
internal fun InventoryState.matchesSearchQueryHelper(
    item: InventoryItem,
    preparedQuery: PreparedInventoryQuery,
    knownNames: Map<UUID, String> = emptyMap(),
    resolved: InventoryItem = resolveItem(item),
    scope: InventorySearchScope = InventorySearchScope.ALL,
): Boolean {
    if (preparedQuery.isEmpty) return true
    if (matchesSingleItemQuery(item, preparedQuery, knownNames, scope)) return true
    return resolved !== item && matchesSingleItemQuery(resolved, preparedQuery, knownNames, scope)
}

private fun InventoryState.matchesSingleItemQuery(
    candidate: InventoryItem,
    preparedQuery: PreparedInventoryQuery,
    knownNames: Map<UUID, String>,
    scope: InventorySearchScope,
): Boolean {
    val trimmedQuery = preparedQuery.trimmed
    return when (scope) {
        InventorySearchScope.ALL -> {
            if (candidate.name.contains(trimmedQuery, ignoreCase = true)) return true
            if (candidate.description.contains(trimmedQuery, ignoreCase = true)) return true
            if (matchesSingleItemUuid(candidate, preparedQuery)) return true
            matchesSingleItemCreator(candidate, trimmedQuery, knownNames)
        }

        InventorySearchScope.NAME -> candidate.name.contains(trimmedQuery, ignoreCase = true)

        InventorySearchScope.DESCRIPTION -> candidate.description.contains(trimmedQuery, ignoreCase = true)

        InventorySearchScope.CREATOR -> matchesSingleItemCreator(candidate, trimmedQuery, knownNames)

        InventorySearchScope.UUID -> matchesSingleItemUuid(candidate, preparedQuery)
    }
}

private fun matchesSingleItemUuid(
    candidate: InventoryItem,
    preparedQuery: PreparedInventoryQuery,
): Boolean {
    if (!preparedQuery.canMatchUuid) return false
    if (candidate.id != ZERO_UUID && preparedQuery.matchesUuid(candidate.id)) return true
    val assetId = candidate.assetId
    if (assetId != null && assetId != ZERO_UUID && preparedQuery.matchesUuid(assetId)) return true
    return candidate.creatorId != ZERO_UUID && preparedQuery.matchesUuid(candidate.creatorId)
}

private fun matchesSingleItemCreator(
    candidate: InventoryItem,
    trimmedQuery: String,
    knownNames: Map<UUID, String>,
): Boolean {
    if (knownNames.isEmpty() || candidate.creatorId == ZERO_UUID) return false
    return knownNames[candidate.creatorId]?.contains(trimmedQuery, ignoreCase = true) == true
}

/**
 * Returns loaded non-trashed items created at or after [minCreationDateSec] (Unix epoch seconds),
 * optionally filtered by [assetTypes] and [query], and ordered by [sortOrder].
 * When [limit] is smaller than [Int.MAX_VALUE], uses bounded top-K selection to avoid sorting
 * all matching items and keeps memory bounded to `O(limit)`.
 */
internal fun InventoryState.recentItemsHelper(
    minCreationDateSec: Int = 0,
    assetTypes: Set<Int> = emptySet(),
    query: String = "",
    sortOrder: InventorySortOrder = InventorySortOrder.NEWEST_FIRST,
    knownNames: Map<UUID, String> = emptyMap(),
    limit: Int = Int.MAX_VALUE,
    scope: InventorySearchScope = InventorySearchScope.ALL,
): List<InventoryItem> {
    if (limit <= 0) return emptyList()
    val preparedQuery = PreparedInventoryQuery.from(query)
    val hasAssetTypes = assetTypes.isNotEmpty()
    val hasQuery = preparedQuery.isNotEmpty
    val needsResolve = hasAssetTypes || hasQuery
    if (limit < Int.MAX_VALUE) {
        val collector = BoundedTopKInventoryCollector(
            limit = limit,
            comparator = comparatorForSortOrder(sortOrder),
        )
        for ((folderId, folderItems) in items) {
            if (isLibraryFolder(folderId)) continue
            for (item in folderItems) {
                if (isLibraryItem(item)) continue
                if (isItemInTrash(item)) continue
                if (minCreationDateSec > 0 && item.creationDate < minCreationDateSec) continue
                val resolved = if (needsResolve) resolveItem(item) else item
                if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
                if (hasQuery && !matchesSearchQuery(item, preparedQuery, knownNames, resolved, scope)) {
                    continue
                }
                collector.offer(item)
            }
        }
        return collector.toSortedList()
    }
    val seen = HashSet<UUID>()
    val matches = ArrayList<InventoryItem>()
    for ((folderId, folderItems) in items) {
        if (isLibraryFolder(folderId)) continue
        for (item in folderItems) {
            if (isLibraryItem(item)) continue
            if (isItemInTrash(item)) continue
            if (minCreationDateSec > 0 && item.creationDate < minCreationDateSec) continue
            val resolved = if (needsResolve) resolveItem(item) else item
            if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
            if (hasQuery && !matchesSearchQuery(item, preparedQuery, knownNames, resolved, scope)) {
                continue
            }
            if (!seen.add(item.id)) continue
            val _ = matches.add(item)
        }
    }
    return sortItems(matches, sortOrder)
}

/**
 * Searches across all loaded items using a pre-parsed [preparedQuery] within [scope], resolving
 * `AT_LINK` chains at most once per candidate item.
 */
internal fun InventoryState.searchItemsHelper(
    preparedQuery: PreparedInventoryQuery,
    assetTypes: Set<Int>? = null,
    includeTrash: Boolean = false,
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    knownNames: Map<UUID, String> = emptyMap(),
    scope: InventorySearchScope = InventorySearchScope.ALL,
): List<InventoryItem> {
    if (preparedQuery.isEmpty) return emptyList()
    val excludedTrash = if (includeTrash || trashFolderIdCached == null) emptySet() else trashSubtreeIds
    val hasAssetTypes = !assetTypes.isNullOrEmpty()
    val seen = HashSet<UUID>()
    val matches = ArrayList<InventoryItem>()
    for ((folderId, folderItems) in items) {
        if (isLibraryFolder(folderId)) continue
        for (item in folderItems) {
            if (isLibraryItem(item)) continue
            if (item.parentId in excludedTrash) continue
            val resolved = resolveItem(item)
            if (hasAssetTypes && effectiveAssetTypeForResolved(resolved) !in assetTypes) continue
            if (matchesSearchQuery(item, preparedQuery, knownNames, resolved, scope) && seen.add(item.id)) {
                val _ = matches.add(item)
            }
        }
    }
    return sortItems(matches, sortOrder)
}

private fun InventoryState.comparatorForSortOrder(sortOrder: InventorySortOrder): Comparator<InventoryItem> = when (sortOrder) {
    InventorySortOrder.NAME_ASC -> CASE_INSENSITIVE_ITEM_NAME_COMPARATOR
    InventorySortOrder.NEWEST_FIRST -> NEWEST_FIRST_ITEM_COMPARATOR
}

private fun InventoryState.sortItems(
    source: List<InventoryItem>,
    sortOrder: InventorySortOrder,
): List<InventoryItem> = source.sortedWith(comparatorForSortOrder(sortOrder))

/**
 * Eligible destination folders when moving, copying, or linking an item or folder:
 * enforces [isValidDestinationFolder] so Trash, Current Outfit (`typeDefault == 46`), and
 * their descendants are excluded, and when moving [movingFolderId], excludes that folder and
 * its descendants to prevent cycles.
 */
internal fun InventoryState.eligibleMoveTargetsHelper(movingFolderId: UUID? = null): List<InventoryFolder> = folders.values
    .filter { candidate ->
        isValidDestinationFolder(
            destinationFolderId = candidate.id,
            movingFolderId = movingFolderId,
            allowTrash = false,
        )
    }.sortedWith(
        compareBy<InventoryFolder> { if (it.id == rootId) 0 else 1 }
            .thenBy { folderBreadcrumb(it.id).lowercase() },
    )
