package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_CAP_REFRESHES
import app.linkpoint.core.ViewerSession.Companion.MAX_SEED_GONE_PROBES
import app.linkpoint.core.ViewerSession.Companion.MAX_SEED_TRANSIENT_RETRIES
import app.linkpoint.core.ViewerSession.Companion.SEED_FETCH_MAX_BACKOFF_MS
import app.linkpoint.core.ViewerSession.GroupSessionTransport
import app.linkpoint.core.ViewerSession.PendingInventoryCreation
import app.linkpoint.core.ViewerSession.TeleportProtocolStage
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.BanLineKind
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.RlvaEffect
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.put
import java.util.UUID
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext

internal class ViewerSessionTeleportHandler(
    private val session: ViewerSession,
) {
    suspend fun connect(result: LoginResult, grid: Grid? = null, isAutoReconnect: Boolean = false) {
        with(session) {
            check(_state.value == ConnectionState.DISCONNECTED) { "Already connected" }
            lastDisconnectWasKickBacking = false
            _state.value = ConnectionState.CONNECTING
            lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
            appearanceBakeCoordinator.onDisconnected()
            cancelActiveCapsJob()
            cancelVoiceRegionEntryJob()
            resetEnvironmentState()
            _viewerTime.value = null
            cancelProfileWaits()
            materialWriter.clear()
            materialEditInFlight = false
            legacyMaterialEditInFlight = false
            resetPresenceState()
            val baselineProfile = if (grid != null) {
                resetVoiceForGrid(grid.key)
                capabilitySeparator.switchGrid(grid, resetTargetSessionCaps = true)
            } else {
                capabilitySeparator.clearActiveCapabilities()
            }
            val targetGridKey = normalizeGridKey(grid)
            currentGridKey = targetGridKey
            _capabilities.value = emptyMap()
            _capabilitiesSettled.value = false
            clearGroupSessionReadiness()
            _gridCapabilityProfile.value = baselineProfile
            _chat.value = emptyList()
            _region.value = null
            activeRegionSizeX = RegionInfo.DEFAULT_SIZE_METERS
            activeRegionSizeY = RegionInfo.DEFAULT_SIZE_METERS
            _balance.value = null
            scene.clear()
            heightmap.clear()
            _terrainVersion.value = heightmap.version
            clearParcelOverlayState()
            _waterPrims.value = emptyMap()
            waterPrimTracker.clear()
            displayNameCache.clear()
            avatarNamesDirty.set(false)
            _avatarNames.value = emptyMap()
            synchronized(avatarGroupsLock) {
                avatarGroupsBacking.clear()
                _avatarGroups.value = emptyMap()
            }
            setDisplayNameWait?.cancel()
            setDisplayNameWait = null
            _groups.value = emptyList()
            _parcel.value = null
            _parcelOverlay.value = ParcelOverlayGrid.EMPTY
            _offers.value = emptyList()
            _resolvedLures.value = emptyList()
            _outgoingFriendRequests.value = emptySet()
            _dialogs.value = emptyList()
            _meanCollisions.value = emptyList()
            meanCollisionCooldowns.clear()
            _parcelMedia.value = null
            _mediaPlayback.value = MediaPlayback()
            _mapServerUrl.value = result.mapServerUrl
            webProfileCredentials = result.webProfileCredentials
            webProfileCookie = null
            _hasProfileFeedSupport.value = result.webProfileCredentials != null
            mediaImpls.clear()
            clearMediaFrameQueue()
            offlineMsgsFetched.set(false)
            seenOfflineImKeys.clear()
            serverDmFetched.set(false)
            cancelAndClearServerDmHistory()
            inventoryCallbackSeq.set(1L)
            pendingCreations.forEach { it.deferred?.cancel() }
            pendingCreations.clear()
            pendingInventoryUpdates.forEach { it.deferred.cancel() }
            pendingInventoryUpdates.clear()
            pendingDeRezFolders.clear()
            inFlightFolderFetches.clear()
            resetSharedSessionState(uploadCancelReason = "Session reset during connect.")
            resetEventQueueAndTeleportState()
            try {
                login = result
                val initialMax = result.agentAccessMax
                val initialCurrent = when {
                    result.agentAccess != null && initialMax != null && result.agentAccess.level > initialMax.level -> initialMax
                    else -> result.agentAccess
                }
                _accountMaturity.value = AccountMaturityState(
                    current = initialCurrent,
                    maxAllowed = initialMax,
                    serverBacked = initialCurrent != null || initialMax != null,
                    canUpdate = false,
                )
                val parsedAgentId = UUID.fromString(result.agentId)
                val parsedSessionId = UUID.fromString(result.sessionId)
                agentIdBacking = parsedAgentId
                sessionIdBacking = parsedSessionId
                secureSessionId = runCatching { UUID.fromString(result.secureSessionId) }.getOrDefault(Messages.NULL_UUID)
                // U-10/U-62: the voice session needs our id to recognise a
                // moderator-mute aimed at us, and the current
                // voice-processing settings to hand the engine at join.
                voice.localAgentId = parsedAgentId
                voice.voiceProcessingSettings = { _voiceProcessingSettings.value }
                names[agentId] = result.fullName
                knownNamesDirty.set(false)
                _knownNames.value = names.toMap()
                val cachedMutes = muteCacheStore.load(agentId)
                applyMuteEntries(cachedMutes?.entries.orEmpty(), persistToCache = false)
                restoreNotificationsForAgent(agentId)
                val matchingSnapshot = synchronized(reconnectSnapshotLock) {
                    val existing = reconnectSnapshot
                    if (existing != null && existing.agentId == agentId && existing.gridKey == targetGridKey) {
                        pendingGroupRejoinIds = existing.groupSessionOrder.takeLast(MAX_ACTIVE_GROUP_SESSIONS)
                        existing
                    } else {
                        reconnectSnapshot = null
                        pendingGroupRejoinIds = emptyList()
                        null
                    }
                }
                if (matchingSnapshot != null) {
                    _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.fromSnapshot(matchingSnapshot)
                    _presenceConfig.update { it.copy(status = matchingSnapshot.presenceStatus) }
                    syncEffectiveDoNotDisturb()
                    _chat.value = matchingSnapshot.imChat
                    _groupChat.value = matchingSnapshot.groupChat
                    _conferenceSessions.value = matchingSnapshot.conferenceSessions
                    _conferenceChat.value = matchingSnapshot.conferenceChat
                    _groupNotices.value = matchingSnapshot.groupNotices
                    _unreadNoticeCount.value = matchingSnapshot.unreadNoticeCount
                    _unreadGroupNoticeCounts.value = matchingSnapshot.unreadGroupNoticeCounts
                    synchronized(unreadCursorLock) {
                        imReadCursorIds.clear()
                        imReadCursorIds.putAll(matchingSnapshot.imReadCursorIds)
                        groupChatReadCursorIds.clear()
                        groupChatReadCursorIds.putAll(matchingSnapshot.groupChatReadCursorIds)
                        conferenceReadCursorIds.clear()
                        conferenceReadCursorIds.putAll(matchingSnapshot.conferenceReadCursorIds)
                    }
                    recomputeChatUnreadState()
                } else {
                    _reconnectSnapshotActive.value = false
                    _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.EMPTY
                }
                clearTypingPeers()
                resetOutgoingTypingState()
                val rootFolderId = result.inventoryRootId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val libraryRootFolderId = result.libraryRootId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val libraryOwnerUuid = result.libraryOwnerId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                val initialFolders = LinkedHashMap<UUID, InventoryFolder>(
                    result.inventorySkeleton.size + result.librarySkeleton.size,
                ).apply {
                    for (folder in result.inventorySkeleton) {
                        put(folder.id, folder)
                    }
                    for (folder in result.librarySkeleton) {
                        putIfAbsent(folder.id, folder)
                    }
                }
                updateInventoryState { st, index ->
                    index.clear()
                    folderAccessOrder.clear()
                    activeSubtreePrefetchPinCounts.clear()
                    lastOpenedFolderId = null
                    InventoryState(
                        rootId = rootFolderId,
                        folders = initialFolders,
                        libraryRootId = libraryRootFolderId,
                        libraryOwnerId = libraryOwnerUuid,
                        userProtectedFolderIds = st.userProtectedFolderIds,
                    )
                }
                recordKnownInventoryIds(
                    buildList {
                        if (rootFolderId != null) add(rootFolderId)
                        if (libraryRootFolderId != null) add(libraryRootFolderId)
                        result.inventorySkeleton.forEach { add(it.id) }
                        result.librarySkeleton.forEach { add(it.id) }
                        result.activeGestures.forEach { (itemId, _) -> add(itemId) }
                    },
                )
                _activeGestures.value = result.activeGestures.map { (itemId, assetId) ->
                    ActiveGesture(itemId = itemId, assetId = assetId)
                }
                _friends.value = result.buddies.mapNotNull { b ->
                    runCatching { Friend(UUID.fromString(b.id), null, null, b.rightsGiven, b.rightsHas) }.getOrNull()
                }
                enterSimulator(
                    result.simIp,
                    result.simPort,
                    result.seedCapability,
                    startCapabilities = false,
                    regionSizeX = result.regionSizeX,
                    regionSizeY = result.regionSizeY,
                )
                regionHandoffCoordinator.recordActiveDestination(
                    RegionHandoffTarget(result.simIp, result.simPort, result.seedCapability),
                )
                loginTimestampSecBacking = (clock() / 1000L).coerceAtLeast(0L)
                _state.value = ConnectionState.CONNECTED
                agentIdBacking?.let { lslBridge.onSessionConnected(it) }
                if (matchingSnapshot != null) {
                    val clearedSnapshot = synchronized(reconnectSnapshotLock) {
                        if (reconnectSnapshot === matchingSnapshot) {
                            reconnectSnapshot = null
                            true
                        } else {
                            false
                        }
                    }
                    if (clearedSnapshot) {
                        _reconnectSnapshotActive.value = false
                    }
                }
                syncSimulatorAlwaysRun()
                val _ = resetAgentPauseState(rescheduleIfBackgrounded = false)
                syncAgentPauseOnConnected(
                    immediateBackgroundPause = isAutoReconnect || matchingSnapshot != null,
                    syncPresence = false,
                )
                val rlvCh = Channel<RlvaEffect>(Channel.UNLIMITED)
                rlvaSharedEffectsChannel = rlvCh
                addSessionJob(scope.launch { processRlvaSharedEffectsLoop(rlvCh) })
                requestMuteListFromServer()
                val initialSync = wornWearablesStore.resolveInitialSyncAction {
                    wearablesRequestSent.compareAndSet(false, true)
                }
                if (initialSync.sendWearablesRequest) {
                    circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                } else if (initialSync.triggerDeferredWearablesSync) {
                    appearanceBakeCoordinator.requestLegacySyncIfNotSsa()
                }
                _agentUpdateCycleProgress.update { it.copy(active = true) }
                val agentUpdateJob = scope.launch { agentUpdateLoop() }
                val _ = agentUpdateJob.invokeOnCompletion {
                    _agentUpdateCycleProgress.update { it.copy(active = false) }
                }
                addSessionJob(agentUpdateJob)
                _watchdogCycleProgress.update { it.copy(active = true) }
                val watchdogJob = scope.launch { watchdog() }
                val _ = watchdogJob.invokeOnCompletion {
                    _watchdogCycleProgress.update { it.copy(active = false) }
                }
                addSessionJob(watchdogJob)
                requestNames(_friends.value.map { it.id })
                circuit?.send(Messages.moneyBalanceRequest(agentId, sessionId))
                replayPresenceAnimationsIfNeeded()
                evaluateBackgroundAutoAwayIfConnected()
                syncPresenceInactivityMonitor()
                // Start capabilities after CONNECTED and session jobs are registered so an immediate
                // permanent seed error cannot tear down the session before connect() finishes.
                startCaps(result.seedCapability)
            } catch (e: Throwable) {
                teardown(preserveVoiceIntent = true)
                throw e
            }
        }
    }

    fun nextInventoryCallbackId(): Long {
        with(session) {
            val next = inventoryCallbackSeq.getAndIncrement() and 0xFFFFFFFFL
            return if (next == 0L) (inventoryCallbackSeq.getAndIncrement() and 0xFFFFFFFFL).coerceAtLeast(1L) else next
        }
    }

    fun registerPendingCreation(entry: PendingInventoryCreation) {
        with(session) {
            pendingCreations += entry
            while (pendingCreations.size > 64) {
                pendingCreations.removeAt(0)
            }
        }
    }

    fun registerPendingInventoryUpdate(entry: PendingInventoryUpdate) {
        with(session) {
            pendingInventoryUpdates += entry
            while (pendingInventoryUpdates.size > 64) {
                pendingInventoryUpdates.removeAt(0)
            }
        }
    }

    fun resolveLiveInventoryDelivery(
        folders: List<InventoryFolder>,
        items: List<InventoryItem>,
        callbackIds: List<Long>,
        transactionId: UUID,
    ) {
        with(session) {
            val replaceIds = LinkedHashSet<UUID>()
            val matchedCompletions = ArrayList<Pair<CompletableDeferred<InventoryItem>, InventoryItem>>()
            for ((index, item) in items.withIndex()) {
                val cbId = callbackIds.getOrNull(index) ?: 0L
                val matchedCreation = pendingCreations.firstOrNull { pending ->
                    (cbId != 0L && pending.callbackId == cbId) ||
                        (transactionId != Messages.NULL_UUID && pending.transactionId == transactionId)
                }
                if (matchedCreation != null) {
                    pendingCreations.remove(matchedCreation)
                    if (matchedCreation.syntheticItemId != Messages.NULL_UUID && matchedCreation.syntheticItemId != item.id) {
                        replaceIds += matchedCreation.syntheticItemId
                    }
                    matchedCreation.deferred?.let { matchedCompletions += it to item }
                }
                val matchedUpdate = pendingInventoryUpdates.firstOrNull { pending ->
                    (cbId != 0L && pending.callbackId == cbId) ||
                        (transactionId != Messages.NULL_UUID && pending.transactionId == transactionId) ||
                        (item.id == pending.itemId && item.assetId == pending.expectedAssetId)
                }
                if (matchedUpdate != null) {
                    pendingInventoryUpdates.remove(matchedUpdate)
                    matchedCompletions += matchedUpdate.deferred to item
                }
            }
            mergeLiveInventoryUpdate(
                folders = folders,
                items = items,
                replaceItemIds = replaceIds,
            )
            for ((deferred, item) in matchedCompletions) {
                val _ = deferred.complete(item)
            }
        }
    }

    fun markInventoryFolderStale(vararg folderIds: UUID?) {
        with(session) {
            val toInvalidate = folderIds.filterNotNull().filter { it != Messages.NULL_UUID }.toSet()
            if (toInvalidate.isEmpty()) return
            updateInventoryState { st, _ ->
                if (toInvalidate.none { it in st.loaded }) st else st.copy(loaded = st.loaded - toInvalidate)
            }
        }
    }

    fun clearPendingNoCopyRezzes() {
        with(session) {
            val entries = pendingNoCopyRezzes.values.toList()
            pendingNoCopyRezzes.clear()
            for (entry in entries) {
                entry.reconcileJob.cancel()
            }
        }
    }

    fun clearPendingNoCopyRezzesForFolders(folderIds: Collection<UUID>, callerJob: Job? = null) {
        with(session) {
            if (folderIds.isEmpty() || pendingNoCopyRezzes.isEmpty()) return
            val refreshed = folderIds.toSet()
            for ((itemId, entry) in pendingNoCopyRezzes.entries) {
                if (entry.parentId in refreshed && pendingNoCopyRezzes.remove(itemId, entry)) {
                    if (!entry.inReconcileFetch && entry.reconcileJob !== callerJob) {
                        entry.reconcileJob.cancel()
                    }
                }
            }
        }
    }

    fun scheduleNoCopyRezReconcile(resolved: InventoryItem) {
        with(session) {
            val itemId = resolved.id
            val parentId = resolved.parentId
            markInventoryFolderStale(parentId)
            lateinit var entry: PendingNoCopyRez
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val delayMs = noCopyRezReconcileDelayMs
                    if (delayMs > 0L) {
                        delay(delayMs)
                    }
                    if (state.value == ConnectionState.CONNECTED && parentId != Messages.NULL_UUID) {
                        entry.inReconcileFetch = true
                        fetchInventoryFolder(parentId, force = true)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // Best-effort reconciliation; parent folder remains marked stale for UI/manual retry.
                } finally {
                    val _ = pendingNoCopyRezzes.remove(itemId, entry)
                }
            }
            entry = PendingNoCopyRez(
                itemId = itemId,
                parentId = parentId,
                reconcileJob = job,
            )
            pendingNoCopyRezzes.put(itemId, entry)?.reconcileJob?.cancel()
            val _ = job.start()
        }
    }

    fun sendTeleportRequest(msg: Outgoing) {
        with(session) {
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
    }

    private fun armTeleportDeadline(attempt: Long?) {
        with(session) {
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
                    }
                }
            }
        }
    }

    fun startTeleportSession(
        destination: String,
        presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    ): TeleportSessionState = with(session) {
        startTeleportSessionInternal(
            destination = destination,
            presentationMode = presentationMode,
            fromAutoRetry = false,
        )
    }

    private fun startTeleportSessionInternal(
        destination: String,
        presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
        fromAutoRetry: Boolean = false,
    ): TeleportSessionState {
        with(session) {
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
    }

    fun updateTeleportProgress(
        phase: TeleportPhase,
        stepPercent: Int,
        statusText: String,
        regionName: String? = null,
        requireActive: Boolean = false,
    ) {
        with(session) {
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
    }

    /**
     * Mark the teleport session FAILED. When [attemptId] is given, the failure belongs to that
     * attempt and is applied only while it is still the current one (session 236): a stale
     * attempt's async failure must not clobber a newer retry's session, and it must not
     * resurrect a session [teardown] already cleared. Callers without an attempt id (message
     * handlers, timeouts) keep the legacy unguarded behaviour.
     */
    fun failTeleportSession(
        reason: String,
        attemptId: Long? = null,
        reasonCode: String? = null,
    ) {
        with(session) {
            val cur = _teleportSession.value
            if (attemptId != null && cur?.attemptId != attemptId) return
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
    }

    fun completeTeleportSession(regionName: String? = null) {
        with(session) {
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
                }
            }
        }
    }

    /**
     * Cancels any active full-region/parcel-full auto-retry countdown without dismissing the
     * failed teleport banner so the resident can still retry manually or skip to another stop.
     */
    fun cancelTeleportAutoRetry() {
        with(session) {
            cancelFullRegionAutoRetryState(clearPreservedRequest = false)
            val cur = _teleportSession.value
            if (cur != null && cur.autoRetry != null) {
                _teleportSession.value = cur.copy(autoRetry = null)
            }
        }
    }

    fun cancelFullRegionAutoRetryState(clearPreservedRequest: Boolean) {
        with(session) {
            fullRegionRetryJob?.cancel()
            fullRegionRetryJob = null
            fullRegionRetryAttempt = 0
            if (clearPreservedRequest) {
                preservedFailedTeleportRequest = null
                preservedFailedTeleportDestination = null
                preservedFailedTeleportIsLandmark = false
            }
        }
    }

    private fun isRlvaBlockingAutoRetry(): Boolean {
        with(session) {
            if (preservedFailedTeleportIsLandmark) {
                return !rlva.canTeleportLandmark()
            }
            return !rlva.canTeleportLocation()
        }
    }

    private fun scheduleFullRegionAutoRetry(
        failedAttemptId: Long,
        destination: String,
        reasonCode: String,
    ) {
        with(session) {
            val schedule = fullRegionAutoRetryDelaysMs
            if (schedule.isEmpty()) return
            if (fullRegionRetryAttempt >= schedule.size) return
            if (_state.value != ConnectionState.CONNECTED) return
            if (teleportCancelled || isRlvaBlockingAutoRetry()) return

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
                        isRlvaBlockingAutoRetry() ||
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
                    isRlvaBlockingAutoRetry() ||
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
    }

    fun cancelTeleportSession() {
        with(session) {
            teleportDeadlineJob?.cancel()
            cancelFullRegionAutoRetryState(clearPreservedRequest = true)
            teleportCancelled = true
            teleportAskedAt = 0
            lastTeleportRequest = null
            awaitingRetryStart = false
            teleportProtocolStage = TeleportProtocolStage.IDLE
            lastTeleportProgressMessage = ""
            _teleportSession.value = null
            processPendingChildren()
        }
    }

    fun retryTeleport() {
        with(session) {
            val current = _teleportSession.value
            val dest = current?.destination ?: preservedFailedTeleportDestination ?: return
            cancelFullRegionAutoRetryState(clearPreservedRequest = false)
            executeTeleportRetry(destination = dest, fromAutoRetry = false)
        }
    }

    private fun executeTeleportRetry(
        destination: String,
        fromAutoRetry: Boolean,
    ) {
        with(session) {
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
            if (fromAutoRetry && isRlvaBlockingAutoRetry()) {
                cancelTeleportAutoRetry()
                return
            }
            if (!fromAutoRetry && !checkManualTeleportAllowedWhileSeated()) return
            val preservedReq = lastTeleportRequest ?: preservedFailedTeleportRequest
            val attempt = startTeleportSessionInternal(destination, fromAutoRetry = fromAutoRetry).attemptId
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
    }

    fun enableChild(
        ip: String,
        port: Int,
        circuitCode: Int = session.login!!.circuitCode,
        handle: Long? = null,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) {
        with(session) {
            if (_state.value == ConnectionState.DISCONNECTED) return
            endpointPolicy.resolveAndValidate(ip)
            val sanitizedSizeX = RegionInfo.sanitizeSizeMeters(regionSizeX)
            val sanitizedSizeY = RegionInfo.sanitizeSizeMeters(regionSizeY)
            // Opening a child circuit while a teleport is under way makes OpenSim race our UseCircuitCode against the
            // teleport's agent update (it throws and the teleport fails); we will be told about the neighbours again on arrival.
            if (teleportInFlight) {
                val key = "$ip:$port"
                val prevPending = pendingChildren[key]
                pendingChildren[key] = PendingChild(
                    circuitCode = circuitCode,
                    handle = handle ?: prevPending?.handle,
                    regionSizeX = sanitizedSizeX ?: prevPending?.regionSizeX,
                    regionSizeY = sanitizedSizeY ?: prevPending?.regionSizeY,
                )
                return
            }
            val key = "$ip:$port"
            pendingChildren.remove(key)
            val existing = children[key]
            if (existing != null) {
                if (existing.handle == null && handle != null) {
                    existing.handle = handle
                }
                if (sanitizedSizeX != null) existing.regionSizeX = sanitizedSizeX
                if (sanitizedSizeY != null) existing.regionSizeY = sanitizedSizeY
                return
            }
            val root = circuit?.remote
            if (root != null && root.address.hostAddress == ip && root.port == port) return
            val c = createCircuit(scope, ip, port)
            val child = Child(
                circuit = c,
                job = null,
                openedAt = monotonicClock(),
                circuitCode = circuitCode,
                handshake = null,
                handle = handle,
                regionSizeX = sanitizedSizeX,
                regionSizeY = sanitizedSizeY,
            )
            val raced = children.putIfAbsent(key, child)
            if (raced != null) {
                if (raced.handle == null && handle != null) {
                    raced.handle = handle
                }
                if (sanitizedSizeX != null) raced.regionSizeX = sanitizedSizeX
                if (sanitizedSizeY != null) raced.regionSizeY = sanitizedSizeY
                c.close()
                return
            }
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                c.messages.collect { rx ->
                    child.heard = true
                    if (rx.id == Msg.RegionHandshake) {
                        child.handshake = rx
                        val identity = snapshotSessionIdentity() ?: return@collect
                        c.send(Messages.regionHandshakeReply(identity.agentId, identity.sessionId))
                        c.send(Messages.agentThrottle(identity.agentId, identity.sessionId, circuitCode, activeThrottleBps()))
                        c.send(buildChildAgentUpdate(identity, currentAgentCameraSnapshot(), child))
                    }
                }
            }
            child.job = job
            if (children[key] !== child) {
                job.cancel()
                c.close()
                return
            }
            val identity = snapshotSessionIdentity() ?: run {
                job.cancel()
                children.remove(key, child)
                c.close()
                return
            }
            c.start()
            c.send(Messages.useCircuitCode(circuitCode, identity.sessionId, identity.agentId))
        }
    }

    fun disableChild(ip: String, port: Int) {
        with(session) {
            val key = "$ip:$port"
            pendingChildren.remove(key)
            children.remove(key)?.let { child ->
                child.job?.cancel()
                child.circuit.close()
            }
        }
    }

    fun disableChildByHandle(handle: Long) {
        with(session) {
            for ((key, pending) in pendingChildren.entries.toList()) {
                if (pending.handle == handle) {
                    pendingChildren.remove(key)
                }
            }
            for ((key, child) in children.entries.toList()) {
                if (child.handle == handle) {
                    children.remove(key)?.let { removed ->
                        removed.job?.cancel()
                        removed.circuit.close()
                    }
                }
            }
        }
    }

    private fun parseSimulatorIp(raw: Any?): String? = with(session) {
        when (raw) {
            is ByteArray -> raw.takeIf { it.size == 4 }?.joinToString(".") { (it.toInt() and 0xFF).toString() }
            is String -> raw.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    private fun parseRegionHandle(raw: Any?): Long? = with(session) {
        when (raw) {
            is Number -> raw.toLong()

            is ByteArray -> if (raw.size == 8) {
                var value = 0L
                for (b in raw) {
                    value = (value shl 8) or (b.toLong() and 0xFFL)
                }
                value
            } else {
                null
            }

            else -> null
        }
    }

    private fun parseRegionSize(raw: Any?): Float? {
        with(session) {
            val value = when (raw) {
                is Number -> raw.toFloat()
                is String -> raw.trim().toFloatOrNull()
                else -> null
            }
            return RegionInfo.sanitizeSizeMeters(value)
        }
    }

    fun processPendingChildren() {
        with(session) {
            if (teleportInFlight) return
            val pending = pendingChildren.toMap()
            for ((key, entry) in pending) {
                val ip = key.substringBeforeLast(":")
                val portStr = key.substringAfterLast(":")
                val port = portStr.toIntOrNull() ?: continue
                enableChild(ip, port, entry.circuitCode, entry.handle, entry.regionSizeX, entry.regionSizeY)
            }
        }
    }

    /**
     * Give child circuits that were opened a moment ago time to be accepted before a teleport request goes out. OpenSim
     * handles a UseCircuitCode for a region and a teleport into that same region concurrently, throws, drops our
     * presence there and fails the teleport 25 s later ("UpdateAgent failed"); seen live when a viewer teleports within
     * a second of arriving next to the target. Bounded so a silent neighbour cannot stall a teleport.
     */
    suspend fun settleChildren(maxWaitMs: Long = 3_000) {
        with(session) {
            val startWait = monotonicClock()
            while (teleportInFlight && monotonicClock() - startWait < 30_000) delay(50)
            // Right after arriving, the new region's event queue has usually not announced its neighbours yet; if we sent the
            // request now they would be announced (and connected) in the middle of the teleport. Let that happen first.
            val grace = arrivedAt + arrivalGraceMs - monotonicClock()
            if (arrivedAt != 0L && grace > 0) settleDelay(grace)
            val end = monotonicClock() + maxWaitMs
            while (monotonicClock() < end && children.values.any { !it.heard && monotonicClock() - it.openedAt < maxWaitMs }) settleDelay(50)
            if (children.isNotEmpty()) settleDelay(500) // the neighbour answered; let its presence finish setting up
        }
    }

    fun closeChildren(skipCloseCircuitFor: Set<Circuit> = emptySet()) {
        with(session) {
            pendingChildren.clear()
            for (k in children.keys.toList()) {
                children.remove(k)?.let {
                    it.job?.cancel()
                    it.circuit.close(sendCloseCircuit = it.circuit !in skipCloseCircuitFor)
                }
            }
        }
    }

    /** Open a circuit to a simulator and complete the handshake. Used at login, teleport and region crossing. */
    suspend fun enterSimulator(
        ip: String,
        port: Int,
        seedCapability: String,
        timeoutMs: Long = session.handshakeTimeoutMs,
        initialPosition: FloatArray? = null,
        initialLookAt: FloatArray? = null,
        circuitCode: Int = session.login!!.circuitCode,
        clearFlight: Boolean = true,
        isRegionCrossing: Boolean = !clearFlight,
        startCapabilities: Boolean = true,
        restorePreviousOnCancel: Boolean = false,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) = with(session) {
        switchLock.withLock {
            val code = circuitCode
            endpointPolicy.resolveAndValidate(ip)
            val previous = circuit
            // Stop listening to the old simulator and forget its region *before* the new circuit starts: the new
            // simulator begins streaming terrain and objects as soon as it accepts us, and those must not be wiped.
            drainCircuitJobs().forEach { it.cancel() }
            appearanceBakeCoordinator.onRegionChanging()
            clearLocalHoverHeightOverride()
            _authoritativeSelfHoverHeight.value = null
            lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
            wornWearablesStore.resetServerSerialForRegionChange()
            regionTransitionReconcileJob.getAndSet(null)?.cancel()
            val attachmentTransitionEpoch = attachmentStateReconciler.beginRegionTransition(
                scene = scene,
                selfId = selfId,
                expandIds = ::expandAttachmentItemIds,
            )
            var attachmentTransitionScheduled = false
            try {
                var releasedRlvaOnRegionChange = false
                val (survivingFollowCamIds, survivingPromptObjectIds) = synchronized(sitStateLock) {
                    val survivingObjectIds = collectSurvivingRegionObjectIds(includeSeatedLinkset = isRegionCrossing)
                    // Release RLVa restrictions from objects that do not travel with the local avatar
                    // (including unstreamed or culled world objects) before wiping the old region,
                    // preserving worn attachments and (on region crossings) the seated linkset.
                    releasedRlvaOnRegionChange = rlva.retainObjects(survivingObjectIds)
                    val keepPromptIds = if (previous != null) survivingObjectIds else emptySet()
                    val keepFollowCamIds = if (isRegionCrossing) survivingObjectIds else emptySet()
                    scene.clear()
                    _selfAnimationSources.value = emptyList()
                    _selfActiveAnimations.value = emptySet()
                    localOneShotAnimationCoordinator.reset()
                    advanceSimulatorAnimationEpoch()
                    resetNavigationAndSitState(clearFlight = clearFlight, clearSeatedState = clearFlight)
                    keepFollowCamIds to keepPromptIds
                }
                resetAppearanceEditingDirty()
                if (releasedRlvaOnRegionChange) {
                    _rlvaRestrictions.value = rlva.activeRestrictions()
                    _rlvaVisionSphere.value = rlva.visionSphereState()
                }
                resetObjectMetadataState(clearKnownNames = false)
                requestedObjectProps.clear()
                clearTaskInventoryCaches()
                heightmap.clear()
                _terrainVersion.value = heightmap.version
                clearParcelOverlayState()
                _nearby.value = emptyList()
                clearLocalTypingPeers()
                coarse = null
                radarPresenceTracker.reset()
                lastFetchedMediaVersion.clear()
                mediaFetchJobs.values.forEach { it.cancel() }
                mediaFetchJobs.clear()
                mediaFetchCooldownUntil.clear()
                _waterPrims.value = emptyMap()
                waterPrimTracker.clear()
                _parcel.value = null
                _parcelOverlay.value = ParcelOverlayGrid.EMPTY
                _parcelMedia.value = null
                _estateCovenant.value = null
                _estateAccess.value = EstateAccessState()
                _estateSettings.value = EstateSettingsState()
                _telehubState.value = TelehubState()
                pathfindingHandler.reset()
                clearLandStatState()
                _parcelAllowsFly.value = true
                _mediaPlayback.value = MediaPlayback() // the old parcel's stream must not follow us
                if (isRegionCrossing) {
                    retainFollowCamObjects(survivingFollowCamIds)
                } else {
                    clearScriptControlState()
                    clearFollowCamState()
                }
                _cameraConstraintPlane.value = null
                mediaImpls.clear()
                clearMediaFrameQueue()
                clearGroupSessionReadiness()
                resetInventoryRepository()

                if (initialPosition != null && initialPosition.size >= 3) {
                    _agentPosition.value = Vec3(initialPosition[0], initialPosition[1], initialPosition[2])
                }
                AgentUpdateCoordinator.lookAtToYaw(initialLookAt)?.let(::applySessionBodyYaw)
                agentUpdateCoordinator.clearCameraPose()
                clearLookAtTargets()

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
                activeRegionSizeX = RegionInfo.sanitizeSizeMeters(regionSizeX)
                    ?: promoted?.regionSizeX
                    ?: RegionInfo.DEFAULT_SIZE_METERS
                activeRegionSizeY = RegionInfo.sanitizeSizeMeters(regionSizeY)
                    ?: promoted?.regionSizeY
                    ?: RegionInfo.DEFAULT_SIZE_METERS
                circuit = fresh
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
                                flushDeferredCofRemovals()
                            }
                            onMessage(rx)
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
                            restorePreviousCircuit(
                                previous = previous,
                                previousLastSentAlwaysRun = previousLastSentAlwaysRun,
                                previousCircuitCode = previousCircuitCode,
                                previousSeedCapabilityConsumed = previousSeedCapabilityConsumed,
                            )
                        } else {
                            previous?.close(sendCloseCircuit = true)
                            if (circuit === fresh) circuit = null
                        }
                    }
                    throw ce
                } finally {
                    movementRetryJob?.cancel()
                }
                withContext(NonCancellable) {
                    previous?.close(sendCloseCircuit = true)
                    if (previous != null) {
                        pruneDepartedRegionScriptPrompts(survivingPromptObjectIds)
                    }
                    teleportAskedAt = 0
                    arrivedAt = monotonicClock()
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
                    // The grid announces the new neighbours (including the region we just left) once we are in.
                    closeChildren(skipCloseCircuitFor = stalledChildren)
                    processPendingChildren()
                    if (_state.value == ConnectionState.CONNECTED && !muteListSyncedFromServer) {
                        requestMuteListFromServer()
                    }
                    if (_state.value == ConnectionState.CONNECTED && !wornWearablesStore.isSyncedFromServer && wearablesRequestSent.compareAndSet(false, true)) {
                        circuit?.send(Messages.agentWearablesRequest(agentId, sessionId))
                    }
                    _capabilities.value = emptyMap()
                    _capabilitiesSettled.value = false
                    _gridCapabilityProfile.value = capabilitySeparator.clearActiveCapabilities()
                    val canStartCaps = startCapabilities &&
                        !tearingDown &&
                        _state.value != ConnectionState.DISCONNECTED &&
                        _state.value != ConnectionState.LOGGING_OUT
                    if (canStartCaps) {
                        startCaps(seedCapability)
                    }
                }
                currentCoroutineContext().ensureActive()
            } finally {
                if (!attachmentTransitionScheduled) {
                    val _ = attachmentStateReconciler.abortRegionTransition(attachmentTransitionEpoch)
                }
            }
        }
    }

    suspend fun rebindActiveTransportCircuit(expectedCircuit: Circuit? = null): Circuit? = with(session) {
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

    private fun restorePreviousCircuit(
        previous: Circuit?,
        previousLastSentAlwaysRun: Boolean,
        previousCircuitCode: Int,
        previousSeedCapabilityConsumed: Boolean,
    ) {
        with(session) {
            circuit = previous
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
                                flushDeferredCofRemovals()
                            }
                            onMessage(rx)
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
    }

    suspend fun submitTransportRecovery(
        trigger: TransportRecoveryTrigger,
        targetCircuit: Circuit?,
    ) {
        with(session) {
            if (_state.value != ConnectionState.CONNECTED && _state.value != ConnectionState.RECONNECTING) return
            val workerJob = launchOrJoinTransportRecovery(trigger, targetCircuit)
            workerJob.join()
        }
    }

    private fun launchOrJoinTransportRecovery(
        trigger: TransportRecoveryTrigger,
        targetCircuit: Circuit?,
    ): Job = with(session) {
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

    fun isTransportRecoveryRunning(): Boolean = with(session) {
        synchronized(transportRecoveryJobLock) {
            transportRecoveryCoordinator.isActive ||
                transportRecoveryCoordinator.hasPending() ||
                transportRecoveryJob?.isActive == true
        }
    }

    fun forceOrphanedReconnectingForTesting() {
        with(session) {
            val jobToCancel = synchronized(transportRecoveryJobLock) {
                transportRecoveryJob.also { transportRecoveryJob = null }
            }
            jobToCancel?.cancel()
            transportRecoveryCoordinator.reset()
            _state.value = ConnectionState.RECONNECTING
        }
    }

    private suspend fun executeTransportRecoveryCycle(
        trigger: TransportRecoveryTrigger,
        targetCircuit: Circuit?,
    ): TransportRecoveryCycleResult {
        with(session) {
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
    }

    private fun markTransportRecovered() {
        with(session) {
            if (_state.value == ConnectionState.RECONNECTING) {
                _state.value = ConnectionState.CONNECTED
                errorRecoveryManager?.clearActiveError()
                syncAgentPauseOnConnected()
                syncSimulatorAlwaysRun()
            }
        }
    }

    private suspend fun escalateFailedTransportRebind(
        trigger: TransportRecoveryTrigger,
        reason: String,
    ) {
        with(session) {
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
    }

    private suspend fun awaitOnlineForTransportRecovery(
        trigger: TransportRecoveryTrigger,
        onlineFlow: StateFlow<Boolean>,
    ): TransportRecoveryCycleResult? {
        with(session) {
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
    }

    fun cancelActiveCapsJob() {
        with(session) {
            synchronized(capsJobLock) {
                val _ = capsGeneration.incrementAndGet()
                capsJob?.cancel()
                capsJob = null
            }
        }
    }

    fun cancelVoiceRegionEntryJob() {
        with(session) {
            synchronized(capsJobLock) {
                val _ = voiceRegionEntryGeneration.incrementAndGet()
                voiceRegionEntryJob?.cancel()
                voiceRegionEntryJob = null
            }
        }
    }

    private fun launchVoiceRegionEntry(
        expectedVoiceEntryGen: Long,
        seed: String,
        prefetchedFeatures: Map<String, Any?>?,
        featuresCapUrl: String?,
    ) {
        with(session) {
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
    }

    fun startCaps(seed: String, preserveEnvironment: Boolean = false, reuseExistingCaps: Boolean = false) {
        with(session) {
            val (myCapsGen, myVoiceEntryGen) = synchronized(capsJobLock) {
                val gen = capsGeneration.incrementAndGet()
                capsJob?.cancel()
                capsJob = null
                val voiceGen = if (!reuseExistingCaps) {
                    voiceRegionEntryJob?.cancel()
                    voiceRegionEntryJob = null
                    voiceRegionEntryGeneration.incrementAndGet()
                } else {
                    voiceRegionEntryGeneration.get()
                }
                gen to voiceGen
            }
            eventQueueRecoveryPending.set(false)
            currentSeedCapability = seed
            if (!reuseExistingCaps) {
                lastEventQueueAck = null
            }
            if (!preserveEnvironment && !reuseExistingCaps) {
                seedCapabilityConsumed = false
                // A new region means a new environment: forget the old parcel, cancel
                // any in-flight fetch, and bump the generation so a late response from
                // the old region cannot overwrite the new one. The REGION slot resets
                // to the fallback; a fixed (LOCAL) environment is untouched — the
                // viewer's fixed sky sticks across region changes.
                environmentJob?.cancel()
                environmentTracker.reset()
                environmentGeneration++
                regionEnvironment = RegionEnvironment.FALLBACK
                environmentBaseUrl = null
                if (appearanceBakeCoordinator.isRegionConfigured) {
                    val _ = appearanceBakeCoordinator.onRegionChanging()
                }
                lastAppliedSelfCofVersion.set(Int.MIN_VALUE)
            }
            val initialCaps = if (reuseExistingCaps && _capabilities.value.isNotEmpty()) _capabilities.value else null
            if (initialCaps != null) {
                _capabilitiesSettled.value = true
            } else {
                _capabilitiesSettled.value = false
            }
            if (seed.isBlank() && initialCaps == null) {
                val _ = appearanceBakeCoordinator.configureRegion(null)
                requestOfflineMsgsUdpFallback()
                replayPendingGroupSessions()
                _capabilitiesSettled.value = true
                return
            }
            val capGridKey = capabilitySeparator.activeGridKey()
            val capGen = capabilitySeparator.activeGeneration()
            val wantedCaps = Caps.wantedFor(capabilitySeparator.activeProfile().platform)
            val launched = scope.launch {
                var goneRefreshes = 0
                var seedGoneProbes = 0
                var seedTransientFailures = 0
                var reusedCaps = initialCaps
                while (
                    isActive &&
                    capsGeneration.get() == myCapsGen &&
                    _state.value != ConnectionState.DISCONNECTED &&
                    _state.value != ConnectionState.LOGGING_OUT
                ) {
                    if (reusedCaps == null) {
                        val onlineFlow = networkMonitor?.isOnline
                        if (onlineFlow != null && !onlineFlow.value) {
                            onlineFlow.first { it }
                            if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                                _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                            ) {
                                return@launch
                            }
                            seedTransientFailures = 0
                        }
                    }
                    try {
                        val wasReused = reusedCaps != null
                        val seedResult = if (reusedCaps != null) {
                            Caps.SeedResult(reusedCaps, null)
                        } else {
                            Caps.fetchWithFeatures(http, seed, wantedCaps, endpointPolicy = endpointPolicy).also {
                                if (currentSeedCapability == seed) {
                                    seedCapabilityConsumed = true
                                }
                                seedGoneProbes = 0
                                seedTransientFailures = 0
                            }
                        }
                        if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                            return@launch
                        }
                        val caps = seedResult.caps
                        reusedCaps = null
                        if (!wasReused) {
                            val updatedProfile = capabilitySeparator.updateActiveCapabilities(
                                expectedGridKey = capGridKey,
                                expectedGeneration = capGen,
                                seedCapabilityUrl = seed,
                                capabilities = caps,
                                simulatorFeatures = seedResult.simulatorFeatures,
                                loginRaw = login?.raw,
                            ) ?: return@launch
                            publishActiveCapabilities(updatedProfile, seedResult.simulatorFeatures)
                            if (seedResult.droppedCleartextCount > 0) {
                                val detail =
                                    "Blocked cleartext capability URL(s) for ${seedResult.droppedCleartextCaps.joinToString(", ").ifEmpty { "${seedResult.droppedCleartextCount} cap(s)" }}: this grid is not enabled for cleartext http:// caps. Enable cleartext for this grid in its grid settings if it is an OpenSim grid that requires it."
                                errorRecoveryManager?.logTelemetry("caps", "CAPS_CLEARTEXT_DROPPED", detail)
                                _notices.tryEmit(
                                    ViewerNotice.Error(
                                        text = detail,
                                        typedReason = SessionNoticeReason.CapabilitiesUnreachable(detail),
                                    ),
                                )
                            }
                            if (goneRefreshes == 0) {
                                replayPendingGroupSessions()
                            }
                            _capabilitiesSettled.value = true
                            if (caps.containsKey("ObjectMedia")) {
                                scene.markAllMediaDirty()
                                checkObjectMedia()
                            }
                            launch { fetchPendingGestureAssets() }
                            // Voice gate (U-10): SimulatorFeatures are fetched per region
                            // entry; entering a region leaves the old region's voice. Skip on
                            // EventQueue 404 cap-refresh retries so a retry cannot race with
                            // teardown(preserveVoiceIntent = true) and consume rejoin intent.
                            if (goneRefreshes == 0) {
                                launchVoiceRegionEntry(
                                    expectedVoiceEntryGen = myVoiceEntryGen,
                                    seed = seed,
                                    prefetchedFeatures = seedResult.simulatorFeatures,
                                    featuresCapUrl = caps["SimulatorFeatures"],
                                )
                            }
                            launch { fetchOfflineMsgs(caps) }
                            if (_serverDmSyncEnabled.value) {
                                launchServerDmHistoryHydration(caps)
                            }
                            launch(Dispatchers.IO) {
                                try {
                                    favoritesFolderId()?.let { ensureInventoryFolderLoaded(it) }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    // Non-fatal: Favorites folder remains loadable on demand from Places.
                                }
                            }
                            caps["ExtEnvironment"]?.let { url ->
                                environmentBaseUrl = url
                                if (!preserveEnvironment || regionEnvironment === RegionEnvironment.FALLBACK) {
                                    requestEnvironment(null)
                                }
                            }
                        }
                        val eq = caps["EventQueueGet"] ?: return@launch
                        if (lastEventQueueUrl != eq) {
                            lastEventQueueUrl = eq
                            lastEventQueueAck = null
                        }
                        eventQueueStartedAt = monotonicClock()
                        val eventQueue = EventQueue(
                            http = eventQueueHttp,
                            url = eq,
                            isOnline = networkMonitor?.isOnline,
                            baseBackoffMs = eventQueueBaseBackoffMs,
                            initialAck = lastEventQueueAck,
                            clock = monotonicClock,
                            minHeldPollMs = eventQueueMinHeldPollMs,
                        )
                        activeEventQueue = eventQueue
                        val exit = try {
                            eventQueue.run(
                                this,
                                ::onEvent,
                                onError = { err ->
                                    // MAX_FAILURES is recovered below (restart, then caps-expired
                                    // escalation); surfacing it here filed a bug report per cycle
                                    // even when recovery then worked (issue #32 repeat, 2026-12-11).
                                    if (!err.contains("HTTP 404") && !err.contains("HTTP 410") && !err.contains("keeps failing")) {
                                        _notices.tryEmit(
                                            ViewerNotice.Error(
                                                text = err,
                                                typedReason = SessionNoticeReason.EventQueueError(err),
                                            ),
                                        )
                                    }
                                },
                                onPollSuccess = {
                                    lastEventQueueOkAt = monotonicClock()
                                    eventQueueRecoveryAttempts = 0
                                    lastEventQueueError = ""
                                    eventQueuePollCount.incrementAndGet()
                                },
                                onTransientFailure = { failures, message ->
                                    lastEventQueueError = message.orEmpty()
                                    // Log every transient failure (issue #32): gating at 1/%5 hid the
                                    // real count because each watchdog restart resets failures to 0,
                                    // so telemetry always read failures=1. recoveries= carries the
                                    // watchdog restart count across those resets.
                                    errorRecoveryManager?.logTelemetry(
                                        "caps",
                                        "EVENT_QUEUE_FAILURE",
                                        "failures=$failures recoveries=$eventQueueRecoveryAttempts " +
                                            "error=$message seedConsumed=$seedCapabilityConsumed " +
                                            "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else monotonicClock() - lastEventQueueOkAt}",
                                    )
                                },
                                onAck = { ackId ->
                                    lastEventQueueAck = ackId
                                },
                                onStatus = { status ->
                                    lastEventQueueStatus = status
                                },
                                onEventError = { messageName, err ->
                                    errorRecoveryManager?.logTelemetry(
                                        "caps",
                                        "EVENT_QUEUE_DISPATCH_ERROR",
                                        "message=$messageName error=${err.message ?: err::class.simpleName}",
                                    )
                                },
                                onPollElapsed = { elapsedMs, status ->
                                    if (status in 200..299) {
                                        eventQueueTelemetry.recordPollElapsed(elapsedMs)
                                    }
                                },
                                onIdleTimeout = { _, _ ->
                                    eventQueueTelemetry.recordIdleTimeout()
                                },
                                onErrorPoll = { _, _ ->
                                    eventQueueTelemetry.recordErrorPoll()
                                },
                            )
                        } finally {
                            if (activeEventQueue === eventQueue) {
                                activeEventQueue = null
                            }
                        }
                        when (exit) {
                            EventQueueExit.GONE_404 -> {
                                if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                                    return@launch
                                }
                                goneRefreshes++
                                if (goneRefreshes >= MAX_CAP_REFRESHES || seed.isBlank()) {
                                    _capabilities.value = emptyMap()
                                    environmentBaseUrl = null
                                    teardown(preserveVoiceIntent = true)
                                    _notices.tryEmit(
                                        ViewerNotice.Disconnected(
                                            reason = "The region's event queue expired (HTTP 404)",
                                            typedReason = DisconnectReason.EventQueueExpired,
                                        ),
                                    )
                                    return@launch
                                }
                                if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs * goneRefreshes)
                                continue
                            }

                            EventQueueExit.MAX_FAILURES -> {
                                if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) {
                                    return@launch
                                }
                                eventQueueRecoveryAttempts++
                                errorRecoveryManager?.logTelemetry(
                                    "caps",
                                    "EVENT_QUEUE_RECOVERY",
                                    "attempt=$eventQueueRecoveryAttempts seedConsumed=$seedCapabilityConsumed " +
                                        "eqOkAgeMs=${if (lastEventQueueOkAt == 0L) -1 else monotonicClock() - lastEventQueueOkAt}",
                                )
                                if (eventQueueRecoveryAttempts >= 2 && seedCapabilityConsumed &&
                                    _capabilities.value.containsKey("EventQueueGet")
                                ) {
                                    // Restarting the same consumed-seed queue URL already failed
                                    // a full 15-failure cycle; a second cycle means the cap set
                                    // is dead server-side (persistent HTTP 500, issue #32).
                                    // Escalate like caps-gone: disconnect so auto-relogin
                                    // acquires a fresh seed instead of looping forever.
                                    _capabilities.value = emptyMap()
                                    environmentBaseUrl = null
                                    teardown(preserveVoiceIntent = true)
                                    _notices.tryEmit(
                                        ViewerNotice.Disconnected(
                                            reason = "The region's capabilities expired and could not be restored",
                                            typedReason = DisconnectReason.CapabilitiesExpired,
                                        ),
                                    )
                                    return@launch
                                }
                                eventQueueRecoveryPending.set(true)
                                val restartQueue: suspend () -> Unit = {
                                    try {
                                        if (
                                            capsGeneration.get() == myCapsGen &&
                                            currentSeedCapability == seed &&
                                            _state.value != ConnectionState.DISCONNECTED &&
                                            _state.value != ConnectionState.LOGGING_OUT
                                        ) {
                                            if (seedCapabilityConsumed) {
                                                if (_capabilities.value.containsKey("EventQueueGet")) {
                                                    startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
                                                } else {
                                                    // Seed was already consumed and EventQueueGet cap is missing;
                                                    // never re-POST a consumed single-use seed. Disconnect cleanly
                                                    // so auto-relogin acquires a fresh seed.
                                                    _capabilities.value = emptyMap()
                                                    environmentBaseUrl = null
                                                    teardown(preserveVoiceIntent = true)
                                                    _notices.tryEmit(
                                                        ViewerNotice.Disconnected(
                                                            reason = "The region's capabilities expired and could not be restored",
                                                            typedReason = DisconnectReason.CapabilitiesExpired,
                                                        ),
                                                    )
                                                }
                                            } else {
                                                try {
                                                    val fetchedResult = Caps.fetchWithFeatures(http, seed, wantedCaps, endpointPolicy = endpointPolicy).also {
                                                        if (currentSeedCapability == seed) {
                                                            seedCapabilityConsumed = true
                                                        }
                                                    }
                                                    if (capsGeneration.get() == myCapsGen && currentSeedCapability == seed) {
                                                        val updated = capabilitySeparator.updateActiveCapabilities(
                                                            expectedGridKey = capGridKey,
                                                            expectedGeneration = capGen,
                                                            seedCapabilityUrl = seed,
                                                            capabilities = fetchedResult.caps,
                                                            simulatorFeatures = fetchedResult.simulatorFeatures,
                                                            loginRaw = login?.raw,
                                                        )
                                                        if (updated != null) {
                                                            publishActiveCapabilities(updated, fetchedResult.simulatorFeatures)
                                                            if (fetchedResult.droppedCleartextCount > 0) {
                                                                val detail =
                                                                    "Blocked cleartext capability URL(s) for ${fetchedResult.droppedCleartextCaps.joinToString(", ").ifEmpty { "${fetchedResult.droppedCleartextCount} cap(s)" }}: this grid is not enabled for cleartext http:// caps. Enable cleartext for this grid in its grid settings if it is an OpenSim grid that requires it."
                                                                errorRecoveryManager?.logTelemetry("caps", "CAPS_CLEARTEXT_DROPPED", detail)
                                                                _notices.tryEmit(
                                                                    ViewerNotice.Error(
                                                                        text = detail,
                                                                        typedReason = SessionNoticeReason.CapabilitiesUnreachable(detail),
                                                                    ),
                                                                )
                                                            }
                                                            startCaps(seed, preserveEnvironment = true, reuseExistingCaps = true)
                                                        }
                                                    }
                                                } catch (_: CapabilityGoneException) {
                                                    if (capsGeneration.get() == myCapsGen && currentSeedCapability == seed) {
                                                        // Hand back to the caps supervisor below: it
                                                        // probes the unconsumed seed, then disconnects for re-login.
                                                        startCaps(seed, preserveEnvironment = true)
                                                    }
                                                }
                                            }
                                        }
                                    } finally {
                                        eventQueueRecoveryPending.set(false)
                                    }
                                }
                                if (errorRecoveryManager != null) {
                                    errorRecoveryManager.enqueueRetryAsync(
                                        category = "caps",
                                        code = "EVENT_QUEUE_RECOVERY",
                                        description = "Restart region event queue",
                                        reportErrorOnFailure = false,
                                        action = restartQueue,
                                    )
                                } else {
                                    scope.launch {
                                        if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs)
                                        restartQueue()
                                    }
                                }
                                return@launch
                            }

                            EventQueueExit.CANCELLED -> return@launch
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: CapabilityGoneException) {
                        if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed) return@launch
                        requestOfflineMsgsUdpFallback()
                        if (_state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) return@launch
                        _capabilities.value = emptyMap()
                        environmentBaseUrl = null
                        if (seedCapabilityConsumed) {
                            // A previously consumed single-use seed returned 404/410 (e.g. Second Life
                            // Agni): the simulator evicted this session's capabilities or the one-time
                            // seed cannot be re-POSTed. Never re-probe a consumed seed; disconnect
                            // cleanly so auto-relogin acquires a fresh seed.
                            errorRecoveryManager?.logTelemetry(
                                "caps",
                                "CAPS_FETCH_GONE",
                                "Region capabilities expired (${e.message}); disconnecting for re-login",
                            )
                            if (errorRecoveryManager != null || goneRefreshes == 0) {
                                teardown(preserveVoiceIntent = true)
                                _notices.tryEmit(
                                    ViewerNotice.Disconnected(
                                        reason = "The region's capabilities expired and could not be restored",
                                        typedReason = DisconnectReason.CapabilitiesExpired,
                                    ),
                                )
                            } else {
                                _notices.tryEmit(
                                    ViewerNotice.Error(
                                        text = "The event queue is gone (HTTP 404)",
                                        typedReason = SessionNoticeReason.EventQueueGone,
                                    ),
                                )
                            }
                            return@launch
                        }
                        // The unconsumed seed capability itself is gone (404/410): the whole cap set
                        // for this sim session was deleted or is not ready yet server-side — region
                        // restart, agent re-established elsewhere, or a duplicate login. The UDP
                        // circuit can stay up while every HTTP cap is dead, which left
                        // the viewer CONNECTED but cap-less (no event queue, inventory,
                        // or environment) with only a bug report to show for it. Drop the
                        // stale caps, re-probe the seed with backoff in case the sim
                        // re-creates them (restart finishing), and if it stays gone,
                        // disconnect so auto-relogin can fetch a fresh seed.
                        seedGoneProbes++
                        errorRecoveryManager?.logTelemetry(
                            "caps",
                            "CAPS_FETCH_GONE",
                            "Seed capability is gone (probe $seedGoneProbes/$MAX_SEED_GONE_PROBES)",
                        )
                        if (seedGoneProbes > MAX_SEED_GONE_PROBES) {
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(
                                ViewerNotice.Disconnected(
                                    reason = "The region's capabilities expired and could not be restored",
                                    typedReason = DisconnectReason.CapabilitiesExpired,
                                ),
                            )
                            return@launch
                        }
                        if (seedGoneProbes == 1) {
                            _notices.tryEmit(
                                ViewerNotice.Error(
                                    text = "The region's capabilities expired; trying to restore them…",
                                    typedReason = SessionNoticeReason.CapabilitiesExpiredRestoring,
                                    transientRecovery = true,
                                ),
                            )
                        }
                        if (eventQueueBaseBackoffMs > 0L) {
                            delay(eventQueueBaseBackoffMs * (1L shl (seedGoneProbes - 1)))
                        }
                        continue
                    } catch (e: Exception) {
                        if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                            _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                        ) {
                            return@launch
                        }
                        requestOfflineMsgsUdpFallback()
                        if (ErrorRecoveryManager.isNonRetryable(e)) {
                            _capabilities.value = emptyMap()
                            environmentBaseUrl = null
                            _capabilitiesSettled.value = true
                            errorRecoveryManager?.logTelemetry(
                                "caps",
                                "CAPS_FETCH_GONE",
                                "Seed capability unavailable: ${e.message}",
                            )
                            teardown(preserveVoiceIntent = true)
                            _notices.tryEmit(
                                ViewerNotice.Disconnected(
                                    reason = "Could not reach the region's capabilities: ${e.message}",
                                    typedReason = DisconnectReason.CapabilitiesUnreachable(e.message),
                                ),
                            )
                            return@launch
                        }
                        val onlineFlow = networkMonitor?.isOnline
                        if (onlineFlow != null && !onlineFlow.value) {
                            errorRecoveryManager?.logTelemetry(
                                "caps",
                                "CAPS_FETCH_OFFLINE",
                                "Pausing seed capability retry while offline: ${e.message}",
                            )
                            onlineFlow.first { it }
                            if (!isActive || capsGeneration.get() != myCapsGen || currentSeedCapability != seed ||
                                _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT
                            ) {
                                return@launch
                            }
                            seedTransientFailures = 0
                            continue
                        }
                        if (!seedCapabilityConsumed) {
                            seedTransientFailures++
                            val shift = (seedTransientFailures - 1).coerceIn(0, 5)
                            val backoffMs = if (eventQueueBaseBackoffMs > 0L) {
                                minOf(eventQueueBaseBackoffMs * (1L shl shift), SEED_FETCH_MAX_BACKOFF_MS)
                            } else {
                                0L
                            }
                            if (seedTransientFailures == 1 && errorRecoveryManager == null) {
                                _notices.tryEmit(
                                    ViewerNotice.Error(
                                        text = "Could not reach the region's capabilities: ${e.message}",
                                        typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                                    ),
                                )
                            }
                            if (seedTransientFailures == 1 || seedTransientFailures % 5 == 0) {
                                errorRecoveryManager?.logTelemetry(
                                    "caps",
                                    "CAPS_FETCH_RETRY",
                                    "Seed capability fetch failed (attempt $seedTransientFailures/$MAX_SEED_TRANSIENT_RETRIES, backoff=${backoffMs}ms): ${e.message}",
                                )
                            }
                            if (seedTransientFailures >= MAX_SEED_TRANSIENT_RETRIES) {
                                errorRecoveryManager?.logTelemetry(
                                    "caps",
                                    "CAPS_FETCH_EXHAUSTED",
                                    "Seed capability fetch failed after $seedTransientFailures attempts: ${e.message}",
                                )
                                val _ = appearanceBakeCoordinator.configureRegion(null)
                                _capabilitiesSettled.value = true
                                _notices.tryEmit(
                                    ViewerNotice.Error(
                                        text = "Could not reach the region's capabilities: ${e.message}",
                                        typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                                    ),
                                )
                                return@launch
                            }
                            if (backoffMs > 0L) {
                                delay(backoffMs)
                            }
                            continue
                        }
                        // Seed was already consumed: never re-POST it; reuse existing EventQueueGet if present.
                        val existing = _capabilities.value
                        if (existing.containsKey("EventQueueGet")) {
                            reusedCaps = existing
                            if (eventQueueBaseBackoffMs > 0L) delay(eventQueueBaseBackoffMs)
                            continue
                        }
                        _capabilitiesSettled.value = true
                        _notices.tryEmit(
                            ViewerNotice.Error(
                                text = "Could not reach the region's capabilities: ${e.message}",
                                typedReason = SessionNoticeReason.CapabilitiesUnreachable(e.message),
                            ),
                        )
                        return@launch
                    }
                }
            }
            synchronized(capsJobLock) {
                if (capsGeneration.get() == myCapsGen) {
                    capsJob = launched
                } else {
                    launched.cancel()
                }
            }
        }
    }

    private fun parseSimIp(raw: Any?): String? = with(session) {
        when (raw) {
            is ByteArray -> raw.takeIf { it.size == 4 }?.joinToString(".") { (it.toInt() and 0xFF).toString() }

            is String -> raw.trim().takeIf { it.isNotEmpty() }

            is Number -> {
                val v = raw.toInt()
                if (v == 0) {
                    null
                } else {
                    "${v and 0xFF}.${(v ushr 8) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 24) and 0xFF}"
                }
            }

            else -> null
        }
    }

    private fun parsePort(raw: Any?): Int? = with(session) {
        when (raw) {
            is Number -> raw.toInt().takeIf { it in 1..65535 }
            is String -> raw.trim().toIntOrNull()?.takeIf { it in 1..65535 }
            else -> null
        }
    }

    private fun parseCircuitCode(raw: Any?): Int? = with(session) {
        when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
    }

    fun onTeleportFailed(reason: String) {
        with(session) {
            if (awaitingRetryStart && monotonicClock() - retriedAt < STALE_FAILURE_WINDOW_MS) {
                // OpenSim reports the abandoned first attempt as failed before it starts the one we re-requested
                // (it handles the new request only once the old transfer has timed out).
                awaitingRetryStart = false
                updateTeleportProgress(TeleportPhase.CONTACTING, 40, "Continuing with the new teleport request", requireActive = true)
                _notices.tryEmit(ViewerNotice.Teleport("Continuing with the new teleport request"))
            } else {
                teleportDeadlineJob?.cancel()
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
            }
        }
    }

    fun logSuppressedRegionHandoff(
        kind: RegionHandoffKind,
        transport: RegionHandoffTransport,
        reason: RegionHandoffSuppressionReason,
        ip: String,
        port: Int,
    ) {
        with(session) {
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
    }

    fun handleTeleportFinish(
        ip: String,
        port: Int,
        seed: String,
        code: Int,
        transport: RegionHandoffTransport,
        regionSizeX: Float? = null,
        regionSizeY: Float? = null,
    ) {
        with(session) {
            val attempt = _teleportSession.value?.attemptId
            val retry = lastTeleportRequest?.takeIf { teleportRetriesLeft > 0 }
            // Launch destination simulator handoff on session scope rather than capsJob so that
            // cancelling the source region's EventQueue (or handover rebind) cannot abort enterSimulator().
            val decision = regionHandoffCoordinator.submit(
                scope = scope,
                target = RegionHandoffTarget(ip = ip, port = port, seedCapability = seed),
                onAccepted = {
                    teleportDeadlineJob?.cancel()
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
                    throw ce
                } catch (ex: Exception) {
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
    }

    suspend fun onEvent(e: SimEvent) {
        with(session) {
            when (e.message) {
                "TeleportFinish" -> {
                    val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
                    if (info == null) {
                        errorRecoveryManager?.logTelemetry(
                            "teleport",
                            "TELEPORT_FINISH_INVALID",
                            "Missing Info block in TeleportFinish event (keys=${e.body.keys})",
                        )
                        return
                    }
                    val ip = parseSimIp(info["SimIP"])
                    if (ip == null) {
                        errorRecoveryManager?.logTelemetry(
                            "teleport",
                            "TELEPORT_FINISH_INVALID",
                            "Invalid SimIP in TeleportFinish (type=${info["SimIP"]?.let { it::class.simpleName } ?: "null"})",
                        )
                        return
                    }
                    val port = parsePort(info["SimPort"])
                    if (port == null) {
                        errorRecoveryManager?.logTelemetry(
                            "teleport",
                            "TELEPORT_FINISH_INVALID",
                            "Invalid SimPort in TeleportFinish (type=${info["SimPort"]?.let { it::class.simpleName } ?: "null"})",
                        )
                        return
                    }
                    val seed = info["SeedCapability"]?.toString() ?: ""
                    val code = parseCircuitCode(info["CircuitCode"]) ?: login?.circuitCode ?: currentCircuitCode
                    val regionSizeX = parseRegionSize(info["RegionSizeX"] ?: e.body["RegionSizeX"])
                    val regionSizeY = parseRegionSize(info["RegionSizeY"] ?: e.body["RegionSizeY"])
                    handleTeleportFinish(
                        ip = ip,
                        port = port,
                        seed = seed,
                        code = code,
                        transport = RegionHandoffTransport.EVENT_QUEUE,
                        regionSizeX = regionSizeX,
                        regionSizeY = regionSizeY,
                    )
                }

                "TeleportFailed" -> {
                    val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
                    val alert = (e.body["AlertInfo"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["AlertInfo"] as? Map<*, *>)
                    val reason = listOfNotNull(info?.get("Reason"), alert?.get("Message"), e.body["Reason"])
                        .asSequence()
                        .map { it.toString().trim() }
                        .firstOrNull { it.isNotEmpty() }
                        ?: "Teleport failed"
                    onTeleportFailed(reason)
                }

                "AgentGroupDataUpdate" -> {
                    val newGroupData = e.body["NewGroupData"].asLlsdList().orEmpty()
                    val list = e.body["GroupData"].asLlsdList().orEmpty().mapIndexedNotNull { idx, g ->
                        val m = g.asLlsdMap() ?: return@mapIndexedNotNull null
                        val gid = m["GroupID"] as? UUID ?: return@mapIndexedNotNull null
                        if (gid == UUID(0, 0)) return@mapIndexedNotNull null
                        val contribution = (m["Contribution"] as? Number)?.toInt() ?: 0
                        val newEntry = newGroupData.getOrNull(idx).asLlsdMap()
                        val listInProfile = (newEntry?.get("ListInProfile") as? Boolean)
                            ?: (m["ListInProfile"] as? Boolean)
                            ?: true
                        GroupInfo(
                            id = gid,
                            name = m["GroupName"]?.toString() ?: "",
                            acceptNotices = m["AcceptNotices"] == true,
                            powers = parseGroupPowers(m["GroupPowers"]),
                            contribution = contribution,
                            listInProfile = listInProfile,
                        )
                    }
                    if (list.isNotEmpty()) applyAgentGroupList(list)
                }

                "ChatterBoxInvitation" -> {
                    val gid = e.body["session_id"] as? UUID ?: return
                    val sessionName = (e.body["session_name"] as? String)?.takeIf { it.isNotBlank() }
                    val imParams = e.body["instantmessage"].asLlsdMap()?.get("message_params").asLlsdMap()
                    val senderName = (imParams?.get("from_name") ?: e.body["from_name"])?.toString().orEmpty().ifBlank { "—" }
                    val senderId = (imParams?.get("from_id") as? UUID)?.takeIf { it != UUID(0, 0) }
                    val msgText = (imParams?.get("message") ?: e.body["message"])?.toString().orEmpty().trim()
                    val voiceChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo.parse(e.body["voice_channel_info"])
                    val senderMuted = !MuteListCodec.isLinden(senderName) && isMuted(senderId, senderName, MuteFlags.TEXT_CHAT)
                    val sessionMuted = isMuted(gid, propertyFlag = MuteFlags.TEXT_CHAT)
                    val fromGroup = imParams?.get("from_group") == true
                    val isKnownConference = gid in _conferenceSessions.value
                    val isFormalGroup = !isKnownConference && (fromGroup || _groups.value.any { it.id == gid } || gid in _activeGroupSessions.value)
                    if (isFormalGroup) {
                        sessionName?.let { applyGroupNames(mapOf(gid to it)) }
                        if (!senderMuted && !sessionMuted) {
                            if (gid in _activeGroupSessions.value) {
                                val capUrl = _capabilities.value["ChatSessionRequest"]?.takeIf { it.isNotBlank() }
                                startedGroupSessions[gid] = if (capUrl != null) {
                                    GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                                } else {
                                    GroupSessionTransport.UDP_FALLBACK
                                }
                                markGroupSessionReady(gid)
                                capUrl?.let { url ->
                                    scope.launch { postChatSessionRequest(url, "accept invitation", gid) }
                                }
                            }
                            if (msgText.isNotEmpty()) {
                                appendGroupChatEntry(gid, senderId, senderName, msgText, outgoing = senderId == agentId)
                            }
                        }
                    } else if (!senderMuted && !sessionMuted) {
                        handleIncomingConferenceInvitation(
                            confSessionId = gid,
                            senderId = senderId,
                            senderName = senderName,
                            sessionName = sessionName,
                            messageText = msgText,
                        )
                    }
                    val sessionInfo = e.body["session_info"].asLlsdMap()
                    val voiceCreds = (
                        e.body["voice_credentials"].asLlsdMap()
                            ?: e.body["voice_info"].asLlsdMap()
                            ?: sessionInfo?.get("voice_credentials").asLlsdMap()
                            ?: sessionInfo?.get("voice_info").asLlsdMap()
                        )
                    val channelUri = voiceChannelInfo?.channel
                        ?: (voiceCreds?.get("channel_uri") ?: e.body["channel_uri"])?.toString().orEmpty().trim()
                    val channelCredentials = voiceChannelInfo?.credentials
                        ?: (voiceCreds?.get("channel_credentials") ?: e.body["channel_credentials"])?.toString().orEmpty()
                    val voiceFlagged = voiceChannelInfo != null ||
                        (sessionInfo?.get("voice_enabled") == true) ||
                        (e.body["voice_enabled"] == true) ||
                        (e.body["voice_call"] == true) ||
                        channelUri.isNotEmpty()
                    val voiceSenderMuted = !MuteListCodec.isLinden(senderName) && isMuted(senderId, senderName, MuteFlags.VOICE_CHAT)
                    val voiceGroupMuted = isMuted(gid, propertyFlag = MuteFlags.VOICE_CHAT)
                    if (voiceFlagged && senderId != agentId && !voiceSenderMuted && !voiceGroupMuted) {
                        val isGroupCall = _groups.value.any { it.id == gid } || (imParams?.get("from_group") == true)
                        val callLabel = sessionName ?: resolveGroupNameOrNull(gid) ?: senderName
                        voice.onIncomingCallInvite(
                            app.linkpoint.core.voice.IncomingVoiceCall(
                                callId = gid.toString(),
                                sessionId = gid,
                                callerId = senderId,
                                callerName = senderName,
                                sessionName = callLabel,
                                channelUri = channelUri,
                                channelCredentials = channelCredentials,
                                isGroupCall = isGroupCall,
                                receivedAtMs = clock(),
                            ),
                        )
                    }
                }

                "ChatterBoxSessionStartReply" -> {
                    val sid = e.body["session_id"] as? UUID
                    val replyName = (e.body["session_name"] as? String)?.takeIf { it.isNotBlank() }
                    if (sid != null) {
                        if (sid in _conferenceSessions.value) {
                            if (replyName != null) {
                                _conferenceSessions.update { cur ->
                                    val existing = cur[sid] ?: return@update cur
                                    cur + (sid to existing.copy(title = replyName))
                                }
                            }
                        } else {
                            startedGroupSessions[sid] = GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                            markGroupSessionReady(sid)
                        }
                    }
                    val voiceChannelInfo = app.linkpoint.core.voice.VoiceChannelInfo.parse(e.body["voice_channel_info"])
                    val pending = pendingOutgoingVoiceCall
                    if (voiceChannelInfo != null && sid != null && pending != null && pending.sessionId == sid) {
                        pendingOutgoingVoiceCall = null
                        val replyLabel = replyName ?: pending.label
                        scope.launch {
                            val _ = joinMultiagentCallResult(
                                app.linkpoint.core.voice.ActiveVoiceCall(
                                    sessionId = sid,
                                    label = replyLabel,
                                    channelInfo = voiceChannelInfo,
                                    isGroupCall = pending.isGroupCall,
                                ),
                            )
                        }
                    }
                }

                "ChatterBoxSessionEventReply" -> {
                    (e.body["session_id"] as? UUID)?.let { sid ->
                        if (sid !in _conferenceSessions.value) {
                            startedGroupSessions[sid] = GroupSessionTransport.CHAT_SESSION_REQUEST_READY
                            markGroupSessionReady(sid)
                        }
                    }
                }

                "ChatterBoxSessionAgentListUpdates" -> {
                    handleChatterBoxAgentListUpdates(e.body)
                }

                "ChatterBoxForceClose" -> {
                    handleChatterBoxForceClose(e.body)
                }

                "DisplayNameUpdate" -> {
                    val updated = displayNameCache.onDisplayNameUpdate(e.body)
                    if (updated == null) {
                        avatarNamesDirty.set(false)
                        _avatarNames.value = displayNameCache.snapshot()
                    }
                }

                "SetDisplayNameReply" -> {
                    val res = DisplayNameCache.parseSetDisplayNameReply(e.body, clock())
                    if (res is SetDisplayNameResult.Accepted) {
                        displayNameCache.putConfirmed(res.avatarName)
                    }
                    setDisplayNameWait?.complete(res)
                }

                "ParcelProperties" -> {
                    val d = e.body["ParcelData"].asLlsdList()?.firstOrNull().asLlsdMap() ?: return
                    val mediaData = e.body["MediaData"].asLlsdList()?.firstOrNull().asLlsdMap()
                    // The parcel's environment version, when the sim sends it
                    // (ParcelEnvironmentBlock, LLClientView.cs:6618-6620): -1 = the
                    // parcel uses the region settings, >= 0 = its own environment.
                    val envVersion = (e.body["ParcelEnvironmentBlock"].asLlsdList()?.firstOrNull().asLlsdMap()?.get("ParcelEnvironmentVersion") as? Number)?.toInt()
                    fun int(k: String) = (d[k] as? Number)?.toInt()
                    fun u32Val(k: String): Long = when (val raw = d[k]) {
                        is Number -> raw.toLong() and 0xFFFFFFFFL

                        is ByteArray -> if (raw.size >= 4) {
                            ((raw[0].toLong() and 0xFFL) shl 24) or
                                ((raw[1].toLong() and 0xFFL) shl 16) or
                                ((raw[2].toLong() and 0xFFL) shl 8) or
                                (raw[3].toLong() and 0xFFL)
                        } else {
                            0L
                        }

                        else -> 0L
                    }
                    fun floatVal(k: String) = (d[k] as? Number)?.toFloat() ?: 0f
                    fun mediaBool(k: String): Boolean = when (val raw = mediaData?.get(k) ?: d[k]) {
                        is Boolean -> raw
                        is Number -> raw.toInt() != 0
                        else -> false
                    }
                    val ownerIsGroup = when (val raw = d["OwnerIsGroup"]) {
                        is Boolean -> raw
                        is Number -> raw.toInt() != 0
                        else -> false
                    }
                    val rawSeeAvs = d["SeeAVs"]
                    val haveNewParcelLimitData = rawSeeAvs != null
                    val seeAvatars = when (rawSeeAvs) {
                        is Boolean -> rawSeeAvs
                        is Number -> rawSeeAvs.toInt() != 0
                        else -> true
                    }
                    val authBuyerId = (d["AuthBuyerID"] as? UUID)
                        ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
                    val userLocation = parseLlsdVec3(d["UserLocation"])?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3.ZERO
                    val userLookAt = parseLlsdVec3(d["UserLookAt"])?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3(1f, 0f, 0f)
                    val otherCleanTime = int("OtherCleanTime") ?: 0
                    val prevLocalId = _parcel.value?.localId
                    val nextLocalId = int("LocalID") ?: -1
                    if (prevLocalId != null && prevLocalId != nextLocalId) {
                        _parcelObjectOwners.value = emptyList()
                    }
                    val info = ParcelInfo(
                        localId = nextLocalId,
                        name = d["Name"]?.toString() ?: "",
                        description = d["Desc"]?.toString() ?: "",
                        areaSqm = int("Area") ?: 0,
                        ownerId = (d["OwnerID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                        maxPrims = int("MaxPrims"),
                        totalPrims = int("TotalPrims"),
                        ownerPrims = int("OwnerPrims"),
                        groupPrims = int("GroupPrims"),
                        otherPrims = int("OtherPrims"),
                        tempPrims = int("TempPrims"),
                        musicUrl = d["MusicURL"]?.toString() ?: "",
                        mediaUrl = d["MediaURL"]?.toString() ?: "",
                        media = parcelMediaOf(d, mediaData),
                        parcelFlags = u32Val("ParcelFlags"),
                        groupId = (d["GroupID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                        salePrice = int("SalePrice") ?: 0,
                        passPrice = int("PassPrice") ?: 0,
                        passHours = floatVal("PassHours"),
                        landingType = int("LandingType") ?: 0,
                        authBuyerId = authBuyerId,
                        ownerIsGroup = ownerIsGroup,
                        isGroupOwned = ownerIsGroup || d["IsGroupOwned"] == true || (d["IsGroupOwned"] as? Number)?.toInt() == 1,
                        userLocation = userLocation,
                        userLookAt = userLookAt,
                        otherCleanTime = otherCleanTime,
                        parcelId = (d["ParcelID"] as? UUID)
                            ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                        obscureMusic = mediaBool("ObscureMusic"),
                        obscureMedia = mediaBool("ObscureMedia"),
                        category = int("Category") ?: 0,
                        snapshotId = (d["SnapshotID"] as? UUID)
                            ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
                        seeAvatars = seeAvatars,
                        haveNewParcelLimitData = haveNewParcelLimitData,
                    )
                    _parcel.value = info
                    _parcelPropertiesRevision.update { it + 1L }
                    val banKind = BanLineKind.classify(
                        parcelFlags = info.parcelFlags,
                        passPrice = info.passPrice,
                        ownerId = info.ownerId,
                        selfId = selfId,
                    )
                    val parcelBitmap = d["Bitmap"] as? ByteArray
                    val aabbMin = parseLlsdVec3(d["AABBMin"])?.let { Vec3(it[0], it[1], it[2]) }
                    val aabbMax = parseLlsdVec3(d["AABBMax"])?.let { Vec3(it[0], it[1], it[2]) }
                    val nextOverlayVersion = parcelOverlayState.updateRestrictedParcel(
                        localId = info.localId,
                        banLineKind = banKind,
                        bitmap = parcelBitmap,
                        aabbMin = aabbMin,
                        aabbMax = aabbMax,
                        fallbackPosition = _agentPosition.value,
                    )
                    if (nextOverlayVersion != _parcelOverlayVersion.value) {
                        _parcelOverlayVersion.value = nextOverlayVersion
                        _parcelOverlaySnapshot.value = parcelOverlayState.snapshot()
                    }
                    _parcelAllowsFly.value = (info.parcelFlags and ParcelFlags.ALLOW_FLY) != 0L
                    val parcelAllowsScripts = (info.parcelFlags and ParcelFlags.ALLOW_OTHER_SCRIPTS) != 0L ||
                        (selfId != null && info.ownerId == selfId)
                    lslBridge.onParcelScriptsChanged(parcelAllowsScripts)
                    val old = _parcelMedia.value
                    _parcelMedia.value = info.media
                    if (info.media == null || old?.url != info.media.url) _mediaPlayback.value = MediaPlayback()
                    // A new parcel (or a new environment version on this one)
                    // means a new environment — the viewer's parcel-change
                    // re-request (design §6, W-4).
                    if (info.localId >= 0) {
                        requestEnvironment(info.localId, envVersion)
                        scope.launch {
                            try {
                                voice.refreshParcelVoice()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Best-effort: parcel voice refresh must not crash the event queue.
                            }
                        }
                    }
                }

                "EnableSimulator" -> {
                    for (info in e.body["SimulatorInfo"].asLlsdList().orEmpty()) {
                        val m = info.asLlsdMap() ?: continue
                        val ip = parseSimulatorIp(m["IP"]) ?: continue
                        val port = (m["Port"] as? Number)?.toInt() ?: continue
                        val code = (m["CircuitCode"] as? Number)?.toInt() ?: login!!.circuitCode
                        val handle = parseRegionHandle(m["Handle"])
                        val regionSizeX = parseRegionSize(m["RegionSizeX"])
                        val regionSizeY = parseRegionSize(m["RegionSizeY"])
                        if (_state.value != ConnectionState.DISCONNECTED) {
                            enableChild(ip, port, code, handle, regionSizeX, regionSizeY)
                        }
                    }
                }

                "DisableSimulator" -> {
                    fun disableFromMap(m: Map<String, Any?>) {
                        val ip = parseSimulatorIp(m["IP"] ?: m["SimIP"])
                        val port = ((m["Port"] ?: m["SimPort"]) as? Number)?.toInt()
                        if (ip != null && port != null) {
                            disableChild(ip, port)
                        }
                        val handle = parseRegionHandle(m["Handle"])
                        if (handle != null) {
                            disableChildByHandle(handle)
                        }
                    }
                    val simInfos = e.body["SimulatorInfo"].asLlsdList()
                    if (!simInfos.isNullOrEmpty()) {
                        for (info in simInfos) {
                            info.asLlsdMap()?.let(::disableFromMap)
                        }
                    } else {
                        disableFromMap(e.body)
                    }
                }

                "CrossedRegion" -> {
                    val rd = (e.body["RegionData"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["RegionData"] as? Map<*, *>) ?: return
                    val info = (e.body["Info"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: (e.body["Info"] as? Map<*, *>)
                    val ip = when (val raw = rd["SimIP"]) {
                        is ByteArray -> raw.joinToString(".") { (it.toInt() and 0xFF).toString() }
                        is String -> raw
                        else -> return
                    }
                    val port = (rd["SimPort"] as? Number)?.toInt() ?: return
                    val pos = parseLlsdVec3(info?.get("Position")) ?: parseLlsdVec3(rd["Position"])
                    val lookAt = parseLlsdVec3(info?.get("LookAt")) ?: parseLlsdVec3(rd["LookAt"])
                    val regionSizeX = parseRegionSize(rd["RegionSizeX"] ?: info?.get("RegionSizeX") ?: e.body["RegionSizeX"])
                    val regionSizeY = parseRegionSize(rd["RegionSizeY"] ?: info?.get("RegionSizeY") ?: e.body["RegionSizeY"])
                    handleCrossedRegion(
                        ip = ip,
                        port = port,
                        seedCapability = rd["SeedCapability"]?.toString() ?: "",
                        initialPosition = pos,
                        initialLookAt = lookAt,
                        transport = RegionHandoffTransport.EVENT_QUEUE,
                        regionSizeX = regionSizeX,
                        regionSizeY = regionSizeY,
                    )
                }

                "AlertMessage" -> {
                    val alertData = (e.body["AlertData"] as? List<*>)?.firstOrNull().asLlsdMap()
                        ?: e.body["AlertData"].asLlsdMap()
                    val msg = (alertData?.get("Message") ?: e.body["Message"])?.toString().orEmpty()
                    val extraParams = RegionRestartAlertParser.extractAlertExtraParams(e.body)
                    if (msg.isNotBlank() || extraParams.isNotEmpty()) {
                        onAlertMessage(message = msg, modal = false, extraParams = extraParams)
                    }
                }

                "AgentAlertMessage" -> {
                    val alertData = (e.body["AlertData"] as? List<*>)?.firstOrNull().asLlsdMap()
                        ?: e.body["AlertData"].asLlsdMap()
                    val msg = (alertData?.get("Message") ?: e.body["Message"])?.toString().orEmpty()
                    val modalRaw = alertData?.get("Modal") ?: e.body["Modal"]
                    val modal = when (modalRaw) {
                        is Boolean -> modalRaw
                        is Number -> modalRaw.toInt() != 0
                        else -> false
                    }
                    if (msg.isNotBlank()) {
                        onAlertMessage(message = msg, modal = modal)
                    }
                }

                "ExperienceMessage" -> {
                    val notice = ExperienceProtocol.parseExperienceMessage(e.body)
                    if (notice != null) {
                        val senderLabel = notice.experienceName.ifBlank { notice.objectName }
                        onAlertMessage(
                            message = notice.message,
                            modal = notice.modal,
                            senderName = senderLabel,
                            senderId = notice.objectId ?: notice.experienceId,
                            senderIsObject = notice.objectId != null,
                        )
                    }
                }

                "LoadURL" -> {
                    val data = (e.body["Data"] as? List<*>)?.firstOrNull().asLlsdMap()
                        ?: e.body["Data"].asLlsdMap()
                        ?: e.body
                    val objectName = data["ObjectName"]?.toString().orEmpty()
                    val objectId = (data["ObjectID"] as? UUID)
                        ?: data["ObjectID"]?.toString()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                        ?: Messages.NULL_UUID
                    val ownerId = (data["OwnerID"] as? UUID)
                        ?: data["OwnerID"]?.toString()?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                        ?: Messages.NULL_UUID
                    val ownerIsGroup = when (val raw = data["OwnerIsGroup"]) {
                        is Boolean -> raw
                        is Number -> raw.toInt() != 0
                        else -> false
                    }
                    val message = data["Message"]?.toString().orEmpty()
                    val url = data["URL"]?.toString().orEmpty()
                    onLoadUrl(objectName, objectId, ownerId, ownerIsGroup, message, url)
                }

                "NavMeshStatusUpdate" -> {
                    pathfindingHandler.onNavMeshStatusUpdate(e.body)
                }

                "AgentStateUpdate" -> {
                    pathfindingHandler.onAgentStateUpdate(e.body)
                }

                "SimConsoleResponse" -> {
                    val responseText = e.bodyString
                        ?: (e.rawBody as? Map<*, *>)?.get("body")?.toString()
                        ?: e.rawBody?.toString()
                    if (responseText != null) {
                        onSimConsoleResponseInternal(responseText)
                    }
                }
            }
        }
    }

    /** Media settings from ParcelProperties: the basics live in ParcelData, description/size/type/loop in MediaData (or alongside, on some grids). */
    private fun parcelMediaOf(d: Map<*, *>, extra: Map<*, *>?): ParcelMedia? {
        with(session) {
            fun str(k: String) = (extra?.get(k) ?: d[k])?.toString().orEmpty()
            fun int(k: String) = ((extra?.get(k) ?: d[k]) as? Number)?.toInt() ?: 0
            fun boolOrNull(k: String): Boolean? = when (val v = extra?.get(k) ?: d[k]) {
                is Boolean -> v
                is Number -> v.toInt() != 0
                else -> null
            }
            fun bool(k: String) = boolOrNull(k) ?: false
            val url = d["MediaURL"]?.toString().orEmpty()
            val id = (d["MediaID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
            val autoScale = boolOrNull("MediaAutoScale")
            val type = mediaType(str("MediaType"))
            val desc = str("MediaDesc")
            val width = int("MediaWidth")
            val height = int("MediaHeight")
            val loop = bool("MediaLoop")
            if (url.isBlank() && id == null && autoScale != false && type.isBlank() && desc.isBlank() && width == 0 && height == 0 && !loop) return null
            return ParcelMedia(url, id, autoScale ?: false, type, desc, width, height, loop)
        }
    }

    fun applyMediaCommand(c: Incoming.ParcelMediaCommand) {
        with(session) {
            _mediaPlayback.update { cur ->
                when (c.command) {
                    0L -> MediaPlayback(MediaState.STOPPED, 0f, cur.loop)

                    // STOP
                    1L -> cur.copy(state = MediaState.PAUSED)

                    // PAUSE
                    2L -> cur.copy(state = MediaState.PLAYING)

                    // PLAY
                    3L -> MediaPlayback(MediaState.PLAYING, cur.timeSeconds, true)

                    // LOOP
                    6L -> cur.copy(timeSeconds = c.time.coerceAtLeast(0f))

                    // TIME: seek
                    8L -> MediaPlayback()

                    // UNLOAD
                    13L -> cur.copy(loop = c.time != 0f)

                    // LOOP_SET
                    else -> cur // texture/url/agent/align/type/size/desc arrive as a ParcelMediaUpdate
                }
            }
            if (c.command == 8L) _parcelMedia.value = null
        }
    }
}
