package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Rename an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
internal suspend fun ViewerSession.renameInventoryFolderResultImpl(folderId: UUID, newName: String): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    return withOutfitMutationLock(folderId = folderId) {
        if (!isConnectedForOutfitAction()) {
            _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return@withOutfitMutationLock OutfitActionResult.NotConnected
        }
        try {
            renameInventoryFolderAsync(folderId, newName)
            val reason = SystemChatReason.RenamedFolder
            OutfitActionResult.Success(detail = reason.toDiagnosticEnglish(), systemReason = reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not rename folder"
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.RENAME_FOLDER, e.message?.takeIf { it.isNotBlank() })))
            OutfitActionResult.Failed(msg)
        }
    }
}

/** Purge and delete an inventory/outfit folder and return a typed [OutfitActionResult] without throwing when disconnected. */
internal suspend fun ViewerSession.deleteInventoryFolderResultImpl(folderId: UUID): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    return withOutfitMutationLock(folderId = folderId) {
        if (!isConnectedForOutfitAction()) {
            _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return@withOutfitMutationLock OutfitActionResult.NotConnected
        }
        try {
            requireRlvaFolderMutationAllowed(folderId, InventoryRlvaGuard.FolderMutationAction.DELETE)
            purgeInventoryFolderInternal(folderId, WornItemBlockedAction.DELETE)
            removeInventoryFolderAsync(folderId)
            val reason = SystemChatReason.DeletedFolder
            OutfitActionResult.Success(detail = reason.toDiagnosticEnglish(), systemReason = reason)
        } catch (e: CancellationException) {
            throw e
        } catch (e: InventoryGuardException) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
            OutfitActionResult.Failed(msg)
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, e.message?.takeIf { it.isNotBlank() })))
            OutfitActionResult.Failed(msg)
        }
    }
}

/**
 * Batch-delete multiple inventory/outfit folders under a single [withOutfitMutationLock].
 *
 * Folders already in [InventoryState.loaded] with empty items and empty child folders skip
 * [app.linkpoint.core.inventory.InventoryRepository.purgeFolder] and execute
 * [app.linkpoint.core.inventory.InventoryRepository.deleteFolders] directly with bounded
 * concurrency. Unloaded or non-empty folders fall back to purge-then-delete.
 */
