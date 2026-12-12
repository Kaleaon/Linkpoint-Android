package app.linkpoint.viewer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.Prefs

/**
 * Clean-room runtime Wi-Fi lock controller that observes `keep_wifi_on` preference updates
 * while the foreground service is alive, acquiring or releasing the lock without logout.
 */
internal class WifiLockController(
    private val isKeepWifiOn: () -> Boolean,
    private val registerListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val unregisterListener: (SharedPreferences.OnSharedPreferenceChangeListener) -> Unit,
    private val acquireLock: () -> WifiLockHandle?,
) {
    private var lock: WifiLockHandle? = null
    private var started = false

    // Strong reference required because Android SharedPreferences stores listeners weakly.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == Prefs.KEY_KEEP_WIFI_ON || key == null) {
            sync()
        }
    }

    val isLockHeld: Boolean
        get() = lock?.isHeld == true

    fun start() {
        if (!started) {
            registerListener(prefListener)
            started = true
        }
        sync()
    }

    fun sync() {
        val want = isKeepWifiOn()
        if (want) {
            val handle = lock ?: acquireLock()?.also { lock = it }
            if (handle != null && !handle.isHeld) {
                runCatching { handle.acquire() }
            }
        } else {
            releaseLock()
        }
    }

    fun stop() {
        if (started) {
            runCatching { unregisterListener(prefListener) }
            started = false
        }
        releaseLock()
    }

    private fun releaseLock() {
        lock?.let { handle ->
            if (handle.isHeld) {
                runCatching { handle.release() }
            }
        }
        lock = null
    }
}

/**
 * Keeps the process (and so the UDP circuit, parcel music/media streams, and optional WebRTC
 * voice call) alive while the resident is logged in.
 *
 * Uses `remoteMessaging` on Android 14+ (API 34+) to keep persistent grid chat/messaging sessions
 * alive without Android 15's 6-hour `dataSync` cap, falling back to `dataSync` on API 29-33,
 * adding `mediaPlayback` while music/media is playing, and adding `microphone` only while a live
 * voice session is active and `RECORD_AUDIO` has been granted.
 *
 * Lumiya model: `START_STICKY`, an ongoing notification showing grid/region status with quick
 * Return and Disconnect actions, and a Wi-Fi lock while connected (`keep_wifi_on`, default on)
 * so backgrounding or swiping the task away does not log the resident out. Explicit logout or the
 * Disconnect notification action stops the service cleanly.
 */
