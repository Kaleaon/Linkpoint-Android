import app.linkpoint.core.ViewerSession
import app.linkpoint.core.applyFastTestTimeouts
import app.linkpoint.core.awaitCondition
import app.linkpoint.core.awaitEvent
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress

/**
 * Deterministic latency and burst packet-loss regression checks for `:mockgrid:test`.
 * Uses event-driven awaits from `EventDrivenTestHarness` to comply with
 * `NoWallClockPollingGuardrailTest`.
 */
class MockGridLatencyLossTest {

    @Test
    fun mockGridDefaultModeCompletesLoginWithinBudgetAndZeroPacketLoss(): Unit = runBlocking {
        createMockGrid(host = "127.0.0.1", httpPort = 0, simPort = 0).start().use { grid ->
            assertEquals(0L, grid.udpDelayMs)
            assertEquals(0L, grid.httpCapabilityDelayMs)
            assertEquals(0, grid.udpBurstDropCount)

            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(
                http = http,
                scope = scope,
                pingIntervalMs = 60L,
                pingTimeoutMs = 500L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).applyFastTestTimeouts()
            try {
                val startMs = System.currentTimeMillis()
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "mg-baseline"),
                )
                session.connect(loginResult)
                val _ = session.region.awaitStateValue(what = "region handshake") { it?.takeIf { r -> r.name == grid.regionName } }
                val elapsedMs = System.currentTimeMillis() - startMs

                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertTrue("Expected login-to-connected < 5000ms, got ${elapsedMs}ms", elapsedMs < 5_000L)

                val circuit = requireNotNull(session.currentCircuit) { "Expected active circuit" }
                grid.awaitCondition(what = "StartPingCheck") { it.packetsReceived.contains(Msg.StartPingCheck) }
                val marker = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = marker.await()

                assertTrue("Expected lastPingRttMs >= 0ms, got ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs >= 0L)
                assertTrue("Expected lastPingRttMs < 2000ms, got ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs < 2_000L)
                assertEquals(0f, circuit.packetLossRatio, 0.0001f)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun mockGridInjectedDelayAndBurstDropRecoverReliablyAndSurfaceCircuitMetrics(): Unit = runBlocking {
        MockGrid(
            httpPort = 0,
            simPort = 0,
            advertisedHost = "127.0.0.1",
            udpDelayMs = 40L,
            httpCapabilityDelayMs = 35L,
        ).start().use { grid ->
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                circuitFactory = { circuitScope, host, port ->
                    Circuit(
                        scope = circuitScope,
                        remote = InetSocketAddress(EndpointPolicy.ALLOW_LOCAL.resolveAndValidate(host).first(), port),
                        resendIntervalMs = 50L,
                        maxResends = 5,
                        ackIntervalMs = 20L,
                        pingIntervalMs = 60L,
                        pingTimeoutMs = 1_500L,
                        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    )
                },
            ).applyFastTestTimeouts()
            try {
                val loginResult = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "mg-loss"),
                )
                session.connect(loginResult)
                val _ = session.region.awaitStateValue(what = "region handshake") { it?.takeIf { r -> r.name == grid.regionName } }

                val circuit = requireNotNull(session.currentCircuit) { "Expected active circuit" }
                grid.awaitCondition(what = "StartPingCheck under delay") { it.packetsReceived.contains(Msg.StartPingCheck) }
                val marker = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = marker.await()
                assertTrue("Expected RTT >= 25ms with 40ms UDP delay, got ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs >= 25L)

                grid.injectUdpBurstDrop(count = 2, messageIds = setOf(Msg.ChatFromViewer))
                session.sendChat("mockgrid burst loss")
                grid.awaitCondition(what = "2 dropped ChatFromViewer packets") { it.droppedUdpPacketsCount.get() >= 2 }
                val echo = session.chat.awaitStateValue(what = "echo after burst recovery") {
                    it.firstOrNull { line -> line.text == "you said: mockgrid burst loss" }
                }

                assertEquals("you said: mockgrid burst loss", echo.text)
                assertEquals(2, grid.droppedUdpPacketsCount.get())
                assertTrue("Expected packetLossRatio > 0 after burst drop recovery, got ${circuit.packetLossRatio}", circuit.packetLossRatio > 0f)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
