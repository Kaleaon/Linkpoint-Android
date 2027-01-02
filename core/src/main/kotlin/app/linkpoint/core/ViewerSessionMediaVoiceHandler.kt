package app.linkpoint.core

import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.parcel.ParcelOverlaySnapshot
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimTracker
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.UUID

internal fun ViewerSession.resetRegionStateForTeleportTest() {
    resetObjectMetadataState(clearKnownNames = false)
    requestedObjectProps.clear()
}

internal fun ViewerSession.putResolvedLandmarkForTest(id: UUID, landmark: ResolvedLandmark) {
    synchronized(resolvedLandmarksLock) {
        val current = _resolvedLandmarks.value
        if (current !== indexedResolvedLandmarksSnapshot) {
            rebuildResolvedLandmarkEnrichmentIndexesLocked(current)
        }
        val next = LinkedHashMap<UUID, ResolvedLandmark>(current.size + 1)
        next.putAll(current)
        val prev = next.put(id, landmark)
        indexLandmarkForEnrichmentLocked(id, prev, landmark)
        publishResolvedLandmarksLocked(next)
    }
}

internal fun ViewerSession.createCircuit(circuitScope: CoroutineScope, host: String, port: Int): Circuit = run {
    (
        circuitFactory?.invoke(circuitScope, host, port) ?: Circuit(
            scope = circuitScope,
            remote = InetSocketAddress(endpointPolicy.resolveAndValidate(host).first(), port),
            monotonicClock = monotonicClock,
            pingIntervalMs = pingIntervalMs,
            pingTimeoutMs = pingTimeoutMs,
            maxMissedPings = maxMissedPings,
            endpointPolicy = endpointPolicy,
            socks5ProxyProvider = socks5ProxyProvider,
        )
        ).also { created ->
        activeCircuitPingSilenceMs()?.let(created::setPingSilenceMs)
    }
}

/** Hydrates the session's recent-people list from per-account local storage. */
internal fun ViewerSession.hydrateRecentPeopleImpl(entries: List<RecentPerson>) {
    _recentPeople.value = recentPeopleTracker.hydrate(
        persistedEntries = entries,
        selfId = agentIdBacking,
        knownNameLookup = { id -> names[id] },
    )
}

internal fun ViewerSession.resetAutoPilotTrackingLocked() {
    autoPilotBestProgressDist = Float.POSITIVE_INFINITY
    autoPilotLastProgressAtMs = 0L
    autoPilotBestVerticalDist = Float.POSITIVE_INFINITY
    autoPilotLastVerticalProgressAtMs = 0L
    autoPilotFlightSuppression = null
    autoPilotLastParcelAllowsFly = null
    autoPilotTrackedTargetX = Float.NaN
    autoPilotTrackedTargetY = Float.NaN
    autoPilotTrackedTargetZ = Float.NaN
}

internal fun ViewerSession.activeRegionBounds(): Pair<Float, Float> {
    val reg = _region.value
    val sx = RegionInfo.sanitizeSizeMeters(reg?.regionSizeX) ?: activeRegionSizeX
    val sy = RegionInfo.sanitizeSizeMeters(reg?.regionSizeY) ?: activeRegionSizeY
    return sx to sy
}

/**
 * Emits a user-facing error notice onto [notices] so root UI snackbar collectors present it.
 */
internal fun ViewerSession.postErrorNoticeImpl(
    message: String,
    typedReason: SessionNoticeReason = SessionNoticeReason.Generic(message),
    expectedUserError: Boolean = true,
    reasonCode: String? = null,
) {
    if (message.isBlank()) return
    val _ = _notices.tryEmit(
        ViewerNotice.Error(
            text = message,
            typedReason = typedReason,
            expectedUserError = expectedUserError,
            reasonCode = reasonCode,
        ),
    )
}

internal fun ViewerSession.clearParcelOverlayState() {
    _parcelOverlayVersion.value = parcelOverlayState.clear()
    _parcelOverlaySnapshot.value = ParcelOverlaySnapshot.EMPTY
}

/**
 * Active (non-expired) local chat utterances buffered per speaking avatar (and optionally per
 * speaking in-world object when [includeObjects] is true) for 3D overhead chat bubbles.
 */
internal fun ViewerSession.activeOverheadChatUtterancesImpl(
    nowMs: Long = this@activeOverheadChatUtterancesImpl.clock(),
    maxAgeMs: Long = OverheadChatBuffer.DEFAULT_FADE_DURATION_MS,
    includeObjects: Boolean = false,
): Map<UUID, List<OverheadChatUtterance>> = run {
    overheadChatBuffer.snapshotActive(
        nowMs = nowMs,
        maxAgeMs = maxAgeMs,
        includeObjects = includeObjects,
    )
}

/**
 * Records an inbound 1-to-1 IM typing signal. A start (or a repeated
 * start, which some clients send while typing continues) refreshes
 * the peer's expiry deadline; a stop or a delivered message clears
 * it. Peers whose stop never arrives — peer crash, lost packet,
 * offline queue replay — expire instead of showing as typing for
 * the rest of the session.
 */
