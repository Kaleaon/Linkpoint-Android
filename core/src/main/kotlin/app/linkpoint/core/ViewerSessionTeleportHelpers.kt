package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportPresentationMode
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal const val MAX_TELEPORT_Z_METERS: Float = 4096f

/**
 * Sanitizes teleport destination coordinates for either the active region or a remote region.
 *
 * Returns `null` when any input coordinate is non-finite (`NaN` or infinite). Otherwise clamps:
 * - X and Y to `0f..regionSizeX` / `0f..regionSizeY` from [activeRegionBounds] when [sameRegion]
 *   is `true`, preserving standard 256m clamping on regular regions while supporting OpenSim
 *   VarRegions.
 * - X and Y to `0f..RegionInfo.MAX_SIZE_METERS` (8192m) when [sameRegion] is `false`, because
 *   `MapBlockInfo` does not report remote region dimensions.
 * - Z to `0f..MAX_TELEPORT_Z_METERS` (`0f..4096f`).
 */
internal fun ViewerSession.sanitizeTeleportCoordinates(
    x: Float,
    y: Float,
    z: Float,
    sameRegion: Boolean,
): Vec3? {
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
    val (maxX, maxY) = if (sameRegion) {
        activeRegionBounds()
    } else {
        RegionInfo.MAX_SIZE_METERS to RegionInfo.MAX_SIZE_METERS
    }
    return Vec3(
        x = x.coerceIn(0f, maxX),
        y = y.coerceIn(0f, maxY),
        z = z.coerceIn(0f, MAX_TELEPORT_Z_METERS),
    )
}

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
    val _ = executeTeleportHomeResult()
}

internal fun ViewerSession.executeTeleportHomeResult(): SessionActionResult {
    if (_state.value != ConnectionState.CONNECTED) {
        failTeleportSession("Not connected to Second Life")
        return SessionActionResult.Skipped("Not connected to Second Life")
    }
    if (!checkManualTeleportAllowedWhileSeated()) {
        return SessionActionResult.BlockedByRlva(
            reason = "Teleporting while seated is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted,
        )
    }
    if (!rlva.canTeleportLocation() || !rlva.canTeleportLandmark()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Teleporting home is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted))
        return SessionActionResult.BlockedByRlva(
            reason = "Teleporting home is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted,
        )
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
    return SessionActionResult.Executed
}

internal fun ViewerSession.rlvaTeleportRetryBlockNotice(destination: String): ViewerNotice.Error? = when {
    isTeleportBlockedWhileSeated() -> ViewerNotice.Error(
        "Teleporting while seated is restricted by RLVa",
        typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted,
    )

    preservedFailedTeleportLureSenderId != null -> {
        val senderId = preservedFailedTeleportLureSenderId!!
        if (!rlva.canAcceptTeleportLure(senderId)) {
            ViewerNotice.Error(
                "Teleport lures are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaTeleportLureRestricted,
            )
        } else {
            null
        }
    }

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

/**
 * Script-forced RLVa `@tpto:regionName/x/y/z=force` teleport.
 * Bypasses user `@tploc` restrictions while still enforcing `canForceUnsitBy`, uses the local
 * region handle when already in [regionName], and fails cleanly without crashing if region lookup
 * times out or returns no match.
 */
internal suspend fun ViewerSession.forceTeleportByName(
    regionName: String,
    localX: Float,
    localY: Float,
    localZ: Float,
    sourceObjectId: UUID? = null,
    bypassUnsitCheck: Boolean = false,
    lookupTimeoutMs: Long = 15_000L,
): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    val trimmed = regionName.trim()
    if (trimmed.isEmpty()) return false
    if (!localX.isFinite() || !localY.isFinite() || !localZ.isFinite()) return false
    if (!bypassUnsitCheck) {
        val blockedByUnsit = synchronized(sitStateLock) {
            val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
            (_isSeated.value || parented || pendingGroundSitAfterStand) &&
                !rlva.canForceUnsitBy(sourceObjectId)
        }
        if (blockedByUnsit) return false
    }
    if (isSameRegionDestination(trimmed)) {
        val currentHandle = _region.value?.handle ?: 0L
        if (currentHandle != 0L) {
            return forceTeleportByRegionHandle(
                regionHandle = currentHandle,
                localX = localX,
                localY = localY,
                localZ = localZ,
                destinationLabel = trimmed,
                sourceObjectId = sourceObjectId,
                bypassUnsitCheck = true,
            )
        }
    }
    val c = circuit ?: return false
    val attempt = startTeleportSession(trimmed, TeleportPresentationMode.BANNER_REMOTE).attemptId
    pendingMapNameTarget = trimmed
    val wait = CompletableDeferred<List<MapBlockInfo>>().also { mapReply = it }
    val blocks = try {
        c.send(Messages.mapNameRequest(agentId, sessionId, trimmed))
        withTimeoutOrNull(lookupTimeoutMs) { wait.await() }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: Exception) {
        failTeleportSession(e.message ?: "The grid did not answer the region lookup", attemptId = attempt)
        return false
    } finally {
        if (mapReply === wait) {
            mapReply = null
            pendingMapNameTarget = null
        }
    }
    if (blocks == null) {
        failTeleportSession("The grid did not answer the region lookup", attemptId = attempt)
        return false
    }
    val block = blocks.firstOrNull { it.name.equals(trimmed, true) }
    if (block == null) {
        failTeleportSession("No region named \"$regionName\"", attemptId = attempt)
        return false
    }
    if (block.access == 254) {
        val classified = TeleportMessages.classifyFailure(TeleportMessages.CODE_NO_HOST)
        failTeleportSession(
            classified.message,
            attemptId = attempt,
            reasonCode = TeleportMessages.CODE_NO_HOST,
        )
        return false
    }
    val handle = ((block.x * 256L) shl 32) or (block.y * 256L)
    if (handle == 0L) {
        failTeleportSession("No region named \"$regionName\"", attemptId = attempt)
        return false
    }
    val sameRegion = _region.value?.handle == handle
    val sanitized = sanitizeTeleportCoordinates(localX, localY, localZ, sameRegion = sameRegion) ?: return false
    if (sameRegion) {
        cancelTeleportSession()
        recordDepartureForHistory()
        sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, sanitized.x, sanitized.y, sanitized.z))
        return true
    }
    recordDepartureForHistory()
    settleChildren()
    if (_state.value != ConnectionState.CONNECTED || _teleportSession.value?.attemptId != attempt) {
        return false
    }
    sendTeleportRequest(Messages.teleportLocationRequest(agentId, sessionId, handle, sanitized.x, sanitized.y, sanitized.z))
    return true
}
