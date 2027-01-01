package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal fun ViewerSession.containsLibraryItems(
    inv: InventoryState,
    wearableEntries: List<Pair<WearableType, InventoryItem>>,
    attachmentItems: List<InventoryItem>,
    gestureItems: List<InventoryItem> = emptyList(),
): Boolean = run {
    wearableEntries.any { (_, item) -> inv.isLibraryItem(inv.resolveItem(item)) } ||
        attachmentItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) } ||
        gestureItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) }
}

internal suspend fun ViewerSession.materializeLibraryOutfitItems(
    sourceName: String,
    fixedDestinationFolderId: UUID?,
    wearableEntries: List<Pair<WearableType, InventoryItem>>,
    attachmentItems: List<InventoryItem>,
    gestureItems: List<InventoryItem> = emptyList(),
    keepNonLibraryItem: (InventoryItem) -> InventoryItem = { it },
): MaterializedLibraryOutfit {
    val initialInv = _inventory.value
    val uniqueRequests = LinkedHashMap<UUID, LibraryCopyRequest>()
    val failedSourceIds = LinkedHashSet<UUID>()
    var firstCopyError: Throwable? = null

    fun recordFailure(sourceId: UUID, error: Throwable) {
        val _ = failedSourceIds.add(sourceId)
        if (firstCopyError == null) {
            firstCopyError = error
        }
    }

    fun enqueueLibraryItem(rawItem: InventoryItem) {
        val resolved = initialInv.resolveItem(rawItem)
        if (!initialInv.isLibraryItem(resolved)) return
        if (resolved.id in uniqueRequests || resolved.id in failedSourceIds) return
        if (initialInv.isItemInCurrentOutfit(resolved)) {
            recordFailure(
                resolved.id,
                IllegalArgumentException("Items in Current Outfit cannot be copied directly."),
            )
            return
        }
        if (initialInv.isItemInTrash(resolved)) {
            recordFailure(
                resolved.id,
                IllegalArgumentException("Restore \"${resolved.name}\" from Trash before copying it."),
            )
            return
        }
        if (resolved.isLink) {
            recordFailure(
                resolved.id,
                IllegalArgumentException("Cannot copy inventory link \"${resolved.name}\"."),
            )
            return
        }
        if (!resolved.canOwnerCopy) {
            recordFailure(
                resolved.id,
                IllegalArgumentException("Cannot copy \"${resolved.name}\" because you do not have copy permission."),
            )
            return
        }
        val targetFolderId = fixedDestinationFolderId ?: defaultFolderForAssetType(resolved.assetType)
        if (targetFolderId == Messages.NULL_UUID ||
            initialInv.isLibraryFolder(targetFolderId) ||
            initialInv.isCurrentOutfitFolder(targetFolderId)
        ) {
            recordFailure(
                resolved.id,
                IllegalStateException("Personal inventory is not ready yet; try again in a moment."),
            )
            return
        }
        val sourceOwnerId = initialInv.libraryOwnerId
            ?: resolved.ownerId.takeUnless { it == Messages.NULL_UUID }
            ?: agentId
        uniqueRequests[resolved.id] = LibraryCopyRequest(
            source = resolved,
            targetFolderId = targetFolderId,
            sourceOwnerId = sourceOwnerId,
        )
    }

    for ((_, rawItem) in wearableEntries) enqueueLibraryItem(rawItem)
    for (rawItem in attachmentItems) enqueueLibraryItem(rawItem)
    for (rawItem in gestureItems) enqueueLibraryItem(rawItem)

    val requests = uniqueRequests.values.toList()
    val copiedBySourceId = HashMap<UUID, InventoryItem>(requests.size)

    if (requests.isNotEmpty()) {
        val beforeIdsByFolder = HashMap<UUID, Set<UUID>>()
        for (req in requests) {
            if (req.targetFolderId !in beforeIdsByFolder) {
                beforeIdsByFolder[req.targetFolderId] =
                    initialInv.items[req.targetFolderId].orEmpty().mapTo(HashSet()) { it.id }
            }
        }

        val repo = inventoryRepository()
        val outcomes = arrayOfNulls<LibraryCopyOutcome>(requests.size)
        val nextIndex = AtomicInteger(0)
        val workerCount = minOf(LIBRARY_OUTFIT_COPY_CONCURRENCY, requests.size)
        coroutineScope {
            repeat(workerCount) {
                launch {
                    while (true) {
                        ensureActive()
                        val idx = nextIndex.getAndIncrement()
                        if (idx >= requests.size) break
                        val req = requests[idx]
                        outcomes[idx] = try {
                            if (!isConnectedForOutfitAction()) {
                                LibraryCopyOutcome.Failed(IllegalStateException("Not connected to Second Life"))
                            } else {
                                val returnedIdStr = repo.copyItem(
                                    itemId = req.source.id.toString(),
                                    targetFolderId = req.targetFolderId.toString(),
                                    newName = "",
                                    oldAgentId = req.sourceOwnerId,
                                    notifyFolderMutated = false,
                                )
                                val copiedId = returnedIdStr
                                    ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                                    ?.takeIf {
                                        it != Messages.NULL_UUID &&
                                            it != req.source.id &&
                                            it != req.targetFolderId
                                    }
                                if (copiedId != null) {
                                    LibraryCopyOutcome.Direct(copiedId)
                                } else {
                                    LibraryCopyOutcome.NeedsFolderRefresh
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LibraryCopyOutcome.Failed(e)
                        }
                    }
                }
            }
        }

        val directEntries = ArrayList<Pair<LibraryCopyRequest, UUID>>()
        val refreshRequestsByFolder = LinkedHashMap<UUID, MutableList<LibraryCopyRequest>>()
        for (idx in requests.indices) {
            val req = requests[idx]
            when (val outcome = outcomes[idx]) {
                is LibraryCopyOutcome.Direct -> directEntries += req to outcome.copiedId

                LibraryCopyOutcome.NeedsFolderRefresh -> {
                    val _ = refreshRequestsByFolder.getOrPut(req.targetFolderId) { mutableListOf() }.add(req)
                }

                is LibraryCopyOutcome.Failed -> recordFailure(req.source.id, outcome.error)

                null -> recordFailure(
                    req.source.id,
                    java.io.IOException("Could not copy \"${req.source.name}\" to My Inventory."),
                )
            }
        }

        if (directEntries.isNotEmpty()) {
            val directIds = Array(directEntries.size) { directEntries[it].second }
            recordLocalInventoryIds(*directIds)
            val byFolder = LinkedHashMap<UUID, MutableList<Pair<UUID, InventoryItem>>>()
            for ((req, copiedId) in directEntries) {
                val synthetic = req.source.copy(
                    id = copiedId,
                    parentId = req.targetFolderId,
                    name = req.source.name,
                    ownerId = agentId,
                ).withRecomputedCrc32()
                val _ = byFolder.getOrPut(req.targetFolderId) { mutableListOf() }.add(copiedId to synthetic)
            }
            updateInventoryState(folderIndexMaintained = true) { st, index ->
                val nextItems = st.items.toMutableMap()
                val nextFolders = st.folders.toMutableMap()
                var foldersChanged = false
                for ((folderId, additions) in byFolder) {
                    val currentDest = st.items[folderId].orEmpty()
                    val existingById = currentDest.associateBy { it.id }
                    val addedIds = HashSet<UUID>(additions.size)
                    val resolvedAdditions = ArrayList<InventoryItem>(additions.size)
                    for ((copiedId, synthetic) in additions) {
                        val _ = addedIds.add(copiedId)
                        resolvedAdditions += existingById[copiedId] ?: synthetic
                        index[copiedId] = folderId
                    }
                    val merged = ArrayList<InventoryItem>(currentDest.size + resolvedAdditions.size)
                    for (existing in currentDest) {
                        if (existing.id !in addedIds) {
                            merged += existing
                        }
                    }
                    merged.addAll(resolvedAdditions)
                    merged.sortWith(compareBy(LocaleCollation.stringComparator()) { it.name })
                    nextItems[folderId] = merged
                    st.folders[folderId]?.let { existingFolder ->
                        nextFolders[folderId] = existingFolder.copy(version = existingFolder.version + additions.size)
                        foldersChanged = true
                    }
                }
                if (foldersChanged) {
                    st.copy(items = nextItems, folders = nextFolders)
                } else {
                    st.copy(items = nextItems)
                }
            }
            val latestInv = _inventory.value
            for ((req, copiedId) in directEntries) {
                val copiedItem = latestInv.findItem(copiedId)
                if (copiedItem == null || latestInv.isLibraryItem(copiedItem)) {
                    recordFailure(
                        req.source.id,
                        java.io.IOException("Could not copy \"${req.source.name}\" to My Inventory."),
                    )
                } else {
                    copiedBySourceId[req.source.id] = copiedItem
                }
            }
        }

        if (refreshRequestsByFolder.isNotEmpty()) {
            val claimedIds = HashSet<UUID>(directEntries.size)
            for ((_, copiedId) in directEntries) {
                val _ = claimedIds.add(copiedId)
            }
            val targetFolderIds = refreshRequestsByFolder.keys.toList()
            val refreshErrorsByFolder = HashMap<UUID, Throwable>()
            if (targetFolderIds.size == 1) {
                val singleFolderId = targetFolderIds[0]
                try {
                    fetchInventoryFolder(singleFolderId, force = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    refreshErrorsByFolder[singleFolderId] = t
                }
            } else {
                try {
                    val _ = fetchInventoryFoldersBatchImpl(
                        folderIds = targetFolderIds,
                        requireAllRequested = true,
                        force = true,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    for (targetFolderId in targetFolderIds) {
                        try {
                            fetchInventoryFolder(targetFolderId, force = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (folderError: Throwable) {
                            refreshErrorsByFolder[targetFolderId] = folderError
                        }
                    }
                }
            }
            val matchedFallbackIds = ArrayList<UUID>()
            for ((targetFolderId, folderRequests) in refreshRequestsByFolder) {
                val refreshError = refreshErrorsByFolder[targetFolderId]
                val beforeIds = beforeIdsByFolder[targetFolderId].orEmpty()
                val latestInv = _inventory.value
                val folderItems = latestInv.items[targetFolderId].orEmpty()
                for (req in folderRequests) {
                    val candidates = folderItems.filter { candidate ->
                        candidate.id != Messages.NULL_UUID &&
                            candidate.id != req.source.id &&
                            candidate.id != targetFolderId &&
                            candidate.id !in beforeIds &&
                            candidate.id !in claimedIds &&
                            candidate.assetType == req.source.assetType &&
                            (req.source.assetId == null || candidate.assetId == null || candidate.assetId == req.source.assetId)
                    }
                    val matched = candidates.firstOrNull { it.name.equals(req.source.name, ignoreCase = true) }
                        ?: candidates.firstOrNull()
                    if (matched == null || latestInv.isLibraryItem(matched)) {
                        recordFailure(
                            req.source.id,
                            java.io.IOException(
                                "Server did not confirm inventory copy of \"${req.source.name}\".",
                                refreshError,
                            ),
                        )
                    } else {
                        val _ = claimedIds.add(matched.id)
                        matchedFallbackIds += matched.id
                        copiedBySourceId[req.source.id] = matched
                    }
                }
            }
            if (matchedFallbackIds.isNotEmpty()) {
                recordLocalInventoryIds(*matchedFallbackIds.toTypedArray())
            }
        }
    }

    fun resolveMaterialized(rawItem: InventoryItem): InventoryItem? {
        val currentInv = _inventory.value
        val resolved = currentInv.resolveItem(rawItem)
        if (!currentInv.isLibraryItem(resolved)) return keepNonLibraryItem(rawItem)
        return copiedBySourceId[resolved.id]
    }

    val materializedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
    val materializedWearables = mutableListOf<InventoryItem>()
    for ((slot, rawItem) in wearableEntries) {
        val materialized = resolveMaterialized(rawItem)
        if (materialized != null) {
            materializedWearableEntries += slot to materialized
            materializedWearables += materialized
        }
    }
    val materializedAttachments = attachmentItems.mapNotNull(::resolveMaterialized)
    val materializedGestures = gestureItems.mapNotNull(::resolveMaterialized)

    if (materializedWearables.isEmpty() && materializedAttachments.isEmpty() && materializedGestures.isEmpty()) {
        val msg = firstCopyError?.message?.takeIf { it.isNotBlank() }
            ?: "Could not copy \"$sourceName\" to My Inventory."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.CopyToMyInventoryFailed(
                    sourceName,
                    firstCopyError?.message?.takeIf { it.isNotBlank() },
                ),
            ),
        )
        return MaterializedLibraryOutfit(
            wearableEntries = emptyList(),
            wearableItems = emptyList(),
            attachmentItems = emptyList(),
            gestureItems = emptyList(),
            failureMessage = msg,
        )
    }
    if (failedSourceIds.isNotEmpty()) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = "Skipped ${failedSourceIds.size} item${if (failedSourceIds.size == 1) "" else "s"} that could not be copied from \"$sourceName\".",
                typedReason = SessionNoticeReason.CopySkippedItems(failedSourceIds.size, sourceName),
            ),
        )
    }
    return MaterializedLibraryOutfit(
        wearableEntries = materializedWearableEntries,
        wearableItems = materializedWearables,
        attachmentItems = materializedAttachments,
        gestureItems = materializedGestures,
    )
}