internal suspend fun ViewerSession.deleteInventoryFoldersResultImpl(
    folderIds: List<UUID>,
    maxConcurrency: Int = app.linkpoint.core.inventory.InventoryRepository.DEFAULT_BATCH_CONCURRENCY,
): BulkInventoryResult {
    val uniqueFolderIds = folderIds.distinct()
    if (uniqueFolderIds.isEmpty()) {
        return BulkInventoryResult(succeeded = 0, failed = 0)
    }
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return BulkInventoryResult(
            succeeded = 0,
            failed = uniqueFolderIds.size,
            failedIds = uniqueFolderIds.toSet(),
            errors = listOf("Not connected to Second Life"),
            outfitFailures = List(uniqueFolderIds.size) { OutfitActionResult.NotConnected },
        )
    }
    outfitMutationBusyResult()?.let { busy ->
        return BulkInventoryResult(
            succeeded = 0,
            failed = uniqueFolderIds.size,
            failedIds = uniqueFolderIds.toSet(),
            errors = listOf(busy.reason),
            outfitFailures = List(uniqueFolderIds.size) { busy },
        )
    }
    return withOutfitMutationLock(folderId = uniqueFolderIds.singleOrNull()) {
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return@withOutfitMutationLock BulkInventoryResult(
                succeeded = 0,
                failed = uniqueFolderIds.size,
                failedIds = uniqueFolderIds.toSet(),
                errors = listOf("Not connected to Second Life"),
                outfitFailures = List(uniqueFolderIds.size) { OutfitActionResult.NotConnected },
            )
        }

        val state = _inventory.value
        val succeededIds = LinkedHashSet<UUID>()
        val failedIds = LinkedHashSet<UUID>()
        val errors = ArrayList<String>()
        val outfitFailures = ArrayList<OutfitActionResult>()
        val directDeleteTargets = ArrayList<Pair<UUID, InventoryFolder>>()
        val purgeThenDeleteTargets = ArrayList<Pair<UUID, InventoryFolder>>()

        for (folderId in uniqueFolderIds) {
            try {
                val existing = requireMutableFolder(folderId)
                requireFolderHasNoWornDescendant(existing, WornItemBlockedAction.DELETE)
                requireRlvaFolderMutationAllowed(folderId, InventoryRlvaGuard.FolderMutationAction.DELETE)
                val isLoadedEmpty = folderId in state.loaded &&
                    state.items[folderId].orEmpty().isEmpty() &&
                    state.children(folderId).isEmpty()
                if (isLoadedEmpty) {
                    directDeleteTargets += folderId to existing
                } else {
                    purgeThenDeleteTargets += folderId to existing
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InventoryGuardException) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                failedIds += folderId
                errors += msg
                outfitFailures += OutfitActionResult.Failed(msg)
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.InventoryMutationFailed(
                            InventoryMutationOp.DELETE_FOLDER,
                            e.message?.takeIf { it.isNotBlank() },
                        ),
                    ),
                )
                failedIds += folderId
                errors += msg
                outfitFailures += OutfitActionResult.Failed(msg)
            }
        }

        val repo = inventoryRepository()
        val foldersToDelete = ArrayList<Pair<UUID, InventoryFolder>>(directDeleteTargets.size + purgeThenDeleteTargets.size)
        foldersToDelete.addAll(directDeleteTargets)
        val purgedFolderIds = LinkedHashSet<UUID>()

        for ((folderId, existing) in purgeThenDeleteTargets) {
            try {
                val purged = repo.purgeFolder(folderId.toString())
                if (purged) {
                    purgedFolderIds += folderId
                    foldersToDelete += folderId to existing
                } else {
                    val msg = "Could not delete folder"
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.DELETE_FOLDER, null),
                        ),
                    )
                    failedIds += folderId
                    errors += msg
                    outfitFailures += OutfitActionResult.Failed(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InventoryGuardException) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                failedIds += folderId
                errors += msg
                outfitFailures += OutfitActionResult.Failed(msg)
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        msg,
                        typedReason = SessionNoticeReason.InventoryMutationFailed(
                            InventoryMutationOp.DELETE_FOLDER,
                            e.message?.takeIf { it.isNotBlank() },
                        ),
                    ),
                )
                failedIds += folderId
                errors += msg
                outfitFailures += OutfitActionResult.Failed(msg)
            }
        }

        val preDeleteState = _inventory.value
        val preDeleteSubtreeIdsByFolder = HashMap<UUID, Set<UUID>>(foldersToDelete.size)
        for ((folderId, _) in foldersToDelete) {
            preDeleteSubtreeIdsByFolder[folderId] = preDeleteState.subtreeFolderIds(folderId)
        }

        if (foldersToDelete.isNotEmpty()) {
            val deleteRequests = foldersToDelete.map { (folderId, existing) ->
                app.linkpoint.core.inventory.FolderDeleteRequest(
                    folderId = folderId.toString(),
                    parentFolderId = existing.parentId.toString(),
                )
            }
            val outcomes = repo.deleteFolders(deleteRequests, maxConcurrency = maxConcurrency)
            for (idx in outcomes.indices) {
                val folderId = foldersToDelete[idx].first
                val outcome = outcomes[idx]
                if (outcome.succeeded) {
                    succeededIds += folderId
                } else {
                    val err = outcome.error
                    val msg = err?.message?.takeIf { it.isNotBlank() } ?: "Could not delete folder"
                    if (err !is InventoryGuardException) {
                        val _ = _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.InventoryMutationFailed(
                                    InventoryMutationOp.DELETE_FOLDER,
                                    err?.message?.takeIf { it.isNotBlank() },
                                ),
                            ),
                        )
                    }
                    failedIds += folderId
                    errors += msg
                    outfitFailures += OutfitActionResult.Failed(msg)
                }
            }
        }

        val purgedOnlyFolders = purgedFolderIds - succeededIds
        if (succeededIds.isNotEmpty() || purgedOnlyFolders.isNotEmpty()) {
            var allRemovedIds: Set<UUID> = emptySet()
            updateInventoryState { st, index ->
                val removed = LinkedHashSet<UUID>()
                for (fid in succeededIds) {
                    preDeleteSubtreeIdsByFolder[fid]?.let { removed.addAll(it) }
                    removed.addAll(st.subtreeFolderIds(fid))
                }
                for (fid in purgedOnlyFolders) {
                    preDeleteSubtreeIdsByFolder[fid]?.let { removed.addAll(it - fid) }
                    removed.addAll(st.subtreeFolderIds(fid) - fid)
                }
                for (fid in removed) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                for (fid in purgedOnlyFolders) {
                    st.items[fid]?.forEach { item ->
                        if (index[item.id] == fid) index.remove(item.id)
                    }
                }
                allRemovedIds = removed
                val baseItems = st.items - removed
                val updatedItems = if (purgedOnlyFolders.isEmpty()) {
                    baseItems
                } else {
                    baseItems + purgedOnlyFolders.associateWith { emptyList() }
                }
                st.copy(
                    folders = st.folders - removed,
                    items = updatedItems,
                    loaded = st.loaded - removed,
                )
            }
            if (allRemovedIds.isNotEmpty()) {
                reconcileCofFolderLinksForRemovedFolders(allRemovedIds)
            }
        }

        BulkInventoryResult(
            succeeded = succeededIds.size,
            failed = failedIds.size,
            failedIds = failedIds,
            errors = errors,
            outfitFailures = outfitFailures,
            succeededIds = succeededIds,
        )
    }
}

