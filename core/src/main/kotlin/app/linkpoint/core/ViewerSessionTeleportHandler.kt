package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal fun ViewerSession.sendTeleportRequest(msg: Outgoing) {
    if (isBlockedByGuestHandoff(GuestHandoffBlockedAction.TELEPORT)) return
    if (teleportCancelled && _teleportSession.value == null) return
    // A ground sit requested before this teleport does not carry across it: teleport
    // arrival is standing (Firestorm/official viewer), even if the simulator has not
    // confirmed the sit yet. Clearing the pending target here is what lets
    // resetNavigationAndSitState distinguish that case from a ground sit requested
    // after the teleport request, which is queued for the destination instead.
    synchronized(sitStateLock) {
        cancelPendingSit()
        if (pendingSitTarget == PendingSitTarget.GROUND) {
            pendingSitTarget = null
            pendingSitUntilMs = 0L
            sitOnGroundLatchUntilMs = 0L
        }
    }
    val keepFlying = synchronized(autoPilotLock) {
        if (_autoPilot.value !is AutoPilotState.Idle) {
            _autoPilot.value = AutoPilotState.Idle
        }
        _isFlying.value
    }
    setMovement(0, 0, 0, fly = keepFlying, fromAutoPilot = true)
    teleportCancelled = false
    lastTeleportRequest = msg
    teleportRetriesLeft = 1
    teleportAskedAt = monotonicClock()
    if (teleportProtocolStage == TeleportProtocolStage.IDLE) {
        teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_START
        lastTeleportProgressMessage = ""
    }
    // TeleportFinish is delivered via EventQueueGet: if the EventQueue supervisor is not
    // running while we already hold the region's EventQueueGet capability, restart it now
    // so the upcoming TeleportFinish cannot be missed.
    if (capsJob?.isActive != true && _capabilities.value.containsKey("EventQueueGet")) {
        startCaps(currentSeedCapability, preserveEnvironment = true, reuseExistingCaps = true)
    }
    circuit?.send(msg)
    armTeleportDeadline(_teleportSession.value?.attemptId)
}

private fun ViewerSession.armTeleportDeadline(attempt: Long?) {
    teleportDeadlineJob?.cancel()
    if (teleportTimeoutMs > 0L && attempt != null) {
        teleportDeadlineJob = scope.launch {
            delay(teleportTimeoutMs)
            val cur = _teleportSession.value
            val stillWaiting = !teleportCancelled && teleportAskedAt != 0L &&
                cur != null && cur.attemptId == attempt &&
                cur.phase != TeleportPhase.COMPLETED && cur.phase != TeleportPhase.FAILED
            if (stillWaiting) {
                val stalledStage = teleportProtocolStage
                val lastProgress = lastTeleportProgressMessage
                teleportAskedAt = 0
                lastTeleportRequest = null
                awaitingRetryStart = false
                teleportProtocolStage = TeleportProtocolStage.IDLE
                lastTeleportProgressMessage = ""
                // Destination/phase/stage/EQ telemetry (never cap URLs): TeleportFinish
                // arrives via EventQueueGet, so a dead or stalled queue looks like a
                // destination that never answered (Clove, 2026-12-11, issue #89).
                errorRecoveryManager?.logTelemetry(
                    "teleport",
                    "TELEPORT_TIMEOUT",
                    "dest=${cur.destination} phase=${cur.phase} stage=$stalledStage " +
                        "origin=${_region.value?.name ?: "?"} " +
                        "elapsedMs=${clock() - cur.startedAt} " +
                        "lastProgress=${lastProgress.ifBlank { "none" }} " +
                        "eqActive=${capsJob?.isActive == true} " +
                        "eqCap=${_capabilities.value.containsKey("EventQueueGet")} " +
                        "eqPolls=${eventQueuePollCount.get()} " +
                        "eqLastStatus=$lastEventQueueStatus " +
                        "eqLastError=${lastEventQueueError.ifBlank { "none" }} " +
                        "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else monotonicClock() - lastEventQueueOkAt} " +
                        "eqRecoveryAttempts=$eventQueueRecoveryAttempts " +
                        "seedConsumed=$seedCapabilityConsumed",
                )
                failTeleportSession("The teleport timed out before the simulator responded", attemptId = attempt)
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Teleport timed out",
                        typedReason = SessionNoticeReason.TeleportTimedOut,
                    ),
                )
                processPendingChildren()
                reconcileAttachmentLifecycle()
            }
        }
    }
}

