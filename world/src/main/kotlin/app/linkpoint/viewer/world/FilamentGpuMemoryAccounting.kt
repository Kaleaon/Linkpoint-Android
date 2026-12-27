package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache

/**
 * Populates [out] with Filament's full live GPU memory breakdown using the shared
 * [GpuMemoryBreakdown] category model (matching `GlesWorldRenderer.computeGpuMemoryBreakdown`).
 *
 * Zero-allocation on the render thread when reusing `WorldRenderer.gpuMemoryBreakdown`, and
 * null-safe against partially initialized `Unsafe.allocateInstance` test fixtures.
 */
internal fun WorldRenderer.computeGpuMemoryBreakdown(
    out: GpuMemoryBreakdown = gpuMemoryBreakdown,
    includeShadowAndPassBuffers: Boolean = true,
): GpuMemoryBreakdown {
    val tex: GpuTextures? = gpuTextures
    val legacyBumpLazy: Lazy<FilamentLegacyBumpCache>? = legacyBumpCacheLazy
    val legacyBumpBytes = if (legacyBumpLazy != null && legacyBumpLazy.isInitialized()) {
        legacyBumpLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val refl: ReflectionsManager? = reflections
    val env: EnvironmentRenderer? = environmentRenderer
    val terr: TerrainRenderer? = terrain
    val splitSpecLazy: Lazy<FilamentSplitSpecularCache>? = splitSpecularGpuCacheLazy
    val splitSpecBytes = if (splitSpecLazy != null && splitSpecLazy.isInitialized()) {
        splitSpecLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val splitTransLazy: Lazy<FilamentSplitTransmissionThicknessCache>? = splitTransmissionThicknessGpuCacheLazy
    val splitTransBytes = if (splitTransLazy != null && splitTransLazy.isInitialized()) {
        splitTransLazy.value.estimatedGpuBytes
    } else {
        0L
    }

    val sharedGeometryBytes =
        ((primCache as BoundedGpuGeometryCache<*, *>?)?.totalEstimatedBytes ?: 0L) +
            ((foliageCache as BoundedGpuGeometryCache<*, *>?)?.totalEstimatedBytes ?: 0L) +
            ((meshCache as BoundedGpuGeometryCache<*, *>?)?.totalEstimatedBytes ?: 0L) +
            ((riggedMeshCache as BoundedGpuGeometryCache<*, *>?)?.totalEstimatedBytes ?: 0L) +
            ((sculptCache as BoundedGpuGeometryCache<*, *>?)?.totalEstimatedBytes ?: 0L)
    val ownedGeomTracker: OwnedDrawnGeometryTracker? = ownedDrawnGeometryTracker

    val terrainGeometryBytes = computeTerrainGeometryBytes(terr)
    val weather: WeatherRenderer? = weatherRenderer
    val particles: ArrayList<FilamentParticleBatchSlot>? = particleBatches
    var particleGeometryBytes = 0L
    if (particles != null) {
        for (i in 0 until particles.size) {
            particleGeometryBytes += particles[i].batch.estimatedGeometryBytes
        }
    }
    val environmentGeometryBytes =
        terrainGeometryBytes +
            (env?.estimatedGeometryBytes ?: 0L) +
            (weather?.estimatedGeometryBytes ?: 0L) +
            particleGeometryBytes

    val waterPrims: WaterPrimRenderer? = waterPrimRenderer
    val parcelFaces: ArrayList<GpuFace>? = parcelOverlayFaces
    var parcelOverlayBytes = 0L
    if (parcelFaces != null) {
        for (i in 0 until parcelFaces.size) {
            parcelOverlayBytes += parcelFaces[i].estimatedGpuBytes()
        }
    }
    val hud: HudRenderer? = hudRenderer
    val prefilterPass: CubemapGgxPrefilterPass? = cubemapGgxPrefilterPass
    val morphTargetCache: SharedMorphTargetBufferCache<*>? = sharedAvatarMorphTargetBufferCache

    val shadowTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentShadowTargetBytes() else 0L
    val waterReflectionTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentWaterReflectionTargetBytes() else 0L
    val localProbe: LocalProbeCapturePass? = if (includeShadowAndPassBuffers) localProbeCapturePass else null
    val planarMirrorTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentPlanarMirrorTargetBytes() else 0L
    val refractionTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentRefractionTargetBytes() else 0L
    val sceneDepth: SceneDepthPass? = if (includeShadowAndPassBuffers) sceneDepthPass else null
    val goboAtlas: ProjectorGoboAtlasPass? = if (includeShadowAndPassBuffers) projectorGoboAtlasPass else null

    return GpuMemoryBreakdown.populate(
        out = out,
        cachedTextureBytes = tex?.textureBytesUsed ?: 0L,
        mediaTextureBytes = tex?.mediaTextureBytesUsed ?: 0L,
        legacyBumpTextureBytes = legacyBumpBytes,
        skyIblTextureBytes = refl?.estimatedGpuBytes ?: 0L,
        splitSpecularTextureBytes = splitSpecBytes,
        splitTransmissionThicknessTextureBytes = splitTransBytes,
        environmentTextureBytes = (terr?.estimatedGpuTextureBytes ?: 0L) + (env?.estimatedGpuTextureBytes ?: 0L),
        sharedGeometryCacheBytes = sharedGeometryBytes,
        ownedDrawnGeometryBytes = ownedGeomTracker?.totalBytes ?: 0L,
        environmentGeometryBytes = environmentGeometryBytes,
        waterPrimGeometryBytes = waterPrims?.estimatedGeometryBytes ?: 0L,
        parcelOverlayGeometryBytes = parcelOverlayBytes,
        hudGeometryBytes = hud?.estimatedGeometryBytes ?: 0L,
        postPassGeometryBytes = prefilterPass?.estimatedGeometryBytes ?: 0L,
        morphTargetGeometryBytes = morphTargetCache?.estimatedGpuBytes ?: 0L,
        shadowTargetBytes = shadowTargetBytes,
        postTargetBytes = 0L,
        waterReflectionTargetBytes = waterReflectionTargetBytes,
        localProbeTargetBytes = localProbe?.allocatedTargetBytes ?: 0L,
        planarMirrorTargetBytes = planarMirrorTargetBytes,
        refractionTargetBytes = refractionTargetBytes,
        sceneDepthTargetBytes = sceneDepth?.allocatedTargetBytes ?: 0L,
        projectorGoboAtlasTargetBytes = goboAtlas?.allocatedTargetBytes ?: 0L,
    )
}

internal fun computeTerrainGeometryBytes(terrain: TerrainRenderer?): Long {
    val faces: Array<GpuFace?> = terrain?.chunkFaces ?: return 0L
    var total = 0L
    for (i in 0 until faces.size) {
        val face = faces[i]
        if (face != null) {
            total += face.estimatedGpuBytes()
        }
    }
    return total.coerceAtLeast(0L)
}

internal fun WorldRenderer.estimateFilamentShadowTargetBytes(): Long {
    var bytes = 0L
    val currentStats: WorldStats? = stats
    if (currentStats?.sunShadowsActive == true) {
        val pacing: SharedFramePacingCoordinator? = framePacing
        val tier: DeviceTier = if (java.util.Objects.nonNull(deviceTier)) deviceTier else DeviceTier.STANDARD
        bytes += estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = effectiveShadowDetail,
            shadowResolutionScale = shadowResolutionScale,
            gpuOverloaded = pacing?.isGpuOverloaded == true,
            batterySaver = pacing?.effectiveBatterySaver == true,
            sunCascadeReduction = pacing?.currentBudget?.sunCascadeReduction ?: 0,
            deviceTier = tier,
        )
    }
    val projPass: ProjectorShadowPass? = projectorShadowPass
    bytes += projPass?.allocatedTargetBytes ?: 0L
    return bytes
}

internal fun WorldRenderer.estimateFilamentRefractionTargetBytes(): Long {
    val monoPass: RefractionPass? = refractionPass
    return StereoRefractionPassScope.estimateRefractionPassBufferBytes(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        monoReady = monoPass?.isReady == true,
        leftReady = refractionPassLeft?.isReady == true,
        rightReady = refractionPassRight?.isReady == true,
    )
}

internal fun WorldRenderer.estimateFilamentPlanarMirrorTargetBytes(): Long {
    val mirrorPass: PlanarMirrorPass? = planarMirrorPass
    if (mirrorPass?.isReady != true || viewportWidth <= 0 || viewportHeight <= 0) return 0L
    val mw = (viewportWidth / 2L).coerceAtLeast(1L)
    val mh = (viewportHeight / 2L).coerceAtLeast(1L)
    return mw * mh * 4L
}

internal fun WorldRenderer.estimateFilamentWaterReflectionTargetBytes(): Long {
    val waterReflPass: WaterPlanarReflectionPass? = waterPlanarReflectionPass
    if (waterReflPass?.isReady != true || viewportWidth <= 0 || viewportHeight <= 0) return 0L
    val (ww, wh) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
    return ww.toLong() * wh.toLong() * 8L
}
