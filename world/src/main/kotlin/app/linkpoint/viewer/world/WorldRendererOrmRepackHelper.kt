package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.ProgressiveOrmSelection
import app.linkpoint.viewer.world.shared.resolveProgressiveOrm
import java.util.UUID

private fun ResolvedPbr.mrTransform(): TextureTransform = transforms[TextureSlot.METALLIC_ROUGHNESS] ?: TextureTransform()

private fun ResolvedPbr.occlusionTransform(): TextureTransform = transforms[TextureSlot.OCCLUSION] ?: TextureTransform()

/**
 * Resolves progressive ORM repacking for an extended PBR face that specifies an `occlusionTexture`
 * (either standalone with `mrId == null`, alongside a distinct `metallicRoughnessTexture`, or sharing
 * the same texture UUID with a different `KHR_texture_transform`).
 *
 * When eligible, enqueues background CPU repacking (`R = occlusion.r`, `G = mr.g` or `255`,
 * `B = mr.b` or `255`) and uploads the cached linear `RGBA8` ORM texture on the render thread once
 * ready. Returning the repacked texture for both `mrTexture` and `occlusionTexture` with matching
 * `occlusionTransform` causes [LitMaterial.resolveOcclusionMode] to select
 * [LitMaterial.OCCLUSION_MODE_PACKED_ORM] with zero extra fragment samplers.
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
    val allowExtendedPbr = RenderTierPolicy.forTier(deviceTier).allowExtendedPbr
    if (!isOrmRepackEligible(pbr, wantsExtendedPbr, mrId, occlusionId, allowExtendedPbr) || pbr == null || occlusionId == null) {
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
        mrTransform = if (mrId != null) mrXform else TextureTransform(),
        occlusionTransform = occXform,
    )
    val packedCpu = ormRepackPackCache.getOrEnqueue(
        key = key,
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
): ProgressiveOrmSelection<GpuTexture> = peekOrmRepackSelection(
    pbr = pbr,
    wantsExtendedPbr = wantsExtendedPbr,
    mrId = mrId,
    occlusionId = occlusionId,
    mrTex = mrTex,
    occlusionTex = occlusionTex,
    secondaryTargetDim = secondaryTargetDim,
    allowExtendedPbr = RenderTierPolicy.forTier(deviceTier).allowExtendedPbr,
) { key ->
    if (!ormRepackGpuCacheLazy.isInitialized()) return@peekOrmRepackSelection null
    val packedGpu = ormRepackGpuCache.peek(key) ?: return@peekOrmRepackSelection null
    GpuTexture(
        texture = packedGpu.texture,
        hasAlpha = false,
        width = packedGpu.width,
        height = packedGpu.height,
    ) to packedGpu.outputTransform
}

/**
 * Pure-Kotlin seam for [peekOrmRepackForFace]: resolves a resident ORM repack selection without
 * enqueuing work or falling back to evicted GPU handles.
 */
internal fun <T> peekOrmRepackSelection(
    pbr: ResolvedPbr?,
    wantsExtendedPbr: Boolean,
    mrId: UUID?,
    occlusionId: UUID?,
    mrTex: T?,
    occlusionTex: T?,
    secondaryTargetDim: Int,
    allowExtendedPbr: Boolean = true,
    peekPackedOrm: (OrmRepackKey) -> Pair<T, TextureTransform>?,
): ProgressiveOrmSelection<T> {
    val mrXform = pbr?.mrTransform() ?: TextureTransform()
    val occXform = pbr?.occlusionTransform() ?: TextureTransform()
    if (!isOrmRepackEligible(pbr, wantsExtendedPbr, mrId, occlusionId, allowExtendedPbr) || pbr == null || occlusionId == null) {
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
        mrTransform = if (mrId != null) mrXform else TextureTransform(),
        occlusionTransform = occXform,
    )
    val packedGpu = peekPackedOrm(key)
    return resolveProgressiveOrm(
        mrTextureId = mrId,
        mrTransform = mrXform,
        occlusionTextureId = occlusionId,
        occlusionTransform = occXform,
        occlusionStrength = pbr.occlusionStrength,
        mrTexture = mrTex,
        occlusionTexture = occlusionTex,
        packedOrmTexture = packedGpu?.first,
        packedTransform = packedGpu?.second,
    )
}

/**
 * True when an extended PBR face is eligible for ORM repacking: positive occlusion strength,
 * non-null [occlusionId], and not already sharing the exact same texture UUID and UV transform
 * with `metallicRoughnessTexture`.
 */
internal fun isOrmRepackEligible(
    pbr: ResolvedPbr?,
    wantsExtendedPbr: Boolean,
    mrId: UUID?,
    occlusionId: UUID?,
    allowExtendedPbr: Boolean = true,
): Boolean {
    if (!allowExtendedPbr || !wantsExtendedPbr || pbr == null || occlusionId == null || pbr.occlusionStrength <= 0f) {
        return false
    }
    return !(mrId == occlusionId && pbr.mrTransform() == pbr.occlusionTransform())
}

/**
 * Pure-Kotlin helper that resolves transmission and thickness texture IDs only when secondary
 * material maps, screen-space refraction (both tier policy and live runtime eligibility), and
 * extended PBR passes are all enabled.
 */
internal inline fun resolveRefractionTextureIds(
    allowSecondaryMaps: Boolean,
    tierPolicy: RenderTierPolicy,
    rawTransmissionId: UUID?,
    rawThicknessId: UUID?,
    allowLitRefraction: Boolean = tierPolicy.allowScreenSpaceRefraction,
    allowExtendedPbrPasses: Boolean = true,
    resolveSecondaryId: (UUID?) -> UUID?,
): Pair<UUID?, UUID?> {
    if (!allowSecondaryMaps || !tierPolicy.allowScreenSpaceRefraction || !allowLitRefraction || !allowExtendedPbrPasses) {
        return null to null
    }
    return resolveSecondaryId(rawTransmissionId) to resolveSecondaryId(rawThicknessId)
}

/**
 * Pure-Kotlin helper executed on runtime [RenderTierPolicy] transitions to flush CPU/GPU repack
 * caches whose shaders are disabled on the new tier.
 */
internal inline fun flushDisabledPbrRepackCachesForTierPolicy(
    tierPolicy: RenderTierPolicy,
    flushOrmRepackCaches: () -> Unit,
    flushRefractionRepackCaches: () -> Unit,
    flushSpecularRepackCaches: () -> Unit = {},
) {
    if (tierPolicy.tier == DeviceTier.CONSTRAINED) {
        flushSpecularRepackCaches()
    }
    if (!tierPolicy.allowExtendedPbr) {
        flushOrmRepackCaches()
    }
    if (!tierPolicy.allowScreenSpaceRefraction) {
        flushRefractionRepackCaches()
    }
}
