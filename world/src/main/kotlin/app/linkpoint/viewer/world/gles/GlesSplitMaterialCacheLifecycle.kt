package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import java.util.UUID

internal fun resizeGlesSplitMaterialGpuCaches(
    budget: MemoryBudgetProfile,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache,
) {
    splitSpecularGpuCache.resize(
        newMaxEntries = budget.gpuSplitSpecularCacheEntries,
        newMaxBytes = budget.gpuSplitSpecularCacheBytes,
    )
    splitTransmissionThicknessGpuCache.resize(
        newMaxEntries = budget.gpuSplitTransmissionThicknessCacheEntries,
        newMaxBytes = budget.gpuSplitTransmissionThicknessCacheBytes,
    )
    splitClearcoatGpuCache.resize(
        newMaxEntries = budget.gpuSplitClearcoatCacheEntries,
        newMaxBytes = budget.gpuSplitClearcoatCacheBytes,
    )
    splitSheenGpuCache.resize(
        newMaxEntries = budget.gpuSplitSheenCacheEntries,
        newMaxBytes = budget.gpuSplitSheenCacheBytes,
    )
    diffuseTransmissionGpuCache.resize(
        newMaxEntries = budget.gpuDiffuseTransmissionCacheEntries,
        newMaxBytes = budget.gpuDiffuseTransmissionCacheBytes,
    )
}

internal fun evictGlesSplitMaterialCachesBySourceTextureId(
    sourceId: UUID,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
): Int = splitSpecularGpuCache.evictBySourceTextureId(sourceId) +
    splitSpecularPackCache.evictBySourceTextureId(sourceId) +
    splitClearcoatGpuCache.evictBySourceTextureId(sourceId) +
    splitClearcoatPackCache.evictBySourceTextureId(sourceId) +
    splitSheenGpuCache.evictBySourceTextureId(sourceId) +
    splitSheenPackCache.evictBySourceTextureId(sourceId) +
    splitTransmissionThicknessGpuCache.evictBySourceTextureId(sourceId) +
    splitTransmissionThicknessPackCache.evictBySourceTextureId(sourceId) +
    diffuseTransmissionGpuCache.evictBySourceTextureId(sourceId) +
    diffuseTransmissionPackCache.evictBySourceTextureId(sourceId)

internal fun evictGlesSplitMaterialLocalTextures(
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
): Int = splitSpecularGpuCache.evictLocalTextures() +
    splitSpecularPackCache.evictLocalTextures() +
    splitClearcoatGpuCache.evictLocalTextures() +
    splitClearcoatPackCache.evictLocalTextures() +
    splitSheenGpuCache.evictLocalTextures() +
    splitSheenPackCache.evictLocalTextures() +
    splitTransmissionThicknessGpuCache.evictLocalTextures() +
    splitTransmissionThicknessPackCache.evictLocalTextures() +
    diffuseTransmissionGpuCache.evictLocalTextures() +
    diffuseTransmissionPackCache.evictLocalTextures()

internal fun evictGlesSplitMaterialCachesOnTextureDestroy(
    textureId: UUID,
    replacementGlId: Int?,
    splitSpecularGpuCache: GlesSplitSpecularCache,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitClearcoatGpuCache: GlesSplitClearcoatCache,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCache: GlesSplitSheenCache,
    splitSheenPackCache: SplitSheenPackCache,
    splitTransmissionThicknessGpuCache: GlesSplitTransmissionThicknessCache,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    diffuseTransmissionGpuCache: GlesDiffuseTransmissionCache,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
): Int {
    if (replacementGlId != null && replacementGlId != 0) return 0
    return evictGlesSplitMaterialCachesBySourceTextureId(
        sourceId = textureId,
        splitSpecularGpuCache = splitSpecularGpuCache,
        splitSpecularPackCache = splitSpecularPackCache,
        splitClearcoatGpuCache = splitClearcoatGpuCache,
        splitClearcoatPackCache = splitClearcoatPackCache,
        splitSheenGpuCache = splitSheenGpuCache,
        splitSheenPackCache = splitSheenPackCache,
        splitTransmissionThicknessGpuCache = splitTransmissionThicknessGpuCache,
        splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
        diffuseTransmissionGpuCache = diffuseTransmissionGpuCache,
        diffuseTransmissionPackCache = diffuseTransmissionPackCache,
    )
}

internal fun GlesWorldRenderer.syncSplitMaterialPackGenerations() {
    val currentSplitSpecularReadyGeneration = splitSpecularPackCache.readyGeneration
    if (currentSplitSpecularReadyGeneration != lastSplitSpecularReadyGeneration) {
        lastSplitSpecularReadyGeneration = currentSplitSpecularReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitTransThickReadyGen = splitTransmissionThicknessPackCache.readyGeneration
    if (currentSplitTransThickReadyGen != lastSplitTransmissionThicknessReadyGeneration) {
        lastSplitTransmissionThicknessReadyGeneration = currentSplitTransThickReadyGen
        retainedDrawCache.invalidate()
    }
    val currentSplitClearcoatReadyGeneration = splitClearcoatPackCache.readyGeneration
    if (currentSplitClearcoatReadyGeneration != lastSplitClearcoatReadyGeneration) {
        lastSplitClearcoatReadyGeneration = currentSplitClearcoatReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentSplitSheenReadyGeneration = splitSheenPackCache.readyGeneration
    if (currentSplitSheenReadyGeneration != lastSplitSheenReadyGeneration) {
        lastSplitSheenReadyGeneration = currentSplitSheenReadyGeneration
        retainedDrawCache.invalidate()
    }
    val currentDiffuseTransmissionReadyGeneration = diffuseTransmissionPackCache.readyGeneration
    if (currentDiffuseTransmissionReadyGeneration != lastDiffuseTransmissionReadyGeneration) {
        lastDiffuseTransmissionReadyGeneration = currentDiffuseTransmissionReadyGeneration
        retainedDrawCache.invalidate()
    }
}
