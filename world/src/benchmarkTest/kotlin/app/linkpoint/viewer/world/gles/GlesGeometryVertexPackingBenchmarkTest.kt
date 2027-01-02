package app.linkpoint.viewer.world.gles

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.MeshFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic JVM benchmarks for GLES vertex packing hot paths in [GlesGeometryBuilder]:
 * - [GlesGeometryBuilder.quantizeBoneWeightsToBytes] (`ubyte4` normalized skin weights)
 * - [GlesGeometryBuilder.packStaticVerticesInto] (48-byte static vertices with UV-aligned tangents)
 * - [GlesGeometryBuilder.fillRiggedVertices] (56-byte rigged vertices with packed `ubyte4` joints/weights)
 */
class GlesGeometryVertexPackingBenchmarkTest {

    private companion object {
        const val SUITE = "GlesGeometryVertexPackingBenchmarkTest"
        const val GRID_SIZE = 64
        const val VERTEX_COUNT = GRID_SIZE * GRID_SIZE
        const val WARMUP_ITERS = 64
        const val SAMPLE_COUNT = 35
    }

    private data class DeterministicMeshFixture(
        val face: MeshFace,
        val weights: FloatArray,
    )

    private fun buildDeterministicMeshFixture(): DeterministicMeshFixture {
        val positions = FloatArray(VERTEX_COUNT * 3)
        val normals = FloatArray(VERTEX_COUNT * 3)
        val uvs = FloatArray(VERTEX_COUNT * 2)
        val joints = IntArray(VERTEX_COUNT * 4)
        val weights = FloatArray(VERTEX_COUNT * 4)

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
                uvs[uv2] = if (x % 8 == 4 || x % 8 == 5) 0.5f else uCoord
                uvs[uv2 + 1] = if (x % 8 == 4 || x % 8 == 5) 0.5f else vCoord

                val b4 = idx * 4
                joints[b4] = idx % 133
                joints[b4 + 1] = (idx * 3 + 7) % 133
                joints[b4 + 2] = (idx * 5 + 11) % 133
                joints[b4 + 3] = (idx * 7 + 17) % 133

                val phase = idx and 7
                when (phase) {
                    0 -> {
                        weights[b4] = 0.61f
                        weights[b4 + 1] = 0.29f
                        weights[b4 + 2] = 0.07f
                        weights[b4 + 3] = 0.03f
                    }

                    1 -> {
                        weights[b4] = 1f / 3f
                        weights[b4 + 1] = 1f / 3f
                        weights[b4 + 2] = 1f / 3f
                        weights[b4 + 3] = 0f
                    }

                    2 -> {
                        weights[b4] = 0.25f
                        weights[b4 + 1] = 0.25f
                        weights[b4 + 2] = 0.25f
                        weights[b4 + 3] = 0.25f
                    }

                    3 -> {
                        weights[b4] = 0.75f
                        weights[b4 + 1] = 0.25f
                        weights[b4 + 2] = 0f
                        weights[b4 + 3] = 0f
                    }

                    4 -> {
                        weights[b4] = 0.1f
                        weights[b4 + 1] = 0.2f
                        weights[b4 + 2] = 0.3f
                        weights[b4 + 3] = 0.4f
                    }

                    5 -> {
                        weights[b4] = 1f
                        weights[b4 + 1] = 0f
                        weights[b4 + 2] = 0f
                        weights[b4 + 3] = 0f
                    }

                    6 -> {
                        weights[b4] = 2f
                        weights[b4 + 1] = 3f
                        weights[b4 + 2] = 5f
                        weights[b4 + 3] = 7f
                    }

                    else -> {
                        weights[b4] = 0f
                        weights[b4 + 1] = 0f
                        weights[b4 + 2] = 0f
                        weights[b4 + 3] = 0f
                    }
                }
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

        val face = MeshFace(
            faceIndex = 0,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = joints,
            skinWeights = weights,
        )
        return DeterministicMeshFixture(face = face, weights = weights)
    }

