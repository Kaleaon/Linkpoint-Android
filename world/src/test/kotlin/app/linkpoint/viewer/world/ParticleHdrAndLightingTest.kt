package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

class ParticleHdrAndLightingTest {
    @Test
    fun floatToHalfBitsEncodesHdrValuesAndClampsNonFiniteInputs() {
        assertEquals(0x0000.toShort(), floatToHalfBits(0.0f))
        assertEquals(0.0f, halfBitsToFloat(floatToHalfBits(0.0f)), 0f)

        assertEquals(0x3C00.toShort(), floatToHalfBits(1.0f))
        assertEquals(1.0f, halfBitsToFloat(floatToHalfBits(1.0f)), 0f)

        assertEquals(0x4300.toShort(), floatToHalfBits(3.5f))
        assertEquals(3.5f, halfBitsToFloat(floatToHalfBits(3.5f)), 0f)

        // Subnormal positive value round-trips cleanly.
        val tiny = 1.0f / (1 shl 18)
        assertEquals(tiny, halfBitsToFloat(floatToHalfBits(tiny)), 1e-6f)

        // NaN clamps to 0.0; +Inf / -Inf and overflow clamp to finite +/-65504.0.
        assertEquals(0x0000.toShort(), floatToHalfBits(Float.NaN))
        assertEquals(0x7BFF.toShort(), floatToHalfBits(Float.POSITIVE_INFINITY))
        assertEquals(65504.0f, halfBitsToFloat(floatToHalfBits(Float.POSITIVE_INFINITY)), 0f)
        assertEquals(0x7BFF.toShort(), floatToHalfBits(100_000.0f))
        assertEquals(0xFBFF.toShort(), floatToHalfBits(Float.NEGATIVE_INFINITY))
        assertEquals(-65504.0f, halfBitsToFloat(floatToHalfBits(Float.NEGATIVE_INFINITY)), 0f)
    }

    @Test
    fun nonEmissiveNightLightingAttenuatesWithFloorWhileEmissiveRetainsFullRadiance() {
        val midnightIrradiance = FloatArray(3)
        computeParticleSceneIrradiance(
            ambient = floatArrayOf(0.01f, 0.01f, 0.02f),
            lightColor = floatArrayOf(0f, 0f, 0f),
            outIrradiance = midnightIrradiance,
        )
        // Clamped to floor so midnight smoke stays dimly legible rather than pure black.
        for (c in midnightIrradiance) {
            assertEquals(ParticleBatch.MIN_NON_EMISSIVE_IRRADIANCE, c, 1e-6f)
        }

        val noonIrradiance = FloatArray(3)
        computeParticleSceneIrradiance(
            ambient = floatArrayOf(0.35f, 0.38f, 0.45f),
            lightColor = floatArrayOf(0.8f, 0.78f, 0.72f),
            outIrradiance = noonIrradiance,
        )
        assertEquals(0.75f, noonIrradiance[0], 1e-5f)
        assertEquals(0.77f, noonIrradiance[1], 1e-5f)
        assertEquals(0.81f, noonIrradiance[2], 1e-5f)

        val nonEmissiveNight = computeParticleHdrChannel(
            srgbChannel = 1.0f,
            emissive = false,
            sceneIrradianceChannel = midnightIrradiance[0],
            glow = 0.0f,
        )
        val nonEmissiveNoon = computeParticleHdrChannel(
            srgbChannel = 1.0f,
            emissive = false,
            sceneIrradianceChannel = noonIrradiance[0],
            glow = 0.0f,
        )
        val emissiveNight = computeParticleHdrChannel(
            srgbChannel = 1.0f,
            emissive = true,
            sceneIrradianceChannel = midnightIrradiance[0],
            glow = 0.0f,
        )
        val emissiveGlowNight = computeParticleHdrChannel(
            srgbChannel = 1.0f,
            emissive = true,
            sceneIrradianceChannel = midnightIrradiance[0],
            glow = 1.0f,
        )

        assertEquals(ParticleBatch.MIN_NON_EMISSIVE_IRRADIANCE, nonEmissiveNight, 1e-6f)
        assertTrue("Midnight smoke must be dimmer than noon smoke", nonEmissiveNight < nonEmissiveNoon)
        assertEquals(1.0f, emissiveNight, 1e-6f)
        assertEquals(1.0f + ParticleBatch.PARTICLE_GLOW_BLOOM_GAIN, emissiveGlowNight, 1e-6f)
        assertTrue(
            "Glowing emissive particle must exceed Filament's 1.0 bloom threshold",
            emissiveGlowNight > 1.0f,
        )
    }

