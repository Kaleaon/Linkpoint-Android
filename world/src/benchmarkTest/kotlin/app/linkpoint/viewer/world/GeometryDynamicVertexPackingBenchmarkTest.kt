package app.linkpoint.viewer.world

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic JVM benchmark for [Geometry.packDynamicVerticesInto] covering per-frame dynamic
 * vertex buffer packing (positions, UV-aligned SNORM16 tangent quaternions with degenerate-UV
 * neighbor fill, UVs, and AABB bounds) using caller-reused scratch arrays and direct [ByteBuffer].
 */
class GeometryDynamicVertexPackingBenchmarkTest {

    private companion object {
        const val GRID_SIZE = 64
    }

    @Test
    fun benchmarkPackDynamicVertices4kMeshWithDegenerateUvs() {
        val vertexCount = GRID_SIZE * GRID_SIZE
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)

        for (y in 0 until GRID_SIZE) {
            val vCoord = y.toFloat() / (GRID_SIZE - 1)
            for (x in 0 until GRID_SIZE) {
                val uCoord = x.toFloat() / (GRID_SIZE - 1)
                val idx = y * GRID_SIZE + x
                val p3 = idx * 3
                val angleX = (uCoord - 0.5f) * 3.0f
                val angleY = (vCoord - 0.5f) * 3.0f
                positions[p3] = (uCoord - 0.5f) * 2.0f
                positions[p3 + 1] = (vCoord - 0.5f) * 2.0f
                positions[p3 + 2] = 0.25f * sin(angleX) * cos(angleY)

                val dx = 0.25f * 1.5f * cos(angleX) * cos(angleY)
                val dy = -0.25f * 1.5f * sin(angleX) * sin(angleY)
                val invLen = 1f / sqrt(dx * dx + dy * dy + 1f)
                normals[p3] = -dx * invLen
                normals[p3 + 1] = -dy * invLen
                normals[p3 + 2] = invLen

                val uv2 = idx * 2
                // Collapse UVs on periodic seam columns to exercise degenerate-UV fallback.
                uvs[uv2] = if (x % 8 == 4 || x % 8 == 5) 0.5f else uCoord
                uvs[uv2 + 1] = if (x % 8 == 4 || x % 8 == 5) 0.5f else vCoord
            }
        }

        val quadCount = (GRID_SIZE - 1) * (GRID_SIZE - 1)
        val indices = IntArray(quadCount * 6)
        var outIdx = 0
        for (y in 0 until GRID_SIZE - 1) {
            for (x in 0 until GRID_SIZE - 1) {
                val v00 = y * GRID_SIZE + x
                val v10 = v00 + 1
                val v01 = v00 + GRID_SIZE
                val v11 = v01 + 1
                indices[outIdx++] = v00
                indices[outIdx++] = v10
                indices[outIdx++] = v11
                indices[outIdx++] = v00
                indices[outIdx++] = v11
                indices[outIdx++] = v01
            }
        }

        val outBuffer = ByteBuffer.allocateDirect(vertexCount * Geometry.STRIDE).order(ByteOrder.nativeOrder())
        val outBoundsMinMax = FloatArray(6)
        val tangentScratch = FloatArray(vertexCount * 3)
        val bitangentScratch = FloatArray(vertexCount * 3)

        val warmupIterations = 64
        val sampleCount = 35
        val batchSize = 4
        var sink = 0L

        repeat(warmupIterations) {
            Geometry.packDynamicVerticesInto(
                vertexCount = vertexCount,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = indices,
                out = outBuffer,
                outBoundsMinMax = outBoundsMinMax,
                tangentScratch = tangentScratch,
                bitangentScratch = bitangentScratch,
            )
            sink += outBuffer.limit().toLong() + outBoundsMinMax[5].toBits().toLong()
        }

        assertEquals(vertexCount * Geometry.STRIDE, outBuffer.limit())
        assertTrue("Expected finite packed bounds", outBoundsMinMax.all { it.isFinite() })
        assertTrue("Expected valid AABB X range", outBoundsMinMax[3] > outBoundsMinMax[0])

        val samplesNanos = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                Geometry.packDynamicVerticesInto(
                    vertexCount = vertexCount,
                    positions = positions,
                    normals = normals,
                    uvs = uvs,
                    indices = indices,
                    out = outBuffer,
                    outBoundsMinMax = outBoundsMinMax,
                    tangentScratch = tangentScratch,
                    bitangentScratch = bitangentScratch,
                )
                localSink += outBuffer.getShort((b * Geometry.STRIDE + 12) % outBuffer.limit()).toLong()
                localSink += outBoundsMinMax[b % 6].toBits().toLong()
            }
            samplesNanos[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordAllocations(
            suite = "GeometryDynamicVertexPackingBenchmarkTest",
            metric = "pack_dynamic_vertices_4k_degenerate_uvs_alloc_bytes",
            sampleCount = sampleCount,
            warmupPasses = 6,
            maxAllowedBytes = 0L,
        ) { pass ->
            Geometry.packDynamicVerticesInto(
                vertexCount = vertexCount,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = indices,
                out = outBuffer,
                outBoundsMinMax = outBoundsMinMax,
                tangentScratch = tangentScratch,
                bitangentScratch = bitangentScratch,
            )
            blackhole.consume(outBoundsMinMax[pass % 6].toBits())
        }

        BenchmarkReporter.recordNanos(
            suite = "GeometryDynamicVertexPackingBenchmarkTest",
            metric = "pack_dynamic_vertices_4k_degenerate_uvs",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }
}
