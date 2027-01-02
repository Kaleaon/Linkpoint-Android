package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.MAX_WORN_WEARABLES
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

private fun ViewerSession.validateFolderForOutfitWear(
    folderId: UUID,
    inv: InventoryState = this@validateFolderForOutfitWear._inventory.value,
): OutfitActionResult.Failed? {
    val cofId = inv.currentOutfitFolderId()
    if (folderId == cofId || inv.isCurrentOutfitFolder(folderId)) {
        val msg = "Current Outfit cannot be worn as an outfit folder."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.WEAR),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    val trashId = inv.trashFolderId()
    if (inv.folders[folderId]?.typeDefault == 14 || (trashId != null && inv.isInSubtree(folderId, trashId))) {
        val msg = "Restore this folder from Trash before wearing it as an outfit."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.WEAR),
            ),
        )
        return OutfitActionResult.Failed(msg)
    }
    return null
}

private fun ViewerSession.unresolvedFolderOutfitLinks(
    rawItems: List<InventoryItem>,
    inv: InventoryState,
): List<InventoryItem> = run {
    rawItems.mapNotNull { item ->
        val resolution = wearingLinkResolver.resolve(item, inv) as? WearingLinkResolution.NeedsFetch
            ?: return@mapNotNull null
        val isAttachmentLink = resolution.unresolvedLink.invType == 6 ||
            resolution.unresolvedLink.invType == 17 ||
            resolution.unresolvedLink.invType == 22
        if (isAttachmentLink || allWornWearables().none { it.itemId == resolution.targetId && it.assetId != Messages.NULL_UUID }) {
            resolution.unresolvedLink
        } else {
            null
        }
    }
}

/**
 * Serialized suspend entry point for batch-wearing all wearable (`assetType` 5, 13) and
 * attachment (`assetType` 6, 49) items inside [folderId] (e.g. Unpack and Wear).
 *
 * Validates connection and Current Outfit / Trash exclusions both before and after acquiring
 * [outfitMutationMutex] via [withOutfitMutationLock], prefetches unloaded link targets and
 * materializes library items outside the mutex before re-acquiring the lock for planning and
 * commit, preserves additive wear semantics and attachment-only wearing while
 * `wearablesSyncedFromServer` is false, and returns a typed [OutfitActionResult].
 */
internal suspend fun ViewerSession.wearFolderOutfitItemsResultImpl(folderId: UUID): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
        )
        return OutfitActionResult.NotConnected
    }
    validateFolderForOutfitWear(folderId)?.let { return it }
    val inv = _inventory.value
    val rawItems = inv.items[folderId].orEmpty()
    val unresolvedLinks = unresolvedFolderOutfitLinks(rawItems, inv)
    if (unresolvedLinks.isNotEmpty() && hasItemFetchCapability()) {
        if (!wornWearablesStore.isSyncedFromServer) {
            wearablesRequestSent.set(true)
            circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
            val syncMsg = "Syncing current wearables from server; try again in a moment"
            val _ = _notices.tryEmit(
                ViewerNotice.Error(syncMsg, typedReason = SessionNoticeReason.WearablesSyncingFromServer),
            )
            val hasUnresolvedAttachmentLinks = unresolvedLinks.any {
                it.invType == 6 || it.invType == 17 || it.invType == 22
            }
            if (hasUnresolvedAttachmentLinks) {
                ensureLinkTargetsLoaded(unresolvedLinks)
                if (!isConnectedForOutfitAction()) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
                    )
                    return OutfitActionResult.NotConnected
                }
                validateFolderForOutfitWear(folderId)?.let { return it }
            }
            val result = applyFolderOutfitItemsResult(
                folderId = folderId,
                notifyUnsyncedWearables = false,
            )
            return if (result is OutfitActionResult.Success && result.itemCount == 0 && !wornWearablesStore.isSyncedFromServer) {
                OutfitActionResult.Failed(syncMsg)
            } else {
                result
            }
        }
        ensureLinkTargetsLoaded(unresolvedLinks)
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
            )
            return OutfitActionResult.NotConnected
        }
        validateFolderForOutfitWear(folderId)?.let { return it }
    }
    return applyFolderOutfitItemsResult(folderId = folderId, notifyUnsyncedWearables = true)
}

