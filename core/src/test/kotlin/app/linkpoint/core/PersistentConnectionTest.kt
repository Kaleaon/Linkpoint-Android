package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.ErrorRecoveryManager
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.net.SimEvent
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for Lumiya-style persistent connection mechanics:
 * 1. UDP StartPingCheck / CompletePingCheck keepalive exchange & ping-timeout detection.
 * 2. Periodic AgentUpdate heartbeats (including while backgrounded/paused).
 * 3. Background bandwidth throttling (AgentPause 10s debounce + cancel + immediate AgentResume).
 * 4. Resilient HTTP EventQueueGet long-polling (SocketTimeoutException, offline recovery, handover ack preservation).
 * 5. AutoReconnectController bounded exponential backoff, offline wait, handover wakeups, and abort/cancel.
 */
class PersistentConnectionTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun login(port: Int, agent: UUID, seed: String = "") = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private suspend fun <T> eventually(timeoutMs: Long = 5_000L, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(20)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    // ---- 1. UDP Keepalives & Ping Timeout/Retry Handling ------------------------------------

    @Test
    fun circuitExchangesPeriodicStartPingCheckAndCompletePingCheckAndTracksRtt(): Unit = runBlocking {
        FakeSim("PingSim").use { sim ->
            val sc = scope()
            val s = ViewerSession(
                http = noHttp,
                scope = sc,
                pingIntervalMs = 120L,
                pingTimeoutMs = 150L,
                maxMissedPings = 3,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                val c = s.currentCircuit!!
                eventually { sim.pingChecksSeen.takeIf { it.size >= 2 } }
                eventually { c.lastPongAt.takeIf { it > 0L } }
                assertEquals(0, c.unansweredPings)
                assertTrue("Expected non-negative RTT after CompletePingCheck", c.lastPingRttMs >= 0L)
                assertEquals(ConnectionState.CONNECTED, s.state.value)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun circuitEmitsPingTimeoutAndTriggersSessionRecoveryWhenPingsGoUnanswered(): Unit = runBlocking {
        FakeSim("SilentPingSim").use { sim ->
            val sc = scope()
            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, sc)
            val s = ViewerSession(
                http = noHttp,
                scope = sc,
                silenceTimeoutMs = 60_000L,
                watchdogIntervalMs = 60_000L,
                networkMonitor = monitor,
                errorRecoveryManager = recovery,
                reconnectProbeMs = 150L,
                pingIntervalMs = 80L,
                pingTimeoutMs = 80L,
                maxMissedPings = 3,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = CopyOnWriteArrayList<ViewerNotice>()
            val sawReconnecting = AtomicInteger(0)
            val noticeJob = sc.launch(start = CoroutineStart.UNDISPATCHED) { s.notices.collect { notices += it } }
            val stateJob = sc.launch(start = CoroutineStart.UNDISPATCHED) {
                s.state.collect { if (it == ConnectionState.RECONNECTING) sawReconnecting.incrementAndGet() }
            }
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                assertEquals(ConnectionState.CONNECTED, s.state.value)

                // Simulator stops replying to StartPingCheck and goes silent.
                sim.suppressPingReply = true
                sim.close()

                val disconnected = eventually(timeoutMs = 10_000L) {
                    notices.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                }
                assertTrue("Expected RECONNECTING before disconnect", sawReconnecting.get() >= 1)
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                assertFalse("Ping timeout disconnect must not be flagged as KickUser", disconnected.kicked)
            } finally {
                noticeJob.cancel()
                stateJob.cancel()
                sc.cancel()
            }
        }
    }

    @Test
    fun circuitDirectPingTimeoutResetsWhenCompletePingCheckArrives(): Unit = runBlocking {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { peer ->
            peer.soTimeout = 1_500
            val sc = scope()
            val circuit = Circuit(
                scope = sc,
                remote = InetSocketAddress("127.0.0.1", peer.localPort),
                ackIntervalMs = 40L,
                pingIntervalMs = 80L,
                pingTimeoutMs = 100L,
                maxMissedPings = 3,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val timeouts = CopyOnWriteArrayList<Int>()
            val timeoutJob = sc.launch(start = CoroutineStart.UNDISPATCHED) {
                circuit.pingTimeout.collect { timeouts += it }
            }
            circuit.start()
            try {
                // Receive first StartPingCheck and intentionally ignore it (missed = 1).
                val dp1 = DatagramPacket(ByteArray(2048), 2048)
                peer.receive(dp1)
                val p1 = PacketCodec.decode(dp1.data, dp1.length)
                assertEquals(Msg.StartPingCheck, p1.messageId)

                // Receive retry StartPingCheck and answer it with CompletePingCheck.
                val dp2 = DatagramPacket(ByteArray(2048), 2048)
                peer.receive(dp2)
                val p2 = PacketCodec.decode(dp2.data, dp2.length)
                assertEquals(Msg.StartPingCheck, p2.messageId)
                val pingId = p2.body[0].toInt() and 0xFF
                val pong = PacketCodec.encode(1, 0, Msg.CompletePingCheck, WireWriter().u8(pingId).toByteArray())
                peer.send(DatagramPacket(pong, pong.size, dp2.socketAddress))

                eventually { circuit.lastPongAt.takeIf { it > 0L } }
                assertEquals(0, circuit.unansweredPings)
                assertTrue("Should not emit pingTimeout after valid CompletePingCheck", timeouts.isEmpty())
            } finally {
                timeoutJob.cancel()
                circuit.close()
                sc.cancel()
            }
        }
    }

    // ---- 2 & 3. Background AgentPause (10s debounce), AgentResume & Periodic AgentUpdate ----

    @Test
    fun agentPauseDebouncesCancelsOnQuickReturnAndResumesImmediatelyAfterPause(): Unit = runBlocking {
        FakeSim("PauseSim").use { sim ->
            val sc = scope()
            val s = ViewerSession(
                http = noHttp,
                scope = sc,
                backgroundPauseDelayMs = 200L,
                agentUpdateIdleIntervalMs = 80L,
                agentUpdatePausedIntervalMs = 120L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                assertFalse(s.isAgentPaused.value)

                // 1) Brief background (< debounce window) followed by foreground return cancels timer: no AgentPause.
                s.setAppForeground(false)
                delay(70L)
                s.setAppForeground(true)
                delay(220L)
                assertFalse("Quick foreground return must cancel pending AgentPause", s.isAgentPaused.value)
                assertTrue("No AgentPause packet should be sent when timer was cancelled", sim.agentPauses.isEmpty())

                // 2) Stay backgrounded past debounce window -> AgentPause is sent with serial 1.
                s.setAppForeground(false)
                eventually { sim.agentPauses.firstOrNull() }
                assertTrue(s.isAgentPaused.value)
                assertEquals(listOf(1), sim.agentPauses.toList())

                // 3) While paused, periodic AgentUpdate heartbeats AND chat delivery stay alive.
                val updatesBefore = sim.agentUpdates.size
                eventually { sim.agentUpdates.size.takeIf { it >= updatesBefore + 2 } }
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        WireWriter().str1("Friend").uuid(UUID.randomUUID()).uuid(UUID.randomUUID())
                            .u8(1).u8(1).u8(1).vec3(0f, 0f, 0f).str2("hello while paused").toByteArray(),
                        true,
                    ),
                )
                eventually { s.chat.value.firstOrNull { it.text == "hello while paused" } }

                // 4) Returning to foreground immediately sends AgentResume (serial 2) + AgentUpdate.
                val updatesBeforeResume = sim.agentUpdates.size
                s.setAppForeground(true)
                assertFalse(s.isAgentPaused.value)
                eventually { sim.agentResumes.firstOrNull() }
                assertEquals(listOf(2), sim.agentResumes.toList())
                eventually { sim.agentUpdates.size.takeIf { it > updatesBeforeResume } }
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun agentPauseWireFormatMatchesSecondLifeTemplate() {
        val agent = UUID.randomUUID()
        val session = UUID.randomUUID()
        val pause = Messages.agentPause(agent, session, 7)
        val resume = Messages.agentResume(agent, session, 8)

        assertEquals(Msg.AgentPause, pause.id)
        assertTrue(pause.reliable)
        val pr = WireReader(pause.body)
        assertEquals(agent, pr.uuid())
        assertEquals(session, pr.uuid())
        assertEquals(7L, pr.u32())

        assertEquals(Msg.AgentResume, resume.id)
        assertTrue(resume.reliable)
        val rr = WireReader(resume.body)
        assertEquals(agent, rr.uuid())
        assertEquals(session, rr.uuid())
        assertEquals(8L, rr.u32())
    }

    // ---- 4. Resilient EventQueueGet Long-Polling --------------------------------------------

    @Test
    fun eventQueueSurvivesSocketReadTimeoutsAndPreservesAckAcrossOfflineRecovery(): Unit = runBlocking {
        val online = MutableStateFlow(true)
        val calls = AtomicInteger(0)
        val seenAcks = CopyOnWriteArrayList<Any?>()
        val events = CopyOnWriteArrayList<SimEvent>()

        val http = FakeHttp { _, body ->
            val parsed = Llsd.parseXml(body) as? Map<*, *>
            seenAcks += parsed?.get("ack")
            when (calls.incrementAndGet()) {
                1 -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("id" to 10, "events" to listOf(mapOf("message" to "FirstEvent", "body" to emptyMap<String, Any?>())))).toByteArray(),
                )
                2, 3, 4 -> throw SocketTimeoutException("Read timed out")
                5 -> {
                    online.value = false
                    throw IOException("Network dropped")
                }
                6 -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("id" to 11, "events" to listOf(mapOf("message" to "AfterTimeoutAndOffline", "body" to emptyMap<String, Any?>())))).toByteArray(),
                )
                else -> HttpResponse(410, ByteArray(0))
            }
        }

        val ackHistory = CopyOnWriteArrayList<Int>()
        val queue = EventQueue(
            http = http,
            url = "http://caps.test/eq",
            isOnline = online,
            maxTransientFailures = 2,
            baseBackoffMs = 5L,
            onAckUpdated = { ackHistory += it },
        )
        val sc = scope()
        try {
            val exitDeferred = sc.async { queue.run(sc, onEvent = { events += it }) }
            eventually { calls.get().takeIf { it >= 5 } }
            assertFalse(online.value)
            delay(50L)
            online.value = true

            val exit = withTimeout(5_000L) { exitDeferred.await() }
            assertEquals(EventQueueExit.GONE_404, exit)
            assertEquals(listOf("FirstEvent", "AfterTimeoutAndOffline"), events.map { it.message })
            assertEquals(listOf(10, 11), ackHistory.toList())
            // Ack 10 must be preserved across all 3 SocketTimeoutExceptions and the offline drop.
            assertEquals(10, seenAcks[1])
            assertEquals(10, seenAcks[2])
            assertEquals(10, seenAcks[3])
            assertEquals(10, seenAcks[4])
            assertEquals(10, seenAcks[5])
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun rebindActiveTransportRestartsEventQueuePreservingLastAckWithoutRePostingSeed(): Unit = runBlocking {
        FakeSim("EqHandoverSim").use { sim ->
            val sc = scope()
            val seedFetches = AtomicInteger(0)
            val eqCalls = AtomicInteger(0)
            val seenAcks = CopyOnWriteArrayList<Any?>()

            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) =
                    HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/seed") -> {
                        if (seedFetches.incrementAndGet() == 1) {
                            HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq")).toByteArray())
                        } else {
                            HttpResponse(404, ByteArray(0))
                        }
                    }
                    url.endsWith("/eq") -> {
                        val parsed = Llsd.parseXml(body) as? Map<*, *>
                        seenAcks += parsed?.get("ack")
                        val n = eqCalls.incrementAndGet()
                        if (n == 1) {
                            HttpResponse(200, Llsd.toXml(mapOf("id" to 77, "events" to emptyList<Any>())).toByteArray())
                        } else {
                            delay(2_000L)
                            HttpResponse(499, ByteArray(0))
                        }
                    }
                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, sc)
            val s = ViewerSession(
                http = http,
                scope = sc,
                networkMonitor = monitor,
                errorRecoveryManager = recovery,
                eventQueueBaseBackoffMs = 5L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                eventually { eqCalls.get().takeIf { it >= 2 } }

                // Handover rebind should cancel the hung poll #2 and immediately start poll #3 with ack=77.
                val callsBeforeRebind = eqCalls.get()
                assertTrue(s.rebindActiveTransport())
                eventually { eqCalls.get().takeIf { it > callsBeforeRebind } }
                assertEquals(1, seedFetches.get())
                assertEquals(77, seenAcks.last())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    // ---- 5. AutoReconnectController Backoff, Offline Wait, Handover Wakeup & Cancel ----------

    @Test
    fun autoReconnectControllerAppliesBoundedExponentialBackoffAndSucceeds(): Unit = runBlocking {
        val sc = scope()
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 5,
            baseDelayMs = 20L,
            maxDelayMs = 60L,
        )
        assertEquals(20L, controller.computeBackoffMs(1))
        assertEquals(40L, controller.computeBackoffMs(2))
        assertEquals(60L, controller.computeBackoffMs(3))
        assertEquals(60L, controller.computeBackoffMs(4))

        val observedStates = CopyOnWriteArrayList<AutoReconnectState>()
        val startedAttempts = CopyOnWriteArrayList<Int>()
        val stateJob = sc.launch(start = CoroutineStart.UNDISPATCHED) {
            controller.state.collect { observedStates += it }
        }
        val attempts = AtomicInteger(0)
        try {
            assertTrue(
                controller.start(
                    shouldContinue = { true },
                    onAttemptStarting = { attempt, _ -> startedAttempts += attempt },
                    attemptReconnect = { attempt ->
                        attempts.set(attempt)
                        delay(15L)
                        if (attempt < 3) ReconnectAttemptResult.RETRY else ReconnectAttemptResult.CONNECTED
                    },
                ),
            )
            eventually { attempts.get().takeIf { it == 3 } }
            eventually { controller.state.value.takeIf { it == AutoReconnectState.Idle } }
            assertEquals(listOf(1, 2, 3), startedAttempts.toList())
            assertTrue(observedStates.any { it is AutoReconnectState.Scheduled && it.attempt == 1 && it.delayMs == 20L })
            assertTrue(observedStates.any { it is AutoReconnectState.Scheduled && it.attempt == 2 && it.delayMs == 40L })
            assertTrue(observedStates.any { it is AutoReconnectState.Attempting && it.attempt == 3 })
        } finally {
            stateJob.cancel()
            controller.cancel()
            sc.cancel()
        }
    }

    @Test
    fun autoReconnectControllerWaitsOfflineAndWakesImmediatelyOnNetworkHandover(): Unit = runBlocking {
        val sc = scope()
        val monitor = BasicNetworkMonitor(initialOnline = false)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 3,
            baseDelayMs = 5_000L,
            maxDelayMs = 10_000L,
        )
        val attempts = AtomicInteger(0)
        try {
            controller.start(
                shouldContinue = { true },
                attemptReconnect = {
                    attempts.incrementAndGet()
                    ReconnectAttemptResult.CONNECTED
                },
            )
            eventually { controller.state.value as? AutoReconnectState.WaitingForNetwork }
            assertEquals(0, attempts.get())

            // Bring network online -> enters Scheduled(5000ms), then handover wakes it immediately.
            monitor.setOnlineStatus(true)
            eventually { controller.state.value as? AutoReconnectState.Scheduled }
            val t0 = System.currentTimeMillis()
            monitor.notifyNetworkHandover()
            eventually(timeoutMs = 2_000L) { attempts.get().takeIf { it == 1 } }
            val elapsed = System.currentTimeMillis() - t0
            assertTrue("Network handover should wake backoff immediately, took ${elapsed}ms", elapsed < 1_500L)
            eventually { controller.state.value.takeIf { it == AutoReconnectState.Idle } }
        } finally {
            controller.cancel()
            sc.cancel()
        }
    }

    @Test
    fun autoReconnectControllerStopsOnAbortAndExhaustion(): Unit = runBlocking {
        val sc = scope()
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 3,
            baseDelayMs = 5L,
            maxDelayMs = 10L,
        )
        try {
            // 1) Exhaustion after 3 failed attempts.
            val exhaustedCount = AtomicInteger(0)
            controller.start(
                shouldContinue = { true },
                attemptReconnect = { ReconnectAttemptResult.RETRY },
                onExhausted = { exhaustedCount.set(it) },
            )
            eventually { controller.state.value as? AutoReconnectState.Exhausted }
            assertEquals(3, exhaustedCount.get())

            // 2) Immediate abort (e.g. MFA required or auth rejected) returns to Idle without retrying.
            val abortAttempts = AtomicInteger(0)
            controller.start(
                shouldContinue = { true },
                attemptReconnect = {
                    abortAttempts.incrementAndGet()
                    ReconnectAttemptResult.ABORT
                },
            )
            eventually { abortAttempts.get().takeIf { it == 1 } }
            eventually { controller.state.value.takeIf { it == AutoReconnectState.Idle } }
            assertEquals(1, abortAttempts.get())
        } finally {
            controller.cancel()
            sc.cancel()
        }
    }
}
