package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentEngineArenaBudget
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.composeTrsMatrix
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedSurfaceFrameRateApplier
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoController
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import com.google.android.filament.Texture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.sqrt

class OfflineBuildStudioRendererTest {

    @Test
    fun evaluateBuildStudioPreFlightHandlesVulkanGles3Gles2AndInitError() {
        val noVulkan = VulkanCapabilityInfo(
            supported = false,
            hardwareLevel = -1,
            sdkInt = 34,
        )
        val gles3Decision = evaluateBuildStudioPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = null,
        )
        assertTrue(gles3Decision.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, gles3Decision.activeFilamentApi)

        val gles2Decision = evaluateBuildStudioPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 2,
            glesMinor = 0,
            filamentInitError = null,
        )
        assertFalse(gles2Decision.isFilamentSupported)
        assertNotNull(gles2Decision.fallbackReason)

        val initErrorDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = noVulkan,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = IllegalStateException("Filament native init failed"),
        )
        assertFalse(initErrorDecision.isFilamentSupported)
        assertNotNull(initErrorDecision.fallbackReason)

        val vulkanOk = VulkanCapabilityInfo(
            supported = true,
            major = 1,
            minor = 3,
            hardwareLevel = 1,
            sdkInt = 34,
        )
        val vulkanDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = vulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            filamentInitError = null,
        )
        assertTrue(vulkanDecision.isFilamentSupported)
        assertEquals(FilamentBackendApi.VULKAN, vulkanDecision.activeFilamentApi)

        val autoFallbackDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = vulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
        )
        assertTrue(autoFallbackDecision.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, autoFallbackDecision.activeFilamentApi)

        val glesApiPrefDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = vulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            filamentInitError = null,
        )
        assertTrue(glesApiPrefDecision.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, glesApiPrefDecision.activeFilamentApi)

        val glesBackendPrefDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = vulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            filamentInitError = null,
        )
        assertFalse(glesBackendPrefDecision.isFilamentSupported)
        assertEquals(RenderEngineBackend.OPENGL_ES, glesBackendPrefDecision.activeBackend)

        val verifiedVulkanOk = vulkanOk.copy(gpuRenderer = "Adreno (TM) 740")
        val initLatch = VulkanAutoFallbackLatch(
            category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
            detail = "VK_ERROR_DEVICE_LOST",
        )
        val unlatchedAutoDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = verifiedVulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = false,
            vulkanRuntimeFallbackLatch = null,
        )
        assertTrue(unlatchedAutoDecision.isFilamentSupported)
        assertEquals(FilamentBackendApi.VULKAN, unlatchedAutoDecision.activeFilamentApi)
        assertNull(unlatchedAutoDecision.fallbackReason)

        val latchedInitDecision = evaluateBuildStudioPreFlight(
            vulkanCapability = verifiedVulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = initLatch,
        )
        assertTrue(latchedInitDecision.isFilamentSupported)
        assertEquals(FilamentBackendApi.OPENGL_ES, latchedInitDecision.activeFilamentApi)
        assertEquals(
            RenderFallbackReason.VulkanInitFailed("VK_ERROR_DEVICE_LOST"),
            latchedInitDecision.fallbackReason,
        )

        val explicitVulkanBypass = evaluateBuildStudioPreFlight(
            vulkanCapability = verifiedVulkanOk,
            glesMajor = 3,
            glesMinor = 2,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            filamentInitError = null,
            vulkanRuntimeFallbackActive = true,
            vulkanRuntimeFallbackLatch = initLatch,
        )
        assertTrue(explicitVulkanBypass.isFilamentSupported)
        assertEquals(FilamentBackendApi.VULKAN, explicitVulkanBypass.activeFilamentApi)
        assertNull(explicitVulkanBypass.fallbackReason)
    }

    @Test
    fun recordVulkanInitFailureAutoFallbackLatchesSanitizedDetailOnlyInAutoMode() {
        val prefs = object : RenderBackendPrefs {
            override var cachedGpuRenderer: String = ""
            override var cachedGpuRendererFingerprint: String = ""
            override var cachedGpuMaxTextureSize: Int = 0
            override var vulkanAutoFallbackFingerprint: String = ""
            override var vulkanAutoFallbackAppVersion: String = ""
            override var vulkanAutoFallbackReason: String = ""
            override var vulkanAutoFallbackDetail: String = ""

            override fun setVulkanAutoFallbackLatch(
                fingerprint: String,
                appVersion: String,
                reason: String,
                detail: String,
            ) {
                vulkanAutoFallbackFingerprint = fingerprint
                vulkanAutoFallbackAppVersion = appVersion
                vulkanAutoFallbackReason = reason
                vulkanAutoFallbackDetail = detail
            }

            override fun clearVulkanAutoFallbackLatch() {
                vulkanAutoFallbackFingerprint = ""
                vulkanAutoFallbackAppVersion = ""
                vulkanAutoFallbackReason = ""
                vulkanAutoFallbackDetail = ""
            }
        }
        val fp = "brand/device/device:14/UQ1A.240105.004/1:user/release-keys"
        val appVer = "2.0.0:100"

        // Explicit VULKAN must not write the Auto-mode latch.
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
            error = IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER"),
            currentFingerprint = fp,
            currentAppVersion = appVer,
        )
        assertNull(RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, fp, appVer))

        // AUTO writes sanitized INIT_FAILURE metadata.
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            error = IllegalStateException("VK_ERROR_INCOMPATIBLE_DRIVER\tat /vendor/lib64/libvulkan.so\ninit"),
            currentFingerprint = fp,
            currentAppVersion = appVer,
        )
        val latch = RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, fp, appVer)
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
                detail = "VK_ERROR_INCOMPATIBLE_DRIVER at [path] init",
            ),
            latch,
        )

        // Blank message falls back to exception class name.
        prefs.clearVulkanAutoFallbackLatch()
        RenderBackendProbe.recordVulkanInitFailureAutoFallback(
            prefs = prefs,
            filamentApiPreference = FilamentGraphicsApi.AUTO,
            error = UnsatisfiedLinkError("  \n\t "),
            currentFingerprint = fp,
            currentAppVersion = appVer,
        )
        assertEquals(
            VulkanAutoFallbackLatch(
                category = VulkanAutoFallbackLatchCategory.INIT_FAILURE,
                detail = "UnsatisfiedLinkError",
            ),
            RenderBackendProbe.resolveVulkanAutoFallbackLatch(prefs, fp, appVer),
        )
    }

    @Test
    fun resolveBuildStudioRenderProfileRespondsToBatterySaverConstrainedTierAndThermalPressure() {
        val standard = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            batterySaverEnabled = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
        )
        assertFalse(standard.capTo30Fps)
        assertTrue(standard.antiAliasingEnabled)
        assertFalse(standard.resolutionProfile.enabled)

        val batterySaver = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            batterySaverEnabled = true,
        )
        assertTrue(batterySaver.capTo30Fps)
        assertFalse(batterySaver.antiAliasingEnabled)
        assertTrue(batterySaver.resolutionProfile.enabled)
        assertTrue(batterySaver.resolutionProfile.maxScale < 1.0f)

        val constrained = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
            batterySaverEnabled = false,
        )
        assertTrue(constrained.capTo30Fps)
        assertFalse(constrained.antiAliasingEnabled)
        assertTrue(constrained.resolutionProfile.enabled)

        val throttled = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = false,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertTrue(throttled.capTo30Fps)
        assertFalse(throttled.antiAliasingEnabled)
        assertTrue(throttled.resolutionProfile.enabled)

        val noPostFx = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = false,
            batterySaverEnabled = true,
        )
        assertTrue(noPostFx.capTo30Fps)
        assertFalse(noPostFx.antiAliasingEnabled)
        assertFalse(noPostFx.resolutionProfile.enabled)
    }

    @Test
    fun framePacerUpdates30FpsCapDynamicallyWhenPowerOrTierChanges() {
        var scheduledCount = 0
        val pacer = BuildStudioFramePacer(
            capTo30Fps = false,
            scheduleFrame = { scheduledCount++ },
            cancelFrame = {},
        )

        var renderedFrames = 0
        pacer.markDirty(started = true, destroyed = false)
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = 100_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(1, renderedFrames)

        // Uncapped: 10ms later renders immediately.
        pacer.markDirty(started = true, destroyed = false)
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = 110_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(2, renderedFrames)

        // Enable 30 FPS cap dynamically (e.g. Battery Saver or CONSTRAINED tier downgrade).
        pacer.updateCapTo30Fps(true)
        assertTrue(pacer.capTo30Fps)
        pacer.markDirty(started = true, destroyed = false)
        assertFalse(
            pacer.onDoFrame(
                frameTimeNanos = 120_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(2, renderedFrames)

        // Disable 30 FPS cap dynamically: next 10ms frame renders immediately again.
        pacer.updateCapTo30Fps(false)
        assertFalse(pacer.capTo30Fps)
        assertTrue(
            pacer.onDoFrame(
                frameTimeNanos = 130_000_000L,
                started = true,
                destroyed = false,
                hasSurface = true,
                renderFrame = {
                    renderedFrames++
                    true
                },
            ),
        )
        assertEquals(3, renderedFrames)
        assertTrue(scheduledCount >= 3)
    }

    @Test
    fun framePacerHonorsArbitraryVSyncDecisionFrameRateCapsAndUncappedPacing() {
        var scheduledCount = 0
        val pacer = BuildStudioFramePacer(
            capTo30Fps = false,
            scheduleFrame = { scheduledCount++ },
            cancelFrame = {},
        )
        val controller = AdaptiveVSyncController()
        val normalPower = DevicePowerState(isCharging = true, batteryPercent = 90)
        var renderedFrames = 0
        val render: () -> Boolean = {
            renderedFrames++
            true
        }

        // Initial frame at t = 1_000ms renders unconditionally.
        pacer.markDirty(started = true, destroyed = false)
        assertTrue(pacer.onDoFrame(1_000_000_000L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(1, renderedFrames)

        // 24 FPS (~41.67ms interval): skips +33.3ms, renders +42ms.
        val cap24 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = normalPower,
            userFrameRateCap = FrameRateCap.FPS_24,
            deviceTier = DeviceTier.STANDARD,
        )
        pacer.updateVSyncDecision(cap24)
        assertEquals(24f, pacer.vsyncDecision.targetFps, 0.5f)
        pacer.markDirty(started = true, destroyed = false)
        assertFalse(pacer.onDoFrame(1_033_333_333L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(1, renderedFrames)
        assertTrue(pacer.onDoFrame(1_042_000_000L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(2, renderedFrames)

        // 30 FPS (~33.33ms interval): skips +16.7ms, renders +33.3ms.
        val cap30 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = normalPower,
            userFrameRateCap = FrameRateCap.FPS_30,
            deviceTier = DeviceTier.STANDARD,
        )
        pacer.updateVSyncDecision(cap30)
        assertEquals(30f, pacer.vsyncDecision.targetFps, 0.5f)
        pacer.markDirty(started = true, destroyed = false)
        assertFalse(pacer.onDoFrame(1_058_666_667L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(2, renderedFrames)
        assertTrue(pacer.onDoFrame(1_075_333_333L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(3, renderedFrames)

        // 45 FPS (~22.22ms interval): skips +16.7ms, renders +23ms.
        val cap45 = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = normalPower,
            userFrameRateCap = FrameRateCap.FPS_45,
            deviceTier = DeviceTier.STANDARD,
        )
        pacer.updateVSyncDecision(cap45)
        assertEquals(45f, pacer.vsyncDecision.targetFps, 0.5f)
        pacer.markDirty(started = true, destroyed = false)
        assertFalse(pacer.onDoFrame(1_092_000_000L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(3, renderedFrames)
        assertTrue(pacer.onDoFrame(1_098_333_333L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(4, renderedFrames)

        // Uncapped (60 FPS on 60 Hz): renders +16.7ms immediately.
        val uncapped = controller.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = 60f,
            power = normalPower,
            userFrameRateCap = FrameRateCap.AUTO,
            deviceTier = DeviceTier.STANDARD,
        )
        pacer.updateVSyncDecision(uncapped)
        assertEquals(60f, pacer.vsyncDecision.targetFps, 0.5f)
        pacer.markDirty(started = true, destroyed = false)
        assertTrue(pacer.onDoFrame(1_115_000_000L, started = true, destroyed = false, hasSurface = true, renderFrame = render))
        assertEquals(5, renderedFrames)
        assertTrue(scheduledCount >= 5)
    }

    @Test
    fun resolveBuildStudioRenderProfileHonorsInAppBatterySaverWithoutOsPowerSave() {
        val inAppBatterySaverPower = DevicePowerState(
            isCharging = false,
            batteryPercent = 80,
            osPowerSaveMode = false,
            appBatterySaver = true,
        )
        assertTrue(inAppBatterySaverPower.effectiveBatterySaver)

        val profile = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = inAppBatterySaverPower.effectiveBatterySaver,
            thermalTier = inAppBatterySaverPower.thermalTier,
            gameMode = inAppBatterySaverPower.gameMode,
        )
        assertTrue(profile.capTo30Fps)
        assertFalse(profile.shadowsEnabled)
        assertFalse(profile.ssaoEnabled)
        assertFalse(profile.antiAliasingEnabled)
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, profile.anisotropyLevel, 1e-4f)
    }

    @Test
    fun engineFactoryFallbackPreservesOpenGlEsWhenVulkanFails() {
        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val resolvedBudget = FilamentEngineConfigFactory.resolveArenaBudget(
            deviceTier = DeviceTier.CONSTRAINED,
            memoryBudgetProfile = constrainedProfile,
            workload = FilamentEngineWorkload.BUILD_STUDIO,
        )
        assertEquals(FilamentEngineArenaBudget.CONSTRAINED_BUILD_STUDIO, resolvedBudget)
        assertEquals(20L, resolvedBudget.estimatedTotalArenaMB)

        var vulkanFailed = false
        val initResult = FilamentEngineConfigFactory.createConfiguredEngineWithFallbackInternal(
            requestedApi = FilamentBackendApi.VULKAN,
            deviceTier = DeviceTier.CONSTRAINED,
            memoryBudgetProfile = constrainedProfile,
            workload = FilamentEngineWorkload.BUILD_STUDIO,
            buildConfig = { budget ->
                assertEquals(20L, budget.estimatedTotalArenaMB)
                com.google.android.filament.Engine.Config()
            },
            buildConfiguredEngine = { api, _ ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("Vulkan driver unavailable")
                }
                "gles-engine"
            },
            createDefaultEngine = { api ->
                if (api == FilamentBackendApi.VULKAN) {
                    throw IllegalStateException("Vulkan default init failed")
                }
                "default-engine"
            },
            onVulkanInitFailed = { vulkanFailed = true },
        )
        assertTrue(vulkanFailed)
        assertEquals(FilamentBackendApi.OPENGL_ES, initResult.activeApi)
        assertEquals("gles-engine", initResult.engine)
    }

    @Test
    fun cameraStateSupportsOrbitPanZoomFocusAndClamping() {
        val initial = BuildStudioCameraState.reset()
        val initialEye = initial.eyePosition()
        assertTrue("Initial Z-up camera should look down from positive Z", initialEye.z > initial.target.z)

        val pitchedUp = initial.orbit(deltaX = 40f, deltaY = 50_000f)
        assertEquals(BuildStudioCameraState.MAX_PITCH_DEG, pitchedUp.pitchDeg, 1e-4f)

        val pitchedDown = pitchedUp.orbit(deltaX = 0f, deltaY = -50_000f)
        assertEquals(BuildStudioCameraState.MIN_PITCH_DEG, pitchedDown.pitchDeg, 1e-4f)

        val panned = initial.pan(deltaX = 120f, deltaY = 60f)
        assertTrue("Pan should shift camera target", (panned.target - initial.target).length() > 0.1f)

        val clampedPan = initial.pan(deltaX = 1_000_000f, deltaY = -1_000_000f)
        assertTrue(abs(clampedPan.target.x) <= BuildStudioCameraState.MAX_PAN_EXTENT_METERS + 1e-4f)
        assertTrue(abs(clampedPan.target.y) <= BuildStudioCameraState.MAX_PAN_EXTENT_METERS + 1e-4f)
        assertTrue(clampedPan.target.z in BuildStudioCameraState.MIN_TARGET_Z_METERS..BuildStudioCameraState.MAX_TARGET_Z_METERS)

        val zoomedIn = initial.zoom(1_000f)
        assertEquals(BuildStudioCameraState.MIN_DISTANCE_METERS, zoomedIn.distanceMeters, 1e-4f)

        val zoomedOut = initial.zoom(0.0001f)
        assertEquals(BuildStudioCameraState.MAX_DISTANCE_METERS, zoomedOut.distanceMeters, 1e-4f)

        val focused = initial.focusOn(center = Vec3(3f, -2f, 1.5f), radiusMeters = 2f)
        assertEquals(Vec3(3f, -2f, 1.5f), focused.target)
        assertEquals(2f * BuildStudioCameraState.FOCUS_DISTANCE_MULTIPLIER, focused.distanceMeters, 1e-4f)

        // NaN / invalid inputs are safely ignored.
        assertEquals(initial, initial.orbit(Float.NaN, 10f))
        assertEquals(initial, initial.pan(Float.POSITIVE_INFINITY, 0f))
        assertEquals(initial, initial.zoom(-1f))
        assertEquals(initial, initial.zoom(Float.NaN))
        assertEquals(initial, initial.focusOn(Vec3(Float.NaN, 0f, 0f)))

        val pose = focused.toCameraPose(fovYDegrees = 50f)
        assertEquals(focused.eyePosition(), pose.eye)
        assertEquals(focused.target, pose.center)
        assertEquals(BuildStudioCameraState.WORLD_UP, pose.up)
        assertEquals(50f, pose.fovYDegrees, 1e-4f)
    }

    @Test
    fun studioFloorGridGeometryBuildsValidZUpQuadsAtZeroElevation() {
        val grid = StudioFloorGridGeometry.build(halfExtentMeters = 6, majorIntervalMeters = 3)
        val faces = listOf(grid.minorLines, grid.majorLines, grid.xAxis, grid.yAxis)
        for (face in faces) {
            assertTrue("Face ${face.faceIndex} should have vertices", face.vertexCount > 0)
            assertTrue("Face ${face.faceIndex} indices should be non-empty triangles", face.indices.isNotEmpty() && face.indices.size % 3 == 0)
            for (v in 0 until face.vertexCount) {
                val x = face.positions[v * 3]
                val y = face.positions[v * 3 + 1]
                val z = face.positions[v * 3 + 2]
                assertTrue(x.isFinite() && y.isFinite() && z.isFinite())
                assertTrue("Floor grid should lie at or just above z = 0", z in 0f..0.01f)
                assertEquals(0f, face.normals[v * 3], 1e-5f)
                assertEquals(0f, face.normals[v * 3 + 1], 1e-5f)
                assertEquals(1f, face.normals[v * 3 + 2], 1e-5f)
            }
            for (idx in face.indices) {
                assertTrue(idx in 0 until face.vertexCount)
            }
        }
    }

    @Test
    fun framePacerRespectsPauseResumeOnDemandAnd30FpsCap() {
        var scheduledCount = 0
        var cancelledCount = 0
        val pacer = BuildStudioFramePacer(
            capTo30Fps = true,
            scheduleFrame = { scheduledCount++ },
            cancelFrame = { cancelledCount++ },
        )

        pacer.markDirty(started = true, destroyed = false)
        assertEquals(1, scheduledCount)
        assertTrue(pacer.isFrameScheduled)

        // Pausing cancels immediately and prevents rescheduling while hidden/backgrounded.
        pacer.setPaused(paused = true, started = true, destroyed = false)
        assertEquals(1, cancelledCount)
        assertFalse(pacer.isFrameScheduled)
        pacer.markDirty(started = true, destroyed = false)
        assertEquals(1, scheduledCount)

        // Resuming wakes on demand because the frame is dirty.
        pacer.setPaused(paused = false, started = true, destroyed = false)
        assertEquals(2, scheduledCount)

        // First frame renders.
        var renderedFrames = 0
        val firstRendered = pacer.onDoFrame(
            frameTimeNanos = 100_000_000L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = {
                renderedFrames++
                true
            },
        )
        assertTrue(firstRendered)
        assertEquals(1, renderedFrames)
        assertFalse(pacer.isFrameDirty)

        // Second frame 10ms later is throttled by 30 FPS cap.
        pacer.markDirty(started = true, destroyed = false)
        val throttled = pacer.onDoFrame(
            frameTimeNanos = 110_000_000L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = {
                renderedFrames++
                true
            },
        )
        assertFalse(throttled)
        assertEquals(1, renderedFrames)
        assertTrue(pacer.isFrameScheduled)

        // Frame after 40ms renders cleanly.
        val secondRendered = pacer.onDoFrame(
            frameTimeNanos = 150_000_000L,
            started = true,
            destroyed = false,
            hasSurface = true,
            renderFrame = {
                renderedFrames++
                true
            },
        )
        assertTrue(secondRendered)
        assertEquals(2, renderedFrames)
    }

    @Test
    fun resolveBuildStudioFaceDecisionRoutesOpaqueBlendFullbrightGlowAndHidden() {
        val opaque = resolveBuildStudioFaceDecision(
            faceApp = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 0.5f, 0.25f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
        )
        assertFalse(opaque.isHidden)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, opaque.shader)

        val blend = resolveBuildStudioFaceDecision(
            faceApp = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 0.5f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, blend.shader)

        val fullbright = resolveBuildStudioFaceDecision(
            faceApp = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                fullbright = true,
            ),
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, fullbright.shader)

        val hidden = resolveBuildStudioFaceDecision(
            faceApp = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 0f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            textureHasAlpha = true,
            textureFullyTransparent = true,
            allowLit = true,
        )
        assertTrue(hidden.isHidden)
    }

    @Test
    fun offlineSessionPicksMultiPrimLinksetAndHandlesLocalCacheMissWithoutNetwork() {
        val session = OfflineBuildStudioSession()
        val rootPrim = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.NULL_ID,
                    color = floatArrayOf(0.8f, 0.2f, 0.2f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val childPrim = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            parentId = 100L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1.0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.8f, 0.8f, 0.8f),
            params = PrimParams(),
        )
        val uncachedMeshPrim = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 3f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5),
        )
        session.scene.putObject(rootPrim)
        session.scene.putObject(childPrim)
        session.scene.putObject(uncachedMeshPrim)

        // Local-only picking support returns null on cache miss without network requests.
        assertNull(session.pickingSupport.cpuFacesForPick(uncachedMeshPrim, 3f))

        val camera = BuildStudioCameraState(
            yawDeg = 0f,
            pitchDeg = 0f,
            distanceMeters = 4f,
            target = Vec3(0f, 0f, 0.5f),
        )
        val hitRoot = session.pickAtPixels(
            xPx = 400f,
            yPx = 300f,
            viewportWidth = 800,
            viewportHeight = 600,
            cameraState = camera,
        )
        assertNotNull("Center ray should pick root prim", hitRoot)
        assertEquals(100L, hitRoot!!.obj.localId)
        assertTrue(hitRoot.faceIndex >= 0)

        // Aim at child prim stacked at z = 1.5m.
        val childCamera = camera.focusOn(center = Vec3(0f, 0f, 1.5f), radiusMeters = 1f)
        val hitChild = session.pickAtPixels(
            xPx = 400f,
            yPx = 300f,
            viewportWidth = 800,
            viewportHeight = 600,
            cameraState = childCamera,
        )
        assertNotNull("Ray aimed at child prim should pick child prim", hitChild)
        assertEquals(101L, hitChild!!.obj.localId)
        assertEquals(100L, session.scene.linksetRoot(hitChild.obj)?.localId)
    }

    @Test
    fun offlineSessionGizmoProjectsAndTranslatesPrimInPrivateSceneStore() {
        var mutations = 0
        val appliedUpdates = ArrayList<Pair<List<GizmoBuildTransformUpdate>, Boolean>>()
        val session = OfflineBuildStudioSession(
            clockMs = { 1000L },
            onSceneMutated = { mutations++ },
        )
        session.setGizmoCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, _ ->
                    val _ = appliedUpdates.add(updates to isFinal)
                },
            ),
        )
        val prim = SimObject(
            localId = 200L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
        )
        session.scene.putObject(prim)

        val camera = BuildStudioCameraState(
            yawDeg = 35f,
            pitchDeg = 25f,
            distanceMeters = 5f,
            target = Vec3(0f, 0f, 0.5f),
        )
        session.updateGizmoFrame(
            cameraState = camera,
            fovDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
            nearPlane = OfflineBuildStudioRenderer.NEAR_PLANE_METERS,
            farPlane = OfflineBuildStudioRenderer.FAR_PLANE_METERS,
            viewportWidth = 1000,
            viewportHeight = 800,
            nowNanos = 1_000_000L,
        )
        session.configureGizmo(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = true,
                gridSnapMeters = 0.25f,
                selectedLocalIds = listOf(200L),
                density = 2f,
            ),
        )

        val state = session.gizmoState.value
        assertTrue("Gizmo should be active for selected offline prim", state.active)
        val zHandle = state.handles.firstOrNull { it.axis == GizmoAxis.Z }
        assertNotNull("Z translate handle should be projected", zHandle)

        // Grab Z handle tip and drag upward along the Z axis in screen space.
        val grabbed = session.onGizmoGrabDown(zHandle!!.tipX, zHandle.tipY)
        assertTrue("Grabbing projected Z handle tip should claim drag", grabbed)
        val dragDx = zHandle.tipX - state.pivotScreenX
        val dragDy = zHandle.tipY - state.pivotScreenY
        session.onGizmoGrabMove(zHandle.tipX + dragDx, zHandle.tipY + dragDy)
        session.onGizmoGrabUp(zHandle.tipX + dragDx, zHandle.tipY + dragDy)

        val moved = session.scene.get(200L)!!
        assertTrue(
            "Prim Z position should increase after dragging +Z handle (was 0.5, now ${moved.position.z})",
            moved.position.z > 0.5f,
        )
        assertTrue("Final transform callback should have fired", appliedUpdates.any { it.second })
        assertTrue("Scene mutation listener should have been invoked", mutations > 0)
    }

    @Test
    fun offlineSessionGizmoCancelRestoresOriginalPrimTransform() {
        val session = OfflineBuildStudioSession(clockMs = { 1000L })
        val originalPos = Vec3(1f, 2f, 0.5f)
        session.scene.putObject(
            SimObject(
                localId = 300L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = originalPos,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(),
            ),
        )
        val camera = BuildStudioCameraState.reset().focusOn(originalPos, 1.5f)
        session.updateGizmoFrame(
            cameraState = camera,
            fovDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
            nearPlane = OfflineBuildStudioRenderer.NEAR_PLANE_METERS,
            farPlane = OfflineBuildStudioRenderer.FAR_PLANE_METERS,
            viewportWidth = 1000,
            viewportHeight = 800,
            nowNanos = 1_000_000L,
        )
        session.configureGizmo(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                selectedLocalIds = listOf(300L),
                density = 2f,
            ),
        )
        val state = session.gizmoState.value
        val xHandle = state.handles.first { it.axis == GizmoAxis.X }
        assertTrue(session.onGizmoGrabDown(xHandle.tipX, xHandle.tipY))
        session.onGizmoGrabMove(xHandle.tipX + (xHandle.tipX - state.pivotScreenX), xHandle.tipY + (xHandle.tipY - state.pivotScreenY))
        session.onGizmoGrabCancel()

        val restored = session.scene.get(300L)!!
        assertEquals(originalPos.x, restored.position.x, 1e-4f)
        assertEquals(originalPos.y, restored.position.y, 1e-4f)
        assertEquals(originalPos.z, restored.position.z, 1e-4f)
    }

    @Test
    fun offlineSessionGizmoThrottlesLiveCallbacksAtDefaultIntervalAndNotifiesOnCancel() {
        var nowMs = 1_000L
        val appliedUpdates = ArrayList<Pair<List<GizmoBuildTransformUpdate>, Boolean>>()
        var cancelCallbacks = 0
        val session = OfflineBuildStudioSession(
            clockMs = { nowMs },
        )
        session.setGizmoCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, _ ->
                    val _ = appliedUpdates.add(updates to isFinal)
                },
                onBuildTransformCancel = {
                    cancelCallbacks++
                },
            ),
        )
        val originalPos = Vec3(0f, 0f, 0.5f)
        session.scene.putObject(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = originalPos,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(),
            ),
        )
        val camera = BuildStudioCameraState(
            yawDeg = 35f,
            pitchDeg = 25f,
            distanceMeters = 5f,
            target = originalPos,
        )
        session.updateGizmoFrame(
            cameraState = camera,
            fovDegrees = BuildStudioCameraState.DEFAULT_FOV_DEGREES,
            nearPlane = OfflineBuildStudioRenderer.NEAR_PLANE_METERS,
            farPlane = OfflineBuildStudioRenderer.FAR_PLANE_METERS,
            viewportWidth = 1000,
            viewportHeight = 800,
            nowNanos = 1_000_000L,
        )
        session.configureGizmo(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = false,
                selectedLocalIds = listOf(201L),
                density = 2f,
            ),
        )
        val state = session.gizmoState.value
        val zHandle = state.handles.first { it.axis == GizmoAxis.Z }
        val dragDx = zHandle.tipX - state.pivotScreenX
        val dragDy = zHandle.tipY - state.pivotScreenY

        assertTrue(session.onGizmoGrabDown(zHandle.tipX, zHandle.tipY))

        // First move emits immediately.
        session.onGizmoGrabMove(zHandle.tipX + dragDx * 0.5f, zHandle.tipY + dragDy * 0.5f)
        assertEquals(1, appliedUpdates.size)
        assertFalse(appliedUpdates.last().second)
        val zAfterMove1 = session.scene.get(201L)!!.position.z

        // Second move within DEFAULT_NETWORK_THROTTLE_MS (50 ms) updates scene immediately but throttles callback.
        nowMs += ViewportGizmoController.DEFAULT_NETWORK_THROTTLE_MS - 10L
        session.onGizmoGrabMove(zHandle.tipX + dragDx, zHandle.tipY + dragDy)
        assertEquals(1, appliedUpdates.size)
        val zAfterMove2 = session.scene.get(201L)!!.position.z
        assertTrue(
            "Optimistic scene update must still apply immediately during throttled move ($zAfterMove2 > $zAfterMove1)",
            zAfterMove2 > zAfterMove1,
        )

        // Third move at >= DEFAULT_NETWORK_THROTTLE_MS emits the throttled live callback.
        nowMs += 10L
        session.onGizmoGrabMove(zHandle.tipX + dragDx * 1.5f, zHandle.tipY + dragDy * 1.5f)
        assertEquals(2, appliedUpdates.size)
        assertFalse(appliedUpdates.last().second)

        // Cancelling restores baseline scene transform and fires onBuildTransformCancel.
        session.onGizmoGrabCancel()
        assertEquals(1, cancelCallbacks)
        val restored = session.scene.get(201L)!!
        assertEquals(originalPos.x, restored.position.x, 1e-4f)
        assertEquals(originalPos.y, restored.position.y, 1e-4f)
        assertEquals(originalPos.z, restored.position.z, 1e-4f)
    }

    @Test
    fun swapChainRecreationAndBoundedDestroyReleaseAllHandlesCleanly() {
        val destroyedSwapChains = ArrayList<String>()
        val coordinator = SwapChainLifecycleCoordinator<String>(
            flushAndWait = { true },
            destroySwapChain = { sc -> val _ = destroyedSwapChains.add(sc) },
        )
        val sc1 = coordinator.onSurfaceCreated { "studio-sc-1" }
        assertEquals("studio-sc-1", sc1)
        val sc2 = coordinator.onSurfaceCreated { "studio-sc-2" }
        assertEquals("studio-sc-2", sc2)
        assertEquals(listOf("studio-sc-1"), destroyedSwapChains)

        var sceneDestroyed = false
        var engineDestroyed = false
        val completed = destroyFilamentRendererBounded(
            flushAndWait = { true },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = {},
            onPostSwapChainFlushTimeout = {},
            destroySceneResources = {
                sceneDestroyed = true
                true
            },
            abandonResourcesCpuOnly = {},
            destroyAllSwapChains = { coordinator.destroyAll() },
            abandonAllSwapChains = { coordinator.abandonAll() },
            destroyEngineAndCoreHandles = { engineDestroyed = true },
            onAbandonStalledBackend = {},
        )
        assertTrue(completed)
        assertTrue(sceneDestroyed)
        assertTrue(engineDestroyed)
        assertEquals(listOf("studio-sc-1", "studio-sc-2"), destroyedSwapChains)
        assertFalse(coordinator.hasAnySwapChain)
    }

    @Test
    fun offlineStudioLightingRigAbandonCpuOnlyResetsHandlesWithoutTouchingNativeResources() {
        val rig = OfflineStudioLightingRig(
            keyLightEntity = 101,
            fillLightEntity = 102,
            rimLightEntity = 103,
        )
        assertEquals(101, rig.keyLightEntity)
        assertEquals(102, rig.fillLightEntity)
        assertEquals(103, rig.rimLightEntity)
        assertNull(rig.indirectLight)
        assertNull(rig.reflectionsCubemap)
        assertNull(rig.skybox)

        rig.abandonCpuOnly()

        assertEquals(0, rig.keyLightEntity)
        assertEquals(0, rig.fillLightEntity)
        assertEquals(0, rig.rimLightEntity)
        assertNull(rig.indirectLight)
        assertNull(rig.reflectionsCubemap)
        assertNull(rig.skybox)

        // Calling abandonCpuOnly() repeatedly remains a safe no-op.
        rig.abandonCpuOnly()
        assertEquals(0, rig.keyLightEntity)
        assertEquals(0, rig.fillLightEntity)
        assertEquals(0, rig.rimLightEntity)
    }

    @Test
    fun applyStudioCameraLookAtWithNullCameraIsSafeNoOp() {
        val cameraState = BuildStudioCameraState.reset()
        applyStudioCameraLookAt(
            camera = null,
            eye = cameraState.eyePosition(),
            target = cameraState.targetPosition(),
        )
    }

    @Test
    fun resolveStudioCameraExposureReturnsUnitExposurePlanAndNullCameraIsSafeNoOp() {
        val plan = resolveStudioCameraExposure()
        assertEquals(FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP, plan.aperture, 0f)
        assertEquals(FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS, plan.shutterSpeed, 0f)
        assertEquals(FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO, plan.sensitivity, 0f)
        assertEquals(1.0f, plan.exposureMultiplier, 0f)
        assertEquals(0.0f, plan.adaptiveExposureEv, 0f)
        assertEquals(
            FilamentRenderPolicy.resolveCameraExposure(
                adaptiveExposureEnabled = false,
                adaptiveExposureEv = 0f,
            ),
            plan,
        )
        assertEquals(PlanetRendererConfig.resolveCameraExposure(), plan)

        // Verify Filament photometric exposure formula evaluates to unit exposure (1.0).
        val photometricExposure = (plan.shutterSpeed * plan.sensitivity) / (120.0f * plan.aperture * plan.aperture)
        assertEquals(1.0f, photometricExposure, 1e-6f)

        // Null camera must remain a safe no-op.
        applyStudioCameraExposure(camera = null)
    }

    @Test
    fun textureBudgetControllerEnforcesCumulativeCountByteCeilingAndEvictsUnreferenced() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val constrainedCap = maxOfflineGpuTexturesForTier(DeviceTier.CONSTRAINED)
        assertEquals(16, constrainedCap)

        // Pass 1: upload 10 textures (16x16 RGBA = 1024 bytes each).
        val scene = SceneStore()
        val pass1Ids = List(10) { UUID.randomUUID() }
        val pass2Ids = List(10) { UUID.randomUUID() }
        val allIds = pass1Ids + pass2Ids
        allIds.forEachIndexed { idx, texId ->
            scene.putObject(
                SimObject(
                    localId = (idx + 1).toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(idx.toFloat(), 0f, 0.5f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(1f, 1f, 1f),
                    params = PrimParams(),
                    textures = TextureEntry(
                        default = FaceAppearance(
                            textureId = texId,
                            color = floatArrayOf(1f, 1f, 1f, 1f),
                            repeatU = 1f,
                            repeatV = 1f,
                            glow = 0f,
                        ),
                        faces = emptyMap(),
                    ),
                ),
            )
        }

        fun fakeTextureData(dim: Int): TextureData = TextureData(
            width = dim,
            height = dim,
            hasAlpha = false,
            levels = listOf(ByteArray(dim * dim * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val pass1Decoded = pass1Ids.associateWith { fakeTextureData(16) }
        val pass1Uploaded = controller.commitDecodedTextures(pass1Decoded, DeviceTier.CONSTRAINED) { _, _ -> "tex-pass1" }
        assertEquals(10, pass1Uploaded)
        assertEquals(10, controller.residentCount)
        assertEquals(10L * 1024L, controller.residentBytes)

        // Pass 2: attempt 10 more textures; cumulative cap (16) allows only 6.
        val pass2Decoded = pass2Ids.associateWith { fakeTextureData(16) }
        val pass2Uploaded = controller.commitDecodedTextures(pass2Decoded, DeviceTier.CONSTRAINED) { _, _ -> "tex-pass2" }
        assertEquals(6, pass2Uploaded)
        assertEquals(constrainedCap, controller.residentCount)
        assertEquals(16L * 1024L, controller.residentBytes)
        // Remaining 4 textures were cap-skipped, not marked as permanently attempted.
        assertTrue(controller.selectMissingIdsToLoad(collectActiveBuildStudioTextureIds(scene.snapshot()), DeviceTier.CONSTRAINED).isEmpty())
        for (skippedId in pass2Ids.drop(6)) {
            assertFalse("Cap-skipped texture must not be marked attempted", skippedId in controller.attemptedTextureIds)
        }

        // Remove the first 4 prims from SceneStore and evict unreferenced textures.
        for (idx in 0 until 4) {
            val _ = scene.removeObjectLocal((idx + 1).toLong())
        }
        val events = ArrayList<String>()
        val evicted = controller.evictUnreferenced(
            activeTextureIds = collectActiveBuildStudioTextureIds(scene.snapshot()),
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(4, evicted)
        assertEquals(12, controller.residentCount)
        assertEquals(12L * 1024L, controller.residentBytes)
        assertEquals("flush", events.first())
        // Every unbind must happen immediately before its destroy.
        for (i in 1 until events.size step 2) {
            assertTrue(events[i].startsWith("unbind:"))
            assertTrue(events[i + 1].startsWith("destroy:"))
        }
        for (removedId in pass1Ids.take(4)) {
            assertNull(controller.colorTexture(removedId))
            assertNull(controller.metadataFor(removedId))
            assertFalse(removedId in controller.attemptedTextureIds)
        }

        // Now the 4 previously cap-skipped textures can be loaded in a subsequent pass.
        val remainingMissing = controller.selectMissingIdsToLoad(
            activeTextureIds = collectActiveBuildStudioTextureIds(scene.snapshot()),
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(pass2Ids.drop(6), remainingMissing)

        // Separate cumulative decoded byte ceiling check across multiple passes.
        val byteCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val byteController = BuildStudioTextureBudgetController(byteCache)
        val maxBytes = DressingRoomTextureBudget.forDeviceTier(DeviceTier.CONSTRAINED).maxDecodedBytes
        val halfPlusOneByteTex = TextureData(
            width = 1024,
            height = 1024,
            hasAlpha = false,
            levels = listOf(ByteArray(((maxBytes / 2L) + 4L).toInt())),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val b1 = UUID.randomUUID()
        val b2 = UUID.randomUUID()
        assertEquals(
            1,
            byteController.commitDecodedTextures(mapOf(b1 to halfPlusOneByteTex), DeviceTier.CONSTRAINED) { _, _ -> "big-1" },
        )
        // Second pass must respect cumulative residentBytes and reject b2 since b1 + b2 > maxBytes.
        assertEquals(
            0,
            byteController.commitDecodedTextures(mapOf(b2 to halfPlusOneByteTex), DeviceTier.CONSTRAINED) { _, _ -> "big-2" },
        )
        assertEquals(1, byteController.residentCount)
        assertTrue(byteController.residentBytes <= maxBytes)
    }

    @Test
    fun stagingBufferPoolReusesBuffersOnUploadAndClearsOrClosesOnTrimAndDestroy() {
        val pool = DressingRoomStagingBufferPool(maxBuffers = 4, maxTotalBytes = 64L * 1024L)
        val payload = ByteArray(1024) { it.toByte() }

        // Upload 1: acquire direct buffer, fill, and release via completion callback.
        val firstBuf = pool.acquire(payload.size)
        assertTrue(firstBuf.isDirect)
        val _ = firstBuf.put(payload)
        val _ = firstBuf.flip()
        assertEquals(0, pool.pooledCount)
        pool.release(firstBuf)
        assertEquals(1, pool.pooledCount)
        assertEquals(1024L, pool.pooledBytes)

        // Upload 2: reuses the exact same direct buffer without re-allocating.
        val secondBuf = pool.acquire(payload.size)
        assertSame(firstBuf, secondBuf)
        assertEquals(1L, pool.hitCount)
        pool.release(secondBuf)

        // Normal trim clears idle buffers while keeping pool usable.
        pool.clear()
        assertFalse(pool.isClosed)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)

        // Destroy closes pool and rejects late completion callbacks.
        val inFlight = pool.acquire(512)
        pool.close()
        assertTrue(pool.isClosed)
        pool.release(inFlight)
        assertEquals(0, pool.pooledCount)
        assertEquals(0L, pool.pooledBytes)
    }

    @Test
    fun normalTrimEvictsGpuTexturesClearsCachesAndReloadsOnlyOnValidSwapChain() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val trimCoordinator = BuildStudioTrimCoordinator(controller)
        val stagingPool = DressingRoomStagingBufferPool(maxBuffers = 4, maxTotalBytes = 32L * 1024L)
        val session = OfflineBuildStudioSession()

        val texId1 = UUID.randomUUID()
        val texId2 = UUID.randomUUID()
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = true,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        assertEquals(
            2,
            controller.commitDecodedTextures(
                decoded = mapOf(texId1 to texData, texId2 to texData),
                deviceTier = DeviceTier.CONSTRAINED,
            ) { _, _ -> "gpu-tex" },
        )
        val pooledBuf = stagingPool.acquire(1024)
        stagingPool.release(pooledBuf)
        assertEquals(1, stagingPool.pooledCount)

        val events = ArrayList<String>()
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() {
                val _ = events.add("cancelLoad")
            }

            override fun clearSceneGeometry() {
                val _ = events.add("clearPrimScene")
            }

            override fun flushAndWait(reason: String): Boolean {
                val _ = events.add("flush")
                return true
            }

            override fun onBeforeDestroyTexture(texture: String) {
                val _ = events.add("unbind:$texture")
            }

            override fun destroyTexture(texture: String) {
                val _ = events.add("destroy:$texture")
            }

            override fun trimMaterials(aggressive: Boolean) {
                val _ = events.add("trimMaterials")
            }

            override fun reclaimRetiredMaterials() {
                val _ = events.add("reclaimRetired")
            }

            override fun clearStagingPool() {
                stagingPool.clear()
                val _ = events.add("clearStagingPool")
            }

            override fun clearSessionCaches() {
                session.clearCaches()
                val _ = events.add("clearSessionCaches")
            }

            override fun releaseScratchBuffers() {
                val _ = events.add("releaseScratchBuffers")
            }

            override fun markSceneGeometryDirty() {
                val _ = events.add("markSceneGeometryDirty")
            }

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                val _ = events.add("requestActiveFrameIfVisible")
            }
        }
        val result = trimCoordinator.executeNormalTrim(host = host)

        assertTrue(result.completed)
        assertEquals(2, result.evictedTextures)
        assertEquals(0, controller.residentCount)
        assertEquals(0L, controller.residentBytes)
        assertTrue(controller.textureMetadata.isEmpty())
        assertFalse(texId1 in controller.attemptedTextureIds)
        assertFalse(texId2 in controller.attemptedTextureIds)
        assertEquals(0, stagingPool.pooledCount)
        assertTrue(trimCoordinator.texturesEvictedByTrim)

        // Verify flush happened before unbind and unbind happened before destroy.
        val flushIdx = events.indexOf("flush")
        val firstUnbindIdx = events.indexOfFirst { it.startsWith("unbind:") }
        val firstDestroyIdx = events.indexOfFirst { it.startsWith("destroy:") }
        assertTrue(flushIdx in 0 until firstUnbindIdx)
        assertTrue(firstUnbindIdx < firstDestroyIdx)
        assertTrue("clearStagingPool" in events)
        assertTrue("clearSessionCaches" in events)
        assertTrue("releaseScratchBuffers" in events)

        // Reload must NOT trigger without a valid swap chain or while a load is already running.
        var reloadCalls = 0
        assertFalse(
            trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = false,
                isLoadRunning = false,
                startTextureLoad = { reloadCalls++ },
            ),
        )
        assertFalse(
            trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = true,
                startTextureLoad = { reloadCalls++ },
            ),
        )
        assertEquals(0, reloadCalls)
        assertTrue(trimCoordinator.texturesEvictedByTrim)

        // Once rendering resumes on a valid swap chain, reload triggers exactly once.
        assertTrue(
            trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = false,
                startTextureLoad = { reloadCalls++ },
            ),
        )
        assertEquals(1, reloadCalls)
        assertFalse(trimCoordinator.texturesEvictedByTrim)
        assertFalse(
            trimCoordinator.reloadEvictedTexturesIfNeeded(
                hasValidSwapChain = true,
                isLoadRunning = false,
                startTextureLoad = { reloadCalls++ },
            ),
        )
        assertEquals(1, reloadCalls)
    }

    @Test
    fun normalTrimFlushTimeoutSkipsNativeTeardownPreservesTexturesAndRearmsPendingTrim() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val trimCoordinator = BuildStudioTrimCoordinator(controller)
        val stagingPool = DressingRoomStagingBufferPool(maxBuffers = 4, maxTotalBytes = 32L * 1024L)
        val pendingTrim = PendingTrimSignal()
        pendingTrim.request(MemoryTrimTier.NORMAL)

        val texId = UUID.randomUUID()
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        assertEquals(
            1,
            controller.commitDecodedTextures(
                decoded = mapOf(texId to texData),
                deviceTier = DeviceTier.CONSTRAINED,
            ) { _, _ -> "gpu-tex" },
        )
        val pooledBuf = stagingPool.acquire(1024)
        stagingPool.release(pooledBuf)
        assertEquals(1, stagingPool.pooledCount)

        val consumedTier = pendingTrim.consumeTier()!!
        val events = ArrayList<String>()
        var flushSucceeds = false
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() {
                val _ = events.add("cancelLoad")
            }

            override fun clearSceneGeometry() {
                val _ = events.add("clearPrimScene")
            }

            override fun flushAndWait(reason: String): Boolean {
                val _ = events.add("flush:$flushSucceeds")
                return flushSucceeds
            }

            override fun onBeforeDestroyTexture(texture: String) {
                val _ = events.add("unbind:$texture")
            }

            override fun destroyTexture(texture: String) {
                val _ = events.add("destroy:$texture")
            }

            override fun trimMaterials(aggressive: Boolean) {
                val _ = events.add("trimMaterials")
            }

            override fun reclaimRetiredMaterials() {
                val _ = events.add("reclaimRetired")
            }

            override fun clearStagingPool() {
                stagingPool.clear()
                val _ = events.add("clearStagingPool")
            }

            override fun clearSessionCaches() {
                val _ = events.add("clearSessionCaches")
            }

            override fun releaseScratchBuffers() {
                val _ = events.add("releaseScratchBuffers")
            }

            override fun markSceneGeometryDirty() {
                val _ = events.add("markSceneGeometryDirty")
            }

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                val _ = events.add("requestActiveFrameIfVisible")
            }
        }
        val timedOutResult = trimCoordinator.executeNormalTrim(host = host)
        if (!timedOutResult.completed) {
            pendingTrim.request(consumedTier)
        }

        assertFalse(timedOutResult.completed)
        assertEquals(0, timedOutResult.evictedTextures)
        assertEquals(1, controller.residentCount)
        assertNotNull(controller.colorTexture(texId))
        assertFalse(trimCoordinator.texturesEvictedByTrim)
        assertEquals(0, stagingPool.pooledCount)
        assertEquals(
            listOf(
                "cancelLoad",
                "flush:false",
                "clearStagingPool",
                "clearSessionCaches",
                "releaseScratchBuffers",
            ),
            events,
        )
        assertTrue(pendingTrim.isPending)

        // Retry once flush succeeds: scene is cleared, texture is evicted, and materials are reclaimed.
        events.clear()
        flushSucceeds = true
        val retryTier = pendingTrim.consumeTier()!!
        assertEquals(MemoryTrimTier.NORMAL, retryTier)
        val retryResult = trimCoordinator.executeNormalTrim(host = host)

        assertTrue(retryResult.completed)
        assertEquals(1, retryResult.evictedTextures)
        assertEquals(0, controller.residentCount)
        assertNull(controller.colorTexture(texId))
        assertTrue(trimCoordinator.texturesEvictedByTrim)
        assertFalse(pendingTrim.isPending)
        val flushIdx = events.indexOf("flush:true")
        val clearIdx = events.indexOf("clearPrimScene")
        val destroyIdx = events.indexOfFirst { it.startsWith("destroy:") }
        val reclaimIdx = events.indexOf("reclaimRetired")
        assertTrue(flushIdx in 0 until clearIdx)
        assertTrue(clearIdx < destroyIdx)
        assertTrue(destroyIdx < reclaimIdx)
    }

    @Test
    fun textureBudgetControllerEnforcesCapOnRuntimeTierDowngradeAndRetriesOnUpgrade() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val ids = List(24) { UUID.randomUUID() }
        assertEquals(
            24,
            controller.commitDecodedTextures(ids.associateWith { texData }, DeviceTier.STANDARD) { _, _ -> "std-tex" },
        )
        assertEquals(24, controller.residentCount)

        // Downgrade to CONSTRAINED (16 max) evicts 8 oldest textures with flush + unbind + destroy.
        val events = ArrayList<String>()
        val evicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(8, evicted)
        assertEquals(16, controller.residentCount)
        assertEquals("flush", events.first())
        for (evictedId in ids.take(8)) {
            assertNull(controller.colorTexture(evictedId))
            assertFalse(evictedId in controller.attemptedTextureIds)
        }

        // Mark a non-resident miss, then verify upgrade clears only unresident attempts.
        val missedId = UUID.randomUUID()
        controller.markAttempted(missedId)
        assertTrue(missedId in controller.attemptedTextureIds)
        controller.clearUnresidentAttempts()
        assertFalse(missedId in controller.attemptedTextureIds)
        assertEquals(16, controller.attemptedTextureIds.size)
    }

    @Test
    fun evictUnreferencedDefersDestructionOnFlushTimeoutAndSucceedsOnRetry() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val keepId = UUID.randomUUID()
        val removeId1 = UUID.randomUUID()
        val removeId2 = UUID.randomUUID()
        val allIds = listOf(keepId, removeId1, removeId2)
        assertEquals(
            3,
            controller.commitDecodedTextures(
                decoded = allIds.associateWith { texData },
                deviceTier = DeviceTier.CONSTRAINED,
            ) { id, _ -> "tex-$id" },
        )
        assertEquals(3, controller.residentCount)
        assertEquals(3L * 1024L, controller.residentBytes)

        // When flushAndWait times out, return 0 and preserve all resident textures and accounting.
        val events = ArrayList<String>()
        val timedOutEvicted = controller.evictUnreferenced(
            activeTextureIds = setOf(keepId),
            flushAndWait = {
                val _ = events.add("flush:false")
                false
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(0, timedOutEvicted)
        assertEquals(listOf("flush:false"), events)
        assertEquals(3, controller.residentCount)
        assertEquals(3L * 1024L, controller.residentBytes)
        for (id in allIds) {
            assertNotNull(controller.colorTexture(id))
            assertNotNull(controller.metadataFor(id))
            assertTrue(id in controller.attemptedTextureIds)
        }

        // Retrying once flush succeeds evicts the unreferenced textures in unbind-before-destroy order.
        events.clear()
        val retriedEvicted = controller.evictUnreferenced(
            activeTextureIds = setOf(keepId),
            flushAndWait = {
                val _ = events.add("flush:true")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(2, retriedEvicted)
        assertEquals(1, controller.residentCount)
        assertEquals(1024L, controller.residentBytes)
        assertEquals("flush:true", events.first())
        assertEquals(5, events.size)
        for (i in 1 until events.size step 2) {
            assertTrue(events[i].startsWith("unbind:"))
            assertTrue(events[i + 1].startsWith("destroy:"))
        }
        assertNotNull(controller.colorTexture(keepId))
        for (removedId in listOf(removeId1, removeId2)) {
            assertNull(controller.colorTexture(removedId))
            assertNull(controller.metadataFor(removedId))
            assertFalse(removedId in controller.attemptedTextureIds)
        }
    }

    @Test
    fun enforceTierCapDefersDestructionOnFlushTimeoutAndSucceedsOnRetry() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val ids = List(20) { UUID.randomUUID() }
        assertEquals(
            20,
            controller.commitDecodedTextures(
                decoded = ids.associateWith { texData },
                deviceTier = DeviceTier.STANDARD,
            ) { id, _ -> "std-$id" },
        )
        assertEquals(20, controller.residentCount)
        assertEquals(20L * 1024L, controller.residentBytes)

        // When flushAndWait times out during downgrade to CONSTRAINED (16 max), defer teardown.
        val events = ArrayList<String>()
        val timedOutEvicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush:false")
                false
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(0, timedOutEvicted)
        assertEquals(listOf("flush:false"), events)
        assertEquals(20, controller.residentCount)
        assertEquals(20L * 1024L, controller.residentBytes)
        for (id in ids) {
            assertNotNull(controller.colorTexture(id))
            assertNotNull(controller.metadataFor(id))
            assertTrue(id in controller.attemptedTextureIds)
        }

        // Retrying once flush succeeds evicts the 4 oldest textures to satisfy the CONSTRAINED cap.
        events.clear()
        val retriedEvicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush:true")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(4, retriedEvicted)
        assertEquals(16, controller.residentCount)
        assertEquals(16L * 1024L, controller.residentBytes)
        assertEquals("flush:true", events.first())
        assertEquals(9, events.size)
        for (i in 1 until events.size step 2) {
            assertTrue(events[i].startsWith("unbind:"))
            assertTrue(events[i + 1].startsWith("destroy:"))
        }
        for (evictedId in ids.take(4)) {
            assertNull(controller.colorTexture(evictedId))
            assertNull(controller.metadataFor(evictedId))
            assertFalse(evictedId in controller.attemptedTextureIds)
        }
        for (retainedId in ids.drop(4)) {
            assertNotNull(controller.colorTexture(retainedId))
        }
    }

    @Test
    fun selectBuildStudioPrimsForUploadCapsConstrainedAt350WhileRetainingSelectedPrimsAndLinksets() {
        val scene = SceneStore()
        // Populate 1,000 prims placed at x = 1..1000m from origin.
        for (i in 1..1000) {
            scene.putObject(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(i.toFloat(), 0f, 0.5f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    params = PrimParams(),
                ),
            )
        }
        // Make prim 900 a linkset root with far-away children 901 and 902.
        scene.putObject(
            SimObject(
                localId = 901L,
                fullId = UUID.randomUUID(),
                parentId = 900L,
                pcode = PCode.PRIM,
                position = Vec3(1f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )
        scene.putObject(
            SimObject(
                localId = 902L,
                fullId = UUID.randomUUID(),
                parentId = 900L,
                pcode = PCode.PRIM,
                position = Vec3(2f, 0f, 0f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )

        val selectedIds = listOf(900L, 999L)
        val cameraTarget = Vec3(0f, 0f, 0.5f)
        val selectedForUpload = selectBuildStudioPrimsForUpload(
            scene = scene,
            selectedLocalIds = selectedIds,
            cameraTarget = cameraTarget,
            deviceTier = DeviceTier.CONSTRAINED,
        )

        val expectedCap = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).maxDrawnObjects
        assertEquals(350, expectedCap)
        assertEquals(expectedCap, selectedForUpload.size)

        val uploadedIds = selectedForUpload.map { it.localId }
        // Directly selected prims (900, 999) come first, followed by linkset members (901, 902).
        assertEquals(listOf(900L, 999L), uploadedIds.take(2))
        assertTrue(901L in uploadedIds.take(4))
        assertTrue(902L in uploadedIds.take(4))

        // Remaining 346 slots are filled with the nearest prims (1..346) to cameraTarget.
        val nearestRemaining = uploadedIds.drop(4)
        assertEquals((1L..346L).toList(), nearestRemaining)
    }

    @Test
    fun textureLoadQueueDrainsOverlappingBatchesWithoutStrandingEarlierUuids() {
        val queue = BuildStudioTextureLoadQueue()
        val texA = UUID.randomUUID()
        val texB = UUID.randomUUID()
        val texC = UUID.randomUUID()

        // First edit schedules [texA, texB] and starts batch 1.
        assertTrue(queue.enqueue(listOf(texA, texB)))
        assertEquals(setOf(texA, texB), queue.pendingTextureIds)
        val batch1 = queue.startNextBatch()
        assertNotNull(batch1)
        assertEquals(listOf(texA, texB), batch1!!.ids)
        assertTrue(queue.isBatchRunning)
        assertTrue(queue.pendingTextureIds.isEmpty())
        assertEquals(setOf(texA, texB), queue.inFlightTextureIds)
        assertTrue(queue.attemptedTextureIds.isEmpty())

        // Overlapping edit schedules [texA, texB, texC] while batch 1 is still decoding:
        // in-flight UUIDs are neither duplicated nor cancelled, and texC queues in pending.
        assertTrue(queue.enqueue(listOf(texA, texB, texC)))
        assertEquals(setOf(texC), queue.pendingTextureIds)
        assertEquals(setOf(texA, texB), queue.inFlightTextureIds)
        assertNull("Must not start a second batch while batch 1 is in flight", queue.startNextBatch())

        // Batch 1 completes: texA and texB move to attempted, then pending texC drains as batch 2.
        assertTrue(queue.completeBatch(batch1, completedIds = listOf(texA, texB)))
        assertFalse(queue.isBatchRunning)
        assertTrue(queue.inFlightTextureIds.isEmpty())
        assertEquals(setOf(texA, texB), queue.attemptedTextureIds)
        assertTrue(queue.hasPending)

        val batch2 = queue.startNextBatch()
        assertNotNull(batch2)
        assertEquals(listOf(texC), batch2!!.ids)
        assertEquals(setOf(texC), queue.inFlightTextureIds)
        assertTrue(queue.pendingTextureIds.isEmpty())

        assertTrue(queue.completeBatch(batch2, completedIds = listOf(texC)))
        assertFalse(queue.isBatchRunning)
        assertFalse(queue.hasPending)
        assertEquals(setOf(texA, texB, texC), queue.attemptedTextureIds)
    }

    @Test
    fun textureLoadQueueReleasesCancelledAndBudgetSkippedUuidsWhileSkippingCacheMisses() {
        val queue = BuildStudioTextureLoadQueue()
        val texA = UUID.randomUUID()
        val texMiss = UUID.randomUUID()
        val texBudgetSkipped = UUID.randomUUID()

        // Cancelled batch releases unfinished UUIDs from inFlight without marking them attempted.
        assertTrue(queue.enqueue(listOf(texA, texMiss)))
        val cancelledBatch = queue.startNextBatch()!!
        assertEquals(setOf(texA, texMiss), queue.inFlightTextureIds)
        queue.releaseBatch(cancelledBatch)
        assertFalse(queue.isBatchRunning)
        assertTrue(queue.inFlightTextureIds.isEmpty())
        assertTrue(queue.attemptedTextureIds.isEmpty())

        // Cancelled UUIDs remain retryable on the next schedule call.
        assertTrue(queue.enqueue(listOf(texA, texMiss, texBudgetSkipped)))
        val retryBatch = queue.startNextBatch()!!
        assertEquals(listOf(texA, texMiss, texBudgetSkipped), retryBatch.ids)

        // Stale release from the earlier cancelled batch must not affect the newer active batch.
        queue.releaseBatch(cancelledBatch)
        assertTrue(queue.isActiveBatch(retryBatch))
        assertEquals(setOf(texA, texMiss, texBudgetSkipped), queue.inFlightTextureIds)

        // texA uploaded and texMiss was a cache miss (both completed); texBudgetSkipped was skipped due to budget.
        assertTrue(queue.completeBatch(retryBatch, completedIds = listOf(texA, texMiss)))
        assertTrue(queue.inFlightTextureIds.isEmpty())
        assertEquals(setOf(texA, texMiss), queue.attemptedTextureIds)

        // Cache miss (and uploaded texA) must not be retried, while budget-skipped UUID remains eligible.
        assertFalse(queue.enqueue(listOf(texA, texMiss)))
        assertTrue(queue.pendingTextureIds.isEmpty())
        assertTrue(queue.enqueue(listOf(texMiss, texBudgetSkipped)))
        assertEquals(setOf(texBudgetSkipped), queue.pendingTextureIds)

        // Teardown clear resets pending, in-flight, and attempted sets.
        val finalBatch = queue.startNextBatch()!!
        assertEquals(setOf(texBudgetSkipped), queue.inFlightTextureIds)
        queue.clear()
        assertFalse(queue.isBatchRunning)
        assertFalse(queue.hasPending)
        assertFalse(queue.isActiveBatch(finalBatch))
        assertTrue(queue.pendingTextureIds.isEmpty())
        assertTrue(queue.inFlightTextureIds.isEmpty())
        assertTrue(queue.attemptedTextureIds.isEmpty())
    }

    @Test
    fun collectActiveBuildStudioTextureColorSpacesCollectsPbrOverridesBaseMaterialsAndLegacyTextures() {
        val legacyTex = UUID.randomUUID()
        val baseColorTex = UUID.randomUUID()
        val normalTex = UUID.randomUUID()
        val mrTex = UUID.randomUUID()
        val emissiveTex = UUID.randomUUID()
        val occlusionTex = UUID.randomUUID()
        val sharedColorAndNormalTex = UUID.randomUUID()
        val baseMatId = UUID.randomUUID()

        val scene = SceneStore()
        val prim = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = legacyTex,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(baseMatId),
        )
        scene.putObject(prim)
        scene.setLocalFaceOverride(
            localId = 42L,
            faceIndex = 0,
            override = MaterialOverride(
                textures = listOf(baseColorTex, normalTex, mrTex, emissiveTex),
            ),
        )
        scene.setLocalFaceOverride(
            localId = 42L,
            faceIndex = 1,
            override = MaterialOverride(
                textures = listOf(sharedColorAndNormalTex, sharedColorAndNormalTex),
            ),
        )

        val baseMaterials = mapOf(
            baseMatId to GltfMaterial(
                textures = mapOf(TextureSlot.OCCLUSION to occlusionTex),
            ),
        )

        val colorSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = scene.snapshot(),
            overridesForObject = scene::overridesFor,
            baseMaterialLookup = baseMaterials::get,
        )
        assertEquals(setOf(TextureColorSpace.SRGB), colorSpaces[legacyTex])
        assertEquals(setOf(TextureColorSpace.SRGB), colorSpaces[baseColorTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[normalTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[mrTex])
        assertEquals(setOf(TextureColorSpace.SRGB), colorSpaces[emissiveTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[occlusionTex])
        assertEquals(setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR), colorSpaces[sharedColorAndNormalTex])

        val activeIds = collectActiveBuildStudioTextureIds(
            objects = scene.snapshot(),
            overridesForObject = scene::overridesFor,
            baseMaterialLookup = baseMaterials::get,
        )
        assertEquals(
            setOf(legacyTex, baseColorTex, normalTex, mrTex, emissiveTex, occlusionTex, sharedColorAndNormalTex),
            activeIds,
        )
    }

    @Test
    fun textureBudgetControllerHandlesDualColorSpaceUploadAccountingReselectionAndEviction() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val normalOnlyId = UUID.randomUUID()
        val dualUseId = UUID.randomUUID()

        fun tex16(): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val formatsByUpload = ArrayList<Texture.InternalFormat>()
        val firstRequired = mapOf(
            normalOnlyId to setOf(TextureColorSpace.LINEAR),
            dualUseId to setOf(TextureColorSpace.SRGB),
        )
        val uploadedFirst = controller.commitDecodedTextures(
            decoded = mapOf(normalOnlyId to tex16(), dualUseId to tex16()),
            deviceTier = DeviceTier.CONSTRAINED,
            requiredColorSpaces = firstRequired,
        ) { _, format ->
            val _ = formatsByUpload.add(format)
            "tex-${format.name}"
        }
        assertEquals(2, uploadedFirst)
        assertEquals(listOf(Texture.InternalFormat.RGBA8, Texture.InternalFormat.SRGB8_A8), formatsByUpload)
        assertNull(controller.colorTexture(normalOnlyId))
        assertNotNull(controller.linearTexture(normalOnlyId))
        assertNotNull(controller.colorTexture(dualUseId))
        assertNull(controller.linearTexture(dualUseId))
        assertEquals(2, controller.residentCount)
        assertEquals(2L * 1024L, controller.residentBytes)

        // Reuse dualUseId on a LINEAR slot too: must be re-selected and uploaded as RGBA8.
        val expandedRequired = mapOf(
            normalOnlyId to setOf(TextureColorSpace.LINEAR),
            dualUseId to setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR),
        )
        controller.clearAttemptsForMissingColorSpaces(expandedRequired)
        val missing = controller.selectMissingIdsToLoad(
            activeTextureIds = listOf(normalOnlyId, dualUseId),
            deviceTier = DeviceTier.CONSTRAINED,
            requiredColorSpaces = expandedRequired,
        )
        assertEquals(listOf(dualUseId), missing)

        val uploadedSecond = controller.commitDecodedTextures(
            decoded = mapOf(dualUseId to tex16()),
            deviceTier = DeviceTier.CONSTRAINED,
            requiredColorSpaces = expandedRequired,
        ) { _, format -> "tex2-${format.name}" }
        assertEquals(1, uploadedSecond)
        assertNotNull(controller.colorTexture(dualUseId))
        assertNotNull(controller.linearTexture(dualUseId))
        assertEquals(3, controller.residentCount)
        assertEquals(3L * 1024L, controller.residentBytes)

        // Evicting dualUseId must flush once, unbind+destroy BOTH sRGB and linear GPU textures, and reclaim 2x bytes.
        val events = ArrayList<String>()
        val evicted = controller.evictUnreferenced(
            activeTextureIds = setOf(normalOnlyId),
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(1, evicted)
        assertEquals(1, controller.residentCount)
        assertEquals(1024L, controller.residentBytes)
        assertEquals(5, events.size)
        assertEquals("flush", events[0])
        assertTrue(events[1].startsWith("unbind:"))
        assertTrue(events[2].startsWith("destroy:"))
        assertTrue(events[3].startsWith("unbind:"))
        assertTrue(events[4].startsWith("destroy:"))
        assertNull(controller.colorTexture(dualUseId))
        assertNull(controller.linearTexture(dualUseId))
    }

    @Test
    fun resolveBuildStudioFaceDecisionHandlesPbrAlphaModesCutoffAndBaseColorAlpha() {
        val opaqueFace = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val pbrOpaque = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, pbrOpaque.shader)

        val pbrMask = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.35f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, pbrMask.shader)
        assertEquals(0.35f, pbrMask.resolvedAlpha.alphaCutoff, 1e-4f)

        val pbrBlend = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrBaseColorAlpha = 0.45f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, pbrBlend.shader)
        assertEquals(0.45f, pbrBlend.effectiveAlpha, 1e-4f)
    }

    @Test
    fun resolveBuildStudioFaceDecisionRoutesUnlitPbrAcrossAlphaModesAndOverridesRefraction() {
        val opaqueFace = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val unlitOpaque = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            isUnlit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, unlitOpaque.shader)

        val unlitMask = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.35f,
            isUnlit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK, unlitMask.shader)
        assertEquals(0.35f, unlitMask.resolvedAlpha.alphaCutoff, 1e-4f)

        val unlitBlend = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrBaseColorAlpha = 0.45f,
            isUnlit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, unlitBlend.shader)
        assertEquals(0.45f, unlitBlend.effectiveAlpha, 1e-4f)

        val litTransmissiveThin = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            transmissionFactor = 0.8f,
            allowLitRefraction = true,
            isUnlit = false,
            thicknessFactor = 0f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT, litTransmissiveThin.shader)

        val litTransmissiveSolid = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            transmissionFactor = 0.8f,
            allowLitRefraction = true,
            isUnlit = false,
            thicknessFactor = 0.25f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT, litTransmissiveSolid.shader)

        val unlitTransmissiveOpaque = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            transmissionFactor = 0.8f,
            allowLitRefraction = true,
            isUnlit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, unlitTransmissiveOpaque.shader)

        val unlitTransmissiveBlend = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrBaseColorAlpha = 0.6f,
            transmissionFactor = 0.8f,
            allowLitRefraction = true,
            isUnlit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, unlitTransmissiveBlend.shader)
    }

    @Test
    fun resolveBuildStudioFaceDecisionFallsBackToUnlitWhenAllowLitIsFalse() {
        val opaqueFace = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val opaqueFallback = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, opaqueFallback.shader)

        val maskFallback = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.42f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK, maskFallback.shader)
        assertEquals(0.42f, maskFallback.resolvedAlpha.alphaCutoff, 1e-4f)

        val blendFallback = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrBaseColorAlpha = 0.5f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, blendFallback.shader)

        val refractiveFallback = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            transmissionFactor = 0.9f,
            allowLitRefraction = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE, refractiveFallback.shader)
    }

    @Test
    fun resolveBuildStudioUnlitFaceArgsForwardsPbrKhrAndEmissiveArgumentsAcrossUnlitShaders() {
        val faceApp = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(0.9f, 0.8f, 0.7f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0.25f,
        )
        val baseTexId = UUID.randomUUID()
        val emissiveTexId = UUID.randomUUID()
        val baseKhr = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val emissiveKhr = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 4f, scaleV = 5f, rotation = 0.75f)
        val pbr = ResolvedPbr(
            baseColor = floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f),
            metallic = 0f,
            roughness = 1f,
            emissive = floatArrayOf(0.8f, 0.5f, 0.1f),
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.35f,
            doubleSided = true,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTexId,
                TextureSlot.EMISSIVE to emissiveTexId,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to baseKhr,
                TextureSlot.EMISSIVE to emissiveKhr,
            ),
            unlit = true,
        )
        val lighting = Lighting()

        val maskDecision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.35f,
            isUnlit = true,
        )
        val maskArgs = resolveBuildStudioUnlitFaceArgs(
            faceApp = faceApp,
            decision = maskDecision,
            baseTex = "base-tex",
            baseNeedsSrgbDecode = true,
            lighting = lighting,
            outputLinear = true,
            pbr = pbr,
            khr = baseKhr,
            emissiveTex = "emissive-tex",
            emissiveKhr = emissiveKhr,
            emissiveNeedsSrgbDecode = true,
        )
        assertFalse(maskArgs.blend)
        assertTrue(maskArgs.masked)
        assertEquals(0.35f, maskArgs.cutoff, 1e-4f)
        assertTrue(maskArgs.doubleSided)
        assertTrue(maskArgs.outputLinear)
        assertSame(pbr, maskArgs.pbr)
        assertSame(baseKhr, maskArgs.khr)
        assertEquals("base-tex", maskArgs.texture)
        assertTrue(maskArgs.baseTextureRequiresShaderSrgbDecode)
        assertEquals("emissive-tex", maskArgs.emissiveTexture)
        assertSame(emissiveKhr, maskArgs.emissiveKhr)
        assertTrue(maskArgs.emissiveTextureRequiresShaderSrgbDecode)

        val blendDecision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrBaseColorAlpha = 0.5f,
        )
        val blendArgs = resolveBuildStudioUnlitFaceArgs(
            faceApp = faceApp,
            decision = blendDecision,
            baseTex = "base-tex",
            baseNeedsSrgbDecode = false,
            lighting = lighting,
            outputLinear = false,
            pbr = pbr,
            khr = baseKhr,
            emissiveTex = "emissive-tex",
            emissiveKhr = emissiveKhr,
            emissiveNeedsSrgbDecode = true,
        )
        assertTrue(blendArgs.blend)
        assertFalse(blendArgs.masked)
        assertEquals(0.5f, blendArgs.cutoff, 1e-4f)
        assertTrue(blendArgs.doubleSided)
        assertFalse(blendArgs.outputLinear)
        assertSame(pbr, blendArgs.pbr)
        assertSame(baseKhr, blendArgs.khr)
        assertEquals("emissive-tex", blendArgs.emissiveTexture)
        assertSame(emissiveKhr, blendArgs.emissiveKhr)
        assertTrue(blendArgs.emissiveTextureRequiresShaderSrgbDecode)

        val opaqueDecision = resolveBuildStudioFaceDecision(
            faceApp = faceApp,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            allowLit = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
        )
        val opaqueArgs = resolveBuildStudioUnlitFaceArgs(
            faceApp = faceApp,
            decision = opaqueDecision,
            baseTex = "base-tex",
            baseNeedsSrgbDecode = true,
            lighting = lighting,
            outputLinear = false,
            pbr = pbr,
            khr = baseKhr,
            emissiveTex = "emissive-tex",
            emissiveKhr = emissiveKhr,
            emissiveNeedsSrgbDecode = false,
        )
        assertFalse(opaqueArgs.blend)
        assertFalse(opaqueArgs.masked)
        assertEquals(0.5f, opaqueArgs.cutoff, 1e-4f)
        assertTrue(opaqueArgs.doubleSided)
        assertFalse(opaqueArgs.outputLinear)
        assertSame(pbr, opaqueArgs.pbr)
        assertSame(baseKhr, opaqueArgs.khr)
        assertEquals("emissive-tex", opaqueArgs.emissiveTexture)
        assertSame(emissiveKhr, opaqueArgs.emissiveKhr)
        assertFalse(opaqueArgs.emissiveTextureRequiresShaderSrgbDecode)
    }

    @Test
    fun decodeBuildStudioTextureHydratesLocalPngAndWebpWithoutAssetCacheManager() {
        val tempDir = Files.createTempDirectory("offline-studio-local-tex").toFile()
        try {
            val store = StudioLocalAssetStore(
                projectDir = tempDir,
                pngCodec = MinimalRgbaPngCodec,
            )
            // 16x16 bottom-up RGBA8 where bottom row (y=0 in bottom-up) is red and top row (y=15) is blue.
            val rgbaBottomUp = ByteArray(16 * 16 * 4)
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val idx = (y * 16 + x) * 4
                    if (y >= 8) {
                        // Top half in bottom-up -> should become top half (y=0..3) in top-down output.
                        rgbaBottomUp[idx] = 0
                        rgbaBottomUp[idx + 1] = 0
                        rgbaBottomUp[idx + 2] = (-1).toByte()
                        rgbaBottomUp[idx + 3] = (-1).toByte()
                    } else {
                        rgbaBottomUp[idx] = (-1).toByte()
                        rgbaBottomUp[idx + 1] = 0
                        rgbaBottomUp[idx + 2] = 0
                        rgbaBottomUp[idx + 3] = (-1).toByte()
                    }
                }
            }
            val (entry, _) = store.register(
                displayName = "Local Brick",
                width = 16,
                height = 16,
                rgbaBottomUp = rgbaBottomUp,
                hasAlpha = false,
                pngBytes = ByteArray(0),
            )
            assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))

            val decodedPng = decodeBuildStudioTexture(
                id = entry.id,
                targetMax = 8,
                maxSourcePixels = 1024L * 1024L,
                localAssetStore = store,
                assetCacheManager = null,
            )
            assertNotNull(decodedPng)
            assertEquals(8, decodedPng!!.width)
            assertEquals(8, decodedPng.height)
            assertTrue(decodedPng.isTopDown)
            val topPixelR = decodedPng.levels.first()[0].toInt() and 0xFF
            val topPixelB = decodedPng.levels.first()[2].toInt() and 0xFF
            assertEquals(0, topPixelR)
            assertEquals(255, topPixelB)

            // WebP local asset path (synthetic local UUID stored as .webp decoded via injected decoder).
            val webpLocalId = UUID.fromString("4c504c54-4c54-4000-8000-000000000099")
            assertTrue(LocalTextureRegistry.isLocalTextureId(webpLocalId))
            val _ = store.assetsDir.mkdirs()
            val webpBytes = byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x00, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50)
            File(store.assetsDir, "$webpLocalId.webp").writeBytes(webpBytes)

            var decoderSawBytes = false
            val decodedWebp = decodeBuildStudioTexture(
                id = webpLocalId,
                targetMax = 4,
                maxSourcePixels = 1024L * 1024L,
                localAssetStore = store,
                assetCacheManager = null,
                encodedImageDecoder = { bytes, maxDim ->
                    decoderSawBytes = bytes.contentEquals(webpBytes) && maxDim == 4
                    TextureData(
                        width = 4,
                        height = 4,
                        hasAlpha = true,
                        levels = listOf(ByteArray(4 * 4 * 4) { (-1).toByte() }),
                        isFullyTransparent = false,
                        isTopDown = true,
                    )
                },
            )
            assertTrue(decoderSawBytes)
            assertNotNull(decodedWebp)
            assertEquals(4, decodedWebp!!.width)
            assertTrue(decodedWebp.isTopDown)
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun resolveBuildStudioRenderProfileResolvesTieredAnisotropyAcrossBatteryAndThermalStates() {
        val highEnd = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
        )
        assertEquals(WorldRenderOptimization.MAX_ANISOTROPY_LEVEL, highEnd.anisotropyLevel, 0.001f)

        val standard = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
        )
        assertEquals(4f, standard.anisotropyLevel, 0.001f)

        val constrained = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            postProcessingSupported = true,
        )
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, constrained.anisotropyLevel, 0.001f)

        val highEndPreThrottle = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertEquals(
            WorldRenderOptimization.THERMAL_PRE_THROTTLE_MAX_ANISOTROPY_LEVEL,
            highEndPreThrottle.anisotropyLevel,
            0.001f,
        )

        val standardPreThrottle = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.STANDARD,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
        )
        assertEquals(4f, standardPreThrottle.anisotropyLevel, 0.001f)

        val batterySaver = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            batterySaverEnabled = true,
        )
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, batterySaver.anisotropyLevel, 0.001f)

        val batteryGameMode = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            gameMode = AndroidGameMode.BATTERY,
        )
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, batteryGameMode.anisotropyLevel, 0.001f)

        val throttled = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = true,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, throttled.anisotropyLevel, 0.001f)

        val noPostProcessing = resolveBuildStudioRenderProfile(
            deviceTier = DeviceTier.HIGH_END,
            postProcessingSupported = false,
        )
        assertEquals(WorldRenderOptimization.MIN_ANISOTROPY_LEVEL, noPostProcessing.anisotropyLevel, 0.001f)
    }

    @Test
    fun buildStudioMipPlanGeneratesFullChainAndFallsBackToSingleLevelWhenUnsupported() {
        val rgbaPlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 256,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(10, rgbaPlan.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, rgbaPlan.usage)
        assertTrue(rgbaPlan.generateMipmaps)
        assertTrue(((Texture.Usage.DEFAULT or rgbaPlan.usage) and Texture.Usage.UPLOADABLE) != 0)

        val srgbPlan = resolveDressingRoomMipPlan(
            width = 256,
            height = 256,
            internalFormat = Texture.InternalFormat.SRGB8_A8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(9, srgbPlan.levels)
        assertEquals(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE, srgbPlan.usage)
        assertTrue(srgbPlan.generateMipmaps)

        val nonMipmappablePlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.SRGB8_A8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = false,
        )
        assertEquals(1, nonMipmappablePlan.levels)
        assertEquals(Texture.Usage.DEFAULT, nonMipmappablePlan.usage)
        assertFalse(nonMipmappablePlan.generateMipmaps)

        val softwareGlesPlan = resolveDressingRoomMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = false,
            formatMipmappable = true,
        )
        assertEquals(1, softwareGlesPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, softwareGlesPlan.usage)
        assertFalse(softwareGlesPlan.generateMipmaps)

        val oneByOnePlan = resolveDressingRoomMipPlan(
            width = 1,
            height = 1,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(1, oneByOnePlan.levels)
        assertEquals(Texture.Usage.DEFAULT, oneByOnePlan.usage)
        assertFalse(oneByOnePlan.generateMipmaps)

        val nonColorRenderableFormats = listOf(
            Texture.InternalFormat.ETC2_EAC_RGBA8,
            Texture.InternalFormat.ETC2_EAC_SRGBA8,
            Texture.InternalFormat.RGBA_ASTC_4x4,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            Texture.InternalFormat.DEPTH24,
        )
        for (format in nonColorRenderableFormats) {
            val fallbackPlan = resolveDressingRoomMipPlan(
                width = 512,
                height = 512,
                internalFormat = format,
                allowGpuMipmapGeneration = true,
                formatMipmappable = true,
            )
            assertEquals(1, fallbackPlan.levels)
            assertEquals(Texture.Usage.DEFAULT, fallbackPlan.usage)
            assertFalse(fallbackPlan.generateMipmaps)
        }
    }

    @Test
    fun collectActiveBuildStudioTextureColorSpacesOmitsUnusedSpecularSlot() {
        assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.SPECULAR))
        assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.BASE_COLOR))
        assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.EMISSIVE))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.NORMAL))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.METALLIC_ROUGHNESS))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.OCCLUSION))

        val baseColorTex = UUID.randomUUID()
        val normalTex = UUID.randomUUID()
        val mrTex = UUID.randomUUID()
        val emissiveTex = UUID.randomUUID()
        val occlusionTex = UUID.randomUUID()
        val specularTex = UUID.randomUUID()
        val baseMatId = UUID.randomUUID()

        val scene = SceneStore()
        scene.putObject(
            SimObject(
                localId = 77L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(),
                materialIds = listOf(baseMatId),
            ),
        )
        val baseMaterials = mapOf(
            baseMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseColorTex,
                    TextureSlot.NORMAL to normalTex,
                    TextureSlot.METALLIC_ROUGHNESS to mrTex,
                    TextureSlot.EMISSIVE to emissiveTex,
                    TextureSlot.OCCLUSION to occlusionTex,
                    TextureSlot.SPECULAR to specularTex,
                ),
            ),
        )

        val colorSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = scene.snapshot(),
            overridesForObject = scene::overridesFor,
            baseMaterialLookup = baseMaterials::get,
        )
        assertFalse("Unused SPECULAR texture must be excluded from GPU upload scheduling", specularTex in colorSpaces)
        assertEquals(
            setOf(baseColorTex, normalTex, mrTex, emissiveTex, occlusionTex),
            colorSpaces.keys,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverPrioritizesProjectMaterialsAndDecodesOffMainThread() = runTest {
        val cacheDir = Files.createTempDirectory("build-studio-async-resolver-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val grid = GridCacheKey.DEFAULT
            val sharedMatId = UUID.randomUUID()
            val diskOnlyMatId = UUID.randomUUID()
            val meshId = UUID.randomUUID()
            val sculptId = UUID.randomUUID()

            val projectMat = GltfMaterial(metallicFactor = 0.9f, roughnessFactor = 0.1f)
            val diskShadowedMat = GltfMaterial(metallicFactor = 0.2f, roughnessFactor = 0.8f)
            val diskOnlyMat = GltfMaterial(metallicFactor = 0.5f, roughnessFactor = 0.4f)
            fun gltfAssetEnvelope(mat: GltfMaterial): ByteArray = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to mat.toGltfJson(),
                ),
            )
            cacheManager.gltfAssets.put(
                "mat_$sharedMatId",
                gltfAssetEnvelope(diskShadowedMat),
            )
            cacheManager.gltfAssets.put(
                "mat_$diskOnlyMatId",
                gltfAssetEnvelope(diskOnlyMat),
            )

            val fakeMeshBytes = byteArrayOf(1, 2, 3, 4)
            val fakeSculptBytes = byteArrayOf(5, 6, 7, 8)
            val decodedMesh = LlMesh.Decoded(
                lod = "high_lod",
                faces = PrimVolume.build(PrimParams()).faces,
                hasSkin = false,
            )
            val decodedSculpt = J2kImage(
                width = 4,
                height = 4,
                components = 3,
                data = ByteArray(4 * 4 * 3) { 128.toByte() },
            )

            val ioDispatcher = StandardTestDispatcher(testScheduler)
            val mainDispatcher = StandardTestDispatcher(testScheduler)
            val meshDecodeCalls = AtomicInteger(0)
            val sculptDecodeCalls = AtomicInteger(0)
            val matParseCalls = AtomicInteger(0)

            val resolver = BuildStudioAsyncAssetResolver(
                projectBaseMaterialProvider = { id -> if (id == sharedMatId) projectMat else null },
                projectMeshBytesProvider = { id -> if (id == meshId) fakeMeshBytes else null },
                projectSculptBytesProvider = { id -> if (id == sculptId) fakeSculptBytes else null },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                deviceTierProvider = { DeviceTier.CONSTRAINED },
                ioDispatcher = ioDispatcher,
                mainDispatcher = mainDispatcher,
                materialParser = { bytes ->
                    val _ = matParseCalls.incrementAndGet()
                    GltfMaterial.parseAsset(bytes)
                },
                meshDecoder = { bytes, _, maxInflated ->
                    val _ = meshDecodeCalls.incrementAndGet()
                    assertEquals(LlMesh.CONSTRAINED_MAX_INFLATED_BYTES, maxInflated)
                    if (bytes.contentEquals(fakeMeshBytes)) decodedMesh else null
                },
                sculptDecoder = { bytes, _ ->
                    val _ = sculptDecodeCalls.incrementAndGet()
                    if (bytes.contentEquals(fakeSculptBytes)) decodedSculpt else null
                },
            )

            // .pfs material takes immediate precedence over grid disk cache without parsing disk bytes.
            assertEquals(projectMat, resolver.peekBaseMaterial(sharedMatId))
            // Unresolved disk material, mesh, and sculpt return null synchronously with zero I/O or decode.
            assertNull(resolver.peekBaseMaterial(diskOnlyMatId))
            assertNull(resolver.peekMesh(meshId))
            assertNull(resolver.peekSculpt(sculptId))
            assertEquals(0, matParseCalls.get())
            assertEquals(0, meshDecodeCalls.get())
            assertEquals(0, sculptDecodeCalls.get())

            val objects = listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(sharedMatId, diskOnlyMatId),
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = sculptId, type = 1),
                ),
            )

            var resolvedSummary: BuildStudioResolvedAssetsSummary? = null
            val job = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { summary -> resolvedSummary = summary },
            )
            assertNotNull(job)
            // Before IO dispatcher runs, nothing has been parsed/decoded on caller thread.
            assertEquals(0, matParseCalls.get())
            assertEquals(0, meshDecodeCalls.get())
            assertEquals(0, sculptDecodeCalls.get())

            advanceUntilIdle()

            assertEquals(
                BuildStudioResolvedAssetsSummary(
                    materialsResolved = 1,
                    meshesResolved = 1,
                    sculptsResolved = 1,
                ),
                resolvedSummary,
            )
            assertEquals(projectMat, resolver.peekBaseMaterial(sharedMatId))
            assertEquals(diskOnlyMat.metallicFactor, resolver.peekBaseMaterial(diskOnlyMatId)?.metallicFactor)
            assertSame(decodedMesh, resolver.peekMesh(meshId))
            assertSame(decodedSculpt, resolver.peekSculpt(sculptId))
            assertEquals(1, matParseCalls.get())
            assertEquals(1, meshDecodeCalls.get())
            assertEquals(1, sculptDecodeCalls.get())
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun oneResolutionBatchPreservesActiveMeshGeometryForRebuildAndPicking() = runTest {
        // The previous cache limit of 64 decoded meshes on constrained devices
        // evicted the earliest valid active object before the renderer could use it.
        // A future bounded design must preserve exact active geometry, rather than
        // substitute PrimVolume or make the mesh unavailable for picking.
        val meshIds = List(65) { UUID.randomUUID() }
        val meshes = meshIds.mapIndexed { index, id ->
            id to LlMesh.Decoded(
                lod = "high_lod",
                faces = listOf(
                    MeshFace(
                        faceIndex = 0,
                        positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f + index, 0f),
                        normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                        uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                        indices = intArrayOf(0, 1, 2),
                    ),
                ),
                hasSkin = false,
            )
        }.toMap()
        val objects = meshIds.mapIndexed { index, id ->
            SimObject(
                localId = index.toLong() + 1L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = id, type = 5),
            )
        }
        val dispatcher = StandardTestDispatcher(testScheduler)
        val resolver = BuildStudioAsyncAssetResolver(
            projectMeshBytesProvider = { id -> id.toString().encodeToByteArray() },
            deviceTierProvider = { DeviceTier.CONSTRAINED },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            meshDecoder = { bytes, _, _ -> meshes[UUID.fromString(bytes.decodeToString())] },
        )
        val session = OfflineBuildStudioSession(localMeshResolver = resolver::peekMesh)
        for (obj in objects) session.scene.putObject(obj)

        var resolved: BuildStudioResolvedAssetsSummary? = null
        val job = resolver.scheduleResolution(
            scope = this,
            objects = objects,
            onResolved = { resolved = it },
        )
        assertNotNull(job)
        advanceUntilIdle()
        assertEquals(BuildStudioResolvedAssetsSummary(meshesResolved = objects.size), resolved)

        for ((index, obj) in objects.withIndex()) {
            val expected = meshes.getValue(meshIds[index]).faces.single()
            val renderFaces = buildOfflineStudioPrimFaces(
                obj = obj,
                worldRot = Quat.IDENTITY,
                peekMesh = resolver::peekMesh,
            )
            assertSame(expected, renderFaces.single())
            assertSame(expected, session.pickingSupport.cpuFacesForPick(obj, 3f)?.single())
        }
    }

    @Test
    fun asyncAssetResolverSkipsSentinelMaterialMeshAndSculptIds() = runTest {
        // BoM/invisible/default-avatar sentinels name no material, mesh, or sculpt map:
        // peek must not consult project providers and collectPendingAssets
        // must not queue them for disk/cache resolution.
        val bom = UUID.fromString("ae2de45c-d252-50b8-5c6e-19f39ce79317")
        val invisible = UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837")
        val realMatId = UUID.randomUUID()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val materialRequests = mutableListOf<UUID>()
        val meshRequests = mutableListOf<UUID>()
        val sculptRequests = mutableListOf<UUID>()
        val resolver = BuildStudioAsyncAssetResolver(
            projectBaseMaterialProvider = { id ->
                val _ = materialRequests.add(id)
                if (id == bom || id == invisible || id == AvatarTextureSlots.IMG_DEFAULT_AVATAR) {
                    GltfMaterial(metallicFactor = 0.9f)
                } else {
                    null
                }
            },
            projectMeshBytesProvider = { id ->
                val _ = meshRequests.add(id)
                byteArrayOf(1, 2, 3)
            },
            projectSculptBytesProvider = { id ->
                val _ = sculptRequests.add(id)
                byteArrayOf(4, 5, 6)
            },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
        )
        assertNull(resolver.peekBaseMaterial(bom))
        assertNull(resolver.peekBaseMaterial(invisible))
        assertNull(resolver.peekMesh(bom))
        assertNull(resolver.peekMesh(invisible))
        assertNull(resolver.peekSculpt(bom))
        assertNull(resolver.peekSculpt(invisible))
        assertNull(resolver.peekBaseMaterial(AvatarTextureSlots.IMG_DEFAULT_AVATAR))
        assertNull(resolver.peekMesh(AvatarTextureSlots.IMG_DEFAULT_AVATAR))
        assertNull(resolver.peekSculpt(AvatarTextureSlots.IMG_DEFAULT_AVATAR))
        val pending = resolver.collectPendingAssets(
            listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(bom, invisible, AvatarTextureSlots.IMG_DEFAULT_AVATAR, realMatId),
                    sculpt = SculptInfo(assetId = bom, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = invisible, type = 1),
                ),
            ),
        )
        assertEquals(listOf(realMatId), pending.materialIds)
        assertEquals(emptyList<UUID>(), pending.meshIds)
        assertEquals(emptyList<UUID>(), pending.sculptIds)
        assertEquals(listOf(realMatId), materialRequests)
        assertTrue(meshRequests.isEmpty())
        assertTrue(sculptRequests.isEmpty())
    }

    @Test
    fun asyncAssetResolverDefaultConstructorSucceedsOnJvmWithoutMainDispatcher() {
        val resolver = BuildStudioAsyncAssetResolver()
        val matId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()

        assertNull(resolver.peekBaseMaterial(matId))
        assertNull(resolver.peekMesh(meshId))
        assertNull(resolver.peekSculpt(sculptId))

        val pending = resolver.collectPendingAssets(
            listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(matId),
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = sculptId, type = 1),
                ),
            ),
        )
        assertEquals(listOf(matId), pending.materialIds)
        assertEquals(listOf(meshId), pending.meshIds)
        assertEquals(listOf(sculptId), pending.sculptIds)
    }

    @Test
    fun finishBuildStudioTextureLoadBatchFiltersStaleDecodedAndMissedIdsBeforeUploadOnConstrainedTier() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val queue = BuildStudioTextureLoadQueue()

        fun tex16(): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        // Start a batch with 16 old textures + 1 stale cache miss on DeviceTier.CONSTRAINED (16 slots).
        val staleIds = List(16) { UUID.randomUUID() }
        val staleMissId = UUID.randomUUID()
        val replacementIds = List(4) { UUID.randomUUID() }

        assertTrue(queue.enqueue(staleIds + staleMissId))
        val batch1 = queue.startNextBatch()!!
        val initialMaxSlots = controller.maxTextureCount(DeviceTier.CONSTRAINED)
        val initialMaxBytes = controller.maxDecodedBytes(DeviceTier.CONSTRAINED)
        assertEquals(16, initialMaxSlots)

        // While batch 1 is decoding, user replaces all 16 prim textures with 4 replacement textures.
        val activeRequiredColorSpaces = replacementIds.associateWith { setOf(TextureColorSpace.SRGB) }
        queue.pruneUnreferenced(activeRequiredColorSpaces.keys)
        assertTrue(queue.enqueue(replacementIds))

        val decodedStale = staleIds.associateWith { tex16() }
        var createCalls = 0
        val result1 = finishBuildStudioTextureLoadBatch(
            batch = batch1,
            decodedMap = decodedStale,
            missedIds = listOf(staleMissId),
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = initialMaxSlots,
            initialMaxBytes = initialMaxBytes,
            currentDeviceTier = DeviceTier.CONSTRAINED,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, format ->
            createCalls++
            "tex-${format.name}-$createCalls"
        }

        // Stale decoded textures must not be uploaded or consume CONSTRAINED slots, and stale miss must not be marked attempted.
        assertEquals(0, createCalls)
        assertEquals(0, result1.uploadedCount)
        assertEquals(16, result1.skippedStaleDecodedCount)
        assertTrue(result1.completedIds.isEmpty())
        assertEquals(0, controller.residentCount)
        assertEquals(16, controller.remainingTextureSlots(DeviceTier.CONSTRAINED))
        assertFalse(staleMissId in controller.attemptedTextureIds)
        assertFalse(staleMissId in queue.attemptedTextureIds)

        // Queued replacement textures remain pending and immediately trigger batch 2.
        assertTrue(result1.shouldLaunchNextBatch)
        assertEquals(replacementIds.toSet(), queue.pendingTextureIds)

        val batch2 = queue.startNextBatch()!!
        assertEquals(replacementIds, batch2.ids)
        val decodedReplacements = replacementIds.associateWith { tex16() }
        val result2 = finishBuildStudioTextureLoadBatch(
            batch = batch2,
            decodedMap = decodedReplacements,
            missedIds = emptyList(),
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = initialMaxSlots,
            initialMaxBytes = initialMaxBytes,
            currentDeviceTier = DeviceTier.CONSTRAINED,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, format ->
            createCalls++
            "tex-${format.name}-$createCalls"
        }

        assertEquals(4, result2.uploadedCount)
        assertEquals(4, controller.residentCount)
        assertFalse(result2.shouldLaunchNextBatch)
        for (id in replacementIds) {
            assertNotNull("Replacement texture $id must be uploaded", controller.colorTexture(id))
        }
    }

    @Test
    fun buildOfflineStudioPrimFacesBuildsMeshSculptFallbackAndStaticFlexibleRestPose() {
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val customMeshFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f, 0f, -0.5f,
                1f, 0f, -0.5f,
                0f, 0f, 0.5f,
            ),
            normals = floatArrayOf(
                0f, 1f, 0f,
                0f, 1f, 0f,
                0f, 1f, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val decodedMesh = LlMesh.Decoded(lod = "high_lod", faces = listOf(customMeshFace), hasSkin = false)
        val sculptImage = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { i -> ((i * 17) and 0xFF).toByte() },
        )

        val meshPrim = SimObject(
            localId = 10L,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        val meshFaces = buildOfflineStudioPrimFaces(
            obj = meshPrim,
            worldRot = Quat.IDENTITY,
            peekMesh = { id, _ -> if (id == meshId) decodedMesh else null },
        )
        assertEquals(1, meshFaces.size)
        assertEquals(3, meshFaces.single().vertexCount)

        // Missing mesh falls back to PrimVolume.build(obj.params).
        val fallbackMeshFaces = buildOfflineStudioPrimFaces(
            obj = meshPrim,
            worldRot = Quat.IDENTITY,
        )
        assertEquals(PrimVolume.build(meshPrim.params).faces.size, fallbackMeshFaces.size)

        // Sculpt prim builds via Sculpt.build when image is present.
        val sculptPrim = SimObject(
            localId = 11L,
            pcode = PCode.PRIM,
            sculpt = SculptInfo(assetId = sculptId, type = 1),
        )
        val sculptFaces = buildOfflineStudioPrimFaces(
            obj = sculptPrim,
            worldRot = Quat.IDENTITY,
            peekSculpt = { id -> if (id == sculptId) sculptImage else null },
        )
        assertEquals(1, sculptFaces.size)
        assertTrue(sculptFaces.single().vertexCount > 0)

        // Flexible prim applies static rest-pose deformation at timeSeconds = 0f.
        val flex = FlexibleParams(
            softness = 3,
            gravity = 4f,
            drag = 1f,
            wind = 0f,
            tension = 1f,
            force = Vec3(2f, 0f, 0f),
        )
        val flexPrim = SimObject(
            localId = 12L,
            pcode = PCode.PRIM,
            flexible = flex,
        )
        val rigidFaces = PrimVolume.build(flexPrim.params).faces
        val deformedFaces = buildOfflineStudioPrimFaces(
            obj = flexPrim,
            worldRot = Quat.IDENTITY,
        )
        assertEquals(rigidFaces.size, deformedFaces.size)
        val anyVertexMoved = rigidFaces.zip(deformedFaces).any { (rigid, deformed) ->
            rigid.positions.indices.any { idx -> abs(rigid.positions[idx] - deformed.positions[idx]) > 1e-4f }
        }
        assertTrue("Expected flexible prim rest-pose deformation at timeSeconds = 0f", anyVertexMoved)
    }

    @Test
    fun resolveOfflineStudioLightsBuildsCappedPointAndSpotSpecs() {
        val scene = SceneStore()
        val spotTex = UUID.randomUUID()
        for (i in 1..10) {
            val isSpot = i == 1
            scene.putObject(
                SimObject(
                    localId = i.toLong(),
                    pcode = PCode.PRIM,
                    position = Vec3(i.toFloat(), 0f, 1f),
                    rotation = Quat.IDENTITY,
                    light = LightParams(
                        colorR = 1f,
                        colorG = 0.9f,
                        colorB = 0.8f,
                        intensity = 1f,
                        radius = 8f,
                        falloff = 0.5f,
                        cutoff = 0f,
                    ),
                    lightImage = if (isSpot) {
                        LightImageParams(texture = spotTex, fov = 1.2f, focus = 0f, ambiance = 0f)
                    } else {
                        null
                    },
                ),
            )
        }

        val constrainedSpecs = resolveOfflineStudioLights(
            scene = scene,
            objects = scene.snapshot(),
            selectedLocalIds = emptySet(),
            cameraPos = Vec3.ZERO,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(DeviceTierDefaults.CONSTRAINED.maxFilamentLocalLights, constrainedSpecs.size)
        val spotSpec = constrainedSpecs.firstOrNull { it.localId == 1L }
        assertNotNull(spotSpec)
        assertTrue("Expected light with lightImage to resolve as SPOT", spotSpec!!.isSpot)
        assertNotNull(spotSpec.direction)
        assertTrue(spotSpec.spotOuter > 0f)

        val pointSpec = constrainedSpecs.firstOrNull { it.localId == 2L }
        assertNotNull(pointSpec)
        assertFalse("Expected light without lightImage to resolve as POINT", pointSpec!!.isSpot)
    }

    @Test
    fun offlineSessionPicksBundledMeshAndSculptPrims() {
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val boxMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )
        // Simple uniform cube-ish sculpt map spanning -0.5..0.5 in X/Y/Z.
        val w = 8
        val h = 8
        val data = ByteArray(w * h * 3)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val p = (y * w + x) * 3
                data[p] = ((x * 255) / (w - 1)).toByte()
                data[p + 1] = ((y * 255) / (h - 1)).toByte()
                data[p + 2] = 128.toByte()
            }
        }
        val sculptImage = J2kImage(width = w, height = h, components = 3, data = data)

        val session = OfflineBuildStudioSession(
            localMeshResolver = { id, _ -> if (id == meshId) boxMesh else null },
            localSculptResolver = { id -> if (id == sculptId) sculptImage else null },
        )
        session.scene.putObject(
            SimObject(
                localId = 501L,
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0.5f),
                scale = Vec3(1f, 1f, 1f),
                sculpt = SculptInfo(assetId = meshId, type = 5),
            ),
        )
        session.scene.putObject(
            SimObject(
                localId = 502L,
                pcode = PCode.PRIM,
                position = Vec3(4f, 0f, 0.5f),
                scale = Vec3(2f, 2f, 2f),
                sculpt = SculptInfo(assetId = sculptId, type = 3),
            ),
        )

        val meshCamera = BuildStudioCameraState(
            yawDeg = 0f,
            pitchDeg = 0f,
            distanceMeters = 4f,
            target = Vec3(0f, 0f, 0.5f),
        )
        val meshHit = session.pickAtPixels(400f, 300f, 800, 600, meshCamera)
        assertNotNull("Expected ray-pick hit on bundled MESH prim", meshHit)
        assertEquals(501L, meshHit!!.obj.localId)

        val sculptCamera = BuildStudioCameraState(
            yawDeg = 0f,
            pitchDeg = 80f,
            distanceMeters = 4f,
            target = Vec3(4f, 0f, 0.5f),
        )
        val sculptHit = session.pickAtPixels(400f, 300f, 800, 600, sculptCamera)
        assertNotNull("Expected ray-pick hit on bundled SCULPT prim", sculptHit)
        assertEquals(502L, sculptHit!!.obj.localId)
    }

    @Test
    fun finishBuildStudioTextureLoadBatchRequeuesSkippedIdsAfterMidBatchDeviceTierUpgrade() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val queue = BuildStudioTextureLoadQueue()

        fun tex16(): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        // 20 active textures queued under CONSTRAINED (16 slots): batch 1 decodes only the first 16.
        val allIds = List(20) { UUID.randomUUID() }
        val activeRequiredColorSpaces = allIds.associateWith { setOf(TextureColorSpace.SRGB) }
        assertTrue(queue.enqueue(allIds))
        val batch1 = queue.startNextBatch()!!
        val initialMaxSlots = controller.maxTextureCount(DeviceTier.CONSTRAINED)
        val initialMaxBytes = controller.maxDecodedBytes(DeviceTier.CONSTRAINED)
        assertEquals(16, initialMaxSlots)

        // Mid-batch tier upgrade CONSTRAINED -> STANDARD (32 slots): enqueue skips all 20 in-flight IDs.
        assertFalse(queue.enqueue(allIds))
        assertTrue(queue.pendingTextureIds.isEmpty())

        val decodedFirst16 = allIds.take(16).associateWith { tex16() }
        var createCalls = 0
        val result1 = finishBuildStudioTextureLoadBatch(
            batch = batch1,
            decodedMap = decodedFirst16,
            missedIds = emptyList(),
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = initialMaxSlots,
            initialMaxBytes = initialMaxBytes,
            currentDeviceTier = DeviceTier.STANDARD,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, format ->
            createCalls++
            "tex-${format.name}-$createCalls"
        }

        // First 16 uploaded; remaining 4 active IDs must be re-queued automatically for batch 2.
        assertEquals(16, result1.uploadedCount)
        assertEquals(16, controller.residentCount)
        assertTrue(result1.shouldLaunchNextBatch)
        assertEquals(allIds.drop(16).toSet(), queue.pendingTextureIds)

        val batch2 = queue.startNextBatch()!!
        assertEquals(allIds.drop(16), batch2.ids)
        val decodedRemaining4 = allIds.drop(16).associateWith { tex16() }
        val result2 = finishBuildStudioTextureLoadBatch(
            batch = batch2,
            decodedMap = decodedRemaining4,
            missedIds = emptyList(),
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = controller.maxTextureCount(DeviceTier.STANDARD),
            initialMaxBytes = controller.maxDecodedBytes(DeviceTier.STANDARD),
            currentDeviceTier = DeviceTier.STANDARD,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, format ->
            createCalls++
            "tex-${format.name}-$createCalls"
        }

        assertEquals(4, result2.uploadedCount)
        assertEquals(20, controller.residentCount)
        assertFalse(result2.shouldLaunchNextBatch)
        assertFalse(queue.hasPending)
        for (id in allIds) {
            assertNotNull("Texture $id must be uploaded after tier upgrade", controller.colorTexture(id))
        }
    }

    @Test
    fun finishBuildStudioTextureLoadBatchDoesNotLoopOnOversizedTextureWithoutProgressOrBudgetExpansion() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val queue = BuildStudioTextureLoadQueue()
        val oversizedId = UUID.randomUUID()
        val activeRequiredColorSpaces = mapOf(oversizedId to setOf(TextureColorSpace.SRGB))

        assertTrue(queue.enqueue(listOf(oversizedId)))
        val batch = queue.startNextBatch()!!
        val initialMaxSlots = controller.maxTextureCount(DeviceTier.CONSTRAINED)
        val initialMaxBytes = controller.maxDecodedBytes(DeviceTier.CONSTRAINED)

        // Simulate decode loop skipping oversizedId due to byte cap (empty decodedMap, no misses, no tier upgrade).
        val result = finishBuildStudioTextureLoadBatch(
            batch = batch,
            decodedMap = emptyMap(),
            missedIds = emptyList(),
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = initialMaxSlots,
            initialMaxBytes = initialMaxBytes,
            currentDeviceTier = DeviceTier.CONSTRAINED,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, _ -> "unused" }

        assertEquals(0, result.uploadedCount)
        assertFalse(result.shouldLaunchNextBatch)
        assertFalse(queue.hasPending)
        assertFalse(oversizedId in queue.attemptedTextureIds)
    }

    @Test
    fun decodeBuildStudioTextureLoadBatchEnforcesDualColorSpaceBytesAndSkipsOversizedEntry() {
        fun texOfBytes(byteCount: Int): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(byteCount)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val dualOversizedId = UUID.randomUUID()
        val smallFittingId = UUID.randomUUID()
        val requiredColorSpaces = mapOf(
            dualOversizedId to setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR),
            smallFittingId to setOf(TextureColorSpace.SRGB),
        )
        val textures = mapOf(
            // Single copy (600 B) fits in 1000 B, but dual-colorspace copies (1200 B) exceed budget.
            dualOversizedId to texOfBytes(600),
            smallFittingId to texOfBytes(400),
        )

        val decoded = decodeBuildStudioTextureLoadBatch(
            batchIds = listOf(dualOversizedId, smallFittingId),
            batchRequiredColorSpaces = requiredColorSpaces,
            remainingSlots = 4,
            remainingBytes = 1000L,
            decodeTexture = textures::get,
        )

        assertEquals(setOf(smallFittingId), decoded.decodedMap.keys)
        assertTrue(decoded.missedIds.isEmpty())
    }

    @Test
    fun decodeBuildStudioTextureLoadBatchEnforcesDualColorSpaceSlotsAndSkipsToSingleCopyEntry() {
        fun texOfBytes(byteCount: Int): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(byteCount)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val dualNeedsTwoSlotsId = UUID.randomUUID()
        val singleSlotId = UUID.randomUUID()
        val requiredColorSpaces = mapOf(
            dualNeedsTwoSlotsId to setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR),
            singleSlotId to setOf(TextureColorSpace.SRGB),
        )
        val decodeCalls = ArrayList<UUID>()

        val decoded = decodeBuildStudioTextureLoadBatch(
            batchIds = listOf(dualNeedsTwoSlotsId, singleSlotId),
            batchRequiredColorSpaces = requiredColorSpaces,
            remainingSlots = 1,
            remainingBytes = 4096L,
        ) { id ->
            val _ = decodeCalls.add(id)
            texOfBytes(256)
        }

        assertEquals(setOf(singleSlotId), decoded.decodedMap.keys)
        assertEquals(listOf(singleSlotId), decodeCalls)
        assertTrue(decoded.missedIds.isEmpty())
    }

    @Test
    fun decodeBuildStudioTextureLoadBatchSkipsLeadingOversizedTextureAndUploadsSmallerQueuedTextures() {
        fun texOfBytes(byteCount: Int): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(byteCount)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val queue = BuildStudioTextureLoadQueue()
        val maxBytes = controller.maxDecodedBytes(DeviceTier.CONSTRAINED)

        val oversizedId = UUID.randomUUID()
        val smallId1 = UUID.randomUUID()
        val smallId2 = UUID.randomUUID()
        val activeRequiredColorSpaces = mapOf(
            oversizedId to setOf(TextureColorSpace.SRGB),
            smallId1 to setOf(TextureColorSpace.SRGB),
            smallId2 to setOf(TextureColorSpace.SRGB),
        )
        val textures = mapOf(
            oversizedId to texOfBytes((maxBytes + 1024L).toInt()),
            smallId1 to texOfBytes(1024),
            smallId2 to texOfBytes(1024),
        )

        assertTrue(queue.enqueue(listOf(oversizedId, smallId1, smallId2)))
        val batch1 = queue.startNextBatch()!!
        val decoded1 = decodeBuildStudioTextureLoadBatch(
            batchIds = batch1.ids,
            batchRequiredColorSpaces = activeRequiredColorSpaces,
            remainingSlots = controller.remainingTextureSlots(DeviceTier.CONSTRAINED),
            remainingBytes = controller.remainingDecodedBytes(DeviceTier.CONSTRAINED),
            decodeTexture = textures::get,
        )
        assertEquals(setOf(smallId1, smallId2), decoded1.decodedMap.keys)
        assertTrue(decoded1.missedIds.isEmpty())

        var createCalls = 0
        val commit1 = finishBuildStudioTextureLoadBatch(
            batch = batch1,
            decodedMap = decoded1.decodedMap,
            missedIds = decoded1.missedIds,
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = controller.maxTextureCount(DeviceTier.CONSTRAINED),
            initialMaxBytes = maxBytes,
            currentDeviceTier = DeviceTier.CONSTRAINED,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, format ->
            createCalls++
            "tex-${format.name}-$createCalls"
        }

        assertEquals(2, commit1.uploadedCount)
        assertNotNull(controller.colorTexture(smallId1))
        assertNotNull(controller.colorTexture(smallId2))
        assertFalse(oversizedId in queue.attemptedTextureIds)
        assertTrue(commit1.shouldLaunchNextBatch)
        assertEquals(setOf(oversizedId), queue.pendingTextureIds)

        // Follow-up batch with only the oversized entry makes zero progress and stops cleanly.
        val batch2 = queue.startNextBatch()!!
        val decoded2 = decodeBuildStudioTextureLoadBatch(
            batchIds = batch2.ids,
            batchRequiredColorSpaces = activeRequiredColorSpaces,
            remainingSlots = controller.remainingTextureSlots(DeviceTier.CONSTRAINED),
            remainingBytes = controller.remainingDecodedBytes(DeviceTier.CONSTRAINED),
            decodeTexture = textures::get,
        )
        assertTrue(decoded2.decodedMap.isEmpty())
        assertTrue(decoded2.missedIds.isEmpty())

        val commit2 = finishBuildStudioTextureLoadBatch(
            batch = batch2,
            decodedMap = decoded2.decodedMap,
            missedIds = decoded2.missedIds,
            activeRequiredColorSpaces = activeRequiredColorSpaces,
            initialMaxSlots = controller.maxTextureCount(DeviceTier.CONSTRAINED),
            initialMaxBytes = maxBytes,
            currentDeviceTier = DeviceTier.CONSTRAINED,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { _, _ -> "unused" }

        assertEquals(0, commit2.uploadedCount)
        assertFalse(commit2.shouldLaunchNextBatch)
        assertFalse(queue.hasPending)
        assertFalse(oversizedId in queue.attemptedTextureIds)
    }

    @Test
    fun decodeBuildStudioTextureLoadBatchStopsCleanlyWhenNoQueuedTextureFitsBudget() {
        fun texOfBytes(byteCount: Int): TextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(byteCount)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        val oversized1 = UUID.randomUUID()
        val oversized2 = UUID.randomUUID()
        val requiredColorSpaces = mapOf(
            oversized1 to setOf(TextureColorSpace.SRGB),
            oversized2 to setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR),
        )
        val textures = mapOf(
            oversized1 to texOfBytes(2048),
            oversized2 to texOfBytes(600),
        )

        val decoded = decodeBuildStudioTextureLoadBatch(
            batchIds = listOf(oversized1, oversized2),
            batchRequiredColorSpaces = requiredColorSpaces,
            remainingSlots = 4,
            remainingBytes = 1000L,
            decodeTexture = textures::get,
        )

        assertTrue(decoded.decodedMap.isEmpty())
        assertTrue(decoded.missedIds.isEmpty())
    }

    @Test
    fun resolveBuildStudioStageAnchorHandlesEmptyDefaultLinksetHighAltitudeAndNonFiniteScenes() {
        // 1. Empty scene falls back to camera target with snapped floor XY.
        val emptyScene = SceneStore()
        val emptyAnchor = resolveBuildStudioStageAnchor(
            scene = emptyScene,
            cameraTarget = Vec3(128f, 128f, 25f),
        )
        assertFalse(emptyAnchor.hasActivePrims)
        assertEquals(Vec3(130f, 130f, 25f), emptyAnchor.floorOrigin)
        assertEquals(Vec3(128f, 128f, 25f), emptyAnchor.lightCenter)
        assertEquals(25f + BUILD_STUDIO_SHADOW_FLOOR_Z, emptyAnchor.shadowFloorZ, 1e-5f)

        // 2. Default prim at (128, 128, 25) anchors floor beneath prim bottom and lights at center.
        val defaultScene = SceneStore()
        defaultScene.putObject(
            SimObject(
                localId = 1001L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )
        val defaultAnchor = resolveBuildStudioStageAnchor(
            scene = defaultScene,
            cameraTarget = Vec3.ZERO,
        )
        assertTrue(defaultAnchor.hasActivePrims)
        assertEquals(Vec3(130f, 130f, 24.75f), defaultAnchor.floorOrigin)
        assertEquals(Vec3(128f, 128f, 25f), defaultAnchor.lightCenter)
        assertEquals(24.75f + BUILD_STUDIO_SHADOW_FLOOR_Z, defaultAnchor.shadowFloorZ, 1e-5f)

        // Small prim drag keeps snapped floor XY stationary so grid lines do not slide.
        defaultScene.putObject(
            SimObject(
                localId = 1001L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128.6f, 128.4f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )
        val draggedAnchor = resolveBuildStudioStageAnchor(
            scene = defaultScene,
            cameraTarget = Vec3(128.6f, 128.4f, 25f),
        )
        assertEquals(130f, draggedAnchor.floorOrigin.x, 1e-5f)
        assertEquals(130f, draggedAnchor.floorOrigin.y, 1e-5f)
        assertEquals(24.75f, draggedAnchor.floorOrigin.z, 1e-5f)
        assertEquals(128.6f, draggedAnchor.lightCenter.x, 1e-4f)
        assertEquals(128.4f, draggedAnchor.lightCenter.y, 1e-4f)

        // 3. Multi-prim linkset resolves child world transforms and lowest bottom elevation.
        val linksetScene = SceneStore()
        linksetScene.putObject(
            SimObject(
                localId = 2001L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(100f, 150f, 30f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(),
            ),
        )
        linksetScene.putObject(
            SimObject(
                localId = 2002L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                parentId = 2001L,
                position = Vec3(4f, 0f, -2f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 4f),
                params = PrimParams(),
            ),
        )
        val linksetAnchor = resolveBuildStudioStageAnchor(
            scene = linksetScene,
            cameraTarget = Vec3.ZERO,
        )
        assertTrue(linksetAnchor.hasActivePrims)
        // Root X:[99, 101], Y:[149, 151], Z:[29, 31]; Child world (104, 150, 28) -> X:[103, 105], Y:[149, 151], Z:[26, 30].
        // Combined bounds: X:[99, 105] center 102, Y:[149, 151] center 150, Z:[26, 31] center 28.5, minZ = 26.
        assertEquals(Vec3(100f, 150f, 26f), linksetAnchor.floorOrigin)
        assertEquals(Vec3(102f, 150f, 28.5f), linksetAnchor.lightCenter)
        assertEquals(26f + BUILD_STUDIO_SHADOW_FLOOR_Z, linksetAnchor.shadowFloorZ, 1e-5f)

        // 4. High-altitude skybox build at (40, 210, 2500).
        val skyboxScene = SceneStore()
        skyboxScene.putObject(
            SimObject(
                localId = 3001L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(40f, 210f, 2500f),
                rotation = Quat.IDENTITY,
                scale = Vec3(4f, 4f, 2f),
                params = PrimParams(),
            ),
        )
        val skyboxAnchor = resolveBuildStudioStageAnchor(
            scene = skyboxScene,
            cameraTarget = Vec3(40f, 210f, 2500f),
        )
        assertTrue(skyboxAnchor.hasActivePrims)
        assertEquals(Vec3(40f, 210f, 2499f), skyboxAnchor.floorOrigin)
        assertEquals(Vec3(40f, 210f, 2500f), skyboxAnchor.lightCenter)
        assertEquals(2499f + BUILD_STUDIO_SHADOW_FLOOR_Z, skyboxAnchor.shadowFloorZ, 1e-4f)

        // 5. Non-finite inputs are skipped / sanitized to finite coordinates.
        val badScene = SceneStore()
        badScene.putObject(
            SimObject(
                localId = 4001L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(Float.NaN, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(),
            ),
        )
        val badAnchor = resolveBuildStudioStageAnchor(
            scene = badScene,
            cameraTarget = Vec3(Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY),
        )
        assertFalse(badAnchor.hasActivePrims)
        assertEquals(Vec3(0f, 0f, 0f), badAnchor.floorOrigin)
        assertEquals(Vec3(0f, 0f, 0f), badAnchor.lightCenter)
    }

    @Test
    fun buildStudioStageAnchorCameraGatingAndInPlaceUpdateDispatch() {
        val emptyAnchor = BuildStudioStageAnchor(
            floorOrigin = Vec3(0f, 0f, 0.5f),
            lightCenter = Vec3(0f, 0f, 0.5f),
            hasActivePrims = false,
        )
        assertTrue(shouldMarkBuildStudioStageAnchorDirtyForCamera(emptyAnchor, Vec3(1f, 0f, 0.5f)))
        assertFalse(shouldMarkBuildStudioStageAnchorDirtyForCamera(emptyAnchor, Vec3(Float.NaN, 0f, 0f)))

        val populatedAnchor = BuildStudioStageAnchor(
            floorOrigin = Vec3(130f, 130f, 24.75f),
            lightCenter = Vec3(128f, 128f, 25f),
            hasActivePrims = true,
        )
        assertFalse(shouldMarkBuildStudioStageAnchorDirtyForCamera(populatedAnchor, Vec3(131f, 131f, 25f)))
        assertTrue(shouldMarkBuildStudioStageAnchorDirtyForCamera(populatedAnchor, Vec3(140f, 130f, 25f)))

        var gridUpdates = 0
        var shadowUpdates = 0
        var lightUpdates = 0
        var lastGridMatrix: FloatArray? = null
        var lastShadowCenter: Triple<Float, Float, Float>? = null
        var lastLightCenter: Vec3? = null

        // Unchanged anchor is a no-op.
        val unchanged = applyBuildStudioStageAnchorUpdate(
            currentAnchor = populatedAnchor,
            nextAnchor = populatedAnchor,
            updateGridTransform = { gridUpdates++ },
            updateShadowFloor = { _, _, _ -> shadowUpdates++ },
            updatePointLightCenter = { lightUpdates++ },
        )
        assertFalse(unchanged)
        assertEquals(0, gridUpdates)
        assertEquals(0, shadowUpdates)
        assertEquals(0, lightUpdates)

        // Changed anchor dispatches in-place updates for grid, shadow floor, and point lights.
        val updated = applyBuildStudioStageAnchorUpdate(
            currentAnchor = emptyAnchor,
            nextAnchor = populatedAnchor,
            updateGridTransform = { matrix ->
                gridUpdates++
                lastGridMatrix = matrix
            },
            updateShadowFloor = { cx, cy, fz ->
                shadowUpdates++
                lastShadowCenter = Triple(cx, cy, fz)
            },
            updatePointLightCenter = { center ->
                lightUpdates++
                lastLightCenter = center
            },
        )
        assertTrue(updated)
        assertEquals(1, gridUpdates)
        assertEquals(1, shadowUpdates)
        assertEquals(1, lightUpdates)
        val matrix = lastGridMatrix!!
        assertEquals(130f, matrix[12], 1e-5f)
        assertEquals(130f, matrix[13], 1e-5f)
        assertEquals(24.75f, matrix[14], 1e-5f)
        assertEquals(Triple(130f, 130f, 24.75f + BUILD_STUDIO_SHADOW_FLOOR_Z), lastShadowCenter)
        assertEquals(Vec3(128f, 128f, 25f), lastLightCenter)
    }

    @Test
    fun resolveStudioPointLightRigCentersFillAndRimAroundArbitraryBuildOrigin() {
        val center = Vec3(128f, 128f, 25f)
        for (preset in DressingRoomLightingPreset.entries) {
            val rig = resolveStudioPointLightRig(
                preset = preset,
                centerZ = center.z,
                centerX = center.x,
                centerY = center.y,
            )

            fun assertCenteredAtRadius(label: String, spec: StudioPointLightSpec) {
                val dx = spec.position.x - center.x
                val dy = spec.position.y - center.y
                val dz = spec.position.z - center.z
                val dist = sqrt(dx * dx + dy * dy + dz * dz)
                assertEquals("$label distance from stage center", STUDIO_POINT_LIGHT_RADIUS_METERS, dist, 1e-3f)
                assertTrue(
                    "$label distance ($dist) must be well inside falloff (${spec.falloffMeters})",
                    dist < spec.falloffMeters,
                )
            }

            assertCenteredAtRadius("${preset.name}.fill", rig.fillLight)
            assertCenteredAtRadius("${preset.name}.rim", rig.rimLight)
        }

        // Non-finite center coordinates fall back safely to origin/default Z.
        val sanitizedRig = resolveStudioPointLightRig(
            preset = DressingRoomLightingPreset.SOFT_STUDIO,
            centerZ = Float.NaN,
            centerX = Float.POSITIVE_INFINITY,
            centerY = Float.NEGATIVE_INFINITY,
        )
        val defaultRig = resolveStudioPointLightRig(DressingRoomLightingPreset.SOFT_STUDIO)
        assertEquals(defaultRig.fillLight.position, sanitizedRig.fillLight.position)
        assertEquals(defaultRig.rimLight.position, sanitizedRig.rimLight.position)
    }

    @Test
    fun buildStudioTrimCoordinatorExecuteGpuCacheFlushDrainsSignalEvictsTexturesAndClearsResolverAndSession() {
        val signal = PendingGpuCacheFlushSignal()
        signal.request(flushTextures = true, flushGeometry = false)
        signal.request(flushTextures = false, flushGeometry = true)
        val request = signal.consume()
        assertNotNull(request)
        assertTrue(request!!.flushTextures)
        assertTrue(request.flushGeometry)
        assertFalse(signal.isPending)

        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)
        val texId = UUID.randomUUID()
        val texData = TextureData(
            width = 8,
            height = 8,
            hasAlpha = false,
            levels = listOf(ByteArray(8 * 8 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        assertEquals(
            1,
            controller.commitDecodedTextures(
                decoded = mapOf(texId to texData),
                deviceTier = DeviceTier.STANDARD,
            ) { _, _ -> "studio-$texId" },
        )
        assertEquals(1, controller.residentCount)

        var clearSessionCalls = 0
        var clearResolverCalls = 0
        var dirtyCalls = 0
        var frameRequestCalls = 0
        val events = ArrayList<String>()

        var flushSucceeds = false
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit

            override fun clearSceneGeometry() {
                val _ = events.add("clearScene")
            }

            override fun flushAndWait(reason: String): Boolean = flushSucceeds

            override fun onBeforeDestroyTexture(texture: String) {
                val _ = events.add("unbind:$texture")
            }

            override fun destroyTexture(texture: String) {
                val _ = events.add("destroy:$texture")
            }

            override fun trimMaterials(aggressive: Boolean) {
                val _ = events.add("trimMaterials")
            }

            override fun reclaimRetiredMaterials() {
                val _ = events.add("reclaim")
            }

            override fun clearStagingPool() = Unit

            override fun clearSessionCaches() {
                clearSessionCalls++
                clearResolverCalls++
            }

            override fun markSceneGeometryDirty() {
                dirtyCalls++
            }

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                frameRequestCalls++
            }
        }

        // Timeout preserves GPU textures while clearing CPU session/resolver caches and returning completed = false.
        val timedOut = coordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            host = host,
        )
        assertFalse(timedOut.completed)
        assertEquals(0, timedOut.evictedTextures)
        assertEquals(1, controller.residentCount)
        assertEquals(1, clearSessionCalls)
        assertEquals(1, clearResolverCalls)
        assertTrue(events.isEmpty())

        // Retry with successful flushAndWait destroys GPU textures in unbind-before-destroy order and flags reload.
        flushSucceeds = true
        val completed = coordinator.executeGpuCacheFlush(
            flushTextures = request.flushTextures,
            flushGeometry = request.flushGeometry,
            host = host,
        )
        assertTrue(completed.completed)
        assertEquals(1, completed.evictedTextures)
        assertEquals(0, controller.residentCount)
        assertEquals(
            listOf("clearScene", "unbind:studio-$texId", "destroy:studio-$texId", "trimMaterials", "reclaim"),
            events,
        )
        assertEquals(2, clearSessionCalls)
        assertEquals(2, clearResolverCalls)
        assertEquals(1, dirtyCalls)
        assertEquals(1, frameRequestCalls)
        assertTrue(coordinator.texturesEvictedByTrim)
    }

    @Test
    fun drainGpuCacheFlushRequeuesOnTimeoutAndPropagatesStoppedHandlerAndFlushResult() {
        val signal = PendingGpuCacheFlushSignal()
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)
        val loadQueue = BuildStudioTextureLoadQueue()

        var flushSucceeds = false
        val postDrainStoppedFlags = ArrayList<Boolean>()
        val flushResults = ArrayList<Boolean>()
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit
            override fun clearSceneGeometry() = Unit
            override fun flushAndWait(reason: String): Boolean = flushSucceeds
            override fun onBeforeDestroyTexture(texture: String) = Unit
            override fun destroyTexture(texture: String) = Unit
            override fun trimMaterials(aggressive: Boolean) = Unit
            override fun reclaimRetiredMaterials() = Unit
            override fun clearStagingPool() = Unit
            override fun markSceneGeometryDirty() = Unit
            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                val _ = postDrainStoppedFlags.add(fromStoppedHandler)
            }
        }

        // No pending signal -> returns null without invoking callbacks.
        assertNull(
            coordinator.drainGpuCacheFlush(
                pendingSignal = signal,
                host = host,
                textureLoadQueue = loadQueue,
                fromStoppedHandler = true,
                onFlushResult = { completed -> val _ = flushResults.add(completed) },
            ),
        )
        assertTrue(flushResults.isEmpty())

        // Timeout re-queues the coalesced signal and notifies onFlushResult(false).
        signal.request(flushTextures = true, flushGeometry = true, flushMedia = false)
        val timedOut = coordinator.drainGpuCacheFlush(
            pendingSignal = signal,
            host = host,
            textureLoadQueue = loadQueue,
            fromStoppedHandler = true,
            onFlushResult = { completed -> val _ = flushResults.add(completed) },
        )
        assertNotNull(timedOut)
        assertFalse(timedOut!!.completed)
        assertTrue(signal.isPending)
        assertEquals(listOf(false), flushResults)
        assertTrue(postDrainStoppedFlags.isEmpty())

        // Successful retry consumes signal, forwards fromStoppedHandler, and notifies onFlushResult(true).
        flushSucceeds = true
        val completed = coordinator.drainGpuCacheFlush(
            pendingSignal = signal,
            host = host,
            textureLoadQueue = loadQueue,
            fromStoppedHandler = true,
            onFlushResult = { result -> val _ = flushResults.add(result) },
        )
        assertNotNull(completed)
        assertTrue(completed!!.completed)
        assertFalse(signal.isPending)
        assertEquals(listOf(false, true), flushResults)
        assertEquals(listOf(true), postDrainStoppedFlags)
    }

    @Test
    fun buildStudioAdpfAndVrrHintsTrackTierPowerThermalWorkAndTeardown() {
        val vsyncController = AdaptiveVSyncController()
        val applier = SharedSurfaceFrameRateApplier()
        val appliedRates = mutableListOf<Float>()
        val targetDurations = mutableListOf<Long>()
        val powerEfficiencyStates = mutableListOf<Boolean>()
        val reportedWorkDurations = mutableListOf<Long>()
        var sessionClosed = false

        val fakeSession = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) {
                val _ = reportedWorkDurations.add(actualDurationNanos)
            }

            override fun reportActualWorkDuration(
                totalDurationNanos: Long,
                cpuDurationNanos: Long,
                gpuDurationNanos: Long,
                workPeriodStartTimestampNanos: Long,
            ) {
                val _ = reportedWorkDurations.add(totalDurationNanos)
            }

            override fun updateTargetWorkDuration(targetDurationNanos: Long) {
                val _ = targetDurations.add(targetDurationNanos)
            }

            override fun setPreferPowerEfficiency(enabled: Boolean) {
                val _ = powerEfficiencyStates.add(enabled)
            }

            override fun close() {
                sessionClosed = true
            }
        }
        val hintController = RenderPerformanceHintController(
            sdkInt = 35,
            sessionFactory = { _, initialTarget ->
                val _ = targetDurations.add(initialTarget)
                fakeSession
            },
            tidProvider = { 42 },
        )

        var currentDecision = vsyncController.resolve(
            mode = VSyncMode.ADAPTIVE,
            displayRefreshHz = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
            power = DevicePowerState(),
            deviceTier = DeviceTier.STANDARD,
        )

        fun sync(
            telemetry: DisplayPowerTelemetry,
            deviceTier: DeviceTier,
            forceSync: Boolean = false,
        ): Pair<BuildStudioRenderProfile, VSyncDecision> {
            val powerState = telemetry.powerState
            val profile = resolveBuildStudioRenderProfile(
                deviceTier = deviceTier,
                postProcessingSupported = true,
                batterySaverEnabled = powerState.effectiveBatterySaver,
                thermalTier = powerState.thermalTier,
                gameMode = powerState.gameMode,
            )
            val effectiveCap = PlanetRendererConfig.resolveEffectiveFrameRateCap(
                userFrameRateCap = FrameRateCap.AUTO,
                capTo30Fps = profile.capTo30Fps,
            )
            val decision = vsyncController.resolve(
                mode = VSyncMode.ADAPTIVE,
                displayRefreshHz = telemetry.refreshRateHz,
                power = powerState,
                userFrameRateCap = effectiveCap,
                deviceTier = deviceTier,
            )
            if (decision != currentDecision || forceSync) {
                currentDecision = decision
                applier.applyInternal(
                    surfaceValid = true,
                    sdkInt = 35,
                    decision = decision,
                    onApi30 = { rate, _ -> val _ = appliedRates.add(rate) },
                    onApi31 = { rate, _ -> val _ = appliedRates.add(rate) },
                )
                hintController.updateTargetFps(decision.targetFps)
            }
            val preferPowerEfficiency = SharedFramePacingCoordinator.resolvePreferPowerEfficiency(
                effectiveBatterySaver = powerState.effectiveBatterySaver,
                powerState = powerState,
            )
            hintController.setPreferPowerEfficiency(preferPowerEfficiency)
            return profile to decision
        }

        val nominal120 = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(isCharging = true, batteryPercent = 90),
        )
        val (initialProfile, initialDecision) = sync(nominal120, DeviceTier.STANDARD, forceSync = true)
        assertFalse(initialProfile.capTo30Fps)
        assertTrue(initialDecision.targetFps > 30f)
        assertEquals(initialDecision.surfaceFrameRateHint, appliedRates.last(), 0.01f)
        assertTrue(powerEfficiencyStates.none { it })
        assertTrue(targetDurations.isNotEmpty())

        // 1. CONSTRAINED device tier enforces 30 FPS cap through BuildStudioRenderProfile -> VRR & ADPF target update.
        val (constrainedProfile, constrainedDecision) = sync(nominal120, DeviceTier.CONSTRAINED, forceSync = true)
        assertTrue(constrainedProfile.capTo30Fps)
        assertEquals(30f, constrainedDecision.targetFps, 0.01f)
        assertEquals(30f, appliedRates.last(), 0.01f)
        assertEquals(
            RenderPerformanceHintController.targetWorkDurationNanosForFps(30f),
            targetDurations.last(),
        )

        // 2. OS Power Save Mode + thermal throttling activates ADPF preferPowerEfficiency and keeps 30 FPS cap.
        val ecoTelemetry = DisplayPowerTelemetry(
            refreshRateHz = 120f,
            powerState = DevicePowerState(
                osPowerSaveMode = true,
                thermalHeadroom = 0.95f,
                thermalThrottling = true,
            ),
        )
        val (ecoProfile, ecoDecision) = sync(ecoTelemetry, DeviceTier.STANDARD, forceSync = true)
        assertTrue(ecoProfile.capTo30Fps)
        assertEquals(30f, ecoDecision.targetFps, 0.01f)
        assertTrue(powerEfficiencyStates.last())

        // 3. Per-frame work duration reporting forwards measured workNanos to ADPF.
        hintController.reportActualWorkDuration(
            totalDurationNanos = 6_500_000L,
            cpuDurationNanos = 6_500_000L,
            gpuDurationNanos = 0L,
            workPeriodStartTimestampNanos = 123_456_789L,
            targetFps = currentDecision.targetFps,
        )
        assertEquals(listOf(6_500_000L), reportedWorkDurations)

        // 4. Resetting surface applier allows re-applying hint after surface recreation, and close() tears down ADPF.
        val countBeforeReset = appliedRates.size
        applier.reset()
        applier.applyInternal(
            surfaceValid = true,
            sdkInt = 35,
            decision = ecoDecision,
            onApi30 = { rate, _ -> val _ = appliedRates.add(rate) },
            onApi31 = { rate, _ -> val _ = appliedRates.add(rate) },
        )
        assertEquals(countBeforeReset + 1, appliedRates.size)

        hintController.close()
        assertTrue(sessionClosed)
    }

    @Test
    fun collectActiveBuildStudioTextureColorSpacesCollectsLinearLegacyMapsAndEnforcesGltfPbrPrecedence() {
        val diffuseTex = UUID.randomUUID()
        val activeNormTex = UUID.randomUUID()
        val activeSpecTex = UUID.randomUUID()
        val shadowedByBaseNormTex = UUID.randomUUID()
        val shadowedByBaseSpecTex = UUID.randomUUID()
        val shadowedByOverrideNormTex = UUID.randomUUID()
        val shadowedByOverrideSpecTex = UUID.randomUUID()
        val pbrBaseMatId = UUID.randomUUID()
        val pbrBaseNormalTex = UUID.randomUUID()
        val pbrOverrideMrTex = UUID.randomUUID()

        val scene = SceneStore()
        val prim = SimObject(
            localId = 77L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = diffuseTex,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
            // Face 0: no PBR, Face 1: glTF PBR base material, Face 2: no base material (override below)
            materialIds = listOf(FaceAppearance.NULL_ID, pbrBaseMatId, FaceAppearance.NULL_ID),
        )
        scene.putObject(prim)
        scene.setLocalFaceOverride(
            localId = 77L,
            faceIndex = 2,
            override = MaterialOverride(
                textures = listOf(null, null, pbrOverrideMrTex),
            ),
        )
        // Face 0: active legacy material (shares diffuseTex as specMap? Use distinct + also test dual use on face 3)
        scene.setLocalLegacyMaterial(
            localId = 77L,
            faceIndex = 0,
            material = LegacyMaterial(
                normMap = activeNormTex,
                specMap = activeSpecTex,
                specExp = 128,
            ),
        )
        // Face 1: shadowed by glTF PBR base material
        scene.setLocalLegacyMaterial(
            localId = 77L,
            faceIndex = 1,
            material = LegacyMaterial(
                normMap = shadowedByBaseNormTex,
                specMap = shadowedByBaseSpecTex,
            ),
        )
        // Face 2: shadowed by glTF PBR override
        scene.setLocalLegacyMaterial(
            localId = 77L,
            faceIndex = 2,
            material = LegacyMaterial(
                normMap = shadowedByOverrideNormTex,
                specMap = shadowedByOverrideSpecTex,
            ),
        )
        // Face 3: legacy normMap reuses diffuseTex UUID -> must request both SRGB and LINEAR
        scene.setLocalLegacyMaterial(
            localId = 77L,
            faceIndex = 3,
            material = LegacyMaterial(
                normMap = diffuseTex,
                specMap = null,
            ),
        )

        val baseMaterials = mapOf(
            pbrBaseMatId to GltfMaterial(
                textures = mapOf(TextureSlot.NORMAL to pbrBaseNormalTex),
            ),
        )

        val colorSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = scene.snapshot(),
            overridesForObject = scene::overridesFor,
            baseMaterialLookup = baseMaterials::get,
            legacyMaterialsForObject = scene::localLegacyMaterialsFor,
        )

        assertEquals(setOf(TextureColorSpace.SRGB, TextureColorSpace.LINEAR), colorSpaces[diffuseTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[activeNormTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[activeSpecTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[pbrBaseNormalTex])
        assertEquals(setOf(TextureColorSpace.LINEAR), colorSpaces[pbrOverrideMrTex])
        assertNull(colorSpaces[shadowedByBaseNormTex])
        assertNull(colorSpaces[shadowedByBaseSpecTex])
        assertNull(colorSpaces[shadowedByOverrideNormTex])
        assertNull(colorSpaces[shadowedByOverrideSpecTex])

        val activeIds = collectActiveBuildStudioTextureIds(
            objects = scene.snapshot(),
            overridesForObject = scene::overridesFor,
            baseMaterialLookup = baseMaterials::get,
            legacyMaterialsForObject = scene::localLegacyMaterialsFor,
        )
        assertEquals(
            setOf(diffuseTex, pbrBaseNormalTex, pbrOverrideMrTex, activeNormTex, activeSpecTex),
            activeIds,
        )
    }

    @Test
    fun resolveBuildStudioFaceDecisionRoutesLegacyAlphaModesAndPreservesPbrPrecedence() {
        val opaqueFace = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

        val legacyNone = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            legacyAlphaMode = LegacyAlphaMode.NONE,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, legacyNone.shader)

        val legacyBlend = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            legacyAlphaMode = LegacyAlphaMode.BLEND,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, legacyBlend.shader)

        val legacyMaskMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
        )
        val legacyMask = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            legacyAlphaMode = legacyMaskMat.diffuseAlphaMode,
            legacyAlphaCutoff = legacyMaskMat.normalizedAlphaCutoff,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.MASKED_LIT, legacyMask.shader)
        assertEquals(128f / 255f, legacyMask.resolvedAlpha.alphaCutoff, 1e-4f)

        val legacyEmissive = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            legacyAlphaMode = LegacyAlphaMode.EMISSIVE,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, legacyEmissive.shader)

        // Explicit glTF PBR alpha mode takes strict precedence over legacy alpha mode.
        val pbrOverridesLegacy = resolveBuildStudioFaceDecision(
            faceApp = opaqueFace,
            textureHasAlpha = true,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.OPAQUE,
            legacyAlphaMode = LegacyAlphaMode.MASK,
            legacyAlphaCutoff = 0.6f,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT, pbrOverridesLegacy.shader)
    }

    @Test
    fun resolveBuildStudioFaceMaterialResolvesLegacyDielectricPbrOverridesAndFallback() {
        val diffuseTex = UUID.randomUUID()
        val legacyNormTex = UUID.randomUUID()
        val legacySpecTex = UUID.randomUUID()
        val normTransform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val specTransform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 4f, scaleV = 5f, rotation = 0.25f)
        val faceApp = FaceAppearance(
            textureId = diffuseTex,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val legacyMat = LegacyMaterial(
            normMap = legacyNormTex,
            normTransform = normTransform,
            specMap = legacySpecTex,
            specTransform = specTransform,
            specColorR = 0.8f,
            specColorG = 0.6f,
            specColorB = 0.4f,
            specExp = 192,
            envIntensity = 120,
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            alphaMaskCutoff = 100,
        )

        // 1. Legacy material without glTF PBR converts to dielectric PBR and forwards maps, transforms, and flags.
        val legacyResolved = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = null,
            legacyMaterial = legacyMat,
        )
        assertEquals(diffuseTex, legacyResolved.baseTextureId)
        assertEquals(legacyNormTex, legacyResolved.normalTextureId)
        assertEquals(legacySpecTex, legacyResolved.mrOrSpecTextureId)
        assertNull(legacyResolved.emissiveTextureId)
        assertNull(legacyResolved.occlusionTextureId)
        assertEquals(0f, legacyResolved.effectivePbr.metallic, 1e-6f)
        assertNotNull(legacyResolved.effectivePbr.legacySpecular)
        assertEquals(192, legacyResolved.effectivePbr.legacySpecular!!.specExp)
        assertEquals(120, legacyResolved.effectivePbr.legacySpecular!!.envIntensity)
        assertEquals(normTransform, legacyResolved.normalKhr)
        assertEquals(specTransform, legacyResolved.mrKhr)
        assertTrue(legacyResolved.emissiveMask)
        assertTrue(legacyResolved.legacyNormalUv)
        assertEquals(LegacyAlphaMode.EMISSIVE, legacyResolved.legacyAlphaMode)
        assertEquals(legacyMat.normalizedAlphaCutoff, legacyResolved.legacyAlphaCutoff, 1e-6f)

        // 2. Active glTF PBR overrides legacy material completely.
        val pbrBaseTex = UUID.randomUUID()
        val pbrNormTex = UUID.randomUUID()
        val pbrMrTex = UUID.randomUUID()
        val pbrNormTransform = TextureTransform(scaleU = 7f, scaleV = 7f)
        val pbrMrTransform = TextureTransform(scaleU = 8f, scaleV = 8f)
        val pbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0.9f,
            roughness = 0.25f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.MASK,
            alphaCutoff = 0.4f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.BASE_COLOR to pbrBaseTex,
                TextureSlot.NORMAL to pbrNormTex,
                TextureSlot.METALLIC_ROUGHNESS to pbrMrTex,
            ),
            transforms = mapOf(
                TextureSlot.NORMAL to pbrNormTransform,
                TextureSlot.METALLIC_ROUGHNESS to pbrMrTransform,
            ),
        )
        val pbrResolved = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = pbr,
            legacyMaterial = legacyMat,
        )
        assertSame(pbr, pbrResolved.effectivePbr)
        assertEquals(pbrBaseTex, pbrResolved.baseTextureId)
        assertEquals(pbrNormTex, pbrResolved.normalTextureId)
        assertEquals(pbrMrTex, pbrResolved.mrOrSpecTextureId)
        assertEquals(pbrNormTransform, pbrResolved.normalKhr)
        assertEquals(pbrMrTransform, pbrResolved.mrKhr)
        assertFalse(pbrResolved.emissiveMask)
        assertFalse(pbrResolved.legacyNormalUv)
        assertNull(pbrResolved.legacyAlphaMode)
        assertEquals(0f, pbrResolved.legacyAlphaCutoff, 1e-6f)

        // 3. Clearing legacy material returns matte dielectric fallback with no legacy flags or maps.
        val fallbackResolved = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = null,
            legacyMaterial = null,
        )
        assertSame(LitMaterial.LEGACY_PRIM_PBR, fallbackResolved.effectivePbr)
        assertEquals(diffuseTex, fallbackResolved.baseTextureId)
        assertNull(fallbackResolved.normalTextureId)
        assertNull(fallbackResolved.mrOrSpecTextureId)
        assertNull(fallbackResolved.normalKhr)
        assertNull(fallbackResolved.mrKhr)
        assertFalse(fallbackResolved.emissiveMask)
        assertFalse(fallbackResolved.legacyNormalUv)
        assertNull(fallbackResolved.legacyAlphaMode)
        assertEquals(0f, fallbackResolved.legacyAlphaCutoff, 1e-6f)
        assertFalse(fallbackResolved.extendedPbr.hasAnyId)
    }

    @Test
    fun buildStudioColorSpaceForPbrSlotGatesExtendedSlotsByDeviceTier() {
        val extendedLinearSlots = listOf(
            TextureSlot.CLEARCOAT,
            TextureSlot.CLEARCOAT_ROUGHNESS,
            TextureSlot.CLEARCOAT_NORMAL,
            TextureSlot.SHEEN_ROUGHNESS,
            TextureSlot.ANISOTROPY,
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.BASE_COLOR, tier))
            assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.EMISSIVE, tier))
            assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.SHEEN_COLOR, tier))
            assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.NORMAL, tier))
            assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.METALLIC_ROUGHNESS, tier))
            assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.OCCLUSION, tier))
            for (slot in extendedLinearSlots) {
                assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(slot, tier))
            }
            assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.SPECULAR, tier))
        }

        assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.BASE_COLOR, DeviceTier.CONSTRAINED))
        assertEquals(TextureColorSpace.SRGB, buildStudioColorSpaceForPbrSlot(TextureSlot.EMISSIVE, DeviceTier.CONSTRAINED))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.NORMAL, DeviceTier.CONSTRAINED))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.METALLIC_ROUGHNESS, DeviceTier.CONSTRAINED))
        assertEquals(TextureColorSpace.LINEAR, buildStudioColorSpaceForPbrSlot(TextureSlot.OCCLUSION, DeviceTier.CONSTRAINED))
        assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.SHEEN_COLOR, DeviceTier.CONSTRAINED))
        for (slot in extendedLinearSlots) {
            assertNull(buildStudioColorSpaceForPbrSlot(slot, DeviceTier.CONSTRAINED))
        }
        assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.SPECULAR, DeviceTier.CONSTRAINED))
    }

    @Test
    fun selectBuildStudioExtendedPbrMaterialNamesRespectsTierAllowLitAndLoadedSet() {
        assertTrue(selectBuildStudioExtendedPbrMaterialNames(DeviceTier.CONSTRAINED).isEmpty())
        assertFalse(isBuildStudioExtendedPbrEnabled(DeviceTier.CONSTRAINED))
        assertTrue(selectBuildStudioExtendedPbrMaterialNames(DeviceTier.STANDARD, allowLit = false).isEmpty())
        assertFalse(isBuildStudioExtendedPbrEnabled(DeviceTier.STANDARD, allowLit = false))

        val expectedAll = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
        )
        assertEquals(expectedAll, selectBuildStudioExtendedPbrMaterialNames(DeviceTier.STANDARD))
        assertEquals(expectedAll, selectBuildStudioExtendedPbrMaterialNames(DeviceTier.HIGH_END))
        assertTrue(isBuildStudioExtendedPbrEnabled(DeviceTier.STANDARD))
        assertTrue(isBuildStudioExtendedPbrEnabled(DeviceTier.HIGH_END))

        assertEquals(
            listOf(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND),
            selectBuildStudioExtendedPbrMaterialNames(
                deviceTier = DeviceTier.HIGH_END,
                loadedMaterialNames = setOf(
                    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
                    RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
                ),
            ),
        )
    }

    @Test
    fun collectActiveBuildStudioTextureColorSpacesGatesExtendedSlotsByTierShaderAndPacking() {
        val baseColorTex = UUID.randomUUID()
        val clearcoatPackedTex = UUID.randomUUID()
        val clearcoatNormalTex = UUID.randomUUID()
        val sheenPackedTex = UUID.randomUUID()
        val sheenRoughnessOnlyTex = UUID.randomUUID()
        val splitClearcoatTex = UUID.randomUUID()
        val splitClearcoatRoughTex = UUID.randomUUID()
        val anisotropyTex = UUID.randomUUID()
        val specularTex = UUID.randomUUID()

        val packedMatId = UUID.randomUUID()
        val sheenRoughOnlyMatId = UUID.randomUUID()
        val splitMatId = UUID.randomUUID()
        val unlitMatId = UUID.randomUUID()
        val refractiveMatId = UUID.randomUUID()

        val sharedTransform = TextureTransform(scaleU = 2f, scaleV = 2f)
        val baseMaterials = mapOf(
            packedMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseColorTex,
                    TextureSlot.CLEARCOAT to clearcoatPackedTex,
                    TextureSlot.CLEARCOAT_ROUGHNESS to clearcoatPackedTex,
                    TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalTex,
                    TextureSlot.SHEEN_COLOR to sheenPackedTex,
                    TextureSlot.SHEEN_ROUGHNESS to sheenPackedTex,
                    TextureSlot.ANISOTROPY to anisotropyTex,
                    TextureSlot.SPECULAR to specularTex,
                ),
                transforms = mapOf(
                    TextureSlot.CLEARCOAT to sharedTransform,
                    TextureSlot.CLEARCOAT_ROUGHNESS to sharedTransform,
                    TextureSlot.SHEEN_COLOR to sharedTransform,
                    TextureSlot.SHEEN_ROUGHNESS to sharedTransform,
                ),
            ),
            sheenRoughOnlyMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.SHEEN_ROUGHNESS to sheenRoughnessOnlyTex,
                ),
            ),
            splitMatId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.CLEARCOAT to splitClearcoatTex,
                    TextureSlot.CLEARCOAT_ROUGHNESS to splitClearcoatRoughTex,
                ),
            ),
            unlitMatId to GltfMaterial(
                unlit = true,
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseColorTex,
                    TextureSlot.CLEARCOAT to clearcoatPackedTex,
                    TextureSlot.SHEEN_COLOR to sheenPackedTex,
                    TextureSlot.ANISOTROPY to anisotropyTex,
                ),
            ),
            refractiveMatId to GltfMaterial(
                transmissionFactor = 0.85f,
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseColorTex,
                    TextureSlot.CLEARCOAT to clearcoatPackedTex,
                    TextureSlot.SHEEN_COLOR to sheenPackedTex,
                    TextureSlot.ANISOTROPY to anisotropyTex,
                ),
            ),
        )

        val prim = SimObject(
            localId = 801L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            materialIds = listOf(packedMatId, sheenRoughOnlyMatId, splitMatId),
        )

        // CONSTRAINED excludes all six extended PBR slots and SPECULAR.
        val constrainedSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(prim),
            baseMaterialLookup = baseMaterials::get,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(mapOf(baseColorTex to setOf(TextureColorSpace.SRGB)), constrainedSpaces)

        // STANDARD / HIGH_END collect bound extended slots with exact SRGB vs LINEAR spaces
        // and omit unbound split clearcoat-roughness and redundant linear copy of packed sheen.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val spaces = collectActiveBuildStudioTextureColorSpaces(
                objects = listOf(prim),
                baseMaterialLookup = baseMaterials::get,
                deviceTier = tier,
            )
            assertEquals(setOf(TextureColorSpace.SRGB), spaces[baseColorTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[clearcoatPackedTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[clearcoatNormalTex])
            assertEquals(setOf(TextureColorSpace.SRGB), spaces[sheenPackedTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[sheenRoughnessOnlyTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[splitClearcoatTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[splitClearcoatRoughTex])
            assertEquals(setOf(TextureColorSpace.LINEAR), spaces[anisotropyTex])
            assertFalse("Unbound SPECULAR must not be queued", specularTex in spaces)
        }

        // UNLIT_*, fullbright, allowLit = false, and REFRACTIVE_LIT faces exclude extended PBR slots.
        val unlitPrim = prim.copy(localId = 802L, materialIds = listOf(unlitMatId))
        val unlitSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(unlitPrim),
            baseMaterialLookup = baseMaterials::get,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(mapOf(baseColorTex to setOf(TextureColorSpace.SRGB)), unlitSpaces)

        val fullbrightPrim = prim.copy(
            localId = 803L,
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.NULL_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                    fullbright = true,
                ),
                faces = emptyMap(),
            ),
            materialIds = listOf(packedMatId),
        )
        val fullbrightSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(fullbrightPrim),
            baseMaterialLookup = baseMaterials::get,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(mapOf(baseColorTex to setOf(TextureColorSpace.SRGB)), fullbrightSpaces)

        val allowLitFalseSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(prim),
            baseMaterialLookup = baseMaterials::get,
            deviceTier = DeviceTier.HIGH_END,
            allowLit = false,
        )
        assertEquals(mapOf(baseColorTex to setOf(TextureColorSpace.SRGB)), allowLitFalseSpaces)

        val refractivePrim = prim.copy(localId = 804L, materialIds = listOf(refractiveMatId))
        val refractiveSpaces = collectActiveBuildStudioTextureColorSpaces(
            objects = listOf(refractivePrim),
            baseMaterialLookup = baseMaterials::get,
            deviceTier = DeviceTier.HIGH_END,
            allowLit = true,
            allowLitRefraction = true,
        )
        assertEquals(mapOf(baseColorTex to setOf(TextureColorSpace.SRGB)), refractiveSpaces)
    }

    @Test
    fun resolveBuildStudioFaceMaterialPacksExtendedPbrChannelMasksAndSheenColorSpace() {
        val faceApp = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val ccTex = UUID.randomUUID()
        val ccRoughTex = UUID.randomUUID()
        val ccNormTex = UUID.randomUUID()
        val sheenTex = UUID.randomUUID()
        val sheenRoughTex = UUID.randomUUID()
        val anisoTex = UUID.randomUUID()
        val transformA = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 3f)
        val transformB = TextureTransform(offsetU = 0.5f, scaleU = 4f, scaleV = 4f)

        // 1. Packed clearcoat (mask 3f) + packed sheen (mask 3f, sRGB) + clearcoat normal + anisotropy.
        val packedPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.CLEARCOAT_NORMAL to ccNormTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
                TextureSlot.ANISOTROPY to anisoTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformA,
                TextureSlot.CLEARCOAT_NORMAL to transformB,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
                TextureSlot.ANISOTROPY to transformB,
            ),
        )
        val packedPlan = resolveBuildStudioFaceMaterial(faceApp, packedPbr, legacyMaterial = null).extendedPbr
        assertEquals(ccTex, packedPlan.clearcoatId)
        assertEquals(transformA, packedPlan.clearcoatKhr)
        assertEquals(3f, packedPlan.clearcoatChannelMask, 1e-6f)
        assertEquals(ccNormTex, packedPlan.clearcoatNormalId)
        assertEquals(transformB, packedPlan.clearcoatNormalKhr)
        assertEquals(sheenTex, packedPlan.sheenId)
        assertEquals(transformA, packedPlan.sheenKhr)
        assertEquals(3f, packedPlan.sheenChannelMask, 1e-6f)
        assertTrue(packedPlan.sheenUsesSrgb)
        assertEquals(anisoTex, packedPlan.anisotropyId)
        assertEquals(transformB, packedPlan.anisotropyKhr)

        // 2. Roughness-only clearcoat (mask 2f) and roughness-only sheen (mask 2f, linear).
        val roughnessOnlyPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.CLEARCOAT_ROUGHNESS to ccRoughTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT_ROUGHNESS to transformB,
                TextureSlot.SHEEN_ROUGHNESS to transformA,
            ),
        )
        val roughnessOnlyPlan = resolveBuildStudioFaceMaterial(faceApp, roughnessOnlyPbr, legacyMaterial = null).extendedPbr
        assertEquals(ccRoughTex, roughnessOnlyPlan.clearcoatId)
        assertEquals(transformB, roughnessOnlyPlan.clearcoatKhr)
        assertEquals(2f, roughnessOnlyPlan.clearcoatChannelMask, 1e-6f)
        assertEquals(sheenRoughTex, roughnessOnlyPlan.sheenId)
        assertEquals(transformA, roughnessOnlyPlan.sheenKhr)
        assertEquals(2f, roughnessOnlyPlan.sheenChannelMask, 1e-6f)
        assertFalse(roughnessOnlyPlan.sheenUsesSrgb)

        // 3. Unit-periodic mismatched transforms (and distinct roughness UUIDs) schedule split packing (mask 3f).
        val mismatchedTransformPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallic = 0f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.OPAQUE,
            alphaCutoff = 0.5f,
            doubleSided = false,
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to transformB,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to transformB,
            ),
        )
        val mismatchedPlan = resolveBuildStudioFaceMaterial(faceApp, mismatchedTransformPbr, legacyMaterial = null).extendedPbr
        assertEquals(3f, mismatchedPlan.clearcoatChannelMask, 1e-6f)
        assertTrue(mismatchedPlan.clearcoatNeedsPacked)
        assertEquals(ccTex, mismatchedPlan.clearcoatRoughnessId)
        assertEquals(transformB, mismatchedPlan.clearcoatRoughnessKhr)
        assertEquals(3f, mismatchedPlan.sheenChannelMask, 1e-6f)
        assertTrue(mismatchedPlan.sheenNeedsPacked)
        assertEquals(sheenTex, mismatchedPlan.sheenRoughnessId)
        assertEquals(transformB, mismatchedPlan.sheenRoughnessKhr)
        assertTrue(mismatchedPlan.sheenUsesSrgb)

        // 3b. Non-periodic mismatched transforms (e.g. rotated or fractional scale) fall back to primary (mask 1f).
        val nonPeriodicTransform = TextureTransform(offsetU = 0.1f, scaleU = 1.5f, scaleV = 1f, rotation = 0.5f)
        val nonPeriodicPbr = mismatchedTransformPbr.copy(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccTex,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccRoughTex,
                TextureSlot.SHEEN_COLOR to sheenTex,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughTex,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to transformA,
                TextureSlot.CLEARCOAT_ROUGHNESS to nonPeriodicTransform,
                TextureSlot.SHEEN_COLOR to transformA,
                TextureSlot.SHEEN_ROUGHNESS to nonPeriodicTransform,
            ),
        )
        val nonPeriodicPlan = resolveBuildStudioFaceMaterial(faceApp, nonPeriodicPbr, legacyMaterial = null).extendedPbr
        assertEquals(1f, nonPeriodicPlan.clearcoatChannelMask, 1e-6f)
        assertFalse(nonPeriodicPlan.clearcoatNeedsPacked)
        assertEquals(null, nonPeriodicPlan.clearcoatRoughnessId)
        assertEquals(1f, nonPeriodicPlan.sheenChannelMask, 1e-6f)
        assertFalse(nonPeriodicPlan.sheenNeedsPacked)
        assertEquals(null, nonPeriodicPlan.sheenRoughnessId)
        assertTrue(nonPeriodicPlan.sheenUsesSrgb)

        // 3c. Packed split clearcoat/sheen overrides bind mask 3f and propagate sRGB decode override.
        val packedBinding = resolveBuildStudioExtendedPbrBinding(
            plan = mismatchedPlan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.STANDARD,
            allowLit = true,
            colorRequiresShaderSrgbDecode = false,
            colorTexture = { "color:$it" },
            linearTexture = { "linear:$it" },
            targetMaxDimension = 512,
            packedClearcoat = { BuildStudioPackedTexture("packed:cc", TextureTransform()) },
            packedSheen = { BuildStudioPackedTexture("packed:sheen", TextureTransform(), requiresShaderSrgbDecode = true) },
        )
        assertEquals("packed:cc", packedBinding.clearcoatTexture)
        assertEquals(3f, packedBinding.clearcoatChannelMask, 1e-6f)
        assertEquals(TextureTransform(), packedBinding.clearcoatKhr)
        assertEquals("packed:sheen", packedBinding.sheenTexture)
        assertEquals(3f, packedBinding.sheenChannelMask, 1e-6f)
        assertEquals(TextureTransform(), packedBinding.sheenKhr)
        assertTrue(packedBinding.sheenTextureRequiresShaderSrgbDecode)

        // 4. Disabled when allowExtendedPbr = false.
        val disabledPlan = resolveBuildStudioFaceMaterial(
            faceApp = faceApp,
            pbr = packedPbr,
            legacyMaterial = null,
            allowExtendedPbr = false,
        ).extendedPbr
        assertFalse(disabledPlan.hasAnyId)
    }

    @Test
    fun resolveBuildStudioExtendedPbrBindingSelectsSheenColorSpaceAndGatesShadersAndTiers() {
        val ccTex = UUID.randomUUID()
        val ccNormTex = UUID.randomUUID()
        val sheenColorTex = UUID.randomUUID()
        val sheenRoughTex = UUID.randomUUID()
        val anisoTex = UUID.randomUUID()
        val khr = TextureTransform(scaleU = 3f, scaleV = 3f)

        val colorMap = mapOf(sheenColorTex to "srgb:sheenColor")
        val linearMap = mapOf(
            ccTex to "linear:clearcoat",
            ccNormTex to "linear:clearcoatNormal",
            sheenRoughTex to "linear:sheenRough",
            anisoTex to "linear:aniso",
        )

        val srgbSheenPlan = ExtendedPbrPlan(
            clearcoatId = ccTex,
            clearcoatKhr = khr,
            clearcoatChannelMask = 3f,
            clearcoatNormalId = ccNormTex,
            clearcoatNormalKhr = khr,
            sheenId = sheenColorTex,
            sheenKhr = khr,
            sheenChannelMask = 3f,
            sheenUsesSrgb = true,
            anisotropyId = anisoTex,
            anisotropyKhr = khr,
        )

        // OPAQUE_LIT, MASKED_LIT, BLEND_LIT on STANDARD / HIGH_END bind all extended slots.
        for (shader in listOf(
            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
        )) {
            val binding = resolveBuildStudioExtendedPbrBinding(
                plan = srgbSheenPlan,
                shader = shader,
                deviceTier = DeviceTier.STANDARD,
                colorRequiresShaderSrgbDecode = true,
                colorTexture = colorMap::get,
                linearTexture = linearMap::get,
            )
            assertEquals("linear:clearcoat", binding.clearcoatTexture)
            assertEquals(khr, binding.clearcoatKhr)
            assertEquals(3f, binding.clearcoatChannelMask, 1e-6f)
            assertEquals("linear:clearcoatNormal", binding.clearcoatNormalTexture)
            assertEquals(khr, binding.clearcoatNormalKhr)
            assertEquals("srgb:sheenColor", binding.sheenTexture)
            assertEquals(khr, binding.sheenKhr)
            assertEquals(3f, binding.sheenChannelMask, 1e-6f)
            assertTrue(binding.sheenTextureRequiresShaderSrgbDecode)
            assertEquals("linear:aniso", binding.anisotropyTexture)
            assertEquals(khr, binding.anisotropyKhr)
        }

        // Sheen roughness-only uses linearTexture and never requests shader sRGB decode.
        val linearSheenPlan = ExtendedPbrPlan(
            sheenId = sheenRoughTex,
            sheenKhr = khr,
            sheenChannelMask = 2f,
            sheenUsesSrgb = false,
        )
        val linearSheenBinding = resolveBuildStudioExtendedPbrBinding(
            plan = linearSheenPlan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.HIGH_END,
            colorRequiresShaderSrgbDecode = true,
            colorTexture = colorMap::get,
            linearTexture = linearMap::get,
        )
        assertEquals("linear:sheenRough", linearSheenBinding.sheenTexture)
        assertEquals(2f, linearSheenBinding.sheenChannelMask, 1e-6f)
        assertFalse(linearSheenBinding.sheenTextureRequiresShaderSrgbDecode)

        // CONSTRAINED, REFRACTIVE_LIT, and UNLIT_* never bind extended PBR textures.
        val constrainedBinding = resolveBuildStudioExtendedPbrBinding(
            plan = srgbSheenPlan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.CONSTRAINED,
            colorRequiresShaderSrgbDecode = true,
            colorTexture = colorMap::get,
            linearTexture = linearMap::get,
        )
        assertEquals(BuildStudioExtendedPbrBinding<String>(), constrainedBinding)

        for (shader in listOf(
            WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.FilamentFaceShader.HIDDEN,
        )) {
            val unsupportedBinding = resolveBuildStudioExtendedPbrBinding(
                plan = srgbSheenPlan,
                shader = shader,
                deviceTier = DeviceTier.HIGH_END,
                colorRequiresShaderSrgbDecode = true,
                colorTexture = colorMap::get,
                linearTexture = linearMap::get,
            )
            assertEquals(BuildStudioExtendedPbrBinding<String>(), unsupportedBinding)
        }

        // Non-resident textures zero out masks and transforms cleanly.
        val missingTexBinding = resolveBuildStudioExtendedPbrBinding(
            plan = srgbSheenPlan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.STANDARD,
            colorRequiresShaderSrgbDecode = true,
            colorTexture = { null },
            linearTexture = { null },
        )
        assertEquals(BuildStudioExtendedPbrBinding<String>(), missingTexBinding)
    }

    @Test
    fun selectBuildStudioPrimsForUploadAlwaysSortsBySelectionLinksetAndDistanceForSmallScenes() {
        val scene = SceneStore()
        val farSelectedTex = UUID.randomUUID()
        val linksetChildTex = UUID.randomUUID()
        val nearTexA = UUID.randomUUID()
        val nearTexB = UUID.randomUUID()
        val midTex = UUID.randomUUID()
        val distantTex = UUID.randomUUID()

        fun texturedPrim(
            localId: Long,
            parentId: Long = 0L,
            x: Float,
            textureId: UUID,
        ): SimObject = SimObject(
            localId = localId,
            fullId = UUID.randomUUID(),
            parentId = parentId,
            pcode = PCode.PRIM,
            position = Vec3(x, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = textureId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )

        // Insert out of priority order; total count (6) is well below CONSTRAINED maxDrawnObjects (350).
        scene.putObject(texturedPrim(localId = 10L, x = 20f, textureId = distantTex))
        scene.putObject(texturedPrim(localId = 30L, x = 2f, textureId = nearTexB))
        scene.putObject(texturedPrim(localId = 20L, x = 2f, textureId = nearTexA))
        scene.putObject(texturedPrim(localId = 40L, x = 5f, textureId = midTex))
        scene.putObject(texturedPrim(localId = 50L, x = 50f, textureId = farSelectedTex))
        scene.putObject(texturedPrim(localId = 51L, parentId = 50L, x = 1f, textureId = linksetChildTex))

        val prioritized = selectBuildStudioPrimsForUpload(
            scene = scene,
            selectedLocalIds = listOf(50L),
            cameraTarget = Vec3(0f, 0f, 0.5f),
            deviceTier = DeviceTier.CONSTRAINED,
        )

        // Selected prim (50) -> linkset member (51) -> equidistant nearest tie-broken by localId (20, 30) -> mid (40) -> distant (10).
        assertEquals(listOf(50L, 51L, 20L, 30L, 40L, 10L), prioritized.map { it.localId })
        assertEquals(
            listOf(farSelectedTex, linksetChildTex, nearTexA, nearTexB, midTex, distantTex),
            collectActiveBuildStudioTextureIds(prioritized).toList(),
        )
    }

    @Test
    fun evictLowerPriorityForMissingEvictsDistantResidentTexturesUnderFullSlotAndByteCaps() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )

        // Fill all 16 CONSTRAINED GPU slots with distant prim textures.
        val distantIds = List(16) { UUID.randomUUID() }
        assertEquals(
            16,
            controller.commitDecodedTextures(
                decoded = distantIds.associateWith { texData },
                deviceTier = DeviceTier.CONSTRAINED,
            ) { id, _ -> "distant-$id" },
        )
        assertEquals(16, controller.residentCount)
        assertEquals(0, controller.remainingTextureSlots(DeviceTier.CONSTRAINED))

        // Lower-priority missing texture behind all 16 resident textures must not evict anything.
        val lowPriorityMissing = UUID.randomUUID()
        val noEvictEvents = ArrayList<String>()
        val noEvicted = controller.evictLowerPriorityForMissing(
            prioritizedTextureIds = distantIds + lowPriorityMissing,
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = noEvictEvents.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = noEvictEvents.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = noEvictEvents.add("destroy:$tex") },
        )
        assertEquals(0, noEvicted)
        assertTrue(noEvictEvents.isEmpty())
        assertEquals(16, controller.residentCount)

        // Selecting an untextured prim puts its 2 textures at the front of the prioritized list.
        val selectedTexA = UUID.randomUUID()
        val selectedTexB = UUID.randomUUID()
        val prioritizedOrder = listOf(selectedTexA, selectedTexB) + distantIds
        val events = ArrayList<String>()
        val evicted = controller.evictLowerPriorityForMissing(
            prioritizedTextureIds = prioritizedOrder,
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(2, evicted)
        assertEquals(14, controller.residentCount)
        assertEquals(2, controller.remainingTextureSlots(DeviceTier.CONSTRAINED))
        assertEquals("flush", events.first())
        assertEquals(5, events.size)
        for (i in 1 until events.size step 2) {
            assertTrue(events[i].startsWith("unbind:"))
            assertTrue(events[i + 1].startsWith("destroy:"))
        }
        // The two lowest-priority distant textures were evicted and cleared from attemptedTextureIds.
        for (evictedId in distantIds.takeLast(2)) {
            assertNull(controller.colorTexture(evictedId))
            assertNull(controller.metadataFor(evictedId))
            assertFalse(evictedId in controller.attemptedTextureIds)
        }
        for (retainedId in distantIds.dropLast(2)) {
            assertNotNull(controller.colorTexture(retainedId))
        }

        // The newly selected prim textures are now first in missing selection and upload within the cap.
        val missingToLoad = controller.selectMissingIdsToLoad(
            activeTextureIds = prioritizedOrder,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(listOf(selectedTexA, selectedTexB), missingToLoad.take(2))
        assertEquals(
            2,
            controller.commitDecodedTextures(
                decoded = mapOf(selectedTexA to texData, selectedTexB to texData),
                deviceTier = DeviceTier.CONSTRAINED,
            ) { id, _ -> "selected-$id" },
        )
        assertEquals(16, controller.residentCount)
        assertNotNull(controller.colorTexture(selectedTexA))
        assertNotNull(controller.colorTexture(selectedTexB))

        // Verify byte-budget priority eviction when slot count is below cap but byte budget is full.
        val byteCache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val byteController = BuildStudioTextureBudgetController(byteCache)
        val maxBytes = byteController.maxDecodedBytes(DeviceTier.CONSTRAINED)
        val quarterBytes = (maxBytes / 4L).toInt()
        val largeTexData = TextureData(
            width = 64,
            height = 64,
            hasAlpha = false,
            levels = listOf(ByteArray(quarterBytes)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val residentLargeIds = List(4) { UUID.randomUUID() }
        assertEquals(
            4,
            byteController.commitDecodedTextures(
                decoded = residentLargeIds.associateWith { largeTexData },
                deviceTier = DeviceTier.CONSTRAINED,
            ) { id, _ -> "large-$id" },
        )
        assertEquals(4, byteController.residentCount)
        assertEquals(0L, byteController.remainingDecodedBytes(DeviceTier.CONSTRAINED))

        val highPriorityLarge = UUID.randomUUID()
        val byteEvicted = byteController.evictLowerPriorityForMissing(
            prioritizedTextureIds = listOf(highPriorityLarge) + residentLargeIds,
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
        )
        assertEquals(1, byteEvicted)
        assertNull(byteController.colorTexture(residentLargeIds.last()))
        assertFalse(residentLargeIds.last() in byteController.attemptedTextureIds)
        assertTrue(byteController.remainingDecodedBytes(DeviceTier.CONSTRAINED) >= quarterBytes.toLong())
    }

    @Test
    fun evictLowerPriorityForMissingDefersDestructionOnFlushTimeoutAndRetriesCleanly() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val residentIds = List(16) { UUID.randomUUID() }
        assertEquals(
            16,
            controller.commitDecodedTextures(
                decoded = residentIds.associateWith { texData },
                deviceTier = DeviceTier.CONSTRAINED,
            ) { id, _ -> "tex-$id" },
        )
        val selectedTex = UUID.randomUUID()
        val prioritizedOrder = listOf(selectedTex) + residentIds

        val events = ArrayList<String>()
        val timedOutEvicted = controller.evictLowerPriorityForMissing(
            prioritizedTextureIds = prioritizedOrder,
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush:false")
                false
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(0, timedOutEvicted)
        assertEquals(listOf("flush:false"), events)
        assertEquals(16, controller.residentCount)
        assertEquals(16L * 1024L, controller.residentBytes)
        for (id in residentIds) {
            assertNotNull(controller.colorTexture(id))
            assertNotNull(controller.metadataFor(id))
            assertTrue(id in controller.attemptedTextureIds)
        }

        // Retrying on the next scheduling pass succeeds and evicts the lowest-priority texture.
        events.clear()
        val retriedEvicted = controller.evictLowerPriorityForMissing(
            prioritizedTextureIds = prioritizedOrder,
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush:true")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
        )
        assertEquals(1, retriedEvicted)
        assertEquals(15, controller.residentCount)
        assertEquals(15L * 1024L, controller.residentBytes)
        assertEquals("flush:true", events.first())
        assertEquals(3, events.size)
        assertTrue(events[1].startsWith("unbind:"))
        assertTrue(events[2].startsWith("destroy:"))
        assertNull(controller.colorTexture(residentIds.last()))
        assertFalse(residentIds.last() in controller.attemptedTextureIds)
    }

    @Test
    fun textureLoadQueueEnqueuePrioritizedReordersPendingAheadOfLowerPriorityEntries() {
        val queue = BuildStudioTextureLoadQueue()
        val inFlightTex = UUID.randomUUID()
        val attemptedTex = UUID.randomUUID()
        val low1 = UUID.randomUUID()
        val low2 = UUID.randomUUID()
        val mid = UUID.randomUUID()
        val high = UUID.randomUUID()

        // Complete attemptedTex first, then start an in-flight batch.
        assertTrue(queue.enqueue(listOf(attemptedTex)))
        val initialBatch = queue.startNextBatch()!!
        assertTrue(queue.completeBatch(initialBatch, completedIds = listOf(attemptedTex)))

        assertTrue(queue.enqueue(listOf(inFlightTex)))
        val activeBatch = queue.startNextBatch()!!
        assertEquals(listOf(inFlightTex), activeBatch.ids)

        // Enqueue lower-priority pending entries while activeBatch is in flight.
        assertTrue(queue.enqueue(listOf(low1, low2, mid)))
        assertEquals(listOf(low1, low2, mid), queue.pendingTextureIds.toList())

        // Selection changes: prioritize high (new) and mid (already pending) ahead of low1/low2,
        // without duplicating inFlightTex or re-adding attemptedTex.
        assertTrue(queue.enqueuePrioritized(listOf(high, mid, inFlightTex, attemptedTex, low1)))
        assertEquals(listOf(high, mid, low1, low2), queue.pendingTextureIds.toList())

        // Reordering only already-pending IDs returns false (no new IDs) while still updating order.
        assertFalse(queue.enqueuePrioritized(listOf(mid, high)))
        assertEquals(listOf(mid, high, low1, low2), queue.pendingTextureIds.toList())

        assertTrue(queue.completeBatch(activeBatch, completedIds = listOf(inFlightTex)))
        val nextBatch = queue.startNextBatch()!!
        assertEquals(listOf(mid, high, low1, low2), nextBatch.ids)
    }

    @Test
    fun enforceTierCapWithPrioritizedOrderRetainsSelectedTexturesOnTierDowngrade() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val texData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(16 * 16 * 4)),
            isFullyTransparent = false,
            isTopDown = true,
        )
        val ids = List(20) { UUID.randomUUID() }
        assertEquals(
            20,
            controller.commitDecodedTextures(
                decoded = ids.associateWith { texData },
                deviceTier = DeviceTier.STANDARD,
            ) { id, _ -> "std-$id" },
        )
        assertEquals(20, controller.residentCount)

        // Prioritize the oldest-inserted textures (ids[0], ids[1]) as selected, and leave ids[16..19] as distant.
        val prioritizedOrder = ids
        val events = ArrayList<String>()
        val evicted = controller.enforceTierCap(
            deviceTier = DeviceTier.CONSTRAINED,
            flushAndWait = {
                val _ = events.add("flush")
                true
            },
            onBeforeDestroyTexture = { tex -> val _ = events.add("unbind:$tex") },
            destroyTexture = { tex -> val _ = events.add("destroy:$tex") },
            prioritizedTextureIds = prioritizedOrder,
        )
        assertEquals(4, evicted)
        assertEquals(16, controller.residentCount)
        assertEquals("flush", events.first())
        // Selected / higher-priority textures (ids[0..15]) are retained; lowest-priority (ids[16..19]) are evicted.
        for (retainedId in ids.take(16)) {
            assertNotNull(controller.colorTexture(retainedId))
        }
        for (evictedId in ids.drop(16)) {
            assertNull(controller.colorTexture(evictedId))
            assertFalse(evictedId in controller.attemptedTextureIds)
        }
    }

    @Test
    fun buildOfflineStudioPrimFacesAppliesPlanarUvProjectionForPrimsMeshesSculptsAndFlex() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val planarTextures = TextureEntry(default = planarAppearance, faces = emptyMap())
        val primScale = Vec3(4f, 2f, 3f)

        // 1. Standard prim
        val primObj = SimObject(
            localId = 101L,
            pcode = PCode.PRIM,
            scale = primScale,
            textures = planarTextures,
        )
        val primFaces = buildOfflineStudioPrimFaces(obj = primObj, worldRot = Quat.IDENTITY)
        val expectedPrimFaces = PlanarUvProjector.applyIfNeeded(
            PrimVolume.build(primObj.params).faces,
            primScale,
            planarTextures,
        )
        assertEquals(expectedPrimFaces.size, primFaces.size)
        primFaces.zip(expectedPrimFaces).forEach { (actual, expected) ->
            assertEquals(expected.uvs.size, actual.uvs.size)
            for (i in expected.uvs.indices) {
                assertEquals(expected.uvs[i], actual.uvs[i], 1e-6f)
            }
        }

        // 2. Mesh prim
        val meshId = UUID.randomUUID()
        val rawMeshFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                -0.5f, -0.5f, 0.5f,
                0.5f, -0.5f, 0.5f,
                0.5f, 0.5f, 0.5f,
            ),
            normals = floatArrayOf(
                0f, 0f, 1f,
                0f, 0f, 1f,
                0f, 0f, 1f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val decodedMesh = LlMesh.Decoded(lod = "high_lod", faces = listOf(rawMeshFace), hasSkin = false)
        val meshObj = SimObject(
            localId = 102L,
            pcode = PCode.PRIM,
            scale = primScale,
            sculpt = SculptInfo(assetId = meshId, type = 5),
            textures = planarTextures,
        )
        val meshFaces = buildOfflineStudioPrimFaces(
            obj = meshObj,
            worldRot = Quat.IDENTITY,
            peekMesh = { id, _ -> if (id == meshId) decodedMesh else null },
        )
        val expectedMeshFaces = PlanarUvProjector.applyIfNeeded(listOf(rawMeshFace), primScale, planarTextures)
        assertEquals(expectedMeshFaces.size, meshFaces.size)
        for (i in expectedMeshFaces.single().uvs.indices) {
            assertEquals(expectedMeshFaces.single().uvs[i], meshFaces.single().uvs[i], 1e-6f)
        }

        // 3. Sculpt prim
        val sculptId = UUID.randomUUID()
        val sculptImage = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { i -> ((i * 23) and 0xFF).toByte() },
        )
        val sculptObj = SimObject(
            localId = 103L,
            pcode = PCode.PRIM,
            scale = primScale,
            sculpt = SculptInfo(assetId = sculptId, type = 1),
            textures = planarTextures,
        )
        val sculptFaces = buildOfflineStudioPrimFaces(
            obj = sculptObj,
            worldRot = Quat.IDENTITY,
            peekSculpt = { id -> if (id == sculptId) sculptImage else null },
            sculptGridSize = 8,
        )
        val expectedSculptFaces = PlanarUvProjector.applyIfNeeded(
            listOf(Sculpt.build(sculptImage, 1, maxGrid = 8)),
            primScale,
            planarTextures,
        )
        assertEquals(expectedSculptFaces.size, sculptFaces.size)
        for (i in expectedSculptFaces.single().uvs.indices) {
            assertEquals(expectedSculptFaces.single().uvs[i], sculptFaces.single().uvs[i], 1e-6f)
        }

        // 4. Flexible prim with negative scale and planar UVs stays compatible
        val flex = FlexibleParams(
            softness = 2,
            gravity = 3f,
            drag = 1f,
            wind = 0f,
            tension = 1f,
            force = Vec3(1f, 0f, 0f),
        )
        val flexPlanarObj = SimObject(
            localId = 104L,
            pcode = PCode.PRIM,
            scale = Vec3(-2f, 1.5f, 3f),
            textures = planarTextures,
            flexible = flex,
        )
        val unprojectedFlex = buildOfflineStudioUnprojectedPrimFaces(obj = flexPlanarObj, worldRot = Quat.IDENTITY)
        val projectedFlex = buildOfflineStudioPrimFaces(obj = flexPlanarObj, worldRot = Quat.IDENTITY)
        val expectedFlex = PlanarUvProjector.applyIfNeeded(unprojectedFlex, flexPlanarObj.scale, planarTextures)
        assertEquals(expectedFlex.size, projectedFlex.size)
        projectedFlex.zip(expectedFlex).forEach { (actual, expected) ->
            for (i in expected.uvs.indices) {
                assertEquals(expected.uvs[i], actual.uvs[i], 1e-6f)
            }
        }
    }

    @Test
    fun buildOfflineStudioPrimFacesMirrorsVerticesNormalsAndWindingAcrossOneTwoAndThreeAxes() {
        val meshId = UUID.randomUUID()
        val rawFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0.1f, 0.2f, 0.3f,
                0.4f, 0.2f, 0.3f,
                0.1f, 0.5f, 0.3f,
            ),
            normals = floatArrayOf(
                0.2f, 0.3f, 0.9f,
                0.2f, 0.3f, 0.9f,
                0.2f, 0.3f, 0.9f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
            indices = intArrayOf(0, 1, 2),
        )
        val decoded = LlMesh.Decoded(lod = "high_lod", faces = listOf(rawFace), hasSkin = false)

        data class MirrorCase(val scale: Vec3, val sx: Float, val sy: Float, val sz: Float, val expectFlippedWinding: Boolean)
        val cases = listOf(
            MirrorCase(Vec3(-1f, 2f, 3f), -1f, 1f, 1f, expectFlippedWinding = true),
            MirrorCase(Vec3(-1f, -2f, 3f), -1f, -1f, 1f, expectFlippedWinding = false),
            MirrorCase(Vec3(-1f, -2f, -3f), -1f, -1f, -1f, expectFlippedWinding = true),
        )
        for (c in cases) {
            val obj = SimObject(
                localId = 200L,
                pcode = PCode.PRIM,
                scale = c.scale,
                sculpt = SculptInfo(assetId = meshId, type = 5),
            )
            val face = buildOfflineStudioPrimFaces(
                obj = obj,
                worldRot = Quat.IDENTITY,
                peekMesh = { id, _ -> if (id == meshId) decoded else null },
            ).single()

            for (v in 0 until rawFace.vertexCount) {
                val base = v * 3
                assertEquals(rawFace.positions[base] * c.sx, face.positions[base], 1e-6f)
                assertEquals(rawFace.positions[base + 1] * c.sy, face.positions[base + 1], 1e-6f)
                assertEquals(rawFace.positions[base + 2] * c.sz, face.positions[base + 2], 1e-6f)
                assertEquals(rawFace.normals[base] * c.sx, face.normals[base], 1e-6f)
                assertEquals(rawFace.normals[base + 1] * c.sy, face.normals[base + 1], 1e-6f)
                assertEquals(rawFace.normals[base + 2] * c.sz, face.normals[base + 2], 1e-6f)
            }
            val expectedIndices = if (c.expectFlippedWinding) intArrayOf(0, 2, 1) else intArrayOf(0, 1, 2)
            assertEquals(expectedIndices.toList(), face.indices.toList())
        }
    }

    @Test
    fun composeOfflineStudioPrimTransformUsesPositiveAbsoluteScaleAndPositiveDeterminant() {
        val pos = Vec3(3f, -2f, 1.5f)
        val rot = Quat(0f, 0f, 0.38268343f, 0.9238795f) // 45 deg around Z
        val negativeScales = listOf(
            Vec3(-2f, 3f, 4f),
            Vec3(-2f, -3f, 4f),
            Vec3(-2f, -3f, -4f),
        )
        val expected = composeTrsMatrix(pos, rot, 2f, 3f, 4f)
        for (scale in negativeScales) {
            val actual = composeOfflineStudioPrimTransform(pos, rot, scale)
            for (i in expected.indices) {
                assertEquals(expected[i], actual[i], 1e-6f)
            }
            // Column-major 3x3 upper-left determinant
            val det = actual[0] * (actual[5] * actual[10] - actual[6] * actual[9]) -
                actual[4] * (actual[1] * actual[10] - actual[2] * actual[9]) +
                actual[8] * (actual[1] * actual[6] - actual[2] * actual[5])
            assertTrue("Expected positive determinant for scale $scale, got $det", det > 0f)
            assertEquals(24f, det, 1e-4f)
        }
    }

    @Test
    fun syncUploadedStudioPrimsInPlaceUpdatesPlanarUvsIncrementallyAndRebuildsOnlyMirroredPrim() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val planarTextures = TextureEntry(default = planarAppearance, faces = emptyMap())
        val defaultTextures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_DEFAULT,
            ),
            faces = emptyMap(),
        )

        val scene = SceneStore()
        val planarObjInitial = SimObject(
            localId = 1L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(1f, 1f, 1f),
            textures = planarTextures,
        )
        val nonPlanarObjInitial = SimObject(
            localId = 2L,
            pcode = PCode.PRIM,
            position = Vec3(3f, 0f, 1f),
            scale = Vec3(1f, 1f, 1f),
            textures = defaultTextures,
        )
        scene.putObject(planarObjInitial)
        scene.putObject(nonPlanarObjInitial)

        val uploaded = LinkedHashMap<Long, UploadedStudioPrim<String>>()
        val planarUnprojected = buildOfflineStudioUnprojectedPrimFaces(planarObjInitial, Quat.IDENTITY)
        uploaded[1L] = UploadedStudioPrim(
            localId = 1L,
            mirrorMask = Geometry.mirrorMask(1f, 1f, 1f),
            planarUvCacheKey = PlanarUvProjector.cacheKey(planarTextures, planarObjInitial.scale),
            faces = planarUnprojected.mapIndexed { idx, face ->
                UploadedStudioPrimFace(
                    entity = 100 + idx,
                    gpuFace = "planar-face-$idx",
                    faceIndex = face.faceIndex,
                    unprojectedFace = face,
                )
            },
        )
        val nonPlanarFaces = buildOfflineStudioUnprojectedPrimFaces(nonPlanarObjInitial, Quat.IDENTITY)
        uploaded[2L] = UploadedStudioPrim(
            localId = 2L,
            mirrorMask = Geometry.mirrorMask(1f, 1f, 1f),
            planarUvCacheKey = null,
            faces = nonPlanarFaces.mapIndexed { idx, face ->
                UploadedStudioPrimFace(
                    entity = 200 + idx,
                    gpuFace = "default-face-$idx",
                    faceIndex = face.faceIndex,
                    unprojectedFace = null,
                )
            },
        )

        // 1. Scale drag on planar prim (same mirrorMask) -> incremental UV update, no rebuilds, non-planar stays matrix-only.
        val scaledPlanar = planarObjInitial.copy(scale = Vec3(4f, 2f, 1f))
        val scaledNonPlanar = nonPlanarObjInitial.copy(scale = Vec3(2f, 2f, 2f))
        scene.putObject(scaledPlanar)
        scene.putObject(scaledNonPlanar)

        val updatedGpuFaces = LinkedHashMap<String, MeshFace>()
        val updatedEntityTransforms = LinkedHashMap<Int, FloatArray>()
        val rebuiltIds = ArrayList<Long>()

        val summary1 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> obj.position to obj.rotation },
            setEntityTransform = { entity, matrix -> updatedEntityTransforms[entity] = matrix },
            updateFaceVertices = { gpuFace, projected ->
                updatedGpuFaces[gpuFace] = projected
                true
            },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltIds.add(localId) },
        )

        assertEquals(1, summary1.planarUpdatedInPlaceCount)
        assertEquals(1, summary1.matrixOnlyCount)
        assertEquals(0, summary1.rebuiltPrimCount)
        assertTrue(rebuiltIds.isEmpty())
        assertEquals(planarUnprojected.size, updatedGpuFaces.size)
        planarUnprojected.forEachIndexed { idx, baseFace ->
            val expectedProjected = PlanarUvProjector.projectFace(baseFace, scaledPlanar.scale)
            val actualProjected = updatedGpuFaces["planar-face-$idx"]
            assertNotNull(actualProjected)
            for (i in expectedProjected.uvs.indices) {
                assertEquals(expectedProjected.uvs[i], actualProjected!!.uvs[i], 1e-6f)
            }
        }
        assertEquals(PlanarUvProjector.cacheKey(planarTextures, scaledPlanar.scale), uploaded[1L]!!.planarUvCacheKey)
        assertTrue(updatedEntityTransforms.containsKey(100))
        assertTrue(updatedEntityTransforms.containsKey(200))

        // 2. Vertex-count mismatch on planar prim falls back to rebuilding only that prim.
        val rescaledPlanar = scaledPlanar.copy(scale = Vec3(5f, 2f, 1f))
        scene.putObject(rescaledPlanar)
        val rebuiltOnMismatch = ArrayList<Long>()
        val summary2 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> obj.position to obj.rotation },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> false },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltOnMismatch.add(localId) },
        )
        assertEquals(1, summary2.rebuiltPrimCount)
        assertEquals(1, summary2.matrixOnlyCount)
        assertEquals(0, summary2.planarUpdatedInPlaceCount)
        assertEquals(listOf(1L), rebuiltOnMismatch)

        // 3. Sign flip on prim 2 (mirrorMask change) rebuilds ONLY prim 2 while prim 1 stays untouched.
        // Restore prim 1 scale to match its tracked cache key so prim 1 stays matrix-only.
        scene.putObject(scaledPlanar)
        scene.putObject(scaledNonPlanar.copy(scale = Vec3(-2f, 2f, 2f)))
        val rebuiltOnMirrorFlip = ArrayList<Long>()
        val uvUpdatesOnMirrorFlip = ArrayList<String>()
        val summary3 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> obj.position to obj.rotation },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { gpuFace, _ ->
                val _ = uvUpdatesOnMirrorFlip.add(gpuFace)
                true
            },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltOnMirrorFlip.add(localId) },
        )
        assertEquals(1, summary3.matrixOnlyCount)
        assertEquals(0, summary3.planarUpdatedInPlaceCount)
        assertEquals(1, summary3.rebuiltPrimCount)
        assertEquals(listOf(2L), rebuiltOnMirrorFlip)
        assertTrue(uvUpdatesOnMirrorFlip.isEmpty())
    }

    @Test
    fun canonicalFlexibleRotationKeyNormalizesAndCanonicalizesSign() {
        val flex = FlexibleParams(softness = 2, gravity = 1.0f, drag = 2.0f, wind = 0.5f, tension = 1.0f)
        assertNull(canonicalFlexibleRotationKey(flexible = null, worldRot = Quat.IDENTITY))

        val identityKey = canonicalFlexibleRotationKey(flex, Quat.IDENTITY)
        assertNotNull(identityKey)
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(0f, 0f, 0f, -1f)))
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(-0.0f, -0.0f, -0.0f, 1.0f)))
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(0f, 0f, 0f, 2.5f)))
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(0f, 0f, 0f, 0f)))
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(Float.NaN, 0f, 0f, 1f)))
        assertEquals(identityKey, canonicalFlexibleRotationKey(flex, Quat(Float.POSITIVE_INFINITY, 0f, 0f, 1f)))

        // Equivalent general quaternions q, -q, and unnormalized k*q / -k*q share one key.
        val q = Quat(0.5f, -0.5f, 0.5f, 0.5f)
        val negQ = Quat(-0.5f, 0.5f, -0.5f, -0.5f)
        val scaledQ = Quat(1.5f, -1.5f, 1.5f, 1.5f)
        val negScaledQ = Quat(-2.0f, 2.0f, -2.0f, -2.0f)
        val qKey = canonicalFlexibleRotationKey(flex, q)
        assertNotNull(qKey)
        assertEquals(qKey, canonicalFlexibleRotationKey(flex, negQ))
        assertEquals(qKey, canonicalFlexibleRotationKey(flex, scaledQ))
        assertEquals(qKey, canonicalFlexibleRotationKey(flex, negScaledQ))
        assertNotEquals(identityKey, qKey)

        // 180-degree rotations (w == 0f) canonicalize q and -q identically on each axis.
        assertEquals(
            canonicalFlexibleRotationKey(flex, Quat(1f, 0f, 0f, 0f)),
            canonicalFlexibleRotationKey(flex, Quat(-1f, 0f, 0f, 0f)),
        )
        assertEquals(
            canonicalFlexibleRotationKey(flex, Quat(0f, 1f, 0f, 0f)),
            canonicalFlexibleRotationKey(flex, Quat(0f, -1f, 0f, 0f)),
        )
        assertEquals(
            canonicalFlexibleRotationKey(flex, Quat(0f, 0f, 1f, 0f)),
            canonicalFlexibleRotationKey(flex, Quat(0f, 0f, -1f, 0f)),
        )
    }

    @Test
    fun classifyStudioPrimTransformSyncHandlesFlexibleRotationAndPlanarCombinations() {
        val flex = FlexibleParams(softness = 2, gravity = 1.0f)
        val rotA = Quat(0f, 0f, 0f, 1f)
        val rotANeg = Quat(0f, 0f, 0f, -1f)
        val halfSqrt2 = sqrt(0.5f)
        val rotB = Quat(halfSqrt2, 0f, 0f, halfSqrt2)
        val keyA = canonicalFlexibleRotationKey(flex, rotA)
        val keyANeg = canonicalFlexibleRotationKey(flex, rotANeg)
        val keyB = canonicalFlexibleRotationKey(flex, rotB)

        val planarTextures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            ),
            faces = emptyMap(),
        )
        val planarKey1 = PlanarUvProjector.cacheKey(planarTextures, Vec3(1f, 1f, 1f))
        val planarKey2 = PlanarUvProjector.cacheKey(planarTextures, Vec3(2f, 1f, 1f))

        // Flexible rotation unchanged (or negated -q) -> MATRIX_ONLY.
        assertEquals(
            StudioPrimSyncAction.MATRIX_ONLY,
            classifyStudioPrimTransformSync(
                currentMirrorMask = 0,
                currentPlanarKey = null,
                nextMirrorMask = 0,
                nextPlanarKey = null,
                currentFlexibleRotationKey = keyA,
                nextFlexibleRotationKey = keyANeg,
            ),
        )

        // Flexible rotation changed -> REBUILD_PRIM.
        assertEquals(
            StudioPrimSyncAction.REBUILD_PRIM,
            classifyStudioPrimTransformSync(
                currentMirrorMask = 0,
                currentPlanarKey = null,
                nextMirrorMask = 0,
                nextPlanarKey = null,
                currentFlexibleRotationKey = keyA,
                nextFlexibleRotationKey = keyB,
            ),
        )

        // Flexible + planar prim rotating -> REBUILD_PRIM takes precedence over in-place UV update.
        assertEquals(
            StudioPrimSyncAction.REBUILD_PRIM,
            classifyStudioPrimTransformSync(
                currentMirrorMask = 0,
                currentPlanarKey = planarKey1,
                nextMirrorMask = 0,
                nextPlanarKey = planarKey2,
                currentFlexibleRotationKey = keyA,
                nextFlexibleRotationKey = keyB,
            ),
        )

        // Flexible + planar prim scaling without rotating -> UPDATE_PLANAR_UVS_IN_PLACE.
        assertEquals(
            StudioPrimSyncAction.UPDATE_PLANAR_UVS_IN_PLACE,
            classifyStudioPrimTransformSync(
                currentMirrorMask = 0,
                currentPlanarKey = planarKey1,
                nextMirrorMask = 0,
                nextPlanarKey = planarKey2,
                currentFlexibleRotationKey = keyA,
                nextFlexibleRotationKey = keyANeg,
            ),
        )

        // Toggling flexible on/off -> REBUILD_PRIM.
        assertEquals(
            StudioPrimSyncAction.REBUILD_PRIM,
            classifyStudioPrimTransformSync(
                currentMirrorMask = 0,
                currentPlanarKey = null,
                nextMirrorMask = 0,
                nextPlanarKey = null,
                currentFlexibleRotationKey = null,
                nextFlexibleRotationKey = keyA,
            ),
        )
    }

    @Test
    fun syncUploadedStudioPrimsInPlaceRebuildsRotatedFlexiblePrimsAndPreservesFastPaths() {
        val flex = FlexibleParams(softness = 3, gravity = 1.5f, drag = 1.0f, wind = 0.0f, tension = 1.0f)
        val planarTextures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            ),
            faces = emptyMap(),
        )
        val defaultTextures = TextureEntry(
            default = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_DEFAULT,
            ),
            faces = emptyMap(),
        )

        val scene = SceneStore()
        val flexInitial = SimObject(
            localId = 1L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 2f),
            textures = defaultTextures,
            flexible = flex,
        )
        val rigidInitial = SimObject(
            localId = 2L,
            pcode = PCode.PRIM,
            position = Vec3(2f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            textures = defaultTextures,
            flexible = null,
        )
        val flexPlanarInitial = SimObject(
            localId = 3L,
            pcode = PCode.PRIM,
            position = Vec3(-2f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 2f),
            textures = planarTextures,
            flexible = flex,
        )
        scene.putObject(flexInitial)
        scene.putObject(rigidInitial)
        scene.putObject(flexPlanarInitial)

        fun uploadEntry(obj: SimObject, worldRot: Quat, entityBase: Int): UploadedStudioPrim<String> {
            val unprojected = buildOfflineStudioUnprojectedPrimFaces(obj, worldRot)
            val planarKey = PlanarUvProjector.cacheKey(obj.textures, obj.scale)
            return UploadedStudioPrim(
                localId = obj.localId,
                mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z),
                planarUvCacheKey = planarKey,
                faces = unprojected.mapIndexed { idx, face ->
                    UploadedStudioPrimFace(
                        entity = entityBase + idx,
                        gpuFace = "prim-${obj.localId}-face-$idx",
                        faceIndex = face.faceIndex,
                        unprojectedFace = if (planarKey != null) face else null,
                    )
                },
                flexibleRotationKey = canonicalFlexibleRotationKey(obj.flexible, worldRot),
            )
        }

        val uploaded = LinkedHashMap<Long, UploadedStudioPrim<String>>()
        uploaded[1L] = uploadEntry(flexInitial, Quat.IDENTITY, 100)
        uploaded[2L] = uploadEntry(rigidInitial, Quat.IDENTITY, 200)
        uploaded[3L] = uploadEntry(flexPlanarInitial, Quat.IDENTITY, 300)

        // 1. Translate + negate quaternion (-q) on flexible prim 1, translate rigid prim 2,
        // and scale flexible+planar prim 3 without rotating -> 0 rebuilds.
        val flexTranslated = flexInitial.copy(
            position = Vec3(1f, 2f, 3f),
            rotation = Quat(0f, 0f, 0f, -1f),
        )
        val rigidTranslated = rigidInitial.copy(position = Vec3(4f, 0f, 1f))
        val flexPlanarScaled = flexPlanarInitial.copy(scale = Vec3(2f, 1f, 2f))
        scene.putObject(flexTranslated)
        scene.putObject(rigidTranslated)
        scene.putObject(flexPlanarScaled)

        val rebuiltStep1 = ArrayList<Long>()
        val summary1 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> true },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltStep1.add(localId) },
        )
        assertEquals(2, summary1.matrixOnlyCount)
        assertEquals(1, summary1.planarUpdatedInPlaceCount)
        assertEquals(0, summary1.rebuiltPrimCount)
        assertTrue(rebuiltStep1.isEmpty())

        // 2. Rotate flexible prim 1 and rigid prim 2 -> ONLY flexible prim 1 rebuilds.
        val halfSqrt2 = sqrt(0.5f)
        val rotX90 = Quat(halfSqrt2, 0f, 0f, halfSqrt2)
        val rotY90 = Quat(0f, halfSqrt2, 0f, halfSqrt2)
        val flexRotated = flexTranslated.copy(rotation = rotX90)
        val rigidRotated = rigidTranslated.copy(rotation = rotY90)
        scene.putObject(flexRotated)
        scene.putObject(rigidRotated)

        val rebuiltStep2 = ArrayList<Long>()
        val summary2 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> true },
            rebuildSinglePrim = { localId, obj, _, worldRot ->
                val _ = rebuiltStep2.add(localId)
                uploaded[localId] = uploadEntry(obj, worldRot, 1000)
            },
        )
        assertEquals(2, summary2.matrixOnlyCount)
        assertEquals(0, summary2.planarUpdatedInPlaceCount)
        assertEquals(1, summary2.rebuiltPrimCount)
        assertEquals(listOf(1L), rebuiltStep2)
        assertEquals(canonicalFlexibleRotationKey(flex, rotX90), uploaded[1L]!!.flexibleRotationKey)

        // Subsequent sync with equivalent -rotX90 stays MATRIX_ONLY.
        scene.putObject(flexRotated.copy(rotation = Quat(-rotX90.x, -rotX90.y, -rotX90.z, -rotX90.w)))
        val rebuiltStep2b = ArrayList<Long>()
        val summary2b = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> true },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltStep2b.add(localId) },
        )
        assertEquals(3, summary2b.matrixOnlyCount)
        assertEquals(0, summary2b.rebuiltPrimCount)
        assertTrue(rebuiltStep2b.isEmpty())

        // 3. Rotate flexible + planar prim 3 -> REBUILD_PRIM (not in-place UV update) so both
        // rest-pose bend and planar UVs reflect the new orientation.
        val facesBefore = buildOfflineStudioPrimFaces(flexPlanarScaled, Quat.IDENTITY)
        val flexPlanarRotated = flexPlanarScaled.copy(rotation = rotY90)
        scene.putObject(flexPlanarRotated)
        val rebuiltStep3 = ArrayList<Long>()
        val uvUpdatesStep3 = ArrayList<String>()
        var rebuiltFacesAfter: List<MeshFace>? = null
        val summary3 = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { gpuFace, _ ->
                val _ = uvUpdatesStep3.add(gpuFace)
                true
            },
            rebuildSinglePrim = { localId, obj, _, worldRot ->
                val _ = rebuiltStep3.add(localId)
                rebuiltFacesAfter = buildOfflineStudioPrimFaces(obj, worldRot)
                uploaded[localId] = uploadEntry(obj, worldRot, 3000)
            },
        )
        assertEquals(2, summary3.matrixOnlyCount)
        assertEquals(0, summary3.planarUpdatedInPlaceCount)
        assertEquals(1, summary3.rebuiltPrimCount)
        assertEquals(listOf(3L), rebuiltStep3)
        assertTrue(uvUpdatesStep3.isEmpty())
        assertNotNull(rebuiltFacesAfter)
        val maxPosDelta = facesBefore.zip(rebuiltFacesAfter!!).maxOf { (before, after) ->
            before.positions.indices.maxOf { i -> abs(before.positions[i] - after.positions[i]) }
        }
        assertTrue("Expected rest-pose flexible bend to change after rotation, delta=$maxPosDelta", maxPosDelta > 1e-3f)
    }

    @Test
    fun syncUploadedStudioPrimsInPlaceRebuildsFlexibleLinksetChildrenOnParentRotation() {
        val flex = FlexibleParams(softness = 2, gravity = 1.0f)
        val scene = SceneStore()
        val root = SimObject(
            localId = 10L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val rigidChild = SimObject(
            localId = 11L,
            parentId = 10L,
            pcode = PCode.PRIM,
            position = Vec3(1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
        )
        val flexChild = SimObject(
            localId = 12L,
            parentId = 10L,
            pcode = PCode.PRIM,
            position = Vec3(-1f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.25f, 0.25f, 1.5f),
            flexible = flex,
        )
        scene.putObject(root)
        scene.putObject(rigidChild)
        scene.putObject(flexChild)

        val uploaded = LinkedHashMap<Long, UploadedStudioPrim<String>>()
        for (obj in listOf(root, rigidChild, flexChild)) {
            val (_, worldRot) = scene.worldTransform(obj) ?: (obj.position to obj.rotation)
            val faces = buildOfflineStudioUnprojectedPrimFaces(obj, worldRot)
            uploaded[obj.localId] = UploadedStudioPrim(
                localId = obj.localId,
                mirrorMask = Geometry.mirrorMask(obj.scale.x, obj.scale.y, obj.scale.z),
                planarUvCacheKey = null,
                faces = faces.mapIndexed { idx, face ->
                    UploadedStudioPrimFace(
                        entity = obj.localId.toInt() * 100 + idx,
                        gpuFace = "linkset-${obj.localId}-$idx",
                        faceIndex = face.faceIndex,
                        unprojectedFace = null,
                    )
                },
                flexibleRotationKey = canonicalFlexibleRotationKey(obj.flexible, worldRot),
            )
        }

        // 1. Translating the linkset root leaves all prims on MATRIX_ONLY.
        val translatedRoot = root.copy(position = Vec3(3f, 4f, 1f))
        scene.putObject(translatedRoot)
        val rebuiltOnTranslate = ArrayList<Long>()
        val translateSummary = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> true },
            rebuildSinglePrim = { localId, _, _, _ -> val _ = rebuiltOnTranslate.add(localId) },
        )
        assertEquals(3, translateSummary.matrixOnlyCount)
        assertEquals(0, translateSummary.rebuiltPrimCount)
        assertTrue(rebuiltOnTranslate.isEmpty())

        // 2. Rotating the linkset root rebuilds ONLY the flexible child while rigid root & sibling
        // stay on MATRIX_ONLY.
        val halfSqrt2 = sqrt(0.5f)
        val rootRotY90 = Quat(0f, halfSqrt2, 0f, halfSqrt2)
        scene.putObject(translatedRoot.copy(rotation = rootRotY90))
        val rebuiltOnRotate = ArrayList<Long>()
        var rebuiltChildRot: Quat? = null
        val rotateSummary = syncUploadedStudioPrimsInPlace(
            uploadedPrimsByLocalId = uploaded,
            getObject = scene::get,
            worldTransformOf = { obj -> scene.worldTransform(obj) ?: (obj.position to obj.rotation) },
            setEntityTransform = { _, _ -> },
            updateFaceVertices = { _, _ -> true },
            rebuildSinglePrim = { localId, _, _, worldRot ->
                val _ = rebuiltOnRotate.add(localId)
                rebuiltChildRot = worldRot
            },
        )
        assertEquals(2, rotateSummary.matrixOnlyCount)
        assertEquals(0, rotateSummary.planarUpdatedInPlaceCount)
        assertEquals(1, rotateSummary.rebuiltPrimCount)
        assertEquals(listOf(12L), rebuiltOnRotate)
        assertEquals(
            canonicalFlexibleRotationKey(flex, rootRotY90),
            canonicalFlexibleRotationKey(flex, rebuiltChildRot!!),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverDiscardsInFlightResultsAndSuppressesCallbackOnClearAll() = runTest {
        val matId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val grid = GridCacheKey.sanitize("grid-alpha")
        val cacheDir = Files.createTempDirectory("build-studio-clearall-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val _ = cacheManager.switchGrid(grid)
            cacheManager.gltfAssets.put(
                "mat_$matId",
                app.linkpoint.core.llsd.LlsdBinary.encode(
                    mapOf(
                        "version" to "1.0",
                        "type" to GltfMaterial.ASSET_TYPE,
                        "data" to GltfMaterial(metallicFactor = 0.6f).toGltfJson(),
                    ),
                ),
            )
            val decodedMesh = LlMesh.Decoded(
                lod = "high_lod",
                faces = PrimVolume.build(PrimParams()).faces,
                hasSkin = false,
            )
            val decodedSculpt = J2kImage(
                width = 4,
                height = 4,
                components = 3,
                data = ByteArray(4 * 4 * 3) { 96.toByte() },
            )
            val dispatcher = StandardTestDispatcher(testScheduler)
            lateinit var resolver: BuildStudioAsyncAssetResolver
            var clearOnMeshDecode = true
            resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1, 2, 3) else null },
                projectSculptBytesProvider = { id -> if (id == sculptId) byteArrayOf(4, 5, 6) else null },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                meshDecoder = { _, _, _ ->
                    if (clearOnMeshDecode) {
                        clearOnMeshDecode = false
                        resolver.clearAll()
                    }
                    decodedMesh
                },
                sculptDecoder = { _, _ -> decodedSculpt },
            )
            val objects = listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(matId),
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = sculptId, type = 1),
                ),
            )
            var callbackCalls = 0
            val job = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { callbackCalls++ },
            )
            assertNotNull(job)
            advanceUntilIdle()

            assertEquals(0, callbackCalls)
            assertNull(resolver.peekBaseMaterial(matId))
            assertNull(resolver.peekMesh(meshId))
            assertNull(resolver.peekSculpt(sculptId))

            // Also verify callback is suppressed when clearAll() runs after IO decode but before mainDispatcher runs.
            var callbackCallsOnMainRace = 0
            lateinit var raceResolver: BuildStudioAsyncAssetResolver
            val clearingMainDispatcher = object : CoroutineDispatcher() {
                override fun dispatch(context: CoroutineContext, block: Runnable) {
                    dispatcher.dispatch(context) {
                        raceResolver.clearAll()
                        block.run()
                    }
                }
            }
            raceResolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1, 2, 3) else null },
                effectiveGridKeyProvider = { grid },
                ioDispatcher = dispatcher,
                mainDispatcher = clearingMainDispatcher,
                meshDecoder = { _, _, _ -> decodedMesh },
            )
            val raceJob = raceResolver.scheduleResolution(
                scope = this,
                objects = listOf(
                    SimObject(
                        localId = 4L,
                        pcode = PCode.PRIM,
                        sculpt = SculptInfo(assetId = meshId, type = 5),
                    ),
                ),
                onResolved = { callbackCallsOnMainRace++ },
            )
            assertNotNull(raceJob)
            advanceUntilIdle()
            assertEquals(0, callbackCallsOnMainRace)
            assertNull(raceResolver.peekMesh(meshId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverDiscardsInFlightResultsOnGridSwitchAndResolvesNewGrid() = runTest {
        val matId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val gridA = GridCacheKey.sanitize("grid-a")
        val gridB = GridCacheKey.sanitize("grid-b")
        val cacheDir = Files.createTempDirectory("build-studio-grid-switch-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            fun gltfAssetEnvelope(metallicFactor: Float): ByteArray = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to GltfMaterial(metallicFactor = metallicFactor).toGltfJson(),
                ),
            )
            val _ = cacheManager.switchGrid(gridA)
            cacheManager.gltfAssets.put("mat_$matId", gltfAssetEnvelope(0.15f))
            cacheManager.meshesAssets.put("mesh_$meshId", byteArrayOf(1))
            cacheManager.textures.put("tex_$sculptId", byteArrayOf(10))
            val _ = cacheManager.switchGrid(gridB)
            cacheManager.gltfAssets.put("mat_$matId", gltfAssetEnvelope(0.85f))
            cacheManager.meshesAssets.put("mesh_$meshId", byteArrayOf(2))
            cacheManager.textures.put("tex_$sculptId", byteArrayOf(20))

            val meshA = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
            val meshB = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
            val sculptA = J2kImage(width = 4, height = 4, components = 3, data = ByteArray(4 * 4 * 3) { 32.toByte() })
            val sculptB = J2kImage(width = 4, height = 4, components = 3, data = ByteArray(4 * 4 * 3) { 220.toByte() })

            var activeGrid = gridA
            var switchGridOnFirstParse = true
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { activeGrid },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                materialParser = { bytes ->
                    if (switchGridOnFirstParse) {
                        switchGridOnFirstParse = false
                        activeGrid = gridB
                    }
                    GltfMaterial.parseAsset(bytes)
                },
                meshDecoder = { bytes, _, _ -> if (bytes.firstOrNull() == 1.toByte()) meshA else meshB },
                sculptDecoder = { bytes, _ -> if (bytes.firstOrNull() == 10.toByte()) sculptA else sculptB },
            )
            val objects = listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(matId),
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = sculptId, type = 1),
                ),
            )

            var firstCallbacks = 0
            val jobA = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { firstCallbacks++ },
            )
            assertNotNull(jobA)
            advanceUntilIdle()

            // Grid switched from gridA to gridB while jobA was in flight: stale gridA data must not be cached.
            assertEquals(0, firstCallbacks)
            assertNull(resolver.peekBaseMaterial(matId))
            assertNull(resolver.peekMesh(meshId))
            assertNull(resolver.peekSculpt(sculptId))

            // Follow-up resolution on gridB resolves and caches gridB assets.
            var summaryB: BuildStudioResolvedAssetsSummary? = null
            val jobB = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { summaryB = it },
            )
            assertNotNull(jobB)
            advanceUntilIdle()

            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                summaryB,
            )
            assertEquals(0.85f, resolver.peekBaseMaterial(matId)?.metallicFactor)
            assertSame(meshB, resolver.peekMesh(meshId))
            assertSame(sculptB, resolver.peekSculpt(sculptId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverReleasesUnfinishedAttemptsOnCancellationForRetry() = runTest {
        val matId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val decodedMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )
        val decodedSculpt = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 140.toByte() },
        )
        val dispatcher = StandardTestDispatcher(testScheduler)
        val objects = listOf(
            SimObject(
                localId = 1L,
                pcode = PCode.PRIM,
                materialIds = listOf(matId),
                sculpt = SculptInfo(assetId = meshId, type = 5),
            ),
            SimObject(
                localId = 2L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = sculptId, type = 1),
            ),
        )

        // 1. Cancelled before IO body starts: all unfinished IDs are released for retry.
        val resolver1 = BuildStudioAsyncAssetResolver(
            projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1) else null },
            projectSculptBytesProvider = { id -> if (id == sculptId) byteArrayOf(2) else null },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            meshDecoder = { _, _, _ -> decodedMesh },
            sculptDecoder = { _, _ -> decodedSculpt },
        )
        var firstCallback = 0
        val cancelledBeforeStart = resolver1.scheduleResolution(
            scope = this,
            objects = objects,
            onResolved = { firstCallback++ },
        )
        assertNotNull(cancelledBeforeStart)
        cancelledBeforeStart!!.cancel()
        advanceUntilIdle()
        assertEquals(0, firstCallback)
        assertNull(resolver1.peekMesh(meshId))
        assertNull(resolver1.peekSculpt(sculptId))

        var retrySummary1: BuildStudioResolvedAssetsSummary? = null
        val retryJob1 = resolver1.scheduleResolution(
            scope = this,
            objects = objects,
            onResolved = { retrySummary1 = it },
        )
        assertNotNull(retryJob1)
        advanceUntilIdle()
        assertEquals(
            BuildStudioResolvedAssetsSummary(materialsResolved = 0, meshesResolved = 1, sculptsResolved = 1),
            retrySummary1,
        )
        assertSame(decodedMesh, resolver1.peekMesh(meshId))
        assertSame(decodedSculpt, resolver1.peekSculpt(sculptId))

        // 2. Cancelled mid-batch (throws CancellationException during mesh decode): unfinished mesh & sculpt retry.
        var throwCancelOnce = true
        val resolver2 = BuildStudioAsyncAssetResolver(
            projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1) else null },
            projectSculptBytesProvider = { id -> if (id == sculptId) byteArrayOf(2) else null },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            meshDecoder = { _, _, _ ->
                if (throwCancelOnce) {
                    throwCancelOnce = false
                    throw CancellationException("superseded mid-decode")
                }
                decodedMesh
            },
            sculptDecoder = { _, _ -> decodedSculpt },
        )
        var midCancelCallback = 0
        val midCancelJob = resolver2.scheduleResolution(
            scope = this,
            objects = objects,
            onResolved = { midCancelCallback++ },
        )
        assertNotNull(midCancelJob)
        advanceUntilIdle()
        assertEquals(0, midCancelCallback)
        assertNull(resolver2.peekMesh(meshId))
        assertNull(resolver2.peekSculpt(sculptId))

        var retrySummary2: BuildStudioResolvedAssetsSummary? = null
        val retryJob2 = resolver2.scheduleResolution(
            scope = this,
            objects = objects,
            onResolved = { retrySummary2 = it },
        )
        assertNotNull(retryJob2)
        advanceUntilIdle()
        assertEquals(
            BuildStudioResolvedAssetsSummary(materialsResolved = 0, meshesResolved = 1, sculptsResolved = 1),
            retrySummary2,
        )
        assertSame(decodedMesh, resolver2.peekMesh(meshId))
        assertSame(decodedSculpt, resolver2.peekSculpt(sculptId))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun replaceBuildStudioAssetResolutionJobCancelsPriorJobOnlyOnNonNullReplacement() = runTest {
        val meshId1 = UUID.randomUUID()
        val meshId2 = UUID.randomUUID()
        val mesh1 = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val mesh2 = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val resolver = BuildStudioAsyncAssetResolver(
            projectMeshBytesProvider = { id ->
                when (id) {
                    meshId1 -> byteArrayOf(1)
                    meshId2 -> byteArrayOf(2)
                    else -> null
                }
            },
            ioDispatcher = dispatcher,
            mainDispatcher = dispatcher,
            meshDecoder = { bytes, _, _ -> if (bytes.firstOrNull() == 1.toByte()) mesh1 else mesh2 },
        )
        val obj1 = SimObject(localId = 1L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = meshId1, type = 5))
        val obj2 = SimObject(localId = 2L, pcode = PCode.PRIM, sculpt = SculptInfo(assetId = meshId2, type = 5))

        var activeJob: Job? = null
        val job1 = resolver.scheduleResolution(scope = this, objects = listOf(obj1), onResolved = {})
        assertNotNull(job1)
        activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = job1)
        assertSame(job1, activeJob)

        // Rapid re-schedule with no new pending assets returns null and must keep job1 running.
        val noopJob = resolver.scheduleResolution(scope = this, objects = listOf(obj1), onResolved = {})
        assertNull(noopJob)
        activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = noopJob)
        assertSame(job1, activeJob)
        assertFalse(job1!!.isCancelled)

        // Overlapping schedule with new pending asset cancels prior job1 and tracks job2.
        val job2 = resolver.scheduleResolution(scope = this, objects = listOf(obj1, obj2), onResolved = {})
        assertNotNull(job2)
        activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = job2)
        assertSame(job2, activeJob)
        assertTrue(job1.isCancelled)

        advanceUntilIdle()
        assertSame(mesh2, resolver.peekMesh(meshId2))
        assertNull(resolver.peekMesh(meshId1))

        // Unfinished meshId1 from cancelled job1 was released from attemptedMeshes and resolves on retry.
        val job3 = resolver.scheduleResolution(scope = this, objects = listOf(obj1, obj2), onResolved = {})
        assertNotNull(job3)
        activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = job3)
        assertSame(job3, activeJob)
        advanceUntilIdle()
        assertSame(mesh1, resolver.peekMesh(meshId1))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverClearMissesSupersedesPriorJobWithoutWipingReplacementAttempts() = runTest {
        val matId = UUID.randomUUID()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val decodedMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )
        val decodedSculpt = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 128.toByte() },
        )
        val cacheDir = Files.createTempDirectory("build-studio-clear-misses-gen-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val grid = GridCacheKey.DEFAULT
            val _ = cacheManager.switchGrid(grid)
            val matEnvelope = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to GltfMaterial(metallicFactor = 0.6f).toGltfJson(),
                ),
            )
            cacheManager.gltfAssets.put("mat_$matId", matEnvelope)

            var materialParseCount = 0
            var meshDecodeCount = 0
            var sculptDecodeCount = 0
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id -> if (id == meshId) byteArrayOf(1) else null },
                projectSculptBytesProvider = { id -> if (id == sculptId) byteArrayOf(2) else null },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                materialParser = { bytes ->
                    materialParseCount++
                    GltfMaterial.parseAsset(bytes)
                },
                meshDecoder = { _, _, _ ->
                    meshDecodeCount++
                    decodedMesh
                },
                sculptDecoder = { _, _ ->
                    sculptDecodeCount++
                    decodedSculpt
                },
            )
            val objects = listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(matId),
                    sculpt = SculptInfo(assetId = meshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = sculptId, type = 1),
                ),
            )

            var firstCallbacks = 0
            val job1 = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { firstCallbacks++ },
            )
            assertNotNull(job1)
            var activeJob: Job? = replaceBuildStudioAssetResolutionJob(previousJob = null, nextJob = job1)

            // markSceneGeometryDirty calls clearMisses(), schedules a replacement job, then cancels job1.
            resolver.clearMisses()
            var secondCallbacks = 0
            var secondSummary: BuildStudioResolvedAssetsSummary? = null
            val job2 = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = {
                    secondCallbacks++
                    secondSummary = it
                },
            )
            assertNotNull(job2)
            activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = job2)
            assertSame(job2, activeJob)
            assertTrue(job1!!.isCancelled)

            // Cancelling job1 must not strip job2's active attempt IDs, so a subsequent schedule is a no-op.
            val followupJob = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = {},
            )
            assertNull(followupJob)
            activeJob = replaceBuildStudioAssetResolutionJob(previousJob = activeJob, nextJob = followupJob)
            assertSame(job2, activeJob)
            assertFalse(job2!!.isCancelled)

            advanceUntilIdle()
            assertEquals(0, firstCallbacks)
            assertEquals(1, secondCallbacks)
            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                secondSummary,
            )
            assertEquals(1, materialParseCount)
            assertEquals(1, meshDecodeCount)
            assertEquals(1, sculptDecodeCount)
            assertEquals(0.6f, resolver.peekBaseMaterial(matId)?.metallicFactor)
            assertSame(decodedMesh, resolver.peekMesh(meshId))
            assertSame(decodedSculpt, resolver.peekSculpt(sculptId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverClearMissesPreservesResolvedAssetsWhileRetryingMisses() = runTest {
        val resolvedMatId = UUID.randomUUID()
        val missingMatId = UUID.randomUUID()
        val resolvedMeshId = UUID.randomUUID()
        val missingMeshId = UUID.randomUUID()
        val resolvedSculptId = UUID.randomUUID()
        val missingSculptId = UUID.randomUUID()

        val resolvedMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )
        val retriedMesh = LlMesh.Decoded(
            lod = "high_lod",
            faces = PrimVolume.build(PrimParams()).faces,
            hasSkin = false,
        )
        val resolvedSculpt = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 64.toByte() },
        )
        val retriedSculpt = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 192.toByte() },
        )

        val cacheDir = Files.createTempDirectory("build-studio-clear-misses-cache-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val grid = GridCacheKey.DEFAULT
            val _ = cacheManager.switchGrid(grid)
            fun gltfEnvelope(metallicFactor: Float): ByteArray = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to GltfMaterial(metallicFactor = metallicFactor).toGltfJson(),
                ),
            )
            cacheManager.gltfAssets.put("mat_$resolvedMatId", gltfEnvelope(0.25f))

            var includePreviouslyMissing = false
            var materialParseCount = 0
            var meshDecodeCount = 0
            var sculptDecodeCount = 0
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id ->
                    when {
                        id == resolvedMeshId -> byteArrayOf(1)
                        id == missingMeshId && includePreviouslyMissing -> byteArrayOf(2)
                        else -> null
                    }
                },
                projectSculptBytesProvider = { id ->
                    when {
                        id == resolvedSculptId -> byteArrayOf(10)
                        id == missingSculptId && includePreviouslyMissing -> byteArrayOf(20)
                        else -> null
                    }
                },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                materialParser = { bytes ->
                    materialParseCount++
                    GltfMaterial.parseAsset(bytes)
                },
                meshDecoder = { bytes, _, _ ->
                    meshDecodeCount++
                    if (bytes.firstOrNull() == 1.toByte()) resolvedMesh else retriedMesh
                },
                sculptDecoder = { bytes, _ ->
                    sculptDecodeCount++
                    if (bytes.firstOrNull() == 10.toByte()) resolvedSculpt else retriedSculpt
                },
            )
            val objects = listOf(
                SimObject(
                    localId = 1L,
                    pcode = PCode.PRIM,
                    materialIds = listOf(resolvedMatId, missingMatId),
                    sculpt = SculptInfo(assetId = resolvedMeshId, type = 5),
                ),
                SimObject(
                    localId = 2L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = missingMeshId, type = 5),
                ),
                SimObject(
                    localId = 3L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = resolvedSculptId, type = 1),
                ),
                SimObject(
                    localId = 4L,
                    pcode = PCode.PRIM,
                    sculpt = SculptInfo(assetId = missingSculptId, type = 1),
                ),
            )

            var initialSummary: BuildStudioResolvedAssetsSummary? = null
            val initialJob = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { initialSummary = it },
            )
            assertNotNull(initialJob)
            advanceUntilIdle()
            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                initialSummary,
            )
            assertEquals(0.25f, resolver.peekBaseMaterial(resolvedMatId)?.metallicFactor)
            assertSame(resolvedMesh, resolver.peekMesh(resolvedMeshId))
            assertSame(resolvedSculpt, resolver.peekSculpt(resolvedSculptId))
            assertNull(resolver.peekBaseMaterial(missingMatId))
            assertNull(resolver.peekMesh(missingMeshId))
            assertNull(resolver.peekSculpt(missingSculptId))

            // Before clearMisses, previously missed assets remain suppressed.
            includePreviouslyMissing = true
            cacheManager.gltfAssets.put("mat_$missingMatId", gltfEnvelope(0.75f))
            assertNull(resolver.scheduleResolution(scope = this, objects = objects, onResolved = {}))

            // clearMisses preserves resolved caches while allowing prior misses to retry.
            resolver.clearMisses()
            assertEquals(0.25f, resolver.peekBaseMaterial(resolvedMatId)?.metallicFactor)
            assertSame(resolvedMesh, resolver.peekMesh(resolvedMeshId))
            assertSame(resolvedSculpt, resolver.peekSculpt(resolvedSculptId))

            var retrySummary: BuildStudioResolvedAssetsSummary? = null
            val retryJob = resolver.scheduleResolution(
                scope = this,
                objects = objects,
                onResolved = { retrySummary = it },
            )
            assertNotNull(retryJob)
            advanceUntilIdle()
            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                retrySummary,
            )
            assertEquals(2, materialParseCount)
            assertEquals(2, meshDecodeCount)
            assertEquals(2, sculptDecodeCount)
            assertEquals(0.25f, resolver.peekBaseMaterial(resolvedMatId)?.metallicFactor)
            assertEquals(0.75f, resolver.peekBaseMaterial(missingMatId)?.metallicFactor)
            assertSame(resolvedMesh, resolver.peekMesh(resolvedMeshId))
            assertSame(retriedMesh, resolver.peekMesh(missingMeshId))
            assertSame(resolvedSculpt, resolver.peekSculpt(resolvedSculptId))
            assertSame(retriedSculpt, resolver.peekSculpt(missingSculptId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun offlineBuildStudioSessionClearCachesEvictsSculptFacesFromSharedPool() {
        val sculptId = UUID.randomUUID()
        val sculptImageA = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 40.toByte() },
        )
        val sculptImageB = J2kImage(
            width = 4,
            height = 4,
            components = 3,
            data = ByteArray(4 * 4 * 3) { 215.toByte() },
        )
        var activeSculpt: J2kImage? = sculptImageA
        val session = OfflineBuildStudioSession(
            localSculptResolver = { id -> if (id == sculptId) activeSculpt else null },
        )
        val sculptPrim = SimObject(
            localId = 500L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            sculpt = SculptInfo(assetId = sculptId, type = 1),
        )
        session.scene.putObject(sculptPrim)

        val facesA = session.pickingSupport.cpuFacesForPick(sculptPrim, 3f)
        assertNotNull(facesA)
        val firstVertexXA = facesA!!.single().positions[0]

        // Switch away (resolver now returns null) and clear session caches: sharedPool must be evicted too.
        activeSculpt = null
        session.clearCaches()
        assertNull(session.pickingSupport.cpuFacesForPick(sculptPrim, 3f))

        // New grid provides a different sculpt image under the same UUID: picking must rebuild from sculptImageB.
        activeSculpt = sculptImageB
        val facesB = session.pickingSupport.cpuFacesForPick(sculptPrim, 3f)
        assertNotNull(facesB)
        assertNotEquals(firstVertexXA, facesB!!.single().positions[0], 1e-4f)
    }

    @Test
    fun pickGroundPlaneAtPixelsUsesStageAnchorElevationForGroundElevatedSkyboxEmptyAndExplicitOverride() {
        // 1. Ground-level scene (prim bottom at z = 0m).
        val groundSession = OfflineBuildStudioSession()
        groundSession.scene.putObject(
            SimObject(
                localId = 100L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0.5f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                params = PrimParams(),
            ),
        )
        val groundCamera = BuildStudioCameraState(
            yawDeg = 45f,
            pitchDeg = 24f,
            distanceMeters = 4.5f,
            target = Vec3(0f, 0f, 0.5f),
        )
        val groundHit = groundSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 600f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = groundCamera,
        )
        assertNotNull(groundHit)
        assertEquals(0f, groundHit!!.z, 1e-4f)

        // 2. Elevated region scene (prim at z = 25m, scale.z = 0.5m -> floorOrigin.z = 24.75m).
        val elevatedSession = OfflineBuildStudioSession()
        elevatedSession.scene.putObject(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )
        val elevatedCamera = BuildStudioCameraState(
            yawDeg = 45f,
            pitchDeg = 24f,
            distanceMeters = 4.5f,
            target = Vec3(128f, 128f, 25f),
        )
        val expectedElevatedZ = resolveBuildStudioStageAnchor(
            scene = elevatedSession.scene,
            cameraTarget = elevatedCamera.target,
        ).floorOrigin.z
        val elevatedHit = elevatedSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 600f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = elevatedCamera,
        )
        assertNotNull(elevatedHit)
        assertEquals(expectedElevatedZ, elevatedHit!!.z, 1e-4f)

        // Explicit groundZ override intersects the requested elevation instead of the stage anchor.
        val overrideHit = elevatedSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 600f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = elevatedCamera,
            groundZ = 20f,
        )
        assertNotNull(overrideHit)
        assertEquals(20f, overrideHit!!.z, 1e-4f)

        // 3. High-altitude skybox scene (prim at z = 2500m, scale.z = 2m -> floorOrigin.z = 2499m).
        val skyboxSession = OfflineBuildStudioSession()
        skyboxSession.scene.putObject(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(40f, 210f, 2500f),
                rotation = Quat.IDENTITY,
                scale = Vec3(4f, 4f, 2f),
                params = PrimParams(),
            ),
        )
        val skyboxCamera = BuildStudioCameraState(
            yawDeg = 45f,
            pitchDeg = 30f,
            distanceMeters = 8f,
            target = Vec3(40f, 210f, 2500f),
        )
        val expectedSkyboxZ = resolveBuildStudioStageAnchor(
            scene = skyboxSession.scene,
            cameraTarget = skyboxCamera.target,
        ).floorOrigin.z
        val skyboxHit = skyboxSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 600f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = skyboxCamera,
        )
        assertNotNull(skyboxHit)
        assertEquals(expectedSkyboxZ, skyboxHit!!.z, 1e-3f)

        // 160m horizon limit is still enforced when targeting a distant explicit plane.
        val beyondHorizonHit = skyboxSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 600f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = skyboxCamera,
            groundZ = 0f,
        )
        assertNull(beyondHorizonHit)

        // Above-horizon ray from a camera above the floor pointing upward returns null.
        val shallowCamera = BuildStudioCameraState(
            yawDeg = 45f,
            pitchDeg = 5f,
            distanceMeters = 8f,
            target = Vec3(40f, 210f, 2500f),
        )
        val aboveHorizonMiss = skyboxSession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 0f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = shallowCamera,
        )
        assertNull(aboveHorizonMiss)

        // 4. Empty scene falls back to camera target height from resolveBuildStudioStageAnchor.
        val emptySession = OfflineBuildStudioSession()
        val emptyCamera = BuildStudioCameraState(
            yawDeg = 45f,
            pitchDeg = 30f,
            distanceMeters = 6f,
            target = Vec3(128f, 128f, 42f),
        )
        val expectedEmptyZ = resolveBuildStudioStageAnchor(
            scene = emptySession.scene,
            cameraTarget = emptyCamera.target,
        ).floorOrigin.z
        val emptyHit = emptySession.pickGroundPlaneAtPixels(
            xPx = 500f,
            yPx = 500f,
            viewportWidth = 1000,
            viewportHeight = 1000,
            cameraState = emptyCamera,
        )
        assertNotNull(emptyHit)
        assertEquals(expectedEmptyZ, emptyHit!!.z, 1e-4f)
    }

    @Test
    fun drainDirtyPrimGeometryRebuildsReclaimsMaterialsOnceAndMarksStageAnchorDirty() {
        val emptyDirty = LinkedHashSet<Long>()
        val emptyEvents = ArrayList<String>()
        var stageAnchorDirty = false
        var reclaimCalls = 0

        OfflineBuildStudioRenderer.drainDirtyPrimGeometryRebuilds(
            dirtyPrimGeometryIds = emptyDirty,
            rebuildSinglePrim = { id -> val _ = emptyEvents.add("rebuild:$id") },
            reclaimRetiredMaterials = {
                reclaimCalls++
                val _ = emptyEvents.add("reclaim")
            },
            markStageAnchorDirty = {
                stageAnchorDirty = true
                val _ = emptyEvents.add("stageAnchorDirty")
            },
        )

        assertTrue(emptyEvents.isEmpty())
        assertEquals(0, reclaimCalls)
        assertFalse(stageAnchorDirty)

        // Multi-prim batch including a deleted prim still drains the queue, rebuilds each prim,
        // reclaims retired materials once for the batch, and marks stageAnchorDirty = true.
        val dirtyBatch = linkedSetOf(101L, 102L, 999L)
        val events = ArrayList<String>()
        OfflineBuildStudioRenderer.drainDirtyPrimGeometryRebuilds(
            dirtyPrimGeometryIds = dirtyBatch,
            rebuildSinglePrim = { id ->
                assertTrue("dirtyPrimGeometryIds should be drained before rebuilds", dirtyBatch.isEmpty())
                val _ = events.add("rebuild:$id")
            },
            reclaimRetiredMaterials = {
                reclaimCalls++
                val _ = events.add("reclaim")
            },
            markStageAnchorDirty = {
                stageAnchorDirty = true
                val _ = events.add("stageAnchorDirty")
            },
        )

        assertTrue(dirtyBatch.isEmpty())
        assertEquals(1, reclaimCalls)
        assertTrue(stageAnchorDirty)
        assertEquals(
            listOf("rebuild:101", "rebuild:102", "rebuild:999", "reclaim", "stageAnchorDirty"),
            events,
        )
    }

    @Test
    fun trimCoordinatorEvictsAuxiliaryGpuTexturesOnlyAfterFlushBeforeReclaimAndFlagsReload() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)

        // Note: main texture controller has 0 resident textures; only auxiliary split PBR textures exist.
        var flushSucceeds = false
        var auxiliaryCount = 2
        val events = ArrayList<String>()
        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() {
                val _ = events.add("cancelLoad")
            }

            override fun clearSceneGeometry() {
                val _ = events.add("clearScene")
            }

            override fun flushAndWait(reason: String): Boolean {
                val _ = events.add("flush:$flushSucceeds")
                return flushSucceeds
            }

            override fun onBeforeDestroyTexture(texture: String) {
                val _ = events.add("unbind:$texture")
            }

            override fun destroyTexture(texture: String) {
                val _ = events.add("destroy:$texture")
            }

            override fun evictAuxiliaryGpuTextures(): Int {
                val _ = events.add("evictAuxiliary")
                val count = auxiliaryCount
                auxiliaryCount = 0
                return count
            }

            override fun trimMaterials(aggressive: Boolean) {
                val _ = events.add("trimMaterials")
            }

            override fun reclaimRetiredMaterials() {
                val _ = events.add("reclaimRetired")
            }

            override fun clearStagingPool() {
                val _ = events.add("clearStagingPool")
            }

            override fun clearSessionCaches() {
                val _ = events.add("clearSessionCaches")
            }

            override fun markSceneGeometryDirty() {
                val _ = events.add("markSceneDirty")
            }

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) {
                val _ = events.add("requestFrame")
            }
        }

        // 1. Normal trim flush timeout must NEVER invoke evictAuxiliaryGpuTextures().
        val timedOutTrim = coordinator.executeNormalTrim(host = host)
        assertFalse(timedOutTrim.completed)
        assertEquals(0, timedOutTrim.evictedTextures)
        assertEquals(2, auxiliaryCount)
        assertFalse("evictAuxiliary" in events)
        assertFalse(coordinator.texturesEvictedByTrim)

        // 2. Geometry-only GPU cache flush must NEVER invoke flushAndWait or evictAuxiliaryGpuTextures().
        events.clear()
        val geomOnlyFlush = coordinator.executeGpuCacheFlush(
            flushTextures = false,
            flushGeometry = true,
            host = host,
        )
        assertTrue(geomOnlyFlush.completed)
        assertEquals(0, geomOnlyFlush.evictedTextures)
        assertEquals(2, auxiliaryCount)
        assertFalse("evictAuxiliary" in events)
        assertFalse(events.any { it.startsWith("flush:") })

        // Reset reload flag before testing normal trim with auxiliary textures only.
        coordinator.onTexturesUploaded()
        assertFalse(coordinator.texturesEvictedByTrim)

        // 3. Normal trim with confirmed flushAndWait evicts auxiliary textures after flush and before reclaim,
        //    includes their count in BuildStudioTrimResult.evictedTextures, and sets texturesEvictedByTrim.
        events.clear()
        flushSucceeds = true
        val normalTrim = coordinator.executeNormalTrim(host = host)
        assertTrue(normalTrim.completed)
        assertEquals(2, normalTrim.evictedTextures)
        assertEquals(0, auxiliaryCount)
        assertTrue(coordinator.texturesEvictedByTrim)
        val flushIdx = events.indexOf("flush:true")
        val evictAuxIdx = events.indexOf("evictAuxiliary")
        val reclaimIdx = events.indexOf("reclaimRetired")
        assertTrue("evictAuxiliary must run after flush", flushIdx in 0 until evictAuxIdx)
        assertTrue("evictAuxiliary must run before reclaimRetired", evictAuxIdx in 0 until reclaimIdx)

        // 4. GPU cache flush with flushTextures=true timeout must NOT evict auxiliary textures;
        //    retry with confirmed flushAndWait evicts auxiliary textures before reclaim and counts them.
        events.clear()
        auxiliaryCount = 3
        flushSucceeds = false
        val timedOutGpuFlush = coordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = true,
            host = host,
        )
        assertFalse(timedOutGpuFlush.completed)
        assertEquals(0, timedOutGpuFlush.evictedTextures)
        assertEquals(3, auxiliaryCount)
        assertFalse("evictAuxiliary" in events)

        events.clear()
        flushSucceeds = true
        val completedGpuFlush = coordinator.executeGpuCacheFlush(
            flushTextures = true,
            flushGeometry = true,
            host = host,
        )
        assertTrue(completedGpuFlush.completed)
        assertEquals(3, completedGpuFlush.evictedTextures)
        assertEquals(0, auxiliaryCount)
        val gpuFlushIdx = events.indexOf("flush:true")
        val gpuEvictAuxIdx = events.indexOf("evictAuxiliary")
        val gpuReclaimIdx = events.indexOf("reclaimRetired")
        assertTrue(gpuFlushIdx in 0 until gpuEvictAuxIdx)
        assertTrue(gpuEvictAuxIdx in 0 until gpuReclaimIdx)
    }

    @Test
    fun tierTransitionCleanupClearsSplitPbrCachesBeforeReclaimingRetiredMaterials() {
        val downgradeEvents = ArrayList<String>()
        applyBuildStudioTierTransitionCleanup(
            evictedTextures = 0,
            coreLitSwapped = false,
            nextExtendedPbrEnabled = false,
            clearSplitExtendedPbr = {
                val _ = downgradeEvents.add("clearSplitPbr")
                2
            },
            reclaimRetiredMaterials = {
                val _ = downgradeEvents.add("reclaimRetired")
            },
            scheduleExtendedPbrAttachment = {
                val _ = downgradeEvents.add("scheduleAttachment")
            },
        )
        assertEquals(listOf("clearSplitPbr", "reclaimRetired"), downgradeEvents)

        // When extended PBR disables with 0 split textures and 0 main evictions, reclaim is skipped.
        val emptyDowngradeEvents = ArrayList<String>()
        applyBuildStudioTierTransitionCleanup(
            evictedTextures = 0,
            coreLitSwapped = false,
            nextExtendedPbrEnabled = false,
            clearSplitExtendedPbr = {
                val _ = emptyDowngradeEvents.add("clearSplitPbr")
                0
            },
            reclaimRetiredMaterials = {
                val _ = emptyDowngradeEvents.add("reclaimRetired")
            },
            scheduleExtendedPbrAttachment = {
                val _ = emptyDowngradeEvents.add("scheduleAttachment")
            },
        )
        assertEquals(listOf("clearSplitPbr"), emptyDowngradeEvents)

        // When extended PBR stays enabled, split PBR caches are preserved and optional attachment schedules.
        val upgradeEvents = ArrayList<String>()
        applyBuildStudioTierTransitionCleanup(
            evictedTextures = 1,
            coreLitSwapped = false,
            nextExtendedPbrEnabled = true,
            clearSplitExtendedPbr = {
                val _ = upgradeEvents.add("clearSplitPbr")
                1
            },
            reclaimRetiredMaterials = {
                val _ = upgradeEvents.add("reclaimRetired")
            },
            scheduleExtendedPbrAttachment = {
                val _ = upgradeEvents.add("scheduleAttachment")
            },
        )
        assertEquals(listOf("reclaimRetired", "scheduleAttachment"), upgradeEvents)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun splitExtendedPbrPackSchedulerCoalescesConcurrentRequestsAndSkipsMidPackRemovedKeys() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scheduler = BuildStudioSplitExtendedPbrPackScheduler<String, String>(mainDispatcher = dispatcher)

        val ccKey1 = SplitClearcoatKey(
            clearcoatTextureId = UUID.randomUUID(),
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = UUID.randomUUID(),
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val ccKeyRemovedMidPack = SplitClearcoatKey(
            clearcoatTextureId = UUID.randomUUID(),
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = UUID.randomUUID(),
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )
        val sheenKey2 = SplitSheenKey(
            sheenColorTextureId = UUID.randomUUID(),
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = UUID.randomUUID(),
            sheenRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )

        var activeClearcoat = linkedSetOf(ccKey1, ccKeyRemovedMidPack)
        var activeSheen = linkedSetOf<SplitSheenKey>()
        val attemptedClearcoat = LinkedHashSet<SplitClearcoatKey>()
        val attemptedSheen = LinkedHashSet<SplitSheenKey>()
        val uploadedClearcoat = LinkedHashMap<SplitClearcoatKey, String>()
        val uploadedSheen = LinkedHashMap<SplitSheenKey, String>()
        var uploadedAnyCalls = 0

        val pass1Gate = CompletableDeferred<Unit>()
        val passHistory = ArrayList<Pair<List<SplitClearcoatKey>, List<SplitSheenKey>>>()

        fun scheduleNow() {
            scheduler.schedule(
                scope = this,
                gridKey = { "grid-a" },
                isDestroyed = { false },
                isExtendedPbrEnabled = { true },
                collectActiveKeys = {
                    val keys = BuildStudioSplitExtendedPbrKeys(
                        clearcoatKeys = activeClearcoat.toSet(),
                        sheenKeys = activeSheen.toSet(),
                    )
                    val _ = attemptedClearcoat.retainAll(keys.clearcoatKeys)
                    val _ = attemptedSheen.retainAll(keys.sheenKeys)
                    keys
                },
                isClearcoatMissing = { it !in attemptedClearcoat && it !in uploadedClearcoat },
                isSheenMissing = { it !in attemptedSheen && it !in uploadedSheen },
                packWork = { missingCc, missingSh, _ ->
                    val _ = passHistory.add(missingCc to missingSh)
                    if (passHistory.size == 1) {
                        pass1Gate.await()
                    }
                    BuildStudioSplitExtendedPbrPackBatch(
                        packedClearcoat = missingCc.associateWith { "cc-${it.clearcoatTextureId}" },
                        packedSheen = missingSh.associateWith { "sh-${it.sheenColorTextureId}" },
                    )
                },
                onClearcoatAttempted = { val _ = attemptedClearcoat.add(it) },
                onSheenAttempted = { val _ = attemptedSheen.add(it) },
                uploadClearcoat = { key, value ->
                    uploadedClearcoat[key] = value
                    true
                },
                uploadSheen = { key, value ->
                    uploadedSheen[key] = value
                    true
                },
                onUploadedAny = { uploadedAnyCalls++ },
            )
        }

        // Launch pass 1 with ccKey1 and ccKeyRemovedMidPack.
        scheduleNow()
        testScheduler.runCurrent()
        assertTrue(scheduler.isActive)
        assertEquals(1, passHistory.size)

        // Rapid edits during active pass 1: remove ccKeyRemovedMidPack, add sheenKey2, and call schedule twice.
        val _ = activeClearcoat.remove(ccKeyRemovedMidPack)
        val _ = activeSheen.add(sheenKey2)
        scheduleNow()
        scheduleNow()
        assertTrue(scheduler.hasPendingReschedule)
        assertEquals(1, passHistory.size)

        // Release pass 1 -> ccKey1 uploads, ccKeyRemovedMidPack is skipped, and one coalesced pass 2 packs sheenKey2.
        pass1Gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(scheduler.isActive)
        assertFalse(scheduler.hasPendingReschedule)
        assertEquals(2, passHistory.size)
        assertEquals(listOf(ccKey1, ccKeyRemovedMidPack) to emptyList<SplitSheenKey>(), passHistory[0])
        assertEquals(emptyList<SplitClearcoatKey>() to listOf(sheenKey2), passHistory[1])
        assertTrue(ccKey1 in uploadedClearcoat)
        assertFalse("Key removed mid-pack must not upload", ccKeyRemovedMidPack in uploadedClearcoat)
        assertFalse("Key removed mid-pack must not be marked attempted", ccKeyRemovedMidPack in attemptedClearcoat)
        assertTrue(sheenKey2 in uploadedSheen)
        assertEquals(2, uploadedAnyCalls)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun splitExtendedPbrPackSchedulerDiscardsStaleResultsOnGenerationBumpGridChangeOrDisabledExtendedPbr() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scheduler = BuildStudioSplitExtendedPbrPackScheduler<String, String>(mainDispatcher = dispatcher)

        val keyA = SplitClearcoatKey(
            clearcoatTextureId = UUID.randomUUID(),
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = UUID.randomUUID(),
            clearcoatRoughnessTransform = TextureTransform(),
            targetMaxDimension = 256,
        )

        var gridKey = "grid-1"
        var extendedPbrEnabled = true
        val uploaded = LinkedHashMap<SplitClearcoatKey, String>()
        val attempted = LinkedHashSet<SplitClearcoatKey>()
        var uploadNotifyCount = 0
        var gate = CompletableDeferred<Unit>()
        var packCalls = 0

        fun scheduleNow() {
            scheduler.schedule(
                scope = this,
                gridKey = { gridKey },
                isDestroyed = { false },
                isExtendedPbrEnabled = { extendedPbrEnabled },
                collectActiveKeys = {
                    BuildStudioSplitExtendedPbrKeys(clearcoatKeys = setOf(keyA))
                },
                isClearcoatMissing = { it !in attempted && it !in uploaded },
                isSheenMissing = { false },
                packWork = { missingCc, _, _ ->
                    packCalls++
                    gate.await()
                    BuildStudioSplitExtendedPbrPackBatch(
                        packedClearcoat = missingCc.associateWith { "packed-$packCalls" },
                    )
                },
                onClearcoatAttempted = { val _ = attempted.add(it) },
                onSheenAttempted = {},
                uploadClearcoat = { key, value ->
                    uploaded[key] = value
                    true
                },
                uploadSheen = { _, _ -> false },
                onUploadedAny = { uploadNotifyCount++ },
            )
        }

        // Case 1: Invalidate (simulating trim / GPU flush) while pack is in flight bumps generation and discards output.
        val gen0 = scheduler.currentGeneration
        scheduleNow()
        testScheduler.runCurrent()
        assertTrue(scheduler.isActive)
        scheduler.invalidate()
        assertEquals(gen0 + 1L, scheduler.currentGeneration)
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(uploaded.isEmpty())
        assertTrue(attempted.isEmpty())
        assertEquals(0, uploadNotifyCount)

        // Case 2: Extended PBR disabled mid-pack discards output and does not upload or reschedule.
        gate = CompletableDeferred()
        scheduleNow()
        testScheduler.runCurrent()
        assertTrue(scheduler.isActive)
        extendedPbrEnabled = false
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(uploaded.isEmpty())
        assertTrue(attempted.isEmpty())
        assertEquals(0, uploadNotifyCount)

        // Case 3: Grid change while pack is in flight bumps generation, discards old-grid output, and packs for new grid.
        extendedPbrEnabled = true
        gate = CompletableDeferred()
        val genBeforeGrid = scheduler.currentGeneration
        scheduleNow()
        testScheduler.runCurrent()
        assertTrue(scheduler.isActive)
        val packCallForOldGrid = packCalls
        gridKey = "grid-2"
        val oldGate = gate
        gate = CompletableDeferred()
        scheduleNow()
        assertEquals(genBeforeGrid + 1L, scheduler.currentGeneration)
        oldGate.complete(Unit)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("packed-${packCallForOldGrid + 1}", uploaded[keyA])
        assertEquals(1, uploadNotifyCount)
    }

    @Test
    fun uploadStudioPrimFacesConsolidatesStaticPrimsAndKeepsPerFaceForFlexiPrims() {
        val boxFaces = PrimVolume.build(PrimParams()).faces
        assertTrue("Expected multi-face prim box", boxFaces.size >= 6)

        var consolidatedCalls = 0
        var perFaceCalls = 0
        val staticUploaded = uploadStudioPrimFaces(
            meshFaces = boxFaces,
            isFlexible = false,
            uploadConsolidated = { faces ->
                consolidatedCalls++
                val plan = Geometry.computeConsolidatedLayout(
                    vertexCounts = IntArray(faces.size) { faces[it].vertexCount },
                    indexCounts = IntArray(faces.size) { faces[it].indices.size },
                )
                List(faces.size) { idx ->
                    faces[idx].faceIndex to plan.faceIndexOffsets[idx]
                }
            },
            uploadPerFace = { face ->
                perFaceCalls++
                face.faceIndex to 0
            },
        )
        assertEquals(1, consolidatedCalls)
        assertEquals(0, perFaceCalls)
        assertEquals(boxFaces.size, staticUploaded.size)
        assertEquals(0, staticUploaded[0].second)
        assertTrue("Subsequent consolidated faces must have non-zero index offsets", staticUploaded[1].second > 0)

        var flexConsolidatedCalls = 0
        var flexPerFaceCalls = 0
        val flexUploaded = uploadStudioPrimFaces(
            meshFaces = boxFaces,
            isFlexible = true,
            uploadConsolidated = { faces ->
                flexConsolidatedCalls++
                faces.map { it.faceIndex to 0 }
            },
            uploadPerFace = { face ->
                flexPerFaceCalls++
                face.faceIndex to 0
            },
        )
        assertEquals(0, flexConsolidatedCalls)
        assertEquals(boxFaces.size, flexPerFaceCalls)
        assertEquals(boxFaces.size, flexUploaded.size)

        // Consolidated multi-face buffers must refuse in-place offset-0 vertex mutation so sync falls back to rebuild.
        assertFalse(canUpdateStudioFaceVerticesInPlace(hasSharedBuffer = true))
        assertTrue(canUpdateStudioFaceVerticesInPlace(hasSharedBuffer = false))

        // Ref-counted shared buffer handle destroys shared buffers exactly once when the last face retires.
        var destroyCalls = 0
        val handle = SharedGpuBufferHandle(initialRefCount = boxFaces.size) { destroyCalls++ }
        repeat(boxFaces.size - 1) {
            assertFalse(handle.release())
            assertEquals(0, destroyCalls)
        }
        assertTrue(handle.release())
        assertEquals(1, destroyCalls)
        assertFalse(handle.release())
        assertEquals(1, destroyCalls)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverPrunesUnreferencedAssetsOnSceneEditAndReloadsOnUndo() = runTest {
        val keptMatId = UUID.randomUUID()
        val droppedMatId = UUID.randomUUID()
        val keptMeshId = UUID.randomUUID()
        val droppedMeshId = UUID.randomUUID()
        val keptSculptId = UUID.randomUUID()
        val droppedSculptId = UUID.randomUUID()

        val keptMesh = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val droppedMesh = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val keptSculpt = J2kImage(width = 4, height = 4, components = 3, data = ByteArray(4 * 4 * 3) { 64 })
        val droppedSculpt = J2kImage(width = 4, height = 4, components = 3, data = ByteArray(4 * 4 * 3) { 128.toByte() })

        val cacheDir = Files.createTempDirectory("build-studio-prune-unreferenced-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val grid = GridCacheKey.DEFAULT
            val _ = cacheManager.switchGrid(grid)
            fun gltfEnvelope(metallic: Float): ByteArray = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to GltfMaterial(metallicFactor = metallic).toGltfJson(),
                ),
            )
            cacheManager.gltfAssets.put("mat_$keptMatId", gltfEnvelope(0.2f))
            cacheManager.gltfAssets.put("mat_$droppedMatId", gltfEnvelope(0.8f))

            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id ->
                    when (id) {
                        keptMeshId -> byteArrayOf(1)
                        droppedMeshId -> byteArrayOf(2)
                        else -> null
                    }
                },
                projectSculptBytesProvider = { id ->
                    when (id) {
                        keptSculptId -> byteArrayOf(10)
                        droppedSculptId -> byteArrayOf(20)
                        else -> null
                    }
                },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                meshDecoder = { bytes, _, _ -> if (bytes.first() == 1.toByte()) keptMesh else droppedMesh },
                sculptDecoder = { bytes, _ -> if (bytes.first() == 10.toByte()) keptSculpt else droppedSculpt },
            )

            val keptMeshPrim = SimObject(
                localId = 1L,
                pcode = PCode.PRIM,
                materialIds = listOf(keptMatId),
                sculpt = SculptInfo(assetId = keptMeshId, type = 5),
            )
            val droppedMeshPrim = SimObject(
                localId = 2L,
                pcode = PCode.PRIM,
                materialIds = listOf(droppedMatId),
                sculpt = SculptInfo(assetId = droppedMeshId, type = 5),
            )
            val keptSculptPrim = SimObject(
                localId = 3L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = keptSculptId, type = 1),
            )
            val droppedSculptPrim = SimObject(
                localId = 4L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = droppedSculptId, type = 1),
            )

            val allPrims = listOf(keptMeshPrim, droppedMeshPrim, keptSculptPrim, droppedSculptPrim)
            assertNotNull(resolver.scheduleResolution(scope = this, objects = allPrims, onResolved = {}))
            advanceUntilIdle()
            assertEquals(2, resolver.residentMaterialCount)
            assertEquals(2, resolver.residentMeshCount)
            assertEquals(2, resolver.residentSculptCount)

            // Scene edit deletes droppedMeshPrim and droppedSculptPrim.
            resolver.pruneUnreferenced(listOf(keptMeshPrim, keptSculptPrim))

            assertEquals(1, resolver.residentMaterialCount)
            assertEquals(1, resolver.residentMeshCount)
            assertEquals(1, resolver.residentSculptCount)
            assertEquals(MeshFetcher.estimateDecodedMeshBytes(keptMesh), resolver.residentMeshBytes)
            assertEquals(keptSculpt.data.size.toLong(), resolver.residentSculptBytes)
            assertNotNull(resolver.peekBaseMaterial(keptMatId))
            assertSame(keptMesh, resolver.peekMesh(keptMeshId))
            assertSame(keptSculpt, resolver.peekSculpt(keptSculptId))
            assertNull(resolver.peekBaseMaterial(droppedMatId))
            assertNull(resolver.peekMesh(droppedMeshId))
            assertNull(resolver.peekSculpt(droppedSculptId))

            // Undo re-adds dropped prims: cleared attempt sets allow clean re-resolution.
            var undoSummary: BuildStudioResolvedAssetsSummary? = null
            assertNotNull(
                resolver.scheduleResolution(
                    scope = this,
                    objects = allPrims,
                    onResolved = { undoSummary = it },
                ),
            )
            advanceUntilIdle()
            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                undoSummary,
            )
            assertEquals(0.8f, resolver.peekBaseMaterial(droppedMatId)?.metallicFactor)
            assertSame(droppedMesh, resolver.peekMesh(droppedMeshId))
            assertSame(droppedSculpt, resolver.peekSculpt(droppedSculptId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun asyncAssetResolverEnforceBudgetTrimsOnTierDowngradePrioritizingActivePrims() = runTest {
        val highPrioMeshId = UUID.randomUUID()
        val lowPrioMeshId = UUID.randomUUID()
        val unreferencedMeshId = UUID.randomUUID()
        val highPrioMatId = UUID.randomUUID()
        val lowPrioMatId = UUID.randomUUID()
        val highPrioSculptId = UUID.randomUUID()
        val lowPrioSculptId = UUID.randomUUID()

        val highPrioMesh = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val lowPrioMesh = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val unreferencedMesh = LlMesh.Decoded(lod = "high_lod", faces = PrimVolume.build(PrimParams()).faces, hasSkin = false)
        val singleMeshBytes = MeshFetcher.estimateDecodedMeshBytes(highPrioMesh)

        val highPrioSculpt = J2kImage(width = 8, height = 8, components = 3, data = ByteArray(8 * 8 * 3) { 11 })
        val lowPrioSculpt = J2kImage(width = 8, height = 8, components = 3, data = ByteArray(8 * 8 * 3) { 22 })

        val cacheDir = Files.createTempDirectory("build-studio-tier-downgrade-test").toFile()
        try {
            val cacheManager = AssetCacheManager(cacheDir)
            val grid = GridCacheKey.DEFAULT
            val _ = cacheManager.switchGrid(grid)
            fun gltfEnvelope(metallic: Float): ByteArray = app.linkpoint.core.llsd.LlsdBinary.encode(
                mapOf(
                    "version" to "1.0",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to GltfMaterial(metallicFactor = metallic).toGltfJson(),
                ),
            )
            cacheManager.gltfAssets.put("mat_$highPrioMatId", gltfEnvelope(0.1f))
            cacheManager.gltfAssets.put("mat_$lowPrioMatId", gltfEnvelope(0.9f))

            var activeTier = DeviceTier.STANDARD
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = BuildStudioAsyncAssetResolver(
                projectMeshBytesProvider = { id ->
                    when (id) {
                        highPrioMeshId -> byteArrayOf(1)
                        lowPrioMeshId -> byteArrayOf(2)
                        unreferencedMeshId -> byteArrayOf(3)
                        else -> null
                    }
                },
                projectSculptBytesProvider = { id ->
                    when (id) {
                        highPrioSculptId -> byteArrayOf(10)
                        lowPrioSculptId -> byteArrayOf(20)
                        else -> null
                    }
                },
                assetCacheManager = cacheManager,
                effectiveGridKeyProvider = { grid },
                deviceTierProvider = { activeTier },
                ioDispatcher = dispatcher,
                mainDispatcher = dispatcher,
                meshDecoder = { bytes, _, _ ->
                    when (bytes.first().toInt()) {
                        1 -> highPrioMesh
                        2 -> lowPrioMesh
                        else -> unreferencedMesh
                    }
                },
                sculptDecoder = { bytes, _ ->
                    if (bytes.first() == 10.toByte()) highPrioSculpt else lowPrioSculpt
                },
                cacheBudgetProvider = { tier ->
                    if (tier == DeviceTier.CONSTRAINED) {
                        BuildStudioAssetCacheBudget(
                            maxMaterialEntries = 1,
                            maxMaterialBytes = 1024L,
                            maxMeshEntries = 2,
                            maxMeshBytes = singleMeshBytes,
                            maxSculptEntries = 1,
                            maxSculptBytes = highPrioSculpt.data.size.toLong(),
                        )
                    } else {
                        BuildStudioAssetCacheBudget(
                            maxMaterialEntries = 8,
                            maxMaterialBytes = 64L * 1024L,
                            maxMeshEntries = 8,
                            maxMeshBytes = singleMeshBytes * 8L,
                            maxSculptEntries = 8,
                            maxSculptBytes = highPrioSculpt.data.size.toLong() * 8L,
                        )
                    }
                },
            )

            val highPrioPrim = SimObject(
                localId = 1L,
                pcode = PCode.PRIM,
                materialIds = listOf(highPrioMatId),
                sculpt = SculptInfo(assetId = highPrioMeshId, type = 5),
            )
            val lowPrioPrim = SimObject(
                localId = 2L,
                pcode = PCode.PRIM,
                materialIds = listOf(lowPrioMatId),
                sculpt = SculptInfo(assetId = lowPrioMeshId, type = 5),
            )
            val unreferencedPrim = SimObject(
                localId = 3L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = unreferencedMeshId, type = 5),
            )
            val highPrioSculptPrim = SimObject(
                localId = 4L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = highPrioSculptId, type = 1),
            )
            val lowPrioSculptPrim = SimObject(
                localId = 5L,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(assetId = lowPrioSculptId, type = 1),
            )

            val initialObjects = listOf(highPrioPrim, lowPrioPrim, unreferencedPrim, highPrioSculptPrim, lowPrioSculptPrim)
            assertNotNull(resolver.scheduleResolution(scope = this, objects = initialObjects, onResolved = {}))
            advanceUntilIdle()
            assertEquals(2, resolver.residentMaterialCount)
            assertEquals(3, resolver.residentMeshCount)
            assertEquals(2, resolver.residentSculptCount)

            // Runtime downgrade to CONSTRAINED: keep high-priority prims, evict unreferenced and low-priority first.
            activeTier = DeviceTier.CONSTRAINED
            resolver.enforceBudget(
                deviceTier = DeviceTier.CONSTRAINED,
                prioritizedObjects = listOf(highPrioPrim, highPrioSculptPrim, lowPrioPrim, lowPrioSculptPrim),
            )

            assertEquals(1, resolver.residentMaterialCount)
            assertEquals(0.1f, resolver.peekBaseMaterial(highPrioMatId)?.metallicFactor)
            assertNull(resolver.peekBaseMaterial(lowPrioMatId))

            assertEquals(1, resolver.residentMeshCount)
            assertEquals(singleMeshBytes, resolver.residentMeshBytes)
            assertSame(highPrioMesh, resolver.peekMesh(highPrioMeshId))
            assertNull(resolver.peekMesh(unreferencedMeshId))
            assertNull(resolver.peekMesh(lowPrioMeshId))

            assertEquals(1, resolver.residentSculptCount)
            assertEquals(highPrioSculpt.data.size.toLong(), resolver.residentSculptBytes)
            assertSame(highPrioSculpt, resolver.peekSculpt(highPrioSculptId))
            assertNull(resolver.peekSculpt(lowPrioSculptId))

            // Upgrading back to STANDARD allows previously evicted assets to re-resolve cleanly.
            activeTier = DeviceTier.STANDARD
            var reloadSummary: BuildStudioResolvedAssetsSummary? = null
            assertNotNull(
                resolver.scheduleResolution(
                    scope = this,
                    objects = listOf(lowPrioPrim, lowPrioSculptPrim),
                    onResolved = { reloadSummary = it },
                ),
            )
            advanceUntilIdle()
            assertEquals(
                BuildStudioResolvedAssetsSummary(materialsResolved = 1, meshesResolved = 1, sculptsResolved = 1),
                reloadSummary,
            )
            assertEquals(0.9f, resolver.peekBaseMaterial(lowPrioMatId)?.metallicFactor)
            assertSame(lowPrioMesh, resolver.peekMesh(lowPrioMeshId))
            assertSame(lowPrioSculpt, resolver.peekSculpt(lowPrioSculptId))
        } finally {
            val _ = cacheDir.deleteRecursively()
        }
    }
}
