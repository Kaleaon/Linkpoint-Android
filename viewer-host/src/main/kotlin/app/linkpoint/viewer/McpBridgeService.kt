package app.linkpoint.viewer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpUrlValidation
import app.linkpoint.core.mcp.McpUrlValidationReason
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Typed, locale-neutral failure reason for [McpRuntimeStatus.Failed]. */
sealed interface McpRuntimeFailureReason {
    data object BackgroundStartRestricted : McpRuntimeFailureReason

    data class ForegroundServiceStartFailed(val detail: String? = null) : McpRuntimeFailureReason

    data object SessionNotInitialized : McpRuntimeFailureReason

    data object NoWifiIpv4Address : McpRuntimeFailureReason

    data class InvalidEndpointUrl(val invalid: McpUrlValidation.Invalid) : McpRuntimeFailureReason

    data class ServerStartFailed(val detail: String? = null) : McpRuntimeFailureReason

    fun englishDiagnosticText(): String = when (this) {
        BackgroundStartRestricted -> ViewerHostStringKey.MCP_BRIDGE_ERROR_BACKGROUND_START.fallbackText

        is ForegroundServiceStartFailed -> detail?.takeIf { it.isNotBlank() }
            ?: ViewerHostStringKey.MCP_BRIDGE_ERROR_FOREGROUND_SERVICE_FAILED.fallbackText

        SessionNotInitialized -> ViewerHostStringKey.MCP_BRIDGE_ERROR_SESSION_NOT_INITIALIZED.fallbackText

        NoWifiIpv4Address -> ViewerHostStringKey.MCP_BRIDGE_ERROR_NO_WIFI_IPV4.fallbackText

        is InvalidEndpointUrl -> invalid.reason

        is ServerStartFailed -> detail?.takeIf { it.isNotBlank() }
            ?: ViewerHostStringKey.MCP_BRIDGE_ERROR_START_FAILED.fallbackText
    }
}

private class McpUrlValidationException(val invalid: McpUrlValidation.Invalid) : IllegalArgumentException(invalid.reason)

private class McpNoWifiIpv4Exception(message: String) : IllegalStateException(message)

/** Live runtime status of Linkpoint's embedded MCP Server. */
sealed interface McpRuntimeStatus {
    val wireName: String

    data object Stopped : McpRuntimeStatus {
        override val wireName: String get() = "Stopped"
    }

