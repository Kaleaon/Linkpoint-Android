package app.linkpoint.viewer

import android.os.Build
import android.util.Log
import app.linkpoint.core.OutboundChatQueue
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginTransportException
import app.linkpoint.core.login.LoginValidationException
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.autoAcceptFriendTpForAccount
import app.linkpoint.viewer.data.autoAwayOnBackgroundForAccount
import app.linkpoint.viewer.data.autoAwayTimeoutSecondsForAccount
import app.linkpoint.viewer.data.autoResponseEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMessageForAccount
import app.linkpoint.viewer.data.autoResponseMutedEnabledForAccount
import app.linkpoint.viewer.data.autoResponseMutedMessageForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsEnabledForAccount
import app.linkpoint.viewer.data.autoResponseNonFriendsMessageForAccount
import app.linkpoint.viewer.data.awayMessageForAccount
import app.linkpoint.viewer.data.busyAutoDeclineInventoryForAccount
import app.linkpoint.viewer.data.busyAutoDeclineTpForAccount
import app.linkpoint.viewer.data.busyExemptFriendsFromTpDeclineForAccount
import app.linkpoint.viewer.data.busyMessageForAccount
import app.linkpoint.viewer.data.chatAutoReplaceEnabledForAccount
import app.linkpoint.viewer.data.clearMfaHash
import app.linkpoint.viewer.data.clearSavedPassword
import app.linkpoint.viewer.data.loadAoProfile
import app.linkpoint.viewer.data.loadAssetBlacklist
import app.linkpoint.viewer.data.loadChatAutoReplaceLists
import app.linkpoint.viewer.data.loadKeywordAlertConfig
import app.linkpoint.viewer.data.loadMediaFilterRules
import app.linkpoint.viewer.data.loadRlvaTrustedOwnersForAccount
import app.linkpoint.viewer.data.loadSafetyWatchlist
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.data.mfaHash
import app.linkpoint.viewer.data.rlvaEnabledForAccount
import app.linkpoint.viewer.data.rlvaOwnerVerificationModeForAccount
import app.linkpoint.viewer.data.saveMfaHash
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.savePasswordEnabled
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.data.setLastLogoffEpochSec
import app.linkpoint.viewer.data.syncAndroidDndToBusyForAccount
import app.linkpoint.viewer.data.tosAccepted
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.data.vipFriendsSkipAutoReplyForAccount
import app.linkpoint.viewer.handoff.LocalHandoffReleaseResult
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.net.CoilImageHttpGuard
import app.linkpoint.viewer.security.LoginCredentialCodec
import app.linkpoint.viewer.security.LoginCredentialPolicy
import app.linkpoint.viewer.security.PendingCredentialSave
import app.linkpoint.viewer.ui.BulkUploadSpooler
import app.linkpoint.viewer.voice.VoiceCallNotifications
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.coroutines.coroutineContext

internal fun ViewerHost.selectActiveGridImpl(
    gridKey: String,
    clearUntilRelogGroupSnoozes: Boolean = false,
) {
    prefs.gridKey = gridKey
    syncActiveGridSelection(clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes)
}

internal fun ViewerHost.syncActiveGridSelectionImpl(
    clearUntilRelogGroupSnoozes: Boolean = false,
) {
    val _ = syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
    )
    if (isPrimarySessionActiveOrReconnecting()) return
    trackGridCacheJob(
        scope.launch(Dispatchers.IO) {
            switchActiveGridCacheToResolvedLocked(
                clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
            )
        },
    )
}

internal suspend fun ViewerHost.activateGridImpl(
    gridKey: String? = null,
    clearUntilRelogGroupSnoozes: Boolean = false,
) {
    if (gridKey != null) {
        prefs.gridKey = gridKey
    }
    val _ = syncActiveGridStateInMemory(
        clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
    )
    switchActiveGridCacheToResolvedLocked(
        clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
    )
}

