package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.FT_CURRENT_OUTFIT
import app.linkpoint.core.ViewerSession.Companion.FT_FAVORITES
import app.linkpoint.core.ViewerSession.Companion.FT_INBOX
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.FT_MARKETPLACE_LISTINGS
import app.linkpoint.core.ViewerSession.Companion.FT_SUITCASE
import app.linkpoint.core.ViewerSession.Companion.extractAllLandmarks
import app.linkpoint.core.ViewerSession.Companion.extractFavoriteLandmarks
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.indexLandmarkForEnrichmentLocked(
    id: UUID,
    previous: ResolvedLandmark?,
    next: ResolvedLandmark?,
) {
    if (previous != null) {
        removeLandmarkFromEnrichmentIndexesLocked(id, previous)
    }
    if (next != null) {
        addLandmarkToEnrichmentIndexesLocked(id, next)
    }
}

private fun ViewerSession.addLandmarkToEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) {
    if (landmark.gridX != null && landmark.gridY != null && landmark.regionName.isNullOrBlank()) {
        val ids = landmarksNeedingRegionNameByGrid.getOrPut(landmark.gridX to landmark.gridY) { LinkedHashSet() }
        val _ = ids.add(id)
    } else if (landmark.status != ResolvedLandmark.Status.RESOLVED && !landmark.regionName.isNullOrBlank()) {
        val ids = unresolvedLandmarksByRegionName.getOrPut(landmark.regionName.lowercase()) { LinkedHashSet() }
        val _ = ids.add(id)
    }
}

internal fun ViewerSession.removeLandmarkFromEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) {
    if (landmark.gridX != null && landmark.gridY != null && landmark.regionName.isNullOrBlank()) {
        val key = landmark.gridX to landmark.gridY
        val ids = landmarksNeedingRegionNameByGrid[key]
        if (ids != null) {
            val _ = ids.remove(id)
            if (ids.isEmpty()) {
                val _ = landmarksNeedingRegionNameByGrid.remove(key)
            }
        }
    } else if (landmark.status != ResolvedLandmark.Status.RESOLVED && !landmark.regionName.isNullOrBlank()) {
        val key = landmark.regionName.lowercase()
        val ids = unresolvedLandmarksByRegionName[key]
        if (ids != null) {
            val _ = ids.remove(id)
            if (ids.isEmpty()) {
                val _ = unresolvedLandmarksByRegionName.remove(key)
            }
        }
    }
}

internal fun ViewerSession.rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot: Map<UUID, ResolvedLandmark>) {
    landmarksNeedingRegionNameByGrid.clear()
    unresolvedLandmarksByRegionName.clear()
    for ((id, landmark) in snapshot) {
        addLandmarkToEnrichmentIndexesLocked(id, landmark)
    }
    indexedResolvedLandmarksSnapshot = snapshot
}

internal fun ViewerSession.clearResolvedLandmarksLocked() {
    landmarksNeedingRegionNameByGrid.clear()
    unresolvedLandmarksByRegionName.clear()
    val empty = emptyMap<UUID, ResolvedLandmark>()
    _resolvedLandmarks.value = empty
    indexedResolvedLandmarksSnapshot = empty
}

internal fun ViewerSession.publishResolvedLandmarksLocked(next: LinkedHashMap<UUID, ResolvedLandmark>) {
    val cap = effectiveResolvedLandmarksCap.coerceAtLeast(1)
    if (next.size > cap) {
        val nonFavoriteIt = next.entries.iterator()
        while (next.size > cap && nonFavoriteIt.hasNext()) {
            val entry = nonFavoriteIt.next()
            if (!entry.value.isFavorite) {
                nonFavoriteIt.remove()
                removeLandmarkFromEnrichmentIndexesLocked(entry.key, entry.value)
            }
        }
        if (next.size > cap) {
            val anyIt = next.entries.iterator()
            while (next.size > cap && anyIt.hasNext()) {
                val entry = anyIt.next()
                anyIt.remove()
                removeLandmarkFromEnrichmentIndexesLocked(entry.key, entry.value)
            }
        }
    }
    _resolvedLandmarks.value = next
    indexedResolvedLandmarksSnapshot = next
}

internal fun ViewerSession.setResolvedLandmarksForTest(landmarks: Map<UUID, ResolvedLandmark>) {
    synchronized(resolvedLandmarksLock) {
        val snapshot = LinkedHashMap(landmarks)
        _resolvedLandmarks.value = snapshot
        rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot)
    }
}

