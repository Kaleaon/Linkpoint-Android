package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.WorldRenderer.Companion.HIGHLIGHT_TRANSPARENT_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.ProgressiveOrmSelection
import app.linkpoint.viewer.world.shared.ProgressiveSpecularSelection
import app.linkpoint.viewer.world.shared.ProgressiveTransmissionThicknessSelection
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.baseTextureUsageForFace
import app.linkpoint.viewer.world.shared.isKnownAlphaMaskedFace
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import java.util.UUID

internal fun WorldRendererMaterialTextureDelegate.hideWaterPrimFaces(
    d: Drawn,
    o: SimObject,
    hud: Boolean,
) {
    with(host) {
        // Killer Frost water prim (studio-plan water prims, Phase 5
        // track): the prim's own faces are hidden — the water surface
        // is drawn by WaterPrimRenderer — while the entity stays in the
        // scene graph, so picking still hits the prim (touch/edit/
        // right-click keep working). Un-hiding re-applies through the
        // normal path below: appliedHidden flips back and pbrFp was
        // reset to the never-applied sentinel.
        val waterSplitDirty = BooleanArray(1)
        for (i in d.faces.indices) {
            if (!d.appliedHidden[i]) {
                val hiddenMi = hiddenFaceMaterial()
                applyRefreshedFaceMaterial(d, i, hiddenMi, "hidden_water_prim", hud, waterSplitDirty)
                touchIfUnbound(d.applied[i], null)
                d.applied[i] = null
                d.appliedHidden[i] = true
                d.appliedIsBom[i] = false
                touchIfUnbound(d.appliedNormal[i], null)
                d.appliedNormal[i] = null
                touchIfUnbound(d.appliedLuminanceBump[i], null)
                d.appliedLuminanceBump[i] = null
                d.appliedLuminanceBumpUsage[i] = null
                touchIfUnbound(d.appliedMr[i], null)
                d.appliedMr[i] = null
                touchIfUnbound(d.appliedOcclusion[i], null)
                d.appliedOcclusion[i] = null
                touchIfUnbound(d.appliedEmissive[i], null)
                d.appliedEmissive[i] = null
                touchIfUnbound(d.appliedSpecular[i], null)
                d.appliedSpecular[i] = null
                touchIfUnbound(d.appliedSpecularColor[i], null)
                d.appliedSpecularColor[i] = null
                d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE
                d.appliedSpecularPacked[i] = false
                touchIfUnbound(d.appliedClearcoat[i], null)
                d.appliedClearcoat[i] = null
                touchIfUnbound(d.appliedClearcoatRoughness[i], null)
                d.appliedClearcoatRoughness[i] = null
                d.appliedClearcoatChannelMask[i] = ClearcoatChannelMask.NONE
                d.appliedClearcoatPacked[i] = false
                touchIfUnbound(d.appliedClearcoatNormal[i], null)
                d.appliedClearcoatNormal[i] = null
                touchIfUnbound(d.appliedSheen[i], null)
                d.appliedSheen[i] = null
                touchIfUnbound(d.appliedSheenRoughness[i], null)
                d.appliedSheenRoughness[i] = null
                d.appliedSheenChannelMask[i] = SheenChannelMask.NONE
                d.appliedSheenPacked[i] = false
                touchIfUnbound(d.appliedAnisotropy[i], null)
                d.appliedAnisotropy[i] = null
                touchIfUnbound(d.appliedIridescence[i], null)
                d.appliedIridescence[i] = null
                touchIfUnbound(d.appliedIridescenceThickness[i], null)
                d.appliedIridescenceThickness[i] = null
                d.appliedIridescenceChannelMask[i] = ClearcoatIridescenceChannelMask.NONE
                d.appliedClearcoatIridescencePacked[i] = false
                touchIfUnbound(d.appliedDiffuseTransmission[i], null)
                d.appliedDiffuseTransmission[i] = null
                touchIfUnbound(d.appliedDiffuseTransmissionColor[i], null)
                d.appliedDiffuseTransmissionColor[i] = null
                d.appliedDiffuseTransmissionChannelMask[i] = DiffuseTransmissionChannelMask.NONE
                d.appliedDiffuseTransmissionPacked[i] = false
                touchIfUnbound(d.appliedTransmission[i], null)
                d.appliedTransmission[i] = null
                touchIfUnbound(d.appliedThickness[i], null)
                d.appliedThickness[i] = null
                d.appliedTransmissionThicknessChannelMask[i] = TransmissionThicknessChannelMask.NONE
                d.appliedTransmissionThicknessPacked[i] = false
                d.appliedOrmPacked[i] = false
                d.appliedExtPbrReady[i] = false
                d.appliedAllowSecondaryMaps[i] = false
                d.desiredBase[i] = null
                d.desiredNormal[i] = null
                d.desiredMr[i] = null
                d.desiredOcclusion[i] = null
                d.desiredEmissive[i] = null
                d.desiredSpecular[i] = null
                d.pbrFp[i] = Int.MIN_VALUE
                d.appliedShaderPath[i] = "hidden_water_prim"
                d.appliedPbrAlpha[i] = null
                d.appliedInvisibleTex[i] = false
                d.appliedFaceAlpha[i] = 0f
            }
        }
        d.pendingExtendedTextures = null
        if (waterSplitDirty[0] || d.blendEntity != 0) {
            syncDrawnSplitRenderables(d, o, hud)
        }
        return
    }
}

private class PrimTextureRefreshContext(
    val d: Drawn,
    val o: SimObject,
    val hud: Boolean,
    val distMeters: Float,
    val sceneStore: SceneStore,
    val isRootScene: Boolean,
    val ownerAvatar: SimObject?,
    val ownerAppearance: AvatarAppearanceState?,
    val ownerBomOverride: ((Int) -> UUID?)?,
    val isRiggedDisplayGated: Boolean,
    val allowLitBlend: Boolean,
    val allowTwoPassBlend: Boolean,
    val allowLitRefraction: Boolean,
    val resolvedLocalProbeId: Long?,
    val localProbeBucketChanged: Boolean,
    val tierPolicy: RenderTierPolicy,
    val budgetSnapshot: AdaptiveFrameGovernor.BudgetSnapshot,
    val avatarQuality: AvatarQualityResolution,
    val isAvatarAttachment: Boolean,
    val allowExtendedPbrPasses: Boolean,
    val splitDirty: BooleanArray,
    var nextPendingExtended: MutableSet<UUID>? = null,
) {
    fun recordPendingExtended(id: UUID?) {
        if (id != null) {
            val set = nextPendingExtended ?: HashSet<UUID>(4).also { nextPendingExtended = it }
            val _ = set.add(id)
        }
    }

    fun recordUnresolvedExtendedTextures(
        specularColorId: UUID?,
        specularColorReady: Boolean,
        extPlan: ExtendedPbrPlan,
        clearcoatReady: Boolean,
        clearcoatRoughnessReady: Boolean,
        clearcoatNormalReady: Boolean,
        sheenReady: Boolean,
        sheenRoughnessReady: Boolean,
        anisotropyReady: Boolean,
        iridescenceReady: Boolean,
        iridescenceThicknessReady: Boolean,
        diffuseTransmissionReady: Boolean,
        diffuseTransmissionColorReady: Boolean,
        transmissionId: UUID?,
        transmissionReady: Boolean,
        thicknessId: UUID?,
        thicknessReady: Boolean,
    ) {
        if (specularColorId != null && !specularColorReady) recordPendingExtended(specularColorId)
        if (extPlan.clearcoatId != null && !clearcoatReady) recordPendingExtended(extPlan.clearcoatId)
        if (extPlan.clearcoatRoughnessId != null && !clearcoatRoughnessReady) recordPendingExtended(extPlan.clearcoatRoughnessId)
        if (extPlan.clearcoatNormalId != null && !clearcoatNormalReady) recordPendingExtended(extPlan.clearcoatNormalId)
        if (extPlan.sheenId != null && !sheenReady) recordPendingExtended(extPlan.sheenId)
        if (extPlan.sheenRoughnessId != null && !sheenRoughnessReady) recordPendingExtended(extPlan.sheenRoughnessId)
        if (extPlan.anisotropyId != null && !anisotropyReady) recordPendingExtended(extPlan.anisotropyId)
        if (extPlan.iridescenceId != null && !iridescenceReady) recordPendingExtended(extPlan.iridescenceId)
        if (extPlan.iridescenceThicknessId != null && !iridescenceThicknessReady) recordPendingExtended(extPlan.iridescenceThicknessId)
        if (extPlan.diffuseTransmissionId != null && !diffuseTransmissionReady) recordPendingExtended(extPlan.diffuseTransmissionId)
        if (extPlan.diffuseTransmissionColorId != null && !diffuseTransmissionColorReady) recordPendingExtended(extPlan.diffuseTransmissionColorId)
        if (transmissionId != null && !transmissionReady) recordPendingExtended(transmissionId)
        if (thicknessId != null && !thicknessReady) recordPendingExtended(thicknessId)
    }
}

private class PrimFaceRefreshIdsState(
    val i: Int,
    val app: FaceAppearance?,
    val f: GpuFace,
    val pbr: ResolvedPbr?,
    val legacyMat: LegacyMaterial?,
    val mediaId: UUID?,
    val resolvedBase: ResolvedAvatarTexture,
    val isBom: Boolean,
    val faceAlpha: Float,
    val staticHidden: Boolean,
    val hudInvisible: Boolean,
    val highlightTransparent: Boolean,
    val effectiveId: UUID?,
    val hadSecondaryBound: Boolean,
    val allowSecondaryMaps: Boolean,
    val normalId: UUID?,
    val mrId: UUID?,
    val occlusionId: UUID?,
    val emissiveId: UUID?,
    val specularId: UUID?,
    val specularColorId: UUID?,
    val specularMode: SpecularChannelMode,
    val specularNeedsPacked: Boolean,
    val transmissionId: UUID?,
    val thicknessId: UUID?,
    val refractNeedsPacked: Boolean,
    val expectedRefractMask: Float,
    val extPlan: ExtendedPbrPlan,
    val clearcoatIridNeedsPacked: Boolean,
    val expectedIridMask: Float,
    val sheenOwnsSlot: Boolean,
    val dtNeedsPacked: Boolean,
    val expectedDtMask: Float,
    val extPbrReadyForFace: Boolean,
    val extPbrRoutingChanged: Boolean,
    val extProbeUpgradePending: Boolean,
    val isBaseMedia: Boolean,
    val isEmissiveMedia: Boolean,
    val luminanceBumpUsage: TextureUsage?,
    val luminanceBumpId: UUID?,
    val fp: Int,
    val wantStaticHighlight: Boolean,
    val earlyGuard: WorldRenderOptimization.EarlyRefreshFaceGuard,
    val gateStateChanged: Boolean,
    val mirrorTierChanged: Boolean,
    val refractTierChanged: Boolean,
    val bomSkinSssTierChanged: Boolean,
    val currentCoreLitGeneration: Int,
    val coreLitMaterialChanged: Boolean,
    val faceMediaImpl: ObjectMediaPlayback.MediaImplState?,
    val earlyMediaUvTransform: TextureTransform?,
)

private class PrimFaceFetchedTexturesState(
    val secondaryTargetDim: Int,
    val prioTier: Int,
    val baseColorSpace: TextureColorSpace,
    val baseUsage: TextureUsage,
    val texHidden: Boolean,
    val normalTex: GpuTexture?,
    val luminanceBumpTex: GpuTexture?,
    val mrTex: GpuTexture?,
    val occlusionTex: GpuTexture?,
    val emissiveTex: GpuTexture?,
    val specAlphaTex: GpuTexture?,
    val specColorTex: GpuTexture?,
    val splitSpecKey: SplitSpecularKey?,
    val fetchedSpecSel: ProgressiveSpecularSelection<FilamentSpecularBinding>,
    val fetchedExtPbr: ResolvedExtendedPbrTextures,
    val fetchedOrmSel: ProgressiveOrmSelection<GpuTexture>,
    val transmissionTex: GpuTexture?,
    val thicknessTex: GpuTexture?,
    val splitRefractKey: SplitTransmissionThicknessKey?,
    val fetchedRefractSel: ProgressiveTransmissionThicknessSelection<FilamentTransmissionThicknessBinding>,
    val baseIsPreview: Boolean,
    val pbrIsPreview: Boolean,
    val blendTierChanged: Boolean,
    val isMirror: Boolean,
    val wantHighlightForFace: Boolean,
    val readyLuminanceBumpId: UUID?,
    val readyLuminanceBumpUsage: TextureUsage?,
    val fetchedMediaUvTransform: TextureTransform?,
)

