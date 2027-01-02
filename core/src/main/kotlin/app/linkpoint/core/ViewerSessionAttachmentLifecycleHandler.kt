package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_GESTURE
import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.AT_LINK_FOLDER
import app.linkpoint.core.ViewerSession.Companion.chunkObjectDetachIds
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaMutationOrigin
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/**
 * Attach an object/mesh inventory item to [attachmentPt] via `RezSingleAttachmentFromInv`,
 * returning a typed [OutfitActionResult].
 * Defaults to [Messages.ATTACHMENT_ADD_FLAG] (`0x80`), which stacks additively on the default
 * point (`0`) without replacing existing attachments or stacked wearable layers, matching
 * [attachInventoryItem] and [wearItemResult].
 * When [add] is true (or bit `0x80` is set in [attachmentPt]), sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG])
 * to stack without replacing existing attachments on that point, and syncs a link into the Current Outfit Folder.
 * Passing an explicit [attachmentPt] without bit `0x80` (for example `0` for Default Replace or `2` for Head Replace)
 * or `add = false` runs in replace mode.
 * Clothing (`assetType == 5`) and body parts (`assetType == 13`) are automatically routed to [wearItemResult].
 */
internal fun ViewerSession.attachInventoryItemResultImpl(
    item: InventoryItem,
    attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
    add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    if (!canQueueAttachLinkTargetPrefetch(item)) {
        outfitMutationBusyResult()?.let { return it }
    }
    return attachInventoryItemResultInternal(item, attachmentPt, add)
}

internal fun ViewerSession.attachInventoryItemResultInternal(
    item: InventoryItem,
    attachmentPt: Int = Messages.ATTACHMENT_ADD_FLAG,
    add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
    sourceItemId: UUID = item.id,
    syncCof: Boolean = true,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val inv = _inventory.value
    val linkResolution = wearingLinkResolver.resolve(item, inv)
    val (resolved, targetId) = when (linkResolution) {
        is WearingLinkResolution.InTrash -> {
            val msg = "Restore \"${linkResolution.item.name}\" from Trash before attaching it."
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(linkResolution.item.name, TrashBlockedAction.ATTACH)))
            return OutfitActionResult.Failed(msg)
        }

        is WearingLinkResolution.Broken -> {
            val msg = "Could not load linked item \"${item.name}\""
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
            return OutfitActionResult.Failed(msg)
        }

        is WearingLinkResolution.NeedsFetch -> {
            if (!hasItemFetchCapability()) {
                val msg = "Could not load linked item \"${item.name}\""
                _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                return OutfitActionResult.Failed(msg)
            }
            if (!inFlightLinkTargetFetches.add(linkResolution.targetId)) {
                val reason = SystemChatReason.AlreadyLoadingLinkedItem(item.name)
                return OutfitActionResult.Success(
                    itemCount = 1,
                    detail = reason.toDiagnosticEnglish(),
                    systemReason = reason,
                )
            }
            scope.launch {
                try {
                    ensureLinkTargetsLoaded(listOf(linkResolution.unresolvedLink))
                    withOutfitMutationLock {
                        if (!isConnectedForOutfitAction()) return@withOutfitMutationLock
                        val latestInv = _inventory.value
                        when (val refreshed = wearingLinkResolver.resolve(item, latestInv)) {
                            is WearingLinkResolution.Resolved -> {
                                val _ = attachInventoryItemResultInternal(
                                    item,
                                    attachmentPt = attachmentPt,
                                    add = add,
                                    sourceItemId = sourceItemId,
                                    syncCof = syncCof,
                                )
                            }

                            is WearingLinkResolution.InTrash -> {
                                val msg = "Restore \"${refreshed.item.name}\" from Trash before attaching it."
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.ItemInTrashBeforeAction(refreshed.item.name, TrashBlockedAction.ATTACH)))
                            }

                            is WearingLinkResolution.Broken,
                            is WearingLinkResolution.NeedsFetch,
                            -> {
                                val msg = "Could not load linked item \"${item.name}\""
                                val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name)))
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() }
                        ?: "Could not load linked item \"${item.name}\""
                    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.LinkedItemLoadFailed(item.name, e.message?.takeIf { it.isNotBlank() })))
                } finally {
                    val _ = inFlightLinkTargetFetches.remove(linkResolution.targetId)
                }
            }
            val loadReason = SystemChatReason.LoadingLinkedItem(item.name)
            return OutfitActionResult.Success(
                itemCount = 1,
                detail = loadReason.toDiagnosticEnglish(),
                systemReason = loadReason,
            )
        }

        is WearingLinkResolution.Resolved -> linkResolution.targetItem to linkResolution.targetId
    }
    val effType = inv.effectiveAssetTypeForResolved(resolved)
    if (effType == 5 || effType == 13) {
        return wearItemResultInternal(item, replace = !add)
    }
    if (effType != 6 && effType != 49) {
        return OutfitActionResult.UnsupportedItem(
            assetType = effType,
            detail = "\"${resolved.name}\" cannot be attached.",
        )
    }
    val basePt = attachmentPt and 0x7F
    val attachDecision = attachmentRlvaGate.canAttachInventoryItem(
        itemId = sourceItemId,
        targetId = targetId,
        intent = AttachmentRlvaGate.AttachIntent.from(attachmentPt = basePt, add = add),
    )
    if (attachDecision is AttachmentRlvaGate.Decision.Blocked) {
        _notices.tryEmit(ViewerNotice.Error(attachDecision.reason, typedReason = attachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(attachDecision.reason)
    }
    if (inv.isLibraryItem(resolved)) {
        return copyLibraryItemToPersonalInventoryAndThen(
            resolved = resolved,
            inv = inv,
            actionVerb = if (add) "add" else "attach",
        ) { copiedItem ->
            attachInventoryItemResultInternal(
                copiedItem,
                attachmentPt = attachmentPt,
                add = add,
                syncCof = syncCof,
            )
        }
    }
    val wirePt = if (add) (basePt or Messages.ATTACHMENT_ADD_FLAG) else basePt
    val effectiveReplacePt = if (!add) {
        if (basePt > 0) {
            basePt
        } else {
            attachmentStateReconciler.resolveKnownPointId(setOf(targetId, item.id, sourceItemId), scene, selfId) ?: 0
        }
    } else {
        0
    }
    val replacedIds = if (!add && effectiveReplacePt > 0) {
        findDisplacedAttachmentItemIds(effectiveReplacePt, excludeIds = setOf(targetId, item.id, sourceItemId))
    } else {
        emptySet()
    }
    val occupancy = attachmentOccupancySnapshot()
    val alreadyWorn = occupancy.slots.any { slot ->
        slot.items.any { !it.isTemporary && (it.itemId == targetId || it.itemId == item.id || it.itemId == sourceItemId) }
    } || occupancy.unknownPointItems.any {
        !it.isTemporary && (it.itemId == targetId || it.itemId == item.id || it.itemId == sourceItemId)
    }
    val displacedCount = if (!add && effectiveReplacePt > 0) {
        occupancy.slotsByPointId[effectiveReplacePt]?.items.orEmpty().count {
            it.isTemporary || (it.itemId != targetId && it.itemId != item.id && it.itemId != sourceItemId)
        }
    } else {
        0
    }
    val projectedCount = if (alreadyWorn) {
        occupancy.totalWorn - displacedCount
    } else {
        occupancy.totalWorn - displacedCount + 1
    }
    val deferCapToSimulator = !add && effectiveReplacePt == 0
    if (!alreadyWorn && !deferCapToSimulator && projectedCount > AttachmentOccupancySnapshot.MAX_ATTACHMENTS) {
        val msg = "Attachment limit reached (${occupancy.totalWorn} / ${AttachmentOccupancySnapshot.MAX_ATTACHMENTS}). Detach an item before adding \"${resolved.name}\"."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.AttachmentLimitReached(
                    currentCount = occupancy.totalWorn,
                    maxCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
                ),
            ),
        )
        return OutfitActionResult.AttachmentLimitReached(
            currentCount = occupancy.totalWorn,
            maxCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            detail = msg,
        ).withNoticeAlreadyEmitted()
    }
    circuit!!.send(
        buildSingleAttachmentRezPacket(
            itemId = targetId,
            resolved = resolved,
            attachmentPt = wirePt,
        ),
    )
    attachmentStateReconciler.recordAttach(
        itemIds = setOf(targetId, item.id, sourceItemId),
        attachmentPt = if (basePt > 0) basePt else effectiveReplacePt,
        replacedIds = replacedIds,
        optimisticCofAddItemId = if (syncCof) targetId else null,
        recordReplacedOptimisticCofRemoval = syncCof,
    )
    if (syncCof) {
        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
            try {
                val earlyDetachedIds = attachmentStateReconciler.consumeDetachedDuringPendingOptimisticCofAdds(listOf(targetId))
                val effectiveItemsToLink = if (targetId in earlyDetachedIds) emptyList() else listOf(resolved)
                val effectiveReplacedIds = if (earlyDetachedIds.isEmpty()) replacedIds else replacedIds + earlyDetachedIds
                if (effectiveItemsToLink.isNotEmpty() || effectiveReplacedIds.isNotEmpty()) {
                    val _ = cofCoordinator.syncAddItems(
                        itemsToLink = effectiveItemsToLink,
                        replacedItemIds = effectiveReplacedIds,
                    )
                }
            } finally {
                attachmentStateReconciler.clearPendingOptimisticCofAdd(targetId)
            }
        }
    }
    val attachReason = SystemChatReason.AttachingItem(resolved.name, add = add)
    system(attachReason)
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = attachReason.toDiagnosticEnglish(),
        systemReason = attachReason,
    )
}

