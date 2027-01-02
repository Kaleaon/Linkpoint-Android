package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import com.google.android.filament.*

internal inline fun <T> accumulateDrawnCollectionLoad(
    entries: Iterable<T>,
    faceCountOf: (T) -> Int,
    faceIndexCountAt: (T, Int) -> Int,
    appliedHiddenOf: (T) -> BooleanArray,
    onVisibleFace: (triangles: Int) -> Unit,
) {
    for (entry in entries) {
        val count = faceCountOf(entry)
        val hidden = appliedHiddenOf(entry)
        for (i in 0 until count) {
            if (i < hidden.size && hidden[i]) continue
            onVisibleFace(faceIndexCountAt(entry, i) / 3)
        }
    }
}

internal inline fun <K, T> accumulateVisibleDrawnMapLoad(
    entries: Map<K, T>,
    visibleKeys: Set<K>?,
    faceCountOf: (T) -> Int,
    faceIndexCountAt: (T, Int) -> Int,
    appliedHiddenOf: (T) -> BooleanArray,
    onVisibleFace: (entry: T, triangles: Int) -> Unit,
) {
    for ((key, entry) in entries) {
        if (visibleKeys != null && key !in visibleKeys) continue
        val count = faceCountOf(entry)
        val hidden = appliedHiddenOf(entry)
        for (i in 0 until count) {
            if (i < hidden.size && hidden[i]) continue
            onVisibleFace(entry, faceIndexCountAt(entry, i) / 3)
        }
    }
}

internal inline fun <B> accumulateVisibleStaticPoolLoad(
    forEachBatch: ((B) -> Unit) -> Unit,
    visibleLocalIds: Set<Long>?,
    crossinline memberIdsOf: (B) -> LongArray,
    crossinline activeCountOf: (B) -> Int,
    crossinline faceCountOf: (B) -> Int,
    crossinline faceIndexCountAt: (B, Int) -> Int,
    crossinline onVisibleBatch: (batch: B, drawCalls: Int, triangles: Int) -> Unit,
) {
    forEachBatch { batch ->
        val visibleMembers = if (visibleLocalIds == null) {
            activeCountOf(batch).coerceAtLeast(0)
        } else {
            val ids = memberIdsOf(batch)
            var matched = 0
            for (i in 0 until ids.size) {
                val id = ids[i]
                if (id != StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID && id in visibleLocalIds) {
                    matched++
                }
            }
            matched
        }
        if (visibleMembers <= 0) return@forEachBatch
        val faceCount = faceCountOf(batch).coerceAtLeast(0)
        if (faceCount == 0) return@forEachBatch
        var perInstanceTris = 0
        for (i in 0 until faceCount) {
            perInstanceTris += faceIndexCountAt(batch, i).coerceAtLeast(0) / 3
        }
        onVisibleBatch(batch, faceCount, perInstanceTris * visibleMembers)
    }
}

internal fun computeFilamentCameraDrawLoadSignature(
    camX: Float,
    camY: Float,
    camZ: Float,
    targetX: Float,
    targetY: Float,
    targetZ: Float,
    fovDegrees: Float,
): Long {
    val qx = (camX * 4f).toInt().toLong()
    val qy = (camY * 4f).toInt().toLong()
    val qz = (camZ * 4f).toInt().toLong()
    val fx = ((targetX - camX) * 64f).toInt().toLong()
    val fy = ((targetY - camY) * 64f).toInt().toLong()
    val fz = ((targetZ - camZ) * 64f).toInt().toLong()
    val qFov = (fovDegrees * 4f).toInt().toLong()
    var h = 1125899906842597L
    h = 31L * h + qx
    h = 31L * h + qy
    h = 31L * h + qz
    h = 31L * h + fx
    h = 31L * h + fy
    h = 31L * h + fz
    h = 31L * h + qFov
    return h
}

internal fun refreshVisibleCandidateIdsFromFrustum(
    scene: SceneStore,
    residentIds: Iterable<Long>,
    culler: FrustumCuller,
    outVisibleIds: MutableSet<Long>,
): Boolean {
    val previousCount = outVisibleIds.size
    var changed = false
    for (id in residentIds) {
        val obj = scene.get(id) ?: continue
        val radius = maxOf(obj.scale.x, obj.scale.y, obj.scale.z, 0.5f) * 0.87f
        val visible = culler.intersectsSphere(obj.position.x, obj.position.y, obj.position.z, radius)
        if (visible) {
            if (outVisibleIds.add(id)) {
                changed = true
            }
        } else {
            if (outVisibleIds.remove(id)) {
                changed = true
            }
        }
    }
    return changed || outVisibleIds.size != previousCount
}

