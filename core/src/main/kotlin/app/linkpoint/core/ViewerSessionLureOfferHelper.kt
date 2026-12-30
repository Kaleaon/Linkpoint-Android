package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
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
internal fun acceptPendingLureOffer(session: ViewerSession, offer: PendingOffer.Lure): Boolean = acceptPendingLureOfferResult(session, offer).isExecuted

internal fun acceptPendingLureOfferResult(session: ViewerSession, offer: PendingOffer.Lure): SessionActionResult {
    with(session) {
        if (!checkManualTeleportAllowedWhileSeated()) {
            return SessionActionResult.BlockedByRlva(
                reason = "Teleporting while seated is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted,
            )
        }
        if (!rlva.canAcceptTeleportLure(offer.fromAgentId)) {
            val _ = _notices.tryEmit(ViewerNotice.Error("Teleport lures are restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLureRestricted))
            return SessionActionResult.BlockedByRlva(
                reason = "Teleport lures are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportLureRestricted,
            )
        }
        val acceptedAgent = agentIdBacking ?: return SessionActionResult.Skipped("Session is not ready")
        val acceptedSession = sessionIdBacking ?: return SessionActionResult.Skipped("Session is not ready")
        if (!claimPendingLureOffer(session, offer)) return SessionActionResult.Skipped("Teleport lure offer is no longer pending")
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
        return SessionActionResult.Executed
    }
}
