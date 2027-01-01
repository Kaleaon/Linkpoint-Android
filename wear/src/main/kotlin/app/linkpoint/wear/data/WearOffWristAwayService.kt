package app.linkpoint.wear.data

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.linkpoint.wear.R
import app.linkpoint.wear.locale.WearLocaleHelper
import app.linkpoint.wear.ui.WearMainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Wear OS foreground service owning [WearOffWristAwayMonitor] so off-body detection, the
 * 15-second Away debounce, and automatic Online restoration continue while [WearMainActivity]
 * is backgrounded or the watch screen is off.
 */
class WearOffWristAwayService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observationJob: Job? = null
    internal var monitor: WearOffWristAwayMonitor? = null
        private set

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(WearLocaleHelper.wrapContext(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        val appContext = applicationContext ?: this
        val initialAutoAwayActive = WearPresenceStore.readOffWristAutoAwayActive(appContext)
        monitor = monitorFactory(
            appContext,
            initialAutoAwayActive,
            { command -> WearCommandSender.sendAsync(appContext, command) { } },
            { active -> WearPresenceStore.setOffWristAutoAwayActive(appContext, active) },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val appContext = applicationContext ?: this
        if (intent?.action == ACTION_DISABLE_AUTO_AWAY) {
            WearPresenceStore.setOffWristAwayEnabled(appContext, false)
            teardownAndStop()
            return START_NOT_STICKY
        }

        ensureNotificationChannel()
        val notification = buildOngoingNotification()
        val promoted = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                computeForegroundServiceType(Build.VERSION.SDK_INT),
            )
            true
        }.getOrElse {
            WearOffWristAwayCoordinator.markStartDeferred()
            teardownAndStop()
            false
        }
        if (!promoted) {
            return START_NOT_STICKY
        }

        val currentMonitor = monitor ?: run {
            teardownAndStop()
            return START_NOT_STICKY
        }

        val snapshot = WearPresenceStore.read(appContext)
        val enabled = WearPresenceStore.offWristAwayEnabled.value
        if (!enabled || !snapshot.connected || !currentMonitor.isSensorAvailable) {
            teardownAndStop()
            return START_NOT_STICKY
        }

        isRunning = true
        currentMonitor.updateState(
            enabled = true,
            sessionConnected = true,
            presenceStatus = snapshot.presenceStatus,
        )
        startObservingStoreIfNeeded(currentMonitor)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        observationJob?.cancel()
        observationJob = null
        serviceScope.cancel()
        monitor?.stop()
        monitor = null
        super.onDestroy()
    }

    private fun startObservingStoreIfNeeded(currentMonitor: WearOffWristAwayMonitor) {
        if (observationJob?.isActive == true) return
        observationJob = serviceScope.launch {
            combine(
                WearPresenceStore.offWristAwayEnabled,
                WearPresenceStore.snapshot,
            ) { enabled, snapshot ->
                enabled to snapshot
            }.collect { (enabled, snapshot) ->
                if (!enabled || !snapshot.connected || !currentMonitor.isSensorAvailable) {
                    teardownAndStop()
                } else {
                    currentMonitor.updateState(
                        enabled = true,
                        sessionConnected = true,
                        presenceStatus = snapshot.presenceStatus,
                    )
                }
            }
        }
    }

    private fun teardownAndStop() {
        isRunning = false
        observationJob?.cancel()
        observationJob = null
        monitor?.stop()
        val _ = runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.wear_off_wrist_notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.wear_off_wrist_notification_channel_description)
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildOngoingNotification(): Notification {
        val openActivityIntent = Intent(this, WearMainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            REQUEST_CODE_OPEN_APP,
            openActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disableIntent = Intent(this, WearOffWristAwayService::class.java).apply {
            action = ACTION_DISABLE_AUTO_AWAY
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_DISABLE_AUTO_AWAY,
            disableIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wear_watch)
            .setContentTitle(getString(R.string.wear_off_wrist_notification_title))
            .setContentText(getString(R.string.wear_off_wrist_notification_text))
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                getString(R.string.wear_off_wrist_notification_action_stop),
                stopPendingIntent,
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "linkpoint_wear_off_wrist_away"
        const val NOTIFICATION_ID = 4201
        const val ACTION_START_OR_SYNC = "app.linkpoint.wear.action.START_OR_SYNC_OFF_WRIST_AWAY"
        const val ACTION_DISABLE_AUTO_AWAY = "app.linkpoint.wear.action.DISABLE_OFF_WRIST_AWAY"

        private const val REQUEST_CODE_OPEN_APP = 4201
        private const val REQUEST_CODE_DISABLE_AUTO_AWAY = 4202

        @Volatile
        internal var isRunning: Boolean = false
            private set

        internal var monitorFactory: (
            context: Context,
            initialAutoAwayActive: Boolean,
            onSendPresenceCommand: (app.linkpoint.core.wear.WearCommand.SetPresence) -> Unit,
            onAutoAwayActiveChanged: (Boolean) -> Unit,
        ) -> WearOffWristAwayMonitor = { context, initialAutoAwayActive, onSendCommand, onAutoAwayChanged ->
            WearOffWristAwayMonitor(
                context = context,
                initialAutoAwayActive = initialAutoAwayActive,
                onSendPresenceCommand = onSendCommand,
                onAutoAwayActiveChanged = onAutoAwayChanged,
            )
        }

        fun createStartIntent(context: Context): Intent = Intent(context, WearOffWristAwayService::class.java).apply {
            action = ACTION_START_OR_SYNC
        }

        fun createStopIntent(context: Context): Intent = Intent(context, WearOffWristAwayService::class.java)

        @SuppressLint("InlinedApi")
        internal fun computeForegroundServiceType(sdkInt: Int): Int = if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        } else {
            0
        }

        internal fun resetForTesting() {
            isRunning = false
            monitorFactory = { context, initialAutoAwayActive, onSendCommand, onAutoAwayChanged ->
                WearOffWristAwayMonitor(
                    context = context,
                    initialAutoAwayActive = initialAutoAwayActive,
                    onSendPresenceCommand = onSendCommand,
                    onAutoAwayActiveChanged = onAutoAwayChanged,
                )
            }
        }
    }
}
