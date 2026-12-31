package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PhysicsLocomotionResolver
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.Vec4
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.LslBridgeConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Verifies physics- and parcel-aware locomotion reconciliation in [ViewerSession] /
 * [ViewerSessionAutopilotMovementHandler] when a scripted HUD AO replaces built-in animation UUIDs.
 */
class SessionPhysicsLocomotionReconciliationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private inline fun <T> withTestScope(block: (CoroutineScope) -> T): T {
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        return try {
            block(sc)
        } finally {
            sc.cancel()
            dispatcher.close()
        }
    }

    private fun login(port: Int, agent: UUID, seed: String = "") = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 88,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Physics",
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

    private fun registerSelfAvatar(
        session: ViewerSession,
        agentId: UUID,
        localId: Long = 1001L,
        pos: Vec3 = Vec3(128f, 128f, 25f),
    ) {
        val _ = session.scene.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = localId,
                        fullId = agentId,
                        pcode = PCode.AVATAR,
                        position = pos,
                    ),
                ),
            ),
        )
    }

    private fun updateSelfPhysics(
        session: ViewerSession,
        localId: Long = 1001L,
        pos: Vec3,
        velocity: Vec3 = Vec3.ZERO,
        acceleration: Vec3 = Vec3.ZERO,
        collisionPlane: Vec4,
    ) {
        val _ = session.scene.process(
            Received(
                Msg.ImprovedTerseObjectUpdate,
                ObjectPackets.terse(
                    localId = localId,
                    pos = pos,
                    avatar = true,
                    velocity = velocity,
                    acceleration = acceleration,
                    collisionPlane = collisionPlane,
                ),
            ),
        )
    }

    @Test
    fun navigationHandoffDiscardsPreviousRegionDebounceWithoutClearingPreservedFlight() {
        withTestScope { sc ->
            val session = createTestViewerSession(noHttp, sc)
            val history = session.localLocomotionHysteresis
            session._isFlying.value = true
            history.groundContactSinceMs = 100L
            history.airborneSinceMs = 100L
            history.flightDropSinceMs = 100L
            history.postureFallSinceMs = 100L
            history.noFlySinceMs = 100L
            history.wasFalling = true
            history.wasJumping = true
            // enterSimulator calls this on all handoffs, including crossings that
            // deliberately retain the avatar's flight and seated state.
            session.resetNavigationAndSitState(clearFlight = false, clearSeatedState = false)
            assertTrue(session.isFlying.value)
            assertEquals(0L, history.groundContactSinceMs)
            assertEquals(0L, history.airborneSinceMs)
            assertEquals(0L, history.flightDropSinceMs)
            assertEquals(0L, history.postureFallSinceMs)
            assertEquals(0L, history.noFlySinceMs)
            assertFalse(history.wasFalling)
            assertFalse(history.wasJumping)
        }
    }

    @Test
    fun landingOnValidCollisionPlaneWithCustomAoClearsFlightAllowsGroundSitAndUpdatesLslBridge() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { sc ->
                val monoMs = AtomicLong(10_000L)
                val s = createTestViewerSession(
                    noHttp,
                    sc,
                    monotonicClock = { monoMs.get() },
                )
                val customAoFly = UUID.randomUUID()
                val customAoStand = UUID.randomUUID()
                try {
                    s.connect(login(sim.socket.localPort, sim.agent))
                    registerSelfAvatar(s, sim.agent, pos = Vec3(128f, 128f, 1500f))

                    // Enable LSL bridge Flight Assist and simulate connected bridge at high altitude.
                    s.lslBridge.updateConfig(LslBridgeConfig(enabled = true, flightAssistEnabled = true))
                    val _ = s.lslBridge.handleOwnerSay(
                        sourceId = UUID.randomUUID(),
                        fromName = "#Firestorm LSL Bridge v2.27",
                        ownerId = sim.agent,
                        message = "<bridgeVer>2.27</bridgeVer>",
                    )

                    // Start flying with a custom HUD AO animation (no built-in FLY UUID).
                    sim.inject(avatarAnimationPacket(sim.agent, customAoFly))
                    val _ = s._selfActiveAnimations.awaitState(what = "custom AO fly anim") { customAoFly in it }
                    s.setFlying(true)
                    assertTrue(s.isFlying.value)
                    assertTrue(s.isAirborneForGroundSit())
                    assertEquals(AoSlot.HOVER, s.locomotion.value.detectSlot())

                    // Confirm airborne flight via zero collisionPlane at sky platform altitude.
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 1500f),
                        velocity = Vec3(0f, 0f, 0f),
                        collisionPlane = Vec4.ZERO,
                    )
                    s.followOwnAvatar()
                    monoMs.addAndGet(PhysicsLocomotionResolver.AIRBORNE_CONFIRM_DEBOUNCE_MS + 50L)
                    s.followOwnAvatar()
                    assertTrue("Flight should remain active while airborne", s.isFlying.value)
                    val _ = s.lslBridgeStatus.awaitState(what = "LSL bridge flight assist active at 1500m while flying") {
                        it.flightAssistBoostActive
                    }

                    // Touch down onto a sky platform collisionPlane at Z=1499.0 with custom stand AO.
                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand))
                    val _ = s._selfActiveAnimations.awaitState(what = "custom AO stand anim") { customAoStand in it }
                    val platformPlane = Vec4(0f, 0f, 1f, -1499.0f)
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 1500.1f),
                        velocity = Vec3.ZERO,
                        collisionPlane = platformPlane,
                    )
                    s.followOwnAvatar()
                    // Still within debounce window -> flight has not cleared yet.
                    assertTrue("Single-tick ground touch must respect debounce", s.isFlying.value)

                    // Advance past GROUND_CONTACT_DEBOUNCE_MS with slight position delta so onAltitudeChanged fires.
                    monoMs.addAndGet(PhysicsLocomotionResolver.GROUND_CONTACT_DEBOUNCE_MS + 50L)
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 1500.0f),
                        velocity = Vec3.ZERO,
                        collisionPlane = platformPlane,
                    )
                    s.followOwnAvatar()

                    assertFalse("Flight must clear after sustained ground contact", s.isFlying.value)
                    assertFalse("Locomotion isFlying must clear", s.locomotion.value.isFlying)
                    assertFalse("Ground sit must be allowed after landing with custom AO", s.isAirborneForGroundSit())
                    assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())
                    val _ = s.lslBridgeStatus.awaitState(what = "LSL bridge flight assist deactivated on landing") {
                        !it.flightAssistBoostActive
                    }

                    // Verify AgentControl.FLY is cleared in outgoing AgentUpdate.
                    val updatesBeforeSend = sim.agentUpdates.size
                    s.sendAgentUpdate()
                    val clearedFlags = sim.awaitState(what = "AgentUpdate with FLY cleared after landing") { f ->
                        if (f.agentUpdates.size > updatesBeforeSend) {
                            controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                        } else {
                            null
                        }
                    }
                    assertEquals(0L, clearedFlags and AgentControl.FLY)
                } finally {
                    s.logout()
                }
            }
        }
    }

    @Test
    fun enteringNoFlyParcelWithCustomAoClearsFlightAndControlFlags() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { sc ->
                val eq = ScriptedEventQueue()
                val monoMs = AtomicLong(20_000L)
                val http = FakeHttp { url, _ ->
                    when {
                        url == "https://caps.test/seed" -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                        )

                        url.endsWith("/eq") -> eq.pollResponse()

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val s = createTestViewerSession(
                    http,
                    sc,
                    monotonicClock = { monoMs.get() },
                )
                val customAoFly = UUID.randomUUID()
                try {
                    s.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                    registerSelfAvatar(s, sim.agent, pos = Vec3(128f, 128f, 35f))
                    sim.inject(avatarAnimationPacket(sim.agent, customAoFly))
                    val _ = s._selfActiveAnimations.awaitState(what = "custom AO fly anim") { customAoFly in it }

                    // Start flying and confirm airborne.
                    s.setFlying(true)
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 35f),
                        velocity = Vec3(0f, 0f, 0f),
                        collisionPlane = Vec4.ZERO,
                    )
                    s.followOwnAvatar()
                    monoMs.addAndGet(PhysicsLocomotionResolver.AIRBORNE_CONFIRM_DEBOUNCE_MS + 50L)
                    s.followOwnAvatar()
                    assertTrue(s.isFlying.value)

                    // Cross into a no-fly parcel (ParcelFlags.ALLOW_FLY cleared = 0L) and simulator drops avatar into fall.
                    eq.enqueue(
                        mapOf(
                            "message" to "ParcelProperties",
                            "body" to mapOf(
                                "ParcelData" to listOf(
                                    mapOf(
                                        "LocalID" to 42,
                                        "Name" to "No-Fly Zone",
                                        "ParcelFlags" to 0L,
                                    ),
                                ),
                            ),
                        ),
                    )
                    val _ = s.parcelAllowsFly.awaitState(what = "parcelAllowsFly false") { !it }

                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 32f),
                        velocity = Vec3(0f, 0f, -3.5f),
                        acceleration = Vec3(0f, 0f, -9.8f),
                        collisionPlane = Vec4.ZERO,
                    )
                    s.followOwnAvatar()
                    monoMs.addAndGet(PhysicsLocomotionResolver.FALL_DEBOUNCE_MS + 50L)
                    s.followOwnAvatar()

                    assertFalse("Flight must clear when simulator drops AO-wearing avatar in no-fly parcel", s.isFlying.value)
                    assertFalse(s.locomotion.value.isFlying)
                    assertTrue("Falling posture should be derived while descending", s.locomotion.value.isFalling)
                    assertEquals(AoSlot.FALL, s.locomotion.value.detectSlot())

                    // Land on terrain -> falling clears and ground-sit becomes allowed.
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 21f),
                        velocity = Vec3.ZERO,
                        acceleration = Vec3.ZERO,
                        collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
                    )
                    s.followOwnAvatar()
                    assertFalse(s.locomotion.value.isFalling)
                    assertFalse(s.isAirborneForGroundSit())
                    assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                    val updatesBeforeSend = sim.agentUpdates.size
                    s.sendAgentUpdate()
                    val clearedFlags = sim.awaitState(what = "AgentUpdate with FLY cleared after no-fly drop") { f ->
                        if (f.agentUpdates.size > updatesBeforeSend) {
                            controlFlagsOf(f.agentUpdates.last()).takeIf { (it and AgentControl.FLY) == 0L }
                        } else {
                            null
                        }
                    }
                    assertEquals(0L, clearedFlags and AgentControl.FLY)
                } finally {
                    eq.close()
                    s.logout()
                }
            }
        }
    }

    @Test
    fun customAoClearsStalePostureFlagsAndDerivesCrouchFromLocalInput() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { sc ->
                val monoMs = AtomicLong(30_000L)
                val s = createTestViewerSession(
                    noHttp,
                    sc,
                    monotonicClock = { monoMs.get() },
                )
                val builtInFall = UUID.fromString("666307d9-a860-572d-6fd4-c3ab8865c094")
                val customAoStand = UUID.randomUUID()
                try {
                    s.connect(login(sim.socket.localPort, sim.agent))
                    registerSelfAvatar(s, sim.agent, pos = Vec3(128f, 128f, 21f))

                    // Set stale isFalling via built-in FALL UUID.
                    sim.inject(avatarAnimationPacket(sim.agent, builtInFall))
                    val _ = s.locomotion.awaitState(what = "stale isFalling set") { it.isFalling }

                    // Switch to custom AO UUID while grounded on a valid collisionPlane.
                    updateSelfPhysics(
                        session = s,
                        pos = Vec3(128f, 128f, 21f),
                        velocity = Vec3.ZERO,
                        collisionPlane = Vec4(0f, 0f, 1f, -20.0f),
                    )
                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand))
                    val _ = s.locomotion.awaitState(what = "stale isFalling cleared by grounded physics") { !it.isFalling }
                    assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())

                    // Local crouch input (up = -1) derives isCrouching and isCrouchWalking with custom AO.
                    s.setMovement(forward = 0, strafe = 0, up = -1)
                    s.followOwnAvatar()
                    assertTrue(s.locomotion.value.isCrouching)
                    assertFalse(s.locomotion.value.isCrouchWalking)
                    assertEquals(AoSlot.CROUCH, s.locomotion.value.detectSlot())

                    s.setMovement(forward = 1, strafe = 0, up = -1)
                    s.followOwnAvatar()
                    assertTrue(s.locomotion.value.isCrouchWalking)
                    assertFalse(s.locomotion.value.isCrouching)
                    assertEquals(AoSlot.CROUCH_WALK, s.locomotion.value.detectSlot())

                    // Releasing crouch clears crouch flags cleanly.
                    s.setMovement(forward = 0, strafe = 0, up = 0)
                    s.followOwnAvatar()
                    assertFalse(s.locomotion.value.isCrouching)
                    assertFalse(s.locomotion.value.isCrouchWalking)
                    assertEquals(AoSlot.STAND, s.locomotion.value.detectSlot())
                } finally {
                    s.logout()
                }
            }
        }
    }

    @Test
    fun customAoNullPostureUpdatesTypingDirectlyFromPacket() = runBlocking {
        FakeSim().use { sim ->
            withTestScope { sc ->
                val customTypingAnim = UUID.randomUUID()
                val s = createTestViewerSession(noHttp, sc)
                s.typingAnimationOverrideProvider = { customTypingAnim }
                val customAoStand = UUID.randomUUID()
                try {
                    s.connect(login(sim.socket.localPort, sim.agent))
                    // Register avatar without collisionPlane or motion so resolveLocalPosture returns null.
                    registerSelfAvatar(s, sim.agent, pos = Vec3(128f, 128f, 25f))

                    // Built-in typing UUID sets isTyping = true while posture is null.
                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand, AvatarAnimations.TYPE_ANIM_ID))
                    val _ = s.locomotion.awaitState(what = "typing active with custom AO and null posture") { it.isTyping }

                    // Subsequent custom-AO packet without typing UUID must clear isTyping back to false.
                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand))
                    val _ = s.locomotion.awaitState(what = "typing cleared with custom AO and null posture") { !it.isTyping }

                    // Custom typing override UUID also transitions true -> false when posture is null.
                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand, customTypingAnim))
                    val _ = s.locomotion.awaitState(what = "custom typing active with null posture") { it.isTyping }

                    sim.inject(avatarAnimationPacket(sim.agent, customAoStand))
                    val _ = s.locomotion.awaitState(what = "custom typing cleared with null posture") { !it.isTyping }
                } finally {
                    s.logout()
                }
            }
        }
    }

    @Test
    fun clearReconciledPostureResetsTypingFlag() {
        withTestScope { sc ->
            val session = createTestViewerSession(noHttp, sc)
            session._locomotion.value = session._locomotion.value.copy(isTyping = true)
            assertTrue(session.locomotion.value.isTyping)

            session.clearReconciledPosture()
            assertFalse("clearReconciledPosture must reset isTyping", session.locomotion.value.isTyping)

            session._locomotion.value = session._locomotion.value.copy(isTyping = true)
            session.resetNavigationAndSitState(clearFlight = true, clearSeatedState = false)
            assertFalse(
                "resetNavigationAndSitState(clearFlight = true) must reset isTyping",
                session.locomotion.value.isTyping,
            )
        }
    }
}
