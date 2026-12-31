package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AutoPilotStepTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private suspend fun connectSession(
        sim: FakeSim,
        foregroundIdleUpdateIntervalMs: Long = 1_000L,
        regionSizeX: Float = RegionInfo.DEFAULT_SIZE_METERS,
        regionSizeY: Float = RegionInfo.DEFAULT_SIZE_METERS,
        monotonicClock: () -> Long = { System.nanoTime() / 1_000_000L },
    ): Pair<ViewerSession, CoroutineScope> {
        val sc = liveIoTestScope()
        val s = createTestViewerSession(
            noHttp,
            sc,
            monotonicClock = monotonicClock,
            foregroundIdleUpdateIntervalMs = foregroundIdleUpdateIntervalMs,
        )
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
                regionSizeX = regionSizeX,
                regionSizeY = regionSizeY,
                raw = emptyMap(),
            ),
        )
        val _ = s.region.awaitStateValue(what = "region handle") { it?.takeIf { r -> r.handle != 0L } }
        return s to sc
    }

    private suspend fun connectSessionWithEventQueue(
        sim: FakeSim,
        monotonicClock: () -> Long = System::currentTimeMillis,
    ): Triple<ViewerSession, CoroutineScope, ScriptedEventQueue> {
        val sc = liveIoTestScope()
        val eq = ScriptedEventQueue()
        val http = FakeHttp { url, _ ->
            when {
                url.endsWith("/seed") -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                )

                url.endsWith("/eq") -> eq.pollResponse()

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val s = createTestViewerSession(http, sc, monotonicClock = monotonicClock)
        s.connect(
            LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 99,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = "https://caps.test/seed",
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
        val _ = s.region.awaitStateValue(what = "region handle") { it?.takeIf { r -> r.handle != 0L } }
        return Triple(s, sc, eq)
    }

    private fun parcelPropertiesEvent(localId: Int, name: String, parcelFlags: Long): Map<String, Any> = mapOf(
        "message" to "ParcelProperties",
        "body" to mapOf(
            "ParcelData" to listOf(
                mapOf(
                    "LocalID" to localId,
                    "Name" to name,
                    "ParcelFlags" to parcelFlags,
                ),
            ),
        ),
    )

    private fun avatarAnimationPacket(avatarId: UUID, vararg animIds: UUID): Outgoing {
        val w = WireWriter()
        w.uuid(avatarId)
        w.u8(animIds.size)
        animIds.forEachIndexed { idx, id ->
            w.uuid(id)
            w.s32(idx + 1)
        }
        w.u8(0)
        w.u8(0)
        return Outgoing(Msg.AvatarAnimation, w.toByteArray(), reliable = true)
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
                val _ = s.nearby.awaitStateValue(what = "target avatar in nearby") { list -> list.firstOrNull { it.id == targetId } }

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
                val _ = s.nearby.awaitStateValue(what = "orphan target in nearby") { list -> list.firstOrNull { it.id == orphanTargetId } }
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
        val sc = liveIoTestScope()
        val sim = FakeSim("AutoPilotReconnectSim")
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val recovery = ErrorRecoveryManager(monitor, sc)
        val s = createTestViewerSession(
            http = noHttp,
            scope = sc,
            silenceTimeoutMs = 250L,
            watchdogIntervalMs = 50L,
            networkMonitor = monitor,
            errorRecoveryManager = recovery,
            reconnectProbeMs = 2_000L,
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
            val _ = s.region.awaitStateValue(what = "region handle") { it?.takeIf { r -> r.handle != 0L } }
            sim.close()

            val _ = s.state.awaitState(timeoutMs = 5_000L, what = "RECONNECTING state") { it == ConnectionState.RECONNECTING }
            assertFalse(
                "startAutoPilotTo() must return false when reconnecting",
                s.startAutoPilotTo(160f, 160f, z = null, label = "Mini-Map"),
            )
            assertEquals(AutoPilotState.Idle, s.autoPilot.value)
            assertFalse(
                "teleportLocal() must return false when reconnecting",
                s.teleportLocal(140f, 140f, 25f),
            )

            s.logout()
            assertEquals(ConnectionState.DISCONNECTED, s.state.value)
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

    @Test
    fun stepAutoPilotDoesNotFlyOrStallOnHigherAltitudeUnderRlvaFlyRestriction() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setRlvaEnabled(true)
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        WireWriter()
                            .str1("RLVa Collar")
                            .uuid(UUID.randomUUID())
                            .uuid(sim.agent)
                            .u8(2).u8(8).u8(1)
                            .vec3(128f, 128f, 30f)
                            .str2("@fly=n")
                            .toByteArray(),
                        reliable = true,
                    ),
                )
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n restriction") { !s.rlva.canFly() }

                // 1. WalkingTo a target 15m higher must walk horizontally without flying or vertical thrust.
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                val beforeWalkUpdates = sim.agentUpdates.size
                assertTrue(s.startAutoPilotTo(140f, 128f, 45f, label = "High Platform"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertFalse("Auto-Pilot must not enable flight under @fly=n", s.isFlying.value)
                assertFalse("Auto-Pilot locomotion must not be flying under @fly=n", s.locomotion.value.isFlying)
                assertEquals("Auto-Pilot must keep up == 0 when flight is restricted", 0, s.locomotion.value.up)
                assertEquals("Auto-Pilot must still walk forward horizontally", 1, s.locomotion.value.forward)

                val walkFlags = sim.awaitState(what = "walk AgentUpdate") {
                    if (sim.agentUpdates.size > beforeWalkUpdates) {
                        ByteBuffer.wrap(sim.agentUpdates.last()).order(ByteOrder.LITTLE_ENDIAN).getInt(109).toLong() and 0xFFFFFFFFL
                    } else {
                        null
                    }
                }
                assertEquals("AgentControl.FLY must remain unset during Auto-Pilot under @fly=n", 0L, walkFlags and AgentControl.FLY)

                // Reaching horizontal stop distance completes WalkingTo cleanly instead of stalling on unreachable Z.
                s.setAgentPositionForTest(Vec3(139.5f, 128f, 30f))
                s.stepAutoPilot()
                assertEquals(
                    "WalkingTo must complete upon horizontal arrival when @fly=n blocks vertical climb",
                    AutoPilotState.Idle,
                    s.autoPilot.value,
                )
                assertFalse(s.isFlying.value)
                assertEquals(0, s.locomotion.value.up)

                // 2. Following an avatar 15m higher walks horizontally and pauses at horizontal stop distance without flying.
                val targetId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 801L,
                        fullId = targetId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(140f, 128f, 45f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startFollowAvatar(targetId, "Sky Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)

                s.setAgentPositionForTest(Vec3(138.5f, 128f, 30f))
                s.stepAutoPilot()
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals("Following must pause forward motion at horizontal stop distance under @fly=n", 0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun stepAutoPilotDoesNotFlyOrStallOnNoFlyParcelForWalkFollowAndWalkToSit() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc, eq) = connectSessionWithEventQueue(sim)
            try {
                assertTrue(s.parcelAllowsFly.value)
                eq.enqueue(parcelPropertiesEvent(localId = 11, name = "No-Fly Courtyard", parcelFlags = 0L))
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false") { !it }
                assertFalse(s.parcelAllowsFly.value)

                // 1. 3D WalkingTo target 15m higher (> 3.5m tolerance) walks horizontally without flying.
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                val beforeWalkUpdates = sim.agentUpdates.size
                assertTrue(s.startAutoPilotTo(140f, 128f, 45f, label = "Upper Balcony"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertFalse("Auto-Pilot must not enable flight on no-fly parcel", s.isFlying.value)
                assertFalse("Auto-Pilot locomotion must stay grounded on no-fly parcel", s.locomotion.value.isFlying)
                assertEquals("Auto-Pilot must keep up == 0 on no-fly parcel", 0, s.locomotion.value.up)
                assertEquals("Auto-Pilot must still walk forward horizontally", 1, s.locomotion.value.forward)

                val walkFlags = sim.awaitState(what = "no-fly walk AgentUpdate") {
                    if (sim.agentUpdates.size > beforeWalkUpdates) {
                        ByteBuffer.wrap(sim.agentUpdates.last()).order(ByteOrder.LITTLE_ENDIAN).getInt(109).toLong() and 0xFFFFFFFFL
                    } else {
                        null
                    }
                }
                assertEquals("AgentControl.FLY must remain unset on no-fly parcel", 0L, walkFlags and AgentControl.FLY)

                // Reaching horizontal stop distance completes WalkingTo cleanly despite |dz| > 3.5m.
                s.setAgentPositionForTest(Vec3(139.5f, 128f, 30f))
                s.stepAutoPilot()
                assertEquals(
                    "WalkingTo must complete on horizontal arrival on no-fly parcel",
                    AutoPilotState.Idle,
                    s.autoPilot.value,
                )
                assertFalse(s.isFlying.value)
                assertEquals(0, s.locomotion.value.up)

                // 2. 3D Following an avatar 15m higher walks horizontally and pauses at horizontal stop distance.
                val targetId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 810L,
                        fullId = targetId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(140f, 128f, 45f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startFollowAvatar(targetId, "Balcony Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)

                s.setAgentPositionForTest(Vec3(138.5f, 128f, 30f))
                s.stepAutoPilot()
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals("Following must pause forward motion at horizontal stop distance on no-fly parcel", 0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)
                s.stopAutoPilot()

                // 3. Walk-to-sit on a prim 15m higher walks horizontally without flying and confirms AgentSit on horizontal arrival.
                val chairId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 811L,
                        fullId = chairId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        position = Vec3(140f, 128f, 45f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                val beforeSitCount = sim.received.count { it == Msg.AgentSit }
                assertTrue(s.sitOn(chairId))
                sim.inject(
                    Outgoing(
                        Msg.AvatarSitResponse,
                        WireWriter()
                            .uuid(chairId)
                            .bool(true)
                            .vec3(0f, 0f, 0f)
                            .quat(0f, 0f, 0f)
                            .vec3(0f, 0f, 0f)
                            .vec3(0f, 0f, 0f)
                            .bool(false)
                            .toByteArray(),
                        reliable = true,
                    ),
                )
                val _ = s.autoPilot.awaitStateValue(what = "walk-to-sit autopilot active") { it as? AutoPilotState.WalkingTo }
                assertFalse("Walk-to-sit must not enable flight on no-fly parcel", s.isFlying.value)
                assertFalse("Walk-to-sit locomotion must stay grounded on no-fly parcel", s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals("AgentSit must not fire before horizontal arrival", beforeSitCount, sim.received.count { it == Msg.AgentSit })

                // Move within walk-to-sit horizontal stop distance (1.5m) while still 15m below chair.
                s.setAgentPositionForTest(Vec3(139.0f, 128f, 30f))
                s.stepAutoPilot()
                assertEquals("Walk-to-sit must complete on horizontal arrival on no-fly parcel", AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)
                assertEquals(0, s.locomotion.value.up)
                val _ = sim.awaitState(what = "AgentSit sent after horizontal arrival") { f ->
                    if (f.received.count { it == Msg.AgentSit } > beforeSitCount) true else null
                }
            } finally {
                eq.close()
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun airborneAutoPilotPreservesFlightCrossingIntoNoFlyParcelAndFallsBackWhenForceLanded() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc, eq) = connectSessionWithEventQueue(sim)
            try {
                // Start on a fly-allowed parcel and launch 3D Auto-Pilot so avatar becomes airborne.
                assertTrue(s.parcelAllowsFly.value)
                s.setAgentPositionForTest(Vec3(100f, 128f, 50f))
                assertTrue(s.startAutoPilotTo(140f, 128f, 60f, label = "Sky Bridge"))
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.up)

                // Simulator confirms airborne state (clears pendingFlyState grace window).
                val hoverUuid = UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d")
                sim.inject(avatarAnimationPacket(sim.agent, hoverUuid))
                val _ = s.isFlying.awaitState(what = "confirmed flying") { it }

                // Cross into a no-fly parcel while already airborne: Auto-Pilot must NOT drop flight mid-air.
                eq.enqueue(parcelPropertiesEvent(localId = 12, name = "No-Fly Estate", parcelFlags = 0L))
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false after crossing") { !it }
                s.setAgentPositionForTest(Vec3(115f, 128f, 54f))
                s.stepAutoPilot()
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Already-airborne Auto-Pilot must not drop flight mid-air on no-fly parcel", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.up)
                assertEquals(1, s.locomotion.value.forward)

                // Simulator force-lands the avatar via grounded STAND animation -> next stepAutoPilot falls back cleanly.
                val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.isFlying.awaitState(what = "simulator force-landed avatar") { !it }
                assertFalse(s.locomotion.value.isFlying)

                s.setAgentPositionForTest(Vec3(125f, 128f, 30f))
                s.stepAutoPilot()
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertFalse("After simulator force-land on no-fly parcel, Auto-Pilot must not re-engage flight", s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(1, s.locomotion.value.forward)

                // Reaching horizontal stop distance completes cleanly despite 30m vertical gap.
                s.setAgentPositionForTest(Vec3(139.5f, 128f, 30f))
                s.stepAutoPilot()
                assertEquals(
                    "Auto-Pilot must complete on horizontal arrival after force-land on no-fly parcel",
                    AutoPilotState.Idle,
                    s.autoPilot.value,
                )
                assertFalse(s.isFlying.value)
                assertEquals(0, s.locomotion.value.up)

                // Sanity check: re-entering a fly-allowed parcel restores normal 3D flight initiation.
                eq.enqueue(parcelPropertiesEvent(localId = 13, name = "Fly Plaza", parcelFlags = ParcelFlags.ALLOW_FLY))
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly restored") { it }
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startAutoPilotTo(128f, 128f, 45f, label = "High Deck"))
                assertTrue("Auto-Pilot must resume flying on fly-allowed parcel", s.isFlying.value)
                assertEquals(1, s.locomotion.value.up)
            } finally {
                eq.close()
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun startAutoPilotToImmediatelyWakesAgentUpdateLoopFromIdle() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L)
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                val wakesBefore = s.agentUpdateLoopWakeCount.value

                assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Plaza"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)

                val _ = s.agentUpdateLoopWakeCount.awaitState(
                    what = "agentUpdateLoop wake on startAutoPilotTo",
                    timeoutMs = 2_000L,
                ) { it > wakesBefore }
                assertEquals(100L, s.agentUpdateDelayMs())
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun startFollowAvatarImmediatelyWakesAgentUpdateLoopFromIdle() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L)
            try {
                val targetId = UUID.randomUUID()
                sim.inject(
                    Outgoing(
                        Msg.CoarseLocationUpdate,
                        WireWriter().u8(2).u8(128).u8(128).u8(7).u8(148).u8(128).u8(7)
                            .u16(0).u16(0xFFFF).u8(2).uuid(sim.agent).uuid(targetId).toByteArray(),
                        false,
                    ),
                )
                val _ = s.nearby.awaitStateValue(what = "follow target in nearby") { list ->
                    list.firstOrNull { it.id == targetId }
                }

                s.setAgentPositionForTest(Vec3(128f, 128f, 28f))
                val wakesBefore = s.agentUpdateLoopWakeCount.value

                assertTrue(s.startFollowAvatar(targetId, "Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)

                val _ = s.agentUpdateLoopWakeCount.awaitState(
                    what = "agentUpdateLoop wake on startFollowAvatar",
                    timeoutMs = 2_000L,
                ) { it > wakesBefore }
                assertEquals(100L, s.agentUpdateDelayMs())
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun activeSetMovementImmediatelyWakesAgentUpdateLoopFromIdle() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L)
            try {
                val wakesBefore = s.agentUpdateLoopWakeCount.value

                s.setMovement(forward = 1, strafe = 0)

                val _ = s.agentUpdateLoopWakeCount.awaitState(
                    what = "agentUpdateLoop wake on active setMovement",
                    timeoutMs = 2_000L,
                ) { it > wakesBefore }
                assertEquals(100L, s.agentUpdateDelayMs())
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun passiveSetMovementAndAlreadyArrivedAutoPilotDoNotWakeAgentUpdateLoopEarly() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L)
            try {
                s.setAgentPositionForTest(Vec3(128f, 128f, 25f))
                val wakesBefore = s.agentUpdateLoopWakeCount.value

                // Passive-only flags (FLY, MOUSELOOK, cameraHeadingOnly) must not wake the idle loop.
                s.setMovement(forward = 0, strafe = 0, fly = true, mouselook = true)
                s.setMovement(forward = 0, strafe = 0, yaw = 0.5f, mouselook = true, cameraHeadingOnly = true)

                // Already-arrived target finishes immediately during stepAutoPilot() and resets to Idle.
                assertTrue(s.startAutoPilotTo(128.5f, 128f, z = null, label = "Here", stopDistanceMeters = 2.0f))
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)

                val earlyWake = withTimeoutOrNull(250L) {
                    s.agentUpdateLoopWakeCount.first { it > wakesBefore }
                }
                assertNull("Passive flags and already-arrived Auto-Pilot must not wake idle loop early", earlyWake)
                assertEquals(30_000L, s.agentUpdateDelayMs())
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun pausedSessionDoesNotWakeAgentUpdateLoopOnLocomotionStart() = runBlocking {
        FakeSim().use { sim ->
            val fakeMono = FakeMonotonicClock(1_000L)
            val sc = liveIoTestScope()
            val s = createTestViewerSession(
                http = noHttp,
                scope = sc,
                monotonicClock = fakeMono::get,
                backgroundPauseDelayMs = 10_000L,
                backgroundPauseDelay = fakeMono::awaitDelay,
                foregroundIdleUpdateIntervalMs = 30_000L,
                backgroundIdleUpdateIntervalMs = 30_000L,
            )
            try {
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
                val _ = s.region.awaitStateValue(what = "region handle") { it?.takeIf { r -> r.handle != 0L } }

                s.setForeground(false)
                fakeMono.awaitWaiter()
                fakeMono.advanceBy(10_000L)
                val _ = s.agentPaused.awaitState(what = "agentPaused true") { it }

                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                val wakesBefore = s.agentUpdateLoopWakeCount.value

                s.setMovement(forward = 1, strafe = 0)
                assertTrue(s.startAutoPilotTo(160f, 160f, z = null, label = "Paused Target"))

                val earlyWake = withTimeoutOrNull(250L) {
                    s.agentUpdateLoopWakeCount.first { it > wakesBefore }
                }
                assertNull("Paused session must not wake agentUpdateLoop on locomotion start", earlyWake)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun zeroVectorSetMovementDoesNotClobberActiveAutoPilotWhileDirectionalInputCancels() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                // Start 3D AutoPilot to an elevated target so stepAutoPilot engages flight, forward, and upward thrust.
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                assertTrue(s.startAutoPilotTo(140f, 100f, z = 40f, label = "Sky Platform"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Elevated AutoPilot must engage flight", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.up)
                val autoPilotYaw = s.bodyYawRadians

                // Non-AutoPilot zero-vector calls (simulating flight/run/mouselook toggle from the input loop)
                // must be ignored so AutoPilot locomotion, flight, and heading remain intact.
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    yaw = -2.1f,
                    fly = false,
                    fast = true,
                    turn = 0,
                    mouselook = true,
                    fromAutoPilot = false,
                    primaryFire = false,
                )
                assertTrue("Zero-vector setMovement must not cancel AutoPilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Zero-vector setMovement must preserve AutoPilot flight", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals("Zero-vector setMovement must preserve forward thrust", 1, s.locomotion.value.forward)
                assertEquals("Zero-vector setMovement must preserve upward thrust", 1, s.locomotion.value.up)
                assertEquals("Zero-vector setMovement must preserve AutoPilot bodyYaw", autoPilotYaw, s.bodyYawRadians, 1e-4f)

                // Explicit directional input must still cancel AutoPilot immediately and apply manual movement.
                s.setMovement(
                    forward = -1,
                    strafe = 0,
                    up = 0,
                    yaw = 1.25f,
                    fly = true,
                    fromAutoPilot = false,
                )
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertEquals(-1, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(1.25f, s.bodyYawRadians, 1e-4f)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun varRegionLoginAndHandoffEventsPlumbBoundsForAutoPilotAndWalkToSit() = runBlocking {
        // 1. LoginClient.parseResult parses region_size_x/region_size_y and sanitizes malformed/out-of-range values.
        val parsedVar = LoginClient.parseResult(
            mapOf(
                "agent_id" to UUID.randomUUID().toString(),
                "session_id" to UUID.randomUUID().toString(),
                "secure_session_id" to "",
                "circuit_code" to 42,
                "sim_ip" to "127.0.0.1",
                "sim_port" to 9000,
                "seed_capability" to "",
                "first_name" to "Var",
                "last_name" to "Resident",
                "region_x" to 256000,
                "region_y" to 256000,
                "region_size_x" to 1024,
                "region_size_y" to 1024,
            ),
        )
        assertEquals(1024f, parsedVar.regionSizeX, 0.01f)
        assertEquals(1024f, parsedVar.regionSizeY, 0.01f)

        val parsedMalformed = LoginClient.parseResult(
            mapOf(
                "agent_id" to UUID.randomUUID().toString(),
                "session_id" to UUID.randomUUID().toString(),
                "secure_session_id" to "",
                "circuit_code" to 42,
                "sim_ip" to "127.0.0.1",
                "sim_port" to 9000,
                "seed_capability" to "",
                "first_name" to "Bad",
                "last_name" to "Resident",
                "region_x" to 256000,
                "region_y" to 256000,
                "region_size_x" to -128,
                "region_size_y" to 99_999,
            ),
        )
        assertEquals(RegionInfo.DEFAULT_SIZE_METERS, parsedMalformed.regionSizeX, 0.01f)
        assertEquals(RegionInfo.MAX_SIZE_METERS, parsedMalformed.regionSizeY, 0.01f)

        // 2. VarRegion session accepts targets beyond 256m in startAutoPilotTo and walk-to-sit live tracking.
        FakeSim("VarRegion1024").use { sim1 ->
            FakeSim("VarRegion512").use { sim2 ->
                FakeSim("VarRegion768").use { sim3 ->
                    val (s, sc) = connectSession(sim1, regionSizeX = 1024f, regionSizeY = 1024f)
                    try {
                        val region1 = s.region.value!!
                        assertEquals(1024f, region1.regionSizeX, 0.01f)
                        assertEquals(1024f, region1.regionSizeY, 0.01f)

                        s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                        assertTrue(s.startAutoPilotTo(700f, 800f, 30f, label = "Var Plaza"))
                        val walking = s.autoPilot.value as AutoPilotState.WalkingTo
                        assertEquals(700f, walking.targetX, 0.01f)
                        assertEquals(800f, walking.targetY, 0.01f)
                        s.stopAutoPilot()

                        // Walk-to-sit live target tracking at (710, 820, 30) must not clamp to 256m.
                        val chairId = UUID.randomUUID()
                        s.scene.putForTest(
                            SimObject(
                                localId = 901L,
                                fullId = chairId,
                                parentId = 0L,
                                pcode = PCode.PRIM,
                                position = Vec3(710f, 820f, 30f),
                                rotation = Quat.IDENTITY,
                            ),
                        )
                        assertTrue(s.sitOn(chairId))
                        sim1.inject(
                            Outgoing(
                                Msg.AvatarSitResponse,
                                WireWriter()
                                    .uuid(chairId)
                                    .bool(true)
                                    .vec3(0f, 0f, 0f)
                                    .quat(0f, 0f, 0f)
                                    .vec3(0f, 0f, 0f)
                                    .vec3(0f, 0f, 0f)
                                    .bool(false)
                                    .toByteArray(),
                                reliable = true,
                            ),
                        )
                        val sitWalk = s.autoPilot.awaitStateValue(what = "varregion walk-to-sit") { it as? AutoPilotState.WalkingTo }
                        assertEquals(710f, sitWalk.targetX, 0.01f)
                        assertEquals(820f, sitWalk.targetY, 0.01f)
                        s.stopAutoPilot()

                        // 3. EnableSimulator + CrossedRegion promotes neighbour's RegionSizeX/RegionSizeY.
                        s.onEvent(
                            app.linkpoint.core.net.SimEvent(
                                "EnableSimulator",
                                mapOf(
                                    "SimulatorInfo" to listOf(
                                        mapOf(
                                            "IP" to "127.0.0.1",
                                            "Port" to sim2.socket.localPort,
                                            "CircuitCode" to 99,
                                            "Handle" to 2L,
                                            "RegionSizeX" to 512,
                                            "RegionSizeY" to 512,
                                        ),
                                    ),
                                ),
                            ),
                        )
                        s.onEvent(
                            app.linkpoint.core.net.SimEvent(
                                "CrossedRegion",
                                mapOf(
                                    "RegionData" to listOf(
                                        mapOf(
                                            "SimIP" to "127.0.0.1",
                                            "SimPort" to sim2.socket.localPort,
                                            "SeedCapability" to "",
                                        ),
                                    ),
                                    "Info" to listOf(
                                        mapOf(
                                            "Position" to listOf(10.0, 20.0, 25.0),
                                            "LookAt" to listOf(1.0, 0.0, 0.0),
                                        ),
                                    ),
                                ),
                            ),
                        )
                        val region2 = s.region.awaitStateValue(what = "crossed 512m varregion") {
                            it?.takeIf { r -> r.name == "VarRegion512" }
                        }
                        assertEquals(512f, region2.regionSizeX, 0.01f)
                        assertEquals(512f, region2.regionSizeY, 0.01f)

                        // 4. TeleportFinish carries RegionSizeX/RegionSizeY into the destination region.
                        s.onEvent(
                            app.linkpoint.core.net.SimEvent(
                                "TeleportFinish",
                                mapOf(
                                    "Info" to listOf(
                                        mapOf(
                                            "SimIP" to "127.0.0.1",
                                            "SimPort" to sim3.socket.localPort,
                                            "SeedCapability" to "",
                                            "CircuitCode" to 99,
                                            "RegionSizeX" to 768,
                                            "RegionSizeY" to 768,
                                        ),
                                    ),
                                ),
                            ),
                        )
                        val region3 = s.region.awaitStateValue(what = "teleported 768m varregion") {
                            it?.takeIf { r -> r.name == "VarRegion768" }
                        }
                        assertEquals(768f, region3.regionSizeX, 0.01f)
                        assertEquals(768f, region3.regionSizeY, 0.01f)
                    } finally {
                        if (s.state.value != ConnectionState.DISCONNECTED) {
                            s.logout()
                        }
                        sc.cancel()
                    }
                }
            }
        }
    }

    @Test
    fun standardRegionStillClampsOutOfBoundsAutoPilotTargetsTo256m() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                assertEquals(256f, s.region.value?.regionSizeX ?: 0f, 0.01f)
                assertEquals(256f, s.region.value?.regionSizeY ?: 0f, 0.01f)

                s.setAgentPositionForTest(Vec3(128f, 128f, 25f))
                assertTrue(s.startAutoPilotTo(700f, -20f, 25f, label = "Edge"))
                val walking = s.autoPilot.value as AutoPilotState.WalkingTo
                assertEquals(256f, walking.targetX, 0.01f)
                assertEquals(0f, walking.targetY, 0.01f)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun blockedAltitudeStallAndForcedLandingSuppressFlightReengagementAndCompleteCleanly() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(10_000L)
            val (s, sc) = connectSession(sim, monotonicClock = nowMs::get)
            try {
                // Case 1: Simulator forces landing on a fly-enabled parcel -> stepAutoPilot must not re-enable FLY.
                s.setAgentPositionForTest(Vec3(100f, 128f, 30f))
                assertTrue(s.startAutoPilotTo(130f, 128f, 15f, label = "Under Floor"))
                assertTrue("Initial 3D descent should engage flight", s.isFlying.value)
                nowMs.addAndGet(4_000L)
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse("Forced landing must clear isFlying", s.isFlying.value)

                // Subsequent 100ms ticks must keep AgentControl.FLY cleared and walk horizontally.
                repeat(3) { idx ->
                    nowMs.addAndGet(100L)
                    s.setAgentPositionForTest(Vec3(105f + idx * 5f, 128f, 30f))
                    s.stepAutoPilot()
                    assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                    assertFalse("stepAutoPilot must not re-enable flight after forced landing", s.isFlying.value)
                    assertFalse("AgentControl.FLY must remain cleared", s.flightStateSnapshotForTest().third)
                }

                // Reaching horizontal stop distance completes cleanly despite remaining 15m vertical gap.
                nowMs.addAndGet(100L)
                s.setAgentPositionForTest(Vec3(129.5f, 128f, 30f))
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)

                // Case 2: Blocked altitude with zero vertical progress stalls flight and completes on horizontal arrival.
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startAutoPilotTo(128f, 128f, 50f, label = "Above Ceiling"))
                assertTrue(s.isFlying.value)
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)

                // No vertical progress across vertical stall window -> completes on horizontal arrival.
                nowMs.addAndGet(AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS)
                s.stepAutoPilot()
                assertEquals(
                    "Blocked altitude within horizontal stop distance must complete cleanly",
                    AutoPilotState.Idle,
                    s.autoPilot.value,
                )

                // Case 3: Blocked horizontally (zero overall progress) stops WalkingTo with a clear system notice.
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                assertTrue(s.startAutoPilotTo(160f, 100f, z = null, label = "Blocked Wall"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                nowMs.addAndGet(AUTOPILOT_STALL_TIMEOUT_MS)
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue(
                    "Expected stall notice in chat",
                    s.chat.value.any { it.text.contains("unable to reach Blocked Wall") },
                )

                // Case 4: Following a stationary avatar must NOT abort on wall-clock timeout.
                val friendId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 902L,
                        fullId = friendId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(101f, 100f, 25f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                assertTrue(s.startFollowAvatar(friendId, "Stationary Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                nowMs.addAndGet(AUTOPILOT_STALL_TIMEOUT_MS * 3)
                s.stepAutoPilot()
                assertTrue("Following must not abort due to stall timeout", s.autoPilot.value is AutoPilotState.Following)
                s.stopAutoPilot()

                // Case 5: Manual stopAutoPilot() while airborne preserves hover flight.
                s.setAgentPositionForTest(Vec3(100f, 100f, 30f))
                assertTrue(s.startAutoPilotTo(140f, 100f, 50f, label = "Hover Check"))
                assertTrue(s.isFlying.value)
                s.stopAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue("Manual stopAutoPilot while airborne must preserve hover flight", s.isFlying.value)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingFalseDuringAirborneAutoPilotCancelsAutoPilotAndPendingWalkToSit() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                // Start airborne walk-to-sit toward an elevated chair.
                val chairId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 910L,
                        fullId = chairId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        position = Vec3(150f, 128f, 45f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                val beforeSitCount = sim.received.count { it == Msg.AgentSit }
                assertTrue(s.sitOn(chairId))
                sim.inject(
                    Outgoing(
                        Msg.AvatarSitResponse,
                        WireWriter()
                            .uuid(chairId)
                            .bool(true)
                            .vec3(0f, 0f, 0f)
                            .quat(0f, 0f, 0f)
                            .vec3(0f, 0f, 0f)
                            .vec3(0f, 0f, 0f)
                            .bool(false)
                            .toByteArray(),
                        reliable = true,
                    ),
                )
                val _ = s.autoPilot.awaitStateValue(what = "airborne walk-to-sit active") { it as? AutoPilotState.WalkingTo }
                assertTrue(s.isFlying.value)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.up)

                // Manual landing must cancel AutoPilot, clear directional flags, and keep avatar grounded on subsequent ticks.
                s.setFlying(false)
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.strafe)
                assertEquals(0, s.locomotion.value.up)
                assertFalse("AgentControl.FLY must be cleared", s.flightStateSnapshotForTest().third)

                // Subsequent stepAutoPilot ticks must not resurrect flight or sit confirmation.
                s.setAgentPositionForTest(Vec3(149.5f, 128f, 45f))
                repeat(3) {
                    s.stepAutoPilot()
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                    assertFalse(s.isFlying.value)
                }
                assertEquals("Cancelled walk-to-sit must not send AgentSit", beforeSitCount, sim.received.count { it == Msg.AgentSit })
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun queuedAutoPilotAndFollowCannotReportSuccessAfterGroundSit() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(10_000L)
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L, monotonicClock = nowMs::get)
            try {
                s.setAgentPositionForTest(Vec3(128f, 128f, 25f))
                val targetId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 801L,
                        fullId = targetId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(140f, 128f, 25f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val requests = listOf<() -> Boolean>(
                    { s.startAutoPilotTo(145f, 128f, z = 25f, label = "Plaza") },
                    { s.startFollowAvatar(targetId, "Nearby Friend") },
                )
                for (request in requests) {
                    val result = java.util.concurrent.atomic.AtomicReference<Boolean?>()
                    val worker = synchronized(s.sitStateLock) {
                        val waiting = kotlin.concurrent.thread(isDaemon = true) { result.set(request()) }
                        val deadline = System.nanoTime() + 5_000_000_000L
                        while (waiting.state != Thread.State.BLOCKED && waiting.isAlive && System.nanoTime() < deadline) {
                            Thread.yield()
                        }
                        assertEquals(Thread.State.BLOCKED, waiting.state)
                        assertTrue(s.sitOnGround())
                        assertTrue(s.isSeated.value)
                        waiting
                    }
                    worker.join(5_000L)
                    assertFalse(worker.isAlive)
                    assertEquals(false, result.get())
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                    assertFalse(s.chat.value.any { it.text.contains("Following Nearby Friend") || it.text.contains("Auto-Pilot walking to Plaza") })
                    assertTrue(s.standUp())
                }
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun seatedAutoPilotAndFollowRejectUpFrontWithStandUpNotice() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(10_000L)
            val (s, sc) = connectSession(sim, foregroundIdleUpdateIntervalMs = 30_000L, monotonicClock = nowMs::get)
            try {
                s.setAgentPositionForTest(Vec3(128f, 128f, 25f))
                val targetId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 801L,
                        fullId = targetId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(140f, 128f, 25f),
                        rotation = Quat.IDENTITY,
                    ),
                )

                // Let the initial AgentUpdate complete before establishing the seated fixture.
                val _ = s._agentUpdateCycleProgress.awaitState(what = "initial AgentUpdate cycle") { it.completed > 0L }
                val wakesBeforeSit = s.agentUpdateLoopWakeCount.value
                assertTrue(s.sitOnGround())
                assertTrue(s.isSeated.value)

                // Ground sit deliberately wakes the update loop. Have the simulator confirm
                // sitting, then advance past even the pending transition grace, not just the
                // 600 ms control latch. An expired unconfirmed sit is not a seated fixture.
                val _ = s.agentUpdateLoopWakeCount.awaitState(what = "ground sit AgentUpdate wake") { it > wakesBeforeSit }
                sim.inject(avatarAnimationPacket(sim.agent, AvatarAnimations.SIT_GROUND_IDS.first()))
                val _ = s.scene.awaitSceneValue(what = "simulator ground sit animation") {
                    it.avatarAppearance(sim.agent)?.animations?.takeIf(AvatarAnimations::isGroundSitting)
                }
                nowMs.addAndGet(SIT_TRANSITION_GRACE_MS + 1L)
                val previousWakeGen = s._agentUpdateCycleProgress.value.requestedWakeGen
                s.onBackgroundHeartbeatAndFlush()
                val _ = s._agentUpdateCycleProgress.awaitState(what = "seated idle AgentUpdate cycle") {
                    it.requestedWakeGen > previousWakeGen && it.completedWakeGen == it.requestedWakeGen
                }
                assertTrue("Simulator-confirmed ground sit must survive transition grace", s.isSeated.value)
                assertTrue(s.isGroundSitting.value)
                assertEquals(0L, s.sitOnGroundLatchUntilMs)
                assertEquals(30_000L, s.agentUpdateDelayMs())

                val notices = s.notices.recordIn(sc)
                val wakesBeforeWalk = s.agentUpdateLoopWakeCount.value

                assertFalse(
                    "startAutoPilotTo must return false while seated",
                    s.startAutoPilotTo(145f, 128f, z = 25f, label = "Plaza"),
                )
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                val _ = notices.awaitStateValue(what = "StandUpBeforeMoving notice on seated startAutoPilotTo") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.StandUpBeforeMoving
                    }
                }
                assertFalse(
                    "Seated startAutoPilotTo must not announce walking in chat",
                    s.chat.value.any { it.text.contains("Auto-Pilot walking to Plaza") },
                )
                assertEquals(
                    "Seated startAutoPilotTo must not wake idle agent update loop",
                    wakesBeforeWalk,
                    s.agentUpdateLoopWakeCount.value,
                )

                val wakesBeforeFollow = s.agentUpdateLoopWakeCount.value
                assertFalse(
                    "startFollowAvatar must return false while seated",
                    s.startFollowAvatar(targetId, "Nearby Friend"),
                )
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                val _ = notices.awaitStateValue(what = "second StandUpBeforeMoving notice on seated startFollowAvatar") { list ->
                    val matching = list.filterIsInstance<ViewerNotice.Error>().count {
                        it.typedReason == SessionNoticeReason.StandUpBeforeMoving
                    }
                    if (matching >= 2) matching else null
                }
                assertFalse(
                    "Seated startFollowAvatar must not post Following message",
                    s.chat.value.any { it.text.contains("Following Nearby Friend") },
                )
                assertEquals(
                    "Seated startFollowAvatar must not wake idle agent update loop",
                    wakesBeforeFollow,
                    s.agentUpdateLoopWakeCount.value,
                )

                // Standing up restores normal follow and autopilot starts. Confirm the
                // simulator has cleared its ground-sit animation before starting movement.
                assertTrue(s.standUp())
                sim.inject(avatarAnimationPacket(sim.agent))
                val _ = s.scene.awaitSceneValue(what = "simulator ground sit animation cleared") {
                    it.avatarAppearance(sim.agent)?.animations?.takeIf { animations ->
                        !AvatarAnimations.isGroundSitting(animations)
                    }
                }
                assertFalse(s.isSeated.value)
                assertFalse(s.isGroundSitting.value)
                assertTrue(s.startFollowAvatar(targetId, "Nearby Friend"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertTrue(s.startAutoPilotTo(145f, 128f, z = 25f, label = "Plaza"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun followingRecoversFlightAfterLandingAndLaterTakeoff() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(20_000L)
            val (s, sc) = connectSession(sim, monotonicClock = nowMs::get)
            try {
                val friendId = UUID.randomUUID()
                fun putFriend(pos: Vec3) {
                    s.scene.putForTest(
                        SimObject(
                            localId = 950L,
                            fullId = friendId,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            position = pos,
                            rotation = Quat.IDENTITY,
                        ),
                    )
                }

                // Case 1: Normal arrival landing within AUTOPILOT_ARRIVAL_Z_TOLERANCE does not suppress flight.
                s.setAgentPositionForTest(Vec3(128f, 128f, 45f))
                putFriend(Vec3(130f, 128f, 45f))
                assertTrue(s.startFollowAvatar(friendId, "Flying Friend"))
                s.setFlying(true)
                assertTrue(s.isFlying.value)

                // Friend lands on the ground and follower descends within vertical tolerance.
                putFriend(Vec3(130f, 128f, 25f))
                s.setAgentPositionForTest(Vec3(128f, 128f, 26f))
                nowMs.addAndGet(4_000L)
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse("Simulator landing must ground follower", s.isFlying.value)
                assertNull(
                    "Normal arrival landing within Z tolerance must not latch flight suppression",
                    s.autoPilotFlightSuppression,
                )

                // Friend climbs beyond AUTOPILOT_ARRIVAL_Z_TOLERANCE -> follower takes off automatically.
                putFriend(Vec3(130f, 128f, 40f))
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertTrue("Following must remain active", s.autoPilot.value is AutoPilotState.Following)
                assertTrue("Follower must recover flight when friend climbs", s.isFlying.value)
                assertTrue("AgentControl.FLY must be set on takeoff recovery", s.flightStateSnapshotForTest().third)
                assertEquals(1, s.locomotion.value.up)

                // Case 2: Unexpected forced landing while friend is airborne suppresses until friend shifts after cooldown.
                s.setAgentPositionForTest(Vec3(128f, 128f, 25f))
                nowMs.addAndGet(4_000L)
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse(s.isFlying.value)
                assertEquals(
                    AutoPilotFlightSuppressionReason.SIM_FORCED_LANDING,
                    s.autoPilotFlightSuppression?.reason,
                )

                // While friend remains stationary at the same airborne coordinates, do not re-engage FLY.
                nowMs.addAndGet(AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS)
                s.stepAutoPilot()
                assertFalse("Static airborne friend must stay suppressed after forced landing", s.isFlying.value)
                assertFalse(s.flightStateSnapshotForTest().third)

                // Once friend climbs further after cooldown, suppression clears and flight resumes.
                putFriend(Vec3(130f, 128f, 46f))
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertNull("Target shift after cooldown must clear flight suppression", s.autoPilotFlightSuppression)
                assertTrue("Follower must re-engage flight after target climbs", s.isFlying.value)
                assertTrue(s.flightStateSnapshotForTest().third)
                assertEquals(1, s.locomotion.value.up)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun followingRecoversFlightAfterVerticalStallWhenTargetShiftsAfterCooldown() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(30_000L)
            val (s, sc) = connectSession(sim, monotonicClock = nowMs::get)
            try {
                val friendId = UUID.randomUUID()
                fun putFriend(pos: Vec3) {
                    s.scene.putForTest(
                        SimObject(
                            localId = 951L,
                            fullId = friendId,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            position = pos,
                            rotation = Quat.IDENTITY,
                        ),
                    )
                }

                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                putFriend(Vec3(128f, 128f, 50f))
                assertTrue(s.startFollowAvatar(friendId, "Overhang Friend"))
                assertTrue("Initial follow toward airborne friend should engage flight", s.isFlying.value)

                // Stall vertically for 2500 ms -> flight suppression latches.
                nowMs.addAndGet(AUTOPILOT_VERTICAL_STALL_TIMEOUT_MS)
                s.stepAutoPilot()
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertEquals(
                    AutoPilotFlightSuppressionReason.VERTICAL_STALL,
                    s.autoPilotFlightSuppression?.reason,
                )
                assertFalse("Vertical stall must disengage flight", s.isFlying.value)
                assertFalse(s.flightStateSnapshotForTest().third)

                // Friend shifts to a new 3D position before cooldown elapses -> anti-bounce keeps suppression active.
                putFriend(Vec3(135f, 128f, 52f))
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertFalse("Flight must stay suppressed during anti-bounce cooldown", s.isFlying.value)
                assertEquals(
                    AutoPilotFlightSuppressionReason.VERTICAL_STALL,
                    s.autoPilotFlightSuppression?.reason,
                )

                // Once cooldown elapses, the prior shift from suppressed target clears suppression and resumes flight.
                nowMs.addAndGet(AUTOPILOT_FLIGHT_SUPPRESSION_COOLDOWN_MS)
                s.stepAutoPilot()
                assertNull("Suppression must clear after cooldown when target shifted", s.autoPilotFlightSuppression)
                assertTrue("Follower must resume flight once target shifted into open air", s.isFlying.value)
                assertTrue(s.flightStateSnapshotForTest().third)
                assertEquals(1, s.locomotion.value.up)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun crossingFromNoFlyToFlyAllowedParcelClearsSuppressionAndEngagesFlight() = runBlocking {
        FakeSim().use { sim ->
            val nowMs = java.util.concurrent.atomic.AtomicLong(40_000L)
            val (s, sc, eq) = connectSessionWithEventQueue(sim, monotonicClock = nowMs::get)
            try {
                val friendId = UUID.randomUUID()
                s.scene.putForTest(
                    SimObject(
                        localId = 952L,
                        fullId = friendId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(145f, 128f, 45f),
                        rotation = Quat.IDENTITY,
                    ),
                )

                // Start airborne follow on a fly-allowed parcel.
                s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                assertTrue(s.startFollowAvatar(friendId, "Parcel Border Friend"))
                assertTrue("Initial follow on fly-allowed parcel must fly", s.isFlying.value)

                // Cross into a no-fly parcel and receive simulator forced landing.
                eq.enqueue(parcelPropertiesEvent(localId = 21, name = "No-Fly Zone", parcelFlags = 0L))
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false") { !it }
                nowMs.addAndGet(4_000L)
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse(s.isFlying.value)
                assertEquals(
                    AutoPilotFlightSuppressionReason.SIM_FORCED_LANDING,
                    s.autoPilotFlightSuppression?.reason,
                )

                // Stepping inside the no-fly parcel walks horizontally without re-engaging flight.
                s.setAgentPositionForTest(Vec3(132f, 128f, 30f))
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertFalse("Must stay grounded inside no-fly parcel", s.isFlying.value)
                assertFalse(s.flightStateSnapshotForTest().third)
                assertEquals(1, s.locomotion.value.forward)

                // Cross into a fly-allowed parcel -> clears suppression and engages flight for airborne target.
                eq.enqueue(
                    parcelPropertiesEvent(
                        localId = 22,
                        name = "Fly-Allowed Plaza",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                    ),
                )
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly true") { it }
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertNull("Entering fly-allowed parcel must clear flight suppression", s.autoPilotFlightSuppression)
                assertTrue("Crossing into fly-allowed parcel must re-engage flight", s.isFlying.value)
                assertTrue(s.flightStateSnapshotForTest().third)
                assertEquals(1, s.locomotion.value.up)

                // RLVa @fly=n must still prevent flight recovery across parcel transitions.
                s.setRlvaEnabled(true)
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        WireWriter()
                            .str1("RLVa Collar")
                            .uuid(UUID.randomUUID())
                            .uuid(sim.agent)
                            .u8(2).u8(8).u8(1)
                            .vec3(132f, 128f, 30f)
                            .str2("@fly=n")
                            .toByteArray(),
                        reliable = true,
                    ),
                )
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n restriction") { !s.rlva.canFly() }
                eq.enqueue(parcelPropertiesEvent(localId = 23, name = "No-Fly Again", parcelFlags = 0L))
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false under RLVa") { !it }
                nowMs.addAndGet(4_000L)
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                s.stepAutoPilot()
                eq.enqueue(
                    parcelPropertiesEvent(
                        localId = 24,
                        name = "Fly-Allowed Again",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                    ),
                )
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly true under RLVa") { it }
                nowMs.addAndGet(100L)
                s.stepAutoPilot()
                assertFalse("RLVa @fly=n must block flight even after parcel flight is restored", s.isFlying.value)
                assertFalse(s.flightStateSnapshotForTest().third)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    private fun extractControlFlags(agentUpdateBody: ByteArray): Long = ByteBuffer.wrap(agentUpdateBody)
        .order(ByteOrder.LITTLE_ENDIAN)
        .getInt(109)
        .toLong() and 0xFFFFFFFFL

    @Test
    fun primaryFireDuringActiveAutoPilotPreservesFlightLocomotionAndReleasePulse() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                assertTrue(s.startAutoPilotTo(140f, 100f, z = 40f, label = "Sky Platform"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.isFlying.value)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.up)
                val autoPilotYaw = s.bodyYawRadians

                // Press primary fire without directional input during active Auto-Pilot.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    yaw = -2.1f,
                    fly = false,
                    fast = false,
                    turn = 0,
                    mouselook = false,
                    fromAutoPilot = false,
                    primaryFire = true,
                )
                assertTrue("Holding primary fire must keep Auto-Pilot active", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Holding primary fire must preserve Auto-Pilot flight", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.up)
                assertEquals(autoPilotYaw, s.bodyYawRadians, 1e-4f)
                assertTrue(s.primaryFireState.isHeld)

                val downFlags = sim.awaitState(what = "LBUTTON_DOWN with Auto-Pilot flight") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { flags ->
                        (flags and AgentControl.LBUTTON_DOWN) != 0L
                    }
                }
                assertTrue((downFlags and AgentControl.FLY) != 0L)
                assertTrue((downFlags and AgentControl.AT_POS) != 0L)
                assertEquals(0L, downFlags and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP))

                // Stepping Auto-Pilot while primary fire is held must not clear fire or emit LBUTTON_UP.
                sim.agentUpdates.clear()
                repeat(3) { stepIdx ->
                    s.setAgentPositionForTest(Vec3(102f + stepIdx * 2f, 100f, 27f + stepIdx))
                    s.stepAutoPilot()
                }
                val afterTicks = sim.awaitState(what = "Auto-Pilot tick AgentUpdates while firing") { f ->
                    f.agentUpdates.takeIf { it.size >= 3 }?.map(::extractControlFlags)
                }
                assertTrue("Auto-Pilot ticks must preserve primaryFireHeld", s.primaryFireState.isHeld)
                assertTrue(afterTicks.all { (it and AgentControl.LBUTTON_DOWN) != 0L })
                assertTrue(
                    "Auto-Pilot ticks must not emit premature LBUTTON_UP while fire is held",
                    afterTicks.none { (it and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L },
                )

                // Releasing primary fire with zero directional input must emit one LBUTTON_UP without cancelling Auto-Pilot.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    yaw = -2.1f,
                    fly = false,
                    fast = false,
                    turn = 0,
                    mouselook = false,
                    fromAutoPilot = false,
                    primaryFire = false,
                )
                assertFalse(s.primaryFireState.isHeld)
                assertTrue("Releasing primary fire must not cancel Auto-Pilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("Releasing primary fire must preserve Auto-Pilot flight", s.isFlying.value)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(autoPilotYaw, s.bodyYawRadians, 1e-4f)

                val upFlags = sim.awaitState(what = "LBUTTON_UP on fire release during Auto-Pilot") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { flags ->
                        (flags and AgentControl.LBUTTON_UP) != 0L
                    }
                }
                assertEquals(0L, upFlags and AgentControl.LBUTTON_DOWN)
                assertTrue((upFlags and AgentControl.FLY) != 0L)
                assertTrue((upFlags and AgentControl.AT_POS) != 0L)

                // Subsequent Auto-Pilot tick must not re-emit LBUTTON_UP.
                sim.agentUpdates.clear()
                s.stepAutoPilot()
                val postRelease = sim.awaitState(what = "Post-release Auto-Pilot AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::extractControlFlags)
                }
                assertEquals(0L, postRelease and (AgentControl.LBUTTON_UP or AgentControl.LBUTTON_DOWN))
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun primaryFireMouselookDuringFollowingPreservesFollowAndEmitsMatchingPulse() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                val targetId = UUID.randomUUID()
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                s.scene.putForTest(
                    SimObject(
                        localId = 4242L,
                        fullId = targetId,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(120f, 100f, 25f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                assertTrue(s.startFollowAvatar(targetId, "Follow Target"))
                assertTrue(s.autoPilot.value is AutoPilotState.Following)

                // Hold mouselook primary fire while Follow is active.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    fly = false,
                    mouselook = true,
                    fromAutoPilot = false,
                    primaryFire = true,
                )
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertTrue(s.primaryFireState.isHeld)
                val mlDown = sim.awaitState(what = "ML_LBUTTON_DOWN during Following") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.ML_LBUTTON_DOWN) != 0L }
                }
                assertEquals(0L, mlDown and AgentControl.ML_LBUTTON_UP)

                // Move within follow stop distance so stepAutoPilotAdmission takes the paused-follow setMovement(..., fromAutoPilot = true) branch.
                s.setAgentPositionForTest(Vec3(119f, 100f, 25f))
                sim.agentUpdates.clear()
                s.stepAutoPilot()
                val pausedFollowFlags = sim.awaitState(what = "Paused follow AgentUpdate while firing") { f ->
                    f.agentUpdates.lastOrNull()?.let(::extractControlFlags)
                }
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                assertTrue(s.primaryFireState.isHeld)
                assertTrue((pausedFollowFlags and AgentControl.ML_LBUTTON_DOWN) != 0L)
                assertEquals(0L, pausedFollowFlags and (AgentControl.ML_LBUTTON_UP or AgentControl.LBUTTON_UP))

                // Release primary fire -> emits ML_LBUTTON_UP and keeps Following active.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    fly = false,
                    mouselook = true,
                    fromAutoPilot = false,
                    primaryFire = false,
                )
                assertFalse(s.primaryFireState.isHeld)
                assertTrue(s.autoPilot.value is AutoPilotState.Following)
                val mlUp = sim.awaitState(what = "ML_LBUTTON_UP on release during Following") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.ML_LBUTTON_UP) != 0L }
                }
                assertEquals(0L, mlUp and AgentControl.ML_LBUTTON_DOWN)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun concurrentPrimaryFireReleaseAndEffectiveControlFlagsNeverDropUpPulses() = runBlocking {
        // 1. High-contention CAS stress test on PrimaryFireControlState directly.
        val fireState = PrimaryFireControlState()
        val iterations = 2_000
        val consumedUpCount = AtomicInteger(0)
        val producerDone = CountDownLatch(1)
        val startGate = CountDownLatch(1)

        val consumer = Thread {
            assertTrue(startGate.await(5, TimeUnit.SECONDS))
            while (producerDone.count > 0L) {
                val flags = fireState.consumeEffectiveFlags()
                if ((flags and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L) {
                    consumedUpCount.incrementAndGet()
                }
            }
            // Final drain after producer completes.
            val tail = fireState.consumeEffectiveFlags()
            if ((tail and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L) {
                consumedUpCount.incrementAndGet()
            }
        }
        consumer.start()
        startGate.countDown()

        repeat(iterations) { idx ->
            val mouselook = (idx and 1) == 1
            // Wait until any previous release pulse has been consumed before pressing again,
            // since a new press intentionally supersedes an unconsumed up-pulse.
            while (true) {
                if (fireState.update(pressed = true, mouselook = mouselook)) break
            }
            if ((idx and 3) == 0) {
                fireState.release(emitUpPulse = true)
            } else {
                val _ = fireState.update(pressed = false, mouselook = mouselook)
            }
            // Ensure this pulse is observed before the next press overwrites it.
            while (consumedUpCount.get() <= idx) {
                Thread.yield()
            }
        }
        producerDone.countDown()
        consumer.join(5_000L)
        assertFalse("Consumer thread must finish cleanly", consumer.isAlive)
        assertEquals("Every release pulse must be delivered exactly once", iterations, consumedUpCount.get())

        // 2. Concurrent ViewerSession setMovement/haltMovement vs effectiveControlFlags().
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                sim.agentUpdates.clear()
                val sessionIterations = 40
                val readerConsumedUp = AtomicInteger(0)
                val sessionDone = CountDownLatch(1)
                val sessionStart = CountDownLatch(1)

                val reader = Thread {
                    assertTrue(sessionStart.await(5, TimeUnit.SECONDS))
                    while (sessionDone.count > 0L) {
                        val flags = s.effectiveControlFlags()
                        if ((flags and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L) {
                            readerConsumedUp.incrementAndGet()
                        }
                    }
                    val tail = s.effectiveControlFlags()
                    if ((tail and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L) {
                        readerConsumedUp.incrementAndGet()
                    }
                }
                reader.start()
                sessionStart.countDown()

                fun totalObservedUpPulses(): Int {
                    val simUp = sim.agentUpdates.toList().count { pkt ->
                        (extractControlFlags(pkt) and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP)) != 0L
                    }
                    return readerConsumedUp.get() + simUp
                }

                repeat(sessionIterations) { idx ->
                    val mouselook = (idx and 1) == 1
                    s.setMovement(forward = 0, strafe = 0, mouselook = mouselook, primaryFire = true)
                    if ((idx and 1) == 0) {
                        s.haltMovement()
                    } else {
                        s.setMovement(forward = 0, strafe = 0, mouselook = mouselook, primaryFire = false)
                    }
                    // Wait until this release pulse is observed by either the concurrent reader or FakeSim.
                    val deadlineMs = System.currentTimeMillis() + 5_000L
                    while (totalObservedUpPulses() <= idx && System.currentTimeMillis() < deadlineMs) {
                        Thread.yield()
                    }
                }
                sessionDone.countDown()
                reader.join(5_000L)
                assertFalse("Session reader thread must finish cleanly", reader.isAlive)
                assertEquals(
                    "Every setMovement/haltMovement release pulse must be delivered without drops",
                    sessionIterations,
                    totalObservedUpPulses(),
                )
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun mouselookAndLookAtSurviveAutoPilotStepsStopAndExplicitToggle() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                val sessionId = UUID.randomUUID()
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                s.updateCameraPose(eye = Vec3(100f, 100f, 26f), center = Vec3(110f, 100f, 26f))

                s.setMouselook(true)
                assertTrue(s.isMouselookActive)
                sim.agentUpdates.clear()

                assertTrue(s.startAutoPilotTo(140f, 100f, label = "North Plaza"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                val walkingFlags = sim.awaitState(what = "AutoPilot step preserving MOUSELOOK") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { flags ->
                        (flags and AgentControl.AT_POS) != 0L && (flags and AgentControl.MOUSELOOK) != 0L
                    }
                }
                assertTrue((walkingFlags and AgentControl.MOUSELOOK) != 0L)
                assertTrue(s.isMouselookActive)
                val lookAtDuringAp = s.buildOutgoingLookAtPacket(sim.agent, sessionId)!!
                val decodedDuringAp = Messages.parse(lookAtDuringAp.id, lookAtDuringAp.body) as Incoming.ViewerEffect
                assertEquals(LookAtTargetType.MOUSELOOK, decodedDuringAp.effects.single().lookAt!!.lookAtType)

                // Explicit setMouselook(false) during AutoPilot must clear MOUSELOOK without cancelling AutoPilot.
                sim.agentUpdates.clear()
                s.setMouselook(false)
                assertTrue("setMouselook(false) must not cancel AutoPilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertFalse(s.isMouselookActive)
                val clearedFlags = sim.awaitState(what = "setMouselook(false) during AutoPilot") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { flags ->
                        (flags and AgentControl.AT_POS) != 0L && (flags and AgentControl.MOUSELOOK) == 0L
                    }
                }
                assertEquals(0L, clearedFlags and AgentControl.MOUSELOOK)

                // Re-enable mouselook during AutoPilot, step again, then stopAutoPilot -> MOUSELOOK stays set.
                sim.agentUpdates.clear()
                s.setMouselook(true)
                assertTrue("setMouselook(true) must not cancel AutoPilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                s.setAgentPositionForTest(Vec3(110f, 100f, 25f))
                s.stepAutoPilot()
                assertTrue(s.isMouselookActive)

                sim.agentUpdates.clear()
                s.stopAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue("stopAutoPilot must preserve MOUSELOOK", s.isMouselookActive)
                val stoppedFlags = sim.awaitState(what = "stopAutoPilot AgentUpdate preserving MOUSELOOK") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { flags ->
                        (flags and AgentControl.AT_POS) == 0L && (flags and AgentControl.MOUSELOOK) != 0L
                    }
                }
                assertTrue((stoppedFlags and AgentControl.MOUSELOOK) != 0L)
                val lookAtAfterStop = s.buildOutgoingLookAtPacket(sim.agent, sessionId)!!
                val decodedAfterStop = Messages.parse(lookAtAfterStop.id, lookAtAfterStop.body) as Incoming.ViewerEffect
                assertEquals(LookAtTargetType.MOUSELOOK, decodedAfterStop.effects.single().lookAt!!.lookAtType)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }

    @Test
    fun primaryFireControlStateTransitionsModeAndHandlesRapidTogglesWithoutSameButtonDownAndUp() {
        val fireState = PrimaryFireControlState()

        // syncMouselook is a no-op when idle.
        assertFalse(fireState.syncMouselook(true))
        assertEquals(0L, fireState.consumeEffectiveFlags())

        // Initial press in third-person.
        assertTrue(fireState.update(pressed = true, mouselook = false))
        assertEquals(AgentControl.LBUTTON_DOWN, fireState.consumeEffectiveFlags())

        // Mode switch to mouselook queues LBUTTON_UP; repeated same-mode update keeps it intact.
        assertTrue(fireState.update(pressed = true, mouselook = true))
        assertFalse(fireState.update(pressed = true, mouselook = true))
        assertEquals(
            AgentControl.ML_LBUTTON_DOWN or AgentControl.LBUTTON_UP,
            fireState.consumeEffectiveFlags(),
        )
        assertEquals(AgentControl.ML_LBUTTON_DOWN, fireState.consumeEffectiveFlags())

        // Rapid back-and-forth before consumeEffectiveFlags must clear the active mode's own up bit.
        assertTrue(fireState.update(pressed = true, mouselook = false))
        assertTrue(fireState.update(pressed = true, mouselook = true))
        assertEquals(
            AgentControl.ML_LBUTTON_DOWN or AgentControl.LBUTTON_UP,
            fireState.consumeEffectiveFlags(),
        )

        // syncMouselook returns false when mode is unchanged, and transitions atomically when changed.
        assertFalse(fireState.syncMouselook(true))
        assertTrue(fireState.syncMouselook(false))
        assertEquals(
            AgentControl.LBUTTON_DOWN or AgentControl.ML_LBUTTON_UP,
            fireState.consumeEffectiveFlags(),
        )

        // Release emits LBUTTON_UP and returns syncMouselook to idle no-op.
        assertTrue(fireState.update(pressed = false, mouselook = false))
        assertEquals(AgentControl.LBUTTON_UP, fireState.consumeEffectiveFlags())
        assertEquals(0L, fireState.consumeEffectiveFlags())
        assertFalse(fireState.syncMouselook(true))
    }

    @Test
    fun primaryFireMouselookToggleDuringAutoPilotSyncsFlagsAndPreservesAutoPilot() = runBlocking {
        FakeSim().use { sim ->
            val (s, sc) = connectSession(sim)
            try {
                s.setAgentPositionForTest(Vec3(100f, 100f, 25f))
                assertTrue(s.startAutoPilotTo(140f, 100f, label = "Target"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)

                // Hold primary fire in third-person during Auto-Pilot.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    fly = false,
                    mouselook = false,
                    fromAutoPilot = false,
                    primaryFire = true,
                )
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.primaryFireState.isHeld)
                assertFalse(s.isMouselookActive)
                val normalDown = sim.awaitState(what = "LBUTTON_DOWN during Auto-Pilot") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.LBUTTON_DOWN) != 0L }
                }
                assertTrue((normalDown and AgentControl.AT_POS) != 0L)
                assertEquals(0L, normalDown and (AgentControl.MOUSELOOK or AgentControl.ML_LBUTTON_DOWN or AgentControl.LBUTTON_UP))

                // Toggle to Mouselook via Auto-Pilot fire-only setMovement branch.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    fly = false,
                    mouselook = true,
                    fromAutoPilot = false,
                    primaryFire = true,
                )
                assertTrue("Mouselook fire-only toggle must not cancel Auto-Pilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.primaryFireState.isHeld)
                assertTrue(s.isMouselookActive)
                val switchedToMl = sim.awaitState(what = "ML_LBUTTON_DOWN + LBUTTON_UP during Auto-Pilot") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.ML_LBUTTON_DOWN) != 0L }
                }
                assertTrue((switchedToMl and AgentControl.AT_POS) != 0L)
                assertTrue((switchedToMl and AgentControl.MOUSELOOK) != 0L)
                assertTrue((switchedToMl and AgentControl.LBUTTON_UP) != 0L)
                assertEquals(0L, switchedToMl and (AgentControl.LBUTTON_DOWN or AgentControl.ML_LBUTTON_UP))

                // Auto-Pilot tick preserves AT_POS, MOUSELOOK, and ML_LBUTTON_DOWN without repeating LBUTTON_UP.
                sim.agentUpdates.clear()
                s.setAgentPositionForTest(Vec3(110f, 100f, 25f))
                s.stepAutoPilot()
                val apTickFlags = sim.awaitState(what = "Auto-Pilot tick after mouselook switch") { f ->
                    f.agentUpdates.lastOrNull()?.let(::extractControlFlags)
                }
                assertTrue((apTickFlags and AgentControl.AT_POS) != 0L)
                assertTrue((apTickFlags and AgentControl.MOUSELOOK) != 0L)
                assertTrue((apTickFlags and AgentControl.ML_LBUTTON_DOWN) != 0L)
                assertEquals(0L, apTickFlags and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP))

                // Toggle back to third-person via direct setMouselook(false) while still holding fire.
                sim.agentUpdates.clear()
                s.setMouselook(false)
                assertTrue("setMouselook(false) while firing must not cancel Auto-Pilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.primaryFireState.isHeld)
                assertFalse(s.isMouselookActive)
                val switchedToNormal = sim.awaitState(what = "LBUTTON_DOWN + ML_LBUTTON_UP via setMouselook(false)") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.LBUTTON_DOWN) != 0L }
                }
                assertTrue((switchedToNormal and AgentControl.AT_POS) != 0L)
                assertEquals(0L, switchedToNormal and AgentControl.MOUSELOOK)
                assertTrue((switchedToNormal and AgentControl.ML_LBUTTON_UP) != 0L)
                assertEquals(0L, switchedToNormal and (AgentControl.ML_LBUTTON_DOWN or AgentControl.LBUTTON_UP))

                // Release primary fire -> emits LBUTTON_UP while preserving Auto-Pilot.
                sim.agentUpdates.clear()
                s.setMovement(
                    forward = 0,
                    strafe = 0,
                    up = 0,
                    fly = false,
                    mouselook = false,
                    fromAutoPilot = false,
                    primaryFire = false,
                )
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertFalse(s.primaryFireState.isHeld)
                val released = sim.awaitState(what = "LBUTTON_UP on release during Auto-Pilot") { f ->
                    f.agentUpdates.map(::extractControlFlags).firstOrNull { (it and AgentControl.LBUTTON_UP) != 0L }
                }
                assertTrue((released and AgentControl.AT_POS) != 0L)
                assertEquals(0L, released and (AgentControl.LBUTTON_DOWN or AgentControl.ML_LBUTTON_DOWN or AgentControl.ML_LBUTTON_UP))
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) {
                    s.logout()
                }
                sc.cancel()
            }
        }
    }
}
