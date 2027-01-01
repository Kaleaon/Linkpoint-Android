package app.linkpoint.viewer.world

import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.viewer.world.gles.GlesDiffuseAlphaPolicy
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesResolvedTextureBinding
import app.linkpoint.viewer.world.gles.GlesTextureSlot
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.applyUploadedTexturesToDrawItems
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.SheenChannelMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin JVM behavioral unit tests for incremental texture binding in [RetainedGlesDrawCache].
 */
class RetainedGlesDrawCacheIncrementalTextureTest {
    private fun modelAt(
        x: Float = 0f,
        y: Float = 0f,
        z: Float = 0f,
    ): FloatArray = FloatArray(16).apply {
        this[0] = 1f
        this[5] = 1f
        this[10] = 1f
        this[12] = x
        this[13] = y
        this[14] = z
        this[15] = 1f
    }

    private fun drawItem(
        localId: Long,
        mesh: String,
        textureGlId: Int = WHITE_TEX,
        distSq: Float = 0f,
        modelMatrix: FloatArray = modelAt(),
        isTransparent: Boolean = false,
        alphaCutoff: Float = 0f,
        colorR: Float = 1f,
        colorG: Float = 1f,
        colorB: Float = 1f,
        isPbr: Boolean = false,
        isSilhouette: Boolean = false,
        normalTexGlId: Int = 0,
        mrTexGlId: Int = 0,
        emissiveTexGlId: Int = 0,
        occlusionTexGlId: Int = 0,
        specularTexGlId: Int = 0,
        clearcoatTexGlId: Int = 0,
        clearcoatNormalTexGlId: Int = 0,
        sheenTexGlId: Int = 0,
        anisotropyTexGlId: Int = 0,
        diffuseTextureId: UUID? = null,
        normalTextureId: UUID? = null,
        mrTextureId: UUID? = null,
        emissiveTextureId: UUID? = null,
        occlusionTextureId: UUID? = null,
        specularTextureId: UUID? = null,
        clearcoatTextureId: UUID? = null,
        clearcoatNormalTextureId: UUID? = null,
        sheenTextureId: UUID? = null,
        anisotropyTextureId: UUID? = null,
        specularChannelMask: Float = if (specularTexGlId != 0) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
        pendingSpecularChannelMask: Float = specularChannelMask,
        clearcoatChannelMask: Float = if (clearcoatTexGlId != 0) ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS else ClearcoatChannelMask.NONE,
        pendingClearcoatChannelMask: Float = clearcoatChannelMask,
        sheenChannelMask: Float = if (sheenTexGlId != 0) SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS else SheenChannelMask.NONE,
        pendingSheenChannelMask: Float = sheenChannelMask,
        diffuseAlphaPolicy: GlesDiffuseAlphaPolicy = GlesDiffuseAlphaPolicy.FIXED,
        usesAvatarPlaceholderTint: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = modelMatrix,
        textureGlId = textureGlId,
        colorR = colorR,
        colorG = colorG,
        colorB = colorB,
        colorA = if (isTransparent) 0.5f else 1f,
        alphaCutoff = alphaCutoff,
        isTransparent = isTransparent,
        distSq = distSq,
        isPbr = isPbr,
        isSilhouette = isSilhouette,
        normalTexGlId = normalTexGlId,
        mrTexGlId = mrTexGlId,
        emissiveTexGlId = emissiveTexGlId,
        occlusionTexGlId = occlusionTexGlId,
        specularTexGlId = specularTexGlId,
        clearcoatTexGlId = clearcoatTexGlId,
        clearcoatNormalTexGlId = clearcoatNormalTexGlId,
        sheenTexGlId = sheenTexGlId,
        anisotropyTexGlId = anisotropyTexGlId,
        hasNormalMap = normalTexGlId != 0,
        hasMrMap = mrTexGlId != 0,
        hasEmissiveMap = emissiveTexGlId != 0,
        hasOcclusionMap = occlusionTexGlId != 0,
        hasSpecularMap = specularTexGlId != 0,
        hasClearcoatMap = clearcoatTexGlId != 0,
        hasClearcoatNormalMap = clearcoatNormalTexGlId != 0,
        hasSheenMap = sheenTexGlId != 0,
        hasAnisotropyMap = anisotropyTexGlId != 0,
        specularChannelMask = specularChannelMask,
        pendingSpecularChannelMask = pendingSpecularChannelMask,
        clearcoatChannelMask = clearcoatChannelMask,
        pendingClearcoatChannelMask = pendingClearcoatChannelMask,
        sheenChannelMask = sheenChannelMask,
        pendingSheenChannelMask = pendingSheenChannelMask,
        diffuseTextureId = diffuseTextureId,
        normalTextureId = normalTextureId,
        mrTextureId = mrTextureId,
        emissiveTextureId = emissiveTextureId,
        occlusionTextureId = occlusionTextureId,
        specularTextureId = specularTextureId,
        clearcoatTextureId = clearcoatTextureId,
        clearcoatNormalTextureId = clearcoatNormalTextureId,
        sheenTextureId = sheenTextureId,
        anisotropyTextureId = anisotropyTextureId,
        diffuseAlphaPolicy = diffuseAlphaPolicy,
        usesAvatarPlaceholderTint = usesAvatarPlaceholderTint,
    )