internal fun ViewerSession.noteTypingPeer(from: UUID, typing: Boolean) {
    if (from == Messages.NULL_UUID || from == agentIdBacking) return
    if (!typing) {
        typingPeerTracker.noteStop(from)
        _typingPeers.update { it - from }
        return
    }
    val deadline = typingPeerTracker.noteStart(from, clock())
    _typingPeers.update { it + from }
    scope.launch {
        delay((deadline - clock()).coerceAtLeast(1L))
        val expired = typingPeerTracker.expireDue(clock())
        if (expired.isNotEmpty()) {
            _typingPeers.update { it - expired }
        }
    }
}

/**
 * Records an inbound local-chat typing signal (`ChatType.START_TYPING` / `STOP_TYPING`) for a
 * nearby avatar. Refreshes the 20-second TTL deadline on start and clears immediately on stop,
 * delivered local chat, mute purge, or session disconnect/region clear.
 */
internal fun ViewerSession.noteLocalTypingPeer(from: UUID, fromName: String, typing: Boolean) {
    if (from == Messages.NULL_UUID || from == agentIdBacking) return
    if (!typing) {
        synchronized(localTypingLock) {
            localTypingPeerTracker.noteStop(from)
            _localTypingPeers.update { current -> if (from in current) current - from else current }
        }
        return
    }
    val resolvedName = fromName.trim().ifEmpty { names[from]?.trim().orEmpty() }
    val deadline = synchronized(localTypingLock) {
        val nextDeadline = localTypingPeerTracker.noteStart(from, clock())
        _localTypingPeers.update { it + (from to resolvedName) }
        nextDeadline
    }
    scope.launch {
        delay((deadline - clock()).coerceAtLeast(1L))
        synchronized(localTypingLock) {
            val expired = localTypingPeerTracker.expireDue(clock())
            if (expired.isNotEmpty()) {
                _localTypingPeers.update { it - expired }
            }
        }
    }
}

internal fun ViewerSession.clearLocalTypingPeers() {
    synchronized(localTypingLock) {
        localTypingPeerTracker.clear()
        _localTypingPeers.value = emptyMap()
    }
}

internal fun ViewerSession.clearTypingPeers() {
    typingPeerTracker.clear()
    _typingPeers.value = emptySet()
    clearLocalTypingPeers()
}

/**
 * Updates outgoing typing animation and indicator preferences. Disabling any option while
 * typing is currently active immediately sends the matching stop packet (`AgentAnimation`,
 * `ChatType.STOP_TYPING`, or `ImDialog.TYPING_STOP`) and clears lock-guarded state.
 */
internal fun ViewerSession.updateTypingSettingsImpl(
    playTypingAnimation: Boolean = this@updateTypingSettingsImpl.typingSettingsBacking.playTypingAnimation,
    sendLocalTypingIndicators: Boolean = this@updateTypingSettingsImpl.typingSettingsBacking.sendLocalTypingIndicators,
    sendImTypingIndicators: Boolean = this@updateTypingSettingsImpl.typingSettingsBacking.sendImTypingIndicators,
) {
    updateTypingSettings(
        OutgoingTypingSettings(
            playTypingAnimation = playTypingAnimation,
            sendLocalTypingIndicators = sendLocalTypingIndicators,
            sendImTypingIndicators = sendImTypingIndicators,
        ),
    )
}

/**
 * Updates outgoing typing animation and indicator preferences using [settings]. Disabling any
 * option while typing is currently active immediately sends the matching stop packet and clears
 * lock-guarded state.
 */
internal fun ViewerSession.updateTypingSettingsImpl(settings: OutgoingTypingSettings) {
    var imPeersToStop: List<UUID> = emptyList()
    synchronized(outgoingTypingLock) {
        typingSettingsBacking = settings
        if (!settings.sendImTypingIndicators && outgoingImTypingPeers.isNotEmpty()) {
            imPeersToStop = outgoingImTypingPeers.toList()
            outgoingImTypingPeers.clear()
        }
    }
    if (!settings.sendLocalTypingIndicators || !settings.playTypingAnimation) {
        stopOutgoingLocalTyping(
            stopIndicator = !settings.sendLocalTypingIndicators,
            stopAnimation = !settings.playTypingAnimation,
        )
    }
    val c = circuit ?: return
    if (imPeersToStop.isNotEmpty()) {
        val fromName = login?.fullName
        if (fromName != null) {
            for (peerId in imPeersToStop) {
                c.send(Messages.instantMessage(agentId, sessionId, fromName, peerId, "", dialog = ImDialog.TYPING_STOP))
            }
        }
    }
}

internal fun ViewerSession.resetOutgoingTypingState() {
    synchronized(outgoingTypingLock) {
        localTypingIndicatorSent = false
        updateTypingAgentStateLocked(false)
        activeTypingAnimationId = null
        outgoingImTypingPeers.clear()
    }
    _selfAnimationSources.value = emptyList()
    _selfActiveAnimations.value = emptySet()
    localAnimationTracker.clear()
    localOneShotAnimationCoordinator.reset()
    advanceSimulatorAnimationEpoch()
}

