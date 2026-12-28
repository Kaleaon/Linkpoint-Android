package app.linkpoint.viewer

/**
 * Delivery decision for a single friend online/offline presence transition.
 */
data class FriendPresenceAlertDecision(
    val emitToast: Boolean,
    val appendLocalChat: Boolean,
    val playOnlineSound: Boolean,
    val playOfflineSound: Boolean = false,
) {
    val anyDelivery: Boolean
        get() = emitToast || appendLocalChat || playOnlineSound || playOfflineSound

    companion object {
        val SUPPRESSED = FriendPresenceAlertDecision(
            emitToast = false,
            appendLocalChat = false,
            playOnlineSound = false,
            playOfflineSound = false,
        )
    }
}

/**
 * Pure-Kotlin routing policy for friend online/offline presence notifications.
 *
 * Combines mute-list suppression, per-Contact-Set presence overrides, global delivery toggles
 * (floating toasts, Local Chat system notices, and foreground online/offline chimes), and Do Not Disturb.
 */
object FriendPresenceAlertRouter {

    fun decide(
        online: Boolean,
        isMuted: Boolean,
        contactSetOverride: Boolean?,
        toastEnabled: Boolean,
        localChatEnabled: Boolean,
        soundEnabled: Boolean,
        doNotDisturb: Boolean,
    ): FriendPresenceAlertDecision {
        if (isMuted || contactSetOverride == false) {
            return FriendPresenceAlertDecision.SUPPRESSED
        }
        val forceToastFromContactSet = contactSetOverride == true && !toastEnabled && !localChatEnabled
        val emitToast = !doNotDisturb && (toastEnabled || forceToastFromContactSet)
        val appendLocalChat = localChatEnabled
        val playOnlineSound = online && soundEnabled && !doNotDisturb
        val playOfflineSound = !online && soundEnabled && !doNotDisturb
        return FriendPresenceAlertDecision(
            emitToast = emitToast,
            appendLocalChat = appendLocalChat,
            playOnlineSound = playOnlineSound,
            playOfflineSound = playOfflineSound,
        )
    }

    fun formatLocalChatMessage(
        displayName: String,
        online: Boolean,
        onlineStatus: String,
        offlineStatus: String,
    ): String {
        val status = if (online) onlineStatus else offlineStatus
        return "$displayName $status"
    }
}
