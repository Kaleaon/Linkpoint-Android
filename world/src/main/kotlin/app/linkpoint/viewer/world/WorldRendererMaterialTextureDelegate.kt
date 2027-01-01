package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedTextureDependencyIndex
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.defaultTextureUsage
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import java.util.UUID

internal class WorldRendererMaterialTextureDelegate(
    internal val host: WorldRenderer,
) {
    fun refreshTextures(
        d: Drawn,
        o: SimObject,
        hud: Boolean = false,
        distMeters: Float = 0f,
        sceneStore: SceneStore = host.session.scene,
        regionHandle: Long = 0L,
    ) {
        with(host) {
            val inst = rm.getInstance(d.entity)
            if (o.isAvatar) {
                refreshAvatarTextures(d, o, inst, distMeters)
                if (!hud) {
                    syncDrawnTextureDependencies(RegionObjectKey(regionHandle, o.localId), d)
                }
                return
            }
            if (sceneStore === session.scene && o.localId in waterHiddenLocalIds) {
                hideWaterPrimFaces(d, o, hud)
                if (!hud) {
                    syncDrawnTextureDependencies(RegionObjectKey(regionHandle, o.localId), d)
                }
                return
            }
            refreshPrimTextures(d, o, hud, distMeters, sceneStore)
            if (!hud) {
                syncDrawnTextureDependencies(RegionObjectKey(regionHandle, o.localId), d)
            }
        }
    }

    internal fun syncDrawnTextureDependencies(
        key: RegionObjectKey,
        d: Drawn,
    ) {
        indexDrawnFaceTextureDependencies(
            index = host.textureDependencyIndex,
            key = key,
            applied = d.applied,
            appliedNormal = d.appliedNormal,
            appliedLuminanceBump = d.appliedLuminanceBump,
            appliedMr = d.appliedMr,
            appliedOcclusion = d.appliedOcclusion,
            appliedEmissive = d.appliedEmissive,
            appliedSpecular = d.appliedSpecular,
            appliedSpecularColor = d.appliedSpecularColor,
            appliedClearcoat = d.appliedClearcoat,
            appliedClearcoatRoughness = d.appliedClearcoatRoughness,
            appliedClearcoatNormal = d.appliedClearcoatNormal,
            appliedSheen = d.appliedSheen,
            appliedSheenRoughness = d.appliedSheenRoughness,
            appliedAnisotropy = d.appliedAnisotropy,
            appliedIridescence = d.appliedIridescence,
            appliedIridescenceThickness = d.appliedIridescenceThickness,
            appliedDiffuseTransmission = d.appliedDiffuseTransmission,
            appliedDiffuseTransmissionColor = d.appliedDiffuseTransmissionColor,
            appliedTransmission = d.appliedTransmission,
            appliedThickness = d.appliedThickness,
            desiredBase = d.desiredBase,
            desiredNormal = d.desiredNormal,
            desiredMr = d.desiredMr,
            desiredOcclusion = d.desiredOcclusion,
            desiredEmissive = d.desiredEmissive,
            desiredSpecular = d.desiredSpecular,
            pendingExtendedTextures = d.pendingExtendedTextures,
        )
    }

    internal fun applyRefreshedFaceMaterial(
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

    internal fun fetchBaseFaceTexture(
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

    internal fun destroyAvatarSilhouetteResources(avatarLocalId: Long) = destroyAvatarSilhouetteResourcesImpl(avatarLocalId)

    internal fun touchIfUnbound(previous: UUID?, next: UUID?) {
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
            for (id in d.appliedClearcoatRoughness) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedClearcoatNormal) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedSheen) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedSheenRoughness) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedAnisotropy) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedIridescence) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedIridescenceThickness) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedDiffuseTransmission) if (id != null) gpuTextures.touch(id)
            for (id in d.appliedDiffuseTransmissionColor) if (id != null) gpuTextures.touch(id)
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

/**
 * Replaces the indexed texture dependencies for [key] with all non-null applied, desired,
 * and pending extended PBR texture UUIDs on a Filament `Drawn` object so both initial binds
 * and preview-to-full mipmap upgrades trigger `refreshTextures`.
 */
internal fun indexDrawnFaceTextureDependencies(
    index: SharedTextureDependencyIndex,
    key: RegionObjectKey,
    applied: Array<UUID?>,
    appliedNormal: Array<UUID?> = emptyArray(),
    appliedLuminanceBump: Array<UUID?> = emptyArray(),
    appliedMr: Array<UUID?> = emptyArray(),
    appliedOcclusion: Array<UUID?> = emptyArray(),
    appliedEmissive: Array<UUID?> = emptyArray(),
    appliedSpecular: Array<UUID?> = emptyArray(),
    appliedSpecularColor: Array<UUID?> = emptyArray(),
    appliedClearcoat: Array<UUID?> = emptyArray(),
    appliedClearcoatRoughness: Array<UUID?> = emptyArray(),
    appliedClearcoatNormal: Array<UUID?> = emptyArray(),
    appliedSheen: Array<UUID?> = emptyArray(),
    appliedSheenRoughness: Array<UUID?> = emptyArray(),
    appliedAnisotropy: Array<UUID?> = emptyArray(),
    appliedIridescence: Array<UUID?> = emptyArray(),
    appliedIridescenceThickness: Array<UUID?> = emptyArray(),
    appliedDiffuseTransmission: Array<UUID?> = emptyArray(),
    appliedDiffuseTransmissionColor: Array<UUID?> = emptyArray(),
    appliedTransmission: Array<UUID?> = emptyArray(),
    appliedThickness: Array<UUID?> = emptyArray(),
    desiredBase: Array<UUID?> = emptyArray(),
    desiredNormal: Array<UUID?> = emptyArray(),
    desiredMr: Array<UUID?> = emptyArray(),
    desiredOcclusion: Array<UUID?> = emptyArray(),
    desiredEmissive: Array<UUID?> = emptyArray(),
    desiredSpecular: Array<UUID?> = emptyArray(),
    pendingExtendedTextures: Set<UUID>? = null,
) {
    index.clearObject(key)
    index.recordAll(applied, key)
    index.recordAll(appliedNormal, key)
    index.recordAll(appliedLuminanceBump, key)
    index.recordAll(appliedMr, key)
    index.recordAll(appliedOcclusion, key)
    index.recordAll(appliedEmissive, key)
    index.recordAll(appliedSpecular, key)
    index.recordAll(appliedSpecularColor, key)
    index.recordAll(appliedClearcoat, key)
    index.recordAll(appliedClearcoatRoughness, key)
    index.recordAll(appliedClearcoatNormal, key)
    index.recordAll(appliedSheen, key)
    index.recordAll(appliedSheenRoughness, key)
    index.recordAll(appliedAnisotropy, key)
    index.recordAll(appliedIridescence, key)
    index.recordAll(appliedIridescenceThickness, key)
    index.recordAll(appliedDiffuseTransmission, key)
    index.recordAll(appliedDiffuseTransmissionColor, key)
    index.recordAll(appliedTransmission, key)
    index.recordAll(appliedThickness, key)
    index.recordAll(desiredBase, key)
    index.recordAll(desiredNormal, key)
    index.recordAll(desiredMr, key)
    index.recordAll(desiredOcclusion, key)
    index.recordAll(desiredEmissive, key)
    index.recordAll(desiredSpecular, key)
    index.recordAll(pendingExtendedTextures, key)
}
