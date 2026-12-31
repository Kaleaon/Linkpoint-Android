package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaStyleNotificationHelper
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.audio.ParcelMediaDisplayMetadata
import app.linkpoint.viewer.calendar.EventReminderNotification
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.notifications.MediaControlActionReceiver
import app.linkpoint.viewer.voice.VoiceCallNotifications
import java.lang.ref.WeakReference

private class CachedServiceChannelsState(
    val appContextRef: WeakReference<Context>,
    val localeTag: String,
    val incomingRevision: Int?,
    val incomingToneUri: String?,
    val missedRevision: Int?,
    val missedToneUri: String?,
) {
    fun matches(
        appContext: Context,
        localeTag: String,
        incomingRevision: Int?,
        incomingToneUri: String?,
        missedRevision: Int?,
        missedToneUri: String?,
    ): Boolean = appContextRef.get() === appContext &&
        this.localeTag == localeTag &&
        this.incomingRevision == incomingRevision &&
        this.incomingToneUri == incomingToneUri &&
        this.missedRevision == missedRevision &&
        this.missedToneUri == missedToneUri
}

private class CachedMediaChannelState(
    val appContextRef: WeakReference<Context>,
    val localeTag: String,
) {
    fun matches(appContext: Context, localeTag: String): Boolean = appContextRef.get() === appContext && this.localeTag == localeTag
}

private class RenderedMediaNotificationState(
    val appContextRef: WeakReference<Context>,
    val mediaSessionRef: WeakReference<MediaSession>,
    val metadata: ParcelMediaDisplayMetadata,
    val isPlaying: Boolean,
    val sleepTimerRemainingText: String?,
    val localeTag: String,
) {
    fun matches(
        appContext: Context,
        mediaSession: MediaSession,
        metadata: ParcelMediaDisplayMetadata,
        isPlaying: Boolean,
        sleepTimerRemainingText: String?,
        localeTag: String,
    ): Boolean = appContextRef.get() === appContext &&
        mediaSessionRef.get() === mediaSession &&
        this.metadata == metadata &&
        this.isPlaying == isPlaying &&
        this.sleepTimerRemainingText == sleepTimerRemainingText &&
        this.localeTag == localeTag
}

@Volatile
private var cachedServiceChannels: CachedServiceChannelsState? = null

@Volatile
private var cachedMediaChannel: CachedMediaChannelState? = null

@Volatile
private var lastMediaNotificationSyncState: RenderedMediaNotificationState? = null

internal fun invalidateNotificationChannelCacheImpl() {
    cachedServiceChannels = null
    cachedMediaChannel = null
    lastMediaNotificationSyncState = null
}

internal fun clearMediaNotificationSyncCacheImpl() {
    lastMediaNotificationSyncState = null
}

internal fun ensureMediaNotificationChannelImpl(
    context: Context,
    force: Boolean = false,
) {
    val localized = LocalizedContextProvider.wrap(context)
    val appContext = context.applicationContext ?: context
    val localeTag = LocalizedContextProvider.activeLocaleTag(localized)
    if (!force && cachedMediaChannel?.matches(appContext, localeTag) == true) {
        return
    }
    val nm = localized.getSystemService(NotificationManager::class.java) ?: return
    nm.createNotificationChannel(
        NotificationChannel(
            ViewerService.MEDIA_CHANNEL,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_NOTIFICATION_CHANNEL)),
            NotificationManager.IMPORTANCE_LOW,
        ),
    )
    cachedMediaChannel = CachedMediaChannelState(
        appContextRef = WeakReference(appContext),
        localeTag = localeTag,
    )
}

