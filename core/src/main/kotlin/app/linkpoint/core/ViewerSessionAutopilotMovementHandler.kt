package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID
import kotlin.math.sqrt

/** Continuously steer toward [targetId] in the current region until stopped or out of range. */
internal fun ViewerSession.startFollowAvatarImpl(targetId: UUID, targetName: String? = null, stopDistanceMeters: Float = 2.5f): Boolean {
    requireConnected()
    if (targetId == agentId) return false
    if (_isSeated.value) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Stand up before moving",
                typedReason = SessionNoticeReason.StandUpBeforeMoving,
            ),
        )
        return false
    }
    val coarseAv = _nearby.value.firstOrNull { it.id == targetId }
    if (resolveAvatarWorldPosition(targetId) == null) {
        _notices.tryEmit(ViewerNotice.Error("Resident is not nearby to follow", typedReason = SessionNoticeReason.ResidentNotNearbyToFollow))
        return false
    }
    val resolvedName = targetName?.takeIf { it.isNotBlank() && it != "—" }
        ?: names[targetId]
        ?: coarseAv?.name
        ?: "Resident"
    val wasActive = synchronized(autoPilotLock) {
        val previouslyActive = hasActiveAgentUpdateInput()
        lastAutoPilotEmittedYaw = Float.NaN
        previouslyActive
    }
    val dist = computeDistanceToAvatar(targetId) ?: 0f
    val admitted = stepAutoPilotAdmission(
        initialState = AutoPilotState.Following(
            targetId = targetId,
            targetName = resolvedName,
            distanceMeters = dist,
        ),
        initialStopDistance = stopDistanceMeters.coerceIn(1.0f, 10.0f),
    )
    if (!admitted) return false
    wakeAgentUpdateOnIdleToActive(wasActive = wasActive)
    system(SystemChatReason.FollowingResident(resolvedName))
    return true
}

/** Walk (or fly if altitude differs significantly) to local region coordinates ([x], [y], [z]). */
internal fun ViewerSession.startAutoPilotToImpl(
    x: Float,
    y: Float,
    z: Float? = null,
    label: String? = null,
    stopDistanceMeters: Float = 2.0f,
    announce: Boolean = true,
): Boolean {
    if (_state.value != ConnectionState.CONNECTED) return false
    if (_isSeated.value) {
        _notices.tryEmit(
            ViewerNotice.Error(
                text = "Stand up before moving",
                typedReason = SessionNoticeReason.StandUpBeforeMoving,
            ),
        )
        return false
    }
    val curPos = _agentPosition.value
    val myX = curPos?.x ?: 128f
    val myY = curPos?.y ?: 128f
    val myZ = curPos?.z ?: 30f
    val (regionSizeX, regionSizeY) = activeRegionBounds()
    val tx = x.coerceIn(0f, regionSizeX)
    val ty = y.coerceIn(0f, regionSizeY)
    val tz = z?.coerceIn(0f, 4096f)
    val dx = tx - myX
    val dy = ty - myY
    val dz = if (tz != null) tz - myZ else 0f
    val dist = kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
    val destLabel = label?.takeIf { it.isNotBlank() } ?: "(${tx.toInt()}, ${ty.toInt()})"
    val wasActive = synchronized(autoPilotLock) {
        val previouslyActive = hasActiveAgentUpdateInput()
        lastAutoPilotEmittedYaw = Float.NaN
        previouslyActive
    }
    val admitted = stepAutoPilotAdmission(
        initialState = AutoPilotState.WalkingTo(
            label = destLabel,
            targetX = tx,
            targetY = ty,
            targetZ = tz,
            distanceMeters = dist,
        ),
        initialStopDistance = stopDistanceMeters.coerceIn(0.8f, 10.0f),
    )
    if (!admitted) return false
    wakeAgentUpdateOnIdleToActive(wasActive = wasActive)
    if (announce && _autoPilot.value !is AutoPilotState.Idle) {
        system(SystemChatReason.AutoPilotWalkingTo(destLabel))
    }
    return true
}

