package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.net.EndpointPolicy
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class McpOkHttpRelayClientTest {

    private class RecordingBridge : McpSessionBridge {
        val executedTools = CopyOnWriteArrayList<Pair<String, JsonObject>>()

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            executedTools += toolName to arguments
            return McpExecutionResult(text = """{"ok":true,"tool":"$toolName"}""")
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = """{"uri":"$uri"}""")

        override fun onKillSwitchTriggered() = Unit
    }

    private class FakeWebSocket(private val req: Request) : WebSocket {
        val sentMessages = CopyOnWriteArrayList<String>()
        val closeCalls = CopyOnWriteArrayList<Pair<Int, String?>>()

        @Volatile var lastMessageLatch: CountDownLatch? = null

        @Volatile var onMessageSent: ((String) -> Unit)? = null

        @Volatile var closed = false

        @Volatile var cancelled = false

        override fun request(): Request = req
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean {
            sentMessages += text
            onMessageSent?.invoke(text)
            lastMessageLatch?.countDown()
            return true
        }
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean {
            closeCalls += code to reason
            closed = true
            return true
        }
        override fun cancel() {
            cancelled = true
            closed = true
        }
    }

    private class RecordingWebSocketFactory(
        private val onNewWebSocket: ((FakeWebSocket, WebSocketListener) -> Unit)? = null,
    ) : WebSocket.Factory {
        @Volatile var capturedRequest: Request? = null

        @Volatile var capturedListener: WebSocketListener? = null

        @Volatile var activeSocket: FakeWebSocket? = null

        val createdSockets = CopyOnWriteArrayList<FakeWebSocket>()
        val createdListeners = CopyOnWriteArrayList<WebSocketListener>()

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            capturedRequest = request
            capturedListener = listener
            val socket = FakeWebSocket(request)
            activeSocket = socket
            createdSockets += socket
            createdListeners += listener
            onNewWebSocket?.invoke(socket, listener)
            return socket
        }
    }

    private class FakeScheduledFuture(
        val command: Runnable,
        val delay: Long,
        val unit: TimeUnit,
    ) : ScheduledFuture<Unit> {
        @Volatile private var cancelled = false

        @Volatile private var done = false

        fun runIfPending(): Boolean {
            if (cancelled || done) return false
            done = true
            command.run()
            return true
        }

        override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
            if (done || cancelled) return false
            cancelled = true
            return true
        }

        override fun isCancelled(): Boolean = cancelled

        override fun isDone(): Boolean = done || cancelled

        override fun get() = Unit

        override fun get(timeout: Long, unit: TimeUnit) = Unit

        override fun getDelay(unit: TimeUnit): Long = unit.convert(delay, this.unit)

        override fun compareTo(other: Delayed): Int = getDelay(TimeUnit.NANOSECONDS).compareTo(other.getDelay(TimeUnit.NANOSECONDS))
    }

    private class FakeScheduledExecutorService :
        AbstractExecutorService(),
        ScheduledExecutorService {
        val scheduledTasks = CopyOnWriteArrayList<FakeScheduledFuture>()

        @Volatile private var shutdown = false

        override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
            val future = FakeScheduledFuture(command, delay, unit)
            scheduledTasks += future
            return future
        }

        override fun <V> schedule(callable: Callable<V>, delay: Long, unit: TimeUnit): ScheduledFuture<V> = throw UnsupportedOperationException("Not used in relay tests")

        override fun scheduleAtFixedRate(
            command: Runnable,
            initialDelay: Long,
            period: Long,
            unit: TimeUnit,
        ): ScheduledFuture<*> = throw UnsupportedOperationException("Not used in relay tests")

        override fun scheduleWithFixedDelay(
            command: Runnable,
            initialDelay: Long,
            delay: Long,
            unit: TimeUnit,
        ): ScheduledFuture<*> = throw UnsupportedOperationException("Not used in relay tests")

        override fun shutdown() {
            shutdown = true
        }

        override fun shutdownNow(): MutableList<Runnable> {
            shutdown = true
            return mutableListOf()
        }

        override fun isShutdown(): Boolean = shutdown

        override fun isTerminated(): Boolean = shutdown

        override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = shutdown

        override fun execute(command: Runnable) {
            command.run()
        }
    }

    private fun fakeUpgradeResponse(request: Request): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(101)
        .message("Switching Protocols")
        .build()

    @Test
    fun `never places mcpBearerToken in WebSocket handshake headers`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
            ).use { relayClient ->
                relayClient.start()

                val request = factory.capturedRequest
                assertNotNull("Expected WebSocket handshake request", request)
                assertEquals("Bearer $relayRegistrationToken", request!!.header("Authorization"))

                // Assert mcpBearerToken does not appear in any handshake header name or value
                for (i in 0 until request.headers.size) {
                    assertFalse(
                        "mcpBearerToken must never appear in handshake header ${request.headers.name(i)}",
                        request.headers.value(i).contains(mcpBearerToken),
                    )
                }
            }
        }
    }

    @Test
    fun `rejects starting relay client when relayRegistrationToken matches mcpBearerToken`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val sharedToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val states = CopyOnWriteArrayList<McpRelayConnectionState>()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = sharedToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = sharedToken,
                mcpServer = server,
                onStateChanged = { states += it },
                webSocketFactory = factory,
            ).use { relayClient ->
                assertThrows(IllegalArgumentException::class.java) {
                    relayClient.start()
                }
                assertNull("WebSocket must not be opened when relay token equals mcpBearerToken", factory.capturedRequest)
                assertTrue(states.any { !it.active && !it.connected })
            }
        }
    }

    @Test
    fun `rejects raw unenveloped JSON-RPC frames over relay socket and accepts valid enveloped frames`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
            ).use { relayClient ->
                relayClient.start()

                val socket = factory.activeSocket!!
                val listener = factory.capturedListener!!

                // 1. Raw unenveloped JSON-RPC frame must be rejected and never execute tools
                val rejectLatch = CountDownLatch(1)
                socket.lastMessageLatch = rejectLatch
                listener.onMessage(
                    socket,
                    """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}""",
                )
                assertTrue("Expected rejection reply on WebSocket", rejectLatch.await(3, TimeUnit.SECONDS))
                val rejectJson = Json.parseToJsonElement(socket.sentMessages.last()).jsonObject
                assertEquals(-32001, rejectJson["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt())
                assertEquals(0, bridge.executedTools.size)

                // 2. Valid enveloped frame with mcpBearerToken must execute and reply with correlationId
                val okLatch = CountDownLatch(1)
                socket.lastMessageLatch = okLatch
                listener.onMessage(
                    socket,
                    """{"bearerToken":"$mcpBearerToken","clientName":"RemoteAgent","correlationId":"req-1","payload":{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}""",
                )
                assertTrue("Expected mcp_response reply on WebSocket", okLatch.await(3, TimeUnit.SECONDS))
                val replyJson = Json.parseToJsonElement(socket.sentMessages.last()).jsonObject
                assertEquals("mcp_response", replyJson["type"]?.jsonPrimitive?.content)
                assertEquals("req-1", replyJson["correlationId"]?.jsonPrimitive?.content)
                assertEquals(1, bridge.executedTools.size)
                assertEquals("get_app_state", bridge.executedTools.first().first)
            }
        }
    }

    @Test
    fun `rejects non-public relay URLs in start under default PUBLIC_ONLY policy`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            for (blockedUrl in listOf(
                "wss://127.0.0.1:8443/relay",
                "wss://10.0.0.1/relay",
                "wss://[::ffff:169.254.169.254]/relay",
            )) {
                McpOkHttpRelayClient(
                    rawRelayUrl = blockedUrl,
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = server,
                    onStateChanged = {},
                    webSocketFactory = factory,
                ).use { relayClient ->
                    assertThrows("Expected start() to reject $blockedUrl", IllegalArgumentException::class.java) {
                        relayClient.start()
                    }
                    assertNull("WebSocket must not be dialed for blocked URL $blockedUrl", factory.capturedRequest)
                }
            }
        }
    }

    @Test
    fun `does not follow HTTP 3xx redirects on relay upgrade`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val redirectSourceHits = AtomicInteger(0)
        val redirectTargetHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/relay") { ex ->
            redirectSourceHits.incrementAndGet()
            ex.responseHeaders.add("Location", "http://127.0.0.1:${server.address.port}/redirected")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/redirected") { ex ->
            redirectTargetHits.incrementAndGet()
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()
        try {
            val failureLatch = CountDownLatch(1)
            val states = CopyOnWriteArrayList<McpRelayConnectionState>()

            McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "ws://127.0.0.1:${server.address.port}/relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = mcpServer,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    onStateChanged = { state ->
                        states += state
                        if (state.statusText.contains("HTTP 302")) {
                            failureLatch.countDown()
                        }
                    },
                ).use { relayClient ->
                    relayClient.start()
                    assertTrue("Expected HTTP 302 failure state without redirect", failureLatch.await(5, TimeUnit.SECONDS))
                }
            }

            assertTrue("Expected /relay to be hit at least once", redirectSourceHits.get() >= 1)
            assertEquals("HTTP 3xx redirect target must never be contacted", 0, redirectTargetHits.get())
            assertFalse("Relay client must never report connected on HTTP 302", states.any { it.connected })
            assertTrue(
                "HTTP 302 failure must carry a typed reconnecting status",
                states.any {
                    val status = it.status
                    status is McpRelayStatus.ReconnectingRetry &&
                        status.detail == "HTTP 302" &&
                        it.statusText == status.englishText()
                },
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `fails closed when DNS resolves relay hostname to a private IP`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val localHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            localHits.incrementAndGet()
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()
        try {
            val privateDnsPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
            val blockedLatch = CountDownLatch(1)
            val states = CopyOnWriteArrayList<McpRelayConnectionState>()

            McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "wss://private-rebind.example.invalid:${server.address.port}/relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = mcpServer,
                    endpointPolicy = privateDnsPolicy,
                    onStateChanged = { state ->
                        states += state
                        if (state.statusText.contains("EndpointBlockedException")) {
                            blockedLatch.countDown()
                        }
                    },
                ).use { relayClient ->
                    relayClient.start()
                    assertTrue("Expected EndpointBlockedException failure state", blockedLatch.await(5, TimeUnit.SECONDS))
                }
            }

            assertEquals("Private DNS target must never be contacted", 0, localHits.get())
            assertFalse("Relay client must never report connected on blocked DNS", states.any { it.connected })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `fails closed on blocked peer IP even when DNS returns a non-public address`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val httpUpgradeHits = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/relay") { ex ->
            httpUpgradeHits.incrementAndGet()
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }
        server.start()
        try {
            val policyRef = AtomicReference(EndpointPolicy.ALLOW_LOCAL)
            val dynamicPolicy = EndpointPolicy.dynamic { policyRef.get() }
            val flippingDns = Dns { host ->
                policyRef.set(EndpointPolicy.PUBLIC_ONLY)
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
            val client = McpOkHttpRelayClient.defaultClient(dynamicPolicy)
                .newBuilder()
                .dns(flippingDns)
                .build()
            val blockedLatch = CountDownLatch(1)
            val states = CopyOnWriteArrayList<McpRelayConnectionState>()

            McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "ws://localhost:${server.address.port}/relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = mcpServer,
                    endpointPolicy = dynamicPolicy,
                    webSocketFactory = client,
                    onStateChanged = { state ->
                        states += state
                        if (state.statusText.contains("EndpointBlockedException")) {
                            blockedLatch.countDown()
                        }
                    },
                ).use { relayClient ->
                    relayClient.start()
                    assertTrue(
                        "Expected peer-IP validation to surface EndpointBlockedException, states=$states",
                        blockedLatch.await(5, TimeUnit.SECONDS),
                    )
                }
            }

            assertEquals("Blocked peer must not receive HTTP upgrade request", 0, httpUpgradeHits.get())
            assertFalse("Relay client must never report connected on blocked peer IP", states.any { it.connected })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `relay control frames are classified apart from JSON-RPC and envelopes`() {
        assertTrue(McpOkHttpRelayClient.isRelayControlFrame("""{"type":"relay_peer","peer":"connected"}"""))
        assertTrue(McpOkHttpRelayClient.isRelayControlFrame("""{"type":"relay_ack"}"""))
        assertTrue(McpOkHttpRelayClient.isRelayControlFrame("""{"type":"pong"}"""))
        // ping must reach the core protocol, which answers pong.
        assertFalse(McpOkHttpRelayClient.isRelayControlFrame("""{"type":"ping"}"""))
        assertFalse(
            McpOkHttpRelayClient.isRelayControlFrame(
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{}}""",
            ),
        )
        assertFalse(
            McpOkHttpRelayClient.isRelayControlFrame(
                """{"type":"mcp_request","bearerToken":"x","payload":{"jsonrpc":"2.0","id":1,"method":"ping"}}""",
            ),
        )
        assertFalse(McpOkHttpRelayClient.isRelayControlFrame("not json"))
        assertFalse(McpOkHttpRelayClient.isRelayControlFrame("""{"id":1}"""))
    }

    @Test
    fun `relay_peer control frame is consumed without a -32600 reply on an authenticated socket`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val clientToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                clientToken = clientToken,
                onStateChanged = {},
                webSocketFactory = factory,
            ).use { relayClient ->
                relayClient.start()
                val socket = factory.activeSocket!!
                val listener = factory.capturedListener!!

                // Peer notice from the relay: must be consumed, never dispatched as JSON-RPC.
                listener.onMessage(socket, """{"type":"relay_peer","peer":"connected","clients":1}""")

                // A real enveloped request afterwards still executes and replies exactly once.
                val okLatch = CountDownLatch(1)
                socket.lastMessageLatch = okLatch
                listener.onMessage(
                    socket,
                    """{"bearerToken":"$mcpBearerToken","clientName":"RemoteAgent","correlationId":"req-2","payload":{"jsonrpc":"2.0","id":12,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}""",
                )
                assertTrue("Expected mcp_response reply on WebSocket", okLatch.await(3, TimeUnit.SECONDS))
                // Give any erroneous -32600 reply a chance to land before counting:
                // a second send would count down this latch.
                val extraReplyLatch = CountDownLatch(1)
                socket.lastMessageLatch = extraReplyLatch
                assertFalse(
                    "Peer notice must not produce an extra reply",
                    extraReplyLatch.await(300, TimeUnit.MILLISECONDS),
                )
                assertEquals(1, socket.sentMessages.size)
                val replyJson = Json.parseToJsonElement(socket.sentMessages.single()).jsonObject
                assertEquals("mcp_response", replyJson["type"]?.jsonPrimitive?.content)
                assertEquals(1, bridge.executedTools.size)
            }
        }
    }

    @Test
    fun `close shuts down owned default OkHttpClient and leaves externally injected factory untouched`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            // 1. Default owned OkHttpClient must be shut down and its pool evicted on close()
            val ownedRelay = McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
            )
            val ownedClient = ownedRelay.ownedHttpClient
            assertNotNull("Expected default McpOkHttpRelayClient to own an OkHttpClient", ownedClient)
            assertFalse(ownedClient!!.dispatcher.executorService.isShutdown)
            ownedRelay.close()
            assertTrue(
                "Expected close() to shut down owned OkHttpClient dispatcher",
                ownedClient.dispatcher.executorService.isShutdown,
            )
            assertEquals(0, ownedClient.connectionPool.connectionCount())

            // 2. Externally injected OkHttpClient must NOT be shut down on close()
            val injectedClient = OkHttpClient()
            try {
                val injectedRelay = McpOkHttpRelayClient(
                    rawRelayUrl = "wss://relay.example.com/mcp-relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = server,
                    onStateChanged = {},
                    webSocketFactory = injectedClient,
                )
                assertNull("Expected injected factory not to be owned", injectedRelay.ownedHttpClient)
                injectedRelay.close()
                assertFalse(
                    "close() must never shut down an externally injected OkHttpClient",
                    injectedClient.dispatcher.executorService.isShutdown,
                )
            } finally {
                injectedClient.dispatcher.executorService.shutdown()
                injectedClient.connectionPool.evictAll()
            }
        }
    }

    @Test
    fun `isRelayControlFrame and onMessage reject payloads larger than 64 KiB without parsing JSON`() {
        val oversizedControlFrame =
            """{"type":"relay_peer","pad":"${"a".repeat(McpRelayProtocol.MAX_RELAY_FRAME_BYTES)}"}"""
        val oversizedUtf8ControlFrame =
            """{"type":"relay_peer","pad":"${"中".repeat(22_000)}"}"""
        val oversizedMalformed = "{".repeat(McpRelayProtocol.MAX_RELAY_FRAME_BYTES + 1)

        assertFalse(McpOkHttpRelayClient.isRelayControlFrame(oversizedControlFrame))
        assertFalse(McpOkHttpRelayClient.isRelayControlFrame(oversizedUtf8ControlFrame))
        assertFalse(McpOkHttpRelayClient.isRelayControlFrame(oversizedMalformed))

        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
            ).use { relayClient ->
                relayClient.start()
                val socket = factory.activeSocket!!
                val listener = factory.capturedListener!!

                listener.onMessage(socket, oversizedMalformed)
                assertEquals(1, socket.sentMessages.size)
                assertEquals(McpRelayProtocol.FRAME_TOO_LARGE_ERROR_JSON, socket.sentMessages.single())
                assertEquals(0, bridge.executedTools.size)
            }
        }
    }

    @Test
    fun `onMessage rejects overflow frames with server-busy error without throwing when worker queue is full`() {
        val policy = McpPolicyController()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val workersEntered = CountDownLatch(McpOkHttpRelayClient.WORKER_THREADS)
        val releaseWorkers = CountDownLatch(1)
        val totalQueuedAndActive = McpOkHttpRelayClient.WORKER_THREADS + McpOkHttpRelayClient.MAX_QUEUED_FRAMES
        val allDrained = CountDownLatch(totalQueuedAndActive)
        val blockingBridge = object : McpSessionBridge {
            override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
                workersEntered.countDown()
                val _ = releaseWorkers.await(10, TimeUnit.SECONDS)
                allDrained.countDown()
                return McpExecutionResult(text = """{"ok":true,"tool":"$toolName"}""")
            }

            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

            override fun onKillSwitchTriggered() = Unit
        }

        try {
            McpLocalServer(policy = policy, bridge = blockingBridge, bearerToken = mcpBearerToken, port = 0).use { server ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "wss://relay.example.com/mcp-relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = server,
                    onStateChanged = {},
                    webSocketFactory = factory,
                ).use { relayClient ->
                    relayClient.start()
                    val socket = factory.activeSocket!!
                    val listener = factory.capturedListener!!

                    fun envelopedRequest(id: Int): String = """{"bearerToken":"$mcpBearerToken","correlationId":"req-$id","payload":{"jsonrpc":"2.0","id":$id,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}"""

                    // 1. Saturate all worker threads
                    repeat(McpOkHttpRelayClient.WORKER_THREADS) { idx ->
                        listener.onMessage(socket, envelopedRequest(idx))
                    }
                    assertTrue(
                        "Expected all ${McpOkHttpRelayClient.WORKER_THREADS} relay workers to enter executeTool",
                        workersEntered.await(5, TimeUnit.SECONDS),
                    )

                    // 2. Fill all bounded queue slots
                    repeat(McpOkHttpRelayClient.MAX_QUEUED_FRAMES) { idx ->
                        listener.onMessage(socket, envelopedRequest(100 + idx))
                    }

                    // 3. Overflow frame must not throw and must immediately send server-busy JSON-RPC error
                    listener.onMessage(socket, envelopedRequest(999))
                    assertTrue(
                        "Expected server-busy error on overflow, got ${socket.sentMessages}",
                        socket.sentMessages.contains(McpOkHttpRelayClient.SERVER_BUSY_ERROR_JSON),
                    )

                    // 4. Release workers, wait for queued work to drain, and confirm ping keepalive replies pong
                    releaseWorkers.countDown()
                    assertTrue("Expected queued tasks to drain", allDrained.await(5, TimeUnit.SECONDS))
                    val pongLatch = CountDownLatch(1)
                    socket.onMessageSent = { text ->
                        if (text == """{"type":"pong"}""") {
                            pongLatch.countDown()
                        }
                    }
                    listener.onMessage(socket, """{"type":"ping"}""")
                    assertTrue(
                        "Expected pong frame in sent messages",
                        pongLatch.await(5, TimeUnit.SECONDS),
                    )
                    assertTrue(
                        "Expected pong frame in sent messages",
                        socket.sentMessages.contains("""{"type":"pong"}"""),
                    )
                }
            }
        } finally {
            releaseWorkers.countDown()
        }
    }

    @Test
    fun `overlapping onClosing onFailure and onClosed callbacks schedule only one reconnect timer`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val states = CopyOnWriteArrayList<McpRelayConnectionState>()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = { states += it },
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
            ).use { relayClient ->
                relayClient.start()
                val socket1 = factory.createdSockets.single()
                val listener1 = factory.createdListeners.single()

                listener1.onClosing(socket1, 1001, "going away")
                listener1.onFailure(socket1, IOException("socket closed"), null)
                listener1.onClosed(socket1, 1001, "going away")

                assertTrue("Expected onClosing to close the peer socket", socket1.closed)
                assertEquals(
                    "Overlapping close/failure callbacks must schedule exactly one reconnect task",
                    1,
                    scheduler.scheduledTasks.size,
                )
                val retryStates = states.filter {
                    it.status is McpRelayStatus.ClosedRetry || it.status is McpRelayStatus.ReconnectingRetry
                }
                assertEquals("Expected only one retry state transition, got $retryStates", 1, retryStates.size)
                assertTrue(retryStates.single().status is McpRelayStatus.ClosedRetry)

                // Executing the single scheduled reconnect task dials exactly one replacement socket.
                assertTrue(scheduler.scheduledTasks.single().runIfPending())
                assertEquals(2, factory.createdSockets.size)
            }
        }
    }

    @Test
    fun `stale socket callbacks onOpen onMessage onClosing onClosed and onFailure are suppressed`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val states = CopyOnWriteArrayList<McpRelayConnectionState>()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = { states += it },
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
            ).use { relayClient ->
                relayClient.start()
                val socket1 = factory.createdSockets[0]
                val listener1 = factory.createdListeners[0]

                // Drop socket1 and advance the single reconnect so socket2 becomes active.
                listener1.onFailure(socket1, IOException("initial drop"), null)
                assertEquals(1, scheduler.scheduledTasks.size)
                assertTrue(scheduler.scheduledTasks[0].runIfPending())
                assertEquals(2, factory.createdSockets.size)
                val socket2 = factory.createdSockets[1]
                val listener2 = factory.createdListeners[1]

                states.clear()

                // Late callbacks on stale socket1 must be suppressed.
                listener1.onOpen(socket1, fakeUpgradeResponse(socket1.request()))
                assertTrue("Stale socket onOpen must close the stale socket", socket1.closed)
                assertTrue("Stale socket must not send linkpoint_ready", socket1.sentMessages.isEmpty())

                listener1.onMessage(
                    socket1,
                    """{"bearerToken":"$mcpBearerToken","correlationId":"stale-1","payload":{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}""",
                )
                listener1.onMessage(socket1, "{".repeat(McpRelayProtocol.MAX_RELAY_FRAME_BYTES + 1))
                listener1.onClosing(socket1, 1001, "stale closing")
                listener1.onClosed(socket1, 1001, "stale closed")
                listener1.onFailure(socket1, IOException("stale failure"), null)

                // A foreign socket passed to the active listener must also be suppressed.
                val foreignSocket = FakeWebSocket(socket2.request())
                listener2.onOpen(foreignSocket, fakeUpgradeResponse(foreignSocket.request()))
                assertTrue("Foreign socket onOpen must close the foreign socket", foreignSocket.closed)
                assertTrue("Foreign socket must not send linkpoint_ready", foreignSocket.sentMessages.isEmpty())
                listener2.onMessage(
                    foreignSocket,
                    """{"bearerToken":"$mcpBearerToken","correlationId":"stale-2","payload":{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}""",
                )
                listener2.onClosed(foreignSocket, 1000, "foreign")
                listener2.onFailure(foreignSocket, IOException("foreign"), null)

                assertTrue("Stale callbacks must not emit state updates, got $states", states.isEmpty())
                assertEquals("Stale callbacks must not schedule reconnects", 1, scheduler.scheduledTasks.size)
                assertTrue("Stale socket must not send any messages", socket1.sentMessages.isEmpty())
                assertTrue("Foreign socket must not send any messages", foreignSocket.sentMessages.isEmpty())
                assertEquals("Stale messages must not execute tools", 0, bridge.executedTools.size)
                assertFalse("Active socket2 must remain open", socket2.closed)
            }
        }
    }

    @Test
    fun `in-flight worker reply is dropped when socket is superseded before completion`() {
        val policy = McpPolicyController()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val workerEntered = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val workerFinished = CountDownLatch(1)
        val blockingBridge = object : McpSessionBridge {
            override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
                workerEntered.countDown()
                val _ = releaseWorker.await(5, TimeUnit.SECONDS)
                workerFinished.countDown()
                return McpExecutionResult(text = """{"ok":true}""")
            }

            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

            override fun onKillSwitchTriggered() = Unit
        }

        try {
            McpLocalServer(policy = policy, bridge = blockingBridge, bearerToken = mcpBearerToken, port = 0).use { server ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "wss://relay.example.com/mcp-relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = server,
                    onStateChanged = {},
                    webSocketFactory = factory,
                    reconnectScheduler = scheduler,
                ).use { relayClient ->
                    relayClient.start()
                    val socket1 = factory.createdSockets[0]
                    val listener1 = factory.createdListeners[0]

                    val replyLatch = CountDownLatch(1)
                    socket1.lastMessageLatch = replyLatch
                    listener1.onMessage(
                        socket1,
                        """{"bearerToken":"$mcpBearerToken","correlationId":"inflight-1","payload":{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}""",
                    )
                    assertTrue("Expected worker to enter executeTool", workerEntered.await(5, TimeUnit.SECONDS))

                    // Supersede socket1 with a new dial before the worker finishes.
                    relayClient.start()
                    assertTrue("Superseded socket1 must be closed", socket1.closed)

                    releaseWorker.countDown()
                    assertTrue("Expected worker to finish", workerFinished.await(5, TimeUnit.SECONDS))
                    assertFalse(
                        "Worker must not send reply to superseded socket1",
                        replyLatch.await(200, TimeUnit.MILLISECONDS),
                    )
                    assertTrue("Superseded socket1 must have no replies", socket1.sentMessages.isEmpty())
                }
            }
        } finally {
            releaseWorker.countDown()
        }
    }

    @Test
    fun `dial closes superseded sockets and cancels pending reconnect futures`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
            ).use { relayClient ->
                relayClient.start()
                val socket1 = factory.createdSockets[0]
                val listener1 = factory.createdListeners[0]

                // Schedule a reconnect from socket1 failure.
                listener1.onFailure(socket1, IOException("transient"), null)
                val pendingFuture = scheduler.scheduledTasks.single()
                assertFalse(pendingFuture.isCancelled)

                // A new dial cancels the pending reconnect future.
                relayClient.start()
                assertTrue("dial() must cancel any pending reconnect future", pendingFuture.isCancelled)
                assertEquals(2, factory.createdSockets.size)
                val socket2 = factory.createdSockets[1]
                assertFalse(socket2.closed)

                // Another dial while socket2 is still active closes socket2.
                relayClient.start()
                assertTrue("dial() must close superseded activeSocket", socket2.closed)
                assertEquals(3, factory.createdSockets.size)
                assertFalse(factory.createdSockets[2].closed)
            }
        }
    }

    @Test
    fun `close cancels pending reconnect future and leaves externally injected reconnectScheduler running`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            val relayClient = McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
            )
            relayClient.start()
            val socket1 = factory.createdSockets.single()
            val listener1 = factory.createdListeners.single()

            listener1.onFailure(socket1, IOException("drop"), null)
            val pendingFuture = scheduler.scheduledTasks.single()
            assertFalse(pendingFuture.isCancelled)

            relayClient.close()

            assertTrue("close() must cancel pending reconnect future", pendingFuture.isCancelled)
            assertFalse(
                "close() must not shut down an externally injected reconnectScheduler",
                scheduler.isShutdown,
            )
        }
    }

    @Test
    fun `concurrent close during newWebSocket immediately closes returned socket`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        lateinit var relayClient: McpOkHttpRelayClient
        val factory = RecordingWebSocketFactory(
            onNewWebSocket = { _, _ -> relayClient.close() },
        )
        val scheduler = FakeScheduledExecutorService()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            relayClient = McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
            )
            relayClient.start()

            val socket = factory.createdSockets.single()
            assertTrue(
                "Socket returned after concurrent close() must be closed immediately",
                socket.closed,
            )
        }
    }

    @Test
    fun `scheduleReconnect pauses while offline without scheduling retries and reports WaitingForNetwork`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val online = AtomicBoolean(true)
        val states = CopyOnWriteArrayList<McpRelayConnectionState>()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = { states += it },
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
                isOnlineProvider = { online.get() },
            ).use { relayClient ->
                relayClient.start()
                val socket1 = factory.createdSockets.single()
                val listener1 = factory.createdListeners.single()

                online.set(false)
                listener1.onFailure(socket1, IOException("network unreachable"), null)

                assertTrue(
                    "Offline failure must not invoke ScheduledExecutorService.schedule",
                    scheduler.scheduledTasks.isEmpty(),
                )
                val lastState = states.last()
                assertTrue("Relay must remain active while waiting for network", lastState.active)
                assertFalse("Relay must not report connected while offline", lastState.connected)
                assertEquals(McpRelayStatus.WaitingForNetwork, lastState.status)
                assertEquals(McpRelayStatus.WaitingForNetwork.englishText(), lastState.statusText)
            }
        }
    }

    @Test
    fun `onConnectivityLost cancels pending retry timers and stalled socket without sending mcp_revoke`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val online = AtomicBoolean(true)
        val states = CopyOnWriteArrayList<McpRelayConnectionState>()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = { states += it },
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
                isOnlineProvider = { online.get() },
            ).use { relayClient ->
                relayClient.start()
                val socket1 = factory.createdSockets.single()
                val listener1 = factory.createdListeners.single()
                listener1.onOpen(socket1, fakeUpgradeResponse(socket1.request()))

                // 1. Connectivity lost while socket is active cancels the socket without mcp_revoke.
                online.set(false)
                relayClient.onConnectivityLost()

                assertTrue("Half-open socket must be cancelled on connectivity loss", socket1.cancelled)
                assertTrue(
                    "onConnectivityLost must never send mcp_revoke",
                    socket1.sentMessages.none { it.contains("mcp_revoke") },
                )
                assertEquals(McpRelayStatus.WaitingForNetwork, states.last().status)

                // 2. Connectivity lost while a retry timer is pending cancels the scheduled future.
                online.set(true)
                relayClient.onConnectivityRecovered()
                val socket2 = factory.createdSockets[1]
                val listener2 = factory.createdListeners[1]
                listener2.onFailure(socket2, IOException("transient drop"), null)
                val pendingFuture = scheduler.scheduledTasks.single()
                assertFalse(pendingFuture.isCancelled)

                online.set(false)
                relayClient.onConnectivityLost()
                assertTrue("Pending retry timer must be cancelled on connectivity loss", pendingFuture.isCancelled)
                assertFalse("Cancelled retry timer must not execute", pendingFuture.runIfPending())
                assertEquals(McpRelayStatus.WaitingForNetwork, states.last().status)
            }
        }
    }

    @Test
    fun `onConnectivityRecovered resets backoff, cancels stalled socket, and dials immediately without mcp_revoke`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val factory = RecordingWebSocketFactory()
        val scheduler = FakeScheduledExecutorService()
        val online = AtomicBoolean(true)

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = factory,
                reconnectScheduler = scheduler,
                isOnlineProvider = { online.get() },
            ).use { relayClient ->
                relayClient.start()

                // Advance backoff across 4 failures so retry delay reaches 8s (attempts: 1->2s, 2->2s, 3->4s, 4->8s).
                repeat(4) { idx ->
                    val sock = factory.createdSockets[idx]
                    val listener = factory.createdListeners[idx]
                    listener.onFailure(sock, IOException("drop-$idx"), null)
                    if (idx < 3) {
                        assertTrue(scheduler.scheduledTasks[idx].runIfPending())
                    }
                }
                val highBackoffFuture = scheduler.scheduledTasks.last()
                assertEquals(8L, highBackoffFuture.delay)
                assertFalse(highBackoffFuture.isCancelled)

                // While offline, onConnectivityRecovered is a no-op.
                online.set(false)
                relayClient.onConnectivityRecovered()
                assertFalse(highBackoffFuture.isCancelled)
                assertEquals(4, factory.createdSockets.size)

                // Restoring connectivity cancels the pending retry, resets backoff, and dials immediately.
                online.set(true)
                relayClient.onConnectivityRecovered()
                assertTrue("Pending retry timer must be cancelled on recovery", highBackoffFuture.isCancelled)
                assertEquals(5, factory.createdSockets.size)

                // A subsequent failure starts back at the minimum 2s backoff (attempt reset to 0).
                val recoveredSocket = factory.createdSockets[4]
                val recoveredListener = factory.createdListeners[4]
                recoveredListener.onFailure(recoveredSocket, IOException("after-recovery"), null)
                assertEquals(2L, scheduler.scheduledTasks.last().delay)

                // Recovery while a socket is stalled cancels the socket without sending mcp_revoke and dials fresh.
                assertTrue(scheduler.scheduledTasks.last().runIfPending())
                val stalledSocket = factory.createdSockets[5]
                val stalledListener = factory.createdListeners[5]
                stalledListener.onOpen(stalledSocket, fakeUpgradeResponse(stalledSocket.request()))

                relayClient.onConnectivityRecovered()
                assertTrue("Stalled socket must be cancelled on recovery", stalledSocket.cancelled)
                assertTrue(
                    "Recovery must never send mcp_revoke",
                    stalledSocket.sentMessages.none { it.contains("mcp_revoke") },
                )
                assertEquals(7, factory.createdSockets.size)
            }
        }
    }

    @Test
    fun `onConnectivityRecovered evicts idle connections from ownedHttpClient`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val scheduler = FakeScheduledExecutorService()
        val online = AtomicBoolean(false)

        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/keepalive") { ex ->
            val body = "ok".toByteArray()
            ex.responseHeaders.add("Connection", "keep-alive")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        httpServer.createContext("/relay") { ex ->
            ex.sendResponseHeaders(503, -1)
            ex.close()
        }
        httpServer.start()
        try {
            McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "ws://127.0.0.1:${httpServer.address.port}/relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = mcpServer,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    onStateChanged = {},
                    reconnectScheduler = scheduler,
                    isOnlineProvider = { online.get() },
                ).use { relayClient ->
                    relayClient.start()
                    val ownedClient = relayClient.ownedHttpClient
                    assertNotNull("Expected default relay client to own OkHttpClient", ownedClient)

                    // Populate an idle keep-alive connection in ownedHttpClient's connection pool.
                    val keepAliveReq = Request.Builder()
                        .url("http://127.0.0.1:${httpServer.address.port}/keepalive")
                        .build()
                    ownedClient!!.newCall(keepAliveReq).execute().use { resp ->
                        assertEquals(200, resp.code)
                        assertEquals("ok", resp.body.string())
                    }
                    assertTrue(
                        "Expected at least one idle pooled connection before recovery",
                        ownedClient.connectionPool.idleConnectionCount() >= 1,
                    )

                    online.set(true)
                    relayClient.onConnectivityRecovered()

                    assertEquals(
                        "onConnectivityRecovered must evict idle connections from ownedHttpClient",
                        0,
                        ownedClient.connectionPool.idleConnectionCount(),
                    )
                }
            }
        } finally {
            httpServer.stop(0)
        }
    }

    @Test
    fun `worker pool scales by DeviceTier enables core thread timeout and expires idle workers`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { server ->
            val constrainedFactory = RecordingWebSocketFactory()
            McpOkHttpRelayClient(
                rawRelayUrl = "wss://relay.example.com/mcp-relay",
                relayRegistrationToken = relayRegistrationToken,
                mcpServer = server,
                onStateChanged = {},
                webSocketFactory = constrainedFactory,
                deviceTier = DeviceTier.CONSTRAINED,
                workerKeepAliveMs = 50L,
            ).use { constrained ->
                assertEquals(2, constrained.workerPool.corePoolSize)
                assertEquals(2, constrained.workerPool.maximumPoolSize)
                assertEquals(8, constrained.workerPool.queue.remainingCapacity())
                assertTrue(constrained.workerPool.allowsCoreThreadTimeOut())
                assertEquals(50L, constrained.workerPool.getKeepAliveTime(TimeUnit.MILLISECONDS))

                val workerThread = java.util.concurrent.atomic.AtomicReference<Thread>()
                val taskDone = CountDownLatch(1)
                constrained.workerPool.execute {
                    workerThread.set(Thread.currentThread())
                    taskDone.countDown()
                }
                assertTrue(taskDone.await(5, TimeUnit.SECONDS))
                val thread = requireNotNull(workerThread.get())
                thread.join(5_000L)
                assertFalse("Expected idle relay worker thread to terminate after keepalive", thread.isAlive)
                assertEquals("Expected idle relay workers to expire", 0, constrained.workerPool.poolSize)
            }

            for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
                McpOkHttpRelayClient(
                    rawRelayUrl = "wss://relay.example.com/mcp-relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = server,
                    onStateChanged = {},
                    webSocketFactory = RecordingWebSocketFactory(),
                    deviceTier = tier,
                ).use { relay ->
                    assertEquals(4, relay.workerPool.corePoolSize)
                    assertEquals(4, relay.workerPool.maximumPoolSize)
                    assertEquals(16, relay.workerPool.queue.remainingCapacity())
                    assertTrue(relay.workerPool.allowsCoreThreadTimeOut())
                    assertEquals(
                        McpOkHttpRelayClient.WORKER_KEEP_ALIVE_MS,
                        relay.workerPool.getKeepAliveTime(TimeUnit.MILLISECONDS),
                    )
                }
            }
        }
    }

    @Test
    fun `defaultClient scales WebSocket pingInterval by DeviceTier while preserving security invariants`() {
        val constrained = McpOkHttpRelayClient.defaultClient(deviceTier = DeviceTier.CONSTRAINED)
        val standard = McpOkHttpRelayClient.defaultClient(deviceTier = DeviceTier.STANDARD)
        val highEnd = McpOkHttpRelayClient.defaultClient(deviceTier = DeviceTier.HIGH_END)

        assertEquals(60_000, constrained.pingIntervalMillis)
        assertEquals(25_000, standard.pingIntervalMillis)
        assertEquals(25_000, highEnd.pingIntervalMillis)

        for (client in listOf(constrained, standard, highEnd)) {
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertTrue(client.networkInterceptors.isNotEmpty())
        }
    }

    @Test
    fun `trimMemory evicts idle connections from ownedHttpClient`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val mcpBearerToken = McpLocalServer.generateBearerToken()
        val relayRegistrationToken = McpLocalServer.generateBearerToken()
        val scheduler = FakeScheduledExecutorService()

        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        httpServer.createContext("/keepalive") { ex ->
            val body = "ok".toByteArray()
            ex.responseHeaders.add("Connection", "keep-alive")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        httpServer.start()
        try {
            McpLocalServer(policy = policy, bridge = bridge, bearerToken = mcpBearerToken, port = 0).use { mcpServer ->
                McpOkHttpRelayClient(
                    rawRelayUrl = "ws://127.0.0.1:${httpServer.address.port}/relay",
                    relayRegistrationToken = relayRegistrationToken,
                    mcpServer = mcpServer,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    onStateChanged = {},
                    reconnectScheduler = scheduler,
                    isOnlineProvider = { false },
                    deviceTier = DeviceTier.CONSTRAINED,
                ).use { relayClient ->
                    val ownedClient = requireNotNull(relayClient.ownedHttpClient)
                    assertEquals(60_000, ownedClient.pingIntervalMillis)
                    val req = Request.Builder()
                        .url("http://127.0.0.1:${httpServer.address.port}/keepalive")
                        .build()
                    ownedClient.newCall(req).execute().use { resp ->
                        assertEquals(200, resp.code)
                        assertEquals("ok", resp.body.string())
                    }
                    assertTrue(ownedClient.connectionPool.idleConnectionCount() >= 1)

                    relayClient.trimMemory(MemoryTrimTier.NORMAL)

                    assertEquals(0, ownedClient.connectionPool.idleConnectionCount())
                }
            }
        } finally {
            httpServer.stop(0)
        }
    }
}
