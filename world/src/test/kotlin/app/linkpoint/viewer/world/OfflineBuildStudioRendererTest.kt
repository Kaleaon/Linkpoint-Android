package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentEngineArenaBudget
import app.linkpoint.core.scene.FilamentEngineWorkload
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.GizmoAxis
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.GizmoCoordFrame
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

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
            destroySceneResources = { sceneDestroyed = true },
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
}
