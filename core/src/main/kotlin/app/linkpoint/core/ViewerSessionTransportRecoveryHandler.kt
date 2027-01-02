package app.linkpoint.core

import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.*
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext

internal suspend fun ViewerSession.enterSimulator(
    ip: String,
    port: Int,
    seedCapability: String,
    timeoutMs: Long = this@enterSimulator.handshakeTimeoutMs,
    initialPosition: FloatArray? = null,
    initialLookAt: FloatArray? = null,
    circuitCode: Int = this@enterSimulator.login!!.circuitCode,
    clearFlight: Boolean = true,
    isRegionCrossing: Boolean = !clearFlight,
    startCapabilities: Boolean = true,
    restorePreviousOnCancel: Boolean = false,
    regionSizeX: Float? = null,
    regionSizeY: Float? = null,
) = run {
    switchLock.withLock {
        val code = circuitCode
        endpointPolicy.resolveAndValidate(ip)
        val previous = circuit
        // Stop listening to the old simulator and forget its region *before* the new circuit starts: the new
        // simulator begins streaming terrain and objects as soon as it accepts us, and those must not be wiped.
        drainCircuitJobs().forEach { it.cancel() }
        val nextRegionGen = appearanceBakeCoordinator.onRegionChanging()
        invalidateLegacyBakeCache(regionGeneration = nextRegionGen, cancelPendingWaits = true)
        hoverHeightSync.onRegionTransitionStarting()
        lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
        wornWearablesStore.resetServerSerialForRegionChange()
        regionTransitionReconcileJob.getAndSet(null)?.cancel()
        cancelRegionEntryParcelPropertiesFallback()
        val attachmentTransitionEpoch = attachmentStateReconciler.beginRegionTransition(
            scene = scene,
            selfId = selfId,
            expandIds = ::expandAttachmentItemIds,
        )
        var attachmentTransitionScheduled = false
        val previousRegionSnapshot = _region.value
        val previousHandle = previousRegionSnapshot?.handle?.takeIf { it != 0L } ?: 0L
        val candidateChild = children["$ip:$port"]
        val candidateHandle = candidateChild?.handle?.takeIf { it != 0L }
            ?: worldRegions.findByEndpoint(ip, port)?.handle
        val promotedWorldEntry = if (isRegionCrossing && candidateHandle != null) {
            worldRegions.get(candidateHandle)
        } else {
            null
        }
        var demotedPreviousEntry: RegionWorldEntry? = null
        try {
            val (survivingFollowCamIds, survivingPromptObjectIds, departedRlvaObjectIds) = synchronized(sitStateLock) {
                val survivingObjectIds = collectSurvivingRegionObjectIds(includeSeatedLinkset = isRegionCrossing)
                // Capture pre-transition non-surviving RLVa object IDs before clearing the old scene,
                // deferring actual release until the destination handshake commits so rollbacks preserve
                // pre-transition locks and destination objects issuing commands during handshake survive.
                val departedRlvaIds = rlva.trackedObjectIds().filterNotTo(LinkedHashSet()) { it in survivingObjectIds }
                val keepPromptIds = if (previous != null) survivingObjectIds else emptySet()
                val keepFollowCamIds = if (isRegionCrossing) survivingObjectIds else emptySet()
                if (isRegionCrossing && previousHandle != 0L && previousHandle != candidateHandle) {
                    val prevRemote = previous?.remote
                    val demoted = worldRegions.getOrCreate(
                        handle = previousHandle,
                        regionSizeX = activeRegionSizeX,
                        regionSizeY = activeRegionSizeY,
                        simIp = prevRemote?.address?.hostAddress,
                        simPort = prevRemote?.port ?: 0,
                    )
                    demoted.regionName = previousRegionSnapshot?.name
                    demoted.terrainInfo = previousRegionSnapshot?.terrain
                    demoted.waterHeight = previousRegionSnapshot?.waterHeight
                    demoted.coarseLocations = coarse
                    demoted.getOrCreateHeightmap().copyFrom(heightmap)
                    scene.copyNonSelfWorldObjectsTo(demoted.getOrCreateScene(), selfId)
                    demotedPreviousEntry = demoted
                }
                val promotedScene = promotedWorldEntry?.sceneOrNull
                if (promotedScene != null) {
                    scene.replaceWorldObjectsFrom(promotedScene)
                } else {
                    scene.clear()
                }
                _selfAnimationSources.value = emptyList()
                _selfActiveAnimations.value = emptySet()
                localAnimationTracker.clear()
                localOneShotAnimationCoordinator.reset()
                advanceSimulatorAnimationEpoch()
                resetNavigationAndSitState(clearFlight = clearFlight, clearSeatedState = clearFlight)
                Triple(keepFollowCamIds, keepPromptIds, departedRlvaIds)
            }
            resetAppearanceEditingDirty()
            resetObjectMetadataState(clearKnownNames = false)
            requestedObjectProps.clear()
            clearTaskInventoryCaches()
            val promotedCoarseLocations = promotedWorldEntry?.coarseLocations
            if (promotedWorldEntry != null) {
                val promotedHeightmap = promotedWorldEntry.heightmapOrNull
                if (promotedHeightmap != null && promotedHeightmap.patchCount > 0) {
                    heightmap.copyFrom(promotedHeightmap)
                } else {
                    heightmap.clear()
                }
                worldRegions.activeRootHandle = promotedWorldEntry.handle
                val _ = worldRegions.remove(promotedWorldEntry.handle)
            } else {
                heightmap.clear()
                if (!isRegionCrossing) {
                    worldRegions.clearAll()
                }
            }
            _terrainVersion.value = heightmap.version
            clearParcelOverlayState()
            clearLocalTypingPeers()
            if (promotedWorldEntry != null) {
                coarse = promotedCoarseLocations
                rebuildAggregatedNearby(detectTransitions = false)
                pruneRadarAvatarAgeLookupsForCurrentNearby(cancelActiveJob = false)
            } else {
                _nearby.value = emptyList()
                coarse = null
                radarPresenceTracker.reset()
                pruneRadarAvatarAgeLookupsForCurrentNearby(cancelActiveJob = true)
            }
            pruneExpiredMeanCollisionCooldowns(clock())
            lastFetchedMediaVersion.clear()
            mediaFetchJobs.values.forEach { it.cancel() }
            mediaFetchJobs.clear()
            mediaFetchCooldownUntil.clear()
            _waterPrims.value = emptyMap()
            waterPrimTracker.clear()
            _parcel.value = null
            clearParcelObjectHighlightImpl()
            parcelPropertiesState.clearOnRegionChangeOrDisconnect()
            _parcelOverlay.value = ParcelOverlayGrid.EMPTY
            _parcelMedia.value = null
            _estateCovenant.value = null
            _estateAccess.value = EstateAccessState()
            _estateSettings.value = EstateSettingsState()
            _telehubState.value = TelehubState()
            pathfindingHandler.reset()
            clearLandStatState()
            _parcelAllowsFly.value = true
            resetCombatStateInternal(clearLog = false)
            _mediaPlayback.value = MediaPlayback() // the old parcel's stream must not follow us
            if (isRegionCrossing) {
                retainFollowCamObjects(survivingFollowCamIds)
            } else {
                cancelAllGesturePlayback()
                clearScriptControlState()
                clearFollowCamState()
            }
            _cameraConstraintPlane.value = null
            mediaImpls.clear()
            clearMediaFrameQueue()
            clearGroupSessionReadiness()
            resetInventoryRepository()

            val _ = regionBorderMonitor.reset()
            if (initialPosition != null && initialPosition.size >= 3) {
                val pos = Vec3(initialPosition[0], initialPosition[1], initialPosition[2])
                _agentPosition.value = pos
                updateRegionBorderMonitor(pos)
            }
            AgentUpdateCoordinator.lookAtToYaw(initialLookAt)?.let(::applySessionBodyYaw)
            agentUpdateCoordinator.clearCameraPose()
            clearLookAtTargets()
            clearPointAtTargets()

            // A neighbour we already hold a circuit to is promoted: it has seen UseCircuitCode, so only the movement completes.
            val _ = resetAgentPauseState(rescheduleIfBackgrounded = false)
            val promoted = children.remove("$ip:$port")
            promoted?.job?.cancel()
            val fresh = promoted?.circuit ?: createCircuit(scope, ip, port)
            val done = CompletableDeferred<Unit>()
            movementDone = done
            val entryStartedAt = monotonicClock()
            drainCircuitJobs().forEach { it.cancel() }
            val previousLastSentAlwaysRun = lastSentAlwaysRun
            val previousCircuitCode = currentCircuitCode
            val previousSeedCapabilityConsumed = seedCapabilityConsumed
            val previousRegionSizeX = activeRegionSizeX
            val previousRegionSizeY = activeRegionSizeY
            val previousRegionHandshake = lastRegionHandshake
            lastRegionHandshake = null
            activeRegionSizeX = RegionInfo.sanitizeSizeMeters(regionSizeX)
                ?: promoted?.regionSizeX
                ?: RegionInfo.DEFAULT_SIZE_METERS
            activeRegionSizeY = RegionInfo.sanitizeSizeMeters(regionSizeY)
                ?: promoted?.regionSizeY
                ?: RegionInfo.DEFAULT_SIZE_METERS
            replaceCircuitAndResetTelemetry(fresh)
            currentCircuitCode = code
            lastRebindStartedAt = 0L
            seedCapabilityConsumed = false
            lastSentAlwaysRun = false
            if (promoted == null) fresh.start()
            // UNDISPATCHED: the flows do not replay, so we must be subscribed before the first packet can arrive.
            addCircuitJob(
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    fresh.messages.collect { rx ->
                        if (
                            _state.value == ConnectionState.RECONNECTING &&
                            circuit === fresh &&
                            fresh.lastReceivedOnCurrentSocketAt != 0L
                        ) {
                            _state.value = ConnectionState.CONNECTED
                            errorRecoveryManager?.clearActiveError()
                            syncAgentPauseOnConnected()
                            syncSimulatorAlwaysRun()
                            reconcileAttachmentLifecycle()
                            flushDeferredCofRemovals()
                        }
                        // Promoted neighbor circuits have already completed UseCircuitCode, so a
                        // RegionHandshake arriving before AgentMovementComplete must not immediately
                        // emit a duplicate CompleteAgentMovement (which causes OpenSim's Incoming
                        // Packets thread to block for 10s waiting for a second agent update).
                        // Genuine packet loss is still covered by reliable UDP resends and movementRetryJob.
                        dispatchRootCircuitMessage(fresh, rx, allowMovementRetry = promoted == null)
                    }
                },
            )
            addCircuitJob(
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    fresh.lost.collect {
                        if (
                            it == Msg.UseCircuitCode &&
                            !(lastTeleportRequest != null && teleportRetriesLeft > 0) &&
                            _state.value != ConnectionState.RECONNECTING &&
                            lastRebindStartedAt == 0L
                        ) {
                            _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = "The simulator did not answer the circuit request",
                                    typedReason = SessionNoticeReason.CircuitRequestUnanswered,
                                ),
                            )
                        }
                    }
                },
            )
            addCircuitJob(
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    fresh.pingTimeout.collect { missed ->
                        if (done.isCompleted && _state.value == ConnectionState.CONNECTED && circuit === fresh) {
                            errorRecoveryManager?.logTelemetry(
                                "session",
                                "PING_TIMEOUT",
                                "Simulator did not answer $missed consecutive keepalive pings",
                            )
                            circuitTimeoutSignal.trySend(fresh)
                        }
                    }
                },
            )
            // The region handshake may already have arrived while this simulator was only a neighbour: process it now.
            promoted?.handshake?.let { onMessage(it, allowMovementRetry = false) }
            // Snapshot and encode the initial AgentUpdate before sending CompleteAgentMovement so a
            // fast simulator AgentMovementComplete reply cannot overwrite _agentPosition / bodyYaw
            // before the arrival position and heading (e.g. from CrossedRegion) are transmitted.
            val identity = snapshotSessionIdentity() ?: return@withLock
            val initialSnapshot = currentAgentCameraSnapshot()
            val initialAgentUpdate = buildAgentUpdate(identity, initialSnapshot, effectiveControlFlags())
            val entryRootHandle = promoted?.handle ?: _region.value?.handle ?: 0L
            val initialChildUpdates =
                if (children.isNotEmpty()) {
                    children.values.map { child -> child to buildChildAgentUpdate(identity, initialSnapshot, child, entryRootHandle) }
                } else {
                    emptyList()
                }
            // Send initial child updates before CompleteAgentMovement so a fast simulator
            // AgentMovementComplete reply cannot trigger a newer child sendAgentUpdate() that
            // overtakes the arrival initialChildUpdates on neighbor circuits.
            for ((child, childUpdate) in initialChildUpdates) {
                child.circuit.send(childUpdate)
            }
            if (promoted == null) fresh.send(Messages.useCircuitCode(code, identity.sessionId, identity.agentId))
            fresh.send(Messages.completeAgentMovement(identity.agentId, identity.sessionId, code))
            fresh.send(initialAgentUpdate)
            agentUpdateCoordinator.recordSent(initialSnapshot)
            syncSimulatorAlwaysRun()
            val movementRetryDispatcher = currentCoroutineContext()[ContinuationInterceptor] ?: EmptyCoroutineContext
            val movementRetryJob = if (movementRetryIntervalMs > 0L) {
                scope.launch(movementRetryDispatcher) {
                    while (isActive && !done.isCompleted) {
                        delay(movementRetryIntervalMs)
                        if (!done.isCompleted && circuit === fresh && !tearingDown) {
                            val retryIdentity = snapshotSessionIdentity() ?: break
                            fresh.send(Messages.completeAgentMovement(retryIdentity.agentId, retryIdentity.sessionId, code))
                        }
                    }
                }
            } else {
                null
            }
            try {
                // If the destination already sent RegionHandshake we have entered it;
                // a busy region (welcome areas) may take longer than the shortened
                // arrival budget to finish movement. Extend once to the full
                // handshake budget instead of timing out and re-sending the teleport
                // into a region we are already in (which earns blocked_tport).
                var deadline = monotonicClock() + timeoutMs
                var extendedForHandshake = false
                while (true) {
                    val remaining = deadline - monotonicClock()
                    try {
                        withTimeout(remaining.coerceAtLeast(0L)) { done.await() }
                        break
                    } catch (e: TimeoutCancellationException) {
                        if (!extendedForHandshake && lastRegionHandshakeAt >= entryStartedAt) {
                            extendedForHandshake = true
                            deadline = monotonicClock() + handshakeTimeoutMs
                        } else {
                            throw e
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                fresh.close()
                drainCircuitJobs().forEach { it.cancel() }
                if (movementDone === done) movementDone = null
                // Go back to listening to the old simulator, if there was one.
                activeRegionSizeX = previousRegionSizeX
                activeRegionSizeY = previousRegionSizeY
                lastRegionHandshake = previousRegionHandshake
                demotedPreviousEntry?.let { prevEntry ->
                    prevEntry.heightmapOrNull?.let(heightmap::copyFrom) ?: heightmap.clear()
                    _terrainVersion.value = heightmap.version
                    prevEntry.sceneOrNull?.let(scene::replaceWorldObjectsFrom) ?: scene.clear()
                    coarse = prevEntry.coarseLocations
                    worldRegions.activeRootHandle = prevEntry.handle
                    val _ = worldRegions.remove(prevEntry.handle)
                    rebuildAggregatedNearby(detectTransitions = false)
                }
                val _ = attachmentStateReconciler.abortRegionTransition(attachmentTransitionEpoch)
                restorePreviousCircuit(
                    previous = previous,
                    previousLastSentAlwaysRun = previousLastSentAlwaysRun,
                    previousCircuitCode = previousCircuitCode,
                    previousSeedCapabilityConsumed = previousSeedCapabilityConsumed,
                )
                throw java.io.IOException("The simulator did not complete the handshake in ${timeoutMs / 1000.0} seconds".replace(".0 ", " "))
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    drainCircuitJobs().forEach { it.cancel() }
                    fresh.close()
                    if (movementDone === done) movementDone = null
                    val _ = attachmentStateReconciler.abortRegionTransition(attachmentTransitionEpoch)
                    val shouldRestorePrevious = restorePreviousOnCancel &&
                        previous != null &&
                        !tearingDown &&
                        _state.value != ConnectionState.DISCONNECTED &&
                        _state.value != ConnectionState.LOGGING_OUT
                    if (shouldRestorePrevious) {
                        activeRegionSizeX = previousRegionSizeX
                        activeRegionSizeY = previousRegionSizeY
                        lastRegionHandshake = previousRegionHandshake
                        demotedPreviousEntry?.let { prevEntry ->
                            prevEntry.heightmapOrNull?.let(heightmap::copyFrom) ?: heightmap.clear()
                            _terrainVersion.value = heightmap.version
                            prevEntry.sceneOrNull?.let(scene::replaceWorldObjectsFrom) ?: scene.clear()
                            coarse = prevEntry.coarseLocations
                            worldRegions.activeRootHandle = prevEntry.handle
                            val _ = worldRegions.remove(prevEntry.handle)
                            rebuildAggregatedNearby(detectTransitions = false)
                        }
                        restorePreviousCircuit(
                            previous = previous,
                            previousLastSentAlwaysRun = previousLastSentAlwaysRun,
                            previousCircuitCode = previousCircuitCode,
                            previousSeedCapabilityConsumed = previousSeedCapabilityConsumed,
                        )
                    } else {
                        previous?.close(sendCloseCircuit = true)
                        clearCircuitAndTelemetryIfCurrent(fresh)
                    }
                }
                throw ce
            } finally {
                movementRetryJob?.cancel()
            }
            withContext(NonCancellable) {
                val demotedPreviousCircuit = if (isRegionCrossing || promoted != null) {
                    previous?.takeIf { prev ->
                        prev !== fresh &&
                            prev.remote.let { remote ->
                                remote.address.hostAddress != ip || remote.port != port
                            }
                    }
                } else {
                    null
                }
                if (demotedPreviousCircuit == null) {
                    previous?.takeIf { it !== fresh }?.close(sendCloseCircuit = true)
                }
                if (previous != null) {
                    pruneDepartedRegionScriptPrompts(survivingPromptObjectIds)
                }
                if (departedRlvaObjectIds.isNotEmpty()) {
                    releaseRlvaObjectsAndDispatch(departedRlvaObjectIds)
                }
                attachmentTransitionScheduled = true
                scheduleRegionTransitionAttachmentReconcile(attachmentTransitionEpoch)
                val _ = resetAgentPauseState(rescheduleIfBackgrounded = true)
                // Ensure arrival child updates queued above transmit before tearing down departed child circuits.
                val stalledChildren = mutableSetOf<Circuit>()
                for ((child, _) in initialChildUpdates) {
                    if (!child.circuit.awaitSendQueueDrain(childCircuitFlushTimeoutMs)) {
                        stalledChildren += child.circuit
                    }
                }
                // Close departed child circuits locally without sending CloseCircuit: OpenSim ignores
                // CloseCircuit for child agents and tears them down via DisableSimulator; sending it during
                // a handoff can race with UpdateAgent on adjacent regions.
                closeChildren(
                    skipCloseCircuitFor = stalledChildren,
                    clearWorldRegions = !isRegionCrossing,
                    sendCloseCircuit = false,
                )
                // On region crossings and teleports to a promoted neighbour, OpenSim demotes the departed
                // root agent to a child agent on the existing UDP circuit. Retain it in children so
                // subsequent EnableSimulator or return handoffs reuse the circuit instead of colliding on
                // UseCircuitCode in Scene.AddNewAgent.
                if (demotedPreviousCircuit != null) {
                    demoteRootCircuitToChild(
                        circuit = demotedPreviousCircuit,
                        circuitCode = previousCircuitCode,
                        handle = previousHandle.takeIf { it != 0L },
                        regionSizeX = previousRegionSizeX,
                        regionSizeY = previousRegionSizeY,
                        handshake = previousRegionHandshake,
                    )
                }
                if (isRegionCrossing) {
                    val _ = rebalanceNeighborStorage(
                        hysteresisMeters = 0f,
                        sendUpdates = false,
                        resetTrimCap = true,
                    )
                    if (demotedPreviousEntry != null) {
                        worldRegions.notifyTerrainUpdated()
                    }
                }
                if (_state.value == ConnectionState.CONNECTED && !muteListSyncedFromServer) {
                    requestMuteListFromServer()
                }
                if (_state.value == ConnectionState.CONNECTED && !wornWearablesStore.isSyncedFromServer && wearablesRequestSent.compareAndSet(false, true)) {
                    circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                }
                _capabilities.value = emptyMap()
                _capabilitiesSettled.value = false
                _gridCapabilityProfile.value = capabilitySeparator.clearActiveCapabilities()
                eventQueueTelemetry.reset()
                lastEventQueueUrl = ""
                val canStartCaps = startCapabilities &&
                    !tearingDown &&
                    _state.value != ConnectionState.DISCONNECTED &&
                    _state.value != ConnectionState.LOGGING_OUT
                if (canStartCaps) {
                    startCaps(seedCapability)
                }
                // Clear teleportAskedAt and stamp arrivedAt only after child teardown, previous-root
                // demotion, and startCaps are complete so settleChildren() cannot race finalization.
                teleportAskedAt = 0
                arrivedAt = monotonicClock()
                processPendingChildren()
            }
            currentCoroutineContext().ensureActive()
        } finally {
            if (!attachmentTransitionScheduled) {
                val _ = attachmentStateReconciler.abortRegionTransition(attachmentTransitionEpoch)
            }
        }
    }
}

