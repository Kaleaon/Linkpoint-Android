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
