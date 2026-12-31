package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.net.GridPlatform
import java.util.UUID

/*
 * Pure inventory-rez validation helpers extracted from ViewerSessionGroupNotecardHandler:
 * pre-rez item validation and the Second Life no-copy restore-to-world safety guard.
 * Behaviour is unchanged; the handler still owns session state (RLVa, inventory flow,
 * pending no-copy tracking, grid capability profile) and delegates selection here so it
 * can be unit-tested without a session.
 */

/**
 * Resolve and validate [item] before rezzing or restoring it to world.
 * Enforces the shared no-copy departure guard (user-protected folder, actively worn item, and
 * RLVa-locked `#RLV` folder when [rlvaGuard] is provided) before [isPendingNoCopyRez] is
 * consulted. [isPendingNoCopyRez] is only consulted when all earlier checks pass and the resolved
 * item is no-copy, matching the handler's previous short-circuit order.
 */
internal fun validateRezInventoryItem(
    item: InventoryItem,
    canRez: Boolean,
    inventory: InventoryState,
    rlvaGuard: InventoryRlvaGuard? = null,
    activeWornItemIds: Set<UUID> = emptySet(),
    isPendingNoCopyRez: (UUID) -> Boolean,
): RezItemValidation {
    if (!canRez) {
        val msg = "Rezzing objects is blocked by RLVa restrictions."
        return RezItemValidation.Invalid(
            result = OutfitActionResult.BlockedByRlva(msg),
            errorMessage = msg,
            typedReason = SessionNoticeReason.RlvaRezRestricted,
            emitNoticeInResult = true,
        )
    }
    val resolved = inventory.resolveItem(item)
    if (inventory.isItemInTrash(item) || inventory.isItemInTrash(resolved)) {
        val msg = "Restore \"${item.name}\" from Trash before rezzing it."
        return RezItemValidation.Invalid(
            result = OutfitActionResult.Failed(msg),
            errorMessage = msg,
            typedReason = SessionNoticeReason.ItemInTrashBeforeAction(item.name, TrashBlockedAction.REZ),
            emitNoticeInResult = true,
        )
    }
    val effType = inventory.effectiveAssetTypeForResolved(resolved)
    if (effType != 6 && effType != 49) {
        val msg = "\"${resolved.name}\" cannot be rezzed in world."
        return RezItemValidation.Invalid(
            result = OutfitActionResult.UnsupportedItem(
                assetType = effType,
                detail = msg,
            ),
            errorMessage = msg,
            typedReason = SessionNoticeReason.ItemCannotBeRezzed(resolved.name),
        )
    }
    if (resolved.assetType == AT_LINK) {
        val msg = "Open the original item's folder first before rezzing \"${item.name}\"."
        return RezItemValidation.Invalid(
            result = OutfitActionResult.Failed(msg),
            errorMessage = msg,
            typedReason = SessionNoticeReason.RezLinkOpenOriginalFolderFirst(item.name),
        )
    }
    when (
        val departureDecision = evaluateNoCopyDepartureGuard(
            resolved = resolved,
            action = NoCopyDepartureAction.REZ,
            inventory = inventory,
            activeWornItemIds = activeWornItemIds,
            rlvaGuard = rlvaGuard,
        )
    ) {
        NoCopyDepartureDecision.Allowed -> Unit

        is NoCopyDepartureDecision.Blocked.RlvaLocked -> {
            return RezItemValidation.Invalid(
                result = OutfitActionResult.BlockedByRlva(departureDecision.reason),
                errorMessage = departureDecision.reason,
                typedReason = departureDecision.typedReason,
                emitNoticeInResult = true,
            )
        }

        is NoCopyDepartureDecision.Blocked.ProtectedFolder,
        is NoCopyDepartureDecision.Blocked.ActivelyWorn,
        -> {
            return RezItemValidation.Invalid(
                result = OutfitActionResult.Failed(departureDecision.reason),
                errorMessage = departureDecision.reason,
                typedReason = departureDecision.typedReason,
                emitNoticeInResult = true,
            )
        }
    }
    if (!resolved.canOwnerCopy && isPendingNoCopyRez(resolved.id)) {
        val msg = "\"${resolved.name}\" is already being rezzed. Please wait a moment."
        return RezItemValidation.Invalid(
            result = OutfitActionResult.Failed(msg),
            errorMessage = msg,
            typedReason = SessionNoticeReason.ItemAlreadyBeingRezzed(resolved.name),
            emitNoticeInResult = true,
        )
    }
    return RezItemValidation.Valid(resolved)
}

/**
 * Returns true when restoring [resolved] via `RezRestoreToWorld` must be blocked due to the
 * Second Life no-copy item-loss safety guard.
 */
internal fun isNoCopyRestoreToWorldBlockedForPlatform(
    resolved: InventoryItem,
    allowNoCopyOverride: Boolean,
    platform: GridPlatform,
): Boolean {
    if (resolved.canOwnerCopy || allowNoCopyOverride) return false
    return platform != GridPlatform.OPENSIM && platform != GridPlatform.LOCAL
}
