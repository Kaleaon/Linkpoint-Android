package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PbrTierGatingAndRepackFlushTest {

    private fun extendedPbrMaterial(
        clearcoatId: UUID = UUID.randomUUID(),
        clearcoatRoughnessId: UUID = UUID.randomUUID(),
        clearcoatNormalId: UUID = UUID.randomUUID(),
        sheenColorId: UUID = UUID.randomUUID(),
        sheenRoughnessId: UUID = UUID.randomUUID(),
        anisotropyId: UUID = UUID.randomUUID(),
        mrId: UUID = UUID.randomUUID(),
        occlusionId: UUID = UUID.randomUUID(),
        transmissionId: UUID = UUID.randomUUID(),
        thicknessId: UUID = UUID.randomUUID(),
    ): ResolvedPbr {
        val mat = GltfMaterial(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.OCCLUSION to occlusionId,
                TextureSlot.CLEARCOAT to clearcoatId,
                TextureSlot.CLEARCOAT_ROUGHNESS to clearcoatRoughnessId,
                TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalId,
                TextureSlot.SHEEN_COLOR to sheenColorId,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughnessId,
                TextureSlot.ANISOTROPY to anisotropyId,
            ),
            transforms = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to TextureTransform(),
                TextureSlot.OCCLUSION to TextureTransform(),
            ),
            occlusionStrength = 1.0f,
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.2f,
            sheenColorFactor = floatArrayOf(0.5f, 0.4f, 0.3f),
            sheenRoughnessFactor = 0.5f,
            anisotropyStrength = 0.7f,
            transmissionFactor = 0.9f,
            transmissionTextureId = transmissionId,
            thicknessFactor = 0.5f,
            thicknessTextureId = thicknessId,
        )
        return ResolvedPbr.resolve(mat, null)
    }

    @Test
    fun resolveExtendedPbrPlanReturnsEmptyOnConstrainedEvenWhenSecondaryMapsEnabled() {
        val pbr = extendedPbrMaterial()
        assertTrue(pbr.hasExtendedPbrTextures)

        var resolverInvocations = 0
        val plan = resolveExtendedPbrPlanForTier(
            pbr = pbr,
            mediaId = null,
            allowSecondaryMaps = true,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED),
        ) { id ->
            resolverInvocations++
            id
        }

        assertFalse("CONSTRAINED must return an empty ExtendedPbrPlan", plan.hasAnyId)
        assertNull(plan.clearcoatId)
        assertNull(plan.clearcoatNormalId)
        assertNull(plan.sheenId)
        assertNull(plan.anisotropyId)
        assertEquals("CONSTRAINED must not invoke secondary texture resolution for extended PBR slots", 0, resolverInvocations)
    }

    @Test
    fun resolveExtendedPbrPlanPreservesExtendedTexturesOnStandardAndHighEnd() {
        val clearcoatId = UUID.randomUUID()
        val clearcoatNormalId = UUID.randomUUID()
        val sheenColorId = UUID.randomUUID()
        val anisotropyId = UUID.randomUUID()
        val pbr = extendedPbrMaterial(
            clearcoatId = clearcoatId,
            clearcoatRoughnessId = clearcoatId,
            clearcoatNormalId = clearcoatNormalId,
            sheenColorId = sheenColorId,
            sheenRoughnessId = sheenColorId,
            anisotropyId = anisotropyId,
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val plan = resolveExtendedPbrPlanForTier(
                pbr = pbr,
                mediaId = null,
                allowSecondaryMaps = true,
                tierPolicy = RenderTierPolicy.forTier(tier),
            ) { it }

            assertTrue("$tier must retain extended PBR plan", plan.hasAnyId)
            assertEquals(clearcoatId, plan.clearcoatId)
            assertEquals(3f, plan.clearcoatChannelMask, 0f)
            assertEquals(clearcoatNormalId, plan.clearcoatNormalId)
            assertEquals(sheenColorId, plan.sheenId)
            assertEquals(3f, plan.sheenChannelMask, 0f)
            assertEquals(anisotropyId, plan.anisotropyId)
        }
    }

    @Test
    fun shouldResolveRefractionMapsGatesOnSecondaryMapsAndScreenSpaceRefractionCapability() {
        assertFalse(shouldResolveRefractionMaps(allowSecondaryMaps = true, tierPolicy = RenderTierPolicy.CONSTRAINED))
        assertFalse(shouldResolveRefractionMaps(allowSecondaryMaps = false, tierPolicy = RenderTierPolicy.CONSTRAINED))
        assertTrue(shouldResolveRefractionMaps(allowSecondaryMaps = true, tierPolicy = RenderTierPolicy.STANDARD))
        assertFalse(shouldResolveRefractionMaps(allowSecondaryMaps = false, tierPolicy = RenderTierPolicy.STANDARD))
        assertTrue(shouldResolveRefractionMaps(allowSecondaryMaps = true, tierPolicy = RenderTierPolicy.HIGH_END))
    }

    @Test
    fun isOrmRepackEligibleRejectsConstrainedEvenWhenWantsExtendedPbrIsForcedTrue() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val pbr = extendedPbrMaterial(mrId = mrId, occlusionId = occId)

        assertFalse(
            "ORM repack must be disabled when allowExtendedPbr is false",
            isOrmRepackEligible(
                pbr = pbr,
                wantsExtendedPbr = true,
                mrId = mrId,
                occlusionId = occId,
                allowExtendedPbr = RenderTierPolicy.CONSTRAINED.allowExtendedPbr,
            ),
        )
        assertTrue(
            "ORM repack must remain eligible on STANDARD when MR and occlusion are separate with matching transforms",
            isOrmRepackEligible(
                pbr = pbr,
                wantsExtendedPbr = true,
                mrId = mrId,
                occlusionId = occId,
                allowExtendedPbr = RenderTierPolicy.STANDARD.allowExtendedPbr,
            ),
        )
    }

    @Test
    fun flushDisabledRepackCachesForTierPolicyFlushesOnConstrainedAndPreservesOnStandard() {
        var ormPackCleared = 0
        var ormGpuCleared = 0
        var refractPackCleared = 0
        var refractGpuCleared = 0

        flushDisabledRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.STANDARD,
            clearOrmPackCache = { ormPackCleared++ },
            clearOrmGpuCache = { ormGpuCleared++ },
            clearRefractPackCache = { refractPackCleared++ },
            clearRefractGpuCache = { refractGpuCleared++ },
        )
        assertEquals(0, ormPackCleared)
        assertEquals(0, ormGpuCleared)
        assertEquals(0, refractPackCleared)
        assertEquals(0, refractGpuCleared)

        flushDisabledRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.CONSTRAINED,
            clearOrmPackCache = { ormPackCleared++ },
            clearOrmGpuCache = { ormGpuCleared++ },
            clearRefractPackCache = { refractPackCleared++ },
            clearRefractGpuCache = { refractGpuCleared++ },
        )
        assertEquals(1, ormPackCleared)
        assertEquals(1, ormGpuCleared)
        assertEquals(1, refractPackCleared)
        assertEquals(1, refractGpuCleared)

        // Independent capability checks: disabling only refraction flushes only refraction caches.
        val refractOnlyDisabled = RenderTierPolicy.STANDARD.copy(allowScreenSpaceRefraction = false)
        flushDisabledRepackCachesForTierPolicy(
            tierPolicy = refractOnlyDisabled,
            clearOrmPackCache = { ormPackCleared++ },
            clearOrmGpuCache = { ormGpuCleared++ },
            clearRefractPackCache = { refractPackCleared++ },
            clearRefractGpuCache = { refractGpuCleared++ },
        )
        assertEquals(1, ormPackCleared)
        assertEquals(1, ormGpuCleared)
        assertEquals(2, refractPackCleared)
        assertEquals(2, refractGpuCleared)
    }
}
