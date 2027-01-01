package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.FaceSpec
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Deterministic JVM benchmarks for Second Life UDP wire framing ([PacketCodec]),
 * [ObjectDecoder] ingest (`ObjectUpdate`, `ObjectUpdateCompressed`, `ImprovedTerseObjectUpdate`),
 * and loopback [Circuit] send/receive/ack throughput.
 */
class UdpProtocolBenchmarkTest {

    private fun buildObjectUpdateBodies(count: Int): List<Pair<Int, ByteArray>> {
        val defaultTe = Wire.textureEntry(
            default = FaceSpec(
                textureId = UUID(0x1010_2020_3030_4040L, 0x5050_6060_7070_8080L),
                color = floatArrayOf(0.85f, 0.72f, 0.55f, 1f),
                repeatU = 2f,
                repeatV = 2f,
            ),
            faces = mapOf(
                1 to FaceSpec(
                    textureId = UUID(0x2020_3030_4040_5050L, 0x6060_7070_8080_9090L),
                    glow = 0.15f,
                    fullbright = true,
                ),
            ),
        )
        return List(count) { idx ->
            val localId = (1000 + idx).toLong()
            val pos = Vec3(32f + (idx % 64) * 3f, 32f + (idx / 64) * 3f, 24f + (idx % 5) * 0.5f)
            when (idx % 3) {
                0 -> {
                    val spec = ObjectSpec(
                        localId = localId,
                        fullId = UUID(0x1000L + idx, 0x2000L + idx * 31L),
                        position = pos,
                        rotation = Quat.IDENTITY,
                        scale = Vec3(1.5f, 1.5f, 2.0f),
                        textureEntry = defaultTe,
                        text = if (idx % 6 == 0) "Bench Prim #$idx" else "",
                    )
                    Msg.ObjectUpdate to ObjectPackets.full(spec)
                }

                1 -> {
                    val spec = ObjectSpec(
                        localId = localId,
                        fullId = UUID(0x3000L + idx, 0x4000L + idx * 17L),
                        position = pos,
                        rotation = Quat.IDENTITY,
                        scale = Vec3(0.75f, 1.25f, 0.75f),
                        textureEntry = defaultTe,
                    )
                    Msg.ObjectUpdateCompressed to ObjectPackets.compressed(spec)
                }

                else -> {
                    Msg.ImprovedTerseObjectUpdate to ObjectPackets.terse(
                        localId = localId,
                        pos = pos,
                        rot = Quat.IDENTITY,
                        velocity = Vec3(0.5f, -0.25f, 0f),
                    )
                }
            }
        }
    }