internal fun ViewerSession.startTeleportSessionImpl(
    destination: String,
    presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
): TeleportSessionState = run {
    startTeleportSessionInternal(
        destination = destination,
        presentationMode = presentationMode,
        fromAutoRetry = false,
    )
}

private fun ViewerSession.startTeleportSessionInternal(
    destination: String,
    presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    fromAutoRetry: Boolean = false,
): TeleportSessionState {
    lovense.onSafetyStop("Teleport")
    teleportCancelled = false
    teleportDeadlineJob?.cancel()
    fullRegionRetryJob?.cancel()
    fullRegionRetryJob = null
    if (!fromAutoRetry) {
        fullRegionRetryAttempt = 0
        preservedFailedTeleportRequest = null
        preservedFailedTeleportDestination = null
        preservedFailedTeleportIsLandmark = false
        preservedFailedTeleportLureSenderId = null
    }
    teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_START
    lastTeleportProgressMessage = ""
    val state = TeleportSessionState(
        active = true,
        destination = destination,
        phase = TeleportPhase.INITIATING,
        stepPercent = 15,
        statusText = "Resolving $destination...",
        startedAt = clock(),
        attemptId = nextTeleportAttemptId(),
        presentationMode = presentationMode,
    )
    _teleportSession.value = state
    return state
}

internal fun ViewerSession.updateTeleportProgressImpl(
    phase: TeleportPhase,
    stepPercent: Int,
    statusText: String,
    regionName: String? = null,
    requireActive: Boolean = false,
) {
    val cur = _teleportSession.value
    if (requireActive && (cur == null || teleportCancelled)) return
    val validPercent = stepPercent.coerceIn(0, 100)
    _teleportSession.value = if (cur == null) {
        TeleportSessionState(
            active = true,
            destination = regionName ?: "Destination",
            regionName = regionName,
            phase = phase,
            stepPercent = validPercent,
            statusText = statusText,
            startedAt = clock(),
            attemptId = nextTeleportAttemptId(),
        )
    } else {
        cur.copy(
            phase = phase,
            stepPercent = validPercent,
            statusText = statusText.ifBlank { cur.statusText },
            regionName = regionName ?: cur.regionName,
        )
    }
}

/**
 * Mark the teleport session FAILED. When [attemptId] is given, the failure belongs to that
 * attempt and is applied only while it is still the current one (session 236): a stale
 * attempt's async failure must not clobber a newer retry's session, and it must not
 * resurrect a session [teardown] already cleared. Callers without an attempt id (message
 * handlers, timeouts) keep the legacy unguarded behaviour.
 */
internal fun ViewerSession.failTeleportSessionImpl(
    reason: String,
    attemptId: Long? = null,
    reasonCode: String? = null,
) {
    val cur = _teleportSession.value
    if (attemptId != null && cur?.attemptId != attemptId) return
    pendingFlyAfterTeleportArrival = false
    _teleportSession.value = if (cur == null) {
        TeleportSessionState(
            active = true,
            destination = "Destination",
            phase = TeleportPhase.FAILED,
            stepPercent = 0,
            statusText = "Teleport failed: $reason",
            error = reason,
            startedAt = clock(),
            attemptId = nextTeleportAttemptId(),
            reasonCode = reasonCode,
        )
    } else {
        cur.copy(
            phase = TeleportPhase.FAILED,
            statusText = "Teleport failed: $reason",
            error = reason,
            reasonCode = reasonCode,
            autoRetry = null,
        )
    }
}