/**
 * Apply a custom item-UUID display sequence to [favoriteLandmarks].
 * Favorites matching UUIDs in [order] appear first in that sequence; any newly added or
 * unlisted Favorites are sorted alphabetically at the end.
 */
internal fun ViewerSession.setFavoriteLandmarkOrderImpl(order: List<UUID>) {
    val normalized = if (order.isEmpty()) emptyList() else order.distinct()
    synchronized(landmarkPublishLock) {
        if (normalized == favoriteLandmarkOrder) return
        favoriteLandmarkOrder = normalized
        val effective = _inventory.value
        val nextFavorites = extractFavoriteLandmarks(effective, normalized)
        lastPublishedFavoriteOrder = normalized
        _favoriteLandmarks.value = nextFavorites
        syncResolvedLandmarksCache(nextFavorites, _allLandmarks.value)
    }
}

internal fun ViewerSession.publishDerivedLandmarks() {
    synchronized(landmarkPublishLock) {
        val effective = _inventory.value
        val currentOrder = favoriteLandmarkOrder
        if (effective === lastPublishedLandmarkState && currentOrder == lastPublishedFavoriteOrder) return
        val nextIndex = effective.landmarkIndex
        val sameFoldersRef = effective.folders === lastPublishedFoldersRef
        val sameLibraryRoot = effective.libraryRootId == lastPublishedLibraryRootId
        val sameLibraryOwner = effective.libraryOwnerId == lastPublishedLibraryOwnerId
        val nextFavId = if (sameFoldersRef) lastPublishedFavoritesFolderId else effective.favoritesFolderId()
        val nextTrashId = if (sameFoldersRef && sameLibraryRoot) lastPublishedTrashFolderId else effective.trashFolderId()
        val orderUnchanged = currentOrder == lastPublishedFavoriteOrder
        val landmarkFoldersLoadedUnchanged = if (sameFoldersRef && lastPublishedLandmarkIndex != null) {
            areLandmarkFoldersLoadedUnchanged(
                loaded = effective.loaded,
                trackedFolderIds = lastPublishedLandmarkFolderIds,
                prevLoadedIds = lastPublishedLoadedLandmarkFolderIds,
            )
        } else {
            false
        }
        val indexUnchanged = lastPublishedLandmarkIndex != null &&
            nextIndex === lastPublishedLandmarkIndex &&
            sameFoldersRef &&
            sameLibraryRoot &&
            sameLibraryOwner &&
            nextFavId == lastPublishedFavoritesFolderId &&
            nextTrashId == lastPublishedTrashFolderId &&
            orderUnchanged &&
            landmarkFoldersLoadedUnchanged
        lastPublishedLandmarkState = effective
        lastPublishedFoldersRef = effective.folders
        lastPublishedLibraryRootId = effective.libraryRootId
        lastPublishedLibraryOwnerId = effective.libraryOwnerId
        lastPublishedFavoritesFolderId = nextFavId
        lastPublishedTrashFolderId = nextTrashId
        lastPublishedFavoriteOrder = currentOrder
        if (indexUnchanged) return
        lastPublishedLandmarkIndex = nextIndex
        val nextFavorites = extractFavoriteLandmarks(effective, currentOrder)
        val nextAll = extractAllLandmarks(effective)
        val nextSnapshot = buildPlacesInventorySnapshot(
            effective = effective,
            favorites = nextFavorites,
            allLandmarks = nextAll,
            hasTrashFolder = nextTrashId != null,
        )
        val trackedFolderIds = nextSnapshot.landmarkTree.destinationFolders.map { it.folderId }
        lastPublishedLandmarkFolderIds = trackedFolderIds
        lastPublishedLoadedLandmarkFolderIds = trackedFolderIds.filterTo(HashSet()) { it in effective.loaded }
        _favoriteLandmarks.value = nextFavorites
        _allLandmarks.value = nextAll
        if (nextSnapshot != _placesInventorySnapshot.value) {
            _placesInventorySnapshot.value = nextSnapshot
        }
        syncResolvedLandmarksCache(nextFavorites, nextAll)
    }
}

private fun areLandmarkFoldersLoadedUnchanged(
    loaded: Set<UUID>,
    trackedFolderIds: List<UUID>,
    prevLoadedIds: Set<UUID>,
): Boolean {
    for (folderId in trackedFolderIds) {
        if ((folderId in loaded) != (folderId in prevLoadedIds)) return false
    }
    return true
}

