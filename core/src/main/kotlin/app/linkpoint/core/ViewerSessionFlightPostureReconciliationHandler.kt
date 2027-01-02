package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.resolveLinksetRootLocalIdLocked(targetId: UUID): Long? {
    val targetObj = scene.findByFullId(targetId) ?: return null
    return scene.linksetRoot(targetObj)?.localId
}

internal fun ViewerSession.resolveParentLinksetRootLocalIdLocked(parentLocalId: Long): Long {
    if (parentLocalId == 0L) return 0L
    val parentObj = scene.get(parentLocalId) ?: return parentLocalId
    return scene.linksetRoot(parentObj)?.localId ?: parentLocalId
}

internal fun ViewerSession.isPendingObjectSitSatisfiedLocked(
    self: SimObject?,
    transition: PendingObjectSitTransition?,
): Boolean {
    if (self == null || self.parentId == 0L) return false
    if (transition == null) return true
    val currentParentRoot = resolveParentLinksetRootLocalIdLocked(self.parentId)
    val resolvedTargetRoot = transition.expectedLinksetRootLocalId ?: resolveLinksetRootLocalIdLocked(transition.targetId)
    if (resolvedTargetRoot != null && (self.parentId == resolvedTargetRoot || currentParentRoot == resolvedTargetRoot)) {
        return true
    }
    return self.parentId != transition.priorParentLocalId
}

internal fun ViewerSession.sitCameraMatchesParentLocked(sitCamera: SitCameraConfig, parentLocalId: Long): Boolean {
    val targetRootLocalId = resolveLinksetRootLocalIdLocked(sitCamera.targetId) ?: return true
    val parentRootLocalId = resolveParentLinksetRootLocalIdLocked(parentLocalId)
    return targetRootLocalId == parentRootLocalId
}

internal fun ViewerSession.setStandUpLatchUntilMs(deadlineMs: Long) {
    standUpLatchUntilMs = deadlineMs
    _standUpLatchActive.value = deadlineMs != 0L
}

/**
 * Push the latest renderer camera pose (lock-free, safe to invoke from the 60 FPS render
 * thread). Rate-limited and deduplicated by [AgentUpdateCoordinator] before transmitting.
 */
internal fun ViewerSession.updateCameraPoseImpl(eye: Vec3, center: Vec3, up: Vec3 = Vec3(0f, 0f, 1f)) {
    val wasPending = agentUpdateCoordinator.hasPendingCameraPose()
    val shouldSend =
        agentUpdateCoordinator.updateCameraPose(
            eye = eye,
            center = center,
            up = up,
            bodyYaw = bodyYaw,
            lookAtPrivacy = _lookAtPrivacyPolicy.value,
        )
    if (_state.value != ConnectionState.CONNECTED) return
    if (shouldSend) {
        sendAgentUpdate()
    } else if (!wasPending && agentUpdateCoordinator.hasPendingCameraPose()) {
        val _ = agentUpdateWake.trySend(Unit)
    }
}

/** Update the active draw distance / far clip plane reported in outgoing `AgentUpdate` packets. */
internal fun ViewerSession.updateDrawDistanceImpl(meters: Float) {
    if (agentUpdateCoordinator.updateDrawDistance(meters) && _state.value == ConnectionState.CONNECTED) {
        sendAgentUpdate()
    }
}

/**
 * Explicitly enable or disable avatar flight, arming a short transition grace window so
 * in-flight `AvatarAnimation` packets do not prematurely flip the HUD toggle before the
 * simulator confirms the transition.
 */
