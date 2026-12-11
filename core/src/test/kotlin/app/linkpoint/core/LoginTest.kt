package app.linkpoint.core

import app.linkpoint.core.llsd.*
import app.linkpoint.core.login.*
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FakeHttp(private val reply: (String, String) -> HttpResponse) : Http {
    val requests = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse { requests += url to ""; return reply(url, "") }
    override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
        val text = body.toString(Charsets.UTF_8)
        requests += url to text
        return reply(url, text)
    }
}

class LoginTest {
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

        fun successXml(mfaHash: String = issuedHash) = ok("""<?xml version="1.0"?><methodResponse><params><param><value><struct>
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
          </struct></value></param></params></methodResponse>""")

        val seenParams = mutableListOf<Map<String, Any?>>()
        val http = FakeHttp { _, body ->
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
                !hasTokenKey || !hasHashKey ->
                    failure("mfa_challenge", "MFA fields missing")
                token == validTotp && hash.isEmpty() ->
                    successXml(issuedHash)
                token.isEmpty() && hash == issuedHash ->
                    successXml(issuedHash)
                token.isNotEmpty() ->
                    failure("mfa_failure", "Invalid authenticator code")
                else ->
                    failure("mfa_challenge", "Please enter your 6-digit authenticator code.")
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
        val expiredChallenge = runCatching {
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
        val http = FakeHttp { url, body ->
            attempts++
            val call = XmlRpc.parseMethodCall(body)
            @Suppress("UNCHECKED_CAST")
            val params = call.parameters.single() as Map<String, Any?>
            assertEquals("135790", params["token"])
            assertEquals("", params["mfa_hash"])
            if (attempts == 1) {
                ok("""<?xml version="1.0"?><methodResponse><params><param><value><struct>
                    <member><name>login</name><value><string>indeterminate</string></value></member>
                    <member><name>next_url</name><value><string>https://login2.agni.lindenlab.com/cgi-bin/login.cgi</string></value></member>
                    <member><name>next_options</name><value><array><data><value><string>inventory-root</string></value></data></array></value></member>
                </struct></value></param></params></methodResponse>""")
            } else {
                assertEquals("https://login2.agni.lindenlab.com/cgi-bin/login.cgi", url)
                ok("""<?xml version="1.0"?><methodResponse><params><param><value><struct>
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
                </struct></value></param></params></methodResponse>""")
            }
        }
        val result = LoginClient.login(http, req.copy(mfaToken = "135 790", mfaHash = "old"))
        assertEquals(2, attempts)
        assertEquals("redirect-hash", result.mfaHash)
    }

    @Test fun mfaErrorCodeFallbackReportsMfaFailed() {
        val failure = LoginClient.describeFailure(
            mapOf("login" to "false", "reason" to "", "error_code" to "MFA_FAILURE", "message" to "Bad code"),
        )
        assertTrue(failure.mfaRequired)
        assertEquals("mfa_failed", failure.code)
        assertTrue(failure.message.contains("Bad code"))
    }

    @Test fun successfulLoginParses() = runBlocking {
        val agent = UUID.randomUUID(); val session = UUID.randomUUID(); val buddy = UUID.randomUUID()
        val http = FakeHttp { _, _ -> ok("""<?xml version="1.0"?><methodResponse><params><param><value><struct>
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
          </struct></value></param></params></methodResponse>""") }
        val r = LoginClient.login(http, req)
        assertEquals(agent.toString(), r.agentId); assertEquals(12345, r.circuitCode); assertEquals(13000, r.simPort)
        assertEquals("Test Resident", r.fullName); assertEquals(1, r.buddies.size); assertEquals(3, r.buddies[0].rightsHas)
        assertEquals("abc", r.mfaHash)
        assertEquals("https://login.agni.lindenlab.com/cgi-bin/login.cgi", http.requests[0].first)
    }

    private fun failure(reason: String, message: String) = ok("""<?xml version="1.0"?><methodResponse><params><param><value><struct>
        <member><name>login</name><value><string>false</string></value></member>
        <member><name>reason</name><value><string>$reason</string></value></member>
        <member><name>message</name><value><string>$message</string></value></member></struct></value></param></params></methodResponse>""")

    @Test fun mfaChallengeIsReported() = runBlocking {
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> failure("mfa_challenge", "code please") }, req) }.exceptionOrNull() as LoginFailure
        assertTrue(e.mfaRequired); assertEquals("mfa_required", e.code); assertEquals("code please", e.gridMessage)
    }

    @Test fun mfaFailureReportsRejectedCodeAndPreservesGridMessage() = runBlocking {
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> failure("MFA_FAILURE", "Invalid token") }, req) }.exceptionOrNull() as LoginFailure
        assertTrue(e.mfaRequired)
        assertEquals("mfa_failed", e.code)
        assertEquals("Invalid token", e.gridMessage)
        assertTrue(e.message.contains("Invalid token"))
    }

    @Test fun badPasswordIsReported() = runBlocking {
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> failure("key", "x") }, req) }.exceptionOrNull() as LoginFailure
        assertEquals("bad_credentials", e.code); assertFalse(e.mfaRequired)
    }

    @Test fun httpErrorIsNotALoginFailure() = runBlocking {
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> HttpResponse(503, ByteArray(0)) }, req) }.exceptionOrNull()
        assertTrue(e is java.io.IOException)
    }

    @Test fun faultBecomesFailure() = runBlocking {
        val xml = ok("""<methodResponse><fault><value><struct><member><name>faultCode</name><value><int>4</int></value></member><member><name>faultString</name><value><string>boom</string></value></member></struct></value></fault></methodResponse>""")
        val e = runCatching { LoginClient.login(FakeHttp { _, _ -> xml }, req) }.exceptionOrNull() as LoginFailure
        assertTrue(e.message.contains("boom"))
    }

    @Test fun llsdRoundTrip() {
        val id = UUID.randomUUID()
        val v = mapOf("a" to 1, "b" to listOf("x&y", 2.5, true, null, id), "c" to byteArrayOf(1, 2, 3))
        val back = Llsd.parseXml(Llsd.toXml(v)).asLlsdMap()!!
        assertEquals(1, back["a"])
        val list = back["b"].asLlsdList()!!
        assertEquals("x&y", list[0]); assertEquals(2.5, list[1]); assertEquals(true, list[2]); assertNull(list[3]); assertEquals(id, list[4])
        assertArrayEquals(byteArrayOf(1, 2, 3), back["c"] as ByteArray)
    }

    @Test fun llsdRejectsDoctype() {
        assertThrows(Exception::class.java) { Llsd.parseXml("""<!DOCTYPE llsd [<!ENTITY x "y">]><llsd><string>&x;</string></llsd>""") }
    }

    @Test fun gridInfoXmlParsesAndResolvesCustomGrid() = runBlocking {
        val gridXml = """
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

        val http = FakeHttp { url, _ ->
            if (url == "http://craft-example.org:8002/get_grid_info") ok(gridXml)
            else HttpResponse(404, ByteArray(0))
        }
        val resolved = LoginClient.resolveCustomGrid(http, "craft-example.org:8002")
        assertTrue(resolved.isCustom)
        assertTrue(resolved.key.startsWith("custom-craftworld-"))
        assertEquals("Craft World & Sandbox", resolved.label)
        assertEquals("https://login.craft-example.org:8002/", resolved.loginUrl)
        assertEquals("https://craft-example.org/welcome", resolved.splashUrl)
        assertEquals("https://craft-example.org/destinations", resolved.destinationsUrl)
        assertEquals("http://craft-example.org:8002/get_grid_info", resolved.gridInfoUrl)

        // Nickname-only XML uses gridnick when gridname is absent, and rejects DOCTYPE/HTML payloads.
        val nickOnly = LoginClient.parseGridInfoXml("<gridinfo><gridnick>metropolis</gridnick><login>http://metro.example:8002/</login></gridinfo>")
        assertEquals("metropolis", nickOnly?.gridNick)
        assertNull(LoginClient.parseGridInfoXml("<!DOCTYPE gridinfo [<!ENTITY x 'y'>]><gridinfo><gridname>&x;</gridname></gridinfo>"))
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
        val fromGridInfoUrl = LoginClient.resolveCustomGrid(http, "http://hg.example.org:8002/get_grid_info")
        assertEquals("http://hg.example.org:8002/", fromGridInfoUrl.loginUrl)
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
        val gridA = Grid(
            key = LoginClient.customGridKey("http://alpha.example.org:8002/", "hippogrid"),
            label = "Alpha Grid",
            loginUrl = "http://alpha.example.org:8002/",
        )
        val gridB = Grid(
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
            val realHttp = app.linkpoint.core.net.UrlConnectionHttp()
            val resolved = LoginClient.resolveCustomGrid(realHttp, mock.loginUrl, "Loopback Sim")
            assertEquals(mock.loginUrl, resolved.loginUrl)
            assertEquals("Loopback Sim", resolved.label)
            assertEquals("", resolved.gridInfoUrl)

            val loginResult = LoginClient.login(
                realHttp,
                LoginRequest(grid = resolved, username = "Loopback Tester", password = "pw", deviceId = "dev-loop"),
            )
            assertEquals(mock.agent.toString(), loginResult.agentId)
            assertEquals(mock.circuitCode, loginResult.circuitCode)
        }
    }
}