internal suspend fun <T> ViewerSession.withOutfitMutationLock(
    folderId: UUID? = null,
    block: suspend () -> T,
): T {
    outfitMutationMutex.lock()
    val generation = synchronized(outfitMutationStateLock) {
        outfitMutationGeneration += 1
        _isOutfitMutationBusy.value = true
        _activeOutfitOperationFolderId.value = folderId
        outfitMutationGeneration
    }
    try {
        return block()
    } finally {
        // Clear the busy flag only after unlocking: clearing it first let
        // observers see "idle" while the mutex was still held, so the next
        // outfit action failed fast with the busy error even though the
        // previous (often background prefetch-completion) operation was
        // already finished. The generation check keeps a finishing holder
        // from clearing the flag of a successor that already took the lock.
        outfitMutationMutex.unlock()
        synchronized(outfitMutationStateLock) {
            if (outfitMutationGeneration == generation) {
                _activeOutfitOperationFolderId.value = null
                _isOutfitMutationBusy.value = false
            }
        }
    }
}

internal fun ViewerSession.emitOutfitMutationBusyError(): OutfitActionResult.Failed {
    val msg = "Another outfit operation is in progress; please wait."
    val _ = _notices.tryEmit(ViewerNotice.Error(msg, typedReason = SessionNoticeReason.OutfitOperationInProgress))
    return OutfitActionResult.Failed(msg)
}

internal fun ViewerSession.outfitMutationBusyResult(): OutfitActionResult.Failed? {
    if (!outfitMutationMutex.isLocked) return null
    return emitOutfitMutationBusyError()
}

internal fun ViewerSession.clearMuteXfers() {
    val entries = activeMuteXfers.values.toList()
    activeMuteXfers.clear()
    for (xfer in entries) {
        xfer.timeoutJob?.cancel()
    }
}

internal fun ViewerSession.publishRlvaRestrictionsState() {
    _rlvaRestrictions.value = rlva.activeRestrictions()
    _rlvaVisionSphere.value = rlva.visionSphereState()
    onRlvaRestrictionsChangedForServerDm()
}

internal fun ViewerSession.setRlvaEnabledImpl(enabled: Boolean) {
    rlva.enabled = enabled
    if (!enabled) rlva.clearAll()
    publishRlvaRestrictionsState()
}

internal fun ViewerSession.releaseRlvaObjectImpl(objectId: UUID) {
    releaseRlvaObjectAndDispatch(objectId)
}

internal fun ViewerSession.releaseRlvaObjectAndDispatch(
    objectId: UUID,
    publishOnlyWhenEnabled: Boolean = false,
) {
    val effects = rlva.releaseObjectWithEffects(objectId)
    dispatchRlvaReleaseEffects(effects, publishOnlyWhenEnabled = publishOnlyWhenEnabled)
}

internal fun ViewerSession.releaseRlvaObjectsAndDispatch(
    objectIds: Collection<UUID>,
    publishOnlyWhenEnabled: Boolean = false,
) {
    if (objectIds.isEmpty()) return
    val effects = rlva.releaseObjectsWithEffects(objectIds)
    dispatchRlvaReleaseEffects(effects, publishOnlyWhenEnabled = publishOnlyWhenEnabled)
}

internal fun ViewerSession.dispatchRlvaReleaseEffects(
    effects: List<RlvaEffect>,
    publishOnlyWhenEnabled: Boolean = false,
) {
    if (!publishOnlyWhenEnabled || rlva.enabled) {
        publishRlvaRestrictionsState()
    }
    if (effects.isNotEmpty()) {
        dispatchRlvaEffects(effects)
    }
}

internal fun ViewerSession.clearRlvaRestrictionsImpl() {
    rlva.clearAll()
    _rlvaRestrictions.value = emptyList()
    _rlvaVisionSphere.value = RlvaVisionSphereState.INACTIVE
    onRlvaRestrictionsChangedForServerDm()
}

/** Snapshot of currently worn wearable and attachment inventory item IDs (including COF links). */
internal fun ViewerSession.wornItemIdsSnapshot(): Set<UUID> {
    val out = HashSet<UUID>()
    for (layers in wornWearables.value.values) {
        for (w in layers) {
            out += w.itemId
        }
    }
    out += attachmentStateReconciler.snapshotAttachedItemIds()
    val inv = _inventory.value
    val cofId = currentOutfitFolderId()
    if (cofId != null) {
        for (item in inv.items[cofId].orEmpty()) {
            out += item.id
            out += inv.linkTargetId(item)
        }
    }
    return out
}

internal fun ViewerSession.clearTerrainXfers(reason: String = "Connection closed during terrain RAW transfer.") {
    val error = java.io.IOException(reason)
    val downloadXfers = activeTerrainDownloadXfers.values.toList()
    activeTerrainDownloadXfers.clear()
    val downloads = pendingTerrainDownloads.values.toList()
    pendingTerrainDownloads.clear()
    for (d in downloads) {
        val _ = d.completion.completeExceptionally(error)
    }
    for (x in downloadXfers) {
        val _ = x.download.completion.completeExceptionally(error)
    }
    val uploadXfers = activeTerrainUploadXfers.values.toList()
    activeTerrainUploadXfers.clear()
    for (x in uploadXfers) {
        synchronized(x) {
            x.retryJob?.cancel()
            x.retryJob = null
        }
        val _ = x.upload.completion.completeExceptionally(error)
    }
    val uploads = pendingTerrainUploads.values.toList()
    pendingTerrainUploads.clear()
    for (u in uploads) {
        val _ = u.completion.completeExceptionally(error)
    }
}

