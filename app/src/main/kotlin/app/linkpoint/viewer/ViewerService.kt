package app.linkpoint.viewer

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.voice.VoiceCallNotifications

/**
 * Pure snapshot of [ViewerService]'s foreground notification and service-type decision,
 * separated for deterministic JVM unit testing of Android 11+/14+ microphone FGS lifecycle.
 */
internal data class ViewerForegroundState(
    val foregroundServiceType: Int,
    val microphonePromoted: Boolean,
    val showVoiceCallActions: Boolean,
    val muteActionLabel: String?,
    val contentTitle: String,
    val contentText: String,
)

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
 * Return and Disconnect actions (switching to active-call controls with Mute/Unmute & Hang Up
 * while voice is live), and a Wi-Fi lock while connected (`keep_wifi_on`, default on) so
 * backgrounding or swiping the task away does not log the resident out. Explicit logout or the
 * Disconnect notification action stops the service cleanly.
 */
open class ViewerService : Service() {
    private var fallbackLockManager: PowerAndWifiLockManager? = null

    /** The foreground service type most recently applied via [startForegroundCompat]. */
    internal var activeForegroundServiceType: Int = 0
        private set

    override fun onBind(intent: Intent?): IBinder? = null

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
        resolveLockManager()?.releaseAll()
        fallbackLockManager = null
        activeForegroundServiceType = 0
        super.onDestroy()
    }

    internal open fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    internal open fun sdkInt(): Int = Build.VERSION.SDK_INT

    internal open fun startForegroundCompat(notificationId: Int, notification: Notification, fgsType: Int) {
        ServiceCompat.startForeground(this, notificationId, notification, fgsType)
    }

    /**
     * Promotes or demotes the foreground service type safely. On Android 14+ (API 34+), promoting
     * to `FOREGROUND_SERVICE_TYPE_MICROPHONE` without `RECORD_AUDIO` or outside an eligible
     * microphone start state throws `SecurityException`; if that happens, we strip the microphone
     * flag and retry with the non-microphone FGS type so the session never crashes.
     */
    internal fun applyForegroundService(notification: Notification, requestedFgsType: Int): Int {
        val appliedType = applyForegroundServiceWithFallback(
            sdkInt = sdkInt(),
            requestedFgsType = requestedFgsType,
        ) { fgsType ->
            startForegroundCompat(NOTIFICATION_ID, notification, fgsType)
        }
        activeForegroundServiceType = appliedType
        return appliedType
    }

    private fun resolveHost(): ViewerHost? =
        (application as? LinkpointApp)?.takeIf { runCatching { it.host }.isSuccess }?.host

    private fun resolveLockManager(): PowerAndWifiLockManager? {
        resolveHost()?.let { return it.powerAndWifiLocks }
        return fallbackLockManager ?: PowerAndWifiLockManager.create(this).also { fallbackLockManager = it }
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
        val stateName = intent?.getStringExtra(EXTRA_STATE)
        val connectionState = stateName?.let { raw ->
            ConnectionState.entries.firstOrNull { it.name == raw }
        } ?: host?.session?.state?.value ?: ConnectionState.CONNECTED
        val gridName = intent?.getStringExtra(EXTRA_GRID_NAME)?.takeIf { it.isNotBlank() }
        val regionName = intent?.getStringExtra(EXTRA_REGION_NAME)?.takeIf { it.isNotBlank() }
            ?: host?.session?.region?.value?.name?.takeIf { it.isNotBlank() }
        val voiceActive = intent?.getBooleanExtra(EXTRA_VOICE_ACTIVE, false) == true
        val voiceConnecting = intent?.getBooleanExtra(EXTRA_VOICE_CONNECTING, false) == true
        val voiceMuted = intent?.getBooleanExtra(EXTRA_VOICE_MUTED, false) == true
        val voiceCallLabel = intent?.getStringExtra(EXTRA_VOICE_CALL_LABEL)?.takeIf { it.isNotBlank() }
        val mediaActive = intent?.getBooleanExtra(EXTRA_MEDIA_ACTIVE, false) == true
        val nowPlaying = intent?.getStringExtra(EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
        val statusText = intent?.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
        val hasMicPerm = hasRecordAudioPermission()

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
        )
        VoiceCallNotifications.ensureChannels(this, nm)

        val state = computeForegroundState(
            sdkInt = sdkInt(),
            voiceActive = voiceActive,
            voiceConnecting = voiceConnecting,
            voiceMuted = voiceMuted,
            voiceCallLabel = voiceCallLabel,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
            statusText = statusText,
            hasRecordAudioPermission = hasMicPerm,
            defaultServiceTitle = getString(R.string.service_title),
            defaultVoiceTitle = getString(R.string.voice_active_call_default_title),
            connectingText = getString(R.string.voice_status_connecting),
            connectedText = getString(R.string.voice_status_connected),
            mutedText = getString(R.string.voice_status_muted),
            listenOnlyText = getString(R.string.voice_status_listen_only),
            muteActionLabel = getString(R.string.voice_action_mute),
            unmuteActionLabel = getString(R.string.voice_action_unmute),
        )

        val notification: Notification = if (state.showVoiceCallActions) {
            NotificationCompat.Builder(this, VoiceCallNotifications.CHANNEL_ACTIVE_CALL)
                .setContentTitle(state.contentTitle)
                .setContentText(state.contentText)
                .setSmallIcon(android.R.drawable.stat_sys_headset)
                .setContentIntent(VoiceCallNotifications.openVoiceUiPendingIntent(this))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(
                    if (voiceMuted) android.R.drawable.ic_lock_silent_mode_off else android.R.drawable.ic_lock_silent_mode,
                    state.muteActionLabel ?: getString(R.string.voice_action_mute),
                    VoiceCallNotifications.actionBroadcastPendingIntent(this, VoiceCallNotifications.ACTION_TOGGLE_MUTE),
                )
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    getString(R.string.voice_action_hang_up),
                    VoiceCallNotifications.actionBroadcastPendingIntent(this, VoiceCallNotifications.ACTION_HANG_UP),
                )
                .build()
        } else {
            val openIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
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
                voiceActive = false,
                mediaActive = mediaActive,
                nowPlaying = nowPlaying,
                statusOverride = statusText,
            )
            NotificationCompat.Builder(this, CHANNEL)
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
        }

        applyForegroundService(notification, state.foregroundServiceType)

        // If the OS restarted a sticky service after process death and no session is active,
        // stop cleanly after satisfying startForeground.
        if (intent == null && host?.session?.state?.value == ConnectionState.DISCONNECTED) {
            resolveLockManager()?.releaseAll()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val keepWifiOn = app.linkpoint.viewer.data.Prefs(this).keepWifiOn
        val sessionActive = connectionState != ConnectionState.DISCONNECTED &&
            connectionState != ConnectionState.LOGGING_OUT
        resolveLockManager()?.syncWifiLock(keepWifiOn = keepWifiOn, sessionActive = sessionActive)
        return START_STICKY
    }

    companion object {
        const val NOTIFICATION_ID = 1
        const val ACTION_DISCONNECT = "app.linkpoint.viewer.action.DISCONNECT"
        const val EXTRA_STATE = "connection_state"
        const val EXTRA_GRID_NAME = "grid_name"
        const val EXTRA_REGION_NAME = "region_name"
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_VOICE_CONNECTING = "voice_connecting"
        const val EXTRA_VOICE_MUTED = "voice_muted"
        const val EXTRA_VOICE_CALL_LABEL = "voice_call_label"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        private const val CHANNEL = "connection"
        private const val REQ_RETURN = 10
        private const val REQ_DISCONNECT = 11

        // ServiceInfo.FOREGROUND_SERVICE_TYPE_* bitmask constants are inlined ints; every usage
        // below is explicitly guarded by sdkInt >= Build.VERSION_CODES.Q / R / UPSIDE_DOWN_CAKE.
        @SuppressLint("InlinedApi")
        private const val FGS_TYPE_REMOTE_MESSAGING = ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING

        @SuppressLint("InlinedApi")
        private const val FGS_TYPE_DATA_SYNC = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

        @SuppressLint("InlinedApi")
        private const val FGS_TYPE_MEDIA_PLAYBACK = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

        @SuppressLint("InlinedApi")
        private const val FGS_TYPE_MICROPHONE = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        internal fun applyForegroundServiceWithFallback(
            sdkInt: Int,
            requestedFgsType: Int,
            startForeground: (Int) -> Unit,
        ): Int = try {
            startForeground(requestedFgsType)
            requestedFgsType
        } catch (se: SecurityException) {
            val micFlag = if (sdkInt >= Build.VERSION_CODES.R) {
                FGS_TYPE_MICROPHONE
            } else {
                0
            }
            if (micFlag != 0 && (requestedFgsType and micFlag) != 0) {
                val fallbackType = requestedFgsType and micFlag.inv()
                startForeground(fallbackType)
                fallbackType
            } else {
                throw se
            }
        }

        internal fun toAndroidForegroundServiceType(
            sdkInt: Int,
            capabilities: Set<ForegroundServiceCapability>,
        ): Int {
            var mask = 0
            if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                ForegroundServiceCapability.REMOTE_MESSAGING in capabilities
            ) {
                mask = mask or FGS_TYPE_REMOTE_MESSAGING
            }
            if (sdkInt >= Build.VERSION_CODES.Q &&
                ForegroundServiceCapability.DATA_SYNC in capabilities
            ) {
                mask = mask or FGS_TYPE_DATA_SYNC
            }
            if (sdkInt >= Build.VERSION_CODES.Q &&
                ForegroundServiceCapability.MEDIA_PLAYBACK in capabilities
            ) {
                mask = mask or FGS_TYPE_MEDIA_PLAYBACK
            }
            if (sdkInt >= Build.VERSION_CODES.R &&
                ForegroundServiceCapability.MICROPHONE in capabilities
            ) {
                mask = mask or FGS_TYPE_MICROPHONE
            }
            return mask
        }

        internal fun resolveForegroundServiceType(
            sdkInt: Int,
            voiceActive: Boolean,
            mediaActive: Boolean,
            hasRecordAudioPermission: Boolean,
        ): Int = toAndroidForegroundServiceType(
            sdkInt = sdkInt,
            capabilities = resolveForegroundServiceCapabilities(
                sdkInt = sdkInt,
                voiceActive = voiceActive,
                mediaActive = mediaActive,
                hasRecordAudioPermission = hasRecordAudioPermission,
            ),
        )

        internal fun computeForegroundState(
            sdkInt: Int,
            voiceActive: Boolean,
            voiceConnecting: Boolean,
            voiceMuted: Boolean,
            voiceCallLabel: String?,
            mediaActive: Boolean,
            nowPlaying: String?,
            statusText: String?,
            hasRecordAudioPermission: Boolean,
            defaultServiceTitle: String = "Linkpoint is connected",
            defaultVoiceTitle: String = "Voice call active",
            connectingText: String = "Connecting…",
            connectedText: String = "Connected",
            mutedText: String = "Muted",
            listenOnlyText: String = "Listen-only",
            muteActionLabel: String = "Mute",
            unmuteActionLabel: String = "Unmute",
        ): ViewerForegroundState {
            val fgsType = resolveForegroundServiceType(
                sdkInt = sdkInt,
                voiceActive = voiceActive,
                mediaActive = mediaActive,
                hasRecordAudioPermission = hasRecordAudioPermission,
            )
            val micPromoted = sdkInt >= Build.VERSION_CODES.R &&
                (fgsType and FGS_TYPE_MICROPHONE) != 0
            if (voiceActive) {
                val title = voiceCallLabel?.takeIf { it.isNotBlank() } ?: defaultVoiceTitle
                val parts = buildList {
                    add(if (voiceConnecting) connectingText else connectedText)
                    if (!hasRecordAudioPermission) {
                        add(listenOnlyText)
                    } else if (voiceMuted) {
                        add(mutedText)
                    }
                    if (mediaActive) add(nowPlaying ?: "Music playing")
                }
                return ViewerForegroundState(
                    foregroundServiceType = fgsType,
                    microphonePromoted = micPromoted,
                    showVoiceCallActions = true,
                    muteActionLabel = if (voiceMuted) unmuteActionLabel else muteActionLabel,
                    contentTitle = title,
                    contentText = parts.joinToString(" • "),
                )
            }
            val statusParts = buildList {
                add(statusText ?: connectedText)
                if (mediaActive) add(nowPlaying ?: "Music playing")
            }
            return ViewerForegroundState(
                foregroundServiceType = fgsType,
                microphonePromoted = false,
                showVoiceCallActions = false,
                muteActionLabel = null,
                contentTitle = defaultServiceTitle,
                contentText = statusParts.joinToString(" • "),
            )
        }
    }
}
