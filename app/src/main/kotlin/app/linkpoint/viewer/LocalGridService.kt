package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.linkpoint.core.sim.LocalGridAccountInfo
import app.linkpoint.core.sim.LocalGridAccountStore
import app.linkpoint.core.sim.LocalGridOarCodec
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.OarExportResult
import app.linkpoint.core.sim.OarImportResult
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.Collections

sealed interface LocalGridStatus {
    data object Stopped : LocalGridStatus
    data object Starting : LocalGridStatus
    data class Hosting(val loginUrl: String, val shareable: Boolean, val inviteCode: String?) : LocalGridStatus
    data class Failed(val message: String) : LocalGridStatus
}

object LocalGridRuntime {
    private val mutableStatus = MutableStateFlow<LocalGridStatus>(LocalGridStatus.Stopped)
    val status: StateFlow<LocalGridStatus> = mutableStatus

    @Volatile private var secret: String? = null

    @Volatile private var activeServer: LocalGridServer? = null

    internal fun activeSecret(): String? = secret

    internal fun update(status: LocalGridStatus, secret: String? = null, server: LocalGridServer? = null) {
        this.secret = if (status is LocalGridStatus.Hosting) secret else null
        this.activeServer = if (status is LocalGridStatus.Hosting) server else null
        mutableStatus.value = status
    }

    fun residentsFile(filesDir: File): File = File(filesDir, "local-grid/residents.properties")

    fun listAccounts(filesDir: File): List<LocalGridAccountInfo> = activeServer?.listAccounts() ?: LocalGridAccountStore.listAccounts(residentsFile(filesDir))

    fun createAccount(
        filesDir: File,
        firstName: String,
        lastName: String,
        password: String? = null,
    ): LocalGridAccountInfo {
        val running = activeServer
        return if (running != null) {
            running.createAccount(firstName, lastName, password)
        } else {
            LocalGridAccountStore.createAccount(residentsFile(filesDir), firstName, lastName, password)
        }
    }

    fun resetPassword(
        filesDir: File,
        firstName: String,
        lastName: String,
        newPassword: String,
    ): LocalGridAccountInfo {
        val running = activeServer
        return if (running != null) {
            running.resetPassword(firstName, lastName, newPassword)
        } else {
            LocalGridAccountStore.resetPassword(residentsFile(filesDir), firstName, lastName, newPassword)
        }
    }

    fun sceneObjects(): List<LocalScenePrim> = activeServer?.sceneObjectsSnapshot().orEmpty()

    fun exportOar(output: OutputStream): OarExportResult {
        val running = activeServer
        return if (running != null) {
            running.exportOar(output)
        } else {
            LocalGridOarCodec.exportOar(
                regionName = LocalGridServer.REGION_NAME,
                prims = emptyList(),
                output = output,
            )
        }
    }

    fun importOar(input: InputStream): OarImportResult {
        val running = activeServer
        return if (running != null) {
            running.importOar(input)
        } else {
            LocalGridOarCodec.importOar(input)
        }
    }
}

/** Hosts a single Linkpoint-compatible region while the persistent notification is present. */
class LocalGridService : Service() {
    @Volatile private var server: LocalGridServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = Prefs(this)
        val enabled = intent?.getBooleanExtra(EXTRA_ENABLED, prefs.localGridEnabled) ?: prefs.localGridEnabled
        if (!enabled) {
            prefs.localGridEnabled = false
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val shareable = intent?.getBooleanExtra(EXTRA_SHAREABLE, prefs.localGridShareable) ?: prefs.localGridShareable
        prefs.localGridShareable = shareable
        prefs.localGridEnabled = true
        stopServer()
        LocalGridRuntime.update(LocalGridStatus.Starting)
        startForegroundNow("Starting your local region")

        try {
            val host = if (shareable) lanAddress() else "127.0.0.1"
            val serverSecret = if (shareable) prefs.localGridAccessCode else generateLocalSecret()
            val inviteCode = if (shareable) serverSecret else null
            val grid = LocalGridServer(
                storageFile = java.io.File(filesDir, "local-grid/residents.properties"),
                advertisedHost = host,
                bindAddress = host,
                inviteCode = serverSecret,
            ).start()
            server = grid
            LocalGridRuntime.update(
                LocalGridStatus.Hosting(grid.endpoint.loginUrl, shareable, inviteCode),
                secret = serverSecret,
                server = grid,
            )
            updateNotification(if (shareable) "LAN visitors can join at ${grid.endpoint.loginUrl}" else "Available on this device only")
        } catch (e: Exception) {
            prefs.localGridEnabled = false
            LocalGridRuntime.update(LocalGridStatus.Failed(e.message ?: "Could not start the local region"))
            stopSelf(startId)
        }
        return START_STICKY
    }

    // Android 15 dataSync cap: stop cleanly instead of being killed (#79 class).
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopServer()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopServer()
        if (LocalGridRuntime.status.value !is LocalGridStatus.Failed) {
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
        super.onDestroy()
    }

    private fun stopServer() {
        server?.close()
        server = null
    }

    private fun lanAddress(): String {
        val interfaces = NetworkInterface.getNetworkInterfaces()
            ?: throw IllegalStateException("No network interface is available")
        val addresses = Collections.list(interfaces)
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .sortedBy { if (it.name.startsWith("wlan", true) || it.name.startsWith("wifi", true)) 0 else 1 }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress }
            .filterNotNull()
            .filter(::isPrivateLanAddress)
        return addresses.firstOrNull()
            ?: throw IllegalStateException("No private Wi-Fi/LAN address found. Connect to Wi-Fi or choose device-only mode.")
    }

    private fun isPrivateLanAddress(host: String): Boolean {
        val octets = host.split('.').mapNotNull(String::toIntOrNull)
        if (octets.size != 4) return false
        return octets[0] == 10 ||
            (octets[0] == 172 && octets[1] in 16..31) ||
            (octets[0] == 192 && octets[1] == 168)
    }

    private fun startForegroundNow(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Local region", NotificationManager.IMPORTANCE_LOW),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification(text),
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(text), 0)
        }
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Linkpoint Local Region")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_ENABLED = "local_grid_enabled"
        const val EXTRA_SHAREABLE = "local_grid_shareable"
        private const val CHANNEL_ID = "local_grid"
        private const val NOTIFICATION_ID = 2
        private const val LOCAL_SECRET_LENGTH = 16
        private const val LOCAL_SECRET_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

        internal fun generateLocalSecret(random: SecureRandom = SecureRandom()): String = buildString(LOCAL_SECRET_LENGTH) {
            repeat(LOCAL_SECRET_LENGTH) {
                append(LOCAL_SECRET_ALPHABET[random.nextInt(LOCAL_SECRET_ALPHABET.length)])
            }
        }
    }
}
