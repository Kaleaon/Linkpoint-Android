package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpRelayFrameOutcome
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpUrlValidation
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

/**
 * Typed relay status so consumers can localize it; the relay client has no
 * Context. [englishText] preserves the historical English [McpRelayConnectionState.statusText]
 * seam for tests/logs. [Detail] carries an already-formatted, pre-localized
 * message (the off-scope label) shown as-is.
 */
sealed interface McpRelayStatus {
    fun englishText(): String

    data object Off : McpRelayStatus {
        override fun englishText(): String = "Off"
    }

    data object Connecting : McpRelayStatus {
        override fun englishText(): String = "Connecting to internet relay\u2026"
    }

    data object Connected : McpRelayStatus {
        override fun englishText(): String = "Connected via encrypted WSS relay"
    }

    data object Disconnected : McpRelayStatus {
        override fun englishText(): String = "Disconnected"
    }

    data object WaitingForNetwork : McpRelayStatus {
        override fun englishText(): String = "Offline \u00b7 waiting for network"
    }

    data class ClosedRetry(val code: Int, val delaySec: Long) : McpRelayStatus {
        override fun englishText(): String = "Relay closed ($code) \u00b7 retry in ${delaySec}s"
    }

    data class ReconnectingRetry(val detail: String, val delaySec: Long) : McpRelayStatus {
        override fun englishText(): String = "Reconnecting ($detail)\u2026 \u00b7 retry in ${delaySec}s"
    }

    data object TokenTooShort : McpRelayStatus {
        override fun englishText(): String = "Relay registration token must be at least 16 characters."
    }

    data object TokenMatchesBearer : McpRelayStatus {
        override fun englishText(): String = "Relay registration token must be separate from the local MCP Bearer token."
    }

    data class Validation(val invalid: McpUrlValidation.Invalid) : McpRelayStatus {
        override fun englishText(): String = invalid.reason
    }

    data class Detail(val text: String) : McpRelayStatus {
        override fun englishText(): String = text
    }
}

/** Live connection state for Linkpoint's outbound Internet WSS MCP Relay client. */
data class McpRelayConnectionState(
    val active: Boolean = false,
    val connected: Boolean = false,
    val relayUrl: String = "",
    val statusText: String = "Off",
    val status: McpRelayStatus = McpRelayStatus.Off,
)

/**
 * Outbound authenticated `wss://` WebSocket client bridging remote MCP JSON-RPC 2.0 requests
 * from the internet through Linkpoint's [McpLocalServer] without needing router port-forwarding.
 *
 * Security invariants:
 * - Validates relay URL via [McpRelayProtocol.validateRelayUrl] with [endpointPolicy]
 *   (requires `wss://` and globally routable hosts under [EndpointPolicy.PUBLIC_ONLY])
 * - Disables automatic HTTP/SSL redirects and enforces [endpointPolicy] via DNS pinning
 *   and connected peer-IP validation in [defaultClient]
 * - Authenticates WebSocket handshake with a dedicated [relayRegistrationToken] (never `mcpBearerToken`)
 *   without ever logging credentials
 * - Relay authenticates the per-enable client token at upgrade (hash registered via header)
 * - Dispatches incoming frames off the OkHttp callback thread onto a bounded worker pool
 *   so interactive approval waits never stall keepalive pings
 */
