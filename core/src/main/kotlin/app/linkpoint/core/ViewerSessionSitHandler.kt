package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.RLVA_REACH_TOLERANCE_METERS
import app.linkpoint.core.ViewerSession.RlvaSitReach
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import kotlin.math.sqrt

internal fun ViewerSession.cancelPendingSit(stopWalkToSitAutoPilot: Boolean = false) {
    synchronized(sitStateLock) {
        val current = pendingSitRequest ?: return
        pendingSitRequest = null
        if (stopWalkToSitAutoPilot && current.awaitingAutoPilotArrival) {
            stopAutoPilot()
        }
    }
}

internal fun ViewerSession.requestSitInternal(
    targetId: UUID,
    offset: Vec3,
    rlvaForced: Boolean = false,
    reRequestCount: Int = 0,
) {
    val c = circuit ?: return
    synchronized(sitStateLock) {
        stopAutoPilot()
        pendingSitRequest = null
        pendingGroundSitAfterStand = false
        pendingGroundSitAfterStandRlvaForced = false
        setStandUpLatchUntilMs(0L)
        val now = monotonicClock()
        pendingSitRequest = PendingSitRequest(
            targetId = targetId,
            offset = offset,
            requestedAtMs = now,
            deadlineMs = now + SIT_REQUEST_TIMEOUT_MS,
            rlvaForced = rlvaForced,
            reRequestCount = reRequestCount,
        )
    }
    c.send(Messages.agentRequestSit(agentId, sessionId, targetId, offset.x, offset.y, offset.z))
}

internal fun ViewerSession.onAvatarSitResponse(m: Incoming.AvatarSitResponse) {
    if (m.targetId == Messages.NULL_UUID) {
        val shouldFail = synchronized(sitStateLock) {
            val now = monotonicClock()
            if (activePendingSitRequestForResponseLocked(m.targetId, now) == null) {
                return@synchronized false
            }
            clearPendingSitForFailureLocked()
            true
        }
        if (shouldFail) {
            _notices.tryEmit(ViewerNotice.Error("Unable to sit on target object", typedReason = SessionNoticeReason.UnableToSitOnObject))
        }
        return
    }
    if (m.autoPilot) {
        var blockedSitReach: ViewerSession.RlvaSitReach? = null
        var emitUnableToSitNotice = false
        synchronized(sitStateLock) {
            val now = monotonicClock()
            val priorRequest = activePendingSitRequestForResponseLocked(m.targetId, now) ?: return@synchronized
            val isRlvaForced = priorRequest.rlvaForced
            if (!isRlvaForced) {
                val sitReach = queryRlvaSitReach(m.targetId)
                if (!sitReach.allowed) {
                    pendingSitRequest = null
                    blockedSitReach = sitReach
                    return@synchronized
                }
            }
            val targetPos = resolveSitTargetWorldPosition(m.targetId, m.sitPosition)
            if (targetPos == null) {
                clearPendingSitForFailureLocked()
                emitUnableToSitNotice = true
                return@synchronized
            }
            val priorOffset = priorRequest.offset
            val priorReRequestCount = priorRequest.reRequestCount
            val parented = agentIdBacking?.let { scene.findByFullId(it) }?.let { it.parentId != 0L } == true
            val needsStandUp = _isSeated.value || parented
            if (needsStandUp) {
                if (priorReRequestCount >= MAX_SIT_AUTOPILOT_RE_REQUESTS) {
                    clearPendingSitForFailureLocked()
                    emitUnableToSitNotice = true
                    return@synchronized
                }
                val triggeredStandTeleport = standUpInternal()
                if (triggeredStandTeleport) {
                    return@synchronized
                }
            }
            pendingSitRequest = PendingSitRequest(
                targetId = m.targetId,
                offset = priorOffset,
                requestedAtMs = now,
                deadlineMs = now + SIT_AUTOPILOT_TIMEOUT_MS,
                response = m,
                awaitingAutoPilotArrival = true,
                rlvaForced = isRlvaForced,
                requiresFreshSitRequest = needsStandUp,
                reRequestCount = priorReRequestCount,
            )
            val targetLabel = _objectProperties.value[m.targetId]?.name?.takeIf { it.isNotBlank() }
                ?: names[m.targetId]?.takeIf { it.isNotBlank() }
                ?: "Sit target"
            val started = startAutoPilotTo(
                x = targetPos.x,
                y = targetPos.y,
                z = targetPos.z,
                label = targetLabel,
                stopDistanceMeters = 1.5f,
                announce = false,
            )
            if (!started) {
                clearPendingSitForFailureLocked()
                emitUnableToSitNotice = true
            }
        }
        if (blockedSitReach != null) {
            emitRlvaSitReachNotice(blockedSitReach)
        } else if (emitUnableToSitNotice) {
            _notices.tryEmit(ViewerNotice.Error("Unable to sit on target object", typedReason = SessionNoticeReason.UnableToSitOnObject))
        }
        return
    }
    var blockedDirectSitReach: ViewerSession.RlvaSitReach? = null
    val hasActiveDirectPending = synchronized(sitStateLock) {
        val now = monotonicClock()
        val priorRequest = activePendingSitRequestForResponseLocked(m.targetId, now) ?: return@synchronized false
        if (!priorRequest.rlvaForced) {
            val sitReach = queryRlvaSitReach(m.targetId)
            if (!sitReach.allowed) {
                pendingSitRequest = null
                blockedDirectSitReach = sitReach
                return@synchronized false
            }
        }
        true
    }
    if (blockedDirectSitReach != null) {
        emitRlvaSitReachNotice(blockedDirectSitReach)
        return
    }
    if (!hasActiveDirectPending) return
    confirmSitInternal(m, requireActivePendingRequest = true)
}

