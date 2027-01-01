package app.linkpoint.core

import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaEngine
import java.util.UUID

/**
 * Unified RLVa Instant Message enforcement helper for `:core`, `:viewer-host`, and `:app`.
 *
 * Always exempts Linden Lab staff ([MuteListCodec.isLinden]) per Second Life TPV policy so
 * moderation and support messages are never silenced or blocked.
 */
object RlvaImGate {
    /**
     * True if an incoming 1:1 IM (or typing-start / busy auto-response) from [senderId] /
     * [senderName] may be delivered under the current [rlva] state.
     */
    fun canReceiveIm(
        rlva: RlvaEngine,
        senderId: UUID?,
        senderName: String? = null,
    ): Boolean {
        if (!senderName.isNullOrBlank() && MuteListCodec.isLinden(senderName)) return true
        val effectiveSender = senderId?.takeIf { it != Messages.NULL_UUID }
        return rlva.canReceiveIm(effectiveSender)
    }

    /**
     * True if an incoming group or conference IM in [sessionId] from [senderId] / [senderName]
     * may be delivered under the current [rlva] state.
     */
    fun canReceiveGroupOrConferenceIm(
        rlva: RlvaEngine,
        sessionId: UUID?,
        senderId: UUID?,
        senderName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean {
        if (!senderName.isNullOrBlank() && MuteListCodec.isLinden(senderName)) return true
        val effectiveSender = senderId?.takeIf { it != Messages.NULL_UUID }
        if (effectiveSender != null && rlva.canReceiveIm(null) && !rlva.canReceiveIm(effectiveSender)) {
            return false
        }
        val effectiveSession = sessionId?.takeIf { it != Messages.NULL_UUID }
        return rlva.canReceiveIm(
            senderId = effectiveSession,
            isGroup = isGroup,
            groupName = groupName,
        )
    }

    /**
     * True if an outgoing 1:1, group, or conference IM to [targetId] / [targetName] is allowed
     * under the current [rlva] state.
     */
    fun canSendIm(
        rlva: RlvaEngine,
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean {
        if (!isGroup && !targetName.isNullOrBlank() && MuteListCodec.isLinden(targetName)) return true
        val effectiveTarget = targetId?.takeIf { it != Messages.NULL_UUID }
        val resolvedGroupName = if (isGroup) {
            groupName?.takeIf { it.isNotBlank() } ?: targetName?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return rlva.canSendIm(
            targetId = effectiveTarget,
            isGroup = isGroup,
            groupName = resolvedGroupName,
        )
    }

    /**
     * True if starting a new IM thread with [targetId] / [targetName] is allowed under `@startim`,
     * `@startim_sec`, and `@startimto` (separate from `@sendim` and `@recvim`).
     */
    fun canStartIm(
        rlva: RlvaEngine,
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean {
        if (!isGroup && !targetName.isNullOrBlank() && MuteListCodec.isLinden(targetName)) return true
        val effectiveTarget = targetId?.takeIf { it != Messages.NULL_UUID }
        val resolvedGroupName = if (isGroup) {
            groupName?.takeIf { it.isNotBlank() } ?: targetName?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        return rlva.canStartIm(
            targetId = effectiveTarget,
            isGroup = isGroup,
            groupName = resolvedGroupName,
        )
    }

    /**
     * True if starting a group chat session for [groupId] is allowed under `@startim*`,
     * `@sendim*`, and `@recvim*`.
     */
    fun canStartGroupSession(
        rlva: RlvaEngine,
        groupId: UUID?,
        groupName: String? = null,
    ): Boolean {
        val effectiveGroup = groupId?.takeIf { it != Messages.NULL_UUID }
        return rlva.canStartIm(effectiveGroup, isGroup = true, groupName = groupName) &&
            rlva.canSendIm(effectiveGroup, isGroup = true, groupName = groupName) &&
            rlva.canReceiveIm(effectiveGroup, isGroup = true, groupName = groupName)
    }

    /**
     * True if starting an ad-hoc conference session with [invitees] is allowed under [rlva].
     * Enforces `@startim*` and `@sendim*` across all non-Linden invitees.
     */
    fun canStartConference(
        rlva: RlvaEngine,
        invitees: Collection<UUID>,
        resolveName: (UUID) -> String? = { null },
    ): Boolean {
        if (invitees.isEmpty()) return rlva.canStartIm(null) && rlva.canSendIm(null)
        return invitees.all { id ->
            val name = resolveName(id)
            canStartIm(rlva, id, name) && canSendIm(rlva, id, name)
        }
    }

    /**
     * True if accepting an incoming [PendingOffer.ConferenceInvitation] is allowed under [rlva].
     * Exempts Linden Lab staff and enforces `@recvim*`, `@startim*`, and `@sendim*`.
     */
    fun canAcceptConferenceInvitation(
        rlva: RlvaEngine,
        invitation: PendingOffer.ConferenceInvitation,
    ): Boolean {
        val fromName = invitation.fromName
        if (fromName.isNotBlank() && MuteListCodec.isLinden(fromName)) return true
        val confId = invitation.sessionId.takeIf { it != Messages.NULL_UUID }
        val fromId = invitation.fromId?.takeIf { it != Messages.NULL_UUID }
        if (!canReceiveGroupOrConferenceIm(rlva, confId, fromId, fromName)) return false
        if (fromId != null && rlva.canStartIm(null) && !canStartIm(rlva, fromId, fromName)) return false
        val startAllowed = (fromId != null && canStartIm(rlva, fromId, fromName)) || canStartIm(rlva, confId)
        if (!startAllowed) return false
        if (fromId != null && rlva.canSendIm(null) && !canSendIm(rlva, fromId, fromName)) return false
        return (fromId != null && canSendIm(rlva, fromId, fromName)) || canSendIm(rlva, confId)
    }

    internal fun resolveGroupName(
        session: ViewerSession,
        groupId: UUID?,
        groupName: String? = null,
    ): String? = groupName?.takeIf { it.isNotBlank() }
        ?: groupId?.takeIf { it != Messages.NULL_UUID }?.let { id ->
            session._groups.value.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
        }

    internal fun checkStartImOrNotice(
        session: ViewerSession,
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean {
        val resolvedGroupName = if (isGroup) resolveGroupName(session, targetId, groupName ?: targetName) else null
        if (canStartIm(session.rlva, targetId, targetName, isGroup = isGroup, groupName = resolvedGroupName)) return true
        emitImRestrictedNotice(session)
        return false
    }

    internal fun checkSendImOrNotice(
        session: ViewerSession,
        targetId: UUID?,
        targetName: String? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean {
        val resolvedGroupName = if (isGroup) resolveGroupName(session, targetId, groupName ?: targetName) else null
        if (canSendIm(session.rlva, targetId, targetName, isGroup = isGroup, groupName = resolvedGroupName)) return true
        emitImRestrictedNotice(session)
        return false
    }

    internal fun checkStartGroupSessionOrNotice(
        session: ViewerSession,
        groupId: UUID?,
        groupName: String? = null,
    ): Boolean {
        val resolvedGroupName = resolveGroupName(session, groupId, groupName)
        if (canStartGroupSession(session.rlva, groupId, groupName = resolvedGroupName)) return true
        emitImRestrictedNotice(session)
        return false
    }

    internal fun checkStartConferenceOrNotice(
        session: ViewerSession,
        invitees: Collection<UUID>,
    ): Boolean {
        val friendsSnapshot = session._friends.value
        val allowed = canStartConference(session.rlva, invitees) { id ->
            session.names[id]?.takeIf { it.isNotBlank() }
                ?: friendsSnapshot.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
        }
        if (allowed) return true
        emitImRestrictedNotice(session)
        return false
    }

    internal fun checkAcceptConferenceInvitationOrNotice(
        session: ViewerSession,
        invitation: PendingOffer.ConferenceInvitation,
    ): Boolean {
        if (canAcceptConferenceInvitation(session.rlva, invitation)) return true
        emitImRestrictedNotice(session)
        return false
    }

    private fun emitImRestrictedNotice(session: ViewerSession) {
        val _ = session._notices.tryEmit(
            ViewerNotice.Error(
                "Instant messages are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaImRestricted,
            ),
        )
    }
}
