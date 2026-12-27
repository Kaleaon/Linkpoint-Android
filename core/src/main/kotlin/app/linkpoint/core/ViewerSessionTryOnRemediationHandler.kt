package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal class ViewerSessionTryOnRemediationHandler(
    private val session: ViewerSession,
    private val wearableAssetUploadHandler: ViewerSessionWearableAssetUploadHandler,
) {
    /**
     * Capture an in-memory [TryOnOutfitSnapshot] of the resident's current appearance before
     * applying a try-on demo. Creates zero temporary inventory folders or links.
     */
    fun captureTryOnSnapshot(
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitSnapshot {
        with(session) {
            val inv = _inventory.value
            val cofId = inv.currentOutfitFolderId()
            return TryOnOutfitSandbox.captureSnapshot(
                inventory = inv,
                cofId = cofId,
                baseOutfitFolderId = activeBaseOutfitFolderId(),
                wornWearables = wornWearables.value,
                attachedItemIds = attachmentStateReconciler.snapshotAttachedItemIds(),
                wornAttachmentTracker = wornAttachmentTracker,
                scene = scene,
                selfId = selfId,
                confirmedMissingItemIds = confirmedMissingInventoryItemIds,
                activeGestures = _activeGestures.value,
                complexityReport = complexityReport,
                resolveWearableSlot = ::resolveWearableSlot,
            )
        }
    }

    /**
     * Compute a live slot-level [TryOnOutfitDiff] comparing [baseline] against the resident's
     * current wearables, attachments, and optional [complexityReport].
     */
    fun computeTryOnDiff(
        baseline: TryOnOutfitSnapshot,
        complexityReport: app.linkpoint.core.scene.AvatarComplexityReport? = null,
    ): TryOnOutfitDiff {
        with(session) {
            val inv = _inventory.value
            val cofId = inv.currentOutfitFolderId()
            val currentAttachments = TryOnOutfitSandbox.collectCurrentAttachments(
                inventory = inv,
                cofId = cofId,
                attachedItemIds = attachmentStateReconciler.snapshotAttachedItemIds(),
                wornAttachmentTracker = wornAttachmentTracker,
                scene = scene,
                selfId = selfId,
                complexityReport = complexityReport,
                resolveWearableSlot = ::resolveWearableSlot,
            )
            return TryOnOutfitSandbox.computeDiff(
                baseline = baseline,
                currentWearables = wornWearables.value,
                currentAttachments = currentAttachments,
                currentComplexity = complexityReport,
            )
        }
    }

    /**
     * Validate and resolve a displaced baseline attachment item on demand before detaching
     * a try-on attachment from the same slot.
     */
    suspend fun validateTryOnAttachmentRestoreResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val item = wearableAssetUploadHandler.resolveAuthoritativeInventoryItem(itemId)
                ?: return OutfitActionResult.Failed("Item is no longer available in Inventory.")
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val inv = _inventory.value
            val (resolved, targetId) = when (val linkResolution = wearingLinkResolver.resolve(item, inv)) {
                is WearingLinkResolution.InTrash -> {
                    return OutfitActionResult.Failed("Restore \"${linkResolution.item.name}\" from Trash before attaching it.")
                }

                is WearingLinkResolution.Broken,
                is WearingLinkResolution.NeedsFetch,
                -> {
                    return OutfitActionResult.Failed("Could not load linked item \"${item.name}\"")
                }

                is WearingLinkResolution.Resolved -> linkResolution.targetItem to linkResolution.targetId
            }
            val gate = attachmentRlvaGate.canAttachInventoryItem(
                itemId = resolved.id,
                targetId = targetId,
                attachmentPt = pointId.coerceAtLeast(0),
                add = true,
            )
            if (gate is AttachmentRlvaGate.Decision.Blocked) {
                return OutfitActionResult.BlockedByRlva(gate.reason)
            }
            return OutfitActionResult.Success(itemCount = 1)
        }
    }

    /**
     * Restore a single displaced attachment item from a try-on diff (respecting [attachmentRlvaGate]).
     * Resolves unloaded inventory items on demand before attaching.
     */
    suspend fun restoreTryOnAttachmentItemResult(
        itemId: UUID,
        pointId: Int = 0,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val item = wearableAssetUploadHandler.resolveAuthoritativeInventoryItem(itemId)
                ?: return OutfitActionResult.Failed("Item is no longer available in Inventory.")
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return attachInventoryItemResult(item = item, attachmentPt = pointId.coerceAtLeast(0), add = true)
        }
    }

    /**
     * Restore a single displaced wearable item from a try-on diff.
     * Resolves unloaded inventory items on demand before wearing.
     */
    suspend fun restoreTryOnWearableItemResult(
        itemId: UUID,
        slot: WearableType,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val item = wearableAssetUploadHandler.resolveAuthoritativeInventoryItem(itemId)
                ?: return OutfitActionResult.Failed("Wearable is no longer available in Inventory.")
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return wearItemResult(item = item, replace = !slot.allowsMultipleLayers)
        }
    }

    /**
     * Restore only [slot]'s BoM/stackable wearable layer order back to [snapshot] without touching
     * unrelated wearable slots or attachments.
     */
    suspend fun restoreTryOnWearableSlotOrderResult(
        snapshot: TryOnOutfitSnapshot,
        slot: WearableType,
    ): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock OutfitActionResult.NotConnected
                }
                if (rlva.enabled && (!rlva.canModifyOutfit() || !rlva.canAddOutfit(slot.rlvaName) || !rlva.canRemoveOutfit(slot.rlvaName))) {
                    return@withOutfitMutationLock OutfitActionResult.BlockedByRlva("Reordering ${slot.label} is restricted by RLVa")
                }
                val currentWearables = wornWearables.value
                val curLayers = currentWearables[slot].orEmpty()
                val baseLayers = snapshot.wearablesBySlot[slot].orEmpty()
                if (curLayers.isEmpty() || baseLayers.isEmpty()) {
                    return@withOutfitMutationLock OutfitActionResult.Success(itemCount = 0)
                }
                val curById = LinkedHashMap<UUID, WornWearable>(curLayers.size)
                for (worn in curLayers) {
                    val _ = curById.putIfAbsent(worn.itemId, worn)
                }
                val reorderedLayers = ArrayList<WornWearable>(curLayers.size)
                val placedIds = HashSet<UUID>(curLayers.size)
                for (baseWorn in baseLayers) {
                    val live = curById[baseWorn.itemId] ?: continue
                    if (placedIds.add(live.itemId)) {
                        val _ = reorderedLayers.add(live)
                    }
                }
                for (curWorn in curLayers) {
                    if (placedIds.add(curWorn.itemId)) {
                        val _ = reorderedLayers.add(curWorn)
                    }
                }
                if (reorderedLayers.map { it.itemId } == curLayers.map { it.itemId }) {
                    return@withOutfitMutationLock OutfitActionResult.Success(itemCount = 0)
                }
                val desiredWearables = LinkedHashMap(currentWearables)
                desiredWearables[slot] = reorderedLayers
                val initialLayerPlan = WearableLayerOrderPlanner.plan(desiredWearables)
                var committedStackableOrder = initialLayerPlan.orderedTargetIdsBySlot
                val cofSyncOk = runGuardedWearableLayerOrderMutation(
                    stackableOrderBySlot = committedStackableOrder,
                    triggerSync = true,
                    mutateLocalState = {
                        val invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearOutfit(
                            replace = false,
                            touchedSlots = setOf(slot),
                            appliedStackableItemIds = if (slot.allowsMultipleLayers) {
                                reorderedLayers.asSequence()
                                    .map { it.itemId }
                                    .filter { it != Messages.NULL_UUID }
                                    .toSet()
                            } else {
                                emptySet()
                            },
                        )
                        val committedSnapshot = commitWearableUpdateAndTransmit(invalidationPolicy = invalidationPolicy) { current ->
                            val merged = LinkedHashMap(current)
                            merged[slot] = reorderedLayers.toList()
                            merged
                        }
                        committedStackableOrder = WearableLayerOrderPlanner.plan(committedSnapshot).orderedTargetIdsBySlot
                    },
                    cofMutation = { true },
                    resolveStackableOrderAfterMutation = { committedStackableOrder },
                )
                if (!cofSyncOk) {
                    OutfitActionResult.Failed("Failed to sync ${slot.label} layer order to Current Outfit.")
                } else {
                    OutfitActionResult.Success(itemCount = reorderedLayers.size)
                }
            }
        }
    }

    /**
     * Non-mutating RLVa pre-check for Crowd Diet candidate planning.
     * Returns the RLVa block reason if detaching this attachment is restricted, or null if allowed.
     */
    fun checkCrowdDietDetachRlva(
        itemId: UUID?,
        localId: Long? = null,
        pointId: Int = 0,
    ): String? {
        with(session) {
            if (!rlva.enabled) return null
            val pointName = if (pointId > 0) WornAttachmentTracker.canonicalNameForPointId(pointId).orEmpty() else ""
            val decision = when {
                itemId != null -> attachmentRlvaGate.canDetachInventoryItem(
                    itemId = itemId,
                    targetId = itemId,
                    rawPointName = pointName,
                )

                localId != null -> attachmentRlvaGate.canDetachSceneObject(
                    localId = localId,
                    rawPointName = pointName,
                )

                else -> AttachmentRlvaGate.Decision.Allowed
            }
            return (decision as? AttachmentRlvaGate.Decision.Blocked)?.reason
        }
    }

    /**
     * Batch-detach non-HUD attachments selected by Crowd Diet under [ViewerSession.withOutfitMutationLock].
     *
     * Skips any HUD attachment points, checks [ViewerSession.attachmentRlvaGate] before each detach,
     * detaches all unlocked items, and performs a single serialized Current Outfit Folder cleanup.
     */
    suspend fun shedAttachmentsForCrowdDietResult(
        targets: List<CrowdDietDetachTarget>,
    ): CrowdDietDetachBatchResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val msg = "Not connected to Second Life"
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NotConnected))
                return CrowdDietDetachBatchResult(
                    failureMessage = msg,
                    failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
                )
            }
            if (targets.isEmpty()) {
                return CrowdDietDetachBatchResult()
            }
            return withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    val msg = "Not connected to Second Life"
                    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock CrowdDietDetachBatchResult(
                        failureMessage = msg,
                        failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
                    )
                }
                val inv = _inventory.value
                val cofId = inv.currentOutfitFolderId()
                val detachedItemIds = LinkedHashSet<UUID>()
                val detachedLocalIds = LinkedHashSet<Long>()
                val blockedSlots = ArrayList<TryOnBlockedSlot>()

                for (target in targets) {
                    if (target.pointId > 0 && AttachmentPoints.isHud(target.pointId)) {
                        continue
                    }
                    val canonicalPoint = if (target.pointId > 0) {
                        WornAttachmentTracker.canonicalNameForPointId(target.pointId).orEmpty()
                    } else {
                        ""
                    }
                    val slotLabel = target.pointLabel.ifBlank {
                        if (target.pointId > 0) {
                            TryOnOutfitSandbox.formatAttachmentPointLabel(target.pointId)
                        } else {
                            target.name.ifBlank { "Attachment" }
                        }
                    }
                    val itemId = target.itemId
                    if (itemId != null) {
                        val resolvedPoint = wornAttachmentTracker.resolvePointId(itemId, scene, selfId) ?: target.pointId
                        if (resolvedPoint > 0 && AttachmentPoints.isHud(resolvedPoint)) {
                            continue
                        }
                        val gate = attachmentRlvaGate.canDetachInventoryItem(
                            itemId = itemId,
                            targetId = itemId,
                            rawPointName = canonicalPoint,
                        )
                        if (gate is AttachmentRlvaGate.Decision.Blocked) {
                            blockedSlots += TryOnBlockedSlot(
                                slotLabel = slotLabel,
                                reason = gate.reason,
                                pointId = resolvedPoint.takeIf { it > 0 },
                            )
                            continue
                        }
                        val detachResult = detachInventoryItemInternal(
                            itemId = itemId,
                            attachmentPointName = canonicalPoint,
                            syncCof = false,
                            recordOptimisticCofRemoval = cofId != null,
                        )
                        when (detachResult) {
                            is OutfitActionResult.Success -> detachedItemIds += itemId

                            is OutfitActionResult.BlockedByRlva -> {
                                blockedSlots += TryOnBlockedSlot(
                                    slotLabel = slotLabel,
                                    reason = detachResult.reason ?: "Detaching is restricted by RLVa",
                                    pointId = resolvedPoint.takeIf { it > 0 },
                                )
                            }

                            else -> Unit
                        }
                    } else if (target.localId != null) {
                        val obj = scene.get(target.localId)
                        val root = obj?.let { scene.attachmentRoot(it) } ?: obj
                        val livePoint = root?.attachmentPoint?.takeIf { it > 0 } ?: target.pointId
                        if (livePoint > 0 && AttachmentPoints.isHud(livePoint)) {
                            continue
                        }
                        val gate = attachmentRlvaGate.canDetachSceneObject(
                            localId = target.localId,
                            rawPointName = canonicalPoint,
                        )
                        if (gate is AttachmentRlvaGate.Decision.Blocked) {
                            blockedSlots += TryOnBlockedSlot(
                                slotLabel = slotLabel,
                                reason = gate.reason,
                                pointId = livePoint.takeIf { it > 0 },
                            )
                            continue
                        }
                        val detachResult = groupNotecardHandler.detachSceneObjectInternal(target.localId, canonicalPoint)
                        when (detachResult) {
                            is OutfitActionResult.Success -> detachedLocalIds += target.localId

                            is OutfitActionResult.BlockedByRlva -> {
                                blockedSlots += TryOnBlockedSlot(
                                    slotLabel = slotLabel,
                                    reason = detachResult.reason ?: "Detaching is restricted by RLVa",
                                    pointId = livePoint.takeIf { it > 0 },
                                )
                            }

                            else -> Unit
                        }
                    }
                }

                val cofSyncOk = if (cofId != null && detachedItemIds.isNotEmpty()) {
                    cofCoordinator.removeLinksMatching(cofId, detachedItemIds)
                } else {
                    true
                }

                CrowdDietDetachBatchResult(
                    detachedItemIds = detachedItemIds,
                    detachedLocalIds = detachedLocalIds,
                    blockedSlots = blockedSlots,
                    failureMessage = if (!cofSyncOk) {
                        "Failed to update Current Outfit folder while shedding attachments."
                    } else {
                        null
                    },
                    failureReason = if (!cofSyncOk) {
                        TryOnRevertFailureReason.COF_SYNC_FAILED
                    } else {
                        null
                    },
                )
            }
        }
    }

    /**
     * Revert the resident's appearance back to [snapshot] in a single serialized mutation.
     *
     * Every attachment detach and re-attach is gated per slot by [attachmentRlvaGate], every
     * wearable slot is gated by RLVa outfit locks, and all Current Outfit Folder link and BoM
     * layer-order updates run inside [cofCoordinator]'s mutex. Unlocked slots are restored even
     * when one or more slots are blocked by RLVa, and every blocked slot is returned in
     * [TryOnRevertResult.blockedSlots].
     *
     * When [onlyRestoreAttachmentIds] is non-null (used by Crowd Diet), only the listed baseline
     * attachments are restored without detaching unrelated attachments or overwriting wearables.
     */
    suspend fun revertToTryOnSnapshotResult(
        snapshot: TryOnOutfitSnapshot,
        onlyRestoreAttachmentIds: Set<UUID>? = null,
    ): TryOnRevertResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                val msg = "Not connected to Second Life"
                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NotConnected))
                return TryOnRevertResult(
                    failureMessage = msg,
                    failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
                )
            }
            val attachmentsOnlyMode = onlyRestoreAttachmentIds != null
            // Batch-fetch any unloaded baseline attachment/wearable items outside the outfit mutation
            // lock so network I/O never stalls concurrent outfit operations.
            val baselineItemIds = LinkedHashSet<UUID>()
            for (itemId in snapshot.attachmentsByItemId.keys) {
                if (itemId != Messages.NULL_UUID && (onlyRestoreAttachmentIds == null || itemId in onlyRestoreAttachmentIds)) {
                    val _ = baselineItemIds.add(itemId)
                }
            }
            if (!attachmentsOnlyMode) {
                for (layers in snapshot.wearablesBySlot.values) {
                    for (worn in layers) {
                        if (worn.itemId != Messages.NULL_UUID) {
                            val _ = baselineItemIds.add(worn.itemId)
                        }
                    }
                }
            }
            if (baselineItemIds.isNotEmpty() && _state.value == ConnectionState.CONNECTED && circuit != null && hasItemFetchCapability()) {
                val preLockInv = _inventory.value
                val unloadedBaselineIds = baselineItemIds.filter { preLockInv.findItem(it) == null }
                if (unloadedBaselineIds.isNotEmpty()) {
                    val _ = fetchInventoryItems(unloadedBaselineIds)
                }
                val postFetchInv = _inventory.value
                val baselineLinks = baselineItemIds.mapNotNull { id ->
                    postFetchInv.findItem(id)?.takeIf { it.assetType == AT_LINK }
                }
                if (baselineLinks.isNotEmpty()) {
                    ensureLinkTargetsLoaded(baselineLinks)
                }
            }
            return withOutfitMutationLock {
                if (!isConnectedForOutfitAction()) {
                    val msg = "Not connected to Second Life"
                    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.NotConnected))
                    return@withOutfitMutationLock TryOnRevertResult(
                        failureMessage = msg,
                        failureReason = TryOnRevertFailureReason.NOT_CONNECTED,
                    )
                }
                val inv = _inventory.value
                val cofId = inv.currentOutfitFolderId()
                val blockedSlots = ArrayList<TryOnBlockedSlot>()
                val unresolvedItems = ArrayList<TryOnUnresolvedItem>()
                val existingCofTargetIds = HashSet<UUID>().apply {
                    val cofEntries = cofId?.let { inv.items[it].orEmpty() }.orEmpty()
                    for (entry in cofEntries) {
                        val _ = add(entry.id)
                        if (entry.assetType == AT_LINK && entry.assetId != null) {
                            val _ = add(entry.assetId)
                        }
                    }
                }

                // 1. Reconcile attachments: detach added try-on items (unless attachmentsOnlyMode),
                //    and re-attach displaced/shed baseline items.
                val currentAttachments = TryOnOutfitSandbox.collectCurrentAttachments(
                    inventory = inv,
                    cofId = cofId,
                    attachedItemIds = attachmentStateReconciler.snapshotAttachedItemIds(),
                    wornAttachmentTracker = wornAttachmentTracker,
                    scene = scene,
                    selfId = selfId,
                    resolveWearableSlot = ::resolveWearableSlot,
                )
                val detachedTargetIds = LinkedHashSet<UUID>()
                val attachmentsToRestore = ArrayList<Pair<InventoryItem, Int>>()
                val forceRezTargetIds = LinkedHashSet<UUID>()
                if (!attachmentsOnlyMode) {
                    for ((itemId, curRec) in currentAttachments) {
                        val baseRec = snapshot.attachmentsByItemId[itemId]
                        val isMovedBaseline = baseRec != null && TryOnOutfitSandbox.isMovedAttachmentPoint(baseRec, curRec)
                        if (baseRec != null && !isMovedBaseline) continue
                        // Detach gate first: when detaching from the current point is
                        // RLVa-blocked, the blocked slot is the current point, not the
                        // baseline point the attach gate would attribute it to.
                        val sanitizedCurPt = TryOnOutfitSandbox.sanitizeAttachmentPointId(curRec.pointId)
                        val pointName = WornAttachmentTracker.canonicalNameForPointId(sanitizedCurPt).orEmpty()
                        val gate = attachmentRlvaGate.canDetachInventoryItem(
                            itemId = itemId,
                            targetId = itemId,
                            rawPointName = pointName,
                        )
                        if (gate is AttachmentRlvaGate.Decision.Blocked) {
                            blockedSlots += TryOnBlockedSlot(
                                slotLabel = curRec.pointLabel,
                                reason = gate.reason,
                                pointId = sanitizedCurPt,
                            )
                            continue
                        }
                        val movedRestoreCandidate = if (isMovedBaseline) {
                            val invItem = inv.findItem(itemId)
                                ?.let { inv.resolveItem(it) }
                                ?.takeUnless { it.assetType == AT_LINK }
                            if (invItem == null) {
                                unresolvedItems += TryOnUnresolvedItem(
                                    itemId = itemId,
                                    label = baseRec.name.ifBlank { baseRec.pointLabel },
                                )
                                continue
                            }
                            val sanitizedBasePt = TryOnOutfitSandbox.sanitizeAttachmentPointId(baseRec.pointId)
                            val attachGate = attachmentRlvaGate.canAttachInventoryItem(
                                itemId = invItem.id,
                                targetId = itemId,
                                attachmentPt = sanitizedBasePt,
                                add = true,
                            )
                            if (attachGate is AttachmentRlvaGate.Decision.Blocked) {
                                blockedSlots += TryOnBlockedSlot(
                                    slotLabel = baseRec.pointLabel,
                                    reason = attachGate.reason,
                                    pointId = sanitizedBasePt,
                                )
                                continue
                            }
                            invItem to sanitizedBasePt
                        } else {
                            null
                        }
                        val detachResult = detachInventoryItemInternal(
                            itemId = itemId,
                            attachmentPointName = pointName,
                            syncCof = false,
                            recordOptimisticCofRemoval = !isMovedBaseline && cofId != null,
                        )
                        when (detachResult) {
                            is OutfitActionResult.Success -> {
                                if (movedRestoreCandidate != null) {
                                    attachmentsToRestore += movedRestoreCandidate
                                    forceRezTargetIds += itemId
                                    val invItemId = movedRestoreCandidate.first.id
                                    if (invItemId != itemId) {
                                        forceRezTargetIds += invItemId
                                    }
                                } else {
                                    detachedTargetIds += itemId
                                }
                            }

                            is OutfitActionResult.BlockedByRlva -> {
                                blockedSlots += TryOnBlockedSlot(
                                    slotLabel = curRec.pointLabel,
                                    reason = detachResult.reason ?: "Detaching is restricted by RLVa",
                                    pointId = sanitizedCurPt,
                                )
                            }

                            else -> Unit
                        }
                    }
                }

                for ((itemId, baseRec) in snapshot.attachmentsByItemId) {
                    if (onlyRestoreAttachmentIds != null && itemId !in onlyRestoreAttachmentIds) continue
                    if (itemId in currentAttachments) continue
                    val invItem = inv.findItem(itemId)
                        ?.let { inv.resolveItem(it) }
                        ?.takeUnless { it.assetType == AT_LINK }
                    if (invItem == null) {
                        unresolvedItems += TryOnUnresolvedItem(
                            itemId = itemId,
                            label = baseRec.name.ifBlank { baseRec.pointLabel },
                        )
                        continue
                    }
                    val sanitizedPt = TryOnOutfitSandbox.sanitizeAttachmentPointId(baseRec.pointId)
                    val gate = attachmentRlvaGate.canAttachInventoryItem(
                        itemId = invItem.id,
                        targetId = itemId,
                        attachmentPt = sanitizedPt,
                        add = true,
                    )
                    if (gate is AttachmentRlvaGate.Decision.Blocked) {
                        blockedSlots += TryOnBlockedSlot(
                            slotLabel = baseRec.pointLabel,
                            reason = gate.reason,
                            pointId = sanitizedPt,
                        )
                        continue
                    }
                    attachmentsToRestore += (invItem to sanitizedPt)
                }

                // 2. Reconcile wearables & BoM layer order per slot (skipped in attachmentsOnlyMode).
                val currentWearables = wornWearables.value
                val desiredWearables = LinkedHashMap<WearableType, List<WornWearable>>()
                val restoredWearableSlots = HashSet<WearableType>()
                val removedWearableTargetIds = LinkedHashSet<UUID>()
                val wearableItemsToLink = ArrayList<InventoryItem>()

                if (attachmentsOnlyMode) {
                    for ((slot, layers) in currentWearables) {
                        if (layers.isNotEmpty()) desiredWearables[slot] = layers
                    }
                } else {
                    val allWearableSlots = (snapshot.wearablesBySlot.keys + currentWearables.keys).sortedBy { it.code }
                    for (slot in allWearableSlots) {
                        val baseLayers = snapshot.wearablesBySlot[slot].orEmpty()
                        val curLayers = currentWearables[slot].orEmpty()
                        val baseIds = baseLayers.map { it.itemId }
                        val curIds = curLayers.map { it.itemId }
                        if (baseIds == curIds) {
                            if (curLayers.isNotEmpty()) desiredWearables[slot] = curLayers
                            continue
                        }
                        val removedIds = curIds.filter { it !in baseIds }
                        val wornIds = baseIds.filter { it !in curIds }
                        val blockedDecision: AttachmentRlvaGate.Decision.Blocked? = when {
                            removedIds.isNotEmpty() && wornIds.isNotEmpty() -> {
                                (attachmentRlvaGate.canRemoveWearable(slot, removedIds) as? AttachmentRlvaGate.Decision.Blocked)
                                    ?: (attachmentRlvaGate.canWearWearable(slot, wornIds, removedIds) as? AttachmentRlvaGate.Decision.Blocked)
                            }

                            removedIds.isNotEmpty() -> {
                                attachmentRlvaGate.canRemoveWearable(slot, removedIds) as? AttachmentRlvaGate.Decision.Blocked
                            }

                            wornIds.isNotEmpty() -> {
                                attachmentRlvaGate.canWearWearable(slot, wornIds) as? AttachmentRlvaGate.Decision.Blocked
                            }

                            else -> {
                                attachmentRlvaGate.canModifyWearable(slot, curIds) as? AttachmentRlvaGate.Decision.Blocked
                            }
                        }
                        if (blockedDecision != null) {
                            blockedSlots += TryOnBlockedSlot(
                                slotLabel = slot.label,
                                reason = blockedDecision.reason,
                                wearableType = slot,
                            )
                            if (curLayers.isNotEmpty()) desiredWearables[slot] = curLayers
                            continue
                        }
                        if (baseLayers.isNotEmpty()) {
                            val slotResolvedItems = ArrayList<InventoryItem>(baseLayers.size)
                            var slotHasUnresolvedBaseline = false
                            for (worn in baseLayers) {
                                if (worn.itemId == Messages.NULL_UUID) continue
                                val resolvedItem = inv.findItem(worn.itemId)
                                    ?.let { inv.resolveItem(it) }
                                    ?.takeUnless { it.assetType == AT_LINK }
                                if (resolvedItem != null) {
                                    slotResolvedItems += resolvedItem
                                } else if (worn.itemId !in existingCofTargetIds) {
                                    slotHasUnresolvedBaseline = true
                                    unresolvedItems += TryOnUnresolvedItem(
                                        itemId = worn.itemId,
                                        label = worn.name.ifBlank { slot.label },
                                    )
                                }
                            }
                            if (slotHasUnresolvedBaseline) {
                                // Guard COF link removal and keep current wearable state for this slot so
                                // it does not lose its COF link silently when the baseline item cannot be
                                // resolved for cofCoordinator.syncAddItems.
                                if (curLayers.isNotEmpty()) desiredWearables[slot] = curLayers
                                continue
                            }
                            desiredWearables[slot] = baseLayers
                            wearableItemsToLink += slotResolvedItems
                        }
                        for (cur in curLayers) {
                            if (cur.itemId !in baseIds) {
                                removedWearableTargetIds += cur.itemId
                            }
                        }
                        restoredWearableSlots += slot
                    }
                }

                val baselineDescriptions = if (attachmentsOnlyMode) {
                    emptyMap()
                } else {
                    TryOnOutfitSandbox.resolveBaselineWearableDescriptions(snapshot)
                }
                val initialLayerPlan = WearableLayerOrderPlanner.plan(desiredWearables)
                var stackableOrderDescriptions = LinkedHashMap<UUID, String>(baselineDescriptions).apply {
                    putAll(initialLayerPlan.descriptionsByTargetId)
                }
                var committedStackableOrder = initialLayerPlan.orderedTargetIdsBySlot
                val restoredAttachmentItems = ArrayList<InventoryItem>()
                val optimisticCofAddIds = LinkedHashSet<UUID>()
                val baseOutfitUpdate = if (attachmentsOnlyMode) {
                    CofSyncCoordinator.BaseOutfitUpdate.Preserve
                } else {
                    val baseOutfitFolderForCof = snapshot.baseOutfitFolderId?.let { id ->
                        inv.folders[id]?.takeUnless {
                            inv.isLibraryFolder(it.id) ||
                                inv.isCurrentOutfitFolder(it.id) ||
                                it.typeDefault == 14 ||
                                it.id == inv.trashFolderId() ||
                                inv.isFolderInTrash(it.id)
                        }
                    }
                    if (baseOutfitFolderForCof != null) {
                        CofSyncCoordinator.BaseOutfitUpdate.Replace(baseOutfitFolderForCof)
                    } else {
                        CofSyncCoordinator.BaseOutfitUpdate.Clear
                    }
                }

                val cofSyncOk = try {
                    runGuardedWearableLayerOrderMutation(
                        stackableOrderBySlot = committedStackableOrder,
                        triggerSync = true,
                        mutateLocalState = {
                            if (restoredWearableSlots.isNotEmpty()) {
                                val invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.forWearOutfit(
                                    replace = false,
                                    touchedSlots = restoredWearableSlots,
                                    appliedStackableItemIds = restoredWearableSlots.asSequence()
                                        .filter { it.allowsMultipleLayers }
                                        .flatMap { slot -> desiredWearables[slot].orEmpty().asSequence().map { it.itemId } }
                                        .filter { it != Messages.NULL_UUID }
                                        .toSet(),
                                )
                                val committedSnapshot = commitWearableUpdateAndTransmit(invalidationPolicy = invalidationPolicy) { _ ->
                                    desiredWearables.filterValues { it.isNotEmpty() }.mapValues { (_, list) -> list.toList() }
                                }
                                val committedPlan = WearableLayerOrderPlanner.plan(committedSnapshot)
                                stackableOrderDescriptions = LinkedHashMap<UUID, String>(baselineDescriptions).apply {
                                    putAll(committedPlan.descriptionsByTargetId)
                                }
                                committedStackableOrder = committedPlan.orderedTargetIdsBySlot
                            }

                            if (attachmentsToRestore.isNotEmpty()) {
                                val items = ArrayList<InventoryItem>(attachmentsToRestore.size)
                                val attachmentPointByItemId = LinkedHashMap<UUID, Int>(attachmentsToRestore.size)
                                for ((item, sanitizedPt) in attachmentsToRestore) {
                                    items += item
                                    val targetId = inv.linkTargetId(item)
                                    attachmentPointByItemId[targetId] = sanitizedPt
                                    if (item.id != targetId) {
                                        attachmentPointByItemId[item.id] = sanitizedPt
                                    }
                                    if (sanitizedPt > 0) {
                                        wornAttachmentTracker.recordFallback(targetId, sanitizedPt)
                                    }
                                }
                                restoredAttachmentItems += items
                                optimisticCofAddIds += groupNotecardHandler.transmitBatchAttachments(
                                    items,
                                    inv,
                                    recordOptimisticCofAdds = true,
                                    attachmentPointByItemId = attachmentPointByItemId,
                                    forceRezTargetIds = forceRezTargetIds,
                                )
                            }
                        },
                        cofMutation = {
                            val removeTargetIds = detachedTargetIds + removedWearableTargetIds
                            val removeOk = if (cofId != null && removeTargetIds.isNotEmpty()) {
                                cofCoordinator.removeLinksMatching(cofId, removeTargetIds)
                            } else {
                                true
                            }
                            val itemsToLink = wearableItemsToLink + restoredAttachmentItems
                            val addOk = cofCoordinator.syncAddItems(
                                itemsToLink = itemsToLink,
                                replacedItemIds = removeTargetIds,
                                baseOutfitUpdate = baseOutfitUpdate,
                                wearableOrderDescriptions = stackableOrderDescriptions,
                            )
                            removeOk && addOk
                        },
                        resolveStackableOrderAfterMutation = { committedStackableOrder },
                    )
                } finally {
                    attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
                }

                TryOnRevertResult(
                    restoredAttachmentCount = restoredAttachmentItems.size,
                    detachedAttachmentCount = detachedTargetIds.size,
                    restoredWearableSlotCount = restoredWearableSlots.size,
                    blockedSlots = blockedSlots,
                    unresolvedItems = unresolvedItems,
                    failureMessage = if (!cofSyncOk) {
                        "Failed to update Current Outfit folder while reverting try-on changes."
                    } else {
                        null
                    },
                    failureReason = if (!cofSyncOk) {
                        TryOnRevertFailureReason.COF_SYNC_FAILED
                    } else {
                        null
                    },
                )
            }
        }
    }

    /**
     * Remove all currently worn wearables, attachments (including HUDs), and active gestures
     * belonging to [folderId] (including nested subfolders and `AT_LINK_FOLDER` links) in a single
     * batched pass.
     *
     * Mandatory base body parts (`SHAPE`, `SKIN`, `HAIR`, `EYES`) and items locked by RLVa
     * (`@remoutfit`, `@remattach`, `@detach`) are preserved. Unrelated worn items remain intact.
     * Emits at most one `AgentIsNowWearing` update, chunked `ObjectDetach` packets with
     * `DetachAttachmentIntoInv` fallback, batched `DeactivateGestures`, and a single serialized
     * [CofSyncCoordinator] update (also unlinking `AT_LINK_FOLDER` when removing the active base
     * outfit).
     */
    suspend fun removeOutfitFolderResult(folderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            return withOutfitMutationLock(folderId = folderId) {
                removeOutfitFolderResultInternal(folderId)
            }
        }
    }

    private suspend fun removeOutfitFolderResultInternal(folderId: UUID): OutfitActionResult {
        with(session) {
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }
            val invBefore = _inventory.value
            val cofId = invBefore.currentOutfitFolderId()
            if (folderId == cofId || invBefore.isCurrentOutfitFolder(folderId)) {
                val msg = "Current Outfit cannot be removed as an outfit folder."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.CurrentOutfitFolderActionDisallowed(OutfitFolderAction.REMOVE)))
                return OutfitActionResult.Failed(msg)
            }
            val trashId = invBefore.trashFolderId()
            if (invBefore.folders[folderId]?.typeDefault == 14 || (trashId != null && invBefore.isInSubtree(folderId, trashId))) {
                val msg = "Restore this folder from Trash before removing it from your outfit."
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.FolderInTrashBeforeOutfitAction(OutfitFolderAction.REMOVE)))
                return OutfitActionResult.Failed(msg)
            }

            ensureOutfitAndCofLoaded(folderId, cofId, invBefore)?.let { return it }

            val resolvedContents = outfitFolderResolver.resolve(folderId)
            if (!isConnectedForOutfitAction()) {
                _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
                return OutfitActionResult.NotConnected
            }

            val inv = _inventory.value
            val folderName = inv.folders[folderId]?.name?.trim()?.takeIf { it.isNotBlank() } ?: "Outfit"
            if (resolvedContents.rawItemCount == 0) {
                return OutfitActionResult.NotWorn("No items from \"$folderName\" are currently worn.")
            }

            val candidateIds = LinkedHashSet<UUID>()
            val candidateAttachmentTargets = LinkedHashSet<UUID>()
            val sourceItemIdsByTarget = HashMap<UUID, MutableSet<UUID>>()
            for (item in resolvedContents.allItems) {
                if (item.id != Messages.NULL_UUID) candidateIds += item.id
                val targetId = inv.linkTargetId(item)
                if (targetId != Messages.NULL_UUID) {
                    candidateIds += targetId
                    sourceItemIdsByTarget.getOrPut(targetId) { LinkedHashSet() } += item.id
                }
            }
            fun sharedDetachCheckIds(vararg ids: UUID): Set<UUID> {
                val out = LinkedHashSet<UUID>()
                for (id in ids) {
                    out += id
                    sourceItemIdsByTarget[id]?.let { out.addAll(it) }
                }
                return out
            }
            for (item in resolvedContents.attachmentItems) {
                if (item.id != Messages.NULL_UUID) candidateAttachmentTargets += item.id
                val targetId = inv.linkTargetId(item)
                if (targetId != Messages.NULL_UUID) candidateAttachmentTargets += targetId
            }
            if (candidateIds.isEmpty()) {
                return OutfitActionResult.NotWorn("No items from \"$folderName\" are currently worn.")
            }

            val currentWearables = wornWearables.value
            val updatedWearables = LinkedHashMap<WearableType, List<WornWearable>>(currentWearables.size)
            val removedWearableTargetIds = LinkedHashSet<UUID>()
            val removedWearableSlots = LinkedHashSet<WearableType>()
            val modifiedStackableSlots = LinkedHashSet<WearableType>()
            val mandatoryWearableTargetIds = HashSet<UUID>()
            val lockedWearableTargetIds = HashSet<UUID>()
            var removedWearableCount = 0
            var skippedMandatoryCount = 0
            var skippedRlvaCount = 0

            for ((slot, layers) in currentWearables.entries.sortedBy { it.key.code }) {
                if (layers.isEmpty()) continue
                val kept = ArrayList<WornWearable>(layers.size)
                var removedFromSlot = false
                for (worn in layers) {
                    if (worn.itemId !in candidateIds) {
                        kept += worn
                        continue
                    }
                    when {
                        slot.isMandatoryBodyPart -> {
                            kept += worn
                            mandatoryWearableTargetIds += worn.itemId
                            skippedMandatoryCount++
                        }

                        !rlva.canRemoveOutfit(slot.rlvaName) ||
                            !attachmentRlvaGate.canDetachSharedFolderItem(sharedDetachCheckIds(worn.itemId)).isAllowed -> {
                            kept += worn
                            lockedWearableTargetIds += worn.itemId
                            skippedRlvaCount++
                        }

                        else -> {
                            removedWearableTargetIds += worn.itemId
                            removedWearableSlots += slot
                            removedWearableCount++
                            removedFromSlot = true
                        }
                    }
                }
                if (kept.isNotEmpty()) {
                    updatedWearables[slot] = kept
                    if (removedFromSlot && slot.allowsMultipleLayers) {
                        modifiedStackableSlots += slot
                    }
                }
            }

            val cofWearableLinkIds = LinkedHashSet<UUID>()
            val cofOnlyRemovedWearableSlots = LinkedHashSet<WearableType>()
            val cofOnlyModifiedStackableSlots = LinkedHashSet<WearableType>()
            val cofOnlyRemovedWearableTargetIds = LinkedHashSet<UUID>()
            val cofItems = cofId?.let { inv.items[it].orEmpty() }.orEmpty()
            for (item in cofItems) {
                if (item.assetType == AT_LINK_FOLDER) continue
                if (!item.isDeletableCofLink()) continue
                if (!isWearableItem(item, inv)) continue
                val targetId = inv.linkTargetId(item)
                if (targetId !in candidateIds && item.id !in candidateIds) continue
                if (targetId in removedWearableTargetIds || item.id in removedWearableTargetIds) {
                    cofWearableLinkIds += item.id
                    continue
                }
                if (targetId in mandatoryWearableTargetIds || item.id in mandatoryWearableTargetIds ||
                    targetId in lockedWearableTargetIds || item.id in lockedWearableTargetIds
                ) {
                    continue
                }
                val slot = resolveWearableSlot(item, inv)
                if (isBodyPartItem(item, inv) || slot?.isMandatoryBodyPart == true) {
                    mandatoryWearableTargetIds += targetId
                    skippedMandatoryCount++
                    continue
                }
                if (
                    (slot != null && !rlva.canRemoveOutfit(slot.rlvaName)) ||
                    !attachmentRlvaGate.canDetachSharedFolderItem(sharedDetachCheckIds(item.id, targetId)).isAllowed
                ) {
                    lockedWearableTargetIds += targetId
                    skippedRlvaCount++
                    continue
                }
                cofWearableLinkIds += item.id
                removedWearableTargetIds += targetId
                cofOnlyRemovedWearableTargetIds += targetId
                if (slot != null) {
                    removedWearableSlots += slot
                    cofOnlyRemovedWearableSlots += slot
                }
                removedWearableCount++
                if (slot != null && slot.allowsMultipleLayers && !updatedWearables[slot].isNullOrEmpty()) {
                    modifiedStackableSlots += slot
                    cofOnlyModifiedStackableSlots += slot
                }
            }

            val wornWearableIds = allWornWearables().map { it.itemId }.toSet()
            val selfObj = scene.findByFullId(agentId)
            val sceneLocalIdsToDetach = ArrayList<Long>()
            val sceneSeenLocalIds = HashSet<Long>()
            val sceneResolvedAttachmentIds = HashSet<UUID>()
            val tempSceneItemIds = HashSet<UUID>()
            val lockedAttachmentIds = HashSet<UUID>()
            val detachedAttachmentTargetIds = LinkedHashSet<UUID>()
            val rlvaReleaseIds = LinkedHashSet<UUID>()

            if (selfObj != null) {
                fun considerSceneAttachment(obj: app.linkpoint.core.scene.SimObject) {
                    val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
                    val resolvedTargetId = attachItemId?.let { id ->
                        inv.findItem(id)?.let { inv.linkTargetId(it) } ?: id
                    }
                    val fullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
                    val matches =
                        (attachItemId != null && attachItemId in candidateIds) ||
                            (resolvedTargetId != null && resolvedTargetId in candidateIds) ||
                            (fullId != null && fullId in candidateIds)
                    if (!matches) return
                    val sceneSharedCheckIds = listOfNotNull(attachItemId, resolvedTargetId, fullId).flatMap { sharedDetachCheckIds(it) }
                    if (
                        !attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed ||
                        !attachmentRlvaGate.canDetachSharedFolderItem(sceneSharedCheckIds).isAllowed
                    ) {
                        if (sceneSeenLocalIds.add(obj.localId)) {
                            skippedRlvaCount++
                        }
                        attachItemId?.let { lockedAttachmentIds += it }
                        resolvedTargetId?.let { lockedAttachmentIds += it }
                        fullId?.let { lockedAttachmentIds += it }
                        return
                    }
                    if (sceneSeenLocalIds.add(obj.localId)) {
                        sceneLocalIdsToDetach += obj.localId
                        if (obj.isTemporaryOnRez) {
                            attachItemId?.let {
                                tempSceneItemIds += it
                                rlvaReleaseIds += it
                            }
                        } else {
                            attachItemId?.let {
                                sceneResolvedAttachmentIds += it
                                detachedAttachmentTargetIds += it
                            }
                            resolvedTargetId?.let {
                                sceneResolvedAttachmentIds += it
                                detachedAttachmentTargetIds += it
                            }
                            fullId?.let {
                                sceneResolvedAttachmentIds += it
                                detachedAttachmentTargetIds += it
                            }
                        }
                        rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
                    }
                }

                for (hud in scene.wornHudCandidates(selfObj.localId)) {
                    considerSceneAttachment(hud)
                }
                for (obj in scene.bodyAttachmentsOf(selfObj.localId)) {
                    if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
                    considerSceneAttachment(obj)
                }
            }

            val fallbackItemIdsToDetach = ArrayList<UUID>()
            val fallbackSeenTargets = HashSet<UUID>()
            for (item in cofItems) {
                if (item.assetType == AT_LINK_FOLDER) continue
                val targetId = inv.linkTargetId(item)
                if (targetId !in candidateIds && item.id !in candidateIds) continue
                if (item.id in wornWearableIds ||
                    targetId in wornWearableIds ||
                    (item.assetId != null && item.assetId in wornWearableIds) ||
                    isWearableItem(item, inv) ||
                    isBodyPartItem(item, inv)
                ) {
                    continue
                }
                if (!inv.isAttachableItem(item) && targetId !in candidateAttachmentTargets && item.id !in candidateAttachmentTargets) {
                    continue
                }
                if (item.id in tempSceneItemIds || targetId in tempSceneItemIds) continue
                if (item.id in sceneResolvedAttachmentIds || targetId in sceneResolvedAttachmentIds) {
                    detachedAttachmentTargetIds += item.id
                    detachedAttachmentTargetIds += targetId
                    continue
                }
                if (item.id in lockedAttachmentIds || targetId in lockedAttachmentIds) continue
                if (
                    !attachmentRlvaGate.canDetachInventoryItem(item.id, targetId).isAllowed ||
                    !attachmentRlvaGate.canDetachSharedFolderItem(sharedDetachCheckIds(item.id, targetId)).isAllowed
                ) {
                    skippedRlvaCount++
                    lockedAttachmentIds += item.id
                    lockedAttachmentIds += targetId
                    continue
                }
                if (fallbackSeenTargets.add(targetId)) {
                    fallbackItemIdsToDetach += targetId
                    detachedAttachmentTargetIds += item.id
                    detachedAttachmentTargetIds += targetId
                    rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(item.id, targetId, includeNameFallback = true))
                }
            }

            for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
                val targetId = inv.findItem(attachedId)?.let { inv.linkTargetId(it) } ?: attachedId
                if (attachedId !in candidateIds && targetId !in candidateIds) continue
                if (attachedId in sceneResolvedAttachmentIds || targetId in sceneResolvedAttachmentIds) continue
                if (attachedId in tempSceneItemIds || targetId in tempSceneItemIds) continue
                if (attachedId in lockedAttachmentIds || targetId in lockedAttachmentIds) continue
                if (targetId in fallbackSeenTargets) continue
                if (
                    !attachmentRlvaGate.canDetachInventoryItem(attachedId, targetId).isAllowed ||
                    !attachmentRlvaGate.canDetachSharedFolderItem(sharedDetachCheckIds(attachedId, targetId)).isAllowed
                ) {
                    skippedRlvaCount++
                    lockedAttachmentIds += attachedId
                    lockedAttachmentIds += targetId
                    continue
                }
                if (fallbackSeenTargets.add(targetId)) {
                    fallbackItemIdsToDetach += targetId
                    detachedAttachmentTargetIds += attachedId
                    detachedAttachmentTargetIds += targetId
                    rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(attachedId, targetId, includeNameFallback = true))
                }
            }

            val gesturesToDeactivate = LinkedHashSet<UUID>()
            val cofGestureLinkIds = LinkedHashSet<UUID>()
            for (gesture in _activeGestures.value) {
                if (gesture.itemId in candidateIds) {
                    gesturesToDeactivate += gesture.itemId
                }
            }
            for (item in cofItems) {
                if (item.assetType == AT_LINK_FOLDER) continue
                val targetId = inv.linkTargetId(item)
                if (targetId !in candidateIds && item.id !in candidateIds) continue
                if (inv.effectiveAssetType(item) == AT_GESTURE) {
                    if (targetId != Messages.NULL_UUID) {
                        gesturesToDeactivate += targetId
                    }
                    if (item.isDeletableCofLink()) {
                        cofGestureLinkIds += item.id
                    }
                }
            }

            val detachedAttachmentCount = sceneLocalIdsToDetach.size + fallbackItemIdsToDetach.size
            val removedCount = removedWearableCount + detachedAttachmentCount + gesturesToDeactivate.size
            if (removedCount == 0) {
                if (skippedRlvaCount > 0) {
                    val msg = "All worn items from \"$folderName\" are restricted by RLVa ($skippedRlvaCount locked)"
                    _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaAllOutfitItemsRestricted(folderName, skippedRlvaCount)))
                    return OutfitActionResult.BlockedByRlva(msg)
                }
                if (skippedMandatoryCount > 0) {
                    return OutfitActionResult.NotWorn("Only required body parts from \"$folderName\" are worn.")
                }
                return OutfitActionResult.NotWorn("No items from \"$folderName\" are currently worn.")
            }

            val c = circuit ?: return OutfitActionResult.NotConnected
            val wearablesChanged = updatedWearables != currentWearables
            val allCofRemovalTargets = LinkedHashSet<UUID>().apply {
                addAll(removedWearableTargetIds)
                addAll(cofWearableLinkIds)
                addAll(detachedAttachmentTargetIds)
                addAll(gesturesToDeactivate)
                addAll(cofGestureLinkIds)
            }
            val activeBaseId = activeBaseOutfitFolderId()
            val baseOutfitIdsToUnlink = if (activeBaseId != null && (activeBaseId == folderId || activeBaseId in resolvedContents.visitedFolderIds)) {
                setOf(activeBaseId)
            } else {
                emptySet()
            }
            val needsCofSync = cofId != null && (allCofRemovalTargets.isNotEmpty() || baseOutfitIdsToUnlink.isNotEmpty())
            var committedStackableOrder = buildStackableOrderBySlot(updatedWearables, modifiedStackableSlots)
            val cofSyncOk = runGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = committedStackableOrder,
                triggerSync = true,
                mutateLocalState = {
                    if (wearablesChanged) {
                        val snapshot = commitWearableUpdateAndTransmit(
                            invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.DiffBased(),
                        ) { current ->
                            val merged = LinkedHashMap<WearableType, List<WornWearable>>(current.size)
                            for ((slot, layers) in current) {
                                if (layers.isEmpty()) continue
                                val kept = layers.filterNot { it.itemId in removedWearableTargetIds }
                                if (kept.isNotEmpty()) {
                                    merged[slot] = kept
                                }
                            }
                            merged
                        }
                        committedStackableOrder = buildStackableOrderBySlot(snapshot, modifiedStackableSlots)
                    }
                    if (cofOnlyRemovedWearableSlots.isNotEmpty()) {
                        val cofOnlyFullSlots = cofOnlyRemovedWearableSlots - cofOnlyModifiedStackableSlots
                        if (cofOnlyFullSlots.isNotEmpty()) {
                            clearDirtyAppearanceSlots(cofOnlyFullSlots)
                        }
                        if (cofOnlyModifiedStackableSlots.isNotEmpty()) {
                            clearDirtyAppearanceSlots(cofOnlyModifiedStackableSlots, itemIds = cofOnlyRemovedWearableTargetIds)
                        }
                    }

                    if (sceneLocalIdsToDetach.isNotEmpty()) {
                        for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
                            c.send(Messages.objectDetach(agentId, sessionId, chunk))
                        }
                    }
                    for (targetId in fallbackItemIdsToDetach) {
                        c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
                    }
                    if (detachedAttachmentTargetIds.isNotEmpty()) {
                        attachmentStateReconciler.recordDetach(
                            detachedAttachmentTargetIds,
                            recordOptimisticCofRemoval = cofId != null,
                        )
                    }
                    if (tempSceneItemIds.isNotEmpty()) {
                        attachmentStateReconciler.recordDetach(
                            tempSceneItemIds,
                            recordOptimisticCofRemoval = false,
                        )
                    }
                    for (id in rlvaReleaseIds) {
                        rlva.releaseObject(id)
                    }
                    if (rlva.enabled && rlvaReleaseIds.isNotEmpty()) {
                        _rlvaRestrictions.value = rlva.activeRestrictions()
                        _rlvaVisionSphere.value = rlva.visionSphereState()
                    }

                    if (gesturesToDeactivate.isNotEmpty()) {
                        deactivateGesturesBatch(gesturesToDeactivate, syncCof = false)
                    }
                },
                shouldRunCofSync = { needsCofSync },
                onSkippedCofSync = {
                    if (wearablesChanged || detachedAttachmentCount > 0) {
                        syncAppearanceToGrid()
                    }
                },
                cofMutation = {
                    val targetCofId = cofId
                    val removed = if (targetCofId != null && allCofRemovalTargets.isNotEmpty()) {
                        cofCoordinator.removeLinksMatching(targetCofId, allCofRemovalTargets)
                    } else {
                        true
                    }
                    val baseUnlinked = if (baseOutfitIdsToUnlink.isNotEmpty()) {
                        cofCoordinator.removeFolderLinksMatching(baseOutfitIdsToUnlink)
                    } else {
                        true
                    }
                    removed && baseUnlinked
                },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
            )

            if (needsCofSync && !cofSyncOk) {
                val msg = "Failed to sync Current Outfit Folder for \"$folderName\"."
                system(msg)
                return OutfitActionResult.Failed(msg).withNoticeAlreadyEmitted()
            }

            val itemWord = if (removedCount == 1) "item" else "items"
            val detail =
                if (skippedRlvaCount > 0) {
                    "Removed $removedCount $itemWord from \"$folderName\" ($skippedRlvaCount locked by RLVa)"
                } else {
                    "Removed $removedCount $itemWord from \"$folderName\""
                }
            system(detail)
            return OutfitActionResult.Success(itemCount = removedCount, detail = detail)
        }
    }

    /**
     * Fetch missing target items for any unresolved `AT_LINK` entries currently in
     * `Current Outfit` (`FT_CURRENT_OUTFIT = 46`). Safe to call when opening a cross-grid
     * Hypergrid teleport dialog; returns the number of links that resolved outside
     * `Current Outfit` after fetching.
     */
    suspend fun prefetchUnresolvedCurrentOutfitLinksAsync(): Int = with(session) {
        if (_state.value != ConnectionState.CONNECTED) return@with 0
        val beforeInv = _inventory.value
        val cofId = beforeInv.currentOutfitFolderId() ?: return@with 0
        val unresolvedEntries = beforeInv.items[cofId].orEmpty().filter { entry ->
            if (entry.assetType != AT_LINK) return@filter false
            val resolved = beforeInv.resolveItem(entry)
            resolved.isLink || beforeInv.isItemInCurrentOutfit(resolved)
        }
        if (unresolvedEntries.isEmpty()) return@with 0
        ensureLinkTargetsLoaded(unresolvedEntries)
        val afterInv = _inventory.value
        unresolvedEntries.count { entry ->
            val resolved = afterInv.resolveItem(entry)
            !resolved.isLink && !afterInv.isItemInCurrentOutfit(resolved)
        }
    }

    private sealed interface HypergridRemediationCandidate {
        val finding: HypergridAuditFinding

        data class Wearable(
            override val finding: HypergridAuditFinding,
            val slot: WearableType,
        ) : HypergridRemediationCandidate

        data class Attachment(
            override val finding: HypergridAuditFinding,
            val pointId: Int,
            val pointName: String,
        ) : HypergridRemediationCandidate
    }

    /**
     * Copy eligible worn non-suitcase items into `My Suitcase` and swap the worn wearables and
     * attachments in place so `Current Outfit` links point inside `My Suitcase`.
     *
     * Protected by [ViewerSession.withOutfitMutationLock]. Respects RLVa locks, isolates per-item copy and
     * wear/attach/detach errors, and never detaches a worn non-suitcase attachment unless its
     * Suitcase copy succeeded in both copying and attaching.
     */
    suspend fun remediateCurrentOutfitForHypergridAsync(
        targetGridHost: String,
    ): HypergridSuitcaseRemediationResult = with(session) {
        withOutfitMutationLock {
            requireConnected()
            val _ = prefetchUnresolvedCurrentOutfitLinksAsync()
            val latestInv = _inventory.value
            val audit = HypergridSuitcaseAudit.auditCurrentOutfit(
                inventory = latestInv,
                targetGridHost = targetGridHost,
                gridPlatform = _gridCapabilityProfile.value.platform,
            )
            val suitcaseId = audit.suitcaseFolderId
                ?: return@withOutfitMutationLock HypergridSuitcaseRemediationResult(
                    suitcaseFolderId = null,
                    remediatedCount = 0,
                    failedCount = 0,
                )
            val eligible = audit.eligibleForSuitcaseCopy
            if (eligible.isEmpty()) {
                return@withOutfitMutationLock HypergridSuitcaseRemediationResult(
                    suitcaseFolderId = suitcaseId,
                    remediatedCount = 0,
                    failedCount = 0,
                )
            }

            val itemResults = ArrayList<HypergridSuitcaseRemediationItemResult>(eligible.size)
            val copyCandidates = ArrayList<HypergridRemediationCandidate>(eligible.size)

            for (finding in eligible) {
                val resolved = finding.resolvedItem
                if (resolved.isLink ||
                    latestInv.isItemInCurrentOutfit(resolved) ||
                    latestInv.isItemInTrash(resolved) ||
                    !resolved.canOwnerCopy
                ) {
                    itemResults += HypergridSuitcaseRemediationItemResult(
                        sourceItemId = resolved.id,
                        displayName = finding.displayName,
                        succeeded = false,
                        errorMessage = "Item is not eligible for copying to My Suitcase.",
                    )
                    continue
                }

                val effType = latestInv.effectiveAssetTypeForResolved(resolved)
                when (effType) {
                    5, 13 -> {
                        val slot = resolveWearableType(resolved)
                        if (slot == null) {
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                errorMessage = "\"${finding.displayName}\" cannot be worn.",
                            )
                            continue
                        }
                        val replacedIds = listOf(resolved.id, finding.cofEntry.id)
                        val blocked = (attachmentRlvaGate.canRemoveWearable(slot, replacedIds) as? AttachmentRlvaGate.Decision.Blocked)
                            ?: (attachmentRlvaGate.canWearWearable(slot, emptyList(), replacedIds) as? AttachmentRlvaGate.Decision.Blocked)
                        if (blocked != null) {
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                skippedByRlva = true,
                                errorMessage = blocked.reason,
                            )
                            continue
                        }
                        if (!wornWearablesStore.isSyncedFromServer) {
                            if (wearablesRequestSent.compareAndSet(false, true)) {
                                circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                            }
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                errorMessage = "Syncing current wearables from server; try again in a moment",
                            )
                            continue
                        }
                        copyCandidates += HypergridRemediationCandidate.Wearable(
                            finding = finding,
                            slot = slot,
                        )
                    }

                    6, 49 -> {
                        val originalPointId = attachmentStateReconciler.resolveKnownPointId(
                            itemIds = setOf(resolved.id, finding.cofEntry.id),
                            scene = scene,
                            selfId = selfId,
                        ) ?: 0
                        val originalPointName = attachmentStateReconciler.resolvePointName(
                            itemId = resolved.id,
                            scene = scene,
                            selfId = selfId,
                        ) ?: attachmentStateReconciler.resolvePointName(
                            itemId = finding.cofEntry.id,
                            scene = scene,
                            selfId = selfId,
                        ) ?: ""
                        val detachDecision = attachmentRlvaGate.canDetachInventoryItem(
                            itemId = finding.cofEntry.id,
                            targetId = resolved.id,
                            rawPointName = originalPointName,
                        )
                        if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                skippedByRlva = true,
                                errorMessage = detachDecision.reason,
                            )
                            continue
                        }
                        val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
                            itemId = resolved.id,
                            targetId = resolved.id,
                            attachmentPt = originalPointId,
                            add = true,
                        )
                        if (attachDecision is AttachmentRlvaGate.Decision.Blocked) {
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                skippedByRlva = true,
                                errorMessage = attachDecision.reason,
                            )
                            continue
                        }
                        copyCandidates += HypergridRemediationCandidate.Attachment(
                            finding = finding,
                            pointId = originalPointId,
                            pointName = originalPointName,
                        )
                    }

                    else -> {
                        itemResults += HypergridSuitcaseRemediationItemResult(
                            sourceItemId = resolved.id,
                            displayName = finding.displayName,
                            succeeded = false,
                            errorMessage = "\"${finding.displayName}\" cannot be worn or attached.",
                        )
                    }
                }
            }

            if (copyCandidates.isNotEmpty()) {
                val batchResult = copyInventoryItemsBatchAsync(
                    requests = copyCandidates.map { InventoryCopyBatchRequest(itemId = it.finding.resolvedItem.id) },
                    targetFolderId = suitcaseId,
                )
                for (idx in copyCandidates.indices) {
                    val candidate = copyCandidates[idx]
                    val finding = candidate.finding
                    val outcome = batchResult.outcomes.getOrNull(idx)
                    val copiedId = outcome?.copiedItemId
                    if (outcome == null || !outcome.succeeded || copiedId == null) {
                        itemResults += HypergridSuitcaseRemediationItemResult(
                            sourceItemId = finding.resolvedItem.id,
                            displayName = finding.displayName,
                            succeeded = false,
                            errorMessage = outcome?.error?.message ?: "Failed to copy \"${finding.displayName}\" to My Suitcase.",
                        )
                        continue
                    }
                    val copiedItem = _inventory.value.findItem(copiedId)
                    if (copiedItem == null) {
                        itemResults += HypergridSuitcaseRemediationItemResult(
                            sourceItemId = finding.resolvedItem.id,
                            displayName = finding.displayName,
                            copiedItemId = copiedId,
                            succeeded = false,
                            errorMessage = "Copied item \"${finding.displayName}\" could not be found in My Suitcase.",
                        )
                        continue
                    }

                    val itemResult = try {
                        when (candidate) {
                            is HypergridRemediationCandidate.Wearable -> remediateCopiedWearableInPlace(
                                finding = finding,
                                slot = candidate.slot,
                                copiedItem = copiedItem,
                            )

                            is HypergridRemediationCandidate.Attachment -> remediateCopiedAttachmentInPlace(
                                finding = finding,
                                originalPointId = candidate.pointId,
                                originalPointName = candidate.pointName,
                                copiedItem = copiedItem,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        HypergridSuitcaseRemediationItemResult(
                            sourceItemId = finding.resolvedItem.id,
                            displayName = finding.displayName,
                            copiedItemId = copiedId,
                            succeeded = false,
                            errorMessage = e.message ?: "Failed to swap \"${finding.displayName}\" into Current Outfit.",
                        )
                    }
                    itemResults += itemResult
                }
            }

            val remediatedCount = itemResults.count { it.succeeded }
            val skippedRlvaCount = itemResults.count { !it.succeeded && it.skippedByRlva }
            val failedCount = itemResults.count { !it.succeeded && !it.skippedByRlva }
            HypergridSuitcaseRemediationResult(
                suitcaseFolderId = suitcaseId,
                remediatedCount = remediatedCount,
                failedCount = failedCount,
                skippedRlvaCount = skippedRlvaCount,
                itemResults = itemResults,
            )
        }
    }

    private suspend fun remediateCopiedWearableInPlace(
        finding: HypergridAuditFinding,
        slot: WearableType,
        copiedItem: InventoryItem,
    ): HypergridSuitcaseRemediationItemResult = with(session) {
        val oldItemId = finding.resolvedItem.id
        val replacedIds = setOf(oldItemId, finding.cofEntry.id)
        val currentLayers = wornWearables.value[slot].orEmpty()
        val existingInSlot = currentLayers.firstOrNull { it.itemId == oldItemId }

        if (slot.allowsMultipleLayers && currentLayers.size > 1 && existingInSlot != null) {
            val blocked = (attachmentRlvaGate.canRemoveWearable(slot, replacedIds) as? AttachmentRlvaGate.Decision.Blocked)
                ?: (attachmentRlvaGate.canWearWearable(slot, listOf(copiedItem.id), replacedIds) as? AttachmentRlvaGate.Decision.Blocked)
            if (blocked != null) {
                return@with HypergridSuitcaseRemediationItemResult(
                    sourceItemId = oldItemId,
                    displayName = finding.displayName,
                    copiedItemId = copiedItem.id,
                    succeeded = false,
                    skippedByRlva = true,
                    errorMessage = blocked.reason,
                )
            }
            val effectiveAssetId = copiedItem.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: existingInSlot.assetId.takeUnless { it == Messages.NULL_UUID }
                ?: return@with HypergridSuitcaseRemediationItemResult(
                    sourceItemId = oldItemId,
                    displayName = finding.displayName,
                    copiedItemId = copiedItem.id,
                    succeeded = false,
                    errorMessage = "Could not load asset for \"${copiedItem.name}\".",
                )
            val newWorn = WornWearable(
                wearableType = slot,
                itemId = copiedItem.id,
                assetId = effectiveAssetId,
                name = copiedItem.name.ifBlank { slot.label },
            )
            val preSyncWearables = WearableLayerOrderPlanner.planReplacement(
                currentWearables = wornWearables.value,
                slot = slot,
                newWorn = newWorn,
                replacedItemId = existingInSlot.itemId,
            )
            val preSyncLayerPlan = WearableLayerOrderPlanner.plan(preSyncWearables)
            val preSyncSlotOrder = preSyncLayerPlan.orderedTargetIdsBySlot[slot]
            val mutationToken = Any()
            val _ = pendingLayerOrderMutations.add(mutationToken)
            try {
                wearableAssetUploadHandler.syncWearableCofLinks(
                    newItem = copiedItem,
                    replacedIds = replacedIds,
                    wearableOrderDescriptions = preSyncLayerPlan.descriptionsByTargetId,
                    slotOrderToNormalize = preSyncSlotOrder?.let { slot to it },
                )
                val updatedWearables = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current ->
                    WearableLayerOrderPlanner.planReplacement(
                        currentWearables = current,
                        slot = slot,
                        newWorn = newWorn,
                        replacedItemId = existingInSlot.itemId,
                    )
                }
                val postSyncSlotOrder = WearableLayerOrderPlanner.plan(updatedWearables).orderedTargetIdsBySlot[slot]
                if (postSyncSlotOrder != null && postSyncSlotOrder != preSyncSlotOrder) {
                    val _ = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                        cofCoordinator.syncWearableLayerOrder(slot, postSyncSlotOrder)
                    }
                }
            } finally {
                releaseWearableLayerOrderMutation(mutationToken)
            }
            return@with HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = true,
            )
        }

        val wearResult = wearItemResultInternal(copiedItem, replace = true)
        if (!wearResult.isSuccess) {
            return@with HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = wearResult is OutfitActionResult.BlockedByRlva,
                errorMessage = (wearResult as? OutfitActionResult.Failed)?.reason
                    ?: (wearResult as? OutfitActionResult.BlockedByRlva)?.reason
                    ?: "Could not wear \"${copiedItem.name}\".",
            )
        }
        val postWearPlan = if (slot.allowsMultipleLayers) {
            WearableLayerOrderPlanner.plan(wornWearables.value)
        } else {
            null
        }
        wearableAssetUploadHandler.syncWearableCofLinks(
            newItem = copiedItem,
            replacedIds = replacedIds,
            wearableOrderDescriptions = postWearPlan?.descriptionsByTargetId.orEmpty(),
            slotOrderToNormalize = postWearPlan?.orderedTargetIdsBySlot?.get(slot)?.let { slot to it },
        )
        HypergridSuitcaseRemediationItemResult(
            sourceItemId = oldItemId,
            displayName = finding.displayName,
            copiedItemId = copiedItem.id,
            succeeded = true,
        )
    }

    private suspend fun remediateCopiedAttachmentInPlace(
        finding: HypergridAuditFinding,
        originalPointId: Int,
        originalPointName: String,
        copiedItem: InventoryItem,
    ): HypergridSuitcaseRemediationItemResult = session.remediateCopiedAttachmentInPlace(
        finding = finding,
        originalPointId = originalPointId,
        originalPointName = originalPointName,
        copiedItem = copiedItem,
    )
}
