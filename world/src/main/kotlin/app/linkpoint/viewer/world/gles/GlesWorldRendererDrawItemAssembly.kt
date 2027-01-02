package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.ResolvedFaceAlpha
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.isNonPbrBomSkinFace
import app.linkpoint.viewer.world.resolveFaceMediaAutoScaleTransform
import app.linkpoint.viewer.world.shared.AvatarQualityResolution
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.ProgressiveSheenDiffuseTransmissionSelection
import app.linkpoint.viewer.world.shared.ProgressiveSpecularSelection
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

internal fun GlesWorldRenderer.assembleFaceDrawItem(
    tex: GlesTextureCache,
    localId: Long,
    d: GlesDrawnObject,
    o: SimObject,
    faceSlotIndex: Int,
    buf: GlesMeshBuffer,
    app: FaceAppearance?,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
    resolvedBase: ResolvedAvatarTexture,
    effectiveMediaId: UUID?,
    resolvedAlpha: ResolvedFaceAlpha,
    effectivePbrAlphaMode: AlphaMode?,
    alpha: Float,
    isTransparent: Boolean,
    alphaCutoff: Float,
    fullbright: Boolean,
    rot: Float,
    glowVal: Float,
    faceTexGen: Int,
    faceShininess: Int,
    faceBumpiness: Int,
    fallbackBumpEntry: GlesLegacyBumpCache.Entry?,
    fogEye: Vec3,
    dynamicSortCenter: FloatArray?,
    radMeters: Float,
    isJelly: Boolean,
    isAvatarAttachment: Boolean,
    avatarQuality: AvatarQualityResolution,
    pbrAllowed: Boolean,
    allowClearcoatSheen: Boolean,
    highlightTransparent: Boolean,
    isRootRegion: Boolean,
    regionHandle: Long,
    state: GlesFaceTextureScratch,
    outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
) {
    val glesTex = state.glesTex
    val effectiveTexId = state.effectiveTexId
    val isInvisibleTex = state.isInvisibleTex
    val isBom = resolvedBase.isBom
    val normalTex = state.normalTex
    val mrTex = state.mrTex
    val emissiveTex = state.emissiveTex
    val occlusionTex = state.occlusionTex
    val specularTex = state.specularTex
    val specularColorTex = state.specularColorTex
    val transmissionTex = state.transmissionTex
    val thicknessTex = state.thicknessTex
    val clearcoatTex = state.clearcoatTex
    val clearcoatRoughnessTex = state.clearcoatRoughnessTex
    val clearcoatNormalTex = state.clearcoatNormalTex
    val sheenColorTex = state.sheenColorTex
    val sheenRoughnessTex = state.sheenRoughnessTex
    val anisotropyTex = state.anisotropyTex
    val diffuseTransmissionTex = state.diffuseTransmissionTex
    val diffuseTransmissionColorTex = state.diffuseTransmissionColorTex
    val normalId = state.normalId
    val mrId = state.mrId
    val emissiveId = state.emissiveId
    val occlusionId = state.occlusionId
    val specularId = state.specularId
    val specularColorId = state.specularColorId
    val transmissionId = state.transmissionId
    val thicknessId = state.thicknessId
    val clearcoatId = state.clearcoatId
    val clearcoatRoughnessId = state.clearcoatRoughnessId
    val clearcoatNormalId = state.clearcoatNormalId
    val sheenColorId = state.sheenColorId
    val sheenRoughnessId = state.sheenRoughnessId
    val anisotropyId = state.anisotropyId
    val diffuseTransmissionId = state.diffuseTransmissionId
    val diffuseTransmissionColorId = state.diffuseTransmissionColorId
    val specularMode = state.specularMode

    val liveSplitSpecEntry = resolveLiveSplitSpecularEntry(state, splitSpecularGpuCache)
    val effectiveSpecSel = resolveProgressiveSpecular(
        mode = specularMode,
        specularTexture = specularTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        specularTransform = pbr?.specularTextureTransform ?: TextureTransform(),
        specularColorTexture = specularColorTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        specularColorTransform = pbr?.specularColorTextureTransform ?: TextureTransform(),
        packedTexture = liveSplitSpecEntry?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        packedTransform = liveSplitSpecEntry?.outputTransform,
    )
    val liveSplitTransThickEntry =
        resolveLiveSplitTransmissionThicknessEntry(state, splitTransmissionThicknessGpuCache)
    val effectiveTransSel = resolveProgressiveTransmissionThickness(
        transmissionTextureId = transmissionId,
        transmissionTransform = pbr?.transmissionTextureTransform ?: TextureTransform(),
        thicknessTextureId = thicknessId,
        thicknessTransform = pbr?.thicknessTextureTransform ?: TextureTransform(),
        transmissionTexture = transmissionTex?.let { GlesTransmissionThicknessBinding(it.glId, it.isTopDown) },
        thicknessTexture = thicknessTex?.let { GlesTransmissionThicknessBinding(it.glId, it.isTopDown) },
        packedTexture = liveSplitTransThickEntry?.let { GlesTransmissionThicknessBinding(it.glId, it.isTopDown) },
        packedTransform = liveSplitTransThickEntry?.outputTransform,
    )
    val liveSplitClearcoatEntry = resolveLiveSplitClearcoatEntry(state, splitClearcoatGpuCache)
    val effectiveClearcoatSel = resolveProgressiveClearcoat(
        clearcoatTextureId = clearcoatId,
        clearcoatTransform = pbr?.transforms?.get(TextureSlot.CLEARCOAT) ?: TextureTransform(),
        clearcoatRoughnessTextureId = clearcoatRoughnessId,
        clearcoatRoughnessTransform = pbr?.transforms?.get(TextureSlot.CLEARCOAT_ROUGHNESS) ?: TextureTransform(),
        clearcoatTexture = clearcoatTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        clearcoatRoughnessTexture = clearcoatRoughnessTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        packedTexture = liveSplitClearcoatEntry?.let { GlesSpecularBinding(it.glId, it.isTopDown, false) },
        packedTransform = liveSplitClearcoatEntry?.outputTransform,
    )
    val liveSplitSheenEntry = resolveLiveSplitSheenEntry(state, splitSheenGpuCache)
    val effectiveSheenSel = resolveProgressiveSheen(
        sheenColorTextureId = sheenColorId,
        sheenColorTransform = pbr?.transforms?.get(TextureSlot.SHEEN_COLOR) ?: TextureTransform(),
        sheenRoughnessTextureId = sheenRoughnessId,
        sheenRoughnessTransform = pbr?.transforms?.get(TextureSlot.SHEEN_ROUGHNESS) ?: TextureTransform(),
        sheenColorTexture = sheenColorTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        sheenRoughnessTexture = sheenRoughnessTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        packedTexture = liveSplitSheenEntry?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) },
        packedTransform = liveSplitSheenEntry?.outputTransform,
    )
    val liveDiffuseTransmissionEntry =
        resolveLiveDiffuseTransmissionEntry(state, diffuseTransmissionGpuCache)
    val effectiveNormalGlId = normalTex?.glId ?: fallbackBumpEntry?.glId ?: 0
    val effectiveHasNormalMap = normalTex != null || fallbackBumpEntry != null
    val effectiveNormalFlipY = normalTex?.isTopDown ?: fallbackBumpEntry?.isTopDown ?: false

    val resolvedFaceMat =
        resolveGlesFaceMaterial(
            pbr = pbr,
            legacyMaterial = legacyMat,
            isJelly = isJelly,
            shininess = faceShininess,
            bumpiness = if (effectiveHasNormalMap) faceBumpiness else LegacySurfaceMaterial.BUMP_NONE,
            pbrMaterialsEnabled = pbrAllowed,
            allowClearcoatSheen = allowClearcoatSheen,
        )
    val drawColor = GlesPbrColorSpace.resolveDrawColor(app, resolvedFaceMat.effectivePbr, isJelly)
    val effectiveAlpha = if (resolvedAlpha.isOpaque) 1f else alpha
    val faceBones = d.faceBoneScratch?.getOrNull(faceSlotIndex) ?: d.boneScratch
    val faceBoneCount = d.faceBoneCounts?.getOrNull(faceSlotIndex) ?: d.boneCount
    val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0

    val highlightFace = highlightTransparent && (isTransparent || alpha < 0.99f)
    if (highlightFace) d.hasTransparentFace = true
    val diffuseAlphaPolicy = resolveDiffuseAlphaPolicy(
        isJelly = isJelly,
        highlightFace = highlightFace,
        isTransparent = isTransparent,
        effectivePbrAlphaMode = effectivePbrAlphaMode,
        legacyMat = legacyMat,
        highlightTransparent = highlightTransparent,
    )
    val shadowRadius =
        if ((d.isAnimesh || d.isRiggedAttachment) && !canDrawRigged) {
            radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
        } else {
            radMeters
        }
    val pendingSpecularTextureId =
        if (effectiveSpecSel.usingPackedRgba) {
            null
        } else {
            specularColorId ?: specularId
        }
    val pendingSpecularChannelMask = resolvePendingSpecularChannelMask(
        pendingSpecularTextureId = pendingSpecularTextureId,
        specularMode = specularMode,
        specularColorId = specularColorId,
        effectiveChannelMask = effectiveSpecSel.channelMask,
    )
    val pendingSpecularKhr = resolvePendingSpecularKhr(
        effectiveSpecSel = effectiveSpecSel,
        pendingSpecularTextureId = pendingSpecularTextureId,
        specularMode = specularMode,
        specularColorId = specularColorId,
        pbr = pbr,
        defaultSpecularKhr = resolvedFaceMat.specularKhr,
    )
    val pendingTransmissionThicknessTextureId =
        if (effectiveTransSel.usingPackedRg) {
            null
        } else {
            transmissionId ?: thicknessId
        }
    val pendingTransmissionThicknessChannelMask = resolvePendingTransmissionThicknessChannelMask(
        pendingTextureId = pendingTransmissionThicknessTextureId,
        transmissionId = transmissionId,
        thicknessId = thicknessId,
        effectiveChannelMask = effectiveTransSel.channelMask,
    )
    val pendingClearcoatTextureId =
        if (effectiveClearcoatSel.usingPackedRg) {
            null
        } else {
            clearcoatId ?: clearcoatRoughnessId
        }
    val pendingClearcoatChannelMask = resolvePendingClearcoatChannelMask(
        pendingTextureId = pendingClearcoatTextureId,
        clearcoatId = clearcoatId,
        clearcoatRoughnessId = clearcoatRoughnessId,
        effectiveChannelMask = effectiveClearcoatSel.channelMask,
    )
    val pendingClearcoatKhr =
        when {
            effectiveClearcoatSel.texture != null -> effectiveClearcoatSel.transform
            pendingClearcoatTextureId == clearcoatId && clearcoatId != null -> resolvedFaceMat.clearcoatKhr
            pendingClearcoatTextureId == clearcoatRoughnessId && clearcoatRoughnessId != null -> resolvedFaceMat.clearcoatRoughnessKhr
            else -> resolvedFaceMat.clearcoatKhr
        }
    val pbrDiffuseTransmissionSubsurface =
        !isJelly &&
            !isTransparent &&
            resolvedFaceMat.diffuseTransmissionSubsurface &&
            isGlesPbrDiffuseTransmissionSubsurfaceFace(
                pbr = pbr,
                hud = false,
                fullbright = fullbright,
                allowExtendedPbrPasses = !isAvatarAttachment || avatarQuality.avatarPbrExtendedPassesAllowed,
            )
    val hasAuthoredSheenTex = sheenColorId != null || sheenRoughnessId != null
    val authoredSheenMask = resolveAuthoredSheenMask(
        sheenColorId = sheenColorId,
        sheenRoughnessId = sheenRoughnessId,
    )
    val effectiveSheenOrDtSel = resolveProgressiveSheenOrDiffuseTransmission(
        sheenId = if (hasAuthoredSheenTex) (sheenColorId ?: sheenRoughnessId) else null,
        sheenTransform = effectiveSheenSel.transform,
        sheenChannelMask = if (effectiveSheenSel.channelMask > 0.5f) effectiveSheenSel.channelMask else authoredSheenMask,
        sheenUsesSrgb = effectiveSheenSel.usesSrgb,
        sheenTexture = effectiveSheenSel.texture,
        diffuseTransmissionId = if (pbrDiffuseTransmissionSubsurface) diffuseTransmissionId else null,
        diffuseTransmissionTransform = pbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION) ?: TextureTransform(),
        diffuseTransmissionTexture = if (pbrDiffuseTransmissionSubsurface) {
            diffuseTransmissionTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) }
        } else {
            null
        },
        diffuseTransmissionColorId = if (pbrDiffuseTransmissionSubsurface) diffuseTransmissionColorId else null,
        diffuseTransmissionColorTransform = pbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION_COLOR) ?: TextureTransform(),
        diffuseTransmissionColorTexture = if (pbrDiffuseTransmissionSubsurface) {
            diffuseTransmissionColorTex?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) }
        } else {
            null
        },
        packedTexture = if (pbrDiffuseTransmissionSubsurface) {
            liveDiffuseTransmissionEntry?.let { GlesSpecularBinding(it.glId, it.isTopDown, it.isSrgb) }
        } else {
            null
        },
        packedTransform = liveDiffuseTransmissionEntry?.outputTransform,
    )
    val pendingSheenTextureId =
        when {
            hasAuthoredSheenTex -> if (effectiveSheenSel.usingPackedRgba) null else (sheenColorId ?: sheenRoughnessId)

            pbrDiffuseTransmissionSubsurface && (diffuseTransmissionId != null || diffuseTransmissionColorId != null) ->
                if (effectiveSheenOrDtSel.usingPackedTexture) null else (diffuseTransmissionColorId ?: diffuseTransmissionId)

            else -> null
        }
    val pendingSheenChannelMask =
        if (hasAuthoredSheenTex) {
            if (pendingSheenTextureId == null) effectiveSheenSel.channelMask else authoredSheenMask
        } else {
            SheenChannelMask.NONE
        }
    val pendingDiffuseTransmissionChannelMask = resolvePendingDiffuseTransmissionChannelMask(
        hasAuthoredSheenTex = hasAuthoredSheenTex,
        pbrDiffuseTransmissionSubsurface = pbrDiffuseTransmissionSubsurface,
        pendingSheenTextureId = pendingSheenTextureId,
        diffuseTransmissionId = diffuseTransmissionId,
        diffuseTransmissionColorId = diffuseTransmissionColorId,
        effectiveChannelMask = effectiveSheenOrDtSel.diffuseTransmissionChannelMask,
    )
    val pendingSheenKhr = resolvePendingSheenKhr(
        hasAuthoredSheenTex = hasAuthoredSheenTex,
        pbrDiffuseTransmissionSubsurface = pbrDiffuseTransmissionSubsurface,
        effectiveSheenOrDtSel = effectiveSheenOrDtSel,
        pendingSheenTextureId = pendingSheenTextureId,
        sheenColorId = sheenColorId,
        sheenRoughnessId = sheenRoughnessId,
        diffuseTransmissionId = diffuseTransmissionId,
        diffuseTransmissionColorId = diffuseTransmissionColorId,
        resolvedFaceMat = resolvedFaceMat,
    )
    val localSortCenterX = if (dynamicSortCenter == null) buf.boundsCenter.x else 0f
    val localSortCenterY = if (dynamicSortCenter == null) buf.boundsCenter.y else 0f
    val localSortCenterZ = if (dynamicSortCenter == null) buf.boundsCenter.z else 0f
    val itemDistSq =
        computeGlesDrawItemDistSq(
            modelMatrix = d.tx,
            camX = fogEye.x,
            camY = fogEye.y,
            camZ = fogEye.z,
            localSortCenterX = localSortCenterX,
            localSortCenterY = localSortCenterY,
            localSortCenterZ = localSortCenterZ,
            dynamicLocalSortCenter = dynamicSortCenter,
        )
    val drawItem =
        if (highlightFace) {
            buildHighlightFaceDrawItem(
                localId = localId,
                buf = buf,
                d = d,
                whiteTextureId = tex.whiteTextureId,
                canDrawRigged = canDrawRigged,
                faceBones = faceBones,
                faceBoneCount = faceBoneCount,
                itemDistSq = itemDistSq,
                shadowRadius = shadowRadius,
                localSortCenterX = localSortCenterX,
                localSortCenterY = localSortCenterY,
                localSortCenterZ = localSortCenterZ,
                dynamicSortCenter = dynamicSortCenter,
                isRootRegion = isRootRegion,
                regionHandle = regionHandle,
            )
        } else {
            GlesDrawItem(
                localId = localId,
                mesh = buf,
                modelMatrix = d.tx,
                textureGlId = glesTex?.glId ?: tex.whiteTextureId,
                colorR = drawColor[0],
                colorG = drawColor[1],
                colorB = drawColor[2],
                colorA = effectiveAlpha,
                repeatU = app?.repeatU ?: 1f,
                repeatV = app?.repeatV ?: 1f,
                offsetU = app?.offsetU ?: 0f,
                offsetV = app?.offsetV ?: 0f,
                cosRot = cos(rot),
                sinRot = sin(rot),
                texGen = faceTexGen,
                shininess = faceShininess,
                bumpiness = faceBumpiness,
                alphaCutoff = alphaCutoff,
                glow = glowVal,
                fullbright = fullbright,
                isTransparent = isTransparent,
                isRigged = canDrawRigged,
                boneMatrices = if (canDrawRigged) faceBones else null,
                boneCount = if (canDrawRigged) faceBoneCount else 0,
                distSq = itemDistSq,
                skeletonGroupKey = if (canDrawRigged) (d.ownerAvatarLocalId ?: localId) else 0L,
                isPbr = resolvedFaceMat.isPbr,
                metallic = resolvedFaceMat.metallic,
                roughness = resolvedFaceMat.roughness,
                emissiveR = resolvedFaceMat.emissiveR,
                emissiveG = resolvedFaceMat.emissiveG,
                emissiveB = resolvedFaceMat.emissiveB,
                normalScale = resolvedFaceMat.normalScale,
                occlusionStrength = resolvedFaceMat.occlusionStrength,
                ior = resolvedFaceMat.ior,
                specularFactor = resolvedFaceMat.specularFactor,
                specularColorR = resolvedFaceMat.specularColorR,
                specularColorG = resolvedFaceMat.specularColorG,
                specularColorB = resolvedFaceMat.specularColorB,
                clearcoatFactor = resolvedFaceMat.clearcoatFactor,
                clearcoatRoughnessFactor = resolvedFaceMat.clearcoatRoughnessFactor,
                clearcoatNormalScale = resolvedFaceMat.clearcoatNormalScale,
                sheenColorR = resolvedFaceMat.sheenColorR,
                sheenColorG = resolvedFaceMat.sheenColorG,
                sheenColorB = resolvedFaceMat.sheenColorB,
                sheenRoughnessFactor = resolvedFaceMat.sheenRoughnessFactor,
                anisotropyStrength = resolvedFaceMat.anisotropyStrength,
                anisotropyRotation = resolvedFaceMat.anisotropyRotation,
                iridescenceFactor = resolvedFaceMat.iridescenceFactor,
                iridescenceIor = resolvedFaceMat.iridescenceIor,
                iridescenceThickness = resolvedFaceMat.iridescenceThickness,
                transmissionFactor = resolvedFaceMat.transmissionFactor,
                thicknessFactor = resolvedFaceMat.thicknessFactor,
                absorptionR = resolvedFaceMat.absorptionR,
                absorptionG = resolvedFaceMat.absorptionG,
                absorptionB = resolvedFaceMat.absorptionB,
                avatarSkinSubsurface =
                !isJelly &&
                    !isTransparent &&
                    isNonPbrBomSkinFace(
                        isBom = isBom,
                        bomSlot = resolvedBase.bomSlot,
                        pbr = pbr,
                        hud = false,
                        fullbright = fullbright,
                    ),
                pbrDiffuseTransmissionSubsurface = pbrDiffuseTransmissionSubsurface,
                subsurfaceThickness = if (pbrDiffuseTransmissionSubsurface) resolvedFaceMat.subsurfaceThickness else 0f,
                subsurfacePower = if (pbrDiffuseTransmissionSubsurface) resolvedFaceMat.subsurfacePower else 0f,
                subsurfaceColorR = if (pbrDiffuseTransmissionSubsurface) resolvedFaceMat.subsurfaceColorR else 0f,
                subsurfaceColorG = if (pbrDiffuseTransmissionSubsurface) resolvedFaceMat.subsurfaceColorG else 0f,
                subsurfaceColorB = if (pbrDiffuseTransmissionSubsurface) resolvedFaceMat.subsurfaceColorB else 0f,
                doubleSided = resolvedFaceMat.doubleSided,
                normalTexGlId = effectiveNormalGlId,
                mrTexGlId = mrTex?.glId ?: 0,
                emissiveTexGlId = emissiveTex?.glId ?: 0,
                occlusionTexGlId = occlusionTex?.glId ?: 0,
                specularTexGlId = effectiveSpecSel.texture?.glId ?: 0,
                transmissionThicknessTexGlId = effectiveTransSel.texture?.glId ?: 0,
                clearcoatTexGlId = effectiveClearcoatSel.texture?.glId ?: 0,
                clearcoatNormalTexGlId = clearcoatNormalTex?.glId ?: 0,
                sheenTexGlId = effectiveSheenOrDtSel.texture?.glId ?: 0,
                anisotropyTexGlId = anisotropyTex?.glId ?: 0,
                hasNormalMap = effectiveHasNormalMap,
                hasMrMap = mrTex != null,
                hasEmissiveMap = emissiveTex != null,
                hasOcclusionMap = occlusionTex != null,
                hasSpecularMap = effectiveSpecSel.texture != null,
                hasTransmissionThicknessMap = effectiveTransSel.texture != null,
                hasClearcoatMap = effectiveClearcoatSel.texture != null,
                hasClearcoatNormalMap = clearcoatNormalTex != null,
                hasSheenMap = effectiveSheenOrDtSel.texture != null,
                hasAnisotropyMap = anisotropyTex != null,
                textureFlipY = glesTex?.isTopDown == true,
                normalTexFlipY = effectiveNormalFlipY,
                mrTexFlipY = mrTex?.isTopDown == true,
                emissiveTexFlipY = emissiveTex?.isTopDown == true,
                occlusionTexFlipY = occlusionTex?.isTopDown == true,
                specularTexFlipY = effectiveSpecSel.texture?.isTopDown == true,
                transmissionThicknessTexFlipY = effectiveTransSel.texture?.isTopDown == true,
                clearcoatTexFlipY = effectiveClearcoatSel.texture?.isTopDown == true,
                clearcoatNormalTexFlipY = clearcoatNormalTex?.isTopDown == true,
                sheenTexFlipY = effectiveSheenOrDtSel.texture?.isTopDown == true,
                anisotropyTexFlipY = anisotropyTex?.isTopDown == true,
                textureIsSrgb = glesTex?.isSrgb == true,
                emissiveTexIsSrgb = emissiveTex?.isSrgb == true,
                specularTexIsSrgb = effectiveSpecSel.texture?.isSrgb == true,
                sheenTexIsSrgb = effectiveSheenOrDtSel.texture?.isSrgb == true,
                specularChannelMask = effectiveSpecSel.channelMask,
                pendingSpecularChannelMask = pendingSpecularChannelMask,
                transmissionThicknessChannelMask = effectiveTransSel.channelMask,
                pendingTransmissionThicknessChannelMask = pendingTransmissionThicknessChannelMask,
                clearcoatChannelMask = effectiveClearcoatSel.channelMask,
                pendingClearcoatChannelMask = pendingClearcoatChannelMask,
                sheenChannelMask = effectiveSheenOrDtSel.sheenChannelMask,
                pendingSheenChannelMask = pendingSheenChannelMask,
                diffuseTransmissionChannelMask = effectiveSheenOrDtSel.diffuseTransmissionChannelMask,
                pendingDiffuseTransmissionChannelMask = pendingDiffuseTransmissionChannelMask,
                baseKhr = resolveFaceBaseKhr(
                    o = o,
                    buf = buf,
                    effectiveMediaId = effectiveMediaId,
                    effectiveTexId = effectiveTexId,
                    glesTex = glesTex,
                    defaultBaseKhr = resolvedFaceMat.baseKhr,
                ),
                normalKhr = resolvedFaceMat.normalKhr,
                mrKhr = resolvedFaceMat.mrKhr,
                emissiveKhr = resolvedFaceMat.emissiveKhr,
                occlusionKhr = resolvedFaceMat.occlusionKhr,
                specularKhr = pendingSpecularKhr,
                transmissionKhr = if (effectiveTransSel.texture != null) effectiveTransSel.transmissionTransform else resolvedFaceMat.transmissionKhr,
                thicknessKhr = if (effectiveTransSel.texture != null) effectiveTransSel.thicknessTransform else resolvedFaceMat.thicknessKhr,
                clearcoatKhr = pendingClearcoatKhr,
                clearcoatNormalKhr = resolvedFaceMat.clearcoatNormalKhr,
                sheenKhr = pendingSheenKhr,
                anisotropyKhr = resolvedFaceMat.anisotropyKhr,
                legacySpecularMode = resolvedFaceMat.legacySpecularMode,
                legacyNormalUv = resolvedFaceMat.legacyNormalUv,
                emissiveMask = resolvedFaceMat.emissiveMask,
                specColorR = resolvedFaceMat.specColorR,
                specColorG = resolvedFaceMat.specColorG,
                specColorB = resolvedFaceMat.specColorB,
                specExp = resolvedFaceMat.specExp,
                envIntensity = resolvedFaceMat.envIntensity,
                textureAnim = resolveFaceTextureAnim(o.textureAnim, buf.faceIndex),
                textureAnimStartNanos = o.textureAnimStartNanos,
                faceIndex = buf.faceIndex,
                baseRotation = rot,
                worldBoundingRadius = shadowRadius,
                diffuseTextureId = if (!isJelly && !isInvisibleTex) effectiveTexId else null,
                normalTextureId = normalId,
                mrTextureId = mrId,
                emissiveTextureId = emissiveId,
                occlusionTextureId = occlusionId,
                specularTextureId = pendingSpecularTextureId,
                transmissionThicknessTextureId = pendingTransmissionThicknessTextureId,
                clearcoatTextureId = pendingClearcoatTextureId,
                clearcoatNormalTextureId = clearcoatNormalId,
                sheenTextureId = pendingSheenTextureId,
                anisotropyTextureId = anisotropyId,
                diffuseAlphaPolicy = diffuseAlphaPolicy,
                isMirror = isRootRegion && o.reflectionProbe?.isMirror == true,
                localSortCenterX = localSortCenterX,
                localSortCenterY = localSortCenterY,
                localSortCenterZ = localSortCenterZ,
                dynamicLocalSortCenter = dynamicSortCenter,
                castShadows = isRootRegion,
                regionHandle = regionHandle,
            )
        }
    d.appliedShaderPath[faceSlotIndex] =
        if (highlightFace) "gles_highlight_transparent" else GlesDrawListPlanner.resolveShaderPathLabel(drawItem)
    outItems += drawItem
}