internal fun ViewerSession.setFlyingImpl(enabled: Boolean) {
    synchronized(sitStateLock) {
        if (_state.value != ConnectionState.CONNECTED) return
        if (enabled && _isSeated.value) {
            _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Stand up before flying",
                    typedReason = SessionNoticeReason.StandUpBeforeFlying,
                ),
            )
            return
        }
        if (enabled && !rlva.canFly()) {
            _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Flying is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaFlyingRestricted,
                ),
            )
            return
        }
        synchronized(autoPilotLock) {
            val cancelledAutoPilot = if (!enabled) {
                if (pendingSitRequest?.awaitingAutoPilotArrival == true) {
                    pendingSitRequest = null
                }
                if (_autoPilot.value !is AutoPilotState.Idle) {
                    resetAutoPilotTrackingLocked()
                    lastAutoPilotEmittedYaw = Float.NaN
                    applySessionBodyYaw(bodyYaw)
                    _autoPilot.value = AutoPilotState.Idle
                    transientRunActive = false
                    true
                } else {
                    false
                }
            } else {
                false
            }
            pendingFlyState = enabled
            pendingFlyUntilMs = monotonicClock() + FLY_TRANSITION_GRACE_MS
            controlFlags = when {
                enabled -> controlFlags or AgentControl.FLY
                cancelledAutoPilot -> controlFlags and (FLIGHT_EXIT_CONTROL_FLAGS_MASK or AUTOPILOT_DIRECTIONAL_CONTROL_FLAGS_MASK).inv()
                else -> controlFlags and FLIGHT_EXIT_CONTROL_FLAGS_MASK.inv()
            }
            _locomotion.update { cur ->
                cur.copy(
                    forward = if (cancelledAutoPilot) 0 else cur.forward,
                    strafe = if (cancelledAutoPilot) 0 else cur.strafe,
                    up = if (enabled) cur.up else 0,
                    turn = if (cancelledAutoPilot) 0 else cur.turn,
                    isRunning = if (cancelledAutoPilot) false else cur.isRunning,
                    isFlying = enabled,
                    isFlyingSlow = if (enabled) cur.isFlyingSlow else false,
                    isFalling = if (enabled) false else cur.isFalling,
                    isPreJumping = if (enabled) false else cur.isPreJumping,
                    isJumping = if (enabled) false else cur.isJumping,
                    isLanding = if (enabled) false else cur.isLanding,
                    isSoftLanding = if (enabled) false else cur.isSoftLanding,
                    isCrouching = if (enabled) false else cur.isCrouching,
                    isCrouchWalking = if (enabled) false else cur.isCrouchWalking,
                )
            }
            // Publish isFlying last (see applyReconciledFlightStateLocked).
            _isFlying.value = enabled
        }
    }
    syncLslBridgeLocomotionState()
    if (_state.value == ConnectionState.CONNECTED) {
        syncSimulatorAlwaysRun()
        sendAgentUpdate()
    }
}

internal fun ViewerSession.setAlwaysFlyAfterTeleportImpl(enabled: Boolean) {
    alwaysFlyAfterTeleport = enabled
    if (!enabled) {
        pendingFlyAfterTeleportArrival = false
    }
}

/**
 * Silently engage avatar flight on teleport arrival when [alwaysFlyAfterTeleport] is enabled,
 * respecting connection state, seated state, and RLVa `@fly=n` restrictions without emitting
 * user-facing error notices. Callers are responsible for transmitting the updated control flags
 * via [sendAgentUpdate] (which both `TeleportLocal` and `AgentMovementComplete` already do).
 */
internal fun ViewerSession.engageFlightOnTeleportArrivalIfAllowed() {
    var engaged = false
    synchronized(sitStateLock) {
        if (!alwaysFlyAfterTeleport) return
        if (_state.value != ConnectionState.CONNECTED) return
        if (_isSeated.value) return
        if (!rlva.canFly()) return
        synchronized(autoPilotLock) {
            pendingFlyState = true
            pendingFlyUntilMs = monotonicClock() + FLY_TRANSITION_GRACE_MS
            controlFlags = controlFlags or AgentControl.FLY
            _locomotion.update { cur ->
                cur.copy(
                    isFlying = true,
                    isFalling = false,
                    isPreJumping = false,
                    isJumping = false,
                    isLanding = false,
                    isSoftLanding = false,
                    isCrouching = false,
                    isCrouchWalking = false,
                )
            }
            // Publish isFlying last (see applyReconciledFlightStateLocked).
            _isFlying.value = true
            engaged = true
        }
    }
    if (engaged) {
        syncLslBridgeLocomotionState()
    }
}

/**
 * Zeroes directional/turning inputs, clears transient sprint and primary fire, and preserves
 * flight (`AgentControl.FLY`), mouselook (`AgentControl.MOUSELOOK`), [alwaysRun], and posture.
 */
