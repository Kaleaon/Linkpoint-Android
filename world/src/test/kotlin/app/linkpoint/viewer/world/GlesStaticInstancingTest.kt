package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesOpaqueBatchScratch
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesResolvedTextureBinding
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesShadowBatchScratch
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.filterDrawItemsForMainPass
import app.linkpoint.viewer.world.gles.filterOpaqueDrawItemsForReflectionPass
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowPrograms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM behavioral unit tests for ES 3.0 UBO transform-palette static instancing across
 * [GlesDrawListPlanner], [GlesShaderCatalog], [GlesUniformBuffers], [GlesShaderLibrary], and
 * [RetainedGlesDrawCache].
 */
class GlesStaticInstancingTest {
    private val dummyBones = FloatArray(16)

    private fun translationMatrix(tx: Float, ty: Float = 0f, tz: Float = 0f): FloatArray = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        tx, ty, tz, 1f,
    )

    private fun staticItem(
        id: Long,
        mesh: String = "box_mesh",
        modelMatrix: FloatArray = translationMatrix(id.toFloat()),
        textureGlId: Int = 10,
        colorR: Float = 1f,
        colorG: Float = 1f,
        colorB: Float = 1f,
        colorA: Float = 1f,
        repeatU: Float = 1f,
        repeatV: Float = 1f,
        offsetU: Float = 0f,
        offsetV: Float = 0f,
        cosRot: Float = 1f,
        sinRot: Float = 0f,
        alphaCutoff: Float = 0f,
        glow: Float = 0f,
        fullbright: Boolean = false,
        isTransparent: Boolean = false,
        isRigged: Boolean = false,
        boneMatrices: FloatArray? = null,
        boneCount: Int = if (boneMatrices != null) 1 else 0,
        distSq: Float = 9f,
        doubleSided: Boolean = false,
        isPbr: Boolean = false,
        metallic: Float = 0f,
        roughness: Float = 0.85f,
        baseKhr: TextureTransform? = null,
        textureFlipY: Boolean = false,
        textureIsSrgb: Boolean = true,
        textureAnim: TextureAnimParams? = null,
        isSilhouette: Boolean = false,
        diffuseTextureId: UUID? = null,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = id,
        mesh = mesh,
        modelMatrix = modelMatrix,
        textureGlId = textureGlId,
        colorR = colorR,
        colorG = colorG,
        colorB = colorB,
        colorA = colorA,
        repeatU = repeatU,
        repeatV = repeatV,
        offsetU = offsetU,
        offsetV = offsetV,
        cosRot = cosRot,
        sinRot = sinRot,
        alphaCutoff = alphaCutoff,
        glow = glow,
        fullbright = fullbright,
        isTransparent = isTransparent,
        isRigged = isRigged,
        boneMatrices = boneMatrices,
        boneCount = boneCount,
        distSq = distSq,
        doubleSided = doubleSided,
        isPbr = isPbr,
        metallic = metallic,
        roughness = roughness,
        baseKhr = baseKhr,
        textureFlipY = textureFlipY,
        textureIsSrgb = textureIsSrgb,
        textureAnim = textureAnim,
        isSilhouette = isSilhouette,
        diffuseTextureId = diffuseTextureId,
    )

    @Test
    fun colorBatchingGroupsTwoToSixtyFourMatchingItemsAndSplitsAboveSixtyFour() {
        // 2 matching items -> 1 instanced batch of 2.
        val pair = listOf(staticItem(1), staticItem(2))
        val pairBatches = GlesDrawListPlanner.planDrawLists(pair).opaqueBatches
        assertEquals(1, pairBatches.size)
        assertTrue(pairBatches[0].isInstanced)
        assertEquals(2, pairBatches[0].instanceCount)
        assertEquals(GlesShaderProgramId.PRIM_LIT, pairBatches[0].programId)

        // 64 matching items -> 1 instanced batch of 64.
        val exactCap = (1L..64L).map { staticItem(it) }
        val capBatches = GlesDrawListPlanner.planDrawLists(exactCap).opaqueBatches
        assertEquals(1, capBatches.size)
        assertTrue(capBatches[0].isInstanced)
        assertEquals(64, capBatches[0].instanceCount)

        // 65 matching items -> 1 instanced batch of 64 + 1 unbatched singleton.
        val overCapByOne = (1L..65L).map { staticItem(it) }
        val overCapBatches = GlesDrawListPlanner.planDrawLists(overCapByOne).opaqueBatches
        assertEquals(2, overCapBatches.size)
        assertTrue(overCapBatches[0].isInstanced)
        assertEquals(64, overCapBatches[0].instanceCount)
        assertFalse(overCapBatches[1].isInstanced)
        assertEquals(1, overCapBatches[1].instanceCount)

        // 130 matching items -> 64 + 64 + 2 (all 3 instanced).
        val large = (1L..130L).map { staticItem(it) }
        val largeBatches = GlesDrawListPlanner.planDrawLists(large).opaqueBatches
        assertEquals(listOf(64, 64, 2), largeBatches.map { it.instanceCount })
        assertTrue(largeBatches.all { it.isInstanced })
    }

    @Test
    fun colorBatchingGroupsDistinctRgbaColorsAcrossLitAndUnlitItems() {
        val litItems = listOf(
            staticItem(1, colorR = 1f, colorG = 0.2f, colorB = 0.3f, colorA = 1f),
            staticItem(2, colorR = 0.4f, colorG = 0.8f, colorB = 0.5f, colorA = 0.9f),
            staticItem(3, colorR = 0.2f, colorG = 0.5f, colorB = 0.9f, colorA = 0.75f),
        )
        val litBatches = GlesDrawListPlanner.planDrawLists(litItems).opaqueBatches
        assertEquals(1, litBatches.size)
        assertTrue("Distinct-color lit items with matching materials must batch together", litBatches[0].isInstanced)
        assertEquals(3, litBatches[0].instanceCount)
        assertEquals(GlesShaderProgramId.PRIM_LIT, litBatches[0].programId)

        val unlitItems = listOf(
            staticItem(4, fullbright = true, colorR = 0.9f, colorG = 0.1f, colorB = 0.2f, colorA = 1f),
            staticItem(5, fullbright = true, colorR = 0.1f, colorG = 0.9f, colorB = 0.3f, colorA = 1f),
        )
        val unlitBatches = GlesDrawListPlanner.planDrawLists(unlitItems).opaqueBatches
        assertEquals(1, unlitBatches.size)
        assertTrue("Distinct-color unlit items with matching materials must batch together", unlitBatches[0].isInstanced)
        assertEquals(2, unlitBatches[0].instanceCount)
        assertEquals(GlesShaderProgramId.PRIM_UNLIT, unlitBatches[0].programId)
    }

    @Test
    fun colorBatchingKeepsSingletonsAndMismatchedMaterialUvOrCullStateUnbatched() {
        val base = staticItem(1)
        val variants = listOf(
            base,
            staticItem(2, mesh = "cylinder_mesh"),
            staticItem(4, repeatU = 2f),
            staticItem(5, offsetV = 0.25f),
            staticItem(6, cosRot = 0f, sinRot = 1f),
            staticItem(7, doubleSided = true),
            staticItem(8, textureGlId = 20),
            staticItem(9, textureFlipY = true),
            staticItem(10, textureIsSrgb = false),
            staticItem(11, alphaCutoff = 0.5f),
            staticItem(12, glow = 0.3f),
            staticItem(13, fullbright = true),
            staticItem(14, isPbr = true, metallic = 0.8f),
            staticItem(15, baseKhr = TextureTransform(offsetU = 0.1f)),
            staticItem(16, isPbr = true).copy(ior = 1.8f),
            staticItem(17, isPbr = true).copy(specularFactor = 0.4f),
            staticItem(18, isPbr = true).copy(specularColorR = 0.5f),
        )

        val batches = GlesDrawListPlanner.planDrawLists(variants).opaqueBatches
        assertEquals(variants.size, batches.size)
        assertTrue("Every distinct material/UV/cull variant must stay unbatched", batches.none { it.isInstanced })
    }

    @Test
    fun colorBatchingExcludesRiggedSilhouetteTransparentAndAnimatedUvItems() {
        val anim = TextureAnimParams(
            mode = TextureAnimParams.ANIM_ON or TextureAnimParams.SMOOTH or TextureAnimParams.LOOP,
            face = TextureAnimParams.ALL_SIDES,
            sizeX = 1,
            sizeY = 1,
            start = 0f,
            length = 1f,
            rate = 1f,
        )
        val items = listOf(
            // Eligible matching static lit pair
            staticItem(1, mesh = "tree"),
            staticItem(2, mesh = "tree"),
            // Eligible matching static unlit pair
            staticItem(3, mesh = "sign", fullbright = true),
            staticItem(4, mesh = "sign", fullbright = true),
            // Excluded: rigged pair
            staticItem(5, mesh = "avatar", isRigged = true, boneMatrices = dummyBones),
            staticItem(6, mesh = "avatar", isRigged = true, boneMatrices = dummyBones),
            // Excluded: silhouette pair
            staticItem(7, mesh = "sil", isSilhouette = true),
            staticItem(8, mesh = "sil", isSilhouette = true),
            // Excluded: animated-UV pair
            staticItem(9, mesh = "water_scroll", textureAnim = anim),
            staticItem(10, mesh = "water_scroll", textureAnim = anim),
            // Excluded: transparent pair (goes to transparent bucket)
            staticItem(11, mesh = "glass", isTransparent = true, colorA = 0.5f),
            staticItem(12, mesh = "glass", isTransparent = true, colorA = 0.5f),
        )

        for (i in 4 until items.size) {
            assertFalse("Item ${items[i].localId} must be ineligible for static instancing", GlesDrawListPlanner.isEligibleForStaticInstancing(items[i]))
        }

        val buckets = GlesDrawListPlanner.planDrawLists(items)
        assertEquals(2, buckets.transparent.size)

        val instancedBatches = buckets.opaqueBatches.filter { it.isInstanced }
        assertEquals(2, instancedBatches.size)
        assertEquals(GlesShaderProgramId.PRIM_LIT, instancedBatches[0].programId)
        assertEquals(2, instancedBatches[0].instanceCount)
        assertEquals(GlesShaderProgramId.PRIM_UNLIT, instancedBatches[1].programId)
        assertEquals(2, instancedBatches[1].instanceCount)

        // Rigged (2) + silhouette (2) + animated-UV (2) = 6 unbatched singletons.
        val unbatched = buckets.opaqueBatches.filter { !it.isInstanced }
        assertEquals(6, unbatched.size)
    }

    @Test
    fun colorBatchingPreservesCoarseFrontToBackDepthBuckets() {
        val items = listOf(
            staticItem(1, mesh = "pillar", distSq = 4f), // depth bucket 0 (<8m)
            staticItem(2, mesh = "pillar", distSq = 16f), // depth bucket 0 (<8m)
            staticItem(3, mesh = "pillar", distSq = 400f), // depth bucket 2 (16..32m)
            staticItem(4, mesh = "pillar", distSq = 500f), // depth bucket 2 (16..32m)
        )

        val batches = GlesDrawListPlanner.planDrawLists(items).opaqueBatches
        assertEquals(2, batches.size)
        assertEquals(listOf(1L, 2L), batches[0].items.map { it.localId })
        assertEquals(listOf(3L, 4L), batches[1].items.map { it.localId })
    }

    @Test
    fun retainedDrawCacheKeepsOpaqueBatchesSynchronizedAcrossPatchAndTextureRebind() {
        val cache = RetainedGlesDrawCache<String>()
        val texId = UUID.randomUUID()
        val initial = listOf(
            staticItem(1, mesh = "crate", textureGlId = 1, diffuseTextureId = texId),
            staticItem(2, mesh = "crate", textureGlId = 1, diffuseTextureId = texId),
        )
        val built = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { initial }
        assertEquals(1, built.opaqueBatches.size)
        assertTrue(built.opaqueBatches[0].isInstanced)

        // Patch object 2 to a different color tint -> stays in 1 instanced batch with updated per-instance color.
        assertTrue(
            cache.replaceObjectItems(
                localId = 2L,
                newItems = listOf(staticItem(2, mesh = "crate", textureGlId = 1, colorR = 0.25f, diffuseTextureId = texId)),
            ),
        )
        val afterColorPatch = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { error("Expected cache hit") }
        assertEquals(1, afterColorPatch.opaqueBatches.size)
        assertTrue(afterColorPatch.opaqueBatches[0].isInstanced)
        assertEquals(0.25f, afterColorPatch.opaqueBatches[0].items.first { it.localId == 2L }.colorR, 0f)

        // Patch object 2 to a different UV repeat -> batch must split into 2 singletons.
        assertTrue(
            cache.replaceObjectItems(
                localId = 2L,
                newItems = listOf(staticItem(2, mesh = "crate", textureGlId = 1, repeatU = 2f, diffuseTextureId = texId)),
            ),
        )
        val afterPatch = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { error("Expected cache hit") }
        assertEquals(2, afterPatch.opaqueBatches.size)
        assertTrue(afterPatch.opaqueBatches.none { it.isInstanced })

        // Patch object 2 back to matching UV repeat, then incrementally rebind diffuse texture.
        assertTrue(
            cache.replaceObjectItems(
                localId = 2L,
                newItems = listOf(staticItem(2, mesh = "crate", textureGlId = 1, diffuseTextureId = texId)),
            ),
        )
        val requiresRebuild = cache.rebindPendingResidentTextures(
            whiteTextureId = 1,
            resolveBinding = { _, _ -> GlesResolvedTextureBinding(glId = 77, isSrgb = true) },
        )
        assertFalse(requiresRebuild)
        val afterRebind = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { error("Expected cache hit") }
        assertEquals(1, afterRebind.opaqueBatches.size)
        assertTrue(afterRebind.opaqueBatches[0].isInstanced)
        assertEquals(77, afterRebind.opaqueBatches[0].representative.textureGlId)
    }

    @Test
    fun retainedDrawCacheRefreshesOpaqueBatchesOnBeforeDestroyTexture() {
        val cache = RetainedGlesDrawCache<String>()
        val texId = UUID.randomUUID()
        val initial = listOf(
            staticItem(1, mesh = "crate", textureGlId = 42, diffuseTextureId = texId),
            staticItem(2, mesh = "crate", textureGlId = 42, diffuseTextureId = texId),
        )
        val built = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { initial }
        assertEquals(1, built.opaqueBatches.size)
        assertTrue(built.opaqueBatches[0].isInstanced)
        assertEquals(42, built.opaqueBatches[0].representative.textureGlId)

        // Preview-mip promotion / media replacement must rebind opaqueBatches in place without invalidating.
        cache.onBeforeDestroyTexture(
            oldGlId = 42,
            replacementGlId = 99,
            whiteTextureId = 1,
            replacementFlipY = true,
            replacementIsSrgb = true,
        )
        val afterPromotion = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = false,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
        ) { error("Expected cache hit after non-null replacement") }
        assertEquals(1, afterPromotion.opaqueBatches.size)
        assertTrue(afterPromotion.opaqueBatches[0].isInstanced)
        assertEquals(listOf(99, 99), afterPromotion.opaqueBatches[0].items.map { it.textureGlId })
        assertEquals(listOf(true, true), afterPromotion.opaqueBatches[0].items.map { it.textureFlipY })
        assertEquals(listOf(true, true), afterPromotion.opaqueBatches[0].items.map { it.textureIsSrgb })

        // Eviction (null replacement) must immediately drop the destroyed handle from opaqueBatches and mark dirty.
        cache.onBeforeDestroyTexture(
            oldGlId = 99,
            replacementGlId = null,
            whiteTextureId = 1,
        )
        assertEquals(1, afterPromotion.opaqueBatches.size)
        assertEquals(listOf(1, 1), afterPromotion.opaqueBatches[0].items.map { it.textureGlId })
        assertEquals(listOf(false, false), afterPromotion.opaqueBatches[0].items.map { it.textureFlipY })
    }

    @Test
    fun shadowBatchingGroupsUnmaskedByMeshAndCullAndSeparatesMaskedMaterialState() {
        val casters = listOf(
            // Unmasked static casters with different diffuse textures & colors still batch by (mesh, doubleSided)
            staticItem(1, mesh = "rock", textureGlId = 10, colorR = 1f, doubleSided = false),
            staticItem(2, mesh = "rock", textureGlId = 20, colorR = 0.3f, doubleSided = false),
            staticItem(3, mesh = "rock", textureGlId = 10, doubleSided = true),
            // Masked static casters matching texture/UV/cutoff batch together; mismatched cutoff stays separate
            staticItem(4, mesh = "leaf", alphaCutoff = 0.5f, textureGlId = 30),
            staticItem(5, mesh = "leaf", alphaCutoff = 0.5f, textureGlId = 30),
            staticItem(6, mesh = "leaf", alphaCutoff = 0.8f, textureGlId = 30),
            // Rigged caster stays unbatched
            staticItem(7, mesh = "avatar", isRigged = true, boneMatrices = dummyBones),
        )

        val scratch = GlesShadowBatchScratch<String>()
        GlesDrawListPlanner.planShadowInstanceBatchesInto(
            shadowCasters = casters,
            scratch = scratch,
        )
        val batches = scratch.batches
        assertEquals(5, batches.size)
        // Batch 0: rocks 1 & 2 (SHADOW_DEPTH, instanced)
        assertEquals(GlesShaderProgramId.SHADOW_DEPTH, batches[0].programId)
        assertEquals(listOf(1L, 2L), batches[0].items.map { it.localId })
        assertTrue(batches[0].isInstanced)
        // Batch 1: double-sided rock 3 (singleton)
        assertEquals(GlesShaderProgramId.SHADOW_DEPTH, batches[1].programId)
        assertFalse(batches[1].isInstanced)
        // Batch 2: leaves 4 & 5 (SHADOW_DEPTH_MASKED, instanced)
        assertEquals(GlesShaderProgramId.SHADOW_DEPTH_MASKED, batches[2].programId)
        assertEquals(listOf(4L, 5L), batches[2].items.map { it.localId })
        assertTrue(batches[2].isInstanced)
        // Batch 3: leaf 6 with different alphaCutoff (singleton)
        assertEquals(GlesShaderProgramId.SHADOW_DEPTH_MASKED, batches[3].programId)
        assertFalse(batches[3].isInstanced)
        // Batch 4: rigged avatar (SHADOW_RIGGED, singleton)
        assertEquals(GlesShaderProgramId.SHADOW_RIGGED, batches[4].programId)
        assertFalse(batches[4].isInstanced)

        // Chunking at 64 in shadow pass as well
        val manyRocks = (1L..70L).map { staticItem(it, mesh = "rock") }
        val shadowChunked = GlesDrawListPlanner.planShadowInstanceBatches(manyRocks)
        assertEquals(listOf(64, 6), shadowChunked.map { it.instanceCount })
        assertTrue(shadowChunked.all { it.isInstanced })
    }

    @Test
    fun shaderCatalogProvidesAllFourInstancedEs3VariantsWithCanonicalAttributesAndUbo() {
        val expectedInstancedIds = setOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        )
        assertEquals(expectedInstancedIds, GlesShaderCatalog.INSTANCED_PROGRAM_IDS.toSet())

        val colorInstancedIds = setOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.PRIM_UNLIT,
        )

        for (id in GlesShaderProgramId.entries) {
            val pair = GlesShaderCatalog.instancedShaderPair(id)
            if (id in expectedInstancedIds) {
                assertTrue("${id.name} must support instancing", GlesShaderCatalog.supportsInstancing(id))
                assertNotNull("${id.name} must return instanced ES 3.0 shader pair", pair)
                val p = pair!!
                assertEquals("gles30", p.glslVersionLabel)
                assertEquals("#version 300 es", p.vertexSource.lineSequence().first())
                assertEquals("#version 300 es", p.fragmentSource.lineSequence().first())
                assertTrue("${id.name} VS must declare InstanceUniforms", "layout(std140) uniform InstanceUniforms" in p.vertexSource)
                assertTrue(
                    "${id.name} VS must size uInstanceModels to MAX_INSTANCES_PER_BATCH",
                    "highp mat4 uInstanceModels[${GlesShaderCatalog.MAX_INSTANCES_PER_BATCH}]" in p.vertexSource,
                )
                assertTrue(
                    "${id.name} VS must size uInstanceColors to MAX_INSTANCES_PER_BATCH",
                    "highp vec4 uInstanceColors[${GlesShaderCatalog.MAX_INSTANCES_PER_BATCH}]" in p.vertexSource,
                )
                assertTrue("${id.name} VS must index gl_InstanceID", "uInstanceModels[gl_InstanceID]" in p.vertexSource)
                assertFalse("${id.name} instanced VS must not declare uniform mat4 uModel", "uniform mat4 uModel;" in p.vertexSource)

                // Preserve canonical attribute declarations.
                for (attr in GlesShaderCatalog.requiredAttributes(id)) {
                    assertTrue("${id.name} instanced VS missing canonical attribute $attr", attr in p.vertexSource)
                    assertTrue(
                        "${id.name} attribute $attr must have a valid canonical slot",
                        GlesShaderCatalog.canonicalAttribLocation(attr) >= 0,
                    )
                }

                if (id in colorInstancedIds) {
                    for (profile in GlesShaderProfile.entries) {
                        val profiled = requireNotNull(GlesShaderCatalog.instancedShaderPair(id, profile = profile))
                        assertTrue(
                            "${id.name} ($profile) VS must read uInstanceColors[gl_InstanceID]",
                            "vInstanceColor = uInstanceColors[gl_InstanceID];" in profiled.vertexSource,
                        )
                        assertTrue(
                            "${id.name} ($profile) VS must declare flat out vInstanceColor",
                            "flat out vec4 vInstanceColor;" in profiled.vertexSource,
                        )
                        assertTrue(
                            "${id.name} ($profile) FS must declare flat in vInstanceColor",
                            "flat in vec4 vInstanceColor;" in profiled.fragmentSource,
                        )
                        assertTrue(
                            "${id.name} ($profile) FS must multiply tex by vInstanceColor",
                            "vec4 base = tex * vInstanceColor;" in profiled.fragmentSource,
                        )
                        assertFalse(
                            "${id.name} ($profile) instanced FS must not declare uniform vec4 uColor",
                            "uniform vec4 uColor;" in profiled.fragmentSource,
                        )
                    }
                } else {
                    // Shadow instanced variants reuse the exact existing ES 3.0 fragment shader.
                    val baseEs3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
                    assertEquals(
                        "${id.name} instanced variant must reuse the exact ES 3.0 fragment shader",
                        baseEs3.fragmentSource,
                        p.fragmentSource,
                    )
                }
            } else {
                assertFalse("${id.name} must not report instancing support", GlesShaderCatalog.supportsInstancing(id))
                assertNull("${id.name} must return null instanced shader pair", pair)
            }
        }
    }

    @Test
    fun uniformBuffersInstancePaletteLayoutAndPackingStayWithinEs3Limits() {
        assertEquals(2, GlesShaderCatalog.UBO_INSTANCE_BINDING)
        assertEquals(64, GlesShaderCatalog.MAX_INSTANCES_PER_BATCH)
        assertEquals(1024, GlesShaderCatalog.INSTANCE_MODEL_FLOATS)
        assertEquals(256, GlesShaderCatalog.INSTANCE_COLOR_FLOATS)
        assertEquals(1280, GlesShaderCatalog.INSTANCE_UBO_FLOATS)
        assertEquals(5120, GlesShaderCatalog.INSTANCE_UBO_BYTES)
        assertTrue(
            "InstanceUniforms must fit within ES 3.0 minimum GL_MAX_UNIFORM_BLOCK_SIZE (16,384 bytes)",
            GlesShaderCatalog.INSTANCE_UBO_BYTES <= 16_384,
        )

        val items = (0 until 70).map { idx ->
            staticItem(
                id = idx.toLong(),
                modelMatrix = translationMatrix(idx.toFloat(), idx * 2f, idx * 3f),
                colorR = (idx % 10) * 0.1f,
                colorG = ((idx + 3) % 10) * 0.1f,
                colorB = ((idx + 7) % 10) * 0.1f,
                colorA = 0.5f + (idx % 5) * 0.1f,
            )
        }
        val out = FloatArray(GlesShaderCatalog.INSTANCE_UBO_FLOATS)
        val packed = GlesUniformBuffers.packInstances(items = items, out = out)
        assertEquals(64, packed)
        assertEquals(5120, GlesUniformBuffers.computeInstanceUploadByteCount(packed))
        val colorBase = GlesShaderCatalog.INSTANCE_MODEL_FLOATS
        for (i in 0 until 64) {
            assertEquals(i.toFloat(), out[i * 16 + 12], 0f)
            assertEquals(i * 2f, out[i * 16 + 13], 0f)
            assertEquals(i * 3f, out[i * 16 + 14], 0f)
            assertEquals(1f, out[i * 16 + 15], 0f)
            assertEquals((i % 10) * 0.1f, out[colorBase + i * 4], 0f)
            assertEquals(((i + 3) % 10) * 0.1f, out[colorBase + i * 4 + 1], 0f)
            assertEquals(((i + 7) % 10) * 0.1f, out[colorBase + i * 4 + 2], 0f)
            assertEquals(0.5f + (i % 5) * 0.1f, out[colorBase + i * 4 + 3], 0f)
        }

        // Partial batch packing must place colors at the std140 color array offset (float 1,024 / byte 4,096).
        val partialOut = FloatArray(GlesShaderCatalog.INSTANCE_UBO_FLOATS) { -1f }
        val partialPacked = GlesUniformBuffers.packInstances(items = items, startIndex = 5, count = 3, out = partialOut)
        assertEquals(3, partialPacked)
        assertEquals(4096 + 3 * 16, GlesUniformBuffers.computeInstanceUploadByteCount(partialPacked))
        assertEquals(0, GlesUniformBuffers.computeInstanceUploadByteCount(0))
        for (i in 0 until 3) {
            val srcIdx = 5 + i
            assertEquals(srcIdx.toFloat(), partialOut[i * 16 + 12], 0f)
            assertEquals((srcIdx % 10) * 0.1f, partialOut[colorBase + i * 4], 0f)
            assertEquals(((srcIdx + 3) % 10) * 0.1f, partialOut[colorBase + i * 4 + 1], 0f)
            assertEquals(((srcIdx + 7) % 10) * 0.1f, partialOut[colorBase + i * 4 + 2], 0f)
            assertEquals(0.5f + (srcIdx % 5) * 0.1f, partialOut[colorBase + i * 4 + 3], 0f)
        }

        val buffers = GlesUniformBuffers()
        assertFalse(buffers.isReady)
        assertFalse(buffers.isInstanceReady)
        assertEquals(0, buffers.uploadInstances(items))
        buffers.resetAfterContextLoss()
        assertFalse(buffers.isReady)
        assertFalse(buffers.isInstanceReady)
    }

    @Test
    fun shaderLibraryFallsBackCleanlyOnEs2AndRespectsWarmupBudgetOnEs3() {
        // ES 2.0 must never compile instanced shaders.
        val es2Compiled = mutableListOf<GlesShaderProgramId>()
        val es2Lib = GlesShaderLibrary(
            preferEs3 = false,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 2,
            instancedCompilerDelegate = { id ->
                es2Compiled += id
                GlesProgram(id, 1, "gles30", 0, usesInstanceUbo = true) to
                    MaterialCompileRecord("${id.programName}_instanced", "gles30", 128, 1L, null)
            },
        )
        es2Lib.beginFrame(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
        assertFalse(es2Lib.hasPendingInstancedPrograms)
        assertEquals(0, es2Lib.warmUpInstancedNext())
        for (id in GlesShaderCatalog.INSTANCED_PROGRAM_IDS) {
            assertNull("ES 2.0 must return null for instanced $id", es2Lib.getInstanced(id))
        }
        assertTrue(es2Compiled.isEmpty())

        // ES 3.0 respects per-frame compile budget so callers fall back while instanced shaders warm up.
        val es3Compiled = mutableListOf<GlesShaderProgramId>()
        var nextHandle = 500
        val es3Lib = GlesShaderLibrary(
            preferEs3 = true,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 1,
            compilerDelegate = { id ->
                GlesProgram(id, nextHandle++, "gles30", GlesShaderCatalog.MAX_GPU_BONES_ES3) to
                    MaterialCompileRecord(id.programName, "gles30", 256, 1L, null)
            },
            instancedCompilerDelegate = { id ->
                es3Compiled += id
                GlesProgram(id, nextHandle++, "gles30", 0, usesFrameUbo = true, usesInstanceUbo = true) to
                    MaterialCompileRecord("${id.programName}_instanced", "gles30", 256, 1L, null)
            },
        )

        // Frame 1 with budget 1: PRIM_LIT compiles; PRIM_UNLIT waits until next frame (returns null).
        es3Lib.beginFrame(maxCompilesPerFrame = 1)
        val litInst = es3Lib.getInstanced(GlesShaderProgramId.PRIM_LIT)
        assertNotNull(litInst)
        assertTrue(litInst!!.usesInstanceUbo)
        assertNull("PRIM_UNLIT must defer when frame compile budget is exhausted", es3Lib.getInstanced(GlesShaderProgramId.PRIM_UNLIT))

        // Frame 2: PRIM_UNLIT compiles cleanly.
        es3Lib.beginFrame(maxCompilesPerFrame = 1)
        assertNotNull(es3Lib.getInstanced(GlesShaderProgramId.PRIM_UNLIT))

        // resolveGlesSunShadowPrograms compiles primary shadow shaders first (frames 3 & 4),
        // then instanced shadow shaders on frame 5 without breaking primary budget.
        es3Lib.beginFrame(maxCompilesPerFrame = 2)
        val shadowFrame1 = resolveGlesSunShadowPrograms(es3Lib, isEs3 = true, shadowDetail = 1, batterySaverEnabled = false)
        assertNotNull(shadowFrame1.depth)
        assertNotNull(shadowFrame1.riggedDepth)
        assertNull(shadowFrame1.depthInstanced)
        assertNull(shadowFrame1.maskedDepthInstanced)

        es3Lib.beginFrame(maxCompilesPerFrame = 2)
        val shadowFrame2 = resolveGlesSunShadowPrograms(es3Lib, isEs3 = true, shadowDetail = 1, batterySaverEnabled = false)
        assertNotNull(shadowFrame2.maskedDepth)
        assertNotNull(shadowFrame2.maskedRiggedDepth)
        assertNull(shadowFrame2.depthInstanced)
        assertNull(shadowFrame2.maskedDepthInstanced)

        es3Lib.beginFrame(maxCompilesPerFrame = 2)
        val shadowFrame3 = resolveGlesSunShadowPrograms(es3Lib, isEs3 = true, shadowDetail = 1, batterySaverEnabled = false)
        assertNotNull(shadowFrame3.depthInstanced)
        assertNotNull(shadowFrame3.maskedDepthInstanced)
        assertTrue(shadowFrame3.depthInstanced!!.usesInstanceUbo)
        assertTrue(shadowFrame3.maskedDepthInstanced!!.usesInstanceUbo)
        assertEquals(
            GlesShaderCatalog.INSTANCED_PROGRAM_IDS.filter { it != GlesShaderProgramId.PRIM_LIT_EXT },
            es3Compiled,
        )
        assertFalse(es3Lib.hasPendingInstancedPrograms)

        // Extended PBR instanced variant compiles lazily on demand when requested.
        es3Lib.beginFrame(maxCompilesPerFrame = 1)
        val extInst = es3Lib.getInstanced(GlesShaderProgramId.PRIM_LIT_EXT)
        assertNotNull(extInst)
        assertTrue(extInst!!.usesInstanceUbo)
        assertEquals(GlesShaderCatalog.INSTANCED_PROGRAM_IDS.toSet(), es3Compiled.toSet())
    }

    @Test
    fun colorBatchingSplitsInstancedBatchesWhenSpecularMapOrTransformDiffers() {
        val specXformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 2f)
        val specXformB = TextureTransform(offsetU = 0.4f, scaleU = 2f, scaleV = 2f)
        val base =
            staticItem(1, isPbr = true).copy(
                hasSpecularMap = true,
                specularTexGlId = 90,
                specularTexIsSrgb = true,
                specularKhr = specXformA,
            )
        val matching = base.copy(localId = 2, modelMatrix = translationMatrix(2f))
        val differentTex = base.copy(localId = 3, modelMatrix = translationMatrix(3f), specularTexGlId = 91)
        val differentSrgb = base.copy(localId = 4, modelMatrix = translationMatrix(4f), specularTexIsSrgb = false)
        val differentKhr = base.copy(localId = 5, modelMatrix = translationMatrix(5f), specularKhr = specXformB)

        val batches =
            GlesDrawListPlanner.planDrawLists(
                listOf(base, matching, differentTex, differentSrgb, differentKhr),
            ).opaqueBatches
        assertEquals(4, batches.size)
        val instanced = batches.filter { it.isInstanced }
        assertEquals(1, instanced.size)
        assertEquals(listOf(1L, 2L), instanced.single().items.map { it.localId })
    }

    @Test
    fun frameAndInstanceUboRingsAlignOffsetsWrapCleanlyAndResetOnContextLoss() {
        val ubos = GlesUniformBuffers()

        // Default alignment (256 B): frame block (960 B) rounds up to 1,024 B; instance block (5,120 B) stays 5,120 B.
        assertEquals(256, ubos.uboOffsetAlignment)
        assertEquals(960, GlesUniformBuffers.FRAME_UBO_BYTES)
        assertEquals(1024, ubos.frameRing.slotStrideBytes)
        assertEquals(1024 * GlesUniformBuffers.FRAME_RING_SLOTS, ubos.frameRing.capacityBytes)
        assertEquals(5120, ubos.instanceRing.slotStrideBytes)
        assertEquals(5120 * GlesUniformBuffers.INSTANCE_RING_SLOTS, ubos.instanceRing.capacityBytes)

        // Driver reporting 0 or invalid alignment falls back to 256 B; small alignment clamps to 16 B.
        ubos.configureRings(0)
        assertEquals(256, ubos.uboOffsetAlignment)
        assertEquals(1024, ubos.frameRing.slotStrideBytes)

        ubos.configureRings(4)
        assertEquals(16, ubos.uboOffsetAlignment)
        assertEquals(960, ubos.frameRing.slotStrideBytes)
        assertEquals(5120, ubos.instanceRing.slotStrideBytes)

        // 7+ frame passes advance without wrapping or orphaning mid-frame.
        for (pass in 0 until 7) {
            assertFalse("Frame pass $pass must not orphan on initial frame", ubos.frameRing.advance())
            assertEquals(pass * 960, ubos.frameRing.lastOffsetBytes)
        }

        // Advance through all instance ring slots and verify wraparound orphans at offset 0.
        for (slot in 0 until GlesUniformBuffers.INSTANCE_RING_SLOTS) {
            assertFalse("Instance slot $slot must not orphan before wrap", ubos.instanceRing.advance())
            assertEquals(slot * 5120, ubos.instanceRing.lastOffsetBytes)
        }
        assertTrue("Instance ring wraparound must orphan at offset 0", ubos.instanceRing.advance())
        assertEquals(0, ubos.instanceRing.lastOffsetBytes)
        assertFalse(ubos.instanceRing.advance())
        assertEquals(5120, ubos.instanceRing.lastOffsetBytes)

        // beginFrame() resets both frame and instance cursors to 0 while keeping writtenSinceOrphan = true.
        ubos.beginFrame()
        assertEquals(0, ubos.frameRing.nextOffsetBytes)
        assertEquals(0, ubos.instanceRing.nextOffsetBytes)
        assertTrue(ubos.frameRing.advance())
        assertEquals(0, ubos.frameRing.lastOffsetBytes)
        assertTrue(ubos.instanceRing.advance())
        assertEquals(0, ubos.instanceRing.lastOffsetBytes)

        // Context loss resets alignment back to 256 B and clears ring cursors.
        ubos.resetAfterContextLoss()
        assertEquals(256, ubos.uboOffsetAlignment)
        assertEquals(1024, ubos.frameRing.slotStrideBytes)
        assertEquals(5120, ubos.instanceRing.slotStrideBytes)
        assertEquals(0, ubos.frameRing.nextOffsetBytes)
        assertEquals(0, ubos.instanceRing.nextOffsetBytes)
        assertFalse(ubos.frameRing.writtenSinceOrphan)
        assertFalse(ubos.instanceRing.writtenSinceOrphan)
    }

    @Test
    fun resolveOpaqueInstanceBatchesForPassReusesSourceBatchesOnIdentityFastPath() {
        val buckets = GlesDrawListPlanner.planDrawLists(
            listOf(
                staticItem(1, mesh = "crate"),
                staticItem(2, mesh = "crate"),
                staticItem(3, mesh = "crate"),
            ),
        )
        val filterOut = ArrayList<GlesDrawItem<String>>()
        val mainOpaque = filterDrawItemsForMainPass(buckets.opaque, emptySet(), filterOut)
        assertSame(buckets.opaque, mainOpaque)

        val scratch = GlesOpaqueBatchScratch<String>()
        val resolved = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = mainOpaque,
            scratch = scratch,
            instancingEnabled = true,
        )

        assertSame(
            "Unchanged opaque list must reuse precomputed sourceBatches by reference",
            buckets.opaqueBatches,
            resolved,
        )
        assertTrue("Identity fast path must not populate scratch", scratch.batches.isEmpty())
    }

    @Test
    fun resolveOpaqueInstanceBatchesForPassReplansFilteredMainAndWaterReflectionPasses() {
        val buckets = GlesDrawListPlanner.planDrawLists(
            listOf(
                staticItem(1, mesh = "crate"),
                staticItem(2, mesh = "crate"),
                staticItem(3, mesh = "crate"),
                staticItem(4, mesh = "pillar"),
                staticItem(5, mesh = "pillar"),
                staticItem(6, mesh = "arch"),
                staticItem(7, mesh = "arch"),
            ),
        )
        val waterOnlyIds = setOf(4L, 5L)
        val mirrorOnlyIds = setOf(6L, 7L)
        val allReflectionOnlyIds = waterOnlyIds + mirrorOnlyIds
        val scratch = GlesOpaqueBatchScratch<String>()

        // Filtered water reflection pass keeps main crates (1..3) + water-only pillars (4..5),
        // excludes mirror-only arches (6..7), and replans into scratch.
        val reflOut = ArrayList<GlesDrawItem<String>>()
        val reflOpaque = filterOpaqueDrawItemsForReflectionPass(
            opaqueItems = buckets.opaque,
            reflectionCuller = null,
            reflectionOnlyLocalIds = waterOnlyIds,
            out = reflOut,
            allReflectionOnlyLocalIds = allReflectionOnlyIds,
        )
        assertTrue("Filtered water reflection list must be distinct from buckets.opaque", reflOpaque !== buckets.opaque)

        val reflBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = reflOpaque,
            scratch = scratch,
            instancingEnabled = true,
        )
        assertEquals(2, reflBatches.size)
        assertTrue(reflBatches.all { it.isInstanced })
        assertEquals(
            setOf(listOf(1L, 2L, 3L), listOf(4L, 5L)),
            reflBatches.map { batch -> batch.items.map { it.localId } }.toSet(),
        )

        // Filtered main pass excludes all reflection-only items (4..7) and reuses the same scratch
        // without retaining stale pillars from the water reflection pass.
        val mainOut = ArrayList<GlesDrawItem<String>>()
        val mainOpaque = filterDrawItemsForMainPass(
            items = buckets.opaque,
            reflectionOnlyLocalIds = allReflectionOnlyIds,
            out = mainOut,
        )
        assertTrue("Filtered main list must be distinct from buckets.opaque", mainOpaque !== buckets.opaque)

        val mainBatches = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = mainOpaque,
            scratch = scratch,
            instancingEnabled = true,
        )
        assertEquals(1, mainBatches.size)
        assertTrue(mainBatches[0].isInstanced)
        assertEquals(listOf(1L, 2L, 3L), mainBatches[0].items.map { it.localId })
    }

    @Test
    fun resolveOpaqueInstanceBatchesForPassBypassesWhenInstancingDisabledOrFilteredEmpty() {
        val buckets = GlesDrawListPlanner.planDrawLists(
            listOf(
                staticItem(1, mesh = "crate"),
                staticItem(2, mesh = "crate"),
            ),
        )
        val filteredCopy = buckets.opaque.toList()
        val scratch = GlesOpaqueBatchScratch<String>()

        // ES 2.0 / unready instance UBO bypasses both identity and filtered replanning paths.
        val disabledUnchanged = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = buckets.opaque,
            scratch = scratch,
            instancingEnabled = false,
        )
        assertTrue(disabledUnchanged.isEmpty())

        val disabledFiltered = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = filteredCopy,
            scratch = scratch,
            instancingEnabled = false,
        )
        assertTrue(disabledFiltered.isEmpty())
        assertTrue("Disabled instancing must skip scratch batch planning", scratch.batches.isEmpty())

        // Empty filtered list returns emptyList() even when instancing is enabled.
        val emptyFiltered = GlesDrawListPlanner.resolveOpaqueInstanceBatchesForPass(
            sourceOpaque = buckets.opaque,
            sourceBatches = buckets.opaqueBatches,
            filteredOpaque = emptyList(),
            scratch = scratch,
            instancingEnabled = true,
        )
        assertTrue(emptyFiltered.isEmpty())
        assertTrue(scratch.batches.isEmpty())
    }
}
