package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacySpecularParams
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveSlotTexture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ExtendedPbrPlanTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun samplePbr(
        textures: Map<TextureSlot, UUID> = emptyMap(),
        transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
        legacySpecular: LegacySpecularParams? = null,
    ): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0f,
        roughness = 0.5f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = textures,
        transforms = transforms,
        legacySpecular = legacySpecular,
    )

    @Test
    fun packedClearcoatAndSheenUseMask3AndPreserveAuxTransforms() {
        val ccTex = UUID.randomUUID()
        val ccNormTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val anisoTex = UUID.randomUUID()
        val transformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 3f)
        val transformB = TextureTransform(offsetU = 0.5f, scaleU = 4f, scaleV = 4f)

        val pbr = samplePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.CLEARCOAT_NORMAL to ccNormTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
                TextureSlot.ANISOTROPY to anisoTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformA,
                TextureSlot.CLEARCOAT_NORMAL to transformB,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
                TextureSlot.ANISOTROPY to transformB,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertTrue(plan.hasAnyId)
        assertEquals(ccTex, plan.clearcoatId)
        assertEquals(transformA, plan.clearcoatKhr)
        assertEquals(3f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(ccNormTex, plan.clearcoatNormalId)
        assertEquals(transformB, plan.clearcoatNormalKhr)
        assertEquals(sheenTex, plan.sheenId)
        assertEquals(transformA, plan.sheenKhr)
        assertEquals(3f, plan.sheenChannelMask, 1e-6f)
        assertTrue(plan.sheenUsesSrgb)
        assertEquals(anisoTex, plan.anisotropyId)
        assertEquals(transformB, plan.anisotropyKhr)
    }

    @Test
    fun primaryOnlyClearcoatAndSheenUseMask1AndSrgbSheen() {
        val ccTex = UUID.randomUUID()
        val sheenColorTex = UUID.randomUUID()
        val transformA = TextureTransform(offsetU = 0.2f, scaleU = 1.5f, scaleV = 1.5f)

        val pbr = samplePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.SHEEN_COLOR to sheenColorTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.SHEEN_COLOR to transformA,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertTrue(plan.hasAnyId)
        assertEquals(ccTex, plan.clearcoatId)
        assertEquals(transformA, plan.clearcoatKhr)
        assertEquals(1f, plan.clearcoatChannelMask, 1e-6f)
        assertNull(plan.clearcoatNormalId)
        assertNull(plan.clearcoatNormalKhr)
        assertEquals(sheenColorTex, plan.sheenId)
        assertEquals(transformA, plan.sheenKhr)
        assertEquals(1f, plan.sheenChannelMask, 1e-6f)
        assertTrue(plan.sheenUsesSrgb)
        assertNull(plan.anisotropyId)
        assertNull(plan.anisotropyKhr)
    }

    @Test
    fun roughnessOnlyClearcoatAndSheenUseMask2AndLinearSheen() {
        val ccRoughTex = UUID.randomUUID()
        val sheenRoughTex = UUID.randomUUID()
        val transformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 2f)
        val transformB = TextureTransform(offsetU = 0.4f, scaleU = 3f, scaleV = 3f)

        val pbr = samplePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT_ROUGHNESS to ccRoughTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT_ROUGHNESS to transformB,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertTrue(plan.hasAnyId)
        assertEquals(ccRoughTex, plan.clearcoatId)
        assertEquals(transformB, plan.clearcoatKhr)
        assertEquals(2f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenRoughTex, plan.sheenId)
        assertEquals(transformA, plan.sheenKhr)
        assertEquals(2f, plan.sheenChannelMask, 1e-6f)
        assertFalse(plan.sheenUsesSrgb)
    }

    @Test
    fun mismatchedTransformsOrDifferentIdsFallBackToPrimaryMask1() {
        val ccTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val otherSheenRoughTex = UUID.randomUUID()
        val transformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 3f)
        val transformB = TextureTransform(offsetU = 0.5f, scaleU = 4f, scaleV = 4f)

        val mismatchedTransformPbr = samplePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformB,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformB,
            ),
        )
        val mismatchedTransformPlan = resolveExtendedPbrPlan(
            pbr = mismatchedTransformPbr,
            allowExtendedPbr = true,
        ) { resolved, slot -> resolved.textures[slot] }

        assertEquals(ccTex, mismatchedTransformPlan.clearcoatId)
        assertEquals(transformA, mismatchedTransformPlan.clearcoatKhr)
        assertEquals(1f, mismatchedTransformPlan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenTex, mismatchedTransformPlan.sheenId)
        assertEquals(transformA, mismatchedTransformPlan.sheenKhr)
        assertEquals(1f, mismatchedTransformPlan.sheenChannelMask, 1e-6f)
        assertTrue(mismatchedTransformPlan.sheenUsesSrgb)

        val differentIdPbr = samplePbr(
            textures = mapOf(
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to otherSheenRoughTex,
            ),
            transforms = mapOf(
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
            ),
        )
        val differentIdPlan = resolveExtendedPbrPlan(
            pbr = differentIdPbr,
            allowExtendedPbr = true,
        ) { resolved, slot -> resolved.textures[slot] }

        assertEquals(sheenTex, differentIdPlan.sheenId)
        assertEquals(transformA, differentIdPlan.sheenKhr)
        assertEquals(1f, differentIdPlan.sheenChannelMask, 1e-6f)
        assertTrue(differentIdPlan.sheenUsesSrgb)
    }

    @Test
    fun earlyExitGuardsShortCircuitWithoutInvokingSlotResolver() {
        val ccTex = UUID.randomUUID()
        val baseColorTex = UUID.randomUUID()
        val extendedPbr = samplePbr(textures = mapOf(TextureSlot.CLEARCOAT to ccTex))
        val baseOnlyPbr = samplePbr(textures = mapOf(TextureSlot.BASE_COLOR to baseColorTex))
        val legacySpecularPbr = samplePbr(
            textures = mapOf(TextureSlot.CLEARCOAT to ccTex),
            legacySpecular = LegacySpecularParams(specMap = UUID.randomUUID()),
        )

        var invocations = 0
        val countingResolver: (ResolvedPbr, TextureSlot) -> UUID? = { resolved, slot ->
            invocations++
            resolved.textures[slot]
        }

        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(null, true, countingResolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(extendedPbr, false, countingResolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(baseOnlyPbr, true, countingResolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(legacySpecularPbr, true, countingResolver))
        assertEquals(0, invocations)

        assertEquals(ExtendedPbrPlan(), resolveBuildStudioExtendedPbrPlan(legacySpecularPbr, allowExtendedPbr = true))
    }

    @Test
    fun buildStudioHelperFiltersNullUuidAndLiveEffectiveSlotTextureHandlesMediaOverrides() {
        val ccTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val remappedSheenTex = UUID.randomUUID()
        val emissiveTex = UUID.randomUUID()
        val mediaId = UUID.randomUUID()

        val nullIdPbr = samplePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to FaceAppearance.NULL_ID,
                TextureSlot.CLEARCOAT_ROUGHNESS to FaceAppearance.NULL_ID,
                TextureSlot.CLEARCOAT_NORMAL to FaceAppearance.NULL_ID,
                TextureSlot.SHEEN_COLOR to FaceAppearance.NULL_ID,
                TextureSlot.SHEEN_ROUGHNESS to FaceAppearance.NULL_ID,
                TextureSlot.ANISOTROPY to FaceAppearance.NULL_ID,
            ),
        )
        val filteredPlan = resolveBuildStudioExtendedPbrPlan(nullIdPbr, allowExtendedPbr = true)
        assertFalse(filteredPlan.hasAnyId)
        assertEquals(0f, filteredPlan.clearcoatChannelMask, 1e-6f)
        assertEquals(0f, filteredPlan.sheenChannelMask, 1e-6f)
        assertFalse(filteredPlan.sheenUsesSrgb)

        val mediaAndExtendedPbr = samplePbr(
            textures = mapOf(
                TextureSlot.EMISSIVE to emissiveTex,
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
            ),
        )
        // Verify effectiveSlotTexture overrides EMISSIVE with mediaId without altering extended PBR slots,
        // and secondary-ID remapping (e.g. BOM resolution) applies to all resolved slots.
        assertEquals(mediaId, effectiveSlotTexture(mediaAndExtendedPbr, TextureSlot.EMISSIVE, mediaId))
        val livePlan = resolveExtendedPbrPlan(
            pbr = mediaAndExtendedPbr,
            allowExtendedPbr = true,
        ) { resolved, slot ->
            val rawId = effectiveSlotTexture(resolved, slot, mediaId)
            if (rawId == sheenTex) remappedSheenTex else rawId
        }
        assertEquals(ccTex, livePlan.clearcoatId)
        assertEquals(3f, livePlan.clearcoatChannelMask, 1e-6f)
        assertEquals(remappedSheenTex, livePlan.sheenId)
        assertEquals(3f, livePlan.sheenChannelMask, 1e-6f)
        assertTrue(livePlan.sheenUsesSrgb)
    }
}
