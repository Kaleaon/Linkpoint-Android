package app.linkpoint.viewer

import android.util.Log
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpRelayFrameOutcome
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpUrlValidation
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Live connection state for Linkpoint's outbound Internet WSS MCP Relay client. */
data class McpRelayConnectionState(
    val active: Boolean = false,
    val connected: Boolean = false,
    val relayUrl: String = "",
    val statusText: String = "Off",
)

/**
 * Outbound authenticated `wss://` WebSocket client bridging remote MCP JSON-RPC 2.0 requests
 * from the internet through Linkpoint's [McpLocalServer] without needing router port-forwarding.
 *
 * Security invariants:
 * - Validates relay URL via [McpRelayProtocol.validateRelayUrl] (requires `wss://` except loopback)
 * - Authenticates WebSocket handshake with `Authorization: Bearer` without ever logging tokens
 * - Dispatches incoming frames off the OkHttp callback thread onto a bounded worker pool
 *   so interactive approval waits never stall keepalive pings
 */
class McpOkHttpRelayClient(
    private val rawRelayUrl: String,
    private val bearerToken: String,
    private val mcpServer: McpLocalServer,
    private val onStateChanged: (McpRelayConnectionState) -> Unit,
    private val client: OkHttpClient = defaultClient(),
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)
    private val workerPool: ExecutorService = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "linkpoint-mcp-relay-worker").apply { isDaemon = true }
    }
    private val reconnectScheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "linkpoint-mcp-relay-retry").apply { isDaemon = true }
    }

    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var validatedUrl: String = ""

    fun start() {
        when (val validation = McpRelayProtocol.validateRelayUrl(rawRelayUrl)) {
            is McpUrlValidation.Invalid -> {
                onStateChanged(
                    McpRelayConnectionState(
                        active = false,
                        connected = false,
                        relayUrl = rawRelayUrl,
                        statusText = validation.reason,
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

    private fun dial() {
        if (closed.get()) return
        onStateChanged(
            McpRelayConnectionState(
                active = true,
                connected = false,
                relayUrl = validatedUrl,
                statusText = "Connecting to internet relay…",
            ),
        )
        val request = Request.Builder()
            .url(validatedUrl)
            .header("Authorization", "Bearer $bearerToken")
            .header("X-Linkpoint-Mcp-Protocol", app.linkpoint.core.mcp.McpCatalog.PROTOCOL_VERSION)
            .build()
        activeSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed.get()) {
                    webSocket.close(1000, "Service stopped")
                    return
                }
                reconnectAttempt.set(0)
                onStateChanged(
                    McpRelayConnectionState(
                        active = true,
                        connected = true,
                        relayUrl = validatedUrl,
                        statusText = "Connected via encrypted WSS relay",
                    ),
                )
                // Send hello frame without credentials (auth already verified at upgrade / per-envelope)
                webSocket.send(
                    """{"type":"linkpoint_ready","protocolVersion":"${app.linkpoint.core.mcp.McpCatalog.PROTOCOL_VERSION}"}""",
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (closed.get()) return
                workerPool.execute {
                    val outcome = McpRelayProtocol.handleIncomingRelayFrame(
                        rawText = text,
                        server = mcpServer,
                        allowUnenvelopedOnAuthenticatedSocket = true,
                        defaultClientName = "Internet WSS Relay",
                    )
                    when (outcome) {
                        is McpRelayFrameOutcome.ReplyText -> webSocket.send(outcome.text)
                        is McpRelayFrameOutcome.Rejected -> {
                            outcome.errorResponseText?.let { webSocket.send(it) }
                        }
                        McpRelayFrameOutcome.NoReply -> Unit
                    }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (!closed.get()) {
                    scheduleReconnect("Relay closed ($code)")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (closed.get()) return
                val codeMsg = response?.code?.let { "HTTP $it" } ?: (t::class.simpleName ?: "Network error")
                Log.w(TAG, "MCP relay connection interrupted: $codeMsg")
                scheduleReconnect("Reconnecting ($codeMsg)…")
            }
        })
    }

    private fun scheduleReconnect(status: String) {
        if (closed.get()) return
        val attempt = reconnectAttempt.incrementAndGet().coerceAtMost(5)
        val delaySec = (1L shl (attempt - 1)).coerceIn(2L, 30L)
        onStateChanged(
            McpRelayConnectionState(
                active = true,
                connected = false,
                relayUrl = validatedUrl,
                statusText = "$status · retry in ${delaySec}s",
            ),
        )
        val _ = runCatching {
            reconnectScheduler.schedule({
                if (!closed.get()) dial()
            }, delaySec, TimeUnit.SECONDS)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val _ = runCatching { activeSocket?.close(1000, "Stopped") }
        activeSocket = null
        val _ = runCatching { reconnectScheduler.shutdownNow() }
        val _ = runCatching { workerPool.shutdownNow() }
        onStateChanged(
            McpRelayConnectionState(
                active = false,
                connected = false,
                relayUrl = validatedUrl,
                statusText = "Disconnected",
            ),
        )
    }

    companion object {
        private const val TAG = "McpOkHttpRelay"

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
