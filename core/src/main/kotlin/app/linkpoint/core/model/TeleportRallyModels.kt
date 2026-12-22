package app.linkpoint.core.model

import java.util.UUID

/**
 * Structured event emitted when another resident responds to an outgoing teleport lure
 * via `ImDialog.ACCEPT_LURE` (23) or `ImDialog.DENY_LURE` (24).
 */
data class LureReplyEvent(
    val fromAgentId: UUID,
    val fromName: String?,
    val accepted: Boolean,
    val message: String?,
    val sessionId: UUID,
    val timestampMs: Long,
)

/** Per-invitee lifecycle status inside an active batch teleport rally. */
enum class TeleportRallyMemberStatus {
    QUEUED,
    INVITED,
    ACCEPTED,
    ARRIVED,
    DECLINED,
    OFFLINE_SLURL_SENT,
}

/** State of an individual friend participating in a teleport rally. */
data class TeleportRallyMember(
    val agentId: UUID,
    val displayName: String,
    val isOnlineTarget: Boolean,
    val status: TeleportRallyMemberStatus,
    val updatedAtMs: Long,
    val replyMessage: String? = null,
)

/**
 * Session-scoped live state for an active batch teleport rally.
 */
data class TeleportRallyState(
    val id: UUID,
    val title: String,
    val hostRegionName: String,
    val hostSlurl: String,
    val inviteMessage: String,
    val startedAtMs: Long,
    val lastActivityMs: Long,
    val members: List<TeleportRallyMember>,
) {
    val onlineMembers: List<TeleportRallyMember>
        get() = members.filter { it.isOnlineTarget }

    val offlineMembers: List<TeleportRallyMember>
        get() = members.filterNot { it.isOnlineTarget }

    val onlineTotalCount: Int
        get() = onlineMembers.size

    val arrivedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.ARRIVED }

    val acceptedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.ACCEPTED }

    val declinedCount: Int
        get() = onlineMembers.count { it.status == TeleportRallyMemberStatus.DECLINED }

    val offlineSlurlSentCount: Int
        get() = offlineMembers.count { it.status == TeleportRallyMemberStatus.OFFLINE_SLURL_SENT }

    val pendingOrDeclinedOnlineIds: List<UUID>
        get() = onlineMembers
            .filter {
                it.status == TeleportRallyMemberStatus.INVITED ||
                    it.status == TeleportRallyMemberStatus.DECLINED
            }
            .map { it.agentId }

    val conferenceEligibleIds: List<UUID>
        get() = onlineMembers.map { it.agentId }

    val allOnlineArrived: Boolean
        get() = onlineTotalCount > 0 &&
            onlineMembers.all { it.status == TeleportRallyMemberStatus.ARRIVED }

    val hasQueuedOfflineSends: Boolean
        get() = offlineMembers.any { it.status == TeleportRallyMemberStatus.QUEUED }

    val progressPercent: Int
        get() = if (onlineTotalCount <= 0) {
            0
        } else {
            ((arrivedCount * 100) / onlineTotalCount).coerceIn(0, 100)
        }
}
