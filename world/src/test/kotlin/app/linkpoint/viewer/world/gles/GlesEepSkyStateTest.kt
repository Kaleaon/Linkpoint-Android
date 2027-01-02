package app.linkpoint.viewer.world.gles

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import app.linkpoint.viewer.world.CloudShadingTier
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.shared.TextureColorSpace
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM unit tests for [GlesEepSkyState] and the split-pass EEP `SKY` / `SKY_CLOUDS` shaders.
 */
class GlesEepSkyStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()
    private val sunIdA = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val sunIdB = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val moonId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val rainbowId = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val haloId = UUID.fromString("55555555-5555-5555-5555-555555555555")
    private val cloudIdA = UUID.fromString("66666666-6666-6666-6666-666666666666")
    private val cloudIdB = UUID.fromString("77777777-7777-7777-7777-777777777777")

    private fun buildSample(
        sunId: UUID? = sunIdA,
        sunNextId: UUID? = sunIdB,
        cloudScale: Double = 0.42,
        cloudScrollRate: DoubleArray = doubleArrayOf(2.0, -1.5),
        sunUp: Boolean = true,
        moonUp: Boolean = true,
        skyBlend: Double = 0.35,
    ): EnvSample {
        fun makeSky(
            targetSunId: UUID?,
            targetCloudId: UUID,
        ): Sky = Sky(
            blueHorizon = doubleArrayOf(0.22, 0.38, 0.64),
            blueDensity = doubleArrayOf(0.18, 0.31, 0.59),
            hazeHorizon = 0.25,
            hazeDensity = 0.72,
            densityMultiplier = 0.00021,
            distanceMultiplier = 1.2,
            maxY = 2100.0,
            ambient = doubleArrayOf(0.32, 0.28, 0.26),
            sunlightColor = doubleArrayOf(0.95, 0.68, 0.42),
            glow = doubleArrayOf(4.2, 0.001, -0.45),
            gamma = 1.0,
            cloudColor = doubleArrayOf(0.92, 0.84, 0.78),
            cloudPosDensity1 = doubleArrayOf(0.15, 0.25, 0.85),
            cloudPosDensity2 = doubleArrayOf(0.05, 0.10, 0.40),
            cloudScale = cloudScale,
            cloudShadow = 0.31,
            cloudScrollRate = cloudScrollRate,
            cloudVariance = 0.35,
            starBrightness = 0.6,
            sunRotation = Env.DEFAULT_SKY.sunRotation,
            moonRotation = Env.DEFAULT_SKY.moonRotation,
            sunScale = 1.4,
            moonScale = 1.25,
            moonBrightness = 0.8,
            moistureLevel = 0.45,
            dropletRadius = 800.0,
            iceLevel = 0.30,
            sunId = targetSunId,
            moonId = moonId,
            cloudId = targetCloudId,
            bloomId = Env.DEFAULT_SKY.bloomId,
            rainbowId = rainbowId,
            haloId = haloId,
        )
        val sky = makeSky(targetSunId = sunId, targetCloudId = cloudIdA)
        val skyNext = makeSky(targetSunId = sunNextId, targetCloudId = cloudIdB)
        val sunDir = if (sunUp) doubleArrayOf(0.3, 0.4, 0.866) else doubleArrayOf(0.3, 0.4, -0.5)
        val moonDir = if (moonUp) doubleArrayOf(-0.3, -0.4, 0.7) else doubleArrayOf(-0.3, -0.4, -0.7)
        val state = SkyState(
            sunDirection = sunDir,
            moonDirection = moonDir,
            sunUp = sunUp,
            moonUp = moonUp,
            lightDirection = if (sunUp) {
                sunDir
            } else if (moonUp) {
                moonDir
            } else {
                doubleArrayOf(0.0, 0.0, -1.0)
            },
            lightDiffuse = doubleArrayOf(0.8, 0.6, 0.4),
            sunMoonGlowFactor = if (sunUp) {
                1.0
            } else if (moonUp) {
                0.2
            } else {
                0.0
            },
            sunDiffuse = doubleArrayOf(0.8, 0.6, 0.4),
            sunAmbient = doubleArrayOf(0.32, 0.28, 0.26),
            moonDiffuse = doubleArrayOf(0.2, 0.2, 0.3),
            moonAmbient = doubleArrayOf(0.01, 0.01, 0.02),
        )
        return EnvSample(
            sky = sky,
            water = Env.DEFAULT_WATER,
            state = state,
            estimated = false,
            skyNext = skyNext,
            skyBlend = skyBlend,
        )
    }

    @Test
    fun `update packs full EEP atmosphere celestial optical and cloud uniforms`() {
        val state = GlesEepSkyState()
        val sample = buildSample()
        val resident = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(101, isSrgb = true),
            (sunIdB to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(102, isSrgb = true),
            (moonId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(103, isSrgb = false),
            (rainbowId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(104, isSrgb = true),
            (haloId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(105, isSrgb = false),
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(106, isSrgb = false),
            (cloudIdB to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(107, isSrgb = false),
        )

        state.update(
            sample = sample,
            timeSeconds = 10f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        assertArrayEquals(floatArrayOf(0.22f, 0.38f, 0.64f), state.blueHorizon, 1e-5f)
        assertArrayEquals(floatArrayOf(0.18f, 0.31f, 0.59f), state.blueDensity, 1e-5f)
        assertArrayEquals(floatArrayOf(0.32f, 0.28f, 0.26f), state.ambient, 1e-5f)
        assertArrayEquals(floatArrayOf(0.95f, 0.68f, 0.42f), state.sunlight, 1e-5f)
        assertArrayEquals(floatArrayOf(4.2f, 0.001f, -0.45f), state.glow, 1e-5f)
        assertEquals(0.25f, state.hazeHorizon, 1e-5f)
        assertEquals(0.72f, state.hazeDensity, 1e-5f)
        assertEquals(0.00021f, state.densityMultiplier, 1e-7f)
        assertEquals(2100f, state.maxY, 1e-4f)
        assertEquals(0.31f, state.cloudShadow, 1e-5f)
        assertEquals(1f, state.sunUp, 0f)
        assertEquals(1f, state.sunMoonGlow, 1e-5f)

        assertEquals(1.4f, state.sunScale, 1e-5f)
        assertEquals(1.25f, state.moonScale, 1e-5f)
        assertEquals(0.8f, state.moonBrightness, 1e-5f)
        assertEquals(1f, state.moonUp, 0f)
        assertEquals(101, state.sunTextureGlId)
        assertEquals(102, state.sunTextureNextGlId)
        assertEquals(0.35f, state.sunBlend, 1e-5f)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTexture, 0f)
        assertEquals(103, state.moonTextureGlId)
        assertEquals(GlesEepSkyState.USE_FLAG_SHADER_SRGB_DECODE, state.useMoonTexture, 0f)

        assertEquals(0.45f, state.moistureLevel, 1e-5f)
        assertEquals(800f, state.dropletRadius, 1e-5f)
        assertEquals(0.30f, state.iceLevel, 1e-5f)
        assertEquals(104, state.rainbowTextureGlId)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useRainbowTexture, 0f)
        assertEquals(105, state.haloTextureGlId)
        assertEquals(GlesEepSkyState.USE_FLAG_SHADER_SRGB_DECODE, state.useHaloTexture, 0f)

        assertArrayEquals(floatArrayOf(0.92f, 0.84f, 0.78f), state.cloudColor, 1e-5f)
        assertArrayEquals(floatArrayOf(0.15f, 0.25f, 0.85f), state.cloudPosDensity1, 1e-5f)
        assertArrayEquals(floatArrayOf(0.05f, 0.10f, 0.40f), state.cloudPosDensity2, 1e-5f)
        assertEquals(0.42f, state.cloudScale, 1e-5f)
        assertEquals(0.35f, state.cloudVariance, 1e-5f)
        assertEquals(0.35f, state.cloudBlendFactor, 1e-5f)
        assertTrue(state.shouldDrawClouds)
    }

    @Test
    fun `absent-until-fetch keeps discs optics and clouds disabled without white placeholders`() {
        val state = GlesEepSkyState()
        val sample = buildSample()

        state.update(
            sample = sample,
            timeSeconds = 1f,
            fetchTexture = { _, _ -> null },
        )

        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useMoonTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useRainbowTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useHaloTexture, 0f)
        assertEquals(0, state.sunTextureGlId)
        assertEquals(0, state.moonTextureGlId)
        assertEquals(0, state.rainbowTextureGlId)
        assertEquals(0, state.haloTextureGlId)
        assertEquals(0, state.cloudNoiseGlId)
        assertFalse("Cloud pass must be skipped while noise texture is not resident", state.shouldDrawClouds)

        val active = HashSet<UUID>()
        state.collectActiveTextures(active)
        assertTrue("No absent textures should be reported active", active.isEmpty())
    }

    @Test
    fun `cloud pass is skipped when cloudScale is below 0_001 even when noise texture is resident`() {
        val state = GlesEepSkyState()
        val sample = buildSample(cloudScale = 0.0005)
        val resident = mapOf(
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(201, isSrgb = false),
        )

        state.update(
            sample = sample,
            timeSeconds = 1f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        assertTrue(state.cloudBindActive)
        assertEquals(201, state.cloudNoiseGlId)
        assertFalse("Cloud pass must be skipped when cloudScale < 0.001", state.shouldDrawClouds)
    }

    @Test
    fun `no-light hobble zeroes moisture and ice while preserving dropletRadius`() {
        val state = GlesEepSkyState()
        val sample = buildSample(sunUp = false, moonUp = false)
        val resident = mapOf(
            (rainbowId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(301, isSrgb = true),
            (haloId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(302, isSrgb = true),
        )

        state.update(
            sample = sample,
            timeSeconds = 1f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        assertEquals(0f, state.moistureLevel, 0f)
        assertEquals(0f, state.iceLevel, 0f)
        assertEquals(800f, state.dropletRadius, 1e-5f)
        assertEquals(0f, state.useSunTexture, 0f)
        assertEquals(0f, state.useMoonTexture, 0f)
    }

    @Test
    fun `continuous cloud scroll advances per frame and zero scroll suppresses crossfade`() {
        val state = GlesEepSkyState()
        val resident = mapOf(
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(401, isSrgb = false),
            (cloudIdB to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(402, isSrgb = false),
        )

        state.update(
            sample = buildSample(cloudScrollRate = doubleArrayOf(10.0, -5.0), skyBlend = 0.5),
            timeSeconds = 10f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )
        assertEquals(0.15f, state.cloudPosDensity1[0], 1e-5f)
        assertEquals(0.25f, state.cloudPosDensity1[1], 1e-5f)
        assertEquals(0.5f, state.cloudBlendFactor, 1e-5f)

        // Advance by 2 seconds: dx = 2 * 10 / 100 = 0.20 (negated into x), dy = 2 * -5 / 100 = -0.10 (added to y).
        state.stepCloudScroll(12f)
        assertEquals(-0.05f, state.cloudPosDensity1[0], 1e-5f)
        assertEquals(0.15f, state.cloudPosDensity1[1], 1e-5f)
        assertEquals(0.85f, state.cloudPosDensity1[2], 1e-5f)

        // Zero scroll rate forces cloudBlendFactor to 0 and resets accumulated scroll delta.
        state.update(
            sample = buildSample(cloudScrollRate = doubleArrayOf(0.0, 0.0), skyBlend = 0.5),
            timeSeconds = 13f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )
        assertEquals(0f, state.cloudBlendFactor, 0f)
        assertEquals(0.15f, state.cloudPosDensity1[0], 1e-5f)
        assertEquals(0.25f, state.cloudPosDensity1[1], 1e-5f)
    }

    @Test
    fun `linear output flag switches cleanly between directToneMap and offscreen POST_BLOOM`() {
        assertEquals(1f, GlesEepSkyState.resolveLinearOutputFlag(isEs3 = true, directToneMap = false), 0f)
        assertEquals(0f, GlesEepSkyState.resolveLinearOutputFlag(isEs3 = true, directToneMap = true), 0f)
        assertEquals(0f, GlesEepSkyState.resolveLinearOutputFlag(isEs3 = false, directToneMap = false), 0f)
        assertEquals(0f, GlesEepSkyState.resolveLinearOutputFlag(isEs3 = false, directToneMap = true), 0f)
    }

    @Test
    fun `active texture tracking destroy and promotion callbacks keep GL handles leak-free`() {
        val state = GlesEepSkyState()
        val resident = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(501, isSrgb = false),
            (moonId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(502, isSrgb = false),
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(503, isSrgb = false),
        )

        state.update(
            sample = buildSample(sunNextId = sunIdA),
            timeSeconds = 1f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        val active = HashSet<UUID>()
        state.collectActiveTextures(active)
        assertEquals(setOf(sunIdA, moonId, cloudIdA), active)

        // Preview-mip promotion replaces GL ID and updates sRGB flag.
        state.onBeforeDestroyTexture(oldGlId = 501, replacementGlId = 601, replacementIsSrgb = true)
        assertEquals(601, state.sunTextureGlId)
        assertEquals(601, state.sunTextureNextGlId)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTexture, 0f)

        // Eviction clears the cloud slot and disables cloud drawing.
        state.onBeforeDestroyTexture(oldGlId = 503, replacementGlId = null)
        assertFalse(state.shouldDrawClouds)
        assertNull(state.cloudNoiseId)

        // Destroy touches remaining active textures and clears all handles.
        val touched = HashSet<UUID>()
        state.clearForDestroy { val _ = touched.add(it) }
        assertEquals(setOf(sunIdA, moonId), touched)
        active.clear()
        state.collectActiveTextures(active)
        assertTrue(active.isEmpty())
    }

    @Test
    fun `SKY and SKY_CLOUDS respect ES 2_0 sampler budgets and NPOT fract wrapping`() {
        assertTrue(GlesEepSkyState.SKY_MAX_TEXTURE_UNITS <= 5)
        assertTrue(GlesEepSkyState.CLOUDS_MAX_TEXTURE_UNITS <= 2)
        assertTrue(GlesEepSkyState.SKY_MAX_TEXTURE_UNITS <= 8)
        assertTrue(GlesEepSkyState.CLOUDS_MAX_TEXTURE_UNITS <= 8)

        val skyEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = false).fragmentSource
        val cloudsEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY_CLOUDS, useEs3 = false).fragmentSource
        val cloudsEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY_CLOUDS, useEs3 = true).fragmentSource

        val samplerRegex = Regex("""uniform\s+(?:(?:lowp|mediump|highp|HIGHP)\s+)?sampler2D\s+\w+;""")
        assertEquals(5, samplerRegex.findAll(skyEs2).count())
        assertEquals(2, samplerRegex.findAll(cloudsEs2).count())
        assertEquals(2, samplerRegex.findAll(cloudsEs3).count())

        assertTrue("ES2 SKY must wrap rainbow U with fract()", skyEs2.contains("vec2(fract(rad + 0.5), rcoord)"))
        assertTrue("ES2 SKY_CLOUDS must wrap cloud UVs with fract()", cloudsEs2.contains("HIGHP vec2 wuv = fract(uv);"))
        assertTrue(
            "ES3 SKY_CLOUDS must use 2-octave density and 3-tap volumetric sun march",
            cloudsEs3.contains("cloudNoise(uv3).x") &&
                cloudsEs3.contains("cloudNoise(uv1 + sunStep * 0.0125).x") &&
                cloudsEs3.contains("cloudNoise(uv1 + sunStep * 0.0300).x") &&
                cloudsEs3.contains("cloudNoise(uv1 + sunStep * 0.0600).x"),
        )
        assertFalse("ES2 SKY_CLOUDS must use reduced-tap path without disturbance taps", cloudsEs2.contains("disturbance"))
    }

    @Test
    fun `update propagates per-slot isTopDown flags and resets them on clear or context loss`() {
        val state = GlesEepSkyState()
        val sample = buildSample()
        val resident = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(101, isSrgb = true, isTopDown = true),
            (sunIdB to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(102, isSrgb = false, isTopDown = false),
            (moonId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(103, isSrgb = true, isTopDown = true),
            (rainbowId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(104, isSrgb = true, isTopDown = true),
            (haloId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(105, isSrgb = false, isTopDown = true),
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(106, isSrgb = false, isTopDown = true),
            (cloudIdB to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(107, isSrgb = false, isTopDown = false),
        )

        state.update(
            sample = sample,
            timeSeconds = 5f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        assertTrue(state.sunTextureFlipY)
        assertFalse(state.sunTextureNextFlipY)
        assertTrue(state.moonTextureFlipY)
        assertTrue(state.rainbowTextureFlipY)
        assertTrue(state.haloTextureFlipY)
        assertTrue(state.cloudNoiseFlipY)
        assertFalse(state.cloudNoiseNextFlipY)

        state.clearForContextLost()

        assertFalse(state.sunTextureFlipY)
        assertFalse(state.sunTextureNextFlipY)
        assertFalse(state.moonTextureFlipY)
        assertFalse(state.rainbowTextureFlipY)
        assertFalse(state.haloTextureFlipY)
        assertFalse(state.cloudNoiseFlipY)
        assertFalse(state.cloudNoiseNextFlipY)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useSunTextureNext, 0f)
    }

    @Test
    fun `mixed hardware and software sRGB sun crossfade tracks independent slot flags`() {
        val state = GlesEepSkyState()
        val sample = buildSample(skyBlend = 0.5)

        val hwToSw = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(201, isSrgb = true, isTopDown = true),
            (sunIdB to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(202, isSrgb = false, isTopDown = true),
        )
        state.update(
            sample = sample,
            timeSeconds = 1f,
            fetchTexture = { id, cs -> hwToSw[id to cs] },
        )
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_SHADER_SRGB_DECODE, state.useSunTextureNext, 0f)

        // Promoting sunNext to hardware-sRGB updates only useSunTextureNext while preserving sunTextureFlipY.
        state.onBeforeDestroyTexture(
            oldGlId = 202,
            replacementGlId = 212,
            replacementIsSrgb = true,
            replacementFlipY = false,
        )
        assertEquals(212, state.sunTextureNextGlId)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTextureNext, 0f)
        assertTrue(state.sunTextureFlipY)
        assertFalse(state.sunTextureNextFlipY)

        // Reverse direction: software-sRGB current blended with hardware-sRGB next.
        val swToHw = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(203, isSrgb = false, isTopDown = false),
            (sunIdB to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(204, isSrgb = true, isTopDown = true),
        )
        state.update(
            sample = sample,
            timeSeconds = 2f,
            fetchTexture = { id, cs -> swToHw[id to cs] },
        )
        assertEquals(GlesEepSkyState.USE_FLAG_SHADER_SRGB_DECODE, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTextureNext, 0f)
        assertFalse(state.sunTextureFlipY)
        assertTrue(state.sunTextureNextFlipY)
    }

    @Test
    fun `onBeforeDestroyTexture updates replacementFlipY and resets or copies flip flags on eviction`() {
        val state = GlesEepSkyState()
        val sample = buildSample(skyBlend = 0.4)
        val resident = mapOf(
            (sunIdA to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(301, isSrgb = true, isTopDown = true),
            (sunIdB to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(302, isSrgb = false, isTopDown = false),
            (moonId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(303, isSrgb = false, isTopDown = false),
            (rainbowId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(304, isSrgb = false, isTopDown = false),
            (haloId to TextureColorSpace.SRGB) to GlesResolvedSkyTexture(305, isSrgb = false, isTopDown = false),
            (cloudIdA to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(306, isSrgb = false, isTopDown = true),
            (cloudIdB to TextureColorSpace.LINEAR) to GlesResolvedSkyTexture(307, isSrgb = false, isTopDown = false),
        )
        state.update(
            sample = sample,
            timeSeconds = 1f,
            fetchTexture = { id, cs -> resident[id to cs] },
        )

        // Promotion of moon, rainbow, halo, and cloudNoiseNext updates each slot's flipY.
        state.onBeforeDestroyTexture(oldGlId = 303, replacementGlId = 403, replacementIsSrgb = true, replacementFlipY = true)
        state.onBeforeDestroyTexture(oldGlId = 304, replacementGlId = 404, replacementIsSrgb = true, replacementFlipY = true)
        state.onBeforeDestroyTexture(oldGlId = 305, replacementGlId = 405, replacementIsSrgb = true, replacementFlipY = true)
        state.onBeforeDestroyTexture(oldGlId = 307, replacementGlId = 407, replacementIsSrgb = false, replacementFlipY = true)
        assertTrue(state.moonTextureFlipY)
        assertTrue(state.rainbowTextureFlipY)
        assertTrue(state.haloTextureFlipY)
        assertTrue(state.cloudNoiseNextFlipY)

        // Evicting sunNext falls back to current sun, copying flipY and sRGB flag.
        state.onBeforeDestroyTexture(oldGlId = 302, replacementGlId = null)
        assertEquals(301, state.sunTextureNextGlId)
        assertEquals(0f, state.sunBlend, 0f)
        assertTrue(state.sunTextureNextFlipY)
        assertEquals(GlesEepSkyState.USE_FLAG_HARDWARE_SRGB, state.useSunTextureNext, 0f)

        // Evicting current sun clears both sun slots and resets flipY and use flags.
        state.onBeforeDestroyTexture(oldGlId = 301, replacementGlId = null)
        assertEquals(0, state.sunTextureGlId)
        assertEquals(0, state.sunTextureNextGlId)
        assertFalse(state.sunTextureFlipY)
        assertFalse(state.sunTextureNextFlipY)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useSunTexture, 0f)
        assertEquals(GlesEepSkyState.USE_FLAG_DISABLED, state.useSunTextureNext, 0f)

        // Evicting moon, rainbow, and halo resets their flipY flags to false.
        state.onBeforeDestroyTexture(oldGlId = 403, replacementGlId = null)
        state.onBeforeDestroyTexture(oldGlId = 404, replacementGlId = null)
        state.onBeforeDestroyTexture(oldGlId = 405, replacementGlId = null)
        assertFalse(state.moonTextureFlipY)
        assertFalse(state.rainbowTextureFlipY)
        assertFalse(state.haloTextureFlipY)

        // Evicting cloudNoiseNext falls back to cloudNoise and copies cloudNoiseFlipY.
        state.onBeforeDestroyTexture(oldGlId = 407, replacementGlId = null)
        assertEquals(306, state.cloudNoiseNextGlId)
        assertEquals(0f, state.cloudBlendFactor, 0f)
        assertTrue(state.cloudNoiseNextFlipY)

        // Evicting cloudNoise clears both cloud slots and resets flipY flags.
        state.onBeforeDestroyTexture(oldGlId = 306, replacementGlId = null)
        assertFalse(state.shouldDrawClouds)
        assertFalse(state.cloudNoiseFlipY)
        assertFalse(state.cloudNoiseNextFlipY)
    }

    @Test
    fun `SKY and SKY_CLOUDS shaders apply per-slot V-flip and decode sun slots before mix`() {
        for (useEs3 in listOf(false, true)) {
            val label = if (useEs3) "ES3" else "ES2"
            val skyFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY, useEs3 = useEs3).fragmentSource
            val cloudsFs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SKY_CLOUDS, useEs3 = useEs3).fragmentSource

            assertTrue("$label SKY must flip uSunTexture V", skyFs.contains("mix(sunUV.y, 1.0 - sunUV.y, uSunFlipY)"))
            assertTrue("$label SKY must flip uSunTextureNext V", skyFs.contains("mix(sunUV.y, 1.0 - sunUV.y, uSunNextFlipY)"))
            assertTrue("$label SKY must flip uMoonTexture V", skyFs.contains("mix(moonUV.y, 1.0 - moonUV.y, uMoonFlipY)"))
            assertTrue("$label SKY must flip uRainbowTexture V", skyFs.contains("rcoord = mix(rcoord, 1.0 - rcoord, uRainbowFlipY);"))
            assertTrue("$label SKY must flip uHaloTexture V", skyFs.contains("hv = mix(hv, 1.0 - hv, uHaloFlipY);"))

            val sunDecodeIdx = skyFs.indexOf("if (uUseSunTexture > 1.5)")
            val sunNextDecodeIdx = skyFs.indexOf("if (uUseSunTextureNext > 1.5)")
            val sunMixIdx = skyFs.indexOf("sunTex = mix(sunTex, sunTexNext, uSunBlend);")
            assertTrue("$label SKY must decode uSunTexture before mix", sunDecodeIdx in 0 until sunMixIdx)
            assertTrue("$label SKY must decode uSunTextureNext before mix", sunNextDecodeIdx in 0 until sunMixIdx)

            if (useEs3) {
                assertTrue(
                    "ES3 SKY_CLOUDS must flip uCloudNoise V",
                    cloudsFs.contains("mix(uv.y, 1.0 - uv.y, uCloudNoiseFlipY)"),
                )
                assertTrue(
                    "ES3 SKY_CLOUDS must flip uCloudNoiseNext V",
                    cloudsFs.contains("mix(uv.y, 1.0 - uv.y, uCloudNoiseNextFlipY)"),
                )
            } else {
                val fractIdx = cloudsFs.indexOf("HIGHP vec2 wuv = fract(uv);")
                val flipAIdx = cloudsFs.indexOf("mix(wuv.y, 1.0 - wuv.y, uCloudNoiseFlipY)")
                val flipBIdx = cloudsFs.indexOf("mix(wuv.y, 1.0 - wuv.y, uCloudNoiseNextFlipY)")
                assertTrue("ES2 SKY_CLOUDS must wrap with fract() before flipping uCloudNoise", fractIdx in 0 until flipAIdx)
                assertTrue("ES2 SKY_CLOUDS must wrap with fract() before flipping uCloudNoiseNext", fractIdx in 0 until flipBIdx)
            }
        }
    }

    @Test
    fun `resolveGlesCloudShadingTier gates volumetric clouds on tier, power, thermal, overload, preset toggle, and pass type`() {
        assertEquals(
            CloudShadingTier.VOLUMETRIC_CIRRUS,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.HIGH.level,
                deviceTier = DeviceTier.STANDARD,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.VOLUMETRIC_CIRRUS,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )

        // Fallback to LEGACY_SINGLE_TAP under every constrained, throttled, disabled, or offscreen gate.
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.CONSTRAINED,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = true,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                gpuOverloaded = true,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                allowOptionalPostFx = false,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                postProcessingSupported = false,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                volumetricCloudsEnabled = false,
                es3Pipeline = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                volumetricCloudsEnabled = true,
                es3Pipeline = false,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
                pictureInPictureMode = true,
            ),
        )
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            resolveGlesCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                volumetricCloudsEnabled = true,
                es3Pipeline = true,
                isOffscreenReflectionPass = true,
            ),
        )
    }
}