/** Cancel any active Auto-Pilot walk-to or Follow-Avatar session and halt movement. */
internal fun ViewerSession.stopAutoPilotImpl(reason: String? = null) {
    val stopped = synchronized(sitStateLock) {
        synchronized(autoPilotLock) {
            if (pendingSitRequest?.awaitingAutoPilotArrival == true) {
                pendingSitRequest = null
            }
            if (_autoPilot.value is AutoPilotState.Idle) {
                resetAutoPilotTrackingLocked()
                return@synchronized false
            }
            resetAutoPilotTrackingLocked()
            lastAutoPilotEmittedYaw = Float.NaN
            applySessionBodyYaw(bodyYaw)
            _autoPilot.value = AutoPilotState.Idle
            if (_state.value == ConnectionState.CONNECTED) {
                setMovement(0, 0, 0, fly = _isFlying.value, fromAutoPilot = true)
            } else {
                controlFlags = preservedFlightAndMouselookFlags(preserveFlight = _isFlying.value)
                transientRunActive = false
            }
            true
        }
    }
    if (stopped && !reason.isNullOrBlank()) {
        systemRaw(reason)
    }
}

/**
 * Resolve [targetId]'s region-space world position by composing its [scene] parent chain
 * (`scene.worldTransform(sceneObj)?.first`), falling back to `_nearby` coarse radar
 * coordinates when the scene object or its parent chain is unavailable.
 */
internal fun ViewerSession.resolveAvatarWorldPosition(targetId: UUID): Vec3? {
    val sceneObj = scene.findByFullId(targetId)
    val scenePos = sceneObj?.let { scene.worldTransform(it)?.first }
    if (scenePos != null) return scenePos
    val coarseAv = _nearby.value.firstOrNull { it.id == targetId } ?: return null
    return Vec3(coarseAv.x.toFloat(), coarseAv.y.toFloat(), coarseAv.z.toFloat())
}

internal fun ViewerSession.computeDistanceToAvatar(targetId: UUID): Float? {
    val myPos = _agentPosition.value
    val mx = myPos?.x ?: 128f
    val my = myPos?.y ?: 128f
    val mz = myPos?.z ?: 30f
    val targetPos = resolveAvatarWorldPosition(targetId) ?: return null
    val dx = targetPos.x - mx
    val dy = targetPos.y - my
    val dz = targetPos.z - mz
    return kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
}

internal fun ViewerSession.stepAutoPilot(
    initialState: AutoPilotState? = null,
    initialStopDistance: Float? = null,
) {
    val _ = stepAutoPilotAdmission(initialState, initialStopDistance)
}

