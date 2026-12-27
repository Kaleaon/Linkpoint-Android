package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.LIBRARY_OUTFIT_COPY_CONCURRENCY
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.inventory.InventoryRepository
import app.linkpoint.core.inventory.PartialBatchDeleteException
import app.linkpoint.core.inventory.PartialBatchUpdateItemPropertiesException
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

internal class ViewerSessionFullOutfitWearHandler(
    private val session: ViewerSession,
    private val singleItemWearHandler: ViewerSessionSingleItemWearHandler,
) {
    suspend fun wearOutfitFolderResult(
        folderId: UUID,
        replace: Boolean = true,
        includeGestures: Boolean = true,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val invBefore = _inventory.value
            val cofId = invBefore.currentOutfitFolderId()
            if (folderId == cofId || invBefore.isCurrentOutfitFolder(folderId)) {
                val msg = "Current Outfit cannot be worn as an outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            val trashId = invBefore.trashFolderId()
            if (invBefore.folders[folderId]?.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(folderId, trashId))) {
                val msg = "Restore this folder from Trash before wearing it as an outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            val isLibrarySourceFolder = invBefore.isLibraryFolder(folderId)
            if (isLibrarySourceFolder && !inFlightLibraryFolderCopies.add(folderId)) {
                val folderName = invBefore.folders[folderId]?.name?.ifBlank { "Outfit" } ?: "Outfit"
                return OutfitActionResult.Failed("Already copying \"$folderName\" to My Inventory…")
            }
            try {
                val phase1 = withOutfitMutationLock(folderId = folderId) {
                    if (!isConnectedForOutfitAction()) {
                        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.NotConnected)
                    }
                    val freshInvBefore = _inventory.value
                    val freshCofId = freshInvBefore.currentOutfitFolderId()
                    if (folderId == freshCofId || freshInvBefore.isCurrentOutfitFolder(folderId)) {
                        val msg = "Current Outfit cannot be worn as an outfit folder."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR)))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    val freshTrashId = freshInvBefore.trashFolderId()
                    if (freshInvBefore.folders[folderId]?.typeDefault == 14 ||
                        (freshTrashId != null && freshInvBefore.isInSubtree(folderId, freshTrashId))
                    ) {
                        val msg = "Restore this folder from Trash before wearing it as an outfit."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR)))
                        return@withOutfitMutationLock WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    wearOutfitFolderResultPhase1(
                        folderId = folderId,
                        replace = replace,
                        invBefore = freshInvBefore,
                        cofId = freshCofId,
                        isLibrarySourceFolder = isLibrarySourceFolder,
                        includeGestures = includeGestures,
                    )
                }
                val copyPlan = when (phase1) {
                    is WearOutfitPhase1Result.Completed -> return phase1.result
                    is WearOutfitPhase1Result.NeedsLibraryMaterialization -> phase1
                }

                // Perform personal destination folder creation and bounded-concurrency library item
                // copies outside outfitMutationMutex so unrelated outfit actions are not blocked
                // for the entire network waterfall.
                val fixedDestinationFolderId = if (isLibrarySourceFolder) {
                    val personalParentId = copyPlan.personalParentId
                    if (personalParentId == null) {
                        val msg = "Personal inventory is not ready yet; try again in a moment."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                    try {
                        createInventoryFolderAsync(personalParentId, copyPlan.sourceFolderName, folderType = 47)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message?.takeIf { it.isNotBlank() }
                            ?: "Could not create personal folder for \"${copyPlan.sourceFolderName}\"."
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                msg,
                                typedReason = SessionNoticeReason.CreatePersonalFolderFailed(
                                    copyPlan.sourceFolderName,
                                    e.message?.takeIf { it.isNotBlank() },
                                ),
                            ),
                        )
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                } else {
                    null
                }

                val materialized = materializeLibraryOutfitItems(
                    sourceName = copyPlan.sourceFolderName,
                    fixedDestinationFolderId = fixedDestinationFolderId,
                    wearableEntries = copyPlan.wearableEntries,
                    attachmentItems = copyPlan.attachmentItems,
                    gestureItems = copyPlan.gestureItems,
                )
                if (materialized.failureMessage != null) {
                    if (fixedDestinationFolderId != null) {
                        try {
                            try {
                                purgeInventoryFolderAsync(fixedDestinationFolderId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                // Best-effort purge; still attempt folder removal below.
                            }
                            removeInventoryFolderAsync(fixedDestinationFolderId)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            // Best-effort rollback; preserve original copy failure result.
                        }
                    }
                    return OutfitActionResult.Failed(materialized.failureMessage)
                }

                return withOutfitMutationLock(folderId = folderId) {
                    if (!isConnectedForOutfitAction()) {
                        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                        return@withOutfitMutationLock OutfitActionResult.NotConnected
                    }
                    val freshInv = _inventory.value
                    val freshCofId = freshInv.currentOutfitFolderId()
                    if (replace && freshCofId != null) {
                        val cofLinks = freshInv.items[freshCofId].orEmpty().filter { it.assetType == AT_LINK }
                        if (cofLinks.isNotEmpty()) {
                            ensureLinkTargetsLoaded(cofLinks)
                        }
                    }
                    val postCopyInv = _inventory.value
                    val plan = planWearOutfitItems(
                        inv = postCopyInv,
                        wearableItems = materialized.wearableEntries,
                        attachmentItems = materialized.attachmentItems,
                        gestureItems = materialized.gestureItems,
                        replace = replace,
                        sortWearablesByDescription = false,
                    )
                    val combinedUnresolved = copyPlan.totalUnresolved + plan.totalUnresolved
                    val combinedLimitExceeded = copyPlan.limitExceeded || plan.limitExceeded
                    val combinedAttachmentsBlocked = copyPlan.attachmentsBlockedByRlva || plan.attachmentsBlockedByRlva
                    if (plan.totalValidated == 0) {
                        return@withOutfitMutationLock failEmptyWearOutfitPlan(
                            plan = plan,
                            totalUnresolved = combinedUnresolved,
                            limitExceeded = combinedLimitExceeded,
                        )
                    }
                    emitNonFatalWearOutfitPlanNotices(
                        totalUnresolved = combinedUnresolved,
                        limitExceeded = combinedLimitExceeded,
                        attachmentsBlockedByRlva = combinedAttachmentsBlocked,
                    )
                    applyWearOutfitPlan(
                        inv = postCopyInv,
                        cofId = freshCofId,
                        effectiveBaseFolderId = fixedDestinationFolderId ?: folderId,
                        isLibrarySourceFolder = isLibrarySourceFolder,
                        replace = replace,
                        plan = plan,
                        includeGestures = includeGestures,
                    )
                }
            } finally {
                if (isLibrarySourceFolder) {
                    val _ = inFlightLibraryFolderCopies.remove(folderId)
                }
            }
        }
    }

    suspend fun ensureOutfitAndCofLoaded(
        folderId: UUID,
        cofId: UUID?,
        invBefore: InventoryState,
    ): OutfitActionResult.Failed? {
        with(session) {
            val loadedBefore = invBefore.loaded
            val needOutfit = folderId !in loadedBefore
            val needCof = cofId != null && cofId != folderId && cofId !in loadedBefore
            when {
                needOutfit && needCof -> {
                    try {
                        fetchInventoryFolders(listOf(folderId, cofId))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Preserve best-effort COF sync: retry the outfit folder and COF separately
                        // when the batched fetch fails so a transient combined failure does not leave
                        // COF unloaded before stale-link reconciliation.
                        if (folderId !in _inventory.value.loaded) {
                            try {
                                fetchInventoryFolder(folderId)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                val msg = e.message ?: "Could not load outfit folder"
                                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                            }
                        }
                        if (cofId !in _inventory.value.loaded) {
                            appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                                val _ = cofCoordinator.ensureCofLoaded(cofId)
                            }
                        }
                    }
                }

                needOutfit -> {
                    try {
                        fetchInventoryFolder(folderId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val msg = e.message ?: "Could not load outfit folder"
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitFolderLoadFailed(e.message?.takeIf { it.isNotBlank() })))
                        return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
                    }
                }

                needCof -> {
                    appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        val _ = cofCoordinator.ensureCofLoaded(cofId)
                    }
                }
            }
            return null
        }
    }

    fun containsLibraryItems(
        inv: InventoryState,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
    ): Boolean = with(session) {
        wearableEntries.any { (_, item) -> inv.isLibraryItem(inv.resolveItem(item)) } ||
            attachmentItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) } ||
            gestureItems.any { item -> inv.isLibraryItem(inv.resolveItem(item)) }
    }

    fun hasResolvedLibraryOutfitItems(folderId: UUID, inv: InventoryState): Boolean {
        with(session) {
            val rawItems = inv.items[folderId].orEmpty()
            for (rawItem in rawItems) {
                if (inv.isItemInTrash(rawItem)) continue
                val resolved = inv.resolveItem(rawItem)
                if (inv.isItemInTrash(resolved)) continue
                if (!inv.isLibraryItem(resolved)) continue
                val slot = resolveWearableSlot(rawItem, inv)
                val effType = inv.effectiveAssetTypeForResolved(resolved)
                if (slot != null || effType == 5 || effType == 13 || effType == 6 || effType == 49) {
                    return true
                }
            }
            return false
        }
    }

    suspend fun materializeLibraryOutfitItems(
        sourceName: String,
        fixedDestinationFolderId: UUID?,
        wearableEntries: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem> = emptyList(),
        keepNonLibraryItem: (InventoryItem) -> InventoryItem = { it },
    ): MaterializedLibraryOutfit {
        with(session) {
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
                            merged.sortBy { it.name.lowercase() }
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
                    val matchedFallbackIds = ArrayList<UUID>()
                    for ((targetFolderId, folderRequests) in refreshRequestsByFolder) {
                        var refreshError: Throwable? = null
                        try {
                            fetchInventoryFolder(targetFolderId, force = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            refreshError = t
                        }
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
    }

    fun planWearOutfitItems(
        inv: InventoryState,
        wearableItems: List<Pair<WearableType, InventoryItem>>,
        attachmentItems: List<InventoryItem>,
        gestureItems: List<InventoryItem>,
        replace: Boolean,
        sortWearablesByDescription: Boolean = true,
    ): WearOutfitPlan {
        with(session) {
            val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
            val removedWearableIds = HashSet<UUID>()
            val lockedWearableTargetIds = HashSet<UUID>()
            val lockedWearableSlots = HashSet<WearableType>()
            if (replace) {
                // Preserve mandatory base body parts and RLVa-locked slots unless validly replaceable.
                for ((slot, existingList) in wornWearables.value) {
                    if (existingList.isEmpty()) continue
                    if (slot.isBodyPart) {
                        updatedWearables[slot] = existingList.toMutableList()
                    } else if (!rlva.canRemoveOutfit(slot.rlvaName)) {
                        updatedWearables[slot] = existingList.toMutableList()
                        lockedWearableSlots += slot
                        for (existing in existingList) {
                            lockedWearableTargetIds += existing.itemId
                        }
                    } else {
                        val part = attachmentRlvaGate.partitionDetachableWearables(existingList)
                        if (part.locked.isNotEmpty()) {
                            updatedWearables[slot] = part.locked.toMutableList()
                            if (!slot.allowsMultipleLayers) lockedWearableSlots += slot
                            part.locked.forEach { lockedWearableTargetIds += it.itemId }
                        }
                        part.removable.forEach { removedWearableIds += it.itemId }
                    }
                }
            } else {
                for ((slot, existingList) in wornWearables.value) {
                    if (existingList.isNotEmpty()) {
                        updatedWearables[slot] = existingList.toMutableList()
                    }
                }
            }

            val hasItemFetchCap = hasItemFetchCapability()
            val appliedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
            val appliedWearableItems = mutableListOf<InventoryItem>()
            var unresolvedWearables = 0
            var limitExceeded = false
            var rlvaBlockedCount = 0
            val orderedWearableItems = if (sortWearablesByDescription) {
                app.linkpoint.core.model.WearableLayerOrderCodec.sortBySlotOrder(
                    entries = wearableItems,
                    slotOf = { it.first },
                    descriptionOf = { it.second.description },
                )
            } else {
                wearableItems
            }
            for ((slot, item) in orderedWearableItems) {
                val targetId = inv.linkTargetId(item)
                val resolved = inv.resolveItem(item)
                if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                    unresolvedWearables++
                    continue
                }
                if (replace && slot in lockedWearableSlots) {
                    rlvaBlockedCount++
                    continue
                }
                val existingList = updatedWearables[slot].orEmpty()
                val resolvedAssetId = if (resolved.assetType == AT_LINK) {
                    allWornWearables().firstOrNull { it.itemId == targetId }?.assetId?.takeUnless { it == Messages.NULL_UUID }
                } else {
                    resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                }
                val matchingExisting = existingList.firstOrNull { it.itemId == targetId }
                val effectiveAssetId = resolvedAssetId
                    ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (effectiveAssetId == null && (
                        hasItemFetchCap ||
                            slot.isBodyPart ||
                            (!slot.allowsMultipleLayers && existingList.any { it.assetId != Messages.NULL_UUID }) ||
                            (matchingExisting != null && matchingExisting.assetId != Messages.NULL_UUID)
                        )
                ) {
                    unresolvedWearables++
                    continue
                }
                val newWorn = WornWearable(
                    wearableType = slot,
                    itemId = targetId,
                    assetId = effectiveAssetId ?: Messages.NULL_UUID,
                    name = resolved.name.ifBlank { slot.label },
                )
                if (!slot.allowsMultipleLayers) {
                    val replacedInSlot = existingList.map { it.itemId }.filter { it != targetId }
                    if (!attachmentRlvaGate.canWearWearable(slot, listOf(item.id, targetId), replacedInSlot).isAllowed) {
                        rlvaBlockedCount++
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == targetId }
                    val currentTotal = updatedWearables.values.sumOf { it.size }
                    val newTotal = currentTotal - replacedInSlot.size + if (alreadyInSlot) 0 else 1
                    if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                        limitExceeded = true
                        continue
                    }
                    removedWearableIds += replacedInSlot
                    val _ = removedWearableIds.remove(targetId)
                    updatedWearables[slot] = mutableListOf(newWorn)
                    appliedWearableEntries += slot to item
                    appliedWearableItems += item
                } else {
                    if (!attachmentRlvaGate.canWearWearable(slot, listOf(item.id, targetId)).isAllowed) {
                        rlvaBlockedCount++
                        continue
                    }
                    val alreadyInSlot = existingList.any { it.itemId == targetId }
                    if (!alreadyInSlot && updatedWearables.values.sumOf { it.size } >= WearableType.MAX_WORN_WEARABLES) {
                        limitExceeded = true
                        continue
                    }
                    val _ = removedWearableIds.remove(targetId)
                    val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
                    val existingIdx = bucket.indexOfFirst { it.itemId == targetId }
                    if (existingIdx >= 0) {
                        bucket[existingIdx] = newWorn
                    } else {
                        bucket.add(newWorn)
                    }
                    appliedWearableEntries += slot to item
                    appliedWearableItems += item
                }
            }

            val candidateAttachmentItems = mutableListOf<InventoryItem>()
            var unresolvedAttachments = 0
            for (item in attachmentItems) {
                when (wearingLinkResolver.resolve(item, inv)) {
                    is WearingLinkResolution.Resolved,
                    is WearingLinkResolution.NeedsFetch,
                    -> candidateAttachmentItems += item

                    is WearingLinkResolution.InTrash,
                    is WearingLinkResolution.Broken,
                    -> unresolvedAttachments++
                }
            }

            val validatedAttachmentItems = mutableListOf<InventoryItem>()
            var attachmentsBlockedByRlva = false
            for (item in candidateAttachmentItems) {
                val resolved = inv.resolveItem(item)
                val targetId = inv.linkTargetId(resolved)
                val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
                    itemId = item.id,
                    targetId = targetId,
                    attachmentPt = 0,
                    add = true,
                )
                if (attachDecision.isAllowed) {
                    validatedAttachmentItems += item
                } else {
                    attachmentsBlockedByRlva = true
                    rlvaBlockedCount++
                }
            }

            val validatedGestureItems = mutableListOf<InventoryItem>()
            var unresolvedGestures = 0
            for (item in gestureItems) {
                val resolved = inv.resolveItem(item)
                if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
                    unresolvedGestures++
                    continue
                }
                if (resolved.assetType == AT_LINK) {
                    unresolvedGestures++
                    continue
                }
                val assetId = resolved.assetId?.takeUnless { it == Messages.NULL_UUID }
                if (assetId == null) {
                    unresolvedGestures++
                    continue
                }
                validatedGestureItems += item
            }

            return WearOutfitPlan(
                updatedWearables = updatedWearables,
                removedWearableIds = removedWearableIds,
                lockedWearableTargetIds = lockedWearableTargetIds,
                appliedWearableEntries = appliedWearableEntries,
                appliedWearableItems = appliedWearableItems,
                validatedAttachmentItems = validatedAttachmentItems,
                validatedGestureItems = validatedGestureItems,
                unresolvedWearables = unresolvedWearables,
                totalUnresolved = unresolvedWearables + unresolvedAttachments + unresolvedGestures,
                limitExceeded = limitExceeded,
                rlvaBlockedCount = rlvaBlockedCount,
                attachmentsBlockedByRlva = attachmentsBlockedByRlva,
            )
        }
    }

    private fun failEmptyWearOutfitPlan(
        plan: WearOutfitPlan,
        totalUnresolved: Int = plan.totalUnresolved,
        limitExceeded: Boolean = plan.limitExceeded,
    ): OutfitActionResult {
        with(session) {
            if (totalUnresolved > 0) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                        reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
                    ),
                )
                if (plan.unresolvedWearables > 0) {
                    requestAgentWearables()
                }
            }
            if (plan.rlvaBlockedCount > 0) {
                val msg = "Outfit changes are restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                return OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted()
            }
            val msg = when {
                totalUnresolved > 0 -> "Outfit folder has no valid wearable items"
                limitExceeded -> "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once"
                else -> "Outfit folder contains no wearable items"
            }
            if (limitExceeded) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = msg,
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
            }
            val noticeEmitted = totalUnresolved > 0 || limitExceeded
            return if (noticeEmitted) {
                OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            } else {
                OutfitActionResult.Failed(msg)
            }
        }
    }

    private fun emitNonFatalWearOutfitPlanNotices(
        totalUnresolved: Int,
        limitExceeded: Boolean,
        attachmentsBlockedByRlva: Boolean,
    ) {
        with(session) {
            if (totalUnresolved > 0) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                        typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                        reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
                    ),
                )
            }
            if (limitExceeded) {
                val _ = _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                        typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                        expectedUserError = true,
                    ),
                )
            }
            if (attachmentsBlockedByRlva) {
                _notices.tryEmit(ViewerNotice.Error("Outfit changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaOutfitRestricted))
            }
        }
    }

    private suspend fun wearOutfitFolderResultPhase1(
        folderId: UUID,
        replace: Boolean,
        invBefore: InventoryState,
        cofId: UUID?,
        isLibrarySourceFolder: Boolean,
        includeGestures: Boolean = true,
    ): WearOutfitPhase1Result {
        with(session) {
            ensureOutfitAndCofLoaded(folderId, cofId, invBefore)?.let {
                return WearOutfitPhase1Result.Completed(it)
            }

            val resolvedContents = outfitFolderResolver.resolve(folderId)
            if (replace && cofId != null) {
                val cofLinks = _inventory.value.items[cofId].orEmpty().filter { it.assetType == AT_LINK }
                if (cofLinks.isNotEmpty()) {
                    ensureLinkTargetsLoaded(cofLinks)
                }
            }

            val inv = _inventory.value
            val wearableItems = resolvedContents.wearableItems
            val attachmentItems = resolvedContents.attachmentItems
            val gestureItems = if (includeGestures) resolvedContents.gestureItems else emptyList()
            if (resolvedContents.rawItemCount == 0) {
                val clothingAllowed = if (replace) rlva.canModifyOutfit() else rlva.canAddOutfit()
                if (!clothingAllowed) {
                    val msg = "Outfit changes are restricted by RLVa"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                    return WearOutfitPhase1Result.Completed(OutfitActionResult.BlockedByRlva(msg).withNoticeAlreadyEmitted())
                }
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder is empty"))
            }
            if (wearableItems.isEmpty() && attachmentItems.isEmpty() && gestureItems.isEmpty()) {
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Outfit folder contains no wearable items"))
            }
            if ((replace || wearableItems.isNotEmpty()) && !wornWearablesStore.isSyncedFromServer) {
                if (wearablesRequestSent.compareAndSet(false, true)) {
                    circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                }
                return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed("Syncing current wearables from server; try again in a moment"))
            }

            val plan = planWearOutfitItems(
                inv = inv,
                wearableItems = wearableItems,
                attachmentItems = attachmentItems,
                gestureItems = gestureItems,
                replace = replace,
            )
            if (plan.totalValidated == 0) {
                return WearOutfitPhase1Result.Completed(failEmptyWearOutfitPlan(plan))
            }

            val needsLibraryMaterialization = isLibrarySourceFolder || containsLibraryItems(
                inv = inv,
                wearableEntries = plan.appliedWearableEntries,
                attachmentItems = plan.validatedAttachmentItems,
                gestureItems = plan.validatedGestureItems,
            )
            if (needsLibraryMaterialization) {
                val sourceFolderName = inv.folders[folderId]?.name?.trim().takeUnless { it.isNullOrBlank() }
                    ?: if (isLibrarySourceFolder) "Library Outfit" else "Outfit"
                val personalParentId = if (isLibrarySourceFolder) {
                    val parentId = inv.personalSystemFolderId(48)
                        ?: inv.rootId?.takeUnless { it == Messages.NULL_UUID || inv.isLibraryFolder(it) }
                    if (parentId == null) {
                        val msg = "Personal inventory is not ready yet; try again in a moment."
                        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.PersonalInventoryNotReady))
                        return WearOutfitPhase1Result.Completed(OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted())
                    }
                    parentId
                } else {
                    null
                }
                return WearOutfitPhase1Result.NeedsLibraryMaterialization(
                    sourceFolderName = sourceFolderName,
                    personalParentId = personalParentId,
                    wearableEntries = plan.appliedWearableEntries,
                    attachmentItems = plan.validatedAttachmentItems,
                    gestureItems = plan.validatedGestureItems,
                    totalUnresolved = plan.totalUnresolved,
                    limitExceeded = plan.limitExceeded,
                    attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
                )
            }

            emitNonFatalWearOutfitPlanNotices(
                totalUnresolved = plan.totalUnresolved,
                limitExceeded = plan.limitExceeded,
                attachmentsBlockedByRlva = plan.attachmentsBlockedByRlva,
            )
            return WearOutfitPhase1Result.Completed(
                applyWearOutfitPlan(
                    inv = inv,
                    cofId = cofId,
                    effectiveBaseFolderId = folderId,
                    isLibrarySourceFolder = false,
                    replace = replace,
                    plan = plan,
                    includeGestures = includeGestures,
                ),
            )
        }
    }

    private suspend fun applyWearOutfitPlan(
        inv: InventoryState,
        cofId: UUID?,
        effectiveBaseFolderId: UUID,
        isLibrarySourceFolder: Boolean,
        replace: Boolean,
        plan: WearOutfitPlan,
        includeGestures: Boolean = true,
    ): OutfitActionResult {
        with(session) {
            val activeInv = inv
            val updatedWearables = plan.updatedWearables
            val removedWearableIds = plan.removedWearableIds
            val lockedWearableTargetIds = plan.lockedWearableTargetIds
            val effectiveWearableItems = plan.appliedWearableItems
            val effectiveAttachmentItems = plan.validatedAttachmentItems
            val effectiveGestureItems = plan.validatedGestureItems

            val incomingTargetIds = (
                effectiveWearableItems.map { activeInv.linkTargetId(it) } +
                    effectiveAttachmentItems.map { activeInv.linkTargetId(it) } +
                    effectiveGestureItems.map { activeInv.linkTargetId(it) }
                ).toSet()
            val detachedAttachmentTargetIds = HashSet<UUID>()
            if (replace) {
                val attachmentsToDetach = LinkedHashSet<UUID>()
                val gesturesToDeactivate = LinkedHashSet<UUID>()
                if (cofId != null) {
                    val existingCof = activeInv.items[cofId].orEmpty()
                    for (cofEntry in existingCof) {
                        val cofTargetId = activeInv.linkTargetId(cofEntry)
                        val cofEffType = activeInv.effectiveAssetType(cofEntry)
                        if (cofEntry.assetType != AT_LINK_FOLDER &&
                            !isBodyPartItem(cofEntry, activeInv) &&
                            cofTargetId !in incomingTargetIds &&
                            cofTargetId != Messages.NULL_UUID
                        ) {
                            when (cofEffType) {
                                6, 49 -> attachmentsToDetach += cofTargetId
                                AT_GESTURE -> if (includeGestures) gesturesToDeactivate += cofTargetId
                            }
                        }
                    }
                }
                if (includeGestures) {
                    for (gesture in _activeGestures.value) {
                        val targetId = activeInv.findItem(gesture.itemId)?.let { activeInv.linkTargetId(it) } ?: gesture.itemId
                        if (gesture.itemId != Messages.NULL_UUID &&
                            targetId != Messages.NULL_UUID &&
                            targetId !in incomingTargetIds &&
                            gesture.itemId !in incomingTargetIds
                        ) {
                            gesturesToDeactivate += gesture.itemId
                            if (targetId != gesture.itemId) {
                                gesturesToDeactivate += targetId
                            }
                        }
                    }
                }
                for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
                    val targetId = activeInv.findItem(attachedId)?.let { activeInv.linkTargetId(it) } ?: attachedId
                    if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                        attachmentsToDetach += targetId
                    }
                }
                val selfObj = scene.findByFullId(agentId)
                val sceneOnlyLocalIdsToDetach = ArrayList<Long>()
                val sceneOnlySeenLocalIds = HashSet<Long>()
                val sceneOnlyRlvaReleaseIds = LinkedHashSet<UUID>()
                val sceneOnlyExcludedItemIds = HashSet<UUID>()
                val sceneOnlyDetachedTrackerIds = LinkedHashSet<UUID>()
                if (selfObj != null) {
                    val liveAttachments = scene.bodyAttachmentsOf(selfObj.localId) + scene.wornHudCandidates(selfObj.localId)
                    for (obj in liveAttachments) {
                        if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                        val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                        if (obj.isTemporaryOnRez || attachItemId == null) {
                            val objFullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
                            if (objFullId != null) {
                                sceneOnlyExcludedItemIds += objFullId
                                activeInv.findItem(objFullId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                            }
                            if (attachItemId != null) {
                                sceneOnlyExcludedItemIds += attachItemId
                                activeInv.findItem(attachItemId)?.let { sceneOnlyExcludedItemIds += activeInv.linkTargetId(it) }
                            }
                            if (attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
                                if (sceneOnlySeenLocalIds.add(obj.localId)) {
                                    sceneOnlyLocalIdsToDetach.add(obj.localId)
                                    sceneOnlyRlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
                                    if (objFullId != null) {
                                        sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(objFullId)))
                                    }
                                    if (attachItemId != null) {
                                        sceneOnlyDetachedTrackerIds.addAll(expandAttachmentItemIds(setOf(attachItemId)))
                                    }
                                }
                            }
                            continue
                        }
                        val targetId = activeInv.findItem(attachItemId)?.let { activeInv.linkTargetId(it) } ?: attachItemId
                        if (targetId != Messages.NULL_UUID && targetId !in incomingTargetIds) {
                            attachmentsToDetach += targetId
                        }
                    }
                }
                if (sceneOnlyExcludedItemIds.isNotEmpty()) {
                    attachmentsToDetach.removeAll(sceneOnlyExcludedItemIds)
                }
                if (sceneOnlyLocalIdsToDetach.isNotEmpty()) {
                    val c = circuit!!
                    for (chunk in chunkObjectDetachIds(sceneOnlyLocalIdsToDetach)) {
                        c.send(Messages.objectDetach(agentId, sessionId, chunk))
                    }
                    if (sceneOnlyDetachedTrackerIds.isNotEmpty()) {
                        attachmentStateReconciler.recordDetach(
                            sceneOnlyDetachedTrackerIds,
                            recordOptimisticCofRemoval = false,
                        )
                    }
                    for (id in sceneOnlyRlvaReleaseIds) {
                        rlva.releaseObject(id)
                    }
                    if (rlva.enabled) {
                        _rlvaRestrictions.value = rlva.activeRestrictions()
                        _rlvaVisionSphere.value = rlva.visionSphereState()
                    }
                }
                for (detachTargetId in attachmentsToDetach) {
                    val pointName = resolveAttachmentPointName(detachTargetId).orEmpty()
                    val detachResult = detachInventoryItemInternal(
                        itemId = detachTargetId,
                        attachmentPointName = pointName,
                        syncCof = false,
                        recordOptimisticCofRemoval = cofId != null,
                    )
                    if (detachResult.isSuccess) {
                        detachedAttachmentTargetIds += detachTargetId
                    }
                }
                if (gesturesToDeactivate.isNotEmpty()) {
                    deactivateGesturesBatch(gesturesToDeactivate, syncCof = false)
                }
            }

            val initialLayerPlan = WearableLayerOrderPlanner.plan(updatedWearables)
            var stackableOrderDescriptions = initialLayerPlan.descriptionsByTargetId
            var committedStackableOrder = initialLayerPlan.orderedTargetIdsBySlot
            val touchedWearableSlots = plan.appliedWearableEntries.mapTo(HashSet()) { it.first }
            var totalApplied = 0
            val folder = _inventory.value.folders[effectiveBaseFolderId]
            val appliedAttachmentItems = mutableListOf<InventoryItem>()
            var appliedGestureItems: List<InventoryItem> = emptyList()
            val currentInv = _inventory.value
            val baseOutfitUpdate = if (replace) {
                val validBaseFolder = folder?.takeUnless {
                    currentInv.isLibraryFolder(it.id) ||
                        currentInv.isCurrentOutfitFolder(it.id) ||
                        it.typeDefault == 14 ||
                        it.id == currentInv.trashFolderId() ||
                        currentInv.isFolderInTrash(it.id)
                }
                if (validBaseFolder != null) {
                    CofSyncCoordinator.BaseOutfitUpdate.Replace(validBaseFolder)
                } else {
                    CofSyncCoordinator.BaseOutfitUpdate.Clear
                }
            } else {
                CofSyncCoordinator.BaseOutfitUpdate.Preserve
            }
            val optimisticCofAddIds = LinkedHashSet<UUID>()
            var cofLoaded = true
            val cofSyncOk = try {
                runGuardedWearableLayerOrderMutation(
                    stackableOrderBySlot = committedStackableOrder,
                    guardLayerOrder = committedStackableOrder.isNotEmpty() || touchedWearableSlots.any { it.allowsMultipleLayers },
                    triggerSync = true,
                    mutateLocalState = {
                        if (effectiveWearableItems.isNotEmpty() || removedWearableIds.isNotEmpty()) {
                            val invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearOutfit(
                                replace = replace,
                                touchedSlots = touchedWearableSlots,
                                appliedStackableItemIds = plan.appliedWearableEntries.asSequence()
                                    .filter { (slot, _) -> slot.allowsMultipleLayers }
                                    .flatMap { (_, item) -> sequenceOf(item.id, activeInv.linkTargetId(item)) }
                                    .filter { it != Messages.NULL_UUID }
                                    .toSet(),
                            )
                            val snapshot = commitWearableUpdateAndTransmit(invalidationPolicy = invalidationPolicy) { current ->
                                if (replace) {
                                    updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                                } else {
                                    val merged = LinkedHashMap(current)
                                    for (slot in touchedWearableSlots) {
                                        val layers = updatedWearables[slot].orEmpty()
                                        if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers.toList()
                                    }
                                    merged
                                }
                            }
                            val committedPlan = WearableLayerOrderPlanner.plan(snapshot)
                            stackableOrderDescriptions = committedPlan.descriptionsByTargetId
                            committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                        }

                        if (effectiveAttachmentItems.isNotEmpty()) {
                            appliedAttachmentItems += effectiveAttachmentItems
                            optimisticCofAddIds += transmitBatchAttachments(
                                effectiveAttachmentItems,
                                activeInv,
                                recordOptimisticCofAdds = true,
                            )
                        }

                        appliedGestureItems = if (effectiveGestureItems.isNotEmpty()) {
                            activateGesturesBatch(effectiveGestureItems, syncCof = false)
                        } else {
                            emptyList()
                        }

                        totalApplied = effectiveWearableItems.size + appliedAttachmentItems.size + appliedGestureItems.size
                    },
                    cofMutation = {
                        var removeOk = true
                        if (replace && cofId != null) {
                            if (cofCoordinator.ensureCofLoaded(cofId)) {
                                val freshInv = _inventory.value
                                val staleLinkIds = buildList {
                                    for (cofEntry in freshInv.items[cofId].orEmpty()) {
                                        val cofTargetId = freshInv.linkTargetId(cofEntry)
                                        val validatedTargetId = freshInv.validatedLinkTargetId(cofEntry)
                                        val cofEffType = freshInv.effectiveAssetType(cofEntry)
                                        val cofIsBodyPart = isBodyPartItem(cofEntry, freshInv)
                                        val cofSlot = resolveWearableSlot(cofEntry, freshInv)
                                        val isUnresolvedAmbiguousWearable = freshInv.isUnresolvedAmbiguousWearableLink(cofEntry)
                                        val confirmedMissingTargetId =
                                            validatedTargetId?.takeIf {
                                                cofEntry.assetType == AT_LINK &&
                                                    it in confirmedMissingInventoryItemIds &&
                                                    freshInv.findItem(it) == null
                                            }
                                        when {
                                            cofEntry.assetType == AT_LINK_FOLDER -> add(cofEntry.id)

                                            // Purge broken AT_LINK entries (null/zero target or cyclic chain).
                                            cofEntry.assetType == AT_LINK && validatedTargetId == null -> add(cofEntry.id)

                                            // Never remove mandatory base body parts without explicit replacement.
                                            cofIsBodyPart -> Unit

                                            // Keep active link IDs intact when carried over.
                                            cofTargetId in incomingTargetIds -> Unit

                                            // Protect unresolved zero-flag wearable links unless server wearables
                                            // are synced and live worn state confirms the entry is not a body part,
                                            // or the target is already confirmed missing from inventory.
                                            confirmedMissingTargetId == null &&
                                                isUnresolvedAmbiguousWearable &&
                                                (!wornWearablesStore.isSyncedFromServer || cofIsBodyPart) -> Unit

                                            cofSlot != null || cofEffType == 5 -> {
                                                val slotLocked = (cofSlot != null && !rlva.canRemoveOutfit(cofSlot.rlvaName)) ||
                                                    (cofSlot == null && !rlva.canRemoveOutfit()) ||
                                                    cofTargetId in lockedWearableTargetIds ||
                                                    !attachmentRlvaGate.canDetachSharedFolderItem(listOf(cofEntry.id, cofTargetId)).isAllowed
                                                if (!slotLocked) {
                                                    add(cofEntry.id)
                                                }
                                            }

                                            cofEffType == 6 || cofEffType == 49 -> {
                                                val isDetached =
                                                    cofTargetId != Messages.NULL_UUID &&
                                                        cofTargetId in detachedAttachmentTargetIds
                                                val canPurgeConfirmedMissing =
                                                    confirmedMissingTargetId != null &&
                                                        attachmentRlvaGate.canDetachInventoryItem(
                                                            itemId = cofEntry.id,
                                                            targetId = confirmedMissingTargetId,
                                                            rawPointName = resolveAttachmentPointName(confirmedMissingTargetId).orEmpty(),
                                                        ).isAllowed
                                                if (isDetached || canPurgeConfirmedMissing) {
                                                    add(cofEntry.id)
                                                }
                                            }

                                            cofEffType == AT_GESTURE -> if (includeGestures) add(cofEntry.id)

                                            // Purge remaining unclassified (raw AT_LINK) and non-outfit AT_LINK entries.
                                            cofEntry.assetType == AT_LINK -> add(cofEntry.id)
                                        }
                                    }
                                }
                                if (staleLinkIds.isNotEmpty()) {
                                    removeOk = cofCoordinator.removeLinksByIds(cofId, staleLinkIds)
                                }
                            } else {
                                cofLoaded = false
                                removeOk = false
                            }
                        }
                        if (!cofLoaded) {
                            false
                        } else {
                            val addOk = cofCoordinator.syncAddItems(
                                itemsToLink = effectiveWearableItems + appliedAttachmentItems + appliedGestureItems,
                                replacedItemIds = removedWearableIds,
                                baseOutfitUpdate = baseOutfitUpdate,
                                wearableOrderDescriptions = stackableOrderDescriptions,
                            )
                            removeOk && addOk
                        }
                    },
                    resolveStackableOrderAfterMutation = { committedStackableOrder },
                )
            } finally {
                attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
            }

            val folderName = folder?.name ?: "Outfit"
            if (!cofSyncOk) {
                val msg = "Failed to sync Current Outfit Folder for \"$folderName\"."
                system(msg)
                if (!cofLoaded || cofId == null) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            msg,
                            typedReason = SessionNoticeReason.CofSyncFailed(CofSyncFailureKind.LOAD_BEFORE_UPDATE),
                        ),
                    )
                }
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }
            return if (isLibrarySourceFolder) {
                val verb = if (replace) "wore" else "added"
                val detail = "Copied \"$folderName\" to My Inventory and $verb $totalApplied item${if (totalApplied == 1) "" else "s"}."
                system(detail)
                OutfitActionResult.Success(itemCount = totalApplied, detail = detail)
            } else {
                system("Applied outfit \"$folderName\" ($totalApplied items)")
                OutfitActionResult.Success(itemCount = totalApplied, detail = "Applied outfit \"$folderName\"")
            }
        }
    }

    /** Request a Bakes on Mesh / wearable texture rebake from the simulator and publish live bake state. */
    fun rebakeAvatarTextures() {
        with(session) {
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
            system("Requested Bakes on Mesh & wearable rebake")
        }
    }

    /**
     * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
     * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`) using batched
     * [InventoryRepository.createLinksWithVersions] (AISv3 with UDP fallback), returning a typed
     * [SaveOutfitResult]. Rolls back an empty outfit folder when worn items exist and zero links
     * succeed, and only updates the COF `AT_LINK_FOLDER` base-outfit marker on full success.
     */
    suspend fun saveCurrentOutfitResult(outfitName: String): SaveOutfitResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return SaveOutfitResult.NotConnected
            }
            return withOutfitMutationLock {
                saveCurrentOutfitResultLocked(outfitName)
            }
        }
    }

    private suspend fun saveCurrentOutfitResultLocked(outfitName: String): SaveOutfitResult {
        with(session) {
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

            val plan = OutfitLinkPlanner.plan(
                inventory = _inventory.value,
                cofId = cofId,
                wornWearables = wornWearables.value,
                confirmedMissingItemIds = confirmedMissingInventoryItemIds,
                activeGestures = _activeGestures.value,
                resolveWearableSlot = { item, state -> resolveWearableSlot(item, state) },
            )
            val linkRequests = plan.linkRequests

            val newFolderId = try {
                createInventoryFolderAsync(parentId, cleanName, folderType = 47)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Could not create outfit folder \"$cleanName\"."
                val typedReason = SessionNoticeReason.CreateOutfitFolderFailed(cleanName, detail)
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = typedReason))
                return SaveOutfitResult.Failed(failureReason = typedReason, rolledBack = false)
            }

            val linkOutcome = singleItemWearHandler.createInventoryLinksBatched(newFolderId, linkRequests)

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
                system("Failed to save outfit \"$cleanName\": $msg")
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
                val warning = "Partially saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked, ${linkOutcome.failedCount} failed)"
                _notices.tryEmit(ViewerNotice.Error(warning, typedReason = SessionNoticeReason.SaveOutfitPartiallySaved(cleanName, linkOutcome.savedCount, linkOutcome.failedCount)))
                system(warning)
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
                )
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
            val skippedNotes = listOfNotNull(skippedBrokenNote, skippedLibraryNote).joinToString(" ")
            if (skippedNotes.isNotEmpty()) {
                system("Saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked items; $skippedNotes)")
            } else {
                system("Saved outfit \"$cleanName\" (${linkOutcome.savedCount} linked items)")
            }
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
    }

    /**
     * Save all currently worn items in the Current Outfit Folder (`typeDefault == 46`) as a new
     * outfit folder (`FT_OUTFIT = 47`) under My Outfits (`typeDefault == 48`). Delegates to
     * [saveCurrentOutfitResult] for backward compatibility with existing callers and tests.
     */
    suspend fun saveCurrentOutfitAs(outfitName: String): UUID? {
        with(session) {
            requireConnected()
            return when (val result = saveCurrentOutfitResult(outfitName)) {
                is SaveOutfitResult.Success -> result.folderId
                is SaveOutfitResult.PartialFailure -> result.folderId
                is SaveOutfitResult.Failed -> null
                SaveOutfitResult.NotConnected -> throw IllegalStateException("Not connected to Second Life")
            }
        }
    }

    /**
     * Update an existing outfit folder ([targetFolderId]) in place so its `AT_LINK` entries match
     * the currently worn COF items and wearables, without creating a new folder or losing existing
     * links on network error.
     */
    suspend fun updateCurrentOutfitInPlace(targetFolderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return withOutfitMutationLock {
                updateCurrentOutfitInPlaceLocked(targetFolderId)
            }
        }
    }

    private suspend fun updateCurrentOutfitInPlaceLocked(targetFolderId: UUID): OutfitActionResult {
        with(session) {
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
            val repo = inventoryRepository()

            // Create missing links BEFORE deleting stale links so a network failure never strips
            // the existing outfit folder.
            if (diff.missingTargetIds.isNotEmpty()) {
                val missingRequests = diff.missingTargetIds.mapNotNull { desiredLinksByTarget[it] }
                val linkOutcome = singleItemWearHandler.createInventoryLinksBatched(targetFolderId, missingRequests)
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
            system(detail)
            return OutfitActionResult.Success(itemCount = totalLinked, detail = detail)
        }
    }
}
