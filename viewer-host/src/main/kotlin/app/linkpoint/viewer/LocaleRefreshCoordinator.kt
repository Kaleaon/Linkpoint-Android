package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.appUpdatesChannelRevision
import app.linkpoint.viewer.data.appUpdatesToneUri
import app.linkpoint.viewer.data.incomingVoiceCallChannelRevision
import app.linkpoint.viewer.data.incomingVoiceCallRingtoneUri
import app.linkpoint.viewer.data.missedVoiceCallChannelRevision
import app.linkpoint.viewer.data.missedVoiceCallToneUri
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.tiles.requestQuickSettingsTilesRefresh
import app.linkpoint.viewer.update.UpdateNotifications
import app.linkpoint.viewer.voice.VoiceCallNotifications
import app.linkpoint.viewer.wear.WearPresencePublisher

/**
 * Coordinates refreshing all Android system surfaces outside the main Compose window whenever
 * the in-app language changes or the system configuration locale updates.
 */
object LocaleRefreshCoordinator {
    @Volatile
    var refreshObserverForTest: ((Context) -> Unit)? = null

    /**
     * Re-registers notification channels for [BackgroundNotificationManager],
     * [VoiceCallNotifications], [UpdateNotifications], [ViewerService], [LocalGridService], and
     * [McpBridgeService], refreshes any active foreground, update-ready, and parcel audio media
     * notifications, restarts active on-device voice live caption sessions with the updated app
     * locale, pushes an update to [PresenceGlanceWidget], requests a refresh for Quick Settings
     * tiles, and re-publishes dynamic launcher shortcuts.
     */
    fun refresh(context: Context) {
        refreshObserverForTest?.invoke(context)
        val appContext = context.applicationContext ?: context
        val activeHost = ViewerHostBridge.hostOrNull(appContext)
        refreshInternal(
            refreshBackgroundNotifications = {
                val manager = activeHost?.backgroundNotifications
                if (manager != null) {
                    manager.ensureChannelsRegistered(context)
                } else {
                    val prefs = Prefs(appContext)
                    AndroidBackgroundNotificationPoster(
                        context = context,
                        channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
                        onChannelRevisionUpdated = { channel, nextRevision ->
                            prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
                        },
                    ).ensureChannelsRegistered()
                }
            },
            refreshVoiceCallNotifications = {
                val nm = context.getSystemService(NotificationManager::class.java)
                if (nm != null) {
                    val host = activeHost
                    if (host != null) {
                        VoiceCallNotifications.ensureChannels(
                            context = context,
                            nm = nm,
                            incomingRevision = host.incomingVoiceCallChannelRevision.value,
                            incomingToneUri = host.incomingVoiceCallRingtoneUri.value,
                            missedRevision = host.missedVoiceCallChannelRevision.value,
                            missedToneUri = host.missedVoiceCallToneUri.value,
                        )
                    } else {
                        VoiceCallNotifications.ensureChannels(context, nm)
                    }
                }
                VoiceCallNotifications.refreshActiveNotifications(context)
            },
            refreshMcpApprovalNotifications = {
                val host = activeHost
                host?.mcpApprovalNotifications?.refreshActiveNotification(context)
            },
            refreshUpdateNotifications = {
                val host = activeHost
                if (host != null) {
                    UpdateNotifications.ensureChannel(
                        context = context,
                        revision = host.appUpdatesChannelRevision.value,
                        toneUri = host.appUpdatesToneUri.value,
                    )
                } else {
                    UpdateNotifications.ensureChannel(context)
                }
                UpdateNotifications.refreshActiveNotification(context)
            },
            refreshViewerService = {
                ViewerService.ensureNotificationChannel(context)
                ViewerService.refreshActiveNotification(context)
            },
            refreshParcelAudioMedia = {
                val host = activeHost
                host?.refreshParcelAudioLocale(context)
            },
            refreshVoiceLiveCaptions = {
                val host = activeHost
                host?.refreshVoiceLiveCaptionsLocale(context)
            },
            refreshChatTranslationTarget = {
                val host = activeHost
                host?.refreshChatTranslationTargetLocale(context)
            },
            refreshSpokenReadout = {
                val host = activeHost
                host?.refreshSpokenReadoutLocale(context)
            },
            refreshVoiceTelecom = {
                val host = activeHost
                host?.refreshVoiceTelecomLocale(context)
            },
            refreshRentReminders = {
                val host = activeHost
                host?.refreshRentRemindersLocale(context)
            },
            refreshLocalGridService = {
                LocalGridService.ensureNotificationChannel(context)
                LocalGridService.refreshActiveNotification(context)
            },
            refreshMcpBridgeService = {
                McpBridgeService.ensureNotificationChannel(context)
                McpBridgeService.refreshActiveNotification(context)
            },
            refreshPresenceWidget = {
                ViewerHostBridge.pushPresenceWidgetUpdate(context)
            },
            refreshQuickSettingsTiles = {
                requestQuickSettingsTilesRefresh(context)
            },
            refreshLauncherShortcuts = {
                val host = activeHost
                if (host != null) {
                    LauncherShortcutPublisher.publish(
                        context = context,
                        savedAccounts = host.savedAccounts.value,
                        favoriteLandmarks = host.session.favoriteLandmarks.value,
                    )
                }
            },
            refreshPresenceConfig = {
                val host = activeHost
                host?.refreshPresenceConfigForLocale(context)
            },
            refreshWearLocale = {
                val _ = WearPresencePublisher.publishLocaleUpdate(appContext)
            },
        )
    }

    fun refreshInternal(
        refreshBackgroundNotifications: () -> Unit,
        refreshVoiceCallNotifications: () -> Unit = {},
        refreshMcpApprovalNotifications: () -> Unit = {},
        refreshUpdateNotifications: () -> Unit = {},
        refreshViewerService: () -> Unit,
        refreshParcelAudioMedia: () -> Unit = {},
        refreshVoiceLiveCaptions: () -> Unit = {},
        refreshChatTranslationTarget: () -> Unit = {},
        refreshSpokenReadout: () -> Unit = {},
        refreshVoiceTelecom: () -> Unit = {},
        refreshRentReminders: () -> Unit = {},
        refreshLocalGridService: () -> Unit,
        refreshMcpBridgeService: () -> Unit,
        refreshPresenceWidget: () -> Unit,
        refreshQuickSettingsTiles: () -> Unit,
        refreshLauncherShortcuts: () -> Unit = {},
        refreshPresenceConfig: () -> Unit = {},
        refreshWearLocale: () -> Unit = {},
    ) {
        val _ = runCatching { refreshBackgroundNotifications() }
        val _ = runCatching { refreshVoiceCallNotifications() }
        val _ = runCatching { refreshMcpApprovalNotifications() }
        val _ = runCatching { refreshUpdateNotifications() }
        val _ = runCatching { refreshViewerService() }
        val _ = runCatching { refreshParcelAudioMedia() }
        val _ = runCatching { refreshVoiceLiveCaptions() }
        val _ = runCatching { refreshChatTranslationTarget() }
        val _ = runCatching { refreshSpokenReadout() }
        val _ = runCatching { refreshVoiceTelecom() }
        val _ = runCatching { refreshRentReminders() }
        val _ = runCatching { refreshLocalGridService() }
        val _ = runCatching { refreshMcpBridgeService() }
        val _ = runCatching { refreshPresenceWidget() }
        val _ = runCatching { refreshQuickSettingsTiles() }
        val _ = runCatching { refreshLauncherShortcuts() }
        val _ = runCatching { refreshPresenceConfig() }
        val _ = runCatching { refreshWearLocale() }
    }
}
