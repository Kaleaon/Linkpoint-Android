package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Texture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral unit tests for the shared studio scaffolding helpers:
 * - [StudioPreFlightDecision] and [evaluateStudioPreFlight]
 * - [resolveStudioMipPlan] and [resolveDressingRoomMipPlan] delegation
 * - [FilamentCoreHandles] ordered teardown and reference clearing
 * - [OfflineStudioFloorGrid] palettes, transform updates, visibility toggles, and cleanup
 * - [resolveStudioBaseRenderProfile] and per-mode render profile parity
 */
class OfflineStudioScaffoldingTest {

    @Test
    fun evaluateStudioPreFlightMatchesBuildStudioAndDressingRoomWrappers() {
        val vulkanCap = VulkanCapabilityInfo(
            supported = true,
            major = 1,
            minor = 3,
            hardwareLevel = 1,
            sdkInt = 34,
        )

        val shared = evaluateStudioPreFlight(
            vulkanCapability = vulkanCap,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )
        val buildStudio = evaluateBuildStudioPreFlight(
            vulkanCapability = vulkanCap,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )
        val dressingRoom = evaluateDressingRoomPreFlight(
            vulkanCapability = vulkanCap,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )

        assertTrue(shared.isFilamentSupported)
        assertEquals(shared, buildStudio)
        assertEquals(shared, dressingRoom)

        val gles2Fallback = evaluateStudioPreFlight(
            vulkanCapability = VulkanCapabilityInfo(),
            glesMajor = 2,
            glesMinor = 0,
            filamentInitError = null,
        )
        assertFalse(gles2Fallback.isFilamentSupported)
        assertEquals(
            gles2Fallback,
            evaluateBuildStudioPreFlight(
                vulkanCapability = VulkanCapabilityInfo(),
                glesMajor = 2,
                glesMinor = 0,
                filamentInitError = null,
            ),
        )
        assertEquals(
            gles2Fallback,
            evaluateDressingRoomPreFlight(
                vulkanCapability = VulkanCapabilityInfo(),
                glesMajor = 2,
                glesMinor = 0,
                filamentInitError = null,
            ),
        )
    }

