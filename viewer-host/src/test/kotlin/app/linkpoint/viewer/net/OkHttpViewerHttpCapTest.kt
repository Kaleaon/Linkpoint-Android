package app.linkpoint.viewer.net

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.readBoundedBytes
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.InetSocketAddress

class OkHttpViewerHttpCapTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private suspend inline fun <reified T : Throwable> assertThrowsSuspend(
        description: String,
        crossinline block: suspend () -> Unit,
    ): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Expected ${T::class.java.simpleName} for $description, got ${t::class.java.name}: ${t.message}", t)
        }
        fail("Expected ${T::class.java.simpleName} for $description, but call succeeded")
        throw AssertionError("Unreachable")
    }

    @Test
    fun readBoundedBytesRejectsOversizedDeclaredLengthWithoutPreallocation() {
        val stream = ByteArrayInputStream(ByteArray(128 * 1024))
        try {
            readBoundedBytes(stream, declaredLength = 100L * 1024 * 1024, maxBytes = 64 * 1024)
            fail("Expected IOException for declaredLength > maxBytes")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun okHttpViewerHttpEnforces200And500ResponseCaps() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/ok-fixed") { ex ->
                val payload = ByteArray(40 * 1024) { 0x41 }
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/ok-chunked") { ex ->
                val payload = ByteArray(40 * 1024) { 0x42 }
                ex.sendResponseHeaders(200, 0)
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/err-big") { ex ->
                val payload = ByteArray(80 * 1024) { 0x45 }
                ex.sendResponseHeaders(500, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.createContext("/err-small") { ex ->
                val payload = "server error".toByteArray()
                ex.sendResponseHeaders(500, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.start()

            val base = "http://127.0.0.1:${server.address.port}"
            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)

            // Within cap succeeds
            val okRes = http.get("$base/ok-fixed", maxResponseBytes = 40 * 1024)
            assertEquals(200, okRes.status)
            assertEquals(40 * 1024, okRes.body.size)

            // Fixed Content-Length exceeding maxResponseBytes throws IOException
            assertThrowsSuspend<IOException>("OkHttp fixed 200 > maxResponseBytes") {
                http.get("$base/ok-fixed", maxResponseBytes = 32 * 1024)
            }

            // Chunked 200 exceeding maxResponseBytes throws IOException
            assertThrowsSuspend<IOException>("OkHttp chunked 200 > maxResponseBytes") {
                http.get("$base/ok-chunked", maxResponseBytes = 32 * 1024)
            }

            // HTTP 500 exceeding 64 KiB throws IOException even with 16 MiB cap
            assertThrowsSuspend<IOException>("OkHttp 500 > 64 KiB") {
                http.get("$base/err-big", maxResponseBytes = Http.DEFAULT_MAX_RESPONSE_BYTES)
            }

            // HTTP 500 within 64 KiB succeeds
            val errRes = http.get("$base/err-small", maxResponseBytes = Http.DEFAULT_MAX_RESPONSE_BYTES)
            assertEquals(500, errRes.status)
            assertEquals("server error", errRes.text)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpHandlesLargeNewUserLoginReplyAndRejectsOverCapGracefully() = runBlocking {
        val agentId = java.util.UUID.randomUUID()
        val sessionId = java.util.UUID.randomUUID()
        val rootId = java.util.UUID.randomUUID()
        val sb = StringBuilder(2 * 1024 * 1024)
        sb.append("<?xml version=\"1.0\"?><methodResponse><params><param><value><struct>")
        sb.append("<member><name>login</name><value><string>true</string></value></member>")
        sb.append("<member><name>agent_id</name><value><string>$agentId</string></value></member>")
        sb.append("<member><name>session_id</name><value><string>$sessionId</string></value></member>")
        sb.append("<member><name>secure_session_id</name><value><string>${java.util.UUID.randomUUID()}</string></value></member>")
        sb.append("<member><name>circuit_code</name><value><i4>100</i4></value></member>")
        sb.append("<member><name>sim_ip</name><value><string>216.82.1.2</string></value></member>")
        sb.append("<member><name>sim_port</name><value><i4>13001</i4></value></member>")
        sb.append("<member><name>seed_capability</name><value><string>https://sim.agni/seed</string></value></member>")
        sb.append("<member><name>first_name</name><value><string>Starter</string></value></member>")
        sb.append("<member><name>last_name</name><value><string>Resident</string></value></member>")
        sb.append("<member><name>inventory-root</name><value><array><data><value><struct>")
        sb.append("<member><name>folder_id</name><value><string>$rootId</string></value></member>")
        sb.append("</struct></value></data></array></value></member>")
        sb.append("<member><name>inventory-skel-lib</name><value><array><data>")
        for (i in 0 until 4_000) {
            val fid = java.util.UUID(0x3000L, i.toLong() + 1L)
            sb.append("<value><struct>")
            sb.append("<member><name>folder_id</name><value><string>$fid</string></value></member>")
            sb.append("<member><name>parent_id</name><value><string>$rootId</string></value></member>")
            sb.append("<member><name>name</name><value><string>Library Starter Avatar Item $i</string></value></member>")
            sb.append("<member><name>type_default</name><value><i4>-1</i4></value></member>")
            sb.append("<member><name>version</name><value><i4>1</i4></value></member>")
            sb.append("</struct></value>")
        }
        sb.append("</data></array></value></member>")
        sb.append("</struct></value></param></params></methodResponse>")
        val payload = sb.toString().toByteArray(Charsets.UTF_8)
        org.junit.Assert.assertTrue("Expected > 1 MiB login payload, got ${payload.size}", payload.size > 1 * 1024 * 1024)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            server.createContext("/login") { ex ->
                ex.responseHeaders.add("Content-Type", "text/xml")
                ex.sendResponseHeaders(200, payload.size.toLong())
                ex.responseBody.use { it.write(payload) }
            }
            server.start()
            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val grid = app.linkpoint.core.login.Grid.LOCAL.copy(
                loginUrl = "http://127.0.0.1:${server.address.port}/login",
            )
            val req = app.linkpoint.core.login.LoginRequest(
                grid = grid,
                username = "Starter Resident",
                password = "secret",
                deviceId = "dev-1",
                tosAccepted = true,
            )

            // Default login cap succeeds on realistic > 1 MiB new-user reply
            val result = app.linkpoint.core.login.LoginClient.login(http, req)
            assertEquals(agentId.toString(), result.agentId)
            assertEquals(rootId.toString(), result.inventoryRootId)

            // Exceeding the cap is caught and translated into a structured LoginFailure
            val failure = assertThrowsSuspend<app.linkpoint.core.login.LoginFailure>("OkHttp login > cap") {
                app.linkpoint.core.login.LoginClient.login(http, req, maxResponseBytes = 512 * 1024)
            }
            assertEquals("response_too_large", failure.code)
            assertEquals("response_too_large", failure.reason)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpPostWithQueuedHookFiresAfterEnqueueAndOnPreEnqueueError() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverReceived = CompletableDeferred<Unit>()
        val releaseResponse = java.util.concurrent.CountDownLatch(1)
        try {
            server.createContext("/eq") { ex ->
                val _ = ex.requestBody.use { it.readBytes() }
                serverReceived.complete(Unit)
                val _ = releaseResponse.await(5, java.util.concurrent.TimeUnit.SECONDS)
                val body = "ok".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.start()

            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val queuedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val queuedGate = CompletableDeferred<Unit>()
            val postDeferred = async {
                http.postWithQueuedHook(
                    url = "http://127.0.0.1:${server.address.port}/eq",
                    body = "<llsd><map/></llsd>".toByteArray(),
                    contentType = "application/llsd+xml",
                    onQueued = {
                        val _ = queuedCount.incrementAndGet()
                        queuedGate.complete(Unit)
                    },
                )
            }

            withTimeout(3_000L) { queuedGate.await() }
            withTimeout(3_000L) { serverReceived.await() }
            assertTrue("POST must still be pending until the response is released", !postDeferred.isCompleted)
            assertEquals(1, queuedCount.get())

            releaseResponse.countDown()
            val response = postDeferred.await()
            assertEquals(200, response.status)
            assertEquals("ok", response.text)
            assertEquals(1, queuedCount.get())

            // Pre-enqueue validation failure must still fire onQueued once so EventQueue waiters unblock.
            val errorQueuedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val _ = assertThrowsSuspend<Throwable>("pre-enqueue invalid URL") {
                http.postWithQueuedHook(
                    url = "not-a-valid-url",
                    body = ByteArray(0),
                    contentType = "application/llsd+xml",
                    onQueued = { val _ = errorQueuedCount.incrementAndGet() },
                )
            }
            assertEquals(1, errorQueuedCount.get())
        } finally {
            releaseResponse.countDown()
            server.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpBlocksCrossPortPostRedirectsAndPreservesSamePortPostAndCrossPortGet() = runBlocking {
        val targetHits = java.util.concurrent.atomic.AtomicInteger(0)
        val receivedRange = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortPostMethod = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortPostBody = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortPostContentType = java.util.concurrent.atomic.AtomicReference<String?>(null)

        val targetServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val originServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            targetServer.createContext("/target-post") { ex ->
                val _ = targetHits.incrementAndGet()
                val _ = ex.requestBody.use { it.readBytes() }
                val body = "unexpected".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            targetServer.createContext("/target-get") { ex ->
                receivedRange.set(ex.requestHeaders.getFirst("Range"))
                val body = "asset-slice".toByteArray()
                ex.sendResponseHeaders(206, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            targetServer.start()
            val targetPort = targetServer.address.port

            for (status in listOf(301, 302, 303, 307, 308)) {
                originServer.createContext("/cross-port-$status") { ex ->
                    val _ = ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-post")
                    ex.sendResponseHeaders(status, -1)
                    ex.close()
                }
                originServer.createContext("/same-port-$status") { ex ->
                    val _ = ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.add("Location", "/same-port-final")
                    ex.sendResponseHeaders(status, -1)
                    ex.close()
                }
            }
            originServer.createContext("/same-port-final") { ex ->
                samePortPostMethod.set(ex.requestMethod)
                samePortPostContentType.set(ex.requestHeaders.getFirst("Content-Type"))
                samePortPostBody.set(ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
                val body = "preserved".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            originServer.createContext("/cross-port-get") { ex ->
                ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-get")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            originServer.start()
            val originPort = originServer.address.port

            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val llsdPayload = "<llsd><map><key>ok</key><boolean>1</boolean></map></llsd>"

            // Cross-port POST redirects must be blocked and send zero requests to the target port
            for (status in listOf(301, 302, 303, 307, 308)) {
                val _ = assertThrowsSuspend<app.linkpoint.core.net.EndpointBlockedException>(
                    "cross-port POST redirect HTTP $status",
                ) {
                    val _ = http.post(
                        url = "http://127.0.0.1:$originPort/cross-port-$status",
                        body = llsdPayload.toByteArray(Charsets.UTF_8),
                        contentType = "application/llsd+xml",
                    )
                }
            }
            assertEquals("Expected zero requests on target port for blocked cross-port POST redirects", 0, targetHits.get())

            // Same-port POST redirects preserve method, body, and Content-Type (301/302/303/307/308)
            for (status in listOf(301, 302, 303, 307, 308)) {
                samePortPostMethod.set(null)
                samePortPostBody.set(null)
                samePortPostContentType.set(null)
                val res = http.post(
                    url = "http://127.0.0.1:$originPort/same-port-$status",
                    body = llsdPayload.toByteArray(Charsets.UTF_8),
                    contentType = "application/llsd+xml",
                )
                assertEquals(200, res.status)
                assertEquals("preserved", res.text)
                assertEquals("POST", samePortPostMethod.get())
                assertEquals(llsdPayload, samePortPostBody.get())
                assertTrue(
                    "Expected Content-Type to preserve application/llsd+xml, got ${samePortPostContentType.get()}",
                    samePortPostContentType.get().orEmpty().startsWith("application/llsd+xml"),
                )
            }

            // Cross-port GET redirects remain allowed and preserve Range headers
            val getRes = http.get(
                url = "http://127.0.0.1:$originPort/cross-port-get",
                headers = mapOf("Range" to "bytes=0-4095"),
            )
            assertEquals(206, getRes.status)
            assertEquals("asset-slice", getRes.text)
            assertEquals("bytes=0-4095", receivedRange.get())
        } finally {
            originServer.stop(0)
            targetServer.stop(0)
        }
    }

    @Test
    fun okHttpViewerHttpBlocksCrossPortMutationRedirectsAndPreservesSamePortMutations() = runBlocking {
        val targetHits = java.util.concurrent.atomic.AtomicInteger(0)
        val receivedRange = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val receivedAccept = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortMethod = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortBody = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val samePortContentType = java.util.concurrent.atomic.AtomicReference<String?>(null)

        val targetServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val originServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        try {
            targetServer.createContext("/target-mutation") { ex ->
                val _ = targetHits.incrementAndGet()
                val _ = ex.requestBody.use { it.readBytes() }
                val body = "unexpected".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            targetServer.createContext("/target-get") { ex ->
                receivedRange.set(ex.requestHeaders.getFirst("Range"))
                receivedAccept.set(ex.requestHeaders.getFirst("Accept"))
                val body = "asset-slice".toByteArray()
                ex.sendResponseHeaders(206, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            targetServer.start()
            val targetPort = targetServer.address.port

            val redirectStatuses = listOf(301, 302, 303, 307, 308)
            for (status in redirectStatuses) {
                originServer.createContext("/cross-port-$status") { ex ->
                    val _ = ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-mutation")
                    ex.sendResponseHeaders(status, -1)
                    ex.close()
                }
                originServer.createContext("/same-port-$status") { ex ->
                    val _ = ex.requestBody.use { it.readBytes() }
                    ex.responseHeaders.add("Location", "/same-port-final")
                    ex.sendResponseHeaders(status, -1)
                    ex.close()
                }
            }
            originServer.createContext("/same-port-final") { ex ->
                samePortMethod.set(ex.requestMethod)
                samePortContentType.set(ex.requestHeaders.getFirst("Content-Type"))
                samePortBody.set(ex.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
                val body = "preserved".toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            originServer.createContext("/cross-port-get") { ex ->
                ex.responseHeaders.add("Location", "http://127.0.0.1:$targetPort/target-get")
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
            originServer.start()
            val originPort = originServer.address.port

            val http = OkHttpViewerHttp(endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val llsdPayload = "<llsd><map><key>mutation</key><boolean>1</boolean></map></llsd>"
            val mutationMethods = listOf("PUT", "PATCH", "DELETE", "MOVE", "COPY")

            // Cross-port redirects for all state-changing methods must throw EndpointBlockedException with zero target hits
            for (method in mutationMethods) {
                for (status in redirectStatuses) {
                    val _ = assertThrowsSuspend<app.linkpoint.core.net.EndpointBlockedException>(
                        "cross-port $method redirect HTTP $status",
                    ) {
                        val _ = http.request(
                            method = method,
                            url = "http://127.0.0.1:$originPort/cross-port-$status",
                            body = llsdPayload.toByteArray(Charsets.UTF_8),
                            contentType = "application/llsd+xml",
                        )
                    }
                }
            }
            // Bodyless DELETE via http.delete() must also be blocked cross-port
            for (status in redirectStatuses) {
                val _ = assertThrowsSuspend<app.linkpoint.core.net.EndpointBlockedException>(
                    "cross-port bodyless DELETE redirect HTTP $status",
                ) {
                    val _ = http.delete(url = "http://127.0.0.1:$originPort/cross-port-$status")
                }
            }
            assertEquals("Expected zero requests on target port for blocked cross-port mutation redirects", 0, targetHits.get())

            // Same-origin redirects preserve method, body, and Content-Type across 301/302/303/307/308
            for (method in mutationMethods) {
                for (status in redirectStatuses) {
                    samePortMethod.set(null)
                    samePortBody.set(null)
                    samePortContentType.set(null)
                    val res = http.request(
                        method = method,
                        url = "http://127.0.0.1:$originPort/same-port-$status",
                        body = llsdPayload.toByteArray(Charsets.UTF_8),
                        contentType = "application/llsd+xml",
                    )
                    assertEquals(200, res.status)
                    assertEquals("preserved", res.text)
                    assertEquals("Expected $method to be preserved on HTTP $status", method, samePortMethod.get())
                    assertEquals("Expected body to be preserved for $method on HTTP $status", llsdPayload, samePortBody.get())
                    assertTrue(
                        "Expected Content-Type to preserve application/llsd+xml for $method on HTTP $status, got ${samePortContentType.get()}",
                        samePortContentType.get().orEmpty().startsWith("application/llsd+xml"),
                    )
                }
            }

            // Bodyless DELETE on same-origin 303 must preserve DELETE rather than downgrading to GET
            samePortMethod.set(null)
            samePortBody.set(null)
            val deleteRes = http.delete(url = "http://127.0.0.1:$originPort/same-port-303")
            assertEquals(200, deleteRes.status)
            assertEquals("DELETE", samePortMethod.get())
            assertEquals("", samePortBody.get())

            // Cross-port GET redirects remain allowed and preserve Range and Accept headers
            val getRes = http.get(
                url = "http://127.0.0.1:$originPort/cross-port-get",
                headers = mapOf(
                    "Range" to "bytes=0-4095",
                    "Accept" to "application/vnd.ll.mesh",
                ),
            )
            assertEquals(206, getRes.status)
            assertEquals("asset-slice", getRes.text)
            assertEquals("bytes=0-4095", receivedRange.get())
            assertEquals("application/vnd.ll.mesh", receivedAccept.get())
        } finally {
            originServer.stop(0)
            targetServer.stop(0)
        }
    }

    @Test
    fun clientForAlwaysUsesStrictHttpsClientForLindenLabHostsWhilePreservingOpenSimAndViewerAssetCdn() {
        val insecurePolicy = app.linkpoint.core.net.EndpointPolicy.forGrid(
            allowsLocal = true,
            allowCleartextCaps = true,
            allowInsecureTls = true,
        )
        val insecureHttp = OkHttpViewerHttp(endpointPolicy = insecurePolicy)
        val defaultTimeout = 10_000
        val defaultConnect = 10_000

        // Linden Lab HTTPS hosts must ALWAYS use strict httpsPolicyClient, never insecureTlsPolicyClient.
        for (lindenHost in listOf(
            "login.agni.lindenlab.com",
            "login.aditi.lindenlab.com",
            "simhost-1234.agni.secondlife.io",
            "secondlife.com",
            "status.secondlifegrid.net",
        )) {
            val selected = insecureHttp.clientFor(
                isHttps = true,
                host = lindenHost,
                timeoutMs = defaultTimeout,
                connectWriteTimeoutMs = defaultConnect,
            )
            assertEquals(
                "Expected strict httpsPolicyClient SSLSocketFactory for Linden Lab host $lindenHost",
                insecureHttp.httpsPolicyClient.sslSocketFactory,
                selected.sslSocketFactory,
            )
            assertEquals(
                "Expected strict httpsPolicyClient HostnameVerifier for Linden Lab host $lindenHost",
                insecureHttp.httpsPolicyClient.hostnameVerifier,
                selected.hostnameVerifier,
            )
        }

        // OpenSim and suffix-spoofed hosts still respect allowInsecureTls opt-in.
        for (openSimHost in listOf(
            "grid.opensim.example",
            "evilsecondlife.io",
            "simhost.agni.secondlife.io.evil.example",
        )) {
            val selected = insecureHttp.clientFor(
                isHttps = true,
                host = openSimHost,
                timeoutMs = defaultTimeout,
                connectWriteTimeoutMs = defaultConnect,
            )
            assertEquals(
                "Expected insecureTlsPolicyClient SSLSocketFactory for OpenSim host $openSimHost",
                insecureHttp.insecureTlsPolicyClient.sslSocketFactory,
                selected.sslSocketFactory,
            )
        }

        // Official ViewerAsset CDN plain HTTP path continues to use cleartext-capable policyClient.
        val cdnClient = insecureHttp.clientFor(
            isHttps = false,
            host = "asset-cdn.glb.agni.lindenlab.com",
            timeoutMs = defaultTimeout,
            connectWriteTimeoutMs = defaultConnect,
        )
        assertTrue(
            "Expected ViewerAsset CDN HTTP client to allow cleartext",
            cdnClient.connectionSpecs.contains(okhttp3.ConnectionSpec.CLEARTEXT),
        )

        // Pinned TLS fingerprint must also never override verified CA validation for Linden Lab HTTPS hosts.
        val sampleFingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
        val pinnedPolicy = app.linkpoint.core.net.EndpointPolicy.forGrid(
            allowsLocal = true,
            allowCleartextCaps = false,
            allowInsecureTls = false,
            tlsFingerprintSha256 = sampleFingerprint,
        )
        val pinnedHttp = OkHttpViewerHttp(endpointPolicy = pinnedPolicy)
        val pinnedLindenClient = pinnedHttp.clientFor(
            isHttps = true,
            host = "login.agni.lindenlab.com",
            timeoutMs = defaultTimeout,
            connectWriteTimeoutMs = defaultConnect,
        )
        assertEquals(
            pinnedHttp.httpsPolicyClient.sslSocketFactory,
            pinnedLindenClient.sslSocketFactory,
        )
        val pinnedLocalClient = pinnedHttp.clientFor(
            isHttps = true,
            host = "127.0.0.1",
            timeoutMs = defaultTimeout,
            connectWriteTimeoutMs = defaultConnect,
        )
        assertTrue(
            "Expected pinned client SSLSocketFactory for local pinned host",
            pinnedLocalClient.sslSocketFactory !== pinnedHttp.httpsPolicyClient.sslSocketFactory,
        )
    }
}
