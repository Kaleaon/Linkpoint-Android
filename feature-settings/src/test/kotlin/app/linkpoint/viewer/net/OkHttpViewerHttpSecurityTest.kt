package app.linkpoint.viewer.net

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.TrustedGridDomains
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.ui.selectHttpsSplashUrl
import app.linkpoint.viewer.ui.shouldBlockSplashNavigation
import app.linkpoint.viewer.ui.shouldBlockSplashSubresource
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.SocketFactory
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.xml.parsers.DocumentBuilderFactory

class OkHttpViewerHttpSecurityTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class ParsedNetworkSecurityConfig(
        val baseCleartextPermitted: Boolean?,
        val domainsByCleartext: Map<Boolean, Set<String>>,
        val deniedDomainIncludeSubdomains: Map<String, Boolean>,
        val permittedDomainIncludeSubdomains: Map<String, Boolean>,
    )

    private fun resolveRepoFile(relativePath: String): File {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
    }

    private fun readRepoFile(relativePath: String): String = resolveRepoFile(relativePath).readText()

    private fun parseNetworkSecurityConfig(relativePath: String): ParsedNetworkSecurityConfig {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(resolveRepoFile(relativePath))
        val baseNodes = doc.getElementsByTagName("base-config")
        val baseCleartext = if (baseNodes.length > 0) {
            (baseNodes.item(0) as Element).getAttribute("cleartextTrafficPermitted").toBooleanStrictOrNull()
        } else {
            null
        }
        val domainsByCleartext = mutableMapOf<Boolean, MutableSet<String>>()
        val deniedDomainIncludeSubdomains = linkedMapOf<String, Boolean>()
        val permittedDomainIncludeSubdomains = linkedMapOf<String, Boolean>()
        val domainConfigs = doc.getElementsByTagName("domain-config")
        for (i in 0 until domainConfigs.length) {
            val cfg = domainConfigs.item(i) as Element
            val permitted = cfg.getAttribute("cleartextTrafficPermitted").toBooleanStrictOrNull() ?: continue
            val bucket = domainsByCleartext.getOrPut(permitted) { linkedSetOf() }
            val domains = cfg.getElementsByTagName("domain")
            for (j in 0 until domains.length) {
                val domainEl = domains.item(j) as Element
                val domainName = domainEl.textContent.trim()
                val includeSubdomains =
                    domainEl.getAttribute("includeSubdomains").toBooleanStrictOrNull() ?: false
                bucket += domainName
                if (permitted) {
                    permittedDomainIncludeSubdomains[domainName] = includeSubdomains
                } else {
                    deniedDomainIncludeSubdomains[domainName] = includeSubdomains
                }
            }
        }
        return ParsedNetworkSecurityConfig(
            baseCleartext,
            domainsByCleartext,
            deniedDomainIncludeSubdomains,
            permittedDomainIncludeSubdomains,
        )
    }

    @Test
    fun defaultOkHttpViewerHttpBlocksLocalAndPrivateTargetsAndWebDavVerbs() = runBlocking {
        val localHits = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            localHits += "${ex.requestMethod} ${ex.requestURI.path}"
            val bytes = """{"id":"hit"}""".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val port = server.address.port
            val http = OkHttpViewerHttp()

            for (blockedUrl in listOf(
                "http://127.0.0.1:$port/local-env",
                "http://localhost:$port/local-env",
                "http://[::1]:$port/local-env",
                "http://10.0.2.2:9000/login",
                "http://192.168.1.10/api",
                "http://169.254.169.254/latest/meta-data/",
                "http://[::ffff:127.0.0.1]:$port/local-env",
            )) {
                assertThrows("Expected block for $blockedUrl", EndpointBlockedException::class.java) {
                    runBlocking { http.get(blockedUrl) }
                }
            }

            val ais = AisClient(HttpAisTransport(http), "http://127.0.0.1:$port/local-ais")
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { ais.moveCategory("folder-a", "folder-b") }
            }
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { ais.renameFolder("folder-a", "Renamed") }
            }

            assertTrue("Expected zero local HTTP hits, got $localHits", localHits.isEmpty())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpFollowsSameHostGetRedirectAndBlocksCrossHostPostRedirect() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val received = CopyOnWriteArrayList<String>()
        server.createContext("/start-get") { ex ->
            ex.responseHeaders.add("Location", "/final-get")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/final-get") { ex ->
            val body = "redirect-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/post-redirect") { ex ->
            received += "POST /post-redirect"
            ex.responseHeaders.add("Location", "http://localhost:${server.address.port}/steal")
            ex.sendResponseHeaders(307, -1)
            ex.close()
        }
        server.createContext("/steal") { ex ->
            received += "${ex.requestMethod} /steal"
            ex.sendResponseHeaders(200, 0)
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val localHttp = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)

            val getResp = localHttp.get("$base/start-get")
            assertEquals(200, getResp.status)
            assertEquals("redirect-ok", getResp.text)

            assertThrows(EndpointBlockedException::class.java) {
                runBlocking {
                    localHttp.post("$base/post-redirect", "secret".toByteArray(), "text/plain")
                }
            }
            assertFalse(received.any { it.contains("/steal") })
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpBlocksCrossHostRedirectsForAllMutationMethodsAndPreservesSameHostMutations() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val stolen = CopyOnWriteArrayList<String>()
        val sameHostCaptured = AtomicReference<Triple<String, String, String?>?>(null)
        val receivedGetRange = AtomicReference<String?>(null)

        val redirectStatuses = listOf(301, 302, 303, 307, 308)
        for (status in redirectStatuses) {
            server.createContext("/cross-host-$status") { ex ->
                val _ = ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.add("Location", "http://localhost:${server.address.port}/steal")
                ex.sendResponseHeaders(status, -1)
                ex.close()
            }
            server.createContext("/same-host-$status") { ex ->
                val _ = ex.requestBody.use { it.readBytes() }
                ex.responseHeaders.add("Location", "/same-host-final")
                ex.sendResponseHeaders(status, -1)
                ex.close()
            }
        }
        server.createContext("/same-host-final") { ex ->
            val bodyText = ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
            sameHostCaptured.set(Triple(ex.requestMethod, bodyText, ex.requestHeaders.getFirst("Content-Type")))
            val resp = "ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/cross-host-get") { ex ->
            ex.responseHeaders.add("Location", "http://localhost:${server.address.port}/final-get")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/final-get") { ex ->
            receivedGetRange.set(ex.requestHeaders.getFirst("Range"))
            val resp = "range-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(206, resp.size.toLong())
            ex.responseBody.use { it.write(resp) }
        }
        server.createContext("/steal") { ex ->
            stolen += "${ex.requestMethod} /steal"
            val _ = ex.requestBody.use { it.readBytes() }
            ex.sendResponseHeaders(200, 0)
            ex.close()
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val localHttp = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val payload = """{"op":"mutate"}"""
            val mutationMethods = listOf("POST", "PUT", "PATCH", "DELETE", "MOVE", "COPY")

            for (method in mutationMethods) {
                for (status in redirectStatuses) {
                    val _ = assertThrows(
                        "Expected cross-host HTTP $status redirect for $method to be blocked",
                        EndpointBlockedException::class.java,
                    ) {
                        runBlocking {
                            val _ = localHttp.request(
                                method = method,
                                url = "$base/cross-host-$status",
                                body = payload.toByteArray(Charsets.UTF_8),
                                contentType = "application/json",
                            )
                        }
                    }
                }
            }
            assertTrue("Expected zero cross-host hits on /steal, got $stolen", stolen.isEmpty())

            for (method in mutationMethods) {
                for (status in redirectStatuses) {
                    sameHostCaptured.set(null)
                    val resp = localHttp.request(
                        method = method,
                        url = "$base/same-host-$status",
                        body = payload.toByteArray(Charsets.UTF_8),
                        contentType = "application/json",
                    )
                    assertEquals(200, resp.status)
                    val captured = sameHostCaptured.get()
                    assertNotNull("Expected same-host target hit for $method HTTP $status", captured)
                    assertEquals(method, captured!!.first)
                    assertEquals(payload, captured.second)
                    assertTrue(
                        "Expected Content-Type application/json for $method HTTP $status, got ${captured.third}",
                        captured.third.orEmpty().startsWith("application/json"),
                    )
                }
            }

            // Cross-host GET redirect continues to preserve Range headers
            val getResp = localHttp.get(
                url = "$base/cross-host-get",
                headers = mapOf("Range" to "bytes=0-1023"),
            )
            assertEquals(206, getResp.status)
            assertEquals("range-ok", getResp.text)
            assertEquals("bytes=0-1023", receivedGetRange.get())
        } finally {
            server.stop(0)
        }
    }

    private fun generateLoopbackServerSslContext(): SSLContext {
        val password = "changeit".toCharArray()
        val keystoreFile = Files.createTempFile("okhttp-redirect-tls-", ".p12").toFile()
        val _ = keystoreFile.delete()
        try {
            val keytoolBin = File(System.getProperty("java.home"), "bin/keytool").absolutePath
            val cmd = listOf(
                keytoolBin,
                "-genkeypair",
                "-alias",
                "server",
                "-keyalg",
                "RSA",
                "-keysize",
                "2048",
                "-validity",
                "1",
                "-dname",
                "CN=127.0.0.1",
                "-ext",
                "SAN=ip:127.0.0.1",
                "-keystore",
                keystoreFile.absolutePath,
                "-storetype",
                "PKCS12",
                "-storepass",
                String(password),
                "-keypass",
                String(password),
            )
            val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
            val output = proc.inputStream.bufferedReader().readText()
            val exitCode = proc.waitFor()
            assertEquals("keytool failed: $output", 0, exitCode)

            val ks = KeyStore.getInstance("PKCS12")
            keystoreFile.inputStream().use { ks.load(it, password) }

            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, password)
            return SSLContext.getInstance("TLS").apply {
                init(kmf.keyManagers, null, null)
            }
        } finally {
            val _ = keystoreFile.delete()
        }
    }

    @Test
    fun isSameOriginComparesSchemeHostAndEffectivePort() {
        assertTrue(
            OkHttpViewerHttp.isSameOrigin(
                URI("https://example.com/a"),
                URI("https://example.com/b"),
            ),
        )
        assertTrue(
            OkHttpViewerHttp.isSameOrigin(
                URI("HTTPS://Example.COM:443/a"),
                URI("https://example.com/b"),
            ),
        )
        assertTrue(
            OkHttpViewerHttp.isSameOrigin(
                URI("http://example.com:80/a"),
                URI("http://EXAMPLE.COM/b"),
            ),
        )
        assertFalse(
            OkHttpViewerHttp.isSameOrigin(
                URI("https://example.com:8443/a"),
                URI("https://example.com:9443/b"),
            ),
        )
        assertFalse(
            OkHttpViewerHttp.isSameOrigin(
                URI("https://example.com/a"),
                URI("http://example.com/b"),
            ),
        )
        assertFalse(
            OkHttpViewerHttp.isSameOrigin(
                URI("http://example.com/a"),
                URI("https://example.com/b"),
            ),
        )
        assertFalse(
            OkHttpViewerHttp.isSameOrigin(
                URI("https://a.example.com/a"),
                URI("https://b.example.com/b"),
            ),
        )
    }

    @Test
    fun sameOriginRedirectRetainsCredentialsRangeAcceptAndPostBody() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val getFinalHeaders = AtomicReference<Map<String, String>>(emptyMap())
        val postFinalMethod = AtomicReference<String>("")
        val postFinalBody = AtomicReference<String>("")
        val postFinalHeaders = AtomicReference<Map<String, String>>(emptyMap())

        server.createContext("/start-get") { ex ->
            ex.responseHeaders.add("Location", "/final-get")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/final-get") { ex ->
            getFinalHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "same-origin-get".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/start-post") { ex ->
            ex.requestBody.use { val _ = it.readBytes() }
            ex.responseHeaders.add("Location", "/final-post")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/final-post") { ex ->
            postFinalMethod.set(ex.requestMethod)
            postFinalBody.set(ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
            postFinalHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "same-origin-post".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val headers = mapOf(
                "Authorization" to "Bearer secret-token",
                "Cookie" to "session=abc123",
                "Range" to "bytes=0-1023",
                "Accept" to "application/vnd.ll.mesh",
            )

            val getResp = http.get("$base/start-get", headers = headers)
            assertEquals(200, getResp.status)
            assertEquals("same-origin-get", getResp.text)
            assertEquals("Bearer secret-token", getFinalHeaders.get()["authorization"])
            assertEquals("session=abc123", getFinalHeaders.get()["cookie"])
            assertEquals("bytes=0-1023", getFinalHeaders.get()["range"])
            assertEquals("application/vnd.ll.mesh", getFinalHeaders.get()["accept"])

            val postResp = http.post(
                "$base/start-post",
                "<llsd><string>payload</string></llsd>".toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
                headers = headers,
            )
            assertEquals(200, postResp.status)
            assertEquals("same-origin-post", postResp.text)
            assertEquals("POST", postFinalMethod.get())
            assertEquals("<llsd><string>payload</string></llsd>", postFinalBody.get())
            assertEquals("Bearer secret-token", postFinalHeaders.get()["authorization"])
            assertEquals("session=abc123", postFinalHeaders.get()["cookie"])
            assertEquals("bytes=0-1023", postFinalHeaders.get()["range"])
            assertEquals("application/vnd.ll.mesh", postFinalHeaders.get()["accept"])
            assertTrue(
                postFinalHeaders.get()["content-type"].orEmpty().startsWith("application/llsd+xml"),
            )
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun sameHostPortChangeRedirectStripsCredentialsAndPreservesRangeAcceptAndPostBody() = runBlocking {
        val targetServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val sourceServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val getTargetHeaders = AtomicReference<Map<String, String>>(emptyMap())
        val postTargetMethod = AtomicReference<String>("")
        val postTargetBody = AtomicReference<String>("")
        val postTargetHeaders = AtomicReference<Map<String, String>>(emptyMap())

        targetServer.createContext("/target-get") { ex ->
            getTargetHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "port-change-get".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        targetServer.createContext("/target-post") { ex ->
            postTargetMethod.set(ex.requestMethod)
            postTargetBody.set(ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
            postTargetHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "port-change-post".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        targetServer.start()

        val targetPort = targetServer.address.port
        sourceServer.createContext("/start-get") { ex ->
            ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-get")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        sourceServer.createContext("/start-post") { ex ->
            ex.requestBody.use { val _ = it.readBytes() }
            ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-post")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        sourceServer.start()

        try {
            val sourceBase = "http://127.0.0.1:${sourceServer.address.port}"
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val mixedCaseHeaders = mapOf(
                "authorization" to "Bearer secret-token",
                "COOKIE" to "session=abc123",
                "Range" to "bytes=0-4095",
                "Accept" to "image/x-j2c",
            )

            val getResp = http.get("$sourceBase/start-get", headers = mixedCaseHeaders)
            assertEquals(200, getResp.status)
            assertEquals("port-change-get", getResp.text)
            assertNull(getTargetHeaders.get()["authorization"])
            assertNull(getTargetHeaders.get()["cookie"])
            assertEquals("bytes=0-4095", getTargetHeaders.get()["range"])
            assertEquals("image/x-j2c", getTargetHeaders.get()["accept"])

            val postResp = http.post(
                "$sourceBase/start-post",
                "<llsd><integer>42</integer></llsd>".toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
                headers = mixedCaseHeaders,
            )
            assertEquals(200, postResp.status)
            assertEquals("port-change-post", postResp.text)
            assertEquals("POST", postTargetMethod.get())
            assertEquals("<llsd><integer>42</integer></llsd>", postTargetBody.get())
            assertNull(postTargetHeaders.get()["authorization"])
            assertNull(postTargetHeaders.get()["cookie"])
            assertEquals("bytes=0-4095", postTargetHeaders.get()["range"])
            assertEquals("image/x-j2c", postTargetHeaders.get()["accept"])
            assertTrue(
                postTargetHeaders.get()["content-type"].orEmpty().startsWith("application/llsd+xml"),
            )
        } finally {
            sourceServer.stop(0)
            targetServer.stop(0)
        }
    }

    @Test
    fun crossHostGetRedirectStripsCredentialsAndPreservesRangeAndAccept() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val targetHeaders = AtomicReference<Map<String, String>>(emptyMap())

        server.createContext("/start") { ex ->
            ex.responseHeaders.add("Location", "http://localhost:${server.address.port}/final")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.createContext("/final") { ex ->
            targetHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "cross-host-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val resp = http.get(
                "http://127.0.0.1:${server.address.port}/start",
                headers = mapOf(
                    "Authorization" to "Bearer secret-token",
                    "Cookie" to "session=abc123",
                    "Range" to "bytes=100-199",
                    "Accept" to "application/vnd.ll.mesh",
                ),
            )
            assertEquals(200, resp.status)
            assertEquals("cross-host-ok", resp.text)
            assertNull(targetHeaders.get()["authorization"])
            assertNull(targetHeaders.get()["cookie"])
            assertEquals("bytes=100-199", targetHeaders.get()["range"])
            assertEquals("application/vnd.ll.mesh", targetHeaders.get()["accept"])
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun httpsToHttpDowngradeRedirectStripsCredentialsAndPreservesRangeAndAccept() = runBlocking {
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val httpsServer = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val httpTargetHeaders = AtomicReference<Map<String, String>>(emptyMap())

        httpServer.createContext("/cleartext-target") { ex ->
            httpTargetHeaders.set(
                ex.requestHeaders.entries.associate { (k, v) -> k.lowercase() to v.joinToString(", ") },
            )
            val body = "downgrade-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        httpServer.start()

        httpsServer.httpsConfigurator = HttpsConfigurator(generateLoopbackServerSslContext())
        httpsServer.createContext("/start-https") { ex ->
            ex.responseHeaders.add(
                "Location",
                "http://127.0.0.1:${httpServer.address.port}/cleartext-target",
            )
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        httpsServer.start()

        try {
            val policy = EndpointPolicy.forGrid(
                allowsLocal = true,
                allowCleartextCaps = true,
                allowInsecureTls = true,
            )
            val http = OkHttpViewerHttp(endpointPolicy = policy)
            val resp = http.get(
                "https://127.0.0.1:${httpsServer.address.port}/start-https",
                headers = mapOf(
                    "Authorization" to "Bearer secret-token",
                    "Cookie" to "session=abc123",
                    "Range" to "bytes=0-2047",
                    "Accept" to "image/x-j2c",
                ),
            )
            assertEquals(200, resp.status)
            assertEquals("downgrade-ok", resp.text)
            assertNull(httpTargetHeaders.get()["authorization"])
            assertNull(httpTargetHeaders.get()["cookie"])
            assertEquals("bytes=0-2047", httpTargetHeaders.get()["range"])
            assertEquals("image/x-j2c", httpTargetHeaders.get()["accept"])
        } finally {
            httpsServer.stop(0)
            httpServer.stop(0)
        }
    }

    @Test
    fun splashWebViewHelpersEnforceHttpsOnlyAndManifestUsesNetworkSecurityConfig() {
        assertEquals(
            "https://viewer-splash.secondlife.com/",
            selectHttpsSplashUrl(
                "http://insecure.example.org/welcome",
                "https://127.0.0.1:8443/probe",
                "https://localhost:8443/probe",
                "https://[::1]:8443/probe",
                "https://169.254.169.254/latest/meta-data/",
                "https://192.168.1.1/admin",
                "https://viewer-splash.secondlife.com/",
            ),
        )
        assertEquals(
            "",
            selectHttpsSplashUrl(
                "http://insecure.example.org/welcome",
                "javascript:alert(1)",
                "file:///etc/passwd",
                "https://127.0.0.1:8443/probe",
                "https://localhost:8443/probe",
                "https://[::1]:8443/probe",
                "https://169.254.169.254/latest/meta-data/",
                "https://192.168.1.1/admin",
            ),
        )

        assertFalse(shouldBlockSplashNavigation("https://www.osgrid.org/index.php/welcome"))
        assertTrue(shouldBlockSplashNavigation("http://www.osgrid.org/index.php/welcome"))
        assertTrue(shouldBlockSplashNavigation("https://user:pass@www.osgrid.org/"))
        assertTrue(shouldBlockSplashNavigation("javascript:alert(1)"))
        for (nonPublic in listOf(
            "https://127.0.0.1:8443/probe",
            "https://localhost:8443/probe",
            "https://[::1]:8443/probe",
            "https://169.254.169.254/latest/meta-data/",
            "https://192.168.1.1/admin",
            "https://10.0.2.2/internal",
            "https://100.64.0.1/cgnat",
            "https://printer.local/status",
        )) {
            assertTrue("Expected splash navigation block for $nonPublic", shouldBlockSplashNavigation(nonPublic))
        }

        val dnsLookups = AtomicInteger(0)
        val publicResolverPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
            dnsLookups.incrementAndGet()
            when (host) {
                "viewer-splash.secondlife.com" -> listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))

                "rebind-loopback.example.test" -> listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))

                "rebind-mixed.example.test" -> listOf(
                    InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)),
                    InetAddress.getByAddress(host, byteArrayOf(192.toByte(), 168.toByte(), 1, 1)),
                )

                "metadata.example.test" -> listOf(InetAddress.getByAddress(host, byteArrayOf(169.toByte(), 254.toByte(), 169.toByte(), 254.toByte())))

                else -> throw java.net.UnknownHostException(host)
            }
        }
        assertFalse(shouldBlockSplashSubresource("https://viewer-splash.secondlife.com/index.html", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://rebind-loopback.example.test/beacon", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://rebind-mixed.example.test/beacon", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://metadata.example.test/latest/meta-data/", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://unresolvable.example.invalid/script.js", publicResolverPolicy))

        val lookupsBeforeLiteralChecks = dnsLookups.get()
        assertTrue(shouldBlockSplashSubresource("https://127.0.0.1:8443/probe", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://localhost:8443/probe", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://[::1]:8443/probe", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://169.254.169.254/latest/meta-data/", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("https://192.168.1.1/admin", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource("http://viewer-splash.secondlife.com/insecure.js", publicResolverPolicy))
        assertTrue(shouldBlockSplashSubresource(null, publicResolverPolicy))
        assertEquals(
            "Syntactically blocked literals and non-HTTPS URLs must fail before DNS resolution",
            lookupsBeforeLiteralChecks,
            dnsLookups.get(),
        )

        val manifest = readRepoFile("app/src/main/AndroidManifest.xml")
        assertFalse(manifest.contains("usesCleartextTraffic=\"true\""))
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))

        // Parcel streams live on arbitrary third-party hosts and are commonly
        // plain HTTP, so the platform base permits cleartext while Linden Lab
        // and GitHub hosts stay cleartext-denied by the more specific
        // domain-config. Third-party OpenSim grids (osgrid.org, kitely.com)
        // are governed per-grid in code (Grid.allowCleartextCaps), never
        // globally blocked at the OS level. Both Agni and Aditi ViewerAsset
        // CDNs are explicitly exempted in main and debug.
        val expectedDeniedDomains = setOf(
            "lindenlab.com",
            "secondlife.com",
            "secondlife.io",
            "secondlifegrid.net",
            "github.com",
            "api.github.com",
            "githubusercontent.com",
        )
        val perGridOpenSimDomains = setOf("osgrid.org", "kitely.com")
        val expectedCdnPermittedDomains = setOf(
            "asset-cdn.glb.agni.lindenlab.com",
            "asset-cdn.glb.aditi.lindenlab.com",
        )

        val mainNsc = parseNetworkSecurityConfig("app/src/main/res/xml/network_security_config.xml")
        assertEquals(true, mainNsc.baseCleartextPermitted)
        val mainDeniedDomains = mainNsc.domainsByCleartext[false].orEmpty()
        for (domain in expectedDeniedDomains) {
            assertTrue("Expected $domain in main network_security_config.xml deny list", domain in mainDeniedDomains)
        }
        for (domain in perGridOpenSimDomains) {
            assertFalse("Expected $domain NOT in main network_security_config.xml deny list", domain in mainDeniedDomains)
        }
        val mainPermittedDomains = mainNsc.domainsByCleartext[true].orEmpty()
        for (domain in expectedCdnPermittedDomains) {
            assertTrue(
                "Expected $domain in main network_security_config.xml permit list",
                domain in mainPermittedDomains,
            )
            assertEquals(
                "Expected includeSubdomains=\"true\" for $domain in main network_security_config.xml",
                true,
                mainNsc.permittedDomainIncludeSubdomains[domain],
            )
        }

        val debugNsc = parseNetworkSecurityConfig("app/src/debug/res/xml/network_security_config.xml")
        assertEquals(true, debugNsc.baseCleartextPermitted)
        val debugDeniedDomains = debugNsc.domainsByCleartext[false].orEmpty()
        for (domain in expectedDeniedDomains) {
            assertTrue("Expected $domain in debug network_security_config.xml deny list", domain in debugDeniedDomains)
        }
        for (domain in perGridOpenSimDomains) {
            assertFalse("Expected $domain NOT in debug network_security_config.xml deny list", domain in debugDeniedDomains)
        }
        val debugPermittedDomains = debugNsc.domainsByCleartext[true].orEmpty()
        for (domain in expectedCdnPermittedDomains) {
            assertTrue(
                "Expected $domain in debug network_security_config.xml permit list",
                domain in debugPermittedDomains,
            )
            assertEquals(
                "Expected includeSubdomains=\"true\" for $domain in debug network_security_config.xml",
                true,
                debugNsc.permittedDomainIncludeSubdomains[domain],
            )
        }
        assertTrue("127.0.0.1" in debugPermittedDomains)
        assertTrue("localhost" in debugPermittedDomains)
        assertTrue("10.0.2.2" in debugPermittedDomains)

        val splashSrc = readRepoFile("feature-settings/src/main/kotlin/app/linkpoint/viewer/ui/GridSplashPanel.kt")
        assertTrue(splashSrc.contains("WebSettings.MIXED_CONTENT_NEVER_ALLOW"))
        assertFalse(splashSrc.contains("MIXED_CONTENT_COMPATIBILITY_MODE"))
    }

    @Test
    fun pooledRequestsAndSameHostRedirectPerformSingleDnsLookup() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/pooled") { ex ->
            val body = "pooled-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/start-redirect") { ex ->
            ex.responseHeaders.add("Location", "/final-redirect")
            ex.sendResponseHeaders(302, 0)
            ex.responseBody.close()
        }
        server.createContext("/final-redirect") { ex ->
            val body = "redirect-pooled-ok".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port

            val pooledLookups = AtomicInteger(0)
            val pooledPolicy = EndpointPolicy.withResolver(allowsLocal = true) { host ->
                pooledLookups.incrementAndGet()
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
            val pooledHttp = OkHttpViewerHttp(endpointPolicy = pooledPolicy)
            repeat(10) {
                val resp = pooledHttp.get("http://pooled.example.invalid:$port/pooled")
                assertEquals(200, resp.status)
                assertEquals("pooled-ok", resp.text)
            }
            assertEquals("Expected 1 total DNS lookup across 10 sequential pooled requests", 1, pooledLookups.get())

            val redirectLookups = AtomicInteger(0)
            val redirectPolicy = EndpointPolicy.withResolver(allowsLocal = true) { host ->
                redirectLookups.incrementAndGet()
                listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
            }
            val redirectHttp = OkHttpViewerHttp(endpointPolicy = redirectPolicy)
            val redirectResp = redirectHttp.get("http://redirect.example.invalid:$port/start-redirect")
            assertEquals(200, redirectResp.status)
            assertEquals("redirect-pooled-ok", redirectResp.text)
            assertEquals("Expected 1 total DNS lookup for a same-host redirect", 1, redirectLookups.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun dynamicPolicySwitchFromAllowLocalToPublicOnlyBlocksWarmPooledConnection() = runBlocking {
        val serverHits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ping") { ex ->
            serverHits.incrementAndGet()
            val body = "pong".toByteArray(Charsets.UTF_8)
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val port = server.address.port

            // 1. Direct 127.0.0.1 warm pooled connection blocked after ALLOW_LOCAL -> PUBLIC_ONLY
            val literalPolicyRef = AtomicReference(EndpointPolicy.ALLOW_LOCAL)
            val literalHttp = OkHttpViewerHttp(
                endpointPolicy = EndpointPolicy.dynamic { literalPolicyRef.get() },
            )
            val warmResp = literalHttp.get("http://127.0.0.1:$port/ping")
            assertEquals(200, warmResp.status)
            assertEquals(1, serverHits.get())

            literalPolicyRef.set(EndpointPolicy.PUBLIC_ONLY)
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { literalHttp.get("http://127.0.0.1:$port/ping") }
            }
            assertEquals("Expected 0 additional server hits after switching to PUBLIC_ONLY", 1, serverHits.get())

            // 2. Hostname-backed warm pooled connection to 127.0.0.1 blocked by network interceptor
            val hostPolicyRef = AtomicReference(
                EndpointPolicy.withResolver(allowsLocal = true) { host ->
                    listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
                },
            )
            val hostHttp = OkHttpViewerHttp(
                endpointPolicy = EndpointPolicy.dynamic { hostPolicyRef.get() },
            )
            val warmHostResp = hostHttp.get("http://warm-local.example.invalid:$port/ping")
            assertEquals(200, warmHostResp.status)
            assertEquals(2, serverHits.get())

            hostPolicyRef.set(EndpointPolicy.PUBLIC_ONLY)
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { hostHttp.get("http://warm-local.example.invalid:$port/ping") }
            }
            assertEquals("Expected 0 additional server hits on stale pooled hostname socket", 2, serverHits.get())
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun httpsPolicyClientConfiguresModernTlsOnly() {
        val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        assertEquals(
            "httpsPolicyClient must enforce ConnectionSpec.MODERN_TLS only",
            listOf(ConnectionSpec.MODERN_TLS),
            http.httpsPolicyClient.connectionSpecs,
        )
        assertThrows(IOException::class.java) {
            http.httpsPolicyClient.newCall(
                Request.Builder().url("http://127.0.0.1:9/cleartext-not-allowed").build(),
            ).execute().use {
                fail("httpsPolicyClient must reject cleartext http:// requests")
            }
        }
    }

    @Test
    fun dnsRebindingPublicToLoopbackNeverContactsLoopbackAndResolvesOnce() = runBlocking {
        val loopbackHits = AtomicInteger(0)
        val lookupCount = AtomicInteger(0)

        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { listener ->
            val acceptJob = launch(liveIoTestDispatcher()) {
                try {
                    while (true) {
                        listener.accept().use { sock ->
                            loopbackHits.incrementAndGet()
                            sock.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Length: 8\r\n\r\nPROBE_OK".toByteArray())
                                flush()
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            try {
                val rebindingPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
                    val call = lookupCount.incrementAndGet()
                    if (call == 1) {
                        // TEST-NET-1 (RFC 5737) public address passes PUBLIC_ONLY on lookup 1
                        listOf(InetAddress.getByAddress(host, byteArrayOf(192.toByte(), 0, 2, 1)))
                    } else {
                        // Rebinds to loopback on lookup 2 if transport re-resolves DNS
                        listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
                    }
                }
                val http = OkHttpViewerHttp(endpointPolicy = rebindingPolicy)

                try {
                    http.get("http://rebind.example.invalid:${listener.localPort}/probe", timeoutMs = 400)
                    fail("Expected IOException connecting to pinned 192.0.2.1")
                } catch (_: IOException) {
                    // Expected connect timeout or network unreachable to 192.0.2.1
                }

                assertEquals("Expected exactly one DNS lookup for the single hop", 1, lookupCount.get())
                assertEquals("Loopback listener must never be contacted", 0, loopbackHits.get())
            } finally {
                acceptJob.cancel()
            }
        }
    }

    @Test
    fun networkSecurityConfigsDenyCleartextForAllTrustedGridDomains() {
        val mainConfigPath = "app/src/main/res/xml/network_security_config.xml"
        val debugConfigPath = "app/src/debug/res/xml/network_security_config.xml"
        val parsedByPath = listOf(mainConfigPath, debugConfigPath).associateWith { parseNetworkSecurityConfig(it) }
        for ((path, parsed) in parsedByPath) {
            val deniedDomains = parsed.domainsByCleartext[false].orEmpty()
            for (domain in TrustedGridDomains.DOMAINS) {
                assertTrue(
                    "$path must deny cleartext traffic for trusted domain $domain",
                    domain in deniedDomains,
                )
                assertEquals(
                    "$path must set includeSubdomains=\"true\" for trusted domain $domain",
                    true,
                    parsed.deniedDomainIncludeSubdomains[domain],
                )
            }
        }

        val mainNsc = parsedByPath.getValue(mainConfigPath)
        val debugNsc = parsedByPath.getValue(debugConfigPath)
        val debugOnlyLoopbackPermits = mapOf(
            "127.0.0.1" to false,
            "localhost" to false,
            "10.0.2.2" to false,
        )
        assertEquals(
            "$debugConfigPath permitted domains must match $mainConfigPath plus loopback hosts",
            mainNsc.domainsByCleartext[true].orEmpty() + debugOnlyLoopbackPermits.keys,
            debugNsc.domainsByCleartext[true].orEmpty(),
        )
        assertEquals(
            "$debugConfigPath permitted domain includeSubdomains must match $mainConfigPath plus loopback hosts",
            mainNsc.permittedDomainIncludeSubdomains + debugOnlyLoopbackPermits,
            debugNsc.permittedDomainIncludeSubdomains,
        )
    }

    @Test
    fun okHttpViewerHttpAllowsSecondLifeIoHttpsOverPrivateProxyAndBlocksCleartextAndSpoofed() = runBlocking {
        val sentinel = "simulated-connect-after-policy-pass"
        val socketAttempts = AtomicInteger(0)
        val failingSocketFactory = object : SocketFactory() {
            private fun abort(): Nothing {
                socketAttempts.incrementAndGet()
                throw IOException(sentinel)
            }

            override fun createSocket(): Socket = abort()
            override fun createSocket(host: String, port: Int): Socket = abort()
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket = abort()
            override fun createSocket(host: InetAddress, port: Int): Socket = abort()
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket = abort()
        }
        val baseClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .socketFactory(failingSocketFactory)
            .build()

        val proxyAddresses = listOf(
            InetAddress.getByAddress(byteArrayOf(10, 20, 13, 21)), // RFC 1918
            InetAddress.getByAddress(byteArrayOf(100, 64, 1, 10)), // CGNAT
            InetAddress.getByName("fd00::1"), // ULA IPv6
        )

        for (proxy in proxyAddresses) {
            val policy = EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) }
            val http = OkHttpViewerHttp(baseClient = baseClient, endpointPolicy = policy)

            for (allowedUrl in listOf(
                "https://simhost-01.agni.secondlife.io:12043/cap/eq",
                "https://simhost-02.aditi.secondlife.io:12043/cap/tex",
                "https://status.secondlifegrid.net/api/v2/summary.json",
            )) {
                val before = socketAttempts.get()
                val thrown = assertThrows(IOException::class.java) {
                    runBlocking { http.get(allowedUrl) }
                }
                assertFalse(
                    "Expected HTTPS $allowedUrl over $proxy to pass EndpointPolicy, got $thrown",
                    thrown is EndpointBlockedException,
                )
                assertEquals(sentinel, thrown.message)
                assertEquals(before + 1, socketAttempts.get())
            }

            val insecureHttp = OkHttpViewerHttp(
                baseClient = baseClient,
                endpointPolicy = EndpointPolicy.withResolver(allowsLocal = false, allowInsecureTls = true) { listOf(proxy) },
            )
            val beforeInsecureAttempt = socketAttempts.get()
            assertThrows(EndpointBlockedException::class.java) {
                runBlocking { insecureHttp.get("https://simhost-01.agni.secondlife.io:12043/cap/eq") }
            }
            assertEquals("Insecure TLS must not reach a private proxy socket", beforeInsecureAttempt, socketAttempts.get())

            for (blockedUrl in listOf(
                "http://simhost-01.agni.secondlife.io:12043/cap/eq",
                "https://evilsecondlife.io/cap/eq",
                "https://simhost.agni.secondlife.io.evil.example/cap/eq",
            )) {
                val before = socketAttempts.get()
                assertThrows(
                    "Expected EndpointBlockedException for $blockedUrl over $proxy",
                    EndpointBlockedException::class.java,
                ) {
                    runBlocking { http.get(blockedUrl) }
                }
                assertEquals(
                    "Blocked URL $blockedUrl must never reach socket creation",
                    before,
                    socketAttempts.get(),
                )
            }
        }
    }

    @Test
    fun insecureTlsClientKeepsStrictProxyDnsAcrossDynamicPolicyChanges() {
        val host = "login.agni.lindenlab.com"
        val proxy = InetAddress.getByAddress(byteArrayOf(10, 20, 13, 21))
        val insecurePolicy = EndpointPolicy.withResolver(
            allowsLocal = false,
            allowInsecureTls = true,
        ) { listOf(proxy) }
        val policy = AtomicReference(insecurePolicy)
        val http = OkHttpViewerHttp(endpointPolicy = EndpointPolicy.dynamic { policy.get() })
        val insecureClient = http.insecureTlsPolicyClient

        assertThrows(EndpointBlockedException::class.java) {
            insecureClient.dns.lookup(host)
        }
        policy.set(EndpointPolicy.withResolver(allowsLocal = false) { listOf(proxy) })
        // An already selected insecure client must not inherit the verified
        // client's DNS exception after the active policy changes.
        assertThrows(EndpointBlockedException::class.java) {
            insecureClient.dns.lookup(host)
        }
        assertEquals(listOf(proxy), http.httpsPolicyClient.dns.lookup(host))

        policy.set(
            EndpointPolicy.withResolver(allowsLocal = true, allowInsecureTls = true) { listOf(proxy) },
        )
        assertEquals(listOf(proxy), insecureClient.dns.lookup(host))
    }

    @Test
    fun okHttpViewerHttpVerifiesPinnedSelfSignedTlsFingerprintAndRejectsMismatchAndUnpinned(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-okhttp-pinned-tls").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
            requireTls = true,
        ).start()
        try {
            val fp = server.endpoint.tlsCertSha256Fingerprint!!
            val infoUrl = "https://127.0.0.1:${server.endpoint.httpPort}/get_grid_info"

            // 1. Matching SHA-256 fingerprint succeeds without allowInsecureTls.
            val pinnedPolicy = EndpointPolicy.forGrid(
                allowsLocal = true,
                allowCleartextCaps = false,
                allowInsecureTls = false,
                tlsFingerprintSha256 = fp,
            )
            val pinnedHttp = OkHttpViewerHttp(endpointPolicy = pinnedPolicy)
            val resp = pinnedHttp.get(infoUrl)
            assertEquals(200, resp.status)
            assertTrue(resp.text.contains("<login>https://127.0.0.1:${server.endpoint.httpPort}/login</login>"))

            // 2. Mismatched SHA-256 fingerprint is rejected during TLS handshake.
            val wrongFp = "00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF"
            val mismatchPolicy = EndpointPolicy.forGrid(
                allowsLocal = true,
                allowCleartextCaps = false,
                allowInsecureTls = false,
                tlsFingerprintSha256 = wrongFp,
            )
            val mismatchHttp = OkHttpViewerHttp(endpointPolicy = mismatchPolicy)
            assertThrows(SSLHandshakeException::class.java) {
                runBlocking { mismatchHttp.get(infoUrl) }
            }

            // 3. Null tlsFingerprintSha256 never uses the pinned trust manager and rejects self-signed certs.
            val unpinnedPolicy = EndpointPolicy.forGrid(
                allowsLocal = true,
                allowCleartextCaps = false,
                allowInsecureTls = false,
                tlsFingerprintSha256 = null,
            )
            val unpinnedHttp = OkHttpViewerHttp(endpointPolicy = unpinnedPolicy)
            assertThrows(SSLHandshakeException::class.java) {
                runBlocking { unpinnedHttp.get(infoUrl) }
            }
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun okHttpViewerHttpLoopbackPlainHttpRemainsCompatibleWithoutPinning(): Unit = runBlocking {
        val dir = Files.createTempDirectory("linkpoint-okhttp-loopback-http").toFile()
        val server = LocalGridServer(
            storageFile = dir.resolve("residents.properties"),
            advertisedHost = "127.0.0.1",
            httpPort = 0,
            udpPort = 0,
        ).start()
        try {
            val policy = EndpointPolicy.forGrid(
                allowsLocal = true,
                allowCleartextCaps = true,
                allowInsecureTls = false,
                tlsFingerprintSha256 = null,
            )
            val http = OkHttpViewerHttp(endpointPolicy = policy)
            val resp = http.get("http://127.0.0.1:${server.endpoint.httpPort}/get_grid_info")
            assertEquals(200, resp.status)
            assertTrue(resp.text.contains("<login>http://127.0.0.1:${server.endpoint.httpPort}/login</login>"))
        } finally {
            server.close()
            val _ = dir.deleteRecursively()
        }
    }
}
