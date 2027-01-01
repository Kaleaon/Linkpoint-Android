package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.RlvaEffect
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/**
 * Walk the avatar. [forward] and [strafe] are -1, 0 or 1 (strafe positive = left), [up] is 1 to
 * rise or -1 to descend when flying, [turn] is 1 to turn left or -1 to turn right, [yaw] is the
 * heading in radians (0 faces +X, east), [primaryFire] triggers edge-detected `LBUTTON` /
 * `ML_LBUTTON` down and up flags for scripted weapons and attachments, and [cameraHeadingOnly]
 * syncs passive camera heading (`bodyYaw` + `AgentUpdate`) without emitting turn/yaw control
 * flags or cancelling Auto-Pilot / pending sits.
 */
internal fun ViewerSession.setMovementImpl(
    forward: Int,
    strafe: Int,
    up: Int = 0,
    yaw: Float = this@setMovementImpl.bodyYaw,
    fly: Boolean = false,
    fast: Boolean = false,
    turn: Int = 0,
    mouselook: Boolean = false,
    fromAutoPilot: Boolean = false,
    primaryFire: Boolean = false,
    cameraHeadingOnly: Boolean = false,
) {
    if (cameraHeadingOnly) {
        val yawFlagsMask = AgentControl.YAW_POS or
            AgentControl.YAW_NEG or
            AgentControl.TURN_LEFT or
            AgentControl.TURN_RIGHT
        val scriptCtrl = _scriptControls.value
        val changed = synchronized(autoPilotLock) {
            val seated = _isSeated.value
            val groundSitting = _isGroundSitting.value
            val prevFlags = controlFlags
            val prevBodyYaw = bodyYaw
            val baseFlags = prevFlags and yawFlagsMask.inv()
            val nextFlags = if (mouselook) {
                baseFlags or AgentControl.MOUSELOOK
            } else {
                baseFlags and AgentControl.MOUSELOOK.inv()
            }
            controlFlags = nextFlags
            val yawDelta = Messages.wrapAngle(yaw - prevBodyYaw)
            val yawBlocked = (yawDelta > 0f && scriptCtrl.isBlocked(AgentControl.YAW_POS)) ||
                (yawDelta < 0f && scriptCtrl.isBlocked(AgentControl.YAW_NEG))
            if (!seated && !groundSitting && !yawBlocked) {
                bodyYaw = yaw
                val _ = headingTracker.update(yaw)
            }
            nextFlags != prevFlags || bodyYaw != prevBodyYaw
        }
        if (changed && _state.value == ConnectionState.CONNECTED) {
            sendAgentUpdate()
        }
        return
    }
    val wasActive = hasActiveAgentUpdateInput()
    val hasDirectionalInput = forward != 0 || strafe != 0 || up != 0 || turn != 0
    if (!fromAutoPilot && (hasDirectionalInput || primaryFire)) {
        recordUserActivity()
    }
    if (!fromAutoPilot && hasDirectionalInput) {
        synchronized(sitStateLock) {
            synchronized(autoPilotLock) {
                if (_autoPilot.value !is AutoPilotState.Idle) {
                    resetAutoPilotTrackingLocked()
                    lastAutoPilotEmittedYaw = Float.NaN
                    _autoPilot.value = AutoPilotState.Idle
                }
            }
            pendingGroundSitAfterStand = false
            pendingGroundSitAfterStandRlvaForced = false
            cancelPendingSit()
        }
    }
    val scriptCtrl = _scriptControls.value
    val rlvaCanFly = rlva.canFly()
    val rlvaCanTempRun = rlva.canTempRun()
    val rlvaCanAlwaysRun = rlva.canAlwaysRun()
    var fireOnlyChanged = false
    var handledFireOnly = false
    val f = synchronized(autoPilotLock) {
        if (!fromAutoPilot && _autoPilot.value !is AutoPilotState.Idle && !hasDirectionalInput) {
            val prevFlags = controlFlags
            val nextFlags = if (mouselook) {
                prevFlags or AgentControl.MOUSELOOK
            } else {
                prevFlags and AgentControl.MOUSELOOK.inv()
            }
            controlFlags = nextFlags
            val mouselookChanged = nextFlags != prevFlags
            val fireChanged = primaryFireState.update(pressed = primaryFire, mouselook = mouselook)
            fireOnlyChanged = mouselookChanged || fireChanged
            handledFireOnly = true
            return@synchronized 0L
        }
        val seated = _isSeated.value
        val groundSitting = _isGroundSitting.value
        val effectiveFly = fly && !seated && rlvaCanFly
        val prevFlying = _isFlying.value
        if (effectiveFly != prevFlying) {
            pendingFlyState = effectiveFly
            pendingFlyUntilMs = monotonicClock() + FLY_TRANSITION_GRACE_MS
        }
        var flags = 0L
        if (forward > 0) {
            flags = flags or AgentControl.AT_POS
        } else if (forward < 0) {
            flags = flags or AgentControl.AT_NEG
        }
        if (strafe > 0) {
            flags = flags or AgentControl.LEFT_POS
        } else if (strafe < 0) {
            flags = flags or AgentControl.LEFT_NEG
        }
        if (up > 0) {
            flags = flags or AgentControl.UP_POS
        } else if (up < 0) {
            flags = flags or AgentControl.UP_NEG
        }
        if (turn > 0) {
            flags = flags or AgentControl.YAW_POS
            if (!scriptCtrl.isBlocked(AgentControl.YAW_POS)) flags = flags or AgentControl.TURN_LEFT
        } else if (turn < 0) {
            flags = flags or AgentControl.YAW_NEG
            if (!scriptCtrl.isBlocked(AgentControl.YAW_NEG)) flags = flags or AgentControl.TURN_RIGHT
        }
        if (effectiveFly) flags = flags or AgentControl.FLY
        if (mouselook || (fromAutoPilot && (controlFlags and AgentControl.MOUSELOOK) != 0L)) flags = flags or AgentControl.MOUSELOOK
        val forwardBlocked = (forward > 0 && scriptCtrl.isBlocked(AgentControl.AT_POS)) ||
            (forward < 0 && scriptCtrl.isBlocked(AgentControl.AT_NEG))
        val strafeBlocked = (strafe > 0 && scriptCtrl.isBlocked(AgentControl.LEFT_POS)) ||
            (strafe < 0 && scriptCtrl.isBlocked(AgentControl.LEFT_NEG))
        val upBlocked = (up > 0 && scriptCtrl.isBlocked(AgentControl.UP_POS)) ||
            (up < 0 && scriptCtrl.isBlocked(AgentControl.UP_NEG))
        val turnBlocked = (turn > 0 && scriptCtrl.isBlocked(AgentControl.YAW_POS)) ||
            (turn < 0 && scriptCtrl.isBlocked(AgentControl.YAW_NEG))

        val localForward = if (forwardBlocked) 0 else forward
        val localStrafe = if (strafeBlocked) 0 else strafe
        val localUp = if (upBlocked) 0 else up
        val localTurn = if (turnBlocked) 0 else turn

        val movingHorizontally = localForward != 0 || localStrafe != 0
        val allowedTransientFast = fast && rlvaCanTempRun
        val allowedAlwaysRun = _alwaysRun.value && rlvaCanAlwaysRun
        transientRunActive = allowedTransientFast && movingHorizontally
        val fastRequested = allowedTransientFast || allowedAlwaysRun
        val runActive = fastRequested && movingHorizontally
        if (fastRequested) {
            if (localForward != 0) flags = flags or AgentControl.FAST_AT
            if (localStrafe != 0) flags = flags or AgentControl.FAST_LEFT
            if (effectiveFly && localUp != 0) flags = flags or AgentControl.FAST_UP
        }

        if (!fromAutoPilot) {
            val _ = primaryFireState.update(pressed = primaryFire, mouselook = mouselook)
        }

        controlFlags = flags
        if (!seated && !groundSitting && !turnBlocked) {
            bodyYaw = yaw
            val _ = headingTracker.update(yaw)
        }
        val clearPosture = effectiveFly || seated || groundSitting
        _locomotion.update { cur ->
            cur.copy(
                forward = localForward,
                strafe = localStrafe,
                up = localUp,
                turn = localTurn,
                isFlying = effectiveFly,
                isRunning = runActive,
                isSeated = seated,
                isGroundSitting = groundSitting,
                isFalling = if (clearPosture) false else cur.isFalling,
                isPreJumping = if (clearPosture) false else cur.isPreJumping,
                isJumping = if (clearPosture) false else cur.isJumping,
                isLanding = if (clearPosture) false else cur.isLanding,
                isSoftLanding = if (clearPosture) false else cur.isSoftLanding,
                isFlyingSlow = if (effectiveFly) cur.isFlyingSlow else false,
                isCrouching = if (clearPosture) false else cur.isCrouching,
                isCrouchWalking = if (clearPosture) false else cur.isCrouchWalking,
                isSwimming = if (seated || groundSitting) false else cur.isSwimming,
            )
        }
        // Publish isFlying last (see applyReconciledFlightStateLocked).
        _isFlying.value = effectiveFly
        flags
    }
    if (handledFireOnly) {
        if (fireOnlyChanged && _state.value == ConnectionState.CONNECTED) {
            sendAgentUpdate()
        }
        return
    }
    syncLslBridgeLocomotionState(
        isMovingIntentionally = !fromAutoPilot && (forward != 0 || strafe != 0 || up != 0),
        rlvaCanFly = rlvaCanFly,
    )
    if (_state.value == ConnectionState.CONNECTED) {
        syncSimulatorAlwaysRun()
        sendAgentUpdate()
        wakeAgentUpdateOnIdleToActive(wasActive = wasActive, isActive = hasActiveControlFlags(f) || primaryFireState.isHeld)
    }
}