internal fun ViewerSession.setRegionForTest(region: RegionInfo) {
    activeRegionSizeX = RegionInfo.sanitizeSizeMeters(region.regionSizeX) ?: RegionInfo.DEFAULT_SIZE_METERS
    activeRegionSizeY = RegionInfo.sanitizeSizeMeters(region.regionSizeY) ?: RegionInfo.DEFAULT_SIZE_METERS
    _region.value = region
    seedCurrentRegionMapBlock()
}

private fun ViewerSession.cancelScriptRunningQueryJobs() {
    val jobs = scriptRunningQueryJobs.values.toList()
    scriptRunningQueryJobs.clear()
    for (job in jobs) {
        job.cancel()
    }
}

private fun ViewerSession.cancelTaskInventoryRefreshJobs() {
    val jobs = taskInventoryRefreshJobs.values.toList()
    taskInventoryRefreshJobs.clear()
    for (job in jobs) {
        job.cancel()
    }
}

private fun ViewerSession.cancelTaskDropFolderRefreshJobs() {
    val jobs = taskDropFolderRefreshJobs.values.toList()
    taskDropFolderRefreshJobs.clear()
    for (job in jobs) {
        job.cancel()
    }
}

internal fun ViewerSession.clearTaskInventoryXfers() {
    val entries = activeTaskInvXfers.values.toList()
    activeTaskInvXfers.clear()
    for (xfer in entries) {
        xfer.timeoutJob?.cancel()
    }
    cancelScriptRunningQueryJobs()
    cancelTaskInventoryRefreshJobs()
    cancelTaskDropFolderRefreshJobs()
}

/**
 * Automatically queries running status for loaded LSL scripts in bounded, paced batches
 * so large multi-script objects do not flood the simulator UDP circuit.
 */
internal fun ViewerSession.scheduleScriptRunningQueries(objectId: UUID, items: List<TaskInventoryItem>) {
    val previous = scriptRunningQueryJobs.remove(objectId)
    previous?.cancel()
    val limit = maxAutoScriptRunningQueries.coerceAtLeast(0)
    if (limit == 0 || _state.value != ConnectionState.CONNECTED) return
    val scriptIds = items.asSequence()
        .filter { it.isScript }
        .map { it.itemId }
        .distinct()
        .take(limit)
        .toList()
    if (scriptIds.isEmpty()) return
    val batchSize = scriptRunningQueryBatchSize.coerceAtLeast(1)
    val batchDelayMs = scriptRunningQueryBatchDelayMs.coerceAtLeast(0L)
    val queryJob = scope.launch(start = CoroutineStart.LAZY) {
        val chunks = scriptIds.chunked(batchSize)
        for ((index, chunk) in chunks.withIndex()) {
            if (_state.value != ConnectionState.CONNECTED) break
            val activeCircuit = circuit ?: break
            for (itemId in chunk) {
                if (_state.value != ConnectionState.CONNECTED) break
                activeCircuit.send(Messages.getScriptRunning(agentId, sessionId, objectId, itemId))
            }
            if (index < chunks.lastIndex && batchDelayMs > 0L) {
                delay(batchDelayMs)
            }
        }
    }
    scriptRunningQueryJobs.put(objectId, queryJob)?.cancel()
    val _ = queryJob.invokeOnCompletion {
        val _ = scriptRunningQueryJobs.remove(objectId, queryJob)
    }
    val _ = queryJob.start()
}

internal fun ViewerSession.putTaskInventory(taskId: UUID, items: List<TaskInventoryItem>) {
    taskInventoriesBacking[taskId] = items
    _taskInventories.value = taskInventoriesBacking.toMap()
}

internal fun ViewerSession.putTaskInventoryState(taskId: UUID, state: TaskInventoryLoadState) {
    taskInventoryStatesBacking[taskId] = state
    _taskInventoryStates.value = taskInventoryStatesBacking.toMap()
}

internal fun ViewerSession.clearTaskInventoryCaches() {
    clearTaskInventoryXfers()
    taskInventoriesBacking.clear()
    taskInventoryStatesBacking.clear()
    _taskInventories.value = emptyMap()
    _taskInventoryStates.value = emptyMap()
}

internal fun ViewerSession.cancelProfileWaits() {
    profileWaits.values.forEach { it.cancel() }
    profileWaits.clear()
}

internal fun ViewerSession.resetPresenceState() {
    synchronized(presenceInactivityLock) {
        presenceInactivityJob?.cancel()
        presenceInactivityJob = null
        drainPresenceInactivityWake()
        presenceInactivityTracker.reset(monotonicClock(), inForeground = _inForeground.value)
        _autoAwayActive.value = false
    }
    _presenceConfig.update { it.copy(status = PresenceStatus.ONLINE) }
    presenceAutoReplyPolicy.clearHistory()
    syncEffectiveDoNotDisturb()
}

