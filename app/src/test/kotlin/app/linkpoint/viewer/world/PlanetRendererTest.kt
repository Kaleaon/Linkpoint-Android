package app.linkpoint.viewer.world

import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetMesh
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.Quatd
import app.linkpoint.core.worlds.Vec3d
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Unit tests for [PlanetRenderer]'s backend selection, View quality defaults,
 * lighting configuration, and cubesphere backface-culling winding invariants.
 */
class PlanetRendererTest {

    private fun vkVersion(major: Int, minor: Int, patch: Int = 0): Int = (major shl 22) or (minor shl 12) or patch

    private fun vulkanCapability(
        major: Int,
        minor: Int,
        patch: Int = 0,
        hardwareLevel: Int = 1,
        sdkInt: Int = 33,
        gpuRenderer: String = "Adreno (TM) 740",
        deviceModel: String = "Pixel 8",
        board: String = "shiba",
    ): VulkanCapabilityInfo = VulkanCapabilityInfo(
        supported = major > 0,
        versionRaw = if (major > 0) vkVersion(major, minor, patch) else 0,
        major = major,
        minor = minor,
        patch = patch,
        hardwareLevel = hardwareLevel,
        sdkInt = sdkInt,
        gpuRenderer = gpuRenderer,
        deviceModel = deviceModel,
        board = board,
    )

    @Test
    fun `resolvePlanetFilamentApi selects Vulkan on eligible devices and falls back to OpenGL ES otherwise`() {
        val eligible = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 34)
        assertEquals(FilamentBackendApi.VULKAN, resolvePlanetFilamentApi(eligible))

        val vk10 = vulkanCapability(major = 1, minor = 0, hardwareLevel = 1, sdkInt = 34)
        assertEquals(FilamentBackendApi.OPENGL_ES, resolvePlanetFilamentApi(vk10))

