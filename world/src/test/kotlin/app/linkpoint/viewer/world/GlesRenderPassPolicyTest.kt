package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BOUNCE_LIGHT_TINT
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.ExposureLightSnapshot
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesParticleDepthSource
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.buildGlesGodRaysShader
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.resolveGlesAdaptiveExposureEnabled
import app.linkpoint.viewer.world.gles.resolveGlesGodRaysDepthPlan
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenPostProgram
import app.linkpoint.viewer.world.gles.resolveGlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.gles.shouldRunGlesShaderWarmup
import app.linkpoint.viewer.world.gles.shouldUseGlesGodRaysDepthOcclusion
import app.linkpoint.viewer.world.gles.syncGlesAdaptiveExposureFrame
import app.linkpoint.viewer.world.gles.syncGlesBounceLight
import app.linkpoint.viewer.world.gles.syncGlesInteriorLighting
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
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
                val thermalThrottling = thermalTier != ThermalHeadroomTier.NORMAL
                assertFalse(
                    "isGlesOptionalPostAllowed must shed on $deviceTier under $thermalTier",
                    isGlesOptionalPostAllowed(
                        batterySaverEnabled = false,
                        deviceTier = deviceTier,
                        allowOptionalPostFx = balanced.allowOptionalPostFx,
                        gpuOverloaded = false,
                        thermalThrottling = thermalThrottling,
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
    fun `Filament and GLES frame-cadence exposure helpers adapt to shaded probe SH and bright local lights without waiting for env sync`() {
        val brightDayLighting = Lighting().apply {
            ambient = floatArrayOf(0.35f, 0.38f, 0.45f)
            lightColor = floatArrayOf(0.9f, 0.85f, 0.75f)
            sky = floatArrayOf(0.36f, 0.56f, 0.86f)
        }
        val darkRoomSh = FloatArray(27).apply {
            this[0] = 0.05f
            this[1] = 0.05f
            this[2] = 0.05f
        }
        val defaultSky = Env.normalizeSky(emptyMap())
        val filamentExposure = AdaptiveExposure()
        val glesExposure = AdaptiveExposure()
        val dt = 1f / 60f

        // Entering a shaded probe-enclosed room under bright noon sky lifts EV smoothly at 60 Hz.
        var filamentEv = 0f
        var glesEv = 0f
        repeat(90) {
            filamentEv = updateAdaptiveExposureForSky(
                adaptiveExposure = filamentExposure,
                enabled = true,
                lighting = brightDayLighting,
                dtSeconds = dt,
                sky = defaultSky,
                look = CinematicLookSettings.DEFAULT,
                probeShIrradiance = darkRoomSh,
                localProbeAmbiance = 0.05f,
                localLightsLuminance = 0f,
            )
            glesEv = syncGlesAdaptiveExposureFrame(
                lighting = brightDayLighting,
                adaptiveExposure = glesExposure,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
                sky = defaultSky,
                look = CinematicLookSettings.DEFAULT,
                probeShIrradiance = null,
                localProbeAmbiance = 0.05f,
                activeLights = emptyList(),
            )
        }
        assertTrue("Filament EV should lift inside shaded probe room, got $filamentEv", filamentEv > 0.35f)
        assertTrue("GLES EV should lift via localProbeAmbiance fallback, got $glesEv", glesEv > 0.35f)

        // Approaching bright budgeted local lights in a dark night scene lowers EV smoothly on both backends.
        val nightLighting = Lighting().apply {
            ambient = floatArrayOf(0.01f, 0.01f, 0.02f)
            lightColor = floatArrayOf(0.02f, 0.02f, 0.03f)
            sky = floatArrayOf(0.01f, 0.02f, 0.05f)
        }
        val filamentNight = AdaptiveExposure()
        val glesNight = AdaptiveExposure()
        val lightSnapshot = ExposureLightSnapshot().apply {
            add(x = 1.5f, y = 0f, z = 0f, colorR = 1f, colorG = 1f, colorB = 1f, intensity = 1f, radius = 10f, falloff = 0.5f)
            add(x = 2.0f, y = 0.5f, z = 0f, colorR = 1f, colorG = 0.95f, colorB = 0.85f, intensity = 1f, radius = 10f, falloff = 0.5f)
        }
        val glesLights = listOf(
            GlesLightUniform(x = 1.5f, y = 0f, z = 0f, radius = 10f, r = 1f, g = 1f, b = 1f, intensity = 1f, falloff = 0.5f),
            GlesLightUniform(x = 2.0f, y = 0.5f, z = 0f, radius = 10f, r = 1f, g = 0.95f, b = 0.85f, intensity = 1f, falloff = 0.5f),
        )
        var filNightEv = 0f
        var glesNightEv = 0f
        repeat(60) {
            val localLum = lightSnapshot.estimateLuminance(0f, 0f, 0f, 1f, 0f, 0f)
            filNightEv = updateAdaptiveExposureForSky(
                adaptiveExposure = filamentNight,
                enabled = true,
                lighting = nightLighting,
                dtSeconds = dt,
                sky = defaultSky,
                look = CinematicLookSettings.DEFAULT,
                localLightsLuminance = localLum,
            )
            glesNightEv = syncGlesAdaptiveExposureFrame(
                lighting = nightLighting,
                adaptiveExposure = glesNight,
                adaptiveExposureEnabled = true,
                dtSeconds = dt,
                sky = defaultSky,
                look = CinematicLookSettings.DEFAULT,
                activeLights = glesLights,
                cameraX = 0f,
                cameraY = 0f,
                cameraZ = 0f,
                cameraForwardX = 1f,
                cameraForwardY = 0f,
                cameraForwardZ = 0f,
            )
        }
        assertTrue("Bright local lights in dark night scene must lower Filament EV, got $filNightEv", filNightEv < -0.3f)
        assertEquals("Filament and GLES local-light metering should match", filNightEv, glesNightEv, 1e-4f)
    }

    @Test
    fun `syncGlesBounceLight and syncGlesAdaptiveExposureFrame remain decoupled and preserve Phototools override`() {
        val lighting = Lighting().apply {
            ambient = floatArrayOf(0.05f, 0.05f, 0.06f)
            lightColor = floatArrayOf(0.9f, 0.85f, 0.75f)
            sky = floatArrayOf(0.36f, 0.56f, 0.86f)
        }
        val bounce = BounceLight()
        val exposure = AdaptiveExposure()

        // BounceLight updates Lighting.ambient without touching AdaptiveExposure.
        syncGlesBounceLight(lighting, bounce, BOUNCE_LIGHT_TINT, dtSeconds = 1f)
        assertTrue("Bounce tint should lift dark ambient", lighting.ambient[2] > 0.06f)
        assertEquals("Bounce sync must not step AdaptiveExposure", 0f, exposure.ev, 1e-6f)

        val ambientAfterBounce = lighting.ambient.copyOf()
        val eepV2Sky = Env.normalizeSky(
            mapOf(
                "sky_version" to 2,
                "hdr_min" to -2.0,
                "hdr_max" to 3.0,
                "hdr_offset" to 1.25,
            ),
        )
        val phototoolsOverrideLook = CinematicLookSettings(exposureEv = 0.75f)
        // Phototools manual exposure override disables EEP v2 static offset while adaptive exposure is off.
        val overrideEv = syncGlesAdaptiveExposureFrame(
            lighting = lighting,
            adaptiveExposure = exposure,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f / 60f,
            sky = eepV2Sky,
            look = phototoolsOverrideLook,
        )
        assertEquals(0f, overrideEv, 1e-6f)
        assertEquals(0f, exposure.ev, 1e-6f)
        assertEquals("Per-frame exposure helper must not mutate Lighting.ambient", ambientAfterBounce[0], lighting.ambient[0], 1e-6f)
    }
}
