package app.linkpoint.core

import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.HypergridAuditFinding
import app.linkpoint.core.model.HypergridSuitcaseRemediationItemResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import kotlinx.coroutines.CancellationException
import java.util.UUID

internal fun formatSkippedBrokenOutfitLinks(skippedCount: Int): String? = if (skippedCount <= 0) {
    null
} else {
    "Skipped $skippedCount broken link${if (skippedCount == 1) "" else "s"} in outfit."
}

internal fun formatSkippedLibraryOutfitItems(skippedCount: Int): String? = if (skippedCount <= 0) {
    null
} else {
    "Skipped $skippedCount Library item${if (skippedCount == 1) "" else "s"} that cannot be linked in an outfit."
}

internal fun ViewerSession.emitOutfitUpdateSummary(
    folderName: String,
    totalLinked: Int,
    skippedBrokenLinkCount: Int,
    skippedLibraryItemCount: Int,
): String {
    val skippedBrokenNote = formatSkippedBrokenOutfitLinks(skippedBrokenLinkCount)
    val skippedLibraryNote = formatSkippedLibraryOutfitItems(skippedLibraryItemCount)
    val skippedNotes = listOfNotNull(skippedBrokenNote, skippedLibraryNote).joinToString(" ")
    val detail = if (skippedNotes.isNotEmpty()) {
        "Updated \"$folderName\" ($totalLinked linked items; $skippedNotes)"
    } else {
        "Updated \"$folderName\" ($totalLinked linked items)"
    }
    if (skippedBrokenNote != null) {
        val _ = _notices.tryEmit(
            ViewerNotice.Info(
                text = skippedBrokenNote,
                typedReason = SessionNoticeReason.BrokenOutfitLinksSkipped(skippedBrokenLinkCount),
            ),
        )
    }
    if (skippedLibraryNote != null) {
        val _ = _notices.tryEmit(
            ViewerNotice.Info(
                text = skippedLibraryNote,
                typedReason = SessionNoticeReason.LibraryOutfitItemsSkipped(skippedLibraryItemCount),
            ),
        )
    }
    return detail
}

internal fun ViewerSession.classifyAttachmentSlot(
    itemId: UUID,
    targetId: UUID = itemId,
): AttachmentSlotKind {
    val resolvedPointId = resolveAttachmentPointId(targetId)
        ?: if (itemId != targetId) resolveAttachmentPointId(itemId) else null
    return WornAttachmentTracker.classifyPointId(resolvedPointId)
}

internal suspend fun ViewerSession.remediateCopiedAttachmentInPlace(
    finding: HypergridAuditFinding,
    originalPointId: Int,
    originalPointName: String,
    copiedItem: InventoryItem,
): HypergridSuitcaseRemediationItemResult {
    val oldItemId = finding.resolvedItem.id
    val detachFirst = attachmentOccupancySnapshot().totalWorn >= AttachmentOccupancySnapshot.MAX_ATTACHMENTS
    if (detachFirst) {
        val detachResult = detachInventoryItemInternal(
            itemId = oldItemId,
            attachmentPointName = originalPointName,
            syncCof = false,
        )
        if (!detachResult.isSuccess) {
            return HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = detachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = detachResult.toUserMessage(),
            )
        }
        val attachResult = attachInventoryItemResultInternal(
            item = copiedItem,
            attachmentPt = originalPointId,
            add = true,
            syncCof = false,
        )
        if (!attachResult.isSuccess) {
            try {
                val _ = attachInventoryItemResultInternal(
                    item = finding.resolvedItem,
                    attachmentPt = originalPointId,
                    add = true,
                    syncCof = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort rollback; preserve the primary attach failure below.
            }
            return HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = attachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = attachResult.toUserMessage(),
            )
        }
    } else {
        val attachResult = attachInventoryItemResultInternal(
            item = copiedItem,
            attachmentPt = originalPointId,
            add = true,
            syncCof = false,
        )
        if (!attachResult.isSuccess) {
            return HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = attachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = attachResult.toUserMessage(),
            )
        }
        val detachResult = detachInventoryItemInternal(
            itemId = oldItemId,
            attachmentPointName = originalPointName,
            syncCof = false,
        )
        if (!detachResult.isSuccess) {
            try {
                val _ = detachInventoryItemInternal(
                    itemId = copiedItem.id,
                    attachmentPointName = originalPointName,
                    syncCof = false,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort rollback; preserve the primary detach failure below.
            }
            return HypergridSuitcaseRemediationItemResult(
                sourceItemId = oldItemId,
                displayName = finding.displayName,
                copiedItemId = copiedItem.id,
                succeeded = false,
                skippedByRlva = detachResult is OutfitActionResult.BlockedByRlva,
                errorMessage = detachResult.toUserMessage(),
            )
        }
    }
    val cofSynced = appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = true) {
        cofCoordinator.syncAddItems(
            itemsToLink = listOf(copiedItem),
            replacedItemIds = setOf(oldItemId, finding.cofEntry.id),
        ).succeeded
    }
    if (!cofSynced) {
        return HypergridSuitcaseRemediationItemResult(
            sourceItemId = oldItemId,
            displayName = finding.displayName,
            copiedItemId = copiedItem.id,
            succeeded = false,
            errorMessage = "Failed to update Current Outfit Folder links for \"${copiedItem.name}\".",
        )
    }
    return HypergridSuitcaseRemediationItemResult(
        sourceItemId = oldItemId,
        displayName = finding.displayName,
        copiedItemId = copiedItem.id,
        succeeded = true,
    )
}

