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
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpUrlValidation
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

/** Live runtime status of Linkpoint's embedded MCP Server. */
sealed interface McpRuntimeStatus {
    data object Stopped : McpRuntimeStatus
    data object Starting : McpRuntimeStatus
    data class Running(
        val endpointUrl: String,
        val lanEnabled: Boolean,
        val port: Int,
        val scope: McpAccessScope = if (lanEnabled) McpAccessScope.LAN else McpAccessScope.LOOPBACK,
        val localLoopbackUrl: String = endpointUrl,
        val publicEndpointUrl: String? = null,
        val relayUrl: String? = null,
    ) : McpRuntimeStatus
    data class Failed(val message: String) : McpRuntimeStatus
}

/**
 * Shared process-wide bridge between [ViewerHost] and [McpBridgeService].
 */
object McpRuntime {
    private val _status = MutableStateFlow<McpRuntimeStatus>(McpRuntimeStatus.Stopped)
    val status: StateFlow<McpRuntimeStatus> = _status.asStateFlow()

    private val _relayState = MutableStateFlow(McpRelayConnectionState())
    val relayState: StateFlow<McpRelayConnectionState> = _relayState.asStateFlow()

    @Volatile var policyController: McpPolicyController? = null
    @Volatile var sessionBridge: McpSessionBridge? = null

    internal fun updateStatus(next: McpRuntimeStatus) {
        _status.value = next
    }

    internal fun updateRelayState(next: McpRelayConnectionState) {
        _relayState.value = next
    }
}

/**
 * Play-compliant `dataSync` foreground service hosting Linkpoint's MCP Server
 * (`POST /mcp`, Streamable HTTP 2025-03-26 JSON-RPC 2.0 + optional outbound WSS Internet Relay)
 * with a persistent notification containing a one-tap **Kill Switch** action.
 */
class McpBridgeService : Service() {
    @Volatile private var server: McpLocalServer? = null
    @Volatile private var relayClient: McpOkHttpRelayClient? = null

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
            stopServerAndRelay()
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

        val scopeArg = intent?.getStringExtra(EXTRA_SCOPE)?.let { raw ->
            runCatching { McpAccessScope.valueOf(raw) }.getOrNull()
        }
        val accessScope = scopeArg ?: if (intent?.hasExtra(EXTRA_LAN_ENABLED) == true) {
            if (intent.getBooleanExtra(EXTRA_LAN_ENABLED, prefs.mcpLanEnabled)) {
                McpAccessScope.LAN
            } else {
                McpAccessScope.LOOPBACK
            }
        } else {
            prefs.mcpAccessScope
        }
        val port = intent?.getIntExtra(EXTRA_PORT, prefs.mcpPort) ?: prefs.mcpPort
        val rawPublicUrl = intent?.getStringExtra(EXTRA_PUBLIC_URL) ?: prefs.mcpPublicEndpointUrl
        val rawRelayUrl = intent?.getStringExtra(EXTRA_RELAY_URL) ?: prefs.mcpRelayUrl

        prefs.mcpAccessScope = accessScope
        prefs.mcpPort = port
        if (intent?.hasExtra(EXTRA_PUBLIC_URL) == true) prefs.mcpPublicEndpointUrl = rawPublicUrl
        if (intent?.hasExtra(EXTRA_RELAY_URL) == true) prefs.mcpRelayUrl = rawRelayUrl
        prefs.mcpEnabled = true

        stopServerAndRelay()
        McpRuntime.updateStatus(McpRuntimeStatus.Starting)
        startForegroundNow("Starting MCP server (${accessScope.label})...")

