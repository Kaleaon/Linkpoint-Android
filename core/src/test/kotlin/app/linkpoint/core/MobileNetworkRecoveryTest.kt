package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.ViewerNotice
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
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.SimEvent
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for mobile network handover, in-place UDP socket rebinding, supervised EventQueue
 * recovery, bounded watchdog reconnection, coroutine-cancellable HTTP, and teleport deadline/epoch guards.
 */
class MobileNetworkRecoveryTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun login(
        port: Int,
        agent: UUID,
        seed: String = "",
    ) = LoginResult(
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

    private suspend fun <T> eventually(
        timeoutMs: Long = 8_000,
        f: () -> T?,
    ): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun collectNotices(
        s: ViewerSession,
        scope: CoroutineScope,
    ): MutableList<ViewerNotice> {
        val list = CopyOnWriteArrayList<ViewerNotice>()
        scope.launch(start = CoroutineStart.UNDISPATCHED) { s.notices.collect { list += it } }
        return list
    }

    // ---- NetworkMonitor handover counter -----------------------------------------------------

    @Test
    fun networkMonitorIncrementsGenerationOnRestoreAndSeamlessHandover() {
        val monitor = BasicNetworkMonitor(initialOnline = true)
        assertEquals(0L, monitor.networkGeneration.value)

        // Seamless Wi-Fi -> Cellular handover while remaining online.
        monitor.notifyNetworkHandover()
        assertEquals(1L, monitor.networkGeneration.value)

        // Going offline does not increment generation; coming back online does.
        monitor.setOnlineStatus(false)
        assertFalse(monitor.isOnline.value)
        assertEquals(1L, monitor.networkGeneration.value)

        monitor.setOnlineStatus(true)
        assertTrue(monitor.isOnline.value)
        assertEquals(2L, monitor.networkGeneration.value)
    }

    // ---- Circuit in-place UDP socket rebinding ----------------------------------------------

    @Test
    fun circuitRebindReplacesSocketInPlacePreservesSequenceAndRetransmitsUnackedPackets(): Unit =
        runBlocking {
            val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
            peer.soTimeout = 3_000
            val sc = scope()
            val circuit =
                Circuit(
                    sc,
                    InetSocketAddress("127.0.0.1", peer.localPort),
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            circuit.start()
            try {
                val portBefore = circuit.localPort
                assertTrue("Expected bound port before rebind", portBefore > 0)

                // Send a reliable packet so it sits in pending (peer has not ACKed it yet).
                val reliablePayload =
                    Outgoing(
                        Msg.CompleteAgentMovement,
                        WireWriter()
                            .uuid(UUID.randomUUID())
                            .uuid(UUID.randomUUID())
                            .u32(99)
                            .toByteArray(),
                        reliable = true,
                    )
                circuit.send(reliablePayload)

                val firstDatagram = DatagramPacket(ByteArray(2048), 2048)
                peer.receive(firstDatagram)
                val firstDecoded = PacketCodec.decode(firstDatagram.data, firstDatagram.length)
                assertEquals(Msg.CompleteAgentMovement, firstDecoded.messageId)
                val seqBefore = firstDecoded.sequence

                // Rebind UDP socket in-place.
                assertTrue("rebind() should succeed", circuit.rebind())
                val portAfter = circuit.localPort
                assertTrue("Expected bound port after rebind", portAfter > 0)
                assertNotEquals("Rebind must allocate a fresh local UDP socket", portBefore, portAfter)

                // Pending reliable packet must be retransmitted immediately from the new socket port,
                // keeping the exact same sequence number.
                val secondDatagram = DatagramPacket(ByteArray(2048), 2048)
                peer.receive(secondDatagram)
                assertEquals("Retransmit should originate from the rebound socket port", portAfter, secondDatagram.port)
                val secondDecoded = PacketCodec.decode(secondDatagram.data, secondDatagram.length)
                assertEquals(seqBefore, secondDecoded.sequence)
                assertEquals(Msg.CompleteAgentMovement, secondDecoded.messageId)

                // Next packet continues monotonic sequence numbering without reset.
                circuit.send(Messages.startPingCheck(pingId = 8, oldestUnacked = 0))
                val thirdDatagram = DatagramPacket(ByteArray(2048), 2048)
                peer.receive(thirdDatagram)
                val thirdDecoded = PacketCodec.decode(thirdDatagram.data, thirdDatagram.length)
                assertEquals(seqBefore + 1, thirdDecoded.sequence)
            } finally {
                circuit.close()
                peer.close()
                sc.cancel()
            }
        }

    // ---- EventQueue supervision: offline pause, held-poll resilience, 15 retries, 404 exit ---

    @Test
    fun eventQueuePausesOfflineHandlesHeldPoll502AndExitsCleanlyOn404(): Unit =
        runBlocking {
            val online = MutableStateFlow(false)
            val calls = AtomicInteger(0)
            val seenAcks = CopyOnWriteArrayList<Any?>()
            val events = CopyOnWriteArrayList<SimEvent>()

            val http =
                FakeHttp { _, body ->
                    val parsed = Llsd.parseXml(body) as? Map<*, *>
                    seenAcks += parsed?.get("ack")
                    when (calls.incrementAndGet()) {
                        1 -> {
                            HttpResponse(
                                200,
                                Llsd
                                    .toXml(
                                        mapOf(
                                            "id" to 42,
                                            "events" to
                                                listOf(mapOf("message" to "PingEvent", "body" to mapOf("v" to 1))),
                                        ),
                                    ).toByteArray(),
                            )
                        }

                        2 -> {
                            HttpResponse(502, ByteArray(0))
                        }

                        // held poll timeout/gateway reset
                        3 -> {
                            HttpResponse(504, ByteArray(0))
                        }

                        // gateway timeout
                        4 -> {
                            HttpResponse(
                                200,
                                Llsd
                                    .toXml(
                                        mapOf(
                                            "id" to 43,
                                            "events" to
                                                listOf(mapOf("message" to "After502", "body" to mapOf("v" to 2))),
                                        ),
                                    ).toByteArray(),
                            )
                        }

                        else -> {
                            HttpResponse(404, ByteArray(0))
                        } // stale capability
                    }
                }

            val queue =
                EventQueue(
                    http = http,
                    url = "http://caps.test/eq",
                    isOnline = online,
                    maxTransientFailures = 15,
                    baseBackoffMs = 5L,
                )

            val sc = scope()
            try {
                val exitDeferred =
                    sc.async {
                        queue.run(sc, onEvent = { events += it })
                    }

                // While offline, no poll should fire.
                delay(120)
                assertEquals(0, calls.get())

                // Restore connectivity -> queue runs through 200 -> 502 -> 504 -> 200 -> 404.
                online.value = true
                val exit = withTimeout(5_000) { exitDeferred.await() }
                assertEquals(EventQueueExit.GONE_404, exit)
                assertEquals(listOf("PingEvent", "After502"), events.map { it.message })
                // Ack 42 must be preserved across 502/504 held-poll retries.
                assertEquals(42, seenAcks[1])
                assertEquals(42, seenAcks[2])
                assertEquals(42, seenAcks[3])
            } finally {
                sc.cancel()
            }
        }

    @Test
    fun eventQueueToleratesUpTo15TransientFailuresBeforeExiting(): Unit =
        runBlocking {
            val calls = AtomicInteger(0)
            val http =
                FakeHttp { _, _ ->
                    calls.incrementAndGet()
                    throw IOException("network unreachable")
                }
            val queue =
                EventQueue(
                    http = http,
                    url = "http://caps.test/eq",
                    maxTransientFailures = 15,
                    baseBackoffMs = 1L,
                )
            val sc = scope()
            try {
                val exit = withTimeout(5_000) { queue.run(sc, onEvent = {}) }
                assertEquals(EventQueueExit.MAX_FAILURES, exit)
                assertEquals(15, calls.get())
            } finally {
                sc.cancel()
            }
        }

    @Test
    fun eventQueueReportsPollSuccessAndTransientFailures(): Unit =
        runBlocking {
            val calls = AtomicInteger(0)
            val successes = AtomicInteger(0)
            val failureCounts = CopyOnWriteArrayList<Int>()
            val http =
                FakeHttp { _, _ ->
                    when (calls.incrementAndGet()) {
                        1 -> HttpResponse(500, ByteArray(0))
                        2 -> HttpResponse(200, Llsd.toXml(mapOf("id" to 1, "events" to emptyList<Any>())).toByteArray())
                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
            val queue = EventQueue(http = http, url = "http://caps.test/eq", baseBackoffMs = 1L)
            val sc = scope()
            try {
                val exit =
                    withTimeout(5_000) {
                        queue.run(
                            sc,
                            onEvent = {},
                            onPollSuccess = { successes.incrementAndGet() },
                            onTransientFailure = { failures, _ -> failureCounts += failures },
                        )
                    }
                assertEquals(EventQueueExit.GONE_404, exit)
                assertEquals(1, successes.get())
                assertEquals(listOf(1), failureCounts.toList())
            } finally {
                sc.cancel()
            }
        }

    // ---- ViewerSession EventQueue 404 seed refresh & handover rebind -------------------------

    @Test
    fun viewerSessionRefreshesSeedCapabilityAfterEventQueue404(): Unit =
        runBlocking {
            FakeSim("RefreshSim").use { sim ->
                val sc = scope()
                val seedFetches = AtomicInteger(0)
                val eqCalls = AtomicInteger(0)
                val delivered = CopyOnWriteArrayList<String>()

                val http =
                    FakeHttp { url, _ ->
                        when {
                            url.endsWith("/seed") -> {
                                val n = seedFetches.incrementAndGet()
                                HttpResponse(
                                    200,
                                    Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq/$n")).toByteArray(),
                                )
                            }

                            url.endsWith("/eq/1") -> {
                                eqCalls.incrementAndGet()
                                HttpResponse(404, ByteArray(0)) // stale EQ forces seed refresh
                            }

                            url.contains("/eq/") -> {
                                val n = eqCalls.incrementAndGet()
                                if (delivered.isEmpty()) {
                                    delivered += "SeedRefreshed"
                                    HttpResponse(
                                        200,
                                        Llsd
                                            .toXml(
                                                mapOf(
                                                    "id" to 1,
                                                    "events" to
                                                        listOf(
                                                            mapOf(
                                                                "message" to "AgentGroupDataUpdate",
                                                                "body" to mapOf("GroupData" to emptyList<Any>()),
                                                            ),
                                                        ),
                                                ),
                                            ).toByteArray(),
                                    )
                                } else {
                                    delay(40)
                                    HttpResponse(499, ByteArray(0))
                                }
                            }

                            else -> {
                                HttpResponse(404, ByteArray(0))
                            }
                        }
                    }

                val monitor = BasicNetworkMonitor(initialOnline = true)
                val recovery = ErrorRecoveryManager(monitor, sc)
                val s =
                    ViewerSession(
                        http = http,
                        scope = sc,
                        networkMonitor = monitor,
                        errorRecoveryManager = recovery,
                        eventQueueBaseBackoffMs = 5L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                try {
                    s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                    eventually { delivered.firstOrNull() }
                    assertTrue("Expected seed capability to be refreshed after 404", seedFetches.get() >= 2)
                    assertEquals(ConnectionState.CONNECTED, s.state.value)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }

    @Test
    fun rebindActiveTransportPreservesSceneAndChatWhileResumingUdpFlow(): Unit =
        runBlocking {
            FakeSim("HandoverSim").use { sim ->
                val sc = scope()
                val monitor = BasicNetworkMonitor(initialOnline = true)
                val recovery = ErrorRecoveryManager(monitor, sc)
                val s =
                    ViewerSession(
                        http = noHttp,
                        scope = sc,
                        networkMonitor = monitor,
                        errorRecoveryManager = recovery,
                        reconnectProbeMs = 300L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                try {
                    s.connect(login(sim.socket.localPort, sim.agent))
                    eventually { s.region.value?.takeIf { it.name == "HandoverSim" } }

                    // Seed chat history before handover.
                    s.sendChat("before handover")
                    eventually { sim.chatSeen.firstOrNull { it == "before handover" } }
                    val chatCountBefore = s.chat.value.size
                    val portBefore = s.currentCircuit!!.localPort

                    // Perform transport rebind (simulating Wi-Fi -> Cellular switch).
                    val rebound = s.rebindActiveTransport()
                    assertTrue("Expected rebindActiveTransport() to succeed against FakeSim", rebound)
                    assertEquals(ConnectionState.CONNECTED, s.state.value)
                    assertNotEquals(portBefore, s.currentCircuit!!.localPort)
                    assertTrue("Chat history must be preserved across handover", s.chat.value.size >= chatCountBefore)

                    // Verify new packets still reach the simulator after rebind.
                    s.sendChat("after handover")
                    eventually { sim.chatSeen.firstOrNull { it == "after handover" } }
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }

    // ---- Watchdog bounded RECONNECTING recovery ----------------------------------------------

    @Test
    fun watchdogHoldsReconnectingAndDisconnectsCleanlyWhenRetriesExhaust(): Unit =
        runBlocking {
            val sim = FakeSim("SilentSim")
            val sc = scope()
            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, sc)
            val s =
                ViewerSession(
                    http = noHttp,
                    scope = sc,
                    silenceTimeoutMs = 350L,
                    watchdogIntervalMs = 80L,
                    networkMonitor = monitor,
                    errorRecoveryManager = recovery,
                    reconnectProbeMs = 150L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            val notices = collectNotices(s, sc)
            val sawReconnecting = AtomicInteger(0)
            val stateCollector =
                sc.launch(start = CoroutineStart.UNDISPATCHED) {
                    s.state.collect { if (it == ConnectionState.RECONNECTING) sawReconnecting.incrementAndGet() }
                }
            try {
                s.connect(login(sim.socket.localPort, sim.agent))
                sim.close() // simulator disappears permanently

                // Must enter RECONNECTING first, then cleanly disconnect after bounded retries exhaust.
                val disconnected =
                    eventually(timeoutMs = 15_000) {
                        notices.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                    }
                assertTrue("Expected RECONNECTING state before teardown", sawReconnecting.get() >= 1)
                // The notice is emitted before teardown flips the state, so its delivery does
                // not imply DISCONNECTED is visible yet; poll for the terminal state.
                eventually(timeoutMs = 5_000) {
                    s.state.value.takeIf { it == ConnectionState.DISCONNECTED }
                }
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                assertTrue(disconnected.reason, disconnected.reason.contains("stopped responding"))
            } finally {
                stateCollector.cancel()
                sc.cancel()
            }
        }

    // ---- ErrorRecoveryManager redaction ------------------------------------------------------

    @Test
    fun errorRecoveryManagerRedactsCapabilityUrlsAndSessionIds() {
        val sanitized =
            ErrorRecoveryManager.sanitizeMap(
                mapOf(
                    "seed_capability" to "https://sim.example.com/cap/secret-uuid-1234",
                    "session_id" to "11111111-2222-3333-4444-555555555555",
                    "circuit_code" to "987654",
                    "region" to "Sandcastle",
                ),
            )
        assertEquals("[REDACTED]", sanitized["seed_capability"])
        assertEquals("[REDACTED]", sanitized["session_id"])
        assertEquals("[REDACTED]", sanitized["circuit_code"])
        assertEquals("Sandcastle", sanitized["region"])
    }

    // ---- Teleport deadline & late-packet epoch guard -----------------------------------------

    @Test
    fun teleportDeadlineFailsUnansweredTeleportAndLatePacketsDoNotReopenCancelledSheet(): Unit =
        runBlocking {
            FakeSim("OriginSim").use { sim ->
                val sc = scope()
                val s =
                    ViewerSession(
                        http = noHttp,
                        scope = sc,
                        teleportTimeoutMs = 300L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                try {
                    s.connect(login(sim.socket.localPort, sim.agent))
                    eventually { s.region.value?.takeIf { it.name == "OriginSim" } }

                    // 1) Unanswered teleport must fail automatically when teleportTimeoutMs expires.
                    s.teleportHome()
                    assertNotNull(s.teleportSession.value)
                    eventually(timeoutMs = 3_000) {
                        s.teleportSession.value?.takeIf { it.phase == TeleportPhase.FAILED }
                    }
                    assertTrue(
                        s.teleportSession.value!!
                            .error
                            .orEmpty()
                            .contains("timed out", ignoreCase = true),
                    )

                    // 2) Cancel a teleport and ensure late simulator packets cannot reopen the modal.
                    s.teleportHome()
                    assertNotNull(s.teleportSession.value)
                    s.cancelTeleportSession()
                    assertNull(s.teleportSession.value)

                    // Inject late TeleportStart, TeleportProgress, and TeleportFailed packets from the simulator.
                    sim.inject(Outgoing(Msg.TeleportStart, WireWriter().u32(0).toByteArray(), true))
                    sim.inject(
                        Outgoing(
                            Msg.TeleportProgress,
                            WireWriter()
                                .uuid(sim.agent)
                                .u32(0)
                                .str1("Contacting region")
                                .toByteArray(),
                            true,
                        ),
                    )
                    sim.inject(
                        Outgoing(
                            Msg.TeleportFailed,
                            WireWriter()
                                .uuid(sim.agent)
                                .str1("Late failure")
                                .u8(0)
                                .toByteArray(),
                            true,
                        ),
                    )
                    delay(250)
                    assertNull(
                        "Late teleport packets must not reopen a cancelled TeleportSession",
                        s.teleportSession.value,
                    )
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }

    // ---- UrlConnectionHttp coroutine cancellation --------------------------------------------

    @Test
    fun urlConnectionHttpAbortsSlowRequestImmediatelyOnCoroutineCancellation(): Unit =
        runBlocking {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
                val accepted = CompletableDeferred<Unit>()
                val releaseServer = CompletableDeferred<Unit>()
                val serverJob =
                    launch(Dispatchers.IO) {
                        try {
                            server.accept().use { sock ->
                                accepted.complete(Unit)
                                sock.getInputStream().read(ByteArray(1024))
                                releaseServer.await()
                            }
                        } catch (_: Throwable) {
                        }
                    }

                val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                val reqJob =
                    launch(Dispatchers.IO) {
                        http.get("http://127.0.0.1:${server.localPort}/hang", timeoutMs = 15_000)
                    }

                withTimeout(3_000) { accepted.await() }
                withTimeout(3_000) { reqJob.cancelAndJoin() }
                assertTrue("Expected cancelled UrlConnectionHttp job to be cancelled", reqJob.isCancelled)
                assertFalse(
                    "Expected cancellation to finish while server still holds socket open",
                    releaseServer.isCompleted,
                )
                releaseServer.complete(Unit)
                serverJob.cancel()
            }
        }

    // ---- LoginClient overall timeout wraps TimeoutCancellationException as IOException -------

    @Test
    fun loginClientTimeoutThrowsIoExceptionInsteadOfCancellationException(): Unit =
        runBlocking {
            val hangingHttp =
                object : Http {
                    override suspend fun get(
                        url: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        delay(10_000)
                        return HttpResponse(200, ByteArray(0))
                    }

                    override suspend fun post(
                        url: String,
                        body: ByteArray,
                        contentType: String,
                        headers: Map<String, String>,
                        timeoutMs: Int,
                        maxResponseBytes: Int,
                    ): HttpResponse {
                        delay(10_000)
                        return HttpResponse(200, ByteArray(0))
                    }
                }
            val req =
                LoginRequest(
                    grid = Grid.LOCAL,
                    username = "Test Resident",
                    password = "secret",
                    deviceId = "test-device",
                    tosAccepted = true,
                )
            try {
                LoginClient.login(hangingHttp, req, stepTimeoutMs = 5_000, overallTimeoutMs = 150L)
                fail("Expected IOException on login timeout")
            } catch (e: IOException) {
                assertTrue(
                    "Expected timeout message, got: ${e.message}",
                    e.message.orEmpty().contains("timed out", ignoreCase = true),
                )
            }
        }

    // ---- cancelConnection during logout must not tear down a subsequent session --------------

    @Test
    fun cancelConnectionAbortsPendingLogoutWithoutTearingDownNextSession(): Unit =
        runBlocking {
            FakeSim("SessionOne").use { sim1 ->
                FakeSim("SessionTwo").use { sim2 ->
                    val sc = scope()
                    val s =
                        ViewerSession(
                            http = noHttp,
                            scope = sc,
                            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        )
                    try {
                        s.connect(login(sim1.socket.localPort, sim1.agent))
                        assertEquals(ConnectionState.CONNECTED, s.state.value)

                        // Start logout in background, then immediately cancel it before LogoutReply arrives.
                        sim1.suppressLogoutReply = true
                        val logoutJob = sc.launch { s.logout() }
                        eventually(timeoutMs = 2_000) {
                            if (s.state.value == ConnectionState.LOGGING_OUT) Unit else null
                        }
                        s.cancelConnection()
                        assertEquals(ConnectionState.DISCONNECTED, s.state.value)

                        // Reconnect to a new session immediately and verify the cancelled logout does not tear it down.
                        s.connect(login(sim2.socket.localPort, sim2.agent))
                        assertEquals(ConnectionState.CONNECTED, s.state.value)
                        logoutJob.join()
                        assertEquals(ConnectionState.CONNECTED, s.state.value)
                    } finally {
                        s.cancelConnection()
                        sc.cancel()
                    }
                }
            }
        }

    // ---- Single-use seed capability, permanent 4xx fast-fail, and rebind escalation ----------

    @Test
    fun rebindActiveTransportDoesNotRePostConsumedSeedCapability(): Unit =
        runBlocking {
            FakeSim("AgniHandoverSim").use { sim ->
                val sc = scope()
                val seedFetches = AtomicInteger(0)
                val http =
                    FakeHttp { url, _ ->
                        when {
                            url.endsWith("/seed") -> {
                                if (seedFetches.incrementAndGet() == 1) {
                                    HttpResponse(
                                        200,
                                        Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq")).toByteArray(),
                                    )
                                } else {
                                    // Second Life Agni: single-use seed returns HTTP 404 on any second POST.
                                    HttpResponse(404, ByteArray(0))
                                }
                            }

                            url.endsWith("/eq") -> {
                                delay(40)
                                HttpResponse(499, ByteArray(0))
                            }

                            else -> {
                                HttpResponse(404, ByteArray(0))
                            }
                        }
                    }
                val monitor = BasicNetworkMonitor(initialOnline = true)
                val recovery = ErrorRecoveryManager(monitor, sc)
                val s =
                    ViewerSession(
                        http = http,
                        scope = sc,
                        networkMonitor = monitor,
                        errorRecoveryManager = recovery,
                        reconnectProbeMs = 200L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                try {
                    s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                    eventually { s.capabilities.value["EventQueueGet"] }
                    assertEquals(1, seedFetches.get())

                    // Simulate multiple network handovers / rebinds.
                    assertTrue(s.rebindActiveTransport())
                    assertTrue(s.rebindActiveTransport())
                    delay(150)

                    assertEquals("Consumed seed_capability must not be re-POSTed on rebind", 1, seedFetches.get())
                    assertNull("Expected no activeError on handover rebind", recovery.activeError.value)
                    assertTrue(
                        "Expected no CAPS_FETCH tasks queued during rebind",
                        recovery.telemetryLogs.value.none { it.code.startsWith("CAPS_FETCH") },
                    )
                    assertEquals(ConnectionState.CONNECTED, s.state.value)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }

    @Test
    fun extEnvironmentHttp404FailsFastWithoutRetriesOrActiveError(): Unit =
        runBlocking {
            FakeSim("Env404Sim").use { sim ->
                val sc = scope()
                val envFetches = AtomicInteger(0)
                val http =
                    FakeHttp { url, _ ->
                        when {
                            url.endsWith("/seed") -> {
                                HttpResponse(
                                    200,
                                    Llsd
                                        .toXml(
                                            mapOf(
                                                "EventQueueGet" to "http://caps.test/eq",
                                                "ExtEnvironment" to "http://caps.test/env",
                                            ),
                                        ).toByteArray(),
                                )
                            }

                            url.startsWith("http://caps.test/env") -> {
                                envFetches.incrementAndGet()
                                HttpResponse(404, ByteArray(0))
                            }

                            url.endsWith("/eq") -> {
                                delay(40)
                                HttpResponse(499, ByteArray(0))
                            }

                            else -> {
                                HttpResponse(404, ByteArray(0))
                            }
                        }
                    }
                val monitor = BasicNetworkMonitor(initialOnline = true)
                val recovery = ErrorRecoveryManager(monitor, sc)
                val s =
                    ViewerSession(
                        http = http,
                        scope = sc,
                        networkMonitor = monitor,
                        errorRecoveryManager = recovery,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                try {
                    s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                    eventually {
                        recovery.telemetryLogs.value.firstOrNull { it.code == "ENV_FETCH_GONE" }
                    }
                    delay(200)
                    assertEquals("ExtEnvironment HTTP 404 must not be retried", 1, envFetches.get())
                    assertNull("ExtEnvironment HTTP 404 must not set activeError", recovery.activeError.value)
                    assertTrue(
                        "Expected no ENV_FETCH_EXHAUSTED telemetry",
                        recovery.telemetryLogs.value.none { it.code == "ENV_FETCH_EXHAUSTED" },
                    )
                    assertEquals(ConnectionState.CONNECTED, s.state.value)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }

    @Test
    fun eventQueue404WithConsumedSeed404EscalatesCleanlyToDisconnectWithoutCapsRetryStorm(): Unit =
        runBlocking {
            FakeSim("ExpiredCapsSim").use { sim ->
                val sc = scope()
                val seedFetches = AtomicInteger(0)
                val http =
                    FakeHttp { url, _ ->
                        when {
                            url.endsWith("/seed") -> {
                                if (seedFetches.incrementAndGet() == 1) {
                                    HttpResponse(
                                        200,
                                        Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq")).toByteArray(),
                                    )
                                } else {
                                    HttpResponse(404, ByteArray(0))
                                }
                            }

                            url.endsWith("/eq") -> {
                                HttpResponse(404, ByteArray(0))
                            }

                            else -> {
                                HttpResponse(404, ByteArray(0))
                            }
                        }
                    }
                val monitor = BasicNetworkMonitor(initialOnline = true)
                val recovery = ErrorRecoveryManager(monitor, sc)
                val s =
                    ViewerSession(
                        http = http,
                        scope = sc,
                        networkMonitor = monitor,
                        errorRecoveryManager = recovery,
                        eventQueueBaseBackoffMs = 5L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                val notices = collectNotices(s, sc)
                try {
                    s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                    val disconnected =
                        eventually(timeoutMs = 5_000) {
                            notices.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                        }
                    eventually(timeoutMs = 5_000) {
                        s.state.value.takeIf { it == ConnectionState.DISCONNECTED }
                    }
                    assertTrue(disconnected.reason, disconnected.reason.contains("expired", ignoreCase = true))
                    assertEquals(
                        "Seed should only be fetched initially and probed once after EQ 404",
                        2,
                        seedFetches.get(),
                    )
                    assertNull("Expired session escalation must not set activeError", recovery.activeError.value)
                    assertTrue(
                        "Must not spam CAPS_FETCH_EXHAUSTED on HTTP 404",
                        recovery.telemetryLogs.value.none { it.code == "CAPS_FETCH_EXHAUSTED" },
                    )
                } finally {
                    s.cancelConnection()
                    sc.cancel()
                }
            }
        }

    @Test
    fun watchdogRebindFailureAgainstSilentSimDoesNotRepostSeedOrEmitCircuitRequestError(): Unit =
        runBlocking {
            val sim = FakeSim("SilentAgniSim")
            val sc = scope()
            val seedFetches = AtomicInteger(0)
            val http =
                FakeHttp { url, _ ->
                    when {
                        url.endsWith("/seed") -> {
                            if (seedFetches.incrementAndGet() == 1) {
                                HttpResponse(
                                    200,
                                    Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq")).toByteArray(),
                                )
                            } else {
                                HttpResponse(404, ByteArray(0))
                            }
                        }

                        url.endsWith("/eq") -> {
                            delay(40)
                            HttpResponse(499, ByteArray(0))
                        }

                        else -> {
                            HttpResponse(404, ByteArray(0))
                        }
                    }
                }
            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, sc)
            val s =
                ViewerSession(
                    http = http,
                    scope = sc,
                    silenceTimeoutMs = 300L,
                    watchdogIntervalMs = 80L,
                    networkMonitor = monitor,
                    errorRecoveryManager = recovery,
                    reconnectProbeMs = 120L,
                    circuitFactory = { scope, host, port ->
                        Circuit(
                            scope,
                            InetSocketAddress(InetAddress.getByName(host), port),
                            resendIntervalMs = 40L,
                            maxResends = 2,
                            ackIntervalMs = 20L,
                            endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        )
                    },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            val notices = collectNotices(s, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                eventually { s.capabilities.value["EventQueueGet"] }
                sim.close()

                eventually(timeoutMs = 12_000) {
                    notices.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                }
                eventually(timeoutMs = 5_000) {
                    s.state.value.takeIf { it == ConnectionState.DISCONNECTED }
                }
                assertEquals("Watchdog rebind must never re-POST consumed seed_capability", 1, seedFetches.get())
                assertNull("Watchdog escalation to full reconnect must not set activeError", recovery.activeError.value)
                assertTrue(
                    "Must not emit spurious circuit-request errors during rebind: $notices",
                    notices.filterIsInstance<ViewerNotice.Error>().none { it.text.contains("circuit request") },
                )
                assertTrue(
                    "Must not trigger CAPS_FETCH_EXHAUSTED during rebind",
                    recovery.telemetryLogs.value.none { it.code == "CAPS_FETCH_EXHAUSTED" },
                )
            } finally {
                s.cancelConnection()
                sc.cancel()
            }
        }

    @Test
    fun probeOrReconnectAfterHandoverEscalatesCleanlyWhenSimulatorDropsCircuit(): Unit =
        runBlocking {
            val sim = FakeSim("HandoverDropSim")
            val sc = scope()
            val seedFetches = AtomicInteger(0)
            val http =
                FakeHttp { url, _ ->
                    when {
                        url.endsWith("/seed") -> {
                            if (seedFetches.incrementAndGet() == 1) {
                                HttpResponse(
                                    200,
                                    Llsd.toXml(mapOf("EventQueueGet" to "http://caps.test/eq")).toByteArray(),
                                )
                            } else {
                                HttpResponse(404, ByteArray(0))
                            }
                        }

                        url.endsWith("/eq") -> {
                            delay(40)
                            HttpResponse(499, ByteArray(0))
                        }

                        else -> {
                            HttpResponse(404, ByteArray(0))
                        }
                    }
                }
            val monitor = BasicNetworkMonitor(initialOnline = true)
            val recovery = ErrorRecoveryManager(monitor, sc)
            val s =
                ViewerSession(
                    http = http,
                    scope = sc,
                    networkMonitor = monitor,
                    errorRecoveryManager = recovery,
                    reconnectProbeMs = 120L,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            val notices = collectNotices(s, sc)
            try {
                s.connect(login(sim.socket.localPort, sim.agent, "http://caps.test/seed"))
                eventually { s.capabilities.value["EventQueueGet"] }
                sim.close()

                s.probeOrReconnectAfterHandover()

                // The Disconnected notice is collected on Dispatchers.Default, so poll for its
                // delivery (and the terminal state) with a generous deadline instead of
                // asserting in the same instant the probe returns — under a loaded CI runner
                // the collector can lag the escalation it is reporting.
                eventually(timeoutMs = 5_000) {
                    notices.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                }
                eventually(timeoutMs = 5_000) {
                    s.state.value.takeIf { it == ConnectionState.DISCONNECTED }
                }
                assertEquals(ConnectionState.DISCONNECTED, s.state.value)
                assertEquals("Handover probe must not re-POST consumed seed_capability", 1, seedFetches.get())
                assertNull("Handover escalation must not set activeError", recovery.activeError.value)
                assertTrue(
                    "Must not emit circuit-request error during handover probe",
                    notices.filterIsInstance<ViewerNotice.Error>().none { it.text.contains("circuit request") },
                )
            } finally {
                s.cancelConnection()
                sc.cancel()
            }
        }
}
