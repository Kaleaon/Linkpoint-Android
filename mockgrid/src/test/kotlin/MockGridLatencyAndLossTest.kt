import app.linkpoint.core.awaitEvent
import app.linkpoint.core.awaitState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.recordIn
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
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI

class MockGridLatencyAndLossTest {

    @Test
    fun mockGridDefaultsHaveZeroLatencyAndLossAndHttpCapabilityDelayAppliesToSeed() {
        createMockGrid(host = "127.0.0.1", httpPort = 0, simPort = 0).start().use { grid ->
            assertEquals(0L, grid.udpDelayMs)
            assertEquals(0L, grid.httpCapabilityDelayMs)
            assertEquals(0, grid.udpBurstDropCount)
            assertEquals(0, grid.udpDroppedPackets.get())

            grid.httpCapabilityDelayMs = 40L
            val seedUrl = grid.loginUrl.replace("/login", "/seed")
            val startMs = System.currentTimeMillis()
            val conn = URI.create(seedUrl).toURL().openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 3_000
                conn.readTimeout = 3_000
                conn.outputStream.use { it.write("<llsd><array/></llsd>".toByteArray(Charsets.UTF_8)) }
                assertEquals(200, conn.responseCode)
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                assertTrue("Expected EventQueueGet in seed capability response", body.contains("EventQueueGet"))
            } finally {
                conn.disconnect()
            }
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue("Expected /seed delay >= 25ms when httpCapabilityDelayMs=40, was ${elapsedMs}ms", elapsedMs >= 25L)
            assertTrue("Expected /seed delay < 5000ms budget, was ${elapsedMs}ms", elapsedMs < 5_000L)
        }
    }

    @Test
    fun mockGridUdpDelayAndBurstDropVerifyPingRttAndReliableRecovery(): Unit = runBlocking {
        createMockGrid(host = "127.0.0.1", httpPort = 0, simPort = 0).apply {
            udpDelayMs = 30L
        }.start().use { grid ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress("127.0.0.1", grid.udpPort),
                resendIntervalMs = 60L,
                maxResends = 5,
                ackIntervalMs = 20L,
                pingSilenceMs = 40L,
                pingIntervalMs = 80L,
                pingTimeoutMs = 1_500L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val lostEvents = circuit.lost.recordIn(scope)
            circuit.start()
            try {
                // Inject a deterministic 2-packet burst drop and verify reliable recovery over real sockets.
                grid.dropNextUdpPackets(count = 2, messageId = Msg.ChatFromViewer)
                val echoSeen = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "recovered chat echo") { it.id == Msg.ChatFromSimulator }
                }
                circuit.send(Messages.chatFromViewer(grid.agent, grid.session, "mockgrid-burst-check", 1, 0))

                val _ = echoSeen.await()
                assertEquals(2, grid.udpDroppedPackets.get())
                assertEquals(0, grid.udpBurstDropCount)
                assertTrue("Expected packetLossRatio > 0 after burst drop, was ${circuit.packetLossRatio}", circuit.packetLossRatio > 0f)
                assertTrue("Expected zero permanently lost packets", lostEvents.value.isEmpty())

                // Await a StartPingCheck -> CompletePingCheck exchange and verify RTT tracking under udpDelayMs.
                val _ = grid.awaitState(what = "StartPingCheck received") {
                    grid.packetsReceived.contains(Msg.StartPingCheck).takeIf { it }
                }
                val markerSeen = scope.async(start = CoroutineStart.UNDISPATCHED) {
                    circuit.messages.awaitEvent(what = "post-pong marker") { it.id == Msg.ChatFromSimulator }
                }
                grid.sendPacket(Msg.ChatFromSimulator, ByteArray(0), reliable = false)
                val _ = markerSeen.await()
                assertTrue("Expected lastPongAt > 0 after CompletePingCheck", circuit.lastPongAt > 0L)
                assertTrue("Expected lastPingRttMs >= 15ms under 30ms UDP delay, was ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs >= 15L)
                assertTrue("Expected lastPingRttMs < 3000ms budget, was ${circuit.lastPingRttMs}ms", circuit.lastPingRttMs < 3_000L)
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }
}
