package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.env.EnvironmentSettingsKind
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryCopyBatchResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryLinkBatchRequest
import app.linkpoint.core.model.InventoryLinkBatchResult
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitLinkDiff
import app.linkpoint.core.model.PreparedInventoryQuery
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.InventoryActionLogic.CreateFolderFromSelectionResult
import app.linkpoint.viewer.ui.InventoryActionLogic.CrossPaneBulkBatchOutcome
import app.linkpoint.viewer.ui.InventoryActionLogic.CrossPaneBulkTransferPlan
import app.linkpoint.viewer.ui.InventoryActionLogic.CrossPaneTransferEligibility
import app.linkpoint.viewer.ui.InventoryActionLogic.DemoTrashPlan
import app.linkpoint.viewer.ui.InventoryActionLogic.ProtectedFolderEntry
import app.linkpoint.viewer.ui.InventoryActionLogic.UngroupFolderOutcome
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.core.model.computeOutfitLinkDiff as coreComputeOutfitLinkDiff

/** Returns true when [item] matches [query], [filter.assetFilter], [filter.permissionFilters], [filter.dateFilter], and optional [itemTags]. */
internal fun InventoryActionLogic.matchesFiltersImpl(
    state: InventoryState,
    item: InventoryItem,
    query: String,
    filter: InventoryFilterState,
    knownNames: Map<UUID, String> = emptyMap(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): Boolean = matchesFilters(
    state = state,
    item = item,
    preparedQuery = PreparedInventoryQuery.from(query),
    filter = filter,
    selectedAssetTypes = emptySet(),
    knownNames = knownNames,
    nowEpochSec = nowEpochSec,
    lastLogoffEpochSec = lastLogoffEpochSec,
    loginEpochSec = loginEpochSec,
    itemTags = itemTags,
)

/**
 * Returns true when [item] matches [query], [filter], optional [selectedAssetTypes], and optional [itemTags],
 * resolving `AT_LINK` targets at most once per item.
 */
internal fun InventoryActionLogic.matchesFiltersImpl(
    state: InventoryState,
    item: InventoryItem,
    query: String,
    filter: InventoryFilterState,
    selectedAssetTypes: Set<Int>,
    knownNames: Map<UUID, String> = emptyMap(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): Boolean = matchesFilters(
    state = state,
    item = item,
    preparedQuery = PreparedInventoryQuery.from(query),
    filter = filter,
    selectedAssetTypes = selectedAssetTypes,
    knownNames = knownNames,
    nowEpochSec = nowEpochSec,
    lastLogoffEpochSec = lastLogoffEpochSec,
    loginEpochSec = loginEpochSec,
    itemTags = itemTags,
)

/**
 * Returns true when the bulk "Trash demos" action chip should be shown for [filterState].
 * Always hidden on [InventoryTab.LIBRARY] (read-only) and [InventoryTab.WORN] (every entry is actively worn).
 */
internal fun InventoryActionLogic.shouldShowBulkDemoTrashActionImpl(
    filterState: InventoryFilterState,
    isConnected: Boolean,
): Boolean = filterState.demosOnly &&
    filterState.tab != InventoryTab.LIBRARY &&
    filterState.tab != InventoryTab.WORN &&
    isConnected

private val DEMO_MARKER_REGEX = Regex("""(?i)(?:^|[^a-z])(?:demo|try[\s_-]+me)(?:[^a-z]|$)""")

/**
 * Pure deterministic matcher checking [text] for standard Second Life demo markers
 * (whole-word `demo`, `[demo]`, `(demo)`, `try me`, `try-me`, `try_me`) while avoiding
 * false positives like `"Demon"`, `"Demolition"`, or `"Pandemonium"`.
 */
internal fun InventoryActionLogic.isDemoTextImpl(text: String?): Boolean {
    if (text.isNullOrBlank()) return false
    return DEMO_MARKER_REGEX.containsMatchIn(text)
}

/** Returns true when [folder]'s name matches a standard demo marker. */
internal fun InventoryActionLogic.isDemoFolderImpl(folder: InventoryFolder): Boolean = isDemoText(folder.name)

/**
 * Returns true when [item] (or its resolved link target, description, or a non-protected
 * ancestor user folder) matches a standard demo marker.
 */
internal fun InventoryActionLogic.isDemoItemImpl(
    state: InventoryState,
    item: InventoryItem,
    resolved: InventoryItem = state.resolveItem(item),
): Boolean {
    if (isDemoText(item.name) || isDemoText(item.description)) return true
    if (resolved !== item && (isDemoText(resolved.name) || isDemoText(resolved.description))) return true
    if (hasDemoUserAncestorFolder(state, item.parentId)) return true
    if (resolved !== item && resolved.parentId != item.parentId && hasDemoUserAncestorFolder(state, resolved.parentId)) {
        return true
    }
    return false
}

internal fun InventoryActionLogic.hasDemoUserAncestorFolder(state: InventoryState, startFolderId: UUID?): Boolean {
    var cursor = startFolderId
    val visited = HashSet<UUID>()
    while (cursor != null && visited.add(cursor)) {
        val folder = state.folders[cursor] ?: break
        if (
            folder.isProtectedDefault ||
            state.isProtectedFolder(folder.id) ||
            state.isLibraryFolder(folder.id) ||
            state.isCurrentOutfitFolder(folder.id) ||
            folder.id == state.rootId ||
            folder.id == state.libraryRootId
        ) {
            break
        }
        if (isDemoFolder(folder)) return true
        cursor = folder.parentId
    }
    return false
}

internal fun InventoryActionLogic.matchesDemoFilter(
    state: InventoryState,
    item: InventoryItem,
    resolved: InventoryItem,
): Boolean {
    if (state.isLibraryItem(item) || state.isItemInCurrentOutfit(item)) return false
    return isDemoItem(state, item, resolved)
}

internal fun InventoryActionLogic.collectDemoFolders(
    state: InventoryState,
    trimmedQuery: String,
    includeTrash: Boolean,
    locale: Locale,
    sortOrder: InventorySortOrder = InventorySortOrder.NAME_ASC,
    systemFoldersToTop: Boolean = false,
    alwaysSortFoldersByName: Boolean = true,
): List<InventoryFolder> {
    val trashId = state.trashFolderId()
    return state.folders.values
        .asSequence()
        .filter { folder ->
            !folder.isProtectedDefault &&
                !state.isProtectedFolder(folder.id) &&
                !state.isLibraryFolder(folder.id) &&
                !state.isCurrentOutfitFolder(folder.id) &&
                folder.id != state.rootId &&
                folder.id != state.libraryRootId &&
                (includeTrash || (folder.id != trashId && !state.isFolderInTrash(folder.id))) &&
                isDemoFolder(folder) &&
                (trimmedQuery.isEmpty() || folder.name.contains(trimmedQuery, ignoreCase = true))
        }
        .sortedWith(
            folderComparator(
                state = state,
                sortOrder = sortOrder,
                systemFoldersToTop = systemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
                locale = locale,
            ),
        )
        .toList()
}

/**
 * Builds a safe bulk Move to Trash plan from [targets], strictly skipping actively worn items,
 * folders containing actively worn descendants, items and folders in Current Outfit, Library,
 * protected system folders, or already inside Trash, and omitting items/subfolders already
 * covered by a trashable ancestor folder in the same batch.
 */
internal fun InventoryActionLogic.planBulkDemoTrashImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
    activeWornItemIds: Set<UUID> = state.activeWornItemIds(),
): DemoTrashPlan {
    if (targets.isEmpty() || state.trashFolderId() == null) {
        return DemoTrashPlan(folderIds = emptyList(), itemIds = emptyList(), skippedCount = targets.size)
    }
    val trashableFolderIds = LinkedHashSet<UUID>()
    val candidateItems = ArrayList<InventoryItem>()
    var skipped = 0
    var skippedWorn = 0

    for (target in targets) {
        when (target) {
            is InventoryTarget.Folder -> {
                val folder = target.folder
                val baseTrashable = !folder.isProtectedDefault &&
                    !state.isProtectedFolder(folder.id) &&
                    !state.isInUserProtectedSubtree(folder.id) &&
                    !state.isLibraryFolder(folder.id) &&
                    !state.isCurrentOutfitFolder(folder.id) &&
                    !isProtectedForBulkDelete(state, folder) &&
                    capabilitiesFor(state, target).canMoveToTrash
                if (!baseTrashable) {
                    skipped++
                } else if (state.hasWornDescendant(folder.id, activeWornItemIds)) {
                    skipped++
                    skippedWorn++
                } else {
                    val _ = trashableFolderIds.add(folder.id)
                }
            }

            is InventoryTarget.Item -> {
                val item = target.item
                val baseTrashable = !state.isLibraryItem(item) &&
                    !state.isItemInCurrentOutfit(item) &&
                    !state.isItemInUserProtectedSubtree(item) &&
                    !state.isItemInTrash(item) &&
                    capabilitiesFor(state, target).canMoveToTrash
                if (!baseTrashable) {
                    skipped++
                } else if (item.id in activeWornItemIds) {
                    skipped++
                    skippedWorn++
                } else {
                    val _ = candidateItems.add(item)
                }
            }
        }
    }

    fun hasTrashableAncestor(startParentId: UUID?): Boolean {
        var cursor = startParentId
        val visited = HashSet<UUID>()
        while (cursor != null && visited.add(cursor)) {
            if (cursor in trashableFolderIds) return true
            cursor = state.folders[cursor]?.parentId
        }
        return false
    }

    val finalFolderIds = trashableFolderIds.filterNot { fid ->
        hasTrashableAncestor(state.folders[fid]?.parentId)
    }
    val finalItemIds = LinkedHashSet<UUID>()
    for (item in candidateItems) {
        if (!hasTrashableAncestor(item.parentId)) {
            val _ = finalItemIds.add(item.id)
        }
    }
    return DemoTrashPlan(
        folderIds = finalFolderIds,
        itemIds = finalItemIds.toList(),
        skippedCount = skipped,
        skippedWornCount = skippedWorn,
    )
}

/**
 * Returns true when [item] matches [preparedQuery], [filter], optional [selectedAssetTypes], and optional [itemTags],
 * resolving `AT_LINK` targets at most once per item and reusing the pre-validated query.
 */
internal fun InventoryActionLogic.matchesFiltersImpl(
    state: InventoryState,
    item: InventoryItem,
    preparedQuery: PreparedInventoryQuery,
    filter: InventoryFilterState,
    selectedAssetTypes: Set<Int> = emptySet(),
    knownNames: Map<UUID, String> = emptyMap(),
    nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    lastLogoffEpochSec: Long? = null,
    loginEpochSec: Long? = null,
    itemTags: Map<UUID, InventoryItemTagEntry> = emptyMap(),
): Boolean {
    if (!filter.effectiveLinkFilter.matches(item.isLink)) {
        return false
    }
    val resolved = state.resolveItem(item)
    if (!matchesTagAndColorFilters(item.id, resolved.id, filter, itemTags)) {
        return false
    }
    if (filter.demosOnly && !matchesDemoFilter(state, item, resolved)) {
        return false
    }
    if (filter.dateFilter.isActive &&
        !filter.dateFilter.matches(
            creationDateSec = resolved.creationDate,
            nowEpochSec = nowEpochSec,
            lastLogoffEpochSec = lastLogoffEpochSec,
            loginEpochSec = loginEpochSec,
        )
    ) {
        return false
    }
    if (preparedQuery.isNotEmpty && !state.matchesSearchQuery(item, preparedQuery, knownNames, resolved, filter.searchScope)) {
        return false
    }
    val needsAssetType = filter.assetFilter != InventoryAssetFilter.ALL || selectedAssetTypes.isNotEmpty()
    if (needsAssetType) {
        val effType = state.effectiveAssetTypeForResolved(resolved)
        val typeMatches =
            when (filter.assetFilter) {
                InventoryAssetFilter.ALL -> true
                InventoryAssetFilter.CLOTHING -> effType == ASSET_CLOTHING || effType == ASSET_BODY_PART
                InventoryAssetFilter.OBJECTS -> effType == ASSET_OBJECT || effType == ASSET_MESH
                InventoryAssetFilter.LANDMARKS -> effType == ASSET_LANDMARK
                InventoryAssetFilter.NOTECARDS -> effType == ASSET_NOTECARD
                InventoryAssetFilter.TEXTURES -> effType == ASSET_TEXTURE
                InventoryAssetFilter.ANIMATIONS -> effType == ASSET_ANIMATION || effType == ASSET_GESTURE
                InventoryAssetFilter.SETTINGS -> effType == ASSET_SETTINGS
            }
        if (!typeMatches) return false
        if (selectedAssetTypes.isNotEmpty() && effType !in selectedAssetTypes) return false
    }
    return matchesPermissionFilters(resolved, filter.permissionFilters)
}

internal fun InventoryActionLogic.resolveEffectiveTagEntryImpl(
    state: InventoryState,
    item: InventoryItem,
    itemTags: Map<UUID, InventoryItemTagEntry>,
): InventoryItemTagEntry? {
    if (itemTags.isEmpty()) return null
    val resolved = state.resolveItem(item)
    return resolveEffectiveTagEntryImpl(item.id, resolved.id, itemTags)
}

internal fun InventoryActionLogic.resolveEffectiveTagEntryImpl(
    itemId: UUID,
    resolvedId: UUID,
    itemTags: Map<UUID, InventoryItemTagEntry>,
): InventoryItemTagEntry? {
    if (itemTags.isEmpty()) return null
    val direct = itemTags[itemId]?.takeUnless { it.isEmpty }
    val target = if (resolvedId != itemId) itemTags[resolvedId]?.takeUnless { it.isEmpty } else null
    if (direct == null) return target?.normalized()?.takeUnless { it.isEmpty }
    if (target == null) return direct.normalized().takeUnless { it.isEmpty }
    val mergedTags = InventoryItemTagEntry.normalizeTagList(direct.tags + target.tags)
    val effectiveColor = direct.colorLabel ?: target.colorLabel
    return InventoryItemTagEntry(
        tags = mergedTags,
        colorLabel = effectiveColor,
    ).takeUnless { it.isEmpty }
}

internal fun InventoryActionLogic.matchesTagAndColorFilters(
    itemId: UUID,
    resolvedId: UUID,
    filter: InventoryFilterState,
    itemTags: Map<UUID, InventoryItemTagEntry>,
): Boolean {
    val wantedTag = filter.normalizedTagFilter
    val wantedColor = filter.colorLabelFilter
    if (wantedTag == null && wantedColor == null) return true
    val effective = resolveEffectiveTagEntryImpl(itemId, resolvedId, itemTags) ?: return false
    if (wantedTag != null && !effective.hasTag(wantedTag)) return false
    if (wantedColor != null && effective.colorLabel != wantedColor) return false
    return true
}

internal fun InventoryActionLogic.matchesFolderTagAndColorFilters(
    folderId: UUID,
    filter: InventoryFilterState,
    itemTags: Map<UUID, InventoryItemTagEntry>,
): Boolean {
    val wantedTag = filter.normalizedTagFilter
    val wantedColor = filter.colorLabelFilter
    if (wantedTag == null && wantedColor == null) return false
    val entry = itemTags[folderId] ?: return false
    if (wantedTag != null && !entry.hasTag(wantedTag)) return false
    if (wantedColor != null && entry.colorLabel != wantedColor) return false
    return true
}

internal fun InventoryActionLogic.matchesPermissionFilters(
    resolved: InventoryItem,
    permissionFilters: Set<InventoryPermissionFilter>,
): Boolean {
    for (perm in permissionFilters) {
        val ok =
            when (perm) {
                InventoryPermissionFilter.TRANSFERABLE -> resolved.canOwnerTransfer
                InventoryPermissionFilter.COPYABLE -> resolved.canOwnerCopy
                InventoryPermissionFilter.MODIFIABLE -> resolved.canOwnerModify
            }
        if (!ok) return false
    }
    return true
}

internal fun InventoryActionLogic.combinedAssetTypes(
    assetFilter: InventoryAssetFilter,
    selectedAssetTypes: Set<Int>,
): Set<Int>? = when {
    assetFilter == InventoryAssetFilter.ALL && selectedAssetTypes.isEmpty() -> null
    assetFilter == InventoryAssetFilter.ALL -> selectedAssetTypes
    selectedAssetTypes.isEmpty() -> assetFilter.assetTypes
    else -> assetFilter.assetTypes intersect selectedAssetTypes
}

/**
 * Collects all loaded inventory items whose effective asset type (unwrapping `AT_LINK`) is
 * [ASSET_SETTINGS], filtered by optional [query] on name or description and sorted by name.
 */
internal fun InventoryActionLogic.collectSettingsItemsImpl(
    state: InventoryState,
    query: String = "",
    excludeTrash: Boolean = true,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> {
    val trimmed = query.trim()
    return state
        .allLoadedItems(excludeTrash = excludeTrash)
        .filter { item ->
            if (state.effectiveAssetType(item) != ASSET_SETTINGS) return@filter false
            if (trimmed.isEmpty()) return@filter true
            val resolved = state.resolveItem(item)
            item.name.contains(trimmed, ignoreCase = true) ||
                resolved.name.contains(trimmed, ignoreCase = true) ||
                item.description.contains(trimmed, ignoreCase = true) ||
                resolved.description.contains(trimmed, ignoreCase = true)
        }
        .sortedWith(itemNameComparator(locale = locale))
}

/** Runs [collectSettingsItems] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
internal suspend fun InventoryActionLogic.collectSettingsItemsOffMainThreadImpl(
    state: InventoryState,
    query: String = "",
    excludeTrash: Boolean = true,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
    locale: Locale = Locale.getDefault(),
): List<InventoryItem> = withContext(dispatcher) {
    collectSettingsItems(
        state = state,
        query = query,
        excludeTrash = excludeTrash,
        locale = locale,
    )
}

/**
 * Resolves the [EnvironmentSettingsKind] for an EEP Settings [InventoryItem] using a cached
 * parsed asset when available, falling back to Second Life's `II_FLAGS_SUBTYPE_MASK` (`0xFF`:
 * `0 = Sky`, `1 = Water`, `2 = Day Cycle`).
 */
internal fun InventoryActionLogic.inferSettingsKindImpl(
    item: InventoryItem,
    cached: ParsedEnvironmentSettings? = null,
): EnvironmentSettingsKind {
    if (cached != null) return cached.kind
    return when (item.flags and 0xFF) {
        1 -> EnvironmentSettingsKind.WATER
        2 -> EnvironmentSettingsKind.DAY_CYCLE
        else -> EnvironmentSettingsKind.SKY
    }
}

/**
 * Returns the single shared parent folder ID for [targets] when all selected entries reside in
 * the same personal folder outside Trash, Current Outfit, Received Items, Marketplace Listings,
 * and Library; returns `null` otherwise.
 */
internal fun InventoryActionLogic.commonParentFolderIdForSelectionImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
): UUID? {
    if (targets.isEmpty()) return null
    var sharedParentId: UUID? = null
    for (target in targets) {
        val parentId = when (target) {
            is InventoryTarget.Folder -> target.folder.parentId
            is InventoryTarget.Item -> target.item.parentId
        } ?: return null
        if (sharedParentId == null) {
            sharedParentId = parentId
        } else if (sharedParentId != parentId) {
            return null
        }
    }
    val parentId = sharedParentId ?: return null
    val parentFolder = state.folders[parentId] ?: return null
    if (state.isLibraryFolder(parentId)) return null
    val trashId = state.trashFolderId()
    if (parentId == trashId || parentFolder.typeDefault == FOLDER_TYPE_TRASH || state.isFolderInTrash(parentId)) {
        return null
    }
    if (state.isCurrentOutfitFolder(parentId)) return null
    val receivedItemsId = state.receivedItemsFolderId()
    if (
        parentFolder.typeDefault == FOLDER_TYPE_RECEIVED_ITEMS ||
        (receivedItemsId != null && state.isInSubtree(parentId, receivedItemsId))
    ) {
        return null
    }
    val marketplaceId = state.marketplaceListingsFolderId()
    if (
        parentFolder.typeDefault == FOLDER_TYPE_MARKETPLACE_LISTINGS ||
        (marketplaceId != null && state.isInSubtree(parentId, marketplaceId))
    ) {
        return null
    }
    return parentId
}

/**
 * Creates a new subfolder named [folderName] inside [parentId], moves [targets] into it,
 * trashes the newly created empty folder if every move fails, and builds an
 * [InventoryUndoCommand.Move] for the entries that moved successfully.
 */
internal suspend fun InventoryActionLogic.executeCreateFolderFromSelectionImpl(
    parentId: UUID,
    folderName: String,
    targets: List<InventoryTarget>,
    createFolder: suspend (parentId: UUID, name: String) -> UUID,
    moveTargetsBulk: suspend (
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (Int, Int) -> Unit,
    ) -> BulkInventoryResult,
    trashFolder: suspend (folderId: UUID) -> Unit,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
): CreateFolderFromSelectionResult {
    val trimmedName = folderName.trim()
    val newFolderId = createFolder(parentId, trimmedName)
    val folderIds = targets.mapNotNull { (it as? InventoryTarget.Folder)?.folder?.id }
    val itemIds = targets.mapNotNull { (it as? InventoryTarget.Item)?.item?.id }
    val snapshotEntries = targets.mapNotNull { target ->
        when (target) {
            is InventoryTarget.Folder -> target.folder.parentId?.let { prevParent ->
                InventoryUndoCommand.MovedEntry(
                    id = target.folder.id,
                    isFolder = true,
                    name = target.folder.name,
                    previousParentId = prevParent,
                )
            }

            is InventoryTarget.Item -> InventoryUndoCommand.MovedEntry(
                id = target.item.id,
                isFolder = false,
                name = target.item.name,
                previousParentId = target.item.parentId,
            )
        }
    }
    val moveResult = try {
        moveTargetsBulk(folderIds, itemIds, newFolderId, onProgress)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        try {
            trashFolder(newFolderId)
        } catch (cleanupCancelled: CancellationException) {
            throw cleanupCancelled
        } catch (_: Exception) {
            // Best-effort cleanup of empty wrapper folder before rethrowing original error.
        }
        throw e
    }
    if (moveResult.succeeded == 0 && moveResult.failed > 0) {
        var cleanedUp = false
        try {
            trashFolder(newFolderId)
            cleanedUp = true
        } catch (cleanupCancelled: CancellationException) {
            throw cleanupCancelled
        } catch (_: Exception) {
            // Preserve move failure summary even if cleanup fails.
        }
        return CreateFolderFromSelectionResult(
            createdFolderId = newFolderId,
            moveResult = moveResult,
            cleanedUpEmptyFolder = cleanedUp,
            undoCommand = null,
        )
    }
    val succeededEntries = if (moveResult.succeeded > 0) {
        snapshotEntries.filter { it.id in moveResult.succeededIds }
    } else {
        emptyList()
    }
    val undoCommand = if (succeededEntries.isNotEmpty()) {
        InventoryUndoCommand.Move(
            entries = succeededEntries,
            destinationFolderId = newFolderId,
            destinationName = trimmedName,
        )
    } else {
        null
    }
    return CreateFolderFromSelectionResult(
        createdFolderId = newFolderId,
        moveResult = moveResult,
        cleanedUpEmptyFolder = false,
        undoCommand = undoCommand,
    )
}

/**
 * Fetches [folder] if not yet loaded, aborts with [UngroupFolderOutcome.Empty] when it has no
 * direct children, moves direct child folders and items into `folder.parentId`, trashes
 * [folder] only when zero child moves fail, and builds a reversible [InventoryUndoCommand]
 * (`Batch(Move, Trash)` on full success, or `Move` on partial success or wrapper trash failure).
 */
internal suspend fun InventoryActionLogic.executeUngroupFolderImpl(
    folder: InventoryFolder,
    currentState: () -> InventoryState,
    fetchFolder: suspend (UUID) -> Unit,
    moveTargetsBulk: suspend (
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (Int, Int) -> Unit,
    ) -> BulkInventoryResult,
    trashFolder: suspend (UUID) -> Unit,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    formatError: (Throwable) -> String = { "Could not move folder to Trash." },
): UngroupFolderOutcome {
    val parentId = folder.parentId ?: return UngroupFolderOutcome.Empty
    if (folder.id !in currentState().loaded) {
        fetchFolder(folder.id)
    }
    val refreshed = currentState()
    val childFolders = refreshed.folders.values.filter { it.parentId == folder.id }
    val childItems = refreshed.items[folder.id].orEmpty()
    if (childFolders.isEmpty() && childItems.isEmpty()) {
        return UngroupFolderOutcome.Empty
    }
    val snapshotEntries = buildList(childFolders.size + childItems.size) {
        for (childFolder in childFolders) {
            add(
                InventoryUndoCommand.MovedEntry(
                    id = childFolder.id,
                    isFolder = true,
                    name = childFolder.name,
                    previousParentId = folder.id,
                ),
            )
        }
        for (childItem in childItems) {
            add(
                InventoryUndoCommand.MovedEntry(
                    id = childItem.id,
                    isFolder = false,
                    name = childItem.name,
                    previousParentId = folder.id,
                ),
            )
        }
    }
    val moveResult = moveTargetsBulk(
        childFolders.map { it.id },
        childItems.map { it.id },
        parentId,
        onProgress,
    )
    val succeededEntries = if (moveResult.succeeded > 0) {
        snapshotEntries.filter { it.id in moveResult.succeededIds }
    } else {
        emptyList()
    }
    val parentName = refreshed.folders[parentId]?.name.orEmpty()
    val moveUndo = if (succeededEntries.isNotEmpty()) {
        InventoryUndoCommand.Move(
            entries = succeededEntries,
            destinationFolderId = parentId,
            destinationName = parentName,
        )
    } else {
        null
    }
    if (moveResult.hasFailures) {
        return UngroupFolderOutcome.Completed(
            moveResult = moveResult,
            wrapperTrashed = false,
            undoCommand = moveUndo,
        )
    }
    try {
        trashFolder(folder.id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val detail = formatError(e).ifBlank { "Could not move folder to Trash." }
        return UngroupFolderOutcome.Completed(
            moveResult = moveResult.copy(
                failed = moveResult.failed + 1,
                failedIds = moveResult.failedIds + folder.id,
                errors = moveResult.errors + detail,
            ),
            wrapperTrashed = false,
            undoCommand = moveUndo,
        )
    }
    val trashUndo = InventoryUndoCommand.Trash(
        entries = listOf(
            InventoryUndoCommand.TrashedEntry(
                id = folder.id,
                isFolder = true,
                name = folder.name,
                previousParentId = parentId,
            ),
        ),
    )
    val batchUndo = if (moveUndo != null) {
        InventoryUndoCommand.Batch(listOf(moveUndo, trashUndo))
    } else {
        trashUndo
    }
    return UngroupFolderOutcome.Completed(
        moveResult = moveResult,
        wrapperTrashed = true,
        undoCommand = batchUndo,
    )
}

/**
 * Returns true when [folder] is a protected system folder, user-protected folder, ancestor of a
 * user-protected folder, root folder, Trash root, Lost and Found root, or inside Current Outfit
 * and must never be bulk-deleted or moved.
 */
internal fun InventoryActionLogic.isProtectedForBulkDeleteImpl(state: InventoryState, folder: InventoryFolder): Boolean {
    val trashId = state.trashFolderId()
    return state.isProtectedFolder(folder.id) ||
        state.isInUserProtectedSubtree(folder.id) ||
        state.hasProtectedDescendant(folder.id) ||
        state.isLibraryFolder(folder.id) ||
        state.isCurrentOutfitFolder(folder.id) ||
        folder.id == state.rootId ||
        folder.id == state.libraryRootId ||
        folder.id == trashId ||
        folder.typeDefault == FOLDER_TYPE_TRASH ||
        folder.typeDefault == FOLDER_TYPE_LOST_AND_FOUND
}

/**
 * Resolves and filters all existing user-protected personal folders in [state] by [query]
 * (case-insensitive match on folder name or breadcrumb path). Stale UUIDs missing from
 * [InventoryState.folders] or pointing to system/Library folders are ignored safely.
 */
internal fun InventoryActionLogic.filterProtectedFoldersImpl(
    state: InventoryState,
    query: String = "",
    locale: Locale = Locale.getDefault(),
    folderFallback: String = "Folder",
): List<ProtectedFolderEntry> {
    if (state.userProtectedFolderIds.isEmpty()) return emptyList()
    val trimmed = query.trim()
    val entries = ArrayList<ProtectedFolderEntry>()
    for (folderId in state.userProtectedFolderIds) {
        if (!state.isUserProtectedFolder(folderId)) continue
        val folder = state.folders[folderId] ?: continue
        val parentPath = folder.parentId
            ?.let { parentId ->
                state.folderBreadcrumbFolders(parentId)
                    .joinToString(" > ") { it.name.ifBlank { folderFallback } }
            }
            .orEmpty()
            .ifBlank { state.folders[state.rootId]?.name.orEmpty() }
        if (
            trimmed.isEmpty() ||
            folder.name.contains(trimmed, ignoreCase = true) ||
            parentPath.contains(trimmed, ignoreCase = true)
        ) {
            entries.add(ProtectedFolderEntry(folder = folder, parentPath = parentPath))
        }
    }
    val textComparator = LocaleFormatters.stringComparator(locale = locale)
    entries.sortWith { a, b ->
        val nameCmp = textComparator.compare(a.folder.name, b.folder.name)
        if (nameCmp != 0) {
            nameCmp
        } else {
            val pathCmp = textComparator.compare(a.parentPath, b.parentPath)
            if (pathCmp != 0) pathCmp else a.folder.id.compareTo(b.folder.id)
        }
    }
    return entries
}

/**
 * Computes the next [InventorySelectionState] after a bulk inventory operation completes.
 *
 * Non-selection bulk operations (such as bulk demo trash, where [syncSelection] is `false`)
 * and operations invoked outside multi-select mode leave [selectionState] unchanged so
 * failed IDs never leak into hidden selection state.
 */
internal fun InventoryActionLogic.resolveSelectionAfterBulkOperationImpl(
    selectionState: InventorySelectionState,
    result: BulkInventoryResult,
    syncSelection: Boolean = true,
): InventorySelectionState {
    if (!syncSelection || !selectionState.isMultiSelectMode) return selectionState
    return if (result.hasFailures) {
        selectionState.copy(selectedIds = result.failedIds)
    } else {
        selectionState.exitMultiSelect()
    }
}

/**
 * Maps failed item IDs from a bulk permissions update back to the visible targets that were
 * selected before the operation ran.
 *
 * Directly selected failed items are retained while still present in [state], and failed
 * descendant items are mapped to their nearest selected ancestor folder by walking `parentId`
 * with cycle protection. Exits multi-select mode when no selected targets remain.
 */
internal fun InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailureImpl(
    selectionState: InventorySelectionState,
    state: InventoryState,
    failedIds: Set<UUID>,
): InventorySelectionState {
    if (!selectionState.isMultiSelectMode) return selectionState
    val selectedIds = selectionState.selectedIds
    if (selectedIds.isEmpty() || failedIds.isEmpty()) {
        return selectionState.exitMultiSelect()
    }

    val mappedIds = LinkedHashSet<UUID>()
    for (failedId in failedIds) {
        if (failedId in selectedIds) {
            if (state.findItem(failedId) != null || failedId in state.folders) {
                val _ = mappedIds.add(failedId)
            }
            continue
        }
        val item = state.findItem(failedId) ?: continue
        var folderId: UUID? = item.parentId
        val visited = HashSet<UUID>()
        while (folderId != null && visited.add(folderId)) {
            val folder = state.folders[folderId] ?: break
            if (folder.id in selectedIds) {
                val _ = mappedIds.add(folder.id)
                break
            }
            folderId = folder.parentId
        }
    }

    return if (mappedIds.isEmpty()) {
        selectionState.exitMultiSelect()
    } else {
        selectionState.copy(selectedIds = mappedIds)
    }
}

/**
 * Resolves [selectedIds] to concrete [InventoryTarget]s present in [state], preserving order.
 */
internal fun InventoryActionLogic.pruneSelectionImpl(
    selectionState: InventorySelectionState,
    state: InventoryState,
): InventorySelectionState {
    if (selectionState.selectedIds.isEmpty()) return selectionState
    return selectionState.retainValid { id ->
        id in state.folders || state.findItem(id) != null
    }
}

internal fun InventoryActionLogic.resolveSelectedTargetsImpl(
    state: InventoryState,
    selectedIds: Set<UUID>,
): List<InventoryTarget> {
    if (selectedIds.isEmpty()) return emptyList()
    val targets = ArrayList<InventoryTarget>(selectedIds.size)
    for (id in selectedIds) {
        val folder = state.folders[id]
        if (folder != null) {
            targets.add(InventoryTarget.Folder(folder))
            continue
        }
        val item = state.findItem(id)
        if (item != null) {
            targets.add(InventoryTarget.Item(item))
        }
    }
    return targets
}

/**
 * Resolve the active base outfit folder UUID from Current Outfit Folder `AT_LINK_FOLDER`
 * entries via [InventoryState.activeBaseOutfitFolderId], excluding folders inside Trash.
 */
internal fun InventoryActionLogic.resolveActiveBaseOutfitFolderIdImpl(
    state: InventoryState,
    cofId: UUID?,
): UUID? = state.activeBaseOutfitFolderId(cofId)

/**
 * Filter saved outfit [folders] by optional [selectedTag], optional [targetColorArgb] (ranked
 * by ascending perceptual CIE-Lab distance against [dominantColorsByFolderId]), and
 * case-insensitive substring [query] against the folder name, saved semantic [tagsByFolderId],
 * or any already-loaded child item name (without crawling unloaded folders).
 */
internal fun InventoryActionLogic.filterSavedOutfitsImpl(
    folders: List<InventoryFolder>,
    state: InventoryState,
    query: String,
    tagsByFolderId: Map<UUID, List<OutfitTag>> = emptyMap(),
    selectedTag: OutfitTag? = null,
    dominantColorsByFolderId: Map<UUID, List<Int>> = emptyMap(),
    targetColorArgb: Int? = null,
    maxColorDeltaE: Double = app.linkpoint.viewer.data.OutfitColorPalette.DEFAULT_MAX_DELTA_E,
    relativePathsByFolderId: Map<UUID, String> = emptyMap(),
): List<InventoryFolder> {
    val needle = query.trim()
    if (needle.isEmpty() && selectedTag == null && targetColorArgb == null) return folders
    val filtered = folders.filter { folder ->
        val tags = tagsByFolderId[folder.id].orEmpty()
        if (selectedTag != null && tags.none { it.matchesTag(selectedTag) }) {
            return@filter false
        }
        val relativePath = relativePathsByFolderId[folder.id]
        if (needle.isEmpty()) {
            true
        } else if (
            folder.name.contains(needle, ignoreCase = true) ||
            (relativePath != null && relativePath.contains(needle, ignoreCase = true)) ||
            tags.any { it.matchesQuery(needle) }
        ) {
            true
        } else {
            val children = state.items[folder.id].orEmpty()
            children.any { child ->
                if (child.assetType == ASSET_LINK_FOLDER) {
                    false
                } else {
                    child.name.contains(needle, ignoreCase = true) ||
                        state.resolveItem(child).name.contains(needle, ignoreCase = true)
                }
            }
        }
    }
    if (targetColorArgb == null) return filtered
    return filtered
        .mapIndexedNotNull { index, folder ->
            val palette = dominantColorsByFolderId[folder.id].orEmpty()
            val distance = app.linkpoint.viewer.data.OutfitColorPalette.minCieLabDistance(targetColorArgb, palette)
                ?: return@mapIndexedNotNull null
            if (distance <= maxColorDeltaE) Triple(folder, distance, index) else null
        }
        .sortedWith(compareBy<Triple<InventoryFolder, Double, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
}

/**
 * Filter currently worn [wearables] by case-insensitive substring [query] against item name
 * or wearable slot label.
 */
internal fun InventoryActionLogic.filterWornWearablesImpl(
    wearables: List<WornWearable>,
    query: String,
): List<WornWearable> {
    val needle = query.trim()
    if (needle.isEmpty()) return wearables
    return wearables.filter { worn ->
        worn.name.contains(needle, ignoreCase = true) ||
            worn.wearableType.label.contains(needle, ignoreCase = true)
    }
}

/**
 * Filter currently worn [attachments] by case-insensitive substring [query] against item name
 * or resolved attachment slot label.
 */
internal fun InventoryActionLogic.filterWornAttachmentsImpl(
    attachments: List<InventoryItem>,
    query: String,
    slotLabelFor: (InventoryItem) -> String,
): List<InventoryItem> {
    val needle = query.trim()
    if (needle.isEmpty()) return attachments
    return attachments.filter { item ->
        item.name.contains(needle, ignoreCase = true) ||
            slotLabelFor(item).contains(needle, ignoreCase = true)
    }
}

/**
 * Resolve a concise human-readable type or wearable slot label for an item inside a saved
 * outfit folder (e.g., `"Shirt"`, `"Shape"`, `"Object link"`).
 */
internal fun InventoryActionLogic.resolveOutfitContentLabelImpl(
    state: InventoryState,
    item: InventoryItem,
    context: Context? = null,
): String {
    val wearableType = state.resolveWearableType(item)
    if (wearableType != null) {
        val resId = ViewerHostBridge.wearableTypeLabelRes(wearableType)
        return if (context != null && resId != 0) context.getString(resId) else wearableType.label
    }
    return if (context != null) {
        assetTypeLabel(state, item, context)
    } else {
        assetTypeLabelEnglish(state, item)
    }
}

/** Compute the minimal link diff to reconcile an existing outfit folder with [desiredTargetIds]. */
internal fun InventoryActionLogic.computeOutfitLinkDiffImpl(
    existingItems: List<InventoryItem>,
    desiredTargetIds: Collection<UUID>,
): OutfitLinkDiff = coreComputeOutfitLinkDiff(existingItems, desiredTargetIds)

/**
 * Compute live worn status and available inline/overflow actions for an individual item entry
 * inside an expanded saved outfit folder, resolving `AT_LINK` targets via [findWornWearable]
 * and [isItemAttached].
 */
internal fun InventoryActionLogic.resolveSavedOutfitItemActionsImpl(
    state: InventoryState,
    item: InventoryItem,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    context: Context? = null,
): SavedOutfitItemActionState {
    val resolved = state.resolveItem(item)
    val isTargetInTrash = state.isItemOrTargetInTrash(item, resolved)
    val resolvedName = resolved.name.ifBlank { item.name }
    val typeLabel = resolveOutfitContentLabel(state, item, context)
    val wornWearable = findWornWearable(state, item, wornWearables)
    val wearableType = wornWearable?.wearableType ?: state.resolveWearableType(item)
    val effectiveType = state.effectiveAssetType(item)
    val isWearableItem = isWearable(state, item) || wornWearable != null
    val isAttachmentItem = !isWearableItem && isAttachableObject(state, item)
    val isWorn = when {
        isWearableItem -> wornWearable != null
        isAttachmentItem -> isItemAttached(item, state, wornAttachmentIds)
        else -> false
    }
    val isMandatoryBodyPart =
        wearableType?.isMandatoryBodyPart == true ||
            (isWearableItem && wearableType == null && effectiveType == ASSET_BODY_PART)
    val supportsLayering = when {
        isAttachmentItem -> true
        isWearableItem -> wearableType?.allowsMultipleLayers ?: (effectiveType != ASSET_BODY_PART)
        else -> false
    }
    val canTakeOffOrDetach = isWorn && !isMandatoryBodyPart && (isWearableItem || isAttachmentItem)
    val canAdd = !isTargetInTrash && (isWearableItem || isAttachmentItem) && supportsLayering
    val canWearReplace = !isTargetInTrash && (isWearableItem || isAttachmentItem) && (!isWorn || supportsLayering)
    val primaryAction = when {
        !isWearableItem && !isAttachmentItem -> SavedOutfitItemPrimaryAction.NONE
        isWorn && isAttachmentItem -> SavedOutfitItemPrimaryAction.DETACH
        isWorn -> SavedOutfitItemPrimaryAction.TAKE_OFF
        isTargetInTrash -> SavedOutfitItemPrimaryAction.NONE
        supportsLayering -> SavedOutfitItemPrimaryAction.ADD
        else -> SavedOutfitItemPrimaryAction.WEAR
    }
    val canEditWearable = isWearableItem && wornWearable != null
    return SavedOutfitItemActionState(
        resolvedName = resolvedName,
        typeLabel = typeLabel,
        isWorn = isWorn,
        isTargetInTrash = isTargetInTrash,
        isAttachment = isAttachmentItem,
        isWearable = isWearableItem,
        isMandatoryBodyPart = isMandatoryBodyPart,
        supportsLayering = supportsLayering,
        primaryAction = primaryAction,
        canAdd = canAdd,
        canWearReplace = canWearReplace,
        canTakeOffOrDetach = canTakeOffOrDetach,
        canRemoveFromOutfit = item.assetType == ASSET_LINK,
        canEditWearable = canEditWearable,
        wornWearable = wornWearable,
    )
}

/**
 * Evaluates single-target cross-pane move, copy, and link eligibility against [destFolderId].
 *
 * Folder moves allow moving upward to any non-root ancestor while blocking self, immediate
 * parent, protected folders, and descendant cycles (`folder.id !in state.navigationPathTo(destFolderId)`).
 * Copy and link eligibility delegate to [capabilitiesFor] and [InventoryState.canCreateLinkTo]
 * so Trash, Current Outfit, and Library rules stay consistent across single-item and bulk flows.
 */
internal fun InventoryActionLogic.crossPaneEligibilityForImpl(
    state: InventoryState,
    target: InventoryTarget,
    destFolderId: UUID,
    capabilities: InventoryActionCapabilities = capabilitiesFor(state, target),
): CrossPaneTransferEligibility = when (target) {
    is InventoryTarget.Folder -> CrossPaneTransferEligibility(
        canMove = capabilities.canMove &&
            !isProtectedForBulkDelete(state, target.folder) &&
            target.folder.id != destFolderId &&
            target.folder.parentId != destFolderId &&
            target.folder.id !in state.navigationPathTo(destFolderId),
        canCopy = false,
        canLink = false,
    )

    is InventoryTarget.Item -> CrossPaneTransferEligibility(
        canMove = capabilities.canMove && target.item.parentId != destFolderId,
        canCopy = capabilities.canCopy,
        canLink = capabilities.canCreateLink && state.canCreateLinkTo(target.item),
    )
}

/**
 * Evaluates bulk cross-pane move, copy, and link eligibility for [targets] against [destFolderId]
 * using [crossPaneEligibilityFor].
 */
internal fun InventoryActionLogic.planCrossPaneBulkTransferImpl(
    state: InventoryState,
    targets: List<InventoryTarget>,
    destFolderId: UUID,
): CrossPaneBulkTransferPlan {
    if (targets.isEmpty()) return CrossPaneBulkTransferPlan()
    val movableFolders = ArrayList<InventoryFolder>()
    val movableItems = ArrayList<InventoryItem>()
    val copyableItems = ArrayList<InventoryItem>()
    val linkableItems = ArrayList<InventoryItem>()
    for (target in targets) {
        val eligibility = crossPaneEligibilityFor(state, target, destFolderId)
        when (target) {
            is InventoryTarget.Folder -> {
                if (eligibility.canMove) movableFolders += target.folder
            }

            is InventoryTarget.Item -> {
                if (eligibility.canMove) movableItems += target.item
                if (eligibility.canCopy) copyableItems += target.item
                if (eligibility.canLink) linkableItems += target.item
            }
        }
    }
    return CrossPaneBulkTransferPlan(
        movableFolders = movableFolders,
        movableItems = movableItems,
        copyableItems = copyableItems,
        linkableItems = linkableItems,
    )
}

/** Adapts [InventoryCopyBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
internal fun InventoryActionLogic.adaptCopyBatchResultImpl(
    items: List<InventoryItem>,
    batch: InventoryCopyBatchResult,
    formatError: (InventoryItem, Exception?) -> String,
): CrossPaneBulkBatchOutcome {
    val itemsById = items.associateBy { it.id }
    val succeededNames = ArrayList<String>()
    val failedIds = LinkedHashSet<UUID>()
    val errors = ArrayList<String>()
    var succeededCount = 0
    var failedCount = 0
    for (outcome in batch.outcomes) {
        val item = itemsById[outcome.sourceItemId]
        if (outcome.succeeded) {
            succeededCount++
            if (item != null) {
                succeededNames += item.name
            }
        } else {
            failedCount++
            val _ = failedIds.add(outcome.sourceItemId)
            val formatted = if (item != null) {
                formatError(item, outcome.error)
            } else {
                outcome.error?.message.orEmpty()
            }
            if (formatted.isNotBlank()) {
                errors += formatted
            }
        }
    }
    return CrossPaneBulkBatchOutcome(
        bulkResult = BulkInventoryResult(
            succeeded = succeededCount,
            failed = failedCount,
            failedIds = failedIds,
            errors = errors.distinct(),
        ),
        succeededNames = succeededNames,
    )
}

/** Builds [InventoryLinkBatchRequest] entries for [items] using [ASSET_LINK] (`AT_LINK`). */
internal fun InventoryActionLogic.buildLinkBatchRequestsImpl(items: List<InventoryItem>): List<InventoryLinkBatchRequest> = items.map { item ->
    InventoryLinkBatchRequest(
        targetId = item.id,
        invType = item.invType,
        name = item.name,
        description = item.description,
        assetType = ASSET_LINK,
    )
}

/** Adapts [InventoryLinkBatchResult] into [CrossPaneBulkBatchOutcome] for shared bulk result handling. */
internal fun InventoryActionLogic.adaptLinkBatchResultImpl(
    batch: InventoryLinkBatchResult,
    formatError: (InventoryLinkBatchRequest, Exception?) -> String,
): CrossPaneBulkBatchOutcome {
    val succeededNames = ArrayList<String>()
    val failedIds = LinkedHashSet<UUID>()
    val errors = ArrayList<String>()
    var succeededCount = 0
    var failedCount = 0
    for (outcome in batch.outcomes) {
        if (outcome.succeeded) {
            succeededCount++
            succeededNames += outcome.request.name
        } else {
            failedCount++
            val _ = failedIds.add(outcome.request.targetId)
            val formatted = formatError(outcome.request, outcome.error)
            if (formatted.isNotBlank()) {
                errors += formatted
            }
        }
    }
    return CrossPaneBulkBatchOutcome(
        bulkResult = BulkInventoryResult(
            succeeded = succeededCount,
            failed = failedCount,
            failedIds = failedIds,
            errors = errors.distinct(),
        ),
        succeededNames = succeededNames,
    )
}

/**
 * Formats the completion notice for a bulk cross-pane copy into [folderName], or returns `null`
 * when no items succeeded. Uses [succeededNames] rather than the first input item.
 */
internal fun InventoryActionLogic.formatCrossPaneCopyNoticeImpl(
    succeededNames: List<String>,
    failedCount: Int,
    folderName: String,
    pastTenseLabel: String,
): UiText? {
    val succeededCount = succeededNames.size
    if (succeededCount == 0) return null
    val folderLabel: Any = if (folderName.isBlank()) {
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_MY_INVENTORY))
    } else {
        folderName
    }
    return when {
        failedCount == 0 && succeededCount == 1 -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_NOTICE_COPIED_ITEM),
            succeededNames.single(),
            folderLabel,
        )

        failedCount == 0 -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_MANY),
            succeededCount,
            succeededCount,
            folderLabel,
        )

        else -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SOCIAL_INVENTORY_BULK_PARTIAL),
            succeededCount,
            pastTenseLabel,
            succeededCount,
            failedCount,
        )
    }
}

