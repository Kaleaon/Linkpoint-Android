package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionAlwaysRunSyncTest {

    private fun login(sim: FakeSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 101,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Runner",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun alwaysRunFlags(sim: FakeSim): List<Boolean> =
        sim.packets
            .filter { it.first == Msg.SetAlwaysRun }
            .map { (_, body) ->
                val r = WireReader(body)
                r.uuid() // agentId
                r.uuid() // sessionId
                r.bool()
            }

    private suspend fun <T> eventually(timeoutMs: Long = 5000, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    @Test
    fun transientFastMovementSyncsSetAlwaysRunOnTransitionsWithoutOverwritingUserPreference() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim))
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertFalse(session.alwaysRun.value)

                // Normal walking must not emit SetAlwaysRun.
                session.setMovement(forward = 1, strafe = 0, fast = false)
                delay(80)
                assertEquals(emptyList<Boolean>(), alwaysRunFlags(sim))

                // Pushing joystick into run detent emits SetAlwaysRun(true) exactly once
                // and must NOT overwrite persistent user alwaysRun.
                repeat(4) {
                    session.setMovement(forward = 1, strafe = 0, fast = true)
                }
                eventually { alwaysRunFlags(sim).takeIf { it.isNotEmpty() } }
                delay(80)
                assertEquals(listOf(true), alwaysRunFlags(sim))
                assertFalse("Transient fast movement must not overwrite persistent alwaysRun", session.alwaysRun.value)
                assertTrue(session.locomotion.value.isRunning)

                // Easing back to walk emits SetAlwaysRun(false) exactly once.
                repeat(3) {
                    session.setMovement(forward = 1, strafe = 0, fast = false)
                }
                eventually { alwaysRunFlags(sim).takeIf { it.size >= 2 } }
                delay(80)
                assertEquals(listOf(true, false), alwaysRunFlags(sim))
                assertFalse(session.locomotion.value.isRunning)

                // Stopping movement while fast=true still clears transient run state.
                session.setMovement(forward = 1, strafe = 0, fast = true)
                eventually { alwaysRunFlags(sim).takeIf { it.size >= 3 } }
                session.setMovement(forward = 0, strafe = 0, fast = true)
                eventually { alwaysRunFlags(sim).takeIf { it.size >= 4 } }
                delay(80)
                assertEquals(listOf(true, false, true, false), alwaysRunFlags(sim))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun persistentAlwaysRunSurvivesTransientFastReleaseAndDisconnectClearsTransientState() = runBlocking {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim))

                // Enable persistent Always Run -> sends SetAlwaysRun(true) once.
                session.setAlwaysRun(true)
                eventually { alwaysRunFlags(sim).takeIf { it.size == 1 } }
                assertEquals(listOf(true), alwaysRunFlags(sim))
                assertTrue(session.alwaysRun.value)

                // Enter and release joystick run detent -> persistent Always Run stays true; no SetAlwaysRun(false) emitted.
                session.setMovement(forward = 1, strafe = 0, fast = true)
                session.setMovement(forward = 0, strafe = 0, fast = false)
                delay(80)
                assertEquals(listOf(true), alwaysRunFlags(sim))
                assertTrue(session.alwaysRun.value)

                // Turn off persistent Always Run -> sends SetAlwaysRun(false) once.
                session.setAlwaysRun(false)
                eventually { alwaysRunFlags(sim).takeIf { it.size == 2 } }
                assertEquals(listOf(true, false), alwaysRunFlags(sim))
                assertFalse(session.alwaysRun.value)

                // Start transient run, then logout -> transient run state is cleared on disconnect.
                session.setMovement(forward = 1, strafe = 0, fast = true)
                eventually { alwaysRunFlags(sim).takeIf { it.size == 3 } }
                session.logout()
                assertEquals(ConnectionState.DISCONNECTED, session.state.value)

                // Reconnect and walk normally -> no stale SetAlwaysRun(true) from previous session.
                sim.packets.clear()
                session.connect(login(sim))
                session.setMovement(forward = 1, strafe = 0, fast = false)
                delay(80)
                assertEquals(emptyList<Boolean>(), alwaysRunFlags(sim))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