private fun buildPlacesInventorySnapshot(
    effective: InventoryState,
    favorites: List<InventoryItem>,
    allLandmarks: List<InventoryItem>,
    hasTrashFolder: Boolean,
): PlacesInventorySnapshot {
    val landmarkTree = effective.extractLandmarkFolderTree()
    val resolvedTargetByItemId = LinkedHashMap<UUID, InventoryItem>()
    val canMutateByItemId = LinkedHashMap<UUID, Boolean>()
    val toggleableFavoriteItemIds = HashSet<UUID>()

    fun indexItem(item: InventoryItem): InventoryItem {
        resolvedTargetByItemId[item.id]?.let { return it }
        val target = if (item.assetType == 3 || item.assetType == 24) {
            effective.resolveLandmarkItem(item)
        } else {
            effective.resolveItem(item)
        }
        resolvedTargetByItemId[item.id] = target
        canMutateByItemId[item.id] = !effective.isLibraryItem(item) && !effective.isLibraryItem(target)
        if (item.parentId != Messages.NULL_UUID && effective.findLandmarkItem(item.id) != null) {
            val _ = toggleableFavoriteItemIds.add(item.id)
        }
        return target
    }

    val favoriteTargetIds = HashSet<UUID>(favorites.size * 2)
    for (fav in favorites) {
        val target = indexItem(fav)
        val _ = favoriteTargetIds.add(fav.id)
        val _ = favoriteTargetIds.add(target.id)
    }
    for (item in allLandmarks) {
        val _ = indexItem(item)
    }
    for (item in landmarkTree.rootLandmarks) {
        val _ = indexItem(item)
    }
    fun indexNode(node: LandmarkFolderNode) {
        for (item in node.directLandmarks) {
            val _ = indexItem(item)
        }
        for (child in node.subfolders) {
            indexNode(child)
        }
    }
    for (folder in landmarkTree.subfolders) {
        indexNode(folder)
    }
    landmarkTree.otherFoldersNode?.let(::indexNode)

    return PlacesInventorySnapshot(
        landmarkTree = landmarkTree,
        hasTrashFolder = hasTrashFolder,
        favoriteTargetIds = favoriteTargetIds,
        resolvedTargetByItemId = resolvedTargetByItemId,
        canMutateByItemId = canMutateByItemId,
        toggleableFavoriteItemIds = toggleableFavoriteItemIds,
    )
}

