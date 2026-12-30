package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.core.net.Socks5Protocol
import app.linkpoint.core.net.Socks5ProxyEndpoint
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * End-to-end Robolectric tests verifying [ViewerHost.applyProxyConfig] rebinds live UDP circuits
 * across SOCKS5 enable, endpoint switch, disable, and unreachable SOCKS5 failure without dropping
 * an active session, and verifying [CompanionSessionManager.createHeadlessCompanionSession] honors
 * its [Socks5ProxyEndpoint] provider.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerHostProxyRebindRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun applyProxyConfigRebindsLiveSessionAcrossSocks5TransitionsAndPreservesSocketOnFailure() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        val mockGrid = MockGrid().start()
        val relayA = LoopbackSocks5UdpRelay()
        val relayB = LoopbackSocks5UdpRelay()
        val unreachablePort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        try {
            val _ = host.updateProxyConfig(ProxyConfig.DISABLED)
            val loginGrid = Grid("local", "MockGrid", mockGrid.loginUrl)
            val login = LoginClient.login(
                host.capabilityHttp,
                LoginRequest(
                    grid = loginGrid,
                    username = "Proxy Tester",
                    password = "secret",
                    deviceId = "dev-proxy-rebind",
                ),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            host.session.connect(result = login, grid = loginGrid)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)

            // 1. Enable SOCKS5 -> rebinds live circuit through relay A.
            val configA = ProxyConfig(
                socks5Enabled = true,
                socks5Host = "127.0.0.1",
                socks5Port = relayA.tcpPort,
                socks5AuthMode = Socks5AuthMode.NONE,
            )
            val enableResult = host.applyProxyConfig(configA)
            assertTrue(enableResult.transportRebindAttempted)
            assertTrue(enableResult.transportRebindSucceeded)
            assertEquals(1, relayA.associationsCreated.get())

            // 2. Unchanged SOCKS5 (HTTP-only edit) -> no transport rebind.
            val httpOnly = configA.copy(httpEnabled = true, httpHost = "proxy.example.com", httpPort = 8080)
            val httpOnlyResult = host.applyProxyConfig(httpOnly)
            assertFalse(httpOnlyResult.transportRebindAttempted)
            assertTrue(httpOnlyResult.transportRebindSucceeded)
            assertEquals(1, relayA.associationsCreated.get())

            // 3. Switch SOCKS5 endpoint -> rebinds live circuit through relay B.
            val configB = configA.copy(socks5Port = relayB.tcpPort)
            val switchResult = host.applyProxyConfig(configB)
            assertTrue(switchResult.transportRebindAttempted)
            assertTrue(switchResult.transportRebindSucceeded)
            assertEquals(1, relayB.associationsCreated.get())

            // 4. Unreachable SOCKS5 -> config is saved, rebind reports failure, session stays CONNECTED.
            val unreachableConfig = configA.copy(socks5Port = unreachablePort)
            val failResult = host.applyProxyConfig(unreachableConfig)
            assertEquals(unreachableConfig, failResult.savedConfig)
            assertTrue(failResult.transportRebindAttempted)
            assertFalse(failResult.transportRebindSucceeded)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)

            // 5. Disable SOCKS5 -> rebinds cleanly back to direct UDP socket.
            val disableResult = host.applyProxyConfig(ProxyConfig.DISABLED)
            assertTrue(disableResult.transportRebindAttempted)
            assertTrue(disableResult.transportRebindSucceeded)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)
        } finally {
            val _ = host.updateProxyConfig(ProxyConfig.DISABLED)
            host.close()
            mockGrid.close()
            relayA.close()
            relayB.close()
        }
    }

    @Test
    fun headlessCompanionSessionUsesProvidedSocks5ProxyProviderOnConnectAndRebind() = runBlocking {
        val relay = LoopbackSocks5UdpRelay()
        val mockGrid = MockGrid().start()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(
            app = app,
            prefs = Prefs(app),
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        var currentEndpoint: Socks5ProxyEndpoint? = Socks5ProxyEndpoint(
            host = "127.0.0.1",
            port = relay.tcpPort,
            authMode = Socks5AuthMode.NONE,
        )
        val companion = CompanionSessionManager.createHeadlessCompanionSession(
            http = host.capabilityHttp,
            eventQueueHttp = host.eventQueueHttp,
            scope = host.scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            socks5ProxyProvider = { currentEndpoint },
        )
        try {
            val loginGrid = Grid("local", "MockGrid", mockGrid.loginUrl)
            val login = LoginClient.login(
                host.capabilityHttp,
                LoginRequest(
                    grid = loginGrid,
                    username = "Companion Tester",
                    password = "secret",
                    deviceId = "dev-companion-proxy",
                ),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            companion.connect(result = login, grid = loginGrid)
            assertEquals(ConnectionState.CONNECTED, companion.state.value)
            assertEquals(1, relay.associationsCreated.get())

            assertTrue(companion.rebindActiveTransport())
            assertEquals(2, relay.associationsCreated.get())

            currentEndpoint = null
            assertTrue(companion.rebindActiveTransport())
            assertEquals(2, relay.associationsCreated.get())
        } finally {
            companion.logout()
            host.close()
            mockGrid.close()
            relay.close()
        }
    }

    private class LoopbackSocks5UdpRelay : AutoCloseable {
        private val tcpServer = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val tcpPort: Int = tcpServer.localPort
        val associationsCreated = AtomicInteger(0)
        private val activeSockets = CopyOnWriteArrayList<AutoCloseable>()

        @Volatile
        private var running = true

        private val acceptThread = thread(isDaemon = true, name = "test-socks5-accept") {
            while (running) {
                val client = try {
                    tcpServer.accept()
                } catch (_: Exception) {
                    break
                }
                val _ = activeSockets.add(client)
                val _ = thread(isDaemon = true, name = "test-socks5-ctrl") {
                    handleControl(client)
                }
            }
        }

        private fun handleControl(client: Socket) {
            try {
                val input = DataInputStream(client.getInputStream())
                val out = client.getOutputStream()
                val ver = input.readUnsignedByte()
                val nMethods = input.readUnsignedByte()
                val methods = ByteArray(nMethods)
                input.readFully(methods)
                if (ver != Socks5Protocol.VERSION.toInt()) return
                out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.METHOD_NO_AUTH))
                out.flush()

                val reqHeader = ByteArray(4)
                input.readFully(reqHeader)
                when (reqHeader[3]) {
                    Socks5Protocol.ATYP_IPV4 -> input.readFully(ByteArray(4))

                    Socks5Protocol.ATYP_IPV6 -> input.readFully(ByteArray(16))

                    Socks5Protocol.ATYP_DOMAIN -> {
                        val len = input.readUnsignedByte()
                        input.readFully(ByteArray(len))
                    }
                }
                val _ = input.readUnsignedShort()

                val udpRelay = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
                val _ = activeSockets.add(udpRelay)
                val _ = associationsCreated.incrementAndGet()

                val bindPort = udpRelay.localPort
                val reply = byteArrayOf(
                    Socks5Protocol.VERSION,
                    0x00,
                    0x00,
                    Socks5Protocol.ATYP_IPV4,
                    127,
                    0,
                    0,
                    1,
                    ((bindPort ushr 8) and 0xFF).toByte(),
                    (bindPort and 0xFF).toByte(),
                )
                out.write(reply)
                out.flush()

                val clientUdpAddr = AtomicReference<InetSocketAddress?>(null)
                val _ = thread(isDaemon = true, name = "test-socks5-udp") {
                    val buf = ByteArray(4096)
                    while (running && !udpRelay.isClosed && !client.isClosed) {
                        try {
                            val dp = DatagramPacket(buf, buf.size)
                            udpRelay.receive(dp)
                            val from = InetSocketAddress(dp.address, dp.port)
                            val unwrapped = Socks5Protocol.unwrapUdp(buf, dp.length)
                            if (unwrapped != null && (clientUdpAddr.get() == null || clientUdpAddr.get() == from)) {
                                clientUdpAddr.set(from)
                                val payload = unwrapped.payload.copyOfRange(
                                    unwrapped.payloadOffset,
                                    unwrapped.payloadOffset + unwrapped.payloadLength,
                                )
                                udpRelay.send(
                                    DatagramPacket(payload, payload.size, unwrapped.sourceAddress, unwrapped.sourcePort),
                                )
                            } else {
                                val targetClient = clientUdpAddr.get() ?: continue
                                val wrapped = Socks5Protocol.encapsulateUdp(
                                    dp.address,
                                    dp.port,
                                    buf.copyOfRange(0, dp.length),
                                )
                                udpRelay.send(
                                    DatagramPacket(wrapped, wrapped.size, targetClient.address, targetClient.port),
                                )
                            }
                        } catch (_: Exception) {
                            break
                        }
                    }
                }

                while (running && !client.isClosed) {
                    if (input.read() == -1) break
                }
                udpRelay.close()
            } catch (_: Exception) {
                // Socket closed during teardown.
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