internal fun formatNotificationContentTextImpl(
    statusText: String?,
    voiceActive: Boolean,
    mediaActive: Boolean,
    nowPlaying: String?,
    defaultStatusText: String = ViewerService.DEFAULT_STATUS,
    voiceActiveText: String = "Voice active",
    musicPlayingText: String = "Music playing",
    companionStatusText: String? = null,
): String {
    val statusParts = buildList {
        add(statusText?.takeIf { it.isNotBlank() } ?: defaultStatusText)
        if (voiceActive) add(voiceActiveText)
        if (mediaActive) add(nowPlaying?.takeIf { it.isNotBlank() } ?: musicPlayingText)
        companionStatusText?.takeIf { it.isNotBlank() }?.let(::add)
    }
    return statusParts.joinToString(" • ")
}

internal fun ensureNotificationChannelImpl(
    context: Context,
    force: Boolean = false,
) {
    val localized = LocalizedContextProvider.wrap(context)
    val appContext = context.applicationContext ?: context
    val localeTag = LocalizedContextProvider.activeLocaleTag(localized)
    val host = ViewerHostBridge.hostOrNull(context)
    val incomingRevision = host?.incomingVoiceCallChannelRevision?.value
    val incomingToneUri = host?.incomingVoiceCallRingtoneUri?.value
    val missedRevision = host?.missedVoiceCallChannelRevision?.value
    val missedToneUri = host?.missedVoiceCallToneUri?.value
    if (!force && cachedServiceChannels?.matches(
            appContext = appContext,
            localeTag = localeTag,
            incomingRevision = incomingRevision,
            incomingToneUri = incomingToneUri,
            missedRevision = missedRevision,
            missedToneUri = missedToneUri,
        ) == true
    ) {
        return
    }
    val nm = localized.getSystemService(NotificationManager::class.java) ?: return
    nm.createNotificationChannel(
        NotificationChannel(
            ViewerService.CHANNEL,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_CHANNEL)),
            NotificationManager.IMPORTANCE_LOW,
        ),
    )
    nm.createNotificationChannel(
        NotificationChannel(
            ViewerService.LIVE_UPDATES_CHANNEL,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_LIVE_UPDATES_CHANNEL)),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        },
    )
    ensureMediaNotificationChannelImpl(localized, force = true)
    if (host != null) {
        VoiceCallNotifications.ensureChannels(
            context = localized,
            nm = nm,
            incomingRevision = incomingRevision,
            incomingToneUri = incomingToneUri,
            missedRevision = missedRevision,
            missedToneUri = missedToneUri,
        )
    } else {
        VoiceCallNotifications.ensureChannels(localized, nm)
    }
    cachedServiceChannels = CachedServiceChannelsState(
        appContextRef = WeakReference(appContext),
        localeTag = localeTag,
        incomingRevision = incomingRevision,
        incomingToneUri = incomingToneUri,
        missedRevision = missedRevision,
        missedToneUri = missedToneUri,
    )
}

