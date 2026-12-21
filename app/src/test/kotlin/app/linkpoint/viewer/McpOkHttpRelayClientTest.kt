package app.linkpoint.viewer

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
import okhttp3.Request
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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

        @Volatile var lastMessageLatch: CountDownLatch? = null

        @Volatile var closed = false

        override fun request(): Request = req
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean {
            sentMessages += text
            lastMessageLatch?.countDown()
            return true
        }
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean {
            closed = true
            return true
        }
        override fun cancel() {
            closed = true
        }
    }

    private class RecordingWebSocketFactory : WebSocket.Factory {
        @Volatile var capturedRequest: Request? = null

        @Volatile var capturedListener: WebSocketListener? = null

        @Volatile var activeSocket: FakeWebSocket? = null

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            capturedRequest = request
            capturedListener = listener
            return FakeWebSocket(request).also { activeSocket = it }
        }
    }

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
                    it.status is McpRelayStatus.ReconnectingRetry &&
                        it.status.detail == "HTTP 302" &&
                        it.statusText == it.status.englishText()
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
                    socket.lastMessageLatch = pongLatch
                    listener.onMessage(socket, """{"type":"ping"}""")
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!socket.sentMessages.contains("""{"type":"pong"}""") && System.nanoTime() < deadline) {
                        val _ = pongLatch.await(50, TimeUnit.MILLISECONDS)
                    }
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
}
