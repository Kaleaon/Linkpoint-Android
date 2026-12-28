package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.INVENTORY_FETCH_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.MAX_SUBTREE_PREFETCH_ITERATIONS
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal fun ViewerSession.preserveOmittedItemMetadata(
    incoming: InventoryItem,
    prior: InventoryItem?,
): InventoryItem {
    if (prior == null) return incoming
    val effectiveThumbnailId = incoming.thumbnailId ?: prior.thumbnailId
    val effectiveLastOwnerId = if (incoming.lastOwnerId != Messages.NULL_UUID) {
        incoming.lastOwnerId
    } else {
        prior.lastOwnerId
    }
    if (effectiveThumbnailId == incoming.thumbnailId && effectiveLastOwnerId == incoming.lastOwnerId) {
        return incoming
    }
    return incoming.copy(
        thumbnailId = effectiveThumbnailId,
        lastOwnerId = effectiveLastOwnerId,
    )
}

internal fun ViewerSession.applyFetchedInventoryBatchForTest(
    folderUpdates: List<InventoryFolder>,
    newItems: Map<UUID, List<InventoryItem>>,
    refreshedParents: Set<UUID> = newItems.keys,
    preserveOmittedItemMetadata: Boolean = false,
) {
    applyFetchedInventoryFolders(
        folderUpdates = folderUpdates,
        newItems = newItems,
        refreshedParents = refreshedParents,
        preserveOmittedItemMetadata = preserveOmittedItemMetadata,
    )
}

internal fun ViewerSession.applyFetchedInventoryFolders(
    folderUpdates: List<InventoryFolder>,
    newItems: Map<UUID, List<InventoryItem>>,
    fetchedFolderVersions: Map<UUID, Int> = emptyMap(),
    childCategoriesWithVersion: Set<UUID> = emptySet(),
    fetchedFolderMeta: Map<UUID, FetchedFolderMeta> = emptyMap(),
    skippedRecords: Int = 0,
    refreshedParents: Set<UUID> = newItems.keys,
    preserveOmittedItemMetadata: Boolean = false,
) {
    val ignored = applyFetchedInventoryFolderBatches(
        listOf(
            ParsedFolderBatch(
                folderUpdates = folderUpdates,
                newItems = newItems,
                fetchedFolderVersions = fetchedFolderVersions,
                childCategoriesWithVersion = childCategoriesWithVersion,
                fetchedFolderMeta = fetchedFolderMeta,
                skippedRecords = skippedRecords,
                refreshedParents = refreshedParents,
                preserveOmittedItemMetadata = preserveOmittedItemMetadata,
            ),
        ),
    )
    if (ignored.skeletonStructureChanged) {
        // Skeleton version already updated under inventoryLock.
    }
}