    @Test
    fun velocityAlignedBillboardBasisRotatesQuadYAxisAlongProjectedVelocity() {
        val basis = FloatArray(6)
        // Camera right = +X (1, 0, 0), camera up = +Z (0, 0, 1).
        // Velocity along +X (camera right): +Y (rotU) should become +X, +X (rotR) should become -Z.
        resolveParticleBillboardBasis(
            followVelocity = true,
            vx = 4f,
            vy = 0f,
            vz = 0f,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            outBasis = basis,
        )
        assertEquals(0f, basis[0], 1e-5f)
        assertEquals(0f, basis[1], 1e-5f)
        assertEquals(-1f, basis[2], 1e-5f)
        assertEquals(1f, basis[3], 1e-5f)
        assertEquals(0f, basis[4], 1e-5f)
        assertEquals(0f, basis[5], 1e-5f)

        // Diagonal velocity (3, 10, 4) projected onto (X, Z) -> (3, 4) normalized = (0.6, 0.8).
        resolveParticleBillboardBasis(
            followVelocity = true,
            vx = 3f,
            vy = 10f,
            vz = 4f,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            outBasis = basis,
        )
        assertEquals(0.8f, basis[0], 1e-5f)
        assertEquals(0f, basis[1], 1e-5f)
        assertEquals(-0.6f, basis[2], 1e-5f)
        assertEquals(0.6f, basis[3], 1e-5f)
        assertEquals(0f, basis[4], 1e-5f)
        assertEquals(0.8f, basis[5], 1e-5f)
        // Basis stays orthonormal.
        val dot = basis[0] * basis[3] + basis[1] * basis[4] + basis[2] * basis[5]
        val lenR = sqrt(basis[0] * basis[0] + basis[1] * basis[1] + basis[2] * basis[2])
        val lenU = sqrt(basis[3] * basis[3] + basis[4] * basis[4] + basis[5] * basis[5])
        assertTrue(abs(dot) < 1e-5f)
        assertEquals(1f, lenR, 1e-5f)
        assertEquals(1f, lenU, 1e-5f)

        // Velocity purely perpendicular to camera plane (+Y) falls back to default camera basis.
        resolveParticleBillboardBasis(
            followVelocity = true,
            vx = 0f,
            vy = 5f,
            vz = 0f,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            outBasis = basis,
        )
        assertEquals(1f, basis[0], 1e-5f)
        assertEquals(0f, basis[2], 1e-5f)
        assertEquals(0f, basis[3], 1e-5f)
        assertEquals(1f, basis[5], 1e-5f)

        // When followVelocity is false, always returns camera basis.
        resolveParticleBillboardBasis(
            followVelocity = false,
            vx = 4f,
            vy = 0f,
            vz = 0f,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            outBasis = basis,
        )
        assertEquals(1f, basis[0], 1e-5f)
        assertEquals(1f, basis[5], 1e-5f)
    }

