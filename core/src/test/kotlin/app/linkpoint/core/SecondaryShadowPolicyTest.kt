package app.linkpoint.core

import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondaryShadowPolicyTest {

    @Test
    fun `shouldUseLocalProbeShadows enables probe shadows only on Standard and High tiers when sun shadows are active and battery saver is off`() {
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = true,
            ),
        )
    }

    @Test
    fun `shouldUsePlanarMirrorShadows enables mirror shadows only on Standard and High tiers when sun shadows are active and battery saver is off`() {
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = false,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = false,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = false,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                sunShadowsActive = true,
                deviceTier = DeviceTier.HIGH_END,
                batterySaver = true,
            ),
        )
    }

    @Test
    fun `shadowDetail overloads respect shadowDetail, deviceTier, and batterySaver`() {
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                shadowDetail = 0,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                shadowDetail = 0,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                shadowDetail = 1,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                shadowDetail = 1,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertTrue(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUseLocalProbeShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = true,
            ),
        )
        assertFalse(
            FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                shadowDetail = 3,
                deviceTier = DeviceTier.STANDARD,
                batterySaver = true,
            ),
        )
    }

    @Test
    fun `secondary shadows shed under GPU overload, thermal throttling, conserve mode, and battery saver then recover`() {
        val normalPolicy = FilamentPowerLoadPolicy()
        assertTrue(normalPolicy.allowLocalProbeShadows)
        assertTrue(normalPolicy.allowPlanarMirrorShadows)

        val constrainedPolicies = listOf(
            FilamentPowerLoadPolicy(gpuOverloaded = true),
            FilamentPowerLoadPolicy(thermalThrottling = true),
            FilamentPowerLoadPolicy(conserveMode = true),
            FilamentPowerLoadPolicy(batterySaverEnabled = true),
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (policy in constrainedPolicies) {
                assertFalse(policy.allowLocalProbeShadows)
                assertFalse(policy.allowPlanarMirrorShadows)
                assertFalse(
                    FilamentRenderPolicy.shouldUseLocalProbeShadows(
                        sunShadowsActive = true,
                        deviceTier = tier,
                        batterySaver = false,
                        powerPolicy = policy,
                    ),
                )
                assertFalse(
                    FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                        sunShadowsActive = true,
                        deviceTier = tier,
                        batterySaver = false,
                        powerPolicy = policy,
                    ),
                )
            }
            // Explicit default powerPolicy must not override batterySaver = true.
            assertFalse(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    sunShadowsActive = true,
                    deviceTier = tier,
                    batterySaver = true,
                    powerPolicy = normalPolicy,
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    sunShadowsActive = true,
                    deviceTier = tier,
                    batterySaver = true,
                    powerPolicy = normalPolicy,
                ),
            )
            // Recovers automatically when load and thermal constraints clear.
            assertTrue(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    sunShadowsActive = true,
                    deviceTier = tier,
                    batterySaver = false,
                    powerPolicy = normalPolicy,
                ),
            )
            assertTrue(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    sunShadowsActive = true,
                    deviceTier = tier,
                    batterySaver = false,
                    powerPolicy = normalPolicy,
                ),
            )
        }
    }

    @Test
    fun `shadowDetail overloads shed secondary shadows under GPU overload, cascade reduction, thermal throttling, and conserve mode then recover`() {
        val normalPolicy = FilamentPowerLoadPolicy()

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertFalse(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    gpuOverloaded = true,
                    powerPolicy = normalPolicy,
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    gpuOverloaded = true,
                    powerPolicy = normalPolicy,
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    cascadeReduction = 1,
                    powerPolicy = normalPolicy,
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    cascadeReduction = 1,
                    powerPolicy = normalPolicy,
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    powerPolicy = FilamentPowerLoadPolicy(thermalThrottling = true),
                ),
            )
            assertFalse(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    powerPolicy = FilamentPowerLoadPolicy(conserveMode = true),
                ),
            )
            assertTrue(
                FilamentRenderPolicy.shouldUseLocalProbeShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    gpuOverloaded = false,
                    cascadeReduction = 0,
                    powerPolicy = normalPolicy,
                ),
            )
            assertTrue(
                FilamentRenderPolicy.shouldUsePlanarMirrorShadows(
                    shadowDetail = 3,
                    deviceTier = tier,
                    gpuOverloaded = false,
                    cascadeReduction = 0,
                    powerPolicy = normalPolicy,
                ),
            )
        }
    }
}
