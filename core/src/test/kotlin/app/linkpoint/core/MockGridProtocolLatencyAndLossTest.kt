package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Deterministic protocol latency and burst packet-loss baseline tests against [MockGrid].
 *
 * Uses event-driven synchronization ([awaitState], [awaitStateValue], [awaitEvent], [recordIn])
 * and fake monotonic clocks to avoid wall-clock polling flakes.
 */
class MockGridProtocolLatencyAndLossTest {

    @Test
    fun loginToConnectedAndCapabilityFetchRespectLatencyBudgetsWithInjectedHttpDelay(): Unit = runBlocking {
        MockGrid().apply {
            httpCapabilityDelayMs = 40L
        }.start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                val loginStartMs = System.currentTimeMillis()
                val result = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "latency-test"),
                )
                session.connect(result)
                val loginToConnectedMs = System.currentTimeMillis() - loginStartMs

                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertTrue(
                    "Expected login-to-connected duration < 5000ms, was ${loginToConnectedMs}ms",
                    loginToConnectedMs < 5_000L,
                )

                val capStartMs = System.currentTimeMillis()
                val caps = session.capabilities.awaitStateValue(what = "capabilities") {
                    it.takeIf { map -> "GetTexture" in map && "FetchInventoryDescendents2" in map }
                }
                val capElapsedMs = System.currentTimeMillis() - capStartMs
                assertTrue("Expected GetTexture capability", "GetTexture" in caps)
                assertTrue(
                    "Expected capability fetch budget < 5000ms, was ${capElapsedMs}ms",
                    capElapsedMs < 5_000L,
                )

                val circuit = session.currentCircuit
                assertNotNull("Expected active circuit after connect", circuit)
                assertEquals(0f, circuit!!.packetLossRatio, 0.0001f)
            } finally {
                val _ = runCatching { session.logout() }
                scope.cancel()
            }
        }
    }

    @Test
    fun udpResponseDelayIsReflectedInCircuitLastPingRttMs(): Unit = runBlocking {
        MockGrid().apply {
            udpDelayMs = 35L
        }.start().use { grid ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", grid.udpPort),
                ackIntervalMs = 40L,
                pingSilenceMs = 20L,
                pingIntervalMs = 50L,
                pingTimeoutMs = 1_500L,
                maxMissedPings = 3,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            circuit.start()
            try {
                val _ = grid.awaitState(what = "StartPingCheck received by MockGrid") {
                    grid.packetsReceived.contains(Msg.StartPingCheck).takeIf { it }
                }
                val markerSeen = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = markerSeen.await()

                assertTrue("Expected lastPongAt > 0 after CompletePingCheck", circuit.lastPongAt > 0L)
                assertTrue(
                    "Expected Circuit.lastPingRttMs >= 20ms under 35ms UDP delay, was ${circuit.lastPingRttMs}ms",
                    circuit.lastPingRttMs >= 20L,
                )
                assertTrue(
                    "Expected Circuit.lastPingRttMs < 3000ms budget, was ${circuit.lastPingRttMs}ms",
                    circuit.lastPingRttMs < 3_000L,
                )
                assertEquals(0, circuit.unansweredPings)
                assertEquals(0f, circuit.packetLossRatio, 0.0001f)
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun burstUdpPacketDropTriggersReliableRecoveryAndUpdatesPacketLossRatio(): Unit = runBlocking {
        MockGrid().start().use { grid ->
            val fakeMono = AtomicLong(10_000L)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", grid.udpPort),
                resendIntervalMs = 1_000L,
                maxResends = 5,
                ackIntervalMs = 20L,
                monotonicClock = fakeMono::get,
                pingIntervalMs = 0L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val lostEvents = circuit.lost.recordIn(scope)
            circuit.start()
            try {
                // Establish client address with an initial reliable chat message that succeeds cleanly.
                val warmupSeen = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "warmup chat echo") { it.id == Msg.ChatFromSimulator }
                }
                circuit.send(Messages.chatFromViewer(grid.agent, grid.session, "warmup", 1, 0))
                val _ = warmupSeen.await()
                assertEquals(0f, circuit.packetLossRatio, 0.0001f)

                // Inject a deterministic 2-packet burst drop on ChatFromViewer.
                grid.dropNextUdpPackets(count = 2, messageId = Msg.ChatFromViewer)
                val recoveredSeen = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "recovered chat echo") { it.id == Msg.ChatFromSimulator }
                }
                circuit.send(Messages.chatFromViewer(grid.agent, grid.session, "burst-loss-probe", 1, 0))

                val _ = grid.awaitState(what = "1st dropped ChatFromViewer") {
                    grid.udpDroppedPackets.get().takeIf { it >= 1 }
                }
                fakeMono.addAndGet(1_000L)
                circuit.wakeMaintenance()

                val _ = grid.awaitState(what = "2nd dropped ChatFromViewer") {
                    grid.udpDroppedPackets.get().takeIf { it >= 2 }
                }
                fakeMono.addAndGet(1_000L)
                circuit.wakeMaintenance()

                // 3rd attempt (2nd resend) succeeds and is echoed back by MockGrid.
                val _ = recoveredSeen.await()
                val _ = grid.awaitState(what = "burst-loss-probe recorded") {
                    grid.chatReceived.contains("burst-loss-probe").takeIf { it }
                }

                assertEquals(2, grid.udpDroppedPackets.get())
                assertEquals(0, grid.udpBurstDropCount)
                assertTrue("Expected no permanently lost reliable packets", lostEvents.value.isEmpty())
                assertTrue(
                    "Expected packetLossRatio > 0 after 2 dropped attempts, was ${circuit.packetLossRatio}",
                    circuit.packetLossRatio > 0f,
                )
                assertTrue(
                    "Expected packetLossRatio <= 1.0, was ${circuit.packetLossRatio}",
                    circuit.packetLossRatio <= 1f,
                )
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun liveLatencyRecorderWritesStructuredJsonAndEnforcesWarnAndStrictBudgets() {
        val tempDir: File = Files.createTempDirectory("live-latency-test").toFile()
        try {
            val warnBudgets = LiveLatencyBudgets.fromEnv(
                mapOf(
                    "OPENSIM_LATENCY_BUDGET_MODE" to "warn",
                    "OPENSIM_BUDGET_LOGIN_MS" to "100",
                    "OPENSIM_BUDGET_CHAT_ECHO_MS" to "50",
                    "OPENSIM_BUDGET_PING_RTT_MS" to "40",
                    "OPENSIM_BUDGET_PACKET_LOSS_RATIO" to "0.02",
                    "OPENSIM_BUDGET_ASSET_COMPLETION_RATE" to "0.90",
                ),
            )
            val warnRecorder = LiveLatencyRecorder(
                suite = "OpenSimLiveTest",
                testName = "warnSample",
                budgets = warnBudgets,
                outputDir = tempDir,
                monotonicMs = { 1_000L },
                clockUtc = { "2026-12-18T12:00:00Z" },
            )
            warnRecorder.recordOperation("login", elapsedMs = 120L, budgetMs = warnBudgets.loginMs)
            warnRecorder.recordOperation("chat_echo", elapsedMs = 45L, budgetMs = warnBudgets.chatEchoMs, samplesMs = listOf(20L, 45L))
            warnRecorder.recordCircuitMetrics(lastPingRttMs = 55L, packetLossRatio = 0.03f)
            warnRecorder.recordAssetCompletion(requested = 10, decoded = 8, failed = 2)

            val warnReport = warnRecorder.finishAndEnforce()
            assertEquals("WARN", warnReport.status)
            assertEquals(55L, warnReport.lastPingRttMs)
            assertEquals(0.03f, warnReport.packetLossRatio!!, 0.0001f)
            assertEquals(4, warnReport.budgetViolations.size)

            val jsonFile = File(tempDir, "OpenSimLiveTest-warnSample.json")
            assertTrue("Expected JSON report file to exist", jsonFile.isFile)
            val decoded = Json.decodeFromString<LiveLatencyReport>(jsonFile.readText())
            assertEquals("warnSample", decoded.testName)
            assertEquals("WARN", decoded.status)
            assertEquals(45L, decoded.operations.first { it.name == "chat_echo" }.p95Ms)
            assertEquals(8, decoded.assets?.decoded)

            val strictBudgets = warnBudgets.copy(enforcementMode = BudgetEnforcementMode.STRICT)
            val strictRecorder = LiveLatencyRecorder(
                suite = "OpenSimLiveSessionTest",
                testName = "strictSample",
                budgets = strictBudgets,
                outputDir = tempDir,
                monotonicMs = { 2_000L },
                clockUtc = { "2026-12-18T12:01:00Z" },
            )
            strictRecorder.recordOperation("login", elapsedMs = 250L, budgetMs = strictBudgets.loginMs)
            strictRecorder.recordCircuitMetrics(lastPingRttMs = 80L, packetLossRatio = 0.10f)

            try {
                val _ = strictRecorder.finishAndEnforce()
                fail("Expected strict budget violation to throw AssertionError")
            } catch (e: AssertionError) {
                val msg = e.message.orEmpty()
                assertTrue("Expected measured login latency in message: $msg", msg.contains("250ms"))
                assertTrue("Expected login threshold in message: $msg", msg.contains("100ms"))
                assertTrue("Expected measured ping RTT in message: $msg", msg.contains("80ms"))
                assertTrue("Expected ping threshold in message: $msg", msg.contains("40ms"))
            }

            val strictFile = File(tempDir, "OpenSimLiveSessionTest-strictSample.json")
            assertTrue("Expected strict JSON report file to be written even on failure", strictFile.isFile)
            val strictDecoded = Json.decodeFromString<LiveLatencyReport>(strictFile.readText())
            assertEquals("FAIL", strictDecoded.status)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
