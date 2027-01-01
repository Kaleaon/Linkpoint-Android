package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesPendingTextureIndex
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.rebindOrClearDrawItemsTexture
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.gles.spliceObjectItemsInScratch
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-Kotlin JVM unit tests for [RetainedGlesDrawCache] texture destruction lifecycle:
 * - preview-mip promotion (`replacementGlId != null`),
 * - media texture replacement (`replacementGlId != null`),
 * - LRU VRAM eviction (`replacementGlId == null`),
 * - media texture pruning (`replacementGlId == null`),
 * - PBR map slot clearing (`normalTexGlId`, `mrTexGlId`, `emissiveTexGlId` + flags),
 * - unreferenced-handle fast path (HUD, particles, off-screen preloads),
 * - mid-build eviction/promotion safety against `scratchDrawItems`.
 */
class RetainedGlesDrawCacheLifecycleTest {
    private val identity = FloatArray(16)

    private fun drawItem(
        localId: Long,
        mesh: String,
        textureGlId: Int,
        isTransparent: Boolean = false,
        isPbr: Boolean = false,
        normalTexGlId: Int = 0,
        mrTexGlId: Int = 0,
        emissiveTexGlId: Int = 0,
        specularTexGlId: Int = 0,
        clearcoatTexGlId: Int = 0,
        clearcoatNormalTexGlId: Int = 0,
        sheenTexGlId: Int = 0,
        anisotropyTexGlId: Int = 0,
        hasNormalMap: Boolean = normalTexGlId != 0,
        hasMrMap: Boolean = mrTexGlId != 0,
        hasEmissiveMap: Boolean = emissiveTexGlId != 0,
        hasSpecularMap: Boolean = specularTexGlId != 0,
        hasClearcoatMap: Boolean = clearcoatTexGlId != 0,
        hasClearcoatNormalMap: Boolean = clearcoatNormalTexGlId != 0,
        hasSheenMap: Boolean = sheenTexGlId != 0,
        hasAnisotropyMap: Boolean = anisotropyTexGlId != 0,
        textureFlipY: Boolean = false,
        normalTexFlipY: Boolean = false,
        mrTexFlipY: Boolean = false,
        emissiveTexFlipY: Boolean = false,
        specularTexFlipY: Boolean = false,
        clearcoatTexFlipY: Boolean = false,
        clearcoatNormalTexFlipY: Boolean = false,
        sheenTexFlipY: Boolean = false,
        anisotropyTexFlipY: Boolean = false,
        textureIsSrgb: Boolean = false,
        emissiveTexIsSrgb: Boolean = false,
        specularTexIsSrgb: Boolean = false,
        sheenTexIsSrgb: Boolean = false,
        clearcoatChannelMask: Float = if (hasClearcoatMap) ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS else ClearcoatChannelMask.NONE,
        sheenChannelMask: Float = if (hasSheenMap) SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS else SheenChannelMask.NONE,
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
        isPbr = isPbr,
        normalTexGlId = normalTexGlId,
        mrTexGlId = mrTexGlId,
        emissiveTexGlId = emissiveTexGlId,
        specularTexGlId = specularTexGlId,
        clearcoatTexGlId = clearcoatTexGlId,
        clearcoatNormalTexGlId = clearcoatNormalTexGlId,
        sheenTexGlId = sheenTexGlId,
        anisotropyTexGlId = anisotropyTexGlId,
        hasNormalMap = hasNormalMap,
        hasMrMap = hasMrMap,
        hasEmissiveMap = hasEmissiveMap,
        hasSpecularMap = hasSpecularMap,
        hasClearcoatMap = hasClearcoatMap,
        hasClearcoatNormalMap = hasClearcoatNormalMap,
        hasSheenMap = hasSheenMap,
        hasAnisotropyMap = hasAnisotropyMap,
        textureFlipY = textureFlipY,
        normalTexFlipY = normalTexFlipY,
        mrTexFlipY = mrTexFlipY,
        emissiveTexFlipY = emissiveTexFlipY,
        specularTexFlipY = specularTexFlipY,
        clearcoatTexFlipY = clearcoatTexFlipY,
        clearcoatNormalTexFlipY = clearcoatNormalTexFlipY,
        sheenTexFlipY = sheenTexFlipY,
        anisotropyTexFlipY = anisotropyTexFlipY,
        textureIsSrgb = textureIsSrgb,
        emissiveTexIsSrgb = emissiveTexIsSrgb,
        specularTexIsSrgb = specularTexIsSrgb,
        sheenTexIsSrgb = sheenTexIsSrgb,
        clearcoatChannelMask = clearcoatChannelMask,
        sheenChannelMask = sheenChannelMask,
    )

