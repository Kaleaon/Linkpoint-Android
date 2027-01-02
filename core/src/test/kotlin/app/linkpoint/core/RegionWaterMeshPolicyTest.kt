package app.linkpoint.core

import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.RegionWaterMeshMode
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.core.env.UnderwaterCausticsPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class RegionWaterMeshPolicyTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    @Test
    fun selectsFlatQuadWithZeroDisplacementOnEveryConstrainedInput() {
        val constrainedCases = listOf(
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.CONSTRAINED,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.STANDARD,
                effectsBudgetTier = EffectsQualityTier.LOW,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.LOW,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                batterySaverEnabled = true,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.STANDARD,
                effectsBudgetTier = EffectsQualityTier.HIGH,
                batterySaverEnabled = true,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                thermalThrottling = true,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                conserveMode = true,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                gpuOverloaded = true,
            ),
            RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.STANDARD,
                effectsBudgetTier = EffectsQualityTier.MEDIUM,
                gpuOverloaded = true,
            ),
        )

        for (resolved in constrainedCases) {
            assertEquals(RegionWaterMeshConfig.FLAT_QUAD, resolved)
            assertEquals(RegionWaterMeshMode.FLAT_QUAD, resolved.mode)
            assertEquals(0f, resolved.waveDisplacementScale, 0f)
            assertFalse(resolved.usesLodGrid)
        }
    }

    @Test
    fun preservesLodGridAndTierDisplacementScalesWhenUnconstrained() {
        for (budgetTier in EffectsQualityTier.entries.filter { it != EffectsQualityTier.LOW }) {
            val standard = RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.STANDARD,
                effectsBudgetTier = budgetTier,
            )
            assertEquals(RegionWaterMeshConfig.STANDARD_LOD, standard)
            assertEquals(RegionWaterMeshMode.LOD_GRID, standard.mode)
            assertEquals(0.14f, standard.waveDisplacementScale, 1e-6f)
            assertTrue(standard.usesLodGrid)

            val highEnd = RegionWaterMeshPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                effectsBudgetTier = budgetTier,
            )
            assertEquals(RegionWaterMeshConfig.HIGH_END_LOD, highEnd)
            assertEquals(RegionWaterMeshMode.LOD_GRID, highEnd.mode)
            assertEquals(0.22f, highEnd.waveDisplacementScale, 1e-6f)
            assertTrue(highEnd.usesLodGrid)
        }
    }

    @Test
    fun matchesUnderwaterCausticsPolicyGatingAcrossFullStateMatrix() {
        for (tier in DeviceTier.entries) {
            for (budgetTier in EffectsQualityTier.entries) {
                for (battery in listOf(false, true)) {
                    for (thermal in listOf(false, true)) {
                        for (conserve in listOf(false, true)) {
                            for (gpuOverloaded in listOf(false, true)) {
                                val caustics = UnderwaterCausticsPolicy.resolve(
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                val mesh = RegionWaterMeshPolicy.resolve(
                                    deviceTier = tier,
                                    effectsBudgetTier = budgetTier,
                                    batterySaverEnabled = battery,
                                    thermalThrottling = thermal,
                                    conserveMode = conserve,
                                    gpuOverloaded = gpuOverloaded,
                                )
                                assertEquals(
                                    "Parity mismatch for tier=$tier budget=$budgetTier battery=$battery thermal=$thermal conserve=$conserve gpuOverloaded=$gpuOverloaded",
                                    caustics.enabled,
                                    mesh.usesLodGrid,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
