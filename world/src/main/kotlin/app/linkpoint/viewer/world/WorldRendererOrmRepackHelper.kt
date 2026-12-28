package app.linkpoint.viewer.world

import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.ProgressiveOrmSelection
import app.linkpoint.viewer.world.shared.canRepackOrm
import app.linkpoint.viewer.world.shared.resolveProgressiveOrm
import java.util.UUID

private fun ResolvedPbr.mrTransform(): TextureTransform = transforms[TextureSlot.METALLIC_ROUGHNESS] ?: TextureTransform()

private fun ResolvedPbr.occlusionTransform(): TextureTransform = transforms[TextureSlot.OCCLUSION] ?: TextureTransform()

/**
 * Resolves progressive ORM repacking for an extended PBR face that specifies a separate
 * `occlusionTexture` alongside `metallicRoughnessTexture` with a matching UV transform.
 *
 * When eligible, enqueues background CPU repacking (`R = occlusion.r`, `G = mr.g`, `B = mr.b`)
 * and uploads the cached linear `RGBA8` ORM texture on the render thread once ready. Returning
 * the repacked texture for both `mrTexture` and `occlusionTexture` causes
 * [LitMaterial.resolveOcclusionMode] to select [LitMaterial.OCCLUSION_MODE_PACKED_MR_R] with zero
 * extra fragment samplers.
 */
internal fun WorldRenderer.resolveOrmRepackForFace(
    pbr: ResolvedPbr?,
    wantsExtendedPbr: Boolean,
    mrId: UUID?,
    occlusionId: UUID?,
    mrTex: GpuTexture?,
    occlusionTex: GpuTexture?,
    secondaryTargetDim: Int,
): ProgressiveOrmSelection<GpuTexture> {
    val mrXform = pbr?.mrTransform() ?: TextureTransform()
    val occXform = pbr?.occlusionTransform() ?: TextureTransform()
    if (!RenderTierPolicy.forTier(deviceTier).allowExtendedPbr || !wantsExtendedPbr || pbr == null || mrId == null || occlusionId == null || mrId == occlusionId ||
        pbr.occlusionStrength <= 0f ||
        !canRepackOrm(mrXform, occXform)
    ) {
        return ProgressiveOrmSelection(
            mrTexture = mrTex,
            occlusionTexture = occlusionTex,
            occlusionTransform = occXform,
            usingPackedOrm = false,
            needsPacking = false,
        )
    }
    val key = OrmRepackKey(
        mrTextureId = mrId,
        occlusionTextureId = occlusionId,
        targetMaxDimension = secondaryTargetDim,
    )
    val packedCpu = ormRepackPackCache.getOrEnqueue(
        key = key,
        sharedTransform = mrXform,
        fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
        onReady = { forceSync = true },
    )
    val packedGpu = if (packedCpu != null) ormRepackGpuCache.getOrUpload(key, packedCpu) else null
    val packedGpuTex = packedGpu?.let {
        GpuTexture(
            texture = it.texture,
            hasAlpha = false,
            width = it.width,
            height = it.height,
        )
    }
    return resolveProgressiveOrm(
        mrTextureId = mrId,
        mrTransform = mrXform,
        occlusionTextureId = occlusionId,
        occlusionTransform = occXform,
        occlusionStrength = pbr.occlusionStrength,
        mrTexture = mrTex,
        occlusionTexture = occlusionTex,
        packedOrmTexture = packedGpuTex,
        packedTransform = packedGpu?.outputTransform,
    )
}

/**
 * Non-blocking peek counterpart to [resolveOrmRepackForFace] used after the texture-fetch phase
 * to bind an already-resident repacked ORM GPU texture without enqueuing new work.
 */
internal fun WorldRenderer.peekOrmRepackForFace(
    pbr: ResolvedPbr?,
    wantsExtendedPbr: Boolean,
    mrId: UUID?,
    occlusionId: UUID?,
    mrTex: GpuTexture?,
    occlusionTex: GpuTexture?,
    secondaryTargetDim: Int,
): ProgressiveOrmSelection<GpuTexture> {
    val mrXform = pbr?.mrTransform() ?: TextureTransform()
    val occXform = pbr?.occlusionTransform() ?: TextureTransform()
    if (!RenderTierPolicy.forTier(deviceTier).allowExtendedPbr || !wantsExtendedPbr || pbr == null || mrId == null || occlusionId == null || mrId == occlusionId ||
        pbr.occlusionStrength <= 0f ||
        !canRepackOrm(mrXform, occXform)
    ) {
        return ProgressiveOrmSelection(
            mrTexture = mrTex,
            occlusionTexture = occlusionTex,
            occlusionTransform = occXform,
            usingPackedOrm = false,
            needsPacking = false,
        )
    }
    val key = OrmRepackKey(
        mrTextureId = mrId,
        occlusionTextureId = occlusionId,
        targetMaxDimension = secondaryTargetDim,
    )
    val packedGpu = if (ormRepackGpuCacheLazy.isInitialized()) ormRepackGpuCache.peek(key) else null
    val packedGpuTex = packedGpu?.let {
        GpuTexture(
            texture = it.texture,
            hasAlpha = false,
            width = it.width,
            height = it.height,
        )
    }
    return resolveProgressiveOrm(
        mrTextureId = mrId,
        mrTransform = mrXform,
        occlusionTextureId = occlusionId,
        occlusionTransform = occXform,
        occlusionStrength = pbr.occlusionStrength,
        mrTexture = mrTex,
        occlusionTexture = occlusionTex,
        packedOrmTexture = packedGpuTex,
        packedTransform = packedGpu?.outputTransform,
    )
}

/**
 * True when an extended PBR face is eligible for ORM repacking (`mrId != occlusionId` with matching
 * UV transform and positive occlusion strength).
 */
internal fun isOrmRepackEligible(
    pbr: ResolvedPbr?,
    wantsExtendedPbr: Boolean,
    mrId: UUID?,
    occlusionId: UUID?,
    allowExtendedPbr: Boolean = true,
): Boolean = allowExtendedPbr &&
    wantsExtendedPbr &&
    pbr != null &&
    mrId != null &&
    occlusionId != null &&
    mrId != occlusionId &&
    pbr.occlusionStrength > 0f &&
    canRepackOrm(pbr.mrTransform(), pbr.occlusionTransform())

/**
 * Flushes cached ORM and split transmission/thickness repack entries when a runtime tier transition
 * disables extended PBR or screen-space refraction.
 */
internal fun flushDisabledRepackCachesForTierPolicy(
    tierPolicy: RenderTierPolicy,
    clearOrmPackCache: () -> Unit,
    clearOrmGpuCache: () -> Unit,
    clearRefractPackCache: () -> Unit,
    clearRefractGpuCache: () -> Unit,
) {
    if (!tierPolicy.allowExtendedPbr) {
        clearOrmPackCache()
        clearOrmGpuCache()
    }
    if (!tierPolicy.allowScreenSpaceRefraction) {
        clearRefractPackCache()
        clearRefractGpuCache()
    }
}