private sealed interface PrimFaceFetchOutcome {
    data object ReturnEarly : PrimFaceFetchOutcome
    data object ContinueFace : PrimFaceFetchOutcome
    data class Fetched(val state: PrimFaceFetchedTexturesState) : PrimFaceFetchOutcome
}

internal fun WorldRendererMaterialTextureDelegate.refreshPrimTextures(
    d: Drawn,
    o: SimObject,
    hud: Boolean,
    distMeters: Float,
    sceneStore: SceneStore = host.session.scene,
) {
    with(host) {
        val isRootScene = sceneStore === session.scene
        val ownerAvatar = if (!hud && d.ownerAvatarLocalId != null) sceneStore.get(d.ownerAvatarLocalId) else null
        val ownerAppearance = ownerAvatar?.let { sceneStore.avatarAppearance(it.fullId) }
        val ownerBomOverride: ((Int) -> UUID?)? = if (isRootScene && ownerAvatar != null && ownerAvatar.fullId == session.selfId) {
            session.localTextures::resolveBomOverride
        } else {
            null
        }
        val isRiggedDisplayGated = isRootScene &&
            !hud &&
            d.isRiggedAttachment &&
            ownerAvatar != null &&
            renderDebugFilter.isolatedLocalId != o.localId &&
            avatarRevealCoordinator.isAttachmentDisplayGated(ownerAvatar.localId)
        val allowLitBlend = isLitBlendAllowed()
        val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
        val allowLitRefraction = isLitRefractionAllowed()
        val resolvedLocalProbeId = sceneSyncDelegate.resolveObjectLocalProbeId(o, hud)
        val localProbeBucketChanged = !hud && d.appliedLocalProbeId != resolvedLocalProbeId
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        val budgetSnapshot = currentBudget
        val avatarQuality = resolveAvatarQualityPolicy(budgetSnapshot)
        val isAvatarAttachment = !hud && ownerAvatar != null
        val allowExtendedPbrPasses = if (isAvatarAttachment) avatarQuality.avatarPbrExtendedPassesAllowed else true
        val splitDirty = BooleanArray(1)
        var nextPendingExtended: MutableSet<UUID>? = null
        val ctx = PrimTextureRefreshContext(
            d = d,
            o = o,
            hud = hud,
            distMeters = distMeters,
            sceneStore = sceneStore,
            isRootScene = isRootScene,
            ownerAvatar = ownerAvatar,
            ownerAppearance = ownerAppearance,
            ownerBomOverride = ownerBomOverride,
            isRiggedDisplayGated = isRiggedDisplayGated,
            allowLitBlend = allowLitBlend,
            allowTwoPassBlend = allowTwoPassBlend,
            allowLitRefraction = allowLitRefraction,
            resolvedLocalProbeId = resolvedLocalProbeId,
            localProbeBucketChanged = localProbeBucketChanged,
            tierPolicy = tierPolicy,
            budgetSnapshot = budgetSnapshot,
            avatarQuality = avatarQuality,
            isAvatarAttachment = isAvatarAttachment,
            allowExtendedPbrPasses = allowExtendedPbrPasses,
            splitDirty = splitDirty,
        )
        for ((i, app) in d.apps.withIndex()) {
            val ids = resolvePrimFaceRefreshIdsAndFingerprint(ctx, i, app)
            if (tryEarlySkipOrHidePrimFace(ctx, ids)) continue
            val fetched = when (val outcome = fetchAndRepackPrimFaceTextures(ctx, ids)) {
                PrimFaceFetchOutcome.ReturnEarly -> return
                PrimFaceFetchOutcome.ContinueFace -> continue
                is PrimFaceFetchOutcome.Fetched -> outcome.state
            }
            if (tryPostFetchSkipOrRiggedHidePrimFace(ctx, ids, fetched)) continue
            commitLivePrimFaceMaterial(ctx, ids, fetched)
        }
        d.pendingExtendedTextures = ctx.nextPendingExtended
        d.appliedLocalProbeId = resolvedLocalProbeId
        if (splitDirty[0]) {
            syncDrawnSplitRenderables(d, o, hud)
        }
    }
}