internal fun ViewerHost.syncActiveGridStateInMemoryImpl(
    clearUntilRelogGroupSnoozes: Boolean = false,
): Grid {
    val sessionActive = isPrimarySessionActiveOrReconnecting()
    val effectiveGrid = resolveActiveGrid()
    _activeGrid.value = effectiveGrid
    if (sessionActive) {
        return effectiveGrid
    }
    if (activeSessionGridKey.isNotBlank() &&
        !activeSessionGridKey.trim().equals(effectiveGrid.key.trim(), ignoreCase = true)
    ) {
        activeSessionGridKey = ""
        activeSessionResidentName = ""
        ViewerHostBridge.unregisterScheduledGroupNoticeHost(this)
    }
    val targetKey = GridCacheKey.fromGrid(effectiveGrid)
    prefs.activeGridCacheKey = targetKey
    activeGridDisplayLabel.value = effectiveGrid.label
    val effectiveClearUntilRelog = clearUntilRelogGroupSnoozes || targetKey != caches.activeGridKey()
    reloadGridScopedPrefs(
        targetKey = targetKey,
        gridKey = effectiveGrid.key,
        clearUntilRelogGroupSnoozes = effectiveClearUntilRelog,
    )
    return effectiveGrid
}

private suspend fun ViewerHost.switchActiveGridCacheToResolvedLocked(
    clearUntilRelogGroupSnoozes: Boolean = false,
) {
    gridCacheMutex.withLock {
        val _ = switchActiveGridCacheForResolvedGridLocked(
            clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
        )
    }
}

internal suspend fun ViewerHost.switchActiveGridCacheForResolvedGridLockedImpl(
    clearUntilRelogGroupSnoozes: Boolean = false,
): Boolean {
    if (isPrimarySessionActiveOrReconnecting()) return false
    val effectiveGrid = resolveActiveGrid()
    _activeGrid.value = effectiveGrid
    val previousCacheKey = caches.activeGridKey()
    switchActiveGridCacheLocked(
        grid = effectiveGrid,
        updateLindenSession = effectiveGrid.kind != DestinationKind.LINKPOINT_WORLD,
        clearUntilRelogGroupSnoozes = clearUntilRelogGroupSnoozes,
    )
    return caches.activeGridKey() != previousCacheKey
}

internal fun ViewerHost.reloadAccountScopedPreferencesFromStoreImpl() {
    prefs.evictBlobMemoryCache()
    val accountKey = activeAccountKey()
    val legacyAccount = legacyActiveAccountKey()
    refreshOutfitLookbookState()
    reloadContactSets()
    reloadVipFriendIds()
    reloadRecentPeople()
    aoProfile.value = prefs.loadAoProfile(accountKey, legacyAccount)
    assetBlacklistStore.loadPermanent(
        entries = prefs.loadAssetBlacklist(accountKey, legacyAccount),
        clearTemporary = false,
        selfAvatarId = session.selfId,
    )
    safetyWatchlistStore.load(
        newEntries = prefs.loadSafetyWatchlist(accountKey, legacyAccount),
        selfAvatarId = session.selfId,
    )
    latestWatchlistAlert.value = null
    mediaDomainFilterStore.loadPermanent(
        rules = prefs.loadMediaFilterRules(accountKey, legacyAccount),
        clearSession = false,
    )
    lindenLedger.reloadGuardrails(accountKey)
    reloadAccountScopedSocialAndRlvaPrefs(accountKey)
}

