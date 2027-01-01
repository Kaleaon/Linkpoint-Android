package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.RlvaEffect
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal suspend fun ViewerSession.connectImpl(result: LoginResult, grid: Grid? = null, isAutoReconnect: Boolean = false) {
    check(_state.value == ConnectionState.DISCONNECTED) { "Already connected" }
    val connectionGeneration = groupNoticeDigestConnectionGeneration.incrementAndGet()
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
    currentGrid = grid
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
    worldRegions.clearAll()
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
    userInfoReplyWait?.cancel()
    userInfoReplyWait = null
    _userInfo.value = UserInfoState()
    _groups.value = emptyList()
    _parcel.value = null
    cancelRegionEntryParcelPropertiesFallback()
    parcelPropertiesState.clearOnRegionChangeOrDisconnect()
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
        val residentName = result.fullName.trim()
        inventoryOriginScope = if (targetGridKey.isNotEmpty() && residentName.isNotEmpty()) {
            SessionOriginScope(
                gridKey = targetGridKey,
                residentName = residentName,
                agentId = parsedAgentId,
                connectionGeneration = connectionGeneration,
            )
        } else {
            null
        }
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
        _subscribedEventNotifications.value = result.eventNotifications
        _eventNotificationsSupported.value = result.hasEventNotifications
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
        requestUserInfoImpl()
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
