package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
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
    ) {
        with(host) {
            val inst = rm.getInstance(d.entity)
            if (o.isAvatar) {
                refreshAvatarTextures(d, o, inst, distMeters)
                return
            }
            if (sceneStore === session.scene && o.localId in waterHiddenLocalIds) {
                hideWaterPrimFaces(d, o, hud)
                return
            }
            refreshPrimTextures(d, o, hud, distMeters, sceneStore)
        }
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