internal suspend fun ViewerSession.rebindActiveTransportCircuit(expectedCircuit: Circuit? = null): Circuit? = run {
    switchLock.withLock {
        if (tearingDown) return@withLock null
        if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) return@withLock null
        val root = circuit ?: return@withLock null
        if (expectedCircuit != null && root !== expectedCircuit) return@withLock null
        if (snapshotSessionIdentity() == null) return@withLock null
        val rebindStartedAt = monotonicClock()
        if (!root.rebindSafely(errorRecoveryManager, "ROOT_CIRCUIT_REBIND_FAILED", "Root UDP circuit rebind")) {
            return@withLock null
        }
        if (tearingDown) return@withLock null
        if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) return@withLock null
        if (circuit !== root) return@withLock null
        val identity = snapshotSessionIdentity() ?: return@withLock null
        lastRebindStartedAt = rebindStartedAt
        val shouldSendResume = synchronized(pauseLock) {
            if (_inForeground.value) {
                pauseTimerJob?.cancel()
                pauseTimerJob = null
                _agentPaused.value
            } else {
                if (!tearingDown && !_agentPaused.value && pauseTimerJob?.isActive != true && _state.value == ConnectionState.CONNECTED) {
                    pauseTimerJob = launchBackgroundPauseTimer()
                }
                false
            }
        }
        val code = currentCircuitCode.takeIf { it != 0 } ?: login?.circuitCode ?: 0
        val snapshot = currentAgentCameraSnapshot()
        val effectiveFlags = effectiveControlFlags()
        root.send(Messages.useCircuitCode(code, identity.sessionId, identity.agentId))
        if (shouldSendResume) {
            val serial = pauseSerial.incrementAndGet()
            root.send(Messages.agentResume(identity.agentId, identity.sessionId, serial))
            synchronized(pauseLock) {
                if (_inForeground.value) {
                    updateAgentPaused(false)
                }
            }
        }
        val throttleBps = activeThrottleBps()
        root.send(Messages.agentThrottle(identity.agentId, identity.sessionId, code, throttleBps))
        root.send(buildAgentUpdate(identity, snapshot, effectiveFlags))
        root.send(Messages.startPingCheck(pingSeq.incrementAndGet()))
        val rootHandle = currentRootRegionHandle()
        for ((childKey, child) in children) {
            val childRebound = child.circuit.rebindSafely(
                errorRecoveryManager = errorRecoveryManager,
                telemetryCode = "CHILD_CIRCUIT_REBIND_FAILED",
                failureContext = "Child UDP circuit $childKey rebind",
                details = mapOf("child" to childKey),
            )
            if (childRebound) {
                child.circuit.send(Messages.useCircuitCode(child.circuitCode, identity.sessionId, identity.agentId))
                child.circuit.send(Messages.agentThrottle(identity.agentId, identity.sessionId, child.circuitCode, throttleBps))
                child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle))
                child.circuit.send(Messages.startPingCheck(pingSeq.incrementAndGet()))
            } else {
                val _ = errorRecoveryManager?.logTelemetry(
                    "session",
                    "CHILD_CIRCUIT_REBIND_SKIPPED",
                    "Skipped child UDP circuit $childKey after rebind failure",
                    mapOf("child" to childKey),
                )
            }
        }
        agentUpdateCoordinator.recordSent(snapshot)
        evictIdleHttpConnections()
        val seed = currentSeedCapability
        val existingCaps = _capabilities.value
        when {
            existingCaps.isNotEmpty() -> {
                // Keep already-resolved region capabilities on handover: Second Life's seed_capability
                // URL is single-use and re-POSTing it returns HTTP 404. Always restart the EventQueue
                // supervisor against the existing EventQueueGet URL (preserving lastEventQueueAck) so
                // any in-flight long-poll stuck on a half-open socket from the old network interface is
                // cancelled immediately instead of stalling TeleportFinish past teleportTimeoutMs.
                if (existingCaps.containsKey("EventQueueGet")) {
                    startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
                }
            }

            seed.isNotBlank() && !seedCapabilityConsumed -> {
                // Cancel any in-flight initial seed fetch stuck on a stale socket from the old
                // network interface and restart it immediately. Single-use seed semantics are
                // preserved because seedCapabilityConsumed is still false.
                startCaps(seed, preserveEnvironment = true)
            }
        }
        root
    }
}

