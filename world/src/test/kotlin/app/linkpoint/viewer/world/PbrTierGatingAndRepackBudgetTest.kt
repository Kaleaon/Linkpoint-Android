package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.OrmRepackKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class PbrTierGatingAndRepackBudgetTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun richExtendedAndRefractivePbr(): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.5f,
        roughness = 0.4f,
        emissive = floatArrayOf(0.2f, 0.2f, 0.2f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = mapOf(
            TextureSlot.BASE_COLOR to UUID.randomUUID(),
            TextureSlot.NORMAL to UUID.randomUUID(),
            TextureSlot.METALLIC_ROUGHNESS to UUID.randomUUID(),
            TextureSlot.OCCLUSION to UUID.randomUUID(),
            TextureSlot.EMISSIVE to UUID.randomUUID(),
            TextureSlot.SPECULAR to UUID.randomUUID(),
            TextureSlot.CLEARCOAT to UUID.randomUUID(),
            TextureSlot.CLEARCOAT_ROUGHNESS to UUID.randomUUID(),
            TextureSlot.CLEARCOAT_NORMAL to UUID.randomUUID(),
            TextureSlot.SHEEN_COLOR to UUID.randomUUID(),
            TextureSlot.SHEEN_ROUGHNESS to UUID.randomUUID(),
            TextureSlot.ANISOTROPY to UUID.randomUUID(),
            TextureSlot.IRIDESCENCE to UUID.randomUUID(),
            TextureSlot.IRIDESCENCE_THICKNESS to UUID.randomUUID(),
        ),
        transforms = mapOf(
            TextureSlot.METALLIC_ROUGHNESS to TextureTransform(scaleU = 1f, scaleV = 1f),
            TextureSlot.OCCLUSION to TextureTransform(scaleU = 2f, scaleV = 2f),
        ),
        occlusionStrength = 0.8f,
        transmissionFactor = 0.7f,
        transmissionTextureId = UUID.randomUUID(),
        thicknessFactor = 0.3f,
        thicknessTextureId = UUID.randomUUID(),
    )

    @Test
    fun `resolveExtendedPbrPlanForPolicy returns empty plan on CONSTRAINED even when allowSecondaryMaps and hasExtendedPbrTextures are true`() {
        val pbr = richExtendedAndRefractivePbr()
        assertTrue(pbr.hasExtendedPbrTextures)

        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertTrue(constrainedPolicy.allowSecondaryMaterialMaps)
        assertFalse(constrainedPolicy.allowExtendedPbr)

        val resolverCalls = AtomicInteger(0)
        val constrainedPlan = resolveExtendedPbrPlanForPolicy(
            pbr = pbr,
            mediaId = null,
            allowSecondaryMaps = true,
            allowExtendedPbr = constrainedPolicy.allowExtendedPbr,
        ) { id ->
            resolverCalls.incrementAndGet()
            id
        }

        assertFalse("CONSTRAINED must return an empty ExtendedPbrPlan", constrainedPlan.hasAnyId)
        assertNull(constrainedPlan.clearcoatId)
        assertNull(constrainedPlan.clearcoatNormalId)
        assertNull(constrainedPlan.sheenId)
        assertNull(constrainedPlan.anisotropyId)
        assertNull(constrainedPlan.iridescenceId)
        assertNull(constrainedPlan.iridescenceThicknessId)
        assertEquals("CONSTRAINED must never invoke secondary resolver for disabled extended maps", 0, resolverCalls.get())
    }

    @Test
    fun `resolveExtendedPbrPlanForPolicy preserves all extended PBR maps on STANDARD and HIGH_END`() {
        val pbr = richExtendedAndRefractivePbr()
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val policy = RenderTierPolicy.forTier(tier)
            assertTrue(policy.allowExtendedPbr)
            val plan = resolveExtendedPbrPlanForPolicy(
                pbr = pbr,
                mediaId = null,
                allowSecondaryMaps = true,
                allowExtendedPbr = policy.allowExtendedPbr,
            ) { id -> id }

            assertTrue("$tier must resolve extended PBR maps", plan.hasAnyId)
            assertEquals(pbr.textures[TextureSlot.CLEARCOAT], plan.clearcoatId)
            assertEquals(pbr.textures[TextureSlot.CLEARCOAT_NORMAL], plan.clearcoatNormalId)
            assertEquals(pbr.textures[TextureSlot.SHEEN_COLOR], plan.sheenId)
            assertEquals(pbr.textures[TextureSlot.ANISOTROPY], plan.anisotropyId)
            assertEquals(pbr.textures[TextureSlot.IRIDESCENCE], plan.iridescenceId)
            assertEquals(pbr.textures[TextureSlot.IRIDESCENCE_THICKNESS], plan.iridescenceThicknessId)
        }
    }

    @Test
    fun `resolveRefractionTextureIds suppresses transmission and thickness on CONSTRAINED and preserves them on STANDARD`() {
        val transmissionId = UUID.randomUUID()
        val thicknessId = UUID.randomUUID()
        val constrainedCalls = AtomicInteger(0)

        val (constrainedTrans, constrainedThick) = resolveRefractionTextureIds(
            allowSecondaryMaps = true,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED),
            rawTransmissionId = transmissionId,
            rawThicknessId = thicknessId,
        ) { id ->
            constrainedCalls.incrementAndGet()
            id
        }
        assertNull(constrainedTrans)
        assertNull(constrainedThick)
        assertEquals("CONSTRAINED must not resolve refraction texture IDs", 0, constrainedCalls.get())

        val (standardTrans, standardThick) = resolveRefractionTextureIds(
            allowSecondaryMaps = true,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            rawTransmissionId = transmissionId,
            rawThicknessId = thicknessId,
        ) { id -> id }
        assertEquals(transmissionId, standardTrans)
        assertEquals(thicknessId, standardThick)

        val (disabledSecondaryTrans, disabledSecondaryThick) = resolveRefractionTextureIds(
            allowSecondaryMaps = false,
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.STANDARD),
            rawTransmissionId = transmissionId,
            rawThicknessId = thicknessId,
        ) { id -> id }
        assertNull(disabledSecondaryTrans)
        assertNull(disabledSecondaryThick)
    }

    @Test
    fun `isOrmRepackEligible and peekOrmRepackSelection skip repacking when allowExtendedPbr is false`() {
        val pbr = richExtendedAndRefractivePbr()
        val mrId = pbr.textures[TextureSlot.METALLIC_ROUGHNESS]!!
        val occId = pbr.textures[TextureSlot.OCCLUSION]!!
        val mrSentinel = "mr-tex"
        val occSentinel = "occ-tex"

        assertFalse(
            "CONSTRAINED must not mark ORM repack eligible even if wantsExtendedPbr is true",
            isOrmRepackEligible(
                pbr = pbr,
                wantsExtendedPbr = true,
                mrId = mrId,
                occlusionId = occId,
                allowExtendedPbr = RenderTierPolicy.CONSTRAINED.allowExtendedPbr,
            ),
        )
        assertTrue(
            "STANDARD must keep ORM repack eligible when extended PBR is active",
            isOrmRepackEligible(
                pbr = pbr,
                wantsExtendedPbr = true,
                mrId = mrId,
                occlusionId = occId,
                allowExtendedPbr = RenderTierPolicy.STANDARD.allowExtendedPbr,
            ),
        )

        val peekCalls = AtomicInteger(0)
        val constrainedSelection = peekOrmRepackSelection(
            pbr = pbr,
            wantsExtendedPbr = true,
            mrId = mrId,
            occlusionId = occId,
            mrTex = mrSentinel,
            occlusionTex = occSentinel,
            secondaryTargetDim = 256,
            allowExtendedPbr = RenderTierPolicy.CONSTRAINED.allowExtendedPbr,
        ) { _: OrmRepackKey ->
            peekCalls.incrementAndGet()
            "packed-orm" to TextureTransform()
        }
        assertFalse(constrainedSelection.usingPackedOrm)
        assertFalse(constrainedSelection.needsPacking)
        assertSame(mrSentinel, constrainedSelection.mrTexture)
        assertSame(occSentinel, constrainedSelection.occlusionTexture)
        assertEquals("CONSTRAINED must never peek or upload packed ORM", 0, peekCalls.get())

        val standardSelection = peekOrmRepackSelection(
            pbr = pbr,
            wantsExtendedPbr = true,
            mrId = mrId,
            occlusionId = occId,
            mrTex = mrSentinel,
            occlusionTex = occSentinel,
            secondaryTargetDim = 512,
            allowExtendedPbr = RenderTierPolicy.STANDARD.allowExtendedPbr,
        ) { _: OrmRepackKey ->
            peekCalls.incrementAndGet()
            "packed-orm" to TextureTransform()
        }
        assertTrue(standardSelection.usingPackedOrm)
        assertEquals("packed-orm", standardSelection.mrTexture)
        assertEquals("packed-orm", standardSelection.occlusionTexture)
        assertEquals(1, peekCalls.get())
    }

    @Test
    fun `computeStaticCandidateFingerprintPlan disables extended PBR and refraction on CONSTRAINED while preserving base secondary maps`() {
        val budget = AdaptiveFrameGovernor(deviceTier = DeviceTier.STANDARD).currentSnapshot
        val constrainedPlan = computeStaticCandidateFingerprintPlan(
            scale = Vec3(1f, 1f, 1f),
            localHalfExtents = Vec3(1f, 1f, 1f),
            distMeters = 10f,
            maxTextureDimension = 1024,
            sig = 42,
            meshLod = "HIGH",
            castShadows = true,
            tierPolicy = RenderTierPolicy.CONSTRAINED,
            budget = budget,
            allowLitBlend = false,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )
        val standardPlan = computeStaticCandidateFingerprintPlan(
            scale = Vec3(1f, 1f, 1f),
            localHalfExtents = Vec3(1f, 1f, 1f),
            distMeters = 10f,
            maxTextureDimension = 1024,
            sig = 42,
            meshLod = "HIGH",
            castShadows = true,
            tierPolicy = RenderTierPolicy.STANDARD,
            budget = budget,
            allowLitBlend = false,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )

        assertTrue("CONSTRAINED within 24 m preserves base secondary maps", constrainedPlan.fingerprint.allowSecondaryMaps)
        assertEquals(RenderTierPolicy.CONSTRAINED_SECONDARY_MAP_MAX_DIMENSION, constrainedPlan.fingerprint.secondaryTargetMaxDimension)
        assertFalse(constrainedPlan.fingerprint.allowExtendedPbr)
        assertFalse(constrainedPlan.fingerprint.allowScreenSpaceRefraction)

        assertTrue(standardPlan.fingerprint.allowSecondaryMaps)
        assertTrue(standardPlan.fingerprint.allowExtendedPbr)
        assertTrue(standardPlan.fingerprint.allowScreenSpaceRefraction)
        assertNotEquals(constrainedPlan.fingerprint, standardPlan.fingerprint)
    }

    @Test
    fun `flushDisabledPbrRepackCachesForTierPolicy flushes ORM and refraction caches on downgrade to CONSTRAINED only`() {
        var ormFlushes = 0
        var refractFlushes = 0

        flushDisabledPbrRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.STANDARD,
            flushOrmRepackCaches = { ormFlushes++ },
            flushRefractionRepackCaches = { refractFlushes++ },
        )
        assertEquals(0, ormFlushes)
        assertEquals(0, refractFlushes)

        flushDisabledPbrRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.HIGH_END,
            flushOrmRepackCaches = { ormFlushes++ },
            flushRefractionRepackCaches = { refractFlushes++ },
        )
        assertEquals(0, ormFlushes)
        assertEquals(0, refractFlushes)

        flushDisabledPbrRepackCachesForTierPolicy(
            tierPolicy = RenderTierPolicy.CONSTRAINED,
            flushOrmRepackCaches = { ormFlushes++ },
            flushRefractionRepackCaches = { refractFlushes++ },
        )
        assertEquals(1, ormFlushes)
        assertEquals(1, refractFlushes)
    }
}