internal fun ViewerSession.recordPreSitOriginLocked(self: SimObject?) {
    val unparentedPos = if (self != null && self.parentId == 0L) {
        scene.worldTransform(self)?.first
    } else {
        null
    }
    val pos: Vec3?
    val regionHandle: Long
    if (unparentedPos != null) {
        pos = unparentedPos
        regionHandle = currentRootRegionHandle()
    } else if (lastUnparentedPosition != null) {
        pos = lastUnparentedPosition
        regionHandle = lastUnparentedRegionHandle.takeIf { it != 0L } ?: currentRootRegionHandle()
    } else {
        pos = self?.let { scene.worldTransform(it)?.first } ?: _agentPosition.value
        regionHandle = currentRootRegionHandle()
    }
    if (pos != null && regionHandle != 0L) {
        rlva.recordStandOrigin(regionHandle, pos.x, pos.y, pos.z)
    }
}

internal fun ViewerSession.confirmSit(response: Incoming.AvatarSitResponse) {
    confirmSitInternal(response, requireActivePendingRequest = false)
}

private fun ViewerSession.confirmSitInternal(
    response: Incoming.AvatarSitResponse,
    requireActivePendingRequest: Boolean,
) {
    val c = circuit ?: return
    val confirmed = synchronized(sitStateLock) {
        val now = monotonicClock()
        if (requireActivePendingRequest && activePendingSitRequestForResponseLocked(response.targetId, now) == null) {
            return@synchronized false
        }
        val self = scene.findByFullId(agentId)
        recordPreSitOriginLocked(self)
        pendingSitRequest = null
        pendingGroundSitAfterStand = false
        pendingGroundSitAfterStandRlvaForced = false
        stopAutoPilot()
        setStandUpLatchUntilMs(0L)
        sitOnGroundLatchUntilMs = 0L
        val priorParentLocalId = self?.parentId ?: 0L
        val priorParentRootLocalId = resolveParentLinksetRootLocalIdLocked(priorParentLocalId)
        val expectedLinksetRootLocalId = resolveLinksetRootLocalIdLocked(response.targetId)
        val candidateSitCamera = if (response.cameraEyeOffset != Vec3.ZERO || response.cameraAtOffset != Vec3.ZERO || response.forceMouselook) {
            SitCameraConfig(
                targetId = response.targetId,
                sitPosition = response.sitPosition,
                sitRotation = response.sitRotation,
                cameraEyeOffset = response.cameraEyeOffset,
                cameraAtOffset = response.cameraAtOffset,
                forceMouselook = response.forceMouselook,
            )
        } else {
            null
        }
        val previousSitCamera = _sitCamera.value
        val sameLinksetSwitch = priorParentLocalId != 0L &&
            expectedLinksetRootLocalId != null &&
            expectedLinksetRootLocalId == priorParentRootLocalId
        val shouldStage = priorParentLocalId != 0L && !sameLinksetSwitch
        pendingObjectSit = PendingObjectSitTransition(
            targetId = response.targetId,
            expectedLinksetRootLocalId = expectedLinksetRootLocalId,
            priorParentLocalId = priorParentLocalId,
            candidateSitCamera = candidateSitCamera,
            previousSitCamera = previousSitCamera,
            staged = shouldStage,
        )
        pendingSitTarget = PendingSitTarget.OBJECT
        pendingSitUntilMs = now + sitTransitionGraceMs
        _isGroundSitting.value = false
        clearFlightState(clearPending = true, notifyLslBridge = false)
        clearMovementAndSprintState()
        clearReconciledPosture()
        if (_locomotion.value.isGroundSitting) {
            _locomotion.update { it.copy(isGroundSitting = false) }
        }
        if (!shouldStage) {
            _sitCamera.value = candidateSitCamera
        }
        true
    }
    if (!confirmed) return
    syncLslBridgeLocomotionState()
    c.send(Messages.agentSit(agentId, sessionId))
    syncSimulatorAlwaysRun()
    sendAgentUpdate()
}

