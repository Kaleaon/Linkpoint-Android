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

        // GLES water ripple policy follows effectsBudgetTier rather than drifted nearestPresetLevel.
        val highBudgetRippleConfig = resolveGlesWaterRippleConfig(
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
        assertEquals(WaterRippleTierConfig.HIGH, highBudgetRippleConfig)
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
    fun identicalExplicitControlsWithDifferentBasePresetLevelsProduceIdenticalPolicyOutputs() {
        val unthrottled = FilamentPowerLoadPolicy()

        // Customizing upward from Low (basePresetLevel = 0) vs Ultra (basePresetLevel = 6)
        // with identical explicit controls must produce identical policy outputs on HIGH_END.
        val lowBaseProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            postProcessingActive = true,
            bloomEnabled = true,
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.LOW.level,
            directionalContactShadowsActive = false,
            terrainTriplanarRequested = true,
            volumetricCloudsRequested = true,
        )
        val ultraBaseProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            postProcessingActive = true,
            bloomEnabled = true,
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.ULTRA.level,
            directionalContactShadowsActive = false,
            terrainTriplanarRequested = true,
            volumetricCloudsRequested = true,
        )
        assertEquals(ultraBaseProfile, lowBaseProfile)
        assertEquals(FilamentQualityLevel.HIGH, lowBaseProfile.hdrColorBufferQuality)
        assertTrue(lowBaseProfile.ssaoBentNormals)
        assertTrue(lowBaseProfile.ssaoSsctEnabled)
        assertTrue(lowBaseProfile.ssrEnabled)
        assertEquals(FilamentRenderPolicy.ULTRA_HIGH_END_SSR_MAX_DISTANCE, lowBaseProfile.ssrMaxDistance, 1e-4f)
        assertEquals(FilamentRenderPolicy.ULTRA_HIGH_END_SSR_STRIDE, lowBaseProfile.ssrStride, 1e-4f)
        assertTrue(lowBaseProfile.taaEnabled)
        assertTrue(lowBaseProfile.taaDepthDisocclusion)
        assertEquals(FilamentRenderPolicy.ULTRA_TAA_VARIANCE_GAMMA, lowBaseProfile.taaPlan.varianceGamma, 1e-4f)
        assertTrue(lowBaseProfile.terrainTriplanarEnabled)
        assertEquals(128f, lowBaseProfile.terrainTriplanarFadeStartMeters, 0.001f)
        assertEquals(192f, lowBaseProfile.terrainTriplanarFadeEndMeters, 0.001f)

        // View-level HDR, SSAO, and PCSS soft shadow helpers stay decoupled from basePresetLevel.
        val lowBaseViewQuality = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = GraphicsPreset.LOW.level,
            dynamicSkyIbl = true,
            deviceTier = DeviceTier.HIGH_END,
            powerPolicy = unthrottled,
            directionalContactShadowsActive = false,
            softShadowPcssRequested = true,
        )
        val ultraBaseViewQuality = FilamentRenderPolicy.resolveViewQuality(
            presetLevel = GraphicsPreset.ULTRA.level,
            dynamicSkyIbl = true,
            deviceTier = DeviceTier.HIGH_END,
            powerPolicy = unthrottled,
            directionalContactShadowsActive = false,
            softShadowPcssRequested = true,
        )
        assertEquals(FilamentShadowType.PCSS, lowBaseViewQuality.shadowType)
        assertEquals(ultraBaseViewQuality.softShadowOptions, lowBaseViewQuality.softShadowOptions)
        assertEquals(
            FilamentQualityLevel.HIGH,
            resolveWorldViewHdrColorBufferQuality(
                viewQuality = lowBaseViewQuality,
                profile = lowBaseProfile,
                powerPolicy = unthrottled,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
        val lowBaseSsao = resolveWorldViewSsaoOptions(
            viewQuality = lowBaseViewQuality,
            profile = lowBaseProfile,
            powerPolicy = unthrottled,
            deviceTier = DeviceTier.HIGH_END,
            directionalContactShadowsActive = false,
        )
        assertEquals(FilamentQualityLevel.ULTRA, lowBaseSsao.quality)
        assertTrue(lowBaseSsao.bentNormals)
        assertTrue(lowBaseSsao.ssctEnabled)

        // Direct :core policy resolvers return identical outputs for presetLevel = 0 vs 6.
        assertEquals(
            FilamentRenderPolicy.resolveSsrQuality(presetLevel = 6, ssrRequested = true, deviceTier = DeviceTier.HIGH_END),
            FilamentRenderPolicy.resolveSsrQuality(presetLevel = 0, ssrRequested = true, deviceTier = DeviceTier.HIGH_END),
        )
        assertEquals(
            FilamentRenderPolicy.resolveTaaQuality(presetLevel = 6, taaRequested = true, deviceTier = DeviceTier.HIGH_END),
            FilamentRenderPolicy.resolveTaaQuality(presetLevel = 0, taaRequested = true, deviceTier = DeviceTier.HIGH_END),
        )
        assertEquals(
            FilamentRenderPolicy.resolveSoftShadowOptions(presetLevel = 6, shadowType = FilamentShadowType.PCSS, deviceTier = DeviceTier.HIGH_END),
            FilamentRenderPolicy.resolveSoftShadowOptions(presetLevel = 0, shadowType = FilamentShadowType.PCSS, deviceTier = DeviceTier.HIGH_END),
        )

        val ultraEffectsCore = EffectsBudgetTier.ULTRA.toCoreQualityTier()
        val lowBaseProbe = FilamentRenderPolicy.resolveLocalProbeResolution(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.LOW.level,
            powerPolicy = unthrottled,
            effectsBudgetTier = ultraEffectsCore,
        )
        val ultraBaseProbe = FilamentRenderPolicy.resolveLocalProbeResolution(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.ULTRA.level,
            powerPolicy = unthrottled,
            effectsBudgetTier = ultraEffectsCore,
        )
        assertEquals(ultraBaseProbe, lowBaseProbe)
        assertEquals(FilamentRenderPolicy.LOCAL_PROBE_SIZE_HIGH, lowBaseProbe.size)

        val lowBaseRipples = WaterRipplePolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.LOW.level,
            effectsBudgetTier = ultraEffectsCore,
        )
        val ultraBaseRipples = WaterRipplePolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.ULTRA.level,
            effectsBudgetTier = ultraEffectsCore,
        )
        assertEquals(WaterRippleTierConfig.HIGH, lowBaseRipples)
        assertEquals(ultraBaseRipples, lowBaseRipples)

        val lowBaseCaustics = UnderwaterCausticsPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.LOW.level,
            effectsBudgetTier = ultraEffectsCore,
        )
        val ultraBaseCaustics = UnderwaterCausticsPolicy.resolve(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = GraphicsPreset.ULTRA.level,
            effectsBudgetTier = ultraEffectsCore,
        )
        assertEquals(UnderwaterCausticsConfig.HIGH, lowBaseCaustics)
        assertEquals(ultraBaseCaustics, lowBaseCaustics)

        // Thermal, Battery Saver, and CONSTRAINED device caps remain intact.
        val constrainedProfile = WorldRenderOptimization.resolveQualityPostOptions(
            antiAliasingMode = AntiAliasingMode.TAA,
            ssaoQuality = SsaoQuality.HIGH,
            ssrEnabled = true,
            dynamicSkyIbl = true,
            bloomEnabled = true,
            deviceTier = DeviceTier.CONSTRAINED,
            presetLevel = GraphicsPreset.ULTRA.level,
            directionalContactShadowsActive = false,
            terrainTriplanarRequested = true,
            volumetricCloudsRequested = true,
        )
        assertEquals(FilamentQualityLevel.MEDIUM, constrainedProfile.hdrColorBufferQuality)
        assertFalse(constrainedProfile.ssaoBentNormals)
        assertFalse(constrainedProfile.ssaoSsctEnabled)
        assertFalse(constrainedProfile.ssrEnabled)
        assertFalse(constrainedProfile.taaEnabled)
        assertFalse(constrainedProfile.terrainTriplanarEnabled)
    }
}
