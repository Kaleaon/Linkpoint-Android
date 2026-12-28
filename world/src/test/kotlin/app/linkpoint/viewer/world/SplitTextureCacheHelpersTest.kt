package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.BoundedGpuLruCache
import app.linkpoint.viewer.world.shared.wrapUnitCoord
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitTextureCacheHelpersTest {
    @Test
    fun boundedGpuLruCacheRespectsAccessOrderProtectKeyKeepAtLeastOneResizeAndTrim() {
        val evicted = mutableListOf<String>()
        val cache = BoundedGpuLruCache<String, Pair<String, Long>>(
            maxEntries = 2,
            maxBytes = 100L,
            bytesOf = { it.second },
            onEvict = { evicted += it.first },
        )

        cache.put("a", "a" to 40L)
        cache.put("b", "b" to 40L)
        // Touch "a" so "b" becomes eldest.
        assertNotNull(cache.get("a"))
        cache.put("c", "c" to 40L)

        assertEquals(listOf("b"), evicted)
        assertEquals(2, cache.size)
        assertEquals(80L, cache.estimatedBytes)
        assertNull(cache.get("b"))

        // Single entry larger than maxBytes is preserved by keepAtLeastOne + protectKey.
        cache.put("huge", "huge" to 250L)
        assertEquals(listOf("b", "a", "c"), evicted)
        assertEquals(1, cache.size)
        assertEquals(250L, cache.estimatedBytes)
        assertNotNull(cache.get("huge"))

        // resize(keepAtLeastOne = false) evicts the oversized entry.
        cache.resize(newMaxEntries = 2, newMaxBytes = 100L)
        assertEquals(listOf("b", "a", "c", "huge"), evicted)
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedBytes)

        // trimMemory(aggressive = false) evicts half; aggressive = true evicts all.
        cache.resize(newMaxEntries = 4, newMaxBytes = 400L)
        cache.put("k1", "k1" to 50L)
        cache.put("k2", "k2" to 50L)
        cache.put("k3", "k3" to 50L)
        cache.put("k4", "k4" to 50L)
        evicted.clear()

        cache.trimMemory(aggressive = false)
        assertEquals(listOf("k1", "k2"), evicted)
        assertEquals(2, cache.size)
        assertEquals(100L, cache.estimatedBytes)

        cache.trimMemory(aggressive = true)
        assertEquals(listOf("k1", "k2", "k3", "k4"), evicted)
        assertEquals(0, cache.size)
        assertEquals(0L, cache.estimatedBytes)
    }

    @Test
    fun stageAndUploadMipLevelSupportsRg8TwoByteRowsFlipAndPoolReleaseOnError() {
        val pool = NativeBufferPool(
            minSlabBytes = 64,
            maxRetainedSlabBytes = 1024,
            maxTotalRetainedBytes = 4096,
        )
        // 2x2 RG8 image (row 0 = [1,2, 3,4], row 1 = [5,6, 7,8]).
        val rg8 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        var captured = ByteArray(0)

        stageAndUploadMipLevel(
            src = rg8,
            width = 2,
            height = 2,
            bytesPerPixel = 2,
            isTopDown = false,
            stagingPool = pool,
        ) { buf, executor, callback ->
            captured = ByteArray(buf.remaining())
            val _ = buf.get(captured)
            assertNotNull(executor)
            assertNotNull(callback)
            executor!!.execute(callback!!)
        }

        // Bottom-up upload flips rows: row 1 first, then row 0.
        assertArrayEquals(byteArrayOf(5, 6, 7, 8, 1, 2, 3, 4), captured)
        assertEquals(1L, pool.missCount)
        assertEquals(1, pool.pooledCount)

        // Throwing during upload releases slab back to pool immediately.
        var threw = false
        try {
            stageAndUploadMipLevel(
                src = rg8,
                width = 2,
                height = 2,
                bytesPerPixel = 2,
                isTopDown = true,
                stagingPool = pool,
            ) { _, _, _ ->
                throw IllegalStateException("simulated RG8 upload failure")
            }
        } catch (_: IllegalStateException) {
            threw = true
        }
        assertTrue(threw)
        assertEquals(1L, pool.hitCount)
        assertEquals(1, pool.pooledCount)
    }

    @Test
    fun wrapUnitCoordWrapsPositiveNegativeAndBoundaryCoordinates() {
        assertEquals(0f, wrapUnitCoord(0f), 1e-6f)
        assertEquals(0f, wrapUnitCoord(1f), 1e-6f)
        assertEquals(0.25f, wrapUnitCoord(1.25f), 1e-6f)
        assertEquals(0.75f, wrapUnitCoord(-0.25f), 1e-6f)
        assertEquals(0f, wrapUnitCoord(-1f), 1e-6f)
    }
}
