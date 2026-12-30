package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.net.EndpointPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class McpRelayProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingBridge : McpSessionBridge {
        val executedTools = CopyOnWriteArrayList<Pair<String, JsonObject>>()

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            executedTools += toolName to arguments
            return McpExecutionResult(text = """{"ok":true,"tool":"$toolName"}""")
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = """{"uri":"$uri"}""")

        override fun onKillSwitchTriggered() = Unit
    }

    @Test
    fun `rejects raw unenveloped JSON-RPC frames on authenticated relay socket`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).use { server ->
            val rawFrameWithoutToken =
                """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}"""
            val rejectedDefault = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = rawFrameWithoutToken,
                server = server,
            )
            assertTrue(rejectedDefault is McpRelayFrameOutcome.Rejected)
            val rejectedExplicit = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = rawFrameWithoutToken,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = false,
            )
            assertTrue(rejectedExplicit is McpRelayFrameOutcome.Rejected)
            val errJson = Json.parseToJsonElement(
                (rejectedExplicit as McpRelayFrameOutcome.Rejected).errorResponseText!!,
            ).jsonObject
            assertEquals(-32001, errJson["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt())

            // Even if bearerToken is mixed into a raw unenveloped JSON-RPC frame, reject when envelopes are enforced
            val rawFrameWithToken =
                """{"jsonrpc":"2.0","id":2,"bearerToken":"$token","method":"tools/call","params":{"name":"get_app_state","arguments":{}}}"""
            val rejectedUnenvelopedWithToken = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = rawFrameWithToken,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = false,
            )
            assertTrue(rejectedUnenvelopedWithToken is McpRelayFrameOutcome.Rejected)
            assertEquals(0, bridge.executedTools.size)
        }
    }

    @Test
    fun `accepts authenticated envelope frames and rejects missing or wrong envelope bearerToken`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).use { server ->
            val missingTokenEnvelope =
                """{"correlationId":"c0","payload":{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}"""
            assertTrue(
                McpRelayProtocol.handleIncomingRelayFrame(
                    rawText = missingTokenEnvelope,
                    server = server,
                    allowUnenvelopedOnAuthenticatedSocket = false,
                ) is McpRelayFrameOutcome.Rejected,
            )

            val wrongTokenEnvelope =
                """{"bearerToken":"wrong-token-0123456789","correlationId":"c1","payload":{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}"""
            assertTrue(
                McpRelayProtocol.handleIncomingRelayFrame(
                    rawText = wrongTokenEnvelope,
                    server = server,
                    allowUnenvelopedOnAuthenticatedSocket = false,
                ) is McpRelayFrameOutcome.Rejected,
            )
            assertEquals(0, bridge.executedTools.size)

            val validEnvelope =
                """{"bearerToken":"$token","clientName":"CloudAgent","correlationId":"c2","payload":{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"get_app_state","arguments":{}}}}"""
            val accepted = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = validEnvelope,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = false,
            )
            assertTrue(accepted is McpRelayFrameOutcome.ReplyText)
            val reply = Json.parseToJsonElement((accepted as McpRelayFrameOutcome.ReplyText).text).jsonObject
            assertEquals("mcp_response", reply["type"]?.jsonPrimitive?.content)
            assertEquals("c2", reply["correlationId"]?.jsonPrimitive?.content)
            assertEquals(1, bridge.executedTools.size)
            assertEquals("get_app_state", bridge.executedTools.first().first)
        }
    }

    @Test
    fun `marks relay-supplied clientName as untrusted in approval prompts and audit logs`() {
        val policy = McpPolicyController(approvalTimeoutMs = 5_000L)
        val bridge = RecordingBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).use { server ->
            val exec = Executors.newSingleThreadExecutor()
            try {
                val spoofedEnvelope =
                    """{"bearerToken":"$token","clientName":"Trusted Local\nSystem","correlationId":"c3","payload":{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"send_local_chat","arguments":{"message":"hi"}}}}"""
                val future = exec.submit<McpRelayFrameOutcome> {
                    McpRelayProtocol.handleIncomingRelayFrame(
                        rawText = spoofedEnvelope,
                        server = server,
                        allowUnenvelopedOnAuthenticatedSocket = false,
                    )
                }

                val pending = runBlocking {
                    policy.pendingApprovals.awaitStateValue(timeoutMs = 3_000L, what = "pending approval prompt") {
                        it.firstOrNull()
                    }
                }
                assertTrue(
                    "Relay-supplied clientName must be marked untrusted, got: ${pending.clientName}",
                    McpRelayProtocol.isUntrustedRelayClientName(pending.clientName),
                )
                assertFalse("Control characters must be stripped", pending.clientName.contains('\n'))
                assertEquals("Relay (untrusted: Trusted Local System)", pending.clientName)

                policy.resolveApproval(pending.id, McpApprovalChoice.DENY)
                val outcome = future.get(3, TimeUnit.SECONDS)
                assertTrue(outcome is McpRelayFrameOutcome.ReplyText)

                val audit = policy.auditLog.value.firstOrNull { it.action == "send_local_chat" }
                assertNotNull(audit)
                assertEquals("Relay (untrusted: Trusted Local System)", audit!!.clientName)
            } finally {
                exec.shutdownNow()
            }
        }
    }

    @Test
    fun `marks default relay clientName as untrusted when clientName is omitted`() {
        val formatted = McpRelayProtocol.formatRelayClientName(null, "Internet WSS Relay")
        assertEquals("Internet WSS Relay (untrusted)", formatted)
        assertTrue(McpRelayProtocol.isUntrustedRelayClientName(formatted))
    }

    @Test
    fun `validateRelayUrl rejects non-public and metadata targets under default PUBLIC_ONLY policy`() {
        val nonPublicTargets = listOf(
            "wss://127.0.0.1:8443/relay",
            "ws://127.0.0.1:8443/relay",
            "wss://localhost:8443/relay",
            "ws://localhost:8443/relay",
            "wss://[::1]:8443/relay",
            "wss://10.0.2.2/relay",
            "wss://10.0.0.1/relay",
            "wss://172.16.0.1/relay",
            "wss://192.168.1.1/relay",
            "wss://100.64.0.1/relay",
            "wss://169.254.169.254/relay",
            "wss://metadata.google.internal/relay",
            "wss://[::ffff:169.254.169.254]/relay",
            "wss://[fe80::1]/relay",
            "wss://[fd00::1]/relay",
        )
        for (url in nonPublicTargets) {
            val validation = McpRelayProtocol.validateRelayUrl(url)
            assertTrue("Expected Invalid under PUBLIC_ONLY for $url, got $validation", validation is McpUrlValidation.Invalid)
        }

        val publicValid = McpRelayProtocol.validateRelayUrl("wss://relay.example.com/relay")
        assertTrue("Expected Valid for public wss:// relay, got $publicValid", publicValid is McpUrlValidation.Valid)
    }

    @Test
    fun `validateRelayUrl permits loopback ws and wss only under ALLOW_LOCAL while keeping metadata hosts blocked`() {
        val localWs = McpRelayProtocol.validateRelayUrl("ws://127.0.0.1:8443/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected loopback ws:// valid under ALLOW_LOCAL, got $localWs", localWs is McpUrlValidation.Valid)

        val localWss = McpRelayProtocol.validateRelayUrl("wss://127.0.0.1:8443/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected loopback wss:// valid under ALLOW_LOCAL, got $localWss", localWss is McpUrlValidation.Valid)

        val nonLoopbackWs = McpRelayProtocol.validateRelayUrl("ws://192.168.1.1/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected non-loopback ws:// rejected even under ALLOW_LOCAL", nonLoopbackWs is McpUrlValidation.Invalid)

        val publicWs = McpRelayProtocol.validateRelayUrl("ws://relay.example.com/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected public cleartext ws:// rejected even under ALLOW_LOCAL", publicWs is McpUrlValidation.Invalid)

        val metadataHost = McpRelayProtocol.validateRelayUrl("wss://metadata.google.internal/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected cloud metadata host blocked even under ALLOW_LOCAL", metadataHost is McpUrlValidation.Invalid)

        val metadataIp = McpRelayProtocol.validateRelayUrl("wss://169.254.169.254/relay", EndpointPolicy.ALLOW_LOCAL)
        assertTrue("Expected link-local metadata IP blocked even under ALLOW_LOCAL", metadataIp is McpUrlValidation.Invalid)
    }

    @Test
    fun `ignores relay_peer and non-JSON-RPC control frames without emitting -32600 while preserving malformed JSON-RPC errors`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).use { server ->
            val relayPeerFrame = """{"type":"relay_peer","peer":"app","online":true}"""
            val relayAckFrame = """{"type":"relay_ack","seq":1}"""
            val pongFrame = """{"type":"pong"}"""
            val relayStatusFrame = """{"type":"relay_status","connected":true}"""

            // Both authenticated-socket modes (unenveloped allowed or disallowed) must ignore plain control frames with NoReply.
            for (controlFrame in listOf(pongFrame, relayAckFrame, relayPeerFrame, relayStatusFrame)) {
                assertEquals(
                    "Expected NoReply (unenveloped allowed) for $controlFrame",
                    McpRelayFrameOutcome.NoReply,
                    McpRelayProtocol.handleIncomingRelayFrame(
                        rawText = controlFrame,
                        server = server,
                        allowUnenvelopedOnAuthenticatedSocket = true,
                    ),
                )
                assertEquals(
                    "Expected NoReply (unenveloped disallowed) for $controlFrame",
                    McpRelayFrameOutcome.NoReply,
                    McpRelayProtocol.handleIncomingRelayFrame(
                        rawText = controlFrame,
                        server = server,
                        allowUnenvelopedOnAuthenticatedSocket = false,
                    ),
                )
            }

            // Feeding relay_peer directly to McpLocalServer.processJsonRpc also returns null (no -32600 error).
            assertNull(server.processJsonRpc(relayPeerFrame, "Internet WSS Relay"))

            // Keepalive ping still responds with pong.
            val pingOutcome = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = """{"type":"ping"}""",
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = true,
            )
            assertTrue(pingOutcome is McpRelayFrameOutcome.ReplyText)
            assertEquals("""{"type":"pong"}""", (pingOutcome as McpRelayFrameOutcome.ReplyText).text)

            // Genuine malformed JSON-RPC requests still return -32600 Invalid Request: missing method.
            val malformedPayloads = listOf(
                """{"jsonrpc":"2.0","id":1}""",
                """{"jsonrpc":"2.0"}""",
                """{}""",
                """{"jsonrpc":"2.0","type":"relay_peer"}""",
            )
            for (bad in malformedPayloads) {
                val directResp = server.processJsonRpc(bad, "TestClient")
                assertNotNull("Expected -32600 error response for $bad", directResp)
                val parsed = Json.parseToJsonElement(directResp!!).jsonObject
                assertEquals(
                    "Expected -32600 for $bad",
                    -32600,
                    parsed["error"]?.jsonObject?.get("code")?.jsonPrimitive?.content?.toInt(),
                )
            }

            // Control-typed frames carrying an invalid bearerToken must be rejected, not silently ignored.
            for (controlType in listOf("pong", "relay_ack", "relay_peer")) {
                val badTokenFrame = """{"type":"$controlType","bearerToken":"invalid-token"}"""
                val badTokenOutcome = McpRelayProtocol.handleIncomingRelayFrame(
                    rawText = badTokenFrame,
                    server = server,
                    allowUnenvelopedOnAuthenticatedSocket = true,
                )
                assertTrue(
                    "Expected Rejected for control-like frame with invalid bearerToken: $badTokenFrame",
                    badTokenOutcome is McpRelayFrameOutcome.Rejected,
                )

                val badPayloadFrame =
                    """{"type":"$controlType","bearerToken":"invalid-token","payload":{"jsonrpc":"2.0","id":1,"method":"tools/list"}}"""
                val badPayloadOutcome = McpRelayProtocol.handleIncomingRelayFrame(
                    rawText = badPayloadFrame,
                    server = server,
                    allowUnenvelopedOnAuthenticatedSocket = false,
                )
                assertTrue(
                    "Expected Rejected for control-like frame with payload and invalid bearerToken: $badPayloadFrame",
                    badPayloadOutcome is McpRelayFrameOutcome.Rejected,
                )

                val validTokenOutcome = McpRelayProtocol.handleIncomingRelayFrame(
                    rawText = """{"type":"$controlType","bearerToken":"$token"}""",
                    server = server,
                    allowUnenvelopedOnAuthenticatedSocket = true,
                )
                assertEquals(
                    "Expected NoReply for control-like frame with valid bearerToken when unenveloped is allowed: $controlType",
                    McpRelayFrameOutcome.NoReply,
                    validTokenOutcome,
                )
            }

            assertEquals(0, bridge.executedTools.size)
        }
    }

    @Test
    fun `url validation failures carry a typed reason kind with the English seam intact`() {
        fun kindOf(validation: McpUrlValidation): McpUrlValidationReason? {
            assertTrue("Expected Invalid, got $validation", validation is McpUrlValidation.Invalid)
            return (validation as McpUrlValidation.Invalid).kind
        }
        assertEquals(McpUrlValidationReason.RELAY_EMPTY, kindOf(McpRelayProtocol.validateRelayUrl("")))
        assertEquals(McpUrlValidationReason.RELAY_SCHEME, kindOf(McpRelayProtocol.validateRelayUrl("https://relay.example.com")))
        assertEquals(
            McpUrlValidationReason.RELAY_CREDENTIALS,
            kindOf(McpRelayProtocol.validateRelayUrl("wss://user:pass@relay.example.com")),
        )
        assertEquals(
            McpUrlValidationReason.RELAY_PLAIN_WS,
            kindOf(McpRelayProtocol.validateRelayUrl("ws://relay.example.com/mcp")),
        )
        assertEquals(
            McpUrlValidationReason.BLOCKED_METADATA_HOST,
            kindOf(McpRelayProtocol.validateRelayUrl("wss://169.254.169.254/relay")),
        )
        val blocked = McpRelayProtocol.validateRelayUrl("wss://127.0.0.1:8443/relay")
        assertEquals(McpUrlValidationReason.BLOCKED_NON_PUBLIC_HOST, kindOf(blocked))
        assertTrue((blocked as McpUrlValidation.Invalid).detail!!.contains("127.0.0.1"))
        assertEquals(McpUrlValidationReason.PUBLIC_EMPTY, kindOf(McpRelayProtocol.validatePublicEndpointUrl("")))
        assertEquals(
            McpUrlValidationReason.PUBLIC_SCHEME,
            kindOf(McpRelayProtocol.validatePublicEndpointUrl("ftp://mcp.example.com")),
        )
        assertEquals(
            McpUrlValidationReason.PUBLIC_PLAIN_HTTP,
            kindOf(McpRelayProtocol.validatePublicEndpointUrl("http://mcp.example.com")),
        )
        assertEquals(
            "Enter a wss:// WebSocket relay URL.",
            (McpRelayProtocol.validateRelayUrl("") as McpUrlValidation.Invalid).reason,
        )
    }

    @Test
    fun `rejects relay frames exceeding 64 KiB before JSON parsing while accepting frames at the limit`() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val token = McpLocalServer.generateBearerToken()

        McpLocalServer(policy = policy, bridge = bridge, bearerToken = token, port = 0).use { server ->
            // Deeply nested malformed JSON > 64 KiB must fail with -32600 (size limit), not -32700 (parse error) or StackOverflowError
            val oversizedMalformed = "{".repeat(McpRelayProtocol.MAX_RELAY_FRAME_BYTES + 1)
            val rejectedAscii = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = oversizedMalformed,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = true,
            )
            assertTrue("Expected Rejected for oversized ASCII frame", rejectedAscii is McpRelayFrameOutcome.Rejected)
            assertEquals(
                McpRelayProtocol.FRAME_TOO_LARGE_ERROR_JSON,
                (rejectedAscii as McpRelayFrameOutcome.Rejected).errorResponseText,
            )

            // Multi-byte UTF-8 frame whose char length is < 64 KiB but UTF-8 byte size is > 64 KiB
            val oversizedUtf8 = """{"type":"ping","pad":"${"中".repeat(22_000)}"}"""
            assertTrue(oversizedUtf8.length < McpRelayProtocol.MAX_RELAY_FRAME_BYTES)
            assertTrue(oversizedUtf8.toByteArray(Charsets.UTF_8).size > McpRelayProtocol.MAX_RELAY_FRAME_BYTES)
            val rejectedUtf8 = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = oversizedUtf8,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = true,
            )
            assertTrue("Expected Rejected for oversized multi-byte UTF-8 frame", rejectedUtf8 is McpRelayFrameOutcome.Rejected)
            assertEquals(
                McpRelayProtocol.FRAME_TOO_LARGE_ERROR_JSON,
                (rejectedUtf8 as McpRelayFrameOutcome.Rejected).errorResponseText,
            )

            // Valid frame at exactly 64 KiB is accepted
            val prefix = """{"type":"ping","pad":""""
            val suffix = """"}"""
            val exactLimitFrame = prefix + "a".repeat(McpRelayProtocol.MAX_RELAY_FRAME_BYTES - prefix.length - suffix.length) + suffix
            assertEquals(McpRelayProtocol.MAX_RELAY_FRAME_BYTES, exactLimitFrame.toByteArray(Charsets.UTF_8).size)
            val accepted = McpRelayProtocol.handleIncomingRelayFrame(
                rawText = exactLimitFrame,
                server = server,
                allowUnenvelopedOnAuthenticatedSocket = true,
            )
            assertEquals(McpRelayFrameOutcome.ReplyText("""{"type":"pong"}"""), accepted)
            assertEquals(0, bridge.executedTools.size)
        }
    }
}
