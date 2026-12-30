package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.LookAtTargetType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * End-to-end verification of `ViewerSession.sitOnGround()`, animation-backed ground-sit tracking
 * via `AvatarAnimations.SIT_GROUND_IDS`, `AoSlot.GROUND_SIT` activation, `standUp()` latch
 * persistence until ground-sit animations clear, and RLVa `@sit`/`@unsit` enforcement.
 */
class GroundSitTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun groundSitAnimationTrackingStandUpLatchAndRlvaGates() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "ground-sit-test"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val selfAgentId = UUID.fromString(login.agentId)
                val avatarObj = session.scene.awaitObject(40L)
                assertEquals(0L, avatarObj.parentId)

                // 1. RLVa @sit=n blocks sitOnGround() without sending SIT_ON_GROUND.
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                session.rlva.processCommand(controllerId, "Restrictor", "@sit=n")
                assertFalse("RLVa @sit=n must block sitOnGround()", session.sitOnGround())
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                assertEquals(0, grid.sitOnGroundCount.get())

                // Clear @sit=n and sit on ground.
                session.rlva.processCommand(controllerId, "Restrictor", "@sit=y")
                assertTrue(session.sitOnGround())
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                assertTrue(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.GROUND_SIT, session.locomotion.value.detectSlot())

                // Simulator receives AgentControl.SIT_ON_GROUND and replies with SIT_GROUND animation on unparented avatar.
                grid.awaitCondition(what = "SIT_ON_GROUND received by grid") {
                    it.sitOnGroundCount.get() >= 1 &&
                        it.controlFlagsReceived.any { flags -> (flags and AgentControl.SIT_ON_GROUND) != 0L }
                }
                val _ = session.scene.awaitSceneValue(what = "ground-sit animation in scene") {
                    val anims = it.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }

                // Movement tick with unparented avatar must keep seated + ground-sitting + AoSlot.GROUND_SIT.
                session.setMovement(forward = 0, strafe = 0)
                assertEquals(0L, session.scene.get(40L)?.parentId)
                assertTrue("Ground-seated unparented avatar must stay seated", session.isSeated.value)
                assertTrue("Ground-seated avatar must stay ground-sitting", session.isGroundSitting.value)
                assertTrue(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.GROUND_SIT, session.locomotion.value.detectSlot())

                // 2. RLVa @unsit=n blocks standUp() and sitOnGround() while seated.
                val notices = session.notices.recordIn(scope)
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=n")
                assertFalse("RLVa @unsit=n must block sitOnGround() while seated", session.sitOnGround())
                val _ = notices.awaitStateValue(what = "RLVa unsit error notice on sitOnGround()") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Standing up is restricted by RLVa"
                    }
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)

                assertFalse("RLVa @unsit=n must block standUp() from ground sit", session.standUp())
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=y")

                // 3. Standing up maintains AgentControl.STAND_UP while simulator still holds SIT_GROUND animation.
                grid.holdGroundSitOnStandUp = true
                val standCountBefore = grid.standUpCount.get()
                assertTrue(session.standUp())
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                grid.awaitCondition(what = "repeated STAND_UP while ground-sit animation still active") {
                    it.standUpCount.get() >= standCountBefore + 2
                }

                // Once simulator clears ground-sit animation, avatar stays standing cleanly.
                grid.holdGroundSitOnStandUp = false
                grid.groundSeated = false
                grid.sendAvatarAnimations(emptyList())
                val _ = session.scene.awaitSceneValue(what = "ground-sit animation cleared") {
                    val anims = it.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (!AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.locomotion.value.isGroundSitting)
                assertEquals(AoSlot.STAND, session.locomotion.value.detectSlot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun unconfirmedSitOnGroundLatchUsesMonotonicClockAndReturnsToIdleInForegroundAndBackground() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val wallClock = java.util.concurrent.atomic.AtomicLong(1_700_000_000_000L)
            val monoClock = java.util.concurrent.atomic.AtomicLong(10_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Mono", "pw", deviceId = "ground-mono"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    clock = wallClock::get,
                    monotonicClock = monoClock::get,
                    backgroundPauseDelayMs = 100L,
                    foregroundIdleUpdateIntervalMs = 1_000L,
                    backgroundIdleUpdateIntervalMs = 2_000L,
                )
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = session.scene.awaitObject(40L)
                assertEquals(1_000L, session.agentUpdateDelayMs())

                // Suppress ground-sit confirmation so sitOnGround() remains unconfirmed.
                grid.ignoreSitOnGround = true
                assertTrue(session.sitOnGround())
                assertEquals("Ground-sit latch must keep active 100ms cadence", 100L, session.agentUpdateDelayMs())

                // Wall-clock jump backward must not affect the 600ms monotonic latch window.
                wallClock.addAndGet(-60_000L)
                monoClock.addAndGet(599L)
                assertEquals(100L, session.agentUpdateDelayMs())

                // Advancing monotonic clock to 600ms returns to 1000ms foreground idle cadence.
                monoClock.addAndGet(1L)
                assertEquals(
                    "Foreground idle 1000ms must resume after 600ms monotonic latch expires",
                    1_000L,
                    session.agentUpdateDelayMs(),
                )

                // Enter background paused state (2000ms idle cadence) and verify unconfirmed sitOnGround()
                // returns to 2000ms both on monotonic latch expiry and on pendingSitUntilMs timeout.
                session.setForeground(false)
                monoClock.addAndGet(100L)
                val _ = session.agentPaused.awaitState(what = "session enters background paused state") {
                    it && session.agentUpdateDelayMs() == 2_000L
                }

                assertTrue(session.sitOnGround())
                assertEquals(100L, session.agentUpdateDelayMs())

                // Wall-clock jumps alone must not expire pendingSitUntilMs; advance monotonic clock past
                // SIT_TRANSITION_GRACE_MS so followOwnAvatar() timeout branch clears sitOnGroundLatchUntilMs.
                wallClock.addAndGet(3_500L)
                monoClock.addAndGet(50L)
                assertEquals(100L, session.agentUpdateDelayMs())

                monoClock.addAndGet(3_000L)
                // Await both flows: followOwnAvatar() clears the latch, then isSeated, then
                // isGroundSitting, so awaiting isSeated alone can evaluate the predicate while
                // ground-sitting is still true and never re-evaluate it afterwards, because
                // StateFlow conflates the unchanged isSeated=false on later loop cycles.
                val seatedAndGround = combine(session.isSeated, session.isGroundSitting) { seated, ground ->
                    seated to ground
                }
                val _ = seatedAndGround.awaitFirst(
                    what = "background idle 2000ms restored after ground-sit timeout",
                ) { (seated, ground) ->
                    !seated &&
                        !ground &&
                        session.sitOnGroundLatchUntilMs == 0L &&
                        session.agentUpdateDelayMs() == 2_000L
                }
                assertFalse("Avatar reverts to standing after unconfirmed ground-sit timeout", session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                // Also verify monotonic 600ms expiry alone restores 2000ms in background paused mode.
                assertTrue(session.sitOnGround())
                assertEquals(100L, session.agentUpdateDelayMs())
                monoClock.addAndGet(600L)
                assertEquals(2_000L, session.agentUpdateDelayMs())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnGroundReturnsFalseWhenDisconnectedOrReconnecting() = runBlocking {
        val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val scope = liveIoTestScope()
        val sim = FakeSim("GroundSitReconnectSim")
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val recovery = ErrorRecoveryManager(monitor, scope)
        val session = createTestViewerSession(
            http = noHttp,
            scope = scope,
            silenceTimeoutMs = 250L,
            watchdogIntervalMs = 50L,
            networkMonitor = monitor,
            errorRecoveryManager = recovery,
            reconnectProbeMs = 2_000L,
        )
        try {
            // 1. Disconnected before login: must return false without throwing.
            assertEquals(ConnectionState.DISCONNECTED, session.state.value)
            assertFalse("sitOnGround() must return false when disconnected", session.sitOnGround())
            assertFalse(session.isSeated.value)
            assertFalse(session.isGroundSitting.value)

            // 2. Connect, then drop simulator so session enters RECONNECTING.
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 101,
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
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            sim.close()

            val _ = session.state.awaitState(timeoutMs = 5_000L, what = "RECONNECTING state") {
                it == ConnectionState.RECONNECTING
            }
            assertFalse("sitOnGround() must return false when reconnecting", session.sitOnGround())
            assertFalse(session.isSeated.value)
            assertFalse(session.isGroundSitting.value)

            session.logout()
            assertEquals(ConnectionState.DISCONNECTED, session.state.value)
        } finally {
            try {
                sim.close()
            } catch (_: Exception) {
            }
            if (session.state.value != ConnectionState.DISCONNECTED) {
                session.logout()
            }
            scope.cancel()
        }
    }

    @Test
    fun sitOnGroundWhileSeatedOnObjectStandsUpFirstThenGroundSits() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seated Ground", "pw", deviceId = "seated-ground"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                // Sit on an in-world object first.
                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to object") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }
                assertFalse(session.isGroundSitting.value)

                // RLVa @unsit=n must block sitOnGround() while seated on an object without sending STAND_UP or SIT_ON_GROUND.
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=n")
                assertFalse("RLVa @unsit=n must block sitOnGround() while seated on object", session.sitOnGround())
                val _ = notices.awaitStateValue(what = "RLVa unsit error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Standing up is restricted by RLVa"
                    }
                }
                assertEquals(0, grid.standUpCount.get())
                assertEquals(0, grid.sitOnGroundCount.get())
                assertTrue(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)

                // Lift @unsit=n and request ground sit: must send STAND_UP first, unparent, then send SIT_ON_GROUND.
                session.rlva.processCommand(controllerId, "Restrictor", "@unsit=y")
                val flagsBefore = grid.controlFlagsReceived.size
                assertTrue(session.sitOnGround())

                grid.awaitCondition(what = "stand-up and ground-sit sent") {
                    grid.standUpCount.get() >= 1 && grid.sitOnGroundCount.get() >= 1
                }
                val _ = session.isGroundSitting.awaitState(what = "ground sitting confirmed") { it }
                val _ = session.scene.awaitSceneValue(what = "unparented ground-sit animation") { scene ->
                    val me = scene.get(40L)
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (me != null && me.parentId == 0L && AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)

                val flagsAfter = grid.controlFlagsReceived.drop(flagsBefore)
                val firstStandIdx = flagsAfter.indexOfFirst { (it and AgentControl.STAND_UP) != 0L }
                val firstGroundSitIdx = flagsAfter.indexOfFirst { (it and AgentControl.SIT_ON_GROUND) != 0L }
                assertTrue("Expected STAND_UP flag to be transmitted", firstStandIdx >= 0)
                assertTrue("Expected SIT_ON_GROUND flag to be transmitted", firstGroundSitIdx >= 0)
                assertTrue(
                    "STAND_UP must be transmitted before SIT_ON_GROUND (stand=$firstStandIdx, sit=$firstGroundSitIdx)",
                    firstStandIdx < firstGroundSitIdx,
                )
                assertEquals(AoSlot.GROUND_SIT, session.locomotion.value.detectSlot())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedGroundSitAfterStandCancelsOnTimeoutAndManualMovement() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val monoClock = java.util.concurrent.atomic.AtomicLong(20_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Cancel", "pw", deviceId = "ground-cancel"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                )
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on object") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                // 1. If simulator drops STAND_UP past SIT_TRANSITION_GRACE_MS, queued ground-sit is cleared
                // and avatar reverts to seated on the object without later sending a stale SIT_ON_GROUND.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                monoClock.addAndGet(3_500L)
                val _ = session.isSeated.awaitState(what = "stand-up timeout restores object-seated state") { it }
                assertFalse(session.isGroundSitting.value)
                assertEquals(1_000L, session.agentUpdateDelayMs())

                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "unseated after explicit standUp") { !it }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented after explicit standUp") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                delay(150)
                assertEquals("Timed-out queued ground-sit must not fire after later stand-up", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                // 2. Manual movement while waiting for stand-up cancels queued ground-sit.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar re-seated on object") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar re-parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                session.setMovement(forward = 1, strafe = 0)
                session.setMovement(forward = 0, strafe = 0)

                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "unseated after manual-movement cancel") { !it }
                val _ = session.scene.awaitSceneValue(what = "avatar unparented after manual-movement cancel") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                delay(150)
                assertEquals("Manual movement must cancel queued ground-sit", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaSitGroundSittpAndForceSitBypassWorkEndToEnd() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Sit", "pw", deviceId = "rlva-sit"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = session.scene.awaitObject(40L)

                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()

                // 1. @sitground=n blocks sitOnGround() and emits an RLVa error notice.
                grid.sendOwnerSay(controllerId, "Restrictor", "@sitground=n")
                val _ = session.rlvaRestrictions.awaitState(what = "sitground active") { !session.rlva.canSitGround() }
                assertFalse("RLVa @sitground=n must block sitOnGround()", session.sitOnGround())
                val _ = notices.awaitStateValue(what = "RLVa sitground error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Ground sitting is restricted by RLVa"
                    }
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                // 2. @sittp=n (1.5 m default) blocks sitting on a distant object (> 1.5 m) and allows within range.
                val farSeatId = UUID(0x5555, 1L)
                val nearSeatId = UUID(0x5555, 2L)
                val avatarPos = session.scene.get(40L)?.position ?: Vec3(128f, 128f, 25f)
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = 9001L,
                        fullId = farSeatId,
                        position = Vec3(avatarPos.x + 5.0f, avatarPos.y, avatarPos.z),
                    ),
                )
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = 9002L,
                        fullId = nearSeatId,
                        position = Vec3(avatarPos.x + 1.0f, avatarPos.y, avatarPos.z),
                    ),
                )
                grid.sendOwnerSay(controllerId, "Restrictor", "@sittp=n")
                val _ = session.rlvaRestrictions.awaitState(what = "sittp active") {
                    session.rlva.maxSitDistanceMeters() != null
                }
                assertFalse("RLVa @sittp must block distant sitOn()", session.sitOn(farSeatId))
                val _ = notices.awaitStateValue(what = "RLVa sittp error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Object is too far to sit (RLVa limit: 1.5 m)"
                    }
                }
                assertFalse(session.isSeated.value)

                // Within 1.5 m is allowed.
                assertTrue("RLVa @sittp must allow sitOn() within limit", session.sitOn(nearSeatId))
                val _ = session.isSeated.awaitState(what = "seated on near object") { it }
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "stood up from near object") { !it }

                // 3. @sit:<uuid>=force bypasses both @sit=n and @sittp even for the distant object.
                grid.sendOwnerSay(controllerId, "Restrictor", "@sit=n,sit:$farSeatId=force")
                val _ = session.isSeated.awaitState(what = "force-seated on distant object") { it }
                assertFalse(session.rlva.canSit())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun groundSitToObjectSitPreservesSitCameraAcrossDelayedParentingAndCleansUpOnTimeout() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            val monoClock = java.util.concurrent.atomic.AtomicLong(50_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground To Obj", "pw", deviceId = "ground-to-obj"),
                )
                val session = createTestViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                )
                session.connect(login)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                // 1. Sit on ground first and wait for simulator ground-sit animation.
                assertTrue(session.sitOnGround())
                val _ = session.scene.awaitSceneValue(what = "ground-sit animation active") { scene ->
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)

                // 2. Sit on an object while simulator delays parenting after AgentSit.
                val benchId = UUID(0x1234, 1L)
                val eyeOffset = Vec3(-2.5f, 0.2f, 1.4f)
                val atOffset = Vec3(0.0f, 0.0f, 0.7f)
                grid.deferAgentSitParenting = true
                grid.sitResponseProvider = { id, _ ->
                    Incoming.AvatarSitResponse(
                        targetId = id,
                        autoPilot = false,
                        sitPosition = Vec3(0f, 0f, 0.55f),
                        sitRotation = Quat.IDENTITY,
                        cameraEyeOffset = eyeOffset,
                        cameraAtOffset = atOffset,
                        forceMouselook = true,
                    )
                }

                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "AgentSit sent for ground-to-object sit") { it.agentSitCount.get() == 1 }
                val _ = session.sitCamera.awaitState(what = "sitCamera populated by confirmSit") { it != null }

                // Even while the avatar is still unparented with an active ground-sit animation,
                // followOwnAvatar() must not match PendingSitTarget.OBJECT or wipe _sitCamera.
                assertEquals(0L, session.scene.get(40L)?.parentId)
                session.followOwnAvatar()
                val retainedCam = session.sitCamera.value
                assertNotNull("sitCamera must survive ground-sit animation while awaiting parenting", retainedCam)
                assertEquals(eyeOffset, retainedCam!!.cameraEyeOffset)
                assertEquals(atOffset, retainedCam.cameraAtOffset)
                assertTrue(retainedCam.forceMouselook)
                assertTrue(session.isSeated.value)
                assertFalse("isGroundSitting must not revert to true while awaiting object parenting", session.isGroundSitting.value)

                // Once the simulator parents the avatar, PendingSitTarget.OBJECT completes cleanly.
                grid.sendAvatarParentUpdate(1L)
                grid.groundSeated = false
                grid.sendAvatarAnimations(emptyList())
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                session.followOwnAvatar()
                assertTrue(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                val finalCam = session.sitCamera.value
                assertNotNull("sitCamera must remain intact after parenting arrives", finalCam)
                assertEquals(eyeOffset, finalCam!!.cameraEyeOffset)
                assertEquals(atOffset, finalCam.cameraAtOffset)
                assertTrue(finalCam.forceMouselook)

                // 3. Stand up, ground-sit again, then request object sit whose parenting NEVER arrives.
                assertTrue(session.standUp())
                val _ = session.isSeated.awaitState(what = "standing before timeout test") { !it }
                val _ = session.scene.awaitSceneValue(what = "unparented before timeout test") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }

                assertTrue(session.sitOnGround())
                val _ = session.scene.awaitSceneValue(what = "second ground-sit animation active") { scene ->
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isGroundSitting.value)

                assertTrue(session.sitOn(benchId))
                grid.awaitCondition(what = "second AgentSit sent") { it.agentSitCount.get() == 2 }
                val _ = session.sitCamera.awaitState(what = "sitCamera set for second sit") { it != null }
                assertFalse(session.isGroundSitting.value)

                // Before pendingSitUntilMs expires, sitCamera stays intact.
                monoClock.addAndGet(1_000L)
                session.followOwnAvatar()
                assertNotNull(session.sitCamera.value)
                assertFalse(session.isGroundSitting.value)

                // After pendingSitUntilMs expires without parenting, timeout wipes sitCamera and
                // reconciles isGroundSitting back to simulator's ground-sit state.
                monoClock.addAndGet(3_500L)
                session.followOwnAvatar()
                assertNull("Timeout without parenting must clear sitCamera", session.sitCamera.value)
                assertTrue("Avatar remains seated on ground per simulator state", session.isSeated.value)
                assertTrue("Timeout without parenting must reconcile isGroundSitting back to true", session.isGroundSitting.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun passiveCameraHeadingUpdatesPreserveQueuedGroundSitAfterStandWhileExplicitTurnCancelsIt() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Cam Drag", "pw", deviceId = "ground-cam-drag"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                // Queue ground sit after standing up while STAND_UP is delayed.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                // Passive camera heading updates in Follow and Mouselook must keep pendingGroundSitAfterStand intact.
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = 0.7f,
                    turn = 0,
                    mouselook = false,
                    cameraHeadingOnly = true,
                )
                session.setMovement(
                    forward = 0,
                    strafe = 0,
                    yaw = -0.5f,
                    turn = 0,
                    mouselook = true,
                    cameraHeadingOnly = true,
                )

                // Allow stand-up to complete; queued ground sit must fire.
                grid.dropInitialStandUpPackets = 0
                grid.awaitCondition(what = "queued SIT_ON_GROUND sent after passive camera drags") {
                    it.sitOnGroundCount.get() >= 1
                }
                val _ = session.isGroundSitting.awaitState(what = "avatar ground-sitting after passive camera drags") { it }

                // Repeat with explicit turn != 0: must cancel pendingGroundSitAfterStand.
                assertTrue(session.sitOn(benchId))
                val _ = session.scene.awaitSceneValue(what = "avatar re-parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }
                val groundSitCountBefore = grid.sitOnGroundCount.get()
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                session.setMovement(forward = 0, strafe = 0, yaw = 0.4f, turn = 1, cameraHeadingOnly = false)
                session.setMovement(forward = 0, strafe = 0, yaw = 0.4f, turn = 0, cameraHeadingOnly = false)

                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                val _ = session.scene.awaitSceneValue(what = "avatar unparented after explicit turn cancel") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                delay(150)
                assertEquals("Explicit turn must cancel queued ground-sit", groundSitCountBefore, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun deferredGroundSitAfterStandHonorsSitGroundRestrictionAppliedMidTransition() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Deferred SitGround", "pw", deviceId = "deferred-sitground"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                // Queue deferred ground-sit while STAND_UP is delayed.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                // Apply @sitground=n before the simulator finishes unparenting the avatar.
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Restrictor", "@sitground=n")
                val _ = session.rlvaRestrictions.awaitState(what = "sitground restriction active") {
                    !session.rlva.canSitGround()
                }

                // Allow stand-up to complete; deferred ground-sit must be skipped.
                grid.dropInitialStandUpPackets = 0
                val _ = session.scene.awaitSceneValue(what = "avatar unparented after stand") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                delay(150)
                assertEquals("Deferred ground-sit must honor @sitground=n", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.isSeated.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnBlockedByRlvaUnsitWhenParentedBeforeIsSeatedReconciles() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Parented Unsit", "pw", deviceId = "parented-unsit"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val selfAgentId = UUID.fromString(login.agentId)
                val avatarObj = session.scene.awaitObject(40L)

                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Restrictor", "@unsit=n")
                val _ = session.rlvaRestrictions.awaitState(what = "unsit restriction active") {
                    !session.rlva.canUnsit()
                }

                // Parent the self avatar in the scene directly without calling followOwnAvatar(),
                // simulating the window before _isSeated reconciles.
                val currentSeatId = UUID(0x9001, 1L)
                val otherSeatId = UUID(0x9002, 2L)
                session.scene.putForTest(
                    app.linkpoint.core.scene.SimObject(
                        localId = 9101L,
                        fullId = currentSeatId,
                        position = Vec3(128f, 128f, 25f),
                    ),
                )
                session.scene.putForTest(
                    avatarObj.copy(parentId = 9101L),
                )
                assertFalse("Precondition: _isSeated has not reconciled yet", session.isSeated.value)
                assertEquals(9101L, session.scene.findByFullId(selfAgentId)?.parentId)

                assertFalse("RLVa @unsit=n must block sitOn() while avatar is parented", session.sitOn(otherSeatId))
                val _ = notices.awaitStateValue(what = "RLVa unsit error notice on sitOn()") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Standing up is restricted by RLVa"
                    }
                }
                assertEquals(0, grid.agentSitCount.get())

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun sitOnGroundClearsDirectionalMovementAndSprintFlagsWhilePreservingMouselook() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Move Clear", "pw", deviceId = "ground-move-clear"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = session.scene.awaitObject(40L)

                val directionalAndSprintMask =
                    AgentControl.AT_POS or
                        AgentControl.AT_NEG or
                        AgentControl.LEFT_POS or
                        AgentControl.LEFT_NEG or
                        AgentControl.UP_POS or
                        AgentControl.UP_NEG or
                        AgentControl.TURN_LEFT or
                        AgentControl.TURN_RIGHT or
                        AgentControl.YAW_POS or
                        AgentControl.YAW_NEG or
                        AgentControl.FAST_AT or
                        AgentControl.FAST_LEFT or
                        AgentControl.FAST_UP

                // Engage directional movement, turning, transient sprint, and mouselook before ground sitting.
                session.setMovement(
                    forward = 1,
                    strafe = 1,
                    up = 0,
                    turn = 1,
                    fly = false,
                    fast = true,
                    mouselook = true,
                )
                assertEquals(1, session.locomotion.value.forward)
                assertEquals(1, session.locomotion.value.strafe)
                assertEquals(1, session.locomotion.value.turn)
                assertTrue(session.locomotion.value.isRunning)

                grid.controlFlagsReceived.clear()
                assertTrue(session.sitOnGround())

                val loco = session.locomotion.value
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                assertEquals(0, loco.forward)
                assertEquals(0, loco.strafe)
                assertEquals(0, loco.up)
                assertEquals(0, loco.turn)
                assertFalse("Ground sit must clear locomotion isRunning", loco.isRunning)

                grid.awaitCondition(what = "SIT_ON_GROUND AgentUpdate with cleared directional/sprint bits and preserved MOUSELOOK") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.SIT_ON_GROUND) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedGroundSitAfterStandSkipsAirborneUnparentAndConsumesPendingRequest() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Queued Airborne Sit", "pw", deviceId = "queued-airborne-sit"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)

                // 1. Object-to-ground sit that unparents into a falling state must skip ground-sit latch
                // and consume pendingGroundSitAfterStand so landing later does not sit unexpectedly.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench before fall test") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench before fall test") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                grid.sendAvatarAnimations(listOf(AvatarAnimations.FALL_ID))
                val _ = session.locomotion.awaitState(what = "falling posture active before unparent") { it.isFalling }

                grid.dropInitialStandUpPackets = 0
                val _ = session.scene.awaitSceneValue(what = "avatar unparented while falling") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                delay(150)
                assertEquals("Queued ground sit must not send SIT_ON_GROUND while falling", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.isSeated.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)
                assertTrue("Falling posture must remain intact when queued ground sit is skipped", session.locomotion.value.isFalling)

                // Landing later must not trigger the consumed ground-sit request.
                grid.sendAvatarAnimations(listOf(AvatarAnimations.STAND_ID))
                val _ = session.locomotion.awaitState(what = "falling cleared after landing") { !it.isFalling }
                session.followOwnAvatar()
                delay(150)
                assertEquals("Consumed airborne ground sit must not fire on landing", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.isSeated.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                // 2. Object-to-ground sit that unparents into a flying state must skip ground-sit latch,
                // preserve flight state, and consume pendingGroundSitAfterStand.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench before fly test") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench before fly test") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                grid.sendAvatarAnimations(listOf(AvatarAnimations.FLY_ID))
                val _ = session.isFlying.awaitState(what = "flying state active before unparent") { it }
                assertTrue(session.locomotion.value.isFlying)

                grid.dropInitialStandUpPackets = 0
                val _ = session.scene.awaitSceneValue(what = "avatar unparented while flying") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                delay(150)
                assertEquals("Queued ground sit must not send SIT_ON_GROUND while flying", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.isSeated.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)
                assertTrue("Flight state must remain intact when queued ground sit is skipped", session.isFlying.value)
                assertTrue(session.locomotion.value.isFlying)

                // Stopping flight later must not trigger the consumed ground-sit request.
                grid.sendAvatarAnimations(listOf(AvatarAnimations.STAND_ID))
                val _ = session.isFlying.awaitState(what = "flying cleared after landing") { !it }
                session.followOwnAvatar()
                delay(150)
                assertEquals("Consumed flying ground sit must not fire on landing", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertFalse(session.isSeated.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                // 3. Grounded unparenting still latches ground sit cleanly.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench before grounded test") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench before grounded test") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                grid.dropInitialStandUpPackets = 0
                grid.awaitCondition(what = "grounded queued SIT_ON_GROUND sent after unparent") {
                    it.sitOnGroundCount.get() >= 1
                }
                val _ = session.isGroundSitting.awaitState(what = "ground sitting confirmed after grounded unparent") { it }
                val _ = session.scene.awaitSceneValue(what = "unparented ground-sit animation after grounded unparent") { scene ->
                    val me = scene.get(40L)
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (me != null && me.parentId == 0L && AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaEngineParsesSitGroundForceAndPreservesRestrictions() {
        val objectId = UUID.randomUUID()

        val disabled = RlvaEngine(enabled = false)
        assertTrue(disabled.processCommand(objectId, "Collar", "@sitground=force").isEmpty())

        val engine = RlvaEngine(enabled = true)
        assertEquals(
            listOf(RlvaEffect.ForceSitGround(sourceObjectId = objectId)),
            engine.processCommand(objectId, "Collar", "@sitground=force"),
        )
        assertTrue("Force command must not add a sitground restriction", engine.canSitGround())

        assertEquals(
            listOf(RlvaEffect.ForceSitGround(sourceObjectId = objectId)),
            engine.processCommand(objectId, "Collar", "@SitGround=FORCE"),
        )

        assertTrue(engine.processCommand(objectId, "Collar", "@sitground=n").isEmpty())
        assertFalse(engine.canSitGround())
        assertTrue(engine.processCommand(objectId, "Collar", "@sitground=y").isEmpty())
        assertTrue(engine.canSitGround())

        assertTrue(engine.processCommand(objectId, "Collar", "@sitground=add").isEmpty())
        assertFalse(engine.canSitGround())
        assertTrue(engine.processCommand(objectId, "Collar", "@sitground=rem").isEmpty())
        assertTrue(engine.canSitGround())

        assertEquals(
            listOf(RlvaEffect.ForceSitGround(sourceObjectId = objectId)),
            engine.processCommand(objectId, "Collar", "@sit=n,sitground=n,sitground=force"),
        )
        assertFalse(engine.canSit())
        assertFalse(engine.canSitGround())
    }

    @Test
    fun rlvaForceSitGroundSeatsStandingAvatarUnderSitAndSitGroundRestrictionsWithoutNotice() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Force Ground", "pw", deviceId = "rlva-force-ground"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val controllerId = UUID.randomUUID()
                val strangerId = UUID.randomUUID()

                // 1. Disabled RLVa ignores @sitground=force (falls through to ordinary object chat).
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                val _ = session.chat.awaitState(what = "disabled RLVa command fell through to chat") { list ->
                    list.any { it.text == "@sitground=force" }
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                // 2. Enabled RLVa ignores @sitground=force from an unauthorized owner.
                session.setRlvaEnabled(true)
                grid.sendOwnerSay(controllerId, "Unauthorized", "@sitground=force", ownerId = strangerId)
                val _ = session.chat.awaitState(what = "unauthorized RLVa command fell through to chat") { list ->
                    list.any { it.fromName == "Unauthorized" && it.text == "@sitground=force" }
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                // 3. Apply @sit=n and @sitground=n; user sitOnGround() stays blocked with an error notice.
                grid.sendOwnerSay(controllerId, "Collar", "@sit=n,sitground=n")
                val _ = session.rlvaRestrictions.awaitState(what = "sit and sitground active") {
                    !session.rlva.canSit() && !session.rlva.canSitGround()
                }
                assertFalse(session.sitOnGround())
                val _ = notices.awaitStateValue(what = "user sit restriction error notice") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.text == "Sitting is restricted by RLVa"
                    }
                }
                val noticeCountBeforeForce = notices.value.size

                // 4. @sitground=force bypasses both @sit=n and @sitground=n without emitting an error notice.
                grid.sendOwnerSay(controllerId, "Collar", "@SitGround=FORCE")
                grid.awaitCondition(what = "forced SIT_ON_GROUND sent") { it.sitOnGroundCount.get() >= 1 }
                val _ = session.isGroundSitting.awaitState(what = "forced ground sitting active") { it }
                assertTrue(session.isSeated.value)
                assertEquals(
                    "Forced ground sit must not emit RLVa error notices",
                    noticeCountBeforeForce,
                    notices.value.size,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaForceSitGroundFromObjectBypassesUnsitAndSitGroundRestrictions() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Force Ground Seated", "pw", deviceId = "rlva-force-ground-seated"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val selfAgentId = UUID.fromString(login.agentId)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@unsit=n,sit=n,sitground=n")
                val _ = session.rlvaRestrictions.awaitState(what = "unsit, sit, sitground active") {
                    !session.rlva.canUnsit() && !session.rlva.canSit() && !session.rlva.canSitGround()
                }
                val noticeCountBeforeForce = notices.value.size

                // Delay STAND_UP so the ground sit must complete via the deferred unparent path.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                // Barrier packet ensures dispatchRlvaEffects() for @sitground=force has completed.
                grid.sendOwnerSay(controllerId, "Collar", "@recvchat=n")
                val _ = session.rlvaRestrictions.awaitState(what = "forced sitground dispatched") {
                    !session.rlva.canReceiveChat()
                }
                assertEquals("Ground sit must wait until unparent completes", 0, grid.sitOnGroundCount.get())

                grid.dropInitialStandUpPackets = 0
                grid.awaitCondition(what = "deferred forced SIT_ON_GROUND sent") { it.sitOnGroundCount.get() >= 1 }
                val _ = session.isGroundSitting.awaitState(what = "deferred forced ground sit active") { it }
                val _ = session.scene.awaitSceneValue(what = "unparented ground-sit animation confirmed") { scene ->
                    val me = scene.get(40L)
                    val anims = scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                    if (me != null && me.parentId == 0L && AvatarAnimations.isGroundSitting(anims)) true else null
                }
                assertTrue(session.isSeated.value)
                assertTrue(session.isGroundSitting.value)
                assertEquals(
                    "Forced object-to-ground sit must not emit RLVa error notices",
                    noticeCountBeforeForce,
                    notices.value.size,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun rlvaForceSitGroundIgnoredWhenAirborne() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Force Ground Airborne", "pw", deviceId = "rlva-force-ground-air"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()

                // 1. Flying
                grid.sendAvatarAnimations(listOf(AvatarAnimations.FLY_ID))
                val _ = session.isFlying.awaitState(what = "flying active") { it }
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                grid.sendOwnerSay(controllerId, "Collar", "@recvchat=n")
                val _ = session.rlvaRestrictions.awaitState(what = "flying force command processed") {
                    !session.rlva.canReceiveChat()
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertEquals(0L, session.sitOnGroundLatchUntilMs)
                assertFalse(session.isGroundSitting.value)
                assertTrue(session.isFlying.value)

                // 2. Falling
                grid.sendAvatarAnimations(listOf(AvatarAnimations.FALL_ID))
                val _ = session.locomotion.awaitState(what = "falling active") { it.isFalling && !it.isFlying }
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                grid.sendOwnerSay(controllerId, "Collar", "@recvchat=y")
                val _ = session.rlvaRestrictions.awaitState(what = "falling force command processed") {
                    session.rlva.canReceiveChat()
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertEquals(0L, session.sitOnGroundLatchUntilMs)
                assertFalse(session.isGroundSitting.value)

                // 3. Jumping
                grid.sendAvatarAnimations(listOf(AvatarAnimations.JUMP_ID))
                val _ = session.locomotion.awaitState(what = "jumping active") { it.isJumping }
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                grid.sendOwnerSay(controllerId, "Collar", "@recvchat=n")
                val _ = session.rlvaRestrictions.awaitState(what = "jumping force command processed") {
                    !session.rlva.canReceiveChat()
                }
                assertEquals(0, grid.sitOnGroundCount.get())
                assertEquals(0L, session.sitOnGroundLatchUntilMs)
                assertFalse(session.isGroundSitting.value)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun staleForcedPendingGroundSitFlagClearedByStandUpAndDoesNotLeakToUserDeferredSit() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Stale Flag", "pw", deviceId = "rlva-stale-flag"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                session.setRlvaEnabled(true)
                val controllerId = UUID.randomUUID()
                val benchId = UUID(0x1234, 1L)

                // Sit on bench and queue a forced deferred ground sit while STAND_UP is delayed.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "seated on bench 1") { it }
                val _ = session.scene.awaitSceneValue(what = "parented to bench 1") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                // Barrier packet ensures dispatchRlvaEffects() for @sitground=force has completed
                // before standUp() cancels the queued deferred ground sit.
                grid.sendOwnerSay(controllerId, "Collar", "@recvchat=n")
                val _ = session.rlvaRestrictions.awaitState(what = "forced sitground queued") {
                    !session.rlva.canReceiveChat()
                }

                // Cancel the forced deferred ground sit via standUp() before unparent completes.
                assertTrue(session.standUp())
                grid.dropInitialStandUpPackets = 0
                val _ = session.scene.awaitSceneValue(what = "unparented after standUp cancel") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                assertEquals(0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                // Now sit again, queue a user-initiated deferred ground sit, and apply @sitground=n before unparent.
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "seated on bench 2") { it }
                val _ = session.scene.awaitSceneValue(what = "parented to bench 2") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=n")
                val _ = session.rlvaRestrictions.awaitState(what = "sitground restriction active") {
                    !session.rlva.canSitGround()
                }
                grid.dropInitialStandUpPackets = 0
                val _ = session.scene.awaitSceneValue(what = "unparented after user sitOnGround") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                assertEquals("User deferred ground sit must still honor @sitground=n", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)
                assertEquals(0L, session.sitOnGroundLatchUntilMs)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun concurrentSitOnGroundQueueingAndMovementCancellationPreservesConsistentState() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val executor = java.util.concurrent.Executors.newFixedThreadPool(3)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Race Cancel", "pw", deviceId = "ground-race-cancel"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                val _ = session.isSeated.awaitState(what = "avatar seated on bench") { it }
                val _ = session.scene.awaitSceneValue(what = "avatar parented to bench") { scene ->
                    scene.get(40L)?.takeIf { it.parentId != 0L }
                }

                // Keep STAND_UP unacknowledged during the concurrent queueing/cancellation rounds.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE

                repeat(25) {
                    val barrier = java.util.concurrent.CyclicBarrier(3)
                    val groundSitFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        val _ = session.sitOnGround()
                    }
                    val moveFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        session.setMovement(forward = 1, strafe = 0)
                        session.setMovement(forward = 0, strafe = 0)
                    }
                    val followFuture = executor.submit {
                        val _ = barrier.await(5, java.util.concurrent.TimeUnit.SECONDS)
                        session.followOwnAvatar()
                    }
                    val _ = groundSitFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)
                    val _ = moveFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)
                    val _ = followFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)

                    // A subsequent directional input must always clear any queued ground sit cleanly.
                    session.setMovement(forward = 1, strafe = 0)
                    session.setMovement(forward = 0, strafe = 0)
                    assertFalse(
                        "Directional movement must clear pendingGroundSitAfterStand",
                        session.hasPendingGroundSitAfterStandForTest(),
                    )
                }

                // Allow stand-up to complete and verify no stale queued ground-sit fires.
                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                val _ = session.scene.awaitSceneValue(what = "avatar unparented after stand-up") { scene ->
                    scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.followOwnAvatar()
                assertEquals("Cancelled queued ground-sit must not send SIT_ON_GROUND", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                session.logout()
            } finally {
                val _ = executor.shutdownNow()
                scope.cancel()
            }
        }
    }

    @Test
    fun haltMovementPreservesMouselookAndLookAtAndSetMouselookPreservesMovement() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = liveIoTestScope()
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mouselook Halt", "pw", deviceId = "mouselook-halt"),
                )
                val session = createTestViewerSession(http, scope)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val selfId = UUID.fromString(login.agentId)
                val sessionId = UUID.fromString(login.sessionId)
                session.updateCameraPose(eye = Vec3(128f, 128f, 30f), center = Vec3(135f, 128f, 30f))

                session.setMovement(
                    forward = 1,
                    strafe = 1,
                    up = 0,
                    turn = 1,
                    fly = true,
                    fast = true,
                    mouselook = true,
                )
                assertTrue(session.isMouselookActive)
                val lookAtBeforeHalt = session.buildOutgoingLookAtPacket(selfId, sessionId)
                assertNotNull(lookAtBeforeHalt)
                val decodedBeforeHalt = Messages.parse(lookAtBeforeHalt!!.id, lookAtBeforeHalt.body) as Incoming.ViewerEffect
                assertEquals(LookAtTargetType.MOUSELOOK, decodedBeforeHalt.effects.single().lookAt!!.lookAtType)

                val directionalAndSprintMask = AgentControl.AT_POS or
                    AgentControl.AT_NEG or
                    AgentControl.LEFT_POS or
                    AgentControl.LEFT_NEG or
                    AgentControl.UP_POS or
                    AgentControl.UP_NEG or
                    AgentControl.TURN_LEFT or
                    AgentControl.TURN_RIGHT or
                    AgentControl.YAW_POS or
                    AgentControl.YAW_NEG or
                    AgentControl.FAST_AT or
                    AgentControl.FAST_LEFT or
                    AgentControl.FAST_UP

                grid.controlFlagsReceived.clear()
                session.haltMovement()

                assertTrue("haltMovement must preserve session mouselook state", session.isMouselookActive)
                grid.awaitCondition(what = "haltMovement AgentUpdate preserving FLY and MOUSELOOK") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.FLY) != 0L &&
                            (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and directionalAndSprintMask) == 0L
                    }
                }
                val lookAtAfterHalt = session.buildOutgoingLookAtPacket(selfId, sessionId)
                assertNotNull(lookAtAfterHalt)
                val decodedAfterHalt = Messages.parse(lookAtAfterHalt!!.id, lookAtAfterHalt.body) as Incoming.ViewerEffect
                assertEquals(LookAtTargetType.MOUSELOOK, decodedAfterHalt.effects.single().lookAt!!.lookAtType)

                // Explicit setMouselook(true/false) must preserve directional + flight bits.
                session.setMovement(forward = 1, strafe = 0, fly = true, mouselook = false)
                assertFalse(session.isMouselookActive)
                grid.controlFlagsReceived.clear()
                session.setMouselook(true)
                assertTrue(session.isMouselookActive)
                grid.awaitCondition(what = "setMouselook(true) preserves AT_POS and FLY") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.MOUSELOOK) != 0L &&
                            (flags and AgentControl.AT_POS) != 0L &&
                            (flags and AgentControl.FLY) != 0L
                    }
                }

                grid.controlFlagsReceived.clear()
                session.setMouselook(false)
                assertFalse(session.isMouselookActive)
                grid.awaitCondition(what = "setMouselook(false) clears only MOUSELOOK while preserving AT_POS and FLY") {
                    it.controlFlagsReceived.any { flags ->
                        (flags and AgentControl.MOUSELOOK) == 0L &&
                            (flags and AgentControl.AT_POS) != 0L &&
                            (flags and AgentControl.FLY) != 0L
                    }
                }
                val lookAtAfterExit = session.buildOutgoingLookAtPacket(selfId, sessionId)
                assertNotNull(lookAtAfterExit)
                val decodedAfterExit = Messages.parse(lookAtAfterExit!!.id, lookAtAfterExit.body) as Incoming.ViewerEffect
                assertEquals(LookAtTargetType.FREELOOK, decodedAfterExit.effects.single().lookAt!!.lookAtType)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun interactLockBlocksManualGroundSitWhileForceSitGroundStillSucceeds() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "RLVa Interact Ground", "pw", deviceId = "rlva-interact-ground"),
                )
                val session = createTestViewerSession(http, scope)
                val notices = session.notices.recordIn(scope)
                session.connect(login)
                val _ = session.scene.awaitObject(40L)
                session.setRlvaEnabled(true)

                val controllerId = UUID.randomUUID()
                grid.sendOwnerSay(controllerId, "Collar", "@interact=n")
                val _ = session.rlvaRestrictions.awaitState(what = "@interact=n active") {
                    !session.rlva.canInteract() && !session.rlva.canSit()
                }

                // Manual ground sit is blocked under @interact=n without sending SIT_ON_GROUND.
                assertFalse("Manual sitOnGround() must be blocked under @interact=n", session.sitOnGround())
                val blockedNotice = notices.awaitStateValue(what = "manual ground sit emits RlvaSittingRestricted") { list ->
                    list.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                        it.typedReason == SessionNoticeReason.RlvaSittingRestricted
                    }
                }
                assertEquals(SessionNoticeReason.RlvaSittingRestricted, blockedNotice.typedReason)
                assertEquals(0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                val noticeCountBeforeForce = notices.value.size

                // @sitground=force bypasses @interact=n without emitting an error notice.
                grid.sendOwnerSay(controllerId, "Collar", "@sitground=force")
                grid.awaitCondition(what = "forced SIT_ON_GROUND sent under @interact=n") { it.sitOnGroundCount.get() >= 1 }
                val _ = session.isGroundSitting.awaitState(what = "forced ground sitting active under @interact=n") { it }
                assertTrue(session.isSeated.value)
                assertEquals(
                    "Forced ground sit under @interact=n must not emit RLVa error notices",
                    noticeCountBeforeForce,
                    notices.value.size,
                )

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }
}