internal inline fun refreshVisibleDrawLoadIfCameraChanged(
    pose: CameraPose,
    fovDegrees: Float,
    lastCameraSignature: Long,
    hasVisibleCandidateSnapshot: Boolean,
    scene: SceneStore,
    drawnResidentIds: Iterable<Long>,
    staticResidentIds: Iterable<Long>,
    culler: FrustumCuller?,
    outVisibleIds: MutableSet<Long>,
    onSignatureUpdated: (Long) -> Unit,
    onSnapshotEstablished: () -> Unit,
    recomputeDrawnLoadMetrics: () -> Unit,
): Boolean {
    if (culler == null) return false
    val signature = computeFilamentCameraDrawLoadSignature(
        camX = pose.eye.x,
        camY = pose.eye.y,
        camZ = pose.eye.z,
        targetX = pose.center.x,
        targetY = pose.center.y,
        targetZ = pose.center.z,
        fovDegrees = fovDegrees,
    )
    if (signature == lastCameraSignature && hasVisibleCandidateSnapshot) {
        return false
    }
    onSignatureUpdated(signature)
    val drawnChanged = refreshVisibleCandidateIdsFromFrustum(
        scene = scene,
        residentIds = drawnResidentIds,
        culler = culler,
        outVisibleIds = outVisibleIds,
    )
    val staticChanged = refreshVisibleCandidateIdsFromFrustum(
        scene = scene,
        residentIds = staticResidentIds,
        culler = culler,
        outVisibleIds = outVisibleIds,
    )
    if (drawnChanged || staticChanged || !hasVisibleCandidateSnapshot) {
        onSnapshotEstablished()
        recomputeDrawnLoadMetrics()
        return true
    }
    return false
}

internal fun WorldRendererFrameLoopDelegate.refreshVisibleDrawLoadForTelemetrySnapshotImpl() {
    with(host) {
        if (destroyed) return
        val refreshed = refreshVisibleDrawLoadIfCameraChanged(
            pose = lastCameraPose,
            fovDegrees = fovDegrees,
            lastCameraSignature = lastDrawLoadCameraSignature,
            hasVisibleCandidateSnapshot = hasVisibleCandidateSnapshot,
            scene = session.scene,
            drawnResidentIds = drawn.keys,
            staticResidentIds = staticInstancePool.stickyPool.memberToBatch.keys,
            culler = frustumCuller,
            outVisibleIds = lastVisibleCandidateIds,
            onSignatureUpdated = { lastDrawLoadCameraSignature = it },
            onSnapshotEstablished = { hasVisibleCandidateSnapshot = true },
            recomputeDrawnLoadMetrics = ::recomputeDrawnLoadMetrics,
        )
        if (refreshed) {
            val drawLoad = computeTotalFrameDrawLoad()
            frameTelemetry.recordDrawLoad(
                drawCalls = drawLoad.mainPassDrawCalls,
                triangleCount = drawLoad.mainPassTriangleCount,
                offscreenDrawCalls = drawLoad.offscreenDrawCalls,
                offscreenTriangleCount = drawLoad.offscreenTriangleCount,
            )
        }
    }
}