private fun ViewerSession.restorePreviousCircuit(
    previous: Circuit?,
    previousLastSentAlwaysRun: Boolean,
    previousCircuitCode: Int,
    previousSeedCapabilityConsumed: Boolean,
) {
    replaceCircuitAndResetTelemetry(previous)
    lastSentAlwaysRun = previousLastSentAlwaysRun
    currentCircuitCode = previousCircuitCode
    seedCapabilityConsumed = previousSeedCapabilityConsumed
    val restoredJobs = if (previous != null) {
        listOf(
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                previous.messages.collect { rx ->
                    if (
                        _state.value == ConnectionState.RECONNECTING &&
                        circuit === previous &&
                        previous.lastReceivedOnCurrentSocketAt != 0L
                    ) {
                        _state.value = ConnectionState.CONNECTED
                        errorRecoveryManager?.clearActiveError()
                        syncAgentPauseOnConnected()
                        syncSimulatorAlwaysRun()
                        reconcileAttachmentLifecycle()
                        flushDeferredCofRemovals()
                    }
                    dispatchRootCircuitMessage(previous, rx)
                }
            },
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                previous.timedOut.collect { circuitTimeoutSignal.trySend(previous) }
            },
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                previous.pingTimeout.collect { missed ->
                    if (_state.value == ConnectionState.CONNECTED && circuit === previous) {
                        errorRecoveryManager?.logTelemetry(
                            "session",
                            "PING_TIMEOUT",
                            "Simulator did not answer $missed consecutive keepalive pings",
                        )
                        circuitTimeoutSignal.trySend(previous)
                    }
                }
            },
        )
    } else {
        emptyList()
    }
    replaceCircuitJobs(restoredJobs).forEach { it.cancel() }
    if (previous != null && !tearingDown && _state.value == ConnectionState.CONNECTED) {
        val _ = resetAgentPauseState(rescheduleIfBackgrounded = true)
    }
}

