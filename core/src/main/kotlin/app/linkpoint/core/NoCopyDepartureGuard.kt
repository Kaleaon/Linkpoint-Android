package app.linkpoint.core

import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WornItemBlockedAction
import java.util.UUID

/**
 * Actions that evict a no-copy item from personal inventory upon departure.
 */
internal enum class NoCopyDepartureAction(
    val protectedFolderActionDescription: String,
    val wornAction: WornItemBlockedAction,
    val rlvaAction: InventoryRlvaGuard.ItemMutationAction,
) {
    SHARE(
        protectedFolderActionDescription = "shared",
        wornAction = WornItemBlockedAction.SHARE,
        rlvaAction = InventoryRlvaGuard.ItemMutationAction.SHARE,
    ),
    ADD_TO_OBJECT(
        protectedFolderActionDescription = "added to an object",
        wornAction = WornItemBlockedAction.ADD_TO_OBJECT,
        rlvaAction = InventoryRlvaGuard.ItemMutationAction.ADD_TO_OBJECT,
    ),
    REZ(
        protectedFolderActionDescription = "rezzed",
        wornAction = WornItemBlockedAction.REZ,
        rlvaAction = InventoryRlvaGuard.ItemMutationAction.REZ,
    ),
}

/**
 * Pure-JVM decision returned by [evaluateNoCopyDepartureGuard].
 */
internal sealed interface NoCopyDepartureDecision {
    data object Allowed : NoCopyDepartureDecision

    sealed interface Blocked : NoCopyDepartureDecision {
        val reason: String
        val typedReason: SessionNoticeReason

        data class ProtectedFolder(
            override val reason: String,
            override val typedReason: SessionNoticeReason.ItemInsideProtectedFolder,
        ) : Blocked

        data class ActivelyWorn(
            override val reason: String,
            override val typedReason: SessionNoticeReason,
        ) : Blocked

        data class RlvaLocked(
            override val reason: String,
            override val typedReason: SessionNoticeReason,
        ) : Blocked
    }
}

/**
 * Formats the user-facing error message and typed [SessionNoticeReason] when an actively worn
 * item blocks [action].
 */
internal fun formatActivelyWornItemBlockedNotice(
    item: InventoryItem?,
    action: WornItemBlockedAction,
): Pair<String, SessionNoticeReason> {
    val cleanName = item?.name?.takeIf { it.isNotBlank() }
    return when (action) {
        WornItemBlockedAction.TRASH -> {
            val text = if (cleanName != null) {
                "\"$cleanName\" is currently worn and cannot be moved to Trash. Take off or detach it first."
            } else {
                "Worn items cannot be moved to Trash. Take off or detach the worn item first."
            }
            text to SessionNoticeReason.WornItemCannotTrash(cleanName)
        }

        WornItemBlockedAction.DELETE,
        WornItemBlockedAction.EMPTY,
        -> {
            val text = if (cleanName != null) {
                "\"$cleanName\" is currently worn and cannot be deleted. Take off or detach it first."
            } else {
                "Worn items cannot be deleted. Take off or detach the worn item first."
            }
            text to SessionNoticeReason.WornItemCannotDelete(cleanName)
        }

        WornItemBlockedAction.SHARE -> {
            val text = if (cleanName != null) {
                "\"$cleanName\" is currently worn and cannot be shared without copy permission. Take off or detach it first."
            } else {
                "Worn no-copy items cannot be shared. Take off or detach the worn item first."
            }
            text to SessionNoticeReason.WornItemCannotShare(cleanName)
        }

        WornItemBlockedAction.ADD_TO_OBJECT -> {
            val text = if (cleanName != null) {
                "\"$cleanName\" is currently worn and cannot be added to an object without copy permission. Take off or detach it first."
            } else {
                "Worn no-copy items cannot be added to an object. Take off or detach the worn item first."
            }
            text to SessionNoticeReason.WornItemCannotAddToObject(cleanName)
        }

        WornItemBlockedAction.REZ -> {
            val text = if (cleanName != null) {
                "\"$cleanName\" is currently worn and cannot be rezzed without copy permission. Take off or detach it first."
            } else {
                "Worn no-copy items cannot be rezzed. Take off or detach the worn item first."
            }
            text to SessionNoticeReason.WornItemCannotRez(cleanName)
        }
    }
}

