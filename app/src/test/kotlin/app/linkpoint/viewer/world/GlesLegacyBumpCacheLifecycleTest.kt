package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.rebindOrClearDrawItemsTexture
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests for [GlesLegacyBumpCache] pre-delete callback ordering and
 * draw-item scrubbing across mid-build LRU eviction, [GlesLegacyBumpCache.clearLuminanceCache],
 * [GlesLegacyBumpCache.resetAfterContextLoss], and [GlesLegacyBumpCache.destroy].
 */
class GlesLegacyBumpCacheLifecycleTest {
    private val identity = FloatArray(16)

    private fun sampleRgbaTexture(seed: Int, dim: Int = 4): TextureData {
        val rgba = ByteArray(dim * dim * 4) { idx ->
            when (idx % 4) {
                3 -> 0xFF.toByte()
                else -> ((idx + seed * 17) and 0xFF).toByte()
            }
        }
        return TextureData(
            width = dim,
            height = dim,
            hasAlpha = false,
            levels = listOf(rgba),
            isFullyTransparent = false,
            isTopDown = true,
        )
    }

    private fun drawItem(
        localId: Long,
        mesh: String,
        textureGlId: Int,
        normalTexGlId: Int,
        hasNormalMap: Boolean = normalTexGlId != 0,
        normalTexFlipY: Boolean = false,
        isTransparent: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = identity,
        textureGlId = textureGlId,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = if (isTransparent) 0.5f else 1f,
        isTransparent = isTransparent,
        normalTexGlId = normalTexGlId,
        hasNormalMap = hasNormalMap,
        normalTexFlipY = normalTexFlipY,
    )

    private fun populatePool(count: Int): Pair<SharedRenderResourcePool, List<UUID>> {
        val pool = SharedRenderResourcePool(
            maxTexturePoolBytes = 4L * 1024L * 1024L,
            maxGeometryPoolBytes = 256L * 1024L,
        )
        val ids = List(count) { i -> UUID(0L, (i + 1).toLong()) }
        ids.forEachIndexed { idx, id ->
            pool.putTexture(id, sampleRgbaTexture(seed = idx))
        }
        return pool to ids
    }

