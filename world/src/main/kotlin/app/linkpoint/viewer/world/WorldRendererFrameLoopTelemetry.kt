package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.*
import app.linkpoint.core.scene.*
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import com.google.android.filament.*

internal fun WorldRendererFrameLoopDelegate.recomputeDrawnLoadMetricsImpl() {
    with(host) {
        var calls = staticInstancePool.totalDrawCalls
        var tris = staticInstancePool.totalTriangleCount
        for (d in drawn.values) {
            val faces = d.faces
            val hidden = d.appliedHidden
            for (i in faces.indices) {
                if (i < hidden.size && hidden[i]) continue
                calls++
                tris += faces[i].indexCount / 3
            }
        }
        cachedDrawnDrawCalls = calls
        cachedDrawnTriangleCount = tris
    }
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
        return out.populate(
            primAndAvatarDrawCalls = cachedDrawnDrawCalls,
            primAndAvatarTriangles = cachedDrawnTriangleCount,
            terrainDrawCalls = terrain.activeDrawCalls,
            terrainTriangles = terrain.activeTriangleCount,
            skyAndWaterDrawCalls = environmentRenderer.activeDrawCalls + waterPrimRenderer.activeDrawCalls,
            skyAndWaterTriangles = environmentRenderer.activeTriangleCount + waterPrimRenderer.activeTriangleCount,
            particleDrawCalls = particleCalls,
            particleTriangles = particleTris,
            hudDrawCalls = hudRenderer.activeDrawCalls,
            hudTriangles = hudRenderer.activeTriangleCount,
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
