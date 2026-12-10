package app.linkpoint.core

import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import kotlinx.coroutines.runBlocking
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
import org.junit.Test
import java.io.BufferedInputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class McpServerAndPolicyTest {

    private class FakeBridge : McpSessionBridge {
        val executedTools = CopyOnWriteArrayList<Pair<String, JsonObject>>()
        val killCount = AtomicInteger(0)

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            executedTools += toolName to arguments
            return McpExecutionResult(text = "{\"ok\":true,\"tool\":\"$toolName\"}")
        }

        override suspend fun readResource(uri: String): McpExecutionResult =
            McpExecutionResult(text = "{\"uri\":\"$uri\",\"status\":\"CONNECTED\"}")

        override fun onKillSwitchTriggered() {
            killCount.incrementAndGet()
        }
    }

    private data class RawHttpResponse(val statusCode: Int, val body: String)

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
            val req = buildString {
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

    @Test
    fun `rejects missing or invalid bearer token with 401 and blocks DNS rebinding headers with 403`() {
        val policy = McpPolicyController()
        val bridge = FakeBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).start().use { server ->
            val port = server.endpoint.port
            val initBody = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"clientInfo":{"name":"TestClient"}}}"""

            // Missing auth -> 401
            val noAuth = postMcpRaw(port = port, body = initBody, token = null)
            assertEquals(401, noAuth.statusCode)

            // Wrong auth -> 401
            val badAuth = postMcpRaw(port = port, body = initBody, token = "wrong-token-0123456789abcdef")
            assertEquals(401, badAuth.statusCode)

            // Evil Origin header -> 403
            val evilOrigin = postMcpRaw(
                port = port,
                body = initBody,
                token = token,
                originHeader = "https://evil.example.com",
            )
            assertEquals(403, evilOrigin.statusCode)

            // Evil Host header -> 403
            val evilHost = postMcpRaw(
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
                parsed["result"]?.jsonObject?.get("protocolVersion")?.jsonPrimitive?.content,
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
            val tools = Json.parseToJsonElement(toolsResp.body).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
            assertEquals(McpCatalog.TOOLS.size, tools.size)

            val resResp = postMcpRaw(port, """{"jsonrpc":"2.0","id":2,"method":"resources/list"}""", token)
            assertEquals(200, resResp.statusCode)
            val resources = Json.parseToJsonElement(resResp.body).jsonObject["result"]!!.jsonObject["resources"]!!.jsonArray
            assertEquals(McpCatalog.RESOURCES.size, resources.size)

            val readResp = postMcpRaw(
                port,
                """{"jsonrpc":"2.0","id":3,"method":"resources/read","params":{"uri":"linkpoint://session/status"}}""",
                token,
            )
            assertEquals(200, readResp.statusCode)
            assertTrue(readResp.body.contains("CONNECTED"))

            val promptsResp = postMcpRaw(port, """{"jsonrpc":"2.0","id":4,"method":"prompts/list"}""", token)
            assertEquals(200, promptsResp.statusCode)
            assertTrue(promptsResp.body.contains("photo_director"))

            val callResp = postMcpRaw(
                port,
                """{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"get_avatar_status","arguments":{}}}""",
                token,
            )
            assertEquals(200, callResp.statusCode)
            assertEquals(1, bridge.executedTools.size)
            assertEquals("get_avatar_status", bridge.executedTools.first().first)
            assertTrue(policy.auditLog.value.any { it.action == "get_avatar_status" && it.decision == McpAuditDecision.ALLOWED })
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
            val blocked = postMcpRaw(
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
                val future = exec.submit<RawHttpResponse> {
                    postMcpRaw(
                        port,
                        """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"send_local_chat","arguments":{"message":"Hello world"}}}""",
                        token,
                    )
                }

                // Wait for pending approval card
                val deadline = System.currentTimeMillis() + 3000L
                while (policy.pendingApprovals.value.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20L)
                }
                val pending = policy.pendingApprovals.value.firstOrNull()
                assertNotNull("Expected pending approval for send_local_chat", pending)
                policy.resolveApproval(pending!!.id, McpApprovalChoice.APPROVE_ONCE)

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
            val resp = postMcpRaw(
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
                val future = exec.submit<RawHttpResponse> {
                    postMcpRaw(
                        port,
                        """{"jsonrpc":"2.0","id":21,"method":"tools/call","params":{"name":"walk_to_position","arguments":{"x":140,"y":130}}}""",
                        token,
                    )
                }
                val deadline = System.currentTimeMillis() + 3000L
                while (policy.pendingApprovals.value.isEmpty() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(20L)
                }
                assertTrue(policy.pendingApprovals.value.isNotEmpty())
                policy.triggerKillSwitch("UnitTest") { bridge.onKillSwitchTriggered() }

                val killedResp = future.get(3, TimeUnit.SECONDS)
                assertEquals(200, killedResp.statusCode)
                assertEquals(1, bridge.killCount.get())
                assertTrue(policy.killSwitchEngaged.value)
                assertEquals(0, bridge.executedTools.size)

                // Even read-only ALLOW tools are blocked while Kill Switch is engaged
                val blockedRead = postMcpRaw(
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
                val okAgain = postMcpRaw(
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
}