internal fun ViewerSession.resetSessionState() {
    val originBeforeReset = inventoryOriginScope ?: snapshotCurrentOriginScope()
    inventoryOriginScope = null
    resetEnvironmentState()
    _viewerTime.value = null
    cancelProfileWaits()
    setDisplayNameWait?.cancel()
    setDisplayNameWait = null
    login = null
    agentIdBacking = null
    sessionIdBacking = null
    secureSessionId = Messages.NULL_UUID
    voice.localAgentId = null
    materialWriter.clear()
    materialEditInFlight = false
    legacyMaterialEditInFlight = false
    inFlightLibraryItemCopies.clear()
    inFlightLibraryFolderCopies.clear()
    inFlightLinkTargetFetches.clear()
    _activeOutfitOperationFolderId.value = null
    _isOutfitMutationBusy.value = false
    resetPresenceState()
    resetInventoryStateForSessionReset(originBeforeReset)
    _friends.value = emptyList()
    _outgoingFriendRequests.value = emptySet()
    _groups.value = emptyList()
    names.clear()
    requestedNames.clear()
    knownNamesDirty.set(false)
    avatarNamesDirty.set(false)
    _knownNames.value = emptyMap()
    _avatarNames.value = emptyMap()
    resetDerivedInventoryCountersAndCreatorNames()
    synchronized(avatarGroupsLock) {
        avatarGroupsBacking.clear()
        _avatarGroups.value = emptyMap()
    }
    displayNameCache.clear()
    clearRecentPeople()
    _chat.value = emptyList()
    resetUnreadCounts()
    applyMuteEntries(emptyList(), persistToCache = false)
    _region.value = null
    _regionRestartState.value = null
    _balance.value = null
    _parcel.value = null
    cancelRegionEntryParcelPropertiesFallback()
    parcelPropertiesState.clearOnRegionChangeOrDisconnect()
    _parcelOverlay.value = ParcelOverlayGrid.EMPTY
    _estateCovenant.value = null
    _estateAccess.value = EstateAccessState()
    _estateSettings.value = EstateSettingsState()
    _telehubState.value = TelehubState()
    pathfindingHandler.reset()
    _knownGroupNames.value = emptyMap()
    clearLandStatState()
    _offers.value = emptyList()
    _resolvedLures.value = emptyList()
    _dialogs.value = emptyList()
    clearDialogHistoryAndMacros(fromDisconnect = true)
    _scriptDebugState.value = scriptDebugStore.clearAll()
    overheadChatBuffer.clear()
    scene.clear()
    heightmap.clear()
    worldRegions.clearAll()
    _terrainVersion.value = 0
    clearParcelOverlayState()
    resetMediaWaterAndCollisionState()
}

private fun ViewerSession.resetMediaWaterAndCollisionState() {
    val jobsToCancel = mediaFetchJobs.values.toList()
    mediaFetchJobs.clear()
    jobsToCancel.forEach { it.cancel() }
    lastFetchedMediaVersion.clear()
    mediaFetchCooldownUntil.clear()
    _parcelMedia.value = null
    _mediaPlayback.value = MediaPlayback()
    mediaImpls.clear()
    bumpMediaImplRevision()
    clearMediaFrameQueue()
    waterPrimTracker.clear()
    _waterPrims.value = emptyMap()
    _meanCollisions.value = emptyList()
    meanCollisionCooldowns.clear()
}

internal fun ViewerSession.validateUploaderUrl(uploaderUrl: String) {
    val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(uploaderUrl)
    val _ = endpointPolicy.validateUrl(uploaderUrl, allowUnresolvedHost = true)
}

/**
 * Killer Frost water prims (studio-plan/water-prims-format.md, Phase 5
 * track): after an object batch lands, any in-world prim whose hover text
 * is exactly one U+2800 marker gets its description fetched via
 * `RequestObjectPropertiesFamily`; the description is parsed when the reply
 * arrives (see the `ObjectPropertiesFamily` branch). Viewers only re-read
 * when the marker (re)appears, so the tracker fires once per appearance;
 * clearing the marker drops the settings. Bounded per batch like the media
 * fetches; the next batch picks up the rest. Attachments are ignored.
 */
internal fun ViewerSession.checkWaterPrimMarkers(killed: Set<UUID> = emptySet()) {
    if (killed.isNotEmpty()) {
        if (_waterPrims.value.isNotEmpty() && _waterPrims.value.keys.any { it in killed }) {
            _waterPrims.update { it - killed }
        }
        waterPrimTracker.removeAll(killed)
    }
    val dirty = scene.drainDirtyWaterObjects()
    if (dirty.isEmpty()) return
    val c = circuit
    val selfId = agentIdBacking
    val sid = sessionIdBacking
    var launched = 0
    for (obj in dirty) {
        val id = obj.fullId ?: continue
        val isMarker = WaterPrim.isWaterMarker(obj.text)
        if (!isMarker && !waterPrimTracker.isMarked(id)) continue
        val attached = obj.attachmentPoint != 0 || scene.attachmentRoot(obj) != null
        when (waterPrimTracker.note(id, isMarker, !attached && !obj.isAvatar)) {
            is WaterPrimTracker.Event.Fetch -> {
                if (c == null || selfId == null || sid == null || launched >= MAX_WATER_PRIM_FETCHES_PER_SYNC) {
                    scene.requeueDirtyWater(obj.localId)
                    continue
                }
                launched++
                waterPrimTracker.markFetched(id)
                c.send(Messages.requestObjectPropertiesFamily(selfId, sid, id))
            }

            is WaterPrimTracker.Event.Clear -> _waterPrims.update { it - id }

            WaterPrimTracker.Event.None -> Unit
        }
    }
}