    @Test
    fun benchmarkQuantizeBoneWeights4kVertices() {
        val fixture = buildDeterministicMeshFixture()
        val weights = fixture.weights
        val outBytes = ByteArray(VERTEX_COUNT * 4)
        val batchSize = 8
        var sink = 0L

        repeat(WARMUP_ITERS) {
            for (i in 0 until VERTEX_COUNT) {
                val base = i * 4
                GlesGeometryBuilder.quantizeBoneWeightsToBytes(
                    w0In = weights[base],
                    w1In = weights[base + 1],
                    w2In = weights[base + 2],
                    w3In = weights[base + 3],
                    out = outBytes,
                    offset = base,
                )
            }
            sink += (outBytes[0].toInt() and 0xFF) + (outBytes[outBytes.size - 4].toInt() and 0xFF)
        }

        val firstSum =
            (outBytes[0].toInt() and 0xFF) +
                (outBytes[1].toInt() and 0xFF) +
                (outBytes[2].toInt() and 0xFF) +
                (outBytes[3].toInt() and 0xFF)
        assertEquals(255, firstSum)

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                for (i in 0 until VERTEX_COUNT) {
                    val base = i * 4
                    GlesGeometryBuilder.quantizeBoneWeightsToBytes(
                        w0In = weights[base],
                        w1In = weights[base + 1],
                        w2In = weights[base + 2],
                        w3In = weights[base + 3],
                        out = outBytes,
                        offset = base,
                    )
                }
                localSink += (outBytes[(b * 16) % outBytes.size].toInt() and 0xFF).toLong()
            }
            samplesNanos[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "quantize_bone_weights_4k_vertices",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkPackStaticVertices4kMesh() {
        val fixture = buildDeterministicMeshFixture()
        val face = fixture.face
        val outBuffer = ByteBuffer.allocateDirect(VERTEX_COUNT * GlesGeometryBuilder.STATIC_STRIDE)
            .order(ByteOrder.nativeOrder())
        val outBoundsMinMax = FloatArray(6)
        val tangentsScratch = FloatArray(VERTEX_COUNT * 3)
        val bitangentsScratch = FloatArray(VERTEX_COUNT * 3)
        val batchSize = 4
        var sink = 0L

        repeat(WARMUP_ITERS) {
            GlesGeometryBuilder.packStaticVerticesInto(
                vertexCount = face.vertexCount,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                out = outBuffer,
                outBoundsMinMax = outBoundsMinMax,
                indices = face.indices,
                tangentsScratch = tangentsScratch,
                bitangentsScratch = bitangentsScratch,
            )
            sink += outBuffer.limit().toLong() + outBoundsMinMax[5].toBits().toLong()
        }

        assertEquals(VERTEX_COUNT * GlesGeometryBuilder.STATIC_STRIDE, outBuffer.limit())
        assertTrue(outBoundsMinMax.all { it.isFinite() })

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                GlesGeometryBuilder.packStaticVerticesInto(
                    vertexCount = face.vertexCount,
                    positions = face.positions,
                    normals = face.normals,
                    uvs = face.uvs,
                    out = outBuffer,
                    outBoundsMinMax = outBoundsMinMax,
                    indices = face.indices,
                    tangentsScratch = tangentsScratch,
                    bitangentsScratch = bitangentsScratch,
                )
                localSink += outBuffer.getFloat((b * GlesGeometryBuilder.STATIC_STRIDE + 32) % outBuffer.limit()).toBits().toLong()
                localSink += outBoundsMinMax[b % 6].toBits().toLong()
            }
            samplesNanos[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "pack_static_vertices_4k_mesh",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkFillRiggedVertices4kMesh() {
        val fixture = buildDeterministicMeshFixture()
        val face = fixture.face
        val outBuffer = ByteBuffer.allocateDirect(VERTEX_COUNT * GlesGeometryBuilder.RIGGED_STRIDE)
            .order(ByteOrder.nativeOrder())
        val batchSize = 4
        var sink = 0L

        repeat(WARMUP_ITERS) {
            val (center, half) = GlesGeometryBuilder.fillRiggedVertices(
                face = face,
                maxBoneIndex = 132,
                data = outBuffer,
            )
            sink += outBuffer.limit().toLong() + center.x.toBits().toLong() + half.z.toBits().toLong()
        }

        assertEquals(VERTEX_COUNT * GlesGeometryBuilder.RIGGED_STRIDE, outBuffer.limit())

        val samplesNanos = LongArray(SAMPLE_COUNT)
        for (s in 0 until SAMPLE_COUNT) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until batchSize) {
                val (center, half) = GlesGeometryBuilder.fillRiggedVertices(
                    face = face,
                    maxBoneIndex = 132,
                    data = outBuffer,
                )
                val offset = (b * GlesGeometryBuilder.RIGGED_STRIDE + 48) % outBuffer.limit()
                localSink += outBuffer.getInt(offset).toLong() + center.y.toBits().toLong() + half.x.toBits().toLong()
            }
            samplesNanos[s] = (System.nanoTime() - start) / batchSize
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "fill_rigged_vertices_4k_mesh",
            samplesNanos = samplesNanos,
            unit = "ms",
        )
    }
}