        val denylisted = vulkanCapability(major = 1, minor = 3, gpuRenderer = "SwiftShader Device (Subzero)")
        assertEquals(FilamentBackendApi.OPENGL_ES, resolvePlanetFilamentApi(denylisted))
    }

    @Test
    fun `PlanetRendererConfig aligns DynamicResolution and sun lighting with WorldRenderer`() {
        val resProfile = PlanetRendererConfig.resolveDynamicResolutionProfile()
        assertTrue(resProfile.enabled)
        assertTrue(resProfile.minScale in 0.5f..resProfile.maxScale)
        assertTrue(resProfile.maxScale <= 1.0f)

        val sunDir = PlanetRendererConfig.SUN_DIRECTION
        val sunLen = sqrt(sunDir[0] * sunDir[0] + sunDir[1] * sunDir[1] + sunDir[2] * sunDir[2])
        assertEquals(1.0f, sunLen, 1e-4f)
        assertEquals(3.0f, PlanetRendererConfig.SUN_INTENSITY, 0f)
        assertEquals(3, PlanetRendererConfig.AMBIENT_SH.size)
    }

    @Test
    fun `PlanetMesh triangles are outward-wound CCW for backface culling`() {
        val session = LocalWorldSession(
            params = PlanetParams(name = "Test", seed = 42L, radius = 100.0),
            displayName = "Tester",
        )
        val mesh = PlanetMesh.generate(session, resolution = 8)
        assertTrue(mesh.indices.isNotEmpty())
        assertEquals(0, mesh.indices.size % 3)

        var i = 0
        while (i < mesh.indices.size) {
            val i0 = mesh.indices[i] * 3
            val i1 = mesh.indices[i + 1] * 3
            val i2 = mesh.indices[i + 2] * 3

            val ax = mesh.positions[i0].toDouble()
            val ay = mesh.positions[i0 + 1].toDouble()
            val az = mesh.positions[i0 + 2].toDouble()
            val e1x = mesh.positions[i1] - ax
            val e1y = mesh.positions[i1 + 1] - ay
            val e1z = mesh.positions[i1 + 2] - az
            val e2x = mesh.positions[i2] - ax
            val e2y = mesh.positions[i2 + 1] - ay
            val e2z = mesh.positions[i2 + 2] - az

            val cx = e1y * e2z - e1z * e2y
            val cy = e1z * e2x - e1x * e2z
            val cz = e1x * e2y - e1y * e2x

            val centroidX = (ax + mesh.positions[i1] + mesh.positions[i2]) / 3.0
            val centroidY = (ay + mesh.positions[i1 + 1] + mesh.positions[i2 + 1]) / 3.0
            val centroidZ = (az + mesh.positions[i1 + 2] + mesh.positions[i2 + 2]) / 3.0
            val outwardDot = cx * centroidX + cy * centroidY + cz * centroidZ
            assertTrue("Triangle at index $i must wind outward CCW (dot=$outwardDot)", outwardDot > 0.0)
            i += 3
        }
    }

    @Test
    fun `resolvePlanetFilamentApi honors user backend and Filament API preferences`() {
        val eligible = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 34)

        assertEquals(
            FilamentBackendApi.OPENGL_ES,
            resolvePlanetFilamentApi(
                vulkanCapability = eligible,
                requestedBackend = RenderEngineBackend.FILAMENT,
                filamentApiPreference = FilamentGraphicsApi.OPENGL_ES,
            ),
        )
        assertEquals(
            FilamentBackendApi.VULKAN,
            resolvePlanetFilamentApi(
                vulkanCapability = eligible,
                requestedBackend = RenderEngineBackend.FILAMENT,
                filamentApiPreference = FilamentGraphicsApi.VULKAN,
            ),
        )
        val glesStatus = resolvePlanetBackendStatus(
            vulkanCapability = eligible,
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            filamentApiPreference = FilamentGraphicsApi.VULKAN,
        )
        assertEquals(RenderEngineBackend.OPENGL_ES, glesStatus.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, glesStatus.activeFilamentApi)
        assertFalse(glesStatus.fallbackOccurred)
    }

    @Test
    fun `PlanetRendererConfig scales mesh density and View quality for Low, Low-Mid, Mid-Ultra, and Battery Saver`() {
        val low = PlanetRenderSettings.fromPreset(GraphicsPreset.LOW)
        val lowMid = PlanetRenderSettings.fromPreset(GraphicsPreset.LOW_MID)
        val mid = PlanetRenderSettings.fromPreset(GraphicsPreset.MID)
        val high = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH)
        val ultra = PlanetRenderSettings.fromPreset(GraphicsPreset.ULTRA)
        val batterySaverUltra = PlanetRenderSettings.fromPreset(GraphicsPreset.ULTRA, batterySaverEnabled = true)

        assertEquals(PlanetMeshResolution(terrain = 24, sea = 16), PlanetRendererConfig.resolveMeshResolution(low))
        assertEquals(PlanetMeshResolution(terrain = 36, sea = 24), PlanetRendererConfig.resolveMeshResolution(lowMid))
        assertEquals(PlanetMeshResolution(terrain = 48, sea = 32), PlanetRendererConfig.resolveMeshResolution(mid))
        assertEquals(PlanetMeshResolution(terrain = 48, sea = 32), PlanetRendererConfig.resolveMeshResolution(high))
        assertEquals(PlanetMeshResolution(terrain = 48, sea = 32), PlanetRendererConfig.resolveMeshResolution(ultra))
        assertEquals(
            PlanetMeshResolution(terrain = 24, sea = 16),
            PlanetRendererConfig.resolveMeshResolution(batterySaverUltra),
        )

        // Battery Saver caps dynamic resolution to 50%..72%, lightweight upscaling, and disables temporal dithering & TAA.
        val saverRes = PlanetRendererConfig.resolveDynamicResolutionProfile(batterySaverUltra)
        assertTrue(saverRes.enabled)
        assertEquals(0.50f, saverRes.minScale, 1e-4f)
        assertEquals(0.72f, saverRes.maxScale, 1e-4f)
        assertFalse(saverRes.highQualityUpscaling)

        val saverColor = PlanetRendererConfig.resolveColorGradingOutputProfile(batterySaverUltra)
        assertFalse(saverColor.temporalDitheringEnabled)

        val saverPost = PlanetRendererConfig.resolveQualityPostOptions(batterySaverUltra)
        assertFalse(saverPost.taaEnabled)
        assertEquals(1, saverPost.msaaSampleCount)

        // Thermal throttling also engages 50%..72% resolution cap and disables temporal dithering.
        val thermalRes = PlanetRendererConfig.resolveDynamicResolutionProfile(
            settings = high,
            thermalTier = ThermalHeadroomTier.THROTTLED,
        )
        assertTrue(thermalRes.enabled)
        assertEquals(0.50f, thermalRes.minScale, 1e-4f)
        assertEquals(0.72f, thermalRes.maxScale, 1e-4f)
        assertFalse(thermalRes.highQualityUpscaling)
        assertFalse(
            PlanetRendererConfig.resolveColorGradingOutputProfile(
                settings = high,
                thermalThrottling = true,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            ).temporalDitheringEnabled,
        )

        // Mid and Ultra without Battery Saver / thermal pressure preserve full quality & configured AA.
        val midRes = PlanetRendererConfig.resolveDynamicResolutionProfile(mid)
        assertTrue(midRes.enabled)
        assertEquals(0.70f, midRes.minScale, 1e-4f)
        assertEquals(1.0f, midRes.maxScale, 1e-4f)
        assertTrue(midRes.highQualityUpscaling)
        assertTrue(PlanetRendererConfig.resolveColorGradingOutputProfile(mid).temporalDitheringEnabled)
        assertTrue(PlanetRendererConfig.resolveQualityPostOptions(mid).fxaaEnabled)

        val ultraRes = PlanetRendererConfig.resolveDynamicResolutionProfile(ultra)
        assertFalse(ultraRes.enabled)
        assertTrue(PlanetRendererConfig.resolveQualityPostOptions(ultra).taaEnabled)
        assertTrue(PlanetRendererConfig.resolveColorGradingOutputProfile(ultra).temporalDitheringEnabled)
    }

    @Test
    fun `PlanetMeshLoader honors scaled terrain and sea resolutions`() = runBlocking {
        val session = LocalWorldSession(PlanetParams(seed = 19L), "Tester")
        val lowRes = PlanetRendererConfig.resolveMeshResolution(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW))
        val meshes = PlanetMeshLoader.generateMeshes(
            session = session,
            terrainResolution = lowRes.terrain,
            seaResolution = lowRes.sea,
        )
        assertEquals(6 * (24 + 1) * (24 + 1), meshes.terrain.vertexCount)
        assertEquals(6 * (16 + 1) * (16 + 1), meshes.sea.vertexCount)
    }

    @Test
    fun `AdaptiveVSyncController caps PlanetRenderer to 30 FPS under Battery Saver and honors VSyncMode across 60, 90, and 120 Hz`() {
        val controller = AdaptiveVSyncController()
        val saverPower = DevicePowerState(isCharging = false, batteryPercent = 80, appBatterySaver = true)
        val pluggedNormal = DevicePowerState(isCharging = true, batteryPercent = 100, appBatterySaver = false)

        for (refreshHz in listOf(60f, 90f, 120f)) {
            val stepNs = (1_000_000_000.0 / refreshHz).toLong()
            val saverDecision = controller.resolve(VSyncMode.LOW_LATENCY, refreshHz, saverPower)
            assertTrue("Battery Saver targetFps <= 30 on ${refreshHz}Hz", saverDecision.targetFps <= 30.01f)
            assertTrue("Battery Saver vsyncInterval >= 2 on ${refreshHz}Hz", saverDecision.vsyncInterval >= 2)

            var rendered = 0
            var lastRenderedNs = 0L
            val totalFrames = refreshHz.toInt()
            for (f in 0 until totalFrames) {
                val ts = (f + 1L) * stepNs
                if (AdaptiveVSyncController.shouldRenderFrame(ts, lastRenderedNs, saverDecision)) {
                    rendered++
                    lastRenderedNs = ts
                }
            }
            assertTrue(
                "Battery Saver on ${refreshHz}Hz should cap rendered frames to ~30 FPS (got $rendered)",
                rendered in 28..31,
            )

            // Strict and Low Latency on plugged-in normal power render every display refresh.
            for (mode in listOf(VSyncMode.STRICT, VSyncMode.LOW_LATENCY)) {
                val decision = controller.resolve(mode, refreshHz, pluggedNormal)
                assertEquals(1, decision.vsyncInterval)
                assertEquals(refreshHz, decision.targetFps, 0.01f)
                assertTrue(AdaptiveVSyncController.shouldRenderFrame(stepNs * 2, stepNs, decision))
            }

            // Adaptive on unplugged 120 Hz halves refresh rate to 60 FPS.
            if (refreshHz >= 110f) {
                val unplugged = DevicePowerState(isCharging = false, batteryPercent = 85, appBatterySaver = false)
                val adapt120 = controller.resolve(VSyncMode.ADAPTIVE, refreshHz, unplugged)
                assertEquals(2, adapt120.vsyncInterval)
                assertEquals(60f, adapt120.targetFps, 0.01f)
                assertFalse(AdaptiveVSyncController.shouldRenderFrame(stepNs * 2, stepNs, adapt120))
                assertTrue(AdaptiveVSyncController.shouldRenderFrame(stepNs * 3, stepNs, adapt120))
            }
        }
    }

    @Test
    fun `createPlanetRendererWithFallback falls back to GLES on OpenGL ES preference, GLES under 3_0, pre-flight error, and runtime init failure`() {
        val eligibleVulkan = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 34)

        // 1. User selected OpenGL ES -> GLES without touching Filament.
        var filamentCalled = false
        val (glesSelected, glesSelectedStatus) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
            settings = PlanetRenderSettings(renderEngineBackend = RenderEngineBackend.OPENGL_ES),
            glesMajor = 3,
            glesMinor = 2,
            vulkanCapability = eligibleVulkan,
            filamentInitError = null,
            createFilament = {
                filamentCalled = true
                Triple("filament", it, null)
            },
            createGles = { "gles" },
        )
        assertEquals("gles", glesSelected)
        assertFalse(filamentCalled)
        assertEquals(RenderEngineBackend.OPENGL_ES, glesSelectedStatus.activeBackend)
        assertFalse(glesSelectedStatus.fallbackOccurred)

        // 2. Device reports GLES 2.0 (< 3.0) -> pre-flight fallback to GLES.
        filamentCalled = false
        val (gles2, gles2Status) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
            settings = PlanetRenderSettings(renderEngineBackend = RenderEngineBackend.FILAMENT),
            glesMajor = 2,
            glesMinor = 0,
            vulkanCapability = eligibleVulkan,
            filamentInitError = null,
            createFilament = {
                filamentCalled = true
                Triple("filament", it, null)
            },
            createGles = { "gles" },
        )
        assertEquals("gles", gles2)
        assertFalse(filamentCalled)
        assertEquals(RenderEngineBackend.OPENGL_ES, gles2Status.activeBackend)
        assertTrue(gles2Status.fallbackOccurred)
        assertTrue(gles2Status.fallbackReason is RenderFallbackReason.GlesVersionTooLow)

        // 3. Pre-flight FilamentRuntimeState.initError -> fallback to GLES.
        filamentCalled = false
        val (preFlightErr, preFlightErrStatus) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
            settings = PlanetRenderSettings(renderEngineBackend = RenderEngineBackend.FILAMENT),
            glesMajor = 3,
            glesMinor = 0,
            vulkanCapability = eligibleVulkan,
            filamentInitError = UnsatisfiedLinkError("libfilament-jni.so missing"),
            createFilament = {
                filamentCalled = true
                Triple("filament", it, null)
            },
            createGles = { "gles" },
        )
        assertEquals("gles", preFlightErr)
        assertFalse(filamentCalled)
        assertEquals(RenderEngineBackend.OPENGL_ES, preFlightErrStatus.activeBackend)
        assertTrue(preFlightErrStatus.fallbackOccurred)
        assertTrue(preFlightErrStatus.fallbackReason is RenderFallbackReason.FilamentInitFailed)

        // 4. Runtime Filament initialization failure -> fallback to GLES.
        val (runtimeFallback, runtimeFallbackStatus) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
            settings = PlanetRenderSettings(renderEngineBackend = RenderEngineBackend.FILAMENT),
            glesMajor = 3,
            glesMinor = 1,
            vulkanCapability = eligibleVulkan,
            filamentInitError = null,
            createFilament = { throw IllegalStateException("Driver rejected EGL context") },
            createGles = { "gles" },
        )
        assertEquals("gles", runtimeFallback)
        assertEquals(RenderEngineBackend.OPENGL_ES, runtimeFallbackStatus.activeBackend)
        assertTrue(runtimeFallbackStatus.fallbackOccurred)
        assertTrue(runtimeFallbackStatus.fallbackReason is RenderFallbackReason.FilamentInitFailed)

        // 5. Healthy device on Filament AUTO -> uses Filament Vulkan.
        val (healthy, healthyStatus) = RenderBackendProbe.createPlanetRendererWithFallbackInternal(
            settings = PlanetRenderSettings(
                renderEngineBackend = RenderEngineBackend.FILAMENT,
                filamentGraphicsApi = FilamentGraphicsApi.AUTO,
            ),
            glesMajor = 3,
            glesMinor = 2,
            vulkanCapability = eligibleVulkan,
            filamentInitError = null,
            createFilament = { api -> Triple("filament:$api", api, null) },
            createGles = { "gles" },
        )
        assertEquals("filament:VULKAN", healthy)
        assertEquals(RenderEngineBackend.FILAMENT, healthyStatus.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, healthyStatus.activeFilamentApi)
        assertFalse(healthyStatus.fallbackOccurred)
    }

    @Test
    fun `writeAvatarTransform writes column-major T times R and safely reuses buffer across frames`() {
        val buf = FloatArray(16) { 99f }

        // Frame 1: identity orientation with translation
        writeAvatarTransform(
            position = Vec3d(10.0, 20.0, -5.5),
            orientation = Quatd(0.0, 0.0, 0.0, 1.0),
            out = buf,
        )
        assertArrayEquals(
            floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                10f, 20f, -5.5f, 1f,
            ),
            buf,
            1e-6f,
        )

        // Frame 2: 90-degree rotation around Y axis reusing the same buffer
        val halfAngle = PI / 4.0
        writeAvatarTransform(
            position = Vec3d(-3.25, 1.5, 42.0),
            orientation = Quatd(0.0, sin(halfAngle), 0.0, cos(halfAngle)),
            out = buf,
        )
        assertArrayEquals(
            floatArrayOf(
                0f, 0f, -1f, 0f,
                0f, 1f, 0f, 0f,
                1f, 0f, 0f, 0f,
                -3.25f, 1.5f, 42f, 1f,
            ),
            buf,
            1e-6f,
        )
    }
}
