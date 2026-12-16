package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GesturePlaybackSessionTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun login(port: Int, agent: UUID) = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = "",
        firstName = "Gesture",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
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
    fun animationWaitWaitsForStartAndFinishAndHonorsZeroSecondWaitWithoutFloor() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 1_500L
                session.gestureAnimWaitTimeoutMs = 5_000L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "WaveAndSpeak",
                    steps = listOf(
                        GestureStep.Animation("wave", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("after-anim"),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = false, waitForTime = false),
                        GestureStep.Chat("after-zero-wait"),
                    ),
                    loaded = true,
                )

                val playback = async { session.executeGestureSteps(gesture) }

                // Wait until the viewer has sent the AgentAnimation start packet.
                val _ = sim.awaitPacket(Msg.AgentAnimation, timeoutMs = 2_000L)
                // Simulator echoes the animation as active.
                sim.inject(avatarAnimationPacket(sim.agent, animId))
                delay(80L)
                // Chat must not have been sent yet while the animation is still active.
                assertFalse("Chat should wait for animation completion", "after-anim" in sim.chatSeen)

                // Simulator clears the animation -> playback should resume immediately.
                sim.inject(avatarAnimationPacket(sim.agent))
                val firstChat = sim.awaitChat(timeoutMs = 2_000L) { it == "after-anim" }
                val secondChat = sim.awaitChat(timeoutMs = 2_000L) { it == "after-zero-wait" }
                assertEquals("after-anim", firstChat)
                assertEquals("after-zero-wait", secondChat)
                playback.await()
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun combinedTimeAndAnimationWaitSatisfiesBothConcurrently() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 1_500L
                session.gestureAnimWaitTimeoutMs = 5_000L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "CombinedWait",
                    steps = listOf(
                        GestureStep.Animation("bow", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 0.25f, waitForAnimations = true, waitForTime = true),
                        GestureStep.Chat("combined-done"),
                    ),
                    loaded = true,
                )

                val startMs = System.currentTimeMillis()
                val playback = async { session.executeGestureSteps(gesture) }

                val _ = sim.awaitPacket(Msg.AgentAnimation, timeoutMs = 2_000L)
                // Animation starts quickly and finishes at ~100ms, before the 250ms timer expires.
                sim.inject(avatarAnimationPacket(sim.agent, animId))
                delay(100L)
                sim.inject(avatarAnimationPacket(sim.agent))
                delay(50L)
                // Timer (250ms) has not elapsed yet, so chat must still be waiting.
                assertFalse("Combined wait must still wait for remaining time", "combined-done" in sim.chatSeen)

                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "combined-done" }
                val elapsedMs = System.currentTimeMillis() - startMs
                assertEquals("combined-done", chat)
                assertTrue("Combined wait should last at least ~200ms, got ${elapsedMs}ms", elapsedMs >= 200L)
                assertTrue("Combined wait should run concurrently without summing durations, got ${elapsedMs}ms", elapsedMs < 1_000L)
                playback.await()
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun animationWaitUnblocksAfterStartAckTimeoutWhenSimNeverEchoes() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 120L
                session.gestureAnimWaitTimeoutMs = 5_000L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "MissingAck",
                    steps = listOf(
                        GestureStep.Animation("missing", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("after-start-ack-timeout"),
                    ),
                    loaded = true,
                )

                val startMs = System.currentTimeMillis()
                session.executeGestureSteps(gesture)
                val elapsedMs = System.currentTimeMillis() - startMs

                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "after-start-ack-timeout" }
                assertEquals("after-start-ack-timeout", chat)
                assertTrue("Should unblock after start-ack timeout without waiting full 5s, got ${elapsedMs}ms", elapsedMs < 2_000L)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun animationWaitUnblocksAfterMaxTimeoutForLoopingAnimation() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 1_000L
                session.gestureAnimWaitTimeoutMs = 180L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "LoopingAnim",
                    steps = listOf(
                        GestureStep.Animation("loop", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("after-max-timeout"),
                    ),
                    loaded = true,
                )

                val startMs = System.currentTimeMillis()
                val playback = async { session.executeGestureSteps(gesture) }
                val _ = sim.awaitPacket(Msg.AgentAnimation, timeoutMs = 2_000L)
                // Animation stays active forever (looping).
                sim.inject(avatarAnimationPacket(sim.agent, animId))

                playback.await()
                val elapsedMs = System.currentTimeMillis() - startMs
                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "after-max-timeout" }
                assertEquals("after-max-timeout", chat)
                assertTrue("Looping anim should unblock near max timeout, got ${elapsedMs}ms", elapsedMs in 140L..2_000L)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun stopStepRemovesTrackedAnimationBeforeWait() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 2_000L
                session.gestureAnimWaitTimeoutMs = 5_000L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "StartThenStop",
                    steps = listOf(
                        GestureStep.Animation("wave", animId, stop = false),
                        GestureStep.Animation("wave", animId, stop = true),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("after-stop"),
                    ),
                    loaded = true,
                )

                val startMs = System.currentTimeMillis()
                session.executeGestureSteps(gesture)
                val elapsedMs = System.currentTimeMillis() - startMs
                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "after-stop" }
                assertEquals("after-stop", chat)
                assertTrue("Stopped animation should not cause wait, got ${elapsedMs}ms", elapsedMs < 500L)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun disconnectCancelsActiveGestureWaitImmediately() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val session = ViewerSession(noHttp, sc, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 5_000L
                session.gestureAnimWaitTimeoutMs = 15_000L

                val animId = UUID.randomUUID()
                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "LongWait",
                    steps = listOf(
                        GestureStep.Animation("wave", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 10f, waitForAnimations = true, waitForTime = true),
                        GestureStep.Chat("must-not-send"),
                    ),
                    loaded = true,
                )

                val playback = async { session.executeGestureSteps(gesture) }
                val _ = sim.awaitPacket(Msg.AgentAnimation, timeoutMs = 2_000L)

                val logoutStartMs = System.currentTimeMillis()
                session.logout()
                playback.await()
                val cancelElapsedMs = System.currentTimeMillis() - logoutStartMs

                assertTrue("Disconnect must exit gesture wait promptly, got ${cancelElapsedMs}ms", cancelElapsedMs < 2_000L)
                assertFalse("Steps after cancelled wait must not execute", "must-not-send" in sim.chatSeen)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
