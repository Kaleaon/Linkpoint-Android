package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class ParticleLslGeneratorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun emitsAllPatternConstants() {
        val expected = mapOf(
            ParticleParams.PATTERN_DROP to "PSYS_SRC_PATTERN_DROP",
            ParticleParams.PATTERN_EXPLODE to "PSYS_SRC_PATTERN_EXPLODE",
            ParticleParams.PATTERN_ANGLE to "PSYS_SRC_PATTERN_ANGLE",
            ParticleParams.PATTERN_ANGLE_CONE to "PSYS_SRC_PATTERN_ANGLE_CONE",
            ParticleParams.PATTERN_ANGLE_CONE_EMPTY to "PSYS_SRC_PATTERN_ANGLE_CONE_EMPTY",
        )
        for ((pattern, constantName) in expected) {
            val lsl = ParticleLslGenerator.generate(ParticlePreset.FIRE.toParticleParams().copy(pattern = pattern))
            assertTrue("Expected $constantName in LSL:\n$lsl", lsl.contains("PSYS_SRC_PATTERN, $constantName"))
        }
    }

    @Test
    fun emitsAllPsysPartFlagsAndZeroWhenEmpty() {
        val allFlags = ParticleParams.FLAG_INTERP_COLOR or
            ParticleParams.FLAG_INTERP_SCALE or
            ParticleParams.FLAG_BOUNCE or
            ParticleParams.FLAG_WIND or
            ParticleParams.FLAG_FOLLOW_SRC or
            ParticleParams.FLAG_FOLLOW_VELOCITY or
            ParticleParams.FLAG_TARGET_POS or
            ParticleParams.FLAG_TARGET_LINEAR or
            ParticleParams.FLAG_EMISSIVE or
            ParticleParams.FLAG_RIBBON

        val fullLsl = ParticleLslGenerator.generate(
            ParticlePreset.SMOKE.toParticleParams().copy(dataFlags = allFlags),
        )
        val expectedFlags = listOf(
            "PSYS_PART_INTERP_COLOR_MASK",
            "PSYS_PART_INTERP_SCALE_MASK",
            "PSYS_PART_BOUNCE_MASK",
            "PSYS_PART_WIND_MASK",
            "PSYS_PART_FOLLOW_SRC_MASK",
            "PSYS_PART_FOLLOW_VELOCITY_MASK",
            "PSYS_PART_TARGET_POS_MASK",
            "PSYS_PART_TARGET_LINEAR_MASK",
            "PSYS_PART_EMISSIVE_MASK",
            "PSYS_PART_RIBBON_MASK",
        )
        for (flagName in expectedFlags) {
            assertTrue("Missing $flagName in LSL:\n$fullLsl", fullLsl.contains(flagName))
        }

        val noFlagsLsl = ParticleLslGenerator.generate(
            ParticlePreset.SMOKE.toParticleParams().copy(dataFlags = 0L, startGlow = 0f, endGlow = 0f),
        )
        assertTrue("Expected PSYS_PART_FLAGS, 0 in LSL:\n$noFlagsLsl", noFlagsLsl.contains("PSYS_PART_FLAGS, 0"))
    }

    @Test
    fun emitsColorScaleVectorsGlowAndBlendExtensionsOnlyWhenActive() {
        val texId = UUID.fromString("12345678-1234-5678-9abc-123456789abc")
        val targetId = UUID.fromString("abcdef01-2345-6789-abcd-ef0123456789")
        val params = ParticlePreset.FIRE.toParticleParams().copy(
            textureId = texId,
            targetId = targetId,
            dataFlags = ParticleParams.FLAG_INTERP_COLOR or ParticleParams.FLAG_TARGET_POS,
            startColor = floatArrayOf(1.0f, 0.5f, 0.25f, 0.9f),
            endColor = floatArrayOf(0.2f, 0.1f, 0.0f, 0.0f),
            startScaleX = 0.5f,
            startScaleY = 0.75f,
            endScaleX = 1.25f,
            endScaleY = 2.0f,
            startGlow = 0.4f,
            endGlow = 0.1f,
            blendFuncSource = ParticleParams.BF_SOURCE_ALPHA,
            blendFuncDest = ParticleParams.BF_ONE,
        )
        val lsl = ParticleLslGenerator.generate(params)
        assertTrue(lsl.contains("PSYS_PART_START_COLOR, <1.0, 0.5, 0.25>"))
        assertTrue(lsl.contains("PSYS_PART_END_COLOR, <0.2, 0.1, 0.0>"))
        assertTrue(lsl.contains("PSYS_PART_START_ALPHA, 0.9"))
        assertTrue(lsl.contains("PSYS_PART_END_ALPHA, 0.0"))
        assertTrue(lsl.contains("PSYS_PART_START_SCALE, <0.5, 0.75, 0.0>"))
        assertTrue(lsl.contains("PSYS_PART_END_SCALE, <1.25, 2.0, 0.0>"))
        assertTrue(lsl.contains("PSYS_SRC_TEXTURE, \"$texId\""))
        assertTrue(lsl.contains("PSYS_SRC_TARGET_KEY, (key)\"$targetId\""))
        assertTrue(lsl.contains("PSYS_PART_START_GLOW, 0.4"))
        assertTrue(lsl.contains("PSYS_PART_END_GLOW, 0.1"))
        assertTrue(lsl.contains("PSYS_PART_BLEND_FUNC_SOURCE, PSYS_PART_BF_SOURCE_ALPHA"))
        assertTrue(lsl.contains("PSYS_PART_BLEND_FUNC_DEST, PSYS_PART_BF_ONE"))

        val legacyParams = ParticlePreset.SMOKE.toParticleParams()
        val legacyLsl = ParticleLslGenerator.generate(legacyParams)
        assertFalse(legacyLsl.contains("PSYS_PART_START_GLOW"))
        assertFalse(legacyLsl.contains("PSYS_PART_BLEND_FUNC_SOURCE"))
        assertFalse(legacyLsl.contains("PSYS_SRC_TEXTURE"))
        assertFalse(legacyLsl.contains("PSYS_SRC_TARGET_KEY"))
    }

    @Test
    fun emitsAllBlendFunctionConstants() {
        val expected = mapOf(
            ParticleParams.BF_ONE to "PSYS_PART_BF_ONE",
            ParticleParams.BF_ZERO to "PSYS_PART_BF_ZERO",
            ParticleParams.BF_DEST_COLOR to "PSYS_PART_BF_DEST_COLOR",
            ParticleParams.BF_SOURCE_COLOR to "PSYS_PART_BF_SOURCE_COLOR",
            ParticleParams.BF_ONE_MINUS_DEST_COLOR to "PSYS_PART_BF_ONE_MINUS_DEST_COLOR",
            ParticleParams.BF_ONE_MINUS_SOURCE_COLOR to "PSYS_PART_BF_ONE_MINUS_SOURCE_COLOR",
            ParticleParams.BF_SOURCE_ALPHA to "PSYS_PART_BF_SOURCE_ALPHA",
            ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA to "PSYS_PART_BF_ONE_MINUS_SOURCE_ALPHA",
        )
        for ((bf, constantName) in expected) {
            assertEquals(constantName, ParticleLslGenerator.blendFuncConstant(bf))
        }
    }

    @Test
    fun formatsNumbersWithDotSeparatorUnderCommaDecimalLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val lsl = ParticleLslGenerator.generate(ParticlePreset.FIRE.toParticleParams())
            assertTrue(lsl.contains("PSYS_SRC_BURST_RATE, 0.05"))
            assertTrue(lsl.contains("PSYS_PART_MAX_AGE, 1.8"))
            assertFalse(lsl.contains("0,05"))
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun clampsOutOfRangeInputsToPsBlockLimits() {
        val extreme = ParticlePreset.FIRE.toParticleParams().copy(
            pattern = 0xFF,
            burstRate = -5f,
            burstRadius = 999f,
            burstPartCount = 500,
            partMaxAge = 120f,
            startScaleX = 0.001f,
            endScaleY = 99f,
            startGlow = 3.5f,
            endGlow = -1f,
            partAcceleration = Vec3(500f, -500f, Float.NaN),
            angularVelocity = Vec3(Float.POSITIVE_INFINITY, -999f, 999f),
            blendFuncSource = 99,
            blendFuncDest = -3,
        )
        val clamped = ParticleParamsClamping.clamp(extreme)
        assertEquals(ParticleParams.PATTERN_EXPLODE, clamped.pattern)
        assertEquals(0f, clamped.burstRate, 1e-6f)
        assertEquals(ParticleParamsClamping.MAX_BURST_RADIUS, clamped.burstRadius, 1e-6f)
        assertEquals(255, clamped.burstPartCount)
        assertEquals(ParticleParamsClamping.MAX_PART_MAX_AGE, clamped.partMaxAge, 1e-6f)
        assertEquals(ParticleParamsClamping.MIN_SCALE, clamped.startScaleX, 1e-6f)
        assertEquals(ParticleParamsClamping.MAX_SCALE, clamped.endScaleY, 1e-6f)
        assertEquals(1f, clamped.startGlow, 1e-6f)
        assertEquals(0f, clamped.endGlow, 1e-6f)
        assertEquals(100f, clamped.partAcceleration.x, 1e-6f)
        assertEquals(-100f, clamped.partAcceleration.y, 1e-6f)
        assertEquals(0f, clamped.partAcceleration.z, 1e-6f)
        assertEquals(ParticleParams.BF_SOURCE_ALPHA, clamped.blendFuncSource)
        assertEquals(ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA, clamped.blendFuncDest)
    }

    @Test
    fun allSevenPresetsRoundTripThroughPsBlockEncodeAndParse() {
        assertEquals(7, ParticlePreset.entries.size)
        for (preset in ParticlePreset.entries) {
            val params = preset.toParticleParams()
            val encoded = params.encode()
            val parsed = ParticleParams.parse(encoded)
            assertNotNull("Failed to parse encoded PSBlock for $preset", parsed)
            assertEquals(params.pattern, parsed!!.pattern)
            assertEquals(params.burstPartCount, parsed.burstPartCount)
            assertEquals(params.blendFuncSource, parsed.blendFuncSource)
            assertEquals(params.blendFuncDest, parsed.blendFuncDest)

            val lsl = ParticleLslGenerator.generate(params)
            assertTrue(lsl.contains("llParticleSystem(["))
            assertTrue(lsl.contains("state_entry()"))
        }
    }
}
