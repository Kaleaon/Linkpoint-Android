package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MeshFace
import app.linkpoint.viewer.world.shared.BackgroundGeometryWorker
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.GeometryBuildSpec
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.VertexCacheOptimizer
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

class CompactVertexLayoutAndCacheOptTest {

    private fun buildGridMesh(
        cols: Int,
        rows: Int,
        scrambleTriangles: Boolean,
        withSkinning: Boolean = false,
    ): MeshFace {
        val vertexCount = cols * rows
        val positions = FloatArray(vertexCount * 3)
        val normals = FloatArray(vertexCount * 3)
        val uvs = FloatArray(vertexCount * 2)
        val joints = if (withSkinning) IntArray(vertexCount * 4) else null
        val weights = if (withSkinning) FloatArray(vertexCount * 4) else null

        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val idx = r * cols + c
                positions[idx * 3] = (c.toFloat() / (cols - 1)) - 0.5f
                positions[idx * 3 + 1] = (r.toFloat() / (rows - 1)) - 0.5f
                positions[idx * 3 + 2] = 0.05f * ((c + r) % 3)
                normals[idx * 3] = 0f
                normals[idx * 3 + 1] = 0f
                normals[idx * 3 + 2] = 1f
                uvs[idx * 2] = c.toFloat() / (cols - 1)
                uvs[idx * 2 + 1] = r.toFloat() / (rows - 1)
                if (joints != null && weights != null) {
                    joints[idx * 4] = idx % 12
                    joints[idx * 4 + 1] = (idx + 3) % 12
                    joints[idx * 4 + 2] = (idx + 5) % 12
                    joints[idx * 4 + 3] = 0
                    weights[idx * 4] = 0.6f
                    weights[idx * 4 + 1] = 0.3f
                    weights[idx * 4 + 2] = 0.1f
                    weights[idx * 4 + 3] = 0f
                }
            }
        }

        val quadCount = (cols - 1) * (rows - 1)
        val triList = ArrayList<IntArray>(quadCount * 2)
        for (r in 0 until rows - 1) {
            for (c in 0 until cols - 1) {
                val v00 = r * cols + c
                val v10 = v00 + 1
                val v01 = v00 + cols
                val v11 = v01 + 1
                triList += intArrayOf(v00, v10, v11)
                triList += intArrayOf(v00, v11, v01)
            }
        }

        val orderedTris = if (scrambleTriangles) {
            // Deterministic pseudo-random permutation that destroys spatial locality.
            val n = triList.size
            val perm = ArrayList<IntArray>(n)
            var cur = 0
            val step = 97 // coprime to most grid triangle counts; fallback if needed
            val used = BooleanArray(n)
            for (i in 0 until n) {
                while (used[cur]) cur = (cur + 1) % n
                used[cur] = true
                perm += triList[cur]
                cur = (cur + step) % n
            }
            perm
        } else {
            triList
        }

        val indices = IntArray(orderedTris.size * 3)
        for (t in orderedTris.indices) {
            indices[t * 3] = orderedTris[t][0]
            indices[t * 3 + 1] = orderedTris[t][1]
            indices[t * 3 + 2] = orderedTris[t][2]
        }

        return MeshFace(
            faceIndex = 0,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = indices,
            skinJoints = joints,
            skinWeights = weights,
        )
    }

    @Test
    fun `packStaticFace and packRiggedFace use 20-byte COMPACT_HALF layout for in-bounds vertices and report exact byte sizes`() {
        assertEquals(20, Geometry.COMPACT_STRIDE)
        assertEquals(28, Geometry.STRIDE)
        assertEquals(8, Geometry.SKIN_STRIDE)

        val positions = floatArrayOf(
            -0.5f, -0.25f, 0.125f,
            0.5f, 0.0f, -0.5f,
            0.0f, 0.75f, 0.25f,
        )
        val normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        )
        val uvs = floatArrayOf(
            0.0f,
            0.0f,
            1.0f,
            0.5f,
            0.25f,
            1.0f,
        )
        val face = MeshFace(
            faceIndex = 1,
            positions = positions,
            normals = normals,
            uvs = uvs,
            indices = intArrayOf(0, 1, 2),
            skinJoints = intArrayOf(1, 2, 0, 0, 3, 4, 0, 0, 5, 0, 0, 0),
            skinWeights = floatArrayOf(0.5f, 0.5f, 0f, 0f, 0.25f, 0.75f, 0f, 0f, 1f, 0f, 0f, 0f),
        )

        val staticPacked = Geometry.packStaticFace(face)
        assertEquals(FilamentVertexLayout.COMPACT_HALF, staticPacked.vertexLayout)
        assertEquals(3 * 20, staticPacked.vertexBuffer.remaining())
        assertEquals(3L * 20L + 3L * 2L + 112L, staticPacked.byteSize)

        // Verify HALF4 position (x, y, z, w=1.0) at offset 0 and HALF2 UV0 at offset 16.
        val vBuf = staticPacked.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        for (v in 0 until 3) {
            val base = v * Geometry.COMPACT_STRIDE
            assertEquals(positions[v * 3], decodeHalfBitsToFloat(vBuf.getShort(base)), 1e-3f)
            assertEquals(positions[v * 3 + 1], decodeHalfBitsToFloat(vBuf.getShort(base + 2)), 1e-3f)
            assertEquals(positions[v * 3 + 2], decodeHalfBitsToFloat(vBuf.getShort(base + 4)), 1e-3f)
            assertEquals(HALF_ONE_BITS, vBuf.getShort(base + 6))
            assertEquals(uvs[v * 2], decodeHalfBitsToFloat(vBuf.getShort(base + 16)), 1e-3f)
            assertEquals(uvs[v * 2 + 1], decodeHalfBitsToFloat(vBuf.getShort(base + 18)), 1e-3f)
        }

        val riggedPacked = Geometry.packRiggedFace(face, maxBoneIndex = 10)
        assertEquals(FilamentVertexLayout.COMPACT_HALF, riggedPacked.vertexLayout)
        assertEquals(3 * 20, riggedPacked.vertexBuffer.remaining())
        assertEquals(3 * 8, riggedPacked.skinBuffer!!.remaining())
        assertEquals(3L * 20L + 3L * 8L + 3L * 2L + 112L, riggedPacked.byteSize)

        // Verify GpuFace.estimatedGpuBytes reports 20B static / 28B rigged for COMPACT_HALF vs 28B / 36B for FLOAT.
        assertEquals(
            100L * 20L + 300L * 2L,
            GpuFace.estimatedGpuBytes(100, 300, isGpuSkinned = false, vertexLayout = FilamentVertexLayout.COMPACT_HALF),
        )
        assertEquals(
            100L * 28L + 300L * 2L,
            GpuFace.estimatedGpuBytes(100, 300, isGpuSkinned = true, vertexLayout = FilamentVertexLayout.COMPACT_HALF),
        )
        assertEquals(
            100L * 28L + 300L * 2L,
            GpuFace.estimatedGpuBytes(100, 300, isGpuSkinned = false, vertexLayout = FilamentVertexLayout.FLOAT),
        )
        assertEquals(
            100L * 36L + 300L * 2L,
            GpuFace.estimatedGpuBytes(100, 300, isGpuSkinned = true, vertexLayout = FilamentVertexLayout.FLOAT),
        )
    }

    @Test
    fun `out-of-range positions or planar UVs automatically fall back to 28-byte FLOAT layout and sanitize non-finite inputs`() {
        val compactFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val largePosFace = MeshFace(
            faceIndex = 1,
            positions = floatArrayOf(0f, 0f, 0f, 16.5f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val planarUvFace = MeshFace(
            faceIndex = 2,
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(-20.5f, 256.5f, 0.5f, 0.5f, 1f, 1f),
            indices = intArrayOf(0, 1, 2),
        )

        assertEquals(FilamentVertexLayout.COMPACT_HALF, Geometry.selectVertexLayout(compactFace))
        assertEquals(FilamentVertexLayout.FLOAT, Geometry.selectVertexLayout(largePosFace))
        assertEquals(FilamentVertexLayout.FLOAT, Geometry.selectVertexLayout(planarUvFace))

        // Consolidated layout falls back to FLOAT if ANY face requires FLOAT.
        assertEquals(FilamentVertexLayout.COMPACT_HALF, Geometry.selectConsolidatedVertexLayout(listOf(compactFace)))
        assertEquals(FilamentVertexLayout.FLOAT, Geometry.selectConsolidatedVertexLayout(listOf(compactFace, largePosFace)))
        assertEquals(FilamentVertexLayout.FLOAT, Geometry.selectConsolidatedVertexLayout(listOf(compactFace, planarUvFace)))

        val packedPlanar = Geometry.packStaticFace(planarUvFace)
        assertEquals(FilamentVertexLayout.FLOAT, packedPlanar.vertexLayout)
        assertEquals(3 * 28, packedPlanar.vertexBuffer.remaining())
        assertEquals(-20.5f, packedPlanar.vertexBuffer.getFloat(20), 0f)
        assertEquals(256.5f, packedPlanar.vertexBuffer.getFloat(24), 0f)

        // Non-finite positions and UVs are sanitized to 0.0 in COMPACT_HALF layout.
        val malformedFace = MeshFace(
            faceIndex = 3,
            positions = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.5f, 0f, 0f, 0f, 0.5f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = floatArrayOf(Float.NaN, Float.NEGATIVE_INFINITY, 0.5f, 0.5f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val packedMalformed = Geometry.packStaticFace(malformedFace)
        assertEquals(FilamentVertexLayout.COMPACT_HALF, packedMalformed.vertexLayout)
        assertEquals(HALF_ZERO_BITS, packedMalformed.vertexBuffer.getShort(0))
        assertEquals(HALF_ZERO_BITS, packedMalformed.vertexBuffer.getShort(2))
        assertEquals(HALF_ZERO_BITS, packedMalformed.vertexBuffer.getShort(4))
        assertEquals(HALF_ONE_BITS, packedMalformed.vertexBuffer.getShort(6))
        assertEquals(HALF_ZERO_BITS, packedMalformed.vertexBuffer.getShort(16))
        assertEquals(HALF_ZERO_BITS, packedMalformed.vertexBuffer.getShort(18))

        // Dynamic packing into COMPACT_HALF writes 20-byte vertices directly.
        val compactOut = ByteBuffer.allocateDirect(3 * Geometry.COMPACT_STRIDE).order(ByteOrder.nativeOrder())
        val bounds = FloatArray(6)
        Geometry.packDynamicVerticesInto(
            vertexCount = 3,
            positions = compactFace.positions,
            normals = compactFace.normals,
            uvs = compactFace.uvs,
            indices = compactFace.indices,
            out = compactOut,
            outBoundsMinMax = bounds,
            vertexLayout = FilamentVertexLayout.COMPACT_HALF,
        )
        assertEquals(3 * 20, compactOut.remaining())
        assertEquals(HALF_ONE_BITS, compactOut.getShort(6))
    }

    @Test
    fun `Forsyth triangle reordering and vertex-fetch remapping preserve winding, attributes, skin weights, and wireframe edges while reducing ACMR`() {
        val original = buildGridMesh(cols = 16, rows = 16, scrambleTriangles = true, withSkinning = true)
        val rawAcmr = VertexCacheOptimizer.computeAcmr(original.indices)

        val optimized = VertexCacheOptimizer.optimizeFace(original, remapVertexFetch = true)
        val optAcmr = VertexCacheOptimizer.computeAcmr(optimized.indices)

        assertEquals(original.vertexCount, optimized.vertexCount)
        assertEquals(original.indices.size, optimized.indices.size)
        assertTrue(
            "Expected Forsyth optimization to reduce ACMR significantly (raw=$rawAcmr, opt=$optAcmr)",
            optAcmr < rawAcmr * 0.65f,
        )

        // Build exact geometric+attribute triangle signatures (preserving winding order of vertices).
        fun vertexSignature(face: MeshFace, v: Int): String {
            val p = "${face.positions[v * 3]},${face.positions[v * 3 + 1]},${face.positions[v * 3 + 2]}"
            val n = "${face.normals[v * 3]},${face.normals[v * 3 + 1]},${face.normals[v * 3 + 2]}"
            val uv = "${face.uvs[v * 2]},${face.uvs[v * 2 + 1]}"
            val j = "${face.skinJoints!![v * 4]},${face.skinJoints!![v * 4 + 1]},${face.skinJoints!![v * 4 + 2]},${face.skinJoints!![v * 4 + 3]}"
            val w = "${face.skinWeights!![v * 4]},${face.skinWeights!![v * 4 + 1]},${face.skinWeights!![v * 4 + 2]},${face.skinWeights!![v * 4 + 3]}"
            return "$p|$n|$uv|$j|$w"
        }

        fun triangleMultiset(face: MeshFace): Map<String, Int> {
            val map = HashMap<String, Int>()
            var t = 0
            while (t + 2 < face.indices.size) {
                val key = "${vertexSignature(face, face.indices[t])}->${vertexSignature(face, face.indices[t + 1])}->${vertexSignature(face, face.indices[t + 2])}"
                map[key] = (map[key] ?: 0) + 1
                t += 3
            }
            return map
        }

        assertEquals(
            "Triangle multiset, exact winding, vertex attributes, and skin weights must be preserved",
            triangleMultiset(original),
            triangleMultiset(optimized),
        )

        // Verify wireframe edges built from optimized indices match original edges geometrically.
        fun wireframeEdgeSet(face: MeshFace): Set<String> {
            val lineIndices = WireframeEdgeIndexBuilder.buildLineIndices(face.indices, face.vertexCount)
            val edges = HashSet<String>(lineIndices.size / 2)
            var i = 0
            while (i + 1 < lineIndices.size) {
                val a = vertexSignature(face, lineIndices[i])
                val b = vertexSignature(face, lineIndices[i + 1])
                edges += if (a <= b) "$a<->$b" else "$b<->$a"
                i += 2
            }
            return edges
        }

        assertEquals(
            "Wireframe edge set must remain identical after triangle and vertex-fetch reordering",
            wireframeEdgeSet(original),
            wireframeEdgeSet(optimized),
        )
    }

    @Test
    fun `BackgroundGeometryWorker optimizes static meshes off-thread and preserves vertex order when includeCpuFaces is requested`() {
        val scrambled = buildGridMesh(cols = 12, rows = 12, scrambleTriangles = true)
        val rawAcmr = VertexCacheOptimizer.computeAcmr(scrambled.indices)

        val worker = BackgroundGeometryWorker(threadName = "test-cache-opt-worker")
        try {
            val staticKey = SharedGeometryKey.Mesh(UUID.randomUUID(), lod = "high", mirrorMask = 0)
            assertTrue(
                worker.enqueue(
                    key = staticKey,
                    spec = GeometryBuildSpec.Mesh(rawFaces = listOf(scrambled), mirrorMask = 0),
                    distanceSq = 1f,
                    localId = 1L,
                    includeCpuFaces = false,
                ),
            )
            assertTrue(worker.awaitIdleForTest(5_000L))
            val staticReady = worker.pollReady()
            assertNotNull(staticReady)
            val packedStatic = staticReady!!.packedFaces.single()
            assertEquals(FilamentVertexLayout.COMPACT_HALF, packedStatic.vertexLayout)
            assertEquals(scrambled.vertexCount * 20, packedStatic.vertexBuffer.remaining())

            // Extract packed indices and verify ACMR dropped.
            val ib = packedStatic.indexBuffer.duplicate().order(ByteOrder.nativeOrder())
            val packedIndices = IntArray(packedStatic.indexCount) { ib.getShort().toInt() and 0xFFFF }
            val workerAcmr = VertexCacheOptimizer.computeAcmr(packedIndices)
            assertTrue("Worker must optimize triangle cache order (raw=$rawAcmr, worker=$workerAcmr)", workerAcmr < rawAcmr * 0.7f)

            // When includeCpuFaces = true (e.g. flexible prims), vertex ordering must stay identical to original.
            val dynamicKey = SharedGeometryKey.Mesh(UUID.randomUUID(), lod = "high", mirrorMask = 0)
            assertTrue(
                worker.enqueue(
                    key = dynamicKey,
                    spec = GeometryBuildSpec.Mesh(rawFaces = listOf(scrambled), mirrorMask = 0),
                    distanceSq = 1f,
                    localId = 2L,
                    includeCpuFaces = true,
                ),
            )
            assertTrue(worker.awaitIdleForTest(5_000L))
            val dynamicReady = worker.pollReady()
            assertNotNull(dynamicReady)
            val retainedCpu = dynamicReady!!.cpuFaces!!.single()
            assertArrayEquals(
                "Dynamic CPU-retained face must skip vertex-fetch remapping so vertex positions stay in original order",
                scrambled.positions,
                retainedCpu.positions,
                0f,
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `packRiggedFace with remapVertexFetch false preserves vertex order while still reducing ACMR`() {
        val original = buildGridMesh(cols = 12, rows = 12, scrambleTriangles = true, withSkinning = true)
        val rawAcmr = VertexCacheOptimizer.computeAcmr(original.indices)

        val packedPreserved = Geometry.packRiggedFace(
            f = original,
            maxBoneIndex = 11,
            optimizeCache = true,
            remapVertexFetch = false,
        )
        assertEquals(original.vertexCount, packedPreserved.vertexCount)
        assertEquals(original.indices.size, packedPreserved.indexCount)

        val preservedIb = packedPreserved.indexBuffer.duplicate().order(ByteOrder.nativeOrder())
        val preservedIndices = IntArray(packedPreserved.indexCount) { preservedIb.getShort().toInt() and 0xFFFF }
        val preservedAcmr = VertexCacheOptimizer.computeAcmr(preservedIndices)
        assertTrue(
            "Forsyth triangle reordering must still reduce ACMR when remapVertexFetch=false (raw=$rawAcmr, opt=$preservedAcmr)",
            preservedAcmr < rawAcmr * 0.7f,
        )

        val vBuf = packedPreserved.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        val sBuf = packedPreserved.skinBuffer!!.duplicate().order(ByteOrder.nativeOrder())
        val stride = packedPreserved.vertexLayout.strideBytes
        for (v in 0 until original.vertexCount) {
            val vBase = v * stride
            if (packedPreserved.vertexLayout == FilamentVertexLayout.COMPACT_HALF) {
                assertEquals(original.positions[v * 3], decodeHalfBitsToFloat(vBuf.getShort(vBase)), 2e-3f)
                assertEquals(original.positions[v * 3 + 1], decodeHalfBitsToFloat(vBuf.getShort(vBase + 2)), 2e-3f)
                assertEquals(original.positions[v * 3 + 2], decodeHalfBitsToFloat(vBuf.getShort(vBase + 4)), 2e-3f)
                assertEquals(original.uvs[v * 2], decodeHalfBitsToFloat(vBuf.getShort(vBase + 16)), 2e-3f)
                assertEquals(original.uvs[v * 2 + 1], decodeHalfBitsToFloat(vBuf.getShort(vBase + 18)), 2e-3f)
            } else {
                assertEquals(original.positions[v * 3], vBuf.getFloat(vBase), 1e-5f)
                assertEquals(original.positions[v * 3 + 1], vBuf.getFloat(vBase + 4), 1e-5f)
                assertEquals(original.positions[v * 3 + 2], vBuf.getFloat(vBase + 8), 1e-5f)
                assertEquals(original.uvs[v * 2], vBuf.getFloat(vBase + 20), 1e-5f)
                assertEquals(original.uvs[v * 2 + 1], vBuf.getFloat(vBase + 24), 1e-5f)
            }
            val sBase = v * Geometry.SKIN_STRIDE
            assertEquals(original.skinJoints!![v * 4], sBuf.get(sBase).toInt() and 0xFF)
            assertEquals(original.skinJoints!![v * 4 + 1], sBuf.get(sBase + 1).toInt() and 0xFF)
            assertEquals(original.skinJoints!![v * 4 + 2], sBuf.get(sBase + 2).toInt() and 0xFF)
            assertEquals(original.skinJoints!![v * 4 + 3], sBuf.get(sBase + 3).toInt() and 0xFF)
        }

        // Default remapVertexFetch = true still remaps vertex order for non-morphed rigged meshes.
        val packedRemapped = Geometry.packRiggedFace(original, maxBoneIndex = 11)
        val remappedBuf = packedRemapped.vertexBuffer.duplicate().order(ByteOrder.nativeOrder())
        var displacedVertices = 0
        for (v in 0 until original.vertexCount) {
            val vBase = v * packedRemapped.vertexLayout.strideBytes
            val px = if (packedRemapped.vertexLayout == FilamentVertexLayout.COMPACT_HALF) {
                decodeHalfBitsToFloat(remappedBuf.getShort(vBase))
            } else {
                remappedBuf.getFloat(vBase)
            }
            if (kotlin.math.abs(px - original.positions[v * 3]) > 1e-2f) {
                displacedVertices++
            }
        }
        assertTrue(
            "Default packRiggedFace(remapVertexFetch=true) should remap vertex order on scrambled rigged mesh",
            displacedVertices > 0,
        )
    }
}
