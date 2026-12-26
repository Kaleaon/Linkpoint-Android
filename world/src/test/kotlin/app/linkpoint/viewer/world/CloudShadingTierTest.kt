package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral tests verifying cloud shading tier resolution (`uCloudQuality`) across
 * [GraphicsPreset], [DeviceTier], Battery Saver, thermal throttling, GPU overload, and
 * software-renderer fallback in [WorldRenderOptimization] and [EnvironmentRenderer].
 */
class CloudShadingTierTest {

    @Test
    fun presetFlagsEnableVolumetricCloudsOnlyOnHighThroughUltra() {
        for (preset in listOf(GraphicsPreset.LOW, GraphicsPreset.LOW_MID, GraphicsPreset.MID, GraphicsPreset.MID_HIGH)) {
            assertFalse("${preset.label} must default volumetricCloudsEnabled=false", preset.volumetricCloudsEnabled)
        }
        for (preset in listOf(GraphicsPreset.HIGH, GraphicsPreset.HIGH_ULTRA, GraphicsPreset.ULTRA)) {
            assertTrue("${preset.label} must default volumetricCloudsEnabled=true", preset.volumetricCloudsEnabled)
        }
    }

    @Test
    fun shaderParamValuesMatchLegacyAndVolumetricModes() {
        assertEquals(0f, CloudShadingTier.LEGACY_SINGLE_TAP.shaderParamValue, 0f)
        assertEquals(1f, CloudShadingTier.VOLUMETRIC_CIRRUS.shaderParamValue, 0f)
    }

    @Test
    fun resolvesVolumetricCirrusOnlyForUnconstrainedHighThroughUltra() {
        for (deviceTier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            for (preset in GraphicsPreset.entries) {
                val expected = if (preset.level >= GraphicsPreset.HIGH.level) {
                    CloudShadingTier.VOLUMETRIC_CIRRUS
                } else {
                    CloudShadingTier.LEGACY_SINGLE_TAP
                }
                assertEquals(
                    "WorldRenderOptimization.resolveCloudShadingTier for ${preset.name} on $deviceTier",
                    expected,
                    WorldRenderOptimization.resolveCloudShadingTier(
                        presetLevel = preset.level,
                        deviceTier = deviceTier,
                    ),
                )
                assertEquals(
                    "EnvironmentRenderer.resolveCloudShadingTier for ${preset.name} on $deviceTier",
                    expected,
                    EnvironmentRenderer.resolveCloudShadingTier(
                        preset = preset,
                        deviceTier = deviceTier,
                    ),
                )
                val profile = WorldRenderOptimization.resolveQualityPostOptions(
                    antiAliasingMode = preset.antiAliasingMode,
                    ssaoQuality = preset.ssaoQuality,
                    ssrEnabled = preset.ssrEnabled,
                    dynamicSkyIbl = preset.dynamicSkyIbl,
                    postProcessingActive = true,
                    deviceTier = deviceTier,
                    presetLevel = preset.level,
                )
                assertEquals(
                    "QualityPostOptionsProfile.cloudShadingTier for ${preset.name} on $deviceTier",
                    expected,
                    profile.cloudShadingTier,
                )
            }
        }
    }

    @Test
    fun constrainedTierForcesLegacySingleTapForAllPresets() {
        for (preset in GraphicsPreset.entries) {
            assertEquals(
                "CONSTRAINED must force legacy 1-tap for ${preset.name}",
                CloudShadingTier.LEGACY_SINGLE_TAP,
                WorldRenderOptimization.resolveCloudShadingTier(
                    presetLevel = preset.level,
                    deviceTier = DeviceTier.CONSTRAINED,
                ),
            )
            assertEquals(
                "EnvironmentRenderer CONSTRAINED must force legacy 1-tap for ${preset.name}",
                CloudShadingTier.LEGACY_SINGLE_TAP,
                EnvironmentRenderer.resolveCloudShadingTier(
                    preset = preset,
                    deviceTier = DeviceTier.CONSTRAINED,
                ),
            )
            val profile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = preset.antiAliasingMode,
                ssaoQuality = preset.ssaoQuality,
                ssrEnabled = preset.ssrEnabled,
                dynamicSkyIbl = preset.dynamicSkyIbl,
                postProcessingActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                presetLevel = preset.level,
            )
            assertEquals(
                "CONSTRAINED profile must force legacy 1-tap for ${preset.name}",
                CloudShadingTier.LEGACY_SINGLE_TAP,
                profile.cloudShadingTier,
            )
        }
    }

    @Test
    fun batterySaverThermalThrottlingGpuOverloadAndNoPostForceLegacySingleTap() {
        val highPresets = listOf(GraphicsPreset.HIGH, GraphicsPreset.HIGH_ULTRA, GraphicsPreset.ULTRA)
        for (preset in highPresets) {
            // Battery Saver
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                WorldRenderOptimization.resolveCloudShadingTier(
                    presetLevel = preset.level,
                    deviceTier = DeviceTier.HIGH_END,
                    batterySaverEnabled = true,
                ),
            )
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                EnvironmentRenderer.resolveCloudShadingTier(
                    preset = preset,
                    deviceTier = DeviceTier.HIGH_END,
                    batterySaverEnabled = true,
                ),
            )

            // Thermal throttling
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                WorldRenderOptimization.resolveCloudShadingTier(
                    presetLevel = preset.level,
                    deviceTier = DeviceTier.HIGH_END,
                    thermalThrottling = true,
                ),
            )
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                EnvironmentRenderer.resolveCloudShadingTier(
                    preset = preset,
                    deviceTier = DeviceTier.HIGH_END,
                    thermalThrottling = true,
                ),
            )

            // GPU overload
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                WorldRenderOptimization.resolveCloudShadingTier(
                    presetLevel = preset.level,
                    deviceTier = DeviceTier.HIGH_END,
                    gpuOverloaded = true,
                ),
            )

            // Software renderer / post-processing unsupported
            assertEquals(
                CloudShadingTier.LEGACY_SINGLE_TAP,
                WorldRenderOptimization.resolveCloudShadingTier(
                    presetLevel = preset.level,
                    deviceTier = DeviceTier.HIGH_END,
                    postProcessingSupported = false,
                ),
            )

            val throttledProfile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = preset.antiAliasingMode,
                ssaoQuality = preset.ssaoQuality,
                ssrEnabled = preset.ssrEnabled,
                dynamicSkyIbl = preset.dynamicSkyIbl,
                postProcessingActive = true,
                batterySaverEnabled = true,
                thermalThrottling = true,
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = preset.level,
            )
            assertEquals(
                "Throttled profile must step down ${preset.name} to legacy 1-tap",
                CloudShadingTier.LEGACY_SINGLE_TAP,
                throttledProfile.cloudShadingTier,
            )
        }
    }
}