internal fun ViewerSession.onSimStats(stats: Map<Int, Float>, nowMs: Long = this@onSimStats.clock()): Boolean = synchronized(simTelemetryLock) {
    val last = lastSimTelemetryEmitAtMs
    if (last > 0L && (nowMs - last) in 0L until SimStatId.MIN_TELEMETRY_INTERVAL_MS) {
        return false
    }
    lastSimTelemetryEmitAtMs = nowMs
    val c = circuit
    val rtt = c?.lastPingRttMs?.takeIf { it >= 0L }
    val loss = c?.telemetrySnapshot()?.windowPacketLossRatio ?: 0f
    val prev = _simTelemetry.value
    _simTelemetry.value = SimTelemetry(
        simFps = stats[SimStatId.SIM_FPS] ?: prev.simFps,
        timeDilation = stats[SimStatId.TIME_DILATION]?.coerceIn(0f, 1f) ?: prev.timeDilation,
        physicsFps = stats[SimStatId.PHYSICS_FPS] ?: prev.physicsFps,
        pingRttMs = rtt ?: prev.pingRttMs,
        packetLossRatio = loss,
        activeAgents = stats[SimStatId.AGENTS]?.toInt() ?: prev.activeAgents,
        activeScripts = stats[SimStatId.ACTIVE_SCRIPTS]?.toInt() ?: prev.activeScripts,
        updatedAtMs = nowMs,
        frameTimeMs = stats[SimStatId.FRAME_MS] ?: prev.frameTimeMs,
        netTimeMs = stats[SimStatId.NET_TIME] ?: prev.netTimeMs,
        physicsTimeMs = stats[SimStatId.PHYSICS_TIME] ?: prev.physicsTimeMs,
        scriptsTimeMs = stats[SimStatId.SCRIPTS_TIME] ?: prev.scriptsTimeMs,
        agentTimeMs = stats[SimStatId.AGENT_TIME] ?: prev.agentTimeMs,
        imageTimeMs = stats[SimStatId.IMAGE_TIME] ?: prev.imageTimeMs,
        simObjects = stats[SimStatId.SIM_OBJECTS]?.toInt() ?: prev.simObjects,
        activeObjects = stats[SimStatId.SIM_ACTIVE_OBJECTS]?.toInt() ?: prev.activeObjects,
        spareTimeMs = stats[SimStatId.SIM_SPARE_MS] ?: prev.spareTimeMs,
        sleepTimeMs = stats[SimStatId.SIM_SLEEP_MS] ?: prev.sleepTimeMs,
        scriptIps = stats[SimStatId.SIM_SCRIPT_IPS] ?: prev.scriptIps,
        inPps = stats[SimStatId.SIM_IN_PPS] ?: prev.inPps,
        outPps = stats[SimStatId.SIM_OUT_PPS] ?: prev.outPps,
    )
    return true
}

/**
 * Switch the session's active grid capability namespace to [grid], clearing any stale
 * capability URLs, seed URLs, `SimulatorFeatures`, and voice grid state from a prior grid.
 */
internal fun ViewerSession.setActiveGridImpl(grid: Grid) {
    val previousGridKey = currentGridKey.trim().lowercase()
        .ifEmpty { capabilitySeparator.activeGridKey().trim().lowercase() }
    val targetGridKey = grid.key.trim().lowercase()
    cancelActiveCapsJob()
    cancelVoiceRegionEntryJob()
    cancelGestureFetchJobs()
    cancelAllGesturePlayback()
    currentSeedCapability = ""
    seedCapabilityConsumed = false
    if (_state.value == ConnectionState.DISCONNECTED) {
        resetSessionState()
    } else {
        resetEnvironmentState()
        _viewerTime.value = null
        cancelProfileWaits()
        if (previousGridKey != targetGridKey) {
            clearRecentPeople()
        }
    }
    val profile = capabilitySeparator.switchGrid(grid, resetTargetSessionCaps = true)
    _capabilities.value = emptyMap()
    _gridCapabilityProfile.value = profile
    resetVoiceForGrid(grid.key)
}

internal fun ViewerSession.resetVoiceForGrid(newGridKey: String) {
    val previousGridKey = voice.gridKey?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val targetGridKey = newGridKey.trim().lowercase().takeIf { it.isNotEmpty() }
    voice.resetForGridSwitch(newGridKey)
    if (previousGridKey != null && previousGridKey != targetGridKey) {
        pendingOutgoingVoiceCall = null
        _activeVoiceChannelLabel.value = null
        _activeMultiagentCall.value = null
    }
}

/** Replaces the voice-processing settings (per-account preference; the shell persists them). */
internal fun ViewerSession.updateVoiceProcessingSettingsImpl(settings: app.linkpoint.core.voice.VoiceProcessingSettings) {
    _voiceProcessingSettings.value = settings
    voice.applyVoiceProcessing(settings)
}

/**
 * Initiate a multiagent voice call for a group or direct IM session by posting `"call"` to
 * `ChatSessionRequest`, returning a typed [app.linkpoint.core.voice.VoiceActionResult].
 */