internal fun ViewerSession.completeTeleportSessionImpl(regionName: String? = null) {
    teleportDeadlineJob?.cancel()
    cancelFullRegionAutoRetryState(clearPreservedRequest = true)
    teleportCancelled = false
    teleportProtocolStage = TeleportProtocolStage.IDLE
    lastTeleportProgressMessage = ""
    val cur = _teleportSession.value ?: return
    val dismissDelayMs = if (cur.presentationMode == TeleportPresentationMode.SILENT_LOCAL) 0L else 180L
    _teleportSession.value = cur.copy(
        phase = TeleportPhase.COMPLETED,
        stepPercent = 100,
        statusText = "Arrived at destination",
        regionName = regionName ?: cur.regionName,
        completedAt = clock(),
        autoRetry = null,
    )
    val completedAttemptId = cur.attemptId
    scope.launch {
        if (dismissDelayMs > 0L) delay(dismissDelayMs)
        if (_teleportSession.value?.attemptId == completedAttemptId) {
            _teleportSession.value = null
            reconcileAttachmentLifecycle()
        }
    }
}

/**
 * Cancels any active full-region/parcel-full auto-retry countdown without dismissing the
 * failed teleport banner so the resident can still retry manually or skip to another stop.
 */
internal fun ViewerSession.cancelTeleportAutoRetryImpl() {
    cancelFullRegionAutoRetryState(clearPreservedRequest = false)
    val cur = _teleportSession.value
    if (cur != null && cur.autoRetry != null) {
        _teleportSession.value = cur.copy(autoRetry = null)
    }
}

internal fun ViewerSession.cancelFullRegionAutoRetryState(clearPreservedRequest: Boolean) {
    fullRegionRetryJob?.cancel()
    fullRegionRetryJob = null
    fullRegionRetryAttempt = 0
    if (clearPreservedRequest) {
        preservedFailedTeleportRequest = null
        preservedFailedTeleportDestination = null
        preservedFailedTeleportIsLandmark = false
        preservedFailedTeleportLureSenderId = null
    }
}

private fun ViewerSession.isRlvaBlockingAutoRetry(destination: String): Boolean = rlvaTeleportRetryBlockNotice(destination) != null

private fun ViewerSession.scheduleFullRegionAutoRetry(
    failedAttemptId: Long,
    destination: String,
    reasonCode: String,
) {
    val schedule = fullRegionAutoRetryDelaysMs
    if (schedule.isEmpty()) return
    if (fullRegionRetryAttempt >= schedule.size) return
    if (_state.value != ConnectionState.CONNECTED) return
    if (teleportCancelled || isRlvaBlockingAutoRetry(destination)) return

    val attemptIndex = fullRegionRetryAttempt
    val attemptNumber = attemptIndex + 1
    val maxAttempts = schedule.size
    val delayMs = schedule[attemptIndex].coerceAtLeast(0L)
    val delaySeconds = ((delayMs + 999L) / 1_000L).toInt().coerceAtLeast(1)
    val targetAtMs = clock() + delayMs

    fullRegionRetryJob?.cancel()
    fullRegionRetryJob = scope.launch {
        var remainingMs = delayMs
        while (remainingMs > 0L) {
            val cur = _teleportSession.value
            if (
                teleportCancelled ||
                _state.value != ConnectionState.CONNECTED ||
                isRlvaBlockingAutoRetry(destination) ||
                cur == null ||
                cur.attemptId != failedAttemptId ||
                cur.phase != TeleportPhase.FAILED
            ) {
                if (cur != null && cur.attemptId == failedAttemptId && cur.autoRetry != null) {
                    _teleportSession.value = cur.copy(autoRetry = null)
                }
                return@launch
            }
            val remainingSec = ((remainingMs + 999L) / 1_000L).toInt().coerceAtLeast(1)
            _teleportSession.value = cur.copy(
                autoRetry = TeleportAutoRetryState(
                    attempt = attemptNumber,
                    maxAttempts = maxAttempts,
                    remainingSeconds = remainingSec,
                    delaySeconds = delaySeconds,
                    reasonCode = reasonCode,
                    nextRetryAtMs = targetAtMs,
                ),
            )
            val stepMs = minOf(fullRegionAutoRetryTickMs.coerceAtLeast(1L), remainingMs)
            delay(stepMs)
            remainingMs -= stepMs
        }

        val cur = _teleportSession.value
        if (
            teleportCancelled ||
            _state.value != ConnectionState.CONNECTED ||
            isRlvaBlockingAutoRetry(destination) ||
            cur == null ||
            cur.attemptId != failedAttemptId ||
            cur.phase != TeleportPhase.FAILED
        ) {
            if (cur != null && cur.attemptId == failedAttemptId && cur.autoRetry != null) {
                _teleportSession.value = cur.copy(autoRetry = null)
            }
            return@launch
        }

        fullRegionRetryAttempt = attemptNumber
        executeTeleportRetry(destination = destination, fromAutoRetry = true)
    }
}

