package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.PartialBatchDeleteException
import app.linkpoint.core.inventory.PartialBatchUpdateItemPropertiesException
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Request a Bakes on Mesh / wearable texture rebake from the simulator and publish live bake state. */
internal fun ViewerSession.rebakeAvatarTexturesImpl() {
    if (_state.value != ConnectionState.CONNECTED || circuit == null) {
        _appearanceSyncState.value = AppearanceSyncState.Failed(
            failureReason = AppearanceSyncFailureReason.NotConnected,
            retryable = true,
        )
        return
    }
    appearanceBakeCoordinator.requestSync(
        isRebake = true,
        immediate = true,
        forcedRebakeIndices = BakedTextureLayer.entries.map { it.bakeIndex }.toSet(),
    )
    system(SystemChatReason.RequestedAppearanceRebake)
}

/**
 * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
 * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`) using batched
 * [InventoryRepository.createLinksWithVersions] (AISv3 with UDP fallback), returning a typed
 * [SaveOutfitResult]. Rolls back an empty outfit folder when worn items exist and zero links
 * succeed, and only updates the COF `AT_LINK_FOLDER` base-outfit marker on full success.
 */
internal suspend fun ViewerSession.saveCurrentOutfitResultImpl(outfitName: String): SaveOutfitResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return SaveOutfitResult.NotConnected
    }
    return withOutfitMutationLock {
        saveCurrentOutfitResultLocked(outfitName)
    }
}