internal fun ViewerHost.reloadAccountScopedSocialAndRlvaPrefs(accountKey: String = activeAccountKey()) {
    val dndToBusy = prefs.syncAndroidDndToBusyForAccount(accountKey)
    syncAndroidDndToBusy.value = dndToBusy
    syncSystemAudioPolicyObservation(dndPresenceSyncEnabled = dndToBusy)
    session.updatePresenceConfig(
        session.presenceConfig.value.copy(
            awayMessage = prefs.awayMessageForAccount(accountKey),
            busyMessage = prefs.busyMessageForAccount(accountKey),
            busyAutoDeclineTp = prefs.busyAutoDeclineTpForAccount(accountKey),
            autoAcceptFriendTp = prefs.autoAcceptFriendTpForAccount(accountKey),
            busyExemptFriendsFromTpDecline = prefs.busyExemptFriendsFromTpDeclineForAccount(accountKey),
            busyAutoDeclineInventory = prefs.busyAutoDeclineInventoryForAccount(accountKey),
            autoAwayTimeoutSeconds = prefs.autoAwayTimeoutSecondsForAccount(accountKey),
            autoAwayOnBackground = prefs.autoAwayOnBackgroundForAccount(accountKey),
            autoResponseEnabled = prefs.autoResponseEnabledForAccount(accountKey),
            autoResponseMessage = prefs.autoResponseMessageForAccount(accountKey),
            autoResponseNonFriendsEnabled = prefs.autoResponseNonFriendsEnabledForAccount(accountKey),
            autoResponseNonFriendsMessage = prefs.autoResponseNonFriendsMessageForAccount(accountKey),
            autoResponseMutedEnabled = prefs.autoResponseMutedEnabledForAccount(accountKey),
            autoResponseMutedMessage = prefs.autoResponseMutedMessageForAccount(accountKey),
            vipFriendsSkipAutoReply = prefs.vipFriendsSkipAutoReplyForAccount(accountKey),
        ),
    )
    keywordAlertConfig.value = prefs.loadKeywordAlertConfig(accountKey)
    chatAutoReplaceEnabled.value = prefs.chatAutoReplaceEnabledForAccount(accountKey)
    chatAutoReplaceLists.value = prefs.loadChatAutoReplaceLists(accountKey)
    val accountRlvaEnabled = prefs.rlvaEnabledForAccount(accountKey)
    val accountRlvaMode = prefs.rlvaOwnerVerificationModeForAccount(accountKey)
    val accountRlvaOwners = prefs.loadRlvaTrustedOwnersForAccount(accountKey)
    rlvaEnabled.value = accountRlvaEnabled
    rlvaOwnerVerificationMode.value = accountRlvaMode
    rlvaTrustedOwners.value = accountRlvaOwners
    session.setRlvaEnabled(accountRlvaEnabled)
    session.setRlvaOwnerVerificationMode(accountRlvaMode)
    session.setRlvaTrustedOwners(accountRlvaOwners)
}