internal suspend fun ViewerSession.submitTransportRecovery(
    trigger: TransportRecoveryTrigger,
    targetCircuit: Circuit?,
) {
    if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) return
    val workerJob = launchOrJoinTransportRecovery(trigger, targetCircuit)
    workerJob.join()
}

private fun ViewerSession.launchOrJoinTransportRecovery(
    trigger: TransportRecoveryTrigger,
    targetCircuit: Circuit?,
): Job = run {
    synchronized(transportRecoveryJobLock) {
        val isOnline = errorRecoveryManager?.isOnline?.value ?: networkMonitor?.isOnline?.value ?: true
        transportRecoveryCoordinator.enqueue(
            trigger = trigger,
            targetCircuit = targetCircuit,
            allowInterrupt = isOnline,
        )
        val existing = transportRecoveryJob
        if (existing != null && existing.isActive) {
            return@synchronized existing
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = currentCoroutineContext()[Job]
            try {
                while (true) {
                    transportRecoveryCoordinator.drainPending(::executeTransportRecoveryCycle)
                    val done = synchronized(transportRecoveryJobLock) {
                        if (
                            transportRecoveryCoordinator.hasPending() &&
                            (_state.value == ConnectionState.CONNECTED || _state.value == ConnectionState.RECONNECTING)
                        ) {
                            false
                        } else {
                            if (transportRecoveryJob === selfJob) {
                                transportRecoveryJob = null
                            }
                            true
                        }
                    }
                    if (done) break
                }
                reconcileAttachmentLifecycle()
                flushDeferredCofRemovals()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Exception) {
                transportRecoveryCoordinator.reset()
                val _ = errorRecoveryManager?.logTelemetry(
                    "session",
                    "TRANSPORT_RECOVERY_FAILED",
                    "Transport recovery failed with ${t::class.simpleName ?: "Exception"}: ${t.message ?: "unknown error"}",
                )
                if (_state.value == ConnectionState.RECONNECTING && !tearingDown) {
                    teardown(preserveVoiceIntent = true)
                    val _ = _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
                }
            } finally {
                synchronized(transportRecoveryJobLock) {
                    if (transportRecoveryJob === selfJob) {
                        transportRecoveryJob = null
                    }
                }
            }
        }
        transportRecoveryJob = job
        val _ = job.start()
        job
    }
}

