package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.scene.LocalReflectionProbeAmbiance
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeEvaluator
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesBrdfLutGenerator
import app.linkpoint.viewer.world.gles.GlesSkyCubemapPacker
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesSkyIblState
import app.linkpoint.viewer.world.gles.GlesSkyIblWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Unit tests for OpenGL ES 3.0 sky IBL:
 * - GGX-prefiltered cubemap packing (`R11F_G11F_B10F` and `RGBA8` fallback),
 * - 128x128 split-sum BRDF integration LUT (`RG16F` and `RGBA8` fallback),
 * - 9-band L2 SH irradiance scaling and `dynamicSkyIbl` live toggle,
 * - Generation-gated async cubemap worker stale-result dropping,
 * - Enclosing `ReflectionProbeEvaluator` + `LocalReflectionProbeAmbiance` smoothing with hysteresis,
 * - Non-overlapping ES 3.0 texture unit assignments.
 */
class GlesSkyIblTest {
    private fun noonSample(): EnvSample {
        val sky = Env.normalizeSky(
            mapOf(
                "blue_density" to listOf(0.24, 0.51, 0.96),
                "blue_horizon" to listOf(0.50, 0.65, 0.85),
                "sunlight_color" to listOf(1.0, 0.95, 0.85),
                "moon_brightness" to 0.05,
            ),
        )
        val state = Env.skyState(
            sky = sky,
            sun = doubleArrayOf(0.0, 0.25, 0.968),
            moon = doubleArrayOf(0.0, -0.25, -0.968),
        )
        return EnvSample(sky = sky, state = state, water = Env.DEFAULT_WATER, estimated = false)
    }

    private fun nightSample(): EnvSample {
        val sky = Env.normalizeSky(
            mapOf(
                "blue_density" to listOf(0.02, 0.03, 0.08),
                "blue_horizon" to listOf(0.04, 0.05, 0.12),
                "sunlight_color" to listOf(0.3, 0.35, 0.5),
                "moon_brightness" to 0.2,
            ),
        )
        val state = Env.skyState(
            sky = sky,
            sun = doubleArrayOf(0.0, 0.2, -0.98),
            moon = doubleArrayOf(0.0, 0.3, 0.95),
        )
        return EnvSample(sky = sky, state = state, water = Env.DEFAULT_WATER, estimated = false)
    }

    @Test
    fun skyCubemapPackingProducesAllFacesAndMipsWithValidRgba8Fallback() {
        val sample = noonSample()
        val cubemap = DynamicCubemap.generate(sample.sky, sample.state, size = DynamicCubemap.BASE_SIZE)
        val packed = GlesSkyCubemapPacker.packCubemap(cubemap)

        assertEquals(64, packed.size)
        assertEquals(7, packed.levels)
        assertEquals(6f, packed.maxMip, 1e-6f)
        assertEquals(7, packed.facesR11G11B10.size)

        for (level in 0 until packed.levels) {
            val expectedSize = 64 shr level
            assertEquals(expectedSize, packed.levelSize(level))
            assertEquals(DynamicCubemap.FACE_COUNT, packed.facesR11G11B10[level].size)
            val expectedBytes = expectedSize * expectedSize * 4
            for (face in 0 until DynamicCubemap.FACE_COUNT) {
                val buf = packed.facesR11G11B10[level][face]
                assertEquals(expectedBytes, buf.remaining())
                assertEquals(ByteOrder.nativeOrder(), buf.order())
            }
        }

        // Verify RGBA8 fallback conversion preserves linear [0, 1] RGB within 1/255 quantization and sets A=255.
        val face0 = packed.facesR11G11B10[0][0]
        val texels = 64 * 64
        val rgba8 = GlesSkyCubemapPacker.convertFaceR11G11B10ToRgba8(face0, texels)
        assertEquals(texels * 4, rgba8.remaining())

        val src = face0.duplicate().order(ByteOrder.nativeOrder())
        src.rewind()
        for (i in 0 until texels) {
            val rgb = DynamicCubemap.unpackPixel(src.int)
            val r = (rgba8.get().toInt() and 0xFF) / 255f
            val g = (rgba8.get().toInt() and 0xFF) / 255f
            val b = (rgba8.get().toInt() and 0xFF) / 255f
            val a = rgba8.get().toInt() and 0xFF
            assertEquals(255, a)
            assertTrue("R channel mismatch at $i: $r vs ${rgb[0]}", abs(r - rgb[0].coerceIn(0f, 1f)) <= 0.006f)
            assertTrue("G channel mismatch at $i: $g vs ${rgb[1]}", abs(g - rgb[1].coerceIn(0f, 1f)) <= 0.006f)
            assertTrue("B channel mismatch at $i: $b vs ${rgb[2]}", abs(b - rgb[2].coerceIn(0f, 1f)) <= 0.006f)
        }
    }

