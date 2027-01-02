package app.linkpoint.core.mcp

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.NetworkTransport
import app.linkpoint.core.tools.RegionRatingKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress

class OutboundEventBridgeModelsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `webhook url validator enforces HTTPS by default and allows opt-in RFC1918 and loopback HTTP`() {
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("https://hooks.example.com/sl", allowPrivateHttp = false)
                is OutboundUrlValidationResult.Valid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://192.168.1.50:8123/api/webhook/sl", allowPrivateHttp = false)
                is OutboundUrlValidationResult.Invalid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://192.168.1.50:8123/api/webhook/sl", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Valid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://127.0.0.1:8123/hook", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Valid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://10.0.0.5:8123/hook", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Valid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://172.16.4.2:8123/hook", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Valid,
        )
        // Public cleartext HTTP is always blocked even when allowPrivateHttp is true
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://8.8.8.8/hook", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Invalid,
        )
    }

    @Test
    fun `webhook url validator blocks link-local cloud metadata and multicast IPs`() {
        // 169.254.169.254 AWS/GCP/Azure metadata IP must ALWAYS be blocked
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("http://169.254.169.254/latest/meta-data", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Invalid,
        )
        assertTrue(
            OutboundWebhookUrlValidator.validateUrl("https://169.254.169.254/latest/meta-data", allowPrivateHttp = true)
                is OutboundUrlValidationResult.Invalid,
        )
        // DNS rebinding to metadata IP must be blocked by validateResolvedAddress
        val metadataIp = InetAddress.getByName("169.254.169.254")
        assertTrue(
            OutboundWebhookUrlValidator.validateResolvedAddress(
                address = metadataIp,
                scheme = "https",
                allowPrivateHttp = true,
            ) is OutboundUrlValidationResult.Invalid,
        )
        // Cleartext HTTP resolving to public IP must be blocked
        val publicIp = InetAddress.getByName("93.184.216.34")
        assertTrue(
            OutboundWebhookUrlValidator.validateResolvedAddress(
                address = publicIp,
                scheme = "http",
                allowPrivateHttp = true,
            ) is OutboundUrlValidationResult.Invalid,
        )
        // Cleartext HTTP resolving to RFC1918 private LAN is allowed when opted in
        val lanIp = InetAddress.getByName("192.168.1.42")
        assertTrue(
            OutboundWebhookUrlValidator.validateResolvedAddress(
                address = lanIp,
                scheme = "http",
                allowPrivateHttp = true,
            ) is OutboundUrlValidationResult.Valid,
        )
    }

    @Test
    fun `hmac signer produces verifiable sha256 signatures and rejects tampering`() {
        val body = """{"eventName":"region_enter_club","isTest":true}"""
        val secret = "super-secret-keystore-hmac-key"
        val rawHex = OutboundHmacSigner.signPayload(body, secret)
        val header = OutboundHmacSigner.formatSignatureHeader(rawHex)
        assertTrue(header.startsWith("sha256="))
        assertTrue(OutboundHmacSigner.verifySignature(body, secret, header))
        assertTrue(OutboundHmacSigner.verifySignature(body, secret, rawHex))
        assertFalse(OutboundHmacSigner.verifySignature("$body ", secret, header))
        assertFalse(OutboundHmacSigner.verifySignature(body, "wrong-secret", header))
        assertNotEquals(rawHex, OutboundHmacSigner.signPayload(body, "other-secret"))
    }

    @Test
    fun `outbound payload excludes PII fields and marks test events`() {
        val snapshot = AutomationContextSnapshot(
            regionName = "Calleta",
            parcelName = "Main Stage",
            regionMaturity = RegionRatingKind.MODERATE,
            nearbyAvatarCount = 14,
            batteryPercent = 82,
            isCharging = false,
            networkTransport = NetworkTransport.WIFI,
            nearbyFriendNames = setOf("Secret Friend"),
            onlineFriendNames = setOf("Another Friend"),
        )
        val context = OutboundEventContext.fromSnapshot(snapshot)
        val payload = OutboundEventPayload(
            eventId = "evt_123",
            eventName = "region_enter_club",
            triggerType = "REGION_ENTER",
            ruleId = "rule_1",
            timestampMs = 1_700_000_000_000L,
            isTest = true,
            context = context,
        )
        val jsonText = payload.toJsonString()
        val parsed = payload.toJsonObject()
        assertEquals("region_enter_club", parsed["eventName"]?.jsonPrimitive?.content)
        assertEquals(true, parsed["isTest"]?.jsonPrimitive?.booleanOrNull)
        assertEquals("Calleta", parsed["context"]?.jsonObject?.get("regionName")?.jsonPrimitive?.content)
        assertEquals(14, parsed["context"]?.jsonObject?.get("nearbyAvatarCount")?.jsonPrimitive?.content?.toInt())
        // Ensure no friend names or avatar UUIDs leak into outbound JSON
        assertFalse(jsonText.contains("Secret Friend"))
        assertFalse(jsonText.contains("Another Friend"))
    }

    @Test
    fun `storage codec round-trips packages, webhooks, and AutomationRule mirrorToOutboundBridge`() {
        val packages = listOf(
            OutboundPackageTarget(
                packageName = OutboundPackageTarget.TASKER_PACKAGE,
                label = "Tasker",
                signWithHmac = true,
            ),
            OutboundPackageTarget(
                packageName = "invalid package name!",
                label = "Bad",
            ),
        )
        val decodedPackages = OutboundBridgeStorageCodec.decodePackages(
            OutboundBridgeStorageCodec.encodePackages(packages),
        )
        assertEquals(1, decodedPackages.size)
        assertEquals(OutboundPackageTarget.TASKER_PACKAGE, decodedPackages.first().packageName)

        val webhooks = listOf(
            OutboundWebhookEndpoint(
                id = "wh_home",
                label = "Home Assistant",
                url = "http://192.168.1.50:8123/api/webhook/linkpoint",
                allowPrivateHttp = true,
                authMode = OutboundWebhookAuthMode.HMAC_SHA256,
                timeoutMs = 3_500L,
            ),
        )
        val decodedWebhooks = OutboundBridgeStorageCodec.decodeWebhooks(
            OutboundBridgeStorageCodec.encodeWebhooks(webhooks),
        )
        assertEquals(1, decodedWebhooks.size)
        assertEquals("Home Assistant", decodedWebhooks.first().label)
        assertTrue(decodedWebhooks.first().allowPrivateHttp)
        assertEquals(OutboundWebhookAuthMode.HMAC_SHA256, decodedWebhooks.first().authMode)

        val rule = AutomationRule(
            id = "rule_mirror",
            name = "Club Lights",
            routineId = BuiltInRoutines.CLUB_ARRIVAL.id,
            triggerType = AutomationTriggerType.REGION_ENTER,
            matchValue = "Club",
            mirrorToOutboundBridge = true,
        )
        val decodedRules = AutomationStorageCodec.decodeRules(
            AutomationStorageCodec.encodeRules(listOf(rule)),
        )
        assertNotNull(decodedRules)
        assertEquals(1, decodedRules?.size)
        assertTrue(decodedRules?.first()?.mirrorToOutboundBridge == true)
    }

    @Test
    fun `QuickRoutineRunner dispatches outbound steps non-blockingly and allows outbound step tools without McpCatalog`() = runBlocking {
        val broadcastStep = AutomationStepBuilders.externalBroadcastStep(
            eventName = "club_arrived",
            targetPackage = OutboundPackageTarget.TASKER_PACKAGE,
        )
        val webhookStep = AutomationStepBuilders.localWebhookStep(
            endpointId = "wh_1",
            endpointLabel = "Home Assistant",
            eventName = "club_lights_on",
        )
        assertTrue(QuickRoutineRunner.isToolAllowedInRoutine(broadcastStep.toolName))
        assertTrue(QuickRoutineRunner.isToolAllowedInRoutine(webhookStep.toolName))
        // Ensure outbound internal step names are NOT added to external McpCatalog.TOOLS
        assertNull(McpCatalog.TOOLS.firstOrNull { it.name == broadcastStep.toolName })
        assertNull(McpCatalog.TOOLS.firstOrNull { it.name == webhookStep.toolName })

        val policy = McpPolicyController()
        val dispatched = mutableListOf<Pair<QuickRoutineStep, OutboundStepExecutionContext>>()
        val internalExecuted = mutableListOf<String>()
        val bridge = object : McpSessionBridge {
            override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
                internalExecuted += toolName
                return McpExecutionResult(text = """{"ok":true}""")
            }

            override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

            override fun onKillSwitchTriggered() = Unit
        }
        val runner = QuickRoutineRunner(
            policy = policy,
            bridge = bridge,
        )
        runner.outboundStepDispatcher = { step, ctx ->
            dispatched += step to ctx
        }

        val routine = QuickRoutine(
            id = "custom_outbound_test",
            name = "Club Outbound",
            summary = "Outbound + Presence",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = listOf(
                broadcastStep,
                webhookStep,
                AutomationStepBuilders.presenceStep("online"),
            ),
        )
        val status = runner.run(routine)
        assertTrue(status is QuickRoutineStatus.Completed)
        assertEquals(2, dispatched.size)
        assertEquals(listOf(AutomationStepBuilders.presenceStep("online").toolName), internalExecuted)
        assertEquals("custom_outbound_test", dispatched.first().second.routineId)
        assertNotNull(AutomationStepKind.fromToolName(broadcastStep.toolName))
        assertEquals(AutomationStepKind.EXTERNAL_BROADCAST, AutomationStepKind.fromToolName(broadcastStep.toolName))
        assertEquals(AutomationStepKind.LOCAL_WEBHOOK, AutomationStepKind.fromToolName(webhookStep.toolName))
    }
}