internal fun ViewerSession.effectiveControlFlags(): Long {
    val now = monotonicClock()
    var effectiveFlags = controlFlags
    val standUpUntil = standUpLatchUntilMs
    val sitOnGroundUntil = sitOnGroundLatchUntilMs
    if (standUpUntil != 0L && now < standUpUntil) {
        effectiveFlags = effectiveFlags or AgentControl.STAND_UP
    } else if (sitOnGroundUntil != 0L && now < sitOnGroundUntil) {
        effectiveFlags = effectiveFlags or AgentControl.SIT_ON_GROUND
    }
    effectiveFlags = effectiveFlags or primaryFireState.consumeEffectiveFlags()
    if (_presenceConfig.value.status == PresenceStatus.AWAY) {
        effectiveFlags = effectiveFlags or AgentControl.AWAY
    }
    return effectiveFlags
}

internal fun ViewerSession.currentAgentCameraSnapshot(): AgentCameraSnapshot {
    val fallbackPos = _agentPosition.value ?: Vec3(128f, 128f, 30f)
    return agentUpdateCoordinator.resolveSnapshot(
        fallbackPosition = fallbackPos,
        bodyYaw = bodyYaw,
        lookAtPrivacy = _lookAtPrivacyPolicy.value,
    )
}

internal fun ViewerSession.buildAgentUpdate(
    identity: SessionIdentity,
    snapshot: AgentCameraSnapshot,
    flags: Long,
    state: Int = this@buildAgentUpdate.agentStateFlags,
): Outgoing = run {
    Messages.agentUpdate(
        agentId = identity.agentId,
        sessionId = identity.sessionId,
        cameraX = snapshot.center.x,
        cameraY = snapshot.center.y,
        cameraZ = snapshot.center.z,
        farMeters = _powerProfile.value.clampFarMeters(snapshot.farMeters),
        controlFlags = flags,
        bodyYaw = bodyYaw,
        headRotation = snapshot.headRotation,
        atAxis = snapshot.atAxis,
        leftAxis = snapshot.leftAxis,
        upAxis = snapshot.upAxis,
        state = state,
    )
}

