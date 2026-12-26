package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.shared.GpuTimingMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentPacingAndVramAccountingTest {
    @Test
    fun `computeFilamentPrimaryCpuWorkNanos excludes post-swap secondary display and recorder overhead`() {
        val workStartNs = 1_000_000_000L
        val primarySwapPhaseNs = 2_500_000L
        val primaryFrameEndNs = workStartNs + 7_000_000L // 4.5ms CPU + 2.5ms primary swap
        // Post-swap secondary display mirror + video recorder + deferred texture destroy take 9ms
        val postSwapEndNs = primaryFrameEndNs + 9_000_000L

        val isolatedCpuNs = computeFilamentPrimaryCpuWorkNanos(
            workStartNanos = workStartNs,
            primaryFrameEndNanos = primaryFrameEndNs,
            primarySwapPhaseNanos = primarySwapPhaseNs,
        )
        val inflatedCpuNs = computeFilamentPrimaryCpuWorkNanos(
            workStartNanos = workStartNs,
            primaryFrameEndNanos = postSwapEndNs,
            primarySwapPhaseNanos = primarySwapPhaseNs,
        )

        assertEquals(4_500_000L, isolatedCpuNs)
        assertEquals(13_500_000L, inflatedCpuNs)
        assertTrue(isolatedCpuNs < inflatedCpuNs)
    }

    @Test
    fun `computeFilamentPrimaryCpuWorkNanos clamps non-monotonic timestamps and large swap wait to zero`() {
        assertEquals(
            0L,
            computeFilamentPrimaryCpuWorkNanos(
                workStartNanos = 5_000_000L,
                primaryFrameEndNanos = 4_000_000L,
                primarySwapPhaseNanos = 1_000_000L,
            ),
        )
        assertEquals(
            0L,
            computeFilamentPrimaryCpuWorkNanos(
                workStartNanos = 1_000_000L,
                primaryFrameEndNanos = 3_000_000L,
                primarySwapPhaseNanos = 5_000_000L,
            ),
        )
    }

    @Test
    fun `SharedFramePacingCoordinator excludes vsync sleep at swapInterval 2 for Filament frames`() {
        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val frame1 = coordinator.recordRenderedFrame(
            frameTimeNanos = 100_000_000L,
            workNanos = 6_000_000L,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 18_000_000L,
            swapWaitNanos = 18_000_000L,
            isSoftwareGlRenderer = false,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        val frame2 = coordinator.recordRenderedFrame(
            frameTimeNanos = 133_333_333L,
            workNanos = 6_000_000L,
            batterySaverEnabled = true,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 18_000_000L,
            swapWaitNanos = 18_000_000L,
            isSoftwareGlRenderer = false,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )

        assertFalse("V-Sync sleep at swapInterval=2 must not trigger false deadline misses", frame1.deadlineMissed)
        assertFalse("Healthy 30 FPS cadence at swapInterval=2 must not trigger false deadline misses", frame2.deadlineMissed)
        assertEquals(6_000_000L, frame2.adpfCpuDurationNanos)
        // 18ms swap wait minus 16.666ms single-vsync sleep = ~1.333ms ADPF GPU duration.
        assertTrue(
            "ADPF GPU duration should subtract V-Sync sleep at swapInterval=2 (was ${frame2.adpfGpuDurationNanos})",
            frame2.adpfGpuDurationNanos in 1_000_000L..2_000_000L,
        )
    }

    @Test
    fun `SharedFramePacingCoordinator excludes software GL swap wait and explicit GPU fallen behind`() {
        val coordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.CONSTRAINED)
        val frame1 = coordinator.recordRenderedFrame(
            frameTimeNanos = 100_000_000L,
            workNanos = 8_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 24f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 35_000_000L,
            swapWaitNanos = 35_000_000L,
            isSoftwareGlRenderer = true,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )
        val frame2 = coordinator.recordRenderedFrame(
            frameTimeNanos = 150_000_000L,
            workNanos = 8_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 24f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 35_000_000L,
            swapWaitNanos = 35_000_000L,
            isSoftwareGlRenderer = true,
            gpuTimingMode = GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
        )

        assertFalse("Software GL swap wait must not trigger deadline miss", frame1.deadlineMissed)
        assertFalse("Adjusted presented interval on software GL must exclude previous swap wait", frame2.deadlineMissed)
        assertEquals(0L, frame2.adpfGpuDurationNanos)
        assertEquals(8_000_000L, frame2.adpfCpuDurationNanos)
    }

    @Test
    fun `FilamentGpuMemoryBreakdown populates all texture, geometry, and shadow pools with zero allocation reuse`() {
        val breakdown = FilamentGpuMemoryBreakdown()
        val returned = FilamentGpuMemoryBreakdown.populate(
            out = breakdown,
            textureBytesUsed = 10_000L,
            mediaTextureBytesUsed = 2_000L,
            splitSpecularBytes = 3_000L,
            splitTransmissionThicknessBytes = 4_000L,
            terrainTextureBytes = 5_000L,
            primCacheGeometryBytes = 100L,
            foliageCacheGeometryBytes = 200L,
            meshCacheGeometryBytes = 300L,
            riggedMeshCacheGeometryBytes = 400L,
            sculptCacheGeometryBytes = 500L,
            ownedDrawnGeometryBytes = 600L,
            terrainGeometryBytes = 700L,
            environmentGeometryBytes = 800L,
            waterPrimGeometryBytes = 900L,
            parcelOverlayGeometryBytes = 1_000L,
            hudGeometryBytes = 1_100L,
            particleGeometryBytes = 1_200L,
            morphTargetGeometryBytes = 1_300L,
            shadowAndPassBufferBytes = 50_000L,
        )

        assertSame(breakdown, returned)
        assertEquals(24_000L, breakdown.textureBytes)
        assertEquals(9_100L, breakdown.geometryBytes)
        assertEquals(50_000L, breakdown.shadowAndPassBufferBytes)
        assertEquals(83_100L, breakdown.totalBytes)

        // Negative inputs clamp cleanly to zero without drifting.
        val _ = FilamentGpuMemoryBreakdown.populate(
            out = breakdown,
            textureBytesUsed = -10L,
            mediaTextureBytesUsed = -20L,
            splitSpecularBytes = -30L,
            splitTransmissionThicknessBytes = 512L,
            terrainTextureBytes = -40L,
            primCacheGeometryBytes = -1L,
            foliageCacheGeometryBytes = -2L,
            meshCacheGeometryBytes = -3L,
            riggedMeshCacheGeometryBytes = -4L,
            sculptCacheGeometryBytes = -5L,
            ownedDrawnGeometryBytes = -6L,
            terrainGeometryBytes = -7L,
            environmentGeometryBytes = -8L,
            waterPrimGeometryBytes = -9L,
            parcelOverlayGeometryBytes = -10L,
            hudGeometryBytes = -11L,
            particleGeometryBytes = -12L,
            morphTargetGeometryBytes = -13L,
            shadowAndPassBufferBytes = -100L,
        )
        assertEquals(512L, breakdown.textureBytes)
        assertEquals(0L, breakdown.geometryBytes)
        assertEquals(0L, breakdown.shadowAndPassBufferBytes)
        assertEquals(512L, breakdown.totalBytes)
    }

    @Test
    fun `estimateFilamentSunShadowBufferBytes scales with resolveSunCascadeCount and sunCascadeReduction`() {
        val fullBytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaver = false,
            sunCascadeReduction = 0,
            deviceTier = DeviceTier.HIGH_END,
        )
        val reducedBy1Bytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaver = false,
            sunCascadeReduction = 1,
            deviceTier = DeviceTier.HIGH_END,
        )
        val reducedBy2Bytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaver = false,
            sunCascadeReduction = 2,
            deviceTier = DeviceTier.HIGH_END,
        )
        val disabledBytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = false,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaver = false,
            sunCascadeReduction = 0,
            deviceTier = DeviceTier.HIGH_END,
        )

        val fullCascades = FilamentRenderPolicy.resolveSunCascadeCount(
            shadowDetail = 3,
            cascadeReduction = 0,
            deviceTier = DeviceTier.HIGH_END,
        )
        val reduced1Cascades = FilamentRenderPolicy.resolveSunCascadeCount(
            shadowDetail = 3,
            cascadeReduction = 1,
            deviceTier = DeviceTier.HIGH_END,
        )
        val reduced2Cascades = FilamentRenderPolicy.resolveSunCascadeCount(
            shadowDetail = 3,
            cascadeReduction = 2,
            deviceTier = DeviceTier.HIGH_END,
        )

        assertEquals(0L, disabledBytes)
        assertTrue(fullCascades > reduced1Cascades && reduced1Cascades > reduced2Cascades)
        assertTrue("Reduced cascade budgets must reduce estimated sun shadow VRAM", fullBytes > reducedBy1Bytes)
        assertTrue("Stronger cascade reduction must reduce estimated sun shadow VRAM further", reducedBy1Bytes > reducedBy2Bytes)
    }

    @Test
    fun `ParticleBatch, WaterPrimRenderer, and SharedMorphTargetBufferCache byte estimators stay synchronized and non-negative`() {
        assertEquals(
            512L * (4L * 28L + 6L * 2L),
            ParticleBatch.estimatedGpuBytes(ParticleBatch.DEFAULT_CAPACITY),
        )
        assertEquals(0L, ParticleBatch.estimatedGpuBytes(-10))
        assertEquals(2200L, WaterPrimRenderer.surfaceGeometryBytes(100))
        assertEquals(0L, WaterPrimRenderer.surfaceGeometryBytes(-5))

        val morphBytes = estimateMorphTargetBufferGpuBytes(
            vertexCount = 500,
            targetCount = 12,
            withPositions = true,
            withTangents = true,
        )
        assertEquals(500L * 12L * 24L, morphBytes)

        val cache = SharedMorphTargetBufferCache<Any>()
        val first = Any()
        val second = Any()
        val gotFirst = cache.getOrCreate(estimatedBytes = morphBytes) { first }
        assertSame(first, gotFirst)
        assertEquals(morphBytes, cache.estimatedGpuBytes)

        // Evicting retains bytes until sweepPending actually destroys the retired buffer.
        assertTrue(cache.evict())
        assertEquals(morphBytes, cache.estimatedGpuBytes)

        val gotSecond = cache.getOrCreate(estimatedBytes = morphBytes) { second }
        assertSame(second, gotSecond)
        assertEquals(morphBytes * 2L, cache.estimatedGpuBytes)

        // Sweep while first is still active -> bytes stay unchanged.
        assertEquals(0, cache.sweepPending(setOf(first)) {})
        assertEquals(morphBytes * 2L, cache.estimatedGpuBytes)

        // Sweep once first is no longer active -> retired bytes are reclaimed.
        assertEquals(1, cache.sweepPending(emptySet()) {})
        assertEquals(morphBytes, cache.estimatedGpuBytes)

        // destroyAll zeroes all tracked bytes cleanly.
        cache.destroyAll {}
        assertEquals(0L, cache.estimatedGpuBytes)
    }
}