    @Test
    fun neutralCubemapHasExpectedDimensionsAndSh() {
        val neutral = GlesSkyCubemapPacker.neutralCubemap
        assertEquals(GlesSkyCubemapPacker.NEUTRAL_CUBEMAP_SIZE, neutral.size)
        assertEquals(5, neutral.levels)
        assertEquals(4f, neutral.maxMip, 1e-6f)
        assertEquals(DynamicSH.SH_COEFFS, GlesSkyCubemapPacker.neutralSh.size)
        assertTrue("Neutral SH L0 should be positive", GlesSkyCubemapPacker.neutralSh[0] > 0.05f)
    }

    @Test
    fun brdfLutGenerationAndHalfFloatRgba8PackingAreAccurate() {
        val floats = GlesBrdfLutGenerator.lutFloats
        val size = GlesBrdfLutGenerator.LUT_SIZE
        assertEquals(128, size)
        assertEquals(size * size * 2, floats.size)

        // All scale and bias entries must be finite and within [0, 1].
        for (v in floats) {
            assertTrue("BRDF LUT value must be finite and in [0, 1], got $v", v.isFinite() && v in 0f..1f)
        }

        // At smooth grazing (low roughness, low NdotV), Fresnel bias should dominate over scale.
        val (smoothGrazingScale, smoothGrazingBias) = GlesBrdfLutGenerator.integrateBrdf(nDotV = 0.05, roughness = 0.05)
        assertTrue(
            "Grazing smooth surface should have strong Fresnel bias ($smoothGrazingBias) > scale ($smoothGrazingScale)",
            smoothGrazingBias > smoothGrazingScale,
        )

        // At smooth normal incidence (low roughness, high NdotV), scale should approach ~1 and bias ~0.
        val (smoothNormalScale, smoothNormalBias) = GlesBrdfLutGenerator.integrateBrdf(nDotV = 0.98, roughness = 0.05)
        assertTrue("Normal smooth scale should be > 0.9, got $smoothNormalScale", smoothNormalScale > 0.9f)
        assertTrue("Normal smooth bias should be < 0.05, got $smoothNormalBias", smoothNormalBias < 0.05f)

        // RG16F half-float buffer size and round-trip accuracy.
        val rg16f = GlesBrdfLutGenerator.packRg16f(floats, size)
        assertEquals(size * size * 4, rg16f.remaining())
        val checkIndices = listOf(0, size / 2, size * size / 2 + size / 2, size * size - 1)
        for (texel in checkIndices) {
            val halfScale = rg16f.getShort(texel * 4)
            val halfBias = rg16f.getShort(texel * 4 + 2)
            assertEquals(floats[texel * 2], GlesBrdfLutGenerator.halfBitsToFloat(halfScale), 1e-3f)
            assertEquals(floats[texel * 2 + 1], GlesBrdfLutGenerator.halfBitsToFloat(halfBias), 1e-3f)
        }

        // RGBA8 fallback buffer size and channel packing.
        val rgba8 = GlesBrdfLutGenerator.packRgba8(floats, size)
        assertEquals(size * size * 4, rgba8.remaining())
        for (texel in checkIndices) {
            val r = (rgba8.get(texel * 4).toInt() and 0xFF) / 255f
            val g = (rgba8.get(texel * 4 + 1).toInt() and 0xFF) / 255f
            val b = rgba8.get(texel * 4 + 2).toInt() and 0xFF
            val a = rgba8.get(texel * 4 + 3).toInt() and 0xFF
            assertEquals(floats[texel * 2], r, 0.005f)
            assertEquals(floats[texel * 2 + 1], g, 0.005f)
            assertEquals(0, b)
            assertEquals(255, a)
        }
    }