private fun ViewerSession.prepareFolderOutfitItems(
    folderId: UUID,
    notifyUnsyncedWearables: Boolean = true,
): PreparedFolderOutfitItems {
    val inv = _inventory.value
    val rawItems = inv.items[folderId].orEmpty()
    val updatedWearables = LinkedHashMap<WearableType, MutableList<WornWearable>>()
    for ((slot, existingList) in wornWearables.value) {
        if (existingList.isNotEmpty()) {
            updatedWearables[slot] = existingList.toMutableList()
        }
    }
    val appliedWearableEntries = mutableListOf<Pair<WearableType, InventoryItem>>()
    val appliedWearables = mutableListOf<InventoryItem>()
    val modifiedStackableSlots = LinkedHashSet<WearableType>()
    val replacedIds = HashSet<UUID>()
    val attachmentRawItems = mutableListOf<InventoryItem>()
    val attachments = mutableListOf<InventoryItem>()
    var unresolvedWearables = 0
    var unresolvedAttachments = 0
    var unsyncedWearablesSkipped = false
    var limitNotified = false
    var rlvaBlocked = false
    val wearablesSynced = wornWearablesStore.isSyncedFromServer
    val wearableCandidates = mutableListOf<Pair<WearableType, InventoryItem>>()
    val nonWearableItems = mutableListOf<InventoryItem>()
    for (rawItem in rawItems) {
        val slot = resolveWearableSlot(rawItem, inv)
        if (slot != null) {
            wearableCandidates += slot to rawItem
        } else {
            nonWearableItems += rawItem
        }
    }
    val orderedWearableCandidates = WearableLayerOrderCodec.sortBySlotOrder(
        entries = wearableCandidates,
        slotOf = { it.first },
        descriptionOf = { (_, rawItem) -> rawItem.description },
    )
    for ((slot, rawItem) in orderedWearableCandidates) {
        val resolved = inv.resolveItem(rawItem)
        if (inv.isItemInTrash(rawItem) || inv.isItemInTrash(resolved)) {
            unresolvedWearables++
            continue
        }
        val item = resolveLinkedItem(rawItem, inv)
        if (!wearablesSynced) {
            unsyncedWearablesSkipped = true
            continue
        }
        val existingList = updatedWearables[slot].orEmpty()
        val resolvedAssetId = item.assetId?.takeUnless { it == Messages.NULL_UUID }
        val matchingExisting = existingList.firstOrNull { it.itemId == item.id }
        val effectiveAssetId = resolvedAssetId
            ?: matchingExisting?.assetId?.takeUnless { it == Messages.NULL_UUID }
        if (effectiveAssetId == null) {
            unresolvedWearables++
            continue
        }
        val newWorn = WornWearable(
            wearableType = slot,
            itemId = item.id,
            assetId = effectiveAssetId,
            name = item.name.ifBlank { slot.label },
        )
        if (!slot.allowsMultipleLayers) {
            val replacedInSlot = existingList.map { it.itemId }.filter { it != item.id }
            if (!attachmentRlvaGate.canWearWearable(slot, listOf(rawItem.id, item.id), replacedInSlot).isAllowed) {
                rlvaBlocked = true
                continue
            }
            val alreadyInSlot = existingList.any { it.itemId == item.id }
            val currentTotal = updatedWearables.values.sumOf { it.size }
            val newTotal = currentTotal - replacedInSlot.size + if (alreadyInSlot) 0 else 1
            if (newTotal > WearableType.MAX_WORN_WEARABLES) {
                if (!limitNotified) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                            expectedUserError = true,
                        ),
                    )
                    limitNotified = true
                }
                continue
            }
            replacedIds += replacedInSlot
            updatedWearables[slot] = mutableListOf(newWorn)
            appliedWearableEntries += slot to rawItem
            appliedWearables += item
        } else {
            if (!attachmentRlvaGate.canWearWearable(slot, listOf(rawItem.id, item.id)).isAllowed) {
                rlvaBlocked = true
                continue
            }
            val alreadyInSlot = existingList.any { it.itemId == item.id }
            if (!alreadyInSlot && updatedWearables.values.sumOf { it.size } >= WearableType.MAX_WORN_WEARABLES) {
                if (!limitNotified) {
                    val _ = _notices.tryEmit(
                        ViewerNotice.Error(
                            text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                            typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                            expectedUserError = true,
                        ),
                    )
                    limitNotified = true
                }
                continue
            }
            val bucket = updatedWearables.getOrPut(slot) { mutableListOf() }
            val existingIdx = bucket.indexOfFirst { it.itemId == item.id }
            if (existingIdx >= 0) {
                bucket[existingIdx] = newWorn
            } else {
                bucket.add(newWorn)
            }
            val _ = replacedIds.remove(item.id)
            val _ = modifiedStackableSlots.add(slot)
            appliedWearableEntries += slot to rawItem
            appliedWearables += item
        }
    }
    for (rawItem in nonWearableItems) {
        val resolution = wearingLinkResolver.resolve(rawItem, inv)
        val resolved = when (resolution) {
            is WearingLinkResolution.Resolved -> resolution.targetItem

            is WearingLinkResolution.NeedsFetch -> resolution.unresolvedLink

            is WearingLinkResolution.InTrash,
            is WearingLinkResolution.Broken,
            -> inv.resolveItem(rawItem)
        }
        val effType = inv.effectiveAssetTypeForResolved(resolved)
        when {
            effType == 6 || effType == 49 -> {
                if (resolution is WearingLinkResolution.InTrash || resolution is WearingLinkResolution.Broken) {
                    unresolvedAttachments++
                    continue
                }
                val item = resolveLinkedItem(rawItem, inv)
                val targetId = inv.linkTargetId(item)
                if (attachmentRlvaGate.canAttachInventoryItem(
                        itemId = rawItem.id,
                        targetId = targetId,
                        intent = AttachmentRlvaGate.AttachIntent.AddAtDefaultPoint,
                    ).isAllowed
                ) {
                    attachmentRawItems += rawItem
                    attachments += item
                } else {
                    rlvaBlocked = true
                }
            }

            rawItem.assetType == AT_LINK && rawItem.invType == 18 -> unresolvedWearables++
        }
    }
    if (unsyncedWearablesSkipped && notifyUnsyncedWearables) {
        wearablesRequestSent.set(true)
        circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
        val _ = _notices.tryEmit(ViewerNotice.Error("Syncing current wearables from server; try again in a moment", typedReason = SessionNoticeReason.WearablesSyncingFromServer))
    }
    val totalUnresolved = unresolvedWearables + unresolvedAttachments
    if (totalUnresolved > 0) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = "Skipped $totalUnresolved broken outfit link${if (totalUnresolved == 1) "" else "s"}",
                typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(totalUnresolved),
                reasonCode = ViewerNotice.REASON_BROKEN_OUTFIT_LINKS,
            ),
        )
        if (unresolvedWearables > 0 && appliedWearables.isEmpty()) {
            requestAgentWearables()
        }
    }
    return PreparedFolderOutfitItems(
        inv = inv,
        updatedWearables = updatedWearables,
        appliedWearableEntries = appliedWearableEntries,
        appliedWearables = appliedWearables,
        modifiedStackableSlots = modifiedStackableSlots,
        replacedIds = replacedIds,
        attachmentRawItems = attachmentRawItems,
        attachments = attachments,
        rlvaBlocked = rlvaBlocked,
        unsyncedWearablesSkipped = unsyncedWearablesSkipped,
        limitNotified = limitNotified,
    )
}