private fun WorldRendererMaterialTextureDelegate.resolvePrimFaceRefreshIdsAndFingerprint(
    ctx: PrimTextureRefreshContext,
    i: Int,
    app: FaceAppearance?,
): PrimFaceRefreshIdsState = with(host) {
    with(ctx) {
        val f = d.faces[i]
        val pbr = resolvePbr(o, f, sceneStore)
        val legacyMat = resolveLegacyMaterial(o, f.faceIndex, app, sceneStore)
        val faceTexId = if (app?.hasTexture == true) app.textureId else null
        val rawMediaId = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
        val rlvaMediaId = resolveRlvaEffectiveMediaId(rawMediaId, rlvaCameraTextureOverride, hud)
        val mediaId = resolveResidentMediaTextureId(rlvaMediaId) {
            gpuTextures.getResidentMedia(it, TextureColorSpace.SRGB)
        }
        val rawEffectiveId = effectiveBaseColorTexture(pbr, faceTexId, mediaId)
        val rawNormalId = resolveEffectiveNormalTextureId(pbr, legacyMat, mediaId, hud = hud)
        val rawMrId = resolveEffectiveMrOrSpecTextureId(pbr, legacyMat, mediaId, hud = hud)
        val rawOcclusionId = effectiveSlotTexture(pbr, TextureSlot.OCCLUSION, mediaId)
        val rawEmissiveId = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, mediaId)
        val rawSpecularId = pbr?.specularTextureId
        val rawSpecularColorId = pbr?.specularColorTextureId
        val rawTransmissionId = if (pbr != null && pbr.transmissionFactor > 0f) pbr.transmissionTextureId else null
        val rawThicknessId = if (pbr != null && pbr.transmissionFactor > 0f) pbr.thicknessTextureId else null

        val resolvedBase = AvatarAppearanceResolver.resolveFaceTexture(
            id = rawEffectiveId,
            hasOwnerAvatar = ownerAvatar != null,
            state = ownerAppearance,
            avatarObjectTextures = ownerAvatar?.textures,
            localBomOverride = ownerBomOverride,
        )
        val isBom = resolvedBase.isBom
        val rawFaceAlpha = app?.color?.getOrElse(3) { 1f } ?: 1f
        val faceAlpha = if (pbr != null) {
            (rawFaceAlpha * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
        } else {
            rawFaceAlpha
        }
        val staticHidden = WorldRenderOptimization.shouldHideTransparentFace(
            hud = hud,
            isInvisibleTexture = resolvedBase.isInvisible,
            alpha = faceAlpha,
            isBom = isBom,
            pbrAlphaMode = pbr?.alphaMode,
            textureFullyTransparent = false,
            legacyAlphaMode = legacyMat?.diffuseAlphaMode,
        )
        val hudInvisible = hud && resolvedBase.isInvisible && pbr?.alphaMode != AlphaMode.OPAQUE
        val highlightTransparent = renderDebugFilter.highlightTransparent && !hud
        val effectiveId = if (staticHidden || hudInvisible) null else resolveRlvaEffectiveTextureId(resolvedBase.textureId, rlvaCameraTextureOverride, hud)
        val hadSecondaryBound = d.appliedNormal[i] != null ||
            d.appliedLuminanceBump[i] != null ||
            d.appliedMr[i] != null ||
            d.appliedOcclusion[i] != null ||
            d.appliedEmissive[i] != null ||
            d.appliedSpecular[i] != null ||
            d.appliedSpecularColor[i] != null ||
            d.appliedClearcoat[i] != null ||
            d.appliedClearcoatRoughness[i] != null ||
            d.appliedClearcoatNormal[i] != null ||
            d.appliedSheen[i] != null ||
            d.appliedSheenRoughness[i] != null ||
            d.appliedAnisotropy[i] != null ||
            d.appliedIridescence[i] != null ||
            d.appliedIridescenceThickness[i] != null ||
            d.appliedDiffuseTransmission[i] != null ||
            d.appliedDiffuseTransmissionColor[i] != null ||
            d.appliedTransmission[i] != null ||
            d.appliedThickness[i] != null
        val allowSecondaryMaps = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
            tierPolicy = tierPolicy,
            budget = budgetSnapshot,
            avatarQuality = avatarQuality,
            isAvatarAttachment = isAvatarAttachment,
            baseTargetDimension = textureFetcherRef.maxDimension,
            distanceMeters = distMeters,
            currentlyBound = hadSecondaryBound,
        ).allowSecondaryMaps &&
            !shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, hud)
        val normalId = if (!allowSecondaryMaps) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawNormalId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val mrId = if (!allowSecondaryMaps) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawMrId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val occlusionId = if (!allowSecondaryMaps) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawOcclusionId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val allowEmissiveMap = shouldAllowEmissiveMap(hud = hud, allowSecondaryMaps = allowSecondaryMaps)
        val emissiveId = if (!allowEmissiveMap) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawEmissiveId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val specularId = if (!allowSecondaryMaps) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawSpecularId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val specularColorId = if (!allowSecondaryMaps) {
            null
        } else {
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawSpecularColorId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val specularMode = if (pbr != null && allowSecondaryMaps) {
            SpecularChannelMode.derive(
                specularTextureId = specularId,
                specularTextureTransform = pbr.specularTextureTransform,
                specularColorTextureId = specularColorId,
                specularColorTextureTransform = pbr.specularColorTextureTransform,
            )
        } else {
            SpecularChannelMode.NONE
        }
        val specularNeedsPacked = specularMode == SpecularChannelMode.SPLIT
        val (transmissionId, thicknessId) = resolveRefractionTextureIds(
            allowSecondaryMaps = allowSecondaryMaps,
            tierPolicy = tierPolicy,
            rawTransmissionId = rawTransmissionId,
            rawThicknessId = rawThicknessId,
            allowLitRefraction = allowLitRefraction,
            allowExtendedPbrPasses = allowExtendedPbrPasses,
        ) { rawId ->
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val refractPlan = resolveRefractPackingPlan(
            transmissionTransform = pbr?.transmissionTextureTransform,
            thicknessTransform = pbr?.thicknessTextureTransform,
            transmissionId = transmissionId,
            thicknessId = thicknessId,
        )
        val refractNeedsPacked = refractPlan.needsPacked
        val expectedRefractMask = refractPlan.expectedMask
        val extPlan = sceneSyncDelegate.resolveExtendedPbrPlan(
            pbr = pbr,
            mediaId = mediaId,
            allowSecondaryMaps = allowSecondaryMaps,
            allowExtendedPbr = tierPolicy.allowExtendedPbr,
        ) { rawId ->
            AvatarAppearanceResolver.resolveSecondaryTexture(
                id = rawId,
                hasOwnerAvatar = ownerAvatar != null,
                state = ownerAppearance,
                avatarObjectTextures = ownerAvatar?.textures,
                localBomOverride = ownerBomOverride,
            )
        }
        val clearcoatIridNeedsPacked = extPlan.buildClearcoatIridescencePackKey(1) != null
        val expectedIridMask = when {
            extPlan.iridescenceId == null && extPlan.iridescenceThicknessId == null ->
                ClearcoatIridescenceChannelMask.NONE

            extPlan.clearcoatId != null -> when {
                !clearcoatIridNeedsPacked -> ClearcoatIridescenceChannelMask.NONE

                extPlan.iridescenceId != null && extPlan.iridescenceThicknessId != null ->
                    ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_BA

                extPlan.iridescenceId != null -> ClearcoatIridescenceChannelMask.FACTOR_BA

                else -> ClearcoatIridescenceChannelMask.THICKNESS_BA
            }

            extPlan.iridescenceId != null && extPlan.iridescenceThicknessId != null -> {
                val sameDirect = extPlan.iridescenceId == extPlan.iridescenceThicknessId &&
                    extPlan.iridescenceKhr == extPlan.iridescenceThicknessKhr
                if (sameDirect || clearcoatIridNeedsPacked) {
                    ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_RG
                } else {
                    ClearcoatIridescenceChannelMask.FACTOR_RG
                }
            }

            extPlan.iridescenceId != null -> ClearcoatIridescenceChannelMask.FACTOR_RG

            else -> ClearcoatIridescenceChannelMask.THICKNESS_RG
        }
        val sheenOwnsSlot = extPlan.sheenId != null && extPlan.sheenChannelMask > 0.5f
        val dtNeedsPacked = !sheenOwnsSlot && extPlan.buildDiffuseTransmissionPackKey(1) != null
        val expectedDtMask = when {
            sheenOwnsSlot -> DiffuseTransmissionChannelMask.NONE

            extPlan.diffuseTransmissionId == null && extPlan.diffuseTransmissionColorId == null ->
                DiffuseTransmissionChannelMask.NONE

            extPlan.diffuseTransmissionId != null && extPlan.diffuseTransmissionColorId != null -> {
                val sameDirect = extPlan.diffuseTransmissionId == extPlan.diffuseTransmissionColorId &&
                    extPlan.diffuseTransmissionKhr == extPlan.diffuseTransmissionColorKhr
                if (sameDirect || dtNeedsPacked) {
                    DiffuseTransmissionChannelMask.FACTOR_AND_COLOR
                } else {
                    DiffuseTransmissionChannelMask.COLOR
                }
            }

            extPlan.diffuseTransmissionColorId != null -> DiffuseTransmissionChannelMask.COLOR

            else -> DiffuseTransmissionChannelMask.FACTOR
        }
        val extPbrReadyForFace = materials.isExtPbrReadyForFace(
            hasExtendedTexture = extPlan.hasAnyId,
            alphaMode = pbr?.alphaMode,
            hasAnisotropyTexture = extPlan.anisotropyId != null,
            hasLocalProbe = !hud && resolvedLocalProbeId != 0L,
        )
        val extPbrRoutingChanged = materials.shouldRebindForExtPbrRoutingChange(
            hasExtendedTexture = extPlan.hasAnyId,
            appliedShaderPath = d.appliedShaderPath[i],
            hasAnisotropyTexture = extPlan.anisotropyId != null,
            wantTwoPassBlend = pbr?.doubleSided == true && allowTwoPassBlend,
            hasLocalProbe = !hud && resolvedLocalProbeId != 0L,
        )
        val extProbeUpgradePending = extPlan.hasAnyId && extPlan.anisotropyId == null && when (pbr?.alphaMode) {
            AlphaMode.MASK -> materials.isPrimLitExtProbeMaskReady && d.appliedShaderPath[i] == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK

            AlphaMode.BLEND -> (materials.isPrimLitExtProbeBlendReady && d.appliedShaderPath[i] == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND) ||
                (materials.isPrimLitExtProbeBlend2PassReady && d.appliedShaderPath[i] == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS)

            else -> materials.isPrimLitExtProbeReady && d.appliedShaderPath[i] == WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT
        }
        val isBaseMedia = isSyntheticMediaTextureId(effectiveId, mediaId)
        val isEmissiveMedia = isSyntheticMediaTextureId(emissiveId, mediaId)
        val legacyBumpiness = resolveEffectiveLegacyBumpiness(
            pbr = pbr,
            legacyMaterial = legacyMat,
            bumpiness = app?.bumpiness ?: 0,
            hud = hud,
            allowSecondaryMaps = allowSecondaryMaps,
        )
        val luminanceBumpUsage = if (normalId == null && !isBaseMedia) {
            LegacySurfaceMaterial.luminanceBumpUsage(legacyBumpiness)
        } else {
            null
        }
        val luminanceBumpId = if (luminanceBumpUsage != null) effectiveId else null
        val fp = (pbr?.fingerprint() ?: 0) * 31 + (legacyMat?.fingerprint() ?: 0)

        val wantStaticHighlight = highlightTransparent && staticHidden
        val earlyGuard = WorldRenderOptimization.evaluateEarlyRefreshFaceGuard(
            highlightTransparent = highlightTransparent,
            staticHidden = staticHidden,
            faceAlpha = faceAlpha,
            appliedShaderPath = d.appliedShaderPath[i],
            appliedHighlightTransparent = d.appliedHighlightTransparent[i],
            appliedLitBlendAllowed = d.appliedLitBlendAllowed[i],
            allowLitBlend = allowLitBlend,
            appliedTwoPassBlendAllowed = d.appliedTwoPassBlendAllowed[i],
            allowTwoPassBlend = allowTwoPassBlend,
        )
        val gateStateChanged = isRiggedDisplayGated != (d.appliedShaderPath[i] == "hidden_avatar_reveal_gate")
        val mirrorTierChanged = !hud && o.reflectionProbe?.isMirror == true &&
            (d.appliedShaderPath[i] == RenderTierPolicy.MATERIAL_PRIM_MIRROR || d.appliedShaderPath[i] == "prim_lit") && (
                (d.appliedShaderPath[i] == RenderTierPolicy.MATERIAL_PRIM_MIRROR) !=
                    Materials.shouldUsePlanarMirror(deviceTier, materials.primMirror != null)
                )
        val refractTierChanged = shouldRebindForRefractTierChange(
            hud = hud,
            fullbright = app?.fullbright == true,
            isUnlit = pbr?.unlit == true,
            allowLit = litMaterialSupported,
            transmissionFactor = if (allowExtendedPbrPasses) pbr?.transmissionFactor ?: 0f else 0f,
            appliedShaderPath = d.appliedShaderPath[i],
            allowLitRefraction = allowLitRefraction && allowExtendedPbrPasses,
            thicknessFactor = if (allowExtendedPbrPasses) pbr?.thicknessFactor ?: 0f else 0f,
        )
        val bomSkinSssEligible = isNonPbrBomSkinFace(
            isBom = isBom,
            bomSlot = resolvedBase.bomSlot,
            pbr = pbr,
            hud = hud,
            fullbright = app?.fullbright == true,
        )
        val bomSkinSssTierChanged = shouldRebindForBomSkinSssTierChange(
            bomSkinSssEligible = bomSkinSssEligible,
            appliedShaderPath = d.appliedShaderPath[i],
            allowOpaqueSubsurface = isAvatarSkinSubsurfaceAllowed(masked = false),
            allowMaskedSubsurface = isAvatarSkinSubsurfaceAllowed(masked = true),
        )
        val currentCoreLitGeneration = materials.coreLitMaterialGeneration
        val coreLitMaterialChanged = WorldRenderOptimization.shouldRebindForCoreLitMaterialGenerationChange(
            appliedCoreLitGeneration = d.appliedCoreLitGeneration[i],
            currentCoreLitGeneration = currentCoreLitGeneration,
            appliedShaderPath = d.appliedShaderPath[i],
        )
        val faceMediaImpl = if (isBaseMedia) o.fullId?.let { session.mediaImplFor(it, f.faceIndex) } else null
        val earlyMediaUvTransform = if (isBaseMedia && effectiveId != null) {
            gpuTextures.getResidentMedia(effectiveId)?.let { residentMedia ->
                resolveFaceMediaAutoScaleTransform(
                    obj = o,
                    faceIndex = f.faceIndex,
                    mediaImpl = faceMediaImpl,
                    residentTextureWidth = residentMedia.width,
                    residentTextureHeight = residentMedia.height,
                    flipV = false,
                )
            }
        } else {
            null
        }
        PrimFaceRefreshIdsState(
            i = i,
            app = app,
            f = f,
            pbr = pbr,
            legacyMat = legacyMat,
            mediaId = mediaId,
            resolvedBase = resolvedBase,
            isBom = isBom,
            faceAlpha = faceAlpha,
            staticHidden = staticHidden,
            hudInvisible = hudInvisible,
            highlightTransparent = highlightTransparent,
            effectiveId = effectiveId,
            hadSecondaryBound = hadSecondaryBound,
            allowSecondaryMaps = allowSecondaryMaps,
            normalId = normalId,
            mrId = mrId,
            occlusionId = occlusionId,
            emissiveId = emissiveId,
            specularId = specularId,
            specularColorId = specularColorId,
            specularMode = specularMode,
            specularNeedsPacked = specularNeedsPacked,
            transmissionId = transmissionId,
            thicknessId = thicknessId,
            refractNeedsPacked = refractNeedsPacked,
            expectedRefractMask = expectedRefractMask,
            extPlan = extPlan,
            clearcoatIridNeedsPacked = clearcoatIridNeedsPacked,
            expectedIridMask = expectedIridMask,
            sheenOwnsSlot = sheenOwnsSlot,
            dtNeedsPacked = dtNeedsPacked,
            expectedDtMask = expectedDtMask,
            extPbrReadyForFace = extPbrReadyForFace,
            extPbrRoutingChanged = extPbrRoutingChanged,
            extProbeUpgradePending = extProbeUpgradePending,
            isBaseMedia = isBaseMedia,
            isEmissiveMedia = isEmissiveMedia,
            luminanceBumpUsage = luminanceBumpUsage,
            luminanceBumpId = luminanceBumpId,
            fp = fp,
            wantStaticHighlight = wantStaticHighlight,
            earlyGuard = earlyGuard,
            gateStateChanged = gateStateChanged,
            mirrorTierChanged = mirrorTierChanged,
            refractTierChanged = refractTierChanged,
            bomSkinSssTierChanged = bomSkinSssTierChanged,
            currentCoreLitGeneration = currentCoreLitGeneration,
            coreLitMaterialChanged = coreLitMaterialChanged,
            faceMediaImpl = faceMediaImpl,
            earlyMediaUvTransform = earlyMediaUvTransform,
        )
    }
}

