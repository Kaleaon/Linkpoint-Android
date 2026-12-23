package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.mock.DeterministicFaultEngine
import app.linkpoint.core.mock.FaceSpec
import app.linkpoint.core.mock.MockNetworkFaultProfile
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Deterministic zero-sleep JVM benchmark exercising [MockNetworkFaultProfile.wifi],
 * [MockNetworkFaultProfile.lte], and [MockNetworkFaultProfile.congested5G] through
 * [DeterministicFaultEngine] alongside real UDP packet encode/retransmit/decode and
 * HTTP capability XML payload processing.
 */
class MockGridFaultStreamingBenchmarkTest {

    private data class StreamSummary(
        val deliveredPackets: Int,
        val droppedDownlink: Int,
        val droppedUplinkAcks: Int,
        val retransmissions: Int,
        val burstDecisions: Int,
        val virtualDelayMs: Long,
        val decodedChanges: Int,
    )

    private fun buildStreamWorkload(packetCount: Int): Pair<List<Pair<Int, ByteArray>>, ByteArray> {
        val te = Wire.textureEntry(
            default = FaceSpec(
                textureId = UUID(0x1111_2222_3333_4444L, 0x5555_6666_7777_8888L),
                repeatU = 1.5f,
                repeatV = 1.5f,
            ),
        )
        val bodies = List(packetCount) { idx ->
            val localId = (500 + idx).toLong()
            val pos = Vec3(40f + (idx % 32) * 4f, 40f + (idx / 32) * 4f, 22f + (idx % 4))
            if (idx % 2 == 0) {
                Msg.ObjectUpdateCompressed to ObjectPackets.compressed(
                    ObjectSpec(
                        localId = localId,
                        fullId = UUID(0x7000L + idx, 0x8000L + idx),
                        position = pos,
                        rotation = Quat.IDENTITY,
                        scale = Vec3(1f, 1f, 1f),
                        textureEntry = te,
                    ),
                )
            } else {
                Msg.ImprovedTerseObjectUpdate to ObjectPackets.terse(
                    localId = localId,
                    pos = pos,
                    velocity = Vec3(0.2f, 0.1f, 0f),
                )
            }
        }
        val capXml = Llsd.toXml(
            mapOf(
                "region_name" to "FaultBenchRegion",
                "seed" to 42,
                "assets" to List(16) { idx -> UUID(0x9000L + idx, 0xA000L + idx) },
            ),
        ).toByteArray(Charsets.UTF_8)
        return bodies to capXml
    }

    private fun runFaultedStream(
        profile: MockNetworkFaultProfile,
        workload: List<Pair<Int, ByteArray>>,
        capXml: ByteArray,
    ): StreamSummary {
        val engine = DeterministicFaultEngine(profile)
        var seq = 0
        var delivered = 0
        var droppedDownlink = 0
        var droppedUplink = 0
        var retransmissions = 0
        var burstDecisions = 0
        var virtualDelayMs = 0L
        var decodedChanges = 0

        for ((idx, entry) in workload.withIndex()) {
            val (msgId, body) = entry
            val reliable = idx % 3 == 0
            val flags = if (reliable) PacketFlags.RELIABLE else 0
            val wire = PacketCodec.encodeZeroCoded(++seq, flags, msgId, body)

            var attempt = 0
            var deliveredThis = false
            while (attempt < 8 && !deliveredThis) {
                val txWire = if (attempt == 0) {
                    wire
                } else {
                    retransmissions++
                    PacketCodec.encodeZeroCoded(seq, flags or PacketFlags.RESENT, msgId, body)
                }
                val decision = engine.nextDownlinkDecision(txWire.size, messageId = msgId)
                virtualDelayMs += decision.delayMs
                if (decision.inBurstState) burstDecisions++
                if (decision.drop) {
                    droppedDownlink++
                    if (!reliable) break
                    attempt++
                    continue
                }
                val decoded = PacketCodec.decode(txWire)
                decodedChanges += ObjectDecoder.decode(decoded.messageId, decoded.body).size
                delivered++
                deliveredThis = true

                if (reliable) {
                    val ack = Messages.packetAck(listOf(decoded.sequence))
                    val ackWire = PacketCodec.encode(++seq, 0, ack.id, ack.body)
                    val ackDecision = engine.nextUplinkDecision(ackWire.size)
                    virtualDelayMs += ackDecision.delayMs
                    if (ackDecision.inBurstState) burstDecisions++
                    if (ackDecision.drop) {
                        droppedUplink++
                    }
                }
            }

            if (idx % 25 == 0) {
                val httpDecision = engine.nextHttpDecision(capXml.size)
                virtualDelayMs += httpDecision.delayMs
                val parsed = Llsd.parseXml(capXml).asLlsdMap()
                if (parsed != null) decodedChanges += parsed.size
            }
        }

        return StreamSummary(
            deliveredPackets = delivered,
            droppedDownlink = droppedDownlink,
            droppedUplinkAcks = droppedUplink,
            retransmissions = retransmissions,
            burstDecisions = burstDecisions,
            virtualDelayMs = virtualDelayMs,
            decodedChanges = decodedChanges,
        )
    }

