package app.linkpoint.viewer

import android.os.Build
import android.os.SystemClock
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun createViewerHostBackgroundKeepaliveScheduler(runtime: ViewerHostRuntime, domain: ViewerHostGraphicsCameraDomainImpl): BackgroundKeepaliveScheduler = with(runtime) {
    with(domain) {
        BackgroundKeepaliveScheduler(
            scope = scope,
            alarmBackend = AndroidBackgroundKeepaliveAlarmBackend(app),
            connectionStateProvider = {
                with(runtime.host) {
                    resolveEffectiveKeepaliveConnectionState(
                        primaryState = session.state.value,
                        companionState = companionSessionManager.effectiveConnectionState(),
                    )
                }
            },
            isAgentPausedProvider = { with(runtime.host) { isEffectiveAgentPaused() } },
            isOnlineProvider = { with(runtime.host) { networkMonitor.isOnline.value } },
            autoReconnectStateProvider = {
                with(runtime.host) {
                    resolveEffectiveAutoReconnectState(
                        primaryState = autoReconnectController.state.value,
                        companionState = companionSessionManager.companionAutoReconnectState.value,
                    )
                }
            },
            isInForegroundProvider = { with(runtime.host) { session.inForeground.value } },
            withWakeLock = { reason, timeoutMs, block ->
                with(runtime.host) {
                    powerAndWifiLocks.withWakeLock(reason, timeoutMs) {
                        block()
                    }
                }
            },
            onHeartbeat = {
                with(runtime.host) {
                    coroutineScope {
                        val primaryState = session.state.value
                        if (primaryState != ConnectionState.DISCONNECTED && primaryState != ConnectionState.LOGGING_OUT) {
                            val _ = launch {
                                try {
                                    session.onBackgroundHeartbeatAndFlush(timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    // Isolate primary heartbeat failures so companion heartbeats still flush.
                                }
                            }
                        }
                        val _ = launch {
                            companionSessionManager.onBackgroundHeartbeatAndFlush(
                                timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                            )
                        }
                        val _ = launch {
                            try {
                                val _ = withTimeoutOrNull(BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS) {
                                    backgroundNotifications.flushPendingGroupDigestsAndAwaitIpc()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Throwable) {
                                // Isolate digest flush errors so primary and companion heartbeats are unaffected.
                            }
                        }
                    }
                }
            },
            wakeAutoReconnect = {
                with(runtime.host) {
                    coroutineScope {
                        val _ = launch {
                            val _ = autoReconnectController.wakeScheduledBackoffAndAwait(
                                timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                            )
                        }
                        val _ = launch {
                            val _ = companionSessionManager.wakeScheduledAutoReconnectsAndAwait(
                                timeoutMs = BACKGROUND_KEEPALIVE_WORK_TIMEOUT_MS,
                            )
                        }
                    }
                }
            },
            onPauseTransitionDue = {
                with(runtime.host) {
                    session.completePendingBackgroundPause()
                    companionSessionManager.completePendingBackgroundPauseForAll()
                }
            },
            elapsedRealtimeMs = SystemClock::elapsedRealtime,
        )
    }
}

internal fun createViewerHostBackgroundNotifications(runtime: ViewerHostRuntime, domain: ViewerHostNotificationsDomainImpl): BackgroundNotificationManager = with(runtime) {
    with(domain) {
        BackgroundNotificationManager(
            context = app,
            session = session,
            scope = scope,
            appInForeground = appInForeground,
            notifyPrivateIm = notifyPrivateIm,
            notifyGroupChat = notifyGroupChat,
            notifyLocalChat = notifyLocalChat,
            notifyInventoryOffers = notifyInventoryOffers,
            notifyWorldAlerts = notifyWorldAlerts,
            channelConfigProvider = { channel ->
                with(runtime.host) {
                    BackgroundNotificationChannelConfig(
                        revision = notificationChannelRevisions.value[channel] ?: prefs.notificationChannelRevision(channel.channelId),
                        toneUri = notificationToneUris.value[channel],
                    )
                }
            },
            notifyChatBubbles = notifyChatBubbles,
            notifyRadarAlerts = notifyRadarAlerts,
            keywordMatcherProvider = { runtime.host.currentKeywordMatcher() },
            sessionScopeProvider = { runtime.host.activeDirectReplySessionScope() },
            isRadarImportanceMigrated = { with(runtime.host) { prefs.notifyRadarImportanceMigrated } },
            markRadarImportanceMigrated = { with(runtime.host) { prefs.notifyRadarImportanceMigrated = true } },
            onChannelRevisionUpdated = { channel, nextRevision ->
                with(runtime.host) {
                    prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
                    notificationChannelRevisions.update { it + (channel to nextRevision) }
                }
            },
            onDndOverrideLost = ::recordDndOverrideLostChannelIds,
            isGroupMuted = { with(runtime.host) { isGroupMuted(it) } },
            ioDispatcher = notificationIoDispatcher,
            ioDispatcherProvider = { with(runtime.host) { notificationIoDispatcher } },
            isPrivacyShieldActive = { with(runtime.host) { privacyShieldState.value.isActive } },
            canShowNames = { with(runtime.host) { !rlvaEnabled.value || session.rlva.canShowNames() } },
            canSendIm = { targetId -> with(runtime.host) { canSendImTo(targetId) } },
            canReceiveIm = { senderId -> with(runtime.host) { !rlvaEnabled.value || session.rlva.canReceiveIm(senderId) } },
            canShowLocation = { with(runtime.host) { !rlvaEnabled.value || session.rlva.canShowLocation() } },
            beforeInitialChannelRegistration = {
                runtime.host.reconcilePendingNotificationChannelsOnStartup()
                runtime.host.syncAccountNotificationGroupsImpl()
            },
            notifyVipFriendIm = notifyVipFriendIm,
            isVipFriend = { with(runtime.host) { it in vipFriendIds.value } },
            notifyLindenSales = notifyLindenSales,
            lindenSalesMinThresholdProvider = { lindenSalesMinThreshold.value },
            companionFilterPolicy = companionAlertFilterPolicy,
            groupNotificationRuleProvider = { groupId -> with(runtime.host) { groupNotificationRule(groupId) } },
            isGroupUntilRelogSnoozed = { groupId -> with(runtime.host) { isGroupUntilRelogSnoozed(groupId) } },
            selfNameProvider = { session.selfName },
            activeAccountScopeProvider = { with(runtime.host) { activeAccountKey() } },
            companionNotificationScopeResolver = { rawScope ->
                with(runtime.host) {
                    val saved = savedAccounts.value.firstOrNull { it.normalizedIdentity() == rawScope }
                    if (saved != null) {
                        prefs.canonicalAccountScope(saved.gridKey, saved.residentName)
                    } else {
                        val sep = rawScope.indexOf(':')
                        if (sep > 0) {
                            prefs.canonicalAccountScope(rawScope.substring(0, sep), rawScope.substring(sep + 1))
                        } else {
                            rawScope
                        }
                    }
                }
            },
        )
    }
}

internal fun createViewerHostQuickReplyWiring(runtime: ViewerHostRuntime, domain: ViewerHostNotificationsDomainImpl): Any = with(runtime) {
    with(domain) {
        QuickReplyToastWiring(
            scope = scope,
            controller = quickReplyToasts,
            chat = session.chat,
            groupChat = session.groupChat,
            conferenceChat = session.conferenceChat,
            connectionState = session.state,
            fallbacksProvider = {
                with(runtime.host) {
                    val localized = LocalizedContextProvider.wrap(app)
                    QuickReplyToastFallbacks(
                        resident = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_RESIDENT)),
                        group = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_GROUP)),
                        conference = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_CONFERENCE)),
                        member = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.NOTIF_FALLBACK_MEMBER)),
                    )
                }
            },
            selfIdProvider = { with(runtime.host) { session.selfId } },
            appInForeground = { with(runtime.host) { appInForeground.value } },
            doNotDisturb = { with(runtime.host) { session.doNotDisturb.value } },
            notificationsEnabled = { kind ->
                with(runtime.host) {
                    when (kind) {
                        QuickReplyToastKind.GROUP_IM -> notifyGroupChat.value

                        QuickReplyToastKind.PRIVATE_IM,
                        QuickReplyToastKind.CONFERENCE_IM,
                        -> notifyPrivateIm.value
                    }
                }
            },
            mutedIds = { with(runtime.host) { session.mutedIds.value } },
            isGroupMuted = { with(runtime.host) { isGroupMuted(it) } },
            openConversationKey = { with(runtime.host) { quickReplyOpenConversationKey.value } },
            openBubbleConversationKeys = { with(runtime.host) { backgroundNotifications.openBubbleConversationKeys() } },
            isPrivacyShieldActive = { with(runtime.host) { privacyShieldState.value.isActive } },
            canShowNames = { with(runtime.host) { !rlvaEnabled.value || session.rlva.canShowNames() } },
            groupNameProvider = { gid ->
                with(runtime.host) {
                    session.groups.value.firstOrNull { it.id == gid }?.name.orEmpty()
                }
            },
            conferenceTitleProvider = { sid ->
                with(runtime.host) {
                    session.conferenceSessions.value[sid]?.title.orEmpty()
                }
            },
            draftStore = chatDrafts,
        ).also { it.start() }
    }
}

