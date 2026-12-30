package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SKIN_PBR
import app.linkpoint.viewer.world.WorldRenderer.Companion.HIGHLIGHT_TRANSPARENT_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import com.google.android.filament.*
import java.util.UUID

internal class WorldRendererMaterialTextureDelegate(
    internal val host: WorldRenderer,
) {
    fun refreshTextures(d: Drawn, o: SimObject, hud: Boolean = false, distMeters: Float = 0f) {
        with(host) {
            val inst = rm.getInstance(d.entity)
            if (o.isAvatar) {
                refreshAvatarTextures(d, o, inst, distMeters)
                return
            }
            if (o.localId in waterHiddenLocalIds) {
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
                        touchIfUnbound(d.appliedClearcoatNormal[i], null)
                        d.appliedClearcoatNormal[i] = null
                        touchIfUnbound(d.appliedSheen[i], null)
                        d.appliedSheen[i] = null
                        touchIfUnbound(d.appliedAnisotropy[i], null)
                        d.appliedAnisotropy[i] = null
                        touchIfUnbound(d.appliedTransmission[i], null)
                        d.appliedTransmission[i] = null
                        touchIfUnbound(d.appliedThickness[i], null)
                        d.appliedThickness[i] = null
                        d.appliedTransmissionThicknessChannelMask[i] = TransmissionThicknessChannelMask.NONE
                        d.appliedTransmissionThicknessPacked[i] = false
                        d.appliedOrmPacked[i] = false
                        d.appliedExtPbrReady[i] = false
                        d.appliedAllowSecondaryMaps[i] = false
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
            val ownerAvatar = if (!hud && d.ownerAvatarLocalId != null) session.scene.get(d.ownerAvatarLocalId) else null
            val ownerAppearance = ownerAvatar?.let { session.scene.avatarAppearance(it.fullId) }
            val ownerBomOverride: ((Int) -> UUID?)? = if (ownerAvatar != null && ownerAvatar.fullId == session.selfId) {
                session.localTextures::resolveBomOverride
            } else {
                null
            }
            val isRiggedDisplayGated = !hud &&
                d.isRiggedAttachment &&
                ownerAvatar != null &&
                renderDebugFilter.isolatedLocalId != o.localId &&
                avatarRevealCoordinator.isAttachmentDisplayGated(ownerAvatar.localId)
            val allowLitBlend = isLitBlendAllowed()
            val allowTwoPassBlend = !hud && isTwoPassBlendAllowed(allowLitBlend)
            val resolvedLocalProbeId = sceneSyncDelegate.resolveObjectLocalProbeId(o, hud)
            val localProbeBucketChanged = !hud && d.appliedLocalProbeId != resolvedLocalProbeId
            val tierPolicy = RenderTierPolicy.forTier(deviceTier)
            val budgetSnapshot = currentBudget
            val avatarQuality = resolveAvatarQualityPolicy(budgetSnapshot)
            val isAvatarAttachment = !hud && ownerAvatar != null
            val allowExtendedPbrPasses = if (isAvatarAttachment) avatarQuality.avatarPbrExtendedPassesAllowed else true
            val splitDirty = BooleanArray(1)
            var nextPendingExtended: MutableSet<UUID>? = null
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
                clearcoatNormalReady: Boolean,
                sheenReady: Boolean,
                anisotropyReady: Boolean,
                transmissionId: UUID?,
                transmissionReady: Boolean,
                thicknessId: UUID?,
                thicknessReady: Boolean,
            ) {
                if (specularColorId != null && !specularColorReady) recordPendingExtended(specularColorId)
                if (extPlan.clearcoatId != null && !clearcoatReady) recordPendingExtended(extPlan.clearcoatId)
                if (extPlan.clearcoatNormalId != null && !clearcoatNormalReady) recordPendingExtended(extPlan.clearcoatNormalId)
                if (extPlan.sheenId != null && !sheenReady) recordPendingExtended(extPlan.sheenId)
                if (extPlan.anisotropyId != null && !anisotropyReady) recordPendingExtended(extPlan.anisotropyId)
                if (transmissionId != null && !transmissionReady) recordPendingExtended(transmissionId)
                if (thicknessId != null && !thicknessReady) recordPendingExtended(thicknessId)
            }
            for ((i, app) in d.apps.withIndex()) {
                val f = d.faces[i]
                val pbr = resolvePbr(o, f)
                val legacyMat = resolveLegacyMaterial(o, f.faceIndex, app)
                val faceTexId = if (app?.hasTexture == true) app.textureId else null
                val rawMediaId = o.mediaTextureIds.getOrNull(f.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
                val mediaId = resolveRlvaEffectiveMediaId(rawMediaId, rlvaCameraTextureOverride, hud)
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
                    d.appliedClearcoatNormal[i] != null ||
                    d.appliedSheen[i] != null ||
                    d.appliedAnisotropy[i] != null ||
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
                val transmissionId = if (!allowSecondaryMaps) {
                    null
                } else {
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = rawTransmissionId,
                        hasOwnerAvatar = ownerAvatar != null,
                        state = ownerAppearance,
                        avatarObjectTextures = ownerAvatar?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                }
                val thicknessId = if (!allowSecondaryMaps) {
                    null
                } else {
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = rawThicknessId,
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
                ) { rawId ->
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = rawId,
                        hasOwnerAvatar = ownerAvatar != null,
                        state = ownerAppearance,
                        avatarObjectTextures = ownerAvatar?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                }
                val extPbrReadyForFace = extPlan.hasAnyId && when (pbr?.alphaMode) {
                    AlphaMode.MASK -> if (extPlan.anisotropyId == null) {
                        materials.isPrimLitExtProbeMaskReady || materials.isPrimLitExtMaskReady
                    } else {
                        materials.isPrimLitExtMaskReady
                    }

                    AlphaMode.BLEND -> if (extPlan.anisotropyId == null) {
                        materials.isPrimLitExtProbeBlendReady ||
                            materials.isPrimLitExtProbeBlend2PassReady ||
                            materials.isPrimLitExtBlendReady ||
                            materials.isPrimLitExtBlend2PassReady
                    } else {
                        materials.isPrimLitExtBlendReady || materials.isPrimLitExtBlend2PassReady
                    }

                    else -> if (extPlan.anisotropyId == null) {
                        materials.isPrimLitExtProbeReady || materials.isPrimLitExtReady
                    } else {
                        materials.isPrimLitExtReady
                    }
                }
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
                    transmissionFactor = pbr?.transmissionFactor ?: 0f,
                    appliedShaderPath = d.appliedShaderPath[i],
                    allowLitRefraction = isLitRefractionAllowed(),
                    thicknessFactor = pbr?.thicknessFactor ?: 0f,
                )
                val bomSkinSssEligible = isSubsurfaceShaderFace(
                    isBom = isBom,
                    bomSlot = resolvedBase.bomSlot,
                    pbr = pbr,
                    hud = hud,
                    fullbright = app?.fullbright == true,
                    allowExtendedPbrPasses = allowExtendedPbrPasses,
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
                if (!hasRefreshFaceShaderTierChange(
                        gateStateChanged = gateStateChanged,
                        mirrorTierChanged = mirrorTierChanged,
                        refractTierChanged = refractTierChanged,
                        bomSkinSssTierChanged = bomSkinSssTierChanged,
                        coreLitMaterialChanged = coreLitMaterialChanged,
                        localProbeBucketChanged = localProbeBucketChanged,
                        extProbeUpgradePending = extProbeUpgradePending,
                        blendTierChanged = earlyGuard.blendTierChanged,
                    ) &&
                    d.applied[i] == effectiveId && d.appliedHidden[i] == ((staticHidden || hudInvisible || isRiggedDisplayGated) && !wantStaticHighlight) &&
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
                    d.appliedClearcoatNormal[i] == extPlan.clearcoatNormalId &&
                    d.appliedSheen[i] == extPlan.sheenId &&
                    d.appliedAnisotropy[i] == extPlan.anisotropyId &&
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
                    continue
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
                    d.desiredBase[i] = null
                    d.appliedHidden[i] = !wantStaticHighlight
                    d.appliedHighlightTransparent[i] = wantStaticHighlight
                    d.appliedIsBom[i] = isBom
                    touchIfUnbound(d.appliedNormal[i], normalId)
                    d.appliedNormal[i] = normalId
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
                    touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                    d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                    touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                    d.appliedSheen[i] = extPlan.sheenId
                    touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                    d.appliedAnisotropy[i] = extPlan.anisotropyId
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
                    continue
                }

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
                var baseColorSpace = initialBaseColorSpace
                var tex = fetchBaseFaceTexture(
                    effectiveId = effectiveId,
                    mediaId = mediaId,
                    colorSpace = initialBaseColorSpace,
                    prioritize = prioritize,
                    prioTier = prioTier,
                    distMeters = distMeters,
                    targetDim = targetDim,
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
                        tex = fetchResolvedBaseFaceTexture(
                            effectiveId = effectiveId,
                            isBaseMedia = isBaseMedia,
                            colorSpace = resolvedBaseColorSpace,
                            prioritize = prioritize,
                            prioTier = prioTier,
                            distMeters = distMeters,
                            targetDim = targetDim,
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
                    return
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
                        clearcoatNormalReady = extPlan.clearcoatNormalId == d.appliedClearcoatNormal[i],
                        sheenReady = extPlan.sheenId == d.appliedSheen[i],
                        anisotropyReady = extPlan.anisotropyId == d.appliedAnisotropy[i],
                        transmissionId = transmissionId,
                        transmissionReady = transmissionId == d.appliedTransmission[i],
                        thicknessId = thicknessId,
                        thicknessReady = thicknessId == d.appliedThickness[i],
                    )
                    continue // still downloading; retry next sync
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
                if (!hasRefreshFaceShaderTierChange(
                        gateStateChanged = gateStateChanged,
                        mirrorTierChanged = mirrorTierChanged,
                        refractTierChanged = refractTierChanged,
                        bomSkinSssTierChanged = bomSkinSssTierChanged,
                        coreLitMaterialChanged = coreLitMaterialChanged,
                        localProbeBucketChanged = localProbeBucketChanged,
                        extProbeUpgradePending = extProbeUpgradePending,
                        blendTierChanged = blendTierChanged,
                    ) &&
                    d.applied[i] == effectiveId && d.appliedHidden[i] == ((texHidden || isRiggedDisplayGated) && !wantHighlightForFace) &&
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
                    d.appliedClearcoatNormal[i] == extPlan.clearcoatNormalId &&
                    d.appliedSheen[i] == extPlan.sheenId &&
                    d.appliedAnisotropy[i] == extPlan.anisotropyId &&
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
                        clearcoatReady = fetchedExtPbr.clearcoatTex != null,
                        clearcoatNormalReady = fetchedExtPbr.clearcoatNormalTex != null,
                        sheenReady = fetchedExtPbr.sheenTex != null,
                        anisotropyReady = fetchedExtPbr.anisotropyTex != null,
                        transmissionId = transmissionId,
                        transmissionReady = transmissionTex != null || fetchedRefractSel.usingPackedRg,
                        thicknessId = thicknessId,
                        thicknessReady = thicknessTex != null || fetchedRefractSel.usingPackedRg,
                    )
                    continue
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
                    d.desiredBase[i] = null
                    d.appliedHidden[i] = !wantTexHighlight
                    d.appliedHighlightTransparent[i] = wantTexHighlight
                    d.appliedIsBom[i] = isBom
                    touchIfUnbound(d.appliedNormal[i], normalId)
                    d.appliedNormal[i] = normalId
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
                    touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                    d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                    touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                    d.appliedSheen[i] = extPlan.sheenId
                    touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                    d.appliedAnisotropy[i] = extPlan.anisotropyId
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
                    continue
                }
                // Re-resolve resident textures after all 4 PBR slots are fetched so an intra-frame
                // preview-mip promotion or LRU eviction cannot leave a retired/destroyed Texture handle.
                val liveTex = if (effectiveId == null) {
                    null
                } else if (isBaseMedia) {
                    gpuTextures.getResidentMedia(effectiveId, baseColorSpace)
                } else {
                    gpuTextures.peekResident(effectiveId, baseColorSpace)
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
                val liveExtPbr = sceneSyncDelegate.peekResidentExtendedPbrTextures(extPlan)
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
                        clearcoatReady = liveExtPbr.clearcoatTex != null,
                        clearcoatNormalReady = liveExtPbr.clearcoatNormalTex != null,
                        sheenReady = liveExtPbr.sheenTex != null,
                        anisotropyReady = liveExtPbr.anisotropyTex != null,
                        transmissionId = transmissionId,
                        transmissionReady = liveTransmissionTex != null || liveRefractSel.usingPackedRg,
                        thicknessId = thicknessId,
                        thicknessReady = liveThicknessTex != null || liveRefractSel.usingPackedRg,
                    )
                    continue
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
                    d.appliedLuminanceBump[i] = luminanceBumpId
                    d.appliedLuminanceBumpUsage[i] = luminanceBumpUsage
                } else {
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
                if (extPlan.clearcoatId == null || liveExtPbr.clearcoatTex != null) {
                    touchIfUnbound(d.appliedClearcoat[i], extPlan.clearcoatId)
                    d.appliedClearcoat[i] = extPlan.clearcoatId
                }
                if (extPlan.clearcoatNormalId == null || liveExtPbr.clearcoatNormalTex != null) {
                    touchIfUnbound(d.appliedClearcoatNormal[i], extPlan.clearcoatNormalId)
                    d.appliedClearcoatNormal[i] = extPlan.clearcoatNormalId
                }
                if (extPlan.sheenId == null || liveExtPbr.sheenTex != null) {
                    touchIfUnbound(d.appliedSheen[i], extPlan.sheenId)
                    d.appliedSheen[i] = extPlan.sheenId
                }
                if (extPlan.anisotropyId == null || liveExtPbr.anisotropyTex != null) {
                    touchIfUnbound(d.appliedAnisotropy[i], extPlan.anisotropyId)
                    d.appliedAnisotropy[i] = extPlan.anisotropyId
                }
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
                    clearcoatReady = liveExtPbr.clearcoatTex != null,
                    clearcoatNormalReady = liveExtPbr.clearcoatNormalTex != null,
                    sheenReady = liveExtPbr.sheenTex != null,
                    anisotropyReady = liveExtPbr.anisotropyTex != null,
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
            d.pendingExtendedTextures = nextPendingExtended
            d.appliedLocalProbeId = resolvedLocalProbeId
            if (splitDirty[0]) {
                syncDrawnSplitRenderables(d, o, hud)
            }
        }
    }

    private fun applyRefreshedFaceMaterial(
        d: Drawn,
        faceIndex: Int,
        mi: MaterialInstance,
        nextShaderPath: String,
        hud: Boolean,
        splitDirty: BooleanArray,
    ) {
        with(host) {
            val prevBlend = isBlendShaderPath(d.appliedShaderPath[faceIndex])
            val nextBlend = isBlendShaderPath(nextShaderPath)
            d.faceMaterials[faceIndex] = mi
            applyFaceMaterialInPlace(d, faceIndex, mi)
            if (!hud && prevBlend != nextBlend) {
                splitDirty[0] = true
            }
        }
    }

    private fun fetchBaseFaceTexture(
        effectiveId: UUID?,
        mediaId: UUID?,
        colorSpace: TextureColorSpace,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? = with(host) {
        resolveFilamentFaceTextureSlot(
            textureId = effectiveId,
            mediaId = mediaId,
            getResidentMedia = { id -> gpuTextures.getResidentMedia(id, colorSpace) },
            getTexture = { id ->
                gpuTextures.get(
                    id = id,
                    highPriority = prioritize,
                    targetMaxDimension = targetDim,
                    colorSpace = colorSpace,
                    allowCompactRgb565 = true,
                )
            },
            isPreviewMip = { it.isPreviewMip },
            enqueuePriority = { id ->
                gpuTextures.enqueuePriority(
                    id = id,
                    priorityTier = prioTier,
                    distanceSq = distMeters * distMeters,
                    targetMaxDimension = targetDim,
                    highPriority = prioritize,
                    colorSpace = colorSpace,
                    allowCompactRgb565 = true,
                )
            },
        )
    }

    fun fetchResolvedBaseFaceTexture(
        effectiveId: UUID,
        isBaseMedia: Boolean,
        colorSpace: TextureColorSpace,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? {
        with(host) {
            if (isBaseMedia) {
                return gpuTextures.getResidentMedia(effectiveId, colorSpace = colorSpace)
            }
            val res = gpuTextures.get(
                id = effectiveId,
                highPriority = prioritize,
                targetMaxDimension = targetDim,
                colorSpace = colorSpace,
                allowCompactRgb565 = true,
            )
            if (res == null || res.isPreviewMip) {
                gpuTextures.enqueuePriority(
                    id = effectiveId,
                    priorityTier = prioTier,
                    distanceSq = distMeters * distMeters,
                    targetMaxDimension = targetDim,
                    highPriority = prioritize,
                    colorSpace = colorSpace,
                    allowCompactRgb565 = true,
                )
            }
            return res
        }
    }

    fun fetchLinearSecondaryTexture(
        id: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
        usage: TextureUsage = defaultTextureUsage(TextureColorSpace.LINEAR),
    ): GpuTexture? {
        with(host) {
            if (id == null) return null
            val res = gpuTextures.get(
                id = id,
                highPriority = prioritize,
                targetMaxDimension = targetDim,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
                usage = usage,
            )
            if (res == null || res.isPreviewMip) {
                gpuTextures.enqueuePriority(
                    id = id,
                    priorityTier = prioTier,
                    distanceSq = distMeters * distMeters,
                    targetMaxDimension = targetDim,
                    highPriority = prioritize,
                    colorSpace = TextureColorSpace.LINEAR,
                    allowCompactRgb565 = false,
                    usage = usage,
                )
            }
            return res
        }
    }

    fun fetchEmissiveSecondaryTexture(
        emissiveId: UUID?,
        mediaId: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? = with(host) {
        resolveFilamentFaceTextureSlot(
            textureId = emissiveId,
            mediaId = mediaId,
            getResidentMedia = { id -> gpuTextures.getResidentMedia(id, TextureColorSpace.SRGB) },
            getTexture = { id ->
                gpuTextures.get(
                    id = id,
                    highPriority = prioritize,
                    targetMaxDimension = targetDim,
                    colorSpace = TextureColorSpace.SRGB,
                    allowCompactRgb565 = true,
                )
            },
            isPreviewMip = { it.isPreviewMip },
            enqueuePriority = { id ->
                gpuTextures.enqueuePriority(
                    id = id,
                    priorityTier = prioTier,
                    distanceSq = distMeters * distMeters,
                    targetMaxDimension = targetDim,
                    highPriority = prioritize,
                    colorSpace = TextureColorSpace.SRGB,
                    allowCompactRgb565 = true,
                )
            },
        )
    }

    fun fetchSpecularSecondaryTexture(
        id: UUID?,
        prioritize: Boolean,
        prioTier: Int,
        distMeters: Float,
        targetDim: Int,
    ): GpuTexture? {
        with(host) {
            if (id == null) return null
            val res = gpuTextures.get(
                id = id,
                highPriority = prioritize,
                targetMaxDimension = targetDim,
                colorSpace = TextureColorSpace.SRGB,
                allowCompactRgb565 = false,
            )
            if (res == null || res.isPreviewMip) {
                gpuTextures.enqueuePriority(
                    id = id,
                    priorityTier = prioTier,
                    distanceSq = distMeters * distMeters,
                    targetMaxDimension = targetDim,
                    highPriority = prioritize,
                    colorSpace = TextureColorSpace.SRGB,
                    allowCompactRgb565 = false,
                )
            }
            return res
        }
    }

    /**
     * Resolve and bind the four Second Life baked texture slots (`HEAD`, `UPPER`, `LOWER`, `EYES`)
     * on the classic system avatar body, honouring BoM classic-slot auto-hiding, `IMG_INVISIBLE`,
     * and classic alpha wearables (`tex.isFullyTransparent`).
     */
    private fun refreshAvatarTextures(d: Drawn, o: SimObject, inst: Int, distMeters: Float = 0f) {
        with(host) {
            val currentCoreLitGeneration = materials.coreLitMaterialGeneration
            val jelly = avatarRenderer.isJellyDolled(o.localId)
            if (jelly) {
                val _ = avatarRevealCoordinator.updateAvatar(
                    avatarLocalId = o.localId,
                    nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs(),
                    worldPosZ = session.scene.worldTransform(o)?.first?.z ?: o.position.z,
                    avatarScaleZ = o.scale.z,
                    hasPendingBodyTextures = false,
                    hasPendingRiggedAttachments = false,
                    isJellyDolled = true,
                    mode = auroraSettings.avatarLoadingSilhouetteMode,
                    batterySaverEnabled = effectiveBatterySaver,
                    governorTier = currentBudget.tier,
                )
                if (staticInstancePool.hasMember(o.localId)) {
                    destroyAvatarSilhouetteResources(o.localId)
                    return
                }
                val jellyCoreLitChanged = litMaterialSupported &&
                    d.appliedCoreLitGeneration.any { it != currentCoreLitGeneration }
                val _ = AvatarSilhouetteLifecycle.transitionToJellyDoll(
                    appliedJellyDoll = d.appliedJellyDoll,
                    hasLoadingSilhouetteMaterial = o.localId in loadingAvatarSilhouetteMaterials,
                    pbrFp = d.pbrFp,
                    forceRebind = jellyCoreLitChanged,
                    bindAllJellyDollFaces = {
                        val rgba = AvatarComplexity.jellyDollColor(o.fullId ?: UUID(0, o.localId))
                        val jellyApp = FaceAppearance(FaceAppearance.NULL_ID, rgba, 1f, 1f, 0f)
                        val mi = if (litMaterialSupported) {
                            materials.faceLit(jellyApp, null, AVATAR_SKIN_PBR)
                        } else {
                            materials.face(jellyApp, null, blend = false, lighting, outputLinear = postProcessingSupported)
                        }
                        for (i in d.faces.indices) {
                            rm.setMaterialInstanceAt(inst, i, mi)
                            d.invalidateTexAnimUv(i)
                            touchIfUnbound(d.applied[i], null)
                            d.applied[i] = null
                            d.desiredBase[i] = null
                            d.desiredNormal[i] = null
                            d.desiredMr[i] = null
                            d.desiredOcclusion[i] = null
                            d.desiredEmissive[i] = null
                            d.desiredSpecular[i] = null
                            d.appliedHidden[i] = false
                            d.appliedPreview[i] = false
                            d.pbrFp[i] = -2
                            d.appliedShaderPath[i] = if (litMaterialSupported) "prim_lit_jelly" else "prim_jelly"
                            d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                            d.appliedInvisibleTex[i] = false
                            d.appliedFaceAlpha[i] = 1f
                            d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                        }
                        d.pendingExtendedTextures = null
                        d.appliedJellyDoll = true
                    },
                    destroySilhouetteResources = {
                        destroyAvatarSilhouetteResources(o.localId)
                    },
                )
                return
            }
            if (d.appliedJellyDoll) {
                d.appliedJellyDoll = false
                for (i in d.faces.indices) d.pbrFp[i] = Int.MIN_VALUE
            }
            val appState = session.scene.avatarAppearance(o.fullId)
            val prioritize = auroraSettings.progressiveAvatarStreaming
            val targetDim = J2kHeader.recommendedTargetDimension(
                distanceMeters = distMeters,
                boundingRadiusMeters = 1.0f,
                maxDimension = textureFetcherRef.maxDimension,
                discardBoost = currentBudget.distantDiscardBoost,
                isAvatarOrAttachment = true,
            )
            val prioTier = if (d.isSelfAvatar) {
                PriorityTextureLoadQueue.TIER_SELF_AVATAR
            } else {
                PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
            }

            val faceCount = d.faces.size
            val resolvedIds = arrayOfNulls<UUID>(faceCount)
            val resolvedTextures = arrayOfNulls<GpuTexture>(faceCount)
            val resolvedHidden = BooleanArray(faceCount)
            val resolvedInvisible = BooleanArray(faceCount)
            var anyPendingBodyTex = false
            var anyMouselookHeadHidden = false

            val selfBomOverride: ((Int) -> UUID?)? = if (d.isSelfAvatar) session.localTextures::resolveBomOverride else null
            for (i in d.faces.indices) {
                val f = d.faces[i]
                val slot = AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrElse(f.faceIndex) { AvatarTextureSlots.UPPER_BAKED }
                val mouselookHeadHidden = renderDebugFilter.shouldHideClassicAvatarSlotInMouselook(
                    isSelfAvatar = d.isSelfAvatar,
                    bakedSlot = slot,
                    isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
                )
                if (mouselookHeadHidden) anyMouselookHeadHidden = true
                val bomHidden = avatarRenderer.isClassicSlotHidden(o.localId, slot) ||
                    (mouselookHeadHidden && d.headEntity == 0)
                val rawId = AvatarAppearanceResolver.bakedTextureFor(slot, appState, o.textures, selfBomOverride)
                val resolved = AvatarAppearanceResolver.resolveTexture(rawId, appState, o.textures, selfBomOverride)
                val effectiveId = resolveRlvaClassicAvatarTextureId(
                    resolvedTextureId = resolved.textureId,
                    isJelly = false,
                    isHiddenByBomOrMouselook = bomHidden,
                    isInvisible = resolved.isInvisible,
                    override = rlvaCameraTextureOverride,
                )
                val tex = effectiveId?.let { id ->
                    val res = gpuTextures.get(
                        id = id,
                        highPriority = prioritize,
                        targetMaxDimension = targetDim,
                        colorSpace = TextureColorSpace.SRGB,
                        allowCompactRgb565 = true,
                    )
                    if (res == null || res.isPreviewMip) {
                        gpuTextures.enqueuePriority(
                            id = id,
                            priorityTier = prioTier,
                            distanceSq = distMeters * distMeters,
                            targetMaxDimension = targetDim,
                            highPriority = prioritize,
                            colorSpace = TextureColorSpace.SRGB,
                            allowCompactRgb565 = true,
                        )
                    }
                    res
                }
                val hidden = bomHidden || resolved.isInvisible || (tex?.isFullyTransparent == true)
                resolvedIds[i] = effectiveId
                resolvedTextures[i] = tex
                resolvedHidden[i] = hidden
                resolvedInvisible[i] = resolved.isInvisible
                if (!hidden && effectiveId != null && tex == null) {
                    anyPendingBodyTex = true
                    d.desiredBase[i] = effectiveId
                }
            }
            if (d.headEntity != 0) {
                syncDrawnMouselookLayers(d, o, d.mouselookSelfHidden, anyMouselookHeadHidden)
            }

            val worldPosZ = session.scene.worldTransform(o)?.first?.z ?: o.position.z
            val revealSnap = avatarRevealCoordinator.updateAvatar(
                avatarLocalId = o.localId,
                nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs(),
                worldPosZ = worldPosZ,
                avatarScaleZ = o.scale.z,
                hasPendingBodyTextures = anyPendingBodyTex,
                hasPendingRiggedAttachments = o.localId in pendingRiggedAttachmentOwners,
                isJellyDolled = false,
                mode = auroraSettings.avatarLoadingSilhouetteMode,
                batterySaverEnabled = effectiveBatterySaver,
                governorTier = currentBudget.tier,
            )

            if (revealSnap.phase == AvatarLoadPhase.LOADING) {
                destroyAvatarSilhouetteOverlay(o.localId)
                val (silMi, usesCustomSilhouette) = obtainLoadingAvatarSilhouetteMaterial(o.localId, revealSnap)
                val shaderPathLabel = if (usesCustomSilhouette) {
                    if (revealSnap.useLightweightFallback) "avatar_silhouette_lightweight" else "avatar_silhouette"
                } else {
                    "prim_blend_silhouette_fallback"
                }
                for (i in d.faces.indices) {
                    val hidden = resolvedHidden[i]
                    if (hidden) {
                        if (!d.appliedHidden[i] || d.pbrFp[i] != -3) {
                            val hiddenMi = hiddenFaceMaterial(AVATAR_SKIN_PBR)
                            applyFaceMaterialInPlace(d, i, hiddenMi)
                            d.faceMaterials[i] = hiddenMi
                            d.appliedHidden[i] = true
                            d.pbrFp[i] = -3
                            d.appliedShaderPath[i] = "hidden"
                            d.appliedFaceAlpha[i] = 0f
                        }
                        continue
                    }
                    if (d.pbrFp[i] != -3 || d.appliedHidden[i] || d.appliedShaderPath[i] != shaderPathLabel) {
                        applyFaceMaterialInPlace(d, i, silMi)
                        d.faceMaterials[i] = silMi
                        touchIfUnbound(d.applied[i], null)
                        d.applied[i] = null
                        d.appliedHidden[i] = false
                        d.appliedPreview[i] = false
                        d.pbrFp[i] = -3
                        d.appliedShaderPath[i] = shaderPathLabel
                        d.appliedPbrAlpha[i] = AlphaMode.BLEND.name
                        d.appliedInvisibleTex[i] = false
                        d.appliedFaceAlpha[i] = 0.85f
                    }
                }
                forceSync = true
                return
            }

            // Leaving LOADING: rebind every silhouette-bound face before destroying the loading
            // silhouette MaterialInstance so no live renderable primitive references a freed material.
            AvatarSilhouetteLifecycle.rebindFacesBeforeDestroyingLoadingSilhouette(
                faceCount = d.faces.size,
                pbrFp = d.pbrFp,
                hasLoadingSilhouetteMaterial = o.localId in loadingAvatarSilhouetteMaterials,
                rebindFace = { i ->
                    val f = d.faces[i]
                    val effectiveId = resolvedIds[i]
                    val tex = resolvedTextures[i]
                    val hidden = resolvedHidden[i]

                    if (!hidden && effectiveId != null && tex == null) {
                        d.desiredBase[i] = effectiveId
                        val fallbackCoreLitChanged = litMaterialSupported &&
                            d.appliedCoreLitGeneration[i] != currentCoreLitGeneration
                        val wantFallbackSss = litMaterialSupported &&
                            isClassicAvatarSkinFace(f.faceIndex) &&
                            isAvatarSkinSubsurfaceAllowed(masked = false)
                        val expectedFallbackLabel = when {
                            wantFallbackSss -> "avatar_skin_sss_fallback"
                            litMaterialSupported -> "prim_lit_fallback"
                            else -> "prim_fallback"
                        }
                        val fallbackSssChanged = d.appliedShaderPath[i] != expectedFallbackLabel
                        if (d.appliedHidden[i] || d.pbrFp[i] == Int.MIN_VALUE || fallbackCoreLitChanged || fallbackSssChanged) {
                            val fallbackApp = avatarFallbackAppearance(f.faceIndex)
                            val fallbackMi = when {
                                wantFallbackSss -> materials.faceAvatarSkinSubsurface(fallbackApp, null, AVATAR_SKIN_PBR)
                                litMaterialSupported -> materials.faceLit(fallbackApp, null, AVATAR_SKIN_PBR)
                                else -> materials.face(fallbackApp, null, blend = false, lighting, outputLinear = postProcessingSupported)
                            }
                            applyFaceMaterialInPlace(d, i, fallbackMi)
                            d.faceMaterials[i] = fallbackMi
                            touchIfUnbound(d.applied[i], null)
                            d.applied[i] = null
                            d.appliedHidden[i] = false
                            d.appliedPreview[i] = false
                            d.pbrFp[i] = 0
                            d.appliedShaderPath[i] = expectedFallbackLabel
                            d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                            d.appliedInvisibleTex[i] = false
                            d.appliedFaceAlpha[i] = 1f
                            d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                        }
                        return@rebindFacesBeforeDestroyingLoadingSilhouette
                    }

                    val appliedId = if (hidden) null else effectiveId
                    val baseIsPreview = !hidden && (tex?.isPreviewMip == true)
                    val avatarCoreLitChanged = !hidden &&
                        litMaterialSupported &&
                        d.appliedCoreLitGeneration[i] != currentCoreLitGeneration
                    val isMaskedAvatarTex = tex != null && tex.hasAlpha
                    val wantAvatarSss = !hidden &&
                        litMaterialSupported &&
                        isClassicAvatarSkinFace(f.faceIndex) &&
                        isAvatarSkinSubsurfaceAllowed(masked = isMaskedAvatarTex)
                    val expectedAvatarSssLabel = if (isMaskedAvatarTex) {
                        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS_MASK
                    } else {
                        RenderTierPolicy.MATERIAL_AVATAR_SKIN_SSS
                    }
                    val avatarSssChanged = !hidden &&
                        litMaterialSupported &&
                        (d.appliedShaderPath[i] == expectedAvatarSssLabel) != wantAvatarSss
                    if (!avatarCoreLitChanged &&
                        !avatarSssChanged &&
                        d.applied[i] == appliedId && d.appliedHidden[i] == hidden &&
                        d.appliedPreview[i] == baseIsPreview && d.pbrFp[i] == 1
                    ) {
                        d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                        d.desiredBase[i] = null
                        return@rebindFacesBeforeDestroyingLoadingSilhouette
                    }

                    val (mi, shaderLabel) = if (hidden) {
                        hiddenFaceMaterial(AVATAR_SKIN_PBR) to "hidden"
                    } else {
                        instanceForWithLabel(o, f, tex, pbr = AVATAR_SKIN_PBR, hud = false)
                    }
                    applyFaceMaterialInPlace(d, i, mi)
                    d.faceMaterials[i] = mi
                    touchIfUnbound(d.applied[i], appliedId)
                    d.applied[i] = appliedId
                    d.desiredBase[i] = null
                    d.appliedHidden[i] = hidden
                    d.appliedPreview[i] = baseIsPreview
                    d.pbrFp[i] = 1
                    d.appliedShaderPath[i] = shaderLabel
                    d.appliedPbrAlpha[i] = AVATAR_SKIN_PBR.alphaMode.name
                    d.appliedInvisibleTex[i] = resolvedInvisible[i]
                    d.appliedFaceAlpha[i] = if (hidden) 0f else 1f
                    d.appliedCoreLitGeneration[i] = currentCoreLitGeneration
                },
                destroyLoadingSilhouetteMaterial = {
                    destroyLoadingAvatarSilhouetteMaterial(o.localId)
                },
            )

            if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
                syncAvatarSilhouetteOverlay(o.localId, d, revealSnap)
                forceSync = true
            } else {
                destroyAvatarSilhouetteOverlay(o.localId)
            }
        }
    }

    fun syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId: Long, d: Drawn) {
        with(host) {
            val overlay = avatarSilhouetteOverlays[avatarLocalId] ?: return
            if (overlay.morphTargetBuffer !== d.morphTargetBuffer) {
                destroyAvatarSilhouetteOverlay(avatarLocalId)
                forceSync = true
                return
            }
            overlay.appliedVertexMorphRevision = AvatarSilhouetteLifecycle.syncOverlayMorphWeights(
                hasMorphBuffer = overlay.morphTargetBuffer != null,
                overlayMorphRevision = overlay.appliedVertexMorphRevision,
                drawnMorphRevision = d.appliedVertexMorphRevision,
                uploadWeights = {
                    avatarRenderer.applyMorphWeightsToEntity(overlay.entity, d.appliedVertexMorphs, rm)
                },
            )
            overlay.appliedPoseRevision = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
                isGpuSkinned = overlay.isGpuSkinned,
                boneCount = overlay.boneCount,
                overlayPoseRevision = overlay.appliedPoseRevision,
                drawnPoseRevision = d.appliedPoseRevision,
                copyTransform = {
                    val dstTi = tm.getInstance(overlay.entity)
                    if (dstTi != 0) {
                        tm.setTransform(dstTi, d.tx)
                    }
                },
                uploadBones = {
                    val fallbackScaleZ = session.scene.get(avatarLocalId)?.scale?.z ?: AvatarRig.REST_HEIGHT
                    avatarRenderer.uploadBonesToEntity(
                        entity = overlay.entity,
                        drawn = d,
                        isSystemAvatar = true,
                        objectLocalId = avatarLocalId,
                        fallbackScaleZ = fallbackScaleZ,
                        rm = rm,
                    )
                },
            )
        }
    }

    fun destroyAvatarSilhouetteOverlay(avatarLocalId: Long) {
        with(host) {
            val overlay = avatarSilhouetteOverlays.remove(avatarLocalId) ?: return
            scene.remove(overlay.entity)
            engine.destroyEntity(overlay.entity)
            EntityManager.get().destroy(overlay.entity)
            if (overlay.ownsMaterialInstance && safeMaterialNativeObject(overlay.materialInstance) != 0L) {
                engine.destroyMaterialInstance(overlay.materialInstance)
            }
        }
    }

    fun destroyLoadingAvatarSilhouetteMaterial(avatarLocalId: Long) {
        with(host) {
            val entry = loadingAvatarSilhouetteMaterials.remove(avatarLocalId) ?: return
            if (entry.second && safeMaterialNativeObject(entry.first) != 0L) {
                engine.destroyMaterialInstance(entry.first)
            }
        }
    }

    internal fun destroyAvatarSilhouetteResources(avatarLocalId: Long) {
        with(host) {
            destroyAvatarSilhouetteOverlay(avatarLocalId)
            destroyLoadingAvatarSilhouetteMaterial(avatarLocalId)
        }
    }

    private fun touchIfUnbound(previous: UUID?, next: UUID?) {
        with(host) {
            if (previous != null && previous != next) {
                gpuTextures.touch(previous)
            }
        }
    }

    fun touchDrawnTextures(d: Drawn) {
        with(host) {
            for (id in d.applied) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedNormal) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedMr) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedOcclusion) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedEmissive) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedSpecular) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedSpecularColor) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedClearcoat) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedClearcoatNormal) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedSheen) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedAnisotropy) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedTransmission) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedThickness) if (id != null) gpuTextures.touch(id)
        }
    }

    fun destroyDrawn(d: Drawn) {
        with(host) {
            touchDrawnTextures(d)
            WorldRenderOptimization.SplitRenderableLifecycle.destroyEntitiesAndSkinningBuffer(
                primaryEntity = d.entity,
                blendEntity = d.blendEntity,
                headEntity = d.headEntity,
                destroyEntity = { ent ->
                    if (d.owner === scene) sceneAddBatch.removeIfPresent(ent)
                    d.owner.remove(ent)
                    if (rm.hasComponent(ent)) rm.destroy(ent)
                    engine.destroyEntity(ent)
                    EntityManager.get().destroy(ent)
                },
                destroySkinningBuffer = {
                    host.destroyDrawnSkinningBuffer(d)
                },
            )
            finishDestroyDrawn(d)
        }
    }

    fun finishDestroyDrawn(d: Drawn) = host.finishDestroyDrawnBody(d, ::destroyAvatarSilhouetteResources)
}