internal fun ViewerSession.publishDerivedOutfitsSnapshot() {
    synchronized(outfitsPublishLock) {
        val effective = _inventory.value
        if (effective === lastOutfitsInventoryState) return
        val current = _outfitsInventorySnapshot.value
        val sameFoldersRef = effective.folders === lastOutfitsFoldersRef
        val sameLibraryRoot = effective.libraryRootId == lastOutfitsLibraryRootId
        if (sameFoldersRef && sameLibraryRoot && lastOutfitsInventoryState != null) {
            val cofId = current.cofId
            val myOutfitsId = current.myOutfitsId
            val nextCofItems = cofId?.let { effective.items[it] }.orEmpty()
            val nextCofLoaded = cofId != null && cofId in effective.loaded
            val nextMyOutfitsLoaded = myOutfitsId != null && myOutfitsId in effective.loaded
            val nextActiveBaseOutfitProtected = effective.isActiveBaseOutfitProtected(current.activeBaseOutfitId)
            var outfitsChanged = false
            for (folder in current.savedOutfitFolders) {
                val fid = folder.id
                val prevItems = current.outfitFolderItems[fid].orEmpty()
                val nextItems = effective.items[fid].orEmpty()
                if (prevItems !== nextItems && prevItems != nextItems) {
                    outfitsChanged = true
                    break
                }
                if ((fid in current.loadedOutfitFolderIds) != (fid in effective.loaded)) {
                    outfitsChanged = true
                    break
                }
            }
            if (!outfitsChanged) {
                for (category in current.outfitCategoryFolders) {
                    val fid = category.folder.id
                    if ((fid in current.loadedOutfitCategoryFolderIds) != (fid in effective.loaded)) {
                        outfitsChanged = true
                        break
                    }
                    if (category.folder.typeDefault == -1 && effective.isWearableOutfitFolder(category.folder)) {
                        outfitsChanged = true
                        break
                    }
                }
            }
            if (!outfitsChanged) {
                for (starter in current.starterOutfitFolders) {
                    val fid = starter.folder.id
                    val prevItems = current.starterOutfitFolderItems[fid].orEmpty()
                    val nextItems = effective.items[fid].orEmpty()
                    if (prevItems !== nextItems && prevItems != nextItems) {
                        outfitsChanged = true
                        break
                    }
                    if ((fid in current.loadedStarterFolderIds) != (fid in effective.loaded)) {
                        outfitsChanged = true
                        break
                    }
                }
            }
            var linkTargetsChanged = false
            if (!outfitsChanged && effective.items !== lastOutfitsItemsRef && lastOutfitsLinkTargetMap.isNotEmpty()) {
                for ((targetId, prevTarget) in lastOutfitsLinkTargetMap) {
                    if (findOutfitsLinkTarget(effective, targetId) != prevTarget.item) {
                        linkTargetsChanged = true
                        break
                    }
                }
            }
            if (
                (nextCofItems === current.cofItems || nextCofItems == current.cofItems) &&
                nextCofLoaded == current.cofLoaded &&
                nextMyOutfitsLoaded == current.myOutfitsLoaded &&
                nextActiveBaseOutfitProtected == current.activeBaseOutfitProtected &&
                !outfitsChanged &&
                !linkTargetsChanged
            ) {
                lastOutfitsInventoryState = effective
                lastOutfitsItemsRef = effective.items
                return
            }
        }

        val cofId = if (sameFoldersRef && sameLibraryRoot && lastOutfitsInventoryState != null) {
            current.cofId
        } else {
            effective.personalSystemFolderId(FT_CURRENT_OUTFIT)
        }
        val myOutfitsId = if (sameFoldersRef && sameLibraryRoot && lastOutfitsInventoryState != null) {
            current.myOutfitsId
        } else {
            effective.personalSystemFolderId(48)
        }
        val cofItems = cofId?.let { effective.items[it] }.orEmpty()
        val activeBaseOutfitId = effective.activeBaseOutfitFolderId(cofId)
        val activeBaseOutfitProtected = effective.isActiveBaseOutfitProtected(activeBaseOutfitId)
        val activeOutfitTitle =
            activeBaseOutfitId?.let { effective.folders[it]?.name?.trim() }?.takeIf { it.isNotEmpty() }
        val outfitsTree = effective.collectPersonalOutfitsTree(myOutfitsId)
        val savedOutfitFolders = outfitsTree.wearableOutfitFolders
        val outfitCategoryFolders = outfitsTree.categoryFolders
        val outfitFolderRelativePaths = outfitsTree.relativePathsByFolderId
        val (starterOutfitsRootId, starterOutfitFolders) = if (sameFoldersRef && sameLibraryRoot && lastOutfitsInventoryState != null) {
            current.starterOutfitsRootId to current.starterOutfitFolders
        } else {
            effective.collectStarterOutfitEntries()
        }
        val outfitFolderItems = if (savedOutfitFolders.isEmpty()) {
            emptyMap()
        } else {
            LinkedHashMap<UUID, List<InventoryItem>>(savedOutfitFolders.size).apply {
                for (folder in savedOutfitFolders) {
                    effective.items[folder.id]?.let { put(folder.id, it) }
                }
            }
        }
        val loadedOutfitFolderIds = if (savedOutfitFolders.isEmpty()) {
            emptySet()
        } else {
            LinkedHashSet<UUID>(savedOutfitFolders.size).apply {
                for (folder in savedOutfitFolders) {
                    if (folder.id in effective.loaded) {
                        val _ = add(folder.id)
                    }
                }
            }
        }
        val loadedOutfitCategoryFolderIds = if (outfitCategoryFolders.isEmpty()) {
            emptySet()
        } else {
            LinkedHashSet<UUID>(outfitCategoryFolders.size).apply {
                for (category in outfitCategoryFolders) {
                    if (category.folder.id in effective.loaded) {
                        val _ = add(category.folder.id)
                    }
                }
            }
        }
        val starterOutfitFolderItems = if (starterOutfitFolders.isEmpty()) {
            emptyMap()
        } else {
            LinkedHashMap<UUID, List<InventoryItem>>(starterOutfitFolders.size).apply {
                for (starter in starterOutfitFolders) {
                    effective.items[starter.folder.id]?.let { put(starter.folder.id, it) }
                }
            }
        }
        val loadedStarterFolderIds = if (starterOutfitFolders.isEmpty()) {
            emptySet()
        } else {
            LinkedHashSet<UUID>(starterOutfitFolders.size).apply {
                for (starter in starterOutfitFolders) {
                    if (starter.folder.id in effective.loaded) {
                        val _ = add(starter.folder.id)
                    }
                }
            }
        }
        val nextLinkTargetMap = LinkedHashMap<UUID, TrackedOutfitsLinkTarget>()
        for (item in cofItems) {
            recordOutfitsLinkChain(effective, item, nextLinkTargetMap)
        }
        for (items in outfitFolderItems.values) {
            for (item in items) {
                recordOutfitsLinkChain(effective, item, nextLinkTargetMap)
            }
        }
        val nextLinkTargetRevision = if (lastOutfitsInventoryState != null && nextLinkTargetMap != lastOutfitsLinkTargetMap) {
            current.linkTargetRevision + 1L
        } else {
            current.linkTargetRevision
        }
        val next = OutfitsInventorySnapshot(
            cofId = cofId,
            myOutfitsId = myOutfitsId,
            activeBaseOutfitId = activeBaseOutfitId,
            activeBaseOutfitProtected = activeBaseOutfitProtected,
            activeOutfitTitle = activeOutfitTitle,
            cofItems = cofItems,
            savedOutfitFolders = savedOutfitFolders,
            outfitCategoryFolders = outfitCategoryFolders,
            outfitFolderRelativePaths = outfitFolderRelativePaths,
            outfitFolderItems = outfitFolderItems,
            cofLoaded = cofId != null && cofId in effective.loaded,
            myOutfitsLoaded = myOutfitsId != null && myOutfitsId in effective.loaded,
            loadedOutfitFolderIds = loadedOutfitFolderIds,
            loadedOutfitCategoryFolderIds = loadedOutfitCategoryFolderIds,
            linkTargetRevision = nextLinkTargetRevision,
            starterOutfitsRootId = starterOutfitsRootId,
            starterOutfitFolders = starterOutfitFolders,
            starterOutfitFolderItems = starterOutfitFolderItems,
            loadedStarterFolderIds = loadedStarterFolderIds,
        )
        lastOutfitsInventoryState = effective
        lastOutfitsFoldersRef = effective.folders
        lastOutfitsItemsRef = effective.items
        lastOutfitsLibraryRootId = effective.libraryRootId
        lastOutfitsLinkTargetMap = nextLinkTargetMap
        if (next != current) {
            _outfitsInventorySnapshot.value = next
        }
    }
}

