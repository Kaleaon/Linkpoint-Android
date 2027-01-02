package app.linkpoint.core

import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.scene.FilamentRenderPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class FilamentThermalPreThrottlePolicyTest {

    @get:Rule
    val timeout: Timeout = Timeout.seconds(10)

    private fun sampleAuroraFrame(): AuroraAtmosphereFrame = AuroraAtmosphereFrame(
        godRaysStrength = 0.85f,
        sunScreenU = 0.5f,
        sunScreenV = 0.5f,
        godRaysColor = floatArrayOf(1f, 0.95f, 0.85f),
        lightIsSun = true,
        sunAlignment = 0.9f,
        auroraStrength = 0.7f,
        auroraPhase = 0.25f,
        auroraPrimaryColor = floatArrayOf(0.14f, 0.92f, 0.60f),
        auroraSecondaryColor = floatArrayOf(0.56f, 0.24f, 0.90f),
        fogDensity = 0.025f,
        fogHeightFalloff = 0.03f,
        fogHorizonColor = floatArrayOf(0.75f, 0.82f, 0.95f),
        fogInscatterColor = floatArrayOf(1f, 0.95f, 0.9f),
        fogInscatterPower = 24f,
        underwater = false,
        bloomEnabled = true,
        bloomStrength = 0.8f,
        bloomThreshold = 0.85f,
        exposure = 1.0f,
    )

    @Test
    fun `PRE_THROTTLE keeps core view quality and shadows enabled while shedding optional post-FX and secondary offscreen work`() {
        val preThrottle = FilamentRenderPolicy.resolvePowerLoadPolicy(
            thermalThrottling = false,
            thermalPreThrottle = true,
        )
        assertFalse(preThrottle.isConstrained)
        assertTrue(preThrottle.isSoftConstrained)
        assertTrue(preThrottle.thermalPreThrottle)
        assertTrue(preThrottle.allowHighViewQuality)
        assertTrue(preThrottle.allowLitWaterShadows)
        assertTrue(preThrottle.allowPointLightShadows)

        assertFalse(preThrottle.allowOptionalPostFx)
        assertFalse(preThrottle.allowWaterRefraction)
        assertFalse(preThrottle.allowDynamicIblRebuilds)
        assertFalse(preThrottle.allowLocalProbeCapture)
        assertFalse(preThrottle.allowDynamicProbeRecapture)
        assertFalse(preThrottle.allowPlanarMirrors)
        assertFalse(preThrottle.allowWaterPlanarReflection)
        assertFalse(preThrottle.allowLocalProbeShadows)
        assertFalse(preThrottle.allowPlanarMirrorShadows)
        assertFalse(preThrottle.allowWaterPlanarReflectionShadows)

        val post = FilamentRenderPolicy.resolvePostProcess(
            glowOn = true,
            auroraSettings = AuroraRenderSettings(bloomStrength = 0.8f),
            auroraFrame = sampleAuroraFrame(),
            powerPolicy = preThrottle,
        )
        assertFalse(post.bloomEnabled)

        val viewQuality = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = 6,
            dynamicSkyIbl = true,
            powerPolicy = preThrottle,
        )
        assertTrue(viewQuality.ssaoEnabled)
        assertTrue(viewQuality.ssrEnabled)

        assertEquals(
            FilamentRenderPolicy.OFFSCREEN_PASS_BUDGET_BALANCED_UNITS,
            FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                deviceTier = DeviceTier.STANDARD,
                powerPolicy = preThrottle,
            ),
        )
    }

    @Test
    fun `THROTTLED and hard guards still enforce full constrained shedding and CONSERVE offscreen budget`() {
        val hardPolicies = listOf(
            FilamentRenderPolicy.resolvePowerLoadPolicy(thermalThrottling = true),
            FilamentRenderPolicy.resolvePowerLoadPolicy(thermalThrottling = true, thermalPreThrottle = true),
            FilamentRenderPolicy.resolvePowerLoadPolicy(batterySaverEnabled = true),
            FilamentRenderPolicy.resolvePowerLoadPolicy(gpuOverloaded = true),
            FilamentRenderPolicy.resolvePowerLoadPolicy(conserveMode = true),
        )
        for (policy in hardPolicies) {
            assertTrue(policy.isConstrained)
            assertTrue(policy.isSoftConstrained)
            assertFalse(policy.allowHighViewQuality)
            assertFalse(policy.allowLitWaterShadows)
            assertFalse(policy.allowPointLightShadows)
            assertFalse(policy.allowOptionalPostFx)
            assertFalse(policy.allowWaterRefraction)
            assertEquals(
                FilamentRenderPolicy.OFFSCREEN_PASS_BUDGET_CONSERVE_UNITS,
                FilamentRenderPolicy.resolveOffscreenPassBudgetCap(
                    deviceTier = DeviceTier.STANDARD,
                    powerPolicy = policy,
                ),
            )
        }
    }
}
