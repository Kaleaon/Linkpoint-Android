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

    private val transformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 3f)
    private val transformB = TextureTransform(offsetU = 0.5f, scaleU = 4f, scaleV = 4f)

    private fun resolvedPbr(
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
    fun `packed clearcoat and sheen emit mask 3f with all extended slot transforms`() {
        val ccTex = UUID.randomUUID()
        val ccNormTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val anisoTex = UUID.randomUUID()
        val iridTex = UUID.randomUUID()
        val iridThickTex = UUID.randomUUID()
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.CLEARCOAT_NORMAL to ccNormTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
                TextureSlot.ANISOTROPY to anisoTex,
                TextureSlot.IRIDESCENCE to iridTex,
                TextureSlot.IRIDESCENCE_THICKNESS to iridThickTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformA,
                TextureSlot.CLEARCOAT_NORMAL to transformB,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
                TextureSlot.ANISOTROPY to transformB,
                TextureSlot.IRIDESCENCE to transformA,
                TextureSlot.IRIDESCENCE_THICKNESS to transformB,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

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
        assertEquals(iridTex, plan.iridescenceId)
        assertEquals(transformA, plan.iridescenceKhr)
        assertEquals(iridThickTex, plan.iridescenceThicknessId)
        assertEquals(transformB, plan.iridescenceThicknessKhr)
        assertTrue(plan.hasAnyId)
    }

    @Test
    fun `split clearcoat and sheen with packable transforms request packed mask 3f`() {
        val ccTex = UUID.randomUUID()
        val ccRoughTex = UUID.randomUUID()
        val sheenColorTex = UUID.randomUUID()
        val sheenRoughTex = UUID.randomUUID()
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccRoughTex,
                TextureSlot.SHEEN_COLOR to sheenColorTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformA,
                TextureSlot.SHEEN_COLOR to transformB,
                TextureSlot.SHEEN_ROUGHNESS to transformB,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertEquals(ccTex, plan.clearcoatId)
        assertEquals(transformA, plan.clearcoatKhr)
        assertEquals(ccRoughTex, plan.clearcoatRoughnessId)
        assertEquals(transformA, plan.clearcoatRoughnessKhr)
        assertTrue(plan.clearcoatNeedsPacked)
        assertEquals(3f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenColorTex, plan.sheenId)
        assertEquals(transformB, plan.sheenKhr)
        assertEquals(sheenRoughTex, plan.sheenRoughnessId)
        assertEquals(transformB, plan.sheenRoughnessKhr)
        assertTrue(plan.sheenNeedsPacked)
        assertEquals(3f, plan.sheenChannelMask, 1e-6f)
        assertTrue(plan.sheenUsesSrgb)
    }

    @Test
    fun `primary only clearcoat and sheen emit mask 1f and sRGB sheen`() {
        val ccTex = UUID.randomUUID()
        val sheenColorTex = UUID.randomUUID()
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.SHEEN_COLOR to sheenColorTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.SHEEN_COLOR to transformB,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertEquals(ccTex, plan.clearcoatId)
        assertEquals(transformA, plan.clearcoatKhr)
        assertNull(plan.clearcoatRoughnessId)
        assertFalse(plan.clearcoatNeedsPacked)
        assertEquals(1f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenColorTex, plan.sheenId)
        assertEquals(transformB, plan.sheenKhr)
        assertNull(plan.sheenRoughnessId)
        assertFalse(plan.sheenNeedsPacked)
        assertEquals(1f, plan.sheenChannelMask, 1e-6f)
        assertTrue(plan.sheenUsesSrgb)
    }

    @Test
    fun `roughness only clearcoat and sheen emit mask 2f and linear sheen`() {
        val ccRoughTex = UUID.randomUUID()
        val sheenRoughTex = UUID.randomUUID()
        val pbr = resolvedPbr(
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

        assertEquals(ccRoughTex, plan.clearcoatId)
        assertEquals(transformB, plan.clearcoatKhr)
        assertEquals(2f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenRoughTex, plan.sheenId)
        assertEquals(transformA, plan.sheenKhr)
        assertEquals(2f, plan.sheenChannelMask, 1e-6f)
        assertFalse(plan.sheenUsesSrgb)
    }

    @Test
    fun `non-periodic mismatched KHR_texture_transform falls back to primary mask 1f`() {
        val ccTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val nonPeriodicTransform = TextureTransform(offsetU = 0.25f, scaleU = 1.5f, scaleV = 2.5f, rotation = 0.3f)
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to nonPeriodicTransform,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to nonPeriodicTransform,
            ),
        )

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            resolved.textures[slot]
        }

        assertEquals(ccTex, plan.clearcoatId)
        assertEquals(transformA, plan.clearcoatKhr)
        assertNull(plan.clearcoatRoughnessId)
        assertFalse(plan.clearcoatNeedsPacked)
        assertEquals(1f, plan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenTex, plan.sheenId)
        assertEquals(transformA, plan.sheenKhr)
        assertNull(plan.sheenRoughnessId)
        assertFalse(plan.sheenNeedsPacked)
        assertEquals(1f, plan.sheenChannelMask, 1e-6f)
        assertTrue(plan.sheenUsesSrgb)
    }

    @Test
    fun `early exit guards skip resolveSlotId for null disabled non-extended and legacySpecular faces`() {
        val ccTex = UUID.randomUUID()
        val extendedPbr = resolvedPbr(textures = mapOf(TextureSlot.CLEARCOAT to ccTex))
        val nonExtendedPbr = resolvedPbr(textures = mapOf(TextureSlot.BASE_COLOR to ccTex))
        val legacySpecularPbr = resolvedPbr(
            textures = mapOf(TextureSlot.CLEARCOAT to ccTex),
            legacySpecular = LegacySpecularParams(),
        )

        var invocations = 0
        val resolver: (ResolvedPbr, TextureSlot) -> UUID? = { resolved, slot ->
            invocations++
            resolved.textures[slot]
        }

        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(pbr = null, allowExtendedPbr = true, resolveSlotId = resolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(pbr = extendedPbr, allowExtendedPbr = false, resolveSlotId = resolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(pbr = nonExtendedPbr, allowExtendedPbr = true, resolveSlotId = resolver))
        assertEquals(ExtendedPbrPlan(), resolveExtendedPbrPlan(pbr = legacySpecularPbr, allowExtendedPbr = true, resolveSlotId = resolver))
        assertEquals(0, invocations)
    }

    @Test
    fun `resolveBuildStudioExtendedPbrPlan filters FaceAppearance NULL_ID`() {
        val sheenRoughTex = UUID.randomUUID()
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to FaceAppearance.NULL_ID,
                TextureSlot.CLEARCOAT_NORMAL to FaceAppearance.NULL_ID,
                TextureSlot.SHEEN_COLOR to FaceAppearance.NULL_ID,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughTex,
                TextureSlot.ANISOTROPY to FaceAppearance.NULL_ID,
                TextureSlot.IRIDESCENCE to FaceAppearance.NULL_ID,
                TextureSlot.IRIDESCENCE_THICKNESS to FaceAppearance.NULL_ID,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT_NORMAL to transformA,
                TextureSlot.ANISOTROPY to transformB,
                TextureSlot.IRIDESCENCE to transformA,
                TextureSlot.IRIDESCENCE_THICKNESS to transformB,
            ),
        )

        val plan = resolveBuildStudioExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true)

        assertNull(plan.clearcoatId)
        assertNull(plan.clearcoatKhr)
        assertEquals(0f, plan.clearcoatChannelMask, 1e-6f)
        assertNull(plan.clearcoatNormalId)
        assertNull(plan.clearcoatNormalKhr)
        assertEquals(sheenRoughTex, plan.sheenId)
        assertEquals(TextureTransform(), plan.sheenKhr)
        assertEquals(2f, plan.sheenChannelMask, 1e-6f)
        assertFalse(plan.sheenUsesSrgb)
        assertNull(plan.anisotropyId)
        assertNull(plan.anisotropyKhr)
        assertNull(plan.iridescenceId)
        assertNull(plan.iridescenceKhr)
        assertNull(plan.iridescenceThicknessId)
        assertNull(plan.iridescenceThicknessKhr)
    }

    @Test
    fun `effectiveSlotTexture media override preserves extended PBR slots and supports live secondary resolver`() {
        val ccTex = UUID.randomUUID()
        val remappedCcTex = UUID.randomUUID()
        val emissiveTex = UUID.randomUUID()
        val mediaTex = UUID.randomUUID()
        val pbr = resolvedPbr(
            textures = mapOf(
                TextureSlot.EMISSIVE to emissiveTex,
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
            ),
        )

        // Media override affects EMISSIVE only, leaving extended PBR slots intact.
        assertEquals(mediaTex, effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, mediaTex))
        assertEquals(ccTex, effectiveSlotTexture(pbr, TextureSlot.CLEARCOAT, mediaTex))

        val plan = resolveExtendedPbrPlan(pbr = pbr, allowExtendedPbr = true) { resolved, slot ->
            val rawId = effectiveSlotTexture(resolved, slot, mediaTex)
            if (rawId == ccTex) remappedCcTex else rawId
        }

        assertEquals(remappedCcTex, plan.clearcoatId)
        assertEquals(TextureTransform(), plan.clearcoatKhr)
        assertEquals(3f, plan.clearcoatChannelMask, 1e-6f)
    }
}