private fun InventoryState.isActiveBaseOutfitProtected(activeBaseOutfitId: UUID?): Boolean = activeBaseOutfitId != null && (isSystemProtectedFolder(activeBaseOutfitId) || isInUserProtectedSubtree(activeBaseOutfitId))

private fun ViewerSession.recordOutfitsLinkChain(
    effective: InventoryState,
    rootItem: InventoryItem,
    out: MutableMap<UUID, TrackedOutfitsLinkTarget>,
) {
    if (rootItem.assetType != AT_LINK) return
    var cur = rootItem
    val visited = HashSet<UUID>()
    val _ = visited.add(cur.id)
    while (cur.assetType == AT_LINK) {
        val targetId = cur.assetId?.takeUnless { it == Messages.NULL_UUID } ?: break
        if (!visited.add(targetId)) break
        val existing = out[targetId]
        val target = if (existing != null) existing.item else findOutfitsLinkTarget(effective, targetId)
        if (existing == null) {
            out[targetId] = TrackedOutfitsLinkTarget(
                item = target,
                inTrash = effective.isItemOrTargetInTrash(rootItem, resolved = target ?: rootItem),
            )
        }
        cur = target ?: break
    }
}

private fun ViewerSession.findOutfitsLinkTarget(
    effective: InventoryState,
    targetId: UUID,
): InventoryItem? {
    val (indexedFolderId, indexEmpty) = synchronized(inventoryLock) {
        itemParentIndex[targetId] to itemParentIndex.isEmpty()
    }
    if (indexedFolderId != null) {
        effective.items[indexedFolderId]?.firstOrNull { it.id == targetId }?.let { return it }
    }
    if (indexEmpty) {
        for (folderItems in effective.items.values) {
            for (item in folderItems) {
                if (item.id == targetId) return item
            }
        }
    }
    return null
}