internal fun ViewerSession.parseLlsdVec3(raw: Any?): FloatArray? {
    val list = raw as? List<*> ?: return null
    if (list.size < 3) return null
    val x = (list[0] as? Number)?.toFloat() ?: return null
    val y = (list[1] as? Number)?.toFloat() ?: return null
    val z = (list[2] as? Number)?.toFloat() ?: return null
    if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
    return floatArrayOf(x, y, z)
}

internal fun ViewerSession.buildChildAgentUpdate(
    identity: SessionIdentity,
    snapshot: AgentCameraSnapshot,
    child: Child,
    rootRegionHandle: Long = this@buildChildAgentUpdate.currentRootRegionHandle(),
    muted: Boolean = false,
): Outgoing = run {
    val translated = AgentUpdateCoordinator.translateCameraForRegion(
        snapshot = snapshot,
        rootRegionHandle = rootRegionHandle,
        targetRegionHandle = child.handle ?: 0L,
    )
    buildAgentUpdate(
        identity = identity,
        snapshot = if (muted) translated.copy(farMeters = 0f) else translated,
        flags = 0L,
    )
}

/** Transmit the active camera pose, draw distance, and movement flags to root and (when foreground) active child circuits. */
internal fun ViewerSession.sendAgentUpdate(includeChildrenWhenPaused: Boolean = false) {
    synchronized(agentUpdateSendLock) {
        if (tearingDown) return
        val identity = snapshotSessionIdentity() ?: return
        val root = circuit ?: return
        agentUpdateCoordinator.refreshEffectiveSnapshot(
            bodyYaw = bodyYaw,
            lookAtPrivacy = _lookAtPrivacyPolicy.value,
        )
        val snapshot = currentAgentCameraSnapshot()
        agentUpdateCoordinator.recordSent(snapshot)
        root.send(buildAgentUpdate(identity, snapshot, effectiveControlFlags()))
        buildOutgoingLookAtPacket(identity.agentId, identity.sessionId)?.let { root.send(it) }
        if ((!_agentPaused.value || includeChildrenWhenPaused) && children.isNotEmpty()) {
            val rootHandle = currentRootRegionHandle()
            val rebalance = rebalanceNeighborStorage(
                sendUpdates = false,
                refX = snapshot.center.x,
                refY = snapshot.center.y,
            )
            for (child in children.values) {
                val handle = child.handle?.takeIf { it != 0L }
                when {
                    handle == null || worldRegions.isStorageActive(handle) -> {
                        child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle, muted = false))
                    }

                    handle in rebalance.demotedHandles -> {
                        child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle, muted = true))
                    }

                    else -> Unit // Keep muted child circuit alive via pings without pushing camera draw-distance updates.
                }
            }
        }
    }
}

