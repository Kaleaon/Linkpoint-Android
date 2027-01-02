package app.linkpoint.viewer.world.gles

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SecondaryMaterialMapResolution
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.canPackDiffuseTransmissionTransforms
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import app.linkpoint.viewer.world.shared.hasDisallowedTextureId
import app.linkpoint.viewer.world.shared.hasUnsupportedTransforms
import java.util.UUID

internal class GlesFaceTextureScratch {
    var isInvisibleTex: Boolean = false
    var effectiveTexId: UUID? = null
    var glesTex: GlesTexture? = null
    var normalTex: GlesTexture? = null
    var mrTex: GlesTexture? = null
    var emissiveTex: GlesTexture? = null
    var occlusionTex: GlesTexture? = null
    var specularTex: GlesTexture? = null
    var specularColorTex: GlesTexture? = null
    var transmissionTex: GlesTexture? = null
    var thicknessTex: GlesTexture? = null
    var clearcoatTex: GlesTexture? = null
    var clearcoatRoughnessTex: GlesTexture? = null
    var clearcoatNormalTex: GlesTexture? = null
    var sheenColorTex: GlesTexture? = null
    var sheenRoughnessTex: GlesTexture? = null
    var anisotropyTex: GlesTexture? = null
    var diffuseTransmissionTex: GlesTexture? = null
    var diffuseTransmissionColorTex: GlesTexture? = null
    var normalId: UUID? = null
    var mrId: UUID? = null
    var emissiveId: UUID? = null
    var occlusionId: UUID? = null
    var specularId: UUID? = null
    var specularColorId: UUID? = null
    var transmissionId: UUID? = null
    var thicknessId: UUID? = null
    var clearcoatId: UUID? = null
    var clearcoatRoughnessId: UUID? = null
    var clearcoatNormalId: UUID? = null
    var sheenColorId: UUID? = null
    var sheenRoughnessId: UUID? = null
    var anisotropyId: UUID? = null
    var diffuseTransmissionId: UUID? = null
    var diffuseTransmissionColorId: UUID? = null
    var specularMode: SpecularChannelMode = SpecularChannelMode.NONE
    var splitSpecKey: SplitSpecularKey? = null
    var splitSpecEntry: GlesSplitSpecularCache.Entry? = null
    var splitTransThickKey: SplitTransmissionThicknessKey? = null
    var splitTransThickEntry: GlesSplitTransmissionThicknessCache.Entry? = null
    var splitClearcoatKey: SplitClearcoatKey? = null
    var splitClearcoatEntry: GlesSplitClearcoatCache.Entry? = null
    var splitSheenKey: SplitSheenKey? = null
    var splitSheenEntry: GlesSplitSheenCache.Entry? = null
    var diffuseTransmissionPackKey: DiffuseTransmissionPackKey? = null
    var diffuseTransmissionPackEntry: GlesDiffuseTransmissionCache.Entry? = null

    fun clear() {
        isInvisibleTex = false
        effectiveTexId = null
        glesTex = null
        clearSecondary()
    }

    fun clearSecondary() {
        normalTex = null
        mrTex = null
        emissiveTex = null
        occlusionTex = null
        specularTex = null
        specularColorTex = null
        transmissionTex = null
        thicknessTex = null
        clearcoatTex = null
        clearcoatRoughnessTex = null
        clearcoatNormalTex = null
        sheenColorTex = null
        sheenRoughnessTex = null
        anisotropyTex = null
        diffuseTransmissionTex = null
        diffuseTransmissionColorTex = null
        normalId = null
        mrId = null
        emissiveId = null
        occlusionId = null
        specularId = null
        specularColorId = null
        transmissionId = null
        thicknessId = null
        clearcoatId = null
        clearcoatRoughnessId = null
        clearcoatNormalId = null
        sheenColorId = null
        sheenRoughnessId = null
        anisotropyId = null
        diffuseTransmissionId = null
        diffuseTransmissionColorId = null
        specularMode = SpecularChannelMode.NONE
        splitSpecKey = null
        splitSpecEntry = null
        splitTransThickKey = null
        splitTransThickEntry = null
        splitClearcoatKey = null
        splitClearcoatEntry = null
        splitSheenKey = null
        splitSheenEntry = null
        diffuseTransmissionPackKey = null
        diffuseTransmissionPackEntry = null
    }
}