private fun ViewerSession.monotonicLatchDeadline(durationMs: Long): Long {
    val deadline = monotonicClock() + durationMs
    return if (deadline == 0L) 1L else deadline
}

internal fun ViewerSession.standUpInternal(
    queueGroundSitAfterStand: Boolean = false,
    queueGroundSitAfterStandRlvaForced: Boolean = false,
): Boolean {
    lovense.onSafetyStop("Stand up")
    val standTpEffect = synchronized(sitStateLock) {
        val wasSeatedOnObject = wasObjectSeated ||
            (_isSeated.value && !_isGroundSitting.value) ||
            pendingSitTarget == PendingSitTarget.OBJECT ||
            (scene.findByFullId(agentId)?.parentId?.let { it != 0L } == true)
        wasObjectSeated = false
        cancelPendingSit(stopWalkToSitAutoPilot = true)
        _sitCamera.value = null
        val now = monotonicClock()
        pendingSitTarget = PendingSitTarget.STAND
        pendingSitUntilMs = now + sitTransitionGraceMs
        pendingObjectSit = null
        sitOnGroundLatchUntilMs = 0L
        setStandUpLatchUntilMs(monotonicLatchDeadline(STAND_UP_LATCH_MS))
        _isSeated.value = false
        _isGroundSitting.value = false
        clearMovementAndSprintState()
        val nextSwimming = computeIsSwimming(
            agentZ = _agentPosition.value?.z,
            waterHeight = _region.value?.waterHeight,
            seated = false,
            groundSitting = false,
        )
        _locomotion.update { cur ->
            if (!cur.isSeated && !cur.isGroundSitting && cur.isSwimming == nextSwimming) {
                cur
            } else {
                cur.copy(isSeated = false, isGroundSitting = false, isSwimming = nextSwimming)
            }
        }
        val effect = if (wasSeatedOnObject) rlva.consumeStandTeleportEffect() else null
        val shouldQueueGroundSit = queueGroundSitAfterStand && effect == null
        pendingGroundSitAfterStand = shouldQueueGroundSit
        pendingGroundSitAfterStandRlvaForced = shouldQueueGroundSit && queueGroundSitAfterStandRlvaForced
        effect
    }
    syncLslBridgeLocomotionState()
    syncSimulatorAlwaysRun()
    sendAgentUpdate()
    agentUpdateWake.trySend(Unit)
    if (standTpEffect != null) {
        val _ = forceTeleportByRegionHandle(
            regionHandle = standTpEffect.regionHandle,
            localX = standTpEffect.localX,
            localY = standTpEffect.localY,
            localZ = standTpEffect.localZ,
            bypassUnsitCheck = true,
        )
        return true
    }
    return false
}

internal fun ViewerSession.resolveSelfAvatarAndPosition(): Pair<SimObject?, Vec3?> {
    val selfAvatar = agentIdBacking?.let { scene.findByFullId(it) }
    val ownPos = selfAvatar?.let { scene.worldTransform(it)?.first }
        ?: _agentPosition.value
    return selfAvatar to ownPos
}