    @Test
    fun diffuseNormalMrAndEmissiveUploadsBindInPlaceWithoutInvalidatingAndTrackGlIds() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val diffUuid = UUID.randomUUID()
        val normUuid = UUID.randomUUID()
        val mrUuid = UUID.randomUUID()
        val emisUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 10L,
                        mesh = "pbr_box",
                        isPbr = true,
                        diffuseTextureId = diffUuid,
                        normalTextureId = normUuid,
                        mrTextureId = mrUuid,
                        emissiveTextureId = emisUuid,
                    ),
                )
            }
        assertEquals(WHITE_TEX, buckets.opaque.single().textureGlId)
        assertEquals(0, buckets.opaque.single().normalTexGlId)
        assertFalse(buckets.opaque.single().hasNormalMap)

        val allBindings =
            listOf(
                (diffUuid to GlesTextureSlot.DIFFUSE) to GlesResolvedTextureBinding(glId = 101, isTopDown = true),
                (normUuid to GlesTextureSlot.NORMAL) to GlesResolvedTextureBinding(glId = 102, isTopDown = false),
                (mrUuid to GlesTextureSlot.METALLIC_ROUGHNESS) to GlesResolvedTextureBinding(glId = 103, isTopDown = true),
                (emisUuid to GlesTextureSlot.EMISSIVE) to GlesResolvedTextureBinding(glId = 104, isTopDown = false),
            )
        val resident = mutableMapOf<Pair<UUID, GlesTextureSlot>, GlesResolvedTextureBinding>()

        // Upload one texture per frame across 4 frames; cache must never invalidate or rebuild.
        for ((key, binding) in allBindings) {
            resident[key] = binding
            val requiresRebuild =
                cache.rebindPendingResidentTextures(
                    whiteTextureId = WHITE_TEX,
                    resolveBinding = { id, slot -> resident[id to slot] },
                )
            assertFalse("In-place upload of ${key.first} must not require full rebuild", requiresRebuild)
            assertFalse(cache.isDirty)
            val reused =
                cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                    error("Cache must reuse draw list after incremental upload of ${key.first}")
                }
            assertSame(buckets, reused)
        }

        assertEquals(1L, cache.rebuildCount)
        assertEquals(4L, cache.reuseHits)

        val item = buckets.opaque.single()
        assertEquals(101, item.textureGlId)
        assertTrue(item.textureFlipY)
        assertEquals(102, item.normalTexGlId)
        assertTrue(item.hasNormalMap)
        assertFalse(item.normalTexFlipY)
        assertEquals(103, item.mrTexGlId)
        assertTrue(item.hasMrMap)
        assertTrue(item.mrTexFlipY)
        assertEquals(104, item.emissiveTexGlId)
        assertTrue(item.hasEmissiveMap)
        assertFalse(item.emissiveTexFlipY)

        // Newly bound GL IDs must be tracked so subsequent preview-mip promotion / eviction works.
        assertTrue(cache.isTextureReferenced(101))
        assertTrue(cache.isTextureReferenced(102))
        assertTrue(cache.isTextureReferenced(103))
        assertTrue(cache.isTextureReferenced(104))

        cache.onBeforeDestroyTexture(oldGlId = 101, replacementGlId = 201, whiteTextureId = WHITE_TEX, replacementFlipY = false)
        assertFalse(cache.isDirty)
        assertEquals(201, buckets.opaque.single().textureGlId)
        assertFalse(buckets.opaque.single().textureFlipY)

        // Calling rebindPendingResidentTextures after preview-mip promotion must also stay clean (no rebuild).
        val afterPromoRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 201, isTopDown = false) },
            )
        assertFalse(afterPromoRebuild)
        assertFalse(cache.isDirty)
    }

    @Test
    fun blendOnAlphaDiffuseUploadMovesOpaqueItemToTransparentBucketInPlace() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val alphaTex = UUID.randomUUID()
        val solidTex = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "window_far",
                        distSq = 100f,
                        modelMatrix = modelAt(z = 10f),
                        diffuseTextureId = alphaTex,
                        diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA,
                    ),
                    drawItem(
                        localId = 2L,
                        mesh = "stone_wall",
                        distSq = 25f,
                        modelMatrix = modelAt(z = 5f),
                        diffuseTextureId = solidTex,
                        diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA,
                    ),
                    drawItem(
                        localId = 3L,
                        mesh = "glass_near",
                        distSq = 16f,
                        modelMatrix = modelAt(z = 4f),
                        isTransparent = true,
                    ),
                )
            }
        assertEquals(2, buckets.opaque.size)
        assertEquals(1, buckets.transparent.size)

        val becameTransparent = mutableListOf<Long>()
        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, _ ->
                    if (id == alphaTex) GlesResolvedTextureBinding(glId = 301, hasAlpha = true) else null
                },
                onItemBecameTransparent = { becameTransparent += it },
            )

        assertFalse("Alpha bucket move must not require full rebuild", requiresRebuild)
        assertFalse(cache.isDirty)
        assertEquals(listOf(1L), becameTransparent)
        assertEquals(listOf(2L), buckets.opaque.map { it.localId })
        // Transparent bucket must be sorted back-to-front (distSq 100 before 16).
        assertEquals(listOf(1L, 3L), buckets.transparent.map { it.localId })
        assertEquals(301, buckets.transparent.first().textureGlId)
        assertTrue(buckets.transparent.first().isTransparent)

        val next =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                error("Moving opaque item to transparent must not rebuild cache")
            }
        assertSame(buckets, next)
        assertEquals(1L, cache.rebuildCount)
    }

    @Test
    fun avatarBodyDiffuseUploadClearsPlaceholderTintAndEnablesAlphaMaskInPlace() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val bakedUpper = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 50L,
                        mesh = "avatar_upper",
                        colorR = 0.84f,
                        colorG = 0.70f,
                        colorB = 0.60f,
                        diffuseTextureId = bakedUpper,
                        diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.AVATAR_MASK_ON_ALPHA,
                        usesAvatarPlaceholderTint = true,
                    ),
                )
            }

        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 401, hasAlpha = true, isTopDown = true) },
            )
        assertFalse(requiresRebuild)
        assertFalse(cache.isDirty)

        val item = buckets.opaque.single()
        assertEquals(401, item.textureGlId)
        assertTrue(item.textureFlipY)
        assertEquals(1f, item.colorR, 1e-6f)
        assertEquals(1f, item.colorG, 1e-6f)
        assertEquals(1f, item.colorB, 1e-6f)
        assertEquals(0.5f, item.alphaCutoff, 1e-6f)
        assertFalse(item.usesAvatarPlaceholderTint)
    }

    @Test
    fun structuralDiffuseTransitionsRequestFullRebuild() {
        val silhouetteTex = UUID.randomUUID()
        val fullyTransparentTex = UUID.randomUUID()
        val highlightTex = UUID.randomUUID()

        // 1. Avatar loading silhouette receiving its body texture must rebuild so reveal transitions.
        val cache1 = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val _ =
            cache1.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 1L,
                        mesh = "avatar_silhouette",
                        isTransparent = true,
                        isSilhouette = true,
                        diffuseTextureId = silhouetteTex,
                    ),
                )
            }
        assertTrue(
            cache1.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 501) },
            ),
        )

        // 2. Fully transparent diffuse texture must rebuild so face hiding applies.
        val cache2 = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val _ =
            cache2.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(drawItem(localId = 2L, mesh = "hidden_candidate", diffuseTextureId = fullyTransparentTex))
            }
        assertTrue(
            cache2.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 502, hasAlpha = true, isFullyTransparent = true) },
            ),
        )

        // 3. Debug highlightTransparent face receiving alpha texture must rebuild.
        val cache3 = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val _ =
            cache3.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 3L,
                        mesh = "debug_face",
                        diffuseTextureId = highlightTex,
                        diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA,
                    ),
                )
            }
        assertTrue(
            cache3.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 503, hasAlpha = true) },
            ),
        )
    }

    @Test
    fun rebindPendingResidentTexturesBindsOnlyUnboundSlotsWithoutInvalidatingOnOffscreenWarmup() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val pendingTex = UUID.randomUUID()
        val alreadyBoundTex = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(localId = 1L, mesh = "pending_face", textureGlId = WHITE_TEX, diffuseTextureId = pendingTex),
                    drawItem(localId = 2L, mesh = "bound_face", textureGlId = 77, diffuseTextureId = alreadyBoundTex),
                )
            }

        // Off-screen predictive warmup: pendingTex is still not resident -> no invalidation.
        val queried = mutableListOf<UUID>()
        assertFalse(
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, _ ->
                    queried += id
                    null
                },
            ),
        )
        assertEquals(listOf(pendingTex), queried)
        assertFalse(cache.isDirty)

        // Predictive warmup finishes pendingTex -> bound in place without rebuilding.
        assertFalse(
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, _ ->
                    if (id == pendingTex) GlesResolvedTextureBinding(glId = 88) else null
                },
            ),
        )
        assertFalse(cache.isDirty)
        assertEquals(88, buckets.opaque.first { it.localId == 1L }.textureGlId)
        assertEquals(77, buckets.opaque.first { it.localId == 2L }.textureGlId)
    }

    @Test
    fun occlusionSlotSupportsIncrementalRebindReplacementEvictionAndReferenceCounting() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val occUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 77L,
                        mesh = "standalone_ao_mesh",
                        isPbr = true,
                        occlusionTextureId = occUuid,
                    ),
                )
            }
        assertEquals(0, buckets.opaque.single().occlusionTexGlId)
        assertFalse(buckets.opaque.single().hasOcclusionMap)
        assertFalse(buckets.opaque.single().occlusionTexFlipY)

        // Late-arriving occlusion upload binds in place without invalidating the retained cache.
        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == occUuid && slot == GlesTextureSlot.OCCLUSION) {
                        GlesResolvedTextureBinding(glId = 410, isTopDown = true)
                    } else {
                        null
                    }
                },
            )
        assertFalse(requiresRebuild)
        assertFalse(cache.isDirty)
        val boundItem = buckets.opaque.single()
        assertEquals(410, boundItem.occlusionTexGlId)
        assertTrue(boundItem.hasOcclusionMap)
        assertTrue(boundItem.occlusionTexFlipY)
        assertTrue(cache.isTextureReferenced(410))

        // Preview-mip promotion replaces occlusion GL ID and updates refcounts in place.
        cache.onBeforeDestroyTexture(oldGlId = 410, replacementGlId = 411, whiteTextureId = WHITE_TEX, replacementFlipY = false)
        assertFalse(cache.isDirty)
        assertFalse(cache.isTextureReferenced(410))
        assertTrue(cache.isTextureReferenced(411))
        val promotedItem = buckets.opaque.single()
        assertEquals(411, promotedItem.occlusionTexGlId)
        assertTrue(promotedItem.hasOcclusionMap)
        assertFalse(promotedItem.occlusionTexFlipY)

        // Eviction clears occlusion GL ID, flag, flip-Y, and refcount, and invalidates the cache.
        cache.onBeforeDestroyTexture(oldGlId = 411, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        assertFalse(cache.isTextureReferenced(411))
        val evictedItem = buckets.opaque.single()
        assertEquals(0, evictedItem.occlusionTexGlId)
        assertFalse(evictedItem.hasOcclusionMap)
        assertFalse(evictedItem.occlusionTexFlipY)

        // Explicit uploadedIds filtering in applyUploadedTexturesToDrawItems also binds OCCLUSION.
        val items = mutableListOf(evictedItem)
        val rebindRes =
            applyUploadedTexturesToDrawItems(
                items = items,
                uploadedIds = setOf(occUuid),
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == occUuid && slot == GlesTextureSlot.OCCLUSION) {
                        GlesResolvedTextureBinding(glId = 412, isTopDown = true)
                    } else {
                        null
                    }
                },
            )
        assertEquals(1, rebindRes.updatedCount)
        assertEquals(412, items.single().occlusionTexGlId)
        assertTrue(items.single().hasOcclusionMap)
        assertTrue(items.single().occlusionTexFlipY)
    }

    @Test
    fun specularSlotSupportsIncrementalRebindReplacementEvictionAndReferenceCounting() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val specUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 88L,
                        mesh = "gltf_specular_mesh",
                        isPbr = true,
                        specularTextureId = specUuid,
                        pendingSpecularChannelMask = SpecularChannelMode.MASK_RGBA,
                    ),
                )
            }
        assertEquals(0, buckets.opaque.single().specularTexGlId)
        assertFalse(buckets.opaque.single().hasSpecularMap)
        assertFalse(buckets.opaque.single().specularTexFlipY)
        assertFalse(buckets.opaque.single().specularTexIsSrgb)
        assertEquals(SpecularChannelMode.MASK_NONE, buckets.opaque.single().specularChannelMask, 1e-6f)

        // Late-arriving specular upload binds in place without invalidating the retained cache.
        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == specUuid && slot == GlesTextureSlot.SPECULAR) {
                        GlesResolvedTextureBinding(glId = 510, isTopDown = true, isSrgb = true)
                    } else {
                        null
                    }
                },
            )
        assertFalse(requiresRebuild)
        assertFalse(cache.isDirty)
        val boundItem = buckets.opaque.single()
        assertEquals(510, boundItem.specularTexGlId)
        assertTrue(boundItem.hasSpecularMap)
        assertTrue(boundItem.specularTexFlipY)
        assertTrue(boundItem.specularTexIsSrgb)
        assertEquals(SpecularChannelMode.MASK_RGBA, boundItem.specularChannelMask, 1e-6f)
        assertTrue(cache.isTextureReferenced(510))

        // Preview-mip promotion replaces specular GL ID, flip-Y, sRGB flag, and refcounts in place.
        cache.onBeforeDestroyTexture(
            oldGlId = 510,
            replacementGlId = 511,
            whiteTextureId = WHITE_TEX,
            replacementFlipY = false,
            replacementIsSrgb = false,
        )
        assertFalse(cache.isDirty)
        assertFalse(cache.isTextureReferenced(510))
        assertTrue(cache.isTextureReferenced(511))
        val promotedItem = buckets.opaque.single()
        assertEquals(511, promotedItem.specularTexGlId)
        assertTrue(promotedItem.hasSpecularMap)
        assertFalse(promotedItem.specularTexFlipY)
        assertFalse(promotedItem.specularTexIsSrgb)
        assertEquals(SpecularChannelMode.MASK_RGBA, promotedItem.specularChannelMask, 1e-6f)

        // Eviction clears specular GL ID, flag, flip-Y, sRGB flag, channel mask, and refcount, and invalidates the cache.
        cache.onBeforeDestroyTexture(oldGlId = 511, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        assertFalse(cache.isTextureReferenced(511))
        val evictedItem = buckets.opaque.single()
        assertEquals(0, evictedItem.specularTexGlId)
        assertFalse(evictedItem.hasSpecularMap)
        assertFalse(evictedItem.specularTexFlipY)
        assertFalse(evictedItem.specularTexIsSrgb)
        assertEquals(SpecularChannelMode.MASK_NONE, evictedItem.specularChannelMask, 1e-6f)

        // Explicit uploadedIds filtering in applyUploadedTexturesToDrawItems also binds SPECULAR and restores mask.
        val items = mutableListOf(evictedItem)
        val rebindRes =
            applyUploadedTexturesToDrawItems(
                items = items,
                uploadedIds = setOf(specUuid),
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == specUuid && slot == GlesTextureSlot.SPECULAR) {
                        GlesResolvedTextureBinding(glId = 512, isTopDown = true, isSrgb = true)
                    } else {
                        null
                    }
                },
            )
        assertFalse(rebindRes.requiresFullRebuild)
        assertEquals(1, rebindRes.updatedCount)
        assertEquals(512, items.single().specularTexGlId)
        assertTrue(items.single().hasSpecularMap)
        assertTrue(items.single().specularTexFlipY)
        assertTrue(items.single().specularTexIsSrgb)
        assertEquals(SpecularChannelMode.MASK_RGBA, items.single().specularChannelMask, 1e-6f)
    }

    @Test
    fun specularRebindRestoresPendingChannelMaskForAlphaRgbAndPackedRgbaModes() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val alphaSpecUuid = UUID.randomUUID()
        val rgbSpecUuid = UUID.randomUUID()
        val packedSpecUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 101L,
                        mesh = "alpha_only_spec",
                        isPbr = true,
                        specularTextureId = alphaSpecUuid,
                        specularChannelMask = SpecularChannelMode.MASK_NONE,
                        pendingSpecularChannelMask = SpecularChannelMode.MASK_ALPHA,
                    ),
                    drawItem(
                        localId = 102L,
                        mesh = "rgb_only_spec",
                        isPbr = true,
                        specularTextureId = rgbSpecUuid,
                        specularChannelMask = SpecularChannelMode.MASK_NONE,
                        pendingSpecularChannelMask = SpecularChannelMode.MASK_RGB,
                    ),
                    drawItem(
                        localId = 103L,
                        mesh = "packed_rgba_spec",
                        isPbr = true,
                        specularTextureId = packedSpecUuid,
                        specularChannelMask = SpecularChannelMode.MASK_NONE,
                        pendingSpecularChannelMask = SpecularChannelMode.MASK_RGBA,
                    ),
                )
            }

        val bindings =
            mapOf(
                alphaSpecUuid to GlesResolvedTextureBinding(glId = 601, isTopDown = false, isSrgb = false),
                rgbSpecUuid to GlesResolvedTextureBinding(glId = 602, isTopDown = true, isSrgb = true),
                packedSpecUuid to GlesResolvedTextureBinding(glId = 603, isTopDown = false, isSrgb = true),
            )
        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (slot == GlesTextureSlot.SPECULAR) bindings[id] else null
                },
            )

        assertFalse("Pending specular maps with valid pending masks must bind in place", requiresRebuild)
        assertFalse(cache.isDirty)

        val alphaItem = buckets.opaque.first { it.localId == 101L }
        assertEquals(601, alphaItem.specularTexGlId)
        assertTrue(alphaItem.hasSpecularMap)
        assertEquals(SpecularChannelMode.MASK_ALPHA, alphaItem.specularChannelMask, 1e-6f)

        val rgbItem = buckets.opaque.first { it.localId == 102L }
        assertEquals(602, rgbItem.specularTexGlId)
        assertTrue(rgbItem.hasSpecularMap)
        assertEquals(SpecularChannelMode.MASK_RGB, rgbItem.specularChannelMask, 1e-6f)

        val packedItem = buckets.opaque.first { it.localId == 103L }
        assertEquals(603, packedItem.specularTexGlId)
        assertTrue(packedItem.hasSpecularMap)
        assertEquals(SpecularChannelMode.MASK_RGBA, packedItem.specularChannelMask, 1e-6f)

        // Preview-mip promotion when specularChannelMask is already non-zero rebinds in place without rebuild.
        val promotedItems = mutableListOf(alphaItem)
        val promoResult =
            applyUploadedTexturesToDrawItems(
                items = promotedItems,
                uploadedIds = setOf(alphaSpecUuid),
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == alphaSpecUuid && slot == GlesTextureSlot.SPECULAR) {
                        GlesResolvedTextureBinding(glId = 611, isTopDown = true, isSrgb = false)
                    } else {
                        null
                    }
                },
            )
        assertFalse(promoResult.requiresFullRebuild)
        assertEquals(1, promoResult.updatedCount)
        assertEquals(611, promotedItems.single().specularTexGlId)
        assertEquals(SpecularChannelMode.MASK_ALPHA, promotedItems.single().specularChannelMask, 1e-6f)
    }

    @Test
    fun specularRebindRequestsFullRebuildWhenPendingChannelMaskIsUnset() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val specUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 104L,
                        mesh = "unset_mask_spec",
                        isPbr = true,
                        specularTextureId = specUuid,
                        specularChannelMask = SpecularChannelMode.MASK_NONE,
                        pendingSpecularChannelMask = SpecularChannelMode.MASK_NONE,
                    ),
                )
            }

        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot ->
                    if (id == specUuid && slot == GlesTextureSlot.SPECULAR) {
                        GlesResolvedTextureBinding(glId = 701, isTopDown = false, isSrgb = true)
                    } else {
                        null
                    }
                },
            )
        assertTrue("Unset pending specular mask must trigger full rebuild instead of binding zero mask", requiresRebuild)
        val item = buckets.opaque.single()
        assertEquals(0, item.specularTexGlId)
        assertFalse(item.hasSpecularMap)
        assertEquals(SpecularChannelMode.MASK_NONE, item.specularChannelMask, 1e-6f)
        assertFalse(cache.isTextureReferenced(701))
    }

    @Test
    fun extendedPbrUuidsAreTrackedAndReboundWithoutBaseTextureUuids() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val clearcoatUuid = UUID.randomUUID()
        val clearcoatNormalUuid = UUID.randomUUID()
        val sheenUuid = UUID.randomUUID()
        val anisotropyUuid = UUID.randomUUID()
        val unrelatedUuid = UUID.randomUUID()

        val buckets =
            cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
                listOf(
                    drawItem(
                        localId = 201L,
                        mesh = "extended_pbr_only_uuids",
                        isPbr = true,
                        clearcoatTextureId = clearcoatUuid,
                        clearcoatNormalTextureId = clearcoatNormalUuid,
                        sheenTextureId = sheenUuid,
                        anisotropyTextureId = anisotropyUuid,
                        clearcoatChannelMask = ClearcoatChannelMask.NONE,
                        pendingClearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
                        sheenChannelMask = SheenChannelMask.NONE,
                        pendingSheenChannelMask = SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS,
                    ),
                )
            }

        assertTrue(cache.isTextureUuidReferenced(clearcoatUuid))
        assertTrue(cache.isTextureUuidReferenced(clearcoatNormalUuid))
        assertTrue(cache.isTextureUuidReferenced(sheenUuid))
        assertTrue(cache.isTextureUuidReferenced(anisotropyUuid))
        assertFalse(cache.isTextureUuidReferenced(unrelatedUuid))

        val bindings =
            mapOf(
                (clearcoatUuid to GlesTextureSlot.CLEARCOAT) to
                    GlesResolvedTextureBinding(glId = 801, isTopDown = true),
                (clearcoatNormalUuid to GlesTextureSlot.CLEARCOAT_NORMAL) to
                    GlesResolvedTextureBinding(glId = 802, isTopDown = false),
                (sheenUuid to GlesTextureSlot.SHEEN) to
                    GlesResolvedTextureBinding(glId = 803, isTopDown = true, isSrgb = true),
                (anisotropyUuid to GlesTextureSlot.ANISOTROPY) to
                    GlesResolvedTextureBinding(glId = 804, isTopDown = true),
            )

        val requiresRebuild =
            cache.rebindPendingResidentTextures(
                whiteTextureId = WHITE_TEX,
                resolveBinding = { id, slot -> bindings[id to slot] },
            )
        assertFalse("Pending extended PBR maps must bind in place without full rebuild", requiresRebuild)
        assertFalse(cache.isDirty)

        val boundItem = buckets.opaque.single()
        assertEquals(801, boundItem.clearcoatTexGlId)
        assertTrue(boundItem.hasClearcoatMap)
        assertTrue(boundItem.clearcoatTexFlipY)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, boundItem.clearcoatChannelMask, 1e-6f)
        assertEquals(802, boundItem.clearcoatNormalTexGlId)
        assertTrue(boundItem.hasClearcoatNormalMap)
        assertFalse(boundItem.clearcoatNormalTexFlipY)
        assertEquals(803, boundItem.sheenTexGlId)
        assertTrue(boundItem.hasSheenMap)
        assertTrue(boundItem.sheenTexFlipY)
        assertTrue(boundItem.sheenTexIsSrgb)
        assertEquals(SheenChannelMask.SHEEN_COLOR_AND_ROUGHNESS, boundItem.sheenChannelMask, 1e-6f)
        assertEquals(804, boundItem.anisotropyTexGlId)
        assertTrue(boundItem.hasAnisotropyMap)
        assertTrue(boundItem.anisotropyTexFlipY)

        assertTrue(cache.isTextureReferenced(801))
        assertTrue(cache.isTextureReferenced(802))
        assertTrue(cache.isTextureReferenced(803))
        assertTrue(cache.isTextureReferenced(804))

        // Subsequent promotion and eviction work on the incrementally bound extended PBR handles.
        cache.onBeforeDestroyTexture(
            oldGlId = 803,
            replacementGlId = 903,
            whiteTextureId = WHITE_TEX,
            replacementFlipY = false,
            replacementIsSrgb = false,
        )
        assertFalse(cache.isDirty)
        assertFalse(cache.isTextureReferenced(803))
        assertTrue(cache.isTextureReferenced(903))
        assertEquals(903, buckets.opaque.single().sheenTexGlId)
        assertFalse(buckets.opaque.single().sheenTexFlipY)
        assertFalse(buckets.opaque.single().sheenTexIsSrgb)

        cache.onBeforeDestroyTexture(oldGlId = 903, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        assertFalse(cache.isTextureReferenced(903))
        assertEquals(0, buckets.opaque.single().sheenTexGlId)
        assertFalse(buckets.opaque.single().hasSheenMap)
        assertEquals(SheenChannelMask.NONE, buckets.opaque.single().sheenChannelMask, 1e-6f)
    }

    @Test
    fun singleExtendedPbrUuidTriggersRebindPendingResidentTexturesForEachSlot() {
        val clearcoatUuid = UUID.randomUUID()
        val clearcoatNormalUuid = UUID.randomUUID()
        val sheenUuid = UUID.randomUUID()
        val anisotropyUuid = UUID.randomUUID()

        val cases =
            listOf(
                Triple(
                    drawItem(
                        localId = 1L,
                        mesh = "only_clearcoat",
                        isPbr = true,
                        clearcoatTextureId = clearcoatUuid,
                        pendingClearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT,
                    ),
                    clearcoatUuid to GlesTextureSlot.CLEARCOAT,
                    { item: GlesDrawItem<String> -> item.clearcoatTexGlId },
                ),
                Triple(
                    drawItem(
                        localId = 2L,
                        mesh = "only_clearcoat_normal",
                        isPbr = true,
                        clearcoatNormalTextureId = clearcoatNormalUuid,
                    ),
                    clearcoatNormalUuid to GlesTextureSlot.CLEARCOAT_NORMAL,
                    { item: GlesDrawItem<String> -> item.clearcoatNormalTexGlId },
                ),
                Triple(
                    drawItem(
                        localId = 3L,
                        mesh = "only_sheen",
                        isPbr = true,
                        sheenTextureId = sheenUuid,
                        pendingSheenChannelMask = SheenChannelMask.SHEEN_COLOR,
                    ),
                    sheenUuid to GlesTextureSlot.SHEEN,
                    { item: GlesDrawItem<String> -> item.sheenTexGlId },
                ),
                Triple(
                    drawItem(
                        localId = 4L,
                        mesh = "only_anisotropy",
                        isPbr = true,
                        anisotropyTextureId = anisotropyUuid,
                    ),
                    anisotropyUuid to GlesTextureSlot.ANISOTROPY,
                    { item: GlesDrawItem<String> -> item.anisotropyTexGlId },
                ),
            )

        for ((index, testCase) in cases.withIndex()) {
            val (item, expectedKey, glIdSelector) = testCase
            val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
            val buckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) { listOf(item) }
            assertTrue("UUID for ${expectedKey.second} must be referenced", cache.isTextureUuidReferenced(expectedKey.first))
            val boundGlId = 950 + index
            val requiresRebuild =
                cache.rebindPendingResidentTextures(
                    whiteTextureId = WHITE_TEX,
                    resolveBinding = { id, slot ->
                        if (id == expectedKey.first && slot == expectedKey.second) {
                            GlesResolvedTextureBinding(glId = boundGlId)
                        } else {
                            null
                        }
                    },
                )
            assertFalse("In-place rebind for ${expectedKey.second} must not require full rebuild", requiresRebuild)
            assertEquals(boundGlId, glIdSelector(buckets.opaque.single()))
            assertTrue(cache.isTextureReferenced(boundGlId))
        }
    }

    companion object {
        private const val WHITE_TEX = 1
    }
}
