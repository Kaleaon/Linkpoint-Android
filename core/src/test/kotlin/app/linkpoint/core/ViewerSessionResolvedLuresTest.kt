package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LureResponseStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ViewerSessionResolvedLuresTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `acceptOffer and declineOffer record resolved lures while keeping offers restricted to unresolved`(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "lure-test"),
                )
                val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val peerId = UUID.randomUUID()
                val acceptedLure = PendingOffer.Lure(
                    id = UUID.randomUUID(),
                    fromName = "Aria Vance",
                    text = "Come check out the new gallery build!",
                    fromAgentId = peerId,
                )
                val declinedLure = PendingOffer.Lure(
                    id = UUID.randomUUID(),
                    fromName = "Aria Vance",
                    text = "Meet us over at the plaza too",
                    fromAgentId = peerId,
                )
                session._offers.value = listOf(acceptedLure, declinedLure)

                session.acceptOffer(acceptedLure)
                assertEquals(listOf(declinedLure), session.offers.value)
                assertEquals(1, session.resolvedLures.value.size)
                assertEquals(acceptedLure, session.resolvedLures.value[0].lure)
                assertEquals(LureResponseStatus.ACCEPTED, session.resolvedLures.value[0].status)

                session.declineOffer(declinedLure)
                assertTrue(session.offers.value.isEmpty())
                assertEquals(2, session.resolvedLures.value.size)
                assertEquals(declinedLure, session.resolvedLures.value[1].lure)
                assertEquals(LureResponseStatus.DECLINED, session.resolvedLures.value[1].status)

                // Captured callbacks must not rewrite a resolved lure or initiate a stale teleport.
                val resolved = session.resolvedLures.value
                val activeAttempt = session.teleportSession.value?.attemptId
                session.declineOffer(acceptedLure)
                session.acceptOffer(declinedLure)
                assertEquals(resolved, session.resolvedLures.value)
                assertEquals(activeAttempt, session.teleportSession.value?.attemptId)
                assertTrue(session.offers.value.isEmpty())

                session.logout()
                assertTrue(session.offers.value.isEmpty())
                assertTrue(session.resolvedLures.value.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `acceptOffer aborted by RLVa restriction does not mark lure as resolved`(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "lure-rlva-test"),
                )
                val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)

                val collarId = UUID.randomUUID()
                val blockedSender = UUID.randomUUID()
                session.setRlvaEnabled(true)
                session.rlva.processCommand(collarId, "Collar", "@tplure=n")

                val blockedLure = PendingOffer.Lure(
                    id = UUID.randomUUID(),
                    fromName = "Stranger",
                    text = "Restricted teleport",
                    fromAgentId = blockedSender,
                )
                session._offers.value = listOf(blockedLure)

                session.acceptOffer(blockedLure)
                assertEquals(listOf(blockedLure), session.offers.value)
                assertTrue(session.resolvedLures.value.isEmpty())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun `resolvedLures is bounded to MAX_RESOLVED_LURES and cleared on resetSessionState`() = runTest {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = backgroundScope
        try {
            val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val total = ViewerSession.MAX_RESOLVED_LURES + 10
            val lures = (0 until total).map { index ->
                PendingOffer.Lure(
                    id = UUID.randomUUID(),
                    fromName = "Resident $index",
                    text = "Invite $index",
                    fromAgentId = UUID.randomUUID(),
                )
            }
            lures.forEach { lure ->
                session.recordResolvedLure(lure, LureResponseStatus.DECLINED)
            }

            assertEquals(ViewerSession.MAX_RESOLVED_LURES, session.resolvedLures.value.size)
            assertEquals(lures[10].id, session.resolvedLures.value.first().id)
            assertEquals(lures.last().id, session.resolvedLures.value.last().id)

            session.resetSessionState()
            assertTrue(session.resolvedLures.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
