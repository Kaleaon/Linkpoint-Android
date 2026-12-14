package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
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
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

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
        val tlsEnabled: Boolean = false,
        val tlsCertFingerprintSha256: String? = null,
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

    @Volatile var isSessionConnected: () -> Boolean = { false }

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
 *
 * Android 15+ (API 35+) enforces a strict runtime quota on `dataSync` foreground services and
 * invokes [onTimeout] shortly before killing the process with
 * `ForegroundServiceDidNotStopInTimeException`. This service uses `START_NOT_STICKY`, stops with
 * the app task, shuts down automatically after an idle period, and tears down immediately in
 * [onTimeout] so it never crashes on foreground service timeout.
 */
open class McpBridgeService : Service() {
    @Volatile internal var server: McpLocalServer? = null

    @Volatile internal var relayClient: McpOkHttpRelayClient? = null

    @Volatile private var idleWatchdogExecutor: ScheduledExecutorService? = null

    @Volatile private var idleWatchdogFuture: ScheduledFuture<*>? = null

    @Volatile private var killSwitchEngaged: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Never silently resurrect a `dataSync` foreground service on a null-intent OS restart.
        if (intent == null) {
            shutdownAndStop(clearEnabledPref = false, updateStatusToStopped = true, startId = startId)
            return START_NOT_STICKY
        }

        val localized = LocalizedContextProvider.wrap(this)

        if (intent.action == ACTION_KILL_SWITCH) {
            val bridge = McpRuntime.sessionBridge
            McpRuntime.policyController?.triggerKillSwitch("Notification") {
                bridge?.onKillSwitchTriggered()
            }
            killSwitchEngaged = true
            updateNotification(localized.getString(R.string.mcp_bridge_status_kill_switch_engaged))
            return START_NOT_STICKY
        }

