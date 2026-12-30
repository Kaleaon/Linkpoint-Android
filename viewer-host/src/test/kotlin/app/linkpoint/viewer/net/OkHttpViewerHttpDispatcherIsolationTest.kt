package app.linkpoint.viewer.net

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral concurrency and connection-pool tests verifying that traffic-class
 * [OkHttpViewerHttp] instances isolate their [okhttp3.Dispatcher] budgets, remove the
 * default 5-per-host bottleneck, preserve [EndpointPolicy] enforcement, and evict idle
 * sockets across isolated and shared pools.
 */
class OkHttpViewerHttpDispatcherIsolationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun constructorConfiguresDedicatedDispatcherAndRejectsNonPositiveLimits() {
        val assetHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 32,
            maxRequests = 64,
        )
        val capHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 16,
            maxRequests = 48,
        )
        val eqHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 4,
            maxRequests = 8,
        )

        assertNotSame(assetHttp.dispatcher, capHttp.dispatcher)
        assertNotSame(assetHttp.dispatcher, eqHttp.dispatcher)
        assertNotSame(capHttp.dispatcher, eqHttp.dispatcher)

        assertEquals(32, assetHttp.dispatcher.maxRequestsPerHost)
        assertEquals(64, assetHttp.dispatcher.maxRequests)
        assertEquals(16, capHttp.dispatcher.maxRequestsPerHost)
        assertEquals(48, capHttp.dispatcher.maxRequests)
        assertEquals(4, eqHttp.dispatcher.maxRequestsPerHost)
        assertEquals(8, eqHttp.dispatcher.maxRequests)

        try {
            val _ = OkHttpViewerHttp(maxRequestsPerHost = 0)
            fail("Expected IllegalArgumentException for maxRequestsPerHost = 0")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
        try {
            val _ = OkHttpViewerHttp(maxRequests = -1)
            fail("Expected IllegalArgumentException for maxRequests = -1")
        } catch (_: IllegalArgumentException) {
            // Expected
        }
    }

    @Test
    fun saturatingAssetClientAndHoldingEventQueuePollDoesNotBlockCapabilityRequests(): Unit = runBlocking {
        val sharedPool = ConnectionPool(16, 5, TimeUnit.MINUTES)
        val assetMaxPerHost = 4
        val assetHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = assetMaxPerHost,
            maxRequests = 8,
            connectionPool = sharedPool,
        )
        val capHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 8,
            maxRequests = 16,
            connectionPool = sharedPool,
        )
        val eqHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 2,
            maxRequests = 4,
            connectionPool = sharedPool,
        )

        val eqArrived = CountDownLatch(1)
        val assetsSaturated = CountDownLatch(assetMaxPerHost)
        val releaseHeldRequests = CountDownLatch(1)

        Executors.newCachedThreadPool().asCoroutineDispatcher().use { io ->
            ServerSocket(0, 32, InetAddress.getByName("127.0.0.1")).use { listener ->
                val serverJob = launch(io) {
                    try {
                        while (true) {
                            val sock = listener.accept()
                            val _ = launch(io) {
                                sock.use { s ->
                                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                                    val requestLine = reader.readLine() ?: return@use
                                    var contentLength = 0
                                    while (true) {
                                        val line = reader.readLine() ?: break
                                        if (line.isEmpty()) break
                                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                                            contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                                        }
                                    }
                                    if (contentLength > 0) {
                                        val skipBuf = CharArray(contentLength)
                                        var remaining = contentLength
                                        while (remaining > 0) {
                                            val read = reader.read(skipBuf, 0, remaining)
                                            if (read <= 0) break
                                            remaining -= read
                                        }
                                    }
                                    val path = requestLine.split(' ').getOrNull(1).orEmpty()
                                    val out = s.getOutputStream()
                                    when {
                                        path.startsWith("/eq") -> {
                                            eqArrived.countDown()
                                            val _ = releaseHeldRequests.await(10, TimeUnit.SECONDS)
                                            writeResponse(out, "eq-ok")
                                        }

                                        path.startsWith("/asset") -> {
                                            assetsSaturated.countDown()
                                            val _ = releaseHeldRequests.await(10, TimeUnit.SECONDS)
                                            writeResponse(out, "asset-ok")
                                        }

                                        path.startsWith("/cap") -> {
                                            writeResponse(out, "cap-ok")
                                        }

                                        else -> writeResponse(out, "other")
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                val baseUrl = "http://127.0.0.1:${listener.localPort}"
                val eqJob = async(io) {
                    eqHttp.post("$baseUrl/eq", ByteArray(0), "application/llsd+xml", timeoutMs = 10_000)
                }
                // Enqueue more asset requests than assetMaxPerHost to completely saturate assetHttp's dispatcher.
                val assetJobs = (1..(assetMaxPerHost + 2)).map { idx ->
                    async(io) {
                        assetHttp.get("$baseUrl/asset/$idx", timeoutMs = 10_000)
                    }
                }

                try {
                    assertTrue("EventQueue long-poll did not reach server", eqArrived.await(5, TimeUnit.SECONDS))
                    assertTrue("Asset burst did not saturate assetHttp", assetsSaturated.await(5, TimeUnit.SECONDS))

                    // While eqHttp holds a long-poll and assetHttp is saturated on the exact same host:port,
                    // capability RPCs on capHttp must complete immediately without queueing.
                    val capResponses = withTimeout(3_000L) {
                        (1..6).map { idx ->
                            async(io) {
                                capHttp.get("$baseUrl/cap/$idx", timeoutMs = 3_000)
                            }
                        }.awaitAll()
                    }
                    assertEquals(6, capResponses.size)
                    assertTrue(capResponses.all { it.status == 200 && it.body.decodeToString() == "cap-ok" })
                } finally {
                    releaseHeldRequests.countDown()
                    val _ = runCatching { eqJob.await() }
                    val _ = runCatching { assetJobs.awaitAll() }
                    serverJob.cancel()
                    sharedPool.evictAll()
                }
            }
        }
    }

    @Test
    fun assetClientExceedsDefaultFivePerHostLimitOnSameHost(): Unit = runBlocking {
        val concurrentCount = 8
        val assetHttp = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 16,
            maxRequests = 32,
        )
        val allInFlight = CountDownLatch(concurrentCount)
        val peakInFlight = AtomicInteger(0)
        val currentInFlight = AtomicInteger(0)

        Executors.newCachedThreadPool().asCoroutineDispatcher().use { io ->
            ServerSocket(0, 32, InetAddress.getByName("127.0.0.1")).use { listener ->
                val serverJob = launch(io) {
                    try {
                        while (true) {
                            val sock = listener.accept()
                            val _ = launch(io) {
                                sock.use { s ->
                                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                                    val _ = reader.readLine() ?: return@use
                                    while (true) {
                                        val line = reader.readLine() ?: break
                                        if (line.isEmpty()) break
                                    }
                                    val now = currentInFlight.incrementAndGet()
                                    val _ = peakInFlight.accumulateAndGet(now, ::maxOf)
                                    allInFlight.countDown()
                                    // Hold until all 8 requests are simultaneously in flight on the server.
                                    // With OkHttp's default 5-per-host limit, this latch would never reach 0.
                                    val _ = allInFlight.await(5, TimeUnit.SECONDS)
                                    val _ = currentInFlight.decrementAndGet()
                                    writeResponse(s.getOutputStream(), "ok")
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                try {
                    val baseUrl = "http://127.0.0.1:${listener.localPort}"
                    val responses = withTimeout(5_000L) {
                        (1..concurrentCount).map { idx ->
                            async(io) {
                                assetHttp.get("$baseUrl/tex/$idx", timeoutMs = 5_000)
                            }
                        }.awaitAll()
                    }
                    assertEquals(concurrentCount, responses.size)
                    assertTrue(responses.all { it.status == 200 })
                    assertEquals(
                        "All $concurrentCount requests must execute concurrently without hitting OkHttp's 5-per-host cap",
                        concurrentCount,
                        peakInFlight.get(),
                    )
                } finally {
                    serverJob.cancel()
                    assetHttp.evictIdleConnections()
                }
            }
        }
    }

    @Test
    fun evictIdleConnectionsClearsEveryIsolatedPoolAndSharedPool(): Unit = runBlocking {
        val poolA = ConnectionPool(4, 5, TimeUnit.MINUTES)
        val poolB = ConnectionPool(4, 5, TimeUnit.MINUTES)
        val clientA = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 8,
            maxRequests = 16,
            connectionPool = poolA,
        )
        val clientB = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maxRequestsPerHost = 4,
            maxRequests = 8,
            connectionPool = poolB,
        )
        assertSame(poolA, clientA.activeConnectionPool)
        assertSame(poolB, clientB.activeConnectionPool)

        Executors.newCachedThreadPool().asCoroutineDispatcher().use { io ->
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1")).use { listener ->
                val serverJob = launch(io) {
                    try {
                        while (true) {
                            val sock = listener.accept()
                            val _ = launch(io) {
                                sock.use { s ->
                                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                                    val out = s.getOutputStream()
                                    while (true) {
                                        val reqLine = reader.readLine() ?: break
                                        if (reqLine.isEmpty()) continue
                                        while (true) {
                                            val header = reader.readLine() ?: break
                                            if (header.isEmpty()) break
                                        }
                                        out.write(
                                            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok"
                                                .toByteArray(Charsets.ISO_8859_1),
                                        )
                                        out.flush()
                                    }
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }

                try {
                    val url = "http://127.0.0.1:${listener.localPort}/ping"
                    assertEquals(200, clientA.get(url, timeoutMs = 5_000).status)
                    assertEquals(200, clientB.get(url, timeoutMs = 5_000).status)
                    assertEquals(1, poolA.idleConnectionCount())
                    assertEquals(1, poolB.idleConnectionCount())

                    clientA.evictIdleConnections()
                    assertEquals(0, poolA.idleConnectionCount())
                    assertEquals(1, poolB.idleConnectionCount())

                    clientB.evictIdleConnections()
                    assertEquals(0, poolB.idleConnectionCount())
                } finally {
                    serverJob.cancel()
                    poolA.evictAll()
                    poolB.evictAll()
                }
            }
        }
    }

    @Test
    fun customDispatcherPreservesEndpointPolicyBlocking(): Unit = runBlocking {
        val publicOnly = OkHttpViewerHttp(
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            maxRequestsPerHost = 32,
            maxRequests = 64,
        )
        try {
            val _ = publicOnly.get("http://127.0.0.1:1/blocked", timeoutMs = 1_000)
            fail("Expected EndpointBlockedException for loopback target under PUBLIC_ONLY policy")
        } catch (_: EndpointBlockedException) {
            // Expected
        }
    }

    private fun writeResponse(out: java.io.OutputStream, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        out.write(
            ("HTTP/1.1 200 OK\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
                .toByteArray(Charsets.ISO_8859_1),
        )
        out.write(bytes)
        out.flush()
    }
}
