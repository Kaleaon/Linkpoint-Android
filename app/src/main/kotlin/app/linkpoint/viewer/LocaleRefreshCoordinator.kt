package app.linkpoint.viewer

import android.content.Context
import app.linkpoint.viewer.tiles.requestQuickSettingsTilesRefresh
import app.linkpoint.viewer.widgets.PresenceGlanceWidget

/**
 * Coordinates refreshing all Android system surfaces outside the main Compose window whenever
 * the in-app language changes or the system configuration locale updates.
 */
object LocaleRefreshCoordinator {
    /**
     * Re-registers notification channels for [BackgroundNotificationManager], [ViewerService],
     * [LocalGridService], and [McpBridgeService], refreshes any active foreground notifications,
     * pushes an update to [PresenceGlanceWidget], and requests a refresh for Quick Settings tiles.
     */
    fun refresh(context: Context) {
        val appContext = context.applicationContext ?: context
        val app = appContext as? LinkpointApp
        refreshInternal(
            refreshBackgroundNotifications = {
                val manager = app?.let { runCatching { it.host.backgroundNotifications }.getOrNull() }
                if (manager != null) {
                    manager.ensureChannelsRegistered()
                } else {
                    AndroidBackgroundNotificationPoster(appContext).ensureChannelsRegistered()
                }
            },
            refreshViewerService = {
                ViewerService.ensureNotificationChannel(appContext)
                ViewerService.refreshActiveNotification(appContext)
            },
            refreshLocalGridService = {
                LocalGridService.ensureNotificationChannel(appContext)
                LocalGridService.refreshActiveNotification(appContext)
            },
            refreshMcpBridgeService = {
                McpBridgeService.ensureNotificationChannel(appContext)
                McpBridgeService.refreshActiveNotification(appContext)
            },
            refreshPresenceWidget = {
                PresenceGlanceWidget.pushUpdate(appContext)
            },
            refreshQuickSettingsTiles = {
                requestQuickSettingsTilesRefresh(appContext)
            },
        )
    }

    internal fun refreshInternal(
        refreshBackgroundNotifications: () -> Unit,
        refreshViewerService: () -> Unit,
        refreshLocalGridService: () -> Unit,
        refreshMcpBridgeService: () -> Unit,
        refreshPresenceWidget: () -> Unit,
        refreshQuickSettingsTiles: () -> Unit,
    ) {
        val _ = runCatching { refreshBackgroundNotifications() }
        val _ = runCatching { refreshViewerService() }
        val _ = runCatching { refreshLocalGridService() }
        val _ = runCatching { refreshMcpBridgeService() }
        val _ = runCatching { refreshPresenceWidget() }
        val _ = runCatching { refreshQuickSettingsTiles() }
    }
}
