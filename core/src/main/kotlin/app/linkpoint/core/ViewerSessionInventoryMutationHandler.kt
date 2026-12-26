package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AIS_BULK_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.FT_CURRENT_OUTFIT
import app.linkpoint.core.ViewerSession.Companion.FT_FAVORITES
import app.linkpoint.core.ViewerSession.Companion.FT_INBOX
import app.linkpoint.core.ViewerSession.Companion.FT_LANDMARK
import app.linkpoint.core.ViewerSession.Companion.FT_MARKETPLACE_LISTINGS
import app.linkpoint.core.ViewerSession.Companion.FT_SUITCASE
import app.linkpoint.core.ViewerSession.Companion.LIBRARY_OUTFIT_COPY_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.ViewerSession.Companion.extractAllLandmarks
import app.linkpoint.core.ViewerSession.Companion.extractFavoriteLandmarks
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.ViewerSession.TrackedOutfitsLinkTarget
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.AisLinkRequest
import app.linkpoint.core.inventory.AisOperations
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryLinkManagerCoordinator
import app.linkpoint.core.inventory.InventoryLinkScanner
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.LinkBulkOperationResult
import app.linkpoint.core.inventory.LinkBulkProgress
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.ParsedNotecard
import app.linkpoint.core.inventory.PartialBatchCreateLinksException
import app.linkpoint.core.inventory.UdpInventoryPacketSender
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class ViewerSessionInventoryMutationHandler(
    private val session: ViewerSession,
) {
    fun indexLandmarkForEnrichmentLocked(
        id: UUID,
        previous: ResolvedLandmark?,
        next: ResolvedLandmark?,
    ) {
        with(session) {
            if (previous != null) {
                removeLandmarkFromEnrichmentIndexesLocked(id, previous)
            }
            if (next != null) {
                addLandmarkToEnrichmentIndexesLocked(id, next)
            }
        }
    }

    private fun addLandmarkToEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) {
        with(session) {
            if (landmark.gridX != null && landmark.gridY != null && landmark.regionName.isNullOrBlank()) {
                val ids = landmarksNeedingRegionNameByGrid.getOrPut(landmark.gridX to landmark.gridY) { LinkedHashSet() }
                val _ = ids.add(id)
            } else if (landmark.status != ResolvedLandmark.Status.RESOLVED && !landmark.regionName.isNullOrBlank()) {
                val ids = unresolvedLandmarksByRegionName.getOrPut(landmark.regionName.lowercase()) { LinkedHashSet() }
                val _ = ids.add(id)
            }
        }
    }

    fun removeLandmarkFromEnrichmentIndexesLocked(id: UUID, landmark: ResolvedLandmark) {
        with(session) {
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
    }

    fun rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot: Map<UUID, ResolvedLandmark>) {
        with(session) {
            landmarksNeedingRegionNameByGrid.clear()
            unresolvedLandmarksByRegionName.clear()
            for ((id, landmark) in snapshot) {
                addLandmarkToEnrichmentIndexesLocked(id, landmark)
            }
            indexedResolvedLandmarksSnapshot = snapshot
        }
    }

    fun clearResolvedLandmarksLocked() {
        with(session) {
            landmarksNeedingRegionNameByGrid.clear()
            unresolvedLandmarksByRegionName.clear()
            val empty = emptyMap<UUID, ResolvedLandmark>()
            _resolvedLandmarks.value = empty
            indexedResolvedLandmarksSnapshot = empty
        }
    }

    fun publishResolvedLandmarksLocked(next: LinkedHashMap<UUID, ResolvedLandmark>) {
        with(session) {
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
    }

    fun setResolvedLandmarksForTest(landmarks: Map<UUID, ResolvedLandmark>) {
        with(session) {
            synchronized(resolvedLandmarksLock) {
                val snapshot = LinkedHashMap(landmarks)
                _resolvedLandmarks.value = snapshot
                rebuildResolvedLandmarkEnrichmentIndexesLocked(snapshot)
            }
        }
    }

    /**
     * Apply a custom item-UUID display sequence to [favoriteLandmarks].
     * Favorites matching UUIDs in [order] appear first in that sequence; any newly added or
     * unlisted Favorites are sorted alphabetically at the end.
     */
    fun setFavoriteLandmarkOrder(order: List<UUID>) {
        with(session) {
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
    }

    fun publishDerivedLandmarks() {
        with(session) {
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
                val indexUnchanged = lastPublishedLandmarkIndex != null &&
                    nextIndex === lastPublishedLandmarkIndex &&
                    sameFoldersRef &&
                    sameLibraryRoot &&
                    sameLibraryOwner &&
                    nextFavId == lastPublishedFavoritesFolderId &&
                    nextTrashId == lastPublishedTrashFolderId &&
                    orderUnchanged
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
                _favoriteLandmarks.value = nextFavorites
                _allLandmarks.value = nextAll
                syncResolvedLandmarksCache(nextFavorites, nextAll)
            }
        }
    }

    fun publishDerivedOutfitsSnapshot() {
        with(session) {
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
                val activeOutfitTitle =
                    activeBaseOutfitId?.let { effective.folders[it]?.name?.trim() }?.takeIf { it.isNotEmpty() }
                val savedOutfitFolders = if (sameFoldersRef && sameLibraryRoot && lastOutfitsInventoryState != null) {
                    current.savedOutfitFolders
                } else {
                    myOutfitsId?.let { effective.children(it) }.orEmpty()
                }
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
                    activeOutfitTitle = activeOutfitTitle,
                    cofItems = cofItems,
                    savedOutfitFolders = savedOutfitFolders,
                    outfitFolderItems = outfitFolderItems,
                    cofLoaded = cofId != null && cofId in effective.loaded,
                    myOutfitsLoaded = myOutfitsId != null && myOutfitsId in effective.loaded,
                    loadedOutfitFolderIds = loadedOutfitFolderIds,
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
    }

    private fun recordOutfitsLinkChain(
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

    private fun findOutfitsLinkTarget(
        effective: InventoryState,
        targetId: UUID,
    ): InventoryItem? {
        with(session) {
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
    }

    private fun syncResolvedLandmarksCache(
        favorites: List<InventoryItem>,
        allLandmarks: List<InventoryItem>,
    ) {
        with(session) {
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
    }

    fun touchFolderAccessLocked(folderId: UUID) {
        with(session) {
            val _ = folderAccessOrder.remove(folderId)
            val _ = folderAccessOrder.add(folderId)
        }
    }

    fun isEssentialPinnedFolder(folder: InventoryFolder?): Boolean {
        with(session) {
            val type = folder?.typeDefault ?: return false
            return type == FT_CURRENT_OUTFIT ||
                type == FT_INBOX ||
                type == FT_MARKETPLACE_LISTINGS ||
                type == FT_FAVORITES ||
                type == FT_LANDMARK ||
                type == FT_SUITCASE
        }
    }

    /** Activates or unlists an existing Marketplace listing via `PUT /listing/{id}` and updates state. */
    suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = with(session) {
        directDeliveryDelegate.setMarketplaceListingActive(listingId, active, listingFolderId, versionFolderId)
    }

    /** Synchronizes a no-copy listing's stock count via `PUT /listing/{id}` after hydrating its Stock folder. */
    suspend fun syncMarketplaceListingStock(
        listingId: Int,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = with(session) {
        directDeliveryDelegate.syncMarketplaceListingStock(listingId, listingFolderId, versionFolderId)
    }

    /** Associates an unassociated inventory folder with a numeric Marketplace listing ID via `PUT /associate_inventory/{id}`. */
    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing = with(session) {
        directDeliveryDelegate.associateMarketplaceListing(listingId, listingFolderId, versionFolderId)
    }

    /**
     * Pin the currently visible inventory navigation path so LRU eviction never drops
     * the active folder or its breadcrumb ancestry while the resident is browsing.
     */
    fun setActiveInventoryPath(folderIds: Collection<UUID>) {
        with(session) {
            synchronized(inventoryLock) {
                activeInventoryPath.clear()
                for (fid in folderIds) {
                    if (fid != Messages.NULL_UUID) {
                        val _ = activeInventoryPath.add(fid)
                        touchFolderAccessLocked(fid)
                    }
                }
                if (activeInventoryPath.isEmpty()) {
                    lastOpenedFolderId = null
                }
            }
        }
    }

    /**
     * Evict cold, non-pinned inventory folders from RAM while keeping the folder skeleton intact.
     * Essential system folders (`Current Outfit`, `Received Items`, `Favorites`, `Landmarks`) and
     * the active navigation path are never evicted.
     */
    fun trimInventoryMemory(aggressive: Boolean = false): Int {
        with(session) {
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
    }

    fun pinSubtreeFoldersForPrefetchLocked(
        scopePins: MutableSet<UUID>,
        folderIds: Iterable<UUID>,
    ) {
        with(session) {
            for (fid in folderIds) {
                if (fid != Messages.NULL_UUID && scopePins.add(fid)) {
                    activeSubtreePrefetchPinCounts[fid] = (activeSubtreePrefetchPinCounts[fid] ?: 0) + 1
                }
            }
        }
    }

    fun releaseSubtreePrefetchPinsAndEvict(scopePins: MutableSet<UUID>) {
        with(session) {
            if (scopePins.isEmpty()) return
            var evictedCount = 0
            updateInventoryState(folderIndexMaintained = true) { st, index ->
                for (fid in scopePins) {
                    val count = activeSubtreePrefetchPinCounts[fid] ?: continue
                    if (count <= 1) {
                        val _ = activeSubtreePrefetchPinCounts.remove(fid)
                    } else {
                        activeSubtreePrefetchPinCounts[fid] = count - 1
                    }
                }
                scopePins.clear()
                if (index.size > inventoryMaxLoadedItems || st.loaded.size > inventoryMaxLoadedFolders) {
                    val (evictedState, evicted) = evictColdFoldersLocked(
                        st = st,
                        index = index,
                        targetMaxItems = inventoryMaxLoadedItems,
                        targetMaxFolders = inventoryMaxLoadedFolders,
                        extraProtectedIds = emptySet(),
                    )
                    evictedCount = evicted
                    evictedState
                } else {
                    st
                }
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
        }
    }

    fun evictColdFoldersLocked(
        st: InventoryState,
        index: HashMap<UUID, UUID>,
        targetMaxItems: Int,
        targetMaxFolders: Int,
        extraProtectedIds: Set<UUID>,
    ): Pair<InventoryState, Int> {
        with(session) {
            if (index.size <= targetMaxItems && st.loaded.size <= targetMaxFolders) {
                return st to 0
            }
            val evictedFolders = LinkedHashSet<UUID>()
            var remainingLoaded = st.loaded.size

            fun isProtected(fid: UUID): Boolean {
                if (fid in extraProtectedIds) return true
                if (fid in activeSubtreePrefetchPinCounts) return true
                if (activeInventoryPath.isNotEmpty()) {
                    if (fid in activeInventoryPath) return true
                } else if (fid == lastOpenedFolderId) {
                    return true
                }
                if (inFlightFolderFetches.containsKey(fid)) return true
                return !st.isLibraryFolder(fid) && isEssentialPinnedFolder(st.folders[fid])
            }

            fun tryEvict(fid: UUID): Boolean {
                if (index.size <= targetMaxItems && remainingLoaded <= targetMaxFolders) return false
                if (fid in evictedFolders || isProtected(fid)) return true
                val wasLoaded = fid in st.loaded
                val folderItems = st.items[fid]
                if (!wasLoaded && folderItems == null) return true
                val _ = evictedFolders.add(fid)
                if (wasLoaded) remainingLoaded--
                folderItems?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
                return index.size > targetMaxItems || remainingLoaded > targetMaxFolders
            }

            val orderedSnapshot = ArrayList<UUID>(folderAccessOrder)
            for (fid in orderedSnapshot) {
                if (!tryEvict(fid)) break
            }
            if (index.size > targetMaxItems || remainingLoaded > targetMaxFolders) {
                for (fid in st.loaded) {
                    if (!tryEvict(fid)) break
                }
            }
            if (evictedFolders.isEmpty()) {
                return st to 0
            }
            for (fid in evictedFolders) {
                val _ = folderAccessOrder.remove(fid)
            }
            val nextItems = LinkedHashMap<UUID, List<InventoryItem>>(st.items.size).apply {
                putAll(st.items)
                for (fid in evictedFolders) {
                    val _ = remove(fid)
                }
            }
            val nextLoaded = LinkedHashSet<UUID>(st.loaded.size).apply {
                addAll(st.loaded)
                val _ = removeAll(evictedFolders)
            }
            return st.copyWithFolderItemsDelta(
                items = nextItems,
                loaded = nextLoaded,
                removedFolderIds = evictedFolders,
            ) to evictedFolders.size
        }
    }

    fun updateInventoryState(
        folderIndexMaintained: Boolean = false,
        transform: (InventoryState, HashMap<UUID, UUID>) -> InventoryState,
    ) {
        with(session) {
            var changed = false
            synchronized(inventoryLock) {
                val prev = _inventory.value
                val transformed = transform(prev, itemParentIndex)
                if (transformed !== prev) {
                    var next = transformed
                    if (next.items === prev.items) {
                        if (next.landmarkIndexIfInitialized() == null) {
                            prev.landmarkIndexIfInitialized()?.let { next = next.withLandmarkIndex(it) }
                        }
                        if (next.itemIndexIfInitialized() == null) {
                            prev.itemIndexIfInitialized()?.let { next = next.withItemIndex(it) }
                        }
                    }
                    if (next.folderIndexIfInitialized() == null && next.libraryRootId == prev.libraryRootId) {
                        val prevFolderIndex = prev.folderIndexIfInitialized()
                        if (prevFolderIndex != null) {
                            if (next.folders === prev.folders && next.loaded === prev.loaded) {
                                next = next.withFolderIndex(prevFolderIndex)
                            } else if (next.folders === prev.folders) {
                                next = next.withFolderIndex(
                                    prevFolderIndex.applyLoadedDelta(
                                        folders = next.folders,
                                        prevLoaded = prev.loaded,
                                        nextLoaded = next.loaded,
                                    ),
                                )
                            }
                        }
                    }
                    if (!folderIndexMaintained && next.folders !== prev.folders) {
                        folderIndexDirty = true
                        folderSkeletonVersion++
                    }
                    _inventory.value = next
                    changed = true
                }
            }
            if (changed) {
                publishDerivedLandmarks()
                publishDerivedOutfitsSnapshot()
            }
        }
    }

    fun ensureFolderChildrenIndexLocked(folders: Map<UUID, InventoryFolder>) {
        with(session) {
            if (!folderIndexDirty) return
            folderChildrenIndex.clear()
            folderParentIndex.clear()
            for (folder in folders.values) {
                val parentId = folder.parentId ?: continue
                if (parentId == folder.id) continue
                folderParentIndex[folder.id] = parentId
                folderChildrenIndex.getOrPut(parentId) { LinkedHashSet() }.add(folder.id)
            }
            folderIndexDirty = false
        }
    }

    fun collectSubtreeFolderIdsLocked(
        rootId: UUID,
        out: MutableSet<UUID>,
        protectedIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
            if (rootId in protectedIds) return
            val queue = ArrayDeque<UUID>()
            queue.addLast(rootId)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                if (current in protectedIds || !out.add(current)) continue
                val children = folderChildrenIndex[current] ?: continue
                for (childId in children) {
                    if (childId !in protectedIds && childId !in out) {
                        queue.addLast(childId)
                    }
                }
            }
        }
    }

    fun currentIndexedItemCount(snapshot: InventoryState): Int {
        with(session) {
            if (snapshot.libraryRootId != null) {
                return snapshot.totalLoadedItemCount()
            }
            val indexed = synchronized(inventoryLock) { itemParentIndex.size }
            return if (indexed > 0 || snapshot.items.isEmpty()) indexed else snapshot.totalLoadedItemCount()
        }
    }

    fun addSessionJob(job: Job) {
        with(session) {
            synchronized(jobsLock) {
                jobs += job
            }
        }
    }

    private fun trackSessionJob(job: Job) {
        with(session) {
            addSessionJob(job)
            val _ = job.invokeOnCompletion {
                synchronized(jobsLock) {
                    val _ = jobs.remove(job)
                }
            }
        }
    }

    private fun matchesInventoryDelivery(
        event: InventoryDeliveryEvent,
        targetFolders: Set<UUID>,
        expectedObjectId: UUID?,
    ): Boolean {
        with(session) {
            if (event.folderIds.any { it in targetFolders }) return true
            if (event.items.any { it.parentId in targetFolders || (expectedObjectId != null && it.id == expectedObjectId) }) {
                return true
            }
            return event.folders.any {
                it.id in targetFolders || it.parentId in targetFolders || (expectedObjectId != null && it.id == expectedObjectId)
            }
        }
    }

    fun hasInventoryObjectInCache(objectId: UUID): Boolean {
        with(session) {
            val inv = _inventory.value
            return inv.findItem(objectId) != null || inv.folders.containsKey(objectId)
        }
    }

    /**
     * Subscribes to [inventoryDeliveries] synchronously (via [CoroutineStart.UNDISPATCHED]) before
     * executing [sendAccept], then awaits a matching live delivery up to [inventoryOfferDeliveryTimeoutMs].
     * When a matching live delivery arrives in time, the live-merged cache is preserved and no fallback
     * folder fetch is issued. If the timeout expires without a matching delivery, each folder in
     * [targetFolders] is refreshed with `fetchInventoryFolder(folderId, force = true)`.
     *
     * Both the listener and wait coroutines are tracked as session jobs so [teardown] cancels them
     * cleanly on disconnect.
     */
    fun sendAcceptAndAwaitInventoryDelivery(
        targetFolders: List<UUID>,
        expectedObjectId: UUID? = null,
        sendAccept: () -> Unit,
    ) {
        with(session) {
            val normalizedTargetFolders = targetFolders.filter { it != Messages.NULL_UUID }.distinct()
            if (normalizedTargetFolders.isEmpty()) {
                sendAccept()
                return
            }
            val expectedId = expectedObjectId?.takeIf { it != Messages.NULL_UUID }
            val targetFolderSet = normalizedTargetFolders.toSet()
            val delivered = CompletableDeferred<Unit>()
            val listenerJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                val _ = inventoryDeliveries.first { event ->
                    matchesInventoryDelivery(event, targetFolderSet, expectedId)
                }
                val _ = delivered.complete(Unit)
            }
            trackSessionJob(listenerJob)
            try {
                sendAccept()
            } catch (t: Throwable) {
                listenerJob.cancel()
                throw t
            }
            val waitJob = scope.launch {
                val receivedLiveDelivery = try {
                    if (delivered.isCompleted) {
                        true
                    } else {
                        withTimeoutOrNull(inventoryOfferDeliveryTimeoutMs.coerceAtLeast(0L)) {
                            delivered.await()
                        } != null
                    }
                } finally {
                    listenerJob.cancel()
                }
                if (receivedLiveDelivery) return@launch
                markInventoryFolderStale(*normalizedTargetFolders.toTypedArray())
                for (folderId in normalizedTargetFolders) {
                    try {
                        fetchInventoryFolder(folderId, force = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        // Best-effort fallback refresh; folder remains stale for UI/manual retry.
                    }
                }
            }
            trackSessionJob(waitJob)
        }
    }

    fun addCircuitJob(job: Job) {
        with(session) {
            synchronized(jobsLock) {
                circuitJobs += job
            }
        }
    }

    fun replaceCircuitJobs(newJobs: List<Job>): List<Job> = with(session) {
        synchronized(jobsLock) {
            val previous = circuitJobs.toList()
            circuitJobs.clear()
            circuitJobs.addAll(newJobs)
            previous
        }
    }

    fun clearGroupSessionReadiness() {
        with(session) {
            val _ = groupSessionEpoch.incrementAndGet()
            startedGroupSessions.clear()
            _readyGroupSessions.value = emptySet()
        }
    }

    /** Discards any buffered reconnect continuity snapshot and pending group rejoins. */
    fun clearReconnectSnapshot() {
        with(session) {
            synchronized(reconnectSnapshotLock) {
                reconnectSnapshot = null
                pendingGroupRejoinIds = emptyList()
            }
            _reconnectSnapshotActive.value = false
            _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.EMPTY
        }
    }

    /** Clears preserved voice continuity, rejoin intent, and active call labels on terminal disconnect. */
    fun clearVoiceContinuity() {
        with(session) {
            voice.onDisconnected(preserveIntent = false)
            pendingOutgoingVoiceCall = null
            _activeVoiceChannelLabel.value = null
            _activeMultiagentCall.value = null
        }
    }

    fun resolvePendingLinkRequests(m: Incoming.UpdateCreateInventoryItem) {
        with(session) {
            if (pendingLinkRequests.isEmpty()) return
            if (m.items.isEmpty()) {
                if (!m.simApproved && m.transactionId != Messages.NULL_UUID) {
                    for (req in pendingLinkRequests.values.toList()) {
                        if (req.transactionId == m.transactionId && pendingLinkRequests.remove(req.callbackId, req)) {
                            req.deferred.complete(UdpLinkReply.Rejected)
                        }
                    }
                }
                return
            }
            for ((index, item) in m.items.withIndex()) {
                val itemCallbackId = m.callbackIds.getOrNull(index) ?: 0L
                val matched = when {
                    itemCallbackId != 0L -> pendingLinkRequests[itemCallbackId]?.takeIf { req ->
                        m.transactionId == Messages.NULL_UUID || req.transactionId == m.transactionId
                    }

                    m.transactionId != Messages.NULL_UUID -> pendingLinkRequests.values.firstOrNull {
                        it.transactionId == m.transactionId
                    }

                    else -> null
                } ?: if (m.transactionId != Messages.NULL_UUID) {
                    pendingLinkRequests.values.firstOrNull { it.transactionId == m.transactionId }
                } else {
                    null
                }
                if (matched != null && pendingLinkRequests.remove(matched.callbackId, matched)) {
                    val reply = if (!m.simApproved) {
                        UdpLinkReply.Rejected
                    } else {
                        UdpLinkReply.Approved(
                            item.id.takeIf { it != Messages.NULL_UUID && it != matched.targetId },
                        )
                    }
                    matched.deferred.complete(reply)
                }
            }
        }
    }

    fun applyInventoryFolderVersions(versions: Map<String, Int>) {
        with(session) {
            if (versions.isEmpty()) return
            val parsed = LinkedHashMap<UUID, Int>()
            for ((idStr, ver) in versions) {
                runCatching { UUID.fromString(idStr) }.getOrNull()?.let { parsed[it] = ver }
            }
            if (parsed.isEmpty()) return
            updateInventoryState { st, _ ->
                var changed = false
                val updated = HashMap(st.folders)
                for ((fid, ver) in parsed) {
                    val existing = updated[fid]
                    if (existing != null && ver > existing.version) {
                        updated[fid] = existing.copy(version = ver)
                        changed = true
                    }
                }
                if (changed) st.copy(folders = updated) else st
            }
        }
    }

    private fun incrementInventoryFolderVersion(folderIdStr: String) {
        with(session) {
            val fid = runCatching { UUID.fromString(folderIdStr) }.getOrNull() ?: return
            updateInventoryState { st, _ ->
                val existing = st.folders[fid] ?: return@updateInventoryState st
                st.copy(folders = st.folders + (fid to existing.copy(version = existing.version + 1)))
            }
            if (fid == currentOutfitFolderId()) {
                appearanceBakeCoordinator.markCofVersionStale()
            }
        }
    }

    fun setInventoryRepositoryForTest(repo: InventoryRepository?) {
        with(session) {
            synchronized(inventoryRepoLock) {
                inventoryRepoOverrideForTest = repo
            }
        }
    }

    fun inventoryRepository(): InventoryRepository {
        with(session) {
            inventoryRepoOverrideForTest?.let { return it }
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            synchronized(inventoryRepoLock) {
                val existing = cachedInventoryRepo
                if (existing != null && cachedInventoryAisUrl == aisUrl) {
                    return existing
                }
                val ais: AisOperations? = aisUrl?.let {
                    AisClient(
                        transport = HttpAisTransport(http),
                        capabilityUrl = it,
                        onFolderVersionsUpdated = ::applyInventoryFolderVersions,
                    )
                }
                val repo = InventoryRepository(
                    aisClient = ais,
                    udpDataSource = udpInventoryDataSource,
                    onUdpFolderMutated = ::incrementInventoryFolderVersion,
                )
                cachedInventoryRepo = repo
                cachedInventoryAisUrl = aisUrl
                return repo
            }
        }
    }

    fun resetInventoryRepository() {
        with(session) {
            synchronized(inventoryRepoLock) {
                cachedInventoryRepo = null
                cachedInventoryAisUrl = null
            }
        }
    }

    /** Applies the active account's persisted set of user-protected custom inventory folder UUIDs. */
    fun setUserProtectedFolderIds(ids: Set<UUID>) {
        with(session) {
            val snapshot = ids.toSet()
            updateInventoryState(folderIndexMaintained = true) { st, _ ->
                if (st.userProtectedFolderIds == snapshot) {
                    st
                } else {
                    st.copy(userProtectedFolderIds = snapshot)
                }
            }
        }
    }

    private fun requireMutableFolder(folderId: UUID): InventoryFolder {
        with(session) {
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            if (state.isLibraryFolder(folderId)) {
                val msg = "Library folder \"${existing.name}\" is read-only and cannot be modified."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.LibraryFolderReadOnly(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isSystemProtectedFolder(folderId)) {
                val msg = "System folder \"${existing.name}\" is protected and cannot be renamed, moved, or deleted."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.SystemFolderProtected(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isCurrentOutfitFolder(folderId)) {
                val msg = "Folders inside Current Outfit cannot be renamed, moved, or deleted."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.CurrentOutfitFoldersProtected,
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            if (state.isUserProtectedFolder(folderId)) {
                val msg = "Protected folder \"${existing.name}\" cannot be renamed, moved, deleted, or shared. Unprotect it first."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.UserFolderProtected(existing.name),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            val protectedDescendant = state.firstProtectedDescendant(folderId)
            if (protectedDescendant != null) {
                val msg = "Folder \"${existing.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be modified. Unprotect it first."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                            folderName = existing.name,
                            protectedChildName = protectedDescendant.name,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            return existing
        }
    }

    fun requireNotLibraryFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) {
        with(session) {
            if (_inventory.value.isLibraryFolder(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireNotTrashFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    ) {
        with(session) {
            val state = _inventory.value
            val trashId = state.trashFolderId()
            if ((trashId != null && folderId == trashId) || state.isFolderInTrash(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireNotLibraryItem(item: InventoryItem, message: String, typedReason: SessionNoticeReason) {
        with(session) {
            if (_inventory.value.isLibraryItem(item)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    fun requireEditableInventoryItem(
        item: InventoryItem,
        itemLabel: String,
    ): InventoryItem {
        with(session) {
            val itemKind = when (itemLabel) {
                "notecard" -> EditableInventoryItemKind.NOTECARD
                "script" -> EditableInventoryItemKind.SCRIPT
                else -> EditableInventoryItemKind.GESTURE
            }
            val inv = _inventory.value
            val resolved = inv.resolveItem(item)
            if (resolved.isLink) {
                val message = "This linked $itemLabel's original item is not loaded yet."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (inv.isLibraryItem(item) || inv.isLibraryItem(resolved)) {
                val message = "Library ${itemLabel}s are read-only. Copy the $itemLabel to your inventory before editing."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.LIBRARY_READ_ONLY,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                val message = "Restore this $itemLabel from Trash before editing."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.IN_TRASH,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            if (!resolved.canOwnerModify) {
                val message = "This $itemLabel is no-modify and cannot be edited."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = message,
                        typedReason = SessionNoticeReason.EditableInventoryItemError(
                            itemKind = itemKind,
                            issue = EditableInventoryItemIssue.NO_MODIFY,
                        ),
                    ),
                )
                throw IllegalArgumentException(message)
            }
            return resolved
        }
    }

    fun requireNotCurrentOutfitFolder(
        folderId: UUID,
        message: String,
        typedReason: SessionNoticeReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
    ) {
        with(session) {
            if (_inventory.value.isCurrentOutfitFolder(folderId)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    private fun requireItemNotInCurrentOutfit(item: InventoryItem, message: String, typedReason: SessionNoticeReason) {
        with(session) {
            if (_inventory.value.isItemInCurrentOutfit(item)) {
                _notices.tryEmit(ViewerNotice.Error(text = message, typedReason = typedReason))
                throw IllegalArgumentException(message)
            }
        }
    }

    /**
     * Returns the union of actively worn inventory item IDs across live [wornWearables],
     * live [wornAttachmentIds], and resolved `AT_LINK` targets inside the Current Outfit folder.
     */
    fun activeWornItemIds(inv: InventoryState = session._inventory.value): Set<UUID> = with(session) {
        inv.activeWornItemIds(
            wornWearables = wornWearables.value,
            wornAttachmentIds = wornAttachmentIds.value,
        )
    }

    private fun requireItemNotActivelyWorn(
        itemId: UUID,
        item: InventoryItem?,
        action: WornItemBlockedAction,
    ) {
        with(session) {
            val state = _inventory.value
            if (itemId in activeWornItemIds(state)) {
                val cleanName = item?.name?.takeIf { it.isNotBlank() }
                val (msg, typedReason) = when (action) {
                    WornItemBlockedAction.TRASH -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be moved to Trash. Take off or detach it first."
                        } else {
                            "Worn items cannot be moved to Trash. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotTrash(cleanName)
                    }

                    WornItemBlockedAction.DELETE,
                    WornItemBlockedAction.EMPTY,
                    -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be deleted. Take off or detach it first."
                        } else {
                            "Worn items cannot be deleted. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotDelete(cleanName)
                    }

                    WornItemBlockedAction.SHARE -> {
                        val text = if (cleanName != null) {
                            "\"$cleanName\" is currently worn and cannot be shared without copy permission. Take off or detach it first."
                        } else {
                            "Worn no-copy items cannot be shared. Take off or detach the worn item first."
                        }
                        text to SessionNoticeReason.WornItemCannotShare(cleanName)
                    }
                }
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
        }
    }

    private fun requireFolderHasNoWornDescendant(
        folder: InventoryFolder,
        action: WornItemBlockedAction,
    ) {
        with(session) {
            val state = _inventory.value
            val activeWorn = activeWornItemIds(state)
            val wornDescendant = if (action == WornItemBlockedAction.SHARE) {
                state.firstWornNoCopyDescendantItem(folder.id, activeWorn)
            } else {
                state.firstWornDescendantItem(folder.id, activeWorn)
            }
            if (wornDescendant != null) {
                val verb = when (action) {
                    WornItemBlockedAction.TRASH -> "moved to Trash"
                    WornItemBlockedAction.DELETE -> "deleted"
                    WornItemBlockedAction.EMPTY -> "emptied"
                    WornItemBlockedAction.SHARE -> "shared"
                }
                val msg = "Folder \"${folder.name}\" contains worn item \"${wornDescendant.name}\" and cannot be $verb. Take off or detach it first."
                val typedReason = SessionNoticeReason.AncestorContainsWornItem(
                    folderName = folder.name,
                    wornItemName = wornDescendant.name,
                    action = action,
                )
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
        }
    }

    /** Lazily hydrate both the `Favorites` (`typeDefault == 23`) and `Landmarks` (`typeDefault == 3`) folders. */
    suspend fun ensurePlacesFoldersLoaded() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            if (favoritesFolderId() == null || landmarksFolderId() == null) {
                val rootId = _inventory.value.rootId
                if (rootId != null) {
                    ensureInventoryFolderLoaded(rootId)
                }
            }
            favoritesFolderId()?.let { ensureInventoryFolderLoaded(it) }
            landmarksFolderId()?.let { ensureInventoryFolderLoaded(it) }
        }
    }

    /** Fire-and-forget wrapper for [ensurePlacesFoldersLoaded] safe to call from UI effects. */
    fun loadPlacesFolders() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            scope.launch {
                try {
                    ensurePlacesFoldersLoaded()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Non-fatal: Places UI falls back to already-loaded inventory items.
                }
            }
        }
    }

    /**
     * Lazily hydrate a personal landmark subfolder on demand when expanded in Places.
     * Rejects Library and Trash folders and returns `false` when disconnected.
     */
    suspend fun ensureLandmarkSubfolderLoaded(folderId: UUID): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            val inv = _inventory.value
            val trashId = inv.trashFolderId()
            if (inv.isLibraryFolder(folderId) || folderId == trashId || inv.isFolderInTrash(folderId)) {
                return false
            }
            return ensureInventoryFolderLoaded(folderId)
        }
    }

    /** Fire-and-forget wrapper for [ensureLandmarkSubfolderLoaded] safe to call from UI clicks. */
    fun loadLandmarkSubfolder(folderId: UUID) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            scope.launch {
                try {
                    val _ = ensureLandmarkSubfolderLoaded(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Non-fatal: Places UI preserves current folder state.
                }
            }
        }
    }

    /** Copy a landmark into the `Favorites` folder (`typeDefault == 23`) if not already pinned. */
    suspend fun pinLandmarkToFavoritesAsync(itemId: UUID): UUID? {
        with(session) {
            requireConnected()
            ensurePlacesFoldersLoaded()
            val inv = _inventory.value
            val favId = favoritesFolderId(inv)
                ?: throw IllegalStateException("This grid has no Favorites folder.")
            val source = inv.findItem(itemId)
                ?: throw IllegalArgumentException("Landmark not found: $itemId")
            if (source.parentId == favId) return source.id
            val sourceAssetId = inv.resolveItem(source).assetId
            val existingFav = inv.items[favId].orEmpty().firstOrNull { fav ->
                val favResolved = inv.resolveItem(fav)
                fav.id == source.id ||
                    (sourceAssetId != null && favResolved.assetId == sourceAssetId) ||
                    (sourceAssetId == null && fav.name.equals(source.name, ignoreCase = true))
            }
            if (existingFav != null) return existingFav.id
            return copyInventoryItemAsync(source.id, favId, newName = source.name)
        }
    }

    fun pinLandmarkToFavorites(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    pinLandmarkToFavoritesAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not pin landmark to Favorites", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.PIN_FAVORITE, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /**
     * Remove a landmark from the `Favorites` folder (`typeDefault == 23`).
     * Moves the Favorites entry to Trash if another copy exists outside Favorites,
     * or moves it into `Landmarks` (`typeDefault == 3`) if it only existed in Favorites.
     */
    suspend fun unpinLandmarkFromFavoritesAsync(itemId: UUID): Boolean {
        with(session) {
            requireConnected()
            ensurePlacesFoldersLoaded()
            val inv = _inventory.value
            val favId = favoritesFolderId(inv) ?: return false
            val favItems = inv.items[favId].orEmpty()
            val directMatch = favItems.firstOrNull { it.id == itemId }
            val targetItem = directMatch ?: run {
                val source = inv.findItem(itemId) ?: return false
                val sourceAssetId = inv.resolveItem(source).assetId
                favItems.firstOrNull { fav ->
                    val favResolved = inv.resolveItem(fav)
                    (sourceAssetId != null && favResolved.assetId == sourceAssetId) ||
                        (sourceAssetId == null && fav.name.equals(source.name, ignoreCase = true))
                }
            } ?: return false

            val resolvedAsset = inv.resolveItem(targetItem).assetId
            val trashId = inv.trashFolderId()
            val existsOutsideFavorites = inv.items.any { (folderId, list) ->
                folderId != favId &&
                    folderId != trashId &&
                    !inv.isFolderInTrash(folderId) &&
                    !inv.isLibraryFolder(folderId) &&
                    list.any { other ->
                        other.id != targetItem.id &&
                            !inv.isItemInTrash(other) &&
                            !inv.isLibraryItem(other) &&
                            inv.effectiveAssetType(other) == FT_LANDMARK &&
                            (
                                (resolvedAsset != null && inv.resolveItem(other).assetId == resolvedAsset) ||
                                    (resolvedAsset == null && other.name.equals(targetItem.name, ignoreCase = true))
                                )
                    }
            }
            val destFolder = when {
                existsOutsideFavorites && trashId != null -> trashId
                !existsOutsideFavorites -> landmarksFolderId(inv) ?: trashId
                else -> null
            }
            if (destFolder != null && destFolder != favId) {
                if (destFolder == trashId) {
                    trashInventoryItemAsync(targetItem.id)
                } else {
                    moveInventoryItemAsync(targetItem.id, destFolder)
                }
            } else {
                removeInventoryItemAsync(targetItem.id)
            }
            return true
        }
    }

    fun unpinLandmarkFromFavorites(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    unpinLandmarkFromFavoritesAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not unpin landmark from Favorites", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.UNPIN_FAVORITE, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /** Resolve the resident's preferred destination folder for an incoming asset type, falling back to inventory root. */
    fun defaultFolderForAssetType(assetType: Int): UUID {
        with(session) {
            val inv = _inventory.value
            if (assetType == 8) return inv.rootId ?: UUID(0, 0)
            if (assetType >= 0) {
                inv.personalSystemFolderId(assetType)?.let { return it }
            }
            if (assetType == 49) {
                inv.personalSystemFolderId(6)?.let { return it }
            }
            return inv.rootId ?: UUID(0, 0)
        }
    }

    suspend fun createInventoryFolderAsync(parentId: UUID, name: String, folderType: Int = -1): UUID {
        with(session) {
            requireConnected()
            requireNotLibraryFolder(parentId, "Cannot create folders inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.FOLDER))
            requireNotCurrentOutfitFolder(parentId, "Cannot create folders inside Current Outfit.")
            val clean = name.trim().ifBlank { "New Folder" }.take(63)
            val fallbackId = UUID.randomUUID()
            val returnedIdStr = inventoryRepository()
                .createFolder(parentId.toString(), clean, folderType = folderType, preferredFolderId = fallbackId)
            val newId = UUID.fromString(returnedIdStr)
            require(newId != parentId) { "Inventory service returned the parent as the new folder ID." }
            recordLocalInventoryIds(fallbackId, newId)
            updateInventoryState { st, _ ->
                st.copy(
                    folders = st.folders + (newId to InventoryFolder(newId, parentId, clean, folderType, 0)),
                    items = st.items + (newId to st.items[newId].orEmpty()),
                    loaded = st.loaded + newId,
                )
            }
            return newId
        }
    }

    fun createInventoryFolder(parentId: UUID, name: String): UUID {
        with(session) {
            requireConnected()
            requireNotLibraryFolder(parentId, "Cannot create folders inside the Library.", SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.FOLDER))
            requireNotCurrentOutfitFolder(parentId, "Cannot create folders inside Current Outfit.")
            val pendingId = UUID.randomUUID()
            recordLocalInventoryIds(pendingId)
            scope.launch {
                try {
                    val clean = name.trim().ifBlank { "New Folder" }.take(63)
                    val returnedIdStr = inventoryRepository()
                        .createFolder(parentId.toString(), clean, folderType = -1, preferredFolderId = pendingId)
                    val newId = UUID.fromString(returnedIdStr)
                    require(newId != parentId) { "Inventory service returned the parent as the new folder ID." }
                    recordLocalInventoryIds(pendingId, newId)
                    updateInventoryState { st, _ ->
                        st.copy(
                            folders = st.folders + (newId to InventoryFolder(newId, parentId, clean, -1, 0)),
                            items = st.items + (newId to st.items[newId].orEmpty()),
                            loaded = st.loaded + newId,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not create folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.CREATE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
            return pendingId
        }
    }

    suspend fun renameInventoryFolderAsync(folderId: UUID, newName: String) {
        with(session) {
            requireConnected()
            val clean = newName.trim().take(63)
            require(clean.isNotEmpty()) { "Folder name cannot be blank" }
            val existing = requireMutableFolder(folderId)
            inventoryRepository().renameFolder(
                folderId = folderId.toString(),
                parentId = (existing.parentId ?: UUID(0L, 0L)).toString(),
                newName = clean,
                folderType = existing.typeDefault,
            )
            updateInventoryState { st, _ ->
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(name = clean)))
            }
        }
    }

    fun renameInventoryFolder(folderId: UUID, newName: String) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    renameInventoryFolderAsync(folderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not rename folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /**
     * Updates or clears an inventory folder's synced AISv3 thumbnail (`thumbnail.asset_id`).
     * Returns `true` when persisted to the grid via AISv3, or `false` when AISv3 is unavailable
     * on the current grid (e.g. OpenSim or legacy grids).
     */
    suspend fun updateInventoryFolderThumbnailAsync(
        folderId: UUID,
        thumbnailId: UUID?,
    ): Boolean {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            require(!state.isLibraryFolder(folderId)) { "Library folders are read-only and cannot be modified." }
            require(!state.isFolderInTrash(folderId) && folderId != state.trashFolderId()) {
                "Move this folder out of Trash before changing its thumbnail."
            }
            // A BoM sentinel names no thumbnail texture: clear like the null
            // UUID instead of persisting/storing it. Blank/invisible stay real.
            val effectiveThumb = thumbnailId?.takeUnless {
                it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
            }
            val result = inventoryRepository().updateCategoryThumbnail(
                folderId = folderId.toString(),
                thumbnailId = effectiveThumb,
            )
            if (!result.usedAis) {
                return false
            }
            updateInventoryState { st, _ ->
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(thumbnailId = effectiveThumb)))
            }
            return true
        }
    }

    /**
     * Updates or clears an inventory item's synced AISv3 thumbnail (`thumbnail.asset_id`).
     * Returns `true` when persisted to the grid via AISv3, or `false` when AISv3 is unavailable
     * on the current grid.
     */
    suspend fun updateInventoryItemThumbnailAsync(
        itemId: UUID,
        thumbnailId: UUID?,
    ): Boolean {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val currentItem = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be modified.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.MODIFY))
            require(!currentItem.isLink) { "Inventory links are read-only and cannot be modified." }
            require(!state.isItemInTrash(currentItem)) { "Move this item out of Trash before changing its thumbnail." }
            require(!state.isItemInCurrentOutfit(currentItem)) { "Items in Current Outfit cannot be modified directly." }
            val effectiveThumb = thumbnailId?.takeUnless {
                it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
            }
            val result = inventoryRepository().updateItemThumbnail(
                itemId = itemId.toString(),
                thumbnailId = effectiveThumb,
            )
            if (!result.usedAis) {
                return false
            }
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) it.copy(thumbnailId = effectiveThumb) else it }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
            return true
        }
    }

    fun requireValidInventoryDestination(
        destinationFolderId: UUID,
        movingFolderId: UUID? = null,
        allowTrash: Boolean = false,
    ) {
        with(session) {
            val state = _inventory.value
            val reason = state.destinationValidationReason(
                destinationFolderId = destinationFolderId,
                movingFolderId = movingFolderId,
                allowTrash = allowTrash,
            )
            val error = state.destinationValidationError(
                destinationFolderId = destinationFolderId,
                movingFolderId = movingFolderId,
                allowTrash = allowTrash,
            )
            if (error != null && reason != null) {
                _notices.tryEmit(ViewerNotice.Error(text = error, typedReason = reason))
                throw IllegalArgumentException(error)
            }
        }
    }

    private suspend fun reconcileCofFolderLinksForRemovedFolders(affectedFolderIds: Set<UUID>) {
        with(session) {
            if (affectedFolderIds.isEmpty() || tearingDown || _state.value != ConnectionState.CONNECTED) return
            val inv = _inventory.value
            val cofId = inv.currentOutfitFolderId() ?: return
            if (cofId in inv.loaded) {
                val hasMatchingLink = inv.items[cofId].orEmpty().any { entry ->
                    entry.assetType == AT_LINK_FOLDER &&
                        entry.assetId != null &&
                        entry.assetId in affectedFolderIds
                }
                if (!hasMatchingLink) return
            }
            appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                val _ = cofCoordinator.removeFolderLinksMatching(affectedFolderIds)
            }
        }
    }

    suspend fun moveInventoryFolderInternal(
        folderId: UUID,
        newParentId: UUID,
        allowTrash: Boolean,
        reconcileCofLinks: Boolean = true,
    ): Set<UUID> {
        with(session) {
            requireConnected()
            val existing = requireMutableFolder(folderId)
            if (allowTrash) {
                requireFolderHasNoWornDescendant(existing, WornItemBlockedAction.TRASH)
            }
            requireValidInventoryDestination(
                destinationFolderId = newParentId,
                movingFolderId = folderId,
                allowTrash = allowTrash,
            )
            if (existing.parentId == newParentId) return emptySet()
            inventoryRepository().moveCategory(
                folderId = folderId.toString(),
                targetFolderId = newParentId.toString(),
                sourceParentFolderId = existing.parentId.toString(),
            )
            var affectedTrashFolderIds: Set<UUID> = emptySet()
            updateInventoryState { st, _ ->
                val trashId = st.trashFolderId()
                val movingToTrash = trashId != null && (newParentId == trashId || st.isFolderInTrash(newParentId))
                if (movingToTrash) {
                    affectedTrashFolderIds = st.subtreeFolderIds(folderId)
                }
                val latest = st.folders[folderId] ?: existing
                st.copy(folders = st.folders + (folderId to latest.copy(parentId = newParentId)))
            }
            if (reconcileCofLinks && affectedTrashFolderIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(affectedTrashFolderIds)
            }
            return affectedTrashFolderIds
        }
    }

    fun moveInventoryFolder(folderId: UUID, newParentId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    moveInventoryFolderAsync(folderId, newParentId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun trashInventoryFolderAsync(folderId: UUID) {
        with(session) {
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            val _ = moveInventoryFolderInternal(folderId, trash, allowTrash = true)
        }
    }

    suspend fun removeInventoryFolderInternal(
        folderId: UUID,
        reconcileCofLinks: Boolean,
    ): Set<UUID> {
        with(session) {
            requireConnected()
            val existing = requireMutableFolder(folderId)
            requireFolderHasNoWornDescendant(existing, WornItemBlockedAction.DELETE)
            val preDeleteSubtreeIds = _inventory.value.subtreeFolderIds(folderId)
            inventoryRepository().deleteFolder(
                folderId = folderId.toString(),
                parentFolderId = existing.parentId.toString(),
            )
            var removedIds: Set<UUID> = emptySet()
            updateInventoryState { st, index ->
                removedIds = preDeleteSubtreeIds + st.subtreeFolderIds(folderId)
                for (fid in removedIds) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                st.copy(
                    folders = st.folders - removedIds,
                    items = st.items - removedIds,
                    loaded = st.loaded - removedIds,
                )
            }
            if (reconcileCofLinks && removedIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(removedIds)
            }
            return removedIds
        }
    }

    fun removeInventoryFolder(folderId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    removeInventoryFolderAsync(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not delete folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun renameInventoryItemAsync(itemId: UUID, newName: String) {
        with(session) {
            requireConnected()
            val clean = newName.trim().take(63)
            require(clean.isNotEmpty()) { "Item name cannot be blank" }
            val currentItem = _inventory.value.items.values.asSequence().flatten().firstOrNull { it.id == itemId }
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be renamed.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.RENAME))
            requireItemNotInCurrentOutfit(currentItem, "Items in Current Outfit cannot be renamed directly.", SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.RENAME))
            inventoryRepository().renameItem(
                itemId = itemId.toString(),
                currentFolderId = currentItem.parentId.toString(),
                newName = clean,
            )
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) it.copy(name = clean) else it }
                            .sortedBy { it.name.lowercase() }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
        }
    }

    fun renameInventoryItem(itemId: UUID, newName: String) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    renameInventoryItemAsync(itemId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not rename item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    /**
     * Update an inventory item's description, permissions, and/or sale settings via AISv3
     * `PATCH /item/{itemId}` with automatic UDP `UpdateInventoryItem` fallback.
     * Rejects read-only targets (Library, links, Trash, Current Outfit), enforces
     * [InventoryItem.effectiveAllowedMask] clamping, and enforces Second Life's Next-Owner
     * Copy-or-Transfer invariant so invalid permission masks are never sent to the grid.
     */
    suspend fun updateInventoryItemPropertiesAsync(
        itemId: UUID,
        update: InventoryItemPropertiesUpdate,
    ): InventoryItem {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val currentItem = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(currentItem, "Library items are read-only and cannot be modified.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.MODIFY))
            require(!currentItem.isLink) { "Inventory links are read-only and cannot be modified." }
            require(!state.isItemInTrash(currentItem)) { "Move this item out of Trash before editing its properties." }
            require(!state.isItemInCurrentOutfit(currentItem)) { "Items in Current Outfit cannot be modified directly." }
            val allowed = currentItem.effectiveAllowedMask()
            val cleanName = update.name?.trim()?.take(63)?.takeIf { it.isNotEmpty() }
            val cleanDescription = update.description?.take(127)
            val clampedNextOwner = update.nextOwnerMask?.let { requested ->
                val clamped = (requested and allowed) or (currentItem.nextOwnerMask and InventoryPermissions.PERM_CMT.inv())
                val allowedCopyOrTransfer = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER
                if ((allowed and allowedCopyOrTransfer) != 0L) {
                    require((clamped and allowedCopyOrTransfer) != 0L) {
                        "Next-owner permissions must keep either Copy or Transfer enabled."
                    }
                }
                clamped
            }
            val clampedGroup = update.groupMask?.let { requested ->
                (requested and allowed) or (currentItem.groupMask and InventoryPermissions.PERM_CMT.inv())
            }
            val clampedEveryone = update.everyoneMask?.let { requested ->
                (requested and allowed) or (currentItem.everyoneMask and InventoryPermissions.PERM_CMT.inv())
            }
            val validatedSaleType = update.saleType?.also {
                require(it in InventorySaleType.NOT_FOR_SALE..InventorySaleType.CONTENTS) {
                    "Invalid sale type: $it"
                }
            }
            val validatedSalePrice = update.salePrice?.also {
                require(it >= 0) { "Sale price cannot be negative" }
            }
            val effectiveThumbnailId = when {
                update.clearThumbnail -> null

                update.thumbnailId != null -> update.thumbnailId.takeUnless {
                    it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
                }

                else -> currentItem.thumbnailId
            }
            val sanitizedUpdate = InventoryItemPropertiesUpdate(
                name = cleanName,
                description = cleanDescription,
                nextOwnerMask = clampedNextOwner,
                groupMask = clampedGroup,
                everyoneMask = clampedEveryone,
                saleType = validatedSaleType,
                salePrice = validatedSalePrice,
                groupId = update.groupId,
                groupOwned = update.groupOwned,
                thumbnailId = if (update.clearThumbnail) {
                    null
                } else {
                    update.thumbnailId?.takeUnless {
                        it == Messages.NULL_UUID || AvatarTextureSlots.isBomSentinel(it)
                    }
                },
                clearThumbnail = update.clearThumbnail || update.thumbnailId == Messages.NULL_UUID ||
                    (update.thumbnailId?.let { AvatarTextureSlots.isBomSentinel(it) } == true),
            )
            val candidate = currentItem.copy(
                name = cleanName ?: currentItem.name,
                description = cleanDescription ?: currentItem.description,
                nextOwnerMask = clampedNextOwner ?: currentItem.nextOwnerMask,
                groupMask = clampedGroup ?: currentItem.groupMask,
                everyoneMask = clampedEveryone ?: currentItem.everyoneMask,
                saleType = validatedSaleType ?: currentItem.saleType,
                salePrice = validatedSalePrice ?: currentItem.salePrice,
                groupId = update.groupId ?: currentItem.groupId,
                groupOwned = update.groupOwned ?: currentItem.groupOwned,
                thumbnailId = effectiveThumbnailId,
            )
            val updatedItem = candidate.withRecomputedCrc32()
            inventoryRepository().updateItemProperties(updatedItem, sanitizedUpdate)
            updateInventoryState { st, _ ->
                val updatedItems = st.items.mapValues { (_, list) ->
                    if (list.any { it.id == itemId }) {
                        list.map { if (it.id == itemId) updatedItem else it }
                            .sortedBy { it.name.lowercase() }
                    } else {
                        list
                    }
                }
                st.copy(items = updatedItems)
            }
            return updatedItem
        }
    }

    fun requireRlvaCanShare(recipientId: UUID? = null) {
        with(session) {
            if (!rlva.canShare(recipientId)) {
                val msg = "Sharing inventory is blocked by RLVa restrictions."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaShareRestricted))
                throw IllegalStateException(msg)
            }
        }
    }

    /**
     * Send an outbound inventory offer (`ImDialog.INVENTORY_OFFERED`) for a single transferable item
     * to [recipientId], matching Official Viewer `llgiveinventory.cpp`.
     *
     * Rejects links, trashed items, no-transfer items, and null/self recipients.
     * Generates a fresh transaction UUID for each offer and removes no-copy items from local
     * [inventory] state immediately after sending.
     */
    fun shareInventoryItem(itemId: UUID, recipientId: UUID, recipientName: String = ""): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this item." }
            requireRlvaCanShare(recipientId)
            val state = _inventory.value
            val item = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireNotLibraryItem(item, "Library items cannot be shared directly. Copy the item to your inventory first.", SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.SHARE))
            require(!item.isLink) { "Inventory links cannot be shared directly." }
            require(item.canOwnerTransfer) { "This item is not transferable." }
            require(!state.isItemInTrash(item)) { "Move this item out of Trash before sharing it." }
            require(!state.isItemInCurrentOutfit(item)) { "Items in Current Outfit cannot be shared directly." }
            if (!item.canOwnerCopy) {
                requireItemNotActivelyWorn(item.id, item, WornItemBlockedAction.SHARE)
            }
            val activeCircuit = circuit ?: throw IllegalStateException("Not connected to a simulator.")
            val offerSessionId = UUID.randomUUID()
            val bucket = Messages.encodeInventoryOfferBucket(item.assetType, item.id)
            activeCircuit.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = login?.fullName ?: selfName ?: "",
                    toId = recipientId,
                    text = item.name,
                    dialog = ImDialog.INVENTORY_OFFERED,
                    sessionIdForIm = offerSessionId,
                    binaryBucket = bucket,
                ),
            )
            if (!item.canOwnerCopy) {
                updateInventoryState { st, index ->
                    index.remove(item.id)
                    st.copy(items = st.items.mapValues { (_, list) -> list.filterNot { it.id == item.id } })
                }
            }
            val targetLabel = recipientName.ifBlank { names[recipientId] ?: "resident" }
            system("Offered \"${item.name}\" to $targetLabel")
            return offerSessionId
        }
    }

    /**
     * Send an outbound inventory offer (`ImDialog.INVENTORY_OFFERED`, `AT_CATEGORY = 8`) for a
     * non-protected user folder to [recipientId].
     *
     * Requires every folder in the subtree rooted at [folderId] to be loaded so inventory links
     * and non-transferable items cannot bypass validation. Call [shareInventoryFolderAsync] to
     * prefetch unloaded subfolders automatically before sending the offer.
     */
    fun shareInventoryFolder(folderId: UUID, recipientId: UUID, recipientName: String = ""): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this folder." }
            requireRlvaCanShare(recipientId)
            val folder = requireMutableFolder(folderId)
            val state = _inventory.value
            require(!state.isFolderInTrash(folderId)) {
                "Move this folder out of Trash before sharing it."
            }
            val initialSubtreeIds = state.subtreeFolderIds(folder.id)
            val unloadedFolderIds = ArrayList<UUID>()
            for (fid in initialSubtreeIds) {
                if (fid !in state.loaded) {
                    unloadedFolderIds.add(fid)
                }
                for (item in state.items[fid].orEmpty()) {
                    require(!item.isLink) { "Folders containing inventory links cannot be shared directly." }
                    require(item.canOwnerTransfer) { "Folders containing non-transferable items cannot be shared." }
                }
            }
            requireFolderHasNoWornDescendant(folder, WornItemBlockedAction.SHARE)
            check(unloadedFolderIds.isEmpty()) {
                "Folder contents are not fully loaded yet. Load all subfolders before sharing."
            }
            val activeCircuit = circuit ?: throw IllegalStateException("Not connected to a simulator.")
            val activeLogin = login ?: throw IllegalStateException("Not connected to a simulator.")
            val offerSessionId = UUID.randomUUID()
            val bucket = Messages.encodeInventoryOfferBucket(assetType = 8, objectId = folder.id)
            activeCircuit.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = activeLogin.fullName,
                    toId = recipientId,
                    text = folder.name,
                    dialog = ImDialog.INVENTORY_OFFERED,
                    sessionIdForIm = offerSessionId,
                    binaryBucket = bucket,
                ),
            )
            updateInventoryState { st, index ->
                val subtreeIds = st.subtreeFolderIds(folder.id)
                var changed = false
                val updatedItems = st.items.mapValues { (fid, list) ->
                    if (fid !in subtreeIds) {
                        list
                    } else {
                        list.filter { item ->
                            if (!item.isLink && item.canOwnerTransfer && !item.canCopy) {
                                if (index[item.id] == fid) index.remove(item.id)
                                changed = true
                                false
                            } else {
                                true
                            }
                        }
                    }
                }
                if (changed) st.copy(items = updatedItems) else st
            }
            val targetLabel = recipientName.ifBlank { names[recipientId] ?: "resident" }
            system("Offered folder \"${folder.name}\" to $targetLabel")
            return offerSessionId
        }
    }

    /**
     * Load any unloaded subfolders under [folderId], validate every descendant item for inventory
     * links and transfer permission, and send an outbound inventory offer
     * (`ImDialog.INVENTORY_OFFERED`, `AT_CATEGORY = 8`) to [recipientId].
     */
    suspend fun shareInventoryFolderAsync(
        folderId: UUID,
        recipientId: UUID,
        recipientName: String = "",
    ): UUID {
        with(session) {
            requireConnected()
            require(recipientId != Messages.NULL_UUID) { "Recipient UUID cannot be null." }
            require(recipientId != agentId) { "Choose another resident to receive this folder." }
            requireRlvaCanShare(recipientId)
            val folder = requireMutableFolder(folderId)
            val initialState = _inventory.value
            require(!initialState.isFolderInTrash(folderId)) {
                "Move this folder out of Trash before sharing it."
            }
            for (fid in initialState.subtreeFolderIds(folderId)) {
                for (item in initialState.items[fid].orEmpty()) {
                    require(!item.isLink) { "Folders containing inventory links cannot be shared directly." }
                    require(item.canOwnerTransfer) { "Folders containing non-transferable items cannot be shared." }
                }
            }
            requireFolderHasNoWornDescendant(folder, WornItemBlockedAction.SHARE)
            val sharePins = LinkedHashSet<UUID>()
            return try {
                fetchInventorySubtreesInternal(listOf(folderId), sharePins)
                shareInventoryFolder(folderId, recipientId, recipientName)
            } finally {
                releaseSubtreePrefetchPinsAndEvict(sharePins)
            }
        }
    }

    suspend fun moveInventoryItemInternal(
        itemId: UUID,
        newFolderId: UUID,
        newName: String = "",
        allowTrash: Boolean,
        deferredActiveRefreshes: MutableSet<UUID>? = null,
    ) {
        with(session) {
            requireConnected()
            val source = _inventory.value.findItem(itemId)
            source?.let {
                requireNotLibraryItem(
                    it,
                    if (allowTrash) {
                        "Library items are read-only and cannot be moved to Trash."
                    } else {
                        "Library items are read-only and cannot be moved."
                    },
                    SessionNoticeReason.LibraryItemReadOnly(
                        if (allowTrash) LibraryItemAction.MOVE_TO_TRASH else LibraryItemAction.MOVE,
                    ),
                )
                requireItemNotInCurrentOutfit(
                    it,
                    if (allowTrash) {
                        "Items in Current Outfit cannot be moved to Trash directly. Take off or detach the worn item instead."
                    } else {
                        "Items in Current Outfit cannot be moved directly."
                    },
                    SessionNoticeReason.CurrentOutfitItemProtected(
                        if (allowTrash) CurrentOutfitItemAction.MOVE_TO_TRASH else CurrentOutfitItemAction.MOVE,
                    ),
                )
            }
            if (allowTrash) {
                requireItemNotActivelyWorn(itemId, source, WornItemBlockedAction.TRASH)
            }
            requireValidInventoryDestination(
                destinationFolderId = newFolderId,
                allowTrash = allowTrash,
            )
            val cleanName = newName.trim().take(63)
            inventoryRepository().moveItem(
                itemId = itemId.toString(),
                targetFolderId = newFolderId.toString(),
                newName = cleanName,
                sourceParentFolderId = source?.parentId?.toString(),
            )
            var shouldRefreshActiveDestination = false
            updateInventoryState { st, index ->
                var moved: InventoryItem? = null
                val stripped = st.items.mapValues { (_, list) ->
                    val hit = list.firstOrNull { it.id == itemId }
                    if (hit != null) {
                        moved = hit.copy(parentId = newFolderId, name = cleanName.ifBlank { hit.name }).withRecomputedCrc32()
                        list.filterNot { it.id == itemId }
                    } else {
                        list
                    }
                }
                val item = moved
                if (item != null) {
                    index[itemId] = newFolderId
                    val dest = (stripped[newFolderId].orEmpty() + item).sortedBy { it.name.lowercase() }
                    st.copy(items = stripped + (newFolderId to dest))
                } else if (newFolderId in st.loaded) {
                    shouldRefreshActiveDestination = lastOpenedFolderId == newFolderId
                    st.copy(loaded = st.loaded - newFolderId)
                } else {
                    st
                }
            }
            if (shouldRefreshActiveDestination) {
                if (deferredActiveRefreshes != null) {
                    val _ = deferredActiveRefreshes.add(newFolderId)
                } else {
                    scheduleActiveInventoryFolderRefresh(newFolderId)
                }
            }
        }
    }

    private fun scheduleActiveInventoryFolderRefresh(folderId: UUID) {
        with(session) {
            val job = scope.launch {
                try {
                    val shouldRefresh = synchronized(inventoryLock) {
                        lastOpenedFolderId == folderId && folderId !in _inventory.value.loaded
                    }
                    if (!shouldRefresh) return@launch
                    fetchInventoryFolder(folderId, force = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort background refresh; destination remains invalidated in st.loaded for retry.
                }
            }
            trackSessionJob(job)
        }
    }

    fun moveInventoryItem(itemId: UUID, newFolderId: UUID, newName: String = "") {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    moveInventoryItemAsync(itemId, newFolderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not move item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.MOVE_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun copyInventoryItemAsync(itemId: UUID, targetFolderId: UUID, newName: String = ""): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val source = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            requireItemNotInCurrentOutfit(source, "Items in Current Outfit cannot be copied directly.", SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.COPY))
            if (state.isItemInTrash(source)) {
                val msg = "Restore \"${source.name}\" from Trash before copying it."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(source.name, TrashBlockedAction.COPY)))
                throw IllegalArgumentException(msg)
            }
            if (source.isLink) {
                val msg = "Cannot copy inventory link \"${source.name}\"."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CannotCopyInventoryLink(source.name)))
                throw IllegalArgumentException(msg)
            }
            if (!source.canOwnerCopy) {
                val msg = "Cannot copy \"${source.name}\" because you do not have copy permission."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NoCopyPermission(source.name)))
                throw IllegalArgumentException(msg)
            }
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            val isLibrarySource = state.isLibraryItem(source)
            val sourceOwnerId = if (isLibrarySource) {
                state.libraryOwnerId
                    ?: source.ownerId.takeUnless { it == Messages.NULL_UUID }
                    ?: agentId
            } else {
                agentId
            }
            val cleanName = newName.trim().take(63)
            val expectedName = cleanName.ifBlank { source.name }
            val beforeIds = _inventory.value.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val returnedIdStr = inventoryRepository()
                .copyItem(itemId.toString(), targetFolderId.toString(), cleanName, oldAgentId = sourceOwnerId)
            val copiedId = returnedIdStr
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?.takeIf { it != Messages.NULL_UUID && it != itemId && it != targetFolderId }
            if (copiedId != null) {
                recordLocalInventoryIds(copiedId)
                val copiedItem = source.copy(
                    id = copiedId,
                    parentId = targetFolderId,
                    name = expectedName,
                    ownerId = if (isLibrarySource) agentId else source.ownerId,
                ).withRecomputedCrc32()
                updateInventoryState { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val resolvedItem = currentDest.firstOrNull { it.id == copiedId } ?: copiedItem
                    val dest = (currentDest.filterNot { it.id == copiedId } + resolvedItem)
                        .sortedBy { it.name.lowercase() }
                    index[copiedId] = targetFolderId
                    st.copy(items = st.items + (targetFolderId to dest))
                }
                return copiedId
            }
            var refreshError: Throwable? = null
            try {
                fetchInventoryFolder(targetFolderId, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                refreshError = t
            }
            val candidates = _inventory.value.items[targetFolderId].orEmpty().filter { candidate ->
                candidate.id != Messages.NULL_UUID &&
                    candidate.id != source.id &&
                    candidate.id != targetFolderId &&
                    candidate.id !in beforeIds &&
                    candidate.assetType == source.assetType &&
                    (source.assetId == null || candidate.assetId == null || candidate.assetId == source.assetId)
            }
            val matched = candidates.firstOrNull { it.name.equals(expectedName, ignoreCase = true) }
                ?: candidates.firstOrNull { it.name.equals(source.name, ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw java.io.IOException(
                    "Server did not confirm inventory copy of \"${source.name}\".",
                    refreshError,
                )
            recordLocalInventoryIds(matched.id)
            return matched.id
        }
    }

    fun copyInventoryItem(itemId: UUID, targetFolderId: UUID, newName: String = "") {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    copyInventoryItemAsync(itemId, targetFolderId, newName)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not copy item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.COPY_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    @JvmName("copyInventoryItemIdsBatchAsync")
    suspend fun copyInventoryItemsBatchAsync(
        itemIds: List<UUID>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult = with(session) {
        copyInventoryItemsBatchAsync(
            requests = itemIds.map { InventoryCopyBatchRequest(itemId = it) },
            targetFolderId = targetFolderId,
        )
    }

    /**
     * Copies multiple inventory items into [targetFolderId] with bounded UDP concurrency
     * ([LIBRARY_OUTFIT_COPY_CONCURRENCY]), a single coalesced [updateInventoryState] commit for
     * directly confirmed copies, and at most one deferred [fetchInventoryFolder] when any copy
     * reply omits a confirmed UUID. Per-item validation and transport errors are isolated so one
     * invalid or rejected item never aborts other items in the batch.
     */
    suspend fun copyInventoryItemsBatchAsync(
        requests: List<InventoryCopyBatchRequest>,
        targetFolderId: UUID,
    ): InventoryCopyBatchResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            if (requests.isEmpty()) return InventoryCopyBatchResult(emptyList())

            val initialState = _inventory.value
            val outcomes = arrayOfNulls<InventoryCopyBatchOutcome>(requests.size)
            val validRequests = ArrayList<ValidatedBatchCopyRequest>(requests.size)

            for (index in requests.indices) {
                val req = requests[index]
                try {
                    val source = initialState.findItem(req.itemId)
                        ?: throw IllegalArgumentException("Item not found: ${req.itemId}")
                    requireItemNotInCurrentOutfit(
                        source,
                        "Items in Current Outfit cannot be copied directly.",
                        SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.COPY),
                    )
                    if (initialState.isItemInTrash(source)) {
                        val msg = "Restore \"${source.name}\" from Trash before copying it."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.ItemInTrashBeforeAction(source.name, TrashBlockedAction.COPY),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    if (source.isLink) {
                        val msg = "Cannot copy inventory link \"${source.name}\"."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.CannotCopyInventoryLink(source.name),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    if (!source.canOwnerCopy) {
                        val msg = "Cannot copy \"${source.name}\" because you do not have copy permission."
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.NoCopyPermission(source.name),
                            ),
                        )
                        throw IllegalArgumentException(msg)
                    }
                    val isLibrarySource = initialState.isLibraryItem(source)
                    val sourceOwnerId = if (isLibrarySource) {
                        initialState.libraryOwnerId
                            ?: source.ownerId.takeUnless { it == Messages.NULL_UUID }
                            ?: agentId
                    } else {
                        agentId
                    }
                    val cleanName = req.newName.trim().take(63)
                    val expectedName = cleanName.ifBlank { source.name }
                    validRequests += ValidatedBatchCopyRequest(
                        originalIndex = index,
                        source = source,
                        sourceOwnerId = sourceOwnerId,
                        isLibrarySource = isLibrarySource,
                        cleanName = cleanName,
                        expectedName = expectedName,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    outcomes[index] = InventoryCopyBatchOutcome(
                        sourceItemId = req.itemId,
                        error = e,
                    )
                }
            }

            if (validRequests.isEmpty()) {
                return InventoryCopyBatchResult(outcomes.map { it!! })
            }

            val beforeIds = initialState.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val repo = inventoryRepository()
            val workerOutcomes = arrayOfNulls<BatchCopyWorkerOutcome>(validRequests.size)
            val nextIndex = AtomicInteger(0)
            val workerCount = minOf(LIBRARY_OUTFIT_COPY_CONCURRENCY, validRequests.size)

            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= validRequests.size) break
                            val req = validRequests[idx]
                            workerOutcomes[idx] = try {
                                if (_state.value != ConnectionState.CONNECTED) {
                                    BatchCopyWorkerOutcome.Failed(IllegalStateException("Not connected to Second Life"))
                                } else {
                                    val returnedIdStr = repo.copyItem(
                                        itemId = req.source.id.toString(),
                                        targetFolderId = targetFolderId.toString(),
                                        newName = req.cleanName,
                                        oldAgentId = req.sourceOwnerId,
                                        notifyFolderMutated = false,
                                    )
                                    val copiedId = returnedIdStr
                                        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                                        ?.takeIf {
                                            it != Messages.NULL_UUID &&
                                                it != req.source.id &&
                                                it != targetFolderId
                                        }
                                    if (copiedId != null) {
                                        BatchCopyWorkerOutcome.Direct(copiedId)
                                    } else {
                                        BatchCopyWorkerOutcome.NeedsFolderRefresh
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                BatchCopyWorkerOutcome.Failed(e)
                            }
                        }
                    }
                }
            }

            val directEntries = ArrayList<Pair<ValidatedBatchCopyRequest, UUID>>()
            val refreshRequests = ArrayList<ValidatedBatchCopyRequest>()

            for (idx in validRequests.indices) {
                val req = validRequests[idx]
                when (val outcome = workerOutcomes[idx]) {
                    is BatchCopyWorkerOutcome.Direct -> {
                        directEntries += req to outcome.copiedId
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            copiedItemId = outcome.copiedId,
                        )
                    }

                    BatchCopyWorkerOutcome.NeedsFolderRefresh -> {
                        refreshRequests += req
                    }

                    is BatchCopyWorkerOutcome.Failed -> {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = outcome.error,
                        )
                    }

                    null -> {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = java.io.IOException("Server did not confirm inventory copy of \"${req.source.name}\"."),
                        )
                    }
                }
            }

            if (directEntries.isNotEmpty()) {
                val directIds = Array(directEntries.size) { directEntries[it].second }
                recordLocalInventoryIds(*directIds)
                val additions = ArrayList<Pair<UUID, InventoryItem>>(directEntries.size)
                for ((req, copiedId) in directEntries) {
                    val synthetic = req.source.copy(
                        id = copiedId,
                        parentId = targetFolderId,
                        name = req.expectedName,
                        ownerId = if (req.isLibrarySource) agentId else req.source.ownerId,
                    ).withRecomputedCrc32()
                    additions += copiedId to synthetic
                }
                updateInventoryState(folderIndexMaintained = true) { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val existingById = currentDest.associateBy { it.id }
                    val addedIds = HashSet<UUID>(additions.size)
                    val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                    for ((copiedId, synthetic) in additions) {
                        addedIds += copiedId
                        resolvedAdditions += existingById[copiedId] ?: synthetic
                        index[copiedId] = targetFolderId
                    }
                    val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                    for (existing in currentDest) {
                        if (existing.id !in addedIds) {
                            merged += existing
                        }
                    }
                    merged += resolvedAdditions
                    merged.sortBy { it.name.lowercase() }
                    val existingFolder = st.folders[targetFolderId]
                    if (existingFolder != null) {
                        st.copy(
                            items = st.items + (targetFolderId to merged),
                            folders = st.folders + (targetFolderId to existingFolder.copy(version = existingFolder.version + additions.size)),
                        )
                    } else {
                        st.copy(items = st.items + (targetFolderId to merged))
                    }
                }
            }

            if (refreshRequests.isNotEmpty()) {
                var refreshError: Throwable? = null
                try {
                    fetchInventoryFolder(targetFolderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                }
                val claimedIds = HashSet<UUID>(directEntries.size)
                for ((_, copiedId) in directEntries) {
                    claimedIds += copiedId
                }
                val matchedFallbackIds = ArrayList<UUID>()
                val folderItems = _inventory.value.items[targetFolderId].orEmpty()
                for (req in refreshRequests) {
                    val candidates = folderItems.filter { candidate ->
                        candidate.id != Messages.NULL_UUID &&
                            candidate.id != req.source.id &&
                            candidate.id != targetFolderId &&
                            candidate.id !in beforeIds &&
                            candidate.id !in claimedIds &&
                            candidate.assetType == req.source.assetType &&
                            (req.source.assetId == null || candidate.assetId == null || candidate.assetId == req.source.assetId)
                    }
                    val matched = candidates.firstOrNull { it.name.equals(req.expectedName, ignoreCase = true) }
                        ?: candidates.firstOrNull { it.name.equals(req.source.name, ignoreCase = true) }
                        ?: candidates.firstOrNull()
                    if (matched != null) {
                        claimedIds += matched.id
                        matchedFallbackIds += matched.id
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            copiedItemId = matched.id,
                        )
                    } else {
                        outcomes[req.originalIndex] = InventoryCopyBatchOutcome(
                            sourceItemId = req.source.id,
                            error = java.io.IOException(
                                "Server did not confirm inventory copy of \"${req.source.name}\".",
                                refreshError,
                            ),
                        )
                    }
                }
                if (matchedFallbackIds.isNotEmpty()) {
                    recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
                }
            }

            return InventoryCopyBatchResult(outcomes.map { it!! })
        }
    }

    suspend fun trashInventoryItemAsync(itemId: UUID) {
        with(session) {
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            moveInventoryItemInternal(itemId, trash, allowTrash = true)
        }
    }

    /**
     * Bulk-replace [links] across their parent folders with links pointing to [replacementTarget],
     * skipping Current Outfit Folder and Library, preserving BoM wearable layer order descriptions,
     * and creating replacement links before deleting old links in each folder.
     */
    suspend fun replaceInventoryLinksAsync(
        links: List<InventoryItem>,
        replacementTarget: InventoryItem,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val resolvedReplacement = state.findItem(replacementTarget.id) ?: replacementTarget
            requireLinkTargetEligible(
                state = state,
                item = resolvedReplacement,
                linkErrorMessage = "Replacement target cannot be another link.",
            )
            val uniqueLinks = links.distinctBy { it.id }
            val itemLinks = uniqueLinks.filter { it.assetType == InventoryLinkScanner.ASSET_LINK }
            val nonItemLinkSkippedCount = uniqueLinks.size - itemLinks.size
            if (itemLinks.isEmpty()) {
                return LinkBulkOperationResult(
                    succeededCount = 0,
                    skippedCount = nonItemLinkSkippedCount,
                    failedCount = 0,
                    cancelled = false,
                    affectedFolderIds = emptySet(),
                )
            }
            val coordinator = InventoryLinkManagerCoordinator(
                repository = inventoryRepository(),
                onApplyCategoryVersions = { versions ->
                    val parsed = parseCategoryVersionUuids(versions)
                    if (parsed.isNotEmpty()) {
                        applyCategoryVersions(parsed)
                    }
                },
            )
            val result = coordinator.replaceLinks(
                state = _inventory.value,
                links = itemLinks,
                replacementTarget = replacementTarget,
                onProgress = { progress ->
                    onProgress(
                        progress.copy(skippedCount = progress.skippedCount + nonItemLinkSkippedCount),
                    )
                },
            )
            refreshMutatedLinkFolders(result.affectedFolderIds)
            return if (nonItemLinkSkippedCount == 0) {
                result
            } else {
                result.copy(skippedCount = result.skippedCount + nonItemLinkSkippedCount)
            }
        }
    }

    /**
     * Bulk-delete [links] across their parent folders via AISv3 with UDP fallback, skipping
     * Current Outfit Folder and Library.
     */
    suspend fun deleteInventoryLinksAsync(
        links: List<InventoryItem>,
        onProgress: (LinkBulkProgress) -> Unit = {},
    ): LinkBulkOperationResult {
        with(session) {
            requireConnected()
            val coordinator = InventoryLinkManagerCoordinator(
                repository = inventoryRepository(),
                onApplyCategoryVersions = { versions ->
                    val parsed = parseCategoryVersionUuids(versions)
                    if (parsed.isNotEmpty()) {
                        applyCategoryVersions(parsed)
                    }
                },
            )
            val result = coordinator.deleteLinks(
                state = _inventory.value,
                links = links,
                onProgress = onProgress,
            )
            refreshMutatedLinkFolders(result.affectedFolderIds)
            return result
        }
    }

    private suspend fun refreshMutatedLinkFolders(folderIds: Set<UUID>) {
        with(session) {
            if (folderIds.isEmpty()) return
            try {
                fetchInventoryFolders(folderIds)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                updateInventoryState { st, _ ->
                    st.copy(loaded = st.loaded - folderIds)
                }
            }
        }
    }

    suspend fun createInventoryLinkAsync(
        itemId: UUID,
        targetFolderId: UUID,
        name: String = "",
    ): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val source = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            return createInventoryLinkInternal(
                targetId = source.id,
                targetFolderId = targetFolderId,
                source = source,
                invType = source.invType,
                name = name,
                description = source.description,
            )
        }
    }

    /**
     * Creates an `AT_LINK` (assetType = 24) inventory link to [targetId] inside [targetFolderId]
     * using caller-supplied metadata when the target item is not yet loaded in memory.
     *
     * When [targetId] is already present in [inventory], all local safety checks (not a Library
     * item, not in Current Outfit, not in Trash, not already a link) are enforced and the loaded
     * item's metadata is preferred. When [targetId] is not loaded in memory, connection state,
     * target UUID, asset type, and destination folder are validated before sending the link
     * creation request.
     */
    suspend fun createInventoryLinkWithMetadataAsync(
        targetId: UUID,
        targetFolderId: UUID,
        invType: Int,
        name: String,
        description: String = "",
        assetType: Int = InventoryLinkScanner.ASSET_LINK,
    ): UUID {
        with(session) {
            requireConnected()
            require(targetId != Messages.NULL_UUID) { "Cannot create a link to a null UUID." }
            require(assetType != InventoryLinkScanner.ASSET_LINK_FOLDER) {
                "Folder links (AT_LINK_FOLDER) are not supported by item link creation."
            }
            require(assetType == InventoryLinkScanner.ASSET_LINK) {
                "Unsupported link asset type: $assetType"
            }
            val state = _inventory.value
            require(targetId !in state.folders) {
                "Cannot create an item link targeting a folder: $targetId"
            }
            val source = state.findItem(targetId)
            return createInventoryLinkInternal(
                targetId = source?.id ?: targetId,
                targetFolderId = targetFolderId,
                source = source,
                invType = invType,
                name = name,
                description = description,
            )
        }
    }

    private fun requireLinkTargetEligible(
        state: InventoryState,
        item: InventoryItem,
        linkErrorMessage: String = "Cannot create a link to an existing link.",
    ) {
        with(session) {
            if (state.canCreateLinkTo(item)) return
            requireNotLibraryItem(
                item,
                "Cannot create a link to a Library item.",
                SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.CREATE_LINK),
            )
            requireItemNotInCurrentOutfit(
                item,
                "Cannot create a link from an item inside Current Outfit.",
                SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.CREATE_LINK),
            )
            if (state.isItemInTrash(item)) {
                val msg = "Restore \"${item.name}\" from Trash before creating a link."
                _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.ItemInTrashBeforeAction(
                            item.name,
                            TrashBlockedAction.CREATE_LINK,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            require(!item.isLink) { linkErrorMessage }
            throw IllegalArgumentException("Cannot create a link to \"${item.name}\".")
        }
    }

    private suspend fun createInventoryLinkInternal(
        targetId: UUID,
        targetFolderId: UUID,
        source: InventoryItem?,
        invType: Int,
        name: String,
        description: String,
    ): UUID {
        with(session) {
            val state = _inventory.value
            if (source != null) {
                requireLinkTargetEligible(state, source)
            }
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            val cleanName = name.trim().ifBlank { source?.name.orEmpty() }.take(63)
            val linkAssetType = InventoryLinkScanner.ASSET_LINK
            val linkInvType = source?.invType ?: invType
            val linkDescription = source?.description ?: description
            val beforeIds = _inventory.value.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val returnedIdStr = inventoryRepository().createLink(
                folderId = targetFolderId.toString(),
                targetId = targetId.toString(),
                assetType = linkAssetType,
                invType = linkInvType,
                name = cleanName,
                description = linkDescription,
            )
            val linkId = returnedIdStr
                ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                ?.takeIf { it != Messages.NULL_UUID && it != targetId && it != targetFolderId }
            if (linkId != null) {
                recordLocalInventoryIds(linkId)
                val linkItem = InventoryItem(
                    id = linkId,
                    parentId = targetFolderId,
                    name = cleanName,
                    assetType = linkAssetType,
                    invType = linkInvType,
                    description = linkDescription,
                    assetId = targetId,
                    flags = source?.flags ?: 0,
                    creatorId = source?.creatorId ?: Messages.NULL_UUID,
                    ownerId = source?.ownerId ?: Messages.NULL_UUID,
                    lastOwnerId = source?.lastOwnerId ?: Messages.NULL_UUID,
                    groupId = source?.groupId ?: Messages.NULL_UUID,
                    groupOwned = source?.groupOwned ?: false,
                )
                updateInventoryState { st, index ->
                    val currentDest = st.items[targetFolderId].orEmpty()
                    val resolvedItem = currentDest.firstOrNull { it.id == linkId } ?: linkItem
                    val dest = (currentDest.filterNot { it.id == linkId } + resolvedItem)
                        .sortedBy { it.name.lowercase() }
                    index[linkId] = targetFolderId
                    st.copy(items = st.items + (targetFolderId to dest))
                }
                return linkId
            }
            var refreshError: Throwable? = null
            try {
                fetchInventoryFolder(targetFolderId, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                refreshError = t
            }
            val candidates = _inventory.value.items[targetFolderId].orEmpty().filter { candidate ->
                candidate.id != Messages.NULL_UUID &&
                    candidate.id != targetId &&
                    candidate.id != targetFolderId &&
                    candidate.id !in beforeIds &&
                    candidate.assetType == linkAssetType &&
                    candidate.assetId == targetId
            }
            val matched = candidates.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
                ?: candidates.firstOrNull()
                ?: throw java.io.IOException(
                    "Server did not confirm inventory link for \"${source?.name ?: cleanName}\".",
                    refreshError,
                )
            recordLocalInventoryIds(matched.id)
            return matched.id
        }
    }

    /**
     * Creates multiple `AT_LINK` inventory links inside [targetFolderId] using
     * [InventoryRepository.createLinksWithVersions] in chunks of [AisClient.MAX_LINKS_PER_BATCH],
     * applying returned category versions and committing all directly confirmed links in a single
     * coalesced [updateInventoryState] call, with at most one deferred [fetchInventoryFolder] when
     * UDP fallback or ID-less 2xx responses leave unconfirmed links.
     */
    suspend fun createInventoryLinksBatchAsync(
        requests: List<InventoryLinkBatchRequest>,
        targetFolderId: UUID,
    ): InventoryLinkBatchResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = targetFolderId, allowTrash = false)
            if (requests.isEmpty()) return InventoryLinkBatchResult(emptyList())

            val initialState = _inventory.value
            val outcomes = arrayOfNulls<InventoryLinkBatchOutcome>(requests.size)
            val validEntries = ArrayList<ValidatedBatchLinkEntry>(requests.size)
            val linkAssetType = InventoryLinkScanner.ASSET_LINK

            for (index in requests.indices) {
                val req = requests[index]
                try {
                    require(req.targetId != Messages.NULL_UUID) { "Cannot create a link to a null UUID." }
                    require(req.assetType != InventoryLinkScanner.ASSET_LINK_FOLDER) {
                        "Folder links (AT_LINK_FOLDER) are not supported by item link creation."
                    }
                    require(req.assetType == linkAssetType) {
                        "Unsupported link asset type: ${req.assetType}"
                    }
                    require(req.targetId !in initialState.folders) {
                        "Cannot create an item link targeting a folder: ${req.targetId}"
                    }
                    val source = initialState.findItem(req.targetId)
                    if (source != null) {
                        requireLinkTargetEligible(initialState, source)
                    }
                    val resolvedTargetId = source?.id ?: req.targetId
                    val cleanName = req.name.trim().ifBlank { source?.name.orEmpty() }.take(63)
                    val linkInvType = source?.invType ?: req.invType
                    val linkDescription = source?.description ?: req.description
                    validEntries += ValidatedBatchLinkEntry(
                        originalIndex = index,
                        request = req,
                        resolvedTargetId = resolvedTargetId,
                        source = source,
                        cleanName = cleanName,
                        linkInvType = linkInvType,
                        linkDescription = linkDescription,
                        aisRequest = AisLinkRequest(
                            targetId = resolvedTargetId.toString(),
                            assetType = linkAssetType,
                            invType = linkInvType,
                            name = cleanName,
                            description = linkDescription,
                        ),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    outcomes[index] = InventoryLinkBatchOutcome(
                        request = req,
                        error = e,
                    )
                }
            }

            if (validEntries.isEmpty()) {
                return InventoryLinkBatchResult(outcomes.map { it!! })
            }

            val beforeIds = initialState.items[targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            val repo = inventoryRepository()
            val mergedCategoryVersions = LinkedHashMap<UUID, Int>()
            val directConfirmed = ArrayList<Pair<ValidatedBatchLinkEntry, UUID>>()
            val confirmedIds = HashSet<UUID>()
            val unconfirmedEntries = ArrayList<ValidatedBatchLinkEntry>()

            for (chunk in validEntries.chunked(AisClient.MAX_LINKS_PER_BATCH)) {
                var partialException: PartialBatchCreateLinksException? = null
                val batchResult = try {
                    repo.createLinksWithVersions(
                        folderId = targetFolderId.toString(),
                        links = chunk.map { it.aisRequest },
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PartialBatchCreateLinksException) {
                    partialException = e
                    e.partialResult
                } catch (e: AisHttpException) {
                    if (e.statusCode in 200..299) {
                        unconfirmedEntries += chunk
                        continue
                    }
                    for (entry in chunk) {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = e,
                        )
                    }
                    continue
                } catch (e: Exception) {
                    for (entry in chunk) {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = e,
                        )
                    }
                    continue
                }

                val parsedVersions = parseCategoryVersionUuids(batchResult.updatedCategoryVersions)
                for ((fid, ver) in parsedVersions) {
                    val existing = mergedCategoryVersions[fid]
                    if (existing == null || ver > existing) {
                        mergedCategoryVersions[fid] = ver
                    }
                }

                val createdCount = if (partialException != null) {
                    minOf(chunk.size, batchResult.value.size)
                } else {
                    chunk.size
                }

                var chunkConfirmed = 0
                var chunkInvalid = 0
                val chunkNullAisEntries = ArrayList<ValidatedBatchLinkEntry>()

                for (idx in 0 until createdCount) {
                    val entry = chunk[idx]
                    val rawId = batchResult.value.getOrNull(idx)?.trim().orEmpty()
                    if (rawId.isEmpty()) {
                        if (batchResult.usedAis) {
                            chunkNullAisEntries += entry
                        } else {
                            unconfirmedEntries += entry
                        }
                        continue
                    }
                    val parsed = runCatching { UUID.fromString(rawId) }.getOrNull()
                    val isValid = parsed != null &&
                        parsed != Messages.NULL_UUID &&
                        parsed != targetFolderId &&
                        parsed != entry.resolvedTargetId
                    if (isValid) {
                        confirmedIds += parsed
                        directConfirmed += entry to parsed
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            linkId = parsed,
                        )
                        chunkConfirmed++
                    } else if (batchResult.usedAis) {
                        chunkInvalid++
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = IllegalStateException("Inventory service returned invalid inventory link UUID: '$rawId'"),
                        )
                    } else {
                        unconfirmedEntries += entry
                    }
                }

                if (chunkNullAisEntries.isNotEmpty()) {
                    if (chunkConfirmed == 0 && chunkInvalid == 0) {
                        // Empty-body or ID-less 2xx AISv3 response: transport succeeded, verify via single folder refresh.
                        unconfirmedEntries += chunkNullAisEntries
                    } else {
                        for (entry in chunkNullAisEntries) {
                            outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                                request = entry.request,
                                error = java.io.IOException("Server did not confirm inventory link for \"${entry.displayName}\"."),
                            )
                        }
                    }
                }

                if (partialException != null) {
                    val cause = partialException.firstError
                    val failureException = (cause as? Exception)
                        ?: java.io.IOException(cause.message ?: "Failed to create inventory link.", cause)
                    for (idx in createdCount until chunk.size) {
                        val entry = chunk[idx]
                        if (cause is AisHttpException && cause.statusCode in 200..299) {
                            unconfirmedEntries += entry
                        } else {
                            outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                                request = entry.request,
                                error = failureException,
                            )
                        }
                    }
                }
            }

            if (directConfirmed.isNotEmpty() || mergedCategoryVersions.isNotEmpty()) {
                if (directConfirmed.isNotEmpty()) {
                    val directIds = Array(directConfirmed.size) { directConfirmed[it].second }
                    recordLocalInventoryIds(*directIds)
                }
                val additions = ArrayList<Pair<UUID, InventoryItem>>(directConfirmed.size)
                for ((entry, linkId) in directConfirmed) {
                    val synthetic = InventoryItem(
                        id = linkId,
                        parentId = targetFolderId,
                        name = entry.cleanName,
                        assetType = linkAssetType,
                        invType = entry.linkInvType,
                        description = entry.linkDescription,
                        assetId = entry.resolvedTargetId,
                        flags = entry.source?.flags ?: 0,
                        creatorId = entry.source?.creatorId ?: Messages.NULL_UUID,
                        ownerId = entry.source?.ownerId ?: Messages.NULL_UUID,
                        lastOwnerId = entry.source?.lastOwnerId ?: Messages.NULL_UUID,
                        groupId = entry.source?.groupId ?: Messages.NULL_UUID,
                        groupOwned = entry.source?.groupOwned ?: false,
                    )
                    additions += linkId to synthetic
                }
                updateInventoryState(folderIndexMaintained = true) { st, index ->
                    var nextFolders = st.folders
                    var foldersChanged = false
                    if (mergedCategoryVersions.isNotEmpty()) {
                        val mutableFolders = LinkedHashMap(st.folders)
                        for ((fid, ver) in mergedCategoryVersions) {
                            val existing = mutableFolders[fid] ?: continue
                            if (ver > existing.version) {
                                mutableFolders[fid] = existing.copy(version = ver)
                                foldersChanged = true
                            }
                        }
                        if (foldersChanged) {
                            nextFolders = mutableFolders
                        }
                    }
                    if (additions.isEmpty()) {
                        if (foldersChanged) st.copy(folders = nextFolders) else st
                    } else {
                        val currentDest = st.items[targetFolderId].orEmpty()
                        val existingById = currentDest.associateBy { it.id }
                        val addedIds = HashSet<UUID>(additions.size)
                        val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                        for ((linkId, synthetic) in additions) {
                            addedIds += linkId
                            resolvedAdditions += existingById[linkId] ?: synthetic
                            index[linkId] = targetFolderId
                        }
                        val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                        for (existing in currentDest) {
                            if (existing.id !in addedIds) {
                                merged += existing
                            }
                        }
                        merged += resolvedAdditions
                        merged.sortBy { it.name.lowercase() }
                        if (foldersChanged) {
                            st.copy(items = st.items + (targetFolderId to merged), folders = nextFolders)
                        } else {
                            st.copy(items = st.items + (targetFolderId to merged))
                        }
                    }
                }
            }

            if (unconfirmedEntries.isNotEmpty()) {
                var refreshError: Throwable? = null
                try {
                    fetchInventoryFolder(targetFolderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshError = t
                }
                val claimedIds = HashSet(confirmedIds)
                val matchedFallbackIds = ArrayList<UUID>()
                val refreshedItems = _inventory.value.items[targetFolderId].orEmpty()
                for (entry in unconfirmedEntries) {
                    val candidates = refreshedItems.filter { candidate ->
                        candidate.id != Messages.NULL_UUID &&
                            candidate.id != entry.resolvedTargetId &&
                            candidate.id != targetFolderId &&
                            candidate.id !in beforeIds &&
                            candidate.id !in claimedIds &&
                            candidate.assetType == linkAssetType &&
                            candidate.assetId == entry.resolvedTargetId
                    }
                    val matched = candidates.firstOrNull { it.name.equals(entry.cleanName, ignoreCase = true) }
                        ?: candidates.firstOrNull()
                    if (matched != null) {
                        claimedIds += matched.id
                        matchedFallbackIds += matched.id
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            linkId = matched.id,
                        )
                    } else {
                        outcomes[entry.originalIndex] = InventoryLinkBatchOutcome(
                            request = entry.request,
                            error = java.io.IOException(
                                "Server did not confirm inventory link for \"${entry.displayName}\".",
                                refreshError,
                            ),
                        )
                    }
                }
                if (matchedFallbackIds.isNotEmpty()) {
                    recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
                }
            }

            return InventoryLinkBatchResult(outcomes.map { it!! })
        }
    }

    suspend fun restoreFromTrashAsync(itemId: UUID): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val item = state.findItem(itemId)
                ?: throw IllegalArgumentException("Item not found: $itemId")
            require(state.isItemInTrash(item)) { "Item \"${item.name}\" is not in Trash." }
            val rootId = state.rootId ?: throw IllegalStateException("Inventory root is unavailable.")
            val trashId = state.trashFolderId()
            val candidateDest = defaultFolderForAssetType(state.effectiveAssetType(item))
            val destFolderId = if (
                candidateDest != UUID(0, 0) &&
                (trashId == null || !state.isInSubtree(candidateDest, trashId))
            ) {
                candidateDest
            } else {
                rootId
            }
            moveInventoryItemAsync(itemId, destFolderId)
            return destFolderId
        }
    }

    suspend fun restoreFolderFromTrashAsync(folderId: UUID): UUID {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val folder = requireMutableFolder(folderId)
            require(state.isFolderInTrash(folderId)) { "Folder \"${folder.name}\" is not in Trash." }
            val rootId = state.rootId ?: throw IllegalStateException("Inventory root is unavailable.")
            val trashId = state.trashFolderId()
            val outfitsFolderId = if (folder.typeDefault == 47) {
                state.personalSystemFolderId(48)
                    ?.takeIf { trashId == null || !state.isInSubtree(it, trashId) }
            } else {
                null
            }
            val destFolderId = outfitsFolderId ?: rootId
            moveInventoryFolderAsync(folderId, destFolderId)
            return destFolderId
        }
    }

    suspend fun removeInventoryItemAsync(itemId: UUID) {
        with(session) {
            requireConnected()
            val source = _inventory.value.findItem(itemId)
            source?.let {
                requireNotLibraryItem(
                    it,
                    "Library items are read-only and cannot be deleted.",
                    SessionNoticeReason.LibraryItemReadOnly(LibraryItemAction.DELETE),
                )
                requireItemNotInCurrentOutfit(
                    it,
                    "Items in Current Outfit cannot be deleted directly. Take off or detach the worn item instead.",
                    SessionNoticeReason.CurrentOutfitItemProtected(CurrentOutfitItemAction.DELETE),
                )
            }
            requireItemNotActivelyWorn(itemId, source, WornItemBlockedAction.DELETE)
            inventoryRepository().deleteItem(
                itemId = itemId.toString(),
                parentFolderId = source?.parentId?.toString(),
            )
            updateInventoryState { st, index ->
                index.remove(itemId)
                st.copy(items = st.items.mapValues { (_, list) -> list.filterNot { it.id == itemId } })
            }
        }
    }

    fun removeInventoryItem(itemId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    removeInventoryItemAsync(itemId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not delete item", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_ITEM, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    private fun shouldThrottleBulkUdp(): Boolean {
        with(session) {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            return aisUrl == null || inventoryRepository().isAisDisabled
        }
    }

    /**
     * Execute a bulk inventory mutation across [folderIds] and [itemIds] after pruning selected
     * descendants. Runs sequentially with [UDP_BULK_THROTTLE_MS] pacing when UDP throttling is
     * active; otherwise runs up to [AIS_BULK_CONCURRENCY] AISv3 HTTP mutations concurrently,
     * seamlessly serializing any remaining targets through a UDP throttle mutex if AISv3 becomes
     * disabled mid-batch.
     */
    private suspend fun runBulkInventoryTargetsAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit,
        folderErrorFallback: String,
        itemErrorFallback: String,
        folderAction: suspend (UUID) -> Unit,
        itemAction: suspend (UUID) -> Unit,
    ): BulkInventoryResult {
        with(session) {
            val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(folderIds, itemIds)
            val total = uniqueFolders.size + uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            val targets = ArrayList<Pair<UUID, Boolean>>(total)
            for (folderId in uniqueFolders) targets.add(folderId to true)
            for (itemId in uniqueItems) targets.add(itemId to false)

            if (shouldThrottleBulkUdp()) {
                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                var done = 0
                for ((id, isFolder) in targets) {
                    try {
                        if (isFolder) folderAction(id) else itemAction(id)
                        succeeded++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        failedIds.add(id)
                        errors.add(e.message ?: if (isFolder) folderErrorFallback else itemErrorFallback)
                    }
                    done++
                    onProgress(done, total)
                    if (done < total && shouldThrottleBulkUdp()) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }
                return BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                )
            }

            val outcomeErrors = arrayOfNulls<String>(targets.size)
            val nextIndex = AtomicInteger(0)
            val progressMutex = kotlinx.coroutines.sync.Mutex()
            val udpThrottleMutex = kotlinx.coroutines.sync.Mutex()
            var udpFallbackCount = 0
            var done = 0
            val workerCount = minOf(AIS_BULK_CONCURRENCY, targets.size)

            coroutineScope {
                repeat(workerCount) {
                    launch {
                        while (true) {
                            ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= targets.size) break
                            val (id, isFolder) = targets[idx]
                            val error = try {
                                if (shouldThrottleBulkUdp()) {
                                    udpThrottleMutex.withLock {
                                        if (udpFallbackCount > 0) {
                                            delay(UDP_BULK_THROTTLE_MS)
                                        }
                                        udpFallbackCount++
                                        if (isFolder) folderAction(id) else itemAction(id)
                                    }
                                } else {
                                    if (isFolder) folderAction(id) else itemAction(id)
                                }
                                null
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                e.message ?: if (isFolder) folderErrorFallback else itemErrorFallback
                            }
                            outcomeErrors[idx] = error
                            progressMutex.withLock {
                                done++
                                onProgress(done, total)
                            }
                            yield()
                        }
                    }
                }
            }

            var succeeded = 0
            var failed = 0
            val failedIds = LinkedHashSet<UUID>()
            val errors = ArrayList<String>()
            for (idx in targets.indices) {
                val error = outcomeErrors[idx]
                if (error == null) {
                    succeeded++
                } else {
                    failed++
                    failedIds.add(targets[idx].first)
                    errors.add(error)
                }
            }
            return BulkInventoryResult(
                succeeded = succeeded,
                failed = failed,
                failedIds = failedIds,
                errors = errors,
            )
        }
    }

    /**
     * Move multiple inventory folders and/or items to [destinationFolderId], running up to
     * [AIS_BULK_CONCURRENCY] AISv3 mutations concurrently while rate-limiting sequential UDP
     * fallback calls to avoid flooding the simulator circuit on large selections.
     */
    suspend fun moveInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        destinationFolderId: UUID,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            requireValidInventoryDestination(destinationFolderId = destinationFolderId, allowTrash = false)
            val deferredActiveRefreshes = ConcurrentHashMap.newKeySet<UUID>()
            return try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not move folder",
                    itemErrorFallback = "Could not move item",
                    folderAction = { folderId -> moveInventoryFolderAsync(folderId, destinationFolderId) },
                    itemAction = { itemId ->
                        moveInventoryItemInternal(
                            itemId = itemId,
                            newFolderId = destinationFolderId,
                            allowTrash = false,
                            deferredActiveRefreshes = deferredActiveRefreshes,
                        )
                    },
                )
            } finally {
                for (folderId in deferredActiveRefreshes) {
                    scheduleActiveInventoryFolderRefresh(folderId)
                }
            }
        }
    }

    /**
     * Move multiple inventory folders and/or items to Trash, strictly guarding against
     * protected system folders and Trash/Lost and Found roots while running AISv3 mutations
     * concurrently and rate-limiting UDP fallbacks.
     */
    suspend fun trashInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val trash = trashFolderId()
                ?: throw IllegalStateException("This grid has no Trash folder.")
            val trashedFolderIds = ConcurrentHashMap.newKeySet<UUID>()
            val deferredActiveRefreshes = ConcurrentHashMap.newKeySet<UUID>()
            var primaryFailure: Throwable? = null
            val result = try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not move folder to Trash",
                    itemErrorFallback = "Could not move item to Trash",
                    folderAction = { folderId ->
                        val state = _inventory.value
                        val folder = state.folders[folderId]
                        if (folder == null || state.isSystemProtectedFolder(folderId) || folder.id == trash || folder.typeDefault == 14 || folder.typeDefault == 16) {
                            throw IllegalArgumentException("Protected system folders cannot be moved to Trash.")
                        }
                        if (state.isUserProtectedFolder(folderId)) {
                            val msg = "Protected folder \"${folder.name}\" cannot be moved to Trash. Unprotect it first."
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = msg,
                                    typedReason = SessionNoticeReason.UserFolderProtected(folder.name),
                                ),
                            )
                            throw IllegalArgumentException(msg)
                        }
                        val protectedDescendant = state.firstProtectedDescendant(folderId)
                        if (protectedDescendant != null) {
                            val msg = "Folder \"${folder.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be moved to Trash."
                            val _ = _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = msg,
                                    typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                                        folderName = folder.name,
                                        protectedChildName = protectedDescendant.name,
                                    ),
                                ),
                            )
                            throw IllegalArgumentException(msg)
                        }
                        val affectedIds = moveInventoryFolderInternal(
                            folderId = folderId,
                            newParentId = trash,
                            allowTrash = true,
                            reconcileCofLinks = false,
                        )
                        val _ = trashedFolderIds.addAll(affectedIds)
                    },
                    itemAction = { itemId ->
                        moveInventoryItemInternal(
                            itemId = itemId,
                            newFolderId = trash,
                            allowTrash = true,
                            deferredActiveRefreshes = deferredActiveRefreshes,
                        )
                    },
                )
            } catch (t: Throwable) {
                primaryFailure = t
                throw t
            } finally {
                for (folderId in deferredActiveRefreshes) {
                    scheduleActiveInventoryFolderRefresh(folderId)
                }
                if (trashedFolderIds.isNotEmpty() && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                    withContext(NonCancellable) {
                        try {
                            reconcileCofFolderLinksForRemovedFolders(trashedFolderIds)
                        } catch (cleanupError: Exception) {
                            val activeFailure = primaryFailure
                            if (activeFailure != null) {
                                activeFailure.addSuppressed(cleanupError)
                            } else {
                                throw cleanupError
                            }
                        }
                    }
                }
            }
            return result
        }
    }

    /**
     * Wear/add multiple wearable or attachable inventory items together, rate-limiting
     * UDP attachment/wearable calls to avoid flooding the simulator circuit.
     */
    suspend fun wearOrAddItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val uniqueItems = items.distinctBy { it.id }
            val total = uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            return withOutfitMutationLock {
                requireConnected()
                val initialInv = _inventory.value
                val linksToPrefetch = uniqueItems.mapNotNull { item ->
                    when (val resolution = wearingLinkResolver.resolve(item, initialInv)) {
                        is WearingLinkResolution.NeedsFetch -> resolution.unresolvedLink
                        else -> null
                    }
                }
                if (linksToPrefetch.isNotEmpty() && hasItemFetchCapability()) {
                    try {
                        ensureLinkTargetsLoaded(linksToPrefetch)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Best-effort batch prefetch; unresolved links fail validation below.
                    }
                    requireConnected()
                }

                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                val outfitFailures = ArrayList<OutfitActionResult>()
                var done = 0

                for (item in uniqueItems) {
                    val state = _inventory.value
                    val result = try {
                        when (val resolution = wearingLinkResolver.resolve(item, state)) {
                            is WearingLinkResolution.InTrash -> {
                                val msg = "Restore \"${resolution.item.name}\" from Trash before wearing it."
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(resolution.item.name, TrashBlockedAction.WEAR)))
                                OutfitActionResult.Failed(msg)
                            }

                            is WearingLinkResolution.Broken -> {
                                val msg = "Could not load linked item \"${item.name}\""
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                                OutfitActionResult.Failed(msg)
                            }

                            is WearingLinkResolution.NeedsFetch -> {
                                val alreadyWornWithAsset = allWornWearables().any {
                                    it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID
                                }
                                if (alreadyWornWithAsset) {
                                    wearItemResultInternal(item, replace = false)
                                } else {
                                    val msg = "Could not load linked item \"${item.name}\""
                                    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                                    OutfitActionResult.Failed(msg)
                                }
                            }

                            is WearingLinkResolution.Resolved -> {
                                val resolved = resolution.targetItem
                                val effType = state.effectiveAssetTypeForResolved(resolved)
                                when (effType) {
                                    5, 13 -> wearItemResultInternal(resolved, replace = false)
                                    6, 49 -> attachInventoryItemResultInternal(resolved, attachmentPt = 0, add = true)
                                    else -> OutfitActionResult.UnsupportedItem(effType, "Item cannot be worn or attached.")
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        OutfitActionResult.Failed(e.message ?: "Could not wear item")
                    }
                    if (result.isSuccess) {
                        succeeded++
                    } else {
                        failed++
                        failedIds.add(item.id)
                        outfitFailures.add(result)
                        errors.add(result.toUserMessage())
                    }
                    done++
                    onProgress(done, total)
                    if (done < total) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }

                BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                    outfitFailures = outfitFailures,
                )
            }
        }
    }

    /**
     * Take off or detach multiple worn/attached inventory items, rate-limiting UDP packets.
     */
    suspend fun detachItemsBulkAsync(
        items: List<InventoryItem>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val uniqueItems = items.distinctBy { it.id }
            val total = uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            return withOutfitMutationLock {
                requireConnected()
                var succeeded = 0
                var failed = 0
                val failedIds = LinkedHashSet<UUID>()
                val errors = ArrayList<String>()
                val outfitFailures = ArrayList<OutfitActionResult>()
                var done = 0

                for (item in uniqueItems) {
                    val result = try {
                        takeOffOrDetachItemResultInternal(item)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        OutfitActionResult.Failed(e.message ?: "Could not detach item")
                    }
                    if (result.isSuccess) {
                        succeeded++
                    } else {
                        failed++
                        failedIds.add(item.id)
                        outfitFailures.add(result)
                        errors.add(result.toUserMessage())
                    }
                    done++
                    onProgress(done, total)
                    if (done < total) {
                        delay(UDP_BULK_THROTTLE_MS)
                    }
                }

                BulkInventoryResult(
                    succeeded = succeeded,
                    failed = failed,
                    failedIds = failedIds,
                    errors = errors,
                    outfitFailures = outfitFailures,
                )
            }
        }
    }

    /**
     * Offer multiple transferable items and/or non-protected folders to [recipientId],
     * rate-limiting outbound `ImprovedInstantMessage` inventory offers.
     */
    suspend fun shareInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        recipientId: UUID,
        recipientName: String = "",
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            requireRlvaCanShare(recipientId)
            val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(folderIds, itemIds)
            val total = uniqueFolders.size + uniqueItems.size
            if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

            var succeeded = 0
            var failed = 0
            val failedIds = LinkedHashSet<UUID>()
            val errors = ArrayList<String>()
            var done = 0

            for (folderId in uniqueFolders) {
                try {
                    val _ = shareInventoryFolderAsync(folderId, recipientId, recipientName)
                    succeeded++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    failedIds.add(folderId)
                    errors.add(e.message ?: "Could not share folder")
                }
                done++
                onProgress(done, total)
                if (done < total) {
                    delay(UDP_BULK_THROTTLE_MS)
                }
            }

            for (itemId in uniqueItems) {
                try {
                    val _ = shareInventoryItem(itemId, recipientId, recipientName)
                    succeeded++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    failedIds.add(itemId)
                    errors.add(e.message ?: "Could not share item")
                }
                done++
                onProgress(done, total)
                if (done < total) {
                    delay(UDP_BULK_THROTTLE_MS)
                }
            }

            return BulkInventoryResult(
                succeeded = succeeded,
                failed = failed,
                failedIds = failedIds,
                errors = errors,
            )
        }
    }

    /**
     * Restore multiple trashed folders and/or items back to their default inventory folders,
     * pruning selected descendants, running AISv3 mutations concurrently, and rate-limiting
     * UDP fallbacks.
     */
    suspend fun restoreInventoryTargetsBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            return runBulkInventoryTargetsAsync(
                folderIds = folderIds,
                itemIds = itemIds,
                onProgress = onProgress,
                folderErrorFallback = "Could not restore folder",
                itemErrorFallback = "Could not restore item",
                folderAction = { folderId ->
                    val _ = restoreFolderFromTrashAsync(folderId)
                },
                itemAction = { itemId ->
                    val _ = restoreFromTrashAsync(itemId)
                },
            )
        }
    }

    /**
     * Permanently remove multiple inventory folders and/or items, pruning selected descendants,
     * running AISv3 mutations concurrently, and rate-limiting UDP fallbacks.
     */
    suspend fun deleteInventoryTargetsPermanentlyBulkAsync(
        folderIds: List<UUID>,
        itemIds: List<UUID>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            val deletedFolderIds = ConcurrentHashMap.newKeySet<UUID>()
            var primaryFailure: Throwable? = null
            val result = try {
                runBulkInventoryTargetsAsync(
                    folderIds = folderIds,
                    itemIds = itemIds,
                    onProgress = onProgress,
                    folderErrorFallback = "Could not delete folder",
                    itemErrorFallback = "Could not delete item",
                    folderAction = { folderId ->
                        val removedIds = removeInventoryFolderInternal(folderId, reconcileCofLinks = false)
                        val _ = deletedFolderIds.addAll(removedIds)
                    },
                    itemAction = { itemId -> removeInventoryItemAsync(itemId) },
                )
            } catch (t: Throwable) {
                primaryFailure = t
                throw t
            } finally {
                if (deletedFolderIds.isNotEmpty() && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                    withContext(NonCancellable) {
                        try {
                            reconcileCofFolderLinksForRemovedFolders(deletedFolderIds)
                        } catch (cleanupError: Exception) {
                            val activeFailure = primaryFailure
                            if (activeFailure != null) {
                                activeFailure.addSuppressed(cleanupError)
                            } else {
                                throw cleanupError
                            }
                        }
                    }
                }
            }
            return result
        }
    }

    /**
     * Update Next Owner, Group, and/or Everyone permission masks across multiple inventory items.
     *
     * Runs up to [AIS_BULK_CONCURRENCY] AISv3 `PATCH /item/{itemId}` mutations concurrently with
     * sequential [UDP_BULK_THROTTLE_MS] UDP fallback, skips read-only targets (Library, links,
     * Trash, and Current Outfit) without sending grid requests, clamps requested masks per item
     * against [InventoryItem.effectiveAllowedMask], and preserves Second Life's Next-Owner
     * Copy-or-Transfer invariant whenever the item allows Copy or Transfer.
     */
    suspend fun updateInventoryPermissionsBulkAsync(
        itemIds: List<UUID>,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onItemUpdated: (UUID) -> Unit = {},
    ): BulkInventoryResult {
        with(session) {
            requireConnected()
            if (nextOwnerMask == null && groupMask == null && everyoneMask == null) {
                return BulkInventoryResult(succeeded = 0, failed = 0)
            }
            val initialState = _inventory.value
            val eligibleItemIds = itemIds.distinct().filter { id ->
                val item = initialState.findItem(id) ?: return@filter true
                !isReadOnlyForBulkPermissions(initialState, item)
            }
            if (eligibleItemIds.isEmpty()) {
                return BulkInventoryResult(succeeded = 0, failed = 0)
            }
            return runBulkInventoryTargetsAsync(
                folderIds = emptyList(),
                itemIds = eligibleItemIds,
                onProgress = onProgress,
                folderErrorFallback = "Could not update folder permissions",
                itemErrorFallback = "Could not update item permissions",
                folderAction = {},
                itemAction = { itemId ->
                    val state = _inventory.value
                    val current = state.findItem(itemId)
                        ?: throw IllegalArgumentException("Item not found: $itemId")
                    if (isReadOnlyForBulkPermissions(state, current)) {
                        return@runBulkInventoryTargetsAsync
                    }
                    val update = clampBulkPermissionsUpdateForItem(
                        item = current,
                        nextOwnerMask = nextOwnerMask,
                        groupMask = groupMask,
                        everyoneMask = everyoneMask,
                        groupEditableBits = groupEditableBits,
                        everyoneEditableBits = everyoneEditableBits,
                    )
                    val _ = updateInventoryItemPropertiesAsync(itemId, update)
                    onItemUpdated(itemId)
                },
            )
        }
    }

    private fun isReadOnlyForBulkPermissions(
        state: InventoryState,
        item: InventoryItem,
    ): Boolean = with(session) {
        state.isLibraryItem(item) ||
            item.isLink ||
            state.isItemInTrash(item) ||
            state.isItemInCurrentOutfit(item)
    }

    fun clampBulkPermissionsUpdateForItem(
        item: InventoryItem,
        nextOwnerMask: Long?,
        groupMask: Long?,
        everyoneMask: Long?,
        groupEditableBits: Long = InventoryPermissions.PERM_CMT,
        everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
    ): InventoryItemPropertiesUpdate {
        with(session) {
            val allowed = item.effectiveAllowedMask()
            val copyOrTransfer = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER
            val clampedNextOwner = nextOwnerMask?.let { requested ->
                var clampedCmt = (requested and InventoryPermissions.PERM_CMT) and allowed
                if ((allowed and copyOrTransfer) != 0L && (clampedCmt and copyOrTransfer) == 0L) {
                    clampedCmt = when {
                        (allowed and InventoryPermissions.PERM_COPY) != 0L &&
                            (item.nextOwnerMask and InventoryPermissions.PERM_COPY) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_COPY

                        (allowed and InventoryPermissions.PERM_TRANSFER) != 0L &&
                            (item.nextOwnerMask and InventoryPermissions.PERM_TRANSFER) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_TRANSFER

                        (allowed and InventoryPermissions.PERM_TRANSFER) != 0L ->
                            clampedCmt or InventoryPermissions.PERM_TRANSFER

                        else ->
                            clampedCmt or InventoryPermissions.PERM_COPY
                    }
                }
                (item.nextOwnerMask and InventoryPermissions.PERM_CMT.inv()) or clampedCmt
            }
            val clampedGroup = groupMask?.let { requested ->
                val editable = groupEditableBits and InventoryPermissions.PERM_CMT
                ((requested and editable) and allowed) or
                    (item.groupMask and editable.inv())
            }
            val clampedEveryone = everyoneMask?.let { requested ->
                val editable = everyoneEditableBits and InventoryPermissions.PERM_CMT
                ((requested and editable) and allowed) or
                    (item.everyoneMask and editable.inv())
            }
            return InventoryItemPropertiesUpdate(
                nextOwnerMask = clampedNextOwner,
                groupMask = clampedGroup,
                everyoneMask = clampedEveryone,
            )
        }
    }

    suspend fun purgeInventoryFolderInternal(
        folderId: UUID,
        wornAction: WornItemBlockedAction,
    ) {
        with(session) {
            requireConnected()
            val state = _inventory.value
            val existing = state.folders[folderId]
                ?: throw IllegalArgumentException("Folder not found: $folderId")
            if (state.isLibraryFolder(folderId)) {
                val msg = "Library folder \"${existing.name}\" is read-only and cannot be emptied."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LibraryFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            if (state.isCurrentOutfitFolder(folderId)) {
                val msg = "Folders inside Current Outfit cannot be emptied."
                val typedReason = SessionNoticeReason.CurrentOutfitFoldersProtected
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = typedReason,
                    ),
                )
                throw InventoryGuardException(typedReason, msg)
            }
            val isPurgeableSystemFolder = existing.typeDefault == 14 || existing.typeDefault == 16
            if (state.isSystemProtectedFolder(folderId) && !isPurgeableSystemFolder) {
                val msg = "System folder \"${existing.name}\" is protected and cannot be emptied."
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SystemFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            if (state.isUserProtectedFolder(folderId)) {
                val msg = "Protected folder \"${existing.name}\" cannot be emptied. Unprotect it first."
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UserFolderCannotEmpty(existing.name)))
                throw IllegalArgumentException(msg)
            }
            val protectedDescendant = state.firstProtectedDescendant(folderId)
            if (protectedDescendant != null) {
                val msg = "Folder \"${existing.name}\" contains protected folder \"${protectedDescendant.name}\" and cannot be emptied."
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.AncestorContainsProtectedFolder(
                            folderName = existing.name,
                            protectedChildName = protectedDescendant.name,
                        ),
                    ),
                )
                throw IllegalArgumentException(msg)
            }
            requireFolderHasNoWornDescendant(existing, wornAction)
            val prePurgeDescendantIds = _inventory.value.subtreeFolderIds(folderId) - folderId
            inventoryRepository().purgeFolder(folderId.toString())
            var descendantFolderIds: Set<UUID> = emptySet()
            updateInventoryState { st, index ->
                descendantFolderIds = prePurgeDescendantIds + (st.subtreeFolderIds(folderId) - folderId)
                for (fid in descendantFolderIds) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                st.items[folderId]?.forEach { item ->
                    if (index[item.id] == folderId) index.remove(item.id)
                }
                st.copy(
                    folders = st.folders - descendantFolderIds,
                    items = (st.items - descendantFolderIds) + (folderId to emptyList()),
                    loaded = st.loaded - descendantFolderIds,
                )
            }
            if (descendantFolderIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(descendantFolderIds)
            }
            system("Emptied folder")
        }
    }

    fun purgeInventoryFolder(folderId: UUID) {
        with(session) {
            requireConnected()
            scope.launch {
                try {
                    purgeInventoryFolderAsync(folderId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: InventoryGuardException) {
                    // Guard already emitted a typed error notice.
                } catch (e: Exception) {
                    _notices.tryEmit(ViewerNotice.Error(e.message ?: "Could not empty folder", typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.EMPTY_FOLDER, e.message?.takeIf { it.isNotBlank() })))
                }
            }
        }
    }

    suspend fun fetchNotecardBytesByAssetId(assetId: UUID): ByteArray {
        with(session) {
            if (isSentinelTextAssetId(assetId)) {
                throw java.io.IOException("This notecard has no readable asset ID.")
            }
            val cacheKey = "notecard_$assetId"
            val cached = withContext(Dispatchers.IO) { assetDiskCache?.get(cacheKey) }
            if (cached != null) {
                onNotecardCached?.invoke(assetId)
                return cached
            }
            requireConnected()
            val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
                ?: throw java.io.IOException("This region does not offer the ViewerAsset capability.")
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val url = ViewerSession.viewerAssetUrl(cap, "notecard_id", assetId)
            val r = http.get(url, mapOf("Accept" to "application/octet-stream"), 25_000)
            if (!r.ok) {
                throw java.io.IOException("Could not download notecard (HTTP ${r.status}).")
            }
            withContext(Dispatchers.IO) {
                assetDiskCache?.put(cacheKey, r.body, expectedDirGeneration = expectedDirGen)
            }
            onNotecardCached?.invoke(assetId)
            return r.body
        }
    }

    /**
     * Fetches and parses a notecard asset (`AT_NOTECARD = 7`) through the region's `ViewerAsset`
     * capability (`?notecard_id=<assetId>`), preserving any `LLEmbeddedItems` block.
     */
    suspend fun fetchNotecard(item: InventoryItem): ParsedNotecard {
        with(session) {
            requireConnected()
            val resolved = _inventory.value.resolveItem(item)
            if (resolved.isLink) {
                throw java.io.IOException("This linked notecard's original item is not loaded yet.")
            }
            val assetId = resolved.assetId
                ?: throw java.io.IOException("This notecard has no readable asset ID.")
            return fetchNotecardByAssetId(assetId)
        }
    }

    fun createUdpInventoryPacketSender(): UdpInventoryPacketSender = object : UdpInventoryPacketSender {
        private fun requireActiveCircuit(): Circuit = session.circuit ?: throw IllegalStateException("Not connected to simulator circuit")

        override fun createFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            requireActiveCircuit().send(Messages.createInventoryFolder(session.agentId, session.sessionId, folderId, parentId, name, folderType))
        }

        override fun updateFolder(folderId: UUID, parentId: UUID, name: String, folderType: Int) {
            requireActiveCircuit().send(Messages.updateInventoryFolder(session.agentId, session.sessionId, folderId, parentId, name, folderType))
        }

        override fun moveFolder(folderId: UUID, targetFolderId: UUID) {
            requireActiveCircuit().send(Messages.moveInventoryFolder(session.agentId, session.sessionId, folderId, targetFolderId))
        }

        override fun removeFolder(folderId: UUID) {
            requireActiveCircuit().send(Messages.removeInventoryFolder(session.agentId, session.sessionId, folderId))
        }

        override fun purgeFolder(folderId: UUID) {
            requireActiveCircuit().send(Messages.purgeInventoryDescendents(session.agentId, session.sessionId, folderId))
        }

        override fun moveItem(itemId: UUID, targetFolderId: UUID, newName: String) {
            requireActiveCircuit().send(Messages.moveInventoryItem(session.agentId, session.sessionId, itemId, targetFolderId, newName))
        }

        override suspend fun copyItem(
            itemId: UUID,
            targetFolderId: UUID,
            newName: String,
            oldAgentId: UUID?,
        ): String? = with(session) {
            val activeCircuit = circuit ?: return null
            val callbackId = nextInventoryCallbackId()
            val replyDeferred = CompletableDeferred<InventoryItem>()
            val pending = PendingInventoryCreation(
                callbackId = callbackId,
                transactionId = Messages.NULL_UUID,
                syntheticItemId = Messages.NULL_UUID,
                folderId = targetFolderId,
                deferred = replyDeferred,
            )
            registerPendingCreation(pending)
            try {
                activeCircuit.send(
                    Messages.copyInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        oldItemId = itemId,
                        newFolderId = targetFolderId,
                        newName = newName,
                        oldAgentId = oldAgentId ?: agentId,
                        callbackId = callbackId,
                    ),
                )
                withTimeoutOrNull(udpLinkReplyTimeoutMs) { replyDeferred.await() }
                    ?.id
                    ?.takeIf { it != Messages.NULL_UUID && it != itemId && it != targetFolderId }
                    ?.toString()
            } finally {
                pendingCreations.remove(pending)
            }
        }

        override fun updateItem(item: InventoryItem) {
            requireActiveCircuit().send(Messages.updateInventoryItem(session.agentId, session.sessionId, item))
        }

        override fun removeItem(itemId: UUID) {
            requireActiveCircuit().send(Messages.removeInventoryItem(session.agentId, session.sessionId, itemId))
        }

        override suspend fun linkItem(
            folderId: UUID,
            targetId: UUID,
            assetType: Int,
            invType: Int,
            name: String,
            description: String,
        ): String? = with(session) {
            val activeCircuit = requireActiveCircuit()
            val callbackId = nextInventoryCallbackId()
            val transactionId = UUID.randomUUID()
            val deferred = CompletableDeferred<UdpLinkReply>()
            val request = PendingLinkRequest(
                callbackId = callbackId,
                transactionId = transactionId,
                folderId = folderId,
                targetId = targetId,
                deferred = deferred,
            )
            pendingLinkRequests[callbackId] = request
            recordLocalInventoryTransaction(transactionId)
            try {
                activeCircuit.send(
                    Messages.linkInventoryItem(
                        agentId = agentId,
                        sessionId = sessionId,
                        folderId = folderId,
                        oldItemId = targetId,
                        assetType = assetType,
                        invType = invType,
                        name = name,
                        description = description,
                        callbackId = callbackId,
                        transactionId = transactionId,
                    ),
                )
                when (val reply = withTimeoutOrNull(udpLinkReplyTimeoutMs) { deferred.await() }) {
                    is UdpLinkReply.Approved ->
                        reply.itemId
                            ?.takeIf { it != Messages.NULL_UUID && it != targetId }
                            ?.toString()

                    UdpLinkReply.Rejected -> throw java.io.IOException(
                        "Simulator rejected inventory link for $targetId",
                    )

                    null -> null
                }
            } finally {
                pendingLinkRequests.remove(callbackId, request)
            }
        }
    }
}
