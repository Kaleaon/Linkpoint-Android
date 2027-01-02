package app.linkpoint.viewer

import android.app.NotificationManager
import android.content.Context
import app.linkpoint.viewer.audio.ParcelAudioMediaLibraryService
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.EventReminderScheduler
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.RentLeaseStore
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStore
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
import java.io.File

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
     * notifications and [ParcelAudioMediaLibraryService] Android Auto browse labels/briefings,
     * restarts active on-device voice live caption sessions with the updated app
     * locale, pushes an update to [PresenceGlanceWidget], requests a refresh for Quick Settings
     * tiles, and refreshes dynamic and pinned launcher shortcuts.
     */
    fun refresh(context: Context) {
        val localizedContext = LocalizedContextProvider.wrap(context)
        refreshObserverForTest?.invoke(localizedContext)
        val appContext = localizedContext.applicationContext ?: localizedContext
        val activeHost = ViewerHostBridge.hostOrNull(appContext)
        refreshInternal(
            refreshBackgroundNotifications = {
                val manager = activeHost?.backgroundNotifications
                if (manager != null) {
                    manager.ensureChannelsRegistered(localizedContext)
                } else {
                    val prefs = Prefs(appContext)
                    AndroidBackgroundNotificationPoster(
                        context = localizedContext,
                        channelConfigProvider = backgroundNotificationChannelConfigProvider(prefs),
                        onChannelRevisionUpdated = { channel, nextRevision ->
                            prefs.setNotificationChannelRevision(channel.channelId, nextRevision)
                        },
                    ).ensureChannelsRegistered()
                }
            },
            refreshVoiceCallNotifications = {
                val nm = localizedContext.getSystemService(NotificationManager::class.java)
                if (nm != null) {
                    val host = activeHost
                    if (host != null) {
                        VoiceCallNotifications.ensureChannels(
                            context = localizedContext,
                            nm = nm,
                            incomingRevision = host.incomingVoiceCallChannelRevision.value,
                            incomingToneUri = host.incomingVoiceCallRingtoneUri.value,
                            missedRevision = host.missedVoiceCallChannelRevision.value,
                            missedToneUri = host.missedVoiceCallToneUri.value,
                        )
                    } else {
                        VoiceCallNotifications.ensureChannels(localizedContext, nm)
                    }
                }
                VoiceCallNotifications.refreshActiveNotifications(localizedContext)
            },
            refreshMcpApprovalNotifications = {
                val host = activeHost
                host?.mcpApprovalNotifications?.refreshActiveNotification(localizedContext)
            },
            refreshUpdateNotifications = {
                val host = activeHost
                if (host != null) {
                    UpdateNotifications.ensureChannel(
                        context = localizedContext,
                        revision = host.appUpdatesChannelRevision.value,
                        toneUri = host.appUpdatesToneUri.value,
                    )
                } else {
                    UpdateNotifications.ensureChannel(localizedContext)
                }
                UpdateNotifications.refreshActiveNotification(localizedContext)
            },
            refreshViewerService = {
                ViewerService.invalidateNotificationChannelCache()
                ViewerService.ensureNotificationChannel(localizedContext)
                ViewerService.refreshActiveNotification(localizedContext)
            },
            refreshParcelAudioMedia = {
                val host = activeHost
                val _ = runCatching { host?.refreshParcelAudioLocale(localizedContext) }
                ParcelAudioMediaLibraryService.refreshActiveLocale(localizedContext)
            },
            refreshVoiceLiveCaptions = {
                val host = activeHost
                host?.refreshVoiceLiveCaptionsLocale(localizedContext)
            },
            refreshChatTranslationTarget = {
                val host = activeHost
                host?.refreshChatTranslationTargetLocale(localizedContext)
            },
            refreshSpokenReadout = {
                val host = activeHost
                host?.refreshSpokenReadoutLocale(localizedContext)
            },
            refreshVoiceTelecom = {
                val host = activeHost
                host?.refreshVoiceTelecomLocale(localizedContext)
            },
            refreshRentReminders = {
                val host = activeHost
                if (host != null) {
                    host.refreshRentRemindersLocale(localizedContext)
                } else {
                    refreshPersistedRentRemindersLocale(
                        context = localizedContext,
                        appContext = appContext,
                    )
                }
            },
            refreshLocalGridService = {
                LocalGridService.ensureNotificationChannel(localizedContext)
                LocalGridService.refreshActiveNotification(localizedContext)
            },
            refreshMcpBridgeService = {
                McpBridgeService.ensureNotificationChannel(localizedContext)
                McpBridgeService.refreshActiveNotification(localizedContext)
            },
            refreshPresenceWidget = {
                ViewerHostBridge.pushPresenceWidgetUpdate(localizedContext)
                ViewerHostBridge.pushQuickActionsWidgetUpdate(localizedContext)
                ViewerHostBridge.pushEconomyWidgetUpdate(localizedContext)
            },
            refreshQuickSettingsTiles = {
                requestQuickSettingsTilesRefresh(localizedContext)
            },
            refreshLauncherShortcuts = {
                val host = activeHost
                if (host != null) {
                    LauncherShortcutPublisher.publish(
                        context = localizedContext,
                        savedAccounts = host.savedAccounts.value,
                        favoriteLandmarks = host.session.favoriteLandmarks.value,
                    )
                    LauncherShortcutPublisher.refreshLocalizedLabels(
                        context = localizedContext,
                        includeDynamic = false,
                        includePinned = true,
                    )
                } else {
                    LauncherShortcutPublisher.refreshLocalizedLabels(localizedContext)
                }
            },
            refreshPresenceConfig = {
                val host = activeHost
                host?.refreshPresenceConfigForLocale(localizedContext)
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

    private fun refreshPersistedRentRemindersLocale(
        context: Context,
        appContext: Context,
    ) {
        val store = RentLeaseStore(File(appContext.filesDir, RentLeaseStore.DIRECTORY_NAME))
        val persistedLeases = store.loadAllPersisted()
        val tenantStore = TenantLeaseStore(File(appContext.filesDir, TenantLeaseStore.DIRECTORY_NAME))
        val persistedTenants = tenantStore.loadAllPersisted()
        if (persistedLeases.isEmpty() && persistedTenants.isEmpty()) return
        val leasesBySeries = LinkedHashMap<String, RentLeaseRecord>(persistedLeases.size)
        for (lease in persistedLeases) {
            val seriesId = EventCalendarIntents.rentLeaseSeriesId(lease.id, lease.gridScope)
            if (seriesId !in leasesBySeries) {
                leasesBySeries[seriesId] = lease
            }
        }
        val tenantsBySeries = LinkedHashMap<String, TenantLeaseRecord>(persistedTenants.size)
        for (tenantLease in persistedTenants) {
            val seriesId = EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope)
            if (seriesId !in tenantsBySeries) {
                tenantsBySeries[seriesId] = tenantLease
            }
        }
        val nowMs = System.currentTimeMillis()
        for ((seriesId, lease) in leasesBySeries) {
            val draft = EventCalendarIntents.fromRentLease(lease, context = context)
            val _ = EventReminderScheduler.updateReminderSeriesLocale(
                context = context,
                seriesId = seriesId,
                draft = draft,
                nowMs = nowMs,
            )
        }
        for (tenantLease in tenantsBySeries.values) {
            val renewalDraft = EventCalendarIntents.fromTenantLeaseRenewal(tenantLease, context = context)
            val _ = EventReminderScheduler.updateReminderSeriesLocale(
                context = context,
                seriesId = EventCalendarIntents.tenantLeaseRenewalSeriesId(tenantLease.id, tenantLease.gridScope),
                draft = renewalDraft,
                nowMs = nowMs,
            )
            if (tenantLease.gracePeriodDays > 0) {
                val graceDraft = EventCalendarIntents.fromTenantLeaseGraceExpiry(tenantLease, context = context)
                val _ = EventReminderScheduler.updateReminderSeriesLocale(
                    context = context,
                    seriesId = EventCalendarIntents.tenantLeaseGraceSeriesId(tenantLease.id, tenantLease.gridScope),
                    draft = graceDraft,
                    nowMs = nowMs,
                )
            }
        }
    }
}
