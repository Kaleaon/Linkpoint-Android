package app.linkpoint.viewer.world

import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.WorldRenderer.Companion.HIGHLIGHT_TRANSPARENT_APPEARANCE
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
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

internal fun WorldRendererMaterialTextureDelegate.fetchAndRepackPrimFaceTextures(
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

internal fun WorldRendererMaterialTextureDelegate.tryPostFetchSkipOrRiggedHidePrimFace(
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

internal fun WorldRendererMaterialTextureDelegate.commitLivePrimFaceMaterial(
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
