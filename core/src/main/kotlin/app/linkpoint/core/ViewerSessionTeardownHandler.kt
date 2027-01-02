package app.linkpoint.core

import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.ResolvedFavoritesSnapshot
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Immediately aborts an in-flight connection or logout without waiting on simulator replies. */
internal suspend fun ViewerSession.cancelConnectionImpl(preserveReconnectState: Boolean = false) {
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

internal suspend fun ViewerSession.logoutImpl() {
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

internal suspend fun ViewerSession.teardown(
    preserveVoiceIntent: Boolean = false,
    preserveReconnectState: Boolean = preserveVoiceIntent,
) {
    val _ = teardownDepth.incrementAndGet()
    val _ = groupNoticeDigestConnectionGeneration.incrementAndGet()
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
        clearSimTelemetry()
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
        userInfoReplyWait?.cancel()
        userInfoReplyWait = null
        _userInfo.value = UserInfoState()
        resetInventoryRepository()
        cancelPendingUdpFolderFetches()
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
        replaceCircuitAndResetTelemetry(null)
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
            jobsToJoin.filter { it !== currentJob }.forEach { it.join() }
            switchLock.withLock {
                resetSessionState()
            }
        }
        _nearby.value = emptyList()
        coarse = null
        radarPresenceTracker.reset()
        cancelAndClearRadarAvatarAgeState()
        clearRecentPeople()
        clearTypingPeers()
        resetOutgoingTypingState()
        expireSessionBoundNotifications()
        clearRegionRestartState(
            resolutionSummary = "Session disconnected",
            resolutionReason = NotificationResolutionReason.SessionDisconnected,
        )
        _mapServerUrl.value = null
        webProfileCredentials = null
        webProfileCookie = null
        _hasProfileFeedSupport.value = false
        resetSharedSessionState(uploadCancelReason = null)
        hoverHeightSync.onDisconnected()
        agentLanguageCoordinator.cancel()
        _isSeated.value = false
        _isGroundSitting.value = false
        _isFlying.value = false
        pendingFlyAfterTeleportArrival = false
        _alwaysRun.value = false
        _parcelAllowsFly.value = true
        resetCombatStateInternal(clearLog = true)
        _locomotion.value = AoLocomotionState()
        rlva.clearAll(clearAuditLog = true)
        _rlvaRestrictions.value = emptyList()
        _rlvaVisionSphere.value = RlvaVisionSphereState.INACTIVE
        _rlvaAuditLog.value = emptyList()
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
        clearPointAtTargets()
        _state.value = ConnectionState.DISCONNECTED
    } finally {
        val _ = teardownDepth.decrementAndGet()
    }
}

internal fun ViewerSession.resetEventQueueAndTeleportState() {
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
    lastRegionHandshake = null
    teleportProtocolStage = TeleportProtocolStage.IDLE
    lastTeleportProgressMessage = ""
}

internal fun ViewerSession.resetSharedSessionState(uploadCancelReason: String? = null) {
    _reconnectRestoreWatermark.value = ReconnectRestoreWatermark.EMPTY
    _agentPosition.value = null
    val _ = regionBorderMonitor.reset()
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
    _scriptDebugState.value = scriptDebugStore.clearAll(clearHistory = true)
    rlva.clearAuditLog()
    _rlvaAuditLog.value = emptyList()
    _regionDebugConsoleState.value = regionDebugConsoleStore.reset()
    overheadChatBuffer.clear()
    _experiencePermissions.value = emptyList()
    synchronized(experienceSummariesLock) {
        experienceSummaryCache.clear()
        experienceFetchInFlight.clear()
        _agentExperiences.value = AgentExperiencesState()
        _parcelExperiences.value = ParcelExperiencesState()
        _regionExperiences.value = RegionExperiencesState()
        _groupExperiences.value = emptyMap()
    }
    clearScriptControlState()
    clearFollowCamState()
    _cameraConstraintPlane.value = null
    avatarHealthCoordinator.clearSessionState()
    _activeGestures.value = emptyList()
    _subscribedEventNotifications.value = emptyList()
    _eventNotificationsSupported.value = false
    gestureFetchInFlight.clear()
    _gridSearch.value = GridSearchState()
    _parcelAllowedList.value = emptyList()
    _parcelBannedList.value = emptyList()
    _parcelObjectOwners.value = emptyList()
    clearParcelObjectHighlightImpl()
    requestedObjectProps.clear()
    synchronized(sitStateLock) {
        resetNavigationAndSitState(clearFlight = true, clearSeatedState = true)
        // Session reset is not a teleport arrival: a queued ground sit must not
        // survive into the next this@resetSharedSessionState.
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
    cancelGestureFetchAndPlaybackJobs()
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
    groupTitlesWaits.values.forEach { it.cancel() }
    groupTitlesWaits.clear()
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
    invalidateLegacyBakeCache(cancelPendingWaits = true)
    cachedTextureSerial.set(1)
}
