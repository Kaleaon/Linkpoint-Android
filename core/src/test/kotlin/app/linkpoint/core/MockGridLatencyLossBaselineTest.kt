package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress

/**
 * Deterministic protocol latency and burst packet-loss baseline tests using [MockGrid] over real
 * loopback sockets. Uses event-driven awaits ([EventDrivenTestHarness]) rather than wall-clock
 * polling loops.
 */
class MockGridLatencyLossBaselineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun baselineLoginPingRttAndZeroPacketLossOnDefaultMockGrid(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            assertEquals(0L, grid.udpDelayMs)
            assertEquals(0L, grid.httpCapabilityDelayMs)
            assertEquals(0, grid.udpBurstDropCount)
            assertEquals(0, grid.droppedUdpPacketsCount.get())

            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                circuitFactory = { circuitScope, host, port ->
                    Circuit(
                        scope = circuitScope,
                        remote = InetSocketAddress(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate(host).first(), port),
                        pingIntervalMs = 60L,
                        pingTimeoutMs = 500L,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                val loginStartMs = System.currentTimeMillis()
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "baseline"),
                )
                session.connect(loginResult)
                val _ = session.region.awaitStateValue(what = "region handshake") { it?.takeIf { r -> r.name == grid.regionName } }
                val loginToConnectedMs = System.currentTimeMillis() - loginStartMs
                assertTrue("Expected login-to-connected < 5000ms, got ${loginToConnectedMs}ms", loginToConnectedMs < 5_000L)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val circuit = requireNotNull(session.currentCircuit) { "Expected active circuit after connect" }
                grid.awaitCondition(what = "StartPingCheck received by MockGrid") {
                    it.packetsReceived.contains(Msg.StartPingCheck)
                }
                val marker = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = marker.await()

                assertTrue("Expected CompletePingCheck RTT >= 0ms, got ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs >= 0L)
                assertTrue("Expected baseline RTT < 2000ms, got ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs < 2_000L)
                assertEquals("Expected zero packet loss on clean MockGrid", 0f, circuit.packetLossRatio, 0.0001f)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun injectedUdpAndHttpCapabilityDelaysAreReflectedInPingRttAndCapabilityFetch(): Unit = runBlocking {
        val injectedUdpDelayMs = 45L
        val injectedHttpDelayMs = 40L
        MockGrid(
            udpDelayMs = injectedUdpDelayMs,
            httpCapabilityDelayMs = injectedHttpDelayMs,
        ).start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                circuitFactory = { circuitScope, host, port ->
                    Circuit(
                        scope = circuitScope,
                        remote = InetSocketAddress(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate(host).first(), port),
                        pingIntervalMs = 60L,
                        pingTimeoutMs = 1_500L,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "delay-test"),
                )
                session.connect(loginResult)
                val _ = session.capabilities.awaitStateValue(what = "capabilities") {
                    it.takeIf { caps -> "FetchInventoryDescendents2" in caps }
                }

                val circuit = requireNotNull(session.currentCircuit) { "Expected active circuit" }
                grid.awaitCondition(what = "StartPingCheck under UDP delay") {
                    it.packetsReceived.contains(Msg.StartPingCheck)
                }
                val marker = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = marker.await()

                assertTrue(
                    "Expected lastPingRttMs >= 30ms with ${injectedUdpDelayMs}ms injected UDP delay, got ${circuit.lastPingRttMs}ms",
                    circuit.lastPingRttMs >= 30L,
                )
                assertTrue(
                    "Expected lastPingRttMs < 2000ms, got ${circuit.lastPingRttMs}ms",
                    circuit.lastPingRttMs < 2_000L,
                )

                val capStartMs = System.currentTimeMillis()
                session.fetchInventoryFolder(MockGrid.INV_TEXTURES)
                val capElapsedMs = System.currentTimeMillis() - capStartMs
                assertTrue(
                    "Expected capability fetch >= 25ms with ${injectedHttpDelayMs}ms HTTP delay, got ${capElapsedMs}ms",
                    capElapsedMs >= 25L,
                )
                assertTrue(
                    "Expected capability fetch < 5000ms, got ${capElapsedMs}ms",
                    capElapsedMs < 5_000L,
                )
                assertTrue(MockGrid.INV_TEXTURES in session.inventory.value.loaded)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun deterministicBurstPacketDropRecoversReliablePacketAndReportsPacketLossRatio(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                circuitFactory = { circuitScope, host, port ->
                    Circuit(
                        scope = circuitScope,
                        remote = InetSocketAddress(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate(host).first(), port),
                        resendIntervalMs = 50L,
                        maxResends = 5,
                        ackIntervalMs = 20L,
                        pingIntervalMs = 10_000L,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            )
            try {
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "burst-recover"),
                )
                session.connect(loginResult)
                val _ = session.region.awaitStateValue(what = "region handshake") { it?.takeIf { r -> r.name == grid.regionName } }

                val circuit = requireNotNull(session.currentCircuit) { "Expected active circuit" }
                val lostMessages = circuit.lost.recordIn(scope)

                // Drop the first 2 transmissions of ChatFromViewer; the 3rd (2nd resend) must succeed.
                grid.injectUdpBurstDrop(count = 2, messageIds = setOf(Msg.ChatFromViewer))
                session.sendChat("burst recovery payload")

                grid.awaitCondition(what = "2 burst-dropped ChatFromViewer packets") {
                    it.droppedUdpPacketsCount.get() >= 2
                }
                val echo = session.chat.awaitStateValue(what = "chat echo after burst recovery") {
                    it.firstOrNull { line -> line.text == "you said: burst recovery payload" }
                }
                assertEquals("you said: burst recovery payload", echo.text)
                assertEquals(2, grid.droppedUdpPacketsCount.get())
                assertEquals(0, grid.udpBurstDropCount)
                assertTrue("Expected packetLossRatio > 0 after 2 resends, got ${circuit.packetLossRatio}", circuit.packetLossRatio > 0f)
                assertTrue("Expected packetLossRatio < 0.90, got ${circuit.packetLossRatio}", circuit.packetLossRatio < 0.90f)
                assertFalse("Reliable ChatFromViewer should recover without emitting lost", Msg.ChatFromViewer in lostMessages.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sustainedBurstDropExceedingMaxResendsEmitsLostAndRaisesPacketLossRatio(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", grid.udpPort),
                resendIntervalMs = 35L,
                maxResends = 2,
                ackIntervalMs = 20L,
                pingIntervalMs = 0L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val lostMessages = circuit.lost.recordIn(scope)
            circuit.start()
            try {
                grid.injectUdpBurstDrop(count = 10, messageIds = setOf(Msg.ChatFromViewer))
                circuit.send(Outgoing(Msg.ChatFromViewer, ByteArray(4), reliable = true))

                val _ = lostMessages.awaitState(what = "ChatFromViewer emitted on circuit.lost") {
                    Msg.ChatFromViewer in it
                }
                assertTrue(
                    "Expected at least 3 dropped attempts (initial + 2 resends), got ${grid.droppedUdpPacketsCount.get()}",
                    grid.droppedUdpPacketsCount.get() >= 3,
                )
                assertTrue("Expected packetLossRatio > 0 on unrecoverable burst loss, got ${circuit.packetLossRatio}", circuit.packetLossRatio > 0f)
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun liveLatencyRecorderWritesStructuredJsonAndEnforcesWarnVsStrictBudgets() {
        val outDir = tempFolder.newFolder("live-latency")
        var fakeClock = 1_000L

        // 1) Soft-warning mode writes status=WARN without throwing.
        val warnBudgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_BUDGET_MODE" to "warn",
                "OPENSIM_BUDGET_LOGIN_MS" to "100",
                "OPENSIM_BUDGET_PING_RTT_MS" to "50",
                "OPENSIM_BUDGET_PACKET_LOSS_RATIO" to "0.02",
                "OPENSIM_BUDGET_MIN_ASSET_COMPLETION_RATIO" to "0.95",
            ),
        )
        val warnRecorder = LiveLatencyRecorder(
            suite = "OpenSimLiveTest",
            testName = "warnSample",
            budgets = warnBudgets,
            outputDir = outDir,
            monotonicMs = { fakeClock },
            clockUtc = { "2026-12-18T12:00:00Z" },
        )
        fakeClock = 1_250L
        warnRecorder.recordOperation("login", elapsedMs = 150L, budgetMs = warnBudgets.loginMs, samplesMs = listOf(80L, 120L, 150L))
        warnRecorder.recordCircuitMetrics(lastPingRttMs = 75L, packetLossRatio = 0.04f)
        warnRecorder.recordAssetCompletion(requested = 10, decoded = 9, failed = 1)
        val warnReport = warnRecorder.finishAndEnforce()

        assertEquals("WARN", warnReport.status)
        assertEquals("warn", warnReport.enforcementMode)
        assertEquals(250L, warnReport.totalElapsedMs)
        assertEquals(75L, warnReport.lastPingRttMs)
        assertEquals(150L, warnReport.operations.single().p95Ms)
        assertEquals(4, warnReport.budgetViolations.size)

        val writtenFile = outDir.resolve("OpenSimLiveTest-warnSample.json")
        assertTrue("Expected JSON report file to exist", writtenFile.isFile)
        val decoded = Json.decodeFromString<LiveLatencyReport>(writtenFile.readText(Charsets.UTF_8))
        assertEquals(warnReport, decoded)

        // 2) Strict mode throws AssertionError containing measured value and threshold.
        val strictBudgets = LiveLatencyBudgets.fromEnv(
            mapOf(
                "OPENSIM_STRICT_BUDGETS" to "1",
                "OPENSIM_BUDGET_CHAT_ECHO_MS" to "200",
            ),
        )
        val strictRecorder = LiveLatencyRecorder(
            suite = "OpenSimLiveSessionTest",
            testName = "strictSample",
            budgets = strictBudgets,
            outputDir = outDir,
            monotonicMs = { 2_000L },
            clockUtc = { "2026-12-18T12:01:00Z" },
        )
        strictRecorder.recordOperation("chat_echo", elapsedMs = 450L, budgetMs = strictBudgets.chatEchoMs)
        strictRecorder.recordCircuitMetrics(lastPingRttMs = null, packetLossRatio = 0f)
        val failure = try {
            val _ = strictRecorder.finishAndEnforce()
            null
        } catch (e: AssertionError) {
            e
        }
        assertNotNull("Expected strict budget breach to throw AssertionError", failure)
        val message = failure!!.message.orEmpty()
        assertTrue("Expected measured value in assertion message: $message", message.contains("450ms"))
        assertTrue("Expected threshold in assertion message: $message", message.contains("<=200ms") || message.contains("<= 200ms"))

        val strictFile = outDir.resolve("OpenSimLiveSessionTest-strictSample.json")
        assertTrue("Expected strict failure JSON report to be written", strictFile.isFile)
        val strictDecoded = Json.decodeFromString<LiveLatencyReport>(strictFile.readText(Charsets.UTF_8))
        assertEquals("FAIL", strictDecoded.status)
        assertNull("Unknown ping RTT must stay null", strictDecoded.lastPingRttMs)
    }
}