private fun ViewerSession.commitFolderOutfitItems(
    folderId: UUID,
    updatedWearables: Map<WearableType, List<WornWearable>>,
    appliedWearables: List<InventoryItem>,
    appliedWearableSlots: Set<WearableType>,
    attachments: List<InventoryItem>,
    replacedIds: Set<UUID>,
    modifiedStackableSlots: Set<WearableType>,
    rlvaBlocked: Boolean,
): Int {
    val wearableSnapshot = updatedWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
    var layerPlan = WearableLayerOrderPlanner.plan(wearableSnapshot)
    var committedStackableOrder = buildStackableOrderBySlot(wearableSnapshot, modifiedStackableSlots)
    val count = appliedWearables.size + attachments.size
    val optimisticCofAddIds = LinkedHashSet<UUID>()
    enqueueGuardedWearableLayerOrderMutation(
        stackableOrderBySlot = committedStackableOrder,
        guardLayerOrder = count > 0 && committedStackableOrder.isNotEmpty(),
        triggerSync = true,
        mutateLocalState = {
            if (appliedWearables.isNotEmpty()) {
                val committedSnapshot = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(
                        forcedFullSlots = appliedWearableSlots,
                    ),
                ) { current ->
                    val merged = LinkedHashMap(current)
                    for (slot in appliedWearableSlots) {
                        val layers = wearableSnapshot[slot].orEmpty()
                        if (layers.isEmpty()) merged.remove(slot) else merged[slot] = layers
                    }
                    merged
                }
                layerPlan = WearableLayerOrderPlanner.plan(committedSnapshot)
                committedStackableOrder = buildStackableOrderBySlot(committedSnapshot, modifiedStackableSlots)
            }
            if (attachments.isNotEmpty()) {
                optimisticCofAddIds += transmitBatchAttachments(
                    attachments,
                    _inventory.value,
                    recordOptimisticCofAdds = true,
                )
            }
            if (count == 0 && rlvaBlocked) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Outfit changes are restricted by RLVa", typedReason = SessionNoticeReason.RlvaOutfitRestricted))
            }
        },
        shouldEnqueueCofSync = { count > 0 },
        cofMutation = {
            syncOptimisticCofAddItems(
                optimisticCofAddIds = optimisticCofAddIds,
                itemsToLink = appliedWearables + attachments,
                replacedItemIds = replacedIds,
                wearableOrderDescriptions = layerPlan.descriptionsByTargetId,
            )
        },
        resolveStackableOrderAfterMutation = { committedStackableOrder },
        onFinally = {
            finishOptimisticCofAddCleanup(optimisticCofAddIds)
        },
    )
    if (count > 0) {
        val folderName = _inventory.value.folders[folderId]?.name ?: "folder"
        system(SystemChatReason.WearingFolderItems(count, folderName))
    }
    return count
}