/** The simulator tells us where our avatar is through ordinary object updates; compose parent transforms when seated. */
internal fun ViewerSession.followOwnAvatar() {
    val selfId = agentIdBacking ?: return
    var shouldStartGroundSit = false
    var shouldStartGroundSitRlvaForced = false
    var standTpEffect: RlvaEffect.ForceTeleport? = null
    val me = synchronized(sitStateLock) {
        val now = monotonicClock()
        val req = pendingSitRequest
        if (req != null && now >= req.deadlineMs) {
            cancelPendingSit(stopWalkToSitAutoPilot = true)
        }
        val self = scene.findByFullId(selfId)
        val parented = self != null && self.parentId != 0L
        val groundSitAnim = AvatarAnimations.isGroundSitting(scene.avatarAppearance(selfId)?.animations.orEmpty())
        val simSeated = parented || groundSitAnim
        val simGroundSitting = !parented && groundSitAnim
        val pending = pendingSitTarget
        val objectSitTransition = if (pending == PendingSitTarget.OBJECT) pendingObjectSit else null
        val pendingExpectsSeated = pending == PendingSitTarget.OBJECT || pending == PendingSitTarget.GROUND
        val inRegionCrossingGrace = self == null && pendingExpectsSeated && now < pendingSitUntilMs
        val awaitingInitialObjectSit = pending == PendingSitTarget.OBJECT &&
            now < pendingSitUntilMs &&
            !parented &&
            (objectSitTransition == null || objectSitTransition.priorParentLocalId == 0L)
        if (self != null && !parented) {
            scene.worldTransform(self)?.first?.let { pos ->
                lastUnparentedPosition = pos
                lastUnparentedRegionHandle = currentRootRegionHandle()
            }
        }
        if (inRegionCrossingGrace) {
            // Keep seated state and sit camera intact while waiting for the destination
            // simulator to stream our avatar object during a region crossing grace window.
        } else if (pending != null) {
            val satisfied = when (pending) {
                PendingSitTarget.OBJECT -> isPendingObjectSitSatisfiedLocked(self, objectSitTransition)
                PendingSitTarget.GROUND -> simGroundSitting
                PendingSitTarget.STAND -> !simSeated
            }
            if (satisfied) {
                pendingSitTarget = null
                pendingSitUntilMs = 0L
                pendingObjectSit = null
                if (objectSitTransition != null && objectSitTransition.staged) {
                    _sitCamera.value = objectSitTransition.candidateSitCamera
                }
                if (!simSeated) {
                    setStandUpLatchUntilMs(0L)
                }
                if (!parented) {
                    _sitCamera.value = null
                }
                if (simGroundSitting) {
                    sitOnGroundLatchUntilMs = 0L
                }
                _isSeated.value = simSeated
                _isGroundSitting.value = simGroundSitting
            } else if (now >= pendingSitUntilMs) {
                val timedOutObjectSit = pending == PendingSitTarget.OBJECT && !wasObjectSeated && !parented
                pendingSitTarget = null
                pendingSitUntilMs = 0L
                pendingObjectSit = null
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
                setStandUpLatchUntilMs(0L)
                sitOnGroundLatchUntilMs = 0L
                if (!parented) {
                    _sitCamera.value = null
                } else if (objectSitTransition != null && objectSitTransition.staged) {
                    _sitCamera.value = objectSitTransition.previousSitCamera
                }
                if (timedOutObjectSit) {
                    rlva.clearStandOrigin()
                }
                _isSeated.value = simSeated
                _isGroundSitting.value = simGroundSitting
            } else if (
                pending == PendingSitTarget.OBJECT &&
                self != null &&
                !parented &&
                objectSitTransition != null &&
                objectSitTransition.priorParentLocalId != 0L
            ) {
                pendingSitTarget = null
                pendingSitUntilMs = 0L
                pendingObjectSit = null
                _sitCamera.value = null
                _isSeated.value = simSeated
                _isGroundSitting.value = simGroundSitting
            }
        } else {
            if (!simSeated && standUpLatchUntilMs != 0L) {
                setStandUpLatchUntilMs(0L)
            }
            if (sitOnGroundLatchUntilMs != 0L) {
                sitOnGroundLatchUntilMs = 0L
            }
            if (!parented) {
                if (_sitCamera.value != null) {
                    _sitCamera.value = null
                }
            } else {
                val activeSitCamera = _sitCamera.value
                if (activeSitCamera != null && !sitCameraMatchesParentLocked(activeSitCamera, self.parentId)) {
                    _sitCamera.value = null
                }
            }
            _isSeated.value = simSeated
            _isGroundSitting.value = simGroundSitting
        }
        if (parented) {
            if (!wasObjectSeated) {
                recordPreSitOriginLocked(self)
                wasObjectSeated = true
            }
        } else if (!inRegionCrossingGrace && !awaitingInitialObjectSit && wasObjectSeated) {
            wasObjectSeated = false
            standTpEffect = rlva.consumeStandTeleportEffect()
            if (standTpEffect != null) {
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
            }
        }
        if (
            pendingGroundSitAfterStand &&
            !simSeated &&
            regionHandoffCoordinator.inFlightDestination() == null
        ) {
            shouldStartGroundSitRlvaForced = pendingGroundSitAfterStandRlvaForced
            pendingGroundSitAfterStand = false
            pendingGroundSitAfterStandRlvaForced = false
            shouldStartGroundSit = true
        }
        self
    }
    if (standTpEffect != null) {
        dispatchRlvaEffects(listOf(standTpEffect))
    } else if (shouldStartGroundSit) {
        val canSitGround = shouldStartGroundSitRlvaForced || (rlva.canSit() && rlva.canSitGround())
        if (
            _state.value == ConnectionState.CONNECTED &&
            canSitGround &&
            !isAirborneForGroundSit()
        ) {
            beginGroundSitLatch(queuedForArrival = true)
        }
    }
    val worldPos = me?.let { scene.worldTransform(it)?.first }
    if (_isSeated.value) {
        if (_isFlying.value || (controlFlags and AgentControl.FLY) != 0L || _locomotion.value.isFlying) {
            clearFlightState(clearPending = true)
        }
    } else {
        reconcileFlightAndPostureOnAvatarUpdate(selfId = selfId, self = me, worldPos = worldPos)
    }
    val seated = _isSeated.value
    val groundSitting = _isGroundSitting.value
    if (worldPos != null) {
        val p = _agentPosition.value
        val x = worldPos.x
        val y = worldPos.y
        val z = worldPos.z
        if (p == null || kotlin.math.abs(p.x - x) >= 0.01f || kotlin.math.abs(p.y - y) >= 0.01f || kotlin.math.abs(p.z - z) >= 0.01f) {
            val nextPos = Vec3(x, y, z)
            _agentPosition.value = nextPos
            updateRegionBorderMonitor(nextPos)
        }
    }
    val nextSwimming = computeIsSwimming(
        agentZ = worldPos?.z ?: _agentPosition.value?.z,
        waterHeight = _region.value?.waterHeight,
        seated = seated,
        groundSitting = groundSitting,
    )
    _locomotion.update { cur ->
        reconcileLocomotionPosture(
            cur = cur,
            seated = seated,
            groundSitting = groundSitting,
            nextSwimming = nextSwimming,
        )
    }
    syncLslBridgeLocomotionState()
}