class McpOkHttpRelayClient(
    private val rawRelayUrl: String,
    private val relayRegistrationToken: String,
    private val mcpServer: McpLocalServer,
    private val clientToken: String? = null,
    private val onStateChanged: (McpRelayConnectionState) -> Unit,
    private val endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    webSocketFactory: WebSocket.Factory? = null,
    reconnectScheduler: ScheduledExecutorService? = null,
    private val isOnlineProvider: () -> Boolean = { true },
    val deviceTier: DeviceTier = DeviceTier.STANDARD,
    workerKeepAliveMs: Long = WORKER_KEEP_ALIVE_MS,
) : Closeable {
    val ownedHttpClient: OkHttpClient? =
        if (webSocketFactory == null) defaultClient(endpointPolicy, deviceTier) else null
    private val effectiveWebSocketFactory: WebSocket.Factory = webSocketFactory ?: checkNotNull(ownedHttpClient)
    private val closed = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)
    val workerPool: ThreadPoolExecutor = ThreadPoolExecutor(
        workerThreadsFor(deviceTier),
        workerThreadsFor(deviceTier),
        workerKeepAliveMs.coerceAtLeast(1L),
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(maxQueuedFramesFor(deviceTier)),
        { r -> Thread(r, "linkpoint-mcp-relay-worker").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    ).apply {
        allowCoreThreadTimeOut(true)
    }
    private val ownedReconnectScheduler: ScheduledExecutorService? = if (reconnectScheduler == null) {
        Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "linkpoint-mcp-relay-retry").apply { isDaemon = true }
        }
    } else {
        null
    }
    private val effectiveReconnectScheduler: ScheduledExecutorService =
        reconnectScheduler ?: checkNotNull(ownedReconnectScheduler)
    private val stateLock = Any()

    @Volatile private var activeSocket: WebSocket? = null

    private var dialGeneration: Long = 0L
    private var activeGeneration: Long = 0L
    private var pendingReconnect: ScheduledFuture<*>? = null
    private var reconnectScheduled: Boolean = false
    private var reconnectGeneration: Long = 0L

    @Volatile private var validatedUrl: String = ""

    fun start() {
        val trimmedRelayToken = relayRegistrationToken.trim()
        if (trimmedRelayToken.length < 16) {
            val reason = McpRelayStatus.TokenTooShort.englishText()
            onStateChanged(
                McpRelayConnectionState(
                    active = false,
                    connected = false,
                    relayUrl = rawRelayUrl,
                    statusText = reason,
                    status = McpRelayStatus.TokenTooShort,
                ),
            )
            throw IllegalArgumentException(reason)
        }
        if (mcpServer.matchesBearerToken(trimmedRelayToken)) {
            val reason = McpRelayStatus.TokenMatchesBearer.englishText()
            onStateChanged(
                McpRelayConnectionState(
                    active = false,
                    connected = false,
                    relayUrl = rawRelayUrl,
                    statusText = reason,
                    status = McpRelayStatus.TokenMatchesBearer,
                ),
            )
            throw IllegalArgumentException(reason)
        }
        when (val validation = McpRelayProtocol.validateRelayUrl(rawRelayUrl, endpointPolicy)) {
            is McpUrlValidation.Invalid -> {
                onStateChanged(
                    McpRelayConnectionState(
                        active = false,
                        connected = false,
                        relayUrl = rawRelayUrl,
                        statusText = validation.reason,
                        status = McpRelayStatus.Validation(validation),
                    ),
                )
                throw IllegalArgumentException(validation.reason)
            }

            is McpUrlValidation.Valid -> {
                validatedUrl = validation.normalizedUrl
                dial()
            }
        }
    }

    fun buildHandshakeRequest(url: String): Request {
        val trimmedRelayToken = relayRegistrationToken.trim()
        require(trimmedRelayToken.length >= 16) { "Relay registration token must be at least 16 characters." }
        require(!mcpServer.matchesBearerToken(trimmedRelayToken)) {
            "Relay registration token must be separate from the local MCP Bearer token."
        }
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $trimmedRelayToken")
            .header("X-Linkpoint-Mcp-Protocol", app.linkpoint.core.mcp.McpCatalog.PROTOCOL_VERSION)
        // Shared relay spec: register the per-enable client token's
        // hash so an agent pasting Joe's block can authenticate to
        // the relay with that token. Only the hash leaves the phone.
        val trimmedClientToken = clientToken?.trim().orEmpty()
        if (trimmedClientToken.length >= 16) {
            val hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(trimmedClientToken.toByteArray(Charsets.UTF_8))
                .toHexString()
            builder.header("X-MCP-Client-Token-Hash", hash)
        }
        return builder.build()
    }

    private fun isCurrentSocket(generation: Long, webSocket: WebSocket): Boolean = synchronized(stateLock) {
        if (closed.get() || activeGeneration != generation) return@synchronized false
        val current = activeSocket
        if (current == null) {
            // Callback arrived on this generation before newWebSocket() returned;
            // bind activeSocket now so subsequent checks match this exact instance.
            activeSocket = webSocket
            return@synchronized true
        }
        current === webSocket
    }

    private fun releaseActiveSocket(generation: Long, webSocket: WebSocket): Boolean = synchronized(stateLock) {
        if (closed.get() || activeGeneration != generation) return@synchronized false
        val current = activeSocket
        if (current != null && current !== webSocket) return@synchronized false
        activeSocket = null
        activeGeneration = 0L
        true
    }

    private fun isOnlineNow(): Boolean = runCatching { isOnlineProvider() }.getOrDefault(true)

    private fun emitWaitingForNetwork() {
        if (closed.get()) return
        onStateChanged(
            McpRelayConnectionState(
                active = true,
                connected = false,
                relayUrl = validatedUrl,
                statusText = McpRelayStatus.WaitingForNetwork.englishText(),
                status = McpRelayStatus.WaitingForNetwork,
            ),
        )
    }

    /**
     * Recovers the outbound relay after a validated network handover or Android Doze exit.
     * Cancels any pending retry timer, resets reconnect backoff to zero, evicts idle connections
     * from [ownedHttpClient], cancels any stalled socket without sending `mcp_revoke`, and
     * dials immediately when online.
     */
    fun onConnectivityRecovered() {
        if (closed.get() || validatedUrl.isBlank() || !isOnlineNow()) return
        val stalledSocket: WebSocket?
        val cancelledReconnect: ScheduledFuture<*>?
        synchronized(stateLock) {
            if (closed.get() || validatedUrl.isBlank()) return
            dialGeneration++
            activeGeneration = 0L
            reconnectGeneration++
            reconnectScheduled = false
            cancelledReconnect = pendingReconnect
            pendingReconnect = null
            stalledSocket = activeSocket
            activeSocket = null
            reconnectAttempt.set(0)
        }
        val _ = runCatching { cancelledReconnect?.cancel(false) }
        // Cancel rather than graceful close so a half-open socket after handover/Doze
        // aborts immediately without sending mcp_revoke.
        if (stalledSocket != null) {
            val _ = runCatching { stalledSocket.cancel() }
        }
        ownedHttpClient?.let { client ->
            val _ = runCatching { client.connectionPool.evictAll() }
        }
        if (closed.get() || !isOnlineNow()) return
        dial()
    }

    /**
     * Pauses relay retries when internet connectivity is lost. Cancels any pending retry timer
     * and aborts any half-open socket without sending `mcp_revoke`.
     */
    fun onConnectivityLost() {
        if (closed.get() || validatedUrl.isBlank()) return
        val stalledSocket: WebSocket?
        val cancelledReconnect: ScheduledFuture<*>?
        synchronized(stateLock) {
            if (closed.get() || validatedUrl.isBlank()) return
            dialGeneration++
            activeGeneration = 0L
            reconnectGeneration++
            reconnectScheduled = false
            cancelledReconnect = pendingReconnect
            pendingReconnect = null
            stalledSocket = activeSocket
            activeSocket = null
        }
        val _ = runCatching { cancelledReconnect?.cancel(false) }
        if (stalledSocket != null) {
            val _ = runCatching { stalledSocket.cancel() }
        }
        emitWaitingForNetwork()
    }

    private fun dial() {
        if (!isOnlineNow()) {
            val cancelledReconnect: ScheduledFuture<*>?
            synchronized(stateLock) {
                if (closed.get()) return
                reconnectGeneration++
                reconnectScheduled = false
                cancelledReconnect = pendingReconnect
                pendingReconnect = null
            }
            val _ = runCatching { cancelledReconnect?.cancel(false) }
            emitWaitingForNetwork()
            return
        }
        val generation: Long
        val previousSocket: WebSocket?
        val cancelledReconnect: ScheduledFuture<*>?
        synchronized(stateLock) {
            if (closed.get()) return
            generation = ++dialGeneration
            activeGeneration = generation
            reconnectGeneration++
            reconnectScheduled = false
            cancelledReconnect = pendingReconnect
            pendingReconnect = null
            previousSocket = activeSocket
            activeSocket = null
        }
        val _ = runCatching { cancelledReconnect?.cancel(false) }
        if (previousSocket != null) {
            val _ = runCatching { previousSocket.close(1000, "Superseded") }
        }
        if (closed.get()) return
        onStateChanged(
            McpRelayConnectionState(
                active = true,
                connected = false,
                relayUrl = validatedUrl,
                statusText = McpRelayStatus.Connecting.englishText(),
                status = McpRelayStatus.Connecting,
            ),
        )
        if (closed.get()) return
        val request = buildHandshakeRequest(validatedUrl)
        val newSocket = effectiveWebSocketFactory.newWebSocket(
            request,
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!isCurrentSocket(generation, webSocket)) {
                        val closeReason = if (closed.get()) "Service stopped" else "Superseded"
                        val _ = runCatching { webSocket.close(1000, closeReason) }
                        return
                    }
                    reconnectAttempt.set(0)
                    onStateChanged(
                        McpRelayConnectionState(
                            active = true,
                            connected = true,
                            relayUrl = validatedUrl,
                            statusText = McpRelayStatus.Connected.englishText(),
                            status = McpRelayStatus.Connected,
                        ),
                    )
                    // Send hello frame without credentials (registration verified at upgrade; requests verified per-envelope)
                    if (isCurrentSocket(generation, webSocket)) {
                        val _ = runCatching {
                            webSocket.send(
                                """{"type":"linkpoint_ready","protocolVersion":"${app.linkpoint.core.mcp.McpCatalog.PROTOCOL_VERSION}"}""",
                            )
                        }
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (!isCurrentSocket(generation, webSocket)) return
                    if (McpRelayProtocol.exceedsUtf8ByteLimit(text, McpRelayProtocol.MAX_RELAY_FRAME_BYTES)) {
                        if (isCurrentSocket(generation, webSocket)) {
                            val _ = runCatching { webSocket.send(McpRelayProtocol.FRAME_TOO_LARGE_ERROR_JSON) }
                        }
                        return
                    }
                    // Relay control frames (e.g. {"type":"relay_peer",...} peer
                    // connect/disconnect notices) are not JSON-RPC: consume them here
                    // instead of forwarding to the dispatcher, which answered -32600.
                    if (isRelayControlFrame(text)) return
                    try {
                        workerPool.execute {
                            if (!isCurrentSocket(generation, webSocket)) return@execute
                            val outcome = McpRelayProtocol.handleIncomingRelayFrame(
                                rawText = text,
                                server = mcpServer,
                                // Relay already authenticated the per-enable client
                                // token at upgrade; direct JSON-RPC frames per the
                                // shared block spec. Envelopes still accepted.
                                // Without a registered client token there is no
                                // authenticated client, so raw frames stay rejected
                                // and only bearer envelopes are honoured.
                                allowUnenvelopedOnAuthenticatedSocket =
                                (clientToken?.trim()?.length ?: 0) >= 16,
                                defaultClientName = "Internet WSS Relay",
                            )
                            if (!isCurrentSocket(generation, webSocket)) return@execute
                            when (outcome) {
                                is McpRelayFrameOutcome.ReplyText -> {
                                    val _ = runCatching { webSocket.send(outcome.text) }
                                }

                                is McpRelayFrameOutcome.Rejected -> {
                                    outcome.errorResponseText?.let { err ->
                                        val _ = runCatching { webSocket.send(err) }
                                    }
                                }

                                McpRelayFrameOutcome.NoReply -> Unit
                            }
                        }
                    } catch (_: RejectedExecutionException) {
                        if (isCurrentSocket(generation, webSocket)) {
                            val _ = runCatching { webSocket.send(SERVER_BUSY_ERROR_JSON) }
                        }
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    val _ = runCatching { webSocket.close(1000, null) }
                    if (!releaseActiveSocket(generation, webSocket)) return
                    scheduleReconnect { delaySec -> McpRelayStatus.ClosedRetry(code, delaySec) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!releaseActiveSocket(generation, webSocket)) return
                    scheduleReconnect { delaySec -> McpRelayStatus.ClosedRetry(code, delaySec) }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!releaseActiveSocket(generation, webSocket)) return
                    val codeMsg = response?.code?.let { "HTTP $it" } ?: (t::class.simpleName ?: "Network error")
                    val _ = runCatching { Log.w(TAG, "MCP relay connection interrupted: $codeMsg") }
                    scheduleReconnect { delaySec -> McpRelayStatus.ReconnectingRetry(codeMsg, delaySec) }
                }
            },
        )
        val closeReason = synchronized(stateLock) {
            if (closed.get()) {
                "Service stopped"
            } else if (activeGeneration != generation) {
                "Superseded"
            } else {
                activeSocket = newSocket
                null
            }
        }
        if (closeReason != null) {
            val _ = runCatching { newSocket.close(1000, closeReason) }
        }
    }

    private fun scheduleReconnect(statusForDelay: (Long) -> McpRelayStatus) {
        if (!isOnlineNow()) {
            val cancelledReconnect: ScheduledFuture<*>?
            synchronized(stateLock) {
                if (closed.get()) return
                reconnectGeneration++
                reconnectScheduled = false
                cancelledReconnect = pendingReconnect
                pendingReconnect = null
            }
            val _ = runCatching { cancelledReconnect?.cancel(false) }
            emitWaitingForNetwork()
            return
        }
        val delaySec: Long
        val status: McpRelayStatus
        val scheduledGen: Long
        synchronized(stateLock) {
            if (closed.get()) return
            val existing = pendingReconnect
            if (reconnectScheduled || (existing != null && !existing.isDone && !existing.isCancelled)) {
                return
            }
            reconnectScheduled = true
            scheduledGen = ++reconnectGeneration
            val attempt = reconnectAttempt.incrementAndGet().coerceAtMost(5)
            delaySec = (1L shl (attempt - 1)).coerceIn(2L, 30L)
            status = statusForDelay(delaySec)
        }
        onStateChanged(
            McpRelayConnectionState(
                active = true,
                connected = false,
                relayUrl = validatedUrl,
                statusText = status.englishText(),
                status = status,
            ),
        )
        if (closed.get()) {
            synchronized(stateLock) {
                if (reconnectGeneration == scheduledGen) {
                    reconnectScheduled = false
                    pendingReconnect = null
                }
            }
            return
        }
        val future = runCatching {
            effectiveReconnectScheduler.schedule(
                {
                    val shouldDial = synchronized(stateLock) {
                        if (closed.get() || reconnectGeneration != scheduledGen) {
                            false
                        } else {
                            reconnectScheduled = false
                            pendingReconnect = null
                            true
                        }
                    }
                    if (shouldDial) {
                        dial()
                    }
                },
                delaySec,
                TimeUnit.SECONDS,
            )
        }.getOrNull()
        if (future == null) {
            synchronized(stateLock) {
                if (reconnectGeneration == scheduledGen) {
                    reconnectScheduled = false
                    pendingReconnect = null
                }
            }
            return
        }
        val shouldCancel = synchronized(stateLock) {
            if (closed.get() || reconnectGeneration != scheduledGen) {
                true
            } else {
                if (reconnectScheduled) {
                    pendingReconnect = future
                }
                false
            }
        }
        if (shouldCancel) {
            val _ = runCatching { future.cancel(false) }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val socketToClose: WebSocket?
        val reconnectToCancel: ScheduledFuture<*>?
        synchronized(stateLock) {
            dialGeneration++
            activeGeneration = 0L
            reconnectGeneration++
            reconnectScheduled = false
            reconnectToCancel = pendingReconnect
            pendingReconnect = null
            socketToClose = activeSocket
            activeSocket = null
        }
        val _ = runCatching { reconnectToCancel?.cancel(false) }
        // Toggle-off revocation: tell the relay to drop the pinned
        // hashes and any connected agent before disconnecting.
        if (socketToClose != null) {
            val _ = runCatching { socketToClose.send("{\"type\":\"mcp_revoke\"}") }
            val _ = runCatching { socketToClose.close(1000, "Stopped") }
        }
        ownedReconnectScheduler?.let { scheduler ->
            val _ = runCatching { scheduler.shutdownNow() }
        }
        val _ = runCatching { workerPool.shutdownNow() }
        ownedHttpClient?.let { client ->
            val _ = runCatching { client.dispatcher.executorService.shutdown() }
            val _ = runCatching { client.connectionPool.evictAll() }
        }
        onStateChanged(
            McpRelayConnectionState(
                active = false,
                connected = false,
                relayUrl = validatedUrl,
                statusText = McpRelayStatus.Disconnected.englishText(),
                status = McpRelayStatus.Disconnected,
            ),
        )
    }

    /**
     * Evicts idle connections from the owned OkHttp connection pool under memory pressure while
     * leaving any active WebSocket session untouched.
     */
    fun trimMemory(tier: MemoryTrimTier) {
        val _ = tier
        val _ = runCatching { ownedHttpClient?.connectionPool?.evictAll() }
    }

    companion object {
        private const val TAG = "McpOkHttpRelay"
        const val CONSTRAINED_WORKER_THREADS = 2
        const val WORKER_THREADS = 4
        const val CONSTRAINED_MAX_QUEUED_FRAMES = 8
        const val MAX_QUEUED_FRAMES = 16
        const val WORKER_KEEP_ALIVE_MS = 30_000L
        const val CONSTRAINED_PING_INTERVAL_SECONDS = 60L
        const val STANDARD_PING_INTERVAL_SECONDS = 25L
        const val SERVER_BUSY_ERROR_JSON =
            """{"jsonrpc":"2.0","id":null,"error":{"code":-32000,"message":"Server busy: too many pending relay requests"}}"""

        fun workerThreadsFor(deviceTier: DeviceTier): Int = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED_WORKER_THREADS

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> WORKER_THREADS
        }

        fun maxQueuedFramesFor(deviceTier: DeviceTier): Int = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED_MAX_QUEUED_FRAMES

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> MAX_QUEUED_FRAMES
        }

        fun pingIntervalSecondsFor(deviceTier: DeviceTier): Long = when (deviceTier) {
            DeviceTier.CONSTRAINED -> CONSTRAINED_PING_INTERVAL_SECONDS

            DeviceTier.STANDARD,
            DeviceTier.HIGH_END,
            -> STANDARD_PING_INTERVAL_SECONDS
        }

        /**
         * True for non-JSON-RPC relay control frames: a JSON object carrying a `type`
         * discriminator but no `jsonrpc`/`method` (direct JSON-RPC), no `payload`
         * (bearer envelope), and no `bearerToken`. `ping` is excluded because the core
         * relay protocol answers it with `pong`.
         */
        fun isRelayControlFrame(rawText: String): Boolean {
            if (McpRelayProtocol.exceedsUtf8ByteLimit(rawText, McpRelayProtocol.MAX_RELAY_FRAME_BYTES)) {
                return false
            }
            val root = try {
                Json.parseToJsonElement(rawText) as? JsonObject
            } catch (_: Exception) {
                null
            } ?: return false
            val frameType = (root["type"] as? JsonPrimitive)?.contentOrNull
            if (frameType.isNullOrBlank() || frameType == "ping") return false
            return "jsonrpc" !in root &&
                "method" !in root &&
                "payload" !in root &&
                "bearerToken" !in root
        }

        fun defaultClient(
            endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
        ): OkHttpClient {
            val policyDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = endpointPolicy.resolveAndValidate(hostname)
            }
            val peerIpInterceptor = Interceptor { chain ->
                val peerAddress = chain.connection()?.route()?.socketAddress?.address
                    ?: throw EndpointBlockedException("Missing peer socket address for ${chain.request().url.host}")
                endpointPolicy.validateAddress(peerAddress, chain.request().url.host)
                chain.proceed(chain.request())
            }
            val policySocketFactory = object : SocketFactory() {
                override fun createSocket(): Socket = PolicyValidatingSocket(endpointPolicy)

                override fun createSocket(host: String, port: Int): Socket {
                    val address = endpointPolicy.resolveAndValidate(host).first()
                    return PolicyValidatingSocket(endpointPolicy).apply {
                        connect(InetSocketAddress(address, port))
                    }
                }

                override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket {
                    val address = endpointPolicy.resolveAndValidate(host).first()
                    return PolicyValidatingSocket(endpointPolicy).apply {
                        bind(InetSocketAddress(localHost, localPort))
                        connect(InetSocketAddress(address, port))
                    }
                }

                override fun createSocket(host: InetAddress, port: Int): Socket {
                    endpointPolicy.validateAddress(host)
                    return PolicyValidatingSocket(endpointPolicy).apply {
                        connect(InetSocketAddress(host, port))
                    }
                }

                override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket {
                    endpointPolicy.validateAddress(address)
                    return PolicyValidatingSocket(endpointPolicy).apply {
                        bind(InetSocketAddress(localAddress, localPort))
                        connect(InetSocketAddress(address, port))
                    }
                }
            }
            return OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .dns(policyDns)
                .socketFactory(policySocketFactory)
                .addNetworkInterceptor(peerIpInterceptor)
                .apply {
                    if (!endpointPolicy.allowsLocal) {
                        val _ = connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
                    }
                }
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(pingIntervalSecondsFor(deviceTier), TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private class PolicyValidatingSocket(
        private val endpointPolicy: EndpointPolicy,
    ) : Socket() {
        override fun connect(endpoint: SocketAddress?) {
            validateEndpoint(endpoint)
            super.connect(endpoint)
        }

        override fun connect(endpoint: SocketAddress?, timeout: Int) {
            validateEndpoint(endpoint)
            super.connect(endpoint, timeout)
        }

        private fun validateEndpoint(endpoint: SocketAddress?) {
            val inetAddress = (endpoint as? InetSocketAddress)?.address
                ?: throw EndpointBlockedException("Missing peer socket address for $endpoint")
            endpointPolicy.validateAddress(inetAddress, inetAddress.hostAddress.orEmpty())
        }
    }
}