internal fun ViewerSession.cancelTeleportSessionImpl() {
    teleportDeadlineJob?.cancel()
    cancelFullRegionAutoRetryState(clearPreservedRequest = true)
    teleportCancelled = true
    pendingFlyAfterTeleportArrival = false
    teleportAskedAt = 0
    lastTeleportRequest = null
    awaitingRetryStart = false
    teleportProtocolStage = TeleportProtocolStage.IDLE
    lastTeleportProgressMessage = ""
    _teleportSession.value = null
    processPendingChildren()
    reconcileAttachmentLifecycle()
}

internal fun ViewerSession.retryTeleportImpl() {
    val current = _teleportSession.value
    val dest = current?.destination ?: preservedFailedTeleportDestination ?: return
    cancelFullRegionAutoRetryState(clearPreservedRequest = false)
    executeTeleportRetry(destination = dest, fromAutoRetry = false)
}

private fun ViewerSession.executeTeleportRetry(
    destination: String,
    fromAutoRetry: Boolean,
) {
    // Session 236: fail synchronously when disconnected instead of launching an async
    // attempt that throws at requireConnected() before doing any work and fails the
    // freshly-started INITIATING session before the caller can observe it (the session
    // 203 flake, once under ~94% CPU contention). No coroutine is launched here, so the
    // post-call state is deterministic. This also keeps the `home` branch from throwing
    // teleportHome()'s own requireConnected() out into the UI caller.
    if (_state.value != ConnectionState.CONNECTED) {
        failTeleportSession("Not connected to Second Life")
        return
    }
    val rlvaBlockNotice = rlvaTeleportRetryBlockNotice(destination)
    if (rlvaBlockNotice != null) {
        if (fromAutoRetry) {
            cancelTeleportAutoRetry()
        } else {
            _notices.tryEmit(rlvaBlockNotice)
        }
        return
    }
    val preservedReq = lastTeleportRequest ?: preservedFailedTeleportRequest
    val preservedIsLandmark = preservedFailedTeleportIsLandmark
    val preservedLureSenderId = preservedFailedTeleportLureSenderId
    val attempt = startTeleportSessionInternal(destination, fromAutoRetry = fromAutoRetry).attemptId
    if (!fromAutoRetry && preservedReq != null) {
        preservedFailedTeleportIsLandmark = preservedIsLandmark
        preservedFailedTeleportLureSenderId = preservedLureSenderId
    }
    if (destination.equals("home", ignoreCase = true) && preservedReq == null) {
        teleportHome()
    } else if (preservedReq != null) {
        scope.launch {
            settleChildren()
            sendTeleportRequest(preservedReq)
        }
    } else {
        scope.launch {
            try {
                teleport(destination)
            } catch (e: Exception) {
                // teleport() already fails the session under its own attempt id; this
                // is only reached when it throws before starting (e.g. a logout raced
                // the retry) — the guard makes it a no-op once a newer attempt exists.
                failTeleportSession(e.message ?: "Teleport failed", attemptId = attempt)
            }
        }
    }
}

