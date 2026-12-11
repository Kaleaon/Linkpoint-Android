package app.linkpoint.viewer

import android.Manifest
import android.annotation.SuppressLint
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the process (and so the UDP circuit, instant messages, parcel music/media streams, and
 * optional WebRTC voice call) alive while the resident is logged in or automatically reconnecting.
 *
 * Uses `remoteMessaging` on API 34+ (and `0` on API 26–33) so long background sessions do not hit
 * Android 15's 6-hour `dataSync` timeout. Optionally promotes `mediaPlayback` while music/media is
 * playing and `microphone` only while a live voice session is active, `RECORD_AUDIO` is granted,
 * and the app is foreground-eligible.
 *
 * Returns `START_NOT_STICKY` so OS process death does not restart an orphaned service or hold a
 * Wi-Fi lock without an active session. Ongoing status and voice/media updates use
 * [NotificationManager.notify] in place when backgrounded instead of calling
 * `startForegroundService` from the background.
 */
open class ViewerService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    internal var currentFgsType: Int = 0

    @Volatile
    internal var lastStatusText: String = DEFAULT_STATUS

    @Volatile
    internal var lastVoiceActive: Boolean = false

    @Volatile
    internal var lastMediaActive: Boolean = false

    @Volatile
    internal var lastNowPlaying: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiping the task away must not log the resident out:
        // the started foreground service keeps the session and notifications alive.
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        logWarning("onTimeout(startId=$startId, fgsType=$fgsType, currentFgsType=$currentFgsType)")
        if (!isRunning) {
            requestStopSelf(startId)
            return
        }
        val sdkInt = currentSdkInt()
        val baseType = computeBaseForegroundServiceType(sdkInt)
        // Release only timed-out / non-essential types while keeping remoteMessaging alive.
        val remainingType = if (fgsType == 0) {
            baseType
        } else {
            (currentFgsType and fgsType.inv()) or baseType
        }
        if (sdkInt >= Build.VERSION_CODES.R && (fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) != 0) {
            lastVoiceActive = false
        }
        if (sdkInt >= Build.VERSION_CODES.Q && (fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) != 0) {
            lastMediaActive = false
        }
        val notification = buildNotification(
            context = this,
            statusText = lastStatusText,
            voiceActive = lastVoiceActive,
            mediaActive = lastMediaActive,
            nowPlaying = lastNowPlaying,
        )
        applyForegroundNotification(
            notification = notification,
            requestedFgsType = remainingType,
            baseFgsType = baseType,
        )
    }

    override fun onDestroy() {
        isRunning = false
        if (activeInstance === this) {
            activeInstance = null
        }
        currentFgsType = 0
        releaseWifiLock()
        super.onDestroy()
    }

    internal open fun currentSdkInt(): Int = Build.VERSION.SDK_INT

    internal open fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    internal open fun startForegroundCompat(notification: Notification, fgsType: Int) {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    internal open fun postNotificationInPlace(notification: Notification) {
        val nm = getSystemService(NotificationManager::class.java)
        runCatching { nm?.notify(NOTIFICATION_ID, notification) }
    }

    internal open fun requestStopSelf(startId: Int) {
        stopSelf(startId)
    }

    internal open fun logWarning(message: String, error: Throwable? = null) {
        runCatching {
            if (error != null) Log.w(TAG, message, error) else Log.w(TAG, message)
        }
    }

    internal open fun syncWifiLock() {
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
            releaseWifiLock()
        }
    }

    private fun releaseWifiLock() {
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
    }

    internal open fun buildNotification(
        context: Context,
        statusText: String,
        voiceActive: Boolean,
        mediaActive: Boolean,
        nowPlaying: String?,
    ): Notification = createSessionNotification(
        context = context,
        statusText = statusText,
        voiceActive = voiceActive,
        mediaActive = mediaActive,
        nowPlaying = nowPlaying,
    )

    internal fun applyForegroundNotification(
        notification: Notification,
        requestedFgsType: Int,
        baseFgsType: Int,
    ): Boolean {
        try {
            startForegroundCompat(notification, requestedFgsType)
            currentFgsType = requestedFgsType
            return true
        } catch (e: SecurityException) {
            logWarning("startForeground rejected for type=$requestedFgsType; falling back", e)
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                logWarning("startForeground not allowed from background for type=$requestedFgsType", e)
            } else {
                logWarning("startForeground failed with IllegalStateException for type=$requestedFgsType", e)
            }
        }

        if (requestedFgsType != baseFgsType) {
            try {
                startForegroundCompat(notification, baseFgsType)
                currentFgsType = baseFgsType
                return true
            } catch (e: SecurityException) {
                logWarning("Base startForeground rejected for type=$baseFgsType; using notify fallback", e)
            } catch (e: IllegalStateException) {
                logWarning("Base startForeground failed for type=$baseFgsType; using notify fallback", e)
            }
        }

        postNotificationInPlace(notification)
        return false
    }

    internal fun updateVoiceAndMediaInInstance(
        statusText: String,
        voiceActive: Boolean,
        mediaActive: Boolean,
        nowPlaying: String?,
        foregroundEligible: Boolean,
    ) {
        lastStatusText = statusText
        lastVoiceActive = voiceActive
        lastMediaActive = mediaActive
        lastNowPlaying = nowPlaying

        val notification = buildNotification(
            context = this,
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
        )

        if (!foregroundEligible) {
            postNotificationInPlace(notification)
            return
        }

        val sdkInt = currentSdkInt()
        val baseType = computeBaseForegroundServiceType(sdkInt)
        val requestedType = computeForegroundServiceType(
            sdkInt = sdkInt,
            voiceActive = voiceActive,
            hasMicPerm = hasRecordAudioPermission(),
            mediaActive = mediaActive,
            foregroundEligible = true,
        )
        applyForegroundNotification(
            notification = notification,
            requestedFgsType = requestedType,
            baseFgsType = baseType,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!hasActiveSession(intent)) {
            isRunning = false
            if (activeInstance === this) {
                activeInstance = null
            }
            requestStopSelf(startId)
            return START_NOT_STICKY
        }

        val safeIntent = intent!!
        val voiceActive = safeIntent.getBooleanExtra(EXTRA_VOICE_ACTIVE, false)
        val mediaActive = safeIntent.getBooleanExtra(EXTRA_MEDIA_ACTIVE, false)
        val nowPlaying = safeIntent.getStringExtra(EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
        val statusText = safeIntent.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() } ?: DEFAULT_STATUS
        val foregroundEligible = safeIntent.getBooleanExtra(EXTRA_FOREGROUND_ELIGIBLE, false)

        lastStatusText = statusText
        lastVoiceActive = voiceActive
        lastMediaActive = mediaActive
        lastNowPlaying = nowPlaying

        val notification = buildNotification(
            context = this,
            statusText = statusText,
            voiceActive = voiceActive,
            mediaActive = mediaActive,
            nowPlaying = nowPlaying,
        )

        val sdkInt = currentSdkInt()
        val baseType = computeBaseForegroundServiceType(sdkInt)
        val fgsType = computeForegroundServiceType(
            sdkInt = sdkInt,
            voiceActive = voiceActive,
            hasMicPerm = hasRecordAudioPermission(),
            mediaActive = mediaActive,
            foregroundEligible = foregroundEligible,
        )

        val promoted = applyForegroundNotification(
            notification = notification,
            requestedFgsType = fgsType,
            baseFgsType = baseType,
        )
        if (promoted || isRunning) {
            isRunning = true
            activeInstance = this
            syncWifiLock()
        } else {
            requestStopSelf(startId)
        }
        return START_NOT_STICKY
    }

    companion object {
        const val NOTIFICATION_ID = 1
        const val EXTRA_ACTIVE_SESSION = "active_session"
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        const val EXTRA_FOREGROUND_ELIGIBLE = "foreground_eligible"
        internal const val DEFAULT_STATUS = "Connected"
        private const val CHANNEL = "connection"
        private const val TAG = "ViewerService"

        @Volatile
        var isRunning: Boolean = false
            internal set

        @Volatile
        internal var activeInstance: ViewerService? = null

        internal fun hasActiveSession(intent: Intent?): Boolean {
            if (intent == null) return false
            if (intent.getBooleanExtra(EXTRA_ACTIVE_SESSION, false)) return true
            if (!intent.getStringExtra(EXTRA_STATUS).isNullOrBlank()) return true
            return false
        }

        @SuppressLint("InlinedApi")
        internal fun computeBaseForegroundServiceType(sdkInt: Int): Int =
            if (sdkInt >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
            } else {
                0
            }

        @SuppressLint("InlinedApi")
        internal fun computeForegroundServiceType(
            sdkInt: Int,
            voiceActive: Boolean,
            hasMicPerm: Boolean,
            mediaActive: Boolean,
            foregroundEligible: Boolean,
        ): Int {
            var fgsType = computeBaseForegroundServiceType(sdkInt)
            if (mediaActive && sdkInt >= Build.VERSION_CODES.Q) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            if (voiceActive && hasMicPerm && foregroundEligible && sdkInt >= Build.VERSION_CODES.R) {
                fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            return fgsType
        }

        internal fun formatNotificationContentText(
            statusText: String?,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): String {
            val statusParts = buildList {
                add(statusText?.takeIf { it.isNotBlank() } ?: DEFAULT_STATUS)
                if (voiceActive) add("Voice active")
                if (mediaActive) add(nowPlaying?.takeIf { it.isNotBlank() } ?: "Music playing")
            }
            return statusParts.joinToString(" • ")
        }

        internal fun createSessionNotification(
            context: Context,
            statusText: String?,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
        ): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
            )
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL)
                .setContentTitle(context.getString(R.string.service_title))
                .setContentText(formatNotificationContentText(statusText, voiceActive, mediaActive, nowPlaying))
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentIntent(open)
                .setOngoing(true)
                .build()
        }

        /**
         * Updates the ongoing foreground service notification in place using
         * [NotificationManager.notify], avoiding `startForegroundService` calls from the background.
         * Returns `true` if the service is active and the update was dispatched.
         */
        fun updateNotification(
            context: Context,
            statusText: String? = null,
            voiceActive: Boolean? = null,
            mediaActive: Boolean? = null,
            nowPlaying: String? = null,
        ): Boolean {
            if (!isRunning) return false
            val instance = activeInstance
            val resolvedStatus = statusText?.takeIf { it.isNotBlank() }
                ?: instance?.lastStatusText
                ?: DEFAULT_STATUS
            val resolvedVoice = voiceActive ?: instance?.lastVoiceActive ?: false
            val resolvedMedia = mediaActive ?: instance?.lastMediaActive ?: false
            val resolvedNowPlaying = nowPlaying?.takeIf { it.isNotBlank() } ?: instance?.lastNowPlaying

            if (instance != null) {
                instance.lastStatusText = resolvedStatus
                instance.lastVoiceActive = resolvedVoice
                instance.lastMediaActive = resolvedMedia
                instance.lastNowPlaying = resolvedNowPlaying
                val notification = instance.buildNotification(
                    context = instance,
                    statusText = resolvedStatus,
                    voiceActive = resolvedVoice,
                    mediaActive = resolvedMedia,
                    nowPlaying = resolvedNowPlaying,
                )
                instance.postNotificationInPlace(notification)
                return true
            }

            val notification = createSessionNotification(
                context = context,
                statusText = resolvedStatus,
                voiceActive = resolvedVoice,
                mediaActive = resolvedMedia,
                nowPlaying = resolvedNowPlaying,
            )
            val nm = context.getSystemService(NotificationManager::class.java)
            runCatching { nm?.notify(NOTIFICATION_ID, notification) }
            return true
        }

        /**
         * Synchronizes voice and parcel media state with the running [ViewerService].
         * When [foregroundEligible] is `true`, safely promotes/demotes foreground service types on
         * the active service instance; when backgrounded, updates the notification in place via
         * [NotificationManager.notify] without calling `startForegroundService`.
         */
        fun syncMediaAndVoice(
            context: Context,
            statusText: String? = null,
            voiceActive: Boolean,
            mediaActive: Boolean,
            nowPlaying: String?,
            foregroundEligible: Boolean,
        ): Boolean {
            if (!isRunning) return false
            val instance = activeInstance
            val resolvedStatus = statusText?.takeIf { it.isNotBlank() }
                ?: instance?.lastStatusText
                ?: DEFAULT_STATUS
            val resolvedNowPlaying = nowPlaying?.takeIf { it.isNotBlank() }

            if (instance != null) {
                instance.updateVoiceAndMediaInInstance(
                    statusText = resolvedStatus,
                    voiceActive = voiceActive,
                    mediaActive = mediaActive,
                    nowPlaying = resolvedNowPlaying,
                    foregroundEligible = foregroundEligible,
                )
                return true
            }

            return updateNotification(
                context = context,
                statusText = resolvedStatus,
                voiceActive = voiceActive,
                mediaActive = mediaActive,
                nowPlaying = resolvedNowPlaying,
            )
        }
    }
}