internal suspend fun ViewerSession.startVoiceCallResultImpl(
    sessionId: UUID,
    label: String,
    isGroupCall: Boolean = true,
    targetAgentId: UUID? = null,
): app.linkpoint.core.voice.VoiceActionResult {
    if (!RlvaImGate.checkStartVoiceCallOrNotice(this, sessionId, label, isGroupCall, targetAgentId)) {
        return app.linkpoint.core.voice.VoiceActionResult.Failure(
            app.linkpoint.core.voice.VoiceFailure.RlvaRestricted(),
        )
    }
    val capUrl = _capabilities.value["ChatSessionRequest"]
        ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
            app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest"),
        )
    val cleanLabel = label.trim().ifEmpty { "Voice Call" }
    pendingOutgoingVoiceCall = PendingOutgoingVoiceCall(sessionId, cleanLabel, isGroupCall)
    val params = if (!isGroupCall && targetAgentId != null) listOf(targetAgentId) else null
    val res = postChatSessionRequest(capUrl, "call", sessionId, params)
    if (!res.ok) {
        if (pendingOutgoingVoiceCall?.sessionId == sessionId) pendingOutgoingVoiceCall = null
        return app.linkpoint.core.voice.VoiceActionResult.Failure(res.toSignalingFailure())
    }
    val channelInfo = res.voiceChannelInfo
    if (channelInfo != null) {
        pendingOutgoingVoiceCall = null
        return joinMultiagentCallResult(
            app.linkpoint.core.voice.ActiveVoiceCall(
                sessionId = sessionId,
                label = cleanLabel,
                channelInfo = channelInfo,
                isGroupCall = isGroupCall,
            ),
        )
    }
    return app.linkpoint.core.voice.VoiceActionResult.Success
}

/**
 * Initiate a multiagent voice call for a group or direct IM session by posting `"call"` to
 * `ChatSessionRequest`. Joins immediately if `voice_channel_info` is returned synchronously;
 * otherwise awaits `ChatterBoxSessionStartReply` carrying `voice_channel_info`.
 */
internal suspend fun ViewerSession.startVoiceCallImpl(
    sessionId: UUID,
    label: String,
    isGroupCall: Boolean = true,
    targetAgentId: UUID? = null,
): Boolean = run {
    startVoiceCallResult(sessionId, label, isGroupCall, targetAgentId).isSuccess
}

/** Accept a pending incoming voice call invitation with typed failure reporting. */
internal suspend fun ViewerSession.acceptVoiceCallResultImpl(
    call: app.linkpoint.core.voice.IncomingVoiceCall? = this@acceptVoiceCallResultImpl.voice.incomingCall.value,
): app.linkpoint.core.voice.VoiceActionResult {
    val target = call ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
        app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No incoming voice call to accept"),
    )
    if (!RlvaImGate.checkAcceptVoiceCallOrNotice(this, target)) {
        if (voice.incomingCall.value?.sessionId == target.sessionId) {
            voice.clearIncomingCall()
        }
        return app.linkpoint.core.voice.VoiceActionResult.Failure(
            app.linkpoint.core.voice.VoiceFailure.RlvaRestricted(),
        )
    }
    if (voice.incomingCall.value?.sessionId == target.sessionId) {
        voice.clearIncomingCall()
    }
    var channelInfo = target.channelInfo
    val capUrl = _capabilities.value["ChatSessionRequest"]
    var signalingFailure: app.linkpoint.core.voice.VoiceFailure.SignalingError? = null
    if (capUrl != null) {
        val res = postChatSessionRequest(capUrl, "accept invitation", target.sessionId)
        if (!res.ok) {
            signalingFailure = res.toSignalingFailure()
        }
        res.voiceChannelInfo?.let { channelInfo = it }
        if (channelInfo == null && res.body != null) {
            val creds = res.body["voice_credentials"].asLlsdMap() ?: res.body["voice_info"].asLlsdMap()
            val uri = (creds?.get("channel_uri") ?: res.body["channel_uri"])?.toString().orEmpty().trim()
            val cred = (creds?.get("channel_credentials") ?: res.body["channel_credentials"])?.toString().orEmpty()
            if (uri.isNotEmpty() && cred.isNotEmpty()) {
                channelInfo = app.linkpoint.core.voice.VoiceChannelInfo(channel = uri, credentials = cred)
            }
        }
    }
    val resolvedChannel = channelInfo ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
        when {
            signalingFailure != null -> signalingFailure

            capUrl == null -> app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest")

            else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                detail = "Voice call invitation did not include channel credentials",
            )
        },
    )
    return joinMultiagentCallResult(
        app.linkpoint.core.voice.ActiveVoiceCall(
            sessionId = target.sessionId,
            label = target.label,
            channelInfo = resolvedChannel,
            isGroupCall = target.isGroupCall,
        ),
    )
}

