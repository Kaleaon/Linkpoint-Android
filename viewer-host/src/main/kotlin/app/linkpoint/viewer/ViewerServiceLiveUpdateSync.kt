package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.calendar.ScheduledEventReminder
import app.linkpoint.viewer.host.ViewerHostBridge

internal fun updateNotificationImpl(
    context: Context,
    statusText: String? = null,
    voiceActive: Boolean? = null,
    mediaActive: Boolean? = null,
    nowPlaying: String? = null,
    connectionState: ConnectionState? = null,
    gridName: String? = null,
    regionName: String? = null,
    masterMuted: Boolean? = null,
    voiceConnecting: Boolean? = null,
    voiceMuted: Boolean? = null,
    voiceSpeakerOn: Boolean? = null,
    voiceCallLabel: String? = null,
    clearStatusText: Boolean = false,
    clearNowPlaying: Boolean = false,
    clearVoiceCallLabel: Boolean = false,
    companionCount: Int? = null,
    liveSetNotificationState: LiveSetNotificationState? = null,
    clearLiveSetNotificationState: Boolean = false,
    privacyPolicy: NotificationPrivacyPolicy? = null,
    foregroundEligible: Boolean = true,
): Boolean {
    if (!ViewerService.isRunning) return false
    val instance = ViewerService.activeInstance
    val resolvedStatus = when {
        clearStatusText -> ViewerService.DEFAULT_STATUS
        statusText != null -> statusText.takeIf { it.isNotBlank() } ?: ViewerService.DEFAULT_STATUS
        else -> instance?.lastStatusText ?: ViewerService.DEFAULT_STATUS
    }
    val resolvedVoice = voiceActive ?: instance?.lastVoiceActive ?: false
    val resolvedVoiceConnecting = voiceConnecting ?: instance?.lastVoiceConnecting ?: false
    val resolvedVoiceMuted = voiceMuted ?: instance?.lastVoiceMuted ?: false
    val resolvedVoiceSpeakerOn = voiceSpeakerOn ?: instance?.lastVoiceSpeakerOn ?: false
    val resolvedVoiceCallLabel = when {
        clearVoiceCallLabel -> null
        voiceCallLabel != null -> voiceCallLabel.takeIf { it.isNotBlank() }
        else -> instance?.lastVoiceCallLabel
    }
    val resolvedMedia = mediaActive ?: instance?.lastMediaActive ?: false
    val resolvedNowPlaying = when {
        clearNowPlaying -> null
        nowPlaying != null -> nowPlaying.takeIf { it.isNotBlank() }
        else -> instance?.lastNowPlaying
    }
    val resolvedState = connectionState ?: instance?.lastConnectionState ?: ConnectionState.CONNECTED
    val resolvedGrid = gridName?.takeIf { it.isNotBlank() } ?: instance?.lastGridName
    val resolvedRegion = regionName?.takeIf { it.isNotBlank() } ?: instance?.lastRegionName
    val resolvedMasterMuted = masterMuted ?: instance?.lastMasterMuted ?: false
    val resolvedCompanionCount = (companionCount ?: instance?.lastCompanionCount ?: 0).coerceAtLeast(0)
    val resolvedLiveSetNotificationState = when {
        clearLiveSetNotificationState -> null
        liveSetNotificationState != null -> liveSetNotificationState.takeIf { it.active }
        else -> instance?.lastLiveSetNotificationState
    }
    val resolvedPrivacyPolicy = privacyPolicy
        ?: instance?.resolveEffectivePrivacyPolicy()
        ?: ViewerHostBridge.hostOrNull(context.applicationContext)?.currentNotificationPrivacyPolicy()
        ?: NotificationPrivacyPolicy.UNRESTRICTED

    if (instance != null) {
        val micBlocked = instance.isMicrophoneTimedOut()
        val mediaBlocked = instance.isMediaPlaybackTimedOut()
        val effectiveVoice = if (micBlocked) false else resolvedVoice
        val effectiveVoiceConnecting = if (micBlocked) false else resolvedVoiceConnecting
        val effectiveVoiceCallLabel = if (micBlocked) null else resolvedVoiceCallLabel
        val effectiveMedia = if (mediaBlocked) false else resolvedMedia
        val effectiveNowPlaying = if (mediaBlocked) null else resolvedNowPlaying

        instance.lastConnectionState = resolvedState
        instance.lastGridName = resolvedGrid
        instance.lastRegionName = resolvedRegion
        if (resolvedState == ConnectionState.DISCONNECTED || resolvedState == ConnectionState.LOGGING_OUT) {
            instance.clearCachedLiveUpdateStates()
        } else {
            val activeRestart = instance.lastRegionRestartState
            if (activeRestart != null &&
                !resolvedRegion.isNullOrBlank() &&
                activeRestart.regionName.isNotBlank() &&
                !activeRestart.regionName.equals(resolvedRegion, ignoreCase = true)
            ) {
                instance.lastRegionRestartState = null
                instance.scheduleRegionRestartExpiry(null)
            }
        }
        instance.lastStatusText = resolvedStatus
        instance.lastVoiceActive = effectiveVoice
        instance.lastVoiceConnecting = effectiveVoiceConnecting
        instance.syncMicrophoneForegroundServiceState()
        instance.lastVoiceMuted = resolvedVoiceMuted
        instance.lastVoiceSpeakerOn = resolvedVoiceSpeakerOn
        instance.lastVoiceCallLabel = effectiveVoiceCallLabel
        instance.lastMediaActive = effectiveMedia
        instance.lastNowPlaying = effectiveNowPlaying
        instance.lastMasterMuted = resolvedMasterMuted
        val previousCompanionCount = instance.lastCompanionCount
        instance.lastCompanionCount = resolvedCompanionCount
        if (resolvedCompanionCount > previousCompanionCount ||
            (resolvedState != ConnectionState.DISCONNECTED && resolvedState != ConnectionState.LOGGING_OUT)
        ) {
            instance.cancelDisconnectFallback()
        }
        instance.lastLiveSetNotificationState = resolvedLiveSetNotificationState
        if (privacyPolicy != null) {
            instance.lastPrivacyPolicy = privacyPolicy
        }
        val wasMediaOnly = instance.mediaOnlyMode
        val sessionActive = instance.isSessionActive()
        if (!sessionActive && effectiveMedia) {
            instance.lastVoiceActive = false
            instance.lastVoiceConnecting = false
            instance.lastVoiceCallLabel = null
            instance.syncMicrophoneForegroundServiceState()
            if (!wasMediaOnly || instance.currentFgsType != ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) {
                val mediaNotification = instance.buildMediaOnlyNotification(
                    context = instance,
                    nowPlaying = effectiveNowPlaying,
                )
                val promoted = instance.applyMediaOnlyForegroundNotification(mediaNotification)
                if (promoted) {
                    instance.cancelDisconnectFallback()
                    instance.mediaOnlyMode = true
                    instance.cancelSessionNotification()
                } else {
                    instance.logWarning("Media-only promotion failed during disconnect; stopping service cleanly")
                    instance.cancelDisconnectFallback()
                    instance.lastMediaActive = false
                    instance.lastNowPlaying = null
                    instance.mediaOnlyMode = false
                    instance.invokeMediaStop()
                    instance.cancelSessionNotification()
                    instance.publishOfflinePresence()
                    instance.releaseLocks()
                    instance.stopColdOrRunningService(startId = null, ensureForegroundIfCold = false)
                    return true
                }
            } else {
                instance.cancelDisconnectFallback()
                instance.mediaOnlyMode = true
            }
            instance.syncWifiLock()
            instance.publishCurrentPresenceSnapshot()
            return true
        }
        if (sessionActive && wasMediaOnly) {
            if (instance.incomingCallRinging) {
                instance.mediaOnlyMode = false
                instance.syncWifiLock()
                instance.publishCurrentPresenceSnapshot(forceImmediate = true)
                return true
            }
            val notification = instance.buildNotification(
                context = instance,
                statusText = resolvedStatus,
                voiceActive = effectiveVoice,
                mediaActive = effectiveMedia,
                nowPlaying = effectiveNowPlaying,
            )
            val sdkInt = instance.currentSdkInt()
            val baseType = ViewerService.computeBaseForegroundServiceType(sdkInt)
            val desiredType = ViewerService.computeForegroundServiceType(
                sdkInt = sdkInt,
                voiceActive = effectiveVoice,
                hasMicPerm = instance.hasRecordAudioPermission(),
                mediaActive = effectiveMedia,
                foregroundEligible = foregroundEligible,
            ) and instance.timedOutFgsTypes.inv()
            val promoted = instance.applyForegroundNotification(
                notification = notification,
                requestedFgsType = desiredType,
                baseFgsType = baseType,
            )
            if (promoted) {
                instance.mediaOnlyMode = false
                if (effectiveMedia) {
                    instance.repostMediaNotificationAfterSessionPromotion()
                }
            }
            instance.syncWifiLock()
            instance.publishCurrentPresenceSnapshot(forceImmediate = true)
            return true
        }
        if (!sessionActive && wasMediaOnly) {
            instance.syncWifiLock()
            instance.cancelSessionNotification()
            instance.publishCurrentPresenceSnapshot()
            return true
        }
        instance.syncWifiLock()
        if (instance.incomingCallRinging) {
            instance.publishCurrentPresenceSnapshot()
            return true
        }
        val notification = instance.buildNotification(
            context = instance,
            statusText = resolvedStatus,
            voiceActive = effectiveVoice,
            mediaActive = effectiveMedia,
            nowPlaying = effectiveNowPlaying,
        )
        instance.postNotificationInPlace(notification)
        instance.publishCurrentPresenceSnapshot()
        return true
    }

    val notification = ViewerService.createSessionNotification(
        context = context,
        statusText = resolvedStatus,
        voiceActive = resolvedVoice,
        mediaActive = resolvedMedia,
        nowPlaying = resolvedNowPlaying,
        connectionState = resolvedState,
        gridName = resolvedGrid,
        regionName = resolvedRegion,
        masterMuted = resolvedMasterMuted,
        voiceConnecting = resolvedVoiceConnecting,
        voiceMuted = resolvedVoiceMuted,
        voiceSpeakerOn = resolvedVoiceSpeakerOn,
        voiceCallLabel = resolvedVoiceCallLabel,
        companionCount = resolvedCompanionCount,
        liveSetNotificationState = resolvedLiveSetNotificationState,
        privacyPolicy = resolvedPrivacyPolicy,
    )
    val nm = context.getSystemService(NotificationManager::class.java)
    val _ = runCatching { nm?.notify(ViewerService.NOTIFICATION_ID, notification) }
    return true
}