    private fun glesFile(name: String): String {
        if (name == "GlesWorldRenderer.kt") {
            return app.linkpoint.core.KotlinPackageSourceLookup.readPackageSource("world", "app.linkpoint.viewer.world.gles")
        }
        val relPath = "src/main/kotlin/app/linkpoint/viewer/world/gles/$name"
        val candidates = listOf(File(relPath), File("app", relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun previewMipPromotionRebindsAllMatchingSlotsInPlaceWithoutInvalidatingCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val initialItems =
            listOf(
                drawItem(
                    localId = 1L,
                    mesh = "opaque_diffuse",
                    textureGlId = 10,
                    isPbr = true,
                    normalTexGlId = 20,
                    mrTexGlId = 30,
                    emissiveTexGlId = 40,
                ),
                drawItem(
                    localId = 2L,
                    mesh = "alpha_shared_diffuse_and_emissive",
                    textureGlId = 10,
                    isTransparent = true,
                    isPbr = true,
                    emissiveTexGlId = 10,
                ),
                drawItem(
                    localId = 3L,
                    mesh = "opaque_unrelated",
                    textureGlId = 99,
                ),
            )

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) { initialItems }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(0L, cache.reuseHits)
        assertFalse(cache.isDirty)
        assertTrue(cache.isTextureReferenced(10))
        assertTrue(cache.isTextureReferenced(20))
        assertTrue(cache.isTextureReferenced(30))
        assertTrue(cache.isTextureReferenced(40))

        // Promote preview mip 10 -> 110, normal 20 -> 120, mr 30 -> 130, emissive 40 -> 140.
        cache.onBeforeDestroyTexture(oldGlId = 10, replacementGlId = 110, whiteTextureId = WHITE_TEX)
        cache.onBeforeDestroyTexture(oldGlId = 20, replacementGlId = 120, whiteTextureId = WHITE_TEX)
        cache.onBeforeDestroyTexture(oldGlId = 30, replacementGlId = 130, whiteTextureId = WHITE_TEX)
        cache.onBeforeDestroyTexture(oldGlId = 40, replacementGlId = 140, whiteTextureId = WHITE_TEX)

        assertFalse("Promotion must not invalidate draw cache", cache.isDirty)
        assertFalse(cache.isTextureReferenced(10))
        assertTrue(cache.isTextureReferenced(110))
        assertTrue(cache.isTextureReferenced(120))
        assertTrue(cache.isTextureReferenced(130))
        assertTrue(cache.isTextureReferenced(140))

        // Already-obtained buckets reference reflects in-place updates immediately.
        val opaque1 = buckets.opaque.first { it.localId == 1L }
        assertEquals(110, opaque1.textureGlId)
        assertEquals(120, opaque1.normalTexGlId)
        assertEquals(130, opaque1.mrTexGlId)
        assertEquals(140, opaque1.emissiveTexGlId)
        assertTrue(opaque1.hasNormalMap)
        assertTrue(opaque1.hasMrMap)
        assertTrue(opaque1.hasEmissiveMap)

        val alpha2 = buckets.transparent.single()
        assertEquals(110, alpha2.textureGlId)
        assertEquals(110, alpha2.emissiveTexGlId)
        assertTrue(alpha2.hasEmissiveMap)

        val unrelated = buckets.opaque.first { it.localId == 3L }
        assertEquals(99, unrelated.textureGlId)

        // Next frame hits cache without rebuilding.
        val nextBuckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Cache must not rebuild after preview-mip promotion")
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertEquals(110, nextBuckets.opaque.first { it.localId == 1L }.textureGlId)

        // Subsequent promotion of the newly tracked handle (110 -> 210) also works.
        cache.onBeforeDestroyTexture(oldGlId = 110, replacementGlId = 210, whiteTextureId = WHITE_TEX)
        assertEquals(210, nextBuckets.opaque.first { it.localId == 1L }.textureGlId)
        assertEquals(210, nextBuckets.transparent.single().textureGlId)
        assertFalse(cache.isDirty)
    }

    @Test
    fun mediaTextureReplacementRebindsInPlaceAndPruningClearsAndInvalidates() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val initialBuckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(localId = 7L, mesh = "media_screen", textureGlId = 500))
            }

        // Media texture resize / replacement (500 -> 501) rebinds in place without rebuild.
        cache.onBeforeDestroyTexture(oldGlId = 500, replacementGlId = 501, whiteTextureId = WHITE_TEX)
        assertFalse(cache.isDirty)
        assertEquals(501, initialBuckets.opaque.single().textureGlId)
        val reused =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Media replacement must not force draw-cache rebuild")
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertEquals(501, reused.opaque.single().textureGlId)

        // Media pruning (501 -> null) falls back to whiteTextureId and marks cache dirty.
        cache.onBeforeDestroyTexture(oldGlId = 501, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertEquals(WHITE_TEX, reused.opaque.single().textureGlId)
        assertTrue("Media pruning must mark cache dirty", cache.isDirty)
        assertFalse(cache.isTextureReferenced(501))

        val rebuilt =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(localId = 7L, mesh = "media_screen", textureGlId = WHITE_TEX))
            }
        assertEquals(2L, cache.rebuildCount)
        assertEquals(WHITE_TEX, rebuilt.opaque.single().textureGlId)
    }

    @Test
    fun lruEvictionFallsBackDiffuseToWhiteAndClearsPbrMapFlagsAndInvalidates() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 10L,
                        mesh = "pbr_surface",
                        textureGlId = 101,
                        isPbr = true,
                        normalTexGlId = 102,
                        mrTexGlId = 103,
                        emissiveTexGlId = 104,
                    ),
                )
            }

        // Evict normal map only: normalTexGlId -> 0, hasNormalMap -> false; other slots intact.
        cache.onBeforeDestroyTexture(oldGlId = 102, replacementGlId = null, whiteTextureId = WHITE_TEX)
        var item = buckets.opaque.single()
        assertEquals(101, item.textureGlId)
        assertEquals(0, item.normalTexGlId)
        assertFalse(item.hasNormalMap)
        assertEquals(103, item.mrTexGlId)
        assertTrue(item.hasMrMap)
        assertEquals(104, item.emissiveTexGlId)
        assertTrue(item.hasEmissiveMap)
        assertTrue(cache.isDirty)

        // Evict metallic-roughness map: mrTexGlId -> 0, hasMrMap -> false.
        cache.onBeforeDestroyTexture(oldGlId = 103, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(0, item.mrTexGlId)
        assertFalse(item.hasMrMap)
        assertEquals(104, item.emissiveTexGlId)
        assertTrue(item.hasEmissiveMap)

        // Evict emissive map: emissiveTexGlId -> 0, hasEmissiveMap -> false.
        cache.onBeforeDestroyTexture(oldGlId = 104, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(0, item.emissiveTexGlId)
        assertFalse(item.hasEmissiveMap)

        // Evict diffuse texture: textureGlId -> whiteTextureId.
        cache.onBeforeDestroyTexture(oldGlId = 101, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(WHITE_TEX, item.textureGlId)
        assertEquals(0, item.normalTexGlId)
        assertEquals(0, item.mrTexGlId)
        assertEquals(0, item.emissiveTexGlId)
        assertFalse(item.hasNormalMap)
        assertFalse(item.hasMrMap)
        assertFalse(item.hasEmissiveMap)

        // Next frame rebuilds to re-queue evicted textures.
        var rebuildCalled = false
        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                rebuildCalled = true
                listOf(drawItem(localId = 10L, mesh = "pbr_surface", textureGlId = 201))
            }
        assertTrue(rebuildCalled)
        assertEquals(2L, cache.rebuildCount)
    }

    @Test
    fun unreferencedTextureDeletionIsFastPathNoOpAndPreservesCacheHitRate() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(localId = 1L, mesh = "wall", textureGlId = 55))
            }
        val originalItem = buckets.opaque.single()

        // Evict unrelated HUD, particle, and off-screen preload handles (plus 0).
        cache.onBeforeDestroyTexture(oldGlId = 0, replacementGlId = null, whiteTextureId = WHITE_TEX)
        cache.onBeforeDestroyTexture(oldGlId = 777, replacementGlId = null, whiteTextureId = WHITE_TEX)
        cache.onBeforeDestroyTexture(oldGlId = 888, replacementGlId = 889, whiteTextureId = WHITE_TEX)

        assertFalse("Unreferenced texture deletion must keep dirty=false", cache.isDirty)
        assertEquals(originalItem, buckets.opaque.single())

        val reused =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Unreferenced texture deletions must not trigger draw-cache rebuild")
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertEquals(55, reused.opaque.single().textureGlId)
    }

    @Test
    fun midBuildEvictionCleansScratchDrawItemsAndKeepsCacheDirtyForNextFrame() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratch = ArrayList<GlesDrawItem<String>>()
        var isBuilding = false

        fun simulateDestroy(
            oldGlId: Int,
            replacementGlId: Int?,
        ) {
            cache.onBeforeDestroyTexture(oldGlId, replacementGlId, WHITE_TEX)
            if (isBuilding &&
                rebindOrClearDrawItemsTexture(scratch, oldGlId, replacementGlId, WHITE_TEX) &&
                replacementGlId?.takeIf { it != 0 } == null
            ) {
                cache.invalidate()
            }
        }

        // Frame 1: while building scratchDrawItems, face 1 gets texture 300 (diffuse) and 301 (normal).
        // Later during the same build, texture 300 is evicted and texture 301 is promoted to 311.
        val frame1Buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                isBuilding = true
                try {
                    scratch.clear()
                    scratch +=
                        drawItem(
                            localId = 1L,
                            mesh = "face_1",
                            textureGlId = 300,
                            isPbr = true,
                            normalTexGlId = 301,
                        )
                    // Mid-build promotion of 301 -> 311 and eviction of 300 -> null.
                    simulateDestroy(oldGlId = 301, replacementGlId = 311)
                    simulateDestroy(oldGlId = 300, replacementGlId = null)
                    scratch += drawItem(localId = 2L, mesh = "face_2", textureGlId = 302)
                    scratch
                } finally {
                    isBuilding = false
                }
            }

        val face1 = frame1Buckets.opaque.first { it.localId == 1L }
        assertEquals("Current frame must never retain evicted handle 300", WHITE_TEX, face1.textureGlId)
        assertEquals("Mid-build promotion must rebind normal handle", 311, face1.normalTexGlId)
        assertTrue(face1.hasNormalMap)
        assertFalse(cache.isTextureReferenced(300))
        assertTrue(cache.isTextureReferenced(311))
        assertTrue("Mid-build eviction must leave cache dirty for next frame", cache.isDirty)

        // Frame 2: cache must rebuild because of the mid-build eviction in Frame 1.
        var frame2Rebuilt = false
        val frame2Buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                frame2Rebuilt = true
                listOf(
                    drawItem(localId = 1L, mesh = "face_1", textureGlId = 400, isPbr = true, normalTexGlId = 311),
                    drawItem(localId = 2L, mesh = "face_2", textureGlId = 302),
                )
            }
        assertTrue(frame2Rebuilt)
        assertEquals(2L, cache.rebuildCount)
        assertFalse(cache.isDirty)
        assertEquals(400, frame2Buckets.opaque.first { it.localId == 1L }.textureGlId)
    }

    @Test
    fun midBuildPromotionOnlyDoesNotMarkCacheDirty() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratch = ArrayList<GlesDrawItem<String>>()
        var isBuilding = false

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                isBuilding = true
                try {
                    scratch.clear()
                    scratch += drawItem(localId = 1L, mesh = "face_1", textureGlId = 600)
                    cache.onBeforeDestroyTexture(600, 601, WHITE_TEX)
                    if (isBuilding && rebindOrClearDrawItemsTexture(scratch, 600, 601, WHITE_TEX)) {
                        // Promotion only: do not invalidate.
                    }
                    scratch
                } finally {
                    isBuilding = false
                }
            }

        assertEquals(601, buckets.opaque.single().textureGlId)
        assertFalse("Mid-build promotion alone must keep dirty=false", cache.isDirty)
        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Cache must reuse after mid-build promotion")
            }
        assertEquals(1L, cache.reuseHits)
    }

    @Test
    fun previewMipPromotionToCompressedUpdatesFlipFlagsInPlaceAcrossDiffuseAndPbrSlots() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "opaque_pbr",
                        textureGlId = 10,
                        isPbr = true,
                        normalTexGlId = 20,
                        mrTexGlId = 30,
                        emissiveTexGlId = 40,
                        textureFlipY = false,
                        normalTexFlipY = false,
                        mrTexFlipY = false,
                        emissiveTexFlipY = false,
                    ),
                    drawItem(
                        localId = 2L,
                        mesh = "alpha_shared_slots",
                        textureGlId = 10,
                        isTransparent = true,
                        isPbr = true,
                        normalTexGlId = 99,
                        emissiveTexGlId = 10,
                        textureFlipY = false,
                        normalTexFlipY = false,
                        emissiveTexFlipY = false,
                    ),
                )
            }

        // Promote uncompressed preview mips (false) to compressed ASTC/ETC2 handles (true).
        cache.onBeforeDestroyTexture(oldGlId = 10, replacementGlId = 110, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 20, replacementGlId = 120, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 30, replacementGlId = 130, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 40, replacementGlId = 140, whiteTextureId = WHITE_TEX, replacementFlipY = true)

        assertFalse("Promotion must keep cache non-dirty", cache.isDirty)
        val opaque1 = buckets.opaque.single()
        assertEquals(110, opaque1.textureGlId)
        assertEquals(120, opaque1.normalTexGlId)
        assertEquals(130, opaque1.mrTexGlId)
        assertEquals(140, opaque1.emissiveTexGlId)
        assertTrue(opaque1.textureFlipY)
        assertTrue(opaque1.normalTexFlipY)
        assertTrue(opaque1.mrTexFlipY)
        assertTrue(opaque1.emissiveTexFlipY)

        val alpha2 = buckets.transparent.single()
        assertEquals(110, alpha2.textureGlId)
        assertEquals(110, alpha2.emissiveTexGlId)
        assertTrue(alpha2.textureFlipY)
        assertTrue(alpha2.emissiveTexFlipY)
        // Unmatched normal slot on alpha2 must keep its original handle and flip flag.
        assertEquals(99, alpha2.normalTexGlId)
        assertFalse(alpha2.normalTexFlipY)

        // Next frame reuses cached buckets with updated flip flags intact.
        val reused =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Cache must reuse after flip-flag-updating promotion")
            }
        assertEquals(1L, cache.reuseHits)
        assertTrue(reused.opaque.single().textureFlipY)
        assertTrue(reused.opaque.single().normalTexFlipY)
        assertTrue(reused.opaque.single().mrTexFlipY)
        assertTrue(reused.opaque.single().emissiveTexFlipY)
    }

    @Test
    fun reverseReplacementFromCompressedToUncompressedClearsMatchedFlipFlagsOnly() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "pbr_compressed",
                        textureGlId = 210,
                        isPbr = true,
                        normalTexGlId = 220,
                        mrTexGlId = 230,
                        emissiveTexGlId = 240,
                        textureFlipY = true,
                        normalTexFlipY = true,
                        mrTexFlipY = true,
                        emissiveTexFlipY = true,
                    ),
                )
            }

        // Replace compressed diffuse (210) and metallic-roughness (230) with uncompressed handles (false).
        cache.onBeforeDestroyTexture(oldGlId = 210, replacementGlId = 310, whiteTextureId = WHITE_TEX, replacementFlipY = false)
        cache.onBeforeDestroyTexture(oldGlId = 230, replacementGlId = 330, whiteTextureId = WHITE_TEX, replacementFlipY = false)

        assertFalse(cache.isDirty)
        val item = buckets.opaque.single()
        assertEquals(310, item.textureGlId)
        assertFalse(item.textureFlipY)
        assertEquals(330, item.mrTexGlId)
        assertFalse(item.mrTexFlipY)
        // Unmatched compressed normal and emissive slots must preserve flipY = true.
        assertEquals(220, item.normalTexGlId)
        assertTrue(item.normalTexFlipY)
        assertEquals(240, item.emissiveTexGlId)
        assertTrue(item.emissiveTexFlipY)
    }

    @Test
    fun evictionAndZeroReplacementResetMatchedFlipFlagsToFalseWhilePreservingUnmatchedSlots() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "pbr_evict",
                        textureGlId = 410,
                        isPbr = true,
                        normalTexGlId = 420,
                        mrTexGlId = 430,
                        emissiveTexGlId = 440,
                        textureFlipY = true,
                        normalTexFlipY = true,
                        mrTexFlipY = true,
                        emissiveTexFlipY = true,
                    ),
                )
            }

        // Evict normal (null) and mr (0) — even if replacementFlipY=true is passed, clear must force false.
        cache.onBeforeDestroyTexture(oldGlId = 420, replacementGlId = null, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 430, replacementGlId = 0, whiteTextureId = WHITE_TEX, replacementFlipY = true)

        var item = buckets.opaque.single()
        assertEquals(0, item.normalTexGlId)
        assertFalse(item.hasNormalMap)
        assertFalse(item.normalTexFlipY)
        assertEquals(0, item.mrTexGlId)
        assertFalse(item.hasMrMap)
        assertFalse(item.mrTexFlipY)
        // Unmatched diffuse and emissive slots stay intact.
        assertEquals(410, item.textureGlId)
        assertTrue(item.textureFlipY)
        assertEquals(440, item.emissiveTexGlId)
        assertTrue(item.hasEmissiveMap)
        assertTrue(item.emissiveTexFlipY)
        assertTrue(cache.isDirty)

        // Evict diffuse (fallback to uncompressed whiteTextureId) and emissive.
        cache.onBeforeDestroyTexture(oldGlId = 410, replacementGlId = null, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 440, replacementGlId = null, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        item = buckets.opaque.single()
        assertEquals(WHITE_TEX, item.textureGlId)
        assertFalse("Fallback whiteTextureId must have textureFlipY=false", item.textureFlipY)
        assertEquals(0, item.emissiveTexGlId)
        assertFalse(item.hasEmissiveMap)
        assertFalse(item.emissiveTexFlipY)
    }

    @Test
    fun midBuildScratchDrawItemsSynchronizesFlipFlagsAcrossDiffuseAndPbrSlots() {
        val scratch =
            mutableListOf(
                drawItem(
                    localId = 1L,
                    mesh = "mid_build_pbr",
                    textureGlId = 500,
                    isPbr = true,
                    normalTexGlId = 501,
                    mrTexGlId = 502,
                    emissiveTexGlId = 503,
                    textureFlipY = false,
                    normalTexFlipY = true,
                    mrTexFlipY = true,
                    emissiveTexFlipY = false,
                ),
            )

        // Promote diffuse 500 (false -> true), reverse-replace normal 501 (true -> false),
        // evict mr 502 (true -> false), promote emissive 503 (false -> true).
        assertTrue(rebindOrClearDrawItemsTexture(scratch, oldGlId = 500, replacementGlId = 600, whiteTextureId = WHITE_TEX, replacementFlipY = true))
        assertTrue(rebindOrClearDrawItemsTexture(scratch, oldGlId = 501, replacementGlId = 601, whiteTextureId = WHITE_TEX, replacementFlipY = false))
        assertTrue(rebindOrClearDrawItemsTexture(scratch, oldGlId = 502, replacementGlId = null, whiteTextureId = WHITE_TEX, replacementFlipY = true))
        assertTrue(rebindOrClearDrawItemsTexture(scratch, oldGlId = 503, replacementGlId = 603, whiteTextureId = WHITE_TEX, replacementFlipY = true))

        val item = scratch.single()
        assertEquals(600, item.textureGlId)
        assertTrue(item.textureFlipY)
        assertEquals(601, item.normalTexGlId)
        assertTrue(item.hasNormalMap)
        assertFalse(item.normalTexFlipY)
        assertEquals(0, item.mrTexGlId)
        assertFalse(item.hasMrMap)
        assertFalse(item.mrTexFlipY)
        assertEquals(603, item.emissiveTexGlId)
        assertTrue(item.hasEmissiveMap)
        assertTrue(item.emissiveTexFlipY)
    }

    @Test
    fun glesWorldRendererWiresPreDestroyHookToEnvRetainedDrawCacheAndScratchItems() {
        val rendererSrc = glesFile("GlesWorldRenderer.kt")
        assertTrue(
            "GlesWorldRenderer resolves replacementFlipY via texCache.isTopDownGlId",
            rendererSrc.contains("texCache.isTopDownGlId("),
        )
        assertTrue(
            "GlesWorldRenderer forwards pre-destroy hook to env.onBeforeDestroyTexture",
            rendererSrc.contains("env.onBeforeDestroyTexture(oldGlId, replacementGlId)"),
        )
        assertTrue(
            "GlesWorldRenderer forwards replacementFlipY and replacementIsSrgb to retainedDrawCache.onBeforeDestroyTexture",
            rendererSrc.contains(
                "retainedDrawCache.onBeforeDestroyTexture(\n" +
                    "            oldGlId = oldGlId,\n" +
                    "            replacementGlId = replacementGlId,\n" +
                    "            whiteTextureId = texCache.whiteTextureId,\n" +
                    "            replacementFlipY = replacementFlipY,\n" +
                    "            replacementIsSrgb = replacementIsSrgb,\n" +
                    "        )",
            ),
        )
        assertTrue(
            "GlesWorldRenderer cleans scratchDrawItems and propagates replacementFlipY on mid-build texture destruction",
            rendererSrc.contains("items = scratchDrawItems") && rendererSrc.contains("replacementFlipY = replacementFlipY"),
        )
        assertTrue(
            "GlesWorldRenderer tracks active object rebuilds and scrubs scratchObjectDrawItems on texture destruction",
            "isRebuildingObjectDrawItems = true" in rendererSrc &&
                "isRebuildingObjectDrawItems = false" in rendererSrc &&
                "items = scratchObjectDrawItems" in rendererSrc &&
                "legacyBumpCache.onBeforeDestroyTexture =" in rendererSrc &&
                "splitSpecularGpuCache.onBeforeDestroyTexture =" in rendererSrc,
        )
    }

    @Test
    fun midObjectRebuildScrubsScratchObjectDrawItemsOnReplacementWithoutInvalidatingCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratchDrawItems = ArrayList<GlesDrawItem<String>>()
        val scratchObjectDrawItems = ArrayList<GlesDrawItem<String>>()
        val isBuildingDrawItems = false
        var isRebuildingObjectDrawItems = false

        fun simulateTexCacheDestroy(
            oldGlId: Int,
            replacementGlId: Int?,
            replacementFlipY: Boolean = false,
            replacementIsSrgb: Boolean = false,
        ) {
            cache.onBeforeDestroyTexture(
                oldGlId = oldGlId,
                replacementGlId = replacementGlId,
                whiteTextureId = WHITE_TEX,
                replacementFlipY = replacementFlipY,
                replacementIsSrgb = replacementIsSrgb,
            )
            val scrubbedDrawItems =
                isBuildingDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = WHITE_TEX,
                        replacementFlipY = replacementFlipY,
                        replacementIsSrgb = replacementIsSrgb,
                    )
            val scrubbedObjectItems =
                isRebuildingObjectDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchObjectDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = WHITE_TEX,
                        replacementFlipY = replacementFlipY,
                        replacementIsSrgb = replacementIsSrgb,
                    )
            if ((scrubbedDrawItems || scrubbedObjectItems) && replacementGlId?.takeIf { it != 0 } == null) {
                cache.invalidate()
            }
        }

        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(localId = 1L, mesh = "obj1_old", textureGlId = 500, isPbr = true, normalTexGlId = 501),
                    drawItem(localId = 2L, mesh = "obj2_static", textureGlId = 500),
                )
            }
        assertFalse(cache.isDirty)

        // Incremental rebuildAffectedObjects outside getOrRebuild: face 1 gets preview mip 500
        // and normal 501; before face 2 completes, both are promoted with non-zero replacements.
        isRebuildingObjectDrawItems = true
        try {
            scratchObjectDrawItems.clear()
            scratchObjectDrawItems +=
                drawItem(
                    localId = 1L,
                    mesh = "obj1_face1",
                    textureGlId = 500,
                    isPbr = true,
                    normalTexGlId = 501,
                    textureFlipY = false,
                    normalTexFlipY = true,
                    textureIsSrgb = false,
                )
            simulateTexCacheDestroy(
                oldGlId = 500,
                replacementGlId = 600,
                replacementFlipY = true,
                replacementIsSrgb = true,
            )
            simulateTexCacheDestroy(
                oldGlId = 501,
                replacementGlId = 601,
                replacementFlipY = false,
                replacementIsSrgb = false,
            )
            scratchObjectDrawItems += drawItem(localId = 1L, mesh = "obj1_face2", textureGlId = 602)
            assertFalse("Non-zero replacements must not invalidate retainedDrawCache", cache.isDirty)
            assertTrue(cache.replaceObjectItems(1L, scratchObjectDrawItems))
        } finally {
            isRebuildingObjectDrawItems = false
            scratchObjectDrawItems.clear()
        }

        assertFalse("Cache must remain clean after in-place replacement", cache.isDirty)
        val buckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) { error("must reuse cache") }
        val face1 = buckets.opaque.first { it.mesh == "obj1_face1" }
        assertEquals(600, face1.textureGlId)
        assertTrue(face1.textureFlipY)
        assertTrue(face1.textureIsSrgb)
        assertEquals(601, face1.normalTexGlId)
        assertTrue(face1.hasNormalMap)
        assertFalse(face1.normalTexFlipY)
        assertEquals(600, buckets.opaque.first { it.localId == 2L }.textureGlId)
        assertFalse(cache.isTextureReferenced(500))
        assertFalse(cache.isTextureReferenced(501))
        assertTrue(cache.isTextureReferenced(600))
        assertTrue(cache.isTextureReferenced(601))
    }

    @Test
    fun midObjectRebuildEvictionScrubsScratchObjectDrawItemsAndInvalidatesCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratchDrawItems = ArrayList<GlesDrawItem<String>>()
        val scratchObjectDrawItems = ArrayList<GlesDrawItem<String>>()
        var isBuildingDrawItems = false
        var isRebuildingObjectDrawItems = false

        fun simulateTexCacheDestroy(
            oldGlId: Int,
            replacementGlId: Int?,
        ) {
            cache.onBeforeDestroyTexture(oldGlId, replacementGlId, WHITE_TEX)
            val scrubbedDrawItems =
                isBuildingDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = WHITE_TEX,
                    )
            val scrubbedObjectItems =
                isRebuildingObjectDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchObjectDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        whiteTextureId = WHITE_TEX,
                    )
            if ((scrubbedDrawItems || scrubbedObjectItems) && replacementGlId?.takeIf { it != 0 } == null) {
                cache.invalidate()
            }
        }

        // Seed retainedDrawCache with an unrelated texture so cache.onBeforeDestroyTexture alone
        // would NOT invalidate when handle 700 is evicted mid-object-rebuild.
        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(localId = 1L, mesh = "obj1_initial", textureGlId = 100))
            }
        assertFalse(cache.isDirty)

        // Path A: incremental rebuildAffectedObjects outside getOrRebuild (abortWhenCacheDirty = true).
        var committedPathA = false
        isRebuildingObjectDrawItems = true
        try {
            scratchObjectDrawItems.clear()
            scratchObjectDrawItems += drawItem(localId = 1L, mesh = "obj1_face1", textureGlId = 700)
            // Later face triggers eviction of 700 (not in retainedDrawCache yet, only in scratchObjectDrawItems).
            simulateTexCacheDestroy(oldGlId = 700, replacementGlId = null)
            assertEquals("Evicted handle must be scrubbed from scratchObjectDrawItems", WHITE_TEX, scratchObjectDrawItems.single().textureGlId)
            assertTrue("Evicting an active scratchObjectDrawItems handle must invalidate retainedDrawCache", cache.isDirty)
            if (!cache.isDirty) {
                committedPathA = cache.replaceObjectItems(1L, scratchObjectDrawItems)
            }
        } finally {
            isRebuildingObjectDrawItems = false
            scratchObjectDrawItems.clear()
        }
        assertFalse("Incremental patch must abort when eviction dirties retainedDrawCache", committedPathA)
        assertTrue("scratchObjectDrawItems must be cleared in finally", scratchObjectDrawItems.isEmpty())

        // Path B: full rebuild with post-drain rebuildAffectedObjects (both scratch lists active).
        val frameBuckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                isBuildingDrawItems = true
                try {
                    scratchDrawItems.clear()
                    scratchDrawItems += drawItem(localId = 1L, mesh = "obj1_shared", textureGlId = 710)
                    scratchDrawItems += drawItem(localId = 2L, mesh = "obj2_old", textureGlId = WHITE_TEX)
                    isRebuildingObjectDrawItems = true
                    try {
                        scratchObjectDrawItems.clear()
                        scratchObjectDrawItems += drawItem(localId = 2L, mesh = "obj2_face1", textureGlId = 710)
                        // Evict 710 with replacementGlId = 0 while both scratch lists reference 710.
                        simulateTexCacheDestroy(oldGlId = 710, replacementGlId = 0)
                        assertEquals(
                            "Both scratchDrawItems and scratchObjectDrawItems must be scrubbed without short-circuiting",
                            WHITE_TEX,
                            scratchObjectDrawItems.single().textureGlId,
                        )
                        scratchObjectDrawItems += drawItem(localId = 2L, mesh = "obj2_face2", textureGlId = 711)
                        spliceObjectItemsInScratch(scratchDrawItems, 2L, scratchObjectDrawItems)
                    } finally {
                        isRebuildingObjectDrawItems = false
                        scratchObjectDrawItems.clear()
                    }
                    scratchDrawItems
                } finally {
                    isBuildingDrawItems = false
                }
            }

        assertFalse("Deleted handle 710 must never be committed to retainedDrawCache", cache.isTextureReferenced(710))
        assertEquals(WHITE_TEX, frameBuckets.opaque.first { it.mesh == "obj1_shared" }.textureGlId)
        assertEquals(WHITE_TEX, frameBuckets.opaque.first { it.mesh == "obj2_face1" }.textureGlId)
        assertEquals(711, frameBuckets.opaque.first { it.mesh == "obj2_face2" }.textureGlId)
        assertTrue("Mid-build eviction from scratch lists must leave cache dirty for next frame", cache.isDirty)
    }

    @Test
    fun midBuildBumpAndSpecularEvictionScrubsActiveScratchListsAndInvalidatesCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val scratchDrawItems = ArrayList<GlesDrawItem<String>>()
        val scratchObjectDrawItems = ArrayList<GlesDrawItem<String>>()
        var isBuildingDrawItems = false
        var isRebuildingObjectDrawItems = false

        val onAuxiliaryTextureBeforeDestroy: (Int) -> Unit = { oldGlId ->
            cache.onBeforeDestroyTexture(
                oldGlId = oldGlId,
                replacementGlId = null,
                whiteTextureId = WHITE_TEX,
            )
            val scrubbedDrawItems =
                isBuildingDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
            val scrubbedObjectItems =
                isRebuildingObjectDrawItems &&
                    rebindOrClearDrawItemsTexture(
                        items = scratchObjectDrawItems,
                        oldGlId = oldGlId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
            if (scrubbedDrawItems || scrubbedObjectItems) {
                cache.invalidate()
            }
        }

        // Frame 1: seed cache with bump handle 800 and specular handle 810.
        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "cached_face",
                        textureGlId = 100,
                        normalTexGlId = 800,
                        specularTexGlId = 810,
                    ),
                )
            }
        assertFalse(cache.isDirty)

        // Frame 2 (sceneVersion = 2L): during full build, bump handle 800 is evicted by
        // legacyBumpCache and specular handle 810 is evicted by splitSpecularGpuCache while both
        // scratchDrawItems and scratchObjectDrawItems are active.
        val frame2Buckets =
            cache.getOrRebuild(2L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                isBuildingDrawItems = true
                try {
                    scratchDrawItems.clear()
                    scratchDrawItems +=
                        drawItem(
                            localId = 1L,
                            mesh = "build_face_bump",
                            textureGlId = 100,
                            normalTexGlId = 800,
                            normalTexFlipY = true,
                        )
                    scratchDrawItems +=
                        drawItem(
                            localId = 2L,
                            mesh = "build_face_spec",
                            textureGlId = 101,
                            specularTexGlId = 810,
                            specularTexFlipY = true,
                        )
                    isRebuildingObjectDrawItems = true
                    try {
                        scratchObjectDrawItems.clear()
                        scratchObjectDrawItems +=
                            drawItem(
                                localId = 3L,
                                mesh = "obj_face_both",
                                textureGlId = 102,
                                normalTexGlId = 800,
                                specularTexGlId = 810,
                            )
                        // Evict procedural bump 800 and split specular 810 mid-build.
                        onAuxiliaryTextureBeforeDestroy(800)
                        onAuxiliaryTextureBeforeDestroy(810)
                        spliceObjectItemsInScratch(scratchDrawItems, 3L, scratchObjectDrawItems)
                    } finally {
                        isRebuildingObjectDrawItems = false
                        scratchObjectDrawItems.clear()
                    }
                    scratchDrawItems
                } finally {
                    isBuildingDrawItems = false
                }
            }

        assertFalse("Evicted bump handle 800 must not be referenced", cache.isTextureReferenced(800))
        assertFalse("Evicted specular handle 810 must not be referenced", cache.isTextureReferenced(810))
        val bumpItem = frame2Buckets.opaque.first { it.mesh == "build_face_bump" }
        assertEquals(0, bumpItem.normalTexGlId)
        assertFalse(bumpItem.hasNormalMap)
        assertFalse(bumpItem.normalTexFlipY)
        val specItem = frame2Buckets.opaque.first { it.mesh == "build_face_spec" }
        assertEquals(0, specItem.specularTexGlId)
        assertFalse(specItem.hasSpecularMap)
        assertFalse(specItem.specularTexFlipY)
        val objItem = frame2Buckets.opaque.first { it.mesh == "obj_face_both" }
        assertEquals(0, objItem.normalTexGlId)
        assertFalse(objItem.hasNormalMap)
        assertEquals(0, objItem.specularTexGlId)
        assertFalse(objItem.hasSpecularMap)
        assertTrue("Mid-build bump/specular eviction must invalidate retainedDrawCache for next frame", cache.isDirty)

        // Frame 3: cache must rebuild because mid-build bump/specular eviction invalidated it.
        var frame3Rebuilt = false
        val _ =
            cache.getOrRebuild(2L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                frame3Rebuilt = true
                listOf(drawItem(localId = 1L, mesh = "rebuilt_face", textureGlId = 100, normalTexGlId = 900, specularTexGlId = 910))
            }
        assertTrue("Next frame must rebuild after mid-build bump/specular eviction", frame3Rebuilt)
        assertFalse(cache.isDirty)
    }

    @Test
    fun steadyFramesReusingRetainedDrawCacheProtectActiveTexturesDuringEvictionAndForegroundTrim() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val drawCache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
            var nextGlId = 100
            val uploadedGlIds = HashMap<UUID, Int>()
            val evictedIds = ArrayList<UUID>()

            val backend = object : TextureCacheBackend<FakeGlesTex> {
                override fun isPreviewMip(texture: FakeGlesTex): Boolean = false
                override fun targetMaxDimension(texture: FakeGlesTex): Int = 64
                override fun supportsFormat(format: TexturePixelFormat): Boolean = true
                override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeGlesTex {
                    val glId = nextGlId++
                    uploadedGlIds[id] = glId
                    return FakeGlesTex(glId, usedRgb565 = false)
                }

                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeGlesTex = FakeGlesTex(nextGlId++, usedRgb565 = false)

                override fun uploadMediaSubRect(texture: FakeGlesTex, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGlesTex) = Unit

                override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGlesTex) {
                    evictedIds += id
                    drawCache.onBeforeDestroyTexture(oldTexture.glId, replacementGlId = null, whiteTextureId = WHITE_TEX)
                }

                override fun destroyOnTeardown(texture: FakeGlesTex) = Unit
            }

            val diffuseId = UUID.randomUUID()
            val normalId = UUID.randomUUID()
            val mrId = UUID.randomUUID()
            val inactiveId = UUID.randomUUID()
            val incomingId = UUID.randomUUID()
            val activeSceneIds = setOf(diffuseId, normalId, mrId)

            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                forceLinearColorSpace = true,
                clockNs = { 1_000_000L },
                collectActiveTextureIds = { activeSceneIds },
            )

            val texData = sampleRgbaTexture(32)
            val oneTexBytes = TextureEviction.gpuBytes(texData)
            // Budget holds 4 textures (3 active + 1 inactive); a 5th triggers eviction.
            coordinator.budgetBytes = oneTexBytes * 4L

            for (id in listOf(diffuseId, normalId, mrId, inactiveId, incomingId)) {
                val _ = pool.putTexture(id, texData)
            }

            // Frame 1: upload 3 active PBR textures and 1 inactive texture; populate RetainedGlesDrawCache.
            coordinator.beginFrameBudget()
            val diffuseTex = requireNotNull(coordinator.get(diffuseId))
            val normalTex = requireNotNull(coordinator.get(normalId, allowCompactRgb565 = false))
            val mrTex = requireNotNull(coordinator.get(mrId, allowCompactRgb565 = false))
            assertNotNull(coordinator.get(inactiveId))

            val buckets = drawCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "pbr_wall",
                        textureGlId = diffuseTex.glId,
                        isPbr = true,
                        normalTexGlId = normalTex.glId,
                        mrTexGlId = mrTex.glId,
                    ),
                )
            }

            // Frames 2..4: steady frames reuse RetainedGlesDrawCache without calling coordinator.get(),
            // aging all textures out of KeyedTextureLruTracker's usedThisFrame/usedLastFrame sets.
            repeat(3) {
                coordinator.beginFrameBudget()
                val reused = drawCache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    error("Steady frame must reuse RetainedGlesDrawCache")
                }
                assertEquals(diffuseTex.glId, reused.opaque.single().textureGlId)
            }
            assertEquals(3L, drawCache.reuseHits)

            // Frame 5: over-budget upload evicts inactiveId while protecting active diffuse/normal/mr textures.
            coordinator.beginFrameBudget()
            assertNotNull(coordinator.get(incomingId))
            assertEquals(listOf(inactiveId), evictedIds)
            assertNotNull(coordinator.peekResident(diffuseId))
            assertNotNull(coordinator.peekResident(normalId))
            assertNotNull(coordinator.peekResident(mrId))
            assertFalse("Active texture protection must keep retained draw cache clean", drawCache.isDirty)
            assertEquals(diffuseTex.glId, buckets.opaque.single().textureGlId)

            // Advance two steady frames so incomingId (not in activeSceneIds) ages out of usedThisFrame/usedLastFrame.
            repeat(2) {
                coordinator.beginFrameBudget()
            }

            // Foreground aggressive trim (protectActiveFrame = true) evicts aged non-active incomingId
            // while still protecting active scene textures via collectActiveTextureIds.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertNotNull(coordinator.peekResident(diffuseId))
            assertNotNull(coordinator.peekResident(normalId))
            assertNotNull(coordinator.peekResident(mrId))
            assertNull(coordinator.peekResident(incomingId))
            assertFalse("Foreground trim must not invalidate retained draw cache for active textures", drawCache.isDirty)

            // Background aggressive trim (protectActiveFrame = false, mirroring stopped handler) reclaims all VRAM.
            coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertEquals(0L, coordinator.textureBytesUsed)
            assertNull(coordinator.peekResident(diffuseId))
            assertNull(coordinator.peekResident(normalId))
            assertNull(coordinator.peekResident(mrId))
            assertTrue("Background eviction must invalidate retained draw cache", drawCache.isDirty)
            assertEquals(WHITE_TEX, buckets.opaque.single().textureGlId)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun conserveTierPreservesFullRgba8ForDataMapsAndSharedDiffuseDataUuid() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            var preferCompactRgb565 = false
            var nextGlId = 200
            val uploaded = HashMap<UUID, FakeGlesTex>()

            val backend = object : TextureCacheBackend<FakeGlesTex> {
                override fun isPreviewMip(texture: FakeGlesTex): Boolean = false
                override fun targetMaxDimension(texture: FakeGlesTex): Int = 64
                override fun supportsFormat(format: TexturePixelFormat): Boolean = true
                override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

                override fun estimateBytes(
                    data: TextureData,
                    colorSpace: TextureColorSpace,
                    allowCompactRgb565: Boolean,
                ): Long = if (preferCompactRgb565 && allowCompactRgb565 && !data.hasAlpha) {
                    TextureEviction.gpuBytesRgb565(data)
                } else {
                    TextureEviction.gpuBytes(data)
                }

                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeGlesTex = upload(id, data, entry, TextureColorSpace.LINEAR, allowCompactRgb565 = true)

                override fun upload(
                    id: UUID,
                    data: TextureData,
                    entry: SharedTextureEntry?,
                    colorSpace: TextureColorSpace,
                    allowCompactRgb565: Boolean,
                ): FakeGlesTex {
                    val tex = FakeGlesTex(nextGlId++, usedRgb565 = preferCompactRgb565 && allowCompactRgb565 && !data.hasAlpha)
                    uploaded[id] = tex
                    return tex
                }

                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeGlesTex = FakeGlesTex(nextGlId++, usedRgb565 = false)

                override fun uploadMediaSubRect(texture: FakeGlesTex, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGlesTex) = Unit
                override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGlesTex) = Unit
                override fun destroyOnTeardown(texture: FakeGlesTex) = Unit
            }

            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                forceLinearColorSpace = true,
                clockNs = { 1_000_000L },
            )

            val conserveBudget = AdaptiveFrameGovernor.BudgetSnapshot(
                tier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                emaFrameTimeMs = 33f,
                targetFrameTimeMs = 16.6f,
                uploadTimeBudgetNs = 900_000L,
                maxUploadsPerFrame = 8,
                maxPreloadUploadsPerFrame = 0,
                maxUploadBytesPerFrame = 4L * 1024L * 1024L,
                maxCreatePerSync = 8,
                lodScaleMultiplier = 0.68f,
                maxParticles = 384,
                particleStepDivisor = 3,
                distantDiscardBoost = 2,
                preferCompactOpaqueRgb565 = true,
                predictivePreloadsAllowed = false,
                dynamicResMaxScale = 0.72f,
                dynamicResMinScale = 0.50f,
                drawDistanceScale = 0.60f,
                sunCascadeReduction = 2,
                allowSpotShadows = false,
                allowWaterRefraction = false,
            )
            preferCompactRgb565 = conserveBudget.preferCompactOpaqueRgb565
            coordinator.beginFrameBudget(conserveBudget)

            val texData = sampleRgbaTexture(32)
            val diffuseId = UUID.randomUUID()
            val waterNormalId = UUID.randomUUID()
            val sharedDiffuseAndNormalId = UUID.randomUUID()
            for (id in listOf(diffuseId, waterNormalId, sharedDiffuseAndNormalId)) {
                val _ = pool.putTexture(id, texData)
            }

            // Opaque color texture compacts to RGB565; water/PBR data map stays full RGBA8.
            assertNotNull(coordinator.get(diffuseId, allowCompactRgb565 = true))
            assertNotNull(coordinator.get(waterNormalId, allowCompactRgb565 = false))
            assertTrue("Opaque diffuse should compact to RGB565 in CONSERVE", uploaded[diffuseId]!!.usedRgb565)
            assertFalse("Data map must preserve full RGBA8 in CONSERVE", uploaded[waterNormalId]!!.usedRgb565)

            // Shared UUID requested as diffuse (true) and then as PBR normal (false) preserves allowCompactRgb565=false.
            coordinator.enqueuePriorityLocal(
                id = sharedDiffuseAndNormalId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                allowCompactRgb565 = true,
            )
            coordinator.enqueuePriorityLocal(
                id = sharedDiffuseAndNormalId,
                priorityTier = PriorityTextureLoadQueue.TIER_WORLD_NEAR,
                distanceSq = 4f,
                targetMaxDimension = 512,
                highPriority = false,
                allowCompactRgb565 = false,
            )
            val drained = coordinator.drainPriorityQueueAndCollectUploaded(maxItems = 4)
            assertTrue(sharedDiffuseAndNormalId in drained)
            assertFalse(
                "Shared diffuse+normal UUID must never be quantized to RGB565",
                uploaded[sharedDiffuseAndNormalId]!!.usedRgb565,
            )
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun replaceObjectItemsPatchesInPlaceWithoutResortingWhenSortKeysUnchanged() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val item1 = drawItem(localId = 1L, mesh = "prim_1", textureGlId = WHITE_TEX)
        val item2 = drawItem(localId = 2L, mesh = "prim_2", textureGlId = WHITE_TEX)
        val item3 = drawItem(localId = 3L, mesh = "prim_3", textureGlId = WHITE_TEX)

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(item1, item2, item3)
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(0L, cache.objectPatchCount)

        // Patch object 2 with its newly uploaded diffuse texture (same bucket, same primary sort keys).
        val patched2 = item2.copy(textureGlId = 250, textureFlipY = true)
        assertTrue(cache.replaceObjectItems(2L, listOf(patched2)))
        assertEquals(1L, cache.objectPatchCount)
        assertFalse(cache.isDirty)

        // Next frame reuses cache with zero full rebuilds.
        val reused =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("replaceObjectItems must not trigger a full draw-cache rebuild")
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertEquals(3, reused.opaque.size)
        assertEquals(250, reused.opaque.first { it.localId == 2L }.textureGlId)
        assertTrue(reused.opaque.first { it.localId == 2L }.textureFlipY)
        assertEquals(WHITE_TEX, buckets.opaque.first { it.localId == 1L }.textureGlId)
        assertEquals(WHITE_TEX, buckets.opaque.first { it.localId == 3L }.textureGlId)
    }

    @Test
    fun replaceObjectItemsHandlesBucketTransitionsAndMatchesFullPlanDrawLists() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val opaqueNear = drawItem(localId = 1L, mesh = "wall_near", textureGlId = 10).copy(distSq = 9f)
        val windowMid = drawItem(localId = 2L, mesh = "window_mid", textureGlId = WHITE_TEX).copy(distSq = 36f)
        val glassNear = drawItem(localId = 3L, mesh = "glass_near", textureGlId = 30, isTransparent = true).copy(distSq = 16f)
        val hiddenCandidate = drawItem(localId = 4L, mesh = "hidden_face", textureGlId = WHITE_TEX).copy(distSq = 25f)

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(opaqueNear, windowMid, glassNear, hiddenCandidate)
            }
        assertEquals(3, buckets.opaque.size)
        assertEquals(1, buckets.transparent.size)

        // 1. Alpha texture arrives for object 2 -> moves from opaque to transparent sorted back-to-front (36 before 16).
        val windowTransparent = windowMid.copy(textureGlId = 200, isTransparent = true, colorA = 0.5f)
        assertTrue(cache.replaceObjectItems(2L, listOf(windowTransparent)))

        // 2. Fully transparent texture hides object 4 -> emits empty item list.
        assertTrue(cache.replaceObjectItems(4L, emptyList()))

        // 3. Verify exact equivalence with a full GlesDrawListPlanner.planDrawLists rebuild.
        val expected = GlesDrawListPlanner.planDrawLists(listOf(opaqueNear, windowTransparent, glassNear))
        assertEquals(expected.opaque, buckets.opaque)
        assertEquals(expected.transparent, buckets.transparent)
        assertEquals(listOf(2L, 3L), buckets.transparent.map { it.localId })
        assertEquals(1L, cache.rebuildCount)
        assertFalse(cache.isDirty)
    }

    @Test
    fun replaceObjectItemsMaintainsReferencedTextureIdsForLruEvictionAndPromotion() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val obj1 = drawItem(localId = 1L, mesh = "prim_1", textureGlId = 100)
        val obj2 = drawItem(localId = 2L, mesh = "prim_2", textureGlId = 200)

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(obj1, obj2)
            }
        assertTrue(cache.isTextureReferenced(100))
        assertTrue(cache.isTextureReferenced(200))

        // Patch object 1 from texture 100 -> 300 + normal 301.
        assertTrue(
            cache.replaceObjectItems(
                1L,
                listOf(obj1.copy(textureGlId = 300, isPbr = true, normalTexGlId = 301, hasNormalMap = true)),
            ),
        )
        assertFalse("Old handle 100 must be unreferenced after patch", cache.isTextureReferenced(100))
        assertTrue(cache.isTextureReferenced(200))
        assertTrue(cache.isTextureReferenced(300))
        assertTrue(cache.isTextureReferenced(301))

        // Evicting unreferenced old handle 100 must be a clean no-op.
        cache.onBeforeDestroyTexture(oldGlId = 100, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertFalse(cache.isDirty)

        // Promoting patched handle 300 -> 310 rebinds in place cleanly.
        cache.onBeforeDestroyTexture(oldGlId = 300, replacementGlId = 310, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        assertFalse(cache.isDirty)
        assertEquals(310, buckets.opaque.first { it.localId == 1L }.textureGlId)
        assertTrue(buckets.opaque.first { it.localId == 1L }.textureFlipY)

        // Evicting patched normal map 301 clears normal map and marks cache dirty.
        cache.onBeforeDestroyTexture(oldGlId = 301, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        val patched1 = buckets.opaque.first { it.localId == 1L }
        assertEquals(0, patched1.normalTexGlId)
        assertFalse(patched1.hasNormalMap)
    }

    @Test
    fun pendingTextureIndexIntersectsWorldUploadsAndIgnoresHudOrParticleTextures() {
        val index = GlesPendingTextureIndex()
        val worldDiffuse = UUID.randomUUID()
        val worldNormal = UUID.randomUUID()
        val avatarBaked = UUID.randomUUID()
        val hudTex = UUID.randomUUID()
        val particleTex = UUID.randomUUID()

        val obj10 = RegionObjectKey(0L, 10L)
        val obj11 = RegionObjectKey(0L, 11L)
        val obj50 = RegionObjectKey(0L, 50L)
        index.record(worldDiffuse, obj10)
        index.record(worldDiffuse, obj11)
        index.record(worldNormal, obj10)
        index.record(avatarBaked, obj50)

        // HUD and particle uploads must match zero world objects.
        val affected = HashSet<RegionObjectKey>()
        assertFalse(index.collectAffectedObjects(setOf(hudTex, particleTex), affected))
        assertTrue(affected.isEmpty())

        // World diffuse upload matches only objects 10 and 11.
        assertTrue(index.collectAffectedObjects(setOf(worldDiffuse, hudTex), affected))
        assertEquals(setOf(obj10, obj11), affected)

        // Clearing object 10 removes its normal entry completely while preserving object 11 on worldDiffuse.
        index.clearObject(obj10)
        affected.clear()
        assertFalse(index.collectAffectedObjects(setOf(worldNormal), affected))
        assertTrue(index.collectAffectedObjects(setOf(worldDiffuse), affected))
        assertEquals(setOf(obj11), affected)
    }

    @Test
    fun spliceObjectItemsInScratchReplacesOnlyMatchedObjectWithoutDoubleFullBuild() {
        val scratch =
            mutableListOf(
                drawItem(localId = 1L, mesh = "a", textureGlId = 10),
                drawItem(localId = 2L, mesh = "b0", textureGlId = WHITE_TEX),
                drawItem(localId = 2L, mesh = "b1", textureGlId = WHITE_TEX),
                drawItem(localId = 3L, mesh = "c", textureGlId = 30),
            )

        spliceObjectItemsInScratch(
            scratchItems = scratch,
            localId = 2L,
            newItems = listOf(drawItem(localId = 2L, mesh = "b0_uploaded", textureGlId = 200)),
        )

        assertEquals(3, scratch.size)
        assertEquals(10, scratch.first { it.localId == 1L }.textureGlId)
        assertEquals(200, scratch.single { it.localId == 2L }.textureGlId)
        assertEquals(30, scratch.first { it.localId == 3L }.textureGlId)
    }

    @Test
    fun concurrentOffThreadInvalidateDuringGetOrRebuildPreservesDirtyState() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val enteredBuild = CountDownLatch(1)
        val invalidatedOffThread = CountDownLatch(1)

        val worker =
            Thread {
                if (enteredBuild.await(5, TimeUnit.SECONDS)) {
                    cache.invalidate()
                    invalidatedOffThread.countDown()
                }
            }
        worker.start()

        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                enteredBuild.countDown()
                assertTrue("Timed out waiting for off-thread invalidate()", invalidatedOffThread.await(5, TimeUnit.SECONDS))
                listOf(drawItem(localId = 1L, mesh = "wall", textureGlId = 10))
            }
        worker.join(5_000L)
        assertFalse("Background invalidation thread did not exit", worker.isAlive)
        assertTrue("Off-thread invalidate() during builder() must keep cache dirty", cache.isDirty)

        var rebuiltAfterInvalidate = false
        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                rebuiltAfterInvalidate = true
                listOf(drawItem(localId = 1L, mesh = "wall", textureGlId = 11))
            }
        assertTrue("Cache must rebuild on the frame following off-thread invalidate()", rebuiltAfterInvalidate)
        assertEquals(2L, cache.rebuildCount)
        assertFalse(cache.isDirty)
    }

    @Test
    fun concurrentOffThreadInvalidationLoopNeverDropsLatestInvalidation() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val totalUpdates = 200
        val publishedVersion = AtomicInteger(0)
        val startGate = CountDownLatch(1)
        val workerDone = CountDownLatch(1)
        var lastObservedVersion = 0

        val worker =
            Thread {
                if (startGate.await(5, TimeUnit.SECONDS)) {
                    repeat(totalUpdates) {
                        val _ = publishedVersion.incrementAndGet()
                        cache.invalidate()
                    }
                    workerDone.countDown()
                }
            }
        worker.start()
        startGate.countDown()

        while (workerDone.count > 0L) {
            val _ =
                cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    lastObservedVersion = publishedVersion.get()
                    listOf(drawItem(localId = 1L, mesh = "dynamic_spec", textureGlId = 20))
                }
        }
        worker.join(5_000L)
        assertFalse("Background invalidation loop thread did not exit", worker.isAlive)

        if (lastObservedVersion < totalUpdates) {
            assertTrue(
                "Cache must remain dirty when observed version ($lastObservedVersion) lags published ($totalUpdates)",
                cache.isDirty,
            )
        }
        // The producer publishes its version before invalidating. A concurrent build can
        // therefore observe the latest version but still precede its invalidation epoch.
        // Drain the epoch after the producer has stopped, even if its data is already visible.
        if (cache.isDirty) {
            val _ =
                cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    lastObservedVersion = publishedVersion.get()
                    listOf(drawItem(localId = 1L, mesh = "dynamic_spec", textureGlId = 21))
                }
        }
        assertEquals(totalUpdates, lastObservedVersion)
        assertFalse(cache.isDirty)
    }

    @Test
    fun publishedLatestVersionCanPrecedeItsFinalInvalidationEpoch() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val publishedVersion = AtomicInteger(0)
        val published = CountDownLatch(1)
        val allowInvalidate = CountDownLatch(1)
        var lastObservedVersion = 0

        val worker =
            Thread {
                publishedVersion.set(1)
                published.countDown()
                if (allowInvalidate.await(5, TimeUnit.SECONDS)) {
                    cache.invalidate()
                }
            }
        worker.start()
        try {
            assertTrue("Worker did not publish", published.await(5, TimeUnit.SECONDS))
            val _ =
                cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    lastObservedVersion = publishedVersion.get()
                    listOf(drawItem(localId = 1L, mesh = "dynamic_spec", textureGlId = 20))
                }
            assertEquals(1, lastObservedVersion)
            assertFalse(cache.isDirty)
        } finally {
            allowInvalidate.countDown()
            worker.join(5_000L)
        }
        assertFalse("Background invalidation thread did not exit", worker.isAlive)
        assertEquals(1, lastObservedVersion)
        assertTrue("A visible latest version must not swallow its later invalidation", cache.isDirty)

        val _ =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                lastObservedVersion = publishedVersion.get()
                listOf(drawItem(localId = 1L, mesh = "dynamic_spec", textureGlId = 21))
            }
        assertEquals(1, lastObservedVersion)
        assertEquals(2L, cache.rebuildCount)
        assertFalse(cache.isDirty)
    }

    @Test
    fun regionScopedPendingTextureIndexAndCachePatchIsolateCollidingLocalIds() {
        val sharedLocalId = 42L
        val rootKey = RegionObjectKey(0L, sharedLocalId)
        val eastHandle = (1001L * 256L shl 32) or (1000L * 256L)
        val eastKey = RegionObjectKey(eastHandle, sharedLocalId)

        val rootTex = UUID.randomUUID()
        val eastTex = UUID.randomUUID()
        val pending = GlesPendingTextureIndex()
        pending.record(rootTex, rootKey)
        pending.record(eastTex, eastKey)

        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val rootItem = drawItem(localId = sharedLocalId, mesh = "root_prim", textureGlId = WHITE_TEX)
        val eastItem = drawItem(localId = sharedLocalId, mesh = "east_prim", textureGlId = WHITE_TEX)
            .copy(regionHandle = eastHandle, castShadows = false)
        val initial = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(rootItem, eastItem)
        }
        assertEquals(2, initial.opaque.size)

        // Uploading eastTex matches only eastKey; patching eastKey leaves root localId=42 untouched.
        val affected = HashSet<RegionObjectKey>()
        assertTrue(pending.collectAffectedObjects(setOf(eastTex), affected))
        assertEquals(setOf(eastKey), affected)

        pending.clearObject(eastKey)
        val eastPatched = eastItem.copy(textureGlId = 77)
        assertTrue(cache.replaceObjectItems(eastKey, listOf(eastPatched)))
        val afterPatch = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            error("Incremental region-scoped patch must not trigger full rebuild")
        }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(WHITE_TEX, afterPatch.opaque.first { it.regionHandle == 0L && it.localId == sharedLocalId }.textureGlId)
        assertEquals(77, afterPatch.opaque.first { it.regionHandle == eastHandle && it.localId == sharedLocalId }.textureGlId)

        // Evicting/disabling the neighbor region removes only eastKey while keeping root pending & cached.
        assertTrue(cache.replaceObjectItems(eastKey, emptyList()))
        val afterEvict = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            error("Removing evicted neighbor key must not trigger full rebuild")
        }
        assertEquals(1, afterEvict.opaque.size)
        assertEquals(0L, afterEvict.opaque[0].regionHandle)
        assertEquals(sharedLocalId, afterEvict.opaque[0].localId)
        affected.clear()
        assertTrue(pending.collectAffectedObjects(setOf(rootTex), affected))
        assertEquals(setOf(rootKey), affected)
    }

    @Test
    fun clearingRetainedDrawCacheBeforeTextureEvictionSkipsStaleListScansAndBatchRefreshes() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val pendingIndex = GlesPendingTextureIndex()
        val diffuseUuid = UUID.randomUUID()
        val normalUuid = UUID.randomUUID()
        val transmissiveUuid = UUID.randomUUID()
        val alphaUuid = UUID.randomUUID()

        val initialBuckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(
                drawItem(
                    localId = 1L,
                    mesh = "opaque_pbr",
                    textureGlId = 101,
                    isPbr = true,
                    normalTexGlId = 102,
                    mrTexGlId = 103,
                    emissiveTexGlId = 104,
                    specularTexGlId = 105,
                ).copy(
                    diffuseTextureId = diffuseUuid,
                    normalTextureId = normalUuid,
                ),
                drawItem(
                    localId = 2L,
                    mesh = "transmissive_glass",
                    textureGlId = 201,
                    isPbr = true,
                ).copy(
                    diffuseTextureId = transmissiveUuid,
                    transmissionFactor = 0.8f,
                    transmissionThicknessTexGlId = 202,
                    hasTransmissionThicknessMap = true,
                ),
                drawItem(
                    localId = 3L,
                    mesh = "transparent_window",
                    textureGlId = 301,
                    isTransparent = true,
                ).copy(diffuseTextureId = alphaUuid),
            )
        }
        pendingIndex.record(diffuseUuid, RegionObjectKey(0L, 1L))
        pendingIndex.record(alphaUuid, RegionObjectKey(0L, 3L))

        assertTrue(cache.isTextureReferenced(101))
        assertTrue(cache.isTextureReferenced(102))
        assertTrue(cache.isTextureReferenced(201))
        assertTrue(cache.isTextureReferenced(202))
        assertTrue(cache.isTextureReferenced(301))
        assertTrue(cache.isTextureUuidReferenced(diffuseUuid))
        assertTrue(pendingIndex.isNotEmpty)

        // Clear retained cache and pending index before texture eviction (as stop / aggressive trim / flush do).
        cache.clear()
        pendingIndex.clear()

        assertFalse(cache.isTextureReferenced(101))
        assertFalse(cache.isTextureReferenced(102))
        assertFalse(cache.isTextureReferenced(201))
        assertFalse(cache.isTextureReferenced(202))
        assertFalse(cache.isTextureReferenced(301))
        assertFalse(cache.isTextureUuidReferenced(diffuseUuid))
        assertFalse(cache.isTextureUuidReferenced(alphaUuid))
        assertFalse(pendingIndex.isNotEmpty)
        assertEquals(0, pendingIndex.trackedTextureCount)
        assertTrue(cache.isDirty)

        // Subsequent texture evictions must exit at the referencedTextureIdCounts fast-path without scanning
        // or mutating any previously cached draw items.
        for (evictedId in listOf(101, 102, 103, 104, 105, 201, 202, 301)) {
            cache.onBeforeDestroyTexture(oldGlId = evictedId, replacementGlId = null, whiteTextureId = WHITE_TEX)
        }
        assertEquals(101, initialBuckets.opaque.single().textureGlId)
        assertEquals(102, initialBuckets.opaque.single().normalTexGlId)
        assertEquals(201, initialBuckets.transmissive.single().textureGlId)
        assertEquals(202, initialBuckets.transmissive.single().transmissionThicknessTexGlId)
        assertEquals(301, initialBuckets.transparent.single().textureGlId)

        // Next frame rebuilds cleanly.
        val rebuilt = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(drawItem(localId = 10L, mesh = "fresh_mesh", textureGlId = 900))
        }
        assertEquals(2L, cache.rebuildCount)
        assertFalse(cache.isDirty)
        assertEquals(900, rebuilt.opaque.single().textureGlId)
        assertTrue(cache.isTextureReferenced(900))
    }

    @Test
    fun stoppedTrimClearsRetainedCacheBeforeCoordinatorEvictionWhileForegroundModerateKeepsReuseHits() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        try {
            val fetcher = TextureFetcher(http = dummyHttp, scope = scope, capability = { null })
            val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
            val pendingIndex = GlesPendingTextureIndex()
            val destroyedIds = mutableListOf<Int>()
            val referencedAtEvictionTime = mutableListOf<Pair<Int, Boolean>>()
            var nextGlId = 400
            val backend = object : TextureCacheBackend<FakeGlesTex> {
                override fun isPreviewMip(texture: FakeGlesTex): Boolean = false
                override fun targetMaxDimension(texture: FakeGlesTex): Int = 64
                override fun supportsFormat(format: TexturePixelFormat): Boolean = true
                override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)

                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeGlesTex = FakeGlesTex(glId = nextGlId++, usedRgb565 = false)

                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeGlesTex = FakeGlesTex(glId = nextGlId++, usedRgb565 = false)

                override fun uploadMediaSubRect(texture: FakeGlesTex, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: FakeGlesTex, replacement: FakeGlesTex) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: FakeGlesTex) = Unit

                override fun destroyEvictedTexture(id: UUID, oldTexture: FakeGlesTex) {
                    destroyedIds += oldTexture.glId
                    referencedAtEvictionTime += oldTexture.glId to cache.isTextureReferenced(oldTexture.glId)
                    cache.onBeforeDestroyTexture(
                        oldGlId = oldTexture.glId,
                        replacementGlId = null,
                        whiteTextureId = WHITE_TEX,
                    )
                }

                override fun destroyOnTeardown(texture: FakeGlesTex) = Unit
            }

            val activeTexUuid = UUID.randomUUID()
            val staleTexUuid = UUID.randomUUID()
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                forceLinearColorSpace = true,
                clockNs = { 1_000_000L },
                collectActiveTextureIds = { setOf(activeTexUuid) },
            )

            val texData = sampleRgbaTexture(64)
            coordinator.budgetBytes = TextureEviction.gpuBytes(texData) * 4L
            val _ = pool.putTexture(activeTexUuid, texData)
            val _ = pool.putTexture(staleTexUuid, texData)

            coordinator.beginFrameBudget()
            val activeTex = requireNotNull(coordinator.get(activeTexUuid))
            val staleTex = requireNotNull(coordinator.get(staleTexUuid))

            val initialBuckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(localId = 1L, mesh = "active_prim", textureGlId = activeTex.glId)
                        .copy(diffuseTextureId = activeTexUuid),
                )
            }
            pendingIndex.record(staleTexUuid, RegionObjectKey(0L, 2L))

            // Advance frames so staleTex ages out of usedThisFrame/usedLastFrame while activeTex stays protected.
            repeat(2) {
                coordinator.beginFrameBudget()
            }

            // Foreground MODERATE trim keeps retainedDrawCache warm so active-frame reuseHits stay intact.
            runGlesMemoryTrim(
                tier = MemoryTrimTier.MODERATE,
                protectActiveFrame = true,
                clearRetainedDrawCache = {
                    cache.clear()
                    pendingIndex.clear()
                },
                trimTextures = { tier, protect ->
                    coordinator.trimMemory(tier, protectActiveFrame = protect)
                },
                trimAndSweepGeometry = {},
                releaseParticleBuffers = {},
                releaseWeatherBuffers = {},
                releaseTerrainStagingBuffers = {},
                releaseGeometryScratchBuffers = {},
                clearSculptFaceCache = {},
                releasePostTargets = {},
                releaseShadowTargets = {},
            )

            assertFalse("Foreground MODERATE trim must keep retained draw cache clean", cache.isDirty)
            assertTrue(cache.isTextureReferenced(activeTex.glId))
            val reused = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Foreground MODERATE trim must preserve reuse hits")
            }
            assertEquals(1L, cache.reuseHits)
            assertEquals(1L, cache.rebuildCount)
            assertEquals(activeTex.glId, reused.opaque.single().textureGlId)

            // Stopped AGGRESSIVE trim clears retainedDrawCache before evicting activeTex, so onBeforeDestroyTexture
            // sees an empty referencedTextureIdCounts map and returns immediately without mutating initialBuckets.
            referencedAtEvictionTime.clear()
            runGlesMemoryTrim(
                tier = MemoryTrimTier.AGGRESSIVE,
                protectActiveFrame = false,
                clearRetainedDrawCache = {
                    cache.clear()
                    pendingIndex.clear()
                },
                trimTextures = { tier, protect ->
                    coordinator.trimMemory(tier, protectActiveFrame = protect)
                },
                trimAndSweepGeometry = {},
                releaseParticleBuffers = {},
                releaseWeatherBuffers = {},
                releaseTerrainStagingBuffers = {},
                releaseGeometryScratchBuffers = {},
                clearSculptFaceCache = {},
                releasePostTargets = {},
                releaseShadowTargets = {},
            )

            assertTrue("Stopped AGGRESSIVE trim must evict active texture", activeTex.glId in destroyedIds)
            assertTrue("Stopped AGGRESSIVE trim must evict stale texture", staleTex.glId in destroyedIds)
            assertTrue(
                "All textures evicted during stopped trim must already be unreferenced in retainedDrawCache",
                referencedAtEvictionTime.isNotEmpty() && referencedAtEvictionTime.all { !it.second },
            )
            assertFalse(cache.isTextureReferenced(activeTex.glId))
            assertFalse(pendingIndex.isNotEmpty)
            assertEquals(
                "Pre-cleared cache must not scan or rewrite prior draw item handles during eviction",
                activeTex.glId,
                initialBuckets.opaque.single().textureGlId,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun extendedPbrPromotionRebindsAllFourSlotsInPlaceWithoutInvalidatingCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "extended_pbr_mesh",
                        textureGlId = WHITE_TEX,
                        isPbr = true,
                        clearcoatTexGlId = 710,
                        clearcoatNormalTexGlId = 720,
                        sheenTexGlId = 730,
                        anisotropyTexGlId = 740,
                        clearcoatTexFlipY = false,
                        clearcoatNormalTexFlipY = false,
                        sheenTexFlipY = false,
                        anisotropyTexFlipY = false,
                        sheenTexIsSrgb = false,
                    ),
                )
            }

        assertTrue(cache.isTextureReferenced(710))
        assertTrue(cache.isTextureReferenced(720))
        assertTrue(cache.isTextureReferenced(730))
        assertTrue(cache.isTextureReferenced(740))

        cache.onBeforeDestroyTexture(oldGlId = 710, replacementGlId = 810, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(oldGlId = 720, replacementGlId = 820, whiteTextureId = WHITE_TEX, replacementFlipY = true)
        cache.onBeforeDestroyTexture(
            oldGlId = 730,
            replacementGlId = 830,
            whiteTextureId = WHITE_TEX,
            replacementFlipY = true,
            replacementIsSrgb = true,
        )
        cache.onBeforeDestroyTexture(oldGlId = 740, replacementGlId = 840, whiteTextureId = WHITE_TEX, replacementFlipY = true)

        assertFalse("Extended PBR promotions must not invalidate draw cache", cache.isDirty)
        assertFalse(cache.isTextureReferenced(710))
        assertFalse(cache.isTextureReferenced(720))
        assertFalse(cache.isTextureReferenced(730))
        assertFalse(cache.isTextureReferenced(740))
        assertTrue(cache.isTextureReferenced(810))
        assertTrue(cache.isTextureReferenced(820))
        assertTrue(cache.isTextureReferenced(830))
        assertTrue(cache.isTextureReferenced(840))

        val item = buckets.opaque.single()
        assertEquals(810, item.clearcoatTexGlId)
        assertTrue(item.hasClearcoatMap)
        assertTrue(item.clearcoatTexFlipY)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, item.clearcoatChannelMask, 1e-6f)
        assertEquals(820, item.clearcoatNormalTexGlId)
        assertTrue(item.hasClearcoatNormalMap)
        assertTrue(item.clearcoatNormalTexFlipY)
        assertEquals(830, item.sheenTexGlId)
        assertTrue(item.hasSheenMap)
        assertTrue(item.sheenTexFlipY)
        assertTrue(item.sheenTexIsSrgb)
        assertEquals(SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS, item.sheenChannelMask, 1e-6f)
        assertEquals(840, item.anisotropyTexGlId)
        assertTrue(item.hasAnisotropyMap)
        assertTrue(item.anisotropyTexFlipY)

        // Subsequent promotion of the newly tracked handles also works without rebuilding.
        cache.onBeforeDestroyTexture(oldGlId = 810, replacementGlId = 910, whiteTextureId = WHITE_TEX, replacementFlipY = false)
        assertFalse(cache.isDirty)
        assertFalse(cache.isTextureReferenced(810))
        assertTrue(cache.isTextureReferenced(910))
        assertEquals(910, buckets.opaque.single().clearcoatTexGlId)
        assertFalse(buckets.opaque.single().clearcoatTexFlipY)

        val reused =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Cache must reuse after extended PBR texture promotions")
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.reuseHits)
        assertEquals(910, reused.opaque.single().clearcoatTexGlId)
    }

    @Test
    fun extendedPbrEvictionClearsHandlesFlagsAndChannelMasksAndInvalidatesCache() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 10L,
                        mesh = "extended_pbr_evict",
                        textureGlId = WHITE_TEX,
                        isPbr = true,
                        clearcoatTexGlId = 751,
                        clearcoatNormalTexGlId = 752,
                        sheenTexGlId = 753,
                        anisotropyTexGlId = 754,
                        clearcoatTexFlipY = true,
                        clearcoatNormalTexFlipY = true,
                        sheenTexFlipY = true,
                        anisotropyTexFlipY = true,
                        sheenTexIsSrgb = true,
                    ),
                )
            }

        // Evict split clearcoat texture (replacementGlId == null).
        cache.onBeforeDestroyTexture(oldGlId = 751, replacementGlId = null, whiteTextureId = WHITE_TEX)
        var item = buckets.opaque.single()
        assertEquals(0, item.clearcoatTexGlId)
        assertFalse(item.hasClearcoatMap)
        assertFalse(item.clearcoatTexFlipY)
        assertEquals(ClearcoatChannelMask.NONE, item.clearcoatChannelMask, 1e-6f)
        assertFalse(cache.isTextureReferenced(751))
        assertTrue(cache.isDirty)
        // Other extended PBR slots stay intact.
        assertEquals(752, item.clearcoatNormalTexGlId)
        assertEquals(753, item.sheenTexGlId)
        assertEquals(754, item.anisotropyTexGlId)

        // Evict clearcoat normal texture.
        cache.onBeforeDestroyTexture(oldGlId = 752, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(0, item.clearcoatNormalTexGlId)
        assertFalse(item.hasClearcoatNormalMap)
        assertFalse(item.clearcoatNormalTexFlipY)
        assertFalse(cache.isTextureReferenced(752))

        // Evict split sheen texture.
        cache.onBeforeDestroyTexture(oldGlId = 753, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(0, item.sheenTexGlId)
        assertFalse(item.hasSheenMap)
        assertFalse(item.sheenTexFlipY)
        assertFalse(item.sheenTexIsSrgb)
        assertEquals(SheenChannelMask.NONE, item.sheenChannelMask, 1e-6f)
        assertFalse(cache.isTextureReferenced(753))

        // Evict anisotropy texture.
        cache.onBeforeDestroyTexture(oldGlId = 754, replacementGlId = null, whiteTextureId = WHITE_TEX)
        item = buckets.opaque.single()
        assertEquals(0, item.anisotropyTexGlId)
        assertFalse(item.hasAnisotropyMap)
        assertFalse(item.anisotropyTexFlipY)
        assertFalse(cache.isTextureReferenced(754))
    }

    @Test
    fun replaceObjectItemsKeepsPerSlotRefCountsBalancedForSharedAndExtendedPbrHandles() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val sharedGlId = 777
        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "shared_base_and_clearcoat",
                        textureGlId = sharedGlId,
                        isPbr = true,
                        clearcoatTexGlId = sharedGlId,
                        clearcoatNormalTexGlId = 778,
                        sheenTexGlId = 779,
                        anisotropyTexGlId = 780,
                    ),
                )
            }

        assertTrue(cache.isTextureReferenced(sharedGlId))
        assertTrue(cache.isTextureReferenced(778))
        assertTrue(cache.isTextureReferenced(779))
        assertTrue(cache.isTextureReferenced(780))

        // Patch object so diffuse switches to a different handle, while clearcoat still references sharedGlId.
        assertTrue(
            cache.replaceObjectItems(
                localId = 1L,
                newItems =
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "shared_base_and_clearcoat",
                        textureGlId = 781,
                        isPbr = true,
                        clearcoatTexGlId = sharedGlId,
                    ),
                ),
            ),
        )
        assertTrue("sharedGlId must remain referenced while clearcoatTexGlId still uses it", cache.isTextureReferenced(sharedGlId))
        assertTrue(cache.isTextureReferenced(781))
        assertFalse(cache.isTextureReferenced(778))
        assertFalse(cache.isTextureReferenced(779))
        assertFalse(cache.isTextureReferenced(780))

        // Evicting sharedGlId must still scrub clearcoatTexGlId and invalidate the cache.
        cache.onBeforeDestroyTexture(oldGlId = sharedGlId, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        assertFalse(cache.isTextureReferenced(sharedGlId))
        assertEquals(0, buckets.opaque.single().clearcoatTexGlId)
        assertFalse(buckets.opaque.single().hasClearcoatMap)
        assertEquals(781, buckets.opaque.single().textureGlId)
    }

    private data class FakeGlesTex(
        val glId: Int,
        val usedRgb565: Boolean,
    )

    private fun sampleRgbaTexture(dim: Int): TextureData = TextureData(
        width = dim,
        height = dim,
        hasAlpha = false,
        levels = listOf(ByteArray(dim * dim * 4)),
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    private val dummyHttp = object : Http {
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

    private companion object {
        const val WHITE_TEX = 1
    }
}