@OptIn(UnstableApi::class)
internal fun createMediaNotificationImpl(
    context: Context,
    mediaSession: MediaSession,
    metadata: ParcelMediaDisplayMetadata,
    isPlaying: Boolean,
    sleepTimerRemainingText: String? = null,
): Notification {
    val localized = LocalizedContextProvider.wrap(context)
    ensureMediaNotificationChannelImpl(localized)
    val openIntent = ViewerHostBridge.mainActivityIntent(context).apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val openPending = PendingIntent.getActivity(
        context,
        ViewerService.REQ_RETURN,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val playPauseIntent = Intent(context, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_PLAY_PAUSE)
    val playPausePending = PendingIntent.getBroadcast(
        context,
        ViewerService.REQUEST_CODE_MEDIA_PLAY_PAUSE,
        playPauseIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val stopIntent = Intent(context, MediaControlActionReceiver::class.java).setAction(ViewerService.ACTION_MEDIA_STOP)
    val stopPending = PendingIntent.getBroadcast(
        context,
        ViewerService.REQUEST_CODE_MEDIA_STOP,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val playPauseIcon = if (isPlaying) {
        android.R.drawable.ic_media_pause
    } else {
        android.R.drawable.ic_media_play
    }
    val playPauseLabel = localized.getString(
        if (isPlaying) ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_PAUSE) else ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_PLAY),
    )
    val activeSleepText = sleepTimerRemainingText?.trim()?.takeIf { it.isNotEmpty() }
    val builder = NotificationCompat.Builder(localized, ViewerService.MEDIA_CHANNEL)
        .setContentTitle(metadata.title)
        .setSmallIcon(if (isPlaying) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
        .setContentIntent(openPending)
        .setOngoing(isPlaying)
        .setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .addAction(playPauseIcon, playPauseLabel, playPausePending)
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_STOP)),
            stopPending,
        )
    if (activeSleepText != null) {
        val extendIntent = Intent(context, MediaControlActionReceiver::class.java)
            .setAction(ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND)
        val extendPending = PendingIntent.getBroadcast(
            context,
            ViewerService.REQUEST_CODE_MEDIA_SLEEP_TIMER_EXTEND,
            extendIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val _ = builder.addAction(
            android.R.drawable.ic_menu_recent_history,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_SLEEP_TIMER_EXTEND_15M)),
            extendPending,
        )
        val _ = builder.setStyle(
            MediaStyleNotificationHelper.MediaStyle(mediaSession)
                .setShowActionsInCompactView(0, 1, 2),
        )
    } else {
        val _ = builder.setStyle(
            MediaStyleNotificationHelper.MediaStyle(mediaSession)
                .setShowActionsInCompactView(0, 1),
        )
    }
    metadata.artist?.takeIf { it.isNotBlank() }?.let { val _ = builder.setContentText(it) }
    val existingSubtitle = metadata.subtitle?.trim()?.takeIf { it.isNotEmpty() }
    val resolvedSubText = when {
        activeSleepText != null && existingSubtitle != null -> localized.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_SLEEP_TIMER_SUBTEXT_WITH_DETAIL),
            existingSubtitle,
            activeSleepText,
        )

        activeSleepText != null -> localized.getString(
            ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_SLEEP_TIMER_SUBTEXT),
            activeSleepText,
        )

        else -> existingSubtitle
    }
    resolvedSubText?.let { val _ = builder.setSubText(it) }
    return builder.build()
}

internal fun buildMediaOnlyNotificationImpl(
    context: Context,
    nowPlaying: String?,
): Notification {
    val host = ViewerHostBridge.hostOrNull(context)
    val mediaState = host?.parcelAudio?.mediaNotificationState?.value
    val mediaSession = mediaState?.takeIf { it.active }?.mediaSession
    val metadata = mediaState?.metadata
    if (mediaSession != null && metadata != null) {
        val sleepText = formatSleepTimerNotificationText(host.sleepTimer.state.value)
        return createMediaNotificationImpl(
            context = context,
            mediaSession = mediaSession,
            metadata = metadata,
            isPlaying = mediaState.isPlaying,
            sleepTimerRemainingText = sleepText,
        )
    }
    val localized = LocalizedContextProvider.wrap(context)
    ensureMediaNotificationChannelImpl(localized)
    val openIntent = ViewerHostBridge.mainActivityIntent(context).apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val openPending = PendingIntent.getActivity(
        context,
        ViewerService.REQ_RETURN,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val playPauseIntent = Intent(context, MediaControlActionReceiver::class.java)
        .setAction(ViewerService.ACTION_MEDIA_PLAY_PAUSE)
    val playPausePending = PendingIntent.getBroadcast(
        context,
        ViewerService.REQUEST_CODE_MEDIA_PLAY_PAUSE,
        playPauseIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val stopIntent = Intent(context, MediaControlActionReceiver::class.java)
        .setAction(ViewerService.ACTION_MEDIA_STOP)
    val stopPending = PendingIntent.getBroadcast(
        context,
        ViewerService.REQUEST_CODE_MEDIA_STOP,
        stopIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val title = nowPlaying?.takeIf { it.isNotBlank() }
        ?: localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_MUSIC_PLAYING))
    return NotificationCompat.Builder(localized, ViewerService.MEDIA_CHANNEL)
        .setContentTitle(title)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentIntent(openPending)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .addAction(
            android.R.drawable.ic_media_pause,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_PAUSE)),
            playPausePending,
        )
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MEDIA_ACTION_STOP)),
            stopPending,
        )
        .build()
}