private fun syncSessionNotificationImpl(
    context: Context,
    updateInstance: ViewerService.(nowMs: Long) -> Boolean,
    buildFallbackNotification: (nowMs: Long) -> Notification,
): Boolean {
    if (!ViewerService.isRunning) return false
    val instance = ViewerService.activeInstance
    val nowMs = instance?.currentTimeMillis() ?: System.currentTimeMillis()
    if (instance != null) {
        if (!instance.updateInstance(nowMs)) return true
        if (instance.incomingCallRinging || instance.mediaOnlyMode) return true
        val notification = instance.buildNotification(
            context = instance,
            statusText = instance.lastStatusText,
            voiceActive = instance.lastVoiceActive,
            mediaActive = instance.lastMediaActive,
            nowPlaying = instance.lastNowPlaying,
        )
        instance.postNotificationInPlace(notification)
        return true
    }
    val notification = buildFallbackNotification(nowMs)
    val nm = context.getSystemService(NotificationManager::class.java)
    val _ = runCatching { nm?.notify(ViewerService.NOTIFICATION_ID, notification) }
    return true
}

internal fun syncSpokenReadoutImpl(
    context: Context,
    active: Boolean,
    muted: Boolean,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { _ ->
        if (lastSpokenReadoutActive == active && lastSpokenReadoutMuted == muted) {
            false
        } else {
            lastSpokenReadoutActive = active
            lastSpokenReadoutMuted = muted
            true
        }
    },
    buildFallbackNotification = { _ ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            spokenReadoutActive = active,
            spokenReadoutMuted = muted,
        )
    },
)