    @Test
    fun resolveStudioMipPlanAndDressingRoomDelegateAgreeAcrossCases() {
        val fullPlan = resolveStudioMipPlan(
            width = 512,
            height = 256,
            internalFormat = Texture.InternalFormat.SRGB8_A8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(10, fullPlan.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, fullPlan.usage)
        assertTrue(fullPlan.generateMipmaps)
        assertEquals(
            fullPlan,
            resolveDressingRoomMipPlan(
                width = 512,
                height = 256,
                internalFormat = Texture.InternalFormat.SRGB8_A8,
                allowGpuMipmapGeneration = true,
                formatMipmappable = true,
            ),
        )

        val clampedPlan = resolveStudioMipPlan(
            width = 512,
            height = 256,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = false,
            formatMipmappable = true,
        )
        assertEquals(1, clampedPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, clampedPlan.usage)
        assertFalse(clampedPlan.generateMipmaps)
        assertEquals(
            clampedPlan,
            resolveDressingRoomMipPlan(
                width = 512,
                height = 256,
                internalFormat = Texture.InternalFormat.RGBA8,
                allowGpuMipmapGeneration = false,
                formatMipmappable = true,
            ),
        )
    }

    @Test
    fun filamentCoreHandlesDestroyAllRunsInExactOrderAndClearsFields() {
        val handles = FilamentCoreHandles<String, String, String, String>().apply {
            renderer = "renderer"
            scene = "scene"
            view = "view"
            cameraEntity = 42
            camera = "camera"
        }
        val events = ArrayList<String>()

        handles.destroyAll(
            destroyView = { v -> val _ = events.add("view:$v") },
            destroyScene = { s -> val _ = events.add("scene:$s") },
            destroyRenderer = { r -> val _ = events.add("renderer:$r") },
            destroyCameraComponent = { e -> val _ = events.add("cameraComponent:$e") },
            destroyCameraEntity = { e -> val _ = events.add("cameraEntity:$e") },
        )

        assertEquals(
            listOf(
                "view:view",
                "scene:scene",
                "renderer:renderer",
                "cameraComponent:42",
                "cameraEntity:42",
            ),
            events,
        )
        assertNull(handles.view)
        assertNull(handles.scene)
        assertNull(handles.renderer)
        assertNull(handles.camera)
        assertEquals(0, handles.cameraEntity)

        // Calling destroyAll again on empty handles is a no-op.
        events.clear()
        handles.destroyAll(
            destroyView = { val _ = events.add("view") },
            destroyScene = { val _ = events.add("scene") },
            destroyRenderer = { val _ = events.add("renderer") },
            destroyCameraComponent = { val _ = events.add("cameraComponent") },
            destroyCameraEntity = { val _ = events.add("cameraEntity") },
        )
        assertTrue(events.isEmpty())
    }

    @Test
    fun filamentCoreHandlesDestroyAllSkipsCameraComponentWhenCameraNullAndClearReferencesSkipsDestroy() {
        val partial = FilamentCoreHandles<String, String, String, String>().apply {
            cameraEntity = 7
            camera = null
        }
        val events = ArrayList<String>()
        partial.destroyAll(
            destroyView = { val _ = events.add("view") },
            destroyScene = { val _ = events.add("scene") },
            destroyRenderer = { val _ = events.add("renderer") },
            destroyCameraComponent = { val _ = events.add("cameraComponent:$it") },
            destroyCameraEntity = { val _ = events.add("cameraEntity:$it") },
        )
        assertEquals(listOf("cameraEntity:7"), events)
        assertEquals(0, partial.cameraEntity)

        val abandoned = FilamentCoreHandles<String, String, String, String>().apply {
            renderer = "r"
            scene = "s"
            view = "v"
            cameraEntity = 99
            camera = "c"
        }
        abandoned.clearReferences()
        assertNull(abandoned.renderer)
        assertNull(abandoned.scene)
        assertNull(abandoned.view)
        assertNull(abandoned.camera)
        assertEquals(0, abandoned.cameraEntity)
    }

    @Test
    fun offlineStudioFloorGridPreservesPerModePalettesAndLifecycle() {
        assertArrayEquals(
            floatArrayOf(0.32f, 0.36f, 0.44f, 0.65f),
            StudioFloorGridPalette.BUILD_STUDIO.minorColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.46f, 0.52f, 0.62f, 0.85f),
            StudioFloorGridPalette.BUILD_STUDIO.majorColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.88f, 0.28f, 0.28f, 0.95f),
            StudioFloorGridPalette.BUILD_STUDIO.xAxisColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.28f, 0.82f, 0.42f, 0.95f),
            StudioFloorGridPalette.BUILD_STUDIO.yAxisColor,
            0.0001f,
        )

        assertArrayEquals(
            floatArrayOf(0.32f, 0.36f, 0.42f, 0.40f),
            StudioFloorGridPalette.AR_SPATIAL_INSPECTOR.minorColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.48f, 0.54f, 0.62f, 0.65f),
            StudioFloorGridPalette.AR_SPATIAL_INSPECTOR.majorColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.88f, 0.34f, 0.34f, 0.85f),
            StudioFloorGridPalette.AR_SPATIAL_INSPECTOR.xAxisColor,
            0.0001f,
        )
        assertArrayEquals(
            floatArrayOf(0.34f, 0.82f, 0.48f, 0.85f),
            StudioFloorGridPalette.AR_SPATIAL_INSPECTOR.yAxisColor,
            0.0001f,
        )

        val grid = OfflineStudioFloorGrid(StudioFloorGridPalette.AR_SPATIAL_INSPECTOR)
        grid.populateEntitiesForTest(listOf(10, 20, 30, 40), attached = true)
        assertTrue(grid.isAttached)
        assertEquals(listOf(10, 20, 30, 40), grid.entities)

        val transformed = ArrayList<Int>()
        grid.setTransformWith { entity -> val _ = transformed.add(entity) }
        assertEquals(listOf(10, 20, 30, 40), transformed)

        val added = ArrayList<Int>()
        val removed = ArrayList<Int>()
        // No-op when already visible.
        grid.setVisibleWith(true, addEntity = { val _ = added.add(it) }, removeEntity = { val _ = removed.add(it) })
        assertTrue(added.isEmpty())
        assertTrue(removed.isEmpty())

        // Detach.
        grid.setVisibleWith(false, addEntity = { val _ = added.add(it) }, removeEntity = { val _ = removed.add(it) })
        assertFalse(grid.isAttached)
        assertEquals(listOf(10, 20, 30, 40), removed)

        // Re-attach.
        grid.setVisibleWith(true, addEntity = { val _ = added.add(it) }, removeEntity = { val _ = removed.add(it) })
        assertTrue(grid.isAttached)
        assertEquals(listOf(10, 20, 30, 40), added)

        // Clear destroys all entities and resets state.
        val clearedRemoved = ArrayList<Int>()
        val clearedDestroyed = ArrayList<Int>()
        grid.clearWith(
            removeEntity = { val _ = clearedRemoved.add(it) },
            destroyEntity = { val _ = clearedDestroyed.add(it) },
            destroyFace = {},
        )
        assertEquals(listOf(10, 20, 30, 40), clearedRemoved)
        assertEquals(listOf(10, 20, 30, 40), clearedDestroyed)
        assertTrue(grid.entities.isEmpty())
        assertFalse(grid.isAttached)

        // Abandon clears CPU state without invoking native teardown.
        grid.populateEntitiesForTest(listOf(1, 2), attached = true)
        grid.abandonCpuOnly()
        assertTrue(grid.entities.isEmpty())
        assertFalse(grid.isAttached)
    }

    @Test
    fun resolveStudioBaseRenderProfilePreservesPerModeDynamicResolutionAndArPolicyCaps() {
        // High-end normal: full quality, 2048 shadows, 1.0 SSAO.
        val highEndBase = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            dynamicResolutionEnabled = false,
        )
        assertFalse(highEndBase.reducedQuality)
        assertFalse(highEndBase.capTo30Fps)
        assertTrue(highEndBase.antiAliasingEnabled)
        assertEquals(WorldRenderOptimization.MAX_ANISOTROPY_LEVEL, highEndBase.anisotropyLevel, 0.001f)
        assertTrue(highEndBase.shadowsEnabled)
        assertEquals(HIGH_END_STUDIO_SHADOW_MAP_SIZE, highEndBase.shadowMapSize)
        assertTrue(highEndBase.ssaoEnabled)
        assertEquals(1.0f, highEndBase.ssaoResolution, 0.001f)
        assertEquals(FilamentQualityLevel.HIGH, highEndBase.ssaoQuality)
        assertTrue(highEndBase.screenSpaceRefractionEnabled)

        // dynamicResolutionEnabled directly gates resolution scaling on STANDARD/NORMAL.
        val dynOff = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            dynamicResolutionEnabled = false,
        )
        val dynOn = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            dynamicResolutionEnabled = true,
        )
        assertFalse(dynOff.resolutionProfile.enabled)
        assertTrue(dynOn.resolutionProfile.enabled)

        // Standard tier under PRE_THROTTLE: Build Studio and Dressing Room agree on shared base fields.
        val buildStudioPreThrottle = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        val dressingRoomPreThrottle = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertTrue(buildStudioPreThrottle.resolutionProfile.enabled)
        assertTrue(dressingRoomPreThrottle.resolutionProfile.enabled)
        assertEquals(buildStudioPreThrottle.anisotropyLevel, dressingRoomPreThrottle.anisotropyLevel, 0.001f)
        assertEquals(buildStudioPreThrottle.shadowMapSize, dressingRoomPreThrottle.shadowMapSize)
        assertEquals(
            buildStudioPreThrottle.screenSpaceRefractionEnabled,
            dressingRoomPreThrottle.screenSpaceRefractionEnabled,
        )

        // AR Spatial Inspector caps shadowMapSize to RenderTierPolicy.maxShadowMapSize and carries AR-only fields.
        val arHighEnd = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        val highEndPolicy = RenderTierPolicy.forTier(DeviceTier.HIGH_END)
        assertEquals(
            minOf(HIGH_END_STUDIO_SHADOW_MAP_SIZE, highEndPolicy.maxShadowMapSize.coerceAtLeast(DEFAULT_STUDIO_SHADOW_MAP_SIZE)),
            arHighEnd.shadowMapSize,
        )
        assertEquals(highEndPolicy.allowScreenSpaceRefraction, arHighEnd.screenSpaceRefractionEnabled)
        assertEquals(highEndPolicy.allowLitBlend, arHighEnd.allowLitBlend)

        // Throttled disables shadows, SSAO, AA, screen-space refraction, and caps to 30fps.
        val throttledBase = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            dynamicResolutionEnabled = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertTrue(throttledBase.reducedQuality)
        assertTrue(throttledBase.capTo30Fps)
        assertFalse(throttledBase.antiAliasingEnabled)
        assertFalse(throttledBase.shadowsEnabled)
        assertEquals(0, throttledBase.shadowMapSize)
        assertFalse(throttledBase.ssaoEnabled)
        assertEquals(FilamentQualityLevel.LOW, throttledBase.ssaoQuality)
        assertFalse(throttledBase.screenSpaceRefractionEnabled)
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, throttledBase.anisotropyLevel, 0.001f)
    }

    @Test
    fun resolveStudioColorGradingSpecEnablesGamutMapping() {
        val spec = resolveStudioColorGradingSpec()
        assertTrue(spec.gamutMapping)
        assertEquals(StudioColorGradingSpec(gamutMapping = true), spec)
    }

    @Test
    fun resolveStudioBaseRenderProfileSuppressesFxaaAndTemporalDitheringDuringSpatialUpscaling() {
        val dynOff = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            dynamicResolutionEnabled = false,
        )
        assertFalse(dynOff.resolutionProfile.spatialUpscalingActive)
        assertTrue(dynOff.antiAliasingEnabled)
        assertEquals(FilamentDithering.TEMPORAL, dynOff.dithering)

        val dynOn = resolveStudioBaseRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            dynamicResolutionEnabled = true,
        )
        assertTrue(dynOn.resolutionProfile.spatialUpscalingActive)
        assertEquals(FilamentQualityLevel.MEDIUM, dynOn.resolutionProfile.upscalingQuality)
        assertFalse("Studio base profile must suppress FXAA during spatial upscaling", dynOn.antiAliasingEnabled)
        assertEquals(
            "Studio base profile must suppress TEMPORAL dithering during spatial upscaling",
            FilamentDithering.NONE,
            dynOn.dithering,
        )

        val buildStudioPreThrottle = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertTrue(buildStudioPreThrottle.resolutionProfile.spatialUpscalingActive)
        assertFalse(buildStudioPreThrottle.antiAliasingEnabled)
        assertEquals(FilamentDithering.NONE, buildStudioPreThrottle.dithering)

        val dressingRoomPreThrottle = resolveDressingRoomRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertTrue(dressingRoomPreThrottle.resolutionProfile.spatialUpscalingActive)
        assertFalse(dressingRoomPreThrottle.antiAliasingEnabled)
        assertEquals(FilamentDithering.NONE, dressingRoomPreThrottle.dithering)

        val arPreThrottle = resolveArSpatialInspectorRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertTrue(arPreThrottle.resolutionProfile.spatialUpscalingActive)
        assertFalse(arPreThrottle.antiAliasingEnabled)
        assertEquals(FilamentDithering.NONE, arPreThrottle.dithering)
    }
}