internal fun syncMediaNotificationImpl(
    context: Context,
    mediaSession: MediaSession?,
    metadata: ParcelMediaDisplayMetadata?,
    isPlaying: Boolean,
    masterMuted: Boolean,
    backgroundMuted: Boolean = false,
    sleepTimerRemainingText: String? = null,
) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    if (mediaSession == null || metadata == null || masterMuted || backgroundMuted || ViewerService.activeInstance?.isMediaPlaybackTimedOut() == true) {
        lastMediaNotificationSyncState = null
        val _ = runCatching { nm.cancel(ViewerService.MEDIA_NOTIFICATION_ID) }
        return
    }
    val appContext = context.applicationContext ?: context
    val normalizedSleepText = sleepTimerRemainingText?.trim()?.takeIf { it.isNotEmpty() }
    val localeTag = LocalizedContextProvider.activeLocaleTag(context)
    val previous = lastMediaNotificationSyncState
    if (previous != null && previous.matches(
            appContext = appContext,
            mediaSession = mediaSession,
            metadata = metadata,
            isPlaying = isPlaying,
            sleepTimerRemainingText = normalizedSleepText,
            localeTag = localeTag,
        )
    ) {
        return
    }
    val notification = ViewerService.createMediaNotification(
        context = context,
        mediaSession = mediaSession,
        metadata = metadata,
        isPlaying = isPlaying,
        sleepTimerRemainingText = normalizedSleepText,
    )
    val notified = runCatching { nm.notify(ViewerService.MEDIA_NOTIFICATION_ID, notification) }.isSuccess
    if (notified) {
        lastMediaNotificationSyncState = RenderedMediaNotificationState(
            appContextRef = WeakReference(appContext),
            mediaSessionRef = WeakReference(mediaSession),
            metadata = metadata,
            isPlaying = isPlaying,
            sleepTimerRemainingText = normalizedSleepText,
            localeTag = localeTag,
        )
    }
}

