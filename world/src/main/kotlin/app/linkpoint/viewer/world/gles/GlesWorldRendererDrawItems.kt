package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.PredictivePreloadPolicy
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.effectiveBaseColorTexture
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.AvatarSilhouetteBindingLogic
import app.linkpoint.viewer.world.WorldRenderOptimization
import app.linkpoint.viewer.world.isClassicAvatarSkinFace
import app.linkpoint.viewer.world.isNonPbrBomSkinFace
import app.linkpoint.viewer.world.resolveEffectiveLegacyBumpiness
import app.linkpoint.viewer.world.resolveRlvaClassicAvatarTextureId
import app.linkpoint.viewer.world.resolveRlvaEffectiveMediaId
import app.linkpoint.viewer.world.resolveRlvaEffectiveTextureId
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.PriorityTextureLoadQueue
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarQualityPolicy
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedPredictivePreloadCoordinator
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms
import app.linkpoint.viewer.world.shared.resolveProgressiveSpecular
import app.linkpoint.viewer.world.shared.resolveProgressiveTransmissionThickness
import app.linkpoint.viewer.world.shouldSuppressRlvaSecondaryMaps
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal fun GlesWorldRenderer.appendAvatarDrawItems(
    tex: GlesTextureCache,
    localId: Long,
    d: GlesDrawnObject,
    o: SimObject,
    fogEye: Vec3,
    isJelly: Boolean,
    avatarAppState: AvatarAppearanceState?,
    distSq: Float,
    radMeters: Float,
    targetDim: Int,
    prioTier: Int,
    governorTier: app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier,
    outItems: MutableList<GlesDrawItem<GlesMeshBuffer>>,
    regionHandle: Long = 0L,
): Boolean {
    var anyPending = false
    val objectKey = RegionObjectKey(regionHandle, localId)
    val isRootRegion = regionHandle == 0L
    val faceCount = d.faces.size
    val faceTextures = arrayOfNulls<GlesTexture>(faceCount)
    val faceTexIds = arrayOfNulls<UUID>(faceCount)
    val faceHidden = BooleanArray(faceCount)
    val faceReflectionOnly = BooleanArray(faceCount)
    val retainMouselookHeadForReflections = reflectionCulling.hasAnyActivePass
    var anyPendingBodyTex = false

    val selfBomOverride: ((Int) -> UUID?)? = if (isRootRegion && d.isSelfAvatar) session.localTextures::resolveBomOverride else null
    for (i in d.faces.indices) {
        val buf = d.faces[i]
        val bakedSlot =
            AvatarBodyMesh.FACE_TO_BAKED_SLOT.getOrElse(
                buf.faceIndex,
            ) { AvatarTextureSlots.UPPER_BAKED }
        val mouselookHeadHidden = isRootRegion && renderDebugFilter.shouldHideClassicAvatarSlotInMouselook(
            isSelfAvatar = d.isSelfAvatar,
            bakedSlot = bakedSlot,
            isMouselook = cameraRig.mode == CameraMode.MOUSELOOK,
        )
        val keepHeadForReflections = mouselookHeadHidden && retainMouselookHeadForReflections
        val bomHidden =
            !isJelly && ((isRootRegion && avatarTracker.isClassicSlotHidden(localId, bakedSlot)) || (mouselookHeadHidden && !keepHeadForReflections))
        faceReflectionOnly[i] = !isJelly && keepHeadForReflections && !bomHidden
        val rawBakedId = AvatarAppearanceResolver.bakedTextureFor(bakedSlot, avatarAppState, o.textures, selfBomOverride)
        val resolved = AvatarAppearanceResolver.resolveTexture(rawBakedId, avatarAppState, o.textures, selfBomOverride)
        val effectiveTexId = resolveRlvaClassicAvatarTextureId(
            resolvedTextureId = resolved.textureId,
            isJelly = isJelly,
            isHiddenByBomOrMouselook = bomHidden,
            isInvisible = resolved.isInvisible,
            override = rlvaCameraTextureOverride,
        )
        d.appliedIsBom[i] = resolved.isBom
        touchIfUnbound(tex, d.appliedTextureIds[i], effectiveTexId)
        d.appliedTextureIds[i] = effectiveTexId
        touchIfUnbound(tex, d.appliedNormalIds[i], null)
        touchIfUnbound(tex, d.appliedMrIds[i], null)
        touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
        d.appliedNormalIds[i] = null
        d.appliedMrIds[i] = null
        d.appliedEmissiveIds[i] = null
        val highPrioTex = auroraSettings.progressiveAvatarStreaming
        val glesTex =
            effectiveTexId?.let { texId ->
                val res = tex.get(
                    id = texId,
                    highPriority = highPrioTex,
                    targetMaxDimension = targetDim,
                    colorSpace = TextureColorSpace.SRGB,
                )
                if (res == null || res.isPreviewMip) {
                    tex.enqueuePriority(
                        id = texId,
                        priorityTier = prioTier,
                        distanceSq = distSq,
                        targetMaxDimension = targetDim,
                        highPriority = highPrioTex,
                        colorSpace = TextureColorSpace.SRGB,
                    )
                    pendingTextureIndex.record(texId, objectKey)
                    anyPending = true
                }
                res
            }
        val hidden = !isJelly && (bomHidden || resolved.isInvisible || glesTex?.isFullyTransparent == true)
        d.appliedHidden[i] = hidden
        d.appliedFaceAlpha[i] = if (hidden) 0f else 1f
        faceTextures[i] = glesTex
        faceTexIds[i] = effectiveTexId
        faceHidden[i] = hidden
        if (!hidden && !isJelly && effectiveTexId != null && glesTex == null) {
            anyPendingBodyTex = true
        }
    }

    val revealSnap = if (isRootRegion) {
        avatarRevealCoordinator.updateAvatar(
            avatarLocalId = localId,
            nowMs = SharedAvatarRevealCoordinator.monotonicTimeMs(),
            worldPosZ = d.worldCenterPos.z,
            avatarScaleZ = o.scale.z,
            hasPendingBodyTextures = anyPendingBodyTex,
            hasPendingRiggedAttachments = localId in pendingRiggedAttachmentOwners,
            isJellyDolled = isJelly,
            mode = auroraSettings.avatarLoadingSilhouetteMode,
            batterySaverEnabled = effectiveBatterySaver,
            governorTier = governorTier,
        )
    } else {
        SharedAvatarRevealCoordinator.READY_SNAPSHOT
    }

    val dynamicSortCenter = if (d.hasLocalPosedCenter) d.localPosedCenter else null

    if (revealSnap.phase == AvatarLoadPhase.LOADING) {
        d.hasTransparentFace = true
        for (i in d.faces.indices) {
            if (faceHidden[i]) continue
            val buf = d.faces[i]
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
            d.appliedShaderPath[i] = GlesShaderProgramId.AVATAR_SILHOUETTE.programName
            outItems +=
                GlesDrawItem(
                    localId = localId,
                    mesh = buf,
                    modelMatrix = d.tx,
                    textureGlId = tex.whiteTextureId,
                    colorR = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                    colorG = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                    colorB = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                    colorA = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
                    isTransparent = true,
                    isRigged = canDrawRigged,
                    boneMatrices = if (canDrawRigged) faceBones else null,
                    boneCount = if (canDrawRigged) faceBoneCount else 0,
                    distSq = itemDistSq,
                    skeletonGroupKey = if (canDrawRigged) localId else 0L,
                    worldBoundingRadius = radMeters,
                    isSilhouette = true,
                    silhouetteRevealHeight = SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
                    silhouetteLightweight = revealSnap.useLightweightFallback,
                    silhouettePulsePhase = revealSnap.pulsePhase,
                    silhouetteNormalOffset = 0f,
                    diffuseTextureId = faceTexIds[i],
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                    castShadows = isRootRegion,
                    reflectionOnly = faceReflectionOnly[i],
                    regionHandle = regionHandle,
                )
        }
        return true
    }

    if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
        anyPending = true
        d.hasTransparentFace = true
    }

    for (i in d.faces.indices) {
        if (faceHidden[i]) continue
        val buf = d.faces[i]
        val glesTex = faceTextures[i]
        val useAlphaMask = !isJelly && glesTex != null && glesTex.hasAlpha && !glesTex.isFullyTransparent
        val alphaCutoff = if (useAlphaMask) 0.5f else 0f
        val (r, g, b) =
            when {
                isJelly -> {
                    val rgba = AvatarComplexity.jellyDollColor(o.fullId ?: UUID(0, localId))
                    Triple(rgba[0], rgba[1], rgba[2])
                }

                glesTex != null -> Triple(1f, 1f, 1f)

                else -> Triple(0.84f, 0.70f, 0.60f)
            }
        val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
        val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
        val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0
        val shadowRadius =
            if (canDrawRigged) radMeters else radMeters + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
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
        d.appliedShaderPath[i] = if (canDrawRigged) "gles_rigged_mesh" else "gles_prim_lit"
        outItems +=
            GlesDrawItem(
                localId = localId,
                mesh = buf,
                modelMatrix = d.tx,
                textureGlId = glesTex?.glId ?: tex.whiteTextureId,
                colorR = r,
                colorG = g,
                colorB = b,
                colorA = 1f,
                repeatU = 1f,
                repeatV = 1f,
                offsetU = 0f,
                offsetV = 0f,
                cosRot = 1f,
                sinRot = 0f,
                alphaCutoff = alphaCutoff,
                glow = 0f,
                fullbright = false,
                isTransparent = false,
                isRigged = canDrawRigged,
                boneMatrices = if (canDrawRigged) faceBones else null,
                boneCount = if (canDrawRigged) faceBoneCount else 0,
                distSq = itemDistSq,
                skeletonGroupKey = if (canDrawRigged) localId else 0L,
                avatarSkinSubsurface = !isJelly && isClassicAvatarSkinFace(buf.faceIndex),
                textureFlipY = glesTex?.isTopDown == true,
                textureIsSrgb = glesTex?.isSrgb == true,
                worldBoundingRadius = shadowRadius,
                diffuseTextureId = faceTexIds[i],
                diffuseAlphaPolicy = if (!isJelly) GlesDiffuseAlphaPolicy.AVATAR_MASK_ON_ALPHA else GlesDiffuseAlphaPolicy.FIXED,
                usesAvatarPlaceholderTint = !isJelly && glesTex == null,
                localSortCenterX = localSortCenterX,
                localSortCenterY = localSortCenterY,
                localSortCenterZ = localSortCenterZ,
                dynamicLocalSortCenter = dynamicSortCenter,
                castShadows = isRootRegion,
                reflectionOnly = faceReflectionOnly[i],
                regionHandle = regionHandle,
            )
        if (revealSnap.phase == AvatarLoadPhase.REVEALING) {
            outItems +=
                GlesDrawItem(
                    localId = localId,
                    mesh = buf,
                    modelMatrix = d.tx,
                    textureGlId = tex.whiteTextureId,
                    colorR = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_R,
                    colorG = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_G,
                    colorB = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_B,
                    colorA = AvatarSilhouetteBindingLogic.DEFAULT_SILHOUETTE_A,
                    isTransparent = true,
                    isRigged = canDrawRigged,
                    boneMatrices = if (canDrawRigged) faceBones else null,
                    boneCount = if (canDrawRigged) faceBoneCount else 0,
                    distSq = itemDistSq,
                    skeletonGroupKey = if (canDrawRigged) localId else 0L,
                    worldBoundingRadius = radMeters,
                    isSilhouette = true,
                    silhouetteRevealHeight = revealSnap.revealWorldZ,
                    silhouetteLightweight = false,
                    silhouettePulsePhase = revealSnap.pulsePhase,
                    silhouetteNormalOffset = SharedAvatarRevealCoordinator.REVEAL_NORMAL_OFFSET_M,
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                    castShadows = isRootRegion,
                    reflectionOnly = faceReflectionOnly[i],
                    regionHandle = regionHandle,
                )
        }
    }
    return anyPending
}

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
        if (d.hiddenByOcclusion) continue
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
): Boolean {
    val objectKey = RegionObjectKey(regionHandle, localId)
    val isRootRegion = regionHandle == 0L
    pendingTextureIndex.clearObject(objectKey)
    var anyPendingTextures = false
    d.hasTransparentFace = false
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
    val pbrAllowed = if (isAvatarAttachment) avatarQuality.avatarPbrEnabled else pbrMaterialsEnabled

    for (i in d.faces.indices) {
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
        val mediaId = o.mediaTextureIds.getOrNull(buf.faceIndex)?.takeUnless { it == FaceAppearance.NULL_ID }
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
        val effectiveMediaId = resolveRlvaEffectiveMediaId(mediaId, rlvaCameraTextureOverride, isHud = false)
        val rlvaSuppressesSecondary = shouldSuppressRlvaSecondaryMaps(rlvaCameraTextureOverride, isHud = false)
        d.appliedIsBom[i] = isBom
        touchIfUnbound(tex, d.appliedTextureIds[i], effectiveTexId)
        d.appliedTextureIds[i] = effectiveTexId

        val highPrioTex = auroraSettings.progressiveAvatarStreaming && ownerAv != null

        fun loadSlotTexture(
            slotTexId: UUID?,
            allowCompactRgb565: Boolean = true,
            slotTargetDim: Int = targetDim,
            colorSpace: TextureColorSpace = TextureColorSpace.LINEAR,
            usage: TextureUsage = defaultTextureUsage(colorSpace),
            slotMediaId: UUID? = null,
        ): GlesTexture? = resolveGlesFaceSlotTexture(
            textures = tex,
            slotTexId = slotTexId,
            mediaId = slotMediaId,
            isJelly = isJelly,
            priorityTier = prioTier,
            distanceSq = distSq,
            targetMaxDimension = slotTargetDim,
            highPriority = highPrioTex,
            colorSpace = colorSpace,
            allowCompactRgb565 = allowCompactRgb565,
            usage = usage,
            onPendingTexture = {
                anyPendingTextures = true
                if (slotTexId != null) pendingTextureIndex.record(slotTexId, objectKey)
            },
        )

        val destroyEpochBeforeFace = textureDestroyEpoch
        var glesTex =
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
                textureFullyTransparent = glesTex?.isFullyTransparent == true,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
            )
        if (isRiggedAttachmentGated) {
            // Priority texture fetches ran above; suppress premature attachment display while owner is LOADING.
            d.appliedHidden[i] = true
            d.appliedShaderPath[i] = "gated_avatar_loading"
            continue
        }
        if (hidden && !highlightTransparent) {
            d.appliedHidden[i] = true
            touchIfUnbound(tex, d.appliedNormalIds[i], null)
            touchIfUnbound(tex, d.appliedMrIds[i], null)
            touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
            touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
            touchIfUnbound(tex, d.appliedTransmissionIds[i], null)
            touchIfUnbound(tex, d.appliedThicknessIds[i], null)
            d.appliedNormalIds[i] = null
            d.appliedMrIds[i] = null
            d.appliedEmissiveIds[i] = null
            d.appliedOcclusionIds[i] = null
            d.appliedSpecularIds[i] = null
            d.appliedSpecularColorIds[i] = null
            d.appliedTransmissionIds[i] = null
            d.appliedThicknessIds[i] = null
            continue
        }
        if (hidden && highlightTransparent) {
            d.appliedHidden[i] = false
            d.hasTransparentFace = true
            touchIfUnbound(tex, d.appliedNormalIds[i], null)
            touchIfUnbound(tex, d.appliedMrIds[i], null)
            touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
            touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
            touchIfUnbound(tex, d.appliedTransmissionIds[i], null)
            touchIfUnbound(tex, d.appliedThicknessIds[i], null)
            d.appliedNormalIds[i] = null
            d.appliedMrIds[i] = null
            d.appliedEmissiveIds[i] = null
            d.appliedOcclusionIds[i] = null
            d.appliedSpecularIds[i] = null
            d.appliedSpecularColorIds[i] = null
            d.appliedTransmissionIds[i] = null
            d.appliedThicknessIds[i] = null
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

        var normalTex: GlesTexture? = null
        var mrTex: GlesTexture? = null
        var emissiveTex: GlesTexture? = null
        var occlusionTex: GlesTexture? = null
        var specularTex: GlesTexture? = null
        var specularColorTex: GlesTexture? = null
        var transmissionTex: GlesTexture? = null
        var thicknessTex: GlesTexture? = null
        var normalId: UUID? = null
        var mrId: UUID? = null
        var emissiveId: UUID? = null
        var occlusionId: UUID? = null
        var specularId: UUID? = null
        var specularColorId: UUID? = null
        var transmissionId: UUID? = null
        var thicknessId: UUID? = null
        var specularMode = SpecularChannelMode.NONE
        var splitSpecKey: SplitSpecularKey? = null
        var splitSpecEntry: GlesSplitSpecularCache.Entry? = null
        var splitTransThickKey: SplitTransmissionThicknessKey? = null
        var splitTransThickEntry: GlesSplitTransmissionThicknessCache.Entry? = null
        val hadSecondaryBound =
            d.appliedNormalIds[i] != null ||
                d.appliedMrIds[i] != null ||
                d.appliedEmissiveIds[i] != null ||
                d.appliedOcclusionIds[i] != null ||
                d.appliedSpecularIds[i] != null ||
                d.appliedSpecularColorIds[i] != null ||
                d.appliedTransmissionIds[i] != null ||
                d.appliedThicknessIds[i] != null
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
        val es3Pipeline = useEs3Pipeline
        if (es3Pipeline && !isJelly && secondaryPolicy.allowSecondaryMaps && !rlvaSuppressesSecondary) {
            normalId =
                resolveGlesNormalTextureId(
                    isEs3 = es3Pipeline,
                    isJelly = isJelly,
                    pbr = pbr,
                    legacyMaterial = legacyMat,
                    mediaTextureId = mediaId,
                    hasOwnerAvatar = ownerAv != null,
                    ownerAppearance = ownerAppState,
                    ownerAvatarTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
            mrId =
                resolveGlesMrOrSpecTextureId(
                    isEs3 = es3Pipeline,
                    isJelly = isJelly,
                    pbr = pbr,
                    legacyMaterial = legacyMat,
                    mediaTextureId = mediaId,
                    hasOwnerAvatar = ownerAv != null,
                    ownerAppearance = ownerAppState,
                    ownerAvatarTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
            occlusionId =
                resolveGlesOcclusionTextureId(
                    isEs3 = es3Pipeline,
                    isJelly = isJelly,
                    pbr = pbr,
                    mediaTextureId = mediaId,
                    hasOwnerAvatar = ownerAv != null,
                    ownerAppearance = ownerAppState,
                    ownerAvatarTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
            specularId =
                if (pbr != null) {
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = pbr.specularTextureId,
                        hasOwnerAvatar = ownerAv != null,
                        state = ownerAppState,
                        avatarObjectTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                } else {
                    null
                }
            specularColorId =
                if (pbr != null) {
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = pbr.specularColorTextureId,
                        hasOwnerAvatar = ownerAv != null,
                        state = ownerAppState,
                        avatarObjectTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                } else {
                    null
                }
            specularMode =
                if (pbr != null) {
                    SpecularChannelMode.derive(
                        specularTextureId = specularId,
                        specularTextureTransform = pbr.specularTextureTransform,
                        specularColorTextureId = specularColorId,
                        specularColorTextureTransform = pbr.specularColorTextureTransform,
                    )
                } else {
                    SpecularChannelMode.NONE
                }
            if (pbr != null) {
                val rawEmissiveId = effectiveSlotTexture(pbr, TextureSlot.EMISSIVE, mediaId)
                emissiveId =
                    AvatarAppearanceResolver.resolveSecondaryTexture(
                        id = rawEmissiveId,
                        hasOwnerAvatar = ownerAv != null,
                        state = ownerAppState,
                        avatarObjectTextures = ownerAv?.textures,
                        localBomOverride = ownerBomOverride,
                    )
                if (!pbr.unlit) {
                    transmissionId =
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            id = pbr.transmissionTextureId,
                            hasOwnerAvatar = ownerAv != null,
                            state = ownerAppState,
                            avatarObjectTextures = ownerAv?.textures,
                            localBomOverride = ownerBomOverride,
                        )
                    thicknessId =
                        AvatarAppearanceResolver.resolveSecondaryTexture(
                            id = pbr.thicknessTextureId,
                            hasOwnerAvatar = ownerAv != null,
                            state = ownerAppState,
                            avatarObjectTextures = ownerAv?.textures,
                            localBomOverride = ownerBomOverride,
                        )
                }
            }
            touchIfUnbound(tex, d.appliedNormalIds[i], normalId)
            touchIfUnbound(tex, d.appliedMrIds[i], mrId)
            touchIfUnbound(tex, d.appliedEmissiveIds[i], emissiveId)
            touchIfUnbound(tex, d.appliedOcclusionIds[i], occlusionId)
            touchIfUnbound(tex, d.appliedSpecularIds[i], specularId)
            touchIfUnbound(tex, d.appliedSpecularColorIds[i], specularColorId)
            touchIfUnbound(tex, d.appliedTransmissionIds[i], transmissionId)
            touchIfUnbound(tex, d.appliedThicknessIds[i], thicknessId)
            d.appliedNormalIds[i] = normalId
            d.appliedMrIds[i] = mrId
            d.appliedEmissiveIds[i] = emissiveId
            d.appliedOcclusionIds[i] = occlusionId
            d.appliedSpecularIds[i] = specularId
            d.appliedSpecularColorIds[i] = specularColorId
            d.appliedTransmissionIds[i] = transmissionId
            d.appliedThicknessIds[i] = thicknessId
            val secTargetDim = secondaryPolicy.targetMaxDimension
            normalTex =
                loadSlotTexture(
                    normalId,
                    allowCompactRgb565 = false,
                    slotTargetDim = secTargetDim,
                    usage = TextureUsage.TANGENT_NORMAL,
                )
            mrTex = loadSlotTexture(mrId, allowCompactRgb565 = false, slotTargetDim = secTargetDim)
            occlusionTex =
                if (occlusionId != null && occlusionId == mrId) {
                    mrTex
                } else {
                    loadSlotTexture(
                        occlusionId,
                        allowCompactRgb565 = false,
                        slotTargetDim = secTargetDim,
                        colorSpace = TextureColorSpace.LINEAR,
                    )
                }
            emissiveTex = loadSlotTexture(
                emissiveId,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.SRGB,
                slotMediaId = mediaId,
            )
            specularTex = loadSlotTexture(
                specularId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.SRGB,
                slotMediaId = mediaId,
            )
            specularColorTex =
                if (specularColorId != null && specularColorId == specularId) {
                    specularTex
                } else {
                    loadSlotTexture(
                        specularColorId,
                        allowCompactRgb565 = false,
                        slotTargetDim = secTargetDim,
                        colorSpace = TextureColorSpace.SRGB,
                        slotMediaId = mediaId,
                    )
                }
            transmissionTex =
                loadSlotTexture(
                    transmissionId,
                    allowCompactRgb565 = false,
                    slotTargetDim = secTargetDim,
                    colorSpace = TextureColorSpace.LINEAR,
                )
            thicknessTex =
                if (thicknessId != null && thicknessId == transmissionId) {
                    transmissionTex
                } else {
                    loadSlotTexture(
                        thicknessId,
                        allowCompactRgb565 = false,
                        slotTargetDim = secTargetDim,
                        colorSpace = TextureColorSpace.LINEAR,
                    )
                }
            if (specularMode == SpecularChannelMode.SPLIT && specularId != null && specularColorId != null && pbr != null) {
                val key = SplitSpecularKey(
                    specularTextureId = specularId,
                    specularTextureTransform = pbr.specularTextureTransform,
                    specularColorTextureId = specularColorId,
                    specularColorTextureTransform = pbr.specularColorTextureTransform,
                    targetMaxDimension = secTargetDim,
                )
                splitSpecKey = key
                val packedCpu = splitSpecularPackCache.getOrEnqueue(
                    key = key,
                    fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
                )
                if (packedCpu != null) {
                    splitSpecEntry = splitSpecularGpuCache.getOrUpload(
                        key = key,
                        packed = packedCpu,
                        useSrgbInternalFormat = es3Pipeline,
                    )
                }
            }
            if (pbr != null && transmissionId != null && thicknessId != null && transmissionId != thicknessId) {
                val key = SplitTransmissionThicknessKey(
                    transmissionTextureId = transmissionId,
                    transmissionTransform = pbr.transmissionTextureTransform,
                    thicknessTextureId = thicknessId,
                    thicknessTransform = pbr.thicknessTextureTransform,
                    targetMaxDimension = secTargetDim,
                )
                if (!key.hasDisallowedTextureId() && !key.hasUnsupportedTransforms()) {
                    splitTransThickKey = key
                    val packedCpu = splitTransmissionThicknessPackCache.getOrEnqueue(
                        key = key,
                        fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
                    )
                    if (packedCpu != null) {
                        splitTransThickEntry = splitTransmissionThicknessGpuCache.getOrUpload(
                            key = key,
                            packed = packedCpu,
                        )
                    }
                }
            }
        } else {
            touchIfUnbound(tex, d.appliedNormalIds[i], null)
            touchIfUnbound(tex, d.appliedMrIds[i], null)
            touchIfUnbound(tex, d.appliedEmissiveIds[i], null)
            touchIfUnbound(tex, d.appliedOcclusionIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularIds[i], null)
            touchIfUnbound(tex, d.appliedSpecularColorIds[i], null)
            touchIfUnbound(tex, d.appliedTransmissionIds[i], null)
            touchIfUnbound(tex, d.appliedThicknessIds[i], null)
            d.appliedNormalIds[i] = null
            d.appliedMrIds[i] = null
            d.appliedEmissiveIds[i] = null
            d.appliedOcclusionIds[i] = null
            d.appliedSpecularIds[i] = null
            d.appliedSpecularColorIds[i] = null
            d.appliedTransmissionIds[i] = null
            d.appliedThicknessIds[i] = null
            normalTex = null
            mrTex = null
            emissiveTex = null
            occlusionTex = null
            specularTex = null
            specularColorTex = null
            transmissionTex = null
            thicknessTex = null
        }
        if (textureDestroyEpoch != destroyEpochBeforeFace) {
            val hadDiffuse = glesTex != null
            val hadNormal = normalTex != null
            val hadMr = mrTex != null
            val hadEmissive = emissiveTex != null
            val hadOcclusion = occlusionTex != null
            val hadSpecular = specularTex != null
            val hadSpecularColor = specularColorTex != null
            val hadTransmission = transmissionTex != null
            val hadThickness = thicknessTex != null
            glesTex = if (isInvisibleTex) null else effectiveTexId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
            normalTex = normalId?.let {
                tex.peekResident(
                    it,
                    colorSpace = TextureColorSpace.LINEAR,
                    usage = TextureUsage.TANGENT_NORMAL,
                    allowCompactRgb565 = false,
                )
            }
            mrTex = mrId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
            occlusionTex = occlusionId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
            emissiveTex = emissiveId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
            specularTex = specularId?.let {
                tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            }
            specularColorTex =
                when {
                    specularColorId == null -> null
                    specularColorId == specularId -> specularTex
                    else -> tex.peekResident(specularColorId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                }
            transmissionTex = transmissionId?.let {
                tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            }
            thicknessTex =
                when {
                    thicknessId == null -> null
                    thicknessId == transmissionId -> transmissionTex
                    else -> tex.peekResident(thicknessId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                }
            if ((hadDiffuse && glesTex == null) ||
                (hadNormal && normalTex == null) ||
                (hadMr && mrTex == null) ||
                (hadOcclusion && occlusionTex == null) ||
                (hadEmissive && emissiveTex == null) ||
                (hadSpecular && specularTex == null) ||
                (hadSpecularColor && specularColorTex == null) ||
                (hadTransmission && transmissionTex == null) ||
                (hadThickness && thicknessTex == null)
            ) {
                anyPendingTextures = true
                retainedDrawCache.invalidate()
            }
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
                textureHasAlpha = glesTex?.hasAlpha == true,
                textureFullyTransparent = glesTex?.isFullyTransparent == true,
                pbrAlphaMode = effectivePbrAlphaMode,
                pbrAlphaCutoff = effectivePbrAlphaCutoff,
                legacyAlphaMode = legacyMat?.diffuseAlphaMode,
                legacyAlphaCutoff = legacyMat?.normalizedAlphaCutoff ?: 0f,
            )
        val isTransparent = resolvedAlpha.isBlended
        val alphaCutoff = if (resolvedAlpha.isMasked) resolvedAlpha.alphaCutoff else 0f
        if (isTransparent) d.hasTransparentFace = true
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
                pbrAllowed &&
                es3Pipeline &&
                !isJelly &&
                secondaryPolicy.allowSecondaryMaps &&
                !rlvaSuppressesSecondary &&
                normalTex == null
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
        if (textureDestroyEpoch != destroyEpochBeforeFace) {
            val hadDiffuse = glesTex != null
            val hadNormal = normalTex != null
            val hadMr = mrTex != null
            val hadEmissive = emissiveTex != null
            val hadOcclusion = occlusionTex != null
            val hadSpecular = specularTex != null
            glesTex = if (isInvisibleTex) null else effectiveTexId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
            normalTex = normalId?.let {
                tex.peekResident(
                    it,
                    colorSpace = TextureColorSpace.LINEAR,
                    usage = TextureUsage.TANGENT_NORMAL,
                    allowCompactRgb565 = false,
                )
            }
            mrTex = mrId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
            occlusionTex = occlusionId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
            emissiveTex = emissiveId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
            val hadSpecularColor = specularColorTex != null
            val hadTransmission = transmissionTex != null
            val hadThickness = thicknessTex != null
            specularTex = specularId?.let {
                tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
            }
            specularColorTex =
                when {
                    specularColorId == null -> null
                    specularColorId == specularId -> specularTex
                    else -> tex.peekResident(specularColorId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
                }
            transmissionTex = transmissionId?.let {
                tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
            }
            thicknessTex =
                when {
                    thicknessId == null -> null
                    thicknessId == transmissionId -> transmissionTex
                    else -> tex.peekResident(thicknessId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
                }
            if ((hadDiffuse && glesTex == null) ||
                (hadNormal && normalTex == null) ||
                (hadMr && mrTex == null) ||
                (hadOcclusion && occlusionTex == null) ||
                (hadEmissive && emissiveTex == null) ||
                (hadSpecular && specularTex == null) ||
                (hadSpecularColor && specularColorTex == null) ||
                (hadTransmission && transmissionTex == null) ||
                (hadThickness && thicknessTex == null)
            ) {
                anyPendingTextures = true
                retainedDrawCache.invalidate()
            }
        }
        val liveSplitSpecEntry = splitSpecKey?.let { splitSpecularGpuCache.peek(it) } ?: splitSpecEntry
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
            splitTransThickKey?.let { splitTransmissionThicknessGpuCache.peek(it) } ?: splitTransThickEntry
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
        val effectiveNormalGlId = normalTex?.glId ?: fallbackBumpEntry?.glId ?: 0
        val effectiveHasNormalMap = normalTex != null || fallbackBumpEntry != null
        val effectiveNormalFlipY = normalTex?.isTopDown ?: fallbackBumpEntry?.isTopDown ?: false

        val allowClearcoatSheen =
            isGlesClearcoatSheenAllowed(deviceTier = deviceTier) &&
                (!isAvatarAttachment || avatarQuality.avatarPbrExtendedPassesAllowed)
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
        val faceBones = d.faceBoneScratch?.getOrNull(i) ?: d.boneScratch
        val faceBoneCount = d.faceBoneCounts?.getOrNull(i) ?: d.boneCount
        val canDrawRigged = d.isGpuSkinned && buf.isRigged && faceBones != null && faceBoneCount > 0

        val highlightFace = highlightTransparent && (isTransparent || alpha < 0.99f)
        if (highlightFace) d.hasTransparentFace = true
        val diffuseAlphaPolicy =
            when {
                isJelly || highlightFace || isTransparent -> GlesDiffuseAlphaPolicy.FIXED

                effectivePbrAlphaMode != null -> GlesDiffuseAlphaPolicy.FIXED

                legacyMat?.diffuseAlphaMode != null && legacyMat.diffuseAlphaMode != LegacyAlphaMode.BLEND ->
                    GlesDiffuseAlphaPolicy.FIXED

                highlightTransparent -> GlesDiffuseAlphaPolicy.REBUILD_ON_ALPHA

                else -> GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA
            }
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
        val pendingSpecularChannelMask =
            when {
                pendingSpecularTextureId == null -> effectiveSpecSel.channelMask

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
        val pendingSpecularKhr =
            when {
                effectiveSpecSel.texture != null -> effectiveSpecSel.transform

                pendingSpecularTextureId == null -> resolvedFaceMat.specularKhr

                specularMode == SpecularChannelMode.ALPHA_ONLY ->
                    pbr?.specularTextureTransform ?: resolvedFaceMat.specularKhr

                specularMode == SpecularChannelMode.RGB_ONLY ||
                    specularMode == SpecularChannelMode.PACKED_RGBA ->
                    pbr?.specularColorTextureTransform ?: resolvedFaceMat.specularKhr

                specularMode == SpecularChannelMode.SPLIT ->
                    if (pendingSpecularTextureId == specularColorId) {
                        pbr?.specularColorTextureTransform ?: resolvedFaceMat.specularKhr
                    } else {
                        pbr?.specularTextureTransform ?: resolvedFaceMat.specularKhr
                    }

                else -> resolvedFaceMat.specularKhr
            }
        val pendingTransmissionThicknessTextureId =
            if (effectiveTransSel.usingPackedRg) {
                null
            } else {
                transmissionId ?: thicknessId
            }
        val pendingTransmissionThicknessChannelMask =
            when {
                pendingTransmissionThicknessTextureId == null -> effectiveTransSel.channelMask

                transmissionId != null && thicknessId != null && transmissionId == thicknessId ->
                    TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS

                transmissionId != null -> TransmissionThicknessChannelMask.TRANSMISSION

                thicknessId != null -> TransmissionThicknessChannelMask.THICKNESS

                else -> TransmissionThicknessChannelMask.NONE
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
                    worldBoundingRadius = shadowRadius,
                    localSortCenterX = localSortCenterX,
                    localSortCenterY = localSortCenterY,
                    localSortCenterZ = localSortCenterZ,
                    dynamicLocalSortCenter = dynamicSortCenter,
                    castShadows = isRootRegion,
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
                    sheenColorR = resolvedFaceMat.sheenColorR,
                    sheenColorG = resolvedFaceMat.sheenColorG,
                    sheenColorB = resolvedFaceMat.sheenColorB,
                    sheenRoughnessFactor = resolvedFaceMat.sheenRoughnessFactor,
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
                    hasNormalMap = effectiveHasNormalMap,
                    hasMrMap = mrTex != null,
                    hasEmissiveMap = emissiveTex != null,
                    hasOcclusionMap = occlusionTex != null,
                    hasSpecularMap = effectiveSpecSel.texture != null,
                    hasTransmissionThicknessMap = effectiveTransSel.texture != null,
                    textureFlipY = glesTex?.isTopDown == true,
                    normalTexFlipY = effectiveNormalFlipY,
                    mrTexFlipY = mrTex?.isTopDown == true,
                    emissiveTexFlipY = emissiveTex?.isTopDown == true,
                    occlusionTexFlipY = occlusionTex?.isTopDown == true,
                    specularTexFlipY = effectiveSpecSel.texture?.isTopDown == true,
                    transmissionThicknessTexFlipY = effectiveTransSel.texture?.isTopDown == true,
                    textureIsSrgb = glesTex?.isSrgb == true,
                    emissiveTexIsSrgb = emissiveTex?.isSrgb == true,
                    specularTexIsSrgb = effectiveSpecSel.texture?.isSrgb == true,
                    specularChannelMask = effectiveSpecSel.channelMask,
                    pendingSpecularChannelMask = pendingSpecularChannelMask,
                    transmissionThicknessChannelMask = effectiveTransSel.channelMask,
                    pendingTransmissionThicknessChannelMask = pendingTransmissionThicknessChannelMask,
                    baseKhr = resolvedFaceMat.baseKhr,
                    normalKhr = resolvedFaceMat.normalKhr,
                    mrKhr = resolvedFaceMat.mrKhr,
                    emissiveKhr = resolvedFaceMat.emissiveKhr,
                    occlusionKhr = resolvedFaceMat.occlusionKhr,
                    specularKhr = pendingSpecularKhr,
                    transmissionKhr = if (effectiveTransSel.texture != null) effectiveTransSel.transmissionTransform else resolvedFaceMat.transmissionKhr,
                    thicknessKhr = if (effectiveTransSel.texture != null) effectiveTransSel.thicknessTransform else resolvedFaceMat.thicknessKhr,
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
        d.appliedShaderPath[i] = if (highlightFace) "gles_highlight_transparent" else GlesDrawListPlanner.resolveShaderPathLabel(drawItem)
        outItems += drawItem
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

            GlesTextureSlot.NORMAL -> tex.peekResident(
                id,
                colorSpace = TextureColorSpace.LINEAR,
                usage = TextureUsage.TANGENT_NORMAL,
                allowCompactRgb565 = false,
            )

            GlesTextureSlot.METALLIC_ROUGHNESS,
            GlesTextureSlot.OCCLUSION,
            GlesTextureSlot.TRANSMISSION_THICKNESS,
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
    worldPbrEnabled = pbrMaterialsEnabled,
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
    val ou = khr?.offsetU ?: 0f
    val ov = khr?.offsetV ?: 0f
    val su = khr?.scaleU ?: 1f
    val sv = khr?.scaleV ?: 1f
    if (drawShadowState.shouldUploadKhrXform(slot, xLoc, ou, ov, su, sv)) {
        GLES20.glUniform4f(xLoc, ou, ov, su, sv)
    }
    val rot = khr?.rotation ?: 0f
    if (drawShadowState.shouldUploadKhrRot(slot, rLoc, rot)) {
        if (rot != 0f) {
            GLES20.glUniform2f(rLoc, cos(rot), sin(rot))
        } else {
            GLES20.glUniform2f(rLoc, 1f, 0f)
        }
    }
}
