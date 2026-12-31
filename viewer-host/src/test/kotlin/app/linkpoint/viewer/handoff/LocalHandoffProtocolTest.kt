package app.linkpoint.viewer.handoff

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpSelfSignedTls
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

class LocalHandoffProtocolTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeAdvertiser : LocalHandoffServiceAdvertiser {
        var registeredName: String? = null
        var registeredType: String? = null
        var registeredPort: Int = -1
        val unregisterCount = AtomicInteger(0)

        override fun register(serviceName: String, serviceType: String, port: Int) {
            registeredName = serviceName
            registeredType = serviceType
            registeredPort = port
        }

        override fun unregister() {
            val _ = unregisterCount.incrementAndGet()
        }
    }

    @Test
    fun `valid local handoff release awaits graceful logout and shuts down listener immediately`() = runBlocking {
        val advertiser = FakeAdvertiser()
        val logoutCompleted = AtomicBoolean(false)
        val logoutInvocations = AtomicInteger(0)

        val server = LocalHandoffSourceServer(
            advertiser = advertiser,
            onReleaseRequested = {
                val _ = logoutInvocations.incrementAndGet()
                delay(75)
                logoutCompleted.set(true)
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        try {
            assertEquals(token.serviceId, advertiser.registeredName)
            assertEquals(LocalHandoffSourceServer.SERVICE_TYPE, advertiser.registeredType)
            assertEquals(token.port, advertiser.registeredPort)
            assertTrue("Expected SHA-256 certPin in token", token.certPin.isNotBlank())

            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint? {
                        if (serviceType == LocalHandoffSourceServer.SERVICE_TYPE && serviceName == token.serviceId) {
                            return ResolvedLocalHandoffEndpoint(InetAddress.getLoopbackAddress(), token.port)
                        }
                        return null
                    }
                },
                allowLoopback = true,
            )

            val result = coordinator.requestSessionRelease(token.serviceId, token.nonce, token.certPin)
            assertEquals(LocalHandoffReleaseResult.Released, result)
            assertTrue("Source logout must complete before coordinator returns Released", logoutCompleted.get())
            assertEquals(1, logoutInvocations.get())
            assertTrue("Source server must shut down immediately after one valid release", awaitServerClosed(server))
            assertTrue("Advertiser must be unregistered on release", advertiser.unregisterCount.get() >= 1)

            // Replayed request with the same nonce must fail and must not invoke logout again.
            val replayResult = coordinator.requestSessionRelease(token.serviceId, token.nonce, token.certPin)
            assertTrue(
                "Expected replay to be rejected or fail after shutdown, got $replayResult",
                replayResult is LocalHandoffReleaseResult.Failed || replayResult is LocalHandoffReleaseResult.Rejected,
            )
            assertEquals(1, logoutInvocations.get())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `shutdown invoked mid-logout by source host does not cancel release acknowledgment`() = runBlocking {
        val logoutCompleted = AtomicBoolean(false)
        lateinit var server: LocalHandoffSourceServer
        server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = {
                // Mirrors ViewerHost.logout() -> clearSessionTransientState() -> shutdownLocalHandoffSourceServer()
                server.shutdown()
                delay(75)
                logoutCompleted.set(true)
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        try {
            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(
                        InetAddress.getLoopbackAddress(),
                        token.port,
                    )
                },
                allowLoopback = true,
            )
            val result = coordinator.requestSessionRelease(token.serviceId, token.nonce, token.certPin)
            assertEquals(LocalHandoffReleaseResult.Released, result)
            assertTrue("Logout must complete before OK RELEASED is returned", logoutCompleted.get())
            assertTrue(awaitServerClosed(server))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `missing, malformed, and invalid nonces are rejected without disconnecting source session`() = runBlocking {
        val logoutInvocations = AtomicInteger(0)
        val server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = {
                val _ = logoutInvocations.incrementAndGet()
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        try {
            // Malformed / missing nonce
            val badReqResponse = sendTlsLine(token.port, token.certPin, "RELEASE ${token.serviceId}\n")
            assertEquals(LocalHandoffSourceServer.RESPONSE_ERR_BAD_REQUEST, badReqResponse)
            assertEquals(0, logoutInvocations.get())
            assertFalse(server.isClosed)

            // Invalid nonce
            val wrongNonceResponse = sendTlsLine(token.port, token.certPin, "RELEASE ${token.serviceId} wrong-nonce-value\n")
            assertEquals(LocalHandoffSourceServer.RESPONSE_ERR_INVALID_NONCE, wrongNonceResponse)
            assertEquals(0, logoutInvocations.get())
            assertFalse(server.isClosed)

            // Wrong service ID with valid nonce
            val wrongServiceResponse = sendTlsLine(token.port, token.certPin, "RELEASE lp-ho-deadbeef ${token.nonce}\n")
            assertEquals(LocalHandoffSourceServer.RESPONSE_ERR_INVALID_NONCE, wrongServiceResponse)
            assertEquals(0, logoutInvocations.get())
            assertFalse(server.isClosed)

            // Legitimate request still succeeds afterward
            val validResponse = sendTlsLine(token.port, token.certPin, "RELEASE ${token.serviceId} ${token.nonce}\n")
            assertEquals(LocalHandoffSourceServer.RESPONSE_OK_RELEASED, validResponse)
            assertEquals(1, logoutInvocations.get())
            assertTrue("Expected server to shut down immediately after valid release", awaitServerClosed(server))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `expired nonce is rejected and unused server shuts down automatically after TTL`() = runBlocking {
        val nowMs = AtomicLong(1_000_000L)
        val logoutInvocations = AtomicInteger(0)
        val server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = {
                val _ = logoutInvocations.incrementAndGet()
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
            ttlMs = LocalHandoffSourceServer.DEFAULT_TTL_MS,
            clock = { nowMs.get() },
        )
        val token = server.start()
        try {
            assertNotNull(server.activeToken())
            // Advance clock past 60s expiration
            nowMs.addAndGet(LocalHandoffSourceServer.DEFAULT_TTL_MS + 1L)
            assertNull(server.activeToken())

            val expiredResponse = sendTlsLine(token.port, token.certPin, "RELEASE ${token.serviceId} ${token.nonce}\n")
            assertEquals(LocalHandoffSourceServer.RESPONSE_ERR_EXPIRED, expiredResponse)
            assertEquals(0, logoutInvocations.get())
            assertTrue(awaitServerClosed(server))
        } finally {
            server.shutdown()
        }

        // Also verify automatic timer shutdown when unused.
        val autoAdvertiser = FakeAdvertiser()
        val shortLivedServer = LocalHandoffSourceServer(
            advertiser = autoAdvertiser,
            onReleaseRequested = { true },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
            ttlMs = 150L,
        )
        val _ = shortLivedServer.start()
        try {
            delay(400L)
            assertTrue("Unused server should shut down automatically after TTL", shortLivedServer.isClosed)
            assertTrue(autoAdvertiser.unregisterCount.get() >= 1)
        } finally {
            shortLivedServer.shutdown()
        }
    }

    @Test
    fun `coordinator falls back with TimedOut when discovery is blocked or peer stalls`() = runBlocking {
        // Case 1: Client isolation / different network blocks NSD discovery
        val blockedCoordinator = LocalHandoffCoordinator(
            discoverer = object : LocalHandoffServiceDiscoverer {
                override suspend fun discover(
                    serviceType: String,
                    serviceName: String,
                    timeoutMs: Long,
                ): ResolvedLocalHandoffEndpoint? {
                    delay(timeoutMs + 500L)
                    return null
                }
            },
            discoveryTimeoutMs = 200L,
            allowLoopback = true,
        )
        val startMs = System.currentTimeMillis()
        val blockedResult = blockedCoordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", SAMPLE_CERT_PIN)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(LocalHandoffReleaseResult.TimedOut, blockedResult)
        assertTrue("Expected bounded timeout fallback, took ${elapsedMs}ms", elapsedMs < 1_500L)

        // Case 2: Peer accepts connection but stalls without sending TLS ServerHello or release ack
        ServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { silentPeer ->
            val stallingCoordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(
                        InetAddress.getLoopbackAddress(),
                        silentPeer.localPort,
                    )
                },
                discoveryTimeoutMs = 500L,
                connectTimeoutMs = 500,
                releaseAckTimeoutMs = 200,
                allowLoopback = true,
            )
            val stallResult = stallingCoordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", SAMPLE_CERT_PIN)
            assertEquals(LocalHandoffReleaseResult.TimedOut, stallResult)
        }
    }

    @Test
    fun `coordinator bounds untrusted response lines to prevent OOM DoS`() = runBlocking {
        val tlsIdentity = McpSelfSignedTls.create(
            InetAddress.getLoopbackAddress(),
            commonName = LocalHandoffSourceServer.TLS_COMMON_NAME,
        )
        tlsIdentity.createServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { maliciousPeer ->
            val peerThread = Thread {
                val _ = runCatching {
                    maliciousPeer.accept().use { client ->
                        client.soTimeout = 2_000
                        (client as? SSLSocket)?.startHandshake()
                        // Stream an unbounded payload with no newline after TLS handshake.
                        val chunk = ByteArray(4096) { 'A'.code.toByte() }
                        val out = client.getOutputStream()
                        repeat(16) {
                            out.write(chunk)
                        }
                        out.flush()
                    }
                }
            }.apply { start() }

            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(
                        InetAddress.getLoopbackAddress(),
                        maliciousPeer.localPort,
                    )
                },
                discoveryTimeoutMs = 500L,
                connectTimeoutMs = 500,
                releaseAckTimeoutMs = 1_000,
                allowLoopback = true,
            )
            val result = coordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", tlsIdentity.sha256Fingerprint)
            assertTrue("Expected bounded failure on oversized untrusted line, got $result", result is LocalHandoffReleaseResult.Failed)
            val reason = (result as LocalHandoffReleaseResult.Failed).reason
            assertTrue(
                "Response must be capped at MAX_RESPONSE_LINE_BYTES",
                reason.length <= LocalHandoffCoordinator.MAX_RESPONSE_LINE_BYTES + 64,
            )
            peerThread.join(1_000L)
        }
    }

    @Test
    fun `server closes excess concurrent idle sockets immediately while preserving bounded capacity`() = runBlocking {
        val server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = { true },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        val idleSockets = mutableListOf<Socket>()
        try {
            repeat(LocalHandoffSourceServer.MAX_CONCURRENT_CLIENTS) {
                idleSockets += Socket(InetAddress.getLoopbackAddress(), token.port)
            }
            // Give accept loop a moment to admit the initial idle sockets.
            delay(100L)
            Socket(InetAddress.getLoopbackAddress(), token.port).use { excess ->
                excess.soTimeout = 500
                val readResult = runCatching { excess.getInputStream().read() }.getOrDefault(-1)
                assertEquals("Excess socket beyond concurrency limit should be closed immediately", -1, readResult)
            }
        } finally {
            idleSockets.forEach { sock -> val _ = runCatching { sock.close() } }
            server.shutdown()
        }
    }

    @Test
    fun `server rejects wildcard, public, and non-opted-in loopback bind addresses`() {
        val disallowed = listOf(
            InetAddress.getByName("0.0.0.0") to false,
            InetAddress.getByName("0.0.0.0") to true,
            InetAddress.getByName("::") to false,
            InetAddress.getByName("::") to true,
            InetAddress.getByName("8.8.8.8") to false,
            InetAddress.getByName("8.8.8.8") to true,
            InetAddress.getByName("169.254.1.10") to false,
            InetAddress.getByName("127.0.0.1") to false,
            InetAddress.getByName("::1") to false,
        )
        for ((addr, allowLoopback) in disallowed) {
            val server = LocalHandoffSourceServer(
                advertiser = NoOpLocalHandoffServiceAdvertiser,
                onReleaseRequested = { true },
                bindAddress = addr,
                allowLoopback = allowLoopback,
            )
            val _ = assertThrows(IllegalArgumentException::class.java) {
                val _ = server.start()
            }
            server.shutdown()
        }
    }

    @Test
    fun `server and coordinator reject non-LAN peer addresses`() = runBlocking {
        assertTrue(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("10.0.0.5"), allowLoopback = false))
        assertTrue(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("172.16.4.2"), allowLoopback = false))
        assertTrue(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("192.168.1.42"), allowLoopback = false))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("0.0.0.0"), allowLoopback = true))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("127.0.0.1"), allowLoopback = false))
        assertTrue(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("127.0.0.1"), allowLoopback = true))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("169.254.10.20"), allowLoopback = true))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("8.8.8.8"), allowLoopback = true))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(InetAddress.getByName("fe80::1"), allowLoopback = true))
        assertFalse(LocalHandoffSourceServer.isAllowedAddress(null, allowLoopback = true))

        val rejectedHosts = listOf(
            InetAddress.getByName("8.8.8.8"),
            InetAddress.getByName("169.254.1.5"),
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("2001:db8::1"),
        )
        for (host in rejectedHosts) {
            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(host, 44444)
                },
                allowLoopback = false,
            )
            val result = coordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", SAMPLE_CERT_PIN)
            assertEquals(
                "Expected non-LAN host ${host.hostAddress} to be rejected before connecting",
                LocalHandoffReleaseResult.Rejected(LocalHandoffCoordinator.REJECT_REASON_NON_LAN_HOST),
                result,
            )
        }
    }

    @Test
    fun `coordinator rejects wrong certificate pin without invoking source logout`() = runBlocking {
        val logoutInvocations = AtomicInteger(0)
        val server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = {
                val _ = logoutInvocations.incrementAndGet()
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        try {
            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(
                        InetAddress.getLoopbackAddress(),
                        token.port,
                    )
                },
                allowLoopback = true,
            )
            val wrongPin = "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF"
            val result = coordinator.requestSessionRelease(token.serviceId, token.nonce, wrongPin)
            assertTrue("Expected TLS pin mismatch to fail, got $result", result is LocalHandoffReleaseResult.Failed)
            assertEquals(0, logoutInvocations.get())
            assertFalse("Server must remain open after failed TLS handshake", server.isClosed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `coordinator rejects cleartext peer and source server rejects cleartext client`() = runBlocking {
        // 1. Coordinator must reject a cleartext TCP server even if it replies OK RELEASED.
        ServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { cleartextPeer ->
            val peerThread = Thread {
                val _ = runCatching {
                    cleartextPeer.accept().use { client ->
                        client.soTimeout = 1_000
                        client.getOutputStream().write("OK RELEASED\n".toByteArray(Charsets.UTF_8))
                        client.getOutputStream().flush()
                    }
                }
            }.apply { start() }

            val coordinator = LocalHandoffCoordinator(
                discoverer = object : LocalHandoffServiceDiscoverer {
                    override suspend fun discover(
                        serviceType: String,
                        serviceName: String,
                        timeoutMs: Long,
                    ): ResolvedLocalHandoffEndpoint = ResolvedLocalHandoffEndpoint(
                        InetAddress.getLoopbackAddress(),
                        cleartextPeer.localPort,
                    )
                },
                allowLoopback = true,
            )
            val result = coordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", SAMPLE_CERT_PIN)
            assertTrue("Expected cleartext peer to fail TLS handshake, got $result", result is LocalHandoffReleaseResult.Failed)
            peerThread.join(1_000L)
        }

        // 2. Source server must reject a cleartext TCP client without invoking logout.
        val logoutInvocations = AtomicInteger(0)
        val server = LocalHandoffSourceServer(
            advertiser = NoOpLocalHandoffServiceAdvertiser,
            onReleaseRequested = {
                val _ = logoutInvocations.incrementAndGet()
                true
            },
            bindAddress = InetAddress.getLoopbackAddress(),
            allowLoopback = true,
        )
        val token = server.start()
        try {
            val _ = runCatching {
                Socket(InetAddress.getLoopbackAddress(), token.port).use { cleartextClient ->
                    cleartextClient.soTimeout = 1_000
                    cleartextClient.getOutputStream()
                        .write("RELEASE ${token.serviceId} ${token.nonce}\n".toByteArray(Charsets.UTF_8))
                    cleartextClient.getOutputStream().flush()
                    val _ = cleartextClient.getInputStream().read()
                }
            }
            delay(50L)
            assertEquals("Cleartext client must not trigger logout", 0, logoutInvocations.get())
            assertFalse("Server must remain active after rejecting cleartext client", server.isClosed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `coordinator skips release when certPin is missing`() = runBlocking {
        val coordinator = LocalHandoffCoordinator(
            discoverer = object : LocalHandoffServiceDiscoverer {
                override suspend fun discover(
                    serviceType: String,
                    serviceName: String,
                    timeoutMs: Long,
                ): ResolvedLocalHandoffEndpoint = error("discover must not be called when certPin is blank")
            },
        )
        assertEquals(LocalHandoffReleaseResult.Skipped, coordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", null))
        assertEquals(LocalHandoffReleaseResult.Skipped, coordinator.requestSessionRelease("lp-ho-12345678", "nonce-abc", "   "))
    }

    @Test
    fun `AndroidNsdHandoffDiscoverer selects only private RFC 1918 LAN IPv4 addresses`() {
        val mixed = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("fe80::1"),
            InetAddress.getByName("169.254.12.34"),
            InetAddress.getByName("8.8.8.8"),
            InetAddress.getByName("192.168.1.77"),
            InetAddress.getByName("10.0.0.2"),
        )
        assertEquals("192.168.1.77", AndroidNsdHandoffDiscoverer.selectPrivateLanAddress(mixed)?.hostAddress)

        val noPrivateIpv4 = listOf(
            InetAddress.getByName("127.0.0.1"),
            InetAddress.getByName("::1"),
            InetAddress.getByName("169.254.1.1"),
            InetAddress.getByName("93.184.216.34"),
            InetAddress.getByName("2001:db8::42"),
        )
        assertNull(AndroidNsdHandoffDiscoverer.selectPrivateLanAddress(noPrivateIpv4))
    }

    private suspend fun awaitServerClosed(
        server: LocalHandoffSourceServer,
        timeoutMs: Long = 1_000L,
    ): Boolean = withTimeoutOrNull(timeoutMs) {
        server.awaitClosed()
        true
    } ?: false

    private fun sendTlsLine(port: Int, expectedCertPin: String, line: String): String {
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?): Unit = throw CertificateException("Client auth unsupported")

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw CertificateException("Empty chain")
                val actualPin = McpSelfSignedTls.sha256Fingerprint(leaf)
                if (!HandoffNonceUtil.constantTimeEquals(expectedCertPin, actualPin)) {
                    throw CertificateException("Pin mismatch")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
        (sslContext.socketFactory.createSocket(InetAddress.getLoopbackAddress(), port) as SSLSocket).use { socket ->
            socket.soTimeout = 2_000
            socket.startHandshake()
            socket.getOutputStream().write(line.toByteArray(Charsets.UTF_8))
            socket.getOutputStream().flush()
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            return reader.readLine()?.trim().orEmpty()
        }
    }

    companion object {
        private const val SAMPLE_CERT_PIN =
            "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    }
}
