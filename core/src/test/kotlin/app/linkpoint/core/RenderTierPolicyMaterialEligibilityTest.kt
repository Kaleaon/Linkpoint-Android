package app.linkpoint.core

import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderTierPolicyMaterialEligibilityTest {

    private val allOptionalMaterials = listOf(
        "beacon",
        RenderTierPolicy.MATERIAL_AURORA_SKY,
        RenderTierPolicy.MATERIAL_GOD_RAYS,
        "weather_precip",
        RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
        RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
    )

    private val allStageableMaterials = allOptionalMaterials + listOf(
        RenderTierPolicy.MATERIAL_PRIM_MIRROR,
        RenderTierPolicy.MATERIAL_WATER_LIT,
        RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
        RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
    )

    @Test
    fun `CONSTRAINED excludes aurora_sky, god_rays, probe_ggx_prefilter, prim_mirror, water_lit, and disabled blend materials while retaining beacon and weather_precip`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)

        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AURORA_SKY))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_MIRROR))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_WATER_LIT))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS))
        assertFalse(policy.allowScreenSpaceRefraction)
        assertFalse(policy.allowAvatarSkinSubsurface)
        assertTrue(policy.isMaterialEnabled("beacon"))
        assertTrue(policy.isMaterialEnabled("weather_precip"))
        assertTrue(policy.isMaterialEnabled("prim_blend"))
        assertEquals(0, policy.maxLitBlendMaterialInstances)
        assertEquals(0, policy.maxLitRefractMaterialInstances)
        assertEquals(0, policy.maxAvatarSkinSssMaterialInstances)
        assertEquals(0, policy.maxAvatarSkinSssMaskMaterialInstances)
        assertEquals(0, policy.maxMirrorMaterialInstances)

        assertEquals(
            listOf("beacon", "weather_precip"),
            policy.filterOptionalMaterialNames(allOptionalMaterials),
        )
    }

    @Test
    fun `STANDARD and HIGH_END retain all optional materials, prim_mirror, and blend materials`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            for (name in allStageableMaterials) {
                assertTrue("$tier must enable $name", policy.isMaterialEnabled(name))
            }
            assertEquals(RenderTierPolicy.STANDARD_MAX_MIRROR_INSTANCES, policy.maxMirrorMaterialInstances)
            assertTrue(policy.maxMirrorMaterialInstances > 0)
            assertTrue(policy.allowScreenSpaceRefraction)
            assertEquals(RenderTierPolicy.STANDARD_MAX_LIT_REFRACT_INSTANCES, policy.maxLitRefractMaterialInstances)
            assertTrue(policy.maxLitRefractMaterialInstances > 0)
            assertTrue(policy.allowAvatarSkinSubsurface)
            assertEquals(RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES, policy.maxAvatarSkinSssMaterialInstances)
            assertTrue(policy.maxAvatarSkinSssMaterialInstances > 0)
            assertEquals(RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES, policy.maxAvatarSkinSssMaskMaterialInstances)
            assertTrue(policy.maxAvatarSkinSssMaskMaterialInstances > 0)
            assertEquals(allOptionalMaterials, policy.filterOptionalMaterialNames(allOptionalMaterials))
        }
    }

    @Test
    fun `filterWarmupMaterialNames omits prim_mirror and disabled blend materials on CONSTRAINED and two-pass blend variants when disallowed`() {
        val coreWarmups = listOf(
            "prim_lit",
            "prim_lit_mask",
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            "prim",
            "prim_mask",
            "prim_blend",
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            "terrain",
            "sky",
            "water",
            RenderTierPolicy.MATERIAL_WATER_LIT,
            "clouds",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
        )

        val constrainedTwoPassAllowed = RenderTierPolicy.CONSTRAINED.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = true,
        )
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_MIRROR in constrainedTwoPassAllowed)
        assertFalse(RenderTierPolicy.MATERIAL_WATER_LIT in constrainedTwoPassAllowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in constrainedTwoPassAllowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in constrainedTwoPassAllowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in constrainedTwoPassAllowed)
        assertEquals(9, constrainedTwoPassAllowed.size)

        val constrainedTwoPassDisallowed = RenderTierPolicy.CONSTRAINED.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = false,
        )
        assertEquals(constrainedTwoPassAllowed, constrainedTwoPassDisallowed)
        assertEquals(9, constrainedTwoPassDisallowed.size)

        val standardTwoPassAllowed = RenderTierPolicy.STANDARD.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = true,
        )
        assertEquals(coreWarmups, standardTwoPassAllowed)

        val standardTwoPassDisallowed = RenderTierPolicy.STANDARD.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = false,
        )
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_MIRROR in standardTwoPassDisallowed)
        assertTrue(RenderTierPolicy.MATERIAL_WATER_LIT in standardTwoPassDisallowed)
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND in standardTwoPassDisallowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in standardTwoPassDisallowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in standardTwoPassDisallowed)
    }

    @Test
    fun `missingEnabledMaterials computes exact upgrade delta from CONSTRAINED to STANDARD and empty on downgrade`() {
        val loadedOnConstrained = setOf("beacon", "weather_precip")

        val missingOnStandard = RenderTierPolicy.STANDARD.missingEnabledMaterials(
            candidateNames = allStageableMaterials,
            loadedNames = loadedOnConstrained,
        )
        assertEquals(
            listOf(
                RenderTierPolicy.MATERIAL_AURORA_SKY,
                RenderTierPolicy.MATERIAL_GOD_RAYS,
                RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT,
                RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS,
                RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK,
                RenderTierPolicy.MATERIAL_PRIM_MIRROR,
                RenderTierPolicy.MATERIAL_WATER_LIT,
                RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
                RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            ),
            missingOnStandard,
        )

        val missingAfterUpgrade = RenderTierPolicy.STANDARD.missingEnabledMaterials(
            candidateNames = allStageableMaterials,
            loadedNames = allStageableMaterials.toSet(),
        )
        assertTrue(missingAfterUpgrade.isEmpty())

        val missingOnDowngrade = RenderTierPolicy.CONSTRAINED.missingEnabledMaterials(
            candidateNames = allStageableMaterials,
            loadedNames = allStageableMaterials.toSet(),
        )
        assertTrue(missingOnDowngrade.isEmpty())
    }

    @Test
    fun `CONSTRAINED selects 32 px sky cubemap resolution while STANDARD and HIGH_END retain 64 px`() {
        assertEquals(32, RenderTierPolicy.forTier(DeviceTier.CONSTRAINED).skyCubemapSize)
        assertEquals(64, RenderTierPolicy.forTier(DeviceTier.STANDARD).skyCubemapSize)
        assertEquals(64, RenderTierPolicy.forTier(DeviceTier.HIGH_END).skyCubemapSize)
    }

    @Test
    fun `allowExtendedPbr is false on CONSTRAINED and true on STANDARD and HIGH_END matching MATERIAL_PRIM_LIT_EXT shaders`() {
        val extMaterials = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS,
        )
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertFalse(constrained.allowExtendedPbr)
        for (name in extMaterials) {
            assertFalse("CONSTRAINED must disable $name", constrained.isMaterialEnabled(name))
        }

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertTrue("$tier must enable allowExtendedPbr", policy.allowExtendedPbr)
            for (name in extMaterials) {
                assertTrue("$tier must enable $name", policy.isMaterialEnabled(name))
            }
        }
    }

    @Test
    fun `FL2 refractive materials are gated on allowScreenSpaceRefraction across device tiers`() {
        val fl2RefractMaterials = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_FL2,
            RenderTierPolicy.MATERIAL_PRIM_LIT_REFRACT_THIN_FL2,
        )
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertFalse(constrained.allowScreenSpaceRefraction)
        for (name in fl2RefractMaterials) {
            assertFalse("CONSTRAINED must disable $name", constrained.isMaterialEnabled(name))
        }
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertTrue(policy.allowScreenSpaceRefraction)
            for (name in fl2RefractMaterials) {
                assertTrue("$tier must enable $name", policy.isMaterialEnabled(name))
            }
        }
    }
}