private val faceTextureScratch: ThreadLocal<GlesFaceTextureScratch> =
    ThreadLocal.withInitial(::GlesFaceTextureScratch)

internal fun acquireGlesFaceTextureScratch(): GlesFaceTextureScratch = faceTextureScratch.get() ?: GlesFaceTextureScratch()

internal fun GlesWorldRenderer.clearFaceSecondaryAppliedIds(
    tex: GlesTextureCache,
    d: GlesDrawnObject,
    faceIndex: Int,
) {
    touchIfUnbound(tex, d.appliedNormalIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedMrIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedEmissiveIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedOcclusionIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedSpecularIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedSpecularColorIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedTransmissionIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedThicknessIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedClearcoatIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedClearcoatRoughnessIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedClearcoatNormalIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedSheenColorIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedSheenRoughnessIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedAnisotropyIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedDiffuseTransmissionIds[faceIndex], null)
    touchIfUnbound(tex, d.appliedDiffuseTransmissionColorIds[faceIndex], null)
    d.appliedNormalIds[faceIndex] = null
    d.appliedMrIds[faceIndex] = null
    d.appliedEmissiveIds[faceIndex] = null
    d.appliedOcclusionIds[faceIndex] = null
    d.appliedSpecularIds[faceIndex] = null
    d.appliedSpecularColorIds[faceIndex] = null
    d.appliedTransmissionIds[faceIndex] = null
    d.appliedThicknessIds[faceIndex] = null
    d.appliedClearcoatIds[faceIndex] = null
    d.appliedClearcoatRoughnessIds[faceIndex] = null
    d.appliedClearcoatNormalIds[faceIndex] = null
    d.appliedSheenColorIds[faceIndex] = null
    d.appliedSheenRoughnessIds[faceIndex] = null
    d.appliedAnisotropyIds[faceIndex] = null
    d.appliedDiffuseTransmissionIds[faceIndex] = null
    d.appliedDiffuseTransmissionColorIds[faceIndex] = null
}

