package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.core.net.Socks5Protocol
import app.linkpoint.core.net.Socks5ProxyEndpoint
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.net.OkHttpViewerHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStreamReader
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64

/**
 * Behavioral tests verifying that:
 * 1. [CompanionSessionManager.createHeadlessCompanionSession] forwards `socks5ProxyProvider`
 *    through [ViewerSession] to `Circuit` -> [Socks5Protocol.openUdpAssociate].
 * 2. [ViewerHost.companionHttpClientsFor] wires `proxyConfigProvider = { _proxyConfig.value }`
 *    onto both cross-grid `companionCapabilityHttp` and `companionEventQueueHttp` while preserving
 *    [ViewerHost.sharedHttpConnectionPool], per-grid [EndpointPolicy], and verbatim `http://`
 *    capability URLs.
 * 3. [ViewerHost.companionSessionManager] wires live `socks5ProxyProvider` updates into every
 *    headless companion session.
 */
@RunWith(RobolectricTestRunner::class)
class CompanionProxyWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun createHeadlessCompanionSessionForwardsSocks5ProxyProviderToCircuitUdpAssociate() = runBlocking {
        val associationsCreated = AtomicInteger(0)
        val associationSignal = TestSignal()
        val observedUsers = CopyOnWriteArrayList<String>()
        val udpRelays = CopyOnWriteArrayList<DatagramSocket>()
        val socksTcpServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val socksThread = thread(isDaemon = true, name = "test-companion-socks5-udp") {
            while (!socksTcpServer.isClosed) {
                val client = try {
                    socksTcpServer.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = DataInputStream(sock.getInputStream())
                        val out = sock.getOutputStream()
                        val _ = input.readByte() // VER
                        val nMethods = input.readUnsignedByte()
                        val methods = ByteArray(nMethods)
                        input.readFully(methods)
                        out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.METHOD_USERNAME_PASSWORD))
                        out.flush()

                        val _ = input.readByte() // auth ver
                        val uLen = input.readUnsignedByte()
                        val user = String(ByteArray(uLen).also { input.readFully(it) }, Charsets.UTF_8)
                        val pLen = input.readUnsignedByte()
                        val pass = String(ByteArray(pLen).also { input.readFully(it) }, Charsets.UTF_8)
                        if (user != "companion" || pass != "udp-secret") {
                            out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, 0x01))
                            out.flush()
                            return@use
                        }
                        val _ = observedUsers.add(user)
                        out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, Socks5Protocol.AUTH_STATUS_SUCCESS))
                        out.flush()

                        val _ = input.readByte() // VER
                        val cmd = input.readByte()
                        val _ = input.readByte() // RSV
                        val atyp = input.readByte()
                        when (atyp) {
                            Socks5Protocol.ATYP_IPV4 -> input.readFully(ByteArray(4))
                            Socks5Protocol.ATYP_IPV6 -> input.readFully(ByteArray(16))
                            Socks5Protocol.ATYP_DOMAIN -> input.readFully(ByteArray(input.readUnsignedByte()))
                            else -> return@use
                        }
                        val _ = input.readUnsignedShort()
                        if (cmd != Socks5Protocol.CMD_UDP_ASSOCIATE) return@use

                        val relaySocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
                        val _ = udpRelays.add(relaySocket)
                        val _ = associationsCreated.incrementAndGet()
                        associationSignal.signal()
                        val port = relaySocket.localPort
                        out.write(
                            byteArrayOf(
                                Socks5Protocol.VERSION,
                                Socks5Protocol.REP_SUCCEEDED,
                                0x00,
                                Socks5Protocol.ATYP_IPV4,
                                127,
                                0,
                                0,
                                1,
                                ((port ushr 8) and 0xFF).toByte(),
                                (port and 0xFF).toByte(),
                            ),
                        )
                        out.flush()
                        // Hold control TCP connection open until client closes it.
                        while (runCatching { sock.getInputStream().read() }.getOrDefault(-1) != -1) {
                            // wait for EOF
                        }
                    }
                }
            }
        }

        val simSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val stubHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, "<llsd><map/></llsd>".toByteArray(Charsets.UTF_8))
        }

        val endpoint = Socks5ProxyEndpoint(
            host = "127.0.0.1",
            port = socksTcpServer.localPort,
            authMode = Socks5AuthMode.USERNAME_PASSWORD,
            username = "companion",
            password = "udp-secret",
        )
        val session = CompanionSessionManager.createHeadlessCompanionSession(
            http = stubHttp,
            scope = sessionScope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            socks5ProxyProvider = { endpoint },
        )
        val defaultSession = CompanionSessionManager.createHeadlessCompanionSession(
            http = stubHttp,
            scope = sessionScope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            assertNull(readSessionSocks5ProxyProvider(defaultSession).invoke())
            assertEquals(endpoint, readSessionSocks5ProxyProvider(session).invoke())

            val loginResult = LoginResult(
                agentId = UUID.randomUUID().toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 777,
                simIp = "127.0.0.1",
                simPort = simSocket.localPort,
                seedCapability = "http://127.0.0.1:1/seed",
                firstName = "Alt",
                lastName = "Proxy",
                regionX = 1000,
                regionY = 1000,
                message = "Welcome",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            )
            val connectJob = sessionScope.launch {
                val _ = runCatching { session.connect(loginResult, grid = Grid.LOCAL) }
            }
            associationSignal.awaitCondition(timeoutMs = 5_000L) {
                associationsCreated.get() >= 1
            }
            assertEquals(1, associationsCreated.get())
            assertEquals(listOf("companion"), observedUsers.toList())
            connectJob.cancel()
        } finally {
            val _ = runCatching { session.logout() }
            val _ = runCatching { defaultSession.logout() }
            sessionScope.cancel()
            simSocket.close()
            socksTcpServer.close()
            udpRelays.forEach { it.close() }
            socksThread.join(1_000L)
        }
    }

    @Test
    fun crossGridCompanionHttpClientsRouteThroughHttpAndSocks5ProxiesWithLiveUpdates() = runBlocking {
        val observedRequestLines = CopyOnWriteArrayList<String>()
        val expectedHttpAuth = "Basic " + Base64.encode("alice:secret".toByteArray(Charsets.UTF_8))

        val httpProxyServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val httpProxyThread = thread(isDaemon = true, name = "test-companion-http-proxy") {
            while (!httpProxyServer.isClosed) {
                val client = try {
                    httpProxyServer.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                    val requestLine = reader.readLine() ?: return@use
                    var proxyAuth: String? = null
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Proxy-Authorization:", ignoreCase = true)) {
                            proxyAuth = line.substringAfter(":").trim()
                        }
                    }
                    val out = sock.getOutputStream()
                    if (proxyAuth != expectedHttpAuth) {
                        val resp = "HTTP/1.1 407 Proxy Authentication Required\r\n" +
                            "Proxy-Authenticate: Basic realm=\"companion\"\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(resp.toByteArray(Charsets.ISO_8859_1))
                        out.flush()
                    } else {
                        val _ = observedRequestLines.add(requestLine)
                        val body = "http-proxy-ok"
                        val resp = "HTTP/1.1 200 OK\r\n" +
                            "Content-Type: text/plain\r\n" +
                            "Content-Length: ${body.length}\r\n" +
                            "Connection: close\r\n\r\n$body"
                        out.write(resp.toByteArray(Charsets.ISO_8859_1))
                        out.flush()
                    }
                }
            }
        }

        val originServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val originThread = thread(isDaemon = true, name = "test-companion-origin") {
            while (!originServer.isClosed) {
                val client = try {
                    originServer.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = "socks5-proxy-ok"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                }
            }
        }

        val socksHits = AtomicInteger(0)
        val socksServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val socksThread = thread(isDaemon = true, name = "test-companion-socks5-tcp") {
            while (!socksServer.isClosed) {
                val client = try {
                    socksServer.accept()
                } catch (_: Exception) {
                    break
                }
                thread(isDaemon = true) {
                    client.use { sock ->
                        val input = DataInputStream(sock.getInputStream())
                        val out = sock.getOutputStream()
                        val _ = input.readByte()
                        val nMethods = input.readUnsignedByte()
                        input.readFully(ByteArray(nMethods))
                        out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.METHOD_USERNAME_PASSWORD))
                        out.flush()

                        val _ = input.readByte()
                        val uLen = input.readUnsignedByte()
                        val user = String(ByteArray(uLen).also { input.readFully(it) }, Charsets.UTF_8)
                        val pLen = input.readUnsignedByte()
                        val pass = String(ByteArray(pLen).also { input.readFully(it) }, Charsets.UTF_8)
                        if (user != "alex" || pass != "pw123") {
                            out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, 0x01))
                            out.flush()
                            return@use
                        }
                        out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, Socks5Protocol.AUTH_STATUS_SUCCESS))
                        out.flush()

                        val _ = input.readByte()
                        val cmd = input.readByte()
                        val _ = input.readByte()
                        val atyp = input.readByte()
                        val dstAddr: InetAddress = when (atyp) {
                            Socks5Protocol.ATYP_IPV4 -> InetAddress.getByAddress(ByteArray(4).also { input.readFully(it) })

                            Socks5Protocol.ATYP_IPV6 -> InetAddress.getByAddress(ByteArray(16).also { input.readFully(it) })

                            Socks5Protocol.ATYP_DOMAIN -> InetAddress.getByName(
                                String(ByteArray(input.readUnsignedByte()).also { input.readFully(it) }, Charsets.UTF_8),
                            )

                            else -> return@use
                        }
                        val dstPort = input.readUnsignedShort()
                        if (cmd != Socks5Protocol.CMD_CONNECT) return@use

                        Socket(dstAddr, dstPort).use { upstream ->
                            val _ = socksHits.incrementAndGet()
                            out.write(byteArrayOf(Socks5Protocol.VERSION, Socks5Protocol.REP_SUCCEEDED, 0x00, Socks5Protocol.ATYP_IPV4, 127, 0, 0, 1, 0, 0))
                            out.flush()
                            val t1 = thread(isDaemon = true) {
                                val _ = runCatching { sock.getInputStream().copyTo(upstream.getOutputStream()) }
                                val _ = runCatching { upstream.shutdownOutput() }
                            }
                            val _ = runCatching { upstream.getInputStream().copyTo(sock.getOutputStream()) }
                            t1.join(1_000L)
                        }
                    }
                }
            }
        }

        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )

        try {
            val _ = host.updateProxyConfig(
                ProxyConfig(
                    httpEnabled = true,
                    httpHost = "127.0.0.1",
                    httpPort = httpProxyServer.localPort,
                    httpUsername = "alice",
                    httpPassword = "secret",
                    otherHttpMode = OtherHttpProxyMode.USE_HTTP_PROXY,
                ),
            )

            // Active grid is Agni; Aditi is cross-grid and allocates dedicated companion clients.
            val (compCapRaw, compEqRaw) = host.companionHttpClientsFor(Grid.ADITI, EndpointPolicy.PUBLIC_ONLY)
            val compCapHttp = compCapRaw as OkHttpViewerHttp
            val compEqHttp = compEqRaw as OkHttpViewerHttp

            assertNotSame(host.capabilityHttp, compCapHttp)
            assertNotSame(host.eventQueueHttp, compEqHttp)
            assertNotNull(host.sharedHttpConnectionPool)
            assertSame(host.sharedHttpConnectionPool, compCapHttp.activeConnectionPool)
            assertSame(host.sharedHttpConnectionPool, compEqHttp.activeConnectionPool)

            // Verbatim http:// capability URLs must route through the HTTP proxy on both clients.
            val capUrl = "http://asset-cdn.agni.lindenlab.com/?texture_id=00000000-0000-0000-0000-000000000001"
            val eqUrl = "http://sim.aditi.lindenlab.com:12046/cap/event-queue-test"
            val capResp = compCapHttp.get(capUrl)
            val eqResp = compEqHttp.get(eqUrl)
            assertEquals(200, capResp.status)
            assertEquals("http-proxy-ok", String(capResp.body, Charsets.UTF_8))
            assertEquals(200, eqResp.status)
            assertEquals("http-proxy-ok", String(eqResp.body, Charsets.UTF_8))
            assertTrue(
                "Expected verbatim http:// capUrl in proxy requests, got $observedRequestLines",
                observedRequestLines.any { it.startsWith("GET $capUrl ") },
            )
            assertTrue(
                "Expected verbatim http:// eqUrl in proxy requests, got $observedRequestLines",
                observedRequestLines.any { it.startsWith("GET $eqUrl ") },
            )

            // Strict PUBLIC_ONLY policy on Aditi still blocks loopback target URLs.
            val ssrfFailure = runCatching { compCapHttp.get("http://127.0.0.1/internal") }.exceptionOrNull()
            assertTrue("Expected EndpointBlockedException, got $ssrfFailure", ssrfFailure is EndpointBlockedException)

            // Live proxy update switches cross-grid clients (including existing ones) to SOCKS5 and evicts idle pool.
            val (localCapHttp, localEqHttp) = host.companionHttpClientsFor(Grid.LOCAL, EndpointPolicy.ALLOW_LOCAL)
            val _ = host.updateProxyConfig(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = socksServer.localPort,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    socks5Username = "alex",
                    socks5Password = "pw123",
                    otherHttpMode = OtherHttpProxyMode.USE_SOCKS5_PROXY,
                ),
            )
            assertEquals(0, host.sharedHttpConnectionPool!!.idleConnectionCount())

            val socksCapResp = localCapHttp.get("http://127.0.0.1:${originServer.localPort}/cap")
            val socksEqResp = localEqHttp.get("http://127.0.0.1:${originServer.localPort}/eq")
            assertEquals(200, socksCapResp.status)
            assertEquals("socks5-proxy-ok", String(socksCapResp.body, Charsets.UTF_8))
            assertEquals(200, socksEqResp.status)
            assertEquals("socks5-proxy-ok", String(socksEqResp.body, Charsets.UTF_8))
            assertEquals(2, socksHits.get())
        } finally {
            host.scope.cancel()
            httpProxyServer.close()
            socksServer.close()
            originServer.close()
            httpProxyThread.join(1_000L)
            socksThread.join(1_000L)
            originThread.join(1_000L)
        }
    }

    @Test
    fun viewerHostCompanionSessionFactoryWiresLiveSocks5UdpProxyProvider() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )

        val altProfile = SavedAccountProfile(
            gridKey = Grid.ADITI.key,
            gridLabel = Grid.ADITI.label,
            residentName = "Proxy.Companion",
            startLocation = "last",
        )
        // Use a loopback loginUrl with strict PUBLIC_ONLY so login fails locally without network I/O.
        val localBlockedGrid = Grid(
            key = "aditi",
            label = "Second Life Beta (Aditi)",
            loginUrl = "http://127.0.0.1:1/cgi-bin/login.cgi",
        )
        val startedScope = AtomicReference<String?>(null)

        try {
            val _ = host.updateProxyConfig(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = 1080,
                    socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                    socks5Username = "altuser",
                    socks5Password = "altpass",
                ),
            )

            val startResult = host.companionSessionManager.startCompanion(
                profile = altProfile,
                grid = localBlockedGrid,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected CompanionStartResult.Started, got $startResult", startResult is CompanionStartResult.Started)
            val accountScope = (startResult as CompanionStartResult.Started).accountScope
            startedScope.set(accountScope)

            val session = host.companionSessionManager.sessionFor(accountScope)
            assertNotNull("Companion session should be registered immediately", session)
            val provider = readSessionSocks5ProxyProvider(session!!)

            val initialEndpoint = provider()
            assertEquals(
                Socks5ProxyEndpoint(
                    host = "127.0.0.1",
                    port = 1080,
                    authMode = Socks5AuthMode.USERNAME_PASSWORD,
                    username = "altuser",
                    password = "altpass",
                ),
                initialEndpoint,
            )

            // Updating proxy settings immediately reflects in the live provider.
            val _ = host.updateProxyConfig(
                ProxyConfig(
                    socks5Enabled = true,
                    socks5Host = "127.0.0.1",
                    socks5Port = 2080,
                ),
            )
            assertEquals(
                Socks5ProxyEndpoint(
                    host = "127.0.0.1",
                    port = 2080,
                    authMode = Socks5AuthMode.NONE,
                    username = "",
                    password = "",
                ),
                provider(),
            )

            // Disabling proxy immediately returns null.
            val _ = host.updateProxyConfig(ProxyConfig.DISABLED)
            assertNull(provider())
        } finally {
            startedScope.get()?.let { scopeKey ->
                runBlocking {
                    host.companionSessionManager.disconnectCompanion(scopeKey)
                }
            }
            host.scope.cancel()
        }
    }

    @Test
    fun viewerHostCompanionScopeRejectsPrimaryCollisionWhilePreservingHashedStorageKey() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        prefs.gridKey = Grid.AGNI.key
        prefs.rememberedName = "Aria.Trader"
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )

        val altProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Aria.Trader",
            startLocation = "last",
        )
        val localBlockedGrid = Grid(
            key = Grid.AGNI.key,
            label = Grid.AGNI.label,
            loginUrl = "http://127.0.0.1:1/cgi-bin/login.cgi",
        )
        val startedScope = AtomicReference<String?>(null)

        try {
            // While idle, activePrimaryCompanionScope() is empty so companion start is allowed,
            // while activeAccountKey() remains the hashed storage scope.
            assertEquals("", host.activePrimaryCompanionScope())
            assertEquals(prefs.canonicalAccountScope(Grid.AGNI.key, "Aria.Trader"), host.activeAccountKey())
            assertNotEquals(altProfile.normalizedIdentity(), host.activeAccountKey())

            val idleStart = host.companionSessionManager.startCompanion(
                profile = altProfile,
                grid = localBlockedGrid,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected companion start while idle, got $idleStart", idleStart is CompanionStartResult.Started)
            startedScope.set((idleStart as CompanionStartResult.Started).accountScope)
            runBlocking { host.companionSessionManager.disconnectCompanion(idleStart.accountScope) }
            startedScope.set(null)

            // While primary login is in progress (LoginUi.Working), retainedGrid/retainedName guard against collision.
            host.retainedGrid = Grid.AGNI
            host.retainedName = "Aria.Trader"
            host.loginUi.value = LoginUi.Working
            assertEquals(altProfile.normalizedIdentity(), host.activePrimaryCompanionScope())
            assertEquals(
                CompanionStartResult.MatchesPrimaryAccount,
                host.companionSessionManager.startCompanion(
                    profile = altProfile.copy(gridKey = "  AGNI ", residentName = "  aria.trader "),
                    grid = localBlockedGrid,
                    password = "secret",
                    mfaHash = "",
                    tosAccepted = true,
                ),
            )

            // While primary session is connected, normalized scope matches and hashed storage key is preserved.
            host.loginUi.value = LoginUi.Idle
            host.activeSessionGridKey = Grid.AGNI.key
            host.activeSessionResidentName = "Aria.Trader"
            setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
            assertEquals(altProfile.normalizedIdentity(), host.activePrimaryCompanionScope())
            assertEquals(prefs.canonicalAccountScope(Grid.AGNI.key, "Aria.Trader"), host.activeAccountKey())
            assertEquals(
                CompanionStartResult.MatchesPrimaryAccount,
                host.companionSessionManager.startCompanion(
                    profile = altProfile,
                    grid = localBlockedGrid,
                    password = "secret",
                    mfaHash = "",
                    tosAccepted = true,
                ),
            )
        } finally {
            startedScope.get()?.let { scopeKey ->
                runBlocking { host.companionSessionManager.disconnectCompanion(scopeKey) }
            }
            host.scope.cancel()
        }
    }

    @Test
    fun viewerHostLoginPreservesCompanionSessionWhenTosNotAccepted() {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )

        val customGrid = Grid(
            key = "custom-tos-grid",
            label = "Custom ToS Grid",
            loginUrl = "http://127.0.0.1:1/cgi-bin/login.cgi",
            allowCleartextCaps = true,
        )
        val altProfile = SavedAccountProfile(
            gridKey = customGrid.key,
            gridLabel = customGrid.label,
            residentName = "Tos.Alt",
            startLocation = "last",
        )
        val expectedScope = altProfile.normalizedIdentity()

        try {
            val startResult = host.companionSessionManager.startCompanion(
                profile = altProfile,
                grid = customGrid,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected Started, got $startResult", startResult is CompanionStartResult.Started)
            assertTrue(host.companionSessionManager.isMonitoring(expectedScope))

            host.login(
                grid = customGrid,
                name = altProfile.residentName,
                password = "secret",
                remember = false,
                start = "last",
                mfaToken = "",
                tosAccepted = false,
            )

            val ui = host.loginUi.value
            assertTrue("Expected LoginUi.Failed for unaccepted ToS, got $ui", ui is LoginUi.Failed)
            assertEquals("terms", (ui as LoginUi.Failed).code)
            assertTrue(
                "Companion session must remain active when primary login fails ToS check",
                host.companionSessionManager.isMonitoring(expectedScope),
            )
        } finally {
            runBlocking { host.companionSessionManager.disconnectCompanion(expectedScope) }
            host.scope.cancel()
        }
    }

    @Test
    fun viewerHostLoginAwaitsCompanionDisconnectBeforeCallingLoginClient() = runBlocking {
        val loginRequestsReceived = AtomicInteger(0)
        val loginRequestSignal = TestSignal()
        val loginServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val loginServerThread = thread(isDaemon = true, name = "test-primary-login-order") {
            while (!loginServer.isClosed) {
                val client = try {
                    loginServer.accept()
                } catch (_: Exception) {
                    break
                }
                client.use { sock ->
                    val _ = loginRequestsReceived.incrementAndGet()
                    loginRequestSignal.signal()
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.ISO_8859_1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val body = """<?xml version="1.0"?><methodResponse><params><param><value><struct>""" +
                        """<member><name>login</name><value><string>false</string></value></member>""" +
                        """<member><name>reason</name><value><string>test</string></value></member>""" +
                        """<member><name>message</name><value><string>test-stop</string></value></member>""" +
                        """</struct></value></param></params></methodResponse>"""
                    val resp = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/xml\r\n" +
                        "Content-Length: ${body.length}\r\n" +
                        "Connection: close\r\n\r\n$body"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                }
            }
        }

        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Default,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )

        val gridKey = "order-test-grid"
        val companionGrid = Grid(
            key = gridKey,
            label = "Order Test Grid",
            loginUrl = "http://127.0.0.1:1/cgi-bin/login.cgi",
            allowCleartextCaps = true,
        )
        val primaryGrid = Grid(
            key = gridKey,
            label = "Order Test Grid",
            loginUrl = "http://127.0.0.1:${loginServer.localPort}/cgi-bin/login.cgi",
            allowCleartextCaps = true,
        )
        val altProfile = SavedAccountProfile(
            gridKey = gridKey,
            gridLabel = "Order Test Grid",
            residentName = "Order.Alt",
            startLocation = "last",
        )
        val expectedScope = altProfile.normalizedIdentity()

        try {
            val startResult = host.companionSessionManager.startCompanion(
                profile = altProfile,
                grid = companionGrid,
                password = "secret",
                mfaHash = "",
                tosAccepted = true,
            )
            assertTrue("Expected Started, got $startResult", startResult is CompanionStartResult.Started)
            val companionSession = requireNotNull(host.companionSessionManager.sessionFor(expectedScope))
            // Wait for the companion's initial unreachable login attempt to settle, then simulate a live session.
            val _ = host.companionSessionManager.companionAlts.awaitState(timeoutMs = 5_000L) { alts ->
                alts.firstOrNull { it.accountScope == expectedScope }?.connectionState == ConnectionState.DISCONNECTED
            }
            setSessionFlow(companionSession, "_state", ConnectionState.CONNECTED)

            host.login(
                grid = primaryGrid,
                name = altProfile.residentName,
                password = "secret",
                remember = false,
                start = "last",
                mfaToken = "",
                tosAccepted = true,
            )

            // Wait until loginJob enters companionSession.logout() and suspends on logoutDone.
            val _ = companionSession.state.awaitState(timeoutMs = 5_000L) { it == ConnectionState.LOGGING_OUT }
            withTimeout(5_000L) {
                while (readSessionLogoutDone(companionSession) == null) {
                    yield()
                }
            }
            assertFalse(host.companionSessionManager.isMonitoring(expectedScope))
            assertEquals(0, loginRequestsReceived.get())
            repeat(8) { yield() }
            assertEquals(
                "LoginClient.login must not start until disconnectCompanion finishes logout",
                0,
                loginRequestsReceived.get(),
            )

            // Release the companion logout handshake and verify primary login proceeds immediately.
            val _ = requireNotNull(readSessionLogoutDone(companionSession)).complete(Unit)
            loginRequestSignal.awaitCondition(timeoutMs = 5_000L) {
                loginRequestsReceived.get() >= 1
            }
            assertEquals(1, loginRequestsReceived.get())
            assertEquals(ConnectionState.DISCONNECTED, companionSession.state.value)
        } finally {
            runBlocking { host.companionSessionManager.disconnectCompanion(expectedScope) }
            host.scope.cancel()
            loginServer.close()
            loginServerThread.join(1_000L)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun readSessionLogoutDone(session: ViewerSession): CompletableDeferred<Unit>? {
        val worldStateField = ViewerSession::class.java.getDeclaredField("worldState")
        worldStateField.isAccessible = true
        val worldState = worldStateField.get(session) ?: return null
        val logoutDoneField = worldState.javaClass.getDeclaredField("logoutDone")
        logoutDoneField.isAccessible = true
        return logoutDoneField.get(worldState) as? CompletableDeferred<Unit>
    }

    @Suppress("UNCHECKED_CAST")
    private fun readSessionSocks5ProxyProvider(session: ViewerSession): () -> Socks5ProxyEndpoint? {
        val field = ViewerSession::class.java.getDeclaredField("socks5ProxyProvider")
        field.isAccessible = true
        return field.get(session) as () -> Socks5ProxyEndpoint?
    }
}
