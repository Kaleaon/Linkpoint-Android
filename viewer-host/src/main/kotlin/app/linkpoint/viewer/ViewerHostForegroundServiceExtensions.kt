package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Intent
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.host.ViewerHostBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun ViewerHost.syncVoiceAndMediaForegroundService(
    snapshot: VoiceServiceSyncSnapshot = currentVoiceServiceSyncSnapshot(),
    foregroundEligible: Boolean = appInForeground.value,
    allowBackgroundMicrophonePromotion: Boolean = false,
    startIfNotRunning: Boolean = true,
): Job? {
    var syncJob: Job? = null
    val _ = reconcileForegroundServiceOnForegroundReturn(
        connectionState = session.state.value,
        serviceRunning = ViewerService.isRunning && !ViewerService.stopPending,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectState = autoReconnectState.value,
        autoReconnectActive = isAutoReconnectActive(),
        companionState = companionSessionManager.effectiveConnectionState(),
        onStartService = if (startIfNotRunning && foregroundEligible) {
            { statusText ->
                syncForegroundService(
                    statusOverride = statusText,
                    foregroundEligible = true,
                )
            }
        } else {
            null
        },
        onSync = { statusText ->
            val voiceActive = snapshot.voiceState == VoiceSessionState.CONNECTED ||
                snapshot.voiceState == VoiceSessionState.CONNECTING ||
                snapshot.voiceContinuityActive
            val mediaActive = resolveForegroundServiceMediaActive(
                mediaActive = snapshot.mediaActive,
                mediaContinuityActive = snapshot.mediaContinuityActive,
            )
            syncJob = scope.launch(Dispatchers.Main.immediate) {
                val _ = ViewerService.syncMediaAndVoice(
                    context = app,
                    statusText = statusText,
                    voiceActive = voiceActive,
                    voiceConnecting = snapshot.voiceState == VoiceSessionState.CONNECTING,
                    voiceMuted = snapshot.microphoneMuted,
                    voiceSpeakerOn = snapshot.voiceSpeakerOn,
                    voiceCallLabel = snapshot.activeCallLabel,
                    mediaActive = mediaActive,
                    nowPlaying = snapshot.nowPlayingBanner,
                    foregroundEligible = foregroundEligible,
                    allowBackgroundMicrophonePromotion = allowBackgroundMicrophonePromotion,
                    masterMuted = snapshot.masterMuted,
                    privacyPolicy = currentNotificationPrivacyPolicy(),
                )
            }
        },
    )
    return syncJob
}

internal fun ViewerHost.onForegroundServiceTimeoutImpl(
    timedOutFgsTypes: Int,
    serviceStopped: Boolean,
) {
    bugReporter.recordBreadcrumb(
        "service",
        "Foreground service timeout: types=$timedOutFgsTypes stopped=$serviceStopped",
    )
    timedOutForegroundServiceTypes = timedOutForegroundServiceTypes or timedOutFgsTypes
    val actions = resolveForegroundServiceTimeoutActions(
        timedOutFgsTypes = timedOutFgsTypes,
        serviceStopped = serviceStopped,
    )
    if (actions.markServiceTimedOut) {
        foregroundServiceTimedOut = true
    }
    if (actions.stopVoice) {
        hangUpVoiceCall()
    }
    if (actions.stopMedia) {
        parcelAudio.stopFromMediaControls()
        val nm = app.getSystemService(NotificationManager::class.java)
        val _ = runCatching { nm?.cancel(ViewerService.MEDIA_NOTIFICATION_ID) }
    }
}

internal fun ViewerHost.clearForegroundServiceTimeoutStateImpl() {
    foregroundServiceTimedOut = false
    timedOutForegroundServiceTypes = 0
    ViewerService.clearTimedOutTypes()
}

