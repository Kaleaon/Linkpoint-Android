package app.linkpoint.core.net

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class Socks5UdpTransportTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun encapsulateAndUnwrapIpv4UdpRoundTrip() {
        val targetIp = InetAddress.getByAddress(byteArrayOf(198.toByte(), 51, 100, 42))
        val payload = byteArrayOf(0x40, 0x00, 0x00, 0x01, 0x00, 0x05, 0x11, 0x22)
        val wrapped = Socks5Protocol.encapsulateUdp(targetIp, 13001, payload)

        assertEquals(0x00.toByte(), wrapped[0])
        assertEquals(0x00.toByte(), wrapped[1])
        assertEquals(0x00.toByte(), wrapped[2])
        assertEquals(Socks5Protocol.ATYP_IPV4, wrapped[3])

        val unwrapped = Socks5Protocol.unwrapUdp(wrapped, wrapped.size)
        assertNotNull(unwrapped)
        assertEquals(targetIp, unwrapped!!.sourceAddress)
        assertEquals(13001, unwrapped.sourcePort)
        assertArrayEquals(
            payload,
            unwrapped.payload.copyOfRange(unwrapped.payloadOffset, unwrapped.payloadOffset + unwrapped.payloadLength),
        )
    }

    @Test
    fun encapsulateAndUnwrapIpv6UdpRoundTrip() {
        val targetIp = InetAddress.getByName("2001:db8::1")
        val payload = "hello-sl".toByteArray(Charsets.UTF_8)
        val wrapped = Socks5Protocol.encapsulateUdp(targetIp, 12035, payload)

        assertEquals(Socks5Protocol.ATYP_IPV6, wrapped[3])

        val unwrapped = Socks5Protocol.unwrapUdp(wrapped, wrapped.size)
        assertNotNull(unwrapped)
        assertEquals(targetIp, unwrapped!!.sourceAddress)
        assertEquals(12035, unwrapped.sourcePort)
        assertArrayEquals(
            payload,
            unwrapped.payload.copyOfRange(unwrapped.payloadOffset, unwrapped.payloadOffset + unwrapped.payloadLength),
        )
    }

    @Test
    fun unwrapRejectsFragmentedAndTruncatedDatagrams() {
        val targetIp = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val wrapped = Socks5Protocol.encapsulateUdp(targetIp, 9000, byteArrayOf(1, 2, 3))
        wrapped[2] = 0x01 // FRAG != 0 must be dropped per RFC 1928
        assertNull(Socks5Protocol.unwrapUdp(wrapped, wrapped.size))
        assertNull(Socks5Protocol.unwrapUdp(ByteArray(5), 5))
    }

    @Test
    fun proxyConfigValidationAndRedaction() {
        assertEquals(ProxyValidationResult.Valid, ProxyConfig.DISABLED.validate())

        val badHost = ProxyConfig(socks5Enabled = true, socks5Host = "http://bad/host", socks5Port = 1080)
        val badHostValidation = badHost.validate() as ProxyValidationResult.Invalid
        assertEquals(ProxyValidationError.SOCKS5_HOST_INVALID, badHostValidation.error)
        assertEquals("http://bad/host", badHostValidation.invalidHost)

        val badHttpHost = ProxyConfig(httpEnabled = true, httpHost = "bad host/path", httpPort = 8080)
        val badHttpHostValidation = badHttpHost.validate() as ProxyValidationResult.Invalid
        assertEquals(ProxyValidationError.HTTP_HOST_INVALID, badHttpHostValidation.error)
        assertEquals("bad host/path", badHttpHostValidation.invalidHost)

        val badPort = ProxyConfig(httpEnabled = true, httpHost = "proxy.example.com", httpPort = 70000)
        assertTrue(badPort.validate() is ProxyValidationResult.Invalid)

        val missingUser = ProxyConfig(
            socks5Enabled = true,
            socks5Host = "proxy.campus.edu",
            socks5Port = 1080,
            socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
            socks5Username = "",
            socks5Password = "super-secret",
        )
        assertTrue(missingUser.validate() is ProxyValidationResult.Invalid)
        assertFalse(missingUser.toString().contains("super-secret"))

        val crossFieldError = ProxyConfig(
            httpEnabled = false,
            otherHttpMode = OtherHttpProxyMode.USE_HTTP_PROXY,
        )
        assertTrue(crossFieldError.validate() is ProxyValidationResult.Invalid)

        val valid = ProxyConfig(
            socks5Enabled = true,
            socks5Host = "proxy.campus.edu",
            socks5Port = 1080,
            socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
            socks5Username = "alex.resident",
            socks5Password = "top-secret-pw",
            otherHttpMode = OtherHttpProxyMode.USE_SOCKS5_PROXY,
        )
        assertEquals(ProxyValidationResult.Valid, valid.validate())
        assertFalse(valid.toString().contains("top-secret-pw"))
    }

    @Test
    fun endpointPolicyPermitsExplicitProxyHopWhileBlockingDirectLoopback() {
        val loopback = InetAddress.getByName("127.0.0.1")
        // Direct loopback stays blocked under PUBLIC_ONLY
        val directBlocked = runCatching {
            EndpointPolicy.PUBLIC_ONLY.validateAddress(loopback, "127.0.0.1")
        }.exceptionOrNull()
        assertTrue(directBlocked is EndpointBlockedException)

        // Explicitly user-configured proxy hop is permitted
        EndpointPolicy.PUBLIC_ONLY.validateAddress(
            loopback,
            "login.agni.lindenlab.com",
            isConfiguredProxyHop = true,
        )
    }

    @Test
    fun circuitExchangesPacketsThroughAuthenticatedSocks5UdpRelayAndRebindsCleanly() = runBlocking {
        val proxy = FakeSocks5UdpRelayServer(expectedUser = "resident", expectedPass = "pass123")
        val simulatorSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val simAddr = InetSocketAddress(InetAddress.getByName("127.0.0.1"), simulatorSocket.localPort)

        // Echo simulator: whenever it receives a PacketCodec packet, send back a StartPingCheck reply.
        val simRunning = AtomicInteger(1)
        val simThread = thread(isDaemon = true, name = "fake-sim-udp") {
            val buf = ByteArray(2048)
            var replySeq = 1
            while (simRunning.get() == 1) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    simulatorSocket.receive(dp)
                    val decoded = PacketCodec.decode(buf, dp.length)
                    val replyBytes = PacketCodec.encode(
                        sequence = replySeq++,
                        flags = 0,
                        messageId = decoded.messageId,
                        body = byteArrayOf(0x7A, 0x7B, 0x7C),
                    )
                    simulatorSocket.send(DatagramPacket(replyBytes, replyBytes.size, dp.address, dp.port))
                } catch (_: Exception) {
                    if (simRunning.get() == 0) break
                }
            }
        }

        val scope = liveIoTestScope()
        val socks5Endpoint = Socks5ProxyEndpoint(
            host = "127.0.0.1",
            port = proxy.tcpPort,
            authMode = Socks5AuthMode.USERNAME_PASSWORD,
            username = "resident",
            password = "pass123",
        )
        val circuit = Circuit(
            scope = scope,
            remote = simAddr,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            socks5ProxyProvider = { socks5Endpoint },
        )
        try {
            circuit.start()
            val firstReplyDeferred = scope.async(start = CoroutineStart.UNDISPATCHED) {
                circuit.messages.first { it.id == 0xFFFF0050.toInt() }
            }
            val firstReply = try {
                circuit.send(Outgoing(id = 0xFFFF0050.toInt(), body = byteArrayOf(1, 2, 3), reliable = false))
                withTimeout(5_000L) { firstReplyDeferred.await() }
            } finally {
                firstReplyDeferred.cancel()
            }
            assertEquals(0xFFFF0050.toInt(), firstReply.id)
            assertArrayEquals(byteArrayOf(0x7A, 0x7B, 0x7C), firstReply.body)
            assertEquals(1, proxy.associationsCreated.get())

            // Rebind transport (simulates Wi-Fi <-> cellular handoff) -> must open a new SOCKS5 association.
            assertTrue("Circuit.rebind() should re-associate SOCKS5 UDP relay", circuit.rebind())
            assertEquals(2, proxy.associationsCreated.get())

            val secondReplyDeferred = scope.async(start = CoroutineStart.UNDISPATCHED) {
                circuit.messages.first { it.id == 0xFFFF0051.toInt() }
            }
            val secondReply = try {
                circuit.send(Outgoing(id = 0xFFFF0051.toInt(), body = byteArrayOf(4, 5, 6), reliable = false))
                withTimeout(5_000L) { secondReplyDeferred.await() }
            } finally {
                secondReplyDeferred.cancel()
            }
            assertEquals(0xFFFF0051.toInt(), secondReply.id)
            assertArrayEquals(byteArrayOf(0x7A, 0x7B, 0x7C), secondReply.body)

            // Reachability tester should succeed with valid credentials and fail with bad credentials.
            val okResult = ProxyReachabilityTester.testProxy(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = proxy.tcpPort,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    socks5Username = "resident",
                    socks5Password = "pass123",
                ),
            )
            assertTrue("Expected success, got $okResult", okResult is ProxyTestResult.Success)
            val okSuccess = okResult as ProxyTestResult.Success
            assertFalse(okSuccess.directConnection)
            assertTrue(okSuccess.socks5Verified)
            assertFalse(okSuccess.httpReachable)
            assertTrue(okSuccess.latencyMs > 0L)

            val badAuthResult = ProxyReachabilityTester.testProxy(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = proxy.tcpPort,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    socks5Username = "resident",
                    socks5Password = "wrong-password",
                ),
            )
            assertTrue("Expected failure on bad password, got $badAuthResult", badAuthResult is ProxyTestResult.Failure)
            val badAuthFailure = badAuthResult as ProxyTestResult.Failure
            assertEquals(ProxyTestFailureKind.SOCKS5_FAILED, badAuthFailure.kind)
            assertNull(badAuthFailure.validationError)
            assertEquals("127.0.0.1", badAuthFailure.host)
            assertEquals(proxy.tcpPort, badAuthFailure.port)
            assertNotNull(badAuthFailure.cause)
        } finally {
            circuit.close()
            scope.cancel()
            simRunning.set(0)
            simulatorSocket.close()
            simThread.join(1_000L)
            proxy.close()
        }
    }

    @Test
    fun proxyReachabilityTesterPopulatesTypedMetadataForDirectCombinedAndFailureCases() {
        // Direct mode
        val directResult = ProxyReachabilityTester.testProxy(ProxyConfig.DISABLED) as ProxyTestResult.Success
        assertTrue(directResult.directConnection)
        assertFalse(directResult.socks5Verified)
        assertFalse(directResult.httpReachable)
        assertEquals(0L, directResult.latencyMs)

        // Invalid config
        val invalidResult = ProxyReachabilityTester.testProxy(
            ProxyConfig(httpEnabled = true, httpHost = "http://invalid/proxy", httpPort = 8080),
        ) as ProxyTestResult.Failure
        assertEquals(ProxyTestFailureKind.INVALID_CONFIG, invalidResult.kind)
        assertEquals(ProxyValidationError.HTTP_HOST_INVALID, invalidResult.validationError?.error)
        assertEquals("http://invalid/proxy", invalidResult.validationError?.invalidHost)
        assertNull(invalidResult.cause)

        // HTTP-only + combined SOCKS5 & HTTP reachability
        val proxy = FakeSocks5UdpRelayServer(expectedUser = "resident", expectedPass = "pass123")
        val httpListener = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val closedPort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        try {
            val httpOnly = ProxyReachabilityTester.testProxy(
                ProxyConfig(
                    httpEnabled = true,
                    httpHost = "127.0.0.1",
                    httpPort = httpListener.localPort,
                ),
            ) as ProxyTestResult.Success
            assertFalse(httpOnly.directConnection)
            assertFalse(httpOnly.socks5Verified)
            assertTrue(httpOnly.httpReachable)
            assertTrue(httpOnly.latencyMs > 0L)

            val combined = ProxyReachabilityTester.testProxy(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = proxy.tcpPort,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    socks5Username = "resident",
                    socks5Password = "pass123",
                    httpEnabled = true,
                    httpHost = "127.0.0.1",
                    httpPort = httpListener.localPort,
                ),
            ) as ProxyTestResult.Success
            assertFalse(combined.directConnection)
            assertTrue(combined.socks5Verified)
            assertTrue(combined.httpReachable)
            assertTrue(combined.latencyMs > 0L)

            val httpFailure = ProxyReachabilityTester.testProxy(
                ProxyConfig(
                    httpEnabled = true,
                    httpHost = "127.0.0.1",
                    httpPort = closedPort,
                ),
                timeoutMs = 1_500,
            ) as ProxyTestResult.Failure
            assertEquals(ProxyTestFailureKind.HTTP_UNREACHABLE, httpFailure.kind)
            assertNull(httpFailure.validationError)
            assertEquals("127.0.0.1", httpFailure.host)
            assertEquals(closedPort, httpFailure.port)
            assertNotNull(httpFailure.cause)
        } finally {
            httpListener.close()
            proxy.close()
        }
    }

    /**
     * Minimal RFC 1928 + RFC 1929 SOCKS5 UDP ASSOCIATE relay server bound to loopback for tests.
     */
    private class FakeSocks5UdpRelayServer(
        private val expectedUser: String,
        private val expectedPass: String,
    ) : AutoCloseable {
        private val tcpServer = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val tcpPort: Int = tcpServer.localPort
        val associationsCreated = AtomicInteger(0)
        private val activeSockets = CopyOnWriteArrayList<AutoCloseable>()

        @Volatile private var running = true

        private val acceptThread = thread(isDaemon = true, name = "fake-socks5-accept") {
            while (running) {
                val client = try {
                    tcpServer.accept()
                } catch (_: Exception) {
                    break
                }
                activeSockets.add(client)
                thread(isDaemon = true, name = "fake-socks5-ctrl") {
                    handleControl(client)
                }
            }
        }

        private fun handleControl(client: Socket) {
            try {
                val input = DataInputStream(client.getInputStream())
                val out = client.getOutputStream()

                val ver = input.readByte()
                val nMethods = input.readUnsignedByte()
                val methods = ByteArray(nMethods)
                input.readFully(methods)
                if (ver != Socks5Protocol.VERSION || Socks5Protocol.METHOD_USERNAME_PASSWORD !in methods) {
                    out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.METHOD_NO_ACCEPTABLE))
                    out.flush()
                    return
                }
                out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.METHOD_USERNAME_PASSWORD))
                out.flush()

                // RFC 1929 auth
                val authVer = input.readByte()
                val uLen = input.readUnsignedByte()
                val uBytes = ByteArray(uLen)
                input.readFully(uBytes)
                val pLen = input.readUnsignedByte()
                val pBytes = ByteArray(pLen)
                input.readFully(pBytes)
                val user = String(uBytes, Charsets.UTF_8)
                val pass = String(pBytes, Charsets.UTF_8)
                if (authVer != Socks5Protocol.AUTH_SUBNEG_VERSION || user != expectedUser || pass != expectedPass) {
                    out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, 0x01))
                    out.flush()
                    return
                }
                out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, Socks5Protocol.AUTH_STATUS_SUCCESS))
                out.flush()

                // Command request
                val reqVer = input.readByte()
                val cmd = input.readByte()
                val _ = input.readByte() // RSV
                val atyp = input.readByte()
                when (atyp) {
                    Socks5Protocol.ATYP_IPV4 -> input.readFully(ByteArray(4))
                    Socks5Protocol.ATYP_IPV6 -> input.readFully(ByteArray(16))
                    Socks5Protocol.ATYP_DOMAIN -> input.readFully(ByteArray(input.readUnsignedByte()))
                }
                val _ = input.readUnsignedShort() // DST.PORT

                if (reqVer != Socks5Protocol.VERSION || cmd != Socks5Protocol.CMD_UDP_ASSOCIATE) {
                    out.write(byteArrayOf(Socks5Protocol.VERSION, 0x07, 0x00, Socks5Protocol.ATYP_IPV4, 0, 0, 0, 0, 0, 0))
                    out.flush()
                    return
                }

                val relaySocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
                activeSockets.add(relaySocket)
                val relayPort = relaySocket.localPort
                val _ = associationsCreated.incrementAndGet()

                // Reply with 0.0.0.0:relayPort to also test RFC 1928 unspecified-address fallback!
                out.write(
                    byteArrayOf(
                        Socks5Protocol.VERSION,
                        Socks5Protocol.REP_SUCCEEDED,
                        0x00,
                        Socks5Protocol.ATYP_IPV4,
                        0,
                        0,
                        0,
                        0,
                        ((relayPort ushr 8) and 0xFF).toByte(),
                        (relayPort and 0xFF).toByte(),
                    ),
                )
                out.flush()

                // Relay loop between client and target simulator
                val relayThread = thread(isDaemon = true, name = "fake-socks5-udp-relay") {
                    var lastClientAddr: InetSocketAddress? = null
                    val buf = ByteArray(4096)
                    while (!client.isClosed && !relaySocket.isClosed && running) {
                        val dp = DatagramPacket(buf, buf.size)
                        try {
                            relaySocket.receive(dp)
                        } catch (_: Exception) {
                            break
                        }
                        val unwrapped = Socks5Protocol.unwrapUdp(buf, dp.length)
                        if (unwrapped != null && (lastClientAddr == null || dp.socketAddress == lastClientAddr)) {
                            // Client -> target simulator
                            lastClientAddr = InetSocketAddress(dp.address, dp.port)
                            val payload = unwrapped.payload.copyOfRange(
                                unwrapped.payloadOffset,
                                unwrapped.payloadOffset + unwrapped.payloadLength,
                            )
                            relaySocket.send(
                                DatagramPacket(payload, payload.size, unwrapped.sourceAddress, unwrapped.sourcePort),
                            )
                        } else {
                            // Target simulator -> client (wrap with SOCKS5 UDP header)
                            val clientTarget = lastClientAddr ?: continue
                            val wrapped = Socks5Protocol.encapsulateUdp(dp.address, dp.port, buf, 0, dp.length)
                            relaySocket.send(DatagramPacket(wrapped, wrapped.size, clientTarget))
                        }
                    }
                }

                // Keep TCP control connection open until client closes
                while (input.read() != -1) {
                    // wait for EOF
                }
                relaySocket.close()
                relayThread.join(500L)
            } catch (_: Exception) {
                // Control socket closed
            } finally {
                val _ = runCatching { client.close() }
            }
        }

        override fun close() {
            running = false
            val _ = runCatching { tcpServer.close() }
            for (s in activeSockets) {
                val _ = runCatching { s.close() }
            }
            acceptThread.join(1_000L)
        }
    }
}