private fun ViewerSession.syncResolvedLandmarksCache(
    favorites: List<InventoryItem>,
    allLandmarks: List<InventoryItem>,
) {
    if (_resolvedLandmarks.value.isEmpty()) return
    val favIds = HashSet<UUID>(favorites.size)
    val liveById = HashMap<UUID, InventoryItem>(favorites.size + allLandmarks.size)
    for (item in favorites) {
        val _ = favIds.add(item.id)
        liveById[item.id] = item
    }
    for (item in allLandmarks) {
        val _ = liveById.putIfAbsent(item.id, item)
    }
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current.isEmpty()) return
        if (current !== indexedResolvedLandmarksSnapshot) {
            rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
        }
        var changed = false
        val next = LinkedHashMap<UUID, ResolvedLandmark>(current.size)
        for ((id, entry) in current) {
            val live = liveById[id]
            if (live == null) {
                changed = true
                removeLandmarkFromEnrichmentIndexesLocked(id, entry)
                continue
            }
            val isFav = id in favIds
            if (entry.name != live.name || entry.description != live.description || entry.isFavorite != isFav) {
                changed = true
                val updated = entry.copy(
                    name = live.name,
                    description = live.description,
                    isFavorite = isFav,
                )
                next[id] = updated
                indexLandmarkForEnrichmentLocked(id, entry, updated)
            } else {
                next[id] = entry
            }
        }
        if (changed || next.size > effectiveResolvedLandmarksCap) {
            publishResolvedLandmarksLocked(next)
        }
    }
}

internal fun ViewerSession.touchFolderAccessLocked(folderId: UUID) {
    val _ = folderAccessOrder.remove(folderId)
    val _ = folderAccessOrder.add(folderId)
}

internal fun ViewerSession.isEssentialPinnedFolder(folder: InventoryFolder?): Boolean {
    val type = folder?.typeDefault ?: return false
    return type == FT_CURRENT_OUTFIT ||
        type == FT_INBOX ||
        type == FT_MARKETPLACE_LISTINGS ||
        type == FT_FAVORITES ||
        type == FT_LANDMARK ||
        type == FT_SUITCASE
}

/** Activates or unlists an existing Marketplace listing via `PUT /listing/{id}` and updates state. */
internal suspend fun ViewerSession.setMarketplaceListingActiveImpl(
    listingId: Int,
    active: Boolean,
    listingFolderId: UUID? = null,
    versionFolderId: UUID? = null,
): MarketplaceListing = run {
    directDeliveryDelegate.setMarketplaceListingActive(listingId, active, listingFolderId, versionFolderId)
}

/** Synchronizes a no-copy listing's stock count via `PUT /listing/{id}` after hydrating its Stock folder. */
internal suspend fun ViewerSession.syncMarketplaceListingStockImpl(
    listingId: Int,
    listingFolderId: UUID? = null,
    versionFolderId: UUID? = null,
): MarketplaceListing = run {
    directDeliveryDelegate.syncMarketplaceListingStock(listingId, listingFolderId, versionFolderId)
}

/** Associates an unassociated inventory folder with a numeric Marketplace listing ID via `PUT /associate_inventory/{id}`. */
internal suspend fun ViewerSession.associateMarketplaceListingImpl(
    listingId: Int,
    listingFolderId: UUID,
    versionFolderId: UUID? = null,
): MarketplaceListing = run {
    directDeliveryDelegate.associateMarketplaceListing(listingId, listingFolderId, versionFolderId)
}

/** Creates a new inactive Marketplace listing for [listingFolderId] via `POST /listings`. */
internal suspend fun ViewerSession.createMarketplaceListingImpl(
    listingFolderId: UUID,
    versionFolderId: UUID? = null,
    title: String? = null,
): MarketplaceListing = run {
    directDeliveryDelegate.createMarketplaceListing(listingFolderId, versionFolderId, title)
}

/** Disassociates a Marketplace listing via `DELETE /listing/{id}` without modifying local inventory. */
internal suspend fun ViewerSession.disassociateMarketplaceListingImpl(listingId: Int) {
    directDeliveryDelegate.disassociateMarketplaceListing(listingId)
}

/** Runs recursive SLM compliance validation on [listingFolderId], hydrating unloaded subfolders as needed. */
internal suspend fun ViewerSession.validateMarketplaceListingFolderImpl(
    listingFolderId: UUID,
    versionFolderId: UUID? = null,
): MarketplaceValidationReport = run {
    directDeliveryDelegate.validateMarketplaceListingFolder(listingFolderId, versionFolderId)
}

internal const val DEFAULT_INVENTORY_PATH_PANE_ID = "default"

/**
 * Pin the currently visible inventory navigation path so LRU eviction never drops
 * the active folder or its breadcrumb ancestry while the resident is browsing.
 * Passing an empty collection clears all pane pins for backward compatibility with single-caller tests.
 */