internal fun ViewerSession.transmitBatchAttachments(
    attachmentItems: List<InventoryItem>,
    inv: InventoryState,
    recordOptimisticCofAdds: Boolean = false,
    attachmentPointByItemId: Map<UUID, Int> = emptyMap(),
    forceRezTargetIds: Set<UUID> = emptySet(),
): Set<UUID> {
    if (attachmentItems.isEmpty()) return emptySet()
    val resolveTargetId: (UUID) -> UUID = { id -> inv.findItem(id)?.let { inv.linkTargetId(it) } ?: id }
    val plan = attachmentStateReconciler.planBatchAttach(
        candidates = attachmentItems,
        scene = scene,
        selfId = agentId,
        targetIdOf = { inv.linkTargetId(it) },
        resolveTargetId = resolveTargetId,
        forceRezTargetIds = forceRezTargetIds,
    )
    if (plan.itemsToRez.isEmpty()) return emptySet()
    val batchPendingIds = LinkedHashSet<UUID>()
    val optimisticCofAddIds = if (recordOptimisticCofAdds) LinkedHashSet<UUID>() else null
    val rezItems = plan.itemsToRez.map { att ->
        val targetId = inv.linkTargetId(att)
        val resolved = inv.resolveItem(att)
        val resolvedPointId = attachmentPointByItemId[targetId] ?: attachmentPointByItemId[att.id] ?: 0
        val basePt = resolvedPointId.coerceAtLeast(0) and 0x7F
        batchPendingIds += targetId
        batchPendingIds += att.id
        if (optimisticCofAddIds != null && targetId != Messages.NULL_UUID) {
            optimisticCofAddIds += targetId
        }
        Messages.AttachmentRezItem(
            itemId = targetId,
            ownerId = resolved.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
            attachmentPt = basePt or Messages.ATTACHMENT_ADD_FLAG,
            itemFlags = resolved.flags.toLong(),
            groupMask = resolved.groupMask,
            everyoneMask = resolved.everyoneMask,
            nextOwnerMask = resolved.nextOwnerMask,
            name = resolved.name,
            description = resolved.description,
        )
    }
    attachmentStateReconciler.recordBatchPendingAttach(
        itemIds = batchPendingIds,
        scene = scene,
        selfId = agentId,
        resolveTargetId = resolveTargetId,
        optimisticCofAddItemIds = optimisticCofAddIds ?: emptySet(),
    )
    try {
        for (pkt in Messages.rezMultipleAttachmentsFromInvChunked(agentId, sessionId, rezItems, firstDetachAll = false)) {
            circuit!!.send(pkt)
        }
    } catch (t: Throwable) {
        if (optimisticCofAddIds != null) {
            attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
        }
        throw t
    }
    return optimisticCofAddIds ?: emptySet()
}

