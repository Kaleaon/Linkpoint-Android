package app.linkpoint.viewer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.net.OkHttpViewerHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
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
}
