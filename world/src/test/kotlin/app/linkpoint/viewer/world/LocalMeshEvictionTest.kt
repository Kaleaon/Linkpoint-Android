package app.linkpoint.viewer.world

import app.linkpoint.core.scene.LocalMeshRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalMeshEvictionTest {
    private data class FakeGpuFace(val id: String, val bytes: Long)

    private fun syntheticLocalMeshId(seq: Long): UUID = UUID(
        0x4c504c4d_4c4d4000L or (seq and 0x0FFFL),
        0x8000000000000000UL.toLong() or seq,
    )

    @Test
    fun evictMatchingEvictsOnlyTargetStaticAndRiggedKeysAndInvokesCallback() {
        val localId = syntheticLocalMeshId(1L)
        val remoteId = UUID.randomUUID()
        val evictedKeys = ArrayList<RiggedMeshCacheKey>()
        val destroyedFaces = ArrayList<FakeGpuFace>()

        val cache = BoundedGpuGeometryCache<RiggedMeshCacheKey, FakeGpuFace>(
            maxEntries = 16,
            maxEstimatedBytes = 1024L * 1024L,
            estimateFaceBytes = { it.bytes },
            onEvictKey = { evictedKeys.add(it) },
        )

        val localKeyHigh = RiggedMeshCacheKey(assetId = localId, lod = "high_lod", maxBoneIndex = 25)
        val localKeyMed = RiggedMeshCacheKey(assetId = localId, lod = "medium_lod", maxBoneIndex = 25)
        val remoteKeyHigh = RiggedMeshCacheKey(assetId = remoteId, lod = "high_lod", maxBoneIndex = 25)

        val localFace1 = FakeGpuFace("local-high", 1024L)
        val localFace2 = FakeGpuFace("local-med", 512L)
        val remoteFace = FakeGpuFace("remote-high", 2048L)

        cache.put(localKeyHigh, listOf(localFace1))
        cache.put(localKeyMed, listOf(localFace2))
        cache.put(remoteKeyHigh, listOf(remoteFace))

        val evictedCount = cache.evictMatching { LocalMeshRegistry.isLocalMeshId(it.assetId) }
        assertEquals(2, evictedCount)
        assertEquals(setOf(localKeyHigh, localKeyMed), evictedKeys.toSet())
        assertNull(cache.get(localKeyHigh))
        assertNull(cache.get(localKeyMed))
        assertNotNull(cache.get(remoteKeyHigh))
        assertEquals(2048L, cache.totalEstimatedBytes)

        val swept = cache.sweepPending(activeFaces = setOf(remoteFace)) { destroyedFaces.add(it) }
        assertEquals(2, swept)
        assertEquals(setOf(localFace1, localFace2), destroyedFaces.toSet())
        assertFalse(remoteFace in destroyedFaces)
    }

    @Test
    fun activeRenderEngineRegistryDispatchesMeshAndLocalMeshEvictions() {
        val registry = ActiveRenderEngineRegistry()
        val evictedBatch = ArrayList<UUID>()
        var localMeshEvictCalls = 0

        val fakeEngine = java.lang.reflect.Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, args ->
            when (method.name) {
                "evictMeshes" -> {
                    @Suppress("UNCHECKED_CAST")
                    evictedBatch.addAll(args[0] as Collection<UUID>)
                    Unit
                }

                "evictLocalMeshes" -> {
                    localMeshEvictCalls++
                    Unit
                }

                else -> null
            }
        } as WorldRenderEngine

        registry.register(fakeEngine)
        val id = syntheticLocalMeshId(2L)
        assertTrue(registry.dispatchEvictMeshes(listOf(id)))
        assertEquals(listOf(id), evictedBatch)

        assertTrue(registry.dispatchEvictLocalMeshes())
        assertEquals(1, localMeshEvictCalls)

        registry.unregister(fakeEngine)
        assertFalse(registry.dispatchEvictLocalMeshes())
    }
}