internal fun WorldRendererFrameLoopDelegate.recomputeDrawnLoadMetricsImpl() {
    with(host) {
        val visibleFilter: Set<Long>? = if (hasVisibleCandidateSnapshot) lastVisibleCandidateIds else null
        var calls = 0
        var tris = 0
        var shadowCalls = 0
        var shadowTris = 0
        accumulateVisibleStaticPoolLoad(
            forEachBatch = staticInstancePool.stickyPool::forEachBatch,
            visibleLocalIds = visibleFilter,
            memberIdsOf = { it.memberIds },
            activeCountOf = { it.activeCount },
            faceCountOf = { it.faces.size },
            faceIndexCountAt = { batch, i -> batch.faces[i].indexCount },
        ) { batch, batchCalls, batchTris ->
            calls += batchCalls
            tris += batchTris
            if (batch.key.castShadows) {
                shadowCalls += batchCalls
                shadowTris += batchTris
            }
        }
        accumulateVisibleDrawnMapLoad(
            entries = drawn,
            visibleKeys = visibleFilter,
            faceCountOf = { it.faces.size },
            faceIndexCountAt = { d, i -> d.faces[i].indexCount },
            appliedHiddenOf = { it.appliedHidden },
        ) { entry, faceTris ->
            calls++
            tris += faceTris
            if (entry.appliedCastShadows) {
                shadowCalls++
                shadowTris += faceTris
            }
        }
        accumulateVisibleDrawnMapLoad(
            entries = neighborDrawn,
            visibleKeys = null,
            faceCountOf = { it.faces.size },
            faceIndexCountAt = { d, i -> d.faces[i].indexCount },
            appliedHiddenOf = { it.appliedHidden },
        ) { entry, faceTris ->
            calls++
            tris += faceTris
            if (entry.appliedCastShadows) {
                shadowCalls++
                shadowTris += faceTris
            }
        }
        cachedDrawnDrawCalls = calls
        cachedDrawnTriangleCount = tris
        cachedShadowCasterDrawCalls = shadowCalls
        cachedShadowCasterTriangleCount = shadowTris
    }
}

internal fun populateFilamentFrameDrawLoad(
    out: FilamentDrawLoadAccumulator,
    primAndAvatarDrawCalls: Int,
    primAndAvatarTriangles: Int,
    rootTerrainDrawCalls: Int,
    rootTerrainTriangles: Int,
    neighborTerrainDrawCalls: Int,
    neighborTerrainTriangles: Int,
    skyAndWaterDrawCalls: Int,
    skyAndWaterTriangles: Int,
    particleDrawCalls: Int,
    particleTriangles: Int,
    hudDrawCalls: Int,
    hudTriangles: Int,
    parcelOverlayFaceCount: Int,
    parcelOverlayTriangles: Int,
    physicsOverlayDrawCalls: Int,
    physicsOverlayTriangles: Int,
    arrayGhostOverlayDrawCalls: Int,
    arrayGhostOverlayTriangles: Int,
    sitTargetGhostOverlayDrawCalls: Int = 0,
    sitTargetGhostOverlayTriangles: Int = 0,
    renderMetadataOverlayDrawCalls: Int,
    beaconAddedToScene: Boolean,
    beaconEntity: Int,
    beaconFaceIndexCount: Int,
    categoryBeaconInScene: List<Boolean>,
    objectUpdateBlipInScene: List<Boolean>,
    objectUpdateBlipFaceIndexCount: Int,
    shadowCasterDrawCalls: Int = 0,
    shadowCasterTriangles: Int = 0,
    sunShadowCascadeCount: Int = 0,
    projectorShadowSlotCount: Int = 0,
    localProbeSceneRedraw: Boolean = false,
    planarMirrorRedraw: Boolean = false,
    waterPlanarReflectionRedraw: Boolean = false,
    refractionPassCount: Int = 0,
    sceneDepthRedraw: Boolean = false,
): FilamentDrawLoadAccumulator {
    var overlayCalls =
        parcelOverlayFaceCount.coerceAtLeast(0) +
            physicsOverlayDrawCalls.coerceAtLeast(0) +
            arrayGhostOverlayDrawCalls.coerceAtLeast(0) +
            sitTargetGhostOverlayDrawCalls.coerceAtLeast(0) +
            renderMetadataOverlayDrawCalls.coerceAtLeast(0)
    var overlayTris =
        parcelOverlayTriangles.coerceAtLeast(0) +
            physicsOverlayTriangles.coerceAtLeast(0) +
            arrayGhostOverlayTriangles.coerceAtLeast(0) +
            sitTargetGhostOverlayTriangles.coerceAtLeast(0)

    val beaconFaceTris = beaconFaceIndexCount.coerceAtLeast(0) / 3
    if (beaconAddedToScene && beaconEntity != 0) {
        overlayCalls++
        overlayTris += beaconFaceTris
    }
    for (i in 0 until categoryBeaconInScene.size) {
        if (categoryBeaconInScene[i]) {
            overlayCalls++
            overlayTris += beaconFaceTris
        }
    }
    val blipFaceTris = objectUpdateBlipFaceIndexCount.coerceAtLeast(0) / 3
    for (i in 0 until objectUpdateBlipInScene.size) {
        if (objectUpdateBlipInScene[i]) {
            overlayCalls++
            overlayTris += blipFaceTris
        }
    }

    val terrainCalls = rootTerrainDrawCalls.coerceAtLeast(0) + neighborTerrainDrawCalls.coerceAtLeast(0)
    val terrainTris = rootTerrainTriangles.coerceAtLeast(0) + neighborTerrainTriangles.coerceAtLeast(0)
    val safePrimCalls = primAndAvatarDrawCalls.coerceAtLeast(0)
    val safePrimTris = primAndAvatarTriangles.coerceAtLeast(0)
    val safeSkyWaterCalls = skyAndWaterDrawCalls.coerceAtLeast(0)
    val safeSkyWaterTris = skyAndWaterTriangles.coerceAtLeast(0)

    val shadowPasses = sunShadowCascadeCount.coerceAtLeast(0) + projectorShadowSlotCount.coerceAtLeast(0)
    val shadowPassCalls = shadowCasterDrawCalls.coerceAtLeast(0) + terrainCalls
    val shadowPassTris = shadowCasterTriangles.coerceAtLeast(0) + terrainTris

    val reflectionAndProbePasses =
        (if (localProbeSceneRedraw) 1 else 0) +
            (if (planarMirrorRedraw) 1 else 0) +
            (if (waterPlanarReflectionRedraw) 1 else 0) +
            refractionPassCount.coerceAtLeast(0)
    val worldColorPassCalls = safePrimCalls + terrainCalls + safeSkyWaterCalls
    val worldColorPassTris = safePrimTris + terrainTris + safeSkyWaterTris

    val depthPassCalls = if (sceneDepthRedraw) safePrimCalls + terrainCalls else 0
    val depthPassTris = if (sceneDepthRedraw) safePrimTris + terrainTris else 0

    val offscreenCalls = shadowPasses * shadowPassCalls + reflectionAndProbePasses * worldColorPassCalls + depthPassCalls
    val offscreenTris = shadowPasses * shadowPassTris + reflectionAndProbePasses * worldColorPassTris + depthPassTris

    return out.populate(
        primAndAvatarDrawCalls = safePrimCalls,
        primAndAvatarTriangles = safePrimTris,
        terrainDrawCalls = terrainCalls,
        terrainTriangles = terrainTris,
        skyAndWaterDrawCalls = safeSkyWaterCalls,
        skyAndWaterTriangles = safeSkyWaterTris,
        particleDrawCalls = particleDrawCalls,
        particleTriangles = particleTriangles,
        hudDrawCalls = hudDrawCalls,
        hudTriangles = hudTriangles,
        overlayDrawCalls = overlayCalls,
        overlayTriangles = overlayTris,
        offscreenDrawCalls = offscreenCalls,
        offscreenTriangles = offscreenTris,
    )
}

