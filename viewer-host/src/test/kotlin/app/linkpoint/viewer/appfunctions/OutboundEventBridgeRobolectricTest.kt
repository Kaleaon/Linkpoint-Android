package app.linkpoint.viewer.appfunctions

import android.content.Intent
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationRuleEvent
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationTriggerPayload
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.OutboundBridgeConfig
import app.linkpoint.core.mcp.OutboundDeliveryChannel
import app.linkpoint.core.mcp.OutboundDeliveryStatus
import app.linkpoint.core.mcp.OutboundHmacSigner
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookAuthMode
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.QuickRoutine
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class OutboundEventBridgeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `explicit package broadcast includes HMAC signature and blocks unallowlisted packages`() = runBlocking {
        val policy = McpPolicyController()
        val sentIntents = CopyOnWriteArrayList<Intent>()
        val secret = "test-keystore-broadcast-secret"
        val config = OutboundBridgeConfig(
            enabled = true,
            allowlistedPackages = listOf(
                OutboundPackageTarget(
                    packageName = OutboundPackageTarget.TASKER_PACKAGE,
                    label = "Tasker",
                    signWithHmac = true,
                ),
            ),
        )
        val bridge = OutboundEventBridge(
            policy = policy,
            scope = this,
            configProvider = { config },
            broadcastHmacSecretProvider = { secret },
            webhookSecretProvider = { "" },
            broadcastSender = { sentIntents += it },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val ok = bridge.sendTestBroadcast(
            targetPackage = OutboundPackageTarget.TASKER_PACKAGE,
            eventName = "region_enter_club",
            includeContext = true,
            signWithHmac = true,
        )
        assertEquals(OutboundDeliveryStatus.DELIVERED, ok.status)
        assertEquals(1, sentIntents.size)
        val intent = sentIntents.first()
        assertEquals(OutboundEventBridge.ACTION_AUTOMATION_EVENT, intent.action)
        assertEquals(OutboundPackageTarget.TASKER_PACKAGE, intent.`package`)
        val payloadJson = intent.getStringExtra(OutboundEventBridge.EXTRA_PAYLOAD_JSON).orEmpty()
        val signature = intent.getStringExtra(OutboundEventBridge.EXTRA_SIGNATURE_SHA256).orEmpty()
        assertTrue(payloadJson.contains("region_enter_club"))
        assertTrue(OutboundHmacSigner.verifySignature(payloadJson, secret, signature))

        // Unallowlisted package must be rejected with DENIED_BY_POLICY
        val blocked = bridge.sendTestBroadcast(
            targetPackage = "com.malicious.receiver",
            eventName = "region_enter_club",
        )
        assertEquals(OutboundDeliveryStatus.BLOCKED_POLICY, blocked.status)
        assertEquals(1, sentIntents.size)
        assertTrue(
            policy.auditLog.value.any {
                it.decision == McpAuditDecision.DENIED_BY_POLICY &&
                    it.event is McpAuditEvent.OutboundEventBlocked
            },
        )
    }

    @Test
    fun `local loopback webhook delivers signed POST payload and rejects redirects`() = runBlocking {
        val receivedBodies = CopyOnWriteArrayList<String>()
        val receivedSignatures = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/webhook/ok") { exchange ->
            val body = exchange.requestBody.bufferedReader().readText()
            receivedBodies += body
            receivedSignatures += exchange.requestHeaders.getFirst(OutboundEventBridge.HEADER_SIGNATURE_256).orEmpty()
            val resp = """{"ok":true}""".toByteArray()
            exchange.sendResponseHeaders(200, resp.size.toLong())
            exchange.responseBody.use { it.write(resp) }
        }
        server.createContext("/api/webhook/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "https://example.com/exfiltrate")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val port = server.address.port
            val policy = McpPolicyController()
            val hmacSecret = "webhook-keystore-secret-123"
            val okEndpoint = OutboundWebhookEndpoint(
                id = "wh_ok",
                label = "Home Assistant",
                url = "http://127.0.0.1:$port/api/webhook/ok",
                allowPrivateHttp = true,
                authMode = OutboundWebhookAuthMode.HMAC_SHA256,
            )
            val redirectEndpoint = OutboundWebhookEndpoint(
                id = "wh_redir",
                label = "Redirect Test",
                url = "http://127.0.0.1:$port/api/webhook/redirect",
                allowPrivateHttp = true,
                authMode = OutboundWebhookAuthMode.NONE,
            )
            val bridge = OutboundEventBridge(
                policy = policy,
                scope = this,
                configProvider = {
                    OutboundBridgeConfig(
                        enabled = true,
                        webhookEndpoints = listOf(okEndpoint, redirectEndpoint),
                    )
                },
                broadcastHmacSecretProvider = { "" },
                webhookSecretProvider = { if (it == "wh_ok") hmacSecret else "" },
                broadcastSender = {},
                ioDispatcher = Dispatchers.Unconfined,
            )

            val okResult = bridge.sendTestWebhook(
                endpointId = "wh_ok",
                eventName = "region_enter_club",
                includeContext = true,
                signWithHmac = true,
            )
            assertEquals(OutboundDeliveryStatus.DELIVERED, okResult.status)
            assertEquals(200, okResult.httpStatusCode)
            assertEquals(1, receivedBodies.size)
            assertTrue(receivedBodies.first().contains("\"isTest\":true"))
            assertTrue(OutboundHmacSigner.verifySignature(receivedBodies.first(), hmacSecret, receivedSignatures.first()))

            // Redirect response (302) must NOT be followed and must be reported as BLOCKED_POLICY
            val redirResult = bridge.sendTestWebhook(
                endpointId = "wh_redir",
                eventName = "region_enter_club",
            )
            assertEquals(OutboundDeliveryStatus.BLOCKED_POLICY, redirResult.status)
            assertEquals(302, redirResult.httpStatusCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `kill switch blocks all outbound broadcasts and webhooks with DENIED_BY_POLICY audit entry`() = runBlocking {
        val policy = McpPolicyController()
        policy.triggerKillSwitch(McpKillSwitchSource.CONTROL_CENTER) {}
        val sentIntents = CopyOnWriteArrayList<Intent>()
        val bridge = OutboundEventBridge(
            policy = policy,
            scope = this,
            configProvider = {
                OutboundBridgeConfig(
                    enabled = true,
                    allowlistedPackages = listOf(
                        OutboundPackageTarget(OutboundPackageTarget.TASKER_PACKAGE, "Tasker"),
                    ),
                    webhookEndpoints = listOf(
                        OutboundWebhookEndpoint(
                            id = "wh_1",
                            label = "Local",
                            url = "http://127.0.0.1:8123/hook",
                            allowPrivateHttp = true,
                        ),
                    ),
                )
            },
            broadcastHmacSecretProvider = { "secret" },
            webhookSecretProvider = { "secret" },
            broadcastSender = { sentIntents += it },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val bcResult = bridge.sendTestBroadcast(OutboundPackageTarget.TASKER_PACKAGE)
        assertEquals(OutboundDeliveryStatus.BLOCKED_KILL_SWITCH, bcResult.status)
        assertTrue(sentIntents.isEmpty())

        val whResult = bridge.sendTestWebhook("wh_1")
        assertEquals(OutboundDeliveryStatus.BLOCKED_KILL_SWITCH, whResult.status)
        assertTrue(bridge.recentDeliveries.value.size >= 2)
        assertTrue(
            policy.auditLog.value.any {
                it.decision == McpAuditDecision.DENIED_BY_POLICY &&
                    it.event is McpAuditEvent.OutboundEventBlocked
            },
        )
    }

    @Test
    fun `mirrorRuleFiredAsync only mirrors rules with mirrorToOutboundBridge enabled`() = runBlocking {
        val policy = McpPolicyController()
        val sentIntents = CopyOnWriteArrayList<Intent>()
        val bridge = OutboundEventBridge(
            policy = policy,
            scope = this,
            configProvider = {
                OutboundBridgeConfig(
                    enabled = true,
                    allowlistedPackages = listOf(
                        OutboundPackageTarget(OutboundPackageTarget.TASKER_PACKAGE, "Tasker"),
                    ),
                )
            },
            broadcastHmacSecretProvider = { "secret" },
            webhookSecretProvider = { "" },
            broadcastSender = { sentIntents += it },
            ioDispatcher = Dispatchers.Unconfined,
        )

        val routine = QuickRoutine(
            id = "r1",
            name = "Club Mode",
            summary = "Club Mode",
            icon = app.linkpoint.core.mcp.QuickRoutineIcon.MUSIC_NOTE,
            steps = listOf(AutomationStepBuilders.presenceStep("online")),
        )
        val noMirrorRule = AutomationRule(
            id = "rule_no_mirror",
            name = "No Mirror",
            routineId = "r1",
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Club",
            mirrorToOutboundBridge = false,
        )
        bridge.mirrorRuleFiredAsync(
            AutomationRuleEvent.Fired(
                rule = noMirrorRule,
                routine = routine,
                reason = "Entered Club",
                triggerPayload = AutomationTriggerPayload.RegionEntered(ruleName = noMirrorRule.name, regionName = "Club"),
                triggeredAtMs = 1_700_000_000_000L,
            ),
        )
        assertTrue(sentIntents.isEmpty())

        val mirrorRule = noMirrorRule.copy(id = "rule_yes_mirror", mirrorToOutboundBridge = true)
        bridge.mirrorRuleFiredAsync(
            AutomationRuleEvent.Fired(
                rule = mirrorRule,
                routine = routine,
                reason = "Entered Club",
                triggerPayload = AutomationTriggerPayload.RegionEntered(ruleName = mirrorRule.name, regionName = "Club"),
                triggeredAtMs = 1_700_000_000_001L,
            ),
        )
        assertEquals(1, sentIntents.size)
        val delivered = bridge.recentDeliveries.value.firstOrNull()
        assertNotNull(delivered)
        assertEquals(OutboundDeliveryChannel.BROADCAST, delivered?.channel)
        assertFalse(delivered?.isTest ?: true)
    }
}
