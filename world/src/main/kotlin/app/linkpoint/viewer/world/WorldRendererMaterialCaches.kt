package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.SplitSpecularPackCache
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessPackCache

/**
 * Accessors and GPU-byte helpers for lazy material pack caches declared on [WorldRenderer]
 * and backed by [WorldRenderer.sharedPool].
 */
internal val WorldRenderer.legacyBumpCache: FilamentLegacyBumpCache
    get() = legacyBumpCacheLazy.value

internal val WorldRenderer.splitSpecularPackCache: SplitSpecularPackCache
    get() = sharedPool.splitSpecularPackCache
internal val WorldRenderer.splitSpecularGpuCache: FilamentSplitSpecularCache
    get() = splitSpecularGpuCacheLazy.value

internal val WorldRenderer.splitTransmissionThicknessPackCache: SplitTransmissionThicknessPackCache
    get() = sharedPool.splitTransmissionThicknessPackCache
internal val WorldRenderer.splitTransmissionThicknessGpuCache: FilamentSplitTransmissionThicknessCache
    get() = splitTransmissionThicknessGpuCacheLazy.value

internal fun WorldRenderer.splitTransmissionThicknessGpuBytes(): Long = if (splitTransmissionThicknessGpuCacheLazy.isInitialized()) {
    splitTransmissionThicknessGpuCache.estimatedGpuBytes
} else {
    0L
}

internal val WorldRenderer.splitClearcoatPackCache: SplitClearcoatPackCache
    get() = sharedPool.splitClearcoatPackCache
internal val WorldRenderer.splitClearcoatGpuCache: FilamentSplitClearcoatCache
    get() = splitClearcoatGpuCacheLazy.value

internal fun WorldRenderer.splitClearcoatGpuBytes(): Long = if (splitClearcoatGpuCacheLazy.isInitialized()) {
    splitClearcoatGpuCache.estimatedGpuBytes
} else {
    0L
}

internal val WorldRenderer.splitSheenPackCache: SplitSheenPackCache
    get() = sharedPool.splitSheenPackCache
internal val WorldRenderer.splitSheenGpuCache: FilamentSplitSheenCache
    get() = splitSheenGpuCacheLazy.value

internal fun WorldRenderer.splitSheenGpuBytes(): Long = if (splitSheenGpuCacheLazy.isInitialized()) {
    splitSheenGpuCache.estimatedGpuBytes
} else {
    0L
}

internal val WorldRenderer.ormRepackPackCache: OrmRepackCache
    get() = sharedPool.ormRepackPackCache
internal val WorldRenderer.ormRepackGpuCache: FilamentOrmRepackCache
    get() = ormRepackGpuCacheLazy.value

internal val WorldRenderer.clearcoatIridescencePackCache: ClearcoatIridescencePackCache
    get() = sharedPool.clearcoatIridescencePackCache
internal val WorldRenderer.clearcoatIridescenceGpuCache: FilamentClearcoatIridescenceCache
    get() = clearcoatIridescenceGpuCacheLazy.value

internal val WorldRenderer.diffuseTransmissionPackCache: DiffuseTransmissionPackCache
    get() = sharedPool.diffuseTransmissionPackCache
internal val WorldRenderer.diffuseTransmissionGpuCache: FilamentDiffuseTransmissionCache
    get() = diffuseTransmissionGpuCacheLazy.value