internal fun ViewerSession.applyFetchedInventoryFolderBatches(
    batches: List<ParsedFolderBatch>,
): ApplyFolderBatchResult {
    return run {
        if (batches.isEmpty()) {
            val currentVersion = folderSkeletonVersion
            return ApplyFolderBatchResult(
                addedFolders = emptyList(),
                skeletonStructureChanged = false,
                preApplySkeletonVersion = currentVersion,
                postApplySkeletonVersion = currentVersion,
            )
        }
        val addedFolders = ArrayList<InventoryFolder>()
        var skeletonStructureChanged = false
        var evictedFolderCount = 0
        var preApplySkeletonVersion = 0L
        var postApplySkeletonVersion = 0L
        val allRefreshedParents = LinkedHashSet<UUID>()
        val allFetchedFolderVersions = HashMap<UUID, Int>()
        val allFolderUpdateIds = ArrayList<UUID>()
        val allNewItemIds = ArrayList<UUID>()

        updateInventoryState(folderIndexMaintained = true) { st, index ->
            preApplySkeletonVersion = folderSkeletonVersion
            ensureFolderChildrenIndexLocked(st.folders)

            val mergedFolders = LinkedHashMap<UUID, InventoryFolder>()
            val returnedChildren = HashMap<UUID, HashSet<UUID>>()
            val combinedNewItems = LinkedHashMap<UUID, List<InventoryItem>>()
            val combinedMeta = HashMap<UUID, FetchedFolderMeta>()
            val removedFolders = LinkedHashSet<UUID>()

            for (batch in batches) {
                allRefreshedParents.addAll(batch.refreshedParents)
                allFetchedFolderVersions.putAll(batch.fetchedFolderVersions)
                combinedMeta.putAll(batch.fetchedFolderMeta)
                for ((fid, list) in batch.newItems) {
                    combinedNewItems[fid] = if (!batch.preserveOmittedItemMetadata || list.isEmpty()) {
                        list
                    } else {
                        val priorList = combinedNewItems[fid] ?: st.items[fid]
                        val priorById = if (priorList.isNullOrEmpty()) {
                            emptyMap()
                        } else {
                            HashMap<UUID, InventoryItem>(priorList.size).also { map ->
                                for (priorItem in priorList) {
                                    map[priorItem.id] = priorItem
                                }
                            }
                        }
                        list.map { incoming ->
                            val priorItem = priorById[incoming.id] ?: index[incoming.id]
                                ?.takeIf { it != fid }
                                ?.let { prevFid ->
                                    (combinedNewItems[prevFid] ?: st.items[prevFid])?.firstOrNull { it.id == incoming.id }
                                }
                            val merged = preserveOmittedItemMetadata(incoming, priorItem)
                            if (merged.crc32 != 0L || merged === incoming) {
                                merged
                            } else {
                                merged.copy(crc32 = merged.computeCrc32())
                            }
                        }
                    }
                }
                for (fetched in batch.folderUpdates) {
                    val prior = mergedFolders[fetched.id] ?: st.folders[fetched.id]
                    val effectiveType = if (fetched.typeDefault != -1) fetched.typeDefault else (prior?.typeDefault ?: -1)
                    val effectiveVersion = if (fetched.id in batch.childCategoriesWithVersion) fetched.version else (prior?.version ?: fetched.version)
                    val effectiveDescendents = if (fetched.descendents >= 0) fetched.descendents else (prior?.descendents ?: -1)
                    val effectiveThumbnailId = if (fetched.id in batch.childCategoriesWithThumbnail) {
                        fetched.thumbnailId
                    } else {
                        fetched.thumbnailId ?: prior?.thumbnailId
                    }
                    mergedFolders[fetched.id] = fetched.copy(
                        typeDefault = effectiveType,
                        version = effectiveVersion,
                        descendents = effectiveDescendents,
                        thumbnailId = effectiveThumbnailId,
                    )
                    allFolderUpdateIds.add(fetched.id)
                }
            }

            // Apply parent-child updates from the final post-merge mergedFolders map before
            // pruning missing children so reparented folders are already detached from their
            // old parents and each folder maps to one authoritative post-merge parent.
            var skeletonChanged = false
            for ((fid, updatedFolder) in mergedFolders) {
                val prior = st.folders[fid]
                val oldParent = folderParentIndex[fid]
                val newParent = updatedFolder.parentId?.takeIf { it != fid }
                if (newParent != null) {
                    val _ = returnedChildren.getOrPut(newParent) { HashSet() }.add(fid)
                }
                if (oldParent != newParent) {
                    if (oldParent != null) {
                        val _ = folderChildrenIndex[oldParent]?.remove(fid)
                    }
                    if (newParent != null) {
                        folderParentIndex[fid] = newParent
                        val _ = folderChildrenIndex.getOrPut(newParent) { LinkedHashSet() }.add(fid)
                    } else {
                        val _ = folderParentIndex.remove(fid)
                    }
                }
                if (prior == null) {
                    val _ = addedFolders.add(updatedFolder)
                    skeletonChanged = true
                } else if (
                    prior.parentId != updatedFolder.parentId ||
                    prior.name != updatedFolder.name ||
                    prior.typeDefault != updatedFolder.typeDefault
                ) {
                    skeletonChanged = true
                    skeletonStructureChanged = true
                }
            }

            // Resolve removed direct children and their subtrees using the updated session-owned
            // folderChildrenIndex instead of triggering InventoryState.childrenByParent rebuilds.
            for (batch in batches) {
                if (batch.skippedRecords > 0) continue
                for (parentId in batch.refreshedParents) {
                    val meta = batch.fetchedFolderMeta[parentId]
                    val expected = meta?.descendents
                    if (expected != null && expected >= 0 && meta.returnedCount < expected) continue
                    val existingChildren = folderChildrenIndex[parentId] ?: continue
                    val returnedSet = returnedChildren[parentId]
                    for (childId in existingChildren) {
                        if (childId in allRefreshedParents) continue
                        if (returnedSet == null || childId !in returnedSet) {
                            collectSubtreeFolderIdsLocked(childId, removedFolders, allRefreshedParents)
                        }
                    }
                }
            }

            for (fid in removedFolders) {
                st.items[fid]?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
                val _ = folderAccessOrder.remove(fid)
                val oldParent = folderParentIndex.remove(fid)
                if (oldParent != null) {
                    val _ = folderChildrenIndex[oldParent]?.remove(fid)
                }
                val _ = folderChildrenIndex.remove(fid)
            }
            for (fid in combinedNewItems.keys) {
                st.items[fid]?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
            }
            val staleItemIdsByPriorFolder = HashMap<UUID, HashSet<UUID>>()
            for ((fid, list) in combinedNewItems) {
                for (item in list) {
                    if (item.id == Messages.NULL_UUID) continue
                    val priorFolder = index[item.id]
                    if (priorFolder != null && priorFolder != fid && priorFolder !in removedFolders) {
                        val _ = staleItemIdsByPriorFolder.getOrPut(priorFolder) { HashSet() }.add(item.id)
                    }
                    index[item.id] = fid
                    val _ = allNewItemIds.add(item.id)
                    val _ = confirmedMissingInventoryItemIds.remove(item.id)
                }
            }
            val strippedPriorFolders = if (staleItemIdsByPriorFolder.isEmpty()) {
                emptyMap()
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(staleItemIdsByPriorFolder.size).apply {
                    for ((priorFolder, staleIds) in staleItemIdsByPriorFolder) {
                        val sourceList = combinedNewItems[priorFolder] ?: st.items[priorFolder] ?: continue
                        val filtered = sourceList.filterNot { it.id in staleIds }
                        if (filtered.size != sourceList.size) {
                            this[priorFolder] = filtered
                        }
                    }
                }
            }
            val updatedFolders: Map<UUID, List<InventoryItem>> = if (strippedPriorFolders.isEmpty()) {
                combinedNewItems
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(combinedNewItems.size + strippedPriorFolders.size).apply {
                    putAll(combinedNewItems)
                    putAll(strippedPriorFolders)
                }
            }

            if (removedFolders.isNotEmpty()) {
                skeletonChanged = true
                skeletonStructureChanged = true
            }
            if (skeletonChanged) {
                folderSkeletonVersion++
            }
            postApplySkeletonVersion = folderSkeletonVersion

            val needsFolderCopy = removedFolders.isNotEmpty() ||
                mergedFolders.isNotEmpty() ||
                combinedMeta.any { (fid, meta) ->
                    val existing = st.folders[fid] ?: return@any false
                    val nextVer = meta.version ?: allFetchedFolderVersions[fid] ?: existing.version
                    val nextDesc = meta.descendents ?: existing.descendents
                    val nextThumb = if (meta.hasThumbnail) meta.thumbnailId else existing.thumbnailId
                    nextVer != existing.version || nextDesc != existing.descendents || nextThumb != existing.thumbnailId
                } ||
                allFetchedFolderVersions.any { (fid, ver) ->
                    fid !in combinedMeta && st.folders[fid]?.let { it.version != ver } == true
                }

            val nextFolders = if (!needsFolderCopy) {
                st.folders
            } else {
                LinkedHashMap<UUID, InventoryFolder>(st.folders.size + mergedFolders.size).apply {
                    putAll(st.folders)
                    for (fid in removedFolders) remove(fid)
                    putAll(mergedFolders)
                    // Persist version and descendents metadata reported on the fetched parent folder record(s).
                    for ((fid, meta) in combinedMeta) {
                        val existing = this[fid] ?: continue
                        val nextVer = meta.version ?: allFetchedFolderVersions[fid] ?: existing.version
                        val nextDesc = meta.descendents ?: existing.descendents
                        val nextThumb = if (meta.hasThumbnail) meta.thumbnailId else existing.thumbnailId
                        if (nextVer != existing.version || nextDesc != existing.descendents || nextThumb != existing.thumbnailId) {
                            this[fid] = existing.copy(
                                version = nextVer,
                                descendents = nextDesc,
                                thumbnailId = nextThumb,
                            )
                        }
                    }
                    for ((fid, ver) in allFetchedFolderVersions) {
                        if (fid in combinedMeta) continue
                        this[fid]?.let { existing ->
                            if (existing.version != ver) {
                                this[fid] = existing.copy(version = ver)
                            }
                        }
                    }
                }
            }

            val nextItems = if (removedFolders.isEmpty() && updatedFolders.isEmpty()) {
                st.items
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(st.items.size + updatedFolders.size).apply {
                    putAll(st.items)
                    for (fid in removedFolders) remove(fid)
                    putAll(updatedFolders)
                }
            }

            val nextLoaded = if (removedFolders.isEmpty() && allRefreshedParents.all { it in st.loaded }) {
                st.loaded
            } else {
                LinkedHashSet<UUID>(st.loaded.size + allRefreshedParents.size).apply {
                    addAll(st.loaded)
                    removeAll(removedFolders)
                    addAll(allRefreshedParents)
                }
            }

            for (fid in allRefreshedParents) {
                touchFolderAccessLocked(fid)
            }
            for (fid in combinedNewItems.keys) {
                touchFolderAccessLocked(fid)
            }

            val updatedState = st.copyWithFolderItemsDelta(
                folders = nextFolders,
                items = nextItems,
                loaded = nextLoaded,
                removedFolderIds = removedFolders,
                updatedFolders = updatedFolders,
                removedTreeFolderIds = removedFolders,
                updatedTreeFolderIds = mergedFolders.keys,
                addedLoadedIds = allRefreshedParents,
            )
            // Clear pending no-copy rez guards before publishing the refreshed folder state
            // so observers reacting to the reloaded folder can retry immediately without racing.
            clearPendingNoCopyRezzesForFolders(allRefreshedParents)
            if (index.size > inventoryMaxLoadedItems || nextLoaded.size > inventoryMaxLoadedFolders) {
                val (evictedState, evicted) = evictColdFoldersLocked(
                    st = updatedState,
                    index = index,
                    targetMaxItems = inventoryMaxLoadedItems,
                    targetMaxFolders = inventoryMaxLoadedFolders,
                    extraProtectedIds = allRefreshedParents,
                )
                evictedFolderCount = evicted
                evictedState
            } else {
                updatedState
            }
        }
        val cofId = currentOutfitFolderId()
        if (cofId != null && cofId in allFetchedFolderVersions) {
            appearanceBakeCoordinator.markCofVersionFresh()
        }
        if (cofId != null && (cofId in allFetchedFolderVersions || cofId in allRefreshedParents)) {
            reconcileWornWearablesWithCof()
        }
        recordKnownInventoryIds(
            buildList(allRefreshedParents.size + allFetchedFolderVersions.size + allFolderUpdateIds.size + allNewItemIds.size) {
                addAll(allRefreshedParents)
                addAll(allFetchedFolderVersions.keys)
                addAll(allFolderUpdateIds)
                addAll(allNewItemIds)
            },
        )
        if (allFolderUpdateIds.isNotEmpty() || allNewItemIds.isNotEmpty()) {
            trashPendingDeclinedOffers(
                candidateIds = buildList(allFolderUpdateIds.size + allNewItemIds.size) {
                    addAll(allFolderUpdateIds)
                    addAll(allNewItemIds)
                },
                fromFetchedInventory = true,
            )
        }
        return ApplyFolderBatchResult(
            addedFolders = addedFolders,
            skeletonStructureChanged = skeletonStructureChanged,
            evictedFolderCount = evictedFolderCount,
            preApplySkeletonVersion = preApplySkeletonVersion,
            postApplySkeletonVersion = postApplySkeletonVersion,
        )
    }
}

