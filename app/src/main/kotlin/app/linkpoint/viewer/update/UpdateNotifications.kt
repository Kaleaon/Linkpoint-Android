package app.linkpoint.viewer.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R

/**
 * Abstraction for posting and cancelling update-ready notifications so [UpdateController]
 * can be unit-tested without Android system services.
 */
interface UpdateNotificationPoster {
    fun postReadyToInstall(release: ReleaseInfo)
    fun cancel()
}

/**
 * Channel, notification ID, and [MainActivity] deep-link intent contract for completed
 * self-update downloads waiting for the user to bring Linkpoint back to the foreground.
 */
object UpdateNotifications {
    const val CHANNEL_ID = "app_updates"

    /** Dedicated ID well outside ViewerService (1), chat/alerts (2000..3023), and voice (4101..5200). */
    const val NOTIFICATION_ID = 5301
    internal const val REQUEST_CODE_INSTALL = 5301

    @Volatile
    internal var activeRelease: ReleaseInfo? = null

    const val ACTION_INSTALL_READY_UPDATE = "app.linkpoint.viewer.action.INSTALL_READY_UPDATE"
    const val EXTRA_INSTALL_READY_UPDATE = "app.linkpoint.extra.INSTALL_READY_UPDATE"

    fun buildInstallIntent(context: Context): Intent = Intent(context, MainActivity::class.java).apply {
        action = ACTION_INSTALL_READY_UPDATE
        putExtra(EXTRA_INSTALL_READY_UPDATE, true)
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }

    fun buildInstallPendingIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        REQUEST_CODE_INSTALL,
        buildInstallIntent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun isInstallReadyIntent(intent: Intent?): Boolean = intent != null && (
        intent.action == ACTION_INSTALL_READY_UPDATE ||
            intent.getBooleanExtra(EXTRA_INSTALL_READY_UPDATE, false)
        )

    fun clearFromIntent(intent: Intent) {
        intent.removeExtra(EXTRA_INSTALL_READY_UPDATE)
        if (intent.action == ACTION_INSTALL_READY_UPDATE) {
            intent.action = null
        }
    }

    fun canPostNotifications(context: Context): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val localized = LocalizedContextProvider.wrap(context)
        val channel = NotificationChannel(
            CHANNEL_ID,
            localized.getString(R.string.notif_channel_app_updates_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = localized.getString(R.string.notif_channel_app_updates_desc)
        }
        nm.createNotificationChannel(channel)
    }

    internal fun buildNotification(
        context: Context,
        release: ReleaseInfo,
        onlyAlertOnce: Boolean = false,
    ): Notification {
        val localized = LocalizedContextProvider.wrap(context)
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(localized.getString(R.string.shell_update_ready_title))
            .setContentText(localized.getString(R.string.shell_update_notification_body, release.tag))
            .setContentIntent(buildInstallPendingIntent(context))
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
    }

    fun refreshActiveNotification(context: Context) {
        val release = activeRelease ?: return
        if (!canPostNotifications(context)) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val activeNotifications = try {
            nm.activeNotifications
        } catch (_: Exception) {
            // Ignore getActiveNotifications() security or binder failures on restricted OEM ROMs.
            return
        }
        val isActive = activeNotifications?.any { it.id == NOTIFICATION_ID } == true
        if (!isActive) {
            activeRelease = null
            return
        }
        ensureChannel(context)
        val notification = buildNotification(
            context = context,
            release = release,
            onlyAlertOnce = true,
        )
        try {
            nm.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Permission was revoked between check and notify; fall back silently.
        }
    }
}

/**
 * Android [NotificationManager] implementation of [UpdateNotificationPoster].
 * Falls back silently when `POST_NOTIFICATIONS` is not granted.
 */
class AndroidUpdateNotificationPoster(
    private val context: Context,
) : UpdateNotificationPoster {

    override fun postReadyToInstall(release: ReleaseInfo) {
        if (!UpdateNotifications.canPostNotifications(context)) return
        UpdateNotifications.ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val notification = buildNotification(release)
        try {
            nm.notify(UpdateNotifications.NOTIFICATION_ID, notification)
            UpdateNotifications.activeRelease = release
        } catch (_: SecurityException) {
            // Permission was revoked between check and notify; fall back silently to in-app dialog.
        }
    }

    override fun cancel() {
        UpdateNotifications.activeRelease = null
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val _ = runCatching { nm.cancel(UpdateNotifications.NOTIFICATION_ID) }
    }

    internal fun buildNotification(release: ReleaseInfo): Notification = UpdateNotifications.buildNotification(
        context = context,
        release = release,
    )
}
