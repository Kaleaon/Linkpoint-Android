package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.PredictivePreloadPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.resolveEffectiveLegacyBumpiness
import app.linkpoint.viewer.world.resolveResidentMediaTextureId
import app.linkpoint.viewer.world.resolveRlvaEffectiveMediaId
import app.linkpoint.viewer.world.resolveRlvaEffectiveTextureId
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.baseTextureUsageForFace
import app.linkpoint.viewer.world.shared.isKnownAlphaMaskedFace
import app.linkpoint.viewer.world.shouldSuppressRlvaSecondaryMaps
import java.util.UUID
import kotlin.math.sqrt

internal fun GlesWorldRenderer.buildDrawItems(tex: GlesTextureCache): Boolean {
    scratchDrawItems.clear()
    pendingTextureIndex.clear()
    hasPendingMaterialsInBuild = false
    val fogEye = lastCameraPose.eye
    val budget = currentBudget
    val tierPolicy = RenderTierPolicy.forTier(deviceTier)
    val discardBoost = budget.distantDiscardBoost
    val maxDim = textureFetcher.maxDimension
    val highlightTransparent = renderDebugFilter.highlightTransparent
    var anyPendingTextures = false
    for ((localId, d) in drawn.entries) {
        val shadowOnly = reflectionCulling.isShadowOnly(localId)
        if (d.hiddenByOcclusion && !shadowOnly) continue
        val o = session.scene.get(localId) ?: continue
        if (buildDrawItemsForObject(
                tex = tex,
                localId = localId,
                d = d,
                o = o,
                fogEye = fogEye,
                budget = budget,
                tierPolicy = tierPolicy,
                discardBoost = discardBoost,
                maxDim = maxDim,
                highlightTransparent = highlightTransparent,
                outItems = scratchDrawItems,
                shadowOnly = shadowOnly,
            )
        ) {
            anyPendingTextures = true
        }
    }
    if (appendNeighborDrawItems(
            tex = tex,
            fogEye = fogEye,
            budget = budget,
            tierPolicy = tierPolicy,
            discardBoost = discardBoost,
            maxDim = maxDim,
            highlightTransparent = highlightTransparent,
            outItems = scratchDrawItems,
        )
    ) {
        anyPendingTextures = true
    }
    return anyPendingTextures
}