/**
 * Formats the completion notice for a bulk cross-pane link batch into [folderName], or returns
 * `null` when no items succeeded. Follows [InventoryClipboardPolicy.formatPasteLinkNotice]
 * patterns and formats singular notices from [succeededNames] rather than the input list.
 */
internal fun InventoryActionLogic.formatCrossPaneLinkNoticeImpl(
    succeededNames: List<String>,
    failedCount: Int,
    folderName: String,
): UiText? {
    val succeededCount = succeededNames.size
    if (succeededCount == 0) return null
    val folderLabel: Any = if (folderName.isBlank()) {
        UiText.StringResource(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_MY_INVENTORY))
    } else {
        folderName
    }
    return when {
        failedCount == 0 && succeededCount == 1 -> UiText.StringResource(
            ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_INFO_NOTICE_CREATED_LINK),
            succeededNames.single(),
            folderLabel,
        )

        failedCount == 0 -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_MANY),
            succeededCount,
            succeededCount,
            folderLabel,
        )

        else -> UiText.PluralResource(
            ViewerHostBridge.pluralRes(ViewerHostPluralKey.INVENTORY_CLIPBOARD_PASTED_LINK_PARTIAL),
            succeededCount,
            succeededCount,
            failedCount,
            folderLabel,
        )
    }
}
