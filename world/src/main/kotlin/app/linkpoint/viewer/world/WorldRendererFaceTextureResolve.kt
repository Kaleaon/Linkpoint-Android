package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.WorldRenderer.Companion.HIGHLIGHT_TRANSPARENT_APPEARANCE
import app.linkpoint.viewer.world.WorldRenderer.Companion.INVISIBLE_APPEARANCE
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask

internal fun WorldRendererMaterialTextureDelegate.resolvePrimFaceRefreshIdsAndFingerprint(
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

internal fun WorldRendererMaterialTextureDelegate.tryEarlySkipOrHidePrimFace(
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
