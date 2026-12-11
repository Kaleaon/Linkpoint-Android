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
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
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
 * voice call) alive while the resident is logged in. Uses `dataSync` by default, adds
 * `mediaPlayback` while music/media is playing, and adds `microphone` only while a live voice
 * session is active and `RECORD_AUDIO` has been granted.
 *
 * Lumiya model: START_STICKY, an ongoing notification for the whole session, active-call
 * notification controls (Mute/Unmute & Hang Up) while voice is live, and a WiFi lock while
 * connected (pref `keep_wifi_on`, default on) so backgrounding or swiping the task away does
 * not log the resident out. Explicit logout stops the service from ViewerHost.
 */
open class ViewerService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null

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
        // Android 15 caps dataSync foreground services (~6 h/24 h). Stop cleanly
        // instead of being force-stopped; the next login restarts the service.
        stopSelf(startId)
    }

    override fun onDestroy() {
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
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

    private fun syncWifiLock() {
        val want = app.linkpoint.viewer.data.Prefs(this).keepWifiOn
        if (want && wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            wifiLock = wm?.createWifiLock(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                else @Suppress("DEPRECATION") WifiManager.WIFI_MODE_FULL,
                "Linkpoint",
            )?.apply {
                setReferenceCounted(false)
                runCatching { acquire() }
            }
        } else if (!want) {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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

        val channelId = if (state.showVoiceCallActions) VoiceCallNotifications.CHANNEL_ACTIVE_CALL else CHANNEL
        val contentIntent = if (state.showVoiceCallActions) {
            VoiceCallNotifications.openVoiceUiPendingIntent(this)
        } else {
            PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        }
        val builder = NotificationCompat.Builder(this, channelId)
            .setContentTitle(state.contentTitle)
            .setContentText(state.contentText)
            .setSmallIcon(
                if (state.showVoiceCallActions) android.R.drawable.stat_sys_headset
                else android.R.drawable.stat_notify_sync,
            )
            .setContentIntent(contentIntent)
            .setOngoing(true)

        if (state.showVoiceCallActions) {
            builder.setCategory(NotificationCompat.CATEGORY_CALL)
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            builder.addAction(
                if (voiceMuted) android.R.drawable.ic_lock_silent_mode_off else android.R.drawable.ic_lock_silent_mode,
                state.muteActionLabel ?: getString(R.string.voice_action_mute),
                VoiceCallNotifications.actionBroadcastPendingIntent(this, VoiceCallNotifications.ACTION_TOGGLE_MUTE),
            )
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.voice_action_hang_up),
                VoiceCallNotifications.actionBroadcastPendingIntent(this, VoiceCallNotifications.ACTION_HANG_UP),
            )
        }

        applyForegroundService(builder.build(), state.foregroundServiceType)
        syncWifiLock()
        return START_STICKY
    }

    companion object {
        const val NOTIFICATION_ID = 1
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_VOICE_CONNECTING = "voice_connecting"
        const val EXTRA_VOICE_MUTED = "voice_muted"
        const val EXTRA_VOICE_CALL_LABEL = "voice_call_label"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        private const val CHANNEL = "connection"

        // ServiceInfo.FOREGROUND_SERVICE_TYPE_* bitmask constants are inlined ints; every usage
        // below is explicitly guarded by sdkInt >= Build.VERSION_CODES.Q / R.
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

        internal fun resolveForegroundServiceType(
            sdkInt: Int,
            voiceActive: Boolean,
            mediaActive: Boolean,
            hasRecordAudioPermission: Boolean,
        ): Int {
            if (sdkInt < Build.VERSION_CODES.Q) return 0
            var fgsType = FGS_TYPE_DATA_SYNC
            if (mediaActive) {
                fgsType = fgsType or FGS_TYPE_MEDIA_PLAYBACK
            }
            if (voiceActive && hasRecordAudioPermission && sdkInt >= Build.VERSION_CODES.R) {
                fgsType = fgsType or FGS_TYPE_MICROPHONE
            }
            return fgsType
        }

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
