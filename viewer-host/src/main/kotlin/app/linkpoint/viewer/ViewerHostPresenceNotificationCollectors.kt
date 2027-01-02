package app.linkpoint.viewer

import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.saveCachedFavoriteLandmarks
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.InventoryActionLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private data class OutfitMetadataSyncPayload(
    val entries: List<CachedOutfitMetadata>,
    val pruneMissing: Boolean,
    val excludedFolderIds: Set<UUID>,
)

internal fun ViewerHost.wirePresenceAndNotificationCollectors() {
    wireLiveNotificationCollector()
    wireLocalTypingSoundCollector()
    // Emit floating friend presence toasts and play FRIEND_ONLINE chime after initial roster load.
    scope.launch {
        var initialized = false
        var prevOnline = emptyMap<UUID, Boolean?>()
        session.friends.collect { friends ->
            if (session.state.value == ConnectionState.CONNECTED && !session.isTearingDown) {
                val persistenceScope = connectedPersistenceScope()
                if (persistenceScope != null && isPersistenceScopeActive(persistenceScope)) {
                    scheduleAppSearchFriendsSync(
                        accountScope = persistenceScope.accountKey,
                        friends = friends,
                        persistenceScope = persistenceScope,
                    )
                }
            }
            if (friends.isEmpty()) {
                if (session.state.value == ConnectionState.DISCONNECTED) {
                    initialized = false
                    prevOnline = emptyMap()
                }
                return@collect
            }
            if (!initialized) {
                initialized = true
                prevOnline = friends.associate { it.id to it.online }
                scheduleFriendPresenceHistoryRecording(friends, session.mutedIds.value, System.currentTimeMillis())
                return@collect
            }
            val muted = session.mutedIds.value
            val activeContactSets = contactSetState.value
            val newlyOnline = friends.filter { f -> f.online == true && prevOnline[f.id] != true }
            val newlyOffline = friends.filter { f ->
                f.online == false && prevOnline[f.id] == true
            }
            prevOnline = friends.associate { it.id to it.online }
            if (newlyOnline.isEmpty() && newlyOffline.isEmpty()) return@collect

            val toastEnabled = friendPresenceToast.value
            val localChatEnabled = friendPresenceLocalChat.value
            val doNotDisturb = session.doNotDisturb.value
            val privacyPolicy = currentNotificationPrivacyPolicy()

            val now = System.currentTimeMillis()
            scheduleFriendPresenceHistoryRecording(newlyOnline, muted, now)
            val localizedApp = LocalizedContextProvider.wrap(app)
            val onlineBody = localizedApp.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_ONLINE))
            val offlineBody = localizedApp.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_OFFLINE))
            val fallbackName = localizedApp.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT))
            fun resolveDisplayName(friend: app.linkpoint.core.model.Friend): String = FriendPresenceAlertRouter.resolveDisplayName(
                alias = ContactSets.aliasFor(activeContactSets, friend.id),
                friendName = friend.name,
                knownName = session.knownName(friend.id),
                fallbackName = fallbackName,
                hideNames = privacyPolicy.hideNames,
            )

            fun emitPresenceToast(
                friend: app.linkpoint.core.model.Friend,
                displayName: String,
                online: Boolean,
            ) {
                notificationPresentation.onLiveNotification(
                    FriendPresenceAlertRouter.createToastRecord(
                        friendId = friend.id,
                        displayName = displayName,
                        online = online,
                        onlineBody = onlineBody,
                        offlineBody = offlineBody,
                        timestampMs = now,
                        hideNames = privacyPolicy.hideNames,
                    ),
                )
            }

            var firstSoundFriendId: UUID? = null
            for (friend in newlyOnline) {
                val decision = FriendPresenceAlertRouter.decide(
                    online = true,
                    isMuted = friend.id in muted,
                    contactSetOverride = ContactSets.presenceNotificationOverride(activeContactSets, friend.id),
                    toastEnabled = toastEnabled,
                    localChatEnabled = localChatEnabled,
                    soundEnabled = true,
                    doNotDisturb = doNotDisturb,
                )
                if (!decision.anyDelivery) continue
                if (decision.emitToast || decision.appendLocalChat) {
                    val displayName = resolveDisplayName(friend)
                    if (decision.emitToast) {
                        emitPresenceToast(friend, displayName, online = true)
                    }
                    if (decision.appendLocalChat) {
                        session.appendSystemMessage(
                            FriendPresenceAlertRouter.formatLocalChatMessage(
                                displayName = displayName,
                                online = true,
                                onlineStatus = onlineBody,
                                offlineStatus = offlineBody,
                            ),
                        )
                    }
                }
                if (decision.playOnlineSound && firstSoundFriendId == null) {
                    firstSoundFriendId = friend.id
                }
            }
            var firstOfflineSoundFriendId: UUID? = null
            for (friend in newlyOffline) {
                val decision = FriendPresenceAlertRouter.decide(
                    online = false,
                    isMuted = friend.id in muted,
                    contactSetOverride = ContactSets.presenceNotificationOverride(activeContactSets, friend.id),
                    toastEnabled = toastEnabled,
                    localChatEnabled = localChatEnabled,
                    soundEnabled = true,
                    doNotDisturb = doNotDisturb,
                )
                if (!decision.anyDelivery) continue
                if (decision.emitToast || decision.appendLocalChat) {
                    val displayName = resolveDisplayName(friend)
                    if (decision.emitToast) {
                        emitPresenceToast(friend, displayName, online = false)
                    }
                    if (decision.appendLocalChat) {
                        session.appendSystemMessage(
                            FriendPresenceAlertRouter.formatLocalChatMessage(
                                displayName = displayName,
                                online = false,
                                onlineStatus = onlineBody,
                                offlineStatus = offlineBody,
                            ),
                        )
                    }
                }
                if (decision.playOfflineSound && firstOfflineSoundFriendId == null) {
                    firstOfflineSoundFriendId = friend.id
                }
            }
            if (firstSoundFriendId != null) {
                playUiSound(UiSoundEffect.FRIEND_ONLINE, senderId = firstSoundFriendId)
            }
            if (firstOfflineSoundFriendId != null) {
                playUiSound(UiSoundEffect.FRIEND_OFFLINE, senderId = firstOfflineSoundFriendId)
            }
        }
    }
    // Persist local chat & 1-to-1 IMs into per-account app-private transcripts.
    scope.launch(persistenceIoDispatcher) {
        var lastRecordedChatId = Long.MIN_VALUE
        session.chat.collect { entries ->
            for (entry in entries) {
                if (entry.id <= lastRecordedChatId) continue
                if (entry.kind == ChatKind.IM && !entry.outgoing && !entry.isHistorical) {
                    val peerId = entry.fromId
                    if (peerId != null) {
                        val _ = imInboxTriage.onIncomingIm(peerId, entry.timestampMs)
                    }
                }
            }
            lastRecordedChatId = persistChatEntriesBatch(
                entries = entries,
                lastRecordedChatId = lastRecordedChatId,
                chatLogsEnabled = chatLogsEnabled.value,
                resolveConnectedScope = ::connectedPersistenceScope,
                isScopeActive = ::isPersistenceScopeActive,
                knownName = { session.knownName(it) },
                fallbackSelfId = { session.selfId },
                offlineOutboxStore = offlineOutboxStore,
                chatLogStore = chatLogStore,
            )
        }
    }
    // Persist group chat transcripts into the same per-account app-private log store.
    imInboxTriage.bindAccount(activeAccountKey())
    lindenLedger.bindAccount(activeAccountKey())
    merchantReplyTemplates.bindAccount(activeAccountKey())
    performanceDeckController.bindAccount(activeAccountKey())
    hopItineraryController.bindAccount(activeAccountKey())
    regionTrackerController.bindAccount(activeAccountKey())
    groupTitleRegionCoordinator.bindAccount(activeAccountKey())
    hypergridPassportController.bindAccount(activeAccountKey())
    shoppingWishlistController.bindAccount(activeAccountKey())
    inventoryOrganizationController.bindAccount(activeAccountKey())
    scope.launch {
        var lastPassportAttemptId = -1L
        session.teleportSession.collect { tpState ->
            hopItineraryController.onTeleportSessionStateChanged(tpState)
            when (tpState?.phase) {
                TeleportPhase.COMPLETED -> {
                    if (tpState.attemptId != lastPassportAttemptId) {
                        lastPassportAttemptId = tpState.attemptId
                        val pendingTarget = pendingCrossGridTeleportTarget.value
                        pendingCrossGridTeleportTarget.value = null
                        val targetHost = pendingTarget?.gridHost?.trim().orEmpty()
                        val isOpenSim = !GridInfoClient.isSecondLifeGrid(activeGrid.value) &&
                            session.gridCapabilityProfile.value.platform != GridPlatform.SECOND_LIFE
                        if (isOpenSim && targetHost.isNotEmpty()) {
                            val arrivedRegion = session.region.value?.name?.trim()?.takeIf { it.isNotEmpty() }
                                ?: pendingTarget?.region.orEmpty()
                            val pos = session.selfId?.let { session.scene.findByFullId(it) }?.position
                            val arrivedX = pos?.x?.toInt()?.coerceIn(0, 255) ?: (pendingTarget?.x ?: 128)
                            val arrivedY = pos?.y?.toInt()?.coerceIn(0, 255) ?: (pendingTarget?.y ?: 128)
                            val arrivedZ = pos?.z?.toInt()?.coerceIn(0, 4096) ?: (pendingTarget?.z ?: 25)
                            hypergridPassportController.recordCrossGridArrival(
                                gridHost = targetHost,
                                regionName = arrivedRegion,
                                x = arrivedX,
                                y = arrivedY,
                                z = arrivedZ,
                            )
                        }
                    }
                }

                TeleportPhase.FAILED, TeleportPhase.CANCELLED -> {
                    pendingCrossGridTeleportTarget.value = null
                }

                else -> Unit
            }
        }
    }
    landWatchdog.bindAccount(activeAccountKey(), gridScope = activeGridCacheKey.value)
    landWatchdog.attachToSession(session)
    bindRecentPeopleAccount(activeAccountKey())
    scope.launch {
        session.recentPeople.drop(1).collect { entries ->
            val persistenceScope = connectedPersistenceScope() ?: return@collect
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            persistRecentPeopleIfChanged(persistenceScope.accountKey, entries)
        }
    }
    scope.launch {
        session.paymentNotices.drop(1).collect { notices ->
            val persistenceScope = connectedPersistenceScope() ?: return@collect
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            lindenLedger.onSessionNoticesChanged(persistenceScope.accountKey, notices)
            performanceDeckController.onSessionPaymentNoticesChanged(persistenceScope.accountKey, notices)
        }
    }
    collectBalanceForEconomyWidget()
    scope.launch(persistenceIoDispatcher) {
        val lastRecordedGroupIds = HashMap<UUID, Long>()
        session.groupChat.collect { byGroup ->
            persistGroupChatBatch(
                byGroup = byGroup,
                lastRecordedGroupIds = lastRecordedGroupIds,
                chatLogsEnabled = chatLogsEnabled.value,
                resolveConnectedScope = ::connectedPersistenceScope,
                isScopeActive = ::isPersistenceScopeActive,
                resolveGroupName = { gid -> session.groups.value.firstOrNull { it.id == gid }?.name ?: "Group" },
                chatLogStore = chatLogStore,
            )
        }
    }
    scope.launch {
        // Breadcrumb only actual region changes: the region flow re-emits
        // on handshake/movement updates for the same region (issue #50).
        session.region
            .map { r -> r?.let { it.handle to it.name } }
            .distinctUntilChanged()
            .collect { r ->
                r?.second?.takeIf { it.isNotBlank() }?.let { name ->
                    lastKnownRegionName = name
                    bugReporter.recordBreadcrumb("region", "Entered region $name")
                    if (session.state.value == ConnectionState.CONNECTED || session.state.value == ConnectionState.RECONNECTING) {
                        syncForegroundService()
                    }
                    if (session.state.value == ConnectionState.CONNECTED) {
                        val _ = flushOutboundChatQueueOnConnect()
                    }
                }
            }
    }
    scope.launch {
        session.teleportHistory.collect { hist ->
            if (hist.recentLocations.isEmpty()) return@collect
            if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@collect
            val persistenceScope = connectedPersistenceScope() ?: return@collect
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            val sessionGridKey = persistenceScope.gridKey
            val merged = TeleportHistoryFilter.mergeRecent(
                incoming = hist.recentLocations,
                existing = prefs.loadRecentTeleportLocations(sessionGridKey),
            )
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            prefs.saveRecentTeleportLocations(sessionGridKey, merged)
            if (prefs.canonicalGridCacheKey(sessionGridKey) == prefs.canonicalGridCacheKey(resolveActiveGrid().key)) {
                recentTeleportLocations.value = merged
            }
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            scheduleAppSearchLandmarksSync(
                accountScope = persistenceScope.accountKey,
                gridKey = sessionGridKey,
                residentName = persistenceScope.residentName,
                persistenceScope = persistenceScope,
            )
        }
    }
    scope.launch {
        session.resolvedFavoriteLandmarks.collect { snapshot ->
            if (!snapshot.loaded) return@collect
            if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@collect
            val persistenceScope = connectedPersistenceScope() ?: return@collect
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            val cached = snapshot.items.map { lm ->
                CachedFavoriteLandmark(
                    name = lm.name,
                    regionName = lm.regionName,
                    x = lm.x,
                    y = lm.y,
                    z = lm.z,
                )
            }
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            prefs.saveCachedFavoriteLandmarks(persistenceScope.gridKey, persistenceScope.residentName, cached)
            cachedFavoritesRevision.value += 1L
            scheduleAppSearchLandmarksSync(
                accountScope = persistenceScope.accountKey,
                gridKey = persistenceScope.gridKey,
                residentName = persistenceScope.residentName,
                persistenceScope = persistenceScope,
            )
        }
    }
    scope.launch {
        session.inventory
            .map { inv ->
                val myOutfitsId = inv.personalSystemFolderId(48) ?: return@map null
                if (myOutfitsId !in inv.loaded) return@map null
                val tree = inv.collectPersonalOutfitsTree(myOutfitsId)
                val entries = tree.wearableOutfitFolders.map { folder ->
                    val itemCount = if (folder.id in inv.loaded) {
                        inv.items[folder.id]
                            .orEmpty()
                            .count { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
                    } else {
                        null
                    }
                    CachedOutfitMetadata(
                        folderId = folder.id,
                        name = folder.name,
                        itemCount = itemCount,
                    )
                }
                val categoryFolderIds = tree.categoryFolders.mapTo(LinkedHashSet()) { it.folder.id }
                val allCategoriesLoaded = tree.categoryFolders.all { it.folder.id in inv.loaded }
                OutfitMetadataSyncPayload(
                    entries = entries,
                    pruneMissing = allCategoriesLoaded,
                    excludedFolderIds = categoryFolderIds,
                )
            }
            .distinctUntilChanged()
            .collect { payload ->
                if (payload == null) return@collect
                val liveScope = resolveLiveSessionAccountScopeOrNull() ?: return@collect
                val persistenceScope = connectedPersistenceScope() ?: return@collect
                if (persistenceScope.accountKey != liveScope) return@collect
                if (!isPersistenceScopeActive(persistenceScope)) return@collect
                syncOutfitMetadataAsync(
                    entries = payload.entries,
                    accountScope = liveScope,
                    persistenceScope = persistenceScope,
                    pruneMissing = payload.pruneMissing,
                    excludedFolderIds = payload.excludedFolderIds,
                )?.join()
            }
    }
    scope.launch {
        session.inventory
            .collectLatest { inv ->
                if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@collectLatest
                if (inv.folders.isEmpty() && inv.items.isEmpty()) return@collectLatest
                val capturedScope = resolveLiveSessionAccountScopeOrNull() ?: return@collectLatest
                val capturedPersistenceScope = connectedPersistenceScope()
                if (capturedPersistenceScope != null && capturedPersistenceScope.accountKey != capturedScope) {
                    return@collectLatest
                }
                val capturedTopologyEpoch = currentCacheTopologyEpoch()
                val capturedWriteEpoch = offlineInventorySnapshotStore.currentWriteEpoch(capturedScope)
                delay(1_500L)
                if (session.state.value != ConnectionState.CONNECTED || session.isTearingDown) return@collectLatest
                if (resolveLiveSessionAccountScopeOrNull() != capturedScope) return@collectLatest
                if (capturedPersistenceScope != null && !isPersistenceScopeActive(capturedPersistenceScope)) {
                    return@collectLatest
                }
                if (currentCacheTopologyEpoch() != capturedTopologyEpoch) return@collectLatest
                if (offlineInventorySnapshotStore.currentWriteEpoch(capturedScope) != capturedWriteEpoch) {
                    return@collectLatest
                }
                val _ = persistInventorySnapshotGuardedAsync(
                    state = inv,
                    accountScope = capturedScope,
                    expectedTopologyEpoch = capturedTopologyEpoch,
                    expectedWriteEpoch = capturedWriteEpoch,
                    persistenceScope = capturedPersistenceScope,
                )
            }
    }
    scope.launch {
        combine(session.state, session.groups) { st, groups ->
            st to groups.filter { it.acceptNotices }.mapTo(HashSet()) { it.id }
        }.distinctUntilChanged().collectLatest { (st, _) ->
            if (st == ConnectionState.CONNECTED) {
                val accountScope = currentDigestConnectionScope()?.account
                if (accountScope != null) {
                    loadGroupNoticeDigestForAccount(accountScope)
                } else {
                    clearInMemoryGroupNoticeDigest()
                }
            } else {
                clearInMemoryGroupNoticeDigest()
            }
        }
    }
    scope.launch {
        combine(
            session.groupNotices,
            session.groupNoticeSummaries,
            session.groupNoticeDigestRefresh,
        ) { live, summaries, refresh ->
            Triple(live, summaries, refresh)
        }.collectLatest { (live, summaries, refresh) ->
            val digestScope = currentDigestConnectionScope() ?: return@collectLatest
            if (loadedDigestConnection != digestScope) return@collectLatest
            if (live.isEmpty() && summaries.isEmpty()) return@collectLatest
            val accountScope = digestScope.account
            val writeEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(accountScope)
            // Sync any ACCEPTED / DECLINED states from live notices into in-memory markers.
            val eligibleIds = session.groups.value.filter { it.acceptNotices }.mapTo(HashSet()) { it.id }
            val liveClaimed = live.mapNotNull { n ->
                if (n.groupId in eligibleIds && n.attachmentState != NoticeAttachmentState.AVAILABLE) n.id to n.attachmentState else null
            }
            synchronized(groupNoticeDigestMemoryLock) {
                if (currentDigestConnectionScope() != digestScope) return@collectLatest
                if (liveClaimed.isNotEmpty()) {
                    _digestAttachmentStates.update { cur -> cur + liveClaimed }
                }
            }
            delay(500L)
            if (currentDigestConnectionScope() != digestScope) return@collectLatest
            if (groupNoticeDigestCacheStore.currentWriteEpoch(accountScope) != writeEpoch) return@collectLatest
            val _ = persistGroupNoticeDigestAsync(
                accountScope = accountScope,
                lastRefreshedAtMs = refresh.lastRefreshedAtMs,
                expectedEpoch = writeEpoch,
            )
        }
    }
    scope.launch {
        combine(
            session.state,
            session.inventory,
            session.scene.appearanceRevision,
            session.scene.structuralRevision,
        ) { st, inv, appRev, structRev ->
            if (st != ConnectionState.CONNECTED) return@combine null
            val cofId = inv.currentOutfitFolderId() ?: return@combine null
            val myOutfitsId = inv.personalSystemFolderId(48) ?: return@combine null
            val baseOutfitId = inv.activeBaseOutfitFolderId(cofId) ?: return@combine null
            if (inv.isFolderInTrash(baseOutfitId) || inv.isLibraryFolder(baseOutfitId)) return@combine null
            val outfitsTree = inv.collectPersonalOutfitsTree(myOutfitsId)
            if (outfitsTree.wearableOutfitFolders.none { it.id == baseOutfitId }) return@combine null
            Triple(baseOutfitId, appRev, structRev)
        }
            .distinctUntilChanged()
            .collectLatest { trigger ->
                val folderId = trigger?.first ?: return@collectLatest
                val (accountScope, canonicalGridKey) = resolveActiveLookbookScopeOrNull() ?: return@collectLatest
                val job = scheduleOutfitAppearanceSnapshotCapture(
                    folderId = folderId,
                    accountScope = accountScope,
                    canonicalGridKey = canonicalGridKey,
                    delayMs = 750L,
                )
                try {
                    job.join()
                } finally {
                    if (job.isActive) {
                        job.cancel()
                    }
                }
            }
    }
    scope.launch {
        session.scriptTeleportRequests.collect { request ->
            handleScriptTeleportRequest(request)
        }
    }
    scope.launch {
        session.notices.collect { notice ->
            when (notice) {
                is ViewerNotice.Error -> {
                    if (isTransientSessionRecoveryNotice(notice, session.state.value)) {
                        bugReporter.recordBreadcrumb("session", "Suppressed transient recovery notice: ${notice.text}")
                    } else if (!shouldReportSessionErrorNotice(session.state.value, notice)) {
                        playUiSound(UiSoundEffect.ALERT)
                        bugReporter.recordBreadcrumb(
                            "session",
                            "Expected session rejection (${notice.reasonCode ?: notice.typedReason::class.simpleName ?: "notice"}): ${notice.text}",
                        )
                    } else {
                        playUiSound(UiSoundEffect.ALERT)
                        bugReporter.captureEvent(
                            severity = BugReportSeverity.NON_FATAL_ERROR,
                            title = "Session error: ${notice.text.take(80)}",
                            message = notice.text,
                        )
                    }
                }

                is ViewerNotice.Disconnected -> {
                    bugReporter.recordBreadcrumb("session", "Disconnected: ${notice.reason}")
                    if (notice.kicked) {
                        lastDisconnectWasKick = true
                        userWantsConnected = false
                        autoReconnectController.cancel()
                        loginJob?.cancel()
                        loginJob = null
                        loginUi.value = LoginUi.Idle
                        refreshActiveGrid()
                        val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                        if (session.state.value == ConnectionState.CONNECTING || session.state.value == ConnectionState.LOGGING_OUT) {
                            scope.launch {
                                session.cancelConnection()
                                stopSessionForegroundService()
                            }
                        } else {
                            stopSessionForegroundService(primaryConnectionState = ConnectionState.DISCONNECTED)
                        }
                        backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                            clearSessionNotifications()
                        }
                        session.clearReconnectSnapshot()
                        session.clearVoiceContinuity()
                        chatTranslationController.resetSessionState()
                        voiceLiveCaptions.resetForDisconnect()
                        parcelAudio.resetMeteredAudioOverride()
                        parcelAudio.clearReconnectMediaContinuity()
                        parcelAudio.clearAccountScope()
                        clearUntilRelogGroupSnoozes()
                    }
                    if (!userInitiatedLogout) {
                        lastDisconnectNotice.value = DisconnectNotice(
                            reason = notice.reason,
                            regionName = session.region.value?.name ?: lastKnownRegionName,
                            kicked = notice.kicked,
                            typedReason = notice.typedReason,
                        )
                    }
                }

                is ViewerNotice.Teleport -> {
                    playUiSound(UiSoundEffect.TELEPORT, respectDoNotDisturb = false)
                    bugReporter.recordBreadcrumb("teleport", "Teleport notice: ${notice.text}")
                }

                is ViewerNotice.Info -> {
                    bugReporter.recordBreadcrumb("notice", notice.text)
                }
            }
        }
    }
    scope.launch {
        session.healthDrops.collect { drop ->
            if (audioSettings.value.shouldPlayHealthReductionAlert(drop.dropAmount)) {
                playUiSound(UiSoundEffect.HEALTH_REDUCTION, respectDoNotDisturb = false)
            }
        }
    }
    scope.launch {
        errorRecoveryManager.activeError.collect { err ->
            if (err != null) {
                val isExpectedHandoverRecovery =
                    !networkMonitor.isOnline.value ||
                        err.code == "CIRCUIT_TIMEOUT" ||
                        err.code == "TRANSPORT_REBIND"
                if (isExpectedHandoverRecovery) {
                    bugReporter.recordBreadcrumb(
                        err.category,
                        "Transient recovery notice [${err.code}]: ${err.debugMessage} (attempts=${err.attempts})",
                    )
                } else {
                    bugReporter.captureEvent(
                        severity = BugReportSeverity.NETWORK_ERROR,
                        // Title is code+category only (matching ErrorRecoveryComponents): the
                        // message suffix split one failure into two fingerprints/reports
                        // ("[CAPS_FETCH] caps" vs "[CAPS_FETCH] caps: Operation failed…").
                        title = "[${err.code}] ${err.category}",
                        message = err.debugMessage,
                        details = "attempts=${err.attempts}; details=${err.details ?: emptyMap<String, String>()}",
                    )
                }
            }
        }
    }
    // Keep ViewerService foreground notification status synchronized with auto-reconnect state.
    scope.launch {
        autoReconnectState.collect { st ->
            val reconnectActive = isAutoReconnectStateActive(st)
            parcelAudioAutoReconnectActive.value = reconnectActive
            syncPowerWifiLock(autoReconnectActive = reconnectActive)
            when (st) {
                is AutoReconnectState.WaitingForNetwork -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                is AutoReconnectState.Scheduled -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                is AutoReconnectState.Attempting -> syncForegroundService(statusOverride = ViewerHostBridge.formatAutoReconnectStatus(app, st))

                is AutoReconnectState.Exhausted -> {
                    refreshActiveGrid()
                    if (session.state.value == ConnectionState.DISCONNECTED) {
                        val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                        if (drainedIds.isNotEmpty()) {
                            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                                clearSessionNotifications()
                            }
                        }
                        stopSessionForegroundService()
                        voiceLiveCaptions.resetForDisconnect()
                        syncActiveGridSelection()
                    }
                }

                AutoReconnectState.Idle -> refreshActiveGrid()
            }
        }
    }
    // Prune expired outboundChatQueue entries on a schedule so expired inline replies alert
    // the user immediately without waiting for reconnect.
    scope.launch {
        outboundChatQueue.pendingMessages.collectLatest { pending ->
            val oldestPending = pending
                .filter { it.status == QueuedChatStatus.PENDING }
                .minByOrNull { it.enqueuedAtMs }
                ?: return@collectLatest
            val delayMs = (outboundChatQueue.ttlMs - (System.currentTimeMillis() - oldestPending.enqueuedAtMs) + 1L)
                .coerceAtLeast(1L)
            delay(delayMs)
            val _ = pruneExpiredOutboundChat()
        }
    }
    collectTeleportLiveUpdateState()
    // Keep ViewerService Live Updates region restart countdown synchronized with simulator alerts.
    scope.launch {
        session.regionRestartState.collect { restartState ->
            if (ViewerService.isRunning) {
                withContext(Dispatchers.Main) {
                    val _ = ViewerService.syncRegionRestartState(app, restartState)
                }
            }
        }
    }
    // Keep ViewerService Live Updates background task progress synchronized with box unpacks and asset uploads.
    scope.launch {
        kotlinx.coroutines.flow.combine(
            boxUnpackCoordinator.unpackProgress,
            _activeAssetUpload,
        ) { unpack, upload ->
            BackgroundTaskLiveUpdateState.fromUnpackState(unpack) ?: upload
        }.collect { taskState ->
            if (ViewerService.isRunning) {
                withContext(Dispatchers.Main) {
                    val _ = ViewerService.syncBackgroundTaskProgress(app, taskState)
                }
            }
        }
    }
    teleportRallyController.startObservers()
}