internal fun syncTeleportStateImpl(
    context: Context,
    teleportSession: TeleportSessionState?,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { _ ->
        val resolvedTeleport = TeleportLiveUpdateState.fromSessionState(teleportSession)
        if (lastTeleportState == resolvedTeleport) {
            false
        } else {
            lastTeleportState = resolvedTeleport
            true
        }
    },
    buildFallbackNotification = { _ ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            teleportState = TeleportLiveUpdateState.fromSessionState(teleportSession),
        )
    },
)

internal fun syncRegionRestartStateImpl(
    context: Context,
    restartState: RegionRestartState?,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { nowMs ->
        val resolvedRestart = RegionRestartLiveUpdateState.fromSessionState(restartState, nowMs)
        if (lastRegionRestartState == resolvedRestart) {
            false
        } else {
            lastRegionRestartState = resolvedRestart
            scheduleRegionRestartExpiry(resolvedRestart)
            true
        }
    },
    buildFallbackNotification = { nowMs ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            regionRestartState = RegionRestartLiveUpdateState.fromSessionState(restartState, nowMs),
            nowMs = nowMs,
        )
    },
)

internal fun syncTeleportRallyStateImpl(
    context: Context,
    rallyState: TeleportRallyLiveUpdateState?,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { _ ->
        if (lastTeleportRallyState == rallyState) {
            false
        } else {
            lastTeleportRallyState = rallyState
            true
        }
    },
    buildFallbackNotification = { _ ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            teleportRallyState = rallyState,
        )
    },
)

