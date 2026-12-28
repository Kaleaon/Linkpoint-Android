package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Unit tests for classic system avatar body face shader routing ([resolveOfflineClassicBodyFace]),
 * studio shadow flag resolution ([resolveStudioFaceShadowFlags]), and lighting preset dirty-flag
 * invalidation ([markOfflineLightingPresetDirty]) in the Offline Dressing Room.
 */
class OfflineDressingRoomClassicBodyShaderTest {

    private val opaqueTexId = UUID.randomUUID()
    private val maskedTexId = UUID.randomUUID()
    private val transparentTexId = UUID.randomUUID()

    private val decodedTextures: Map<UUID, TextureData> = mapOf(
        opaqueTexId to TextureData(2, 2, hasAlpha = false, levels = listOf(ByteArray(16)), isFullyTransparent = false),
        maskedTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = false),
        transparentTexId to TextureData(2, 2, hasAlpha = true, levels = listOf(ByteArray(16)), isFullyTransparent = true),
    )

    @Test
    fun litSkinFacesUseOpaqueOrMaskedLitAndRespectSubsurfaceReadiness() {
        val skinFaces = listOf(
            AvatarBodyMesh.FACE_HEAD,
            AvatarBodyMesh.FACE_UPPER,
            AvatarBodyMesh.FACE_LOWER,
        )
        for (faceIdx in skinFaces) {
            val opaquePbr = resolveOfflineClassicBodyFace(
                isBomHidden = false,
                rawTextureId = opaqueTexId,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = decodedTextures,
                faceIndex = faceIdx,
                allowLit = true,
                allowOpaqueSubsurface = false,
                allowMaskedSubsurface = true,
            )
            assertFalse(opaquePbr.skip)
            assertEquals(opaqueTexId, opaquePbr.textureId)
            assertFalse(opaquePbr.masked)
            assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, opaquePbr.shader)
            assertFalse(opaquePbr.useSubsurface)

            val opaqueSss = resolveOfflineClassicBodyFace(
                isBomHidden = false,
                rawTextureId = opaqueTexId,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = decodedTextures,
                faceIndex = faceIdx,
                allowLit = true,
                allowOpaqueSubsurface = true,
                allowMaskedSubsurface = false,
            )
            assertFalse(opaqueSss.skip)
            assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, opaqueSss.shader)
            assertTrue(opaqueSss.useSubsurface)

            val maskedPbr = resolveOfflineClassicBodyFace(
                isBomHidden = false,
                rawTextureId = maskedTexId,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = decodedTextures,
                faceIndex = faceIdx,
                allowLit = true,
                allowOpaqueSubsurface = true,
                allowMaskedSubsurface = false,
            )
            assertFalse(maskedPbr.skip)
            assertTrue(maskedPbr.masked)
            assertEquals(0.5f, maskedPbr.cutoff, 1e-5f)
            assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskedPbr.shader)
            assertFalse(maskedPbr.useSubsurface)

            val maskedSss = resolveOfflineClassicBodyFace(
                isBomHidden = false,
                rawTextureId = maskedTexId,
                appearance = null,
                avatarObjectTextures = null,
                decodedTextures = decodedTextures,
                faceIndex = faceIdx,
                allowLit = true,
                allowOpaqueSubsurface = false,
                allowMaskedSubsurface = true,
            )
            assertFalse(maskedSss.skip)
            assertTrue(maskedSss.masked)
            assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskedSss.shader)
            assertTrue(maskedSss.useSubsurface)
        }
    }

    @Test
    fun litEyeFaceNeverUsesSubsurfaceEvenWhenReady() {
        val opaqueEyes = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_EYES,
            allowLit = true,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertFalse(opaqueEyes.skip)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, opaqueEyes.shader)
        assertFalse(opaqueEyes.useSubsurface)

        val maskedEyes = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = maskedTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_EYES,
            allowLit = true,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertFalse(maskedEyes.skip)
        assertTrue(maskedEyes.masked)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, maskedEyes.shader)
        assertFalse(maskedEyes.useSubsurface)
    }

    @Test
    fun unlitFallbackSelectsUnlitShadersAndDisablesSubsurface() {
        val opaqueUnlit = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_HEAD,
            allowLit = false,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertFalse(opaqueUnlit.skip)
        assertFalse(opaqueUnlit.masked)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, opaqueUnlit.shader)
        assertFalse(opaqueUnlit.useSubsurface)

        val maskedUnlit = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = maskedTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = false,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertFalse(maskedUnlit.skip)
        assertTrue(maskedUnlit.masked)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK, maskedUnlit.shader)
        assertFalse(maskedUnlit.useSubsurface)
    }

    @Test
    fun skippedClassicBodyFacesResolveToHiddenWithoutSubsurface() {
        val bomHidden = resolveOfflineClassicBodyFace(
            isBomHidden = true,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = true,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertTrue(bomHidden.skip)
        assertNull(bomHidden.textureId)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.HIDDEN, bomHidden.shader)
        assertFalse(bomHidden.useSubsurface)

        val invisible = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = AvatarTextureSlots.IMG_INVISIBLE,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_HEAD,
            allowLit = true,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertTrue(invisible.skip)
        assertNull(invisible.textureId)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.HIDDEN, invisible.shader)
        assertFalse(invisible.useSubsurface)

        val transparent = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = transparentTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_LOWER,
            allowLit = true,
            allowOpaqueSubsurface = true,
            allowMaskedSubsurface = true,
        )
        assertTrue(transparent.skip)
        assertNull(transparent.textureId)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.HIDDEN, transparent.shader)
        assertFalse(transparent.useSubsurface)
    }

    @Test
    fun renderTierPolicyAndMaterialReadinessGateSubsurfaceSelection() {
        val constrainedAllowed = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED),
            materialReady = true,
        )
        val highEndNotReady = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.HIGH_END),
            materialReady = false,
        )
        val highEndReady = WorldRenderOptimization.isAvatarSkinSubsurfaceAllowed(
            tierPolicy = RenderTierPolicy.forTier(DeviceTier.HIGH_END),
            materialReady = true,
        )

        assertFalse(constrainedAllowed)
        assertFalse(highEndNotReady)
        assertTrue(highEndReady)

        val decisionConstrained = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_HEAD,
            allowLit = true,
            allowOpaqueSubsurface = constrainedAllowed,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, decisionConstrained.shader)
        assertFalse(decisionConstrained.useSubsurface)

        val decisionHighEndReady = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_HEAD,
            allowLit = true,
            allowOpaqueSubsurface = highEndReady,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, decisionHighEndReady.shader)
        assertTrue(decisionHighEndReady.useSubsurface)
    }

    @Test
    fun shadowFlagsFollowResolvedClassicBodyShader() {
        val litOpaque = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = true,
        )
        val litMasked = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = maskedTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = true,
        )
        val unlitOpaque = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = opaqueTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = false,
        )
        val unlitMasked = resolveOfflineClassicBodyFace(
            isBomHidden = false,
            rawTextureId = maskedTexId,
            appearance = null,
            avatarObjectTextures = null,
            decodedTextures = decodedTextures,
            faceIndex = AvatarBodyMesh.FACE_UPPER,
            allowLit = false,
        )

        assertEquals(StudioFaceShadowFlags(castShadows = true, receiveShadows = true), resolveStudioFaceShadowFlags(litOpaque.shader))
        assertEquals(StudioFaceShadowFlags(castShadows = true, receiveShadows = true), resolveStudioFaceShadowFlags(litMasked.shader))
        assertEquals(StudioFaceShadowFlags(castShadows = false, receiveShadows = false), resolveStudioFaceShadowFlags(unlitOpaque.shader))
        assertEquals(StudioFaceShadowFlags(castShadows = false, receiveShadows = false), resolveStudioFaceShadowFlags(unlitMasked.shader))
    }

    @Test
    fun lightingPresetSwitchMarksSceneDirtyOnlyWhenLitMaterialsUnsupported() {
        var postedCallbacks = 0
        val scheduler = DressingRoomFrameScheduler(
            postFrameCallback = { postedCallbacks++ },
            removeFrameCallback = {},
        )
        val vsync60 = AdaptiveVSyncController().resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = DevicePowerState(),
            deviceTier = DeviceTier.STANDARD,
        )
        scheduler.onStarted()
        scheduler.onSurfaceReady()
        // Drain initial dirty flags via a rendered frame.
        val rendered = scheduler.onDoFrame(
            frameTimeNanos = 1_000_000_000L,
            vsyncDecision = vsync60,
        ) { _, _, _, _, _ -> true }
        assertTrue(rendered)
        assertFalse(scheduler.lightingDirty)
        assertFalse(scheduler.sceneDirty)

        // Hardware-lit mode: switching preset marks only lighting dirty, avoiding a scene rebuild.
        postedCallbacks = 0
        markOfflineLightingPresetDirty(scheduler, litMaterialSupported = true)
        assertTrue(scheduler.lightingDirty)
        assertFalse(scheduler.sceneDirty)
        assertEquals(1, postedCallbacks)

        // Drain lighting-only frame.
        assertTrue(
            scheduler.onDoFrame(
                frameTimeNanos = 1_020_000_000L,
                vsyncDecision = vsync60,
            ) { _, _, _, _, _ -> true },
        )
        assertFalse(scheduler.lightingDirty)
        assertFalse(scheduler.sceneDirty)

        // Software unlit fallback: switching preset marks both lighting and scene dirty.
        postedCallbacks = 0
        markOfflineLightingPresetDirty(scheduler, litMaterialSupported = false)
        assertTrue(scheduler.lightingDirty)
        assertTrue(scheduler.sceneDirty)
        assertEquals(1, postedCallbacks)
    }
}
