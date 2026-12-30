package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.ReconnectAttemptResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class BackgroundHeartbeatWakeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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

    private class FakeNetworkMonitor(online: Boolean = true) : NetworkMonitor {
        private val _isOnline = MutableStateFlow(online)
        override val isOnline: StateFlow<Boolean> = _isOnline
        private val _isMetered = MutableStateFlow(false)
        override val isMetered: StateFlow<Boolean> = _isMetered
        private val _networkGeneration = MutableStateFlow(0L)
        override val networkGeneration: StateFlow<Long> = _networkGeneration
        override fun setOnlineStatus(online: Boolean) {
            _isOnline.value = online
        }
    }

    private class GatedDatagramSocket : DatagramSocket() {
        val gateEnabled = AtomicBoolean(false)
        val packetHitGate = CountDownLatch(1)
        val releaseGate = CountDownLatch(1)
        val transmittedPackets = AtomicInteger(0)

        override fun send(p: DatagramPacket) {
            if (gateEnabled.compareAndSet(true, false)) {
                packetHitGate.countDown()
                val _ = releaseGate.await(5, TimeUnit.SECONDS)
            }
            super.send(p)
            val _ = transmittedPackets.incrementAndGet()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun eventQueueWakeBackoffAndAwaitRetryStartWaitsForRetryWithoutWaitingForLongPoll() = runTest {
        val pollCalls = AtomicInteger(0)
        val firstFailureRecorded = CompletableDeferred<Unit>()
        val secondPollEntered = CompletableDeferred<Unit>()
        val longPollGate = CompletableDeferred<Unit>()
        val http = FakeHttp { _, _ ->
            val attempt = pollCalls.incrementAndGet()
            if (attempt == 1) {
                throw IOException("simulated transient failure")
            }
            val _ = secondPollEntered.complete(Unit)
            // Simulate a 30-second held long-poll that does NOT return during the keepalive wake.
            longPollGate.await()
            HttpResponse(404, ByteArray(0))
        }
        val eq = EventQueue(
            http = http,
            url = "https://sim/eventqueue",
            baseBackoffMs = 60_000L,
            maxTransientFailures = 5,
            clock = { testScheduler.currentTime },
        )
        val eqScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val job = eqScope.launch {
                val _ = eq.run(
                    scope = this,
                    onEvent = {},
                    onTransientFailure = { _, _ ->
                        val _ = firstFailureRecorded.complete(Unit)
                    },
                )
            }
            runCurrent()
            assertTrue("Expected first EventQueue poll to fail and enter backoff", firstFailureRecorded.isCompleted)
            assertEquals(1, pollCalls.get())
            assertFalse(secondPollEntered.isCompleted)
            assertEquals(0L, testScheduler.currentTime)

            // Suspending wake must wait until retry attempt starts, NOT until the long-poll returns.
            val wakeDeferred = async(StandardTestDispatcher(testScheduler)) {
                eq.wakeBackoffAndAwaitRetryStart(timeoutMs = 3_500L)
            }
            runCurrent()

            assertTrue("Expected wakeBackoffAndAwaitRetryStart to complete", wakeDeferred.isCompleted)
            assertTrue("Expected wakeBackoffAndAwaitRetryStart to return true", wakeDeferred.await())
            assertTrue("Expected retry poll to have entered http.post", secondPollEntered.isCompleted)
            assertFalse("Must not wait for 30s long-poll response", longPollGate.isCompleted)
            assertEquals(0L, testScheduler.currentTime)
            assertEquals(2, pollCalls.get())

            // Calling again while already inside the long-poll (not in backoff) returns immediately.
            val idleWake = async(StandardTestDispatcher(testScheduler)) {
                eq.wakeBackoffAndAwaitRetryStart(timeoutMs = 3_500L)
            }
            runCurrent()
            assertTrue(idleWake.isCompleted)
            assertFalse("Not in backoff should return false immediately", idleWake.await())

            val _ = longPollGate.complete(Unit)
            runCurrent()
            job.cancel()
        } finally {
            eqScope.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun autoReconnectWakeScheduledBackoffAndAwaitWaitsUntilLeavingScheduledOnStandardTestDispatcher() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val net = FakeNetworkMonitor(online = true)
        val elapsed = AtomicLong(100_000L)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = net,
            maxAttempts = 3,
            baseDelayMs = 30_000L,
            maxDelayMs = 30_000L,
            monotonicClock = elapsed::get,
        )
        val attemptEntered = CompletableDeferred<Unit>()
        val attemptGate = CompletableDeferred<Unit>()

        try {
            val started = controller.start(
                shouldContinue = { true },
                attemptReconnect = {
                    val _ = attemptEntered.complete(Unit)
                    attemptGate.await()
                    ReconnectAttemptResult.CONNECTED
                },
            )
            assertTrue(started)
            runCurrent()
            assertTrue("Expected Scheduled state", controller.state.value is AutoReconnectState.Scheduled)
            assertFalse(attemptEntered.isCompleted)

            // Simulate Doze clock advancing to the scheduled deadline while coroutine delay stayed frozen.
            elapsed.set(130_000L)
            val wakeDeferred = async(dispatcher) {
                controller.wakeScheduledBackoffAndAwait(timeoutMs = 3_500L)
            }
            // Before the non-eager dispatcher runs, wakeDeferred must NOT have completed yet.
            assertFalse(wakeDeferred.isCompleted)

            runCurrent()
            assertTrue("Expected wakeScheduledBackoffAndAwait to complete", wakeDeferred.isCompleted)
            assertTrue("Expected wakeScheduledBackoffAndAwait to return true", wakeDeferred.await())
            assertTrue(
                "Expected AutoReconnectController to leave Scheduled and enter Attempting",
                controller.state.value is AutoReconnectState.Attempting,
            )
            assertTrue(attemptEntered.isCompleted)
            assertEquals(0L, testScheduler.currentTime)

            val _ = attemptGate.complete(Unit)
            runCurrent()
        } finally {
            controller.cancel()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun autoReconnectWakeScheduledBackoffAndAwaitGatesOnScheduledDeadlineAndPreservesScheduledState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val sc = CoroutineScope(SupervisorJob() + dispatcher)
        val net = FakeNetworkMonitor(online = true)
        val elapsed = AtomicLong(50_000L)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = net,
            maxAttempts = 3,
            baseDelayMs = 30_000L,
            maxDelayMs = 30_000L,
            monotonicClock = elapsed::get,
        )
        val attempts = AtomicInteger(0)
        val attemptGate = CompletableDeferred<Unit>()

        try {
            val started = controller.start(
                shouldContinue = { true },
                attemptReconnect = {
                    val count = attempts.incrementAndGet()
                    if (count == 1) {
                        ReconnectAttemptResult.RETRY
                    } else {
                        attemptGate.await()
                        ReconnectAttemptResult.CONNECTED
                    }
                },
            )
            assertTrue(started)
            runCurrent()
            val firstScheduled = controller.state.value as AutoReconnectState.Scheduled
            assertEquals(80_000L, firstScheduled.scheduledDeadlineElapsedMs)

            // Before the deadline elapses, wakeScheduledBackoffAndAwait must return false without waking.
            elapsed.set(79_999L)
            val earlyWake = async(dispatcher) {
                controller.wakeScheduledBackoffAndAwait(timeoutMs = 3_500L)
            }
            runCurrent()
            assertFalse("Early alarm must not wake controller before scheduledDeadlineElapsedMs", earlyWake.await())
            assertEquals(firstScheduled, controller.state.value)
            assertEquals(0, attempts.get())

            // At exact deadline equality, wakeScheduledBackoffAndAwait wakes the controller.
            elapsed.set(80_000L)
            val dueWake = async(dispatcher) {
                controller.wakeScheduledBackoffAndAwait(timeoutMs = 3_500L)
            }
            runCurrent()
            assertTrue("Due alarm must wake controller when monotonicClock >= deadline", dueWake.await())
            assertEquals(1, attempts.get())

            // Second attempt is now Scheduled for 80_000 + 30_000 = 110_000L.
            val secondScheduled = controller.state.value as AutoReconnectState.Scheduled
            assertEquals(110_000L, secondScheduled.scheduledDeadlineElapsedMs)

            // Unconditional wakeScheduledBackoff() (Doze exit / foreground return) still wakes early.
            elapsed.set(85_000L)
            controller.wakeScheduledBackoff()
            runCurrent()
            assertEquals(2, attempts.get())
            assertTrue(controller.state.value is AutoReconnectState.Attempting)

            val _ = attemptGate.complete(Unit)
            runCurrent()
        } finally {
            controller.cancel()
            sc.cancel()
        }
    }

    @Test
    fun onBackgroundHeartbeatAndFlushWaitsForLoopsAndRealAsyncUdpTransmission(): Unit = runBlocking {
        val rootSim = FakeSim("RootHeartbeatSim")
        val childSim = FakeSim("ChildHeartbeatSim")
        val executor = Executors.newFixedThreadPool(2)
        val asyncDispatcher = executor.asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + asyncDispatcher)
        val fakeMono = AtomicLong(1_000L)
        val eqAttempts = AtomicInteger(0)
        val firstEqFailure = CompletableDeferred<Unit>()
        val secondEqEntered = CompletableDeferred<Unit>()
        val eqLongPollGate = CompletableDeferred<Unit>()

        val http = FakeHttp { url, _ ->
            when (url) {
                "https://sim/seed" -> HttpResponse(
                    200,
                    "<llsd><map><key>EventQueueGet</key><string>https://sim/eq</string></map></llsd>".toByteArray(),
                )

                "https://sim/eq" -> {
                    val attempt = eqAttempts.incrementAndGet()
                    if (attempt == 1) {
                        val _ = firstEqFailure.complete(Unit)
                        throw IOException("simulated transient eq failure")
                    }
                    val _ = secondEqEntered.complete(Unit)
                    // Hold like a real 30-second long-poll so the test proves heartbeat does not wait for HTTP reply.
                    eqLongPollGate.await()
                    HttpResponse(404, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        var rootCircuit: Circuit? = null
        var rootSocket: GatedDatagramSocket? = null
        val childCircuits = CopyOnWriteArrayList<Circuit>()
        val session = createTestViewerSession(
            http = http,
            scope = sc,
            circuitFactory = { s, h, p ->
                val gated = if (p == rootSim.socket.localPort) GatedDatagramSocket().also { rootSocket = it } else null
                Circuit(
                    scope = s,
                    remote = InetSocketAddress(InetAddress.getByName(h), p),
                    resendIntervalMs = 60_000L,
                    ackIntervalMs = 200L,
                    monotonicClock = fakeMono::get,
                    pingIntervalMs = 5_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    maintenanceDispatcher = asyncDispatcher,
                    socketFactory = { gated ?: DatagramSocket() },
                ).also { c ->
                    if (p == rootSim.socket.localPort) {
                        rootCircuit = c
                    } else if (p == childSim.socket.localPort) {
                        childCircuits += c
                    }
                }
            },
            monotonicClock = fakeMono::get,
            eventQueueBaseBackoffMs = 60_000L,
            backgroundPauseDelayMs = 10_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            // While DISCONNECTED, onBackgroundHeartbeatAndFlush() must be a safe no-op.
            assertEquals(ConnectionState.DISCONNECTED, session.state.value)
            session.onBackgroundHeartbeatAndFlush(timeoutMs = 1_000L)
            assertEquals(0L, session.agentUpdateLoopWakeCount.value)
            assertEquals(0L, session.watchdogWakeCount.value)

            withTimeout(5_000L) {
                session.connect(login(rootSim.socket.localPort, rootSim.agent, seed = "https://sim/seed"))
            }
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val childHandle = (256_256L shl 32) or 256_000L
            session.enableChild("127.0.0.1", childSim.socket.localPort, circuitCode = 99, handle = childHandle)
            val root = requireNotNull(rootCircuit)
            val gatedSocket = requireNotNull(rootSocket)
            val child = childCircuits.single()

            // Wait for initial EventQueue poll failure so EventQueue.run() is suspended in its 60s retry backoff.
            withTimeout(5_000L) { firstEqFailure.await() }
            // Drain initial connect traffic so our gate intercepts the post-wake keepalive packets.
            assertTrue(root.awaitSendQueueDrain(2_000L))
            assertTrue(child.awaitSendQueueDrain(2_000L))

            val rootWakesBefore = root.maintenanceWakeCount
            val childWakesBefore = child.maintenanceWakeCount
            val agentWakesBefore = session.agentUpdateLoopWakeCount.value
            val watchdogWakesBefore = session.watchdogWakeCount.value
            val packetsBefore = gatedSocket.transmittedPackets.get()

            // Advance fake monotonic clock past ping silence so maintenanceLoop enqueues StartPingCheck too.
            fakeMono.addAndGet(30_000L)
            gatedSocket.gateEnabled.set(true)

            val heartbeatJob = async(asyncDispatcher) {
                session.onBackgroundHeartbeatAndFlush(timeoutMs = 3_500L)
            }

            // Wait until the woken UDP datagram reaches DatagramSocket.send() on Dispatchers.IO.
            assertTrue(
                "Expected post-wake UDP datagram to reach DatagramSocket.send()",
                gatedSocket.packetHitGate.await(3, TimeUnit.SECONDS),
            )
            // While DatagramSocket.send() is still in flight, onBackgroundHeartbeatAndFlush() MUST still be suspended.
            assertFalse(
                "onBackgroundHeartbeatAndFlush() must not return before UDP socket transmission completes",
                heartbeatJob.isCompleted,
            )

            // Release the UDP socket gate: heartbeat must now complete promptly without waiting for EventQueue long-poll.
            gatedSocket.releaseGate.countDown()
            withTimeout(3_000L) { heartbeatJob.await() }

            assertTrue(
                "Expected UDP packets to finish transmitting before heartbeat returned",
                gatedSocket.transmittedPackets.get() > packetsBefore,
            )
            assertTrue(
                "Expected root Circuit.maintenanceLoop() to complete a post-wake tick",
                root.maintenanceWakeCount > rootWakesBefore,
            )
            assertTrue(
                "Expected child Circuit.maintenanceLoop() to complete a post-wake tick",
                child.maintenanceWakeCount > childWakesBefore,
            )
            assertTrue(
                "Expected ViewerSession.agentUpdateLoop() to complete a post-wake tick",
                session.agentUpdateLoopWakeCount.value > agentWakesBefore,
            )
            assertTrue(
                "Expected ViewerSession.watchdog() to complete a post-wake tick",
                session.watchdogWakeCount.value > watchdogWakesBefore,
            )
            assertTrue(
                "Expected backed-off EventQueue.run() to begin its retry attempt",
                secondEqEntered.isCompleted,
            )
            assertFalse(
                "Expected heartbeat not to wait for EventQueue 30s long-poll completion",
                eqLongPollGate.isCompleted,
            )
        } finally {
            rootSocket?.releaseGate?.countDown()
            val _ = eqLongPollGate.complete(Unit)
            sc.cancel()
            val _ = executor.shutdownNow()
            rootSim.close()
            childSim.close()
        }
    }

    @Test
    fun onBackgroundHeartbeatAndFlushReturnsWithinTimeoutWhenSocketStalls(): Unit = runBlocking {
        val rootSim = FakeSim("StalledSocketSim")
        val executor = Executors.newFixedThreadPool(2)
        val asyncDispatcher = executor.asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + asyncDispatcher)
        val fakeMono = AtomicLong(1_000L)
        val stalledSocket = GatedDatagramSocket()
        var rootCircuit: Circuit? = null

        val session = createTestViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = sc,
            circuitFactory = { s, h, p ->
                Circuit(
                    scope = s,
                    remote = InetSocketAddress(InetAddress.getByName(h), p),
                    resendIntervalMs = 60_000L,
                    ackIntervalMs = 200L,
                    monotonicClock = fakeMono::get,
                    pingIntervalMs = 5_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    maintenanceDispatcher = asyncDispatcher,
                    socketFactory = { stalledSocket },
                ).also { rootCircuit = it }
            },
            monotonicClock = fakeMono::get,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            withTimeout(5_000L) {
                session.connect(login(rootSim.socket.localPort, rootSim.agent))
            }
            assertTrue(requireNotNull(rootCircuit).awaitSendQueueDrain(2_000L))

            // Stall the UDP socket on the next send and ensure the heartbeat returns cleanly within timeoutMs.
            stalledSocket.gateEnabled.set(true)
            val startNs = System.nanoTime()
            withTimeout(2_000L) {
                session.onBackgroundHeartbeatAndFlush(timeoutMs = 200L)
            }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertTrue("Expected stalled heartbeat to return well under 2,000ms (was ${elapsedMs}ms)", elapsedMs < 1_500L)
        } finally {
            stalledSocket.releaseGate.countDown()
            sc.cancel()
            val _ = executor.shutdownNow()
            rootSim.close()
        }
    }

    @Test
    fun onBackgroundHeartbeatAndFlushExitsEarlyWhenCircuitClosesMidHeartbeat(): Unit = runBlocking {
        val rootSim = FakeSim("DisconnectMidHeartbeatSim")
        val executor = Executors.newFixedThreadPool(2)
        val asyncDispatcher = executor.asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + asyncDispatcher)
        val fakeMono = AtomicLong(1_000L)
        val gatedSocket = GatedDatagramSocket()
        var rootCircuit: Circuit? = null

        val session = createTestViewerSession(
            http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) },
            scope = sc,
            circuitFactory = { s, h, p ->
                Circuit(
                    scope = s,
                    remote = InetSocketAddress(InetAddress.getByName(h), p),
                    resendIntervalMs = 60_000L,
                    ackIntervalMs = 200L,
                    monotonicClock = fakeMono::get,
                    pingIntervalMs = 5_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    maintenanceDispatcher = asyncDispatcher,
                    socketFactory = { gatedSocket },
                ).also { rootCircuit = it }
            },
            monotonicClock = fakeMono::get,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        try {
            withTimeout(5_000L) {
                session.connect(login(rootSim.socket.localPort, rootSim.agent))
            }
            val root = requireNotNull(rootCircuit)
            assertTrue(root.awaitSendQueueDrain(2_000L))

            gatedSocket.gateEnabled.set(true)
            val startNs = System.nanoTime()
            val heartbeatJob = async(asyncDispatcher) {
                session.onBackgroundHeartbeatAndFlush(timeoutMs = 3_500L)
            }
            assertTrue(gatedSocket.packetHitGate.await(3, TimeUnit.SECONDS))
            assertFalse(heartbeatJob.isCompleted)

            // Close the circuit and unblock the socket mid-heartbeat: must return early rather than waiting 3,500ms.
            root.close()
            gatedSocket.releaseGate.countDown()
            withTimeout(2_000L) { heartbeatJob.await() }
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
            assertTrue("Expected early exit on circuit close (was ${elapsedMs}ms)", elapsedMs < 2_500L)
        } finally {
            gatedSocket.releaseGate.countDown()
            sc.cancel()
            val _ = executor.shutdownNow()
            rootSim.close()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun eventQueueWakeBackoffAndAwaitRetryStartWaitsForQueuedHookBeforeReturning() = runTest {
        val pollCalls = AtomicInteger(0)
        val firstFailureRecorded = CompletableDeferred<Unit>()
        val secondPostEntered = CompletableDeferred<Unit>()
        val releaseQueueGate = CompletableDeferred<Unit>()
        val longPollGate = CompletableDeferred<Unit>()
        val http = object : app.linkpoint.core.net.Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = postWithQueuedHook(url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun postWithQueuedHook(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
                onQueued: () -> Unit,
            ): HttpResponse {
                val attempt = pollCalls.incrementAndGet()
                if (attempt == 1) {
                    onQueued()
                    throw IOException("simulated transient failure")
                }
                val _ = secondPostEntered.complete(Unit)
                // Simulate switching to Dispatchers.IO before call.enqueue(...) completes.
                releaseQueueGate.await()
                onQueued()
                longPollGate.await()
                return HttpResponse(404, ByteArray(0))
            }
        }
        val eq = EventQueue(
            http = http,
            url = "https://sim/eventqueue",
            baseBackoffMs = 60_000L,
            maxTransientFailures = 5,
            clock = { testScheduler.currentTime },
        )
        val eqScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        try {
            val job = eqScope.launch {
                val _ = eq.run(
                    scope = this,
                    onEvent = {},
                    onTransientFailure = { _, _ ->
                        val _ = firstFailureRecorded.complete(Unit)
                    },
                )
            }
            runCurrent()
            assertTrue(firstFailureRecorded.isCompleted)

            val wakeDeferred = async(StandardTestDispatcher(testScheduler)) {
                eq.wakeBackoffAndAwaitRetryStart(timeoutMs = 3_500L)
            }
            runCurrent()

            assertTrue("Retry should have entered postWithQueuedHook", secondPostEntered.isCompleted)
            assertFalse(
                "wakeBackoffAndAwaitRetryStart must wait until onQueued fires after call.enqueue",
                wakeDeferred.isCompleted,
            )

            val _ = releaseQueueGate.complete(Unit)
            runCurrent()

            assertTrue("wakeBackoffAndAwaitRetryStart should complete once onQueued fires", wakeDeferred.isCompleted)
            assertTrue(wakeDeferred.await())
            assertFalse("Must still not wait for held long-poll response", longPollGate.isCompleted)

            val _ = longPollGate.complete(Unit)
            runCurrent()
            job.cancel()
        } finally {
            eqScope.cancel()
        }
    }

    @Test
    fun circuitWakeMaintenanceAndAwaitIgnoresStaleInFlightTickAndWaitsForPostWakeTick(): Unit = runBlocking {
        val executor = Executors.newFixedThreadPool(2)
        val asyncDispatcher = executor.asCoroutineDispatcher()
        val sc = CoroutineScope(SupervisorJob() + asyncDispatcher)
        val clockCalls = AtomicInteger(0)
        val pauseFirstTick = AtomicBoolean(false)
        val firstTickPaused = CountDownLatch(1)
        val releaseFirstTick = CountDownLatch(1)
        val postWakeTickEntered = CountDownLatch(1)
        val postWakeTickFlag = AtomicBoolean(false)
        val dummyPeer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        var circuitRef: Circuit? = null
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress(InetAddress.getByName("127.0.0.1"), dummyPeer.localPort),
            resendIntervalMs = 60_000L,
            ackIntervalMs = 200L,
            monotonicClock = {
                val call = clockCalls.incrementAndGet()
                val wakeCount = circuitRef?.maintenanceWakeCount ?: 0L
                if (wakeCount >= 1L && pauseFirstTick.compareAndSet(true, false)) {
                    firstTickPaused.countDown()
                    val _ = releaseFirstTick.await(5, TimeUnit.SECONDS)
                } else if (postWakeTickFlag.get() && wakeCount >= 2L) {
                    postWakeTickEntered.countDown()
                }
                1_000L + call
            },
            pingIntervalMs = 60_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maintenanceDispatcher = asyncDispatcher,
        ).also { circuitRef = it }
        try {
            circuit.start()
            // Trigger an initial maintenance tick and pause it mid-tick before completion updates.
            pauseFirstTick.set(true)
            circuit.wakeMaintenance()
            assertTrue("Expected initial tick to pause inside monotonicClock", firstTickPaused.await(3, TimeUnit.SECONDS))

            // Start wakeMaintenanceAndAwait while the stale tick is still in flight.
            val wakeJob = async(asyncDispatcher) {
                circuit.wakeMaintenanceAndAwait(timeoutMs = 3_500L)
            }
            // Wait until wakeMaintenanceAndAwait has registered its wake generation.
            withTimeout(2_000L) {
                val _ = circuit.maintenanceWakeRequestCountFlow.first { it >= 2L }
            }
            assertFalse("wakeMaintenanceAndAwait must not complete while stale tick is paused", wakeJob.isCompleted)

            // Allow the stale tick to finish, and track whether a post-wake tick executes.
            postWakeTickFlag.set(true)
            releaseFirstTick.countDown()

            val result = withTimeout(3_000L) { wakeJob.await() }
            assertTrue("Expected wakeMaintenanceAndAwait to succeed after post-wake tick", result)
            assertTrue(
                "Expected a post-wake maintenance tick to run after the stale tick completed",
                postWakeTickEntered.await(1, TimeUnit.SECONDS),
            )
            assertTrue(
                "Expected at least 2 completed maintenance wake ticks (stale + post-wake), got ${circuit.maintenanceWakeCount}",
                circuit.maintenanceWakeCount >= 2L,
            )
        } finally {
            releaseFirstTick.countDown()
            circuit.close()
            sc.cancel()
            val _ = executor.shutdownNow()
            dummyPeer.close()
        }
    }
}
