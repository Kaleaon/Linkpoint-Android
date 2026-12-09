package app.linkpoint.core

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderPipelineTelemetry
import app.linkpoint.core.diagnostics.SceneDiagnosticsFormatter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentRenderPolicyTest {

    private fun sampleAuroraFrame(
        fogDensity: Float = 0.025f,
        underwater: Boolean = false,
        bloomStrength: Float = 0.9f,
        godRaysStrength: Float = 0.85f,
        auroraStrength: Float = 0.7f,
    ): AuroraAtmosphereFrame = AuroraAtmosphereFrame(
        godRaysStrength = godRaysStrength,
        sunScreenU = 0.5f,
        sunScreenV = 0.5f,
        godRaysColor = floatArrayOf(1f, 0.95f, 0.85f),
        lightIsSun = true,
        sunAlignment = 0.9f,
        auroraStrength = auroraStrength,
        auroraPhase = 0.25f,
        auroraPrimaryColor = floatArrayOf(0.14f, 0.92f, 0.60f),
        auroraSecondaryColor = floatArrayOf(0.56f, 0.24f, 0.90f),
        fogDensity = fogDensity,
        fogHeightFalloff = 0.03f,
        fogHorizonColor = floatArrayOf(0.75f, 0.82f, 0.95f),
        fogInscatterColor = floatArrayOf(1f, 0.95f, 0.9f),
        fogInscatterPower = 24f,
        underwater = underwater,
        bloomEnabled = bloomStrength > 0.01f,
        bloomStrength = bloomStrength,
        bloomThreshold = 0.85f,
        exposure = 1.0f,
    )

    @Test
    fun `view fog is disabled by default for Z-up worlds and always disabled underwater`() {
        val frame = sampleAuroraFrame(fogDensity = 0.04f, underwater = false)
        val defaultPlan = FilamentRenderPolicy.resolveViewFog(
            auroraFrame = frame,
            drawDistanceMeters = 128f,
            cameraFar = 1100f,
            filter = RenderDebugFilter(),
        )
        assertFalse("Y-up Filament View.FogOptions must be disabled by default", defaultPlan.enabled)
        assertEquals(0f, defaultPlan.heightFalloff, 0.0001f)
        assertFalse("IBL fog color injection must be off", defaultPlan.fogColorFromIbl)
        assertTrue("Radial in-scattering must be disabled", defaultPlan.inScatteringSize < 0f)

        val underwaterOptIn = FilamentRenderPolicy.resolveViewFog(
            auroraFrame = sampleAuroraFrame(fogDensity = 0.08f, underwater = true),
            drawDistanceMeters = 128f,
            cameraFar = 1100f,
            filter = RenderDebugFilter(showFilamentViewFog = true),
        )
        assertFalse("Filament View.FogOptions must stay disabled underwater", underwaterOptIn.enabled)
    }

    @Test
    fun `diagnostic view fog opt-in enforces Z-up-safe flat distance fog without IBL or in-scattering`() {
        val plan = FilamentRenderPolicy.resolveViewFog(
            auroraFrame = sampleAuroraFrame(fogDensity = 0.5f, underwater = false),
            drawDistanceMeters = 128f,
            cameraFar = 1100f,
            filter = RenderDebugFilter(showFilamentViewFog = true),
        )
        assertTrue(plan.enabled)
        assertEquals("heightFalloff must stay 0 in Z-up world space", 0f, plan.heightFalloff, 0.0001f)
        assertEquals("height must stay 0 in Z-up world space", 0f, plan.height, 0.0001f)
        assertFalse("fogColorFromIbl must stay false", plan.fogColorFromIbl)
        assertTrue("inScatteringSize must stay negative", plan.inScatteringSize < 0f)
        assertTrue("maximumOpacity must stay bounded <= 0.45", plan.maximumOpacity in 0.04f..0.45f)
        assertTrue("density must stay bounded <= 0.012", plan.density in 0.0005f..0.012f)
    }

    @Test
    fun `post process bounds bloom strength, highlight clamp, levels, and cleanly disables when toggled off`() {
        val extremeSettings = AuroraRenderSettings(bloomStrength = 1.5f)
        val extremeFrame = sampleAuroraFrame(bloomStrength = 1.5f)

        val active = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = extremeSettings,
            auroraFrame = extremeFrame,
            filter = RenderDebugFilter(),
        )
        assertTrue(active.postProcessingEnabled)
        assertTrue(active.bloomEnabled)
        assertTrue(
            "Bloom strength must be capped at ${FilamentRenderPolicy.MAX_FILAMENT_BLOOM_STRENGTH}",
            active.bloomStrength <= FilamentRenderPolicy.MAX_FILAMENT_BLOOM_STRENGTH + 1e-5f,
        )
        assertEquals(FilamentRenderPolicy.MAX_BLOOM_HIGHLIGHT_CLAMP, active.bloomHighlightClamp, 0.001f)
        assertEquals(FilamentRenderPolicy.SAFE_FILAMENT_BLOOM_LEVELS, active.bloomLevels)
        assertEquals(1.0f, active.bloomAnamorphism, 0.001f)
        assertFalse("Lens flare must stay disabled", active.bloomLensFlare)
        assertTrue("Bloom resolution must stay bounded <= 384", active.bloomResolution <= 384)

        val disabledByFilter = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = extremeSettings,
            auroraFrame = extremeFrame,
            filter = RenderDebugFilter(showFilamentBloom = false),
        )
        assertFalse(disabledByFilter.postProcessingEnabled)
        assertFalse(disabledByFilter.bloomEnabled)
        assertEquals(0f, disabledByFilter.bloomStrength, 0.0001f)

        val disabledByUser = FilamentRenderPolicy.resolvePostProcess(
            glowOn = false,
            auroraSettings = extremeSettings,
            auroraFrame = extremeFrame,
            filter = RenderDebugFilter(),
        )
        assertFalse(disabledByUser.postProcessingEnabled)
        assertFalse(disabledByUser.bloomEnabled)
    }

    @Test
    fun `god rays, sky aurora, and dynamic resolution respect bounds and diagnostic filter overrides`() {
        val cappedRays = FilamentRenderPolicy.resolveGodRaysStrength(
            rawStrength = 1.0f,
            showSky = true,
            filter = RenderDebugFilter(),
        )
        assertTrue(cappedRays > 0f)
        assertTrue(cappedRays <= FilamentRenderPolicy.MAX_FILAMENT_GOD_RAYS_STRENGTH + 1e-5f)

        assertEquals(
            0f,
            FilamentRenderPolicy.resolveGodRaysStrength(
                rawStrength = 0.8f,
                showSky = true,
                filter = RenderDebugFilter(showGodRays = false),
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            FilamentRenderPolicy.resolveGodRaysStrength(
                rawStrength = Float.NaN,
                showSky = true,
                filter = RenderDebugFilter(),
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            FilamentRenderPolicy.resolveSkyAuroraStrength(
                rawStrength = 0.75f,
                showSky = true,
                filter = RenderDebugFilter(showSkyAurora = false),
            ),
            0.0001f,
        )
        assertEquals(
            0f,
            FilamentRenderPolicy.resolveSkyAuroraStrength(
                rawStrength = 0.75f,
                showSky = true,
                filter = RenderDebugFilter(isolatedLocalId = 42L),
            ),
            0.0001f,
        )

        assertTrue(FilamentRenderPolicy.resolveDynamicResolutionEnabled(userEnabled = true, filter = RenderDebugFilter()))
        assertFalse(
            FilamentRenderPolicy.resolveDynamicResolutionEnabled(
                userEnabled = true,
                filter = RenderDebugFilter(enableDynamicResolution = false),
            ),
        )
    }

    @Test
    fun `render debug filter reports active overrides for every Filament pass toggle`() {
        assertFalse(RenderDebugFilter().hasActiveOverrides)
        assertTrue(RenderDebugFilter(showCloudsAndStars = false).hasActiveOverrides)
        assertTrue(RenderDebugFilter(showSkyAurora = false).hasActiveOverrides)
        assertTrue(RenderDebugFilter(showGodRays = false).hasActiveOverrides)
        assertTrue(RenderDebugFilter(showFilamentBloom = false).hasActiveOverrides)
        assertTrue(RenderDebugFilter(showFilamentViewFog = true).hasActiveOverrides)
        assertTrue(RenderDebugFilter(enableDynamicResolution = false).hasActiveOverrides)
    }

    @Test
    fun `diagnostics markdown includes render pipeline telemetry section`() {
        val snap = SceneDiagnosticsSnapshot(
            timestampMs = 1_700_000_000_000L,
            regionName = "Filament Test",
            cameraEye = Vec3(128f, 128f, 25f),
            cameraLookAt = Vec3(128f, 132f, 25f),
            cameraMode = "Orbit",
            fovDegrees = 60f,
            drawDistanceMeters = 128f,
            waterHeight = 20f,
            filter = RenderDebugFilter(),
            drawnCount = 12,
            inSightTotalCount = 12,
            regionObjectCount = 12,
            avatarsCount = 1,
            attachmentsCount = 0,
            particlesCount = 0,
            lightsCount = 1,
            skyEnabled = true,
            cloudsActive = true,
            starsActive = false,
            terrainActive = true,
            waterActive = true,
            materialStatuses = emptyList(),
            objects = emptyList(),
            pipelineTelemetry = RenderPipelineTelemetry(
                backendLabel = "Filament (OpenGL ES)",
                postProcessingEnabled = true,
                toneMapping = "LINEAR",
                bloomEnabled = true,
                bloomStrength = 0.19f,
                bloomLevels = 3,
                bloomHighlightClamp = 4.0f,
                viewFogEnabled = false,
                viewFogIblColor = false,
                dynamicResolutionEnabled = true,
                maxRenderScalePercent = 100,
                auroraSkyActive = false,
                godRaysActive = true,
                godRaysStrength = 0.15f,
                refractionPassActive = false,
            ),
        )
        val md = SceneDiagnosticsFormatter.toMarkdown(snap)
        assertTrue(md.contains("## Render Pipeline & Post-Processing Telemetry"))
        assertTrue(md.contains("Filament (OpenGL ES)"))
        assertTrue(md.contains("highlightClamp=`4.00`"))
        assertTrue(md.contains("**Filament View Fog:** enabled=`false`, iblColor=`false`"))
    }
}