private fun resolveDiffuseAlphaPolicy(
    isJelly: Boolean,
    highlightFace: Boolean,
    isTransparent: Boolean,
    effectivePbrAlphaMode: AlphaMode?,
    legacyMat: LegacyMaterial?,
    highlightTransparent: Boolean,
): GlesDiffuseAlphaPolicy = when {
    isJelly || highlightFace || isTransparent -> GlesDiffuseAlphaPolicy.FIXED

    effectivePbrAlphaMode != null -> GlesDiffuseAlphaPolicy.FIXED

    legacyMat?.diffuseAlphaMode != null && legacyMat.diffuseAlphaMode != LegacyAlphaMode.BLEND ->
        GlesDiffuseAlphaPolicy.FIXED

    highlightTransparent -> GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA

    else -> GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA
}

private fun GlesWorldRenderer.resolveFaceBaseKhr(
    o: SimObject,
    buf: GlesMeshBuffer,
    effectiveMediaId: UUID?,
    effectiveTexId: UUID?,
    glesTex: GlesTexture?,
    defaultBaseKhr: TextureTransform?,
): TextureTransform? = if (effectiveMediaId != null && effectiveTexId == effectiveMediaId && glesTex != null) {
    val mediaImpl = o.fullId?.let { session.mediaImplFor(it, buf.faceIndex) }
    resolveFaceMediaAutoScaleTransform(
        obj = o,
        faceIndex = buf.faceIndex,
        mediaImpl = mediaImpl,
        residentTextureWidth = glesTex.width,
        residentTextureHeight = glesTex.height,
        flipV = glesTex.isTopDown,
        baseTransform = defaultBaseKhr,
    )
} else {
    defaultBaseKhr
}

