package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun ViewerSession.executeTeleportByName(
    regionName: String,
    x: Float,
    y: Float,
    z: Float,
) {
    val _ = executeTeleportByNameResult(regionName, x, y, z)
}

internal suspend fun ViewerSession.executeTeleportByNameResult(
    regionName: String,
    x: Float,
    y: Float,
    z: Float,
): SessionActionResult {
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) {
        return SessionActionResult.BlockedByRlva(
            reason = "Teleporting while seated is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted,
        )
    }
    if (!rlva.canTeleportLocation()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return SessionActionResult.BlockedByRlva(
            reason = "Teleporting by location is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted,
        )
    }
    val trimmed = regionName.trim()
    if (isSameRegionDestination(trimmed) && teleportLocal(x, y, z)) {
        return SessionActionResult.Executed
    }
    recordDepartureForHistory()
    // Session 236: capture this attempt's epoch — the lookup failures below must not
    // clobber a newer retry's session if one started while this lookup was in flight.
    val attempt = startTeleportSession(trimmed, TeleportPresentationMode.BANNER_REMOTE).attemptId
    pendingMapNameTarget = trimmed
    val wait = CompletableDeferred<List<MapBlockInfo>>().also { mapReply = it }
    circuit!!.send(Messages.mapNameRequest(agentId, sessionId, trimmed))
    val blocks = try {
        withTimeoutOrNull(15_000) { wait.await() } ?: throw java.io.IOException("The grid did not answer the region lookup")
    } catch (e: Exception) {
        failTeleportSession(e.message ?: "The grid did not answer the region lookup", attemptId = attempt)
        throw e
    } finally {
        if (mapReply === wait) {
            mapReply = null
            pendingMapNameTarget = null
        }
    }
    val block = blocks.firstOrNull { it.name.equals(trimmed, true) }
    if (block == null) {
        val err = IllegalArgumentException("No region named \"$regionName\"")
        failTeleportSession(err.message ?: "No region named \"$regionName\"", attemptId = attempt)
        throw err
    }
    if (block.access == 254) {
        val classified = TeleportMessages.classifyFailure(TeleportMessages.CODE_NO_HOST)
        failTeleportSession(
            classified.message,
            attemptId = attempt,
            reasonCode = TeleportMessages.CODE_NO_HOST,
        )
        return SessionActionResult.Skipped(classified.message)
    }
    val handle = ((block.x * 256L) shl 32) or (block.y * 256L)
    if (_region.value?.handle == handle && handle != 0L) {
        cancelTeleportSession()
        sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, x, y, z))
        return SessionActionResult.Executed
    }
    settleChildren()
    sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, x, y, z))
    return SessionActionResult.Executed
}

internal fun ViewerSession.executeTeleportHome() {
    if (_state.value != ConnectionState.CONNECTED) {
        failTeleportSession("Not connected to Second Life")
        return
    }
    if (!checkManualTeleportAllowedWhileSeated()) return
    if (!rlva.canTeleportLocation() || !rlva.canTeleportLandmark()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting home is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted))
        return
    }
    recordDepartureForHistory()
    startTeleportSession("Home", TeleportPresentationMode.BANNER_REMOTE)
    scope.launch {
        settleChildren()
        val currentAgentId = agentIdBacking ?: return@launch
        val currentSessionId = sessionIdBacking ?: return@launch
        if (_state.value != ConnectionState.CONNECTED) return@launch
        sendTeleportRequest(Messages.teleportHome(currentAgentId, currentSessionId))
    }
}

internal fun ViewerSession.rlvaTeleportRetryBlockNotice(destination: String): ViewerNotice.Error? = when {
    isTeleportBlockedWhileSeated() -> ViewerNotice.Error(
        "Teleporting while seated is restricted by RLVa",
        typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted,
    )

    destination.equals("home", ignoreCase = true) -> {
        if (!rlva.canTeleportLocation() || !rlva.canTeleportLandmark()) {
            ViewerNotice.Error(
                "Teleporting home is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted,
            )
        } else {
            null
        }
    }

    preservedFailedTeleportIsLandmark -> {
        if (!rlva.canTeleportLandmark()) {
            ViewerNotice.Error(
                "Teleporting to landmarks is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportLandmarkRestricted,
            )
        } else {
            null
        }
    }

    else -> {
        if (!rlva.canTeleportLocation()) {
            ViewerNotice.Error(
                "Teleporting by location is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted,
            )
        } else {
            null
        }
    }
}