internal fun ViewerSession.haltMovementImpl() {
    val connected = _state.value == ConnectionState.CONNECTED
    synchronized(autoPilotLock) {
        val flying = _isFlying.value
        val seated = _isSeated.value
        val groundSitting = _isGroundSitting.value
        val clearPosture = flying || seated || groundSitting
        val f = preservedFlightAndMouselookFlags(preserveFlight = flying)
        transientRunActive = false
        primaryFireState.release(emitUpPulse = connected)
        controlFlags = f
        _locomotion.update { cur ->
            cur.copy(
                forward = 0,
                strafe = 0,
                up = 0,
                turn = 0,
                isFlying = flying,
                isRunning = false,
                isSeated = seated,
                isGroundSitting = groundSitting,
                isFalling = if (clearPosture) false else cur.isFalling,
                isPreJumping = if (clearPosture) false else cur.isPreJumping,
                isJumping = if (clearPosture) false else cur.isJumping,
                isLanding = if (clearPosture) false else cur.isLanding,
                isSoftLanding = if (clearPosture) false else cur.isSoftLanding,
                isFlyingSlow = if (flying) cur.isFlyingSlow else false,
                isCrouching = if (clearPosture) false else cur.isCrouching,
                isCrouchWalking = if (clearPosture) false else cur.isCrouchWalking,
                isSwimming = if (seated || groundSitting) false else cur.isSwimming,
            )
        }
    }
    syncLslBridgeLocomotionState()
    if (connected) {
        syncSimulatorAlwaysRun()
        sendAgentUpdate()
    }
}

internal fun ViewerSession.handleCrossedRegion(
    ip: String,
    port: Int,
    seedCapability: String,
    initialPosition: FloatArray?,
    initialLookAt: FloatArray?,
    transport: RegionHandoffTransport,
    regionSizeX: Float? = null,
    regionSizeY: Float? = null,
) {
    // Launch region crossing handoff on session scope rather than capsJob so cancelling the
    // source region's EventQueue (e.g. during a handover rebind) cannot abort enterSimulator().
    val decision = regionHandoffCoordinator.submit(
        scope = scope,
        target = RegionHandoffTarget(ip = ip, port = port, seedCapability = seedCapability),
    ) { handoff ->
        try {
            enterSimulator(
                ip = ip,
                port = port,
                seedCapability = seedCapability,
                initialPosition = initialPosition,
                initialLookAt = initialLookAt,
                clearFlight = false,
                isRegionCrossing = true,
                restorePreviousOnCancel = true,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
            )
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Exception) {
            // Release the in-flight slot before emitting the failure notice so any immediate
            // retry CrossedRegion to the same destination is never suppressed.
            handoff.clearInFlight()
            _regionCrossingFailureCount.update { it + 1L }
            _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Crossing into the next region failed: ${ex.message}",
                    typedReason = SessionNoticeReason.RegionCrossingFailed(ex.message),
                ),
            )
            false
        }
    }
    if (decision is RegionHandoffDecision.Suppressed) {
        logSuppressedRegionHandoff(
            kind = RegionHandoffKind.CROSSED_REGION,
            transport = transport,
            reason = decision.reason,
            ip = ip,
            port = port,
        )
    }
}