internal fun syncBackgroundTaskProgressImpl(
    context: Context,
    taskState: BackgroundTaskLiveUpdateState?,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { _ ->
        if (lastBackgroundTaskState == taskState) {
            false
        } else {
            lastBackgroundTaskState = taskState
            true
        }
    },
    buildFallbackNotification = { _ ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            backgroundTaskState = taskState,
        )
    },
)

internal fun syncEventReminderCountdownImpl(
    context: Context,
    reminder: ScheduledEventReminder?,
): Boolean = syncSessionNotificationImpl(
    context = context,
    updateInstance = { nowMs ->
        val resolvedEvent = EventCountdownLiveUpdateState.fromReminder(reminder, nowMs)
        if (lastEventCountdownState == resolvedEvent) {
            false
        } else {
            lastEventCountdownState = resolvedEvent
            scheduleEventCountdownExpiry(resolvedEvent)
            true
        }
    },
    buildFallbackNotification = { nowMs ->
        ViewerService.createSessionNotification(
            context = context,
            statusText = ViewerService.DEFAULT_STATUS,
            voiceActive = false,
            mediaActive = false,
            nowPlaying = null,
            eventCountdownState = EventCountdownLiveUpdateState.fromReminder(reminder, nowMs),
            nowMs = nowMs,
        )
    },
)

internal fun syncMediaAndVoiceImpl(
    context: Context,
    statusText: String? = null,
    voiceActive: Boolean,
    mediaActive: Boolean,
    nowPlaying: String?,
    foregroundEligible: Boolean,
    allowBackgroundMicrophonePromotion: Boolean = false,
    allowBackgroundMediaPromotion: Boolean = false,
    clearIncomingCallRinging: Boolean = false,
    masterMuted: Boolean? = null,
    voiceConnecting: Boolean = false,
    voiceMuted: Boolean = false,
    voiceSpeakerOn: Boolean = false,
    voiceCallLabel: String? = null,
    privacyPolicy: NotificationPrivacyPolicy? = null,
): Boolean {
    if (!ViewerService.isRunning) return false
    val instance = ViewerService.activeInstance
    val resolvedStatus = statusText?.takeIf { it.isNotBlank() }
        ?: instance?.lastStatusText
        ?: ViewerService.DEFAULT_STATUS
    val resolvedNowPlaying = nowPlaying?.takeIf { it.isNotBlank() }

    if (instance != null) {
        instance.updateVoiceAndMediaInInstance(
            statusText = resolvedStatus,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = resolvedNowPlaying,
            foregroundEligible = foregroundEligible,
            allowBackgroundMicrophonePromotion = allowBackgroundMicrophonePromotion,
            allowBackgroundMediaPromotion = allowBackgroundMediaPromotion,
            clearIncomingCallRinging = clearIncomingCallRinging,
            masterMuted = masterMuted,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceSpeakerOn = voiceSpeakerOn,
            voiceCallLabel = voiceCallLabel,
            privacyPolicy = privacyPolicy,
        )
        return true
    }

    return ViewerService.updateNotification(
        context = context,
        statusText = resolvedStatus,
        voiceActive = voiceActive,
        mediaActive = mediaActive,
        nowPlaying = resolvedNowPlaying,
        clearNowPlaying = resolvedNowPlaying == null,
        masterMuted = masterMuted,
        voiceConnecting = voiceConnecting,
        voiceMuted = voiceMuted,
        voiceSpeakerOn = voiceSpeakerOn,
        voiceCallLabel = voiceCallLabel,
        clearVoiceCallLabel = voiceCallLabel.isNullOrBlank(),
        privacyPolicy = privacyPolicy,
        foregroundEligible = foregroundEligible,
    )
}

