package app.linkpoint.core

import app.linkpoint.core.audio.StreamUrlResolver
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridInfoClient
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.SimEvent
import app.linkpoint.core.net.TrustedGridDomains
import app.linkpoint.core.net.UrlConnectionHttp
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class EndpointPolicyAndTransportSecurityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun publicOnlyPolicyRejectsAllLocalPrivateAndReservedAddressRanges() {
        val blockedIps = listOf(
            "127.0.0.1",
            "127.12.34.56",
            "10.0.0.1",
            "10.0.2.2",
            "172.16.0.1",
            "172.31.255.254",
            "192.168.0.1",
            "192.168.1.100",
            "169.254.169.254",
            "100.64.0.1",
            "100.127.255.254",
            "0.0.0.0",
            "0.1.2.3",
            "224.0.0.1",
            "240.0.0.1",
            "255.255.255.255",
            "::1",
            "::",
            "fc00::1",
            "fd12:3456:789a::1",
            "fe80::1",
            "ff02::1",
            "::ffff:127.0.0.1",
            "::ffff:10.0.2.2",
            "::ffff:93.184.216.34",
        )
        for (ip in blockedIps) {
            assertThrows("Expected PUBLIC_ONLY to reject $ip", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.resolveAndValidate(ip)
            }
        }

        // Raw 16-byte IPv4-mapped IPv6 address must also be rejected directly
        val rawMapped = InetAddress.getByAddress(
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1, 127, 0, 0, 1),
        )
        assertFalse(EndpointPolicy.PUBLIC_ONLY.isAllowed(rawMapped))

        // Public global unicast addresses are allowed
        for (publicIp in listOf("93.184.216.34", "8.8.8.8", "1.1.1.1", "2606:4700:4700::1111")) {
            val resolved = EndpointPolicy.PUBLIC_ONLY.resolveAndValidate(publicIp)
            assertTrue(resolved.isNotEmpty())
            assertTrue(EndpointPolicy.PUBLIC_ONLY.isAllowed(resolved.first()))
        }

        // ALLOW_LOCAL permits loopback and private addresses
        assertTrue(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate("127.0.0.1").isNotEmpty())
        assertTrue(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate("10.0.2.2").isNotEmpty())
    }

    @Test
    fun loopbackHostMatcherRejectsPrefixSpoofedDomains() {
        assertTrue(EndpointPolicy.isLoopbackHost("127.0.0.1"))
        assertTrue(EndpointPolicy.isLoopbackHost("localhost"))
        assertTrue(EndpointPolicy.isLoopbackHost("LOCALHOST"))
        assertTrue(EndpointPolicy.isLoopbackHost("::1"))
        assertTrue(EndpointPolicy.isLoopbackHost("[::1]"))
        assertTrue(EndpointPolicy.isLoopbackHost("10.0.2.2"))

        assertFalse(EndpointPolicy.isLoopbackHost("127.0.0.1.attacker.example"))
        assertFalse(EndpointPolicy.isLoopbackHost("localhost.attacker.example"))
        assertFalse(EndpointPolicy.isLoopbackHost("10.0.2.2.attacker.example"))
        assertFalse(EndpointPolicy.isLoopbackHost("login.osgrid.org"))
        assertFalse(EndpointPolicy.isLoopbackHost(""))
        assertFalse(EndpointPolicy.isLoopbackHost(null))
    }

    @Test
    fun redirectHopValidatorBlocksHttpsDowngradesAndCrossOriginPost() {
        val httpsOrigin = URI("https://login.example.org/cgi-bin/login.cgi")

        // HTTPS -> HTTP downgrade blocked for GET and POST
        assertThrows(EndpointBlockedException::class.java) {
            EndpointPolicy.ALLOW_LOCAL.validateRedirectHop("GET", httpsOrigin, "http://login.example.org/next")
        }
        assertThrows(EndpointBlockedException::class.java) {
            EndpointPolicy.ALLOW_LOCAL.validateRedirectHop("POST", httpsOrigin, "http://login.example.org/next")
        }

        // Cross-host POST redirect blocked even over HTTPS
        assertThrows(EndpointBlockedException::class.java) {
            EndpointPolicy.ALLOW_LOCAL.validateRedirectHop("POST", httpsOrigin, "https://other.example.org/next")
        }

        // All state-changing HTTP mutation methods enforce same-origin redirect rules
        val mutationMethods = listOf("POST", "PUT", "PATCH", "DELETE", "MOVE", "COPY")
        for (method in mutationMethods) {
            assertTrue("Expected $method to be state-changing", EndpointPolicy.isStateChangingMethod(method))
            assertTrue("Expected ${method.lowercase()} to be state-changing", EndpointPolicy.isStateChangingMethod(method.lowercase()))
            val _ = assertThrows("Expected HTTPS->HTTP downgrade block for $method", EndpointBlockedException::class.java) {
                val _ = EndpointPolicy.ALLOW_LOCAL.validateRedirectHop(method, httpsOrigin, "http://login.example.org/next")
            }
            val crossHostEx = assertThrows("Expected cross-host block for $method", EndpointBlockedException::class.java) {
                val _ = EndpointPolicy.ALLOW_LOCAL.validateRedirectHop(method, httpsOrigin, "https://other.example.org/next")
            }
            assertTrue(
                "Expected exception message to mention $method, got ${crossHostEx.message}",
                crossHostEx.message.orEmpty().contains(method),
            )
            // Even when allowHttpsDowngrade is true (e.g. custom grid allowCleartextCaps opt-in),
            // HTTPS -> HTTP redirects for state-changing methods must still fail the same-origin check.
            val _ = assertThrows("Expected HTTPS->HTTP block with allowHttpsDowngrade for $method", EndpointBlockedException::class.java) {
                val _ = EndpointPolicy.ALLOW_LOCAL.validateRedirectUri(
                    method = method,
                    currentUri = httpsOrigin,
                    locationHeader = "http://login.example.org/next",
                    allowHttpsDowngrade = true,
                )
            }
        }
        assertFalse(EndpointPolicy.isStateChangingMethod("GET"))
        assertFalse(EndpointPolicy.isStateChangingMethod("HEAD"))
        val allowedGetDowngrade = EndpointPolicy.ALLOW_LOCAL.validateRedirectUri(
            method = "GET",
            currentUri = httpsOrigin,
            locationHeader = "http://login.example.org/next",
            allowHttpsDowngrade = true,
        )
        assertEquals(URI("http://login.example.org/next"), allowedGetDowngrade)

        // Redirect to loopback blocked under PUBLIC_ONLY
        assertThrows(EndpointBlockedException::class.java) {
            EndpointPolicy.PUBLIC_ONLY.validateRedirectHop("GET", httpsOrigin, "https://127.0.0.1/secret")
        }

        // Redirect containing userinfo blocked
        assertThrows(EndpointBlockedException::class.java) {
            EndpointPolicy.ALLOW_LOCAL.validateRedirectHop("GET", httpsOrigin, "https://user:pass@login.example.org/next")
        }
    }

    @Test
    fun defaultTransportsAndViewerSessionProduceZeroLocalHits() = runBlocking {
        val localServiceHttpLog = CopyOnWriteArrayList<String>()
        val localServiceUdpInfo = AtomicReference<String?>(null)

        val localHttp = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        localHttp.createContext("/") { ex ->
            val query = ex.requestURI.rawQuery?.let { "?$it" }.orEmpty()
            localServiceHttpLog += "${ex.requestMethod} ${ex.requestURI.path}$query"
            val body = """{"id":"local-hit"}""".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        localHttp.start()
        val localHttpPort = localHttp.address.port

        val redirector = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        redirector.createContext("/redirect-urlconn") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$localHttpPort/local-urlconn?check=urlhttp")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        redirector.start()
        val redirectorPort = redirector.address.port

        val localUdp = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }
        val localUdpPort = localUdp.localPort
        val udpListener = Thread {
            val buf = ByteArray(2048)
            while (!localUdp.isClosed) {
                try {
                    val dp = DatagramPacket(buf, buf.size)
                    localUdp.receive(dp)
                    localServiceUdpInfo.set("UDP ${dp.length} bytes from ${dp.address.hostAddress}:${dp.port}")
                } catch (_: IOException) {
                    if (localUdp.isClosed) break
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val scope = liveIoTestScope()
        try {
            // 1. Default UrlConnectionHttp blocks direct GET, 302 redirect, and WebDAV MOVE/PATCH to 127.0.0.1
            val defaultHttp = UrlConnectionHttp()
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { defaultHttp.get("http://127.0.0.1:$redirectorPort/redirect-urlconn") }
            }
            val ais = AisClient(HttpAisTransport(defaultHttp), "http://127.0.0.1:$localHttpPort/local-ais")
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { ais.moveCategory("folder-a", "folder-b") }
            }
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { ais.renameFolder("folder-a", "Renamed") }
            }

            // 2. Caps.fetch under default PUBLIC_ONLY filters out local capability URLs
            val fakeSeedHttp = FakeHttp { _, _ ->
                val xml = Llsd.toXml(
                    mapOf(
                        "ExtEnvironment" to "http://127.0.0.1:$localHttpPort/local-env",
                        "InventoryAPIv3" to "http://127.0.0.1:$localHttpPort/local-ais",
                        "GetTexture" to "https://asset-cdn.example.org/textures",
                    ),
                )
                HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
            }
            val filteredCaps = Caps.fetch(fakeSeedHttp, "https://sim.example.org:12043/cap/seed")
            assertNull(filteredCaps["ExtEnvironment"])
            assertNull(filteredCaps["InventoryAPIv3"])
            assertEquals("https://asset-cdn.example.org/textures", filteredCaps["GetTexture"])

            // 3. Default Circuit.to and ViewerSession block local UDP targets without sending UseCircuitCode
            assertThrows(EndpointBlockedException::class.java) {
                Circuit.to(scope, "127.0.0.1", localUdpPort)
            }
            assertThrows(EndpointBlockedException::class.java) {
                Circuit.to(scope, "10.0.2.2", localUdpPort)
            }

            val defaultSession = ViewerSession(defaultHttp, scope)
            val maliciousLogin = LoginResult(
                agentId = UUID.randomUUID().toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 777777,
                simIp = "127.0.0.1",
                simPort = localUdpPort,
                seedCapability = "http://127.0.0.1:$localHttpPort/seed",
                firstName = "Test",
                lastName = "Resident",
                regionX = 1000,
                regionY = 1000,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            )
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { defaultSession.connect(maliciousLogin) }
            }

            // EnableSimulator event targeting 127.0.0.1 must never send UseCircuitCode
            defaultSession.onEvent(
                SimEvent(
                    "EnableSimulator",
                    mapOf(
                        "SimulatorInfo" to listOf(
                            mapOf(
                                "IP" to byteArrayOf(127, 0, 0, 1),
                                "Port" to localUdpPort,
                                "CircuitCode" to 777777,
                            ),
                        ),
                    ),
                ),
            )
            delay(150)

            assertFalse(localServiceHttpLog.contains("GET /local-urlconn?check=urlhttp"))
            assertFalse(localServiceHttpLog.contains("MOVE /local-ais/category/folder-a"))
            assertFalse(localServiceHttpLog.contains("PATCH /local-ais/category/folder-a"))
            assertTrue("Expected zero local HTTP hits, got $localServiceHttpLog", localServiceHttpLog.isEmpty())
            assertNull("Expected zero local UDP hits", localServiceUdpInfo.get())
        } finally {
            scope.cancel()
            localHttp.stop(0)
            redirector.stop(0)
            localUdp.close()
            udpListener.join(500)
        }
    }

    @Test
    fun allBuiltInRemoteGridsUseHttpsAndGridInfoClientRejectsCleartextRemoteUrls() = runBlocking {
        val remotePresets = Grid.ALL.filter { it.key != Grid.LOCAL.key }
        assertTrue(remotePresets.any { it.key == Grid.OSGRID.key })
        assertTrue(remotePresets.any { it.key == Grid.KITELY.key })

        for (grid in remotePresets) {
            val urls = listOf(
                "loginUrl" to grid.loginUrl,
                "splashUrl" to grid.splashUrl,
                "destinationsUrl" to grid.destinationsUrl,
                "searchUrl" to grid.searchUrl,
                "gridInfoUrl" to grid.gridInfoUrl,
                "statusApiUrl" to grid.statusApiUrl,
            )
            for ((field, value) in urls) {
                if (value.isNotBlank()) {
                    assertTrue(
                        "Expected ${grid.key}.$field to use https://, got '$value'",
                        value.startsWith("https://"),
                    )
                }
            }
        }

        // GridInfoClient.fetchLiveInfo must not contact non-loopback http:// endpoints
        val http = FakeHttp { _, _ -> error("HTTP must not be called for cleartext remote grid info URL") }
        val insecureGrid = Grid(
            key = "custom-insecure",
            label = "Insecure Grid",
            loginUrl = "https://grid.example.org/",
            gridInfoUrl = "http://grid.example.org/get_grid_info",
        )
        val liveInfo = GridInfoClient.fetchLiveInfo(http, insecureGrid)
        assertNotNull(liveInfo.error)
        assertTrue(http.requests.isEmpty())
    }

    @Test
    fun publicOnlyPolicyBlocksEmbeddedNonPublicIpv4InIpv6Prefixes() {
        val blockedHosts = listOf(
            // NAT64 well-known prefix (64:ff9b::/96) embedding non-public IPv4
            "64:ff9b::169.254.169.254",
            "64:ff9b::10.0.0.1",
            "64:ff9b::127.0.0.1",
            "64:ff9b::100.64.0.1",
            // NAT64 local-use prefix (64:ff9b:1::/48, RFC 8215)
            "64:ff9b:1::1",
            "64:ff9b:1::93.184.216.34",
            // IPv4-translated prefix (::ffff:0:0:0/96)
            "::ffff:0:127.0.0.1",
            "0:0:0:0:ffff:0:127.0.0.1",
            "::ffff:0:10.0.0.1",
            // IPv4-compatible prefix (::/96)
            "::127.0.0.1",
            "::169.254.169.254",
            "0:0:0:0:0:0:10.0.0.1",
        )
        val redirectOrigin = URI("https://grid.example/cap")

        for (host in blockedHosts) {
            val url = "https://[$host]/test"
            assertThrows("Expected validateUrl to block $url", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateUrl(url, allowUnresolvedHost = true)
            }
            assertThrows("Expected validateRedirectUri to block $url", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateRedirectUri("GET", redirectOrigin, url)
            }
            assertThrows("Expected resolveAndValidate to block $host", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.resolveAndValidate(host)
            }
            assertTrue("Expected isExplicitLocalUrl($url) to be true", EndpointPolicy.isExplicitLocalUrl(url))
            assertTrue(
                "Expected ALLOW_LOCAL to permit $host",
                EndpointPolicy.ALLOW_LOCAL.resolveAndValidate(host).isNotEmpty(),
            )
        }

        // Compressed and expanded IPv4-mapped IPv6 literals (::ffff:0:0/96) must remain blocked
        val mappedVariants = listOf(
            "::ffff:93.184.216.34",
            "0:0::ffff:93.184.216.34",
            "::0:ffff:93.184.216.34",
            "00:00:00:00:00:ffff:127.0.0.1",
            "0000:0000:0000:0000:0000:FFFF:5db8:d822",
        )
        for (host in mappedVariants) {
            val url = "https://[$host]/test"
            assertThrows("Expected validateUrl to block mapped literal $url", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateUrl(url, allowUnresolvedHost = true)
            }
            assertThrows("Expected validateRedirectUri to block mapped literal $url", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateRedirectUri("GET", redirectOrigin, url)
            }
        }

        // Ambiguous leading-zero octets in embedded IPv4-in-IPv6 literals must be rejected fail-closed
        val ambiguousEmbeddedIpv4Hosts = listOf(
            "::ffff:0177.0.0.1",
            "64:ff9b::0177.0.0.1",
            "64:ff9b::093.184.216.34",
        )
        for (host in ambiguousEmbeddedIpv4Hosts) {
            val httpUrl = "http://[$host]/stream"
            val httpsUrl = "https://[$host]/stream"
            assertNull("Expected parseIpv6LiteralBytes to reject ambiguous literal $host", EndpointPolicy.parseIpv6LiteralBytes(host))
            assertThrows("Expected validateHostLiteral to block ambiguous literal $host", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateHostLiteral(host)
            }
            assertThrows("Expected validateUrl to block ambiguous literal $httpUrl", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateUrl(httpUrl, allowUnresolvedHost = true)
            }
            assertThrows("Expected validateRedirectUri to block ambiguous literal $httpsUrl", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.validateRedirectUri("GET", redirectOrigin, httpsUrl)
            }
            assertThrows("Expected resolveAndValidate to block ambiguous literal $host", EndpointBlockedException::class.java) {
                EndpointPolicy.PUBLIC_ONLY.resolveAndValidate(host)
            }
        }

        // Raw 16-byte AAAA DNS responses carrying embedded non-public IPv4 or local-use NAT64 must be blocked
        val rawBlockedAddresses = listOf(
            // 64:ff9b::169.254.169.254
            byteArrayOf(0x00, 0x64, 0xFF.toByte(), 0x9B.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()),
            // 64:ff9b::10.0.0.1
            byteArrayOf(0x00, 0x64, 0xFF.toByte(), 0x9B.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 10, 0, 0, 1),
            // 64:ff9b:1::1
            byteArrayOf(0x00, 0x64, 0xFF.toByte(), 0x9B.toByte(), 0x00, 0x01, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
            // 0:0:0:0:ffff:0:127.0.0.1 (::ffff:0:127.0.0.1)
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0, 0, 127, 0, 0, 1),
            // ::127.0.0.1
            byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 127, 0, 0, 1),
        )
        for (rawBytes in rawBlockedAddresses) {
            val addr = InetAddress.getByAddress("evil.example", rawBytes)
            assertTrue("Expected isDisallowedPublicAddress to reject ${addr.hostAddress}", EndpointPolicy.isDisallowedPublicAddress(addr))
            assertFalse("Expected StreamUrlResolver.isPublicAddress to reject ${addr.hostAddress}", StreamUrlResolver.isPublicAddress(addr))

            val mockedPolicy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(addr) }
            assertThrows(EndpointBlockedException::class.java) {
                mockedPolicy.resolveAndValidate("evil.example")
            }
            assertThrows(EndpointBlockedException::class.java) {
                mockedPolicy.validateUrl("https://evil.example/cap")
            }
        }

        // Control: global IPv6 and public NAT64 addresses remain permitted under PUBLIC_ONLY
        val allowedHosts = listOf(
            "2606:4700:4700::1111",
            "64:ff9b::93.184.216.34",
            "64:ff9b::1.1.1.1",
        )
        for (host in allowedHosts) {
            val url = "https://[$host]/test"
            val uri = EndpointPolicy.PUBLIC_ONLY.validateUrl(url, allowUnresolvedHost = true)
            assertEquals("[$host]", uri.host)
            val redirectUri = EndpointPolicy.PUBLIC_ONLY.validateRedirectUri("GET", redirectOrigin, url)
            assertEquals("[$host]", redirectUri.host)
            val resolved = EndpointPolicy.PUBLIC_ONLY.resolveAndValidate(host)
            assertTrue(resolved.isNotEmpty())
            assertFalse(EndpointPolicy.isDisallowedPublicAddress(resolved.first()))
            assertTrue(StreamUrlResolver.isPublicAddress(resolved.first()))
            assertFalse(EndpointPolicy.isExplicitLocalUrl(url))
        }
    }

    @Test
    fun trustedGridHostMayResolveToPrivateProxyAddressOverHttpsOnly() {
        // Cloud device farms / split-DNS networks resolve public hostnames to
        // RFC 1918 proxy addresses (observed: login.agni.lindenlab.com ->
        // 10.20.13.21 on a Revyl cloud device, which blocked SL login outright).
        val proxy = InetAddress.getByAddress(byteArrayOf(10, 20, 13, 21))
        val policy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }

        assertTrue(
            policy.resolveAndValidate("login.agni.lindenlab.com", allowTrustedGridPrivateProxy = true).isNotEmpty(),
        )
        assertTrue(
            policy.resolveAndValidate("sim1234.agni.lindenlab.com", allowTrustedGridPrivateProxy = true).isNotEmpty(),
        )
        assertTrue(policy.validateUrl("https://login.agni.lindenlab.com/cgi-bin/login.cgi").host != null)

        // Cleartext HTTP must not opt into the trusted-grid private-proxy exception.
        assertThrows(EndpointBlockedException::class.java) {
            policy.validateUrl("http://login.agni.lindenlab.com/cgi-bin/login.cgi")
        }

        // Every other host, and suffix-spoofed lookalikes, stay blocked even with HTTPS opt-in.
        for (host in listOf("evil.example", "login.agni.lindenlab.com.evil.example", "notlindenlab.com")) {
            assertThrows(
                "Expected resolveAndValidate to block $host",
                EndpointBlockedException::class.java,
            ) {
                policy.resolveAndValidate(host, allowTrustedGridPrivateProxy = true)
            }
        }

        // Loopback is never excused, even for a trusted grid hostname over HTTPS.
        val loopbackPolicy = EndpointPolicy.withResolver(allowsLocal = false) {
            listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
        }
        assertThrows(EndpointBlockedException::class.java) {
            loopbackPolicy.resolveAndValidate("login.agni.lindenlab.com", allowTrustedGridPrivateProxy = true)
        }
    }

    @Test
    fun unverifiedTlsDoesNotQualifyForTrustedGridPrivateProxy() {
        val host = "login.agni.lindenlab.com"
        val url = "https://$host/cgi-bin/login.cgi"
        val proxyAddresses = listOf(
            InetAddress.getByAddress(byteArrayOf(10, 20, 13, 21)),
            InetAddress.getByAddress(byteArrayOf(100, 64, 1, 10)),
            InetAddress.getByName("fd00::1"),
        )
        for (proxy in proxyAddresses) {
            val insecurePolicy = EndpointPolicy.withResolver(
                allowsLocal = false,
                allowInsecureTls = true,
            ) { listOf(proxy) }
            assertThrows(EndpointBlockedException::class.java) {
                insecurePolicy.validateAddress(proxy, host, allowTrustedGridPrivateProxy = true)
            }
            assertThrows(EndpointBlockedException::class.java) {
                insecurePolicy.resolveAndValidate(host, allowTrustedGridPrivateProxy = true)
            }
            assertThrows(EndpointBlockedException::class.java) {
                insecurePolicy.validateUrl(url)
            }
            assertThrows(EndpointBlockedException::class.java) {
                insecurePolicy.validateRedirectHop("GET", URI(url), "/next")
            }

            // A user explicitly allowing local grid endpoints does not need the
            // trusted-grid proxy exception.
            val localPolicy = EndpointPolicy.withResolver(
                allowsLocal = true,
                allowInsecureTls = true,
            ) { listOf(proxy) }
            assertEquals(listOf(proxy), localPolicy.resolveAndValidate(host, allowTrustedGridPrivateProxy = true))
            assertEquals(host, localPolicy.validateUrl(url).host)

            val verifiedPolicy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }
            assertEquals(listOf(proxy), verifiedPolicy.resolveAndValidate(host, allowTrustedGridPrivateProxy = true))
        }
    }

    @Test
    fun trustedGridHostResolvingToEmulatorLoopback10022IsRejected() {
        val emulatorLoopback = InetAddress.getByAddress(byteArrayOf(10, 0, 2, 2))
        val policy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(emulatorLoopback) }

        assertThrows(EndpointBlockedException::class.java) {
            policy.validateAddress(
                emulatorLoopback,
                "login.agni.lindenlab.com",
                allowTrustedGridPrivateProxy = true,
            )
        }
        assertThrows(EndpointBlockedException::class.java) {
            policy.resolveAndValidate("login.agni.lindenlab.com", allowTrustedGridPrivateProxy = true)
        }
        assertThrows(EndpointBlockedException::class.java) {
            policy.validateUrl("https://login.agni.lindenlab.com/cgi-bin/login.cgi")
        }
        val redirectFailure = assertThrows(LoginFailure::class.java) {
            LoginClient.validateLoginRedirectTarget(
                initialUrl = "https://login.agni.lindenlab.com/cgi-bin/login.cgi",
                candidateUrl = "https://login.agni.lindenlab.com/cgi-bin/login-next.cgi",
                endpointPolicy = policy,
            )
        }
        assertEquals("redirect_blocked", redirectFailure.code)
    }

    @Test
    fun udpAndDefaultValidateAddressRejectPrivateIpsEvenForTrustedGridHostnames() {
        val proxyBytes = byteArrayOf(10, 20, 13, 21)
        val proxy = InetAddress.getByAddress(proxyBytes)
        val policy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }

        // Default validateAddress and resolveAndValidate (without HTTPS opt-in) must reject private IPs.
        assertThrows(EndpointBlockedException::class.java) {
            policy.validateAddress(proxy, "login.agni.lindenlab.com")
        }
        assertThrows(EndpointBlockedException::class.java) {
            policy.validateAddress(proxy, "sim1234.agni.lindenlab.com")
        }
        assertThrows(EndpointBlockedException::class.java) {
            policy.resolveAndValidate("login.agni.lindenlab.com")
        }
        assertThrows(EndpointBlockedException::class.java) {
            policy.resolveAndValidate("sim1234.agni.lindenlab.com")
        }

        // Plain-UDP Circuit must reject private proxy IPs even when the remote hostname is a trusted grid host.
        val scope = liveIoTestScope()
        try {
            assertThrows(EndpointBlockedException::class.java) {
                Circuit.to(scope, "sim1234.agni.lindenlab.com", 13000, endpointPolicy = policy)
            }
            val trustedHostPrivateAddr = InetAddress.getByAddress("sim1234.agni.lindenlab.com", proxyBytes)
            assertThrows(EndpointBlockedException::class.java) {
                Circuit(
                    scope = scope,
                    remote = InetSocketAddress(trustedHostPrivateAddr, 13000),
                    endpointPolicy = policy,
                )
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loginIndeterminateRedirectAllowsTrustedGridPrivateProxyAndBlocksUntrustedHost() = runBlocking {
        val proxy = InetAddress.getByAddress(byteArrayOf(10, 10, 0, 5))
        val proxyPolicy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }

        val agniInitial = "https://login.agni.lindenlab.com/cgi-bin/login.cgi"
        val agniNext = "https://login.agni.lindenlab.com/cgi-bin/login-step2.cgi"
        assertEquals(
            agniNext,
            LoginClient.validateLoginRedirectTarget(
                initialUrl = agniInitial,
                candidateUrl = agniNext,
                endpointPolicy = proxyPolicy,
            ),
        )

        val untrustedErr = assertThrows(LoginFailure::class.java) {
            LoginClient.validateLoginRedirectTarget(
                initialUrl = "https://login.example.org/cgi-bin/login.cgi",
                candidateUrl = "https://login2.example.org/cgi-bin/login-step2.cgi",
                endpointPolicy = proxyPolicy,
            )
        }
        assertEquals("redirect_blocked", untrustedErr.code)

        // End-to-end indeterminate next_url login flow: trusted grid host resolving to 10.10.0.5 succeeds.
        val agniSuccessXml =
            """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                <member><name>login</name><value><string>true</string></value></member>
                <member><name>agent_id</name><value><string>11111111-2222-3333-4444-555555555555</string></value></member>
                <member><name>session_id</name><value><string>aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee</string></value></member>
                <member><name>secure_session_id</name><value><string>ffffffff-1111-2222-3333-444444444444</string></value></member>
                <member><name>circuit_code</name><value><i4>42</i4></value></member>
                <member><name>sim_ip</name><value><string>216.82.51.10</string></value></member>
                <member><name>sim_port</name><value><i4>13000</i4></value></member>
                <member><name>seed_capability</name><value><string>https://sim1234.agni.lindenlab.com:12043/cap/seed</string></value></member>
                <member><name>first_name</name><value><string>"Proxy"</string></value></member>
                <member><name>last_name</name><value><string>Resident</string></value></member>
                <member><name>region_x</name><value><i4>256000</i4></value></member>
                <member><name>region_y</name><value><i4>256000</i4></value></member>
            </struct></value></param></params></methodResponse>"""
        val agniRedirectXml =
            """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                <member><name>login</name><value><string>indeterminate</string></value></member>
                <member><name>next_url</name><value><string>$agniNext</string></value></member>
            </struct></value></param></params></methodResponse>"""
        var agniCallCount = 0
        val agniHttp = FakeHttp { _, _ ->
            agniCallCount++
            val xml = if (agniCallCount == 1) agniRedirectXml else agniSuccessXml
            HttpResponse(200, xml.toByteArray(Charsets.UTF_8))
        }
        val agniResult = LoginClient.login(
            http = agniHttp,
            req = LoginRequest(Grid.AGNI, "Proxy Resident", "secret", deviceId = "proxy-test"),
            endpointPolicy = proxyPolicy,
        )
        assertEquals(2, agniCallCount)
        assertEquals(42, agniResult.circuitCode)
        assertEquals(agniNext, agniHttp.requests[1].first)

        // End-to-end indeterminate next_url login flow: untrusted host resolving to 10.10.0.5 returns redirect_blocked.
        val untrustedGrid = Grid(
            key = "untrusted-grid",
            label = "Untrusted Grid",
            loginUrl = "https://login.example.org/cgi-bin/login.cgi",
        )
        val untrustedRedirectXml =
            """<?xml version="1.0"?><methodResponse><params><param><value><struct>
                <member><name>login</name><value><string>indeterminate</string></value></member>
                <member><name>next_url</name><value><string>https://login2.example.org/cgi-bin/login-step2.cgi</string></value></member>
            </struct></value></param></params></methodResponse>"""
        val untrustedHttp = FakeHttp { _, _ ->
            HttpResponse(200, untrustedRedirectXml.toByteArray(Charsets.UTF_8))
        }
        val blockedFailure = assertThrows(LoginFailure::class.java) {
            runBlocking {
                LoginClient.login(
                    http = untrustedHttp,
                    req = LoginRequest(untrustedGrid, "Proxy Resident", "secret", deviceId = "proxy-test"),
                    endpointPolicy = proxyPolicy,
                )
            }
        }
        assertEquals("redirect_blocked", blockedFailure.code)
        assertEquals(1, untrustedHttp.requests.size)
    }

    @Test
    fun trustedGridDomainsRegistryAndIsTrustedGridHostMatchOfficialSuffixesOnly() {
        assertEquals(
            setOf("lindenlab.com", "secondlife.com", "secondlife.io", "secondlifegrid.net"),
            TrustedGridDomains.DOMAINS,
        )

        val trustedHosts = listOf(
            "lindenlab.com",
            "login.agni.lindenlab.com",
            "secondlife.com",
            "viewer-splash.secondlife.com",
            "secondlife.io",
            "simhost-0a1b2c3d.agni.secondlife.io",
            "simhost-99.aditi.secondlife.io",
            "SIMHOST-1.AGNI.SECONDLIFE.IO.",
            "secondlifegrid.net",
            "status.secondlifegrid.net",
        )
        for (host in trustedHosts) {
            assertTrue("Expected trusted host: $host", EndpointPolicy.isTrustedGridHost(host))
        }

        val untrustedHosts = listOf(
            null,
            "",
            "   ",
            ".secondlife.io",
            "sim..secondlife.io",
            "evilsecondlife.io",
            "simhost.agni.secondlife.io.evil.example",
            "notsecondlifegrid.net",
            "status.secondlifegrid.net.evil.example",
            "notlindenlab.com",
            "secondlife.com.attacker.test",
            "osgrid.org",
        )
        for (host in untrustedHosts) {
            assertFalse("Expected untrusted host: $host", EndpointPolicy.isTrustedGridHost(host))
        }
    }

    @Test
    fun capsFetchWithFeaturesAcceptsSecondLifeIoOverPrivateProxyRangesUnderPublicOnly() = runBlocking {
        val proxyAddresses = listOf(
            InetAddress.getByAddress(byteArrayOf(10, 20, 13, 21)), // RFC 1918
            InetAddress.getByAddress(byteArrayOf(100, 64, 1, 10)), // CGNAT
            InetAddress.getByName("fd00::1"), // ULA IPv6
        )

        for (proxy in proxyAddresses) {
            val policy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }
            val seedCapabilities = mapOf(
                "EventQueueGet" to "https://simhost-01.agni.secondlife.io:12043/cap/eq",
                "GetTexture" to "https://simhost-01.agni.secondlife.io:12043/cap/tex",
                "ViewerAsset" to "https://simhost-02.aditi.secondlife.io:12043/cap/asset",
                "GetMesh2" to "https://simhost-02.aditi.secondlife.io:12043/cap/mesh2",
                "GridStatus" to "https://status.secondlifegrid.net/api/v2/summary.json",
                "CleartextCap" to "http://simhost-01.agni.secondlife.io:12043/cap/cleartext",
                "SpoofedCap" to "https://simhost.agni.secondlife.io.evil.example/cap/evil",
                "PrefixSpoofedCap" to "https://evilsecondlife.io/cap/evil",
            )
            val http = FakeHttp { _, _ ->
                HttpResponse(200, Llsd.toXml(seedCapabilities).toByteArray(Charsets.UTF_8))
            }

            val result = Caps.fetchWithFeatures(
                http = http,
                seedUrl = "https://simhost-01.agni.secondlife.io:12043/cap/seed",
                endpointPolicy = policy,
            )

            assertEquals(
                "https://simhost-01.agni.secondlife.io:12043/cap/eq",
                result.caps["EventQueueGet"],
            )
            assertEquals(
                "https://simhost-01.agni.secondlife.io:12043/cap/tex",
                result.caps["GetTexture"],
            )
            assertEquals(
                "https://simhost-02.aditi.secondlife.io:12043/cap/asset",
                result.caps["ViewerAsset"],
            )
            assertEquals(
                "https://simhost-02.aditi.secondlife.io:12043/cap/mesh2",
                result.caps["GetMesh2"],
            )
            assertEquals(
                "https://status.secondlifegrid.net/api/v2/summary.json",
                result.caps["GridStatus"],
            )
            assertNull("Cleartext HTTP cap must be dropped for $proxy", result.caps["CleartextCap"])
            assertNull("Suffix-spoofed cap must be dropped for $proxy", result.caps["SpoofedCap"])
            assertNull("Prefix-spoofed cap must be dropped for $proxy", result.caps["PrefixSpoofedCap"])
        }
    }

    @Test
    fun parcelMediaUrlBlocksCleartextHttpForAllTrustedLindenLabDomains() {
        val blockedCleartextUrls = listOf(
            "http://lindenlab.com/stream.mp3",
            "http://login.agni.lindenlab.com/stream.mp3",
            "http://secondlife.com/stream.mp3",
            "http://media.secondlife.com/stream.mp3",
            "http://secondlife.io/stream.mp3",
            "http://simhost-123.agni.secondlife.io/media",
            "http://secondlifegrid.net/stream.mp3",
            "http://status.secondlifegrid.net/stream.mp3",
        )
        for (url in blockedCleartextUrls) {
            assertFalse("Expected cleartext parcel media to be blocked for $url", EndpointPolicy.isParcelMediaUrlAllowed(url))
        }

        val allowedUrls = listOf(
            "https://simhost-123.agni.secondlife.io/media",
            "https://status.secondlifegrid.net/stream.mp3",
            "http://stream.example.org/radio.mp3",
            "http://evilsecondlife.io/radio.mp3",
        )
        for (url in allowedUrls) {
            assertTrue("Expected parcel media URL to be allowed: $url", EndpointPolicy.isParcelMediaUrlAllowed(url))
        }
    }

    @Test
    fun strictHttpsOrLoopbackEnforcedAcrossSetupMetadataAndLogin() = runBlocking {
        // Loopback hosts remain allowed over HTTP; remote and RFC 1918 LAN hosts require HTTPS.
        for (allowed in listOf(
            "https://grid.example.com/",
            "https://192.168.1.42:9000/login",
            "http://localhost:9000/login",
            "http://127.0.0.1:9000/login",
            "http://[::1]:9000/login",
            "http://10.0.2.2:9000/login",
        )) {
            assertNotNull(EndpointPolicy.requireHttpsOrLoopback(allowed))
        }

        val noOpHttp = FakeHttp { _, _ -> error("No network call allowed for non-loopback cleartext HTTP") }
        for (blocked in listOf(
            "http://grid.example.com/",
            "http://192.168.1.42:9000/login",
            "http://10.0.0.5:8002/",
            "http://172.16.0.10:8002/",
        )) {
            val policyErr = assertThrows("Expected requireHttpsOrLoopback to reject $blocked", IllegalArgumentException::class.java) {
                val _ = EndpointPolicy.requireHttpsOrLoopback(blocked)
            }
            assertTrue(policyErr.message.orEmpty().contains("HTTPS", ignoreCase = true))
            assertTrue(policyErr.message.orEmpty().contains("tunnel", ignoreCase = true))

            assertThrows("Expected resolveCustomGrid to reject $blocked", IllegalArgumentException::class.java) {
                runBlocking { LoginClient.resolveCustomGrid(noOpHttp, blocked) }
            }

            val cleartextGrid = Grid(
                key = "custom-lan-cleartext",
                label = "LAN Cleartext",
                loginUrl = blocked,
                gridInfoUrl = blocked,
            )
            val liveInfo = GridInfoClient.fetchLiveInfo(noOpHttp, cleartextGrid)
            assertNotNull("Expected GridInfoClient.fetchLiveInfo to return error for $blocked", liveInfo.error)
            assertTrue(liveInfo.error.orEmpty().contains("HTTPS", ignoreCase = true))

            assertThrows("Expected LoginClient.login to reject $blocked", IllegalArgumentException::class.java) {
                runBlocking {
                    LoginClient.login(
                        http = noOpHttp,
                        req = LoginRequest(cleartextGrid, "Test Resident", "secret", deviceId = "dev-strict"),
                    )
                }
            }
        }
        assertTrue("Zero HTTP requests may leave device for non-loopback cleartext URLs", noOpHttp.requests.isEmpty())
    }

    @Test
    fun tlsFingerprintNormalizationAndDecodingHandleValidAndMalformedInputs() {
        val expectedBytes = ByteArray(32) { idx -> (idx * 8 + (idx % 8)).toByte() }
        val bareLower = expectedBytes.toHexString()
        val bareUpper = bareLower.uppercase()
        val bareMixed = bareLower.mapIndexed { idx, ch -> if (idx % 2 == 0) ch.uppercaseChar() else ch }.joinToString("")
        val expectedCanonical = expectedBytes.toHexString(
            HexFormat {
                upperCase = true
                bytes.byteSeparator = ":"
            },
        )
        val colonLower = expectedCanonical.lowercase()
        val colonMixed = expectedCanonical.split(":").mapIndexed { idx, pair ->
            if (idx % 2 == 0) pair.lowercase() else pair
        }.joinToString(":")

        for (valid in listOf(
            bareLower,
            bareUpper,
            bareMixed,
            "  $bareLower\t\n",
            expectedCanonical,
            colonLower,
            colonMixed,
            " \t$colonLower ",
        )) {
            assertEquals("Expected canonical fingerprint for '$valid'", expectedCanonical, EndpointPolicy.normalizeTlsFingerprint(valid))
            assertArrayEquals("Expected decoded 32-byte digest for '$valid'", expectedBytes, EndpointPolicy.decodeTlsFingerprintBytes(valid))
        }

        val invalidInputs = listOf(
            null,
            "",
            "   \t\n  ",
            bareLower.dropLast(1), // 63 chars
            bareLower + "0", // 65 chars
            bareLower.dropLast(2) + "zz", // non-hex bare
            expectedCanonical.dropLast(3), // 31 colon segments
            "$expectedCanonical:00", // 33 colon segments
            ":$expectedCanonical", // leading colon
            "$expectedCanonical:", // trailing colon
            expectedCanonical.replaceFirst(":", "::"), // empty segment
            expectedCanonical.replaceFirst(":", ""), // 4-char segment
            expectedCanonical.replaceFirst(expectedCanonical.substring(0, 2), "A"), // 1-char segment
            expectedCanonical.replaceFirst(expectedCanonical.substring(0, 2), "GG"), // non-hex colon segment
            "sha256:$bareLower", // prefix not allowed
            bareLower.replaceRange(4, 5, " "), // internal whitespace
        )
        for (invalid in invalidInputs) {
            assertNull("Expected normalizeTlsFingerprint to reject '$invalid'", EndpointPolicy.normalizeTlsFingerprint(invalid))
            assertNull("Expected decodeTlsFingerprintBytes to reject '$invalid'", EndpointPolicy.decodeTlsFingerprintBytes(invalid))
        }
    }

    @Test
    fun effectivePortAndPostRedirectPortValidationEnforceSameOriginAndDefaultProxyUpgrades() {
        assertEquals(80, EndpointPolicy.effectivePort(URI("http://grid.example.org/cap")))
        assertEquals(80, EndpointPolicy.effectivePort(URI("http://grid.example.org:80/cap")))
        assertEquals(443, EndpointPolicy.effectivePort(URI("https://grid.example.org/cap")))
        assertEquals(443, EndpointPolicy.effectivePort(URI("https://grid.example.org:443/cap")))
        assertEquals(12043, EndpointPolicy.effectivePort(URI("https://grid.example.org:12043/cap")))
        assertEquals(9000, EndpointPolicy.effectivePort(URI("http://grid.example.org:9000/cap")))
        assertEquals(-1, EndpointPolicy.effectivePort(URI("ftp://grid.example.org/file")))

        val policy = EndpointPolicy.PUBLIC_ONLY

        // Same-host cross-port POST redirects must be blocked
        val blockedPostRedirects = listOf(
            URI("https://sim.example.org/cap/a") to "https://sim.example.org:8443/cap/b",
            URI("https://sim.example.org:12043/cap/a") to "https://sim.example.org:12044/cap/b",
            URI("https://sim.example.org:12043/cap/a") to "https://sim.example.org/cap/b",
            URI("http://sim.example.org:9000/cap/a") to "http://sim.example.org:9001/cap/b",
            URI("http://sim.example.org/cap/a") to "http://sim.example.org:8080/cap/b",
            // Non-standard port http -> https upgrades must be blocked
            URI("http://sim.example.org:9000/cap/a") to "https://sim.example.org/cap/b",
            URI("http://sim.example.org:9000/cap/a") to "https://sim.example.org:8443/cap/b",
            URI("http://sim.example.org/cap/a") to "https://sim.example.org:8443/cap/b",
        )
        for ((origin, location) in blockedPostRedirects) {
            assertThrows(
                "Expected POST redirect from $origin to $location to be blocked",
                EndpointBlockedException::class.java,
            ) {
                val _ = policy.validateRedirectUri("POST", origin, location)
            }
        }

        // Same-host cross-port and cross-scheme redirects must be blocked for all mutation methods
        val additionalMutationMethods = listOf("PUT", "PATCH", "DELETE", "MOVE", "COPY")
        for (method in additionalMutationMethods) {
            for ((origin, location) in blockedPostRedirects) {
                val ex = assertThrows(
                    "Expected $method redirect from $origin to $location to be blocked",
                    EndpointBlockedException::class.java,
                ) {
                    val _ = policy.validateRedirectUri(method, origin, location)
                }
                assertTrue(
                    "Expected blocked $method message to include $method, got ${ex.message}",
                    ex.message.orEmpty().contains(method),
                )
            }
        }

        // Implicit/explicit default ports, matching explicit ports, and http:80 -> https:443 upgrades are permitted
        val allowedPostRedirects = listOf(
            URI("https://sim.example.org/cap/a") to "https://sim.example.org:443/cap/b",
            URI("https://sim.example.org:443/cap/a") to "https://sim.example.org/cap/b",
            URI("http://sim.example.org/cap/a") to "http://sim.example.org:80/cap/b",
            URI("https://sim.example.org:12043/cap/a") to "https://sim.example.org:12043/cap/b",
            URI("http://sim.example.org/cap/a") to "https://sim.example.org/cap/b",
            URI("http://sim.example.org:80/cap/a") to "https://sim.example.org:443/cap/b",
            URI("http://sim.example.org:9000/cap/a") to "https://sim.example.org:9000/cap/b",
        )
        for ((origin, location) in allowedPostRedirects) {
            val resolved = policy.validateRedirectUri("POST", origin, location)
            assertEquals("Expected POST redirect from $origin to $location to resolve", URI(location), resolved)
        }
        for (method in additionalMutationMethods) {
            for ((origin, location) in allowedPostRedirects) {
                val resolved = policy.validateRedirectUri(method, origin, location)
                assertEquals("Expected $method redirect from $origin to $location to resolve", URI(location), resolved)
            }
        }

        // Cross-port GET and HEAD redirects remain permitted
        val getCrossPortHttps = policy.validateRedirectUri(
            "GET",
            URI("https://sim.example.org/asset/1"),
            "https://sim.example.org:8443/asset/2",
        )
        assertEquals(8443, EndpointPolicy.effectivePort(getCrossPortHttps))

        val headCrossPortHttps = policy.validateRedirectUri(
            "HEAD",
            URI("https://sim.example.org/asset/1"),
            "https://sim.example.org:8443/asset/2",
        )
        assertEquals(8443, EndpointPolicy.effectivePort(headCrossPortHttps))

        val getCrossPortHttp = policy.validateRedirectUri(
            "GET",
            URI("http://sim.example.org:9000/asset/1"),
            "http://sim.example.org:9001/asset/2",
        )
        assertEquals(9001, EndpointPolicy.effectivePort(getCrossPortHttp))
    }
}