private fun GlesWorldRenderer.resolveAndBindFaceSecondaryTextureIds(
    tex: GlesTextureCache,
    d: GlesDrawnObject,
    faceIndex: Int,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
    mediaId: UUID?,
    ownerAv: SimObject?,
    ownerAppState: AvatarAppearanceState?,
    ownerBomOverride: ((Int) -> UUID?)?,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    es3Pipeline: Boolean,
    isJelly: Boolean,
    allowExtendedPbrMaps: Boolean,
    state: GlesFaceTextureScratch,
) {
    val normalId =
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
    val mrId =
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
    val occlusionId =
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
    val specularId =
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
    val specularColorId =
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
    val specularMode =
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
    var emissiveId: UUID? = null
    var transmissionId: UUID? = null
    var thicknessId: UUID? = null
    var clearcoatId: UUID? = null
    var clearcoatRoughnessId: UUID? = null
    var clearcoatNormalId: UUID? = null
    var sheenColorId: UUID? = null
    var sheenRoughnessId: UUID? = null
    var anisotropyId: UUID? = null
    var diffuseTransmissionId: UUID? = null
    var diffuseTransmissionColorId: UUID? = null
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
            if (isGlesRefractionMapsAllowedForFace(pbr = pbr, budget = budget)) {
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
            if (allowExtendedPbrMaps) {
                val extTextures = resolveGlesExtendedPbrTextures(
                    isEs3 = es3Pipeline,
                    isJelly = isJelly,
                    pbr = pbr,
                    allowClearcoatSheen = allowExtendedPbrMaps,
                    hasOwnerAvatar = ownerAv != null,
                    ownerAppearance = ownerAppState,
                    ownerAvatarTextures = ownerAv?.textures,
                    localBomOverride = ownerBomOverride,
                )
                clearcoatId = extTextures.clearcoatTextureId
                clearcoatRoughnessId = extTextures.clearcoatRoughnessTextureId
                clearcoatNormalId = extTextures.clearcoatNormalTextureId
                sheenColorId = extTextures.sheenColorTextureId
                sheenRoughnessId = extTextures.sheenRoughnessTextureId
                anisotropyId = extTextures.anisotropyTextureId
                if (pbr.diffuseTransmissionFactor.isFinite() &&
                    pbr.diffuseTransmissionFactor > 0f &&
                    sheenColorId == null &&
                    sheenRoughnessId == null
                ) {
                    diffuseTransmissionId = extTextures.diffuseTransmissionTextureId
                    diffuseTransmissionColorId = extTextures.diffuseTransmissionColorTextureId
                }
            }
        }
    }
    state.normalId = normalId
    state.mrId = mrId
    state.emissiveId = emissiveId
    state.occlusionId = occlusionId
    state.specularId = specularId
    state.specularColorId = specularColorId
    state.transmissionId = transmissionId
    state.thicknessId = thicknessId
    state.clearcoatId = clearcoatId
    state.clearcoatRoughnessId = clearcoatRoughnessId
    state.clearcoatNormalId = clearcoatNormalId
    state.sheenColorId = sheenColorId
    state.sheenRoughnessId = sheenRoughnessId
    state.anisotropyId = anisotropyId
    state.diffuseTransmissionId = diffuseTransmissionId
    state.diffuseTransmissionColorId = diffuseTransmissionColorId
    state.specularMode = specularMode

    touchIfUnbound(tex, d.appliedNormalIds[faceIndex], normalId)
    touchIfUnbound(tex, d.appliedMrIds[faceIndex], mrId)
    touchIfUnbound(tex, d.appliedEmissiveIds[faceIndex], emissiveId)
    touchIfUnbound(tex, d.appliedOcclusionIds[faceIndex], occlusionId)
    touchIfUnbound(tex, d.appliedSpecularIds[faceIndex], specularId)
    touchIfUnbound(tex, d.appliedSpecularColorIds[faceIndex], specularColorId)
    touchIfUnbound(tex, d.appliedTransmissionIds[faceIndex], transmissionId)
    touchIfUnbound(tex, d.appliedThicknessIds[faceIndex], thicknessId)
    touchIfUnbound(tex, d.appliedClearcoatIds[faceIndex], clearcoatId)
    touchIfUnbound(tex, d.appliedClearcoatRoughnessIds[faceIndex], clearcoatRoughnessId)
    touchIfUnbound(tex, d.appliedClearcoatNormalIds[faceIndex], clearcoatNormalId)
    touchIfUnbound(tex, d.appliedSheenColorIds[faceIndex], sheenColorId)
    touchIfUnbound(tex, d.appliedSheenRoughnessIds[faceIndex], sheenRoughnessId)
    touchIfUnbound(tex, d.appliedAnisotropyIds[faceIndex], anisotropyId)
    touchIfUnbound(tex, d.appliedDiffuseTransmissionIds[faceIndex], diffuseTransmissionId)
    touchIfUnbound(tex, d.appliedDiffuseTransmissionColorIds[faceIndex], diffuseTransmissionColorId)
    d.appliedNormalIds[faceIndex] = normalId
    d.appliedMrIds[faceIndex] = mrId
    d.appliedEmissiveIds[faceIndex] = emissiveId
    d.appliedOcclusionIds[faceIndex] = occlusionId
    d.appliedSpecularIds[faceIndex] = specularId
    d.appliedSpecularColorIds[faceIndex] = specularColorId
    d.appliedTransmissionIds[faceIndex] = transmissionId
    d.appliedThicknessIds[faceIndex] = thicknessId
    d.appliedClearcoatIds[faceIndex] = clearcoatId
    d.appliedClearcoatRoughnessIds[faceIndex] = clearcoatRoughnessId
    d.appliedClearcoatNormalIds[faceIndex] = clearcoatNormalId
    d.appliedSheenColorIds[faceIndex] = sheenColorId
    d.appliedSheenRoughnessIds[faceIndex] = sheenRoughnessId
    d.appliedAnisotropyIds[faceIndex] = anisotropyId
    d.appliedDiffuseTransmissionIds[faceIndex] = diffuseTransmissionId
    d.appliedDiffuseTransmissionColorIds[faceIndex] = diffuseTransmissionColorId
}