private fun WorldRendererMaterialTextureDelegate.tryEarlySkipOrHidePrimFace(
    ctx: PrimTextureRefreshContext,
    ids: PrimFaceRefreshIdsState,
): Boolean {
    with(host) {
        with(ctx) {
            with(ids) {
                if (!hasRefreshFaceShaderTierChange(
                        gateStateChanged = gateStateChanged,
                        mirrorTierChanged = mirrorTierChanged,
                        refractTierChanged = refractTierChanged,
                        bomSkinSssTierChanged = bomSkinSssTierChanged,
                        coreLitMaterialChanged = coreLitMaterialChanged,
                        localProbeBucketChanged = localProbeBucketChanged,
                        extProbeUpgradePending = extProbeUpgradePending,
                        blendTierChanged = earlyGuard.blendTierChanged,
                        extPbrRoutingChanged = extPbrRoutingChanged,
                    ) &&
                    d.applied[i] == effectiveId && d.appliedMediaUvTransform[i] == earlyMediaUvTransform &&
                    d.appliedHidden[i] == ((staticHidden || hudInvisible || isRiggedDisplayGated) && !wantStaticHighlight) &&
                    d.appliedHighlightTransparent[i] == earlyGuard.wantEarlyHighlight && d.appliedIsBom[i] == isBom &&
                    d.appliedNormal[i] == normalId &&
                    d.appliedLuminanceBump[i] == luminanceBumpId && d.appliedLuminanceBumpUsage[i] == luminanceBumpUsage &&
                    d.appliedMr[i] == mrId &&
                    d.appliedOcclusion[i] == occlusionId &&
                    d.appliedEmissive[i] == emissiveId &&
                    d.appliedSpecular[i] == specularId &&
                    d.appliedSpecularColor[i] == specularColorId &&
                    d.appliedSpecularChannelMask[i] == specularMode.shaderMask &&
                    d.appliedSpecularPacked[i] == specularNeedsPacked &&
                    d.appliedClearcoat[i] == extPlan.clearcoatId &&
                    d.appliedClearcoatRoughness[i] == extPlan.clearcoatRoughnessId &&
                    d.appliedClearcoatChannelMask[i] == extPlan.clearcoatChannelMask &&
                    d.appliedClearcoatPacked[i] == extPlan.clearcoatNeedsPacked &&
                    d.appliedClearcoatNormal[i] == extPlan.clearcoatNormalId &&
                    d.appliedSheen[i] == extPlan.sheenId &&
                    d.appliedSheenRoughness[i] == extPlan.sheenRoughnessId &&
                    d.appliedSheenChannelMask[i] == extPlan.sheenChannelMask &&
                    d.appliedSheenPacked[i] == extPlan.sheenNeedsPacked &&
                    d.appliedAnisotropy[i] == extPlan.anisotropyId &&
                    d.appliedIridescence[i] == extPlan.iridescenceId &&
                    d.appliedIridescenceThickness[i] == extPlan.iridescenceThicknessId &&
                    d.appliedIridescenceChannelMask[i] == expectedIridMask &&
                    d.appliedClearcoatIridescencePacked[i] == clearcoatIridNeedsPacked &&
                    d.appliedDiffuseTransmission[i] == extPlan.diffuseTransmissionId &&
                    d.appliedDiffuseTransmissionColor[i] == extPlan.diffuseTransmissionColorId &&
                    d.appliedDiffuseTransmissionChannelMask[i] == expectedDtMask &&
                    d.appliedDiffuseTransmissionPacked[i] == dtNeedsPacked &&
                    d.appliedTransmission[i] == transmissionId &&
                    d.appliedThickness[i] == thicknessId &&
                    d.appliedTransmissionThicknessChannelMask[i] == expectedRefractMask &&
                    d.appliedTransmissionThicknessPacked[i] == refractNeedsPacked &&
                    d.appliedOrmPacked[i] == isOrmRepackEligible(pbr, extPlan.hasAnyId, mrId, occlusionId) &&
                    d.appliedExtPbrReady[i] == extPbrReadyForFace &&
                    d.appliedAllowSecondaryMaps[i] == allowSecondaryMaps &&
                    d.pbrFp[i] == fp &&
                    !d.appliedPreview[i] && !d.appliedPbrPreview[i]
                ) {
                    d.appliedLitBlendAllowed[i] = allowLitBlend
                    d.appliedTwoPassBlendAllowed[i] = allowTwoPassBlend
                    d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                    d.desiredBase[i] = null
                    d.desiredNormal[i] = null
                    d.desiredMr[i] = null
                    d.desiredOcclusion[i] = null
                    d.desiredEmissive[i] = null
                    d.desiredSpecular[i] = null
                    return true
                }

                if (staticHidden || hudInvisible) {
                    val hiddenMi = when {
                        wantStaticHighlight -> materials.face(
                            HIGHLIGHT_TRANSPARENT_APPEARANCE,
                            null,
                            blend = true,
                            lighting,
                            doubleSided = true,
                            outputLinear = true,
                            hud = false,
                            allowTwoPassBlend = false,
                        )

                        hud -> materials.face(INVISIBLE_APPEARANCE, null, blend = true, lighting, outputLinear = false, hud = true)

                        else -> hiddenFaceMaterial()
                    }
                    val nextShaderPath = when {
                        wantStaticHighlight -> "prim_blend_highlight"
                        hud -> "prim_blend"
                        else -> "hidden"
                    }
                    applyRefreshedFaceMaterial(d, i, hiddenMi, nextShaderPath, hud, splitDirty)
                    touchIfUnbound(d.applied[i], null)
                    d.applied[i] = null
                    d.appliedMediaUvTransform[i] = null
                    d.desiredBase[i] = null
                    d.appliedHidden[i] = !wantStaticHighlight
                    d.appliedHighlightTransparent[i] = wantStaticHighlight
                    d.appliedIsBom[i] = isBom
                    touchIfUnbound(d.appliedNormal[i], normalId)
                    d.appliedNormal[i] = normalId
                    touchIfUnbound(d.appliedLuminanceBump[i], null)
                    d.appliedLuminanceBump[i] = null
                    d.appliedLuminanceBumpUsage[i] = null
                    touchIfUnbound(d.appliedMr[i], mrId)
                    d.appliedMr[i] = mrId
                    touchIfUnbound(d.appliedOcclusion[i], occlusionId)
                    d.appliedOcclusion[i] = occlusionId
                    touchIfUnbound(d.appliedEmissive[i], emissiveId)
                    d.appliedEmissive[i] = emissiveId
                    touchIfUnbound(d.appliedSpecular[i], specularId)
                    d.appliedSpecular[i] = specularId
                    touchIfUnbound(d.appliedSpecularColor[i], specularColorId)
                    d.appliedSpecularColor[i] = specularColorId
                    d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE
                    d.appliedSpecularPacked[i] = false
                    touchIfUnbound(d.appliedClearcoat[i], extPlan.clearcoatId)
                    d.appliedClearcoat[i] = extPlan.clearcoatId
                    touchIfUnbound(d.appliedClearcoatRoughness[i], extPlan.clearcoatRoughnessId)
                    d.appliedClearcoatRoughness[i] = extPlan.clearcoatRoughnessId
                    d.appliedClearcoatChannelMask[i] = ClearcoatChannelMask.NONE
                    d.appliedClearcoatPacked[i] = false
                    touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                    d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                    touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                    d.appliedSheen[i] = extPlan.sheenId
                    touchIfUnbound(d.appliedSheenRoughness[i], extPlan.sheenRoughnessId)
                    d.appliedSheenRoughness[i] = extPlan.sheenRoughnessId
                    d.appliedSheenChannelMask[i] = SheenChannelMask.NONE
                    d.appliedSheenPacked[i] = false
                    touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                    d.appliedAnisotropy[i] = extPlan.anisotropyId
                    touchIfUnbound(d.appliedIridescence[i], extPlan.iridescenceId)
                    d.appliedIridescence[i] = extPlan.iridescenceId
                    touchIfUnbound(d.appliedIridescenceThickness[i], extPlan.iridescenceThicknessId)
                    d.appliedIridescenceThickness[i] = extPlan.iridescenceThicknessId
                    d.appliedIridescenceChannelMask[i] = ClearcoatIridescenceChannelMask.NONE
                    d.appliedClearcoatIridescencePacked[i] = false
                    touchIfUnbound(d.appliedDiffuseTransmission[i], extPlan.diffuseTransmissionId)
                    d.appliedDiffuseTransmission[i] = extPlan.diffuseTransmissionId
                    touchIfUnbound(d.appliedDiffuseTransmissionColor[i], extPlan.diffuseTransmissionColorId)
                    d.appliedDiffuseTransmissionColor[i] = extPlan.diffuseTransmissionColorId
                    d.appliedDiffuseTransmissionChannelMask[i] = DiffuseTransmissionChannelMask.NONE
                    d.appliedDiffuseTransmissionPacked[i] = false
                    touchIfUnbound(d.appliedTransmission[i], transmissionId)
                    d.appliedTransmission[i] = transmissionId
                    touchIfUnbound(d.appliedThickness[i], thicknessId)
                    d.appliedThickness[i] = thicknessId
                    d.appliedTransmissionThicknessChannelMask[i] = TransmissionThicknessChannelMask.NONE
                    d.appliedTransmissionThicknessPacked[i] = false
                    d.appliedOrmPacked[i] = false
                    d.appliedExtPbrReady[i] = extPbrReadyForFace
                    d.desiredNormal[i] = null
                    d.desiredMr[i] = null
                    d.desiredOcclusion[i] = null
                    d.desiredEmissive[i] = null
                    d.desiredSpecular[i] = null
                    d.appliedPreview[i] = false
                    d.appliedPbrPreview[i] = false
                    d.pbrFp[i] = fp
                    d.appliedShaderPath[i] = nextShaderPath
                    d.appliedPbrAlpha[i] = pbr?.alphaMode?.name
                    d.appliedInvisibleTex[i] = resolvedBase.isInvisible
                    d.appliedFaceAlpha[i] = faceAlpha
                    d.appliedAllowSecondaryMaps[i] = allowSecondaryMaps
                    d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                    return true
                }
            }
        }
    }
    return false
}