/**
 * Side-effect-free RLVa sit eligibility and reachability query (`@sit=n`, `@sittp`,
 * and `@unsit=n` while seated).
 *
 * Reuses the exact restriction precedence (`@sit=n`, then `@sittp`, then seated/parented `@unsit=n`),
 * avatar position resolution, target position resolution, and [RLVA_REACH_TOLERANCE_METERS]
 * tolerance enforced by [sitOn] without emitting error notices.
 */
internal fun ViewerSession.queryRlvaSitReachImpl(
    targetId: UUID?,
    rlvaEnabled: Boolean = this@queryRlvaSitReachImpl.rlva.enabled,
): RlvaSitReach {
    if (!rlvaEnabled || !rlva.enabled) return RlvaSitReach(allowed = true)
    if (!rlva.canSit()) {
        return RlvaSitReach(
            allowed = false,
            blockedBySitRestriction = true,
        )
    }
    val (selfAvatar, ownPos) = resolveSelfAvatarAndPosition()
    val maxSit = rlva.maxSitDistanceMeters()
    var avatarDist: Float? = null
    if (maxSit != null) {
        val sceneObj = targetId?.let { scene.findByFullId(it) }
        val targetPos = sceneObj?.let { scene.worldTransform(it)?.first }
        if (targetPos == null || ownPos == null) {
            return RlvaSitReach(
                allowed = false,
                blockedByMissingPosition = true,
                maxDistanceMeters = maxSit,
            )
        }
        val dx = targetPos.x - ownPos.x
        val dy = targetPos.y - ownPos.y
        val dz = targetPos.z - ownPos.z
        val dist = sqrt(dx * dx + dy * dy + dz * dz)
        avatarDist = dist
        if (dist > maxSit + RLVA_REACH_TOLERANCE_METERS) {
            return RlvaSitReach(
                allowed = false,
                blockedByDistance = true,
                maxDistanceMeters = maxSit,
                avatarDistanceMeters = dist,
            )
        }
    }
    val parented = selfAvatar?.let { it.parentId != 0L } == true
    if ((_isSeated.value || parented) && !rlva.canUnsit()) {
        return RlvaSitReach(
            allowed = false,
            blockedByUnsitRestriction = true,
            maxDistanceMeters = maxSit,
            avatarDistanceMeters = avatarDist,
        )
    }
    return RlvaSitReach(
        allowed = true,
        maxDistanceMeters = maxSit,
        avatarDistanceMeters = avatarDist,
    )
}