    data object Starting : McpRuntimeStatus {
        override val wireName: String get() = "Starting"
    }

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
    ) : McpRuntimeStatus {
        override val wireName: String get() = "Running"
    }

    data class Failed(val reason: McpRuntimeFailureReason) : McpRuntimeStatus {
        override val wireName: String get() = "Failed"

        /** English diagnostic fallback text for breadcrumbs and headless JVM tests. */
        val message: String
            get() = reason.englishDiagnosticText()
    }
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

    @Volatile var quickRoutineRunner: app.linkpoint.core.mcp.QuickRoutineRunner? = null

    @Volatile var routinesProvider: () -> List<app.linkpoint.core.mcp.QuickRoutine> = {
        app.linkpoint.core.mcp.BuiltInRoutines.ALL
    }

    @Volatile var appFunctionsEnabledProvider: () -> Boolean = { true }

    @Volatile var externalRoutineIntentEnabledProvider: () -> Boolean = { false }

    @Volatile var externalRoutineTriggerTokenProvider: () -> String = { "" }

    @Volatile var isSessionConnected: () -> Boolean = { false }

    fun updateStatus(next: McpRuntimeStatus) {
        _status.value = next
    }

    fun updateRelayState(next: McpRelayConnectionState) {
        _relayState.value = next
    }

    fun resetForTesting() {
        _status.value = McpRuntimeStatus.Stopped
        _relayState.value = McpRelayConnectionState()
        policyController = null
        sessionBridge = null
        quickRoutineRunner = null
        routinesProvider = { app.linkpoint.core.mcp.BuiltInRoutines.ALL }
        appFunctionsEnabledProvider = { true }
        externalRoutineIntentEnabledProvider = { false }
        externalRoutineTriggerTokenProvider = { "" }
        isSessionConnected = { false }
    }

    fun resolveDeviceTierDefaults(context: Context): DeviceTierDefaults = ViewerHostBridge.deviceTierDefaults(context)
        ?: DeviceTierDefaults.STANDARD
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
    data class StartRequest(
        val action: String?,
        val enabled: Boolean,
        val accessScope: McpAccessScope,
        val port: Int,
        val rawPublicUrl: String,
        val hasPublicUrlExtra: Boolean,
        val rawRelayUrl: String,
        val hasRelayUrlExtra: Boolean,
        val bearerToken: String,
        val relayToken: String,
    )

    open val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

    open val relayHandoverDebounceMs: Long = RELAY_HANDOVER_DEBOUNCE_MS

    private val serviceJob = SupervisorJob()
    private val serviceScope by lazy { CoroutineScope(serviceJob + ioDispatcher) }
    private val serverLock = Any()
    private val startupGeneration = AtomicLong(0L)

    @Volatile var server: McpLocalServer? = null

    @Volatile var relayClient: McpOkHttpRelayClient? = null

    @Volatile var relayNetworkMonitor: NetworkMonitor? = null

    @Volatile var relayConnectivityObserver: AndroidConnectivityObserver? = null

    @Volatile private var relayHandoverJob: Job? = null

    @Volatile private var relayOnlineJob: Job? = null

    @Volatile private var startupJob: Job? = null

    @Volatile private var isDestroyed = false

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

        val request = readStartRequest(intent)
        if (request.action == ACTION_KILL_SWITCH) {
            val bridge = McpRuntime.sessionBridge
            McpRuntime.policyController?.triggerKillSwitch(McpKillSwitchSource.NOTIFICATION) {
                bridge?.onKillSwitchTriggered()
            }
            killSwitchEngaged = true
            updateNotification(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_KILL_SWITCH_ENGAGED)))
            return START_NOT_STICKY
        }

        if (!request.enabled) {
            tryPromoteForegroundForStop(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_STOPPING)))
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = true, startId = startId)
            return START_NOT_STICKY
        }

        val policy = McpRuntime.policyController
        val bridge = McpRuntime.sessionBridge
        if (policy == null || bridge == null) {
            tryPromoteForegroundForStop(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_UNAVAILABLE)))
            McpRuntime.updateStatus(
                McpRuntimeStatus.Failed(McpRuntimeFailureReason.SessionNotInitialized),
            )
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
            return START_NOT_STICKY
        }

        persistStartPrefs(request)
        cancelStartupAndStopServerAndRelay()
        cancelIdleWatchdog()
        killSwitchEngaged = false
        activeInstance = this
        McpRuntime.updateStatus(McpRuntimeStatus.Starting)

        try {
            val scopeLabel = localizedScopeLabelSafe(request.accessScope)
            startForegroundNow(localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_STARTING), scopeLabel))
        } catch (e: Exception) {
            McpRuntime.updateStatus(
                McpRuntimeStatus.Failed(
                    McpRuntimeFailureReason.ServerStartFailed(detail = e.message?.takeIf { it.isNotBlank() }),
                ),
            )
            shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
            return START_NOT_STICKY
        }

        val accessScope = request.accessScope
        val port = request.port
        val rawPublicUrl = request.rawPublicUrl
        val rawRelayUrl = request.rawRelayUrl
        val token = request.bearerToken
        val relayToken = request.relayToken
        val generation = startupGeneration.incrementAndGet()

        startupJob = serviceScope.launch {
            try {
                var validatedPublicUrl: String? = null
                var publicHosts = emptySet<String>()
                if (accessScope == McpAccessScope.REMOTE_PUBLIC && rawPublicUrl.isNotBlank()) {
                    when (val check = McpRelayProtocol.validatePublicEndpointUrl(rawPublicUrl)) {
                        is McpUrlValidation.Invalid -> throw McpUrlValidationException(check)

                        is McpUrlValidation.Valid -> {
                            validatedPublicUrl = check.normalizedUrl
                            publicHosts = setOf(check.host)
                        }
                    }
                }

                val (advertisedHost, bindAddress) = resolveBindAndAdvertisedHost(
                    scope = accessScope,
                    noWifiErrorMessage = localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_NO_WIFI_IPV4)),
                ) {
                    resolveWifiIpv4Address()
                }
                ensureActive()

                val instance = createAndStartServer(
                    policy = policy,
                    bridge = bridge,
                    bearerToken = token,
                    advertisedHost = advertisedHost,
                    bindAddress = bindAddress,
                    port = port,
                    accessScope = accessScope,
                    allowedPublicHosts = publicHosts,
                    publicEndpointUrl = validatedPublicUrl,
                )
                val installed = synchronized(serverLock) {
                    if (!isActive || isDestroyed || startupGeneration.get() != generation) {
                        false
                    } else {
                        server = instance
                        true
                    }
                }
                if (!installed) {
                    val _ = runCatching { instance.close() }
                    return@launch
                }

                val ep = instance.endpoint
                var activeRelayUrl: String? = null
                if (accessScope == McpAccessScope.INTERNET_RELAY) {
                    val monitor = createRelayNetworkMonitor()
                    val observer = createRelayConnectivityObserver(monitor)
                    val lastDozeRecoveredGeneration = AtomicLong(Long.MIN_VALUE)
                    val relay = createRelayClient(
                        rawRelayUrl = rawRelayUrl,
                        relayRegistrationToken = relayToken,
                        mcpServer = instance,
                        clientToken = token,
                        isOnlineProvider = { monitor.isOnline.value },
                        onStateChanged = { st ->
                            McpRuntime.updateRelayState(st)
                            if (server != null) {
                                updateNotification(
                                    localizedString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_INTERNET_RELAY), localizedRelayStatusText(st)),
                                )
                            }
                        },
                    )
                    observer.onDozeExit = {
                        if (monitor.isOnline.value) {
                            lastDozeRecoveredGeneration.set(monitor.networkGeneration.value)
                            val currentRelay = synchronized(serverLock) {
                                if (isDestroyed || startupGeneration.get() != generation || relayClient !== relay) {
                                    null
                                } else {
                                    relay
                                }
                            }
                            if (currentRelay != null) {
                                val _ = serviceScope.launch {
                                    val stillCurrent = synchronized(serverLock) {
                                        !isDestroyed && startupGeneration.get() == generation && relayClient === currentRelay
                                    }
                                    if (stillCurrent) {
                                        currentRelay.onConnectivityRecovered()
                                    }
                                }
                            }
                        }
                    }
                    observer.start()
                    val relayInstalled = synchronized(serverLock) {
                        if (!isActive || isDestroyed || startupGeneration.get() != generation) {
                            false
                        } else {
                            relayNetworkMonitor = monitor
                            relayConnectivityObserver = observer
                            relayClient = relay
                            true
                        }
                    }
                    if (!relayInstalled) {
                        observer.onDozeExit = null
                        val _ = runCatching { observer.stop() }
                        val _ = runCatching { relay.close() }
                        return@launch
                    }
                    relay.start()
                    startRelayConnectivityCollectors(
                        monitor = monitor,
                        relay = relay,
                        generation = generation,
                        lastDozeRecoveredGeneration = lastDozeRecoveredGeneration,
                    )
                    activeRelayUrl = rawRelayUrl.trim()
                }
                val relayOffStatusText = if (accessScope != McpAccessScope.INTERNET_RELAY) {
                    localizedString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_OFF),
                        localizedScopeLabelSafe(accessScope),
                    )
                } else {
                    null
                }

                val lanFlag = accessScope == McpAccessScope.LAN || accessScope == McpAccessScope.REMOTE_PUBLIC
                val localUrl = if (accessScope == McpAccessScope.REMOTE_PUBLIC) {
                    "http://${ep.bindAddress}:${ep.port}/mcp"
                } else {
                    ep.mcpUrl
                }
                val runningStatus = McpRuntimeStatus.Running(
                    endpointUrl = ep.mcpUrl,
                    lanEnabled = lanFlag,
                    port = ep.port,
                    scope = accessScope,
                    localLoopbackUrl = localUrl,
                    publicEndpointUrl = validatedPublicUrl,
                    relayUrl = activeRelayUrl,
                    tlsEnabled = ep.tlsEnabled,
                    tlsCertFingerprintSha256 = ep.tlsCertSha256Fingerprint,
                )
                val modeLabel = formatModeLabelSafe(accessScope, ep.mcpUrl, activeRelayUrl)
                var previousWatchdog: Pair<ScheduledFuture<*>?, ScheduledExecutorService?>? = null
                val activated = synchronized(serverLock) {
                    if (!isActive || isDestroyed || startupGeneration.get() != generation || server !== instance) {
                        false
                    } else {
                        if (relayOffStatusText != null) {
                            McpRuntime.updateRelayState(
                                McpRelayConnectionState(
                                    statusText = relayOffStatusText,
                                    status = McpRelayStatus.Detail(relayOffStatusText),
                                ),
                            )
                        }
                        McpRuntime.updateStatus(runningStatus)
                        previousWatchdog = startIdleWatchdogLocked()
                        true
                    }
                }
                val displaced = previousWatchdog
                if (displaced != null) {
                    val _ = runCatching { displaced.first?.cancel(false) }
                    val _ = runCatching { displaced.second?.shutdown() }
                }
                if (!activated) {
                    return@launch
                }
                if (isActive && !isDestroyed && startupGeneration.get() == generation) {
                    updateNotification(modeLabel)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failureReason = when (e) {
                    is McpUrlValidationException -> McpRuntimeFailureReason.InvalidEndpointUrl(e.invalid)
                    is McpNoWifiIpv4Exception -> McpRuntimeFailureReason.NoWifiIpv4Address
                    else -> McpRuntimeFailureReason.ServerStartFailed(detail = e.message?.takeIf { it.isNotBlank() })
                }
                val shouldFail = synchronized(serverLock) {
                    if (!isActive || isDestroyed || startupGeneration.get() != generation) {
                        false
                    } else {
                        McpRuntime.updateStatus(McpRuntimeStatus.Failed(failureReason))
                        true
                    }
                }
                if (shouldFail) {
                    shutdownAndStop(clearEnabledPref = true, updateStatusToStopped = false, startId = startId)
                }
            }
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val tier = mapTrimMemoryLevel(level, resolveDeviceTierDefaults().tier) ?: return
        handleTrimMemory(tier)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        handleTrimMemory(MemoryTrimTier.AGGRESSIVE)
    }

    fun handleTrimMemory(tier: MemoryTrimTier) {
        val activeServer = server
        val activeRelay = relayClient
        if (activeServer == null && activeRelay == null) return
        activeServer?.trimMemory(tier)
        activeRelay?.trimMemory(tier)
        // Grid connectivity does not indicate MCP transport activity; offline clients
        // can still be using the explicitly enabled bridge. Memory trim only prunes
        // reclaimable transport resources, never disables the persisted preference.
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        killSwitchEngaged = false
        isDestroyed = true
        cancelStartupAndStopServerAndRelay()
        cancelIdleWatchdog()
        serviceJob.cancel()
        stopForegroundNotification()
        if (McpRuntime.status.value !is McpRuntimeStatus.Failed) {
            McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        }
        super.onDestroy()
    }

    private fun localizedString(@StringRes resId: Int, vararg formatArgs: Any): String {
        val localized = LocalizedContextProvider.wrap(this)
        return runCatching {
            if (formatArgs.isEmpty()) {
                localized.getString(resId)
            } else {
                localized.getString(resId, *formatArgs)
            }
        }.getOrNull().orEmpty()
    }

    private fun localizedRelayStatusText(state: McpRelayConnectionState): String = runCatching {
        localizedRelayStatusText(LocalizedContextProvider.wrap(this), state)
    }.getOrDefault(state.statusText)

    private fun localizedScopeLabelSafe(scope: McpAccessScope): String = runCatching { localizedScopeLabel(LocalizedContextProvider.wrap(this), scope) }
        .getOrNull()
        .orEmpty()

    open fun formatModeLabelSafe(
        accessScope: McpAccessScope,
        endpointUrl: String,
        activeRelayUrl: String?,
    ): String = runCatching {
        formatModeLabel(
            localized = LocalizedContextProvider.wrap(this),
            accessScope = accessScope,
            endpointUrl = endpointUrl,
            activeRelayUrl = activeRelayUrl,
        )
    }.getOrNull().orEmpty()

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
        cancelStartupAndStopServerAndRelay()
        cancelIdleWatchdog()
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

    private fun cancelStartupAndStopServerAndRelay() {
        val _ = startupGeneration.incrementAndGet()
        startupJob?.cancel()
        startupJob = null
        stopServerAndRelay()
    }

    private fun tryPromoteForegroundForStop(text: String) {
        val _ = runCatching { startForegroundNow(text) }
    }

    open fun readStartRequest(intent: Intent): StartRequest {
        val action = intent.action
        if (action == ACTION_KILL_SWITCH) {
            return StartRequest(
                action = action,
                enabled = true,
                accessScope = McpAccessScope.LOOPBACK,
                port = 0,
                rawPublicUrl = "",
                hasPublicUrlExtra = false,
                rawRelayUrl = "",
                hasRelayUrlExtra = false,
                bearerToken = "",
                relayToken = "",
            )
        }
        val prefs = Prefs(this)
        val enabled = intent.getBooleanExtra(EXTRA_ENABLED, prefs.mcpEnabled)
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
        val hasPublicUrlExtra = intent.hasExtra(EXTRA_PUBLIC_URL)
        val rawPublicUrl = intent.getStringExtra(EXTRA_PUBLIC_URL) ?: prefs.mcpPublicEndpointUrl
        val hasRelayUrlExtra = intent.hasExtra(EXTRA_RELAY_URL)
        val rawRelayUrl = intent.getStringExtra(EXTRA_RELAY_URL) ?: prefs.mcpRelayUrl
        return StartRequest(
            action = action,
            enabled = enabled,
            accessScope = accessScope,
            port = port,
            rawPublicUrl = rawPublicUrl,
            hasPublicUrlExtra = hasPublicUrlExtra,
            rawRelayUrl = rawRelayUrl,
            hasRelayUrlExtra = hasRelayUrlExtra,
            bearerToken = prefs.mcpBearerToken,
            relayToken = prefs.mcpRelayToken,
        )
    }

    open fun persistStartPrefs(request: StartRequest) {
        val _ = runCatching {
            val prefs = Prefs(this)
            prefs.mcpAccessScope = request.accessScope
            prefs.mcpPort = request.port
            if (request.hasPublicUrlExtra) prefs.mcpPublicEndpointUrl = request.rawPublicUrl
            if (request.hasRelayUrlExtra) prefs.mcpRelayUrl = request.rawRelayUrl
            prefs.mcpEnabled = true
        }
    }

    open fun createAndStartServer(
        policy: McpPolicyController,
        bridge: McpSessionBridge,
        bearerToken: String,
        advertisedHost: String,
        bindAddress: String,
        port: Int,
        accessScope: McpAccessScope,
        allowedPublicHosts: Set<String>,
        publicEndpointUrl: String?,
    ): McpLocalServer = McpLocalServer(
        policy = policy,
        bridge = bridge,
        bearerToken = bearerToken,
        advertisedHost = advertisedHost,
        bindAddress = bindAddress,
        port = port,
        accessScope = accessScope,
        allowedPublicHosts = allowedPublicHosts,
        publicEndpointUrl = publicEndpointUrl,
        deviceTier = resolveDeviceTierDefaults().tier,
    ).start()

    private fun startIdleWatchdogLocked(): Pair<ScheduledFuture<*>?, ScheduledExecutorService?> {
        val previous = idleWatchdogFuture to idleWatchdogExecutor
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
        return previous
    }

    private fun cancelIdleWatchdog() {
        val (future, executor) = synchronized(serverLock) {
            val f = idleWatchdogFuture
            val e = idleWatchdogExecutor
            idleWatchdogFuture = null
            idleWatchdogExecutor = null
            f to e
        }
        val _ = runCatching { future?.cancel(false) }
        val _ = runCatching { executor?.shutdown() }
    }

    fun hasActiveIdleWatchdog(): Boolean = synchronized(serverLock) {
        idleWatchdogExecutor?.let { !it.isShutdown } == true ||
            idleWatchdogFuture?.let { !it.isCancelled && !it.isDone } == true
    }

    /**
     * Checks whether the MCP bridge has been idle beyond its allowed foreground window and stops
     * the service proactively to preserve Android 15+'s `dataSync` foreground service quota.
     *
     * @return `true` if the service was stopped due to inactivity.
     */
    fun evaluateIdleWatchdogNow(): Boolean {
        val activeServer = server ?: return false
        val idleMs = (nowMs() - activeServer.lastActivityAtMs).coerceAtLeast(0L)
        val connected = runCatching { McpRuntime.isSessionConnected() }.getOrDefault(false)
        val thresholdMs = idleTimeoutMs(
            connected = connected,
            deviceTier = resolveDeviceTierDefaults().tier,
        )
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

    open fun stopForegroundNotification() {
        val _ = runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    open fun requestStopSelf() {
        stopSelf()
    }

    open fun requestStopSelf(startId: Int) {
        stopSelf(startId)
    }

    open fun setMcpEnabledPref(enabled: Boolean) {
        val _ = runCatching { Prefs(this).mcpEnabled = enabled }
    }

    open fun nowMs(): Long = System.currentTimeMillis()

    open fun resolveDeviceTierDefaults(): DeviceTierDefaults = runCatching {
        McpRuntime.resolveDeviceTierDefaults(this)
    }.getOrDefault(DeviceTierDefaults.STANDARD)

    open fun createRelayNetworkMonitor(): NetworkMonitor = BasicNetworkMonitor()

    open fun createRelayConnectivityObserver(
        networkMonitor: NetworkMonitor,
    ): AndroidConnectivityObserver = AndroidConnectivityObserver(this, networkMonitor)

    open fun createRelayClient(
        rawRelayUrl: String,
        relayRegistrationToken: String,
        mcpServer: McpLocalServer,
        clientToken: String?,
        isOnlineProvider: () -> Boolean,
        onStateChanged: (McpRelayConnectionState) -> Unit,
    ): McpOkHttpRelayClient = McpOkHttpRelayClient(
        rawRelayUrl = rawRelayUrl,
        relayRegistrationToken = relayRegistrationToken,
        mcpServer = mcpServer,
        clientToken = clientToken,
        onStateChanged = onStateChanged,
        isOnlineProvider = isOnlineProvider,
        deviceTier = resolveDeviceTierDefaults().tier,
    )

    private fun startRelayConnectivityCollectors(
        monitor: NetworkMonitor,
        relay: McpOkHttpRelayClient,
        generation: Long,
        lastDozeRecoveredGeneration: AtomicLong,
    ) {
        val initialGeneration = monitor.networkGeneration.value
        val handoverJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            monitor.networkGeneration
                .filter { gen -> gen > initialGeneration }
                .collectLatest { gen ->
                    if (relayHandoverDebounceMs > 0L) {
                        delay(relayHandoverDebounceMs)
                    }
                    if (!monitor.isOnline.value) return@collectLatest
                    if (gen <= lastDozeRecoveredGeneration.get()) return@collectLatest
                    val activeRelay = synchronized(serverLock) {
                        if (isDestroyed || startupGeneration.get() != generation || relayClient !== relay) {
                            null
                        } else {
                            relay
                        }
                    }
                    activeRelay?.onConnectivityRecovered()
                }
        }
        val onlineJob = serviceScope.launch(start = CoroutineStart.UNDISPATCHED) {
            monitor.isOnline
                .drop(1)
                .collect { online ->
                    if (!online) {
                        val activeRelay = synchronized(serverLock) {
                            if (isDestroyed || startupGeneration.get() != generation || relayClient !== relay) {
                                null
                            } else {
                                relay
                            }
                        }
                        activeRelay?.onConnectivityLost()
                    }
                }
        }
        val installed = synchronized(serverLock) {
            if (isDestroyed || startupGeneration.get() != generation || relayClient !== relay) {
                false
            } else {
                relayHandoverJob = handoverJob
                relayOnlineJob = onlineJob
                true
            }
        }
        if (!installed) {
            handoverJob.cancel()
            onlineJob.cancel()
        }
    }

    fun hasActiveRelayConnectivityObserver(): Boolean = synchronized(serverLock) {
        val observer = relayConnectivityObserver ?: return@synchronized false
        observer.isRegistered || observer.isDozeReceiverRegistered
    }

    fun hasActiveRelayConnectivityCollectors(): Boolean = synchronized(serverLock) {
        relayHandoverJob?.isActive == true || relayOnlineJob?.isActive == true
    }

    fun stopServerAndRelay() {
        val (activeRelay, activeServer, activeObserver, jobsToCancel) = synchronized(serverLock) {
            val r = relayClient
            val s = server
            val obs = relayConnectivityObserver
            val jobs = listOfNotNull(relayHandoverJob, relayOnlineJob)
            relayClient = null
            server = null
            relayConnectivityObserver = null
            relayNetworkMonitor = null
            relayHandoverJob = null
            relayOnlineJob = null
            StopRelayBundle(r, s, obs, jobs)
        }
        for (job in jobsToCancel) {
            val _ = runCatching { job.cancel() }
        }
        activeObserver?.onDozeExit = null
        val _ = runCatching { activeObserver?.stop() }
        val _ = runCatching { activeRelay?.close() }
        McpRuntime.updateRelayState(McpRelayConnectionState())
        val _ = runCatching { activeServer?.close() }
    }

    private data class StopRelayBundle(
        val relay: McpOkHttpRelayClient?,
        val server: McpLocalServer?,
        val observer: AndroidConnectivityObserver?,
        val jobs: List<Job>,
    )

    open fun resolveWifiIpv4Address(): String? {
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

    open fun startForegroundNow(text: String) {
        ensureNotificationChannel(this)
        startForeground(
            NOTIFICATION_ID,
            notification(text),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    open fun updateNotification(text: String) {
        val _ = runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(text))
        }
    }

    private fun notification(text: String): Notification {
        val localized = LocalizedContextProvider.wrap(this)
        val openApp = PendingIntent.getActivity(
            this,
            10,
            ViewerHostBridge.mainActivityIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val killIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, McpBridgeService::class.java).setAction(ACTION_KILL_SWITCH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(localized, CHANNEL_ID)
            .setContentTitle(localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_NOTIFICATION_TITLE)))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(openApp)
            .addAction(
                android.R.drawable.ic_delete,
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ACTION_KILL_SWITCH)),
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
        const val IDLE_DISCONNECTED_TIMEOUT_MS = 15L * 60L * 1_000L
        const val IDLE_CONNECTED_TIMEOUT_MS = 60L * 60L * 1_000L
        const val CONSTRAINED_IDLE_DISCONNECTED_TIMEOUT_MS = 5L * 60L * 1_000L
        const val CONSTRAINED_IDLE_CONNECTED_TIMEOUT_MS = 20L * 60L * 1_000L
        const val RELAY_HANDOVER_DEBOUNCE_MS = 300L

        fun idleTimeoutMs(
            connected: Boolean,
            deviceTier: DeviceTier,
        ): Long = when (deviceTier) {
            DeviceTier.CONSTRAINED -> {
                if (connected) CONSTRAINED_IDLE_CONNECTED_TIMEOUT_MS else CONSTRAINED_IDLE_DISCONNECTED_TIMEOUT_MS
            }

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> if (connected) IDLE_CONNECTED_TIMEOUT_MS else IDLE_DISCONNECTED_TIMEOUT_MS
        }
        private const val IDLE_WATCHDOG_CHECK_INTERVAL_MS = 60L * 1_000L
        private const val CHANNEL_ID = "mcp_bridge"
        private const val NOTIFICATION_ID = 3

        @Volatile
        var activeInstance: McpBridgeService? = null

        fun ensureNotificationChannel(context: Context) {
            val localized = LocalizedContextProvider.wrap(context)
            val manager = localized.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_NOTIFICATION_CHANNEL)),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        fun refreshActiveNotification(context: Context) {
            val instance = activeInstance ?: return
            val localized = LocalizedContextProvider.wrap(context)
            val text = if (instance.killSwitchEngaged) {
                localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_KILL_SWITCH_ENGAGED))
            } else {
                when (val status = McpRuntime.status.value) {
                    is McpRuntimeStatus.Running -> formatModeLabel(
                        localized = localized,
                        accessScope = status.scope,
                        endpointUrl = status.endpointUrl,
                        activeRelayUrl = status.relayUrl,
                    )

                    McpRuntimeStatus.Starting -> localized.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_STARTING),
                        localizedScopeLabel(localized, McpAccessScope.LOOPBACK),
                    )

                    is McpRuntimeStatus.Failed -> localizedFailureReason(localized, status.reason)

                    McpRuntimeStatus.Stopped -> return
                }
            }
            instance.updateNotification(text)
        }

        /** Localized user-facing error text for a typed [McpRuntimeFailureReason]. */
        fun localizedFailureReason(
            context: Context,
            reason: McpRuntimeFailureReason,
        ): String = when (reason) {
            McpRuntimeFailureReason.BackgroundStartRestricted ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_BACKGROUND_START))

            is McpRuntimeFailureReason.ForegroundServiceStartFailed ->
                reason.detail?.takeIf { it.isNotBlank() }
                    ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_FOREGROUND_SERVICE_FAILED))

            McpRuntimeFailureReason.SessionNotInitialized ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_SESSION_NOT_INITIALIZED))

            McpRuntimeFailureReason.NoWifiIpv4Address ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_NO_WIFI_IPV4))

            is McpRuntimeFailureReason.InvalidEndpointUrl ->
                localizedUrlValidationReason(context, reason.invalid)

            is McpRuntimeFailureReason.ServerStartFailed ->
                reason.detail?.takeIf { it.isNotBlank() }
                    ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_ERROR_START_FAILED))
        }

        fun localizedRelayStatusText(context: Context, state: McpRelayConnectionState): String = when (val status = state.status) {
            // A custom statusText with no typed status (test seams) wins over the Off label.
            McpRelayStatus.Off ->
                if (state.statusText == McpRelayStatus.Off.englishText()) {
                    context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_OFF))
                } else {
                    state.statusText
                }

            McpRelayStatus.Connecting -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_CONNECTING))

            McpRelayStatus.Connected -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_CONNECTED))

            McpRelayStatus.Disconnected -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_DISCONNECTED))

            McpRelayStatus.WaitingForNetwork ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_WAITING_FOR_NETWORK))

            is McpRelayStatus.ClosedRetry -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_CLOSED_RETRY),
                status.code,
                status.delaySec,
            )

            is McpRelayStatus.ReconnectingRetry -> context.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_STATUS_RECONNECTING_RETRY),
                status.detail,
                status.delaySec,
            )

            McpRelayStatus.TokenTooShort ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_TOKEN_TOO_SHORT))

            McpRelayStatus.TokenMatchesBearer ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_TOKEN_MATCHES_BEARER))

            is McpRelayStatus.Validation -> localizedUrlValidationReason(context, status.invalid)

            is McpRelayStatus.Detail -> status.text
        }

        /** Localized text for a core MCP URL validation failure; English seam is [McpUrlValidation.Invalid.reason]. */
        fun localizedUrlValidationReason(
            context: Context,
            invalid: McpUrlValidation.Invalid,
        ): String = when (invalid.kind) {
            McpUrlValidationReason.RELAY_EMPTY ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_EMPTY))

            McpUrlValidationReason.RELAY_MALFORMED ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_MALFORMED))

            McpUrlValidationReason.RELAY_SCHEME ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_SCHEME))

            McpUrlValidationReason.RELAY_CREDENTIALS ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_CREDENTIALS))

            McpUrlValidationReason.RELAY_HOST_MISSING ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_HOST_MISSING))

            McpUrlValidationReason.RELAY_PLAIN_WS ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_RELAY_PLAIN_WS))

            McpUrlValidationReason.PUBLIC_EMPTY ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_EMPTY))

            McpUrlValidationReason.PUBLIC_MALFORMED ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_MALFORMED))

            McpUrlValidationReason.PUBLIC_SCHEME ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_SCHEME))

            McpUrlValidationReason.PUBLIC_CREDENTIALS ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_CREDENTIALS))

            McpUrlValidationReason.PUBLIC_HOST_MISSING ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_HOST_MISSING))

            McpUrlValidationReason.PUBLIC_PLAIN_HTTP ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_PUBLIC_PLAIN_HTTP))

            McpUrlValidationReason.BLOCKED_METADATA_HOST ->
                context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_BLOCKED_METADATA_HOST))

            McpUrlValidationReason.BLOCKED_NON_PUBLIC_HOST ->
                invalid.detail?.let { detail ->
                    context.getString(
                        ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_BLOCKED_NON_PUBLIC_HOST_DETAIL),
                        detail,
                    )
                } ?: context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_RELAY_VALIDATION_BLOCKED_NON_PUBLIC_HOST))

            null -> invalid.reason
        }

        fun localizedScopeLabel(context: Context, scope: McpAccessScope): String = when (scope) {
            McpAccessScope.LOOPBACK -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_SCOPE_LOOPBACK))
            McpAccessScope.LAN -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_SCOPE_LAN))
            McpAccessScope.REMOTE_PUBLIC -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_SCOPE_REMOTE_PUBLIC))
            McpAccessScope.INTERNET_RELAY -> context.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_SCOPE_INTERNET_RELAY))
        }

        fun formatModeLabel(
            localized: Context,
            accessScope: McpAccessScope,
            endpointUrl: String,
            activeRelayUrl: String?,
        ): String = when (accessScope) {
            McpAccessScope.LOOPBACK -> localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_MODE_LOOPBACK), endpointUrl)

            McpAccessScope.LAN -> localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_MODE_LAN), endpointUrl)

            McpAccessScope.REMOTE_PUBLIC -> localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_MODE_REMOTE_PUBLIC), endpointUrl)

            McpAccessScope.INTERNET_RELAY -> localized.getString(
                ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_MODE_INTERNET_RELAY),
                activeRelayUrl ?: localized.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.MCP_BRIDGE_STATUS_CONNECTING)),
            )
        }

        fun resolveBindAndAdvertisedHost(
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
                    ?: throw McpNoWifiIpv4Exception(noWifiErrorMessage)
                wifiIp to wifiIp
            }
        }

        fun selectWifiIpv4Address(candidates: List<Pair<String, String>>): String? = candidates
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
