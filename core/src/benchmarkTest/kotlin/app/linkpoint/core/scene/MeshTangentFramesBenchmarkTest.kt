package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic JVM benchmark for [MeshTangentFrames] covering:
 * - [MeshTangentFrames.packFaceTangentsShort4Into] across all [AvatarBodyMesh.COMPACTED_MESH] faces,
 * - [MeshTangentFrames.packFaceTangentsShort4Into] on a 4,096-vertex mesh containing degenerate UV
 *   triangles (exercising the neighbor-fill fallback pass), and
 * - [MeshTangentFrames.accumulateUvTangentsInto] with caller-reused scratch buffers.
 */
class MeshTangentFramesBenchmarkTest {

    private companion object {
        const val GRID_SIZE = 64

        /**
         * Build a deterministic 4,096-vertex curved grid mesh whose every 8th quad column has
         * collapsed UVs so degenerate-UV triangles sit adjacent to valid UV triangles and exercise
         * the neighbor-fill loop in [MeshTangentFrames.accumulateUvTangentsInto].
         */
        fun buildDegenerateUvGridFace(): MeshFace {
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
                    // Collapse U across periodic seam columns so adjacent triangles have det == 0.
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

            return MeshFace(
                faceIndex = 0,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = indices,
            )
        }
    }

    @Test
    fun benchmarkAvatarBodyAndDegenerateUvTangentPacking() {
        val avatarFaces = AvatarBodyMesh.COMPACTED_MESH.faces
        assertTrue("Expected non-empty AvatarBodyMesh.COMPACTED_MESH.faces", avatarFaces.isNotEmpty())
        val totalAvatarVertices = avatarFaces.sumOf { it.vertexCount }
        val avatarTangentOut = ShortArray(totalAvatarVertices * 4)

        val gridFace = buildDegenerateUvGridFace()
        val gridVertices = gridFace.vertexCount
        val gridTangentOut = ShortArray(gridVertices * 4)
        val scratchTangents = FloatArray(gridVertices * 3)
        val scratchBitangents = FloatArray(gridVertices * 3)

        val warmupIterations = 24
        val sampleCount = 35
        val avatarBatch = 8
        val gridPackBatch = 4
        val accumulateBatch = 6
        var sink = 0L

        // Warmup all three hot paths.
        repeat(warmupIterations) {
            var offset = 0
            for (face in avatarFaces) {
                MeshTangentFrames.packFaceTangentsShort4Into(face, avatarTangentOut, offset)
                offset += face.vertexCount * 4
            }
            MeshTangentFrames.packFaceTangentsShort4Into(gridFace, gridTangentOut)
            MeshTangentFrames.accumulateUvTangentsInto(
                vertexCount = gridVertices,
                positions = gridFace.positions,
                uvs = gridFace.uvs,
                indices = gridFace.indices,
                outTangents = scratchTangents,
                outBitangents = scratchBitangents,
            )
            sink += avatarTangentOut[0].toLong() + gridTangentOut[3].toLong() + scratchTangents[0].toBits().toLong()
        }

        // Verify degenerate-UV vertices received non-zero tangents from valid triangle neighbors.
        val seamVertex = 1 * GRID_SIZE + 4
        val seamOffset = seamVertex * 3
        val seamTangentMagSq =
            scratchTangents[seamOffset] * scratchTangents[seamOffset] +
                scratchTangents[seamOffset + 1] * scratchTangents[seamOffset + 1] +
                scratchTangents[seamOffset + 2] * scratchTangents[seamOffset + 2]
        assertTrue(
            "Expected neighbor-filled tangent on degenerate-UV vertex $seamVertex",
            seamTangentMagSq > 0f,
        )

        val avatarSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until avatarBatch) {
                var offset = 0
                for (face in avatarFaces) {
                    MeshTangentFrames.packFaceTangentsShort4Into(face, avatarTangentOut, offset)
                    offset += face.vertexCount * 4
                }
                localSink += avatarTangentOut[(b * 13) % avatarTangentOut.size].toLong()
            }
            avatarSamples[s] = (System.nanoTime() - start) / avatarBatch
            sink = sink xor localSink
        }

        val gridPackSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until gridPackBatch) {
                MeshTangentFrames.packFaceTangentsShort4Into(gridFace, gridTangentOut)
                localSink += gridTangentOut[(b * 31) % gridTangentOut.size].toLong()
            }
            gridPackSamples[s] = (System.nanoTime() - start) / gridPackBatch
            sink = sink xor localSink
        }

        val accumulateSamples = LongArray(sampleCount)
        for (s in 0 until sampleCount) {
            val start = System.nanoTime()
            var localSink = 0L
            for (b in 0 until accumulateBatch) {
                MeshTangentFrames.accumulateUvTangentsInto(
                    vertexCount = gridVertices,
                    positions = gridFace.positions,
                    uvs = gridFace.uvs,
                    indices = gridFace.indices,
                    outTangents = scratchTangents,
                    outBitangents = scratchBitangents,
                )
                val probe = (b * 17) % scratchTangents.size
                localSink += scratchTangents[probe].toBits().toLong() + scratchBitangents[probe].toBits().toLong()
            }
            accumulateSamples[s] = (System.nanoTime() - start) / accumulateBatch
            sink = sink xor localSink
        }

        val blackhole = BenchmarkBlackhole()
        blackhole.consume(sink)
        val _ = blackhole.flush()
        assertTrue(blackhole.consumedCount > 0L)

        BenchmarkReporter.recordNanos(
            suite = "MeshTangentFramesBenchmarkTest",
            metric = "pack_avatar_body_mesh_faces_short4",
            samplesNanos = avatarSamples,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshTangentFramesBenchmarkTest",
            metric = "pack_4k_mesh_degenerate_uvs_short4",
            samplesNanos = gridPackSamples,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "MeshTangentFramesBenchmarkTest",
            metric = "accumulate_uv_tangents_4k_reused_scratch",
            samplesNanos = accumulateSamples,
            unit = "ms",
        )
    }
}