    @Test
    fun luminanceOverflowEvictsLeastRecentlyUsedAndNotifiesBeforeDelete() {
        val total = GlesLegacyBumpCache.MAX_LUMINANCE_ENTRIES + 3
        val (pool, texIds) = populatePool(total)
        var nextGlId = 1000
        val events = ArrayList<String>()
        val deletedIds = HashSet<Int>()

        val cache = GlesLegacyBumpCache(
            sharedPool = pool,
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    val _ = deletedIds.add(id)
                    events += "delete:$id"
                }
            },
        )
        cache.onBeforeDestroyTexture = { oldGlId ->
            assertFalse("Callback must fire before GL texture $oldGlId is deleted", oldGlId in deletedIds)
            events += "before:$oldGlId"
        }

        val entries = ArrayList<GlesLegacyBumpCache.Entry>()
        // Fill exactly up to MAX_LUMINANCE_ENTRIES (32): no evictions yet.
        for (i in 0 until GlesLegacyBumpCache.MAX_LUMINANCE_ENTRIES) {
            val entry = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[i])
            assertNotNull(entry)
            entries += entry!!
        }
        assertTrue("No evictions should occur at or below capacity", events.isEmpty())

        // Touch entry 0 so entry 1 becomes the eldest LRU entry.
        val touched = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[0])
        assertEquals(entries[0], touched)

        // Insert 3 more entries -> evicts entries 1, 2, 3 in order, each notified strictly before delete.
        for (i in GlesLegacyBumpCache.MAX_LUMINANCE_ENTRIES until total) {
            val entry = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[i])
            assertNotNull(entry)
            entries += entry!!
        }

        assertEquals(
            listOf(
                "before:${entries[1].glId}",
                "delete:${entries[1].glId}",
                "before:${entries[2].glId}",
                "delete:${entries[2].glId}",
                "before:${entries[3].glId}",
                "delete:${entries[3].glId}",
            ),
            events,
        )
        assertFalse("Touched entry 0 must remain live", entries[0].glId in deletedIds)
    }

    @Test
    fun clearLuminanceCacheNotifiesBeforeDeleteAndPreservesProceduralPresets() {
        val (pool, texIds) = populatePool(3)
        var nextGlId = 2000
        val events = ArrayList<String>()
        val deletedIds = HashSet<Int>()

        val cache = GlesLegacyBumpCache(
            sharedPool = pool,
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    val _ = deletedIds.add(id)
                    events += "delete:$id"
                }
            },
        )
        cache.onBeforeDestroyTexture = { oldGlId ->
            assertFalse("Callback must fire before GL texture $oldGlId is deleted", oldGlId in deletedIds)
            events += "before:$oldGlId"
        }

        val proceduralEntry = cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null)
        assertNotNull(proceduralEntry)
        val lum1 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[0])!!
        val lum2 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, texIds[1])!!

        assertTrue("Clearing populated luminance cache should return true", cache.clearLuminanceCache())

        val beforeIndices = listOf(lum1.glId, lum2.glId).map { events.indexOf("before:$it") }
        val deleteIndices = listOf(lum1.glId, lum2.glId).map { events.indexOf("delete:$it") }
        assertTrue("All luminance callbacks must be recorded", beforeIndices.all { it >= 0 })
        assertTrue("All luminance deletions must be recorded", deleteIndices.all { it >= 0 })
        assertTrue(
            "All pre-delete callbacks must execute before glDeleteTextures",
            beforeIndices.max() < deleteIndices.min(),
        )
        assertFalse("Procedural preset must survive clearLuminanceCache()", proceduralEntry!!.glId in deletedIds)
        assertEquals(proceduralEntry, cache.getOrCreate(LegacySurfaceMaterial.BUMP_WOODGRAIN, null))

        // Second clear on an empty luminance cache is a no-op.
        val countAfterFirstClear = events.size
        assertFalse("Clearing empty luminance cache should return false", cache.clearLuminanceCache())
        assertEquals(countAfterFirstClear, events.size)
    }

    @Test
    fun midBuildEvictionScrubsScratchDrawItemsWithoutInvalidatingRetainedCache() {
        val total = GlesLegacyBumpCache.MAX_LUMINANCE_ENTRIES + 2
        val (pool, texIds) = populatePool(total)
        var nextGlId = 3000
        val deletedIds = HashSet<Int>()

        val bumpCache = GlesLegacyBumpCache(
            sharedPool = pool,
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    val _ = deletedIds.add(id)
                }
            },
        )
        val retainedCache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratchDrawItems = ArrayList<GlesDrawItem<String>>()
        var isBuildingDrawItems = false

        bumpCache.onBeforeDestroyTexture = { oldGlId ->
            if (isBuildingDrawItems) {
                val _ =
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
            } else {
                retainedCache.onBeforeDestroyTexture(
                    oldGlId = oldGlId,
                    replacementGlId = null,
                    whiteTextureId = WHITE_TEX,
                )
            }
        }

        val explicitNormalGlId = 9001
        val buckets =
            retainedCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                isBuildingDrawItems = true
                try {
                    scratchDrawItems.clear()
                    scratchDrawItems +=
                        drawItem(
                            localId = 1000L,
                            mesh = "explicit_normal",
                            textureGlId = 500,
                            normalTexGlId = explicitNormalGlId,
                            normalTexFlipY = true,
                        )
                    for (i in 0 until total) {
                        val entry = bumpCache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[i])!!
                        scratchDrawItems +=
                            drawItem(
                                localId = (i + 1).toLong(),
                                mesh = "face_$i",
                                textureGlId = 600 + i,
                                normalTexGlId = entry.glId,
                                normalTexFlipY = entry.isTopDown,
                                isTransparent = i == 0,
                            )
                    }
                    scratchDrawItems
                } finally {
                    isBuildingDrawItems = false
                }
            }

        assertEquals(2, deletedIds.size)
        assertFalse(
            "Mid-build luminance bump eviction must not invalidate retained draw cache",
            retainedCache.isDirty,
        )

        // Evicted faces 0 and 1 must have cleared normal-map bindings while keeping their diffuse textures.
        val face0 = buckets.transparent.single()
        assertEquals(1L, face0.localId)
        assertEquals(600, face0.textureGlId)
        assertEquals(0, face0.normalTexGlId)
        assertFalse(face0.hasNormalMap)
        assertFalse(face0.normalTexFlipY)

        val face1 = buckets.opaque.first { it.localId == 2L }
        assertEquals(601, face1.textureGlId)
        assertEquals(0, face1.normalTexGlId)
        assertFalse(face1.hasNormalMap)
        assertFalse(face1.normalTexFlipY)

        // Surviving faces (2..33) and explicit normal face keep their bindings intact.
        val explicitFace = buckets.opaque.first { it.localId == 1000L }
        assertEquals(explicitNormalGlId, explicitFace.normalTexGlId)
        assertTrue(explicitFace.hasNormalMap)
        assertTrue(explicitFace.normalTexFlipY)

        for (i in 2 until total) {
            val item = buckets.opaque.first { it.localId == (i + 1).toLong() }
            assertTrue("Surviving face $i should retain normal map", item.hasNormalMap)
            assertFalse("Surviving face $i must not reference a deleted handle", item.normalTexGlId in deletedIds)
        }
        for (deleted in deletedIds) {
            assertFalse("Deleted GL ID $deleted must not be tracked as referenced", retainedCache.isTextureReferenced(deleted))
        }

        // Next frame reuses cached buckets instead of thrashing rebuilds every frame.
        val reused =
            retainedCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Retained draw cache must reuse buckets after mid-build legacy bump eviction")
            }
        assertEquals(1L, retainedCache.rebuildCount)
        assertEquals(1L, retainedCache.reuseHits)
        assertEquals(0, reused.transparent.single().normalTexGlId)

        // Post-build clearLuminanceCache() scrubs retained buckets and marks the cache dirty for next frame.
        assertTrue(bumpCache.clearLuminanceCache())
        assertTrue("Post-build luminance flush must invalidate retained draw cache", retainedCache.isDirty)
        for (i in 2 until total) {
            val item = buckets.opaque.first { it.localId == (i + 1).toLong() }
            assertEquals("Flushed face $i normal handle must be cleared", 0, item.normalTexGlId)
            assertFalse("Flushed face $i hasNormalMap must be false", item.hasNormalMap)
            assertFalse("Flushed face $i normalTexFlipY must be false", item.normalTexFlipY)
            assertEquals("Flushed face $i diffuse handle must remain intact", 600 + i, item.textureGlId)
        }
        // Explicit normal map not owned by GlesLegacyBumpCache stays untouched.
        val explicitAfterFlush = buckets.opaque.first { it.localId == 1000L }
        assertEquals(explicitNormalGlId, explicitAfterFlush.normalTexGlId)
        assertTrue(explicitAfterFlush.hasNormalMap)
    }

    @Test
    fun clearingCallbackBeforeContextLossAndDestroySkipsStaleNotifications() {
        val (pool, texIds) = populatePool(2)
        var nextGlId = 4000
        var callbackCount = 0
        val deletedIds = ArrayList<Int>()

        val cache = GlesLegacyBumpCache(
            sharedPool = pool,
            uploadNormalTexture = { data ->
                GlesLegacyBumpCache.Entry(glId = nextGlId++, isTopDown = data.isTopDown)
            },
            deleteGlTextures = { ids ->
                for (id in ids) {
                    deletedIds += id
                }
            },
        )
        cache.onBeforeDestroyTexture = { callbackCount++ }

        val proc = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)!!
        val lum = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BRIGHTNESS, texIds[0])!!

        // Context loss: detach callback first, reset without GL delete calls.
        cache.onBeforeDestroyTexture = null
        cache.resetAfterContextLoss()
        assertEquals(0, callbackCount)
        assertTrue("resetAfterContextLoss must not call glDeleteTextures", deletedIds.isEmpty())

        // Re-populate and tear down via destroy() with callback detached.
        cache.onBeforeDestroyTexture = { callbackCount++ }
        val proc2 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_BARK, null)!!
        val lum2 = cache.getOrCreate(LegacySurfaceMaterial.BUMP_DARKNESS, texIds[1])!!
        assertTrue(proc2.glId != proc.glId && lum2.glId != lum.glId)

        cache.onBeforeDestroyTexture = null
        cache.destroy()
        assertEquals(0, callbackCount)
        assertEquals(setOf(proc2.glId, lum2.glId), deletedIds.toSet())
    }

    companion object {
        private const val WHITE_TEX = 1
    }
}