private fun WorldRendererMaterialTextureDelegate.fetchAndRepackPrimFaceTextures(
    ctx: PrimTextureRefreshContext,
    ids: PrimFaceRefreshIdsState,
): PrimFaceFetchOutcome {
    with(host) {
        with(ctx) {
            with(ids) {
                val isAvatarOrAtt = o.isAvatar || ownerAvatar != null
                val targetDim = J2kHeader.recommendedTargetDimension(
                    distanceMeters = distMeters,
                    boundingRadiusMeters = d.worldHalfExtents.length().coerceAtLeast(0.5f),
                    maxDimension = textureFetcherRef.maxDimension,
                    discardBoost = budgetSnapshot.distantDiscardBoost,
                    isAvatarOrAttachment = isAvatarOrAtt,
                )
                val secondaryTargetDim = SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
                    tierPolicy = tierPolicy,
                    budget = budgetSnapshot,
                    avatarQuality = avatarQuality,
                    isAvatarAttachment = isAvatarAttachment,
                    baseTargetDimension = targetDim,
                    distanceMeters = distMeters,
                    currentlyBound = hadSecondaryBound,
                ).targetMaxDimension
                val prioTier = when {
                    hud -> PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
                    d.isSelfAvatar || d.isSelfAttachment -> PriorityTextureLoadQueue.TIER_SELF_AVATAR
                    isAvatarOrAtt -> PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
                    distMeters <= 36f -> PriorityTextureLoadQueue.TIER_WORLD_NEAR
                    else -> PriorityTextureLoadQueue.TIER_WORLD_DISTANT
                }
                val prioritize = auroraSettings.progressiveAvatarStreaming && isAvatarOrAtt
                val initialBaseColorSpace = baseColorSpaceForFace(
                    hud = hud,
                    fullbright = app?.fullbright == true,
                    glow = app?.glow ?: 0f,
                    allowLitBlend = allowLitBlend,
                    faceAlpha = faceAlpha,
                    isBom = isBom,
                    textureHasAlpha = false,
                    textureFullyTransparent = false,
                    pbr = pbr,
                    legacyMat = legacyMat,
                )
                val isAlphaMasked = isKnownAlphaMaskedFace(
                    pbrAlphaMode = pbr?.alphaMode,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                    isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, f.faceIndex),
                )
                var baseColorSpace = initialBaseColorSpace
                var baseUsage = baseTextureUsageForFace(baseColorSpace, isAlphaMasked)
                var tex = fetchBaseFaceTexture(
                    effectiveId = effectiveId,
                    mediaId = mediaId,
                    colorSpace = initialBaseColorSpace,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = targetDim,
                    usage = baseUsage,
                )
                if (effectiveId != null && tex != null) {
                    val resolvedBaseColorSpace = baseColorSpaceForFace(
                        hud = hud,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        allowLitBlend = allowLitBlend,
                        faceAlpha = faceAlpha,
                        isBom = isBom,
                        textureHasAlpha = tex.hasAlpha,
                        textureFullyTransparent = tex.isFullyTransparent,
                        pbr = pbr,
                        legacyMat = legacyMat,
                    )
                    if (resolvedBaseColorSpace != initialBaseColorSpace) {
                        baseColorSpace = resolvedBaseColorSpace
                        baseUsage = baseTextureUsageForFace(baseColorSpace, isAlphaMasked)
                        tex = fetchResolvedBaseFaceTexture(
                            effectiveId = effectiveId,
                            isBaseMedia = isBaseMedia,
                            colorSpace = resolvedBaseColorSpace,
                            prioritize = prioritize,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = targetDim,
                            usage = baseUsage,
                        )
                    }
                }
                if (d.isGpuSkinned &&
                    WorldRenderOptimization.faceRequiresCpuSkinning(
                        fullbright = app?.fullbright == true,
                        alpha = faceAlpha,
                        isInvisible = false,
                        isBom = isBom,
                        textureHasAlpha = tex?.hasAlpha == true,
                        textureFullyTransparent = tex?.isFullyTransparent == true,
                        alphaMode = pbr?.alphaMode,
                        glow = app?.glow ?: 0f,
                        hasMaskedSkinnedShader = true,
                        hasUnlitSkinnedShader = true,
                        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                        pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                        hasBlendSkinnedShader = true,
                        allowLitBlend = allowLitBlend,
                        isUnlit = pbr?.unlit == true,
                    )
                ) {
                    // Only fall back to CPU skinning when the required skinned masked/unlit shader is unavailable.
                    d.pendingExtendedTextures = null
                    if (cpuSkinRequiredIds.add(o.localId)) forceSync = true
                    return PrimFaceFetchOutcome.ReturnEarly
                }
                if (effectiveId != null && tex == null) {
                    if (isRiggedDisplayGated && d.appliedShaderPath[i] != "hidden_avatar_reveal_gate") {
                        val hiddenMi = hiddenFaceMaterial()
                        val nextShaderPath = "hidden_avatar_reveal_gate"
                        applyRefreshedFaceMaterial(d, i, hiddenMi, nextShaderPath, hud, splitDirty)
                        d.appliedHidden[i] = true
                        d.appliedShaderPath[i] = nextShaderPath
                    }
                    d.desiredBase[i] = pendingDesiredTextureId(effectiveId, isBaseMedia, isPending = true)
                    d.desiredNormal[i] = if (normalId != null && normalId != d.appliedNormal[i]) {
                        normalId
                    } else if (luminanceBumpId != null &&
                        (luminanceBumpId != d.appliedLuminanceBump[i] || luminanceBumpUsage != d.appliedLuminanceBumpUsage[i])
                    ) {
                        luminanceBumpId
                    } else {
                        null
                    }
                    d.desiredMr[i] = if (mrId != null && mrId != d.appliedMr[i]) mrId else null
                    d.desiredOcclusion[i] = if (occlusionId != null && occlusionId != d.appliedOcclusion[i]) occlusionId else null
                    d.desiredEmissive[i] = pendingDesiredTextureId(emissiveId, isEmissiveMedia, isPending = emissiveId != d.appliedEmissive[i])
                    d.desiredSpecular[i] = when {
                        specularColorId != null && specularColorId != d.appliedSpecularColor[i] -> specularColorId
                        specularId != null && specularId != d.appliedSpecular[i] -> specularId
                        else -> null
                    }
                    recordUnresolvedExtendedTextures(
                        specularColorId = specularColorId,
                        specularColorReady = specularColorId == d.appliedSpecularColor[i],
                        extPlan = extPlan,
                        clearcoatReady = extPlan.clearcoatId == d.appliedClearcoat[i],
                        clearcoatRoughnessReady = extPlan.clearcoatRoughnessId == d.appliedClearcoatRoughness[i],
                        clearcoatNormalReady = extPlan.clearcoatNormalId == d.appliedClearcoatNormal[i],
                        sheenReady = extPlan.sheenId == d.appliedSheen[i],
                        sheenRoughnessReady = extPlan.sheenRoughnessId == d.appliedSheenRoughness[i],
                        anisotropyReady = extPlan.anisotropyId == d.appliedAnisotropy[i],
                        iridescenceReady = extPlan.iridescenceId == d.appliedIridescence[i],
                        iridescenceThicknessReady = extPlan.iridescenceThicknessId == d.appliedIridescenceThickness[i],
                        diffuseTransmissionReady = sheenOwnsSlot || extPlan.diffuseTransmissionId == d.appliedDiffuseTransmission[i],
                        diffuseTransmissionColorReady = sheenOwnsSlot || extPlan.diffuseTransmissionColorId == d.appliedDiffuseTransmissionColor[i],
                        transmissionId = transmissionId,
                        transmissionReady = transmissionId == d.appliedTransmission[i],
                        thicknessId = thicknessId,
                        thicknessReady = thicknessId == d.appliedThickness[i],
                    )
                    return PrimFaceFetchOutcome.ContinueFace // still downloading; retry next sync
                }
                val texHidden = WorldRenderOptimization.shouldHideTransparentFace(
                    hud = hud,
                    isInvisibleTexture = false,
                    alpha = faceAlpha,
                    isBom = isBom,
                    pbrAlphaMode = pbr?.alphaMode,
                    textureFullyTransparent = tex?.isFullyTransparent == true,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                )
                val normalTex = fetchLinearSecondaryTexture(
                    id = normalId,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = secondaryTargetDim,
                    usage = TextureUsage.TANGENT_NORMAL,
                )
                val luminanceBumpTex = if (luminanceBumpId != null && luminanceBumpUsage != null) {
                    fetchLinearSecondaryTexture(
                        id = luminanceBumpId,
                        prioritize = prioritize,
                        prioTier = prioTier,
                        distMeters = distMeters,
                        targetDim = minOf(secondaryTargetDim, LegacySurfaceMaterial.DEFAULT_LUMINANCE_MAX_DIM),
                        usage = luminanceBumpUsage,
                    )
                } else {
                    null
                }
                val mrTex = fetchLinearSecondaryTexture(
                    id = mrId,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = secondaryTargetDim,
                )
                val occlusionTex = if (occlusionId != null && occlusionId == mrId) {
                    mrTex
                } else {
                    fetchLinearSecondaryTexture(
                        id = occlusionId,
                        prioritize = prioritize,
                        prioTier = prioTier,
                        distMeters = distMeters,
                        targetDim = secondaryTargetDim,
                    )
                }
                val emissiveTargetDim = resolveEmissiveTargetDimension(
                    hud = hud,
                    secondaryTargetDim = secondaryTargetDim,
                    baseTargetDim = targetDim,
                )
                val emissiveTex = fetchEmissiveSecondaryTexture(
                    emissiveId = emissiveId,
                    mediaId = mediaId,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = emissiveTargetDim,
                )
                val specAlphaTex = fetchSpecularSecondaryTexture(
                    id = specularId,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = secondaryTargetDim,
                )
                val specColorTex = if (specularColorId != null && specularColorId == specularId) {
                    specAlphaTex
                } else {
                    fetchSpecularSecondaryTexture(
                        id = specularColorId,
                        prioritize = prioritize,
                        prioTier = prioTier,
                        distMeters = distMeters,
                        targetDim = secondaryTargetDim,
                    )
                }
                val splitSpecKey = if (specularNeedsPacked && specularId != null && specularColorId != null && pbr != null) {
                    SplitSpecularKey(
                        specularTextureId = specularId,
                        specularTextureTransform = pbr.specularTextureTransform,
                        specularColorTextureId = specularColorId,
                        specularColorTextureTransform = pbr.specularColorTextureTransform,
                        targetMaxDimension = secondaryTargetDim,
                    )
                } else {
                    null
                }
                val splitSpecCpu = if (splitSpecKey != null) {
                    splitSpecularPackCache.getOrEnqueue(
                        key = splitSpecKey,
                        fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                        onReady = { forceSync = true },
                    )
                } else {
                    null
                }
                val splitSpecGpu = if (splitSpecKey != null && splitSpecCpu != null) {
                    splitSpecularGpuCache.getOrUpload(splitSpecKey, splitSpecCpu)
                } else {
                    null
                }
                val fetchedSpecSel = resolveProgressiveSpecular(
                    mode = specularMode,
                    specularTexture = specAlphaTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                    specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
                    specularColorTexture = specColorTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                    specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
                    packedTexture = splitSpecGpu?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, false) },
                    packedTransform = splitSpecGpu?.outputTransform,
                )
                val fetchedExtPbr = sceneSyncDelegate.fetchExtendedPbrTextures(
                    plan = extPlan,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = secondaryTargetDim,
                )
                val fetchedOrmSel = resolveOrmRepackForFace(pbr, extPlan.hasAnyId, mrId, occlusionId, mrTex, occlusionTex, secondaryTargetDim)
                val transmissionTex = fetchLinearSecondaryTexture(
                    id = transmissionId,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = secondaryTargetDim,
                )
                val thicknessTex = when {
                    thicknessId == null -> null

                    thicknessId == transmissionId -> transmissionTex

                    else -> fetchLinearSecondaryTexture(
                        id = thicknessId,
                        prioritize = prioritize,
                        prioTier = prioTier,
                        distMeters = distMeters,
                        targetDim = secondaryTargetDim,
                    )
                }
                val splitRefractKey = if (refractNeedsPacked && pbr != null && transmissionId != null && thicknessId != null) {
                    SplitTransmissionThicknessKey(
                        transmissionTextureId = transmissionId,
                        transmissionTransform = pbr.transmissionTextureTransform,
                        thicknessTextureId = thicknessId,
                        thicknessTransform = pbr.thicknessTextureTransform,
                        targetMaxDimension = secondaryTargetDim,
                    )
                } else {
                    null
                }
                val splitRefractCpu = if (splitRefractKey != null) {
                    splitTransmissionThicknessPackCache.getOrEnqueue(
                        key = splitRefractKey,
                        fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
                        onReady = { forceSync = true },
                    )
                } else {
                    null
                }
                val splitRefractGpu = if (splitRefractKey != null && splitRefractCpu != null) {
                    splitTransmissionThicknessGpuCache.getOrUpload(splitRefractKey, splitRefractCpu)
                } else {
                    null
                }
                val fetchedRefractSel = resolveProgressiveTransmissionThickness(
                    transmissionTextureId = transmissionId,
                    transmissionTransform = pbr?.transmissionTextureTransform ?: TextureTransform(),
                    thicknessTextureId = thicknessId,
                    thicknessTransform = pbr?.thicknessTextureTransform ?: TextureTransform(),
                    transmissionTexture = transmissionTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                    thicknessTexture = thicknessTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                    packedTexture = splitRefractGpu?.let { FilamentTransmissionThicknessBinding(it.texture, false) },
                    packedTransform = splitRefractGpu?.outputTransform,
                )
                val baseIsPreview = tex?.isPreviewMip == true
                val pbrIsPreview = (normalTex?.isPreviewMip == true) ||
                    (mrTex?.isPreviewMip == true) ||
                    (occlusionTex?.isPreviewMip == true) ||
                    (emissiveTex?.isPreviewMip == true) ||
                    (fetchedSpecSel.texture?.isPreviewMip == true) ||
                    fetchedExtPbr.hasPreviewMip ||
                    (fetchedRefractSel.texture?.isPreviewMip == true)
                val blendTierChanged = WorldRenderOptimization.shouldRebindForBlendTierChange(
                    appliedLitBlendAllowed = d.appliedLitBlendAllowed[i],
                    allowLitBlend = allowLitBlend,
                    appliedShaderPath = d.appliedShaderPath[i],
                    appliedTwoPassBlendAllowed = d.appliedTwoPassBlendAllowed[i],
                    allowTwoPassBlend = allowTwoPassBlend,
                )
                val isMirror = o.reflectionProbe?.isMirror == true
                val wantHighlightForFace = WorldRenderOptimization.shouldHighlightTransparentFace(
                    highlightTransparent = highlightTransparent,
                    hud = hud,
                    isMirror = isMirror,
                    isInvisibleTexture = resolvedBase.isInvisible,
                    faceAlpha = faceAlpha,
                    isBom = isBom,
                    textureHasAlpha = tex?.hasAlpha == true,
                    textureFullyTransparent = tex?.isFullyTransparent == true,
                    pbrAlphaMode = pbr?.alphaMode,
                    pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                    legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                    fullbright = app?.fullbright == true,
                    glow = app?.glow ?: 0f,
                    allowLitBlend = allowLitBlend,
                )
                val readyLuminanceBumpId = if (luminanceBumpTex != null) luminanceBumpId else null
                val readyLuminanceBumpUsage = if (luminanceBumpTex != null) luminanceBumpUsage else null
                val fetchedMediaUvTransform = if (isBaseMedia && tex != null) {
                    resolveFaceMediaAutoScaleTransform(
                        obj = o,
                        faceIndex = f.faceIndex,
                        mediaImpl = faceMediaImpl,
                        residentTextureWidth = tex.width,
                        residentTextureHeight = tex.height,
                        flipV = false,
                    )
                } else {
                    null
                }
                return PrimFaceFetchOutcome.Fetched(
                    PrimFaceFetchedTexturesState(
                        secondaryTargetDim = secondaryTargetDim,
                        prioTier = prioTier,
                        baseColorSpace = baseColorSpace,
                        baseUsage = baseUsage,
                        texHidden = texHidden,
                        normalTex = normalTex,
                        luminanceBumpTex = luminanceBumpTex,
                        mrTex = mrTex,
                        occlusionTex = occlusionTex,
                        emissiveTex = emissiveTex,
                        specAlphaTex = specAlphaTex,
                        specColorTex = specColorTex,
                        splitSpecKey = splitSpecKey,
                        fetchedSpecSel = fetchedSpecSel,
                        fetchedExtPbr = fetchedExtPbr,
                        fetchedOrmSel = fetchedOrmSel,
                        transmissionTex = transmissionTex,
                        thicknessTex = thicknessTex,
                        splitRefractKey = splitRefractKey,
                        fetchedRefractSel = fetchedRefractSel,
                        baseIsPreview = baseIsPreview,
                        pbrIsPreview = pbrIsPreview,
                        blendTierChanged = blendTierChanged,
                        isMirror = isMirror,
                        wantHighlightForFace = wantHighlightForFace,
                        readyLuminanceBumpId = readyLuminanceBumpId,
                        readyLuminanceBumpUsage = readyLuminanceBumpUsage,
                        fetchedMediaUvTransform = fetchedMediaUvTransform,
                    ),
                )
            }
        }
    }
}