    @Test
    fun benchmarkPacketCodecAndObjectUpdateIngest() {
        val packets = buildObjectUpdateBodies(200)
        val encodedZeroCoded = packets.mapIndexed { idx, (msgId, body) ->
            PacketCodec.encodeZeroCoded(
                sequence = idx + 1,
                flags = PacketFlags.RELIABLE,
                messageId = msgId,
                body = body,
            )
        }
        val encodedPlain = packets.mapIndexed { idx, (msgId, body) ->
            PacketCodec.encode(
                sequence = idx + 1,
                flags = 0,
                messageId = msgId,
                body = body,
            )
        }

        // Sanity-check decode correctness before timing.
        var sanityChanges = 0
        for (raw in encodedZeroCoded) {
            val decoded = PacketCodec.decode(raw)
            sanityChanges += ObjectDecoder.decode(decoded.messageId, decoded.body).size
        }
        assertEquals(packets.size, sanityChanges)

        val warmupRounds = 8
        val sampleCount = 30

        repeat(warmupRounds) {
            for (i in packets.indices) {
                val (msgId, body) = packets[i]
                val wire = PacketCodec.encodeZeroCoded(i + 1, PacketFlags.RELIABLE, msgId, body)
                val p = PacketCodec.decode(wire)
                assertTrue(ObjectDecoder.decode(p.messageId, p.body).isNotEmpty())
            }
        }

        val codecSamplesNs = LongArray(sampleCount)
        val decodeSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0L

        for (s in 0 until sampleCount) {
            val tCodec0 = System.nanoTime()
            for (i in packets.indices) {
                val (msgId, body) = packets[i]
                val zc = PacketCodec.encodeZeroCoded(i + 1, PacketFlags.RELIABLE, msgId, body)
                val dz = PacketCodec.decode(zc)
                val pl = PacketCodec.encode(i + 1, 0, msgId, body)
                val dp = PacketCodec.decode(pl)
                val bytes = dz.body.size + dp.body.size
                blackhole.consume(bytes)
                checksum += bytes
            }
            codecSamplesNs[s] = System.nanoTime() - tCodec0

            val tDec0 = System.nanoTime()
            for (i in encodedZeroCoded.indices) {
                val raw = if (i % 2 == 0) encodedZeroCoded[i] else encodedPlain[i]
                val p = PacketCodec.decode(raw)
                val changes = ObjectDecoder.decode(p.messageId, p.body)
                blackhole.consume(changes.size)
                checksum += changes.size
            }
            decodeSamplesNs[s] = System.nanoTime() - tDec0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordAllocations(
            suite = "UdpProtocolBenchmarkTest",
            metric = "packet_codec_roundtrip_400_packets_alloc_bytes",
            sampleCount = sampleCount,
            warmupPasses = 2,
            maxAllowedBytes = 650_000L,
        ) {
            for (i in packets.indices) {
                val (msgId, body) = packets[i]
                val zc = PacketCodec.encodeZeroCoded(i + 1, PacketFlags.RELIABLE, msgId, body)
                val dz = PacketCodec.decode(zc)
                val pl = PacketCodec.encode(i + 1, 0, msgId, body)
                val dp = PacketCodec.decode(pl)
                blackhole.consume(dz.body.size + dp.body.size)
            }
        }
        BenchmarkReporter.recordAllocations(
            suite = "UdpProtocolBenchmarkTest",
            metric = "object_update_decode_200_packets_alloc_bytes",
            sampleCount = sampleCount,
            warmupPasses = 2,
            maxAllowedBytes = 900_000L,
        ) {
            for (i in encodedZeroCoded.indices) {
                val raw = if (i % 2 == 0) encodedZeroCoded[i] else encodedPlain[i]
                val p = PacketCodec.decode(raw)
                val changes = ObjectDecoder.decode(p.messageId, p.body)
                blackhole.consume(changes.size)
            }
        }

        BenchmarkReporter.recordNanos(
            suite = "UdpProtocolBenchmarkTest",
            metric = "packet_codec_roundtrip_400_packets",
            samplesNanos = codecSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "UdpProtocolBenchmarkTest",
            metric = "object_update_decode_200_packets",
            samplesNanos = decodeSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkCircuitLoopbackIngest() = runBlocking {
        val packetsPerRound = 100
        val warmupRounds = 6
        val sampleCount = 30
        val updateBodies = buildObjectUpdateBodies(packetsPerRound)
        val loopback = InetAddress.getByName("127.0.0.1")

        val serverSocket = DatagramSocket(0, loopback).apply {
            soTimeout = 200
            receiveBufferSize = 1024 * 1024
            sendBufferSize = 1024 * 1024
        }
        val serverSeq = AtomicInteger(0)
        val running = AtomicBoolean(true)
        val serverThread = Thread {
            val buf = ByteArray(4096)
            while (running.get()) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    serverSocket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.reliable) {
                    val ack = Messages.packetAck(listOf(pkt.sequence))
                    val ackBytes = PacketCodec.encode(serverSeq.incrementAndGet(), 0, ack.id, ack.body)
                    serverSocket.send(DatagramPacket(ackBytes, ackBytes.size, dp.socketAddress))
                }
                if (pkt.messageId == Msg.AgentUpdate) {
                    for ((msgId, body) in updateBodies) {
                        val wire = PacketCodec.encodeZeroCoded(
                            sequence = serverSeq.incrementAndGet(),
                            flags = 0,
                            messageId = msgId,
                            body = body,
                        )
                        serverSocket.send(DatagramPacket(wire, wire.size, dp.socketAddress))
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress(loopback, serverSocket.localPort),
            ackIntervalMs = 50L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()

        val samplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0L

        val received = AtomicInteger(0)
        val localChanges = java.util.concurrent.atomic.AtomicLong(0L)
        val burstDone = java.util.concurrent.atomic.AtomicReference<CompletableDeferred<Long>?>(null)

        val collector = scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            circuit.messages.collect { msg ->
                val changes = ObjectDecoder.decode(msg.id, msg.body)
                val totalChanges = localChanges.addAndGet(changes.size.toLong())
                if (received.incrementAndGet() >= packetsPerRound) {
                    val _ = burstDone.get()?.complete(totalChanges)
                }
            }
        }

        try {
            suspend fun runBurst(): Long {
                received.set(0)
                localChanges.set(0L)
                val done = CompletableDeferred<Long>()
                burstDone.set(done)
                val t0 = System.nanoTime()
                circuit.send(Outgoing(Msg.AgentUpdate, ByteArray(16), reliable = true))
                val changes = withTimeout(5_000L) { done.await() }
                blackhole.consume(changes)
                val elapsed = System.nanoTime() - t0
                burstDone.set(null)
                assertEquals(packetsPerRound.toLong(), changes)
                checksum += changes + circuit.telemetrySnapshot().packetsReceived
                return elapsed
            }

            repeat(warmupRounds) {
                val _ = runBurst()
            }
            for (s in 0 until sampleCount) {
                samplesNs[s] = runBurst()
            }
        } finally {
            collector.cancel()
            circuit.close()
            scope.cancel()
            running.set(false)
            serverSocket.close()
            serverThread.join(1_000)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "UdpProtocolBenchmarkTest",
            metric = "circuit_loopback_ingest_100_packets",
            samplesNanos = samplesNs,
            unit = "ms",
        )
    }
}