private fun ViewerSession.stepAutoPilotAdmission(
    initialState: AutoPilotState?,
    initialStopDistance: Float?,
): Boolean {
    var admitted = true
    var rejectedSeatedStart = false
    var systemReason: SystemChatReason? = null
    var sitToConfirm: Incoming.AvatarSitResponse? = null
    var sitToReRequest: SitReRequest? = null
    var emitUnableToSitNotice = false
    var blockedSitReach: ViewerSession.RlvaSitReach? = null
    synchronized(sitStateLock) {
        synchronized(autoPilotLock) {
            if (initialStopDistance != null) {
                autoPilotStopDistance = initialStopDistance
            }
            if (initialState != null) {
                resetAutoPilotTrackingLocked()
            }
            val ap = initialState ?: _autoPilot.value
            if (ap is AutoPilotState.Idle) {
                if (initialState != null) _autoPilot.value = AutoPilotState.Idle
                resetAutoPilotTrackingLocked()
                return@synchronized
            }
            if (_state.value != ConnectionState.CONNECTED) {
                if (initialState != null) admitted = false
                pendingSitRequest = null
                resetAutoPilotTrackingLocked()
                lastAutoPilotEmittedYaw = Float.NaN
                _autoPilot.value = AutoPilotState.Idle
                return@synchronized
            }
            if (_isSeated.value) {
                if (initialState != null) {
                    admitted = false
                    rejectedSeatedStart = true
                }
                stopAutoPilot()
                return@synchronized
            }
            val now = monotonicClock()
            val activeSitWalk = pendingSitRequest?.takeIf { it.awaitingAutoPilotArrival }
            if (activeSitWalk != null && now >= activeSitWalk.deadlineMs) {
                pendingSitRequest = null
                if (initialState != null) _autoPilot.value = initialState
                stopAutoPilot()
                return@synchronized
            }
            if (activeSitWalk != null && !activeSitWalk.rlvaForced) {
                val sitReach = queryRlvaSitReach(activeSitWalk.targetId)
                if (!sitReach.allowed) {
                    if (initialState != null) _autoPilot.value = initialState
                    pendingSitRequest = null
                    stopAutoPilot()
                    blockedSitReach = sitReach
                    return@synchronized
                }
            }
            val myPos = _agentPosition.value ?: run {
                if (initialState != null) _autoPilot.value = initialState
                return@synchronized
            }
            val mx = myPos.x
            val my = myPos.y
            val mz = myPos.z

            val tx: Float
            val ty: Float
            val tz: Float?
            when (ap) {
                is AutoPilotState.WalkingTo -> {
                    val sitResp = activeSitWalk?.response
                    if (sitResp != null) {
                        val liveTargetPos = resolveSitTargetWorldPosition(activeSitWalk.targetId, sitResp.sitPosition)
                        if (liveTargetPos == null) {
                            if (initialState != null) _autoPilot.value = initialState
                            stopAutoPilot()
                            systemReason = SystemChatReason.TargetNoLongerNearby(ap.label, isResident = false)
                            return@synchronized
                        }
                        val (regionSizeX, regionSizeY) = activeRegionBounds()
                        tx = liveTargetPos.x.coerceIn(0f, regionSizeX)
                        ty = liveTargetPos.y.coerceIn(0f, regionSizeY)
                        tz = liveTargetPos.z.coerceIn(0f, 4096f)
                    } else {
                        tx = ap.targetX
                        ty = ap.targetY
                        tz = ap.targetZ
                    }
                }

                is AutoPilotState.Following -> {
                    val targetPos = resolveAvatarWorldPosition(ap.targetId)
                    if (targetPos == null) {
                        if (initialState != null) _autoPilot.value = initialState
                        stopAutoPilot()
                        systemReason = SystemChatReason.TargetNoLongerNearby(ap.targetName, isResident = true)
                        return@synchronized
                    }
                    tx = targetPos.x
                    ty = targetPos.y
                    tz = targetPos.z
                }
            }

            val dx = tx - mx
            val dy = ty - my
            val hasTargetZ = tz != null
            val dz = if (tz != null) tz - mz else 0f
            val absDz = kotlin.math.abs(dz)
            val horizDist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val totalDist = if (hasTargetZ) {
                kotlin.math.sqrt((dx * dx + dy * dy + dz * dz).toDouble()).toFloat()
            } else {
                horizDist
            }
            val yaw = if (horizDist > 0.05f) kotlin.math.atan2(dy.toDouble(), dx.toDouble()).toFloat() else bodyYaw
            val rlvaCanFly = rlva.canFly()
            val wasFlying = rlvaCanFly && (_isFlying.value || (controlFlags and AgentControl.FLY) != 0L)
            val parcelAllowsFlyNow = _parcelAllowsFly.value
            val parcelFlightRestored = autoPilotLastParcelAllowsFly == false && parcelAllowsFlyNow
            autoPilotLastParcelAllowsFly = parcelAllowsFlyNow

            val trackedZ = tz ?: Float.NaN
            val targetShifted = hasTargetShifted(
                tx = tx,
                ty = ty,
                trackedZ = trackedZ,
                refX = autoPilotTrackedTargetX,
                refY = autoPilotTrackedTargetY,
                refZ = autoPilotTrackedTargetZ,
            )
            if (targetShifted) {
                autoPilotTrackedTargetX = tx
                autoPilotTrackedTargetY = ty
                autoPilotTrackedTargetZ = trackedZ
                autoPilotBestProgressDist = Float.POSITIVE_INFINITY
                autoPilotLastProgressAtMs = now
                autoPilotBestVerticalDist = Float.POSITIVE_INFINITY
                autoPilotLastVerticalProgressAtMs = 0L
            }

            val suppression = autoPilotFlightSuppression
            if (suppression != null) {
                val cooldownElapsed = now - suppression.suppressedAtMs >= AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS
                val shiftedFromSuppressedTarget = hasTargetShifted(
                    tx = tx,
                    ty = ty,
                    trackedZ = trackedZ,
                    refX = suppression.targetX,
                    refY = suppression.targetY,
                    refZ = suppression.targetZ,
                )
                if (parcelFlightRestored || (cooldownElapsed && (targetShifted || shiftedFromSuppressedTarget))) {
                    autoPilotFlightSuppression = null
                    autoPilotBestVerticalDist = Float.POSITIVE_INFINITY
                    autoPilotLastVerticalProgressAtMs = 0L
                }
            }

            val baseCanFly = autoPilotFlightSuppression == null && rlvaCanFly && (parcelAllowsFlyNow || wasFlying)

            if (hasTargetZ && baseCanFly && absDz > AUTOPILOT_ARRIVAL_Z_TOLERANCE) {
                if (autoPilotLastVerticalProgressAtMs == 0L ||
                    absDz <= autoPilotBestVerticalDist - AUTOPILOT_STALL_MIN_PROGRESS_METERS
                ) {
                    autoPilotBestVerticalDist = absDz
                    autoPilotLastVerticalProgressAtMs = now
                } else if (now - autoPilotLastVerticalProgressAtMs >= AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS) {
                    autoPilotFlightSuppression = AutoPilotFlightSuppression(
                        reason = AutoPilotFlightSuppressionReason.VERTICAL_STALL,
                        suppressedAtMs = now,
                        targetX = tx,
                        targetY = ty,
                        targetZ = trackedZ,
                    )
                }
            } else {
                autoPilotBestVerticalDist = Float.POSITIVE_INFINITY
                autoPilotLastVerticalProgressAtMs = 0L
            }

            val canFly = autoPilotFlightSuppression == null && rlvaCanFly && (parcelAllowsFlyNow || wasFlying)
            val verticalArrived = !canFly || !hasTargetZ || absDz <= AUTOPILOT_ARRIVAL_Z_TOLERANCE

            val nextAp: AutoPilotState =
                when (ap) {
                    is AutoPilotState.WalkingTo -> {
                        if (horizDist <= autoPilotStopDistance && verticalArrived) {
                            if (initialState != null) _autoPilot.value = initialState
                            val sitResp = activeSitWalk?.response
                            if (sitResp != null) {
                                if (activeSitWalk.requiresFreshSitRequest) {
                                    val parented = scene.findByFullId(agentId)?.let { it.parentId != 0L } == true
                                    if (parented || standUpLatchUntilMs != 0L) {
                                        setMovement(
                                            forward = 0,
                                            strafe = 0,
                                            up = 0,
                                            yaw = yaw,
                                            fly = canFly && wasFlying,
                                            fromAutoPilot = true,
                                        )
                                        emitAutoPilotYawIfChanged(yaw)
                                        _autoPilot.value = ap.copy(
                                            targetX = tx,
                                            targetY = ty,
                                            targetZ = tz,
                                            distanceMeters = totalDist,
                                        )
                                        return@synchronized
                                    }
                                    pendingSitRequest = null
                                    stopAutoPilot()
                                    if (activeSitWalk.reRequestCount >= MAX_SIT_AUTOPILOT_RE_REQUESTS) {
                                        emitUnableToSitNotice = true
                                    } else {
                                        sitToReRequest = SitReRequest(
                                            targetId = activeSitWalk.targetId,
                                            offset = activeSitWalk.offset,
                                            rlvaForced = activeSitWalk.rlvaForced,
                                            reRequestCount = activeSitWalk.reRequestCount + 1,
                                        )
                                    }
                                } else {
                                    pendingSitRequest = null
                                    stopAutoPilot()
                                    sitToConfirm = sitResp
                                }
                            } else {
                                stopAutoPilot()
                                systemReason = SystemChatReason.AutoPilotArrivedAt(ap.label)
                            }
                            return@synchronized
                        }
                        val progressDist = if (canFly && hasTargetZ) totalDist else horizDist
                        if (autoPilotLastProgressAtMs == 0L ||
                            progressDist <= autoPilotBestProgressDist - AUTOPILOT_STALL_MIN_PROGRESS_METERS
                        ) {
                            autoPilotBestProgressDist = progressDist
                            autoPilotLastProgressAtMs = now
                        } else if (now - autoPilotLastProgressAtMs >= AUTOPILOT_STALL_TIMEOUT_MS) {
                            if (initialState != null) _autoPilot.value = initialState
                            pendingSitRequest = null
                            stopAutoPilot()
                            systemReason = SystemChatReason.AutoPilotUnableToReach(ap.label)
                            return@synchronized
                        }
                        ap.copy(
                            targetX = tx,
                            targetY = ty,
                            targetZ = tz,
                            distanceMeters = totalDist,
                        )
                    }

                    is AutoPilotState.Following -> {
                        val latestName = names[ap.targetId] ?: ap.targetName
                        val updated = ap.copy(targetName = latestName, distanceMeters = totalDist)
                        if (horizDist <= autoPilotStopDistance && verticalArrived) {
                            // Within follow distance: face the target and pause walking until they move again.
                            // Apply movement before publishing AutoPilot state so StateFlow
                            // observers never read pre-step locomotion.
                            setMovement(
                                forward = 0,
                                strafe = 0,
                                up = 0,
                                yaw = yaw,
                                fly = canFly && wasFlying,
                                fromAutoPilot = true,
                            )
                            emitAutoPilotYawIfChanged(yaw)
                            _autoPilot.value = updated
                            return@synchronized
                        }
                        updated
                    }
                }

            val shouldFly = canFly && (wasFlying || (hasTargetZ && absDz > AUTOPILOT_ARRIVAL_Z_TOLERANCE))
            val up = when {
                shouldFly && dz > AUTOPILOT_VERTICAL_THRUST_Z -> 1
                shouldFly && dz < -AUTOPILOT_VERTICAL_THRUST_Z -> -1
                else -> 0
            }
            val forward = if (horizDist > autoPilotStopDistance) 1 else 0
            setMovement(
                forward = forward,
                strafe = 0,
                up = up,
                yaw = yaw,
                fly = shouldFly,
                fast = horizDist > 8.0f && rlva.canTempRun(),
                fromAutoPilot = true,
            )
            emitAutoPilotYawIfChanged(yaw)
            _autoPilot.value = nextAp
        }
    }
    sitToConfirm?.let { confirmSit(it) }
    sitToReRequest?.let { req ->
        requestSitInternal(
            targetId = req.targetId,
            offset = req.offset,
            rlvaForced = req.rlvaForced,
            reRequestCount = req.reRequestCount,
        )
    }
    if (emitUnableToSitNotice) {
        _notices.tryEmit(ViewerNotice.Error("Unable to sit on target object", typedReason = SessionNoticeReason.UnableToSitOnObject))
    }
    blockedSitReach?.let { emitRlvaSitReachNotice(it) }
    systemReason?.let { system(it) }
    if (rejectedSeatedStart) {
        _notices.tryEmit(ViewerNotice.Error("Stand up before moving", typedReason = SessionNoticeReason.StandUpBeforeMoving))
    }
    return admitted
}

