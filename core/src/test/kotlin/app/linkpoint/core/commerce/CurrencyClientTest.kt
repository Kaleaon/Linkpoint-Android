package app.linkpoint.core.commerce

import app.linkpoint.core.FakeSim
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpResponseTooLargeException
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.TimeUnit

class CurrencyClientTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout(30, TimeUnit.SECONDS)
    private class CapturingHttp(
        private val handler: (url: String, body: String, timeoutMs: Int, maxResponseBytes: Int) -> HttpResponse,
    ) : Http {
        val capturedUrls = mutableListOf<String>()
        val capturedBodies = mutableListOf<String>()
        val capturedMethods = mutableListOf<String>()
        var postCallCount: Int = 0
        var requestNoRedirectCallCount: Int = 0
        var lastTimeoutMs: Int = -1
        var lastMaxResponseBytes: Int = -1

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            postCallCount++
            fail("CurrencyClient must use requestNoRedirect instead of redirect-following post()")
            throw AssertionError("Unreachable")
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
            requestNoRedirectCallCount++
            val text = body?.toString(Charsets.UTF_8).orEmpty()
            capturedMethods += method
            capturedUrls += url
            capturedBodies += text
            lastTimeoutMs = timeoutMs
            lastMaxResponseBytes = maxResponseBytes
            return handler(url, text, timeoutMs, maxResponseBytes)
        }
    }

    @Test
    fun gridPresetsPopulateSecondLifeHelperUrisAndParseGridInfoXml() {
        assertEquals("https://secondlife.com/helpers/", Grid.AGNI.helperUri)
        assertEquals("https://aditi-secondlife.webdev.lindenlab.com/helpers/", Grid.ADITI.helperUri)
        assertEquals("", Grid.OSGRID.helperUri)
        assertEquals("", Grid.KITELY.helperUri)
        assertEquals("", Grid.LOCAL.helperUri)

        val economyXml = """
            <gridinfo>
              <gridnick>osgrid</gridnick>
              <gridname>OSgrid</gridname>
              <login>https://login.osgrid.org/</login>
              <economy>https://economy.osgrid.org/helpers/</economy>
            </gridinfo>
        """.trimIndent()
        val parsedEconomy = LoginClient.parseGridInfoXml(economyXml)
        assertNotNull(parsedEconomy)
        assertEquals("https://economy.osgrid.org/helpers/", parsedEconomy!!.helperUri)

        val helperUriXml = """
            <gridinfo>
              <gridnick>custom</gridnick>
              <login>https://grid.example.org:8002/</login>
              <helperuri>http://grid.example.org:9000/helpers/</helperuri>
            </gridinfo>
        """.trimIndent()
        assertEquals("", LoginClient.parseGridInfoXml(helperUriXml, allowCleartext = false)!!.helperUri)
        assertEquals(
            "http://grid.example.org:9000/helpers/",
            LoginClient.parseGridInfoXml(helperUriXml, allowCleartext = true)!!.helperUri,
        )

        val customHttps = Grid(
            key = LoginClient.customGridKey("https://grid.example.org:8002/", "httpsgrid"),
            label = "HTTPS Grid",
            loginUrl = "https://grid.example.org:8002/",
            helperUri = "https://grid.example.org/helpers/",
            allowCleartextCaps = false,
        )
        val customCleartextRejected = Grid(
            key = LoginClient.customGridKey("https://strict.example.org:8002/", "strict"),
            label = "Strict Grid",
            loginUrl = "https://strict.example.org:8002/",
            helperUri = "http://strict.example.org/helpers/",
            allowCleartextCaps = false,
        )
        val customCleartextOptIn = Grid(
            key = LoginClient.customGridKey("http://opensim.example.org:8002/", "opensim"),
            label = "OpenSim OptIn",
            loginUrl = "http://opensim.example.org:8002/",
            helperUri = "http://opensim.example.org/helpers/",
            allowCleartextCaps = true,
        )
        val decoded = Grid.decodeCustomList(
            Grid.encodeCustomList(listOf(customHttps, customCleartextRejected, customCleartextOptIn)),
        )
        assertEquals(3, decoded.size)
        assertEquals("https://grid.example.org/helpers/", decoded[0].helperUri)
        assertEquals("", decoded[1].helperUri)
        assertEquals("http://opensim.example.org/helpers/", decoded[2].helperUri)
    }

    @Test
    fun endpointPolicyEnforcesStrictHttpsOnSecondLifeAndOptInCleartextOnCustomGrids() {
        assertEquals(
            "https://secondlife.com/helpers/currency.php",
            CurrencyClient.resolveCurrencyEndpoint("https://secondlife.com/helpers/"),
        )
        assertEquals(
            "https://secondlife.aditi.lindenlab.com/helpers/currency.php",
            CurrencyClient.resolveCurrencyEndpoint("https://secondlife.aditi.lindenlab.com/helpers"),
        )
        assertEquals(
            "https://secondlife.com/helpers/currency.php",
            CurrencyClient.resolveCurrencyEndpoint("https://secondlife.com/helpers/currency.php"),
        )

        // Second Life hosts must reject cleartext even when allowCleartext = true
        try {
            val _ = CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://secondlife.com/helpers/",
                allowCleartext = true,
            )
            fail("Expected cleartext Second Life helper URI to be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            val _ = CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://secondlife.aditi.lindenlab.com/helpers/",
                allowCleartext = true,
            )
            fail("Expected cleartext Aditi helper URI to be rejected")
        } catch (_: IllegalArgumentException) {
            // expected
        }

        // Custom OpenSim grid cleartext requires explicit allowCleartext = true
        try {
            val _ = CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://economy.opensim.example/helpers/",
                allowCleartext = false,
            )
            fail("Expected cleartext custom helper URI to be rejected when opt-in is false")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        assertEquals(
            "http://economy.opensim.example/helpers/currency.php",
            CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://economy.opensim.example/helpers/",
                allowCleartext = true,
            ),
        )

        // Loopback blocked under PUBLIC_ONLY, permitted under ALLOW_LOCAL
        try {
            val _ = CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://127.0.0.1:9000/helpers/",
                allowCleartext = false,
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            )
            fail("Expected loopback helper URI to be blocked under PUBLIC_ONLY")
        } catch (_: EndpointBlockedException) {
            // expected
        }
        assertEquals(
            "http://127.0.0.1:9000/helpers/currency.php",
            CurrencyClient.resolveCurrencyEndpoint(
                helperUri = "http://127.0.0.1:9000/helpers/",
                allowCleartext = false,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
    }

    @Test
    fun getCurrencyQuoteEncodesXmlRpcAndParsesLiveQuote() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val http = CapturingHttp { _, _, _, _ ->
            val xml = XmlRpc.methodResponse(
                mapOf(
                    "success" to true,
                    "currency" to mapOf(
                        "estimatedCost" to 503,
                        "currencyBuy" to 1250,
                    ),
                ),
            )
            HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
        }
        val client = CurrencyClient(http = http)

        val result = client.getCurrencyQuote(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 1250,
        )

        assertTrue(result is CurrencyQuoteResult.Success)
        val quote = (result as CurrencyQuoteResult.Success).quote
        assertEquals(1250, quote.currencyBuy)
        assertEquals(503, quote.estimatedCostCents)

        assertEquals(listOf("https://secondlife.com/helpers/currency.php"), http.capturedUrls)
        assertEquals(listOf("POST"), http.capturedMethods)
        assertEquals(1, http.requestNoRedirectCallCount)
        assertEquals(0, http.postCallCount)
        assertEquals(CurrencyClient.DEFAULT_TIMEOUT_MS, http.lastTimeoutMs)
        assertEquals(CurrencyClient.MAX_RESPONSE_BYTES, http.lastMaxResponseBytes)

        val call = XmlRpc.parseMethodCall(http.capturedBodies.single())
        assertEquals("getCurrencyQuote", call.method)
        val params = call.parameters.single() as Map<*, *>
        assertEquals(agentId.toString(), params["agentId"])
        assertEquals(secureSessionId.toString(), params["secureSessionId"])
        assertEquals(1250, params["currencyBuy"])
        assertEquals(0, params["estimatedCost"])
    }

    @Test
    fun buyCurrencyEncodesEstimatedCostAndParsesSuccess() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val http = CapturingHttp { _, _, _, _ ->
            val xml = XmlRpc.methodResponse(
                mapOf(
                    "success" to true,
                    "currency" to mapOf(
                        "currencyBuy" to 1250,
                        "estimatedCost" to 503,
                    ),
                ),
            )
            HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
        }
        val client = CurrencyClient(http = http)

        val result = client.buyCurrency(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 1250,
            estimatedCostCents = 503,
        )

        assertTrue(result is CurrencyPurchaseResult.Success)
        val success = result as CurrencyPurchaseResult.Success
        assertEquals(1250, success.currencyBought)
        assertEquals(503, success.estimatedCostCents)
        assertEquals(listOf("POST"), http.capturedMethods)
        assertEquals(1, http.requestNoRedirectCallCount)
        assertEquals(0, http.postCallCount)

        val call = XmlRpc.parseMethodCall(http.capturedBodies.single())
        assertEquals("buyCurrency", call.method)
        val params = call.parameters.single() as Map<*, *>
        assertEquals(agentId.toString(), params["agentId"])
        assertEquals(secureSessionId.toString(), params["secureSessionId"])
        assertEquals(1250, params["currencyBuy"])
        assertEquals(503, params["estimatedCost"])
    }

    @Test
    fun billingErrorSanitizesErrorUriAndRejectsInsecureSchemes() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val httpsHttp = CapturingHttp { _, _, _, _ ->
            val xml = XmlRpc.methodResponse(
                mapOf(
                    "success" to false,
                    "errorMessage" to "No payment method on file.",
                    "errorURI" to "https://secondlife.com/my/account/billing.php",
                ),
            )
            HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
        }
        val quoteError = CurrencyClient(http = httpsHttp).getCurrencyQuote(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
        )
        assertTrue(quoteError is CurrencyQuoteResult.BillingError)
        val billingErr = quoteError as CurrencyQuoteResult.BillingError
        assertEquals("No payment method on file.", billingErr.message)
        assertEquals("https://secondlife.com/my/account/billing.php", billingErr.errorUri)

        val insecureUriHttp = CapturingHttp { _, _, _, _ ->
            val xml = XmlRpc.methodResponse(
                mapOf(
                    "success" to false,
                    "errorMessage" to "Billing profile required.",
                    "errorURI" to "http://evil.example/phish",
                ),
            )
            HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
        }
        val buyError = CurrencyClient(http = insecureUriHttp).buyCurrency(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
            estimatedCostCents = 210,
        )
        assertTrue(buyError is CurrencyPurchaseResult.BillingError)
        val buyBillingErr = buyError as CurrencyPurchaseResult.BillingError
        assertEquals("Billing profile required.", buyBillingErr.message)
        assertNull(buyBillingErr.errorUri)
    }

    @Test
    fun oversizedResponseMapsToNetworkErrorWithoutLeakingSecrets() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val http = CapturingHttp { _, _, _, maxBytes ->
            throw HttpResponseTooLargeException(maxBytes = maxBytes)
        }
        val result = CurrencyClient(http = http).getCurrencyQuote(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
        )
        assertTrue(result is CurrencyQuoteResult.NetworkError)
        val message = (result as CurrencyQuoteResult.NetworkError).message
        assertTrue(message.contains("size limit", ignoreCase = true))
        assertTrue(!message.contains(secureSessionId.toString()))
    }

    @Test
    fun redirectsAreBlockedViaRequestNoRedirectWithoutLeakingLocationOrSecureSessionId() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val redirectLocation = "https://attacker.example/steal?sid=$secureSessionId"

        for (status in listOf(301, 302, 307, 308)) {
            val quoteHttp = CapturingHttp { _, _, _, _ ->
                HttpResponse(
                    status = status,
                    body = ByteArray(0),
                    headers = mapOf("Location" to redirectLocation),
                )
            }
            val quoteResult = CurrencyClient(http = quoteHttp).getCurrencyQuote(
                helperUri = Grid.AGNI.helperUri,
                agentId = agentId,
                secureSessionId = secureSessionId,
                currencyBuy = 500,
            )
            assertTrue("Expected NetworkError for quote HTTP $status", quoteResult is CurrencyQuoteResult.NetworkError)
            val quoteMessage = (quoteResult as CurrencyQuoteResult.NetworkError).message
            assertTrue("Expected redirect failure message to include status $status: $quoteMessage", quoteMessage.contains("HTTP $status"))
            assertTrue("Expected redirect failure message to mention redirect: $quoteMessage", quoteMessage.contains("redirect", ignoreCase = true))
            assertTrue("Quote error must omit Location host", !quoteMessage.contains("attacker.example", ignoreCase = true))
            assertTrue("Quote error must omit secureSessionId", !quoteMessage.contains(secureSessionId.toString(), ignoreCase = true))
            assertEquals(1, quoteHttp.requestNoRedirectCallCount)
            assertEquals(0, quoteHttp.postCallCount)
            assertEquals(listOf("POST"), quoteHttp.capturedMethods)

            val buyHttp = CapturingHttp { _, _, _, _ ->
                HttpResponse(
                    status = status,
                    body = ByteArray(0),
                    headers = mapOf("Location" to redirectLocation),
                )
            }
            val buyResult = CurrencyClient(http = buyHttp).buyCurrency(
                helperUri = Grid.AGNI.helperUri,
                agentId = agentId,
                secureSessionId = secureSessionId,
                currencyBuy = 500,
                estimatedCostCents = 210,
            )
            assertTrue("Expected NetworkError for buy HTTP $status", buyResult is CurrencyPurchaseResult.NetworkError)
            val buyMessage = (buyResult as CurrencyPurchaseResult.NetworkError).message
            assertTrue("Expected redirect failure message to include status $status: $buyMessage", buyMessage.contains("HTTP $status"))
            assertTrue("Expected redirect failure message to mention redirect: $buyMessage", buyMessage.contains("redirect", ignoreCase = true))
            assertTrue("Buy error must omit Location host", !buyMessage.contains("attacker.example", ignoreCase = true))
            assertTrue("Buy error must omit secureSessionId", !buyMessage.contains(secureSessionId.toString(), ignoreCase = true))
            assertEquals(1, buyHttp.requestNoRedirectCallCount)
            assertEquals(0, buyHttp.postCallCount)
            assertEquals(listOf("POST"), buyHttp.capturedMethods)
        }
    }

    @Test
    fun sessionBuyCurrencyTriggersMoneyBalanceRequestOnSuccess() = runBlocking {
        FakeSim().use { sim ->
            val sessionId = UUID.randomUUID()
            val secureSessionId = UUID.randomUUID()
            val http = CapturingHttp { _, _, _, _ ->
                val xml = XmlRpc.methodResponse(
                    mapOf(
                        "success" to true,
                        "currency" to mapOf(
                            "currencyBuy" to 1250,
                            "estimatedCost" to 503,
                        ),
                    ),
                )
                HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
            }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                session.connect(
                    LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = sessionId.toString(),
                        secureSessionId = secureSessionId.toString(),
                        circuitCode = 42,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "",
                        firstName = "Test",
                        lastName = "Resident",
                        regionX = 256000,
                        regionY = 256256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    ),
                )
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val initialBalanceReqCount = sim.received.count { it == Msg.MoneyBalanceRequest }

                val buyResult = session.buyCurrency(
                    helperUri = "http://127.0.0.1:9000/helpers/",
                    currencyBuy = 1250,
                    estimatedCostCents = 503,
                    allowCleartext = true,
                )
                assertTrue(buyResult is CurrencyPurchaseResult.Success)

                val _ = sim.awaitPacket(Msg.MoneyBalanceRequest)
                assertTrue(
                    "Expected MoneyBalanceRequest immediately after buyCurrency succeeds",
                    sim.received.count { it == Msg.MoneyBalanceRequest } > initialBalanceReqCount,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun networkAndPolicyFailuresPreserveStructuredReasonAndCause() = runBlocking {
        val agentId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()

        val timeoutException = SocketTimeoutException("Read timed out to currency.php")
        val timeoutResult = CurrencyClient(
            http = CapturingHttp { _, _, _, _ -> throw timeoutException },
        ).getCurrencyQuote(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
        )
        assertTrue(timeoutResult is CurrencyQuoteResult.NetworkError)
        val timeoutError = timeoutResult as CurrencyQuoteResult.NetworkError
        assertEquals(CurrencyFailureReason.TIMEOUT, timeoutError.reason)
        assertEquals(timeoutException, timeoutError.cause)

        val dnsException = UnknownHostException("Unable to resolve host secondlife.com")
        val dnsResult = CurrencyClient(
            http = CapturingHttp { _, _, _, _ -> throw dnsException },
        ).buyCurrency(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
            estimatedCostCents = 210,
        )
        assertTrue(dnsResult is CurrencyPurchaseResult.NetworkError)
        val dnsError = dnsResult as CurrencyPurchaseResult.NetworkError
        assertEquals(CurrencyFailureReason.NETWORK, dnsError.reason)
        assertEquals(dnsException, dnsError.cause)

        val policyResult = CurrencyClient(
            http = CapturingHttp { _, _, _, _ -> HttpResponse(200, ByteArray(0)) },
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        ).getCurrencyQuote(
            helperUri = "http://127.0.0.1:9000/helpers/",
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
        )
        assertTrue(policyResult is CurrencyQuoteResult.NetworkError)
        val policyError = policyResult as CurrencyQuoteResult.NetworkError
        assertEquals(CurrencyFailureReason.ENDPOINT_BLOCKED, policyError.reason)
        assertTrue(policyError.cause is EndpointBlockedException)

        val httpErrorResult = CurrencyClient(
            http = CapturingHttp { _, _, _, _ -> HttpResponse(503, ByteArray(0)) },
        ).buyCurrency(
            helperUri = Grid.AGNI.helperUri,
            agentId = agentId,
            secureSessionId = secureSessionId,
            currencyBuy = 500,
            estimatedCostCents = 210,
        )
        assertTrue(httpErrorResult is CurrencyPurchaseResult.NetworkError)
        val httpError = httpErrorResult as CurrencyPurchaseResult.NetworkError
        assertEquals(CurrencyFailureReason.HTTP_ERROR, httpError.reason)

        val scope = liveIoTestScope()
        val disconnectedSession = createTestViewerSession(
            http = CapturingHttp { _, _, _, _ -> HttpResponse(200, ByteArray(0)) },
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val disconnectedQuote = disconnectedSession.getCurrencyQuote(
                helperUri = Grid.AGNI.helperUri,
                currencyBuy = 500,
            )
            assertTrue(disconnectedQuote is CurrencyQuoteResult.NetworkError)
            assertEquals(
                CurrencyFailureReason.DISCONNECTED,
                (disconnectedQuote as CurrencyQuoteResult.NetworkError).reason,
            )

            val disconnectedBuy = disconnectedSession.buyCurrency(
                helperUri = Grid.AGNI.helperUri,
                currencyBuy = 500,
                estimatedCostCents = 210,
            )
            assertTrue(disconnectedBuy is CurrencyPurchaseResult.NetworkError)
            assertEquals(
                CurrencyFailureReason.DISCONNECTED,
                (disconnectedBuy as CurrencyPurchaseResult.NetworkError).reason,
            )
        } finally {
            scope.cancel()
        }
    }
}
