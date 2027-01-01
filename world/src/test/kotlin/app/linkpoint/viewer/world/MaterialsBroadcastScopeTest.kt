package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureTransform
import com.google.android.filament.Material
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
        assertNull(Materials.resolveInstancedTintMaterialName("prim_blend", DeviceTier.HIGH_END))
        assertNull(Materials.resolveInstancedTintMaterialName("prim_blend_2pass", DeviceTier.STANDARD))

        assertEquals("prim_lit_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.STANDARD))
        assertEquals("prim_lit_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.HIGH_END))
        assertEquals("prim_lit_low_instanced", Materials.resolveInstancedTintMaterialName("prim_lit", DeviceTier.CONSTRAINED))

        assertEquals("prim_lit_mask_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_mask", DeviceTier.STANDARD))
        assertEquals("prim_lit_mask_low_instanced", Materials.resolveInstancedTintMaterialName("prim_lit_mask", DeviceTier.CONSTRAINED))

        assertNull(Materials.resolveInstancedTintMaterialName("prim_lit_blend", DeviceTier.STANDARD))
        assertNull(Materials.resolveInstancedTintMaterialName("prim_lit_blend_2pass", DeviceTier.STANDARD))

        for (tier in DeviceTier.entries) {
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT, tier),
            )
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK, tier),
            )
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE, tier),
            )
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK, tier),
            )
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ, tier),
            )
            assertEquals(
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
                Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK, tier),
            )
            assertNull(Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND, tier))
            assertNull(Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND, tier))
            assertNull(Materials.resolveInstancedTintMaterialName(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND, tier))
        }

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
            Materials.MATERIAL_PRIM_LIT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
        )
        for (name in instancedNames) {
            assertFalse("$name must be lazy-loaded, not in eager startup lists", name in eager)
        }
    }

    @Test
    fun `extended PBR instanced tint selection strips tint into canonical key and falls back on load failure`() {
        val loadedNames = mutableListOf<String>()
        val loaded = resolveLitInstancedTintSelection(
            cacheKind = Materials.CacheKind.LIT,
            useExtendedPbr = true,
            useExtendedPbrProbe = true,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT,
            stripTint = true,
            deviceTier = DeviceTier.HIGH_END,
        ) { name ->
            loadedNames += name
            "loaded:$name"
        }
        assertEquals(listOf(Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED), loadedNames)
        assertEquals("loaded:${Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED}", loaded.instancedTintMaterial)
        assertTrue(loaded.useInstancedTint)
        assertTrue(loaded.effectiveStripTint)

        val redFace = FaceAppearance(UUID(0, 1), floatArrayOf(1f, 0.2f, 0.2f, 1f), 1f, 1f, 0f)
        val blueFace = FaceAppearance(UUID(0, 1), floatArrayOf(0.2f, 0.2f, 1f, 1f), 1f, 1f, 0f)
        val id = TextureTransform()
        val pbr = LitMaterial.LEGACY_PRIM_PBR
        val redCanonicalKey = LitMaterialKey.ofOpaque(
            app = redFace,
            textureNative = 42L,
            resolved = pbr,
            khrBase = id,
            normalNative = 0L,
            khrNormal = id,
            mrNative = 0L,
            khrMr = id,
            emissiveNative = 0L,
            khrEmissive = id,
            useExtendedPbr = true,
            useExtendedPbrProbe = true,
            clearcoatNative = 77L,
            stripTint = loaded.effectiveStripTint,
            instancedTint = loaded.useInstancedTint,
        )
        val blueCanonicalKey = LitMaterialKey.ofOpaque(
            app = blueFace,
            textureNative = 42L,
            resolved = pbr,
            khrBase = id,
            normalNative = 0L,
            khrNormal = id,
            mrNative = 0L,
            khrMr = id,
            emissiveNative = 0L,
            khrEmissive = id,
            useExtendedPbr = true,
            useExtendedPbrProbe = true,
            clearcoatNative = 77L,
            stripTint = loaded.effectiveStripTint,
            instancedTint = loaded.useInstancedTint,
        )
        assertEquals(redCanonicalKey, blueCanonicalKey)
        assertTrue(redCanonicalKey.instancedTint)

        val fallback = resolveLitInstancedTintSelection<String>(
            cacheKind = Materials.CacheKind.LIT_MASKED,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = true,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT_MASK,
            stripTint = true,
            deviceTier = DeviceTier.STANDARD,
        ) { null }
        assertNull(fallback.instancedTintMaterial)
        assertFalse(fallback.useInstancedTint)
        assertFalse(fallback.effectiveStripTint)

        val blendSelection = resolveLitInstancedTintSelection(
            cacheKind = Materials.CacheKind.LIT_BLEND,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            stripTint = true,
            deviceTier = DeviceTier.HIGH_END,
        ) { name -> "unexpected:$name" }
        assertNull(blendSelection.instancedTintMaterial)
        assertFalse(blendSelection.useInstancedTint)
        assertFalse(blendSelection.effectiveStripTint)
    }

    @Test
    fun `variantMaskFor uses non-skinned scene SSR and VSM bits for extended PBR instanced tint variants`() {
        val expectedWithSsr = MaterialVariantWarmupCoordinator.SCENE_VARIANT_MASK or
            Material.UserVariantFilterBit.SSR or
            Material.UserVariantFilterBit.VSM
        val extInstancedSsrNames = listOf(
            Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
        )
        for (name in extInstancedSsrNames) {
            val mask = MaterialVariantWarmupCoordinator.variantMaskFor(name, ssrEnabled = true, vsmEnabled = true)
            assertEquals(
                "$name must match non-skinned scene variant mask with SSR and VSM",
                expectedWithSsr,
                mask,
            )
            assertEquals(
                "$name must omit SKINNING bit",
                0,
                mask and Material.UserVariantFilterBit.SKINNING,
            )
        }

        val expectedFl2 = MaterialVariantWarmupCoordinator.SCENE_VARIANT_MASK or Material.UserVariantFilterBit.VSM
        val fl2InstancedNames = listOf(
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
        )
        for (name in fl2InstancedNames) {
            val mask = MaterialVariantWarmupCoordinator.variantMaskFor(name, ssrEnabled = true, vsmEnabled = true)
            assertEquals(
                "$name must match non-skinned scene variant mask with VSM and without SSR",
                expectedFl2,
                mask,
            )
            assertEquals(
                "$name must omit SKINNING bit",
                0,
                mask and Material.UserVariantFilterBit.SKINNING,
            )
            assertEquals(
                "$name must omit SSR bit",
                0,
                mask and Material.UserVariantFilterBit.SSR,
            )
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
            unlitTerrain = listOf("terrain-unlit-main", "terrain-unlit-neighbor", "terrain-unlit-dead"),
            isAlive = { !it.endsWith("-dead") },
        ) { visited.add(it) }

        assertEquals(listOf("active-world", "batch-live", "terrain-unlit-main", "terrain-unlit-neighbor"), visited)
    }

    @Test
    fun `refog unlit visits active world-blend and live static blend batches only`() {
        val app = defaultWhiteFace()
        val opaqueKey = UnlitMaterialKey.of(app = app, textureNative = 1L, blend = false, hud = false)
        val worldBlendKey = UnlitMaterialKey.of(app = app, textureNative = 2L, blend = true, hud = false)
        val hudBlendKey = UnlitMaterialKey.of(app = app, textureNative = 3L, blend = true, hud = true)
        val activeMap = linkedMapOf(
            opaqueKey to "active-opaque",
            worldBlendKey to "active-world-blend",
            hudBlendKey to "active-hud-blend",
        )
        val visited = mutableListOf<String>()
        MaterialBroadcastScopeLogic.forEachRefogUnlitTarget(
            activeUnlitEntries = activeMap.entries,
            isWorldBlend = { it.blend && !it.hud },
            staticBatchUnlitBlend = listOf("batch-blend-live", "batch-blend-dead"),
            isAlive = { !it.endsWith("-dead") },
        ) { visited.add(it) }

        assertEquals(listOf("active-world-blend", "batch-blend-live"), visited)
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
            terrain = listOf("terrain-lit-main", "terrain-lit-neighbor", "terrain-lit-dead"),
            isAlive = { !it.endsWith("-dead") },
        ) { visitedWithTerrain.add(it) }

        assertEquals(
            listOf(
                "lit-1",
                "mask-1",
                "blend-1",
                "refract-1",
                "sss-1",
                "sss-mask-1",
                "batch-lit-live",
                "terrain-lit-main",
                "terrain-lit-neighbor",
            ),
            visitedWithTerrain,
        )
    }
}