internal fun ViewerSession.emitRlvaSitReachNotice(sitReach: RlvaSitReach) {
    when {
        sitReach.blockedBySitRestriction || sitReach.blockedByMissingPosition -> {
            _notices.tryEmit(ViewerNotice.Error("Sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaSittingRestricted))
        }

        sitReach.blockedByDistance -> {
            val maxSit = sitReach.maxDistanceMeters ?: 0f
            _notices.tryEmit(ViewerNotice.Error("Object is too far to sit (RLVa limit: %.1f m)".format(maxSit), typedReason = SessionNoticeReason.RlvaSitDistanceExceeded(maxSit)))
        }

        sitReach.blockedByUnsitRestriction -> {
            _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
        }
    }
}

/**
 * Immediately cancels any in-flight non-forced sit request (including walk-to-sit AutoPilot)
 * when newly updated RLVa restrictions block sitting on the pending target.
 */
internal fun ViewerSession.enforceRlvaPendingSitRestrictions() {
    val blockedReach = synchronized(sitStateLock) {
        val current = pendingSitRequest ?: return
        if (current.rlvaForced) return
        val sitReach = queryRlvaSitReach(current.targetId)
        if (sitReach.allowed) return
        pendingSitRequest = null
        if (current.awaitingAutoPilotArrival) {
            stopAutoPilot()
        }
        sitReach
    }
    emitRlvaSitReachNotice(blockedReach)
}

/** Request to sit on an in-world object. Respects RLVa `@sit=n`, `@sittp`, and `@unsit=n` while seated. */
internal fun ViewerSession.sitOnImpl(targetId: UUID, offset: Vec3 = Vec3.ZERO): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (circuit == null) return false
    val targetObj = scene.findByFullId(targetId)
    if (targetObj != null && !scene.canSitOn(targetObj)) return false
    val sitReach = queryRlvaSitReach(targetId)
    if (!sitReach.allowed) {
        emitRlvaSitReachNotice(sitReach)
        return false
    }
    requestSitInternal(targetId, offset)
    return true
}

internal fun ViewerSession.beginGroundSitLatch(queuedForArrival: Boolean = false) {
    synchronized(sitStateLock) {
        pendingGroundSitAfterStand = false
        pendingGroundSitAfterStandRlvaForced = false
        // Only a ground sit asked for while a teleport/handoff is already in flight
        // is a request to sit at the destination. The queued re-sit latch itself is
        // not a new request, so it must not re-arm this for a later arrival reset.
        groundSitRequestedDuringTeleport =
            !queuedForArrival && teleportOrHandoffInFlight()
        cancelPendingSit(stopWalkToSitAutoPilot = true)
        _sitCamera.value = null
        val now = monotonicClock()
        pendingSitTarget = PendingSitTarget.GROUND
        pendingSitUntilMs = now + sitTransitionGraceMs
        pendingObjectSit = null
        setStandUpLatchUntilMs(0L)
        sitOnGroundLatchUntilMs = monotonicLatchDeadline(SIT_ON_GROUND_LATCH_MS)
        _isSeated.value = true
        _isGroundSitting.value = true
        clearFlightState(clearPending = true, notifyLslBridge = false)
        clearMovementAndSprintState()
        _locomotion.update {
            it.copy(
                isSeated = true,
                isGroundSitting = true,
                isFlying = false,
                isFlyingSlow = false,
                isFalling = false,
                isPreJumping = false,
                isJumping = false,
                isLanding = false,
                isSoftLanding = false,
                isCrouching = false,
                isCrouchWalking = false,
                isSwimming = false,
            )
        }
    }
    syncLslBridgeLocomotionState()
    syncSimulatorAlwaysRun()
    sendAgentUpdate()
    agentUpdateWake.trySend(Unit)
}

internal fun ViewerSession.isAirborneForGroundSit(): Boolean = run {
    synchronized(autoPilotLock) {
        val loco = _locomotion.value
        _isFlying.value ||
            pendingFlyState == true ||
            loco.isFlying ||
            loco.isFlyingSlow ||
            loco.isFalling ||
            loco.isJumping
    }
}

internal fun ViewerSession.sitOnGroundInternal(rlvaForced: Boolean, rlvaSourceObjectId: UUID? = null): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (!rlvaForced && !rlva.canSit()) {
        _notices.tryEmit(ViewerNotice.Error("Sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaSittingRestricted))
        return false
    }
    if (!rlvaForced && !rlva.canSitGround()) {
        _notices.tryEmit(ViewerNotice.Error("Ground sitting is restricted by RLVa", typedReason = SessionNoticeReason.RlvaGroundSittingRestricted))
        return false
    }
    var blockedByUnsit = false
    var stoodUpForGroundSit = false
    var airborne = false
    synchronized(sitStateLock) {
        val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
        val isSeatedNow = _isSeated.value || parented || pendingGroundSitAfterStand
        val unsitBlocked = isSeatedNow && if (rlvaForced) {
            !rlva.canForceUnsitBy(rlvaSourceObjectId)
        } else {
            !rlva.canUnsit()
        }
        if (unsitBlocked) {
            blockedByUnsit = true
            return@synchronized
        }
        if ((_isSeated.value && !_isGroundSitting.value) || parented || pendingGroundSitAfterStand) {
            val _ = standUpInternal(
                queueGroundSitAfterStand = true,
                queueGroundSitAfterStandRlvaForced = rlvaForced,
            )
            stoodUpForGroundSit = true
            return@synchronized
        }
        if (isAirborneForGroundSit()) {
            airborne = true
            return@synchronized
        }
        beginGroundSitLatch()
    }
    if (blockedByUnsit) {
        if (!rlvaForced) {
            _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
        }
        return false
    }
    if (stoodUpForGroundSit) return true
    if (airborne) return false
    return true
}

/** Stand up from any sat-on object or ground sit. Respects RLVa `@unsit=n`. */
internal fun ViewerSession.standUpImpl(): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (!rlva.canUnsit()) {
        _notices.tryEmit(ViewerNotice.Error("Standing up is restricted by RLVa", typedReason = SessionNoticeReason.RlvaStandingUpRestricted))
        return false
    }
    val _ = standUpInternal()
    return true
}
