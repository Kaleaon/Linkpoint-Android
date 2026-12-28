package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy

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