/**
 * Attach an object/mesh inventory item to [attachmentPt] (0 = Default) via `RezSingleAttachmentFromInv`.
 * When [add] is true, sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG]) to stack without replacing
 * existing attachments on that point, and syncs a link into the Current Outfit Folder.
 * Clothing (`assetType == 5`) and body parts (`assetType == 13`) are automatically routed to [wearItem].
 */
internal fun ViewerSession.attachInventoryItemImpl(
    item: InventoryItem,
    attachmentPt: Int = 0,
    add: Boolean = true,
): Boolean = run {
    attachInventoryItemResult(item, attachmentPt, add).isSuccess
}

/** Detach an attachment back into inventory (or remove a single clothing wearable), returning a typed [OutfitActionResult]. */
internal fun ViewerSession.detachInventoryItemResultImpl(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    return detachInventoryItemInternal(itemId, attachmentPointName, syncCof = true)
}

internal fun ViewerSession.detachInventoryItemInternal(
    itemId: UUID,
    attachmentPointName: String,
    syncCof: Boolean,
    recordOptimisticCofRemoval: Boolean = syncCof,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val inv = _inventory.value
    val wornMatch = allWornWearables().firstOrNull { it.itemId == itemId }
        ?: run {
            val cofId = currentOutfitFolderId()
            val cofLink = cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId }
            val targetId = cofLink?.assetId
            if (targetId != null) allWornWearables().firstOrNull { it.itemId == targetId } else null
        }
    if (wornMatch != null) {
        return takeOffWearableItemResultInternal(wornMatch.itemId)
    }
    val cofId = currentOutfitFolderId()
    val cofLink = cofId
        ?.let { inv.items[it] }
        ?.firstOrNull { it.id == itemId && it.assetType == AT_LINK }
    val targetId = cofLink?.assetId
        ?: inv.findItem(itemId)?.let { inv.linkTargetId(it) }
        ?: itemId
    val knownItem = cofLink
        ?: inv.findItem(itemId)
        ?: (if (targetId != itemId) inv.findItem(targetId) else null)
        ?: cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId || it.assetId == itemId || it.assetId == targetId }
    if (knownItem != null && inv.effectiveAssetType(knownItem) == AT_GESTURE) {
        val gestureName = inv.resolveItem(knownItem).name.ifBlank { knownItem.name }
        val detail = if (gestureName.isNotBlank()) {
            "\"$gestureName\" is a gesture and cannot be detached as an attachment."
        } else {
            "Gestures cannot be detached as attachments."
        }
        return OutfitActionResult.UnsupportedItem(
            assetType = AT_GESTURE,
            detail = detail,
        )
    }
    val selfLocalId = scene.findByFullId(agentId)?.localId
    val liveSceneObj =
        if (selfLocalId != null) {
            scene.findByAttachItemId(targetId, selfLocalId)
                ?: (if (itemId != targetId) scene.findByAttachItemId(itemId, selfLocalId) else null)
        } else {
            null
        }
    if (liveSceneObj?.isTemporaryOnRez == true) {
        return detachSceneObjectInternal(liveSceneObj.localId, attachmentPointName)
    }
    val detachDecision = attachmentRlvaGate.canDetachInventoryItem(
        itemId = itemId,
        targetId = targetId,
        rawPointName = attachmentPointName,
    )
    if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
        _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(detachDecision.reason)
    }
    circuit!!.send(Messages.detachAttachmentIntoInv(agentId, targetId))
    val _ = recordDetachAndSyncCof(
        itemIds = setOf(itemId, targetId),
        syncCof = syncCof,
        cofId = cofId,
        recordOptimisticCofRemovalWithoutSync = recordOptimisticCofRemoval,
        syncAppearanceWhenCofMissing = true,
    )
    val releaseEffects = attachmentRlvaGate.releaseDetachedItem(itemId, targetId)
    dispatchRlvaReleaseEffects(releaseEffects, publishOnlyWhenEnabled = true)
    val detachReason = SystemChatReason.DetachedAttachment
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = detachReason.toDiagnosticEnglish(),
        systemReason = detachReason,
    )
}