/**
 * Remove a single item link from a saved outfit folder while holding [outfitMutationMutex],
 * serializing the deletion with outfit wears, renames, and folder deletions without blocking
 * concurrent bulk non-outfit deletes in [removeInventoryItemAsync].
 */
internal suspend fun ViewerSession.removeOutfitItemLinkResultImpl(
    itemId: UUID,
    folderId: UUID? = null,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    val source = _inventory.value.findItem(itemId)
    return withOutfitMutationLock(folderId = folderId ?: source?.parentId) {
        if (!isConnectedForOutfitAction()) {
            _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
            return@withOutfitMutationLock OutfitActionResult.NotConnected
        }
        try {
            removeInventoryItemAsync(itemId)
            OutfitActionResult.Success(itemCount = 1)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not remove item from outfit"
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.InventoryMutationFailed(InventoryMutationOp.REMOVE_OUTFIT_ITEM, e.message?.takeIf { it.isNotBlank() })))
            OutfitActionResult.Failed(msg)
        }
    }
}

/** Resolve an `AT_LINK` (`assetType == 24`) inventory entry to its underlying target item (or synthesize an unwrapped target when not yet loaded). */
internal fun ViewerSession.resolveLinkedItem(item: InventoryItem, inv: InventoryState = _inventory.value): InventoryItem {
    if (item.assetType != AT_LINK) return item
    val resolved = inv.resolveItem(item)
    if (resolved.assetType != AT_LINK) return resolved
    val targetId = inv.linkTargetId(item)
    if (targetId == resolved.id && resolved.assetId == null) return resolved
    val worn = allWornWearables().firstOrNull { it.itemId == targetId }
    val inferredAssetType = when {
        worn != null -> if (worn.wearableType.isBodyPart) 13 else 5

        resolved.invType == 18 -> {
            val code = resolved.flags and 0xFF
            if (code in 1..16) {
                if (WearableType.fromCode(code)?.isBodyPart == true) 13 else 5
            } else {
                AT_LINK
            }
        }

        else -> inv.effectiveAssetType(resolved)
    }
    return resolved.copy(
        id = targetId,
        assetType = inferredAssetType,
        assetId = worn?.assetId,
        flags = worn?.wearableType?.code ?: resolved.flags,
    )
}

/** Resolve the wearable slot for [item] (unwrapping links and consulting live [wornWearables]). */
internal fun ViewerSession.resolveWearableSlotImpl(item: InventoryItem, state: InventoryState = _inventory.value): WearableType? {
    val targetId = state.linkTargetId(item)
    allWornWearables().firstOrNull { it.itemId == item.id || it.itemId == targetId }?.wearableType?.let { return it }
    return state.resolveWearableType(item)
}