internal fun GlesWorldRenderer.buildDrawItemsForObject(
    tex: GlesTextureCache,
    localId: Long,
    d: GlesDrawnObject,
    o: SimObject,
    fogEye: Vec3,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    tierPolicy: RenderTierPolicy,
    discardBoost: Int,
    maxDim: Int,
    highlightTransparent: Boolean,
    outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
    regionHandle: Long = 0L,
    sourceScene: SceneStore = session.scene,
    shadowOnly: Boolean = false,
): Boolean {
    val objectKey = RegionObjectKey(regionHandle, localId)
    val isRootRegion = regionHandle == 0L
    pendingTextureIndex.clearObject(objectKey)
    var anyPendingTextures = false
    d.hasTransparentFace = false
    d.builtAsShadowOnly = shadowOnly
    val dx = d.worldCenterPos.x - fogEye.x
    val dy = d.worldCenterPos.y - fogEye.y
    val dz = d.worldCenterPos.z - fogEye.z
    val distSq = dx * dx + dy * dy + dz * dz
    val distMeters = sqrt(distSq)
    val radMeters = d.worldHalfExtents.length().coerceAtLeast(0.5f)
    val isJelly = d.appliedJellyDoll
    val avatarAppState = if (o.isAvatar) sourceScene.avatarAppearance(o.fullId) else null
    val ownerAv = if (!o.isAvatar) d.ownerAvatarLocalId?.let { sourceScene.get(it) } else null
    val ownerAppState = ownerAv?.fullId?.let { sourceScene.avatarAppearance(it) }
    val isAvatarOrAtt = o.isAvatar || ownerAv != null
    val targetDim = computeGlesTextureTargetDimension(
        d = d,
        distMeters = distMeters,
        maxDimension = maxDim,
        discardBoost = discardBoost,
        isAvatarOrAttachment = isAvatarOrAtt,
    )
    val prioTier =
        when {
            d.isSelfAvatar || d.isSelfAttachment -> PriorityTextureLoadQueue.TIER_SELF_AVATAR
            isAvatarOrAtt -> PriorityTextureLoadQueue.TIER_OTHER_AVATAR_OR_HUD
            distMeters <= 36f -> PriorityTextureLoadQueue.TIER_WORLD_NEAR
            else -> PriorityTextureLoadQueue.TIER_WORLD_DISTANT
        }

    if (o.isAvatar) {
        return appendAvatarDrawItems(
            tex = tex,
            localId = localId,
            d = d,
            o = o,
            fogEye = fogEye,
            isJelly = isJelly,
            avatarAppState = avatarAppState,
            distSq = distSq,
            radMeters = radMeters,
            targetDim = targetDim,
            prioTier = prioTier,
            governorTier = budget.tier,
            outItems = outItems,
            regionHandle = regionHandle,
        )
    }

    val dynamicSortCenter = if (d.hasLocalPosedCenter) d.localPosedCenter else null

    val isRiggedAttachmentGated = isRootRegion &&
        d.isRiggedAttachment &&
        ownerAv != null &&
        renderDebugFilter.isolatedLocalId != localId &&
        avatarRevealCoordinator.isAttachmentDisplayGated(ownerAv.localId)

    val avatarQuality = resolveAvatarQualityPolicy(budget)
    val isAvatarAttachment = ownerAv != null
    val pbrAllowed = if (isAvatarAttachment) avatarQuality.avatarPbrEnabled else effectivePbrMaterialsEnabled()
    val faceTexState = acquireGlesFaceTextureScratch()

    try {
        for (i in d.faces.indices) {
            faceTexState.clear()
            val buf = d.faces[i]

            val app =
                if (o.isFoliage) {
                    FoliageMeshGenerator.defaultFaceAppearance(o, buf.faceIndex)
                } else {
                    o.textures?.face(buf.faceIndex) ?: d.apps.getOrNull(i)
                }
            val rgba = app?.color ?: floatArrayOf(1f, 1f, 1f, 1f)
            val rawAlpha = rgba.getOrElse(3) { 1f }

            val matId = o.materialIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val matOverride = sourceScene.overridesFor(o.localId)?.get(buf.faceIndex)
            val pbr =
                if (pbrAllowed && (matId != null || matOverride != null)) {
                    val fetched =
                        if (matId != null) {
                            materialFetcher?.request(matId)
                            val peeked = materialFetcher?.peek(matId)
                            if (peeked == null && materialFetcher != null &&
                                materialFetcher.failure(matId) == null
                            ) {
                                anyPendingTextures = true
                                hasPendingMaterialsInBuild = true
                            }
                            peeked
                        } else {
                            null
                        }
                    ResolvedPbr.resolve(fetched, matOverride)
                } else {
                    null
                }
            d.appliedPbrAlphaMode[i] = pbr?.alphaMode?.name

            val legacyMatId = app?.materialId?.takeUnless { it == FaceAppearance.NULL_ID }
            val localLegacyMat = sourceScene.localLegacyMaterialsFor(o.localId)?.get(buf.faceIndex)
            val legacyMat =
                if (localLegacyMat != null) {
                    localLegacyMat
                } else if (legacyMatId != null) {
                    legacyMaterialFetcher?.request(legacyMatId)
                    val peeked = legacyMaterialFetcher?.peek(legacyMatId)
                    if (peeked == null && legacyMaterialFetcher != null &&
                        legacyMaterialFetcher.isPending(legacyMatId)
                    ) {
                        anyPendingTextures = true
                        hasPendingMaterialsInBuild = true
                    }
                    peeked
                } else {
                    null
                }

            val alpha =
                if (pbr != null) {
                    (rawAlpha * pbr.baseColor.getOrElse(3) { 1f }).coerceIn(0f, 1f)
                } else {
                    rawAlpha
                }
            d.appliedFaceAlpha[i] = alpha

            val rawTexId = if (app?.hasTexture == true) app.textureId else null
            val rawMediaId = o.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
            val rlvaMediaId = resolveRlvaEffectiveMediaId(rawMediaId, rlvaCameraTextureOverride, isHud = false)
            val mediaId = resolveResidentMediaTextureId(rlvaMediaId) {
                tex.getResidentMedia(it, TextureColorSpace.SRGB)
            }
            val rawEffectiveId = effectiveBaseColorTexture(pbr, rawTexId, mediaId)
            val ownerBomOverride: ((Int) -> UUID?)? = if (isRootRegion && ownerAv != null && ownerAv.fullId == session.selfId) {
                session.localTextures::resolveBomOverride
            } else {
                null
            }
            val resolvedBase =
                AvatarAppearanceResolver.resolveFaceTexture(
                    id = rawEffectiveId,
                    hasOwnerAvatar = ownerAv != null,
                    state = ownerAppState,
                    avatarObjectTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
            val isBom = resolvedBase.isBom
            val isInvisibleTex = resolvedBase.isInvisible
            val effectiveTexId = resolveRlvaEffectiveTextureId(resolvedBase.textureId, rlvaCameraTextureOverride, isHud = false)
            val effectiveMediaId = mediaId
            val rlvaSuppressesSecondary = shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false)
            d.appliedIsBom[i] = isBom
            touchIfUnbound(tex, d.appliedTextureIds[i], effectiveTexId)
            d.appliedTextureIds[i] = effectiveTexId

            val highPrioTex = auroraSettings.progressiveAvatarStreaming && ownerAv != null
            val destroyEpochBeforeFace = textureDestroyEpoch
            faceTexState.isInvisibleTex = isInvisibleTex
            faceTexState.effectiveTexId = effectiveTexId
            val isBaseAlphaMasked = isKnownAlphaMaskedFace(
                pbrAlphaMode = pbr?.alphaMode,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, buf.faceIndex),
            )
            faceTexState.glesTex =
                resolveGlesFaceBaseTexture(
                    textures = tex,
                    effectiveTexId = effectiveTexId,
                    mediaId = effectiveMediaId,
                    isJelly = isJelly,
                    isInvisibleTex = isInvisibleTex,
                    priorityTier = prioTier,
                    distanceSq = distSq,
                    targetMaxDimension = targetDim,
                    highPriority = highPrioTex,
                    colorSpace = TextureColorSpace.SRGB,
                    usage = baseTextureUsageForFace(TextureColorSpace.SRGB, isBaseAlphaMasked),
                    onPendingTexture = {
                        anyPendingTextures = true
                        if (effectiveTexId != null) pendingTextureIndex.record(effectiveTexId, objectKey)
                    },
                )
            val hidden =
                WorldRenderOptimization.shouldHideTransparentFace(
                    hud = false,
                    isInvisibleTexture = isInvisibleTex,
                    alpha = alpha,
                    isBom = isBom,
                    pbrAlphaMode = pbr?.alphaMode,
                    textureFullyTransparent = faceTexState.glesTex?.isFullyTransparent == true,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                )
            if (isRiggedAttachmentGated) {
                // Priority texture fetches ran above; suppress premature attachment display while owner is LOADING.
                d.appliedHidden[i] = true
                d.appliedShaderPath[i] = "gated_avatar_loading"
                continue
            }
            if (hidden && (!highlightTransparent || shadowOnly)) {
                d.appliedHidden[i] = true
                clearFaceSecondaryAppliedIds(tex, d, i)
                continue
            }
            if (hidden && highlightTransparent) {
                d.appliedHidden[i] = false
                d.hasTransparentFace = true
                clearFaceSecondaryAppliedIds(tex, d, i)
                val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
                val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
                val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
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
                val highlightItem =
                    GlesDrawItem(
                        localId = localId,
                        mesh = buf,
                        modelMatrix = d.tx,
                        textureGlId = tex.whiteTextureId,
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
                        worldBoundingRadius =
                        if ((d.isAnimesh || d.isRiggedAttachment) && !canDrawRigged) {
                            radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
                        } else {
                            radMeters
                        },
                        localSortCenterX = localSortCenterX,
                        localSortCenterY = localSortCenterY,
                        localSortCenterZ = localSortCenterZ,
                        dynamicLocalSortCenter = dynamicSortCenter,
                    )
                d.appliedShaderPath[i] = "gles_highlight_transparent"
                outItems += highlightItem
                continue
            }
            d.appliedHidden[i] = false

            val hadSecondaryBound =
                d.appliedNormalIds[i] != null ||
                    d.appliedMrIds[i] != null ||
                    d.appliedEmissiveIds[i] != null ||
                    d.appliedOcclusionIds[i] != null ||
                    d.appliedSpecularIds[i] != null ||
                    d.appliedSpecularColorIds[i] != null ||
                    d.appliedTransmissionIds[i] != null ||
                    d.appliedThicknessIds[i] != null ||
                    d.appliedClearcoatIds[i] != null ||
                    d.appliedClearcoatRoughnessIds[i] != null ||
                    d.appliedClearcoatNormalIds[i] != null ||
                    d.appliedSheenColorIds[i] != null ||
                    d.appliedSheenRoughnessIds[i] != null ||
                    d.appliedAnisotropyIds[i] != null ||
                    d.appliedDiffuseTransmissionIds[i] != null ||
                    d.appliedDiffuseTransmissionColorIds[i] != null
            val secondaryPolicy =
                SharedAvatarQualityPolicy.resolveSecondaryMaterialMaps(
                    tierPolicy = tierPolicy,
                    budget = budget,
                    avatarQuality = avatarQuality,
                    isAvatarAttachment = isAvatarAttachment,
                    baseTargetDimension = targetDim,
                    distanceMeters = distMeters,
                    currentlyBound = hadSecondaryBound,
                )
            val allowClearcoatSheen =
                isGlesClearcoatSheenAllowed(deviceTier = deviceTier) &&
                    (!isAvatarAttachment || avatarQuality.avatarPbrExtendedPassesAllowed)
            val es3Pipeline = useEs3Pipeline
            val allowExtendedPbrMaps =
                es3Pipeline &&
                    shaders?.shaderProfile == GlesShaderProfile.STANDARD &&
                    allowClearcoatSheen
            if (resolveAndFetchFaceSecondaryTextures(
                    tex = tex,
                    d = d,
                    faceIndex = i,
                    objectKey = objectKey,
                    pbr = pbr,
                    legacyMat = legacyMat,
                    mediaId = mediaId,
                    ownerAv = ownerAv,
                    ownerAppState = ownerAppState,
                    ownerBomOverride = ownerBomOverride,
                    budget = budget,
                    secondaryPolicy = secondaryPolicy,
                    shadowOnly = shadowOnly,
                    es3Pipeline = es3Pipeline,
                    isJelly = isJelly,
                    rlvaSuppressesSecondary = rlvaSuppressesSecondary,
                    allowExtendedPbrMaps = allowExtendedPbrMaps,
                    targetDim = targetDim,
                    prioTier = prioTier,
                    distSq = distSq,
                    highPrioTex = highPrioTex,
                    state = faceTexState,
                )
            ) {
                anyPendingTextures = true
            }
            if (rePeekFaceTexturesIfEpochChanged(destroyEpochBeforeFace, tex, faceTexState)) {
                anyPendingTextures = true
            }

            val isFoliageCard = FoliageMeshGenerator.isFoliageCardFace(o.pcode, buf.faceIndex)
            val effectivePbrAlphaMode =
                pbr?.alphaMode ?: if (isFoliageCard && legacyMat?.diffuseAlphaMode == null) AlphaMode.MASK else null
            val effectivePbrAlphaCutoff =
                if (pbr?.alphaMode != null) pbr.alphaCutoff else FoliageMeshGenerator.FOLIAGE_ALPHA_CUTOFF
            val resolvedAlpha =
                AlphaResolver.resolve(
                    hud = false,
                    isInvisibleTexture = isInvisibleTex,
                    faceAlpha = alpha,
                    isBom = isBom,
                    textureHasAlpha = faceTexState.glesTex?.hasAlpha == true,
                    textureFullyTransparent = faceTexState.glesTex?.isFullyTransparent == true,
                    pbrAlphaMode = effectivePbrAlphaMode,
                    pbrAlphaCutoff = effectivePbrAlphaCutoff,
                    legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                    legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
                )
            val isTransparent = resolvedAlpha.isBlended
            val alphaCutoff = if (resolvedAlpha.isMasked) resolvedAlpha.alphaCutoff else 0f
            if (isTransparent) {
                d.hasTransparentFace = true
                if (shadowOnly) continue
            }
            val fullbright = resolveGlesFaceFullbright(
                appFullbright = app?.fullbright == true,
                pbr = pbr,
                isJelly = isJelly,
            )
            val rot = app?.rotation ?: 0f
            val glowVal = if (glowOn) (app?.glow ?: 0f) else 0f

            val faceTexGen = (app?.texGen ?: FaceAppearance.TEX_GEN_DEFAULT) and FaceAppearance.TEM_TEX_GEN_MASK
            val faceShininess = LegacySurfaceMaterial.normalizedShininess(app?.shininess ?: 0)
            val faceBumpiness = LegacySurfaceMaterial.normalizedBumpiness(app?.bumpiness ?: 0)
            val effectiveLegacyBump =
                if (
                    !shadowOnly &&
                    pbrAllowed &&
                    es3Pipeline &&
                    !isJelly &&
                    secondaryPolicy.allowSecondaryMaps &&
                    !rlvaSuppressesSecondary &&
                    faceTexState.normalTex == null
                ) {
                    resolveEffectiveLegacyBumpiness(
                        pbr = pbr,
                        legacyMaterial = legacyMat,
                        bumpiness = faceBumpiness,
                        hud = false,
                        allowSecondaryMaps = secondaryPolicy.allowSecondaryMaps,
                    )
                } else {
                    LegacySurfaceMaterial.BUMP_NONE
                }
            val isMediaBase = effectiveMediaId != null && effectiveTexId == effectiveMediaId
            val fallbackBumpEntry = if (effectiveLegacyBump != LegacySurfaceMaterial.BUMP_NONE) {
                legacyBumpCache.getOrCreate(
                    bumpiness = effectiveLegacyBump,
                    diffuseTextureId = if (isMediaBase) null else effectiveTexId,
                    textures = tex,
                    priorityTier = prioTier,
                    distanceSq = distSq,
                )
            } else {
                null
            }
            if (LegacySurfaceMaterial.isLuminanceBump(effectiveLegacyBump) &&
                !isMediaBase &&
                effectiveTexId != null &&
                fallbackBumpEntry == null &&
                !tex.failed(effectiveTexId)
            ) {
                anyPendingTextures = true
                pendingTextureIndex.record(effectiveTexId, objectKey)
            }
            if (rePeekFaceTexturesIfEpochChanged(destroyEpochBeforeFace, tex, faceTexState)) {
                anyPendingTextures = true
            }
            assembleFaceDrawItem(
                tex = tex,
                localId = localId,
                d = d,
                o = o,
                faceSlotIndex = i,
                buf = buf,
                app = app,
                pbr = pbr,
                legacyMat = legacyMat,
                resolvedBase = resolvedBase,
                effectiveMediaId = effectiveMediaId,
                resolvedAlpha = resolvedAlpha,
                effectivePbrAlphaMode = effectivePbrAlphaMode,
                alpha = alpha,
                isTransparent = isTransparent,
                alphaCutoff = alphaCutoff,
                fullbright = fullbright,
                rot = rot,
                glowVal = glowVal,
                faceTexGen = faceTexGen,
                faceShininess = faceShininess,
                faceBumpiness = faceBumpiness,
                fallbackBumpEntry = fallbackBumpEntry,
                fogEye = fogEye,
                dynamicSortCenter = dynamicSortCenter,
                radMeters = radMeters,
                isJelly = isJelly,
                isAvatarAttachment = isAvatarAttachment,
                avatarQuality = avatarQuality,
                pbrAllowed = pbrAllowed,
                allowClearcoatSheen = allowClearcoatSheen,
                highlightTransparent = highlightTransparent,
                isRootRegion = isRootRegion,
                regionHandle = regionHandle,
                state = faceTexState,
                outItems = outItems,
            )
        }
    } finally {
        faceTexState.clear()
    }
    return anyPendingTextures
}

