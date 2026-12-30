package app.linkpoint.viewer.net

import android.content.ContextWrapper
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.data.StreamingCacheController
import com.sun.net.httpserver.HttpServer
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

class CoilImageHttpGuardTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun defaultPolicyEnforcesModernTlsHttpsOnlyAndBlocksCleartextAndNonPublicTargets() {
        val client = CoilImageHttpGuard.newImageOkHttpClientBuilder().build()
        assertEquals(listOf(ConnectionSpec.MODERN_TLS), client.connectionSpecs)
        assertTrue(client.followRedirects)
        assertFalse(client.followSslRedirects)

        // Valid public HTTPS URLs are allowed.
        assertTrue(CoilImageHttpGuard.isAllowedImageUrl("https://map.secondlife.com/map-1-1000-1000-objects.jpg"))
        assertTrue(CoilImageHttpGuard.isAllowedImageUrl("https://cdn.example.org/avatar.png"))
        assertTrue(CoilImageHttpGuard.isAllowedImageUrl("https://93.184.216.34/tile.jpg"))

        // OSgrid and Kitely are not hardcoded HTTPS-only (their OpenSim regions may serve cleartext caps/tiles),
        // but unscoped cleartext HTTP to them is still rejected under the default STRICT_HTTPS_PUBLIC_ONLY policy.
        assertFalse("osgrid.org" in CoilImageHttpGuard.HTTPS_ONLY_DOMAINS)
        assertFalse("kitely.com" in CoilImageHttpGuard.HTTPS_ONLY_DOMAINS)
        assertFalse(CoilImageHttpGuard.isHttpsOnlyDomain("login.osgrid.org"))
        assertFalse(CoilImageHttpGuard.isHttpsOnlyDomain("grid.kitely.com"))

        // Cleartext HTTP to arbitrary public hosts and HTTPS-only domains is rejected by default.
        for (cleartextUrl in listOf(
            "http://cdn.example.org/avatar.png",
            "http://93.184.216.34/tile.jpg",
            "http://map.secondlife.com/map-1-1000-1000-objects.jpg",
            "http://login.osgrid.org/tile.jpg",
            "http://www.kitely.com/tile.jpg",
            "http://api.github.com/repos/Kaleaon/Linkpoint-Android",
            "http://raw.githubusercontent.com/Kaleaon/Linkpoint-Android/main/img.png",
        )) {
            assertFalse("Expected default Coil policy to reject $cleartextUrl", CoilImageHttpGuard.isAllowedImageUrl(cleartextUrl))
        }

        // Non-public targets stay blocked even over HTTPS.
        for (nonPublicUrl in listOf(
            "https://127.0.0.1:8443/tile.jpg",
            "https://localhost:8443/tile.jpg",
            "https://[::1]:8443/tile.jpg",
            "https://10.0.2.2/tile.jpg",
            "https://192.168.1.10/tile.jpg",
            "https://169.254.169.254/latest/meta-data/",
            "https://printer.local/tile.jpg",
            "https://user:pass@cdn.example.org/tile.jpg",
            "ftp://cdn.example.org/tile.jpg",
        )) {
            assertFalse("Expected default Coil policy to reject $nonPublicUrl", CoilImageHttpGuard.isAllowedImageUrl(nonPublicUrl))
        }

        // HTTPS -> HTTPS public redirect is allowed; HTTPS -> HTTP downgrade is blocked.
        assertTrue(CoilImageHttpGuard.isAllowedImageRedirect("https", "https://cdn.example.org/next.png"))
        assertFalse(CoilImageHttpGuard.isAllowedImageRedirect("https", "http://cdn.example.org/next.png"))
        assertFalse(CoilImageHttpGuard.isAllowedImageRedirect("https", "https://127.0.0.1/secret.png"))