internal fun ViewerSession.detachAttachmentsBatchResult(
    includeBody: Boolean,
    includeHuds: Boolean,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    val globalDetachDecision = attachmentRlvaGate.canDetachAllGlobal()
    if (globalDetachDecision is AttachmentRlvaGate.Decision.Blocked) {
        _notices.tryEmit(ViewerNotice.Error(globalDetachDecision.reason, typedReason = globalDetachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(globalDetachDecision.reason)
    }

    val hudOnly = !includeBody && includeHuds
    val inv = _inventory.value
    val cofId = currentOutfitFolderId()
    val wornWearableIds = allWornWearables().map { it.itemId }.toSet()
    val selfObj = scene.findByFullId(agentId)

    val sceneLocalIdsToDetach = ArrayList<Long>()
    val sceneSeenLocalIds = HashSet<Long>()
    val sceneResolvedItemIds = HashSet<UUID>()
    val tempSceneItemIds = HashSet<UUID>()
    val tempSceneFullIds = HashSet<UUID>()
    val lockedItemIds = HashSet<UUID>()
    val skippedHudItemIds = HashSet<UUID>()
    val skippedBodyItemIds = HashSet<UUID>()
    val skippedUnknownItemIds = HashSet<UUID>()
    val detachedTargetIds = LinkedHashSet<UUID>()
    val rlvaReleaseIds = LinkedHashSet<UUID>()
    var skippedRlvaCount = 0
    var skippedHudCount = 0
    var skippedUnknownCount = 0

    if (selfObj != null) {
        val hudRoots = scene.wornHudCandidates(selfObj.localId)
        for (hud in hudRoots) {
            if (!includeHuds) {
                skippedHudCount++
                hud.attachItemId?.let { skippedHudItemIds.add(it) }
                hud.fullId?.let { skippedHudItemIds.add(it) }
                continue
            }
            if (!attachmentRlvaGate.canDetachSceneObject(hud.localId).isAllowed) {
                skippedRlvaCount++
                hud.attachItemId?.let { lockedItemIds.add(it) }
                hud.fullId?.let { lockedItemIds.add(it) }
                continue
            }
            if (sceneSeenLocalIds.add(hud.localId)) {
                sceneLocalIdsToDetach.add(hud.localId)
                if (hud.isTemporaryOnRez) {
                    hud.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        tempSceneItemIds.add(it)
                        rlvaReleaseIds.add(it)
                    }
                    hud.fullId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        val _ = tempSceneFullIds.add(it)
                    }
                } else {
                    hud.attachItemId?.let {
                        sceneResolvedItemIds.add(it)
                        detachedTargetIds.add(it)
                    }
                    hud.fullId?.let {
                        sceneResolvedItemIds.add(it)
                        detachedTargetIds.add(it)
                    }
                }
                rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(hud, hud))
            }
        }

        val bodyAttachments = scene.bodyAttachmentsOf(selfObj.localId)
        for (obj in bodyAttachments) {
            if (obj.parentId != selfObj.localId || obj.attachmentPoint <= 0) continue
            if (!includeBody) {
                obj.attachItemId?.let { skippedBodyItemIds.add(it) }
                obj.fullId?.let { skippedBodyItemIds.add(it) }
                continue
            }
            if (!attachmentRlvaGate.canDetachSceneObject(obj.localId).isAllowed) {
                skippedRlvaCount++
                obj.attachItemId?.let { lockedItemIds.add(it) }
                obj.fullId?.let { lockedItemIds.add(it) }
                continue
            }
            if (sceneSeenLocalIds.add(obj.localId)) {
                sceneLocalIdsToDetach.add(obj.localId)
                if (obj.isTemporaryOnRez) {
                    obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        tempSceneItemIds.add(it)
                        rlvaReleaseIds.add(it)
                    }
                    obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        val _ = tempSceneFullIds.add(it)
                    }
                } else {
                    obj.attachItemId?.let {
                        sceneResolvedItemIds.add(it)
                        detachedTargetIds.add(it)
                    }
                    obj.fullId?.let {
                        sceneResolvedItemIds.add(it)
                        detachedTargetIds.add(it)
                    }
                }
                rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, obj))
            }
        }
    }

    val fallbackItemIdsToDetach = ArrayList<UUID>()
    val fallbackSeenTargets = HashSet<UUID>()
    if (cofId != null) {
        val cofItems = inv.items[cofId].orEmpty()
        for (item in cofItems) {
            if (item.assetType == AT_LINK_FOLDER) continue
            if (!inv.isAttachableItem(item)) continue
            val targetId = inv.linkTargetId(item)
            if (item.id in wornWearableIds ||
                targetId in wornWearableIds ||
                (item.assetId != null && item.assetId in wornWearableIds) ||
                isWearableItem(item, inv) ||
                isBodyPartItem(item, inv)
            ) {
                continue
            }
            if (item.id in tempSceneItemIds || targetId in tempSceneItemIds) {
                continue
            }
            if (item.id in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
                detachedTargetIds.add(item.id)
                detachedTargetIds.add(targetId)
                continue
            }
            if (item.id in lockedItemIds || targetId in lockedItemIds) continue
            if (item.id in skippedHudItemIds || targetId in skippedHudItemIds) continue
            if (item.id in skippedBodyItemIds || targetId in skippedBodyItemIds) continue
            if (item.id in skippedUnknownItemIds || targetId in skippedUnknownItemIds) continue

            when (classifyAttachmentSlot(item.id, targetId)) {
                AttachmentSlotKind.HUD -> {
                    if (!includeHuds) {
                        skippedHudCount++
                        skippedHudItemIds.add(item.id)
                        skippedHudItemIds.add(targetId)
                        continue
                    }
                }

                AttachmentSlotKind.BODY -> {
                    if (!includeBody) {
                        skippedBodyItemIds.add(item.id)
                        skippedBodyItemIds.add(targetId)
                        continue
                    }
                }

                AttachmentSlotKind.UNKNOWN -> {
                    if (!includeBody || !includeHuds) {
                        skippedUnknownCount++
                        skippedUnknownItemIds.add(item.id)
                        skippedUnknownItemIds.add(targetId)
                        continue
                    }
                }
            }
            if (!attachmentRlvaGate.canDetachInventoryItem(item.id, targetId).isAllowed) {
                skippedRlvaCount++
                lockedItemIds.add(item.id)
                lockedItemIds.add(targetId)
                continue
            }
            if (fallbackSeenTargets.add(targetId)) {
                fallbackItemIdsToDetach.add(targetId)
                detachedTargetIds.add(item.id)
                detachedTargetIds.add(targetId)
                rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(item.id, targetId, includeNameFallback = true))
            }
        }
    }

    for (attachedId in attachmentStateReconciler.snapshotAttachedItemIds()) {
        val invItem = inv.findItem(attachedId)
        val targetId = invItem?.let { inv.linkTargetId(it) } ?: attachedId
        if (targetId == Messages.NULL_UUID) continue
        if (invItem?.assetType == AT_LINK_FOLDER) continue
        if (attachedId in wornWearableIds ||
            targetId in wornWearableIds ||
            (
                invItem != null && (
                    (invItem.assetId != null && invItem.assetId in wornWearableIds) ||
                        isWearableItem(invItem, inv) ||
                        isBodyPartItem(invItem, inv)
                    )
                )
        ) {
            continue
        }
        if (attachedId in tempSceneItemIds || targetId in tempSceneItemIds) continue
        if (attachedId in sceneResolvedItemIds || targetId in sceneResolvedItemIds) {
            detachedTargetIds.add(attachedId)
            detachedTargetIds.add(targetId)
            continue
        }
        if (attachedId in lockedItemIds || targetId in lockedItemIds) continue
        if (attachedId in skippedHudItemIds || targetId in skippedHudItemIds) continue
        if (attachedId in skippedBodyItemIds || targetId in skippedBodyItemIds) continue
        if (attachedId in skippedUnknownItemIds || targetId in skippedUnknownItemIds) continue
        if (targetId in fallbackSeenTargets) continue

        when (classifyAttachmentSlot(attachedId, targetId)) {
            AttachmentSlotKind.HUD -> {
                if (!includeHuds) {
                    skippedHudCount++
                    skippedHudItemIds.add(attachedId)
                    skippedHudItemIds.add(targetId)
                    continue
                }
            }

            AttachmentSlotKind.BODY -> {
                if (!includeBody) {
                    skippedBodyItemIds.add(attachedId)
                    skippedBodyItemIds.add(targetId)
                    continue
                }
            }

            AttachmentSlotKind.UNKNOWN -> {
                if (!includeBody || !includeHuds) {
                    skippedUnknownCount++
                    skippedUnknownItemIds.add(attachedId)
                    skippedUnknownItemIds.add(targetId)
                    continue
                }
            }
        }
        if (!attachmentRlvaGate.canDetachInventoryItem(attachedId, targetId).isAllowed) {
            skippedRlvaCount++
            lockedItemIds.add(attachedId)
            lockedItemIds.add(targetId)
            continue
        }
        if (fallbackSeenTargets.add(targetId)) {
            fallbackItemIdsToDetach.add(targetId)
            detachedTargetIds.add(attachedId)
            detachedTargetIds.add(targetId)
            rlvaReleaseIds.addAll(attachmentRlvaGate.collectObjectIdsForItem(attachedId, targetId, includeNameFallback = true))
        }
    }

    val detachedCount = sceneLocalIdsToDetach.size + fallbackItemIdsToDetach.size
    if (detachedCount == 0) {
        if (skippedRlvaCount > 0) {
            val msg = if (hudOnly) {
                "All worn HUDs are restricted by RLVa ($skippedRlvaCount locked)"
            } else {
                "All worn attachments are restricted by RLVa ($skippedRlvaCount locked)"
            }
            _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaAllAttachmentsRestricted(skippedRlvaCount)))
            return OutfitActionResult.BlockedByRlva(msg)
        }
        if (skippedUnknownCount > 0) {
            val unresolvedWord = if (skippedUnknownCount == 1) "unresolved attachment" else "unresolved attachments"
            val msg = when {
                hudOnly ->
                    "No confirmed HUDs are currently worn ($skippedUnknownCount $unresolvedWord could not be verified yet)."

                skippedHudCount > 0 ->
                    "Only HUD attachments and $skippedUnknownCount $unresolvedWord are currently worn."

                else ->
                    "No confirmed body attachments are currently worn ($skippedUnknownCount $unresolvedWord skipped)."
            }
            return OutfitActionResult.NotWorn(msg)
        }
        if (skippedHudCount > 0) {
            return OutfitActionResult.NotWorn("Only HUD attachments are currently worn.")
        }
        return OutfitActionResult.NotWorn(
            if (hudOnly) "No HUDs are currently worn." else "No attachments are currently worn.",
        )
    }

    val c = circuit!!
    for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
        c.send(Messages.objectDetach(agentId, sessionId, chunk))
    }
    for (targetId in fallbackItemIdsToDetach) {
        c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
    }

    if (detachedTargetIds.isNotEmpty()) {
        val _ = recordDetachAndSyncCof(
            itemIds = detachedTargetIds,
            syncCof = true,
            cofId = cofId,
            syncAppearanceWhenCofMissing = true,
        )
    }
    if (tempSceneItemIds.isNotEmpty()) {
        val _ = recordDetachAndSyncCof(
            itemIds = tempSceneItemIds,
            syncCof = false,
            cofId = cofId,
        )
    }
    if (sceneLocalIdsToDetach.isNotEmpty() || tempSceneFullIds.isNotEmpty()) {
        attachmentStateReconciler.recordDetach(
            idsToClear = tempSceneFullIds,
            recordOptimisticCofRemoval = false,
            localIdsToClear = sceneLocalIdsToDetach,
        )
    }
    if (rlvaReleaseIds.isNotEmpty()) {
        releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    } else if (rlva.enabled) {
        publishRlvaRestrictionsState()
    }

    val detachBatchReason = SystemChatReason.DetachedBatch(
        detachedCount = detachedCount,
        scope = if (hudOnly) DetachBatchKind.HUDS else DetachBatchKind.ALL_ATTACHMENTS,
        skippedRlvaCount = skippedRlvaCount,
        skippedUnknownCount = skippedUnknownCount,
    )
    val detail = detachBatchReason.toDiagnosticEnglish()
    system(detachBatchReason)
    val detachedLocalIds = sceneLocalIdsToDetach.toSet()
    val detachedItemIds = (detachedTargetIds + tempSceneItemIds)
        .filterTo(LinkedHashSet()) { it != Messages.NULL_UUID }
    return OutfitActionResult.Success(
        itemCount = detachedCount,
        detail = detail,
        systemReason = detachBatchReason,
        detachedLocalIds = detachedLocalIds,
        detachedItemIds = detachedItemIds,
    )
}

/**
 * Attach a rezzed world object by [localId] to [attachmentPt] via `ObjectAttach` (Low 112),
 * returning a typed [OutfitActionResult].
 * Enforces connection state, the outfit mutation busy lock, target validation (rejecting avatars
 * and already-worn attachments), RLVa `@addoutfit` / `@detach` restrictions, and the
 * [AttachmentOccupancySnapshot.MAX_ATTACHMENTS] (38) attachment cap before sending `ObjectAttach`.
 * When [add] is true, sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG]) so existing items on the
 * target point remain worn.
 */
