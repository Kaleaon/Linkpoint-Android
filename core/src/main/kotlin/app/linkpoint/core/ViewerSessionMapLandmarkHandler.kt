package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.refreshBalanceImpl() {
    requireConnected()
    val c = checkNotNull(circuit) { "Not connected to Second Life" }
    c.send(Messages.moneyBalanceRequest(agentId, sessionId))
}

/**
 * Returns true when [regionName] matches the region the avatar currently stands in and we hold
 * a valid region handle, enabling an Aurora-style zero-screen instant intra-region jump.
 */
internal fun ViewerSession.isSameRegionDestinationImpl(regionName: String): Boolean {
    val cur = _region.value ?: return false
    val target = regionName.trim()
    return cur.handle != 0L && !cur.name.isNullOrBlank() && cur.name.equals(target, ignoreCase = true)
}

private fun ViewerSession.currentLocationSnapshot(): TeleportHistoryEntry? {
    val cur = _region.value ?: return null
    if (cur.handle == 0L) return null
    val pos = _agentPosition.value
    val x = pos?.x ?: 128f
    val y = pos?.y ?: 128f
    val z = pos?.z ?: 30f
    return TeleportHistoryEntry(
        regionName = cur.name?.takeIf { it.isNotBlank() } ?: "Region",
        regionHandle = cur.handle,
        x = x,
        y = y,
        z = z,
        timestampMs = clock(),
    )
}

internal fun ViewerSession.recordDepartureForHistory() {
    val snap = currentLocationSnapshot() ?: return
    _teleportHistory.update { st ->
        val updatedRecent = TeleportHistoryFilter.mergeRecent(
            incoming = listOf(snap),
            existing = st.recentLocations,
        )
        val last = st.backStack.lastOrNull()
        if (last != null &&
            last.regionHandle == snap.regionHandle &&
            kotlin.math.abs(last.x - snap.x) < 1f &&
            kotlin.math.abs(last.y - snap.y) < 1f &&
            kotlin.math.abs(last.z - snap.z) < 1f
        ) {
            st.copy(forwardStack = emptyList(), recentLocations = updatedRecent)
        } else {
            st.copy(
                backStack = (st.backStack + snap).takeLast(32),
                forwardStack = emptyList(),
                recentLocations = updatedRecent,
            )
        }
    }
}

internal fun ViewerSession.isTeleportBlockedWhileSeated(): Boolean = synchronized(sitStateLock) {
    if (rlva.canUnsit()) return false
    val parented = agentIdBacking?.let { scene.findByFullId(it) }?.let { it.parentId != 0L } == true
    // pendingGroundSitAfterStand covers the arrival window where a ground sit
    // requested during a teleport has been queued for the destination but not yet
    // re-latched: the avatar is committed to sitting, so @unsit=n blocks manual
    // teleports and lures exactly as it does once seated.
    _isSeated.value || parented || pendingGroundSitAfterStand
}

internal fun ViewerSession.checkManualTeleportAllowedWhileSeated(): Boolean {
    if (isTeleportBlockedWhileSeated()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting while seated is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportSeatedRestricted))
        return false
    }
    return true
}

/**
 * Instant same-region teleport (Aurora-Viewer fast local jump): skips MapNameRequest,
 * child-circuit settling, and any loading overlay while preserving all GPU/scene state.
 */
internal fun ViewerSession.teleportLocalImpl(x: Float, y: Float, z: Float, recordHistory: Boolean = true): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    val cur = _region.value ?: return false
    if (cur.handle == 0L) return false
    val sanitized = sanitizeTeleportCoordinates(x, y, z, sameRegion = true) ?: return false
    if (recordHistory) recordDepartureForHistory()
    sendTeleportRequest(
        Messages.teleportLocationRequest(
            agentId,
            sessionId,
            cur.handle,
            sanitized.x,
            sanitized.y,
            sanitized.z,
        ),
    )
    return true
}

/**
 * Teleport directly to a known 64-bit [regionHandle] at local coordinates ([x], [y], [z]).
 * Takes the zero-screen fast path when [regionHandle] matches the current region.
 */
