package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.launch

/**
 * Claim the exact pending lure once, including against stale callbacks from prior sessions.
 */
internal fun claimPendingLureOffer(session: ViewerSession, lure: PendingOffer.Lure): Boolean {
    with(session) {
        while (true) {
            val current = _offers.value
            if (lure !in current) return false
            if (_offers.compareAndSet(current, current.filterNot { it == lure })) return true
        }
    }
}

/**
 * Auto-accept a teleport lure directly without requiring prior `_offers` membership.
 */
internal fun acceptAutoTeleportLureOffer(session: ViewerSession, offer: PendingOffer.Lure) {
    with(session) {
        if (_state.value != ConnectionState.CONNECTED) return
        val acceptedAgent = agentIdBacking ?: return
        val acceptedSession = sessionIdBacking ?: return
        val lure = offer.id
        recordDepartureForHistory()
        val attempt = startTeleportSession(offer.fromName.ifBlank { "Destination" }).attemptId
        preservedFailedTeleportLureSenderId = offer.fromAgentId
        scope.launch {
            settleChildren()
            if (_state.value != ConnectionState.CONNECTED ||
                agentIdBacking != acceptedAgent || sessionIdBacking != acceptedSession ||
                _teleportSession.value?.attemptId != attempt
            ) {
                return@launch
            }
            sendTeleportRequest(Messages.teleportLureRequest(acceptedAgent, acceptedSession, lure))
        }
        recordResolvedLure(offer, LureResponseStatus.ACCEPTED)
    }
}

/**
 * Validate RLVa/seated guards, atomically claim [offer], and dispatch `TeleportLureRequest`.
 * Returns `true` if the lure was accepted and claimed, or `false` if aborted.
 */
internal fun acceptPendingLureOffer(session: ViewerSession, offer: PendingOffer.Lure): Boolean {
    with(session) {
        if (!checkManualTeleportAllowedWhileSeated()) return false
        if (!rlva.canAcceptTeleportLure(offer.fromAgentId)) {
            _notices.tryEmit(ViewerNotice.Error("Teleport lures are restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLureRestricted))
            return false
        }
        val acceptedAgent = agentIdBacking ?: return false
        val acceptedSession = sessionIdBacking ?: return false
        if (!claimPendingLureOffer(session, offer)) return false
        val lure = offer.id
        recordDepartureForHistory()
        val attempt = startTeleportSession(offer.fromName.ifBlank { "Destination" }).attemptId
        preservedFailedTeleportLureSenderId = offer.fromAgentId
        scope.launch {
            settleChildren()
            if (_state.value != ConnectionState.CONNECTED ||
                agentIdBacking != acceptedAgent || sessionIdBacking != acceptedSession ||
                _teleportSession.value?.attemptId != attempt
            ) {
                return@launch
            }
            sendTeleportRequest(Messages.teleportLureRequest(acceptedAgent, acceptedSession, lure))
        }
        return true
    }
}
