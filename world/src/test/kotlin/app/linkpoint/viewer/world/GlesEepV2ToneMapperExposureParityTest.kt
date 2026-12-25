package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.AuroraAtmosphere
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.scene.AdaptiveExposure
import app.linkpoint.core.scene.BOUNCE_LIGHT_OFF
import app.linkpoint.core.scene.BounceLight
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookComparisonState
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.exposureLuminanceProxy
import app.linkpoint.viewer.world.gles.GlesPostBloomPass
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.isGlesOptionalPostAllowed
import app.linkpoint.viewer.world.gles.resolveEffectiveGlesCinematicGrade
import app.linkpoint.viewer.world.gles.resolveGlesOffscreenPostProgram
import app.linkpoint.viewer.world.gles.syncGlesInteriorLighting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behavioral JVM unit tests verifying OpenGL ES 3.0 parity with Filament for SLVP EEP v2
 * tone mappers (`hdr_tonemapper` / `hdr_tonemapper_amount`) and camera exposure bounds/offsets
 * (`hdr_min`, `hdr_max`, `hdr_offset`).
 */
class GlesEepV2ToneMapperExposureParityTest {

    private fun eepSky(
        skyVersion: Int = 2,
        hdrTonemapper: Int = 0,
        hdrTonemapperAmount: Double = 1.0,
        hdrMin: Double = Env.DEFAULT_HDR_MIN,
        hdrMax: Double = Env.DEFAULT_HDR_MAX,
        hdrOffset: Double = Env.DEFAULT_HDR_OFFSET,
    ): Sky = Env.normalizeSky(
        mapOf(
            "sky_version" to skyVersion,
            "hdr_tonemapper" to hdrTonemapper,
            "hdr_tonemapper_amount" to hdrTonemapperAmount,
            "hdr_min" to hdrMin,
            "hdr_max" to hdrMax,
            "hdr_offset" to hdrOffset,
        ),
    )

    private fun sampleAuroraFrame(bloomEnabled: Boolean = false) = AuroraAtmosphere.evaluate(
        sample = RegionEnvironment(cycle = null, dayLength = 14400.0, dayOffset = 0.0).sample(0.0),
        cameraPose = CameraPose(Vec3(128f, 120f, 24f), Vec3(128f, 128f, 22f)),
        aspectRatio = 16f / 9f,
        waterHeight = 20f,
        timeSeconds = 1.0f,
        glowEnabled = bloomEnabled,
    )