internal fun GlesWorldRenderer.resolveResidentTextureBinding(
    tex: GlesTextureCache,
    id: UUID,
    slot: GlesTextureSlot,
): GlesResolvedTextureBinding? {
    val glesTex =
        when (slot) {
            GlesTextureSlot.DIFFUSE -> tex.peekResident(id, colorSpace = TextureColorSpace.SRGB)

            GlesTextureSlot.NORMAL,
            GlesTextureSlot.CLEARCOAT_NORMAL,
            -> tex.peekResident(
                id,
                colorSpace = TextureColorSpace.LINEAR,
                usage = TextureUsage.TANGENT_NORMAL,
                allowCompactRgb565 = false,
            )

            GlesTextureSlot.METALLIC_ROUGHNESS,
            GlesTextureSlot.OCCLUSION,
            GlesTextureSlot.TRANSMISSION_THICKNESS,
            GlesTextureSlot.CLEARCOAT,
            GlesTextureSlot.ANISOTROPY,
            -> tex.peekResident(
                id,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
            )

            GlesTextureSlot.EMISSIVE -> tex.peekResident(id, colorSpace = TextureColorSpace.SRGB)

            GlesTextureSlot.SPECULAR -> tex.peekResident(
                id,
                colorSpace = TextureColorSpace.SRGB,
                allowCompactRgb565 = false,
            )

            GlesTextureSlot.SHEEN -> tex.peekResident(
                id,
                colorSpace = TextureColorSpace.SRGB,
                allowCompactRgb565 = false,
            ) ?: tex.peekResident(
                id,
                colorSpace = TextureColorSpace.LINEAR,
                allowCompactRgb565 = false,
            )
        } ?: return null
    if (glesTex.glId == 0) return null
    return GlesResolvedTextureBinding(
        glId = glesTex.glId,
        isTopDown = glesTex.isTopDown,
        hasAlpha = glesTex.hasAlpha,
        isFullyTransparent = glesTex.isFullyTransparent,
        isSrgb = glesTex.isSrgb,
    )
}