internal fun ViewerSession.attachWorldObjectResultImpl(
    localId: Long,
    attachmentPt: Int = 0,
    add: Boolean = true,
    rotation: Quat = Quat.IDENTITY,
): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    val target = when (val resolution = resolveWorldObjectTargetResult(localId, "attach")) {
        is WorldObjectTargetResolution.Resolved -> resolution.target
        is WorldObjectTargetResolution.Rejected -> return OutfitActionResult.Failed(resolution.reason).withNoticeAlreadyEmitted()
    }
    val basePt = attachmentPt and 0x7F
    val worldObj = target.obj
    val targetLocalId = target.localId
    val attachDecision = attachmentRlvaGate.canAttachWorldObject(
        localId = targetLocalId,
        worldObj = worldObj,
        intent = AttachmentRlvaGate.AttachIntent.from(attachmentPt = basePt, add = add),
    )
    if (attachDecision is AttachmentRlvaGate.Decision.Blocked) {
        val _ = _notices.tryEmit(ViewerNotice.Error(attachDecision.reason, typedReason = attachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(attachDecision.reason).withNoticeAlreadyEmitted()
    }
    val effectiveReplacePt = if (!add) {
        if (basePt > 0) {
            basePt
        } else {
            worldObj?.attachmentPoint?.takeIf { it > 0 }
                ?: worldObj?.attachItemId?.let { attachmentStateReconciler.resolvePointId(it, scene, selfId) }
                ?: 0
        }
    } else {
        0
    }
    val occupancy = attachmentOccupancySnapshot()
    val worldAttachItemId = worldObj?.attachItemId
    val alreadyWorn = worldAttachItemId != null && (
        occupancy.slots.any { slot -> slot.items.any { !it.isTemporary && it.itemId == worldAttachItemId } } ||
            occupancy.unknownPointItems.any { !it.isTemporary && it.itemId == worldAttachItemId }
        )
    val displacedCount = if (!add && effectiveReplacePt > 0) {
        occupancy.slotsByPointId[effectiveReplacePt]?.items.orEmpty().count {
            it.isTemporary || it.itemId != worldAttachItemId
        }
    } else {
        0
    }
    val projectedCount = if (alreadyWorn) {
        occupancy.totalWorn - displacedCount
    } else {
        occupancy.totalWorn - displacedCount + 1
    }
    val deferCapToSimulator = !add && effectiveReplacePt == 0
    if (!alreadyWorn && !deferCapToSimulator && projectedCount > AttachmentOccupancySnapshot.MAX_ATTACHMENTS) {
        val displayLabel = worldObj?.let { obj ->
            objectPropertiesFor(obj.localId, obj.fullId)?.name?.takeIf { it.isNotBlank() }
        } ?: "world object #$targetLocalId"
        val msg = "Attachment limit reached (${occupancy.totalWorn} / ${AttachmentOccupancySnapshot.MAX_ATTACHMENTS}). Detach an item before adding \"$displayLabel\"."
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                msg,
                typedReason = SessionNoticeReason.AttachmentLimitReached(
                    currentCount = occupancy.totalWorn,
                    maxCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
                ),
            ),
        )
        return OutfitActionResult.AttachmentLimitReached(
            currentCount = occupancy.totalWorn,
            maxCount = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            detail = msg,
        ).withNoticeAlreadyEmitted()
    }
    val wirePt = if (add) (basePt or Messages.ATTACHMENT_ADD_FLAG) else basePt
    circuit!!.send(
        Messages.objectAttach(
            agentId = agentId,
            sessionId = sessionId,
            localIds = listOf(targetLocalId),
            attachmentPt = wirePt,
            rotationX = rotation.x,
            rotationY = rotation.y,
            rotationZ = rotation.z,
        ),
    )
    attachmentStateReconciler.recordWorldAttach(
        localId = targetLocalId,
        fullId = worldObj?.fullId,
        replace = !add,
    )
    val reason = SystemChatReason.AttachingWorldObject(targetLocalId)
    system(reason)
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = reason.toDiagnosticEnglish(),
        systemReason = reason,
    )
}

/**
 * Attach a rezzed world object by [localId] to [attachmentPt] via `ObjectAttach` (Low 112).
 * When [add] is true, sets bit `0x80` ([Messages.ATTACHMENT_ADD_FLAG]) so existing items on the
 * target point remain worn. Respects RLVa `@addoutfit` / `@detach` restrictions, the outfit
 * mutation busy lock, and the 38-attachment cap via [attachWorldObjectResult].
 */
internal fun ViewerSession.attachWorldObjectImpl(
    localId: Long,
    attachmentPt: Int = 0,
    add: Boolean = true,
    rotation: Quat = Quat.IDENTITY,
): Boolean {
    requireConnected()
    return attachWorldObjectResult(localId, attachmentPt, add, rotation).isSuccess
}

/**
 * Detach a worn scene attachment by [localId] via `ObjectDetach` (Low 113).
 * Resolves linkset child prims to their attachment root, enforces the outfit mutation busy lock
 * and RLVa `@detach` via [detachWornObjectResult], and removes any matching Current Outfit Folder
 * link when [SimObject.attachItemId] is present.
 */
internal fun ViewerSession.detachSceneObjectImpl(localId: Long): Boolean {
    requireConnected()
    return detachWornObjectResult(localId, attachmentPointName = "").isSuccess
}

/**
 * Detach a worn attachment (such as a HUD) directly by [localId] without blocking on
 * synchronous inventory fetches, returning a typed [OutfitActionResult]. Routes through the
 * unified scene detach flow to enforce connection state and RLVa `@detach` rules (including
 * normalized point aliases) and clean up worn tracking, RLVa locks, and Current Outfit Folder
 * links.
 */
internal fun ViewerSession.detachWornObjectResultImpl(localId: Long, attachmentPointName: String = ""): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    return detachSceneObjectInternal(localId, attachmentPointName)
}

/**
 * Detach a worn attachment (such as a HUD) directly by [localId] without blocking on
 * synchronous inventory fetches. Routes through the unified scene detach flow to enforce
 * RLVa `@detach` rules (including normalized point aliases) and clean up worn tracking,
 * RLVa locks, and Current Outfit Folder links.
 */
internal fun ViewerSession.detachWornObjectImpl(localId: Long, attachmentPointName: String = ""): Boolean {
    requireConnected()
    return detachWornObjectResult(localId, attachmentPointName).isSuccess
}

/**
 * Drop a worn scene attachment onto land by [localId] via `ObjectDrop` (Low 114).
 * Resolves linkset child prims to their attachment root, rejects temporary attachments, and
 * enforces RLVa `@detach` and `@rez` restrictions without optimistically mutating outfit state.
 */
internal fun ViewerSession.dropSceneObjectImpl(localId: Long): Boolean {
    requireConnected()
    return dropWornObjectResult(localId, attachmentPointName = "").isSuccess
}

/**
 * Drop a worn attachment onto land by [localId] via `ObjectDrop` (Low 114), returning a typed
 * [OutfitActionResult]. Resolves linkset child prims to their attachment root, rejects
 * temporary attachments, enforces connection state, outfit mutation busy guard, and RLVa
 * `@detach` / `@rez` rules, and defers worn tracking, RLVa lock release, and Current Outfit
 * Folder cleanup until the simulator confirms reparenting to ground.
 */
internal fun ViewerSession.dropWornObjectResultImpl(localId: Long, attachmentPointName: String = ""): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    return dropSceneObjectInternal(localId, attachmentPointName)
}

/**
 * Drop a worn attachment identified by inventory [itemId] (or Current Outfit Folder link ID)
 * onto land via `ObjectDrop` (Low 114), returning a typed [OutfitActionResult].
 * Rejects wearables, gestures, non-worn items, temporary attachments, and RLVa `@detach` /
 * `@rez` restrictions, and waits for simulator confirmation before clearing outfit state.
 */
internal fun ViewerSession.dropInventoryItemResultImpl(itemId: UUID, attachmentPointName: String = ""): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    outfitMutationBusyResult()?.let { return it }
    val inv = _inventory.value
    val wornMatch = allWornWearables().firstOrNull { it.itemId == itemId }
        ?: run {
            val cofId = currentOutfitFolderId()
            val cofLink = cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId }
            val targetId = cofLink?.assetId
            if (targetId != null) allWornWearables().firstOrNull { it.itemId == targetId } else null
        }
    if (wornMatch != null) {
        return OutfitActionResult.UnsupportedItem(
            detail = "Clothing and body parts cannot be dropped onto land.",
        )
    }
    val cofId = currentOutfitFolderId()
    val cofLink = cofId
        ?.let { inv.items[it] }
        ?.firstOrNull { it.id == itemId && it.assetType == AT_LINK }
    val targetId = cofLink?.assetId
        ?: inv.findItem(itemId)?.let { inv.linkTargetId(it) }
        ?: itemId
    val knownItem = cofLink
        ?: inv.findItem(itemId)
        ?: (if (targetId != itemId) inv.findItem(targetId) else null)
        ?: cofId?.let { inv.items[it] }?.firstOrNull { it.id == itemId || it.assetId == itemId || it.assetId == targetId }
    if (knownItem != null && inv.effectiveAssetType(knownItem) == AT_GESTURE) {
        val gestureName = inv.resolveItem(knownItem).name.ifBlank { knownItem.name }
        val detail = if (gestureName.isNotBlank()) {
            "\"$gestureName\" is a gesture and cannot be dropped onto land."
        } else {
            "Gestures cannot be dropped onto land."
        }
        return OutfitActionResult.UnsupportedItem(
            assetType = AT_GESTURE,
            detail = detail,
        )
    }
    val selfLocalId = scene.findByFullId(agentId)?.localId
    val liveSceneObj =
        if (selfLocalId != null) {
            scene.findByAttachItemId(targetId, selfLocalId)
                ?: (if (itemId != targetId) scene.findByAttachItemId(itemId, selfLocalId) else null)
        } else {
            null
        }
    if (liveSceneObj == null) {
        return OutfitActionResult.NotWorn("Attachment is not currently worn in this region.")
    }
    return dropSceneObjectInternal(liveSceneObj.localId, attachmentPointName)
}