    private fun createTrackingLibrary(
        preferEs3: Boolean,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
    ): Pair<GlesShaderLibrary, MutableList<GlesShaderProgramId>> {
        val compiled = mutableListOf<GlesShaderProgramId>()
        var nextHandle = 200
        val versionLabel = if (preferEs3) "glsl_300_es" else "glsl_100"
        val maxBones = if (preferEs3) GlesShaderCatalog.MAX_GPU_BONES_ES3 else GlesShaderCatalog.MAX_GPU_BONES_ES2
        val lib = GlesShaderLibrary(
            preferEs3 = preferEs3,
            deviceTier = deviceTier,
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

    @Test
    fun resolveEffectiveGlesCinematicGradeMapsEepV2ToneMappersAndHonorsPhototoolsOverride() {
        val mappings = listOf(
            1 to ToneMapperCurve.ACES,
            2 to ToneMapperCurve.PBR_NEUTRAL,
            3 to ToneMapperCurve.AGX,
            4 to ToneMapperCurve.FILMIC,
        )
        for ((id, expectedCurve) in mappings) {
            val sky = eepSky(skyVersion = 2, hdrTonemapper = id, hdrTonemapperAmount = 1.0)
            val resolved = resolveEffectiveGlesCinematicGrade(
                look = CinematicLookSettings.DEFAULT,
                comparison = CinematicLookComparisonState.DEFAULT,
                sky = sky,
            )
            assertEquals("EEP v2 hdr_tonemapper=$id should map to $expectedCurve", expectedCurve, resolved.activeGrade.toneMapper)
            assertFalse("Neutral Phototools must keep colorGradingActive false for Filament parity", resolved.activeGrade.colorGradingActive)
        }

        // v1 sky and sub-threshold hdrTonemapperAmount stay NEUTRAL.
        val v1Sky = eepSky(skyVersion = 1, hdrTonemapper = 3, hdrTonemapperAmount = 1.0)
        assertEquals(
            ToneMapperCurve.NEUTRAL,
            resolveEffectiveGlesCinematicGrade(
                look = CinematicLookSettings.DEFAULT,
                comparison = CinematicLookComparisonState.DEFAULT,
                sky = v1Sky,
            ).activeGrade.toneMapper,
        )
        val lowAmountSky = eepSky(
            skyVersion = 2,
            hdrTonemapper = 3,
            hdrTonemapperAmount = CinematicLook.EEP_TONEMAPPER_AMOUNT_THRESHOLD - 0.05,
        )
        assertEquals(
            ToneMapperCurve.NEUTRAL,
            resolveEffectiveGlesCinematicGrade(
                look = CinematicLookSettings.DEFAULT,
                comparison = CinematicLookComparisonState.DEFAULT,
                sky = lowAmountSky,
            ).activeGrade.toneMapper,
        )

        // Explicit Phototools tone mapper overrides EEP v2; split-wipe reference and bypass still resolve EEP v2 sky.
        val agxSky = eepSky(skyVersion = 2, hdrTonemapper = 3, hdrTonemapperAmount = 1.0)
        val phototoolsOverride = CinematicLookSettings(toneMapper = ToneMapperCurve.FILMIC)
        val splitResolved = resolveEffectiveGlesCinematicGrade(
            look = phototoolsOverride,
            comparison = CinematicLookComparisonState(splitWipeEnabled = true, splitRatio = 0.5f),
            liveSplitWipeAllowed = true,
            sky = agxSky,
        )
        assertEquals(ToneMapperCurve.FILMIC, splitResolved.activeGrade.toneMapper)
        assertEquals(ToneMapperCurve.AGX, splitResolved.referenceGrade?.toneMapper)

        val bypassResolved = resolveEffectiveGlesCinematicGrade(
            look = phototoolsOverride,
            comparison = CinematicLookComparisonState(bypassActive = true),
            sky = agxSky,
        )
        assertEquals(ToneMapperCurve.AGX, bypassResolved.activeGrade.toneMapper)
    }

    @Test
    fun offscreenPostProgramAndUniformsActivateForEepV2ToneMapperAndStaticOffsetAndHonorGuards() {
        val frame = sampleAuroraFrame(bloomEnabled = false)
        val agxSky = eepSky(skyVersion = 2, hdrTonemapper = 3, hdrTonemapperAmount = 1.0)
        val v1Sky = eepSky(skyVersion = 1, hdrTonemapper = 3, hdrTonemapperAmount = 1.0)
        val agxGrade = CinematicLook.resolveForSky(CinematicLookSettings.DEFAULT, agxSky)
        val v1Grade = CinematicLook.resolveForSky(CinematicLookSettings.DEFAULT, v1Sky)

        assertFalse(agxGrade.active)
        assertEquals(ToneMapperCurve.AGX, agxGrade.toneMapper)
        assertEquals(ToneMapperCurve.NEUTRAL, v1Grade.toneMapper)

        // Non-neutral EEP v2 tone mapper activates POST_BLOOM and offscreen uniforms even when grade.active is false.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = agxGrade.active,
                allowOptionalPost = true,
                toneMapperActive = agxGrade.toneMapper != ToneMapperCurve.NEUTRAL,
            )
            assertNotNull(prog)
            assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), compiled)