internal fun GlesWorldRenderer.resolveAndFetchFaceSecondaryTextures(
    tex: GlesTextureCache,
    d: GlesDrawnObject,
    faceIndex: Int,
    objectKey: RegionObjectKey,
    pbr: ResolvedPbr?,
    legacyMat: LegacyMaterial?,
    mediaId: UUID?,
    ownerAv: SimObject?,
    ownerAppState: AvatarAppearanceState?,
    ownerBomOverride: ((Int) -> UUID?)?,
    budget: AdaptiveFrameGovernor.BudgetSnapshot,
    secondaryPolicy: SecondaryMaterialMapResolution,
    shadowOnly: Boolean,
    es3Pipeline: Boolean,
    isJelly: Boolean,
    rlvaSuppressesSecondary: Boolean,
    allowExtendedPbrMaps: Boolean,
    targetDim: Int,
    prioTier: Int,
    distSq: Float,
    highPrioTex: Boolean,
    state: GlesFaceTextureScratch,
): Boolean {
    state.clearSecondary()
    if (shadowOnly || !es3Pipeline || isJelly || !secondaryPolicy.allowSecondaryMaps || rlvaSuppressesSecondary) {
        clearFaceSecondaryAppliedIds(tex, d, faceIndex)
        return false
    }

    var anyPendingTextures = false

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

    resolveAndBindFaceSecondaryTextureIds(
        tex = tex,
        d = d,
        faceIndex = faceIndex,
        pbr = pbr,
        legacyMat = legacyMat,
        mediaId = mediaId,
        ownerAv = ownerAv,
        ownerAppState = ownerAppState,
        ownerBomOverride = ownerBomOverride,
        budget = budget,
        es3Pipeline = es3Pipeline,
        isJelly = isJelly,
        allowExtendedPbrMaps = allowExtendedPbrMaps,
        state = state,
    )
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

    val secTargetDim = secondaryPolicy.targetMaxDimension
    state.normalTex =
        loadSlotTexture(
            normalId,
            allowCompactRgb565 = false,
            slotTargetDim = secTargetDim,
            usage = TextureUsage.TANGENT_NORMAL,
        )
    state.mrTex = loadSlotTexture(mrId, allowCompactRgb565 = false, slotTargetDim = secTargetDim)
    state.occlusionTex =
        if (occlusionId != null && occlusionId == mrId) {
            state.mrTex
        } else {
            loadSlotTexture(
                occlusionId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.LINEAR,
            )
        }
    state.emissiveTex = loadSlotTexture(
        emissiveId,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.SRGB,
        slotMediaId = mediaId,
    )
    state.specularTex = loadSlotTexture(
        specularId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.SRGB,
        slotMediaId = mediaId,
    )
    state.specularColorTex =
        if (specularColorId != null && specularColorId == specularId) {
            state.specularTex
        } else {
            loadSlotTexture(
                specularColorId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.SRGB,
                slotMediaId = mediaId,
            )
        }
    state.transmissionTex =
        loadSlotTexture(
            transmissionId,
            allowCompactRgb565 = false,
            slotTargetDim = secTargetDim,
            colorSpace = TextureColorSpace.LINEAR,
        )
    state.thicknessTex =
        if (thicknessId != null && thicknessId == transmissionId) {
            state.transmissionTex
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
        state.splitSpecKey = key
        val packedCpu = splitSpecularPackCache.getOrEnqueue(
            key = key,
            fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
        )
        if (packedCpu != null) {
            state.splitSpecEntry = splitSpecularGpuCache.getOrUpload(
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
            state.splitTransThickKey = key
            val packedCpu = splitTransmissionThicknessPackCache.getOrEnqueue(
                key = key,
                fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
            )
            if (packedCpu != null) {
                state.splitTransThickEntry = splitTransmissionThicknessGpuCache.getOrUpload(
                    key = key,
                    packed = packedCpu,
                )
            }
        }
    }
    state.clearcoatTex = loadSlotTexture(
        clearcoatId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.LINEAR,
    )
    state.clearcoatRoughnessTex =
        if (clearcoatRoughnessId != null && clearcoatRoughnessId == clearcoatId) {
            state.clearcoatTex
        } else {
            loadSlotTexture(
                clearcoatRoughnessId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.LINEAR,
            )
        }
    state.clearcoatNormalTex = loadSlotTexture(
        clearcoatNormalId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        usage = TextureUsage.TANGENT_NORMAL,
    )
    state.sheenColorTex = loadSlotTexture(
        sheenColorId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.SRGB,
    )
    state.sheenRoughnessTex =
        if (sheenRoughnessId != null && sheenRoughnessId == sheenColorId) {
            state.sheenColorTex
        } else {
            loadSlotTexture(
                sheenRoughnessId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.SRGB,
            )
        }
    state.anisotropyTex = loadSlotTexture(
        anisotropyId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.LINEAR,
    )
    state.diffuseTransmissionColorTex = loadSlotTexture(
        diffuseTransmissionColorId,
        allowCompactRgb565 = false,
        slotTargetDim = secTargetDim,
        colorSpace = TextureColorSpace.SRGB,
    )
    state.diffuseTransmissionTex =
        if (diffuseTransmissionId != null && diffuseTransmissionId == diffuseTransmissionColorId) {
            state.diffuseTransmissionColorTex
        } else {
            loadSlotTexture(
                diffuseTransmissionId,
                allowCompactRgb565 = false,
                slotTargetDim = secTargetDim,
                colorSpace = TextureColorSpace.LINEAR,
            )
        }
    val clearcoatTransform = pbr?.transforms?.get(TextureSlot.CLEARCOAT) ?: TextureTransform()
    val clearcoatRoughnessTransform = pbr?.transforms?.get(TextureSlot.CLEARCOAT_ROUGHNESS) ?: TextureTransform()
    if (pbr != null &&
        clearcoatId != null &&
        clearcoatRoughnessId != null &&
        (clearcoatId != clearcoatRoughnessId || clearcoatTransform != clearcoatRoughnessTransform)
    ) {
        val ccKey = SplitClearcoatKey(
            clearcoatTextureId = clearcoatId,
            clearcoatTransform = clearcoatTransform,
            clearcoatRoughnessTextureId = clearcoatRoughnessId,
            clearcoatRoughnessTransform = clearcoatRoughnessTransform,
            targetMaxDimension = secTargetDim,
        )
        state.splitClearcoatKey = ccKey
        val packedCc = splitClearcoatPackCache.getOrEnqueue(
            key = ccKey,
            fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
        )
        if (packedCc != null) {
            state.splitClearcoatEntry = splitClearcoatGpuCache.getOrUpload(
                key = ccKey,
                packed = packedCc,
            )
        }
    }
    val sheenColorTransform = pbr?.transforms?.get(TextureSlot.SHEEN_COLOR) ?: TextureTransform()
    val sheenRoughnessTransform = pbr?.transforms?.get(TextureSlot.SHEEN_ROUGHNESS) ?: TextureTransform()
    if (pbr != null &&
        sheenColorId != null &&
        sheenRoughnessId != null &&
        (sheenColorId != sheenRoughnessId || sheenColorTransform != sheenRoughnessTransform)
    ) {
        val shKey = SplitSheenKey(
            sheenColorTextureId = sheenColorId,
            sheenColorTransform = sheenColorTransform,
            sheenRoughnessTextureId = sheenRoughnessId,
            sheenRoughnessTransform = sheenRoughnessTransform,
            targetMaxDimension = secTargetDim,
        )
        state.splitSheenKey = shKey
        val packedSh = splitSheenPackCache.getOrEnqueue(
            key = shKey,
            fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
        )
        if (packedSh != null) {
            state.splitSheenEntry = splitSheenGpuCache.getOrUpload(
                key = shKey,
                packed = packedSh,
                useSrgbInternalFormat = es3Pipeline,
            )
        }
    }
    val dtTransform = pbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION) ?: TextureTransform()
    val dtColorTransform = pbr?.transforms?.get(TextureSlot.DIFFUSE_TRANSMISSION_COLOR) ?: TextureTransform()
    if (pbr != null &&
        sheenColorId == null &&
        sheenRoughnessId == null &&
        diffuseTransmissionId != null &&
        diffuseTransmissionColorId != null &&
        (diffuseTransmissionId != diffuseTransmissionColorId || dtTransform != dtColorTransform) &&
        canPackDiffuseTransmissionTransforms(
            colorTransform = dtColorTransform,
            factorTransform = dtTransform,
        )
    ) {
        val dtKey = DiffuseTransmissionPackKey(
            diffuseTransmissionColorTextureId = diffuseTransmissionColorId,
            diffuseTransmissionColorTransform = dtColorTransform,
            diffuseTransmissionTextureId = diffuseTransmissionId,
            diffuseTransmissionTransform = dtTransform,
            targetMaxDimension = secTargetDim,
        )
        state.diffuseTransmissionPackKey = dtKey
        val packedDt = diffuseTransmissionPackCache.getOrEnqueue(
            key = dtKey,
            fetchUncompressed = { id, dim -> textureFetcher.awaitTexture(id, dim) },
        )
        if (packedDt != null) {
            state.diffuseTransmissionPackEntry = diffuseTransmissionGpuCache.getOrUpload(
                key = dtKey,
                packed = packedDt,
                useSrgbInternalFormat = es3Pipeline,
            )
        }
    }
    return anyPendingTextures
}

