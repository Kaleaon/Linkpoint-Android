package app.linkpoint.viewer.world

import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.WorldRenderer.Companion.AVATAR_SILHOUETTE_FALLBACK
import app.linkpoint.viewer.world.shared.AvatarRevealSnapshot
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import app.linkpoint.viewer.world.shared.canPackTransmissionThicknessTransforms
import com.google.android.filament.Box
import com.google.android.filament.EntityManager
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import java.util.UUID

internal data class RefractPackingPlan(
    val needsPacked: Boolean,
    val expectedMask: Float,
)

/**
 * Resolves whether distinct transmission and thickness maps can be split-packed based on periodic
 * UV transform compatibility, along with the expected shader channel mask.
 */
internal fun resolveRefractPackingPlan(
    transmissionTransform: TextureTransform?,
    thicknessTransform: TextureTransform?,
    transmissionId: UUID?,
    thicknessId: UUID?,
): RefractPackingPlan {
    val refractTransformsPackable = if (transmissionTransform != null && thicknessTransform != null) {
        canPackTransmissionThicknessTransforms(transmissionTransform, thicknessTransform)
    } else {
        false
    }
    val refractNeedsPacked = transmissionId != null && thicknessId != null &&
        transmissionId != thicknessId && refractTransformsPackable
    val expectedRefractMask = when {
        transmissionId != null && thicknessId != null && (transmissionId == thicknessId || refractNeedsPacked) ->
            TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS

        transmissionId != null -> TransmissionThicknessChannelMask.TRANSMISSION

        thicknessId != null -> TransmissionThicknessChannelMask.THICKNESS

        else -> TransmissionThicknessChannelMask.NONE
    }
    return RefractPackingPlan(
        needsPacked = refractNeedsPacked,
        expectedMask = expectedRefractMask,
    )
}

internal fun WorldRendererMaterialTextureDelegate.obtainLoadingAvatarSilhouetteMaterial(
    avatarLocalId: Long,
    snap: AvatarRevealSnapshot,
): Pair<MaterialInstance, Boolean> {
    with(host) {
        val existing = loadingAvatarSilhouetteMaterials[avatarLocalId]
        if (existing != null) {
            if (existing.second) {
                materials.updateAvatarSilhouetteInstance(
                    mi = existing.first,
                    revealHeight = SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
                    lightweightMode = snap.useLightweightFallback,
                    normalOffset = 0f,
                    pulsePhase = snap.pulsePhase,
                )
                return existing
            }
            // Upgrade from fallback primBlend once optional avatar_silhouette finishes attaching.
            if (materials.avatarSilhouette != null) {
                val _ = loadingAvatarSilhouetteMaterials.remove(avatarLocalId)
            } else {
                return existing
            }
        }
        val custom = materials.createAvatarSilhouetteInstance(
            revealHeight = SharedAvatarRevealCoordinator.NO_CLIP_REVEAL_Z,
            lightweightMode = snap.useLightweightFallback,
            normalOffset = 0f,
            pulsePhase = snap.pulsePhase,
        )
        val created = if (custom != null) {
            custom to true
        } else {
            materials.face(AVATAR_SILHOUETTE_FALLBACK, null, blend = true, light = lighting) to false
        }
        loadingAvatarSilhouetteMaterials[avatarLocalId] = created
        return created
    }
}

internal fun WorldRendererMaterialTextureDelegate.syncAvatarSilhouetteOverlay(
    avatarLocalId: Long,
    d: Drawn,
    snap: AvatarRevealSnapshot,
) {
    with(host) {
        // A replacement body may reference a newly-created shared morph buffer.
        val previous = avatarSilhouetteOverlays[avatarLocalId]
        if (previous != null && previous.morphTargetBuffer !== d.morphTargetBuffer) {
            destroyAvatarSilhouetteOverlay(avatarLocalId)
        }
        val existing = avatarSilhouetteOverlays[avatarLocalId]
        val _ = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = d.faces.size,
            appliedHidden = d.appliedHidden,
            hasExistingOverlay = existing != null,
            existingHiddenMask = existing?.appliedHiddenMask,
            destroyExistingOverlay = {
                destroyAvatarSilhouetteOverlay(avatarLocalId)
            },
            updateExistingOverlay = {
                val overlay = existing ?: return@syncRevealOverlay
                if (overlay.ownsMaterialInstance) {
                    materials.updateAvatarSilhouetteInstance(
                        mi = overlay.materialInstance,
                        revealHeight = snap.revealWorldZ,
                        lightweightMode = snap.useLightweightFallback,
                        normalOffset = SharedAvatarRevealCoordinator.REVEAL_NORMAL_OFFSET_M,
                        pulsePhase = snap.pulsePhase,
                    )
                }
                syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId, d)
            },
            buildOverlay = { visibleFaceIndices, hiddenMaskSnapshot ->
                val customMi = materials.createAvatarSilhouetteInstance(
                    revealHeight = snap.revealWorldZ,
                    lightweightMode = snap.useLightweightFallback,
                    normalOffset = SharedAvatarRevealCoordinator.REVEAL_NORMAL_OFFSET_M,
                    pulsePhase = snap.pulsePhase,
                ) ?: return@syncRevealOverlay
                val entity = EntityManager.get().create()
                tm.create(entity)
                val b = RenderableManager.Builder(visibleFaceIndices.size)
                if (d.isGpuSkinned && d.boneCount > 0) {
                    b.skinning(d.boneCount)
                }
                val morphBuffer = d.morphTargetBuffer
                if (morphBuffer != null) {
                    b.morphing(morphBuffer)
                }
                for ((primIndex, faceIndex) in visibleFaceIndices.withIndex()) {
                    val f = d.faces[faceIndex]
                    b.geometry(primIndex, RenderableManager.PrimitiveType.TRIANGLES, f.vb, f.ib, f.indexOffset, f.indexCount)
                    b.material(primIndex, customMi)
                    if (morphBuffer != null) {
                        b.morphing(0, primIndex, resolveAvatarMorphVertexOffset(f.faceIndex, f.sharedBufferHandle != null))
                    }
                }
                b.boundingBox(Box(0f, 0f, 0f, 1.5f, 1.5f, 2.5f))
                    .priority(5)
                    .culling(true)
                    .castShadows(false)
                    .receiveShadows(false)
                b.build(engine, entity)
                scene.addEntity(entity)
                avatarSilhouetteOverlays[avatarLocalId] = AvatarSilhouetteOverlay(
                    entity = entity,
                    materialInstance = customMi,
                    ownsMaterialInstance = true,
                    isGpuSkinned = d.isGpuSkinned,
                    boneCount = d.boneCount,
                    appliedHiddenMask = hiddenMaskSnapshot,
                    morphTargetBuffer = morphBuffer,
                )
                syncAvatarSilhouetteOverlayTransformAndBones(avatarLocalId, d)
            },
        )
    }
}
