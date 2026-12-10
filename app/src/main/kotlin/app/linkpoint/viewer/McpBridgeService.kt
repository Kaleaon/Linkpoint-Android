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
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/** Live runtime status of Linkpoint's embedded Local MCP Server. */
sealed interface McpRuntimeStatus {
    data object Stopped : McpRuntimeStatus
    data object Starting : McpRuntimeStatus
    data class Running(
        val endpointUrl: String,
        val lanEnabled: Boolean,
        val port: Int,
    ) : McpRuntimeStatus
    data class Failed(val message: String) : McpRuntimeStatus
}

/**
 * Shared process-wide bridge between [ViewerHost] and [McpBridgeService].
 */
object McpRuntime {
    private val _status = MutableStateFlow<McpRuntimeStatus>(McpRuntimeStatus.Stopped)
    val status: StateFlow<McpRuntimeStatus> = _status.asStateFlow()

    @Volatile var policyController: McpPolicyController? = null
    @Volatile var sessionBridge: McpSessionBridge? = null

    internal fun updateStatus(next: McpRuntimeStatus) {
        _status.value = next
    }
}

/**
 * Play-compliant `dataSync` foreground service hosting Linkpoint's Local MCP Server
 * (`POST /mcp`, Streamable HTTP 2025-03-26 JSON-RPC 2.0) with a persistent notification
 * containing a one-tap **Kill Switch** action.
 */
class McpBridgeService : Service() {
    @Volatile private var server: McpLocalServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_KILL_SWITCH) {
            val bridge = McpRuntime.sessionBridge
            McpRuntime.policyController?.triggerKillSwitch("Notification") {
                bridge?.onKillSwitchTriggered()
            }
            updateNotification("Kill Switch engaged — agent actions halted")
            return START_STICKY
        }

        val prefs = Prefs(this)
        val enabled = intent?.getBooleanExtra(EXTRA_ENABLED, prefs.mcpEnabled) ?: prefs.mcpEnabled
        if (!enabled) {
            prefs.mcpEnabled = false
            stopServer()
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val policy = McpRuntime.policyController
        val bridge = McpRuntime.sessionBridge
        if (policy == null || bridge == null) {
            McpRuntime.updateStatus(McpRuntimeStatus.Failed("Viewer session is not initialized yet."))
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val lanMode = intent?.getBooleanExtra(EXTRA_LAN_ENABLED, prefs.mcpLanEnabled) ?: prefs.mcpLanEnabled
        val port = intent?.getIntExtra(EXTRA_PORT, prefs.mcpPort) ?: prefs.mcpPort
        prefs.mcpLanEnabled = lanMode
        prefs.mcpPort = port
        prefs.mcpEnabled = true

        stopServer()
        McpRuntime.updateStatus(McpRuntimeStatus.Starting)
        startForegroundNow("Starting local MCP server...")

        try {
            val host = if (lanMode) lanAddress() else McpLocalServer.DEFAULT_LOOPBACK_HOST
            val bind = if (lanMode) "0.0.0.0" else McpLocalServer.DEFAULT_LOOPBACK_HOST
            val token = prefs.mcpBearerToken
            val instance = McpLocalServer(
                policy = policy,
                bridge = bridge,
                bearerToken = token,
                advertisedHost = host,
                bindAddress = bind,
                port = port,
            ).start()
            server = instance
            val ep = instance.endpoint
            McpRuntime.updateStatus(McpRuntimeStatus.Running(ep.mcpUrl, lanMode, ep.port))
            val modeLabel = if (lanMode) "Wi-Fi / LAN · ${ep.mcpUrl}" else "Device only · ${ep.mcpUrl}"
            updateNotification(modeLabel)
        } catch (e: Exception) {
            prefs.mcpEnabled = false
            McpRuntime.updateStatus(McpRuntimeStatus.Failed(e.message ?: "Could not start MCP server"))
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopServer()
        if (McpRuntime.status.value !is McpRuntimeStatus.Failed) {
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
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
            .mapNotNull { it.hostAddress }
            .filter(::isPrivateLanAddress)
        return addresses.firstOrNull()
            ?: throw IllegalStateException("No private Wi-Fi/LAN address found. Connect to Wi-Fi or use Device Only mode.")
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
            NotificationChannel(CHANNEL_ID, "Local MCP Agent Server", NotificationManager.IMPORTANCE_LOW),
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
            10,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val killIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, McpBridgeService::class.java).setAction(ACTION_KILL_SWITCH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Linkpoint MCP Server")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .addAction(android.R.drawable.ic_delete, "Kill Switch", killIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val EXTRA_ENABLED = "mcp_enabled"
        const val EXTRA_LAN_ENABLED = "mcp_lan_enabled"
        const val EXTRA_PORT = "mcp_port"
        const val ACTION_KILL_SWITCH = "app.linkpoint.viewer.action.MCP_KILL_SWITCH"
        private const val CHANNEL_ID = "mcp_bridge"
        private const val NOTIFICATION_ID = 3
    }
}