internal fun ViewerSession.setActiveInventoryPathImpl(folderIds: Collection<UUID>) {
    synchronized(inventoryLock) {
        if (folderIds.isEmpty()) {
            activeInventoryPathsByPane.clear()
            rebuildActiveInventoryPathLocked()
            return
        }
        setActiveInventoryPathForPaneLocked(DEFAULT_INVENTORY_PATH_PANE_ID, folderIds)
    }
}

/**
 * Pin the currently visible inventory navigation path for a specific inventory pane so LRU eviction
 * protects every visible pane's folder and breadcrumb ancestry across dual-pane and multi-window layouts.
 */
internal fun ViewerSession.setActiveInventoryPathImpl(
    paneId: String,
    folderIds: Collection<UUID>,
) {
    synchronized(inventoryLock) {
        setActiveInventoryPathForPaneLocked(paneId, folderIds)
    }
}

/**
 * Remove the pinned inventory navigation path for a closed or unmounted pane and recompute
 * the union of remaining pinned panes.
 */
internal fun ViewerSession.clearActiveInventoryPathImpl(paneId: String) {
    synchronized(inventoryLock) {
        val _ = activeInventoryPathsByPane.remove(paneId)
        rebuildActiveInventoryPathLocked()
    }
}

internal fun ViewerSession.clearAllActiveInventoryPathsLocked() {
    activeInventoryPathsByPane.clear()
    activeInventoryPath.clear()
}

private fun ViewerSession.setActiveInventoryPathForPaneLocked(
    paneId: String,
    folderIds: Collection<UUID>,
) {
    val normalized = LinkedHashSet<UUID>(folderIds.size)
    for (fid in folderIds) {
        if (fid != Messages.NULL_UUID) {
            val _ = normalized.add(fid)
        }
    }
    if (normalized.isEmpty()) {
        val _ = activeInventoryPathsByPane.remove(paneId)
    } else {
        activeInventoryPathsByPane[paneId] = normalized
        for (fid in normalized) {
            touchFolderAccessLocked(fid)
        }
    }
    rebuildActiveInventoryPathLocked()
}

private fun ViewerSession.rebuildActiveInventoryPathLocked() {
    activeInventoryPath.clear()
    for (panePath in activeInventoryPathsByPane.values) {
        val _ = activeInventoryPath.addAll(panePath)
    }
    if (activeInventoryPath.isEmpty()) {
        lastOpenedFolderId = null
    }
}

/**
 * Evict cold, non-pinned inventory folders from RAM while keeping the folder skeleton intact.
 * Essential system folders (`Current Outfit`, `Received Items`, `Favorites`, `Landmarks`) and
 * the active navigation path are never evicted.
 */
internal fun ViewerSession.trimInventoryMemoryImpl(aggressive: Boolean = false): Int {
    val targetMaxItems = if (aggressive) 0 else (inventoryMaxLoadedItems / 2).coerceAtLeast(1)
    val targetMaxFolders = if (aggressive) 0 else (inventoryMaxLoadedFolders / 2).coerceAtLeast(1)
    var evictedCount = 0
    updateInventoryState(folderIndexMaintained = true) { st, index ->
        val (next, evicted) = evictColdFoldersLocked(
            st = st,
            index = index,
            targetMaxItems = targetMaxItems,
            targetMaxFolders = targetMaxFolders,
            extraProtectedIds = emptySet(),
        )
        evictedCount = evicted
        next
    }
    if (evictedCount > 0) {
        val snap = _inventory.value
        val prevProgress = _inventoryCrawlProgress.value
        _inventoryCrawlProgress.value = prevProgress.copy(
            loadedFolders = snap.loadedPersonalFolderCount(),
            totalFolders = snap.personalFolderCount(),
            indexedItems = currentIndexedItemCount(snap),
        )
    }
    return evictedCount
}

internal fun ViewerSession.pinSubtreeFoldersForPrefetchLocked(
    scopePins: MutableSet<UUID>,
    folderIds: Iterable<UUID>,
) {
    for (fid in folderIds) {
        if (fid != Messages.NULL_UUID && scopePins.add(fid)) {
            activeSubtreePrefetchPinCounts[fid] = (activeSubtreePrefetchPinCounts[fid] ?: 0) + 1
        }
    }
}

private const val MAX_TRACKED_INVENTORY_CREATOR_IDS = 8_192

