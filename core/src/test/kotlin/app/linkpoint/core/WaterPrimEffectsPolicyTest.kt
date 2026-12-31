package app.linkpoint.core

import app.linkpoint.core.env.UnderwaterCausticsConfig
import app.linkpoint.core.env.UnderwaterCausticsPolicy
import app.linkpoint.core.env.WaterPrimEffects
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class WaterPrimEffectsPolicyTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    @Test
    fun disablesOnConstrainedLowEffectsTierBatteryThermalConserveAndGpuOverload() {
        // Runtime policies are decoupled from basePresetLevel (64cf7d9e): the low
        // effects-budget tier is the guardrail that replaced low graphics presets.
        val guardedCases = listOf(
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.CONSTRAINED,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
            ),
            WaterPrimEffectsPolicy.resolve(5f, true, DeviceTier.HIGH_END, effectsBudgetTier = EffectsQualityTier.LOW),
            WaterPrimEffectsPolicy.resolve(5f, true, DeviceTier.STANDARD, effectsBudgetTier = EffectsQualityTier.LOW),
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                batterySaverEnabled = true,
            ),
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                thermalThrottling = true,
            ),
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                conserveMode = true,
            ),
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                gpuOverloaded = true,
            ),
            WaterPrimEffectsPolicy.resolve(
                5f,
                true,
                DeviceTier.STANDARD,
                effectsBudgetTier = EffectsQualityTier.MEDIUM,
                gpuOverloaded = true,
            ),
        )
        for (resolved in guardedCases) {
            assertEquals(WaterPrimEffects.DISABLED, resolved)
            assertEquals(0f, resolved.caustics, 0f)
            assertFalse(resolved.volumetricLighting)
        }
    }

    @Test
    fun preservesAuthoredValuesWhenAllGuardrailsClear() {
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (budgetTier in EffectsQualityTier.entries.filter { it != EffectsQualityTier.LOW }) {
                val resolved = WaterPrimEffectsPolicy.resolve(
                    rawCaustics = 6.25f,
                    rawVolumetricLighting = true,
                    deviceTier = tier,
                    effectsBudgetTier = budgetTier,
                )
                assertEquals(6.25f, resolved.caustics, 1e-6f)
                assertTrue(resolved.volumetricLighting)

                val authoredOff = WaterPrimEffectsPolicy.resolve(
                    rawCaustics = 0f,
                    rawVolumetricLighting = false,
                    deviceTier = tier,
                    effectsBudgetTier = budgetTier,
                )
                assertEquals(0f, authoredOff.caustics, 0f)
                assertFalse(authoredOff.volumetricLighting)
            }
        }
    }

    @Test
    fun sanitizesNullNonFiniteNegativeAndOutOfRangeCaustics() {
        assertEquals(0f, WaterPrimEffectsPolicy.sanitizeCaustics(null), 0f)
        assertEquals(0f, WaterPrimEffectsPolicy.sanitizeCaustics(Float.NaN), 0f)
        assertEquals(0f, WaterPrimEffectsPolicy.sanitizeCaustics(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, WaterPrimEffectsPolicy.sanitizeCaustics(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(0f, WaterPrimEffectsPolicy.sanitizeCaustics(-3.5f), 0f)
        assertEquals(4.5f, WaterPrimEffectsPolicy.sanitizeCaustics(4.5f), 1e-6f)
        assertEquals(WaterPrimEffectsPolicy.MAX_CAUSTICS, WaterPrimEffectsPolicy.sanitizeCaustics(25f), 0f)
    }

    @Test
    fun matchesUnderwaterCausticsPolicyAcrossFullStateMatrix() {
        for (tier in DeviceTier.entries) {
            for (budgetTier in EffectsQualityTier.entries) {
                for (battery in listOf(false, true)) {
                    for (thermal in listOf(false, true)) {
                        for (conserve in listOf(false, true)) {
                            for (gpuOverloaded in listOf(false, true)) {
                                val regionConfig = UnderwaterCausticsPolicy.resolve(
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                val primEnabled = WaterPrimEffectsPolicy.isEnabled(
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                val resolved = WaterPrimEffectsPolicy.resolve(
                                    rawCaustics = 4.0f,
                                    rawVolumetricLighting = true,
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                if (regionConfig == UnderwaterCausticsConfig.DISABLED) {
                                    assertFalse(primEnabled)
                                    assertEquals(0f, resolved.caustics, 0f)
                                    assertFalse(resolved.volumetricLighting)
                                } else {
                                    assertTrue(primEnabled)
                                    assertEquals(4.0f, resolved.caustics, 1e-6f)
                                    assertTrue(resolved.volumetricLighting)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
