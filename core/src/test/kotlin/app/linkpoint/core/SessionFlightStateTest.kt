package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoSlot
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Verifies session-owned flight state (`ViewerSession.isFlying`), movement halting that preserves
 * `AgentControl.FLY`, simulator `AvatarAnimation` reconciliation with transition grace window,
 * sit / teleport / teardown clearing, `ParcelFlags.ALLOW_FLY` advisory, and AutoPilot propagation.
 */
class SessionFlightStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = liveIoTestScope()

    private fun login(port: Int, agent: UUID, seed: String = "") = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 77,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Flight",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun controlFlagsOf(agentUpdateBody: ByteArray): Long = ByteBuffer.wrap(agentUpdateBody).order(ByteOrder.LITTLE_ENDIAN).getInt(109).toLong() and 0xFFFFFFFFL

    private fun alwaysRunFlags(sim: FakeSim): List<Boolean> = sim.packets
        .filter { it.first == Msg.SetAlwaysRun }
        .map { (_, body) ->
            val r = WireReader(body)
            r.uuid() // agentId
            r.uuid() // sessionId
            r.bool()
        }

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
    fun avatarAnimationsInferFlightStateDistinguishesFlyGroundedAndCustomUuids() {
        val hover = UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d")
        val fly = UUID.fromString("aec4610c-757f-bc4e-c092-c6e9caf18daf")
        val stand = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
        val walk = UUID.fromString("6ed24bd8-91aa-4b12-ccc7-c97c857ab4e0")
        val run = UUID.fromString("05ddbff8-aaa9-92a1-2b74-8fe77a29b445")
        val sit = UUID.fromString("1a5fe8ac-a804-8a5d-7cbd-56bd83184568")
        val customGesture = UUID.randomUUID()

        assertEquals(true, AvatarAnimations.inferFlightState(listOf(hover)))
        assertEquals(true, AvatarAnimations.inferFlightState(listOf(fly, customGesture)))
        assertEquals(false, AvatarAnimations.inferFlightState(listOf(stand)))
        assertEquals(false, AvatarAnimations.inferFlightState(listOf(walk)))
        assertEquals(false, AvatarAnimations.inferFlightState(listOf(run)))
        assertEquals(false, AvatarAnimations.inferFlightState(listOf(sit)))
        assertNull(AvatarAnimations.inferFlightState(emptyList()))
        assertNull(AvatarAnimations.inferFlightState(listOf(customGesture)))
    }

    @Test
    fun haltMovementZeroesDirectionalAxesWhilePreservingActiveFlight() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)

                s.setMovement(forward = 1, strafe = 1, up = 1, fly = true, fast = true)
                val _ = sim.awaitState(what = "FLY and AT_POS AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.takeIf {
                        val flags = controlFlagsOf(it)
                        (flags and AgentControl.FLY) != 0L && (flags and AgentControl.AT_POS) != 0L
                    }
                }

                // Simulates tab switch / app pause / dispose: directional inputs stop, flight stays active.
                s.haltMovement()
                assertTrue("isFlying must stay true after haltMovement", s.isFlying.value)
                assertTrue("locomotion.isFlying must stay true after haltMovement", s.locomotion.value.isFlying)
                assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.strafe)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(0, s.locomotion.value.turn)

                val haltedFlags = sim.awaitState(what = "halted AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.AT_POS) == 0L &&
                            (flags and AgentControl.LEFT_POS) == 0L &&
                            (flags and AgentControl.UP_POS) == 0L
                    }
                }
                assertTrue("AgentControl.FLY must remain set after haltMovement", (haltedFlags and AgentControl.FLY) != 0L)
                assertEquals(AgentControl.FLY, haltedFlags)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun haltMovementResetsTransientSprintWithoutAlteringPersistentAlwaysRun() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                assertFalse(s.alwaysRun.value)

                // Transient sprint sends SetAlwaysRun(true); haltMovement resets it to false.
                s.setMovement(forward = 1, strafe = 0, fast = true)
                val _ = sim.awaitState(what = "SetAlwaysRun(true)") { f -> alwaysRunFlags(f).takeIf { it == listOf(true) } }
                assertFalse(s.alwaysRun.value)
                assertTrue(s.locomotion.value.isRunning)

                s.haltMovement()
                val _ = sim.awaitState(what = "SetAlwaysRun(true, false)") { f -> alwaysRunFlags(f).takeIf { it == listOf(true, false) } }
                assertFalse("haltMovement must not enable persistent alwaysRun", s.alwaysRun.value)
                assertFalse(s.locomotion.value.isRunning)

                // Persistent alwaysRun remains true across haltMovement without emitting SetAlwaysRun(false).
                s.setAlwaysRun(true)
                val _ = sim.awaitState(what = "SetAlwaysRun(true, false, true)") { f -> alwaysRunFlags(f).takeIf { it == listOf(true, false, true) } }
                s.setMovement(forward = 1, strafe = 0, fast = true)
                s.haltMovement()
                delay(80)
                assertTrue("haltMovement must preserve persistent alwaysRun", s.alwaysRun.value)
                assertEquals(listOf(true, false, true), alwaysRunFlags(sim))
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun haltMovementEmitsPrimaryFireReleaseFlagsAndClearsPendingFlagsWhenDisconnected() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // 1. Third-person primary fire held -> haltMovement emits LBUTTON_UP once.
                s.setMovement(forward = 1, strafe = 0, mouselook = false, primaryFire = true)
                val _ = sim.awaitState(what = "LBUTTON_DOWN AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.LBUTTON_DOWN) != 0L
                    }
                }
                sim.agentUpdates.clear()
                s.haltMovement()
                val thirdPersonUp = sim.awaitState(what = "LBUTTON_UP AgentUpdate") { f ->
                    f.agentUpdates.map(::controlFlagsOf).firstOrNull { flags ->
                        (flags and AgentControl.LBUTTON_UP) != 0L
                    }
                }
                assertEquals(0L, thirdPersonUp and AgentControl.LBUTTON_DOWN)
                assertEquals(0L, thirdPersonUp and AgentControl.AT_POS)

                // Subsequent haltMovement must not re-emit LBUTTON_UP.
                sim.agentUpdates.clear()
                s.haltMovement()
                val afterClear = sim.awaitState(what = "AgentUpdate after clear") { f -> f.agentUpdates.lastOrNull()?.let(::controlFlagsOf) }
                assertEquals(0L, afterClear and AgentControl.LBUTTON_UP)

                // 2. Mouselook primary fire while flying -> haltMovement preserves FLY and MOUSELOOK and emits ML_LBUTTON_UP.
                s.setFlying(true)
                s.setMovement(forward = 1, strafe = 0, fly = true, mouselook = true, primaryFire = true)
                val _ = sim.awaitState(what = "ML_LBUTTON_DOWN and FLY AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.ML_LBUTTON_DOWN) != 0L && (flags and AgentControl.FLY) != 0L
                    }
                }
                sim.agentUpdates.clear()
                s.haltMovement()
                val mouselookUp = sim.awaitState(what = "ML_LBUTTON_UP AgentUpdate") { f ->
                    f.agentUpdates.map(::controlFlagsOf).firstOrNull { flags ->
                        (flags and AgentControl.ML_LBUTTON_UP) != 0L
                    }
                }
                assertEquals(AgentControl.FLY or AgentControl.MOUSELOOK or AgentControl.ML_LBUTTON_UP, mouselookUp)
                assertTrue(s.isFlying.value)

                // 3. Disconnected haltMovement clears pendingFireUpFlags and transientRunActive so nothing leaks on reconnect.
                s.logout()
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                s.setMovement(forward = 1, strafe = 0, fast = true, mouselook = true, primaryFire = true)
                s.haltMovement()

                sim.agentUpdates.clear()
                sim.packets.clear()
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setMovement(forward = 0, strafe = 0)
                val reconnectedFlags = sim.awaitState(what = "reconnected AgentUpdate") { f -> f.agentUpdates.lastOrNull()?.let(::controlFlagsOf) }
                assertEquals(0L, reconnectedFlags and (AgentControl.LBUTTON_UP or AgentControl.ML_LBUTTON_UP))
                delay(80)
                assertEquals(emptyList<Boolean>(), alwaysRunFlags(sim))
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun sitOnFollowOwnAvatarSeatingTeleportAndTeardownClearFlightAndResetDefaults() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(10_000L)
            val s = createTestViewerSession(noHttp, sc, clock = { nowMs.get() }, monotonicClock = { nowMs.get() })
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // 1. sitOn clears flight upon AvatarSitResponse approval and transitions to seated when parented.
                val seatId = UUID.randomUUID()
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                assertTrue(s.sitOn(seatId))
                val sitResp = WireWriter()
                    .uuid(seatId)
                    .bool(false)
                    .vec3(0f, 0f, 0.5f)
                    .quat(0f, 0f, 0f)
                    .vec3(0f, 0f, 0f)
                    .vec3(0f, 0f, 0f)
                    .bool(false)
                sim.inject(Outgoing(Msg.AvatarSitResponse, sitResp.toByteArray(), reliable = true))
                val _ = s.isFlying.awaitState(what = "isFlying false after AvatarSitResponse") { !it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying false") { !it.isFlying }
                assertFalse("sitOn approval must clear isFlying", s.isFlying.value)
                assertFalse("sitOn approval must clear locomotion.isFlying", s.locomotion.value.isFlying)
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated true") { it }
                val _ = s.locomotion.awaitState(what = "locomotion.isSeated true") { it.isSeated }
                assertTrue(s.isSeated.value)
                assertEquals(AoSlot.SIT, s.locomotion.value.detectSlot())

                // Stand up and unparent so we can test simulator-reported seating in followOwnAvatar.
                s.standUp()
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                nowMs.addAndGet(4_000L)
                s.setFlying(true)
                assertTrue(s.isFlying.value)

                // 2. Simulator-reported seating (avatar parented in SceneStore) clears flight in followOwnAvatar.
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated true from SceneStore") { it }
                val _ = s.isFlying.awaitState(what = "isFlying false from SceneStore") { !it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying false from SceneStore") { !it.isFlying }
                assertFalse("followOwnAvatar seating must clear isFlying", s.isFlying.value)
                assertFalse("followOwnAvatar seating must clear locomotion.isFlying", s.locomotion.value.isFlying)

                // Unparent avatar for teleport test.
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated false") { !it }

                // 3. TeleportLocal arrival clears flight.
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                val tpLocal = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(140f, 140f, 22f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal.toByteArray(), reliable = true))
                val _ = s.isFlying.awaitState(what = "isFlying false after TeleportLocal") { !it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying false after TeleportLocal") { !it.isFlying }
                assertFalse("TeleportLocal must clear isFlying", s.isFlying.value)
                assertFalse("TeleportLocal must clear locomotion.isFlying", s.locomotion.value.isFlying)

                // 4. teardown() resets isFlying, locomotion, alwaysRun, and parcelAllowsFly.
                s.setFlying(true)
                s.setAlwaysRun(true)
                s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertTrue(s.alwaysRun.value)
                assertTrue(s.locomotion.value.isFlying)
                assertTrue(s.locomotion.value.isRunning)

                s.logout()
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                assertFalse("teardown must reset isFlying", s.isFlying.value)
                assertFalse("teardown must reset alwaysRun", s.alwaysRun.value)
                assertEquals(AoLocomotionState(), s.locomotion.value)
                assertTrue("teardown must reset parcelAllowsFly", s.parcelAllowsFly.value)
            } finally {
                if (s.state.value != ConnectionState.DISCONNECTED) s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun ownAvatarAnimationReconcilesGroundedStateAfterGraceWindow() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(20_000L)
            val s = createTestViewerSession(noHttp, sc, clock = { nowMs.get() }, monotonicClock = { nowMs.get() })
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            val hoverUuid = UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d")
            val otherAvatar = UUID.randomUUID()
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setFlying(true)
                assertTrue(s.isFlying.value)

                // Inside the 3s transition grace window, an in-flight STAND packet must NOT flip flight off.
                nowMs.addAndGet(500L)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                delay(150)
                assertTrue("Stale grounded animation during grace window must not clear isFlying", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)

                // Once the grace window expires, cached own-avatar grounded animation reconciles on followOwnAvatar tick.
                nowMs.addAndGet(4_000L)
                val _ = s.isFlying.awaitState(what = "isFlying false after grace expiry") { !it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying false") { !it.isFlying }
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // Next AgentUpdate must not send AgentControl.FLY anymore.
                val _ = sim.awaitState(what = "AgentUpdate without FLY") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) == 0L }
                }

                // Simulator-initiated hover animation reconciles flight back on.
                sim.inject(avatarAnimationPacket(sim.agent, hoverUuid))
                val _ = s.isFlying.awaitState(what = "isFlying true after hover animation") { it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying true") { it.isFlying }
                assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())

                // Another avatar's grounded animation must never affect our flight state.
                sim.inject(avatarAnimationPacket(otherAvatar, standUuid))
                delay(150)
                assertTrue("Other avatar animation must not affect own isFlying", s.isFlying.value)

                // Own-avatar grounded animation after grace clears flight immediately.
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.isFlying.awaitState(what = "isFlying false after stand animation") { !it }
                assertFalse(s.locomotion.value.isFlying)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun parcelPropertiesUpdatesAdvisoryWithoutForceLandingAndAutoPilotSyncsIsFlying() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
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
            val s = createTestViewerSession(http, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                assertTrue(s.parcelAllowsFly.value)

                // Start flying, then receive ParcelProperties with ALLOW_FLY unset (0L).
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                eq.enqueue(
                    mapOf(
                        "message" to "ParcelProperties",
                        "body" to mapOf(
                            "ParcelData" to listOf(
                                mapOf(
                                    "LocalID" to 5,
                                    "Name" to "No-Fly Sandbox",
                                    "ParcelFlags" to 0L,
                                ),
                            ),
                        ),
                    ),
                )
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false") { !it }
                assertFalse("parcelAllowsFly should reflect ALLOW_FLY=0", s.parcelAllowsFly.value)
                assertTrue("ParcelFlags.ALLOW_FLY alone must not force-land an active flyer", s.isFlying.value)

                // Receiving a parcel with ALLOW_FLY set restores the advisory.
                eq.enqueue(
                    mapOf(
                        "message" to "ParcelProperties",
                        "body" to mapOf(
                            "ParcelData" to listOf(
                                mapOf(
                                    "LocalID" to 6,
                                    "Name" to "Fly Plaza",
                                    "ParcelFlags" to ParcelFlags.ALLOW_FLY,
                                ),
                            ),
                        ),
                    ),
                )
                val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly true") { it }

                // AutoPilot flying to a high altitude updates ViewerSession.isFlying = true, and stopping preserves hover.
                s.setFlying(false)
                assertFalse(s.isFlying.value)
                s.startAutoPilotTo(x = 140f, y = 140f, z = 120f, label = "Sky Platform")
                val _ = s.isFlying.awaitState(what = "isFlying true from AutoPilot") { it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying true from AutoPilot") { it.isFlying }
                assertTrue(s.isFlying.value)

                s.stopAutoPilot("Test stop")
                assertTrue("Stopping airborne AutoPilot must preserve hover flight", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
            } finally {
                eq.close()
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun stopAutoPilotWhileFlyingPreservesHoverAndTwoDAutoPilotPreservesFlight() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setAgentPositionForTest(Vec3(100f, 100f, 60f))
                s.setFlying(true)
                assertTrue(s.isFlying.value)

                // 2D AutoPilot (targetZ == null) while already flying must not drop flight.
                assertTrue(s.startAutoPilotTo(x = 140f, y = 100f, z = null, label = "2D Aerial Waypoint"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("2D AutoPilot must keep active flight", s.isFlying.value)
                assertTrue("2D AutoPilot locomotion must stay flying", s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.up)

                val _ = sim.awaitState(what = "FLY and AT_POS AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L && (flags and AgentControl.AT_POS) != 0L
                    }
                }

                // Stopping AutoPilot while airborne must zero directional movement while preserving FLY.
                s.stopAutoPilot("Hover stop")
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue("stopAutoPilot must keep isFlying true while airborne", s.isFlying.value)
                assertTrue("stopAutoPilot must keep locomotion.isFlying true", s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.strafe)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(0, s.locomotion.value.turn)
                assertFalse(s.locomotion.value.isRunning)

                val stoppedFlags = sim.awaitState(what = "stopped AutoPilot AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.AT_POS) == 0L &&
                            (flags and AgentControl.LEFT_POS) == 0L &&
                            (flags and AgentControl.UP_POS) == 0L &&
                            (flags and AgentControl.FAST_AT) == 0L
                    }
                }
                assertEquals(AgentControl.FLY, stoppedFlags)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun teleportLocalClearsAutoPilotFlightSitStateCameraAndLatches() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(30_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                clock = { nowMs.get() },
                monotonicClock = { nowMs.get() },
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setAgentPositionForTest(Vec3(120f, 120f, 25f))

                // Phase 1: Seated with a custom sit camera -> TeleportLocal clears seated state and sitCamera.
                val seatId = UUID.randomUUID()
                assertTrue(s.sitOn(seatId))
                val sitResp = WireWriter()
                    .uuid(seatId)
                    .bool(false)
                    .vec3(0f, 0f, 0.5f)
                    .quat(0f, 0f, 0f)
                    .vec3(0f, -2f, 1f)
                    .vec3(0f, 0f, 0.5f)
                    .bool(false)
                sim.inject(Outgoing(Msg.AvatarSitResponse, sitResp.toByteArray(), reliable = true))
                val _ = s.sitCamera.awaitState(what = "sitCamera populated") { it != null }
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(120f, 120f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated true") { it }

                // Unparent avatar as simulator does on teleport, then inject TeleportLocal.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(150f, 150f, 30f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val tpLocal1 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(150f, 150f, 30f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal1.toByteArray(), reliable = true))
                val _ = s.isSeated.awaitState(what = "isSeated false after TeleportLocal") { !it }
                val _ = s.isGroundSitting.awaitState(what = "isGroundSitting false") { !it }
                val _ = s.sitCamera.awaitState(what = "sitCamera cleared") { it == null }
                assertFalse(s.isSeated.value)
                assertFalse(s.isGroundSitting.value)
                assertFalse(s.locomotion.value.isSeated)
                assertFalse(s.locomotion.value.isGroundSitting)
                assertNull(s.sitCamera.value)

                // Phase 2: Arm stand-up latch + active AutoPilot + flight before TeleportLocal arrives.
                assertTrue(s.standUp())
                s.setFlying(true)
                assertTrue(s.startAutoPilotTo(x = 180f, y = 180f, z = 80f, label = "Pre-TP Target"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.isFlying.value)

                val tpLocal2 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(160f, 160f, 30f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal2.toByteArray(), reliable = true))

                val _ = s.autoPilot.awaitState(what = "autoPilot Idle after TeleportLocal") { it is AutoPilotState.Idle }
                val _ = s.isFlying.awaitState(what = "isFlying false after TeleportLocal") { !it }
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)

                val postTpFlags = sim.awaitState(what = "post-teleport AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) == 0L &&
                            (flags and AgentControl.AT_POS) == 0L &&
                            (flags and AgentControl.STAND_UP) == 0L &&
                            (flags and AgentControl.SIT_ON_GROUND) == 0L
                    }
                }
                assertEquals(0L, postTpFlags)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun queuedFlightEnableCannotOvertakeGroundSit(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val worker = synchronized(s.sitStateLock) {
                    val flight = thread(name = "flight-waiting-for-sit", isDaemon = true) { s.setFlying(true) }
                    val deadline = System.nanoTime() + 5_000_000_000L
                    while (flight.state != Thread.State.BLOCKED && flight.isAlive && System.nanoTime() < deadline) {
                        Thread.yield()
                    }
                    assertEquals("Flight request must be waiting for sitStateLock", Thread.State.BLOCKED, flight.state)
                    assertTrue(s.sitOnGround())
                    assertTrue(s.isSeated.value)
                    flight
                }
                worker.join(5_000L)
                assertFalse("Flight request must finish after sit lock release", worker.isAlive)
                assertTrue(s.isSeated.value)
                assertFalse("Queued flight must not enable while seated", s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingTrueWhileSeatedIsNoOpAndEmitsErrorNoticeWithoutSettingFlyFlag(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val notices = s.notices.recordIn(sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                // Seat the avatar by parenting it in SceneStore.
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated true") { it }
                assertTrue("Avatar must be seated before testing seated flight guard", s.isSeated.value)
                assertFalse(s.isFlying.value)

                // Attempt to enable flight while seated -> must be rejected with ViewerNotice.Error.
                s.setFlying(true)
                assertFalse("setFlying(true) while seated must leave isFlying false", s.isFlying.value)
                assertFalse("setFlying(true) while seated must leave locomotion.isFlying false", s.locomotion.value.isFlying)

                val notice = notices.awaitStateValue(what = "Error notice while seated") {
                    it.filterIsInstance<ViewerNotice.Error>().firstOrNull()
                }
                assertTrue(
                    "Notice should prompt the user to stand up first, got: ${notice.text}",
                    notice.text.contains("stand", ignoreCase = true),
                )

                // Verify AgentControl.FLY is never latched on outgoing AgentUpdate packets.
                s.haltMovement()
                val flags = sim.awaitState(what = "seated AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals("AgentControl.FLY must remain unset while seated", 0L, flags and AgentControl.FLY)

                // Standing up allows setFlying(true) again.
                s.standUp()
                s.scene.putForTest(
                    SimObject(
                        localId = 40L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "isSeated false") { !it }
                s.setFlying(true)
                assertTrue("setFlying(true) must succeed after standing up", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                val _ = sim.awaitState(what = "FLY AgentUpdate after standing up") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) != 0L }
                }
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun avatarAnimationsInferPostureStateSeparatesCrouchWalkFallJumpAndCustomUuids() {
        val fall = UUID.fromString("666307d9-a860-572d-6fd4-c3ab8865c094")
        val jump = UUID.fromString("2305bd75-1ca9-b03b-1faa-b176b8a8c49e")
        val preJump = UUID.fromString("7a4e87fe-de39-6fcb-6223-024b00893244")
        val crouch = UUID.fromString("201f3fdf-cb1f-dbec-201f-7333e328ae7c")
        val crouchWalk = UUID.fromString("47f5f6fb-22e5-ae44-f871-73aaaf4a6022")
        val stand = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
        val walk = UUID.fromString("6ed24bd8-91aa-4b12-ccc7-c97c857ab4e0")
        val run = UUID.fromString("05ddbff8-aaa9-92a1-2b74-8fe77a29b445")
        val hover = UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d")
        val sit = UUID.fromString("1a5fe8ac-a804-8a5d-7cbd-56bd83184568")
        val customAo = UUID.randomUUID()

        assertNull(AvatarAnimations.inferPostureState(emptyList()))
        assertNull(AvatarAnimations.inferPostureState(listOf(customAo)))
        assertEquals(
            AvatarAnimations.InferredPostureState(isFalling = true),
            AvatarAnimations.inferPostureState(listOf(fall, customAo)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isJumping = true),
            AvatarAnimations.inferPostureState(listOf(jump)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isPreJumping = true),
            AvatarAnimations.inferPostureState(listOf(preJump)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isLanding = true),
            AvatarAnimations.inferPostureState(listOf(UUID.fromString("7a17b059-12b2-41b1-570a-186368b6aa6f"))),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isSoftLanding = true),
            AvatarAnimations.inferPostureState(listOf(UUID.fromString("f4f00d6e-b9fe-9292-f4cb-0ae06ea58d57"))),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isFlyingSlow = true),
            AvatarAnimations.inferPostureState(listOf(UUID.fromString("2b5a38b2-5e00-3a97-a495-4c826bc443e6"))),
        )
        // Typing alone (or typing + custom AO) is an overlay, not a built-in locomotion posture.
        assertTrue(AvatarAnimations.isTypingActive(listOf(AvatarAnimations.TYPE_ANIM_ID)))
        assertTrue(AvatarAnimations.isTypingActive(listOf(customAo, AvatarAnimations.TYPE_ANIM_ID)))
        assertFalse(AvatarAnimations.isTypingActive(listOf(customAo)))
        assertNull(AvatarAnimations.inferPostureState(listOf(AvatarAnimations.TYPE_ANIM_ID)))
        assertNull(AvatarAnimations.inferPostureState(listOf(customAo, AvatarAnimations.TYPE_ANIM_ID)))
        assertEquals(
            AvatarAnimations.InferredPostureState(isCrouching = true),
            AvatarAnimations.inferPostureState(listOf(crouch)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isCrouchWalking = true),
            AvatarAnimations.inferPostureState(listOf(crouchWalk)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(),
            AvatarAnimations.inferPostureState(listOf(stand)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(),
            AvatarAnimations.inferPostureState(listOf(walk)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(stand, AvatarAnimations.TYPE_ANIM_ID)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(walk, AvatarAnimations.TYPE_ANIM_ID)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(run, AvatarAnimations.TYPE_ANIM_ID)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(),
            AvatarAnimations.inferPostureState(listOf(hover, fall)),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(),
            AvatarAnimations.inferPostureState(listOf(sit, crouch)),
        )

        // Custom AO typing override UUID is detected by isTypingActive and preserved on built-in locomotion.
        val customTyping = UUID.randomUUID()
        assertTrue(AvatarAnimations.isTypingActive(listOf(customTyping), customTypingAnimationId = customTyping))
        assertNull(
            AvatarAnimations.inferPostureState(listOf(customTyping), customTypingAnimationId = customTyping),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(stand, customTyping), customTypingAnimationId = customTyping),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(walk, customTyping), customTypingAnimationId = customTyping),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(run, customTyping), customTypingAnimationId = customTyping),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = true),
            AvatarAnimations.inferPostureState(listOf(sit, customTyping), customTypingAnimationId = customTyping),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isFlyingSlow = true, isTyping = true),
            AvatarAnimations.inferPostureState(
                listOf(UUID.fromString("2b5a38b2-5e00-3a97-a495-4c826bc443e6"), customTyping),
                customTypingAnimationId = customTyping,
            ),
        )
        assertEquals(
            AvatarAnimations.InferredPostureState(isTyping = false),
            AvatarAnimations.inferPostureState(listOf(stand), customTypingAnimationId = customTyping),
        )
        assertNull(
            AvatarAnimations.inferPostureState(listOf(UUID.randomUUID()), customTypingAnimationId = customTyping),
        )
    }

    @Test
    fun customAoTypingOverrideSetsSessionLocomotionIsTypingTrueAndClearsWhenStopped() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val customTypingUuid = UUID.randomUUID()
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            try {
                s.typingAnimationOverrideProvider = { customTypingUuid }
                s.connect(login(sim.socket.localPort, sim.agent))

                s.setLocalChatTyping(true)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid, customTypingUuid))
                val _ = s.locomotion.awaitState(what = "locomotion.isTyping true for custom AO typing clip") { it.isTyping }
                assertTrue(customTypingUuid in s.selfActiveAnimations.value)

                s.setLocalChatTyping(false)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.locomotion.awaitState(what = "locomotion.isTyping false after custom AO typing stop") { !it.isTyping }
                assertFalse(customTypingUuid in s.selfActiveAnimations.value)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun ownAvatarAnimationReconcilesFallJumpCrouchAndCrouchWalkAcrossMovementAndClearsOnTransitions() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val fallUuid = UUID.fromString("666307d9-a860-572d-6fd4-c3ab8865c094")
            val jumpUuid = UUID.fromString("2305bd75-1ca9-b03b-1faa-b176b8a8c49e")
            val crouchUuid = UUID.fromString("201f3fdf-cb1f-dbec-201f-7333e328ae7c")
            val crouchWalkUuid = UUID.fromString("47f5f6fb-22e5-ae44-f871-73aaaf4a6022")
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            val customAoUuid = UUID.randomUUID()
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // 1. Mid-jump animation persists after releasing Jump key (setMovement(0, 0)) and custom AO packets.
                s.setMovement(forward = 0, strafe = 0, up = 1)
                assertEquals(AoSlot.JUMP, s.locomotion.value.detectSlot())
                sim.inject(avatarAnimationPacket(sim.agent, jumpUuid))
                val _ = s.locomotion.awaitState(what = "locomotion.isJumping true") { it.isJumping }
                s.setMovement(forward = 0, strafe = 0, up = 0)
                assertTrue(s.locomotion.value.isJumping)
                assertEquals(AoSlot.JUMP, s.locomotion.value.detectSlot())

                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid))
                delay(120)
                assertTrue("Custom-only packet must not clear isJumping", s.locomotion.value.isJumping)

                // 2. Falling animation transitions slot to FALL and survives setMovement(0, 0) and haltMovement().
                sim.inject(avatarAnimationPacket(sim.agent, fallUuid))
                val _ = s.locomotion.awaitState(what = "locomotion falling") { it.isFalling && !it.isJumping }
                assertEquals(AoSlot.FALL, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0)
                assertTrue(s.locomotion.value.isFalling)
                assertEquals(AoSlot.FALL, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve simulator falling state", s.locomotion.value.isFalling)
                assertEquals(AoSlot.FALL, s.locomotion.value.detectSlot())

                // Landing (STAND) clears falling state.
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.locomotion.awaitState(what = "locomotion not falling") { !it.isFalling }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // 3. Crouch & crouch-walk reconciliation + zero-latency local horizontal move while crouched.
                sim.inject(avatarAnimationPacket(sim.agent, crouchUuid))
                val _ = s.locomotion.awaitState(what = "locomotion crouching") { it.isCrouching }
                assertEquals(AoSlot.CROUCH, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertTrue(s.locomotion.value.isCrouching)
                assertEquals(AoSlot.CROUCH_WALK, s.locomotion.value.detectSlot())

                sim.inject(avatarAnimationPacket(sim.agent, crouchWalkUuid))
                val _ = s.locomotion.awaitState(what = "locomotion crouchWalking") { it.isCrouchWalking }
                s.setMovement(forward = 0, strafe = 0)
                assertTrue(s.locomotion.value.isCrouchWalking)
                assertEquals(AoSlot.CROUCH_WALK, s.locomotion.value.detectSlot())

                // 4. Entering flight clears reconciled posture flags.
                s.setFlying(true)
                assertFalse(s.locomotion.value.isCrouchWalking)
                assertFalse(s.locomotion.value.isCrouching)
                assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())
                s.setFlying(false)

                // 5. TeleportLocal clears reconciled posture flags.
                sim.inject(avatarAnimationPacket(sim.agent, fallUuid))
                val _ = s.locomotion.awaitState(what = "locomotion falling before TeleportLocal") { it.isFalling }
                val tpLocal = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(140f, 140f, 22f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal.toByteArray(), reliable = true))
                val _ = s.locomotion.awaitState(what = "locomotion not falling after TeleportLocal") { !it.isFalling }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // 6. Ground sit rejects airborne states (flying, falling, jumping) without clearing flight
                // and clears grounded posture flags when grounded.
                s.setFlying(true)
                assertFalse("sitOnGround() must reject flying state", s.sitOnGround())
                assertTrue("Rejected airborne ground sit must keep flight active", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertFalse(s.isSeated.value)
                assertFalse(s.isGroundSitting.value)
                s.setFlying(false)

                sim.inject(avatarAnimationPacket(sim.agent, fallUuid))
                val _ = s.locomotion.awaitState(what = "locomotion falling before ground sit") { it.isFalling }
                assertFalse("sitOnGround() must reject falling state", s.sitOnGround())
                assertTrue("Rejected ground sit while falling must preserve isFalling", s.locomotion.value.isFalling)
                assertFalse(s.isSeated.value)
                assertFalse(s.isGroundSitting.value)

                sim.inject(avatarAnimationPacket(sim.agent, jumpUuid))
                val _ = s.locomotion.awaitState(what = "locomotion jumping before ground sit") { it.isJumping && !it.isFalling }
                assertFalse("sitOnGround() must reject jumping state", s.sitOnGround())
                assertTrue("Rejected ground sit while jumping must preserve isJumping", s.locomotion.value.isJumping)
                assertFalse(s.isSeated.value)
                assertFalse(s.isGroundSitting.value)

                sim.inject(avatarAnimationPacket(sim.agent, crouchUuid))
                val _ = s.locomotion.awaitState(what = "locomotion crouching before ground sit") { it.isCrouching && !it.isJumping }
                assertTrue("sitOnGround() must succeed when grounded and crouching", s.sitOnGround())
                assertFalse(s.locomotion.value.isCrouching)
                assertEquals(AoSlot.GROUND_SIT, s.locomotion.value.detectSlot())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setMovementAndHaltMovementPreserveReconciledSwimFlySlowPreJumpLandSoftLandAndTypingFlags() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            val hoverUuid = UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d")
            val flySlowUuid = UUID.fromString("2b5a38b2-5e00-3a97-a495-4c826bc443e6")
            val preJumpUuid = UUID.fromString("7a4e87fe-de39-6fcb-6223-024b00893244")
            val landUuid = UUID.fromString("7a17b059-12b2-41b1-570a-186368b6aa6f")
            val softLandUuid = UUID.fromString("f4f00d6e-b9fe-9292-f4cb-0ae06ea58d57")
            val typingUuid = AvatarAnimations.TYPE_ANIM_ID

            fun teleportLocal(x: Float, y: Float, z: Float) {
                val tpLocal = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(x, y, z)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal.toByteArray(), reliable = true))
            }

            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val _ = s.region.awaitStateValue(what = "region waterHeight") { it?.waterHeight }

                // 1. Swimming + typing survive setMovement and haltMovement; sitting clears isSwimming while keeping isTyping.
                teleportLocal(128f, 128f, 15f)
                val _ = s.agentPosition.awaitState(what = "underwater agentPosition") { it != null && it.z < 20f }
                sim.inject(avatarAnimationPacket(sim.agent, standUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "swimming and typing") { it.isSwimming && it.isTyping }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertTrue("setMovement must preserve isSwimming", s.locomotion.value.isSwimming)
                assertTrue("setMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.SWIM_FORWARD, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, up = 1)
                assertTrue(s.locomotion.value.isSwimming)
                assertTrue(s.locomotion.value.isTyping)
                assertEquals(AoSlot.SWIM_UP, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isSwimming", s.locomotion.value.isSwimming)
                assertTrue("haltMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                assertTrue(s.sitOnGround())
                s.setMovement(forward = 0, strafe = 0)
                assertFalse("setMovement while seated must clear isSwimming", s.locomotion.value.isSwimming)
                assertTrue("setMovement while seated must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.GROUND_SIT, s.locomotion.value.detectSlot())

                teleportLocal(128f, 128f, 15f)
                val _ = s.locomotion.awaitState(what = "standing after teleport") { !it.isGroundSitting }
                sim.inject(avatarAnimationPacket(sim.agent, standUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "swimming before ground sit halt") { it.isSwimming && it.isTyping }
                assertTrue(s.sitOnGround())
                s.haltMovement()
                assertFalse("haltMovement while seated must clear isSwimming", s.locomotion.value.isSwimming)
                assertTrue("haltMovement while seated must preserve isTyping", s.locomotion.value.isTyping)

                // Move above water for flight & ground posture checks.
                teleportLocal(128f, 128f, 25f)
                val _ = s.agentPosition.awaitState(what = "above-water agentPosition") { it != null && it.z > 20f }

                // 2. isFlyingSlow survives setMovement(fly = true) and haltMovement(), and clears on flight exit.
                s.setFlying(true)
                sim.inject(avatarAnimationPacket(sim.agent, hoverUuid, flySlowUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "flying slow and typing") { it.isFlying && it.isFlyingSlow && it.isTyping }
                assertEquals(AoSlot.FLY_SLOW, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0, fly = true)
                assertTrue("setMovement(fly=true) must preserve isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("setMovement(fly=true) must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.FLY_SLOW, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement while flying must preserve isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("haltMovement while flying must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.FLY_SLOW, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, fly = false)
                assertFalse("Exiting flight via setMovement must clear isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("Exiting flight must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // 3. isPreJumping survives setMovement & haltMovement, and clears when entering flight.
                sim.inject(avatarAnimationPacket(sim.agent, preJumpUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "preJumping") { it.isPreJumping }
                assertEquals(AoSlot.PRE_JUMP, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertTrue("setMovement must preserve isPreJumping", s.locomotion.value.isPreJumping)
                assertEquals(AoSlot.PRE_JUMP, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isPreJumping", s.locomotion.value.isPreJumping)
                assertEquals(AoSlot.PRE_JUMP, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, fly = true)
                assertFalse("Entering flight must clear isPreJumping", s.locomotion.value.isPreJumping)
                assertTrue("Entering flight must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())
                s.setMovement(forward = 0, strafe = 0, fly = false)

                // 4. isLanding survives setMovement & haltMovement, and clears when entering flight.
                sim.inject(avatarAnimationPacket(sim.agent, landUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "landing") { it.isLanding }
                assertEquals(AoSlot.LAND, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertTrue("setMovement must preserve isLanding", s.locomotion.value.isLanding)
                assertEquals(AoSlot.LAND, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isLanding", s.locomotion.value.isLanding)
                assertEquals(AoSlot.LAND, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, fly = true)
                assertFalse("Entering flight must clear isLanding", s.locomotion.value.isLanding)
                s.setMovement(forward = 0, strafe = 0, fly = false)

                // 5. isSoftLanding survives setMovement & haltMovement, and clears when sitting.
                sim.inject(avatarAnimationPacket(sim.agent, softLandUuid, typingUuid))
                val _ = s.locomotion.awaitState(what = "softLanding") { it.isSoftLanding }
                assertEquals(AoSlot.SOFT_LAND, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertTrue("setMovement must preserve isSoftLanding", s.locomotion.value.isSoftLanding)
                assertEquals(AoSlot.SOFT_LAND, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isSoftLanding", s.locomotion.value.isSoftLanding)
                assertEquals(AoSlot.SOFT_LAND, s.locomotion.value.detectSlot())

                assertTrue(s.sitOnGround())
                s.haltMovement()
                assertFalse("haltMovement while seated must clear isSoftLanding", s.locomotion.value.isSoftLanding)
                assertTrue("haltMovement while seated must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.GROUND_SIT, s.locomotion.value.detectSlot())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun teleportLocalClearsManualMovementTransientSprintAndPrimaryFireWithoutAlteringPersistentAlwaysRun() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                assertFalse(s.alwaysRun.value)

                // 1. Manual flying movement with transient sprint and third-person primary fire (AutoPilot stays Idle).
                s.setFlying(true)
                s.setMovement(
                    forward = 1,
                    strafe = -1,
                    up = 1,
                    turn = 1,
                    fly = true,
                    fast = true,
                    mouselook = false,
                    primaryFire = true,
                )
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue(s.locomotion.value.isRunning)
                sim.awaitCondition(what = "alwaysRunFlags == [true]") { alwaysRunFlags(sim) == listOf(true) }
                val _ = sim.awaitState(what = "flying + LBUTTON_DOWN AgentUpdate") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                        (f and AgentControl.AT_POS) != 0L &&
                            (f and AgentControl.FLY) != 0L &&
                            (f and AgentControl.LBUTTON_DOWN) != 0L
                    }
                }

                sim.agentUpdates.clear()
                val tpLocal1 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(150f, 150f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal1.toByteArray(), reliable = true))

                sim.awaitCondition(what = "alwaysRunFlags == [true, false]") { alwaysRunFlags(sim) == listOf(true, false) }
                val afterTp1 = sim.awaitState(what = "zero controlFlags after TeleportLocal 1") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f -> f == 0L }
                }
                assertEquals(0L, afterTp1)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.strafe)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(0, s.locomotion.value.turn)
                assertFalse(s.locomotion.value.isRunning)
                assertFalse(s.alwaysRun.value)

                // Subsequent idle setMovement must not emit a latched LBUTTON_UP release flag.
                sim.agentUpdates.clear()
                s.setMovement(forward = 0, strafe = 0)
                val idleAfterTp1 = sim.awaitState(what = "idle AgentUpdate after TeleportLocal 1") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(0L, idleAfterTp1 and (AgentControl.LBUTTON_DOWN or AgentControl.LBUTTON_UP))

                // 2. Persistent alwaysRun + mouselook primary fire: TeleportLocal clears movement and fire, keeps alwaysRun.
                s.setAlwaysRun(true)
                sim.awaitCondition(what = "alwaysRunFlags == [true, false, true]") { alwaysRunFlags(sim) == listOf(true, false, true) }
                s.setMovement(
                    forward = 1,
                    strafe = 0,
                    fast = true,
                    mouselook = true,
                    primaryFire = true,
                )
                val _ = sim.awaitState(what = "mouselook ML_LBUTTON_DOWN AgentUpdate") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                        (f and AgentControl.AT_POS) != 0L && (f and AgentControl.ML_LBUTTON_DOWN) != 0L
                    }
                }

                sim.agentUpdates.clear()
                val tpLocal2 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(160f, 160f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal2.toByteArray(), reliable = true))

                val afterTp2 = sim.awaitState(what = "zero controlFlags after TeleportLocal 2") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f -> f == 0L }
                }
                assertEquals(0L, afterTp2)
                assertEquals(0, s.locomotion.value.forward)
                assertFalse(s.locomotion.value.isRunning)
                assertTrue("TeleportLocal must preserve persistent alwaysRun", s.alwaysRun.value)
                delay(80)
                assertEquals(listOf(true, false, true), alwaysRunFlags(sim))

                // Subsequent idle setMovement must not emit a latched ML_LBUTTON_UP release flag.
                sim.agentUpdates.clear()
                s.setMovement(forward = 0, strafe = 0)
                val idleAfterTp2 = sim.awaitState(what = "idle AgentUpdate after TeleportLocal 2") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(0L, idleAfterTp2 and (AgentControl.ML_LBUTTON_DOWN or AgentControl.ML_LBUTTON_UP))
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    private fun rlvaOwnerSayPacket(
        fromName: String,
        objectFullId: UUID,
        ownerId: UUID,
        message: String,
    ): Outgoing = Outgoing(
        Msg.ChatFromSimulator,
        WireWriter()
            .str1(fromName)
            .uuid(objectFullId)
            .uuid(ownerId)
            .u8(2).u8(8).u8(1)
            .vec3(128f, 128f, 25f)
            .str2(message)
            .toByteArray(),
        reliable = true,
    )

    @Test
    fun setMovementFlyTrueIsClampedWhileSeatedAndUnderRlvaWithoutErrorNotice(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val notices = s.notices.recordIn(sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setRlvaEnabled(true)

                // 1. Seated avatar: setMovement(fly = true) must clamp flight without emitting ViewerNotice.Error.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "avatar seated") { it }

                val beforeSeatedUpdates = sim.agentUpdates.size
                s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fast = true)
                assertFalse("setMovement(fly = true) while seated must keep isFlying false", s.isFlying.value)
                assertFalse("setMovement(fly = true) while seated must keep locomotion.isFlying false", s.locomotion.value.isFlying)

                val seatedFlags = sim.awaitState(what = "seated AgentUpdate with movement") {
                    it.agentUpdates.drop(beforeSeatedUpdates)
                        .map(::controlFlagsOf)
                        .firstOrNull { flags -> (flags and AgentControl.AT_POS) != 0L }
                }
                assertEquals("AgentControl.FLY must remain unset while seated", 0L, seatedFlags and AgentControl.FLY)
                assertEquals("AgentControl.FAST_UP must remain unset while seated", 0L, seatedFlags and AgentControl.FAST_UP)
                assertTrue("up = 1 must still pass UP_POS while seated", (seatedFlags and AgentControl.UP_POS) != 0L)
                delay(50)
                assertTrue(
                    "setMovement must not emit ViewerNotice.Error when clamping flight while seated",
                    notices.value.none { it is ViewerNotice.Error },
                )

                // Stand up and apply RLVa @fly=n.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "avatar stood up") { !it }

                val rlvaObjId = UUID.randomUUID()
                sim.inject(rlvaOwnerSayPacket("RLVa Relay", rlvaObjId, sim.agent, "@fly=n"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n active") { !s.rlva.canFly() }

                // 2. Under RLVa @fly=n: setMovement(fly = true) clamps flight while preserving ground jump/crouch.
                val beforeJumpUpdates = sim.agentUpdates.size
                s.setMovement(forward = 0, strafe = 0, up = 1, fly = true, fast = true)
                assertFalse("setMovement(fly = true) under @fly=n must keep isFlying false", s.isFlying.value)
                assertFalse("setMovement(fly = true) under @fly=n must keep locomotion.isFlying false", s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.up)

                val jumpFlags = sim.awaitState(what = "jump AgentUpdate under @fly=n") {
                    if (it.agentUpdates.size > beforeJumpUpdates) {
                        controlFlagsOf(it.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals("AgentControl.FLY must remain unset under @fly=n", 0L, jumpFlags and AgentControl.FLY)
                assertEquals("AgentControl.FAST_UP must remain unset under @fly=n", 0L, jumpFlags and AgentControl.FAST_UP)
                assertTrue("up = 1 must still emit UP_POS for ground jump", (jumpFlags and AgentControl.UP_POS) != 0L)

                val beforeCrouchUpdates = sim.agentUpdates.size
                s.setMovement(forward = 0, strafe = 0, up = -1, fly = true, fast = true)
                val crouchFlags = sim.awaitState(what = "crouch AgentUpdate under @fly=n") {
                    if (it.agentUpdates.size > beforeCrouchUpdates) {
                        controlFlagsOf(it.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(0L, crouchFlags and AgentControl.FLY)
                assertEquals(0L, crouchFlags and AgentControl.FAST_UP)
                assertTrue("up = -1 must still emit UP_NEG for crouch", (crouchFlags and AgentControl.UP_NEG) != 0L)
                delay(50)
                assertTrue(
                    "setMovement must not emit ViewerNotice.Error when clamping flight under RLVa",
                    notices.value.none { it is ViewerNotice.Error },
                )

                // 3. Releasing @fly=y restores flight via setMovement(fly = true).
                sim.inject(rlvaOwnerSayPacket("RLVa Relay", rlvaObjId, sim.agent, "@fly=y"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=y released") { s.rlva.canFly() }

                val beforeAllowedUpdates = sim.agentUpdates.size
                s.setMovement(forward = 0, strafe = 0, up = 1, fly = true, fast = true)
                assertTrue("setMovement(fly = true) must succeed after @fly=y", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                val allowedFlags = sim.awaitState(what = "flying AgentUpdate after @fly=y") {
                    if (it.agentUpdates.size > beforeAllowedUpdates) {
                        controlFlagsOf(it.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertTrue((allowedFlags and AgentControl.FLY) != 0L)
                assertTrue((allowedFlags and AgentControl.FAST_UP) != 0L)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun incomingRlvaFlyRestrictionImmediatelyClearsActiveFlightAndSendsAgentUpdate(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setRlvaEnabled(true)

                // Start flying with upward fast thrust active.
                s.setMovement(forward = 0, strafe = 0, up = 1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                val _ = sim.awaitState(what = "FLY + FAST_UP AgentUpdate") {
                    it.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                        (f and AgentControl.FLY) != 0L && (f and AgentControl.FAST_UP) != 0L
                    }
                }

                // Incoming @fly=n owner-say must immediately clear flight state and send an AgentUpdate.
                val beforeRestrictUpdates = sim.agentUpdates.size
                sim.inject(rlvaOwnerSayPacket("Collar", UUID.randomUUID(), sim.agent, "@fly=n"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n applied") { !s.rlva.canFly() }
                val _ = s.isFlying.awaitState(what = "isFlying cleared on @fly=n") { !it }

                assertFalse("isFlying must be cleared on @fly=n", s.isFlying.value)
                assertFalse("locomotion.isFlying must be cleared on @fly=n", s.locomotion.value.isFlying)
                val clearedFlags = sim.awaitState(what = "cleared FLY + FAST_UP AgentUpdate") {
                    if (it.agentUpdates.size > beforeRestrictUpdates) {
                        controlFlagsOf(it.agentUpdates.last()).takeIf { f ->
                            (f and AgentControl.FLY) == 0L && (f and AgentControl.FAST_UP) == 0L
                        }
                    } else {
                        null
                    }
                }
                assertEquals("AgentControl.FLY must be cleared in immediate AgentUpdate", 0L, clearedFlags and AgentControl.FLY)
                assertEquals("AgentControl.FAST_UP must be cleared in immediate AgentUpdate", 0L, clearedFlags and AgentControl.FAST_UP)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun extendedAoLocomotionFieldsSurviveMovementAndHaltAndClearOnTransitions(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val preJumpUuid = UUID.fromString("7a4e87fe-de39-6fcb-6223-024b00893244")
            val landUuid = UUID.fromString("7a17b059-12b2-41b1-570a-186368b6aa6f")
            val softLandUuid = UUID.fromString("f4f00d6e-b9fe-9292-f4cb-0ae06ea58d57")
            val flySlowUuid = UUID.fromString("2b5a38b2-5e00-3a97-a495-4c826bc443e6")
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            val typeUuid = AvatarAnimations.TYPE_ANIM_ID
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val _ = s.region.awaitState(what = "region handshake with waterHeight") { it != null }

                // 1. Pre-jump and typing survive setMovement and haltMovement, and pre-jump clears on setFlying(true).
                sim.inject(avatarAnimationPacket(sim.agent, preJumpUuid, typeUuid))
                val _ = s.locomotion.awaitState(what = "locomotion preJumping and typing") { it.isPreJumping && it.isTyping }
                s.setMovement(forward = 0, strafe = 0)
                assertTrue("setMovement must preserve isPreJumping", s.locomotion.value.isPreJumping)
                assertTrue("setMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.PRE_JUMP, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isPreJumping", s.locomotion.value.isPreJumping)
                assertTrue("haltMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.PRE_JUMP, s.locomotion.value.detectSlot())

                s.setFlying(true)
                assertFalse("setFlying(true) must clear isPreJumping", s.locomotion.value.isPreJumping)
                assertTrue("setFlying(true) must preserve isTyping", s.locomotion.value.isTyping)
                s.setFlying(false)

                // 2. Landing survives setMovement and haltMovement, and clears when entering flight via setMovement(fly = true).
                sim.inject(avatarAnimationPacket(sim.agent, landUuid, typeUuid))
                val _ = s.locomotion.awaitState(what = "locomotion landing and typing") { it.isLanding && it.isTyping }
                s.setMovement(forward = 0, strafe = 0)
                assertTrue("setMovement must preserve isLanding", s.locomotion.value.isLanding)
                assertTrue("setMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.LAND, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isLanding", s.locomotion.value.isLanding)
                assertTrue("haltMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.LAND, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, fly = true)
                assertFalse("setMovement(fly = true) must clear isLanding", s.locomotion.value.isLanding)
                assertTrue("setMovement(fly = true) must preserve isTyping", s.locomotion.value.isTyping)
                s.setFlying(false)

                // 3. Soft-landing survives setMovement and haltMovement, and clears on TeleportLocal.
                sim.inject(avatarAnimationPacket(sim.agent, softLandUuid))
                val _ = s.locomotion.awaitState(what = "locomotion softLanding") { it.isSoftLanding }
                s.setMovement(forward = 0, strafe = 0)
                assertTrue("setMovement must preserve isSoftLanding", s.locomotion.value.isSoftLanding)
                assertEquals(AoSlot.SOFT_LAND, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isSoftLanding", s.locomotion.value.isSoftLanding)
                assertEquals(AoSlot.SOFT_LAND, s.locomotion.value.detectSlot())

                val tpClearSoftLand = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(130f, 130f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpClearSoftLand.toByteArray(), reliable = true))
                val _ = s.locomotion.awaitState(what = "softLanding cleared on TeleportLocal") { !it.isSoftLanding }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // 4. Flying slow survives flying setMovement and haltMovement, and clears on setMovement(fly = false) and setFlying(false).
                s.setFlying(true)
                sim.inject(avatarAnimationPacket(sim.agent, flySlowUuid, typeUuid))
                val _ = s.locomotion.awaitState(what = "locomotion flyingSlow and typing") { it.isFlying && it.isFlyingSlow && it.isTyping }

                s.setMovement(forward = 1, strafe = 0, fly = true)
                assertTrue("setMovement(fly = true) must preserve isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("setMovement(fly = true) must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.FLY_SLOW, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement while flying must preserve isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("haltMovement while flying must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.FLY_SLOW, s.locomotion.value.detectSlot())

                s.setMovement(forward = 0, strafe = 0, fly = false)
                assertFalse("setMovement(fly = false) must clear isFlyingSlow", s.locomotion.value.isFlyingSlow)
                assertTrue("setMovement(fly = false) must preserve isTyping", s.locomotion.value.isTyping)

                s.setFlying(true)
                sim.inject(avatarAnimationPacket(sim.agent, flySlowUuid))
                val _ = s.locomotion.awaitState(what = "locomotion flyingSlow before setFlying(false)") { it.isFlying && it.isFlyingSlow }
                s.setFlying(false)
                assertFalse("setFlying(false) must clear isFlyingSlow", s.locomotion.value.isFlyingSlow)
                s.setFlying(true)
                assertFalse("stale isFlyingSlow must not linger when flight resumes", s.locomotion.value.isFlyingSlow)
                assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())
                s.setFlying(false)

                // 5. Swimming survives setMovement and haltMovement, and clears on ground sit, object sit, and TeleportLocal.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 15f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.agentPosition.awaitState(what = "underwater agentPosition") { it != null && it.z < 20f }
                sim.inject(avatarAnimationPacket(sim.agent, standUuid, typeUuid))
                val _ = s.locomotion.awaitState(what = "locomotion swimming and typing") { it.isSwimming && it.isTyping }

                s.setMovement(forward = 1, strafe = 0)
                assertTrue("setMovement must preserve isSwimming", s.locomotion.value.isSwimming)
                assertTrue("setMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.SWIM_FORWARD, s.locomotion.value.detectSlot())

                s.haltMovement()
                assertTrue("haltMovement must preserve isSwimming", s.locomotion.value.isSwimming)
                assertTrue("haltMovement must preserve isTyping", s.locomotion.value.isTyping)
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // Ground-sitting underwater must clear isSwimming so detectSlot() returns GROUND_SIT.
                assertTrue(s.sitOnGround())
                assertFalse("sitOnGround underwater must clear isSwimming", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.GROUND_SIT, s.locomotion.value.detectSlot())

                s.standUp()
                val _ = s.isSeated.awaitState(what = "standing after ground sit") { !it }
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.locomotion.awaitState(what = "locomotion swimming before object sit") { it.isSwimming }

                // Simulator-reported object sit underwater (followOwnAvatar) must clear isSwimming.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 15f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "seated underwater via followOwnAvatar") { it }
                assertFalse("followOwnAvatar seating underwater must clear isSwimming", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.SIT, s.locomotion.value.detectSlot())

                // Unparent, re-establish swimming, then verify TeleportLocal clears isSwimming.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 15f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "unseated underwater") { !it }
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.locomotion.awaitState(what = "locomotion swimming before TeleportLocal") { it.isSwimming }

                val tpOutOfWater = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(140f, 140f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpOutOfWater.toByteArray(), reliable = true))
                val _ = s.locomotion.awaitState(what = "isSwimming cleared on TeleportLocal") { !it.isSwimming }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun swimmingStateRecomputesOnPositionWaterHeightTeleportsAndCustomAnimations(): Unit = runBlocking {
        val regionHandshakePacket: (Float) -> Outgoing = { waterHeight ->
            val body = WireWriter()
                .u32(0)
                .u8(13)
                .str1("SwimRegion")
                .uuid(UUID.randomUUID())
                .bool(false)
                .f32(waterHeight)
                .f32(1f)
                .uuid(UUID.randomUUID())
                .also { w ->
                    repeat(4) { w.uuid(UUID(0, 0)) }
                    repeat(4) { w.uuid(UUID(9, it.toLong())) }
                    repeat(4) { w.f32(10f + it) }
                    repeat(4) { w.f32(40f) }
                }
                .toByteArray()
            Outgoing(Msg.RegionHandshake, body, reliable = true)
        }
        val agentMovementCompletePacket: (UUID, Float) -> Outgoing = { agentId, z ->
            val body = WireWriter()
                .uuid(agentId)
                .uuid(UUID.randomUUID())
                .vec3(128f, 128f, z)
                .vec3(1f, 0f, 0f)
                .u64((1000L * 256L shl 32) or (1001L * 256L))
                .u32(0)
                .u16(0)
                .toByteArray()
            Outgoing(Msg.AgentMovementComplete, body, reliable = true)
        }
        val teleportLocalPacket: (UUID, Float) -> Outgoing = { agentId, z ->
            val body = WireWriter()
                .uuid(agentId)
                .u32(0)
                .vec3(140f, 140f, z)
                .vec3(1f, 0f, 0f)
                .u32(0)
                .toByteArray()
            Outgoing(Msg.TeleportLocal, body, reliable = true)
        }

        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val _ = s.region.awaitState(what = "initial region waterHeight") { it?.waterHeight == 20f }
                assertFalse("initial above-water position must not be swimming", s.locomotion.value.isSwimming)

                // 1. Moving below waterHeight via followOwnAvatar() sets isSwimming without any AvatarAnimation packet.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 15f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.locomotion.awaitState(what = "swimming via followOwnAvatar without animation packet") { it.isSwimming }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0)
                assertEquals(AoSlot.SWIM_FORWARD, s.locomotion.value.detectSlot())
                s.setMovement(forward = 0, strafe = 0, up = 1)
                assertEquals(AoSlot.SWIM_UP, s.locomotion.value.detectSlot())
                s.setMovement(forward = 0, strafe = 0, up = -1)
                assertEquals(AoSlot.SWIM_DOWN, s.locomotion.value.detectSlot())
                s.haltMovement()
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // 2. Moving above waterHeight via followOwnAvatar() clears isSwimming without any AvatarAnimation packet.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.locomotion.awaitState(what = "non-swimming via followOwnAvatar without animation packet") { !it.isSwimming }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                // 3. Custom-only AvatarAnimation packets preserve posture flags while still refreshing isSwimming.
                val crouchUuid = UUID.fromString("201f3fdf-cb1f-dbec-201f-7333e328ae7c")
                val typeUuid = UUID.fromString("c541c47f-e0c0-058b-ad1a-d6ae3a4584d9")
                val customAoUuid = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
                sim.inject(avatarAnimationPacket(sim.agent, crouchUuid, typeUuid))
                val _ = s.locomotion.awaitState(what = "crouching and typing above water") { it.isCrouching && it.isTyping && !it.isSwimming }

                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 12f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.locomotion.awaitState(what = "swimming after descending while crouched") { it.isSwimming }
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid))
                // Re-confirm custom-only animation preserves posture flags and swimming state.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 11f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.agentPosition.awaitState(what = "updated underwater z=11") { it != null && it.z < 11.5f }
                assertTrue("custom-only AvatarAnimation must preserve isCrouching", s.locomotion.value.isCrouching)
                assertFalse("custom-only AvatarAnimation without typing UUID must clear isTyping", s.locomotion.value.isTyping)
                assertTrue("custom-only AvatarAnimation must keep isSwimming true underwater", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // 4. Underwater ground-sit and object-sit keep isSwimming false; standing up underwater resumes swimming without animation packets.
                assertTrue(s.sitOnGround())
                assertFalse("sitOnGround underwater must clear isSwimming", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.GROUND_SIT, s.locomotion.value.detectSlot())

                assertTrue(s.standUp())
                assertTrue("standUp underwater must resume isSwimming immediately", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 99L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 11f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.isSeated.awaitState(what = "object-seated underwater") { it }
                assertFalse("object sit underwater must clear isSwimming", s.locomotion.value.isSwimming)
                assertEquals(AoSlot.SIT, s.locomotion.value.detectSlot())

                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 11f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                val _ = s.locomotion.awaitState(what = "swimming resumed on unparent underwater without animation packet") {
                    !it.isSeated && it.isSwimming
                }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // 5. TeleportLocal above water clears isSwimming; TeleportLocal underwater sets isSwimming.
                sim.inject(teleportLocalPacket(sim.agent, 30f))
                val _ = s.locomotion.awaitState(what = "not swimming after above-water TeleportLocal") { !it.isSwimming }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                sim.inject(teleportLocalPacket(sim.agent, 10f))
                val _ = s.locomotion.awaitState(what = "swimming after underwater TeleportLocal") { it.isSwimming }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // 6. AgentMovementComplete above water clears isSwimming; underwater sets isSwimming.
                sim.inject(agentMovementCompletePacket(sim.agent, 28f))
                val _ = s.locomotion.awaitState(what = "not swimming after above-water AgentMovementComplete") { !it.isSwimming }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                sim.inject(agentMovementCompletePacket(sim.agent, 14f))
                val _ = s.locomotion.awaitState(what = "swimming after underwater AgentMovementComplete") { it.isSwimming }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())

                // 7. RegionHandshake waterHeight updates recompute isSwimming when water drops below or rises above agentZ.
                sim.inject(regionHandshakePacket(10f))
                val _ = s.region.awaitState(what = "waterHeight lowered to 10m") { it?.waterHeight == 10f }
                val _ = s.locomotion.awaitState(what = "not swimming when waterHeight lowered below agentZ") { !it.isSwimming }
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                sim.inject(regionHandshakePacket(25f))
                val _ = s.region.awaitState(what = "waterHeight raised to 25m") { it?.waterHeight == 25f }
                val _ = s.locomotion.awaitState(what = "swimming when waterHeight raised above agentZ") { it.isSwimming }
                assertEquals(AoSlot.SWIM_IDLE, s.locomotion.value.detectSlot())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun followOwnAvatarExpiresRejectedFlightAfterMonotonicGraceWithoutNewAnimationPacket() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val monoMs = AtomicLong(50_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                clock = { 1_700_000_000_000L },
                monotonicClock = { monoMs.get() },
            )
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                // Seed cached grounded animation before requesting flight (simulator will send no new packet on rejection).
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s._selfActiveAnimations.awaitState(what = "cached STAND animation") { standUuid in it }

                // 1. Rejected setFlying(true): suppressed during the 3s grace window, cleared after expiry with no new packet.
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)

                monoMs.addAndGet(2_999L)
                s.followOwnAvatar()
                delay(150)
                assertTrue("followOwnAvatar must suppress cached STAND during grace window", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)

                monoMs.addAndGet(1L)
                val _ = s.isFlying.awaitState(what = "isFlying false after monotonic grace expiry") { !it }
                val _ = s.locomotion.awaitState(what = "locomotion.isFlying false after expiry") { !it.isFlying }
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())
                val _ = sim.awaitState(what = "AgentUpdate without FLY after rejected setFlying") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) == 0L }
                }

                // 2. Rejected setMovement(fly = true): also armed with monotonicClock and expired on followOwnAvatar tick.
                s.setMovement(forward = 1, strafe = 0, fly = true)
                assertTrue(s.isFlying.value)
                monoMs.addAndGet(2_500L)
                s.followOwnAvatar()
                assertTrue("setMovement flight latch must stay active inside grace window", s.isFlying.value)

                monoMs.addAndGet(500L)
                val _ = s.isFlying.awaitState(what = "isFlying false after setMovement grace expiry") { !it }
                assertFalse(s.locomotion.value.isFlying)
                val _ = sim.awaitState(what = "AgentUpdate without FLY after rejected setMovement") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) == 0L }
                }
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun followOwnAvatarPreservesFlightWhenCachedAnimationsAreEmptyOrCustomOnly() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val monoMs = AtomicLong(60_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                monotonicClock = { monoMs.get() },
            )
            val customAoAnim = UUID.randomUUID()
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // 1. No cached animations at all -> inferFlightState is null -> flight is preserved after grace expiry.
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                monoMs.addAndGet(5_000L)
                s.followOwnAvatar()
                delay(150)
                assertTrue("Empty cached animations must not force-land after grace expiry", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)

                // 2. Custom-only cached animation -> inferFlightState returns null -> flight is preserved after grace expiry.
                s.setFlying(false)
                sim.inject(avatarAnimationPacket(sim.agent, customAoAnim))
                val _ = s._selfActiveAnimations.awaitState(what = "cached custom animation") { customAoAnim in it }

                s.setFlying(true)
                assertTrue(s.isFlying.value)
                monoMs.addAndGet(5_000L)
                s.followOwnAvatar()
                delay(150)
                assertTrue("Custom-only cached animations must not force-land after grace expiry", s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun pendingFlightGraceWindowUsesMonotonicClockAndIgnoresWallClockJumps() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val wallMs = AtomicLong(1_700_000_000_000L)
            val monoMs = AtomicLong(70_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                clock = { wallMs.get() },
                monotonicClock = { monoMs.get() },
            )
            val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s._selfActiveAnimations.awaitState(what = "cached STAND animation") { standUuid in it }

                s.setFlying(true)
                assertTrue(s.isFlying.value)

                // Large forward wall-clock jump (e.g. NTP step +60s) must NOT expire the monotonic grace window.
                wallMs.addAndGet(60_000L)
                monoMs.addAndGet(1_000L)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                s.followOwnAvatar()
                delay(150)
                assertTrue("Forward wall-clock jump must not expire pending flight grace window", s.isFlying.value)

                // Large backward wall-clock jump (-120s) must NOT prevent monotonic expiry once 3s have elapsed.
                wallMs.addAndGet(-120_000L)
                monoMs.addAndGet(2_000L)
                val _ = s.isFlying.awaitState(what = "isFlying false once monotonic grace elapses despite backward wall jump") { !it }
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun concurrentMovementHaltAndFlightReconciliationNeverDiverge() = runBlocking {
        val sc = scope()
        val monoMs = AtomicLong(100_000L)
        val s = createTestViewerSession(
            noHttp,
            sc,
            monotonicClock = { monoMs.get() },
        )
        val iterations = 2_000
        val startBarrier = CyclicBarrier(5)
        val running = AtomicBoolean(true)
        val failure = AtomicReference<Throwable?>(null)
        val divergence = AtomicReference<String?>(null)

        fun recordFailure(t: Throwable) {
            failure.compareAndSet(null, t)
        }

        try {
            val movementThread = thread(name = "flight-stress-movement") {
                try {
                    startBarrier.await()
                    for (i in 0 until iterations) {
                        val fly = (i and 1) == 0
                        s.setMovement(
                            forward = 1,
                            strafe = 0,
                            up = if (fly) 1 else 0,
                            yaw = (i % 360) * 0.01f,
                            fly = fly,
                            fast = fly,
                        )
                    }
                } catch (t: Throwable) {
                    recordFailure(t)
                }
            }
            val cameraThread = thread(name = "flight-stress-camera") {
                try {
                    startBarrier.await()
                    for (i in 0 until iterations) {
                        s.setMovement(
                            forward = 0,
                            strafe = 0,
                            yaw = (i % 360) * 0.02f,
                            mouselook = (i and 1) == 0,
                            cameraHeadingOnly = true,
                        )
                    }
                } catch (t: Throwable) {
                    recordFailure(t)
                }
            }
            val haltThread = thread(name = "flight-stress-halt") {
                try {
                    startBarrier.await()
                    for (i in 0 until iterations) {
                        s.haltMovement()
                    }
                } catch (t: Throwable) {
                    recordFailure(t)
                }
            }
            val reconcileThread = thread(name = "flight-stress-reconcile") {
                try {
                    startBarrier.await()
                    for (i in 0 until iterations) {
                        monoMs.addAndGet(5_000L)
                        when (i % 3) {
                            0 -> s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                            1 -> s.clearFlightState(clearPending = true)
                            else -> s.reconcileFlightState(simFlying = true, onlyIfPendingExpired = false)
                        }
                    }
                } catch (t: Throwable) {
                    recordFailure(t)
                }
            }
            val observerThread = thread(name = "flight-stress-observer") {
                try {
                    startBarrier.await()
                    while (running.get()) {
                        val (isFlying, locoFlying, flyFlag) = s.flightStateSnapshotForTest()
                        if (isFlying != locoFlying || isFlying != flyFlag) {
                            divergence.compareAndSet(
                                null,
                                "Diverged flight state during concurrent stress: isFlying=$isFlying, " +
                                    "locomotion.isFlying=$locoFlying, controlFlags.FLY=$flyFlag",
                            )
                            break
                        }
                    }
                } catch (t: Throwable) {
                    recordFailure(t)
                }
            }

            movementThread.join()
            cameraThread.join()
            haltThread.join()
            reconcileThread.join()
            running.set(false)
            observerThread.join()

            assertNull("Worker thread threw an unexpected exception: ${failure.get()}", failure.get())
            assertNull(divergence.get(), divergence.get())

            val (isFlying, locoFlying, flyFlag) = s.flightStateSnapshotForTest()
            assertEquals("locomotion.isFlying must match isFlying after stress", isFlying, locoFlying)
            assertEquals("controlFlags.FLY must match isFlying after stress", isFlying, flyFlag)
            assertEquals("Public isFlying must match snapshot", isFlying, s.isFlying.value)
            assertEquals("Public locomotion.isFlying must match snapshot", isFlying, s.locomotion.value.isFlying)
        } finally {
            s.logout()
            sc.cancel()
        }
    }

    @Test
    fun concurrentCameraHeadingOnlyAndHaltWithClearFlightStateNeverResurrectStaleFlyFlag() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val monoMs = AtomicLong(200_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                monotonicClock = { monoMs.get() },
                // The fake monotonic clock advances 5s per round (1000s total)
                // to expire the fly-transition grace window, but the circuit
                // ping timeout and watchdog silence check share that clock:
                // under CI load a pong/ack processed a few rounds late reads
                // as >60s of silence / 3 missed pings, the watchdog declares
                // the circuit unresponsive, and the session leaves CONNECTED
                // so the final halt/ticker never transmit the no-FLY
                // AgentUpdate this test awaits. Liveness is not under test
                // here; stretch it past the total clock advance.
                silenceTimeoutMs = 3_600_000L,
                pingIntervalMs = 3_600_000L,
                pingTimeoutMs = 3_600_000L,
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val rounds = 200
                for (round in 0 until rounds) {
                    s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fast = true)
                    monoMs.addAndGet(5_000L)

                    val barrier = CyclicBarrier(3)
                    val failure = AtomicReference<Throwable?>(null)
                    val cameraThread = thread(name = "flight-race-camera-$round") {
                        try {
                            barrier.await()
                            s.setMovement(
                                forward = 0,
                                strafe = 0,
                                yaw = round * 0.05f,
                                mouselook = (round and 1) == 0,
                                cameraHeadingOnly = true,
                            )
                        } catch (t: Throwable) {
                            failure.compareAndSet(null, t)
                        }
                    }
                    val haltThread = thread(name = "flight-race-halt-$round") {
                        try {
                            barrier.await()
                            s.haltMovement()
                        } catch (t: Throwable) {
                            failure.compareAndSet(null, t)
                        }
                    }
                    val clearThread = thread(name = "flight-race-clear-$round") {
                        try {
                            barrier.await()
                            if ((round and 1) == 0) {
                                s.clearFlightState(clearPending = true)
                            } else {
                                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                            }
                        } catch (t: Throwable) {
                            failure.compareAndSet(null, t)
                        }
                    }

                    cameraThread.join()
                    haltThread.join()
                    clearThread.join()
                    assertNull("Race worker threw on round $round: ${failure.get()}", failure.get())

                    val (isFlying, locoFlying, flyFlag) = s.flightStateSnapshotForTest()
                    assertFalse("Round $round: isFlying must be false after flight clear/reconcile", isFlying)
                    assertFalse("Round $round: locomotion.isFlying must not be resurrected by haltMovement", locoFlying)
                    assertFalse("Round $round: AgentControl.FLY must not be resurrected by cameraHeadingOnly or haltMovement", flyFlag)
                }

                s.haltMovement()
                val _ = sim.awaitState(what = "AgentUpdate without FLY after concurrent flight clears") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) == 0L }
                }
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun teleportLocalPreservesFlightWhilePendingAndAfterFailureUntilArrival(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val notices = s.notices.recordIn(sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val _ = s.region.awaitState(timeoutMs = 8_000) { it != null && it.handle != 0L }
                s.setAgentPositionForTest(Vec3(120f, 120f, 60f))

                // Start flying with directional movement and active AutoPilot.
                s.setFlying(true)
                assertTrue(s.startAutoPilotTo(x = 180f, y = 180f, z = 80f, label = "Mid-Air Target"))
                s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fromAutoPilot = true)
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                assertEquals(1, s.locomotion.value.forward)

                // Initiate a same-region teleport: AutoPilot and directional motion stop, but flight stays active.
                assertTrue(s.teleportLocal(160f, 160f, 30f))
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertTrue("Pending teleport must keep isFlying true", s.isFlying.value)
                assertTrue("Pending teleport must keep locomotion.isFlying true", s.locomotion.value.isFlying)
                assertEquals(0, s.locomotion.value.forward)
                assertEquals(0, s.locomotion.value.strafe)
                assertEquals(0, s.locomotion.value.up)

                val pendingFlags = sim.awaitState(what = "hovering AgentUpdate during pending teleport") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.AT_POS) == 0L &&
                            (flags and AgentControl.UP_POS) == 0L
                    }
                }
                assertEquals(AgentControl.FLY, pendingFlags)

                // 1) Simulator rejects the teleport with TeleportFailed -> avatar must remain flying.
                sim.inject(
                    Outgoing(
                        Msg.TeleportFailed,
                        WireWriter()
                            .uuid(sim.agent)
                            .str1("Destination parcel is full")
                            .u8(0)
                            .toByteArray(),
                        reliable = true,
                    ),
                )
                val _ = notices.awaitStateValue(what = "TeleportFailed notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text.contains("full", ignoreCase = true) ||
                            it.text.contains("teleport", ignoreCase = true)
                    }
                }
                assertTrue("TeleportFailed must preserve isFlying", s.isFlying.value)
                assertTrue("TeleportFailed must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                val failedFlags = sim.awaitState(what = "AgentUpdate after TeleportFailed") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(AgentControl.FLY, failedFlags and AgentControl.FLY)

                // 2) A subsequent teleport that succeeds with TeleportLocal must clear flight on arrival.
                assertTrue(s.teleportLocal(160f, 160f, 30f))
                assertTrue("Second pending teleport must keep isFlying true until arrival", s.isFlying.value)

                val tpLocal = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(160f, 160f, 30f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal.toByteArray(), reliable = true))

                val _ = s.isFlying.awaitState(what = "isFlying false after TeleportLocal arrival") { !it }
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                val arrivedFlags = sim.awaitState(what = "post-arrival AgentUpdate with FLY cleared") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) == 0L
                    }
                }
                assertEquals(0L, arrivedFlags and AgentControl.FLY)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun teleportTimeoutAndCancelPreserveFlightState(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(
                noHttp,
                sc,
                teleportTimeoutMs = 300L,
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val _ = s.region.awaitState(timeoutMs = 8_000) { it != null && it.handle != 0L }
                s.setAgentPositionForTest(Vec3(128f, 128f, 75f))

                s.setFlying(true)
                s.setMovement(forward = 1, strafe = 0, up = 0, fly = true)
                assertTrue(s.isFlying.value)

                // 1) Teleport timeout must keep the avatar flying in place.
                s.teleportHome()
                assertNotNull(s.teleportSession.value)
                val _ = s.teleportSession.awaitState(timeoutMs = 5_000) { it?.phase == TeleportPhase.FAILED }
                assertTrue("Teleport timeout must preserve isFlying", s.isFlying.value)
                assertTrue("Teleport timeout must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                val timeoutFlags = sim.awaitState(what = "hovering AgentUpdate after timeout") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L && (flags and AgentControl.AT_POS) == 0L
                    }
                }
                assertEquals(AgentControl.FLY, timeoutFlags and AgentControl.FLY)

                // 2) Cancelling an in-flight teleport session must keep the avatar flying in place.
                s.setMovement(forward = 1, strafe = 0, up = 0, fly = true)
                s.teleportHome()
                assertNotNull(s.teleportSession.value)
                val _ = sim.awaitState(what = "second TeleportLandmarkRequest packet sent") { f ->
                    (f.packets.count { it.first == Msg.TeleportLandmarkRequest } >= 2).takeIf { it }
                }
                s.cancelTeleportSession()
                assertNull(s.teleportSession.value)
                assertTrue("cancelTeleportSession must preserve isFlying", s.isFlying.value)
                assertTrue("cancelTeleportSession must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                val cancelledFlags = sim.awaitState(what = "hovering AgentUpdate after cancel") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L && (flags and AgentControl.AT_POS) == 0L
                    }
                }
                assertEquals(AgentControl.FLY, cancelledFlags and AgentControl.FLY)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingWhileDisconnectedIsNoOpWithoutMutatingStateOrEmittingNotices(): Unit = runBlocking {
        FakeSim("OfflineFlySim").use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val notices = s.notices.recordIn(sc)
            try {
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)

                // Before connect: both setFlying(true) and setFlying(false) must be no-ops.
                s.setFlying(true)
                assertFalse("setFlying(true) while DISCONNECTED must leave isFlying false", s.isFlying.value)
                assertFalse("setFlying(true) while DISCONNECTED must leave locomotion.isFlying false", s.locomotion.value.isFlying)
                assertTrue("setFlying(true) while DISCONNECTED must not emit notices", notices.value.isEmpty())

                s.setFlying(false)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertTrue("setFlying(false) while DISCONNECTED must not emit notices", notices.value.isEmpty())

                // Connecting must not leak FLY controlFlags or pendingFlyState from offline calls.
                s.connect(login(sim.socket.localPort, sim.agent))
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                val connectedFlags = sim.awaitState(what = "initial AgentUpdate after connect") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(0L, connectedFlags and AgentControl.FLY)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)

                // Even after RLVa @fly=n is active, calling setFlying(true) after logout must not emit an RLVa error notice.
                s.setRlvaEnabled(true)
                sim.inject(rlvaOwnerSayPacket("RLVa Relay", UUID.randomUUID(), sim.agent, "@fly=n"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n active") { !s.rlva.canFly() }

                s.logout()
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                val noticeCountBeforeOffline = notices.value.size

                s.setFlying(true)
                s.setFlying(false)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                assertEquals(
                    "Disconnected setFlying must not emit seated or RLVa error notices",
                    noticeCountBeforeOffline,
                    notices.value.size,
                )
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingWhileReconnectingIsNoOpWithoutMutatingStateOrEmittingNotices(): Unit = runBlocking {
        FakeSim("ReconnectFlySim").use { sim ->
            val fakeMono = AtomicLong(1_000L)
            val sc = scope()
            val s = createTestViewerSession(
                http = noHttp,
                scope = sc,
                monotonicClock = fakeMono::get,
                reconnectProbeMs = 200L,
            )
            val notices = s.notices.recordIn(sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                assertEquals(ConnectionState.CONNECTED, s.state.value)

                // Phase 1: Grounded -> RECONNECTING -> setFlying(true) must be a no-op.
                val clientsBeforeFirst = sim.distinctClients
                sim.silent = true
                val handoverFirst = sc.launch { s.probeOrReconnectAfterHandover() }
                val _ = sim.awaitState(what = "first handover probe client") {
                    it.distinctClients.takeIf { c -> c >= clientsBeforeFirst + 1 }
                }
                fakeMono.addAndGet(250L)
                val _ = s.state.awaitState(what = "RECONNECTING (grounded)") { it == ConnectionState.RECONNECTING }
                val _ = sim.awaitState(what = "first handover retry client") {
                    it.distinctClients.takeIf { c -> c >= clientsBeforeFirst + 2 }
                }

                val noticeCountBeforePhase1 = notices.value.size
                s.setFlying(true)
                assertFalse("setFlying(true) while RECONNECTING must leave isFlying false", s.isFlying.value)
                assertFalse("setFlying(true) while RECONNECTING must leave locomotion.isFlying false", s.locomotion.value.isFlying)
                assertEquals(noticeCountBeforePhase1, notices.value.size)

                sim.silent = false
                sim.inject(Messages.completePingCheck(0))
                handoverFirst.join()
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                assertFalse(s.isFlying.value)
                assertFalse(s.locomotion.value.isFlying)
                sim.agentUpdates.clear()
                s.setMovement(forward = 0, strafe = 0)
                val recoveredGroundedFlags = sim.awaitState(what = "grounded AgentUpdate after recovery") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(0L, recoveredGroundedFlags and AgentControl.FLY)

                // Phase 2: Flying -> RECONNECTING -> setFlying(false) must be a no-op and preserve active flight.
                s.setFlying(true)
                assertTrue(s.isFlying.value)
                val _ = sim.awaitState(what = "FLY AgentUpdate before second reconnect") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) != 0L }
                }

                val clientsBeforeSecond = sim.distinctClients
                sim.silent = true
                val handoverSecond = sc.launch { s.probeOrReconnectAfterHandover() }
                val _ = sim.awaitState(what = "second handover probe client") {
                    it.distinctClients.takeIf { c -> c >= clientsBeforeSecond + 1 }
                }
                fakeMono.addAndGet(250L)
                val _ = s.state.awaitState(what = "RECONNECTING (flying)") { it == ConnectionState.RECONNECTING }
                val _ = sim.awaitState(what = "second handover retry client") {
                    it.distinctClients.takeIf { c -> c >= clientsBeforeSecond + 2 }
                }

                val noticeCountBeforePhase2 = notices.value.size
                s.setFlying(false)
                assertTrue("setFlying(false) while RECONNECTING must preserve isFlying", s.isFlying.value)
                assertTrue("setFlying(false) while RECONNECTING must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                assertEquals(noticeCountBeforePhase2, notices.value.size)

                sim.silent = false
                sim.inject(Messages.completePingCheck(0))
                handoverSecond.join()
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                assertTrue(s.isFlying.value)
                assertTrue(s.locomotion.value.isFlying)
                sim.agentUpdates.clear()
                s.setMovement(forward = 0, strafe = 0, fly = true)
                val recoveredFlyingFlags = sim.awaitState(what = "flying AgentUpdate after recovery") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)
                }
                assertEquals(AgentControl.FLY, recoveredFlyingFlags and AgentControl.FLY)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingFalseClearsVerticalControlFlagsAndLocomotionUpWhilePreservingHorizontalMovement(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // Ascending flight with horizontal fast movement active.
                s.setMovement(forward = 1, strafe = 1, up = 1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertEquals(1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "ascending flight AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_POS) != 0L &&
                            (flags and AgentControl.AT_POS) != 0L &&
                            (flags and AgentControl.LEFT_POS) != 0L
                    }
                }

                val beforeAscendStop = sim.agentUpdates.size
                s.setFlying(false)
                assertFalse("isFlying must clear on setFlying(false)", s.isFlying.value)
                assertFalse("locomotion.isFlying must clear on setFlying(false)", s.locomotion.value.isFlying)
                assertEquals("locomotion.up must reset to 0 on setFlying(false)", 0, s.locomotion.value.up)
                assertEquals("locomotion.forward must remain intact on setFlying(false)", 1, s.locomotion.value.forward)
                assertEquals("locomotion.strafe must remain intact on setFlying(false)", 1, s.locomotion.value.strafe)

                val ascendStoppedFlags = sim.awaitState(what = "AgentUpdate after ascending setFlying(false)") { f ->
                    if (f.agentUpdates.size > beforeAscendStop) {
                        controlFlagsOf(f.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(0L, ascendStoppedFlags and AgentControl.FLY)
                assertEquals(0L, ascendStoppedFlags and AgentControl.FAST_UP)
                assertEquals(0L, ascendStoppedFlags and AgentControl.UP_POS)
                assertEquals(0L, ascendStoppedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.AT_POS, ascendStoppedFlags and AgentControl.AT_POS)
                assertEquals(AgentControl.LEFT_POS, ascendStoppedFlags and AgentControl.LEFT_POS)
                assertEquals(AgentControl.FAST_AT, ascendStoppedFlags and AgentControl.FAST_AT)
                assertEquals(AgentControl.FAST_LEFT, ascendStoppedFlags and AgentControl.FAST_LEFT)

                // Descending flight with horizontal movement active.
                s.setMovement(forward = -1, strafe = -1, up = -1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertEquals(-1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "descending flight AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_NEG) != 0L
                    }
                }

                val beforeDescendStop = sim.agentUpdates.size
                s.setFlying(false)
                assertFalse(s.isFlying.value)
                assertEquals("locomotion.up must reset to 0 after descending setFlying(false)", 0, s.locomotion.value.up)
                val descendStoppedFlags = sim.awaitState(what = "AgentUpdate after descending setFlying(false)") { f ->
                    if (f.agentUpdates.size > beforeDescendStop) {
                        controlFlagsOf(f.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(0L, descendStoppedFlags and AgentControl.FLY)
                assertEquals(0L, descendStoppedFlags and AgentControl.FAST_UP)
                assertEquals(0L, descendStoppedFlags and AgentControl.UP_POS)
                assertEquals(0L, descendStoppedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.AT_NEG, descendStoppedFlags and AgentControl.AT_NEG)
                assertEquals(AgentControl.LEFT_NEG, descendStoppedFlags and AgentControl.LEFT_NEG)
                assertEquals(AgentControl.FAST_AT, descendStoppedFlags and AgentControl.FAST_AT)
                assertEquals(AgentControl.FAST_LEFT, descendStoppedFlags and AgentControl.FAST_LEFT)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun rlvaFlyRestrictionAndClearFlightStateClearVerticalFlagsAndLocomotionUp(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setRlvaEnabled(true)

                // Ascending flight with horizontal movement, then RLVa @fly=n calls clearFlightState.
                s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fast = true)
                assertEquals(1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "ascending flight AgentUpdate before @fly=n") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_POS) != 0L &&
                            (flags and AgentControl.AT_POS) != 0L
                    }
                }

                val collarId = UUID.randomUUID()
                val beforeAscendRestrict = sim.agentUpdates.size
                sim.inject(rlvaOwnerSayPacket("Collar", collarId, sim.agent, "@fly=n"))
                val _ = s.isFlying.awaitState(what = "isFlying cleared on @fly=n (up=1)") { !it }
                assertEquals("locomotion.up must reset to 0 on @fly=n", 0, s.locomotion.value.up)
                assertEquals("locomotion.forward must remain intact on @fly=n", 1, s.locomotion.value.forward)

                val ascendClearedFlags = sim.awaitState(what = "cleared vertical flags after @fly=n (up=1)") { f ->
                    if (f.agentUpdates.size > beforeAscendRestrict) {
                        controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                    } else {
                        null
                    }
                }
                assertEquals(0L, ascendClearedFlags and AgentControl.FLY)
                assertEquals(0L, ascendClearedFlags and AgentControl.FAST_UP)
                assertEquals(0L, ascendClearedFlags and AgentControl.UP_POS)
                assertEquals(0L, ascendClearedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.AT_POS, ascendClearedFlags and AgentControl.AT_POS)
                assertEquals(AgentControl.FAST_AT, ascendClearedFlags and AgentControl.FAST_AT)

                // Re-enable flying and test descending flight cleared by @fly=n.
                sim.inject(rlvaOwnerSayPacket("Collar", collarId, sim.agent, "@fly=y"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=y restored") { s.rlva.canFly() }
                s.setMovement(forward = 0, strafe = 1, up = -1, fly = true, fast = true)
                assertEquals(-1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "descending flight AgentUpdate before @fly=n") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_NEG) != 0L
                    }
                }

                val beforeDescendRestrict = sim.agentUpdates.size
                sim.inject(rlvaOwnerSayPacket("Collar", collarId, sim.agent, "@fly=n"))
                val _ = s.isFlying.awaitState(what = "isFlying cleared on @fly=n (up=-1)") { !it }
                assertEquals("locomotion.up must reset to 0 on @fly=n (up=-1)", 0, s.locomotion.value.up)
                val descendClearedFlags = sim.awaitState(what = "cleared vertical flags after @fly=n (up=-1)") { f ->
                    if (f.agentUpdates.size > beforeDescendRestrict) {
                        controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                    } else {
                        null
                    }
                }
                assertEquals(0L, descendClearedFlags and AgentControl.FLY)
                assertEquals(0L, descendClearedFlags and AgentControl.FAST_UP)
                assertEquals(0L, descendClearedFlags and AgentControl.UP_POS)
                assertEquals(0L, descendClearedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.LEFT_POS, descendClearedFlags and AgentControl.LEFT_POS)
                assertEquals(AgentControl.FAST_LEFT, descendClearedFlags and AgentControl.FAST_LEFT)

                // Edge case: clearFlightState must still zero locomotion.up when isFlying is already false.
                s.setMovement(forward = 0, strafe = 0, up = 1, fly = false)
                assertFalse(s.isFlying.value)
                assertEquals(1, s.locomotion.value.up)
                s.clearFlightState(clearPending = true)
                assertEquals("clearFlightState must reset non-zero locomotion.up even when grounded", 0, s.locomotion.value.up)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun reconcileFlightStateForcedLandingClearsVerticalFlagsAndPreservesGroundedInputs(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(40_000L)
            val s = createTestViewerSession(noHttp, sc, clock = { nowMs.get() }, monotonicClock = { nowMs.get() })
            try {
                s.connect(login(sim.socket.localPort, sim.agent))

                // Ascending flight with horizontal movement, then simulator-forced landing via reconcileFlightState.
                s.setMovement(forward = 1, strafe = 0, up = 1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertEquals(1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "ascending flight AgentUpdate before forced landing") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_POS) != 0L &&
                            (flags and AgentControl.AT_POS) != 0L
                    }
                }

                nowMs.addAndGet(4_000L)
                val beforeAscendLand = sim.agentUpdates.size
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse("isFlying must clear on forced landing", s.isFlying.value)
                assertFalse("locomotion.isFlying must clear on forced landing", s.locomotion.value.isFlying)
                assertEquals("locomotion.up must reset to 0 on forced landing", 0, s.locomotion.value.up)
                assertEquals("locomotion.forward must remain intact on forced landing", 1, s.locomotion.value.forward)

                val ascendLandedFlags = sim.awaitState(what = "heartbeat AgentUpdate after ascending forced landing") { f ->
                    if (f.agentUpdates.size > beforeAscendLand) {
                        controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                    } else {
                        null
                    }
                }
                assertEquals(0L, ascendLandedFlags and AgentControl.FLY)
                assertEquals(0L, ascendLandedFlags and AgentControl.FAST_UP)
                assertEquals(0L, ascendLandedFlags and AgentControl.UP_POS)
                assertEquals(0L, ascendLandedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.AT_POS, ascendLandedFlags and AgentControl.AT_POS)
                assertEquals(AgentControl.FAST_AT, ascendLandedFlags and AgentControl.FAST_AT)

                // Descending flight, then simulator-forced landing.
                s.setMovement(forward = 0, strafe = -1, up = -1, fly = true, fast = true)
                assertTrue(s.isFlying.value)
                assertEquals(-1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "descending flight AgentUpdate before forced landing") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.FAST_UP) != 0L &&
                            (flags and AgentControl.UP_NEG) != 0L
                    }
                }

                nowMs.addAndGet(4_000L)
                val beforeDescendLand = sim.agentUpdates.size
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertFalse(s.isFlying.value)
                assertEquals("locomotion.up must reset to 0 on descending forced landing", 0, s.locomotion.value.up)

                val descendLandedFlags = sim.awaitState(what = "heartbeat AgentUpdate after descending forced landing") { f ->
                    if (f.agentUpdates.size > beforeDescendLand) {
                        controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                    } else {
                        null
                    }
                }
                assertEquals(0L, descendLandedFlags and AgentControl.FLY)
                assertEquals(0L, descendLandedFlags and AgentControl.FAST_UP)
                assertEquals(0L, descendLandedFlags and AgentControl.UP_POS)
                assertEquals(0L, descendLandedFlags and AgentControl.UP_NEG)
                assertEquals(AgentControl.LEFT_NEG, descendLandedFlags and AgentControl.LEFT_NEG)
                assertEquals(AgentControl.FAST_LEFT, descendLandedFlags and AgentControl.FAST_LEFT)

                // Edge case: already grounded jump/crouch inputs must remain intact when reconcileFlightState(false) runs.
                s.setMovement(forward = 0, strafe = 0, up = 1, fly = false)
                assertFalse(s.isFlying.value)
                assertEquals(1, s.locomotion.value.up)
                val beforeGroundedJump = sim.agentUpdates.size
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertEquals("grounded jump locomotion.up must stay 1", 1, s.locomotion.value.up)
                val groundedJumpFlags = sim.awaitState(what = "heartbeat AgentUpdate preserving grounded UP_POS") { f ->
                    if (f.agentUpdates.size > beforeGroundedJump) {
                        controlFlagsOf(f.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(AgentControl.UP_POS, groundedJumpFlags and AgentControl.UP_POS)

                s.setMovement(forward = 0, strafe = 0, up = -1, fly = false)
                assertFalse(s.isFlying.value)
                assertEquals(-1, s.locomotion.value.up)
                val beforeGroundedCrouch = sim.agentUpdates.size
                s.reconcileFlightState(simFlying = false, onlyIfPendingExpired = false)
                assertEquals("grounded crouch locomotion.up must stay -1", -1, s.locomotion.value.up)
                val groundedCrouchFlags = sim.awaitState(what = "heartbeat AgentUpdate preserving grounded UP_NEG") { f ->
                    if (f.agentUpdates.size > beforeGroundedCrouch) {
                        controlFlagsOf(f.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(AgentControl.UP_NEG, groundedCrouchFlags and AgentControl.UP_NEG)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun setFlyingFalseCancelsAirborneAutoPilotAndClearsDirectionalFlagsWhileIdlePreservesManualMovement(): Unit = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setAgentPositionForTest(Vec3(100f, 100f, 30f))

                // Start airborne AutoPilot to an elevated distant target.
                assertTrue(s.startAutoPilotTo(160f, 100f, 45f, label = "Sky Deck"))
                assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue(s.isFlying.value)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.up)
                val _ = sim.awaitState(what = "airborne AutoPilot AgentUpdate") { f ->
                    f.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.AT_POS) != 0L &&
                            (flags and AgentControl.UP_POS) != 0L
                    }
                }
                sim.awaitCondition(what = "sprinting AutoPilot emits SetAlwaysRun(true)") {
                    alwaysRunFlags(sim) == listOf(true)
                }

                val beforeLand = sim.agentUpdates.size
                s.setFlying(false)
                assertEquals("setFlying(false) must cancel active AutoPilot", AutoPilotState.Idle, s.autoPilot.value)
                assertFalse("isFlying must clear", s.isFlying.value)
                assertFalse("locomotion.isFlying must clear", s.locomotion.value.isFlying)
                assertEquals("AutoPilot forward must be cleared", 0, s.locomotion.value.forward)
                assertEquals("AutoPilot strafe must be cleared", 0, s.locomotion.value.strafe)
                assertEquals("AutoPilot up must be cleared", 0, s.locomotion.value.up)

                sim.awaitCondition(what = "setFlying(false) syncs SetAlwaysRun(false) after sprinting AutoPilot") {
                    alwaysRunFlags(sim) == listOf(true, false)
                }

                val landedFlags = sim.awaitState(what = "AgentUpdate after setFlying(false) cancelling AutoPilot") { f ->
                    if (f.agentUpdates.size > beforeLand) {
                        controlFlagsOf(f.agentUpdates.last())
                    } else {
                        null
                    }
                }
                assertEquals(0L, landedFlags and AgentControl.FLY)
                assertEquals(0L, landedFlags and AgentControl.AT_POS)
                assertEquals(0L, landedFlags and AgentControl.UP_POS)
                assertEquals(0L, landedFlags and AgentControl.FAST_AT)

                // Subsequent stepAutoPilot ticks must not re-enable flight.
                s.stepAutoPilot()
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)

                // Persistent alwaysRun must remain enabled without emitting SetAlwaysRun(false) when setFlying(false) cancels sprinting AutoPilot.
                s.setAlwaysRun(true)
                sim.awaitCondition(what = "persistent alwaysRun emits SetAlwaysRun(true)") {
                    alwaysRunFlags(sim) == listOf(true, false, true)
                }
                assertTrue(s.startAutoPilotTo(160f, 100f, 45f, label = "Sky Deck Persistent Run"))
                assertTrue(s.isFlying.value)
                val beforePersistentLand = sim.agentUpdates.size
                s.setFlying(false)
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse(s.isFlying.value)
                assertTrue("persistent alwaysRun must stay enabled", s.alwaysRun.value)
                val _ = sim.awaitState(what = "AgentUpdate after setFlying(false) with persistent alwaysRun") { f ->
                    if (f.agentUpdates.size > beforePersistentLand) {
                        controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                    } else {
                        null
                    }
                }
                assertEquals(
                    "persistent alwaysRun must not emit SetAlwaysRun(false) on setFlying(false)",
                    listOf(true, false, true),
                    alwaysRunFlags(sim),
                )
                s.setAlwaysRun(false)
                sim.awaitCondition(what = "disabling persistent alwaysRun emits SetAlwaysRun(false)") {
                    alwaysRunFlags(sim) == listOf(true, false, true, false)
                }

                // Walk-to-sit airborne AutoPilot: setFlying(false) must clear pendingSitRequest while awaiting arrival.
                val sitTargetId = UUID(0x5170L, 1L)
                s.scene.putForTest(
                    SimObject(
                        localId = 101L,
                        fullId = sitTargetId,
                        parentId = 0L,
                        pcode = PCode.PRIM,
                        position = Vec3(160f, 100f, 45f),
                        scale = Vec3(1f, 1f, 1f),
                        rotation = Quat.IDENTITY,
                    ),
                )
                assertTrue("sitOn must create pendingSitRequest before walk-to-sit response", s.sitOn(sitTargetId))
                s.onAvatarSitResponseForTest(
                    Incoming.AvatarSitResponse(
                        targetId = sitTargetId,
                        autoPilot = true,
                        sitPosition = Vec3.ZERO,
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = Vec3.ZERO,
                        cameraAtOffset = Vec3.ZERO,
                        forceMouselook = false,
                    ),
                )
                assertTrue("walk-to-sit response must set pendingSitRequest", s.hasPendingSitRequestForTest())
                assertTrue("walk-to-sit response must start airborne AutoPilot", s.autoPilot.value is AutoPilotState.WalkingTo)
                assertTrue("elevated walk-to-sit must enable flying", s.isFlying.value)
                sim.awaitCondition(what = "walk-to-sit sprinting AutoPilot emits SetAlwaysRun(true)") {
                    alwaysRunFlags(sim) == listOf(true, false, true, false, true)
                }
                s.setFlying(false)
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                assertFalse("setFlying(false) must clear pendingSitRequest when awaitingAutoPilotArrival", s.hasPendingSitRequestForTest())
                assertFalse(s.isFlying.value)
                sim.awaitCondition(what = "setFlying(false) cancelling walk-to-sit emits SetAlwaysRun(false)") {
                    alwaysRunFlags(sim) == listOf(true, false, true, false, true, false)
                }

                // Sanity check: while AutoPilot is Idle, setFlying(false) still preserves manual horizontal movement.
                s.setMovement(forward = 1, strafe = 1, up = 1, fly = true)
                assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                s.setFlying(false)
                assertFalse(s.isFlying.value)
                assertEquals(0, s.locomotion.value.up)
                assertEquals(1, s.locomotion.value.forward)
                assertEquals(1, s.locomotion.value.strafe)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun typingWithCustomAoPreservesPhysicsPostureAirborneGroundSitAndAoSlots() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val customAoUuid = UUID.randomUUID()
            val customTypingUuid = UUID.randomUUID()
            val groundPlane = Vec4(0f, 0f, 1f, -20.0f)
            try {
                s.typingAnimationOverrideProvider = { customTypingUuid }
                s.connect(login(sim.socket.localPort, sim.agent))

                // 1. Falling while typing with built-in TYPE_ANIM_ID + custom AO keeps FALL posture and blocks ground-sit.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 40f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                        velocity = Vec3(0f, 0f, -4.5f),
                        acceleration = Vec3(0f, 0f, -9.8f),
                        collisionPlane = Vec4.ZERO,
                    ),
                )
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid, AvatarAnimations.TYPE_ANIM_ID))
                val _ = s.locomotion.awaitState(what = "falling + typing with custom AO") {
                    it.isFalling && it.isTyping
                }
                assertTrue("Airborne falling while typing must block ground-sit", s.isAirborneForGroundSit())
                assertEquals(AoSlot.FALL, s.locomotion.value.detectSlot())

                // 2. Avatar object update reconciliation (followOwnAvatar) continues while typing is active:
                //    transitioning to grounded clears isFalling while keeping isTyping = true.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 21.0f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                        velocity = Vec3.ZERO,
                        acceleration = Vec3.ZERO,
                        collisionPlane = groundPlane,
                    ),
                )
                s.followOwnAvatar()
                assertFalse("Landing while typing must clear isFalling via followOwnAvatar", s.locomotion.value.isFalling)
                assertTrue("Landing while typing must keep isTyping true", s.locomotion.value.isTyping)
                assertFalse("Grounded avatar must allow ground-sit", s.isAirborneForGroundSit())

                // 3. Jumping while typing with customTypingUuid + custom AO keeps JUMP posture and blocks ground-sit.
                s.setMovement(forward = 0, strafe = 0, up = 1)
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 22.5f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                        velocity = Vec3(0f, 0f, 3.0f),
                        acceleration = Vec3.ZERO,
                        collisionPlane = Vec4.ZERO,
                    ),
                )
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid, customTypingUuid))
                val _ = s.locomotion.awaitState(what = "jumping + custom typing with custom AO") {
                    it.isJumping && it.isTyping
                }
                assertTrue("Airborne jumping while typing must block ground-sit", s.isAirborneForGroundSit())
                assertEquals(AoSlot.JUMP, s.locomotion.value.detectSlot())

                // 4. Crouching and crouch-walking while typing with custom AO.
                s.scene.putForTest(
                    SimObject(
                        localId = 41L,
                        fullId = sim.agent,
                        parentId = 0L,
                        pcode = PCode.AVATAR,
                        position = Vec3(128f, 128f, 21.0f),
                        scale = Vec3(0.5f, 0.5f, 1.8f),
                        rotation = Quat.IDENTITY,
                        velocity = Vec3.ZERO,
                        acceleration = Vec3.ZERO,
                        collisionPlane = groundPlane,
                    ),
                )
                s.setMovement(forward = 0, strafe = 0, up = -1)
                s.followOwnAvatar()
                assertTrue("Crouching while typing must stay true", s.locomotion.value.isCrouching)
                assertTrue("Typing while crouching must stay true", s.locomotion.value.isTyping)
                assertEquals(AoSlot.CROUCH, s.locomotion.value.detectSlot())

                s.setMovement(forward = 1, strafe = 0, up = -1)
                s.followOwnAvatar()
                assertTrue("Crouch-walking while typing must stay true", s.locomotion.value.isCrouchWalking)
                assertTrue("Typing while crouch-walking must stay true", s.locomotion.value.isTyping)
                assertEquals(AoSlot.CROUCH_WALK, s.locomotion.value.detectSlot())

                // 5. Stopping typing while standing with custom AO clears isTyping.
                s.setMovement(forward = 0, strafe = 0, up = 0)
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid))
                val _ = s.locomotion.awaitState(what = "typing cleared when standing with custom AO") {
                    !it.isTyping && !it.isCrouching && !it.isCrouchWalking
                }

                // 6. Flying and seated states with custom AO preserve and clear isTyping.
                s.setFlying(true)
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid, AvatarAnimations.TYPE_ANIM_ID))
                val _ = s.locomotion.awaitState(what = "flying + typing with custom AO") {
                    it.isFlying && it.isTyping
                }
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid))
                val _ = s.locomotion.awaitState(what = "flying typing cleared with custom AO") {
                    it.isFlying && !it.isTyping
                }
                s.setFlying(false)

                assertTrue(s.sitOnGround())
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid, customTypingUuid))
                val _ = s.locomotion.awaitState(what = "seated + custom typing with custom AO") {
                    it.isGroundSitting && it.isTyping
                }
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid))
                val _ = s.locomotion.awaitState(what = "seated typing cleared with custom AO") {
                    it.isGroundSitting && !it.isTyping
                }
                assertTrue(s.standUp())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun typingWithoutPhysicsSignalPreservesPriorPostureAndAppliesTypingFlag() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val s = createTestViewerSession(noHttp, sc)
            val crouchUuid = UUID.fromString("201f3fdf-cb1f-dbec-201f-7333e328ae7c")
            val customAoUuid = UUID.randomUUID()
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                // Establish prior crouching posture with no avatar SimObject (no physics signal yet).
                sim.inject(avatarAnimationPacket(sim.agent, crouchUuid))
                val _ = s.locomotion.awaitState(what = "initial crouching") { it.isCrouching && !it.isTyping }

                // Custom AO + typing packet with no physics signal must keep isCrouching and set isTyping = true.
                sim.inject(avatarAnimationPacket(sim.agent, customAoUuid, AvatarAnimations.TYPE_ANIM_ID))
                val _ = s.locomotion.awaitState(what = "typing applied without physics signal") {
                    it.isCrouching && it.isTyping
                }
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun alwaysFlyAfterTeleportEngagesOnLocalTeleportRespectsRlvaSilentlyAndReconcilesNoFlyParcels() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(10_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                clock = { nowMs.get() },
                monotonicClock = { nowMs.get() },
            )
            val notices = mutableListOf<ViewerNotice>()
            val noticeCollector = sc.launch { s.notices.collect { notices += it } }
            try {
                s.setAlwaysFlyAfterTeleport(true)
                s.connect(login(sim.socket.localPort, sim.agent))
                // Initial login must NOT auto-fly even when alwaysFlyAfterTeleport is enabled.
                assertFalse("Initial login must not engage flight", s.isFlying.value)
                assertFalse("Initial login locomotion.isFlying must remain false", s.locomotion.value.isFlying)

                // 1. Local teleport engages flight and emits AgentControl.FLY in AgentUpdate.
                sim.agentUpdates.clear()
                val tpLocal1 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(140f, 140f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal1.toByteArray(), reliable = true))
                val _ = s.isFlying.awaitState(what = "isFlying true after TeleportLocal") { it }
                assertTrue("locomotion.isFlying must be true after TeleportLocal", s.locomotion.value.isFlying)
                val flyFlags = sim.awaitState(what = "AgentUpdate with FLY after TeleportLocal") { f ->
                    f.agentUpdates.map(::controlFlagsOf).firstOrNull { (it and AgentControl.FLY) != 0L }
                }
                assertTrue("AgentControl.FLY must be set on local teleport arrival", (flyFlags and AgentControl.FLY) != 0L)

                // 2. No-fly parcel reconciliation: within grace window, grounded AvatarAnimation is ignored;
                // after FLY_TRANSITION_GRACE_MS elapses, simulator AvatarAnimation clears flight cleanly.
                val standUuid = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                delay(80)
                assertTrue("Flight must remain active during FLY_TRANSITION_GRACE_MS", s.isFlying.value)

                nowMs.addAndGet(FLY_TRANSITION_GRACE_MS + 100L)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.isFlying.awaitState(what = "isFlying false after grace window on no-fly parcel") { !it }
                assertFalse("No-fly parcel reconciliation must clear isFlying", s.isFlying.value)

                // 3. RLVa @fly=n skips flight silently on TeleportLocal without emitting an Error notice.
                notices.clear()
                s.setRlvaEnabled(true)
                sim.inject(rlvaOwnerSayPacket("RLVa Relay", UUID.randomUUID(), sim.agent, "@fly=n"))
                val _ = s.rlvaRestrictions.awaitState(what = "RLVa @fly=n active") { !s.rlva.canFly() }
                assertFalse(s.rlva.canFly())

                val tpLocal2 = WireWriter()
                    .uuid(sim.agent)
                    .u32(0)
                    .vec3(150f, 150f, 25f)
                    .vec3(1f, 0f, 0f)
                    .u32(0)
                sim.inject(Outgoing(Msg.TeleportLocal, tpLocal2.toByteArray(), reliable = true))
                val _ = s.agentPosition.awaitState(what = "position updated to (150, 150, 25)") {
                    it != null && kotlin.math.abs(it.x - 150f) < 0.5f
                }
                delay(80)
                assertFalse("RLVa @fly=n must prevent auto-fly on TeleportLocal", s.isFlying.value)
                assertTrue(
                    "RLVa @fly=n auto-fly skip must be silent (no Error notice)",
                    notices.none { it is ViewerNotice.Error },
                )
            } finally {
                noticeCollector.cancel()
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun regionCrossingResetReArmsFlightTransitionGraceAgainstTransientStandAnimation() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val nowMs = AtomicLong(10_000L)
            val s = createTestViewerSession(
                noHttp,
                sc,
                clock = { nowMs.get() },
                monotonicClock = { nowMs.get() },
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                s.setFlying(true)
                assertTrue("Flight should be active prior to crossing", s.isFlying.value)

                // Expire the initial setFlying() grace window before the border crossing occurs.
                nowMs.addAndGet(FLY_TRANSITION_GRACE_MS + 5_000L)

                // Simulate CrossedRegion handoff reset (clearFlight = false, clearSeatedState = false).
                s.resetNavigationAndSitState(clearFlight = false, clearSeatedState = false)
                assertTrue("resetNavigationAndSitState(clearFlight=false) must preserve isFlying", s.isFlying.value)

                // A transient grounded STAND_ID animation arriving during destination settlement
                // must be ignored while the re-armed crossing grace window is active.
                val standUuid = AvatarAnimations.STAND_ID
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                delay(80)
                assertTrue(
                    "Flight must remain active during re-armed CrossedRegion grace window despite transient STAND_ID",
                    s.isFlying.value,
                )

                // Once the re-armed grace window expires, an authoritative destination STAND_ID clears flight.
                nowMs.addAndGet(FLY_TRANSITION_GRACE_MS + 100L)
                sim.inject(avatarAnimationPacket(sim.agent, standUuid))
                val _ = s.isFlying.awaitState(what = "isFlying false after re-armed crossing grace expires") { !it }
                assertFalse("Authoritative STAND_ID after crossing grace must clear isFlying", s.isFlying.value)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }
}
