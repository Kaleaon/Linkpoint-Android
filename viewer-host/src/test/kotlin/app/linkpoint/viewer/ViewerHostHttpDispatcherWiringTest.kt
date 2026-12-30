package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthProbeResult
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.login.GridLiveInfo
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.net.OkHttpViewerHttp
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Dispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral tests verifying [ViewerHost] constructs isolated traffic-class [OkHttpViewerHttp]
 * dispatchers sized by [DeviceTier], wires `capabilityHttp` and `eventQueueHttp` into
 * [app.linkpoint.core.ViewerSession], honors `httpOverride`, and evicts idle connections across
 * every active HTTP client.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerHostHttpDispatcherWiringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun viewerHostConstructsThreeIsolatedDispatchersSharingBoundedPoolAndUpdatesOnTierReclassification() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        try {
            val capHttp = host.capabilityHttp as OkHttpViewerHttp
            val eqHttp = host.eventQueueHttp as OkHttpViewerHttp
            val assetHttp = host.assetHttp as OkHttpViewerHttp

            assertNotSame(capHttp, eqHttp)
            assertNotSame(capHttp, assetHttp)
            assertNotSame(eqHttp, assetHttp)

            assertNotSame(capHttp.dispatcher, eqHttp.dispatcher)
            assertNotSame(capHttp.dispatcher, assetHttp.dispatcher)
            assertNotSame(eqHttp.dispatcher, assetHttp.dispatcher)

            assertNotNull(host.sharedHttpConnectionPool)
            assertSame(host.sharedHttpConnectionPool, capHttp.activeConnectionPool)
            assertSame(host.sharedHttpConnectionPool, eqHttp.activeConnectionPool)
            assertSame(host.sharedHttpConnectionPool, assetHttp.activeConnectionPool)

            val expectedAssetPerHost = if (host.deviceTier == DeviceTier.CONSTRAINED) {
                ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
            } else {
                ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
            }
            val expectedCapPerHost = if (host.deviceTier == DeviceTier.CONSTRAINED) {
                ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED
            } else {
                ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD
            }
            assertEquals(expectedAssetPerHost, assetHttp.dispatcher.maxRequestsPerHost)
            assertEquals(expectedCapPerHost, capHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST, eqHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.EVENT_QUEUE_HTTP_MAX_REQUESTS, eqHttp.dispatcher.maxRequests)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.CONSTRAINED)
            assertEquals(ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED, assetHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.ASSET_HTTP_MAX_REQUESTS_CONSTRAINED, assetHttp.dispatcher.maxRequests)
            assertEquals(ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_CONSTRAINED, capHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_CONSTRAINED, capHttp.dispatcher.maxRequests)
            assertEquals(ViewerHost.EVENT_QUEUE_HTTP_MAX_REQUESTS_PER_HOST, eqHttp.dispatcher.maxRequestsPerHost)

            host.applyRuntimeDeviceTierReclassification(DeviceTier.STANDARD)
            assertEquals(ViewerHost.ASSET_HTTP_MAX_REQUESTS_PER_HOST_STANDARD, assetHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.ASSET_HTTP_MAX_REQUESTS_STANDARD, assetHttp.dispatcher.maxRequests)
            assertEquals(ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_PER_HOST_STANDARD, capHttp.dispatcher.maxRequestsPerHost)
            assertEquals(ViewerHost.CAPABILITY_HTTP_MAX_REQUESTS_STANDARD, capHttp.dispatcher.maxRequests)

            host.evictAllHttpIdleConnections()
            assertEquals(0, host.sharedHttpConnectionPool!!.idleConnectionCount())
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun viewerHostHonorsHttpOverrideAndDeduplicatesEviction() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val evictCalls = AtomicInteger(0)
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override fun evictIdleConnections() {
                val _ = evictCalls.incrementAndGet()
            }
        }

        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = fakeHttp,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        try {
            assertNull(host.sharedHttpConnectionPool)
            assertSame(fakeHttp, host.capabilityHttp)
            assertSame(fakeHttp, host.eventQueueHttp)
            assertSame(fakeHttp, host.assetHttp)

            host.evictAllHttpIdleConnections()
            assertEquals(
                "evictAllHttpIdleConnections must deduplicate identical httpOverride references",
                1,
                evictCalls.get(),
            )
            assertTrue(evictCalls.get() == 1)
        } finally {
            host.scope.cancel()
        }
    }

    @Test
    fun policyScopedPublicAndCompanionClientsSharePoolAndBoundedDispatchersWithStrictPolicyIsolation() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ok") { exchange ->
            val body = "ok".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        try {
            val sharedPool = requireNotNull(host.sharedHttpConnectionPool)
            val sharedBase = requireNotNull(host.sharedBaseOkHttpClient)
            assertSame(sharedPool, sharedBase.connectionPool)

            val publicClient = host.publicHttp as OkHttpViewerHttp
            val probePublic = host.createPolicyScopedHttpClient(endpointPolicy = EndpointPolicy.PUBLIC_ONLY)
            val probeLocal = host.createPolicyScopedHttpClient(
                endpointPolicy = EndpointPolicy.forGrid(
                    allowsLocal = true,
                    allowCleartextCaps = true,
                    allowInsecureTls = true,
                ),
            )

            // Shared pool and shared auxiliary dispatcher across policy-scoped and public clients.
            assertSame(sharedPool, publicClient.activeConnectionPool)
            assertSame(sharedPool, probePublic.activeConnectionPool)
            assertSame(sharedPool, probeLocal.activeConnectionPool)
            assertSame(host.runtime.auxiliaryHttpDispatcher, publicClient.dispatcher)
            assertSame(host.runtime.auxiliaryHttpDispatcher, probePublic.dispatcher)
            assertSame(host.runtime.auxiliaryHttpDispatcher, probeLocal.dispatcher)

            // EventQueueGet and primary traffic dispatchers stay isolated from auxiliaryHttpDispatcher.
            val capHttp = host.capabilityHttp as OkHttpViewerHttp
            val eqHttp = host.eventQueueHttp as OkHttpViewerHttp
            val assetHttp = host.assetHttp as OkHttpViewerHttp
            assertNotSame(host.runtime.auxiliaryHttpDispatcher, capHttp.dispatcher)
            assertNotSame(host.runtime.auxiliaryHttpDispatcher, eqHttp.dispatcher)
            assertNotSame(host.runtime.auxiliaryHttpDispatcher, assetHttp.dispatcher)

            // Cross-grid companion clients reuse shared pool and bounded companion dispatchers.
            val (compCap1, compEq1) = host.companionHttpClientsFor(Grid.ADITI, EndpointPolicy.PUBLIC_ONLY)
            val (compCap2, compEq2) = host.companionHttpClientsFor(Grid.LOCAL, EndpointPolicy.ALLOW_LOCAL)
            val compCapHttp1 = compCap1 as OkHttpViewerHttp
            val compEqHttp1 = compEq1 as OkHttpViewerHttp
            val compCapHttp2 = compCap2 as OkHttpViewerHttp
            val compEqHttp2 = compEq2 as OkHttpViewerHttp
            assertSame(sharedPool, compCapHttp1.activeConnectionPool)
            assertSame(sharedPool, compEqHttp1.activeConnectionPool)
            assertSame(host.runtime.companionCapabilityHttpDispatcher, compCapHttp1.dispatcher)
            assertSame(host.runtime.companionCapabilityHttpDispatcher, compCapHttp2.dispatcher)
            assertSame(host.runtime.companionEventQueueHttpDispatcher, compEqHttp1.dispatcher)
            assertSame(host.runtime.companionEventQueueHttpDispatcher, compEqHttp2.dispatcher)
            assertNotSame(compCapHttp1.dispatcher, compEqHttp1.dispatcher)
            assertNotSame(eqHttp.dispatcher, compEqHttp1.dispatcher)

            // Injected dispatcher must not be mutated by OkHttpViewerHttp constructor defaults.
            val customDispatcher = Dispatcher().apply {
                maxRequestsPerHost = 2
                maxRequests = 3
            }
            val customClient = host.createPolicyScopedHttpClient(
                endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                dispatcher = customDispatcher,
            )
            assertSame(customDispatcher, customClient.dispatcher)
            assertEquals(2, customDispatcher.maxRequestsPerHost)
            assertEquals(3, customDispatcher.maxRequests)

            // Per-grid EndpointPolicy isolation holds despite sharing baseClient, pool, and dispatcher.
            val localUrl = "http://127.0.0.1:${server.address.port}/ok"
            val publicBlocked = runCatching { publicClient.get(localUrl) }.exceptionOrNull()
            assertTrue("publicHttp must block loopback, got $publicBlocked", publicBlocked is EndpointBlockedException)
            val probeBlocked = runCatching { probePublic.get(localUrl) }.exceptionOrNull()
            assertTrue("PUBLIC_ONLY probe client must block loopback, got $probeBlocked", probeBlocked is EndpointBlockedException)

            val okResp = probeLocal.get(localUrl)
            assertEquals(200, okResp.status)
            assertTrue(
                "Expected pooled idle connection in sharedHttpConnectionPool after probeLocal request",
                sharedPool.idleConnectionCount() >= 1,
            )

            // Evicting idle connections clears sockets opened by auxiliary/policy-scoped clients too.
            host.evictAllHttpIdleConnections()
            assertEquals(0, sharedPool.idleConnectionCount())
        } finally {
            host.scope.cancel()
            server.stop(0)
        }
    }

    @Test
    fun aggressiveTrimMemoryClearsGridHealthProbeCacheAndEvictsSharedPool() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = Prefs(app)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/ping") { exchange ->
            val body = "pong".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            initialEndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            scopeDispatcher = Dispatchers.Unconfined,
            renderBackendProbeDispatcher = Dispatchers.Unconfined,
        )
        try {
            val probeCalls = AtomicInteger(0)
            host.gridHealthProberOverride = { grids ->
                val _ = probeCalls.incrementAndGet()
                grids.associate { grid ->
                    grid.key to GridHealthProbeResult(
                        gridKey = grid.key,
                        gridLabel = grid.label,
                        status = GridHealthStatus.ONLINE,
                        latencyMs = 12L,
                        info = GridLiveInfo(gridName = grid.label),
                        probedAtMs = System.currentTimeMillis(),
                    )
                }
            }

            // Populate gridHealthProbeCache and open an idle socket on the shared pool.
            val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
            assertEquals(1, probeCalls.get())

            // Second non-forced probe hits cache without invoking prober again.
            val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
            assertEquals(1, probeCalls.get())

            val sharedPool = requireNotNull(host.sharedHttpConnectionPool)
            val localProbe = host.createPolicyScopedHttpClient(endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            assertEquals(200, localProbe.get("http://127.0.0.1:${server.address.port}/ping").status)
            assertTrue(sharedPool.idleConnectionCount() >= 1)

            // Non-aggressive trim evicts idle HTTP sockets without discarding the probe cache.
            host.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(0, sharedPool.idleConnectionCount())
            val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
            assertEquals(1, probeCalls.get())

            // Re-open an idle socket, then aggressive trim evicts sockets AND clears gridHealthProbeCache.
            assertEquals(200, localProbe.get("http://127.0.0.1:${server.address.port}/ping").status)
            assertTrue(sharedPool.idleConnectionCount() >= 1)
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, sharedPool.idleConnectionCount())

            val _ = host.probeAllSavedOnlineGrids(forceRefresh = false)
            assertEquals(
                "Aggressive trimMemory must clear gridHealthProbeCache so the next probe refreshes",
                2,
                probeCalls.get(),
            )
        } finally {
            host.scope.cancel()
            server.stop(0)
        }
    }
}
