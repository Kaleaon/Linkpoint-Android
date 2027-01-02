package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDepthOfFieldPlan
import app.linkpoint.core.scene.FilamentPostProcessPlan
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentTaaQualityPlan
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
    val ormRepackLazy: Lazy<FilamentOrmRepackCache>? = ormRepackGpuCacheLazy
    val ormRepackBytes = if (ormRepackLazy != null && ormRepackLazy.isInitialized()) {
        ormRepackLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val splitClearcoatLazy: Lazy<FilamentSplitClearcoatCache>? = splitClearcoatGpuCacheLazy
    val splitClearcoatBytes = if (splitClearcoatLazy != null && splitClearcoatLazy.isInitialized()) {
        splitClearcoatLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val splitSheenLazy: Lazy<FilamentSplitSheenCache>? = splitSheenGpuCacheLazy
    val splitSheenBytes = if (splitSheenLazy != null && splitSheenLazy.isInitialized()) {
        splitSheenLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val clearcoatIridLazy: Lazy<FilamentClearcoatIridescenceCache>? = clearcoatIridescenceGpuCacheLazy
    val clearcoatIridBytes = if (clearcoatIridLazy != null && clearcoatIridLazy.isInitialized()) {
        clearcoatIridLazy.value.estimatedGpuBytes
    } else {
        0L
    }
    val diffuseTransLazy: Lazy<FilamentDiffuseTransmissionCache>? = diffuseTransmissionGpuCacheLazy
    val diffuseTransBytes = if (diffuseTransLazy != null && diffuseTransLazy.isInitialized()) {
        diffuseTransLazy.value.estimatedGpuBytes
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

    var terrainGeometryBytes = computeTerrainGeometryBytes(terr)
    var terrainTextureBytes = terr?.estimatedGpuTextureBytes ?: 0L
    val coordinator: MultiRegionTerrainCoordinator<TerrainRenderer>? = terrainCoordinator
    coordinator?.forEachNeighbor { neighbor ->
        terrainGeometryBytes += computeTerrainGeometryBytes(neighbor)
        terrainTextureBytes += neighbor.estimatedGpuTextureBytes
    }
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
    val physicsOverlay: FilamentPhysicsOverlayRenderer? = physicsOverlayRenderer
    val renderMetadataOverlay: FilamentRenderMetadataOverlayRenderer? = renderMetadataOverlayRenderer
    val arrayGhostOverlay: FilamentArrayGhostOverlayRenderer? = arrayGhostOverlayRenderer
    val sitTargetGhostOverlay: FilamentSitTargetGhostOverlayRenderer? = sitTargetGhostOverlayRenderer
    val debugMarkerGeometryBytes =
        (beaconFace?.estimatedGpuBytes() ?: 0L) +
            (objectUpdateBlipFace?.estimatedGpuBytes() ?: 0L)
    val prefilterPass: CubemapGgxPrefilterPass? = cubemapGgxPrefilterPass
    val morphTargetCache: SharedMorphTargetBufferCache<*>? = sharedAvatarMorphTargetBufferCache

    val shadowTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentShadowTargetBytes() else 0L
    val postTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentPostTargetBytes() else 0L
    val waterReflectionTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentWaterReflectionTargetBytes() else 0L
    val localProbe: LocalProbeCapturePass? = if (includeShadowAndPassBuffers) localProbeCapturePass else null
    val planarMirrorTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentPlanarMirrorTargetBytes() else 0L
    val refractionTargetBytes = if (includeShadowAndPassBuffers) estimateFilamentRefractionTargetBytes() else 0L
    val sceneDepth: SceneDepthPass? = if (includeShadowAndPassBuffers) sceneDepthPass else null
    val goboAtlas: ProjectorGoboAtlasPass? = if (includeShadowAndPassBuffers) projectorGoboAtlasPass else null
    val godRays: GodRaysPass? = if (includeShadowAndPassBuffers) godRaysPass else null

    return GpuMemoryBreakdown.populate(
        out = out,
        cachedTextureBytes = tex?.textureBytesUsed ?: 0L,
        mediaTextureBytes = tex?.mediaTextureBytesUsed ?: 0L,
        legacyBumpTextureBytes = legacyBumpBytes,
        skyIblTextureBytes = refl?.estimatedGpuBytes ?: 0L,
        splitSpecularTextureBytes = splitSpecBytes + diffuseTransBytes,
        splitTransmissionThicknessTextureBytes = splitTransBytes,
        ormRepackTextureBytes = ormRepackBytes + clearcoatIridBytes,
        splitClearcoatTextureBytes = splitClearcoatBytes,
        splitSheenTextureBytes = splitSheenBytes,
        environmentTextureBytes = terrainTextureBytes + (env?.estimatedGpuTextureBytes ?: 0L),
        sharedGeometryCacheBytes = sharedGeometryBytes,
        ownedDrawnGeometryBytes = ownedGeomTracker?.totalBytes ?: 0L,
        environmentGeometryBytes = environmentGeometryBytes,
        waterPrimGeometryBytes = waterPrims?.estimatedGeometryBytes ?: 0L,
        parcelOverlayGeometryBytes = parcelOverlayBytes,
        physicsOverlayGeometryBytes = physicsOverlay?.estimatedGeometryBytes ?: 0L,
        renderMetadataOverlayGeometryBytes = renderMetadataOverlay?.estimatedGeometryBytes ?: 0L,
        arrayGhostOverlayGeometryBytes = arrayGhostOverlay?.estimatedGeometryBytes ?: 0L,
        sitTargetGhostOverlayGeometryBytes = sitTargetGhostOverlay?.estimatedGeometryBytes ?: 0L,
        debugMarkerGeometryBytes = debugMarkerGeometryBytes,
        hudGeometryBytes = hud?.estimatedGeometryBytes ?: 0L,
        postPassGeometryBytes = prefilterPass?.estimatedGeometryBytes ?: 0L,
        morphTargetGeometryBytes = morphTargetCache?.estimatedGpuBytes ?: 0L,
        shadowTargetBytes = shadowTargetBytes,
        postTargetBytes = postTargetBytes,
        waterReflectionTargetBytes = waterReflectionTargetBytes,
        localProbeTargetBytes = localProbe?.allocatedTargetBytes ?: 0L,
        planarMirrorTargetBytes = planarMirrorTargetBytes,
        refractionTargetBytes = refractionTargetBytes,
        sceneDepthTargetBytes = sceneDepth?.allocatedTargetBytes ?: 0L,
        projectorGoboAtlasTargetBytes = goboAtlas?.allocatedTargetBytes ?: 0L,
        godRaysTargetBytes = godRays?.allocatedTargetBytes ?: 0L,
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

private const val DEFAULT_RENDER_SCALE_PERCENT: Int = 100
private const val MIN_RENDER_SCALE_PERCENT: Int = 25
private const val HDR_COLOR_LOW_MEDIUM_BPP: Long = 4L
private const val HDR_COLOR_HIGH_ULTRA_BPP: Long = 8L
private const val SCENE_DEPTH_BPP: Long = 4L
private const val SSAO_TARGET_BPP: Long = 4L
private const val MOTION_VECTOR_BPP: Long = 4L
private const val DEFAULT_FALLBACK_BLOOM_LEVELS: Int = 4
private const val MAX_BLOOM_LEVELS: Int = 11

/**
 * Estimates Filament offscreen post-processing render-target VRAM bytes from retained
 * [WorldRenderer] viewport and pass state without allocating on the render thread.
 *
 * Null-safe against partially initialized `Unsafe.allocateInstance` test fixtures.
 */
internal fun WorldRenderer.estimateFilamentPostTargetBytes(): Long {
    val currentStats: WorldStats? = stats
    val postProcessingEnabled: Boolean? = appliedPostProcessingEnabled
    val postProcessPlan: FilamentPostProcessPlan? = appliedPostProcessPlan
    val dofPlan: FilamentDepthOfFieldPlan? = appliedDofPlan
    val taaOptions: FilamentTaaQualityPlan? = appliedResolvedTaaOptions
    val ssaoOptions: ResolvedWorldViewSsaoOptions? = appliedResolvedSsaoOptions
    val qualityPost: WorldRenderOptimization.QualityPostOptionsProfile? = appliedQualityPostOptions
    return estimateFilamentPostTargetBytes(
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        maxRenderScalePercent = currentStats?.maxRenderScalePercent ?: DEFAULT_RENDER_SCALE_PERCENT,
        dynamicResolutionEnabled = appliedDynamicResolutionEnabled,
        postProcessingEnabled = postProcessingEnabled,
        postProcessPlan = postProcessPlan,
        bloomEnabled = appliedBloomEnabled,
        dofEnabled = appliedDofEnabled,
        dofPlan = dofPlan,
        resolvedTaaOptions = taaOptions,
        resolvedSsaoOptions = ssaoOptions,
        qualityPostOptions = qualityPost,
    )
}

/**
 * Pure-Kotlin, zero-allocation VRAM estimate for Filament post-processing offscreen targets
 * (HDR scene color, scene depth, bloom mip chain, DoF, TAA, SSAO, and SSR), following the same
 * pixel-size accounting pattern as `GlesPostBloomPass.computeAllocatedTargetBytes`.
 */
internal fun estimateFilamentPostTargetBytes(
    viewportWidth: Int,
    viewportHeight: Int,
    maxRenderScalePercent: Int = DEFAULT_RENDER_SCALE_PERCENT,
    dynamicResolutionEnabled: Boolean = false,
    postProcessingEnabled: Boolean? = null,
    postProcessPlan: FilamentPostProcessPlan? = null,
    bloomEnabled: Boolean = false,
    dofEnabled: Boolean = false,
    dofPlan: FilamentDepthOfFieldPlan? = null,
    resolvedTaaOptions: FilamentTaaQualityPlan? = null,
    resolvedSsaoOptions: ResolvedWorldViewSsaoOptions? = null,
    qualityPostOptions: WorldRenderOptimization.QualityPostOptionsProfile? = null,
): Long {
    if (viewportWidth <= 0 || viewportHeight <= 0) return 0L
    val postEnabled = postProcessingEnabled ?: postProcessPlan?.postProcessingEnabled ?: false
    if (!postEnabled) return 0L

    val scalePercent = if (dynamicResolutionEnabled) {
        maxRenderScalePercent.coerceIn(MIN_RENDER_SCALE_PERCENT, DEFAULT_RENDER_SCALE_PERCENT)
    } else {
        DEFAULT_RENDER_SCALE_PERCENT
    }
    val renderWidth = ((viewportWidth.toLong() * scalePercent.toLong() + 50L) / 100L).coerceAtLeast(1L)
    val renderHeight = ((viewportHeight.toLong() * scalePercent.toLong() + 50L) / 100L).coerceAtLeast(1L)
    val fullPixels = renderWidth * renderHeight
    val halfPixels = (renderWidth / 2L).coerceAtLeast(1L) * (renderHeight / 2L).coerceAtLeast(1L)

    val hdrQuality = qualityPostOptions?.hdrColorBufferQuality ?: FilamentQualityLevel.MEDIUM
    val hdrColorBpp = when (hdrQuality) {
        FilamentQualityLevel.HIGH,
        FilamentQualityLevel.ULTRA,
        -> HDR_COLOR_HIGH_ULTRA_BPP

        FilamentQualityLevel.LOW,
        FilamentQualityLevel.MEDIUM,
        -> HDR_COLOR_LOW_MEDIUM_BPP
    }

    // Main offscreen HDR scene color + depth buffers.
    var total = fullPixels * hdrColorBpp + fullPixels * SCENE_DEPTH_BPP

    // Bloom mip chain (short-edge resolution & mip levels from FilamentPostProcessPlan, or half-res fallback).
    val effectiveBloomEnabled = bloomEnabled || postProcessPlan?.bloomEnabled == true
    if (effectiveBloomEnabled) {
        var mipW: Long
        var mipH: Long
        val levels: Int
        if (postProcessPlan != null) {
            if (postProcessPlan.bloomResolution > 0 && postProcessPlan.bloomLevels > 0) {
                val shortEdge = minOf(renderWidth, renderHeight)
                val targetShort = minOf(postProcessPlan.bloomResolution.toLong(), shortEdge).coerceAtLeast(1L)
                mipW = if (renderWidth <= renderHeight) {
                    targetShort
                } else {
                    ((renderWidth * targetShort + shortEdge / 2L) / shortEdge).coerceAtLeast(1L)
                }
                mipH = if (renderHeight <= renderWidth) {
                    targetShort
                } else {
                    ((renderHeight * targetShort + shortEdge / 2L) / shortEdge).coerceAtLeast(1L)
                }
                levels = postProcessPlan.bloomLevels.coerceIn(1, MAX_BLOOM_LEVELS)
            } else {
                mipW = 0L
                mipH = 0L
                levels = 0
            }
        } else {
            mipW = (renderWidth / 2L).coerceAtLeast(1L)
            mipH = (renderHeight / 2L).coerceAtLeast(1L)
            levels = DEFAULT_FALLBACK_BLOOM_LEVELS
        }
        var bloomPixels = 0L
        for (level in 0 until levels) {
            bloomPixels += mipW * mipH
            if (mipW <= 2L || mipH <= 2L) break
            mipW = (mipW / 2L).coerceAtLeast(1L)
            mipH = (mipH / 2L).coerceAtLeast(1L)
        }
        total += bloomPixels * hdrColorBpp
    }

    // Depth of Field: 2 ping-pong gather targets at full (nativeResolution) or half resolution.
    val effectiveDofEnabled = dofEnabled || dofPlan?.enabled == true
    if (effectiveDofEnabled) {
        val dofPixels = if (dofPlan?.nativeResolution == true) fullPixels else halfPixels
        total += dofPixels * hdrColorBpp * 2L
    }

    // Temporal Anti-Aliasing: full-res history buffer + optional motion vectors target.
    val effectiveTaaEnabled = resolvedTaaOptions?.enabled == true || qualityPostOptions?.taaEnabled == true
    if (effectiveTaaEnabled) {
        total += fullPixels * hdrColorBpp
        if (qualityPostOptions?.taaMotionVectorsEnabled == true) {
            total += fullPixels * MOTION_VECTOR_BPP
        }
    }

    // SSAO: 2 RGBA8 ping-pong targets (AO + bilateral blur) at half or full resolution.
    val effectiveSsaoEnabled = resolvedSsaoOptions?.enabled == true || qualityPostOptions?.ssaoEnabled == true
    if (effectiveSsaoEnabled) {
        val ssaoRes = resolvedSsaoOptions?.resolution ?: qualityPostOptions?.ssaoResolution ?: 0.5f
        val ssaoPixels = if (ssaoRes >= 0.75f) fullPixels else halfPixels
        total += ssaoPixels * SSAO_TARGET_BPP * 2L
    }

    // Screen-Space Reflections: half-res color reflection target.
    if (qualityPostOptions?.ssrEnabled == true) {
        total += halfPixels * hdrColorBpp
    }

    return total
}
