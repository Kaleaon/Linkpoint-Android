package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.PlanetMesh
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.Quatd
import app.linkpoint.core.worlds.Vec3d
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `evaluatePlanetPreFlight selects Vulkan on eligible devices, GLES Filament otherwise, and flags GLES 2 as unsupported`() {
        val eligible = vulkanCapability(major = 1, minor = 3, hardwareLevel = 1, sdkInt = 34)
        val eligibleDecision = evaluatePlanetPreFlight(eligible, glesMajor = 3, glesMinor = 2, filamentInitError = null)
        assertEquals(RenderEngineBackend.FILAMENT, eligibleDecision.activeBackend)
        assertEquals(FilamentBackendApi.VULKAN, eligibleDecision.activeFilamentApi)
        assertTrue(eligibleDecision.isFilamentSupported)
        assertNull(eligibleDecision.fallbackReason)

        val vk10 = vulkanCapability(major = 1, minor = 0, hardwareLevel = 1, sdkInt = 34)
        val vk10Decision = evaluatePlanetPreFlight(vk10, glesMajor = 3, glesMinor = 0, filamentInitError = null)
        assertEquals(RenderEngineBackend.FILAMENT, vk10Decision.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, vk10Decision.activeFilamentApi)
        assertTrue(vk10Decision.isFilamentSupported)

        val denylisted = vulkanCapability(major = 1, minor = 3, gpuRenderer = "SwiftShader Device (Subzero)")
        val denylistedDecision = evaluatePlanetPreFlight(denylisted, glesMajor = 3, glesMinor = 0, filamentInitError = null)
        assertEquals(RenderEngineBackend.FILAMENT, denylistedDecision.activeBackend)
        assertEquals(FilamentBackendApi.OPENGL_ES, denylistedDecision.activeFilamentApi)
        assertTrue(denylistedDecision.isFilamentSupported)

        val gles2Decision = evaluatePlanetPreFlight(vk10, glesMajor = 2, glesMinor = 0, filamentInitError = null)
        assertEquals(RenderEngineBackend.OPENGL_ES, gles2Decision.activeBackend)
        assertFalse(gles2Decision.isFilamentSupported)
        assertEquals(RenderFallbackReason.GlesVersionTooLow(2, 0), gles2Decision.fallbackReason)

        val initErrDecision = evaluatePlanetPreFlight(
            eligible,
            glesMajor = 3,
            glesMinor = 2,
            filamentInitError = UnsatisfiedLinkError("libfilament-jni.so missing"),
        )
        assertEquals(RenderEngineBackend.OPENGL_ES, initErrDecision.activeBackend)
        assertFalse(initErrDecision.isFilamentSupported)
        assertTrue(initErrDecision.fallbackReason is RenderFallbackReason.FilamentInitFailed)
    }

    @Test
    fun `resolveRenderProfile applies device-tier, thermal, and battery-saver budgets`() {
        val constrainedNormal = PlanetRendererConfig.resolveRenderProfile(
            deviceTier = DeviceTier.CONSTRAINED,
            batterySaverEnabled = false,
            thermalTier = ThermalHeadroomTier.NORMAL,
        )
        assertEquals(PlanetMeshLoader.CONSTRAINED_TERRAIN_RESOLUTION, constrainedNormal.terrainResolution)
        assertEquals(PlanetMeshLoader.CONSTRAINED_SEA_RESOLUTION, constrainedNormal.seaResolution)
        assertTrue(constrainedNormal.postProcessingEnabled)
        assertFalse("CONSTRAINED disables FXAA", constrainedNormal.antiAliasingEnabled)
        assertFalse("CONSTRAINED disables temporal dithering", constrainedNormal.temporalDitheringEnabled)
        assertTrue("CONSTRAINED caps to 30 FPS", constrainedNormal.capTo30Fps)
        assertEquals(0.60f, constrainedNormal.resolutionProfile.minScale, 1e-4f)
        assertEquals(1.0f, constrainedNormal.resolutionProfile.maxScale, 1e-4f)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val normal = PlanetRendererConfig.resolveRenderProfile(
                deviceTier = tier,
                batterySaverEnabled = false,
                thermalTier = ThermalHeadroomTier.NORMAL,
            )
            assertEquals(PlanetMeshLoader.TERRAIN_RESOLUTION, normal.terrainResolution)
            assertEquals(PlanetMeshLoader.SEA_RESOLUTION, normal.seaResolution)
            assertTrue(normal.antiAliasingEnabled)
            assertTrue(normal.temporalDitheringEnabled)
            assertFalse(normal.capTo30Fps)
            assertEquals(WorldRenderOptimization.DEFAULT_DYNAMIC_RES_MIN_SCALE, normal.resolutionProfile.minScale, 1e-4f)
            assertEquals(1.0f, normal.resolutionProfile.maxScale, 1e-4f)

            val preThrottle = PlanetRendererConfig.resolveRenderProfile(
                deviceTier = tier,
                batterySaverEnabled = false,
                thermalTier = ThermalHeadroomTier.PRE_THROTTLE,
            )
            assertTrue(preThrottle.antiAliasingEnabled)
            assertTrue(preThrottle.temporalDitheringEnabled)
            assertFalse(preThrottle.capTo30Fps)
            assertEquals(
                WorldRenderOptimization.THERMAL_PRE_THROTTLE_MAX_RES_SCALE,
                preThrottle.resolutionProfile.maxScale,
                1e-4f,
            )

            val throttled = PlanetRendererConfig.resolveRenderProfile(
                deviceTier = tier,
                batterySaverEnabled = false,
                thermalTier = ThermalHeadroomTier.THROTTLED,
            )
            assertFalse("THROTTLED disables FXAA", throttled.antiAliasingEnabled)
            assertFalse("THROTTLED disables temporal dithering", throttled.temporalDitheringEnabled)
            assertTrue("THROTTLED caps to 30 FPS", throttled.capTo30Fps)
            assertEquals(
                WorldRenderOptimization.THERMAL_PROTECT_MIN_RES_SCALE,
                throttled.resolutionProfile.minScale,
                1e-4f,
            )
            assertEquals(
                WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE,
                throttled.resolutionProfile.maxScale,
                1e-4f,
            )

            val batterySaver = PlanetRendererConfig.resolveRenderProfile(
                deviceTier = tier,
                batterySaverEnabled = true,
                thermalTier = ThermalHeadroomTier.NORMAL,
            )
            assertTrue("Battery Saver caps to 30 FPS", batterySaver.capTo30Fps)
            assertEquals(
                WorldRenderOptimization.THERMAL_PROTECT_MIN_RES_SCALE,
                batterySaver.resolutionProfile.minScale,
                1e-4f,
            )
            assertEquals(
                WorldRenderOptimization.THERMAL_PROTECT_MAX_RES_SCALE,
                batterySaver.resolutionProfile.maxScale,
                1e-4f,
            )
        }
    }

    @Test
    fun `PlanetMeshLoader scales cubesphere resolution by DeviceTier without changing heightAt collision math`() = runBlocking {
        val session = LocalWorldSession(
            params = PlanetParams(name = "Budget Planet", seed = 1337L, radius = 120.0),
            displayName = "Explorer",
        )
        val sampleDirections = listOf(
            Vec3d(1.0, 0.0, 0.0),
            Vec3d(0.0, 1.0, 0.0),
            Vec3d(0.0, 0.0, -1.0),
            Vec3d(0.577350269, 0.577350269, 0.577350269),
        )
        val baselineHeights = sampleDirections.map { session.heightAt(it) }

        val constrained = PlanetMeshLoader.generateMeshes(session, deviceTier = DeviceTier.CONSTRAINED)
        val standard = PlanetMeshLoader.generateMeshes(session, deviceTier = DeviceTier.STANDARD)
        val highEnd = PlanetMeshLoader.generateMeshes(session, deviceTier = DeviceTier.HIGH_END)

        // CONSTRAINED: 24/16 => 6*25*25 + 6*17*17 = 3,750 + 1,734 = 5,484 vertices
        assertEquals(6 * 25 * 25, constrained.terrain.vertexCount)
        assertEquals(6 * 17 * 17, constrained.sea.vertexCount)
        val constrainedTotalVerts = constrained.terrain.vertexCount + constrained.sea.vertexCount
        assertEquals(5_484, constrainedTotalVerts)

        // STANDARD & HIGH_END: 48/32 => 6*49*49 + 6*33*33 = 14,406 + 6,534 = 20,940 vertices
        assertEquals(6 * 49 * 49, standard.terrain.vertexCount)
        assertEquals(6 * 33 * 33, standard.sea.vertexCount)
        assertEquals(standard.terrain.vertexCount, highEnd.terrain.vertexCount)
        assertEquals(standard.sea.vertexCount, highEnd.sea.vertexCount)

        val baselineTotalVerts = standard.terrain.vertexCount + standard.sea.vertexCount
        assertEquals(20_940, baselineTotalVerts)

        val constrainedBufferBytes = constrainedTotalVerts * Geometry.STRIDE +
            (constrained.terrain.indices.size + constrained.sea.indices.size) * 4
        val baselineBufferBytes = baselineTotalVerts * Geometry.STRIDE +
            (standard.terrain.indices.size + standard.sea.indices.size) * 4
        val reductionRatio = 1.0 - (constrainedBufferBytes.toDouble() / baselineBufferBytes.toDouble())
        assertTrue(
            "Expected >= 70% upload buffer reduction on CONSTRAINED, got ${reductionRatio * 100.0}%",
            reductionRatio >= 0.70,
        )

        // Collision heightAt values remain bit-for-bit identical across mesh resolutions.
        assertEquals(baselineHeights, sampleDirections.map { session.heightAt(it) })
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