private suspend fun ViewerSession.saveCurrentOutfitResultLocked(outfitName: String): SaveOutfitResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return SaveOutfitResult.NotConnected
    }
    val cleanName = outfitName.trim().ifBlank { "New Outfit" }.take(63)
    val parentId = myOutfitsFolderId() ?: _inventory.value.rootId
        ?: run {
            val msg = "Inventory root folder is not available."
            val typedReason = SessionNoticeReason.InventoryRootUnavailable
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
            return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
        }
    val cofId = currentOutfitFolderId()
    if (cofId != null) {
        val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
            cofCoordinator.ensureCofLoaded(cofId)
        }
        if (!cofLoaded) {
            val msg = "Could not load Current Outfit Folder before saving outfit."
            val typedReason = SessionNoticeReason.CofLoadFailedBeforeSave
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
            return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
        }
    }

    val invForPlan = _inventory.value
    val plan = OutfitLinkPlanner.plan(
        inventory = invForPlan,
        cofId = cofId,
        wornWearables = wornWearables.value,
        confirmedMissingItemIds = confirmedMissingInventoryItemIds,
        activeGestures = _activeGestures.value,
        liveWornAttachments = collectLiveWornAttachmentsForOutfitPlan(invForPlan),
        resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
    )
    val linkRequests = plan.linkRequests

    if (parentId !in _inventory.value.loaded && !_capabilities.value["InventoryAPIv3"].isNullOrBlank()) {
        try {
            fetchInventoryFolder(parentId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort pre-load: if fetch fails, parentId remains unloaded so AISv3
            // fault reconciliation fails closed rather than diffing an incomplete snapshot.
        }
    }

    val newFolderId = try {
        createInventoryFolderAsync(parentId, cleanName, folderType = 47)
    } catch (e: CancellationException) {
        throw e
    } catch (e: InventoryGuardException) {
        return SaveOutfitResult.Failed(failureReason = e.noticeReason, rolledBack = false)
    } catch (e: Exception) {
        val detail = e.message?.takeIf { it.isNotBlank() }
        val msg = detail ?: "Could not create outfit folder \"$cleanName\"."
        val typedReason = SessionNoticeReason.CreateOutfitFolderFailed(cleanName, detail)
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
        return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
    }

    val linkOutcome = try {
        createInventoryLinksBatched(newFolderId, linkRequests)
    } catch (e: InventoryGuardException) {
        val rolledBack = try {
            try {
                purgeInventoryFolderAsync(newFolderId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Best-effort purge; still attempt folder removal below.
            }
            removeInventoryFolderAsync(newFolderId)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
        val msg = e.message?.takeIf { it.isNotBlank() }
            ?: "Could not save outfit \"$cleanName\" due to RLVa restrictions."
        system(SystemChatReason.FailedToSaveOutfit(cleanName, msg))
        return SaveOutfitResult.Failed(failureReason = e.noticeReason, rolledBack = rolledBack)
    }

    if (linkRequests.isNotEmpty() && linkOutcome.savedCount == 0) {
        val rolledBack = try {
            try {
                purgeInventoryFolderAsync(newFolderId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort purge; still attempt folder removal below.
            }
            removeInventoryFolderAsync(newFolderId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
        val detail = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
        val msg = detail ?: "Could not save outfit \"$cleanName\": all ${linkRequests.size} item links failed."
        val typedReason = SessionNoticeReason.SaveOutfitAllLinksFailed(cleanName, linkRequests.size, detail)
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
        system(SystemChatReason.FailedToSaveOutfit(cleanName, msg))
        return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = rolledBack)
    }

    updateInventoryState { st, index ->
        st.items[newFolderId]?.forEach { item ->
            if (index[item.id] == newFolderId) index.remove(item.id)
        }
        st.copy(items = st.items - newFolderId, loaded = st.loaded - newFolderId)
    }

    if (linkOutcome.failedCount > 0) {
        formatSkippedBrokenOutfitLinks(plan.skippedBrokenLinkCount)?.let { skippedNote ->
            val _ = _notices.tryEmit(
                ViewerNotice.Info(
                    text = skippedNote,
                    typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(plan.skippedBrokenLinkCount),
                ),
            )
        }
        formatSkippedLibraryOutfitItems(plan.skippedLibraryItemCount)?.let { skippedLibraryNote ->
            val _ = _notices.tryEmit(
                ViewerNotice.Info(
                    text = skippedLibraryNote,
                    typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(plan.skippedLibraryItemCount),
                ),
            )
        }
        val reason = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
        val partialReason = SystemChatReason.PartiallySavedOutfit(cleanName, linkOutcome.savedCount, linkOutcome.failedCount)
        val warning = partialReason.toDiagnosticEnglish()
        _notices.tryEmit(ViewerNotice.Error(warning, typedReason = SessionNoticeReason.SaveOutfitPartiallySaved(cleanName, linkOutcome.savedCount, linkOutcome.failedCount)))
        system(partialReason)
        return SaveOutfitResult.PartialFailure(
            folderId = newFolderId,
            outfitName = cleanName,
            linkedItemCount = linkOutcome.savedCount,
            failedItemCount = linkOutcome.failedCount,
            reason = reason,
        )
    }

    val savedFolder = _inventory.value.folders[newFolderId]
        ?: InventoryFolder(newFolderId, parentId, cleanName, 47, 0)
    var cofUpdated = false
    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
        cofUpdated = cofCoordinator.syncAddItems(
            itemsToLink = emptyList(),
            baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(savedFolder),
        ).succeeded
    }
    val skippedBrokenNote = formatSkippedBrokenOutfitLinks(plan.skippedBrokenLinkCount)
    if (skippedBrokenNote != null) {
        val _ = _notices.tryEmit(
            ViewerNotice.Info(
                text = skippedBrokenNote,
                typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(plan.skippedBrokenLinkCount),
            ),
        )
    }
    val skippedLibraryNote = formatSkippedLibraryOutfitItems(plan.skippedLibraryItemCount)
    if (skippedLibraryNote != null) {
        val _ = _notices.tryEmit(
            ViewerNotice.Info(
                text = skippedLibraryNote,
                typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(plan.skippedLibraryItemCount),
            ),
        )
    }
    system(
        SystemChatReason.SavedOutfit(
            outfitName = cleanName,
            savedCount = linkOutcome.savedCount,
            skippedBrokenLinkCount = plan.skippedBrokenLinkCount,
            skippedLibraryItemCount = plan.skippedLibraryItemCount,
        ),
    )
    return SaveOutfitResult.Success(
        folderId = newFolderId,
        outfitName = cleanName,
        linkedItemCount = linkOutcome.savedCount,
        unconfirmedItemCount = linkOutcome.unconfirmedCount,
        cofUpdated = cofUpdated,
        skippedBrokenLinkCount = plan.skippedBrokenLinkCount,
        skippedLibraryItemCount = plan.skippedLibraryItemCount,
    )
}

/**
 * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
 * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`). Delegates to
 * [saveCurrentOutfitResult] for backward compatibility with existing callers and tests.
 */
internal suspend fun ViewerSession.saveCurrentOutfitAsImpl(outfitName: String): UUID? {
    requireConnected()
    return when (val result = saveCurrentOutfitResult(outfitName)) {
        is SaveOutfitResult.Success -> result.folderId
        is SaveOutfitResult.PartialFailure -> result.folderId
        is SaveOutfitResult.Failed -> null
        SaveOutfitResult.NotConnected -> throw IllegalStateException("Not connected to Second Life")
    }
}

/**
 * Update an existing outfit folder ([targetFolderId]) in place so its `AT_LINK` entries match
 * the currently worn COF items and wearables, without creating a new folder or losing existing
 * links on network error.
 */
internal suspend fun ViewerSession.updateCurrentOutfitInPlaceImpl(targetFolderId: UUID): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    return withOutfitMutationLock {
        updateCurrentOutfitInPlaceLocked(targetFolderId)
    }
}

private suspend fun ViewerSession.updateCurrentOutfitInPlaceLocked(targetFolderId: UUID): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val invBefore = _inventory.value
    val targetFolder = invBefore.folders[targetFolderId]
        ?: return OutfitActionResult.Failed("Target outfit folder not found.")
    val cofId = invBefore.currentOutfitFolderId()
    if (targetFolderId == cofId || invBefore.isCurrentOutfitFolder(targetFolderId)) {
        val msg = "Current Outfit cannot be updated as a saved outfit folder."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.UPDATE)))
        return OutfitActionResult.Failed(msg)
    }
    val trashId = invBefore.trashFolderId()
    if (targetFolder.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(targetFolderId, trashId))) {
        val msg = "Restore this folder from Trash before updating it."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.UPDATE)))
        return OutfitActionResult.Failed(msg)
    }
    if (invBefore.isLibraryFolder(targetFolderId)) {
        val msg = "Library folders cannot be modified."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LibraryFolderReadOnly()))
        return OutfitActionResult.Failed(msg)
    }
    checkOutfitUpdateFolderProtection(invBefore, targetFolderId, targetFolder)?.let { return it }
    val preFetchDestinationDecision = inventoryRlvaGuard.canUseDestinationFolder(invBefore, targetFolderId)
    if (preFetchDestinationDecision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = preFetchDestinationDecision.reason,
                typedReason = preFetchDestinationDecision.typedReason,
            ),
        )
        return OutfitActionResult.Failed(preFetchDestinationDecision.reason)
    }
    try {
        if (cofId != null) {
            val cofLoaded = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                cofCoordinator.ensureCofLoaded(cofId)
            }
            if (!cofLoaded) {
                val msg = "Could not load Current Outfit Folder before updating outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CofLoadFailedBeforeUpdate))
                return OutfitActionResult.Failed(msg)
            }
        }
        if (targetFolderId !in _inventory.value.loaded) {
            fetchInventoryFolders(listOf(targetFolderId))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not load outfit folder."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
        return OutfitActionResult.Failed(msg)
    }

    val inv = _inventory.value
    val plan = OutfitLinkPlanner.plan(
        inventory = inv,
        cofId = cofId,
        wornWearables = wornWearables.value,
        confirmedMissingItemIds = confirmedMissingInventoryItemIds,
        activeGestures = _activeGestures.value,
        liveWornAttachments = collectLiveWornAttachmentsForOutfitPlan(inv),
        resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
    )
    val desiredLinksByTarget = plan.desiredLinksByTarget
    val desiredWearableDescriptions = plan.desiredWearableDescriptions

    val existingItems = inv.items[targetFolderId].orEmpty()
    val existingLinkIds = existingItems.asSequence()
        .filter { it.assetType == AT_LINK }
        .mapTo(HashSet()) { it.id }
    val diff = computeOutfitLinkDiff(
        existingItems = existingItems,
        desiredTargetIds = desiredLinksByTarget.keys,
        desiredDescriptions = desiredWearableDescriptions,
    )
    val staleLinkIdsToDelete = diff.staleLinkIds.filter { it in existingLinkIds }
    val postFetchTargetFolder = inv.folders[targetFolderId]
        ?: return OutfitActionResult.Failed("Target outfit folder not found.")
    checkOutfitUpdateFolderProtection(inv, targetFolderId, postFetchTargetFolder)?.let { return it }
    val postFetchDestinationDecision = inventoryRlvaGuard.canUseDestinationFolder(inv, targetFolderId)
    if (postFetchDestinationDecision is InventoryRlvaGuard.Decision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = postFetchDestinationDecision.reason,
                typedReason = postFetchDestinationDecision.typedReason,
            ),
        )
        return OutfitActionResult.Failed(postFetchDestinationDecision.reason)
    }
    for (targetId in diff.missingTargetIds) {
        val linkDecision = inventoryRlvaGuard.canCreateLink(
            inv = inv,
            targetId = targetId,
            source = inv.findItem(targetId),
            targetFolderId = targetFolderId,
        )
        if (linkDecision is InventoryRlvaGuard.Decision.Blocked) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    text = linkDecision.reason,
                    typedReason = linkDecision.typedReason,
                ),
            )
            return OutfitActionResult.Failed(linkDecision.reason)
        }
    }
    val existingItemsById = existingItems.associateBy { it.id }
    for (staleLinkId in staleLinkIdsToDelete) {
        val deleteDecision = inventoryRlvaGuard.canMutateItem(
            inv = inv,
            itemId = staleLinkId,
            item = existingItemsById[staleLinkId] ?: inv.findItem(staleLinkId),
            action = InventoryRlvaGuard.ItemMutationAction.DELETE,
            parentFolderId = targetFolderId,
        )
        if (deleteDecision is InventoryRlvaGuard.Decision.Blocked) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    text = deleteDecision.reason,
                    typedReason = deleteDecision.typedReason,
                ),
            )
            return OutfitActionResult.Failed(deleteDecision.reason)
        }
    }
    val repo = inventoryRepository()

    // Create missing links BEFORE deleting stale links so a network failure never strips
    // the existing outfit folder.
    if (diff.missingTargetIds.isNotEmpty()) {
        val missingRequests = diff.missingTargetIds.mapNotNull { desiredLinksByTarget[it] }
        val linkOutcome = try {
            createInventoryLinksBatched(targetFolderId, missingRequests)
        } catch (e: InventoryGuardException) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not update outfit due to RLVa restrictions."
            return OutfitActionResult.Failed(msg)
        }
        if (linkOutcome.failedCount > 0) {
            updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
            val baseError = linkOutcome.firstError?.message?.takeIf { it.isNotBlank() }
            val msg = if (linkOutcome.savedCount > 0) {
                val summary = "Partially updated outfit (${linkOutcome.savedCount} linked, ${linkOutcome.failedCount} failed)"
                if (baseError != null) "$summary: $baseError" else "$summary; existing links were preserved."
            } else {
                baseError ?: "Could not create all outfit links; existing links were preserved."
            }
            val typedReason = if (linkOutcome.savedCount > 0) {
                SessionNoticeReason.UpdateOutfitPartiallyUpdated(
                    savedCount = linkOutcome.savedCount,
                    failedCount = linkOutcome.failedCount,
                    detail = baseError,
                )
            } else {
                SessionNoticeReason.UpdateOutfitLinksFailed(baseError)
            }
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
            return OutfitActionResult.Failed(msg)
        }
    }

    if (diff.descriptionUpdates.isNotEmpty()) {
        val batchUpdates = diff.descriptionUpdates.map { descUpdate ->
            descUpdate.existingItem.copy(description = descUpdate.newDescription) to
                InventoryItemPropertiesUpdate(description = descUpdate.newDescription)
        }
        val patchResult =
            try {
                repo.updateItemsPropertiesWithVersions(batchUpdates)
            } catch (e: CancellationException) {
                throw e
            } catch (e: InventoryGuardException) {
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not update wearable layer order in outfit."
                return OutfitActionResult.Failed(msg)
            } catch (e: PartialBatchUpdateItemPropertiesException) {
                if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                    applyCategoryVersions(parseCategoryVersionUuids(e.partialResult.updatedCategoryVersions))
                }
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val detail = e.firstError.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not update wearable layer order in outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UpdateOutfitLayerOrderFailed(detail)))
                return OutfitActionResult.Failed(msg)
            } catch (e: Exception) {
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val detail = e.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not update wearable layer order in outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.UpdateOutfitLayerOrderFailed(detail)))
                return OutfitActionResult.Failed(msg)
            }
        if (patchResult.updatedCategoryVersions.isNotEmpty()) {
            applyCategoryVersions(parseCategoryVersionUuids(patchResult.updatedCategoryVersions))
        }
    }

    if (staleLinkIdsToDelete.isNotEmpty()) {
        val deleteResult =
            try {
                repo.deleteItemsWithVersions(
                    itemIds = staleLinkIdsToDelete.map { it.toString() },
                    parentFolderId = targetFolderId.toString(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: InventoryGuardException) {
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not remove stale outfit links."
                return OutfitActionResult.Failed(msg)
            } catch (e: PartialBatchDeleteException) {
                if (e.partialResult.updatedCategoryVersions.isNotEmpty()) {
                    applyCategoryVersions(parseCategoryVersionUuids(e.partialResult.updatedCategoryVersions))
                }
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val detail = e.firstError.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not remove stale outfit links."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RemoveStaleOutfitLinksFailed(detail)))
                return OutfitActionResult.Failed(msg)
            } catch (e: Exception) {
                updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
                val detail = e.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not remove stale outfit links."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RemoveStaleOutfitLinksFailed(detail)))
                return OutfitActionResult.Failed(msg)
            }
        applyCategoryVersions(parseCategoryVersionUuids(deleteResult.categoryVersions))
        if (deleteResult.value.any { !it }) {
            updateInventoryState { st, _ -> st.copy(loaded = st.loaded - targetFolderId) }
            val msg = "Some stale outfit links could not be removed."
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SomeStaleOutfitLinksNotRemoved))
            return OutfitActionResult.Failed(msg)
        }
    }

    val hasMutations = diff.missingTargetIds.isNotEmpty() ||
        diff.descriptionUpdates.isNotEmpty() ||
        staleLinkIdsToDelete.isNotEmpty()
    if (hasMutations) {
        try {
            fetchInventoryFolders(listOf(targetFolderId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateInventoryState { st, _ ->
                st.copy(loaded = st.loaded - targetFolderId)
            }
            val reason = e.message?.takeIf { it.isNotBlank() } ?: "could not refresh folder contents"
            _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Updated \"${targetFolder.name}\", but $reason.",
                    typedReason = SessionNoticeReason.OutfitUpdatedRefreshFailed(
                        folderName = targetFolder.name,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    ),
                    transientRecovery = true,
                ),
            )
        }
    }
    if (activeBaseOutfitFolderId() != targetFolderId) {
        appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
            val _ = cofCoordinator.syncAddItems(
                itemsToLink = emptyList(),
                baseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Replace(targetFolder),
            )
        }
    }
    val totalLinked = desiredLinksByTarget.size
    val detail = emitOutfitUpdateSummary(
        folderName = targetFolder.name,
        totalLinked = totalLinked,
        skippedBrokenLinkCount = plan.skippedBrokenLinkCount,
        skippedLibraryItemCount = plan.skippedLibraryItemCount,
    )
    val updateReason = SystemChatReason.UpdatedOutfit(
        folderName = targetFolder.name,
        linkedCount = totalLinked,
        skippedBrokenLinkCount = plan.skippedBrokenLinkCount,
        skippedLibraryItemCount = plan.skippedLibraryItemCount,
    )
    system(updateReason, diagnosticText = detail)
    return OutfitActionResult.Success(
        itemCount = totalLinked,
        detail = detail,
        systemReason = updateReason,
    )
}

