package app.linkpoint.core

import app.linkpoint.core.economy.LandPreflightClient
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandMembershipUpgradeInfo
import app.linkpoint.core.model.LandPreflightResult
import app.linkpoint.core.model.LandPreflightState
import app.linkpoint.core.model.LandUseImpactInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseValidationResult
import app.linkpoint.core.model.ParcelPurchaseValidator
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.util.UUID

class LandPreflightClientTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class RecordingHttp(
        private val handler: suspend (method: String, url: String, body: ByteArray?) -> HttpResponse,
    ) : Http {
        data class RecordedCall(
            val method: String,
            val url: String,
            val bodyText: String,
        )

        val calls = mutableListOf<RecordedCall>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            calls += RecordedCall("GET", url, "")
            return handler("GET", url, null)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            calls += RecordedCall("POST", url, body.toString(Charsets.UTF_8))
            return handler("POST", url, body)
        }

        override suspend fun requestNoRedirect(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            calls += RecordedCall(method, url, body?.toString(Charsets.UTF_8).orEmpty())
            return handler(method, url, body)
        }
    }

    private fun publicHostPolicy(): EndpointPolicy = EndpointPolicy.withResolver(
        allowsLocal = false,
    ) { listOf(InetAddress.getByName("93.184.216.34")) }

    @Test
    fun gridPresetsExposeStrictHttpsHelperUriForSecondLifeAndEmptyForOpenSim() {
        assertEquals("https://secondlife.com/helpers/", Grid.AGNI.helperUri)
        assertEquals("https://aditi-secondlife.webdev.lindenlab.com/helpers/", Grid.ADITI.helperUri)
        assertEquals("", Grid.OSGRID.helperUri)
        assertEquals("", Grid.KITELY.helperUri)
        assertEquals("", Grid.LOCAL.helperUri)
        assertEquals("", Grid.MY_WORLD.helperUri)
    }

    @Test
    fun parseGridInfoXmlAndResolveCustomGridMapEconomyToHelperUri() = runBlocking {
        val xml = """
            <gridinfo>
              <gridnick>osgrid-test</gridnick>
              <gridname>OSgrid Test</gridname>
              <login>https://login.example.org/</login>
              <economy>https://economy.example.org/helpers/</economy>
            </gridinfo>
        """.trimIndent()

        val probed = LoginClient.parseGridInfoXml(xml, allowCleartext = false)!!
        assertEquals("https://economy.example.org/helpers/", probed.economyUrl)

        val http = RecordingHttp { _, _, _ -> HttpResponse(200, xml.toByteArray(Charsets.UTF_8)) }
        val resolved = LoginClient.resolveCustomGrid(
            http = http,
            rawUri = "https://login.example.org/",
            endpointPolicy = publicHostPolicy(),
        )
        assertEquals("https://economy.example.org/helpers/", resolved.helperUri)

        // Round-trip through custom grid serialization preserves helperUri and enforces cleartext policy
        val encoded = Grid.encodeCustomList(
            listOf(
                resolved,
                Grid(
                    key = "custom-http-blocked",
                    label = "Strict Custom",
                    loginUrl = "https://strict.example.org/",
                    helperUri = "http://strict.example.org/helpers/",
                    allowCleartextCaps = false,
                ),
                Grid(
                    key = "custom-http-allowed",
                    label = "OpenSim HTTP",
                    loginUrl = "http://opensim.example.org:8002/",
                    helperUri = "http://opensim.example.org:8002/helpers/",
                    allowCleartextCaps = true,
                ),
            ),
        )
        val decoded = Grid.decodeCustomList(encoded).associateBy { it.key }
        assertEquals("https://economy.example.org/helpers/", decoded[resolved.key]?.helperUri)
        assertEquals("", decoded["custom-http-blocked"]?.helperUri)
        assertEquals("http://opensim.example.org:8002/helpers/", decoded["custom-http-allowed"]?.helperUri)
    }

    @Test
    fun resolveEndpointUrlEnforcesStrictHttpsPolicyAndAppendsLandtoolPhp() {
        val policy = publicHostPolicy()
        assertEquals(
            "https://secondlife.com/helpers/landtool.php",
            LandPreflightClient.resolveEndpointUrl("https://secondlife.com/helpers/", endpointPolicy = policy),
        )
        assertEquals(
            "https://secondlife.com/helpers/landtool.php",
            LandPreflightClient.resolveEndpointUrl("https://secondlife.com/helpers", endpointPolicy = policy),
        )
        assertEquals(
            "https://secondlife.com/helpers/landtool.php",
            LandPreflightClient.resolveEndpointUrl("https://secondlife.com/helpers/landtool.php", endpointPolicy = policy),
        )

        // Second Life host must NEVER allow cleartext HTTP even if allowCleartext = true
        try {
            val _ = LandPreflightClient.resolveEndpointUrl(
                helperUri = "http://secondlife.com/helpers/",
                allowCleartext = true,
                endpointPolicy = policy,
            )
            fail("Expected cleartext Second Life helperUri to be blocked")
        } catch (_: IllegalArgumentException) {
            // expected
        } catch (_: EndpointBlockedException) {
            // expected
        }

        // Custom OpenSim cleartext blocked when allowCleartext = false, permitted when allowCleartext = true
        try {
            val _ = LandPreflightClient.resolveEndpointUrl(
                helperUri = "http://opensim.example.org/helpers/",
                allowCleartext = false,
                endpointPolicy = policy,
            )
            fail("Expected cleartext OpenSim helperUri without opt-in to be blocked")
        } catch (_: IllegalArgumentException) {
            // expected
        } catch (_: EndpointBlockedException) {
            // expected
        }
        assertEquals(
            "http://opensim.example.org/helpers/landtool.php",
            LandPreflightClient.resolveEndpointUrl(
                helperUri = "http://opensim.example.org/helpers/",
                allowCleartext = true,
                endpointPolicy = policy,
            ),
        )

        // Userinfo and private IPs under PUBLIC_ONLY are rejected
        for (bad in listOf(
            "https://user:pass@secondlife.com/helpers/",
            "https://192.168.1.50/helpers/",
            "http://127.0.0.1:9000/helpers/",
        )) {
            try {
                val _ = LandPreflightClient.resolveEndpointUrl(bad, allowCleartext = false, endpointPolicy = EndpointPolicy.PUBLIC_ONLY)
                fail("Expected $bad to be rejected")
            } catch (_: IllegalArgumentException) {
                // expected
            } catch (_: EndpointBlockedException) {
                // expected
            }
        }
    }

    @Test
    fun preflightSendsBuyLandPrepAndParsesTierIncreaseAndMembershipUpgrade() = runBlocking {
        val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val secureSessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

        val tierIncreaseXml = XmlRpc.methodResponse(
            mapOf(
                "success" to true,
                "membership" to mapOf("upgrade" to false),
                "landUse" to mapOf(
                    "upgrade" to true,
                    "action" to "Increase monthly land use fee to $22.00 USD / mo",
                ),
            ),
        )
        val http = RecordingHttp { _, _, _ -> HttpResponse(200, tierIncreaseXml.toByteArray(Charsets.UTF_8)) }

        val state = LandPreflightClient.preflight(
            http = http,
            helperUri = Grid.AGNI.helperUri,
            allowCleartext = false,
            endpointPolicy = publicHostPolicy(),
            agentId = agentId,
            secureSessionId = secureSessionId,
            language = "en",
            billableArea = 4096,
            currencyBuy = 0,
        )

        assertEquals(1, http.calls.size)
        val call = http.calls.single()
        assertEquals("POST", call.method)
        assertEquals("https://secondlife.com/helpers/landtool.php", call.url)
        val parsedCall = XmlRpc.parseMethodCall(call.bodyText)
        assertEquals("buyLandPrep", parsedCall.method)
        @Suppress("UNCHECKED_CAST")
        val sentStruct = parsedCall.parameters.single() as Map<String, Any?>
        assertEquals(agentId.toString(), sentStruct["agentId"])
        assertEquals(secureSessionId.toString(), sentStruct["secureSessionId"])
        assertEquals("en", sentStruct["language"])
        assertEquals(4096, sentStruct["billableArea"])
        assertEquals(0, sentStruct["currencyBuy"])

        val ready = state as LandPreflightState.Ready
        assertFalse(ready.result.membership.upgradeRequired)
        assertTrue(ready.result.landUse.upgradeRequired)
        assertEquals("Increase monthly land use fee to $22.00 USD / mo", ready.result.landUse.action)

        // Membership upgrade with plan labels
        val membershipXml = XmlRpc.methodResponse(
            mapOf(
                "success" to true,
                "membership" to mapOf(
                    "upgrade" to true,
                    "action" to "Upgrade to a Premium account to own mainland.",
                    "levels" to listOf(
                        mapOf("id" to "premium", "description" to "Premium ($11.99/mo)"),
                        mapOf("id" to "premium_plus", "description" to "Premium Plus ($29.99/mo)"),
                    ),
                ),
                "landUse" to mapOf("upgrade" to false),
            ),
        )
        val membershipState = LandPreflightClient.parseResponseXml(
            xml = membershipXml,
            fallbackUpgradeUrl = LandPreflightClient.DEFAULT_SECOND_LIFE_MEMBERSHIP_URL,
        ) as LandPreflightState.Ready
        assertTrue(membershipState.result.membership.upgradeRequired)
        assertEquals("Upgrade to a Premium account to own mainland.", membershipState.result.membership.action)
        assertEquals(listOf("Premium ($11.99/mo)", "Premium Plus ($29.99/mo)"), membershipState.result.membership.planLabels)
        assertEquals(LandPreflightClient.DEFAULT_SECOND_LIFE_MEMBERSHIP_URL, membershipState.result.membership.upgradeUrl)
    }

    @Test
    fun preflightHandlesBlankHelperRedirectsFaultsTimeoutsAndRedactsSecureSessionId() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.fromString("99999999-8888-7777-6666-555555555555")

        // Blank helperUri -> NotApplicable with zero network calls
        val unusedHttp = RecordingHttp { _, _, _ -> throw AssertionError("Should not perform HTTP request") }
        assertEquals(
            LandPreflightState.NotApplicable,
            LandPreflightClient.preflight(
                http = unusedHttp,
                helperUri = "",
                agentId = agentId,
                secureSessionId = secureSessionId,
                billableArea = 512,
            ),
        )
        assertTrue(unusedHttp.calls.isEmpty())

        // Cross-domain 302 redirect is blocked
        val redirectHttp = RecordingHttp { _, _, _ ->
            HttpResponse(302, ByteArray(0), mapOf("Location" to "https://evil.example/landtool.php"))
        }
        val redirectState = LandPreflightClient.preflight(
            http = redirectHttp,
            helperUri = Grid.AGNI.helperUri,
            endpointPolicy = publicHostPolicy(),
            agentId = agentId,
            secureSessionId = secureSessionId,
            billableArea = 512,
        ) as LandPreflightState.Error
        assertTrue(redirectState.message.contains("302"))

        // Server success=false errorMessage
        val failureXml = XmlRpc.methodResponse(
            mapOf(
                "success" to false,
                "errorMessage" to "Parcel is not available for purchase.",
            ),
        )
        val failureState = LandPreflightClient.parseResponseXml(failureXml) as LandPreflightState.Error
        assertEquals("Parcel is not available for purchase.", failureState.message)

        // XML-RPC Fault
        val faultXml = """
            <?xml version="1.0"?>
            <methodResponse><fault><value><struct>
              <member><name>faultCode</name><value><int>500</int></value></member>
              <member><name>faultString</name><value><string>Billing backend unavailable</string></value></member>
            </struct></value></fault></methodResponse>
        """.trimIndent()
        val faultState = LandPreflightClient.parseResponseXml(faultXml) as LandPreflightState.Error
        assertEquals("Billing backend unavailable", faultState.message)

        // Timeout
        val slowHttp = RecordingHttp { _, _, _ ->
            delay(2_500L)
            HttpResponse(200, ByteArray(0))
        }
        val timeoutState = LandPreflightClient.preflight(
            http = slowHttp,
            helperUri = Grid.AGNI.helperUri,
            endpointPolicy = publicHostPolicy(),
            agentId = agentId,
            secureSessionId = secureSessionId,
            billableArea = 512,
            timeoutMs = 1_000,
        ) as LandPreflightState.Error
        assertTrue(timeoutState.message.contains("timed out", ignoreCase = true))

        // Error message redaction: never leak secureSessionId
        val leakyHttp = RecordingHttp { _, _, _ ->
            throw IOException("Upstream error for token $secureSessionId")
        }
        val redactedState = LandPreflightClient.preflight(
            http = leakyHttp,
            helperUri = Grid.AGNI.helperUri,
            endpointPolicy = publicHostPolicy(),
            agentId = agentId,
            secureSessionId = secureSessionId,
            billableArea = 512,
        ) as LandPreflightState.Error
        assertFalse(redactedState.message.contains(secureSessionId.toString()))
        assertTrue(redactedState.message.contains("<redacted>"))
    }

    @Test
    fun parcelPurchaseValidatorEnforcesAllLandPreflightStates() {
        val selfId = UUID.randomUUID()
        val parcel = ParcelInfo(
            localId = 7,
            name = "Sunset Cove",
            description = "",
            areaSqm = 4096,
            ownerId = UUID.randomUUID(),
            maxPrims = 1406,
            totalPrims = 100,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.FOR_SALE,
            salePrice = 12_500,
        )

        // NotApplicable passes
        assertEquals(
            ParcelPurchaseValidationResult.Valid(12_500),
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = LandPreflightState.NotApplicable,
            ),
        )

        // Loading blocks
        assertEquals(
            ParcelPurchaseValidationResult.PreflightPending,
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = LandPreflightState.Loading,
            ),
        )

        // Error blocks
        assertEquals(
            ParcelPurchaseValidationResult.PreflightFailed("Timeout"),
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = LandPreflightState.Error("Timeout"),
            ),
        )

        // Membership upgrade blocks even if tierIncreaseAccepted is true
        assertEquals(
            ParcelPurchaseValidationResult.MembershipUpgradeRequired,
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = LandPreflightState.Ready(
                    LandPreflightResult(
                        membership = LandMembershipUpgradeInfo(upgradeRequired = true, action = "Upgrade to Premium"),
                    ),
                ),
                tierIncreaseAccepted = true,
            ),
        )

        // Land use tier increase requires explicit acknowledgment
        val tierIncreaseState = LandPreflightState.Ready(
            LandPreflightResult(
                landUse = LandUseImpactInfo(upgradeRequired = true, action = "$22.00 USD / mo"),
            ),
        )
        assertEquals(
            ParcelPurchaseValidationResult.TierIncreaseNotAccepted,
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = tierIncreaseState,
                tierIncreaseAccepted = false,
            ),
        )
        assertEquals(
            ParcelPurchaseValidationResult.Valid(12_500),
            ParcelPurchaseValidator.validatePurchase(
                parcel = parcel,
                selfId = selfId,
                currentBalance = 20_000,
                covenantId = Messages.NULL_UUID,
                preflightState = tierIncreaseState,
                tierIncreaseAccepted = true,
            ),
        )
    }

    @Test
    fun viewerSessionPreflightLandPurchaseUsesSessionCredentialsAndGridHelperUri() = runTest {
        val agentId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val sessionId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val secureSessionId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val responseXml = XmlRpc.methodResponse(
            mapOf(
                "success" to true,
                "membership" to mapOf("upgrade" to false),
                "landUse" to mapOf("upgrade" to false, "action" to "No change to monthly land use fee."),
            ),
        )
        val http = RecordingHttp { _, _, _ -> HttpResponse(200, responseXml.toByteArray(Charsets.UTF_8)) }
        val sessionScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val session = createTestViewerSession(
            http = http,
            scope = sessionScope,
            endpointPolicy = publicHostPolicy(),
        )
        try {
            session.agentIdBacking = agentId
            session.sessionIdBacking = sessionId
            session.secureSessionId = secureSessionId
            session.worldState._state.value = ConnectionState.CONNECTED
            session.currentGrid = Grid.AGNI

            val ready = session.preflightLandPurchase(billableArea = 1024, language = "en") as LandPreflightState.Ready
            assertFalse(ready.result.landUse.upgradeRequired)
            assertEquals("No change to monthly land use fee.", ready.result.landUse.action)
            assertEquals("https://secondlife.com/helpers/landtool.php", http.calls.single().url)

            // OpenSim grid without helperUri skips preflight
            assertEquals(
                LandPreflightState.NotApplicable,
                session.preflightLandPurchase(billableArea = 1024, grid = Grid.OSGRID),
            )
            assertEquals(1, http.calls.size)
        } finally {
            sessionScope.cancel()
        }
    }
}