internal fun ViewerSession.applySessionBodyYaw(yawRadians: Float) {
    val wrapped = CameraRig.wrapAngle(yawRadians)
    bodyYaw = wrapped
    val _ = headingTracker.update(wrapped, force = true)
    val _ = _forcedYawEvents.tryEmit(wrapped)
}

private fun ViewerSession.emitAutoPilotYawIfChanged(yawRadians: Float) {
    val wrapped = CameraRig.wrapAngle(yawRadians)
    val previous = lastAutoPilotEmittedYaw
    if (!previous.isFinite() || kotlin.math.abs(CameraRig.wrapAngle(wrapped - previous)) > AUTOPILOT_YAW_EMIT_THRESHOLD_RAD) {
        lastAutoPilotEmittedYaw = wrapped
        val _ = _forcedYawEvents.tryEmit(wrapped)
    }
}

private fun ViewerSession.hasTargetShifted(
    tx: Float,
    ty: Float,
    trackedZ: Float,
    refX: Float,
    refY: Float,
    refZ: Float,
): Boolean = !refX.isFinite() ||
    kotlin.math.abs(tx - refX) > 0.5f ||
    kotlin.math.abs(ty - refY) > 0.5f ||
    (trackedZ.isFinite() != refZ.isFinite()) ||
    (trackedZ.isFinite() && kotlin.math.abs(trackedZ - refZ) > 0.5f)

