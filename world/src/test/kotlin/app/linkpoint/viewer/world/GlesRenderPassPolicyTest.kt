package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.localExposureLuminanceProxy
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesParticleDepthSource
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.buildGlesGodRaysShader
import app.linkpoint.viewer.world.gles.glesLocalLightsExposureLuminance
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.isGlesWeatherPassAllowed
import app.linkpoint.viewer.world.gles.resolveGlesAdaptiveExposureEnabled
import app.linkpoint.viewer.world.gles.resolveGlesGodRaysDepthPlan
import app.linkpoint.viewer.world.gles.resolveGlesGodRaysSampleCount
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenPostProgram
import app.linkpoint.viewer.world.gles.resolveGlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.gles.shouldRunGlesShaderWarmup
import app.linkpoint.viewer.world.gles.shouldUseGlesGodRaysDepthOcclusion
import app.linkpoint.viewer.world.gles.shouldUseGlesHalfResGodRays
import app.linkpoint.viewer.world.gles.syncGlesInteriorLighting
import app.linkpoint.viewer.world.gles.updateGlesAdaptiveExposure
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesRenderPassPolicyTest {

    @Test
    fun `isGlesOptionalPostAllowed sheds under thermal throttling on STANDARD and HIGH_END even while allowOptionalPostFx is true`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                "Optional post should remain enabled on $tier when unthrottled",
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
            )
            assertFalse(
                "Optional post must shed on $tier when thermalThrottling is true even with allowOptionalPostFx = true",
                isGlesOptionalPostAllowed(
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                ),
            )
        }
    }

    @Test
    fun `shouldDrawGlesGodRays sheds under thermal throttling on STANDARD and HIGH_END even while allowOptionalPostFx is true`() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertTrue(
                "God rays should remain enabled on $tier when unthrottled",
                shouldDrawGlesGodRays(
                    allowScreenSpaceOverlays = true,
                    showSky = true,
                    studioOverride = false,
                    showGodRays = true,
                    isolatedLocalId = null,
                    godRaysStrength = 0.25f,
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                ),
            )
            assertFalse(
                "God rays must shed on $tier when thermalThrottling is true even with allowOptionalPostFx = true",
                shouldDrawGlesGodRays(
                    allowScreenSpaceOverlays = true,
                    showSky = true,
                    studioOverride = false,
                    showGodRays = true,
                    isolatedLocalId = null,
                    godRaysStrength = 0.25f,
                    batterySaverEnabled = false,
                    deviceTier = tier,
                    allowOptionalPostFx = true,
                    gpuOverloaded = false,
                    thermalThrottling = true,
                ),
            )
        }
    }

    @Test
    fun `PRE_THROTTLE sheds optional post and god rays even though BALANCED governor keeps allowOptionalPostFx true`() {
        for (deviceTier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val governor = AdaptiveFrameGovernor(deviceTier = deviceTier)
            val balanced = governor.recordFrameTimeNanos(
                frameDurationNanos = 10_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.ELEVATED,
            )
            assertEquals(BudgetTier.BALANCED, balanced.tier)
            assertTrue(
                "BALANCED governor budget keeps allowOptionalPostFx enabled under ELEVATED thermal pressure",
                balanced.allowOptionalPostFx,
            )

            for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
                val thermalThrottling = thermalTier == ThermalHeadroomTier.THROTTLED
                val thermalPreThrottle = thermalTier == ThermalHeadroomTier.PRE_THROTTLE
                assertFalse(
                    "isGlesOptionalPostAllowed must shed on $deviceTier under $thermalTier",
                    isGlesOptionalPostAllowed(
                        batterySaverEnabled = false,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = balanced.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = thermalThrottling,
                        thermalPreThrottle = thermalPreThrottle,
                    ),
                )
                assertFalse(
                    "shouldDrawGlesGodRays must shed on $deviceTier under $thermalTier",
                    shouldDrawGlesGodRays(
                        allowScreenSpaceOverlays = true,
                        showSky = true,
                        studioOverride = false,
                        showGodRays = true,
                        isolatedLocalId = null,
                        godRaysStrength = 0.25f,
                        batterySaverEnabled = false,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = balanced.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = thermalThrottling,
                        thermalPreThrottle = thermalPreThrottle,
                    ),
                )
            }
        }
    }

    @Test
    fun `GLES god rays depth occlusion policy respects ES 3, device tier, battery saver, and conserve cutoffs`() {
        assertTrue(
            shouldUseGlesGodRaysDepthOcclusion(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                drawGodRays = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "ES 2.0 must disable depth occlusion and use uUseSceneDepth = 0 fallback",
            shouldUseGlesGodRaysDepthOcclusion(
                isEs3 = false,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                drawGodRays = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "CONSTRAINED tier must not allocate extra depth snapshots for god rays",
            shouldUseGlesGodRaysDepthOcclusion(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                drawGodRays = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "Battery saver must disable god rays depth snapshot",
            shouldUseGlesGodRaysDepthOcclusion(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                drawGodRays = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                conserveBudget = false,
            ),
        )
        assertFalse(
            "CONSERVE budget must disable god rays depth snapshot",
            shouldUseGlesGodRaysDepthOcclusion(
                isEs3 = true,
                fboBroken = false,
                depthTexUnsupported = false,
                allowOffscreenPostProcessing = true,
                pictureInPictureMode = false,
                drawGodRays = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = true,
            ),
        )
    }

    @Test
    fun `GLES god rays depth plan reuses captured snapshot without redundant blit and shaders match ES dialect`() {
        val reused = resolveGlesGodRaysDepthPlan(
            isEs3 = true,
            allowDepthOcclusion = true,
            drawGodRays = true,
            depthSnapshotCapturedThisFrame = true,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.REUSE_WATER_REFRACTION, reused.source)
        assertFalse(reused.shouldBlitDepthOnly)

        val captureOnce = resolveGlesGodRaysDepthPlan(
            isEs3 = true,
            allowDepthOcclusion = true,
            drawGodRays = true,
            depthSnapshotCapturedThisFrame = false,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.CAPTURE_DEPTH_ONLY, captureOnce.source)
        assertTrue(captureOnce.shouldBlitDepthOnly)

        val fallback = resolveGlesGodRaysDepthPlan(
            isEs3 = false,
            allowDepthOcclusion = true,
            drawGodRays = true,
            depthSnapshotCapturedThisFrame = false,
            refractDepthTexReady = true,
        )
        assertEquals(GlesParticleDepthSource.NONE, fallback.source)
        assertFalse(fallback.shouldBlitDepthOnly)

        val es3Shader = buildGlesGodRaysShader(isEs3 = true)
        assertTrue(es3Shader.fragmentSource.contains("uniform highp sampler2D uSceneDepthMap;"))
        assertTrue(es3Shader.fragmentSource.contains("uniform float uUseSceneDepth;"))
        assertTrue(es3Shader.fragmentSource.contains("linearizeSceneDepth"))
        assertTrue(es3Shader.fragmentSource.contains("interleavedGradientNoise"))

        val es2Shader = buildGlesGodRaysShader(isEs3 = false)
        assertFalse(es2Shader.fragmentSource.contains("uSceneDepthMap"))
        assertTrue(es2Shader.fragmentSource.contains("gl_FragColor"))
    }

    @Test
    fun `shouldRunGlesShaderWarmup approves idle frames and blocks when any single guard is active`() {
        for (budgetTier in listOf(BudgetTier.FULL, BudgetTier.BALANCED)) {
            assertTrue(
                "Warmup should be approved on idle frames with $budgetTier budget",
                shouldRunGlesShaderWarmup(
                    allowShaderWarmup = true,
                    pointerGestureActive = false,
                    capturingCubemap = false,
                    gpuOverloaded = false,
                    thermalThrottling = false,
                    batterySaverEnabled = false,
                    budgetTier = budgetTier,
                ),
            )
        }

        assertFalse(
            "Warmup must be blocked when allowShaderWarmup is false",
            shouldRunGlesShaderWarmup(allowShaderWarmup = false),
        )
        assertFalse(
            "Warmup must be blocked during active pointer gestures",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, pointerGestureActive = true),
        )
        assertFalse(
            "Warmup must be blocked during cubemap capture",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, capturingCubemap = true),
        )
        assertFalse(
            "Warmup must be blocked during GPU overload",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, gpuOverloaded = true),
        )
        for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
            assertFalse(
                "Warmup must be blocked under $thermalTier",
                shouldRunGlesShaderWarmup(
                    allowShaderWarmup = true,
                    thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL,
                ),
            )
        }
        assertFalse(
            "Warmup must be blocked under Battery Saver",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, batterySaverEnabled = true),
        )
        assertFalse(
            "Warmup must be blocked under CONSERVE budget tier",
            shouldRunGlesShaderWarmup(allowShaderWarmup = true, budgetTier = BudgetTier.CONSERVE),
        )
    }

    @Test
    fun `resolveGlesSoftwareRendererCapabilities caps CONSTRAINED hardware GPUs to 1 compile per frame while preserving warmup`() {
        val constrainedHw = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = false,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue("CONSTRAINED hardware GPU must keep allowShaderWarmup enabled", constrainedHw.allowShaderWarmup)
        assertEquals(1, constrainedHw.maxShaderCompilesPerFrame)
        assertFalse(constrainedHw.isSoftwareRenderer)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val hw = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = false,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertTrue("$tier hardware GPU must keep allowShaderWarmup enabled", hw.allowShaderWarmup)
            assertEquals(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET, hw.maxShaderCompilesPerFrame)
            assertFalse(hw.isSoftwareRenderer)
        }

        for (tier in DeviceTier.entries) {
            val sw = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = true,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertFalse("Software rasterizer ($tier) must disable allowShaderWarmup", sw.allowShaderWarmup)
            assertEquals(1, sw.maxShaderCompilesPerFrame)
            assertTrue(sw.isSoftwareRenderer)
        }
    }

    @Test
    fun `resolveGlesOffscreenPostProgram enables vision sphere on hardware ES 3 when optional post is disallowed and returns null on software rasterizers or PiP`() {
        fun createTrackingLibrary(preferEs3: Boolean): Pair<GlesShaderLibrary, MutableList<GlesShaderProgramId>> {
            val compiled = mutableListOf<GlesShaderProgramId>()
            var nextHandle = 100
            val versionLabel = if (preferEs3) "glsl_300_es" else "glsl_100"
            val maxBones = if (preferEs3) GlesShaderCatalog.MAX_GPU_BONES_ES3 else GlesShaderCatalog.MAX_GPU_BONES_ES2
            val lib = GlesShaderLibrary(
                preferEs3 = preferEs3,
                deviceTier = DeviceTier.CONSTRAINED,
                shadowDetail = 0,
                compilerDelegate = { id ->
                    compiled += id
                    GlesProgram(id, nextHandle++, versionLabel, maxBones) to
                        MaterialCompileRecord(id.programName, versionLabel, 256, 1L, error = null)
                },
            )
            lib.beginFrame(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
            return lib to compiled
        }

        // Hardware ES 3.0 with allowOptionalPost = false still selects POST_BLOOM for 3D depth vision sphere.
        val hwCaps = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = false,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertTrue(hwCaps.allowOffscreenPostProcessing)
        val (hwLib, hwCompiled) = createTrackingLibrary(preferEs3 = true)
        val hwProgram = resolveGlesOffscreenPostProgram(
            lib = hwLib,
            isEs3 = true,
            fboBroken = false,
            bloomEnabled = true,
            gradeActive = true,
            allowOptionalPost = false,
            depthTexUnsupported = false,
            visionSphereActive = true,
            postProcessingSupported = hwCaps.allowOffscreenPostProcessing,
        )
        assertNotNull(hwProgram)
        assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), hwCompiled)

        // Software rasterizer (allowOffscreenPostProcessing = false) returns null so 2D HUD overlay handles vision sphere.
        val swCaps = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = true,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertFalse(swCaps.allowOffscreenPostProcessing)
        val (swLib, swCompiled) = createTrackingLibrary(preferEs3 = true)
        val swProgram = resolveGlesOffscreenPostProgram(
            lib = swLib,
            isEs3 = true,
            fboBroken = false,
            bloomEnabled = true,
            gradeActive = true,
            allowOptionalPost = false,
            depthTexUnsupported = false,
            visionSphereActive = true,
            postProcessingSupported = swCaps.allowOffscreenPostProcessing,
        )
        assertNull(swProgram)
        assertTrue(swCompiled.isEmpty())

        // Picture-in-Picture (postProcessingSupported = false) returns null so 2D HUD overlay handles vision sphere.
        val (pipLib, pipCompiled) = createTrackingLibrary(preferEs3 = true)
        val pipProgram = resolveGlesOffscreenPostProgram(
            lib = pipLib,
            isEs3 = true,
            fboBroken = false,
            bloomEnabled = true,
            gradeActive = true,
            allowOptionalPost = false,
            depthTexUnsupported = false,
            visionSphereActive = true,
            postProcessingSupported = false,
        )
        assertNull(pipProgram)
        assertTrue(pipCompiled.isEmpty())
    }

    @Test
    fun `Filament adaptive exposure gating resets controller omits dynamic EV and preserves static EEP v2 offset`() {
        val eepV2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to -2.0,
                "hdr_max" to 3.0,
                "hdr_offset" to 1.25,
            ),
        )
        val darkLighting = Lighting().apply {
            ambient = floatArrayOf(0.03f, 0.03f, 0.05f)
            lightColor = floatArrayOf(0.06f, 0.06f, 0.09f)
            sky = floatArrayOf(0.04f, 0.05f, 0.12f)
        }
        val controller = AdaptiveExposure()

        // Unthrottled STANDARD tier allows adaptive exposure and adapts EV above the static offset.
        val unthrottledEnabled = resolveFilamentAdaptiveExposureEnabled(
            requestedEnabled = true,
            deviceTier = DeviceTier.STANDARD,
            powerPolicy = FilamentPowerLoadPolicy(),
        )
        assertTrue(unthrottledEnabled)
        val activeEv = updateAdaptiveExposureForSky(
            adaptiveExposure = controller,
            enabled = unthrottledEnabled,
            lighting = darkLighting,
            dtSeconds = 5f,
            sky = eepV2Sky,
            look = CinematicLookSettings.DEFAULT,
        )
        assertTrue("Expected dynamic EV above static offset, got $activeEv", activeEv > 1.25f)
        assertTrue("Controller EV should be non-zero while active", controller.ev > 0f)

        // Every cap gates Filament adaptive exposure off, resets controller state, and preserves static EEP v2 offset.
        val cappedCases = listOf(
            "batterySaver" to (DeviceTier.HIGH_END to FilamentPowerLoadPolicy(batterySaverEnabled = true)),
            "thermalThrottling" to (DeviceTier.HIGH_END to FilamentPowerLoadPolicy(thermalThrottling = true)),
            "constrainedTier" to (DeviceTier.CONSTRAINED to FilamentPowerLoadPolicy()),
            "conserveMode" to (DeviceTier.STANDARD to FilamentPowerLoadPolicy(conserveMode = true)),
            "gpuOverloaded" to (DeviceTier.STANDARD to FilamentPowerLoadPolicy(gpuOverloaded = true)),
        )
        for ((label, case) in cappedCases) {
            val (tier, powerPolicy) = case
            val gatedEnabled = resolveFilamentAdaptiveExposureEnabled(
                requestedEnabled = true,
                deviceTier = tier,
                powerPolicy = powerPolicy,
            )
            assertFalse("Expected Filament adaptive exposure gated off for $label", gatedEnabled)
            val ev = updateAdaptiveExposureForSky(
                adaptiveExposure = controller,
                enabled = gatedEnabled,
                lighting = darkLighting,
                dtSeconds = 1f,
                sky = eepV2Sky,
                look = CinematicLookSettings.DEFAULT,
            )
            assertEquals("Gated updateAdaptiveExposureForSky should return 0 EV for $label", 0f, ev, 1e-6f)
            assertEquals("AdaptiveExposure state should reset to 0 EV for $label", 0f, controller.ev, 1e-6f)

            val cameraPlan = FilamentRenderPolicy.resolveCameraExposure(
                adaptiveExposureEnabled = gatedEnabled,
                adaptiveExposureEv = ev,
                eepExposureBounds = FilamentRenderPolicy.resolveEepCameraExposureBounds(eepV2Sky, CinematicLookSettings.DEFAULT),
            )
            assertEquals(
                "Static EEP v2 hdrOffset should remain preserved when capped off for $label",
                1.25f,
                cameraPlan.adaptiveExposureEv,
                1e-5f,
            )
        }
    }

    @Test
    fun `GLES adaptive exposure gating resets controller and bypasses offscreen HDR post pass under caps`() {
        fun createTrackingLibrary(): Pair<GlesShaderLibrary, MutableList<GlesShaderProgramId>> {
            val compiled = mutableListOf<GlesShaderProgramId>()
            var nextHandle = 200
            val lib = GlesShaderLibrary(
                preferEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                shadowDetail = 0,
                compilerDelegate = { id ->
                    compiled += id
                    GlesProgram(id, nextHandle++, "glsl_300_es", GlesShaderCatalog.MAX_GPU_BONES_ES3) to
                        MaterialCompileRecord(id.programName, "glsl_300_es", 256, 1L, error = null)
                },
            )
            lib.beginFrame(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET)
            return lib to compiled
        }

        val darkLighting = Lighting().apply {
            ambient = floatArrayOf(0.03f, 0.03f, 0.05f)
            lightColor = floatArrayOf(0.06f, 0.06f, 0.09f)
            sky = floatArrayOf(0.04f, 0.05f, 0.12f)
        }
        val neutralFrame = AuroraAtmosphereFrame(
            godRaysStrength = 0f,
            sunScreenU = 0.5f,
            sunScreenV = 0.5f,
            godRaysColor = floatArrayOf(1f, 1f, 1f),
            lightIsSun = true,
            sunAlignment = 0f,
            auroraStrength = 0f,
            auroraPhase = 0f,
            auroraPrimaryColor = floatArrayOf(0f, 0f, 0f),
            auroraSecondaryColor = floatArrayOf(0f, 0f, 0f),
            fogDensity = 0f,
            fogHeightFalloff = 0f,
            fogHorizonColor = floatArrayOf(0.5f, 0.6f, 0.7f),
            fogInscatterColor = floatArrayOf(1f, 1f, 1f),
            fogInscatterPower = 1f,
            underwater = false,
            bloomEnabled = false,
            bloomStrength = 0f,
            bloomThreshold = 1f,
            exposure = 1f,
        )
        val defaultGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)
        val controller = AdaptiveExposure()

        // Prime controller while unthrottled on ES 3.0 STANDARD tier.
        val activeBeforeCap = resolveGlesAdaptiveExposureEnabled(
            requestedEnabled = true,
            isEs3 = true,
            batterySaverEnabled = false,
            thermalThrottling = false,
            deviceTier = DeviceTier.STANDARD,
            allowOptionalPostFx = true,
        )
        assertTrue(activeBeforeCap)
        val activeEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = controller,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = activeBeforeCap,
            dtSeconds = 5f,
        )
        assertTrue("Expected positive EV when adapting to dark lighting, got $activeEv", activeEv > 0f)

        // Under Battery Saver, thermal throttling, CONSTRAINED tier, ES 2.0, GPU overload, or governor cap:
        // GLES resolves false, resets AdaptiveExposure, and bypasses POST_BLOOM when adaptive exposure is the only effect.
        data class GlesCapCase(
            val label: String,
            val isEs3: Boolean = true,
            val batterySaver: Boolean = false,
            val thermalThrottling: Boolean = false,
            val deviceTier: DeviceTier = DeviceTier.STANDARD,
            val allowOptionalPostFx: Boolean = true,
            val gpuOverloaded: Boolean = false,
        )
        val cases = listOf(
            GlesCapCase(label = "batterySaver", batterySaver = true),
            GlesCapCase(label = "thermalThrottling", thermalThrottling = true),
            GlesCapCase(label = "constrainedTier", deviceTier = DeviceTier.CONSTRAINED),
            GlesCapCase(label = "es2Only", isEs3 = false),
            GlesCapCase(label = "governorDisallowed", allowOptionalPostFx = false),
            GlesCapCase(label = "gpuOverloaded", gpuOverloaded = true),
        )
        for (c in cases) {
            val effective = resolveGlesAdaptiveExposureEnabled(
                requestedEnabled = true,
                isEs3 = c.isEs3,
                batterySaverEnabled = c.batterySaver,
                thermalThrottling = c.thermalThrottling,
                deviceTier = c.deviceTier,
                allowOptionalPostFx = c.allowOptionalPostFx,
                gpuOverloaded = c.gpuOverloaded,
            )
            assertFalse("Expected GLES adaptive exposure false for ${c.label}", effective)

            val syncedEv = syncGlesInteriorLighting(
                lighting = darkLighting,
                bounceLight = BounceLight(),
                adaptiveExposure = controller,
                bounceLightLevel = BOUNCE_LIGHT_OFF,
                adaptiveExposureEnabled = effective,
                dtSeconds = 1f,
            )
            assertEquals("Expected synced EV reset to 0 for ${c.label}", 0f, syncedEv, 1e-6f)
            assertEquals("Expected AdaptiveExposure controller reset for ${c.label}", 0f, controller.ev, 1e-6f)

            val allowOptionalPost = isGlesOptionalPostAllowed(
                batterySaverEnabled = c.batterySaver,
                deviceTier = c.deviceTier,
                allowOptionalPostFx = c.allowOptionalPostFx,
                gpuOverloaded = c.gpuOverloaded,
                thermalThrottling = c.thermalThrottling,
            )
            val (lib, compiled) = createTrackingLibrary()
            val program = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = c.isEs3,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = allowOptionalPost,
                adaptiveExposureActive = effective,
                adaptiveExposureEv = syncedEv,
                visionSphereActive = false,
            )
            assertNull("Expected offscreen HDR post pass bypassed for ${c.label}", program)
            assertTrue("Expected no POST_BLOOM compilation for ${c.label}", compiled.isEmpty())

            val uniforms = GlesPostBloomPass.resolveUniforms(
                frame = neutralFrame,
                grade = defaultGrade,
                isEs3 = c.isEs3,
                batterySaverEnabled = c.batterySaver,
                adaptiveExposureEnabled = effective,
                adaptiveExposureEv = syncedEv,
                allowOptionalPost = allowOptionalPost,
            )
            assertFalse("Expected offscreenEnabled=false for ${c.label}", uniforms.offscreenEnabled)
            assertEquals(0f, uniforms.adaptiveExposureEv, 1e-6f)
        }

        // Static EEP v2 exposure offset is preserved when adaptive exposure is gated off and optional post is allowed.
        val eepV2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to -2.0,
                "hdr_max" to 3.0,
                "hdr_offset" to 1.5,
            ),
        )
        val staticEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = controller,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
            sky = eepV2Sky,
        )
        assertEquals(1.5f, staticEv, 1e-5f)
        assertEquals(0f, controller.ev, 1e-6f)
    }

    @Test
    fun `resolveGlesGodRaysSampleCount and half-res gates scale cleanly across tiers and budgets`() {
        assertEquals(12, resolveGlesGodRaysSampleCount(DeviceTier.HIGH_END, ThermalHeadroomTier.NORMAL, BudgetTier.FULL))
        assertEquals(8, resolveGlesGodRaysSampleCount(DeviceTier.STANDARD, ThermalHeadroomTier.NORMAL, BudgetTier.FULL))
        assertEquals(8, resolveGlesGodRaysSampleCount(DeviceTier.HIGH_END, ThermalHeadroomTier.PRE_THROTTLE, BudgetTier.FULL))
        assertEquals(8, resolveGlesGodRaysSampleCount(DeviceTier.HIGH_END, ThermalHeadroomTier.NORMAL, BudgetTier.BALANCED))
        assertEquals(6, resolveGlesGodRaysSampleCount(DeviceTier.HIGH_END, ThermalHeadroomTier.THROTTLED, BudgetTier.FULL))
        assertEquals(6, resolveGlesGodRaysSampleCount(DeviceTier.HIGH_END, ThermalHeadroomTier.NORMAL, BudgetTier.CONSERVE))
        assertEquals(6, resolveGlesGodRaysSampleCount(DeviceTier.CONSTRAINED, ThermalHeadroomTier.NORMAL, BudgetTier.FULL))

        assertTrue(
            shouldUseGlesHalfResGodRays(
                isEs3 = true,
                activeOffscreen = true,
                fboBroken = false,
                godRaysFboUnsupported = false,
                deviceTier = DeviceTier.HIGH_END,
                godRaysStrength = 0.25f,
            ),
        )
        assertFalse(
            "ES 2.0 must keep single-pass fallback without half-res FBO",
            shouldUseGlesHalfResGodRays(
                isEs3 = false,
                activeOffscreen = true,
                fboBroken = false,
                godRaysFboUnsupported = false,
                deviceTier = DeviceTier.HIGH_END,
                godRaysStrength = 0.25f,
            ),
        )
        assertFalse(
            "DeviceTier.CONSTRAINED must not allocate half-res god rays FBO",
            shouldUseGlesHalfResGodRays(
                isEs3 = true,
                activeOffscreen = true,
                fboBroken = false,
                godRaysFboUnsupported = false,
                deviceTier = DeviceTier.CONSTRAINED,
                godRaysStrength = 0.25f,
            ),
        )
        assertFalse(
            "Inactive god rays strength <= 0.005f must not allocate half-res FBO",
            shouldUseGlesHalfResGodRays(
                isEs3 = true,
                activeOffscreen = true,
                fboBroken = false,
                godRaysFboUnsupported = false,
                deviceTier = DeviceTier.STANDARD,
                godRaysStrength = 0.005f,
            ),
        )

        assertEquals(1200 to 540, resolveGodRaysHalfResSize(2400, 1080))
        assertEquals(0 to 0, resolveGodRaysHalfResSize(0, 1080))
        assertTrue(
            shouldRunFilamentHalfResGodRays(
                hasActiveGodRays = true,
                godRaysStrength = 0.3f,
                deviceTier = DeviceTier.STANDARD,
                postProcessingSupported = true,
                hasViewportSize = true,
            ),
        )
        assertFalse(
            shouldRunFilamentHalfResGodRays(
                hasActiveGodRays = true,
                godRaysStrength = 0.3f,
                deviceTier = DeviceTier.CONSTRAINED,
                postProcessingSupported = true,
                hasViewportSize = true,
            ),
        )
        assertFalse(
            shouldRunFilamentHalfResGodRays(
                hasActiveGodRays = true,
                godRaysStrength = 0.005f,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = true,
                hasViewportSize = true,
            ),
        )

        // Half-res god-rays color target contributes exactly halfW * halfH * bpp bytes when allocated.
        val baseBytes = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 2400,
            fboHeight = 1080,
            hasSceneColor = true,
            colorBytesPerPixel = 4,
            hasSceneDepth = true,
            sceneDepthBytesPerPixel = 4,
        )
        val withGodRaysBytes = GlesPostBloomPass.computeAllocatedTargetBytes(
            fboWidth = 2400,
            fboHeight = 1080,
            hasSceneColor = true,
            colorBytesPerPixel = 4,
            hasSceneDepth = true,
            sceneDepthBytesPerPixel = 4,
            godRaysWidth = 1200,
            godRaysHeight = 540,
            hasGodRaysColor = true,
        )
        assertEquals(1200L * 540L * 4L, withGodRaysBytes - baseBytes)
    }

    @Test
    fun `buildGlesGodRaysShader enforces early cutoff, adaptive uSampleCount, jitter, and ES 3_0 composite mode`() {
        val es3Fs = buildGlesGodRaysShader(isEs3 = true).fragmentSource
        assertTrue("ES 3.0 shader must declare uSampleCount", "uniform int uSampleCount;" in es3Fs)
        assertTrue("ES 3.0 shader must declare uCompositeMode", "uniform float uCompositeMode;" in es3Fs)
        assertTrue("ES 3.0 shader must declare uGodRaysMap", "uniform sampler2D uGodRaysMap;" in es3Fs)
        assertTrue("ES 3.0 shader must keep interleavedGradientNoise jitter", "interleavedGradientNoise" in es3Fs)
        assertTrue("ES 3.0 shader must bound loop to MAX_SAMPLES = 16", "const int MAX_SAMPLES = 16;" in es3Fs)
        val cutoffIdx = es3Fs.indexOf("if (verticalMask <= 0.001 || dist >= MAX_RADIAL_DIST)")
        val loopIdx = es3Fs.indexOf("for (int i = 0; i < MAX_SAMPLES; i++)")
        assertTrue("ES 3.0 shader must discard before raymarch loop on radial cutoff / verticalMask", cutoffIdx >= 0 && loopIdx > cutoffIdx)

        val es2Fs = buildGlesGodRaysShader(isEs3 = false).fragmentSource
        assertTrue("ES 2.0 shader must keep early radial cutoff", "if (verticalMask <= 0.001 || dist >= MAX_RADIAL_DIST)" in es2Fs)
        assertFalse("ES 2.0 shader must not sample uSceneDepthMap", "uSceneDepthMap" in es2Fs)
        assertFalse("ES 2.0 shader must not declare uCompositeMode", "uCompositeMode" in es2Fs)
    }

    @Test
    fun `updateGlesAdaptiveExposure meters local lights and probe ambiance at frame cadence while preserving Phototools override`() {
        val dt = 1f / 60f
        val noonLighting = Lighting().apply {
            ambient = floatArrayOf(0.35f, 0.38f, 0.45f)
            lightColor = floatArrayOf(0.9f, 0.85f, 0.75f)
            sky = floatArrayOf(0.36f, 0.56f, 0.86f)
        }
        val nightLighting = Lighting().apply {
            ambient = floatArrayOf(0.01f, 0.01f, 0.015f)
            lightColor = floatArrayOf(0.008f, 0.008f, 0.015f)
            sky = floatArrayOf(0.01f, 0.015f, 0.04f)
        }

        // Entering a shaded probe-enclosed room under bright noon sky (GLES sky fallback via localProbeAmbiance)
        // smoothly raises AdaptiveExposure.ev frame by frame without waiting for 2 Hz env sync.
        val glesExposure = AdaptiveExposure()
        var prevEv = glesExposure.ev
        repeat(60) {
            val _ = updateGlesAdaptiveExposure(
                lighting = noonLighting,
                adaptiveExposure = glesExposure,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
                probeSh = null,
                localProbeAmbiance = 0.1f,
                localLightLuminance = 0f,
            )
            assertTrue("EV should rise monotonically into shaded interior", glesExposure.ev >= prevEv)
            prevEv = glesExposure.ev
        }
        assertTrue("Expected positive EV after 1s inside shaded probe on GLES", glesExposure.ev > 0.25f)

        // Exiting back outdoors converges smoothly back to the noon sky baseline.
        val indoorEv = glesExposure.ev
        repeat(120) {
            val _ = updateGlesAdaptiveExposure(
                lighting = noonLighting,
                adaptiveExposure = glesExposure,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
                probeSh = null,
                localProbeAmbiance = LocalReflectionProbeAmbiance.OUTDOOR_AMBIANCE,
                localLightLuminance = 0f,
            )
        }
        assertTrue("Exiting to outdoor noon sky should reduce EV", glesExposure.ev < indoorEv)
        assertTrue("Outdoor noon sky should settle at or below 0 EV", glesExposure.ev <= 0f)

        // Approaching bright budgeted GLES local lights in a dark night scene lowers exposure smoothly.
        val nightExposure = AdaptiveExposure()
        repeat(180) {
            val _ = updateGlesAdaptiveExposure(
                lighting = nightLighting,
                adaptiveExposure = nightExposure,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
            )
        }
        assertTrue("Dark night room should start at positive EV", nightExposure.ev > 0.5f)

        val nightclubLights = listOf(
            GlesLightUniform(x = 2f, y = 0f, z = 0f, radius = 10f, r = 1f, g = 1f, b = 1f, intensity = 1f),
            GlesLightUniform(x = 2.5f, y = 0.5f, z = 0f, radius = 10f, r = 1f, g = 0.9f, b = 0.85f, intensity = 1f),
        )
        val localLum = glesLocalLightsExposureLuminance(
            lights = nightclubLights,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            fwdX = 1f,
            fwdY = 0f,
            fwdZ = 0f,
        )
        assertTrue(
            "Expected GLES local light luminance above reference, got $localLum",
            localLum > AdaptiveExposure.REFERENCE_LUMINANCE,
        )
        repeat(60) {
            val _ = updateGlesAdaptiveExposure(
                lighting = nightLighting,
                adaptiveExposure = nightExposure,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
                localLightLuminance = localLum,
            )
        }
        assertTrue("Bright local lights must pull GLES adaptive EV negative", nightExposure.ev < 0f)

        // Phototools manual exposure override bypasses EEP v2 bounds identically on GLES and Filament.
        val eepV2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to -2.0,
                "hdr_max" to 3.0,
                "hdr_offset" to 1.5,
            ),
        )
        val overrideLook = CinematicLookSettings.DEFAULT.copy(exposureEv = 0.5f)
        assertTrue(CinematicLook.hasPhototoolsExposureOverride(overrideLook))
        val overrideDisabledEv = updateGlesAdaptiveExposure(
            lighting = nightLighting,
            adaptiveExposure = nightExposure,
            adaptiveExposureEnabled = false,
            dtSeconds = dt,
            sky = eepV2Sky,
            look = overrideLook,
        )
        assertEquals(0f, overrideDisabledEv, 1e-6f)
        assertEquals(0f, nightExposure.ev, 1e-6f)

        // Filament updateAdaptiveExposureForSky with probe SH override raises EV smoothly across frames.
        val filamentExposure = AdaptiveExposure()
        val darkProbeSh = FloatArray(27).apply {
            this[0] = 0.03f
            this[1] = 0.03f
            this[2] = 0.04f
        }
        val filamentProxy = localExposureLuminanceProxy(
            ambient = noonLighting.ambient,
            lightColor = noonLighting.lightColor,
            probeSh = darkProbeSh,
            localProbeAmbiance = 0f,
        )
        var lastFilamentEv = 0f
        repeat(180) {
            lastFilamentEv = updateAdaptiveExposureForSky(
                adaptiveExposure = filamentExposure,
                enabled = true,
                lighting = noonLighting,
                dtSeconds = dt,
                sky = eepV2Sky,
                look = CinematicLookSettings.DEFAULT,
                luminanceProxyOverride = filamentProxy,
            )
        }
        assertTrue("Filament probe SH metering should adapt smoothly above EEP offset, got $lastFilamentEv", lastFilamentEv > 1.5f)
    }

    @Test
    fun `isGlesWeatherPassAllowed allows capped weather on CONSTRAINED while keeping optional post disabled`() {
        for (tier in DeviceTier.entries) {
            val governor = AdaptiveFrameGovernor(deviceTier = tier)
            val recordedBudget = governor.recordFrameTimeNanos(
                frameDurationNanos = 10_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            val fullBudget = recordedBudget.copy(
                tier = BudgetTier.FULL,
                weatherDropScale = 1.0f,
                allowOptionalPostFx = true,
            )
            val effectsBudget = SharedEffectsBudgetResolver.resolve(
                preset = GraphicsPreset.HIGH,
                deviceTier = tier,
                drawDistanceMeters = 128f,
                governorBudget = fullBudget,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            val hwCaps = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = false,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertTrue(
                "Shared effects budget must allow weather on $tier when unthrottled",
                effectsBudget.allowWeather,
            )
            assertTrue(
                "isGlesWeatherPassAllowed must allow weather on $tier when unthrottled on hardware GPU",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = effectsBudget.allowWeather,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    gpuOverloaded = false,
                    allowOffscreenPostProcessing = hwCaps.allowOffscreenPostProcessing,
                ),
            )
            if (tier == DeviceTier.CONSTRAINED) {
                assertEquals(
                    "CONSTRAINED weather drops must preserve the 256-drop ceiling at FULL budget",
                    256,
                    effectsBudget.maxWeatherDrops,
                )
                assertEquals(
                    DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED).maxWeatherDrops,
                    effectsBudget.maxWeatherDrops,
                )
                val balancedEffects = SharedEffectsBudgetResolver.resolve(
                    preset = GraphicsPreset.HIGH,
                    deviceTier = tier,
                    drawDistanceMeters = 128f,
                    governorBudget = recordedBudget.copy(tier = BudgetTier.BALANCED, weatherDropScale = 0.5f),
                    batterySaverEnabled = false,
                    thermalPressure = ThermalPressure.NONE,
                )
                assertEquals(
                    "CONSTRAINED weather drops must preserve adaptive scaling at BALANCED budget",
                    128,
                    balancedEffects.maxWeatherDrops,
                )
                assertTrue(
                    "isGlesWeatherPassAllowed must remain enabled on CONSTRAINED at BALANCED budget",
                    isGlesWeatherPassAllowed(
                        allowWeatherBudget = balancedEffects.allowWeather,
                        batterySaverEnabled = false,
                        thermalThrottling = false,
                        gpuOverloaded = false,
                        allowOffscreenPostProcessing = hwCaps.allowOffscreenPostProcessing,
                    ),
                )
                assertFalse(
                    "isGlesOptionalPostAllowed must remain disabled on CONSTRAINED",
                    isGlesOptionalPostAllowed(
                        batterySaverEnabled = false,
                        deviceTier = tier,
                        allowOptionalPostFx = fullBudget.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = false,
                    ),
                )
            }
        }
    }

    @Test
    fun `isGlesWeatherPassAllowed sheds under disabled budget, battery saver, thermal throttling, GPU overload, and software renderer`() {
        for (tier in DeviceTier.entries) {
            val governor = AdaptiveFrameGovernor(deviceTier = tier)
            val fullBudget = governor.recordFrameTimeNanos(
                frameDurationNanos = 10_000_000L,
                targetFps = 60f,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            val effectsBudget = SharedEffectsBudgetResolver.resolve(
                preset = GraphicsPreset.HIGH,
                deviceTier = tier,
                drawDistanceMeters = 128f,
                governorBudget = fullBudget,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            val swCaps = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = true,
                maxTextureSize = 4096,
                deviceTier = tier,
            )

            assertFalse(
                "Weather gate must shed on $tier when allowWeatherBudget is false",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = false,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    gpuOverloaded = false,
                    allowOffscreenPostProcessing = true,
                ),
            )
            assertFalse(
                "Weather gate must shed on $tier under Battery Saver",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = effectsBudget.allowWeather,
                    batterySaverEnabled = true,
                    thermalThrottling = false,
                    gpuOverloaded = false,
                    allowOffscreenPostProcessing = true,
                ),
            )
            for (thermalTier in listOf(ThermalHeadroomTier.PRE_THROTTLE, ThermalHeadroomTier.THROTTLED)) {
                assertFalse(
                    "Weather gate must shed on $tier under $thermalTier",
                    isGlesWeatherPassAllowed(
                        allowWeatherBudget = effectsBudget.allowWeather,
                        batterySaverEnabled = false,
                        thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL,
                        gpuOverloaded = false,
                        allowOffscreenPostProcessing = true,
                    ),
                )
            }
            assertFalse(
                "Weather gate must shed on $tier under GPU overload",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = effectsBudget.allowWeather,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    gpuOverloaded = true,
                    allowOffscreenPostProcessing = true,
                ),
            )
            assertFalse(
                "Weather gate must shed on $tier on software renderer",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = effectsBudget.allowWeather,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    gpuOverloaded = false,
                    allowOffscreenPostProcessing = swCaps.allowOffscreenPostProcessing,
                ),
            )

            // CONSERVE governor budget disables effectsBudget.allowWeather, which also closes the gate.
            val conserveBudget = fullBudget.copy(
                tier = BudgetTier.CONSERVE,
                weatherDropScale = 0f,
                allowOptionalPostFx = false,
            )
            val conserveEffects = SharedEffectsBudgetResolver.resolve(
                preset = GraphicsPreset.HIGH,
                deviceTier = tier,
                drawDistanceMeters = 128f,
                governorBudget = conserveBudget,
                batterySaverEnabled = false,
                thermalPressure = ThermalPressure.NONE,
            )
            assertFalse("CONSERVE budget must disable effectsBudget.allowWeather on $tier", conserveEffects.allowWeather)
            assertFalse(
                "Weather gate must shed on $tier under CONSERVE budget",
                isGlesWeatherPassAllowed(
                    allowWeatherBudget = conserveEffects.allowWeather,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                    gpuOverloaded = false,
                    allowOffscreenPostProcessing = true,
                ),
            )
        }
    }
}