internal inline fun rePeekResidentFaceTexturesOnEpochChange(
    currentEpoch: Long,
    destroyEpochBeforeFace: Long,
    tex: GlesTextureCache,
    state: GlesFaceTextureScratch,
    splitSpecularGpuCache: GlesSplitSpecularCache? = null,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache? = null,
    splitClearcoatGpuCache: GlesSplitClearcoatCache? = null,
    splitSheenGpuCache: GlesSplitSheenCache? = null,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache? = null,
    onInvalidated: () -> Unit,
): Boolean {
    if (currentEpoch == destroyEpochBeforeFace) return false
    val hadDiffuse = state.glesTex != null
    val hadNormal = state.normalTex != null
    val hadMr = state.mrTex != null
    val hadEmissive = state.emissiveTex != null
    val hadOcclusion = state.occlusionTex != null
    val hadSpecular = state.specularTex != null
    val hadSpecularColor = state.specularColorTex != null
    val hadTransmission = state.transmissionTex != null
    val hadThickness = state.thicknessTex != null
    val hadClearcoat = state.clearcoatTex != null
    val hadClearcoatRoughness = state.clearcoatRoughnessTex != null
    val hadClearcoatNormal = state.clearcoatNormalTex != null
    val hadSheenColor = state.sheenColorTex != null
    val hadSheenRoughness = state.sheenRoughnessTex != null
    val hadAnisotropy = state.anisotropyTex != null
    val hadDiffuseTransmission = state.diffuseTransmissionTex != null
    val hadDiffuseTransmissionColor = state.diffuseTransmissionColorTex != null
    val hadSplitSpec = state.splitSpecEntry != null
    val hadSplitTransThick = state.splitTransThickEntry != null
    val hadSplitClearcoat = state.splitClearcoatEntry != null
    val hadSplitSheen = state.splitSheenEntry != null
    val hadDiffuseTransmissionPack = state.diffuseTransmissionPackEntry != null

    state.glesTex =
        if (state.isInvisibleTex) {
            null
        } else {
            state.effectiveTexId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
        }
    state.normalTex = state.normalId?.let {
        tex.peekResident(
            it,
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.TANGENT_NORMAL,
            allowCompactRgb565 = false,
        )
    }
    state.mrTex = state.mrId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
    state.occlusionTex = state.occlusionId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false) }
    state.emissiveTex = state.emissiveId?.let { tex.peekResident(it, colorSpace = TextureColorSpace.SRGB) }
    state.specularTex = state.specularId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    }
    val specularColorId = state.specularColorId
    state.specularColorTex =
        when {
            specularColorId == null -> null
            specularColorId == state.specularId -> state.specularTex
            else -> tex.peekResident(specularColorId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
        }
    state.transmissionTex = state.transmissionId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val thicknessId = state.thicknessId
    state.thicknessTex =
        when {
            thicknessId == null -> null
            thicknessId == state.transmissionId -> state.transmissionTex
            else -> tex.peekResident(thicknessId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    state.clearcoatTex = state.clearcoatId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val clearcoatRoughnessId = state.clearcoatRoughnessId
    state.clearcoatRoughnessTex =
        when {
            clearcoatRoughnessId == null -> null
            clearcoatRoughnessId == state.clearcoatId -> state.clearcoatTex
            else -> tex.peekResident(clearcoatRoughnessId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    state.clearcoatNormalTex = state.clearcoatNormalId?.let {
        tex.peekResident(
            it,
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.TANGENT_NORMAL,
            allowCompactRgb565 = false,
        )
    }
    state.sheenColorTex = state.sheenColorId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    }
    val sheenRoughnessId = state.sheenRoughnessId
    state.sheenRoughnessTex =
        when {
            sheenRoughnessId == null -> null
            sheenRoughnessId == state.sheenColorId -> state.sheenColorTex
            else -> tex.peekResident(sheenRoughnessId, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
        }
    state.anisotropyTex = state.anisotropyId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    state.diffuseTransmissionColorTex = state.diffuseTransmissionColorId?.let {
        tex.peekResident(it, colorSpace = TextureColorSpace.SRGB, allowCompactRgb565 = false)
    }
    val diffuseTransmissionId = state.diffuseTransmissionId
    state.diffuseTransmissionTex =
        when {
            diffuseTransmissionId == null -> null
            diffuseTransmissionId == state.diffuseTransmissionColorId -> state.diffuseTransmissionColorTex
            else -> tex.peekResident(diffuseTransmissionId, colorSpace = TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    if (splitSpecularGpuCache != null) {
        state.splitSpecEntry = state.splitSpecKey?.let { splitSpecularGpuCache.peek(it) }
    }
    if (splitTransmissionThicknessGpuCache != null) {
        state.splitTransThickEntry = state.splitTransThickKey?.let { splitTransmissionThicknessGpuCache.peek(it) }
    }
    if (splitClearcoatGpuCache != null) {
        state.splitClearcoatEntry = state.splitClearcoatKey?.let { splitClearcoatGpuCache.peek(it) }
    }
    if (splitSheenGpuCache != null) {
        state.splitSheenEntry = state.splitSheenKey?.let { splitSheenGpuCache.peek(it) }
    }
    if (diffuseTransmissionGpuCache != null) {
        state.diffuseTransmissionPackEntry =
            state.diffuseTransmissionPackKey?.let { diffuseTransmissionGpuCache.peek(it) }
    }
    if ((hadDiffuse && state.glesTex == null) ||
        (hadNormal && state.normalTex == null) ||
        (hadMr && state.mrTex == null) ||
        (hadOcclusion && state.occlusionTex == null) ||
        (hadEmissive && state.emissiveTex == null) ||
        (hadSpecular && state.specularTex == null) ||
        (hadSpecularColor && state.specularColorTex == null) ||
        (hadTransmission && state.transmissionTex == null) ||
        (hadThickness && state.thicknessTex == null) ||
        (hadClearcoat && state.clearcoatTex == null) ||
        (hadClearcoatRoughness && state.clearcoatRoughnessTex == null) ||
        (hadClearcoatNormal && state.clearcoatNormalTex == null) ||
        (hadSheenColor && state.sheenColorTex == null) ||
        (hadSheenRoughness && state.sheenRoughnessTex == null) ||
        (hadAnisotropy && state.anisotropyTex == null) ||
        (hadDiffuseTransmission && state.diffuseTransmissionTex == null) ||
        (hadDiffuseTransmissionColor && state.diffuseTransmissionColorTex == null) ||
        (hadSplitSpec && state.splitSpecEntry == null) ||
        (hadSplitTransThick && state.splitTransThickEntry == null) ||
        (hadSplitClearcoat && state.splitClearcoatEntry == null) ||
        (hadSplitSheen && state.splitSheenEntry == null) ||
        (hadDiffuseTransmissionPack && state.diffuseTransmissionPackEntry == null)
    ) {
        onInvalidated()
        return true
    }
    return false
}

internal fun GlesWorldRenderer.rePeekFaceTexturesIfEpochChanged(
    destroyEpochBeforeFace: Long,
    tex: GlesTextureCache,
    state: GlesFaceTextureScratch,
): Boolean = rePeekResidentFaceTexturesOnEpochChange(
    currentEpoch = textureDestroyEpoch,
    destroyEpochBeforeFace = destroyEpochBeforeFace,
    tex = tex,
    state = state,
    splitSpecularGpuCache = splitSpecularGpuCache,
    splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
    splitClearcoatGpuCache = splitClearcoatGpuCache,
    splitSheenGpuCache = splitSheenGpuCache,
    diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
    onInvalidated = { retainedDrawCache.invalidate() },
)