internal fun WorldRendererFrameLoopDelegate.computeTotalFrameDrawLoad(out: FilamentDrawLoadAccumulator = host.frameDrawLoad): FilamentDrawLoadAccumulator {
    with(host) {
        var particleCalls = weatherRenderer.activeDrawCalls
        var particleTris = weatherRenderer.activeTriangleCount
        for (i in 0 until particleBatches.size) {
            val batch = particleBatches[i].batch
            particleCalls += batch.activeDrawCalls
            particleTris += batch.activeTriangleCount
        }
        var neighborTerrainCalls = 0
        var neighborTerrainTris = 0
        terrainCoordinator.forEachNeighbor { neighborTerrain ->
            neighborTerrainCalls += neighborTerrain.activeDrawCalls
            neighborTerrainTris += neighborTerrain.activeTriangleCount
        }
        var parcelOverlayTris = 0
        for (i in 0 until parcelOverlayFaces.size) {
            parcelOverlayTris += parcelOverlayFaces[i].indexCount / 3
        }
        return populateFilamentFrameDrawLoad(
            out = out,
            primAndAvatarDrawCalls = cachedDrawnDrawCalls,
            primAndAvatarTriangles = cachedDrawnTriangleCount,
            rootTerrainDrawCalls = terrain.activeDrawCalls,
            rootTerrainTriangles = terrain.activeTriangleCount,
            neighborTerrainDrawCalls = neighborTerrainCalls,
            neighborTerrainTriangles = neighborTerrainTris,
            skyAndWaterDrawCalls = environmentRenderer.activeDrawCalls + waterPrimRenderer.activeDrawCalls,
            skyAndWaterTriangles = environmentRenderer.activeTriangleCount + waterPrimRenderer.activeTriangleCount,
            particleDrawCalls = particleCalls,
            particleTriangles = particleTris,
            hudDrawCalls = hudRenderer.activeDrawCalls,
            hudTriangles = hudRenderer.activeTriangleCount,
            parcelOverlayFaceCount = parcelOverlayFaces.size,
            parcelOverlayTriangles = parcelOverlayTris,
            physicsOverlayDrawCalls = physicsOverlayRenderer.activeDrawCalls,
            physicsOverlayTriangles = physicsOverlayRenderer.activeTriangleCount,
            arrayGhostOverlayDrawCalls = arrayGhostOverlayRenderer.activeDrawCalls,
            arrayGhostOverlayTriangles = arrayGhostOverlayRenderer.activeTriangleCount,
            sitTargetGhostOverlayDrawCalls = sitTargetGhostOverlayRenderer.activeDrawCalls,
            sitTargetGhostOverlayTriangles = sitTargetGhostOverlayRenderer.activeTriangleCount,
            renderMetadataOverlayDrawCalls = renderMetadataOverlayRenderer.activeDrawCalls,
            beaconAddedToScene = beaconAddedToScene,
            beaconEntity = beaconEntity,
            beaconFaceIndexCount = beaconFace?.indexCount ?: 0,
            categoryBeaconInScene = categoryBeaconInScene,
            objectUpdateBlipInScene = objectUpdateBlipInScene,
            objectUpdateBlipFaceIndexCount = objectUpdateBlipFace?.indexCount ?: 0,
            shadowCasterDrawCalls = cachedShadowCasterDrawCalls,
            shadowCasterTriangles = cachedShadowCasterTriangleCount,
            sunShadowCascadeCount = if (stats.sunShadowsActive) appliedSunCascades.coerceAtLeast(0) else 0,
            projectorShadowSlotCount = lastFrameOffscreenProjectorShadowSlots,
            localProbeSceneRedraw = lastFrameOffscreenLocalProbeSceneRedraw,
            planarMirrorRedraw = lastFrameOffscreenMirrorRedraw,
            waterPlanarReflectionRedraw = lastFrameOffscreenWaterReflectionRedraw,
            refractionPassCount = lastFrameOffscreenRefractionPasses,
            sceneDepthRedraw = lastFrameOffscreenSceneDepthRedraw,
        )
    }
}

