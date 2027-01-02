package app.linkpoint.viewer.notifications

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.clearBackgroundMediaPromotion
import app.linkpoint.viewer.handleNotificationMediaPlayPause
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.stopSessionForegroundService

/**
 * Non-exported broadcast receiver handling lock-screen and notification shade media transport
 * controls (**Play/Pause**, **Stop**, and **Sleep Timer +15m**) from
 * [ViewerService.MEDIA_NOTIFICATION_ID].
 *
 * Uses `PendingIntent.getBroadcast` so controls work reliably on Android 8+ whether
 * [ViewerService] is running or stopped, and resolves the host lazily via
 * [ViewerHostBridge.hostOrNull] without constructing a cold `ViewerHost`.
 */
class MediaControlActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val host = ViewerHostBridge.hostOrNull(context)
        when (action) {
            ViewerService.ACTION_MEDIA_PLAY_PAUSE -> {
                host?.handleNotificationMediaPlayPause()
            }

            ViewerService.ACTION_MEDIA_STOP -> {
                host?.clearBackgroundMediaPromotion()
                host?.parcelAudio?.stopFromMediaControls()
                val nm = context.getSystemService(NotificationManager::class.java)
                val _ = runCatching { nm?.cancel(ViewerService.MEDIA_NOTIFICATION_ID) }
                ViewerService.clearMediaNotificationSyncCache()
                if (host != null) {
                    host.stopSessionForegroundService(mediaActive = false)
                } else if (ViewerService.isRunning && ViewerService.activeInstance?.mediaOnlyMode == true) {
                    ViewerService.markStopPending()
                    val _ = runCatching {
                        context.stopService(Intent(context, ViewerService::class.java))
                    }
                }
            }

            ViewerService.ACTION_MEDIA_SLEEP_TIMER_EXTEND -> {
                val _ = host?.extendSleepTimer()
            }
        }
    }
}