/** Decline a pending incoming voice call invitation with typed failure reporting. */
internal suspend fun ViewerSession.declineVoiceCallResultImpl(
    call: app.linkpoint.core.voice.IncomingVoiceCall? = this@declineVoiceCallResultImpl.voice.incomingCall.value,
): app.linkpoint.core.voice.VoiceActionResult {
    val target = call ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
        app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No incoming voice call to decline"),
    )
    if (voice.incomingCall.value?.sessionId == target.sessionId) {
        voice.rejectIncomingCall(target.callId)
    }
    val capUrl = _capabilities.value["ChatSessionRequest"]
        ?: return app.linkpoint.core.voice.VoiceActionResult.Failure(
            app.linkpoint.core.voice.VoiceFailure.MissingCapability("ChatSessionRequest"),
        )
    val res = postChatSessionRequest(capUrl, "decline invitation", target.sessionId)
    return if (res.ok) {
        app.linkpoint.core.voice.VoiceActionResult.Success
    } else {
        app.linkpoint.core.voice.VoiceActionResult.Failure(res.toSignalingFailure())
    }
}

/** Switch to Nearby Spatial voice with typed failure reporting. */
internal suspend fun ViewerSession.switchToSpatialVoiceResultImpl(): app.linkpoint.core.voice.VoiceActionResult {
    _activeVoiceChannelLabel.value = null
    return try {
        voice.joinLocal()
        app.linkpoint.core.voice.VoiceActionResult.Success
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val failure = when (e) {
            is app.linkpoint.core.voice.VoiceException ->
                e.failure
                    ?: app.linkpoint.core.voice.VoiceFailure.SignalingError(
                        httpCode = e.httpStatus,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    )

            else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                detail = e.message?.takeIf { it.isNotBlank() },
            )
        }
        if (voice.failure.value.isNullOrBlank()) {
            voice.reportFailure(failure.toStatusMessage())
        }
        app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
    }
}

/** Switch back to the active/recent multiagent call with typed failure reporting. */
internal suspend fun ViewerSession.switchToActiveCallResultImpl(): app.linkpoint.core.voice.VoiceActionResult {
    val call = _activeMultiagentCall.value ?: run {
        val failure = app.linkpoint.core.voice.VoiceFailure.NoActiveSession("No active voice call to switch to")
        voice.reportFailure(failure.toStatusMessage())
        return app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
    }
    return joinMultiagentCallResult(call)
}

/** Leave the current voice channel and clear active multiagent call state. */
internal suspend fun ViewerSession.leaveVoiceImpl() {
    pendingOutgoingVoiceCall = null
    _activeVoiceChannelLabel.value = null
    _activeMultiagentCall.value = null
    voice.leave()
}

/** Leave the current voice channel with typed failure reporting. */
internal suspend fun ViewerSession.leaveVoiceResultImpl(): app.linkpoint.core.voice.VoiceActionResult = run {
    try {
        leaveVoice()
        app.linkpoint.core.voice.VoiceActionResult.Success
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val failure = app.linkpoint.core.voice.VoiceFailure.SignalingError(
            detail = e.message?.takeIf { it.isNotBlank() },
        )
        if (voice.failure.value.isNullOrBlank()) {
            voice.reportFailure(failure.toStatusMessage())
        }
        app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
    }
}

internal suspend fun ViewerSession.joinMultiagentCallResult(
    call: app.linkpoint.core.voice.ActiveVoiceCall,
): app.linkpoint.core.voice.VoiceActionResult {
    _activeMultiagentCall.value = call
    _activeVoiceChannelLabel.value = call.label
    return try {
        voice.joinMultiagent(call.channelInfo.channel, call.channelInfo.credentials)
        app.linkpoint.core.voice.VoiceActionResult.Success
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _activeVoiceChannelLabel.value = null
        val failure = when (e) {
            is app.linkpoint.core.voice.VoiceException ->
                e.failure
                    ?: app.linkpoint.core.voice.VoiceFailure.SignalingError(
                        httpCode = e.httpStatus,
                        detail = e.message?.takeIf { it.isNotBlank() },
                    )

            else -> app.linkpoint.core.voice.VoiceFailure.SignalingError(
                detail = e.message?.takeIf { it.isNotBlank() },
            )
        }
        if (voice.failure.value.isNullOrBlank()) {
            voice.reportFailure(failure.toStatusMessage())
        }
        app.linkpoint.core.voice.VoiceActionResult.Failure(failure)
    }
}

/** Build the spatial voice moderation eligibility context from current parcel, region, and group powers. */
internal fun ViewerSession.voiceModerationContextImpl(): app.linkpoint.core.voice.VoiceModeration.Context? {
    val me = selfId ?: return null
    val p = _parcel.value
    val parcelView = p?.let {
        app.linkpoint.core.voice.VoiceModeration.ParcelView.fromFlags(
            localId = it.localId,
            parcelFlags = it.parcelFlags.toInt(),
            ownerId = it.ownerId,
            groupId = it.groupId,
            isGroupOwned = it.isGroupOwned,
        )
    }
    val reg = _region.value
    return app.linkpoint.core.voice.VoiceModeration.Context(
        regionWebRtcEnabled = voice.availability.value is app.linkpoint.core.voice.VoiceAvailability.WebRtc,
        isSpatialChannel = voice.isSpatialChannel.value,
        voiceConnected = voice.state.value == app.linkpoint.core.voice.VoiceSessionState.CONNECTED,
        parcel = parcelView,
        isGodlike = false,
        isEstateManager = reg?.isEstateManager == true,
        regionOwnerId = reg?.simOwner,
        localAgentId = me,
        hasGroupPower = { groupId, power ->
            _groups.value.any { it.id == groupId && (it.powers and power) != 0L }
        },
    )
}