            val uniforms = GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = agxGrade,
                isEs3 = true,
            )
            assertTrue(uniforms.offscreenEnabled)
            assertEquals(GlesPostBloomPass.TONE_MAPPER_AGX, uniforms.toneMapperId)
        }

        // Non-zero static EEP v2 exposure offset activates POST_BLOOM and uniforms even when adaptiveExposureEnabled is false.
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = false,
                allowOptionalPost = true,
                adaptiveExposureActive = false,
                adaptiveExposureEv = 1.75f,
            )
            assertNotNull(prog)
            assertEquals(listOf(GlesShaderProgramId.POST_BLOOM), compiled)

            val uniforms = GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = v1Grade,
                isEs3 = true,
                adaptiveExposureEnabled = false,
                adaptiveExposureEv = 1.75f,
            )
            assertTrue(uniforms.offscreenEnabled)
            assertEquals(1.75f, uniforms.adaptiveExposureEv, 1e-5f)
        }

        // v1 neutral sky with 0 EV offset stays off (zero extra offscreen pass activation).
        run {
            val (lib, compiled) = createTrackingLibrary(preferEs3 = true)
            val prog = resolveGlesOffscreenPostProgram(
                lib = lib,
                isEs3 = true,
                bloomEnabled = false,
                gradeActive = v1Grade.active,
                allowOptionalPost = true,
                toneMapperActive = v1Grade.toneMapper != ToneMapperCurve.NEUTRAL,
                adaptiveExposureEv = 0f,
            )
            assertNull(prog)
            assertTrue(compiled.isEmpty())

            val uniforms = GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = v1Grade,
                isEs3 = true,
                adaptiveExposureEnabled = false,
                adaptiveExposureEv = 0f,
            )
            assertFalse(uniforms.offscreenEnabled)
        }

        // Guarded fallback states (ES 2.0, fboBroken, battery saver, CONSTRAINED, thermal, GPU overload) block offscreen post.
        run {
            val (es2Lib, es2Compiled) = createTrackingLibrary(preferEs3 = false)
            assertNull(
                resolveGlesOffscreenPostProgram(
                    lib = es2Lib,
                    isEs3 = false,
                    bloomEnabled = false,
                    gradeActive = false,
                    allowOptionalPost = true,
                    toneMapperActive = true,
                    adaptiveExposureEv = 2.0f,
                ),
            )
            assertTrue(es2Compiled.isEmpty())

            val (es3Lib, es3Compiled) = createTrackingLibrary(preferEs3 = true)
            assertNull(
                resolveGlesOffscreenPostProgram(
                    lib = es3Lib,
                    isEs3 = true,
                    fboBroken = true,
                    bloomEnabled = false,
                    gradeActive = false,
                    allowOptionalPost = true,
                    toneMapperActive = true,
                    adaptiveExposureEv = 2.0f,
                ),
            )
            val blockedPolicies = listOf(
                isGlesOptionalPostAllowed(batterySaverEnabled = true, deviceTier = DeviceTier.HIGH_END, thermalThrottling = false),
                isGlesOptionalPostAllowed(batterySaverEnabled = false, deviceTier = DeviceTier.CONSTRAINED, thermalThrottling = false),
                isGlesOptionalPostAllowed(batterySaverEnabled = false, deviceTier = DeviceTier.HIGH_END, thermalThrottling = true),
                isGlesOptionalPostAllowed(batterySaverEnabled = false, deviceTier = DeviceTier.HIGH_END, gpuOverloaded = true, thermalThrottling = false),
            )
            for (allowed in blockedPolicies) {
                assertFalse(allowed)
                assertNull(
                    resolveGlesOffscreenPostProgram(
                        lib = es3Lib,
                        isEs3 = true,
                        fboBroken = false,
                        bloomEnabled = false,
                        gradeActive = false,
                        allowOptionalPost = allowed,
                        toneMapperActive = true,
                        adaptiveExposureEv = 2.0f,
                    ),
                )
            }
            assertTrue(es3Compiled.isEmpty())

            val es2Uniforms = GlesPostBloomPass.resolveUniforms(frame = frame, grade = agxGrade, isEs3 = false, adaptiveExposureEv = 2.0f)
            assertFalse(es2Uniforms.offscreenEnabled)
            assertEquals(0f, es2Uniforms.adaptiveExposureEv, 1e-6f)

            val batteryUniforms = GlesPostBloomPass.resolveUniforms(
                frame = frame,
                grade = agxGrade,
                isEs3 = true,
                batterySaverEnabled = true,
                adaptiveExposureEv = 2.0f,
            )
            assertFalse(batteryUniforms.offscreenEnabled)
            assertEquals(0f, batteryUniforms.adaptiveExposureEv, 1e-6f)
        }
    }

    @Test
    fun syncGlesInteriorLightingAppliesEepV2BoundsAndStaticOffsetsAndRespectsPhototoolsOverride() {
        val wideSky = eepSky(
            skyVersion = 2,
            hdrMin = -3.5,
            hdrMax = 4.0,
            hdrOffset = 2.25,
        )
        val clampedOffsetSky = eepSky(
            skyVersion = 2,
            hdrMin = -1.0,
            hdrMax = 1.5,
            hdrOffset = 4.5,
        )
        val v1Sky = eepSky(
            skyVersion = 1,
            hdrMin = -3.5,
            hdrMax = 4.0,
            hdrOffset = 2.25,
        )

        val darkLighting = Lighting().apply {
            ambient = floatArrayOf(0.03f, 0.03f, 0.05f)
            lightColor = floatArrayOf(0.06f, 0.06f, 0.09f)
            sky = floatArrayOf(0.04f, 0.05f, 0.12f)
        }

        // Adaptive exposure enabled: passes EEP v2 minEv, maxEv, offsetEv into AdaptiveExposure.update.
        val adaptiveController = AdaptiveExposure()
        val adaptiveEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = adaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = true,
            dtSeconds = 10f,
            sky = wideSky,
            look = CinematicLookSettings.DEFAULT,
        )
        val referenceAdaptive = AdaptiveExposure()
        val expectedAdaptiveEv = referenceAdaptive.update(
            luminanceProxy = exposureLuminanceProxy(darkLighting.ambient, darkLighting.lightColor),
            dtSeconds = 10f,
            minEv = -3.5f,
            maxEv = 4.0f,
            evOffset = 2.25f,
        )
        assertEquals(expectedAdaptiveEv, adaptiveEv, 1e-5f)
        assertTrue("Wide EEP v2 bounds should allow EV above default MAX_EV (1.0), got $adaptiveEv", adaptiveEv > AdaptiveExposure.MAX_EV)

        // Adaptive exposure disabled: resets AdaptiveExposure and returns static offsetEv clamped to [minEv, maxEv].
        val staticEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = adaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
            sky = wideSky,
            look = CinematicLookSettings.DEFAULT,
        )
        assertEquals(0f, adaptiveController.ev, 1e-6f)
        assertEquals(2.25f, staticEv, 1e-5f)

        val clampedStaticEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = adaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
            sky = clampedOffsetSky,
            look = CinematicLookSettings.DEFAULT,
        )
        assertEquals(1.5f, clampedStaticEv, 1e-5f)

        // v1 sky returns 0f when adaptive exposure is disabled.
        val v1StaticEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = adaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
            sky = v1Sky,
            look = CinematicLookSettings.DEFAULT,
        )
        assertEquals(0f, v1StaticEv, 1e-6f)

        // Phototools exposure override disables EEP v2 bounds and static offset.
        val manualExposureLook = CinematicLookSettings(exposureEv = 0.5f)
        assertTrue(CinematicLook.hasPhototoolsExposureOverride(manualExposureLook))
        val overrideStaticEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = adaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = false,
            dtSeconds = 1f,
            sky = wideSky,
            look = manualExposureLook,
        )
        assertEquals(0f, overrideStaticEv, 1e-6f)

        val filterExposureLook = CinematicLookSettings(lookFilter = PhotoLookFilter.GOLDEN_FILM)
        assertTrue(CinematicLook.hasPhototoolsExposureOverride(filterExposureLook))
        val overrideAdaptiveController = AdaptiveExposure()
        val overrideAdaptiveEv = syncGlesInteriorLighting(
            lighting = darkLighting,
            bounceLight = BounceLight(),
            adaptiveExposure = overrideAdaptiveController,
            bounceLightLevel = BOUNCE_LIGHT_OFF,
            adaptiveExposureEnabled = true,
            dtSeconds = 10f,
            sky = wideSky,
            look = filterExposureLook,
        )
        assertTrue(
            "Phototools override must clamp adaptive exposure back to default MAX_EV (${AdaptiveExposure.MAX_EV}), got $overrideAdaptiveEv",
            overrideAdaptiveEv <= AdaptiveExposure.MAX_EV + 1e-5f,
        )
    }

    @Test
    fun resolveUniformsPreservesWideEepV2EvValuesUpToAbsoluteBounds() {
        val frame = sampleAuroraFrame(bloomEnabled = false)
        val defaultGrade = CinematicLook.resolve(CinematicLookSettings.DEFAULT)

        val lowWide = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = -4.75f,
        )
        assertTrue(lowWide.offscreenEnabled)
        assertEquals(-4.75f, lowWide.adaptiveExposureEv, 1e-5f)

        val highWide = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            adaptiveExposureEnabled = false,
            adaptiveExposureEv = 5.25f,
        )
        assertTrue(highWide.offscreenEnabled)
        assertEquals(5.25f, highWide.adaptiveExposureEv, 1e-5f)

        val clampedLow = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = -9.0f,
        )
        assertEquals(AdaptiveExposure.ABSOLUTE_MIN_EV, clampedLow.adaptiveExposureEv, 1e-5f)

        val clampedHigh = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            adaptiveExposureEnabled = true,
            adaptiveExposureEv = 9.0f,
        )
        assertEquals(AdaptiveExposure.ABSOLUTE_MAX_EV, clampedHigh.adaptiveExposureEv, 1e-5f)

        val nonFinite = GlesPostBloomPass.resolveUniforms(
            frame = frame,
            grade = defaultGrade,
            isEs3 = true,
            adaptiveExposureEnabled = false,
            adaptiveExposureEv = Float.NaN,
        )
        assertFalse(nonFinite.offscreenEnabled)
        assertEquals(0f, nonFinite.adaptiveExposureEv, 1e-6f)
    }
}
