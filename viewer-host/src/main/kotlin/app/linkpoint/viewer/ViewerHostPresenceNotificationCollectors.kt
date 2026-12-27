package app.linkpoint.viewer

import app.linkpoint.core.QueuedChatStatus
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedOutfitMetadata
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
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

internal fun ViewerHost.wirePresenceAndNotificationCollectors() {
    // Route live incoming simulator alerts and LoadURL records to toasts, modal dialogs, and sound cues.
    scope.launch {
        session.liveNotifications.collect { record ->
            notificationPresentation.onLiveNotification(record)
        }
    }
    // Emit floating friend presence toasts and play FRIEND_ONLINE chime after initial roster load.
    scope.launch {
        var initialized = false
        var prevOnline = emptyMap<UUID, Boolean?>()
        session.friends.collect { friends ->
            if (session.state.value == ConnectionState.CONNECTED) {
                scheduleAppSearchFriendsSync(friends = friends)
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
                return@collect
            }
            val muted = session.mutedIds.value
            val activeContactSets = contactSetState.value
            val newlyOnline = friends.filter { f ->
                f.online == true && prevOnline[f.id] != true
            }
            val newlyOffline = friends.filter { f ->
                f.online == false && prevOnline[f.id] == true
            }
            prevOnline = friends.associate { it.id to it.online }
            if (newlyOnline.isEmpty() && newlyOffline.isEmpty()) return@collect

            val toastEnabled = friendPresenceToast.value
            val localChatEnabled = friendPresenceLocalChat.value
            val soundEnabled = friendPresenceSound.value
            val doNotDisturb = session.doNotDisturb.value

            val now = System.currentTimeMillis()
            val onlineBody = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_ONLINE))
            val offlineBody = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.FRIEND_PRESENCE_OFFLINE))
            val fallbackName = app.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT))
            fun resolveDisplayName(friend: app.linkpoint.core.model.Friend): String {
                val alias = ContactSets.aliasFor(activeContactSets, friend.id)
                return alias
                    ?: friend.name?.trim()?.takeIf { it.isNotEmpty() }
                    ?: session.knownName(friend.id)?.trim()?.takeIf { it.isNotEmpty() }
                    ?: fallbackName
            }

            fun emitPresenceToast(
                friend: app.linkpoint.core.model.Friend,
                displayName: String,
                online: Boolean,
            ) {
                val statusTag = if (online) {
                    NotificationRecord.FRIEND_PRESENCE_ONLINE
                } else {
                    NotificationRecord.FRIEND_PRESENCE_OFFLINE
                }
                notificationPresentation.onLiveNotification(
                    NotificationRecord(
                        id = "friend_presence_${friend.id}_${statusTag}_$now",
                        category = NotificationCategory.ALERTS,
                        kind = NotificationKind.FRIEND_PRESENCE,
                        title = displayName,
                        body = if (online) onlineBody else offlineBody,
                        timestampMs = now,
                        status = NotificationStatus.UNREAD,
                        senderId = friend.id.toString(),
                        senderName = displayName,
                        referenceId = statusTag,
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
                    soundEnabled = soundEnabled,
                    doNotDisturb = doNotDisturb,
                )
                if (!decision.anyDelivery) continue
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
                if (decision.playOnlineSound && firstSoundFriendId == null) {
                    firstSoundFriendId = friend.id
                }
            }
            for (friend in newlyOffline) {
                val decision = FriendPresenceAlertRouter.decide(
                    online = false,
                    isMuted = friend.id in muted,
                    contactSetOverride = ContactSets.presenceNotificationOverride(activeContactSets, friend.id),
                    toastEnabled = toastEnabled,
                    localChatEnabled = localChatEnabled,
                    soundEnabled = soundEnabled,
                    doNotDisturb = doNotDisturb,
                )
                if (!decision.anyDelivery) continue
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
            if (firstSoundFriendId != null) {
                playUiSound(UiSoundEffect.FRIEND_ONLINE, senderId = firstSoundFriendId)
            }
        }
    }
    // Persist local chat & 1-to-1 IMs into per-account app-private transcripts.
    scope.launch(Dispatchers.IO) {
        var lastRecordedChatId = Long.MIN_VALUE
        session.chat.collect { entries ->
            if (!chatLogsEnabled.value) {
                entries.latestLiveChatId()?.let {
                    lastRecordedChatId = maxOf(lastRecordedChatId, it)
                }
                return@collect
            }
            var account: String? = null
            var legacyAccount: String? = null
            lastRecordedChatId = entries.forEachNewLiveChatEntry(lastRecordedChatId) { e ->
                if (e.kind == ChatKind.SYSTEM) return@forEachNewLiveChatEntry
                val resolvedAccount = account ?: activeAccountKey().also { account = it }
                val resolvedLegacyAccount = legacyAccount ?: legacyActiveAccountKey().also { legacyAccount = it }
                val (chKey, chLabel) = when (e.kind) {
                    ChatKind.IM -> {
                        val sid = e.sessionId?.toString() ?: e.fromId?.toString() ?: "im"
                        val partner = if (!e.outgoing) {
                            e.fromName.ifBlank { "IM" }
                        } else {
                            e.peerName?.takeIf { it.isNotBlank() }
                                ?: e.fromId?.let { session.knownName(it) }
                                ?: "IM"
                        }
                        val imChannelKey = "im_$sid"
                        val selfId = session.selfId
                        val peerId = when {
                            e.fromId != null && e.fromId != selfId -> e.fromId

                            e.sessionId != null && selfId != null -> UUID(
                                e.sessionId!!.mostSignificantBits xor selfId.mostSignificantBits,
                                e.sessionId!!.leastSignificantBits xor selfId.leastSignificantBits,
                            )

                            else -> null
                        }
                        if (peerId != null) {
                            val _ = offlineOutboxStore.recordImPeer(resolvedAccount, imChannelKey, peerId, partner)
                        }
                        imChannelKey to "IM · $partner"
                    }

                    ChatKind.OBJECT_IM -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

                    ChatKind.LOCAL -> ChatLogStore.CHANNEL_LOCAL to "Local Chat"

                    ChatKind.SYSTEM -> return@forEachNewLiveChatEntry
                }
                chatLogStore.append(
                    resolvedAccount,
                    ChatLogRecord(
                        timestampMs = e.timestampMs,
                        channelKey = chKey,
                        channelLabel = chLabel,
                        senderName = e.fromName.ifBlank { "Resident" },
                        message = e.text,
                        outgoing = e.outgoing,
                    ),
                    legacyAccountKey = resolvedLegacyAccount,
                )
            }
        }
    }
    // Persist group chat transcripts into the same per-account app-private log store.
    lindenLedger.bindAccount(activeAccountKey())
    performanceDeckController.bindAccount(activeAccountKey())
    hopItineraryController.bindAccount(activeAccountKey())
    scope.launch {
        session.teleportSession.collect { tpState ->
            hopItineraryController.onTeleportSessionStateChanged(tpState)
        }
    }
    landWatchdog.bindAccount(activeAccountKey(), gridScope = activeGridCacheKey.value)
    landWatchdog.attachToSession(session)
    hydrateRecentPeopleForAccount(activeAccountKey())
    scope.launch {
        session.recentPeople.drop(1).collect { entries ->
            persistRecentPeopleIfChanged(activeAccountKey(), entries)
        }
    }
    scope.launch {
        session.paymentNotices.drop(1).collect { notices ->
            val account = activeAccountKey()
            lindenLedger.onSessionNoticesChanged(account, notices)
            performanceDeckController.onSessionPaymentNoticesChanged(account, notices)
        }
    }
    scope.launch(Dispatchers.IO) {
        val lastRecordedGroupIds = HashMap<UUID, Long>()
        session.groupChat.collect { byGroup ->
            if (!chatLogsEnabled.value) {
                for ((gid, list) in byGroup) {
                    list.latestLiveGroupChatId()?.let { maxId ->
                        val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
                        lastRecordedGroupIds[gid] = maxOf(prev, maxId)
                    }
                }
                return@collect
            }
            var account: String? = null
            var legacyAccount: String? = null
            for ((gid, list) in byGroup) {
                val prev = lastRecordedGroupIds[gid] ?: Long.MIN_VALUE
                var groupName: String? = null
                val updatedId = list.forEachNewLiveGroupChatEntry(prev) { g ->
                    val resolvedAccount = account ?: activeAccountKey().also { account = it }
                    val resolvedLegacyAccount = legacyAccount ?: legacyActiveAccountKey().also { legacyAccount = it }
                    val resolvedGroupName = groupName ?: (
                        session.groups.value.firstOrNull { it.id == gid }?.name ?: "Group"
                        ).also { groupName = it }
                    chatLogStore.append(
                        resolvedAccount,
                        ChatLogRecord(
                            timestampMs = g.timestampMs,
                            channelKey = "group_$gid",
                            channelLabel = "Group · $resolvedGroupName",
                            senderName = g.fromName.ifBlank { "Resident" },
                            message = g.text,
                            outgoing = g.outgoing,
                        ),
                        legacyAccountKey = resolvedLegacyAccount,
                    )
                }
                if (updatedId != Long.MIN_VALUE) {
                    lastRecordedGroupIds[gid] = updatedId
                }
            }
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
            val sessionGridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey }.trim()
            if (sessionGridKey.isEmpty()) return@collect
            val merged = TeleportHistoryFilter.mergeRecent(
                incoming = hist.recentLocations,
                existing = prefs.loadRecentTeleportLocations(sessionGridKey),
            )
            prefs.saveRecentTeleportLocations(sessionGridKey, merged)
            if (prefs.canonicalGridCacheKey(sessionGridKey) == prefs.canonicalGridCacheKey(resolveActiveGrid().key)) {
                recentTeleportLocations.value = merged
            }
            val residentName = activeSessionResidentName.trim()
                .ifEmpty { session.selfName?.trim().orEmpty() }
                .ifEmpty { prefs.rememberedName.trim() }
            if (residentName.isNotEmpty()) {
                scheduleAppSearchLandmarksSync(
                    accountScope = prefs.canonicalAccountScope(sessionGridKey, residentName),
                    gridKey = sessionGridKey,
                    residentName = residentName,
                )
            }
        }
    }
    scope.launch {
        session.resolvedFavoriteLandmarks.collect { snapshot ->
            if (!snapshot.loaded) return@collect
            val gridKey = activeSessionGridKey.trim().ifEmpty { prefs.gridKey }
            val residentName = activeSessionResidentName.trim()
                .ifEmpty { session.selfName?.trim().orEmpty() }
                .ifEmpty { prefs.rememberedName.trim() }
            if (gridKey.isEmpty() || residentName.isEmpty()) return@collect
            val cached = snapshot.items.map { lm ->
                CachedFavoriteLandmark(
                    name = lm.name,
                    regionName = lm.regionName,
                    x = lm.x,
                    y = lm.y,
                    z = lm.z,
                )
            }
            prefs.saveCachedFavoriteLandmarks(gridKey, residentName, cached)
            cachedFavoritesRevision.value += 1L
            scheduleAppSearchLandmarksSync(
                accountScope = prefs.canonicalAccountScope(gridKey, residentName),
                gridKey = gridKey,
                residentName = residentName,
            )
        }
    }
    scope.launch {
        session.inventory
            .map { inv ->
                val myOutfitsId = session.myOutfitsFolderId() ?: return@map null
                if (myOutfitsId !in inv.loaded) return@map null
                inv.children(myOutfitsId).map { folder ->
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
            }
            .distinctUntilChanged()
            .collect { entries ->
                if (entries == null) return@collect
                val accountScope = resolveActiveAccountScopeOrNull() ?: return@collect
                syncOutfitMetadataAsync(entries, accountScope)?.join()
            }
    }
    scope.launch {
        session.inventory
            .collectLatest { inv ->
                if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
                if (inv.folders.isEmpty() && inv.items.isEmpty()) return@collectLatest
                delay(1_500L)
                val accountScope = resolveActiveAccountScopeOrNull() ?: return@collectLatest
                val _ = persistInventorySnapshotAsync(inv, accountScope)
            }
    }
    scope.launch {
        session.state.collectLatest { st ->
            if (st == ConnectionState.CONNECTED) {
                val accountScope = resolveActiveAccountScopeOrNull()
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
            if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
            if (live.isEmpty() && summaries.isEmpty()) return@collectLatest
            val accountScope = resolveActiveAccountScopeOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@collectLatest
            val writeEpoch = groupNoticeDigestCacheStore.currentWriteEpoch(accountScope)
            // Sync any ACCEPTED / DECLINED states from live notices into in-memory markers.
            val liveClaimed = live.mapNotNull { n ->
                if (n.attachmentState != NoticeAttachmentState.AVAILABLE) n.id to n.attachmentState else null
            }
            if (liveClaimed.isNotEmpty()) {
                _digestAttachmentStates.update { cur ->
                    val next = LinkedHashMap(cur)
                    for ((id, state) in liveClaimed) {
                        next[id] = state
                    }
                    next
                }
            }
            delay(500L)
            if (session.state.value != ConnectionState.CONNECTED) return@collectLatest
            if (resolveActiveAccountScopeOrNull()?.trim() != accountScope) return@collectLatest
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
            val cofId = session.currentOutfitFolderId() ?: return@combine null
            val myOutfitsId = session.myOutfitsFolderId() ?: return@combine null
            val outfitFolderIds = inv.children(myOutfitsId).mapTo(HashSet()) { it.id }
            val baseOutfitId = inv.items[cofId]
                .orEmpty()
                .firstOrNull { item ->
                    item.assetType == InventoryActionLogic.ASSET_LINK_FOLDER &&
                        item.assetId in outfitFolderIds
                }
                ?.assetId
                ?: return@combine null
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