private fun WorldRendererMaterialTextureDelegate.tryPostFetchSkipOrRiggedHidePrimFace(
    ctx: PrimTextureRefreshContext,
    ids: PrimFaceRefreshIdsState,
    fetched: PrimFaceFetchedTexturesState,
): Boolean {
    with(host) {
        with(ctx) {
            with(ids) {
                with(fetched) {
                    if (!hasRefreshFaceShaderTierChange(
                            gateStateChanged = gateStateChanged,
                            mirrorTierChanged = mirrorTierChanged,
                            refractTierChanged = refractTierChanged,
                            bomSkinSssTierChanged = bomSkinSssTierChanged,
                            coreLitMaterialChanged = coreLitMaterialChanged,
                            localProbeBucketChanged = localProbeBucketChanged,
                            extProbeUpgradePending = extProbeUpgradePending,
                            blendTierChanged = blendTierChanged,
                            extPbrRoutingChanged = extPbrRoutingChanged,
                        ) &&
                        d.applied[i] == effectiveId && d.appliedMediaUvTransform[i] == fetchedMediaUvTransform &&
                        d.appliedHidden[i] == ((texHidden || isRiggedDisplayGated) && !wantHighlightForFace) &&
                        d.appliedHighlightTransparent[i] == (wantHighlightForFace && !isRiggedDisplayGated) && d.appliedIsBom[i] == isBom &&
                        d.appliedNormal[i] == normalId &&
                        d.appliedLuminanceBump[i] == readyLuminanceBumpId && d.appliedLuminanceBumpUsage[i] == readyLuminanceBumpUsage &&
                        d.appliedMr[i] == mrId &&
                        d.appliedOcclusion[i] == occlusionId &&
                        d.appliedEmissive[i] == emissiveId &&
                        d.appliedSpecular[i] == specularId &&
                        d.appliedSpecularColor[i] == specularColorId &&
                        d.appliedSpecularChannelMask[i] == fetchedSpecSel.channelMask &&
                        d.appliedSpecularPacked[i] == fetchedSpecSel.usingPackedRgba &&
                        d.appliedClearcoat[i] == extPlan.clearcoatId &&
                        d.appliedClearcoatRoughness[i] == extPlan.clearcoatRoughnessId &&
                        d.appliedClearcoatChannelMask[i] == fetchedExtPbr.clearcoatChannelMask &&
                        d.appliedClearcoatPacked[i] == fetchedExtPbr.clearcoatUsingPackedRg &&
                        d.appliedClearcoatNormal[i] == extPlan.clearcoatNormalId &&
                        d.appliedSheen[i] == extPlan.sheenId &&
                        d.appliedSheenRoughness[i] == extPlan.sheenRoughnessId &&
                        d.appliedSheenChannelMask[i] == fetchedExtPbr.sheenChannelMask &&
                        d.appliedSheenPacked[i] == fetchedExtPbr.sheenUsingPackedRgba &&
                        d.appliedAnisotropy[i] == extPlan.anisotropyId &&
                        d.appliedIridescence[i] == extPlan.iridescenceId &&
                        d.appliedIridescenceThickness[i] == extPlan.iridescenceThicknessId &&
                        d.appliedIridescenceChannelMask[i] == fetchedExtPbr.iridescenceChannelMask &&
                        d.appliedClearcoatIridescencePacked[i] == fetchedExtPbr.clearcoatIridescencePacked &&
                        d.appliedDiffuseTransmission[i] == extPlan.diffuseTransmissionId &&
                        d.appliedDiffuseTransmissionColor[i] == extPlan.diffuseTransmissionColorId &&
                        d.appliedDiffuseTransmissionChannelMask[i] == fetchedExtPbr.diffuseTransmissionChannelMask &&
                        d.appliedDiffuseTransmissionPacked[i] == fetchedExtPbr.diffuseTransmissionPacked &&
                        d.appliedTransmission[i] == transmissionId &&
                        d.appliedThickness[i] == thicknessId &&
                        d.appliedTransmissionThicknessChannelMask[i] == fetchedRefractSel.channelMask &&
                        d.appliedTransmissionThicknessPacked[i] == fetchedRefractSel.usingPackedRg &&
                        d.appliedOrmPacked[i] == fetchedOrmSel.usingPackedOrm &&
                        d.appliedExtPbrReady[i] == extPbrReadyForFace &&
                        d.appliedAllowSecondaryMaps[i] == allowSecondaryMaps &&
                        d.pbrFp[i] == fp &&
                        d.appliedPreview[i] == baseIsPreview && d.appliedPbrPreview[i] == pbrIsPreview
                    ) {
                        d.appliedLitBlendAllowed[i] = allowLitBlend
                        d.appliedTwoPassBlendAllowed[i] = allowTwoPassBlend
                        d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                        d.desiredBase[i] = null
                        d.desiredNormal[i] = if (normalId != null && normalTex == null) {
                            normalId
                        } else if (luminanceBumpId != null && luminanceBumpTex == null) {
                            luminanceBumpId
                        } else {
                            null
                        }
                        d.desiredMr[i] = if (mrId != null && mrTex == null) mrId else null
                        d.desiredOcclusion[i] = if (occlusionId != null && occlusionTex == null) occlusionId else null
                        d.desiredEmissive[i] = pendingDesiredTextureId(emissiveId, isEmissiveMedia, isPending = emissiveTex == null)
                        d.desiredSpecular[i] = when {
                            specularColorId != null && specColorTex == null -> specularColorId
                            specularId != null && specAlphaTex == null -> specularId
                            else -> null
                        }
                        recordUnresolvedExtendedTextures(
                            specularColorId = specularColorId,
                            specularColorReady = specColorTex != null || fetchedSpecSel.usingPackedRgba,
                            extPlan = extPlan,
                            clearcoatReady = fetchedExtPbr.clearcoatTex != null || fetchedExtPbr.clearcoatUsingPackedRg,
                            clearcoatRoughnessReady = fetchedExtPbr.clearcoatRoughnessResident,
                            clearcoatNormalReady = fetchedExtPbr.clearcoatNormalTex != null,
                            sheenReady = fetchedExtPbr.sheenTex != null || fetchedExtPbr.sheenUsingPackedRgba,
                            sheenRoughnessReady = fetchedExtPbr.sheenRoughnessResident,
                            anisotropyReady = fetchedExtPbr.anisotropyTex != null,
                            iridescenceReady = fetchedExtPbr.iridescenceRawTex != null || fetchedExtPbr.clearcoatIridescencePacked,
                            iridescenceThicknessReady = fetchedExtPbr.iridescenceThicknessRawTex != null || fetchedExtPbr.clearcoatIridescencePacked,
                            diffuseTransmissionReady = sheenOwnsSlot || fetchedExtPbr.diffuseTransmissionRawTex != null || fetchedExtPbr.diffuseTransmissionPacked,
                            diffuseTransmissionColorReady = sheenOwnsSlot || fetchedExtPbr.diffuseTransmissionColorRawTex != null || fetchedExtPbr.diffuseTransmissionPacked,
                            transmissionId = transmissionId,
                            transmissionReady = transmissionTex != null || fetchedRefractSel.usingPackedRg,
                            thicknessId = thicknessId,
                            thicknessReady = thicknessTex != null || fetchedRefractSel.usingPackedRg,
                        )
                        return true
                    }
                    if (texHidden || isRiggedDisplayGated) {
                        val wantTexHighlight = wantHighlightForFace && !isRiggedDisplayGated
                        val hiddenMi = if (wantTexHighlight) {
                            materials.face(
                                HIGHLIGHT_TRANSPARENT_APPEARANCE,
                                null,
                                blend = true,
                                lighting,
                                doubleSided = true,
                                outputLinear = true,
                                hud = false,
                                allowTwoPassBlend = false,
                            )
                        } else {
                            hiddenFaceMaterial()
                        }
                        val nextShaderPath = when {
                            isRiggedDisplayGated -> "hidden_avatar_reveal_gate"
                            wantTexHighlight -> "prim_blend_highlight"
                            else -> "hidden"
                        }
                        applyRefreshedFaceMaterial(d, i, hiddenMi, nextShaderPath, hud, splitDirty)
                        touchIfUnbound(d.applied[i], effectiveId)
                        d.applied[i] = effectiveId
                        d.appliedMediaUvTransform[i] = null
                        d.desiredBase[i] = null
                        d.appliedHidden[i] = !wantTexHighlight
                        d.appliedHighlightTransparent[i] = wantTexHighlight
                        d.appliedIsBom[i] = isBom
                        touchIfUnbound(d.appliedNormal[i], normalId)
                        d.appliedNormal[i] = normalId
                        touchIfUnbound(d.appliedLuminanceBump[i], null)
                        d.appliedLuminanceBump[i] = null
                        d.appliedLuminanceBumpUsage[i] = null
                        touchIfUnbound(d.appliedMr[i], mrId)
                        d.appliedMr[i] = mrId
                        touchIfUnbound(d.appliedOcclusion[i], occlusionId)
                        d.appliedOcclusion[i] = occlusionId
                        touchIfUnbound(d.appliedEmissive[i], emissiveId)
                        d.appliedEmissive[i] = emissiveId
                        touchIfUnbound(d.appliedSpecular[i], specularId)
                        d.appliedSpecular[i] = specularId
                        touchIfUnbound(d.appliedSpecularColor[i], specularColorId)
                        d.appliedSpecularColor[i] = specularColorId
                        d.appliedSpecularChannelMask[i] = SpecularChannelMode.MASK_NONE
                        d.appliedSpecularPacked[i] = false
                        touchIfUnbound(d.appliedClearcoat[i], extPlan.clearcoatId)
                        d.appliedClearcoat[i] = extPlan.clearcoatId
                        touchIfUnbound(d.appliedClearcoatRoughness[i], extPlan.clearcoatRoughnessId)
                        d.appliedClearcoatRoughness[i] = extPlan.clearcoatRoughnessId
                        d.appliedClearcoatChannelMask[i] = ClearcoatChannelMask.NONE
                        d.appliedClearcoatPacked[i] = false
                        touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                        d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                        touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                        d.appliedSheen[i] = extPlan.sheenId
                        touchIfUnbound(d.appliedSheenRoughness[i], extPlan.sheenRoughnessId)
                        d.appliedSheenRoughness[i] = extPlan.sheenRoughnessId
                        d.appliedSheenChannelMask[i] = SheenChannelMask.NONE
                        d.appliedSheenPacked[i] = false
                        touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                        d.appliedAnisotropy[i] = extPlan.anisotropyId
                        touchIfUnbound(d.appliedIridescence[i], extPlan.iridescenceId)
                        d.appliedIridescence[i] = extPlan.iridescenceId
                        touchIfUnbound(d.appliedIridescenceThickness[i], extPlan.iridescenceThicknessId)
                        d.appliedIridescenceThickness[i] = extPlan.iridescenceThicknessId
                        d.appliedIridescenceChannelMask[i] = ClearcoatIridescenceChannelMask.NONE
                        d.appliedClearcoatIridescencePacked[i] = false
                        touchIfUnbound(d.appliedDiffuseTransmission[i], extPlan.diffuseTransmissionId)
                        d.appliedDiffuseTransmission[i] = extPlan.diffuseTransmissionId
                        touchIfUnbound(d.appliedDiffuseTransmissionColor[i], extPlan.diffuseTransmissionColorId)
                        d.appliedDiffuseTransmissionColor[i] = extPlan.diffuseTransmissionColorId
                        d.appliedDiffuseTransmissionChannelMask[i] = DiffuseTransmissionChannelMask.NONE
                        d.appliedDiffuseTransmissionPacked[i] = false
                        touchIfUnbound(d.appliedTransmission[i], transmissionId)
                        d.appliedTransmission[i] = transmissionId
                        touchIfUnbound(d.appliedThickness[i], thicknessId)
                        d.appliedThickness[i] = thicknessId
                        d.appliedTransmissionThicknessChannelMask[i] = TransmissionThicknessChannelMask.NONE
                        d.appliedTransmissionThicknessPacked[i] = false
                        d.appliedOrmPacked[i] = false
                        d.appliedExtPbrReady[i] = extPbrReadyForFace
                        d.desiredNormal[i] = null
                        d.desiredMr[i] = null
                        d.desiredOcclusion[i] = null
                        d.desiredEmissive[i] = null
                        d.desiredSpecular[i] = null
                        d.appliedPreview[i] = baseIsPreview
                        d.appliedPbrPreview[i] = pbrIsPreview
                        d.pbrFp[i] = fp
                        d.appliedShaderPath[i] = nextShaderPath
                        d.appliedPbrAlpha[i] = pbr?.alphaMode?.name
                        d.appliedInvisibleTex[i] = resolvedBase.isInvisible
                        d.appliedFaceAlpha[i] = faceAlpha
                        d.appliedAllowSecondaryMaps[i] = allowSecondaryMaps
                        d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                        return true
                    }
                }
            }
        }
    }
    return false
}

