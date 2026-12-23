package app.linkpoint.core

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.mock.TerrainEncoder
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-JVM benchmark for Second Life terrain `LayerData` DCT/zig-zag decoding
 * ([TerrainDecoder.decode]) and [Heightmap.put] ingestion across 64 16x16 patches (1/4 region).
 */
class TerrainDecoderBenchmarkTest {

    private fun buildTerrainLayerPayloads(): List<ByteArray> {
        // Encode 64 distinct 16x16 patches (8x8 grid) across 4 LayerData packets of 16 patches each.
        val packets = ArrayList<ByteArray>(4)
        for (packetIdx in 0 until 4) {
            val patches = ArrayList<Triple<Int, Int, FloatArray>>(16)
            for (localIdx in 0 until 16) {
                val px = (packetIdx * 2) + (localIdx / 8)
                val py = localIdx % 8
                val heights = FloatArray(256) { cell ->
                    val gx = px * 16 + (cell % 16)
                    val gy = py * 16 + (cell / 16)
                    22f + 6.5f * sin(gx * 0.08f) * cos(gy * 0.07f) + 2.2f * sin((gx + gy) * 0.15f)
                }
                patches.add(Triple(px, py, heights))
            }
            packets.add(TerrainEncoder.layer(patches))
        }
        return packets
    }

    @Test
    fun benchmarkTerrainLayerDataDecodeAndHeightmapIngest() {
        val layerPackets = buildTerrainLayerPayloads()

        // Verify decode integrity before timing.
        val verifyMap = Heightmap()
        for (pkt in layerPackets) {
            val group = TerrainDecoder.decode(pkt)
            assertEquals(TerrainDecoder.LAYER_LAND, group.type)
            assertEquals(16, group.patches.size)
            for (patch in group.patches) verifyMap.put(patch)
        }
        assertEquals(64, verifyMap.patchCount)

        val warmupRounds = 10
        val sampleCount = 30

        repeat(warmupRounds) {
            val hm = Heightmap()
            for (pkt in layerPackets) {
                val group = TerrainDecoder.decode(pkt)
                for (patch in group.patches) hm.put(patch)
            }
            assertEquals(64, hm.patchCount)
        }

        val samplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0.0

        for (s in 0 until sampleCount) {
            val hm = Heightmap()
            val t0 = System.nanoTime()
            for (pkt in layerPackets) {
                val group = TerrainDecoder.decode(pkt)
                for (patch in group.patches) {
                    hm.put(patch)
                    val h0 = patch.heights[0]
                    blackhole.consume(h0)
                    checksum += h0
                }
            }
            samplesNs[s] = System.nanoTime() - t0
            assertEquals(64, hm.patchCount)
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite positive height checksum", checksum.isFinite() && checksum > 0.0)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = "TerrainDecoderBenchmarkTest",
            metric = "decode_terrain_64_patches",
            samplesNanos = samplesNs,
            unit = "ms",
        )
    }
}