internal fun createSessionNotificationImpl(
    context: Context,
    statusText: String?,
    voiceActive: Boolean,
    mediaActive: Boolean,
    nowPlaying: String?,
    connectionState: ConnectionState = ConnectionState.CONNECTED,
    gridName: String? = null,
    regionName: String? = null,
    masterMuted: Boolean = false,
    spokenReadoutActive: Boolean = false,
    spokenReadoutMuted: Boolean = false,
    voiceConnecting: Boolean = false,
    voiceMuted: Boolean = false,
    voiceSpeakerOn: Boolean = false,
    voiceCallLabel: String? = null,
    hasRecordAudioPermission: Boolean = true,
    sdkInt: Int = Build.VERSION.SDK_INT,
    teleportState: TeleportLiveUpdateState? = null,
    regionRestartState: RegionRestartLiveUpdateState? = null,
    backgroundTaskState: BackgroundTaskLiveUpdateState? = null,
    eventCountdownState: EventCountdownLiveUpdateState? = null,
    nowMs: Long = System.currentTimeMillis(),
    canPostPromoted: Boolean = LiveUpdateNotificationSupport.canPostPromotedNotifications(context, sdkInt),
    teleportRallyState: TeleportRallyLiveUpdateState? = null,
    companionCount: Int = 0,
    liveSetNotificationState: LiveSetNotificationState? = null,
    privacyPolicy: NotificationPrivacyPolicy = NotificationPrivacyPolicy.UNRESTRICTED,
): Notification {
    val localized = LocalizedContextProvider.wrap(context)
    ViewerService.ensureNotificationChannel(localized)
    val companionStatusText = if (companionCount > 0) {
        ViewerHostBridge.getQuantityString(
            localized,
            ViewerHostPluralKey.SERVICE_STATUS_COMPANION_ALTS_ONLINE,
            companionCount,
            companionCount,
        )
    } else {
        null
    }
    val liveSetStatusText = formatLiveSetNotificationStatus(localized, liveSetNotificationState)
    val liveUpdateSpec = LiveUpdateNotificationSupport.resolveSpec(
        context = localized,
        sdkInt = sdkInt,
        canPostPromoted = canPostPromoted,
        voiceActive = voiceActive,
        voiceConnecting = voiceConnecting,
        voiceMuted = voiceMuted,
        hasRecordAudioPermission = hasRecordAudioPermission,
        teleportState = teleportState,
        regionRestartState = regionRestartState,
        backgroundTaskState = backgroundTaskState,
        eventCountdownState = eventCountdownState,
        nowMs = nowMs,
        teleportRallyState = teleportRallyState,
    )
    if (voiceActive) {
        val redactedVoiceCallLabel = PrivacyShieldPolicy.redactName(
            rawName = voiceCallLabel,
            hideNames = privacyPolicy.requiresPrivateVisibility,
        )
        val state = ViewerService.computeForegroundState(
            sdkInt = sdkInt,
            voiceActive = true,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceCallLabel = redactedVoiceCallLabel,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            statusText = statusText,
            hasRecordAudioPermission = hasRecordAudioPermission,
            defaultServiceTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_TITLE)),
            defaultVoiceTitle = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTIVE_CALL_DEFAULT_TITLE)),
            connectingText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_STATUS_CONNECTING)),
            connectedText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_STATUS_CONNECTED)),
            mutedText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_STATUS_MUTED)),
            listenOnlyText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_STATUS_LISTEN_ONLY)),
            muteActionLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_MUTE)),
            unmuteActionLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_UNMUTE)),
            musicPlayingText = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_STATUS_MUSIC_PLAYING)),
            voiceSpeakerOn = voiceSpeakerOn,
            speakerActionLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_SPEAKER)),
            earpieceActionLabel = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_EARPIECE)),
            companionStatusText = companionStatusText,
            performanceDeckStatusText = liveSetStatusText,
        )
        val hangUpPending = VoiceCallNotifications.actionBroadcastPendingIntent(context, VoiceCallNotifications.ACTION_HANG_UP)
        val voiceChannelId = if (liveUpdateSpec.requestPromotedOngoing) {
            ViewerService.LIVE_UPDATES_CHANNEL
        } else {
            VoiceCallNotifications.CHANNEL_ACTIVE_CALL
        }
        val builder = NotificationCompat.Builder(localized, voiceChannelId)
            .setContentTitle(state.contentTitle)
            .setContentText(state.contentText)
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .setContentIntent(VoiceCallNotifications.openVoiceUiPendingIntent(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setStyle(
                VoiceCallNotifications.buildOngoingCallStyle(
                    callerName = state.contentTitle,
                    hangUpPending = hangUpPending,
                    defaultCallerName = localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_CALL_DEFAULT_LABEL)),
                ),
            )
            .addAction(
                if (voiceMuted) android.R.drawable.ic_lock_silent_mode_off else android.R.drawable.ic_lock_silent_mode,
                state.muteActionLabel ?: localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_MUTE)),
                VoiceCallNotifications.actionBroadcastPendingIntent(context, VoiceCallNotifications.ACTION_TOGGLE_MUTE),
            )
            .addAction(
                if (voiceSpeakerOn) android.R.drawable.stat_sys_headset else android.R.drawable.stat_sys_speakerphone,
                state.speakerActionLabel ?: localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.VOICE_ACTION_SPEAKER)),
                VoiceCallNotifications.actionBroadcastPendingIntent(context, VoiceCallNotifications.ACTION_TOGGLE_SPEAKER),
            )
        PrivacyShieldPolicy.resolveNotificationVisibility(
            shouldRedact = privacyPolicy.requiresPrivateVisibility,
        )?.let { val _ = builder.setVisibility(it) }
        LiveUpdateNotificationSupport.applyLiveUpdate(builder, liveUpdateSpec)
        return builder.build()
    }
    val openIntent = ViewerHostBridge.mainActivityIntent(context).apply {
        addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val toggleMuteIntent = Intent(context, ViewerService::class.java).setAction(ViewerService.ACTION_TOGGLE_MASTER_MUTE)
    val toggleMutePi = PendingIntent.getService(
        context,
        ViewerService.REQUEST_CODE_TOGGLE_MUTE,
        toggleMuteIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val muteActionIcon = if (masterMuted) {
        android.R.drawable.ic_lock_silent_mode_off
    } else {
        android.R.drawable.ic_lock_silent_mode
    }
    val muteActionLabel = localized.getString(
        if (masterMuted) ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_UNMUTE_AUDIO) else ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_MUTE_AUDIO),
    )
    val openPending = PendingIntent.getActivity(
        context,
        ViewerService.REQ_RETURN,
        openIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val disconnectIntent = Intent(context, ViewerService::class.java).apply {
        action = ViewerService.ACTION_DISCONNECT
    }
    val disconnectPending = PendingIntent.getService(
        context,
        ViewerService.REQ_DISCONNECT,
        disconnectIntent,
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val disconnectActionLabel = localized.getString(
        ViewerHostBridge.stringRes(
            if (companionCount > 0) ViewerHostStringKey.SERVICE_ACTION_DISCONNECT_ALL else ViewerHostStringKey.SERVICE_ACTION_DISCONNECT,
        ),
    )
    val statusOverride = statusText?.takeIf {
        it.isNotBlank() && it != ViewerService.DEFAULT_STATUS && it != ViewerService.DISCONNECTING_STATUS
    }
    val connStrings = ConnectionNotificationStrings.fromContext(localized)
    val info = ConnectionNotificationInfo(
        connectionState = connectionState,
        gridName = gridName,
        regionName = regionName,
        voiceActive = false,
        mediaActive = mediaActive,
        nowPlaying = nowPlaying,
        statusOverride = statusOverride,
        masterMuted = masterMuted,
        hideLocation = privacyPolicy.hideLocation,
    )
    val contentText = when (val payload = liveUpdateSpec.payload) {
        is LiveUpdatePayload.RegionRestart -> if (privacyPolicy.hideLocation) {
            info.formatContentText(connStrings)
        } else {
            payload.state.formatContentText(localized)
        }

        is LiveUpdatePayload.Teleport -> if (privacyPolicy.hideLocation) {
            info.formatContentText(connStrings)
        } else {
            payload.state.formatContentText(localized)
        }

        is LiveUpdatePayload.TeleportRally -> if (privacyPolicy.hideLocation) {
            info.formatContentText(connStrings)
        } else {
            payload.state.formatContentText(localized)
        }

        is LiveUpdatePayload.BackgroundTask -> payload.state.formatContentText(localized)

        is LiveUpdatePayload.EventCountdown -> if (privacyPolicy.hideLocation) {
            info.formatContentText(connStrings)
        } else {
            payload.state.formatContentText(localized)
        }

        is LiveUpdatePayload.Voice, null -> {
            val base = if (privacyPolicy.hideLocation) {
                info.formatContentText(connStrings)
            } else {
                teleportState?.formatContentText(localized)
                    ?: info.formatContentText(connStrings)
            }
            val withDeck = if (!liveSetStatusText.isNullOrBlank()) {
                "$base • $liveSetStatusText"
            } else {
                base
            }
            if (companionStatusText != null) "$withDeck • $companionStatusText" else withDeck
        }
    }
    val sessionChannelId = if (liveUpdateSpec.requestPromotedOngoing) {
        ViewerService.LIVE_UPDATES_CHANNEL
    } else {
        ViewerService.CHANNEL
    }
    val builder = NotificationCompat.Builder(localized, sessionChannelId)
        .setContentTitle(info.formatTitle(connStrings))
        .setContentText(contentText)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentIntent(openPending)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
    PrivacyShieldPolicy.resolveNotificationVisibility(
        shouldRedact = privacyPolicy.requiresPrivateVisibility,
    )?.let { val _ = builder.setVisibility(it) }
    when (val payload = liveUpdateSpec.payload) {
        is LiveUpdatePayload.RegionRestart -> {
            val evacuateIntent = ViewerHostBridge.mainActivityIntent(context).apply {
                action = ViewerService.ACTION_OPEN_REGION_RESTART_EVACUATION
                putExtra(ViewerService.EXTRA_OPEN_REGION_RESTART_EVACUATION, true)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val evacuatePending = PendingIntent.getActivity(
                context,
                ViewerService.REQUEST_CODE_EVACUATE,
                evacuateIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val _ = builder
                .addAction(
                    android.R.drawable.ic_menu_directions,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_EVACUATE)),
                    evacuatePending,
                )
                .addAction(
                    android.R.drawable.ic_menu_view,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_RETURN)),
                    openPending,
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    disconnectActionLabel,
                    disconnectPending,
                )
        }

        is LiveUpdatePayload.EventCountdown -> {
            val teleportNowPending = EventReminderNotification.buildTeleportNowPendingIntent(
                context = context,
                reminder = payload.state.toScheduledReminder(nowMs),
            )
            val _ = builder
                .addAction(
                    android.R.drawable.ic_menu_directions,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.EVENT_REMINDER_ACTION_TELEPORT_NOW)),
                    teleportNowPending,
                )
                .addAction(
                    android.R.drawable.ic_menu_view,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_RETURN)),
                    openPending,
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    disconnectActionLabel,
                    disconnectPending,
                )
        }

        else -> {
            if (spokenReadoutActive) {
                val skipReadoutIntent = Intent(context, ViewerService::class.java).setAction(ViewerService.ACTION_SPOKEN_READOUT_SKIP)
                val skipReadoutPi = PendingIntent.getService(
                    context,
                    ViewerService.REQUEST_CODE_SPOKEN_READOUT_SKIP,
                    skipReadoutIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val toggleReadoutMuteIntent = Intent(context, ViewerService::class.java).setAction(ViewerService.ACTION_SPOKEN_READOUT_TOGGLE_MUTE)
                val toggleReadoutMutePi = PendingIntent.getService(
                    context,
                    ViewerService.REQUEST_CODE_SPOKEN_READOUT_TOGGLE_MUTE,
                    toggleReadoutMuteIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val readoutMuteIcon = if (spokenReadoutMuted) {
                    android.R.drawable.ic_lock_silent_mode_off
                } else {
                    android.R.drawable.ic_lock_silent_mode
                }
                val readoutMuteLabel = localized.getString(
                    if (spokenReadoutMuted) ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_UNMUTE_READOUT) else ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_MUTE_READOUT),
                )
                val _ = builder
                    .addAction(
                        android.R.drawable.ic_media_next,
                        localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_SKIP_READOUT)),
                        skipReadoutPi,
                    )
                    .addAction(readoutMuteIcon, readoutMuteLabel, toggleReadoutMutePi)
                    .addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        disconnectActionLabel,
                        disconnectPending,
                    )
            } else {
                val _ = builder
                    .addAction(muteActionIcon, muteActionLabel, toggleMutePi)
                    .addAction(
                        android.R.drawable.ic_menu_view,
                        localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SERVICE_ACTION_RETURN)),
                        openPending,
                    )
                    .addAction(
                        android.R.drawable.ic_menu_close_clear_cancel,
                        disconnectActionLabel,
                        disconnectPending,
                    )
            }
        }
    }
    LiveUpdateNotificationSupport.applyLiveUpdate(builder, liveUpdateSpec)
    return builder.build()
}
