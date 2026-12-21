package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.FaceSpec
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.mock.Wire
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM benchmark for UDP [PacketCodec] (`encode`, `encodeZeroCoded`, `decode`) and
 * [SceneStore.process] ingestion across representative Second Life `ObjectUpdate` batches.
 */
class UdpPacketAndSceneIngestionBenchmarkTest {

    private data class WirePacketSpec(
        val sequence: Int,
        val messageId: Int,
        val body: ByteArray,
    )

    private fun buildObjectUpdateBatch(count: Int): List<WirePacketSpec> {
        val specs = ArrayList<WirePacketSpec>(count)
        for (i in 0 until count) {
            val localId = 10_000L + i
            val texId = UUID(0x2000_0000L + i, 0x3000_0000L + i * 13L)
            val altTexId = UUID(0x4000_0000L + i, 0x5000_0000L + i * 7L)
            val textureEntry = Wire.textureEntry(
                default = FaceSpec(
                    textureId = texId,
                    color = floatArrayOf(0.85f, 0.75f, 0.65f, 1.0f),
                    repeatU = 1.0f + (i % 3) * 0.5f,
                    repeatV = 1.0f,
                    glow = if (i % 8 == 0) 0.15f else 0.0f,
                ),
                faces = mapOf(
                    1 to FaceSpec(
                        textureId = altTexId,
                        color = floatArrayOf(0.25f, 0.55f, 0.90f, 1.0f),
                        fullbright = (i % 4 == 0),
                    ),
                ),
            )
            val obj = ObjectSpec(
                localId = localId,
                fullId = UUID(0x1000_0000L + i, 0x9000_0000L + i),
                pcode = if (i % 16 == 0) PCode.AVATAR else PCode.PRIM,
                position = Vec3(64f + (i % 16) * 4f, 64f + (i / 16) * 4f, 25f + (i % 5)),
                rotation = Quat.IDENTITY,
                scale = Vec3(1.5f, 1.5f, 2.0f),
                params = PrimParams(),
                textureEntry = textureEntry,
                materialIds = if (i % 4 == 0) listOf(UUID(0x6000_0000L + i, 1L)) else emptyList(),
                light = if (i % 8 == 0) LightParams(1f, 0.9f, 0.8f, 0.75f, 8f, 0.2f, 1.0f) else null,
                text = if (i % 6 == 0) "Prim #$i" else "",
            )
            val (msgId, body) = when (i % 4) {
                0 -> Msg.ObjectUpdate to ObjectPackets.full(obj)
                1, 2 -> Msg.ObjectUpdateCompressed to ObjectPackets.compressed(obj)
                else -> Msg.ObjectUpdate to ObjectPackets.full(obj)
            }
            specs.add(WirePacketSpec(sequence = i + 1, messageId = msgId, body = body))
        }
        return specs
    }