private fun ViewerSession.folderOutfitCommitResult(
    folderId: UUID,
    count: Int,
    rlvaBlocked: Boolean,
    unsyncedWearablesSkipped: Boolean,
    limitNotified: Boolean,
    attachmentBudget: BatchAttachmentBudgetResult<*>? = null,
    attachmentLimitMessage: String? = null,
): OutfitActionResult = run {
    when {
        count > 0 -> {
            val folderName = _inventory.value.folders[folderId]?.name ?: "folder"
            val wearReason = SystemChatReason.WearingFolderItems(count, folderName)
            OutfitActionResult.Success(
                itemCount = count,
                detail = wearReason.toDiagnosticEnglish(),
                systemReason = wearReason,
            )
        }

        attachmentBudget != null && attachmentBudget.limitExceeded -> OutfitActionResult.AttachmentLimitReached(
            currentCount = attachmentBudget.projectedWornCount,
            maxCount = attachmentBudget.maxAttachments,
            detail = attachmentLimitMessage,
        ).withNoticeAlreadyEmitted()

        rlvaBlocked -> OutfitActionResult.BlockedByRlva("Outfit changes are restricted by RLVa")

        unsyncedWearablesSkipped -> OutfitActionResult.Failed(
            "Syncing current wearables from server; try again in a moment",
        )

        limitNotified -> OutfitActionResult.Failed(
            "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
        )

        else -> OutfitActionResult.Success(itemCount = 0)
    }
}

