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
    )

    private val allStageableMaterials = allOptionalMaterials + RenderTierPolicy.MATERIAL_PRIM_MIRROR

    @Test
    fun `CONSTRAINED excludes aurora_sky, god_rays, probe_ggx_prefilter, and prim_mirror while retaining beacon and weather_precip`() {
        val policy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)

        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_AURORA_SKY))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_GOD_RAYS))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER))
        assertFalse(policy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_MIRROR))
        assertTrue(policy.isMaterialEnabled("beacon"))
        assertTrue(policy.isMaterialEnabled("weather_precip"))

        assertEquals(
            listOf("beacon", "weather_precip"),
            policy.filterOptionalMaterialNames(allOptionalMaterials),
        )
    }

    @Test
    fun `STANDARD and HIGH_END retain all optional materials and prim_mirror`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            for (name in allStageableMaterials) {
                assertTrue("$tier must enable $name", policy.isMaterialEnabled(name))
            }
            assertEquals(allOptionalMaterials, policy.filterOptionalMaterialNames(allOptionalMaterials))
        }
    }

    @Test
    fun `filterWarmupMaterialNames omits prim_mirror on CONSTRAINED and two-pass blend variants when disallowed`() {
        val coreWarmups = listOf(
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
            "prim",
            "prim_mask",
            "prim_blend",
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            "terrain",
            "sky",
            "water",
            "clouds",
            RenderTierPolicy.MATERIAL_PRIM_MIRROR,
        )

        val constrainedTwoPassAllowed = RenderTierPolicy.CONSTRAINED.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = true,
        )
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_MIRROR in constrainedTwoPassAllowed)
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in constrainedTwoPassAllowed)
        assertTrue(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in constrainedTwoPassAllowed)

        val constrainedTwoPassDisallowed = RenderTierPolicy.CONSTRAINED.filterWarmupMaterialNames(
            materialNames = coreWarmups,
            allowTwoPassBlend = false,
        )
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_MIRROR in constrainedTwoPassDisallowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS in constrainedTwoPassDisallowed)
        assertFalse(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS in constrainedTwoPassDisallowed)
        assertEquals(10, constrainedTwoPassDisallowed.size)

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
                RenderTierPolicy.MATERIAL_PRIM_MIRROR,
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
}
