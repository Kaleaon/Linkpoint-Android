package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.shared.FilamentVertexLayout
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.GpuTimingMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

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
    fun `GpuMemoryBreakdown populates all texture, geometry, morph target, and pass pools with zero allocation reuse`() {
        val breakdown = GpuMemoryBreakdown()
        val returned = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 10_000L,
            mediaTextureBytes = 2_000L,
            splitSpecularTextureBytes = 3_000L,
            splitTransmissionThicknessTextureBytes = 4_000L,
            environmentTextureBytes = 5_000L,
            sharedGeometryCacheBytes = 1_500L,
            ownedDrawnGeometryBytes = 600L,
            environmentGeometryBytes = 2_700L,
            waterPrimGeometryBytes = 900L,
            parcelOverlayGeometryBytes = 1_000L,
            hudGeometryBytes = 1_100L,
            morphTargetGeometryBytes = 1_300L,
            shadowTargetBytes = 50_000L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )

        assertSame(breakdown, returned)
        assertEquals(24_000L, breakdown.textureBytes)
        assertEquals(9_100L, breakdown.geometryBytes)
        assertEquals(50_000L, breakdown.passBufferBytes)
        assertEquals(83_100L, breakdown.totalBytes)

        // Negative inputs clamp cleanly to zero without drifting.
        val _ = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = -10L,
            mediaTextureBytes = -20L,
            splitSpecularTextureBytes = -30L,
            splitTransmissionThicknessTextureBytes = 512L,
            environmentTextureBytes = -40L,
            sharedGeometryCacheBytes = -1L,
            ownedDrawnGeometryBytes = -6L,
            environmentGeometryBytes = -8L,
            waterPrimGeometryBytes = -9L,
            parcelOverlayGeometryBytes = -10L,
            hudGeometryBytes = -11L,
            morphTargetGeometryBytes = -13L,
            shadowTargetBytes = -100L,
            postTargetBytes = -50L,
            waterReflectionTargetBytes = -25L,
        )
        assertEquals(512L, breakdown.textureBytes)
        assertEquals(0L, breakdown.geometryBytes)
        assertEquals(0L, breakdown.passBufferBytes)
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
        val batterySaverBytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaver = true,
            sunCascadeReduction = 0,
            deviceTier = DeviceTier.HIGH_END,
        )
        val gpuOverloadedBytes = estimateFilamentSunShadowBufferBytes(
            sunShadowsActive = true,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = true,
            batterySaver = false,
            sunCascadeReduction = 0,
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
        assertEquals(0, reduced2Cascades)
        assertEquals(0L, reducedBy2Bytes)
        assertEquals(0L, batterySaverBytes)
        assertEquals(0L, gpuOverloadedBytes)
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

    @Test
    fun `resolveFilamentGpuTimingMode selects COMPENSATED_SWAP_COMPLETION only on hardware GPU with native callbacks`() {
        assertEquals(
            GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
            resolveFilamentGpuTimingMode(useNativeCompletionCallback = true, isSoftwareGlRenderer = false),
        )
        assertEquals(
            GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            resolveFilamentGpuTimingMode(useNativeCompletionCallback = false, isSoftwareGlRenderer = false),
        )
        assertEquals(
            GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            resolveFilamentGpuTimingMode(useNativeCompletionCallback = true, isSoftwareGlRenderer = true),
        )
        assertEquals(
            GpuTimingMode.SWAP_COMPLETION_WALL_TIME,
            resolveFilamentGpuTimingMode(useNativeCompletionCallback = false, isSoftwareGlRenderer = true),
        )
    }

    @Test
    fun `COMPENSATED_SWAP_COMPLETION populates hardware ADPF and governor duration while software GL stays zero`() {
        val hwCoordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.STANDARD)
        val hw60 = hwCoordinator.recordRenderedFrame(
            frameTimeNanos = 100_000_000L,
            workNanos = 4_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 60f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            gpuExecutionNanos = 13_000_000L,
            swapWaitNanos = 300_000L,
            isSoftwareGlRenderer = false,
            gpuTimingMode = GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse(hw60.deadlineMissed)
        assertEquals(13_000_000L, hw60.adpfGpuDurationNanos)
        assertEquals(13_000_000L, hw60.effectiveFrameDurationNanos)
        assertEquals(13_000_000L, hw60.measuredGpuDurationNanos)

        val hw30 = hwCoordinator.recordRenderedFrame(
            frameTimeNanos = 133_333_333L,
            workNanos = 4_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = false,
            targetFps = 30f,
            displayRefreshHz = 60f,
            swapInterval = 2,
            gpuExecutionNanos = 25_000_000L,
            swapWaitNanos = 300_000L,
            isSoftwareGlRenderer = false,
            gpuTimingMode = GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse(hw30.deadlineMissed)
        assertTrue(
            "swapInterval=2 must subtract 16.67 ms V-Sync sleep from 25 ms completion (was ${hw30.adpfGpuDurationNanos})",
            hw30.adpfGpuDurationNanos in 8_000_000L..8_600_000L,
        )
        assertEquals(hw30.adpfGpuDurationNanos, hw30.effectiveFrameDurationNanos)

        val swCoordinator = SharedFramePacingCoordinator(deviceTier = DeviceTier.CONSTRAINED)
        val swFrame = swCoordinator.recordRenderedFrame(
            frameTimeNanos = 100_000_000L,
            workNanos = 8_000_000L,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.NONE,
            explicitGpuFallenBehind = true,
            targetFps = 24f,
            displayRefreshHz = 60f,
            swapInterval = 1,
            gpuExecutionNanos = 22_000_000L,
            swapWaitNanos = 18_000_000L,
            isSoftwareGlRenderer = true,
            gpuTimingMode = GpuTimingMode.COMPENSATED_SWAP_COMPLETION,
        )
        assertFalse(swFrame.deadlineMissed)
        assertEquals(0L, swFrame.adpfGpuDurationNanos)
        assertEquals(8_000_000L, swFrame.effectiveFrameDurationNanos)
    }

    @Test
    fun `GpuMemoryBreakdown populate includes physicsOverlayGeometryBytes and clamps negative values`() {
        val breakdown = GpuMemoryBreakdown()
        val returned = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
            mediaTextureBytes = 0L,
            sharedGeometryCacheBytes = 1_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 500L,
            physicsOverlayGeometryBytes = 2_400L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )

        assertSame(breakdown, returned)
        assertEquals(3_900L, breakdown.geometryBytes)
        assertEquals(3_900L, breakdown.totalBytes)

        val _ = GpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 0L,
            mediaTextureBytes = 0L,
            sharedGeometryCacheBytes = 1_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 0L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            physicsOverlayGeometryBytes = -500L,
            hudGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )

        assertEquals(1_000L, breakdown.geometryBytes)
        assertEquals(1_000L, breakdown.totalBytes)
    }

    @Test
    fun `GpuFace estimatedGpuBytes includes USHORT and UINT wireframe index buffers`() {
        val baseBytes = 24L * FilamentVertexLayout.FLOAT.strideBytes.toLong() + 36L * 2L
        assertEquals(
            baseBytes,
            GpuFace.estimatedGpuBytes(
                vertexCount = 24,
                indexCount = 36,
                isGpuSkinned = false,
                useUintIndices = false,
            ),
        )
        assertEquals(
            baseBytes + 48L * 2L,
            GpuFace.estimatedGpuBytes(
                vertexCount = 24,
                indexCount = 36,
                isGpuSkinned = false,
                useUintIndices = false,
                wireframeIndexCount = 48,
                wireframeUseUintIndices = false,
            ),
        )
        assertEquals(
            baseBytes + 48L * 4L,
            GpuFace.estimatedGpuBytes(
                vertexCount = 24,
                indexCount = 36,
                isGpuSkinned = false,
                useUintIndices = false,
                wireframeIndexCount = 48,
                wireframeUseUintIndices = true,
            ),
        )
        assertEquals(
            baseBytes,
            GpuFace.estimatedGpuBytes(
                vertexCount = 24,
                indexCount = 36,
                isGpuSkinned = false,
                useUintIndices = false,
                wireframeIndexCount = -10,
                wireframeUseUintIndices = true,
            ),
        )

        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe
        fun setFaceField(face: GpuFace, name: String, value: Any?) {
            val field = GpuFace::class.java.getDeclaredField(name)
            field.isAccessible = true
            field.set(face, value)
        }

        // USHORT wireframe index buffer when base + vertexCount <= 65535.
        val ushortFace = unsafe.allocateInstance(GpuFace::class.java) as GpuFace
        setFaceField(ushortFace, "vertexCount", 24)
        setFaceField(ushortFace, "indexCount", 36)
        setFaceField(ushortFace, "isGpuSkinned", false)
        setFaceField(ushortFace, "useUintIndices", false)
        setFaceField(ushortFace, "vertexLayout", FilamentVertexLayout.FLOAT)
        setFaceField(ushortFace, "wireframeBaseVertex", 0)
        setFaceField(ushortFace, "wireframeIndexCount", 48)
        assertEquals(24L * 28L + 36L * 2L + 48L * 2L, ushortFace.estimatedGpuBytes())

        // Consolidated face with USHORT main indices but UINT wireframe indices due to wireframeBaseVertex + vertexCount > 65535.
        val consolidatedUintWireFace = unsafe.allocateInstance(GpuFace::class.java) as GpuFace
        setFaceField(consolidatedUintWireFace, "vertexCount", 100)
        setFaceField(consolidatedUintWireFace, "indexCount", 150)
        setFaceField(consolidatedUintWireFace, "isGpuSkinned", false)
        setFaceField(consolidatedUintWireFace, "useUintIndices", false)
        setFaceField(consolidatedUintWireFace, "vertexLayout", FilamentVertexLayout.FLOAT)
        setFaceField(consolidatedUintWireFace, "wireframeBaseVertex", 65_500)
        setFaceField(consolidatedUintWireFace, "wireframeIndexCount", 200)
        assertEquals(100L * 28L + 150L * 2L + 200L * 4L, consolidatedUintWireFace.estimatedGpuBytes())

        // Explicit UINT indices also use UINT stride for wireframe indices.
        val uintFace = unsafe.allocateInstance(GpuFace::class.java) as GpuFace
        setFaceField(uintFace, "vertexCount", 100)
        setFaceField(uintFace, "indexCount", 150)
        setFaceField(uintFace, "isGpuSkinned", false)
        setFaceField(uintFace, "useUintIndices", true)
        setFaceField(uintFace, "vertexLayout", FilamentVertexLayout.FLOAT)
        setFaceField(uintFace, "wireframeBaseVertex", 0)
        setFaceField(uintFace, "wireframeIndexCount", 200)
        assertEquals(100L * 28L + 150L * 4L + 200L * 4L, uintFace.estimatedGpuBytes())
    }
}
