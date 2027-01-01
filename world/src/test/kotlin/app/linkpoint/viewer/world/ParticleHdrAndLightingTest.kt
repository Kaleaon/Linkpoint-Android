package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ParticleSpriteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow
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
    fun srgbToLinearChannelMatchesExactIecCurveWithinOneMicroUnitAndClampsBoundaries() {
        fun exactSrgbToLinear(c: Float): Float = if (c <= 0.04045f) {
            c / 12.92f
        } else {
            ((c + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }

        // Exact boundary and out-of-range clamping.
        assertEquals(0f, srgbToLinearChannel(0f), 0f)
        assertEquals(0f, srgbToLinearChannel(-0f), 0f)
        assertEquals(0f, srgbToLinearChannel(-0.25f), 0f)
        assertEquals(0f, srgbToLinearChannel(-Float.MAX_VALUE), 0f)
        assertEquals(1f, srgbToLinearChannel(1f), 0f)
        assertEquals(1f, srgbToLinearChannel(1.25f), 0f)
        assertEquals(1f, srgbToLinearChannel(Float.MAX_VALUE), 0f)
        assertEquals(1f, srgbToLinearChannel(Math.nextDown(1f)), 1e-6f)

        // Non-finite inputs must clamp to 0f.
        assertEquals(0f, srgbToLinearChannel(Float.NaN), 0f)
        assertEquals(0f, srgbToLinearChannel(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, srgbToLinearChannel(Float.NEGATIVE_INFINITY), 0f)

        // Dense sweep across [0f, 1f] including sub-LUT midpoints and the 0.04045f piecewise knot.
        var maxError = 0f
        val samples = 10_000
        for (i in 0..samples) {
            val c = i.toFloat() / samples.toFloat()
            val err = abs(srgbToLinearChannel(c) - exactSrgbToLinear(c))
            if (err > maxError) maxError = err
        }
        for (knotSample in floatArrayOf(0.04044f, 0.04045f, 0.04046f, 0.5f / 1024f, 1023.5f / 1024f)) {
            val err = abs(srgbToLinearChannel(knotSample) - exactSrgbToLinear(knotSample))
            if (err > maxError) maxError = err
        }
        assertTrue("Expected srgbToLinearChannel max error < 1e-6f, got $maxError", maxError < 1e-6f)
    }

    @Test
    fun packFilamentParticleBatchRibbonColorReuseMatchesDirectEncodingWithAlphaCullingAndChainResets() {
        val sprites = ParticleSpriteBuffer(12)
        val startFlags = ParticleSpriteBuffer.packFlags(emissive = false, followVelocity = false, ribbon = true, ribbonStart = true)
        val contFlags = ParticleSpriteBuffer.packFlags(emissive = false, followVelocity = false, ribbon = true, ribbonStart = false)
        val contEmissiveFlags = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = false)
        val startEmissiveFlags = ParticleSpriteBuffer.packFlags(emissive = true, followVelocity = false, ribbon = true, ribbonStart = true)

        // Chain 1: 6 nodes (indices 0..5).
        // Segments: (0->1) visible, (1->2) visible (reuses node 1), (2->3) visible (node 3 alpha=0, reuses node 2),
        //           (3->4) alpha-culled (both alpha <= 0.004), (4->5) visible (node 4 alpha=0, must recompute after cull).
        sprites.addWithPackedFlags(0f, 10f, 2f, 0.9f, 0.2f, 0.1f, 0.8f, 0.5f, 0.5f, 0.1f, startFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(1f, 10f, 2f, 0.3f, 0.8f, 0.4f, 0.7f, 0.5f, 0.5f, 0.5f, contEmissiveFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(2f, 10f, 2f, 0.2f, 0.4f, 0.95f, 0.6f, 0.5f, 0.5f, 0.0f, contFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(3f, 10f, 2f, 0.7f, 0.7f, 0.1f, 0.0f, 0.5f, 0.5f, 0.2f, contFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(4f, 10f, 2f, 0.6f, 0.1f, 0.8f, 0.0f, 0.5f, 0.5f, 0.4f, contEmissiveFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(5f, 10f, 2f, 0.1f, 0.9f, 0.85f, 0.9f, 0.5f, 0.5f, 0.3f, contFlags, 0f, 0f, 0f)

        // Chain 2 immediately following (indices 6..7): starts a fresh ribbon chain.
        sprites.addWithPackedFlags(10f, 12f, 3f, 0.5f, 0.5f, 0.5f, 0.85f, 0.6f, 0.6f, 0.8f, startEmissiveFlags, 0f, 0f, 0f)
        sprites.addWithPackedFlags(11f, 12f, 3f, 0.8f, 0.3f, 0.2f, 0.65f, 0.6f, 0.6f, 0.0f, contFlags, 0f, 0f, 0f)

        val irrR = 0.72f
        val irrG = 0.81f
        val irrB = 0.64f
        val outData = ByteBuffer.allocateDirect(
            12 * ParticleBatch.VERTICES_PER_QUAD * ParticleBatch.VERTEX_STRIDE_BYTES,
        ).order(ByteOrder.nativeOrder())

        val written = packFilamentParticleBatch(
            sprites = sprites,
            outData = outData,
            capacity = 12,
            rx = 1f,
            ry = 0f,
            rz = 0f,
            ux = 0f,
            uy = 0f,
            uz = 1f,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            irradianceR = irrR,
            irradianceG = irrG,
            irradianceB = irrB,
        )

        // Expected visible segments: (0,1), (1,2), (2,3), (4,5), (6,7) -> 5 quads.
        val expectedSegments = listOf(0 to 1, 1 to 2, 2 to 3, 4 to 5, 6 to 7)
        assertEquals(expectedSegments.size, written)

        fun expectedHalfRgba(idx: Int): ShortArray {
            val sx = sprites.x(idx)
            val sy = sprites.y(idx)
            val sz = sprites.z(idx)
            val nearFade = FilamentRenderPolicy.particleNearCameraAlphaFactor(sqrt(sx * sx + sy * sy + sz * sz))
            val alpha = sprites.a(idx).coerceIn(0f, 1f) * nearFade
            val emissive = ParticleSpriteBuffer.isEmissiveFlag(sprites.flags(idx))
            val glow = sprites.glow(idx)
            return shortArrayOf(
                floatToHalfBits(computeParticleHdrChannel(sprites.r(idx), emissive, irrR, glow)),
                floatToHalfBits(computeParticleHdrChannel(sprites.g(idx), emissive, irrG, glow)),
                floatToHalfBits(computeParticleHdrChannel(sprites.b(idx), emissive, irrB, glow)),
                floatToHalfBits(alpha),
            )
        }

        val vertexStride = ParticleBatch.VERTEX_STRIDE_BYTES
        for ((quadIdx, seg) in expectedSegments.withIndex()) {
            val (startIdx, endIdx) = seg
            val expectedStart = expectedHalfRgba(startIdx)
            val expectedEnd = expectedHalfRgba(endIdx)
            for (v in 0 until 4) {
                val baseOffset = (quadIdx * 4 + v) * vertexStride + 12 // skip FLOAT3 position
                val expected = if (v < 2) expectedStart else expectedEnd
                assertEquals("quad=$quadIdx v=$v R", expected[0], outData.getShort(baseOffset))
                assertEquals("quad=$quadIdx v=$v G", expected[1], outData.getShort(baseOffset + 2))
                assertEquals("quad=$quadIdx v=$v B", expected[2], outData.getShort(baseOffset + 4))
                assertEquals("quad=$quadIdx v=$v A", expected[3], outData.getShort(baseOffset + 6))
            }
        }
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
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
                thermalThrottling = true,
            ),
        )
        assertFalse(
            shouldEnableParticleSoftDepthFade(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                conserveBudget = false,
                hasSceneDepthTexture = true,
                allowOptionalPostFx = false,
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
