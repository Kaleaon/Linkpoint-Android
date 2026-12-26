package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy

/**
 * Reusable zero-allocation GPU memory breakdown for the Filament [WorldRenderer], mirroring
 * `GlesGpuMemoryBreakdown` so live per-frame telemetry, fallback stats, residency snapshots, and
 * post-trim refreshes always report identical texture, geometry, and shadow/pass totals.
 */
internal class FilamentGpuMemoryBreakdown {
    var textureBytes: Long = 0L
        private set
    var geometryBytes: Long = 0L
        private set
    var shadowAndPassBufferBytes: Long = 0L
        private set

    val totalBytes: Long
        get() = textureBytes + geometryBytes + shadowAndPassBufferBytes

    fun update(
        textureBytes: Long,
        geometryBytes: Long,
        shadowAndPassBufferBytes: Long,
    ): FilamentGpuMemoryBreakdown {
        this.textureBytes = textureBytes.coerceAtLeast(0L)
        this.geometryBytes = geometryBytes.coerceAtLeast(0L)
        this.shadowAndPassBufferBytes = shadowAndPassBufferBytes.coerceAtLeast(0L)
        return this
    }

    companion object {
        /**
         * Pure-Kotlin zero-allocation aggregation helper summing all live Filament GPU memory
         * owners without allocating or including transient CPU scratch pools.
         */
        fun populate(
            out: FilamentGpuMemoryBreakdown,
            textureBytesUsed: Long,
            mediaTextureBytesUsed: Long,
            splitSpecularBytes: Long,
            splitTransmissionThicknessBytes: Long,
            terrainTextureBytes: Long,
            primCacheGeometryBytes: Long,
            foliageCacheGeometryBytes: Long,
            meshCacheGeometryBytes: Long,
            riggedMeshCacheGeometryBytes: Long,
            sculptCacheGeometryBytes: Long,
            ownedDrawnGeometryBytes: Long,
            terrainGeometryBytes: Long = 0L,
            environmentGeometryBytes: Long = 0L,
            waterPrimGeometryBytes: Long = 0L,
            parcelOverlayGeometryBytes: Long = 0L,
            hudGeometryBytes: Long = 0L,
            particleGeometryBytes: Long = 0L,
            morphTargetGeometryBytes: Long = 0L,
            shadowAndPassBufferBytes: Long = 0L,
        ): FilamentGpuMemoryBreakdown = out.update(
            textureBytes = computeTrackedGpuTextureBytes(
                textureBytesUsed = textureBytesUsed,
                mediaTextureBytesUsed = mediaTextureBytesUsed,
                splitSpecularBytes = splitSpecularBytes,
                splitTransmissionThicknessBytes = splitTransmissionThicknessBytes,
                terrainTextureBytes = terrainTextureBytes,
            ),
            geometryBytes = computeTrackedFilamentGeometryBytes(
                primCacheBytes = primCacheGeometryBytes,
                foliageCacheBytes = foliageCacheGeometryBytes,
                meshCacheBytes = meshCacheGeometryBytes,
                riggedMeshCacheBytes = riggedMeshCacheGeometryBytes,
                sculptCacheBytes = sculptCacheGeometryBytes,
                ownedDrawnBytes = ownedDrawnGeometryBytes,
                terrainBytes = terrainGeometryBytes,
                environmentBytes = environmentGeometryBytes,
                waterPrimBytes = waterPrimGeometryBytes,
                parcelOverlayBytes = parcelOverlayGeometryBytes,
                hudBytes = hudGeometryBytes,
                particleBytes = particleGeometryBytes,
                morphTargetBytes = morphTargetGeometryBytes,
            ),
            shadowAndPassBufferBytes = shadowAndPassBufferBytes,
        )
    }
}

/**
 * Unified Filament tracked GPU geometry memory accounting in bytes across the six shared/owned
 * scene geometry pools plus terrain, environment, water prim, parcel overlay, HUD, particle, and
 * avatar morph target buffers.
 */