private fun resolvePendingSpecularChannelMask(
    pendingSpecularTextureId: UUID?,
    specularMode: SpecularChannelMode,
    specularColorId: UUID?,
    effectiveChannelMask: Float,
): Float = when {
    pendingSpecularTextureId == null -> effectiveChannelMask

    specularMode == SpecularChannelMode.ALPHA_ONLY -> SpecularChannelMode.MASK_ALPHA

    specularMode == SpecularChannelMode.RGB_ONLY -> SpecularChannelMode.MASK_RGB

    specularMode == SpecularChannelMode.PACKED_RGBA -> SpecularChannelMode.MASK_RGBA

    specularMode == SpecularChannelMode.SPLIT ->
        if (pendingSpecularTextureId == specularColorId) {
            SpecularChannelMode.MASK_RGB
        } else {
            SpecularChannelMode.MASK_ALPHA
        }

    else -> SpecularChannelMode.MASK_NONE
}

private fun resolvePendingSpecularKhr(
    effectiveSpecSel: ProgressiveSpecularSelection<GlesSpecularBinding>,
    pendingSpecularTextureId: UUID?,
    specularMode: SpecularChannelMode,
    specularColorId: UUID?,
    pbr: ResolvedPbr?,
    defaultSpecularKhr: TextureTransform?,
): TextureTransform? = when {
    effectiveSpecSel.texture != null -> effectiveSpecSel.transform

    pendingSpecularTextureId == null -> defaultSpecularKhr

    specularMode == SpecularChannelMode.ALPHA_ONLY ->
        pbr?.specularTextureTransform ?: defaultSpecularKhr

    specularMode == SpecularChannelMode.RGB_ONLY ||
        specularMode == SpecularChannelMode.PACKED_RGBA ->
        pbr?.specularColorTextureTransform ?: defaultSpecularKhr

    specularMode == SpecularChannelMode.SPLIT ->
        if (pendingSpecularTextureId == specularColorId) {
            pbr?.specularColorTextureTransform ?: defaultSpecularKhr
        } else {
            pbr?.specularTextureTransform ?: defaultSpecularKhr
        }

    else -> defaultSpecularKhr
}

