package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.tools.AoSlot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * End-to-end verification of `ViewerSession.sitOnGround()`, animation-backed ground-sit tracking
 * via `AvatarAnimations.SIT_GROUND_IDS`, `AoSlot.GROUND_SIT` activation, `standUp()` latch
 * persistence until ground-sit animations clear, and RLVa `@sit`/`@unsit` enforcement.
 */
class GroundSitTest {

    private suspend fun <T> eventually(timeoutMs: Long = 10_000, what: String, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun groundSitAnimationTrackingStandUpLatchAndRlvaGates() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "ground-sit-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val selfAgentId = UUID.fromString(login.agentId)
                val avatarObj = eventually(what = "own avatar in scene") { session.scene.get(40L) }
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
                eventually<Boolean>(what = "SIT_ON_GROUND received by grid") {
                    if (grid.sitOnGroundCount.get() >= 1 &&
                        grid.controlFlagsReceived.any { (it and AgentControl.SIT_ON_GROUND) != 0L }
                    ) {
                        true
                    } else {
                        null
                    }
                }
                eventually<Boolean>(what = "ground-sit animation in scene") {
                    val anims = session.scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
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
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notices.add(it) }
                }
                try {
                    session.rlva.processCommand(controllerId, "Restrictor", "@unsit=n")
                    assertFalse("RLVa @unsit=n must block sitOnGround() while seated", session.sitOnGround())
                    eventually(what = "RLVa unsit error notice on sitOnGround()") {
                        notices.filterIsInstance<ViewerNotice.Error>().firstOrNull {
                            it.text == "Standing up is restricted by RLVa"
                        }
                    }
                    assertTrue(session.isSeated.value)
                    assertTrue(session.isGroundSitting.value)

                    assertFalse("RLVa @unsit=n must block standUp() from ground sit", session.standUp())
                    assertTrue(session.isSeated.value)
                    assertTrue(session.isGroundSitting.value)
                    session.rlva.processCommand(controllerId, "Restrictor", "@unsit=y")
                } finally {
                    noticeJob.cancel()
                }

                // 3. Standing up maintains AgentControl.STAND_UP while simulator still holds SIT_GROUND animation.
                grid.holdGroundSitOnStandUp = true
                val standCountBefore = grid.standUpCount.get()
                assertTrue(session.standUp())
                assertFalse(session.isSeated.value)
                assertFalse(session.isGroundSitting.value)
                eventually<Boolean>(what = "repeated STAND_UP while ground-sit animation still active") {
                    if (grid.standUpCount.get() >= standCountBefore + 2) true else null
                }

