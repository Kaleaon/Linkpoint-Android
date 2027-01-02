package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [shouldRetainSessionForegroundService] verifying every combination
 * of primary connection state, primary login in progress, primary auto-reconnect, active
 * companion sessions, and auto-reconnecting companion sessions.
 */
class SessionServiceRetentionTest {

    @Test
    fun `shouldRetainSessionForegroundService evaluates exhaustive truth table`() {
        val booleans = listOf(false, true)
        for (primaryState in ConnectionState.entries) {
            for (primaryLoginInProgress in booleans) {
                for (primaryAutoReconnectActive in booleans) {
                    for (hasActiveCompanionSessions in booleans) {
                        for (hasCompanionAutoReconnect in booleans) {
                            val expected = primaryState != ConnectionState.DISCONNECTED ||
                                primaryLoginInProgress ||
                                primaryAutoReconnectActive ||
                                hasActiveCompanionSessions ||
                                hasCompanionAutoReconnect
                            val actual = shouldRetainSessionForegroundService(
                                primaryConnectionState = primaryState,
                                primaryLoginInProgress = primaryLoginInProgress,
                                primaryAutoReconnectActive = primaryAutoReconnectActive,
                                hasActiveCompanionSessions = hasActiveCompanionSessions,
                                hasCompanionAutoReconnect = hasCompanionAutoReconnect,
                            )
                            assertEquals(
                                "Unexpected retention for state=$primaryState, login=$primaryLoginInProgress, " +
                                    "primaryReconnect=$primaryAutoReconnectActive, companionActive=$hasActiveCompanionSessions, " +
                                    "companionReconnect=$hasCompanionAutoReconnect",
                                expected,
                                actual,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `allows teardown only when primary and all companions are completely idle`() {
        assertFalse(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                primaryLoginInProgress = false,
                primaryAutoReconnectActive = false,
                hasActiveCompanionSessions = false,
                hasCompanionAutoReconnect = false,
            ),
        )
    }

    @Test
    fun `retains service when primary is disconnected but companion is active or auto-reconnecting`() {
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                hasActiveCompanionSessions = true,
            ),
        )
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                hasCompanionAutoReconnect = true,
            ),
        )
    }

    @Test
    fun `retains service when companions are idle but primary is active, logging in, or reconnecting`() {
        for (state in listOf(
            ConnectionState.CONNECTING,
            ConnectionState.CONNECTED,
            ConnectionState.RECONNECTING,
            ConnectionState.LOGGING_OUT,
        )) {
            assertTrue(
                "Primary state $state must retain service",
                shouldRetainSessionForegroundService(primaryConnectionState = state),
            )
        }
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                primaryLoginInProgress = true,
            ),
        )
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                primaryAutoReconnectActive = true,
            ),
        )
    }

    @Test
    fun `retains service when disconnected while offline media playback is active`() {
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
            ),
        )
        assertFalse(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                mediaActive = false,
            ),
        )
    }

    @Test
    fun `disconnected media retains service only when media foreground promotion is allowed`() {
        assertFalse(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
                mediaForegroundPromotionAllowed = false,
            ),
        )
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                mediaActive = true,
                mediaForegroundPromotionAllowed = true,
            ),
        )
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.RECONNECTING,
                mediaActive = true,
                mediaForegroundPromotionAllowed = false,
            ),
        )
        assertTrue(
            shouldRetainSessionForegroundService(
                primaryConnectionState = ConnectionState.DISCONNECTED,
                hasActiveCompanionSessions = true,
                mediaActive = true,
                mediaForegroundPromotionAllowed = false,
            ),
        )
    }
}
