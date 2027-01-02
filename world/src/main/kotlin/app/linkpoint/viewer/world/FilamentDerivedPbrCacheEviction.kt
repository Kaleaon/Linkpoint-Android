package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache
import java.util.UUID

internal fun evictFilamentDerivedPbrCachesBySourceTextureId(
    sourceId: UUID,
    ormRepackGpuCacheLazy: Lazy<FilamentOrmRepackCacheBase<*>>,
    ormRepackPackCache: OrmRepackCache,
    clearcoatIridescenceGpuCacheLazy: Lazy<FilamentClearcoatIridescenceCacheBase<*>>,
    clearcoatIridescencePackCache: ClearcoatIridescencePackCache,
    diffuseTransmissionGpuCacheLazy: Lazy<FilamentDiffuseTransmissionCacheBase<*>>,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
    splitSpecularGpuCacheLazy: Lazy<FilamentSplitSpecularCacheBase<*>>,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitTransmissionThicknessGpuCacheLazy: Lazy<FilamentSplitTransmissionThicknessCacheBase<*>>,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    splitClearcoatGpuCacheLazy: Lazy<FilamentSplitClearcoatCacheBase<*>>,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCacheLazy: Lazy<FilamentSplitSheenCacheBase<*>>,
    splitSheenPackCache: SplitSheenPackCache,
): Int {
    var evicted = 0
    if (ormRepackGpuCacheLazy.isInitialized()) {
        evicted += ormRepackGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += ormRepackPackCache.evictBySourceTextureId(sourceId)
    if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
        evicted += clearcoatIridescenceGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += clearcoatIridescencePackCache.evictBySourceTextureId(sourceId)
    if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
        evicted += diffuseTransmissionGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += diffuseTransmissionPackCache.evictBySourceTextureId(sourceId)
    if (splitSpecularGpuCacheLazy.isInitialized()) {
        evicted += splitSpecularGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += splitSpecularPackCache.evictBySourceTextureId(sourceId)
    if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
        evicted += splitTransmissionThicknessGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += splitTransmissionThicknessPackCache.evictBySourceTextureId(sourceId)
    if (splitClearcoatGpuCacheLazy.isInitialized()) {
        evicted += splitClearcoatGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += splitClearcoatPackCache.evictBySourceTextureId(sourceId)
    if (splitSheenGpuCacheLazy.isInitialized()) {
        evicted += splitSheenGpuCacheLazy.value.evictBySourceTextureId(sourceId)
    }
    evicted += splitSheenPackCache.evictBySourceTextureId(sourceId)
    return evicted
}

internal fun evictFilamentDerivedPbrLocalTextures(
    ormRepackGpuCacheLazy: Lazy<FilamentOrmRepackCacheBase<*>>,
    ormRepackPackCache: OrmRepackCache,
    clearcoatIridescenceGpuCacheLazy: Lazy<FilamentClearcoatIridescenceCacheBase<*>>,
    clearcoatIridescencePackCache: ClearcoatIridescencePackCache,
    diffuseTransmissionGpuCacheLazy: Lazy<FilamentDiffuseTransmissionCacheBase<*>>,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
    splitSpecularGpuCacheLazy: Lazy<FilamentSplitSpecularCacheBase<*>>,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitTransmissionThicknessGpuCacheLazy: Lazy<FilamentSplitTransmissionThicknessCacheBase<*>>,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    splitClearcoatGpuCacheLazy: Lazy<FilamentSplitClearcoatCacheBase<*>>,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCacheLazy: Lazy<FilamentSplitSheenCacheBase<*>>,
    splitSheenPackCache: SplitSheenPackCache,
): Int {
    var evicted = 0
    if (ormRepackGpuCacheLazy.isInitialized()) {
        evicted += ormRepackGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += ormRepackPackCache.evictLocalTextures()
    if (clearcoatIridescenceGpuCacheLazy.isInitialized()) {
        evicted += clearcoatIridescenceGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += clearcoatIridescencePackCache.evictLocalTextures()
    if (diffuseTransmissionGpuCacheLazy.isInitialized()) {
        evicted += diffuseTransmissionGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += diffuseTransmissionPackCache.evictLocalTextures()
    if (splitSpecularGpuCacheLazy.isInitialized()) {
        evicted += splitSpecularGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += splitSpecularPackCache.evictLocalTextures()
    if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
        evicted += splitTransmissionThicknessGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += splitTransmissionThicknessPackCache.evictLocalTextures()
    if (splitClearcoatGpuCacheLazy.isInitialized()) {
        evicted += splitClearcoatGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += splitClearcoatPackCache.evictLocalTextures()
    if (splitSheenGpuCacheLazy.isInitialized()) {
        evicted += splitSheenGpuCacheLazy.value.evictLocalTextures()
    }
    evicted += splitSheenPackCache.evictLocalTextures()
    return evicted
}

internal fun evictFilamentDerivedPbrCachesOnTextureDestroy(
    textureId: UUID,
    replacement: Any?,
    ormRepackGpuCacheLazy: Lazy<FilamentOrmRepackCacheBase<*>>,
    ormRepackPackCache: OrmRepackCache,
    clearcoatIridescenceGpuCacheLazy: Lazy<FilamentClearcoatIridescenceCacheBase<*>>,
    clearcoatIridescencePackCache: ClearcoatIridescencePackCache,
    diffuseTransmissionGpuCacheLazy: Lazy<FilamentDiffuseTransmissionCacheBase<*>>,
    diffuseTransmissionPackCache: DiffuseTransmissionPackCache,
    splitSpecularGpuCacheLazy: Lazy<FilamentSplitSpecularCacheBase<*>>,
    splitSpecularPackCache: SplitSpecularPackCache,
    splitTransmissionThicknessGpuCacheLazy: Lazy<FilamentSplitTransmissionThicknessCacheBase<*>>,
    splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache,
    splitClearcoatGpuCacheLazy: Lazy<FilamentSplitClearcoatCacheBase<*>>,
    splitClearcoatPackCache: SplitClearcoatPackCache,
    splitSheenGpuCacheLazy: Lazy<FilamentSplitSheenCacheBase<*>>,
    splitSheenPackCache: SplitSheenPackCache,
): Int {
    if (replacement != null) return 0
    return evictFilamentDerivedPbrCachesBySourceTextureId(
        sourceId = textureId,
        ormRepackGpuCacheLazy = ormRepackGpuCacheLazy,
        ormRepackPackCache = ormRepackPackCache,
        clearcoatIridescenceGpuCacheLazy = clearcoatIridescenceGpuCacheLazy,
        clearcoatIridescencePackCache = clearcoatIridescencePackCache,
        diffuseTransmissionGpuCacheLazy = diffuseTransmissionGpuCacheLazy,
        diffuseTransmissionPackCache = diffuseTransmissionPackCache,
        splitSpecularGpuCacheLazy = splitSpecularGpuCacheLazy,
        splitSpecularPackCache = splitSpecularPackCache,
        splitTransmissionThicknessGpuCacheLazy = splitTransmissionThicknessGpuCacheLazy,
        splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache,
        splitClearcoatGpuCacheLazy = splitClearcoatGpuCacheLazy,
        splitClearcoatPackCache = splitClearcoatPackCache,
        splitSheenGpuCacheLazy = splitSheenGpuCacheLazy,
        splitSheenPackCache = splitSheenPackCache,
    )
}