    @Test
    fun softDepthFadeTierAndPowerGatingMatchesPolicy() {
        assertTrue(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
            ),
        )
        assertTrue(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                conserveBudget = false,
                hasSceneDepthTexture = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = true,
                hasSceneDepthTexture = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = false,
            ),
        )
    }

    @Test
    fun particleMaterialsDeclareSoftDepthFadeAndConsumeLinearHdrVertexColor() {
        val dir = listOfNotNull(
            System.getProperty("linkpoint.materials.dir")?.let { File(it) },
            File("materials"),
            File("../materials"),
        ).first { it.isDirectory }

        for (fileName in listOf("particle.mat", "particle_add.mat", "particle_multiply.mat", "particle_screen.mat")) {
            val parsed = MatFileParser.parse(File(dir, fileName).readText())
            val paramNames = parsed.parameters.map { it.name }.toSet()
            assertTrue("$fileName must declare uSceneDepthMap", "uSceneDepthMap" in paramNames)
            assertTrue("$fileName must declare uUseSceneDepth", "uUseSceneDepth" in paramNames)
            assertTrue("$fileName must declare uDepthNear", "uDepthNear" in paramNames)
            assertTrue("$fileName must declare uDepthFar", "uDepthFar" in paramNames)
            assertTrue("$fileName must declare uSoftFadeDistance", "uSoftFadeDistance" in paramNames)
            assertFalse(
                "$fileName must not re-apply srgbToLinear to already-linear HALF4 vcol",
                parsed.fragmentCode.contains("srgbToLinear(vcol.rgb)"),
            )
            assertTrue(
                "$fileName must gate scene depth sampling on uUseSceneDepth",
                parsed.fragmentCode.contains("materialParams.uUseSceneDepth > 0.5"),
            )
            when (fileName) {
                "particle_multiply.mat" -> {
                    assertFalse(
                        "$fileName must omit getExposure() so multiply transmittance does not square HDR exposure",
                        parsed.fragmentCode.contains("getExposure()"),
                    )
                    assertTrue(
                        "$fileName must clamp transmittance RGB and alpha to [0, 1]",
                        parsed.fragmentCode.contains("clamp(c.rgb, vec3(0.0), vec3(1.0))") &&
                            parsed.fragmentCode.contains("clamp(c.a, 0.0, 1.0)"),
                    )
                }

                "particle_screen.mat" -> {
                    assertTrue(
                        "$fileName must multiply baseColor by getExposure()",
                        parsed.fragmentCode.contains("getExposure()"),
                    )
                    assertTrue(
                        "$fileName must clamp exposed RGB and alpha to [0, 1] to prevent negative screen blend factors",
                        parsed.fragmentCode.contains("clamp(c.rgb * getExposure() * alpha, vec3(0.0), vec3(1.0))") &&
                            parsed.fragmentCode.contains("clamp(c.a, 0.0, 1.0)"),
                    )
                }

                else -> {
                    assertTrue(
                        "$fileName must multiply baseColor by getExposure()",
                        parsed.fragmentCode.contains("getExposure()"),
                    )
                }
            }
        }
    }

    @Test
    fun particleMaterialsGuardTextureSamplingInsideUseTextureBranch() {
        val dir = listOfNotNull(
            System.getProperty("linkpoint.materials.dir")?.let { File(it) },
            File("materials"),
            File("../materials"),
        ).first { it.isDirectory }

        val guardedSampleRegex = Regex(
            """if\s*\(\s*materialParams\.uUseTexture\s*>\s*0\.5\s*\)\s*\{[^}]*texture\s*\(\s*materialParams_uTexture\s*,\s*getUV0\s*\(\s*\)\s*\)""",
            setOf(RegexOption.DOT_MATCHES_ALL),
        )
        val rawSampleRegex = Regex("""texture\s*\(\s*materialParams_uTexture\s*,""")

        for (fileName in listOf("particle.mat", "particle_add.mat")) {
            val parsed = MatFileParser.parse(File(dir, fileName).readText())
            val materialFn = parsed.fragmentCode.substringAfter("void material(")
            val totalSamples = rawSampleRegex.findAll(materialFn).count()
            assertEquals(
                "$fileName must contain exactly one materialParams_uTexture sample",
                1,
                totalSamples,
            )
            val useTextureIdx = materialFn.indexOf("if (materialParams.uUseTexture > 0.5)")
            val sampleIdx = materialFn.indexOf("texture(materialParams_uTexture, getUV0())")
            assertTrue(
                "$fileName must branch on materialParams.uUseTexture > 0.5 before sampling uTexture",
                useTextureIdx in 0 until sampleIdx,
            )
            assertTrue(
                "$fileName must sample materialParams_uTexture inside the materialParams.uUseTexture > 0.5 block",
                guardedSampleRegex.containsMatchIn(materialFn),
            )
        }
    }
}