internal fun ViewerSession.resetNavigationAndSitState(
    clearFlight: Boolean,
    clearSeatedState: Boolean,
) {
    synchronized(autoPilotLock) {
        resetAutoPilotTrackingLocked()
        // A scene/region handoff must start fresh debounce history, even
        // when a crossing intentionally preserves the current fly flag.
        localLocomotionHysteresis.reset()
        if (_autoPilot.value !is AutoPilotState.Idle) {
            _autoPilot.value = AutoPilotState.Idle
        }
        controlFlags = preservedFlightAndMouselookFlags(preserveFlight = !clearFlight && _isFlying.value, preserveMouselook = !clearFlight)
        if (!clearFlight && _isFlying.value) {
            pendingFlyState = true
            pendingFlyUntilMs = monotonicClock() + FLY_TRANSITION_GRACE_MS
        }
        transientRunActive = false
        if (clearFlight) {
            primaryFireState.clear()
        }
        _locomotion.update { cur ->
            if (cur.forward == 0 && cur.strafe == 0 && cur.up == 0 && cur.turn == 0 && !cur.isRunning) {
                cur
            } else {
                cur.copy(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    turn = 0,
                    isRunning = false,
                )
            }
        }
    }
    synchronized(sitStateLock) {
        pendingSitRequest = null
        // Queue the destination re-sit only for a still-unconfirmed ground sit
        // that was requested while this teleport/handoff was already in flight:
        // the user asked to sit at the destination, so do not silently drop it
        // when the handoff clears seated state (Publish #646 core flake). A
        // pending GROUND target alone does not prove that: sendTeleportRequest
        // clears pre-teleport sits, but TeleportLocal and scripted-teleport
        // arrivals bypass it, so an unconfirmed pre-teleport ground sit would
        // otherwise be resurrected at the destination and race the next
        // sitOnGround()/haltMovement() there (Publish #648 core failure).
        pendingGroundSitAfterStand =
            clearSeatedState &&
            pendingSitTarget == PendingSitTarget.GROUND &&
            groundSitRequestedDuringTeleport
        pendingGroundSitAfterStandRlvaForced = false
        groundSitRequestedDuringTeleport = false
        setStandUpLatchUntilMs(0L)
        sitOnGroundLatchUntilMs = 0L
        lastUnparentedPosition = null
        lastUnparentedRegionHandle = 0L
        if (!clearSeatedState && (_isSeated.value || _sitCamera.value != null)) {
            pendingSitUntilMs = monotonicClock() + sitTransitionGraceMs
            pendingSitTarget = if (_isGroundSitting.value && _sitCamera.value == null) {
                PendingSitTarget.GROUND
            } else {
                PendingSitTarget.OBJECT
            }
            pendingObjectSit = null
        } else {
            pendingSitTarget = null
            pendingSitUntilMs = 0L
            pendingObjectSit = null
            if (clearSeatedState) {
                wasObjectSeated = false
                rlva.clearStandOrigin()
                _sitCamera.value = null
                _isSeated.value = false
                _isGroundSitting.value = false
                if (_locomotion.value.isSeated || _locomotion.value.isGroundSitting) {
                    _locomotion.update { it.copy(isSeated = false, isGroundSitting = false) }
                }
            }
        }
    }
    if (clearFlight) {
        clearFlightState(clearPending = true, notifyLslBridge = false)
        clearReconciledPosture()
    }
    if (clearFlight || clearSeatedState) {
        syncLslBridgeLocomotionState()
    }
}

internal fun ViewerSession.clearReconciledPosture() {
    _locomotion.update { cur ->
        if (!cur.isFalling &&
            !cur.isPreJumping &&
            !cur.isJumping &&
            !cur.isLanding &&
            !cur.isSoftLanding &&
            !cur.isFlyingSlow &&
            !cur.isCrouching &&
            !cur.isCrouchWalking &&
            !cur.isTyping &&
            !cur.isSwimming
        ) {
            cur
        } else {
            cur.copy(
                isFalling = false,
                isPreJumping = false,
                isJumping = false,
                isLanding = false,
                isSoftLanding = false,
                isFlyingSlow = false,
                isCrouching = false,
                isCrouchWalking = false,
                isTyping = false,
                isSwimming = false,
            )
        }
    }
}

internal fun ViewerSession.clearMovementAndSprintState() {
    synchronized(autoPilotLock) {
        controlFlags = controlFlags and (
            AgentControl.AT_POS or
                AgentControl.AT_NEG or
                AgentControl.LEFT_POS or
                AgentControl.LEFT_NEG or
                AgentControl.UP_POS or
                AgentControl.UP_NEG or
                AgentControl.TURN_LEFT or
                AgentControl.TURN_RIGHT or
                AgentControl.YAW_POS or
                AgentControl.YAW_NEG or
                AgentControl.FAST_AT or
                AgentControl.FAST_LEFT or
                AgentControl.FAST_UP
            ).inv()
        transientRunActive = false
        _locomotion.update { cur ->
            if (cur.forward == 0 && cur.strafe == 0 && cur.up == 0 && cur.turn == 0 && !cur.isRunning) {
                cur
            } else {
                cur.copy(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    turn = 0,
                    isRunning = false,
                )
            }
        }
    }
}

internal fun ViewerSession.clearFlightState(
    clearPending: Boolean = true,
    notifyLslBridge: Boolean = true,
) {
    synchronized(autoPilotLock) {
        if (clearPending) {
            pendingFlyState = null
            pendingFlyUntilMs = 0L
        }
        controlFlags = controlFlags and FLIGHT_EXIT_CONTROL_FLAGS_MASK.inv()
        val seated = _isSeated.value
        _locomotion.update { cur ->
            if (!cur.isFlying && !cur.isFlyingSlow && cur.up == 0 && cur.isSeated == seated) {
                cur
            } else {
                cur.copy(isFlying = false, up = 0, isFlyingSlow = false, isSeated = seated)
            }
        }
        // Publish isFlying last (see applyReconciledFlightStateLocked).
        _isFlying.value = false
    }
    if (notifyLslBridge) {
        syncLslBridgeLocomotionState()
    }
}