    @Test
    fun benchmarkFaultedMockGridProfiles() {
        val packetCount = 200
        val (workload, capXml) = buildStreamWorkload(packetCount)
        val profiles = listOf(
            "stream_wifi_200_packets" to MockNetworkFaultProfile.wifi(seed = MockNetworkFaultProfile.DEFAULT_WIFI_SEED),
            "stream_lte_200_packets" to MockNetworkFaultProfile.lte(seed = MockNetworkFaultProfile.DEFAULT_LTE_SEED),
            "stream_congested_5g_200_packets" to MockNetworkFaultProfile.congested5G(seed = MockNetworkFaultProfile.DEFAULT_CONGESTED_5G_SEED),
        )

        val warmupRounds = 12
        val sampleCount = 40
        val passesPerSample = 4

        val expectedSummaries = LinkedHashMap<String, StreamSummary>()
        for ((metric, profile) in profiles) {
            val first = runFaultedStream(profile, workload, capXml)
            val second = runFaultedStream(profile, workload, capXml)
            assertEquals("Faulted stream for $metric must be bit-for-bit deterministic", first, second)
            assertTrue("Expected delivered packets for $metric", first.deliveredPackets > 0)
            assertTrue("Expected positive virtual delay for $metric", first.virtualDelayMs > 0L)
            expectedSummaries[metric] = first
        }

        val wifiSummary = expectedSummaries.getValue("stream_wifi_200_packets")
        val congestedSummary = expectedSummaries.getValue("stream_congested_5g_200_packets")
        assertTrue(
            "Expected congested 5G virtual delay (${congestedSummary.virtualDelayMs} ms) > Wi-Fi (${wifiSummary.virtualDelayMs} ms)",
            congestedSummary.virtualDelayMs > wifiSummary.virtualDelayMs,
        )
        assertTrue(
            "Expected congested 5G drops (${congestedSummary.droppedDownlink}) >= Wi-Fi (${wifiSummary.droppedDownlink})",
            congestedSummary.droppedDownlink >= wifiSummary.droppedDownlink,
        )

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        repeat(warmupRounds) {
            for ((_, profile) in profiles) {
                val summary = runFaultedStream(profile, workload, capXml)
                blackhole.consume(summary.decodedChanges)
                blackhole.consume(summary.virtualDelayMs)
            }
        }

        var checksum = 0L
        for ((metric, profile) in profiles) {
            val expected = expectedSummaries.getValue(metric)
            val samplesNs = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                var lastSummary = expected
                val t0 = System.nanoTime()
                repeat(passesPerSample) {
                    val summary = runFaultedStream(profile, workload, capXml)
                    blackhole.consume(summary.decodedChanges)
                    blackhole.consume(summary.virtualDelayMs)
                    lastSummary = summary
                }
                samplesNs[s] = (System.nanoTime() - t0) / passesPerSample
                assertEquals(expected, lastSummary)
                checksum += lastSummary.decodedChanges + lastSummary.virtualDelayMs
            }
            BenchmarkReporter.recordNanos(
                suite = "MockGridFaultStreamingBenchmarkTest",
                metric = metric,
                samplesNanos = samplesNs,
                unit = "ms",
            )
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected positive checksum", checksum > 0L)
        assertTrue("Expected blackhole to consume fault streaming results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)
    }
}
