package app.linkpoint.viewer

import android.content.Intent
import app.linkpoint.core.TransportRecoveryTrigger
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.viewer.data.savePasswordEnabled
import app.linkpoint.viewer.data.savedPassword
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal fun ViewerHost.abortInFlightLindenLoginAndConnection(markUserInitiatedLogout: Boolean = false): Job? {
    userWantsConnected = false
    autoReconnectController.cancel()
    loginJob?.cancel()
    loginJob = null
    loginUi.value = LoginUi.Idle
    session.clearReconnectSnapshot()
    session.clearVoiceContinuity()
    parcelAudio.clearReconnectMediaContinuity()
    return if (session.state.value != ConnectionState.DISCONNECTED) {
        if (markUserInitiatedLogout) {
            userInitiatedLogout = true
        }
        scope.launch {
            session.cancelConnection()
            stopViewerService()
        }
    } else {
        stopViewerService()
        null
    }
}

internal fun ViewerHost.cancelLoginImpl() {
    userWantsConnected = false
    autoReconnectController.cancel()
    loginJob?.cancel()
    loginJob = null
    loginUi.value = LoginUi.Idle
    refreshActiveGrid()
    outboundChatQueue.clear()
    clearSessionNotifications()
    session.clearReconnectSnapshot()
    session.clearVoiceContinuity()
    chatTranslationController.resetSessionState()
    chatIntelligenceController.resetSessionState()
    voiceLiveCaptions.resetForDisconnect()
    parcelAudio.resetMeteredAudioOverride()
    parcelAudio.clearReconnectMediaContinuity()
    parcelAudio.clearAccountScope()
    clearUntilRelogGroupSnoozes()
    if (session.state.value == ConnectionState.CONNECTING || session.state.value == ConnectionState.LOGGING_OUT) {
        userInitiatedLogout = true
        scope.launch {
            session.cancelConnection()
            stopViewerService()
            syncActiveGridSelection()
        }
    } else if (session.state.value == ConnectionState.DISCONNECTED) {
        stopViewerService()
        syncActiveGridSelection()
    }
}

internal fun ViewerHost.clearRetainedChatImpl() {
    session.clearRetainedChat()
}

internal fun ViewerHost.dismissDisconnectNoticeImpl() {
    lastDisconnectNotice.value = null
    session.clearRetainedChat()
}

internal fun ViewerHost.retryActiveRecoveryImpl() {
    scope.launch {
        errorRecoveryManager.clearActiveError()
        errorRecoveryManager.processRetryQueue()
        if (
            networkMonitor.isOnline.value &&
            (session.state.value == ConnectionState.RECONNECTING || session.state.value == ConnectionState.CONNECTED)
        ) {
            session.requestTransportRecovery(TransportRecoveryTrigger.MANUAL)
        }
    }
}

internal fun ViewerHost.retryAutoReconnectNowImpl() {
    autoReconnectController.wakeScheduledBackoff()
    if (autoReconnectState.value is AutoReconnectState.Exhausted) {
        autoReconnectController.resetIfExhausted()
        if (canAutoReconnect()) {
            scheduleAutoReconnect()
        }
    }
    retryActiveRecovery()
}

internal fun ViewerHost.cancelAutoReconnectImpl() {
    val wasAutoReconnectActive = autoReconnectController.isActive
    val currentReconnectState = autoReconnectState.value
    val _ = executeCancelAutoReconnect(
        wasAutoReconnectActive = wasAutoReconnectActive,
        autoReconnectState = currentReconnectState,
        connectionState = session.state.value,
        clearUserWantsConnected = { userWantsConnected = false },
        cancelController = { autoReconnectController.cancel() },
        resetExhausted = { autoReconnectController.resetIfExhausted() },
        cancelReconnectLogin = {
            loginJob?.cancel()
            loginJob = null
            loginUi.value = LoginUi.Idle
        },
        refreshActiveGrid = { refreshActiveGrid() },
        drainOutboundChat = { outboundChatQueue.drainAll().map { it.clientId } },
        clearContinuityState = {
            session.clearReconnectSnapshot()
            session.clearVoiceContinuity()
            chatTranslationController.resetSessionState()
            chatIntelligenceController.resetSessionState()
            voiceLiveCaptions.resetForDisconnect()
            parcelAudio.resetMeteredAudioOverride()
            parcelAudio.clearReconnectMediaContinuity()
            clearUntilRelogGroupSnoozes()
        },
        cancelConnectionAndStopService = {
            scope.launch {
                session.cancelConnection()
                stopViewerService()
                syncActiveGridSelection()
            }
        },
        stopServiceAndSyncGrid = {
            stopViewerService()
            syncActiveGridSelection()
        },
        failTrackedDirectReplies = { drainedIds ->
            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                clearSessionNotifications()
            }
        },
    )
}

internal fun ViewerHost.clearLoginPromptImpl() {
    if (loginUi.value is LoginUi.NeedsMfa || loginUi.value is LoginUi.Failed) {
        loginUi.value = LoginUi.Idle
    }
}

internal fun ViewerHost.configureAutoReconnectContextForTestingImpl(grid: Grid, name: String, secret: String) {
    retainedGrid = grid
    retainedName = name
    retainedSecret = secret
    userWantsConnected = true
    prefs.autoReconnect = true
    autoReconnect.value = true
}