private suspend fun ViewerSession.applyFolderOutfitItemsResult(
    folderId: UUID,
    notifyUnsyncedWearables: Boolean = true,
): OutfitActionResult {
    val phase1 = withOutfitMutationLock(folderId = folderId) {
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
            )
            return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(OutfitActionResult.NotConnected)
        }
        validateFolderForOutfitWear(folderId)?.let {
            return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(it)
        }
        val prepared = prepareFolderOutfitItems(
            folderId = folderId,
            notifyUnsyncedWearables = notifyUnsyncedWearables,
        )
        if (!containsLibraryItems(prepared.inv, prepared.appliedWearableEntries, prepared.attachmentRawItems)) {
            val attachmentBudget = BatchAttachmentBudgeter.budget(
                candidates = prepared.attachments,
                occupancy = attachmentOccupancySnapshot(),
                canonicalIdOf = { prepared.inv.linkTargetId(it) },
                allIdsOf = { item -> setOf(item.id, prepared.inv.linkTargetId(item)) },
            )
            val attachmentLimitMessage = if (attachmentBudget.limitExceeded) {
                emitBatchAttachmentLimitNotice(attachmentBudget)
            } else {
                null
            }
            val count = commitFolderOutfitItems(
                folderId = folderId,
                updatedWearables = prepared.updatedWearables,
                appliedWearables = prepared.appliedWearables,
                appliedWearableSlots = prepared.appliedWearableEntries.mapTo(HashSet()) { it.first },
                attachments = attachmentBudget.admitted,
                replacedIds = prepared.replacedIds,
                modifiedStackableSlots = prepared.modifiedStackableSlots,
                rlvaBlocked = prepared.rlvaBlocked,
            )
            return@withOutfitMutationLock FolderOutfitPhase1Result.Completed(
                folderOutfitCommitResult(
                    folderId = folderId,
                    count = count,
                    rlvaBlocked = prepared.rlvaBlocked,
                    unsyncedWearablesSkipped = prepared.unsyncedWearablesSkipped,
                    limitNotified = prepared.limitNotified,
                    attachmentBudget = attachmentBudget,
                    attachmentLimitMessage = attachmentLimitMessage,
                ),
            )
        }
        FolderOutfitPhase1Result.NeedsLibraryMaterialization(prepared)
    }
    val prepared = when (phase1) {
        is FolderOutfitPhase1Result.Completed -> return phase1.result
        is FolderOutfitPhase1Result.NeedsLibraryMaterialization -> phase1.prepared
    }
    val sourceFolderName = prepared.inv.folders[folderId]?.name?.trim().takeUnless { it.isNullOrBlank() } ?: "folder"
    val materialized = materializeLibraryOutfitItems(
        sourceName = sourceFolderName,
        fixedDestinationFolderId = null,
        wearableEntries = prepared.appliedWearableEntries,
        attachmentItems = prepared.attachmentRawItems,
        keepNonLibraryItem = { raw -> resolveLinkedItem(raw, _inventory.value) },
    )
    if (materialized.failureMessage != null) {
        return OutfitActionResult.Failed(materialized.failureMessage)
    }
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
        )
        return OutfitActionResult.NotConnected
    }
    return withOutfitMutationLock(folderId = folderId) {
        if (!isConnectedForOutfitAction()) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected),
            )
            return@withOutfitMutationLock OutfitActionResult.NotConnected
        }
        validateFolderForOutfitWear(folderId)?.let { return@withOutfitMutationLock it }
        val freshInv = _inventory.value
        val freshPlan = planWearOutfitItems(
            inv = freshInv,
            wearableItems = materialized.wearableEntries,
            attachmentItems = materialized.attachmentItems,
            gestureItems = emptyList(),
            replace = false,
            sortWearablesByDescription = false,
        )
        if (freshPlan.limitExceeded) {
            val _ = _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Cannot wear more than ${WearableType.MAX_WORN_WEARABLES} wearables at once",
                    typedReason = SessionNoticeReason.MaxWornWearablesExceeded(WearableType.MAX_WORN_WEARABLES),
                    expectedUserError = true,
                ),
            )
        }
        val attachmentBudget = BatchAttachmentBudgeter.budget(
            candidates = freshPlan.validatedAttachmentItems,
            occupancy = attachmentOccupancySnapshot(),
            canonicalIdOf = { freshInv.linkTargetId(it) },
            allIdsOf = { item -> setOf(item.id, freshInv.linkTargetId(item)) },
        )
        val attachmentLimitMessage = if (attachmentBudget.limitExceeded) {
            emitBatchAttachmentLimitNotice(attachmentBudget)
        } else {
            null
        }
        val effectiveModifiedStackableSlots = freshPlan.appliedWearableEntries
            .mapNotNullTo(LinkedHashSet()) { (slot, _) -> slot.takeIf { it.allowsMultipleLayers } }
        val rlvaBlocked = prepared.rlvaBlocked || freshPlan.rlvaBlockedCount > 0
        val count = commitFolderOutfitItems(
            folderId = folderId,
            updatedWearables = freshPlan.updatedWearables,
            appliedWearables = freshPlan.appliedWearableItems,
            appliedWearableSlots = freshPlan.appliedWearableEntries.mapTo(HashSet()) { it.first },
            attachments = attachmentBudget.admitted,
            replacedIds = freshPlan.removedWearableIds,
            modifiedStackableSlots = effectiveModifiedStackableSlots,
            rlvaBlocked = rlvaBlocked,
        )
        folderOutfitCommitResult(
            folderId = folderId,
            count = count,
            rlvaBlocked = rlvaBlocked,
            unsyncedWearablesSkipped = prepared.unsyncedWearablesSkipped,
            limitNotified = prepared.limitNotified || freshPlan.limitExceeded,
            attachmentBudget = attachmentBudget,
            attachmentLimitMessage = attachmentLimitMessage,
        )
    }
}
