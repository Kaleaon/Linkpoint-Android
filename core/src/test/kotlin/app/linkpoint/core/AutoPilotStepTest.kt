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
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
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
    fun concurrentStepAutoPilotDoesNotResurrectCancelledAutoPilot() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)
            val stepper = kotlin.concurrent.thread(name = "autopilot-step-race") {
                while (!stop.get()) {
                    s.stepAutoPilot()
                }
            }
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                repeat(2_000) {
                    assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map", announce = false))
                    s.setMovement(forward = 1, strafe = 0, fromAutoPilot = false)
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)

                    assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map", announce = false))
                    assertTrue(s.teleportLocal(140f, 140f, 25f, recordHistory = false))
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                }
            } finally {
                stop.set(true)
                stepper.join(5_000L)
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun seatedTargetAvatarResolvesWorldPositionForDistanceAutoPilotAndTeleportAndFallsBackToCoarse() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                val targetId = UUID.randomUUID()
                val seatLocalId = 700L
                val avatarLocalId = 701L

                // Seat prim at (180, 90, 25), target avatar seated at local offset (0, 0, 0.5).
                s.scene.putForTest(
                    SimObject(
                        localId = seatLocalId,
                        fullId = UUID(7, seatLocalId),
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        position = Vec3(180f, 90f, 25f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                s.scene.putForTest(
                    SimObject(
                        localId = avatarLocalId,
                        fullId = targetId,
                        parentId = seatLocalId,
                        pcode = PCode.AVATAR,
                        position = Vec3(0f, 0f, 0.5f),
                        rotation = Quat.IDENTITY,
                    ),
                )

                // 1. resolveAvatarWorldPosition returns (180, 90, 25.5), not raw local (0, 0, 0.5).
                val resolved = s.resolveAvatarWorldPosition(targetId)
                assertEquals(Vec3(180f, 90f, 25.5f), resolved)

                // 2. computeDistanceToAvatar from (170, 90, 25.5) is exactly 10.0m, not ~192m to origin.
                s.setAgentPositionForTest(Vec3(170f, 90f, 25.5f))
                val dist = s.computeDistanceToAvatar(targetId)
                assertEquals(10.0f, dist!!, 1e-3f)

                // 3. stepAutoPilot (Following) steers east (+X, yaw ~ 0 rad) toward (180, 90, 25.5) instead of origin.
                assertTrue(s.startFollowAvatar(targetId, "Seated Friend"))
                val following = s.autoPilot.value as AutoPilotState.Following
                assertEquals(10.0f, following.distanceMeters, 1e-2f)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(0f, s.bodyYawRadians, 0.05f)

                // Moving near (178.5, 90, 25.5) puts us within stopDistance (2.5m) -> stops walking forward.
                s.setAgentPositionForTest(Vec3(178.5f, 90f, 25.5f))
                s.stepAutoPilot()
                assertEquals(0, s.locomotion.value.forward)

                // 4. teleportToAvatar targets ~(178.5, 90, 25.5) (1.5m personal-space offset from (180, 90, 25.5)).
                s.setAgentPositionForTest(Vec3(170f, 90f, 25.5f))
                assertTrue(s.teleportToAvatar(targetId))
                val tpMsg = s.chat.value.lastOrNull { it.text.contains("Teleporting to") }?.text
                assertTrue("Expected teleport near (178, 90, 25), got: $tpMsg", tpMsg?.contains("(178, 90, 25)") == true)

                // 5. Missing parent prim falls back to _nearby coarse coordinates instead of raw local (0, 0, 0.5).
                val orphanTargetId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 702L,
                        fullId = orphanTargetId,
                        parentId = 9999L, // missing parent
                        pcode = PCode.AVATAR,
                        position = Vec3(0f, 0f, 0.5f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.CoarseLocationUpdate,
                        WireWriter().u8(2).u8(170).u8(90).u8(6).u8(210).u8(120).u8(10)
                            .u16(0).u16(0xFFFF).u8(2).uuid(sim.agent).uuid(orphanTargetId).toByteArray(),
                        false,
                    ),
                )
                eventually { s.nearby.value.firstOrNull { it.id == orphanTargetId } }
                val fallbackPos = s.resolveAvatarWorldPosition(orphanTargetId)
                assertEquals(Vec3(210f, 120f, 40f), fallbackPos)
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
