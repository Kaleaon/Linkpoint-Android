package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DEFAULT_AWAIT_TIMEOUT_MS
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshOccluderProxyBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class MeshOccluderProxyBoxTest {

    /** Builds a watertight, outward-oriented (CCW) closed box spanning `minX..maxX` x `minY..maxY` x `minZ..maxZ`. */
    private fun closedBoxFace(
        minX: Float,
        minY: Float,
        minZ: Float,
        maxX: Float,
        maxY: Float,
        maxZ: Float,
        invertWinding: Boolean = false,
        faceIndex: Int = 0,
        skinJoints: IntArray? = null,
        skinWeights: FloatArray? = null,
    ): MeshFace {
        val positions = floatArrayOf(
            minX, minY, minZ, // 0
            maxX, minY, minZ, // 1
            minX, maxY, minZ, // 2
            maxX, maxY, minZ, // 3
            minX, minY, maxZ, // 4
            maxX, minY, maxZ, // 5
            minX, maxY, maxZ, // 6
            maxX, maxY, maxZ, // 7
        )
        // Outward-facing CCW triangles for all 6 faces (matching unit cube convention).
        val baseIndices = intArrayOf(
            0, 4, 6, 0, 6, 2, // -X
            1, 3, 7, 1, 7, 5, // +X
            0, 1, 5, 0, 5, 4, // -Y
            2, 6, 7, 2, 7, 3, // +Y
            0, 2, 3, 0, 3, 1, // -Z
            4, 5, 7, 4, 7, 6, // +Z
        )
        val indices = if (invertWinding) {
            IntArray(baseIndices.size) { i ->
                when (i % 3) {
                    1 -> baseIndices[i + 1]
                    2 -> baseIndices[i - 1]
                    else -> baseIndices[i]
                }
            }
        } else {
            baseIndices
        }
        return MeshFace(
            faceIndex = faceIndex,
            positions = positions,
            normals = FloatArray(positions.size),
            uvs = FloatArray(16),
            indices = indices,
            skinJoints = skinJoints,
            skinWeights = skinWeights,
        )
    }

    private fun dummyHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    @Test
    fun solidClosedCubeProducesConservativeInscribedProxyBox() {
        val mesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(closedBoxFace(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f)),
            hasSkin = false,
            skin = null,
        )
        val proxy = MeshOccluderProxyBuilder.buildConservativeInscribedBox(mesh)
        assertNotNull("Solid closed cube should produce a proxy box", proxy)
        proxy!!
        assertEquals(1, proxy.faceCount)
        assertTrue("minX should be strictly inside cube", proxy.minX > -0.5f && proxy.minX < -0.48f)
        assertTrue("maxX should be strictly inside cube", proxy.maxX < 0.5f && proxy.maxX > 0.48f)
        assertTrue("minY should be strictly inside cube", proxy.minY > -0.5f && proxy.minY < -0.48f)
        assertTrue("maxY should be strictly inside cube", proxy.maxY < 0.5f && proxy.maxY > 0.48f)
        assertTrue("minZ should be strictly inside cube", proxy.minZ > -0.5f && proxy.minZ < -0.48f)
        assertTrue("maxZ should be strictly inside cube", proxy.maxZ < 0.5f && proxy.maxZ > 0.48f)
    }

    @Test
    fun sparseClosedMeshProxyBoxRecordsMaterialSlotSpanFaceCount() {
        // Single closed box at material slot 3 (e.g. slots 0..2 were NoGeometry): faces.size == 1, slot span == 4.
        val mesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(closedBoxFace(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f, faceIndex = 3)),
            hasSkin = false,
            skin = null,
        )
        val proxy = MeshOccluderProxyBuilder.buildConservativeInscribedBox(mesh)
        assertNotNull("Sparse solid closed cube should produce a proxy box", proxy)
        assertEquals("Proxy faceCount must record material slot span (max faceIndex + 1)", 4, proxy!!.faceCount)
    }

    @Test
    fun offsetSolidBoxPreservesLocalCenterOffset() {
        val mesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = listOf(closedBoxFace(0.1f, -0.4f, 0.0f, 0.5f, 0.4f, 0.5f)),
            hasSkin = false,
            skin = null,
        )
        val proxy = MeshOccluderProxyBuilder.buildConservativeInscribedBox(mesh)
        assertNotNull(proxy)
        proxy!!
        assertEquals(0.3f, proxy.centerX, 1e-3f)
        assertEquals(0.0f, proxy.centerY, 1e-3f)
        assertEquals(0.25f, proxy.centerZ, 1e-3f)
    }

    @Test
    fun riggedMeshIsExcludedFromProxyBox() {
        val riggedFace = closedBoxFace(
            -0.5f,
            -0.5f,
            -0.5f,
            0.5f,
            0.5f,
            0.5f,
            skinJoints = IntArray(8 * 4),
            skinWeights = FloatArray(8 * 4) { if (it % 4 == 0) 1f else 0f },
        )
        val skin = LlMesh.MeshSkin(
            jointNames = listOf("mPelvis"),
            bindShape = FloatArray(16) { if (it % 5 == 0) 1f else 0f },
            inverseBind = listOf(FloatArray(16) { if (it % 5 == 0) 1f else 0f }),
            altInverseBind = null,
            pelvisOffset = null,
        )
        val mesh = LlMesh.Decoded(lod = "high_lod", faces = listOf(riggedFace), hasSkin = true, skin = skin)
        assertNull("Rigged mesh must never produce an occluder proxy box", MeshOccluderProxyBuilder.buildConservativeInscribedBox(mesh))
    }

    @Test
    fun openPlaneAndMissingFaceBoxAreRejected() {
        // Single-sided quad (2 triangles)
        val planeFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(-0.5f, 0f, -0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f),
            normals = FloatArray(12),
            uvs = FloatArray(8),
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
        )
        assertNull(
            "Open plane must be rejected",
            MeshOccluderProxyBuilder.buildConservativeInscribedBox(LlMesh.Decoded("high_lod", listOf(planeFace), false)),
        )

        // Box missing its +Z cap (open top)
        val full = closedBoxFace(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f)
        val openTopFace = MeshFace(
            faceIndex = 0,
            positions = full.positions,
            normals = full.normals,
            uvs = full.uvs,
            indices = full.indices.copyOf(full.indices.size - 6),
        )
        assertNull(
            "Open-top box must fail watertight check",
            MeshOccluderProxyBuilder.buildConservativeInscribedBox(LlMesh.Decoded("high_lod", listOf(openTopFace), false)),
        )
    }

    @Test
    fun thinWalledHollowRoomIsRejectedConservatively() {
        // Outer shell [-0.5, 0.5]^3 + inverted inner cavity [-0.45, 0.45]^3 (thin 0.05 wall < 1/8 grid cell).
        val outer = closedBoxFace(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f, invertWinding = false, faceIndex = 0)
        val inner = closedBoxFace(-0.45f, -0.45f, -0.45f, 0.45f, 0.45f, 0.45f, invertWinding = true, faceIndex = 1)
        val hollowMesh = LlMesh.Decoded("high_lod", listOf(outer, inner), hasSkin = false)
        assertNull(
            "Thin-walled hollow room must not produce an interior-spanning proxy box",
            MeshOccluderProxyBuilder.buildConservativeInscribedBox(hollowMesh),
        )
    }

    @Test
    fun meshFetcherPeekOccluderProxyBoxIsThreadSafeUnderConcurrentWritesAndClears() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val fetcher = MeshFetcher(dummyHttp(), scope, { null }, maxMetadataEntries = 64)
            val solidMesh = LlMesh.Decoded(
                lod = "high_lod",
                faces = listOf(closedBoxFace(-0.5f, -0.5f, -0.5f, 0.5f, 0.5f, 0.5f)),
                hasSkin = false,
            )
            val ids = List(96) { i -> UUID(0x2000L, i.toLong() + 1L) }

            val failure = AtomicReference<Throwable?>(null)
            val start = CountDownLatch(1)
            val done = CountDownLatch(4)

            val writer = Thread {
                try {
                    assertTrue(
                        "Timed out waiting for start latch",
                        start.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                    )
                    for (iter in 0 until 200) {
                        val id = ids[iter % ids.size]
                        fetcher.recordDecodedMeshForTest(id, solidMesh)
                        if (iter % 50 == 49) {
                            fetcher.clear()
                        }
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
            val readers = List(3) { r ->
                Thread {
                    try {
                        assertTrue(
                            "Timed out waiting for start latch",
                            start.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                        )
                        for (iter in 0 until 600) {
                            val id = ids[(iter + r * 17) % ids.size]
                            val proxy = fetcher.peekOccluderProxyBox(id)
                            if (proxy != null) {
                                assertTrue(proxy.extentX > 0.9f)
                            }
                            assertNull(fetcher.peekOccluderProxyBox(FaceAppearance.NULL_ID))
                        }
                    } catch (t: Throwable) {
                        val _ = failure.compareAndSet(null, t)
                    } finally {
                        done.countDown()
                    }
                }
            }

            writer.start()
            readers.forEach { it.start() }
            start.countDown()
            assertTrue(
                "Timed out waiting for concurrent workers to finish",
                done.await(DEFAULT_AWAIT_TIMEOUT_MS, TimeUnit.MILLISECONDS),
            )
            assertNull("Concurrent peekOccluderProxyBox must not throw", failure.get())

            // Verify final write is readable.
            fetcher.recordDecodedMeshForTest(ids[0], solidMesh)
            assertNotNull(fetcher.peekOccluderProxyBox(ids[0]))
        } finally {
            scope.cancel()
        }
    }
}
