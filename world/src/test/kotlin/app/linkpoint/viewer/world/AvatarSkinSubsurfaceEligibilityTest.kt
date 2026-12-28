package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class AvatarSkinSubsurfaceEligibilityTest {

    @Test
    fun `classic system avatar skin faces include head, upper, and lower while excluding eyes`() {
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_HEAD))
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_UPPER))
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_LOWER))
        assertFalse(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_EYES))
        assertFalse(isClassicAvatarSkinFace(-1))
        assertFalse(isClassicAvatarSkinFace(99))
    }

    @Test
    fun `non-PBR BoM skin face eligibility excludes explicit PBR, legacy specular, shininess, HUD, and fullbright`() {
        assertTrue(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = null,
                hud = false,
                fullbright = false,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = false,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = null,
                hud = false,
                fullbright = false,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = LitMaterial.AVATAR_SKIN_PBR,
                legacyMaterial = null,
                hud = false,
                fullbright = false,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = LegacyMaterial(),
                hud = false,
                fullbright = false,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = null,
                hud = true,
                fullbright = false,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = null,
                hud = false,
                fullbright = true,
                shininess = 0,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.HEAD_BAKED,
                pbr = null,
                legacyMaterial = null,
                hud = false,
                fullbright = false,
                shininess = 1,
            ),
        )
    }

    @Test
    fun `BoM skin eligibility accepts known skin channels and excludes eyes hair skirt and arbitrary auxiliary bakes`() {
        val knownSkinSlots = setOf(
            AvatarTextureSlots.HEAD_BAKED,
            AvatarTextureSlots.UPPER_BAKED,
            AvatarTextureSlots.LOWER_BAKED,
            AvatarTextureSlots.LEFTARM_BAKED,
            AvatarTextureSlots.LEFTLEG_BAKED,
        )
        for (channel in AvatarTextureSlots.BOM_CHANNELS) {
            assertEquals(
                knownSkinSlots.contains(channel.bakedSlot),
                isNonPbrBomSkinFace(isBom = true, bomSlot = channel.bakedSlot, pbr = null, legacyMaterial = null),
            )
        }
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = null, pbr = null, legacyMaterial = null))
    }

    @Test
    fun `isAvatarSkinSubsurfaceAllowed gates on tier policy, material readiness, power, budget, and thermal state`() {
        assertTrue(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = true,
            ),
        )
        assertTrue(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.HIGH_END,
                materialReady = true,
            ),
        )
        assertTrue(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = true,
                batterySaverActive = false,
                budgetTier = BudgetTier.BALANCED,
                thermalThrottling = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.CONSTRAINED,
                materialReady = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = true,
                batterySaverActive = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = true,
                budgetTier = BudgetTier.CONSERVE,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
                tierPolicy = RenderTierPolicy.STANDARD,
                materialReady = true,
                thermalThrottling = true,
            ),
        )
    }

    @Test
    fun `Materials cache caps bound avatar skin subsurface caches per DeviceTier`() {
        val constrainedCaps = Materials.cacheCapsFor(DeviceTier.CONSTRAINED)
        assertEquals(0, constrainedCaps.maxAvatarSkinSss)
        assertEquals(0, constrainedCaps.maxAvatarSkinSssMask)

        val standardCaps = Materials.cacheCapsFor(DeviceTier.STANDARD)
        assertEquals(RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_INSTANCES, standardCaps.maxAvatarSkinSss)
        assertEquals(RenderTierPolicy.STANDARD_MAX_AVATAR_SKIN_SSS_MASK_INSTANCES, standardCaps.maxAvatarSkinSssMask)

        val clampedConstrained = Materials.clampCacheCaps(
            deviceTier = DeviceTier.CONSTRAINED,
            maxUnlit = 512,
            maxLit = 512,
            maxLitMasked = 256,
            maxLitBlend = 256,
            maxAvatarSkinSss = 128,
            maxAvatarSkinSssMask = 64,
        )
        assertEquals(0, clampedConstrained.maxAvatarSkinSss)
        assertEquals(0, clampedConstrained.maxAvatarSkinSssMask)
    }

    @Test
    fun `LitMaterialKey distinguishes subsurface opaque and masked instances from standard lit instances`() {
        val app = FaceAppearance(
            textureId = UUID(0L, 0L),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val pbr: ResolvedPbr = LitMaterial.AVATAR_SKIN_PBR
        val identity = TextureTransform()

        val opaqueLit = LitMaterialKey.ofOpaque(
            app = app,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        val opaqueSss = LitMaterialKey.ofSubsurface(
            app = app,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        val maskedLit = LitMaterialKey.ofMasked(
            app = app,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            cutoff = 0.5f,
        )
        val maskedSss = LitMaterialKey.ofSubsurfaceMasked(
            app = app,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            cutoff = 0.5f,
        )

        assertNotEquals(opaqueLit, opaqueSss)
        assertNotEquals(maskedLit, maskedSss)
        assertNotEquals(opaqueSss, maskedSss)
        assertTrue(opaqueSss.subsurface)
        assertFalse(opaqueSss.masked)
        assertTrue(maskedSss.subsurface)
        assertTrue(maskedSss.masked)
    }
}