internal fun ViewerHost.loginImpl(
    grid: Grid,
    name: String,
    password: String,
    remember: Boolean,
    start: String,
    mfaToken: String,
    savePassword: Boolean = prefs.savePasswordEnabled,
    tosAccepted: Boolean = prefs.tosAccepted(grid.key),
    isAutoReconnect: Boolean = false,
    passwordEditedManually: Boolean = false,
) {
    if (loginUi.value is LoginUi.Working || session.state.value != ConnectionState.DISCONNECTED) return
    val isLocalGrid = grid.key == Grid.LOCAL.key
    // TPV compliance: never assert agree_to_tos on the user's behalf for external grids.
    // The login screen presents the grid's Terms of Service and collects explicit acceptance first.
    // The built-in On-device Local Region is hosted locally on this device and has no external ToS.
    if (!isLocalGrid && !tosAccepted) {
        loginUi.value = LoginUi.Failed(
            message = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_TOS_REQUIRED), grid.label),
            code = "terms",
            typedReason = LoginFailureReason.TermsOfServiceNotAccepted(grid.label),
        )
        return
    }
    val previousGridKey = retainedGrid?.key ?: activeSessionGridKey
    val previousResident = retainedName.takeIf { it.isNotBlank() } ?: activeSessionResidentName
    if (shouldClearSessionStateOnLogin(
            isAutoReconnect = isAutoReconnect,
            previousGridKey = previousGridKey,
            targetGridKey = grid.key,
            previousResidentName = previousResident,
            targetResidentName = name,
        )
    ) {
        autoReconnectController.cancel()
        outboundChatQueue.clear()
        clearSessionNotifications()
        parcelAudio.resetMeteredAudioOverride()
        clearUntilRelogGroupSnoozes()
        prefs.evictBlobMemoryCache()
    }
    userWantsConnected = true
    lastDisconnectWasKick = false
    autoReconnectController.resetIfExhausted()
    retainedGrid = grid
    retainedName = name
    retainedSecret = if (isLocalGrid) "" else password
    retainedRemember = remember
    activeEndpointPolicy.set(endpointPolicyForGrid(grid))
    streamingCache.updateImageHostPolicy(
        CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = session.mapServerUrl.value,
            endpointPolicy = activeEndpointPolicy.get(),
        ),
    )
    loginUi.value = LoginUi.Working
    refreshActiveGrid()
    syncPowerWifiLock(loginInProgress = true)
    lastDisconnectNotice.value = null
    userInitiatedLogout = false
    val serviceRunning = ViewerService.isRunning && !ViewerService.stopPending
    if (shouldSyncForegroundServiceAtLoginStart(
            appInForeground = appInForeground.value,
            serviceRunning = serviceRunning,
        )
    ) {
        syncForegroundService()
    }
    loginJob?.cancel()
    loginJob = scope.launch {
        val cleanToken = LoginClient.sanitizeMfaToken(mfaToken)
        val heldBackgroundWakeLock =
            !appInForeground.value && powerAndWifiLocks.acquireHandshakeWakeLock("login_handshake")
        connectivityObserver?.start()
        try {
            var effectiveGrid = grid
            var effectivePassword = password
            if (isLocalGrid) {
                val readyStatus = ensureLocalGridReady(
                    canStartInForeground = shouldStartLocalGridForegroundService(
                        appInForeground = appInForeground.value,
                        serviceRunning = LocalGridService.activeInstance != null,
                    ),
                    backgroundStartMessage =
                    localRegionStartMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_LOCAL_REGION_BACKGROUND_START)),
                    startTimeoutMessage = { seconds ->
                        localRegionStartQuantityMessage(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.LOGIN_LOCAL_REGION_START_TIMEOUT),
                            seconds.toInt(),
                            seconds,
                        )
                    },
                    startLocalGrid = { startLocalGrid(prefs.localGridShareable) },
                )
                if (readyStatus is LocalGridStatus.Failed) {
                    loginUi.value = LoginUi.Failed(
                        message = readyStatus.message,
                        typedReason = LoginFailureReason.LocalGridFailed(readyStatus.message),
                    )
                    if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                        stopSessionForegroundService()
                    }
                    return@launch
                }
                val target = resolveLocalLoginTarget(
                    grid = grid,
                    enteredPassword = password,
                    readyStatus = readyStatus,
                    activeSecret = LocalGridRuntime.activeSecret(),
                )
                effectiveGrid = target.grid
                effectivePassword = target.password
            }
            val targetCompanionScope = SavedAccountProfile.normalizedIdentity(grid.key, name)
            val targetCanonicalScope = companionCanonicalAccountScope(grid, name)
            // Cancel and await every matching canonical or legacy companion session before primary login.
            companionSessionManager.disconnectCompanionForPrimaryAccount(
                canonicalScope = targetCanonicalScope,
                accountScope = targetCompanionScope,
            )
            val handoff = _pendingHandoffSession.value
            if (!isLocalGrid &&
                !isAutoReconnect &&
                handoff != null &&
                handoff.hasLocalReleaseToken &&
                localHandoffReleaseEnabled.value
            ) {
                val releaseResult = localHandoffCoordinator.requestSessionRelease(
                    serviceId = handoff.localServiceId,
                    nonce = handoff.localNonce,
                    certPin = handoff.localCertPin,
                )
                val releasedCleanly = releaseResult is LocalHandoffReleaseResult.Released
                bugReporter.recordBreadcrumb(
                    "handoff",
                    "Local session release result: ${releaseResult::class.simpleName}",
                )
                _pendingHandoffSession.value = handoff.copy(
                    localServiceId = null,
                    localNonce = null,
                    localCertPin = null,
                    guidedFallbackActive = !releasedCleanly,
                )
            }
            val req = LoginRequest(
                grid = effectiveGrid,
                username = name,
                password = effectivePassword,
                start = start,
                mfaToken = cleanToken,
                // Never send a stored trusted-device hash alongside a fresh TOTP code.
                mfaHash = if (cleanToken.isNotEmpty()) "" else prefs.mfaHash(grid.key, name),
                deviceId = prefs.deviceId,
                platformVersion = "Android ${Build.VERSION.RELEASE}",
                // The real CI-stamped build version, so the grid sees the actual build.
                viewerVersion = AppVersion.read(app).versionName,
                tosAccepted = true,
                criticalRead = resolveCriticalReadFlag(
                    isAutoReconnect = isAutoReconnect,
                    criticalMessageSeenGridKey = criticalMessageSeenGridKey,
                    gridKey = grid.key,
                ),
            )
            val result = LoginClient.login(
                capabilityHttp,
                req,
                endpointPolicy = activeEndpointPolicy.get(),
            )
            if (remember) {
                result.mfaHash?.let { prefs.saveMfaHash(grid.key, name, it) }
            } else {
                prefs.clearMfaHash(grid.key, name)
            }
            prefs.gridKey = grid.key
            refreshActiveGrid()
            prefs.remember = remember
            prefs.savePasswordEnabled = savePassword
            prefs.startLocation = start
            prefs.rememberedName = if (remember) name else ""
            if (!isLocalGrid) {
                if (savePassword && remember) {
                    prefs.savePassword(grid.key, name, password)
                } else {
                    prefs.clearSavedPassword(grid.key, name)
                }
                if (LoginCredentialPolicy.shouldOfferSave(
                        gridKey = grid.key,
                        residentName = name,
                        password = password,
                        passwordEditedManually = passwordEditedManually,
                        isAutoReconnect = isAutoReconnect,
                    )
                ) {
                    val trimmedName = name.trim()
                    _pendingCredentialSave.value = PendingCredentialSave(
                        id = LoginCredentialCodec.formatIdentifier(trimmedName, grid.key),
                        gridKey = LoginCredentialCodec.normalizeGridKey(grid.key),
                        residentName = trimmedName,
                        password = password,
                    )
                }
            }
            if (remember && name.trim().isNotEmpty()) {
                val trimmedName = name.trim()
                val targetIdentity = SavedAccountProfile(
                    gridKey = grid.key,
                    gridLabel = grid.label,
                    residentName = trimmedName,
                ).normalizedIdentity()
                val existingProfile = prefs.loadSavedAccounts()
                    .firstOrNull { it.normalizedIdentity() == targetIdentity }
                savedAccounts.value = prefs.upsertSavedAccount(
                    SavedAccountProfile(
                        gridKey = grid.key,
                        gridLabel = grid.label,
                        residentName = trimmedName,
                        startLocation = start.ifBlank { "last" },
                        lastLoginMs = System.currentTimeMillis(),
                        accentColorKey = existingProfile?.accentColorKey,
                        roleBadge = existingProfile?.roleBadge,
                        notificationToneUri = existingProfile?.notificationToneUri,
                        useDistinctNotificationGroup = existingProfile?.useDistinctNotificationGroup ?: true,
                    ),
                )
                syncAccountNotificationGroupsImpl()
            }
            savedPasswordCount.value = prefs.savedPasswordCount()
            val priorSessionGridKey = OutboundChatQueue.normalizeGridKey(activeSessionGridKey)
            val nextSessionGridKey = OutboundChatQueue.normalizeGridKey(grid.key)
            val priorSelfId = session.selfId ?: session.retainedReconnectAgentId
            val nextSelfId = runCatching { UUID.fromString(result.agentId) }.getOrNull()
            val sessionChanged =
                (priorSessionGridKey != null && nextSessionGridKey != null && priorSessionGridKey != nextSessionGridKey) ||
                    (priorSelfId != null && nextSelfId != null && priorSelfId != nextSelfId)
            if (sessionChanged) {
                clearSessionTransientStateImpl(userInitiated = false, clearTransientUserStores = true)
            }
            val clearTransientForRelog = shouldClearSessionAudioAndSnoozesOnLogin(
                isAutoReconnect = isAutoReconnect,
                sessionChanged = sessionChanged,
            )
            if (clearTransientForRelog) {
                parcelAudio.resetMeteredAudioOverride()
                clearInMemoryGroupNoticeDigest()
            }
            invalidateSessionPersistenceScope()
            spatialPinLoginResidentId = nextSelfId
            activeSessionGridKey = grid.key
            activeSessionResidentName = name.trim().ifEmpty { "${result.firstName} ${result.lastName}".trim() }
            spatialPinAccountEpoch.update { it + 1L }
            switchActiveGridCache(
                grid = grid,
                clearUntilRelogGroupSnoozes = clearTransientForRelog,
            )
            session.connect(result, grid, isAutoReconnect = isAutoReconnect)
            if (session.state.value == ConnectionState.CONNECTED) {
                val _ = ensureConnectedPersistenceScope(session.selfId ?: nextSelfId)
                val _ = EventReminderScheduler.reconcileGridEventNotifications(
                    context = app,
                    gridScope = activeGridCacheKey.value,
                    notifications = result.eventNotifications,
                    remoteSupported = result.hasEventNotifications,
                )
            }
            _pendingHandoffSession.value?.let { pending ->
                requestAppNavigation(
                    tab = pending.tab,
                    moreScreen = pending.moreScreen,
                    clearMoreScreen = pending.moreScreen == null,
                )
                _pendingHandoffSession.value = null
            }
            session.accountMaturity.value.current?.let { confirmed ->
                prefs.lastSyncedMaturityRating = confirmed.code
                lastSyncedMaturityRating.value = confirmed.code
            }
            clearLoginFormDraft()
            loginUi.value = LoginUi.Idle
        } catch (e: CancellationException) {
            val replacedByNewerLogin = loginJob != null &&
                loginJob !== coroutineContext[Job]
            if (!replacedByNewerLogin) {
                loginUi.value = LoginUi.Idle
            }
            if (shouldStopForegroundServiceOnLoginAbort(
                    connectionState = session.state.value,
                    autoReconnectActive = isAutoReconnectActive(),
                    replacedByNewerLogin = replacedByNewerLogin,
                )
            ) {
                stopSessionForegroundService()
            }
            throw e
        } catch (e: LoginFailure) {
            // A critical-message refusal has now actually displayed the grid's message to
            // the user (LoginUi.Failed shows it) on an interactive login, so the next
            // interactive attempt for this grid may honestly assert read_critical.
            if (shouldRecordCriticalMessageSeen(isAutoReconnect = isAutoReconnect, failureCode = e.code)) {
                criticalMessageSeenGridKey = grid.key
            }
            if (e.mfaRequired) {
                // Purge any stale or expired trusted-device hash so retries submit cleanly.
                prefs.clearMfaHash(grid.key, name)
                loginUi.value = LoginUi.NeedsMfa(
                    message = e.debugMessage,
                    rejectedCode = e.code == "mfa_failed" || e.reason == "mfa_failure" || cleanToken.isNotEmpty(),
                    typedReason = e.typedReason,
                )
                stopSessionForegroundService(primaryAutoReconnectActive = false)
            } else {
                loginUi.value = LoginUi.Failed(
                    message = e.debugMessage,
                    code = e.code,
                    typedReason = e.typedReason,
                )
            }
            if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                stopSessionForegroundService()
            }
        } catch (e: LoginValidationException) {
            loginUi.value = LoginUi.Failed(
                message = e.debugMessage,
                typedReason = e.typedReason,
            )
            if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                stopSessionForegroundService()
            }
        } catch (e: IllegalArgumentException) {
            val _ = runCatching { Log.w("ViewerHostLogin", "Login invalid argument: ${e.message}", e) }
            loginUi.value = LoginUi.Failed(
                message = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_CHECK_DETAILS)),
                typedReason = LoginFailureReason.InvalidInput,
            )
            if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                stopSessionForegroundService()
            }
        } catch (e: LoginTransportException) {
            loginUi.value = LoginUi.Failed(
                message = e.debugMessage,
                typedReason = e.typedReason,
            )
            if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                stopSessionForegroundService()
            }
        } catch (e: Exception) {
            val _ = runCatching {
                Log.w("ViewerHostLogin", "Unexpected login error (${e::class.java.simpleName}): ${e.message}", e)
            }
            val fallback = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_UNKNOWN_ERROR))
            val detail = ViewerHostBridge.formatExceptionUserFacing(app, e, fallbackMessage = fallback)
            loginUi.value = LoginUi.Failed(
                message = loginFailureMessage(ViewerHostBridge.stringRes(ViewerHostStringKey.LOGIN_FAILED_COULD_NOT_CONNECT), detail),
                typedReason = LoginFailureReason.ConnectionError(detail),
            )
            if (session.state.value == ConnectionState.DISCONNECTED && !isAutoReconnectActive()) {
                stopSessionForegroundService()
            }
        } finally {
            if (heldBackgroundWakeLock) {
                powerAndWifiLocks.releaseHandshakeWakeLock("login_handshake")
            }
            if (loginJob === coroutineContext[Job]) {
                loginJob = null
            }
            syncPowerWifiLock()
            refreshActiveGrid()
        }
    }
}

