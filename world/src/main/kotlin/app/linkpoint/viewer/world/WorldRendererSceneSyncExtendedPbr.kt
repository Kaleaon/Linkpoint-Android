package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.effectiveSlotTexture
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackKey
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.canPackClearcoatIridescenceTransforms
import app.linkpoint.viewer.world.shared.canPackDiffuseTransmissionTransforms
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoatIridescence
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import com.google.android.filament.Texture
import java.util.UUID

internal inline fun resolveExtendedPbrPlanForPolicy(
    pbr: ResolvedPbr?,
    mediaId: UUID?,
    allowSecondaryMaps: Boolean,
    allowExtendedPbr: Boolean,
    resolveSecondaryId: (UUID?) -> UUID?,
): ExtendedPbrPlan = resolveExtendedPbrPlan(
    pbr = pbr,
    allowExtendedPbr = allowSecondaryMaps && allowExtendedPbr,
) { resolvedPbr, slot ->
    resolveSecondaryId(effectiveSlotTexture(resolvedPbr, slot, mediaId))
}

internal inline fun WorldRendererSceneSyncDelegate.resolveExtendedPbrPlan(
    pbr: ResolvedPbr?,
    mediaId: UUID?,
    allowSecondaryMaps: Boolean,
    allowExtendedPbr: Boolean = RenderTierPolicy.forTier(host.deviceTier).allowExtendedPbr,
    resolveSecondaryId: (UUID?) -> UUID?,
): ExtendedPbrPlan = resolveExtendedPbrPlanForPolicy(
    pbr = pbr,
    mediaId = mediaId,
    allowSecondaryMaps = allowSecondaryMaps,
    allowExtendedPbr = allowExtendedPbr,
    resolveSecondaryId = resolveSecondaryId,
)

internal fun ExtendedPbrPlan.buildDiffuseTransmissionPackKey(targetDim: Int): DiffuseTransmissionPackKey? {
    if (sheenId != null && sheenChannelMask > 0.5f) return null
    val factorId = diffuseTransmissionId ?: return null
    val colorId = diffuseTransmissionColorId ?: return null
    val factorXform = diffuseTransmissionKhr ?: TextureTransform()
    val colorXform = diffuseTransmissionColorKhr ?: TextureTransform()
    if (factorId == colorId && factorXform == colorXform) return null
    if (!canPackDiffuseTransmissionTransforms(colorTransform = colorXform, factorTransform = factorXform)) {
        return null
    }
    return DiffuseTransmissionPackKey(
        diffuseTransmissionColorTextureId = colorId,
        diffuseTransmissionColorTransform = colorXform,
        diffuseTransmissionTextureId = factorId,
        diffuseTransmissionTransform = factorXform,
        targetMaxDimension = targetDim,
    )
}

internal fun ExtendedPbrPlan.buildClearcoatIridescencePackKey(targetDim: Int): ClearcoatIridescencePackKey? {
    val hasCc = clearcoatId != null && clearcoatChannelMask > 0.5f
    val hasIrid = iridescenceId != null
    val hasThick = iridescenceThicknessId != null
    if (!hasIrid && !hasThick) return null
    val ccXform = clearcoatKhr ?: TextureTransform()
    val iridXform = iridescenceKhr ?: TextureTransform()
    val thickXform = iridescenceThicknessKhr ?: TextureTransform()
    val needsPack = if (hasCc) {
        true
    } else {
        hasIrid && hasThick && (iridescenceId != iridescenceThicknessId || iridXform != thickXform)
    }
    if (!needsPack) return null
    if (!canPackClearcoatIridescenceTransforms(
            clearcoatId = if (hasCc) clearcoatId else null,
            clearcoatTransform = ccXform,
            iridescenceId = iridescenceId,
            iridescenceTransform = iridXform,
            iridescenceThicknessId = iridescenceThicknessId,
            iridescenceThicknessTransform = thickXform,
        )
    ) {
        return null
    }
    return ClearcoatIridescencePackKey(
        clearcoatTextureId = if (hasCc) clearcoatId else null,
        clearcoatTransform = ccXform,
        iridescenceTextureId = iridescenceId,
        iridescenceTransform = iridXform,
        iridescenceThicknessTextureId = iridescenceThicknessId,
        iridescenceThicknessTransform = thickXform,
        targetMaxDimension = targetDim,
    )
}