/**
 * Shared pure-JVM guard evaluator for actions that evict no-copy items from inventory
 * (share, object drop, and rez/restore-to-world).
 *
 * Copyable items always return [NoCopyDepartureDecision.Allowed]. For no-copy items, checks run
 * in a fixed order:
 * 1. User-protected folder ([InventoryState.protectingUserFolder])
 * 2. Actively worn item ([activeWornItemIds])
 * 3. Locked `#RLV` folder ([InventoryRlvaGuard])
 */
internal fun evaluateNoCopyDepartureGuard(
    resolved: InventoryItem,
    action: NoCopyDepartureAction,
    inventory: InventoryState,
    activeWornItemIds: Set<UUID>,
    rlvaGuard: InventoryRlvaGuard?,
): NoCopyDepartureDecision {
    if (resolved.canOwnerCopy) return NoCopyDepartureDecision.Allowed

    val protectingFolder = inventory.protectingUserFolder(resolved.parentId)
    if (protectingFolder != null) {
        val msg =
            "Item \"${resolved.name}\" is inside protected folder \"${protectingFolder.name}\" and cannot be ${action.protectedFolderActionDescription}. Unprotect \"${protectingFolder.name}\" first."
        return NoCopyDepartureDecision.Blocked.ProtectedFolder(
            reason = msg,
            typedReason = SessionNoticeReason.ItemInsideProtectedFolder(
                itemName = resolved.name,
                protectedFolderName = protectingFolder.name,
            ),
        )
    }

    if (resolved.id in activeWornItemIds) {
        val (msg, typedReason) = formatActivelyWornItemBlockedNotice(
            item = resolved,
            action = action.wornAction,
        )
        return NoCopyDepartureDecision.Blocked.ActivelyWorn(
            reason = msg,
            typedReason = typedReason,
        )
    }

    if (rlvaGuard != null) {
        val rlvaDecision = when (action) {
            NoCopyDepartureAction.SHARE -> rlvaGuard.canShareItem(
                inv = inventory,
                itemId = resolved.id,
                item = resolved,
            )

            NoCopyDepartureAction.ADD_TO_OBJECT -> rlvaGuard.canAddToObjectItem(
                inv = inventory,
                itemId = resolved.id,
                item = resolved,
            )

            NoCopyDepartureAction.REZ -> rlvaGuard.canRezItem(
                inv = inventory,
                itemId = resolved.id,
                item = resolved,
            )
        }
        if (rlvaDecision is InventoryRlvaGuard.Decision.Blocked) {
            return NoCopyDepartureDecision.Blocked.RlvaLocked(
                reason = rlvaDecision.reason,
                typedReason = rlvaDecision.typedReason,
            )
        }
    }

    return NoCopyDepartureDecision.Allowed
}

/**
 * Enforces [evaluateNoCopyDepartureGuard] for session mutation handlers that signal guard
 * rejections by emitting a typed [ViewerNotice.Error] and throwing [InventoryGuardException].
 */
internal fun ViewerSession.requireNoCopyDepartureAllowed(
    resolved: InventoryItem,
    action: NoCopyDepartureAction,
    inventory: InventoryState = _inventory.value,
) {
    val decision = evaluateNoCopyDepartureGuard(
        resolved = resolved,
        action = action,
        inventory = inventory,
        activeWornItemIds = activeWornItemIds(inventory),
        rlvaGuard = inventoryRlvaGuard,
    )
    if (decision is NoCopyDepartureDecision.Blocked) {
        val _ = _notices.tryEmit(
            ViewerNotice.Error(
                text = decision.reason,
                typedReason = decision.typedReason,
            ),
        )
        throw InventoryGuardException(decision.typedReason, decision.reason)
    }
}
