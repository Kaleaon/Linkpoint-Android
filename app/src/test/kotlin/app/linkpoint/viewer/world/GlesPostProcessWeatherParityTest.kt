package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.DofFocusMode
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.UnifiedPresetSkipReason
import app.linkpoint.viewer.resolvePostFxBlockReason
import app.linkpoint.viewer.ui.PhototoolsCapabilityMode
import app.linkpoint.viewer.ui.resolvePhototoolsBackendCapability
import app.linkpoint.viewer.world.gles.GLES_GOD_RAYS_MIN_STRENGTH
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.modulateSunLightForLightning
import app.linkpoint.viewer.world.gles.resolveEffectiveGlesCinematicGrade
import app.linkpoint.viewer.world.gles.resolveEffectiveGlesRenderFilter
import app.linkpoint.viewer.world.gles.resolveGlesClearColor
import app.linkpoint.viewer.world.gles.shouldDrawGlesGodRays
import app.linkpoint.viewer.world.shared.BudgetTier
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Unit and UI contract tests for full OpenGL ES post-processing grading, DoF bokeh,
 * studio backdrops, avatar isolation, dynamic weather precipitation, and PhototoolsDrawer
 * capability gating.
 */
class GlesPostProcessWeatherParityTest {
    private fun readAppSource(relPath: String): String {
        val candidates = listOf(File(relPath), File("app", relPath), File("../world", relPath), File("world", relPath))
        val file =
            candidates.firstOrNull { it.exists() }
                ?: error("Could not locate $relPath from ${File(".").absolutePath}")
        if (file.name == "GlesWorldRenderer.kt") {
            return KotlinPackageSourceLookup.readPackageSource("world", "app.linkpoint.viewer.world.gles")
        }
        return file.readText()
    }

    private fun sampleAuroraFrame(bloomEnabled: Boolean = true) = AuroraAtmosphere.evaluate(
        sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
        cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
        aspectRatio = 16f / 9f,
        waterHeight = 20f,
        timeSeconds = 1.0f,
        glowEnabled = bloomEnabled,
    )

    @Test
    fun postBloomUniformResolutionMapsAllResolvedCinematicGradeFields() {
        val settings =
            CinematicLookSettings(
                lookFilter = PhotoLookFilter.GOLDEN_FILM,
                toneMapper = ToneMapperCurve.FILMIC,
                exposureEv = 0.5f,
                contrast = 1.15f,
                saturation = 1.2f,
                temperature = 0.25f,
                tint = -0.15f,
                shadowsBalance = -0.4f,
                midtonesBalance = 0.2f,
                highlightsBalance = 0.6f,
                dofEnabled = true,
                dofFocusDistanceMeters = 6.5f,
                dofApertureFStop = 2.0f,
                vignetteEnabled = true,
                vignetteMidPoint = 0.62f,
                vignetteRoundness = 0.78f,
                vignetteFeather = 0.42f,
                bloomAnamorphism = 2.25f,
                bloomLensFlare = true,
            )
        val grade = CinematicLook.resolve(settings)
        val threeWay = CinematicLook.threeWayWeights(grade)
        val aurora = sampleAuroraFrame(bloomEnabled = true)

        val uniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = aurora,
                grade = grade,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                batterySaverEnabled = false,
                cameraNear = 0.1f,
                cameraFar = 1000f,
                isHdrColorTargetActive = true,
            )

        assertTrue(uniforms.offscreenEnabled)
        assertTrue(uniforms.bloomActive)
        assertEquals(aurora.bloomStrength, uniforms.bloomStrength, 1e-4f)
        assertEquals(2.25f, uniforms.bloomAnamorphism, 1e-4f)
        assertTrue(uniforms.bloomLensFlare)
        assertEquals(GlesPostBloomPass.TONE_MAPPER_FILMIC, uniforms.toneMapperId)
        assertEquals(grade.exposureEv, uniforms.gradeExposureEv, 1e-4f)
        assertEquals(grade.contrast, uniforms.contrast, 1e-4f)
        assertEquals(grade.saturation, uniforms.saturation, 1e-4f)
        assertEquals(grade.temperature, uniforms.temperature, 1e-4f)
        assertEquals(grade.tint, uniforms.tint, 1e-4f)
        assertArrayEquals(threeWay.shadows, uniforms.shadowsBalance, 1e-4f)
        assertArrayEquals(threeWay.midtones, uniforms.midtonesBalance, 1e-4f)
        assertArrayEquals(threeWay.highlights, uniforms.highlightsBalance, 1e-4f)
        assertArrayEquals(threeWay.ranges, uniforms.threeWayRanges, 1e-4f)
        assertTrue(uniforms.vignetteEnabled)
        assertEquals(0.62f, uniforms.vignetteMidPoint, 1e-4f)
        assertEquals(0.78f, uniforms.vignetteRoundness, 1e-4f)
        assertEquals(0.42f, uniforms.vignetteFeather, 1e-4f)
        assertTrue(uniforms.dofActive)
        assertEquals(grade.dofFocusDistanceMeters, uniforms.dofFocusDistanceMeters, 1e-4f)
        assertEquals(grade.dofCocScale, uniforms.dofCocScale, 1e-4f)
        assertEquals(0.1f, uniforms.cameraNear, 1e-4f)
        assertEquals(1000f, uniforms.cameraFar, 1e-4f)
        assertTrue(uniforms.hdrInputActive)

