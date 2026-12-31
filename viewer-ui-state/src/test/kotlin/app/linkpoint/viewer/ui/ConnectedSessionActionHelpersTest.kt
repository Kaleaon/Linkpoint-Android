package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class ConnectedSessionActionHelpersTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createSession(state: ConnectionState): Pair<ViewerSession, kotlinx.coroutines.CoroutineScope> {
        val scope = liveIoTestScope()
        val session = ViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state
        return session to scope
    }

    @Test
    fun runConnectedSessionAction_rethrowsCancellationExceptionEvenWhenOnFailureProvided() {
        val (session, scope) = createSession(ConnectionState.CONNECTED)
        try {
            var disconnectedCalled = false
            var failureCalled = false
            val expected = CancellationException("cancelled")
            var caught: CancellationException? = null
            try {
                val _ = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = "Disconnected",
                    onDisconnected = { disconnectedCalled = true },
                    onFailure = { failureCalled = true },
                ) {
                    throw expected
                }
            } catch (ce: CancellationException) {
                caught = ce
            }

            assertSame(expected, caught)
            assertFalse(disconnectedCalled)
            assertFalse(failureCalled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runConnectedSessionAction_routesIllegalStateExceptionToOnDisconnectedNotOnFailure() {
        val (session, scope) = createSession(ConnectionState.CONNECTED)
        try {
            var disconnectedMsg: String? = null
            var capturedFailure: Throwable? = null
            val ok = runConnectedSessionAction(
                session = session,
                disconnectedMessage = "Reconnecting to simulator.",
                onDisconnected = { disconnectedMsg = it },
                onFailure = { capturedFailure = it },
            ) {
                throw IllegalStateException("Not connected to Second Life")
            }

            assertFalse(ok)
            assertEquals("Reconnecting to simulator.", disconnectedMsg)
            assertNull(capturedFailure)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runConnectedSessionAction_invokesOnFailureAndReturnsFalseForOtherExceptions() {
        val (session, scope) = createSession(ConnectionState.CONNECTED)
        try {
            for (thrown in listOf(IOException("timeout"), IllegalArgumentException("Unknown region"))) {
                var disconnectedMsg: String? = null
                var capturedFailure: Throwable? = null
                val ok = runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = "Reconnecting to simulator.",
                    onDisconnected = { disconnectedMsg = it },
                    onFailure = { capturedFailure = it },
                ) {
                    throw thrown
                }

                assertFalse(ok)
                assertNull(disconnectedMsg)
                assertSame(thrown, capturedFailure)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runConnectedSessionAction_rethrowsOtherExceptionsWhenOnFailureIsNull() {
        val (session, scope) = createSession(ConnectionState.CONNECTED)
        try {
            for (thrown in listOf(IOException("timeout"), IllegalArgumentException("Unknown region"))) {
                var disconnectedCalled = false
                var caught: Throwable? = null
                try {
                    val _ = runConnectedSessionAction(
                        session = session,
                        disconnectedMessage = "Disconnected",
                        onDisconnected = { disconnectedCalled = true },
                    ) {
                        throw thrown
                    }
                } catch (t: Throwable) {
                    caught = t
                }

                assertSame(thrown, caught)
                assertFalse(disconnectedCalled)
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun runConnectedSessionAction_returnsTrueWhenActionCompletesNormally() {
        val (session, scope) = createSession(ConnectionState.CONNECTED)
        try {
            var ran = false
            var disconnectedCalled = false
            var failureCalled = false
            val ok = runConnectedSessionAction(
                session = session,
                disconnectedMessage = "Disconnected",
                onDisconnected = { disconnectedCalled = true },
                onFailure = { failureCalled = true },
            ) {
                ran = true
            }

            assertTrue(ok)
            assertTrue(ran)
            assertFalse(disconnectedCalled)
            assertFalse(failureCalled)
        } finally {
            scope.cancel()
        }
    }
}