internal fun ViewerSession.onTeleportFailed(reason: String) {
    if (awaitingRetryStart && monotonicClock() - retriedAt < STALE_FAILURE_WINDOW_MS) {
        // OpenSim reports the abandoned first attempt as failed before it starts the one we re-requested
        // (it handles the new request only once the old transfer has timed out).
        awaitingRetryStart = false
        updateTeleportProgress(TeleportPhase.CONTACTING, 40, "Continuing with the new teleport request", requireActive = true)
        _notices.tryEmit(ViewerNotice.Teleport("Continuing with the new teleport request"))
    } else {
        teleportDeadlineJob?.cancel()
        pendingFlyAfterTeleportArrival = false
        teleportAskedAt = 0
        val savedRequest = lastTeleportRequest
        val currentSession = _teleportSession.value
        if (savedRequest != null) {
            preservedFailedTeleportRequest = savedRequest
        }
        if (currentSession != null) {
            preservedFailedTeleportDestination = currentSession.destination
        }
        lastTeleportRequest = null
        teleportProtocolStage = TeleportProtocolStage.IDLE
        lastTeleportProgressMessage = ""
        val classified = TeleportMessages.classifyFailure(reason)
        val activeAttempt = currentSession?.attemptId
        if (!teleportCancelled && activeAttempt != null) {
            failTeleportSession(
                classified.message,
                attemptId = activeAttempt,
                reasonCode = classified.reasonCode,
            )
        }
        val reasonCode = classified.reasonCode
        if (reasonCode == TeleportMessages.CODE_TOO_MANY_REQUESTS) {
            cancelFullRegionAutoRetryState(clearPreservedRequest = false)
        } else if (
            !teleportCancelled &&
            activeAttempt != null &&
            (reasonCode == TeleportMessages.CODE_REGION_FULL || reasonCode == TeleportMessages.CODE_PARCEL_FULL)
        ) {
            val dest = currentSession.destination
            scheduleFullRegionAutoRetry(
                failedAttemptId = activeAttempt,
                destination = dest,
                reasonCode = reasonCode,
            )
        } else {
            cancelFullRegionAutoRetryState(clearPreservedRequest = false)
        }
        if (!teleportCancelled) {
            _notices.tryEmit(
                ViewerNotice.Error(
                    text = "Teleport failed: ${classified.message}",
                    typedReason = SessionNoticeReason.TeleportFailed(classified.message),
                    expectedUserError = classified.expectedUserError,
                    reasonCode = classified.reasonCode,
                ),
            )
        }
        processPendingChildren()
        reconcileAttachmentLifecycle()
    }
}

internal fun ViewerSession.logSuppressedRegionHandoff(
    kind: RegionHandoffKind,
    transport: RegionHandoffTransport,
    reason: RegionHandoffSuppressionReason,
    ip: String,
    port: Int,
) {
    val _ = errorRecoveryManager?.logTelemetry(
        category = if (kind == RegionHandoffKind.TELEPORT_FINISH) "teleport" else "region_handoff",
        code = "REGION_HANDOFF_DUPLICATE_SUPPRESSED",
        message = "Suppressed duplicate $kind from $transport ($reason) for $ip:$port",
        details = mapOf(
            "kind" to kind.name,
            "transport" to transport.name,
            "reason" to reason.name,
            "ip" to ip,
            "port" to port,
        ),
    )
}

