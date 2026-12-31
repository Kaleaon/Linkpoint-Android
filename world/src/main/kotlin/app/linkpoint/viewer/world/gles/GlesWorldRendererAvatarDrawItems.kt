package app.linkpoint.viewer.world.gles

import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.AvatarSilhouetteBindingLogic
import app.linkpoint.viewer.world.isClassicAvatarSkinFace
import app.linkpoint.viewer.world.resolveRlvaClassicAvatarTextureId
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AvatarLoadPhase
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.TextureColorSpace
import java.util.UUID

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
    governorTier: AdaptiveFrameGovernor.BudgetTier,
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