/**
 * Clears session-scoped transient UI/runtime state.
 *
 * When [clearOutboundChat] is `false` (used by terminal-disconnect teardown after the
 * conditional queue drain already ran), chat enqueued by a newer reconnect is preserved.
 * Explicit [userInitiated] logout always clears the outbound chat queue.
 */
internal fun ViewerHost.clearSessionTransientStateImpl(
    userInitiated: Boolean,
    clearTransientUserStores: Boolean = userInitiated,
    clearOutboundChat: Boolean = true,
) {
    if (userInitiated) {
        userInitiatedLogout = true
        lastDisconnectNotice.value = null
    }
    if (clearTransientUserStores) {
        chatDrafts.clearAll()
        scriptEditorDrafts.clear()
        notecardEditorSessions.clear()
        chatSentHistory.clearAll()
        dismissedImThreads.clearAll()
        imInboxTriage.clearSessionState()
        chatNavigationState.clearAll()
        disposeBulkUploadState()
        if (userInitiated || pendingInboundTextShare.value?.isSessionScoped == true) {
            pendingInboundTextShare.value = null
        }
    }
    quickRoutineRunner.stop("Session ended")
    automationBannerStateFlow.value = null
    mcpController.clearUndoSnapshots()
    parcelVenueProfileController.resetTransientState()
    shutdownLocalHandoffSourceServer()
    mcpPolicy.resetSessionState(
        reason = if (userInitiated) "session_logout_or_switch" else "session_reset",
        clearAuditLog = true,
    )
    mcpApprovalNotifications.cancelForSessionReset()
    if (userInitiated || clearOutboundChat) outboundChatQueue.clear()
    activeBeacon.value = null
    focusCameraTarget.value = null
    clearDiagnosticOverlays()
    paymentTarget.value = null
    profileTarget.value = null
    pendingTabReturnPreserve.value = null
    pendingMorePush.value = null
    imTarget.value = null
    inventoryShareTarget.value = null
    pendingChatDropPayload.value = null
    inventoryShareFeedback.value = null
    pendingInventoryReveal.value = null
    pendingBuildStudioEdit.value = null
    pendingAttachmentFitter.value = null
    pendingDesktopBuildCommand.value = null
    buildUndoRedoAvailability.value = BuildUndoRedoAvailability()
    abuseReportTarget.value = null
    groupTarget.value = null
    conferenceTarget.value = null
    groupNoticeTarget.value = null
    peopleHubTab.value = null
    pendingTeleportPrompt.value = null
    pendingCrossGridReminderTeleport.value = null
    pendingMapDestination.value = null
    pendingChatCommandPrompt.value = null
    pendingRoutineTrigger.value = null
    pendingEepEditorSettingsItem.value = null
    pendingOpenEepEditor.value = false
    clearSessionTransientSkyState()
    pendingOpenLinkManager.value = null
    lastCapturedSnapshot.value = null
    groupInspectorJob?.cancel()
    groupInspectorState.value = null
    parcelInspectorJob?.cancel()
    parcelInspectorState.value = null
    aboutLandTargetParcel.value = null
    clearParcelLandResourcesReport()
    clearParcelBudgetFocusLocalId()
    pendingAgentActionPrompt.value = null
    pendingObjectImInfo.value = null
    experienceInspectorJob?.cancel()
    experienceInspectorState.value = null
    classifiedInspectorJob?.cancel()
    classifiedInspectorState.value = null
    eventInspectorJob?.cancel()
    eventInspectorState.value = null
    pendingUnsupportedUriNotice.value = null
    notificationDrawerOpen.value = false
    placesDrawerOpen.value = false
    if (session.state.value == ConnectionState.DISCONNECTED &&
        (session.inventory.value.folders.isNotEmpty() || session.inventory.value.rootId != null)
    ) {
        val resetGrid = resolveActiveGrid().takeIf { it.kind != DestinationKind.LINKPOINT_WORLD }
            ?: Grid.AGNI
        session.setActiveGrid(resetGrid)
    }
    clearAccountScopedState()
    prefs.evictBlobMemoryCache()
    parcelAudio.resetMeteredAudioOverride()
    parcelAudio.clearReconnectMediaContinuity()
    clearUntilRelogGroupSnoozes()
    pendingMapRegionQuery.value = null
    clearSessionNotifications()
    privacyShieldController.resetTransientNotices()
    griefGuard.onSessionOrRegionReset()
    griefPanicShieldController.reset()
    chatTranslationController.resetSessionState()
    chatIntelligenceController.resetSessionState()
    voiceLiveCaptions.resetForDisconnect()
    voiceActionCoordinator.reset()
    parcelVideo.dismissPopOut()
    silencedIncomingCallId.value = null
    incomingCallRingtone.stop()
    VoiceCallNotifications.dismissIncomingCall(app)
    subViews.reset()
    buildTransformClipboard.value = BuildTransformClipboard()
    buildShapeClipboard.value = BuildShapeClipboard()
    inventoryClipboard.value = emptyList()
    inventoryNavigation.reset()
    inventoryUndoCoordinator.clear()
    avatarPoserController.clearLiveAlignmentScope()
    inventoryPaneCoordinator.clear()
    layoutPackController.closeAllInventoryFloaters()
    appearanceDraft.reset(selfId = null, appearance = null)
    appearanceBomPreview.clearAll()
    clearAllSessionLocalPreviews()
    TerrainComposition.clearNoiseCache()
    WorldPicker.trimMemory(aggressive = true)
}

