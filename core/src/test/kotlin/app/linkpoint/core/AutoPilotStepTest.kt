package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AutoPilotStepTest {

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private suspend fun <T> eventually(timeoutMs: Long = 5_000L, f: () -> T?): T {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            f()?.let { return it }
            delay(20)
        }
        error("Timed out after ${timeoutMs}ms waiting for condition")
    }

    private suspend fun connectSession(sim: FakeSim): Pair<ViewerSession, CoroutineScope> {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = ViewerSession(noHttp, sc, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
        s.connect(
            LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 99,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "",
                firstName = "Test",
                lastName = "Resident",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ),
        )
        eventually { s.region.value?.takeIf { it.handle != 0L } }
        return s to sc
    }

    @Test
    fun threeDAutopilotDoesNotStallIn35To40mDeadband() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                // Start directly under a 3D target 3.75m higher (previously stalled in 3.5m..4.0m gap).
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startAutoPilotTo(128f, 128f, 33.75f, label = "Ledge"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("3.75m dz must engage flight", s.locomotion.value.isFlying)
                assertEquals("3.75m dz must apply upward thrust", 1, s.locomotion.value.up)

                // Once within arrival Z tolerance (3.4m), autopilot arrives cleanly and hovers without dropping flight.
                s.setAgentPositionForTest(Vec3(128f, 128f, 30.35f))
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.up)

                // Symmetric downward check: 3.75m below engages flight with downward thrust.
                s.setFlying(false)
                s.setAgentPositionForTest(Vec3(128f, 128f, 40f))
                assertTrue(s.startAutoPilotTo(128f, 128f, 36.25f, label = "Lower Ledge"))
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(-1, s.locomotion.value.up)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun threeDDescentMaintainsFlightHysteresisWithoutMidAirDrop() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setAgentPositionForTest(Vec3(100f, 128f, 50f))
                assertTrue(s.startAutoPilotTo(128f, 128f, 40f, label = "Sky Deck"))
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(-1, s.locomotion.value.up)
                assertEquals(1, s.locomotion.value.forward)

                // Descending through 3.8m, 3.0m, and 1.0m while still horizontally away must stay flying.
                for (z in listOf(43.8f, 43.0f, 41.0f)) {
                    s.setAgentPositionForTest(Vec3(118f, 128f, z))
                    s.stepAutoPilot()
                    assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                    assertTrue("Must not drop flight mid-air at z=$z", s.locomotion.value.isFlying)
                    assertEquals(1, s.locomotion.value.forward)
                }

                // Arrival halts directional movement while preserving hover flight.
                s.setAgentPositionForTest(Vec3(127.5f, 128f, 41.0f))
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun twoDMinimapWalkIgnoresTerrainSlopeHeightDifference() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 22f))
                assertTrue(s.startAutoPilotTo(120f, 100f, z = null, label = "Mini-Map"))
                val active = s.autoPilot.value as AutoPilotState.WalkingTo
                assertNull("2D minimap walk must keep targetZ null", active.targetZ)
                assertFalse("2D minimap walk must not engage flight", s.locomotion.value.isFlying)

                // Avatar walks up a 14m hill to (119.5, 100, 36) -> arrives based on horizontal distance only.
                s.setAgentPositionForTest(Vec3(119.5f, 100f, 36f))
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.locomotion.value.isFlying)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun coarseFollowDescendsBelowCurrentAltitude() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                val targetId = UUID.randomUUID()
                // CoarseLocationUpdate z byte is multiplied by 4m: 6*4=24m for target, while self is at 48m.
                sim.inject(
                    Outgoing(
                        Msg.CoarseLocationUpdate,
                        WireWriter().u8(2).u8(128).u8(128).u8(12).u8(140).u8(128).u8(6)
                            .u16(0).u16(0xFFFF).u8(2).uuid(sim.agent).uuid(targetId).toByteArray(),
                        false,
                    ),
                )
                eventually { s.nearby.value.firstOrNull { it.id == targetId } }

                s.setAgentPositionForTest(Vec3(128f, 128f, 48f))
                assertTrue(s.startFollowAvatar(targetId, "Lower Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertTrue("Coarse follow must fly to descend toward lower target", s.locomotion.value.isFlying)
                assertEquals("Coarse follow must descend (up = -1)", -1, s.locomotion.value.up)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun autoPilotReturnsToIdleOnManualOverrideTeleportAndTeardown() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))

                // 1. Manual movement override clears autopilot.
                assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                s.setMovement(forward = 1, strafe = 0, fromAutoPilot = false)
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)

                // 2. Local teleport clears autopilot.
                assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.teleportLocal(140f, 140f, 25f))
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)

                // 3. Disconnect teardown clears autopilot.
                assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                s.logout()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun startAutoPilotToAndTeleportLocalReturnFalseWhenDisconnectedOrReconnecting() = runBlocking {
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sim = FakeSim("AutoPilotReconnectSim")
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val recovery = ErrorRecoveryManager(monitor, sc)
        val s = ViewerSession(
            http = noHttp,
            scope = sc,
            silenceTimeoutMs = 250L,
            watchdogIntervalMs = 50L,
            networkMonitor = monitor,
            errorRecoveryManager = recovery,
            reconnectProbeMs = 2_000L,
            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            // 1. Disconnected before login: must return false without throwing.
            assertEquals(ConnectionState.DISCONNECTED, s.state.value)
            assertFalse(
                "startAutoPilotTo() must return false when disconnected",
                s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"),
            )
            assertEquals(AutoPilotState.Idle, s.autoPilot.value)
            assertFalse(
                "teleportLocal() must return false when disconnected",
                s.teleportLocal(140f, 140f, 25f),
            )

            // 2. Connect, then drop simulator so session enters RECONNECTING.
            s.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 102,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            eventually { s.region.value?.takeIf { it.handle != 0L } }
            sim.close()

            eventually(timeoutMs = 5_000L) {
                s.state.value.takeIf { it == ConnectionState.RECONNECTING }
            }
            assertFalse(
                "startAutoPilotTo() must return false when reconnecting",
                s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"),
            )
            assertEquals(AutoPilotState.Idle, s.autoPilot.value)
            assertFalse(
                "teleportLocal() must return false when reconnecting",
                s.teleportLocal(140f, 140f, 25f),
            )
        } finally {
            try {
                sim.close()
            } catch (_: Exception) {
            }
            if (s.state.value != ConnectionState.DISCONNECTED) {
                s.logout()
            }
            sc.cancel()
        }
    }
}