        // Executing a cleartext HTTP request fails fast at the interceptor without connecting.
        assertThrows(BlockedMediaTargetException::class.java) {
            client.newCall(Request.Builder().url("http://cdn.example.org/avatar.png").build()).execute().use {
                fail("Default Coil client must reject cleartext http:// requests")
            }
        }
    }

    @Test
    fun imagePolicyDnsBlocksNonPublicAddressesExceptExplicitLocalTileHosts() {
        val fakeRecords = mapOf(
            "public.example" to listOf(InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34))),
            "loopback.example" to listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))),
            "metadata.example" to listOf(InetAddress.getByAddress(byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte()))),
            "mixed.example" to listOf(
                InetAddress.getByAddress(byteArrayOf(93, 184.toByte(), 216.toByte(), 34)),
                InetAddress.getByAddress(byteArrayOf(10, 0, 0, 5)),
            ),
            "127.0.0.1" to listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))),
        )
        val delegate = Dns { host -> fakeRecords[host] ?: throw UnknownHostException(host) }

        val strictDns = CoilImageHttpGuard.ImagePolicyDns(
            policy = CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
            delegate = delegate,
        )
        assertEquals(1, strictDns.lookup("public.example").size)
        for (blocked in listOf("localhost", "printer.local", "loopback.example", "metadata.example", "mixed.example", "127.0.0.1")) {
            assertThrows("Expected UnknownHostException for $blocked", UnknownHostException::class.java) {
                val _ = strictDns.lookup(blocked)
            }
        }

        // Narrow local policy allows only the explicitly scoped local tile host.
        val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://127.0.0.1:9000/tiles",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val localDns = CoilImageHttpGuard.ImagePolicyDns(policy = localPolicy, delegate = delegate)
        assertEquals(1, localDns.lookup("127.0.0.1").size)
        assertEquals(1, localDns.lookup("public.example").size)
        assertThrows(UnknownHostException::class.java) {
            val _ = localDns.lookup("metadata.example")
        }
        assertThrows(UnknownHostException::class.java) {
            val _ = localDns.lookup("loopback.example")
        }
    }

    @Test
    fun forMapServerUrlScopesLocalAndOpenSimTileHostsNarrowlyAndNeverAllowsHttpsOnlyDomains() {
        // 1. HTTPS-only domains are never granted cleartext allowance even if advertised as http://.
        for (domain in CoilImageHttpGuard.HTTPS_ONLY_DOMAINS) {
            val policy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://tiles.$domain/map",
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            )
            assertEquals(
                "Cleartext must never be granted for $domain",
                CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
                policy,
            )
        }

        // 2. Local/metadata map server URL under PUBLIC_ONLY is ignored (SSRF protection).
        for (localUrl in listOf(
            "http://127.0.0.1:9000/tiles",
            "http://169.254.169.254/latest/meta-data/",
            "http://192.168.1.50:9000/tiles",
        )) {
            assertEquals(
                "PUBLIC_ONLY must not grant local/cleartext allowance for $localUrl",
                CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY,
                CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(localUrl, EndpointPolicy.PUBLIC_ONLY),
            )
        }

        // 3. LocalGrid (ALLOW_LOCAL) scopes cleartext + local resolution strictly to 127.0.0.1.
        val localTileHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val port = server.address.port
            server.createContext("/map-1-1000-1000-objects.jpg") { ex ->
                localTileHits.incrementAndGet()
                val body = "local-tile-bytes".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.start()

            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://127.0.0.1:$port",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val localClient = CoilImageHttpGuard.newImageOkHttpClientBuilder(localPolicy).build()
            assertEquals(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT), localClient.connectionSpecs)

            localClient.newCall(
                Request.Builder().url("http://127.0.0.1:$port/map-1-1000-1000-objects.jpg").build(),
            ).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("local-tile-bytes", resp.body.string())
            }
            assertEquals(1, localTileHits.get())

            // Arbitrary public HTTP hosts and other private IPs remain blocked even under local tile policy.
            for (blockedUrl in listOf(
                "http://cdn.example.org/image.png",
                "http://192.168.1.10/secret.png",
                "http://169.254.169.254/latest/meta-data/",
                "http://osgrid.org/tile.jpg",
            )) {
                assertThrows("Expected block for $blockedUrl", BlockedMediaTargetException::class.java) {
                    localClient.newCall(Request.Builder().url(blockedUrl).build()).execute().use {
                        fail("Should have blocked $blockedUrl")
                    }
                }
            }

            // HTTPS -> HTTP downgrade to the scoped tile host is still unconditionally blocked.
            assertFalse(
                CoilImageHttpGuard.isAllowedImageRedirect(
                    fromScheme = "https",
                    targetUrl = "http://127.0.0.1:$port/map-1-1000-1000-objects.jpg",
                    policy = localPolicy,
                ),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun forMapServerUrlAllowsAdvertisedHttpOsgridAndKitelyTileHostsWhileKeepingDefaultAndSecondLifeBlocked() {
        val osgridPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://tiles.osgrid.org/map",
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        )
        assertEquals(setOf("tiles.osgrid.org"), osgridPolicy.normalizedCleartextTileHosts)
        assertTrue(CoilImageHttpGuard.isAllowedImageUrl("http://tiles.osgrid.org/map-1-1000-1000-objects.jpg", osgridPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://other.osgrid.org/map-1-1000-1000-objects.jpg", osgridPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://cdn.example.org/tile.jpg", osgridPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://map.secondlife.com/map-1-1000-1000-objects.jpg", osgridPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageRedirect("https", "http://tiles.osgrid.org/tile.jpg", osgridPolicy))

        val kitelyPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
            mapServerUrl = "http://tiles.kitely.com/map",
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        )
        assertEquals(setOf("tiles.kitely.com"), kitelyPolicy.normalizedCleartextTileHosts)
        assertTrue(CoilImageHttpGuard.isAllowedImageUrl("http://tiles.kitely.com/map-1-1000-1000-objects.jpg", kitelyPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://other.kitely.com/map-1-1000-1000-objects.jpg", kitelyPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://cdn.example.org/tile.jpg", kitelyPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://map.secondlife.com/map-1-1000-1000-objects.jpg", kitelyPolicy))
        assertFalse(CoilImageHttpGuard.isAllowedImageRedirect("https", "http://tiles.kitely.com/tile.jpg", kitelyPolicy))

        // Default Coil policy still rejects unscoped cleartext OSgrid, Kitely, and Second Life URLs.
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://tiles.osgrid.org/map-1-1000-1000-objects.jpg"))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://tiles.kitely.com/map-1-1000-1000-objects.jpg"))
        assertFalse(CoilImageHttpGuard.isAllowedImageUrl("http://map.secondlife.com/map-1-1000-1000-objects.jpg"))
    }

    @Test
    fun openSimHttpTileHostAllowsConfiguredHostAndBlocksUnscopedRedirectsAndRebinding() {
        val tileHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            val port = server.address.port
            server.createContext("/tile.jpg") { ex ->
                tileHits.incrementAndGet()
                val body = "opensim-tile-ok".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/redirect-unscoped-http") { ex ->
                ex.responseHeaders.add("Location", "http://unscoped.example.org:$port/tile.jpg")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            server.start()

            val publicIp = InetAddress.getByAddress("tiles.myopensim.example", byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
            val testDns = Dns { host ->
                when (host) {
                    "tiles.myopensim.example", "unscoped.example.org" -> listOf(publicIp)
                    else -> throw UnknownHostException(host)
                }
            }
            val loopbackSocketFactory = object : SocketFactory() {
                private fun route(addr: InetAddress): InetAddress = if (addr.address.contentEquals(publicIp.address)) {
                    InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
                } else {
                    addr
                }

                override fun createSocket(): Socket = object : Socket() {
                    override fun connect(endpoint: SocketAddress, timeout: Int) {
                        val rewritten = if (endpoint is InetSocketAddress && endpoint.address != null) {
                            InetSocketAddress(route(endpoint.address), endpoint.port)
                        } else {
                            endpoint
                        }
                        super.connect(rewritten, timeout)
                    }
                }
                override fun createSocket(host: String, p: Int): Socket = Socket(host, p)
                override fun createSocket(host: String, p: Int, localHost: InetAddress, localPort: Int): Socket = Socket(host, p, localHost, localPort)
                override fun createSocket(host: InetAddress, p: Int): Socket = Socket(route(host), p)
                override fun createSocket(address: InetAddress, p: Int, localAddress: InetAddress, localPort: Int): Socket = Socket(route(address), p, localAddress, localPort)
            }

            val openSimPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://tiles.myopensim.example:$port",
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            )
            val client = CoilImageHttpGuard.newImageOkHttpClientBuilder(
                policy = openSimPolicy,
                dnsDelegate = testDns,
            ).socketFactory(loopbackSocketFactory).build()

            // Configured OpenSim HTTP tile host succeeds.
            client.newCall(Request.Builder().url("http://tiles.myopensim.example:$port/tile.jpg").build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("opensim-tile-ok", resp.body.string())
            }
            assertEquals(1, tileHits.get())

            // Redirect from configured tile host to an unscoped HTTP host is blocked.
            assertThrows(BlockedMediaTargetException::class.java) {
                client.newCall(
                    Request.Builder().url("http://tiles.myopensim.example:$port/redirect-unscoped-http").build(),
                ).execute().use {
                    fail("Redirect to unscoped HTTP host must be blocked")
                }
            }
            assertEquals("Unscoped redirect target must never be contacted", 1, tileHits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun streamingCacheControllerSplitsCoilImageClientFromParcelMediaClients() {
        val tempRoot = Files.createTempDirectory("linkpoint-coil-split-test").toFile()
        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = tempRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            // Coil image client is separate from parcel media clients and enforces MODERN_TLS by default.
            assertNotSame(controller.directOkHttpClient, controller.imageOkHttpClient)
            assertNotSame(controller.cachingOkHttpClient, controller.imageOkHttpClient)
            assertEquals(listOf(ConnectionSpec.MODERN_TLS), controller.imageOkHttpClient.connectionSpecs)

            // Default Coil image client rejects cleartext HTTP to arbitrary public hosts.
            assertThrows(BlockedMediaTargetException::class.java) {
                controller.imageOkHttpClient.newCall(
                    Request.Builder().url("http://peace.str3am.com:8000/cover.jpg").build(),
                ).execute().use {
                    fail("Coil image client must reject cleartext public HTTP URLs by default")
                }
            }

            // Parcel media clients remain scoped for public HTTP parcel audio streams.
            assertTrue(ParcelMediaHttpGuard.isAllowedParcelMediaUrl("http://peace.str3am.com:8000/stream"))

            // Updating the narrow tile host policy rebuilds imageOkHttpClient and resetting restores MODERN_TLS only.
            val previousClient = controller.imageOkHttpClient
            val localPolicy = CoilImageHttpGuard.ImageHostPolicy.forMapServerUrl(
                mapServerUrl = "http://127.0.0.1:9000",
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            controller.updateImageHostPolicy(localPolicy)
            assertNotSame(previousClient, controller.imageOkHttpClient)
            assertEquals(localPolicy, controller.currentImageHostPolicy())
            assertEquals(
                listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT),
                controller.imageOkHttpClient.connectionSpecs,
            )

            controller.updateImageHostPolicy(CoilImageHttpGuard.ImageHostPolicy.STRICT_HTTPS_PUBLIC_ONLY)
            assertEquals(
                listOf(ConnectionSpec.MODERN_TLS),
                controller.imageOkHttpClient.connectionSpecs,
            )
        } finally {
            controller.release()
            val _ = tempRoot.deleteRecursively()
        }
    }
}