internal fun ViewerSession.applyReconciledFlightStateLocked(flying: Boolean): Boolean {
    val flagSet = (controlFlags and AgentControl.FLY) != 0L
    if (_isFlying.value == flying && _locomotion.value.isFlying == flying && flagSet == flying) return false
    if (!flying) {
        val ap = _autoPilot.value
        if (ap !is AutoPilotState.Idle) {
            if (!_parcelAllowsFly.value) {
                autoPilotLastParcelAllowsFly = false
            }
            shouldSuppressFlightOnForcedLandingLocked(ap)?.let { suppression ->
                autoPilotFlightSuppression = suppression
            }
        }
    }
    controlFlags = if (flying) {
        controlFlags or AgentControl.FLY
    } else {
        controlFlags and FLIGHT_EXIT_CONTROL_FLAGS_MASK.inv()
    }
    _locomotion.update { cur ->
        cur.copy(
            isFlying = flying,
            up = if (flying) cur.up else 0,
            isFlyingSlow = if (flying) cur.isFlyingSlow else false,
            isFalling = if (flying) false else cur.isFalling,
            isPreJumping = if (flying) false else cur.isPreJumping,
            isJumping = if (flying) false else cur.isJumping,
            isLanding = if (flying) false else cur.isLanding,
            isSoftLanding = if (flying) false else cur.isSoftLanding,
            isCrouching = if (flying) false else cur.isCrouching,
            isCrouchWalking = if (flying) false else cur.isCrouchWalking,
        )
    }
    // Publish isFlying last: observers awaiting it must already see the
    // matching locomotion snapshot.
    _isFlying.value = flying
    return true
}

internal fun ViewerSession.computeIsSwimming(
    agentZ: Float?,
    waterHeight: Float?,
    seated: Boolean,
    groundSitting: Boolean,
): Boolean = run {
    !seated && !groundSitting && agentZ != null && waterHeight != null && agentZ < waterHeight
}

internal fun ViewerSession.refreshSwimmingState(agentZ: Float? = this@refreshSwimmingState._agentPosition.value?.z) {
    // Recompute inside the update: a ground sit landing between a
    // precomputed value and its apply must not resurrect isSwimming.
    _locomotion.update { cur ->
        val nextSwimming = computeIsSwimming(
            agentZ = agentZ,
            waterHeight = _region.value?.waterHeight,
            seated = cur.isSeated || _isSeated.value,
            groundSitting = cur.isGroundSitting || _isGroundSitting.value,
        )
        if (cur.isSwimming == nextSwimming) cur else cur.copy(isSwimming = nextSwimming)
    }
}

internal fun ViewerSession.reconcileFlightState(
    simFlying: Boolean,
    onlyIfPendingExpired: Boolean,
    bypassPendingGrace: Boolean = false,
) {
    val changed = synchronized(autoPilotLock) {
        val now = monotonicClock()
        val pending = pendingFlyState
        if (pending != null) {
            if (bypassPendingGrace) {
                pendingFlyState = null
                pendingFlyUntilMs = 0L
                applyReconciledFlightStateLocked(simFlying)
            } else if (onlyIfPendingExpired) {
                if (now >= pendingFlyUntilMs) {
                    pendingFlyState = null
                    pendingFlyUntilMs = 0L
                    applyReconciledFlightStateLocked(simFlying)
                } else {
                    false
                }
            } else if (simFlying == pending || now >= pendingFlyUntilMs) {
                pendingFlyState = null
                pendingFlyUntilMs = 0L
                applyReconciledFlightStateLocked(simFlying)
            } else {
                false
            }
        } else if (!onlyIfPendingExpired) {
            applyReconciledFlightStateLocked(simFlying)
        } else {
            false
        }
    }
    if (changed) {
        syncLslBridgeLocomotionState()
    }
}

