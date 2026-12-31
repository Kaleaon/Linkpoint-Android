package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.viewer.world.shared.VertexCacheOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic pure-JVM microbenchmark for [VertexCacheOptimizer] (Forsyth triangle reordering
 * and linear vertex-fetch remapping) and [HalfFloat] IEEE-754 binary16 vertex packing/widening.
 */
class VertexCacheAndHalfFloatBenchmarkTest {

    private fun buildScrambledGridFace(gridSide: Int): MeshFace {
        val vertsPerSide = gridSide + 1
        val vertexCount = vertsPerSide * vertsPerSide
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        for (y in 0 until vertsPerSide) {
            for (x in 0 until vertsPerSide) {
                val v = y * vertsPerSide + x
                positions[v * 3] = (x.toFloat() / gridSide) - 0.5f
                positions[v * 3 + 1] = (y.toFloat() / gridSide) - 0.5f
                positions[v * 3 + 2] = ((x xor y) and 7) * 0.01f
                normals[v * 3] = 0f
                normals[v * 3 + 1] = 0f
                normals[v * 3 + 2] = 1f
                uvs[v * 2] = x.toFloat() / gridSide
                uvs[v * 2 + 1] = y.toFloat() / gridSide
            }
        }
        val triCount = gridSide * gridSide * 2
        val rawIndices = IntArray(triCount * 3)
        var t = 0
        for (y in 0 until gridSide) {
            for (x in 0 until gridSide) {
                val v00 = y * vertsPerSide + x
                val v10 = v00 + 1
                val v01 = v00 + vertsPerSide
                val v11 = v01 + 1
                rawIndices[t * 3] = v00
                rawIndices[t * 3 + 1] = v10
                rawIndices[t * 3 + 2] = v11
                t++
                rawIndices[t * 3] = v00
                rawIndices[t * 3 + 1] = v11
                rawIndices[t * 3 + 2] = v01
                t++
            }
        }
        // Deterministically permute triangles with a coprime stride to simulate poor cache order.
        val scrambled = IntArray(rawIndices.size)
        val stride = 733
        for (i in 0 until triCount) {
            val srcTri = (i * stride) % triCount
            scrambled[i * 3] = rawIndices[srcTri * 3]
            scrambled[i * 3 + 1] = rawIndices[srcTri * 3 + 1]
            scrambled[i * 3 + 2] = rawIndices[srcTri * 3 + 2]
        }
        return MeshFace(
            faceIndex = 0,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = scrambled,
        )
    }

    @Test
    fun benchmarkVertexCacheOptimizationAndHalfFloatPacking() {
        val scrambledFace = buildScrambledGridFace(gridSide = 32)
        val beforeAcmr = VertexCacheOptimizer.computeAcmr(scrambledFace.indices)
        val sanityOptimized = VertexCacheOptimizer.optimizeFace(scrambledFace, remapVertexFetch = true)
        val afterAcmr = VertexCacheOptimizer.computeAcmr(sanityOptimized.indices)
        assertEquals(scrambledFace.indices.size, sanityOptimized.indices.size)
        assertTrue(
            "Expected Forsyth optimization to reduce ACMR (before=$beforeAcmr, after=$afterAcmr)",
            afterAcmr < beforeAcmr,
        )

        val floatCount = 4096 * 3
        val inputFloats = FloatArray(floatCount) { i ->
            when (i and 15) {
                0 -> 0f
                1 -> -0.00001f
                2 -> 65504f
                3 -> 100_000f
                else -> ((i % 257) - 128) * 0.03125f
            }
        }
        val packedHalfs = ShortArray(floatCount)
        val unpackedFloats = FloatArray(floatCount)

        val blackhole = BenchmarkBlackhole()
        val initialState = blackhole.flush()

        fun runOptimizeFace(): Long {
            val optimized = VertexCacheOptimizer.optimizeFace(scrambledFace, remapVertexFetch = true)
            return optimized.indices.size.toLong() +
                optimized.indices[0].toLong() +
                optimized.indices[optimized.indices.lastIndex].toLong() +
                optimized.positions[0].toBits().toLong()
        }

        fun runHalfFloatRoundTrip(): Long {
            var acc = 0L
            for (i in 0 until floatCount) {
                val h = floatToHalfBits(inputFloats[i])
                packedHalfs[i] = h
                val decoded = decodeHalfBitsToFloat(h)
                unpackedFloats[i] = decoded
                acc += (h.toInt() and 0xFFFF).toLong()
            }
            return acc + unpackedFloats[floatCount - 1].toBits().toLong()
        }

        val sanityHalf = runHalfFloatRoundTrip()
        assertNotEquals("Expected non-zero half-float checksum", 0L, sanityHalf)

        repeat(30) {
            blackhole.consume(runOptimizeFace())
            blackhole.consume(runHalfFloatRoundTrip())
        }

        val samples = 40
        val optimizeBatchesPerSample = 2
        val halfBatchesPerSample = 8
        val optimizeSamplesNs = LongArray(samples)
        val halfSamplesNs = LongArray(samples)
        for (s in 0 until samples) {
            val t0 = System.nanoTime()
            var acc0 = 0L
            repeat(optimizeBatchesPerSample) {
                acc0 = acc0 xor runOptimizeFace()
            }
            optimizeSamplesNs[s] = System.nanoTime() - t0
            blackhole.consume(acc0)

            val t1 = System.nanoTime()
            var acc1 = 0L
            repeat(halfBatchesPerSample) {
                acc1 = acc1 xor runHalfFloatRoundTrip()
            }
            halfSamplesNs[s] = System.nanoTime() - t1
            blackhole.consume(acc1)
        }

        val flushed = blackhole.flush()
        assertTrue("Expected blackhole consumption", blackhole.consumedCount >= (samples * 2).toLong())
        assertNotEquals("Blackhole accumulator should advance", initialState, flushed)

        BenchmarkReporter.recordNanos(
            suite = "VertexCacheAndHalfFloatBenchmarkTest",
            metric = "optimize_face_forsyth_and_fetch_2048_tris",
            samplesNanos = optimizeSamplesNs,
            scaleDivisor = 1_000_000.0 * optimizeBatchesPerSample,
        )
        BenchmarkReporter.recordNanos(
            suite = "VertexCacheAndHalfFloatBenchmarkTest",
            metric = "half_float_encode_decode_4096_vertices",
            samplesNanos = halfSamplesNs,
            scaleDivisor = 1_000_000.0 * halfBatchesPerSample,
        )
    }
}