internal fun computeTrackedFilamentGeometryBytes(
    primCacheBytes: Long,
    foliageCacheBytes: Long,
    meshCacheBytes: Long,
    riggedMeshCacheBytes: Long,
    sculptCacheBytes: Long,
    ownedDrawnBytes: Long,
    terrainBytes: Long = 0L,
    environmentBytes: Long = 0L,
    waterPrimBytes: Long = 0L,
    parcelOverlayBytes: Long = 0L,
    hudBytes: Long = 0L,
    particleBytes: Long = 0L,
    morphTargetBytes: Long = 0L,
): Long = primCacheBytes.coerceAtLeast(0L) +
    foliageCacheBytes.coerceAtLeast(0L) +
    meshCacheBytes.coerceAtLeast(0L) +
    riggedMeshCacheBytes.coerceAtLeast(0L) +
    sculptCacheBytes.coerceAtLeast(0L) +
    ownedDrawnBytes.coerceAtLeast(0L) +
    terrainBytes.coerceAtLeast(0L) +
    environmentBytes.coerceAtLeast(0L) +
    waterPrimBytes.coerceAtLeast(0L) +
    parcelOverlayBytes.coerceAtLeast(0L) +
    hudBytes.coerceAtLeast(0L) +
    particleBytes.coerceAtLeast(0L) +
    morphTargetBytes.coerceAtLeast(0L)

/**
 * Pure-Kotlin sun shadow-map GPU buffer byte estimate aligned with
 * [WorldRendererEnvironmentDelegate.syncSunShadows]: resolves active cascade count via
 * [FilamentRenderPolicy.resolveSunCascadeCount] (honoring `sunCascadeReduction`, GPU overload,
 * battery saver, and [DeviceTier]) and clamps map size to `resolveShadowMapMaxSize`.
 */
internal fun estimateFilamentSunShadowBufferBytes(
    sunShadowsActive: Boolean,
    shadowDetail: Int,
    shadowResolutionScale: Float,
    gpuOverloaded: Boolean,
    batterySaver: Boolean,
    sunCascadeReduction: Int,
    deviceTier: DeviceTier,
): Long {
    if (!sunShadowsActive || shadowDetail <= 0) return 0L
    val cascades = FilamentRenderPolicy.resolveSunCascadeCount(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded,
        batterySaver = batterySaver,
        cascadeReduction = sunCascadeReduction,
        deviceTier = deviceTier,
    )
    if (cascades <= 0) return 0L
    val baseMapSize = when {
        shadowDetail >= 3 -> 2048L
        shadowDetail == 2 -> 1024L
        else -> 512L
    }
    val maxMapSize = FilamentRenderPolicy.resolveShadowMapMaxSize(
        shadowDetail = shadowDetail,
        gpuOverloaded = gpuOverloaded || sunCascadeReduction > 0,
        batterySaver = batterySaver,
        deviceTier = deviceTier,
    ).toLong()
    val scaled = (baseMapSize * shadowResolutionScale.coerceIn(0.5f, 1.5f))
        .toLong()
        .coerceIn(256L, maxMapSize.coerceAtLeast(256L))
    return scaled * scaled * 4L * cascades.toLong()
}

/**
 * Isolates primary or external-only Filament frame CPU work from post-swap secondary display
 * mirroring, idle material warmups, video recorder dispatch, and deferred texture destruction.
 */
internal fun computeFilamentPrimaryCpuWorkNanos(
    workStartNanos: Long,
    primaryFrameEndNanos: Long,
    primarySwapPhaseNanos: Long,
): Long {
    val primaryTotalNanos = (primaryFrameEndNanos - workStartNanos).coerceAtLeast(0L)
    return (primaryTotalNanos - primarySwapPhaseNanos.coerceAtLeast(0L)).coerceAtLeast(0L)
}

/**
 * Estimates GPU byte residency for a Filament `MorphTargetBuffer` storing per-target vertex
 * position deltas (`float4`, 16 bytes/vertex) and/or morphed tangents (`short4`, 8 bytes/vertex).
 */
internal fun estimateMorphTargetBufferGpuBytes(
    vertexCount: Int,
    targetCount: Int,
    withPositions: Boolean,
    withTangents: Boolean,
): Long {
    if (vertexCount <= 0 || targetCount <= 0) return 0L
    var bytesPerVertex = 0L
    if (withPositions) bytesPerVertex += 16L
    if (withTangents) bytesPerVertex += 8L
    return vertexCount.toLong() * targetCount.toLong() * bytesPerVertex
}