internal fun ViewerSession.isTransportRecoveryRunning(): Boolean = run {
    synchronized(transportRecoveryJobLock) {
        transportRecoveryCoordinator.isActive ||
            transportRecoveryCoordinator.hasPending() ||
            transportRecoveryJob?.isActive == true
    }
}

internal fun ViewerSession.forceOrphanedReconnectingForTesting() {
    val jobToCancel = synchronized(transportRecoveryJobLock) {
        transportRecoveryJob.also { transportRecoveryJob = null }
    }
    jobToCancel?.cancel()
    transportRecoveryCoordinator.reset()
    _state.value = ConnectionState.RECONNECTING
}

private suspend fun ViewerSession.executeTransportRecoveryCycle(
    trigger: TransportRecoveryTrigger,
    targetCircuit: Circuit?,
): TransportRecoveryCycleResult {
    if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) {
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    val initialCircuit = circuit ?: return TransportRecoveryCycleResult.DISCONNECTED
    if (targetCircuit != null && initialCircuit !== targetCircuit) {
        return TransportRecoveryCycleResult.RECOVERED
    }

    if (trigger == TransportRecoveryTrigger.WATCHDOG) {
        val recovery = errorRecoveryManager
        if (recovery == null) {
            teardown(preserveVoiceIntent = true)
            _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
            return TransportRecoveryCycleResult.DISCONNECTED
        }
        _state.value = ConnectionState.RECONNECTING
        if (!recovery.isOnline.value) {
            transportRecoveryCoordinator.awaitOnlineForRecovery(silenceTimeoutMs, recovery.isOnline, _state, wakeOnConnected = true)
        }
        if (transportRecoveryCoordinator.shouldInterruptActiveProbe()) {
            return TransportRecoveryCycleResult.INTERRUPTED
        }
        if (_state.value == ConnectionState.CONNECTED) {
            return TransportRecoveryCycleResult.RECOVERED
        }
        if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
            return TransportRecoveryCycleResult.DISCONNECTED
        }
        if (recovery.isOnline.value) {
            for (attempt in 1..2) {
                if (_state.value == ConnectionState.CONNECTED) {
                    return TransportRecoveryCycleResult.RECOVERED
                }
                if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                    return TransportRecoveryCycleResult.DISCONNECTED
                }
                val _ = recovery.logTelemetry(
                    "session",
                    "CIRCUIT_TIMEOUT_ATTEMPT",
                    "Reconnecting to region simulator (attempt $attempt/2)",
                    mapOf("attempt" to attempt),
                )
                val probed = rebindActiveTransportCircuit(expectedCircuit = targetCircuit)
                if (probed == null) {
                    val live = circuit
                    if (live == null || _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                        return TransportRecoveryCycleResult.DISCONNECTED
                    }
                    if (targetCircuit != null && live !== targetCircuit && !live.isClosed) {
                        markTransportRecovered()
                        return TransportRecoveryCycleResult.RECOVERED
                    }
                } else {
                    val deadline = lastRebindStartedAt + reconnectProbeMs
                    while (
                        !transportRecoveryCoordinator.shouldInterruptActiveProbe() &&
                        monotonicClock() < deadline &&
                        _state.value == ConnectionState.RECONNECTING &&
                        circuit === probed &&
                        probed.lastReceivedOnCurrentSocketAt == 0L
                    ) {
                        delay(50)
                    }
                }
                if (transportRecoveryCoordinator.shouldInterruptActiveProbe()) {
                    return TransportRecoveryCycleResult.INTERRUPTED
                }
                if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
                    return TransportRecoveryCycleResult.DISCONNECTED
                }
                if (probed != null) {
                    val live = circuit
                    if (live !== probed) {
                        if (live == null || live.isClosed) {
                            return TransportRecoveryCycleResult.DISCONNECTED
                        }
                        markTransportRecovered()
                        return TransportRecoveryCycleResult.RECOVERED
                    }
                    if (probed.lastReceivedOnCurrentSocketAt != 0L) {
                        markTransportRecovered()
                        val _ = recovery.logTelemetry(
                            "session",
                            "CIRCUIT_TIMEOUT_SUCCESS",
                            "Reconnected to region simulator",
                        )
                        return TransportRecoveryCycleResult.RECOVERED
                    }
                }
                if (_state.value == ConnectionState.CONNECTED) {
                    return TransportRecoveryCycleResult.RECOVERED
                }
                if (!recovery.isOnline.value) break
            }
        }
        if (_state.value == ConnectionState.CONNECTED) {
            return TransportRecoveryCycleResult.RECOVERED
        }
        val liveAfterAttempts = circuit
        if (targetCircuit != null && liveAfterAttempts !== targetCircuit) {
            if (liveAfterAttempts == null || liveAfterAttempts.isClosed) {
                return TransportRecoveryCycleResult.DISCONNECTED
            }
            markTransportRecovered()
            return TransportRecoveryCycleResult.RECOVERED
        }
        if (_state.value != ConnectionState.DISCONNECTED && _state.value != ConnectionState.LOGGING_OUT) {
            val _ = recovery.logTelemetry(
                "session",
                "CIRCUIT_TIMEOUT_EXHAUSTED",
                "Simulator did not respond after bounded watchdog recovery",
            )
            teardown(preserveVoiceIntent = true)
            _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
        }
        return TransportRecoveryCycleResult.DISCONNECTED
    }

    // HANDOVER or MANUAL trigger: if offline, wait up to silenceTimeoutMs for connectivity
    // validation before probing; once online, rebind once, probe on the current socket, and if
    // silent enter RECONNECTING for one follow-up probe before escalating to a clean disconnect.
    val onlineFlow = errorRecoveryManager?.isOnline ?: networkMonitor?.isOnline
    if (onlineFlow != null && !onlineFlow.value) {
        awaitOnlineForTransportRecovery(trigger, onlineFlow)?.let { return it }
    }
    val probed = rebindActiveTransportCircuit()
    if (probed == null) {
        escalateFailedTransportRebind(
            trigger = trigger,
            reason = "Failed to rebind active transport circuit; escalating to full reconnect",
        )
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    val deadline = lastRebindStartedAt + reconnectProbeMs
    while (
        !transportRecoveryCoordinator.shouldInterruptActiveProbe() &&
        monotonicClock() < deadline &&
        (_state.value == ConnectionState.CONNECTED || _state.value == ConnectionState.RECONNECTING) &&
        circuit === probed &&
        probed.lastReceivedOnCurrentSocketAt == 0L
    ) {
        delay(50)
    }
    if (transportRecoveryCoordinator.shouldInterruptActiveProbe()) {
        return TransportRecoveryCycleResult.INTERRUPTED
    }
    if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) {
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    val liveAfterFirstProbe = circuit
    if (liveAfterFirstProbe !== probed) {
        if (liveAfterFirstProbe == null || liveAfterFirstProbe.isClosed) {
            return TransportRecoveryCycleResult.DISCONNECTED
        }
        markTransportRecovered()
        return TransportRecoveryCycleResult.RECOVERED
    }
    if (probed.lastReceivedOnCurrentSocketAt != 0L) {
        markTransportRecovered()
        return TransportRecoveryCycleResult.RECOVERED
    }

    // Simulator did not respond on the rebound socket: enter RECONNECTING, try one quick
    // follow-up probe (waiting for connectivity first if offline), and otherwise tear down
    // cleanly for a full login reconnect.
    _state.value = ConnectionState.RECONNECTING
    if (onlineFlow != null && !onlineFlow.value) {
        awaitOnlineForTransportRecovery(trigger, onlineFlow)?.let { return it }
    }
    val retryProbed = rebindActiveTransportCircuit()
    if (retryProbed != null) {
        val retryDeadline = lastRebindStartedAt + reconnectProbeMs
        while (
            !transportRecoveryCoordinator.shouldInterruptActiveProbe() &&
            monotonicClock() < retryDeadline &&
            _state.value == ConnectionState.RECONNECTING &&
            circuit === retryProbed &&
            retryProbed.lastReceivedOnCurrentSocketAt == 0L
        ) {
            delay(50)
        }
    }
    if (transportRecoveryCoordinator.shouldInterruptActiveProbe()) {
        return TransportRecoveryCycleResult.INTERRUPTED
    }
    if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    if (retryProbed == null) {
        escalateFailedTransportRebind(
            trigger = trigger,
            reason = "Failed to rebind active transport circuit on retry; escalating to full reconnect",
        )
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    val liveAfterRetry = circuit
    if (liveAfterRetry !== retryProbed) {
        if (liveAfterRetry == null || liveAfterRetry.isClosed) {
            return TransportRecoveryCycleResult.DISCONNECTED
        }
        markTransportRecovered()
        return TransportRecoveryCycleResult.RECOVERED
    }
    if (retryProbed.lastReceivedOnCurrentSocketAt != 0L || _state.value == ConnectionState.CONNECTED) {
        markTransportRecovered()
        return TransportRecoveryCycleResult.RECOVERED
    }
    escalateFailedTransportRebind(
        trigger = trigger,
        reason = "Simulator did not answer after network handover; escalating to full reconnect",
    )
    return TransportRecoveryCycleResult.DISCONNECTED
}

private fun ViewerSession.markTransportRecovered() {
    if (_state.value == ConnectionState.RECONNECTING) {
        _state.value = ConnectionState.CONNECTED
        errorRecoveryManager?.clearActiveError()
        syncAgentPauseOnConnected()
        syncSimulatorAlwaysRun()
        reconcileAttachmentLifecycle()
    }
}

private suspend fun ViewerSession.escalateFailedTransportRebind(
    trigger: TransportRecoveryTrigger,
    reason: String,
) {
    if (
        !tearingDown &&
        (_state.value == ConnectionState.CONNECTED || _state.value == ConnectionState.RECONNECTING)
    ) {
        val _ = errorRecoveryManager?.logTelemetry(
            "session",
            if (trigger == TransportRecoveryTrigger.MANUAL) "MANUAL_RECONNECT_ESCALATED" else "HANDOVER_RECONNECT_ESCALATED",
            reason,
        )
        teardown(preserveVoiceIntent = true)
        val _ = _notices.tryEmit(ViewerNotice.Disconnected("The simulator stopped responding"))
    }
}

private suspend fun ViewerSession.awaitOnlineForTransportRecovery(
    trigger: TransportRecoveryTrigger,
    onlineFlow: StateFlow<Boolean>,
): TransportRecoveryCycleResult? {
    transportRecoveryCoordinator.awaitOnlineForRecovery(silenceTimeoutMs, onlineFlow, _state)
    if (transportRecoveryCoordinator.shouldInterruptActiveProbe()) return TransportRecoveryCycleResult.INTERRUPTED
    if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) {
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    if (!onlineFlow.value) {
        escalateFailedTransportRebind(trigger, "Device remained offline past silence timeout; escalating to full reconnect")
        return TransportRecoveryCycleResult.DISCONNECTED
    }
    return null
}

internal fun ViewerSession.cancelActiveCapsJob() {
    synchronized(capsJobLock) {
        val _ = capsGeneration.incrementAndGet()
        capsJob?.cancel()
        capsJob = null
    }
}

internal fun ViewerSession.cancelVoiceRegionEntryJob() {
    synchronized(capsJobLock) {
        val _ = voiceRegionEntryGeneration.incrementAndGet()
        voiceRegionEntryJob?.cancel()
        voiceRegionEntryJob = null
    }
}

internal fun ViewerSession.launchVoiceRegionEntry(
    expectedVoiceEntryGen: Long,
    seed: String,
    prefetchedFeatures: Map<String, Any?>?,
    featuresCapUrl: String?,
) {
    // Launch on session scope rather than capsJob so handover rebinds and
    // EventQueue restarts with reuseExistingCaps=true cannot cancel voice setup.
    val launched = scope.launch(start = CoroutineStart.LAZY) {
        voice.onRegionEntered(
            seedUrl = seed,
            prefetchedFeatures = prefetchedFeatures,
            featuresCapUrl = featuresCapUrl,
            seedAlreadyFetched = true,
        )
    }
    val shouldStart = synchronized(capsJobLock) {
        if (voiceRegionEntryGeneration.get() == expectedVoiceEntryGen &&
            _state.value != ConnectionState.DISCONNECTED &&
            _state.value != ConnectionState.LOGGING_OUT
        ) {
            voiceRegionEntryJob?.cancel()
            voiceRegionEntryJob = launched
            true
        } else {
            launched.cancel()
            false
        }
    }
    if (shouldStart) {
        val _ = launched.start()
    }
}