                // Once simulator clears ground-sit animation, avatar stays standing cleanly.
                grid.holdGroundSitOnStandUp = false
                grid.groundSeated = false
                grid.sendAvatarAnimations(emptyList())
                eventually<Boolean>(what = "ground-sit animation cleared") {
                    val anims = session.scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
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
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val wallClock = java.util.concurrent.atomic.AtomicLong(1_700_000_000_000L)
            val monoClock = java.util.concurrent.atomic.AtomicLong(10_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Mono", "pw", deviceId = "ground-mono"),
                )
                val session = ViewerSession(
                    http = http,
                    scope = scope,
                    clock = wallClock::get,
                    monotonicClock = monoClock::get,
                    backgroundPauseDelayMs = 100L,
                    foregroundIdleUpdateIntervalMs = 1_000L,
                    backgroundIdleUpdateIntervalMs = 2_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                eventually(what = "own avatar in scene") { session.scene.get(40L) }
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
                eventually(what = "session enters background paused state") {
                    if (session.agentPaused.value && session.agentUpdateDelayMs() == 2_000L) true else null
                }

                assertTrue(session.sitOnGround())
                assertEquals(100L, session.agentUpdateDelayMs())

                // Wall-clock jumps alone must not expire pendingSitUntilMs; advance monotonic clock past
                // SIT_TRANSITION_GRACE_MS so followOwnAvatar() timeout branch clears sitOnGroundLatchUntilMs.
                wallClock.addAndGet(3_500L)
                monoClock.addAndGet(50L)
                assertEquals(100L, session.agentUpdateDelayMs())

                monoClock.addAndGet(3_000L)
                eventually(what = "background idle 2000ms restored after ground-sit timeout") {
                    if (session.agentUpdateDelayMs() == 2_000L && !session.isSeated.value) true else null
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sim = FakeSim("GroundSitReconnectSim")
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val recovery = ErrorRecoveryManager(monitor, scope)
        val session = ViewerSession(
            http = noHttp,
            scope = scope,
            silenceTimeoutMs = 250L,
            watchdogIntervalMs = 50L,
            networkMonitor = monitor,
            errorRecoveryManager = recovery,
            reconnectProbeMs = 2_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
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

            eventually(timeoutMs = 5_000L, what = "RECONNECTING state") {
                session.state.value.takeIf { it == ConnectionState.RECONNECTING }
            }
            assertFalse("sitOnGround() must return false when reconnecting", session.sitOnGround())
            assertFalse(session.isSeated.value)
            assertFalse(session.isGroundSitting.value)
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
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Seated Ground", "pw", deviceId = "seated-ground"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val notices = CopyOnWriteArrayList<ViewerNotice>()
                val noticeJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    session.notices.collect { notices.add(it) }
                }
                try {
                    session.connect(login)
                    assertEquals(ConnectionState.CONNECTED, session.state.value)
                    val selfAgentId = UUID.fromString(login.agentId)
                    eventually(what = "own avatar in scene") { session.scene.get(40L) }

                    // Sit on an in-world object first.
                    val benchId = UUID(0x1234, 1L)
                    assertTrue(session.sitOn(benchId))
                    eventually(what = "avatar seated and parented to object") {
                        val me = session.scene.get(40L)
                        if (session.isSeated.value && !session.isGroundSitting.value && me != null && me.parentId != 0L) {
                            true
                        } else {
                            null
                        }
                    }

                    // RLVa @unsit=n must block sitOnGround() while seated on an object without sending STAND_UP or SIT_ON_GROUND.
                    session.setRlvaEnabled(true)
                    val controllerId = UUID.randomUUID()
                    session.rlva.processCommand(controllerId, "Restrictor", "@unsit=n")
                    assertFalse("RLVa @unsit=n must block sitOnGround() while seated on object", session.sitOnGround())
                    eventually(what = "RLVa unsit error notice") {
                        notices.filterIsInstance<ViewerNotice.Error>().firstOrNull {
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

                    eventually(what = "stand-up followed by confirmed ground-sit") {
                        val me = session.scene.get(40L)
                        val anims = session.scene.avatarAppearance(selfAgentId)?.animations.orEmpty()
                        if (grid.standUpCount.get() >= 1 &&
                            grid.sitOnGroundCount.get() >= 1 &&
                            me != null &&
                            me.parentId == 0L &&
                            session.isSeated.value &&
                            session.isGroundSitting.value &&
                            AvatarAnimations.isGroundSitting(anims)
                        ) {
                            true
                        } else {
                            null
                        }
                    }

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
                    noticeJob.cancel()
                }
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun queuedGroundSitAfterStandCancelsOnTimeoutAndManualMovement() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val monoClock = java.util.concurrent.atomic.AtomicLong(20_000L)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Ground Cancel", "pw", deviceId = "ground-cancel"),
                )
                val session = ViewerSession(
                    http = http,
                    scope = scope,
                    monotonicClock = monoClock::get,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(login)
                eventually(what = "own avatar in scene") { session.scene.get(40L) }

                val benchId = UUID(0x1234, 1L)
                assertTrue(session.sitOn(benchId))
                eventually(what = "avatar seated on object") {
                    val me = session.scene.get(40L)
                    if (session.isSeated.value && me != null && me.parentId != 0L) true else null
                }

                // 1. If simulator drops STAND_UP past SIT_TRANSITION_GRACE_MS, queued ground-sit is cleared
                // and avatar reverts to seated on the object without later sending a stale SIT_ON_GROUND.
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                assertEquals(0, grid.sitOnGroundCount.get())

                monoClock.addAndGet(3_500L)
                eventually(what = "stand-up timeout restores object-seated state") {
                    if (session.isSeated.value && !session.isGroundSitting.value && session.agentUpdateDelayMs() == 1_000L) {
                        true
                    } else {
                        null
                    }
                }

                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                eventually(what = "avatar unparented after explicit standUp") {
                    val me = session.scene.get(40L)
                    if (me != null && me.parentId == 0L && !session.isSeated.value) true else null
                }
                delay(150)
                assertEquals("Timed-out queued ground-sit must not fire after later stand-up", 0, grid.sitOnGroundCount.get())
                assertFalse(session.isGroundSitting.value)

                // 2. Manual movement while waiting for stand-up cancels queued ground-sit.
                assertTrue(session.sitOn(benchId))
                eventually(what = "avatar re-seated on object") {
                    val me = session.scene.get(40L)
                    if (session.isSeated.value && me != null && me.parentId != 0L) true else null
                }
                grid.dropInitialStandUpPackets = Int.MAX_VALUE
                assertTrue(session.sitOnGround())
                session.setMovement(forward = 1, strafe = 0)
                session.setMovement(forward = 0, strafe = 0)

                grid.dropInitialStandUpPackets = 0
                assertTrue(session.standUp())
                eventually(what = "avatar unparented after manual-movement cancel") {
                    val me = session.scene.get(40L)
                    if (me != null && me.parentId == 0L && !session.isSeated.value) true else null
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
}
