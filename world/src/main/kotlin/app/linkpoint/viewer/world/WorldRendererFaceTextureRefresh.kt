package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.ProgressiveOrmSelection
import app.linkpoint.viewer.world.shared.ProgressiveSpecularSelection
import app.linkpoint.viewer.world.shared.ProgressiveTransmissionThicknessSelection
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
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

internal class PrimTextureRefreshContext(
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

internal class PrimFaceRefreshIdsState(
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

internal class PrimFaceFetchedTexturesState(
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

internal sealed interface PrimFaceFetchOutcome {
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
