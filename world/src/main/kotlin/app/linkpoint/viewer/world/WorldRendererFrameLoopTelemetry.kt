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

internal fun WorldRendererFrameLoopDelegate.recomputeDrawnLoadMetricsImpl() {
    with(host) {
        var calls = staticInstancePool.totalDrawCalls
        var tris = staticInstancePool.totalTriangleCount
        accumulateDrawnCollectionLoad(
            entries = drawn.values,
            faceCountOf = { it.faces.size },
            faceIndexCountAt = { d, i -> d.faces[i].indexCount },
            appliedHiddenOf = { it.appliedHidden },
        ) { faceTris ->
            calls++
            tris += faceTris
        }
        accumulateDrawnCollectionLoad(
            entries = neighborDrawn.values,
            faceCountOf = { it.faces.size },
            faceIndexCountAt = { d, i -> d.faces[i].indexCount },
            appliedHiddenOf = { it.appliedHidden },
        ) { faceTris ->
            calls++
            tris += faceTris
        }
        cachedDrawnDrawCalls = calls
        cachedDrawnTriangleCount = tris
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
    renderMetadataOverlayDrawCalls: Int,
    beaconAddedToScene: Boolean,
    beaconEntity: Int,
    beaconFaceIndexCount: Int,
    categoryBeaconInScene: List<Boolean>,
    objectUpdateBlipInScene: List<Boolean>,
    objectUpdateBlipFaceIndexCount: Int,
): FilamentDrawLoadAccumulator {
    var overlayCalls =
        parcelOverlayFaceCount.coerceAtLeast(0) +
            physicsOverlayDrawCalls.coerceAtLeast(0) +
            arrayGhostOverlayDrawCalls.coerceAtLeast(0) +
            renderMetadataOverlayDrawCalls.coerceAtLeast(0)
    var overlayTris =
        parcelOverlayTriangles.coerceAtLeast(0) +
            physicsOverlayTriangles.coerceAtLeast(0) +
            arrayGhostOverlayTriangles.coerceAtLeast(0)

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

    return out.populate(
        primAndAvatarDrawCalls = primAndAvatarDrawCalls,
        primAndAvatarTriangles = primAndAvatarTriangles,
        terrainDrawCalls = rootTerrainDrawCalls.coerceAtLeast(0) + neighborTerrainDrawCalls.coerceAtLeast(0),
        terrainTriangles = rootTerrainTriangles.coerceAtLeast(0) + neighborTerrainTriangles.coerceAtLeast(0),
        skyAndWaterDrawCalls = skyAndWaterDrawCalls,
        skyAndWaterTriangles = skyAndWaterTriangles,
        particleDrawCalls = particleDrawCalls,
        particleTriangles = particleTriangles,
        hudDrawCalls = hudDrawCalls,
        hudTriangles = hudTriangles,
        overlayDrawCalls = overlayCalls,
        overlayTriangles = overlayTris,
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
        for (i in 0 until terrainCoordinator.neighborCount) {
            val neighborTerrain = terrainCoordinator.neighborAt(i)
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
            renderMetadataOverlayDrawCalls = renderMetadataOverlayRenderer.activeDrawCalls,
            beaconAddedToScene = beaconAddedToScene,
            beaconEntity = beaconEntity,
            beaconFaceIndexCount = beaconFace?.indexCount ?: 0,
            categoryBeaconInScene = categoryBeaconInScene,
            objectUpdateBlipInScene = objectUpdateBlipInScene,
            objectUpdateBlipFaceIndexCount = objectUpdateBlipFace?.indexCount ?: 0,
        )
    }
}

internal fun WorldRendererFrameLoopDelegate.estimateShadowAndPassBufferBytesImpl(): Long = host.computeGpuMemoryBreakdown().passBufferBytes

internal fun WorldRendererFrameLoopDelegate.publishFrameTelemetryStats(frameCount: Int, avgFrameMs: Float, nowNanos: Long) {
    with(host) {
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