internal fun WorldRendererFrameLoopDelegate.estimateShadowAndPassBufferBytesImpl(): Long = host.computeGpuMemoryBreakdown().passBufferBytes

internal fun WorldRendererFrameLoopDelegate.publishFrameTelemetryStats(frameCount: Int, avgFrameMs: Float, nowNanos: Long) {
    with(host) {
        refreshVisibleDrawLoadForTelemetrySnapshot()
        val snap = frameTelemetry.snapshot(nowNanos)
        val sim = session.simTelemetry.value
        val circuit = session.currentCircuit
        val liveRtt = sim.pingRttMs ?: circuit?.lastPingRttMs?.takeIf { it >= 0L }
        val liveLoss = if (sim.hasLiveSample) sim.packetLossRatio else circuit?.telemetrySnapshot()?.windowPacketLossRatio
        val j2k = app.linkpoint.core.image.J2kDecoder.telemetrySnapshot()
        val thermalGov = framePacing.buildThermalGovernorTelemetry(displayPowerMonitor.telemetry.value.powerState)
        val fallbackMem = if (snap.trackedGpuMemoryMb > 0) null else computeGpuMemoryBreakdown()
        val trackedGpuMb = if (fallbackMem == null) snap.trackedGpuMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.totalBytes)
        val textureMb = if (fallbackMem == null) snap.textureMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.textureBytes)
        val geometryMb = if (fallbackMem == null) snap.geometryMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.geometryBytes)
        val shadowMb = if (fallbackMem == null) snap.shadowBufferMemoryMb else FramePacingTelemetry.bytesToMb(fallbackMem.passBufferBytes)
        stats = stats.copy(
            fps = frameCount,
            vramUsedMb = trackedGpuMb,
            frameTimeMs = avgFrameMs,
            p50FrameMs = snap.p50FrameMs,
            p95FrameMs = snap.p95FrameMs,
            p99FrameMs = snap.p99FrameMs,
            cpuFrameMs = snap.cpuFrameMs,
            gpuFrameMs = snap.gpuFrameMs,
            jankFrames = snap.jankFrames,
            frameSampleCount = snap.sampleCount,
            jankPercent = snap.jankPercent,
            uiToSwapMs = snap.uiToSwapMs,
            frameMetricsActive = snap.frameMetricsActive,
            syncPhaseMs = snap.syncPhaseMs,
            avatarSkinPhaseMs = snap.avatarSkinPhaseMs,
            uiPhaseMs = snap.uiPhaseMs,
            swapPhaseMs = snap.swapPhaseMs,
            drawCalls = snap.drawCalls,
            triangleCount = snap.triangleCount,
            mainPassDrawCalls = snap.mainPassDrawCalls,
            mainPassTriangleCount = snap.mainPassTriangleCount,
            offscreenDrawCalls = snap.offscreenDrawCalls,
            offscreenTriangleCount = snap.offscreenTriangleCount,
            drawTelemetryScope = snap.drawTelemetryScope,
            textureMemoryMb = textureMb,
            geometryMemoryMb = geometryMb,
            shadowBufferMemoryMb = shadowMb,
            trackedGpuMemoryMb = trackedGpuMb,
            nativePssMb = snap.nativePssMb,
            graphicsPssMb = snap.graphicsPssMb,
            totalPssMb = snap.totalPssMb,
            gpuDurationMeanMs = snap.gpuDurationMeanMs,
            gpuDurationP50Ms = snap.gpuDurationP50Ms,
            gpuDurationP95Ms = snap.gpuDurationP95Ms,
            gpuDurationSampleCount = snap.gpuDurationSampleCount,
            gpuDurationSource = snap.gpuDurationSource,
            uiFrameTelemetry = frameTelemetry.toUiDiagnosticsTelemetry(snapshot = snap),
            simFps = sim.simFps,
            timeDilation = sim.timeDilation,
            pingRttMs = liveRtt,
            packetLossRatio = liveLoss,
            eventQueueLatencyMs = session.eventQueueLatencyMs,
            j2kMeanDecodeMs = j2k.meanDecodeMs,
            j2kDecodeMegapixelsPerSec = j2k.decodeMegapixelsPerSec,
            j2kDecodeMegabytesPerSec = j2k.decodeMegabytesPerSec,
            textureCacheHitRate = textureFetcherRef.cacheHitRate,
            gpuTextureEvictions = gpuTextures.gpuTextureEvictions,
            gpuTextureEvictedBytes = gpuTextures.gpuTextureEvictedBytes,
            thermalGovernor = thermalGov,
            budgetTier = thermalGov.budgetTier,
            thermalPressure = thermalGov.thermalPressure,
            thermalHeadroom = thermalGov.thermalHeadroom,
            thermalHeadroomTier = thermalGov.thermalHeadroomTier,
            androidGameMode = thermalGov.androidGameMode,
            gpuOverloaded = thermalGov.gpuOverloaded,
            preferPowerEfficiency = thermalGov.preferPowerEfficiency,
            emaFrameTimeMs = thermalGov.emaFrameTimeMs,
            skipFrameIdleCount = skipFrameStats.idleCount,
            skipFrameSpuriousCount = skipFrameStats.spuriousCount,
            skipFrameDisplayStuffedCount = skipFrameStats.displayStuffedCount,
            skipFrameReclaimMemoryCount = skipFrameStats.reclaimMemoryCount,
        )
    }
}

internal fun WorldRendererFrameLoopDelegate.updateFpsStatsWindow(frameTimeNanos: Long) {
    with(host) {
        val sample = app.linkpoint.viewer.world.shared.FpsWindowRollover.evaluate(
            frames = frames,
            fpsClockNanos = fpsClock,
            frameTimeNanos = frameTimeNanos,
        ) ?: return
        publishFrameTelemetryStats(sample.normalizedFps, sample.avgFrameMs, frameTimeNanos)
        frames = 0
        fpsClock = frameTimeNanos
    }
}