/**
 * Scoped receiver for optimistic COF add mutations started via [ViewerSession.withOptimisticCofAddCleanup].
 *
 * Callers invoke [syncAddItems] instead of calling `cofCoordinator.syncAddItems` directly so that
 * any attachments detached by the simulator before COF sync starts are dropped from `itemsToLink`
 * and added to `replacedItemIds`, while late detaches arriving during or after COF sync are cleaned
 * up automatically when the enclosing [withOptimisticCofAddCleanup] block exits.
 */
internal class OptimisticCofAddScope internal constructor(
    private val session: ViewerSession,
    private val optimisticCofAddIds: Collection<UUID>,
) {
    suspend fun syncAddItems(
        itemsToLink: List<InventoryItem>,
        replacedItemIds: Set<UUID> = emptySet(),
        baseOutfitUpdate: CofSyncCoordinator.BaseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Preserve,
        wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
        skipWhenNoOp: Boolean = false,
        onCofMutated: (() -> Unit)? = null,
    ): CofMutationOutcome = session.syncOptimisticCofAddItems(
        optimisticCofAddIds = optimisticCofAddIds,
        itemsToLink = itemsToLink,
        replacedItemIds = replacedItemIds,
        baseOutfitUpdate = baseOutfitUpdate,
        wearableOrderDescriptions = wearableOrderDescriptions,
        skipWhenNoOp = skipWhenNoOp,
        onCofMutated = onCofMutated,
    )
}

/**
 * Wrap an optimistic COF add flow tracked by [optimisticCofAddIds] so that:
 * 1. [OptimisticCofAddScope.syncAddItems] consumes early simulator detaches before
 *    `cofCoordinator.syncAddItems` runs, dropping detached attachments from `itemsToLink` and
 *    adding them to `replacedItemIds`.
 * 2. In a guaranteed `finally` block (even on exception, timeout, or skipped COF sync),
 *    [finishOptimisticCofAddCleanup] clears `pendingOptimisticCofAdds` and enqueues COF link
 *    removal (or deferred removal when `currentOutfitFolderId()` is null) for any late detaches.
 */
internal suspend fun <T> ViewerSession.withOptimisticCofAddCleanup(
    optimisticCofAddIds: Collection<UUID>,
    block: suspend OptimisticCofAddScope.() -> T,
): T {
    val scope = OptimisticCofAddScope(this, optimisticCofAddIds)
    return try {
        scope.block()
    } finally {
        finishOptimisticCofAddCleanup(optimisticCofAddIds)
    }
}

internal suspend fun ViewerSession.syncOptimisticCofAddItems(
    optimisticCofAddIds: Collection<UUID>,
    itemsToLink: List<InventoryItem>,
    replacedItemIds: Set<UUID> = emptySet(),
    baseOutfitUpdate: CofSyncCoordinator.BaseOutfitUpdate = CofSyncCoordinator.BaseOutfitUpdate.Preserve,
    wearableOrderDescriptions: Map<UUID, String> = emptyMap(),
    skipWhenNoOp: Boolean = false,
    onCofMutated: (() -> Unit)? = null,
): CofMutationOutcome {
    val earlyDetachedIds =
        attachmentStateReconciler.consumeDetachedDuringPendingOptimisticCofAdds(optimisticCofAddIds)
    val effectiveItemsToLink = if (earlyDetachedIds.isEmpty()) {
        itemsToLink
    } else {
        val inv = _inventory.value
        itemsToLink.filterNot { item ->
            val effType = inv.effectiveAssetType(item)
            effType != 5 &&
                effType != 13 &&
                effType != ViewerSession.AT_GESTURE &&
                inv.linkTargetId(item) in earlyDetachedIds
        }
    }
    val effectiveReplacedIds = if (earlyDetachedIds.isEmpty()) {
        replacedItemIds
    } else {
        replacedItemIds + earlyDetachedIds
    }
    if (
        skipWhenNoOp &&
        effectiveItemsToLink.isEmpty() &&
        effectiveReplacedIds.isEmpty() &&
        baseOutfitUpdate == CofSyncCoordinator.BaseOutfitUpdate.Preserve
    ) {
        return CofMutationOutcome.NO_OP_SUCCESS
    }
    return cofCoordinator.syncAddItems(
        itemsToLink = effectiveItemsToLink,
        replacedItemIds = effectiveReplacedIds,
        baseOutfitUpdate = baseOutfitUpdate,
        wearableOrderDescriptions = wearableOrderDescriptions,
        onCofMutated = onCofMutated,
    )
}

internal fun ViewerSession.finishOptimisticCofAddCleanup(
    optimisticCofAddIds: Collection<UUID>,
) {
    if (optimisticCofAddIds.isEmpty()) return
    attachmentStateReconciler.clearPendingOptimisticCofAdds(optimisticCofAddIds)
    val lateDetachedIds =
        attachmentStateReconciler.consumeDetachedDuringPendingOptimisticCofAdds(optimisticCofAddIds)
    if (lateDetachedIds.isNotEmpty()) {
        val cofId = currentOutfitFolderId()
        if (cofId != null) {
            appearanceBakeCoordinator.enqueueCofMutationAndSync(triggerSync = true) {
                val _ = cofCoordinator.removeLinksMatching(cofId, lateDetachedIds)
            }
        } else {
            attachmentStateReconciler.enqueueDeferredCofRemovals(lateDetachedIds)
        }
    }
}