private fun ViewerHost.collectTeleportLiveUpdateState() {
    // Keep ViewerService Live Updates teleport progress chip synchronized with cross-region teleports.
    scope.launch {
        session.teleportSession.collect { tp ->
            if (ViewerService.isRunning) {
                withContext(Dispatchers.Main) {
                    val _ = ViewerService.syncTeleportState(app, tp)
                }
            }
        }
    }
}

private fun ViewerHost.collectBalanceForEconomyWidget() {
    scope.launch {
        session.balance.collect { liveBalance ->
            if (liveBalance == null) return@collect
            val persistenceScope = connectedPersistenceScope() ?: return@collect
            if (!isPersistenceScopeActive(persistenceScope)) return@collect
            val snapshot = buildEconomyWidgetSnapshot(
                accountKey = persistenceScope.accountKey,
                accountLabel = persistenceScope.residentName,
                balanceLinden = liveBalance,
                notices = lindenLedger.ledgerEntries.value,
                guardrails = lindenLedger.spendGuardrails.value,
            )
            val _ = EconomyWidgetStore.publish(app, snapshot)
        }
    }
}

private fun ViewerHost.scheduleFriendPresenceHistoryRecording(
    candidates: List<app.linkpoint.core.model.Friend>,
    mutedIds: Set<UUID>,
    observedAtMs: Long,
) {
    if (!friendPresenceHistoryEnabled.value || candidates.isEmpty()) return
    val trackableOnlineIds = candidates.mapNotNull { friend ->
        if (friend.online == true && friend.id !in mutedIds) friend.id else null
    }
    if (trackableOnlineIds.isEmpty()) return
    val gridScope = connectedPersistenceScope()?.gridKey ?: activeGridCacheKey.value
    val _ = scope.launch(persistenceIoDispatcher) {
        recordFriendPresenceOnline(
            gridScope = gridScope,
            friendIds = trackableOnlineIds,
            timestampMs = observedAtMs,
        )
    }
}

private fun ViewerHost.wireLiveNotificationCollector() {
    // Route live incoming simulator alerts and LoadURL records to toasts, modal dialogs, and sound cues.
    scope.launch {
        session.liveNotifications.collect { record ->
            notificationPresentation.onLiveNotification(record)
        }
    }
}

private fun ViewerHost.wireLocalTypingSoundCollector() {
    // Play optional nearby chat typing sound when a new resident starts typing in local chat.
    scope.launch {
        var prevTypingPeerIds = session.localTypingPeers.value.keys.toSet()
        session.localTypingPeers.collect { peers ->
            val currentIds = peers.keys
            val newPeerId = currentIds.firstOrNull { it !in prevTypingPeerIds }
            prevTypingPeerIds = currentIds.toSet()
            if (newPeerId != null) {
                playUiSound(UiSoundEffect.CHAT_TYPING, senderId = newPeerId)
            }
        }
    }
}