    @Test
    fun l2ShStateSwitchesImmediatelyWhenDynamicSkyIblToggles() {
        val state = GlesSkyIblState()
        val noon = noonSample()
        val noonAmbient = floatArrayOf(0.55f, 0.60f, 0.70f)

        val fpNoon = state.sync(noon, noonAmbient, dynamicEnabled = true)
        assertNotNull(fpNoon)
        assertTrue(state.dynamicEnabled)
        assertEquals(noon.shIrradiance[0], state.activeSh[0], 1e-6f)
        assertEquals(DynamicSH.iblIntensity(noonAmbient, noon.sky.reflectionProbeAmbiance), state.activeIntensity, 1e-6f)

        // Evaluate L2 SH diffuse irradiance upward (+Z) vs downward (-Z): sky should be brighter than ground.
        val upIrrad = DynamicSH.irradianceAt(state.activeSh, doubleArrayOf(0.0, 0.0, 1.0))
        val downIrrad = DynamicSH.irradianceAt(state.activeSh, doubleArrayOf(0.0, 0.0, -1.0))
        assertTrue("Upward sky irradiance (${upIrrad[2]}) should exceed downward ground (${downIrrad[2]})", upIrrad[2] > downIrrad[2])

        // Disabling dynamicSkyIbl immediately switches SH + intensity to neutral and returns null fingerprint.
        val fpDisabled = state.sync(noon, noonAmbient, dynamicEnabled = false)
        assertNull(fpDisabled)
        assertFalse(state.dynamicEnabled)
        assertEquals(GlesSkyCubemapPacker.neutralSh[0], state.activeSh[0], 1e-6f)
        assertEquals(GlesSkyCubemapPacker.NEUTRAL_INTENSITY, state.activeIntensity, 1e-6f)

        // Re-enabling dynamicSkyIbl restores dynamic sky SH and produces a distinct fingerprint for night sky.
        val night = nightSample()
        val nightAmbient = floatArrayOf(0.05f, 0.06f, 0.12f)
        val fpNight = state.sync(night, nightAmbient, dynamicEnabled = true)
        assertNotNull(fpNight)
        assertNotEquals(fpNoon, fpNight)
        assertTrue("Night IBL intensity (${state.activeIntensity}) should be dimmer than noon", state.activeIntensity < 0.8f)
    }

    @Test
    fun asyncWorkerDropsStaleGenerationsAndRespectsInvalidation() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val firstStarted = CountDownLatch(1)
            val allowFirstFinish = CountDownLatch(1)
            val secondFinished = CountDownLatch(1)
            val worker = GlesSkyIblWorker(
                executor = executor,
                ownsExecutor = false,
                cubemapSize = 16,
                generator = { sky, state, scratch ->
                    if (firstStarted.count > 0) {
                        firstStarted.countDown()
                        allowFirstFinish.await(2, TimeUnit.SECONDS)
                        DynamicCubemap.generate(sky, state, scratch)
                    } else {
                        DynamicCubemap.generate(sky, state, scratch).also {
                            secondFinished.countDown()
                        }
                    }
                },
            )

            val noon = noonSample()
            val night = nightSample()
            assertTrue(worker.request(fingerprint = 100L, sky = noon.sky, state = noon.state))
            assertTrue("First job should start on worker thread", firstStarted.await(2, TimeUnit.SECONDS))

            // Supersede with a newer fingerprint while job 1 is still running.
            assertTrue(worker.request(fingerprint = 200L, sky = night.sky, state = night.state))
            val latestGen = worker.currentGeneration
            allowFirstFinish.countDown()