private fun GlesWorldRenderer.buildPredictivePreloadPolicy(
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
): PredictivePreloadPolicy = SharedPredictivePreloadCoordinator.buildPolicy(
    scene = session.scene,
    tierPolicy = RenderTierPolicy.forTier(deviceTier),
    budget = budget,
    avatarQuality = resolveAvatarQualityPolicy(budget),
    worldPbrEnabled = effectivePbrMaterialsEnabled(),
    renderFriendsOnly = renderDebugFilter.renderFriendsOnly,
    friendAvatarIds = friendAvatarIds,
    isAvatarJellyDolled = avatarTracker::isJellyDolled,
)

internal fun GlesWorldRenderer.schedulePredictiveTexturePreloadAsync(
    tex: GlesTextureCache,
    nowNanos: Long,
) {
    val budget = currentBudget
    val allowed = budget.predictivePreloadsAllowed
    val enabled = predictiveTexturePreloadingEnabled
    val policy = if (allowed && enabled) buildPredictivePreloadPolicy(budget) else PredictivePreloadPolicy()
    predictivePreloadCoordinator.scheduleAsync(
        nowNanos = nowNanos,
        allowed = allowed,
        enabled = enabled,
        pose = lastCameraPose,
        aspect = aspect,
        fovDegrees = fovDegrees,
        drawDistanceMeters = effectiveDrawDistanceMeters(),
        batterySaver = effectiveBatterySaver,
        isResidentFull = tex::isResidentFull,
        policy = policy,
    )
}

