package app.linkpoint.viewer.net

import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.ui.selectHttpsSplashUrl
import app.linkpoint.viewer.ui.shouldBlockSplashNavigation
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OkHttpViewerHttpSecurityTest {

    private fun readRepoFile(relativePath: String): String {
        val candidates = listOf(File(relativePath), File("..", relativePath))
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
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
    fun splashWebViewHelpersEnforceHttpsOnlyAndManifestUsesNetworkSecurityConfig() {
        assertEquals(
            "https://viewer-splash.secondlife.com/",
            selectHttpsSplashUrl("http://insecure.example.org/welcome", "https://viewer-splash.secondlife.com/"),
        )
        assertEquals(
            "",
            selectHttpsSplashUrl("http://insecure.example.org/welcome", "javascript:alert(1)", "file:///etc/passwd"),
        )

        assertFalse(shouldBlockSplashNavigation("https://www.osgrid.org/index.php/welcome"))
        assertTrue(shouldBlockSplashNavigation("http://www.osgrid.org/index.php/welcome"))
        assertTrue(shouldBlockSplashNavigation("https://user:pass@www.osgrid.org/"))
        assertTrue(shouldBlockSplashNavigation("javascript:alert(1)"))

        val manifest = readRepoFile("app/src/main/AndroidManifest.xml")
        assertFalse(manifest.contains("usesCleartextTraffic=\"true\""))
        assertTrue(manifest.contains("android:networkSecurityConfig=\"@xml/network_security_config\""))

        val mainNsc = readRepoFile("app/src/main/res/xml/network_security_config.xml")
        assertTrue(mainNsc.contains("cleartextTrafficPermitted=\"false\""))
        assertFalse(mainNsc.contains("cleartextTrafficPermitted=\"true\""))

        val debugNsc = readRepoFile("app/src/debug/res/xml/network_security_config.xml")
        assertTrue(debugNsc.contains("cleartextTrafficPermitted=\"false\""))
        assertTrue(debugNsc.contains(">127.0.0.1<"))
        assertTrue(debugNsc.contains(">localhost<"))
        assertTrue(debugNsc.contains(">10.0.2.2<"))

        val splashSrc = readRepoFile("app/src/main/kotlin/app/linkpoint/viewer/ui/GridSplashPanel.kt")
        assertTrue(splashSrc.contains("WebSettings.MIXED_CONTENT_NEVER_ALLOW"))
        assertFalse(splashSrc.contains("MIXED_CONTENT_COMPATIBILITY_MODE"))
    }
}