        val prefs = Prefs(this)
        val enabled = intent.getBooleanExtra(EXTRA_ENABLED, prefs.mcpEnabled)
        if (!enabled) {
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true, startId = startId)
            return START_NOT_STICKY
        }

        val policy = McpRuntime.policyController
        val bridge = McpRuntime.sessionBridge
        if (policy == null || bridge == null) {
            McpRuntime.updateStatus(
                McpRuntimeStatus.Failed(localized.getString(R.string.mcp_bridge_error_session_not_initialized)),
            )
            stopForegroundNotification()
            requestStopSelf(startId)
            return START_NOT_STICKY
        }

        val scopeArg = intent.getStringExtra(EXTRA_SCOPE)?.let { raw ->
            runCatching { McpAccessScope.valueOf(raw) }.getOrNull()
        }
        val accessScope = scopeArg ?: if (intent.hasExtra(EXTRA_LAN_ENABLED)) {
            if (intent.getBooleanExtra(EXTRA_LAN_ENABLED, prefs.mcpLanEnabled)) {
                McpAccessScope.LAN
            } else {
                McpAccessScope.LOOPBACK
            }
        } else {
            prefs.mcpAccessScope
        }
        val port = intent.getIntExtra(EXTRA_PORT, prefs.mcpPort)
        val rawPublicUrl = intent.getStringExtra(EXTRA_PUBLIC_URL) ?: prefs.mcpPublicEndpointUrl
        val rawRelayUrl = intent.getStringExtra(EXTRA_RELAY_URL) ?: prefs.mcpRelayUrl

        prefs.mcpAccessScope = accessScope
        prefs.mcpPort = port
        if (intent.hasExtra(EXTRA_PUBLIC_URL)) prefs.mcpPublicEndpointUrl = rawPublicUrl
        if (intent.hasExtra(EXTRA_RELAY_URL)) prefs.mcpRelayUrl = rawRelayUrl
        prefs.mcpEnabled = true

        cancelIdleWatchdog()
        stopServerAndRelay()
        killSwitchEngaged = false
        activeInstance = this
        McpRuntime.updateStatus(McpRuntimeStatus.Starting)

        try {
            val localizedScopeLabel = localizedScopeLabel(localized, accessScope)
            startForegroundNow(localized.getString(R.string.mcp_bridge_status_starting, localizedScopeLabel))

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

            val (advertisedHost, bindAddress) = resolveBindAndAdvertisedHost(
                scope = accessScope,
                noWifiErrorMessage = localized.getString(R.string.mcp_bridge_error_no_wifi_ipv4),
            ) {
                resolveWifiIpv4Address()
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
                val relayToken = prefs.mcpRelayToken
                val relay = McpOkHttpRelayClient(
                    rawRelayUrl = rawRelayUrl,
                    relayRegistrationToken = relayToken,
                    mcpServer = instance,
                    onStateChanged = { st ->
                        McpRuntime.updateRelayState(st)
                        if (server != null) {
                            val currentLocalized = LocalizedContextProvider.wrap(this)
                            updateNotification(
                                currentLocalized.getString(R.string.mcp_bridge_status_internet_relay, st.statusText),
                            )
                        }
                    },
                )
                relay.start()
                relayClient = relay
                activeRelayUrl = rawRelayUrl.trim()
            } else {
                McpRuntime.updateRelayState(
                    McpRelayConnectionState(
                        statusText = localized.getString(R.string.mcp_bridge_relay_off, localizedScopeLabel),
                    ),
                )
            }

            val lanFlag = accessScope == McpAccessScope.LAN || accessScope == McpAccessScope.REMOTE_PUBLIC
            val localUrl = if (accessScope == McpAccessScope.REMOTE_PUBLIC) {
                "http://${ep.bindAddress}:${ep.port}/mcp"
            } else {
                ep.mcpUrl
            }
            McpRuntime.updateStatus(
                McpRuntimeStatus.Running(
                    endpointUrl = ep.mcpUrl,
                    lanEnabled = lanFlag,
                    port = ep.port,
                    scope = accessScope,
                    localLoopbackUrl = localUrl,
                    publicEndpointUrl = validatedPublicUrl,
                    relayUrl = activeRelayUrl,
                    tlsEnabled = ep.tlsEnabled,
                    tlsCertFingerprintSha256 = ep.tlsCertSha256Fingerprint,
                ),
            )
            updateNotification(formatModeLabel(localized, accessScope, ep.mcpUrl, activeRelayUrl))
            startIdleWatchdog()
        } catch (e: Exception) {
            McpRuntime.updateStatus(
                McpRuntimeStatus.Failed(e.message ?: localized.getString(R.string.mcp_bridge_error_start_failed)),
            )
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
        }
        return START_NOT_STICKY
    }

    /**
     * Android 15+ (API 35+) callback invoked when a timed foreground service type (such as
     * `dataSync`) exhausts its runtime limit. The service must stop within a few seconds or
     * Android kills the process with `ForegroundServiceDidNotStopInTimeException`.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        handleForegroundTimeout(startId, fgsType)
    }

    /** Android 14 (API 34) timeout callback fallback. */
    override fun onTimeout(startId: Int) {
        handleForegroundTimeout(startId, fgsType = 0)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val _ = runCatching {
            Log.i(TAG, "App task removed; shutting down MCP bridge foreground service.")
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        killSwitchEngaged = false
        cancelIdleWatchdog()
        stopServerAndRelay()
        stopForegroundNotification()
        if (McpRuntime.status.value !is McpRuntimeStatus.Failed) {
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        }
        super.onDestroy()
    }

    private fun handleForegroundTimeout(startId: Int, fgsType: Int) {
        val _ = runCatching {
            Log.w(
                TAG,
                "Foreground service timeout reached (startId=$startId, fgsType=$fgsType); stopping MCP bridge immediately.",
            )
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
    }

    private fun shutdownAndStop(
        clearEnabledPref: Boolean,
        updateStatusToStopped: Boolean,
        startId: Int? = null,
    ) {
        cancelIdleWatchdog()
        stopServerAndRelay()
        if (clearEnabledPref) {
            setMcpEnabledPref(false)
        }
        if (updateStatusToStopped) {
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        }
        stopForegroundNotification()
        if (startId != null) {
            requestStopSelf(startId)
        } else {
            requestStopSelf()
        }
    }

    private fun startIdleWatchdog() {
        cancelIdleWatchdog()
        val executor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "linkpoint-mcp-idle-watchdog").apply { isDaemon = true }
        }
        idleWatchdogExecutor = executor
        idleWatchdogFuture = executor.scheduleWithFixedDelay(
            { val _ = runCatching { evaluateIdleWatchdogNow() } },
            IDLE_WATCHDOG_CHECK_INTERVAL_MS,
            IDLE_WATCHDOG_CHECK_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
    }

    private fun cancelIdleWatchdog() {
        val _ = runCatching { idleWatchdogFuture?.cancel(false) }
        idleWatchdogFuture = null
        val _ = runCatching { idleWatchdogExecutor?.shutdown() }
        idleWatchdogExecutor = null
    }

    /**
     * Checks whether the MCP bridge has been idle beyond its allowed foreground window and stops
     * the service proactively to preserve Android 15+'s `dataSync` foreground service quota.
     *
     * @return `true` if the service was stopped due to inactivity.
     */
    internal fun evaluateIdleWatchdogNow(): Boolean {
        val activeServer = server ?: return false
        val idleMs = (nowMs() - activeServer.lastActivityAtMs).coerceAtLeast(0L)
        val connected = runCatching { McpRuntime.isSessionConnected() }.getOrDefault(false)
        val thresholdMs = if (connected) IDLE_CONNECTED_TIMEOUT_MS else IDLE_DISCONNECTED_TIMEOUT_MS
        if (idleMs < thresholdMs) return false

        val _ = runCatching {
            Log.i(
                TAG,
                "MCP bridge idle for ${idleMs / 1_000L}s (connected=$connected); stopping foreground service to conserve dataSync quota.",
            )
        }
        shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true)
        return true
    }

    internal open fun stopForegroundNotification() {
        val _ = runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
    }

    internal open fun requestStopSelf() {
        stopSelf()
    }

    internal open fun requestStopSelf(startId: Int) {
        stopSelf(startId)
    }

    internal open fun setMcpEnabledPref(enabled: Boolean) {
        val _ = runCatching { Prefs(this).mcpEnabled = enabled }
    }

    internal open fun nowMs(): Long = System.currentTimeMillis()

    private fun stopServerAndRelay() {
        val _ = runCatching { relayClient?.close() }
        relayClient = null
        McpRuntime.updateRelayState(McpRelayConnectionState())
        val _ = runCatching { server?.close() }
        server = null
    }

    internal open fun resolveWifiIpv4Address(): String? {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
        val candidates = Collections.list(interfaces)
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { iface ->
                Collections.list(iface.inetAddresses)
                    .filterIsInstance<Inet4Address>()
                    .mapNotNull { addr -> addr.hostAddress?.let { iface.name to it } }
            }
        return selectWifiIpv4Address(candidates)
    }

    private fun startForegroundNow(text: String) {
        ensureNotificationChannel(this)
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

    internal open fun updateNotification(text: String) {
        val _ = runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(text))
        }
    }

    private fun notification(text: String): Notification {
        val localized = LocalizedContextProvider.wrap(this)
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
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setContentTitle(localized.getString(R.string.mcp_bridge_notification_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .addAction(
                android.R.drawable.ic_delete,
                localized.getString(R.string.mcp_bridge_action_kill_switch),
                killIntent,
            )
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "McpBridgeService"
        const val EXTRA_ENABLED = "mcp_enabled"
        const val EXTRA_LAN_ENABLED = "mcp_lan_enabled"
        const val EXTRA_SCOPE = "mcp_scope"
        const val EXTRA_PUBLIC_URL = "mcp_public_url"
        const val EXTRA_RELAY_URL = "mcp_relay_url"
        const val EXTRA_PORT = "mcp_port"
        const val ACTION_KILL_SWITCH = "app.linkpoint.viewer.action.MCP_KILL_SWITCH"
        internal const val IDLE_DISCONNECTED_TIMEOUT_MS = 15L * 60L * 1_000L
        internal const val IDLE_CONNECTED_TIMEOUT_MS = 60L * 60L * 1_000L
        private const val IDLE_WATCHDOG_CHECK_INTERVAL_MS = 60L * 1_000L
        private const val CHANNEL_ID = "mcp_bridge"
        private const val NOTIFICATION_ID = 3

        @Volatile
        internal var activeInstance: McpBridgeService? = null

        fun ensureNotificationChannel(context: Context) {
            val localized = LocalizedContextProvider.wrap(context)
            val manager = localized.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    localized.getString(R.string.mcp_bridge_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        fun refreshActiveNotification(context: Context) {
            val instance = activeInstance ?: return
            val localized = LocalizedContextProvider.wrap(context)
            val text = if (instance.killSwitchEngaged) {
                localized.getString(R.string.mcp_bridge_status_kill_switch_engaged)
            } else {
                when (val status = McpRuntime.status.value) {
                    is McpRuntimeStatus.Running -> formatModeLabel(
                        localized = localized,
                        accessScope = status.scope,
                        endpointUrl = status.endpointUrl,
                        activeRelayUrl = status.relayUrl,
                    )

                    McpRuntimeStatus.Starting -> localized.getString(
                        R.string.mcp_bridge_status_starting,
                        localizedScopeLabel(localized, McpAccessScope.LOOPBACK),
                    )

                    is McpRuntimeStatus.Failed -> status.message

                    McpRuntimeStatus.Stopped -> return
                }
            }
            instance.updateNotification(text)
        }

        internal fun localizedScopeLabel(context: Context, scope: McpAccessScope): String = when (scope) {
            McpAccessScope.LOOPBACK -> context.getString(R.string.mcp_bridge_scope_loopback)
            McpAccessScope.LAN -> context.getString(R.string.mcp_bridge_scope_lan)
            McpAccessScope.REMOTE_PUBLIC -> context.getString(R.string.mcp_bridge_scope_remote_public)
            McpAccessScope.INTERNET_RELAY -> context.getString(R.string.mcp_bridge_scope_internet_relay)
        }

        internal fun formatModeLabel(
            localized: Context,
            accessScope: McpAccessScope,
            endpointUrl: String,
            activeRelayUrl: String?,
        ): String = when (accessScope) {
            McpAccessScope.LOOPBACK -> localized.getString(R.string.mcp_bridge_mode_loopback, endpointUrl)

            McpAccessScope.LAN -> localized.getString(R.string.mcp_bridge_mode_lan, endpointUrl)

            McpAccessScope.REMOTE_PUBLIC -> localized.getString(R.string.mcp_bridge_mode_remote_public, endpointUrl)

            McpAccessScope.INTERNET_RELAY -> localized.getString(
                R.string.mcp_bridge_mode_internet_relay,
                activeRelayUrl ?: localized.getString(R.string.mcp_bridge_status_connecting),
            )
        }

        internal fun resolveBindAndAdvertisedHost(
            scope: McpAccessScope,
            noWifiErrorMessage: String = "",
            wifiIpv4Provider: () -> String?,
        ): Pair<String, String> = when (scope) {
            McpAccessScope.LOOPBACK,
            McpAccessScope.REMOTE_PUBLIC,
            McpAccessScope.INTERNET_RELAY,
            -> McpLocalServer.DEFAULT_LOOPBACK_HOST to McpLocalServer.DEFAULT_LOOPBACK_HOST

            McpAccessScope.LAN -> {
                val wifiIp = wifiIpv4Provider()?.takeIf { isPrivateLanAddress(it) }
                    ?: throw IllegalStateException(noWifiErrorMessage)
                wifiIp to wifiIp
            }
        }

        internal fun selectWifiIpv4Address(candidates: List<Pair<String, String>>): String? = candidates
            .firstOrNull { (ifaceName, host) ->
                isWifiInterfaceName(ifaceName) && isPrivateLanAddress(host)
            }
            ?.second

        private fun isWifiInterfaceName(name: String): Boolean = name.startsWith("wlan", ignoreCase = true) || name.startsWith("wifi", ignoreCase = true)

        private fun isPrivateLanAddress(host: String): Boolean {
            val octets = host.split('.').mapNotNull(String::toIntOrNull)
            if (octets.size != 4 || octets.any { it !in 0..255 }) return false
            return octets[0] == 10 ||
                (octets[0] == 172 && octets[1] in 16..31) ||
                (octets[0] == 192 && octets[1] == 168)
        }
    }
}