internal fun createViewerHostCompanionSessionManager(runtime: ViewerHostRuntime, domain: ViewerHostNotificationsDomainImpl): CompanionSessionManager = with(runtime) {
    with(domain) {
        CompanionSessionManager(
            parentScope = scope,
            activePrimaryAccountScope = ::activePrimaryCompanionScope,
            activePrimaryCanonicalAccountScope = ::activePrimaryCanonicalCompanionScope,
            formatException = { error -> ViewerHostBridge.formatExceptionUserFacing(app, error) },
            endpointPolicyForGrid = { grid -> runtime.host.endpointPolicyForGrid(grid) },
            sessionFactory = { grid, _, gridPolicy, sessionScope ->
                with(runtime.host) {
                    val (compCapHttp, compEqHttp) = companionHttpClientsFor(grid, gridPolicy)
                    CompanionSessionManager.createHeadlessCompanionSession(
                        http = compCapHttp,
                        eventQueueHttp = compEqHttp,
                        scope = sessionScope,
                        endpointPolicy = gridPolicy,
                        networkMonitor = networkMonitor,
                        monotonicClock = SystemClock::elapsedRealtime,
                        isGroupMuted = { groupId ->
                            companionAlertFilterPolicy.isGroupMutedForGrid(
                                gridScope = prefs.resolveGridScope(grid.key),
                                groupId = groupId,
                            )
                        },
                        socks5ProxyProvider = { _proxyConfig.value.activeSocks5UdpProxy() },
                    )
                }
            },
            loginAction = { grid, profile, password, mfaHash, gridPolicy ->
                with(runtime.host) {
                    val compCapHttp = companionCapabilityHttpFor(grid, gridPolicy)
                    val req = LoginRequest(
                        grid = grid,
                        username = profile.residentName,
                        password = password,
                        start = profile.startLocation.ifBlank { "last" },
                        mfaToken = "",
                        mfaHash = mfaHash,
                        deviceId = prefs.deviceId,
                        platformVersion = "Android ${Build.VERSION.RELEASE}",
                        viewerVersion = AppVersion.read(app).versionName,
                        tosAccepted = true,
                        criticalRead = true,
                    )
                    val result = LoginClient.login(compCapHttp, req, endpointPolicy = gridPolicy)
                    val currentGrid = Grid.byKey(profile.gridKey, customGrids.value)
                    if (sameCompanionGridEndpoint(grid, currentGrid)) {
                        result.mfaHash?.let { prefs.saveMfaHash(grid.key, profile.residentName, it) }
                    }
                    result
                }
            },
            listener = object : CompanionEventListener {
                override fun onCompanionSessionDetached(accountScope: String) {
                    companionAlertFilterPolicy.evictAccount(accountScope)
                    with(runtime.host) { spokenReadout.stopCompanionUtterances(accountScope) }
                    backgroundNotifications.clearCompanionNotifications(accountScope)
                    if (selectedCompanionAccountScope.value == accountScope) {
                        selectedCompanionAccountScope.value = companionSessionManager.companionAlts.value
                            .firstOrNull { it.accountScope != accountScope }
                            ?.accountScope
                    }
                }

                override fun onCompanionStateChanged(activeCount: Int) {
                    with(runtime.host) {
                        syncPowerWifiLock()
                        syncBackgroundKeepalive()
                        if (disconnectAllInProgress && activeCount == 0) {
                            return
                        }
                        if (shouldRetainSessionForegroundService(session.state.value, loginUi.value is LoginUi.Working, isAutoReconnectActive(), activeCount > 0 || companionSessionManager.hasActiveCompanionSessions(), companionSessionManager.hasActiveAutoReconnect())) {
                            connectivityObserver?.start()
                            syncForegroundService()
                        } else if (ViewerService.isRunning && !ViewerService.stopPending) {
                            stopSessionForegroundService()
                        }
                    }
                }

                override fun onCompanionReconnectStopped(
                    accountScope: String,
                    residentName: String,
                    reason: CompanionDisconnectReason,
                    detail: String?,
                ) {
                    bugReporter.recordBreadcrumb(
                        "companion",
                        "Companion auto-reconnect stopped ($reason) for $accountScope",
                    )
                    foregroundAlertRouter.onCompanionDisconnectAlert(accountScope)
                    backgroundNotifications.onCompanionDisconnectAlert(
                        accountScope = accountScope,
                        companionResidentName = residentName,
                        reason = reason,
                        detail = detail,
                    )
                }

                override fun onCompanionIncomingIm(
                    accountScope: String,
                    residentName: String,
                    entry: ChatEntry,
                ) {
                    foregroundAlertRouter.onCompanionIncomingIm(accountScope, entry)
                    backgroundNotifications.onCompanionIncomingIm(
                        accountScope = accountScope,
                        companionResidentName = residentName,
                        entry = entry,
                    )
                }

                override fun onCompanionPaymentNotice(
                    accountScope: String,
                    residentName: String,
                    notice: PaymentNotice,
                ) {
                    foregroundAlertRouter.onCompanionPaymentNotice(accountScope, notice)
                    backgroundNotifications.onCompanionPaymentNotice(
                        accountScope = accountScope,
                        companionResidentName = residentName,
                        notice = notice,
                    )
                }

                override fun onCompanionInventoryOffer(
                    accountScope: String,
                    residentName: String,
                    offer: PendingOffer.InventoryOffer,
                    timestampMs: Long,
                ) {
                    foregroundAlertRouter.onCompanionInventoryOffer(accountScope, offer)
                    backgroundNotifications.onCompanionInventoryOffer(
                        accountScope = accountScope,
                        companionResidentName = residentName,
                        offer = offer,
                        timestampMs = timestampMs,
                    )
                }

                override fun onCompanionGroupNotice(
                    accountScope: String,
                    residentName: String,
                    notice: GroupNotice,
                ) {
                    foregroundAlertRouter.onCompanionGroupNotice(accountScope, notice)
                    backgroundNotifications.onCompanionGroupNotice(
                        accountScope = accountScope,
                        companionResidentName = residentName,
                        notice = notice,
                    )
                }
            },
            isAltActivelyViewed = { scopeKey ->
                with(runtime.host) {
                    appInForeground.value &&
                        altMonitorSheetOpen.value &&
                        selectedCompanionAccountScope.value == scopeKey
                }
            },
            maxCompanionSessionsProvider = { with(runtime.host) { DeviceTierDefaults.forTier(deviceTier).maxCompanionSessions } },
            deviceTierProvider = { with(runtime.host) { deviceTier } },
            networkMonitor = networkMonitor,
            autoReconnectEnabledProvider = { with(runtime.host) { autoReconnect.value } },
            credentialsProvider = { profile ->
                with(runtime.host) {
                    val targetGrid = Grid.byKey(profile.gridKey, customGrids.value)
                    // Grid.byKey intentionally defaults to Agni for UI selection. Never use
                    // that fallback to transmit a removed custom grid's saved credentials.
                    if (profile.gridKey != targetGrid.key &&
                        !(profile.gridKey == Grid.LEGACY_MOCK_KEY && targetGrid.key == Grid.LOCAL.key)
                    ) {
                        null
                    } else {
                        CompanionReconnectCredentials(
                            grid = targetGrid,
                            password = prefs.savedPassword(profile.gridKey, profile.residentName),
                            mfaHash = prefs.mfaHash(profile.gridKey, profile.residentName),
                            tosAccepted = prefs.tosAccepted(targetGrid.key),
                        )
                    }
                }
            },
            withWakeLock = { reason, block ->
                with(runtime.host) {
                    powerAndWifiLocks.withWakeLock(reason) {
                        block()
                    }
                }
            },
        ).also { companionSessionManagerRef = it }
    }
}
