package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AGENT_UPDATE_ACTIVE_MS
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS
import app.linkpoint.core.ViewerSession.Companion.DEFAULT_PING_INTERVAL_MS
import app.linkpoint.core.ViewerSession.Companion.effectiveEventQueueWatchdogRecoveries
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.PresenceTransitionReason
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.select

internal class ViewerSessionPowerWatchdogHandler(
    private val session: ViewerSession,
) {
    fun activeCircuitPingSilenceMs(profile: BackgroundPowerProfile = session._powerProfile.value): Long? = with(session) {
        if (profile.isBackgroundPaused && pingIntervalMs == DEFAULT_PING_INTERVAL_MS) {
            profile.circuitPingSilenceMs
        } else {
            null
        }
    }

    private fun applyCircuitPingSilenceToAllCircuits(profile: BackgroundPowerProfile) {
        with(session) {
            val silenceMs = activeCircuitPingSilenceMs(profile)
            circuit?.setPingSilenceMs(silenceMs)
            for (child in children.values) {
                child.circuit.setPingSilenceMs(silenceMs)
            }
        }
    }

    fun updateAgentPaused(paused: Boolean) {
        with(session) {
            val wasPaused = _agentPaused.value
            val profile = BackgroundPowerProfile.forState(
                agentPaused = paused,
                pocketModeEnabled = _pocketModeEnabled.value,
            )
            applyCircuitPingSilenceToAllCircuits(profile)
            _powerProfile.value = profile
            _agentPaused.value = paused
            if (wasPaused && !paused) {
                val _ = agentUpdateWake.trySend(Unit)
                val _ = watchdogWake.trySend(Unit)
            }
        }
    }

    /**
     * Toggles Pocket 3D-Off mode independently of OS background state. When enabled, clears the
     * renderer camera snapshot so [AgentUpdateCoordinator] runs headlessly with a `null` camera
     * pose, switches [_powerProfile] to [BackgroundPowerProfile.POCKET_MODE] (lowered
     * `AgentThrottle` and clamped `AgentUpdate.Far`), and pushes the updated throttle and
     * `AgentUpdate` immediately when connected. Disabling while foregrounded restores full
     * foreground `AgentThrottle` and `AgentUpdate.Far` without relogging.
     */
    fun setPocketModeEnabled(enabled: Boolean) {
        with(session) {
            val changed = synchronized(pauseLock) {
                if (_pocketModeEnabled.value == enabled) {
                    false
                } else {
                    _pocketModeEnabled.value = enabled
                    if (enabled) {
                        agentUpdateCoordinator.clearCameraPose()
                    }
                    val profile = BackgroundPowerProfile.forState(
                        agentPaused = _agentPaused.value,
                        pocketModeEnabled = enabled,
                    )
                    applyCircuitPingSilenceToAllCircuits(profile)
                    _powerProfile.value = profile
                    if (!enabled && !_agentPaused.value) {
                        val _ = agentUpdateWake.trySend(Unit)
                    }
                    true
                }
            }
            if (changed && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendActiveThrottleToAllCircuits()
                sendAgentUpdate()
            }
        }
    }

    /**
     * Wakes suspended background keepalive and liveness loops after an OS wakeup (such as Android
     * `AlarmManager` `ELAPSED_REALTIME_WAKEUP`) so coroutine timers that paused during CPU sleep
     * immediately flush due `AgentUpdate`s, `StartPingCheck` probes, watchdog checks, and
     * backed-off `EventQueue` retries.
     */
    fun onBackgroundHeartbeat() {
        with(session) {
            val st = _state.value
            if (tearingDown || (st != ConnectionState.CONNECTED && st != ConnectionState.RECONNECTING)) {
                return
            }
            immediateAgentUpdateWake.set(true)
            val _ = agentUpdateWake.trySend(Unit)
            val _ = watchdogWake.trySend(Unit)
            circuit?.wakeMaintenance()
            for (child in children.values) {
                child.circuit.wakeMaintenance()
            }
            activeEventQueue?.wakeBackoff()
        }
    }

    /**
     * Suspending counterpart to [onBackgroundHeartbeat] for wake-lock-guarded alarms: signals
     * `agentUpdateLoop()`, `watchdog()`, root and child `Circuit.maintenanceLoop()`, and any
     * backed-off `EventQueue`, awaits one completed post-wake iteration across active loops, and
     * drains queued UDP datagrams through `Circuit.sendLoop()` within [timeoutMs].
     *
     * Exits early if the session disconnects, tears down, closes its circuits, or the caller is
     * cancelled. Does not wait for remote simulator replies or long-poll HTTP responses.
     */
    suspend fun onBackgroundHeartbeatAndFlush(
        timeoutMs: Long = DEFAULT_BACKGROUND_HEARTBEAT_TIMEOUT_MS,
    ) {
        with(session) {
            val st = _state.value
            if (tearingDown || (st != ConnectionState.CONNECTED && st != ConnectionState.RECONNECTING)) {
                return
            }
            if (timeoutMs <= 0L) {
                onBackgroundHeartbeat()
                return
            }
            val agentWakeProgress = _agentUpdateCycleProgress.updateAndGet { current ->
                if (current.active) {
                    current.copy(requestedWakeGen = current.requestedWakeGen + 1L)
                } else {
                    current
                }
            }
            val watchdogWakeProgress = _watchdogCycleProgress.updateAndGet { current ->
                if (current.active) {
                    current.copy(requestedWakeGen = current.requestedWakeGen + 1L)
                } else {
                    current
                }
            }
            val root = circuit
            val initialCircuits = buildList {
                if (root != null) add(root)
                for (child in children.values) {
                    add(child.circuit)
                }
            }
            val eventQueue = activeEventQueue
            val _ = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val _ = launch {
                        immediateAgentUpdateWake.set(true)
                        val _ = agentUpdateWake.trySend(Unit)
                        if (agentWakeProgress.active) {
                            val wakeGen = agentWakeProgress.requestedWakeGen
                            val _ = combine(_agentUpdateCycleProgress, _state) { progress, connState ->
                                progress.completedWakeGen >= wakeGen ||
                                    !progress.active ||
                                    tearingDown ||
                                    (connState != ConnectionState.CONNECTED && connState != ConnectionState.RECONNECTING)
                            }.first { it }
                        }
                    }
                    val _ = launch {
                        val _ = watchdogWake.trySend(Unit)
                        if (watchdogWakeProgress.active) {
                            val wakeGen = watchdogWakeProgress.requestedWakeGen
                            val _ = combine(_watchdogCycleProgress, _state) { progress, connState ->
                                progress.completedWakeGen >= wakeGen ||
                                    !progress.active ||
                                    tearingDown ||
                                    (connState != ConnectionState.CONNECTED && connState != ConnectionState.RECONNECTING)
                            }.first { it }
                        }
                    }
                    for (c in initialCircuits) {
                        val _ = launch {
                            val _ = c.wakeMaintenanceAndAwait(timeoutMs)
                        }
                    }
                    if (eventQueue != null) {
                        val _ = launch {
                            val _ = eventQueue.wakeBackoffAndAwaitRetryStart(timeoutMs)
                        }
                    }
                }
                val postWakeState = _state.value
                if (tearingDown || (postWakeState != ConnectionState.CONNECTED && postWakeState != ConnectionState.RECONNECTING)) {
                    return@withTimeoutOrNull
                }
                coroutineScope {
                    val circuitsToDrain = buildSet {
                        addAll(initialCircuits)
                        circuit?.let { add(it) }
                        for (child in children.values) {
                            add(child.circuit)
                        }
                    }
                    for (c in circuitsToDrain) {
                        if (!c.isClosed) {
                            val _ = launch {
                                val _ = c.awaitSendQueueDrain(timeoutMs)
                            }
                        }
                    }
                }
            }
        }
    }

    fun sendActiveThrottleToAllCircuits() {
        with(session) {
            if (tearingDown) return
            val identity = snapshotSessionIdentity() ?: return
            val root = circuit ?: return
            val bps = activeThrottleBps()
            val rootCode = currentCircuitCode.takeIf { it != 0 } ?: login?.circuitCode ?: 0
            root.send(Messages.agentThrottle(identity.agentId, identity.sessionId, rootCode, bps))
            for (child in children.values) {
                child.circuit.send(Messages.agentThrottle(identity.agentId, identity.sessionId, child.circuitCode, bps))
            }
        }
    }

    /**
     * Notifies the session whether the app UI is currently in the foreground.
     * After [backgroundPauseDelayMs] in the background while connected, sends reliable `AgentPause`
     * once, lowers `AgentThrottle`, clamps `AgentUpdate.Far`, and slows idle `AgentUpdate` cadence
     * to [agentUpdatePausedIntervalMs]. Returning to foreground cancels any pending pause timer,
     * sends reliable `AgentResume`, restores foreground `AgentThrottle` + `AgentUpdate`, and
     * restores [agentUpdateIdleIntervalMs].
     */
    fun setForeground(inForeground: Boolean) {
        with(session) {
            val shouldResume: Boolean
            synchronized(pauseLock) {
                _inForeground.value = inForeground
                if (inForeground) {
                    pauseTimerJob?.cancel()
                    pauseTimerJob = null
                    if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                        shouldResume = _agentPaused.value
                        updateAgentPaused(false)
                    } else {
                        shouldResume = false
                    }
                } else {
                    shouldResume = false
                    if (!tearingDown && !_agentPaused.value && pauseTimerJob?.isActive != true && _state.value == ConnectionState.CONNECTED) {
                        pauseTimerJob = launchBackgroundPauseTimer()
                    }
                }
            }
            if (shouldResume && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                val identity = snapshotSessionIdentity()
                val root = circuit
                if (identity != null && root != null) {
                    val serial = pauseSerial.incrementAndGet()
                    root.send(Messages.agentResume(identity.agentId, identity.sessionId, serial))
                    sendActiveThrottleToAllCircuits()
                    sendAgentUpdate()
                }
            }
            if (inForeground) {
                val restoredStatus = synchronized(presenceInactivityLock) {
                    val status = presenceInactivityTracker.onForegrounded(
                        nowMs = monotonicClock(),
                        currentStatus = _presenceConfig.value.status,
                    )
                    _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                    status
                }
                if (restoredStatus != null) {
                    applyPresenceStatusTransition(
                        status = restoredStatus,
                        reason = PresenceTransitionReason.AUTO_RESTORE_ONLINE,
                    )
                    syncPresenceInactivityMonitor()
                }
            } else {
                val bgAway = synchronized(presenceInactivityLock) {
                    val triggered = if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                        presenceInactivityTracker.onBackgrounded(
                            config = _presenceConfig.value,
                            currentStatus = _presenceConfig.value.status,
                            nowMs = monotonicClock(),
                        )
                    } else {
                        presenceInactivityTracker.setForeground(false)
                        null
                    }
                    _autoAwayActive.value = presenceInactivityTracker.autoAwayActive
                    triggered
                }
                if (bgAway != null) {
                    applyPresenceStatusTransition(
                        status = bgAway,
                        reason = PresenceTransitionReason.AUTO_AWAY_BACKGROUND,
                    )
                }
                if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                    syncPresenceInactivityMonitor()
                }
            }
        }
    }

    fun launchBackgroundPauseTimer(): Job = with(session) {
        scope.launch {
            if (backgroundPauseDelayMs > 0L) {
                backgroundPauseDelay(backgroundPauseDelayMs)
            }
            val shouldSendPause = synchronized(pauseLock) {
                if (!isActive || tearingDown || _inForeground.value || _agentPaused.value || _state.value != ConnectionState.CONNECTED) {
                    false
                } else {
                    updateAgentPaused(true)
                    pauseTimerJob = null
                    true
                }
            }
            if (shouldSendPause && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
        }
    }

    /**
     * Completes a pending background pause immediately when woken by an external
     * `AlarmManager` fallback after CPU sleep may have stalled [launchBackgroundPauseTimer].
     * Cancels any active [pauseTimerJob], marks [_agentPaused] as `true`, and sends
     * `AgentPause` once when still backgrounded, connected, and unpaused. No-op otherwise.
     */
    fun completePendingBackgroundPause() {
        with(session) {
            val shouldSendPause = synchronized(pauseLock) {
                if (tearingDown || _inForeground.value || _agentPaused.value || _state.value != ConnectionState.CONNECTED) {
                    false
                } else {
                    pauseTimerJob?.cancel()
                    pauseTimerJob = null
                    updateAgentPaused(true)
                    true
                }
            }
            if (shouldSendPause && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
        }
    }

    private fun sendAgentPauseToActiveCircuit() {
        with(session) {
            val identity = snapshotSessionIdentity() ?: return
            val root = circuit ?: return
            val serial = pauseSerial.incrementAndGet()
            root.send(Messages.agentPause(identity.agentId, identity.sessionId, serial))
            sendActiveThrottleToAllCircuits()
            sendAgentUpdate(includeChildrenWhenPaused = true)
        }
    }

    fun resetAgentPauseState(rescheduleIfBackgrounded: Boolean = false): Job? {
        with(session) {
            val cancelledJob = synchronized(pauseLock) {
                val previous = pauseTimerJob
                previous?.cancel()
                pauseTimerJob = null
                updateAgentPaused(false)
                if (rescheduleIfBackgrounded && !tearingDown && !_inForeground.value && _state.value == ConnectionState.CONNECTED) {
                    pauseTimerJob = launchBackgroundPauseTimer()
                }
                previous
            }
            if (!rescheduleIfBackgrounded) {
                synchronized(presenceInactivityLock) {
                    presenceInactivityJob?.cancel()
                    presenceInactivityJob = null
                    drainPresenceInactivityWake()
                }
            } else if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                syncPresenceInactivityMonitor()
            }
            return cancelledJob
        }
    }

    fun syncAgentPauseOnConnected() = with(session) {
        syncAgentPauseOnConnected(
            immediateBackgroundPause = _reconnectSnapshotActive.value,
            syncPresence = true,
        )
    }

    fun syncAgentPauseOnConnected(
        immediateBackgroundPause: Boolean,
        syncPresence: Boolean = true,
    ) {
        with(session) {
            var shouldResume = false
            var shouldPauseNow = false
            synchronized(pauseLock) {
                if (!tearingDown && _state.value == ConnectionState.CONNECTED) {
                    if (_inForeground.value) {
                        pauseTimerJob?.cancel()
                        pauseTimerJob = null
                        shouldResume = _agentPaused.value
                        updateAgentPaused(false)
                    } else if (immediateBackgroundPause) {
                        pauseTimerJob?.cancel()
                        pauseTimerJob = null
                        if (!_agentPaused.value) {
                            updateAgentPaused(true)
                            shouldPauseNow = true
                        }
                    } else if (!_agentPaused.value && pauseTimerJob?.isActive != true) {
                        pauseTimerJob = launchBackgroundPauseTimer()
                    }
                }
            }
            if (shouldResume && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                val identity = snapshotSessionIdentity()
                val root = circuit
                if (identity != null && root != null) {
                    val serial = pauseSerial.incrementAndGet()
                    root.send(Messages.agentResume(identity.agentId, identity.sessionId, serial))
                    sendActiveThrottleToAllCircuits()
                    sendAgentUpdate()
                }
            } else if (shouldPauseNow && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                sendAgentPauseToActiveCircuit()
            }
            if (syncPresence && !tearingDown && _state.value == ConnectionState.CONNECTED) {
                evaluateBackgroundAutoAwayIfConnected()
                syncPresenceInactivityMonitor(resetActivityClock = true)
            }
        }
    }

    fun idleAgentUpdateIntervalMs(): Long {
        with(session) {
            val profile = _powerProfile.value
            return if (profile.isBackgroundPaused) {
                if (agentUpdatePausedIntervalMs != BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS) {
                    agentUpdatePausedIntervalMs
                } else {
                    profile.idleAgentUpdateIntervalMs
                }
            } else {
                if (agentUpdateIdleIntervalMs != BackgroundPowerProfile.FOREGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS) {
                    agentUpdateIdleIntervalMs
                } else {
                    profile.idleAgentUpdateIntervalMs
                }
            }
        }
    }

    fun activeWatchdogIntervalMs(): Long {
        with(session) {
            val profile = _powerProfile.value
            return if (watchdogIntervalMs != BackgroundPowerProfile.FOREGROUND_WATCHDOG_INTERVAL_MS) {
                watchdogIntervalMs
            } else {
                profile.watchdogIntervalMs
            }
        }
    }

    fun hasActiveAgentUpdateInput(
        flags: Long = session.controlFlags,
        autoPilotState: AutoPilotState = session._autoPilot.value,
    ): Boolean = with(session) {
        hasActiveControlFlags(flags) || primaryFireState.isHeld || autoPilotState !is AutoPilotState.Idle
    }

    fun wakeAgentUpdateOnIdleToActive(
        wasActive: Boolean,
        isActive: Boolean = session.hasActiveAgentUpdateInput(),
    ) {
        with(session) {
            if (!wasActive && isActive && _state.value == ConnectionState.CONNECTED && !_agentPaused.value) {
                val _ = agentUpdateWake.trySend(Unit)
            }
        }
    }

    fun agentUpdateDelayMs(): Long {
        with(session) {
            val now = monotonicClock()
            val standUpUntil = standUpLatchUntilMs
            val sitOnGroundUntil = sitOnGroundLatchUntilMs
            val hasActiveInput = hasActiveAgentUpdateInput()
            return if (
                (!_agentPaused.value && hasActiveInput) ||
                agentUpdateCoordinator.hasPendingCameraPose() ||
                (standUpUntil != 0L && now < standUpUntil) ||
                (sitOnGroundUntil != 0L && now < sitOnGroundUntil)
            ) {
                AGENT_UPDATE_ACTIVE_MS
            } else {
                idleAgentUpdateIntervalMs()
            }
        }
    }

    suspend fun agentUpdateLoop() {
        with(session) {
            try {
                while (currentCoroutineContext().isActive) {
                    val cycleWakeGen = _agentUpdateCycleProgress.value.requestedWakeGen
                    followOwnAvatar()
                    stepAutoPilot()
                    if (_state.value == ConnectionState.CONNECTED) {
                        sendAgentUpdate()
                    }
                    _agentUpdateCycleProgress.update {
                        it.copy(
                            completed = it.completed + 1L,
                            completedWakeGen = maxOf(it.completedWakeGen, cycleWakeGen),
                        )
                    }
                    if (_agentUpdateCycleProgress.value.requestedWakeGen > cycleWakeGen) {
                        val _ = agentUpdateWake.tryReceive()
                        val _ = immediateAgentUpdateWake.getAndSet(false)
                        _agentUpdateLoopWakeCount.update { it + 1L }
                        continue
                    }
                    val woken = withTimeoutOrNull(agentUpdateDelayMs()) { agentUpdateWake.receive() } != null
                    val immediate = immediateAgentUpdateWake.getAndSet(false)
                    _agentUpdateLoopWakeCount.update { it + 1L }
                    if (woken && !immediate) {
                        delay(AGENT_UPDATE_ACTIVE_MS)
                    }
                }
            } finally {
                _agentUpdateCycleProgress.update { it.copy(active = false) }
            }
        }
    }

    suspend fun watchdog() {
        with(session) {
            try {
                while (currentCoroutineContext().isActive) {
                    val watchdogProgress = _watchdogCycleProgress.value
                    val timedOutCircuit = if (watchdogProgress.requestedWakeGen > watchdogProgress.completedWakeGen) {
                        val _ = watchdogWake.tryReceive()
                        null
                    } else {
                        withTimeoutOrNull(activeWatchdogIntervalMs()) {
                            select<Circuit?> {
                                circuitTimeoutSignal.onReceive { it }
                                watchdogWake.onReceive { null }
                            }
                        }
                    }
                    val cycleWakeGen = _watchdogCycleProgress.value.requestedWakeGen
                    _watchdogWakeCount.update { it + 1L }
                    try {
                        if (_state.value == ConnectionState.RECONNECTING && !isTransportRecoveryRunning()) {
                            val _ = errorRecoveryManager?.logTelemetry(
                                "session",
                                "ORPHANED_RECONNECTING_ESCALATED",
                                "Session stuck in RECONNECTING without an active recovery worker; escalating to disconnect",
                            )
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
                            return
                        }
                        val c = circuit ?: continue
                        val handshakeInProgress = movementDone?.isCompleted == false
                        val pingTimedOut = (timedOutCircuit === c) || c.isTimedOut
                        val silenceExceeded = monotonicClock() - c.lastReceivedAt > silenceTimeoutMs
                        if (!handshakeInProgress && _state.value == ConnectionState.CONNECTED && (pingTimedOut || silenceExceeded)) {
                            recoverFromUnresponsiveCircuit(c)
                            if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                                return
                            }
                            continue
                        }
                        if (_state.value == ConnectionState.CONNECTED) {
                            checkEventQueueLiveness()
                            if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                                return
                            }
                        }
                    } finally {
                        _watchdogCycleProgress.update {
                            it.copy(
                                completed = it.completed + 1L,
                                completedWakeGen = maxOf(it.completedWakeGen, cycleWakeGen),
                            )
                        }
                    }
                }
            } finally {
                _watchdogCycleProgress.update { it.copy(active = false) }
            }
        }
    }

    private suspend fun checkEventQueueLiveness() {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED) return
            if (transportRecoveryCoordinator.isActive || eventQueueRecoveryPending.get()) return
            if (networkMonitor?.isOnline?.value == false) return

            val seed = currentSeedCapability
            val existingCaps = _capabilities.value
            val hasEventQueueCap = existingCaps.containsKey("EventQueueGet")
            val needsInitialSeed = seed.isNotBlank() && !seedCapabilityConsumed
            if (!hasEventQueueCap && !needsInitialSeed) return

            val capsActive = capsJob?.isActive == true
            val now = monotonicClock()
            val eqRefAt = maxOf(lastEventQueueOkAt, eventQueueStartedAt)
            val eqStalled = hasEventQueueCap && eqRefAt > 0L && (now - eqRefAt) > eventQueueStaleTimeoutMs
            if (capsActive && !eqStalled) return

            val reason = if (!capsActive) "inactive" else "stalled (${now - eqRefAt}ms > ${eventQueueStaleTimeoutMs}ms)"
            val attempts = ++eventQueueRecoveryAttempts
            val recoveryLimit = effectiveEventQueueWatchdogRecoveries(
                maxEventQueueWatchdogRecoveries,
                seedCapabilityConsumed,
                hasEventQueueCap,
            )
            val giveUp = attempts > recoveryLimit
            errorRecoveryManager?.logTelemetry(
                "caps",
                "EVENT_QUEUE_WATCHDOG_RECOVERY",
                "reason=$reason action=${if (giveUp) "give-up" else "restart"} " +
                    "recoveries=$attempts limit=$recoveryLimit seedConsumed=$seedCapabilityConsumed " +
                    "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else now - lastEventQueueOkAt}",
            )
            if (giveUp) {
                _capabilities.value = emptyMap()
                environmentBaseUrl = null
                teardown(preserveVoiceIntent = true)
                _notices.tryEmit(
                    ViewerNotice.Disconnected(
                        reason = "The region's event queue stopped responding and could not be restored",
                        typedReason = DisconnectReason.EventQueueUnresponsive,
                    ),
                )
                return
            }

            // Preserve single-use seed semantics and lastEventQueueAck across restarts without
            // refreshing lastEventQueueOkAt or resetting eventQueueRecoveryAttempts.
            eventQueueStartedAt = now
            evictIdleHttpConnections()
            if (hasEventQueueCap) {
                startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
            } else if (needsInitialSeed) {
                startCaps(seed, preserveEnvironment = true, reuseExistingCaps = false)
            }
        }
    }

    fun evictIdleHttpConnections() {
        with(session) {
            http.evictIdleConnections()
            if (eventQueueHttp !== http) {
                eventQueueHttp.evictIdleConnections()
            }
        }
    }

    private suspend fun recoverFromUnresponsiveCircuit(c: Circuit) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED || circuit !== c) return
            submitTransportRecovery(
                trigger = TransportRecoveryTrigger.WATCHDOG,
                targetCircuit = c,
            )
        }
    }
}
