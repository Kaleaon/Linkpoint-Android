package app.linkpoint.core

import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice

/**
 * Categories of session-level mutations blocked while Guest Handoff Mode is active.
 */
enum class GuestHandoffBlockedAction(
    val userMessage: String,
) {
    PAYMENT("L$ payments are blocked while Guest Handoff Mode is active."),
    LOCAL_CHAT("Outgoing chat is blocked while Guest Handoff Mode is active."),
    INSTANT_MESSAGE("Outgoing instant messages are blocked while Guest Handoff Mode is active."),
    GROUP_CHAT("Outgoing group chat is blocked while Guest Handoff Mode is active."),
    CONFERENCE_CHAT("Outgoing conference chat is blocked while Guest Handoff Mode is active."),
    INVENTORY_MUTATION("Inventory changes are blocked while Guest Handoff Mode is active."),
    SOCIAL_MUTATION("Social and group changes are blocked while Guest Handoff Mode is active."),
    TELEPORT("Teleports are blocked while Guest Handoff Mode is active."),
    BUILD_MUTATION("Object editing and building are blocked while Guest Handoff Mode is active."),
}

/**
 * Exception thrown by suspending session mutation APIs with non-null return types when
 * Guest Handoff Mode blocks the mutation before any network packet is transmitted.
 */
class GuestHandoffBlockedException(
    val action: GuestHandoffBlockedAction,
) : IllegalStateException(action.userMessage)

internal fun ViewerSession.setGuestHandoffActiveImpl(active: Boolean) {
    _guestHandoffActive.value = active
}

/**
 * Returns `true` and emits a non-sensitive error notice if Guest Handoff Mode is active,
 * preventing any downstream UDP or capability mutation from executing.
 */
internal fun ViewerSession.isBlockedByGuestHandoff(action: GuestHandoffBlockedAction): Boolean {
    if (!_guestHandoffActive.value) return false
    val _ = _notices.tryEmit(
        ViewerNotice.Error(
            text = action.userMessage,
            typedReason = SessionNoticeReason.GuestHandoffBlocked(action),
            expectedUserError = true,
        ),
    )
    return true
}

/**
 * Fail-closed guard for suspending mutation APIs that return a non-null result.
 * Throws [GuestHandoffBlockedException] before transmitting any network request.
 */
internal fun ViewerSession.requireGuestHandoffAllows(action: GuestHandoffBlockedAction) {
    if (isBlockedByGuestHandoff(action)) {
        throw GuestHandoffBlockedException(action)
    }
}
