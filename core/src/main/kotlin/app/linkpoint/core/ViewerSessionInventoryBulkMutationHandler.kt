package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AIS_BULK_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.UDP_BULK_THROTTLE_MS
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal suspend fun ViewerSession.restoreFromTrashAsyncImpl(itemId: UUID): UUID {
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

internal suspend fun ViewerSession.restoreFolderFromTrashAsyncImpl(folderId: UUID): UUID {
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

internal suspend fun ViewerSession.removeInventoryItemAsyncImpl(itemId: UUID) {
    requireConnected()
    val state = _inventory.value
    val source = state.findItem(itemId)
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
        requireItemNotInProtectedFolder(it, actionDescription = "deleted", state = state)
    }
    requireItemNotActivelyWorn(itemId, source, WornItemBlockedAction.DELETE)
    requireRlvaItemMutationAllowed(itemId, source, InventoryRlvaGuard.ItemMutationAction.DELETE)
    inventoryRepository().deleteItem(
        itemId = itemId.toString(),
        parentFolderId = source?.parentId?.toString(),
    )
    updateInventoryState { st, index ->
        index.remove(itemId)
        st.copy(items = st.items.mapValues { (_, list) -> list.filterNot { it.id == itemId } })
    }
}

internal fun ViewerSession.removeInventoryItemImpl(itemId: UUID) {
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

private fun ViewerSession.shouldThrottleBulkUdp(): Boolean {
    val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
    return aisUrl == null || inventoryRepository().isAisDisabled
}

/**
 * Execute a bulk inventory mutation across [folderIds] and [itemIds] after pruning selected
 * descendants. Runs sequentially with [UDP_BULK_THROTTLE_MS] pacing when UDP throttling is
 * active; otherwise runs up to [AIS_BULK_CONCURRENCY] AISv3 HTTP mutations concurrently,
 * seamlessly serializing any remaining targets through a UDP throttle mutex if AISv3 becomes
 * disabled mid-batch.
 */
private suspend fun ViewerSession.runBulkInventoryTargetsAsync(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    onProgress: (done: Int, total: Int) -> Unit,
    folderErrorFallback: String,
    itemErrorFallback: String,
    folderAction: suspend (UUID) -> Unit,
    itemAction: suspend (UUID) -> Unit,
): BulkInventoryResult {
    val (uniqueFolders, uniqueItems) = _inventory.value.pruneSelectedDescendants(folderIds, itemIds)
    val total = uniqueFolders.size + uniqueItems.size
    if (total == 0) return BulkInventoryResult(succeeded = 0, failed = 0)

    val targets = ArrayList<Pair<UUID, Boolean>>(total)
    for (folderId in uniqueFolders) targets.add(folderId to true)
    for (itemId in uniqueItems) targets.add(itemId to false)

    if (shouldThrottleBulkUdp()) {
        var succeeded = 0
        var failed = 0
        val succeededIds = LinkedHashSet<UUID>()
        val failedIds = LinkedHashSet<UUID>()
        val errors = ArrayList<String>()
        var done = 0
        for ((id, isFolder) in targets) {
            try {
                if (isFolder) folderAction(id) else itemAction(id)
                succeeded++
                succeededIds.add(id)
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
            succeededIds = succeededIds,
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
    val succeededIds = LinkedHashSet<UUID>()
    val failedIds = LinkedHashSet<UUID>()
    val errors = ArrayList<String>()
    for (idx in targets.indices) {
        val error = outcomeErrors[idx]
        if (error == null) {
            succeeded++
            succeededIds.add(targets[idx].first)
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
        succeededIds = succeededIds,
    )
}

/**
 * Move multiple inventory folders and/or items to [destinationFolderId], running up to
 * [AIS_BULK_CONCURRENCY] AISv3 mutations concurrently while rate-limiting sequential UDP
 * fallback calls to avoid flooding the simulator circuit on large selections.
 */
internal suspend fun ViewerSession.moveInventoryTargetsBulkAsyncImpl(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    destinationFolderId: UUID,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
    requireConnected()
    requireValidInventoryDestination(destinationFolderId = destinationFolderId, allowTrash = false)
    requireRlvaDestinationAllowed(destinationFolderId)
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

/**
 * Move multiple inventory folders and/or items to Trash, strictly guarding against
 * protected system folders and Trash/Lost and Found roots while running AISv3 mutations
 * concurrently and rate-limiting UDP fallbacks.
 */
internal suspend fun ViewerSession.trashInventoryTargetsBulkAsyncImpl(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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
                val protectedAncestor = state.firstProtectedAncestor(folderId)
                if (protectedAncestor != null) {
                    val msg = "Folder \"${folder.name}\" is inside protected folder \"${protectedAncestor.name}\" and cannot be moved to Trash. Unprotect \"${protectedAncestor.name}\" first."
                    val typedReason = SessionNoticeReason.FolderInsideProtectedAncestor(
                        folderName = folder.name,
                        protectedAncestorName = protectedAncestor.name,
                    )
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = msg,
                            typedReason = typedReason,
                        ),
                    )
                    throw InventoryGuardException(typedReason, msg)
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

/**
 * Wear/add multiple wearable or attachable inventory items together, rate-limiting
 * UDP attachment/wearable calls to avoid flooding the simulator circuit.
 */
internal suspend fun ViewerSession.wearOrAddItemsBulkAsyncImpl(
    items: List<InventoryItem>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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
                            5, 13 -> wearItemResultInternal(item, replace = false)
                            6, 49 -> attachInventoryItemResultInternal(item, attachmentPt = 0, add = true)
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

/**
 * Take off or detach multiple worn/attached inventory items, rate-limiting UDP packets.
 */
internal suspend fun ViewerSession.detachItemsBulkAsyncImpl(
    items: List<InventoryItem>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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

/**
 * Offer multiple transferable items and/or non-protected folders to [recipientId],
 * rate-limiting outbound `ImprovedInstantMessage` inventory offers.
 */
internal suspend fun ViewerSession.shareInventoryTargetsBulkAsyncImpl(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    recipientId: UUID,
    recipientName: String = "",
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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

/**
 * Restore multiple trashed folders and/or items back to their default inventory folders,
 * pruning selected descendants, running AISv3 mutations concurrently, and rate-limiting
 * UDP fallbacks.
 */
internal suspend fun ViewerSession.restoreInventoryTargetsBulkAsyncImpl(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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

/**
 * Permanently remove multiple inventory folders and/or items, pruning selected descendants,
 * running AISv3 mutations concurrently, and rate-limiting UDP fallbacks.
 */
internal suspend fun ViewerSession.deleteInventoryTargetsPermanentlyBulkAsyncImpl(
    folderIds: List<UUID>,
    itemIds: List<UUID>,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): BulkInventoryResult {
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

/**
 * Update Next Owner, Group, and/or Everyone permission masks across multiple inventory items.
 *
 * Runs up to [AIS_BULK_CONCURRENCY] AISv3 `PATCH /item/{itemId}` mutations concurrently with
 * sequential [UDP_BULK_THROTTLE_MS] UDP fallback, skips read-only targets (Library, links,
 * Trash, and Current Outfit) without sending grid requests, clamps requested masks per item
 * against [InventoryItem.effectiveAllowedMask], and preserves Second Life's Next-Owner
 * Copy-or-Transfer invariant whenever the item allows Copy or Transfer.
 */
internal suspend fun ViewerSession.updateInventoryPermissionsBulkAsyncImpl(
    itemIds: List<UUID>,
    nextOwnerMask: Long? = null,
    groupMask: Long? = null,
    everyoneMask: Long? = null,
    groupEditableBits: Long = InventoryPermissions.PERM_CMT,
    everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    onItemUpdated: (UUID) -> Unit = {},
): BulkInventoryResult {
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

private fun ViewerSession.isReadOnlyForBulkPermissions(
    state: InventoryState,
    item: InventoryItem,
): Boolean = run {
    state.isLibraryItem(item) ||
        item.isLink ||
        state.isItemInTrash(item) ||
        state.isItemInCurrentOutfit(item)
}

internal fun ViewerSession.clampBulkPermissionsUpdateForItem(
    item: InventoryItem,
    nextOwnerMask: Long?,
    groupMask: Long?,
    everyoneMask: Long?,
    groupEditableBits: Long = InventoryPermissions.PERM_CMT,
    everyoneEditableBits: Long = InventoryPermissions.PERM_CMT,
): InventoryItemPropertiesUpdate {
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

internal suspend fun ViewerSession.purgeInventoryFolderInternal(
    folderId: UUID,
    wornAction: WornItemBlockedAction,
) {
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
    val protectedAncestor = state.firstProtectedAncestor(folderId)
    if (protectedAncestor != null) {
        val msg = "Folder \"${existing.name}\" is inside protected folder \"${protectedAncestor.name}\" and cannot be emptied. Unprotect \"${protectedAncestor.name}\" first."
        val typedReason = SessionNoticeReason.FolderInsideProtectedAncestor(
            folderName = existing.name,
            protectedAncestorName = protectedAncestor.name,
        )
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = msg,
                typedReason = typedReason,
            ),
        )
        throw InventoryGuardException(typedReason, msg)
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
    val rlvaAction = when (wornAction) {
        WornItemBlockedAction.DELETE -> InventoryRlvaGuard.FolderMutationAction.DELETE

        WornItemBlockedAction.EMPTY,
        WornItemBlockedAction.TRASH,
        WornItemBlockedAction.SHARE,
        WornItemBlockedAction.ADD_TO_OBJECT,
        WornItemBlockedAction.REZ,
        -> InventoryRlvaGuard.FolderMutationAction.PURGE
    }
    requireRlvaFolderMutationAllowed(folderId, rlvaAction)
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
    system(SystemChatReason.EmptiedFolder)
}

/** Fetches an estate covenant notecard bypassing RLVa `@viewnote=n` for land purchase disclosures. */
suspend fun ViewerSession.fetchEstateCovenantText(assetId: UUID): String = NotecardParser.parse(fetchNotecardBytesByAssetId(assetId, bypassRlvaViewNote = true)).bodyText