private fun resolvePendingTransmissionThicknessChannelMask(
    pendingTextureId: UUID?,
    transmissionId: UUID?,
    thicknessId: UUID?,
    effectiveChannelMask: Float,
): Float = when {
    pendingTextureId == null -> effectiveChannelMask

    transmissionId != null && thicknessId != null && transmissionId == thicknessId ->
        TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS

    transmissionId != null -> TransmissionThicknessChannelMask.TRANSMISSION

    thicknessId != null -> TransmissionThicknessChannelMask.THICKNESS

    else -> TransmissionThicknessChannelMask.NONE
}

private fun resolvePendingClearcoatChannelMask(
    pendingTextureId: UUID?,
    clearcoatId: UUID?,
    clearcoatRoughnessId: UUID?,
    effectiveChannelMask: Float,
): Float = when {
    pendingTextureId == null -> effectiveChannelMask

    clearcoatId != null && clearcoatRoughnessId != null && clearcoatId == clearcoatRoughnessId ->
        ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS

    clearcoatId != null -> ClearcoatChannelMask.CLEARCOAT

    clearcoatRoughnessId != null -> ClearcoatChannelMask.ROUGHNESS

    else -> ClearcoatChannelMask.NONE
}

private fun resolveAuthoredSheenMask(
    sheenColorId: UUID?,
    sheenRoughnessId: UUID?,
): Float = when {
    sheenColorId != null && sheenRoughnessId != null && sheenColorId == sheenRoughnessId ->
        SheenChannelMask.COLOR_AND_ROUGHNESS

    sheenColorId != null -> SheenChannelMask.COLOR

    sheenRoughnessId != null -> SheenChannelMask.ROUGHNESS

    else -> SheenChannelMask.NONE
}