internal fun ViewerSession.teleportByRegionHandleImpl(
    regionHandle: Long,
    x: Float,
    y: Float,
    z: Float,
    destinationLabel: String = "Map Destination",
    recordHistory: Boolean = true,
): Boolean {
    requireConnected()
    if (!checkManualTeleportAllowedWhileSeated()) return false
    if (!rlva.canTeleportLocation()) {
        _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return false
    }
    if (regionHandle == 0L) return false
    val sameRegion = _region.value?.handle == regionHandle
    val sanitized = sanitizeTeleportCoordinates(x, y, z, sameRegion = sameRegion) ?: return false
    if (sameRegion) {
        return teleportLocal(sanitized.x, sanitized.y, sanitized.z, recordHistory = recordHistory)
    }
    val (gridX, gridY) = MapTiles.regionHandleToGrid(regionHandle)
    val health = MapTiles.regionHealth(
        mapBlocksBacking[gridX to gridY],
        _mapBlocksFetchedAtMs.value,
        clock(),
    )
    if (health == MapTiles.RegionHealth.OFFLINE) {
        val attempt = startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE).attemptId
        val classified = TeleportMessages.classifyFailure(TeleportMessages.CODE_NO_HOST)
        failTeleportSession(
            classified.message,
            attemptId = attempt,
            reasonCode = TeleportMessages.CODE_NO_HOST,
        )
        return false
    }
    if (recordHistory) recordDepartureForHistory()
    startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE)
    scope.launch {
        settleChildren()
        sendTeleportRequest(
            Messages.teleportLocationRequest(
                agentId,
                sessionId,
                regionHandle,
                sanitized.x,
                sanitized.y,
                sanitized.z,
            ),
        )
    }
    return true
}

/**
 * Script-forced RLVa `@tpto` teleport to [regionHandle] at local ([localX], [localY], [localZ]).
 * Bypasses user `@tploc` restrictions, uses the fast local path when targeting the current
 * region, and runs the full remote teleport session + child-circuit settling for other regions.
 */
internal fun ViewerSession.forceTeleportByRegionHandle(
    regionHandle: Long,
    localX: Float,
    localY: Float,
    localZ: Float,
    destinationLabel: String = "RLVa Forced Teleport",
    sourceObjectId: UUID? = null,
    bypassUnsitCheck: Boolean = false,
): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (regionHandle == 0L) return false
    val sameRegion = _region.value?.handle == regionHandle
    val sanitized = sanitizeTeleportCoordinates(localX, localY, localZ, sameRegion = sameRegion) ?: return false
    if (!bypassUnsitCheck) {
        val blockedByUnsit = synchronized(sitStateLock) {
            val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
            (_isSeated.value || parented || pendingGroundSitAfterStand) &&
                !rlva.canForceUnsitBy(sourceObjectId)
        }
        if (blockedByUnsit) return false
    }
    if (sameRegion) {
        recordDepartureForHistory()
        sendTeleportRequest(
            Messages.teleportLocationRequest(
                agentId,
                sessionId,
                regionHandle,
                sanitized.x,
                sanitized.y,
                sanitized.z,
            ),
        )
        return true
    }
    recordDepartureForHistory()
    startTeleportSession(destinationLabel, TeleportPresentationMode.BANNER_REMOTE)
    scope.launch {
        settleChildren()
        sendTeleportRequest(
            Messages.teleportLocationRequest(
                agentId,
                sessionId,
                regionHandle,
                sanitized.x,
                sanitized.y,
                sanitized.z,
            ),
        )
    }
    return true
}

/**
 * Teleport directly to a nearby avatar in the current region (`TeleportLocationRequest`
 * with a 1.5 m personal-space offset toward the viewer's current position).
 * Uses high-precision scene coordinates when the avatar is within draw distance, falling
 * back to the simulator's `CoarseLocationUpdate` radar position.
 */
internal fun ViewerSession.teleportToAvatarImpl(targetId: UUID): Boolean {
    requireConnected()
    if (targetId == agentId) return false
    if (!checkManualTeleportAllowedWhileSeated()) return false
    val targetPos = resolveAvatarWorldPosition(targetId)
    if (targetPos == null) {
        _notices.tryEmit(ViewerNotice.Error("Resident is not in the current region", typedReason = SessionNoticeReason.ResidentNotInRegion))
        return false
    }
    val coarseAv = _nearby.value.firstOrNull { it.id == targetId }
    val tx = targetPos.x
    val ty = targetPos.y
    val tz = targetPos.z
    val myPos = _agentPosition.value
    val mx = myPos?.x ?: 128f
    val my = myPos?.y ?: 128f
    val dx = mx - tx
    val dy = my - ty
    val len = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
    val offsetX = if (len > 0.1f) (dx / len) * 1.5f else -1.5f
    val offsetY = if (len > 0.1f) (dy / len) * 1.5f else 0f
    val destX = (tx + offsetX).coerceIn(1f, 255f)
    val destY = (ty + offsetY).coerceIn(1f, 255f)
    val destZ = tz.coerceIn(1f, 4095f)
    val ok = teleportLocal(destX, destY, destZ)
    if (ok) {
        val targetName = names[targetId] ?: coarseAv?.name ?: "resident"
        system(SystemChatReason.TeleportingTo(targetName, destX.toInt(), destY.toInt(), destZ.toInt()))
    }
    return ok
}