            assertTrue("Second job should finish on worker thread", secondFinished.await(3, TimeUnit.SECONDS))
            // Drain the single-thread executor queue so pending.set(...) is guaranteed visible.
            val published = CountDownLatch(1)
            executor.execute { published.countDown() }
            assertTrue("Worker should publish ready cubemap", published.await(2, TimeUnit.SECONDS))

            val ready = worker.takeReady()
            assertNotNull("Latest generation cubemap should become ready", ready)
            assertEquals(200L, ready!!.fingerprint)
            assertEquals(latestGen, ready.generation)
            worker.markInstalled(ready.fingerprint)

            // Same fingerprint must not re-dispatch.
            assertFalse(worker.request(fingerprint = 200L, sky = night.sky, state = night.state))

            // Invalidation clears installed state and bumps generation.
            worker.invalidate(clearInstalled = true)
            assertTrue(worker.currentGeneration > latestGen)
            assertNull(worker.takeReady())
            worker.shutdown()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun reflectionProbeEvaluatorAndAmbianceSmoothWithHysteresis() {
        val scene = SceneStore()
        val roomProbe = SimObject(
            localId = 42L,
            fullId = UUID(0L, 42L),
            position = Vec3(10f, 10f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(10f, 10f, 6f),
            reflectionProbe = ReflectionProbeParams(ambiance = 0.15f, clipDistance = 0.25f, isBox = true),
        )
        scene.putForTest(roomProbe)

        val smoother = LocalReflectionProbeAmbiance(tauSeconds = 0.25f)
        assertEquals(1f, smoother.currentAmbiance, 1e-6f)

        // Step inside the room probe: target drops to 0.15 and smooths monotonically downward.
        val insideProbe = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            10f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = null,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertEquals(42L, insideProbe?.localId)
        assertTrue(smoother.update(insideProbe, dtSeconds = 0.1f))
        val afterFirstStep = smoother.currentAmbiance
        assertTrue("Ambiance should smoothly decrease from 1.0 toward 0.15, got $afterFirstStep", afterFirstStep in 0.2f..0.95f)

        // Hover just outside the box boundary within hysteresis margin (box half-extent X = 5.0m -> x = 15.15m is +0.15m outside).
        val withinHysteresis = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            15.15f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = insideProbe?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertEquals("Hysteresis should keep room probe active near doorway", 42L, withinHysteresis?.localId)

        // Walk well outside the hysteresis margin (x = 16.0m): probe clears and ambiance smooths back toward 1.0.
        val outside = ReflectionProbeEvaluator.findEnclosingProbe(
            scene,
            16.0f,
            10f,
            25f,
            includeMirrors = false,
            previousProbeLocalId = withinHysteresis?.localId,
            hysteresisMeters = ReflectionProbeEvaluator.DEFAULT_HYSTERESIS_METERS,
        )
        assertNull(outside)
        assertTrue(smoother.update(outside, dtSeconds = 0.25f))
        assertTrue("Ambiance should rise back toward 1.0 outdoors", smoother.currentAmbiance > afterFirstStep)
    }

    @Test
    fun textureUnitAssignmentsDoNotOverlapExistingSamplers() {
        // Lit shader uses units 0..4 (albedo/normal/mr/emissive/shadow) + 5..7 (projectors + projector shadow) -> IBL on 8 & 9.
        assertEquals(8, GlesSkyIblManager.LIT_ENV_MAP_TEXTURE_UNIT)
        assertEquals(9, GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT)
        // Terrain ES 3.0 uses units 0..5 (comp/detail/normal/mr/emissive/shadow) + 6..8 (projectors + projector shadow) -> IBL on 9 & 10.
        assertEquals(9, GlesSkyIblManager.TERRAIN_ENV_MAP_TEXTURE_UNIT)
        assertEquals(10, GlesSkyIblManager.TERRAIN_BRDF_LUT_TEXTURE_UNIT)
    }
}