internal fun GlesWorldRenderer.runPredictiveTexturePreload(
    tex: GlesTextureCache,
    nowNanos: Long,
) {
    val budget = currentBudget
    val allowed = budget.predictivePreloadsAllowed
    val enabled = predictiveTexturePreloadingEnabled
    val policy = if (allowed && enabled) buildPredictivePreloadPolicy(budget) else PredictivePreloadPolicy()
    val warmed =
        predictivePreloadCoordinator.run(
            nowNanos = nowNanos,
            allowed = allowed,
            enabled = enabled,
            pose = lastCameraPose,
            aspect = aspect,
            fovDegrees = fovDegrees,
            drawDistanceMeters = effectiveDrawDistanceMeters(),
            batterySaver = effectiveBatterySaver,
            isResidentFull = tex::isResidentFull,
            warmReadyPrefetches = tex::warmReadyPrefetches,
            warmPreviewMip = tex::warmPreviewMip,
            isResident = { tex.peekResident(it) != null },
            recordPrefetchUsageHint = tex::recordPrefetchHint,
            warmPreviewMipWithUsageHint = tex::warmPreviewMip,
            policy = policy,
        )
    if (warmed > 0 &&
        hasPendingDrawTextures &&
        retainedDrawCache.rebindPendingResidentTextures(
            whiteTextureId = tex.whiteTextureId,
            resolveBinding = { id, slot -> resolveResidentTextureBinding(tex, id, slot) },
            onRegionItemBecameTransparent = { regionHandle, localId ->
                if (regionHandle == 0L) {
                    drawn[localId]?.hasTransparentFace = true
                } else {
                    neighborDrawn[RegionObjectKey(regionHandle, localId)]?.hasTransparentFace = true
                }
            },
        )
    ) {
        retainedDrawCache.invalidate()
    }
}

internal fun GlesWorldRenderer.uploadKhrUniform(
    slot: Int,
    xLoc: Int,
    rLoc: Int,
    khr: TextureTransform?,
) {
    uploadKhrUniformWithShadowState(
        shadowState = drawShadowState,
        slot = slot,
        xLoc = xLoc,
        rLoc = rLoc,
        khr = khr,
        uploadXform = { loc, ou, ov, su, sv -> GLES20.glUniform4f(loc, ou, ov, su, sv) },
        uploadRot = { loc, cosR, sinR -> GLES20.glUniform2f(loc, cosR, sinR) },
    )
}