internal fun ViewerSession.publishDerivedReceivedItemsCount() {
    val effective = _inventory.value
    val nextCount = effective.receivedItemsFolderId()?.let { effective.items[it]?.size ?: 0 } ?: 0
    if (_receivedItemsCount.value != nextCount) {
        _receivedItemsCount.value = nextCount
    }
}

internal fun ViewerSession.publishDerivedInventoryCreatorNamesRevision() {
    synchronized(creatorNamesPublishLock) {
        val effective = _inventory.value
        val knownNames = _knownNames.value
        if (effective.items !== lastCreatorNamesItemsRef) {
            trackedInventoryCreatorIds.clear()
            trackedInventoryCreatorNames.clear()
            var overflowed = false
            outer@ for (folderItems in effective.items.values) {
                for (item in folderItems) {
                    val creatorId = item.creatorId
                    if (creatorId == Messages.NULL_UUID) continue
                    if (creatorId !in trackedInventoryCreatorIds) {
                        if (trackedInventoryCreatorIds.size >= MAX_TRACKED_INVENTORY_CREATOR_IDS) {
                            overflowed = true
                            break@outer
                        }
                        val _ = trackedInventoryCreatorIds.add(creatorId)
                    }
                }
            }
            inventoryCreatorIdsOverflowed = overflowed
            if (!overflowed) {
                for (creatorId in trackedInventoryCreatorIds) {
                    knownNames[creatorId]?.let { name ->
                        trackedInventoryCreatorNames[creatorId] = name
                    }
                }
            }
            lastCreatorNamesItemsRef = effective.items
            lastCreatorNamesKnownNamesRef = knownNames
            return
        }
        if (knownNames === lastCreatorNamesKnownNamesRef) {
            return
        }
        lastCreatorNamesKnownNamesRef = knownNames
        if (inventoryCreatorIdsOverflowed) {
            _inventoryCreatorNamesRevision.value = _inventoryCreatorNamesRevision.value + 1L
            return
        }
        if (trackedInventoryCreatorIds.isEmpty()) {
            if (trackedInventoryCreatorNames.isNotEmpty()) {
                trackedInventoryCreatorNames.clear()
            }
            return
        }
        var relevantChanged = false
        if (knownNames.size < trackedInventoryCreatorIds.size) {
            for ((id, nextName) in knownNames) {
                if (id in trackedInventoryCreatorIds && trackedInventoryCreatorNames[id] != nextName) {
                    trackedInventoryCreatorNames[id] = nextName
                    relevantChanged = true
                }
            }
            val iterator = trackedInventoryCreatorNames.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                if (entry.key !in knownNames) {
                    iterator.remove()
                    relevantChanged = true
                }
            }
        } else {
            for (creatorId in trackedInventoryCreatorIds) {
                val nextName = knownNames[creatorId]
                val prevName = trackedInventoryCreatorNames[creatorId]
                if (nextName != prevName) {
                    relevantChanged = true
                    if (nextName != null) {
                        trackedInventoryCreatorNames[creatorId] = nextName
                    } else {
                        val _ = trackedInventoryCreatorNames.remove(creatorId)
                    }
                }
            }
        }
        if (relevantChanged) {
            _inventoryCreatorNamesRevision.value = _inventoryCreatorNamesRevision.value + 1L
        }
    }
}

internal fun ViewerSession.resetInventoryStateForSessionReset(originBeforeReset: SessionOriginScope?) {
    val snapshotBeforeReset = _inventory.value
    if (snapshotBeforeReset.folders.isNotEmpty() || snapshotBeforeReset.items.isNotEmpty()) {
        onBeforeInventoryReset?.invoke(InventoryResetSnapshot(snapshotBeforeReset, originBeforeReset))
    }
    updateInventoryState { _, index ->
        index.clear()
        folderChildrenIndex.clear()
        folderParentIndex.clear()
        folderAccessOrder.clear()
        clearAllActiveInventoryPathsLocked()
        activeSubtreePrefetchPinCounts.clear()
        lastOpenedFolderId = null
        folderIndexDirty = true
        InventoryState()
    }
}

internal fun ViewerSession.resetDerivedInventoryCountersAndCreatorNames() {
    _receivedItemsCount.value = 0
    synchronized(creatorNamesPublishLock) {
        trackedInventoryCreatorIds.clear()
        trackedInventoryCreatorNames.clear()
        inventoryCreatorIdsOverflowed = false
        lastCreatorNamesItemsRef = _inventory.value.items
        lastCreatorNamesKnownNamesRef = _knownNames.value
        _inventoryCreatorNamesRevision.value = 0L
    }
}
