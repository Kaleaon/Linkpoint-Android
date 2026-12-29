package app.linkpoint.viewer.world

import app.linkpoint.core.env.PrecipitationKind
import app.linkpoint.core.env.WeatherEngine
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression tests for `materials/weather_precip.mat` (GitHub issue #47) and [WeatherRenderer]
 * underwater clipping / water-height propagation contracts:
 * - No GLSL ES 3.00 reserved keywords used as variable identifiers (e.g. `active`).
 * - Vertex stage reads `material.uv0` / `material.uv1` rather than fragment-only `getUV0()` / `getUV1()`.
 * - `flipUV : false` so signed quad corners in `UV0` (`[-0.5, +0.5]^2`) and seeds in `UV1` are preserved.
 * - All 12 `WeatherRenderer` uniforms (including `uWaterHeight`) are declared with matching types.
 * - Per-view `getWorldCameraPosition()` billboarding/fade and `uWaterHeight` underwater clipping.
 * - `WeatherRenderer` underwater detachment and non-finite `waterHeight` sentinel handling.
 */
class WeatherPrecipMaterialTest {

    private fun readWeatherPrecipMat(): String {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it, "weather_precip.mat") },
            File("materials/weather_precip.mat"),
            File("../materials/weather_precip.mat"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("weather_precip.mat not found; tried: ${candidates.joinToString()}")
        return file.readText()
    }

    @Test
    fun `weather_precip mat header and parameters match WeatherRenderer contract`() {
        val parsed = MatFileParser.parse(readWeatherPrecipMat())
        assertEquals("weather_precip", parsed.name)
        assertEquals("unlit", parsed.shadingModel)
        assertEquals("transparent", parsed.blending)
        assertEquals("world", parsed.vertexDomain)
        assertTrue("weather_precip.mat must enable hardware depthCulling", parsed.depthCulling)
        assertEquals("weather_precip.mat must disable depthWrite", false, parsed.depthWrite)
        assertTrue("weather_precip.mat must be doubleSided", parsed.doubleSided)
        assertFalse(
            "weather_precip.mat must set flipUV : false so signed UV0 quad corners [-0.5, +0.5] are not flipped",
            parsed.flipUV,
        )
        assertEquals(listOf("uv0", "uv1"), parsed.requires)

        val expectedParams = mapOf(
            "uCameraPos" to "float3",
            "uVolumeSize" to "float3",
            "uTime" to "float",
            "uDensity" to "float",
            "uKind" to "float",
            "uFallSpeed" to "float",
            "uWindDrift" to "float2",
            "uDropSize" to "float2",
            "uSwayAmp" to "float",
            "uTint" to "float3",
            "uLightningBoost" to "float",
            "uWaterHeight" to "float",
        )
        val actualParams = parsed.parameters.associate { it.name to it.type }
        assertEquals(expectedParams, actualParams)
    }

    @Test
    fun `weather_precip vertex and fragment shaders avoid Filament GLSL ES 300 compilation hazards`() {
        val parsed = MatFileParser.parse(readWeatherPrecipMat())
        val vertex = parsed.vertexCode
        assertNotNull("weather_precip.mat must define a vertex block", vertex)
        val vertexCode = vertex!!

        // Filament's vertex stage exposes UV attributes on MaterialVertexInputs (material.uv0 / material.uv1);
        // getUV0() and getUV1() only exist in the fragment stage.
        assertFalse(
            "vertex shader must not call fragment-only getUV0()",
            vertexCode.contains("getUV0("),
        )
        assertFalse(
            "vertex shader must not call fragment-only getUV1()",
            vertexCode.contains("getUV1("),
        )
        assertTrue(
            "vertex shader must read material.uv0",
            vertexCode.contains("material.uv0"),
        )
        assertTrue(
            "vertex shader must read material.uv1",
            vertexCode.contains("material.uv1"),
        )

        // 'active' is a reserved keyword in GLSL ES 3.00 and causes filamat-android compilation failure.
        val reservedActiveWord = Regex("""\bactive\b""")
        assertFalse(
            "vertex shader must not use GLSL ES 3.00 reserved keyword 'active'",
            reservedActiveWord.containsMatchIn(vertexCode),
        )
        assertFalse(
            "fragment shader must not use GLSL ES 3.00 reserved keyword 'active'",
            reservedActiveWord.containsMatchIn(parsed.fragmentCode),
        )

        // Fragment shader still outputs premultiplied exposed alpha for Filament transparent blending.
        assertTrue(
            "fragment shader must premultiply exposed RGB by finalAlpha",
            parsed.fragmentCode.contains("material.baseColor = vec4(litTint * getExposure() * finalAlpha, finalAlpha);"),
        )
    }

    @Test
    fun `weather_precip billboards per view camera and clips underwater drops`() {
        val parsed = MatFileParser.parse(readWeatherPrecipMat())
        val vertexCode = requireNotNull(parsed.vertexCode)
        val fragmentCode = parsed.fragmentCode

        // Volume wrapping stays anchored to materialParams.uCameraPos so drops remain coherent across passes.
        assertTrue(
            "vertex shader must wrap drop volume around materialParams.uCameraPos",
            vertexCode.contains("baseWorld - materialParams.uCameraPos"),
        )
        // Per-view billboarding and near-lens collapse use Filament's active view camera position.
        assertTrue(
            "vertex shader must billboard against getWorldCameraPosition()",
            vertexCode.contains("getWorldCameraPosition()"),
        )
        assertFalse(
            "vertex shader must not compute billboard toCam from main materialParams.uCameraPos",
            vertexCode.contains("toCam = materialParams.uCameraPos"),
        )
        assertTrue(
            "vertex shader must collapse drops below materialParams.uWaterHeight",
            vertexCode.contains("materialParams.uWaterHeight"),
        )

        // Fragment shader clips straddling streaks at uWaterHeight and fades relative to active view camera.
        assertTrue(
            "fragment shader must discard fragments below materialParams.uWaterHeight",
            fragmentCode.contains("worldPosition.z < materialParams.uWaterHeight") &&
                fragmentCode.contains("discard;"),
        )
        assertTrue(
            "fragment shader must compute fade distance from getWorldCameraPosition()",
            fragmentCode.contains("getWorldCameraPosition()"),
        )
        assertFalse(
            "fragment shader must not compute fade distance from main materialParams.uCameraPos",
            fragmentCode.contains("getWorldPosition() - materialParams.uCameraPos"),
        )
    }

    @Test
    fun `WeatherRenderer detaches underwater and propagates finite or sentinel waterHeight`() {
        val activeRainFrame = WeatherEngine.evaluate(
            settings = WeatherPreset.THUNDERSTORM.toSettings(),
            cameraEye = Vec3(128f, 128f, 30f),
            waterHeight = 20f,
            timeSeconds = 2.0f,
            overheadRoofDetected = false,
        )
        assertTrue(activeRainFrame.isPrecipitationVisible)
        assertFalse(activeRainFrame.underwater)

        // Above water: draws precipitation and passes finite region waterHeight.
        assertTrue(
            WeatherRenderer.shouldDrawPrecipitation(
                frame = activeRainFrame,
                cameraZ = 30f,
                enabledByFilter = true,
                effectiveDropCount = 256,
                waterHeight = 20f,
            ),
        )
        assertEquals(20f, WeatherRenderer.resolveShaderWaterHeight(20f), 0f)

        // Camera below waterHeight detaches even if WeatherFrame.underwater is still false
        // (e.g. between waterHeight - 0.15f and waterHeight, or independent camera move).
        assertFalse(
            WeatherRenderer.shouldDrawPrecipitation(
                frame = activeRainFrame,
                cameraZ = 19.95f,
                enabledByFilter = true,
                effectiveDropCount = 256,
                waterHeight = 20f,
            ),
        )

        // WeatherFrame.underwater == true detaches even when waterHeight is omitted (NEGATIVE_INFINITY default).
        val underwaterFrame = WeatherFrame(
            precipitationKind = PrecipitationKind.RAIN,
            isPrecipitationVisible = true,
            activeDensity = 0.8f,
            fallSpeedMetersPerSec = 14f,
            windDriftX = 1f,
            windDriftY = 0f,
            dropWidthMeters = 0.02f,
            streakHeightMeters = 0.8f,
            swayAmplitudeMeters = 0.03f,
            tintR = 0.8f,
            tintG = 0.85f,
            tintB = 0.95f,
            lightningFlashIntensity = 0f,
            sheltered = false,
            underwater = true,
        )
        assertFalse(
            WeatherRenderer.shouldDrawPrecipitation(
                frame = underwaterFrame,
                cameraZ = 30f,
                enabledByFilter = true,
                effectiveDropCount = 256,
            ),
        )

        // Non-finite water heights (default NEGATIVE_INFINITY, NaN, POSITIVE_INFINITY) never suppress
        // precipitation and map to the large negative sentinel for the shader uniform.
        for (nonFinite in listOf(Float.NEGATIVE_INFINITY, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(WeatherRenderer.isCameraUnderwater(cameraZ = 10f, waterHeight = nonFinite))
            assertTrue(
                WeatherRenderer.shouldDrawPrecipitation(
                    frame = activeRainFrame,
                    cameraZ = 10f,
                    enabledByFilter = true,
                    effectiveDropCount = 256,
                    waterHeight = nonFinite,
                ),
            )
            assertEquals(
                WeatherRenderer.NO_WATER_HEIGHT_SENTINEL,
                WeatherRenderer.resolveShaderWaterHeight(nonFinite),
                0f,
            )
        }
    }
}