internal fun ViewerSession.reconcileFlightAndPostureOnAvatarUpdate(
    selfId: UUID,
    self: SimObject?,
    worldPos: Vec3?,
) {
    val cachedAnimations = scene.avatarAppearance(selfId)?.animations.orEmpty()
    val now = monotonicClock()
    val resolution = synchronized(autoPilotLock) {
        val pending = pendingFlyState
        val pendingExpired = pending != null && now >= pendingFlyUntilMs
        PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = cachedAnimations,
            collisionPlane = self?.collisionPlane,
            avatarWorldPos = worldPos,
            velocity = self?.velocity ?: Vec3.ZERO,
            acceleration = self?.acceleration ?: Vec3.ZERO,
            parentId = self?.parentId ?: 0L,
            parcelAllowsFly = _parcelAllowsFly.value,
            currentlyFlying = _isFlying.value,
            pendingFlyState = pending,
            pendingFlyExpired = pendingExpired,
            nowMs = now,
            hysteresis = localLocomotionHysteresis,
        )
    }
    if (resolution != null) {
        if (resolution.fromBuiltInAnimation) {
            // Built-in animations on followOwnAvatar only expire pending flight
            // (live animation updates are already reconciled in reconcileOwnAvatarAnimations).
            if (pendingFlyState != null) {
                reconcileFlightState(resolution.simFlying, onlyIfPendingExpired = true)
            }
        } else {
            reconcileFlightState(
                simFlying = resolution.simFlying,
                onlyIfPendingExpired = false,
                bypassPendingGrace = resolution.bypassPendingGrace,
            )
        }
    }

    // When built-in locomotion posture animations are absent (custom HUD AO, including
    // while typing), keep local posture reconciled with physics and control inputs.
    if (self != null && AvatarAnimations.inferPostureState(cachedAnimations) == null) {
        val customTypingAnimId = synchronized(outgoingTypingLock) { activeTypingAnimationId }
            ?.takeIf { it != AvatarAnimations.TYPE_ANIM_ID }
            ?: typingAnimationOverrideProvider?.invoke()?.takeIf { it != AvatarAnimations.TYPE_ANIM_ID }
        val locoSnapshot = _locomotion.value
        val posture = synchronized(autoPilotLock) {
            PhysicsLocomotionResolver.resolveLocalPosture(
                activeAnimations = cachedAnimations,
                customTypingAnimationId = customTypingAnimId,
                collisionPlane = self.collisionPlane,
                avatarWorldPos = worldPos,
                velocity = self.velocity,
                acceleration = self.acceleration,
                parentId = self.parentId,
                isFlying = _isFlying.value,
                isSeated = _isSeated.value,
                isGroundSitting = _isGroundSitting.value,
                forwardInput = locoSnapshot.forward,
                strafeInput = locoSnapshot.strafe,
                upInput = locoSnapshot.up,
                nowMs = now,
                hysteresis = localLocomotionHysteresis,
            )
        }
        if (posture != null) {
            applyReconciledPosture(
                posture = posture,
                nextSwimming = computeIsSwimming(
                    agentZ = worldPos?.z ?: _agentPosition.value?.z,
                    waterHeight = _region.value?.waterHeight,
                    seated = _isSeated.value,
                    groundSitting = _isGroundSitting.value,
                ),
            )
        }
    }
}

private fun ViewerSession.applyReconciledPosture(
    posture: AvatarAnimations.InferredPostureState,
    nextSwimming: Boolean,
) {
    val suppressPosture = _isFlying.value || _isSeated.value || _isGroundSitting.value
    val nextFalling = !suppressPosture && posture.isFalling
    val nextPreJumping = !suppressPosture && posture.isPreJumping
    val nextJumping = !suppressPosture && posture.isJumping
    val nextLanding = !suppressPosture && posture.isLanding
    val nextSoftLanding = !suppressPosture && posture.isSoftLanding
    val nextFlyingSlow = _isFlying.value && posture.isFlyingSlow
    val nextCrouching = !suppressPosture && posture.isCrouching
    val nextCrouchWalking = !suppressPosture && posture.isCrouchWalking
    val nextTyping = posture.isTyping
    _locomotion.update { cur ->
        val effectiveSwimming = nextSwimming && !cur.isSeated && !cur.isGroundSitting &&
            !_isSeated.value && !_isGroundSitting.value
        if (cur.isFalling == nextFalling &&
            cur.isPreJumping == nextPreJumping &&
            cur.isJumping == nextJumping &&
            cur.isLanding == nextLanding &&
            cur.isSoftLanding == nextSoftLanding &&
            cur.isFlyingSlow == nextFlyingSlow &&
            cur.isCrouching == nextCrouching &&
            cur.isCrouchWalking == nextCrouchWalking &&
            cur.isTyping == nextTyping &&
            cur.isSwimming == effectiveSwimming
        ) {
            cur
        } else {
            cur.copy(
                isFalling = nextFalling,
                isPreJumping = nextPreJumping,
                isJumping = nextJumping,
                isLanding = nextLanding,
                isSoftLanding = nextSoftLanding,
                isFlyingSlow = nextFlyingSlow,
                isCrouching = nextCrouching,
                isCrouchWalking = nextCrouchWalking,
                isTyping = nextTyping,
                isSwimming = effectiveSwimming,
            )
        }
    }
}