        // Enabling Vignette alone activates offscreen post-processing in both HDR and GL_RGBA8 SDR modes.
        val vignetteOnlyGrade = CinematicLook.resolve(CinematicLookSettings(vignetteEnabled = true))
        val noBloomAurora = sampleAuroraFrame(bloomEnabled = false)
        val vignetteHdr =
            GlesPostBloomPass.resolveUniforms(
                frame = noBloomAurora,
                grade = vignetteOnlyGrade,
                isEs3 = true,
                isHdrColorTargetActive = true,
            )
        assertTrue(vignetteHdr.offscreenEnabled)
        assertTrue(vignetteHdr.vignetteEnabled)
        assertFalse(vignetteHdr.bloomActive)
        assertFalse(vignetteHdr.bloomLensFlare)
        assertTrue(vignetteHdr.hdrInputActive)

        val vignetteSdr =
            GlesPostBloomPass.resolveUniforms(
                frame = noBloomAurora,
                grade = vignetteOnlyGrade,
                isEs3 = true,
                isHdrColorTargetActive = false,
            )
        assertTrue(vignetteSdr.offscreenEnabled)
        assertTrue(vignetteSdr.vignetteEnabled)
        assertFalse(vignetteSdr.hdrInputActive)

        // Tone mapper curve mapping for all eight curves.
        assertEquals(GlesPostBloomPass.TONE_MAPPER_NEUTRAL, GlesPostBloomPass.toneMapperId(ToneMapperCurve.NEUTRAL))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_ACES, GlesPostBloomPass.toneMapperId(ToneMapperCurve.ACES))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_FILMIC, GlesPostBloomPass.toneMapperId(ToneMapperCurve.FILMIC))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_LINEAR, GlesPostBloomPass.toneMapperId(ToneMapperCurve.LINEAR))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_AGX, GlesPostBloomPass.toneMapperId(ToneMapperCurve.AGX))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_AGX_PUNCHY, GlesPostBloomPass.toneMapperId(ToneMapperCurve.AGX_PUNCHY))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_AGX_GOLDEN, GlesPostBloomPass.toneMapperId(ToneMapperCurve.AGX_GOLDEN))
        assertEquals(GlesPostBloomPass.TONE_MAPPER_PBR_NEUTRAL, GlesPostBloomPass.toneMapperId(ToneMapperCurve.PBR_NEUTRAL))
    }

    @Test
    fun postBloomUniformsTrackAutoFocusFreezeLockedAndRespectGuards() {
        val aurora = sampleAuroraFrame(bloomEnabled = false)

        // AUTO mode uses live camera target distance on GLES3.
        val autoGrade = CinematicLook.resolve(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.AUTO,
                dofFocusDistanceMeters = 4.0f,
            ),
        )
        val autoUniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = autoGrade,
            isEs3 = true,
            depthTexAvailable = true,
            batterySaverEnabled = false,
            cameraTargetDistanceMeters = 3.4f,
        )
        assertTrue(autoUniforms.dofActive)
        assertEquals(3.4f, autoUniforms.dofFocusDistanceMeters, 1e-4f)

        // LOCKED mode keeps frozen distance regardless of camera target distance.
        val lockedGrade = CinematicLook.resolve(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.LOCKED,
                dofFocusDistanceMeters = 3.4f,
            ),
        )
        val lockedUniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = lockedGrade,
            isEs3 = true,
            depthTexAvailable = true,
            batterySaverEnabled = false,
            cameraTargetDistanceMeters = 14.0f,
        )
        assertTrue(lockedUniforms.dofActive)
        assertEquals(3.4f, lockedUniforms.dofFocusDistanceMeters, 1e-4f)

        // MANUAL mode keeps explicit manual slider distance.
        val manualGrade = CinematicLook.resolve(
            CinematicLookSettings(
                dofEnabled = true,
                dofFocusMode = DofFocusMode.MANUAL,
                dofFocusDistanceMeters = 9.0f,
            ),
        )
        val manualUniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = manualGrade,
            isEs3 = true,
            depthTexAvailable = true,
            batterySaverEnabled = false,
            cameraTargetDistanceMeters = 2.0f,
        )
        assertTrue(manualUniforms.dofActive)
        assertEquals(9.0f, manualUniforms.dofFocusDistanceMeters, 1e-4f)

        // Battery saver and GLES2 fallback remain no-ops (dofActive = false, ignores live target).
        val batterySaverUniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = autoGrade,
            isEs3 = true,
            depthTexAvailable = true,
            batterySaverEnabled = true,
            cameraTargetDistanceMeters = 12.0f,
        )
        assertFalse(batterySaverUniforms.dofActive)
        assertEquals(autoGrade.dofFocusDistanceMeters, batterySaverUniforms.dofFocusDistanceMeters, 1e-4f)

        val gles2Uniforms = GlesPostBloomPass.resolveUniforms(
            frame = aurora,
            grade = autoGrade,
            isEs3 = false,
            depthTexAvailable = false,
            batterySaverEnabled = false,
            cameraTargetDistanceMeters = 12.0f,
        )
        assertFalse(gles2Uniforms.dofActive)
        assertEquals(autoGrade.dofFocusDistanceMeters, gles2Uniforms.dofFocusDistanceMeters, 1e-4f)
    }

    @Test
    fun postBloomUniformResolutionActivatesOffscreenForGradeOnlyAndFallsBackCleanly() {
        val gradeOnly =
            CinematicLook.resolve(
                CinematicLookSettings(
                    toneMapper = ToneMapperCurve.ACES,
                    dofEnabled = true,
                ),
            )
        val noBloomAurora = sampleAuroraFrame(bloomEnabled = false)

        // Grade active on ES 3.0 activates offscreen even when bloom is disabled.
        val gradeOnlyUniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = noBloomAurora,
                grade = gradeOnly,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                batterySaverEnabled = false,
            )
        assertTrue(gradeOnlyUniforms.offscreenEnabled)
        assertFalse(gradeOnlyUniforms.bloomActive)
        assertEquals(0f, gradeOnlyUniforms.bloomStrength, 1e-4f)
        assertTrue(gradeOnlyUniforms.dofActive)

        // Depth texture rejected on ES 3.0: keeps offscreen grading active, disables DoF cleanly.
        val noDepthTexUniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = noBloomAurora,
                grade = gradeOnly,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = false,
                batterySaverEnabled = false,
            )
        assertTrue(noDepthTexUniforms.offscreenEnabled)
        assertFalse(noDepthTexUniforms.dofActive)

        // ES 2.0 fallback: disables offscreen pass, bloom, and DoF.
        val es2Uniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = sampleAuroraFrame(bloomEnabled = true),
                grade = gradeOnly,
                isEs3 = false,
                fboBroken = false,
                depthTexAvailable = false,
                batterySaverEnabled = false,
            )
        assertFalse(es2Uniforms.offscreenEnabled)
        assertFalse(es2Uniforms.bloomActive)
        assertFalse(es2Uniforms.dofActive)
        assertEquals(0f, es2Uniforms.bloomStrength, 1e-4f)

        // fboBroken fallback: disables offscreen pass, bloom, and DoF.
        val brokenFboUniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = sampleAuroraFrame(bloomEnabled = true),
                grade = gradeOnly,
                isEs3 = true,
                fboBroken = true,
                depthTexAvailable = true,
                batterySaverEnabled = false,
            )
        assertFalse(brokenFboUniforms.offscreenEnabled)
        assertFalse(brokenFboUniforms.bloomActive)
        assertFalse(brokenFboUniforms.dofActive)

        // Battery Saver fallback: disables offscreen pass, bloom, and DoF.
        val batterySaverUniforms =
            GlesPostBloomPass.resolveUniforms(
                frame = sampleAuroraFrame(bloomEnabled = true),
                grade = gradeOnly,
                isEs3 = true,
                fboBroken = false,
                depthTexAvailable = true,
                batterySaverEnabled = true,
            )
        assertFalse(batterySaverUniforms.offscreenEnabled)
        assertFalse(batterySaverUniforms.bloomActive)
        assertFalse(batterySaverUniforms.dofActive)
    }

    @Test
    fun glesRendererHelpersHonorStudioBackdropIsolateSelfOnlyAndWeatherEvaluation() {
        val worldSky = floatArrayOf(0.55f, 0.72f, 0.92f)
        assertArrayEquals(worldSky, resolveGlesClearColor(StudioBackdropMode.WORLD, worldSky), 1e-4f)
        val studioBlack = resolveGlesClearColor(StudioBackdropMode.STUDIO_BLACK, worldSky)
        assertArrayEquals(
            floatArrayOf(
                StudioBackdropMode.STUDIO_BLACK.clearR,
                StudioBackdropMode.STUDIO_BLACK.clearG,
                StudioBackdropMode.STUDIO_BLACK.clearB,
            ),
            studioBlack,
            1e-4f,
        )
        val chromaGreen = resolveGlesClearColor(StudioBackdropMode.CHROMA_GREEN, worldSky)
        assertArrayEquals(
            floatArrayOf(
                StudioBackdropMode.CHROMA_GREEN.clearR,
                StudioBackdropMode.CHROMA_GREEN.clearG,
                StudioBackdropMode.CHROMA_GREEN.clearB,
            ),
            chromaGreen,
            1e-4f,
        )

        // isolateSelfOnly derives isolated filter hiding sky, water, and terrain when no debug isolation is active.
        val base = RenderDebugFilter()
        val isolated = resolveEffectiveGlesRenderFilter(base, isolateSelfOnly = true, ownLocalId = 42L)
        assertEquals(42L, isolated.isolatedLocalId)
        assertFalse(isolated.showSky)
        assertFalse(isolated.showWater)
        assertFalse(isolated.showTerrain)

        // Explicit debug isolation takes precedence over isolateSelfOnly.
        val explicitDebug = base.copy(isolatedLocalId = 99L, showSky = true, showWater = true, showTerrain = true)
        assertEquals(
            explicitDebug,
            resolveEffectiveGlesRenderFilter(explicitDebug, isolateSelfOnly = true, ownLocalId = 42L),
        )

        // Disabled isolateSelfOnly or null ownLocalId leaves base filter untouched.
        assertEquals(base, resolveEffectiveGlesRenderFilter(base, isolateSelfOnly = false, ownLocalId = 42L))
        assertEquals(base, resolveEffectiveGlesRenderFilter(base, isolateSelfOnly = true, ownLocalId = null))

        // WeatherEngine evaluation and lightning sun modulation.
        val storm = WeatherPreset.THUNDERSTORM.toSettings(shelterCullingEnabled = true)
        val openFrame =
            WeatherEngine.evaluate(
                settings = storm,
                cameraEye = Vec3(128f, 128f, 28f),
                waterHeight = 20f,
                timeSeconds = 0.25f,
                overheadRoofDetected = false,
            )
        assertEquals(PrecipitationKind.RAIN, openFrame.precipitationKind)
        assertTrue(openFrame.isPrecipitationVisible)
        assertTrue(openFrame.lightningFlashIntensity > 0.1f)

        val shelteredFrame =
            WeatherEngine.evaluate(
                settings = storm,
                cameraEye = Vec3(128f, 128f, 28f),
                waterHeight = 20f,
                timeSeconds = 0.25f,
                overheadRoofDetected = true,
            )
        assertTrue(shelteredFrame.sheltered)
        assertFalse(shelteredFrame.isPrecipitationVisible)

        val baseSun = floatArrayOf(1.0f, 0.9f, 0.8f)
        val calmSun = modulateSunLightForLightning(baseSun, 0f)
        assertArrayEquals(baseSun, calmSun, 1e-4f)
        val flashSun = modulateSunLightForLightning(baseSun, openFrame.lightningFlashIntensity)
        assertTrue(flashSun[0] > baseSun[0])
        assertTrue(flashSun[1] > baseSun[1])
        assertTrue(flashSun[2] > baseSun[2])

        // Verify GlesWorldRenderer wires evaluateWeatherForFrame, latestWeatherFrame, studioBackdrop, and isolateSelfOnly.
        val glesRendererSrc = readAppSource("../world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRenderer.kt")
        assertTrue(glesRendererSrc.contains("WeatherEngine.evaluate("))
        assertTrue(glesRendererSrc.contains("WeatherEngine.isCameraSheltered("))
        assertTrue(glesRendererSrc.contains("latestWeatherFrame = weatherFrame"))
        assertTrue(glesRendererSrc.contains("env.drawWeatherPrecip("))
        assertTrue(glesRendererSrc.contains("waterHeight = lighting.waterHeight"))
        assertTrue(glesRendererSrc.contains("WeatherRenderer.isCameraUnderwater(viewCamPos[2], lighting.waterHeight)"))
        assertTrue(Regex("""resolveEffectiveGlesCinematicGrade\(\s*look\s*=\s*lookSnap,""").containsMatchIn(glesRendererSrc))
        assertTrue(glesRendererSrc.contains("resolveGlesClearColor(lookSnap.studioBackdrop"))
        assertTrue(
            glesRendererSrc.contains("resolveEffectiveGlesRenderFilter(renderDebugFilter, lookSnap.isolateSelfOnly"),
        )
    }

    @Test
    fun weatherFrameGradingPreservesSkyToneMapperAndExplicitPhototoolsOverride() {
        val sky = Env.normalizeSky(mapOf("sky_version" to 2, "hdr_tonemapper" to 3, "hdr_tonemapper_amount" to 1.0))
        val grade = resolveEffectiveGlesCinematicGrade(
            look = CinematicLookSettings.DEFAULT,
            comparison = CinematicLookComparisonState.DEFAULT,
            sky = sky,
        )
        assertEquals(ToneMapperCurve.AGX, grade.activeGrade.toneMapper)
        assertFalse(grade.activeGrade.colorGradingActive)

        val explicitGrade = resolveEffectiveGlesCinematicGrade(
            look = CinematicLookSettings(toneMapper = ToneMapperCurve.FILMIC),
            comparison = CinematicLookComparisonState.DEFAULT,
            sky = sky,
        )
        assertEquals(ToneMapperCurve.FILMIC, explicitGrade.activeGrade.toneMapper)
    }

    @Test
    fun shadersExposeGradingToneMappersDofAndWeatherPrecipOnBothEs3AndEs2() {
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val postBloom = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3)
            for (fn in listOf(
                "applyToneMap(",
                "applyCinematicGrade(",
                "applyVignette(",
                "computeSignedCoc(",
                "computeCoc(",
                "dofTapWeight(",
                "karisWeight(",
                "sampleLensFlare(",
                "decodeSceneInput(",
                "srgbToLinear(",
                "filmicCurve(",
                "neutralTone(",
                "agxTone(",
                "pbrNeutralTone(",
            )) {
                assertTrue("$label POST_BLOOM must include $fn", postBloom.fragmentSource.contains(fn))
            }
            for (token in listOf(
                "uniform vec4 uVignetteParams;",
                "uniform sampler2D uFlareTex;",
                "uniform float uBloomLensFlare;",
                "uniform float uHdrInput;",
                "uPassMode == 5",
                "sum / max(totalWeight, 1e-4)",
            )) {
                assertTrue("$label POST_BLOOM must include $token", postBloom.fragmentSource.contains(token))
            }

            val weather = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WEATHER_PRECIP, useEs3 = useEs3)
            val expectedDensityDecl = if (useEs3) "uniform highp float uDensity;" else "uniform HIGHP float uDensity;"
            val expectedWaterHeightDecl = if (useEs3) "uniform highp float uWaterHeight;" else "uniform HIGHP float uWaterHeight;"
            assertTrue("$label WEATHER_PRECIP VS must read aSeed", weather.vertexSource.contains("aSeed"))
            assertTrue("$label WEATHER_PRECIP VS must apply wind drift", weather.vertexSource.contains("uWindDrift"))
            assertTrue(
                "$label WEATHER_PRECIP VS must qualify uWaterHeight as $expectedWaterHeightDecl",
                weather.vertexSource.contains(expectedWaterHeightDecl),
            )
            assertTrue(
                "$label WEATHER_PRECIP VS must collapse below-water drops",
                weather.vertexSource.contains("halfDropZ") &&
                    weather.vertexSource.contains("aboveWater = step(uWaterHeight, dropWorld.z + halfDropZ)") &&
                    weather.vertexSource.contains("dropWorld + offset * nearKeep * aboveWater"),
            )
            assertTrue(
                "$label WEATHER_PRECIP FS must qualify uDensity as $expectedDensityDecl",
                weather.fragmentSource.contains(expectedDensityDecl),
            )
            assertTrue(
                "$label WEATHER_PRECIP FS must qualify uWaterHeight as $expectedWaterHeightDecl",
                weather.fragmentSource.contains(expectedWaterHeightDecl),
            )
            assertTrue(
                "$label WEATHER_PRECIP FS must discard fragments below uWaterHeight",
                weather.fragmentSource.contains("if (vWorldPos.z < uWaterHeight) discard;"),
            )
            assertTrue(
                "$label WEATHER_PRECIP FS must modulate lightning boost",
                weather.fragmentSource.contains("uLightningBoost"),
            )
        }
    }

    @Test
    fun phototoolsDrawerBackendCapabilityGatingAndLocalizedStrings() {
        val gles3 =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 0,
                ),
                batterySaverEnabled = false,
            )
        assertEquals(PhototoolsCapabilityMode.GLES3_FULL, gles3.mode)
        assertEquals("OpenGL ES 3.0", gles3.backendLabel)
        assertTrue(gles3.gradingAndDofEnabled)

        val filament =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
            )
        assertEquals(PhototoolsCapabilityMode.FILAMENT_FULL, filament.mode)
        assertEquals("Filament", filament.backendLabel)
        assertTrue(filament.gradingAndDofEnabled)

        val gles2 =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 2,
                    detectedGlesMinor = 0,
                ),
                batterySaverEnabled = false,
            )
        assertEquals(PhototoolsCapabilityMode.GLES2_DIRECT, gles2.mode)
        assertEquals("OpenGL ES 2.0", gles2.backendLabel)
        assertFalse(gles2.gradingAndDofEnabled)

        val batterySaver =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = true,
            )
        assertEquals(PhototoolsCapabilityMode.BATTERY_SAVER, batterySaver.mode)
        assertFalse(batterySaver.gradingAndDofEnabled)

        val thermalFilament =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
                thermalProtectionActive = true,
            )
        assertEquals(PhototoolsCapabilityMode.THERMAL_THROTTLING, thermalFilament.mode)
        assertEquals("Filament", thermalFilament.backendLabel)
        assertFalse(thermalFilament.gradingAndDofEnabled)

        val thermalGles3 =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
                thermalProtectionActive = true,
            )
        assertEquals(PhototoolsCapabilityMode.THERMAL_THROTTLING, thermalGles3.mode)
        assertEquals("OpenGL ES 3.2", thermalGles3.backendLabel)
        assertFalse(thermalGles3.gradingAndDofEnabled)

        val batteryAndThermal =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = true,
                thermalProtectionActive = true,
            )
        assertEquals(PhototoolsCapabilityMode.BATTERY_SAVER, batteryAndThermal.mode)
        assertFalse(batteryAndThermal.gradingAndDofEnabled)

        val constrainedFilament =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
                deviceTier = DeviceTier.CONSTRAINED,
            )
        assertEquals(PhototoolsCapabilityMode.CONSTRAINED_TIER, constrainedFilament.mode)
        assertEquals("Filament", constrainedFilament.backendLabel)
        assertFalse(constrainedFilament.gradingAndDofEnabled)

        val constrainedGles3 =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
                deviceTier = DeviceTier.CONSTRAINED,
            )
        assertEquals(PhototoolsCapabilityMode.CONSTRAINED_TIER, constrainedGles3.mode)
        assertEquals("OpenGL ES 3.2", constrainedGles3.backendLabel)
        assertFalse(constrainedGles3.gradingAndDofEnabled)

        val preThrottleFilament =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.FILAMENT,
                    activeBackend = RenderEngineBackend.FILAMENT,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 2,
                ),
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
                thermalPreThrottle = true,
            )
        assertEquals(PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE, preThrottleFilament.mode)
        assertEquals("Filament", preThrottleFilament.backendLabel)
        assertFalse(preThrottleFilament.gradingAndDofEnabled)

        val preThrottleGles3 =
            resolvePhototoolsBackendCapability(
                status =
                RenderBackendStatus(
                    requestedBackend = RenderEngineBackend.OPENGL_ES,
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                    detectedGlesMajor = 3,
                    detectedGlesMinor = 0,
                ),
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                thermalPreThrottle = true,
            )
        assertEquals(PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE, preThrottleGles3.mode)
        assertEquals("OpenGL ES 3.0", preThrottleGles3.backendLabel)
        assertFalse(preThrottleGles3.gradingAndDofEnabled)

        // Verify shared precedence order matches resolvePostFxBlockReason:
        // battery saver > thermal protection > thermal pre-throttle > constrained tier > GLES2.
        val gles2Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 2,
            detectedGlesMinor = 0,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = true,
                thermalProtectionActive = true,
                thermalPreThrottle = true,
            ),
        )
        assertEquals(
            PhototoolsCapabilityMode.BATTERY_SAVER,
            resolvePhototoolsBackendCapability(
                status = gles2Status,
                batterySaverEnabled = true,
                thermalProtectionActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalPreThrottle = true,
            ).mode,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                thermalProtectionActive = true,
                thermalPreThrottle = true,
            ),
        )
        assertEquals(
            PhototoolsCapabilityMode.THERMAL_THROTTLING,
            resolvePhototoolsBackendCapability(
                status = gles2Status,
                batterySaverEnabled = false,
                thermalProtectionActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalPreThrottle = true,
            ).mode,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = true,
            ),
        )
        assertEquals(
            PhototoolsCapabilityMode.THERMAL_PRE_THROTTLE,
            resolvePhototoolsBackendCapability(
                status = gles2Status,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalPreThrottle = true,
            ).mode,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = false,
            ),
        )
        assertEquals(
            PhototoolsCapabilityMode.CONSTRAINED_TIER,
            resolvePhototoolsBackendCapability(
                status = gles2Status,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalPreThrottle = false,
            ).mode,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = false,
            ),
        )
        assertEquals(
            PhototoolsCapabilityMode.GLES2_DIRECT,
            resolvePhototoolsBackendCapability(
                status = gles2Status,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                deviceTier = DeviceTier.STANDARD,
                thermalPreThrottle = false,
                governorBudgetTier = BudgetTier.CONSERVE,
            ).mode,
        )

        // Governor CONSERVE ranks below GLES 2.0 and splits capability per backend:
        // Filament keeps base LUT Color Grading unlocked while pausing optional DoF/Vignette;
        // OpenGL ES 3.0 pauses all offscreen Look passes.
        val filamentStatus = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
            detectedGlesMajor = 3,
            detectedGlesMinor = 2,
        )
        val gles3Status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.OPENGL_ES,
            activeBackend = RenderEngineBackend.OPENGL_ES,
            detectedGlesMajor = 3,
            detectedGlesMinor = 0,
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED,
            resolvePostFxBlockReason(
                renderBackendStatus = gles2Status,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = false,
                governorConserveActive = true,
            ),
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE,
            resolvePostFxBlockReason(
                renderBackendStatus = filamentStatus,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = false,
                governorConserveActive = true,
            ),
        )
        assertEquals(
            UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE,
            resolvePostFxBlockReason(
                renderBackendStatus = gles3Status,
                deviceTier = DeviceTier.STANDARD,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                thermalPreThrottle = false,
                governorConserveActive = true,
            ),
        )
        val filamentConserve = resolvePhototoolsBackendCapability(
            status = filamentStatus,
            batterySaverEnabled = false,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(PhototoolsCapabilityMode.GOVERNOR_CONSERVE, filamentConserve.mode)
        assertEquals("Filament", filamentConserve.backendLabel)
        assertTrue(filamentConserve.colorGradingEnabled)
        assertFalse(filamentConserve.optionalPostFxEnabled)
        assertFalse(filamentConserve.gradingAndDofEnabled)

        val gles3Conserve = resolvePhototoolsBackendCapability(
            status = gles3Status,
            batterySaverEnabled = false,
            governorBudgetTier = BudgetTier.CONSERVE,
        )
        assertEquals(PhototoolsCapabilityMode.GOVERNOR_CONSERVE, gles3Conserve.mode)
        assertEquals("OpenGL ES 3.0", gles3Conserve.backendLabel)
        assertFalse(gles3Conserve.colorGradingEnabled)
        assertFalse(gles3Conserve.optionalPostFxEnabled)
        assertFalse(gles3Conserve.gradingAndDofEnabled)

        for (nonConserveTier in listOf(BudgetTier.FULL, BudgetTier.BALANCED)) {
            val filamentActive = resolvePhototoolsBackendCapability(
                status = filamentStatus,
                batterySaverEnabled = false,
                governorBudgetTier = nonConserveTier,
            )
            assertEquals(PhototoolsCapabilityMode.FILAMENT_FULL, filamentActive.mode)
            assertTrue(filamentActive.colorGradingEnabled)
            assertTrue(filamentActive.optionalPostFxEnabled)

            val gles3Active = resolvePhototoolsBackendCapability(
                status = gles3Status,
                batterySaverEnabled = false,
                governorBudgetTier = nonConserveTier,
            )
            assertEquals(PhototoolsCapabilityMode.GLES3_FULL, gles3Active.mode)
            assertTrue(gles3Active.colorGradingEnabled)
            assertTrue(gles3Active.optionalPostFxEnabled)
        }

        // Verify PhototoolsDrawer observes both flows, renders capability chip, disables offscreen-only controls,
        // and keeps backdrop, avatar isolation, and weather interactive.
        val drawerSrc = readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsDrawer.kt") + "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsCaptureTab.kt") + "\n" +
            readAppSource("src/main/kotlin/app/linkpoint/viewer/ui/PhototoolsLookTab.kt")
        assertTrue(drawerSrc.contains("host.renderBackendStatus.collectAsStateWithLifecycle()"))
        assertTrue(drawerSrc.contains("host.batterySaverEnabled.collectAsStateWithLifecycle()"))
        assertTrue(drawerSrc.contains("phototools_backend_capability_chip"))
        assertTrue(drawerSrc.contains("phototools_offscreen_disabled_note"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_gles_full"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_gles2_direct"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_battery_saver"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_thermal_pre_throttle"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_constrained_tier"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_backend_governor_conserve"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_es2"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_battery_saver"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_thermal_pre_throttle"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_constrained"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_governor_conserve_filament"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_offscreen_disabled_governor_conserve_gles"))
        assertTrue(drawerSrc.contains("FeatureWorldToolsR.string.phototools_dof_summary"))
        assertFalse(
            "PhototoolsDrawer must not hardcode Filament-only DoF summary",
            drawerSrc.contains("Real-time Filament lens blur"),
        )

        val stringsXml = readAppSource("src/main/res/values/strings.xml")
        assertTrue(stringsXml.contains("name=\"phototools_backend_gles_full\""))
        assertTrue(stringsXml.contains("name=\"phototools_backend_gles2_direct\""))
        assertTrue(stringsXml.contains("name=\"phototools_backend_battery_saver\""))
        assertTrue(stringsXml.contains("name=\"phototools_backend_thermal_pre_throttle\""))
        assertTrue(stringsXml.contains("name=\"phototools_backend_constrained_tier\""))
        assertTrue(stringsXml.contains("name=\"phototools_backend_governor_conserve\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_es2\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_battery_saver\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_thermal_pre_throttle\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_constrained\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_governor_conserve_filament\""))
        assertTrue(stringsXml.contains("name=\"phototools_offscreen_disabled_governor_conserve_gles\""))
        assertTrue(stringsXml.contains("name=\"phototools_dof_summary\""))
    }

    @Test
    fun linearOffscreenUniformPoliciesClearColorsAndPostBloomSrgbEncodingStayConsistent() {
        val offscreenMode = GlesPostBloomPass.resolveSceneColorSpace(usePostComposite = true)
        assertTrue(offscreenMode.linearOutput)
        assertFalse(offscreenMode.directToneMap)
        assertEquals(1f, offscreenMode.linearOutputUniform, 1e-6f)
        assertEquals(0f, offscreenMode.toneMapEnabledUniform, 1e-6f)

        val directMode = GlesPostBloomPass.resolveSceneColorSpace(usePostComposite = false)
        assertFalse(directMode.linearOutput)
        assertTrue(directMode.directToneMap)
        assertEquals(0f, directMode.linearOutputUniform, 1e-6f)
        assertEquals(1f, directMode.toneMapEnabledUniform, 1e-6f)

        // Clear colors decode sRGB -> linear only when writing to linear offscreen sceneFbo.
        val worldSkySrgb = floatArrayOf(0.55f, 0.72f, 0.92f)
        val linearWorldClear = resolveGlesClearColor(StudioBackdropMode.WORLD, worldSkySrgb, linearOutput = true)
        assertEquals(DynamicSH.srgbToLinear(0.55).toFloat(), linearWorldClear[0], 1e-5f)
        assertEquals(DynamicSH.srgbToLinear(0.72).toFloat(), linearWorldClear[1], 1e-5f)
        assertEquals(DynamicSH.srgbToLinear(0.92).toFloat(), linearWorldClear[2], 1e-5f)

        val linearChromaClear = resolveGlesClearColor(StudioBackdropMode.CHROMA_GREEN, worldSkySrgb, linearOutput = true)
        assertEquals(DynamicSH.srgbToLinear(StudioBackdropMode.CHROMA_GREEN.clearR.toDouble()).toFloat(), linearChromaClear[0], 1e-5f)
        assertEquals(DynamicSH.srgbToLinear(StudioBackdropMode.CHROMA_GREEN.clearG.toDouble()).toFloat(), linearChromaClear[1], 1e-5f)
        assertEquals(DynamicSH.srgbToLinear(StudioBackdropMode.CHROMA_GREEN.clearB.toDouble()).toFloat(), linearChromaClear[2], 1e-5f)

        // POST_BLOOM runs applyToneMap on linear HDR and encodes output with linearToSrgb before framebuffer 0.
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES3" else "ES2"
            val postBloomFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.POST_BLOOM, useEs3 = useEs3).fragmentSource
            assertTrue("$label POST_BLOOM must define linearToSrgb", "vec3 linearToSrgb(vec3 c)" in postBloomFs)
            assertTrue(
                "$label POST_BLOOM must apply linearToSrgb after applyToneMap",
                "linearToSrgb(applyToneMap(col, uToneMapper))" in postBloomFs,
            )
        }

        // Neutral post-composite brightness matches direct Env.toneMapSky across daytime sky radiance samples.
        for (radiance in doubleArrayOf(0.25, 0.60, 1.20)) {
            val directSkySrgb = Env.toneMapSky(doubleArrayOf(radiance, radiance, radiance))[0]
            val neutralLinear = ((radiance / (1.0 + radiance * 0.65)) * 1.18).coerceIn(0.0, 1.0)
            val compositeSkySrgb = DynamicSH.linearToSrgb(neutralLinear)
            assertEquals(
                "Neutral post-composite sky brightness must closely match direct Env.toneMapSky at radiance=$radiance",
                directSkySrgb,
                compositeSkySrgb,
                0.04,
            )
        }
    }

    @Test
    fun glesGodRaysGateAllowsMonoAndDisablesCubemapStereoBackdropIsolationLowStrengthAndBlockedPost() {
        // Mono pass with sky visible, valid god-ray strength, and optional post enabled.
        assertTrue(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
            ),
        )

        // 360-degree cubemap capture and side-by-side stereo passes disable screen-space overlays.
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = false,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
                allowOptionalPostFx = true,
                gpuOverloaded = false,
            ),
        )

        // Sky hidden, studio backdrop override, god-rays toggle off, or avatar/object isolation disable god rays.
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = false,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = true,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = false,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = 42L,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )

        // Threshold boundary: strength at or below 0.004f (or NaN) disables god rays; just above enables them.
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = GLES_GOD_RAYS_MIN_STRENGTH,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = Float.NaN,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = GLES_GOD_RAYS_MIN_STRENGTH + 0.0001f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
            ),
        )

        // Optional post-processing gates: Battery Saver, CONSTRAINED tier, governor budget, GPU overload.
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = true,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                allowOptionalPostFx = false,
            ),
        )
        assertFalse(
            shouldDrawGlesGodRays(
                allowScreenSpaceOverlays = true,
                showSky = true,
                studioOverride = false,
                showGodRays = true,
                isolatedLocalId = null,
                godRaysStrength = 0.25f,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.STANDARD,
                gpuOverloaded = true,
            ),
        )
    }

    @Test
    fun dualKawaseBloomPyramidPlanningCapsAtMin2x2AndAnamorphicScaleIsAreaPreserving() {
        // Standard mobile resolution plans 4 Dual-Kawase mip levels (1/2, 1/4, 1/8, 1/16).
        val mobile = GlesPostBloomPass.resolveBloomPyramid(1080, 2400)
        assertEquals(4, mobile.size)
        assertEquals(540 to 1200, mobile[0].width to mobile[0].height)
        assertEquals(270 to 600, mobile[1].width to mobile[1].height)
        assertEquals(135 to 300, mobile[2].width to mobile[2].height)
        assertEquals(67 to 150, mobile[3].width to mobile[3].height)

        // Small resolution dynamically caps depth so every mip target stays >= 2x2.
        val small = GlesPostBloomPass.resolveBloomPyramid(20, 20)
        assertEquals(3, small.size)
        assertEquals(10 to 10, small[0].width to small[0].height)
        assertEquals(5 to 5, small[1].width to small[1].height)
        assertEquals(2 to 2, small[2].width to small[2].height)

        // Rectangular viewport where one axis hits 2px early stops adding levels.
        val narrow = GlesPostBloomPass.resolveBloomPyramid(8, 256)
        assertEquals(2, narrow.size)
        assertEquals(4 to 128, narrow[0].width to narrow[0].height)
        assertEquals(2 to 64, narrow[1].width to narrow[1].height)

        // Too small to produce a 2x2 half-resolution target returns empty.
        assertTrue(GlesPostBloomPass.resolveBloomPyramid(3, 100).isEmpty())
        assertTrue(GlesPostBloomPass.resolveBloomPyramid(0, 0).isEmpty())

        // Anamorphism scaling: 1.0 is isotropic; >1 stretches horizontally; <1 stretches vertically.
        val (isoX, isoY) = GlesPostBloomPass.resolveBloomAnamorphicStepScale(1.0f)
        assertEquals(1.0f, isoX, 1e-5f)
        assertEquals(1.0f, isoY, 1e-5f)

        val (wideX, wideY) = GlesPostBloomPass.resolveBloomAnamorphicStepScale(4.0f)
        assertEquals(2.0f, wideX, 1e-5f)
        assertEquals(0.5f, wideY, 1e-5f)
        assertEquals(4.0f, wideX / wideY, 1e-5f)

        val (tallX, tallY) = GlesPostBloomPass.resolveBloomAnamorphicStepScale(0.25f)
        assertEquals(0.5f, tallX, 1e-5f)
        assertEquals(2.0f, tallY, 1e-5f)
        assertEquals(0.25f, tallX / tallY, 1e-5f)

        // Out-of-range and NaN inputs clamp/fallback safely.
        val (clampedX, clampedY) = GlesPostBloomPass.resolveBloomAnamorphicStepScale(99f)
        assertEquals(2.0f, clampedX, 1e-5f)
        assertEquals(0.5f, clampedY, 1e-5f)
        val (nanX, nanY) = GlesPostBloomPass.resolveBloomAnamorphicStepScale(Float.NaN)
        assertEquals(1.0f, nanX, 1e-5f)
        assertEquals(1.0f, nanY, 1e-5f)
    }
}