/**
 * Merge live simulator inventory updates (`UpdateCreateInventoryItem` Low 267 and
 * `BulkUpdateInventory` Low 281) into [_inventory] and broadcast an [InventoryDeliveryEvent].
 */
internal fun ViewerSession.mergeLiveInventoryUpdate(
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    replaceItemIds: Set<UUID> = emptySet(),
) {
    if (folders.isEmpty() && items.isEmpty()) return
    val touchedFolders = LinkedHashSet<UUID>()
    updateInventoryState { st, index ->
        val nextFolders = if (folders.isNotEmpty()) {
            LinkedHashMap(st.folders).also { map ->
                for (folder in folders) {
                    if (folder.id == Messages.NULL_UUID) continue
                    val prior = map[folder.id]
                    val effectiveType = if (folder.typeDefault != -1) folder.typeDefault else (prior?.typeDefault ?: -1)
                    val effectiveParent = folder.parentId ?: prior?.parentId
                    map[folder.id] = folder.copy(
                        parentId = effectiveParent,
                        name = folder.name.ifBlank { prior?.name ?: "" },
                        typeDefault = effectiveType,
                        version = if (folder.version != 0) folder.version else (prior?.version ?: 0),
                        descendents = if (folder.descendents >= 0) folder.descendents else (prior?.descendents ?: -1),
                        thumbnailId = folder.thumbnailId ?: prior?.thumbnailId,
                    )
                    touchedFolders += folder.id
                    effectiveParent?.let { touchedFolders += it }
                }
            }
        } else {
            st.folders
        }
        val mutableLists = HashMap<UUID, ArrayList<InventoryItem>>()
        val foldersToSort = LinkedHashSet<UUID>()
        if (replaceItemIds.isNotEmpty()) {
            for (replaceId in replaceItemIds) {
                val priorFolder = index.remove(replaceId) ?: continue
                val prevList = mutableLists[priorFolder]
                    ?: st.items[priorFolder]?.let { ArrayList(it).also { copy -> mutableLists[priorFolder] = copy } }
                if (prevList != null && prevList.removeAll { it.id == replaceId }) {
                    touchedFolders += priorFolder
                }
            }
        }
        for (raw in items) {
            if (raw.id == Messages.NULL_UUID || raw.parentId == Messages.NULL_UUID) continue
            // Remove from any previous folder if the item was moved, resolved in O(1) via itemParentIndex.
            val priorFolder = index[raw.id]
            var priorItem: InventoryItem? = null
            if (priorFolder != null && priorFolder != raw.parentId) {
                val prevList = mutableLists[priorFolder]
                    ?: st.items[priorFolder]?.let { ArrayList(it).also { copy -> mutableLists[priorFolder] = copy } }
                if (prevList != null) {
                    priorItem = prevList.firstOrNull { it.id == raw.id }
                    val _ = prevList.removeAll { it.id == raw.id }
                }
            }
            val destList = mutableLists.getOrPut(raw.parentId) {
                ArrayList(st.items[raw.parentId].orEmpty())
            }
            val existingIdx = destList.indexOfFirst { it.id == raw.id }
            if (priorItem == null && existingIdx >= 0) {
                priorItem = destList[existingIdx]
            }
            val mergedMetadata = preserveOmittedItemMetadata(raw, priorItem)
            val item = if (mergedMetadata.crc32 != 0L) {
                mergedMetadata
            } else {
                mergedMetadata.copy(crc32 = mergedMetadata.computeCrc32())
            }
            if (existingIdx >= 0) {
                destList[existingIdx] = item
            } else {
                destList.add(item)
            }
            index[item.id] = item.parentId
            val _ = confirmedMissingInventoryItemIds.remove(item.id)
            foldersToSort += item.parentId
            touchedFolders += item.parentId
        }
        val nextItems = if (mutableLists.isNotEmpty()) {
            for (fid in foldersToSort) {
                mutableLists[fid]?.sortBy { it.name.lowercase() }
            }
            LinkedHashMap<UUID, List<InventoryItem>>(st.items).apply {
                putAll(mutableLists)
            }
        } else {
            st.items
        }
        st.copyWithFolderItemsDelta(
            folders = nextFolders,
            items = nextItems,
            updatedFolders = mutableLists,
        )
    }
    _inventoryDeliveries.tryEmit(
        InventoryDeliveryEvent(
            folderIds = touchedFolders,
            folders = folders,
            items = items,
        ),
    )
}
