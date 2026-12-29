package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedEffectsBudgetResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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
    fun runtimeRendererSyncPathsDoNotCallNearestPresetLevel() {
        val runtimeSyncFiles = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/world/WorldRendererDelegateBridges.kt"),
            File("src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRendererSceneSync.kt"),
        )
        for (file in runtimeSyncFiles) {
            assertTrue("Expected runtime sync file to exist: ${file.path}", file.exists())
            val source = file.readText()
            assertFalse(
                "Runtime sync file ${file.name} must use stored basePresetLevel instead of nearestPresetLevel",
                source.contains("nearestPresetLevel"),
            )
        }
    }
}