internal fun showIncomingCallNotificationImpl(notification: Notification): Boolean {
    if (!ViewerService.isRunning) return false
    val instance = ViewerService.activeInstance ?: return false
    return instance.showIncomingCallInInstance(notification)
}

internal fun dismissIncomingCallNotificationImpl(): Boolean {
    val instance = ViewerService.activeInstance ?: return false
    return instance.dismissIncomingCallInInstance()
}

internal fun publishPresenceSnapshotImpl(
    context: Context,
    connectionState: ConnectionState,
    regionName: String?,
    onlineFriendsCount: Int,
    unreadImCount: Int,
    voiceActive: Boolean,
    voiceMuted: Boolean,
    presenceStatus: PresenceStatus,
    forceImmediate: Boolean = false,
    privacyPolicy: NotificationPrivacyPolicy? = null,
): Boolean {
    val connected = ViewerService.isRunning && connectionState == ConnectionState.CONNECTED
    val instance = ViewerService.activeInstance
    val effectiveVoice = if (instance?.isMicrophoneTimedOut() == true) false else voiceActive
    val effectivePrivacyPolicy = privacyPolicy
        ?: instance?.resolveEffectivePrivacyPolicy()
        ?: ViewerHostBridge.hostOrNull(context.applicationContext)?.currentNotificationPrivacyPolicy()
        ?: NotificationPrivacyPolicy.UNRESTRICTED
    if (instance != null) {
        instance.lastConnectionState = resolveActionToggleMuteConnectionState(
            hostEffectiveState = instance.resolveHostEffectiveConnectionState() ?: connectionState,
            currentState = instance.lastConnectionState,
        )
        instance.lastRegionName = regionName?.takeIf { it.isNotBlank() }
        instance.lastOnlineFriendsCount = onlineFriendsCount.coerceAtLeast(0)
        instance.lastUnreadImCount = unreadImCount.coerceAtLeast(0)
        instance.lastVoiceActive = effectiveVoice
        instance.lastVoiceMuted = voiceMuted
        instance.lastPresenceStatus = presenceStatus
        if (privacyPolicy != null) {
            instance.lastPrivacyPolicy = privacyPolicy
        }
        instance.syncMicrophoneForegroundServiceState()
    }
    val effectiveRegionName = PrivacyShieldPolicy.redactLocation(
        rawLocation = regionName,
        hideLocation = effectivePrivacyPolicy.hideLocation,
    )
    val snapshot = if (connected) {
        SessionPresenceSnapshot(
            connected = true,
            regionName = effectiveRegionName,
            onlineFriendsCount = onlineFriendsCount,
            unreadImCount = unreadImCount,
            voiceActive = effectiveVoice,
            voiceMuted = voiceMuted,
            presenceStatus = presenceStatus,
        )
    } else {
        SessionPresenceSnapshot.OFFLINE
    }
    return SessionPresenceStore.publish(context, snapshot, forceImmediate = forceImmediate)
}