/** Navigate one step backward in the session's [teleportHistory]. */
internal fun ViewerSession.teleportBackImpl(): Boolean = teleportBackResultImpl().isExecuted

internal fun ViewerSession.teleportBackResultImpl(): SessionActionResult {
    if (_state.value != ConnectionState.CONNECTED) {
        failTeleportSession("Not connected to Second Life")
        return SessionActionResult.Skipped("Not connected to Second Life")
    }
    val st = _teleportHistory.value
    val target = st.backStack.lastOrNull() ?: return SessionActionResult.Skipped("No earlier teleport history location available.")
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
    val curSnap = currentLocationSnapshot()
    _teleportHistory.value = st.copy(
        backStack = st.backStack.dropLast(1),
        forwardStack = if (curSnap != null) (st.forwardStack + curSnap).takeLast(32) else st.forwardStack,
    )
    val initiated = teleportByRegionHandle(
        regionHandle = target.regionHandle,
        x = target.x,
        y = target.y,
        z = target.z,
        destinationLabel = "${target.regionName} (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()})",
        recordHistory = false,
    )
    return if (initiated) {
        SessionActionResult.Executed
    } else {
        SessionActionResult.Skipped("Teleport back could not be initiated.")
    }
}

/** Navigate one step forward in the session's [teleportHistory]. */
internal fun ViewerSession.teleportForwardImpl(): Boolean = teleportForwardResultImpl().isExecuted

internal fun ViewerSession.teleportForwardResultImpl(): SessionActionResult {
    if (_state.value != ConnectionState.CONNECTED) {
        failTeleportSession("Not connected to Second Life")
        return SessionActionResult.Skipped("Not connected to Second Life")
    }
    val st = _teleportHistory.value
    val target = st.forwardStack.lastOrNull() ?: return SessionActionResult.Skipped("No forward teleport history location available.")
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
    val curSnap = currentLocationSnapshot()
    _teleportHistory.value = st.copy(
        backStack = if (curSnap != null) (st.backStack + curSnap).takeLast(32) else st.backStack,
        forwardStack = st.forwardStack.dropLast(1),
    )
    val initiated = teleportByRegionHandle(
        regionHandle = target.regionHandle,
        x = target.x,
        y = target.y,
        z = target.z,
        destinationLabel = "${target.regionName} (${target.x.toInt()}, ${target.y.toInt()}, ${target.z.toInt()})",
        recordHistory = false,
    )
    return if (initiated) {
        SessionActionResult.Executed
    } else {
        SessionActionResult.Skipped("Teleport forward could not be initiated.")
    }
}

/** Teleport to a saved recent [TeleportHistoryEntry], using region handle when known. */
internal fun ViewerSession.teleportToHistoryEntryImpl(entry: TeleportHistoryEntry): Boolean = teleportToHistoryEntryResultImpl(entry).isExecuted

internal fun ViewerSession.teleportToHistoryEntryResultImpl(entry: TeleportHistoryEntry): SessionActionResult {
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
    if (!rlva.canTeleportLocation()) {
        val _ = _notices.tryEmit(ViewerNotice.Error("Teleporting by location is restricted by RLVa", typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted))
        return SessionActionResult.BlockedByRlva(
            reason = "Teleporting by location is restricted by RLVa",
            typedReason = SessionNoticeReason.RlvaTeleportLocationRestricted,
        )
    }
    val label = "${entry.regionName} (${entry.x.toInt()}, ${entry.y.toInt()}, ${entry.z.toInt()})"
    if (entry.regionHandle != 0L) {
        val initiated = teleportByRegionHandle(
            regionHandle = entry.regionHandle,
            x = entry.x,
            y = entry.y,
            z = entry.z,
            destinationLabel = label,
            recordHistory = true,
        )
        return if (initiated) {
            SessionActionResult.Executed
        } else {
            SessionActionResult.Skipped("Teleport to ${entry.regionName} could not be initiated.")
        }
    }
    if (entry.regionName.isBlank()) return SessionActionResult.Skipped("History entry has no region name.")
    scope.launch {
        val _ = runCatching { teleport(entry.regionName, entry.x, entry.y, entry.z) }
    }
    return SessionActionResult.Executed
}

/**
 * Teleport to a region by name.
 * - Same-region destinations take the zero-screen fast path directly via `TeleportLocationRequest`.
 * - Cross-region destinations look up the grid handle and show a lightweight non-blocking banner.
 */
internal suspend fun ViewerSession.teleportImpl(regionName: String, x: Float = 128f, y: Float = 128f, z: Float = 30f) = this@teleportImpl.executeTeleportByName(regionName = regionName, x = x, y = y, z = z)

internal fun ViewerSession.teleportHomeImpl() = this@teleportHomeImpl.executeTeleportHome()