private fun ViewerSession.dropSceneObjectInternal(localId: Long, attachmentPointName: String): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val obj = scene.get(localId)
    val root = obj?.let { scene.attachmentRoot(it) } ?: obj
    val selfLocalId = scene.findByFullId(agentId)?.localId
    if (
        root == null ||
        root.parentId == 0L ||
        root.attachmentPoint <= 0 ||
        (selfLocalId != null && root.parentId != selfLocalId)
    ) {
        return OutfitActionResult.NotWorn("Attachment is not currently worn in this region.")
    }
    val targetLocalId = root.localId
    val isTemporary = root.isTemporaryOnRez || obj?.isTemporaryOnRez == true
    if (isTemporary) {
        val msg = "Temporary attachments cannot be dropped onto land."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.TemporaryAttachmentCannotBeDropped))
        return OutfitActionResult.UnsupportedItem(detail = msg)
    }
    val detachDecision = attachmentRlvaGate.canDetachSceneObject(localId, attachmentPointName)
    if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
        _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(detachDecision.reason)
    }
    if (!rlva.canRez()) {
        val msg = "Rezzing objects is blocked by RLVa restrictions."
        _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.RlvaRezRestricted))
        return OutfitActionResult.BlockedByRlva(msg)
    }
    circuit!!.send(Messages.objectDrop(agentId, sessionId, listOf(targetLocalId)))
    system(SystemChatReason.DroppingSceneObject(targetLocalId))
    val dropReason = SystemChatReason.DropRequestedForWornObject(targetLocalId)
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = dropReason.toDiagnosticEnglish(),
        systemReason = dropReason,
    )
}

internal fun ViewerSession.detachSceneObjectInternal(localId: Long, attachmentPointName: String): OutfitActionResult {
    if (!isConnectedForOutfitAction()) {
        _notices.tryEmit(ViewerNotice.Error("Not connected to Second Life", typedReason = SessionNoticeReason.NotConnected))
        return OutfitActionResult.NotConnected
    }
    val obj = scene.get(localId)
    val root = obj?.let { scene.attachmentRoot(it) } ?: obj
    val targetLocalId = root?.localId ?: localId
    val isTemporary = root?.isTemporaryOnRez == true || obj?.isTemporaryOnRez == true
    val detachDecision = attachmentRlvaGate.canDetachSceneObject(localId, attachmentPointName)
    if (detachDecision is AttachmentRlvaGate.Decision.Blocked) {
        val _ = _notices.tryEmit(ViewerNotice.Error(detachDecision.reason, typedReason = detachDecision.typedReason))
        return OutfitActionResult.BlockedByRlva(detachDecision.reason).withNoticeAlreadyEmitted()
    }
    circuit!!.send(Messages.objectDetach(agentId, sessionId, listOf(targetLocalId)))
    val attachItemId = (root?.attachItemId ?: obj?.attachItemId)?.takeUnless { it == Messages.NULL_UUID }
    val detachLocalIds = buildSet {
        if (targetLocalId > 0L) add(targetLocalId)
        if (localId > 0L) add(localId)
    }
    val detachObjectFullIds = buildSet {
        root?.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { add(it) }
        obj?.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { add(it) }
    }
    val rlvaReleaseIds = LinkedHashSet<UUID>(attachmentRlvaGate.collectObjectIdsForSceneObject(obj, root))
    if (attachItemId != null && !isTemporary) {
        val idsToClear = recordDetachAndSyncCof(
            itemIds = setOf(attachItemId),
            syncCof = true,
            localIdsToClear = detachLocalIds,
        )
        if (detachObjectFullIds.isNotEmpty()) {
            attachmentStateReconciler.recordDetach(
                idsToClear = detachObjectFullIds,
                recordOptimisticCofRemoval = false,
                localIdsToClear = detachLocalIds,
            )
        }
        val _ = rlvaReleaseIds.addAll(idsToClear)
    } else {
        val nonCofDetachIds = LinkedHashSet<UUID>(detachObjectFullIds)
        if (attachItemId != null) {
            val expanded = expandAttachmentItemIds(setOf(attachItemId))
            val _ = nonCofDetachIds.addAll(expanded)
            val _ = rlvaReleaseIds.addAll(expanded)
        }
        attachmentStateReconciler.recordDetach(
            idsToClear = nonCofDetachIds,
            recordOptimisticCofRemoval = false,
            localIdsToClear = detachLocalIds,
        )
    }
    if (rlvaReleaseIds.isNotEmpty()) {
        releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    } else if (rlva.enabled) {
        publishRlvaRestrictionsState()
    }
    system(SystemChatReason.DetachingSceneObject(targetLocalId))
    val detachedReason = SystemChatReason.DetachedWornObject(targetLocalId)
    return OutfitActionResult.Success(
        itemCount = 1,
        detail = detachedReason.toDiagnosticEnglish(),
        systemReason = detachedReason,
    )
}

internal fun ViewerSession.recordDetachAndSyncCof(
    itemIds: Set<UUID>,
    syncCof: Boolean,
    cofId: UUID? = currentOutfitFolderId(),
    recordOptimisticCofRemovalWithoutSync: Boolean = false,
    syncAppearanceWhenCofMissing: Boolean = false,
    localIdsToClear: Collection<Long> = emptyList(),
): Set<UUID> {
    val idsToClear = expandAttachmentItemIds(itemIds)
    if (idsToClear.isEmpty() && localIdsToClear.isEmpty()) return emptySet()
    val targetCofId = if (syncCof) cofId else null
    val recordOptimistic = targetCofId != null || (!syncCof && recordOptimisticCofRemovalWithoutSync && cofId != null)
    attachmentStateReconciler.recordDetach(
        idsToClear = idsToClear,
        recordOptimisticCofRemoval = recordOptimistic,
        localIdsToClear = localIdsToClear,
    )
    if (idsToClear.isEmpty()) return emptySet()
    if (targetCofId != null) {
        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
            val _ = cofCoordinator.removeLinksMatching(targetCofId, idsToClear)
        }
    } else if (syncCof) {
        attachmentStateReconciler.enqueueDeferredCofRemovals(idsToClear)
        if (syncAppearanceWhenCofMissing) {
            syncAppearanceToGrid()
        }
    }
    return idsToClear
}

internal fun ViewerSession.expandAttachmentItemIds(itemIds: Set<UUID>): Set<UUID> {
    if (itemIds.isEmpty()) return emptySet()
    val cofId = currentOutfitFolderId() ?: return LinkedHashSet(itemIds)
    val cofLinks = _inventory.value.items[cofId].orEmpty().map { entry ->
        entry.id to entry.assetId.takeIf { entry.assetType == AT_LINK }
    }
    return expandAttachmentItemIdsWithCofLinks(itemIds, cofLinks)
}

internal fun ViewerSession.findDisplacedAttachmentItemIds(pointId: Int, excludeIds: Set<UUID>): Set<UUID> {
    val raw = attachmentStateReconciler.itemIdsAtPoint(pointId, scene, selfId)
    if (raw.isEmpty()) return emptySet()
    val expandedExclude = expandAttachmentItemIds(excludeIds)
    val expanded = expandAttachmentItemIds(raw)
    return expanded.filterNotTo(LinkedHashSet()) { it in expandedExclude }
}