private fun resolvePendingDiffuseTransmissionChannelMask(
    hasAuthoredSheenTex: Boolean,
    pbrDiffuseTransmissionSubsurface: Boolean,
    pendingSheenTextureId: UUID?,
    diffuseTransmissionId: UUID?,
    diffuseTransmissionColorId: UUID?,
    effectiveChannelMask: Float,
): Float = when {
    hasAuthoredSheenTex || !pbrDiffuseTransmissionSubsurface -> DiffuseTransmissionChannelMask.NONE

    pendingSheenTextureId == null -> effectiveChannelMask

    diffuseTransmissionId != null && diffuseTransmissionColorId != null &&
        diffuseTransmissionId == diffuseTransmissionColorId ->
        DiffuseTransmissionChannelMask.FACTOR_AND_COLOR

    diffuseTransmissionColorId != null -> DiffuseTransmissionChannelMask.COLOR

    diffuseTransmissionId != null -> DiffuseTransmissionChannelMask.FACTOR

    else -> DiffuseTransmissionChannelMask.NONE
}

private fun resolvePendingSheenKhr(
    hasAuthoredSheenTex: Boolean,
    pbrDiffuseTransmissionSubsurface: Boolean,
    effectiveSheenOrDtSel: ProgressiveSheenDiffuseTransmissionSelection<GlesSpecularBinding>,
    pendingSheenTextureId: UUID?,
    sheenColorId: UUID?,
    sheenRoughnessId: UUID?,
    diffuseTransmissionId: UUID?,
    diffuseTransmissionColorId: UUID?,
    resolvedFaceMat: GlesResolvedFaceMaterial,
): TextureTransform? = when {
    hasAuthoredSheenTex -> when {
        effectiveSheenOrDtSel.texture != null -> effectiveSheenOrDtSel.sheenTransform
        pendingSheenTextureId == sheenColorId && sheenColorId != null -> resolvedFaceMat.sheenColorKhr
        pendingSheenTextureId == sheenRoughnessId && sheenRoughnessId != null -> resolvedFaceMat.sheenRoughnessKhr
        else -> resolvedFaceMat.sheenColorKhr
    }

    pbrDiffuseTransmissionSubsurface && (diffuseTransmissionId != null || diffuseTransmissionColorId != null) -> when {
        effectiveSheenOrDtSel.texture != null -> effectiveSheenOrDtSel.diffuseTransmissionTransform

        pendingSheenTextureId == diffuseTransmissionColorId && diffuseTransmissionColorId != null ->
            resolvedFaceMat.diffuseTransmissionColorKhr

        pendingSheenTextureId == diffuseTransmissionId && diffuseTransmissionId != null ->
            resolvedFaceMat.diffuseTransmissionKhr

        else -> resolvedFaceMat.diffuseTransmissionColorKhr ?: resolvedFaceMat.diffuseTransmissionKhr
    }

    else -> resolvedFaceMat.sheenColorKhr
}