internal fun WorldRenderer.particleBatchesGeometryBytes(): Long {
    if (!java.util.Objects.nonNull(particleBatches)) return 0L
    var bytes = 0L
    for (i in 0 until particleBatches.size) bytes += particleBatches[i].batch.estimatedGpuBytes
    return bytes
}

internal fun WorldRenderer.computeFilamentTrackedGeometryBytes(): Long = computeTrackedFilamentGeometryBytes(
    primCacheBytes = primCache.totalEstimatedBytes,
    foliageCacheBytes = foliageCache.totalEstimatedBytes,
    meshCacheBytes = meshCache.totalEstimatedBytes,
    riggedMeshCacheBytes = riggedMeshCache.totalEstimatedBytes,
    sculptCacheBytes = sculptCache.totalEstimatedBytes,
    ownedDrawnBytes = ownedDrawnGeometryTracker.totalBytes,
    terrainBytes = if (java.util.Objects.nonNull(terrain)) terrain.estimatedGeometryBytes else 0L,
    environmentBytes = if (java.util.Objects.nonNull(environmentRenderer)) environmentRenderer.estimatedGeometryBytes else 0L,
    waterPrimBytes = if (java.util.Objects.nonNull(waterPrimRenderer)) waterPrimRenderer.estimatedGeometryBytes else 0L,
    parcelOverlayBytes = parcelOverlayGeometryBytes,
    hudBytes = if (java.util.Objects.nonNull(hudRenderer)) hudRenderer.estimatedGeometryBytes else 0L,
    particleBytes = particleBatchesGeometryBytes(),
    morphTargetBytes = if (java.util.Objects.nonNull(sharedAvatarMorphTargetBufferCache)) {
        sharedAvatarMorphTargetBufferCache.estimatedGpuBytes
    } else {
        0L
    },
)

internal fun WorldRenderer.computeGpuMemoryBreakdown(
    out: FilamentGpuMemoryBreakdown = gpuMemoryBreakdown,
    includeShadowAndPassBuffers: Boolean = true,
): FilamentGpuMemoryBreakdown = FilamentGpuMemoryBreakdown.populate(
    out = out,
    textureBytesUsed = gpuTextures.textureBytesUsed,
    mediaTextureBytesUsed = gpuTextures.mediaTextureBytesUsed,
    splitSpecularBytes = splitSpecularGpuBytes(),
    splitTransmissionThicknessBytes = splitTransmissionThicknessGpuBytes(),
    terrainTextureBytes = terrain.estimatedGpuTextureBytes,
    primCacheGeometryBytes = primCache.totalEstimatedBytes,
    foliageCacheGeometryBytes = foliageCache.totalEstimatedBytes,
    meshCacheGeometryBytes = meshCache.totalEstimatedBytes,
    riggedMeshCacheGeometryBytes = riggedMeshCache.totalEstimatedBytes,
    sculptCacheGeometryBytes = sculptCache.totalEstimatedBytes,
    ownedDrawnGeometryBytes = ownedDrawnGeometryTracker.totalBytes,
    terrainGeometryBytes = if (java.util.Objects.nonNull(terrain)) terrain.estimatedGeometryBytes else 0L,
    environmentGeometryBytes = if (java.util.Objects.nonNull(environmentRenderer)) environmentRenderer.estimatedGeometryBytes else 0L,
    waterPrimGeometryBytes = if (java.util.Objects.nonNull(waterPrimRenderer)) waterPrimRenderer.estimatedGeometryBytes else 0L,
    parcelOverlayGeometryBytes = parcelOverlayGeometryBytes,
    hudGeometryBytes = if (java.util.Objects.nonNull(hudRenderer)) hudRenderer.estimatedGeometryBytes else 0L,
    particleGeometryBytes = particleBatchesGeometryBytes(),
    morphTargetGeometryBytes = if (java.util.Objects.nonNull(sharedAvatarMorphTargetBufferCache)) {
        sharedAvatarMorphTargetBufferCache.estimatedGpuBytes
    } else {
        0L
    },
    shadowAndPassBufferBytes = if (includeShadowAndPassBuffers) estimateShadowAndPassBufferBytes() else 0L,
)