/** Read-only snapshot of local avatar attachment occupancy across all 55 positive points (47 body + 8 HUD). */
fun ViewerSession.attachmentOccupancySnapshot(): AttachmentOccupancySnapshot {
    val inv = _inventory.value
    val cofId = currentOutfitFolderId()
    val cofTargetByLinkId = HashMap<UUID, UUID>()
    val cofNameByTargetId = HashMap<UUID, String>()
    if (cofId != null) {
        for (entry in inv.items[cofId].orEmpty()) {
            if (entry.assetType == AT_LINK) {
                val target = entry.assetId
                if (target != null && target != Messages.NULL_UUID) {
                    cofTargetByLinkId[entry.id] = target
                    if (entry.name.isNotBlank() && target !in cofNameByTargetId) {
                        cofNameByTargetId[target] = entry.name
                    }
                }
            }
        }
    }

    fun canonicalId(id: UUID): UUID = cofTargetByLinkId[id]
        ?: inv.findItem(id)?.let { inv.linkTargetId(it) }
        ?: id

    val myLocalId = WornAttachmentTracker.selfAvatarLocalId(scene, selfId)
    val liveObjByCanonicalId = HashMap<UUID, SimObject>()
    val temporaryCanonicalIds = HashSet<UUID>()
    if (myLocalId != null) {
        for (obj in scene.bodyAttachmentsOf(myLocalId)) {
            if (attachmentStateReconciler.isRecentlyDetachedSceneObject(obj)) continue
            val rawAttachId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
            val cid = canonicalId(rawAttachId)
            if (attachmentStateReconciler.isRecentlyDetached(cid)) continue
            if (obj.isTemporaryOnRez) {
                val _ = temporaryCanonicalIds.add(cid)
            } else {
                liveObjByCanonicalId[cid] = obj
            }
        }
        for (obj in scene.wornHudCandidates(myLocalId)) {
            if (attachmentStateReconciler.isRecentlyDetachedSceneObject(obj)) continue
            val rawAttachId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
            val cid = canonicalId(rawAttachId)
            if (attachmentStateReconciler.isRecentlyDetached(cid)) continue
            if (obj.isTemporaryOnRez) {
                val _ = temporaryCanonicalIds.add(cid)
            } else {
                liveObjByCanonicalId[cid] = obj
            }
        }
    }

    fun resolveEntry(cid: UUID): OccupiedAttachmentEntry {
        val liveObj = liveObjByCanonicalId[cid]
        val name = inv.findItem(cid)?.name?.takeIf { it.isNotBlank() }
            ?: cofNameByTargetId[cid]?.takeIf { it.isNotBlank() }
            ?: "Attachment"
        return OccupiedAttachmentEntry(
            itemId = cid,
            name = name,
            localId = liveObj?.localId,
            isTemporary = false,
        )
    }

    fun syntheticTemporaryKey(localId: Long): UUID = UUID.nameUUIDFromBytes("temp-attachment:$localId".toByteArray(Charsets.UTF_8))

    fun resolveTemporaryEntry(
        obj: SimObject,
        existingKeys: Set<UUID>,
    ): OccupiedAttachmentEntry {
        val rawAttachId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
        val canonicalAttachId = rawAttachId?.let(::canonicalId)?.takeUnless { it == Messages.NULL_UUID }
        val fullId = obj.fullId?.takeUnless { it == Messages.NULL_UUID }
        val preferredKey = canonicalAttachId ?: fullId ?: syntheticTemporaryKey(obj.localId)
        val entryKey = when {
            preferredKey !in existingKeys -> preferredKey
            fullId != null && fullId !in existingKeys -> fullId
            else -> syntheticTemporaryKey(obj.localId)
        }
        val invName = canonicalAttachId?.let { cid ->
            inv.findItem(cid)?.name?.takeIf { it.isNotBlank() }
                ?: cofNameByTargetId[cid]?.takeIf { it.isNotBlank() }
        }
        val propName = fullId
            ?.let { objectPropertiesBacking[it]?.name ?: _objectProperties.value[it]?.name }
            ?.takeIf { it.isNotBlank() }
        val name = invName ?: propName ?: "Temporary Attachment"
        return OccupiedAttachmentEntry(
            itemId = entryKey,
            name = name,
            localId = obj.localId,
            isTemporary = true,
        )
    }

    val placedEntryKeys = LinkedHashSet<UUID>()
    val slots = ArrayList<AttachmentSlotOccupancy>(AttachmentPoint.ALL.size)
    for (pt in AttachmentPoint.ALL) {
        val rawIds = attachmentStateReconciler.itemIdsAtPoint(pt.id, scene, selfId)
        val entriesByKey = LinkedHashMap<UUID, OccupiedAttachmentEntry>()
        for (rawId in rawIds) {
            if (rawId == Messages.NULL_UUID || attachmentStateReconciler.isRecentlyDetached(rawId)) continue
            val cid = canonicalId(rawId)
            if (cid == Messages.NULL_UUID || cid in temporaryCanonicalIds || attachmentStateReconciler.isRecentlyDetached(cid)) continue
            if (cid !in entriesByKey) {
                entriesByKey[cid] = resolveEntry(cid)
                val _ = placedEntryKeys.add(cid)
            }
        }
        for (tempObj in attachmentStateReconciler.temporaryObjectsAtPoint(pt.id, scene, selfId)) {
            val rawTempAttachId = tempObj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
            if (rawTempAttachId != null && attachmentStateReconciler.isRecentlyDetached(canonicalId(rawTempAttachId))) {
                continue
            }
            val entry = resolveTemporaryEntry(tempObj, placedEntryKeys)
            entriesByKey[entry.itemId] = entry
            val _ = placedEntryKeys.add(entry.itemId)
        }
        val _ = slots.add(
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = AttachmentPoints.nameOf(pt.id),
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = entriesByKey.values.toList(),
            ),
        )
    }

    val unknownByCanonicalId = LinkedHashMap<UUID, OccupiedAttachmentEntry>()
    for (rawId in attachmentStateReconciler.snapshotAttachedItemIds()) {
        if (rawId == Messages.NULL_UUID || attachmentStateReconciler.isRecentlyDetached(rawId)) continue
        val cid = canonicalId(rawId)
        if (cid == Messages.NULL_UUID || cid in placedEntryKeys || cid in temporaryCanonicalIds || attachmentStateReconciler.isRecentlyDetached(cid)) continue
        if (cid !in unknownByCanonicalId) {
            unknownByCanonicalId[cid] = resolveEntry(cid)
            val _ = placedEntryKeys.add(cid)
        }
    }

    return AttachmentOccupancySnapshot(
        totalWorn = placedEntryKeys.size,
        maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
        slots = slots,
        unknownPointItems = unknownByCanonicalId.values.toList(),
    )
}

/** Preflight conflict and 38-item cap preview for attaching [item] at [attachmentPt] in Add or Replace mode. */
fun ViewerSession.previewAttachConflict(
    item: InventoryItem,
    attachmentPt: Int = 0,
    add: Boolean = (attachmentPt and Messages.ATTACHMENT_ADD_FLAG) != 0,
): AttachConflictPreview {
    val inv = _inventory.value
    val resolvedTargetId = inv.linkTargetId(item)
    val snapshot = attachmentOccupancySnapshot()
    val alreadyWorn = snapshot.slots.any { slot ->
        slot.items.any { !it.isTemporary && (it.itemId == resolvedTargetId || it.itemId == item.id) }
    } || snapshot.unknownPointItems.any {
        !it.isTemporary && (it.itemId == resolvedTargetId || it.itemId == item.id)
    }
    val basePt = attachmentPt and 0x7F
    val effectivePointId = if (basePt > 0) {
        basePt
    } else {
        attachmentStateReconciler.resolveKnownPointId(setOf(resolvedTargetId, item.id), scene, selfId) ?: 0
    }
    val targetPointName = effectivePointId.takeIf { it > 0 }?.let(AttachmentPoints::nameOf)
    val displacedItems = if (!add && effectivePointId > 0) {
        snapshot.slotsByPointId[effectivePointId]?.items.orEmpty().filterNot {
            !it.isTemporary && (it.itemId == resolvedTargetId || it.itemId == item.id)
        }
    } else {
        emptyList()
    }
    val projectedWornCount = if (alreadyWorn) {
        (snapshot.totalWorn - displacedItems.size).coerceAtLeast(1)
    } else {
        (snapshot.totalWorn - displacedItems.size + 1).coerceAtLeast(1)
    }
    val deferCapToSimulator = !add && effectivePointId == 0
    val exceedsAttachmentCap = !alreadyWorn && !deferCapToSimulator && projectedWornCount > snapshot.maxAttachments
    return AttachConflictPreview(
        item = item,
        resolvedTargetId = resolvedTargetId,
        targetPointId = effectivePointId,
        targetPointName = targetPointName,
        add = add,
        currentWornCount = snapshot.totalWorn,
        maxAttachments = snapshot.maxAttachments,
        projectedWornCount = projectedWornCount,
        alreadyWorn = alreadyWorn,
        displacedItems = displacedItems,
        exceedsAttachmentCap = exceedsAttachmentCap,
    )
}

private fun ViewerSession.canProcessSimulatorAttachmentLifecycle(): Boolean = run {
    _state.value == ConnectionState.CONNECTED &&
        !teleportOrHandoffInFlight() &&
        !teleportInFlight &&
        !transportRecoveryCoordinator.isActive
}

private fun ViewerSession.canMutateCofFromSimulatorLifecycle(): Boolean = run {
    canProcessSimulatorAttachmentLifecycle() &&
        !attachmentStateReconciler.hasActiveRegionTransition()
}

