package app.linkpoint.core

import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class CircuitRttFreshnessTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val loopback: InetAddress = InetAddress.getByName("127.0.0.1")

    private suspend fun deliver(peer: DatagramSocket, circuit: Circuit, seq: Int, message: Int, body: ByteArray) {
        val bytes = PacketCodec.encode(seq, 0, message, body)
        peer.send(DatagramPacket(bytes, bytes.size, loopback, circuit.localPort))
        withTimeout(3_000L) { circuit.inboundPacketCountFlow.first { it >= seq.toLong() } }
    }

    private fun probe(peer: DatagramSocket, circuit: Circuit, scheduler: TestCoroutineScheduler): Int {
        circuit.wakeMaintenance()
        scheduler.runCurrent()
        val packet = DatagramPacket(ByteArray(2048), 2048)
        peer.soTimeout = 3_000
        peer.receive(packet)
        val decoded = PacketCodec.decode(packet.data, packet.length)
        assertEquals(Msg.StartPingCheck, decoded.messageId)
        return WireReader(decoded.body).u8()
    }

    @Test
    fun socketRebindDoesNotReportPreviousPathRtt(): Unit = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val now = AtomicLong(1_000L)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        DatagramSocket(0, loopback).use { peer ->
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress(loopback, peer.localPort),
                monotonicClock = now::get,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                maintenanceDispatcher = StandardTestDispatcher(scheduler),
            )
            try {
                circuit.start()
                scheduler.runCurrent()
                now.set(11_000L)
                val ping = probe(peer, circuit, scheduler)
                now.set(11_045L)
                deliver(peer, circuit, 1, Msg.CompletePingCheck, byteArrayOf(ping.toByte()))
                assertEquals(45L, circuit.lastPingRttMs)
                now.set(12_000L)
                assertTrue(circuit.rebind())
                assertEquals(-1L, circuit.lastPingRttMs)
                assertEquals(0L, circuit.lastPongAt)
                assertNull(circuit.telemetrySnapshot().pingRttMs)

                now.set(22_000L)
                val newPing = probe(peer, circuit, scheduler)
                now.set(22_027L)
                deliver(peer, circuit, 2, Msg.CompletePingCheck, byteArrayOf(newPing.toByte()))
                assertEquals(27L, circuit.lastPingRttMs)
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }

    @Test
    fun expiredActiveProbeInvalidatesPriorMeasurementButNextPongRecovers(): Unit = runBlocking {
        val scheduler = TestCoroutineScheduler()
        val now = AtomicLong(1_000L)
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        DatagramSocket(0, loopback).use { peer ->
            val circuit = Circuit(
                scope = scope,
                remote = InetSocketAddress(loopback, peer.localPort),
                monotonicClock = now::get,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                maintenanceDispatcher = StandardTestDispatcher(scheduler),
            )
            try {
                circuit.start()
                scheduler.runCurrent()
                now.set(11_000L)
                val ping = probe(peer, circuit, scheduler)
                now.set(11_045L)
                deliver(peer, circuit, 1, Msg.CompletePingCheck, byteArrayOf(ping.toByte()))
                assertEquals(45L, circuit.lastPingRttMs)

                now.set(20_000L)
                deliver(peer, circuit, 2, Msg.ChatFromSimulator, byteArrayOf(1))
                now.set(21_000L)
                val dropped = probe(peer, circuit, scheduler)
                now.set(26_001L)
                deliver(peer, circuit, 3, Msg.CompletePingCheck, byteArrayOf(dropped.toByte()))
                assertEquals(-1L, circuit.lastPingRttMs)
                assertNull(circuit.telemetrySnapshot().pingRttMs)
                assertEquals(0, circuit.unansweredPingCount)

                now.set(31_000L)
                val next = probe(peer, circuit, scheduler)
                now.set(31_030L)
                deliver(peer, circuit, 4, Msg.CompletePingCheck, byteArrayOf(next.toByte()))
                assertEquals(30L, circuit.lastPingRttMs)
            } finally {
                circuit.close()
                scope.cancel()
            }
        }
    }
}
