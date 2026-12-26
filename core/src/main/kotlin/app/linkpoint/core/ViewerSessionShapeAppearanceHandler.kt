package app.linkpoint.core

import app.linkpoint.core.ViewerSession.AppearanceSlotInvalidation
import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.REGION_DEPARTURE_EXPIRY_SUMMARY
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.PresenceTransitionReason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.put
import java.util.UUID

internal class ViewerSessionShapeAppearanceHandler(
    private val session: ViewerSession,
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
            val item = resolveAuthoritativeInventoryItem(itemId)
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
            val item = resolveAuthoritativeInventoryItem(itemId)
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
            val item = resolveAuthoritativeInventoryItem(itemId)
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
                        val needsRemove = curIds.any { it !in baseIds }
                        val needsWear = baseIds.any { it !in curIds }
                        val needsReorderOnly = !needsRemove && !needsWear
                        val removeBlocked = needsRemove && rlva.enabled && !rlva.canRemoveOutfit(slot.rlvaName)
                        val wearBlocked = needsWear && rlva.enabled && !rlva.canAddOutfit(slot.rlvaName)
                        val reorderBlocked = needsReorderOnly && rlva.enabled && (
                            !rlva.canModifyOutfit() ||
                                !rlva.canAddOutfit(slot.rlvaName) ||
                                !rlva.canRemoveOutfit(slot.rlvaName)
                            )
                        if (removeBlocked || wearBlocked || reorderBlocked) {
                            val reason = when {
                                removeBlocked -> "Removing ${slot.label} is restricted by RLVa"
                                wearBlocked -> "Wearing ${slot.label} is restricted by RLVa"
                                else -> "Reordering ${slot.label} is restricted by RLVa"
                            }
                            blockedSlots += TryOnBlockedSlot(
                                slotLabel = slot.label,
                                reason = reason,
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
            for (item in resolvedContents.allItems) {
                if (item.id != Messages.NULL_UUID) candidateIds += item.id
                val targetId = inv.linkTargetId(item)
                if (targetId != Messages.NULL_UUID) candidateIds += targetId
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

                        !rlva.canRemoveOutfit(slot.rlvaName) -> {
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
                if (slot != null && !rlva.canRemoveOutfit(slot.rlvaName)) {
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
                    if (!attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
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
                if (!attachmentRlvaGate.canDetachInventoryItem(item.id, targetId).isAllowed) {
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
                if (!attachmentRlvaGate.canDetachInventoryItem(attachedId, targetId).isAllowed) {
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
            var committedStackableOrder = buildStackableOrderBySlot(updatedWearables, modifiedStackableSlots)
            val _ = runGuardedWearableLayerOrderMutation(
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
                shouldRunCofSync = { cofId != null && (allCofRemovalTargets.isNotEmpty() || baseOutfitIdsToUnlink.isNotEmpty()) },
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
                    if (baseOutfitIdsToUnlink.isNotEmpty()) {
                        val _ = cofCoordinator.removeFolderLinksMatching(baseOutfitIdsToUnlink)
                    }
                    removed
                },
                resolveStackableOrderAfterMutation = { committedStackableOrder },
            )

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

    fun clearLocalHoverHeightOverride() {
        with(session) {
            synchronized(hoverOverrideLock) {
                localHoverHeightOverride = null
                localHoverHeightOverrideSetAtMs = 0L
            }
        }
    }

    fun activeAvatarHoverZ(
        appearance: app.linkpoint.core.scene.AvatarAppearanceState? = session.scene.avatarAppearance(session.selfId),
    ): Float = with(session) {
        clampAvatarHoverZ(localHoverHeightOverride ?: appearance?.hoverHeight?.z ?: 0f)
    }

    fun selfAvatarBoundingSize(visualParams: ByteArray? = null): app.linkpoint.core.scene.Vec3 = with(session) {
        resolveAvatarBoundingSize(visualParams) { selfId?.let { scene.findByFullId(it) }?.scale }
    }

    private fun updateAppearanceDirtyStateLocked(next: AppearanceDirtyState) {
        with(session) {
            appearanceDirtyState = next
            _dirtyAppearanceLayers.value = next.layers
            _dirtyAppearanceSlots.value = next.slots
            _appearanceEditingDirty.value = next.layers.isNotEmpty() || next.allSlotsLegacy
        }
    }

    /** Synchronize the active dirty wearable layers from the Appearance Editor draft controller. */
    fun setDirtyAppearanceLayers(layers: Set<Pair<WearableType, UUID?>>) {
        with(session) {
            synchronized(appearanceDirtyLock) {
                updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = layers.toSet(), allSlotsLegacy = false))
            }
        }
    }

    /**
     * Compatibility bridge for callers that do not specify wearable slots.
     * Setting `dirty = true` guards all incoming visual params until cleared or a wearable save succeeds;
     * setting `dirty = false` clears all dirty wearable slots.
     */
    fun setAppearanceEditingDirty(dirty: Boolean) {
        with(session) {
            synchronized(appearanceDirtyLock) {
                if (dirty) {
                    updateAppearanceDirtyStateLocked(appearanceDirtyState.copy(allSlotsLegacy = true))
                } else {
                    updateAppearanceDirtyStateLocked(AppearanceDirtyState())
                }
            }
        }
    }

    private fun shouldClearDirtyLayer(
        entry: Pair<WearableType, UUID?>,
        slots: Set<WearableType>,
        itemIds: Set<UUID>,
    ): Boolean {
        with(session) {
            val (slot, itemId) = entry
            if (slot !in slots) return false
            if (itemIds.isEmpty() || !slot.allowsMultipleLayers) return true
            return itemId == null || itemId in itemIds
        }
    }

    private fun clearDirtyAppearanceSlot(
        slot: WearableType,
        itemIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
            val slots = setOf(slot)
            val normalizedItemIds = itemIds.toSet()
            synchronized(appearanceDirtyLock) {
                val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
                    shouldClearDirtyLayer(entry, slots, normalizedItemIds)
                }
                updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
            }
        }
    }

    fun clearDirtyAppearanceSlots(
        slots: Set<WearableType>,
        itemIds: Set<UUID> = emptySet(),
    ) {
        with(session) {
            if (slots.isEmpty()) return
            val normalizedSlots = slots.toSet()
            val normalizedItemIds = itemIds.toSet()
            synchronized(appearanceDirtyLock) {
                val nextLayers = appearanceDirtyState.layers.filterNotTo(LinkedHashSet()) { entry ->
                    shouldClearDirtyLayer(entry, normalizedSlots, normalizedItemIds)
                }
                updateAppearanceDirtyStateLocked(AppearanceDirtyState(layers = nextLayers, allSlotsLegacy = false))
            }
            val _ = _appearanceDraftSlotInvalidations.tryEmit(
                AppearanceSlotInvalidation(
                    slots = normalizedSlots,
                    itemIds = normalizedItemIds,
                ),
            )
        }
    }

    fun resetAppearanceEditingDirty() {
        with(session) {
            synchronized(appearanceDirtyLock) {
                updateAppearanceDirtyStateLocked(AppearanceDirtyState())
            }
            _appearanceDraftResetRevision.update { it + 1L }
        }
    }

    /**
     * Atomically commit a local wearable mutation under [WornWearablesStore]'s lock and apply
     * [invalidationPolicy] immediately after the lock is released whenever the mutation commits.
     */
    fun <T> commitWearableMutation(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (
            current: Map<WearableType, List<WornWearable>>,
            syncedFromServer: Boolean,
        ) -> WornWearablesStore.MutationDecision<T>,
    ): T = with(session) {
        wornWearablesStore.commitMutation(
            invalidationPolicy = invalidationPolicy,
            transmit = ::sendWornWearablesLocked,
            onResetAllDirty = ::resetAppearanceEditingDirty,
            onClearDirtySlots = ::clearDirtyAppearanceSlots,
            transform = transform,
        )
    }

    /**
     * Unconditionally transform and transmit the latest committed wearable snapshot via
     * [commitWearableMutation], applying [invalidationPolicy] after releasing the wearable store lock.
     */
    fun commitWearableUpdateAndTransmit(
        invalidationPolicy: WornWearablesStore.DirtyAppearanceInvalidationPolicy,
        transform: (current: Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>>,
    ): Map<WearableType, List<WornWearable>> = with(session) {
        commitWearableMutation(
            invalidationPolicy = invalidationPolicy,
        ) { current, _ ->
            val next = transform(current)
            WornWearablesStore.MutationDecision(nextWearables = next, result = next, commit = true, transmit = true)
        }
    }

    fun resolveSelfPreviewVisualParams(
        avatarId: UUID,
        incoming: ByteArray,
    ): ByteArray {
        with(session) {
            val dirtyState = currentAppearanceDirtyState()
            return when {
                dirtyState.allSlotsLegacy -> {
                    val local = scene.avatarAppearance(avatarId)?.visualParams
                    if (local != null && local.isNotEmpty()) ByteArray(0) else incoming
                }

                dirtyState.slots.isNotEmpty() -> mergeIncomingVisualParamsForDirtySlots(
                    incoming = incoming,
                    local = scene.avatarAppearance(avatarId)?.visualParams,
                    dirtySlots = dirtyState.slots,
                )

                else -> incoming
            }
        }
    }

    private fun mergeIncomingVisualParamsForDirtySlots(
        incoming: ByteArray,
        local: ByteArray?,
        dirtySlots: Set<WearableType>,
    ): ByteArray {
        with(session) {
            if (incoming.isEmpty() || local == null || local.isEmpty() || dirtySlots.isEmpty()) {
                return incoming
            }
            val merged = if (incoming.size >= local.size) {
                incoming.copyOf()
            } else {
                local.copyOf().also { incoming.copyInto(it) }
            }
            for (slot in dirtySlots) {
                for (idx in VisualParams.wireIndicesFor(slot)) {
                    if (idx in merged.indices && idx in local.indices) {
                        merged[idx] = local[idx]
                    }
                }
            }
            return merged
        }
    }

    private fun resolveWornWearable(wearableType: WearableType, itemId: UUID? = null): WornWearable? {
        with(session) {
            val layers = wornWearables.value[wearableType].orEmpty()
            return if (itemId != null) {
                layers.firstOrNull { it.itemId == itemId }
            } else {
                layers.lastOrNull()
            }
        }
    }

    fun findLoadedWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
        state: InventoryState = session._inventory.value,
    ): InventoryItem? {
        with(session) {
            val worn = resolveWornWearable(wearableType, itemId) ?: return null
            if (worn.itemId == Messages.NULL_UUID) return null
            val found = state.findItem(worn.itemId) ?: return null
            val resolved = state.resolveItem(found)
            return resolved.takeUnless { it.assetType == AT_LINK }
        }
    }

    private suspend fun resolveAuthoritativeInventoryItem(itemId: UUID): InventoryItem? {
        with(session) {
            if (itemId == Messages.NULL_UUID) return null
            var inv = _inventory.value
            var raw = inv.findItem(itemId)
            if (raw == null) {
                if (_state.value == ConnectionState.CONNECTED && circuit != null && hasItemFetchCapability()) {
                    val _ = fetchInventoryItems(listOf(itemId))
                    inv = _inventory.value
                    raw = inv.findItem(itemId)
                }
                if (raw == null) return null
            }
            if (raw.assetType == AT_LINK) {
                if (_state.value == ConnectionState.CONNECTED && circuit != null) {
                    ensureLinkTargetsLoaded(listOf(raw))
                    inv = _inventory.value
                }
            }
            val resolved = inv.resolveItem(raw)
            return resolved.takeUnless { it.assetType == AT_LINK }
        }
    }

    private suspend fun resolveAuthoritativeWornItem(
        wearableType: WearableType,
        itemId: UUID? = null,
    ): InventoryItem? {
        with(session) {
            val worn = resolveWornWearable(wearableType, itemId)
            if (worn != null && worn.itemId != Messages.NULL_UUID) {
                return resolveAuthoritativeInventoryItem(worn.itemId)
            }
            if (itemId == null && wearableType == WearableType.SHAPE) {
                val cofId = currentOutfitFolderId() ?: return null
                val cofItems = _inventory.value.items[cofId].orEmpty()
                for (entry in cofItems) {
                    if (resolveWearableSlot(entry, _inventory.value) == WearableType.SHAPE) {
                        return resolveAuthoritativeInventoryItem(entry.id)
                    }
                }
            }
            return null
        }
    }

    /** Resolve the currently worn Shape wearable's [InventoryItem], if present in loaded inventory. */
    fun wornShapeInventoryItem(state: InventoryState = session._inventory.value): InventoryItem? {
        with(session) {
            val worn = wornWearables.value[WearableType.SHAPE]?.firstOrNull()
            if (worn != null && worn.itemId != Messages.NULL_UUID) {
                val found = state.findItem(worn.itemId) ?: return null
                val resolved = state.resolveItem(found)
                return resolved.takeUnless { it.assetType == AT_LINK }
            }
            val cofId = currentOutfitFolderId() ?: return null
            val cofItems = state.items[cofId].orEmpty()
            for (entry in cofItems) {
                if (resolveWearableSlot(entry, state) == WearableType.SHAPE) {
                    val resolved = state.resolveItem(entry)
                    if (resolved.assetType != AT_LINK) return resolved
                }
            }
            return null
        }
    }

    /** True when the currently worn Shape item can be modified in-place (`PERM_MODIFY` set). */
    fun canModifyWornShape(state: InventoryState = session._inventory.value): Boolean {
        with(session) {
            val item = wornShapeInventoryItem(state) ?: return false
            return item.canModify
        }
    }

    private fun newCopyWearablePermissions(
        nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
        groupMask: Long = 0L,
        everyoneMask: Long = 0L,
    ): WearablePermissions = with(session) {
        WearablePermissions.forNewOwnedCopy(
            ownerId = agentId,
            nextOwnerMask = nextOwnerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
        )
    }

    fun resolveWearableTargetFolderId(
        isBodyPart: Boolean,
        targetFolderId: UUID? = null,
    ): UUID {
        with(session) {
            targetFolderId?.takeUnless { it == Messages.NULL_UUID }?.let { return it }
            val inv = _inventory.value
            val defaultFolder = if (isBodyPart) {
                bodyPartsFolderId()
            } else {
                inv.personalSystemFolderId(5)
            }
            return defaultFolder
                ?: inv.rootId
                ?: throw java.io.IOException(
                    "${if (isBodyPart) "Body Parts" else "Clothing"} inventory folder is not available yet.",
                )
        }
    }

    private suspend fun createWearableInventoryItemViaUdp(
        targetFolder: UUID,
        isBodyPart: Boolean,
        wearableTypeCode: Int,
        name: String,
        description: String,
        nextOwnerMask: Long = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
    ): InventoryItem {
        with(session) {
            val c = circuit ?: throw java.io.IOException("Not connected to simulator.")
            val assetType = if (isBodyPart) 13 else 5
            val cleanName = name.trim().take(63)
            val cleanDesc = description.trim().take(127)
            val outcome = createInventoryItemViaUdpWithDiagnostics(
                circuit = c,
                folderId = targetFolder,
                assetType = assetType,
                invType = 18,
                wearableType = wearableTypeCode,
                name = cleanName,
                description = cleanDesc,
                nextOwnerMask = nextOwnerMask and 0xFFFFFFFFL,
                groupMask = groupMask?.and(0xFFFFFFFFL),
                everyoneMask = everyoneMask?.and(0xFFFFFFFFL),
                recordSyntheticItemId = false,
                rejectNullItemId = true,
            )
            return outcome.item ?: throw java.io.IOException(
                "Timed out waiting for simulator to create wearable \"$cleanName\" (${outcome.formatTimeoutContext()}). Please try again.",
                outcome.lastFolderFetchError,
            )
        }
    }

    suspend fun cacheWearableAssetBytes(
        wearableType: WearableType?,
        assetId: UUID,
        payload: ByteArray,
        expectedDirGeneration: Long? = null,
    ) {
        with(session) {
            withContext(Dispatchers.IO) {
                if (wearableType != null) {
                    assetDiskCache?.put(
                        wearableAssetCacheKey(wearableType, assetId),
                        payload,
                        expectedDirGeneration = expectedDirGeneration,
                    )
                }
                if (wearableType == WearableType.SHAPE) {
                    assetDiskCache?.put("wearable_$assetId", payload, expectedDirGeneration = expectedDirGeneration)
                }
            }
        }
    }

    private suspend fun persistWearableInPlaceViaUdp(
        wearableType: WearableType,
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<InventoryItem, UUID> {
        with(session) {
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val (newAssetId, _) = uploadWearableAsset(item, payload)
            cacheWearableAssetBytes(wearableType, newAssetId, payload, expectedDirGeneration = expectedDirGen)
            val savedItem = item.copy(assetId = newAssetId).withRecomputedCrc32()
            updateInventoryState { st, _ ->
                st.copy(
                    items = st.items.mapValues { (_, list) ->
                        list.map { cur ->
                            if (cur.id == savedItem.id) cur.copy(assetId = newAssetId).withRecomputedCrc32() else cur
                        }
                    },
                )
            }
            return savedItem to newAssetId
        }
    }

    suspend fun persistWearableCopyViaUdp(
        wearableType: WearableType?,
        wearableTypeCode: Int,
        isBodyPart: Boolean,
        wearable: LLWearable,
        name: String,
        description: String,
        targetFolderId: UUID? = null,
        nextOwnerMask: Long? = null,
        groupMask: Long? = null,
        everyoneMask: Long? = null,
    ): Triple<InventoryItem, UUID, LLWearable> {
        with(session) {
            val cleanName = name.trim().take(63)
            val cleanDesc = description.trim().take(127)
            val targetFolder = resolveWearableTargetFolderId(isBodyPart = isBodyPart, targetFolderId = targetFolderId)
            val wearableDefaults = defaultCreationPermissions().wearables
            val resolvedNextOwnerMask = nextOwnerMask ?: wearableDefaults.nextOwnerMask
            val resolvedGroupMask = groupMask ?: wearableDefaults.groupMask
            val resolvedEveryoneMask = everyoneMask ?: wearableDefaults.everyoneMask
            val prepared = wearable.copy(
                version = LLWearable.FORMAT_VERSION,
                name = cleanName,
                description = cleanDesc,
                permissions = newCopyWearablePermissions(
                    nextOwnerMask = resolvedNextOwnerMask,
                    groupMask = resolvedGroupMask,
                    everyoneMask = resolvedEveryoneMask,
                ),
                saleInfo = WearableSaleInfo(),
                typeCode = wearableTypeCode,
            )
            val payload = prepared.serializeBytes()
            val createdItem = createWearableInventoryItemViaUdp(
                targetFolder = targetFolder,
                isBodyPart = isBodyPart,
                wearableTypeCode = wearableTypeCode,
                name = cleanName,
                description = cleanDesc,
                nextOwnerMask = resolvedNextOwnerMask,
                groupMask = resolvedGroupMask,
                everyoneMask = resolvedEveryoneMask,
            )
            val itemToBind = createdItem.copy(
                parentId = createdItem.parentId.takeUnless { it == Messages.NULL_UUID } ?: targetFolder,
                name = cleanName,
                description = cleanDesc,
                assetType = if (isBodyPart) 13 else 5,
                invType = 18,
                flags = if (createdItem.flags != 0) createdItem.flags else wearableTypeCode,
                nextOwnerMask = resolvedNextOwnerMask and 0xFFFFFFFFL,
                groupMask = resolvedGroupMask and 0xFFFFFFFFL,
                everyoneMask = resolvedEveryoneMask and 0xFFFFFFFFL,
            )
            val expectedDirGen = assetDiskCache?.dirGeneration()
            val (confirmedAssetId, _) = uploadWearableAsset(itemToBind, payload)
            cacheWearableAssetBytes(wearableType, confirmedAssetId, payload, expectedDirGeneration = expectedDirGen)
            val savedItem = itemToBind.copy(assetId = confirmedAssetId).withRecomputedCrc32()
            updateInventoryState { st, index ->
                val parentId = savedItem.parentId
                val existing = st.items[parentId].orEmpty().filterNot { it.id == savedItem.id }
                index[savedItem.id] = parentId
                st.copy(items = st.items + (parentId to (existing + savedItem)))
            }
            return Triple(savedItem, confirmedAssetId, prepared)
        }
    }

    private suspend fun syncWearableCofLinks(
        newItem: InventoryItem,
        replacedIds: Set<UUID>,
        wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
        slotOrderToNormalize: Pair<WearableType, List<UUID>>? = null,
    ) {
        with(session) {
            val stackableOrderBySlot = slotOrderToNormalize
                ?.takeIf { (slot, targetIds) -> slot.allowsMultipleLayers && targetIds.isNotEmpty() }
                ?.let { (slot, targetIds) -> mapOf(slot to targetIds) }
                .orEmpty()
            val cofSynced = runGuardedWearableLayerOrderMutation(
                stackableOrderBySlot = stackableOrderBySlot,
                triggerSync = false,
                cofMutation = {
                    cofCoordinator.syncAddItems(
                        itemsToLink = listOf(newItem),
                        replacedItemIds = replacedIds,
                        wearableOrderDescriptions = wearableOrderDescriptions,
                    )
                },
            )
            if (!cofSynced) {
                throw java.io.IOException(
                    "Failed to update Current Outfit Folder links for \"${newItem.name}\". Please try again.",
                )
            }
        }
    }

    /**
     * Persist edited [visualParams] to the grid and report live status via [appearanceSyncState]:
     * - Loads the existing Shape asset from [assetDiskCache] (or `ViewerAsset`), aborting with a
     *   retryable [AppearanceSyncState.Failed] state if an existing asset cannot be fetched or parsed.
     * - Serializes a valid `LLWearable` v22 Shape asset, uploads it over UDP `AssetUploadRequest`
     *   (+ outbound Xfer for >1000-byte payloads) and awaits simulator confirmation of
     *   `UpdateInventoryItem` (creating the new wearable via UDP `CreateInventoryItem` when
     *   [saveAsNew] is true).
     * - On SSA grids (`UpdateAvatarAppearance` advertised): awaits `requestServerSideBake()` after
     *   `UpdateInventoryItem` confirmation and COF link sync before emitting [AppearanceSyncState.Succeeded].
     * - On non-SSA grids: persists the wearable asset and COF links first, then sends `AgentSetAppearance`.
     * - Never overwrites a worn Shape that lacks modify permission (`PERM_MODIFY`) or is restricted
     *   by RLVa. Never throws when disconnected or when network/simulator operations fail; updates
     *   [appearanceSyncState] to [AppearanceSyncState.Failed] instead.
     */
    suspend fun saveAndSyncShape(
        visualParams: ByteArray,
        saveAsNew: Boolean = false,
        newShapeName: String? = null,
    ): Boolean = with(session) {
        runSessionAppearanceSave { markTerminalState ->
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.NotConnected,
                    retryable = true,
                )
                return@runSessionAppearanceSave false
            }

            if (checkRlvaShapePermission() != null) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.RlvaShapeRestricted,
                    retryable = false,
                )
                return@runSessionAppearanceSave false
            }

            val myId = selfId
            if (myId != null) {
                val prev = scene.avatarAppearance(myId)
                scene.applyAvatarAppearance(
                    avatarId = myId,
                    textureEntryBytes = ByteArray(0),
                    visualParams = visualParams.copyOf(),
                    appearanceVersion = prev?.appearanceVersion ?: 1,
                    cofVersion = prev?.cofVersion ?: 0,
                    hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
                    authoritative = false,
                )
            }

            var persisted = false
            try {
                val wornShape = wornWearables.value[WearableType.SHAPE]?.firstOrNull()
                val shapeItem = if (saveAsNew) {
                    wornShapeInventoryItem(_inventory.value)
                } else {
                    resolveAuthoritativeWornItem(WearableType.SHAPE)
                }
                if (!saveAsNew && shapeItem == null) {
                    appearanceBakeCoordinator.cancelPendingBackgroundBake()
                    markTerminalState()
                    _appearanceSyncState.value = AppearanceSyncState.Failed(
                        failureReason = AppearanceSyncFailureReason.WornShapeMetadataUnavailable,
                        requiresSaveAsNew = true,
                        retryable = true,
                    )
                    return@runSessionAppearanceSave false
                }
                if (!saveAsNew && shapeItem != null && !shapeItem.canModify) {
                    appearanceBakeCoordinator.cancelPendingBackgroundBake()
                    markTerminalState()
                    _appearanceSyncState.value = AppearanceSyncState.Failed(
                        failureReason = AppearanceSyncFailureReason.WornShapeNoModify,
                        requiresSaveAsNew = true,
                        retryable = false,
                    )
                    return@runSessionAppearanceSave false
                }

                val existingAssetId = wornShape?.assetId?.takeUnless { it == Messages.NULL_UUID }
                    ?: shapeItem?.assetId?.takeUnless { it == Messages.NULL_UUID }
                    ?: Messages.NULL_UUID
                val existingAsset = if (existingAssetId != Messages.NULL_UUID) {
                    fetchWearableAsset(existingAssetId, WearableType.SHAPE)
                } else {
                    null
                }
                if (!saveAsNew && existingAsset != null && !existingAsset.permissions.isModifiable) {
                    appearanceBakeCoordinator.cancelPendingBackgroundBake()
                    markTerminalState()
                    _appearanceSyncState.value = AppearanceSyncState.Failed(
                        failureReason = AppearanceSyncFailureReason.WornShapeNoModify,
                        requiresSaveAsNew = true,
                        retryable = false,
                    )
                    return@runSessionAppearanceSave false
                }
                val baseName = shapeItem?.name?.takeIf { it.isNotBlank() }
                    ?: wornShape?.name?.takeIf { it.isNotBlank() }
                    ?: existingAsset?.name?.takeIf { it.isNotBlank() }
                    ?: "My Shape"
                val shouldUpdateInPlace = !saveAsNew && shapeItem != null
                val targetName = if (!shouldUpdateInPlace) {
                    newShapeName?.trim()?.takeIf { it.isNotBlank() } ?: "$baseName (Edited)"
                } else {
                    baseName
                }.take(63)

                val baseWearable = if (existingAsset != null) {
                    if (shouldUpdateInPlace) {
                        existingAsset.copy(
                            name = targetName,
                            typeCode = WearableType.SHAPE.code,
                        )
                    } else {
                        existingAsset.copy(
                            name = targetName,
                            description = "Edited in Linkpoint Body Shape Studio",
                            permissions = newCopyWearablePermissions(),
                            saleInfo = WearableSaleInfo(),
                            typeCode = WearableType.SHAPE.code,
                        )
                    }
                } else {
                    LLWearable(
                        version = LLWearable.FORMAT_VERSION,
                        name = targetName,
                        description = if (shouldUpdateInPlace) shapeItem.description.orEmpty() else "Edited in Linkpoint Body Shape Studio",
                        permissions = if (shouldUpdateInPlace) {
                            WearablePermissions(
                                baseMask = shapeItem.baseMask,
                                ownerMask = shapeItem.ownerMask,
                                groupMask = shapeItem.groupMask,
                                everyoneMask = shapeItem.everyoneMask,
                                nextOwnerMask = shapeItem.nextOwnerMask,
                                creatorId = shapeItem.creatorId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                                ownerId = shapeItem.ownerId.takeUnless { it == Messages.NULL_UUID } ?: agentId,
                                lastOwnerId = shapeItem.lastOwnerId,
                                groupId = shapeItem.groupId,
                            )
                        } else {
                            newCopyWearablePermissions()
                        },
                        saleInfo = WearableSaleInfo(),
                        typeCode = WearableType.SHAPE.code,
                    )
                }
                val editedShape = baseWearable.withVisualParams(visualParams)

                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                _appearanceSyncState.value = AppearanceSyncState.Uploading(
                    if (!shouldUpdateInPlace) AppearanceUploadStage.SavingNewShape else AppearanceUploadStage.UploadingShape,
                )

                val savedAssetId: UUID = if (shouldUpdateInPlace) {
                    val serializedShape = editedShape.serializeBytes()
                    val (_, newAssetId) = persistWearableInPlaceViaUdp(
                        wearableType = WearableType.SHAPE,
                        item = shapeItem,
                        payload = serializedShape,
                    )
                    // Upload confirmed: any later failure (COF sync, transmit,
                    // bake) is post-upload, so persisted must already be true.
                    persisted = true
                    commitWearableMutation(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current, _ ->
                        val prevList = current[WearableType.SHAPE].orEmpty()
                        if (prevList.isEmpty()) {
                            WornWearablesStore.MutationDecision(current, Unit, commit = false, transmit = false)
                        } else {
                            val updatedWearables = LinkedHashMap(current)
                            updatedWearables[WearableType.SHAPE] = prevList.mapIndexed { idx, prev ->
                                if (prev.itemId == shapeItem.id || idx == 0) prev.copy(assetId = newAssetId) else prev
                            }
                            WornWearablesStore.MutationDecision(updatedWearables, Unit, commit = true, transmit = true)
                        }
                    }
                    newAssetId
                } else {
                    val (newItem, newAssetId, _) = persistWearableCopyViaUdp(
                        wearableType = WearableType.SHAPE,
                        wearableTypeCode = WearableType.SHAPE.code,
                        isBodyPart = true,
                        wearable = editedShape,
                        name = targetName,
                        description = "Edited in Linkpoint Body Shape Studio",
                        nextOwnerMask = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
                    )
                    // Upload + create confirmed: any later failure (COF sync,
                    // transmit, bake) is post-upload, so persisted must
                    // already be true (Publish #663 core test).
                    persisted = true
                    val previousShapeId = shapeItem?.id ?: wornShape?.itemId?.takeUnless { it == Messages.NULL_UUID }
                    val replacedIds = previousShapeId?.takeIf { it != newItem.id }?.let { setOf(it) }.orEmpty()
                    syncWearableCofLinks(newItem, replacedIds)
                    val _ = commitWearableUpdateAndTransmit(
                        invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                    ) { current ->
                        val updatedWearables = LinkedHashMap(current)
                        updatedWearables[WearableType.SHAPE] = listOf(
                            WornWearable(
                                wearableType = WearableType.SHAPE,
                                itemId = newItem.id,
                                assetId = newAssetId,
                                name = targetName,
                            ),
                        )
                        updatedWearables
                    }
                    newAssetId
                }
                persisted = true
                val persistedVisualParams = commitSavedWearableVisualParams(editedShape)

                if (appearanceBakeCoordinator.isSsaEnabled) {
                    _appearanceSyncState.value = AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE)
                    val baked = requestServerSideBake()
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    if (baked) {
                        markTerminalState()
                        _appearanceSyncState.value = AppearanceSyncState.Succeeded(
                            if (!shouldUpdateInPlace) {
                                AppearanceSyncSuccessReason.SavedNewShapeBaked(targetName)
                            } else {
                                AppearanceSyncSuccessReason.SavedAndSyncedShape
                            },
                        )
                        system(if (!shouldUpdateInPlace) "Saved new Shape \"$targetName\" and synced to grid" else "Saved and synced body shape to grid")
                        true
                    } else {
                        markTerminalState()
                        _appearanceSyncState.value = AppearanceSyncState.Failed(
                            failureReason = AppearanceSyncFailureReason.ShapeUploadedBakeFailed,
                            retryable = true,
                            persisted = true,
                        )
                        false
                    }
                } else {
                    if (circuit == null) throw java.io.IOException("Not connected to a grid.")
                    val successOutcome = if (!shouldUpdateInPlace) {
                        AppearanceSyncSuccessReason.SavedNewShapeSynced(targetName)
                    } else {
                        AppearanceSyncSuccessReason.SavedAndSyncedShape
                    }
                    syncWearableAppearanceToGrid(
                        visualParams = persistedVisualParams,
                        successOutcome = successOutcome,
                        editedWearableType = WearableType.SHAPE,
                        parsedWearablesSeed = mapOf(savedAssetId to editedShape),
                    )
                    markTerminalState()
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                    val syncState = _appearanceSyncState.value
                    if (syncState is AppearanceSyncState.Succeeded) {
                        system(if (!shouldUpdateInPlace) "Saved new Shape \"$targetName\" and synced to grid" else "Saved and synced body shape to grid")
                        true
                    } else {
                        false
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                appearanceBakeCoordinator.cancelPendingBackgroundBake()
                markTerminalState()
                if (persisted) {
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                }
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.ShapeSyncFailed(
                        detail = e.message?.takeIf { it.isNotBlank() },
                    ),
                    retryable = true,
                    persisted = persisted,
                )
                false
            }
        }
    }

    /**
     * Persist current visual shape parameters to the worn Shape wearable and sync to the simulator
     * on both SSA and non-SSA grids.
     */
    fun syncAvatarAppearance(visualParams: ByteArray) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) {
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.NotConnected,
                    retryable = true,
                )
                return
            }
            val _ = launchAppearanceSave(Dispatchers.Default) {
                val _ = saveAndSyncShape(visualParams)
            }
        }
    }

    /**
     * Trigger grid appearance sync (SSA rebake or legacy `AgentSetAppearance`) after a wearable has
     * already been uploaded via [saveWearableInPlace] or [saveWearableAsCopy], updating
     * [appearanceSyncState] without re-uploading a Shape asset.
     */
    private suspend fun syncWearableAppearanceToGrid(
        visualParams: ByteArray?,
        successOutcome: AppearanceSyncSuccessReason,
        editedWearableType: WearableType? = null,
        parsedWearablesSeed: Map<UUID, LLWearable> = emptyMap(),
    ) {
        with(session) {
            if (appearanceBakeCoordinator.isSsaEnabled) {
                val ssaJob = currentCoroutineContext()[Job]
                var terminalStateEmitted = false
                _appearanceSyncState.value = AppearanceSyncState.Baking(AppearanceBakeStage.REQUESTING_GRID_BAKE)
                try {
                    val baked = try {
                        requestServerSideBake()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    terminalStateEmitted = true
                    _appearanceSyncState.value = if (baked) {
                        AppearanceSyncState.Succeeded(successOutcome)
                    } else {
                        AppearanceSyncState.Failed(
                            failureReason = AppearanceSyncFailureReason.WearableUploadedBakeFailed,
                            retryable = true,
                            persisted = true,
                        )
                    }
                } finally {
                    if (!terminalStateEmitted) {
                        val activeSave = appearanceSaveJob.get()
                        val activeBake = legacyBakeTracker.currentJob()
                        val replacedByNewer = (activeSave != null && activeSave != ssaJob) ||
                            (activeBake != null && activeBake != ssaJob)
                        if (!replacedByNewer && _appearanceSyncState.value.isActive) {
                            _appearanceSyncState.value = AppearanceSyncState.Idle
                        }
                    }
                }
            } else {
                val forcedIndices = if (editedWearableType != null) {
                    BakedTextureLayer.entries
                        .filter { editedWearableType in it.contributingWearables }
                        .map { it.bakeIndex }
                        .toSet()
                } else {
                    emptySet()
                }
                val bakeJob = launchTrackedLegacyBake(
                    forcedRebakeIndices = forcedIndices,
                    visualParamsOverride = visualParams,
                    parsedWearablesSeed = parsedWearablesSeed,
                    bakingStage = AppearanceBakeStage.BAKING_APPEARANCE,
                    successOutcome = successOutcome,
                    persistedAfterUpload = true,
                )
                try {
                    bakeJob.join()
                    if (bakeJob.isCancelled && legacyBakeTracker.currentJob() == null && _appearanceSyncState.value.isActive) {
                        _appearanceSyncState.value = AppearanceSyncState.Idle
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    bakeJob.cancel()
                    throw e
                }
            }
        }
    }

    /** True when a worn shape is loaded in inventory and the owner has modify rights (`PERM_MODIFY`). */
    fun canModifyWornShape(): Boolean {
        with(session) {
            val item = wornShapeItem() ?: return false
            return item.canModify
        }
    }

    /** Check RLVa restrictions governing shape edits and replacement. */
    private fun checkRlvaShapePermission(): String? {
        with(session) {
            if (!rlva.canModifyOutfit() || !rlva.canAddOutfit("shape") || !rlva.canRemoveOutfit("shape")) {
                return "Shape changes are restricted by RLVa"
            }
            return null
        }
    }

    /**
     * Fetch and parse the currently worn `WearableType.SHAPE` asset via [assetDiskCache], the
     * region's `ViewerAsset` capability (`?bodypart_id=<assetId>`), or UDP `TransferRequest`
     * fallback, returning null when unavailable or unparseable.
     */
    suspend fun fetchWornShapeAsset(): LLWearable? {
        with(session) {
            val worn = wornWearables.value[WearableType.SHAPE]?.lastOrNull() ?: return null
            val assetId = worn.assetId.takeUnless { it == Messages.NULL_UUID }
                ?: wornShapeItem()?.assetId?.takeUnless { it == Messages.NULL_UUID }
                ?: return null
            return try {
                fetchWearableAsset(assetId, WearableType.SHAPE)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * Upload a serialized `LLWearable` v22 payload into [item] via standard Second Life / OpenSim
     * UDP `AssetUploadRequest` (Low 333) + outbound Xfer (for payloads >1000 bytes), bind the
     * confirmed asset ID to [item] via `UpdateInventoryItem` (Low 266) with a unique `callbackId`
     * and `transactionId`, and await `UpdateCreateInventoryItem` or `BulkUpdateInventory`
     * confirmation (with bounded folder-refresh fallback) before returning.
     *
     * Returns `(confirmedAssetId, usedUdpProtocol = true)`.
     */
    suspend fun uploadWearableAsset(
        item: InventoryItem,
        payload: ByteArray,
    ): Pair<UUID, Boolean> {
        with(session) {
            val c = circuit ?: throw java.io.IOException("Not connected to simulator.")
            val uploaded = udpAssetUploader.upload(
                assetType = item.assetType,
                payload = payload,
                secureSessionId = secureSessionId,
            )
            val updatedItem = item.copy(assetId = uploaded.assetId).withRecomputedCrc32()
            val callbackId = nextInventoryCallbackId()
            val replyDeferred = CompletableDeferred<InventoryItem>()
            val pending = PendingInventoryUpdate(
                callbackId = callbackId,
                transactionId = uploaded.transactionId,
                itemId = updatedItem.id,
                expectedAssetId = uploaded.assetId,
                deferred = replyDeferred,
            )
            registerPendingInventoryUpdate(pending)
            recordLocalInventoryTransaction(uploaded.transactionId)
            recordLocalInventoryIds(item.id)
            c.send(
                Messages.updateInventoryItem(
                    agentId = agentId,
                    sessionId = sessionId,
                    transactionId = uploaded.transactionId,
                    callbackId = callbackId,
                    item = updatedItem,
                ),
            )
            var confirmed: InventoryItem? = null
            try {
                val confirmTimeoutMs = minOf(udpInventoryUpdateTimeoutMs, inventoryUpdateConfirmTimeoutMs)
                confirmed = withTimeoutOrNull(confirmTimeoutMs) { replyDeferred.await() }
                if (confirmed == null && hasItemFetchCapability()) {
                    val refetched = fetchInventoryItems(listOf(item.id), forceRefresh = true)
                        .firstOrNull { it.id == item.id }
                        ?: _inventory.value.findItem(item.id)
                    confirmed = refetched?.takeIf { it.assetId == uploaded.assetId }
                }
                if (confirmed == null && updatedItem.parentId != Messages.NULL_UUID) {
                    for (attempt in 0 until udpInventoryFallbackPollAttempts) {
                        if (replyDeferred.isCompleted) {
                            confirmed = try {
                                replyDeferred.await()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (confirmed != null) break
                        }
                        delay(if (attempt == 0) udpInventoryFallbackPollDelayMs else (udpInventoryFallbackPollDelayMs * 4L / 3L).coerceAtLeast(1L))
                        if (replyDeferred.isCompleted) {
                            confirmed = try {
                                replyDeferred.await()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                            if (confirmed != null) break
                        }
                        try {
                            fetchInventoryFolder(updatedItem.parentId, force = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Retry on the next polling attempt.
                        }
                        val fetched = _inventory.value.findItem(updatedItem.id)
                        if (fetched != null && fetched.assetId == uploaded.assetId) {
                            confirmed = fetched
                            break
                        }
                    }
                }
            } finally {
                pendingInventoryUpdates.remove(pending)
            }
            val finalConfirmed = confirmed?.takeUnless { it.id == Messages.NULL_UUID }
                ?: throw java.io.IOException(
                    "Simulator did not confirm inventory update for \"${item.name}\". Try again or use Save As Copy.",
                )
            val confirmedAssetId = finalConfirmed.assetId?.takeUnless { it == Messages.NULL_UUID } ?: uploaded.assetId
            if (confirmedAssetId != uploaded.assetId) {
                throw java.io.IOException(
                    "Simulator rejected inventory update for \"${item.name}\". Use Save as New or Save As Copy.",
                )
            }
            return confirmedAssetId to true
        }
    }

    fun applyLocalVisualParams(visualParams: ByteArray) {
        with(session) {
            val myId = selfId ?: return
            val prev = scene.avatarAppearance(myId)
            scene.applyAvatarAppearance(
                avatarId = myId,
                textureEntryBytes = ByteArray(0),
                visualParams = visualParams.copyOf(),
                appearanceVersion = prev?.appearanceVersion ?: 1,
                cofVersion = prev?.cofVersion ?: 0,
                hoverHeight = prev?.hoverHeight ?: Vec3.ZERO,
                authoritative = false,
            )
        }
    }

    /**
     * Derive grid-sync visual parameters by applying only [savedWearable] onto the persisted
     * parameter baseline in [scene], commit that result as the new persisted baseline, and update
     * only [savedWearable]'s bytes in the live preview array so other dirty slots remain visible
     * locally without leaking to the simulator.
     *
     * For multi-layer stackable wearables ([WearableType.allowsMultipleLayers]), when [savedItemId]
     * does not match the outermost worn layer with a non-null `assetId` (such as an inner stacked
     * clothing layer or a layer concurrently detached before commit), leaves [scene] untouched and
     * returns `null` so non-SSA bakes defer to bottom-to-top stack recomputation in
     * [performLegacyBake].
     */
    private fun commitSavedWearableVisualParams(
        savedWearable: LLWearable,
        savedItemId: UUID? = null,
    ): ByteArray? {
        with(session) {
            val wearableType = savedWearable.wearableType
            if (wearableType != null && wearableType.allowsMultipleLayers && savedItemId != null) {
                val outermostLayer = wornWearables.value[wearableType]
                    .orEmpty()
                    .lastOrNull { it.assetId != Messages.NULL_UUID }
                if (outermostLayer?.itemId != savedItemId) {
                    return null
                }
            }
            val myId = selfId
            val prev = scene.avatarAppearance(myId)
            val persistedBase = prev?.persistedVisualParams?.takeIf { it.isNotEmpty() }
                ?: VisualParams.defaultParams()
            val persistedNext = savedWearable.applyToVisualParams(persistedBase)
            if (myId != null) {
                val previewBase = prev?.visualParams?.takeIf { it.isNotEmpty() } ?: persistedBase
                val previewNext = savedWearable.applyToVisualParams(previewBase)
                scene.commitPersistedVisualParams(
                    avatarId = myId,
                    persistedVisualParams = persistedNext,
                    previewVisualParams = previewNext,
                )
            }
            return persistedNext
        }
    }

    /**
     * Save edited [visualParams] as a brand-new `AT_BODYPART` (`WearableType.SHAPE`) item in the
     * Body Parts folder via UDP `CreateInventoryItem`, upload its `LLWearable` v22 payload and
     * await `UpdateInventoryItem` confirmation, replace its Current Outfit Folder link via
     * `syncCofAddItems`, equip it via `AgentIsNowWearing`, and sync appearance to the grid.
     */
    suspend fun saveWornShapeAs(
        name: String,
        visualParams: ByteArray,
        description: String = "",
    ): ShapeSaveResult = with(session) {
        runSessionAppearanceSave { markTerminalState ->
            requireConnected()
            checkRlvaShapePermission()?.let { msg ->
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaShapeRestricted))
                return@runSessionAppearanceSave ShapeSaveResult.BlockedByRlva(msg)
            }
            val cleanName = name.trim().ifBlank { "Custom Shape" }.take(63)
            val cleanDesc = description.trim().take(127)
            val targetFolder = bodyPartsFolderId()
                ?: _inventory.value.rootId
                ?: return@runSessionAppearanceSave ShapeSaveResult.Error("Body Parts inventory folder is not available yet.")

            var persisted = false
            try {
                val wornShape = wornWearables.value[WearableType.SHAPE]?.lastOrNull()
                val previousShapeId = wornShape?.itemId
                val existingAssetId = wornShape?.assetId?.takeUnless { it == Messages.NULL_UUID }
                    ?: wornShapeItem()?.assetId?.takeUnless { it == Messages.NULL_UUID }
                    ?: Messages.NULL_UUID
                val existingAsset = if (existingAssetId != Messages.NULL_UUID) {
                    fetchWearableAsset(existingAssetId, WearableType.SHAPE)
                } else {
                    null
                }
                val baseAsset = LLWearable(
                    name = cleanName,
                    description = cleanDesc,
                    permissions = newCopyWearablePermissions(),
                    saleInfo = WearableSaleInfo(),
                    typeCode = WearableType.SHAPE.code,
                    parameters = existingAsset?.parameters.orEmpty(),
                    textures = existingAsset?.textures.orEmpty(),
                )
                val updatedAsset = baseAsset.withVisualParams(visualParams)
                _appearanceSyncState.value = AppearanceSyncState.Uploading(
                    AppearanceUploadStage.SavingNewShape,
                )
                val (savedItem, newAssetId, _) = persistWearableCopyViaUdp(
                    wearableType = WearableType.SHAPE,
                    wearableTypeCode = WearableType.SHAPE.code,
                    isBodyPart = true,
                    wearable = updatedAsset,
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolder,
                    nextOwnerMask = WearablePermissions.PERM_DEFAULT_NEXT_OWNER,
                )
                persisted = true

                val replacedIds = previousShapeId?.takeIf { it != savedItem.id }?.let { setOf(it) } ?: emptySet()
                syncWearableCofLinks(savedItem, replacedIds)

                val _ = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current ->
                    val updatedWearables = LinkedHashMap(current)
                    updatedWearables[WearableType.SHAPE] = listOf(
                        WornWearable(
                            wearableType = WearableType.SHAPE,
                            itemId = savedItem.id,
                            assetId = newAssetId,
                            name = savedItem.name,
                        ),
                    )
                    updatedWearables
                }
                val persistedVisualParams = commitSavedWearableVisualParams(updatedAsset)
                syncWearableAppearanceToGrid(
                    visualParams = persistedVisualParams,
                    successOutcome = AppearanceSyncSuccessReason.SavedAndEquippedNewShape(cleanName),
                    editedWearableType = WearableType.SHAPE,
                    parsedWearablesSeed = mapOf(newAssetId to updatedAsset),
                )
                markTerminalState()
                val syncState = _appearanceSyncState.value
                if (syncState is AppearanceSyncState.Succeeded ||
                    (syncState is AppearanceSyncState.Failed && syncState.persisted)
                ) {
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                }
                if (syncState is AppearanceSyncState.Succeeded) {
                    system("Saved and equipped new shape \"$cleanName\"")
                    ShapeSaveResult.Success(item = savedItem, assetId = newAssetId, usedUdpFallback = true)
                } else {
                    val msg = (syncState as? AppearanceSyncState.Failed)?.failureReason?.diagnosticDetail
                        ?: "Shape uploaded, but the grid bake failed."
                    ShapeSaveResult.Error(msg)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val detail = e.message?.takeIf { it.isNotBlank() }
                val msg = detail ?: "Failed to save new body shape"
                if (persisted) {
                    clearDirtyAppearanceSlot(WearableType.SHAPE)
                }
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveShapeFailed(isNewShape = true, detail = detail),
                    retryable = true,
                    persisted = persisted,
                )
                markTerminalState()
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.SaveShapeFailed(isNewShape = true, detail = detail)))
                ShapeSaveResult.Error(msg)
            }
        }
    }

    /**
     * Fetch and parse an `LLWearable` version 22 asset via [assetDiskCache], the region's
     * `ViewerAsset` capability (`?bodypart_id=<assetId>` for body parts or `?clothing_id=<assetId>`
     * for clothing), or UDP `TransferRequest` fallback when `ViewerAsset` is absent or fails.
     */
    suspend fun fetchWearableAsset(assetId: UUID, wearableType: WearableType): LLWearable {
        with(session) {
            requireConnected()
            if (assetId == Messages.NULL_UUID) {
                throw java.io.IOException("This ${wearableType.label.lowercase()} wearable has no readable asset ID.")
            }
            val cap = _capabilities.value["ViewerAsset"]?.takeIf { it.isNotBlank() }
            return when (
                val outcome = fetchWearableAssetInternal(
                    assetId = assetId,
                    wearableType = wearableType,
                    viewerAssetCap = cap,
                    httpTimeoutMs = 25_000,
                )
            ) {
                is WearableAssetFetchOutcome.Success -> outcome.wearable

                is WearableAssetFetchOutcome.Failure -> {
                    val httpContext = outcome.httpDetail?.let { "ViewerAsset $it" }
                        ?: "ViewerAsset capability unavailable"
                    throw java.io.IOException(
                        "Could not download ${wearableType.label.lowercase()} wearable ($httpContext; ${outcome.udpDetail}).",
                        outcome.cause,
                    )
                }
            }
        }
    }

    /**
     * Fetch the currently worn wearable asset for [wearableType] (or a specific stacked layer
     * identified by [itemId]), hydrating its inventory metadata on demand, or null if nothing
     * matching is worn in that slot.
     */
    suspend fun fetchWornWearable(wearableType: WearableType, itemId: UUID? = null): LLWearable? {
        with(session) {
            val worn = resolveWornWearable(wearableType, itemId) ?: return null
            val item = resolveAuthoritativeWornItem(wearableType, itemId)
            val assetId = worn.assetId.takeUnless { it == Messages.NULL_UUID } ?: item?.assetId
            if (assetId == null || assetId == Messages.NULL_UUID) return null
            return fetchWearableAsset(assetId, wearableType)
        }
    }

    /**
     * True when the worn wearable in [wearableType] (or specific [itemId] layer) is loaded in
     * inventory and has owner modify permission (`PERM_MODIFY`). Fails closed when inventory
     * metadata has not been loaded yet.
     */
    fun canModifyWearable(wearableType: WearableType, itemId: UUID? = null): Boolean {
        with(session) {
            val item = findLoadedWornItem(wearableType, itemId) ?: return false
            return item.canModify
        }
    }

    /**
     * True when the worn wearable in [wearableType] (or specific [itemId] layer) can be updated
     * in place: the session is connected, a matching wearable is worn in that slot, the resident
     * has modify permission, and RLVa rules allow modifying that wearable slot.
     */
    fun canSaveWearableInPlace(wearableType: WearableType, itemId: UUID? = null): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit == null) return false
            if (resolveWornWearable(wearableType, itemId) == null) return false
            if (!canModifyWearable(wearableType, itemId)) return false
            val layerName = wearableType.rlvaName
            return rlva.canModifyOutfit() && rlva.canAddOutfit(layerName) && rlva.canRemoveOutfit(layerName)
        }
    }

    /**
     * Save an edited [LLWearable] in place via standard UDP `AssetUploadRequest` (+ outbound Xfer
     * for payloads >1000 bytes) and `UpdateInventoryItem`, preserving existing `My Outfits` links
     * and any untouched sibling layers in multi-layer slots.
     * Updates disk cache, `_inventory`, [wornWearablesStore], transmits `AgentIsNowWearing`, and sends
     * `AgentSetAppearance` (or triggers an SSA rebake) to update avatar appearance.
     */
    suspend fun saveWearableInPlace(
        wearableType: WearableType,
        wearable: LLWearable,
        visualParams: ByteArray? = null,
        itemId: UUID? = null,
    ): UUID = with(session) {
        runSessionAppearanceSave { markTerminalState ->
            requireConnected()
            val worn = resolveWornWearable(wearableType, itemId)
                ?: throw java.io.IOException("No ${wearableType.label.lowercase()} wearable is currently worn.")
            val saveAction = if (wearableType == WearableType.SHAPE) "Save as New or Save As Copy" else "Save As Copy"
            val invItem = resolveAuthoritativeWornItem(wearableType, itemId)
                ?: throw IllegalStateException(
                    "Could not load worn ${wearableType.label.lowercase()} inventory metadata. Use $saveAction or retry after loading its folder.",
                )
            if (!invItem.canModify || !wearable.permissions.isModifiable) {
                throw IllegalStateException("\"${invItem.name}\" is no-modify. Use $saveAction instead.")
            }
            val layerName = wearableType.rlvaName
            if (!rlva.canModifyOutfit() || !rlva.canAddOutfit(layerName) || !rlva.canRemoveOutfit(layerName)) {
                val msg = "Outfit changes are restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                throw IllegalStateException(msg)
            }

            val targetItemId = invItem.id
            val preparedWearable = wearable.copy(typeCode = wearableType.code)
            val payload = preparedWearable.serializeBytes()
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            _appearanceSyncState.value = AppearanceSyncState.Uploading(
                AppearanceUploadStage.UploadingWearable(wearableType),
            )
            val newAssetId = try {
                val (_, uploadedAssetId) = persistWearableInPlaceViaUdp(
                    wearableType = wearableType,
                    item = invItem,
                    payload = payload,
                )
                uploadedAssetId
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = false,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    ),
                    retryable = true,
                )
                throw e
            }

            val updatedWorn = worn.copy(
                itemId = targetItemId,
                assetId = newAssetId,
                name = wearable.name.ifBlank { worn.name.ifBlank { wearableType.label } },
            )
            val _ = commitWearableUpdateAndTransmit(
                invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
            ) { current ->
                val updatedWearables = LinkedHashMap(current)
                val latestLayers = updatedWearables[wearableType].orEmpty()
                updatedWearables[wearableType] = if (latestLayers.any { it.itemId == worn.itemId }) {
                    latestLayers.map { if (it.itemId == worn.itemId) updatedWorn else it }
                } else if (!wearableType.allowsMultipleLayers) {
                    listOf(updatedWorn)
                } else {
                    latestLayers + updatedWorn
                }
                updatedWearables
            }

            val effectiveVisualParams = commitSavedWearableVisualParams(
                savedWearable = preparedWearable,
                savedItemId = targetItemId,
            )
            syncWearableAppearanceToGrid(
                visualParams = effectiveVisualParams,
                successOutcome = AppearanceSyncSuccessReason.SavedWearable(wearableType, updatedWorn.name),
                editedWearableType = wearableType,
                parsedWearablesSeed = mapOf(newAssetId to preparedWearable),
            )
            markTerminalState()
            val syncState = _appearanceSyncState.value
            if (syncState is AppearanceSyncState.Succeeded ||
                (syncState is AppearanceSyncState.Failed && syncState.persisted)
            ) {
                val savedItemIds = if (wearableType.allowsMultipleLayers) {
                    setOfNotNull(itemId, worn.itemId, targetItemId)
                } else {
                    emptySet()
                }
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            }
            system("Saved ${wearableType.label.lowercase()} \"${updatedWorn.name}\"")
            newAssetId
        }
    }

    /**
     * Upload an edited [LLWearable] as a brand-new inventory item in Body Parts or Clothing via
     * UDP `CreateInventoryItem` + `AssetUploadRequest` + acknowledged `UpdateInventoryItem`, swap
     * only the targeted layer's Current Outfit Folder link, wear the new item in that layer's stack
     * position, and trigger a server-side rebake while leaving the original wearable item and
     * sibling layers untouched.
     *
     * Enforces RLVa `@addoutfit` / `@remoutfit` restrictions before uploading or swapping.
     */
    suspend fun saveWearableAsCopy(
        wearableType: WearableType,
        wearable: LLWearable,
        newName: String,
        visualParams: ByteArray? = null,
        targetFolderId: UUID? = null,
        nextOwnerMask: Int = 581632,
        itemId: UUID? = null,
    ): WornWearable = with(session) {
        runSessionAppearanceSave { markTerminalState ->
            requireConnected()
            val layerName = wearableType.rlvaName
            val existingInSlot = resolveWornWearable(wearableType, itemId)
            if (!rlva.canAddOutfit(layerName) || (existingInSlot != null && !rlva.canRemoveOutfit(layerName))) {
                val msg = "Outfit changes are restricted by RLVa"
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaOutfitRestricted))
                throw IllegalStateException(msg)
            }

            val cleanName = newName.trim().ifBlank { "${wearable.name.ifBlank { wearableType.label }} (Copy)" }.take(63)
            val cleanDesc = wearable.description.ifBlank { "Saved from Linkpoint" }.take(127)
            appearanceBakeCoordinator.cancelPendingBackgroundBake()
            _appearanceSyncState.value = AppearanceSyncState.Uploading(
                AppearanceUploadStage.SavingNewWearable(wearableType),
            )
            val (newItem, uploadedAssetId, prepared) = try {
                persistWearableCopyViaUdp(
                    wearableType = wearableType,
                    wearableTypeCode = wearableType.code,
                    isBodyPart = wearableType.isBodyPart,
                    wearable = wearable,
                    name = cleanName,
                    description = cleanDesc,
                    targetFolderId = targetFolderId,
                    nextOwnerMask = nextOwnerMask.toLong() and 0xFFFFFFFFL,
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = true,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    ),
                    retryable = true,
                )
                throw e
            }

            val newWorn = WornWearable(
                wearableType = wearableType,
                itemId = newItem.id,
                assetId = uploadedAssetId,
                name = cleanName,
            )
            val preSyncWearables = WearableLayerOrderPlanner.planReplacement(
                currentWearables = wornWearables.value,
                slot = wearableType,
                newWorn = newWorn,
                replacedItemId = existingInSlot?.itemId,
            )
            val preSyncLayerPlan = WearableLayerOrderPlanner.plan(preSyncWearables)
            val preSyncSlotOrder = preSyncLayerPlan.orderedTargetIdsBySlot[wearableType]
            val replacedIds = existingInSlot?.itemId?.takeIf { it != newItem.id }?.let { setOf(it) } ?: emptySet()
            val mutationToken = if (wearableType.allowsMultipleLayers) Any() else null
            if (mutationToken != null) {
                val _ = pendingLayerOrderMutations.add(mutationToken)
            }
            try {
                syncWearableCofLinks(
                    newItem = newItem,
                    replacedIds = replacedIds,
                    wearableOrderDescriptions = preSyncLayerPlan.descriptionsByTargetId,
                    slotOrderToNormalize = wearableType.takeIf { it.allowsMultipleLayers }?.let { slot ->
                        preSyncSlotOrder?.let { slot to it }
                    },
                )
                val updatedWearables = commitWearableUpdateAndTransmit(
                    invalidationPolicy = WornWearablesStore.DirtyAppearanceInvalidationPolicy.Preserve,
                ) { current ->
                    WearableLayerOrderPlanner.planReplacement(
                        currentWearables = current,
                        slot = wearableType,
                        newWorn = newWorn,
                        replacedItemId = existingInSlot?.itemId,
                    )
                }
                if (wearableType.allowsMultipleLayers) {
                    val postSyncSlotOrder = WearableLayerOrderPlanner.plan(updatedWearables).orderedTargetIdsBySlot[wearableType]
                    if (postSyncSlotOrder != null && postSyncSlotOrder != preSyncSlotOrder) {
                        val _ = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {
                            cofCoordinator.syncWearableLayerOrder(wearableType, postSyncSlotOrder)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                markTerminalState()
                _appearanceSyncState.value = AppearanceSyncState.Failed(
                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                        isCopy = true,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    ),
                    retryable = true,
                )
                throw e
            } finally {
                if (mutationToken != null) {
                    releaseWearableLayerOrderMutation(mutationToken)
                }
            }

            val effectiveVisualParams = commitSavedWearableVisualParams(
                savedWearable = prepared,
                savedItemId = newItem.id,
            )
            syncWearableAppearanceToGrid(
                visualParams = effectiveVisualParams,
                successOutcome = AppearanceSyncSuccessReason.SavedWearableCopyBaked(cleanName),
                editedWearableType = wearableType,
                parsedWearablesSeed = mapOf(uploadedAssetId to prepared),
            )
            markTerminalState()
            val syncState = _appearanceSyncState.value
            if (syncState is AppearanceSyncState.Succeeded ||
                (syncState is AppearanceSyncState.Failed && syncState.persisted)
            ) {
                val savedItemIds = if (wearableType.allowsMultipleLayers) {
                    setOfNotNull(itemId, existingInSlot?.itemId, newItem.id)
                } else {
                    emptySet()
                }
                clearDirtyAppearanceSlot(wearableType, itemIds = savedItemIds)
            }
            system("Saved copy \"$cleanName\" and equipped it")
            newWorn
        }
    }

    /**
     * Immediately apply a quick hover-height adjustment (in meters, clamped to [-2.00, +2.00])
     * to the local avatar in the scene and optionally sync it to the grid:
     * - When the `AgentPreferences` capability is advertised, posts `hover_height` via HTTP LLSD
     *   without mutating `VisualParam` bytes or sending `AgentSetAppearance` (matching
     *   `LLVOAvatarSelf::sendHoverHeight`).
     * - When `AgentPreferences` is absent (e.g. legacy OpenSimulator regions), falls back to
     *   sending `AgentSetAppearance` with the trailing `AppearanceHover` block.
     */
    fun setLocalHoverHeight(zMeters: Float, syncToGrid: Boolean = true) {
        with(session) {
            val clamped = clampAvatarHoverZ(zMeters)
            synchronized(hoverOverrideLock) {
                localHoverHeightOverride = clamped
                localHoverHeightOverrideSetAtMs = hoverClockMs()
            }
            val myId = selfId ?: return
            scene.setAvatarHoverHeight(myId, clamped)
            if (!syncToGrid || _state.value != ConnectionState.CONNECTED) return
            val capUrl = _capabilities.value["AgentPreferences"]?.takeIf { it.isNotBlank() }
            if (capUrl == null) {
                hoverPreferencesJob?.cancel()
                hoverPreferencesJob = null
                sendAgentSetAppearance()
                return
            }
            val payload = Llsd.toXml(mapOf("hover_height" to clamped.toDouble())).toByteArray()
            hoverPreferencesJob?.cancel()
            hoverPreferencesJob = scope.launch(Dispatchers.IO) {
                try {
                    http.post(
                        url = capUrl,
                        body = payload,
                        contentType = "application/llsd+xml",
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Best-effort AgentPreferences sync; local scene hover offset remains active.
                }
            }
        }
    }

    /**
     * Best-effort sync of the active viewer language and script-visibility flag to the simulator
     * via the `UpdateAgentLanguage` capability (matching Second Life's `LLAgentLanguage::update`).
     *
     * Quietly no-ops when disconnected, when `UpdateAgentLanguage` is not advertised (e.g. legacy
     * OpenSim regions), or when [language] is blank. Preserves the server-issued capability URL
     * verbatim and never blocks login, teleport, or local language switching.
     */
    fun updateAgentLanguage(language: String, isPublic: Boolean) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val normalizedLanguage = language.trim()
            if (normalizedLanguage.isEmpty()) return
            val generation = capsGeneration.get()
            val capUrl = _capabilities.value["UpdateAgentLanguage"]?.takeIf { it.isNotBlank() } ?: return
            val payload = Llsd.toXml(
                mapOf(
                    "language" to normalizedLanguage,
                    "language_is_public" to isPublic,
                ),
            ).toByteArray()
            synchronized(agentLanguageLock) {
                if (_state.value != ConnectionState.CONNECTED || capsGeneration.get() != generation) return
                agentLanguagePending = ViewerSession.AgentLanguageRequest(generation, capUrl, payload)
                if (agentLanguageJob != null) return
                // One in-flight POST and one latest pending choice. Cancelling a transmitted
                // public=true cannot retract it; wait for the response before sending false.
                val worker = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    val self = currentCoroutineContext()[Job]
                    try {
                        while (true) {
                            val next = synchronized(agentLanguageLock) {
                                if (agentLanguageJob !== self) return@launch
                                val request = agentLanguagePending
                                agentLanguagePending = null
                                if (request == null) agentLanguageJob = null
                                request
                            } ?: break
                            if (_state.value != ConnectionState.CONNECTED ||
                                capsGeneration.get() != next.generation ||
                                _capabilities.value["UpdateAgentLanguage"] != next.capUrl
                            ) continue
                            try {
                                val _ = http.post(
                                    url = next.capUrl,
                                    body = next.payload,
                                    contentType = "application/llsd+xml",
                                    headers = mapOf("Accept" to "application/llsd+xml"),
                                    timeoutMs = 15_000,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Best effort; a newer pending choice still gets its chance to sync.
                            }
                        }
                    } finally {
                        synchronized(agentLanguageLock) {
                            if (agentLanguageJob === self) agentLanguageJob = null
                        }
                    }
                }
                agentLanguageJob = worker
                val _ = worker.start()
            }
        }
    }

    /**
     * Update the resident's server-synced account maturity preference (`access_prefs.max`)
     * via `UpdateAgentInformation`, falling back to `AgentPreferences` when absent or rejected.
     *
     * Never submits a rating above `agent_access_max`, always applies the server-confirmed
     * `access_prefs.max` value on HTTP 2xx, and rolls back with a user-facing error on failure.
     */
    suspend fun updateAccountMaturity(target: MaturityRating): Result<MaturityRating> = with(session) {
        maturityUpdateMutex.withLock {
            val previous = _accountMaturity.value
            if (_state.value != ConnectionState.CONNECTED) {
                val msg = "Connect to a grid before changing account maturity."
                _accountMaturity.value = previous.copy(
                    updating = false,
                    lastError = msg,
                    lastErrorReason = AccountMaturityError.Disconnected,
                )
                return@withLock Result.failure(IllegalStateException(msg))
            }
            val maxAllowed = previous.maxAllowed
            if (maxAllowed == null) {
                val msg = "This grid does not report an account maturity limit."
                _accountMaturity.value = previous.copy(
                    updating = false,
                    lastError = msg,
                    lastErrorReason = AccountMaturityError.MissingGridLimit,
                )
                return@withLock Result.failure(IllegalStateException(msg))
            }
            if (target.level > maxAllowed.level) {
                val msg = "Requested rating (${target.label}) exceeds account eligibility (${maxAllowed.label})."
                _accountMaturity.value = previous.copy(
                    updating = false,
                    lastError = msg,
                    lastErrorReason = AccountMaturityError.ExceedsEligibility(
                        requested = target,
                        maxAllowed = maxAllowed,
                    ),
                )
                return@withLock Result.failure(IllegalArgumentException(msg))
            }
            val primaryUrl = _capabilities.value["UpdateAgentInformation"]?.takeIf { it.isNotBlank() }
            val fallbackUrl = _capabilities.value["AgentPreferences"]?.takeIf { it.isNotBlank() }
            val endpoints = listOfNotNull(primaryUrl, fallbackUrl).distinct()
            if (endpoints.isEmpty()) {
                val msg = "This grid does not advertise maturity preference updates."
                _accountMaturity.value = previous.copy(
                    updating = false,
                    lastError = msg,
                    lastErrorReason = AccountMaturityError.UnsupportedCapabilities,
                )
                return@withLock Result.failure(IllegalStateException(msg))
            }

            _accountMaturity.value = previous.copy(updating = true, lastError = null, lastErrorReason = null)
            val payload = Llsd.toXml(
                mapOf("access_prefs" to mapOf("max" to target.code)),
            ).toByteArray(Charsets.UTF_8)

            var lastFailureMessage = "Failed to update account maturity."
            var lastFailureReason: AccountMaturityError = AccountMaturityError.UpdateFailed()
            for (endpoint in endpoints) {
                try {
                    val resp = withContext(Dispatchers.IO) {
                        http.post(
                            url = endpoint,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                        )
                    }
                    if (resp.ok) {
                        val responseMap = runCatching {
                            Llsd.parseXml(resp.body.toString(Charsets.UTF_8)).asLlsdMap()
                        }.getOrNull()
                        val accessPrefs = responseMap?.get("access_prefs")?.asLlsdMap()
                        val confirmedRaw = accessPrefs?.get("max")?.toString()
                            ?: responseMap?.get("max")?.toString()
                        val parsedConfirmed = MaturityRating.fromWire(confirmedRaw) ?: target
                        val confirmed = if (parsedConfirmed.level > maxAllowed.level) maxAllowed else parsedConfirmed
                        _accountMaturity.value = previous.copy(
                            current = confirmed,
                            maxAllowed = maxAllowed,
                            serverBacked = true,
                            canUpdate = true,
                            updating = false,
                            lastError = null,
                            lastErrorReason = null,
                            lastConfirmedAtMs = clock(),
                        )
                        return@withLock Result.success(confirmed)
                    }
                    lastFailureMessage = "Maturity update rejected (HTTP ${resp.status})."
                    lastFailureReason = AccountMaturityError.HttpRejected(resp.status)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    _accountMaturity.value = previous.copy(updating = false)
                    throw e
                } catch (e: Exception) {
                    val detail = e.message?.trim()?.takeIf { it.isNotEmpty() }
                    lastFailureMessage = detail ?: "Failed to update account maturity."
                    lastFailureReason = AccountMaturityError.UpdateFailed(detail = detail)
                }
            }

            _accountMaturity.value = previous.copy(
                updating = false,
                lastError = lastFailureMessage,
                lastErrorReason = lastFailureReason,
            )
            Result.failure(java.io.IOException(lastFailureMessage))
        }
    }

    /** Start or stop one or more avatar animations via `AgentAnimation` (used by client-side AO & presence). */
    fun sendAnimations(updates: List<Pair<UUID, Boolean>>) {
        with(session) {
            if (updates.isEmpty() || tearingDown || _state.value != ConnectionState.CONNECTED) return
            val identity = snapshotSessionIdentity() ?: return
            val root = circuit ?: return
            root.send(Messages.agentAnimations(identity.agentId, identity.sessionId, updates))
        }
    }

    /**
     * Broadcast a 3D sound trigger (`SoundTrigger`, High 29) at the resident's current position
     * and region handle, matching [executeGestureSteps]. Returns `true` if the packet was sent.
     */
    fun playSoundInWorld(soundId: UUID, gain: Float = 1.0f): Boolean {
        with(session) {
            if (soundId == Messages.NULL_UUID || _state.value != ConnectionState.CONNECTED) return false
            val c = circuit ?: return false
            val here = _agentPosition.value ?: Vec3(128f, 128f, 30f)
            val regionHandle = _region.value?.handle ?: 0L
            val clampedGain = if (gain.isFinite()) gain.coerceIn(0f, 1f) else 1.0f
            c.send(Messages.soundTrigger(soundId, agentId, agentId, Messages.NULL_UUID, regionHandle, here, clampedGain))
            return true
        }
    }

    /** Update resident presence (`ONLINE`, `AWAY`, `BUSY`) and sync `AgentControl.AWAY` + SL built-in animations. */
    fun setPresence(status: PresenceStatus) {
        with(session) {
            synchronized(presenceInactivityLock) {
                presenceInactivityTracker.onManualStatusSelected(status, monotonicClock())
                _autoAwayActive.value = false
            }
            val prev = _presenceConfig.value.status
            if (prev == status) {
                syncPresenceInactivityMonitor()
                return
            }
            applyPresenceStatusTransition(status)
            syncPresenceInactivityMonitor()
        }
    }

    /**
     * Applies an automatic presence status transition driven by Android OS Do Not Disturb sync
     * without treating it as a manual override.
     */
    fun setPresenceFromOsDnd(status: PresenceStatus) {
        with(session) {
            synchronized(presenceInactivityLock) {
                presenceInactivityTracker.onManualStatusSelected(status, monotonicClock())
                _autoAwayActive.value = false
            }
            val prev = _presenceConfig.value.status
            if (prev == status) {
                syncPresenceInactivityMonitor()
                return
            }
            val reason = when (status) {
                PresenceStatus.BUSY -> PresenceTransitionReason.AUTO_BUSY_OS_DND
                PresenceStatus.ONLINE -> PresenceTransitionReason.AUTO_RESTORE_ONLINE
                PresenceStatus.AWAY -> PresenceTransitionReason.AUTO_AWAY_BACKGROUND
            }
            applyPresenceStatusTransition(status, reason = reason)
            syncPresenceInactivityMonitor(resetActivityClock = status == PresenceStatus.ONLINE)
        }
    }

    /** Update persisted Away/Busy/auto-away and granular auto-response settings. */
    fun updatePresenceConfig(config: PresenceConfig) {
        with(session) {
            val prevStatus = _presenceConfig.value.status
            if (prevStatus != config.status) {
                synchronized(presenceInactivityLock) {
                    presenceInactivityTracker.onManualStatusSelected(config.status, monotonicClock())
                    _autoAwayActive.value = false
                }
            }
            _presenceConfig.value = config
            if (prevStatus != config.status) {
                syncEffectiveDoNotDisturb()
                if (config.status == PresenceStatus.ONLINE) {
                    presenceAutoReplyPolicy.clearHistory()
                }
            }
            if (prevStatus != config.status && _state.value == ConnectionState.CONNECTED) {
                val anims = ArrayList<Pair<UUID, Boolean>>(2)
                if (prevStatus == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to false)
                if (prevStatus == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to false)
                if (config.status == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to true)
                if (config.status == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to true)
                if (anims.isNotEmpty()) sendAnimations(anims)
                sendAgentUpdate()
            }
            if (prevStatus == config.status) {
                evaluateBackgroundAutoAwayIfConnected()
            }
            syncPresenceInactivityMonitor()
        }
    }

    fun evaluateBackgroundAutoAwayIfConnected() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || _inForeground.value) return
            val bgAway = synchronized(presenceInactivityLock) {
                presenceInactivityTracker.setForeground(false)
                val triggered = presenceInactivityTracker.evaluateBackgroundAutoAway(
                    config = _presenceConfig.value,
                    currentStatus = _presenceConfig.value.status,
                    nowMs = monotonicClock(),
                )
                _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                triggered
            }
            if (bgAway != null) {
                applyPresenceStatusTransition(
                    status = bgAway,
                    reason = PresenceTransitionReason.AUTO_AWAY_BACKGROUND,
                )
            }
        }
    }

    /**
     * Records active resident input (chat, IM, avatar movement, or foreground UI interaction).
     * Automatically clears automatic Away back to [PresenceStatus.ONLINE] while leaving manual Away
     * and manual Busy untouched.
     */
    fun recordUserActivity() {
        with(session) {
            val restoredStatus = synchronized(presenceInactivityLock) {
                val status = presenceInactivityTracker.recordActivity(
                    nowMs = monotonicClock(),
                    currentStatus = _presenceConfig.value.status,
                )
                _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                status
            }
            if (restoredStatus != null) {
                applyPresenceStatusTransition(
                    status = restoredStatus,
                    reason = PresenceTransitionReason.AUTO_RESTORE_ONLINE,
                )
                syncPresenceInactivityMonitor()
            }
        }
    }

    fun checkPresenceInactivityNow(): Boolean {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return false
            val config = _presenceConfig.value
            val nextStatus = synchronized(presenceInactivityLock) {
                val triggered = presenceInactivityTracker.evaluateTimeout(config, config.status, monotonicClock())
                _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                triggered
            } ?: return false
            applyPresenceStatusTransition(
                status = nextStatus,
                reason = PresenceTransitionReason.AUTO_AWAY_INACTIVITY,
            )
            syncPresenceInactivityMonitor()
            return true
        }
    }

    fun applyPresenceStatusTransition(
        status: PresenceStatus,
        reason: PresenceTransitionReason = PresenceTransitionReason.MANUAL,
    ) {
        with(session) {
            val prev = _presenceConfig.value.status
            if (prev == status) return
            _presenceConfig.update { it.copy(status = status) }
            syncEffectiveDoNotDisturb()
            if (status == PresenceStatus.ONLINE) {
                presenceAutoReplyPolicy.clearHistory()
            }
            if (_state.value == ConnectionState.CONNECTED) {
                val anims = ArrayList<Pair<UUID, Boolean>>(2)
                if (prev == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to false)
                if (prev == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to false)
                if (status == PresenceStatus.AWAY) anims += (PresenceStatus.AWAY_ANIM_ID to true)
                if (status == PresenceStatus.BUSY) anims += (PresenceStatus.BUSY_ANIM_ID to true)
                if (anims.isNotEmpty()) sendAnimations(anims)
                sendAgentUpdate()
            }
            system(presenceNoticeFormatter.formatStatusTransition(status, reason))
        }
    }

    fun syncPresenceInactivityMonitor(resetActivityClock: Boolean = false) {
        with(session) {
            synchronized(presenceInactivityLock) {
                if (resetActivityClock && !presenceInactivityTracker.autoAwayActive) {
                    presenceInactivityTracker.reset(monotonicClock())
                }
                val config = _presenceConfig.value
                val shouldMonitor = _state.value == ConnectionState.CONNECTED &&
                    config.status == PresenceStatus.ONLINE &&
                    config.normalizedAutoAwayTimeoutSeconds() > 0
                if (!shouldMonitor) {
                    presenceInactivityJob?.cancel()
                    presenceInactivityJob = null
                    drainPresenceInactivityWake()
                    return
                }
                if (presenceInactivityJob?.isActive != true) {
                    drainPresenceInactivityWake()
                    presenceInactivityJob = launchPresenceInactivityMonitor()
                } else {
                    val _ = presenceInactivityWake.trySend(Unit)
                }
            }
        }
    }

    private fun launchPresenceInactivityMonitor(): Job = with(session) {
        scope.launch {
            while (currentCoroutineContext().isActive) {
                if (_state.value != ConnectionState.CONNECTED) return@launch
                val config = _presenceConfig.value
                val now = monotonicClock()
                val (nextStatus, remainingMs) = synchronized(presenceInactivityLock) {
                    val triggered = presenceInactivityTracker.evaluateTimeout(config, config.status, now)
                    if (triggered != null) {
                        _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                        triggered to null
                    } else {
                        null to presenceInactivityTracker.remainingTimeoutMs(config, config.status, now)
                    }
                }
                if (nextStatus != null) {
                    applyPresenceStatusTransition(
                        status = nextStatus,
                        reason = PresenceTransitionReason.AUTO_AWAY_INACTIVITY,
                    )
                    return@launch
                }
                if (remainingMs == null) return@launch
                val _ = withTimeoutOrNull(remainingMs.coerceAtLeast(1L)) {
                    presenceInactivityWake.receive()
                }
                _presenceInactivityMonitorWakeCount.update { it + 1L }
            }
        }
    }

    fun maybeSendPresenceAutoReply(
        m: Incoming.InstantMessage,
        isMuted: Boolean,
        addLocalEcho: Boolean,
    ) {
        with(session) {
            if (m.offline != 0 || m.fromGroup || m.dialog != ImDialog.MESSAGE_FROM_AGENT) return
            if (_state.value != ConnectionState.CONNECTED) return
            val from = m.fromAgentId
            val isFriend = _friends.value.any { it.id == from }
            val isVipFriend = isFriend && from in _vipFriendIds.value
            val decision = presenceAutoReplyPolicy.evaluateReply(
                config = _presenceConfig.value,
                senderId = from,
                selfId = selfId,
                fromGroup = false,
                isStandardAgentIm = true,
                nowMs = clock(),
                isFriend = isFriend,
                isMuted = isMuted,
                isVipFriend = isVipFriend,
            ) ?: return
            circuit?.send(
                Messages.instantMessage(
                    agentId = agentId,
                    sessionId = sessionId,
                    fromName = selfName ?: "",
                    toId = from,
                    text = decision.message,
                    dialog = ImDialog.BUSY_AUTO_RESPONSE,
                    sessionIdForIm = m.sessionId,
                ),
            )
            if (addLocalEcho) {
                val _ = appendLiveChat { id ->
                    ChatEntry(
                        id,
                        ChatKind.IM,
                        from,
                        selfName ?: presenceNoticeFormatter.fallbackSelfSenderName(),
                        presenceNoticeFormatter.formatAutoReplyEcho(decision),
                        1,
                        m.sessionId,
                        true,
                        clock(),
                        peerName = m.fromName.takeIf { it.isNotBlank() },
                    )
                }
            }
        }
    }

    fun replayPresenceAnimationsIfNeeded() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            val animId = when (_presenceConfig.value.status) {
                PresenceStatus.AWAY -> PresenceStatus.AWAY_ANIM_ID
                PresenceStatus.BUSY -> PresenceStatus.BUSY_ANIM_ID
                PresenceStatus.ONLINE -> return
            }
            sendAnimations(listOf(animId to true))
            sendAgentUpdate()
        }
    }

    /** Answer a ScriptQuestion runtime permission prompt (Grant or Deny) and log a nearby-chat audit entry. */
    fun answerScriptPermission(prompt: ScriptPermissionPrompt, grant: Boolean) {
        with(session) {
            requireConnected()
            val answerBits = if (grant) prompt.questions else 0
            circuit!!.send(Messages.scriptAnswerYes(agentId, sessionId, prompt.taskId, prompt.itemId, answerBits))
            if (grant) {
                avatarHealthCoordinator.recordGrantedScriptObject(prompt.taskId)
            }
            _scriptPermissions.update { list -> list - prompt }
            val action = if (grant) "Granted" else "Denied"
            val perms = prompt.permissionLabels.joinToString(", ")
            val obj = prompt.objectName.ifBlank { "Scripted Object" }
            val owner = prompt.objectOwner.ifBlank { "Unknown" }
            val prefix = if (prompt.requiresCaution) "[Script Security Audit] " else "[Script Permissions] "
            system("$prefix$action $perms for $obj (Owner: $owner)")
            resolveNotificationsByReference(
                referenceId = scriptPermissionRefId(prompt),
                status = NotificationStatus.RESOLVED,
                resolutionSummary = action,
            )
        }
    }

    /**
     * Silently dismiss a ScriptQuestion runtime permission prompt locally without sending
     * `ScriptAnswerYes` (works even while disconnected so stale prompts can always be closed).
     */
    fun ignoreScriptPermission(prompt: ScriptPermissionPrompt) {
        with(session) {
            val removed = mutableListOf<ScriptPermissionPrompt>()
            _scriptPermissions.update { list ->
                removed.clear()
                list.filterNot { candidate ->
                    val matches = candidate.taskId == prompt.taskId && candidate.itemId == prompt.itemId
                    if (matches) removed += candidate
                    matches
                }
            }
            val perms = prompt.permissionLabels.joinToString(", ")
            val obj = prompt.objectName.ifBlank { "Scripted Object" }
            val owner = prompt.objectOwner.ifBlank { "Unknown" }
            val prefix = if (prompt.requiresCaution) "[Script Security Audit] " else "[Script Permissions] "
            system("${prefix}Ignored $perms for $obj (Owner: $owner)")
            val refsToResolve = buildSet {
                add(scriptPermissionRefId(prompt))
                for (r in removed) add(scriptPermissionRefId(r))
            }
            for (refId in refsToResolve) {
                resolveNotificationsByReference(
                    referenceId = refId,
                    status = NotificationStatus.DISMISSED,
                    resolutionSummary = "Ignored",
                )
            }
        }
    }

    /**
     * Answer an incoming Second Life Experience permission prompt (`ALLOW`, `IGNORE`, or `BLOCK`).
     *
     * - [ExperiencePermissionDecision.IGNORE] dismisses the prompt locally without a server write.
     * - [ExperiencePermissionDecision.ALLOW] transmits UDP `ScriptAnswerYes` (Low 132) with the
     *   requested permission bitmask so the simulator grants the Experience permission.
     * - [ExperiencePermissionDecision.BLOCK] sends an `ExperiencePreferences` HTTP `PUT` request
     *   blocking the Experience (obeying [endpointPolicy] and [Caps.MAX_CAPABILITY_RESPONSE_BYTES])
     *   and transmits UDP `ScriptAnswerYes` (Low 132) with zero permissions.
     *
     * If the session is not connected or the capability call fails, the prompt remains actionable
     * in [experiencePermissions] and a [Result.failure] is returned so the UI can display an inline
     * error notice.
     */
    suspend fun answerExperiencePermission(
        prompt: ExperiencePermissionPrompt,
        decision: ExperiencePermissionDecision,
    ): Result<Unit> {
        with(session) {
            val expTitle = prompt.displayTitle
            val objLabel = prompt.displayObjectName
            val ownerLabel = prompt.displayOwner
            val refId = experiencePermissionRefId(prompt)

            if (decision == ExperiencePermissionDecision.IGNORE) {
                _experiencePermissions.update { list -> list.filterNot { it.experienceId == prompt.experienceId } }
                val objectSuffix = if (objLabel.isNotBlank()) " (Object: $objLabel)" else ""
                system("[Experience Permissions] Ignored $expTitle$objectSuffix")
                resolveNotificationsByReference(
                    referenceId = refId,
                    status = NotificationStatus.DISMISSED,
                    resolutionSummary = "Ignored",
                )
                return Result.success(Unit)
            }

            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val activeCircuit = circuit
                ?: return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))

            if (decision == ExperiencePermissionDecision.BLOCK) {
                val capUrl = _capabilities.value["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
                    ?: return Result.failure(IllegalStateException("This grid does not advertise ExperiencePreferences."))
                val payload = ExperienceProtocol.encodeExperiencePreferencesPutPayload(
                    prompt.experienceId,
                    AgentExperienceAction.BLOCK,
                ) ?: return Result.failure(IllegalStateException("Failed to encode ExperiencePreferences payload."))

                val response = try {
                    endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.put(
                            url = capUrl,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update Experience permissions."
                    return Result.failure(IllegalStateException(msg, e))
                }

                if (!response.ok) {
                    return Result.failure(
                        HttpStatusException(
                            response.status,
                            "Experience permission update failed (HTTP ${response.status}).",
                        ),
                    )
                }
            }

            val taskId = prompt.taskId ?: prompt.objectId
            val itemId = prompt.itemId
            if (taskId != null && itemId != null) {
                val answerBits = if (decision == ExperiencePermissionDecision.ALLOW) prompt.questions else 0
                activeCircuit.send(Messages.scriptAnswerYes(agentId, sessionId, taskId, itemId, answerBits))
            }

            _experiencePermissions.update { list -> list.filterNot { it.experienceId == prompt.experienceId } }
            val managementAction = when (decision) {
                ExperiencePermissionDecision.ALLOW -> AgentExperienceAction.ALLOW
                ExperiencePermissionDecision.BLOCK -> AgentExperienceAction.BLOCK
                ExperiencePermissionDecision.IGNORE -> null
            }
            if (prompt.summary != null) {
                val _ = experienceSummaryCache.putIfAbsent(prompt.experienceId, prompt.summary)
            }
            if (managementAction != null) {
                applyLocalExperienceDecision(prompt.experienceId, managementAction)
            }
            val action = when (decision) {
                ExperiencePermissionDecision.ALLOW -> "Allowed"
                ExperiencePermissionDecision.BLOCK -> "Blocked"
                ExperiencePermissionDecision.IGNORE -> "Ignored"
            }
            val details = buildList {
                if (objLabel.isNotBlank()) add("Object: $objLabel")
                if (ownerLabel != "—") add("Owner: $ownerLabel")
            }.joinToString(", ")
            val detailSuffix = if (details.isNotEmpty()) " ($details)" else ""
            system("[Experience Permissions] $action $expTitle$detailSuffix")
            resolveNotificationsByReference(
                referenceId = refId,
                status = NotificationStatus.RESOLVED,
                resolutionSummary = action,
            )
            return Result.success(Unit)
        }
    }

    /**
     * Lazily fetches the resident's allowed and blocked Experience UUID lists from
     * `GetExperiences` (falling back to `AgentExperiences` if advertised) and batch-enriches any
     * uncached entries via `GetExperienceInfo`.
     * Does not issue capability requests when [force] is `false` and the list is already loaded,
     * or when the active grid does not advertise `GetExperiences` / `AgentExperiences`.
     */
    suspend fun refreshAgentExperiences(force: Boolean = false): Result<Unit> = with(session) {
        agentExperiencesMutex.withLock {
            val caps = awaitSettledCapabilities(listOf("GetExperiences", "AgentExperiences", "ExperiencePreferences"))
            val current = _agentExperiences.value
            val listCapUrl = caps["GetExperiences"]?.takeIf { it.isNotBlank() }
                ?: caps["AgentExperiences"]?.takeIf { it.isNotBlank() }
            val prefsCapUrl = caps["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
            val hasListCap = listCapUrl != null
            val canManage = prefsCapUrl != null

            if (_state.value != ConnectionState.CONNECTED) {
                val err = "Session is reconnecting. Try again once connected."
                _agentExperiences.update {
                    it.copy(
                        loading = false,
                        error = err,
                        capabilitiesAvailable = hasListCap || canManage,
                        canManage = canManage,
                    )
                }
                return@withLock Result.failure(IllegalStateException(err))
            }

            if (!hasListCap) {
                _agentExperiences.update {
                    it.copy(
                        loading = false,
                        error = null,
                        capabilitiesAvailable = canManage,
                        canManage = canManage,
                    )
                }
                return@withLock Result.success(Unit)
            }

            if (!force && current.loaded && current.error == null) {
                fetchUncachedExperienceSummaries(current.allowedIds + current.blockedIds)
                return@withLock Result.success(Unit)
            }

            _agentExperiences.update {
                it.copy(
                    loading = true,
                    error = null,
                    capabilitiesAvailable = true,
                    canManage = canManage,
                )
            }

            val response = try {
                endpointPolicy.validateUrl(listCapUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = listCapUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                _agentExperiences.update { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to load Experiences."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                val msg = "Failed to load Experiences (HTTP ${response.status})."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(HttpStatusException(response.status, msg))
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val lists = ExperienceProtocol.parseAgentExperiences(parsed)
            if (lists == null) {
                val msg = "Simulator returned an unreadable GetExperiences response."
                _agentExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg))
            }

            synchronized(experienceSummariesLock) {
                _agentExperiences.update {
                    it.copy(
                        allowedIds = lists.allowed,
                        blockedIds = lists.blocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                        capabilitiesAvailable = true,
                        canManage = canManage,
                    )
                }
            }

            fetchUncachedExperienceSummaries(lists.allowed + lists.blocked)
            Result.success(Unit)
        }
    }

    /**
     * Submits a management action (`ALLOW`, `BLOCK`, or `FORGET`) for [experienceId] to
     * `ExperiencePreferences` via HTTP `PUT` (`ALLOW`/`BLOCK`) or HTTP `DELETE` (`FORGET`).
     * On HTTP 2xx, updates local allowed/blocked lists immediately and logs an audit line to
     * nearby system chat. On failure, leaves existing lists untouched.
     */
    suspend fun updateAgentExperience(
        experienceId: UUID,
        action: AgentExperienceAction,
    ): Result<Unit> {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["ExperiencePreferences"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("This grid does not advertise ExperiencePreferences."))

            val response = try {
                if (action == AgentExperienceAction.FORGET) {
                    val deleteUrl = ExperienceProtocol.buildExperiencePreferencesDeleteUrl(capUrl, experienceId)
                    endpointPolicy.validateUrl(deleteUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.delete(
                            url = deleteUrl,
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                } else {
                    val payload = ExperienceProtocol.encodeExperiencePreferencesPutPayload(experienceId, action)
                        ?: return Result.failure(IllegalStateException("Failed to encode ExperiencePreferences payload."))
                    endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                    withContext(Dispatchers.IO) {
                        http.put(
                            url = capUrl,
                            body = payload,
                            contentType = "application/llsd+xml",
                            headers = mapOf("Accept" to "application/llsd+xml"),
                            timeoutMs = 15_000,
                            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update Experience permissions."
                return Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return Result.failure(
                    HttpStatusException(
                        response.status,
                        "Experience permission update failed (HTTP ${response.status}).",
                    ),
                )
            }

            applyLocalExperienceDecision(experienceId, action)
            val cached = experienceSummaryCache[experienceId]
            val title = cached?.name?.takeIf { it.isNotBlank() } ?: experienceId.toString()
            val owner = cached?.ownerName?.takeIf { it.isNotBlank() }
            val verb = when (action) {
                AgentExperienceAction.ALLOW -> "Allowed"
                AgentExperienceAction.BLOCK -> "Blocked"
                AgentExperienceAction.FORGET -> "Forgot"
            }
            val ownerSuffix = if (owner != null) " (Owner: $owner)" else ""
            system("[Experience Permissions] $verb $title$ownerSuffix")

            if (action == AgentExperienceAction.ALLOW || action == AgentExperienceAction.BLOCK) {
                val matchingPrompts = _experiencePermissions.value.filter { it.experienceId == experienceId }
                if (matchingPrompts.isNotEmpty()) {
                    _experiencePermissions.update { list -> list.filterNot { it.experienceId == experienceId } }
                    for (prompt in matchingPrompts) {
                        resolveNotificationsByReference(
                            referenceId = experiencePermissionRefId(prompt),
                            status = NotificationStatus.RESOLVED,
                            resolutionSummary = verb,
                        )
                    }
                }
            }
            return Result.success(Unit)
        }
    }

    private fun applyLocalExperienceDecision(
        experienceId: UUID,
        action: AgentExperienceAction,
    ) {
        with(session) {
            synchronized(experienceSummariesLock) {
                _agentExperiences.update { state ->
                    val nextAllowed = when (action) {
                        AgentExperienceAction.ALLOW -> (state.allowedIds.filterNot { it == experienceId } + experienceId)
                        AgentExperienceAction.BLOCK, AgentExperienceAction.FORGET -> state.allowedIds.filterNot { it == experienceId }
                    }
                    val nextBlocked = when (action) {
                        AgentExperienceAction.BLOCK -> (state.blockedIds.filterNot { it == experienceId } + experienceId)
                        AgentExperienceAction.ALLOW, AgentExperienceAction.FORGET -> state.blockedIds.filterNot { it == experienceId }
                    }
                    state.copy(
                        allowedIds = nextAllowed,
                        blockedIds = nextBlocked,
                        summaries = experienceSummaryCache.toMap(),
                    )
                }
            }
        }
    }

    fun onExperiencePermissionRequest(rawPrompt: ExperiencePermissionPrompt) {
        with(session) {
            if (isMuted(rawPrompt.objectId, rawPrompt.objectName) || isMuted(rawPrompt.ownerId, rawPrompt.ownerName)) {
                return
            }
            val cachedSummary = experienceSummaryCache[rawPrompt.experienceId]?.let { cached ->
                val resolvedCachedOwner = cached.ownerName.ifBlank {
                    cached.ownerId?.let { names[it] }.orEmpty()
                }
                if (resolvedCachedOwner != cached.ownerName) {
                    cached.copy(ownerName = resolvedCachedOwner).also { updated ->
                        experienceSummaryCache[rawPrompt.experienceId] = updated
                        publishExperienceSummariesSnapshot()
                    }
                } else {
                    cached
                }
            }
            val resolvedOwnerName = rawPrompt.ownerName.ifBlank {
                cachedSummary?.ownerName?.takeIf { it.isNotBlank() }
                    ?: (rawPrompt.ownerId ?: cachedSummary?.ownerId)?.let { names[it] }.orEmpty()
            }
            val prompt = rawPrompt.copy(
                summary = cachedSummary ?: rawPrompt.summary,
                experienceName = cachedSummary?.name?.ifBlank { rawPrompt.experienceName } ?: rawPrompt.experienceName,
                description = cachedSummary?.description?.ifBlank { rawPrompt.description } ?: rawPrompt.description,
                ownerId = rawPrompt.ownerId ?: cachedSummary?.ownerId,
                ownerName = resolvedOwnerName,
            )
            if (prompt.ownerId != null && prompt.ownerName.isBlank()) {
                requestNames(listOf(prompt.ownerId))
            }
            recordExperiencePermissionNotification(prompt)
            _experiencePermissions.update { queue ->
                val existing = queue.firstOrNull { it.experienceId == prompt.experienceId }
                val merged = if (existing?.summary != null && prompt.summary == null) {
                    prompt.copy(summary = existing.summary)
                } else {
                    prompt
                }
                (queue.filterNot { it.experienceId == prompt.experienceId } + merged).takeLast(16)
            }
            if (prompt.summary == null) {
                enrichExperiencePermissionPrompt(prompt)
            }
        }
    }

    private fun enrichExperiencePermissionPrompt(prompt: ExperiencePermissionPrompt) {
        with(session) {
            val cached = experienceSummaryCache[prompt.experienceId]
            if (cached != null) {
                applyCachedSummariesToPrompts(mapOf(prompt.experienceId to cached))
                return
            }
            if (_capabilities.value["GetExperienceInfo"].isNullOrBlank()) return
            val _ = scope.launch(Dispatchers.IO) {
                fetchUncachedExperienceSummaries(listOf(prompt.experienceId))
            }
        }
    }

    /**
     * Fetches and caches metadata for a single Second Life Experience via `GetExperienceInfo`,
     * returning the cached [ExperienceSummary] when already known.
     */
    suspend fun requestExperienceSummary(experienceId: UUID): ExperienceSummary? {
        with(session) {
            experienceSummaryCache[experienceId]?.let { return it }
            fetchUncachedExperienceSummaries(listOf(experienceId))
            return experienceSummaryCache[experienceId]
        }
    }

    suspend fun fetchUncachedExperienceSummaries(experienceIds: Collection<UUID>) {
        with(session) {
            val capUrl = _capabilities.value["GetExperienceInfo"]?.takeIf { it.isNotBlank() } ?: return
            val uncached = LinkedHashSet<UUID>()
            for (id in experienceIds) {
                if (!experienceSummaryCache.containsKey(id) && experienceFetchInFlight.add(id)) {
                    uncached += id
                }
            }
            if (uncached.isEmpty()) return

            val fetchedById = HashMap<UUID, ExperienceSummary>()
            val missingOwnerIds = LinkedHashSet<UUID>()
            try {
                for (batch in uncached.chunked(20)) {
                    try {
                        val requestUrl = ExperienceProtocol.buildGetExperienceInfoBatchUrl(capUrl, batch)
                        endpointPolicy.validateUrl(requestUrl, allowUnresolvedHost = true)
                        val resp = withContext(Dispatchers.IO) {
                            http.get(
                                url = requestUrl,
                                headers = mapOf("Accept" to "application/llsd+xml"),
                                timeoutMs = 15_000,
                                maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                            )
                        }
                        if (!resp.ok) continue
                        val parsed = Llsd.parseXml(resp.body)
                        val summaries = ExperienceProtocol.parseExperienceSummaries(parsed, batch)
                        for (summary in summaries) {
                            val resolvedOwnerName = summary.ownerName.ifBlank {
                                summary.ownerId?.let { names[it] }.orEmpty()
                            }
                            val enrichedSummary = if (resolvedOwnerName != summary.ownerName) {
                                summary.copy(ownerName = resolvedOwnerName)
                            } else {
                                summary
                            }
                            if (enrichedSummary.ownerId != null && enrichedSummary.ownerName.isBlank()) {
                                missingOwnerIds += enrichedSummary.ownerId
                            }
                            experienceSummaryCache[enrichedSummary.experienceId] = enrichedSummary
                            fetchedById[enrichedSummary.experienceId] = enrichedSummary
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Best-effort metadata lookup: fall back to raw object name and Experience UUID.
                    }
                }
            } finally {
                experienceFetchInFlight.removeAll(uncached)
            }

            if (fetchedById.isNotEmpty()) {
                publishExperienceSummariesSnapshot()
                applyCachedSummariesToPrompts(fetchedById)
            }
            if (missingOwnerIds.isNotEmpty()) {
                requestNames(missingOwnerIds.toList())
            }
        }
    }

    fun publishExperienceSummariesSnapshot() {
        with(session) {
            synchronized(experienceSummariesLock) {
                val snapshot = experienceSummaryCache.toMap()
                _agentExperiences.update { it.copy(summaries = snapshot) }
                _parcelExperiences.update { it.copy(summaries = snapshot) }
                _regionExperiences.update { it.copy(summaries = snapshot) }
            }
        }
    }

    /**
     * Fetches the region/estate Key (`trusted`), Allowed, and Blocked Experience UUID lists from
     * `RegionExperiences` via HTTP GET and batch-enriches uncached entries via `GetExperienceInfo`.
     * Does not issue capability requests when the active grid does not advertise `RegionExperiences`.
     */
    suspend fun refreshRegionExperiences(force: Boolean = false): Result<Unit> = with(session) {
        regionExperiencesMutex.withLock {
            val caps = awaitSettledCapabilities(listOf("RegionExperiences"))
            val current = _regionExperiences.value
            val capUrl = caps["RegionExperiences"]?.takeIf { it.isNotBlank() }
            val hasFindByName = !caps["FindExperienceByName"].isNullOrBlank()

            if (_state.value != ConnectionState.CONNECTED) {
                val err = "Session is reconnecting. Try again once connected."
                _regionExperiences.update {
                    it.copy(
                        loading = false,
                        error = err,
                        capabilitiesAvailable = capUrl != null,
                        findByNameAvailable = hasFindByName,
                    )
                }
                return@withLock Result.failure(IllegalStateException(err))
            }

            if (capUrl == null) {
                _regionExperiences.update {
                    it.copy(
                        loading = false,
                        error = null,
                        capabilitiesAvailable = false,
                        findByNameAvailable = hasFindByName,
                    )
                }
                return@withLock Result.success(Unit)
            }

            if (!force && current.loaded && current.error == null) {
                fetchUncachedExperienceSummaries(current.keyIds + current.allowedIds + current.blockedIds)
                return@withLock Result.success(Unit)
            }

            _regionExperiences.update {
                it.copy(
                    loading = true,
                    error = null,
                    capabilitiesAvailable = true,
                    findByNameAvailable = hasFindByName,
                )
            }

            val response = try {
                endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = capUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                _regionExperiences.update { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to load region Experiences."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                val msg = "Failed to load region Experiences (HTTP ${response.status})."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(HttpStatusException(response.status, msg))
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val lists = ExperienceProtocol.parseRegionExperiences(parsed)
            if (lists == null) {
                val msg = "Simulator returned an unreadable RegionExperiences response."
                _regionExperiences.update { it.copy(loading = false, error = msg) }
                return@withLock Result.failure(IllegalStateException(msg))
            }

            synchronized(experienceSummariesLock) {
                _regionExperiences.update {
                    it.copy(
                        keyIds = lists.key,
                        allowedIds = lists.allowed,
                        blockedIds = lists.blocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                        capabilitiesAvailable = true,
                        findByNameAvailable = hasFindByName,
                    )
                }
            }

            fetchUncachedExperienceSummaries(lists.key + lists.allowed + lists.blocked)
            Result.success(Unit)
        }
    }

    /**
     * Submits updated Key (`trusted`), Allowed, and Blocked Experience UUID lists to the
     * `RegionExperiences` capability via HTTP POST and updates local state on HTTP 2xx.
     */
    suspend fun updateRegionExperiences(
        keyIds: List<UUID>,
        allowedIds: List<UUID>,
        blockedIds: List<UUID>,
    ): Result<Unit> = with(session) {
        regionExperiencesMutex.withLock {
            if (_state.value != ConnectionState.CONNECTED) {
                return@withLock Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["RegionExperiences"]?.takeIf { it.isNotBlank() }
                ?: return@withLock Result.failure(IllegalStateException("This grid does not advertise RegionExperiences."))

            val cleanKey = keyIds.filter { it != Messages.NULL_UUID }.distinct()
            val cleanAllowed = allowedIds.filter { it != Messages.NULL_UUID }.distinct()
            val cleanBlocked = blockedIds.filter { it != Messages.NULL_UUID }.distinct()
            val payload = ExperienceProtocol.encodeRegionExperiencesPayload(
                key = cleanKey,
                allowed = cleanAllowed,
                blocked = cleanBlocked,
            )

            val response = try {
                endpointPolicy.validateUrl(capUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.post(
                        url = capUrl,
                        body = payload,
                        contentType = "application/llsd+xml",
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to update region Experiences."
                return@withLock Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return@withLock Result.failure(
                    HttpStatusException(
                        response.status,
                        "Region Experiences update failed (HTTP ${response.status}).",
                    ),
                )
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val rootMap = parsed.asLlsdMap()
            val failedMessage = (rootMap?.get("failed") as? String)?.takeIf { it.isNotBlank() }
                ?: (rootMap?.get("error") as? String)?.takeIf { it.isNotBlank() }
            if (failedMessage != null) {
                return@withLock Result.failure(IllegalStateException(failedMessage))
            }

            val returnedLists = if (
                rootMap != null &&
                (rootMap.containsKey("trusted") || rootMap.containsKey("allowed") || rootMap.containsKey("blocked"))
            ) {
                ExperienceProtocol.parseRegionExperiences(rootMap)
            } else {
                null
            }
            val nextKey = returnedLists?.key ?: cleanKey
            val nextAllowed = returnedLists?.allowed ?: cleanAllowed
            val nextBlocked = returnedLists?.blocked ?: cleanBlocked

            synchronized(experienceSummariesLock) {
                _regionExperiences.update {
                    it.copy(
                        keyIds = nextKey,
                        allowedIds = nextAllowed,
                        blockedIds = nextBlocked,
                        summaries = experienceSummaryCache.toMap(),
                        loading = false,
                        loaded = true,
                        error = null,
                    )
                }
            }

            fetchUncachedExperienceSummaries(nextKey + nextAllowed + nextBlocked)
            Result.success(Unit)
        }
    }

    /**
     * Queries `FindExperienceByName` for Experiences matching [query], caches returned metadata
     * into the session-scoped `GetExperienceInfo` cache, and returns the parsed summaries.
     */
    suspend fun findExperiencesByName(
        query: String,
        page: Int = 1,
        pageSize: Int = 20,
    ): Result<List<ExperienceSummary>> {
        with(session) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return Result.success(emptyList())
            if (_state.value != ConnectionState.CONNECTED) {
                return Result.failure(IllegalStateException("Session is reconnecting. Try again once connected."))
            }
            val capUrl = _capabilities.value["FindExperienceByName"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalStateException("This grid does not advertise FindExperienceByName."))

            val requestUrl = ExperienceProtocol.buildFindExperienceByNameUrl(
                capUrl = capUrl,
                query = trimmed,
                page = page,
                pageSize = pageSize,
            )
            val response = try {
                endpointPolicy.validateUrl(requestUrl, allowUnresolvedHost = true)
                withContext(Dispatchers.IO) {
                    http.get(
                        url = requestUrl,
                        headers = mapOf("Accept" to "application/llsd+xml"),
                        timeoutMs = 15_000,
                        maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Failed to search Experiences."
                return Result.failure(IllegalStateException(msg, e))
            }

            if (!response.ok) {
                return Result.failure(
                    HttpStatusException(
                        response.status,
                        "Experience search failed (HTTP ${response.status}).",
                    ),
                )
            }

            val parsed = runCatching { Llsd.parseXml(response.body) }.getOrNull()
            val summaries = ExperienceProtocol.parseFindExperienceByName(parsed)
            val missingOwnerIds = LinkedHashSet<UUID>()
            val enriched = summaries.map { summary ->
                val resolvedOwner = summary.ownerName.ifBlank {
                    summary.ownerId?.let { names[it] }.orEmpty()
                }
                val updated = if (resolvedOwner != summary.ownerName) {
                    summary.copy(ownerName = resolvedOwner)
                } else {
                    summary
                }
                if (updated.ownerId != null && updated.ownerName.isBlank()) {
                    missingOwnerIds += updated.ownerId
                }
                experienceSummaryCache[updated.experienceId] = updated
                updated
            }
            if (missingOwnerIds.isNotEmpty()) {
                requestNames(missingOwnerIds.toList())
            }
            if (enriched.isNotEmpty()) {
                publishExperienceSummariesSnapshot()
            }
            return Result.success(enriched)
        }
    }

    private fun applyCachedSummariesToPrompts(summaries: Map<UUID, ExperienceSummary>) {
        with(session) {
            if (summaries.isEmpty()) return
            val updatedPrompts = ArrayList<ExperiencePermissionPrompt>()
            _experiencePermissions.update { queue ->
                updatedPrompts.clear()
                var changed = false
                val next = queue.map { existing ->
                    val fetchedSummary = summaries[existing.experienceId]
                    if (fetchedSummary != null) {
                        // The owner-name reply can land before this enrichment is applied:
                        // fetchUncachedExperienceSummaries requests names before calling
                        // here, and a fast UUIDNameReply backfills the summary cache and
                        // the (still owner-less) prompt, after which requestedNames
                        // suppresses any re-request. Resolve a blank owner name from the
                        // already-learned names so that ordering cannot strand the prompt
                        // (and its notification) with a blank owner forever.
                        val resolvedOwnerId = fetchedSummary.ownerId ?: existing.ownerId
                        val resolvedOwnerName = fetchedSummary.ownerName.ifBlank {
                            resolvedOwnerId?.let { names[it] }.orEmpty()
                        }.ifBlank { existing.ownerName }
                        val enrichedSummary = if (resolvedOwnerName.isNotBlank() &&
                            fetchedSummary.ownerName != resolvedOwnerName
                        ) {
                            fetchedSummary.copy(ownerName = resolvedOwnerName)
                        } else {
                            fetchedSummary
                        }
                        val updated = existing.copy(
                            summary = enrichedSummary,
                            experienceName = enrichedSummary.name.ifBlank { existing.experienceName },
                            description = enrichedSummary.description.ifBlank { existing.description },
                            ownerId = resolvedOwnerId,
                            ownerName = resolvedOwnerName,
                        )
                        if (updated != existing) {
                            changed = true
                            updatedPrompts += updated
                            updated
                        } else {
                            existing
                        }
                    } else {
                        existing
                    }
                }
                if (changed) next else queue
            }
            for (updatedPrompt in updatedPrompts) {
                updateExperiencePermissionNotification(updatedPrompt)
            }
        }
    }

    /**
     * Force-release all script-captured avatar controls (`ForceScriptControlRelease`, Low 192),
     * clear local capture state immediately, and emit a nearby-chat audit entry.
     */
    fun releaseScriptControls() {
        with(session) {
            val wasConnected = _state.value == ConnectionState.CONNECTED
            if (wasConnected) {
                circuit?.send(Messages.forceScriptControlRelease(agentId, sessionId))
            }
            val hadControls = _scriptControls.value.hasCapturedControls
            clearScriptControlState()
            if (wasConnected || hadControls) {
                system("[Script Permissions] Released all script-captured controls")
            }
        }
    }

    fun clearScriptControlState() {
        with(session) {
            synchronized(scriptControlsLock) {
                scriptControlTracker.reset()
                _scriptControls.value = ScriptControlState.NONE
            }
            primaryFireHeld = false
            primaryFireMouselook = false
            pendingFireUpFlags = 0L
        }
    }

    fun clearFollowCamState() {
        with(session) {
            synchronized(followCamLock) {
                followCamStack.clearAll()
                _followCam.value = null
            }
        }
    }

    fun retainFollowCamObjects(keepIds: Set<UUID>) {
        with(session) {
            synchronized(followCamLock) {
                _followCam.value = followCamStack.retainObjects(keepIds)
            }
        }
    }

    fun clearFollowCamObjects(killedIds: Set<UUID>) {
        with(session) {
            if (killedIds.isEmpty()) return
            synchronized(followCamLock) {
                _followCam.value = followCamStack.clearObjects(killedIds)
            }
        }
    }

    /**
     * Collect object UUIDs that remain attached to the local avatar across a simulator handoff
     * (worn HUDs and body attachments, root and child prims) and, when [includeSeatedLinkset] is
     * true and the avatar is seated, the seated linkset root and child prims.
     * Must be called while holding [sitStateLock] before [scene.clear] wipes the old region.
     */
    fun collectSurvivingRegionObjectIds(includeSeatedLinkset: Boolean): Set<UUID> {
        with(session) {
            val keepIds = HashSet<UUID>()
            val selfAvatar = selfId?.let { scene.findByFullId(it) }
            scene.forEachObject { obj ->
                val attachRoot = scene.attachmentRoot(obj)
                val isOwnAttachment = if (attachRoot != null) {
                    selfAvatar == null || attachRoot.parentId == selfAvatar.localId
                } else {
                    val rootObj = scene.root(obj)
                    (obj.attachmentPoint != 0 && (selfAvatar == null || obj.parentId == 0L || obj.parentId == selfAvatar.localId)) ||
                        (
                            rootObj != null &&
                                rootObj.attachmentPoint != 0 &&
                                (selfAvatar == null || rootObj.parentId == 0L || rootObj.parentId == selfAvatar.localId)
                            )
                }
                if (isOwnAttachment) {
                    obj.fullId?.let { keepIds += it }
                }
            }
            if (includeSeatedLinkset && _isSeated.value) {
                val seatParent = selfAvatar?.parentId?.takeIf { it != 0L }?.let { scene.get(it) }
                if (seatParent != null) {
                    for (member in scene.linksetMembers(seatParent)) {
                        member.fullId?.let { keepIds += it }
                    }
                }
                val sitTargetId = _sitCamera.value?.targetId
                if (sitTargetId != null) {
                    keepIds += sitTargetId
                    scene.findByFullId(sitTargetId)?.let { targetObj ->
                        for (member in scene.linksetMembers(targetObj)) {
                            member.fullId?.let { keepIds += it }
                        }
                    }
                }
            }
            return keepIds
        }
    }

    /**
     * Prune unanswered script dialogs, runtime permission prompts, and experience permission
     * prompts originating from objects that did not travel with the avatar across a committed
     * simulator handoff, marking their active Notification Center records as expired.
     */
    fun pruneDepartedRegionScriptPrompts(survivingObjectIds: Set<UUID>) {
        with(session) {
            val prunedDialogs = ArrayList<ScriptDialog>()
            _dialogs.update { queue ->
                prunedDialogs.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ScriptDialog>(queue.size)
                for (dialog in queue) {
                    if (dialog.isFromWornHud || dialog.objectId in survivingObjectIds) {
                        retained += dialog
                    } else {
                        prunedDialogs += dialog
                    }
                }
                retained
            }
            for (dialog in prunedDialogs) {
                resolveNotificationsByReference(
                    referenceId = scriptDialogRefId(dialog),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }

            val prunedScriptPermissions = ArrayList<ScriptPermissionPrompt>()
            _scriptPermissions.update { queue ->
                prunedScriptPermissions.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ScriptPermissionPrompt>(queue.size)
                for (prompt in queue) {
                    if (prompt.taskId in survivingObjectIds) {
                        retained += prompt
                    } else {
                        prunedScriptPermissions += prompt
                    }
                }
                retained
            }
            for (prompt in prunedScriptPermissions) {
                resolveNotificationsByReference(
                    referenceId = scriptPermissionRefId(prompt),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }

            val prunedExperiencePermissions = ArrayList<ExperiencePermissionPrompt>()
            _experiencePermissions.update { queue ->
                prunedExperiencePermissions.clear()
                if (queue.isEmpty()) return@update queue
                val retained = ArrayList<ExperiencePermissionPrompt>(queue.size)
                for (prompt in queue) {
                    if (prompt.objectId != null && prompt.objectId in survivingObjectIds) {
                        retained += prompt
                    } else {
                        prunedExperiencePermissions += prompt
                    }
                }
                retained
            }
            for (prompt in prunedExperiencePermissions) {
                resolveNotificationsByReference(
                    referenceId = experiencePermissionRefId(prompt),
                    status = NotificationStatus.EXPIRED,
                    resolutionSummary = REGION_DEPARTURE_EXPIRY_SUMMARY,
                )
            }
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
                        val layerName = slot.rlvaName
                        if (!rlva.canAddOutfit(layerName) || !rlva.canRemoveOutfit(layerName)) {
                            itemResults += HypergridSuitcaseRemediationItemResult(
                                sourceItemId = resolved.id,
                                displayName = finding.displayName,
                                succeeded = false,
                                skippedByRlva = true,
                                errorMessage = "Outfit changes are restricted by RLVa",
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
            val layerName = slot.rlvaName
            if (!rlva.canAddOutfit(layerName) || !rlva.canRemoveOutfit(layerName)) {
                return@with HypergridSuitcaseRemediationItemResult(
                    sourceItemId = oldItemId,
                    displayName = finding.displayName,
                    copiedItemId = copiedItem.id,
                    succeeded = false,
                    skippedByRlva = true,
                    errorMessage = "Outfit changes are restricted by RLVa",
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
                syncWearableCofLinks(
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
        syncWearableCofLinks(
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
    ): HypergridSuitcaseRemediationItemResult = with(session) {
        val oldItemId = finding.resolvedItem.id
        val attachResult = attachInventoryItemResultInternal(
            item = copiedItem,
            attachmentPt = originalPointId,
            add = true,
        )
        if (!attachResult.isSuccess) {
            return@with HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = attachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = (attachResult as? OutfitActionResult.Failed)?.reason
                    ?: (attachResult as? OutfitActionResult.BlockedByRlva)?.reason
                    ?: "Could not attach \"${copiedItem.name}\".",
            )
        }
        val detachResult = detachInventoryItemInternal(
            itemId = oldItemId,
            attachmentPointName = originalPointName,
            syncCof = false,
        )
        if (!detachResult.isSuccess) {
            return@with HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = detachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = (detachResult as? OutfitActionResult.Failed)?.reason
                    ?: (detachResult as? OutfitActionResult.BlockedByRlva)?.reason
                    ?: "Could not detach \"${finding.displayName}\".",
            )
        }
        val cofSynced = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
            cofCoordinator.syncAddItems(
                itemsToLink = listOf(copiedItem),
                replacedItemIds = setOf(oldItemId, finding.cofEntry.id),
            )
        }
        if (!cofSynced) {
            return@with HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                errorMessage = "Failed to update Current Outfit Folder links for \"${copiedItem.name}\".",
            )
        }
        HypergridSuitcaseRemediationItemResult(
            sourceItemId = oldItemId,
            displayName = finding.displayName,
            copiedItemId = copiedItem.id,
            succeeded = true,
        )
    }
}