internal fun buildHighlightFaceDrawItem(
    localId: Long,
    buf: GlesMeshBuffer,
    d: GlesDrawnObject,
    whiteTextureId: Int,
    canDrawRigged: Boolean,
    faceBones: FloatArray?,
    faceBoneCount: Int,
    itemDistSq: Float,
    shadowRadius: Float,
    localSortCenterX: Float,
    localSortCenterY: Float,
    localSortCenterZ: Float,
    dynamicSortCenter: FloatArray?,
    isRootRegion: Boolean,
    regionHandle: Long,
): GlesDrawItem<GlesMeshBuffer> = GlesDrawItem(
    localId = localId,
    mesh = buf,
    modelMatrix = d.tx,
    textureGlId = whiteTextureId,
    colorR = 1.0f,
    colorG = 0.12f,
    colorB = 0.12f,
    colorA = 0.45f,
    repeatU = 1f,
    repeatV = 1f,
    offsetU = 0f,
    offsetV = 0f,
    cosRot = 1f,
    sinRot = 0f,
    alphaCutoff = 0f,
    glow = 0.15f,
    fullbright = true,
    isTransparent = true,
    isRigged = canDrawRigged,
    boneMatrices = if (canDrawRigged) faceBones else null,
    boneCount = if (canDrawRigged) faceBoneCount else 0,
    distSq = itemDistSq,
    skeletonGroupKey = if (canDrawRigged) (d.ownerAvatarLocalId ?: localId) else 0L,
    doubleSided = true,
    faceIndex = buf.faceIndex,
    worldBoundingRadius = shadowRadius,
    localSortCenterX = localSortCenterX,
    localSortCenterY = localSortCenterY,
    localSortCenterZ = localSortCenterZ,
    dynamicLocalSortCenter = dynamicSortCenter,
    castShadows = isRootRegion,
    regionHandle = regionHandle,
)