internal fun ViewerSession.handleTeleportFinish(
    ip: String,
    port: Int,
    seed: String,
    code: Int,
    transport: RegionHandoffTransport,
    regionSizeX: Float? = null,
    regionSizeY: Float? = null,
) {
    val attempt = _teleportSession.value?.attemptId
    val retry = lastTeleportRequest?.takeIf { teleportRetriesLeft > 0 }
    // Launch destination simulator handoff on session scope rather than capsJob so that
    // cancelling the source region's EventQueue (or handover rebind) cannot abort enterSimulator().
    val decision = regionHandoffCoordinator.submit(
        scope = scope,
        target = RegionHandoffTarget(ip = ip, port = port, seedCapability = seed),
        onAccepted = {
            teleportDeadlineJob?.cancel()
            pendingFlyAfterTeleportArrival = alwaysFlyAfterTeleport
            teleportProtocolStage = TeleportProtocolStage.AWAITING_DESTINATION_HANDSHAKE
            _notices.tryEmit(ViewerNotice.Teleport("Arriving at the new region…"))
            updateTeleportProgress(TeleportPhase.ARRIVING, 90, "Arriving at destination...", requireActive = true)
        },
    ) { handoff ->
        try {
            // With a retry available, do not wait the full handshake budget on a connection that is not going to work.
            enterSimulator(
                ip,
                port,
                seed,
                if (retry != null) minOf(handshakeTimeoutMs, TELEPORT_ARRIVAL_TIMEOUT_MS) else handshakeTimeoutMs,
                circuitCode = code,
                restorePreviousOnCancel = true,
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
            )
            lastTeleportRequest = null
            teleportProtocolStage = TeleportProtocolStage.IDLE
            lastTeleportProgressMessage = ""
            true
        } catch (ce: CancellationException) {
            pendingFlyAfterTeleportArrival = false
            throw ce
        } catch (ex: Exception) {
            pendingFlyAfterTeleportArrival = false
            // Release the in-flight slot before scheduling/sending any retry so a retry
            // TeleportFinish to the same destination is never suppressed.
            handoff.clearInFlight()
            errorRecoveryManager?.logTelemetry(
                "teleport",
                "TELEPORT_HANDSHAKE_TIMEOUT",
                "stage=${TeleportProtocolStage.AWAITING_DESTINATION_HANDSHAKE} " +
                    "origin=${_region.value?.name ?: "?"} " +
                    "retrying=${retry != null && teleportRetriesLeft > 0} " +
                    "error=${ex.message ?: ex::class.simpleName}",
            )
            if (retry != null && teleportRetriesLeft > 0) {
                teleportRetriesLeft--
                _notices.tryEmit(ViewerNotice.Teleport("The teleport did not complete; trying again…"))
                updateTeleportProgress(TeleportPhase.CONTACTING, 40, "The teleport did not complete; trying again…", requireActive = true)
                delay(teleportRetryDelayMs)
                teleportAskedAt = monotonicClock()
                retriedAt = monotonicClock()
                awaitingRetryStart = true
                teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_START
                circuit?.send(retry)
                armTeleportDeadline(attempt)
            } else {
                teleportAskedAt = 0
                lastTeleportRequest = null
                teleportProtocolStage = TeleportProtocolStage.IDLE
                lastTeleportProgressMessage = ""
                if (!teleportCancelled && attempt != null) {
                    failTeleportSession(ex.message ?: "Teleport failed", attemptId = attempt)
                }
                _notices.tryEmit(
                    ViewerNotice.Error(
                        text = "Teleport failed: ${ex.message}",
                        typedReason = SessionNoticeReason.TeleportFailed(ex.message),
                    ),
                )
                processPendingChildren()
                reconcileAttachmentLifecycle()
            }
            false
        }
    }
    if (decision is RegionHandoffDecision.Suppressed) {
        logSuppressedRegionHandoff(
            kind = RegionHandoffKind.TELEPORT_FINISH,
            transport = transport,
            reason = decision.reason,
            ip = ip,
            port = port,
        )
    }
}