internal fun ViewerSession.reconcileOwnAvatarAnimations(animations: List<UUID>) {
    val self = agentIdBacking?.let { scene.findByFullId(it) }
    val worldPos = self?.let { scene.worldTransform(it)?.first }
    val now = monotonicClock()
    val flightResolution = synchronized(autoPilotLock) {
        val pending = pendingFlyState
        val pendingExpired = pending != null && now >= pendingFlyUntilMs
        PhysicsLocomotionResolver.resolveLocalFlight(
            activeAnimations = animations,
            collisionPlane = self?.collisionPlane,
            avatarWorldPos = worldPos,
            velocity = self?.velocity ?: Vec3.ZERO,
            acceleration = self?.acceleration ?: Vec3.ZERO,
            parentId = self?.parentId ?: 0L,
            parcelAllowsFly = _parcelAllowsFly.value,
            currentlyFlying = _isFlying.value,
            pendingFlyState = pending,
            pendingFlyExpired = pendingExpired,
            nowMs = now,
            hysteresis = localLocomotionHysteresis,
        )
    }
    if (flightResolution != null) {
        reconcileFlightState(
            simFlying = flightResolution.simFlying,
            onlyIfPendingExpired = false,
            bypassPendingGrace = flightResolution.bypassPendingGrace,
        )
    }

    val nextSwimming = computeIsSwimming(
        agentZ = worldPos?.z ?: _agentPosition.value?.z,
        waterHeight = _region.value?.waterHeight,
        seated = _isSeated.value,
        groundSitting = _isGroundSitting.value,
    )
    val customTypingAnimId = synchronized(outgoingTypingLock) { activeTypingAnimationId }
        ?.takeIf { it != AvatarAnimations.TYPE_ANIM_ID }
        ?: typingAnimationOverrideProvider?.invoke()?.takeIf { it != AvatarAnimations.TYPE_ANIM_ID }
    val locoSnapshot = _locomotion.value
    val posture = synchronized(autoPilotLock) {
        PhysicsLocomotionResolver.resolveLocalPosture(
            activeAnimations = animations,
            customTypingAnimationId = customTypingAnimId,
            collisionPlane = self?.collisionPlane,
            avatarWorldPos = worldPos,
            velocity = self?.velocity ?: Vec3.ZERO,
            acceleration = self?.acceleration ?: Vec3.ZERO,
            parentId = self?.parentId ?: 0L,
            isFlying = _isFlying.value,
            isSeated = _isSeated.value,
            isGroundSitting = _isGroundSitting.value,
            forwardInput = locoSnapshot.forward,
            strafeInput = locoSnapshot.strafe,
            upInput = locoSnapshot.up,
            nowMs = now,
            hysteresis = localLocomotionHysteresis,
        )
    }
    if (posture == null) {
        val typingActive = AvatarAnimations.isTypingActive(animations, customTypingAnimId)
        _locomotion.update { cur ->
            val effectiveSwimming = nextSwimming && !cur.isSeated && !cur.isGroundSitting &&
                !_isSeated.value && !_isGroundSitting.value
            val nextTyping = typingActive
            if (cur.isSwimming == effectiveSwimming && cur.isTyping == nextTyping) {
                cur
            } else {
                cur.copy(isSwimming = effectiveSwimming, isTyping = nextTyping)
            }
        }
        return
    }
    applyReconciledPosture(posture = posture, nextSwimming = nextSwimming)
}
