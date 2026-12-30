package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.UnderwaterCausticsConfig
import app.linkpoint.core.env.UnderwaterCausticsPolicy
import app.linkpoint.core.env.WaterRipplePolicy
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentQualityLevel
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.viewer.world.gles.resolveGlesWaterRippleConfig
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseQualityTierPinningTest {

    private val defaultGovernorBudget = AdaptiveFrameGovernor().currentSnapshot

    @Test
    fun everyPresetSnapshotPinsItsOwnBasePresetLevelAndPromotedDefaults() {
        for (preset in GraphicsPreset.entries) {
            val snap = preset.toSnapshot()
            assertEquals(preset.level, snap.basePresetLevel)
            assertEquals(preset.anisotropyLevel, snap.anisotropyLevel, 0.001f)
            assertEquals(preset.terrainTriplanarEnabled, snap.terrainTriplanarEnabled)
            assertEquals(preset.volumetricCloudsEnabled, snap.volumetricCloudsEnabled)
            assertEquals(preset.softShadowPcssEnabled, snap.softShadowPcssEnabled)
            assertEquals(preset.effectsBudgetTier, snap.effectsBudgetTier)
        }
    }

    @Test
    fun togglingAntiAliasingOnGlesCustomHighSnapshotDoesNotDriftBaseTierOrSideEffects() {
        val baseHigh = GraphicsPreset.HIGH.toSnapshot().copy(
            drawDistanceMeters = 192f,
            antiAliasingMode = AntiAliasingMode.TAA,
        )
        val toggledAa = baseHigh.copy(antiAliasingMode = AntiAliasingMode.NONE)

        // Stored basePresetLevel remains pinned to HIGH (4).
        assertEquals(GraphicsPreset.HIGH.level, baseHigh.basePresetLevel)
        assertEquals(GraphicsPreset.HIGH.level, toggledAa.basePresetLevel)

        // Display-only nearestPresetLevel ignores AA when excludeAntiAliasing = true (GLES).
        assertEquals(
            WorldRenderOptimization.nearestPresetLevel(baseHigh, excludeAntiAliasing = true),
            WorldRenderOptimization.nearestPresetLevel(toggledAa, excludeAntiAliasing = true),
        )

        val basePreset = GraphicsPreset.byLevel(baseHigh.basePresetLevel)
        val toggledPreset = GraphicsPreset.byLevel(toggledAa.basePresetLevel)

        // Anisotropy, terrain triplanar, cloud shading, and resolved effects budget stay identical.
        assertEquals(
            WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = baseHigh.anisotropyLevel,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = false,
                deviceTier = DeviceTier.STANDARD,
            ),
            WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = toggledAa.anisotropyLevel,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = false,
                deviceTier = DeviceTier.STANDARD,
            ),
            0.001f,
        )
        assertEquals(
            WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.NONE,
                ssaoQuality = baseHigh.ssaoQuality,
                ssrEnabled = baseHigh.ssrEnabled,
                dynamicSkyIbl = baseHigh.dynamicSkyIbl,
                presetLevel = basePreset.level,
                terrainTriplanarRequested = baseHigh.terrainTriplanarEnabled,
                volumetricCloudsRequested = baseHigh.volumetricCloudsEnabled,
            ).terrainTriplanarEnabled,
            WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.NONE,
                ssaoQuality = toggledAa.ssaoQuality,
                ssrEnabled = toggledAa.ssrEnabled,
                dynamicSkyIbl = toggledAa.dynamicSkyIbl,
                presetLevel = toggledPreset.level,
                terrainTriplanarRequested = toggledAa.terrainTriplanarEnabled,
                volumetricCloudsRequested = toggledAa.volumetricCloudsEnabled,
            ).terrainTriplanarEnabled,
        )
        assertEquals(
            SharedEffectsBudgetResolver.resolve(
                preset = basePreset,
                deviceTier = DeviceTier.STANDARD,
                drawDistanceMeters = baseHigh.drawDistanceMeters,
                governorBudget = defaultGovernorBudget,
                effectsBudgetTier = baseHigh.effectsBudgetTier,
            ),
            SharedEffectsBudgetResolver.resolve(
                preset = toggledPreset,
                deviceTier = DeviceTier.STANDARD,
                drawDistanceMeters = toggledAa.drawDistanceMeters,
                governorBudget = defaultGovernorBudget,
                effectsBudgetTier = toggledAa.effectsBudgetTier,
            ),
        )
    }

    @Test
    fun promotedControlsPropagateToPoliciesWhileRespectingCaps() {
        // Anisotropy: explicit 8x honors request on STANDARD, caps to 0f/1f under Battery Saver / thermal / CONSTRAINED.
        assertEquals(
            8f,
            WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = 8f,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = false,
                deviceTier = DeviceTier.STANDARD,
            ),
            0.001f,
        )
        assertTrue(
            WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = 8f,
                batterySaverEnabled = true,
                thermalThrottling = false,
                gpuOverloaded = false,
                deviceTier = DeviceTier.STANDARD,
            ) <= 1f,
        )
        assertTrue(
            WorldRenderOptimization.resolveAnisotropyLevel(
                requestedAnisotropyLevel = 8f,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = false,
                deviceTier = DeviceTier.CONSTRAINED,
            ) <= 2f,
        )

        // Terrain triplanar & volumetric clouds: explicit enable on MID preset, capped under thermal/CONSTRAINED.
        val enabledOnMid = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.FXAA,
            ssaoQuality = SsaoQuality.MEDIUM,
            ssrEnabled = false,
            dynamicSkyIbl = true,
            presetLevel = GraphicsPreset.MID.level,
            deviceTier = DeviceTier.STANDARD,
            terrainTriplanarRequested = true,
            volumetricCloudsRequested = true,
        )
        assertTrue(enabledOnMid.terrainTriplanarEnabled)
        assertTrue(enabledOnMid.terrainTriplanarFadeEndMeters > enabledOnMid.terrainTriplanarFadeStartMeters)
        assertEquals(
            CloudShadingTier.VOLUMETRIC_CIRRUS,
            WorldRenderOptimization.resolveCloudShadingTier(
                presetLevel = GraphicsPreset.MID.level,
                deviceTier = DeviceTier.STANDARD,
                volumetricCloudsRequested = true,
            ),
        )

        val cappedOnThermal = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            presetLevel = GraphicsPreset.ULTRA.level,
            thermalThrottling = true,
            deviceTier = DeviceTier.HIGH_END,
            terrainTriplanarRequested = true,
            volumetricCloudsRequested = true,
        )
        assertFalse(cappedOnThermal.terrainTriplanarEnabled)
        assertEquals(
            CloudShadingTier.LEGACY_SINGLE_TAP,
            WorldRenderOptimization.resolveCloudShadingTier(
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = true,
                volumetricCloudsRequested = true,
            ),
        )

        // EffectsBudgetTier: explicit ULTRA on MID preset increases particle/light budget, while CONSTRAINED still caps.
        val midWithUltraEffects = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.MID,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = 192f,
            governorBudget = defaultGovernorBudget,
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
        )
        val midWithLowEffects = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.MID,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = 192f,
            governorBudget = defaultGovernorBudget,
            effectsBudgetTier = EffectsBudgetTier.LOW,
        )
        assertTrue(midWithUltraEffects.maxParticles > midWithLowEffects.maxParticles)
        assertTrue(midWithUltraEffects.maxFilamentLocalLights > midWithLowEffects.maxFilamentLocalLights)
        assertTrue(midWithUltraEffects.maxWeatherDrops > midWithLowEffects.maxWeatherDrops)

        val constrainedUltraEffects = SharedEffectsBudgetResolver.resolve(
            preset = GraphicsPreset.ULTRA,
            deviceTier = DeviceTier.CONSTRAINED,
            drawDistanceMeters = 192f,
            governorBudget = defaultGovernorBudget,
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
        )
        assertTrue(constrainedUltraEffects.maxParticles < midWithUltraEffects.maxParticles)
        assertTrue(constrainedUltraEffects.maxFilamentLocalLights < midWithUltraEffects.maxFilamentLocalLights)
    }

    @Test
    fun pinnedBasePresetLevelPreventsRuntimePolicyDriftWhenNearestPresetDrifts() {
        val customizedHigh = GraphicsPreset.HIGH.toSnapshot().copy(
            drawDistanceMeters = 64f,
            maxDrawnObjects = 350,
            lodFactor = 0.75f,
            shadowDetail = 0,
            dynamicSkyIbl = false,
            glowOn = false,
            antiAliasingMode = AntiAliasingMode.NONE,
            ssaoQuality = SsaoQuality.OFF,
            ssrEnabled = false,
            maxTextureDimension = 256,
        )

        val driftedNearestLevel = WorldRenderOptimization.nearestPresetLevel(
            customizedHigh,
            excludeAntiAliasing = true,
        )
        assertTrue(
            "Expected customized HIGH snapshot nearestPresetLevel to drift downward, got $driftedNearestLevel",
            driftedNearestLevel <= GraphicsPreset.LOW_MID.level,
        )

        // Stored basePresetLevel stays pinned to HIGH, and GraphicsPreset.byLevel clamps out-of-range values safely.
        assertEquals(GraphicsPreset.HIGH.level, customizedHigh.basePresetLevel)
        val pinnedPreset = GraphicsPreset.byLevel(customizedHigh.basePresetLevel)
        val driftedPreset = GraphicsPreset.byLevel(driftedNearestLevel)
        assertEquals(GraphicsPreset.HIGH, pinnedPreset)
        assertEquals(GraphicsPreset.LOW, GraphicsPreset.byLevel(-1))
        assertEquals(GraphicsPreset.ULTRA, GraphicsPreset.byLevel(99))

        // SharedEffectsBudgetResolver retains pinned HIGH budgets instead of dropping to the drifted preset.
        val pinnedEffectsBudget = SharedEffectsBudgetResolver.resolve(
            preset = pinnedPreset,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = customizedHigh.drawDistanceMeters,
            governorBudget = defaultGovernorBudget,
        )
        val driftedEffectsBudget = SharedEffectsBudgetResolver.resolve(
            preset = driftedPreset,
            deviceTier = DeviceTier.HIGH_END,
            drawDistanceMeters = customizedHigh.drawDistanceMeters,
            governorBudget = defaultGovernorBudget,
        )
        assertTrue(pinnedEffectsBudget.maxFilamentLocalLights > driftedEffectsBudget.maxFilamentLocalLights)
        assertTrue(pinnedEffectsBudget.maxGlesLocalLights > driftedEffectsBudget.maxGlesLocalLights)
        assertTrue(pinnedEffectsBudget.maxParticles > driftedEffectsBudget.maxParticles)
        assertTrue(pinnedEffectsBudget.maxWeatherDrops > driftedEffectsBudget.maxWeatherDrops)
        assertEquals(
            pinnedEffectsBudget,
            SharedEffectsBudgetResolver.resolve(
                preset = pinnedPreset,
                deviceTier = DeviceTier.HIGH_END,
                drawDistanceMeters = customizedHigh.drawDistanceMeters,
                governorBudget = defaultGovernorBudget,
                effectsBudgetTier = customizedHigh.effectsBudgetTier,
            ),
        )

        // GLES water ripple policy follows explicit effectsBudgetTier regardless of drifted nearestPresetLevel.
        val pinnedRippleConfig = resolveGlesWaterRippleConfig(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = pinnedPreset.level,
            batterySaverEnabled = false,
            thermalThrottling = false,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            effectsBudgetTier = customizedHigh.effectsBudgetTier,
        )
        val driftedRippleConfig = resolveGlesWaterRippleConfig(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = driftedPreset.level,
            batterySaverEnabled = false,
            thermalThrottling = false,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            effectsBudgetTier = customizedHigh.effectsBudgetTier,
        )
        val lowBudgetRippleConfig = resolveGlesWaterRippleConfig(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = pinnedPreset.level,
            batterySaverEnabled = false,
            thermalThrottling = false,
            appliedThermalTier = ThermalHeadroomTier.NORMAL,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            effectsBudgetTier = EffectsBudgetTier.LOW,
        )
        assertEquals(WaterRippleTierConfig.HIGH, pinnedRippleConfig)
        assertEquals(WaterRippleTierConfig.HIGH, driftedRippleConfig)
        assertEquals(WaterRippleTierConfig.DISABLED, lowBudgetRippleConfig)

        // GLES terrain triplanar honors the pinned preset and explicit request while respecting budget/thermal caps.
        assertTrue(
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = pinnedPreset,
                deviceTier = DeviceTier.HIGH_END,
                terrainTriplanarRequested = customizedHigh.terrainTriplanarEnabled,
            ),
        )
        assertFalse(
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = driftedPreset,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertFalse(
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                preset = pinnedPreset,
                deviceTier = DeviceTier.HIGH_END,
                terrainTriplanarRequested = customizedHigh.terrainTriplanarEnabled,
            ),
        )
    }

    @Test
    fun decoupledPoliciesReturnIdenticalResultsForBasePresetLevel0And6WhenExplicitControlsMatch() {
        val powerPolicy = FilamentPowerLoadPolicy()
        for (tier in DeviceTier.entries) {
            val postLow = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.TAA,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                postProcessingActive = true,
                bloomEnabled = true,
                deviceTier = tier,
                presetLevel = GraphicsPreset.LOW.level,
                directionalContactShadowsActive = false,
                terrainTriplanarRequested = true,
                volumetricCloudsRequested = true,
            )
            val postUltra = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.TAA,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                postProcessingActive = true,
                bloomEnabled = true,
                deviceTier = tier,
                presetLevel = GraphicsPreset.ULTRA.level,
                directionalContactShadowsActive = false,
                terrainTriplanarRequested = true,
                volumetricCloudsRequested = true,
            )
            assertEquals("resolveQualityPostOptions must be invariant to basePresetLevel on $tier", postLow, postUltra)

            val ssrLow = FilamentRenderPolicy.resolveSsrQuality(
                ssrRequested = true,
                dynamicSkyIbl = true,
                presetLevel = GraphicsPreset.LOW.level,
                deviceTier = tier,
            )
            val ssrUltra = FilamentRenderPolicy.resolveSsrQuality(
                ssrRequested = true,
                dynamicSkyIbl = true,
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = tier,
            )
            assertEquals("resolveSsrQuality must be invariant to basePresetLevel on $tier", ssrLow, ssrUltra)

            val taaLow = FilamentRenderPolicy.resolveTaaQuality(
                taaRequested = true,
                postProcessingActive = true,
                dynamicResolutionActive = false,
                fsrUpscalingActive = false,
                motionVectorsEnabled = true,
                presetLevel = GraphicsPreset.LOW.level,
                deviceTier = tier,
            )
            val taaUltra = FilamentRenderPolicy.resolveTaaQuality(
                taaRequested = true,
                postProcessingActive = true,
                dynamicResolutionActive = false,
                fsrUpscalingActive = false,
                motionVectorsEnabled = true,
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = tier,
            )
            assertEquals("resolveTaaQuality must be invariant to basePresetLevel on $tier", taaLow, taaUltra)

            val pcssLow = FilamentRenderPolicy.resolveSoftShadowOptions(
                shadowType = FilamentShadowType.PCSS,
                presetLevel = GraphicsPreset.LOW.level,
                deviceTier = tier,
            )
            val pcssUltra = FilamentRenderPolicy.resolveSoftShadowOptions(
                shadowType = FilamentShadowType.PCSS,
                presetLevel = GraphicsPreset.ULTRA.level,
                deviceTier = tier,
            )
            assertEquals("resolveSoftShadowOptions must be invariant to basePresetLevel on $tier", pcssLow, pcssUltra)

            for (effectsTier in EffectsBudgetTier.entries) {
                val filamentEffectsTier = effectsTier.toFilamentQualityLevel()
                val probeLow = FilamentRenderPolicy.resolveLocalProbeResolution(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.LOW.level,
                    effectsBudgetTier = filamentEffectsTier,
                    powerPolicy = powerPolicy,
                )
                val probeUltra = FilamentRenderPolicy.resolveLocalProbeResolution(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.ULTRA.level,
                    effectsBudgetTier = filamentEffectsTier,
                    powerPolicy = powerPolicy,
                )
                assertEquals("resolveLocalProbeResolution must be invariant to basePresetLevel on $tier/$effectsTier", probeLow, probeUltra)

                val rippleLow = WaterRipplePolicy.resolve(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.LOW.level,
                    effectsBudgetTier = filamentEffectsTier,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                )
                val rippleUltra = WaterRipplePolicy.resolve(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.ULTRA.level,
                    effectsBudgetTier = filamentEffectsTier,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                )
                assertEquals("WaterRipplePolicy.resolve must be invariant to basePresetLevel on $tier/$effectsTier", rippleLow, rippleUltra)

                val causticsLow = UnderwaterCausticsPolicy.resolve(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.LOW.level,
                    effectsBudgetTier = filamentEffectsTier,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                )
                val causticsUltra = UnderwaterCausticsPolicy.resolve(
                    deviceTier = tier,
                    presetLevel = GraphicsPreset.ULTRA.level,
                    effectsBudgetTier = filamentEffectsTier,
                    batterySaverEnabled = false,
                    thermalThrottling = false,
                )
                assertEquals("UnderwaterCausticsPolicy.resolve must be invariant to basePresetLevel on $tier/$effectsTier", causticsLow, causticsUltra)
            }
        }
    }

    @Test
    fun enablingGranularFullTierControlsFromLowPresetActivatesFullTierEffectsOnHighEndWhileRespectingCaps() {
        val customizedLow = GraphicsPreset.LOW.toSnapshot().copy(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            softShadowPcssEnabled = true,
            terrainTriplanarEnabled = true,
            volumetricCloudsEnabled = true,
            effectsBudgetTier = EffectsBudgetTier.ULTRA,
        )
        assertEquals(GraphicsPreset.LOW.level, customizedLow.basePresetLevel)

        val unthrottled = FilamentPowerLoadPolicy()
        val highEndProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = customizedLow.antiAliasingMode,
            ssaoQuality = customizedLow.ssaoQuality,
            ssrEnabled = customizedLow.ssrEnabled,
            dynamicSkyIbl = customizedLow.dynamicSkyIbl,
            postProcessingActive = true,
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = customizedLow.basePresetLevel,
            directionalContactShadowsActive = false,
            terrainTriplanarRequested = customizedLow.terrainTriplanarEnabled,
            volumetricCloudsRequested = customizedLow.volumetricCloudsEnabled,
        )
        assertTrue(highEndProfile.ssaoEnabled)
        assertTrue(highEndProfile.ssaoBentNormals)
        assertTrue(highEndProfile.ssaoSsctEnabled)
        assertTrue(highEndProfile.taaEnabled)
        assertTrue(highEndProfile.taaDepthDisocclusion)
        assertEquals(FilamentRenderPolicy.ULTRA_TAA_VARIANCE_GAMMA, highEndProfile.taaVarianceGamma, 1e-4f)
        assertTrue(highEndProfile.ssrEnabled)
        assertEquals(FilamentRenderPolicy.ULTRA_HIGH_END_SSR_MAX_DISTANCE, highEndProfile.ssrMaxDistance, 1e-4f)
        assertEquals(FilamentRenderPolicy.ULTRA_HIGH_END_SSR_STRIDE, highEndProfile.ssrStride, 1e-4f)
        assertEquals(FilamentQualityLevel.HIGH, highEndProfile.hdrColorBufferQuality)
        assertTrue(highEndProfile.terrainTriplanarEnabled)
        assertEquals(128f, highEndProfile.terrainTriplanarFadeStartMeters, 0.001f)
        assertEquals(192f, highEndProfile.terrainTriplanarFadeEndMeters, 0.001f)

        val pcssPlan = requireNotNull(
            FilamentRenderPolicy.resolveSoftShadowOptions(
                shadowType = FilamentShadowType.PCSS,
                presetLevel = customizedLow.basePresetLevel,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        assertEquals(0.85f, pcssPlan.penumbraScale, 1e-4f)
        assertEquals(0.85f, pcssPlan.penumbraRatioScale, 1e-4f)
        assertEquals(0.45f, pcssPlan.maxPenumbraRatio, 1e-4f)
        assertEquals(0.035f, pcssPlan.maxSearchRadius, 1e-4f)

        val effectsLevel = customizedLow.effectsBudgetTier.toFilamentQualityLevel()
        assertEquals(
            256,
            FilamentRenderPolicy.resolveLocalProbeResolution(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                powerPolicy = unthrottled,
            ).size,
        )
        assertEquals(
            WaterRippleTierConfig.HIGH,
            WaterRipplePolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                batterySaverEnabled = false,
                thermalThrottling = false,
            ),
        )
        assertEquals(
            UnderwaterCausticsConfig.HIGH,
            UnderwaterCausticsPolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                batterySaverEnabled = false,
                thermalThrottling = false,
            ),
        )

        // Safety caps remain intact under CONSTRAINED, Battery Saver, and thermal throttling.
        val constrainedProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = customizedLow.antiAliasingMode,
            ssaoQuality = customizedLow.ssaoQuality,
            ssrEnabled = customizedLow.ssrEnabled,
            dynamicSkyIbl = customizedLow.dynamicSkyIbl,
            postProcessingActive = true,
            deviceTier = DeviceTier.CONSTRAINED,
            presetLevel = customizedLow.basePresetLevel,
            directionalContactShadowsActive = false,
            terrainTriplanarRequested = customizedLow.terrainTriplanarEnabled,
            volumetricCloudsRequested = customizedLow.volumetricCloudsEnabled,
        )
        assertFalse(constrainedProfile.ssaoEnabled)
        assertFalse(constrainedProfile.ssaoBentNormals)
        assertFalse(constrainedProfile.ssaoSsctEnabled)
        assertFalse(constrainedProfile.taaEnabled)
        assertFalse(constrainedProfile.ssrEnabled)
        assertEquals(FilamentQualityLevel.MEDIUM, constrainedProfile.hdrColorBufferQuality)
        assertFalse(constrainedProfile.terrainTriplanarEnabled)

        assertEquals(
            64,
            FilamentRenderPolicy.resolveLocalProbeResolution(
                deviceTier = DeviceTier.CONSTRAINED,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                powerPolicy = unthrottled,
            ).size,
        )
        assertEquals(
            64,
            FilamentRenderPolicy.resolveLocalProbeResolution(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                powerPolicy = FilamentPowerLoadPolicy(batterySaverEnabled = true),
            ).size,
        )
        assertEquals(
            WaterRippleTierConfig.DISABLED,
            WaterRipplePolicy.resolve(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                batterySaverEnabled = false,
                thermalThrottling = true,
            ),
        )
        assertEquals(
            UnderwaterCausticsConfig.DISABLED,
            UnderwaterCausticsPolicy.resolve(
                deviceTier = DeviceTier.CONSTRAINED,
                presetLevel = customizedLow.basePresetLevel,
                effectsBudgetTier = effectsLevel,
                batterySaverEnabled = false,
                thermalThrottling = false,
            ),
        )
    }
}