internal fun ViewerSession.scheduleRegionTransitionAttachmentReconcile(epoch: Long) {
    val graceMs = regionTransitionAttachmentGraceMs
    if (graceMs <= 0L) return
    val job = scope.launch {
        delay(graceMs)
        val outcome = attachmentStateReconciler.onTransitionGraceTimeout(
            epoch = epoch,
            scene = scene,
            selfId = selfId,
            expandIds = ::expandAttachmentItemIds,
        )
        applyTransitionReconcileOutcome(outcome)
    }
    regionTransitionReconcileJob.getAndSet(job)?.cancel()
}

internal fun ViewerSession.applyTransitionReconcileOutcome(outcome: AttachmentStateReconciler.TransitionReconcileResult) {
    if (!outcome.completed) return
    val completedEpoch = outcome.completedEpoch ?: return
    if (!attachmentStateReconciler.isCurrentCompletedTransition(completedEpoch)) return
    regionTransitionReconcileJob.getAndSet(null)?.cancel()
    if (outcome.rlvaReleaseIds.isNotEmpty()) {
        releaseRlvaObjectsAndDispatch(outcome.rlvaReleaseIds, publishOnlyWhenEnabled = true)
    }
    // Keep deferred COF links intact. A transition result is not an authorization to
    // delete later: queued mutation, COF fetch, AIS retries and UDP fallback can cross
    // a reattach or session handoff. Only explicit/current-region detach paths may
    // mutate COF until an end-to-end guarded deletion lease is available.
}

internal fun ViewerSession.flushDeferredCofRemovals(additionalItemIds: Set<UUID> = emptySet()) {
    if (additionalItemIds.isNotEmpty()) {
        attachmentStateReconciler.enqueueDeferredCofRemovals(additionalItemIds)
    }
    if (!attachmentStateReconciler.hasPendingDeferredCofRemovals()) return
    if (!canMutateCofFromSimulatorLifecycle()) return
    val cofId = currentOutfitFolderId() ?: return
    val candidateItemIds = attachmentStateReconciler.drainDeferredCofRemovals()
    if (candidateItemIds.isEmpty()) return

    val inv = _inventory.value
    val cofLoaded = cofId in inv.loaded
    val selfLocalId = agentIdBacking?.let { scene.findByFullId(it)?.localId }
    val wornIds = attachmentStateReconciler.snapshotAttachedItemIds()
    val visited = HashSet<UUID>()
    val cofIdsToRemove = LinkedHashSet<UUID>()
    for (itemId in candidateItemIds) {
        if (itemId in visited) continue
        val expanded = expandAttachmentItemIds(setOf(itemId))
        visited.addAll(expanded)
        val stillWorn = expanded.any { id ->
            id in wornIds ||
                (
                    selfLocalId != null &&
                        scene.findByAttachItemId(id, ownerLocalId = selfLocalId)?.let { obj ->
                            !obj.isTemporaryOnRez && obj.parentId == selfLocalId && obj.attachmentPoint > 0
                        } == true
                    )
        }
        if (stillWorn) continue
        val alreadyRemovedOptimistically = expanded.any {
            attachmentStateReconciler.consumeOptimisticCofRemoval(it)
        }
        if (!alreadyRemovedOptimistically && (!cofLoaded || expanded.any { isItemLinkedInCof(cofId, it) })) {
            cofIdsToRemove.addAll(expanded)
        }
    }
    if (cofIdsToRemove.isNotEmpty()) {
        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
            val _ = cofCoordinator.removeLinksMatching(cofId, cofIdsToRemove)
        }
    }
}

internal fun ViewerSession.reconcileAttachmentLifecycle() {
    val selfId = agentIdBacking ?: return
    val ownerLocalId = scene.findByFullId(selfId)?.localId ?: return
    val canProcessLifecycle = canProcessSimulatorAttachmentLifecycle()
    val events = attachmentStateReconciler.collectLifecycleEventsForReconcile(scene, ownerLocalId, canProcessLifecycle)
    var rlvaChanged = false
    val rlvaReleaseIds = LinkedHashSet<UUID>()
    val pendingCofRemovals = ArrayList<Pair<UUID, Set<UUID>>>()
    val canMutateCof = canProcessLifecycle && !attachmentStateReconciler.hasActiveRegionTransition()
    val cofId = currentOutfitFolderId()

    for (event in events) {
        when (event) {
            is SceneStore.AttachmentLifecycleEvent.Attached -> {
                if (event.isTemporary) {
                    val provisionalIds = LinkedHashSet<UUID>()
                    event.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { provisionalIds.add(it) }
                    event.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        provisionalIds.addAll(expandAttachmentItemIds(setOf(it)))
                    }
                    val provisionalLocalIds = if (event.localId > 0L) setOf(event.localId) else emptySet()
                    if (provisionalIds.isNotEmpty() || provisionalLocalIds.isNotEmpty()) {
                        attachmentStateReconciler.onSimulatorDetached(
                            idsToClear = provisionalIds,
                            localIdsToClear = provisionalLocalIds,
                        )
                    }
                    continue
                }
                val attachItemId = event.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
                attachmentStateReconciler.onSimulatorAttached(
                    attachItemId = attachItemId,
                    fullId = event.fullId,
                    attachmentPoint = event.attachmentPoint,
                    localId = event.localId,
                    expandIds = ::expandAttachmentItemIds,
                )
                if (canProcessLifecycle && event.attachmentPoint > 0) {
                    val expandedAttachedIds = expandAttachmentItemIds(setOf(attachItemId))
                    val replaceMatches = attachmentStateReconciler.consumePendingUnknownPointReplaceMatches(
                        attachItemIds = expandedAttachedIds,
                        attachmentPoint = event.attachmentPoint,
                    )
                    if (replaceMatches.isNotEmpty()) {
                        if (detachPreBatchDisplacedAttachmentsOnConfirm(
                                ownerLocalId = ownerLocalId,
                                matches = replaceMatches,
                                cofId = cofId,
                                rlvaReleaseIdsOut = rlvaReleaseIds,
                            )
                        ) {
                            rlvaChanged = true
                        }
                    }
                }
                val pendingWorldAttach =
                    attachmentStateReconciler.consumePendingWorldAttach(event.localId, event.fullId)
                val matchedPendingWorldAttach = pendingWorldAttach != null
                val fallbackReplacedIds = if (pendingWorldAttach?.replace == true && event.attachmentPoint > 0) {
                    val expandedAttachedIds = expandAttachmentItemIds(setOf(attachItemId))
                    val displaced = LinkedHashSet<UUID>()
                    for (candidateId in attachmentStateReconciler.fallbackItemIdsAtPoint(event.attachmentPoint)) {
                        if (candidateId in displaced) continue
                        val expandedCandidate = expandAttachmentItemIds(setOf(candidateId))
                        if (expandedCandidate.any { it in expandedAttachedIds }) continue
                        val hasLiveSceneObject = expandedCandidate.any { id ->
                            scene.findByAttachItemId(id, ownerLocalId = ownerLocalId)?.let { obj ->
                                obj.parentId == ownerLocalId && obj.attachmentPoint > 0
                            } == true
                        }
                        if (hasLiveSceneObject) continue
                        val _ = displaced.addAll(expandedCandidate)
                    }
                    if (displaced.isNotEmpty()) {
                        attachmentStateReconciler.onSimulatorDetached(displaced)
                        val _ = rlvaReleaseIds.addAll(displaced)
                        rlvaChanged = true
                    }
                    displaced
                } else {
                    emptySet()
                }
                val inv = _inventory.value
                val allowSimulatorDrivenCofAdd = cofId != null && cofId in inv.loaded
                val needsCofAdd = canMutateCof &&
                    cofId != null &&
                    (matchedPendingWorldAttach || allowSimulatorDrivenCofAdd) &&
                    !attachmentStateReconciler.isPendingOptimisticCofAdd(attachItemId) &&
                    !isItemLinkedInCof(cofId, attachItemId)
                if (needsCofAdd) {
                    val itemToLink = inv.findItem(attachItemId) ?: InventoryItem(
                        id = attachItemId,
                        parentId = inv.rootId ?: Messages.NULL_UUID,
                        name = event.fullId?.let { _objectProperties.value[it]?.name }?.takeIf { it.isNotBlank() } ?: "Attachment",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = null,
                    )
                    attachmentStateReconciler.markPendingOptimisticCofAdd(attachItemId)
                    appearanceBakeCoordinator.enqueueConditionalCofMutationAndSync {
                        try {
                            var mutated = false
                            val _ = cofCoordinator.syncAddItems(
                                itemsToLink = listOf(itemToLink),
                                replacedItemIds = fallbackReplacedIds,
                                onCofMutated = { mutated = true },
                            )
                            mutated
                        } finally {
                            attachmentStateReconciler.clearPendingOptimisticCofAdd(attachItemId)
                        }
                    }
                } else if (fallbackReplacedIds.isNotEmpty() && canMutateCof) {
                    if (cofId != null) {
                        pendingCofRemovals.add(cofId to fallbackReplacedIds)
                    } else {
                        attachmentStateReconciler.enqueueDeferredCofRemovals(fallbackReplacedIds)
                    }
                }
            }

            is SceneStore.AttachmentLifecycleEvent.Detached -> {
                if (event.isTemporary) {
                    if (_state.value != ConnectionState.CONNECTED || teleportOrHandoffInFlight()) continue
                    val stillWornBySelf = event.fullId?.let { fullId ->
                        scene.findByFullId(fullId)?.let { it.parentId == ownerLocalId && it.attachmentPoint > 0 }
                    } == true
                    if (stillWornBySelf) continue
                    val idsToClear = LinkedHashSet<UUID>()
                    event.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { idsToClear.add(it) }
                    event.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let {
                        idsToClear.addAll(expandAttachmentItemIds(setOf(it)))
                    }
                    val localIdsToClear = if (event.localId > 0L) setOf(event.localId) else emptySet()
                    if (idsToClear.isNotEmpty() || localIdsToClear.isNotEmpty()) {
                        attachmentStateReconciler.onSimulatorDetached(
                            idsToClear = idsToClear,
                            localIdsToClear = localIdsToClear,
                        )
                        val _ = rlvaReleaseIds.addAll(idsToClear)
                    }
                    val _ = rlvaReleaseIds.addAll(event.descendantFullIds)
                    rlvaChanged = true
                    continue
                }
                if (!canProcessLifecycle || !canProcessSimulatorAttachmentLifecycle()) {
                    attachmentStateReconciler.enqueuePausedSimulatorDetached(event)
                    continue
                }
                val attachItemId = event.attachItemId ?: continue
                val stillWornBySelf = scene.findByAttachItemId(attachItemId, ownerLocalId = ownerLocalId)?.let {
                    it.parentId == ownerLocalId && it.attachmentPoint > 0
                } == true
                if (stillWornBySelf) continue

                val idsToClear = expandAttachmentItemIds(setOf(attachItemId))
                if (!canMutateCof) {
                    if (attachmentStateReconciler.recordTransitionSimulatorDetached(idsToClear, event.fullId, event.descendantFullIds)) {
                        continue
                    }
                    if (!canMutateCofFromSimulatorLifecycle()) continue
                }
                val hadPendingOptimisticCofAdd = attachmentStateReconciler.hasAnyPendingOptimisticCofAdd(idsToClear)
                val reconcilerDetachIds = event.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { idsToClear + it } ?: idsToClear
                attachmentStateReconciler.onSimulatorDetached(
                    idsToClear = reconcilerDetachIds,
                    localIdsToClear = if (event.localId > 0L) setOf(event.localId) else emptySet(),
                )
                val _ = rlvaReleaseIds.addAll(idsToClear)
                event.fullId?.let { val _ = rlvaReleaseIds.add(it) }
                val _ = rlvaReleaseIds.addAll(event.descendantFullIds)
                rlvaChanged = true

                val alreadyRemovedOptimistically = idsToClear.any { attachmentStateReconciler.consumeOptimisticCofRemoval(it) }
                if (!alreadyRemovedOptimistically) {
                    if (cofId != null) {
                        val inv = _inventory.value
                        val cofLoaded = cofId in inv.loaded
                        if (!cofLoaded || hadPendingOptimisticCofAdd || isItemLinkedInCof(cofId, attachItemId)) {
                            pendingCofRemovals.add(cofId to idsToClear)
                        }
                    } else {
                        attachmentStateReconciler.enqueueDeferredCofRemovals(idsToClear)
                    }
                }
            }
        }
    }

    if (rlvaReleaseIds.isNotEmpty()) {
        releaseRlvaObjectsAndDispatch(rlvaReleaseIds, publishOnlyWhenEnabled = true)
    } else if (rlvaChanged && rlva.enabled) {
        publishRlvaRestrictionsState()
    }

    for ((removalCofId, removalIds) in pendingCofRemovals) {
        appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
            val _ = cofCoordinator.removeLinksMatching(removalCofId, removalIds)
        }
    }

    val transitionOutcome = attachmentStateReconciler.onSceneObjectsObserved(
        scene = scene,
        selfId = selfId,
        expandIds = ::expandAttachmentItemIds,
    )
    applyTransitionReconcileOutcome(transitionOutcome)
    if (!transitionOutcome.completed) {
        flushDeferredCofRemovals()
    }
}