private fun WorldRendererMaterialTextureDelegate.commitLivePrimFaceMaterial(
    ctx: PrimTextureRefreshContext,
    ids: PrimFaceRefreshIdsState,
    fetched: PrimFaceFetchedTexturesState,
) {
    with(host) {
        with(ctx) {
            with(ids) {
                with(fetched) {
                    // Re-resolve resident textures after all 4 PBR slots are fetched so an intra-frame
                    // preview-mip promotion or LRU eviction cannot leave a retired/destroyed Texture handle.
                    val liveTex = if (effectiveId == null) {
                        null
                    } else if (isBaseMedia) {
                        gpuTextures.getResidentMedia(effectiveId, baseColorSpace)
                    } else {
                        gpuTextures.peekResident(effectiveId, baseColorSpace, baseUsage)
                    }
                    val liveNormalTex = if (normalId != null) gpuTextures.peekResident(normalId, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false) else null
                    val liveLuminanceBumpTex = if (luminanceBumpId != null && luminanceBumpUsage != null) {
                        gpuTextures.peekResident(luminanceBumpId, TextureColorSpace.LINEAR, luminanceBumpUsage, allowCompactRgb565 = false)
                    } else {
                        null
                    }
                    val liveMrTex = if (mrId != null) gpuTextures.peekResident(mrId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveOcclusionTex = if (occlusionId != null) gpuTextures.peekResident(occlusionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false) else null
                    val liveEmissiveTex = if (emissiveId == null) {
                        null
                    } else if (isEmissiveMedia) {
                        gpuTextures.getResidentMedia(emissiveId, TextureColorSpace.SRGB)
                    } else {
                        gpuTextures.peekResident(emissiveId, TextureColorSpace.SRGB)
                    }
                    val liveSpecAlphaTex = if (specularId != null) gpuTextures.peekResident(specularId, TextureColorSpace.SRGB, allowCompactRgb565 = false) else null
                    val liveSpecColorTex = when {
                        specularColorId == null -> null
                        specularColorId == specularId -> liveSpecAlphaTex
                        else -> gpuTextures.peekResident(specularColorId, TextureColorSpace.SRGB, allowCompactRgb565 = false)
                    }
                    val liveSplitSpecGpu = if (splitSpecKey != null) splitSpecularGpuCache.peek(splitSpecKey) else null
                    val liveSpecSel = resolveProgressiveSpecular(
                        mode = specularMode,
                        specularTexture = liveSpecAlphaTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
                        specularColorTexture = liveSpecColorTex?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, it.isPreviewMip) },
                        specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
                        packedTexture = liveSplitSpecGpu?.let { FilamentSpecularBinding(it.texture, it.requiresShaderSrgbDecode, false) },
                        packedTransform = liveSplitSpecGpu?.outputTransform,
                    )
                    val liveExtPbr = sceneSyncDelegate.peekResidentExtendedPbrTextures(extPlan, secondaryTargetDim)
                    val liveOrmSel = peekOrmRepackForFace(pbr, extPlan.hasAnyId, mrId, occlusionId, liveMrTex, liveOcclusionTex, secondaryTargetDim)
                    val liveTransmissionTex = if (transmissionId != null) {
                        gpuTextures.peekResident(transmissionId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    } else {
                        null
                    }
                    val liveThicknessTex = when {
                        thicknessId == null -> null
                        thicknessId == transmissionId -> liveTransmissionTex
                        else -> gpuTextures.peekResident(thicknessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                    }
                    val liveSplitRefractGpu = if (splitRefractKey != null) splitTransmissionThicknessGpuCache.peek(splitRefractKey) else null
                    val liveRefractSel = resolveProgressiveTransmissionThickness(
                        transmissionTextureId = transmissionId,
                        transmissionTransform = pbr?.transmissionTextureTransform ?: TextureTransform(),
                        thicknessTextureId = thicknessId,
                        thicknessTransform = pbr?.thicknessTextureTransform ?: TextureTransform(),
                        transmissionTexture = liveTransmissionTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        thicknessTexture = liveThicknessTex?.let { FilamentTransmissionThicknessBinding(it.texture, it.isPreviewMip) },
                        packedTexture = liveSplitRefractGpu?.let { FilamentTransmissionThicknessBinding(it.texture, false) },
                        packedTransform = liveSplitRefractGpu?.outputTransform,
                    )
                    if (effectiveId != null && liveTex == null) {
                        d.desiredBase[i] = pendingDesiredTextureId(effectiveId, isBaseMedia, isPending = true)
                        d.desiredNormal[i] = if (normalId != null && liveNormalTex == null) {
                            normalId
                        } else if (luminanceBumpId != null && liveLuminanceBumpTex == null) {
                            luminanceBumpId
                        } else {
                            null
                        }
                        d.desiredMr[i] = if (mrId != null && liveMrTex == null) mrId else null
                        d.desiredOcclusion[i] = if (occlusionId != null && liveOcclusionTex == null) occlusionId else null
                        d.desiredEmissive[i] = pendingDesiredTextureId(emissiveId, isEmissiveMedia, isPending = liveEmissiveTex == null)
                        d.desiredSpecular[i] = when {
                            specularColorId != null && liveSpecColorTex == null -> specularColorId
                            specularId != null && liveSpecAlphaTex == null -> specularId
                            else -> null
                        }
                        recordUnresolvedExtendedTextures(
                            specularColorId = specularColorId,
                            specularColorReady = liveSpecColorTex != null || liveSpecSel.usingPackedRgba,
                            extPlan = extPlan,
                            clearcoatReady = liveExtPbr.clearcoatTex != null || liveExtPbr.clearcoatUsingPackedRg,
                            clearcoatRoughnessReady = liveExtPbr.clearcoatRoughnessResident,
                            clearcoatNormalReady = liveExtPbr.clearcoatNormalTex != null,
                            sheenReady = liveExtPbr.sheenTex != null || liveExtPbr.sheenUsingPackedRgba,
                            sheenRoughnessReady = liveExtPbr.sheenRoughnessResident,
                            anisotropyReady = liveExtPbr.anisotropyTex != null,
                            iridescenceReady = liveExtPbr.iridescenceRawTex != null || liveExtPbr.clearcoatIridescencePacked,
                            iridescenceThicknessReady = liveExtPbr.iridescenceThicknessRawTex != null || liveExtPbr.clearcoatIridescencePacked,
                            diffuseTransmissionReady = sheenOwnsSlot || liveExtPbr.diffuseTransmissionRawTex != null || liveExtPbr.diffuseTransmissionPacked,
                            diffuseTransmissionColorReady = sheenOwnsSlot || liveExtPbr.diffuseTransmissionColorRawTex != null || liveExtPbr.diffuseTransmissionPacked,
                            transmissionId = transmissionId,
                            transmissionReady = liveTransmissionTex != null || liveRefractSel.usingPackedRg,
                            thicknessId = thicknessId,
                            thicknessReady = liveThicknessTex != null || liveRefractSel.usingPackedRg,
                        )
                        return
                    }
                    val applyHighlight = WorldRenderOptimization.shouldHighlightTransparentFace(
                        highlightTransparent = highlightTransparent,
                        hud = hud,
                        isMirror = isMirror,
                        isInvisibleTexture = resolvedBase.isInvisible,
                        faceAlpha = faceAlpha,
                        isBom = isBom,
                        textureHasAlpha = liveTex?.hasAlpha == true,
                        textureFullyTransparent = liveTex?.isFullyTransparent == true,
                        pbrAlphaMode = pbr?.alphaMode,
                        pbrAlphaCutoff = pbr?.alphaCutoff ?: 0.5f,
                        legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                        legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                        fullbright = app?.fullbright == true,
                        glow = app?.glow ?: 0f,
                        allowLitBlend = allowLitBlend,
                    )
                    val (mi, shaderLabel) = if (applyHighlight) {
                        materials.face(
                            HIGHLIGHT_TRANSPARENT_APPEARANCE,
                            null,
                            blend = true,
                            lighting,
                            doubleSided = true,
                            outputLinear = true,
                            hud = false,
                            allowTwoPassBlend = false,
                        ) to WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_HIGHLIGHT
                    } else {
                        instanceForWithLabel(
                            o,
                            f,
                            liveTex,
                            pbr,
                            liveNormalTex,
                            liveOrmSel.mrTexture,
                            liveEmissiveTex,
                            hud,
                            isBom = isBom,
                            legacyMaterial = legacyMat,
                            occlusionTex = liveOrmSel.occlusionTexture,
                            mrKhrOverride = if (liveOrmSel.usingPackedOrm) liveOrmSel.occlusionTransform else null,
                            occlusionKhrOverride = if (liveOrmSel.usingPackedOrm) liveOrmSel.occlusionTransform else null,
                            specularTextureOverride = liveSpecSel.texture?.texture,
                            specularRequiresSrgbOverride = liveSpecSel.texture?.requiresShaderSrgbDecode,
                            specularKhrOverride = if (liveSpecSel.texture != null) liveSpecSel.transform else null,
                            specularChannelMask = liveSpecSel.channelMask,
                            extendedPbrTextures = liveExtPbr,
                            transmissionThicknessTextureOverride = liveRefractSel.texture?.texture,
                            transmissionKhrOverride = if (liveRefractSel.texture != null) liveRefractSel.transmissionTransform else null,
                            thicknessKhrOverride = if (liveRefractSel.texture != null) liveRefractSel.thicknessTransform else null,
                            transmissionThicknessChannelMask = liveRefractSel.channelMask,
                            fallbackLuminanceBumpTex = liveLuminanceBumpTex,
                            priorityTier = prioTier,
                            distanceSq = distMeters * distMeters,
                            allowSecondaryMaps = allowSecondaryMaps,
                            resolvedBase = resolvedBase,
                            allowExtendedPbrPasses = allowExtendedPbrPasses,
                        )
                    }
                    applyRefreshedFaceMaterial(d, i, mi, shaderLabel, hud, splitDirty)
                    touchIfUnbound(d.applied[i], effectiveId)
                    d.applied[i] = effectiveId
                    d.appliedMediaUvTransform[i] = if (isBaseMedia && liveTex != null) {
                        resolveFaceMediaAutoScaleTransform(
                            obj = o,
                            faceIndex = f.faceIndex,
                            mediaImpl = faceMediaImpl,
                            residentTextureWidth = liveTex.width,
                            residentTextureHeight = liveTex.height,
                            flipV = false,
                        )
                    } else {
                        null
                    }
                    d.desiredBase[i] = null
                    d.appliedHidden[i] = false
                    d.appliedHighlightTransparent[i] = applyHighlight
                    d.appliedIsBom[i] = isBom
                    if (normalId == null || liveNormalTex != null) {
                        touchIfUnbound(d.appliedNormal[i], normalId)
                        d.appliedNormal[i] = normalId
                        d.desiredNormal[i] = null
                    } else {
                        d.desiredNormal[i] = normalId
                    }
                    if (luminanceBumpId == null || liveLuminanceBumpTex != null) {
                        touchIfUnbound(d.appliedLuminanceBump[i], luminanceBumpId)
                        d.appliedLuminanceBump[i] = luminanceBumpId
                        d.appliedLuminanceBumpUsage[i] = luminanceBumpUsage
                    } else {
                        touchIfUnbound(d.appliedLuminanceBump[i], null)
                        d.appliedLuminanceBump[i] = null
                        d.appliedLuminanceBumpUsage[i] = null
                        if (d.desiredNormal[i] == null) {
                            d.desiredNormal[i] = luminanceBumpId
                        }
                    }
                    if (mrId == null || liveMrTex != null) {
                        touchIfUnbound(d.appliedMr[i], mrId)
                        d.appliedMr[i] = mrId
                        d.desiredMr[i] = null
                    } else {
                        d.desiredMr[i] = mrId
                    }
                    if (occlusionId == null || liveOcclusionTex != null) {
                        touchIfUnbound(d.appliedOcclusion[i], occlusionId)
                        d.appliedOcclusion[i] = occlusionId
                        d.desiredOcclusion[i] = null
                    } else {
                        d.desiredOcclusion[i] = occlusionId
                    }
                    if (emissiveId == null || liveEmissiveTex != null) {
                        touchIfUnbound(d.appliedEmissive[i], emissiveId)
                        d.appliedEmissive[i] = emissiveId
                        d.desiredEmissive[i] = null
                    } else {
                        d.desiredEmissive[i] = pendingDesiredTextureId(emissiveId, isEmissiveMedia, isPending = true)
                    }
                    if (specularId == null || liveSpecAlphaTex != null || liveSpecSel.usingPackedRgba) {
                        touchIfUnbound(d.appliedSpecular[i], specularId)
                        d.appliedSpecular[i] = specularId
                    }
                    if (specularColorId == null || liveSpecColorTex != null || liveSpecSel.usingPackedRgba) {
                        touchIfUnbound(d.appliedSpecularColor[i], specularColorId)
                        d.appliedSpecularColor[i] = specularColorId
                    }
                    d.appliedSpecularChannelMask[i] = liveSpecSel.channelMask
                    d.appliedSpecularPacked[i] = liveSpecSel.usingPackedRgba
                    d.desiredSpecular[i] = when {
                        liveSpecSel.usingPackedRgba -> null
                        specularColorId != null && liveSpecColorTex == null -> specularColorId
                        specularId != null && liveSpecAlphaTex == null -> specularId
                        else -> null
                    }
                    if (extPlan.clearcoatId == null || liveExtPbr.clearcoatTex != null || liveExtPbr.clearcoatUsingPackedRg) {
                        touchIfUnbound(d.appliedClearcoat[i], extPlan.clearcoatId)
                        d.appliedClearcoat[i] = extPlan.clearcoatId
                    }
                    if (extPlan.clearcoatRoughnessId == null || liveExtPbr.clearcoatRoughnessResident) {
                        touchIfUnbound(d.appliedClearcoatRoughness[i], extPlan.clearcoatRoughnessId)
                        d.appliedClearcoatRoughness[i] = extPlan.clearcoatRoughnessId
                    }
                    d.appliedClearcoatChannelMask[i] = liveExtPbr.clearcoatChannelMask
                    d.appliedClearcoatPacked[i] = liveExtPbr.clearcoatUsingPackedRg
                    if (extPlan.clearcoatNormalId == null || liveExtPbr.clearcoatNormalTex != null) {
                        touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                        d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                    }
                    if (extPlan.sheenId == null || liveExtPbr.sheenTex != null || liveExtPbr.sheenUsingPackedRgba) {
                        touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                        d.appliedSheen[i] = extPlan.sheenId
                    }
                    if (extPlan.sheenRoughnessId == null || liveExtPbr.sheenRoughnessResident) {
                        touchIfUnbound(d.appliedSheenRoughness[i], extPlan.sheenRoughnessId)
                        d.appliedSheenRoughness[i] = extPlan.sheenRoughnessId
                    }
                    d.appliedSheenChannelMask[i] = liveExtPbr.sheenChannelMask
                    d.appliedSheenPacked[i] = liveExtPbr.sheenUsingPackedRgba
                    if (extPlan.anisotropyId == null || liveExtPbr.anisotropyTex != null) {
                        touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                        d.appliedAnisotropy[i] = extPlan.anisotropyId
                    }
                    if (extPlan.iridescenceId == null || liveExtPbr.iridescenceRawTex != null || liveExtPbr.clearcoatIridescencePacked) {
                        touchIfUnbound(d.appliedIridescence[i], extPlan.iridescenceId)
                        d.appliedIridescence[i] = extPlan.iridescenceId
                    }
                    if (extPlan.iridescenceThicknessId == null || liveExtPbr.iridescenceThicknessRawTex != null || liveExtPbr.clearcoatIridescencePacked) {
                        touchIfUnbound(d.appliedIridescenceThickness[i], extPlan.iridescenceThicknessId)
                        d.appliedIridescenceThickness[i] = extPlan.iridescenceThicknessId
                    }
                    d.appliedIridescenceChannelMask[i] = liveExtPbr.iridescenceChannelMask
                    d.appliedClearcoatIridescencePacked[i] = liveExtPbr.clearcoatIridescencePacked
                    if (extPlan.diffuseTransmissionId == null || sheenOwnsSlot || liveExtPbr.diffuseTransmissionRawTex != null || liveExtPbr.diffuseTransmissionPacked) {
                        touchIfUnbound(d.appliedDiffuseTransmission[i], extPlan.diffuseTransmissionId)
                        d.appliedDiffuseTransmission[i] = extPlan.diffuseTransmissionId
                    }
                    if (extPlan.diffuseTransmissionColorId == null || sheenOwnsSlot || liveExtPbr.diffuseTransmissionColorRawTex != null || liveExtPbr.diffuseTransmissionPacked) {
                        touchIfUnbound(d.appliedDiffuseTransmissionColor[i], extPlan.diffuseTransmissionColorId)
                        d.appliedDiffuseTransmissionColor[i] = extPlan.diffuseTransmissionColorId
                    }
                    d.appliedDiffuseTransmissionChannelMask[i] = liveExtPbr.diffuseTransmissionChannelMask
                    d.appliedDiffuseTransmissionPacked[i] = liveExtPbr.diffuseTransmissionPacked
                    if (transmissionId == null || liveTransmissionTex != null || liveRefractSel.usingPackedRg) {
                        touchIfUnbound(d.appliedTransmission[i], transmissionId)
                        d.appliedTransmission[i] = transmissionId
                    }
                    if (thicknessId == null || liveThicknessTex != null || liveRefractSel.usingPackedRg) {
                        touchIfUnbound(d.appliedThickness[i], thicknessId)
                        d.appliedThickness[i] = thicknessId
                    }
                    recordUnresolvedExtendedTextures(
                        specularColorId = specularColorId,
                        specularColorReady = liveSpecColorTex != null || liveSpecSel.usingPackedRgba,
                        extPlan = extPlan,
                        clearcoatReady = liveExtPbr.clearcoatTex != null || liveExtPbr.clearcoatUsingPackedRg,
                        clearcoatRoughnessReady = liveExtPbr.clearcoatRoughnessResident,
                        clearcoatNormalReady = liveExtPbr.clearcoatNormalTex != null,
                        sheenReady = liveExtPbr.sheenTex != null || liveExtPbr.sheenUsingPackedRgba,
                        sheenRoughnessReady = liveExtPbr.sheenRoughnessResident,
                        anisotropyReady = liveExtPbr.anisotropyTex != null,
                        iridescenceReady = liveExtPbr.iridescenceRawTex != null || liveExtPbr.clearcoatIridescencePacked,
                        iridescenceThicknessReady = liveExtPbr.iridescenceThicknessRawTex != null || liveExtPbr.clearcoatIridescencePacked,
                        diffuseTransmissionReady = sheenOwnsSlot || liveExtPbr.diffuseTransmissionRawTex != null || liveExtPbr.diffuseTransmissionPacked,
                        diffuseTransmissionColorReady = sheenOwnsSlot || liveExtPbr.diffuseTransmissionColorRawTex != null || liveExtPbr.diffuseTransmissionPacked,
                        transmissionId = transmissionId,
                        transmissionReady = liveTransmissionTex != null || liveRefractSel.usingPackedRg,
                        thicknessId = thicknessId,
                        thicknessReady = liveThicknessTex != null || liveRefractSel.usingPackedRg,
                    )
                    d.appliedTransmissionThicknessChannelMask[i] = liveRefractSel.channelMask
                    d.appliedTransmissionThicknessPacked[i] = liveRefractSel.usingPackedRg
                    d.appliedOrmPacked[i] = liveOrmSel.usingPackedOrm
                    d.appliedExtPbrReady[i] = extPbrReadyForFace
                    d.appliedPreview[i] = liveTex?.isPreviewMip == true
                    d.appliedPbrPreview[i] = (liveNormalTex?.isPreviewMip == true) ||
                        (liveMrTex?.isPreviewMip == true) ||
                        (liveOcclusionTex?.isPreviewMip == true) ||
                        (liveEmissiveTex?.isPreviewMip == true) ||
                        (liveSpecSel.texture?.isPreviewMip == true) ||
                        liveExtPbr.hasPreviewMip ||
                        (liveRefractSel.texture?.isPreviewMip == true)
                    d.pbrFp[i] = fp
                    d.appliedShaderPath[i] = shaderLabel
                    if (!hud && shaderLabel == "prim_mirror") {
                        d.mirrorLocalId = o.localId
                    }
                    d.appliedPbrAlpha[i] = pbr?.alphaMode?.name
                    d.appliedInvisibleTex[i] = resolvedBase.isInvisible
                    d.appliedFaceAlpha[i] = faceAlpha
                    d.appliedLitBlendAllowed[i] = allowLitBlend
                    d.appliedTwoPassBlendAllowed[i] = allowTwoPassBlend
                    d.appliedAllowSecondaryMaps[i] = allowSecondaryMaps
                    d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                }
            }
        }
    }
}