    @Test
    fun benchmarkPacketCodecAndSceneStoreIngestion() {
        val batchSize = 64
        val batch = buildObjectUpdateBatch(batchSize)
        val acks = listOf(101, 102, 103, 104)

        val terseUpdates = List(batchSize) { i ->
            Received(
                id = Msg.ImprovedTerseObjectUpdate,
                body = ObjectPackets.terse(
                    localId = 10_000L + i,
                    pos = Vec3(64.5f + (i % 16) * 4f, 64.25f + (i / 16) * 4f, 25.5f),
                    avatar = (i % 16 == 0),
                    velocity = Vec3(0.5f, -0.25f, 0.0f),
                ),
            )
        }

        // Pre-encode raw and zero-coded wire packets for decode benchmarking and correctness validation.
        val rawWirePackets = batch.map { spec ->
            PacketCodec.encode(
                sequence = spec.sequence,
                flags = PacketFlags.RELIABLE,
                messageId = spec.messageId,
                body = spec.body,
                appendedAcks = acks,
            )
        }
        val zeroCodedWirePackets = batch.map { spec ->
            PacketCodec.encodeZeroCoded(
                sequence = spec.sequence,
                flags = PacketFlags.RELIABLE,
                messageId = spec.messageId,
                body = spec.body,
            )
        }

        // Verify round-trip decode and SceneStore ingestion before timing.
        val verifyStore = SceneStore(clockNanos = { 1_000_000L })
        for (i in batch.indices) {
            val decodedRaw = PacketCodec.decode(rawWirePackets[i])
            assertEquals(batch[i].messageId, decodedRaw.messageId)
            assertEquals(acks, decodedRaw.acks)
            assertTrue(decodedRaw.body.contentEquals(batch[i].body))

            val decodedZero = PacketCodec.decode(zeroCodedWirePackets[i])
            assertEquals(batch[i].messageId, decodedZero.messageId)
            assertTrue(decodedZero.body.contentEquals(batch[i].body))

            val _ = verifyStore.process(Received(id = decodedZero.messageId, body = decodedZero.body))
        }
        assertEquals(batchSize, verifyStore.snapshot().size)
        for (terse in terseUpdates) {
            val _ = verifyStore.process(terse)
        }

        val receivedBatch = batch.map { Received(id = it.messageId, body = it.body) }

        val warmupIterations = 20
        val samples = 25
        val codecRepeatsPerSample = 10

        // Warmup (exceeds HotSpot C2 compilation threshold before timing)
        repeat(warmupIterations) {
            repeat(codecRepeatsPerSample) {
                for (i in batch.indices) {
                    val spec = batch[i]
                    val enc = PacketCodec.encode(spec.sequence, PacketFlags.RELIABLE, spec.messageId, spec.body, acks)
                    val encZ = PacketCodec.encodeZeroCoded(spec.sequence, PacketFlags.RELIABLE, spec.messageId, spec.body)
                    val dec = PacketCodec.decode(enc)
                    val decZ = PacketCodec.decode(encZ)
                    assertTrue(dec.body.isNotEmpty() && decZ.body.isNotEmpty())
                }
            }
            val warmStore = SceneStore(clockNanos = { 1_000_000L })
            for (rx in receivedBatch) {
                val _ = warmStore.process(rx)
            }
            for (terse in terseUpdates) {
                val _ = warmStore.process(terse)
            }
        }

        val encodeSamplesNs = LongArray(samples)
        val encodeZeroSamplesNs = LongArray(samples)
        val decodeSamplesNs = LongArray(samples)
        val ingestSamplesNs = LongArray(samples)
        var checksum = 0L

        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            repeat(codecRepeatsPerSample) {
                for (spec in batch) {
                    checksum += PacketCodec.encode(spec.sequence, PacketFlags.RELIABLE, spec.messageId, spec.body, acks).size
                }
            }
            encodeSamplesNs[s] = System.nanoTime() - t0

            val t1 = System.nanoTime()
            repeat(codecRepeatsPerSample) {
                for (spec in batch) {
                    checksum += PacketCodec.encodeZeroCoded(spec.sequence, PacketFlags.RELIABLE, spec.messageId, spec.body).size
                }
            }
            encodeZeroSamplesNs[s] = System.nanoTime() - t1

            val t2 = System.nanoTime()
            repeat(codecRepeatsPerSample) {
                for (i in batch.indices) {
                    checksum += PacketCodec.decode(rawWirePackets[i]).body.size
                    checksum += PacketCodec.decode(zeroCodedWirePackets[i]).body.size
                }
            }
            decodeSamplesNs[s] = System.nanoTime() - t2

            val store = SceneStore(clockNanos = { 10_000_000L + s * 1_000_000L })
            val t3 = System.nanoTime()
            for (rx in receivedBatch) {
                checksum += store.process(rx).size
            }
            for (terse in terseUpdates) {
                checksum += store.process(terse).size
            }
            ingestSamplesNs[s] = System.nanoTime() - t3
            assertEquals(batchSize, store.snapshot().size)
        }

        assertTrue("Expected positive checksum", checksum > 0L)

        BenchmarkReporter.recordNanos(
            suite = "UdpPacketAndSceneIngestionBenchmarkTest",
            metric = "packet_encode_batch_64",
            samplesNanos = encodeSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "UdpPacketAndSceneIngestionBenchmarkTest",
            metric = "packet_encode_zerocoded_batch_64",
            samplesNanos = encodeZeroSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "UdpPacketAndSceneIngestionBenchmarkTest",
            metric = "packet_decode_batch_64",
            samplesNanos = decodeSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "UdpPacketAndSceneIngestionBenchmarkTest",
            metric = "scene_store_ingest_batch_64",
            samplesNanos = ingestSamplesNs,
            unit = "ms",
        )
    }
}