private fun ViewerSession.detachPreBatchDisplacedAttachmentsOnConfirm(
    ownerLocalId: Long,
    matches: List<AttachmentStateReconciler.PendingReplacePointMatch>,
    cofId: UUID?,
    rlvaReleaseIdsOut: MutableSet<UUID>,
): Boolean {
    val c = circuit ?: return false
    val inv = _inventory.value
    val currentWornIds = attachmentStateReconciler.snapshotAttachedItemIds()
    val sceneLocalIdsToDetach = ArrayList<Long>()
    val sceneSeenLocalIds = HashSet<Long>()
    val handledItemIds = HashSet<UUID>()
    val fallbackTargetsToDetach = LinkedHashSet<UUID>()
    val detachedItemIds = LinkedHashSet<UUID>()
    var rlvaChanged = false

    val liveRoots = buildList {
        val seen = HashSet<Long>()
        for (hud in scene.wornHudCandidates(ownerLocalId)) {
            if (hud.parentId == ownerLocalId && hud.attachmentPoint > 0 && !hud.isTemporaryOnRez && seen.add(hud.localId)) {
                add(hud)
            }
        }
        for (obj in scene.bodyAttachmentsOf(ownerLocalId)) {
            if (obj.parentId == ownerLocalId && obj.attachmentPoint > 0 && !obj.isTemporaryOnRez && seen.add(obj.localId)) {
                add(obj)
            }
        }
    }

    for (match in matches) {
        val pointId = match.attachmentPoint
        val batchItemIds = match.batchItemIds
        val snapshot = match.preBatchSnapshot

        for (root in liveRoots) {
            if (root.attachmentPoint != pointId) continue
            val rootAttachItemId = root.attachItemId?.takeUnless { it == Messages.NULL_UUID }
            val expandedRootIds = rootAttachItemId?.let { expandAttachmentItemIds(setOf(it)) }.orEmpty()
            if (expandedRootIds.any { it in batchItemIds }) continue
            val wasPreBatch = root.localId in snapshot.preBatchSceneLocalIds ||
                expandedRootIds.any { it in snapshot.preBatchWornItemIds }
            if (!wasPreBatch) continue

            if (!attachmentRlvaGate.canDetachSceneObject(
                    localId = root.localId,
                    origin = RlvaMutationOrigin.SCRIPT,
                    worldObj = root,
                ).isAllowed
            ) {
                val _ = handledItemIds.addAll(expandedRootIds)
                continue
            }

            if (sceneSeenLocalIds.add(root.localId)) {
                sceneLocalIdsToDetach += root.localId
                val _ = rlvaReleaseIdsOut.addAll(attachmentRlvaGate.collectObjectIdsForSceneObject(root, root))
                rlvaChanged = true
                if (rootAttachItemId != null) {
                    val _ = handledItemIds.addAll(expandedRootIds)
                    val _ = detachedItemIds.addAll(expandedRootIds)
                }
            }
        }

        val fallbackCandidates = snapshot.preBatchItemIdsByPoint[pointId].orEmpty()
        for (candidateId in fallbackCandidates) {
            if (candidateId == Messages.NULL_UUID || candidateId in batchItemIds || candidateId in handledItemIds) continue
            val targetId = inv.findItem(candidateId)?.let { inv.linkTargetId(it) } ?: candidateId
            val expanded = expandAttachmentItemIds(setOf(candidateId, targetId))
            if (expanded.any { it in batchItemIds || it in handledItemIds }) continue
            if (expanded.none { it in currentWornIds }) continue
            if (!attachmentRlvaGate.canDetachInventoryItem(
                    itemId = candidateId,
                    targetId = targetId,
                    rawPointName = AttachmentPoints.nameOf(pointId),
                    origin = RlvaMutationOrigin.SCRIPT,
                ).isAllowed
            ) {
                val _ = handledItemIds.addAll(expanded)
                continue
            }
            val _ = handledItemIds.addAll(expanded)
            fallbackTargetsToDetach += targetId
            val _ = detachedItemIds.addAll(expanded)
            val _ = rlvaReleaseIdsOut.addAll(attachmentRlvaGate.collectDetachedItemReleaseIds(candidateId, targetId))
            rlvaChanged = true
        }
    }

    if (sceneLocalIdsToDetach.isNotEmpty()) {
        for (chunk in chunkObjectDetachIds(sceneLocalIdsToDetach)) {
            c.send(Messages.objectDetach(agentId, sessionId, chunk))
        }
    }
    for (targetId in fallbackTargetsToDetach) {
        c.send(Messages.detachAttachmentIntoInv(agentId, targetId))
    }
    if (detachedItemIds.isNotEmpty()) {
        val _ = recordDetachAndSyncCof(
            itemIds = detachedItemIds,
            syncCof = true,
            cofId = cofId,
            recordOptimisticCofRemovalWithoutSync = false,
            syncAppearanceWhenCofMissing = false,
        )
    }
    return rlvaChanged
}