internal fun ViewerSession.shouldSuppressFlightOnForcedLandingLocked(ap: AutoPilotState): AutoPilotFlightSuppression? {
    val now = monotonicClock()
    return when (ap) {
        is AutoPilotState.Idle -> null

        is AutoPilotState.Following -> {
            val targetPos = resolveAvatarWorldPosition(ap.targetId)
            val targetX = targetPos?.x ?: autoPilotTrackedTargetX
            val targetY = targetPos?.y ?: autoPilotTrackedTargetY
            val targetZ = targetPos?.z ?: autoPilotTrackedTargetZ
            val myZ = _agentPosition.value?.z
            if (myZ != null && targetZ.isFinite() &&
                kotlin.math.abs(targetZ - myZ) <= AUTOPILOT_ARRIVAL_Z_TOLERANCE
            ) {
                null
            } else {
                AutoPilotFlightSuppression(
                    reason = AutoPilotFlightSuppressionReason.SIM_FORCED_LANDING,
                    suppressedAtMs = now,
                    targetX = targetX,
                    targetY = targetY,
                    targetZ = targetZ,
                )
            }
        }

        is AutoPilotState.WalkingTo -> AutoPilotFlightSuppression(
            reason = AutoPilotFlightSuppressionReason.SIM_FORCED_LANDING,
            suppressedAtMs = now,
            targetX = ap.targetX,
            targetY = ap.targetY,
            targetZ = ap.targetZ ?: Float.NaN,
        )
    }
}
