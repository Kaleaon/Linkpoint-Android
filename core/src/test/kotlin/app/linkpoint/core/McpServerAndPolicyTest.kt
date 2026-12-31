package app.linkpoint.core

import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPermissionProfile
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

class McpServerAndPolicyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeBridge : McpSessionBridge {
        val executedTools = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val readResources = CopyOnWriteArrayList<String>()
        val killCount = AtomicInteger(0)

        override suspend fun executeTool(
            toolName: String,
            arguments: JsonObject,
        ): McpExecutionResult {
            executedTools += toolName to arguments
            return McpExecutionResult(text = "{\"ok\":true,\"tool\":\"$toolName\"}")
        }

        override suspend fun readResource(uri: String): McpExecutionResult {
            readResources += uri
            return McpExecutionResult(text = "{\"uri\":\"$uri\",\"status\":\"CONNECTED\"}")
        }

        override fun onKillSwitchTriggered() {
            killCount.incrementAndGet()
        }
    }

    private data class RawHttpResponse(
        val statusCode: Int,
        val body: String,
    )

    /**
     * Raw HTTP/1.1 client over `java.net.Socket` so security headers (`Origin`, `Host`)
     * are transmitted verbatim on the wire without JDK `HttpURLConnection` header stripping.
     */
    private fun postMcpRaw(
        port: Int,
        body: String,
        token: String? = null,
        hostHeader: String = "127.0.0.1:$port",
        originHeader: String? = null,
    ): RawHttpResponse {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            val req =
                buildString {
                    append("POST /mcp HTTP/1.1\r\n")
                    append("Host: ").append(hostHeader).append("\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    if (token != null) {
                        append("Authorization: Bearer ").append(token).append("\r\n")
                    }
                    if (originHeader != null) {
                        append("Origin: ").append(originHeader).append("\r\n")
                    }
                    append("Connection: close\r\n\r\n")
                }
            val headerBytes = req.toByteArray(Charsets.UTF_8)
            val payload = ByteArray(headerBytes.size + bodyBytes.size)
            System.arraycopy(headerBytes, 0, payload, 0, headerBytes.size)
            System.arraycopy(bodyBytes, 0, payload, headerBytes.size, bodyBytes.size)
            try {
                val out = sock.getOutputStream()
                out.write(payload)
                out.flush()
            } catch (_: SocketException) {
                // Server may reject an overflow connection with HTTP 503 and close before the client write finishes.
            }

            val raw = BufferedInputStream(sock.getInputStream()).readBytes().toString(Charsets.UTF_8)
            val splitIdx = raw.indexOf("\r\n\r\n")
            val head = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
            val responseBody = if (splitIdx >= 0) raw.substring(splitIdx + 4) else ""
            val statusLine = head.lineSequence().firstOrNull().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            return RawHttpResponse(code, responseBody)
        }
    }

    @Test
    fun `rejects missing or invalid bearer token with 401 and blocks DNS rebinding headers with 403`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port
            val initBody =
                """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"TestClient"}}}"""

            // Missing auth -> 401
            val noAuth = postMcpRaw(port = port, body = initBody, token = null)
            assertEquals(401, noAuth.statusCode)

            // Wrong auth -> 401
            val badAuth = postMcpRaw(port = port, body = initBody, token = "wrong-token-0123456789abcdef")
            assertEquals(401, badAuth.statusCode)

            // Evil Origin header -> 403
            val evilOrigin =
                postMcpRaw(
                    port = port,
                    body = initBody,
                    token = token,
                    originHeader = "https://evil.example.com",
                )
            assertEquals(403, evilOrigin.statusCode)

            // Evil Host header -> 403
            val evilHost =
                postMcpRaw(
                    port = port,
                    body = initBody,
                    token = token,
                    hostHeader = "evil.example.com:$port",
                )
            assertEquals(403, evilHost.statusCode)

            // Valid loopback request -> 200 with protocol 2025-03-26
            val ok = postMcpRaw(port = port, body = initBody, token = token)
            assertEquals(200, ok.statusCode)
            val parsed = Json.parseToJsonElement(ok.body).jsonObject
            assertEquals(
                McpCatalog.PROTOCOL_VERSION,
                parsed["result"]
                    ?.jsonObject
                    ?.get("protocolVersion")
                    ?.jsonPrimitive
                    ?.content,
            )
        }
    }

    @Test
    fun `lists tools resources prompts and executes default-allow read-only tools`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port

            val toolsResp = postMcpRaw(port, """{"jsonrpc":"2.0","id":1,"method":"tools/list"}""", token)
            assertEquals(200, toolsResp.statusCode)
            val tools =
                Json
                    .parseToJsonElement(toolsResp.body)
                    .jsonObject["result"]!!
                    .jsonObject["tools"]!!
                    .jsonArray
            assertEquals(McpCatalog.TOOLS.size, tools.size)

            val resResp = postMcpRaw(port, """{"jsonrpc":"2.0","id":2,"method":"resources/list"}""", token)
            assertEquals(200, resResp.statusCode)
            val resources =
                Json
                    .parseToJsonElement(
                        resResp.body,
                    ).jsonObject["result"]!!
                    .jsonObject["resources"]!!
                    .jsonArray
            assertEquals(McpCatalog.RESOURCES.size, resources.size)

            val readResp =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"linkpoint://session/status"}}""",
                    token,
                )
            assertEquals(200, readResp.statusCode)
            assertTrue(readResp.body.contains("CONNECTED"))

            val promptsResp = postMcpRaw(port, """{"jsonrpc":"2.0","id":4,"method":"prompts/list"}""", token)
            assertEquals(200, promptsResp.statusCode)
            assertTrue(promptsResp.body.contains("photo_director"))

            val callResp =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"get_avatar_status","arguments":{}}}""",
                    token,
                )
            assertEquals(200, callResp.statusCode)
            assertEquals(1, bridge.executedTools.size)
            assertEquals("get_avatar_status", bridge.executedTools.first().first)
            assertTrue(
                policy.auditLog.value.any {
                    it.action == "get_avatar_status" &&
                        it.decision == McpAuditDecision.ALLOWED
                },
            )
        }
    }

    @Test
    fun `enforces confirmation floor on world-build tools and live approval queue`() {
        val policy = McpPolicyController(approvalTimeoutMs = 5_000L)
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        // Default OFF for rez_prim; attempting to elevate to ALLOW clamps to ASK
        assertEquals(McpToolPermission.OFF, policy.permissionFor("rez_prim"))
        policy.setPermission("rez_prim", McpToolPermission.ALLOW)
        assertEquals(McpToolPermission.ASK, policy.permissionFor("rez_prim"))

        // Reset back to OFF and verify blocked call never touches bridge
        policy.setPermission("rez_prim", McpToolPermission.OFF)
        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port
            val blocked =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"rez_prim","arguments":{"shape":"box"}}}""",
                    token,
                )
            assertEquals(200, blocked.statusCode)
            val resultObj = Json.parseToJsonElement(blocked.body).jsonObject["result"]!!.jsonObject
            assertEquals(true, resultObj["isError"]?.jsonPrimitive?.booleanOrNull)
            assertEquals(0, bridge.executedTools.size)

            // Now test ASK tool (send_local_chat) with async human-in-the-loop Approve Once
            val exec = Executors.newSingleThreadExecutor()
            try {
                val future =
                    exec.submit<RawHttpResponse> {
                        postMcpRaw(
                            port,
                            """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"send_local_chat","arguments":{"message":"Hello world"}}}""",
                            token,
                        )
                    }

                // Wait for pending approval card
                val pending =
                    runBlocking {
                        withTimeout(3_000L) {
                            policy.pendingApprovals.first { it.isNotEmpty() }.first()
                        }
                    }
                policy.resolveApproval(pending.id, McpApprovalChoice.APPROVE_ONCE)

                val approvedResp = future.get(3, TimeUnit.SECONDS)
                assertEquals(200, approvedResp.statusCode)
                val approvedObj = Json.parseToJsonElement(approvedResp.body).jsonObject["result"]!!.jsonObject
                assertFalse(approvedObj["isError"]?.jsonPrimitive?.booleanOrNull == true)
                assertEquals(1, bridge.executedTools.size)
                assertEquals("send_local_chat", bridge.executedTools.first().first)
            } finally {
                exec.shutdownNow()
            }
        }
    }

    @Test
    fun `auto-denies timed-out approvals and emergency kill switch halts all actions until re-armed`() {
        // 1. Timeout fail-safe deny
        val shortPolicy = McpPolicyController(approvalTimeoutMs = 150L)
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = shortPolicy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val resp =
                postMcpRaw(
                    server.endpoint.port,
                    """{"jsonrpc":"2.0","id":20,"method":"tools/call","params":{"name":"send_local_chat","arguments":{"message":"Timeout test"}}}""",
                    token,
                )
            assertEquals(200, resp.statusCode)
            val resultObj = Json.parseToJsonElement(resp.body).jsonObject["result"]!!.jsonObject
            assertEquals(true, resultObj["isError"]?.jsonPrimitive?.booleanOrNull)
            assertEquals(0, bridge.executedTools.size)
            assertTrue(shortPolicy.auditLog.value.any { it.decision == McpAuditDecision.TIMED_OUT })
        }

        // 2. Kill switch cancels pending request, triggers bridge hook, blocks further tools until reset
        val policy = McpPolicyController(approvalTimeoutMs = 5_000L)
        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port
            val exec = Executors.newSingleThreadExecutor()
            try {
                val future =
                    exec.submit<RawHttpResponse> {
                        postMcpRaw(
                            port,
                            """{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"walk_to_position","arguments":{"x":140,"y":130}}}""",
                            token,
                        )
                    }
                runBlocking {
                    withTimeout(3_000L) {
                        policy.pendingApprovals.first { it.isNotEmpty() }
                    }
                }
                assertTrue(policy.pendingApprovals.value.isNotEmpty())
                policy.triggerKillSwitch(McpKillSwitchSource.USER) { bridge.onKillSwitchTriggered() }

                val killedResp = future.get(3, TimeUnit.SECONDS)
                assertEquals(200, killedResp.statusCode)
                assertEquals(1, bridge.killCount.get())
                assertTrue(policy.killSwitchEngaged.value)
                assertEquals(0, bridge.executedTools.size)

                // Even read-only ALLOW tools are blocked while Kill Switch is engaged
                val blockedRead =
                    postMcpRaw(
                        port,
                        """{"jsonrpc":"2.0","id":22,"method":"tools/call","params":{"name":"get_avatar_status","arguments":{}}}""",
                        token,
                    )
                val blockedObj = Json.parseToJsonElement(blockedRead.body).jsonObject["result"]!!.jsonObject
                assertEquals(true, blockedObj["isError"]?.jsonPrimitive?.booleanOrNull)
                assertEquals(0, bridge.executedTools.size)

                // Re-arm -> read-only tools work again
                policy.resetKillSwitch()
                assertFalse(policy.killSwitchEngaged.value)
                val okAgain =
                    postMcpRaw(
                        port,
                        """{"jsonrpc":"2.0","id":23,"method":"tools/call","params":{"name":"get_avatar_status","arguments":{}}}""",
                        token,
                    )
                val okObj = Json.parseToJsonElement(okAgain.body).jsonObject["result"]!!.jsonObject
                assertFalse(okObj["isError"]?.jsonPrimitive?.booleanOrNull == true)
                assertEquals(1, bridge.executedTools.size)
            } finally {
                exec.shutdownNow()
            }
        }
    }

    @Test
    fun `remote public mode allows allowlisted tunnel host and rate-limits auth brute force`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()
        var nowMs = 1_000_000L

        McpLocalServer(
            policy = policy,
            bridge = bridge,
            bearerToken = token,
            advertisedHost = "127.0.0.1",
            bindAddress = "127.0.0.1",
            port = 0,
            accessScope = app.linkpoint.core.mcp.McpAccessScope.REMOTE_PUBLIC,
            allowedPublicHosts = setOf("mcp.linkpoint.example"),
            publicEndpointUrl = "https://mcp.linkpoint.example/mcp",
            clock = { nowMs },
        ).start().use { server ->
            val port = server.endpoint.port
            assertEquals("https://mcp.linkpoint.example/mcp", server.endpoint.mcpUrl)

            // Allowlisted public Host header succeeds
            val allowedInit =
                postMcpRaw(
                    port = port,
                    body =
                    """{"jsonrpc":"2.0","id":30,"method":"initialize",""" +
                        """"params":{"clientInfo":{"name":"RemoteClient"}}}""",
                    token = token,
                    hostHeader = "mcp.linkpoint.example",
                    originHeader = "https://mcp.linkpoint.example",
                )
            assertEquals(200, allowedInit.statusCode)

            // Unlisted host still blocked with 403
            val blockedHost =
                postMcpRaw(
                    port = port,
                    body = """{"jsonrpc":"2.0","id":31,"method":"initialize"}""",
                    token = token,
                    hostHeader = "attacker.example",
                )
            assertEquals(403, blockedHost.statusCode)

            // 5 invalid Bearer attempts trigger 429 rate-limit even for valid token until cooldown expires
            repeat(5) {
                val fail =
                    postMcpRaw(
                        port,
                        """{"jsonrpc":"2.0","id":32,"method":"tools/list"}""",
                        "bad-token-0123456789abcdef",
                    )
                assertEquals(401, fail.statusCode)
            }
            val lockedOut = postMcpRaw(port, """{"jsonrpc":"2.0","id":33,"method":"tools/list"}""", token)
            assertEquals(429, lockedOut.statusCode)

            // Advance fake clock past 60s lockout -> valid token works again
            nowMs += 65_000L
            val unlocked = postMcpRaw(port, """{"jsonrpc":"2.0","id":34,"method":"tools/list"}""", token)
            assertEquals(200, unlocked.statusCode)
        }
    }

    @Test
    fun `validates relay and public URLs safely and routes authenticated WSS relay frames`() {
        val wsPublic =
            app.linkpoint.core.mcp.McpRelayProtocol
                .validateRelayUrl("ws://relay.example.com/mcp")
        assertTrue(wsPublic is app.linkpoint.core.mcp.McpUrlValidation.Invalid)

        val metaUrl =
            app.linkpoint.core.mcp.McpRelayProtocol.validatePublicEndpointUrl(
                "https://169.254.169.254/latest",
            )
        assertTrue(metaUrl is app.linkpoint.core.mcp.McpUrlValidation.Invalid)

        val userInfoUrl =
            app.linkpoint.core.mcp.McpRelayProtocol.validateRelayUrl(
                "wss://user:pass@relay.example.com/ws",
            )
        assertTrue(userInfoUrl is app.linkpoint.core.mcp.McpUrlValidation.Invalid)

        val normalizedPublic =
            app.linkpoint.core.mcp.McpRelayProtocol.validatePublicEndpointUrl(
                "https://my-phone.example.org",
            )
        assertTrue(normalizedPublic is app.linkpoint.core.mcp.McpUrlValidation.Valid)
        assertEquals(
            "https://my-phone.example.org/mcp",
            (normalizedPublic as app.linkpoint.core.mcp.McpUrlValidation.Valid).normalizedUrl,
        )

        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()
        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            // Ping -> pong
            val pingOut =
                app.linkpoint.core.mcp.McpRelayProtocol.handleIncomingRelayFrame(
                    """{"type":"ping"}""",
                    server,
                )
            assertTrue(pingOut is app.linkpoint.core.mcp.McpRelayFrameOutcome.ReplyText)
            assertTrue((pingOut as app.linkpoint.core.mcp.McpRelayFrameOutcome.ReplyText).text.contains("pong"))

            // Invalid bearerToken in envelope -> Rejected & bridge untouched
            val badEnvelope =
                """{"bearerToken":"wrong-token","correlationId":"c1","payload":""" +
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call",""" +
                    """"params":{"name":"get_app_state","arguments":{}}}}"""
            val rejected =
                app.linkpoint.core.mcp.McpRelayProtocol
                    .handleIncomingRelayFrame(badEnvelope, server)
            assertTrue(rejected is app.linkpoint.core.mcp.McpRelayFrameOutcome.Rejected)
            assertEquals(0, bridge.executedTools.size)

            // Valid bearerToken in envelope -> executes tool & wraps mcp_response with correlationId
            val goodEnvelope =
                """{"bearerToken":"$token","clientName":"CloudAgent","correlationId":"c2","payload":""" +
                    """{"jsonrpc":"2.0","id":2,"method":"tools/call",""" +
                    """"params":{"name":"get_app_state","arguments":{}}}}"""
            val accepted =
                app.linkpoint.core.mcp.McpRelayProtocol
                    .handleIncomingRelayFrame(goodEnvelope, server)
            assertTrue(accepted is app.linkpoint.core.mcp.McpRelayFrameOutcome.ReplyText)
            val replyJson =
                Json
                    .parseToJsonElement(
                        (accepted as app.linkpoint.core.mcp.McpRelayFrameOutcome.ReplyText).text,
                    ).jsonObject
            assertEquals("mcp_response", replyJson["type"]?.jsonPrimitive?.content)
            assertEquals("c2", replyJson["correlationId"]?.jsonPrimitive?.content)
            assertEquals(1, bridge.executedTools.size)
            assertEquals("get_app_state", bridge.executedTools.first().first)
        }
    }

    @Test
    fun `permission profiles apply full app test mode while clamping world build and redacting audit secrets`() {
        val policy = McpPolicyController()
        policy.applyPermissionProfile(app.linkpoint.core.mcp.McpPermissionProfile.FULL_APP_TEST)

        assertEquals(McpToolPermission.ALLOW, policy.permissionFor("navigate_app"))
        assertEquals(McpToolPermission.ASK, policy.permissionFor("manage_session"))
        assertEquals(McpToolPermission.ALLOW, policy.permissionFor("run_app_test_suite"))
        // World Building confirmation floor must remain clamped to ASK even in full test mode
        assertEquals(McpToolPermission.ASK, policy.permissionFor("rez_prim"))
        assertEquals(McpToolPermission.ASK, policy.permissionFor("rename_object"))

        // Verify password arguments are redacted in audit summaries
        runBlocking {
            val bridge = FakeBridge()
            val execution = async {
                policy.authorizeAndExecuteTool(
                    clientName = "QA",
                    toolName = "manage_session",
                    arguments =
                    kotlinx.serialization.json.buildJsonObject {
                        put("action", kotlinx.serialization.json.JsonPrimitive("login_credentials"))
                        put("password", kotlinx.serialization.json.JsonPrimitive("SuperSecretPassword123"))
                    },
                    bridge = bridge,
                )
            }
            val pending = withTimeout(5_000L) {
                policy.pendingApprovals.first { list -> list.any { it.toolName == "manage_session" } }
                    .first { it.toolName == "manage_session" }
            }
            assertFalse("manage_session must not allow session-wide approval", pending.canApproveForSession)
            assertTrue(policy.resolveApproval(pending.id, McpApprovalChoice.APPROVE_ONCE))
            val _ = execution.await()
            val entry = policy.auditLog.value.first { it.action == "manage_session" }
            assertFalse("Password leaked in audit log!", entry.summary.contains("SuperSecretPassword123"))
            assertTrue(entry.summary.contains("password=[REDACTED]"))
        }

        // Verify McpExecutionResult image attachment serializes as MCP image content block
        val imageBridge =
            object : McpSessionBridge {
                override suspend fun executeTool(
                    toolName: String,
                    arguments: JsonObject,
                ): McpExecutionResult = McpExecutionResult(
                    text = "{\"captured\":true}",
                    imageBase64 = "AQIDBA==",
                    imageMimeType = "image/jpeg",
                )

                override suspend fun readResource(uri: String) = McpExecutionResult(text = "{}")

                override fun onKillSwitchTriggered() = Unit
            }
        val token = McpLocalServer.generateBearerToken()
        McpLocalServer(policy = policy, bridge = imageBridge, bearerToken = token, port = 0).start().use { server ->
            val resp =
                postMcpRaw(
                    server.endpoint.port,
                    """{"jsonrpc":"2.0","id":40,"method":"tools/call","params":{"name":"capture_viewport_and_scene","arguments":{}}}""",
                    token,
                )
            assertEquals(200, resp.statusCode)
            val content =
                Json
                    .parseToJsonElement(resp.body)
                    .jsonObject["result"]!!
                    .jsonObject["content"]!!
                    .jsonArray
            assertEquals(2, content.size)
            assertEquals("text", content[0].jsonObject["type"]?.jsonPrimitive?.content)
            assertEquals("image", content[1].jsonObject["type"]?.jsonPrimitive?.content)
            assertEquals("AQIDBA==", content[1].jsonObject["data"]?.jsonPrimitive?.content)
            assertEquals("image/jpeg", content[1].jsonObject["mimeType"]?.jsonPrimitive?.content)
        }
    }

    private fun postMcpRawToHost(
        host: String,
        port: Int,
        body: String,
        token: String,
        hostHeader: String = "$host:$port",
    ): RawHttpResponse {
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        Socket(host, port).use { sock ->
            sock.soTimeout = 3000
            val req =
                buildString {
                    append("POST /mcp HTTP/1.1\r\n")
                    append("Host: ").append(hostHeader).append("\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    append("Authorization: Bearer ").append(token).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }
            sock.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().write(bodyBytes)
            sock.getOutputStream().flush()

            val raw = BufferedInputStream(sock.getInputStream()).readBytes().toString(Charsets.UTF_8)
            val splitIdx = raw.indexOf("\r\n\r\n")
            val head = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
            val responseBody = if (splitIdx >= 0) raw.substring(splitIdx + 4) else ""
            val statusLine = head.lineSequence().firstOrNull().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            return RawHttpResponse(code, responseBody)
        }
    }

    private fun postMcpTlsPinned(
        host: String,
        port: Int,
        body: String,
        token: String,
        expectedSha256Fingerprint: String,
        hostHeader: String = "$host:$port",
    ): Pair<RawHttpResponse, X509Certificate> {
        var capturedCert: X509Certificate? = null
        val pinningTm =
            object : X509TrustManager {
                override fun checkClientTrusted(
                    chain: Array<X509Certificate>?,
                    authType: String?,
                ) = Unit

                override fun checkServerTrusted(
                    chain: Array<X509Certificate>?,
                    authType: String?,
                ) {
                    val leaf = chain?.firstOrNull() ?: throw SecurityException("Missing server certificate")
                    val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                    val actualFp =
                        digest.toHexString(
                            HexFormat {
                                upperCase = true
                                bytes.byteSeparator = ":"
                            },
                        )
                    if (actualFp != expectedSha256Fingerprint) {
                        throw SecurityException(
                            "Fingerprint mismatch: expected $expectedSha256Fingerprint, got $actualFp",
                        )
                    }
                    capturedCert = leaf
                }

                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
        val sslCtx =
            SSLContext.getInstance("TLS").apply {
                init(null, arrayOf(pinningTm), SecureRandom())
            }
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        (sslCtx.socketFactory.createSocket(host, port) as SSLSocket).use { sock ->
            sock.soTimeout = 5000
            sock.startHandshake()
            val req =
                buildString {
                    append("POST /mcp HTTP/1.1\r\n")
                    append("Host: ").append(hostHeader).append("\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                    append("Authorization: Bearer ").append(token).append("\r\n")
                    append("Connection: close\r\n\r\n")
                }
            sock.getOutputStream().write(req.toByteArray(Charsets.UTF_8))
            sock.getOutputStream().write(bodyBytes)
            sock.getOutputStream().flush()

            val raw = BufferedInputStream(sock.getInputStream()).readBytes().toString(Charsets.UTF_8)
            val splitIdx = raw.indexOf("\r\n\r\n")
            val head = if (splitIdx >= 0) raw.substring(0, splitIdx) else raw
            val responseBody = if (splitIdx >= 0) raw.substring(splitIdx + 4) else ""
            val statusLine = head.lineSequence().firstOrNull().orEmpty()
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: 0
            return RawHttpResponse(code, responseBody) to checkNotNull(capturedCert)
        }
    }

    private fun findLivePrivateLanIpv4(): String? {
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
        return Collections
            .list(ifaces)
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .firstOrNull { McpRelayProtocol.isPrivateLanIpv4(it) }
    }

    private fun assertRejectsStart(
        bindAddress: String,
        advertisedHost: String,
        scope: McpAccessScope,
    ) {
        val server =
            McpLocalServer(
                policy = McpPolicyController(),
                bridge = FakeBridge(),
                bearerToken = McpLocalServer.generateBearerToken(),
                advertisedHost = advertisedHost,
                bindAddress = bindAddress,
                port = 0,
                accessScope = scope,
            )
        try {
            server.start().close()
            fail(
                "Expected McpLocalServer.start() to reject bindAddress=$bindAddress advertisedHost=$advertisedHost scope=$scope",
            )
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun `rejects wildcard 0_0_0_0 bind in REMOTE_PUBLIC and enforces scope-specific bind addresses`() {
        // Wildcard addresses are prohibited in every scope
        for (scope in McpAccessScope.entries) {
            assertRejectsStart("0.0.0.0", "127.0.0.1", scope)
            assertRejectsStart("::", "127.0.0.1", scope)
        }

        // REMOTE_PUBLIC, LOOPBACK, INTERNET_RELAY must bind strictly to loopback
        assertRejectsStart("192.168.1.50", "192.168.1.50", McpAccessScope.REMOTE_PUBLIC)
        assertRejectsStart("192.168.1.50", "192.168.1.50", McpAccessScope.LOOPBACK)
        assertRejectsStart("192.168.1.50", "192.168.1.50", McpAccessScope.INTERNET_RELAY)

        // LAN must bind strictly to a private RFC-1918 IPv4 matching advertisedHost
        assertRejectsStart("127.0.0.1", "127.0.0.1", McpAccessScope.LAN)
        assertRejectsStart("8.8.8.8", "8.8.8.8", McpAccessScope.LAN)
        assertRejectsStart("192.168.1.50", "127.0.0.1", McpAccessScope.LAN)
        assertRejectsStart("192.168.1.50", "192.168.1.51", McpAccessScope.LAN)

        // Host header check must not fall back to allowing arbitrary LAN IPs via 0.0.0.0
        assertFalse(
            McpLocalServer.isAllowedHostHeader(
                hostHeader = "192.168.1.99:8765",
                advertisedHost = "192.168.1.50",
                bindAddress = "0.0.0.0",
                scope = McpAccessScope.LAN,
            ),
        )
        assertTrue(
            McpLocalServer.isAllowedHostHeader(
                hostHeader = "192.168.1.50:8765",
                advertisedHost = "192.168.1.50",
                bindAddress = "192.168.1.50",
                scope = McpAccessScope.LAN,
            ),
        )
    }

    @Test
    fun `rejects plaintext HTTP connections when TLS is required and serves pinned TLS requests`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()
        val initBody =
            """{"jsonrpc":"2.0","id":50,"method":"initialize","params":{"clientInfo":{"name":"TlsClient"}}}"""

        // 1. Always verify TLS plaintext rejection + pinned TLS handshake on loopback with requireTls=true
        McpLocalServer(
            policy = policy,
            bridge = bridge,
            bearerToken = token,
            port = 0,
            requireTls = true,
        ).start().use { server ->
            val ep = server.endpoint
            assertTrue("TLS must be enabled", ep.tlsEnabled)
            assertTrue("Endpoint URL must use https://", ep.mcpUrl.startsWith("https://127.0.0.1:"))
            val fp = ep.tlsCertSha256Fingerprint
            assertNotNull("TLS SHA-256 fingerprint must be exposed", fp)
            assertEquals(95, fp!!.length) // 32 hex pairs + 31 colons

            // Plaintext HTTP over raw TCP socket must be rejected (no HTTP 200)
            val plaintextStatus =
                runCatching {
                    postMcpRawToHost("127.0.0.1", ep.port, initBody, token).statusCode
                }.getOrDefault(0)
            assertEquals("Plaintext HTTP must be rejected on TLS socket", 0, plaintextStatus)

            // Pinned TLS request succeeds
            val (tlsResp, peerCert) = postMcpTlsPinned("127.0.0.1", ep.port, initBody, token, fp)
            assertEquals(200, tlsResp.statusCode)
            assertTrue(tlsResp.body.contains(McpCatalog.PROTOCOL_VERSION))
            val sanIps =
                peerCert.subjectAlternativeNames
                    ?.filter { it[0] == 7 }
                    ?.map { it[1].toString() }
                    .orEmpty()
            assertTrue("Certificate SAN must include 127.0.0.1, got $sanIps", "127.0.0.1" in sanIps)
        }

        // 2. When a live private RFC-1918 IPv4 interface exists, verify LAN mode binds strictly to it with mandatory TLS
        val lanIp = findLivePrivateLanIpv4()
        if (lanIp != null) {
            McpLocalServer(
                policy = policy,
                bridge = bridge,
                bearerToken = token,
                advertisedHost = lanIp,
                bindAddress = lanIp,
                port = 0,
                accessScope = McpAccessScope.LAN,
            ).start().use { server ->
                val ep = server.endpoint
                assertEquals(lanIp, ep.bindAddress)
                assertEquals(lanIp, ep.advertisedHost)
                assertTrue("Non-loopback LAN listener must enforce TLS automatically", ep.tlsEnabled)
                assertEquals("https://$lanIp:${ep.port}/mcp", ep.mcpUrl)
                val fp = checkNotNull(ep.tlsCertSha256Fingerprint)

                // Plaintext HTTP connection to the LAN IPv4 address must be rejected
                val plaintextStatus =
                    runCatching {
                        postMcpRawToHost(lanIp, ep.port, initBody, token).statusCode
                    }.getOrDefault(0)
                assertEquals("Non-loopback plaintext HTTP must be rejected", 0, plaintextStatus)

                // Pinned TLS connection to the LAN IPv4 address succeeds
                val (tlsResp, peerCert) = postMcpTlsPinned(lanIp, ep.port, initBody, token, fp)
                assertEquals(200, tlsResp.statusCode)
                assertTrue(tlsResp.body.contains(McpCatalog.PROTOCOL_VERSION))
                val sanIps =
                    peerCert.subjectAlternativeNames
                        ?.filter { it[0] == 7 }
                        ?.map { it[1].toString() }
                        .orEmpty()
                assertTrue("LAN certificate SAN must include $lanIp, got $sanIps", lanIp in sanIps)
            }
        }
    }

    @Test
    fun `extendApproval extends expiresAtMs 10 times, rejects 11th extension, and still fails closed with TIMED_OUT`() = runBlocking {
        var nowMs = 100_000L
        val policy = McpPolicyController(
            approvalTimeoutMs = 120L,
            clock = { nowMs },
            extensionIncrementMs = 45_000L,
            maxApprovalExtensions = McpPolicyController.MAX_APPROVAL_EXTENSIONS,
        )
        policy.setPermission("rez_prim", McpToolPermission.ASK)
        val bridge = FakeBridge()

        val exec = Executors.newSingleThreadExecutor()
        try {
            val fut = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "AssistiveClient",
                        toolName = "rez_prim",
                        arguments = JsonObject(emptyMap()),
                        bridge = bridge,
                    )
                }
            }

            val initial = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            assertEquals(100_000L + 120L, initial.expiresAtMs)
            assertEquals(0, initial.extensionsUsed)
            assertTrue(initial.canExtend)

            // Extend 10 times (WCAG SCR1: at least 10 extensions)
            var expectedExpiresAt = initial.expiresAtMs
            for (i in 1..10) {
                assertTrue("Extension #$i should succeed", policy.extendApproval(initial.id))
                expectedExpiresAt += 45_000L
                val updated = policy.pendingApprovals.value.first { it.id == initial.id }
                assertEquals(expectedExpiresAt, updated.expiresAtMs)
                assertEquals(i, updated.extensionsUsed)
                assertEquals(i < 10, updated.canExtend)
            }

            // 11th extension must be rejected
            assertFalse("Extension #11 must be rejected after cap", policy.extendApproval(initial.id))
            assertEquals(expectedExpiresAt, policy.pendingApprovals.value.first { it.id == initial.id }.expiresAtMs)

            // Advance fake clock past final deadline so the dynamic deadline loop times out cleanly
            nowMs = expectedExpiresAt + 1L
            val result = fut.get(5, TimeUnit.SECONDS)
            assertTrue("Unattended extended approval must still fail closed", result.isError)
            assertTrue(
                "Audit log must record TIMED_OUT",
                policy.auditLog.value.any { it.action == "rez_prim" && it.decision == McpAuditDecision.TIMED_OUT },
            )
            assertTrue("Timed-out tool must never execute", bridge.executedTools.isEmpty())
            assertTrue("Pending approval queue must be cleared", policy.pendingApprovals.value.isEmpty())
        } finally {
            exec.shutdownNow()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `extendApproval keeps request alive past original deadline and allows late approval`() = runTest {
        val baseNowMs = 100_000L
        val policy = McpPolicyController(
            approvalTimeoutMs = 150L,
            clock = { baseNowMs + testScheduler.currentTime },
            extensionIncrementMs = 500L,
            maxApprovalExtensions = McpPolicyController.MAX_APPROVAL_EXTENSIONS,
        )
        policy.setPermission("rez_prim", McpToolPermission.ASK)
        val bridge = FakeBridge()

        val authDeferred = async {
            policy.authorizeAndExecuteTool(
                clientName = "AssistiveClient",
                toolName = "rez_prim",
                arguments = JsonObject(emptyMap()),
                bridge = bridge,
            )
        }

        runCurrent()
        val pending = policy.pendingApprovals.value.single()
        assertTrue(policy.extendApproval(pending.id))

        // Advance virtual time past the original 150ms deadline while still within the extended 650ms window.
        advanceTimeBy(250L)
        runCurrent()
        assertFalse("Request must still be pending past original deadline", authDeferred.isCompleted)
        assertTrue(policy.resolveApproval(pending.id, McpApprovalChoice.APPROVE_ONCE))

        val result = authDeferred.await()
        assertFalse("Late approval within extended deadline must succeed", result.isError)
        assertEquals(1, bridge.executedTools.size)
        assertTrue(
            policy.auditLog.value.any {
                it.action == "rez_prim" && it.decision == McpAuditDecision.APPROVED_ONCE
            },
        )
    }

    @Test
    fun `setApprovalTimeoutMs clamps to 45s-450s presets and applies to new requests`() = runBlocking {
        val fixedNow = 500_000L
        val policy = McpPolicyController(clock = { fixedNow })
        assertEquals(45_000L, policy.approvalTimeoutMs.value)
        assertEquals(listOf(45_000L, 90_000L, 180_000L, 450_000L), McpPolicyController.APPROVAL_TIMEOUT_PRESETS_MS)

        policy.setApprovalTimeoutMs(10_000L)
        assertEquals(45_000L, policy.approvalTimeoutMs.value)

        policy.setApprovalTimeoutMs(999_000L)
        assertEquals(450_000L, policy.approvalTimeoutMs.value)

        policy.setApprovalTimeoutMs(180_000L)
        assertEquals(180_000L, policy.approvalTimeoutMs.value)

        policy.setPermission("rez_prim", McpToolPermission.ASK)
        val bridge = FakeBridge()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val fut = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "PresetClient",
                        toolName = "rez_prim",
                        arguments = JsonObject(emptyMap()),
                        bridge = bridge,
                    )
                }
            }
            val pending = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            assertEquals(fixedNow + 180_000L, pending.expiresAtMs)
            assertTrue(policy.resolveApproval(pending.id, McpApprovalChoice.DENY))
            val res = fut.get(3, TimeUnit.SECONDS)
            assertTrue(res.isError)
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun `resetSessionState clears session approvals, pending prompts, and audit log while preserving persistent config`() = runBlocking {
        val policy = McpPolicyController(approvalTimeoutMs = 90_000L)
        policy.setPermission("send_local_chat", McpToolPermission.ASK)
        policy.setPermission("walk_to_position", McpToolPermission.ALLOW)
        policy.setApprovalTimeoutMs(180_000L)
        val bridge = FakeBridge()

        assertEquals(0L, policy.currentSessionEpoch())
        assertEquals(0L, policy.sessionEpoch.value)

        // 1. Approve send_local_chat for session on sandbox grid
        val exec = Executors.newSingleThreadExecutor()
        try {
            val firstCall = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "SandboxAgent",
                        toolName = "send_local_chat",
                        arguments = kotlinx.serialization.json.buildJsonObject {
                            put("message", kotlinx.serialization.json.JsonPrimitive("Sandbox message"))
                        },
                        bridge = bridge,
                    )
                }
            }
            val firstPending = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            assertEquals(0L, firstPending.sessionEpoch)
            assertTrue(policy.resolveApproval(firstPending.id, McpApprovalChoice.APPROVE_FOR_SESSION))
            val firstResult = firstCall.get(3, TimeUnit.SECONDS)
            assertFalse(firstResult.isError)
            assertEquals(1, bridge.executedTools.size)
            assertTrue(policy.auditLog.value.isNotEmpty())

            // Subsequent call auto-allows within the same session
            val secondResult = policy.authorizeAndExecuteTool(
                clientName = "SandboxAgent",
                toolName = "send_local_chat",
                arguments = kotlinx.serialization.json.buildJsonObject {
                    put("message", kotlinx.serialization.json.JsonPrimitive("Second sandbox message"))
                },
                bridge = bridge,
            )
            assertFalse(secondResult.isError)
            assertEquals(2, bridge.executedTools.size)

            // Start a new pending approval on rez_prim before grid switch
            policy.setPermission("rez_prim", McpToolPermission.ASK)
            val pendingCall = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "SandboxAgent",
                        toolName = "rez_prim",
                        arguments = kotlinx.serialization.json.buildJsonObject {
                            put("shape", kotlinx.serialization.json.JsonPrimitive("box"))
                        },
                        bridge = bridge,
                    )
                }
            }
            val pendingBeforeReset = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            assertEquals(0L, pendingBeforeReset.sessionEpoch)

            // 2. Switch grid -> resetSessionState(clearAuditLog = true)
            policy.resetSessionState(reason = "grid_switch", clearAuditLog = true)

            val cancelledResult = pendingCall.get(3, TimeUnit.SECONDS)
            assertTrue("Pending approval cancelled by session reset must fail closed", cancelledResult.isError)
            assertEquals(2, bridge.executedTools.size)
            assertEquals(1L, policy.currentSessionEpoch())
            assertEquals(1L, policy.sessionEpoch.value)
            assertTrue("Pending approvals must be empty after reset", policy.pendingApprovals.value.isEmpty())
            assertTrue("Audit log must be cleared when clearAuditLog=true", policy.auditLog.value.isEmpty())
            assertFalse(
                "Session reset must never record a KILLED audit event",
                policy.auditLog.value.any { it.decision == McpAuditDecision.KILLED },
            )

            // Stale resolution/extension attempts must return false
            assertFalse(policy.resolveApproval(pendingBeforeReset.id, McpApprovalChoice.APPROVE_ONCE))
            assertFalse(policy.extendApproval(pendingBeforeReset.id))

            // Persistent user configuration must remain intact
            assertEquals(McpToolPermission.ASK, policy.permissionFor("send_local_chat"))
            assertEquals(McpToolPermission.ALLOW, policy.permissionFor("walk_to_position"))
            assertEquals(180_000L, policy.approvalTimeoutMs.value)
            assertFalse(policy.killSwitchEngaged.value)

            // 3. Previously session-approved tool must prompt again on the new grid with epoch 1
            val mainGridCall = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "MainGridAgent",
                        toolName = "send_local_chat",
                        arguments = kotlinx.serialization.json.buildJsonObject {
                            put("message", kotlinx.serialization.json.JsonPrimitive("Main grid message"))
                        },
                        bridge = bridge,
                    )
                }
            }
            val mainGridPending = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            assertEquals(1L, mainGridPending.sessionEpoch)
            // Stale epoch 0 must be rejected even against a live epoch 1 request
            assertFalse(
                policy.resolveApproval(
                    requestId = mainGridPending.id,
                    choice = McpApprovalChoice.APPROVE_ONCE,
                    expectedSessionEpoch = 0L,
                ),
            )
            assertFalse(
                policy.extendApproval(
                    requestId = mainGridPending.id,
                    expectedSessionEpoch = 0L,
                ),
            )
            // Matching epoch 1 succeeds
            assertTrue(
                policy.resolveApproval(
                    requestId = mainGridPending.id,
                    choice = McpApprovalChoice.DENY,
                    expectedSessionEpoch = 1L,
                ),
            )
            val deniedMainGrid = mainGridCall.get(3, TimeUnit.SECONDS)
            assertTrue(deniedMainGrid.isError)
            assertEquals(2, bridge.executedTools.size)

            // 4. resetSessionState with clearAuditLog = false preserves audit log and engaged Kill Switch
            val auditCountBeforeDisconnect = policy.auditLog.value.size
            assertTrue(auditCountBeforeDisconnect > 0)
            policy.triggerKillSwitch(McpKillSwitchSource.USER)
            assertTrue(policy.killSwitchEngaged.value)
            policy.resetSessionState(reason = "disconnect_reconnecting", clearAuditLog = false)
            assertEquals(2L, policy.currentSessionEpoch())
            assertTrue("Kill switch must remain engaged across session reset", policy.killSwitchEngaged.value)
            assertTrue(
                "Audit log must be preserved when clearAuditLog=false",
                policy.auditLog.value.size >= auditCountBeforeDisconnect,
            )
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun `in-flight authorizeAndExecuteTool never invokes bridge executeTool after epoch advances`() = runBlocking {
        val policy = McpPolicyController(approvalTimeoutMs = 5_000L)
        policy.setPermission("send_local_chat", McpToolPermission.ASK)
        val bridge = FakeBridge()
        val exec = Executors.newSingleThreadExecutor()
        try {
            val call = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "RaceAgent",
                        toolName = "send_local_chat",
                        arguments = kotlinx.serialization.json.buildJsonObject {
                            put("message", kotlinx.serialization.json.JsonPrimitive("Should not execute"))
                        },
                        bridge = bridge,
                    )
                }
            }
            val pending = withTimeout(3_000L) {
                policy.pendingApprovals.first { it.isNotEmpty() }.first()
            }
            policy.resetSessionState(reason = "account_switch", clearAuditLog = true)
            assertFalse(policy.resolveApproval(pending.id, McpApprovalChoice.APPROVE_ONCE))
            val result = call.get(3, TimeUnit.SECONDS)
            assertTrue(result.isError)
            assertTrue(bridge.executedTools.isEmpty())
            assertTrue(policy.auditLog.value.isEmpty())
        } finally {
            exec.shutdownNow()
        }
    }

    /** Run a call that must surface a live approval card, deny it, and return its result. */
    private fun denyPromptedCall(
        policy: McpPolicyController,
        bridge: FakeBridge,
        toolName: String,
        arguments: JsonObject,
    ): McpExecutionResult {
        val exec = Executors.newSingleThreadExecutor()
        try {
            val call = exec.submit<McpExecutionResult> {
                runBlocking {
                    policy.authorizeAndExecuteTool(
                        clientName = "FullControlTest",
                        toolName = toolName,
                        arguments = arguments,
                        bridge = bridge,
                    )
                }
            }
            val pending = runBlocking {
                withTimeout(3_000L) {
                    policy.pendingApprovals.first { it.isNotEmpty() }.first()
                }
            }
            assertEquals(toolName, pending.toolName)
            assertTrue(policy.resolveApproval(pending.id, McpApprovalChoice.DENY))
            return call.get(3, TimeUnit.SECONDS)
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun `catalog exposes full-control era tools with exact schemas defaults and floors`() {
        assertEquals("1.2.0", McpCatalog.SERVER_VERSION)
        assertEquals("Full Control", McpPermissionProfile.FULL_CONTROL.label)
        assertTrue(McpPermissionProfile.FULL_CONTROL.description.contains("world-building"))
        assertTrue(McpPermissionProfile.FULL_CONTROL.description.contains("Emergency Kill Switch"))
        assertEquals(
            "tool names must stay unique",
            McpCatalog.TOOLS.size,
            McpCatalog.TOOLS.map { it.name }.distinct().size,
        )

        // name -> (category, defaultPermission, requireConfirmationFloor)
        val expectedMeta = mapOf(
            "capture_ui" to Triple(McpToolCategory.TESTING, McpToolPermission.ASK, false),
            "get_ui_tree" to Triple(McpToolCategory.READ_ONLY, McpToolPermission.ALLOW, false),
            "ui_interact" to Triple(McpToolCategory.APP_CONTROL, McpToolPermission.ASK, false),
            "get_diagnostics_bundle" to Triple(McpToolCategory.TESTING, McpToolPermission.ALLOW, false),
            "get_mcp_status" to Triple(McpToolCategory.READ_ONLY, McpToolPermission.ALLOW, false),
            "trigger_bug_report" to Triple(McpToolCategory.TESTING, McpToolPermission.ASK, false),
            "edit_object" to Triple(McpToolCategory.WORLD_BUILD, McpToolPermission.OFF, true),
            "voice_media_control" to Triple(McpToolCategory.SOCIAL, McpToolPermission.ASK, false),
            "get_social_summary" to Triple(McpToolCategory.READ_ONLY, McpToolPermission.ALLOW, false),
        )
        val expectedProps = mapOf(
            "capture_ui" to mapOf(
                "redactSensitive" to "boolean",
                "redactChat" to "boolean",
                "maxWidthPx" to "integer",
            ),
            "get_ui_tree" to mapOf(
                "maxNodes" to "integer",
                "maxDepth" to "integer",
                "includeDiagnostics" to "boolean",
            ),
            "ui_interact" to mapOf(
                "action" to "string",
                "text" to "string",
                "contentDescription" to "string",
                "testTag" to "string",
                "x" to "number",
                "y" to "number",
                "x2" to "number",
                "y2" to "number",
                "value" to "string",
                "direction" to "string",
                "timeoutMs" to "integer",
                "captureAfter" to "boolean",
                "treeAfter" to "boolean",
            ),
            "get_diagnostics_bundle" to mapOf(
                "includeUiCapture" to "boolean",
                "includeViewport" to "boolean",
                "includeTree" to "boolean",
            ),
            "get_mcp_status" to emptyMap(),
            "trigger_bug_report" to mapOf("title" to "string", "detail" to "string"),
            "edit_object" to mapOf(
                "action" to "string",
                "localId" to "integer",
                "x" to "number",
                "y" to "number",
                "z" to "number",
                "rotationX" to "number",
                "rotationY" to "number",
                "rotationZ" to "number",
                "scaleX" to "number",
                "scaleY" to "number",
                "scaleZ" to "number",
            ),
            "voice_media_control" to mapOf("action" to "string"),
            "get_social_summary" to emptyMap(),
        )
        val expectedRequired = mapOf(
            "ui_interact" to listOf("action"),
            "edit_object" to listOf("action", "localId"),
            "voice_media_control" to listOf("action"),
        )

        for ((name, meta) in expectedMeta) {
            val tool = checkNotNull(McpCatalog.TOOLS_BY_NAME[name]) { "missing catalog tool $name" }
            assertEquals("$name category", meta.first, tool.category)
            assertEquals("$name default permission", meta.second, tool.defaultPermission)
            assertEquals("$name confirmation floor", meta.third, tool.requireConfirmationFloor)
            val propTypes = tool.inputSchema["properties"]!!.jsonObject.mapValues { (_, schema) ->
                schema.jsonObject["type"]!!.jsonPrimitive.content
            }
            assertEquals("$name schema properties", expectedProps[name], propTypes)
            val required = tool.inputSchema["required"]?.jsonArray
                ?.map { it.jsonPrimitive.content }
                ?: emptyList()
            assertEquals("$name required properties", expectedRequired[name] ?: emptyList<String>(), required)
        }

        val qaPrompt = McpCatalog.PROMPTS.first { it.name == "run_full_app_qa" }
        assertTrue(qaPrompt.templateText.contains("capture_ui"))
        assertTrue(qaPrompt.templateText.contains("get_ui_tree"))
        assertTrue(qaPrompt.templateText.contains("ui_interact"))
    }

    @Test
    fun `full control profile auto-allows confirmation-floor tools without approval`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        assertFalse(policy.fullControlActive.value)

        policy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)

        assertTrue(policy.fullControlActive.value)
        for (tool in McpCatalog.TOOLS) {
            assertEquals("${tool.name} under Full Control", McpToolPermission.ALLOW, policy.permissionFor(tool.name))
            assertEquals("${tool.name} in permissions flow", McpToolPermission.ALLOW, policy.permissions.value[tool.name])
        }
        // Unknown tools never ride Full Control.
        assertEquals(McpToolPermission.OFF, policy.permissionFor("nonexistent_tool"))
        assertTrue(
            policy.auditLog.value.any {
                it.action == "PROFILE_FULL_CONTROL" && it.decision == McpAuditDecision.ALLOWED
            },
        )

        val editResult = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "edit_object",
            arguments = kotlinx.serialization.json.buildJsonObject {
                put("action", kotlinx.serialization.json.JsonPrimitive("move"))
                put("localId", kotlinx.serialization.json.JsonPrimitive(42))
                put("x", kotlinx.serialization.json.JsonPrimitive(128.0))
            },
            bridge = bridge,
        )
        assertFalse(editResult.isError)
        val rezResult = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "rez_prim",
            arguments = kotlinx.serialization.json.buildJsonObject {
                put("shape", kotlinx.serialization.json.JsonPrimitive("box"))
            },
            bridge = bridge,
        )
        assertFalse(rezResult.isError)
        assertTrue("no approval card may surface under Full Control", policy.pendingApprovals.value.isEmpty())
        assertEquals(listOf("edit_object", "rez_prim"), bridge.executedTools.map { it.first })
        assertTrue(
            policy.auditLog.value.any {
                it.action == "edit_object" && it.decision == McpAuditDecision.ALLOWED
            },
        )
    }

    @Test
    fun `other profiles and persisted permissions keep confirmation floor at ask or off`() {
        val expectedFloor = mapOf(
            McpPermissionProfile.SAFE_DEFAULT to McpToolPermission.OFF,
            McpPermissionProfile.INTERACTIVE_ASK to McpToolPermission.OFF,
            McpPermissionProfile.FULL_APP_TEST to McpToolPermission.ASK,
        )
        for ((profile, floorPermission) in expectedFloor) {
            val policy = McpPolicyController()
            policy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)
            policy.applyPermissionProfile(profile)
            assertFalse("$profile must end Full Control", policy.fullControlActive.value)
            for (tool in McpCatalog.TOOLS.filter { it.requireConfirmationFloor }) {
                assertEquals(
                    "${tool.name} under $profile",
                    floorPermission,
                    policy.permissionFor(tool.name),
                )
            }
        }

        // FULL_APP_TEST floor tools still prompt instead of executing.
        val testPolicy = McpPolicyController()
        testPolicy.applyPermissionProfile(McpPermissionProfile.FULL_APP_TEST)
        val bridge = FakeBridge()
        val denied = denyPromptedCall(
            testPolicy,
            bridge,
            "edit_object",
            kotlinx.serialization.json.buildJsonObject {
                put("action", kotlinx.serialization.json.JsonPrimitive("move"))
                put("localId", kotlinx.serialization.json.JsonPrimitive(42))
            },
        )
        assertTrue(denied.isError)
        assertTrue(bridge.executedTools.isEmpty())

        // Permissions exported under Full Control must not restore it on reload:
        // floor ALLOW clamps to ASK and fullControlActive stays false.
        val fullPolicy = McpPolicyController()
        fullPolicy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)
        val exported = fullPolicy.exportPermissions()
        val reloaded = McpPolicyController()
        reloaded.reloadPersistedPermissions(exported)
        assertFalse(reloaded.fullControlActive.value)
        for (tool in McpCatalog.TOOLS.filter { it.requireConfirmationFloor }) {
            assertEquals("${tool.name} after persisted reload", McpToolPermission.ASK, reloaded.permissionFor(tool.name))
        }

        // Reloading (even empty) or applying persisted overrides on the live
        // Full Control controller ends Full Control immediately.
        fullPolicy.applyPersistedPermissions(emptyMap())
        assertFalse(fullPolicy.fullControlActive.value)
        assertEquals(McpToolPermission.ASK, fullPolicy.permissionFor("edit_object"))
        fullPolicy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)
        fullPolicy.reloadPersistedPermissions(emptyMap())
        assertFalse(fullPolicy.fullControlActive.value)
        assertEquals(McpToolPermission.OFF, fullPolicy.permissionFor("edit_object"))
    }

    @Test
    fun `manual setPermission after full control clears it and re-arms the floor`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        policy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)

        policy.setPermission("navigate_app", McpToolPermission.ASK)

        assertFalse(policy.fullControlActive.value)
        assertEquals(McpToolPermission.ASK, policy.permissionFor("navigate_app"))
        for (tool in McpCatalog.TOOLS.filter { it.requireConfirmationFloor }) {
            assertEquals("${tool.name} clamped after manual change", McpToolPermission.ASK, policy.permissionFor(tool.name))
            assertEquals(
                "${tool.name} clamped in permissions flow",
                McpToolPermission.ASK,
                policy.permissions.value[tool.name],
            )
        }
        val denied = denyPromptedCall(
            policy,
            bridge,
            "rez_prim",
            kotlinx.serialization.json.buildJsonObject {
                put("shape", kotlinx.serialization.json.JsonPrimitive("box"))
            },
        )
        assertTrue(denied.isError)
        assertTrue(bridge.executedTools.isEmpty())

        // A manual attempt to elevate a floor tool also ends Full Control and clamps to ASK.
        val floorPolicy = McpPolicyController()
        floorPolicy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)
        floorPolicy.setPermission("edit_object", McpToolPermission.ALLOW)
        assertFalse(floorPolicy.fullControlActive.value)
        assertEquals(McpToolPermission.ASK, floorPolicy.permissionFor("edit_object"))
    }

    @Test
    fun `resetSessionState clears full control while preserving other permissions`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        policy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)

        policy.resetSessionState(reason = "account_switch", clearAuditLog = true)

        assertFalse(policy.fullControlActive.value)
        assertEquals(McpToolPermission.ALLOW, policy.permissionFor("navigate_app"))
        for (tool in McpCatalog.TOOLS.filter { it.requireConfirmationFloor }) {
            assertEquals("${tool.name} clamped after session reset", McpToolPermission.ASK, policy.permissionFor(tool.name))
        }
        val denied = denyPromptedCall(
            policy,
            bridge,
            "edit_object",
            kotlinx.serialization.json.buildJsonObject {
                put("action", kotlinx.serialization.json.JsonPrimitive("scale"))
                put("localId", kotlinx.serialization.json.JsonPrimitive(42))
            },
        )
        assertTrue(denied.isError)
        assertTrue(bridge.executedTools.isEmpty())
    }

    @Test
    fun `kill switch still blocks under full control and re-arm does not restore it`() = runBlocking {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        policy.applyPermissionProfile(McpPermissionProfile.FULL_CONTROL)
        assertTrue(policy.fullControlActive.value)

        policy.triggerKillSwitch(McpKillSwitchSource.USER)

        assertTrue(policy.killSwitchEngaged.value)
        assertFalse("Kill Switch ends Full Control", policy.fullControlActive.value)
        val blockedFloor = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "edit_object",
            arguments = kotlinx.serialization.json.buildJsonObject {
                put("action", kotlinx.serialization.json.JsonPrimitive("move"))
                put("localId", kotlinx.serialization.json.JsonPrimitive(42))
            },
            bridge = bridge,
        )
        assertTrue(blockedFloor.isError)
        val blockedRead = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "get_mcp_status",
            arguments = JsonObject(emptyMap()),
            bridge = bridge,
        )
        assertTrue(blockedRead.isError)
        assertTrue(bridge.executedTools.isEmpty())
        assertTrue(policy.auditLog.value.any { it.decision == McpAuditDecision.KILLED })

        // Re-arming restores read-only tools but not Full Control: the floor stays disarmed.
        policy.resetKillSwitch()
        assertFalse(policy.fullControlActive.value)
        assertEquals(McpToolPermission.OFF, policy.permissionFor("edit_object"))
        val stillBlocked = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "edit_object",
            arguments = kotlinx.serialization.json.buildJsonObject {
                put("action", kotlinx.serialization.json.JsonPrimitive("move"))
                put("localId", kotlinx.serialization.json.JsonPrimitive(42))
            },
            bridge = bridge,
        )
        assertTrue(stillBlocked.isError)
        assertTrue(policy.pendingApprovals.value.isEmpty())
        val readOk = policy.authorizeAndExecuteTool(
            clientName = "FullControlTest",
            toolName = "get_mcp_status",
            arguments = JsonObject(emptyMap()),
            bridge = bridge,
        )
        assertFalse(readOk.isError)
        assertEquals(listOf("get_mcp_status"), bridge.executedTools.map { it.first })
    }

    @Test
    fun `rejects overflow TCP connections with HTTP 503 when workers and bounded queue are saturated`() {
        val policy = McpPolicyController()
        val token = McpLocalServer.generateBearerToken()
        val workersEntered = java.util.concurrent.CountDownLatch(McpLocalServer.MAX_WORKERS)
        val releaseWorkers = java.util.concurrent.CountDownLatch(1)
        val blockingBridge =
            object : McpSessionBridge {
                override suspend fun executeTool(
                    toolName: String,
                    arguments: JsonObject,
                ): McpExecutionResult {
                    workersEntered.countDown()
                    val _ = releaseWorkers.await(10, TimeUnit.SECONDS)
                    return McpExecutionResult(text = """{"ok":true,"tool":"$toolName"}""")
                }

                override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

                override fun onKillSwitchTriggered() = Unit
            }

        val clientPool = Executors.newFixedThreadPool(McpLocalServer.MAX_WORKERS)
        val queuedSockets = mutableListOf<Socket>()
        try {
            McpLocalServer(policy = policy, bridge = blockingBridge, bearerToken = token, port = 0).start().use { server ->
                val port = server.endpoint.port
                val callBody =
                    """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_avatar_status","arguments":{}}}"""

                // 1. Occupy all MAX_WORKERS worker threads inside executeTool
                val workerFutures =
                    (0 until McpLocalServer.MAX_WORKERS).map {
                        clientPool.submit<RawHttpResponse> {
                            postMcpRaw(port = port, body = callBody, token = token)
                        }
                    }
                assertTrue(
                    "Expected all ${McpLocalServer.MAX_WORKERS} worker threads to enter executeTool",
                    workersEntered.await(5, TimeUnit.SECONDS),
                )

                // 2. Fill all MAX_QUEUED_CONNECTIONS queue slots with accepted TCP sockets
                repeat(McpLocalServer.MAX_QUEUED_CONNECTIONS) {
                    queuedSockets += Socket("127.0.0.1", port)
                }

                // 3. Overflow connection must immediately receive HTTP 503 Service Unavailable
                val overflowResp = postMcpRaw(port = port, body = callBody, token = token)
                assertEquals(503, overflowResp.statusCode)
                assertTrue(overflowResp.body.contains("Server busy"))

                // 4. Release workers and close queued sockets; server must recover cleanly
                releaseWorkers.countDown()
                for (sock in queuedSockets) {
                    val _ = runCatching { sock.close() }
                }
                queuedSockets.clear()

                for (future in workerFutures) {
                    assertEquals(200, future.get(5, TimeUnit.SECONDS).statusCode)
                }

                val recovered =
                    postMcpRaw(
                        port = port,
                        body = """{"jsonrpc":"2.0","id":2,"method":"ping"}""",
                        token = token,
                    )
                assertEquals(200, recovered.statusCode)
            }
        } finally {
            releaseWorkers.countDown()
            for (sock in queuedSockets) {
                val _ = runCatching { sock.close() }
            }
            val _ = clientPool.shutdownNow()
        }
    }

    @Test
    fun `every catalog resource maps to a valid governing tool in TOOLS_BY_NAME`() {
        assertEquals(12, McpCatalog.RESOURCES.size)
        assertEquals(McpCatalog.RESOURCES.size, McpCatalog.RESOURCES_BY_URI.size)
        for (resource in McpCatalog.RESOURCES) {
            assertEquals(resource, McpCatalog.RESOURCES_BY_URI[resource.uri])
            assertTrue(
                "Resource '${resource.uri}' references unknown governing tool '${resource.governingToolName}'",
                resource.governingToolName in McpCatalog.TOOLS_BY_NAME,
            )
        }
    }

    @Test
    fun `all 12 resources fail closed when governing tool is OFF and reject unknown URIs`() = runBlocking {
        for (resource in McpCatalog.RESOURCES) {
            val policy = McpPolicyController()
            val bridge = FakeBridge()
            policy.setPermission(resource.governingToolName, McpToolPermission.OFF)

            val result = policy.authorizeAndReadResource("TestClient", resource.uri, bridge)
            assertTrue("Expected ${resource.uri} to fail closed when ${resource.governingToolName} is OFF", result.isError)
            assertTrue("Bridge must not be invoked for ${resource.uri} when OFF", bridge.readResources.isEmpty())

            val audit = policy.auditLog.value.firstOrNull { it.action == "read:${resource.uri}" }
            assertNotNull("Expected audit entry for ${resource.uri}", audit)
            assertEquals(McpAuditDecision.DENIED_BY_POLICY, audit!!.decision)
        }

        // Unknown resource URIs must fail closed before calling bridge.readResource
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val unknownResult = policy.authorizeAndReadResource("TestClient", "linkpoint://unknown/secret", bridge)
        assertTrue(unknownResult.isError)
        assertTrue(bridge.readResources.isEmpty())
        val unknownAudit = policy.auditLog.value.firstOrNull { it.action == "read:linkpoint://unknown/secret" }
        assertNotNull(unknownAudit)
        assertEquals(McpAuditDecision.ERROR, unknownAudit!!.decision)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `all 12 resources route through ASK approval and fail closed on deny timeout or session reset`() = runTest {
        // Verify every single catalog resource routes through ASK approval (both DENY and APPROVE_ONCE)
        for (resource in McpCatalog.RESOURCES) {
            val denyPolicy = McpPolicyController(approvalTimeoutMs = 5_000L, clock = { testScheduler.currentTime })
            val denyBridge = FakeBridge()
            denyPolicy.setPermission(resource.governingToolName, McpToolPermission.ASK)

            val deniedDeferred = async {
                denyPolicy.authorizeAndReadResource("AskClient", resource.uri, denyBridge)
            }
            runCurrent()
            val denyPending = denyPolicy.pendingApprovals.value.single()
            assertEquals(resource.governingToolName, denyPending.toolName)
            assertEquals(resource.uri, denyPending.argumentsSummary)
            assertTrue(denyPolicy.resolveApproval(denyPending.id, McpApprovalChoice.DENY))
            val deniedResult = deniedDeferred.await()
            assertTrue("Expected DENY to block ${resource.uri}", deniedResult.isError)
            assertTrue(denyBridge.readResources.isEmpty())
            assertTrue(
                denyPolicy.auditLog.value.any {
                    it.action == "read:${resource.uri}" && it.decision == McpAuditDecision.DENIED_BY_USER
                },
            )

            val allowPolicy = McpPolicyController(approvalTimeoutMs = 5_000L, clock = { testScheduler.currentTime })
            val allowBridge = FakeBridge()
            allowPolicy.setPermission(resource.governingToolName, McpToolPermission.ASK)

            val allowedDeferred = async {
                allowPolicy.authorizeAndReadResource("AskClient", resource.uri, allowBridge)
            }
            runCurrent()
            val allowPending = allowPolicy.pendingApprovals.value.single()
            assertTrue(allowPolicy.resolveApproval(allowPending.id, McpApprovalChoice.APPROVE_ONCE))
            val allowedResult = allowedDeferred.await()
            assertFalse("Expected APPROVE_ONCE to allow ${resource.uri}", allowedResult.isError)
            assertEquals(listOf(resource.uri), allowBridge.readResources.toList())
            assertTrue(
                allowPolicy.auditLog.value.any {
                    it.action == "read:${resource.uri}" && it.decision == McpAuditDecision.APPROVED_ONCE
                },
            )
        }

        // Timeout fails closed without invoking bridge
        val timeoutPolicy = McpPolicyController(approvalTimeoutMs = 5_000L, clock = { testScheduler.currentTime })
        val timeoutBridge = FakeBridge()
        timeoutPolicy.setPermission("get_nearby_avatars", McpToolPermission.ASK)
        val timeoutDeferred = async {
            timeoutPolicy.authorizeAndReadResource("AskClient", "linkpoint://scene/nearby-avatars", timeoutBridge)
        }
        runCurrent()
        assertEquals(1, timeoutPolicy.pendingApprovals.value.size)
        advanceTimeBy(5_001L)
        runCurrent()
        val timeoutResult = timeoutDeferred.await()
        assertTrue(timeoutResult.isError)
        assertTrue(timeoutBridge.readResources.isEmpty())
        assertTrue(
            timeoutPolicy.auditLog.value.any {
                it.action == "read:linkpoint://scene/nearby-avatars" && it.decision == McpAuditDecision.TIMED_OUT
            },
        )

        // Session reset cancels pending resource approval without invoking bridge
        val resetPolicy = McpPolicyController(approvalTimeoutMs = 5_000L, clock = { testScheduler.currentTime })
        val resetBridge = FakeBridge()
        resetPolicy.setPermission("get_recent_chat", McpToolPermission.ASK)
        val resetDeferred = async {
            resetPolicy.authorizeAndReadResource("AskClient", "linkpoint://chat/recent", resetBridge)
        }
        runCurrent()
        assertEquals(1, resetPolicy.pendingApprovals.value.size)
        resetPolicy.resetSessionState(reason = "account_switch", clearAuditLog = false)
        val resetResult = resetDeferred.await()
        assertTrue(resetResult.isError)
        assertTrue(resetBridge.readResources.isEmpty())

        // APPROVE_FOR_SESSION grants session parity across the resource and its governing tool
        val sessionPolicy = McpPolicyController(approvalTimeoutMs = 5_000L, clock = { testScheduler.currentTime })
        val sessionBridge = FakeBridge()
        sessionPolicy.setPermission("get_recent_chat", McpToolPermission.ASK)
        val firstDeferred = async {
            sessionPolicy.authorizeAndReadResource("AskClient", "linkpoint://chat/recent", sessionBridge)
        }
        runCurrent()
        val sessionPending = sessionPolicy.pendingApprovals.value.single()
        assertTrue(sessionPolicy.resolveApproval(sessionPending.id, McpApprovalChoice.APPROVE_FOR_SESSION))
        assertFalse(firstDeferred.await().isError)
        // Subsequent resource read and tool call succeed without prompting
        assertFalse(sessionPolicy.authorizeAndReadResource("AskClient", "linkpoint://chat/recent", sessionBridge).isError)
        assertFalse(
            sessionPolicy.authorizeAndExecuteTool(
                clientName = "AskClient",
                toolName = "get_recent_chat",
                arguments = JsonObject(emptyMap()),
                bridge = sessionBridge,
            ).isError,
        )
        assertEquals(2, sessionBridge.readResources.size)
        assertEquals(1, sessionBridge.executedTools.size)
    }

    @Test
    fun `http resources read enforces OFF and ASK without leaking canary payloads`() {
        val policy = McpPolicyController(approvalTimeoutMs = 150L)
        policy.setPermission("get_recent_chat", McpToolPermission.OFF)
        policy.setPermission("get_nearby_avatars", McpToolPermission.ASK)

        val resourceReads = AtomicInteger(0)
        val canaryBridge =
            object : McpSessionBridge {
                override suspend fun executeTool(
                    toolName: String,
                    arguments: JsonObject,
                ): McpExecutionResult = McpExecutionResult(text = "{}")

                override suspend fun readResource(uri: String): McpExecutionResult {
                    resourceReads.incrementAndGet()
                    return when (uri) {
                        "linkpoint://chat/recent" ->
                            McpExecutionResult(text = """{"messages":["PRIVATE_IM_CANARY_MARKER"]}""")

                        "linkpoint://scene/nearby-avatars" ->
                            McpExecutionResult(text = """{"avatars":["NEARBY_AVATAR_CANARY_MARKER"]}""")

                        else -> McpExecutionResult(text = """{"uri":"$uri"}""")
                    }
                }

                override fun onKillSwitchTriggered() = Unit
            }

        val token = McpLocalServer.generateBearerToken()
        McpLocalServer(policy = policy, bridge = canaryBridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port

            val chatResp =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":2,"method":"resources/read","params":{"uri":"linkpoint://chat/recent"}}""",
                    token,
                )
            assertEquals(200, chatResp.statusCode)
            assertFalse(chatResp.body.contains("PRIVATE_IM_CANARY_MARKER"))
            val chatContent =
                Json
                    .parseToJsonElement(chatResp.body)
                    .jsonObject["result"]!!
                    .jsonObject["contents"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("text/plain", chatContent["mimeType"]?.jsonPrimitive?.content)

            val radarResp =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"linkpoint://scene/nearby-avatars"}}""",
                    token,
                )
            assertEquals(200, radarResp.statusCode)
            assertFalse(radarResp.body.contains("NEARBY_AVATAR_CANARY_MARKER"))
            val radarContent =
                Json
                    .parseToJsonElement(radarResp.body)
                    .jsonObject["result"]!!
                    .jsonObject["contents"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("text/plain", radarContent["mimeType"]?.jsonPrimitive?.content)

            val unknownResp =
                postMcpRaw(
                    port,
                    """{"jsonrpc":"2.0","id":4,"method":"resources/read","params":{"uri":"linkpoint://unknown/resource"}}""",
                    token,
                )
            assertEquals(200, unknownResp.statusCode)
            val unknownContent =
                Json
                    .parseToJsonElement(unknownResp.body)
                    .jsonObject["result"]!!
                    .jsonObject["contents"]!!
                    .jsonArray
                    .single()
                    .jsonObject
            assertEquals("text/plain", unknownContent["mimeType"]?.jsonPrimitive?.content)

            assertEquals(0, resourceReads.get())
            assertTrue(
                policy.auditLog.value.any {
                    it.action == "read:linkpoint://chat/recent" && it.decision == McpAuditDecision.DENIED_BY_POLICY
                },
            )
            assertTrue(
                policy.auditLog.value.any {
                    it.action == "read:linkpoint://scene/nearby-avatars" && it.decision == McpAuditDecision.TIMED_OUT
                },
            )
            assertTrue(
                policy.auditLog.value.any {
                    it.action == "read:linkpoint://unknown/resource" && it.decision == McpAuditDecision.ERROR
                },
            )
        }
    }

    @Test
    fun `worker pool scales by DeviceTier and enables core thread timeout`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        val expected = listOf(
            Triple(DeviceTier.CONSTRAINED, 2, 4),
            Triple(DeviceTier.STANDARD, 4, 8),
            Triple(DeviceTier.HIGH_END, 8, 8),
        )
        for ((tier, expectedWorkers, expectedQueue) in expected) {
            McpLocalServer(
                policy = policy,
                bridge = bridge,
                bearerToken = token,
                port = 0,
                deviceTier = tier,
            ).start().use { server ->
                val pool = server.activeWorkerPool
                assertNotNull("Expected active ThreadPoolExecutor for $tier", pool)
                assertEquals(expectedWorkers, pool!!.corePoolSize)
                assertEquals(expectedWorkers, pool.maximumPoolSize)
                assertEquals(expectedQueue, pool.queue.remainingCapacity())
                assertTrue("Expected allowCoreThreadTimeOut(true) for $tier", pool.allowsCoreThreadTimeOut())
                assertEquals(
                    McpLocalServer.WORKER_KEEP_ALIVE_MS,
                    pool.getKeepAliveTime(TimeUnit.MILLISECONDS),
                )
            }
        }
    }

    @Test
    fun `idle worker threads expire after keepalive window`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(
            policy = policy,
            bridge = bridge,
            bearerToken = token,
            port = 0,
            deviceTier = DeviceTier.CONSTRAINED,
            workerKeepAliveMs = 50L,
        ).start().use { server ->
            val pool = requireNotNull(server.activeWorkerPool)
            val workerThread = java.util.concurrent.atomic.AtomicReference<Thread>()
            val taskDone = java.util.concurrent.CountDownLatch(1)
            pool.execute {
                workerThread.set(Thread.currentThread())
                taskDone.countDown()
            }
            assertTrue(taskDone.await(5, TimeUnit.SECONDS))
            val thread = requireNotNull(workerThread.get())
            thread.join(5_000L)
            assertFalse("Expected idle core worker thread to terminate after keepalive", thread.isAlive)
            assertEquals("Expected idle core worker threads to expire", 0, pool.poolSize)
        }
    }

    @Test
    fun `trimMemory prunes expired auth failure buckets while preserving active lockouts`() {
        var nowMs = 1_000_000L
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(
            policy = policy,
            bridge = bridge,
            bearerToken = token,
            port = 0,
            clock = { nowMs },
        ).start().use { server ->
            val port = server.endpoint.port
            // Trigger full lockout (5 invalid bearer attempts).
            repeat(McpLocalServer.MAX_AUTH_FAILURES) {
                val resp = postMcpRaw(
                    port = port,
                    body = """{"jsonrpc":"2.0","id":1,"method":"ping"}""",
                    token = "wrong-token-value-1234567890",
                )
                assertEquals(401, resp.statusCode)
            }
            assertEquals(1, server.authFailureBucketCount)

            // Active lockout must remain intact after aggressive trim.
            nowMs += McpLocalServer.AUTH_LOCKOUT_MS / 2
            server.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(1, server.authFailureBucketCount)
            val blocked = postMcpRaw(
                port = port,
                body = """{"jsonrpc":"2.0","id":2,"method":"ping"}""",
                token = token,
            )
            assertEquals(429, blocked.statusCode)

            // Once lockout expires, trimMemory prunes the stale bucket.
            nowMs += McpLocalServer.AUTH_LOCKOUT_MS
            server.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(0, server.authFailureBucketCount)
        }
    }
}
