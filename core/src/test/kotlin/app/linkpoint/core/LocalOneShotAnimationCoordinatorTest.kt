package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AnimDecoderTest
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.KeyframeAnim
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class LocalOneShotAnimationCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testAnim(duration: Float, loop: Boolean = false): KeyframeAnim = KeyframeAnim(
        version = 1,
        subVersion = 0,
        basePriority = 3,
        duration = duration,
        emoteName = "",
        loopInPoint = 0f,
        loopOutPoint = duration,
        loop = loop,
        easeInDuration = 0f,
        easeOutDuration = 0f,
        handPose = 0,
        joints = emptyList(),
    )

    private fun LocalOneShotAnimationCoordinator.authorize(
        ids: List<UUID>,
        stopped: MutableList<UUID>,
    ) = sendLocalCommands(
        updates = ids.map { it to true },
        autoStopOneShots = true,
        send = { true },
        stop = { stopped += it },
    )

    @Test
    fun schedulesStopTimerForNonLoopingAnimationAndSendsStopOnce() = runTest {
        val animId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { if (it == animId) testAnim(duration = 1.5f, loop = false) else null },
        )

        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 1), packetValid = true)
        runCurrent()
        assertEquals(1, coordinator.activePendingTimerCountForTest())

        advanceTimeBy(1_499L)
        runCurrent()
        assertTrue("Stop must not fire before clip duration elapses", stopped.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(animId), stopped)
        assertEquals(0, coordinator.activePendingTimerCountForTest())
    }

    @Test
    fun retriggerWithHigherSequenceIdResetsStopTimerWithoutEarlyStop() = runTest {
        val animId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { if (it == animId) testAnim(duration = 1.0f, loop = false) else null },
        )

        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 1), packetValid = true)
        runCurrent()

        // Advance 700ms into first playback, then re-trigger with higher sequence ID.
        advanceTimeBy(700L)
        runCurrent()
        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 2), packetValid = true)
        runCurrent()

        // Original 1,000ms mark (+300ms) must NOT trigger a stop.
        advanceTimeBy(300L)
        runCurrent()
        assertTrue("Re-triggered animation must not stop at original deadline", stopped.isEmpty())

        // Remaining 699ms of the new timer: still active.
        advanceTimeBy(699L)
        runCurrent()
        assertTrue(stopped.isEmpty())

        // At full 1,000ms after re-trigger, stop fires once.
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(animId), stopped)
    }

    @Test
    fun deduplicatesStopPacketPerUuidAndSequenceIdWhenSimulatorKeepsAnimActive() = runTest {
        val animId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val resolveCount = AtomicInteger(0)
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = {
                val _ = resolveCount.incrementAndGet()
                testAnim(duration = 0.5f, loop = false)
            },
        )

        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 7), packetValid = true)
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(listOf(animId), stopped)

        // Simulator repeats the same (UUID, sequenceId) (e.g., scripted animation).
        coordinator.onLocalAnimationsUpdated(listOf(animId to 7), packetValid = true)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals("Must send at most one stop per (UUID, AnimSequenceID)", 1, stopped.size)
        assertEquals("Must not re-resolve unchanged (UUID, AnimSequenceID)", 1, resolveCount.get())
    }

    @Test
    fun removalCancelsPendingTimerAndAllowsFreshStartLater() = runTest {
        val animId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { testAnim(duration = 1.0f, loop = false) },
        )

        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 3), packetValid = true)
        runCurrent()
        advanceTimeBy(400L)
        runCurrent()

        // Simulator removes the animation early.
        coordinator.onLocalAnimationsUpdated(emptyList(), packetValid = true)
        runCurrent()
        assertEquals(0, coordinator.activePendingTimerCountForTest())

        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue("Removed animation must not send stop packet", stopped.isEmpty())

        // Re-starting the animation later (even with the same sequence ID) schedules a fresh timer.
        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 3), packetValid = true)
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(listOf(animId), stopped)
    }

    @Test
    fun excludesLoopingAnimationsFromAutoStop() = runTest {
        val loopingId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { testAnim(duration = 0.5f, loop = true) },
        )

        coordinator.authorize(listOf(loopingId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(loopingId to 1), packetValid = true)
        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue("Looping animation must never trigger auto-stop", stopped.isEmpty())
        assertEquals(0, coordinator.activePendingTimerCountForTest())
    }

    @Test
    fun excludesBuiltInLocomotionAndPostureAnimations() = runTest {
        val stopped = mutableListOf<UUID>()
        val resolveCount = AtomicInteger(0)
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = {
                val _ = resolveCount.incrementAndGet()
                testAnim(duration = 0.2f, loop = false)
            },
        )

        val builtIns = listOf(
            AvatarAnimations.STAND_ID to 1,
            AvatarAnimations.WALK_ID to 2,
            AvatarAnimations.JUMP_ID to 3,
            AvatarAnimations.TYPE_ANIM_ID to 4,
            BundledAnims.MANIFEST.keys.last() to 5,
        )
        coordinator.authorize(builtIns.map { it.first }, stopped)
        coordinator.onLocalAnimationsUpdated(builtIns, packetValid = true)
        advanceTimeBy(2_000L)
        runCurrent()

        assertTrue("Built-in animations must never trigger auto-stop", stopped.isEmpty())
        assertEquals("Built-in animations must be skipped before resolver lookup", 0, resolveCount.get())
    }

    @Test
    fun ignoresNonFiniteOrNonPositiveDurationsAndClampsExtremeDurations() = runTest {
        val nanId = UUID.randomUUID()
        val infId = UUID.randomUUID()
        val zeroId = UUID.randomUUID()
        val negId = UUID.randomUUID()
        val hugeId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val recordedDelays = mutableListOf<Long>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { id ->
                when (id) {
                    nanId -> testAnim(duration = Float.NaN, loop = false)
                    infId -> testAnim(duration = Float.POSITIVE_INFINITY, loop = false)
                    zeroId -> testAnim(duration = 0f, loop = false)
                    negId -> testAnim(duration = -2f, loop = false)
                    hugeId -> testAnim(duration = 99_999f, loop = false)
                    else -> null
                }
            },
            delayFn = { ms ->
                recordedDelays.add(ms)
                kotlinx.coroutines.delay(ms)
            },
        )

        coordinator.authorize(listOf(nanId, infId, zeroId, negId, hugeId), stopped)
        coordinator.onLocalAnimationsUpdated(
            listOf(
                nanId to 1,
                infId to 2,
                zeroId to 3,
                negId to 4,
                hugeId to 5,
            ),
            packetValid = true,
        )
        runCurrent()

        val expectedClampedMs = (KeyframeAnim.MAX_SAFE_DURATION_SEC.toDouble() * 1000.0).toLong()
        assertEquals(listOf(expectedClampedMs), recordedDelays)

        advanceTimeBy(expectedClampedMs)
        runCurrent()
        assertEquals(listOf(hugeId), stopped)
    }

    @Test
    fun resetCancelsAllScheduledTimersWithoutSendingStops() = runTest {
        val animA = UUID.randomUUID()
        val animB = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { testAnim(duration = 1.0f, loop = false) },
        )

        coordinator.authorize(listOf(animA, animB), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animA to 1, animB to 2), packetValid = true)
        runCurrent()
        assertEquals(2, coordinator.activePendingTimerCountForTest())

        coordinator.reset()
        runCurrent()
        assertEquals(0, coordinator.activePendingTimerCountForTest())

        advanceTimeBy(5_000L)
        runCurrent()
        assertTrue("Reset must cancel all pending timers without stopping", stopped.isEmpty())
    }

    @Test
    fun unsolicitedScriptedAndUnacknowledgedStartsNeverAcquireStopAuthority() = runTest {
        val id = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        var resolves = 0
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = {
                resolves++
                testAnim(duration = 0.5f)
            },
        )
        coordinator.onLocalAnimationsUpdated(listOf(id to 1), packetValid = true)
        coordinator.authorize(listOf(id), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(id to 2), packetValid = true)
        coordinator.onLocalAnimationsUpdated(emptyList(), packetValid = true)
        coordinator.authorize(listOf(id), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(id to 3), packetValid = false)
        coordinator.onLocalAnimationsUpdated(listOf(id to 3), packetValid = true)
        coordinator.onLocalAnimationsUpdated(emptyList(), packetValid = true)
        coordinator.authorize(listOf(id), stopped)
        coordinator.onLocalAnimationsUpdated(emptyList(), packetValid = true)
        coordinator.onLocalAnimationsUpdated(listOf(id to 4), packetValid = true)
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals("Unsolicited/ambiguous clips must not be fetched", 0, resolves)
        assertTrue(stopped.isEmpty())
    }

    @Test
    fun stalePacketAndUnrequestedSequenceChangeCannotStopNewPlayback() = runTest {
        val id = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { testAnim(duration = 0.5f) },
        )
        coordinator.authorize(listOf(id), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(id to 1), packetValid = true, packetCurrent = { false })
        assertEquals(0, coordinator.activePendingTimerCountForTest())
        coordinator.onLocalAnimationsUpdated(listOf(id to 2), packetValid = true)
        runCurrent()
        assertEquals(1, coordinator.activePendingTimerCountForTest())
        coordinator.onLocalAnimationsUpdated(listOf(id to 3), packetValid = true)
        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue(stopped.isEmpty())
        coordinator.onLocalAnimationsUpdated(emptyList(), packetValid = true)
        coordinator.authorize(listOf(id), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(id to 4), packetValid = true)
        runCurrent()
        coordinator.sendLocalCommands(listOf(id to false), autoStopOneShots = false, send = { true }, stop = { stopped += it })
        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue("Explicit stop revokes the auto-stop timer", stopped.isEmpty())
    }

    @Test
    fun invalidPacketCancelsActiveStopTimer() = runTest {
        val animId = UUID.randomUUID()
        val stopped = mutableListOf<UUID>()
        val coordinator = LocalOneShotAnimationCoordinator(
            scope = this,
            resolveAnim = { testAnim(duration = 1.0f, loop = false) },
        )

        coordinator.authorize(listOf(animId), stopped)
        coordinator.onLocalAnimationsUpdated(listOf(animId to 1), packetValid = true)
        runCurrent()
        assertEquals(1, coordinator.activePendingTimerCountForTest())

        // Incomplete or unsequenced packet fails closed and cancels the active timer.
        coordinator.onLocalAnimationsUpdated(listOf(animId to 1), packetValid = false)
        runCurrent()
        assertEquals(0, coordinator.activePendingTimerCountForTest())

        advanceTimeBy(2_000L)
        runCurrent()
        assertTrue("Invalid packet must cancel active stop timer", stopped.isEmpty())
    }

    @Test
    fun avatarAnimationSourceListMustBeComplete() {
        val id = UUID.randomUUID()
        fun parse(sourceCount: Int?, actualSources: Int): Incoming.AvatarAnimation {
            val w = WireWriter()
            w.uuid(id)
            w.u8(0)
            if (sourceCount != null) w.u8(sourceCount)
            repeat(actualSources) { w.uuid(UUID.randomUUID()) }
            return Messages.parse(Msg.AvatarAnimation, w.toByteArray()) as Incoming.AvatarAnimation
        }
        assertTrue(!parse(null, 0).animationSourcesComplete)
        assertTrue(!parse(2, 1).animationSourcesComplete)
        assertTrue(parse(0, 0).animationSourcesComplete)
        assertTrue(parse(1, 1).animationSourcesComplete)
    }

    // ---- ViewerSession + AnimFetcher + FakeSim end-to-end tests --------------------------------

    private fun login(port: Int, agent: UUID) = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = "",
        firstName = "Anim",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun avatarAnimationPacket(
        avatarId: UUID,
        vararg entries: Pair<UUID, Int>,
        animationSources: List<UUID> = emptyList(),
        truncatedSources: Boolean = false,
    ): Outgoing {
        val w = WireWriter()
        w.uuid(avatarId)
        w.u8(entries.size)
        for ((id, seq) in entries) {
            w.uuid(id)
            w.s32(seq)
        }
        if (truncatedSources) {
            w.u8(animationSources.size + 1)
            for (source in animationSources) w.uuid(source)
        } else {
            w.u8(animationSources.size)
            for (source in animationSources) w.uuid(source)
            w.u8(0)
        }
        return Outgoing(Msg.AvatarAnimation, w.toByteArray(), reliable = true)
    }

    private fun parseAgentAnimationUpdates(body: ByteArray): List<Pair<UUID, Boolean>> {
        val r = WireReader(body)
        val _ = r.uuid() // agentId
        val _ = r.uuid() // sessionId
        val count = r.u8()
        return List(count) {
            val animId = r.uuid()
            val start = r.bool()
            animId to start
        }
    }

    @Test
    fun gestureAnimationWaitUnblocksViaSessionAutoStopWithoutRenderer() = runBlocking {
        val animId = UUID.randomUUID()
        val oneShotBytes = AnimDecoderTest.buildLegacyV01Anim(duration = 1.2f, loop = false)
        val httpFetchCount = AtomicInteger(0)
        val animHttp = FakeHttp { url, _ ->
            if (url.contains("animation_id=$animId")) {
                val _ = httpFetchCount.incrementAndGet()
                HttpResponse(200, oneShotBytes)
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val clock = FakeMonotonicClock(0L)

        FakeSim().use { sim ->
            val sc = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                http = animHttp,
                scope = sc,
                oneShotAnimationDelay = clock::awaitDelay,
            )
            session.animFetcher = AnimFetcher(
                http = animHttp,
                scope = sc,
                capability = { "http://127.0.0.1/viewer-asset" },
            )
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 2_000L
                session.gestureAnimWaitTimeoutMs = 15_000L

                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "OneShotWave",
                    steps = listOf(
                        GestureStep.Animation("wave", animId, stop = false),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("wave-finished"),
                    ),
                    loaded = true,
                )

                val playback = async { session.executeGestureSteps(gesture) }

                // 1. Viewer sends AgentAnimation(start = true) for the gesture step.
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == animId && start }
                }

                // 2. Simulator echoes AvatarAnimation with the one-shot clip active.
                sim.inject(avatarAnimationPacket(sim.agent, animId to 1))

                // 3. Coordinator resolves clip duration (1,200ms) and suspends on clock.
                clock.awaitWaiter(timeoutMs = 2_000L)
                assertEquals(listOf(1_200L), clock.recordedDelays)
                assertEquals(1, httpFetchCount.get())

                // 4. Advance virtual timer to clip end -> session sends AgentAnimation(start = false).
                clock.advanceBy(1_200L)
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == animId && !start }
                }

                // 5. Simulator clears the animation upon receiving stop -> gesture advances immediately.
                sim.inject(avatarAnimationPacket(sim.agent))
                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "wave-finished" }
                assertEquals("wave-finished", chat)
                playback.await()
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun oneShotAnimationAutoStopsAndDisconnectCancelsPendingTimer() = runBlocking {
        val oneShotId = UUID.randomUUID()
        val loopingId = UUID.randomUUID()
        val pendingId = UUID.randomUUID()
        val staleEpochId = UUID.randomUUID()
        val oneShotBytes = AnimDecoderTest.buildLegacyV01Anim(duration = 0.8f, loop = false)
        val loopingBytes = AnimDecoderTest.buildLegacyV01Anim(duration = 0.8f, loop = true)
        val animHttp = FakeHttp { url, _ ->
            when {
                url.contains("animation_id=$oneShotId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$pendingId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$staleEpochId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$loopingId") -> HttpResponse(200, loopingBytes)
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val clock = FakeMonotonicClock(0L)

        FakeSim().use { sim ->
            val sc = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                http = animHttp,
                scope = sc,
                oneShotAnimationDelay = clock::awaitDelay,
            )
            session.animFetcher = AnimFetcher(
                http = animHttp,
                scope = sc,
                capability = { "http://127.0.0.1/viewer-asset" },
            )
            try {
                session.connect(login(sim.socket.localPort, sim.agent))

                // Explicit viewer starts precede their simulator acknowledgement.
                session.sendOneShotAnimation(oneShotId)
                session.sendOneShotAnimation(loopingId)
                sim.inject(avatarAnimationPacket(sim.agent, oneShotId to 1, loopingId to 2))
                clock.awaitWaiter(timeoutMs = 2_000L)
                assertEquals(listOf(800L), clock.recordedDelays)

                clock.advanceBy(800L)
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == oneShotId && !start }
                }
                clock.awaitNoWaiters(timeoutMs = 2_000L)

                // The common animation-epoch transition cancels expiry and must never
                // send an old-epoch stop through the current circuit.
                session.sendOneShotAnimation(staleEpochId)
                sim.inject(avatarAnimationPacket(sim.agent, staleEpochId to 3, loopingId to 2))
                clock.awaitWaiter(timeoutMs = 2_000L)
                session.advanceSimulatorAnimationEpoch()
                clock.advanceBy(800L)
                clock.awaitNoWaiters(timeoutMs = 2_000L)

                // Start another one-shot animation, then disconnect before it completes.
                session.sendOneShotAnimation(pendingId)
                sim.inject(avatarAnimationPacket(sim.agent, pendingId to 4, loopingId to 2))
                clock.awaitWaiter(timeoutMs = 2_000L)

                session.logout()
                clock.awaitNoWaiters(timeoutMs = 2_000L)
                assertEquals(0, session.localOneShotAnimationCoordinator.activePendingTimerCountForTest())

                // Advancing clock after disconnect must not send any stop packet.
                clock.advanceBy(5_000L)
                val stopPacketsForPendingOrLoop = sim.packets
                    .filter { (msgId, _) -> msgId == Msg.AgentAnimation }
                    .flatMap { (_, body) -> parseAgentAnimationUpdates(body) }
                    .filter { (id, start) -> !start && (id == pendingId || id == loopingId || id == staleEpochId) }
                assertTrue("Disconnected, stale epoch, or looping anim must not send stop", stopPacketsForPendingOrLoop.isEmpty())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun gestureAnimationWaitUnblocksWithActiveAttachmentAnimationSources() = runBlocking {
        val gestureAnimId = UUID.randomUUID()
        val scriptedAnimId = UUID.randomUUID()
        val hudSourceId = UUID.randomUUID()
        val furnitureSourceId = UUID.randomUUID()
        val activeSources = listOf(hudSourceId, furnitureSourceId)
        val oneShotBytes = AnimDecoderTest.buildLegacyV01Anim(duration = 1.2f, loop = false)
        val httpFetchCount = AtomicInteger(0)
        val animHttp = FakeHttp { url, _ ->
            when {
                url.contains("animation_id=$gestureAnimId") -> {
                    val _ = httpFetchCount.incrementAndGet()
                    HttpResponse(200, oneShotBytes)
                }

                url.contains("animation_id=$scriptedAnimId") -> {
                    val _ = httpFetchCount.incrementAndGet()
                    HttpResponse(200, oneShotBytes)
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val clock = FakeMonotonicClock(0L)

        FakeSim().use { sim ->
            val sc = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                http = animHttp,
                scope = sc,
                oneShotAnimationDelay = clock::awaitDelay,
            )
            session.animFetcher = AnimFetcher(
                http = animHttp,
                scope = sc,
                capability = { "http://127.0.0.1/viewer-asset" },
            )
            try {
                session.connect(login(sim.socket.localPort, sim.agent))
                session.gestureAnimStartAckTimeoutMs = 2_000L
                session.gestureAnimWaitTimeoutMs = 15_000L

                // Worn HUD/furniture already has an active scripted animation.
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 10,
                        animationSources = activeSources,
                    ),
                )
                val _ = withTimeout(2_000L) {
                    session.selfActiveAnimations.first { scriptedAnimId in it }
                }

                val gesture = ActiveGesture(
                    itemId = UUID.randomUUID(),
                    assetId = UUID.randomUUID(),
                    name = "WaveWithHud",
                    steps = listOf(
                        GestureStep.Animation("wave", gestureAnimId, stop = false),
                        GestureStep.Wait(waitSeconds = 0f, waitForAnimations = true, waitForTime = false),
                        GestureStep.Chat("wave-with-hud-finished"),
                    ),
                    loaded = true,
                )

                val playback = async { session.executeGestureSteps(gesture) }

                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == gestureAnimId && start }
                }

                // Simulator echoes both the scripted attachment animation and the gesture animation
                // along with non-empty animationSources.
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 10,
                        gestureAnimId to 1,
                        animationSources = activeSources,
                    ),
                )

                clock.awaitWaiter(timeoutMs = 2_000L)
                assertEquals(listOf(1_200L), clock.recordedDelays)
                assertEquals("Only viewer-started gesture animation should be fetched", 1, httpFetchCount.get())

                clock.advanceBy(1_200L)
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == gestureAnimId && !start }
                }

                // Simulator drops only the gesture animation while the scripted attachment clip stays active.
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 10,
                        animationSources = activeSources,
                    ),
                )
                val chat = sim.awaitChat(timeoutMs = 2_000L) { it == "wave-with-hud-finished" }
                assertEquals("wave-with-hud-finished", chat)
                playback.await()

                val scriptedStops = sim.packets
                    .filter { (msgId, _) -> msgId == Msg.AgentAnimation }
                    .flatMap { (_, body) -> parseAgentAnimationUpdates(body) }
                    .filter { (id, start) -> !start && id == scriptedAnimId }
                assertTrue("Unsolicited scripted animation must never be auto-stopped", scriptedStops.isEmpty())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun oneShotAnimationAutoStopsWithActiveSourcesAndFailsClosedOnIncompletePacket() = runBlocking {
        val oneShotId = UUID.randomUUID()
        val scriptedAnimId = UUID.randomUUID()
        val truncatedId = UUID.randomUUID()
        val cancelledByTruncatedId = UUID.randomUUID()
        val attachmentSourceId = UUID.randomUUID()
        val activeSources = listOf(attachmentSourceId)
        val oneShotBytes = AnimDecoderTest.buildLegacyV01Anim(duration = 0.8f, loop = false)
        val animHttp = FakeHttp { url, _ ->
            when {
                url.contains("animation_id=$oneShotId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$scriptedAnimId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$truncatedId") -> HttpResponse(200, oneShotBytes)
                url.contains("animation_id=$cancelledByTruncatedId") -> HttpResponse(200, oneShotBytes)
                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val clock = FakeMonotonicClock(0L)

        FakeSim().use { sim ->
            val sc = CoroutineScope(coroutineContext + SupervisorJob())
            val session = createTestViewerSession(
                http = animHttp,
                scope = sc,
                oneShotAnimationDelay = clock::awaitDelay,
            )
            session.animFetcher = AnimFetcher(
                http = animHttp,
                scope = sc,
                capability = { "http://127.0.0.1/viewer-asset" },
            )
            try {
                session.connect(login(sim.socket.localPort, sim.agent))

                // 1. Play in World (sendOneShotAnimation) auto-stops even when animationSources is populated.
                session.sendOneShotAnimation(oneShotId)
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 5,
                        oneShotId to 1,
                        animationSources = activeSources,
                    ),
                )
                clock.awaitWaiter(timeoutMs = 2_000L)
                assertEquals(listOf(800L), clock.recordedDelays)

                clock.advanceBy(800L)
                val _ = sim.awaitPacketMatching(timeoutMs = 2_000L) { (msgId, body) ->
                    msgId == Msg.AgentAnimation &&
                        parseAgentAnimationUpdates(body).any { (id, start) -> id == oneShotId && !start }
                }
                clock.awaitNoWaiters(timeoutMs = 2_000L)

                // 2. Incomplete (truncated) AvatarAnimation packet fails closed for a pending authorization.
                val followUpSources = listOf(attachmentSourceId, UUID.randomUUID())
                session.sendOneShotAnimation(truncatedId)
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 5,
                        truncatedId to 2,
                        animationSources = activeSources,
                        truncatedSources = true,
                    ),
                )
                val _ = withTimeout(2_000L) {
                    session.selfActiveAnimations.first { truncatedId in it }
                }
                // Follow-up complete packet repeating the same sequence must not retroactively authorize it.
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 5,
                        truncatedId to 2,
                        animationSources = followUpSources,
                    ),
                )
                val _ = withTimeout(2_000L) {
                    session.selfAnimationSources.first { it == followUpSources }
                }
                assertEquals(0, session.localOneShotAnimationCoordinator.activePendingTimerCountForTest())

                // 3. Incomplete packet mid-flight cancels an already-scheduled stop timer.
                session.sendOneShotAnimation(cancelledByTruncatedId)
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 5,
                        cancelledByTruncatedId to 3,
                        animationSources = activeSources,
                    ),
                )
                clock.awaitWaiter(timeoutMs = 2_000L)
                sim.inject(
                    avatarAnimationPacket(
                        sim.agent,
                        scriptedAnimId to 5,
                        cancelledByTruncatedId to 3,
                        animationSources = activeSources,
                        truncatedSources = true,
                    ),
                )
                clock.awaitNoWaiters(timeoutMs = 2_000L)
                assertEquals(0, session.localOneShotAnimationCoordinator.activePendingTimerCountForTest())

                clock.advanceBy(5_000L)
                val forbiddenStops = sim.packets
                    .filter { (msgId, _) -> msgId == Msg.AgentAnimation }
                    .flatMap { (_, body) -> parseAgentAnimationUpdates(body) }
                    .filter { (id, start) ->
                        !start && (id == scriptedAnimId || id == truncatedId || id == cancelledByTruncatedId)
                    }
                assertTrue(
                    "Unsolicited scripted or truncated-packet animations must never auto-stop",
                    forbiddenStops.isEmpty(),
                )
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }
}
