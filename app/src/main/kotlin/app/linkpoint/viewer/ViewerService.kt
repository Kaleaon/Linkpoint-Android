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
 */
class ViewerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val voiceActive = intent?.getBooleanExtra(EXTRA_VOICE_ACTIVE, false) == true
        val mediaActive = intent?.getBooleanExtra(EXTRA_MEDIA_ACTIVE, false) == true
        val nowPlaying = intent?.getStringExtra(EXTRA_NOW_PLAYING)?.takeIf { it.isNotBlank() }
        val hasMicPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.service_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val statusParts = buildList {
            add("Connected")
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

        var fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        if (mediaActive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        }
        if (voiceActive && hasMicPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            fgsType = fgsType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        ServiceCompat.startForeground(this, 1, n, fgsType)
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_VOICE_ACTIVE = "voice_active"
        const val EXTRA_MEDIA_ACTIVE = "media_active"
        const val EXTRA_NOW_PLAYING = "now_playing"
        private const val CHANNEL = "connection"
    }
}