internal fun ViewerHost.canAutoReconnect(): Boolean {
    val grid = retainedGrid ?: return false
    val secret = retainedSecret.ifEmpty { prefs.savedPassword(grid.key, retainedName) }
    val hasLocalSecret = grid.key == Grid.LOCAL.key && LocalGridRuntime.activeSecret() != null
    return canAutoReconnectCredentials(
        grid = grid,
        name = retainedName,
        secret = secret,
        hasLocalSecret = hasLocalSecret,
    )
}

internal fun ViewerHost.isAutoReconnectActive(): Boolean = isAutoReconnectStateActive(autoReconnectState.value)

internal fun ViewerHost.stopViewerService() {
    clearForegroundServiceTimeoutState()
    backgroundKeepaliveScheduler.cancel()
    connectivityObserver?.stop()
    powerAndWifiLocks.releaseAll()
    ViewerService.markStopPending()
    val _ = runCatching { app.stopService(Intent(app, ViewerService::class.java)) }
}

/**
 * Lumiya Reconnect(): after an unexpected disconnect, re-login at "last"
 * with the retained credentials using bounded exponential backoff (up to 10 attempts).
 * Pauses while offline, wakes early on network handover, and stops on explicit
 * logout, MFA demand, or success while keeping [ViewerService] alive throughout.
 */
internal fun ViewerHost.scheduleAutoReconnect() {
    val grid = retainedGrid ?: return
    val name = retainedName
    val secret = retainedSecret.ifEmpty { prefs.savedPassword(grid.key, name) }
    val remember = retainedRemember
    val hasLocalSecret = grid.key == Grid.LOCAL.key && LocalGridRuntime.activeSecret() != null
    if (!canAutoReconnectCredentials(grid, name, secret, hasLocalSecret)) return
    connectivityObserver?.start()
    autoReconnectController.start(
        shouldContinue = {
            userWantsConnected &&
                autoReconnect.value &&
                session.state.value != ConnectionState.CONNECTED
        },
        onAttemptStarting = { attempt, maxAttempts ->
            bugReporter.recordBreadcrumb("session", "Auto-reconnect attempt $attempt/$maxAttempts")
        },
        attemptReconnect = {
            if (!userWantsConnected || session.state.value != ConnectionState.DISCONNECTED) {
                return@start if (session.state.value == ConnectionState.CONNECTED) {
                    ReconnectAttemptResult.CONNECTED
                } else {
                    ReconnectAttemptResult.ABORT
                }
            }
            powerAndWifiLocks.withWakeLock("auto_reconnect_attempt") {
                val previousLoginJob = loginJob
                login(
                    grid = grid,
                    name = name,
                    password = secret,
                    remember = remember,
                    start = "last",
                    mfaToken = "",
                    savePassword = prefs.savePasswordEnabled,
                    tosAccepted = true,
                    isAutoReconnect = true,
                )
                val attemptLoginJob = loginJob?.takeIf { it !== previousLoginJob }
                awaitReconnectAttempt(
                    userWantsConnected = _userWantsConnected,
                    connectionState = session.state,
                    loginUiState = loginUi,
                    onNeedsMfa = {
                        val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                        stopViewerService()
                        backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                            clearSessionNotifications()
                        }
                        session.clearReconnectSnapshot()
                        session.clearVoiceContinuity()
                        chatTranslationController.resetSessionState()
                        chatIntelligenceController.resetSessionState()
                        parcelAudio.resetMeteredAudioOverride()
                        parcelAudio.clearReconnectMediaContinuity()
                        clearUntilRelogGroupSnoozes()
                    },
                    onPermanentFailure = {
                        val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
                        stopViewerService()
                        backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                            clearSessionNotifications()
                        }
                        session.clearReconnectSnapshot()
                        session.clearVoiceContinuity()
                        chatTranslationController.resetSessionState()
                        chatIntelligenceController.resetSessionState()
                        parcelAudio.resetMeteredAudioOverride()
                        parcelAudio.clearReconnectMediaContinuity()
                        clearUntilRelogGroupSnoozes()
                    },
                    onTimeoutCleanup = {
                        val _ = cleanupCancelledReconnectAttempt(
                            attemptLoginJob = attemptLoginJob,
                            currentLoginJob = { loginJob },
                            clearLoginJobIfSame = { target ->
                                if (loginJob === target) {
                                    loginJob = null
                                }
                            },
                            connectionState = { session.state.value },
                            cancelSessionConnection = {
                                session.cancelConnection(preserveReconnectState = true)
                            },
                            resetLoginUi = {
                                loginUi.value = LoginUi.Idle
                            },
                        )
                    },
                )
            }
        },
        onExhausted = { attempts ->
            bugReporter.recordBreadcrumb("session", "Auto-reconnect gave up after $attempts attempts")
            val drainedIds = outboundChatQueue.drainAll().map { it.clientId }
            if (session.state.value == ConnectionState.DISCONNECTED) {
                stopViewerService()
            }
            backgroundNotifications.failTrackedDirectRepliesAfter(drainedIds) {
                clearSessionNotifications()
            }
            session.clearReconnectSnapshot()
            session.clearVoiceContinuity()
            chatTranslationController.resetSessionState()
            chatIntelligenceController.resetSessionState()
            parcelAudio.resetMeteredAudioOverride()
            parcelAudio.clearReconnectMediaContinuity()
            clearUntilRelogGroupSnoozes()
        },
    )
}