class ViewerService : Service() {
    private var prefs: Prefs? = null
    private var wifiLockController: WifiLockController? = null
    private var fallbackLockManager: PowerAndWifiLockManager? = null
    @Volatile private var sessionActive: Boolean = true
    private var lastConnectionState: ConnectionState = ConnectionState.CONNECTED
    private var lastGridName: String? = null
    private var lastRegionName: String? = null
    private var lastVoiceActive: Boolean = false
    private var lastMediaActive: Boolean = false
    private var lastNowPlaying: String? = null
    private var lastStatusText: String? = null
    private var lastMasterMuted: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureWifiLockController().start()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the task away must not log the resident out (Lumiya behavior):
        // the started foreground service keeps the session and notifications alive.
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Stop cleanly if the OS ever enforces a foreground service timeout.
        stopSelf(startId)
    }

    override fun onDestroy() {
        wifiLockController?.stop()
        wifiLockController = null
        prefs = null
        resolveLockManager()?.releaseAll()
        fallbackLockManager = null
        super.onDestroy()
    }

    private fun ensureWifiLockController(): WifiLockController {
        wifiLockController?.let { return it }
        val store = prefs ?: Prefs(this).also { prefs = it }
        return WifiLockController(
            isKeepWifiOn = { store.keepWifiOn && sessionActive },
            registerListener = { store.registerOnSharedPreferenceChangeListener(it) },
            unregisterListener = { store.unregisterOnSharedPreferenceChangeListener(it) },
            acquireLock = {
                object : WifiLockHandle {
                    override val isHeld: Boolean
                        get() = resolveLockManager()?.isWifiLockHeld == true

                    override fun acquire() {
                        resolveLockManager()?.syncWifiLock(keepWifiOn = true, sessionActive = sessionActive)
                    }

                    override fun release() {
                        resolveLockManager()?.syncWifiLock(keepWifiOn = false, sessionActive = sessionActive)
                    }
                }
            },
        ).also { wifiLockController = it }
    }

    private fun resolveHost(): ViewerHost? =
        (application as? LinkpointApp)?.takeIf { runCatching { it.host }.isSuccess }?.host

    private fun resolveLockManager(): PowerAndWifiLockManager? {
        resolveHost()?.let { return it.powerAndWifiLocks }
        return fallbackLockManager ?: PowerAndWifiLockManager.create(this).also { fallbackLockManager = it }
    }

    private fun toAndroidForegroundServiceType(capabilities: Set<ForegroundServiceCapability>): Int {
        var mask = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ForegroundServiceCapability.REMOTE_MESSAGING in capabilities
        ) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ForegroundServiceCapability.DATA_SYNC in capabilities
        ) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            ForegroundServiceCapability.MEDIA_PLAYBACK in capabilities
        ) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            ForegroundServiceCapability.MICROPHONE in capabilities
        ) {
            mask = mask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        return mask
    }

    private fun syncWifiLock() {
        ensureWifiLockController().sync()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            resolveHost()?.logout()
            resolveLockManager()?.releaseAll()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val host = resolveHost()
        if (intent?.action == ACTION_TOGGLE_MASTER_MUTE) {
            host?.toggleMasterMute()
            lastMasterMuted = host?.audioSettings?.value?.masterMuted ?: !lastMasterMuted
            host?.session?.state?.value?.let { lastConnectionState = it }
            host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }?.let { lastRegionName = it }
        } else if (intent != null) {
            val stateName = intent.getStringExtra(EXTRA_STATE)
            lastConnectionState = stateName?.let { raw ->
                ConnectionState.entries.firstOrNull { it.name == raw }
            } ?: host?.session?.state?.value ?: lastConnectionState
            if (intent.hasExtra(EXTRA_GRID_NAME)) {
                lastGridName = intent.getStringExtra(EXTRA_GRID_NAME)?.takeIf { it.isNotBlank() }
            }
            if (intent.hasExtra(EXTRA_REGION_NAME)) {
                lastRegionName = intent.getStringExtra(EXTRA_REGION_NAME)?.takeIf { it.isNotBlank() }
                    ?: host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }
            } else if (lastRegionName.isNullOrBlank()) {
                lastRegionName = host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }
            }
            if (intent.hasExtra(EXTRA_VOICE_ACTIVE)) {
                lastVoiceActive = intent.getBooleanExtra(EXTRA_VOICE_ACTIVE, false)
            }
            if (intent.hasExtra(EXTRA_MEDIA_ACTIVE)) {
                lastMediaActive = intent.getBooleanExtra(EXTRA_MEDIA_ACTIVE, false)
            }
            if (intent.hasExtra(EXTRA_NOW_PLAYING)) {
                lastNowPlaying = intent.getStringExtra(EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
            }
            lastStatusText = if (intent.hasExtra(EXTRA_STATUS)) {
                intent.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
            } else {
                null
            }
            lastMasterMuted = if (intent.hasExtra(EXTRA_MASTER_MUTED)) {
                intent.getBooleanExtra(EXTRA_MASTER_MUTED, false)
            } else {
                host?.audioSettings?.value?.masterMuted ?: lastMasterMuted
            }
        } else {
            host?.session?.state?.value?.let { lastConnectionState = it }
            host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }?.let { lastRegionName = it }
            lastMasterMuted = host?.audioSettings?.value?.masterMuted ?: lastMasterMuted
        }

        val connectionState = lastConnectionState
        val gridName = lastGridName
        val regionName = lastRegionName
        val voiceActive = lastVoiceActive
        val mediaActive = lastMediaActive
        val nowPlaying = lastNowPlaying
        val statusText = lastStatusText
        val masterMuted = lastMasterMuted
        val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val toggleMuteIntent = Intent(this, ViewerService::class.java).setAction(ACTION_TOGGLE_MASTER_MUTE)
        val toggleMutePi = PendingIntent.getService(
            this,
            REQUEST_CODE_TOGGLE_MUTE,
            toggleMuteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val muteActionIcon = if (masterMuted) {
            android.R.drawable.ic_lock_silent_mode_off
        } else {
            android.R.drawable.ic_lock_silent_mode
        }
        val muteActionLabel = if (masterMuted) "Unmute audio" else "Mute audio"
        val openPending = PendingIntent.getActivity(
            this,
            REQ_RETURN,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val disconnectIntent = Intent(this, ViewerService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val disconnectPending = PendingIntent.getService(
            this,
            REQ_DISCONNECT,
            disconnectIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val info = ConnectionNotificationInfo(
            connectionState = connectionState,
            gridName = gridName,
            regionName = regionName,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            statusOverride = statusText,
            masterMuted = masterMuted,
        )
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(
                info.formatTitle(
                    appName = getString(R.string.app_name),
                    connectedFallbackTitle = getString(R.string.service_title),
                ),
            )
            .setContentText(info.formatContentText())
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(muteActionIcon, muteActionLabel, toggleMutePi)
            .addAction(
                android.R.drawable.ic_menu_view,
                getString(R.string.service_action_return),
                openPending,
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.service_action_disconnect),
                disconnectPending,
            )
            .build()

        val capabilities = resolveForegroundServiceCapabilities(
            sdkInt = Build.VERSION.SDK_INT,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            hasRecordAudioPermission = hasMicPerm,
        )
        val fgsType = toAndroidForegroundServiceType(capabilities)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, n, fgsType)

        // If the OS restarted a sticky service after process death and no session is active,
        // stop cleanly after satisfying startForeground.
        if (intent == null && host?.session?.state?.value == ConnectionState.DISCONNECTED) {
            resolveLockManager()?.releaseAll()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        sessionActive = connectionState != ConnectionState.DISCONNECTED &&
            connectionState != ConnectionState.LOGGING_OUT
        syncWifiLock()
        return START_STICKY
    }

    companion object {
        const val ACTION_TOGGLE_MASTER_MUTE = "app.linkpoint.viewer.action.TOGGLE_MASTER_MUTE"
        const val ACTION_DISCONNECT = "app.linkpoint.viewer.action.DISCONNECT"
        const val EXTRA_STATE = "connection_state"
        const val EXTRA_GRID_NAME = "grid_name"
        const val EXTRA_REGION_NAME = "region_name"
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        const val EXTRA_MASTER_MUTED = "master_muted"
        private const val REQUEST_CODE_TOGGLE_MUTE = 1001
        private const val CHANNEL = "connection"
        private const val NOTIFICATION_ID = 1
        private const val REQ_RETURN = 10
        private const val REQ_DISCONNECT = 11
    }
}