internal fun resolveLiveSplitSpecularEntry(
    state: GlesFaceTextureScratch,
    cache: GlesSplitSpecularCache,
): GlesSplitSpecularCache.Entry? = state.splitSpecKey?.let { cache.peek(it) }

internal fun resolveLiveSplitTransmissionThicknessEntry(
    state: GlesFaceTextureScratch,
    cache: GlesSplitTransmissionThicknessCache,
): GlesSplitTransmissionThicknessCache.Entry? = state.splitTransThickKey?.let { cache.peek(it) }

internal fun resolveLiveSplitClearcoatEntry(
    state: GlesFaceTextureScratch,
    cache: GlesSplitClearcoatCache,
): GlesSplitClearcoatCache.Entry? = state.splitClearcoatKey?.let { cache.peek(it) }

internal fun resolveLiveSplitSheenEntry(
    state: GlesFaceTextureScratch,
    cache: GlesSplitSheenCache,
): GlesSplitSheenCache.Entry? = state.splitSheenKey?.let { cache.peek(it) }

internal fun resolveLiveDiffuseTransmissionEntry(
    state: GlesFaceTextureScratch,
    cache: GlesDiffuseTransmissionCache,
): GlesDiffuseTransmissionCache.Entry? = state.diffuseTransmissionPackKey?.let { cache.peek(it) }
