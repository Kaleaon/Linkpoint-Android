package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MaterialsBroadcastScopeTest {
    private fun defaultWhiteFace(): FaceAppearance = FaceAppearance(
        textureId = UUID.randomUUID(),
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )

    @Test
    fun `resolveInstancedTintMaterialName maps core prims per tier and returns null for non-instanced shaders`() {
        assertEquals("prim_instanced", Materials.resolveInstancedTintMaterialName("prim", DeviceTier.STANDARD))
        assertEquals("prim_mask_instanced", Materials.resolveInstancedTintMaterialName("prim_mask", DeviceTier.CONSTRAINED))
        assertEquals("prim_blend_instanced", Materials.resolveInstancedTintMaterialName("prim_blend", DeviceTier.HIGH_END))
        assertEquals("prim_blend_2pass_instanced", Materials.resolveInstancedTintMaterialName("prim_blend_2pass", DeviceTier.STANDARD))

        assertEquals("prim_lit_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.STANDARD))
        assertEquals("prim_lit_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.HIGH_END))
        assertEquals("prim_lit_low_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.CONSTRAINED))

        assertEquals("prim_lit_mask_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_mask", DeviceTier.STANDARD))
        assertEquals("prim_lit_mask_low_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_mask", DeviceTier.CONSTRAINED))

        assertEquals("prim_lit_blend_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_blend", DeviceTier.STANDARD))
        assertEquals("prim_lit_blend_2pass_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_blend_2pass", DeviceTier.STANDARD))

        assertNull(Materials.resolveInstancedTintMaterialName("prim_lit_ext", DeviceTier.HIGH_END))
        assertNull(Materials.resolveInstancedTintMaterialName("terrain", DeviceTier.STANDARD))
    }

    @Test
    fun `cache keys isolate instancedTint templates from non-instanced white faces`() {
        val whiteFace = defaultWhiteFace()
        val standardUnlit = UnlitMaterialKey.of(
            app = whiteFace,
            textureNative = 42L,
            blend = false,
            stripTint = false,
            instancedTint = false,
        )
        val instancedUnlit = UnlitMaterialKey.of(
            app = whiteFace,
            textureNative = 42L,
            blend = false,
            stripTint = true,
            instancedTint = true,
        )
        assertNotEquals(standardUnlit, instancedUnlit)
        assertFalse(standardUnlit.instancedTint)
        assertTrue(instancedUnlit.instancedTint)
        assertEquals(instancedUnlit, standardUnlit.untinted())

        val identityTransform = TextureTransform()
        val pbr = LitMaterial.LEGACY_PRIM_PBR
        val standardLit = LitMaterialKey.ofOpaque(
            app = whiteFace,
            textureNative = 42L,
            resolved = pbr,
            khrBase = identityTransform,
            normalNative = 0L,
            khrNormal = identityTransform,
            mrNative = 0L,
            khrMr = identityTransform,
            emissiveNative = 0L,
            khrEmissive = identityTransform,
            stripTint = false,
            instancedTint = false,
        )
        val instancedLit = LitMaterialKey.ofOpaque(
            app = whiteFace,
            textureNative = 42L,
            resolved = pbr,
            khrBase = identityTransform,
            normalNative = 0L,
            khrNormal = identityTransform,
            mrNative = 0L,
            khrMr = identityTransform,
            emissiveNative = 0L,
            khrEmissive = identityTransform,
            stripTint = true,
            instancedTint = true,
        )
        assertNotEquals(standardLit, instancedLit)
        assertFalse(standardLit.instancedTint)
        assertTrue(instancedLit.instancedTint)
        assertEquals(instancedLit, standardLit.untinted())
    }

    @Test
    fun `instanced tint materials are excluded from eager core and optional startup lists`() {
        val eager = Materials.CORE_MATERIAL_NAMES + Materials.OPTIONAL_MATERIAL_NAMES
        val instancedNames = listOf(
            Materials.MATERIAL_PRIM_INSTANCED,
            Materials.MATERIAL_PRIM_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_BLEND_INSTANCED,
            Materials.MATERIAL_PRIM_BLEND_2PASS_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_BLEND_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
        )
        for (name in instancedNames) {
            assertFalse("$name must be lazy-loaded, not in eager startup lists", name in eager)
        }
    }

    @Test
    fun `relight visits active non-HUD unlit, live static batches, and terrain while skipping HUD and dead batches`() {
        val app = defaultWhiteFace()
        val worldKey = UnlitMaterialKey.of(app = app, textureNative = 1L, blend = false, hud = false)
        val hudKey = UnlitMaterialKey.of(app = app, textureNative = 2L, blend = false, hud = true)
        val activeMap = linkedMapOf(
            worldKey to "active-world",
            hudKey to "active-hud",
        )
        val visited = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachRelightTarget(
            activeUnlitEntries = activeMap.entries,
            isHud = { it.hud },
            staticBatchUnlit = listOf("batch-live", "batch-dead"),
            unlitTerrain = "terrain-unlit",
            isAlive = { !it.endsWith("-dead") },
        ) { visited.add(it) }

        assertEquals(listOf("active-world", "batch-live", "terrain-unlit"), visited)
    }

    @Test
    fun `refog visits every world unlit variant and still attached retired materials but skips HUD`() {
        val app = defaultWhiteFace()
        val opaqueKey = UnlitMaterialKey.of(app = app, textureNative = 1L, blend = false, hud = false)
        val worldBlendKey = UnlitMaterialKey.of(app = app, textureNative = 2L, blend = true, hud = false)
        val hudBlendKey = UnlitMaterialKey.of(app = app, textureNative = 3L, blend = true, hud = true)
        val instancedKey = opaqueKey.copy(instancedTint = true)
        val activeMap = linkedMapOf(
            opaqueKey to "active-opaque",
            worldBlendKey to "active-world-blend",
            hudBlendKey to "active-hud-blend",
            instancedKey to "active-instanced",
        )
        val visited = mutableListOf<String>()
        UnlitAndParticleFogBindingLogic.broadcastWaterFogToUnlitAndParticles(
            activeUnlitEntries = activeMap.entries,
            isHud = { it.hud },
            retiredUnlitInstances = listOf("retired-world"),
            staticBatchUnlitInstances = listOf("batch-live", "batch-dead"),
            unlitTerrainInstance = "terrain",
            particleInstances = listOf("particle"),
            isAlive = { !it.endsWith("-dead") },
            applyWaterFog = { visited.add(it) },
        )
        assertEquals(
            listOf("active-opaque", "active-world-blend", "active-instanced", "retired-world", "batch-live", "terrain", "particle"),
            visited,
        )
    }

    @Test
    fun `active lit broadcast targets include active pools, live static batches, and terrain without retired pools`() {
        val visitedPrimOnly = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachActiveLitPrimTarget(
            lit = listOf("lit-1"),
            litMasked = listOf("mask-1"),
            litBlend = listOf("blend-1"),
            litRefract = listOf("refract-1"),
            avatarSkinSss = listOf("sss-1"),
            avatarSkinSssMask = listOf("sss-mask-1"),
            staticBatchLit = listOf("batch-lit-live", "batch-lit-dead"),
            isAlive = { !it.endsWith("-dead") },
        ) { visitedPrimOnly.add(it) }

        assertEquals(
            listOf("lit-1", "mask-1", "blend-1", "refract-1", "sss-1", "sss-mask-1", "batch-lit-live"),
            visitedPrimOnly,
        )

        val visitedWithTerrain = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachActiveLitAndMaskedTarget(
            lit = listOf("lit-1"),
            litMasked = listOf("mask-1"),
            litBlend = listOf("blend-1"),
            litRefract = listOf("refract-1"),
            avatarSkinSss = listOf("sss-1"),
            avatarSkinSssMask = listOf("sss-mask-1"),
            staticBatchLit = listOf("batch-lit-live"),
            terrain = "terrain-lit",
            isAlive = { true },
        ) { visitedWithTerrain.add(it) }

        assertEquals(
            listOf("lit-1", "mask-1", "blend-1", "refract-1", "sss-1", "sss-mask-1", "batch-lit-live", "terrain-lit"),
            visitedWithTerrain,
        )
    }
}