private fun ViewerSession.collectLiveWornAttachmentsForOutfitPlan(
    inventory: InventoryState,
): List<LiveWornAttachment>? = LivePermanentAttachmentCollector.collect(
    inventory = inventory,
    attachedItemIds = attachmentStateReconciler.snapshotAttachedItemIds(),
    scene = scene,
    selfId = agentIdBacking,
    resolveWearableSlot = ::resolveWearableSlot,
    isRecentlyDetachedSceneObject = attachmentStateReconciler::isRecentlyDetachedSceneObject,
    isRecentlyDetachedId = attachmentStateReconciler::isRecentlyDetached,
).toPlannerInputOrNull()

private fun ViewerSession.checkOutfitUpdateFolderProtection(
    inv: InventoryState,
    targetFolderId: UUID,
    targetFolder: InventoryFolder,
): OutfitActionResult.Failed? {
    if (inv.isSystemProtectedFolder(targetFolderId)) {
        val msg = "System folder \"${targetFolder.name}\" is protected and cannot be updated."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = msg,
                typedReason = SessionNoticeReason.SystemFolderProtected(targetFolder.name),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    if (inv.isUserProtectedFolder(targetFolderId)) {
        val msg = "Protected folder \"${targetFolder.name}\" cannot be updated. Unprotect it first."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = msg,
                typedReason = SessionNoticeReason.UserFolderProtected(targetFolder.name),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    val protectedAncestor = inv.firstProtectedAncestor(targetFolderId)
    if (protectedAncestor != null) {
        val msg = "Folder \"${targetFolder.name}\" is inside protected folder \"${protectedAncestor.name}\" and cannot be updated. Unprotect \"${protectedAncestor.name}\" first."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = msg,
                typedReason = SessionNoticeReason.FolderInsideProtectedAncestor(
                    folderName = targetFolder.name,
                    protectedAncestorName = protectedAncestor.name,
                ),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    return null
}
