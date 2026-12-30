package app.linkpoint.viewer.net

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.OtherHttpProxyMode
import app.linkpoint.core.net.ProxyConfig
import app.linkpoint.core.net.Socks5AuthMode
import app.linkpoint.core.net.Socks5Protocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.DataInputStream
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.io.encoding.Base64

class OkHttpViewerHttpProxyTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun httpProxyRoutesVerbatimHttpCapabilityUrlWith407AuthAndBlocksSsrfTargets() = runBlocking {
        val observedRequestLine = AtomicReference<String?>(null)
        val proxyHits = AtomicInteger(0)
        val expectedAuth = "Basic " + Base64.encode("alice:secret".toByteArray(Charsets.UTF_8))

        val proxyServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val proxyThread = thread(isDaemon = true, name = "test-http-proxy") {
            while (!proxyServer.isClosed) {
                val client = try {
                    proxyServer.accept()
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
                    if (proxyAuth != expectedAuth) {
                        val resp = "HTTP/1.1 407 Proxy Authentication Required\r\n" +
                            "Proxy-Authenticate: Basic realm=\"campus\"\r\n" +
                            "Content-Length: 0\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(resp.toByteArray(Charsets.ISO_8859_1))
                        out.flush()
                    } else {
                        observedRequestLine.set(requestLine)
                        val _ = proxyHits.incrementAndGet()
                        val body = "asset-ok"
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

        try {
            val activeProxy = AtomicReference(
                ProxyConfig(
                    httpEnabled = true,
                    httpHost = "127.0.0.1",
                    httpPort = proxyServer.localPort,
                    httpUsername = "alice",
                    httpPassword = "secret",
                    otherHttpMode = OtherHttpProxyMode.USE_HTTP_PROXY,
                ),
            )
            // Strict PUBLIC_ONLY policy: loopback proxy hop is allowed, but loopback target URL is still blocked!
            val http = OkHttpViewerHttp(
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                proxyConfigProvider = { activeProxy.get() },
            )

            // 1. Plain http:// ViewerAsset cap URL must be sent verbatim through the loopback HTTP proxy.
            val capUrl = "http://asset-cdn.agni.lindenlab.com/?texture_id=00000000-0000-0000-0000-000000000001"
            val response = http.get(capUrl)
            assertEquals(200, response.status)
            assertEquals("asset-ok", String(response.body, Charsets.UTF_8))
            assertEquals(1, proxyHits.get())
            assertTrue(
                "Expected verbatim http:// capability URL in proxy request, got ${observedRequestLine.get()}",
                observedRequestLine.get().orEmpty().startsWith("GET $capUrl "),
            )

            // 2. SSRF protection: target loopback URL MUST still be blocked even when loopback proxy is configured.
            val ssrfFailure = runCatching { http.get("http://127.0.0.1/internal-admin") }.exceptionOrNull()
            assertTrue("Expected EndpointBlockedException, got $ssrfFailure", ssrfFailure is EndpointBlockedException)

            // 3. Disabling proxy & evicting idle connections cleanly resets routing.
            activeProxy.set(ProxyConfig.DISABLED)
            http.evictIdleConnections()
            assertEquals(0, http.activeConnectionPool.idleConnectionCount())
        } finally {
            proxyServer.close()
            proxyThread.join(1_000L)
        }
    }

    @Test
    fun socks5ProxyTunnelsHttpWithRfc1929Auth() = runBlocking {
        // Local target HTTP server
        val originServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val originThread = thread(isDaemon = true, name = "test-origin-http") {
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
                    val body = "socks5-ok"
                    val resp = "HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.ISO_8859_1))
                    sock.getOutputStream().flush()
                }
            }
        }

        // Local RFC 1928/1929 SOCKS5 CONNECT proxy forwarding to originServer
        val socksServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val socksHits = AtomicInteger(0)
        val socksThread = thread(isDaemon = true, name = "test-socks5-tcp") {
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
                        if (user != "alex" || pass != "pw123") {
                            out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, 0x01))
                            out.flush()
                            return@use
                        }
                        out.write(byteArrayOf(Socks5Protocol.AUTH_SUBNEG_VERSION, Socks5Protocol.AUTH_STATUS_SUCCESS))
                        out.flush()

                        val _ = input.readByte() // VER
                        val cmd = input.readByte()
                        val _ = input.readByte() // RSV
                        val atyp = input.readByte()
                        val dstAddr: InetAddress = when (atyp) {
                            Socks5Protocol.ATYP_IPV4 -> InetAddress.getByAddress(ByteArray(4).also { input.readFully(it) })

                            Socks5Protocol.ATYP_IPV6 -> InetAddress.getByAddress(ByteArray(16).also { input.readFully(it) })

                            Socks5Protocol.ATYP_DOMAIN -> {
                                val len = input.readUnsignedByte()
                                InetAddress.getByName(String(ByteArray(len).also { input.readFully(it) }, Charsets.UTF_8))
                            }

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

        try {
            val http = OkHttpViewerHttp(
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                proxyConfigProvider = {
                    ProxyConfig(
                        socks5Enabled = true,
                        socks5Host = "127.0.0.1",
                        socks5Port = socksServer.localPort,
                        socks5AuthMode = Socks5AuthMode.USERNAME_PASSWORD,
                        socks5Username = "alex",
                        socks5Password = "pw123",
                        otherHttpMode = OtherHttpProxyMode.USE_SOCKS5_PROXY,
                    )
                },
            )
            val resp = http.get("http://127.0.0.1:${originServer.localPort}/cap")
            assertEquals(200, resp.status)
            assertEquals("socks5-ok", String(resp.body, Charsets.UTF_8))
            assertEquals(1, socksHits.get())
        } finally {
            socksServer.close()
            originServer.close()
            socksThread.join(1_000L)
            originThread.join(1_000L)
        }
    }
}
