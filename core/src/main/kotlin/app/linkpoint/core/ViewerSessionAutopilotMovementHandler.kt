package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_ARRIVAL_Z_TOLERANCE
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_DIRECTIONAL_CONTROL_FLAGS_MASK
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_STALL_MIN_PROGRESS_METERS
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_STALL_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_VERTICAL_THRUST_Z
import app.linkpoint.core.ViewerSession.Companion.AUTOPILOT_YAW_EMIT_THRESHOLD_RAD
import app.linkpoint.core.ViewerSession.Companion.FLIGHT_EXIT_CONTROL_FLAGS_MASK
import app.linkpoint.core.ViewerSession.Companion.FLY_TRANSITION_GRACE_MS
import app.linkpoint.core.ViewerSession.Companion.LOOKAT_TARGET_EXPIRY_MS
import app.linkpoint.core.ViewerSession.Companion.MAX_SIT_AUTOPILOT_RE_REQUESTS
import app.linkpoint.core.ViewerSession.Companion.MAX_TRACKED_LOOKAT_TARGETS
import app.linkpoint.core.ViewerSession.TeleportProtocolStage
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import kotlin.math.sqrt

internal class ViewerSessionAutopilotMovementHandler(
    private val session: ViewerSession,
) {
    /** Continuously steer toward [targetId] in the current region until stopped or out of range. */
    fun startFollowAvatar(targetId: UUID, targetName: String? = null, stopDistanceMeters: Float = 2.5f): Boolean {
        with(session) {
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
            system("Following $resolvedName")
            return true
        }
    }

    /** Walk (or fly if altitude differs significantly) to local region coordinates ([x], [y], [z]). */
    fun startAutoPilotTo(
        x: Float,
        y: Float,
        z: Float? = null,
        label: String? = null,
        stopDistanceMeters: Float = 2.0f,
        announce: Boolean = true,
    ): Boolean {
        with(session) {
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
                system("Auto-Pilot walking to $destLabel")
            }
            return true
        }
    }

    /** Cancel any active Auto-Pilot walk-to or Follow-Avatar session and halt movement. */
    fun stopAutoPilot(reason: String? = null) {
        with(session) {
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
                        controlFlags = if (_isFlying.value) AgentControl.FLY else 0L
                        transientRunActive = false
                    }
                    true
                }
            }
            if (stopped && !reason.isNullOrBlank()) {
                system(reason)
            }
        }
    }

    /**
     * Resolve [targetId]'s region-space world position by composing its [scene] parent chain
     * (`scene.worldTransform(sceneObj)?.first`), falling back to `_nearby` coarse radar
     * coordinates when the scene object or its parent chain is unavailable.
     */
    fun resolveAvatarWorldPosition(targetId: UUID): Vec3? {
        with(session) {
            val sceneObj = scene.findByFullId(targetId)
            val scenePos = sceneObj?.let { scene.worldTransform(it)?.first }
            if (scenePos != null) return scenePos
            val coarseAv = _nearby.value.firstOrNull { it.id == targetId } ?: return null
            return Vec3(coarseAv.x.toFloat(), coarseAv.y.toFloat(), coarseAv.z.toFloat())
        }
    }

    fun computeDistanceToAvatar(targetId: UUID): Float? {
        with(session) {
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
    }

    fun stepAutoPilot(
        initialState: AutoPilotState? = null,
        initialStopDistance: Float? = null,
    ) {
        val _ = stepAutoPilotAdmission(initialState, initialStopDistance)
    }

    private fun stepAutoPilotAdmission(
        initialState: AutoPilotState?,
        initialStopDistance: Float?,
    ): Boolean {
        with(session) {
            var admitted = true
            var rejectedSeatedStart = false
            var systemMessage: String? = null
            var sitToConfirm: Incoming.AvatarSitResponse? = null
            var sitToReRequest: SitReRequest? = null
            var emitUnableToSitNotice = false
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
                                    systemMessage = "${ap.label} is no longer nearby"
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
                                systemMessage = "${ap.targetName} is no longer nearby"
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
                                        systemMessage = "Arrived at ${ap.label}"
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
                                    systemMessage = "Auto-Pilot stopped: unable to reach ${ap.label}"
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
            systemMessage?.let { system(it) }
            if (rejectedSeatedStart) {
                _notices.tryEmit(ViewerNotice.Error("Stand up before moving", typedReason = SessionNoticeReason.StandUpBeforeMoving))
            }
            return admitted
        }
    }

    /** Immediately aborts an in-flight connection or logout without waiting on simulator replies. */
    suspend fun cancelConnection(preserveReconnectState: Boolean = false) {
        with(session) {
            if (_state.value == ConnectionState.DISCONNECTED) {
                if (!preserveReconnectState) {
                    clearVoiceContinuity()
                    clearReconnectSnapshot()
                }
                return
            }
            logoutDone?.cancel()
            logoutDone = null
            teardown(preserveVoiceIntent = preserveReconnectState, preserveReconnectState = preserveReconnectState)
        }
    }

    suspend fun logout() {
        with(session) {
            lovense.onSafetyStop("Logout")
            releaseActiveTouchGrab()
            flushPendingObjectMetadata()
            if (_state.value == ConnectionState.DISCONNECTED) {
                clearVoiceContinuity()
                clearReconnectSnapshot()
                return
            }
            clearReconnectSnapshot()
            _state.value = ConnectionState.LOGGING_OUT
            val done = CompletableDeferred<Unit>().also { logoutDone = it }
            circuit?.send(Messages.logoutRequest(agentId, sessionId))
            withTimeoutOrNull(logoutTimeoutMs) { done.await() }
            if (logoutDone === done && _state.value == ConnectionState.LOGGING_OUT) {
                logoutDone = null
                circuit?.flushAcksNow()
                teardown(preserveVoiceIntent = false, preserveReconnectState = false)
            }
        }
    }

    suspend fun teardown(
        preserveVoiceIntent: Boolean = false,
        preserveReconnectState: Boolean = preserveVoiceIntent,
    ) {
        with(session) {
            val _ = teardownDepth.incrementAndGet()
            try {
                val wasEstablished = _state.value == ConnectionState.CONNECTED || _state.value == ConnectionState.RECONNECTING
                if (preserveReconnectState) {
                    val snapshotAgentId = agentIdBacking
                    if (wasEstablished && snapshotAgentId != null) {
                        val orderedGroups = synchronized(groupSessionOrder) {
                            groupSessionOrder.toList().takeLast(MAX_ACTIVE_GROUP_SESSIONS)
                        }
                        val liveImChat = _chat.value.filter { !it.isHistorical && it.kind == ChatKind.IM }
                        val liveGroupChat = LinkedHashMap<UUID, List<GroupChatEntry>>()
                        for ((gid, entries) in _groupChat.value) {
                            val live = entries.filterNot { it.isHistorical }
                            if (live.isNotEmpty()) {
                                liveGroupChat[gid] = live
                            }
                        }
                        val activeConferenceSessions = LinkedHashMap(_conferenceSessions.value)
                        val liveConferenceChat = LinkedHashMap<UUID, List<ConferenceChatEntry>>()
                        for ((cid, entries) in _conferenceChat.value) {
                            if (cid in activeConferenceSessions && entries.isNotEmpty()) {
                                liveConferenceChat[cid] = entries.toList()
                            }
                        }
                        val liveGroupNotices = _groupNotices.value.toList()
                        val unreadNoticeTotal = _unreadNoticeCount.value
                        val unreadGroupNotices = HashMap(_unreadGroupNoticeCounts.value)
                        val (groupCursors, imCursors, conferenceCursors) = synchronized(unreadCursorLock) {
                            Triple(
                                HashMap(groupChatReadCursorIds),
                                HashMap(imReadCursorIds),
                                HashMap(conferenceReadCursorIds),
                            )
                        }
                        val snapshot = ReconnectSessionSnapshot(
                            agentId = snapshotAgentId,
                            gridKey = currentGridKey,
                            groupSessionOrder = orderedGroups,
                            groupChat = liveGroupChat,
                            groupChatReadCursorIds = groupCursors,
                            unreadGroupCounts = HashMap(_unreadGroupCounts.value),
                            presenceStatus = _presenceConfig.value.status,
                            imChat = liveImChat,
                            imReadCursorIds = imCursors,
                            conferenceSessions = activeConferenceSessions,
                            conferenceChat = liveConferenceChat,
                            conferenceReadCursorIds = conferenceCursors,
                            groupNotices = liveGroupNotices,
                            unreadNoticeCount = unreadNoticeTotal,
                            unreadGroupNoticeCounts = unreadGroupNotices,
                        )
                        synchronized(reconnectSnapshotLock) {
                            reconnectSnapshot = snapshot
                            pendingGroupRejoinIds = emptyList()
                        }
                        _reconnectSnapshotActive.value = true
                    }
                } else {
                    clearReconnectSnapshot()
                }
                val pauseTimerJobToCancel = resetAgentPauseState(rescheduleIfBackgrounded = false)
                while (circuitTimeoutSignal.tryReceive().isSuccess) { /* drain stale signals */ }
                while (watchdogWake.tryReceive().isSuccess) { /* drain stale wakes */ }
                loginTimestampSecBacking = null
                lastSimTelemetryEmitAtMs = 0L
                _simTelemetry.value = SimTelemetry()
                stopInventoryCrawl()
                cancelVoiceRegionEntryJob()
                voice.onDisconnected(preserveIntent = preserveVoiceIntent)
                appearanceBakeCoordinator.onDisconnected()
                localOneShotAnimationCoordinator.reset()
                lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
                pendingOutgoingVoiceCall = null
                if (!preserveVoiceIntent) {
                    _activeVoiceChannelLabel.value = null
                    _activeMultiagentCall.value = null
                }
                teleportDeadlineJob?.cancel()
                cancelFullRegionAutoRetryState(clearPreservedRequest = true)
                val handoffJobToCancel = regionHandoffCoordinator.reset()
                teleportCancelled = false
                pauseSerial.set(0)
                resetEventQueueAndTeleportState()
                currentCircuitCode = 0
                lastRebindStartedAt = 0L
                val recoveryJobToCancel = synchronized(transportRecoveryJobLock) {
                    transportRecoveryJob.also { transportRecoveryJob = null }
                }
                recoveryJobToCancel?.cancel()
                transportRecoveryCoordinator.reset()
                // Capability URLs belong to the dead sim session; never let a later
                // login (or a still-running fetch) reuse them before fresh caps arrive.
                _capabilities.value = emptyMap()
                _capabilitiesSettled.value = false
                _accountMaturity.value = AccountMaturityState()
                resetInventoryRepository()
                inventoryFetchHandler.cancelPendingUdpFolderFetches()
                _gridCapabilityProfile.value = capabilitySeparator.clearActiveCapabilities()
                settingsAssets.clear()
                // Logout clears only transient online face and BoM bindings (and transient
                // session-only entries when no persistent studio store is attached), never deleting
                // persisted StudioLocalAssetStore files on disk.
                clearSessionLocalPreviewAssets()
                rlvaSharedEffectsChannel?.close()
                rlvaSharedEffectsChannel = null
                val drainedSessionJobs = drainSessionJobs()
                drainedSessionJobs.forEach { it.cancel() }
                cancelGroupNoticeDigestRefresh()
                cancelActiveCapsJob()
                val drainedCircuitJobs = drainCircuitJobs()
                drainedCircuitJobs.forEach { it.cancel() }
                movementDone?.cancel()
                movementDone = null
                releaseActiveTouchGrab()
                circuit?.close(sendCloseCircuit = true)
                circuit = null
                closeChildren()
                val currentJob = currentCoroutineContext()[Job]
                withContext(NonCancellable) {
                    val jobsToJoin = buildList {
                        pauseTimerJobToCancel?.let(::add)
                        handoffJobToCancel?.let(::add)
                        recoveryJobToCancel?.let(::add)
                        addAll(drainedSessionJobs)
                        addAll(drainedCircuitJobs)
                    }
                    for (job in jobsToJoin) {
                        if (job !== currentJob) {
                            job.join()
                        }
                    }
                    switchLock.withLock {
                        resetSessionState()
                    }
                }
                _nearby.value = emptyList()
                coarse = null
                radarPresenceTracker.reset()
                clearRecentPeople()
                clearTypingPeers()
                resetOutgoingTypingState()
                expireSessionBoundNotifications()
                clearRegionRestartState(resolutionSummary = "Session disconnected")
                _mapServerUrl.value = null
                webProfileCredentials = null
                webProfileCookie = null
                _hasProfileFeedSupport.value = false
                resetSharedSessionState(uploadCancelReason = null)
                hoverPreferencesJob?.cancel()
                hoverPreferencesJob = null
                synchronized(agentLanguageLock) {
                    agentLanguagePending = null
                    agentLanguageJob?.cancel()
                    agentLanguageJob = null
                }
                clearLocalHoverHeightOverride()
                _authoritativeSelfHoverHeight.value = null
                _isSeated.value = false
                _isGroundSitting.value = false
                _isFlying.value = false
                _alwaysRun.value = false
                _parcelAllowsFly.value = true
                _locomotion.value = AoLocomotionState()
                rlva.clearAll()
                _rlvaRestrictions.value = emptyList()
                _rlvaVisionSphere.value = RlvaVisionSphereState.INACTIVE
                lslBridge.onSessionDisconnected()
                _teleportSession.value = null
                _teleportHistory.value = TeleportHistoryState()
                synchronized(autoPilotLock) {
                    resetAutoPilotTrackingLocked()
                    localLocomotionHysteresis.reset()
                    _autoPilot.value = AutoPilotState.Idle
                    controlFlags = 0L
                    transientRunActive = false
                }
                activeRegionSizeX = RegionInfo.DEFAULT_SIZE_METERS
                activeRegionSizeY = RegionInfo.DEFAULT_SIZE_METERS
                lastSentAlwaysRun = false
                lastTeleportRequest = null
                agentUpdateCoordinator.clearCameraPose()
                clearLookAtTargets()
                _state.value = ConnectionState.DISCONNECTED
            } finally {
                val _ = teardownDepth.decrementAndGet()
            }
        }
    }

    fun resetEventQueueAndTeleportState() {
        with(session) {
            currentSeedCapability = ""
            seedCapabilityConsumed = false
            lastEventQueueOkAt = 0L
            eventQueueStartedAt = 0L
            eventQueueRecoveryAttempts = 0
            eventQueueRecoveryPending.set(false)
            lastEventQueueAck = null
            lastEventQueueUrl = ""
            lastEventQueueStatus = 0
            lastEventQueueError = ""
            eventQueuePollCount.set(0L)
            eventQueueTelemetry.reset()
            teleportAskedAt = 0L
            teleportRetriesLeft = 0
            awaitingRetryStart = false
            arrivedAt = 0L
            teleportProtocolStage = TeleportProtocolStage.IDLE
            lastTeleportProgressMessage = ""
        }
    }

    fun resetSharedSessionState(uploadCancelReason: String? = null) {
        with(session) {
            _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.EMPTY
            _agentPosition.value = null
            resetUnreadCounts()
            _payPrices.value = emptyMap()
            _paymentNotices.value = emptyList()
            names.clear()
            requestedNames.clear()
            resetObjectMetadataState()
            payPriceWaits.values.forEach { it.cancel() }
            payPriceWaits.clear()
            _groupChat.value = emptyMap()
            _activeGroupSessions.value = emptySet()
            synchronized(groupSessionRosterLock) {
                groupSessionRostersBacking.clear()
                _groupSessionRosters.value = emptyMap()
            }
            _conferenceSessions.value = emptyMap()
            _conferenceChat.value = emptyMap()
            _groupNotices.value = emptyList()
            groupNames.clear()
            _knownGroupNames.value = emptyMap()
            requestedGroupNames.clear()
            clearGroupSessionReadiness()
            synchronized(groupSessionOrder) { groupSessionOrder.clear() }
            _dialogs.value = emptyList()
            clearDialogHistoryAndMacros(fromDisconnect = false)
            _scriptPermissions.value = emptyList()
            _scriptDebugState.value = scriptDebugStore.clearAll()
            _regionDebugConsoleState.value = regionDebugConsoleStore.reset()
            overheadChatBuffer.clear()
            _experiencePermissions.value = emptyList()
            synchronized(experienceSummariesLock) {
                experienceSummaryCache.clear()
                experienceFetchInFlight.clear()
                _agentExperiences.value = AgentExperiencesState()
                _parcelExperiences.value = ParcelExperiencesState()
                _regionExperiences.value = RegionExperiencesState()
            }
            clearScriptControlState()
            clearFollowCamState()
            _cameraConstraintPlane.value = null
            avatarHealthCoordinator.clearSessionState()
            _activeGestures.value = emptyList()
            gestureFetchInFlight.clear()
            _gridSearch.value = GridSearchState()
            _parcelAllowedList.value = emptyList()
            _parcelBannedList.value = emptyList()
            _parcelObjectOwners.value = emptyList()
            requestedObjectProps.clear()
            synchronized(sitStateLock) {
                resetNavigationAndSitState(clearFlight = true, clearSeatedState = true)
                // Session reset is not a teleport arrival: a queued ground sit must not
                // survive into the next session.
                pendingGroundSitAfterStand = false
                pendingGroundSitAfterStandRlvaForced = false
            }
            _activeGroupId.value = null
            synchronized(groupProfilesLock) {
                groupProfilesBacking.clear()
                _groupProfiles.value = emptyMap()
            }
            synchronized(groupNoticeSummariesLock) {
                groupNoticeSummariesBacking.clear()
                _groupNoticeSummaries.value = emptyMap()
            }
            cancelGroupNoticeDigestRefresh()
            _groupNoticeDigestRefresh.value = GroupNoticeDigestRefreshState()
            _receivedGroupNotices.value = emptyList()
            synchronized(groupTitlesLock) {
                groupTitlesBacking.clear()
                _groupTitles.value = emptyMap()
            }
            activeTitleRequests.clear()
            resetGroupRosterCoalescingState()
            taskInventoriesBacking.clear()
            taskInventoryStatesBacking.clear()
            _taskInventories.value = emptyMap()
            _taskInventoryStates.value = emptyMap()
            synchronized(scriptRunningStatesLock) {
                scriptRunningStatesBacking.clear()
                _scriptRunningStates.value = emptyMap()
            }
            _estateCovenant.value = null
            _estateAccess.value = EstateAccessState()
            _estateSettings.value = EstateSettingsState()
            _telehubState.value = TelehubState()
            pathfindingHandler.reset()
            clearLandStatState()
            resetAppearanceEditingDirty()
            resetMapStateCoalescing()
            mapBlocksBacking.clear()
            _mapBlocks.value = emptyMap()
            _mapBlocksFetchedAtMs.value = 0L
            favoriteResolutionJob?.cancel()
            favoriteResolutionJob = null
            clearPendingNoCopyRezzes()
            cancelMapLandmarkResolutionJobs()
            cancelInFlightLandmarkFetches()
            cancelGestureFetchJobs()
            serverDmFetched.set(false)
            _marketplaceListings.value = MarketplaceListingsState()
            cancelAndClearServerDmHistory()
            clearLandmarkAssetCache()
            _resolvedFavoriteLandmarks.value = ResolvedFavoritesSnapshot()
            _mapBlocksLoading.value = false
            mapItemsBacking.clear()
            _mapItems.value = emptyMap()
            synchronized(resolvedLandmarksLock) {
                clearResolvedLandmarksLocked()
            }
            mapBlockScheduler.clear()
            mapItemLastRequestedMs.clear()
            landmarkResolutionInFlight.clear()
            _trackedFriendLocation.value = null
            clearFriendLocations()
            pendingMapNameTarget = null
            mapBlockRequestActiveUntilMs = 0L
            synchronized(mapSearchLock) {
                activeRegionSearch?.done?.cancel()
                activeRegionSearch = null
            }
            picksWaits.values.forEach { it.cancel() }
            picksWaits.clear()
            pickDetailWaits.values.forEach { it.cancel() }
            pickDetailWaits.clear()
            classifiedsWaits.values.forEach { it.cancel() }
            classifiedsWaits.clear()
            classifiedDetailWaits.values.forEach { it.cancel() }
            classifiedDetailWaits.clear()
            notesWaits.values.forEach { it.cancel() }
            notesWaits.clear()
            parcelInfoWaits.values.forEach { it.cancel() }
            parcelInfoWaits.clear()
            eventInfoWaits.values.forEach { it.cancel() }
            eventInfoWaits.clear()
            joinGroupWaits.values.forEach { it.cancel() }
            joinGroupWaits.clear()
            groupProfileWaits.values.forEach { it.cancel() }
            groupProfileWaits.clear()
            ejectGroupWaits.values.forEach { it.cancel() }
            ejectGroupWaits.clear()
            groupAdmin.clear()
            groupLandAccounting.clear()
            landHoldingsController.clear()
            pendingLinkRequests.values.forEach {
                it.deferred.completeExceptionally(
                    java.io.IOException("Session disconnected while awaiting inventory link reply"),
                )
            }
            pendingLinkRequests.clear()
            activeSearchQueryId = null
            clearMuteXfers()
            clearTaskInventoryXfers()
            clearTerrainXfers(uploadCancelReason ?: "Connection closed during terrain RAW transfer.")
            if (uploadCancelReason != null) {
                udpAssetUploader.cancelAll(uploadCancelReason)
                terrainRawXferManager.cancelAll(uploadCancelReason)
            } else {
                udpAssetUploader.cancelAll()
                terrainRawXferManager.cancelAll()
            }
            cancelAllUdpDownloads()
            clearOfferProvenance()
            muteListSyncedFromServer = false
            wornWearablesStore.reset()
            wearablesRequestSent.set(false)
            pendingLayerOrderMutations.clear()
            confirmedMissingInventoryItemIds.clear()
            regionTransitionReconcileJob.getAndSet(null)?.cancel()
            attachmentStateReconciler.clearAll()
            uiAppearanceSaveJob.getAndSet(null)?.cancel()
            appearanceSaveJob.getAndSet(null)?.cancel()
            legacyBakeTracker.clearAndTakeJob()?.cancel()
            _appearanceSaveActive.value = false
            _appearanceSyncState.value = AppearanceSyncState.Idle
            cachedTextureWaits.values.forEach { it.cancel() }
            cachedTextureWaits.clear()
            lastBakedTextures.clear()
            lastBakeCacheHashes.clear()
            cachedTextureSerial.set(1)
        }
    }

    /** Update outgoing LookAt privacy policy and immediately sync to the simulator when connected. */
    fun setLookAtPrivacyPolicy(policy: LookAtPrivacyPolicy) {
        with(session) {
            if (_lookAtPrivacyPolicy.value == policy) return
            _lookAtPrivacyPolicy.value = policy
            if (_state.value == ConnectionState.CONNECTED) {
                sendAgentUpdate()
            }
        }
    }

    /** Record incoming `ViewerEffect` `EffectLookAt` blocks with bounded storage and staleness eviction. */
    fun onViewerEffect(m: Incoming.ViewerEffect) {
        with(session) {
            val now = clock()
            var changed = false
            synchronized(lookAtTargetsLock) {
                if (pruneExpiredLookAtTargetsLocked(now)) {
                    changed = true
                }
                for (effect in m.effects) {
                    if (effect.type != app.linkpoint.core.net.ViewerEffectType.LOOK_AT) continue
                    val lookAt = effect.lookAt ?: continue
                    if (lookAt.lookAtType == app.linkpoint.core.net.LookAtTargetType.CLEAR ||
                        lookAt.lookAtType == app.linkpoint.core.net.LookAtTargetType.NONE
                    ) {
                        if (lookAtTargetsBySource.remove(lookAt.sourceId) != null) {
                            changed = true
                        }
                    } else {
                        lookAtTargetsBySource.remove(lookAt.sourceId)
                        lookAtTargetsBySource[lookAt.sourceId] = LookAtTargetState(
                            sourceId = lookAt.sourceId,
                            targetId = lookAt.targetId,
                            targetOffsetX = lookAt.targetOffsetX,
                            targetOffsetY = lookAt.targetOffsetY,
                            targetOffsetZ = lookAt.targetOffsetZ,
                            lookAtType = lookAt.lookAtType,
                            colorArgb = effect.colorArgb,
                            updatedAtMs = now,
                        )
                        while (lookAtTargetsBySource.size > MAX_TRACKED_LOOKAT_TARGETS) {
                            val oldestKey = lookAtTargetsBySource.keys.firstOrNull() ?: break
                            lookAtTargetsBySource.remove(oldestKey)
                        }
                        changed = true
                    }
                }
                if (changed) {
                    _lookAtTargets.value = lookAtTargetsBySource.values.toList()
                }
            }
        }
    }

    /** Remove expired incoming LookAt targets older than [LOOKAT_TARGET_EXPIRY_MS]. */
    fun pruneExpiredLookAtTargets(nowMs: Long = session.clock()) {
        with(session) {
            synchronized(lookAtTargetsLock) {
                if (pruneExpiredLookAtTargetsLocked(nowMs)) {
                    _lookAtTargets.value = lookAtTargetsBySource.values.toList()
                }
            }
        }
    }

    private fun pruneExpiredLookAtTargetsLocked(nowMs: Long): Boolean {
        with(session) {
            if (lookAtTargetsBySource.isEmpty()) return false
            val iter = lookAtTargetsBySource.entries.iterator()
            var removed = false
            while (iter.hasNext()) {
                val entry = iter.next()
                if (nowMs - entry.value.updatedAtMs > LOOKAT_TARGET_EXPIRY_MS) {
                    iter.remove()
                    removed = true
                }
            }
            return removed
        }
    }

    fun clearLookAtTargets() {
        with(session) {
            synchronized(lookAtTargetsLock) {
                if (lookAtTargetsBySource.isNotEmpty()) {
                    lookAtTargetsBySource.clear()
                }
                if (_lookAtTargets.value.isNotEmpty()) {
                    _lookAtTargets.value = emptyList()
                }
            }
        }
    }

    fun applySessionBodyYaw(yawRadians: Float) {
        with(session) {
            val wrapped = CameraRig.wrapAngle(yawRadians)
            bodyYaw = wrapped
            val _ = headingTracker.update(wrapped, force = true)
            val _ = _forcedYawEvents.tryEmit(wrapped)
        }
    }

    private fun emitAutoPilotYawIfChanged(yawRadians: Float) {
        with(session) {
            val wrapped = CameraRig.wrapAngle(yawRadians)
            val previous = lastAutoPilotEmittedYaw
            if (!previous.isFinite() || kotlin.math.abs(CameraRig.wrapAngle(wrapped - previous)) > AUTOPILOT_YAW_EMIT_THRESHOLD_RAD) {
                lastAutoPilotEmittedYaw = wrapped
                val _ = _forcedYawEvents.tryEmit(wrapped)
            }
        }
    }

    fun resolveLinksetRootLocalIdLocked(targetId: UUID): Long? {
        with(session) {
            val targetObj = scene.findByFullId(targetId) ?: return null
            return scene.linksetRoot(targetObj)?.localId
        }
    }

    fun resolveParentLinksetRootLocalIdLocked(parentLocalId: Long): Long {
        with(session) {
            if (parentLocalId == 0L) return 0L
            val parentObj = scene.get(parentLocalId) ?: return parentLocalId
            return scene.linksetRoot(parentObj)?.localId ?: parentLocalId
        }
    }

    private fun isPendingObjectSitSatisfiedLocked(
        self: SimObject?,
        transition: PendingObjectSitTransition?,
    ): Boolean {
        with(session) {
            if (self == null || self.parentId == 0L) return false
            if (transition == null) return true
            val currentParentRoot = resolveParentLinksetRootLocalIdLocked(self.parentId)
            val resolvedTargetRoot = transition.expectedLinksetRootLocalId ?: resolveLinksetRootLocalIdLocked(transition.targetId)
            if (resolvedTargetRoot != null && (self.parentId == resolvedTargetRoot || currentParentRoot == resolvedTargetRoot)) {
                return true
            }
            return self.parentId != transition.priorParentLocalId
        }
    }

    private fun sitCameraMatchesParentLocked(sitCamera: SitCameraConfig, parentLocalId: Long): Boolean {
        with(session) {
            val targetRootLocalId = resolveLinksetRootLocalIdLocked(sitCamera.targetId) ?: return true
            val parentRootLocalId = resolveParentLinksetRootLocalIdLocked(parentLocalId)
            return targetRootLocalId == parentRootLocalId
        }
    }

    fun setStandUpLatchUntilMs(deadlineMs: Long) {
        with(session) {
            standUpLatchUntilMs = deadlineMs
            _standUpLatchActive.value = deadlineMs != 0L
        }
    }

    /**
     * Push the latest renderer camera pose (lock-free, safe to invoke from the 60 FPS render
     * thread). Rate-limited and deduplicated by [AgentUpdateCoordinator] before transmitting.
     */
    fun updateCameraPose(eye: Vec3, center: Vec3, up: Vec3 = Vec3(0f, 0f, 1f)) {
        with(session) {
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
    }

    /** Update the active draw distance / far clip plane reported in outgoing `AgentUpdate` packets. */
    fun updateDrawDistance(meters: Float) {
        with(session) {
            if (agentUpdateCoordinator.updateDrawDistance(meters) && _state.value == ConnectionState.CONNECTED) {
                sendAgentUpdate()
            }
        }
    }

    /**
     * Explicitly enable or disable avatar flight, arming a short transition grace window so
     * in-flight `AvatarAnimation` packets do not prematurely flip the HUD toggle before the
     * simulator confirms the transition.
     */
    fun setFlying(enabled: Boolean) {
        with(session) {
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
            lslBridge.onFlightStateChanged(
                isFlying = enabled,
                isSeated = _isSeated.value,
                rlvaCanFly = rlva.canFly(),
                altitudeMeters = _agentPosition.value?.z,
            )
            if (_state.value == ConnectionState.CONNECTED) {
                syncSimulatorAlwaysRun()
                sendAgentUpdate()
            }
        }
    }

    /**
     * Zeroes all directional and turning movement inputs, clears transient sprint and held primary
     * fire state, and emits any pending button-up / `SetAlwaysRun` transitions while preserving
     * active flight (`AgentControl.FLY` and [isFlying]), persistent [alwaysRun], and
     * simulator-reconciled airborne/crouch posture so tab switches, app pauses, and view disposal
     * do not drop a flying or falling avatar or leave scripted controls stuck.
     */
    fun haltMovement() {
        with(session) {
            val connected = _state.value == ConnectionState.CONNECTED
            synchronized(autoPilotLock) {
                val flying = _isFlying.value
                val seated = _isSeated.value
                val groundSitting = _isGroundSitting.value
                val clearPosture = flying || seated || groundSitting
                val f = if (flying) AgentControl.FLY else 0L
                transientRunActive = false
                if (primaryFireHeld) {
                    val wasMouselook = primaryFireMouselook
                    primaryFireHeld = false
                    primaryFireMouselook = false
                    pendingFireUpFlags = if (connected) {
                        if (wasMouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
                    } else {
                        0L
                    }
                } else if (!connected) {
                    pendingFireUpFlags = 0L
                }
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
            if (connected) {
                syncSimulatorAlwaysRun()
                sendAgentUpdate()
            }
        }
    }

    fun handleCrossedRegion(
        ip: String,
        port: Int,
        seedCapability: String,
        initialPosition: FloatArray?,
        initialLookAt: FloatArray?,
        transport: RegionHandoffTransport,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) {
        with(session) {
            // Launch region crossing handoff on session scope rather than capsJob so cancelling the
            // source region's EventQueue (e.g. during a handover rebind) cannot abort enterSimulator().
            val decision = regionHandoffCoordinator.submit(
                scope = scope,
                target = RegionHandoffTarget(ip = ip, port = port, seedCapability = seedCapability),
            ) {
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
    }

    fun resetNavigationAndSitState(
        clearFlight: Boolean,
        clearSeatedState: Boolean,
    ) {
        with(session) {
            synchronized(autoPilotLock) {
                resetAutoPilotTrackingLocked()
                // A scene/region handoff must start fresh debounce history, even
                // when a crossing intentionally preserves the current fly flag.
                localLocomotionHysteresis.reset()
                if (_autoPilot.value !is AutoPilotState.Idle) {
                    _autoPilot.value = AutoPilotState.Idle
                }
                controlFlags = if (!clearFlight && _isFlying.value) AgentControl.FLY else 0L
                transientRunActive = false
                if (clearFlight) {
                    primaryFireHeld = false
                    primaryFireMouselook = false
                    pendingFireUpFlags = 0L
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
                clearFlightState(clearPending = true)
                clearReconciledPosture()
            }
        }
    }

    fun clearReconciledPosture() {
        with(session) {
            _locomotion.update { cur ->
                if (!cur.isFalling &&
                    !cur.isPreJumping &&
                    !cur.isJumping &&
                    !cur.isLanding &&
                    !cur.isSoftLanding &&
                    !cur.isFlyingSlow &&
                    !cur.isCrouching &&
                    !cur.isCrouchWalking &&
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
                        isSwimming = false,
                    )
                }
            }
        }
    }

    fun clearMovementAndSprintState() {
        with(session) {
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
    }

    fun clearFlightState(clearPending: Boolean = true) {
        with(session) {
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
            lslBridge.onFlightStateChanged(
                isFlying = false,
                isSeated = _isSeated.value,
                rlvaCanFly = rlva.canFly(),
                altitudeMeters = _agentPosition.value?.z,
            )
        }
    }

    private fun hasTargetShifted(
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

    private fun shouldSuppressFlightOnForcedLandingLocked(ap: AutoPilotState): AutoPilotFlightSuppression? {
        with(session) {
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
    }

    private fun applyReconciledFlightStateLocked(flying: Boolean): Boolean {
        with(session) {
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
    }

    fun computeIsSwimming(
        agentZ: Float?,
        waterHeight: Float?,
        seated: Boolean,
        groundSitting: Boolean,
    ): Boolean = with(session) {
        !seated && !groundSitting && agentZ != null && waterHeight != null && agentZ < waterHeight
    }

    fun refreshSwimmingState(agentZ: Float? = session._agentPosition.value?.z) {
        with(session) {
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
    }

    fun reconcileFlightState(
        simFlying: Boolean,
        onlyIfPendingExpired: Boolean,
        bypassPendingGrace: Boolean = false,
    ) {
        with(session) {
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
                lslBridge.onFlightStateChanged(
                    isFlying = _isFlying.value,
                    isSeated = _isSeated.value,
                    rlvaCanFly = rlva.canFly(),
                    altitudeMeters = _agentPosition.value?.z,
                )
            }
        }
    }

    private fun reconcileFlightAndPostureOnAvatarUpdate(
        selfId: UUID,
        self: SimObject?,
        worldPos: Vec3?,
    ) {
        with(session) {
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

            // When built-in posture animations are absent (custom HUD AO), keep local posture
            // reconciled with physics and control inputs during followOwnAvatar ticks.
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
    }

    private fun applyReconciledPosture(
        posture: AvatarAnimations.InferredPostureState,
        nextSwimming: Boolean,
    ) {
        with(session) {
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
    }

    fun reconcileOwnAvatarAnimations(animations: List<UUID>) {
        with(session) {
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
                _locomotion.update { cur ->
                    val effectiveSwimming = nextSwimming && !cur.isSeated && !cur.isGroundSitting &&
                        !_isSeated.value && !_isGroundSitting.value
                    if (cur.isSwimming == effectiveSwimming) cur else cur.copy(isSwimming = effectiveSwimming)
                }
                return
            }
            applyReconciledPosture(posture = posture, nextSwimming = nextSwimming)
        }
    }

    /**
     * Walk the avatar. [forward] and [strafe] are -1, 0 or 1 (strafe positive = left), [up] is 1 to
     * rise or -1 to descend when flying, [turn] is 1 to turn left or -1 to turn right, [yaw] is the
     * heading in radians (0 faces +X, east), [primaryFire] triggers edge-detected `LBUTTON` /
     * `ML_LBUTTON` down and up flags for scripted weapons and attachments, and [cameraHeadingOnly]
     * syncs passive camera heading (`bodyYaw` + `AgentUpdate`) without emitting turn/yaw control
     * flags or cancelling Auto-Pilot / pending sits.
     */
    fun setMovement(
        forward: Int,
        strafe: Int,
        up: Int = 0,
        yaw: Float = session.bodyYaw,
        fly: Boolean = false,
        fast: Boolean = false,
        turn: Int = 0,
        mouselook: Boolean = false,
        fromAutoPilot: Boolean = false,
        primaryFire: Boolean = false,
        cameraHeadingOnly: Boolean = false,
    ) {
        with(session) {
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
            val f = synchronized(autoPilotLock) {
                if (!fromAutoPilot && _autoPilot.value !is AutoPilotState.Idle && !hasDirectionalInput && !primaryFire) {
                    return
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
                if (mouselook) flags = flags or AgentControl.MOUSELOOK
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

                if (primaryFire) {
                    if (!primaryFireHeld) {
                        primaryFireHeld = true
                        primaryFireMouselook = mouselook
                    }
                    pendingFireUpFlags = 0L
                    flags = flags or (if (primaryFireMouselook) AgentControl.ML_LBUTTON_DOWN else AgentControl.LBUTTON_DOWN)
                } else if (primaryFireHeld) {
                    primaryFireHeld = false
                    pendingFireUpFlags = if (primaryFireMouselook) AgentControl.ML_LBUTTON_UP else AgentControl.LBUTTON_UP
                    primaryFireMouselook = false
                }

                controlFlags = flags
                if (!turnBlocked) {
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
            lslBridge.onFlightStateChanged(
                isFlying = _isFlying.value,
                isSeated = _isSeated.value,
                rlvaCanFly = rlvaCanFly,
                altitudeMeters = _agentPosition.value?.z,
            )
            if (!fromAutoPilot) {
                lslBridge.onIntentionalMovementChanged(
                    isMoving = forward != 0 || strafe != 0 || up != 0,
                    isSeated = _isSeated.value,
                )
            }
            if (_state.value == ConnectionState.CONNECTED) {
                syncSimulatorAlwaysRun()
                sendAgentUpdate()
                wakeAgentUpdateOnIdleToActive(wasActive = wasActive, isActive = hasActiveControlFlags(f))
            }
        }
    }

    fun effectiveControlFlags(): Long {
        with(session) {
            val now = monotonicClock()
            var effectiveFlags = controlFlags
            val standUpUntil = standUpLatchUntilMs
            val sitOnGroundUntil = sitOnGroundLatchUntilMs
            if (standUpUntil != 0L && now < standUpUntil) {
                effectiveFlags = effectiveFlags or AgentControl.STAND_UP
            } else if (sitOnGroundUntil != 0L && now < sitOnGroundUntil) {
                effectiveFlags = effectiveFlags or AgentControl.SIT_ON_GROUND
            }
            val fireUp = pendingFireUpFlags
            if (fireUp != 0L) {
                pendingFireUpFlags = 0L
                effectiveFlags = effectiveFlags or fireUp
            }
            if (_presenceConfig.value.status == PresenceStatus.AWAY) {
                effectiveFlags = effectiveFlags or AgentControl.AWAY
            }
            return effectiveFlags
        }
    }

    fun currentAgentCameraSnapshot(): AgentCameraSnapshot {
        with(session) {
            val fallbackPos = _agentPosition.value ?: Vec3(128f, 128f, 30f)
            return agentUpdateCoordinator.resolveSnapshot(
                fallbackPosition = fallbackPos,
                bodyYaw = bodyYaw,
                lookAtPrivacy = _lookAtPrivacyPolicy.value,
            )
        }
    }

    fun buildOutgoingLookAtPacket(
        agentId: UUID,
        sessionId: UUID,
    ): Outgoing? {
        with(session) {
            val fallbackPos = _agentPosition.value ?: Vec3(128f, 128f, 30f)
            val spec = agentUpdateCoordinator.resolveOutgoingLookAt(
                selfId = agentId,
                fallbackPosition = fallbackPos,
                bodyYaw = bodyYaw,
                regionHandle = currentRootRegionHandle(),
                lookAtPrivacy = _lookAtPrivacyPolicy.value,
                mouselook = (controlFlags and AgentControl.MOUSELOOK) != 0L,
            ) ?: return null
            return Messages.viewerEffectLookAt(
                agentId = agentId,
                sessionId = sessionId,
                effectId = lookAtEffectId,
                sourceId = spec.sourceId,
                targetId = spec.targetId,
                targetOffsetX = spec.targetOffsetX,
                targetOffsetY = spec.targetOffsetY,
                targetOffsetZ = spec.targetOffsetZ,
                lookAtType = spec.lookAtType,
            )
        }
    }

    fun buildAgentUpdate(
        identity: SessionIdentity,
        snapshot: AgentCameraSnapshot,
        flags: Long,
        state: Int = session.agentStateFlags,
    ): Outgoing = with(session) {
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

    fun parseLlsdVec3(raw: Any?): FloatArray? {
        with(session) {
            val list = raw as? List<*> ?: return null
            if (list.size < 3) return null
            val x = (list[0] as? Number)?.toFloat() ?: return null
            val y = (list[1] as? Number)?.toFloat() ?: return null
            val z = (list[2] as? Number)?.toFloat() ?: return null
            if (!x.isFinite() || !y.isFinite() || !z.isFinite()) return null
            return floatArrayOf(x, y, z)
        }
    }

    fun buildChildAgentUpdate(
        identity: SessionIdentity,
        snapshot: AgentCameraSnapshot,
        child: Child,
        rootRegionHandle: Long = session.currentRootRegionHandle(),
    ): Outgoing = with(session) {
        buildAgentUpdate(
            identity = identity,
            snapshot = AgentUpdateCoordinator.translateCameraForRegion(
                snapshot = snapshot,
                rootRegionHandle = rootRegionHandle,
                targetRegionHandle = child.handle ?: 0L,
            ),
            flags = 0L,
        )
    }

    /** Transmit the active camera pose, draw distance, and movement flags to root and (when foreground) active child circuits. */
    fun sendAgentUpdate(includeChildrenWhenPaused: Boolean = false) {
        with(session) {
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
                    for (child in children.values) {
                        child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle))
                    }
                }
            }
        }
    }

    /** The simulator tells us where our avatar is through ordinary object updates; compose parent transforms when seated. */
    fun followOwnAvatar() {
        with(session) {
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
            val clearPosture = seated || groundSitting
            if (worldPos != null) {
                val p = _agentPosition.value
                val x = worldPos.x
                val y = worldPos.y
                val z = worldPos.z
                if (p == null || kotlin.math.abs(p.x - x) >= 0.01f || kotlin.math.abs(p.y - y) >= 0.01f || kotlin.math.abs(p.z - z) >= 0.01f) {
                    _agentPosition.value = Vec3(x, y, z)
                    lslBridge.onAltitudeChanged(
                        altitudeMeters = z,
                        isFlying = _isFlying.value,
                        isSeated = seated,
                        rlvaCanFly = rlva.canFly(),
                    )
                }
            }
            val nextSwimming = computeIsSwimming(
                agentZ = worldPos?.z ?: _agentPosition.value?.z,
                waterHeight = _region.value?.waterHeight,
                seated = seated,
                groundSitting = groundSitting,
            )
            _locomotion.update { cur ->
                val nextFalling = if (clearPosture) false else cur.isFalling
                val nextPreJumping = if (clearPosture) false else cur.isPreJumping
                val nextJumping = if (clearPosture) false else cur.isJumping
                val nextLanding = if (clearPosture) false else cur.isLanding
                val nextSoftLanding = if (clearPosture) false else cur.isSoftLanding
                val nextFlyingSlow = if (clearPosture) false else cur.isFlyingSlow
                val nextCrouching = if (clearPosture) false else cur.isCrouching
                val nextCrouchWalking = if (clearPosture) false else cur.isCrouchWalking
                if (cur.isSeated == seated &&
                    cur.isGroundSitting == groundSitting &&
                    cur.isFalling == nextFalling &&
                    cur.isPreJumping == nextPreJumping &&
                    cur.isJumping == nextJumping &&
                    cur.isLanding == nextLanding &&
                    cur.isSoftLanding == nextSoftLanding &&
                    cur.isFlyingSlow == nextFlyingSlow &&
                    cur.isCrouching == nextCrouching &&
                    cur.isCrouchWalking == nextCrouchWalking &&
                    cur.isSwimming == nextSwimming
                ) {
                    cur
                } else {
                    cur.copy(
                        isSeated = seated,
                        isGroundSitting = groundSitting,
                        isFalling = nextFalling,
                        isPreJumping = nextPreJumping,
                        isJumping = nextJumping,
                        isLanding = nextLanding,
                        isSoftLanding = nextSoftLanding,
                        isFlyingSlow = nextFlyingSlow,
                        isCrouching = nextCrouching,
                        isCrouchWalking = nextCrouchWalking,
                        isSwimming = nextSwimming,
                    )
                }
            }
        }
    }
}