internal fun ViewerHost.syncForegroundServiceImpl(
    statusOverride: String? = null,
    foregroundEligible: Boolean = appInForeground.value,
    autoReconnectActive: Boolean = isAutoReconnectActive(),
) {
    val st = resolveForegroundServiceConnectionState(
        connectionState = session.state.value,
        loginInProgress = loginUi.value is LoginUi.Working,
        autoReconnectState = autoReconnectState.value,
        autoReconnectActive = autoReconnectActive,
        companionState = companionSessionManager.effectiveConnectionState(),
    )
    val vs = session.voice.state.value
    val pa = parcelAudio.state.value
    val voiceActive = vs == VoiceSessionState.CONNECTED ||
        vs == VoiceSessionState.CONNECTING ||
        session.voice.voiceContinuityActive.value
    val mediaActive = resolveForegroundServiceMediaActive(
        mediaActive = pa.isAnyStreamActive,
        mediaContinuityActive = pa.mediaContinuityActive,
    )
    val gridLabel = activeGridLabel()
    val regionName = session.region.value?.name?.takeIf { it.isNotBlank() } ?: lastKnownRegionName
    val effectiveAutoReconnect = resolveEffectiveAutoReconnectState(
        primaryState = autoReconnectState.value,
        companionState = companionSessionManager.companionAutoReconnectState.value,
    )
    val resolvedStatus = statusOverride?.takeIf { it.isNotBlank() }
        ?: if (st == ConnectionState.RECONNECTING) ViewerHostBridge.formatAutoReconnectStatus(app, effectiveAutoReconnect) else null
    val resolvedNowPlaying = pa.nowPlayingBanner?.takeIf { it.isNotBlank() }
    val resolvedVoiceCallLabel = session.voice.activeCallLabel.value?.takeIf { it.isNotBlank() }
    val companionCount = companionSessionManager.activeSessionCount()
    val liveSetNotificationState = performanceDeckController.currentNotificationState()
    val privacyPolicy = currentNotificationPrivacyPolicy()
    val serviceRunning = ViewerService.isRunning && !ViewerService.stopPending
    if (serviceRunning) {
        scope.launch(Dispatchers.Main) {
            ViewerService.updateNotification(
                context = app,
                statusText = resolvedStatus,
                clearStatusText = resolvedStatus == null,
                voiceActive = voiceActive,
                mediaActive = mediaActive,
                nowPlaying = resolvedNowPlaying,
                clearNowPlaying = resolvedNowPlaying == null,
                connectionState = st,
                gridName = gridLabel,
                regionName = regionName,
                masterMuted = audioSettings.value.masterMuted,
                voiceConnecting = vs == VoiceSessionState.CONNECTING,
                voiceMuted = session.voice.microphoneMuted.value,
                voiceSpeakerOn = voiceEngine.audioRoutingState.value.isSpeakerActive,
                voiceCallLabel = resolvedVoiceCallLabel,
                clearVoiceCallLabel = resolvedVoiceCallLabel == null,
                companionCount = companionCount,
                liveSetNotificationState = liveSetNotificationState,
                clearLiveSetNotificationState = liveSetNotificationState == null,
                privacyPolicy = privacyPolicy,
            )
        }
        return
    }
    if (!shouldStartForegroundServiceInSync(serviceRunning = false, foregroundEligible = foregroundEligible)) {
        bugReporter.recordBreadcrumb(
            "service",
            "Foreground service start skipped while backgrounded (timedOut=$foregroundServiceTimedOut)",
        )
        return
    }
    val intent = Intent(app, ViewerService::class.java)
        .putExtra(ViewerService.EXTRA_ACTIVE_SESSION, true)
        .putExtra(ViewerService.EXTRA_STATE, st.name)
        .putExtra(ViewerService.EXTRA_GRID_NAME, gridLabel)
        .putExtra(ViewerService.EXTRA_REGION_NAME, regionName)
        .putExtra(ViewerService.EXTRA_VOICE_ACTIVE, voiceActive)
        .putExtra(ViewerService.EXTRA_VOICE_CONNECTING, vs == VoiceSessionState.CONNECTING)
        .putExtra(ViewerService.EXTRA_VOICE_MUTED, session.voice.microphoneMuted.value)
        .putExtra(ViewerService.EXTRA_VOICE_SPEAKER_ON, voiceEngine.audioRoutingState.value.isSpeakerActive)
        .putExtra(ViewerService.EXTRA_VOICE_CALL_LABEL, session.voice.activeCallLabel.value)
        .putExtra(ViewerService.EXTRA_MEDIA_ACTIVE, mediaActive)
        .putExtra(ViewerService.EXTRA_NOW_PLAYING, pa.nowPlayingBanner)
        .putExtra(ViewerService.EXTRA_FOREGROUND_ELIGIBLE, foregroundEligible)
        .putExtra(ViewerService.EXTRA_MASTER_MUTED, audioSettings.value.masterMuted)
        .putExtra(ViewerService.EXTRA_COMPANION_COUNT, companionCount)
        .putExtra(ViewerService.EXTRA_HIDE_NAMES, privacyPolicy.hideNames)
        .putExtra(ViewerService.EXTRA_HIDE_LOCATION, privacyPolicy.hideLocation)
        .apply {
            putLiveSetNotificationExtras(liveSetNotificationState)
            if (resolvedStatus != null) {
                putExtra(ViewerService.EXTRA_STATUS, resolvedStatus)
            }
        }
    scope.launch(Dispatchers.Main.immediate) {
        runCatching { app.startForegroundService(intent) }
            .onFailure { t ->
                bugReporter.recordBreadcrumb("service", "Foreground service sync skipped: ${t.message ?: t::class.simpleName}")
            }
    }
}

internal fun ViewerHost.stopSessionForegroundService(
    primaryConnectionState: ConnectionState = session.state.value,
    primaryLoginInProgress: Boolean = loginUi.value is LoginUi.Working,
    primaryAutoReconnectActive: Boolean = isAutoReconnectActive(),
    hasActiveCompanionSessions: Boolean = companionSessionManager.hasActiveCompanionSessions(),
    hasCompanionAutoReconnect: Boolean = companionSessionManager.hasActiveAutoReconnect(),
) {
    if (shouldRetainSessionForegroundService(primaryConnectionState, primaryLoginInProgress, primaryAutoReconnectActive, hasActiveCompanionSessions, hasCompanionAutoReconnect)) {
        syncForegroundService()
        syncPowerWifiLock(state = primaryConnectionState, loginInProgress = primaryLoginInProgress, autoReconnectActive = primaryAutoReconnectActive)
        syncBackgroundKeepalive()
        return
    }
    stopViewerService()
}

internal fun ViewerHost.stopViewerService() {
    clearForegroundServiceTimeoutState()
    backgroundKeepaliveScheduler.cancel()
    connectivityObserver?.stop()
    powerAndWifiLocks.releaseAll()
    ViewerService.markStopPending()
    val _ = runCatching { app.stopService(Intent(app, ViewerService::class.java)) }
}
