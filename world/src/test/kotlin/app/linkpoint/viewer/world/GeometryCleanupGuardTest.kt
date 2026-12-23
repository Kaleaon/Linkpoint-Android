package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests verifying [Geometry]'s scoped exception cleanup guards for
 * single-face `uploadPacked`, consolidated `uploadPacked`, and `uploadConsolidated`, including
 * once-only native buffer destruction, suppressed cleanup error propagation, and safe
 * [NativeBufferPool] slab handoff/release without requiring native Filament JNI libraries.
 */
class GeometryCleanupGuardTest {

    private class FakeVertexBuffer(val id: String) {
        var destroyCount: Int = 0
    }

    private class FakeIndexBuffer(val id: String) {
        var destroyCount: Int = 0
    }

    @Test
    fun `withMeshGpuBuffers destroys nothing when buildVertexBuffer throws`() {
        var vbDestroyed = 0
        var ibDestroyed = 0

        try {
            val _ = Geometry.withMeshGpuBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                buildVertexBuffer = { throw IllegalStateException("vb build failed") },
                uploadVertexStreams = { throw AssertionError("must not be called") },
                buildIndexBuffer = { throw AssertionError("must not be called") },
                uploadIndexStream = { throw AssertionError("must not be called") },
                destroyVertexBuffer = { vbDestroyed++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("vb build failed", expected.message)
        }

        assertEquals(0, vbDestroyed)
        assertEquals(0, ibDestroyed)
    }

    @Test
    fun `withMeshGpuBuffers destroys only vb when uploadVertexStreams or buildIndexBuffer throws`() {
        val vb1 = FakeVertexBuffer("vb-stream-fail")
        var ibDestroyed = 0

        try {
            val _ = Geometry.withMeshGpuBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                buildVertexBuffer = { vb1 },
                uploadVertexStreams = { throw IllegalStateException("vertex stream failed") },
                buildIndexBuffer = { throw AssertionError("must not be called") },
                uploadIndexStream = { throw AssertionError("must not be called") },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("vertex stream failed", expected.message)
        }

        assertEquals(1, vb1.destroyCount)
        assertEquals(0, ibDestroyed)

        val vb2 = FakeVertexBuffer("vb-ib-build-fail")
        try {
            val _ = Geometry.withMeshGpuBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                buildVertexBuffer = { vb2 },
                uploadVertexStreams = {},
                buildIndexBuffer = { throw IllegalStateException("ib build failed") },
                uploadIndexStream = { fail("must not be called") },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("ib build failed", expected.message)
        }

        assertEquals(1, vb2.destroyCount)
        assertEquals(0, ibDestroyed)
    }

    @Test
    fun `withMeshGpuBuffers destroys ib then vb once when uploadIndexStream throws and attaches secondary errors`() {
        val vb = FakeVertexBuffer("vb-ib-upload-fail")
        val ib = FakeIndexBuffer("ib-upload-fail")
        val destroyOrder = mutableListOf<String>()
        val secondaryIbErr = RuntimeException("destroyIndexBuffer failed")

        try {
            val _ = Geometry.withMeshGpuBuffers(
                buildVertexBuffer = { vb },
                uploadVertexStreams = {},
                buildIndexBuffer = { ib },
                uploadIndexStream = { throw IllegalStateException("ib setBuffer failed") },
                destroyVertexBuffer = {
                    destroyOrder.add("vb")
                    it.destroyCount++
                },
                destroyIndexBuffer = {
                    destroyOrder.add("ib")
                    it.destroyCount++
                    throw secondaryIbErr
                },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("ib setBuffer failed", expected.message)
            assertEquals(1, expected.suppressed.size)
            assertSame(secondaryIbErr, expected.suppressed[0])
        }

        assertEquals(listOf("ib", "vb"), destroyOrder)
        assertEquals(1, ib.destroyCount)
        assertEquals(1, vb.destroyCount)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers releases all slabs and destroys nothing when packBuffers or buildVertexBuffer throws`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        var vbDestroyed = 0
        var ibDestroyed = 0

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                vertexBytes = 128,
                skinBytes = 64,
                indexBytes = 64,
                isGpuSkinned = true,
                stagingPool = pool,
                packBuffers = { _, _, _ -> throw IllegalStateException("pack failed") },
                buildVertexBuffer = { throw AssertionError("must not be called") },
                submitVertexStream = { _, _, _, _ -> throw AssertionError("must not be called") },
                buildIndexBuffer = { throw AssertionError("must not be called") },
                submitIndexStream = { _, _, _ -> throw AssertionError("must not be called") },
                destroyVertexBuffer = { vbDestroyed++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("pack failed", expected.message)
        }

        assertEquals(0, vbDestroyed)
        assertEquals(0, ibDestroyed)
        assertEquals(3, pool.pooledCount)
        assertEquals(256L, pool.pooledBytes)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers failing on vertex stream 0 destroys vb and releases all slabs`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-stream0-fail")
        var ibDestroyed = 0

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                vertexBytes = 128,
                skinBytes = 64,
                indexBytes = 64,
                isGpuSkinned = true,
                stagingPool = pool,
                packBuffers = { _, _, _ -> },
                buildVertexBuffer = { vb },
                submitVertexStream = { _, _, _, _ -> throw IllegalStateException("stream 0 failed") },
                buildIndexBuffer = { throw AssertionError("must not be called") },
                submitIndexStream = { _, _, _ -> throw AssertionError("must not be called") },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("stream 0 failed", expected.message)
        }

        assertEquals(1, vb.destroyCount)
        assertEquals(0, ibDestroyed)
        assertEquals(3, pool.pooledCount)
        assertEquals(256L, pool.pooledBytes)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers failing on skin stream 1 destroys vb and keeps accepted vertex slab handed off`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-skin-fail")
        var ibDestroyed = 0

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                vertexBytes = 128,
                skinBytes = 64,
                indexBytes = 64,
                isGpuSkinned = true,
                stagingPool = pool,
                packBuffers = { _, _, _ -> },
                buildVertexBuffer = { vb },
                submitVertexStream = { _, bufferIndex, _, _ ->
                    if (bufferIndex == 1) {
                        throw IllegalStateException("skin stream failed")
                    }
                },
                buildIndexBuffer = { throw AssertionError("must not be called") },
                submitIndexStream = { _, _, _ -> throw AssertionError("must not be called") },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("skin stream failed", expected.message)
        }

        assertEquals(1, vb.destroyCount)
        assertEquals(0, ibDestroyed)
        // Only skin (64B) and index (64B) slabs are released; vertex (128B) was already handed off.
        assertEquals(2, pool.pooledCount)
        assertEquals(128L, pool.pooledBytes)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers failing on buildIndexBuffer destroys vb and releases only index slab`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-ib-build-fail")
        var ibDestroyed = 0

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers<FakeVertexBuffer, FakeIndexBuffer, String>(
                vertexBytes = 128,
                skinBytes = 64,
                indexBytes = 64,
                isGpuSkinned = true,
                stagingPool = pool,
                packBuffers = { _, _, _ -> },
                buildVertexBuffer = { vb },
                submitVertexStream = { _, _, _, _ -> },
                buildIndexBuffer = { throw IllegalStateException("ib build failed") },
                submitIndexStream = { _, _, _ -> fail("must not be called") },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { ibDestroyed++ },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("ib build failed", expected.message)
        }

        assertEquals(1, vb.destroyCount)
        assertEquals(0, ibDestroyed)
        // Vertex and skin slabs were handed off; only index slab (64B) is released.
        assertEquals(1, pool.pooledCount)
        assertEquals(64L, pool.pooledBytes)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers failing on submitIndexStream destroys ib and vb and releases only index slab`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-ib-submit-fail")
        val ib = FakeIndexBuffer("ib-submit-fail")
        val destroyOrder = mutableListOf<String>()

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers(
                vertexBytes = 128,
                skinBytes = 0,
                indexBytes = 64,
                isGpuSkinned = false,
                stagingPool = pool,
                packBuffers = { _, _, _ -> },
                buildVertexBuffer = { vb },
                submitVertexStream = { _, _, _, _ -> },
                buildIndexBuffer = { ib },
                submitIndexStream = { _, _, _ -> throw IllegalStateException("ib submit failed") },
                destroyVertexBuffer = {
                    destroyOrder.add("vb")
                    it.destroyCount++
                },
                destroyIndexBuffer = {
                    destroyOrder.add("ib")
                    it.destroyCount++
                },
                buildResult = { _, _ -> "ok" },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("ib submit failed", expected.message)
        }

        assertEquals(listOf("ib", "vb"), destroyOrder)
        assertEquals(1, ib.destroyCount)
        assertEquals(1, vb.destroyCount)
        // Vertex slab was handed off; only index slab (64B) is released.
        assertEquals(1, pool.pooledCount)
        assertEquals(64L, pool.pooledBytes)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers failing in buildResult destroys ib and vb and releases no handed-off slabs`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-result-fail")
        val ib = FakeIndexBuffer("ib-result-fail")

        try {
            val _ = Geometry.uploadConsolidatedMeshBuffers(
                vertexBytes = 128,
                skinBytes = 0,
                indexBytes = 64,
                isGpuSkinned = false,
                stagingPool = pool,
                packBuffers = { _, _, _ -> },
                buildVertexBuffer = { vb },
                submitVertexStream = { _, _, _, _ -> },
                buildIndexBuffer = { ib },
                submitIndexStream = { _, _, _ -> },
                destroyVertexBuffer = { it.destroyCount++ },
                destroyIndexBuffer = { it.destroyCount++ },
                buildResult = { _, _ -> throw IllegalStateException("result assembly failed") },
            )
            fail("Expected IllegalStateException")
        } catch (expected: IllegalStateException) {
            assertEquals("result assembly failed", expected.message)
        }

        assertEquals(1, ib.destroyCount)
        assertEquals(1, vb.destroyCount)
        assertEquals(0, pool.pooledCount)
    }

    @Test
    fun `uploadConsolidatedMeshBuffers succeeds without destroying buffers or releasing handed-off slabs`() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 16384L)
        val vb = FakeVertexBuffer("vb-ok")
        val ib = FakeIndexBuffer("ib-ok")

        val result = Geometry.uploadConsolidatedMeshBuffers(
            vertexBytes = 128,
            skinBytes = 64,
            indexBytes = 64,
            isGpuSkinned = true,
            stagingPool = pool,
            packBuffers = { _, _, _ -> },
            buildVertexBuffer = { vb },
            submitVertexStream = { _, _, _, _ -> },
            buildIndexBuffer = { ib },
            submitIndexStream = { _, _, _ -> },
            destroyVertexBuffer = { fail("must not destroy vb on success") },
            destroyIndexBuffer = { fail("must not destroy ib on success") },
            buildResult = { createdVb, createdIb -> "${createdVb.id}:${createdIb.id}" },
        )

        assertEquals("vb-ok:ib-ok", result)
        assertEquals(0, vb.destroyCount)
        assertEquals(0, ib.destroyCount)
        assertEquals(0, pool.pooledCount)
    }
}