internal fun WorldRendererSceneSyncDelegate.fetchExtendedPbrTexturesImpl(
    plan: ExtendedPbrPlan,
    prioritize: Boolean,
    prioTier: Int,
    distMeters: Float,
    targetDim: Int,
): ResolvedExtendedPbrTextures = with(host) {
    if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
    val clearcoatPrimaryTex = fetchLinearSecondaryTexture(
        id = plan.clearcoatId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
    )
    val clearcoatRoughnessTex = if (plan.clearcoatNeedsPacked && plan.clearcoatRoughnessId != null) {
        if (plan.clearcoatRoughnessId == plan.clearcoatId) {
            clearcoatPrimaryTex
        } else {
            fetchLinearSecondaryTexture(
                id = plan.clearcoatRoughnessId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val packedClearcoatEntry = if (plan.clearcoatNeedsPacked && plan.clearcoatId != null && plan.clearcoatRoughnessId != null) {
        val splitKey = SplitClearcoatKey(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            targetMaxDimension = targetDim,
        )
        val packedCpu = splitClearcoatPackCache.getOrEnqueue(
            key = splitKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) splitClearcoatGpuCache.getOrUpload(splitKey, packedCpu) else null
    } else {
        null
    }
    val clearcoatTex: GpuTexture?
    val clearcoatTextureOverride: Texture?
    val clearcoatKhr: TextureTransform?
    val clearcoatChannelMask: Float
    val clearcoatUsingPackedRg: Boolean
    if (plan.clearcoatNeedsPacked) {
        val sel = resolveProgressiveClearcoat(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            clearcoatTexture = clearcoatPrimaryTex?.texture,
            clearcoatRoughnessTexture = clearcoatRoughnessTex?.texture,
            packedTexture = packedClearcoatEntry?.texture,
            packedTransform = packedClearcoatEntry?.outputTransform,
        )
        clearcoatUsingPackedRg = sel.usingPackedRg
        clearcoatTextureOverride = if (sel.usingPackedRg) sel.texture else null
        clearcoatTex = when {
            sel.usingPackedRg -> null
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT -> clearcoatPrimaryTex
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT_ROUGHNESS -> clearcoatRoughnessTex
            else -> null
        }
        clearcoatKhr = if (sel.texture != null) sel.transform else plan.clearcoatKhr
        clearcoatChannelMask = sel.channelMask
    } else {
        clearcoatTex = clearcoatPrimaryTex
        clearcoatTextureOverride = null
        clearcoatKhr = plan.clearcoatKhr
        clearcoatChannelMask = plan.clearcoatChannelMask
        clearcoatUsingPackedRg = false
    }
    val clearcoatNormalTex = fetchLinearSecondaryTexture(
        id = plan.clearcoatNormalId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
        usage = TextureUsage.TANGENT_NORMAL,
    )
    val sheenPrimaryTex = if (plan.sheenUsesSrgb) {
        fetchSpecularSecondaryTexture(
            id = plan.sheenId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        fetchLinearSecondaryTexture(
            id = plan.sheenId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    }
    val sheenRoughnessTex = if (plan.sheenNeedsPacked && plan.sheenRoughnessId != null) {
        fetchLinearSecondaryTexture(
            id = plan.sheenRoughnessId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val packedSheenEntry = if (plan.sheenNeedsPacked && plan.sheenId != null && plan.sheenRoughnessId != null) {
        val splitKey = SplitSheenKey(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            targetMaxDimension = targetDim,
        )
        val packedCpu = splitSheenPackCache.getOrEnqueue(
            key = splitKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) splitSheenGpuCache.getOrUpload(splitKey, packedCpu) else null
    } else {
        null
    }
    val sheenTex: GpuTexture?
    val sheenTextureOverride: Texture?
    val sheenRequiresShaderSrgbDecodeOverride: Boolean?
    val sheenKhr: TextureTransform?
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    val sheenUsingPackedRgba: Boolean
    if (plan.sheenNeedsPacked) {
        val sel = resolveProgressiveSheen(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            sheenColorTexture = sheenPrimaryTex?.texture,
            sheenRoughnessTexture = sheenRoughnessTex?.texture,
            packedTexture = packedSheenEntry?.texture,
            packedTransform = packedSheenEntry?.outputTransform,
        )
        sheenUsingPackedRgba = sel.usingPackedRgba
        sheenTextureOverride = if (sel.usingPackedRgba) sel.texture else null
        sheenRequiresShaderSrgbDecodeOverride = if (sel.usingPackedRgba) packedSheenEntry?.requiresShaderSrgbDecode else null
        sheenTex = when {
            sel.usingPackedRgba -> null
            sel.channelMask == SheenChannelMask.SHEEN_COLOR -> sheenPrimaryTex
            sel.channelMask == SheenChannelMask.SHEEN_ROUGHNESS -> sheenRoughnessTex
            else -> null
        }
        sheenKhr = if (sel.texture != null) sel.transform else plan.sheenKhr
        sheenChannelMask = sel.channelMask
        sheenUsesSrgb = sel.usesSrgb
    } else {
        sheenTex = sheenPrimaryTex
        sheenTextureOverride = null
        sheenRequiresShaderSrgbDecodeOverride = null
        sheenKhr = plan.sheenKhr
        sheenChannelMask = plan.sheenChannelMask
        sheenUsesSrgb = plan.sheenUsesSrgb
        sheenUsingPackedRgba = false
    }
    val anisotropyTex = fetchLinearSecondaryTexture(
        id = plan.anisotropyId,
        prioritize = prioritize,
        prioTier = prioTier,
        distMeters = distMeters,
        targetDim = targetDim,
    )
    val hasIridescence = plan.iridescenceId != null || plan.iridescenceThicknessId != null
    val sheenOwnsSlot = plan.sheenId != null && plan.sheenChannelMask > 0.5f
    val hasDiffuseTransmission = !sheenOwnsSlot && (plan.diffuseTransmissionId != null || plan.diffuseTransmissionColorId != null)
    val iridTex = if (hasIridescence) {
        when {
            plan.iridescenceId == null -> null

            plan.iridescenceId == plan.clearcoatId -> clearcoatTex

            else -> fetchLinearSecondaryTexture(
                id = plan.iridescenceId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val iridThickTex = if (hasIridescence) {
        when {
            plan.iridescenceThicknessId == null -> null

            plan.iridescenceThicknessId == plan.iridescenceId -> iridTex

            plan.iridescenceThicknessId == plan.clearcoatId -> clearcoatTex

            else -> fetchLinearSecondaryTexture(
                id = plan.iridescenceThicknessId,
                prioritize = prioritize,
                prioTier = prioTier,
                distMeters = distMeters,
                targetDim = targetDim,
            )
        }
    } else {
        null
    }
    val packKey = if (hasIridescence) plan.buildClearcoatIridescencePackKey(targetDim) else null
    val packedGpu = if (packKey != null) {
        val packedCpu = clearcoatIridescencePackCache.getOrEnqueue(
            key = packKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) clearcoatIridescenceGpuCache.getOrUpload(packKey, packedCpu) else null
    } else {
        null
    }
    val dtTex = if (hasDiffuseTransmission && plan.diffuseTransmissionId != null) {
        fetchLinearSecondaryTexture(
            id = plan.diffuseTransmissionId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val dtColorTex = if (hasDiffuseTransmission && plan.diffuseTransmissionColorId != null) {
        fetchSpecularSecondaryTexture(
            id = plan.diffuseTransmissionColorId,
            prioritize = prioritize,
            prioTier = prioTier,
            distMeters = distMeters,
            targetDim = targetDim,
        )
    } else {
        null
    }
    val dtPackKey = if (hasDiffuseTransmission) plan.buildDiffuseTransmissionPackKey(targetDim) else null
    val dtPackedGpu = if (dtPackKey != null) {
        val packedCpu = diffuseTransmissionPackCache.getOrEnqueue(
            key = dtPackKey,
            fetchUncompressed = { id, dim -> textureFetcherRef.awaitTexture(id, dim) },
            onReady = { forceSync = true },
        )
        if (packedCpu != null) diffuseTransmissionGpuCache.getOrUpload(dtPackKey, packedCpu) else null
    } else {
        null
    }
    finalizeExtendedPbrTextures(
        plan = plan,
        clearcoatTex = clearcoatTex,
        clearcoatTextureOverride = clearcoatTextureOverride,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatUsingPackedRg = clearcoatUsingPackedRg,
        clearcoatRoughnessTex = clearcoatRoughnessTex,
        clearcoatNormalTex = clearcoatNormalTex,
        sheenTex = sheenTex,
        sheenTextureOverride = sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        sheenUsingPackedRgba = sheenUsingPackedRgba,
        sheenRoughnessTex = sheenRoughnessTex,
        anisotropyTex = anisotropyTex,
        hasIridescence = hasIridescence,
        iridTex = iridTex,
        iridThickTex = iridThickTex,
        ccIridPackedGpuTex = packedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = packKey?.usesRgba8 == true,
                width = it.width,
                height = it.height,
            )
        },
        ccIridPackedTransform = packedGpu?.outputTransform,
        hasDiffuseTransmission = hasDiffuseTransmission,
        dtTex = dtTex,
        dtColorTex = dtColorTex,
        dtPackedGpuTex = dtPackedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = true,
                width = it.width,
                height = it.height,
                requiresShaderSrgbDecode = it.requiresShaderSrgbDecode,
            )
        },
        dtPackedTransform = dtPackedGpu?.outputTransform,
    )
}

internal fun WorldRendererSceneSyncDelegate.peekResidentExtendedPbrTexturesImpl(
    plan: ExtendedPbrPlan,
    targetDim: Int,
): ResolvedExtendedPbrTextures = with(host) {
    if (!plan.hasAnyId) return ResolvedExtendedPbrTextures()
    val clearcoatPrimaryTex = plan.clearcoatId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val clearcoatRoughnessTex = if (plan.clearcoatNeedsPacked && plan.clearcoatRoughnessId != null) {
        if (plan.clearcoatRoughnessId == plan.clearcoatId) {
            clearcoatPrimaryTex
        } else {
            gpuTextures.peekResident(plan.clearcoatRoughnessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val packedClearcoatEntry = if (plan.clearcoatNeedsPacked &&
        plan.clearcoatId != null &&
        plan.clearcoatRoughnessId != null &&
        splitClearcoatGpuCacheLazy.isInitialized()
    ) {
        splitClearcoatGpuCache.peek(
            SplitClearcoatKey(
                clearcoatTextureId = plan.clearcoatId,
                clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
                clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
                clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
                targetMaxDimension = targetDim,
            ),
        )
    } else {
        null
    }
    val clearcoatTex: GpuTexture?
    val clearcoatTextureOverride: Texture?
    val clearcoatKhr: TextureTransform?
    val clearcoatChannelMask: Float
    val clearcoatUsingPackedRg: Boolean
    if (plan.clearcoatNeedsPacked) {
        val sel = resolveProgressiveClearcoat(
            clearcoatTextureId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatRoughnessTextureId = plan.clearcoatRoughnessId,
            clearcoatRoughnessTransform = plan.clearcoatRoughnessKhr ?: TextureTransform(),
            clearcoatTexture = clearcoatPrimaryTex?.texture,
            clearcoatRoughnessTexture = clearcoatRoughnessTex?.texture,
            packedTexture = packedClearcoatEntry?.texture,
            packedTransform = packedClearcoatEntry?.outputTransform,
        )
        clearcoatUsingPackedRg = sel.usingPackedRg
        clearcoatTextureOverride = if (sel.usingPackedRg) sel.texture else null
        clearcoatTex = when {
            sel.usingPackedRg -> null
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT -> clearcoatPrimaryTex
            sel.channelMask == ClearcoatChannelMask.CLEARCOAT_ROUGHNESS -> clearcoatRoughnessTex
            else -> null
        }
        clearcoatKhr = if (sel.texture != null) sel.transform else plan.clearcoatKhr
        clearcoatChannelMask = sel.channelMask
    } else {
        clearcoatTex = clearcoatPrimaryTex
        clearcoatTextureOverride = null
        clearcoatKhr = plan.clearcoatKhr
        clearcoatChannelMask = plan.clearcoatChannelMask
        clearcoatUsingPackedRg = false
    }
    val clearcoatNormalTex = plan.clearcoatNormalId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, TextureUsage.TANGENT_NORMAL, allowCompactRgb565 = false)
    }
    val sheenPrimaryTex = plan.sheenId?.let {
        val cs = if (plan.sheenUsesSrgb) TextureColorSpace.SRGB else TextureColorSpace.LINEAR
        gpuTextures.peekResident(it, cs, allowCompactRgb565 = false)
    }
    val sheenRoughnessTex = if (plan.sheenNeedsPacked && plan.sheenRoughnessId != null) {
        gpuTextures.peekResident(plan.sheenRoughnessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    } else {
        null
    }
    val packedSheenEntry = if (plan.sheenNeedsPacked &&
        plan.sheenId != null &&
        plan.sheenRoughnessId != null &&
        splitSheenGpuCacheLazy.isInitialized()
    ) {
        splitSheenGpuCache.peek(
            SplitSheenKey(
                sheenColorTextureId = plan.sheenId,
                sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
                sheenRoughnessTextureId = plan.sheenRoughnessId,
                sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
                targetMaxDimension = targetDim,
            ),
        )
    } else {
        null
    }
    val sheenTex: GpuTexture?
    val sheenTextureOverride: Texture?
    val sheenRequiresShaderSrgbDecodeOverride: Boolean?
    val sheenKhr: TextureTransform?
    val sheenChannelMask: Float
    val sheenUsesSrgb: Boolean
    val sheenUsingPackedRgba: Boolean
    if (plan.sheenNeedsPacked) {
        val sel = resolveProgressiveSheen(
            sheenColorTextureId = plan.sheenId,
            sheenColorTransform = plan.sheenKhr ?: TextureTransform(),
            sheenRoughnessTextureId = plan.sheenRoughnessId,
            sheenRoughnessTransform = plan.sheenRoughnessKhr ?: TextureTransform(),
            sheenColorTexture = sheenPrimaryTex?.texture,
            sheenRoughnessTexture = sheenRoughnessTex?.texture,
            packedTexture = packedSheenEntry?.texture,
            packedTransform = packedSheenEntry?.outputTransform,
        )
        sheenUsingPackedRgba = sel.usingPackedRgba
        sheenTextureOverride = if (sel.usingPackedRgba) sel.texture else null
        sheenRequiresShaderSrgbDecodeOverride = if (sel.usingPackedRgba) packedSheenEntry?.requiresShaderSrgbDecode else null
        sheenTex = when {
            sel.usingPackedRgba -> null
            sel.channelMask == SheenChannelMask.SHEEN_COLOR -> sheenPrimaryTex
            sel.channelMask == SheenChannelMask.SHEEN_ROUGHNESS -> sheenRoughnessTex
            else -> null
        }
        sheenKhr = if (sel.texture != null) sel.transform else plan.sheenKhr
        sheenChannelMask = sel.channelMask
        sheenUsesSrgb = sel.usesSrgb
    } else {
        sheenTex = sheenPrimaryTex
        sheenTextureOverride = null
        sheenRequiresShaderSrgbDecodeOverride = null
        sheenKhr = plan.sheenKhr
        sheenChannelMask = plan.sheenChannelMask
        sheenUsesSrgb = plan.sheenUsesSrgb
        sheenUsingPackedRgba = false
    }
    val anisotropyTex = plan.anisotropyId?.let {
        gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
    }
    val hasIridescence = plan.iridescenceId != null || plan.iridescenceThicknessId != null
    val sheenOwnsSlot = plan.sheenId != null && plan.sheenChannelMask > 0.5f
    val hasDiffuseTransmission = !sheenOwnsSlot && (plan.diffuseTransmissionId != null || plan.diffuseTransmissionColorId != null)
    val iridTex = if (hasIridescence) {
        when {
            plan.iridescenceId == null -> null
            plan.iridescenceId == plan.clearcoatId -> clearcoatTex
            else -> gpuTextures.peekResident(plan.iridescenceId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val iridThickTex = if (hasIridescence) {
        when {
            plan.iridescenceThicknessId == null -> null
            plan.iridescenceThicknessId == plan.iridescenceId -> iridTex
            plan.iridescenceThicknessId == plan.clearcoatId -> clearcoatTex
            else -> gpuTextures.peekResident(plan.iridescenceThicknessId, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val packKey = if (hasIridescence) plan.buildClearcoatIridescencePackKey(targetDim) else null
    val packedGpu = if (packKey != null && clearcoatIridescenceGpuCacheLazy.isInitialized()) {
        clearcoatIridescenceGpuCache.peek(packKey)
    } else {
        null
    }
    val dtTex = if (hasDiffuseTransmission) {
        plan.diffuseTransmissionId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.LINEAR, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val dtColorTex = if (hasDiffuseTransmission) {
        plan.diffuseTransmissionColorId?.let {
            gpuTextures.peekResident(it, TextureColorSpace.SRGB, allowCompactRgb565 = false)
        }
    } else {
        null
    }
    val dtPackKey = if (hasDiffuseTransmission) plan.buildDiffuseTransmissionPackKey(targetDim) else null
    val dtPackedGpu = if (dtPackKey != null && diffuseTransmissionGpuCacheLazy.isInitialized()) {
        diffuseTransmissionGpuCache.peek(dtPackKey)
    } else {
        null
    }
    finalizeExtendedPbrTextures(
        plan = plan,
        clearcoatTex = clearcoatTex,
        clearcoatTextureOverride = clearcoatTextureOverride,
        clearcoatKhr = clearcoatKhr,
        clearcoatChannelMask = clearcoatChannelMask,
        clearcoatUsingPackedRg = clearcoatUsingPackedRg,
        clearcoatRoughnessTex = clearcoatRoughnessTex,
        clearcoatNormalTex = clearcoatNormalTex,
        sheenTex = sheenTex,
        sheenTextureOverride = sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = sheenKhr,
        sheenChannelMask = sheenChannelMask,
        sheenUsesSrgb = sheenUsesSrgb,
        sheenUsingPackedRgba = sheenUsingPackedRgba,
        sheenRoughnessTex = sheenRoughnessTex,
        anisotropyTex = anisotropyTex,
        hasIridescence = hasIridescence,
        iridTex = iridTex,
        iridThickTex = iridThickTex,
        ccIridPackedGpuTex = packedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = packKey?.usesRgba8 == true,
                width = it.width,
                height = it.height,
            )
        },
        ccIridPackedTransform = packedGpu?.outputTransform,
        hasDiffuseTransmission = hasDiffuseTransmission,
        dtTex = dtTex,
        dtColorTex = dtColorTex,
        dtPackedGpuTex = dtPackedGpu?.let {
            GpuTexture(
                texture = it.texture,
                hasAlpha = true,
                width = it.width,
                height = it.height,
                requiresShaderSrgbDecode = it.requiresShaderSrgbDecode,
            )
        },
        dtPackedTransform = dtPackedGpu?.outputTransform,
    )
}

private fun finalizeExtendedPbrTextures(
    plan: ExtendedPbrPlan,
    clearcoatTex: GpuTexture?,
    clearcoatTextureOverride: Texture?,
    clearcoatKhr: TextureTransform?,
    clearcoatChannelMask: Float,
    clearcoatUsingPackedRg: Boolean,
    clearcoatRoughnessTex: GpuTexture?,
    clearcoatNormalTex: GpuTexture?,
    sheenTex: GpuTexture?,
    sheenTextureOverride: Texture?,
    sheenRequiresShaderSrgbDecodeOverride: Boolean?,
    sheenKhr: TextureTransform?,
    sheenChannelMask: Float,
    sheenUsesSrgb: Boolean,
    sheenUsingPackedRgba: Boolean,
    sheenRoughnessTex: GpuTexture?,
    anisotropyTex: GpuTexture?,
    hasIridescence: Boolean,
    iridTex: GpuTexture?,
    iridThickTex: GpuTexture?,
    ccIridPackedGpuTex: GpuTexture?,
    ccIridPackedTransform: TextureTransform?,
    hasDiffuseTransmission: Boolean,
    dtTex: GpuTexture?,
    dtColorTex: GpuTexture?,
    dtPackedGpuTex: GpuTexture?,
    dtPackedTransform: TextureTransform?,
): ResolvedExtendedPbrTextures {
    val ccIridSel = if (hasIridescence) {
        resolveProgressiveClearcoatIridescence(
            clearcoatId = plan.clearcoatId,
            clearcoatTransform = plan.clearcoatKhr ?: TextureTransform(),
            clearcoatChannelMask = plan.clearcoatChannelMask,
            clearcoatTexture = clearcoatTex,
            iridescenceId = plan.iridescenceId,
            iridescenceTransform = plan.iridescenceKhr ?: TextureTransform(),
            iridescenceTexture = iridTex,
            iridescenceThicknessId = plan.iridescenceThicknessId,
            iridescenceThicknessTransform = plan.iridescenceThicknessKhr ?: TextureTransform(),
            iridescenceThicknessTexture = iridThickTex,
            packedTexture = ccIridPackedGpuTex,
            packedTransform = ccIridPackedTransform,
        )
    } else {
        null
    }
    val sheenDtSel = if (hasDiffuseTransmission) {
        resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = TextureTransform(),
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = plan.diffuseTransmissionId,
            diffuseTransmissionTransform = plan.diffuseTransmissionKhr ?: TextureTransform(),
            diffuseTransmissionTexture = dtTex,
            diffuseTransmissionColorId = plan.diffuseTransmissionColorId,
            diffuseTransmissionColorTransform = plan.diffuseTransmissionColorKhr ?: TextureTransform(),
            diffuseTransmissionColorTexture = dtColorTex,
            packedTexture = dtPackedGpuTex,
            packedTransform = dtPackedTransform,
        )
    } else {
        null
    }
    return ResolvedExtendedPbrTextures(
        clearcoatTex = if (ccIridSel != null) ccIridSel.texture else clearcoatTex,
        clearcoatTextureOverride = if (ccIridSel != null) null else clearcoatTextureOverride,
        clearcoatKhr = if (ccIridSel != null) {
            if (ccIridSel.clearcoatChannelMask > 0.5f) ccIridSel.clearcoatTransform else null
        } else {
            clearcoatKhr
        },
        clearcoatChannelMask = ccIridSel?.clearcoatChannelMask ?: clearcoatChannelMask,
        clearcoatUsingPackedRg = if (ccIridSel != null) false else clearcoatUsingPackedRg,
        clearcoatRoughnessResident = if (ccIridSel != null) {
            clearcoatRoughnessTex != null
        } else {
            clearcoatRoughnessTex != null || clearcoatUsingPackedRg
        },
        clearcoatNormalTex = clearcoatNormalTex,
        clearcoatNormalKhr = plan.clearcoatNormalKhr,
        sheenTex = if (sheenDtSel != null) sheenDtSel.texture else sheenTex,
        sheenTextureOverride = if (sheenDtSel != null) null else sheenTextureOverride,
        sheenRequiresShaderSrgbDecodeOverride = if (sheenDtSel != null) null else sheenRequiresShaderSrgbDecodeOverride,
        sheenKhr = if (sheenDtSel != null) null else sheenKhr,
        sheenChannelMask = sheenDtSel?.sheenChannelMask ?: sheenChannelMask,
        sheenUsesSrgb = sheenDtSel?.usesSrgb ?: sheenUsesSrgb,
        sheenUsingPackedRgba = if (sheenDtSel != null) false else sheenUsingPackedRgba,
        sheenRoughnessResident = if (sheenDtSel != null) {
            false
        } else {
            sheenRoughnessTex != null || sheenUsingPackedRgba
        },
        anisotropyTex = anisotropyTex,
        anisotropyKhr = plan.anisotropyKhr,
        iridescenceKhr = if (ccIridSel != null && ccIridSel.iridescenceChannelMask > 0.5f) {
            ccIridSel.iridescenceTransform
        } else {
            null
        },
        iridescenceChannelMask = ccIridSel?.iridescenceChannelMask ?: 0f,
        clearcoatIridescencePacked = ccIridSel?.usingPackedTexture == true,
        iridescenceRawTex = iridTex,
        iridescenceThicknessRawTex = iridThickTex,
        diffuseTransmissionKhr = if (sheenDtSel != null && sheenDtSel.diffuseTransmissionChannelMask > 0.5f) {
            sheenDtSel.diffuseTransmissionTransform
        } else {
            null
        },
        diffuseTransmissionChannelMask = sheenDtSel?.diffuseTransmissionChannelMask ?: 0f,
        diffuseTransmissionPacked = sheenDtSel?.usingPackedTexture == true,
        diffuseTransmissionRawTex = dtTex,
        diffuseTransmissionColorRawTex = dtColorTex,
    )
}