internal fun ViewerHost.disposeBulkUploadState() {
    ViewerHostBridge.disposeBulkUploadController(this)
    val leftoverSpoolPath = activeBulkUploadSpoolDirPath
    activeBulkUploadSpoolDirPath = null
    if (!leftoverSpoolPath.isNullOrBlank()) {
        val _ = BulkUploadSpooler.deleteSessionDir(leftoverSpoolPath)
    }
    val leftoverBatchPath = activeBulkUploadBatchDirPath
    activeBulkUploadBatchDirPath = null
    if (!leftoverBatchPath.isNullOrBlank()) {
        val _ = InboundShareStager.deleteBatchDirectory(leftoverBatchPath)
    }
}

internal fun ViewerHost.clearSessionNotifications() {
    notificationPresentation.reset()
    backgroundNotifications.cancelPrimaryBackgroundNotifications()
}

internal fun ViewerHost.logoutImpl() = performLogoutImpl(includeCompanions = false)

internal fun ViewerHost.performLogoutImpl(includeCompanions: Boolean) {
    val signedOutScope = activeAccountKey()
    val logoffEpochSec = (System.currentTimeMillis() / 1000L).coerceAtLeast(1L)
    prefs.setLastLogoffEpochSec(signedOutScope, logoffEpochSec)
    userWantsConnected = false
    retainedGrid = null
    activeSessionGridKey = ""
    activeSessionResidentName = ""
    retainedSecret = ""
    retainedRemember = false
    autoReconnectController.cancel()
    loginJob?.cancel()
    loginJob = null
    loginUi.value = LoginUi.Idle
    refreshActiveGrid()
    session.clearRetainedChat()
    sleepTimer.cancel()
    parcelAudio.clearReconnectMediaContinuity()
    resetGuestHandoffOnLogout()
    companionWindowRegistry.closeAllForSessionDisconnect()
    clearSessionTransientStateImpl(userInitiated = true)
    ViewerHostBridge.clearScheduledGroupNoticeSession()
    invalidateSessionPersistenceScope()
    ViewerHostBridge.unregisterScheduledGroupNoticeHost(this)
    scheduleAppSearchClearAccount(signedOutScope)
    if (includeCompanions) {
        disconnectAllInProgress = true
    }
    logoutJob = scope.launch {
        try {
            if (!parcelAudio.state.value.isAnyStreamActive) {
                withContext(Dispatchers.Main) {
                    parcelAudio.stopInactivePlaybackForLogout()
                    ViewerService.syncMediaNotification(
                        context = app,
                        mediaSession = null,
                        metadata = null,
                        isPlaying = false,
                        masterMuted = false,
                    )
                }
            }
            if (includeCompanions) {
                coroutineScope {
                    val _ = launch { session.logout() }
                    val _ = launch { companionSessionManager.disconnectAll() }
                }
            } else {
                session.logout()
            }
        } finally {
            if (includeCompanions) {
                disconnectAllInProgress = false
            }
        }
        stopSessionForegroundService()
        val resolvedCacheKey = GridCacheKey.fromGrid(resolveActiveGrid())
        if (resolvedCacheKey != caches.activeGridKey() ||
            resolvedCacheKey != prefs.activeGridCacheKey ||
            hasPendingGridStoragePurges()
        ) {
            activateGrid()
        }
    }
}
