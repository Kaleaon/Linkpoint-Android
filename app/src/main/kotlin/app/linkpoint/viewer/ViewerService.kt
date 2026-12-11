package app.linkpoint.viewer

import android.Manifest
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

/**
 * Keeps the process (and so the UDP circuit, parcel music/media streams, and optional WebRTC
 * voice call) alive while the resident is logged in. Uses `dataSync` by default, adds
 * `mediaPlayback` while music/media is playing, and adds `microphone` only while a live voice
 * session is active and `RECORD_AUDIO` has been granted.
 *
 * Lumiya model: START_STICKY, an ongoing notification for the whole session, and a WiFi lock
 * while connected (pref `keep_wifi_on`, default on) so backgrounding or swiping the task away
 * does not log the resident out. Explicit logout stops the service from ViewerHost.
 */
class ViewerService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null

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
        super.onDestroy()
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
                val _ = runCatching { acquire() }
            }
        } else if (!want) {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val voiceActive = intent?.getBooleanExtra(EXTRA_VOICE_ACTIVE, false) == true
        val mediaActive = intent?.getBooleanExtra(EXTRA_MEDIA_ACTIVE, false) == true
        val nowPlaying = intent?.getStringExtra(EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
        val statusText = intent?.getStringExtra(EXTRA_STATUS)?.takeIf { it.isNotBlank() }
        val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val statusParts = buildList {
            add(statusText ?: "Connected")
            if (voiceActive) add("Voice active")
            if (mediaActive) add(nowPlaying ?: "Music playing")
        }
        val n: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.service_title))
            .setContentText(statusParts.joinToString(" • "))
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(open)
            .setOngoing(true)
            .build()

        var fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        if (mediaActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        if (voiceActive && hasMicPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        ServiceCompat.startForeground(this, 1, n, fgsType)
        syncWifiLock()
        return START_STICKY
    }

    companion object {
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        const val EXTRA_STATUS = "status"
        private const val CHANNEL = "connection"
    }
}
