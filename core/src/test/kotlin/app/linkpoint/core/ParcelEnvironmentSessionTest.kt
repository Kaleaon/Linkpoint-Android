package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Parcel environment, session level (design §6, W-4; session 215, split out
 * in session 216). Against the mock grid: region entry fetches the region
 * environment, and the sim-pushed ParcelProperties for the mock parcel
 * (LocalID 3) re-fetches it with `?parcelid=3`.
 *
 * A MockGrid socket test: it cannot run in this sandbox (the login POST to
 * the in-process grid times out the same way MockGridTest's does — the
 * standing socket set), so it lives in its own class, out of the quick run,
 * and is verified by the full `all` run wherever sockets work.
 */
class ParcelEnvironmentSessionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test fun sessionFetchesRegionThenParcelEnvironment() = runBlocking {
        val releaseRegion = CountDownLatch(1)
        MockGrid().apply {
            parcelEnvironmentUsesRegion = true
            beforeRegionEnvironmentReply = { check(releaseRegion.await(10, TimeUnit.SECONDS)) }
        }.start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val result = LoginClient.login(http, LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "t"))
            val s = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                s.connect(result)
                // The first ParcelProperties arrives while the region response is deliberately held.
                val _ = s.parcel.awaitStateValue(what = "initial parcel properties") { it?.takeIf { parcel -> parcel.localId == 3 } }
                releaseRegion.countDown()
                // The region environment arrives (the grid's day cycle replaces the estimate)…
                val _ = s.environment.awaitStateValue(what = "region environment") { it.takeIf { e -> !e.estimated } }
                // …and the parcel stub cannot erase the successful region bootstrap.
                val _ = grid.awaitState(what = "parcel environment request") {
                    it.envQueries.takeIf { q -> q.contains(null) && q.contains("parcelid=3") }
                }
                assertEquals(listOf(null, "parcelid=3"), grid.envQueries.toList())
            } finally {
                releaseRegion.countDown()
                s.logout()
                scope.cancel()
            }
        }
    }
}
