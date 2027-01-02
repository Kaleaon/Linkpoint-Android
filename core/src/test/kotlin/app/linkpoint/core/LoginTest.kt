package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.AccountKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginFailureReason
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.util.UUID

class FakeHttp(
    private val reply: suspend (String, String) -> HttpResponse,
) : Http {
    val requests = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    val requestSignal = TestSignal()

    override suspend fun get(
        url: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        requests +=
            url to ""
        requestSignal.signal()
        return reply(url, "")
    }

    override suspend fun post(
        url: String,
        body: ByteArray,
        contentType: String,
        headers: Map<String, String>,
        timeoutMs: Int,
        maxResponseBytes: Int,
    ): HttpResponse {
        val text = body.toString(Charsets.UTF_8)
        requests += url to text
        requestSignal.signal()
        return reply(url, text)
    }
}

class LoginTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val req = LoginRequest(Grid.AGNI, "Test Resident", "secret", deviceId = "dev-1")

    private fun ok(xml: String) = HttpResponse(200, xml.toByteArray())

    @Test fun passwordIsHashedFromFirst16Chars() {
        assertEquals(LoginClient.hashPassword("0123456789abcdef"), LoginClient.hashPassword("0123456789abcdefEXTRA"))
        assertTrue(LoginClient.hashPassword("x").startsWith("$1$"))
        assertEquals(3 + 32, LoginClient.hashPassword("x").length)
    }

    @Test fun namesAreParsed() {
        assertEquals("Test" to "Resident", LoginClient.parseName("Test"))
        assertEquals("first" to "last", LoginClient.parseName("first.last"))
        assertEquals("A" to "B C", LoginClient.parseName("A B C"))
        assertThrows(IllegalArgumentException::class.java) { LoginClient.parseName("a<b c") }
    }

    @Test fun onDeviceGridReplacesLegacyMockPreset() {
        assertTrue(Grid.LOCAL in Grid.ALL)
        assertFalse(Grid.ALL.any { it.key == Grid.LEGACY_MOCK_KEY })
        assertEquals(Grid.LOCAL, Grid.byKey(Grid.LEGACY_MOCK_KEY))
        assertEquals("http://127.0.0.1:19000/login", Grid.LOCAL.loginUrl)
    }

    @Test fun onlineAndOfflinePresetsAreSeparated() {
        assertTrue(Grid.ONLINE_PRESETS.all { it.kind == app.linkpoint.core.login.DestinationKind.LINDEN_GRID })
        assertFalse(Grid.MY_WORLD in Grid.ONLINE_PRESETS)
        assertEquals(listOf(Grid.MY_WORLD), Grid.OFFLINE_PRESETS)
        assertEquals(Grid.ALL, Grid.ONLINE_PRESETS + Grid.OFFLINE_PRESETS)
    }

    @Test fun startLocationIsValidated() {
        assertEquals("home", LoginClient.normalizeStart("first"))
        assertEquals("last", LoginClient.normalizeStart("garbage"))
        assertEquals("uri:Ahern&128&128&30", LoginClient.normalizeStart("uri:Ahern"))
        assertThrows(IllegalArgumentException::class.java) { LoginClient.normalizeStart("uri:Bad&1&2") }
        assertThrows(IllegalArgumentException::class.java) { LoginClient.normalizeStart("uri:<x>") }
    }

    @Test fun requestCarriesIdentityAndNoRawDeviceId() {
        val xml = XmlRpc.methodCall("login_to_simulator", LoginClient.buildParams(req.copy(tosAccepted = true)))
        assertTrue(xml.contains("<name>channel</name><value><string>Linkpoint Viewer</string>"))
        assertTrue(xml.contains("<name>agree_to_tos</name><value><boolean>1</boolean>"))
        assertFalse(xml.contains("dev-1"))
        assertFalse(xml.contains("secret"))
    }

    @Test fun tosIsNotAssertedWithoutExplicitAcceptance() {
        // TPV compliance: agree_to_tos / read_critical come only from the user's actual
        // in-app acceptance and reading, never from a hardcoded default.
        val p = LoginClient.buildParams(req)
        assertEquals(false, p["agree_to_tos"])
        assertEquals(false, p["read_critical"])
        val accepted = LoginClient.buildParams(req.copy(tosAccepted = true, criticalRead = true))
        assertEquals(true, accepted["agree_to_tos"])
        assertEquals(true, accepted["read_critical"])
    }

    @Test fun loginVersionReflectsTheBuildVersion() {
        // The grid must see the shell's actual stamped build version, not the fallback constant.
        assertEquals(ViewerIdentity.VERSION, LoginClient.buildParams(req)["version"])
        val p = LoginClient.buildParams(req.copy(viewerVersion = "2.0.0.68"))
        assertEquals("2.0.0.68", p["version"])
        assertEquals(LoginClient.md5Hex("Linkpoint Viewer 2.0.0.68"), p["viewer_digest"])
        assertEquals(ViewerIdentity.VERSION, LoginClient.buildParams(req.copy(viewerVersion = "  "))["version"])
    }

    @Test fun mfaFieldsFollowSecondLifeProtocol() {
        // Second Life's login_to_simulator expects both token and mfa_hash keys as empty strings
        // when unused so the login server recognizes an MFA-capable viewer.
        val baseline = LoginClient.buildParams(req)
        assertEquals("", baseline["token"])
        assertEquals("", baseline["mfa_hash"])

        // When a fresh TOTP code is entered, spaces/dashes are stripped and any stale mfa_hash is
        // suppressed so it cannot override or poison the newly entered authenticator code.
        val withFreshToken = LoginClient.buildParams(req.copy(mfaToken = "123-456 ", mfaHash = "stale-hash"))
        assertEquals("123456", withFreshToken["token"])
        assertEquals("", withFreshToken["mfa_hash"])

        // When no fresh code is supplied, the stored trusted-device mfa_hash is sent with empty token.
        val withStoredHash = LoginClient.buildParams(req.copy(mfaToken = "   ", mfaHash = "trusted-hash-xyz"))
        assertEquals("", withStoredHash["token"])
        assertEquals("trusted-hash-xyz", withStoredHash["mfa_hash"])

        // Sanitizer strips whitespace/hyphens (including Unicode NBSP/thin spaces/dashes) and caps length.
        assertEquals("654321", LoginClient.sanitizeMfaToken(" 654 - 321\n"))
        assertEquals("654321", LoginClient.sanitizeMfaToken("654\u00A0321"))
        assertEquals("654321", LoginClient.sanitizeMfaToken("654\u202F\u2013321"))
        assertEquals(32, LoginClient.sanitizeMfaToken("a".repeat(50)).length)
    }

    @Test fun mfaChallengeThenTotpRetryAndTrustedHashFlow() = runBlocking {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val secureSession = UUID.randomUUID()
        val validTotp = "482910"
        val issuedHash = "trusted-device-hash-2026"
        val expiredHash = "expired-device-hash-old"

        fun successXml(mfaHash: String = issuedHash) = ok(
            """<?xml version="1.0"?><methodResponse><params><param><value><struct>
            <member><name>login</name><value><string>true</string></value></member>
            <member><name>agent_id</name><value><string>$agent</string></value></member>
            <member><name>session_id</name><value><string>$session</string></value></member>
            <member><name>secure_session_id</name><value><string>$secureSession</string></value></member>
            <member><name>circuit_code</name><value><i4>4242</i4></value></member>
            <member><name>sim_ip</name><value><string>216.82.1.2</string></value></member>
            <member><name>sim_port</name><value><i4>13001</i4></value></member>
            <member><name>seed_capability</name><value><string>https://sim.agni/seed</string></value></member>
            <member><name>first_name</name><value><string>Test</string></value></member>
            <member><name>last_name</name><value><string>Resident</string></value></member>
            <member><name>region_x</name><value><i4>256000</i4></value></member>
            <member><name>region_y</name><value><i4>256256</i4></value></member>
            <member><name>mfa_hash</name><value><string> $mfaHash </string></value></member>
          </struct></value></param></params></methodResponse>""",
        )

        val seenParams = mutableListOf<Map<String, Any?>>()
        val http =
            FakeHttp { _, body ->
                val call = XmlRpc.parseMethodCall(body)
                assertEquals("login_to_simulator", call.method)
                @Suppress("UNCHECKED_CAST")
                val params = call.parameters.single() as Map<String, Any?>
                seenParams += params
                val hasTokenKey = params.containsKey("token")
                val hasHashKey = params.containsKey("mfa_hash")
                val token = params["token"]?.toString().orEmpty()
                val hash = params["mfa_hash"]?.toString().orEmpty()
                when {
                    !hasTokenKey || !hasHashKey -> {
                        failure("mfa_challenge", "MFA fields missing")
                    }

                    token == validTotp && hash.isEmpty() -> {
                        successXml(issuedHash)
                    }

                    token.isEmpty() && hash == issuedHash -> {
                        successXml(issuedHash)
                    }

                    token.isNotEmpty() -> {
                        failure("mfa_failure", "Invalid authenticator code")
                    }

                    else -> {
                        failure("mfa_challenge", "Please enter your 6-digit authenticator code.")
                    }
                }
            }

        // Step 1: Initial login without token or mfa_hash -> server returns mfa_challenge.
        val baseReq = req.copy(start = "uri:Ahern&128&128&30", tosAccepted = true)
        val challenge = runCatching { LoginClient.login(http, baseReq) }.exceptionOrNull() as LoginFailure
        assertTrue(challenge.mfaRequired)
        assertEquals("mfa_required", challenge.code)
        assertEquals("", seenParams[0]["token"])
        assertEquals("", seenParams[0]["mfa_hash"])

        // Step 2: Retry with formatted 6-digit TOTP (and even a stale mfaHash on the request) -> succeeds on first try.
        val retryResult = LoginClient.login(http, baseReq.copy(mfaToken = "482\u00A0- 910", mfaHash = expiredHash))
        assertEquals(agent.toString(), retryResult.agentId)
        assertEquals(issuedHash, retryResult.mfaHash)
        assertEquals(validTotp, seenParams[1]["token"])
        assertEquals("", seenParams[1]["mfa_hash"])
        assertEquals("Test", seenParams[1]["first"])
        assertEquals("Resident", seenParams[1]["last"])
        assertEquals("uri:Ahern&128&128&30", seenParams[1]["start"])
        assertEquals(LoginClient.hashPassword("secret"), seenParams[1]["passwd"])

        // Step 3: Subsequent login using persisted mfa_hash succeeds without prompting for a new token.
        val trustedResult = LoginClient.login(http, baseReq.copy(mfaToken = "", mfaHash = retryResult.mfaHash!!))
        assertEquals(agent.toString(), trustedResult.agentId)
        assertEquals("", seenParams[2]["token"])
        assertEquals(issuedHash, seenParams[2]["mfa_hash"])

        // Step 4: Expired mfa_hash triggers mfa_challenge again, then fresh TOTP retry succeeds.
        val expiredChallenge =
            runCatching {
                LoginClient.login(http, baseReq.copy(mfaToken = "", mfaHash = expiredHash))
            }.exceptionOrNull() as LoginFailure
        assertTrue(expiredChallenge.mfaRequired)
        assertEquals("mfa_required", expiredChallenge.code)
        val recovered = LoginClient.login(http, baseReq.copy(mfaToken = validTotp, mfaHash = ""))
        assertEquals(agent.toString(), recovered.agentId)
        assertEquals(validTotp, seenParams[4]["token"])
        assertEquals("", seenParams[4]["mfa_hash"])
    }

    @Test fun mfaTokenPreservedAcrossIndeterminateRedirect() = runBlocking {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        var attempts = 0
        val http =
            FakeHttp { url, body ->
                attempts++
                val call = XmlRpc.parseMethodCall(body)

                @Suppress("UNCHECKED_CAST")
                val params = call.parameters.single() as Map<String, Any?>
                assertEquals("135790", params["token"])
                assertEquals("", params["mfa_hash"])
                if (attempts == 1) {
                    ok(
                        """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>indeterminate</string></value></member>
                    <member><name>next_url</name><value><string>https://login2.agni.lindenlab.com/cgi-bin/login.cgi</string></value></member>
                    <member><name>next_options</name><value><array><data><value><string>inventory-root</string></value></data></array></value></member>
                </struct></value></param></params></methodResponse>""",
                    )
                } else {
                    assertEquals("https://login2.agni.lindenlab.com/cgi-bin/login.cgi", url)
                    ok(
                        """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>true</string></value></member>
                    <member><name>agent_id</name><value><string>$agent</string></value></member>
                    <member><name>session_id</name><value><string>$session</string></value></member>
                    <member><name>secure_session_id</name><value><string>${UUID.randomUUID()}</string></value></member>
                    <member><name>circuit_code</name><value><i4>7</i4></value></member>
                    <member><name>sim_ip</name><value><string>1.2.3.4</string></value></member>
                    <member><name>sim_port</name><value><i4>13000</i4></value></member>
                    <member><name>seed_capability</name><value><string>https://sim/seed</string></value></member>
                    <member><name>first_name</name><value><string>Test</string></value></member>
                    <member><name>last_name</name><value><string>Resident</string></value></member>
                    <member><name>region_x</name><value><i4>256000</i4></value></member>
                    <member><name>region_y</name><value><i4>256256</i4></value></member>
                    <member><name>mfa_hash</name><value><string>redirect-hash</string></value></member>
                </struct></value></param></params></methodResponse>""",
                    )
                }
            }
        val result = LoginClient.login(http, req.copy(mfaToken = "135 790", mfaHash = "old"))
        assertEquals(2, attempts)
        assertEquals("redirect-hash", result.mfaHash)
    }

    @Test fun mfaErrorCodeFallbackReportsMfaFailed() {
        val failure =
            LoginClient.describeFailure(
                mapOf("login" to "false", "reason" to "", "error_code" to "MFA_FAILURE", "message" to "Bad code"),
            )
        assertTrue(failure.mfaRequired)
        assertEquals("mfa_failed", failure.code)
        assertTrue(failure.message.contains("Bad code"))
    }

    @Test fun successfulLoginParses() = runBlocking {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val buddy = UUID.randomUUID()
        val http =
            FakeHttp { _, _ ->
                ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
            <member><name>login</name><value><string>true</string></value></member>
            <member><name>agent_id</name><value><string>$agent</string></value></member>
            <member><name>session_id</name><value><string>$session</string></value></member>
            <member><name>secure_session_id</name><value><string>${UUID.randomUUID()}</string></value></member>
            <member><name>circuit_code</name><value><i4>12345</i4></value></member>
            <member><name>sim_ip</name><value><string>1.2.3.4</string></value></member>
            <member><name>sim_port</name><value><i4>13000</i4></value></member>
            <member><name>seed_capability</name><value><string>https://sim/seed</string></value></member>
            <member><name>first_name</name><value><string>"Test"</string></value></member>
            <member><name>last_name</name><value><string>Resident</string></value></member>
            <member><name>region_x</name><value><i4>256000</i4></value></member>
            <member><name>region_y</name><value><i4>256256</i4></value></member>
            <member><name>buddy-list</name><value><array><data><value><struct>
              <member><name>buddy_id</name><value><string>$buddy</string></value></member>
              <member><name>buddy_rights_given</name><value><i4>1</i4></value></member>
              <member><name>buddy_rights_has</name><value><i4>3</i4></value></member>
            </struct></value></data></array></value></member>
            <member><name>mfa_hash</name><value><string>abc</string></value></member>
          </struct></value></param></params></methodResponse>""",
                )
            }
        val r = LoginClient.login(http, req)
        assertEquals(agent.toString(), r.agentId)
        assertEquals(12345, r.circuitCode)
        assertEquals(13000, r.simPort)
        assertEquals("Test Resident", r.fullName)
        assertEquals(1, r.buddies.size)
        assertEquals(3, r.buddies[0].rightsHas)
        assertEquals("abc", r.mfaHash)
        assertEquals("https://login.agni.lindenlab.com/cgi-bin/login.cgi", http.requests[0].first)
    }

    private fun failure(
        reason: String,
        message: String,
    ) = ok(
        """<?xml version="1.0"?><methodResponse><params><param><value><struct>
        <member><name>login</name><value><string>false</string></value></member>
        <member><name>reason</name><value><string>$reason</string></value></member>
        <member><name>message</name><value><string>$message</string></value></member></struct></value></param></params></methodResponse>""",
    )

    @Test fun mfaChallengeIsReported() = runBlocking {
        val e =
            runCatching {
                LoginClient.login(
                    FakeHttp {
                            _,
                            _,
                        ->
                        failure("mfa_challenge", "code please")
                    },
                    req,
                )
            }.exceptionOrNull() as LoginFailure
        assertTrue(e.mfaRequired)
        assertEquals("mfa_required", e.code)
        assertEquals("code please", e.gridMessage)
    }

    @Test fun mfaFailureReportsRejectedCodeAndPreservesGridMessage() = runBlocking {
        val e =
            runCatching {
                LoginClient.login(
                    FakeHttp {
                            _,
                            _,
                        ->
                        failure("MFA_FAILURE", "Invalid token")
                    },
                    req,
                )
            }.exceptionOrNull() as LoginFailure
        assertTrue(e.mfaRequired)
        assertEquals("mfa_failed", e.code)
        assertEquals("Invalid token", e.gridMessage)
        assertTrue(e.message.contains("Invalid token"))
    }

    @Test fun badPasswordIsReported() = runBlocking {
        val e =
            runCatching {
                LoginClient.login(
                    FakeHttp {
                            _,
                            _,
                        ->
                        failure("key", "x")
                    },
                    req,
                )
            }.exceptionOrNull() as LoginFailure
        assertEquals("bad_credentials", e.code)
        assertFalse(e.mfaRequired)
    }

    @Test fun httpErrorIsNotALoginFailure() = runBlocking {
        val e =
            runCatching {
                LoginClient.login(
                    FakeHttp {
                            _,
                            _,
                        ->
                        HttpResponse(503, ByteArray(0))
                    },
                    req,
                )
            }.exceptionOrNull()
        assertTrue(e is java.io.IOException)
    }

    @Test fun faultBecomesFailure() = runBlocking {
        val xml =
            ok(
                """<methodResponse><fault><value><struct><member><name>faultCode</name><value><int>4</int></value></member><member><name>faultString</name><value><string>boom</string></value></member></struct></value></fault></methodResponse>""",
            )
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> xml }, req) }.exceptionOrNull() as LoginFailure
        assertTrue(e.message.contains("boom"))
    }

    @Test fun llsdRoundTrip() {
        val id = UUID.randomUUID()
        val v = mapOf("a" to 1, "b" to listOf("x&y", 2.5, true, null, id), "c" to byteArrayOf(1, 2, 3))
        val back = Llsd.parseXml(Llsd.toXml(v)).asLlsdMap()!!
        assertEquals(1, back["a"])
        val list = back["b"].asLlsdList()!!
        assertEquals("x&y", list[0])
        assertEquals(2.5, list[1])
        assertEquals(true, list[2])
        assertNull(list[3])
        assertEquals(id, list[4])
        assertArrayEquals(byteArrayOf(1, 2, 3), back["c"] as ByteArray)
    }

    @Test fun llsdRejectsDoctype() {
        val doctypeXml = """<!DOCTYPE llsd [<!ENTITY x "y">]><llsd><string>&x;</string></llsd>"""
        assertThrows(Exception::class.java) { Llsd.parseXml(doctypeXml) }
        assertThrows(Exception::class.java) { Llsd.parseXml(doctypeXml.toByteArray(Charsets.UTF_8)) }
    }

    @Test fun llsdParsesNestedContainersEntitiesAndLeafTypes() {
        val validUuid = UUID.fromString("12345678-1234-5678-9abc-def012345678")
        val longChunked = "a&b<c>".repeat(4000)
        val escapedLong = longChunked.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val xml =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <llsd>
              <map>
                <key>z_first</key><string>  keep &amp; &lt;spaces&gt;  </string>
                <key>  padded key  </key><uri> https://example.org/a?x=1&amp;y=2 </uri>
                <key>a_types</key>
                <array>
                  <undef />
                  <boolean>true</boolean>
                  <boolean>1</boolean>
                  <boolean>0</boolean>
                  <boolean />
                  <integer>42</integer>
                  <integer />
                  <real>3.25</real>
                  <real />
                  <uuid>$validUuid</uuid>
                  <uuid />
                  <date>2026-04-01T12:34:56Z</date>
                  <binary encoding="base64">AQID
                  BAU=</binary>
                  <map>
                    <key>long</key><string>$escapedLong</string>
                    <key>empty_arr</key><array />
                    <key>empty_map</key><map />
                  </map>
                </array>
              </map>
            </llsd>
            """.trimIndent()

        for (parsed in listOf(Llsd.parseXml(xml), Llsd.parseXml(xml.toByteArray(Charsets.UTF_8)))) {
            val map = parsed.asLlsdMap()!!
            assertEquals(listOf("z_first", "  padded key  ", "a_types"), map.keys.toList())
            assertEquals("  keep & <spaces>  ", map["z_first"])
            assertEquals(" https://example.org/a?x=1&y=2 ", map["  padded key  "])
            val arr = map["a_types"].asLlsdList()!!
            assertNull(arr[0])
            assertEquals(true, arr[1])
            assertEquals(true, arr[2])
            assertEquals(false, arr[3])
            assertEquals(false, arr[4])
            assertEquals(42, arr[5])
            assertEquals(0, arr[6])
            assertEquals(3.25, arr[7])
            assertEquals(0.0, arr[8])
            assertEquals(validUuid, arr[9])
            assertEquals(Llsd.NIL_UUID, arr[10])
            assertEquals(LlsdDate("2026-04-01T12:34:56Z"), arr[11])
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), arr[12] as ByteArray)
            val nested = arr[13].asLlsdMap()!!
            assertEquals(longChunked, nested["long"])
            assertEquals(emptyList<Any?>(), nested["empty_arr"])
            assertEquals(emptyMap<String, Any?>(), nested["empty_map"])
        }

        assertNull(Llsd.parseXml("<llsd/>"))
        assertNull(Llsd.parseXml("<llsd></llsd>"))
    }

    @Test fun llsdRejectsMalformedAndInvalidDocuments() {
        assertThrows(Exception::class.java) { Llsd.parseXml("<llsd><string>unclosed") }
        assertThrows(IllegalArgumentException::class.java) { Llsd.parseXml("<notllsd><string>x</string></notllsd>") }
        assertThrows(IllegalArgumentException::class.java) { Llsd.parseXml("<llsd><bogus>x</bogus></llsd>") }
        assertThrows(IllegalArgumentException::class.java) {
            Llsd.parseXml("<llsd><map><string>missing-key</string></map></llsd>")
        }
    }

    @Test fun xmlRpcParsesNestedContainersUntypedValuesAndTypes() {
        val longChunked = "x&y<z>".repeat(4000)
        val escapedLong = longChunked.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val responseXml =
            """
            <?xml version="1.0"?>
            <methodResponse>
              <params>
                <param>
                  <value>
                    <struct>
                      <member><name>z_bare</name><value>bare &amp; text</value></member>
                      <member><name>  padded name  </name><value>  spaced  </value></member>
                      <member><name>empty_bare</name><value/></member>
                      <member><name>str</name><value><string>  hi &lt;world&gt;  </string></value></member>
                      <member><name>long</name><value><string>$escapedLong</string></value></member>
                      <member><name>i4</name><value><i4>-7</i4></value></member>
                      <member><name>i8</name><value><i8>3000000000</i8></value></member>
                      <member><name>flag_t</name><value><boolean>true</boolean></value></member>
                      <member><name>flag_f</name><value><boolean>0</boolean></value></member>
                      <member><name>dbl</name><value><double>1.5</double></value></member>
                      <member><name>bin</name><value><base64>AQID</base64></value></member>
                      <member><name>dt</name><value><dateTime.iso8601>20260401T12:00:00</dateTime.iso8601></value></member>
                      <member><name>nil</name><value><nil/></value></member>
                      <member><value><int>99</int></value><name>reordered</name></member>
                      <member>
                        <name>nested</name>
                        <value>
                          <array>
                            <data>
                              <value>item0</value>
                              <value><struct><member><name>inner</name><value><array><data/></array></value></member></struct></value>
                              <value><struct/></value>
                            </data>
                          </array>
                        </value>
                      </member>
                    </struct>
                  </value>
                </param>
              </params>
            </methodResponse>
            """.trimIndent()

        @Suppress("UNCHECKED_CAST")
        val map = XmlRpc.parseResponse(responseXml) as Map<String, Any?>
        assertEquals(
            listOf(
                "z_bare",
                "  padded name  ",
                "empty_bare",
                "str",
                "long",
                "i4",
                "i8",
                "flag_t",
                "flag_f",
                "dbl",
                "bin",
                "dt",
                "nil",
                "reordered",
                "nested",
            ),
            map.keys.toList(),
        )
        assertEquals("bare & text", map["z_bare"])
        assertEquals("  spaced  ", map["  padded name  "])
        assertEquals("", map["empty_bare"])
        assertEquals("  hi <world>  ", map["str"])
        assertEquals(longChunked, map["long"])
        assertEquals(-7, map["i4"])
        assertEquals(3_000_000_000L, map["i8"])
        assertEquals(true, map["flag_t"])
        assertEquals(false, map["flag_f"])
        assertEquals(1.5, map["dbl"])
        assertArrayEquals(byteArrayOf(1, 2, 3), map["bin"] as ByteArray)
        assertEquals("20260401T12:00:00", map["dt"])
        assertNull(map["nil"])
        assertEquals(99, map["reordered"])
        val nested = map["nested"] as List<*>
        assertEquals("item0", nested[0])
        assertEquals(mapOf("inner" to emptyList<Any?>()), nested[1])
        assertEquals(emptyMap<String, Any?>(), nested[2])

        val callXml =
            """
            <?xml version="1.0"?>
            <methodCall>
              <methodName>multi_param</methodName>
              <params>
                <param><value>bare-arg</value></param>
                <param><value><struct><member><name>k</name><value><int>5</int></value></member></struct></value></param>
              </params>
            </methodCall>
            """.trimIndent()
        val call = XmlRpc.parseMethodCall(callXml)
        assertEquals("multi_param", call.method)
        assertEquals(listOf("bare-arg", mapOf("k" to 5)), call.parameters)
    }

    @Test fun xmlRpcThrowsFaultAndRejectsMalformedOrUnsafeXml() {
        val faultXml = """<methodResponse><fault><value><struct>
            <member><name>faultCode</name><value><i4>42</i4></value></member>
            <member><name>faultString</name><value><string>denied &amp; rejected</string></value></member>
        </struct></value></fault></methodResponse>"""
        val fault = assertThrows(XmlRpc.Fault::class.java) { XmlRpc.parseResponse(faultXml) }
        assertEquals(42, fault.code)
        assertEquals("denied & rejected", fault.text)

        val doctypeResponse =
            """<!DOCTYPE methodResponse [<!ENTITY x "y">]>""" +
                """<methodResponse><params><param><value><string>&x;</string></value></param></params></methodResponse>"""
        assertThrows(IllegalArgumentException::class.java) { XmlRpc.parseResponse(doctypeResponse) }

        val doctypeCall =
            """<!DOCTYPE methodCall [<!ENTITY x "y">]>""" +
                """<methodCall><methodName>&x;</methodName></methodCall>"""
        assertThrows(IllegalArgumentException::class.java) { XmlRpc.parseMethodCall(doctypeCall) }

        assertThrows(IllegalArgumentException::class.java) {
            XmlRpc.parseResponse("<methodResponse><params><param><value><string>unclosed")
        }
        assertThrows(IllegalArgumentException::class.java) { XmlRpc.parseMethodCall("<methodCall><methodName>broken") }
        assertThrows(IllegalArgumentException::class.java) { XmlRpc.parseResponse("<wrongRoot/>") }
        assertThrows(IllegalArgumentException::class.java) { XmlRpc.parseMethodCall("<wrongRoot/>") }
        assertThrows(IllegalArgumentException::class.java) {
            XmlRpc.parseResponse(
                "<methodResponse><params><param><value><unknown>1</unknown></value></param></params></methodResponse>",
            )
        }
    }

    @Test fun gridInfoXmlParsesAndResolvesCustomGrid() = runBlocking {
        val gridXml =
            """
                <?xml version="1.0" encoding="utf-8"?>
                <gridinfo>
                    <gridnick>craftworld</gridnick>
                    <gridname>Craft World &amp; Sandbox</gridname>
                    <login>https://login.craft-example.org:8002</login>
                    <welcome>https://craft-example.org/welcome</welcome>
                    <destination>https://craft-example.org/destinations</destination>
                </gridinfo>
            """.trimIndent()
        val parsed = LoginClient.parseGridInfoXml(gridXml)
        assertNotNull(parsed)
        assertEquals("craftworld", parsed!!.gridNick)
        assertEquals("Craft World & Sandbox", parsed.gridName)
        assertEquals("https://login.craft-example.org:8002/", parsed.loginUrl)
        assertEquals("https://craft-example.org/welcome", parsed.splashUrl)
        assertEquals("https://craft-example.org/destinations", parsed.destinationsUrl)

        val http =
            FakeHttp { url, _ ->
                if (url == "https://craft-example.org:8002/get_grid_info") {
                    ok(gridXml)
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
        val resolved = LoginClient.resolveCustomGrid(http, "craft-example.org:8002")
        assertTrue(resolved.isCustom)
        assertTrue(resolved.key.startsWith("custom-craftworld-"))
        assertEquals("Craft World & Sandbox", resolved.label)
        assertEquals("https://login.craft-example.org:8002/", resolved.loginUrl)
        assertEquals("https://craft-example.org/welcome", resolved.splashUrl)
        assertEquals("https://craft-example.org/destinations", resolved.destinationsUrl)
        assertEquals("https://craft-example.org:8002/get_grid_info", resolved.gridInfoUrl)

        // Nickname-only XML uses gridnick when gridname is absent, and rejects DOCTYPE/HTML payloads.
        val nickOnly =
            LoginClient.parseGridInfoXml(
                "<gridinfo><gridnick>metropolis</gridnick><login>http://metro.example:8002/</login></gridinfo>",
            )
        assertEquals("metropolis", nickOnly?.gridNick)
        assertNull(
            LoginClient.parseGridInfoXml(
                "<!DOCTYPE gridinfo [<!ENTITY x 'y'>]><gridinfo><gridname>&x;</gridname></gridinfo>",
            ),
        )
        assertNull(LoginClient.parseGridInfoXml("<html><body>Not a grid info endpoint</body></html>"))
    }

    @Test fun customGridFallsBackToEnteredLoginUriOn404() = runBlocking {
        val http = FakeHttp { _, _ -> HttpResponse(404, "Not Found".toByteArray()) }

        val directScript = LoginClient.resolveCustomGrid(http, "http://10.0.2.2:9000/login")
        assertEquals("http://10.0.2.2:9000/get_grid_info", http.requests[0].first)
        assertEquals("http://10.0.2.2:9000/login", directScript.loginUrl)
        assertEquals("10.0.2.2:9000", directScript.label)
        assertEquals("", directScript.gridInfoUrl)

        val customLabeled = LoginClient.resolveCustomGrid(http, "https://sim.example.org:8002", "My Standalone")
        assertEquals("https://sim.example.org:8002/", customLabeled.loginUrl)
        assertEquals("My Standalone", customLabeled.label)

        // Pasting a /get_grid_info URL directly strips the suffix when falling back to loginUrl.
        val fromGridInfoUrl = LoginClient.resolveCustomGrid(http, "https://hg.example.org:8002/get_grid_info")
        assertEquals("https://hg.example.org:8002/", fromGridInfoUrl.loginUrl)
    }

    @Test fun customGridEnforcesStrictHttpsOrLoopbackBeforeProbing() = runBlocking {
        val http = FakeHttp { _, _ -> error("HTTP probe must not run for non-loopback cleartext HTTP") }
        for (cleartextRemote in listOf(
            "http://grid.example.org:8002/",
            "http://192.168.1.42:9000/login",
            "http://10.0.0.15:8002/",
            "http://172.16.0.10:8002/get_grid_info",
        )) {
            val err = assertThrows("Expected rejection for $cleartextRemote", IllegalArgumentException::class.java) {
                runBlocking { LoginClient.resolveCustomGrid(http, cleartextRemote) }
            }
            val msg = err.message.orEmpty()
            assertTrue("Expected HTTPS guidance in error for $cleartextRemote, got: $msg", msg.contains("HTTPS", ignoreCase = true))
            assertTrue("Expected loopback tunnel guidance in error for $cleartextRemote, got: $msg", msg.contains("loopback", ignoreCase = true))
        }
        assertTrue("Expected zero HTTP requests for rejected cleartext URLs", http.requests.isEmpty())

        // Loopback hosts remain allowed over cleartext HTTP for local development and tunneled sessions.
        val loopbackHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        for (loopbackUrl in listOf(
            "http://localhost:9000/login",
            "http://127.0.0.1:9000/login",
            "http://[::1]:9000/login",
            "http://10.0.2.2:9000/login",
        )) {
            val resolved = LoginClient.resolveCustomGrid(loopbackHttp, loopbackUrl)
            assertEquals(loopbackUrl, resolved.loginUrl)
        }
        assertEquals(4, loopbackHttp.requests.size)

        // Bare remote hostname defaults to HTTPS and probes /get_grid_info over HTTPS.
        val bareHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val bareResolved = LoginClient.resolveCustomGrid(bareHttp, "grid.example.com")
        assertEquals("https://grid.example.com/", bareResolved.loginUrl)
        assertEquals("https://grid.example.com/get_grid_info", bareHttp.requests.single().first)
    }

    @Test fun parseGridInfoRejectsNonLoopbackCleartextLinksAndAllowsHttpsOrLoopback() {
        val mixedXml =
            """
                <gridinfo>
                    <gridnick>mixed</gridnick>
                    <gridname>Mixed Links Grid</gridname>
                    <login>https://mixed.example.org:8002/</login>
                    <welcome>http://mixed.example.org/welcome</welcome>
                    <destination>http://192.168.1.50/destinations</destination>
                    <economy>http://mixed.example.org/economy</economy>
                    <register>http://mixed.example.org/register</register>
                    <password>http://mixed.example.org/password</password>
                    <help>http://mixed.example.org/help</help>
                </gridinfo>
            """.trimIndent()
        val parsed = LoginClient.parseGridInfoXml(mixedXml)
        assertNotNull(parsed)
        assertEquals("", parsed!!.splashUrl)
        assertEquals("", parsed.destinationsUrl)
        assertEquals("", parsed.registerUrl)
        assertEquals("", parsed.passwordUrl)
        assertEquals("", parsed.helpUrl)

        val liveInfo = GridInfoClient.parseOpenSimGridInfo(mixedXml, "Mixed")
        assertEquals("", liveInfo.welcomeUrl)
        assertEquals("", liveInfo.economyUrl)
        assertEquals("", liveInfo.registerUrl)
        assertEquals("", liveInfo.passwordUrl)
        assertEquals("", liveInfo.helpUrl)

        val loopbackXml =
            """
                <gridinfo>
                    <gridnick>localdev</gridnick>
                    <welcome>http://127.0.0.1:9000/welcome</welcome>
                    <destination>http://localhost:9000/destinations</destination>
                    <register>http://10.0.2.2:9000/register</register>
                    <password>http://[::1]:9000/password</password>
                    <help>https://help.example.org/support</help>
                </gridinfo>
            """.trimIndent()
        val loopbackParsed = LoginClient.parseGridInfoXml(loopbackXml)
        assertNotNull(loopbackParsed)
        assertEquals("http://127.0.0.1:9000/welcome", loopbackParsed!!.splashUrl)
        assertEquals("http://localhost:9000/destinations", loopbackParsed.destinationsUrl)
        assertEquals("http://10.0.2.2:9000/register", loopbackParsed.registerUrl)
        assertEquals("http://[::1]:9000/password", loopbackParsed.passwordUrl)
        assertEquals("https://help.example.org/support", loopbackParsed.helpUrl)
    }

    @Test fun customGridRejectsInvalidSchemesAndMalformedUris() = runBlocking {
        val http = FakeHttp { _, _ -> error("HTTP should not be called for invalid URIs") }
        for (bad in listOf(
            "",
            "   ",
            "ftp://grid.example.org:8002/",
            "secondlife://Ahern/128/128/30",
            "file:///etc/passwd",
            "javascript:alert(1)",
            "http://user:pass@grid.example.org:8002/",
            "http://grid.example.org:99999/",
        )) {
            assertThrows("Expected rejection for '$bad'", IllegalArgumentException::class.java) {
                runBlocking { LoginClient.resolveCustomGrid(http, bad) }
            }
        }
        assertTrue(http.requests.isEmpty())
    }

    @Test fun customGridByKeyLookupPersistenceAndMfaScoping() {
        val gridA =
            Grid(
                key = LoginClient.customGridKey("http://alpha.example.org:8002/", "hippogrid"),
                label = "Alpha Grid",
                loginUrl = "http://alpha.example.org:8002/",
            )
        val gridB =
            Grid(
                key = LoginClient.customGridKey("http://beta.example.org:8002/", "hippogrid"),
                label = "Beta Grid",
                loginUrl = "http://beta.example.org:8002/",
            )
        // Two OpenSim grids sharing default gridnick "hippogrid" still receive distinct keys.
        assertNotEquals(gridA.key, gridB.key)

        val saved = listOf(gridA, gridB)
        assertEquals(gridA, Grid.byKey(gridA.key, saved))
        assertEquals(gridB, Grid.byKey(gridB.key, saved))
        assertEquals(Grid.OSGRID, Grid.byKey("osgrid", saved))
        // Deleting a selected custom grid causes byKey to fall back to Agni.
        assertEquals(Grid.AGNI, Grid.byKey(gridA.key, listOf(gridB)))
        // Built-in presets cannot be shadowed by a colliding custom entry.
        val shadowAttempt = Grid(key = "agni", label = "Fake Agni", loginUrl = "http://evil.example.org/")
        assertEquals(Grid.AGNI, Grid.byKey("agni", listOf(shadowAttempt)))

        // Round-trip custom grid list serialization and untrusted input filtering.
        val encoded = Grid.encodeCustomList(listOf(gridA, gridB, shadowAttempt))
        val decoded = Grid.decodeCustomList(encoded)
        assertEquals(listOf(gridA, gridB), decoded)

        // MFA storage keys keep legacy format for presets and isolate each custom grid key.
        assertEquals("mfa:" + AccountKey.of("agni", "Test Resident"), AccountKey.mfaStorageKey("agni", "Test Resident"))
        val mfaA = AccountKey.mfaStorageKey(gridA.key, "Test Resident")
        val mfaB = AccountKey.mfaStorageKey(gridB.key, "Test Resident")
        assertTrue(mfaA.startsWith(AccountKey.mfaCustomPrefix(gridA.key)))
        assertTrue(mfaB.startsWith(AccountKey.mfaCustomPrefix(gridB.key)))
        assertNotEquals(mfaA, mfaB)
    }

    @Test fun customGridResolvesOverLoopbackAndLogsIntoMockGrid() = runBlocking {
        app.linkpoint.core.mock.MockGrid().start().use { mock ->
            val realHttp =
                app.linkpoint.core.net
                    .UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val resolved = LoginClient.resolveCustomGrid(realHttp, mock.loginUrl, "Loopback Sim")
            assertEquals(mock.loginUrl, resolved.loginUrl)
            assertEquals("Loopback Sim", resolved.label)
            assertEquals("", resolved.gridInfoUrl)

            val loginResult =
                LoginClient.login(
                    realHttp,
                    LoginRequest(
                        grid = resolved,
                        username = "Loopback Tester",
                        password = "pw",
                        deviceId = "dev-loop",
                    ),
                )
            assertEquals(mock.agent.toString(), loginResult.agentId)
            assertEquals(mock.circuitCode, loginResult.circuitCode)
        }
    }

    @Test fun validateLoginRedirectTargetBlocksDowngradesForeignDomainsLocalIpsAndUserinfo() {
        val agni = "https://login.agni.lindenlab.com/cgi-bin/login.cgi"

        // HTTPS -> HTTP downgrade must fail
        val downgrade =
            assertThrows(LoginFailure::class.java) {
                LoginClient.validateLoginRedirectTarget(
                    initialUrl = agni,
                    candidateUrl = "http://login.agni.lindenlab.com/cgi-bin/login.cgi",
                )
            }
        assertEquals("redirect_blocked", downgrade.code)

        // Public -> loopback/private IP must fail
        for (localTarget in listOf(
            "https://127.0.0.1:9000/login",
            "https://localhost:9000/login",
            "https://10.0.2.2:9000/login",
            "https://192.168.1.50:9000/login",
            "https://[::1]:9000/login",
        )) {
            val err =
                assertThrows("Expected block for $localTarget", LoginFailure::class.java) {
                    LoginClient.validateLoginRedirectTarget(agni, localTarget)
                }
            assertEquals("redirect_blocked", err.code)
        }

        // Foreign registrable domain must fail (including multi-label public suffixes)
        assertThrows(LoginFailure::class.java) {
            LoginClient.validateLoginRedirectTarget(agni, "https://evil.example.com/cgi-bin/login.cgi")
        }
        assertThrows(LoginFailure::class.java) {
            LoginClient.validateLoginRedirectTarget(
                "https://login.example.co.uk/login",
                "https://evil.co.uk/login",
            )
        }

        // URL userinfo must fail
        assertThrows(LoginFailure::class.java) {
            LoginClient.validateLoginRedirectTarget(
                agni,
                "https://user:pass@login.agni.lindenlab.com/cgi-bin/login.cgi",
            )
        }

        // Same registrable domain over HTTPS is allowed
        val sameSite =
            LoginClient.validateLoginRedirectTarget(
                initialUrl = "https://login.example.org/cgi-bin/login.cgi",
                candidateUrl = "https://login2.example.org/cgi-bin/login.cgi",
            )
        assertEquals("https://login2.example.org/cgi-bin/login.cgi", sameSite)

        // Loopback -> same loopback host is allowed for local development / tests
        val localHop =
            LoginClient.validateLoginRedirectTarget(
                initialUrl = "http://127.0.0.1:19000/login",
                candidateUrl = "http://127.0.0.1:19000/login-step2",
            )
        assertEquals("http://127.0.0.1:19000/login-step2", localHop)
    }

    @Test fun loginBlocksUntrustedIndeterminateNextUrlBeforeSecondPostAndLeaksNoSecrets() = runBlocking {
        for (badNextUrl in listOf(
            "http://login.agni.lindenlab.com/cgi-bin/login.cgi",
            "https://attacker.example.com/capture",
            "https://127.0.0.1:9000/login",
        )) {
            val http =
                FakeHttp { _, _ ->
                    ok(
                        """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                        <member><name>login</name><value><string>indeterminate</string></value></member>
                        <member><name>next_url</name><value><string>$badNextUrl</string></value></member>
                    </struct></value></param></params></methodResponse>""",
                    )
                }
            val secretPassword = "super-secret-password"
            val secretToken = "998877"
            val secretMfaHash = "secret-mfa-hash-value"
            val err =
                assertThrows("Expected redirect_blocked for $badNextUrl", LoginFailure::class.java) {
                    runBlocking {
                        LoginClient.login(
                            http,
                            LoginRequest(
                                grid = Grid.AGNI,
                                username = "Test Resident",
                                password = secretPassword,
                                mfaToken = secretToken,
                                mfaHash = secretMfaHash,
                                deviceId = "dev-1",
                            ),
                        )
                    }
                }
            assertEquals("redirect_blocked", err.code)
            assertEquals("Must not issue a second POST on blocked next_url", 1, http.requests.size)
            assertFalse(err.message.contains(secretPassword))
            assertFalse(err.message.contains(LoginClient.hashPassword(secretPassword)))
            assertFalse(err.message.contains(secretToken))
            assertFalse(err.message.contains(secretMfaHash))
        }
    }

    @Test fun resolveCustomGridRejectsDowngradeAndForeignHostLoginOverride() = runBlocking {
        val downgradeXml =
            """
                <gridinfo>
                    <gridnick>securegrid</gridnick>
                    <gridname>Secure Grid</gridname>
                    <login>http://grid.example.org/login</login>
                </gridinfo>
            """.trimIndent()
        val downgradeHttp = FakeHttp { _, _ -> ok(downgradeXml) }
        val downgradeErr =
            assertThrows(LoginFailure::class.java) {
                runBlocking { LoginClient.resolveCustomGrid(downgradeHttp, "https://grid.example.org") }
            }
        assertEquals("redirect_blocked", downgradeErr.code)

        val foreignXml =
            """
                <gridinfo>
                    <gridnick>securegrid</gridnick>
                    <gridname>Secure Grid</gridname>
                    <login>https://evil.attacker.example/login</login>
                </gridinfo>
            """.trimIndent()
        val foreignHttp = FakeHttp { _, _ -> ok(foreignXml) }
        val foreignErr =
            assertThrows(LoginFailure::class.java) {
                runBlocking { LoginClient.resolveCustomGrid(foreignHttp, "https://grid.example.org") }
            }
        assertEquals("redirect_blocked", foreignErr.code)
    }

    @Test fun loginBlocksHttpsDowngradeOnCleartextCapsGridsBeforeSecondPostAndLeaksNoSecrets() = runBlocking {
        val customHttpsCleartextGrid =
            Grid(
                key = "custom-https-opensim",
                label = "Custom HTTPS OpenSim",
                loginUrl = "https://grid.example.org/login",
                allowCleartextCaps = true,
            )
        val cases = listOf(
            Grid.OSGRID to "http://login.osgrid.org/",
            Grid.KITELY to "http://login.kitely.com/",
            customHttpsCleartextGrid to "http://grid.example.org/login-step2",
        )
        val secretPassword = "super-secret-password"
        val secretToken = "998877"
        val secretMfaHash = "secret-mfa-hash-value"

        for ((grid, downgradedNextUrl) in cases) {
            val http =
                FakeHttp { _, _ ->
                    ok(
                        """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                        <member><name>login</name><value><string>indeterminate</string></value></member>
                        <member><name>next_url</name><value><string>$downgradedNextUrl</string></value></member>
                    </struct></value></param></params></methodResponse>""",
                    )
                }
            val err =
                assertThrows("Expected redirect_blocked for ${grid.key} -> $downgradedNextUrl", LoginFailure::class.java) {
                    runBlocking {
                        LoginClient.login(
                            http,
                            LoginRequest(
                                grid = grid,
                                username = "Test Resident",
                                password = secretPassword,
                                mfaToken = secretToken,
                                mfaHash = secretMfaHash,
                                deviceId = "dev-1",
                            ),
                        )
                    }
                }
            assertEquals("redirect_blocked", err.code)
            assertEquals(LoginFailureReason.RedirectHttpsDowngrade, err.typedReason)
            assertEquals("Must not issue a second POST on HTTPS downgrade for ${grid.key}", 1, http.requests.size)
            assertFalse(err.message.contains(secretPassword))
            assertFalse(err.message.contains(LoginClient.hashPassword(secretPassword)))
            assertFalse(err.message.contains(secretToken))
            assertFalse(err.message.contains(secretMfaHash))
        }
    }

    @Test fun resolveCustomGridWithProbeBlocksHttpsDowngradeEvenWhenAllowCleartextCapsEnabled() = runBlocking {
        val downgradeXml =
            """
                <gridinfo>
                    <gridnick>opensim-https</gridnick>
                    <gridname>OpenSim HTTPS Grid</gridname>
                    <login>http://grid.example.org/login</login>
                </gridinfo>
            """.trimIndent()
        val downgradeHttp = FakeHttp { _, _ -> ok(downgradeXml) }
        val downgradeErr =
            assertThrows(LoginFailure::class.java) {
                runBlocking {
                    LoginClient.resolveCustomGridWithProbe(
                        downgradeHttp,
                        "https://grid.example.org",
                        allowCleartextCaps = true,
                    )
                }
            }
        assertEquals("redirect_blocked", downgradeErr.code)
        assertEquals(LoginFailureReason.RedirectHttpsDowngrade, downgradeErr.typedReason)

        // An HTTP custom grid with allowCleartextCaps = true still permits an http:// <login> override
        val httpOverrideXml =
            """
                <gridinfo>
                    <gridnick>opensim-http</gridnick>
                    <gridname>OpenSim HTTP Grid</gridname>
                    <login>http://login.grid.example.org:8002/</login>
                </gridinfo>
            """.trimIndent()
        val httpOverrideClient = FakeHttp { _, _ -> ok(httpOverrideXml) }
        val resolved =
            LoginClient.resolveCustomGridWithProbe(
                httpOverrideClient,
                "http://grid.example.org:8002/",
                allowCleartextCaps = true,
            )
        assertEquals("http://login.grid.example.org:8002/", resolved.grid.loginUrl)
    }

    @Test fun loginRejectsNonLoopbackCleartextHttpBeforeOpeningSocket() {
        val http = FakeHttp { _, _ -> error("HTTP must not be called for cleartext remote login URL") }
        val cleartextGrid =
            Grid(
                key = "custom-cleartext",
                label = "Cleartext Grid",
                loginUrl = "http://login.example.org/",
            )
        val secretPassword = "my-cleartext-password"
        val err =
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    LoginClient.login(
                        http,
                        LoginRequest(
                            grid = cleartextGrid,
                            username = "Test Resident",
                            password = secretPassword,
                            mfaToken = "654321",
                            deviceId = "dev-1",
                        ),
                    )
                }
            }
        assertTrue(http.requests.isEmpty())
        assertFalse(err.message.orEmpty().contains(secretPassword))
        assertFalse(err.message.orEmpty().contains(LoginClient.hashPassword(secretPassword)))
        assertFalse(err.message.orEmpty().contains("654321"))
    }

    @Test fun presetGridAccountUrlsAndOpenSimRecoveryUrlParsingAndSanitization() = runBlocking {
        // Official Second Life presets populate HTTPS register, password, and help URLs; LOCAL stays blank.
        for (preset in listOf(Grid.AGNI, Grid.ADITI)) {
            assertTrue(preset.registerUrl.startsWith("https://"))
            assertTrue(preset.passwordUrl.startsWith("https://"))
            assertTrue(preset.helpUrl.startsWith("https://"))
        }
        assertEquals("", Grid.LOCAL.registerUrl)
        assertEquals("", Grid.LOCAL.passwordUrl)
        assertEquals("", Grid.LOCAL.helpUrl)

        val validXml =
            """
                <?xml version="1.0" encoding="utf-8"?>
                <gridinfo>
                    <gridnick>osrecovery</gridnick>
                    <gridname>Recovery Grid</gridname>
                    <login>https://login.recovery.example:8002/</login>
                    <welcome>https://recovery.example/welcome</welcome>
                    <economy>https://recovery.example/economy</economy>
                    <register>https://recovery.example/register</register>
                    <password>https://recovery.example/forgot-password</password>
                    <help>https://recovery.example/help</help>
                </gridinfo>
            """.trimIndent()
        val probed = LoginClient.parseGridInfoXml(validXml)
        assertNotNull(probed)
        assertEquals("https://recovery.example/register", probed!!.registerUrl)
        assertEquals("https://recovery.example/forgot-password", probed.passwordUrl)
        assertEquals("https://recovery.example/help", probed.helpUrl)

        val http = FakeHttp { _, _ -> ok(validXml) }
        val resolved = LoginClient.resolveCustomGrid(http, "https://login.recovery.example:8002/")
        assertEquals("https://recovery.example/register", resolved.registerUrl)
        assertEquals("https://recovery.example/forgot-password", resolved.passwordUrl)
        assertEquals("https://recovery.example/help", resolved.helpUrl)

        val liveInfo = GridInfoClient.parseOpenSimGridInfo(validXml, "Fallback")
        assertEquals("https://recovery.example/welcome", liveInfo.welcomeUrl)
        assertEquals("https://recovery.example/economy", liveInfo.economyUrl)
        assertEquals("https://recovery.example/register", liveInfo.registerUrl)
        assertEquals("https://recovery.example/forgot-password", liveInfo.passwordUrl)
        assertEquals("https://recovery.example/help", liveInfo.helpUrl)

        // Non-HTTP(S) schemes and credentialed URIs are rejected in both parsers.
        val unsafeXml =
            """
                <gridinfo>
                    <gridnick>unsafe</gridnick>
                    <login>http://unsafe.example:8002/</login>
                    <welcome>javascript:alert(1)</welcome>
                    <economy>file:///etc/passwd</economy>
                    <register>ftp://unsafe.example/register</register>
                    <password>javascript:void(0)</password>
                    <help>https://user:pass@unsafe.example/help</help>
                </gridinfo>
            """.trimIndent()
        val unsafeProbed = LoginClient.parseGridInfoXml(unsafeXml)
        assertNotNull(unsafeProbed)
        assertEquals("", unsafeProbed!!.splashUrl)
        assertEquals("", unsafeProbed.registerUrl)
        assertEquals("", unsafeProbed.passwordUrl)
        assertEquals("", unsafeProbed.helpUrl)

        val unsafeLive = GridInfoClient.parseOpenSimGridInfo(unsafeXml, "Unsafe")
        assertEquals("", unsafeLive.welcomeUrl)
        assertEquals("", unsafeLive.economyUrl)
        assertEquals("", unsafeLive.registerUrl)
        assertEquals("", unsafeLive.passwordUrl)
        assertEquals("", unsafeLive.helpUrl)
    }

    private fun buildLargeNewUserLoginXml(
        agentId: UUID,
        sessionId: UUID,
        secureSessionId: UUID,
        inventoryRootId: UUID,
        userFolderCount: Int,
        libraryFolderCount: Int,
    ): ByteArray {
        val sb = StringBuilder(2 * 1024 * 1024)
        sb.append("<?xml version=\"1.0\"?><methodResponse><params><param><value><struct>")
        sb.append("<member><name>login</name><value><string>true</string></value></member>")
        sb.append("<member><name>agent_id</name><value><string>$agentId</string></value></member>")
        sb.append("<member><name>session_id</name><value><string>$sessionId</string></value></member>")
        sb.append("<member><name>secure_session_id</name><value><string>$secureSessionId</string></value></member>")
        sb.append("<member><name>circuit_code</name><value><i4>4242</i4></value></member>")
        sb.append("<member><name>sim_ip</name><value><string>216.82.1.2</string></value></member>")
        sb.append("<member><name>sim_port</name><value><i4>13001</i4></value></member>")
        sb.append("<member><name>seed_capability</name><value><string>https://sim.agni.lindenlab.com/seed</string></value></member>")
        sb.append("<member><name>first_name</name><value><string>NewUser</string></value></member>")
        sb.append("<member><name>last_name</name><value><string>Resident</string></value></member>")
        sb.append("<member><name>region_x</name><value><i4>256000</i4></value></member>")
        sb.append("<member><name>region_y</name><value><i4>256256</i4></value></member>")
        sb.append("<member><name>inventory-root</name><value><array><data><value><struct>")
        sb.append("<member><name>folder_id</name><value><string>$inventoryRootId</string></value></member>")
        sb.append("</struct></value></data></array></value></member>")

        sb.append("<member><name>inventory-skeleton</name><value><array><data>")
        for (i in 0 until userFolderCount) {
            val folderId = UUID(0x1000L, i.toLong() + 1L)
            sb.append("<value><struct>")
            sb.append("<member><name>folder_id</name><value><string>$folderId</string></value></member>")
            sb.append("<member><name>parent_id</name><value><string>$inventoryRootId</string></value></member>")
            sb.append("<member><name>name</name><value><string>Starter Outfit Folder $i</string></value></member>")
            sb.append("<member><name>type_default</name><value><i4>-1</i4></value></member>")
            sb.append("<member><name>version</name><value><i4>1</i4></value></member>")
            sb.append("</struct></value>")
        }
        sb.append("</data></array></value></member>")

        val libRoot = UUID(0x2000L, 1L)
        sb.append("<member><name>inventory-skel-lib</name><value><array><data>")
        for (i in 0 until libraryFolderCount) {
            val folderId = UUID(0x2000L, i.toLong() + 2L)
            sb.append("<value><struct>")
            sb.append("<member><name>folder_id</name><value><string>$folderId</string></value></member>")
            sb.append("<member><name>parent_id</name><value><string>$libRoot</string></value></member>")
            sb.append("<member><name>name</name><value><string>Second Life Library Starter Avatar Kit $i</string></value></member>")
            sb.append("<member><name>type_default</name><value><i4>-1</i4></value></member>")
            sb.append("<member><name>version</name><value><i4>1</i4></value></member>")
            sb.append("</struct></value>")
        }
        sb.append("</data></array></value></member>")

        sb.append("</struct></value></param></params></methodResponse>")
        return sb.toString().toByteArray(Charsets.UTF_8)
    }

    @Test fun newUserLoginSucceedsWithLargeXmlRpcReply() = runBlocking {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val secureSessionId = UUID.randomUUID()
        val inventoryRootId = UUID.randomUUID()
        val payload = buildLargeNewUserLoginXml(
            agentId = agentId,
            sessionId = sessionId,
            secureSessionId = secureSessionId,
            inventoryRootId = inventoryRootId,
            userFolderCount = 500,
            libraryFolderCount = 3_500,
        )
        assertTrue(
            "Expected realistic new-user login XML-RPC payload to exceed 1 MiB, got ${payload.size} bytes",
            payload.size > 1 * 1024 * 1024,
        )
        assertTrue(
            "Expected default login cap (${LoginClient.MAX_XMLRPC_RESPONSE_BYTES}) to accommodate large new-user payload",
            LoginClient.MAX_XMLRPC_RESPONSE_BYTES >= 16 * 1024 * 1024,
        )

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/login") { ex ->
                ex.responseHeaders.add("Content-Type", "text/xml")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.start()
            val grid = Grid.LOCAL.copy(loginUrl = "http://127.0.0.1:${server.address.port}/login")
            val http = app.linkpoint.core.net.UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val result = LoginClient.login(http, req.copy(grid = grid, tosAccepted = true))
            assertEquals(agentId.toString(), result.agentId)
            assertEquals(inventoryRootId.toString(), result.inventoryRootId)
            assertEquals(500, result.inventorySkeleton.size)
            assertEquals("NewUser", result.firstName)
            assertEquals("Resident", result.lastName)
        } finally {
            server.stop(0)
        }
    }

    @Test fun loginReplyExceedingSafetyCapReturnsStructuredLoginFailure() = runBlocking {
        val payload = buildLargeNewUserLoginXml(
            agentId = UUID.randomUUID(),
            sessionId = UUID.randomUUID(),
            secureSessionId = UUID.randomUUID(),
            inventoryRootId = UUID.randomUUID(),
            userFolderCount = 50,
            libraryFolderCount = 250,
        )
        assertTrue("Expected test payload to exceed 64 KiB, got ${payload.size}", payload.size > 64 * 1024)

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/login-fixed") { ex ->
                ex.responseHeaders.add("Content-Type", "text/xml")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/login-chunked") { ex ->
                ex.responseHeaders.add("Content-Type", "text/xml")
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { it.write(payload) }
            }
            server.start()
            val http = app.linkpoint.core.net.UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)

            for (path in listOf("/login-fixed", "/login-chunked")) {
                val grid = Grid.LOCAL.copy(loginUrl = "http://127.0.0.1:${server.address.port}$path")
                val err = runCatching {
                    LoginClient.login(http, req.copy(grid = grid, tosAccepted = true), maxResponseBytes = 64 * 1024)
                }.exceptionOrNull()
                assertTrue("Expected structured LoginFailure for $path, got $err", err is LoginFailure)
                val failure = err as LoginFailure
                assertEquals("response_too_large", failure.code)
                assertEquals("response_too_large", failure.reason)
                assertFalse(failure.mfaRequired)
                assertTrue("Expected user-facing cap message, got: ${failure.message}", failure.message.contains("64 KiB"))
            }
        } finally {
            server.stop(0)
        }
    }

    @Test fun sanitizeOptionalHttpsUrlRejectsNonPublicTargetsAndAllowsPublicHttps() {
        val blockedTargets = listOf(
            "https://127.0.0.1:8443/probe",
            "https://169.254.169.254/latest/meta-data/",
            "https://192.168.1.1/admin",
            "https://localhost:8443/probe",
            "https://[::1]:8443/probe",
            "https://10.0.2.2:8443/probe",
            "https://100.64.0.1/cgnat",
            "https://172.16.0.1/private",
            "https://internal.local/status",
            "https://sub.localhost/probe",
            "https://[::ffff:127.0.0.1]/probe",
            "https://[fc00::1]/probe",
            "https://[fe80::1]/probe",
            "http://viewer-splash.secondlife.com/",
            "https://user:pass@viewer-splash.secondlife.com/",
            "javascript:alert(1)",
            "file:///etc/passwd",
        )
        for (target in blockedTargets) {
            assertTrue("Expected blocked target to sanitize to empty: $target", LoginClient.sanitizeOptionalHttpsUrl(target).isEmpty())
        }

        val allowedTargets = listOf(
            "https://viewer-splash.secondlife.com/",
            "https://www.osgrid.org/index.php/welcome",
            "https://status.secondlifegrid.net:8443/api/v2/summary.json",
            "https://1.1.1.1/public",
        )
        for (target in allowedTargets) {
            assertEquals(target, LoginClient.sanitizeOptionalHttpsUrl(target))
        }
    }

    @Test fun normalizeLoginUriStripsDefaultPortsAndPreservesCrossSchemeAndCustomPorts() {
        // Explicit default ports are stripped on their matching schemes.
        assertEquals("http://grid.example.org/", LoginClient.normalizeLoginUri("http://grid.example.org:80/"))
        assertEquals("http://grid.example.org/", LoginClient.normalizeLoginUri("http://grid.example.org:80"))
        assertEquals("https://grid.example.org/", LoginClient.normalizeLoginUri("grid.example.org"))
        assertEquals("https://grid.example.org/", LoginClient.normalizeLoginUri("grid.example.org:443"))
        assertEquals("https://grid.example.org:80/", LoginClient.normalizeLoginUri("grid.example.org:80"))
        assertEquals("http://grid.example.org/login", LoginClient.normalizeLoginUri("HTTP://Grid.Example.Org:80/login"))
        assertEquals("https://grid.example.org/", LoginClient.normalizeLoginUri("https://grid.example.org:443/"))
        assertEquals("https://grid.example.org/", LoginClient.normalizeLoginUri("https://grid.example.org:443"))
        assertEquals("https://grid.example.org/login", LoginClient.normalizeLoginUri("HTTPS://Grid.Example.Org:443/login"))
        assertEquals("http://grid.example.org/", LoginClient.normalizeLoginUri("http://grid.example.org:80/get_grid_info"))
        assertEquals("https://grid.example.org/get_grid_info", LoginClient.gridInfoUrlFor("https://grid.example.org:443/"))
        assertEquals("http://grid.example.org/get_grid_info", LoginClient.gridInfoUrlFor("http://grid.example.org:80/"))

        // Cross-scheme ports and non-default ports are preserved.
        assertEquals("http://grid.example.org:443/", LoginClient.normalizeLoginUri("http://grid.example.org:443/"))
        assertEquals("https://grid.example.org:80/", LoginClient.normalizeLoginUri("https://grid.example.org:80/"))
        assertEquals("http://grid.example.org:8002/", LoginClient.normalizeLoginUri("http://grid.example.org:8002/"))
        assertEquals("https://grid.example.org:9000/", LoginClient.normalizeLoginUri("https://grid.example.org:9000/"))

        // customGridKey matches for default-port and portless variants, and stays distinct for cross-scheme ports.
        assertEquals(
            LoginClient.customGridKey("http://grid.example.org/", "mygrid"),
            LoginClient.customGridKey("http://grid.example.org:80/", "mygrid"),
        )
        assertEquals(
            LoginClient.customGridKey("https://grid.example.org/", "mygrid"),
            LoginClient.customGridKey("https://grid.example.org:443/", "mygrid"),
        )
        assertNotEquals(
            LoginClient.customGridKey("http://grid.example.org/", "mygrid"),
            LoginClient.customGridKey("http://grid.example.org:443/", "mygrid"),
        )
        assertNotEquals(
            LoginClient.customGridKey("https://grid.example.org/", "mygrid"),
            LoginClient.customGridKey("https://grid.example.org:80/", "mygrid"),
        )

        // Legacy saved custom grid JSON preserves stored cleanKey while normalizing loginUrl and deduplicating duplicates.
        val legacySingleJson = """
            [
              {
                "key": "custom-legacy-port443",
                "label": "Legacy HTTPS Grid",
                "loginUrl": "https://legacy.example.org:443/"
              }
            ]
        """.trimIndent()
        val decodedSingle = Grid.decodeCustomList(legacySingleJson)
        assertEquals(1, decodedSingle.size)
        assertEquals("custom-legacy-port443", decodedSingle[0].key)
        assertEquals("https://legacy.example.org/", decodedSingle[0].loginUrl)

        val legacyDuplicateJson = """
            [
              {
                "key": "custom-dup-portless",
                "label": "Dup Portless",
                "loginUrl": "http://dup.example.org/"
              },
              {
                "key": "custom-dup-port80",
                "label": "Dup Port 80",
                "loginUrl": "http://dup.example.org:80/"
              },
              {
                "key": "custom-dup-cross",
                "label": "Dup Cross Scheme",
                "loginUrl": "http://dup.example.org:443/"
              }
            ]
        """.trimIndent()
        val decodedDups = Grid.decodeCustomList(legacyDuplicateJson)
        assertEquals(2, decodedDups.size)
        assertEquals("custom-dup-portless", decodedDups[0].key)
        assertEquals("http://dup.example.org/", decodedDups[0].loginUrl)
        assertEquals("custom-dup-cross", decodedDups[1].key)
        assertEquals("http://dup.example.org:443/", decodedDups[1].loginUrl)
    }

    @Test
    fun resolveCustomGridPropagatesCancellationExceptionWithoutFallback() = runBlocking {
        val probeStarted = CompletableDeferred<Unit>()
        val neverCompletes = CompletableDeferred<HttpResponse>()
        var resolvedGrid: Grid? = null
        val http = FakeHttp { _, _ ->
            val _ = probeStarted.complete(Unit)
            neverCompletes.await()
        }

        val deferred = async {
            LoginClient.resolveCustomGrid(http, "https://slow.grid.example:8002/", "Slow Grid").also {
                resolvedGrid = it
            }
        }
        probeStarted.await()
        deferred.cancel()

        var caughtCancellation = false
        try {
            val _ = deferred.await()
            fail("Expected CancellationException when custom grid probe is cancelled")
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
        assertNull("Cancelled probe must not fall back to a resolved Grid", resolvedGrid)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun indeterminateRedirectHonorsNextMethodAndBoundedNextDuration() = runTest {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val seenMethods = mutableListOf<String>()
        val seenTimesMs = mutableListOf<Long>()
        val http = FakeHttp { _, body ->
            val call = XmlRpc.parseMethodCall(body)
            seenMethods += call.method
            seenTimesMs += currentTime
            when (seenMethods.size) {
                1 -> ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>indeterminate</string></value></member>
                    <member><name>next_url</name><value><string>https://login2.agni.lindenlab.com/cgi-bin/login.cgi</string></value></member>
                    <member><name>next_method</name><value><string>login_to_simulator_v2</string></value></member>
                    <member><name>next_duration</name><value><string>2.5</string></value></member>
                </struct></value></param></params></methodResponse>""",
                )

                2 -> ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>indeterminate</string></value></member>
                    <member><name>next_url</name><value><string>https://login3.agni.lindenlab.com/cgi-bin/login.cgi</string></value></member>
                    <member><name>next_method</name><value><string>   </string></value></member>
                    <member><name>next_duration</name><value><i4>999</i4></value></member>
                </struct></value></param></params></methodResponse>""",
                )

                else -> ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>true</string></value></member>
                    <member><name>agent_id</name><value><string>$agent</string></value></member>
                    <member><name>session_id</name><value><string>$session</string></value></member>
                    <member><name>secure_session_id</name><value><string>${UUID.randomUUID()}</string></value></member>
                    <member><name>circuit_code</name><value><i4>7</i4></value></member>
                    <member><name>sim_ip</name><value><string>1.2.3.4</string></value></member>
                    <member><name>sim_port</name><value><i4>13000</i4></value></member>
                    <member><name>seed_capability</name><value><string>https://sim/seed</string></value></member>
                    <member><name>first_name</name><value><string>Test</string></value></member>
                    <member><name>last_name</name><value><string>Resident</string></value></member>
                    <member><name>region_x</name><value><i4>256000</i4></value></member>
                    <member><name>region_y</name><value><i4>256256</i4></value></member>
                </struct></value></param></params></methodResponse>""",
                )
            }
        }

        val result = LoginClient.login(http, req)
        assertEquals(agent.toString(), result.agentId)
        assertEquals(
            listOf("login_to_simulator", "login_to_simulator_v2", "login_to_simulator"),
            seenMethods,
        )
        assertEquals(0L, seenTimesMs[0])
        assertEquals(2_500L, seenTimesMs[1])
        assertEquals(2_500L + LoginClient.MAX_INDETERMINATE_DELAY_MS, seenTimesMs[2])

        // Edge cases for parseNextDurationMs
        assertEquals(0L, LoginClient.parseNextDurationMs(null))
        assertEquals(0L, LoginClient.parseNextDurationMs(""))
        assertEquals(0L, LoginClient.parseNextDurationMs(-3))
        assertEquals(0L, LoginClient.parseNextDurationMs(0))
        assertEquals(0L, LoginClient.parseNextDurationMs(Double.NaN))
        assertEquals(0L, LoginClient.parseNextDurationMs(Double.POSITIVE_INFINITY))
        assertEquals(1_250L, LoginClient.parseNextDurationMs(1.25))
        assertEquals(LoginClient.MAX_INDETERMINATE_DELAY_MS, LoginClient.parseNextDurationMs("120"))
    }

    @Test
    fun parseResultPreservesUnsigned32BitCircuitCodeStrings() {
        val base = mapOf<String, Any?>(
            "agent_id" to UUID.randomUUID().toString(),
            "session_id" to UUID.randomUUID().toString(),
            "secure_session_id" to UUID.randomUUID().toString(),
            "sim_ip" to "192.0.2.10",
            "sim_port" to "13000",
            "seed_capability" to "https://sim.example/seed",
            "first_name" to "Test",
            "last_name" to "Resident",
            "region_x" to "256000",
            "region_y" to "256256",
        )

        val boundaryResult = LoginClient.parseResult(base + ("circuit_code" to "2147483648"))
        assertEquals(Int.MIN_VALUE, boundaryResult.circuitCode)
        assertEquals(2147483648L, boundaryResult.circuitCode.toUInt().toLong())

        val midU32Result = LoginClient.parseResult(base + ("circuit_code" to "3000000000"))
        assertNotEquals(0, midU32Result.circuitCode)
        assertEquals(3000000000L, midU32Result.circuitCode.toUInt().toLong())

        val maxU32Result = LoginClient.parseResult(base + ("circuit_code" to "4294967295"))
        assertEquals(-1, maxU32Result.circuitCode)
        assertEquals(4294967295L, maxU32Result.circuitCode.toUInt().toLong())

        val longNumberResult = LoginClient.parseResult(base + ("circuit_code" to 3500000000L))
        assertEquals(3500000000L, longNumberResult.circuitCode.toUInt().toLong())
    }

    @Test
    fun resolveCustomGridAndLoginRespectPerGridEndpointPolicyForLanDns() = runBlocking {
        val lanAddress = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 50))
        val lanAllowedPolicy = EndpointPolicy.withResolver(allowsLocal = true) { listOf(lanAddress) }
        val publicOnlyPolicy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(lanAddress) }

        val gridInfoXml = """
            <gridinfo>
              <gridnick>lanos</gridnick>
              <gridname>LAN OpenSim</gridname>
              <login>http://login.lan.example:8002/</login>
              <welcome>http://lan.example/welcome</welcome>
              <help>http://lan.example/help</help>
              <register>http://lan.example/register</register>
              <password>http://lan.example/password</password>
            </gridinfo>
        """.trimIndent()
        val probeHttp = FakeHttp { _, _ -> ok(gridInfoXml) }

        // Default PUBLIC_ONLY rejects a private-DNS login redirect target
        val blocked = runCatching {
            LoginClient.resolveCustomGrid(
                probeHttp,
                "http://grid.lan.example:8002/",
                allowCleartextCaps = true,
                endpointPolicy = publicOnlyPolicy,
            )
        }.exceptionOrNull() as LoginFailure
        assertEquals("redirect_blocked", blocked.code)

        // Per-grid EndpointPolicy with allowsLocal=true permits the LAN redirect target
        val resolved = LoginClient.resolveCustomGrid(
            probeHttp,
            "http://grid.lan.example:8002/",
            allowCleartextCaps = true,
            endpointPolicy = lanAllowedPolicy,
        )
        assertEquals("http://login.lan.example:8002/", resolved.loginUrl)
        assertEquals("http://lan.example/help", resolved.helpUrl)
        assertEquals("http://lan.example/register", resolved.registerUrl)
        assertEquals("http://lan.example/password", resolved.passwordUrl)

        // Login indeterminate redirect to LAN host succeeds with per-grid policy
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        var step = 0
        val loginHttp = FakeHttp { _, _ ->
            step++
            if (step == 1) {
                ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>indeterminate</string></value></member>
                    <member><name>next_url</name><value><string>http://login2.lan.example:8002/</string></value></member>
                </struct></value></param></params></methodResponse>""",
                )
            } else {
                ok(
                    """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>true</string></value></member>
                    <member><name>agent_id</name><value><string>$agent</string></value></member>
                    <member><name>session_id</name><value><string>$session</string></value></member>
                    <member><name>secure_session_id</name><value><string>${UUID.randomUUID()}</string></value></member>
                    <member><name>circuit_code</name><value><i4>42</i4></value></member>
                    <member><name>sim_ip</name><value><string>192.168.1.50</string></value></member>
                    <member><name>sim_port</name><value><i4>9000</i4></value></member>
                    <member><name>seed_capability</name><value><string>http://192.168.1.50:9000/CAPS/seed</string></value></member>
                    <member><name>first_name</name><value><string>Test</string></value></member>
                    <member><name>last_name</name><value><string>Resident</string></value></member>
                    <member><name>region_x</name><value><i4>256000</i4></value></member>
                    <member><name>region_y</name><value><i4>256256</i4></value></member>
                </struct></value></param></params></methodResponse>""",
                )
            }
        }
        val loginResult = LoginClient.login(
            loginHttp,
            LoginRequest(resolved, "Test Resident", "secret", deviceId = "dev-lan"),
            endpointPolicy = lanAllowedPolicy,
        )
        assertEquals(agent.toString(), loginResult.agentId)
    }

    @Test
    fun customGridDecodeAndGridInfoClientRespectAllowCleartextCaps() = runBlocking {
        val cleartextGrid = Grid(
            key = "custom-opensim-cleartext",
            label = "OpenSim HTTP",
            loginUrl = "http://opensim.example.org:8002/",
            gridInfoUrl = "http://opensim.example.org:8002/get_grid_info",
            termsUrl = "http://opensim.example.org/terms",
            registerUrl = "http://opensim.example.org/register",
            passwordUrl = "http://opensim.example.org/password",
            helpUrl = "http://opensim.example.org/help",
            allowCleartextCaps = true,
        )
        val encoded = Grid.encodeCustomList(listOf(cleartextGrid))
        val decoded = Grid.decodeCustomList(encoded).single()
        assertEquals("http://opensim.example.org/terms", decoded.termsUrl)
        assertEquals("http://opensim.example.org/register", decoded.registerUrl)
        assertEquals("http://opensim.example.org/password", decoded.passwordUrl)
        assertEquals("http://opensim.example.org/help", decoded.helpUrl)

        val strictGrid = cleartextGrid.copy(key = "custom-opensim-strict", allowCleartextCaps = false)
        val decodedStrict = Grid.decodeCustomList(Grid.encodeCustomList(listOf(strictGrid))).single()
        assertEquals("", decodedStrict.termsUrl)
        assertEquals("", decodedStrict.registerUrl)
        assertEquals("", decodedStrict.passwordUrl)
        assertEquals("", decodedStrict.helpUrl)

        val xml = """
            <gridinfo>
              <gridname>OpenSim HTTP</gridname>
              <welcome>http://opensim.example.org/welcome</welcome>
              <economy>http://opensim.example.org/economy</economy>
              <help>http://opensim.example.org/help</help>
              <register>http://opensim.example.org/register</register>
              <password>http://opensim.example.org/password</password>
            </gridinfo>
        """.trimIndent()
        val http = FakeHttp { _, _ -> ok(xml) }
        val liveCleartext = GridInfoClient.fetchLiveInfo(http, cleartextGrid)
        assertEquals("http://opensim.example.org/welcome", liveCleartext.welcomeUrl)
        assertEquals("http://opensim.example.org/economy", liveCleartext.economyUrl)
        assertEquals("http://opensim.example.org/help", liveCleartext.helpUrl)
        assertEquals("http://opensim.example.org/register", liveCleartext.registerUrl)
        assertEquals("http://opensim.example.org/password", liveCleartext.passwordUrl)

        val parsedStrict = GridInfoClient.parseOpenSimGridInfo(xml, "OpenSim Strict", allowCleartext = false)
        assertEquals("", parsedStrict.welcomeUrl)
        assertEquals("", parsedStrict.economyUrl)
        assertEquals("", parsedStrict.helpUrl)
        assertEquals("", parsedStrict.registerUrl)
        assertEquals("", parsedStrict.passwordUrl)
    }

    @Test
    fun resolveCustomGridWithProbeReturnsProbedMetadataIncludingNickAndEconomy() = runBlocking {
        val xml = """
            <gridinfo>
              <gridnick>kitely</gridnick>
              <gridname>Kitely</gridname>
              <login>https://grid.kitely.example:8002/</login>
              <welcome>https://www.kitely.example/welcome</welcome>
              <register>https://www.kitely.example/register</register>
              <help>https://www.kitely.example/help</help>
              <password>https://www.kitely.example/reset-password</password>
              <economy>https://www.kitely.example/market</economy>
            </gridinfo>
        """.trimIndent()
        val http = FakeHttp { _, _ -> ok(xml) }
        val resolved = LoginClient.resolveCustomGridWithProbe(
            http = http,
            rawUri = "https://grid.kitely.example:8002",
        )
        val probed = resolved.probedInfo!!
        assertEquals("kitely", probed.gridNick)
        assertEquals("Kitely", probed.gridName)
        assertEquals("https://grid.kitely.example:8002/", probed.loginUrl)
        assertEquals("https://www.kitely.example/welcome", probed.splashUrl)
        assertEquals("https://www.kitely.example/register", probed.registerUrl)
        assertEquals("https://www.kitely.example/help", probed.helpUrl)
        assertEquals("https://www.kitely.example/reset-password", probed.passwordUrl)
        assertEquals("https://www.kitely.example/market", probed.economyUrl)
        assertEquals("https://www.kitely.example/market", resolved.grid.helperUri)
        assertEquals("Kitely", resolved.grid.label)
    }

    @Test
    fun decodeCustomListStripsInsecureFlagsAndDropsCleartextLoginsForLindenLabHosts() {
        val sampleFingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val rawJson = """
            [
              {
                "key": "custom-sl-https",
                "label": "Custom Agni",
                "loginUrl": "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
                "helperUri": "http://helper.example.org/economy",
                "registerUrl": "http://register.example.org/",
                "allowCleartextCaps": true,
                "allowInsecureTls": true,
                "tlsFingerprintSha256": "$sampleFingerprint"
              },
              {
                "key": "custom-sl-http",
                "label": "Cleartext Agni",
                "loginUrl": "http://login.aditi.lindenlab.com/cgi-bin/login.cgi",
                "allowCleartextCaps": true,
                "allowInsecureTls": true
              },
              {
                "key": "custom-opensim",
                "label": "OpenSim Custom",
                "loginUrl": "http://grid.opensim.example:8002/",
                "helperUri": "http://grid.opensim.example:8002/economy",
                "allowCleartextCaps": true,
                "allowInsecureTls": true,
                "tlsFingerprintSha256": "$sampleFingerprint"
              }
            ]
        """.trimIndent()

        val decoded = Grid.decodeCustomList(rawJson)
        assertEquals(2, decoded.size)

        val slGrid = decoded.first { it.key == "custom-sl-https" }
        assertFalse(slGrid.allowCleartextCaps)
        assertFalse(slGrid.allowInsecureTls)
        assertEquals(null, slGrid.tlsFingerprintSha256)
        assertEquals("", slGrid.helperUri)
        assertEquals("", slGrid.registerUrl)

        assertFalse("Cleartext http:// Linden Lab login entry must be dropped", decoded.any { it.key == "custom-sl-http" })

        val openSimGrid = decoded.first { it.key == "custom-opensim" }
        assertTrue(openSimGrid.allowCleartextCaps)
        assertTrue(openSimGrid.allowInsecureTls)
        assertEquals(sampleFingerprint, openSimGrid.tlsFingerprintSha256)
        assertEquals("http://grid.opensim.example:8002/economy", openSimGrid.helperUri)
    }

    @Test
    fun resolveCustomGridWithProbeEnforcesStrictTlsAndHttpsOnLindenLabHosts() = runBlocking {
        val sampleFingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

        val resolvedSl = LoginClient.resolveCustomGridWithProbe(
            http = http,
            rawUri = "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
            customLabel = "Custom SL",
            allowCleartextCaps = true,
            allowInsecureTls = true,
            tlsFingerprintSha256 = sampleFingerprint,
        )
        assertFalse(resolvedSl.grid.allowCleartextCaps)
        assertFalse(resolvedSl.grid.allowInsecureTls)
        assertEquals(null, resolvedSl.grid.tlsFingerprintSha256)

        val cleartextSlBlocked = runCatching {
            LoginClient.resolveCustomGridWithProbe(
                http = http,
                rawUri = "http://login.agni.lindenlab.com/cgi-bin/login.cgi",
                allowCleartextCaps = true,
                allowInsecureTls = true,
            )
        }.exceptionOrNull()
        assertTrue(
            "Expected cleartext http:// Linden Lab login URI to be blocked, got $cleartextSlBlocked",
            cleartextSlBlocked is IllegalArgumentException,
        )

        val resolvedOpenSim = LoginClient.resolveCustomGridWithProbe(
            http = http,
            rawUri = "http://grid.opensim.example:8002/",
            customLabel = "OpenSim",
            allowCleartextCaps = true,
            allowInsecureTls = true,
            tlsFingerprintSha256 = sampleFingerprint,
        )
        assertTrue(resolvedOpenSim.grid.allowCleartextCaps)
        assertTrue(resolvedOpenSim.grid.allowInsecureTls)
        assertEquals(sampleFingerprint, resolvedOpenSim.grid.tlsFingerprintSha256)
    }

    @Test
    fun presetGridsExposeExpectedHttpsSearchUrls() {
        assertEquals("https://search.secondlife.com/", Grid.AGNI.searchUrl)
        assertEquals("https://search.secondlife.com/", Grid.ADITI.searchUrl)
        assertEquals("https://www.kitely.com/search", Grid.KITELY.searchUrl)
        assertEquals("", Grid.OSGRID.searchUrl)
        assertEquals("", Grid.LOCAL.searchUrl)
        assertEquals("", Grid.MY_WORLD.searchUrl)
    }

    @Test
    fun parseGridInfoXmlAndResolveCustomGridExtractValidSearchUrlAndRejectUnsafeOnes() = runBlocking {
        val validXml =
            """
                <?xml version="1.0" encoding="utf-8"?>
                <gridinfo>
                    <gridnick>searchgrid</gridnick>
                    <gridname>Searchable OpenSim</gridname>
                    <login>https://login.searchgrid.example.org:8002</login>
                    <search>https://search.searchgrid.example.org/portal</search>
                </gridinfo>
            """.trimIndent()
        val parsed = LoginClient.parseGridInfoXml(validXml)
        assertNotNull(parsed)
        assertEquals("https://search.searchgrid.example.org/portal", parsed!!.searchUrl)

        val http = FakeHttp { url, _ ->
            if (url == "https://searchgrid.example.org:8002/get_grid_info") {
                ok(validXml)
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val resolved = LoginClient.resolveCustomGrid(http, "searchgrid.example.org:8002")
        assertEquals("https://search.searchgrid.example.org/portal", resolved.searchUrl)

        val unsafeUrls = listOf(
            "http://search.searchgrid.example.org/portal",
            "https://user:pass@search.searchgrid.example.org/portal",
            "https://127.0.0.1:8443/search",
            "https://192.168.1.10/search",
            "javascript:alert(1)",
        )
        for (unsafe in unsafeUrls) {
            val xml = "<gridinfo><gridnick>bad</gridnick><search>$unsafe</search></gridinfo>"
            val rejected = LoginClient.parseGridInfoXml(xml, allowCleartext = true)
            assertNotNull(rejected)
            assertEquals("Expected unsafe <search> '$unsafe' to be rejected", "", rejected!!.searchUrl)
        }
    }

    @Test
    fun customGridSerializationPreservesHttpsSearchUrlAndSanitizesUnsafeValues() {
        val validCustom = Grid(
            key = "custom-search-ok",
            label = "Search OK",
            loginUrl = "https://login.ok.example.org/",
            searchUrl = "https://search.ok.example.org/",
        )
        val encoded = Grid.encodeCustomList(listOf(validCustom))
        val decoded = Grid.decodeCustomList(encoded).single()
        assertEquals("https://search.ok.example.org/", decoded.searchUrl)

        val rawUnsafe =
            """
                [
                  {
                    "key": "custom-http-search",
                    "label": "HTTP Search",
                    "loginUrl": "https://login.http.example.org/",
                    "searchUrl": "http://search.http.example.org/"
                  },
                  {
                    "key": "custom-userinfo-search",
                    "label": "Userinfo Search",
                    "loginUrl": "https://login.userinfo.example.org/",
                    "searchUrl": "https://user:secret@search.userinfo.example.org/"
                  },
                  {
                    "key": "custom-private-search",
                    "label": "Private IP Search",
                    "loginUrl": "https://login.private.example.org/",
                    "searchUrl": "https://10.0.0.5/search"
                  }
                ]
            """.trimIndent()
        val sanitized = Grid.decodeCustomList(rawUnsafe).associateBy { it.key }
        assertEquals("", sanitized["custom-http-search"]?.searchUrl)
        assertEquals("", sanitized["custom-userinfo-search"]?.searchUrl)
        assertEquals("", sanitized["custom-private-search"]?.searchUrl)
    }
}
