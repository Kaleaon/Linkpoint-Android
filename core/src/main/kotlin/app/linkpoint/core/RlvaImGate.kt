package app.linkpoint.core

import app.linkpoint.core.model.MuteListCodec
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
    ): Boolean {
        if (!senderName.isNullOrBlank() && MuteListCodec.isLinden(senderName)) return true
        val effectiveSender = senderId?.takeIf { it != Messages.NULL_UUID }
        if (effectiveSender != null && rlva.canReceiveIm(null) && !rlva.canReceiveIm(effectiveSender)) {
            return false
        }
        val effectiveSession = sessionId?.takeIf { it != Messages.NULL_UUID }
        return rlva.canReceiveIm(effectiveSession)
    }

    /**
     * True if an outgoing 1:1, group, or conference IM to [targetId] / [targetName] is allowed
     * under the current [rlva] state.
     */
    fun canSendIm(
        rlva: RlvaEngine,
        targetId: UUID?,
        targetName: String? = null,
    ): Boolean {
        if (!targetName.isNullOrBlank() && MuteListCodec.isLinden(targetName)) return true
        val effectiveTarget = targetId?.takeIf { it != Messages.NULL_UUID }
        return rlva.canSendIm(effectiveTarget)
    }

    /**
     * True if starting an ad-hoc conference session with [invitees] is allowed under [rlva].
     * Blocked under bare `@sendim=n` (parameterized `@sendim:<uuid>=n` / `=add` registers a
     * per-resident exception rather than a block).
     */
    fun canStartConference(
        rlva: RlvaEngine,
        invitees: Collection<UUID>,
        resolveName: (UUID) -> String? = { null },
    ): Boolean {
        if (!rlva.canSendIm(null)) return false
        return invitees.all { id -> canSendIm(rlva, id, resolveName(id)) }
    }

    internal fun checkSendImOrNotice(
        session: ViewerSession,
        targetId: UUID?,
        targetName: String? = null,
    ): Boolean {
        if (canSendIm(session.rlva, targetId, targetName)) return true
        val _ = session._notices.tryEmit(
            ViewerNotice.Error(
                "Instant messages are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaImRestricted,
            ),
        )
        return false
    }

    internal fun checkStartConferenceOrNotice(
        session: ViewerSession,
        invitees: Collection<UUID>,
    ): Boolean {
        if (canStartConference(session.rlva, invitees) { id -> session.names[id] }) return true
        val _ = session._notices.tryEmit(
            ViewerNotice.Error(
                "Instant messages are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaImRestricted,
            ),
        )
        return false
    }
}