        try {
            val token = prefs.mcpBearerToken
            var validatedPublicUrl: String? = null
            var publicHosts = emptySet<String>()
            if (accessScope == McpAccessScope.REMOTE_PUBLIC && rawPublicUrl.isNotBlank()) {
                when (val check = McpRelayProtocol.validatePublicEndpointUrl(rawPublicUrl)) {
                    is McpUrlValidation.Invalid -> throw IllegalArgumentException(check.reason)
                    is McpUrlValidation.Valid -> {
                        validatedPublicUrl = check.normalizedUrl
                        publicHosts = setOf(check.host)
                    }
                }
            }

            val (advertisedHost, bindAddress) = when (accessScope) {
                McpAccessScope.LOOPBACK -> McpLocalServer.DEFAULT_LOOPBACK_HOST to McpLocalServer.DEFAULT_LOOPBACK_HOST
                McpAccessScope.LAN -> lanAddress() to "0.0.0.0"
                McpAccessScope.REMOTE_PUBLIC -> {
                    val hostGuess = runCatching { lanAddress() }.getOrElse { McpLocalServer.DEFAULT_LOOPBACK_HOST }
                    hostGuess to "0.0.0.0"
                }
                McpAccessScope.INTERNET_RELAY -> McpLocalServer.DEFAULT_LOOPBACK_HOST to McpLocalServer.DEFAULT_LOOPBACK_HOST
            }

            val instance = McpLocalServer(
                policy = policy,
                bridge = bridge,
                bearerToken = token,
                advertisedHost = advertisedHost,
                bindAddress = bindAddress,
                port = port,
                accessScope = accessScope,
                allowedPublicHosts = publicHosts,
                publicEndpointUrl = validatedPublicUrl,
            ).start()
            server = instance
            val ep = instance.endpoint

            var activeRelayUrl: String? = null
            if (accessScope == McpAccessScope.INTERNET_RELAY) {
                val relay = McpOkHttpRelayClient(
                    rawRelayUrl = rawRelayUrl,
                    bearerToken = token,
                    mcpServer = instance,
                    onStateChanged = { st ->
                        McpRuntime.updateRelayState(st)
                        if (server != null) {
                            updateNotification("Internet Relay · ${st.statusText}")
                        }
                    },
                )
                relay.start()
                relayClient = relay
                activeRelayUrl = rawRelayUrl.trim()
            } else {
                McpRuntime.updateRelayState(McpRelayConnectionState(statusText = "Off (${accessScope.label})"))
            }

            val lanFlag = accessScope == McpAccessScope.LAN || accessScope == McpAccessScope.REMOTE_PUBLIC
            val localUrl = "http://$advertisedHost:${ep.port}/mcp"
            McpRuntime.updateStatus(
                McpRuntimeStatus.Running(
                    endpointUrl = ep.mcpUrl,
                    lanEnabled = lanFlag,
                    port = ep.port,
                    scope = accessScope,
                    localLoopbackUrl = localUrl,
                    publicEndpointUrl = validatedPublicUrl,
                    relayUrl = activeRelayUrl,
                ),
            )
            val modeLabel = when (accessScope) {
                McpAccessScope.LOOPBACK -> "Device only · ${ep.mcpUrl}"
                McpAccessScope.LAN -> "Wi-Fi / LAN · ${ep.mcpUrl}"
                McpAccessScope.REMOTE_PUBLIC -> "Internet Tunnel · ${ep.mcpUrl}"
                McpAccessScope.INTERNET_RELAY -> "Internet WSS Relay · ${activeRelayUrl ?: "Connecting"}"
            }
            updateNotification(modeLabel)
        } catch (e: Exception) {
            stopServerAndRelay()
            prefs.mcpEnabled = false
            McpRuntime.updateStatus(McpRuntimeStatus.Failed(e.message ?: "Could not start MCP server"))
            stopSelf(startId)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopServerAndRelay()
        if (McpRuntime.status.value !is McpRuntimeStatus.Failed) {
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        }
        super.onDestroy()
    }

    private fun stopServerAndRelay() {
        runCatching { relayClient?.close() }
        relayClient = null
        McpRuntime.updateRelayState(McpRelayConnectionState())
        runCatching { server?.close() }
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
            ?: throw IllegalStateException("No private Wi-Fi/LAN address found. Connect to Wi-Fi or use Device Only / WSS Relay mode.")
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
            NotificationChannel(CHANNEL_ID, "MCP Agent Server", NotificationManager.IMPORTANCE_LOW),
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
        const val EXTRA_SCOPE = "mcp_scope"
        const val EXTRA_PUBLIC_URL = "mcp_public_url"
        const val EXTRA_RELAY_URL = "mcp_relay_url"
        const val EXTRA_PORT = "mcp_port"
        const val ACTION_KILL_SWITCH = "app.linkpoint.viewer.action.MCP_KILL_SWITCH"
        private const val CHANNEL_ID = "mcp_bridge"
        private const val NOTIFICATION_ID = 3
    }
}
